package com.example.core.supabase

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Result of parsing an incoming `veltrix://auth-callback` OAuth / password-recovery deep link.
 */
sealed interface ParsedAuthCallback {
    data class PkceCode(val authCode: String) : ParsedAuthCallback

    data class FragmentSession(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSeconds: Long,
        val type: String?
    ) : ParsedAuthCallback

    data class OAuthError(
        val error: String,
        val description: String
    ) : ParsedAuthCallback

    data object Ignored : ParsedAuthCallback
}

/**
 * Pure-Kotlin RFC 7636 PKCE & Supabase GoTrue OAuth URL/callback utilities.
 *
 * Uses `SecureRandom` + `SHA-256` + RFC 4648 Base64URL without padding so it works identically
 * across Android API 24+ and JVM unit tests with zero Firebase or Google Play Services dependencies.
 */
object SupabaseAuthOAuthHelper {

    const val REDIRECT_SCHEME = "veltrix"
    const val REDIRECT_HOST = "auth-callback"
    const val REDIRECT_URI = "$REDIRECT_SCHEME://$REDIRECT_HOST"

    private val secureRandom = SecureRandom()
    private val base64UrlAlphabet =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()

    /**
     * Generates a cryptographically strong 43-character RFC 7636 PKCE `code_verifier` (256 bits).
     */
    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return base64UrlEncodeNoPadding(bytes)
    }

    /**
     * Computes `BASE64URL-ENCODE(SHA256(ASCII(code_verifier)))` per RFC 7636 Section 4.2.
     */
    fun computeS256CodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return base64UrlEncodeNoPadding(digest)
    }

    /**
     * Builds the Supabase Auth Google OAuth PKCE authorization URL.
     */
    fun buildGoogleOAuthAuthorizeUrl(
        config: SupabaseConfig,
        codeChallenge: String,
        redirectTo: String = REDIRECT_URI
    ): String {
        require(config.isConfigured) {
            "Supabase backend is not configured. Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets."
        }
        require(codeChallenge.isNotBlank()) { "PKCE code_challenge cannot be blank." }
        return "${config.authBaseUrl}/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("provider", "google")
            .addQueryParameter("redirect_to", redirectTo)
            .addQueryParameter("code_challenge", codeChallenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()
    }

    fun isVeltrixAuthCallbackUri(rawUri: String?): Boolean {
        if (rawUri.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return false
        return uri.scheme.equals(REDIRECT_SCHEME, ignoreCase = true) &&
            uri.host.equals(REDIRECT_HOST, ignoreCase = true)
    }

    /**
     * Strictly validates that [rawUri] matches `veltrix://auth-callback` and parses either:
     * - PKCE authorization code (`?code=...`)
     * - OAuth error (`?error=...&error_description=...` or fragment equivalent)
     * - Implicit / recovery fragment session (`#access_token=...&refresh_token=...`)
     */
    fun parseAuthCallbackUri(rawUri: String?): ParsedAuthCallback {
        if (!isVeltrixAuthCallbackUri(rawUri)) return ParsedAuthCallback.Ignored
        val uri = runCatching { URI(rawUri!!.trim()) }.getOrNull() ?: return ParsedAuthCallback.Ignored

        val queryParams = parseFormEncodedParams(uri.rawQuery)
        val fragmentParams = parseFormEncodedParams(uri.rawFragment)

        val error = queryParams["error"] ?: fragmentParams["error"]
        if (!error.isNullOrBlank()) {
            val desc = queryParams["error_description"]
                ?: fragmentParams["error_description"]
                ?: error
            return ParsedAuthCallback.OAuthError(error = error, description = desc)
        }

        val authCode = queryParams["code"]?.trim().orEmpty()
        if (authCode.isNotBlank()) {
            return ParsedAuthCallback.PkceCode(authCode = authCode)
        }

        val accessToken = fragmentParams["access_token"]?.trim().orEmpty()
        val refreshToken = fragmentParams["refresh_token"]?.trim().orEmpty()
        if (accessToken.isNotBlank() && refreshToken.isNotBlank()) {
            val expiresIn = fragmentParams["expires_in"]?.toLongOrNull()?.coerceAtLeast(60L) ?: 3600L
            return ParsedAuthCallback.FragmentSession(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresInSeconds = expiresIn,
                type = fragmentParams["type"]
            )
        }

        return ParsedAuthCallback.Ignored
    }

    private fun parseFormEncodedParams(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx <= 0) return@forEach
            val key = decodeComponent(pair.substring(0, idx))
            val value = decodeComponent(pair.substring(idx + 1))
            if (key.isNotBlank()) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeComponent(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)

    internal fun base64UrlEncodeNoPadding(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val out = StringBuilder((input.size * 4 + 2) / 3)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val hasB1 = i + 1 < input.size
            val hasB2 = i + 2 < input.size
            val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(base64UrlAlphabet[(triple ushr 18) and 0x3F])
            out.append(base64UrlAlphabet[(triple ushr 12) and 0x3F])
            if (hasB1) {
                out.append(base64UrlAlphabet[(triple ushr 6) and 0x3F])
            }
            if (hasB2) {
                out.append(base64UrlAlphabet[triple and 0x3F])
            }
            i += 3
        }
        return out.toString()
    }
}

/**
 * Process-scoped event bus relaying validated `veltrix://auth-callback` deep-link URIs
 * from [com.example.MainActivity] to the active authentication UI without retaining tokens on disk.
 */
object SupabaseAuthCallbackBus {
    private val _callbackUris = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val callbackUris: SharedFlow<String> = _callbackUris.asSharedFlow()

    fun emitIfAuthCallback(rawUri: String?): Boolean {
        if (!SupabaseAuthOAuthHelper.isVeltrixAuthCallbackUri(rawUri)) return false
        return _callbackUris.tryEmit(rawUri!!.trim())
    }
}
