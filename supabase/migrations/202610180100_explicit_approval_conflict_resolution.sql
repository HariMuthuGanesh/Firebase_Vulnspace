-- Apply after all September migrations. Approval and grant creation commit together.
create or replace function public.review_head_application_v2(
  p_application_id uuid, p_actor_id uuid, p_action text, p_reason text default null, p_replace_existing boolean default false
) returns jsonb language plpgsql security definer set search_path = public as $$
declare
  a public.head_applications%rowtype;
  g public.pending_head_grants%rowtype;
  cid uuid;
  normalized_email text;
  previous_name text;
  replaceable boolean;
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
    -- Lock the older community so membership inserts cannot race replacement.
    select name into previous_name from public.communities where id = g.community_id for update;
    replaceable := g.community_id is not null and g.application_id is not null
      and not exists (select 1 from public.community_members where community_id = g.community_id)
      and not exists (select 1 from public.content where community_id = g.community_id);
    if not p_replace_existing or not replaceable then
      return jsonb_build_object('code', 'EXISTING_APPROVAL',
        'error', 'This email already has an unclaimed approval for ' || coalesce(previous_name, 'another community') || '.',
        'existingCommunityName', coalesce(previous_name, 'another community'),
        'canReplace', replaceable, 'applicationId', a.id);
    end if;
    -- Explicit admin replacement only. Preserve the old records and audit history.
    update public.head_applications set status = 'REJECTED', reviewed_by = p_actor_id,
      reviewed_at = now(), updated_at = now(),
      rejection_reason = 'Replaced by a newer community application with admin confirmation.'
      where id = g.application_id;
    update public.communities set status = 'SUSPENDED', updated_at = now() where id = g.community_id;
    update public.invite_links set revoked_at = now() where community_id = g.community_id and revoked_at is null;
    delete from public.pending_head_grants where id = g.id and claimed_at is null;
    insert into public.audit_logs(actor_id, action, target_type, target_id, community_id, metadata)
      values(p_actor_id, 'UNCLAIMED_HEAD_APPROVAL_REPLACED', 'HEAD_APPLICATION', g.application_id,
        g.community_id, jsonb_build_object('replacement_application_id', a.id, 'previous_grant_id', g.id));
    g := null;
  end if;
  if a.status = 'PENDING' and exists (
    select 1 from public.community_members cm join auth.users u on u.id = cm.user_id
    where lower(trim(u.email)) = normalized_email and cm.role::text in ('HEAD','COMMUNITY_HEAD')
      and cm.status = 'ACTIVE' and cm.community_id is distinct from a.community_id
  ) then
    raise exception 'This email already manages a community';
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
revoke all on function public.review_head_application_v2(uuid, uuid, text, text, boolean) from public, anon, authenticated;
grant execute on function public.review_head_application_v2(uuid, uuid, text, text, boolean) to service_role;

