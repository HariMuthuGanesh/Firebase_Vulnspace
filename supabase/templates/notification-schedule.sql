-- Run after migrations, Edge Function deployment, and adding these Vault secrets:
--   vulnspace_project_url: https://<project-ref>.supabase.co
--   notification_worker_secret: same value as Edge secret NOTIFICATION_WORKER_SECRET
-- Secrets are entered through the Supabase Vault UI, never committed here.
create extension if not exists pg_cron;
create extension if not exists pg_net with schema extensions;

select cron.unschedule(jobid) from cron.job where jobname='vulnspace-notifications';
select cron.schedule('vulnspace-notifications','* * * * *', $job$
  select net.http_post(
    url := (select decrypted_secret from vault.decrypted_secrets where name='vulnspace_project_url') || '/functions/v1/deliver-notifications',
    headers := jsonb_build_object('Content-Type','application/json','x-worker-secret',
      (select decrypted_secret from vault.decrypted_secrets where name='notification_worker_secret')),
    body := '{}'::jsonb,
    timeout_milliseconds := 10000
  );
$job$);
