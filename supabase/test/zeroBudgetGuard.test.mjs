import test from "node:test";
import assert from "node:assert/strict";

import {
  DEFAULT_ALLOWED_FREE_MODELS,
  evaluateZeroBudgetPolicy,
  isEnvKillSwitchDisabled,
  isModelAllowedInFreeTier,
  mapUpstreamGeminiFailure,
} from "../functions/_shared/zeroBudgetPolicy.ts";

function baseConfig(overrides = {}) {
  return {
    freeTierEnabled: true,
    envKillSwitchDisabled: false,
    killSwitchMessage: "VELTRIX Free Tier is temporarily paused.",
    dailyLimit: 30,
    monthlyLimit: 300,
    rateLimitWindowSeconds: 60,
    rateLimitMaxRequests: 8,
    allowedFreeModels: DEFAULT_ALLOWED_FREE_MODELS,
    allowPaidFallback: false,
    ...overrides,
  };
}

test("allowlisted free Gemini models are permitted while paid & third-party models are strictly blocked", () => {
  assert.equal(isModelAllowedInFreeTier("gemini", "gemini-2.5-flash"), true);
  assert.equal(isModelAllowedInFreeTier("gemini", "gemini-2.5-flash-lite"), true);

  // Paid Gemini and third-party providers must NEVER pass Free Tier policy
  assert.equal(isModelAllowedInFreeTier("gemini", "gemini-2.5-pro"), false);
  assert.equal(isModelAllowedInFreeTier("openai", "gpt-4o-mini"), false);
  assert.equal(isModelAllowedInFreeTier("anthropic", "claude-sonnet-4-20250514"), false);
  assert.equal(isModelAllowedInFreeTier("openrouter", "openai/gpt-4o-mini"), false);

  const blocked = evaluateZeroBudgetPolicy({
    config: baseConfig(),
    provider: "gemini",
    modelId: "gemini-2.5-pro",
    dailyUsed: 0,
    monthlyUsed: 0,
    rateLimitState: null,
    nowMs: 1_700_000_000_000,
  });

  assert.equal(blocked.allowed, false);
  assert.equal(blocked.httpStatus, 403);
  assert.equal(blocked.reason, "PAID_MODEL_BLOCKED");
});

test("emergency kill switch blocks requests via either database flag or environment override", () => {
  assert.equal(isEnvKillSwitchDisabled("false"), true);
  assert.equal(isEnvKillSwitchDisabled("0"), true);
  assert.equal(isEnvKillSwitchDisabled("disabled"), true);
  assert.equal(isEnvKillSwitchDisabled("true"), false);
  assert.equal(isEnvKillSwitchDisabled(undefined), false);

  const dbDisabled = evaluateZeroBudgetPolicy({
    config: baseConfig({ freeTierEnabled: false, killSwitchMessage: "Maintenance pause" }),
    provider: "gemini",
    modelId: "gemini-2.5-flash",
    dailyUsed: 0,
    monthlyUsed: 0,
    rateLimitState: null,
    nowMs: 1_700_000_000_000,
  });
  assert.equal(dbDisabled.allowed, false);
  assert.equal(dbDisabled.httpStatus, 503);
  assert.equal(dbDisabled.reason, "FREE_TIER_DISABLED");
  assert.equal(dbDisabled.message, "Maintenance pause");

  const envDisabled = evaluateZeroBudgetPolicy({
    config: baseConfig({ freeTierEnabled: true, envKillSwitchDisabled: true }),
    provider: "gemini",
    modelId: "gemini-2.5-flash",
    dailyUsed: 0,
    monthlyUsed: 0,
    rateLimitState: null,
    nowMs: 1_700_000_000_000,
  });
  assert.equal(envDisabled.allowed, false);
  assert.equal(envDisabled.httpStatus, 503);
  assert.equal(envDisabled.reason, "FREE_TIER_DISABLED");
});

test("per-user rolling rate limit enforces burst cap and resets cleanly after window expires", () => {
  const cfg = baseConfig({ rateLimitWindowSeconds: 60, rateLimitMaxRequests: 3 });
  const t0 = 1_700_000_000_000;
  let state = null;

  for (let i = 0; i < 3; i++) {
    const decision = evaluateZeroBudgetPolicy({
      config: cfg,
      provider: "gemini",
      modelId: "gemini-2.5-flash",
      dailyUsed: i,
      monthlyUsed: i,
      rateLimitState: state,
      nowMs: t0 + i * 1000,
    });
    assert.equal(decision.allowed, true);
    state = decision.nextRateLimitState;
  }

  // 4th request inside the 60s window must be rate limited
  const limited = evaluateZeroBudgetPolicy({
    config: cfg,
    provider: "gemini",
    modelId: "gemini-2.5-flash",
    dailyUsed: 3,
    monthlyUsed: 3,
    rateLimitState: state,
    nowMs: t0 + 10_000,
  });
  assert.equal(limited.allowed, false);
  assert.equal(limited.httpStatus, 429);
  assert.equal(limited.reason, "RATE_LIMITED");
  assert.equal(limited.retryAfterSeconds, 50);

  // After 61 seconds the window resets
  const recovered = evaluateZeroBudgetPolicy({
    config: cfg,
    provider: "gemini",
    modelId: "gemini-2.5-flash",
    dailyUsed: 3,
    monthlyUsed: 3,
    rateLimitState: state,
    nowMs: t0 + 61_000,
  });
  assert.equal(recovered.allowed, true);
  assert.equal(recovered.nextRateLimitState.requestCount, 1);
});

test("daily and monthly quotas block cleanly with HTTP 429 and never fall back to paid models", () => {
  const dailyBlocked = evaluateZeroBudgetPolicy({
    config: baseConfig({ dailyLimit: 5, monthlyLimit: 50 }),
    provider: "gemini",
    modelId: "gemini-2.5-flash",
    dailyUsed: 5,
    monthlyUsed: 5,
    rateLimitState: null,
    nowMs: 1_700_000_000_000,
  });
  assert.equal(dailyBlocked.allowed, false);
  assert.equal(dailyBlocked.httpStatus, 429);
  assert.equal(dailyBlocked.reason, "DAILY_QUOTA_EXHAUSTED");

  const monthlyBlocked = evaluateZeroBudgetPolicy({
    config: baseConfig({ dailyLimit: 30, monthlyLimit: 100 }),
    provider: "gemini",
    modelId: "gemini-2.5-flash-lite",
    dailyUsed: 2,
    monthlyUsed: 100,
    rateLimitState: null,
    nowMs: 1_700_000_000_000,
  });
  assert.equal(monthlyBlocked.allowed, false);
  assert.equal(monthlyBlocked.httpStatus, 429);
  assert.equal(monthlyBlocked.reason, "MONTHLY_QUOTA_EXHAUSTED");
});

test("upstream Gemini 429 maps to GEMINI_QUOTA_EXHAUSTED without paid fallback and 5xx maps to 502", () => {
  const quotaHit = mapUpstreamGeminiFailure(429);
  assert.equal(quotaHit.httpStatus, 429);
  assert.equal(quotaHit.reason, "GEMINI_QUOTA_EXHAUSTED");
  assert.match(quotaHit.error, /will not switch to paid billing/i);

  const outage = mapUpstreamGeminiFailure(503);
  assert.equal(outage.httpStatus, 502);
  assert.equal(outage.reason, "GEMINI_UPSTREAM_ERROR");
});
