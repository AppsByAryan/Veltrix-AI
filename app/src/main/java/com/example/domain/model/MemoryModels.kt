package com.example.domain.model

import androidx.annotation.Keep

/**
 * Schema bounds mirrored 1:1 with supabase/migrations/001_veltrix_schema.sql (`public.ai_memories`).
 */
object MemoryConstraints {
    const val TABLE_AI_MEMORIES = "ai_memories"
    const val MIN_CONTENT_LENGTH = 3
    const val MAX_CONTENT_LENGTH = 500
    const val MAX_NORMALIZED_KEY_LENGTH = 160
    const val DEFAULT_LIST_LIMIT = 50
    const val BASELINE_LANGUAGE_STYLE_KEY = "init_language_style"
}

/**
 * Structured categories for non-sensitive persistent personalisation memory.
 * Strictly separate from raw conversation history.
 */
enum class MemoryCategory(val label: String, val description: String) {
    PREFERENCE("Preferences", "General assistant preferences and habits"),
    LANGUAGE_STYLE("Language & Style", "Preferred language, tone, and response style"),
    INTEREST("Interests & Hobbies", "Topics, hobbies, and domains you enjoy"),
    LEARNING("Learning Preferences", "How you like concepts explained"),
    EDUCATIONAL_GOAL("Educational Goals", "Courses, exams, and study milestones"),
    PROJECT("Ongoing Projects", "Active builds, research, or work streams"),
    PERSONAL_FACT("Shared Facts", "Useful non-sensitive facts you explicitly shared");

    companion object {
        fun fromStorageValue(raw: String?): MemoryCategory =
            entries.firstOrNull { it.name == raw } ?: PREFERENCE
    }
}

/**
 * Provenance tracking for every saved AI memory item.
 */
enum class MemorySource(val label: String) {
    USER_EXPLICIT("Saved by You"),
    CONVERSATION("Learned from Conversation"),
    PROFILE_INIT("Profile Initialisation");

    companion object {
        fun fromStorageValue(raw: String?): MemorySource =
            entries.firstOrNull { it.name == raw } ?: CONVERSATION
    }
}

/**
 * User-isolated persistent AI memory record in `public.ai_memories` (RLS `auth.uid() = user_id`).
 * Timestamps are UTC epoch milliseconds (`Long?`).
 */
@Keep
data class MemoryItem(
    val id: String = "",
    val uid: String = "",
    val category: String = MemoryCategory.PREFERENCE.name,
    val content: String = "",
    val normalizedKey: String = "",
    val source: String = MemorySource.CONVERSATION.name,
    val confidence: Double = 1.0,
    val pinned: Boolean = false,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    val lastReferencedAt: Long? = null
) {
    val resolvedCategory: MemoryCategory
        get() = MemoryCategory.fromStorageValue(category)

    val resolvedSource: MemorySource
        get() = MemorySource.fromStorageValue(source)
}

/**
 * Candidate memory extracted from user input or profile baseline before safety filtering
 * and Supabase persistence confirmation.
 */
data class MemoryCandidate(
    val category: MemoryCategory,
    val content: String,
    val source: MemorySource,
    val confidence: Double = 0.9,
    val pinned: Boolean = false,
    val deterministicDocId: String? = null
)

/**
 * Explicit outcome of attempting to persist a memory item.
 * VELTRIX never claims a memory was saved unless Supabase confirms the write.
 */
sealed interface MemorySaveOutcome {
    data class Saved(val item: MemoryItem) : MemorySaveOutcome
    data class UpdatedExisting(val item: MemoryItem) : MemorySaveOutcome
    data object SkippedDisabled : MemorySaveOutcome
    data class RejectedSensitive(val reason: String) : MemorySaveOutcome
    data class RejectedInvalid(val reason: String) : MemorySaveOutcome
}

/**
 * Summary returned after automatic memory initialisation upon Email OTP sign-in.
 */
data class MemoryInitializationReport(
    val userId: String,
    val newlyInitialized: Boolean,
    val memoryEnabled: Boolean,
    val baselineSeeded: Boolean,
    val existingMemoryCount: Int
)

/**
 * Sealed UI state for the Automatic AI Memory subsystem.
 */
sealed interface MemoryUiState {
    data object Loading : MemoryUiState

    data class Ready(
        val memoryEnabled: Boolean,
        val memoryInitialized: Boolean,
        val memories: List<MemoryItem>,
        val showPersonalizationNotice: Boolean = false,
        val isWorking: Boolean = false,
        val statusMessage: String? = null,
        val errorMessage: String? = null
    ) : MemoryUiState

    data class Error(
        val message: String
    ) : MemoryUiState
}
