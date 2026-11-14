-- Migration: Fix recipient_user_id for notifications and ensure RLS visibility

-- 1. Backfill missing recipient_user_id for head application approval notifications
update public.notifications n
set recipient_user_id = h.applicant_user_id,
    community_id = coalesce(n.community_id, h.community_id)
from public.head_applications h
where n.application_id = h.id
  and n.recipient_user_id is null
  and h.applicant_user_id is not null;

-- 2. Backfill missing recipient_user_id for platform admin new application notifications
update public.notifications n
set recipient_user_id = pa.user_id
from public.platform_admins pa
where n.type = 'NEW_HEAD_APPLICATION'
  and n.recipient_user_id is null
  and pa.user_id is not null;

-- 3. Ensure Platform Admins can read all notifications in public.notifications
drop policy if exists platform_admin_read_notifications on public.notifications;
create policy platform_admin_read_notifications
on public.notifications
for select to authenticated
using (
  exists (
    select 1 from public.platform_admins pa
    where pa.user_id = auth.uid()
  )
);

-- 4. Ensure Recipients can read their own notifications
drop policy if exists notifications_read on public.notifications;
create policy notifications_read on public.notifications
for select to authenticated
using (
  recipient_user_id = auth.uid()
  or exists (
    select 1 from public.platform_admins pa
    where pa.user_id = auth.uid()
  )
  or (
    community_id is not null and exists (
      select 1 from public.community_members cm
      where cm.community_id = notifications.community_id
        and cm.user_id = auth.uid()
        and cm.status = 'ACTIVE'
    )
  )
);
