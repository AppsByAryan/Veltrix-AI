import { jsonResponse } from "./cors.ts";
import { createServiceRoleClient } from "./supabaseOtpStore.ts";
import {
  DEFAULT_ALLOWED_FREE_MODELS,
  UI_CHAT_FREE_MODELS,
  isEnvKillSwitchDisabled,
  isModelAllowedInFreeTier,
} from "./zeroBudgetPolicy.ts";

export interface GuardResult {
  allowed: boolean;
  response?: Response;
  dailyUsed: number;
  dailyLimit: number;
  monthlyUsed: number;
  monthlyLimit: number;
}

export interface QuotaStatusPayload {
  freeTierEnabled: boolean;
  killSwitchMessage: string | null;
  dailyUsed: number;
  dailyLimit: number;
  monthlyUsed: number;
  monthlyLimit: number;
  rateLimitWindowSeconds: number;
  rateLimitMaxRequests: number;
  availableFreeModels: string[];
  providerConfigured: boolean;
  allowPaidFallback: false;
}

/**
 * Enforces VELTRIX Zero-Budget Free Tier guards before invoking the owner's Gemini API key:
 * 1. Instant env-var kill switch (`VELTRIX_FREE_TIER_ENABLED=false`)
 * 2. Client/server free-tier model allowlist (blocks paid models immediately)
 * 3. Atomic PostgreSQL RPC (`veltrix_check_and_consume_free_quota`) for DB kill switch,
 *    rolling per-user rate limit, daily/monthly per-user quota, and usage logging.
 */
export async function enforceFreeTierGuard(
  request: Request,
  userId: string,
  provider: string,
  modelId: string,
  action: string,
): Promise<GuardResult> {
  // 1. Instant env kill switch override
  const envKillSwitch = isEnvKillSwitchDisabled(Deno.env.get("VELTRIX_FREE_TIER_ENABLED"));
  if (envKillSwitch) {
    const customMsg =
      (Deno.env.get("VELTRIX_FREE_TIER_KILL_MESSAGE") ?? "").trim() ||
      "VELTRIX Free Tier is temporarily paused by the administrator. You can switch to Bring Your Own API Key (BYOK) in AI Provider Settings.";
    return {
      allowed: false,
      dailyUsed: 0,
      dailyLimit: 30,
      monthlyUsed: 0,
      monthlyLimit: 300,
      response: jsonResponse(
        request,
        {
          error: customMsg,
          reason: "FREE_TIER_DISABLED",
        },
        503,
      ),
    };
  }

  // 2. Fast pre-check against strict free-tier allowlist (never allows paid models)
  if (!isModelAllowedInFreeTier(provider, modelId, DEFAULT_ALLOWED_FREE_MODELS)) {
    return {
      allowed: false,
      dailyUsed: 0,
      dailyLimit: 30,
      monthlyUsed: 0,
      monthlyLimit: 300,
      response: jsonResponse(
        request,
        {
          error: `Model "${modelId}" is not available on VELTRIX Free Tier. Only allowlisted Google Gemini free-tier models are enabled; switch to Bring Your Own API Key (BYOK) for other models.`,
          reason: "PAID_MODEL_BLOCKED",
        },
        403,
      ),
    };
  }

  // 3. Atomic DB check + usage log consumption
  const adminClient = createServiceRoleClient();
  const { data, error } = await adminClient.rpc("veltrix_check_and_consume_free_quota", {
    p_user_id: userId,
    p_provider: provider.trim().toLowerCase(),
    p_model_id: modelId.trim(),
    p_action: action.trim(),
    p_now_ms: Date.now(),
  });

  if (error) {
    console.error("[VELTRIX_ZERO_BUDGET] Quota RPC error:", error.code ?? error.message);
    return {
      allowed: false,
      dailyUsed: 0,
      dailyLimit: 30,
      monthlyUsed: 0,
      monthlyLimit: 300,
      response: jsonResponse(
        request,
        {
          error:
            "VELTRIX Free Tier quota verification is temporarily unavailable. To prevent unbudgeted usage, requests are paused until quota checks recover.",
          reason: "FREE_TIER_DISABLED",
        },
        503,
      ),
    };
  }

  const row = Array.isArray(data) ? data[0] : data;
  if (!row) {
    return {
      allowed: false,
      dailyUsed: 0,
      dailyLimit: 30,
      monthlyUsed: 0,
      monthlyLimit: 300,
      response: jsonResponse(
        request,
        {
          error: "Free Tier quota check returned an empty decision.",
          reason: "FREE_TIER_DISABLED",
        },
        503,
      ),
    };
  }

  const dailyUsed = Number(row.daily_used ?? 0);
  const dailyLimit = Number(row.daily_limit ?? 30);
  const monthlyUsed = Number(row.monthly_used ?? 0);
  const monthlyLimit = Number(row.monthly_limit ?? 300);

  if (!row.allowed) {
    const reason = String(row.reason ?? "DAILY_QUOTA_EXHAUSTED");
    const retryAfterSeconds = Number(row.retry_after_seconds ?? 0);
    const status =
      reason === "PAID_MODEL_BLOCKED"
        ? 403
        : reason === "FREE_TIER_DISABLED"
          ? 503
          : 429;
    return {
      allowed: false,
      dailyUsed,
      dailyLimit,
      monthlyUsed,
      monthlyLimit,
      response: jsonResponse(
        request,
        {
          error: String(row.message ?? "Free Tier limit reached."),
          reason,
          dailyUsed,
          dailyLimit,
          monthlyUsed,
          monthlyLimit,
          ...(retryAfterSeconds > 0 ? { retryAfterSeconds } : {}),
        },
        status,
      ),
    };
  }

  return {
    allowed: true,
    dailyUsed,
    dailyLimit,
    monthlyUsed,
    monthlyLimit,
  };
}

export async function fetchFreeTierQuotaStatus(userId: string): Promise<QuotaStatusPayload> {
  const providerConfigured = (Deno.env.get("GEMINI_API_KEY") ?? "").trim().length > 0;
  const envDisabled = isEnvKillSwitchDisabled(Deno.env.get("VELTRIX_FREE_TIER_ENABLED"));
  const envKillMsg = (Deno.env.get("VELTRIX_FREE_TIER_KILL_MESSAGE") ?? "").trim();

  const adminClient = createServiceRoleClient();
  const { data, error } = await adminClient.rpc("veltrix_get_free_quota_status", {
    p_user_id: userId,
  });

  if (error || !data) {
    return {
      freeTierEnabled: !envDisabled,
      killSwitchMessage: envDisabled
        ? envKillMsg ||
          "VELTRIX Free Tier is temporarily paused by the administrator. Switch to BYOK in AI Provider Settings."
        : null,
      dailyUsed: 0,
      dailyLimit: 30,
      monthlyUsed: 0,
      monthlyLimit: 300,
      rateLimitWindowSeconds: 60,
      rateLimitMaxRequests: 8,
      availableFreeModels: [...UI_CHAT_FREE_MODELS],
      providerConfigured,
      allowPaidFallback: false,
    };
  }

  const row = Array.isArray(data) ? data[0] : data;
  const dbEnabled = Boolean(row?.free_tier_enabled ?? true);
  const effectiveEnabled = !envDisabled && dbEnabled;
  const rawModels: string[] = Array.isArray(row?.allowed_free_models)
    ? row.allowed_free_models.map((m: unknown) => String(m))
    : [...UI_CHAT_FREE_MODELS];
  const uiModels = rawModels.filter((m) => (UI_CHAT_FREE_MODELS as readonly string[]).includes(m));

  return {
    freeTierEnabled: effectiveEnabled,
    killSwitchMessage: effectiveEnabled
      ? null
      : envDisabled
        ? envKillMsg || String(row?.kill_switch_message ?? "VELTRIX Free Tier is temporarily paused.")
        : String(row?.kill_switch_message ?? "VELTRIX Free Tier is temporarily paused."),
    dailyUsed: Number(row?.daily_used ?? 0),
    dailyLimit: Number(row?.daily_limit ?? 30),
    monthlyUsed: Number(row?.monthly_used ?? 0),
    monthlyLimit: Number(row?.monthly_limit ?? 300),
    rateLimitWindowSeconds: Number(row?.rate_limit_window_seconds ?? 60),
    rateLimitMaxRequests: Number(row?.rate_limit_max_requests ?? 8),
    availableFreeModels: uiModels.length > 0 ? uiModels : [...UI_CHAT_FREE_MODELS],
    providerConfigured,
    allowPaidFallback: false,
  };
}
