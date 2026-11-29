package com.example.domain.model

import androidx.annotation.Keep
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Schema bounds aligned 1:1 with supabase/migrations/001_veltrix_schema.sql (`public.conversations`).
 */
object ConversationConstraints {
    const val TABLE_CONVERSATIONS = "conversations"
    const val MAX_TITLE_LENGTH = 160
    const val MAX_USER_PROMPT_LENGTH = 4000
    const val MAX_ASSISTANT_RESPONSE_LENGTH = 8000
    const val MAX_MODE_TAG_LENGTH = 80
    const val DEFAULT_QUERY_LIMIT = 100
}

/**
 * Cross-device conversation history retention preference stored on `public.profiles`.
 *
 * Strictly governs conversation history ONLY — never alters or deletes persistent AI memory.
 */
enum class HistoryRetentionPolicy(
    val label: String,
    val description: String,
    val retentionDays: Int?,
    val cloudSyncEnabled: Boolean
) {
    KEEP_FOREVER(
        label = "Keep Forever",
        description = "Sync across signed-in devices until you delete conversations manually.",
        retentionDays = null,
        cloudSyncEnabled = true
    ),
    DAYS_30(
        label = "30 Days",
        description = "Sync across devices and automatically prune conversations older than 30 days.",
        retentionDays = 30,
        cloudSyncEnabled = true
    ),
    DAYS_7(
        label = "7 Days",
        description = "Sync across devices and automatically prune conversations older than 7 days.",
        retentionDays = 7,
        cloudSyncEnabled = true
    ),
    SESSION_ONLY(
        label = "Session Only",
        description = "Keep new conversations in memory for this session only (no new cloud history writes).",
        retentionDays = null,
        cloudSyncEnabled = false
    );

    companion object {
        fun fromStorageValue(raw: String?): HistoryRetentionPolicy =
            entries.firstOrNull { it.name == raw } ?: DAYS_30
    }
}

enum class ConversationSourceChannel(val label: String) {
    TEXT("Text"),
    VOICE("Voice");

    companion object {
        fun fromStorageValue(raw: String?): ConversationSourceChannel =
            entries.firstOrNull { it.name == raw } ?: TEXT
    }
}

/**
 * Supabase PostgreSQL conversation history record in `public.conversations` (RLS `auth.uid() = user_id`).
 * Kept strictly separate from `public.ai_memories`.
 */
@Keep
data class ConversationRecord(
    val id: String = "",
    val uid: String = "",
    val title: String = "",
    val userPrompt: String = "",
    val assistantResponse: String = "",
    val language: String = AssistantLanguage.ENGLISH.name,
    val safetyClassification: String = ActionSafetyLevel.LOW_RISK.name,
    val modeTag: String = "Gemini 2.5",
    val sourceChannel: String = ConversationSourceChannel.TEXT.name,
    val createdAt: Long? = null,
    val updatedAt: Long? = null
) {
    val resolvedLanguage: AssistantLanguage
        get() = parseAssistantLanguage(language)

    val resolvedSafetyLevel: ActionSafetyLevel
        get() = ActionSafetyLevel.entries.firstOrNull { it.name == safetyClassification }
            ?: ActionSafetyLevel.LOW_RISK

    val resolvedChannel: ConversationSourceChannel
        get() = ConversationSourceChannel.fromStorageValue(sourceChannel)

    fun formattedTimestampLabel(): String {
        val epochMs = createdAt ?: return "Synced"
        val date = Date(epochMs)
        val now = Date()
        val sameDay = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(date) ==
            SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(now)
        val pattern = if (sameDay) "HH:mm" else "dd MMM, HH:mm"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(date)
    }

    fun toConversationEntry(): ConversationEntry = ConversationEntry(
        id = id,
        title = title,
        userPrompt = userPrompt,
        assistantResponse = assistantResponse,
        timestampLabel = formattedTimestampLabel(),
        language = resolvedLanguage,
        safetyClassification = resolvedSafetyLevel,
        modeTag = "${resolvedChannel.label} • $modeTag"
    )
}

/**
 * Sealed UI state for the synchronised Conversation History feature.
 */
sealed interface ConversationHistoryUiState {
    data object Loading : ConversationHistoryUiState

    data class Ready(
        val conversations: List<ConversationRecord>,
        val retentionPolicy: HistoryRetentionPolicy,
        val isMutating: Boolean = false,
        val statusMessage: String? = null,
        val errorMessage: String? = null
    ) : ConversationHistoryUiState {
        val conversationEntries: List<ConversationEntry>
            get() = conversations.map { it.toConversationEntry() }
    }

    data class Error(
        val message: String
    ) : ConversationHistoryUiState
}
