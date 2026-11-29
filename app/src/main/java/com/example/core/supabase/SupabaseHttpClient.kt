package com.example.core.supabase

import com.example.core.diagnostics.VeltrixDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Lightweight, zero-bloat OkHttp Supabase client supporting:
 * - PostgREST parameterized queries (`GET`, `POST`, `PATCH`, `DELETE`) with RLS JWTs
 * - Automatic Supabase Auth refresh-token rotation (`/auth/v1/token?grant_type=refresh_token`)
 * - Supabase Edge Function JSON calls and Server-Sent Events (SSE) streaming
 */
class SupabaseHttpClient(
    val config: SupabaseConfig = SupabaseConfig.fromBuildConfig(),
    private val sessionStore: SupabaseSessionStore,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) {

    private val refreshMutex = Mutex()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun requireConfigured() {
        if (!config.isConfigured) {
            throw SupabaseApiException(
                statusCode = 503,
                reason = "BACKEND_NOT_CONFIGURED",
                message = "Supabase backend is not configured. Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets."
            )
        }
    }

    /**
     * Returns a valid Supabase Auth access token, automatically refreshing via refresh_token if expiring.
     */
    suspend fun getValidAccessToken(): String {
        requireConfigured()
        val existing = sessionStore.awaitInitialLoad()
            ?: throw SupabaseApiException(401, "UNAUTHENTICATED", "Please sign in to continue.")

        if (!existing.isExpiredOrExpiringSoon()) {
            return existing.accessToken
        }

        return refreshMutex.withLock {
            val latest = sessionStore.currentSession
                ?: throw SupabaseApiException(401, "UNAUTHENTICATED", "Please sign in to continue.")
            if (!latest.isExpiredOrExpiringSoon()) {
                return@withLock latest.accessToken
            }

            val refreshed = refreshAccessToken(latest)
            sessionStore.saveSession(refreshed)
            refreshed.accessToken
        }
    }

    private suspend fun refreshAccessToken(current: SupabaseSession): SupabaseSession =
        withContext(Dispatchers.IO) {
            val url = "${config.authBaseUrl}/token".toHttpUrl().newBuilder()
                .addQueryParameter("grant_type", "refresh_token")
                .build()
            val bodyJson = JSONObject().put("refresh_token", current.refreshToken).toString()
            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .header("apikey", config.anonKey)
                .header("Content-Type", "application/json")
                .build()

            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (resp.code == 400 || resp.code == 401) {
                        sessionStore.clearSession()
                    }
                    throw parseApiException(resp.code, raw, "Session refresh failed. Please sign in again.")
                }
                val json = JSONObject(raw)
                val accessToken = json.optString("access_token")
                val refreshToken = json.optString("refresh_token", current.refreshToken)
                val expiresIn = json.optLong("expires_in", 3600L)
                val expiresAt = json.optLong("expires_at", (System.currentTimeMillis() / 1000L) + expiresIn)
                if (accessToken.isBlank()) {
                    throw SupabaseApiException(401, "SESSION_ERROR", "Refreshed session was incomplete.")
                }
                current.copy(
                    accessToken = accessToken,
                    refreshToken = refreshToken.ifBlank { current.refreshToken },
                    expiresAtEpochSec = expiresAt
                )
            }
        }

    suspend fun postgrestGetArray(
        table: String,
        queryParams: List<Pair<String, String>> = emptyList()
    ): JSONArray = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
        val urlBuilder = "${config.restBaseUrl}/$table".toHttpUrl().newBuilder()
        queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .get()
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Failed to load $table.")
            }
            if (raw.isBlank()) JSONArray() else JSONArray(raw)
        }
    }

    suspend fun postgrestInsertOrUpsert(
        table: String,
        payload: JSONObject,
        upsert: Boolean = false,
        onConflict: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
        val urlBuilder = "${config.restBaseUrl}/$table".toHttpUrl().newBuilder()
        if (upsert && !onConflict.isNullOrBlank()) {
            urlBuilder.addQueryParameter("on_conflict", onConflict)
        }
        val prefer = if (upsert) {
            "resolution=merge-duplicates,return=representation"
        } else {
            "return=representation"
        }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", prefer)
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Failed to save $table.")
            }
            extractFirstJsonObject(raw)
        }
    }

    suspend fun postgrestPatch(
        table: String,
        queryParams: List<Pair<String, String>>,
        payload: JSONObject
    ): JSONArray = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
        val urlBuilder = "${config.restBaseUrl}/$table".toHttpUrl().newBuilder()
        queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .patch(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "return=representation")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Failed to update $table.")
            }
            if (raw.isBlank()) JSONArray() else JSONArray(raw)
        }
    }

    suspend fun postgrestDelete(
        table: String,
        queryParams: List<Pair<String, String>>
    ): Int = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
        val urlBuilder = "${config.restBaseUrl}/$table".toHttpUrl().newBuilder()
        queryParams.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .delete()
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $token")
            .header("Prefer", "return=representation")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Failed to delete from $table.")
            }
            if (raw.isBlank()) 0 else runCatching { JSONArray(raw).length() }.getOrDefault(0)
        }
    }

    suspend fun invokeEdgeFunctionJson(
        functionName: String,
        payload: JSONObject,
        authenticated: Boolean
    ): JSONObject = withContext(Dispatchers.IO) {
        requireConfigured()
        val authToken = if (authenticated) getValidAccessToken() else config.anonKey
        val req = Request.Builder()
            .url("${config.functionsBaseUrl}/$functionName")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $authToken")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Edge Function $functionName failed.")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    /**
     * Streams Server-Sent Events (`data: {...}`) from a Supabase Edge Function.
     */
    fun invokeEdgeFunctionSse(
        functionName: String,
        payload: JSONObject
    ): Flow<String> = flow {
        requireConfigured()
        val token = getValidAccessToken()
        val req = Request.Builder()
            .url("${config.functionsBaseUrl}/$functionName")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .build()

        val call = okHttpClient.newCall(req)
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    throw parseApiException(resp.code, raw, "Streaming call $functionName failed.")
                }
                val source = resp.body?.source()
                    ?: throw IOException("Empty streaming response body.")
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        val data = line.removePrefix("data:").trim()
                        if (data.isNotEmpty() && data != "[DONE]") {
                            emit(data)
                        }
                    }
                }
            }
        } finally {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Registers a new Supabase Auth user with email and password (`POST /auth/v1/signup`).
     */
    suspend fun authSignUpWithPassword(
        email: String,
        password: String,
        displayName: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        requireConfigured()
        val payload = JSONObject()
            .put("email", email)
            .put("password", password)
        if (!displayName.isNullOrBlank()) {
            payload.put("data", JSONObject().put("full_name", displayName.trim()))
        }
        val req = Request.Builder()
            .url("${config.authBaseUrl}/signup")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Unable to create account right now.")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    /**
     * Authenticates an existing Supabase Auth user with email and password
     * (`POST /auth/v1/token?grant_type=password`).
     */
    suspend fun authSignInWithPassword(
        email: String,
        password: String
    ): JSONObject = withContext(Dispatchers.IO) {
        requireConfigured()
        val url = "${config.authBaseUrl}/token".toHttpUrl().newBuilder()
            .addQueryParameter("grant_type", "password")
            .build()
        val payload = JSONObject()
            .put("email", email)
            .put("password", password)
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Invalid email or password.")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    /**
     * Sends a password reset email via Supabase Auth (`POST /auth/v1/recover`).
     */
    suspend fun authResetPasswordForEmail(
        email: String,
        redirectTo: String = SupabaseAuthOAuthHelper.REDIRECT_URI
    ) = withContext(Dispatchers.IO) {
        requireConfigured()
        val url = "${config.authBaseUrl}/recover".toHttpUrl().newBuilder()
            .addQueryParameter("redirect_to", redirectTo)
            .build()
        val payload = JSONObject().put("email", email)
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Unable to send password reset email.")
            }
        }
    }

    /**
     * Exchanges an OAuth PKCE authorization code and verifier for a verified Supabase Auth session
     * (`POST /auth/v1/token?grant_type=pkce`).
     */
    suspend fun authExchangePkceCode(
        authCode: String,
        codeVerifier: String
    ): JSONObject = withContext(Dispatchers.IO) {
        requireConfigured()
        val url = "${config.authBaseUrl}/token".toHttpUrl().newBuilder()
            .addQueryParameter("grant_type", "pkce")
            .build()
        val payload = JSONObject()
            .put("auth_code", authCode)
            .put("code_verifier", codeVerifier)
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("apikey", config.anonKey)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Google sign-in could not be completed.")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    /**
     * Verifies a Supabase access token server-side and returns the authoritative user record
     * (`GET /auth/v1/user`).
     */
    suspend fun authGetCurrentUser(accessToken: String): JSONObject = withContext(Dispatchers.IO) {
        requireConfigured()
        val req = Request.Builder()
            .url("${config.authBaseUrl}/user")
            .get()
            .header("apikey", config.anonKey)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw parseApiException(resp.code, raw, "Unable to verify session token.")
            }
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }
    }

    suspend fun signOutRemote() {
        val current = sessionStore.currentSession ?: return
        if (!config.isConfigured) return
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("${config.authBaseUrl}/logout")
                    .post("{}".toRequestBody(jsonMediaType))
                    .header("apikey", config.anonKey)
                    .header("Authorization", "Bearer ${current.accessToken}")
                    .build()
                okHttpClient.newCall(req).execute().close()
            }.onFailure { err ->
                VeltrixDiagnostics.logAuth(
                    event = "supabase_remote_logout_skipped",
                    uid = current.user.uid,
                    details = err.javaClass.simpleName
                )
            }
        }
    }

    private fun extractFirstJsonObject(raw: String): JSONObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return JSONObject()
        return if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            if (arr.length() > 0) arr.getJSONObject(0) else JSONObject()
        } else {
            JSONObject(trimmed)
        }
    }

    private fun parseApiException(statusCode: Int, rawBody: String, fallback: String): SupabaseApiException {
        val json = runCatching { JSONObject(rawBody) }.getOrNull()
        val reason = json?.optString("reason")
            ?.takeIf { it.isNotBlank() }
            ?: json?.optString("error_code")?.takeIf { it.isNotBlank() }
            ?: json?.optString("code")?.takeIf { it.isNotBlank() }
            ?: "HTTP_$statusCode"
        val message = json?.optString("error_description")
            ?.takeIf { it.isNotBlank() }
            ?: json?.optString("msg")?.takeIf { it.isNotBlank() }
            ?: json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: json?.optString("error")?.takeIf { it.isNotBlank() }
            ?: fallback
        val retryAfter = if (json?.has("retryAfterSeconds") == true) {
            json.optInt("retryAfterSeconds")
        } else null
        val remaining = if (json?.has("remainingAttempts") == true) {
            json.optInt("remainingAttempts")
        } else null

        return SupabaseApiException(
            statusCode = statusCode,
            reason = reason,
            message = message,
            retryAfterSeconds = retryAfter,
            remainingAttempts = remaining
        )
    }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        fun nowIsoUtc(): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(Date())
        }

        fun epochMillisToIsoUtc(epochMillis: Long): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(Date(epochMillis))
        }

        /**
         * Parses PostgreSQL ISO-8601 `timestamptz` strings into UTC epoch milliseconds across API 24+.
         */
        fun parseIsoTimestampMillis(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            val normalized = normalizeIsoTimestamp(raw)
            val patterns = listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSSX",
                "yyyy-MM-dd'T'HH:mm:ssX"
            )
            for (pattern in patterns) {
                val parsed = runCatching {
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    sdf.timeZone = TimeZone.getTimeZone("UTC")
                    sdf.parse(normalized)?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
            return null
        }

        private fun normalizeIsoTimestamp(raw: String): String {
            var s = raw.trim().replace(' ', 'T')
            if (s.endsWith("+00:00")) {
                s = s.removeSuffix("+00:00") + "Z"
            } else if (s.endsWith("+00")) {
                s = s.removeSuffix("+00") + "Z"
            }
            // Trim microseconds (6 digits) to milliseconds (3 digits) for SimpleDateFormat.
            val dotIdx = s.indexOf('.')
            if (dotIdx > 0) {
                val suffixIdx = s.indexOfAny(charArrayOf('Z', '+', '-'), startIndex = dotIdx + 1)
                if (suffixIdx > dotIdx) {
                    val frac = s.substring(dotIdx + 1, suffixIdx)
                    val millis = frac.padEnd(3, '0').take(3)
                    s = s.substring(0, dotIdx + 1) + millis + s.substring(suffixIdx)
                }
            }
            return s
        }
    }
}
