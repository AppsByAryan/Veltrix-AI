package com.example

import com.example.core.ai.AiChatTurn
import com.example.core.ai.VeltrixAiClient
import com.example.core.memory.MemoryContextRetriever
import com.example.core.memory.MemoryManager
import com.example.core.memory.MemoryRetrievalStatus
import com.example.core.voice.VoiceSessionController
import com.example.data.conversations.ConversationRepository
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.assistant.VeltrixAiConversationViewModel
import com.example.ui.conversations.ConversationHistoryViewModel
import com.example.ui.memory.MemoryViewModel
import com.example.ui.profile.UserProfileViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Stage 7 — End-to-End Cross-Stage Verification Suite.
 *
 * Exercises Stages 1–6 together across shared UID-partitioned in-memory Supabase fakes:
 * - Automatic profile creation & automatic AI memory activation on first Email OTP sign-in
 * - Gemini streaming with concise memory context injection & Supabase-confirmed memory writes
 * - Cross-device conversation history sync & strict independence from persistent AI memory
 * - Multi-account UID isolation & returning-user preservation without duplicates
 * - Memory pause/resume semantics & permanent account deletion cascade
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VeltrixEndToEndStage7Test {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var store: MultiUserInMemorySupabase
    private lateinit var aiClient: E2EFakeAiClient
    private lateinit var voiceController: E2EFakeVoiceController

    private val userAlice = AuthenticatedUser(
        uid = "uid-alice-e2e",
        displayName = "Alice Rao",
        email = "alice@veltrix.test",
        photoUrl = null
    )

    private val userBob = AuthenticatedUser(
        uid = "uid-bob-e2e",
        displayName = "Bob Nair",
        email = "bob@veltrix.test",
        photoUrl = null
    )

    private val defaultSettings = VeltrixUserSettings(
        language = AssistantLanguage.ENGLISH,
        educationModeEnabled = true,
        schoolModeRestricted = false
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        store = MultiUserInMemorySupabase()
        aiClient = E2EFakeAiClient()
        voiceController = E2EFakeVoiceController()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `full new-user lifecycle initializes profile and memory, personalizes Gemini, syncs history, and isolates clears`() = runTest {
        // 1. Stage 2 + Stage 3: Sign in Alice -> auto-create profile -> auto-activate memory with baseline
        val profileVm = UserProfileViewModel(
            userRepository = store,
            authenticatedUser = userAlice,
            initialLanguage = AssistantLanguage.HINGLISH,
            initialEducationMode = true,
            initialSchoolMode = false
        )
        val memoryManager = MemoryManager(store, store)
        val memoryVm = MemoryViewModel(memoryManager, store, userAlice)
        val historyVm = ConversationHistoryViewModel(store, store, userAlice)
        val aiVm = VeltrixAiConversationViewModel(
            aiClient = aiClient,
            memoryContextRetriever = MemoryContextRetriever(store),
            memoryManager = memoryManager,
            authenticatedUser = userAlice,
            voiceController = voiceController
        )

        val jobs = listOf(
            launch { profileVm.uiState.collect() },
            launch { memoryVm.uiState.collect() },
            launch { historyVm.uiState.collect() }
        )
        advanceUntilIdle()

        val readyProfile = (profileVm.uiState.value as UserProfileUiState.Ready).profile
        assertEquals(userAlice.uid, readyProfile.uid)
        assertTrue("Memory must auto-initialize on Email OTP sign-in", readyProfile.memoryInitialized)
        assertTrue("Memory must auto-activate on Email OTP sign-in", readyProfile.memoryEnabled)

        val readyMemory = memoryVm.uiState.value as MemoryUiState.Ready
        assertEquals("Baseline preference memory should be seeded once", 1, readyMemory.memories.size)
        assertTrue(readyMemory.showPersonalizationNotice)

        // 2. Stage 4 + Stage 5: Submit a prompt -> Gemini receives concise memory context ->
        // Supabase confirms new memory -> Conversation history records turn separately
        aiClient.replyChunks = listOf("Let's break down ", "robotics PID control step by step.")
        aiClient.extractedCandidates = listOf(
            MemoryCandidate(
                category = MemoryCategory.PROJECT,
                content = "Building a line-following Arduino robotics kit",
                source = MemorySource.CONVERSATION,
                confidence = 0.92
            )
        )

        aiVm.submitPrompt(
            promptOverride = "I am building a line-following Arduino robotics kit, explain PID control.",
            userProfile = readyProfile,
            settings = defaultSettings,
            deviceSnapshot = null,
            cachedMemories = readyMemory.memories,
            memoryEnabled = readyMemory.memoryEnabled,
            isVoiceTurn = false,
            externalRecentConversations = emptyList(),
            onConversationRecorded = historyVm::recordCompletedConversation
        )
        advanceUntilIdle()

        assertTrue(
            "Gemini prompt must receive synced baseline memory",
            aiClient.lastSystemInstruction.contains("Prefers Hinglish", ignoreCase = true)
        )
        assertNotNull(
            "Confirmed memory save banner must show only after Supabase confirms",
            aiVm.uiState.value.confirmedMemorySaveNotice
        )

        val memoryAfterTurn = memoryVm.uiState.value as MemoryUiState.Ready
        assertEquals(2, memoryAfterTurn.memories.size)

        val historyAfterTurn = historyVm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(1, historyAfterTurn.conversations.size)

        // 3. Stage 5/6 Separation Invariant: Clearing all conversation history preserves AI memories
        historyVm.clearAllConversations()
        advanceUntilIdle()
        assertTrue((historyVm.uiState.value as ConversationHistoryUiState.Ready).conversations.isEmpty())
        assertEquals(
            "Clearing conversation history must NEVER delete persistent AI memories",
            2,
            (memoryVm.uiState.value as MemoryUiState.Ready).memories.size
        )

        // Record another turn, then clear ALL AI memories -> conversation history stays untouched
        aiClient.extractedCandidates = emptyList()
        aiVm.submitPrompt(
            promptOverride = "Summarize PID derivative term in one sentence.",
            userProfile = readyProfile,
            settings = defaultSettings,
            deviceSnapshot = null,
            cachedMemories = (memoryVm.uiState.value as MemoryUiState.Ready).memories,
            memoryEnabled = true,
            isVoiceTurn = false,
            externalRecentConversations = emptyList(),
            onConversationRecorded = historyVm::recordCompletedConversation
        )
        advanceUntilIdle()
        assertEquals(1, (historyVm.uiState.value as ConversationHistoryUiState.Ready).conversations.size)

        memoryVm.clearAllMemories()
        advanceUntilIdle()
        assertTrue((memoryVm.uiState.value as MemoryUiState.Ready).memories.isEmpty())
        assertEquals(
            "Clearing all AI memories must NEVER delete synced conversation history",
            1,
            (historyVm.uiState.value as ConversationHistoryUiState.Ready).conversations.size
        )

        jobs.forEach { it.cancel() }
    }

    @Test
    fun `switching Supabase accounts strictly isolates UID data and returning preserves existing memories without duplicates`() = runTest {
        val memoryManager = MemoryManager(store, store)

        // Session 1: Alice signs in and adds a personal memory
        val aliceProfileVm = UserProfileViewModel(store, userAlice)
        val aliceMemoryVm = MemoryViewModel(memoryManager, store, userAlice)
        val aliceJobs = listOf(
            launch { aliceProfileVm.uiState.collect() },
            launch { aliceMemoryVm.uiState.collect() }
        )
        advanceUntilIdle()

        aliceMemoryVm.addManualMemory(
            category = MemoryCategory.EDUCATIONAL_GOAL,
            content = "Goal: Ace university thermodynamics final",
            pinned = true
        )
        advanceUntilIdle()
        assertEquals(2, (aliceMemoryVm.uiState.value as MemoryUiState.Ready).memories.size)
        aliceJobs.forEach { it.cancel() }

        // Session 2: Switch to Bob (different Supabase UID) -> Bob sees ZERO of Alice's data
        val bobProfileVm = UserProfileViewModel(store, userBob)
        val bobMemoryVm = MemoryViewModel(memoryManager, store, userBob)
        val bobJobs = listOf(
            launch { bobProfileVm.uiState.collect() },
            launch { bobMemoryVm.uiState.collect() }
        )
        advanceUntilIdle()

        val bobMemories = (bobMemoryVm.uiState.value as MemoryUiState.Ready).memories
        assertEquals(1, bobMemories.size)
        assertTrue(bobMemories.none { it.content.contains("thermodynamics", ignoreCase = true) })
        assertTrue(bobMemories.all { it.uid == userBob.uid })
        bobJobs.forEach { it.cancel() }

        // Session 3: Alice returns -> existing memories preserved, NO duplicate profile or baseline
        val aliceReturnProfileVm = UserProfileViewModel(store, userAlice)
        val aliceReturnMemoryVm = MemoryViewModel(memoryManager, store, userAlice)
        val returnJobs = listOf(
            launch { aliceReturnProfileVm.uiState.collect() },
            launch { aliceReturnMemoryVm.uiState.collect() }
        )
        advanceUntilIdle()

        val aliceReturnedMemories = (aliceReturnMemoryVm.uiState.value as MemoryUiState.Ready).memories
        assertEquals(
            "Returning user must preserve exact 2 memories with zero duplicates",
            2,
            aliceReturnedMemories.size
        )
        assertTrue(aliceReturnedMemories.any { it.content.contains("thermodynamics", ignoreCase = true) })
        returnJobs.forEach { it.cancel() }
    }

    @Test
    fun `pausing memory stops retrieval and creation while preserving items, and account deletion wipes all 3 layers`() = runTest {
        val memoryManager = MemoryManager(store, store)
        val profileVm = UserProfileViewModel(store, userAlice)
        val memoryVm = MemoryViewModel(memoryManager, store, userAlice)
        val historyVm = ConversationHistoryViewModel(store, store, userAlice)
        val aiVm = VeltrixAiConversationViewModel(
            aiClient = aiClient,
            memoryContextRetriever = MemoryContextRetriever(store),
            memoryManager = memoryManager,
            authenticatedUser = userAlice,
            voiceController = voiceController
        )

        val jobs = listOf(
            launch { profileVm.uiState.collect() },
            launch { memoryVm.uiState.collect() },
            launch { historyVm.uiState.collect() }
        )
        advanceUntilIdle()

        // Pause Memory
        memoryVm.setMemoryEnabled(false)
        advanceUntilIdle()

        val pausedMemoryState = memoryVm.uiState.value as MemoryUiState.Ready
        assertFalse(pausedMemoryState.memoryEnabled)
        assertEquals(1, pausedMemoryState.memories.size)

        // Submit prompt while Memory is OFF -> 0 context memories retrieved, 0 new memories written
        aiClient.replyChunks = listOf("Here is a neutral explanation of photosynthesis.")
        aiClient.extractedCandidates = listOf(
            MemoryCandidate(
                category = MemoryCategory.LEARNING,
                content = "Learning plant biology",
                source = MemorySource.CONVERSATION
            )
        )
        aiVm.submitPrompt(
            promptOverride = "Explain photosynthesis simply.",
            userProfile = (profileVm.uiState.value as UserProfileUiState.Ready).profile,
            settings = defaultSettings,
            deviceSnapshot = null,
            cachedMemories = pausedMemoryState.memories,
            memoryEnabled = false,
            isVoiceTurn = false,
            externalRecentConversations = emptyList(),
            onConversationRecorded = historyVm::recordCompletedConversation
        )
        advanceUntilIdle()

        assertEquals(MemoryRetrievalStatus.DISABLED, aiVm.uiState.value.memoryContextStatus)
        assertEquals(0, aiVm.uiState.value.activeMemoryContextCount)
        assertNull(aiVm.uiState.value.confirmedMemorySaveNotice)
        assertEquals(1, (memoryVm.uiState.value as MemoryUiState.Ready).memories.size)
        assertEquals(1, (historyVm.uiState.value as ConversationHistoryUiState.Ready).conversations.size)

        // Execute permanent account deletion cascade (exact NavGraph order: conversations -> memories -> profile)
        assertTrue(historyVm.deleteAllConversationsForAccountDeletion().isSuccess)
        assertTrue(memoryVm.deleteAllMemoriesForAccountDeletion().isSuccess)
        assertTrue(profileVm.deleteCloudProfile().isSuccess)
        advanceUntilIdle()

        assertNull("Profile must be deleted", store.profileFor(userAlice.uid))
        assertTrue("All memories must be wiped", store.memoriesFor(userAlice.uid).isEmpty())
        assertTrue("All conversations must be wiped", store.conversationsFor(userAlice.uid).isEmpty())

        jobs.forEach { it.cancel() }
    }

    /**
     * Multi-UID in-memory Supabase fake implementing UserRepository, MemoryRepository,
     * and ConversationRepository with strict per-UID partitioning.
     */
    private class MultiUserInMemorySupabase : UserRepository, MemoryRepository, ConversationRepository {
        private val profiles = MutableStateFlow<Map<String, UserProfile>>(emptyMap())
        private val memories = MutableStateFlow<Map<String, List<MemoryItem>>>(emptyMap())
        private val conversations = MutableStateFlow<Map<String, List<ConversationRecord>>>(emptyMap())
        private var idCounter = 1

        fun profileFor(uid: String): UserProfile? = profiles.value[uid]
        fun memoriesFor(uid: String): List<MemoryItem> = memories.value[uid].orEmpty()
        fun conversationsFor(uid: String): List<ConversationRecord> = conversations.value[uid].orEmpty()

        override fun observeUserProfile(userId: String): Flow<UserProfile?> =
            profiles.map { it[userId] }

        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> {
            val existing = profiles.value[user.uid]
            if (existing != null) return Result.success(existing)
            val nowMs = System.currentTimeMillis()
            val created = UserProfile(
                uid = user.uid,
                displayName = user.displayName ?: user.firstName,
                email = user.email,
                photoUrl = user.photoUrl,
                preferredLanguage = defaultLanguage.name,
                responseStyle = ResponseStyle.BALANCED.name,
                accountRole = "STANDARD",
                memoryEnabled = true,
                memoryInitialized = false,
                educationModeEnabled = defaultEducationMode,
                schoolModeRestricted = defaultSchoolMode,
                historyRetentionPolicy = HistoryRetentionPolicy.DAYS_30.name,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastSignInAt = nowMs
            )
            profiles.value = profiles.value + (user.uid to created)
            return Result.success(created)
        }

        override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> {
            val cur = profiles.value[userId] ?: return Result.failure(IllegalStateException("Missing profile"))
            profiles.value = profiles.value + (userId to cur.copy(displayName = displayName.trim()))
            return Result.success(Unit)
        }

        override suspend fun updateAssistantPreferences(
            userId: String,
            preferredLanguage: AssistantLanguage?,
            responseStyle: ResponseStyle?,
            educationModeEnabled: Boolean?,
            schoolModeRestricted: Boolean?
        ): Result<Unit> {
            val cur = profiles.value[userId] ?: return Result.failure(IllegalStateException("Missing profile"))
            profiles.value = profiles.value + (
                userId to cur.copy(
                    preferredLanguage = preferredLanguage?.name ?: cur.preferredLanguage,
                    responseStyle = responseStyle?.name ?: cur.responseStyle,
                    educationModeEnabled = educationModeEnabled ?: cur.educationModeEnabled,
                    schoolModeRestricted = schoolModeRestricted ?: cur.schoolModeRestricted
                )
            )
            return Result.success(Unit)
        }

        override suspend fun updateMemorySettings(
            userId: String,
            memoryEnabled: Boolean?,
            memoryInitialized: Boolean?
        ): Result<Unit> {
            val cur = profiles.value[userId] ?: return Result.failure(IllegalStateException("Missing profile"))
            profiles.value = profiles.value + (
                userId to cur.copy(
                    memoryEnabled = memoryEnabled ?: cur.memoryEnabled,
                    memoryInitialized = memoryInitialized ?: cur.memoryInitialized
                )
            )
            return Result.success(Unit)
        }

        override suspend fun updateHistoryRetentionPolicy(
            userId: String,
            policy: HistoryRetentionPolicy
        ): Result<Unit> {
            val cur = profiles.value[userId] ?: return Result.failure(IllegalStateException("Missing profile"))
            profiles.value = profiles.value + (userId to cur.copy(historyRetentionPolicy = policy.name))
            return Result.success(Unit)
        }

        override suspend fun deleteUserProfile(userId: String): Result<Unit> {
            profiles.value = profiles.value - userId
            return Result.success(Unit)
        }

        override fun observeMemories(userId: String): Flow<List<MemoryItem>> =
            memories.map { it[userId].orEmpty() }

        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> =
            Result.success(memories.value[userId].orEmpty())

        override suspend fun createMemory(
            userId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            source: MemorySource,
            confidence: Double,
            pinned: Boolean,
            deterministicDocId: String?
        ): Result<MemoryItem> {
            val id = deterministicDocId ?: "mem_${idCounter++}"
            val item = MemoryItem(
                id = id,
                uid = userId,
                category = category.name,
                content = content,
                normalizedKey = normalizedKey,
                source = source.name,
                confidence = confidence,
                pinned = pinned,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            val updated = memories.value[userId].orEmpty().filterNot { it.id == id } + item
            memories.value = memories.value + (userId to updated)
            return Result.success(item)
        }

        override suspend fun updateMemory(
            userId: String,
            memoryId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            confidence: Double?,
            pinned: Boolean?
        ): Result<Unit> {
            val list = memories.value[userId].orEmpty().map { item ->
                if (item.id == memoryId) {
                    item.copy(
                        category = category.name,
                        content = content,
                        normalizedKey = normalizedKey,
                        confidence = confidence ?: item.confidence,
                        pinned = pinned ?: item.pinned,
                        updatedAt = System.currentTimeMillis()
                    )
                } else {
                    item
                }
            }
            memories.value = memories.value + (userId to list)
            return Result.success(Unit)
        }

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
            val list = memories.value[userId].orEmpty().filterNot { it.id == memoryId }
            memories.value = memories.value + (userId to list)
            return Result.success(Unit)
        }

        override suspend fun clearAllMemories(userId: String): Result<Int> {
            val count = memories.value[userId].orEmpty().size
            memories.value = memories.value + (userId to emptyList())
            return Result.success(count)
        }

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
            Result.success(Unit)

        override fun observeConversations(userId: String, limit: Long): Flow<List<ConversationRecord>> =
            conversations.map { it[userId].orEmpty().take(limit.toInt()) }

        override suspend fun saveConversation(
            userId: String,
            title: String,
            userPrompt: String,
            assistantResponse: String,
            language: AssistantLanguage,
            safetyClassification: ActionSafetyLevel,
            modeTag: String,
            sourceChannel: ConversationSourceChannel
        ): Result<ConversationRecord> {
            val nowMs = System.currentTimeMillis()
            val record = ConversationRecord(
                id = "conv_${idCounter++}",
                uid = userId,
                title = title,
                userPrompt = userPrompt,
                assistantResponse = assistantResponse,
                language = language.name,
                safetyClassification = safetyClassification.name,
                modeTag = modeTag,
                sourceChannel = sourceChannel.name,
                createdAt = nowMs,
                updatedAt = nowMs
            )
            val updated = listOf(record) + conversations.value[userId].orEmpty()
            conversations.value = conversations.value + (userId to updated)
            return Result.success(record)
        }

        override suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
            val list = conversations.value[userId].orEmpty().filterNot { it.id == conversationId }
            conversations.value = conversations.value + (userId to list)
            return Result.success(Unit)
        }

        override suspend fun clearAllConversations(userId: String): Result<Int> {
            val count = conversations.value[userId].orEmpty().size
            conversations.value = conversations.value + (userId to emptyList())
            return Result.success(count)
        }

        override suspend fun pruneOlderThanDays(
            userId: String,
            retentionDays: Int,
            nowEpochMillis: Long
        ): Result<Int> = Result.success(0)
    }

    private class E2EFakeAiClient : VeltrixAiClient {
        var replyChunks: List<String> = listOf("Ready.")
        var extractedCandidates: List<MemoryCandidate> = emptyList()
        var lastSystemInstruction: String = ""

        override fun streamAssistantResponse(
            userPrompt: String,
            systemInstruction: String,
            recentTurns: List<AiChatTurn>
        ): Flow<String> = flow {
            lastSystemInstruction = systemInstruction
            for (chunk in replyChunks) {
                emit(chunk)
            }
        }

        override suspend fun extractStructuredMemories(
            userMessage: String,
            assistantReply: String
        ): Result<List<MemoryCandidate>> = Result.success(extractedCandidates)
    }

    private class E2EFakeVoiceController : VoiceSessionController {
        override fun isSpeechRecognitionAvailable(): Boolean = true

        override fun startListening(
            language: AssistantLanguage,
            onPartialText: (String) -> Unit,
            onFinalText: (String) -> Unit,
            onError: (String) -> Unit
        ) = Unit

        override fun stopListening() = Unit

        override fun speak(
            text: String,
            language: AssistantLanguage,
            speechRate: Float,
            onStart: () -> Unit,
            onDone: () -> Unit,
            onError: (String) -> Unit
        ) {
            onStart()
            onDone()
        }

        override fun interruptSpeech() = Unit
        override fun release() = Unit
    }
}
