package com.example.core.supabase

import com.example.core.diagnostics.VeltrixDiagnostics
import java.io.IOException

enum class SupabaseOperationType {
    AUTH,
    GET,
    LIST,
    CREATE,
    UPDATE,
    DELETE,
    EDGE_FUNCTION
}

class SupabaseApiException(
    val statusCode: Int,
    val reason: String,
    override val message: String,
    val retryAfterSeconds: Int? = null,
    val remainingAttempts: Int? = null,
    cause: Throwable? = null
) : Exception(message, cause)

fun friendlySupabaseErrorMessage(
    error: Throwable,
    fallback: String = "Unable to sync with VELTRIX cloud right now."
): String {
    return when (error) {
        is SupabaseApiException -> when {
            error.reason == "BACKEND_NOT_CONFIGURED" ->
                "Supabase backend is not configured yet. Set SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets."
            error.statusCode == 401 ->
                "Your VELTRIX session has expired. Please sign in again."
            error.statusCode == 403 ->
                "Access denied by row-level security. Please verify your signed-in account."
            error.statusCode == 429 ->
                error.message.ifBlank { "Too many requests. Please wait a moment and try again." }
            error.statusCode in 500..599 ->
                error.message.ifBlank { "VELTRIX cloud is temporarily unavailable. Please try again shortly." }
            error.message.isNotBlank() -> error.message
            else -> fallback
        }
        is IOException ->
            "You appear to be offline or the network is unstable. VELTRIX will reconnect automatically when internet returns."
        else -> error.message?.takeIf { it.isNotBlank() } ?: fallback
    }
}

fun handleSupabaseError(
    error: Throwable,
    operation: SupabaseOperationType,
    resourcePath: String,
    uid: String? = null
): Nothing {
    val safeReason = when (error) {
        is SupabaseApiException -> "http=${error.statusCode} reason=${error.reason}"
        is IOException -> "io=${error.javaClass.simpleName}"
        else -> "err=${error.javaClass.simpleName}"
    }
    VeltrixDiagnostics.logDatabase(
        event = "supabase_error",
        uid = uid,
        details = "op=${operation.name} path=$resourcePath $safeReason",
        isError = true
    )
    throw error
}
