package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

/**
 * Schema constraints mirrored 1:1 with firestore.rules and firebase-blueprint.json.
 */
object UserProfileConstraints {
    const val COLLECTION_USERS = "users"
    const val MIN_DISPLAY_NAME_LENGTH = 1
    const val MAX_DISPLAY_NAME_LENGTH = 120
    const val MAX_EMAIL_LENGTH = 254
    const val MAX_PHOTO_URL_LENGTH = 1024
    const val ROLE_STANDARD = "STANDARD"
}

/**
 * Preferred VELTRIX communication tone persisted in the user's Cloud Firestore profile.
 */
enum class ResponseStyle(val label: String, val description: String) {
    BALANCED("Balanced", "Clear, natural answers tailored to the task"),
    CONCISE("Concise", "Short, direct responses with minimal filler"),
    DETAILED("Detailed", "Thorough technical and conceptual explanations"),
    EDUCATIONAL("Educational", "Step-by-step teaching without skipping reasoning");

    companion object {
        fun fromFirestoreValue(raw: String?): ResponseStyle =
            entries.firstOrNull { it.name == raw } ?: BALANCED
    }
}

fun parseAssistantLanguage(raw: String?): AssistantLanguage =
    AssistantLanguage.entries.firstOrNull { it.name == raw } ?: AssistantLanguage.ENGLISH

/**
 * UID-isolated Cloud Firestore profile stored at /users/{userId}.
 *
 * Serialization safety rules:
 * - Annotated with @Keep and @IgnoreExtraProperties for R8 and forward-compatibility.
 * - Default values on every property so Firestore's CustomClassMapper can construct safely.
 * - Zero `is`-prefixed Boolean properties (prevents JavaBean getter name drift).
 * - Never stores passwords, OAuth tokens, or sensitive credentials.
 */
@Keep
@IgnoreExtraProperties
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
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    @ServerTimestamp val lastSignInAt: Timestamp? = null
) {
    val resolvedLanguage: AssistantLanguage
        get() = parseAssistantLanguage(preferredLanguage)

    val resolvedResponseStyle: ResponseStyle
        get() = ResponseStyle.fromFirestoreValue(responseStyle)

    val resolvedHistoryRetentionPolicy: HistoryRetentionPolicy
        get() = HistoryRetentionPolicy.fromFirestoreValue(historyRetentionPolicy)
}

/**
 * Sealed UI state for the Cloud Firestore user profile lifecycle.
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
