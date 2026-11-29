package com.example.domain.model

/**
 * Immutable representation of an authenticated VELTRIX user backed by Supabase Auth.
 * Always keyed by Supabase user UUID (`uid`); never stores passwords or raw secrets.
 */
data class AuthenticatedUser(
    val uid: String,
    val displayName: String?,
    val email: String?,
    val photoUrl: String? = null,
    val isEmailVerified: Boolean = true,
    val providerId: String = "email_otp"
) {
    val firstName: String
        get() = displayName
            ?.trim()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore("@")?.takeIf { it.isNotBlank() }
            ?: "Explorer"

    val initials: String
        get() {
            val parts = displayName?.trim()?.split(Regex("\\s+"))?.filter { it.isNotBlank() }
            return when {
                parts != null && parts.size >= 2 ->
                    "${parts.first().first().uppercaseChar()}${parts.last().first().uppercaseChar()}"
                parts != null && parts.size == 1 ->
                    parts.first().take(2).uppercase()
                !email.isNullOrBlank() ->
                    email.take(2).uppercase()
                else -> "VX"
            }
        }

    val isEmailOtpAccount: Boolean
        get() = providerId == "email_otp"

    val authProviderLabel: String
        get() = when (providerId.lowercase()) {
            "email_otp" -> "Email OTP"
            "email_password", "email" -> "Email & Password"
            "google" -> "Google (Supabase OAuth)"
            else -> "Supabase Account"
        }
}

sealed interface AuthState {
    data object Loading : AuthState
    data object Unauthenticated : AuthState
    data class Authenticated(val user: AuthenticatedUser) : AuthState
}

sealed interface AuthActionResult {
    data class Success(val user: AuthenticatedUser? = null) : AuthActionResult
    data object Cancelled : AuthActionResult
    data class Failure(val message: String) : AuthActionResult
}

enum class EmailAuthStep {
    EMAIL_ENTRY,
    OTP_VERIFICATION
}

enum class EmailAuthMode {
    EMAIL_OTP,
    PASSWORD_SIGN_IN,
    PASSWORD_REGISTER,
    PASSWORD_RESET
}

enum class EmailOtpErrorReason {
    INVALID_EMAIL,
    INVALID_OTP_FORMAT,
    NETWORK_ERROR,
    DELIVERY_FAILED,
    EMAIL_PROVIDER_NOT_CONFIGURED,
    BACKEND_NOT_CONFIGURED,
    OTP_EXPIRED,
    INCORRECT_OTP,
    OTP_ALREADY_USED,
    OTP_INVALID_OR_EXPIRED,
    TOO_MANY_ATTEMPTS,
    COOLDOWN_ACTIVE,
    RATE_LIMITED,
    UNAUTHENTICATED,
    EDGE_FUNCTION_ERROR,
    SESSION_ERROR
}

sealed interface EmailOtpRequestResult {
    data class Sent(
        val cooldownSeconds: Int = 60,
        val expiresInSeconds: Int = 300
    ) : EmailOtpRequestResult

    data class Failure(
        val reason: EmailOtpErrorReason,
        val message: String,
        val retryAfterSeconds: Int? = null
    ) : EmailOtpRequestResult
}

sealed interface EmailOtpVerifyResult {
    data class Authenticated(
        val user: AuthenticatedUser,
        val isNewUser: Boolean
    ) : EmailOtpVerifyResult

    data class Failure(
        val reason: EmailOtpErrorReason,
        val message: String,
        val remainingAttempts: Int? = null,
        val retryAfterSeconds: Int? = null
    ) : EmailOtpVerifyResult
}

sealed interface PasswordAuthResult {
    data class Authenticated(
        val user: AuthenticatedUser,
        val isNewUser: Boolean
    ) : PasswordAuthResult

    data class ConfirmationRequired(
        val email: String,
        val message: String
    ) : PasswordAuthResult

    data class Failure(val message: String) : PasswordAuthResult
}

sealed interface PasswordResetResult {
    data class Sent(val message: String) : PasswordResetResult
    data class Failure(val message: String) : PasswordResetResult
}
