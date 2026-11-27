package com.example.core.memory

import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import java.util.Locale

sealed interface MemorySafetyResult {
    data object Allowed : MemorySafetyResult
    data class Blocked(val reason: String) : MemorySafetyResult
}

/**
 * Strict client-side privacy and security guard preventing sensitive credentials,
 * passwords, tokens, financial numbers, or government IDs from ever being stored
 * in persistent AI memory.
 */
object MemorySafetyFilter {

    private val credentialKeywords = listOf(
        "password",
        "passcode",
        "passphrase",
        "pin code",
        "atm pin",
        "upi pin",
        "mpin",
        "otp",
        "one-time password",
        "verification code",
        "cvv",
        "cvc",
        "card number",
        "credit card",
        "debit card",
        "bank account",
        "routing number",
        "ifsc",
        "swift code",
        "api key",
        "secret key",
        "private key",
        "access token",
        "refresh token",
        "bearer ",
        "oauth token",
        "session token",
        "auth token",
        "recovery phrase",
        "seed phrase",
        "social security",
        "ssn",
        "aadhaar",
        "aadhar",
        "pan number",
        "passport number",
        "driver's license",
        "driving license"
    )

    // Matches common API key / JWT / secret token prefixes
    private val secretTokenPattern = Regex(
        pattern = "(?:sk-[A-Za-z0-9]{16,}|AIza[0-9A-Za-z\\-_]{20,}|ghp_[A-Za-z0-9]{20,}|eyJ[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+\\.[A-Za-z0-9_\\-]+|AKIA[0-9A-Z]{16})"
    )

    // Matches 13-19 digit payment card-like sequences (with optional spaces or hyphens)
    private val cardNumberPattern = Regex(
        pattern = "(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)"
    )

    // Matches US SSN (XXX-XX-XXXX) or Indian Aadhaar (XXXX XXXX XXXX) or PAN (ABCDE1234F)
    private val governmentIdPattern = Regex(
        pattern = "(?:\\b\\d{3}-\\d{2}-\\d{4}\\b|\\b\\d{4}[ -]\\d{4}[ -]\\d{4}\\b|\\b[A-Z]{5}\\d{4}[A-Z]\\b)"
    )

    // Matches explicit key=value secret assignments like "pin: 4821" or "pwd=..."
    private val shortPinOrPwdAssignment = Regex(
        pattern = "\\b(?:pwd|pass|pin|otp|cvv|cvc)\\s*[:=is]+\\s*[A-Za-z0-9!@#\$%^&*._-]{3,}",
        option = RegexOption.IGNORE_CASE
    )

    fun inspect(rawContent: String): MemorySafetyResult {
        val trimmed = rawContent.trim()
        if (trimmed.length < MemoryConstraints.MIN_CONTENT_LENGTH) {
            return MemorySafetyResult.Blocked("Memory text is too short to be useful.")
        }
        if (trimmed.length > MemoryConstraints.MAX_CONTENT_LENGTH) {
            return MemorySafetyResult.Blocked(
                "Memory text exceeds the ${MemoryConstraints.MAX_CONTENT_LENGTH}-character limit."
            )
        }

        val lower = trimmed.lowercase(Locale.ROOT)
        if (credentialKeywords.any { it in lower }) {
            return MemorySafetyResult.Blocked(
                "Blocked to protect your privacy: VELTRIX never stores passwords, PINs, OTPs, tokens, or financial/government credentials in AI memory."
            )
        }
        if (secretTokenPattern.containsMatchIn(trimmed)) {
            return MemorySafetyResult.Blocked(
                "Blocked: detected an authentication token or API key pattern."
            )
        }
        if (cardNumberPattern.containsMatchIn(trimmed)) {
            return MemorySafetyResult.Blocked(
                "Blocked: detected a payment card or financial account number pattern."
            )
        }
        if (governmentIdPattern.containsMatchIn(trimmed)) {
            return MemorySafetyResult.Blocked(
                "Blocked: detected a sensitive government identifier pattern."
            )
        }
        if (shortPinOrPwdAssignment.containsMatchIn(trimmed)) {
            return MemorySafetyResult.Blocked(
                "Blocked: detected a credential or PIN assignment."
            )
        }

        return MemorySafetyResult.Allowed
    }

    /**
     * Generates a deterministic, rules-compliant deduplication key (1..160 chars) so identical
     * preferences or facts across devices update in place instead of creating duplicates.
     */
    fun buildNormalizedKey(category: MemoryCategory, content: String): String {
        val slug = content
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(120)
            .ifBlank { "entry" }
        val prefix = category.name.lowercase(Locale.ROOT)
        return "$prefix:$slug".take(MemoryConstraints.MAX_NORMALIZED_KEY_LENGTH)
    }
}
