import { buildCorsHeaders, extractClientIp, jsonResponse } from "../_shared/cors.ts";
import { OtpServiceError, verifyEmailOtpChallenge } from "../_shared/otpService.ts";
import { createServiceRoleClient, createSupabaseOtpStore } from "../_shared/supabaseOtpStore.ts";

function deriveDisplayName(email: string): string {
  const local = email.split("@")[0] ?? "User";
  const cleaned = local.replace(/[._+-]+/g, " ").trim();
  if (!cleaned) return "VELTRIX User";
  return cleaned
    .split(/\s+/)
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1).toLowerCase())
    .join(" ")
    .slice(0, 60);
}

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { status: 200, headers: buildCorsHeaders(request) });
  }
  if (request.method !== "POST") {
    return jsonResponse(request, { error: "Method not allowed.", reason: "METHOD_NOT_ALLOWED" }, 405);
  }

  let body: { email?: unknown; otp?: unknown };
  try {
    body = await request.json();
  } catch {
    return jsonResponse(request, { error: "Invalid JSON payload.", reason: "INVALID_BODY" }, 400);
  }

  try {
    const adminClient = createServiceRoleClient();
    const store = createSupabaseOtpStore(adminClient);

    const { normalizedEmail } = await verifyEmailOtpChallenge({
      rawEmail: body?.email,
      rawOtp: body?.otp,
      clientIp: extractClientIp(request),
      store,
    });

    // Ensure a verified Supabase Auth user exists for this email.
    let isNewUser = false;
    const displayName = deriveDisplayName(normalizedEmail);
    const createRes = await adminClient.auth.admin.createUser({
      email: normalizedEmail,
      email_confirm: true,
      user_metadata: {
        display_name: displayName,
        auth_provider: "email_otp",
      },
    });

    if (createRes.error) {
      const msg = createRes.error.message.toLowerCase();
      const alreadyExists = msg.includes("already") || msg.includes("registered") || msg.includes("exists");
      if (!alreadyExists) {
        return jsonResponse(
          request,
          { error: "Unable to initialize your account right now.", reason: "AUTH_ACCOUNT_ERROR" },
          500,
        );
      }
    } else {
      isNewUser = true;
    }

    // Mint a genuine Supabase Auth session (JWT compatible with Postgres RLS auth.uid()).
    const linkRes = await adminClient.auth.admin.generateLink({
      type: "magiclink",
      email: normalizedEmail,
    });
    const hashedToken = linkRes.data?.properties?.hashed_token;
    if (linkRes.error || !hashedToken) {
      return jsonResponse(
        request,
        { error: "Unable to establish an authenticated session.", reason: "SESSION_MINT_FAILED" },
        500,
      );
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const verifyRes = await fetch(`${supabaseUrl}/auth/v1/verify`, {
      method: "POST",
      headers: {
        "apikey": anonKey,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        token_hash: hashedToken,
        type: "magiclink",
      }),
    });

    if (!verifyRes.ok) {
      return jsonResponse(
        request,
        { error: "Unable to complete sign-in session exchange.", reason: "SESSION_EXCHANGE_FAILED" },
        500,
      );
    }

    const sessionPayload = await verifyRes.json();
    const userId = String(sessionPayload?.user?.id ?? linkRes.data?.user?.id ?? "");
    const userEmail = String(sessionPayload?.user?.email ?? normalizedEmail);
    const resolvedName = String(
      sessionPayload?.user?.user_metadata?.display_name ?? displayName,
    );

    if (!userId || !sessionPayload?.access_token || !sessionPayload?.refresh_token) {
      return jsonResponse(
        request,
        { error: "Session response was incomplete.", reason: "SESSION_INCOMPLETE" },
        500,
      );
    }

    // Provision or refresh profile & default settings atomically on server side.
    const nowIso = new Date().toISOString();
    await adminClient
      .from("profiles")
      .upsert(
        {
          id: userId,
          email: userEmail,
          display_name: resolvedName,
          last_sign_in_at: nowIso,
        },
        { onConflict: "id", ignoreDuplicates: false },
      );

    await adminClient
      .from("user_settings")
      .upsert(
        { user_id: userId },
        { onConflict: "user_id", ignoreDuplicates: true },
      );

    const expiresIn = Number(sessionPayload.expires_in ?? 3600);
    const expiresAt = Number(
      sessionPayload.expires_at ?? Math.floor(Date.now() / 1000) + expiresIn,
    );

    return jsonResponse(
      request,
      {
        verified: true,
        isNewUser,
        session: {
          accessToken: String(sessionPayload.access_token),
          refreshToken: String(sessionPayload.refresh_token),
          expiresIn,
          expiresAt,
        },
        user: {
          uid: userId,
          email: userEmail,
          displayName: resolvedName,
          emailVerified: true,
        },
      },
      200,
    );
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
        error: "Unable to verify your code right now. Please try again.",
        reason: "INTERNAL_ERROR",
      },
      500,
    );
  }
});
