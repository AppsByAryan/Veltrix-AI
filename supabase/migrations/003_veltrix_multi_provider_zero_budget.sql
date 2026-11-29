-- ============================================================================
-- VELTRIX AI — Migration 003: Multi-Provider & Zero-Budget Protection
-- ============================================================================
-- Adds:
-- 1. public.ai_service_config      — Singleton emergency kill switch, per-user
--                                    daily/monthly limits, rate-limit window,
--                                    strict free-model allowlist, and hard
--                                    CHECK (allow_paid_fallback = false).
-- 2. public.ai_usage_logs          — Server-written per-user/provider/model
--                                    Free Tier usage audit log (read-only for
--                                    the owning authenticated user).
-- 3. private_auth.ai_rate_limits   — Private rolling-window rate-limit table
--                                    inaccessible to anon/authenticated clients.
-- 4. public.veltrix_check_and_consume_free_quota(...)
--                                  — Atomic SECURITY DEFINER RPC enforcing
--                                    kill switch -> free model allowlist ->
--                                    rolling rate limit -> daily quota ->
--                                    monthly quota -> usage log insert.
-- 5. public.veltrix_get_free_quota_status(...)
--                                  — SECURITY DEFINER RPC returning current
--                                    quota counters and kill switch status.
--
-- SECURITY INVARIANTS:
-- - BYOK API keys are NEVER stored in PostgreSQL or sent to Supabase.
-- - Paid fallback is structurally prohibited via CHECK (allow_paid_fallback = false).
-- - All tables enforce FORCE ROW LEVEL SECURITY.
-- ============================================================================

CREATE SCHEMA IF NOT EXISTS private_auth;
REVOKE ALL ON SCHEMA private_auth FROM PUBLIC, anon, authenticated;
GRANT USAGE ON SCHEMA private_auth TO service_role;

-- ----------------------------------------------------------------------------
-- 1. Zero-Budget Free Tier Configuration & Emergency Kill Switch
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.ai_service_config (
    id integer PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    free_tier_enabled boolean NOT NULL DEFAULT true,
    kill_switch_message text NOT NULL DEFAULT 'VELTRIX Free Tier is temporarily paused by the administrator. You can switch to Bring Your Own API Key (BYOK) in AI Provider Settings.',
    free_daily_limit_per_user integer NOT NULL DEFAULT 30 CHECK (free_daily_limit_per_user > 0 AND free_daily_limit_per_user <= 10000),
    free_monthly_limit_per_user integer NOT NULL DEFAULT 300 CHECK (free_monthly_limit_per_user > 0 AND free_monthly_limit_per_user <= 100000),
    rate_limit_window_seconds integer NOT NULL DEFAULT 60 CHECK (rate_limit_window_seconds >= 5 AND rate_limit_window_seconds <= 3600),
    rate_limit_max_requests integer NOT NULL DEFAULT 8 CHECK (rate_limit_max_requests > 0 AND rate_limit_max_requests <= 500),
    allowed_free_models text[] NOT NULL DEFAULT ARRAY[
        'gemini-2.5-flash',
        'gemini-2.5-flash-lite',
        'gemini-2.5-flash-native-audio-preview-12-2025'
    ],
    allow_paid_fallback boolean NOT NULL DEFAULT false CHECK (allow_paid_fallback = false),
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO public.ai_service_config (
    id,
    free_tier_enabled,
    free_daily_limit_per_user,
    free_monthly_limit_per_user,
    rate_limit_window_seconds,
    rate_limit_max_requests,
    allowed_free_models,
    allow_paid_fallback
)
VALUES (
    1,
    true,
    30,
    300,
    60,
    8,
    ARRAY[
        'gemini-2.5-flash',
        'gemini-2.5-flash-lite',
        'gemini-2.5-flash-native-audio-preview-12-2025'
    ],
    false
)
ON CONFLICT (id) DO NOTHING;

ALTER TABLE public.ai_service_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_service_config FORCE ROW LEVEL SECURITY;

REVOKE ALL ON public.ai_service_config FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.ai_service_config TO authenticated;
GRANT ALL ON public.ai_service_config TO service_role;

DROP POLICY IF EXISTS "ai_service_config_read_authenticated" ON public.ai_service_config;
CREATE POLICY "ai_service_config_read_authenticated"
    ON public.ai_service_config
    FOR SELECT
    TO authenticated
    USING (true);

-- ----------------------------------------------------------------------------
-- 2. Per-User Free Tier Usage Logs (Read-Only for Owner, Written by Service Role)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.ai_usage_logs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    access_mode text NOT NULL DEFAULT 'FREE_TIER' CHECK (access_mode IN ('FREE_TIER')),
    provider text NOT NULL CHECK (char_length(provider) BETWEEN 1 AND 64),
    model_id text NOT NULL CHECK (char_length(model_id) BETWEEN 1 AND 128),
    action text NOT NULL CHECK (char_length(action) BETWEEN 1 AND 64),
    status text NOT NULL DEFAULT 'ALLOWED' CHECK (status IN ('ALLOWED', 'BLOCKED_QUOTA', 'BLOCKED_RATE_LIMIT', 'BLOCKED_PAID_MODEL', 'BLOCKED_KILL_SWITCH')),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_ai_usage_logs_user_created
    ON public.ai_usage_logs (user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_ai_usage_logs_provider_model_created
    ON public.ai_usage_logs (provider, model_id, created_at DESC);

ALTER TABLE public.ai_usage_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_usage_logs FORCE ROW LEVEL SECURITY;

REVOKE ALL ON public.ai_usage_logs FROM PUBLIC, anon, authenticated;
GRANT SELECT ON public.ai_usage_logs TO authenticated;
GRANT ALL ON public.ai_usage_logs TO service_role;

DROP POLICY IF EXISTS "ai_usage_logs_select_own" ON public.ai_usage_logs;
CREATE POLICY "ai_usage_logs_select_own"
    ON public.ai_usage_logs
    FOR SELECT
    TO authenticated
    USING (auth.uid() = user_id);

-- ----------------------------------------------------------------------------
-- 3. Private Rolling Rate Limit State (Service Role Only)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS private_auth.ai_rate_limits (
    user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    window_start_ms bigint NOT NULL,
    request_count integer NOT NULL DEFAULT 0,
    updated_at_ms bigint NOT NULL
);

REVOKE ALL ON private_auth.ai_rate_limits FROM PUBLIC, anon, authenticated;
GRANT ALL ON private_auth.ai_rate_limits TO service_role;

-- ----------------------------------------------------------------------------
-- 4. Atomic Free Tier Quota, Rate Limit, Allowlist & Kill-Switch RPC
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.veltrix_check_and_consume_free_quota(
    p_user_id uuid,
    p_provider text,
    p_model_id text,
    p_action text,
    p_now_ms bigint
)
RETURNS TABLE (
    allowed boolean,
    reason text,
    message text,
    daily_used integer,
    daily_limit integer,
    monthly_used integer,
    monthly_limit integer,
    retry_after_seconds integer
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, private_auth
AS $$
DECLARE
    v_cfg public.ai_service_config%ROWTYPE;
    v_daily_used integer := 0;
    v_monthly_used integer := 0;
    v_window_ms bigint;
    v_rl private_auth.ai_rate_limits%ROWTYPE;
    v_remaining_ms bigint;
    v_retry_seconds integer := 0;
BEGIN
    SELECT * INTO v_cfg
    FROM public.ai_service_config
    WHERE id = 1;

    IF NOT FOUND THEN
        RETURN QUERY SELECT
            false,
            'FREE_TIER_DISABLED'::text,
            'VELTRIX Free Tier configuration is unavailable.'::text,
            0, 30, 0, 300, 0;
        RETURN;
    END IF;

    -- Serialize per-user quota checks to prevent concurrent race bursts.
    PERFORM pg_advisory_xact_lock(hashtext('veltrix_free_quota:' || p_user_id::text));

    SELECT COUNT(*)::integer INTO v_daily_used
    FROM public.ai_usage_logs
    WHERE user_id = p_user_id
      AND status = 'ALLOWED'
      AND created_at >= date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC';

    SELECT COUNT(*)::integer INTO v_monthly_used
    FROM public.ai_usage_logs
    WHERE user_id = p_user_id
      AND status = 'ALLOWED'
      AND created_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC';

    -- 1. Emergency kill switch
    IF NOT v_cfg.free_tier_enabled THEN
        RETURN QUERY SELECT
            false,
            'FREE_TIER_DISABLED'::text,
            v_cfg.kill_switch_message,
            v_daily_used,
            v_cfg.free_daily_limit_per_user,
            v_monthly_used,
            v_cfg.free_monthly_limit_per_user,
            0;
        RETURN;
    END IF;

    -- 2. Strict provider + free-model allowlist (zero paid fallback)
    IF lower(trim(p_provider)) <> 'gemini'
       OR NOT (trim(p_model_id) = ANY(v_cfg.allowed_free_models)) THEN
        RETURN QUERY SELECT
            false,
            'PAID_MODEL_BLOCKED'::text,
            'Only allowlisted Google Gemini free-tier models are permitted in VELTRIX Free Tier. Paid models require Bring Your Own API Key (BYOK).'::text,
            v_daily_used,
            v_cfg.free_daily_limit_per_user,
            v_monthly_used,
            v_cfg.free_monthly_limit_per_user,
            0;
        RETURN;
    END IF;

    -- 3. Per-user rolling rate limit
    v_window_ms := (v_cfg.rate_limit_window_seconds::bigint) * 1000;
    SELECT * INTO v_rl
    FROM private_auth.ai_rate_limits
    WHERE user_id = p_user_id
    FOR UPDATE;

    IF FOUND AND (p_now_ms - v_rl.window_start_ms) < v_window_ms THEN
        IF v_rl.request_count >= v_cfg.rate_limit_max_requests THEN
            v_remaining_ms := GREATEST(1000, v_window_ms - (p_now_ms - v_rl.window_start_ms));
            v_retry_seconds := CEIL(v_remaining_ms::numeric / 1000.0)::integer;
            RETURN QUERY SELECT
                false,
                'RATE_LIMITED'::text,
                ('Rate limit reached. Please wait ' || v_retry_seconds || 's before sending another Free Tier request.')::text,
                v_daily_used,
                v_cfg.free_daily_limit_per_user,
                v_monthly_used,
                v_cfg.free_monthly_limit_per_user,
                v_retry_seconds;
            RETURN;
        END IF;

        UPDATE private_auth.ai_rate_limits
        SET request_count = v_rl.request_count + 1,
            updated_at_ms = p_now_ms
        WHERE user_id = p_user_id;
    ELSE
        INSERT INTO private_auth.ai_rate_limits (user_id, window_start_ms, request_count, updated_at_ms)
        VALUES (p_user_id, p_now_ms, 1, p_now_ms)
        ON CONFLICT (user_id) DO UPDATE
        SET window_start_ms = EXCLUDED.window_start_ms,
            request_count = 1,
            updated_at_ms = EXCLUDED.updated_at_ms;
    END IF;

    -- 4. Daily quota check
    IF v_daily_used >= v_cfg.free_daily_limit_per_user THEN
        RETURN QUERY SELECT
            false,
            'DAILY_QUOTA_EXHAUSTED'::text,
            'You have reached your daily VELTRIX Free Tier limit. Your free quota resets at midnight UTC, or you can connect your own API key (BYOK) in AI Provider Settings.'::text,
            v_daily_used,
            v_cfg.free_daily_limit_per_user,
            v_monthly_used,
            v_cfg.free_monthly_limit_per_user,
            0;
        RETURN;
    END IF;

    -- 5. Monthly quota check
    IF v_monthly_used >= v_cfg.free_monthly_limit_per_user THEN
        RETURN QUERY SELECT
            false,
            'MONTHLY_QUOTA_EXHAUSTED'::text,
            'You have reached your monthly VELTRIX Free Tier limit. Wait for the next monthly reset or switch to Bring Your Own API Key (BYOK) in AI Provider Settings.'::text,
            v_daily_used,
            v_cfg.free_daily_limit_per_user,
            v_monthly_used,
            v_cfg.free_monthly_limit_per_user,
            0;
        RETURN;
    END IF;

    -- 6. Record allowed usage log
    INSERT INTO public.ai_usage_logs (user_id, access_mode, provider, model_id, action, status)
    VALUES (p_user_id, 'FREE_TIER', lower(trim(p_provider)), trim(p_model_id), trim(p_action), 'ALLOWED');

    RETURN QUERY SELECT
        true,
        'ALLOWED'::text,
        'OK'::text,
        v_daily_used + 1,
        v_cfg.free_daily_limit_per_user,
        v_monthly_used + 1,
        v_cfg.free_monthly_limit_per_user,
        0;
END;
$$;

REVOKE ALL ON FUNCTION public.veltrix_check_and_consume_free_quota(uuid, text, text, text, bigint) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.veltrix_check_and_consume_free_quota(uuid, text, text, text, bigint) TO service_role;

-- ----------------------------------------------------------------------------
-- 5. Read-Only Free Tier Quota Status RPC (Service Role Only)
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.veltrix_get_free_quota_status(
    p_user_id uuid
)
RETURNS TABLE (
    free_tier_enabled boolean,
    kill_switch_message text,
    daily_used integer,
    daily_limit integer,
    monthly_used integer,
    monthly_limit integer,
    rate_limit_window_seconds integer,
    rate_limit_max_requests integer,
    allowed_free_models text[]
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_cfg public.ai_service_config%ROWTYPE;
    v_daily_used integer := 0;
    v_monthly_used integer := 0;
BEGIN
    SELECT * INTO v_cfg
    FROM public.ai_service_config
    WHERE id = 1;

    IF NOT FOUND THEN
        RETURN QUERY SELECT
            false,
            'VELTRIX Free Tier configuration is unavailable.'::text,
            0, 30, 0, 300, 60, 8,
            ARRAY['gemini-2.5-flash', 'gemini-2.5-flash-lite']::text[];
        RETURN;
    END IF;

    SELECT COUNT(*)::integer INTO v_daily_used
    FROM public.ai_usage_logs
    WHERE user_id = p_user_id
      AND status = 'ALLOWED'
      AND created_at >= date_trunc('day', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC';

    SELECT COUNT(*)::integer INTO v_monthly_used
    FROM public.ai_usage_logs
    WHERE user_id = p_user_id
      AND status = 'ALLOWED'
      AND created_at >= date_trunc('month', now() AT TIME ZONE 'UTC') AT TIME ZONE 'UTC';

    RETURN QUERY SELECT
        v_cfg.free_tier_enabled,
        v_cfg.kill_switch_message,
        v_daily_used,
        v_cfg.free_daily_limit_per_user,
        v_monthly_used,
        v_cfg.free_monthly_limit_per_user,
        v_cfg.rate_limit_window_seconds,
        v_cfg.rate_limit_max_requests,
        v_cfg.allowed_free_models;
END;
$$;

REVOKE ALL ON FUNCTION public.veltrix_get_free_quota_status(uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.veltrix_get_free_quota_status(uuid) TO service_role;
