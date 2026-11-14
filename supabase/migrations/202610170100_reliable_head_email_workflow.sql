-- Apply after all September migrations. Approval and grant creation commit together.
create or replace function public.review_head_application_atomic(
  p_application_id uuid, p_actor_id uuid, p_action text, p_reason text default null
) returns jsonb language plpgsql security definer set search_path = public as $$
declare
  a public.head_applications%rowtype;
  g public.pending_head_grants%rowtype;
  cid uuid;
  normalized_email text;
begin
  if not exists (select 1 from public.platform_admins where user_id = p_actor_id) then
    raise exception 'Platform admin access required';
  end if;
  if p_action not in ('APPROVE', 'REJECT') then raise exception 'Invalid action'; end if;
  select * into a from public.head_applications where id = p_application_id for update;
  if not found then raise exception 'Application not found'; end if;
  if (a.status = 'APPROVED' and p_action = 'REJECT') or (a.status = 'REJECTED' and p_action = 'APPROVE') then
    raise exception 'This application has already been reviewed';
  end if;
  if p_action = 'REJECT' then
    if a.status = 'PENDING' then
      update public.head_applications set status = 'REJECTED', reviewed_by = p_actor_id,
        reviewed_at = now(), updated_at = now(), rejection_reason = p_reason where id = a.id;
      insert into public.audit_logs(actor_id, action, target_type, target_id)
        values(p_actor_id, 'COMMUNITY_HEAD_APPLICATION_REJECTED', 'HEAD_APPLICATION', a.id);
    end if;
    return jsonb_build_object('status', 'REJECTED', 'applicationId', a.id);
  end if;

  normalized_email := lower(trim(a.email));
  perform pg_advisory_xact_lock(hashtextextended(normalized_email, 0));
  select * into g from public.pending_head_grants where lower(email) = normalized_email
    and claimed_at is null for update;
  if g.id is not null and g.application_id is distinct from a.id then
    raise exception 'This email already has another unclaimed community approval';
  end if;
  cid := a.community_id;
  if cid is null then
    -- Community names are not identities. Never take over another community by name.
    insert into public.communities(name, description, created_by, status)
      values(a.proposed_community_name, a.proposed_description, p_actor_id, 'ACTIVE') returning id into cid;
  end if;
  if g.id is null and not exists (select 1 from public.pending_head_grants where application_id = a.id and claimed_at is not null)
      and not exists (select 1 from public.community_members where community_id = cid
        and user_id = a.applicant_user_id and role::text in ('HEAD', 'COMMUNITY_HEAD') and status = 'ACTIVE') then
    insert into public.pending_head_grants(email, application_id, community_id)
      values(normalized_email, a.id, cid);
  end if;
  if a.status = 'PENDING' then
    update public.head_applications set status = 'APPROVED', community_id = cid,
      reviewed_by = p_actor_id, reviewed_at = now(), approved_by = p_actor_id,
      approved_at = now(), approval_completed_at = now(), updated_at = now() where id = a.id;
    insert into public.audit_logs(actor_id, action, target_type, target_id, community_id)
      values(p_actor_id, 'COMMUNITY_HEAD_APPLICATION_APPROVED', 'HEAD_APPLICATION', a.id, cid);
  elsif a.community_id is null then
    update public.head_applications set community_id = cid, approval_completed_at = now() where id = a.id;
  end if;
  return jsonb_build_object('status', 'APPROVED', 'applicationId', a.id,
    'communityId', cid, 'communityName', a.proposed_community_name, 'email', normalized_email);
end;
$$;
revoke all on function public.review_head_application_atomic(uuid, uuid, text, text) from public, anon, authenticated;
grant execute on function public.review_head_application_atomic(uuid, uuid, text, text) to service_role;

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
  -- Never trust a caller-supplied email as proof of account ownership.
  if not exists (select 1 from auth.users where id = p_claimant_id
      and lower(trim(email)) = v_normalized_email and email_confirmed_at is not null
      and coalesce(is_anonymous, false) = false) then
    raise exception 'A verified email account is required';
  end if;
  -- Serialize repeat claims for this account.
  perform pg_advisory_xact_lock(hashtextextended(p_claimant_id::text, 0));
  -- 1. Check if user is already an active COMMUNITY_HEAD
  select cm.community_id, c.name as community_name, cm.username
  into v_community
  from public.community_members cm
  join public.communities c on c.id = cm.community_id
  where cm.user_id = p_claimant_id
    and cm.role::text in ('COMMUNITY_HEAD', 'HEAD')
    and cm.status = 'ACTIVE'
    and c.status = 'ACTIVE'
  limit 1;

  if v_community.community_id is not null then
    return jsonb_build_object(
      'claimed', false,
      'already_head', true,
      'community_id', v_community.community_id,
      'community_name', v_community.community_name,
      'username', v_community.username,
      'password_configured', coalesce((select password_configured from public.profiles where id = p_claimant_id), false)
    );
  end if;

  -- 2. Lock and fetch matching unclaimed pending_head_grant
  select *
  into v_grant
  from public.pending_head_grants
  where lower(email) = v_normalized_email
    and claimed_at is null
  limit 1
  for update;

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

  if v_application.id is null or v_application.status != 'APPROVED' then
    return jsonb_build_object(
      'claimed', false,
      'already_head', false,
      'error', 'Application is not in APPROVED status.'
    );
  end if;

  if not exists (select 1 from public.communities where id = v_grant.community_id and status = 'ACTIVE') then
    raise exception 'Community is unavailable';
  end if;

  -- 4. Upsert Profile
  insert into public.profiles (id, username, password_configured)
  values (p_claimant_id, p_username, false)
  on conflict (id) do update
  set username = coalesce(profiles.username, excluded.username);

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
    p_username,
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

  -- Retarget any alert created for the original anonymous applicant.
  update public.notifications set recipient_user_id = p_claimant_id,
    dedupe_key = format('HEAD_APPLICATION_APPROVED:%s:%s', v_grant.application_id, p_claimant_id)
  where application_id = v_grant.application_id and type = 'HEAD_APPLICATION_APPROVED';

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
  ) on conflict do nothing;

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
    v_grant.community_id,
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
    'username', (select username from public.community_members where community_id = v_grant.community_id and user_id = p_claimant_id),
    'password_configured', coalesce((select password_configured from public.profiles where id = p_claimant_id), false)
  );
end;
$$;

revoke all on function public.claim_head_grant_atomic(uuid, text, text, text) from public, anon, authenticated;
grant execute on function public.claim_head_grant_atomic(uuid, text, text, text) to service_role;

-- Realtime needs both a subscribed client and publication membership.
do $$ begin
  alter publication supabase_realtime add table public.notifications;
exception when duplicate_object then null;
end $$;

-- Personal decision alerts must not be readable by unrelated community members.
drop policy if exists member_notifications_read on public.notifications;
drop policy if exists notifications_read on public.notifications;
create policy notifications_read on public.notifications for select to authenticated using (
  recipient_user_id = auth.uid() or public.is_platform_admin()
  or (recipient_user_id is null and public.is_active_member(community_id))
);

-- Repair approvals left without grants by the old invalid ON CONFLICT(email).
-- Keep existing grants and head memberships; never reopen a claimed grant.
insert into public.pending_head_grants(email, application_id, community_id)
select distinct on (lower(trim(h.email))) lower(trim(h.email)), h.id, h.community_id
from public.head_applications h
join public.communities c on c.id = h.community_id and c.status = 'ACTIVE'
where h.status = 'APPROVED'
  and not exists (select 1 from public.pending_head_grants g where g.application_id = h.id)
  and not exists (select 1 from public.community_members cm where cm.community_id = h.community_id
    and cm.role::text in ('HEAD', 'COMMUNITY_HEAD') and cm.status = 'ACTIVE')
order by lower(trim(h.email)), h.approved_at desc nulls last, h.created_at desc, h.id
on conflict do nothing;
