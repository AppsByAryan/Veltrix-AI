import { buildCorsHeaders, extractClientIp, jsonResponse } from "../_shared/cors.ts";
import { createHttpEmailAdapter, loadEmailProviderConfig } from "../_shared/emailProvider.ts";
import { OtpServiceError, requestEmailOtpChallenge } from "../_shared/otpService.ts";
import { createServiceRoleClient, createSupabaseOtpStore } from "../_shared/supabaseOtpStore.ts";

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { status: 200, headers: buildCorsHeaders(request) });
  }
  if (request.method !== "POST") {
    return jsonResponse(request, { error: "Method not allowed.", reason: "METHOD_NOT_ALLOWED" }, 405);
  }

  let body: { email?: unknown };
  try {
    body = await request.json();
  } catch {
    return jsonResponse(request, { error: "Invalid JSON payload.", reason: "INVALID_BODY" }, 400);
  }

  try {
    const adminClient = createServiceRoleClient();
    const store = createSupabaseOtpStore(adminClient);
    const providerConfig = loadEmailProviderConfig((key) => Deno.env.get(key));
    const emailAdapter = providerConfig ? createHttpEmailAdapter(providerConfig) : null;

    const result = await requestEmailOtpChallenge({
      rawEmail: body?.email,
      clientIp: extractClientIp(request),
      store,
      emailAdapter,
    });

    return jsonResponse(request, result, 200);
  } catch (err) {
    if (err instanceof OtpServiceError) {
      return jsonResponse(
        request,
        {
          error: err.message,
          reason: err.reason,
          ...err.extra,
        },
        err.status,
      );
    }
    return jsonResponse(
      request,
      {
        error: "Unable to process your verification request right now. Please try again.",
        reason: "INTERNAL_ERROR",
      },
      500,
    );
  }
});
