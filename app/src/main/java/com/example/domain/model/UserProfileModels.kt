package com.example.domain.model

import androidx.annotation.Keep

/**
 * Schema constraints mirrored 1:1 with supabase/migrations/001_veltrix_schema.sql.
 */
object UserProfileConstraints {
    const val TABLE_PROFILES = "profiles"
    const val TABLE_USER_SETTINGS = "user_settings"
    const val MIN_DISPLAY_NAME_LENGTH = 1
    const val MAX_DISPLAY_NAME_LENGTH = 120
    const val MAX_EMAIL_LENGTH = 254
    const val MAX_PHOTO_URL_LENGTH = 1024
    const val ROLE_STANDARD = "STANDARD"
}

/**
 * Preferred VELTRIX communication tone persisted in the user's Supabase PostgreSQL profile.
 */
enum class ResponseStyle(val label: String, val description: String) {
    BALANCED("Balanced", "Clear, natural answers tailored to the task"),
    CONCISE("Concise", "Short, direct responses with minimal filler"),
    DETAILED("Detailed", "Thorough technical and conceptual explanations"),
    EDUCATIONAL("Educational", "Step-by-step teaching without skipping reasoning");

    companion object {
        fun fromStorageValue(raw: String?): ResponseStyle =
            entries.firstOrNull { it.name == raw } ?: BALANCED
    }
}

fun parseAssistantLanguage(raw: String?): AssistantLanguage =
    AssistantLanguage.entries.firstOrNull { it.name == raw } ?: AssistantLanguage.ENGLISH

/**
 * User-isolated Supabase PostgreSQL profile stored in `public.profiles` (keyed by `auth.uid()`).
 *
 * Timestamps are stored as UTC epoch milliseconds (`Long?`).
 * Never stores passwords, OAuth tokens, or sensitive credentials.
 */
@Keep
data class UserProfile(
    val uid: String = "",
    val displayName: String = "",
    val email: String? = null,
    val photoUrl: String? = null,
    val preferredLanguage: String = AssistantLanguage.ENGLISH.name,
    val responseStyle: String = ResponseStyle.BALANCED.name,
    val accountRole: String = UserProfileConstraints.ROLE_STANDARD,
    val memoryEnabled: Boolean = true,
    val memoryInitialized: Boolean = false,
    val educationModeEnabled: Boolean = false,
    val schoolModeRestricted: Boolean = false,
    val historyRetentionPolicy: String? = null,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    val lastSignInAt: Long? = null
) {
    val resolvedLanguage: AssistantLanguage
        get() = parseAssistantLanguage(preferredLanguage)

    val resolvedResponseStyle: ResponseStyle
        get() = ResponseStyle.fromStorageValue(responseStyle)

    val resolvedHistoryRetentionPolicy: HistoryRetentionPolicy
        get() = HistoryRetentionPolicy.fromStorageValue(historyRetentionPolicy)
}

/**
 * Sealed UI state for the Supabase user profile lifecycle.
 */
sealed interface UserProfileUiState {
    data object Loading : UserProfileUiState

    data class Ready(
        val profile: UserProfile,
        val isSaving: Boolean = false,
        val feedbackMessage: String? = null,
        val errorMessage: String? = null
    ) : UserProfileUiState

    data class Error(
        val message: String
    ) : UserProfileUiState
}
