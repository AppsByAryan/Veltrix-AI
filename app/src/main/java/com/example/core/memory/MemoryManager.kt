package com.example.core.memory

import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemoryInitializationReport
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySaveOutcome
import com.example.domain.model.MemorySource
import com.example.domain.model.UserProfile
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/**
 * Coordinates automatic AI memory initialisation on Google Sign-In, sensitive-data filtering,
 * duplicate prevention, selective extraction, and Firestore-confirmed persistence.
 *
 * Strictly guarantees:
 * 1. New signed-in users automatically get an active memory profile without duplicates.
 * 2. Returning users keep all existing memories and their chosen Memory On/Off setting.
 * 3. Passwords, tokens, financial numbers, and government IDs are never stored.
 * 4. Memory saves are never reported as successful until Cloud Firestore confirms the write.
 */
class MemoryManager(
    private val userRepository: UserRepository,
    private val memoryRepository: MemoryRepository
) {

    fun observeUserMemories(userId: String): Flow<List<MemoryItem>> =
        memoryRepository.observeMemories(userId)

    /**
     * Idempotently initialises the signed-in user's personal AI memory profile in Cloud Firestore.
     *
     * - If the user has not yet been initialised (`!profile.memoryInitialized`):
     *   activates memory (`memoryEnabled = true`), seeds a single deterministic baseline
     *   language & style preference record if no memories exist yet, and marks
     *   `memoryInitialized = true` on `/users/{uid}` only after Firestore confirms.
     * - If the user is a returning user (`profile.memoryInitialized == true`):
     *   preserves all existing memories and strictly honours their existing `memoryEnabled` state.
     */
    suspend fun initializeMemoryProfileForUser(
        user: AuthenticatedUser,
        profile: UserProfile
    ): Result<MemoryInitializationReport> {
        val existingMemoriesResult = memoryRepository.getMemoriesOnce(user.uid)
        val existingMemories = existingMemoriesResult.getOrElse { error ->
            return Result.failure(error)
        }

        if (profile.memoryInitialized) {
            return Result.success(
                MemoryInitializationReport(
                    userId = user.uid,
                    newlyInitialized = false,
                    memoryEnabled = profile.memoryEnabled,
                    baselineSeeded = false,
                    existingMemoryCount = existingMemories.size
                )
            )
        }

        var baselineSeeded = false
        val hasBaselineDoc = existingMemories.any {
            it.id == MemoryConstraints.BASELINE_LANGUAGE_STYLE_DOC_ID ||
                it.normalizedKey == BASELINE_LANGUAGE_STYLE_KEY
        }

        if (existingMemories.isEmpty() && !hasBaselineDoc) {
            val baselineContent =
                "Prefers ${profile.resolvedLanguage.label} with a ${profile.resolvedResponseStyle.label.lowercase(Locale.ROOT)} response style."
            val createResult = memoryRepository.createMemory(
                userId = user.uid,
                category = MemoryCategory.LANGUAGE_STYLE,
                content = baselineContent,
                normalizedKey = BASELINE_LANGUAGE_STYLE_KEY,
                source = MemorySource.PROFILE_INIT,
                confidence = 0.95,
                pinned = false,
                deterministicDocId = MemoryConstraints.BASELINE_LANGUAGE_STYLE_DOC_ID
            )
            if (createResult.isFailure) {
                return Result.failure(createResult.exceptionOrNull()!!)
            }
            baselineSeeded = true
        }

        // Only mark memoryInitialized = true after Firestore confirms baseline creation.
        val activateResult = userRepository.updateMemorySettings(
            userId = user.uid,
            memoryEnabled = true,
            memoryInitialized = true
        )
        if (activateResult.isFailure) {
            return Result.failure(activateResult.exceptionOrNull()!!)
        }

        val finalCount = if (baselineSeeded) existingMemories.size + 1 else existingMemories.size
        return Result.success(
            MemoryInitializationReport(
                userId = user.uid,
                newlyInitialized = true,
                memoryEnabled = true,
                baselineSeeded = baselineSeeded,
                existingMemoryCount = finalCount
            )
        )
    }

    /**
     * Toggles Memory On/Off on `/users/{uid}` without ever deleting saved memories.
     */
    suspend fun setMemoryEnabled(userId: String, enabled: Boolean): Result<Unit> {
        return userRepository.updateMemorySettings(
            userId = userId,
            memoryEnabled = enabled
        )
    }

    /**
     * Saves or deduplicates a single candidate memory item after enforcing Memory On/Off,
     * safety filtering, and Firestore confirmation.
     */
    suspend fun saveUsefulMemory(
        userId: String,
        candidate: MemoryCandidate,
        memoryEnabled: Boolean,
        existingMemories: List<MemoryItem>? = null
    ): Result<MemorySaveOutcome> {
        if (!memoryEnabled) {
            return Result.success(MemorySaveOutcome.SkippedDisabled)
        }

        val trimmed = candidate.content.trim()
        when (val safety = MemorySafetyFilter.inspect(trimmed)) {
            is MemorySafetyResult.Blocked -> {
                return Result.success(MemorySaveOutcome.RejectedSensitive(safety.reason))
            }
            MemorySafetyResult.Allowed -> Unit
        }

        val normalizedKey = MemorySafetyFilter.buildNormalizedKey(candidate.category, trimmed)
        val currentList = existingMemories ?: memoryRepository.getMemoriesOnce(userId).getOrElse { error ->
            return Result.failure(error)
        }

        val duplicate = currentList.firstOrNull { existing ->
            existing.normalizedKey == normalizedKey ||
                (existing.resolvedCategory == candidate.category &&
                    existing.content.trim().equals(trimmed, ignoreCase = true))
        }

        return if (duplicate != null && duplicate.id.isNotBlank()) {
            memoryRepository.updateMemory(
                userId = userId,
                memoryId = duplicate.id,
                category = candidate.category,
                content = trimmed,
                normalizedKey = normalizedKey,
                confidence = maxOf(duplicate.confidence, candidate.confidence),
                pinned = duplicate.pinned || candidate.pinned
            ).map {
                MemorySaveOutcome.UpdatedExisting(
                    duplicate.copy(
                        category = candidate.category.name,
                        content = trimmed,
                        normalizedKey = normalizedKey,
                        confidence = maxOf(duplicate.confidence, candidate.confidence),
                        pinned = duplicate.pinned || candidate.pinned
                    )
                )
            }
        } else {
            memoryRepository.createMemory(
                userId = userId,
                category = candidate.category,
                content = trimmed,
                normalizedKey = normalizedKey,
                source = candidate.source,
                confidence = candidate.confidence,
                pinned = candidate.pinned,
                deterministicDocId = candidate.deterministicDocId
            ).map { confirmedItem ->
                MemorySaveOutcome.Saved(confirmedItem)
            }
        }
    }

    /**
     * Selectively extracts high-signal personalisation candidates from user messages.
     * Deliberately ignores ordinary questions/commands so VELTRIX never saves every message.
     */
    fun extractUsefulCandidates(userMessage: String): List<MemoryCandidate> {
        val cleaned = userMessage.trim()
        if (cleaned.length < 8) return emptyList()

        // Never propose candidates from messages containing sensitive credential patterns
        if (MemorySafetyFilter.inspect(cleaned) is MemorySafetyResult.Blocked) {
            return emptyList()
        }

        val candidates = mutableListOf<MemoryCandidate>()

        val specificRules: List<Pair<Regex, MemoryCategory>> = listOf(
            Regex("(?i)\\bmy\\s+(?:study\\s+|learning\\s+|educational\\s+|exam\\s+)?goal\\s+is\\s+(?:to\\s+)?(.{4,240})") to MemoryCategory.EDUCATIONAL_GOAL,
            Regex("(?i)\\bi(?:'m|\\s+am)\\s+(?:preparing\\s+for|studying\\s+for|learning)\\s+(.{3,240})") to MemoryCategory.LEARNING,
            Regex("(?i)\\bi(?:'m|\\s+am)\\s+(?:working\\s+on|building|developing)\\s+(.{3,240})") to MemoryCategory.PROJECT,
            Regex("(?i)\\bi\\s+prefer\\s+(.{4,240})") to MemoryCategory.PREFERENCE,
            Regex("(?i)\\b(?:speak|respond|reply|talk)\\s+(?:to\\s+me\\s+)?in\\s+(english|hindi|hinglish)(?:\\b|[.,!])") to MemoryCategory.LANGUAGE_STYLE,
            Regex("(?i)\\bmy\\s+(?:hobbies|interests|favorite\\s+topics?)\\s+(?:are|is|include)\\s+(.{3,240})") to MemoryCategory.INTEREST
        )

        val rulesToEvaluate = specificRules
        for ((regex, category) in rulesToEvaluate) {
            val match = regex.find(cleaned) ?: continue
            val extractedRaw = match.groupValues.getOrNull(1)?.trim()?.trimEnd('.', '!', '?') ?: continue
            if (extractedRaw.length < 3) continue

            val formatted = when (category) {
                MemoryCategory.EDUCATIONAL_GOAL -> "Goal: $extractedRaw"
                MemoryCategory.LEARNING -> "Learning: $extractedRaw"
                MemoryCategory.PROJECT -> "Ongoing project: $extractedRaw"
                MemoryCategory.PREFERENCE -> "Prefers $extractedRaw"
                MemoryCategory.LANGUAGE_STYLE -> "Prefers responses in ${extractedRaw.replaceFirstChar { it.uppercase() }}"
                MemoryCategory.INTEREST -> "Interested in $extractedRaw"
                MemoryCategory.PERSONAL_FACT -> extractedRaw.replaceFirstChar { it.uppercase() }
            }.take(MemoryConstraints.MAX_CONTENT_LENGTH)

            if (MemorySafetyFilter.inspect(formatted) is MemorySafetyResult.Allowed) {
                candidates += MemoryCandidate(
                    category = category,
                    content = formatted,
                    source = MemorySource.CONVERSATION,
                    confidence = 0.85
                )
            }
        }

        // Fall back to explicit general fact only if no specific category already captured the statement
        if (candidates.isEmpty()) {
            val explicitFactRegex = Regex("(?i)^(?:please\\s+)?remember(?:\\s+that)?\\s+(.{4,300})")
            val match = explicitFactRegex.find(cleaned)
            val extractedRaw = match?.groupValues?.getOrNull(1)?.trim()?.trimEnd('.', '!', '?')
            if (!extractedRaw.isNullOrBlank() && extractedRaw.length >= 3) {
                val formatted = extractedRaw.replaceFirstChar { it.uppercase() }
                    .take(MemoryConstraints.MAX_CONTENT_LENGTH)
                if (MemorySafetyFilter.inspect(formatted) is MemorySafetyResult.Allowed) {
                    candidates += MemoryCandidate(
                        category = MemoryCategory.PERSONAL_FACT,
                        content = formatted,
                        source = MemorySource.USER_EXPLICIT,
                        confidence = 0.9
                    )
                }
            }
        }

        return candidates.distinctBy { MemorySafetyFilter.buildNormalizedKey(it.category, it.content) }
    }

    /**
     * Validates and updates an existing saved memory in Cloud Firestore.
     * Enforces length bounds and sensitive-data filtering even during manual edits.
     */
    suspend fun editSavedMemory(
        userId: String,
        existing: MemoryItem,
        newCategory: MemoryCategory,
        newContent: String,
        pinned: Boolean
    ): Result<MemorySaveOutcome> {
        val trimmed = newContent.trim()
        if (trimmed.length !in MemoryConstraints.MIN_CONTENT_LENGTH..MemoryConstraints.MAX_CONTENT_LENGTH) {
            return Result.success(
                MemorySaveOutcome.RejectedInvalid(
                    "Memory must be between ${MemoryConstraints.MIN_CONTENT_LENGTH} and ${MemoryConstraints.MAX_CONTENT_LENGTH} characters."
                )
            )
        }

        when (val safety = MemorySafetyFilter.inspect(trimmed)) {
            is MemorySafetyResult.Blocked -> {
                return Result.success(MemorySaveOutcome.RejectedSensitive(safety.reason))
            }
            MemorySafetyResult.Allowed -> Unit
        }

        val normalizedKey = MemorySafetyFilter.buildNormalizedKey(newCategory, trimmed)
        return memoryRepository.updateMemory(
            userId = userId,
            memoryId = existing.id,
            category = newCategory,
            content = trimmed,
            normalizedKey = normalizedKey,
            confidence = existing.confidence,
            pinned = pinned
        ).map {
            MemorySaveOutcome.UpdatedExisting(
                existing.copy(
                    category = newCategory.name,
                    content = trimmed,
                    normalizedKey = normalizedKey,
                    pinned = pinned
                )
            )
        }
    }

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> =
        memoryRepository.deleteMemory(userId, memoryId)

    suspend fun clearAllMemories(userId: String): Result<Int> =
        memoryRepository.clearAllMemories(userId)

    companion object {
        const val BASELINE_LANGUAGE_STYLE_KEY = "language_style:profile_baseline"
    }
}
