-- =============================================================================
-- VELTRIX AI — Supabase PostgreSQL Schema, Strict RLS & Private OTP Auth Schema
-- =============================================================================
-- Zero-trust isolation:
-- 1. Every user-facing table in `public` has FORCE ROW LEVEL SECURITY enabled.
-- 2. All policies enforce `auth.uid() = id` or `auth.uid() = user_id`.
-- 3. `anon` has ZERO privileges on all user tables.
-- 4. OTP challenges and rate-limit buckets live in `private_auth`, completely
--    revoked from `anon`, `authenticated`, and `public`, accessible only by
--    `service_role` inside trusted Supabase Edge Functions.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- -----------------------------------------------------------------------------
-- 1. Shared trigger helpers
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.set_updated_at()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public
AS $$
BEGIN
  NEW.updated_at := now();
  RETURN NEW;
END;
$$;

-- Prevent clients from escalating account_role or reassigning immutable ownership
CREATE OR REPLACE FUNCTION public.guard_profile_immutables()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public
AS $$
BEGIN
  IF NEW.id <> OLD.id THEN
    RAISE EXCEPTION 'Profile id is immutable';
  END IF;
  IF NEW.account_role <> OLD.account_role THEN
    RAISE EXCEPTION 'account_role cannot be modified by clients';
  END IF;
  IF NEW.created_at <> OLD.created_at THEN
    RAISE EXCEPTION 'created_at is immutable';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END;
$$;

-- -----------------------------------------------------------------------------
-- 2. public.profiles (1:1 with auth.users)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.profiles (
  id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  display_name text NOT NULL
    CHECK (char_length(btrim(display_name)) BETWEEN 1 AND 120),
  email text
    CHECK (email IS NULL OR char_length(email) <= 254),
  photo_url text
    CHECK (photo_url IS NULL OR char_length(photo_url) <= 1024),
  preferred_language text NOT NULL DEFAULT 'ENGLISH'
    CHECK (preferred_language IN ('ENGLISH', 'HINDI', 'HINGLISH')),
  response_style text NOT NULL DEFAULT 'BALANCED'
    CHECK (response_style IN ('BALANCED', 'CONCISE', 'DETAILED', 'EDUCATIONAL')),
  account_role text NOT NULL DEFAULT 'STANDARD'
    CHECK (account_role IN ('STANDARD')),
  memory_enabled boolean NOT NULL DEFAULT true,
  memory_initialized boolean NOT NULL DEFAULT false,
  education_mode_enabled boolean NOT NULL DEFAULT false,
  school_mode_restricted boolean NOT NULL DEFAULT false,
  history_retention_policy text NOT NULL DEFAULT 'DAYS_30'
    CHECK (history_retention_policy IN ('KEEP_FOREVER', 'DAYS_30', 'DAYS_7', 'SESSION_ONLY')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  last_sign_in_at timestamptz NOT NULL DEFAULT now()
);

DROP TRIGGER IF EXISTS trg_profiles_guard_immutables ON public.profiles;
CREATE TRIGGER trg_profiles_guard_immutables
  BEFORE UPDATE ON public.profiles
  FOR EACH ROW
  EXECUTE FUNCTION public.guard_profile_immutables();

-- -----------------------------------------------------------------------------
-- 3. public.user_settings (Synced assistant preferences per user)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.user_settings (
  user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  theme_preference text NOT NULL DEFAULT 'DARK'
    CHECK (theme_preference IN ('DARK', 'LIGHT', 'SYSTEM')),
  continuous_listening boolean NOT NULL DEFAULT true,
  voice_interruption_enabled boolean NOT NULL DEFAULT true,
  speech_rate real NOT NULL DEFAULT 1.0
    CHECK (speech_rate >= 0.75 AND speech_rate <= 1.5),
  require_action_confirmation boolean NOT NULL DEFAULT true,
  minimal_diagnostics boolean NOT NULL DEFAULT true,
  updated_at timestamptz NOT NULL DEFAULT now()
);

DROP TRIGGER IF EXISTS trg_user_settings_updated_at ON public.user_settings;
CREATE TRIGGER trg_user_settings_updated_at
  BEFORE UPDATE ON public.user_settings
  FOR EACH ROW
  EXECUTE FUNCTION public.set_updated_at();

-- -----------------------------------------------------------------------------
-- 4. public.ai_memories (UID-isolated persistent AI memory)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.ai_memories (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  client_key text
    CHECK (client_key IS NULL OR char_length(client_key) BETWEEN 1 AND 80),
  category text NOT NULL DEFAULT 'PREFERENCE'
    CHECK (category IN (
      'PREFERENCE', 'LANGUAGE_STYLE', 'INTEREST', 'LEARNING',
      'EDUCATIONAL_GOAL', 'PROJECT', 'PERSONAL_FACT'
    )),
  content text NOT NULL
    CHECK (char_length(btrim(content)) BETWEEN 3 AND 500),
  normalized_key text NOT NULL
    CHECK (char_length(btrim(normalized_key)) BETWEEN 1 AND 160),
  source text NOT NULL DEFAULT 'CONVERSATION'
    CHECK (source IN ('USER_EXPLICIT', 'CONVERSATION', 'PROFILE_INIT')),
  confidence double precision NOT NULL DEFAULT 1.0
    CHECK (confidence >= 0.0 AND confidence <= 1.0),
  pinned boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  last_referenced_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ai_memories_user_updated
  ON public.ai_memories (user_id, updated_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS idx_ai_memories_user_client_key
  ON public.ai_memories (user_id, client_key)
  WHERE client_key IS NOT NULL;

DROP TRIGGER IF EXISTS trg_ai_memories_updated_at ON public.ai_memories;
CREATE TRIGGER trg_ai_memories_updated_at
  BEFORE UPDATE ON public.ai_memories
  FOR EACH ROW
  EXECUTE FUNCTION public.set_updated_at();

-- -----------------------------------------------------------------------------
-- 5. public.conversations (UID-isolated history, separate from ai_memories)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.conversations (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
  title text NOT NULL
    CHECK (char_length(btrim(title)) BETWEEN 1 AND 160),
  user_prompt text NOT NULL
    CHECK (char_length(btrim(user_prompt)) BETWEEN 1 AND 4000),
  assistant_response text NOT NULL
    CHECK (char_length(btrim(assistant_response)) BETWEEN 1 AND 8000),
  language text NOT NULL DEFAULT 'ENGLISH'
    CHECK (language IN ('ENGLISH', 'HINDI', 'HINGLISH')),
  safety_classification text NOT NULL DEFAULT 'LOW_RISK'
    CHECK (safety_classification IN ('LOW_RISK', 'REQUIRES_CONFIRMATION', 'NEVER_AUTONOMOUS')),
  mode_tag text NOT NULL DEFAULT 'Gemini 2.5'
    CHECK (char_length(btrim(mode_tag)) BETWEEN 1 AND 80),
  source_channel text NOT NULL DEFAULT 'TEXT'
    CHECK (source_channel IN ('TEXT', 'VOICE')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_conversations_user_created
  ON public.conversations (user_id, created_at DESC);

DROP TRIGGER IF EXISTS trg_conversations_updated_at ON public.conversations;
CREATE TRIGGER trg_conversations_updated_at
  BEFORE UPDATE ON public.conversations
  FOR EACH ROW
  EXECUTE FUNCTION public.set_updated_at();

-- -----------------------------------------------------------------------------
-- 6. Strict Row Level Security (RLS) & Least-Privilege Grants
-- -----------------------------------------------------------------------------
REVOKE ALL ON TABLE public.profiles FROM anon, public;
REVOKE ALL ON TABLE public.user_settings FROM anon, public;
REVOKE ALL ON TABLE public.ai_memories FROM anon, public;
REVOKE ALL ON TABLE public.conversations FROM anon, public;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.profiles TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.user_settings TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.ai_memories TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.conversations TO authenticated;

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profiles FORCE ROW LEVEL SECURITY;

ALTER TABLE public.user_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_settings FORCE ROW LEVEL SECURITY;

ALTER TABLE public.ai_memories ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_memories FORCE ROW LEVEL SECURITY;

ALTER TABLE public.conversations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.conversations FORCE ROW LEVEL SECURITY;

-- profiles policies
DROP POLICY IF EXISTS profiles_select_own ON public.profiles;
CREATE POLICY profiles_select_own ON public.profiles
  FOR SELECT TO authenticated
  USING (auth.uid() = id);

DROP POLICY IF EXISTS profiles_insert_own ON public.profiles;
CREATE POLICY profiles_insert_own ON public.profiles
  FOR INSERT TO authenticated
  WITH CHECK (auth.uid() = id AND account_role = 'STANDARD');

DROP POLICY IF EXISTS profiles_update_own ON public.profiles;
CREATE POLICY profiles_update_own ON public.profiles
  FOR UPDATE TO authenticated
  USING (auth.uid() = id)
  WITH CHECK (auth.uid() = id AND account_role = 'STANDARD');

DROP POLICY IF EXISTS profiles_delete_own ON public.profiles;
CREATE POLICY profiles_delete_own ON public.profiles
  FOR DELETE TO authenticated
  USING (auth.uid() = id);

-- user_settings policies
DROP POLICY IF EXISTS user_settings_select_own ON public.user_settings;
CREATE POLICY user_settings_select_own ON public.user_settings
  FOR SELECT TO authenticated
  USING (auth.uid() = user_id);

DROP POLICY IF EXISTS user_settings_insert_own ON public.user_settings;
CREATE POLICY user_settings_insert_own ON public.user_settings
  FOR INSERT TO authenticated
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS user_settings_update_own ON public.user_settings;
CREATE POLICY user_settings_update_own ON public.user_settings
  FOR UPDATE TO authenticated
  USING (auth.uid() = user_id)
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS user_settings_delete_own ON public.user_settings;
CREATE POLICY user_settings_delete_own ON public.user_settings
  FOR DELETE TO authenticated
  USING (auth.uid() = user_id);

-- ai_memories policies
DROP POLICY IF EXISTS ai_memories_select_own ON public.ai_memories;
CREATE POLICY ai_memories_select_own ON public.ai_memories
  FOR SELECT TO authenticated
  USING (auth.uid() = user_id);

DROP POLICY IF EXISTS ai_memories_insert_own ON public.ai_memories;
CREATE POLICY ai_memories_insert_own ON public.ai_memories
  FOR INSERT TO authenticated
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS ai_memories_update_own ON public.ai_memories;
CREATE POLICY ai_memories_update_own ON public.ai_memories
  FOR UPDATE TO authenticated
  USING (auth.uid() = user_id)
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS ai_memories_delete_own ON public.ai_memories;
CREATE POLICY ai_memories_delete_own ON public.ai_memories
  FOR DELETE TO authenticated
  USING (auth.uid() = user_id);

-- conversations policies
DROP POLICY IF EXISTS conversations_select_own ON public.conversations;
CREATE POLICY conversations_select_own ON public.conversations
  FOR SELECT TO authenticated
  USING (auth.uid() = user_id);

DROP POLICY IF EXISTS conversations_insert_own ON public.conversations;
CREATE POLICY conversations_insert_own ON public.conversations
  FOR INSERT TO authenticated
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS conversations_update_own ON public.conversations;
CREATE POLICY conversations_update_own ON public.conversations
  FOR UPDATE TO authenticated
  USING (auth.uid() = user_id)
  WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS conversations_delete_own ON public.conversations;
CREATE POLICY conversations_delete_own ON public.conversations
  FOR DELETE TO authenticated
  USING (auth.uid() = user_id);

-- -----------------------------------------------------------------------------
-- 7. Private Schema for Hashed Email OTP Challenges & Rate Limits
--    Completely hidden from PostgREST (`anon` and `authenticated` revoked).
-- -----------------------------------------------------------------------------
CREATE SCHEMA IF NOT EXISTS private_auth;
REVOKE ALL ON SCHEMA private_auth FROM PUBLIC, anon, authenticated;
GRANT USAGE ON SCHEMA private_auth TO service_role;

CREATE TABLE IF NOT EXISTS private_auth.otp_challenges (
  email_hash text PRIMARY KEY,
  otp_hash text NOT NULL,
  salt text NOT NULL,
  created_at_ms bigint NOT NULL,
  expires_at_ms bigint NOT NULL,
  attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  max_attempts integer NOT NULL DEFAULT 5 CHECK (max_attempts BETWEEN 1 AND 10),
  consumed boolean NOT NULL DEFAULT false,
  delivery_failed boolean NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS private_auth.otp_rate_limits (
  bucket_key text PRIMARY KEY,
  window_start_ms bigint NOT NULL,
  request_count integer NOT NULL DEFAULT 0 CHECK (request_count >= 0),
  updated_at_ms bigint NOT NULL
);

REVOKE ALL ON ALL TABLES IN SCHEMA private_auth FROM PUBLIC, anon, authenticated;
GRANT ALL ON ALL TABLES IN SCHEMA private_auth TO service_role;

-- Atomic rate-limit increment (parameterized, race-free via row lock)
CREATE OR REPLACE FUNCTION private_auth.check_and_increment_rate_limit(
  p_bucket_key text,
  p_now_ms bigint,
  p_window_ms bigint,
  p_max_requests integer
)
RETURNS TABLE(allowed boolean, retry_after_seconds integer)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = private_auth
AS $$
DECLARE
  v_row private_auth.otp_rate_limits%ROWTYPE;
  v_remaining_ms bigint;
BEGIN
  INSERT INTO private_auth.otp_rate_limits (bucket_key, window_start_ms, request_count, updated_at_ms)
  VALUES (p_bucket_key, p_now_ms, 0, p_now_ms)
  ON CONFLICT (bucket_key) DO NOTHING;

  SELECT * INTO v_row
  FROM private_auth.otp_rate_limits
  WHERE bucket_key = p_bucket_key
  FOR UPDATE;

  IF (p_now_ms - v_row.window_start_ms) >= p_window_ms THEN
    UPDATE private_auth.otp_rate_limits
    SET window_start_ms = p_now_ms,
        request_count = 1,
        updated_at_ms = p_now_ms
    WHERE bucket_key = p_bucket_key;
    RETURN QUERY SELECT true, 0;
    RETURN;
  END IF;

  IF v_row.request_count >= p_max_requests THEN
    v_remaining_ms := GREATEST(1000, p_window_ms - (p_now_ms - v_row.window_start_ms));
    RETURN QUERY SELECT false, CEIL(v_remaining_ms / 1000.0)::integer;
    RETURN;
  END IF;

  UPDATE private_auth.otp_rate_limits
  SET request_count = v_row.request_count + 1,
      updated_at_ms = p_now_ms
  WHERE bucket_key = p_bucket_key;

  RETURN QUERY SELECT true, 0;
END;
$$;

REVOKE ALL ON FUNCTION private_auth.check_and_increment_rate_limit(text, bigint, bigint, integer)
  FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION private_auth.check_and_increment_rate_limit(text, bigint, bigint, integer)
  TO service_role;

-- -----------------------------------------------------------------------------
-- 8. Service-role-only RPC wrappers (avoids exposing private_auth to PostgREST)
-- -----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.veltrix_otp_check_rate_limit(
  p_bucket_key text,
  p_now_ms bigint,
  p_window_ms bigint,
  p_max_requests integer
)
RETURNS TABLE(allowed boolean, retry_after_seconds integer)
LANGUAGE sql
SECURITY DEFINER
SET search_path = private_auth
AS $$
  SELECT allowed, retry_after_seconds
  FROM private_auth.check_and_increment_rate_limit(
    p_bucket_key, p_now_ms, p_window_ms, p_max_requests
  );
$$;

CREATE OR REPLACE FUNCTION public.veltrix_otp_get_challenge(p_email_hash text)
RETURNS SETOF private_auth.otp_challenges
LANGUAGE sql
SECURITY DEFINER
SET search_path = private_auth
AS $$
  SELECT * FROM private_auth.otp_challenges WHERE email_hash = p_email_hash LIMIT 1;
$$;

CREATE OR REPLACE FUNCTION public.veltrix_otp_upsert_challenge(
  p_email_hash text,
  p_otp_hash text,
  p_salt text,
  p_created_at_ms bigint,
  p_expires_at_ms bigint,
  p_max_attempts integer
)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = private_auth
AS $$
  INSERT INTO private_auth.otp_challenges (
    email_hash, otp_hash, salt, created_at_ms, expires_at_ms, attempts, max_attempts, consumed, delivery_failed
  )
  VALUES (
    p_email_hash, p_otp_hash, p_salt, p_created_at_ms, p_expires_at_ms, 0, p_max_attempts, false, false
  )
  ON CONFLICT (email_hash) DO UPDATE SET
    otp_hash = EXCLUDED.otp_hash,
    salt = EXCLUDED.salt,
    created_at_ms = EXCLUDED.created_at_ms,
    expires_at_ms = EXCLUDED.expires_at_ms,
    attempts = 0,
    max_attempts = EXCLUDED.max_attempts,
    consumed = false,
    delivery_failed = false;
$$;

CREATE OR REPLACE FUNCTION public.veltrix_otp_mark_delivery_failed(p_email_hash text)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = private_auth
AS $$
  UPDATE private_auth.otp_challenges
  SET delivery_failed = true
  WHERE email_hash = p_email_hash;
$$;

CREATE OR REPLACE FUNCTION public.veltrix_otp_increment_attempts(
  p_email_hash text,
  p_next_attempts integer
)
RETURNS void
LANGUAGE sql
SECURITY DEFINER
SET search_path = private_auth
AS $$
  UPDATE private_auth.otp_challenges
  SET attempts = GREATEST(attempts, p_next_attempts)
  WHERE email_hash = p_email_hash;
$$;

CREATE OR REPLACE FUNCTION public.veltrix_otp_consume_challenge(p_email_hash text)
RETURNS boolean
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = private_auth
AS $$
DECLARE
  v_updated integer;
BEGIN
  UPDATE private_auth.otp_challenges
  SET consumed = true
  WHERE email_hash = p_email_hash
    AND consumed = false
    AND delivery_failed = false;
  GET DIAGNOSTICS v_updated = ROW_COUNT;
  RETURN v_updated > 0;
END;
$$;

REVOKE ALL ON FUNCTION public.veltrix_otp_check_rate_limit(text, bigint, bigint, integer) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.veltrix_otp_get_challenge(text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.veltrix_otp_upsert_challenge(text, text, text, bigint, bigint, integer) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.veltrix_otp_mark_delivery_failed(text) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.veltrix_otp_increment_attempts(text, integer) FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.veltrix_otp_consume_challenge(text) FROM PUBLIC, anon, authenticated;

GRANT EXECUTE ON FUNCTION public.veltrix_otp_check_rate_limit(text, bigint, bigint, integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.veltrix_otp_get_challenge(text) TO service_role;
GRANT EXECUTE ON FUNCTION public.veltrix_otp_upsert_challenge(text, text, text, bigint, bigint, integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.veltrix_otp_mark_delivery_failed(text) TO service_role;
GRANT EXECUTE ON FUNCTION public.veltrix_otp_increment_attempts(text, integer) TO service_role;
GRANT EXECUTE ON FUNCTION public.veltrix_otp_consume_challenge(text) TO service_role;

