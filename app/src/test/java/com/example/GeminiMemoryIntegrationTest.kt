package com.example

import com.example.core.ai.AiChatTurn
import com.example.core.ai.FirebaseVeltrixAiClient
import com.example.core.ai.VeltrixAiClient
import com.example.core.memory.MemoryContextRetriever
import com.example.core.memory.MemoryManager
import com.example.core.memory.MemoryRetrievalStatus
import com.example.core.voice.AndroidVeltrixVoiceController
import com.example.core.voice.VoiceSessionController
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.OrbState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.assistant.VeltrixAiConversationViewModel
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiMemoryIntegrationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeUserRepo: FakeStage4UserRepo
    private lateinit var fakeMemoryRepo: FakeStage4MemoryRepo
    private lateinit var memoryManager: MemoryManager
    private lateinit var retriever: MemoryContextRetriever
    private lateinit var fakeAiClient: FakeVeltrixAiClient
    private lateinit var fakeVoice: FakeVoiceController

    private val testUser = AuthenticatedUser(
        uid = "uid-stage4-user",
        displayName = "Priya Verma",
        email = "priya@veltrix.test",
        photoUrl = null
    )

    private val testProfile = UserProfile(
        uid = testUser.uid,
        displayName = "Priya Verma",
        preferredLanguage = AssistantLanguage.ENGLISH.name,
        responseStyle = ResponseStyle.CONCISE.name,
        memoryEnabled = true,
        memoryInitialized = true
    )

    private val testSettings = VeltrixUserSettings(
        language = AssistantLanguage.ENGLISH,
        continuousListeningEnabled = false,
        voiceInterruptionEnabled = true,
        speechRateMultiplier = 1.0f
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeUserRepo = FakeStage4UserRepo(testProfile)
        fakeMemoryRepo = FakeStage4MemoryRepo()
        memoryManager = MemoryManager(fakeUserRepo, fakeMemoryRepo)
        retriever = MemoryContextRetriever(fakeMemoryRepo)
        fakeAiClient = FakeVeltrixAiClient()
        fakeVoice = FakeVoiceController()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `MemoryContextRetriever ranks pinned and query-relevant memories and caps size instead of dumping DB`() = runTest {
        // Seed 20 memories in Firestore
        fakeMemoryRepo.seed(
            MemoryItem(
                id = "mem-pinned",
                uid = testUser.uid,
                category = MemoryCategory.EDUCATIONAL_GOAL.name,
                content = "Preparing for JEE Advanced Physics mechanics and optics",
                normalizedKey = "educational_goal:jee_physics",
                source = MemorySource.USER_EXPLICIT.name,
                pinned = true
            )
        )
        fakeMemoryRepo.seed(
            MemoryItem(
                id = "mem-kotlin",
                uid = testUser.uid,
                category = MemoryCategory.PROJECT.name,
                content = "Building a Jetpack Compose Android robotics controller in Kotlin",
                normalizedKey = "project:compose_robotics",
                source = MemorySource.CONVERSATION.name
            )
        )
        for (i in 1..18) {
            fakeMemoryRepo.seed(
                MemoryItem(
                    id = "mem-extra-$i",
                    uid = testUser.uid,
                    category = MemoryCategory.INTEREST.name,
                    content = "General hobby note number $i about unrelated weekend reading topics and trivia",
                    normalizedKey = "interest:extra_$i",
                    source = MemorySource.CONVERSATION.name
                )
            )
        }

        val context = retriever.retrieveRelevantContext(
            userId = testUser.uid,
            query = "Help me architect my Kotlin Jetpack Compose robotics controller",
            memoryEnabled = true
        )

        assertEquals(MemoryRetrievalStatus.LOADED, context.status)
        assertTrue("Expected <= 6 memories, got ${context.selectedMemories.size}", context.selectedMemories.size <= 6)
        assertTrue(
            "Expected prompt block <= 900 chars, got ${context.promptBlock.length}",
            context.promptBlock.length <= MemoryContextRetriever.DEFAULT_MAX_CONTEXT_CHARS
        )
        assertTrue(
            "Expected pinned or Kotlin-relevant memory to be included",
            context.selectedMemories.any { it.id == "mem-kotlin" } &&
                context.selectedMemories.any { it.id == "mem-pinned" }
        )
    }

    @Test
    fun `MemoryContextRetriever performs zero repository reads when memory is disabled`() = runTest {
        fakeMemoryRepo.seed(
            MemoryItem(
                id = "mem-1",
                uid = testUser.uid,
                category = MemoryCategory.PREFERENCE.name,
                content = "Prefers bullet summaries",
                normalizedKey = "preference:bullet_summaries"
            )
        )

        val context = retriever.retrieveRelevantContext(
            userId = testUser.uid,
            query = "Summarize quantum mechanics",
            memoryEnabled = false
        )

        assertEquals(MemoryRetrievalStatus.DISABLED, context.status)
        assertTrue(context.selectedMemories.isEmpty())
        assertEquals("", context.promptBlock)
        assertEquals(0, fakeMemoryRepo.getOnceCallCount)
    }

    @Test
    fun `Firestore memory failure degrades gracefully without breaking text or voice conversations`() = runTest {
        fakeMemoryRepo.failGetOnce = IOException("Firestore offline")
        fakeAiClient.replyChunks = listOf("Sure Priya, ", "here is your answer without cloud memory.")

        val vm = createViewModel()

        // 1. Voice session starts even when Firestore memory retrieval fails
        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = null,
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isLiveSessionActive)
        assertTrue(vm.uiState.value.isListening)
        assertEquals(MemoryRetrievalStatus.DEGRADED_FAILURE, vm.uiState.value.memoryContextStatus)

        // 2. Spoken transcript still triggers Gemini + TTS smoothly
        fakeVoice.deliverFinalTranscript("Explain Newton's second law")
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.recentConversations.size)
        assertTrue(vm.uiState.value.recentConversations.first().assistantResponse.contains("here is your answer"))
        assertEquals(1, fakeVoice.spokenTexts.size)
        assertNull(vm.uiState.value.aiErrorMessage)
    }

    @Test
    fun `streams Gemini response with concise memory context and confirms memory save only after Firestore succeeds`() = runTest {
        val existing = MemoryItem(
            id = "mem-style",
            uid = testUser.uid,
            category = MemoryCategory.LANGUAGE_STYLE.name,
            content = "Prefers Hinglish explanations with real-world analogies",
            normalizedKey = "language_style:hinglish_analogies",
            source = MemorySource.USER_EXPLICIT.name
        )
        fakeMemoryRepo.seed(existing)
        fakeAiClient.replyChunks = listOf("Great! ", "Let's plan your solar rover build step by step.")
        fakeAiClient.extractedCandidates = listOf(
            MemoryCandidate(
                category = MemoryCategory.PROJECT,
                content = "Ongoing project: autonomous solar rover",
                source = MemorySource.CONVERSATION,
                confidence = 0.92
            )
        )

        val vm = createViewModel()
        vm.submitPrompt(
            promptOverride = "I am building an autonomous solar rover for my college showcase.",
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = listOf(existing),
            memoryEnabled = true
        )
        advanceUntilIdle()

        // Verify concise memory context was injected into Gemini system instruction
        assertTrue(
            "Expected system instruction to include saved memory",
            fakeAiClient.lastSystemInstruction.contains("Prefers Hinglish explanations")
        )
        assertEquals(1, vm.uiState.value.activeMemoryContextCount)
        assertEquals(1, vm.uiState.value.recentConversations.size)
        assertEquals(1, fakeMemoryRepo.touchedMemoryIds.size)
        // Verify Firestore confirmed the save before showing notice
        assertNotNull(vm.uiState.value.confirmedMemorySaveNotice)
        assertTrue(fakeMemoryRepo.stored.any { it.content.contains("solar rover", ignoreCase = true) })

        // Now verify truthfulness when Firestore write FAILS: must NEVER claim saved!
        vm.dismissConfirmedMemoryNotice()
        fakeMemoryRepo.failCreate = IOException("Write failed")
        fakeAiClient.extractedCandidates = listOf(
            MemoryCandidate(
                category = MemoryCategory.INTEREST,
                content = "Interested in orbital mechanics",
                source = MemorySource.CONVERSATION,
                confidence = 0.9
            )
        )

        vm.submitPrompt(
            promptOverride = "My interests include orbital mechanics.",
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = fakeMemoryRepo.stored.toList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertNull(
            "VELTRIX must never claim a memory was saved when Firestore fails",
            vm.uiState.value.confirmedMemorySaveNotice
        )
    }

    @Test
    fun `blocks NEVER_AUTONOMOUS prompts before calling Gemini and filters sensitive extracted secrets`() = runTest {
        val vm = createViewModel()
        vm.submitPrompt(
            promptOverride = "Make a UPI payment and read my saved password",
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertEquals(0, fakeAiClient.streamCallCount)
        assertEquals(1, vm.uiState.value.recentConversations.size)
        assertEquals(ActionSafetyLevel.NEVER_AUTONOMOUS, vm.uiState.value.recentConversations.first().safetyClassification)
        assertTrue(fakeMemoryRepo.stored.isEmpty())

        // Even if Gemini extractor emits a secret, MemorySafetyFilter inside MemoryManager blocks it
        fakeAiClient.replyChunks = listOf("Noted, staying safe.")
        fakeAiClient.extractedCandidates = listOf(
            MemoryCandidate(
                category = MemoryCategory.PERSONAL_FACT,
                content = "My password is UltraSecret999",
                source = MemorySource.CONVERSATION
            )
        )

        vm.submitPrompt(
            promptOverride = "Help me organize my study schedule for Friday",
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertTrue("Sensitive secret must never reach Firestore", fakeMemoryRepo.stored.isEmpty())
        assertNull(vm.uiState.value.confirmedMemorySaveNotice)
    }

    @Test
    fun `transparently surfaces real Gemini errors instead of fabricating mock replies`() = runTest {
        fakeAiClient.streamFailure = IllegalStateException("App Check attestation failed (403)")
        val vm = createViewModel()

        vm.submitPrompt(
            promptOverride = "Explain black hole thermodynamics",
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertEquals(OrbState.ERROR, vm.uiState.value.orbState)
        assertTrue(vm.uiState.value.aiErrorMessage.orEmpty().contains("403"))
        assertTrue(vm.uiState.value.recentConversations.isEmpty())
    }

    @Test
    fun `barge-in interruption stops active TTS playback and immediately resumes listening`() = runTest {
        fakeAiClient.replyChunks = listOf("Speaking a detailed response right now.")
        val vm = createViewModel()

        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        fakeVoice.deliverFinalTranscript("Tell me about Mars")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isSpeaking)
        assertEquals(OrbState.SPEAKING, vm.uiState.value.orbState)

        // Tap orb/button while speaking -> barge-in interrupts speech & restarts listening
        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = testProfile,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertTrue(fakeVoice.interruptedCount >= 1)
        assertTrue(vm.uiState.value.isListening)
        assertFalse(vm.uiState.value.isSpeaking)
        assertEquals(OrbState.LISTENING, vm.uiState.value.orbState)
    }

    @Test
    fun `parseStructuredMemoryJson and sanitizeForSpeech handle valid and empty outputs cleanly`() {
        val validJson = """
            {
              "shouldSave": true,
              "memories": [
                {
                  "category": "EDUCATIONAL_GOAL",
                  "content": "Preparing for GATE Computer Science",
                  "confidence": 0.94
                }
              ]
            }
        """.trimIndent()

        val parsed = FirebaseVeltrixAiClient.parseStructuredMemoryJson(validJson)
        assertEquals(1, parsed.size)
        assertEquals(MemoryCategory.EDUCATIONAL_GOAL, parsed.first().category)
        assertEquals("Preparing for GATE Computer Science", parsed.first().content)

        val emptyJson = """{"shouldSave": false, "memories": [{"category": "PREFERENCE", "content": "Ignored"}]}"""
        assertTrue(FirebaseVeltrixAiClient.parseStructuredMemoryJson(emptyJson).isEmpty())

        val spoken = AndroidVeltrixVoiceController.sanitizeForSpeech("**Hello** `VELTRIX` — see [docs](https://example.com)!")
        assertEquals("Hello VELTRIX — see docs!", spoken)
    }

    private fun createViewModel(): VeltrixAiConversationViewModel = VeltrixAiConversationViewModel(
        aiClient = fakeAiClient,
        memoryContextRetriever = retriever,
        memoryManager = memoryManager,
        authenticatedUser = testUser,
        voiceController = fakeVoice
    )

    private class FakeVeltrixAiClient : VeltrixAiClient {
        var replyChunks: List<String> = listOf("Hello from Gemini.")
        var streamFailure: Throwable? = null
        var extractedCandidates: List<MemoryCandidate> = emptyList()
        var lastSystemInstruction: String = ""
        var streamCallCount: Int = 0

        override fun streamAssistantResponse(
            userPrompt: String,
            systemInstruction: String,
            recentTurns: List<AiChatTurn>
        ): Flow<String> = flow {
            streamCallCount++
            lastSystemInstruction = systemInstruction
            streamFailure?.let { throw it }
            for (chunk in replyChunks) {
                emit(chunk)
            }
        }

        override suspend fun extractStructuredMemories(
            userMessage: String,
            assistantReply: String
        ): Result<List<MemoryCandidate>> = Result.success(extractedCandidates)
    }

    private class FakeVoiceController : VoiceSessionController {
        var available: Boolean = true
        var interruptedCount: Int = 0
        val spokenTexts = mutableListOf<String>()
        private var lastOnFinal: ((String) -> Unit)? = null

        override fun isSpeechRecognitionAvailable(): Boolean = available

        override fun startListening(
            language: AssistantLanguage,
            onPartialText: (String) -> Unit,
            onFinalText: (String) -> Unit,
            onError: (String) -> Unit
        ) {
            lastOnFinal = onFinalText
        }

        fun deliverFinalTranscript(text: String) {
            lastOnFinal?.invoke(text)
        }

        override fun stopListening() = Unit

        override fun speak(
            text: String,
            language: AssistantLanguage,
            speechRate: Float,
            onStart: () -> Unit,
            onDone: () -> Unit,
            onError: (String) -> Unit
        ) {
            spokenTexts += text
            onStart()
            // Leave active to allow verifying speaking state + barge-in interruption
        }

        override fun interruptSpeech() {
            interruptedCount++
        }

        override fun release() = Unit
    }

    private class FakeStage4UserRepo(initialProfile: UserProfile) : UserRepository {
        private val profileFlow = MutableStateFlow<UserProfile?>(initialProfile)
        override fun observeUserProfile(userId: String): Flow<UserProfile?> = profileFlow
        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> = Result.success(profileFlow.value!!)

        override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun updateAssistantPreferences(
            userId: String,
            preferredLanguage: AssistantLanguage?,
            responseStyle: ResponseStyle?,
            educationModeEnabled: Boolean?,
            schoolModeRestricted: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateMemorySettings(
            userId: String,
            memoryEnabled: Boolean?,
            memoryInitialized: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun deleteUserProfile(userId: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeStage4MemoryRepo : MemoryRepository {
        val stored = mutableListOf<MemoryItem>()
        private val stream = MutableStateFlow<List<MemoryItem>>(emptyList())
        private var nextId = 1
        var getOnceCallCount = 0
        var failGetOnce: Throwable? = null
        var failCreate: Throwable? = null
        val touchedMemoryIds = mutableListOf<String>()

        fun seed(item: MemoryItem) {
            stored.add(item)
            stream.value = stored.toList()
        }

        override fun observeMemories(userId: String): Flow<List<MemoryItem>> = stream

        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> {
            getOnceCallCount++
            failGetOnce?.let { return Result.failure(it) }
            return Result.success(stored.toList())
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
        ): Result<MemoryItem> {
            failCreate?.let { return Result.failure(it) }
            val id = deterministicDocId ?: "mem_${nextId++}"
            val item = MemoryItem(
                id = id,
                uid = userId,
                category = category.name,
                content = content.trim(),
                normalizedKey = normalizedKey,
                source = source.name,
                confidence = confidence,
                pinned = pinned
            )
            stored.add(0, item)
            stream.value = stored.toList()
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
        ): Result<Unit> = Result.success(Unit)

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearAllMemories(userId: String): Result<Int> = Result.success(0)

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> {
            touchedMemoryIds.addAll(memoryIds)
            return Result.success(Unit)
        }
    }
}
