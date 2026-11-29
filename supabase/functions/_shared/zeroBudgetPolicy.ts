/**
 * Pure, runtime-agnostic Zero-Budget Free Tier policy engine for VELTRIX AI.
 *
 * Used by Supabase Edge Functions (`ai-router`, `gemini-proxy`, `gemini-live-token`)
 * and verified directly by Node unit tests (`supabase/test/zeroBudgetGuard.test.mjs`).
 *
 * ZERO-BUDGET INVARIANTS:
 * 1. `allowPaidFallback` is ALWAYS false — never switches to paid models or paid billing.
 * 2. Emergency kill switch can be triggered instantaneously via environment variable
 *    (`VELTRIX_FREE_TIER_ENABLED=false`) OR database table (`public.ai_service_config`).
 * 3. Only explicitly allowlisted Google Gemini free-tier models are allowed in Free Tier.
 * 4. Enforces per-user rolling rate limit, daily limit, and monthly limit before any
 *    upstream Gemini API call is made.
 */

export const DEFAULT_ALLOWED_FREE_MODELS = [
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.5-flash-native-audio-preview-12-2025",
] as const;

export const UI_CHAT_FREE_MODELS = [
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
] as const;

export interface ZeroBudgetConfig {
  freeTierEnabled: boolean;
  envKillSwitchDisabled?: boolean;
  killSwitchMessage: string;
  dailyLimit: number;
  monthlyLimit: number;
  rateLimitWindowSeconds: number;
  rateLimitMaxRequests: number;
  allowedFreeModels: readonly string[];
  allowPaidFallback: false;
}

export interface RateLimitWindowState {
  windowStartMs: number;
  requestCount: number;
}

export interface ZeroBudgetEvaluationInput {
  config: ZeroBudgetConfig;
  provider: string;
  modelId: string;
  dailyUsed: number;
  monthlyUsed: number;
  rateLimitState: RateLimitWindowState | null;
  nowMs: number;
}

export interface ZeroBudgetDecision {
  allowed: boolean;
  httpStatus: number;
  reason:
    | "ALLOWED"
    | "FREE_TIER_DISABLED"
    | "PAID_MODEL_BLOCKED"
    | "RATE_LIMITED"
    | "DAILY_QUOTA_EXHAUSTED"
    | "MONTHLY_QUOTA_EXHAUSTED";
  message: string;
  dailyUsed: number;
  dailyLimit: number;
  monthlyUsed: number;
  monthlyLimit: number;
  retryAfterSeconds: number;
  nextRateLimitState?: RateLimitWindowState;
}

export function isEnvKillSwitchDisabled(envFlag: string | undefined | null): boolean {
  if (!envFlag) return false;
  const normalized = envFlag.trim().toLowerCase();
  return normalized === "false" || normalized === "0" || normalized === "off" || normalized === "disabled";
}

export function isModelAllowedInFreeTier(
  provider: string,
  modelId: string,
  allowedModels: readonly string[] = DEFAULT_ALLOWED_FREE_MODELS,
): boolean {
  if (provider.trim().toLowerCase() !== "gemini") {
    return false;
  }
  const normalizedModel = modelId.trim();
  if (!normalizedModel) return false;
  return allowedModels.includes(normalizedModel);
}

export function evaluateZeroBudgetPolicy(input: ZeroBudgetEvaluationInput): ZeroBudgetDecision {
  const { config, provider, modelId, dailyUsed, monthlyUsed, rateLimitState, nowMs } = input;

  // 1. Emergency kill switch (env override OR DB flag)
  if (config.envKillSwitchDisabled || !config.freeTierEnabled) {
    return {
      allowed: false,
      httpStatus: 503,
      reason: "FREE_TIER_DISABLED",
      message:
        config.killSwitchMessage ||
        "VELTRIX Free Tier is temporarily paused by the administrator. Switch to Bring Your Own API Key (BYOK) in AI Provider Settings.",
      dailyUsed,
      dailyLimit: config.dailyLimit,
      monthlyUsed,
      monthlyLimit: config.monthlyLimit,
      retryAfterSeconds: 0,
    };
  }

  // 2. Strict provider & free-tier model allowlist (zero paid fallback)
  if (!isModelAllowedInFreeTier(provider, modelId, config.allowedFreeModels)) {
    return {
      allowed: false,
      httpStatus: 403,
      reason: "PAID_MODEL_BLOCKED",
      message: `Model "${modelId}" on "${provider}" is not permitted in VELTRIX Free Tier. Only allowlisted Google Gemini free-tier models are enabled. Switch to Bring Your Own API Key (BYOK) to use other models.`,
      dailyUsed,
      dailyLimit: config.dailyLimit,
      monthlyUsed,
      monthlyLimit: config.monthlyLimit,
      retryAfterSeconds: 0,
    };
  }

  // 3. Per-user rolling rate limit
  const windowMs = Math.max(1000, config.rateLimitWindowSeconds * 1000);
  let nextRateLimitState: RateLimitWindowState;
  if (rateLimitState && nowMs - rateLimitState.windowStartMs < windowMs) {
    if (rateLimitState.requestCount >= config.rateLimitMaxRequests) {
      const remainingMs = Math.max(1000, windowMs - (nowMs - rateLimitState.windowStartMs));
      const retryAfterSeconds = Math.ceil(remainingMs / 1000);
      return {
        allowed: false,
        httpStatus: 429,
        reason: "RATE_LIMITED",
        message: `Rate limit reached. Please wait ${retryAfterSeconds}s before sending another Free Tier request.`,
        dailyUsed,
        dailyLimit: config.dailyLimit,
        monthlyUsed,
        monthlyLimit: config.monthlyLimit,
        retryAfterSeconds,
      };
    }
    nextRateLimitState = {
      windowStartMs: rateLimitState.windowStartMs,
      requestCount: rateLimitState.requestCount + 1,
    };
  } else {
    nextRateLimitState = {
      windowStartMs: nowMs,
      requestCount: 1,
    };
  }

  // 4. Daily per-user quota
  if (dailyUsed >= config.dailyLimit) {
    return {
      allowed: false,
      httpStatus: 429,
      reason: "DAILY_QUOTA_EXHAUSTED",
      message:
        "You have reached your daily VELTRIX Free Tier limit. Your free quota resets at midnight UTC, or you can connect your own API key (BYOK) in AI Provider Settings.",
      dailyUsed,
      dailyLimit: config.dailyLimit,
      monthlyUsed,
      monthlyLimit: config.monthlyLimit,
      retryAfterSeconds: 0,
    };
  }

  // 5. Monthly per-user quota
  if (monthlyUsed >= config.monthlyLimit) {
    return {
      allowed: false,
      httpStatus: 429,
      reason: "MONTHLY_QUOTA_EXHAUSTED",
      message:
        "You have reached your monthly VELTRIX Free Tier limit. Wait for the next monthly reset or connect your own API key (BYOK) in AI Provider Settings.",
      dailyUsed,
      dailyLimit: config.dailyLimit,
      monthlyUsed,
      monthlyLimit: config.monthlyLimit,
      retryAfterSeconds: 0,
    };
  }

  return {
    allowed: true,
    httpStatus: 200,
    reason: "ALLOWED",
    message: "OK",
    dailyUsed: dailyUsed + 1,
    dailyLimit: config.dailyLimit,
    monthlyUsed: monthlyUsed + 1,
    monthlyLimit: config.monthlyLimit,
    retryAfterSeconds: 0,
    nextRateLimitState,
  };
}

export function mapUpstreamGeminiFailure(upstreamStatus: number): {
  httpStatus: number;
  reason: string;
  error: string;
} {
  if (upstreamStatus === 429) {
    return {
      httpStatus: 429,
      reason: "GEMINI_QUOTA_EXHAUSTED",
      error:
        "Google's Gemini API free tier is currently busy or temporarily exhausted. VELTRIX will not switch to paid billing automatically. Please try again later or connect your own API key (BYOK).",
    };
  }
  if (upstreamStatus === 401 || upstreamStatus === 403) {
    return {
      httpStatus: 503,
      reason: "AI_NOT_CONFIGURED",
      error:
        "VELTRIX Free Tier credentials could not be verified with Google Gemini. Switch to Bring Your Own API Key (BYOK) or try again later.",
    };
  }
  return {
    httpStatus: 502,
    reason: "GEMINI_UPSTREAM_ERROR",
    error: `Google Gemini Free Tier returned HTTP ${upstreamStatus}. Please try again shortly.`,
  };
}
