-- Recovery secrets are generated with 256 bits of entropy; only SHA-256 is stored.
create table public.member_recovery_codes (
  user_id uuid primary key references auth.users(id) on delete cascade,
  code_hash text not null unique check (code_hash ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now(),
  used_at timestamptz
);
alter table public.member_recovery_codes enable row level security;
revoke all on public.member_recovery_codes from public,anon,authenticated;
grant all on public.member_recovery_codes to service_role;

create table public.recovery_rate_limits (
  bucket text primary key,
  window_start timestamptz not null default now(),
  attempts integer not null default 0
);
alter table public.recovery_rate_limits enable row level security;
revoke all on public.recovery_rate_limits from public,anon,authenticated;

create or replace function public.allow_recovery_attempt(p_bucket text, p_limit integer)
returns boolean language plpgsql security definer set search_path=public as $$
declare n integer;
begin
  -- Callers are trusted service functions; a fixed global bucket bounds abuse/storage.
  insert into recovery_rate_limits(bucket,attempts) values(p_bucket,1)
  on conflict(bucket) do update set
    attempts=case when recovery_rate_limits.window_start<now()-interval '1 hour' then 1 else recovery_rate_limits.attempts+1 end,
    window_start=case when recovery_rate_limits.window_start<now()-interval '1 hour' then now() else recovery_rate_limits.window_start end
  returning attempts into n;
  return n<=p_limit;
end $$;

create or replace function public.consume_member_recovery(p_hash text)
returns uuid language plpgsql security definer set search_path=public as $$
declare result uuid;
begin
  update member_recovery_codes set used_at=now() where code_hash=p_hash and used_at is null returning user_id into result;
  return result;
end $$;
revoke all on function public.allow_recovery_attempt(text,integer) from public,anon,authenticated;
revoke all on function public.consume_member_recovery(text) from public,anon,authenticated;
grant execute on function public.allow_recovery_attempt(text,integer) to service_role;
grant execute on function public.consume_member_recovery(text) to service_role;
