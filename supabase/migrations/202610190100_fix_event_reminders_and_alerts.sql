-- Fix event reminders, deadline/start-date alert generation, and community-named push notifications.
-- Ensures Community Heads can subscribe to reminders and receive notifications.

create or replace function public.set_event_reminder(p_content_id uuid, p_enabled boolean)
returns void language plpgsql security definer set search_path=public as $$
begin
  if not p_enabled then
    delete from public.event_reminders where user_id = auth.uid() and content_id = p_content_id;
    return;
  end if;

  if not exists (
    select 1 from public.content c
    where c.id = p_content_id
      and public.is_active_member(c.community_id)
      and c.content_type = 'EVENT'
      and c.status = 'PUBLISHED'
      and (
        (c.registration_deadline is not null and c.registration_deadline > now()) or
        (c.end_at is not null and c.end_at > now()) or
        (c.start_at is not null and c.start_at > now()) or
        (c.registration_deadline is null and c.end_at is null and c.start_at is null)
      )
  ) then
    raise exception 'Reminders require an upcoming event and active member access.';
  end if;

  insert into public.event_reminders(user_id, content_id)
  values (auth.uid(), p_content_id)
  on conflict do nothing;
end $$;
revoke all on function public.set_event_reminder(uuid, boolean) from public, anon;
grant execute on function public.set_event_reminder(uuid, boolean) to authenticated;

create or replace function public.generate_deadline_alerts()
returns void language plpgsql security definer set search_path=public as $$
begin
  -- 1. Registration deadline alerts (24 hours and 1 hour)
  insert into public.notifications(recipient_user_id, community_id, content_id, type, title, body, dedupe_key)
  select
    r.user_id,
    c.community_id,
    c.id,
    'EVENT_DEADLINE',
    co.name || ' • Deadline Alert',
    c.title || ' registration closes ' || to_char(c.registration_deadline at time zone 'UTC', 'YYYY-MM-DD HH24:MI') || ' UTC',
    'deadline:' || r.user_id || ':' || c.id || ':' || extract(epoch from c.registration_deadline)::text || ':' || w.hours
  from public.event_reminders r
  join public.content c on c.id = r.content_id
  join public.communities co on co.id = c.community_id
  join public.community_members m on m.user_id = r.user_id and m.community_id = c.community_id
  cross join (values(24), (1)) as w(hours)
  where m.status = 'ACTIVE'
    and co.status = 'ACTIVE'
    and c.content_type = 'EVENT'
    and c.status = 'PUBLISHED'
    and c.registration_deadline is not null
    and c.registration_deadline > now()
    and c.registration_deadline <= now() + make_interval(hours => w.hours)
    and (w.hours = 1 or c.registration_deadline > now() + interval '1 hour')
  on conflict do nothing;

  -- 2. Event start alerts (24 hours and 1 hour)
  insert into public.notifications(recipient_user_id, community_id, content_id, type, title, body, dedupe_key)
  select
    r.user_id,
    c.community_id,
    c.id,
    'EVENT_START',
    co.name || ' • Event Starting Soon',
    c.title || ' starts ' || to_char(c.start_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI') || ' UTC',
    'start:' || r.user_id || ':' || c.id || ':' || extract(epoch from c.start_at)::text || ':' || w.hours
  from public.event_reminders r
  join public.content c on c.id = r.content_id
  join public.communities co on co.id = c.community_id
  join public.community_members m on m.user_id = r.user_id and m.community_id = c.community_id
  cross join (values(24), (1)) as w(hours)
  where m.status = 'ACTIVE'
    and co.status = 'ACTIVE'
    and c.content_type = 'EVENT'
    and c.status = 'PUBLISHED'
    and c.start_at is not null
    and c.start_at > now()
    and c.start_at <= now() + make_interval(hours => w.hours)
    and (w.hours = 1 or c.start_at > now() + interval '1 hour')
  on conflict do nothing;
end $$;
revoke all on function public.generate_deadline_alerts() from public, anon, authenticated;
grant execute on function public.generate_deadline_alerts() to service_role;

create or replace function public.notify_published_content()
returns trigger language plpgsql security definer set search_path=public as $$
declare
  v_community_name text;
begin
  if new.status = 'PUBLISHED' and (tg_op = 'INSERT' or old.status = 'PROCESSING') then
    select name into v_community_name from public.communities where id = new.community_id;
    if v_community_name is null then
      v_community_name := 'VulnSpace';
    end if;

    insert into public.notifications(recipient_user_id, community_id, content_id, type, title, body, dedupe_key)
    select
      m.user_id,
      new.community_id,
      new.id,
      'NEW_CONTENT',
      v_community_name || ' • New ' || case when new.content_type = 'EVENT' then 'Event' else 'Resource' end,
      new.title,
      'published:' || new.id || ':' || m.user_id
    from public.community_members m
    where m.community_id = new.community_id
      and m.status = 'ACTIVE'
      and m.user_id <> new.submitted_by
    on conflict do nothing;
  end if;
  return new;
end $$;
revoke all on function public.notify_published_content() from public, anon, authenticated;

create or replace function public.claim_push_deliveries()
returns table(delivery_id uuid, notification_id uuid, user_id uuid, token text, title text, body text, content_id uuid, attempts integer)
language plpgsql security definer set search_path=public as $$
begin
  update public.push_deliveries d set failed_at = now() where d.sent_at is null and d.failed_at is null and d.attempts >= 8 and d.lease_until < now();

  -- Cancel stale subscriptions, removed content, and departed members before delivery.
  update public.push_deliveries d set failed_at = now()
  from public.notifications n where n.id = d.notification_id and d.sent_at is null and d.failed_at is null
    and (
      not exists (select 1 from public.device_tokens t where t.id = d.device_id and t.user_id = n.recipient_user_id)
      or (n.community_id is not null and not exists (select 1 from public.community_members m where m.user_id = n.recipient_user_id and m.community_id = n.community_id and m.status = 'ACTIVE'))
      or (n.community_id is not null and not exists (select 1 from public.communities co where co.id = n.community_id and co.status = 'ACTIVE'))
      or (n.content_id is not null and not exists (select 1 from public.content c where c.id = n.content_id and c.status <> 'REMOVED'))
      or (n.type = 'EVENT_DEADLINE' and not exists (
        select 1 from public.event_reminders r
        join public.content c on c.id = r.content_id
        join public.community_members m on m.community_id = c.community_id and m.user_id = r.user_id
        where r.user_id = n.recipient_user_id and r.content_id = n.content_id and c.status = 'PUBLISHED' and c.content_type = 'EVENT'
          and c.registration_deadline > now() and m.status = 'ACTIVE'
          and n.dedupe_key like 'deadline:' || r.user_id || ':' || c.id || ':' || extract(epoch from c.registration_deadline)::text || ':%'
      ))
      or (n.type = 'EVENT_START' and not exists (
        select 1 from public.event_reminders r
        join public.content c on c.id = r.content_id
        join public.community_members m on m.community_id = c.community_id and m.user_id = r.user_id
        where r.user_id = n.recipient_user_id and r.content_id = n.content_id and c.status = 'PUBLISHED' and c.content_type = 'EVENT'
          and c.start_at > now() and m.status = 'ACTIVE'
          and n.dedupe_key like 'start:' || r.user_id || ':' || c.id || ':' || extract(epoch from c.start_at)::text || ':%'
      ))
    );

  return query
  with picked as (
    select d.id from public.push_deliveries d where d.sent_at is null and d.failed_at is null
      and d.available_at <= now() and (d.lease_until is null or d.lease_until < now()) and d.attempts < 8
    order by d.available_at for update skip locked limit 50
  ), leased as (
    update public.push_deliveries d set lease_until = now() + interval '5 minutes', attempts = d.attempts + 1
    from picked where d.id = picked.id returning d.*
  )
  select d.id, n.id, n.recipient_user_id, t.fcm_token, n.title, n.body, n.content_id, d.attempts
  from leased d
  join public.notifications n on n.id = d.notification_id
  join public.device_tokens t on t.id = d.device_id;
end $$;
revoke all on function public.claim_push_deliveries() from public, anon, authenticated;
grant execute on function public.claim_push_deliveries() to service_role;

