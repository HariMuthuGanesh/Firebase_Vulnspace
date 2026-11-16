-- Preserve reviewed event logistics through the validated publishing RPC.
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
  online_value boolean;
  location_value text := nullif(trim(p_fields->>'location'),'');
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
  if url_value <> '' and (length(url_value) > 2048 or url_value !~* '^https://[^[:space:]@/]+(/[^[:space:]]*)?$') then raise exception 'Enter a valid HTTP or HTTPS URL.'; end if;
  if length(coalesce(p_fields->>'organizer','')) > 200 or length(coalesce(location_value,'')) > 500 then
    raise exception 'Organizer or location is too long.';
  end if;
  if p_fields ? 'is_online' and jsonb_typeof(p_fields->'is_online') not in ('boolean','null') then
    raise exception 'Invalid event mode.';
  end if;
  online_value := (p_fields->>'is_online')::boolean;
  -- Preserve old-client edits when the added fields are absent.
  if p_content_id is not null then
    if not (p_fields ? 'is_online') then online_value := item.is_online; end if;
    if not (p_fields ? 'location') then location_value := item.location; end if;
  end if;
  if exists (
    select 1 from jsonb_each_text(p_fields) where key in ('registration_deadline','start_at','end_at')
      and value <> '' and value !~ '(Z|[+-][0-9]{2}:[0-9]{2})$'
  ) then raise exception 'Dates require an explicit timezone.'; end if;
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
    insert into public.content(community_id,submitted_by,title,description,source_url,content_type,category,status,safety_status,tags,organizer,registration_deadline,start_at,end_at,location,is_online)
    values(p_community_id,auth.uid(),title_value,p_fields->>'description',url_value,type_value,category_value,'PUBLISHED','UNKNOWN',tags_value,p_fields->>'organizer',deadline_value,start_value,end_value,location_value,online_value)
    returning id into result_id;
  else
    update public.content set title=title_value, description=p_fields->>'description', source_url=url_value,
      safety_status=case when source_url = url_value then safety_status else 'UNKNOWN'::public.safety_status end,
      final_url=case when source_url = url_value then final_url else null end,
      source_domain=case when source_url = url_value then source_domain else null end,
      content_type=type_value,category=category_value,status='PUBLISHED',tags=tags_value,
      location=location_value,is_online=online_value,organizer=p_fields->>'organizer',registration_deadline=deadline_value,start_at=start_value,end_at=end_value,updated_at=now()
    where id=p_content_id returning id into result_id;
  end if;
  return result_id;
end $$;
revoke all on function public.save_content(uuid,uuid,jsonb) from public,anon;
grant execute on function public.save_content(uuid,uuid,jsonb) to authenticated;
