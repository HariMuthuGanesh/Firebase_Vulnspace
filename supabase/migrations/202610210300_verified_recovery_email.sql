-- Kept separate from internal Auth aliases so username login stays unchanged.
create table public.member_recovery_contacts (
  user_id uuid primary key references auth.users(id) on delete cascade,
  email text,
  verified_at timestamptz,
  pending_email text,
  verification_hash text,
  verification_expires_at timestamptz,
  verification_attempts integer not null default 0
);
alter table public.member_recovery_contacts enable row level security;
revoke all on public.member_recovery_contacts from public,anon,authenticated;
grant all on public.member_recovery_contacts to service_role;

create or replace function public.set_pending_recovery_contact(p_user uuid,p_email text,p_hash text)
returns void language sql security definer set search_path=public as $$
  insert into member_recovery_contacts(user_id,pending_email,verification_hash,verification_expires_at)
  values(p_user,p_email,p_hash,now()+interval '10 minutes')
  on conflict(user_id) do update set pending_email=excluded.pending_email,verification_hash=excluded.verification_hash,
    verification_expires_at=excluded.verification_expires_at,verification_attempts=0
$$;

create or replace function public.verify_recovery_contact(p_user uuid, p_hash text)
returns boolean language plpgsql security definer set search_path=public as $$
declare contact public.member_recovery_contacts;
begin
  select * into contact from member_recovery_contacts where user_id=p_user for update;
  if contact.user_id is null or contact.verification_hash is null or contact.verification_expires_at<=now() or contact.verification_attempts>=5 then return false; end if;
  update member_recovery_contacts set verification_attempts=verification_attempts+1 where user_id=p_user;
  if contact.verification_hash<>p_hash then return false; end if;
  update member_recovery_contacts set email=pending_email,verified_at=now(),pending_email=null,
    verification_hash=null,verification_expires_at=null,verification_attempts=0 where user_id=p_user;
  return true;
end $$;

create or replace function public.find_member_recovery_email(p_username text)
returns text language sql security definer set search_path=public as $$
  select c.email from member_recovery_contacts c join auth.users u on u.id=c.user_id
  where u.email=lower(p_username)||'@members.vulnspace.invalid' and c.verified_at is not null
$$;
revoke all on function public.verify_recovery_contact(uuid,text) from public,anon,authenticated;
revoke all on function public.find_member_recovery_email(text) from public,anon,authenticated;
revoke all on function public.set_pending_recovery_contact(uuid,text,text) from public,anon,authenticated;
grant execute on function public.verify_recovery_contact(uuid,text) to service_role;
grant execute on function public.find_member_recovery_email(text) to service_role;
grant execute on function public.set_pending_recovery_contact(uuid,text,text) to service_role;
