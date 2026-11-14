-- Suspended communities cannot be accessed through stale active memberships.
create or replace function public.is_active_member(target_community uuid)
returns boolean language sql stable security definer set search_path=public as $$
  select exists(select 1 from public.community_members m join public.communities c on c.id=m.community_id
    where m.community_id=target_community and m.user_id=auth.uid() and m.status='ACTIVE' and c.status='ACTIVE');
$$;
create or replace function public.is_community_head(target_community uuid)
returns boolean language sql stable security definer set search_path=public as $$
  select exists(select 1 from public.community_members m join public.communities c on c.id=m.community_id
    where m.community_id=target_community and m.user_id=auth.uid() and m.status='ACTIVE'
      and m.role in ('HEAD','COMMUNITY_HEAD') and c.status='ACTIVE');
$$;

-- A voluntary departure preserves identity; moderation removal never permits self-rejoin.
alter table public.community_members add column if not exists voluntarily_left boolean not null default false;

create or replace function public.join_community_atomic(p_code text, p_username text)
returns uuid language plpgsql security definer set search_path = public as $$
declare
  invitation public.invite_links;
  membership public.community_members;
  caller uuid := auth.uid();
begin
  if caller is null then raise exception 'Sign in to join.'; end if;
  if p_username !~ '^[a-zA-Z0-9_-]{3,24}$' then raise exception 'Use 3–24 letters, numbers, underscores or hyphens.'; end if;
  perform pg_advisory_xact_lock(hashtextextended(caller::text, 0));
  select * into invitation from public.invite_links where token_hash = upper(trim(p_code)) for update;
  if invitation.id is null or invitation.revoked_at is not null or invitation.expires_at <= now() then
    raise exception 'Invalid or expired invite code.';
  end if;
  if not exists(select 1 from public.communities where id=invitation.community_id and status='ACTIVE') then raise exception 'This community is unavailable.'; end if;
  select * into membership from public.community_members where community_id = invitation.community_id and user_id = caller for update;
  if membership.id is not null then
    if membership.status = 'ACTIVE' then
      -- During signup a conflicting global login name can be corrected before credentials are set.
      if exists(select 1 from auth.users where id=caller and is_anonymous) then
        update public.community_members set username=lower(trim(p_username)) where id=membership.id;
      end if;
      return invitation.community_id;
    end if;
    if not membership.voluntarily_left then raise exception 'Contact the community head to restore your membership.'; end if;
  end if;
  if invitation.max_uses is not null and invitation.uses >= invitation.max_uses then raise exception 'This invite code has reached its limit.'; end if;
  if membership.id is not null then
    update public.community_members set status = 'ACTIVE', voluntarily_left = false, joined_at = now() where id = membership.id;
  else
    insert into public.community_members(community_id, user_id, username, role, status)
    values(invitation.community_id, caller, lower(trim(p_username)), 'MEMBER', 'ACTIVE');
  end if;
  update public.invite_links set uses = uses + 1 where id = invitation.id;
  return invitation.community_id;
exception when unique_violation then raise exception 'That username is already used in this community.';
end $$;
revoke all on function public.join_community_atomic(text,text) from public, anon;
grant execute on function public.join_community_atomic(text,text) to authenticated;

create or replace function public.leave_community(p_community_id uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  update public.community_members set status = 'REMOVED', voluntarily_left = true
  where community_id = p_community_id and user_id = auth.uid() and role = 'MEMBER' and status = 'ACTIVE';
  if not found then raise exception 'Unable to leave this community.'; end if;
end $$;
revoke all on function public.leave_community(uuid) from public, anon;
grant execute on function public.leave_community(uuid) to authenticated;
