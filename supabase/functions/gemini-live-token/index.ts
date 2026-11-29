import { buildCorsHeaders, jsonResponse } from "../_shared/cors.ts";
import { createServiceRoleClient } from "../_shared/supabaseOtpStore.ts";
import { enforceFreeTierGuard } from "../_shared/zeroBudgetGuard.ts";
import { mapUpstreamGeminiFailure } from "../_shared/zeroBudgetPolicy.ts";

const LIVE_MODEL = Deno.env.get("GEMINI_LIVE_MODEL") ?? "gemini-2.5-flash-native-audio-preview-12-2025";
const LIVE_WS_ENDPOINT =
  "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService.BidiGenerateContentConstrained";

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { status: 200, headers: buildCorsHeaders(request) });
  }
  if (request.method !== "POST") {
    return jsonResponse(request, { error: "Method not allowed.", reason: "METHOD_NOT_ALLOWED" }, 405);
  }

  const authHeader = request.headers.get("authorization") ?? "";
  const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
  if (!token) {
    return jsonResponse(request, { error: "Authentication required.", reason: "UNAUTHORIZED" }, 401);
  }

  const geminiApiKey = (Deno.env.get("GEMINI_API_KEY") ?? "").trim();
  if (!geminiApiKey) {
    return jsonResponse(
      request,
      {
        error: "Gemini Live API is not configured on the Supabase backend. Set GEMINI_API_KEY in Supabase Secrets.",
        reason: "AI_NOT_CONFIGURED",
      },
      503,
    );
  }

  try {
    const adminClient = createServiceRoleClient();
    const { data: userData, error: userError } = await adminClient.auth.getUser(token);
    if (userError || !userData?.user?.id) {
      return jsonResponse(request, { error: "Invalid or expired session.", reason: "UNAUTHORIZED" }, 401);
    }

    // Zero-Budget Guard: enforce kill switch, free-model allowlist, rate limit, and daily/monthly quotas
    const guard = await enforceFreeTierGuard(
      request,
      userData.user.id,
      "gemini",
      LIVE_MODEL,
      "live_voice_token",
    );
    if (!guard.allowed && guard.response) {
      return guard.response;
    }

    const nowMs = Date.now();
    const expireTime = new Date(nowMs + 30 * 60 * 1000).toISOString();
    const newSessionExpireTime = new Date(nowMs + 2 * 60 * 1000).toISOString();

    const upstream = await fetch("https://generativelanguage.googleapis.com/v1alpha/auth_tokens", {
      method: "POST",
      headers: {
        "x-goog-api-key": geminiApiKey,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        uses: 1,
        expireTime,
        newSessionExpireTime,
      }),
    });

    if (!upstream.ok) {
      const mapped = mapUpstreamGeminiFailure(upstream.status);
      return jsonResponse(
        request,
        { error: mapped.error, reason: mapped.reason === "GEMINI_QUOTA_EXHAUSTED" ? mapped.reason : "TOKEN_MINT_FAILED" },
        mapped.httpStatus,
      );
    }

    const tokenData = await upstream.json();
    const ephemeralToken = String(tokenData?.name ?? "");
    if (!ephemeralToken) {
      return jsonResponse(
        request,
        { error: "Gemini Live token response was incomplete.", reason: "TOKEN_INCOMPLETE" },
        502,
      );
    }

    return jsonResponse(
      request,
      {
        token: ephemeralToken,
        model: `models/${LIVE_MODEL}`,
        wsUrl: LIVE_WS_ENDPOINT,
        expiresAt: expireTime,
      },
      200,
    );
  } catch {
    return jsonResponse(
      request,
      { error: "Unable to initialize Gemini Live session.", reason: "INTERNAL_ERROR" },
      500,
    );
  }
});
