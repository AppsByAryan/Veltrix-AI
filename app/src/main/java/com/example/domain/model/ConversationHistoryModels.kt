package com.example.domain.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Schema bounds aligned 1:1 with firestore.rules and firebase-blueprint.json
 * for /users/{userId}/conversations/{conversationId}.
 */
object ConversationConstraints {
    const val SUBCOLLECTION_CONVERSATIONS = "conversations"
    const val MAX_TITLE_LENGTH = 160
    const val MAX_USER_PROMPT_LENGTH = 4000
    const val MAX_ASSISTANT_RESPONSE_LENGTH = 8000
    const val MAX_MODE_TAG_LENGTH = 80
    const val DEFAULT_QUERY_LIMIT = 100L
}

/**
 * Cross-device conversation history retention preference stored on /users/{userId}.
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
        fun fromFirestoreValue(raw: String?): HistoryRetentionPolicy =
            entries.firstOrNull { it.name == raw } ?: DAYS_30
    }
}

enum class ConversationSourceChannel(val label: String) {
    TEXT("Text"),
    VOICE("Voice");

    companion object {
        fun fromFirestoreValue(raw: String?): ConversationSourceChannel =
            entries.firstOrNull { it.name == raw } ?: TEXT
    }
}

/**
 * Cloud Firestore conversation history record stored at /users/{userId}/conversations/{conversationId}.
 *
 * Kept strictly separate from /users/{userId}/memories/{memoryId}.
 */
@Keep
@IgnoreExtraProperties
data class ConversationRecord(
    @DocumentId val id: String = "",
    val uid: String = "",
    val title: String = "",
    val userPrompt: String = "",
    val assistantResponse: String = "",
    val language: String = AssistantLanguage.ENGLISH.name,
    val safetyClassification: String = ActionSafetyLevel.LOW_RISK.name,
    val modeTag: String = "Gemini 3.8",
    val sourceChannel: String = ConversationSourceChannel.TEXT.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val resolvedLanguage: AssistantLanguage
        get() = parseAssistantLanguage(language)

    val resolvedSafetyLevel: ActionSafetyLevel
        get() = ActionSafetyLevel.entries.firstOrNull { it.name == safetyClassification }
            ?: ActionSafetyLevel.LOW_RISK

    val resolvedChannel: ConversationSourceChannel
        get() = ConversationSourceChannel.fromFirestoreValue(sourceChannel)

    fun formattedTimestampLabel(): String {
        val date = createdAt?.toDate() ?: return "Synced"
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
