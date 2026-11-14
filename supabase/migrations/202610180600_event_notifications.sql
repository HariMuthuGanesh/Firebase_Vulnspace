create table public.event_reminders (
  user_id uuid not null references auth.users(id) on delete cascade,
  content_id uuid not null references public.content(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key(user_id, content_id)
);
alter table public.event_reminders enable row level security;
grant select on public.event_reminders to authenticated;
grant all on public.event_reminders to service_role;
create policy own_reminders on public.event_reminders for select to authenticated using(user_id=auth.uid());
create or replace function public.set_event_reminder(p_content_id uuid,p_enabled boolean)
returns void language plpgsql security definer set search_path=public as $$
begin
  if not p_enabled then delete from public.event_reminders where user_id=auth.uid() and content_id=p_content_id; return; end if;
  if not exists(select 1 from public.content c join public.community_members m on m.community_id=c.community_id
    where c.id=p_content_id and public.is_active_member(c.community_id) and c.content_type='EVENT' and c.status='PUBLISHED' and c.registration_deadline>now()
      and m.user_id=auth.uid() and m.role='MEMBER' and m.status='ACTIVE') then raise exception 'Reminders require an upcoming event and active member access.'; end if;
  insert into public.event_reminders(user_id,content_id) values(auth.uid(),p_content_id) on conflict do nothing;
end $$;
revoke all on function public.set_event_reminder(uuid,boolean) from public,anon;
grant execute on function public.set_event_reminder(uuid,boolean) to authenticated;

-- Personalized alerts must never be readable by every member of the community.
drop policy if exists member_notifications_read on public.notifications;
drop policy if exists notifications_read on public.notifications;
create policy notifications_read on public.notifications for select to authenticated using(recipient_user_id=auth.uid());
revoke update on public.notifications from authenticated;
grant update(read_at) on public.notifications to authenticated;

create table public.push_deliveries (
  id uuid primary key default gen_random_uuid(),
  notification_id uuid not null references public.notifications(id) on delete cascade,
  device_id uuid not null references public.device_tokens(id) on delete cascade,
  attempts integer not null default 0,
  available_at timestamptz not null default now(),
  lease_until timestamptz,
  sent_at timestamptz,
  failed_at timestamptz,
  unique(notification_id,device_id)
);
alter table public.push_deliveries enable row level security;
grant all on public.push_deliveries to service_role;

create or replace function public.enqueue_notification_push()
returns trigger language plpgsql security definer set search_path=public as $$
begin
  insert into public.push_deliveries(notification_id,device_id)
  select new.id,id from public.device_tokens where user_id=new.recipient_user_id on conflict do nothing;
  return new;
end $$;
revoke all on function public.enqueue_notification_push() from public,anon,authenticated;
create trigger notification_push after insert on public.notifications for each row execute function public.enqueue_notification_push();

create or replace function public.generate_deadline_alerts()
returns void language plpgsql security definer set search_path=public as $$
begin
  insert into public.notifications(recipient_user_id,community_id,content_id,type,title,body,dedupe_key)
  select r.user_id,c.community_id,c.id,'EVENT_DEADLINE','Registration deadline approaching',
    c.title || ' — registration closes ' || to_char(c.registration_deadline at time zone 'UTC','YYYY-MM-DD HH24:MI') || ' UTC',
    'deadline:'||r.user_id||':'||c.id||':'||extract(epoch from c.registration_deadline)::text||':'||w.hours
  from public.event_reminders r join public.content c on c.id=r.content_id
  join public.community_members m on m.user_id=r.user_id and m.community_id=c.community_id
  cross join (values(24),(1)) as w(hours)
  where m.status='ACTIVE' and m.role='MEMBER' and exists(select 1 from public.communities co where co.id=c.community_id and co.status='ACTIVE') and c.content_type='EVENT' and c.status='PUBLISHED'
    and c.registration_deadline>now() and c.registration_deadline <= now()+make_interval(hours=>w.hours)
    and (w.hours=1 or c.registration_deadline>now()+interval '1 hour')
  on conflict do nothing;
end $$;
revoke all on function public.generate_deadline_alerts() from public,anon,authenticated;
grant execute on function public.generate_deadline_alerts() to service_role;

create or replace function public.claim_push_deliveries()
returns table(delivery_id uuid,notification_id uuid,user_id uuid,token text,title text,body text,content_id uuid,attempts integer)
language plpgsql security definer set search_path=public as $$
begin
  update public.push_deliveries d set failed_at=now() where d.sent_at is null and d.failed_at is null and d.attempts>=8 and d.lease_until<now();
  -- Cancel stale subscriptions, removed content and departed members before delivery.
  update public.push_deliveries d set failed_at=now()
  from public.notifications n where n.id=d.notification_id and d.sent_at is null and d.failed_at is null
    and (not exists(select 1 from public.device_tokens t where t.id=d.device_id and t.user_id=n.recipient_user_id)
    or (n.community_id is not null and not exists(select 1 from public.community_members m where m.user_id=n.recipient_user_id and m.community_id=n.community_id and m.status='ACTIVE'))
    or (n.community_id is not null and not exists(select 1 from public.communities co where co.id=n.community_id and co.status='ACTIVE'))
    or (n.content_id is not null and not exists(select 1 from public.content c where c.id=n.content_id and c.status<>'REMOVED'))
    or (n.type='EVENT_DEADLINE' and not exists(select 1 from public.event_reminders r join public.content c on c.id=r.content_id
      join public.community_members m on m.community_id=c.community_id and m.user_id=r.user_id
      where r.user_id=n.recipient_user_id and r.content_id=n.content_id and c.status='PUBLISHED' and c.content_type='EVENT'
        and c.registration_deadline>now() and m.status='ACTIVE' and m.role='MEMBER'
        and n.dedupe_key like 'deadline:'||r.user_id||':'||c.id||':'||extract(epoch from c.registration_deadline)::text||':%')));
  return query
  with picked as (
    select d.id from public.push_deliveries d where d.sent_at is null and d.failed_at is null
      and d.available_at<=now() and (d.lease_until is null or d.lease_until<now()) and d.attempts<8
    order by d.available_at for update skip locked limit 50
  ), leased as (
    update public.push_deliveries d set lease_until=now()+interval '5 minutes',attempts=d.attempts+1
    from picked where d.id=picked.id returning d.*
  ) select d.id,n.id,n.recipient_user_id,t.fcm_token,n.title,n.body,n.content_id,d.attempts
    from leased d join public.notifications n on n.id=d.notification_id join public.device_tokens t on t.id=d.device_id;
end $$;
revoke all on function public.claim_push_deliveries() from public,anon,authenticated;
grant execute on function public.claim_push_deliveries() to service_role;

-- Token registration is tied to the authenticated account; rotating sessions may transfer a device.
create or replace function public.register_device_token(p_token text)
returns void language plpgsql security definer set search_path=public as $$
begin
  if auth.uid() is null or length(p_token) not between 20 and 4096 then raise exception 'Invalid token.'; end if;
  insert into public.device_tokens(user_id,fcm_token) values(auth.uid(),p_token)
  on conflict(fcm_token) do update set user_id=auth.uid(),updated_at=now();
end $$;
revoke all on function public.register_device_token(text) from public,anon;
grant execute on function public.register_device_token(text) to authenticated;


create or replace function public.notify_published_content()
returns trigger language plpgsql security definer set search_path=public as $$
begin
  if new.status='PUBLISHED' and (tg_op='INSERT' or old.status='PROCESSING') then
    insert into public.notifications(recipient_user_id,community_id,content_id,type,title,body,dedupe_key)
    select m.user_id,new.community_id,new.id,'NEW_CONTENT','New community content',new.title,
      'published:'||new.id||':'||m.user_id
    from public.community_members m where m.community_id=new.community_id and m.status='ACTIVE' and m.user_id<>new.submitted_by
    on conflict do nothing;
  end if;
  return new;
end $$;
revoke all on function public.notify_published_content() from public,anon,authenticated;
create trigger published_content_alert after insert or update of status on public.content
for each row execute function public.notify_published_content();

