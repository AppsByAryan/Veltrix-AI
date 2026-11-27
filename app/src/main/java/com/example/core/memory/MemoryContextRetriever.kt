package com.example.core.memory

import com.example.data.memory.MemoryRepository
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

enum class MemoryRetrievalStatus {
    LOADED,
    DISABLED,
    EMPTY,
    DEGRADED_FAILURE
}

/**
 * Concise, bounded subset of saved memories prepared for injection into a Gemini prompt
 * or voice conversation session.
 */
data class RetrievedMemoryContext(
    val selectedMemories: List<MemoryItem>,
    val promptBlock: String,
    val status: MemoryRetrievalStatus,
    val failureReason: String? = null
)

/**
 * Retrieves and ranks ONLY the most relevant saved memories for the upcoming conversation turn.
 *
 * Guarantees:
 * 1. If Memory is disabled (`memoryEnabled == false`), performs ZERO Firestore reads.
 * 2. Never dumps the full memory collection into Gemini (caps at maxItems and maxChars).
 * 3. Handles Firestore/network failures gracefully (`DEGRADED_FAILURE`) without ever
 *    crashing or blocking voice/text conversations.
 */
class MemoryContextRetriever(
    private val memoryRepository: MemoryRepository
) {

    suspend fun retrieveRelevantContext(
        userId: String,
        query: String?,
        memoryEnabled: Boolean,
        cachedMemories: List<MemoryItem>? = null,
        maxItems: Int = DEFAULT_MAX_CONTEXT_ITEMS,
        maxChars: Int = DEFAULT_MAX_CONTEXT_CHARS
    ): RetrievedMemoryContext {
        if (!memoryEnabled) {
            return RetrievedMemoryContext(
                selectedMemories = emptyList(),
                promptBlock = "",
                status = MemoryRetrievalStatus.DISABLED
            )
        }

        val allMemories: List<MemoryItem> = if (cachedMemories != null) {
            cachedMemories
        } else {
            try {
                val result = withTimeout(RETRIEVAL_TIMEOUT_MS) {
                    memoryRepository.getMemoriesOnce(userId)
                }
                result.getOrElse { error ->
                    return RetrievedMemoryContext(
                        selectedMemories = emptyList(),
                        promptBlock = "",
                        status = MemoryRetrievalStatus.DEGRADED_FAILURE,
                        failureReason = error.localizedMessage ?: "Cloud memory temporarily unavailable."
                    )
                }
            } catch (e: TimeoutCancellationException) {
                return RetrievedMemoryContext(
                    selectedMemories = emptyList(),
                    promptBlock = "",
                    status = MemoryRetrievalStatus.DEGRADED_FAILURE,
                    failureReason = "Memory retrieval timed out; continuing without saved context."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return RetrievedMemoryContext(
                    selectedMemories = emptyList(),
                    promptBlock = "",
                    status = MemoryRetrievalStatus.DEGRADED_FAILURE,
                    failureReason = e.localizedMessage ?: "Cloud memory temporarily unavailable."
                )
            }
        }

        if (allMemories.isEmpty()) {
            return RetrievedMemoryContext(
                selectedMemories = emptyList(),
                promptBlock = "",
                status = MemoryRetrievalStatus.EMPTY
            )
        }

        val queryTokens = tokenizeQuery(query)
        val ranked = allMemories
            .map { item -> item to scoreRelevance(item, queryTokens) }
            .sortedWith(
                compareByDescending<Pair<MemoryItem, Double>> { it.second }
                    .thenByDescending { it.first.updatedAt?.seconds ?: 0L }
            )
            .map { it.first }

        val selected = mutableListOf<MemoryItem>()
        val builder = StringBuilder()
        builder.appendLine("Relevant saved user memory (use concisely to personalise responses):")

        for (item in ranked) {
            if (selected.size >= maxItems) break
            val safeContent = item.content.trim()
            if (safeContent.isEmpty()) continue
            val bullet = "- [${item.resolvedCategory.label}] $safeContent\n"
            if (builder.length + bullet.length > maxChars && selected.isNotEmpty()) {
                break
            }
            builder.append(bullet)
            selected += item
        }

        if (selected.isEmpty()) {
            return RetrievedMemoryContext(
                selectedMemories = emptyList(),
                promptBlock = "",
                status = MemoryRetrievalStatus.EMPTY
            )
        }

        return RetrievedMemoryContext(
            selectedMemories = selected,
            promptBlock = builder.toString().trim(),
            status = MemoryRetrievalStatus.LOADED
        )
    }

    /**
     * Best-effort non-blocking update of `lastReferencedAt` timestamps for used memories.
     */
    suspend fun markReferencedSafely(userId: String, memoryIds: List<String>) {
        if (memoryIds.isEmpty()) return
        runCatching {
            withTimeout(3_000L) {
                memoryRepository.touchLastReferenced(userId, memoryIds)
            }
        }
    }

    private fun scoreRelevance(item: MemoryItem, queryTokens: Set<String>): Double {
        var score = item.confidence.coerceIn(0.0, 1.0)
        if (item.pinned) score += 4.0
        if (item.resolvedCategory == MemoryCategory.LANGUAGE_STYLE) score += 3.0
        if (item.resolvedCategory == MemoryCategory.PREFERENCE) score += 1.5
        if (item.resolvedSource == MemorySource.USER_EXPLICIT) score += 1.0

        if (queryTokens.isNotEmpty()) {
            val haystack = "${item.content} ${item.resolvedCategory.label} ${item.normalizedKey}"
                .lowercase(Locale.ROOT)
            var matchedTokens = 0
            for (token in queryTokens) {
                if (token in haystack) {
                    matchedTokens++
                }
            }
            score += matchedTokens * 2.75
        }

        return score
    }

    private fun tokenizeQuery(query: String?): Set<String> {
        if (query.isNullOrBlank()) return emptySet()
        return query
            .lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }

    companion object {
        const val DEFAULT_MAX_CONTEXT_ITEMS = 6
        const val DEFAULT_MAX_CONTEXT_CHARS = 900
        private const val RETRIEVAL_TIMEOUT_MS = 4_000L

        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "have", "what",
            "when", "where", "which", "about", "please", "could", "would", "should",
            "can", "you", "your", "are", "was", "were", "will", "just", "into", "help"
        )
    }
}
