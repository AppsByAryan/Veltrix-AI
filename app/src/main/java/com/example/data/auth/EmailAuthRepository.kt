package com.example.data.auth

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseApiException
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseSession
import com.example.core.supabase.SupabaseSessionStore
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.EmailOtpErrorReason
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
import java.io.IOException
import java.util.Locale
import org.json.JSONObject

/**
 * Contract for passwordless Email OTP issuance and verification.
 */
interface EmailAuthRepository {
    suspend fun requestEmailOtp(rawEmail: String): EmailOtpRequestResult
    suspend fun verifyEmailOtp(rawEmail: String, rawOtp: String): EmailOtpVerifyResult

    companion object {
        const val OTP_LENGTH = 6
        private val EMAIL_REGEX = Regex(
            "^[A-Za-z0-9.!#\$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$"
        )

        fun normalizeEmail(raw: String): String = raw.trim().lowercase(Locale.ROOT)

        fun isValidEmail(raw: String): Boolean {
            val normalized = normalizeEmail(raw)
            return normalized.length in 5..254 && EMAIL_REGEX.matches(normalized)
        }

        fun sanitizeOtp(raw: String): String = raw.filter { it.isDigit() }.take(OTP_LENGTH)
    }
}

/**
 * Passwordless Email OTP authentication repository backed by Supabase Edge Functions:
 * - `send-email-otp`
 * - `verify-email-otp`
 *
 * All OTP generation, PBKDF2-SHA256 hashing, rate limiting, email delivery, and session minting
 * happen strictly on trusted Supabase Edge Functions.
 */
class SupabaseEmailAuthRepository(
    private val httpClient: SupabaseHttpClient,
    private val sessionStore: SupabaseSessionStore,
    private val onClearLocalCaches: () -> Unit = {}
) : EmailAuthRepository {

    override suspend fun requestEmailOtp(rawEmail: String): EmailOtpRequestResult {
        val email = EmailAuthRepository.normalizeEmail(rawEmail)
        if (!EmailAuthRepository.isValidEmail(email)) {
            return EmailOtpRequestResult.Failure(
                reason = EmailOtpErrorReason.INVALID_EMAIL,
                message = "Please enter a valid email address."
            )
        }

        return try {
            VeltrixDiagnostics.logAuth(event = "email_otp_request_start")
            val response = httpClient.invokeEdgeFunctionJson(
                functionName = "send-email-otp",
                payload = JSONObject().put("email", email),
                authenticated = false
            )
            val cooldown = response.optInt("cooldownSeconds", 60).coerceAtLeast(1)
            val expiresIn = response.optInt("expiresInSeconds", 300).coerceAtLeast(60)
            VeltrixDiagnostics.logAuth(event = "email_otp_request_sent", details = "cooldown=$cooldown")
            EmailOtpRequestResult.Sent(cooldownSeconds = cooldown, expiresInSeconds = expiresIn)
        } catch (e: SupabaseApiException) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_request_error",
                details = "http=${e.statusCode} reason=${e.reason}",
                isError = true
            )
            EmailOtpRequestResult.Failure(
                reason = mapErrorReason(e.reason, e.statusCode),
                message = e.message,
                retryAfterSeconds = e.retryAfterSeconds
            )
        } catch (e: IOException) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_request_offline",
                details = e.javaClass.simpleName,
                isError = true
            )
            EmailOtpRequestResult.Failure(
                reason = EmailOtpErrorReason.NETWORK_ERROR,
                message = "Network connection unavailable. Check your internet and try again."
            )
        } catch (e: Exception) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_request_unexpected",
                details = e.javaClass.simpleName,
                isError = true
            )
            EmailOtpRequestResult.Failure(
                reason = EmailOtpErrorReason.EDGE_FUNCTION_ERROR,
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "Unable to send verification code right now."
            )
        }
    }

    override suspend fun verifyEmailOtp(rawEmail: String, rawOtp: String): EmailOtpVerifyResult {
        val email = EmailAuthRepository.normalizeEmail(rawEmail)
        val otp = EmailAuthRepository.sanitizeOtp(rawOtp)
        if (!EmailAuthRepository.isValidEmail(email)) {
            return EmailOtpVerifyResult.Failure(
                reason = EmailOtpErrorReason.INVALID_EMAIL,
                message = "Please enter a valid email address."
            )
        }
        if (otp.length != EmailAuthRepository.OTP_LENGTH) {
            return EmailOtpVerifyResult.Failure(
                reason = EmailOtpErrorReason.INVALID_OTP_FORMAT,
                message = "Enter all 6 digits of your verification code."
            )
        }

        return try {
            VeltrixDiagnostics.logAuth(event = "email_otp_verify_start")
            val response = httpClient.invokeEdgeFunctionJson(
                functionName = "verify-email-otp",
                payload = JSONObject()
                    .put("email", email)
                    .put("otp", otp),
                authenticated = false
            )

            val sessionObj = response.optJSONObject("session")
            val userObj = response.optJSONObject("user")
            val accessToken = sessionObj?.optString("accessToken").orEmpty()
            val refreshToken = sessionObj?.optString("refreshToken").orEmpty()
            val expiresIn = sessionObj?.optLong("expiresIn", 3600L) ?: 3600L
            val expiresAt = sessionObj?.optLong(
                "expiresAt",
                (System.currentTimeMillis() / 1000L) + expiresIn
            ) ?: ((System.currentTimeMillis() / 1000L) + expiresIn)

            val uid = userObj?.optString("uid").orEmpty()
            if (accessToken.isBlank() || refreshToken.isBlank() || uid.isBlank()) {
                return EmailOtpVerifyResult.Failure(
                    reason = EmailOtpErrorReason.SESSION_ERROR,
                    message = "Verification succeeded, but the session payload was incomplete."
                )
            }

            val authenticatedUser = AuthenticatedUser(
                uid = uid,
                displayName = userObj?.optString("displayName")?.takeIf { it.isNotBlank() },
                email = userObj?.optString("email")?.takeIf { it.isNotBlank() } ?: email,
                photoUrl = null,
                isEmailVerified = userObj?.optBoolean("emailVerified", true) ?: true,
                providerId = "email_otp"
            )

            // Purge any prior account's in-memory caches before activating the new session.
            onClearLocalCaches()
            sessionStore.saveSession(
                SupabaseSession(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    expiresAtEpochSec = expiresAt,
                    user = authenticatedUser
                )
            )

            val isNewUser = response.optBoolean("isNewUser", false)
            VeltrixDiagnostics.logAuth(
                event = "email_otp_verify_success",
                uid = authenticatedUser.uid,
                details = "isNewUser=$isNewUser"
            )
            EmailOtpVerifyResult.Authenticated(user = authenticatedUser, isNewUser = isNewUser)
        } catch (e: SupabaseApiException) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_verify_error",
                details = "http=${e.statusCode} reason=${e.reason}",
                isError = true
            )
            EmailOtpVerifyResult.Failure(
                reason = mapErrorReason(e.reason, e.statusCode),
                message = e.message,
                remainingAttempts = e.remainingAttempts,
                retryAfterSeconds = e.retryAfterSeconds
            )
        } catch (e: IOException) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_verify_offline",
                details = e.javaClass.simpleName,
                isError = true
            )
            EmailOtpVerifyResult.Failure(
                reason = EmailOtpErrorReason.NETWORK_ERROR,
                message = "Network connection unavailable. Check your internet and try again."
            )
        } catch (e: Exception) {
            VeltrixDiagnostics.logAuth(
                event = "email_otp_verify_unexpected",
                details = e.javaClass.simpleName,
                isError = true
            )
            EmailOtpVerifyResult.Failure(
                reason = EmailOtpErrorReason.EDGE_FUNCTION_ERROR,
                message = e.message?.takeIf { it.isNotBlank() }
                    ?: "Unable to verify your code right now."
            )
        }
    }

    private fun mapErrorReason(reason: String, statusCode: Int): EmailOtpErrorReason {
        return when (reason.uppercase(Locale.ROOT)) {
            "INVALID_EMAIL" -> EmailOtpErrorReason.INVALID_EMAIL
            "INVALID_OTP_FORMAT" -> EmailOtpErrorReason.INVALID_OTP_FORMAT
            "DELIVERY_FAILED" -> EmailOtpErrorReason.DELIVERY_FAILED
            "EMAIL_PROVIDER_NOT_CONFIGURED" -> EmailOtpErrorReason.EMAIL_PROVIDER_NOT_CONFIGURED
            "BACKEND_NOT_CONFIGURED" -> EmailOtpErrorReason.BACKEND_NOT_CONFIGURED
            "OTP_EXPIRED" -> EmailOtpErrorReason.OTP_EXPIRED
            "INCORRECT_OTP" -> EmailOtpErrorReason.INCORRECT_OTP
            "OTP_ALREADY_USED" -> EmailOtpErrorReason.OTP_ALREADY_USED
            "OTP_INVALID_OR_EXPIRED" -> EmailOtpErrorReason.OTP_INVALID_OR_EXPIRED
            "TOO_MANY_ATTEMPTS" -> EmailOtpErrorReason.TOO_MANY_ATTEMPTS
            "COOLDOWN_ACTIVE" -> EmailOtpErrorReason.COOLDOWN_ACTIVE
            "RATE_LIMITED" -> EmailOtpErrorReason.RATE_LIMITED
            "UNAUTHORIZED", "UNAUTHENTICATED" -> EmailOtpErrorReason.UNAUTHENTICATED
            "SESSION_MINT_FAILED", "SESSION_EXCHANGE_FAILED", "SESSION_INCOMPLETE" ->
                EmailOtpErrorReason.SESSION_ERROR
            else -> when (statusCode) {
                429 -> EmailOtpErrorReason.RATE_LIMITED
                401 -> EmailOtpErrorReason.UNAUTHENTICATED
                else -> EmailOtpErrorReason.EDGE_FUNCTION_ERROR
            }
        }
    }
}
