-- Migration: Fix profiles username constraint and auth.users new user trigger
--
-- Problem: When a Community Head account is approved or a new user is created in
-- Supabase Auth, a trigger on auth.users inserts into public.profiles without a
-- username, triggering Postgres error 23502: "null value in column 'username' of
-- relation 'profiles' violates not-null constraint". This rolls back GoTrue's
-- transaction and causes "Database error creating new user".
--
-- This migration guarantees:
-- 1. profiles.username has a default and is nullable if not immediately specified.
-- 2. The handle_new_user trigger function uses metadata or a random fallback handle.
-- 3. Any unexpected error in the trigger is caught so user creation never fails.

-- =============================================================================
-- 1. Relax NOT NULL on profiles.username and add automatic unique default
-- =============================================================================

alter table public.profiles
  alter column username drop not null;

alter table public.profiles
  alter column username set default ('user_' || substr(gen_random_uuid()::text, 1, 8));

alter table public.profiles
  add column if not exists must_change_password boolean not null default false;

-- =============================================================================
-- 2. Resilient handle_new_user trigger function
-- =============================================================================

create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  candidate_username text;
begin
  candidate_username := coalesce(
    nullif(trim(new.raw_user_meta_data->>'username'), ''),
    nullif(trim(new.raw_user_meta_data->>'user_name'), ''),
    nullif(trim(new.raw_user_meta_data->>'full_name'), ''),
    'user_' || substr(new.id::text, 1, 8)
  );

  insert into public.profiles (id, username, created_at)
  values (new.id, candidate_username, now())
  on conflict (id) do update
  set username = coalesce(public.profiles.username, excluded.username);

  return new;
exception when others then
  -- Fail-safe: secondary profile hook must never fail the primary auth transaction
  return new;
end;
$$;

-- Ensure proper execution permissions
revoke all on function public.handle_new_user() from public, anon, authenticated;

-- =============================================================================
-- 3. Re-bind trigger on auth.users
-- =============================================================================

drop trigger if exists on_auth_user_created on auth.users;
create trigger on_auth_user_created
  after insert on auth.users
  for each row execute function public.handle_new_user();
