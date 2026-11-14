-- Migration: Enable Realtime publications for community_members and ensure audit_logs realtime
-- Allows member removals, additions, and updates to immediately trigger client-side updates.

do $$
begin
  alter publication supabase_realtime add table public.community_members;
exception when others then null;
end $$;

do $$
begin
  alter publication supabase_realtime add table public.audit_logs;
exception when others then null;
end $$;

