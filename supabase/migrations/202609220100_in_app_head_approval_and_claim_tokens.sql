-- Migration: In-App Community Head Tracking Tokens, Atomic Grant Claiming, and Deduplicated Notifications
-- File: supabase/migrations/202609220100_in_app_head_approval_and_claim_tokens.sql

-- =============================================================================
-- 1. Status Tracking Tokens Table
-- =============================================================================

create table if not exists public.head_application_status_tokens (
  id uuid primary key default gen_random_uuid(),
  application_id uuid not null references public.head_applications(id) on delete cascade,
  token_hash text not null unique,
  expires_at timestamptz not null,
  revoked_at timestamptz null,
  claimed_at timestamptz null,
  created_at timestamptz not null default now(),
  last_checked_at timestamptz null
);

-- Ensure index for fast token hash lookups
create index if not exists head_app_status_tokens_hash_idx
  on public.head_application_status_tokens(token_hash);

-- Partial index for active token per application
create index if not exists head_app_status_tokens_active_idx
  on public.head_application_status_tokens(application_id)
  where revoked_at is null and claimed_at is null;

-- Row Level Security: tokens are sensitive and managed strictly by Edge Functions / service_role
alter table public.head_application_status_tokens enable row level security;
revoke all on table public.head_application_status_tokens from anon, authenticated;
grant all on table public.head_application_status_tokens to service_role;

-- =============================================================================
-- 2. Notification Deduplication & Performance Indexes
-- =============================================================================

alter table public.notifications
  add column if not exists dedupe_key text;

create unique index if not exists notifications_dedupe_key_idx
  on public.notifications (dedupe_key)
  where dedupe_key is not null;

create index if not exists notifications_recipient_created_idx
  on public.notifications (recipient_user_id, created_at desc)
  where recipient_user_id is not null;

create index if not exists notifications_recipient_unread_idx
  on public.notifications (recipient_user_id, read_at)
  where recipient_user_id is not null and read_at is null;

-- =============================================================================
-- 3. Atomic Grant Claiming Stored Procedure / RPC
-- =============================================================================

create or replace function public.claim_head_grant_atomic(
  p_claimant_id uuid,
  p_claimant_email text,
  p_display_name text,
  p_username text
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  v_grant record;
  v_application record;
  v_community record;
  v_normalized_email text := lower(trim(p_claimant_email));
  v_dedupe_key text;
begin
  -- 1. Check if user is already an active COMMUNITY_HEAD
  select cm.community_id, c.name as community_name, cm.username
  into v_community
  from public.community_members cm
  join public.communities c on c.id = cm.community_id
  where cm.user_id = p_claimant_id
    and cm.role in ('COMMUNITY_HEAD', 'HEAD')
    and cm.status = 'ACTIVE'
  limit 1;

  if v_community.community_id is not null then
    return jsonb_build_object(
      'claimed', false,
      'already_head', true,
      'community_id', v_community.community_id,
      'community_name', v_community.community_name,
      'username', v_community.username
    );
  end if;

  -- 2. Lock and fetch matching unclaimed pending_head_grant
  select *
  into v_grant
  from public.pending_head_grants
  where lower(email) = v_normalized_email
    and claimed_at is null
  for update
  limit 1;

  if v_grant.id is null then
    return jsonb_build_object(
      'claimed', false,
      'already_head', false,
      'error', 'No unclaimed community head grant found for this verified email address.'
    );
  end if;

  -- 3. Fetch application details
  select *
  into v_application
  from public.head_applications
  where id = v_grant.application_id;

  if v_application.status != 'APPROVED' then
    return jsonb_build_object(
      'claimed', false,
      'already_head', false,
      'error', 'Application is not in APPROVED status.'
    );
  end if;

  -- 4. Upsert Profile
  insert into public.profiles (id, username, password_configured)
  values (p_claimant_id, p_username, false)
  on conflict (id) do update
  set updated_at = now()
  where profiles.id = p_claimant_id;

  -- 5. Insert or Activate COMMUNITY_HEAD membership
  insert into public.community_members (
    community_id,
    user_id,
    username,
    role,
    status,
    joined_at
  ) values (
    v_grant.community_id,
    p_claimant_id,
    coalesce(nullif(trim(p_display_name), ''), v_application.full_name, 'Community Head'),
    'COMMUNITY_HEAD',
    'ACTIVE',
    now()
  )
  on conflict (community_id, user_id) do update
  set role = 'COMMUNITY_HEAD',
      status = 'ACTIVE';

  -- 6. Update Community created_by
  update public.communities
  set created_by = p_claimant_id,
      status = 'ACTIVE',
      updated_at = now()
  where id = v_grant.community_id;

  -- 7. Mark pending_head_grants claimed
  update public.pending_head_grants
  set claimed_at = now(),
      claimed_by = p_claimant_id
  where id = v_grant.id;

  -- 8. Mark head_applications applicant_user_id
  update public.head_applications
  set applicant_user_id = p_claimant_id,
      updated_at = now()
  where id = v_grant.application_id;

  -- 9. Mark tracking tokens claimed
  update public.head_application_status_tokens
  set claimed_at = now()
  where application_id = v_grant.application_id
    and claimed_at is null;

  -- 10. Insert durable notification with unique dedupe key
  v_dedupe_key := format('HEAD_APPLICATION_APPROVED:%s:%s', v_grant.application_id, p_claimant_id);

  insert into public.notifications (
    recipient_user_id,
    application_id,
    community_id,
    title,
    body,
    type,
    dedupe_key
  ) values (
    p_claimant_id,
    v_grant.application_id,
    v_grant.community_id,
    'Community Approved & Claimed',
    format('Your community ''%s'' is ready. Welcome to your Community Head console.', coalesce(v_application.proposed_community_name, 'Cyber Community')),
    'HEAD_APPLICATION_APPROVED',
    v_dedupe_key
  ) on conflict (dedupe_key) do nothing;

  -- 11. Record Audit Log
  insert into public.audit_logs (
    community_id,
    actor_id,
    action,
    target_type,
    target_id,
    metadata
  ) values (
    v_grant.community_id,
    p_claimant_id,
    'COMMUNITY_CLAIMED_BY_HEAD',
    'COMMUNITY',
    v_grant.community_id::text,
    jsonb_build_object(
      'email', v_normalized_email,
      'grant_id', v_grant.id,
      'application_id', v_grant.application_id
    )
  );

  return jsonb_build_object(
    'claimed', true,
    'already_head', false,
    'community_id', v_grant.community_id,
    'community_name', coalesce(v_application.proposed_community_name, 'Cyber Community'),
    'username', coalesce(nullif(trim(p_display_name), ''), v_application.full_name, 'Community Head')
  );
end;
$$;

revoke all on function public.claim_head_grant_atomic(uuid, text, text, text) from public, anon, authenticated;
grant execute on function public.claim_head_grant_atomic(uuid, text, text, text) to service_role;
