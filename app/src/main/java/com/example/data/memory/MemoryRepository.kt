package com.example.data.memory

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseOperationType
import com.example.core.supabase.handleSupabaseError
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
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
 * Contract for UID-isolated persistent AI memory storage.
 */
interface MemoryRepository {
    fun observeMemories(userId: String): Flow<List<MemoryItem>>

    suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>>

    suspend fun createMemory(
        userId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        source: MemorySource,
        confidence: Double,
        pinned: Boolean = false,
        deterministicDocId: String? = null
    ): Result<MemoryItem>

    suspend fun updateMemory(
        userId: String,
        memoryId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        confidence: Double? = null,
        pinned: Boolean? = null
    ): Result<Unit>

    suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit>

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit>

    suspend fun clearAllMemories(userId: String): Result<Int>
}

/**
 * UID-isolated Supabase PostgreSQL repository for `public.ai_memories` (RLS `auth.uid() = user_id`).
 * Strictly separated from conversation history (`public.conversations`).
 */
class SupabaseMemoryRepository(
    private val httpClient: SupabaseHttpClient
) : MemoryRepository {

    private val cacheMutex = Mutex()
    private val memoriesCache = MutableStateFlow<Pair<String, List<MemoryItem>>?>(null)

    fun clearCache() {
        memoriesCache.value = null
    }

    override fun observeMemories(userId: String): Flow<List<MemoryItem>> = flow {
        val fetched = fetchMemoriesRemote(userId, MemoryConstraints.DEFAULT_LIST_LIMIT)
        publishToCache(userId, fetched)
        emitAll(
            memoriesCache.map { entry ->
                if (entry?.first == userId) entry.second else emptyList()
            }
        )
    }

    override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> = runCatching {
        val fetched = fetchMemoriesRemote(userId, MemoryConstraints.DEFAULT_LIST_LIMIT)
        publishToCache(userId, fetched)
        fetched
    }

    override suspend fun createMemory(
        userId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        source: MemorySource,
        confidence: Double,
        pinned: Boolean,
        deterministicDocId: String?
    ): Result<MemoryItem> = runCatching {
        val trimmedContent = content.trim()
        val trimmedKey = normalizedKey.trim().take(MemoryConstraints.MAX_NORMALIZED_KEY_LENGTH)
        require(trimmedContent.length in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
            "Memory content must be between ${MemoryConstraints.MIN_CONTENT_LENGTH} and ${MemoryConstraints.MAX_CONTENT_LENGTH} characters."
        }
        require(trimmedKey.isNotEmpty()) { "Memory normalizedKey cannot be blank." }

        val payload = JSONObject()
            .put("user_id", userId)
            .put("category", category.name)
            .put("content", trimmedContent)
            .put("normalized_key", trimmedKey)
            .put("source", source.name)
            .put("confidence", confidence.coerceIn(0.0, 1.0))
            .put("pinned", pinned)
        if (!deterministicDocId.isNullOrBlank()) {
            payload.put("client_key", deterministicDocId.take(80))
        }

        val createdJson = try {
            httpClient.postgrestInsertOrUpsert(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                payload = payload,
                upsert = !deterministicDocId.isNullOrBlank(),
                onConflict = if (!deterministicDocId.isNullOrBlank()) "user_id,client_key" else null
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.CREATE,
                resourcePath = "ai_memories/$userId",
                uid = userId
            )
        }

        val created = parseMemoryItem(createdJson)
        updateCacheList(userId) { current ->
            sortMemories(listOf(created) + current.filterNot { it.id == created.id })
        }
        VeltrixDiagnostics.logDatabase(event = "memory_created", uid = userId)
        created
    }

    override suspend fun updateMemory(
        userId: String,
        memoryId: String,
        category: MemoryCategory,
        content: String,
        normalizedKey: String,
        confidence: Double?,
        pinned: Boolean?
    ): Result<Unit> = runCatching {
        val trimmedContent = content.trim()
        val trimmedKey = normalizedKey.trim().take(MemoryConstraints.MAX_NORMALIZED_KEY_LENGTH)
        require(trimmedContent.length in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
            "Memory content must be between ${MemoryConstraints.MIN_CONTENT_LENGTH} and ${MemoryConstraints.MAX_CONTENT_LENGTH} characters."
        }

        val payload = JSONObject()
            .put("category", category.name)
            .put("content", trimmedContent)
            .put("normalized_key", trimmedKey)
        if (confidence != null) {
            payload.put("confidence", confidence.coerceIn(0.0, 1.0))
        }
        if (pinned != null) {
            payload.put("pinned", pinned)
        }

        val updatedArr = try {
            httpClient.postgrestPatch(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                queryParams = listOf(
                    "id" to "eq.$memoryId",
                    "user_id" to "eq.$userId"
                ),
                payload = payload
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.UPDATE,
                resourcePath = "ai_memories/$memoryId",
                uid = userId
            )
        }

        val updatedItem = if (updatedArr.length() > 0) parseMemoryItem(updatedArr.getJSONObject(0)) else null
        updateCacheList(userId) { current ->
            sortMemories(
                current.map { existing ->
                    if (existing.id == memoryId) {
                        updatedItem ?: existing.copy(
                            category = category.name,
                            content = trimmedContent,
                            normalizedKey = trimmedKey,
                            confidence = confidence?.coerceIn(0.0, 1.0) ?: existing.confidence,
                            pinned = pinned ?: existing.pinned,
                            updatedAt = System.currentTimeMillis()
                        )
                    } else existing
                }
            )
        }
    }

    override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
        runCatching {
            if (memoryIds.isEmpty()) return@runCatching
            val nowIso = SupabaseHttpClient.nowIsoUtc()
            val filterList = memoryIds.distinct().take(12).joinToString(",")
            httpClient.postgrestPatch(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                queryParams = listOf(
                    "user_id" to "eq.$userId",
                    "id" to "in.($filterList)"
                ),
                payload = JSONObject().put("last_referenced_at", nowIso)
            )
        }

    override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> = runCatching {
        try {
            httpClient.postgrestDelete(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                queryParams = listOf(
                    "id" to "eq.$memoryId",
                    "user_id" to "eq.$userId"
                )
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.DELETE,
                resourcePath = "ai_memories/$memoryId",
                uid = userId
            )
        }
        updateCacheList(userId) { current -> current.filterNot { it.id == memoryId } }
        VeltrixDiagnostics.logDatabase(event = "memory_deleted", uid = userId)
    }

    override suspend fun clearAllMemories(userId: String): Result<Int> = runCatching {
        val deletedCount = try {
            httpClient.postgrestDelete(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                queryParams = listOf("user_id" to "eq.$userId")
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.DELETE,
                resourcePath = "ai_memories/$userId/*",
                uid = userId
            )
        }
        publishToCache(userId, emptyList())
        VeltrixDiagnostics.logDatabase(
            event = "memories_cleared",
            uid = userId,
            details = "count=$deletedCount"
        )
        deletedCount
    }

    private suspend fun fetchMemoriesRemote(userId: String, limit: Int): List<MemoryItem> {
        val rows: JSONArray = try {
            httpClient.postgrestGetArray(
                table = MemoryConstraints.TABLE_AI_MEMORIES,
                queryParams = listOf(
                    "select" to "*",
                    "user_id" to "eq.$userId",
                    "order" to "pinned.desc,updated_at.desc",
                    "limit" to limit.toString()
                )
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.LIST,
                resourcePath = "ai_memories/$userId",
                uid = userId
            )
        }
        val items = mutableListOf<MemoryItem>()
        for (i in 0 until rows.length()) {
            items += parseMemoryItem(rows.getJSONObject(i))
        }
        return sortMemories(items)
    }

    private suspend fun publishToCache(userId: String, items: List<MemoryItem>) {
        cacheMutex.withLock {
            memoriesCache.value = userId to items
        }
    }

    private suspend fun updateCacheList(userId: String, transform: (List<MemoryItem>) -> List<MemoryItem>) {
        cacheMutex.withLock {
            val current = memoriesCache.value?.takeIf { it.first == userId }?.second ?: emptyList()
            memoriesCache.value = userId to transform(current)
        }
    }

    private fun sortMemories(items: List<MemoryItem>): List<MemoryItem> =
        items.sortedWith(
            compareByDescending<MemoryItem> { it.pinned }
                .thenByDescending { it.updatedAt ?: it.createdAt ?: 0L }
        )

    companion object {
        internal fun parseMemoryItem(json: JSONObject): MemoryItem {
            return MemoryItem(
                id = json.optString("id"),
                uid = json.optString("user_id"),
                category = json.optString("category", MemoryCategory.PREFERENCE.name),
                content = json.optString("content"),
                normalizedKey = json.optString("normalized_key"),
                source = json.optString("source", MemorySource.CONVERSATION.name),
                confidence = json.optDouble("confidence", 1.0),
                pinned = json.optBoolean("pinned", false),
                createdAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("created_at")),
                updatedAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("updated_at")),
                lastReferencedAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("last_referenced_at"))
            )
        }
    }
}
