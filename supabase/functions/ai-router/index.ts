import { buildCorsHeaders, jsonResponse } from "../_shared/cors.ts";
import { createServiceRoleClient } from "../_shared/supabaseOtpStore.ts";
import { enforceFreeTierGuard, fetchFreeTierQuotaStatus } from "../_shared/zeroBudgetGuard.ts";
import { mapUpstreamGeminiFailure } from "../_shared/zeroBudgetPolicy.ts";

const GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
const DEFAULT_CONVERSATION_MODEL = "gemini-2.5-flash";
const DEFAULT_MEMORY_MODEL = "gemini-2.5-flash-lite";

interface ChatHistoryTurn {
  role?: string;
  text?: string;
}

interface RouterPayload {
  action?: string;
  provider?: string;
  modelId?: string;
  systemInstruction?: string;
  userPrompt?: string;
  history?: ChatHistoryTurn[];
  audioBase64?: string;
  mimeType?: string;
  imageBase64?: string;
}

async function verifyCallerJwt(request: Request): Promise<string | null> {
  const authHeader = request.headers.get("authorization") ?? "";
  const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
  if (!token) return null;
  const adminClient = createServiceRoleClient();
  const { data, error } = await adminClient.auth.getUser(token);
  if (error || !data?.user?.id) return null;
  return data.user.id;
}

function extractTextFromCandidate(payload: Record<string, unknown>): string {
  const candidates = Array.isArray(payload?.candidates) ? payload.candidates : [];
  const first = candidates[0] as Record<string, unknown> | undefined;
  const content = first?.content as Record<string, unknown> | undefined;
  const parts = Array.isArray(content?.parts) ? content.parts : [];
  return parts
    .map((p) => (typeof (p as Record<string, unknown>)?.text === "string" ? String((p as Record<string, unknown>).text) : ""))
    .join("");
}

/**
 * VELTRIX AI Router Edge Function (Free Tier Only).
 *
 * - Authenticated via verified Supabase JWT (`auth.getUser`).
 * - Enforces Zero-Budget kill switch, strict free-model allowlist (`gemini-2.5-flash`,
 *   `gemini-2.5-flash-lite`), per-user rolling rate limit, and daily/monthly quotas BEFORE
 *   touching the owner's server-side `GEMINI_API_KEY`.
 * - NEVER receives or stores user BYOK API keys (BYOK calls go directly from device to provider).
 * - NEVER falls back to paid models when free-tier quotas are exhausted.
 */
Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { status: 200, headers: buildCorsHeaders(request) });
  }
  if (request.method !== "POST") {
    return jsonResponse(request, { error: "Method not allowed.", reason: "METHOD_NOT_ALLOWED" }, 405);
  }

  const userId = await verifyCallerJwt(request);
  if (!userId) {
    return jsonResponse(request, { error: "Authentication required.", reason: "UNAUTHORIZED" }, 401);
  }

  let body: RouterPayload;
  try {
    body = await request.json();
  } catch {
    return jsonResponse(request, { error: "Invalid JSON payload.", reason: "INVALID_BODY" }, 400);
  }

  const action = String(body?.action ?? "").trim();

  // Quota status query never consumes quota and works even when kill switch is active.
  if (action === "quota_status") {
    try {
      const status = await fetchFreeTierQuotaStatus(userId);
      return jsonResponse(request, status, 200);
    } catch {
      return jsonResponse(
        request,
        { error: "Unable to load Free Tier quota status right now.", reason: "INTERNAL_ERROR" },
        500,
      );
    }
  }

  const provider = String(body?.provider ?? "gemini").trim().toLowerCase();
  const requestedModel = String(
    body?.modelId ?? (action === "extract_memory" ? DEFAULT_MEMORY_MODEL : DEFAULT_CONVERSATION_MODEL),
  ).trim();

  // Enforce Zero-Budget Guard BEFORE checking/using the owner's GEMINI_API_KEY
  const guard = await enforceFreeTierGuard(request, userId, provider, requestedModel, action || "unknown");
  if (!guard.allowed && guard.response) {
    return guard.response;
  }

  const geminiApiKey = (Deno.env.get("GEMINI_API_KEY") ?? "").trim();
  if (!geminiApiKey) {
    return jsonResponse(
      request,
      {
        error: "VELTRIX Free Tier is not configured on the backend yet. Set GEMINI_API_KEY in Supabase Secrets or switch to Bring Your Own API Key (BYOK).",
        reason: "AI_NOT_CONFIGURED",
      },
      503,
    );
  }

  const corsHeaders = buildCorsHeaders(request);

  try {
    if (action === "chat_stream") {
      const userPrompt = String(body.userPrompt ?? "").trim();
      if (!userPrompt || userPrompt.length > 16_000) {
        return jsonResponse(request, { error: "Prompt is required.", reason: "INVALID_PROMPT" }, 400);
      }

      const historyTurns = Array.isArray(body.history) ? body.history.slice(-16) : [];
      const contents = [
        ...historyTurns
          .filter((t) => typeof t?.text === "string" && t.text.trim().length > 0)
          .map((t) => ({
            role: t.role === "model" ? "model" : "user",
            parts: [{ text: String(t.text).slice(0, 8000) }],
          })),
        {
          role: "user",
          parts: [{ text: userPrompt }],
        },
      ];

      const geminiBody: Record<string, unknown> = {
        contents,
        generationConfig: {
          temperature: 0.7,
          topP: 0.92,
          maxOutputTokens: 1024,
        },
      };
      if (typeof body.systemInstruction === "string" && body.systemInstruction.trim().length > 0) {
        geminiBody.systemInstruction = {
          parts: [{ text: body.systemInstruction.slice(0, 12_000) }],
        };
      }

      const upstream = await fetch(
        `${GEMINI_BASE_URL}/models/${encodeURIComponent(requestedModel)}:streamGenerateContent?alt=sse`,
        {
          method: "POST",
          headers: {
            "x-goog-api-key": geminiApiKey,
            "Content-Type": "application/json",
          },
          body: JSON.stringify(geminiBody),
        },
      );

      if (!upstream.ok || !upstream.body) {
        const mapped = mapUpstreamGeminiFailure(upstream.status);
        return jsonResponse(request, { error: mapped.error, reason: mapped.reason }, mapped.httpStatus);
      }

      return new Response(upstream.body, {
        status: 200,
        headers: {
          ...corsHeaders,
          "Content-Type": "text/event-stream; charset=utf-8",
          "X-Veltrix-Daily-Used": String(guard.dailyUsed),
          "X-Veltrix-Daily-Limit": String(guard.dailyLimit),
          "X-Veltrix-Monthly-Used": String(guard.monthlyUsed),
          "X-Veltrix-Monthly-Limit": String(guard.monthlyLimit),
        },
      });
    }

    if (action === "extract_memory") {
      const prompt = String(body.userPrompt ?? "").trim();
      if (!prompt || prompt.length > 20_000) {
        return jsonResponse(request, { error: "Extraction prompt is required.", reason: "INVALID_PROMPT" }, 400);
      }

      const upstream = await fetch(
        `${GEMINI_BASE_URL}/models/${encodeURIComponent(requestedModel)}:generateContent`,
        {
          method: "POST",
          headers: {
            "x-goog-api-key": geminiApiKey,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            contents: [{ role: "user", parts: [{ text: prompt }] }],
            generationConfig: {
              temperature: 0.15,
              responseMimeType: "application/json",
              maxOutputTokens: 1024,
            },
          }),
        },
      );

      if (!upstream.ok) {
        const mapped = mapUpstreamGeminiFailure(upstream.status);
        return jsonResponse(request, { error: mapped.error, reason: mapped.reason }, mapped.httpStatus);
      }
      const data = await upstream.json();
      return jsonResponse(request, { text: extractTextFromCandidate(data) }, 200);
    }

    if (action === "transcribe_audio") {
      const audioBase64 = String(body.audioBase64 ?? "").trim();
      const mimeType = String(body.mimeType ?? "audio/mp4").trim();
      if (!audioBase64 || audioBase64.length > 15_000_000) {
        return jsonResponse(request, { error: "Valid audio data is required.", reason: "INVALID_AUDIO" }, 400);
      }

      const upstream = await fetch(
        `${GEMINI_BASE_URL}/models/${encodeURIComponent(requestedModel)}:generateContent`,
        {
          method: "POST",
          headers: {
            "x-goog-api-key": geminiApiKey,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            contents: [
              {
                role: "user",
                parts: [
                  {
                    text: "Transcribe the user's speech accurately into clean plain text. Return ONLY the spoken transcript with no commentary, timestamps, or quotes. If no intelligible speech is present, return an empty string.",
                  },
                  {
                    inlineData: {
                      mimeType,
                      data: audioBase64,
                    },
                  },
                ],
              },
            ],
            generationConfig: {
              temperature: 0.1,
              maxOutputTokens: 512,
            },
          }),
        },
      );

      if (!upstream.ok) {
        const mapped = mapUpstreamGeminiFailure(upstream.status);
        return jsonResponse(request, { error: mapped.error, reason: mapped.reason }, mapped.httpStatus);
      }
      const data = await upstream.json();
      return jsonResponse(request, { text: extractTextFromCandidate(data).trim() }, 200);
    }

    if (action === "analyze_vision") {
      const imageBase64 = String(body.imageBase64 ?? "").trim();
      const mimeType = String(body.mimeType ?? "image/jpeg").trim();
      const userPrompt = String(body.userPrompt ?? "Describe what you see.").trim();
      if (!imageBase64 || imageBase64.length > 10_000_000) {
        return jsonResponse(request, { error: "Valid image data is required.", reason: "INVALID_IMAGE" }, 400);
      }

      const geminiBody: Record<string, unknown> = {
        contents: [
          {
            role: "user",
            parts: [
              { text: userPrompt.slice(0, 4000) },
              {
                inlineData: {
                  mimeType,
                  data: imageBase64,
                },
              },
            ],
          },
        ],
        generationConfig: {
          temperature: 0.5,
          maxOutputTokens: 1024,
        },
      };
      if (typeof body.systemInstruction === "string" && body.systemInstruction.trim().length > 0) {
        geminiBody.systemInstruction = {
          parts: [{ text: body.systemInstruction.slice(0, 12_000) }],
        };
      }

      const upstream = await fetch(
        `${GEMINI_BASE_URL}/models/${encodeURIComponent(requestedModel)}:generateContent`,
        {
          method: "POST",
          headers: {
            "x-goog-api-key": geminiApiKey,
            "Content-Type": "application/json",
          },
          body: JSON.stringify(geminiBody),
        },
      );

      if (!upstream.ok) {
        const mapped = mapUpstreamGeminiFailure(upstream.status);
        return jsonResponse(request, { error: mapped.error, reason: mapped.reason }, mapped.httpStatus);
      }
      const data = await upstream.json();
      return jsonResponse(request, { text: extractTextFromCandidate(data).trim() }, 200);
    }

    return jsonResponse(request, { error: "Unsupported AI action.", reason: "UNSUPPORTED_ACTION" }, 400);
  } catch {
    return jsonResponse(
      request,
      { error: "VELTRIX AI Router encountered an unexpected error.", reason: "INTERNAL_ERROR" },
      500,
    );
  }
});
