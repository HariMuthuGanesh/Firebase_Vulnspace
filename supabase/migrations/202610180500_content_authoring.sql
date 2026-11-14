-- Only validated RPCs may mutate content from a client. Extraction uses service_role.
revoke insert, update, delete on public.content from authenticated;
alter table public.content drop constraint if exists source_url_not_empty;
drop index if exists public.content_unique_source_per_community;
create unique index content_unique_source_per_community on public.content(community_id, md5(source_url))
where status <> 'REMOVED' and source_url <> '';
create policy author_read_draft on public.content for select to authenticated
using (submitted_by = auth.uid() and public.is_active_member(community_id) and status <> 'REMOVED');

create or replace function public.save_content(p_community_id uuid, p_content_id uuid, p_fields jsonb)
returns uuid language plpgsql security definer set search_path = public as $$
declare
  item public.content;
  result_id uuid;
  category_value public.content_category;
  type_value public.content_type;
  title_value text := trim(p_fields->>'title');
  url_value text := trim(coalesce(p_fields->>'source_url', ''));
  tags_value text[];
  deadline_value timestamptz;
  start_value timestamptz;
  end_value timestamptz;
begin
  if not public.is_active_member(p_community_id) then raise exception 'Active membership required.'; end if;
  if p_content_id is not null then
    select * into item from public.content where id = p_content_id for update;
    if item.id is null or item.community_id <> p_community_id or item.status = 'REMOVED'
      or (item.submitted_by <> auth.uid() and not public.is_community_head(p_community_id)) then raise exception 'Content is not editable.'; end if;
    if item.safety_status = 'BLOCKED' then raise exception 'Blocked content cannot be published.'; end if;
  end if;
  if title_value is null or length(title_value) not between 1 and 200 then raise exception 'Title must be 1–200 characters.'; end if;
  if length(coalesce(p_fields->>'description','')) > 10000 then raise exception 'Description is too long.'; end if;
  category_value := (p_fields->>'category')::public.content_category;
  if category_value is null then raise exception 'Choose a category.'; end if;
  type_value := case when category_value in ('CTF','HACKATHON','INTERNSHIP','CONFERENCE','WORKSHOP') then 'EVENT'::public.content_type else 'RESOURCE'::public.content_type end;
  if url_value <> '' and (length(url_value) > 2048 or url_value !~* '^https?://[^[:space:]/]+') then raise exception 'Enter a valid HTTP or HTTPS URL.'; end if;
  -- No URL fetching occurs in this RPC. Unscreened manual links remain UNKNOWN.
  select coalesce(array_agg(distinct trim(value)), '{}') into tags_value from jsonb_array_elements_text(coalesce(p_fields->'tags','[]')) where trim(value) <> '';
  if cardinality(tags_value) > 12 or exists (select 1 from unnest(tags_value) t where length(t) > 40) then raise exception 'Use up to 12 tags of 40 characters.'; end if;
  if type_value = 'EVENT' then
    deadline_value := nullif(p_fields->>'registration_deadline','')::timestamptz;
    start_value := nullif(p_fields->>'start_at','')::timestamptz;
    end_value := nullif(p_fields->>'end_at','')::timestamptz;
    if end_value < start_value then raise exception 'End date must follow start date.'; end if;
  end if;
  if p_content_id is null then
    insert into public.content(community_id,submitted_by,title,description,source_url,content_type,category,status,safety_status,tags,organizer,registration_deadline,start_at,end_at)
    values(p_community_id,auth.uid(),title_value,p_fields->>'description',url_value,type_value,category_value,'PUBLISHED','UNKNOWN',tags_value,p_fields->>'organizer',deadline_value,start_value,end_value)
    returning id into result_id;
  else
    update public.content set title=title_value, description=p_fields->>'description', source_url=url_value,
      safety_status=case when source_url = url_value then safety_status else 'UNKNOWN'::public.safety_status end,
      final_url=case when source_url = url_value then final_url else null end,
      source_domain=case when source_url = url_value then source_domain else null end,
      content_type=type_value,category=category_value,status='PUBLISHED',tags=tags_value,
      organizer=p_fields->>'organizer',registration_deadline=deadline_value,start_at=start_value,end_at=end_value,updated_at=now()
    where id=p_content_id returning id into result_id;
  end if;
  return result_id;
end $$;
revoke all on function public.save_content(uuid,uuid,jsonb) from public,anon;
grant execute on function public.save_content(uuid,uuid,jsonb) to authenticated;

create or replace function public.remove_content(p_content_id uuid)
returns void language plpgsql security definer set search_path = public as $$
begin
  update public.content set status='REMOVED',updated_at=now()
  where id=p_content_id and public.is_active_member(community_id)
    and (submitted_by=auth.uid() or public.is_community_head(community_id));
  if not found then raise exception 'Content is not editable.'; end if;
end $$;
revoke all on function public.remove_content(uuid) from public,anon;
grant execute on function public.remove_content(uuid) to authenticated;
