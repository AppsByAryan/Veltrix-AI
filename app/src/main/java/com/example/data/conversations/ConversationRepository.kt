package com.example.data.conversations

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseOperationType
import com.example.core.supabase.handleSupabaseError
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.ConversationConstraints
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Contract for UID-isolated conversation history storage, separate from AI memory.
 */
interface ConversationRepository {
    fun observeConversations(
        userId: String,
        limit: Long = ConversationConstraints.DEFAULT_QUERY_LIMIT.toLong()
    ): Flow<List<ConversationRecord>>

    suspend fun saveConversation(
        userId: String,
        title: String,
        userPrompt: String,
        assistantResponse: String,
        language: AssistantLanguage,
        safetyClassification: ActionSafetyLevel,
        modeTag: String,
        sourceChannel: ConversationSourceChannel
    ): Result<ConversationRecord>

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit>

    suspend fun clearAllConversations(userId: String): Result<Int>

    suspend fun pruneOlderThanDays(
        userId: String,
        retentionDays: Int,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): Result<Int>
}

/**
 * UID-isolated Supabase PostgreSQL repository for `public.conversations` (RLS `auth.uid() = user_id`).
 * Strictly separated from persistent AI memories (`public.ai_memories`).
 */
class SupabaseConversationRepository(
    private val httpClient: SupabaseHttpClient
) : ConversationRepository {

    private val cacheMutex = Mutex()
    private val conversationsCache = MutableStateFlow<Pair<String, List<ConversationRecord>>?>(null)

    fun clearCache() {
        conversationsCache.value = null
    }

    override fun observeConversations(
        userId: String,
        limit: Long
    ): Flow<List<ConversationRecord>> = flow {
        val fetched = fetchConversationsRemote(userId, limit.toInt().coerceAtLeast(1))
        publishToCache(userId, fetched)
        emitAll(
            conversationsCache.map { entry ->
                if (entry?.first == userId) entry.second else emptyList()
            }
        )
    }

    override suspend fun saveConversation(
        userId: String,
        title: String,
        userPrompt: String,
        assistantResponse: String,
        language: AssistantLanguage,
        safetyClassification: ActionSafetyLevel,
        modeTag: String,
        sourceChannel: ConversationSourceChannel
    ): Result<ConversationRecord> = runCatching {
        val safeTitle = title.trim().ifBlank { "Conversation" }.take(ConversationConstraints.MAX_TITLE_LENGTH)
        val safePrompt = userPrompt.trim().ifBlank { "(Voice turn)" }.take(ConversationConstraints.MAX_USER_PROMPT_LENGTH)
        val safeReply = assistantResponse.trim().ifBlank { "Done." }.take(ConversationConstraints.MAX_ASSISTANT_RESPONSE_LENGTH)
        val safeModeTag = modeTag.trim().ifBlank { "Gemini 2.5" }.take(ConversationConstraints.MAX_MODE_TAG_LENGTH)

        val payload = JSONObject()
            .put("user_id", userId)
            .put("title", safeTitle)
            .put("user_prompt", safePrompt)
            .put("assistant_response", safeReply)
            .put("language", language.name)
            .put("safety_classification", safetyClassification.name)
            .put("mode_tag", safeModeTag)
            .put("source_channel", sourceChannel.name)

        val createdJson = try {
            httpClient.postgrestInsertOrUpsert(
                table = ConversationConstraints.TABLE_CONVERSATIONS,
                payload = payload,
                upsert = false
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.CREATE,
                resourcePath = "conversations/$userId",
                uid = userId
            )
        }

        val record = parseConversationRecord(createdJson)
        updateCacheList(userId) { current ->
            listOf(record) + current.filterNot { it.id == record.id }
        }
        VeltrixDiagnostics.logDatabase(event = "conversation_saved", uid = userId)
        record
    }

    override suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> =
        runCatching {
            try {
                httpClient.postgrestDelete(
                    table = ConversationConstraints.TABLE_CONVERSATIONS,
                    queryParams = listOf(
                        "id" to "eq.$conversationId",
                        "user_id" to "eq.$userId"
                    )
                )
            } catch (e: Exception) {
                handleSupabaseError(
                    error = e,
                    operation = SupabaseOperationType.DELETE,
                    resourcePath = "conversations/$conversationId",
                    uid = userId
                )
            }
            updateCacheList(userId) { current -> current.filterNot { it.id == conversationId } }
            VeltrixDiagnostics.logDatabase(event = "conversation_deleted", uid = userId)
        }

    override suspend fun clearAllConversations(userId: String): Result<Int> = runCatching {
        val deleted = try {
            httpClient.postgrestDelete(
                table = ConversationConstraints.TABLE_CONVERSATIONS,
                queryParams = listOf("user_id" to "eq.$userId")
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.DELETE,
                resourcePath = "conversations/$userId/*",
                uid = userId
            )
        }
        publishToCache(userId, emptyList())
        VeltrixDiagnostics.logDatabase(
            event = "conversations_cleared",
            uid = userId,
            details = "count=$deleted"
        )
        deleted
    }

    override suspend fun pruneOlderThanDays(
        userId: String,
        retentionDays: Int,
        nowEpochMillis: Long
    ): Result<Int> = runCatching {
        if (retentionDays <= 0) return@runCatching 0
        val cutoffMillis = nowEpochMillis - retentionDays.toLong() * 24L * 60L * 60L * 1000L
        val cutoffIso = SupabaseHttpClient.epochMillisToIsoUtc(cutoffMillis)

        val prunedCount = try {
            httpClient.postgrestDelete(
                table = ConversationConstraints.TABLE_CONVERSATIONS,
                queryParams = listOf(
                    "user_id" to "eq.$userId",
                    "created_at" to "lt.$cutoffIso"
                )
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.DELETE,
                resourcePath = "conversations/$userId/prune",
                uid = userId
            )
        }

        if (prunedCount > 0) {
            updateCacheList(userId) { current ->
                current.filter { (it.createdAt ?: nowEpochMillis) >= cutoffMillis }
            }
        }
        prunedCount
    }

    private suspend fun fetchConversationsRemote(userId: String, limit: Int): List<ConversationRecord> {
        val rows: JSONArray = try {
            httpClient.postgrestGetArray(
                table = ConversationConstraints.TABLE_CONVERSATIONS,
                queryParams = listOf(
                    "select" to "*",
                    "user_id" to "eq.$userId",
                    "order" to "created_at.desc",
                    "limit" to limit.toString()
                )
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.LIST,
                resourcePath = "conversations/$userId",
                uid = userId
            )
        }
        val list = mutableListOf<ConversationRecord>()
        for (i in 0 until rows.length()) {
            list += parseConversationRecord(rows.getJSONObject(i))
        }
        return list
    }

    private suspend fun publishToCache(userId: String, items: List<ConversationRecord>) {
        cacheMutex.withLock {
            conversationsCache.value = userId to items
        }
    }

    private suspend fun updateCacheList(
        userId: String,
        transform: (List<ConversationRecord>) -> List<ConversationRecord>
    ) {
        cacheMutex.withLock {
            val current = conversationsCache.value?.takeIf { it.first == userId }?.second ?: emptyList()
            conversationsCache.value = userId to transform(current)
        }
    }

    companion object {
        internal fun parseConversationRecord(json: JSONObject): ConversationRecord {
            return ConversationRecord(
                id = json.optString("id"),
                uid = json.optString("user_id"),
                title = json.optString("title", "Conversation"),
                userPrompt = json.optString("user_prompt"),
                assistantResponse = json.optString("assistant_response"),
                language = json.optString("language", AssistantLanguage.ENGLISH.name),
                safetyClassification = json.optString("safety_classification", ActionSafetyLevel.LOW_RISK.name),
                modeTag = json.optString("mode_tag", "Gemini 2.5"),
                sourceChannel = json.optString("source_channel", ConversationSourceChannel.TEXT.name),
                createdAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("created_at")),
                updatedAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("updated_at"))
            )
        }
    }
}
