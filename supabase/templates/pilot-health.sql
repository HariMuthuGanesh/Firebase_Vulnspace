-- Read-only operational checks. Run with an administrator connection.
select state, count(*) from public.processing_jobs
where created_at > now()-interval '24 hours' group by state;

select count(*) as expired_link_leases from public.processing_jobs
where state='RUNNING' and lease_until<now();

select count(*) as failed_submissions from public.content
where status='PROCESSING_FAILED' and updated_at>now()-interval '24 hours';

-- Column names match the durable push outbox migration.
select count(*) as pending_push_deliveries from public.push_deliveries
where sent_at is null and failed_at is null;
