-- Migration: Grant table privileges on public.profiles and public.device_tokens
-- Description: Grants table-level SELECT, INSERT, UPDATE privileges to authenticated and service_role roles.
-- Resolves "permission denied for table profiles" during password setup and profile updates.

GRANT SELECT, INSERT, UPDATE ON TABLE public.profiles TO authenticated;
GRANT ALL ON TABLE public.profiles TO service_role;
GRANT SELECT ON TABLE public.profiles TO anon;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.device_tokens TO authenticated;
GRANT ALL ON TABLE public.device_tokens TO service_role;

