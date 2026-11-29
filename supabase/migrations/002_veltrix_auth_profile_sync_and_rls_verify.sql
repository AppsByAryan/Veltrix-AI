-- =============================================================================
-- VELTRIX AI — Stage 2 Migration: User App Data, Auth Profile Sync Trigger,
-- Ownership Immutability Guards & Composite Performance Indexes
-- =============================================================================
-- Complements 001_veltrix_schema.sql for full Supabase Auth support:
--   - Email/Password registration & login
--   - Google OAuth (PKCE)
--   - Passwordless Email OTP
--   - Password reset
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Ownership immutability guard for all user_id-scoped tables
--    Prevents authenticated callers from reassigning row ownership on UPDATE.
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.guard_user_id_immutable()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public
AS $$
BEGIN
  IF NEW.user_id <> OLD.user_id THEN
    RAISE EXCEPTION 'user_id ownership is immutable';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END;
$$;

-- Apply immutability trigger to existing user-scoped tables
DROP TRIGGER IF EXISTS trg_user_settings_updated_at ON public.user_settings;
CREATE TRIGGER trg_user_settings_guard_owner
  BEFORE UPDATE ON public.user_settings
  FOR EACH ROW
  EXECUTE FUNCTION public.guard_user_id_immutable();

DROP TRIGGER IF EXISTS trg_ai_memories_updated_at ON public.ai_memories;
CREATE TRIGGER trg_ai_memories_guard_owner
  BEFORE UPDATE ON public.ai_memories
  FOR EACH ROW
  EXECUTE FUNCTION public.guard_user_id_immutable();

DROP TRIGGER IF EXISTS trg_conversations_updated_at ON public.conversations;
CREATE TRIGGER trg_conversations_guard_owner
  BEFORE UPDATE ON public.conversations
  FOR EACH ROW
  EXECUTE FUNCTION public.guard_user_id_immutable();

-- -----------------------------------------------------------------------------
-- 2. public.user_app_data (Structured user-specific application data per key)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.user_app_data (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  data_key text NOT NULL
    CHECK (char_length(btrim(data_key)) BETWEEN 1 AND 120),
  payload jsonb NOT NULL DEFAULT '{}'::jsonb
    CHECK (jsonb_typeof(payload) = 'object' AND octet_length(payload::text) <= 65536),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, data_key)
);

CREATE INDEX IF NOT EXISTS idx_user_app_data_user_updated
  ON public.user_app_data (user_id, updated_at DESC);

DROP TRIGGER IF EXISTS trg_user_app_data_guard_owner ON public.user_app_data;
CREATE TRIGGER trg_user_app_data_guard_owner
  BEFORE UPDATE ON public.user_app_data
  FOR EACH ROW
  EXECUTE FUNCTION public.guard_user_id_immutable();

REVOKE ALL ON TABLE public.user_app_data FROM anon, public;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.user_app_data TO authenticated;

ALTER TABLE public.user_app_data ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_app_data FORCE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS user_app_data_select_own ON public.user_app_data;
CREATE POLICY user_app_data_select_own ON public.user_app_data
  FOR SELECT TO authenticated
  USING (auth.uid() = user_id);

DROP POLICY IF EXISTS user_app_data_insert_own ON public.user_app_data;
CREATE POLICY user_app_data_insert_own ON public.user_app_data
  FOR INSERT TO authenticated
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS user_app_data_update_own ON public.user_app_data;
CREATE POLICY user_app_data_update_own ON public.user_app_data
  FOR UPDATE TO authenticated
  USING (auth.uid() = user_id)
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS user_app_data_delete_own ON public.user_app_data;
CREATE POLICY user_app_data_delete_own ON public.user_app_data
  FOR DELETE TO authenticated
  USING (auth.uid() = user_id);

-- -----------------------------------------------------------------------------
-- 3. Automatic profile + settings bootstrap on auth.users creation
--    Works seamlessly across Email/Password, Google OAuth, and Email OTP sign-up.
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.handle_new_auth_user()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
  v_raw_name text;
  v_display_name text;
  v_photo_url text;
BEGIN
  v_raw_name := COALESCE(
    NULLIF(btrim(NEW.raw_user_meta_data ->> 'full_name'), ''),
    NULLIF(btrim(NEW.raw_user_meta_data ->> 'name'), ''),
    NULLIF(btrim(NEW.raw_user_meta_data ->> 'display_name'), ''),
    NULLIF(split_part(COALESCE(NEW.email, ''), '@', 1), ''),
    'VELTRIX User'
  );
  v_display_name := left(v_raw_name, 120);

  v_photo_url := NULLIF(btrim(COALESCE(
    NEW.raw_user_meta_data ->> 'avatar_url',
    NEW.raw_user_meta_data ->> 'picture',
    ''
  )), '');
  IF v_photo_url IS NOT NULL THEN
    v_photo_url := left(v_photo_url, 1024);
  END IF;

  INSERT INTO public.profiles (
    id,
    display_name,
    email,
    photo_url,
    account_role
  )
  VALUES (
    NEW.id,
    v_display_name,
    CASE WHEN NEW.email IS NOT NULL THEN left(NEW.email, 254) ELSE NULL END,
    v_photo_url,
    'STANDARD'
  )
  ON CONFLICT (id) DO NOTHING;

  INSERT INTO public.user_settings (user_id)
  VALUES (NEW.id)
  ON CONFLICT (user_id) DO NOTHING;

  RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.handle_new_auth_user() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS on_auth_user_created_veltrix ON auth.users;
CREATE TRIGGER on_auth_user_created_veltrix
  AFTER INSERT ON auth.users
  FOR EACH ROW
  EXECUTE FUNCTION public.handle_new_auth_user();

-- -----------------------------------------------------------------------------
-- 4. Composite performance indexes for AI Memory & Conversation History
-- -----------------------------------------------------------------------------
CREATE INDEX IF NOT EXISTS idx_ai_memories_user_pinned_updated
  ON public.ai_memories (user_id, pinned DESC, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_conversations_user_channel_created
  ON public.conversations (user_id, source_channel, created_at DESC);
