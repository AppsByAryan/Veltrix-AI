import { buildCorsHeaders, jsonResponse } from "../_shared/cors.ts";
import { createServiceRoleClient } from "../_shared/supabaseOtpStore.ts";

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

  try {
    const adminClient = createServiceRoleClient();
    const { data: userData, error: userError } = await adminClient.auth.getUser(token);
    if (userError || !userData?.user?.id) {
      return jsonResponse(
        request,
        { error: "Invalid or expired session. Please sign in again.", reason: "UNAUTHORIZED" },
        401,
      );
    }

    const userId = userData.user.id;
    // Deleting auth.users cascades public.profiles, public.user_settings, public.ai_memories, public.conversations.
    const { error: deleteError } = await adminClient.auth.admin.deleteUser(userId);
    if (deleteError) {
      return jsonResponse(
        request,
        { error: "Unable to delete your account right now.", reason: "DELETE_FAILED" },
        500,
      );
    }

    return jsonResponse(request, { deleted: true }, 200);
  } catch {
    return jsonResponse(
      request,
      { error: "Unable to process account deletion right now.", reason: "INTERNAL_ERROR" },
      500,
    );
  }
});
