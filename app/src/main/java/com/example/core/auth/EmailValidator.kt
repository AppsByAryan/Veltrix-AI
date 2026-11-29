package com.example.core.auth

/**
 * Pure Kotlin email normalization and syntax validation usable in both Android and JVM tests.
 * Mirrors the server-side Cloud Functions validation rules.
 */
object EmailValidator {
    private const val MAX_EMAIL_LENGTH = 254
    private val EMAIL_REGEX = Regex(
        "^[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$"
    )
    private val OTP_REGEX = Regex("^\\d{6}$")

    fun normalize(raw: String): String = raw.trim().lowercase()

    fun isValidEmail(raw: String): Boolean {
        if (raw.contains('\r') || raw.contains('\n') || raw.contains('\u0000')) {
            return false
        }
        val normalized = normalize(raw)
        if (normalized.isEmpty() || normalized.length > MAX_EMAIL_LENGTH) {
            return false
        }
        return EMAIL_REGEX.matches(normalized)
    }

    fun validateEmailError(raw: String): String? {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> "Please enter your email address."
            trimmed.length > MAX_EMAIL_LENGTH -> "Email address is too long."
            !isValidEmail(trimmed) -> "Please enter a valid email address (for example, name@domain.com)."
            else -> null
        }
    }

    fun sanitizeOtpInput(raw: String): String =
        raw.filter { it.isDigit() }.take(6)

    fun isValidOtp(raw: String): Boolean =
        OTP_REGEX.matches(raw.trim())
}
