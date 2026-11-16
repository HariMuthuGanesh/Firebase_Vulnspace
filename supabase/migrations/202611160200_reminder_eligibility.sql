-- Retain deadline and start reminders; undated or concluded events cannot subscribe.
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
        (c.start_at is not null and c.start_at > now())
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

