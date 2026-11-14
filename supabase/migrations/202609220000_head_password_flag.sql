-- Migration: Head Password Flag and Pending Head Grants Table

-- 1. Add password_configured flag to profiles
alter table public.profiles
  add column if not exists password_configured boolean not null default false;

-- 2. Ensure pending_head_grants table exists
create table if not exists public.pending_head_grants (
  id uuid primary key default gen_random_uuid(),
  email text not null,
  application_id uuid references public.head_applications(id) on delete cascade,
  community_id uuid references public.communities(id) on delete cascade,
  claimed_at timestamptz,
  claimed_by uuid references auth.users(id),
  created_at timestamptz not null default now()
);

create unique index if not exists pending_head_grants_unclaimed_email_idx
on public.pending_head_grants (lower(email))
where claimed_at is null;

alter table public.pending_head_grants enable row level security;
revoke all on table public.pending_head_grants from anon, authenticated;
grant all on table public.pending_head_grants to service_role;

-- 3. Ensure profiles self-update policy exists for users to update their own row
drop policy if exists profiles_self_update on public.profiles;
create policy profiles_self_update on public.profiles
for update to authenticated
using (id = auth.uid())
with check (id = auth.uid());
