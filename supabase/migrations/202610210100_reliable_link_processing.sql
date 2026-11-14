-- All claims/completions are service-only. Serialize per user and community URL.
alter table public.processing_jobs add column if not exists lease_until timestamptz;
create index if not exists processing_jobs_user_created on public.processing_jobs(submitted_by, created_at);
create index if not exists processing_jobs_community_created on public.processing_jobs(community_id, created_at);

create or replace function public.begin_link_submission(p_user uuid, p_community uuid, p_url text, p_domain text, p_category public.content_category)
returns jsonb language plpgsql security definer set search_path = public as $$
declare item public.content; job public.processing_jobs; kind public.content_type;
begin
  perform pg_advisory_xact_lock(hashtextextended(p_user::text, 0));
  perform pg_advisory_xact_lock(hashtextextended(p_community::text, 1));
  if not exists(select 1 from community_members m join communities c on c.id=m.community_id
    where m.community_id=p_community and m.user_id=p_user and m.status='ACTIVE' and c.status='ACTIVE') then
    return jsonb_build_object('status','FORBIDDEN');
  end if;
  if length(p_url) not between 1 and 2048 then raise exception 'Invalid URL'; end if;
  select * into item from content where community_id=p_community and source_url=p_url and status<>'REMOVED' for update;
  if item.id is not null then
    if item.submitted_by<>p_user or item.status not in ('PROCESSING','PROCESSING_FAILED') then
      return jsonb_build_object('status','DUPLICATE');
    end if;
    if item.extracted_data->>'state'='READY' and item.status='PROCESSING' then
      return jsonb_build_object('status','READY','content_id',item.id,'metadata',to_jsonb(item));
    end if;
    if exists(select 1 from processing_jobs where content_id=item.id and state='RUNNING' and lease_until>now()) then
      return jsonb_build_object('status','PROCESSING','content_id',item.id);
    end if;
  end if;
  if (select count(*) from processing_jobs where submitted_by=p_user and created_at>now()-interval '1 hour') >= 20
    or (select count(*) from processing_jobs where community_id=p_community and created_at>now()-interval '1 hour') >= 200
    or (select count(*) from processing_jobs where submitted_by=p_user and state='RUNNING' and lease_until>now()) >= 2 then
    return jsonb_build_object('status','RATE_LIMITED');
  end if;
  kind := case when p_category in ('CTF','HACKATHON','INTERNSHIP','CONFERENCE','WORKSHOP') then 'EVENT'::content_type else 'RESOURCE'::content_type end;
  if item.id is null then
    insert into content(community_id,submitted_by,title,source_url,source_domain,category,content_type,status,safety_status)
    values(p_community,p_user,p_domain,p_url,p_domain,p_category,kind,'PROCESSING','UNKNOWN') returning * into item;
  else
    update processing_jobs set state='FAILED',finished_at=now(),error_message='Processing lease expired'
      where content_id=item.id and state='RUNNING';
    update content set status='PROCESSING',safety_status='UNKNOWN',extracted_data='{}',updated_at=now() where id=item.id;
  end if;
  insert into processing_jobs(content_id,community_id,submitted_by,source_url,state,attempts,started_at,lease_until)
    values(item.id,p_community,p_user,p_url,'RUNNING',1,now(),now()+interval '30 seconds') returning * into job;
  return jsonb_build_object('status','CLAIMED','content_id',item.id,'job_id',job.id);
end $$;

create or replace function public.finish_link_submission(p_job uuid, p_result text, p_metadata jsonb)
returns boolean language plpgsql security definer set search_path = public as $$
declare job public.processing_jobs; item public.content;
begin
  -- Same lock order as begin/save/remove: content first, then job.
  select c.* into item from content c join processing_jobs j on j.content_id=c.id where j.id=p_job for update of c;
  select * into job from processing_jobs where id=p_job for update;
  if job.id is null or job.state<>'RUNNING' or job.lease_until<=now() or item.status<>'PROCESSING' then return false; end if;
  if p_result not in ('READY','FAILED','BLOCKED') then raise exception 'Invalid result'; end if;
  if not exists(select 1 from community_members m join communities c on c.id=m.community_id
    where m.community_id=job.community_id and m.user_id=job.submitted_by and m.status='ACTIVE' and c.status='ACTIVE') then
    p_result := 'FAILED';
  end if;
  update content set
    title=case when p_result='READY' then left(coalesce(nullif(p_metadata->>'title',''),source_domain),200) else title end,
    description=case when p_result='READY' then left(p_metadata->>'description',500) else description end,
    organizer=case when p_result='READY' then left(p_metadata->>'organizer',120) else organizer end,
    final_url=p_metadata->>'final_url',
    safety_status=case when p_result='BLOCKED' then 'BLOCKED'::safety_status
      when p_result='FAILED' then 'UNKNOWN'::safety_status
      when p_metadata->>'safety_status'='NEEDS_REVIEW' then 'NEEDS_REVIEW'::safety_status else 'LOW_RISK'::safety_status end,
    status=case when p_result='BLOCKED' then 'REMOVED'::content_status when p_result='FAILED' then 'PROCESSING_FAILED'::content_status else 'PROCESSING'::content_status end,
    extracted_data=jsonb_build_object('state',p_result),last_checked_at=now(),updated_at=now()
    where id=item.id;
  update processing_jobs set state=case when p_result='FAILED' then 'FAILED' else 'SUCCEEDED' end,
    finished_at=now(),lease_until=null,error_message=case when p_result='FAILED' then 'Page could not be processed' end where id=p_job;
  insert into audit_logs(community_id,actor_id,action,target_type,target_id,metadata)
    values(job.community_id,job.submitted_by,'CONTENT_SUBMITTED','CONTENT',item.id,jsonb_build_object('result',p_result));
  return true;
end $$;

-- A client cannot publish a draft while its extraction is running.
create or replace function public.guard_running_link() returns trigger language plpgsql set search_path=public as $$
begin
  if new.status='PUBLISHED' and old.status='PROCESSING' and exists
    (select 1 from processing_jobs where content_id=old.id and state='RUNNING' and lease_until>now()) then
    raise exception 'This link is still processing. Try again shortly.';
  end if;
  return new;
end $$;
create trigger guard_running_link before update on public.content for each row execute function public.guard_running_link();

revoke all on function public.begin_link_submission(uuid,uuid,text,text,public.content_category) from public,anon,authenticated;
revoke all on function public.finish_link_submission(uuid,text,jsonb) from public,anon,authenticated;
grant execute on function public.begin_link_submission(uuid,uuid,text,text,public.content_category) to service_role;
grant execute on function public.finish_link_submission(uuid,text,jsonb) to service_role;
