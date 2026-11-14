-- Migration: Revoke direct client insert on head_applications
-- Applications must be submitted via the submit-head-application Edge Function

revoke insert on table public.head_applications from anon, authenticated;
drop policy if exists head_app_insert on public.head_applications;

