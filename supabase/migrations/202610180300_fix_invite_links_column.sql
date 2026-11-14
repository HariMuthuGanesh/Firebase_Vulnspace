-- Migration: Align invite_links code column to token_hash
-- Description: Renames column 'code' to 'token_hash' to match all Edge Functions (manage-invite-link, join-community) and Android model.

DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM information_schema.columns 
    WHERE table_schema = 'public' AND table_name = 'invite_links' AND column_name = 'code'
  ) THEN
    ALTER TABLE public.invite_links RENAME COLUMN code TO token_hash;
  END IF;
END $$;

