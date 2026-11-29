package com.example.data.auth

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.ParsedAuthCallback
import com.example.core.supabase.SupabaseApiException
import com.example.core.supabase.SupabaseAuthOAuthHelper
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseSession
import com.example.core.supabase.SupabaseSessionStore
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.EmailOtpErrorReason
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
import com.example.domain.model.PasswordAuthResult
import com.example.domain.model.PasswordResetResult
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

/**
 * Contract for VELTRIX Supabase authentication flows:
 * - Passwordless Email OTP
 * - Email/Password registration & login
 * - Password reset
 * - Google OAuth (PKCE)
 */
interface EmailAuthRepository {
    suspend fun requestEmailOtp(rawEmail: String): EmailOtpRequestResult
    suspend fun verifyEmailOtp(rawEmail: String, rawOtp: String): EmailOtpVerifyResult

    suspend fun signInWithPassword(rawEmail: String, password: String): PasswordAuthResult =
        PasswordAuthResult.Failure("Email/password sign-in is not available.")

    suspend fun registerWithPassword(
        rawEmail: String,
        password: String,
        displayName: String? = null
    ): PasswordAuthResult =
        PasswordAuthResult.Failure("Email/password registration is not available.")

    suspend fun sendPasswordResetEmail(rawEmail: String): PasswordResetResult =
        PasswordResetResult.Failure("Password reset is not available.")

    fun prepareGoogleOAuthLaunchUrl(): Result<String> =
        Result.failure(UnsupportedOperationException("Google OAuth is not available."))

    suspend fun completeOAuthCallback(callbackUri: String): PasswordAuthResult =
        PasswordAuthResult.Failure("OAuth callback handling is not available.")

    companion object {
        const val OTP_LENGTH = 6
        const val MIN_PASSWORD_LENGTH = 8
        const val MAX_PASSWORD_LENGTH = 128

        private val EMAIL_REGEX = Regex(
            "^[A-Za-z0-9.!#\$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$"
        )

        fun normalizeEmail(raw: String): String = raw.trim().lowercase(Locale.ROOT)

        fun isValidEmail(raw: String): Boolean {
            val normalized = normalizeEmail(raw)
            return normalized.length in 5..254 && EMAIL_REGEX.matches(normalized)
        }

        fun sanitizeOtp(raw: String): String = raw.filter { it.isDigit() }.take(OTP_LENGTH)

        fun validatePasswordForRegistration(password: String): String? = when {
            password.isBlank() -> "Please enter a password."
            password.length < MIN_PASSWORD_LENGTH ->
                "Password must be at least $MIN_PASSWORD_LENGTH characters."
            password.length > MAX_PASSWORD_LENGTH ->
                "Password must be $MAX_PASSWORD_LENGTH characters or fewer."
            else -> null
        }
    }
}

/**
 * Full Supabase Auth repository supporting:
 * - Passwordless Email OTP via Edge Functions (`send-email-otp`, `verify-email-otp`)
 * - Email/Password registration & login via Supabase GoTrue (`/auth/v1/signup`, `/auth/v1/token?grant_type=password`)
 * - Password reset via Supabase GoTrue (`/auth/v1/recover`)
 * - Google OAuth via RFC 7636 PKCE (`/auth/v1/authorize?provider=google` + `/auth/v1/token?grant_type=pkce`)
 *
 * Never logs passwords, OTP codes, PKCE verifiers, or access/refresh tokens.
 */
class SupabaseEmailAuthRepository(
    private val httpClient: SupabaseHttpClient,
    private val sessionStore: SupabaseSessionStore,
    private val onClearLocalCaches: () -> Unit = {}
) : EmailAuthRepository {

    private val pendingPkceVerifier = AtomicReference<String?>(null)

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

    override suspend fun signInWithPassword(rawEmail: String, password: String): PasswordAuthResult {
        val email = EmailAuthRepository.normalizeEmail(rawEmail)
        if (!EmailAuthRepository.isValidEmail(email)) {
            return PasswordAuthResult.Failure("Please enter a valid email address.")
        }
        if (password.isBlank()) {
            return PasswordAuthResult.Failure("Please enter your password.")
        }

        return try {
            VeltrixDiagnostics.logAuth(event = "supabase_password_signin_start")
            val response = httpClient.authSignInWithPassword(email = email, password = password)
            val session = parseGoTrueSession(
                json = response,
                fallbackEmail = email,
                defaultProvider = "email_password"
            ) ?: return PasswordAuthResult.Failure("Sign-in succeeded, but the session payload was incomplete.")

            onClearLocalCaches()
            sessionStore.saveSession(session)
            VeltrixDiagnostics.logAuth(
                event = "supabase_password_signin_success",
                uid = session.user.uid
            )
            PasswordAuthResult.Authenticated(user = session.user, isNewUser = false)
        } catch (e: SupabaseApiException) {
            VeltrixDiagnostics.logAuth(
                event = "supabase_password_signin_error",
                details = "http=${e.statusCode} reason=${e.reason}",
                isError = true
            )
            PasswordAuthResult.Failure(e.message)
        } catch (e: IOException) {
            PasswordAuthResult.Failure("Network connection unavailable. Check your internet and try again.")
        } catch (e: Exception) {
            PasswordAuthResult.Failure(
                e.message?.takeIf { it.isNotBlank() } ?: "Unable to sign in right now."
            )
        }
    }

    override suspend fun registerWithPassword(
        rawEmail: String,
        password: String,
        displayName: String?
    ): PasswordAuthResult {
        val email = EmailAuthRepository.normalizeEmail(rawEmail)
        if (!EmailAuthRepository.isValidEmail(email)) {
            return PasswordAuthResult.Failure("Please enter a valid email address.")
        }
        val passwordError = EmailAuthRepository.validatePasswordForRegistration(password)
        if (passwordError != null) {
            return PasswordAuthResult.Failure(passwordError)
        }

        return try {
            VeltrixDiagnostics.logAuth(event = "supabase_password_register_start")
            val response = httpClient.authSignUpWithPassword(
                email = email,
                password = password,
                displayName = displayName?.trim()?.take(120)
            )
            val session = parseGoTrueSession(
                json = response,
                fallbackEmail = email,
                defaultProvider = "email_password"
            )
            if (session != null) {
                onClearLocalCaches()
                sessionStore.saveSession(session)
                VeltrixDiagnostics.logAuth(
                    event = "supabase_password_register_authenticated",
                    uid = session.user.uid
                )
                PasswordAuthResult.Authenticated(user = session.user, isNewUser = true)
            } else {
                VeltrixDiagnostics.logAuth(event = "supabase_password_register_confirmation_sent")
                PasswordAuthResult.ConfirmationRequired(
                    email = email,
                    message = "Account created for $email. Check your inbox to confirm your email address, then sign in."
                )
            }
        } catch (e: SupabaseApiException) {
            VeltrixDiagnostics.logAuth(
                event = "supabase_password_register_error",
                details = "http=${e.statusCode} reason=${e.reason}",
                isError = true
            )
            PasswordAuthResult.Failure(e.message)
        } catch (e: IOException) {
            PasswordAuthResult.Failure("Network connection unavailable. Check your internet and try again.")
        } catch (e: Exception) {
            PasswordAuthResult.Failure(
                e.message?.takeIf { it.isNotBlank() } ?: "Unable to create your account right now."
            )
        }
    }

    override suspend fun sendPasswordResetEmail(rawEmail: String): PasswordResetResult {
        val email = EmailAuthRepository.normalizeEmail(rawEmail)
        if (!EmailAuthRepository.isValidEmail(email)) {
            return PasswordResetResult.Failure("Please enter a valid email address.")
        }

        return try {
            VeltrixDiagnostics.logAuth(event = "supabase_password_reset_start")
            httpClient.authResetPasswordForEmail(
                email = email,
                redirectTo = SupabaseAuthOAuthHelper.REDIRECT_URI
            )
            VeltrixDiagnostics.logAuth(event = "supabase_password_reset_sent")
            PasswordResetResult.Sent(
                "If an account exists for $email, a password reset link has been sent."
            )
        } catch (e: SupabaseApiException) {
            VeltrixDiagnostics.logAuth(
                event = "supabase_password_reset_error",
                details = "http=${e.statusCode} reason=${e.reason}",
                isError = true
            )
            PasswordResetResult.Failure(e.message)
        } catch (e: IOException) {
            PasswordResetResult.Failure("Network connection unavailable. Check your internet and try again.")
        } catch (e: Exception) {
            PasswordResetResult.Failure(
                e.message?.takeIf { it.isNotBlank() } ?: "Unable to send password reset email right now."
            )
        }
    }

    override fun prepareGoogleOAuthLaunchUrl(): Result<String> = runCatching {
        httpClient.requireConfigured()
        val verifier = SupabaseAuthOAuthHelper.generateCodeVerifier()
        val challenge = SupabaseAuthOAuthHelper.computeS256CodeChallenge(verifier)
        pendingPkceVerifier.set(verifier)
        VeltrixDiagnostics.logAuth(event = "supabase_google_oauth_prepare")
        SupabaseAuthOAuthHelper.buildGoogleOAuthAuthorizeUrl(
            config = httpClient.config,
            codeChallenge = challenge
        )
    }

    override suspend fun completeOAuthCallback(callbackUri: String): PasswordAuthResult {
        return when (val parsed = SupabaseAuthOAuthHelper.parseAuthCallbackUri(callbackUri)) {
            is ParsedAuthCallback.Ignored -> {
                PasswordAuthResult.Failure("Authentication callback could not be verified.")
            }

            is ParsedAuthCallback.OAuthError -> {
                pendingPkceVerifier.set(null)
                VeltrixDiagnostics.logAuth(
                    event = "supabase_oauth_callback_error",
                    details = "error=${parsed.error}",
                    isError = true
                )
                PasswordAuthResult.Failure(parsed.description)
            }

            is ParsedAuthCallback.PkceCode -> {
                val verifier = pendingPkceVerifier.getAndSet(null)
                    ?: return PasswordAuthResult.Failure(
                        "Sign-in session expired before returning to VELTRIX. Please try Continue with Google again."
                    )
                try {
                    VeltrixDiagnostics.logAuth(event = "supabase_oauth_pkce_exchange_start")
                    val response = httpClient.authExchangePkceCode(
                        authCode = parsed.authCode,
                        codeVerifier = verifier
                    )
                    val session = parseGoTrueSession(
                        json = response,
                        fallbackEmail = null,
                        defaultProvider = "google"
                    ) ?: return PasswordAuthResult.Failure(
                        "Google sign-in completed, but the Supabase session payload was incomplete."
                    )
                    onClearLocalCaches()
                    sessionStore.saveSession(session)
                    VeltrixDiagnostics.logAuth(
                        event = "supabase_oauth_pkce_exchange_success",
                        uid = session.user.uid
                    )
                    PasswordAuthResult.Authenticated(user = session.user, isNewUser = false)
                } catch (e: SupabaseApiException) {
                    VeltrixDiagnostics.logAuth(
                        event = "supabase_oauth_pkce_exchange_error",
                        details = "http=${e.statusCode} reason=${e.reason}",
                        isError = true
                    )
                    PasswordAuthResult.Failure(e.message)
                } catch (e: IOException) {
                    PasswordAuthResult.Failure("Network connection unavailable while completing sign-in.")
                } catch (e: Exception) {
                    PasswordAuthResult.Failure(
                        e.message?.takeIf { it.isNotBlank() } ?: "Google sign-in could not be completed."
                    )
                }
            }

            is ParsedAuthCallback.FragmentSession -> {
                pendingPkceVerifier.set(null)
                try {
                    // Verify the token directly with Supabase GoTrue `/auth/v1/user` before accepting.
                    val userJson = httpClient.authGetCurrentUser(parsed.accessToken)
                    val user = parseGoTrueUser(
                        userObj = userJson,
                        fallbackEmail = null,
                        defaultProvider = if (parsed.type == "recovery") "email_password" else "google"
                    ) ?: return PasswordAuthResult.Failure("Unable to verify user identity from callback.")

                    val expiresAt = (System.currentTimeMillis() / 1000L) + parsed.expiresInSeconds
                    onClearLocalCaches()
                    sessionStore.saveSession(
                        SupabaseSession(
                            accessToken = parsed.accessToken,
                            refreshToken = parsed.refreshToken,
                            expiresAtEpochSec = expiresAt,
                            user = user
                        )
                    )
                    VeltrixDiagnostics.logAuth(
                        event = "supabase_fragment_callback_verified",
                        uid = user.uid
                    )
                    PasswordAuthResult.Authenticated(user = user, isNewUser = false)
                } catch (e: SupabaseApiException) {
                    PasswordAuthResult.Failure(e.message)
                } catch (e: IOException) {
                    PasswordAuthResult.Failure("Network connection unavailable while verifying sign-in.")
                } catch (e: Exception) {
                    PasswordAuthResult.Failure(
                        e.message?.takeIf { it.isNotBlank() } ?: "Unable to verify authentication callback."
                    )
                }
            }
        }
    }

    private fun parseGoTrueSession(
        json: JSONObject,
        fallbackEmail: String?,
        defaultProvider: String
    ): SupabaseSession? {
        val sessionNode = json.optJSONObject("session") ?: json
        val accessToken = sessionNode.optString("access_token").trim()
        val refreshToken = sessionNode.optString("refresh_token").trim()
        if (accessToken.isBlank() || refreshToken.isBlank()) return null

        val userObj = sessionNode.optJSONObject("user") ?: json.optJSONObject("user") ?: return null
        val user = parseGoTrueUser(
            userObj = userObj,
            fallbackEmail = fallbackEmail,
            defaultProvider = defaultProvider
        ) ?: return null

        val expiresIn = sessionNode.optLong("expires_in", 3600L).coerceAtLeast(60L)
        val expiresAt = sessionNode.optLong(
            "expires_at",
            (System.currentTimeMillis() / 1000L) + expiresIn
        )
        return SupabaseSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt,
            user = user
        )
    }

    private fun parseGoTrueUser(
        userObj: JSONObject,
        fallbackEmail: String?,
        defaultProvider: String
    ): AuthenticatedUser? {
        val uid = userObj.optString("id").trim()
        if (uid.isBlank()) return null

        val userMeta = userObj.optJSONObject("user_metadata")
        val appMeta = userObj.optJSONObject("app_metadata")

        val displayName = userMeta?.optString("full_name")?.takeIf { it.isNotBlank() }
            ?: userMeta?.optString("name")?.takeIf { it.isNotBlank() }
            ?: userMeta?.optString("display_name")?.takeIf { it.isNotBlank() }
        val photoUrl = userMeta?.optString("avatar_url")?.takeIf { it.isNotBlank() }
            ?: userMeta?.optString("picture")?.takeIf { it.isNotBlank() }
        val email = userObj.optString("email").takeIf { it.isNotBlank() } ?: fallbackEmail
        val provider = appMeta?.optString("provider")?.takeIf { it.isNotBlank() } ?: defaultProvider
        val normalizedProvider = when (provider.lowercase(Locale.ROOT)) {
            "email" -> "email_password"
            else -> provider.lowercase(Locale.ROOT)
        }
        val emailVerified = userObj.optString("email_confirmed_at").isNotBlank() ||
            userObj.optString("confirmed_at").isNotBlank() ||
            normalizedProvider == "google"

        return AuthenticatedUser(
            uid = uid,
            displayName = displayName,
            email = email,
            photoUrl = photoUrl,
            isEmailVerified = emailVerified,
            providerId = normalizedProvider
        )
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
