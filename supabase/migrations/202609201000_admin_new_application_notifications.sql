-- Migration: Notify platform admins when a new Community Head application is submitted.

create or replace function public.notify_new_head_application()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  insert into public.notifications (
    recipient_user_id,
    application_id,
    title,
    body,
    type
  )
  select
    pa.user_id,
    new.id,
    'New Community Application',
    format(
      'New application from %s to create community ''%s''.',
      new.full_name,
      new.proposed_community_name
    ),
    'NEW_HEAD_APPLICATION'
  from public.platform_admins pa
  where pa.user_id is not null;

  return new;
end;
$$;

revoke all on function public.notify_new_head_application() from public, anon, authenticated;

drop trigger if exists new_head_application_notification on public.head_applications;
create trigger new_head_application_notification
after insert on public.head_applications
for each row
when (new.status = 'PENDING')
execute function public.notify_new_head_application();
