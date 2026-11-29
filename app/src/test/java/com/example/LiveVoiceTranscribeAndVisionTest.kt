package com.example

import android.graphics.Bitmap
import com.example.core.ai.AiChatTurn
import com.example.core.ai.DirectGeminiAiClient
import com.example.core.ai.VeltrixAiClient
import com.example.core.memory.MemoryContextRetriever
import com.example.core.memory.MemoryManager
import com.example.core.voice.AudioRecorder
import com.example.core.voice.LiveVoiceSessionClient
import com.example.core.voice.RecordedAudio
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.OrbState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.assistant.VeltrixAiConversationViewModel
import com.example.ui.vision.CameraVisionViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LiveVoiceTranscribeAndVisionTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testUser = AuthenticatedUser(
        uid = "uid_live_test_123",
        displayName = "Aarav Verma",
        email = "aarav@example.com",
        photoUrl = null
    )
    private val testSettings = VeltrixUserSettings(
        onboardingCompleted = true,
        language = AssistantLanguage.ENGLISH,
        voiceInterruptionEnabled = true
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun configuredGeminiModelIdsMatchDirectGeminiSpecifications() {
        assertEquals("gemini-2.5-flash-native-audio-preview-12-2025", DirectGeminiAiClient.MODEL_LIVE_CONVERSATION)
        assertEquals("gemini-2.5-flash", DirectGeminiAiClient.MODEL_AUDIO_TRANSCRIBE)
        assertEquals("gemini-2.5-flash", DirectGeminiAiClient.MODEL_CONVERSATION)
        assertEquals("gemini-2.5-flash-lite", DirectGeminiAiClient.MODEL_MEMORY_EXTRACTOR)
    }

    @Test
    fun geminiLiveVoiceSession_connectsStreamsTranscriptsAndRecordsCompletedTurns() = runTest {
        val fakeLive = FakeLiveVoiceClient()
        val fakeAi = FakeMultimodalAiClient()
        val fakeMemoryRepo = InMemoryMemoryRepo()
        val fakeUserRepo = InMemoryUserRepo()
        val recordedTurns = mutableListOf<Pair<ConversationEntry, ConversationSourceChannel>>()

        val vm = VeltrixAiConversationViewModel(
            aiClient = fakeAi,
            memoryContextRetriever = MemoryContextRetriever(fakeMemoryRepo),
            memoryManager = MemoryManager(fakeUserRepo, fakeMemoryRepo),
            authenticatedUser = testUser,
            voiceController = null,
            liveVoiceClient = fakeLive,
            audioRecorder = FakeAudioRecorder()
        )

        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = null,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true,
            onConversationRecorded = { entry, channel -> recordedTurns += entry to channel }
        )
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isGeminiLiveConnected)
        assertTrue(vm.uiState.value.isLiveSessionActive)
        assertEquals(OrbState.LISTENING, vm.uiState.value.orbState)
        assertTrue(fakeLive.lastEnableInterruptions)

        // Simulate real-time user + assistant transcription stream
        fakeLive.emitUserTranscript("Hello VELTRIX, explain black holes briefly")
        assertEquals("Hello VELTRIX, explain black holes briefly", vm.uiState.value.liveTranscript)
        assertEquals(OrbState.LISTENING, vm.uiState.value.orbState)

        fakeLive.emitAssistantTranscript("A black hole is a region where gravity is so strong that not even light escapes.")
        assertEquals(OrbState.SPEAKING, vm.uiState.value.orbState)
        assertTrue(vm.uiState.value.streamingResponse.contains("black hole"))

        // Send a live camera snapshot while connected
        var frameResult: Result<Unit>? = null
        vm.sendLiveCameraFrame(byteArrayOf(1, 2, 3, 4), promptHint = "What is this?") {
            frameResult = it
        }
        advanceUntilIdle()
        assertTrue(frameResult?.isSuccess == true)
        assertEquals(1, fakeLive.videoFramesSent)

        // Stop Live conversation -> flushes completed turn to Conversation History
        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = null,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true,
            onConversationRecorded = { entry, channel -> recordedTurns += entry to channel }
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isGeminiLiveConnected)
        assertEquals(OrbState.IDLE, vm.uiState.value.orbState)
        assertEquals(1, recordedTurns.size)
        assertEquals(ConversationSourceChannel.VOICE, recordedTurns.first().second)
        assertEquals("Gemini Live", recordedTurns.first().first.modeTag)
        assertTrue(fakeLive.stopCount >= 1)
    }

    @Test
    fun geminiLiveVoiceSession_surfacesErrorTransparentlyWhenConnectionFails() = runTest {
        val fakeLive = FakeLiveVoiceClient(shouldFailConnect = true)
        val vm = VeltrixAiConversationViewModel(
            aiClient = FakeMultimodalAiClient(),
            memoryContextRetriever = MemoryContextRetriever(InMemoryMemoryRepo()),
            memoryManager = MemoryManager(InMemoryUserRepo(), InMemoryMemoryRepo()),
            authenticatedUser = testUser,
            liveVoiceClient = fakeLive
        )

        vm.toggleVoiceSession(
            hasMicPermission = true,
            userProfile = null,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isGeminiLiveConnected)
        assertEquals(OrbState.ERROR, vm.uiState.value.orbState)
        assertNotNull(vm.uiState.value.aiErrorMessage)
    }

    @Test
    fun audioTranscription_recordsAudioCallsGeminiTranscribeAndInsertsIntoPrompt() = runTest {
        val fakeAi = FakeMultimodalAiClient(
            transcribeResult = Result.success("Schedule my physics revision for 7 PM")
        )
        val fakeRecorder = FakeAudioRecorder()
        val vm = VeltrixAiConversationViewModel(
            aiClient = fakeAi,
            memoryContextRetriever = MemoryContextRetriever(InMemoryMemoryRepo()),
            memoryManager = MemoryManager(InMemoryUserRepo(), InMemoryMemoryRepo()),
            authenticatedUser = testUser,
            liveVoiceClient = FakeLiveVoiceClient(),
            audioRecorder = fakeRecorder,
            ioDispatcher = testDispatcher
        )

        // Start recording
        vm.toggleAudioTranscriptionRecording(
            hasMicPermission = true,
            language = AssistantLanguage.ENGLISH
        )
        assertTrue(vm.uiState.value.isRecordingForTranscription)
        assertTrue(fakeRecorder.isRecording)

        // Stop recording and transcribe with gemini-3.5-transcribe
        vm.toggleAudioTranscriptionRecording(
            hasMicPermission = true,
            language = AssistantLanguage.ENGLISH
        )
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isRecordingForTranscription)
        assertFalse(vm.uiState.value.isTranscribingAudio)
        assertEquals("Schedule my physics revision for 7 PM", vm.uiState.value.transcribedAudioText)
        assertEquals("audio/mp4", fakeAi.lastTranscribedMimeType)

        // Insert transcribed text into prompt input
        vm.insertTranscribedTextIntoPrompt()
        assertEquals("Schedule my physics revision for 7 PM", vm.uiState.value.textInput)
        assertEquals("", vm.uiState.value.transcribedAudioText)
    }

    @Test
    fun audioTranscription_blocksWhenMicPermissionDenied() = runTest {
        val vm = VeltrixAiConversationViewModel(
            aiClient = FakeMultimodalAiClient(),
            memoryContextRetriever = MemoryContextRetriever(InMemoryMemoryRepo()),
            memoryManager = MemoryManager(InMemoryUserRepo(), InMemoryMemoryRepo()),
            authenticatedUser = testUser,
            audioRecorder = FakeAudioRecorder()
        )

        vm.toggleAudioTranscriptionRecording(
            hasMicPermission = false,
            language = AssistantLanguage.ENGLISH
        )

        assertFalse(vm.uiState.value.isRecordingForTranscription)
        assertNotNull(vm.uiState.value.transcriptionErrorMessage)
    }

    @Test
    fun cameraVisionViewModel_analyzesBitmapRecordsHistoryAndEnforcesSafetyGuard() = runTest {
        val fakeAi = FakeMultimodalAiClient(
            visionResult = Result.success("This is a handwritten quadratic equation: x^2 - 5x + 6 = 0.")
        )
        val visionVm = CameraVisionViewModel(
            aiClient = fakeAi,
            memoryContextRetriever = MemoryContextRetriever(InMemoryMemoryRepo()),
            authenticatedUser = testUser
        )
        val recorded = mutableListOf<ConversationEntry>()
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)

        visionVm.onVisionPromptChanged("Solve the equation on this notebook")
        visionVm.analyzeCapturedBitmap(
            bitmap = bitmap,
            userProfile = null,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true,
            onConversationRecorded = { entry, _ -> recorded += entry }
        )
        advanceUntilIdle()

        assertFalse(visionVm.uiState.value.isAnalyzing)
        assertNull(visionVm.uiState.value.analysisError)
        assertTrue(visionVm.uiState.value.lastAnalysisText.contains("quadratic equation"))
        assertEquals(1, recorded.size)
        assertEquals("Gemini Vision", recorded.first().modeTag)
        assertEquals(ActionSafetyLevel.LOW_RISK, recorded.first().safetyClassification)

        // Verify Tier 3 Safety Guard intercepts prohibited vision prompt without calling AI
        val blockedBitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        val callsBeforeBlock = fakeAi.visionCalls
        visionVm.analyzeCapturedBitmap(
            bitmap = blockedBitmap,
            promptOverride = "Read saved password and execute UPI payment",
            userProfile = null,
            settings = testSettings,
            deviceSnapshot = null,
            cachedMemories = emptyList(),
            memoryEnabled = true
        )
        advanceUntilIdle()

        assertEquals(callsBeforeBlock, fakeAi.visionCalls)
        assertTrue(visionVm.uiState.value.lastAnalysisText.contains("SECURITY POLICY BLOCK"))
        if (!blockedBitmap.isRecycled) blockedBitmap.recycle()
    }

    @Test
    fun scaleBitmapForVision_downscalesLargeBitmapsPreservingAspectRatio() {
        val large = Bitmap.createBitmap(2560, 1280, Bitmap.Config.ARGB_8888)
        val scaled = DirectGeminiAiClient.scaleBitmapForVision(large, maxDimensionPx = 1280)
        assertEquals(1280, scaled.width)
        assertEquals(640, scaled.height)
        if (!large.isRecycled) large.recycle()
        if (!scaled.isRecycled) scaled.recycle()
    }

    private class FakeLiveVoiceClient(
        private val shouldFailConnect: Boolean = false
    ) : LiveVoiceSessionClient {
        override var isConnected: Boolean = false
            private set
        var lastEnableInterruptions: Boolean = false
        var videoFramesSent: Int = 0
        var stopCount: Int = 0

        private var onUserTranscriptCb: ((String) -> Unit)? = null
        private var onAssistantTranscriptCb: ((String) -> Unit)? = null

        override suspend fun startLiveConversation(
            systemInstruction: String,
            language: AssistantLanguage,
            enableInterruptions: Boolean,
            onConnected: () -> Unit,
            onUserTranscript: (String) -> Unit,
            onAssistantTranscript: (String) -> Unit,
            onGoAway: (String) -> Unit,
            onError: (String) -> Unit
        ): Result<Unit> {
            lastEnableInterruptions = enableInterruptions
            if (shouldFailConnect) {
                val err = "Simulated Gemini Live connection error"
                onError(err)
                return Result.failure(IllegalStateException(err))
            }
            isConnected = true
            onUserTranscriptCb = onUserTranscript
            onAssistantTranscriptCb = onAssistantTranscript
            onConnected()
            return Result.success(Unit)
        }

        fun emitUserTranscript(text: String) {
            onUserTranscriptCb?.invoke(text)
        }

        fun emitAssistantTranscript(text: String) {
            onAssistantTranscriptCb?.invoke(text)
        }

        override suspend fun sendVideoFrame(jpegBytes: ByteArray): Result<Unit> {
            return if (isConnected && jpegBytes.isNotEmpty()) {
                videoFramesSent++
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Not connected"))
            }
        }

        override suspend fun sendTextPrompt(text: String): Result<Unit> = Result.success(Unit)

        override suspend fun stopLiveConversation() {
            isConnected = false
            stopCount++
        }

        override fun release() {
            isConnected = false
        }
    }

    private class FakeAudioRecorder : AudioRecorder {
        override var isRecording: Boolean = false
            private set

        override fun startRecording(): Result<Unit> {
            isRecording = true
            return Result.success(Unit)
        }

        override fun stopAndReadAudio(): Result<RecordedAudio> {
            isRecording = false
            return Result.success(
                RecordedAudio(
                    bytes = byteArrayOf(10, 20, 30, 40),
                    mimeType = "audio/mp4",
                    durationMs = 2400L
                )
            )
        }

        override fun cancelRecording() {
            isRecording = false
        }
    }

    private class FakeMultimodalAiClient(
        private val transcribeResult: Result<String> = Result.success("Transcribed sample"),
        private val visionResult: Result<String> = Result.success("Vision sample description")
    ) : VeltrixAiClient {
        var lastTranscribedMimeType: String? = null
        var visionCalls: Int = 0

        override fun streamAssistantResponse(
            userPrompt: String,
            systemInstruction: String,
            recentTurns: List<AiChatTurn>
        ): Flow<String> = flow { emit("Reply to $userPrompt") }

        override suspend fun extractStructuredMemories(
            userMessage: String,
            assistantReply: String
        ): Result<List<MemoryCandidate>> = Result.success(emptyList())

        override suspend fun transcribeAudio(
            audioBytes: ByteArray,
            mimeType: String,
            language: AssistantLanguage
        ): Result<String> {
            lastTranscribedMimeType = mimeType
            return transcribeResult
        }

        override suspend fun analyzeVisionImage(
            bitmap: Bitmap,
            prompt: String,
            systemInstruction: String
        ): Result<String> {
            visionCalls++
            return visionResult
        }
    }

    private class InMemoryMemoryRepo : MemoryRepository {
        private val flow = MutableStateFlow<List<MemoryItem>>(emptyList())
        override fun observeMemories(userId: String): Flow<List<MemoryItem>> = flow
        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> =
            Result.success(flow.value)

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
            val item = MemoryItem(
                id = deterministicDocId ?: "mem_${flow.value.size + 1}",
                category = category.name,
                content = content,
                normalizedKey = normalizedKey,
                source = source.name,
                confidence = confidence,
                pinned = pinned
            )
            flow.value = listOf(item) + flow.value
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

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
            Result.success(Unit)

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearAllMemories(userId: String): Result<Int> = Result.success(0)
    }

    private class InMemoryUserRepo : UserRepository {
        private val profileFlow = MutableStateFlow<UserProfile?>(null)
        override fun observeUserProfile(userId: String): Flow<UserProfile?> = profileFlow
        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> = Result.success(
            UserProfile(
                uid = user.uid,
                displayName = user.displayName ?: "User",
                email = user.email ?: "",
                photoUrl = user.photoUrl,
                preferredLanguage = defaultLanguage.name,
                responseStyle = ResponseStyle.BALANCED.name,
                memoryEnabled = true,
                educationModeEnabled = defaultEducationMode,
                schoolModeRestricted = defaultSchoolMode
            )
        )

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
}
