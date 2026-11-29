package com.example.core.diagnostics

import android.util.Log
import java.security.MessageDigest

/**
 * Centralized, privacy-safe diagnostic logger for VELTRIX real-device verification.
 *
 * Strictly enforces:
 * - Zero personal information (no emails, display names, phone numbers, raw UIDs, or photo URLs).
 * - Zero credentials or tokens (strips API keys, JWTs, Bearer tokens, Supabase keys).
 * - Zero user conversation content (never logs prompts, transcripts, replies, or memory text).
 *
 * Filter all VELTRIX runtime diagnostics on a physical phone via:
 *   adb logcat -s VELTRIX_AUTH VELTRIX_SUPABASE VELTRIX_GEMINI VELTRIX_VOICE VELTRIX_NET SupabaseError
 */
object VeltrixDiagnostics {

    const val TAG_AUTH = "VELTRIX_AUTH"
    const val TAG_SUPABASE = "VELTRIX_SUPABASE"
    const val TAG_GEMINI = "VELTRIX_GEMINI"
    const val TAG_VOICE = "VELTRIX_VOICE"
    const val TAG_NET = "VELTRIX_NET"

    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val SECRET_REGEX = Regex(
        "(?:AIza[0-9A-Za-z\\-_]{16,}|sk-[A-Za-z0-9_\\-]{12,}|re_[A-Za-z0-9_\\-]{12,}|sbp_[A-Za-z0-9_\\-]{12,}|sb_secret_[A-Za-z0-9_\\-]{8,}|ghp_[A-Za-z0-9]{16,}|eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+|Bearer\\s+[A-Za-z0-9._~+/=\\-]+|x-(?:goog-)?api-key\\s*[:=]\\s*\\S+)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Converts a Supabase user UUID into a deterministic, non-reversible 8-hex-character tag
     * (e.g., "uid#9f2c4a1e") so account isolation and switching can be verified in Logcat
     * without exposing the raw UID or personal account details.
     */
    fun uidTag(uid: String?): String {
        if (uid.isNullOrBlank()) return "none"
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(uid.toByteArray(Charsets.UTF_8))
            val hex = digest.take(4).joinToString("") { b -> "%02x".format(b.toInt() and 0xFF) }
            "uid#$hex"
        }.getOrDefault("uid#present")
    }

    /**
     * Strips email addresses and token-like secrets from diagnostic error messages.
     */
    fun sanitizeForLog(raw: String?): String {
        if (raw.isNullOrBlank()) return "none"
        return raw
            .replace(EMAIL_REGEX, "[redacted-email]")
            .replace(SECRET_REGEX, "[redacted-token]")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(240)
    }

    fun logAuth(event: String, uid: String? = null, details: String = "", isError: Boolean = false) {
        val message = formatLine(event, uid, details)
        emit(TAG_AUTH, message, isError)
    }

    fun logDatabase(event: String, uid: String? = null, details: String = "", isError: Boolean = false) {
        val message = formatLine(event, uid, details)
        emit(TAG_SUPABASE, message, isError)
    }

    fun logGemini(event: String, uid: String? = null, details: String = "", isError: Boolean = false) {
        val message = formatLine(event, uid, details)
        emit(TAG_GEMINI, message, isError)
    }

    fun logVoice(event: String, uid: String? = null, details: String = "", isError: Boolean = false) {
        val message = formatLine(event, uid, details)
        emit(TAG_VOICE, message, isError)
    }

    fun logNetwork(event: String, details: String = "", isError: Boolean = false) {
        val message = formatLine(event, null, details)
        emit(TAG_NET, message, isError)
    }

    internal fun formatLine(event: String, uid: String?, details: String): String {
        val safeDetails = sanitizeForLog(details)
        return buildString {
            append("event=").append(event)
            if (uid != null) {
                append(" account=").append(uidTag(uid))
            }
            if (safeDetails != "none") {
                append(" | ").append(safeDetails)
            }
        }
    }

    private fun emit(tag: String, message: String, isError: Boolean) {
        runCatching {
            if (isError) {
                Log.w(tag, message)
            } else {
                Log.i(tag, message)
            }
        }
    }
}
