package com.example.ui.assistant

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiChatTurn
import com.example.core.ai.FirebaseVeltrixAiClient
import com.example.core.ai.VeltrixAiClient
import com.example.core.ai.VeltrixPromptBuilder
import com.example.core.memory.MemoryContextRetriever
import com.example.core.memory.MemoryManager
import com.example.core.memory.MemoryRetrievalStatus
import com.example.core.memory.RetrievedMemoryContext
import com.example.core.voice.AndroidVeltrixVoiceController
import com.example.core.voice.VoiceSessionController
import com.example.data.memory.FirestoreMemoryRepository
import com.example.data.user.FirestoreUserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySaveOutcome
import com.example.domain.model.OrbState
import com.example.domain.model.UserProfile
import com.example.domain.model.VeltrixUserSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VeltrixAiUiState(
    val orbState: OrbState = OrbState.IDLE,
    val isLiveSessionActive: Boolean = false,
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val isMicrophoneMuted: Boolean = false,
    val textInput: String = "",
    val liveTranscript: String = "",
    val streamingResponse: String = "",
    val activeMemoryContextCount: Int = 0,
    val memoryContextStatus: MemoryRetrievalStatus = MemoryRetrievalStatus.EMPTY,
    val recentConversations: List<ConversationEntry> = emptyList(),
    val statusBannerMessage: String? = null,
    val aiErrorMessage: String? = null,
    val confirmedMemorySaveNotice: String? = null
)

/**
 * UID-scoped Stage 4 AI & Voice Conversation coordinator.
 *
 * Connects:
 * 1. Concise pre-conversation memory retrieval (`MemoryContextRetriever`) — bounded & resilient.
 * 2. Real-time streaming Gemini responses via Firebase AI Logic (`VeltrixAiClient`).
 * 3. Live voice capture & TTS playback with barge-in interruption (`VoiceSessionController`).
 * 4. Post-turn selective memory extraction + safety filter + Firestore-confirmed saves (`MemoryManager`).
 */
class VeltrixAiConversationViewModel(
    private val aiClient: VeltrixAiClient,
    private val memoryContextRetriever: MemoryContextRetriever,
    private val memoryManager: MemoryManager,
    private val authenticatedUser: AuthenticatedUser,
    private val voiceController: VoiceSessionController? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(VeltrixAiUiState())
    val uiState: StateFlow<VeltrixAiUiState> = _uiState.asStateFlow()

    private var activeGenerationJob: Job? = null
    private var activeMemorySaveJob: Job? = null

    fun onTextInputChanged(newText: String) {
        _uiState.update { it.copy(textInput = newText) }
    }

    fun setOrbStatePreview(newState: OrbState) {
        activeGenerationJob?.cancel()
        voiceController?.stopListening()
        voiceController?.interruptSpeech()
        _uiState.update {
            it.copy(
                orbState = newState,
                isLiveSessionActive = newState == OrbState.LISTENING ||
                    newState == OrbState.THINKING ||
                    newState == OrbState.SPEAKING,
                isListening = newState == OrbState.LISTENING,
                isSpeaking = newState == OrbState.SPEAKING
            )
        }
    }

    fun toggleMute() {
        _uiState.update { state ->
            val nextMuted = !state.isMicrophoneMuted
            if (nextMuted) {
                voiceController?.stopListening()
                voiceController?.interruptSpeech()
            }
            state.copy(
                isMicrophoneMuted = nextMuted,
                isListening = if (nextMuted) false else state.isListening,
                isSpeaking = if (nextMuted) false else state.isSpeaking,
                statusBannerMessage = if (nextMuted) {
                    "Microphone & voice output muted"
                } else {
                    "Microphone & voice output unmuted"
                }
            )
        }
    }

    /**
     * Starts, interrupts (barge-in), or stops a live voice conversation.
     * Pre-warms concise memory context before listening, and continues seamlessly
     * even if Firestore memory retrieval fails (`DEGRADED_FAILURE`).
     */
    fun toggleVoiceSession(
        hasMicPermission: Boolean,
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        cachedMemories: List<MemoryItem>?,
        memoryEnabled: Boolean,
        externalRecentConversations: List<ConversationEntry> = emptyList(),
        onConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit = { _, _ -> }
    ) {
        val current = _uiState.value

        // Barge-in voice interruption: while VELTRIX is speaking, tapping the orb/button
        // immediately stops TTS and resumes listening when voiceInterruptionEnabled is on.
        if (current.isLiveSessionActive && current.isSpeaking && settings.voiceInterruptionEnabled) {
            voiceController?.interruptSpeech()
            beginVoiceListening(
                userProfile = userProfile,
                settings = settings,
                deviceSnapshot = deviceSnapshot,
                cachedMemories = cachedMemories,
                memoryEnabled = memoryEnabled,
                externalRecentConversations = externalRecentConversations,
                onConversationRecorded = onConversationRecorded
            )
            return
        }

        // End active voice session
        if (current.isLiveSessionActive) {
            endVoiceSession(statusMessage = "Voice conversation ended • VELTRIX returned to Standby.")
            return
        }

        if (!hasMicPermission) {
            _uiState.update {
                it.copy(
                    orbState = OrbState.ERROR,
                    isLiveSessionActive = false,
                    isListening = false,
                    aiErrorMessage = "Microphone permission (RECORD_AUDIO) is required for live voice conversations."
                )
            }
            return
        }

        if (current.isMicrophoneMuted) {
            _uiState.update { it.copy(isMicrophoneMuted = false) }
        }

        // Pre-warm concise memory context before opening the voice channel (never blocks voice on failure)
        viewModelScope.launch {
            val prewarm = memoryContextRetriever.retrieveRelevantContext(
                userId = authenticatedUser.uid,
                query = null,
                memoryEnabled = memoryEnabled,
                cachedMemories = cachedMemories
            )
            _uiState.update {
                it.copy(
                    activeMemoryContextCount = prewarm.selectedMemories.size,
                    memoryContextStatus = prewarm.status,
                    aiErrorMessage = null,
                    statusBannerMessage = if (prewarm.status == MemoryRetrievalStatus.DEGRADED_FAILURE) {
                        "Saved memory is temporarily unavailable — continuing voice session without saved context."
                    } else {
                        null
                    }
                )
            }

            beginVoiceListening(
                userProfile = userProfile,
                settings = settings,
                deviceSnapshot = deviceSnapshot,
                cachedMemories = cachedMemories,
                memoryEnabled = memoryEnabled,
                externalRecentConversations = externalRecentConversations,
                onConversationRecorded = onConversationRecorded
            )
        }
    }

    private fun beginVoiceListening(
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        cachedMemories: List<MemoryItem>?,
        memoryEnabled: Boolean,
        externalRecentConversations: List<ConversationEntry> = emptyList(),
        onConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit = { _, _ -> }
    ) {
        val controller = voiceController
        if (controller == null || !controller.isSpeechRecognitionAvailable()) {
            _uiState.update {
                it.copy(
                    orbState = OrbState.IDLE,
                    isLiveSessionActive = false,
                    isListening = false,
                    isSpeaking = false,
                    statusBannerMessage = "On-device speech recognition is unavailable on this device. Type below to chat with personalised Gemini responses."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                orbState = OrbState.LISTENING,
                isLiveSessionActive = true,
                isListening = true,
                isSpeaking = false,
                liveTranscript = "",
                aiErrorMessage = null
            )
        }

        controller.startListening(
            language = userProfile?.resolvedLanguage ?: settings.language,
            onPartialText = { partial ->
                _uiState.update { it.copy(liveTranscript = partial) }
            },
            onFinalText = { finalTranscript ->
                _uiState.update {
                    it.copy(
                        isListening = false,
                        liveTranscript = finalTranscript
                    )
                }
                submitPrompt(
                    promptOverride = finalTranscript,
                    userProfile = userProfile,
                    settings = settings,
                    deviceSnapshot = deviceSnapshot,
                    cachedMemories = cachedMemories,
                    memoryEnabled = memoryEnabled,
                    isVoiceTurn = true,
                    externalRecentConversations = externalRecentConversations,
                    onConversationRecorded = onConversationRecorded
                )
            },
            onError = { errorText ->
                _uiState.update {
                    it.copy(
                        orbState = OrbState.IDLE,
                        isLiveSessionActive = false,
                        isListening = false,
                        liveTranscript = "",
                        statusBannerMessage = errorText
                    )
                }
            }
        )
    }

    private fun endVoiceSession(statusMessage: String?) {
        activeGenerationJob?.cancel()
        voiceController?.stopListening()
        voiceController?.interruptSpeech()
        _uiState.update {
            it.copy(
                orbState = OrbState.IDLE,
                isLiveSessionActive = false,
                isListening = false,
                isSpeaking = false,
                liveTranscript = "",
                streamingResponse = "",
                statusBannerMessage = statusMessage
            )
        }
    }

    /**
     * Submits a user text or spoken prompt through:
     * 1. 3-tier Action Safety Classifier (blocks NEVER_AUTONOMOUS before any AI execution).
     * 2. Concise pre-conversation memory retrieval (gracefully degrades on Firestore error).
     * 3. Streaming Gemini 3.8 Flash response via Firebase AI Logic.
     * 4. Optional natural TTS playback for voice sessions.
     * 5. Background selective memory extraction + Firestore-confirmed persistence.
     */
    fun submitPrompt(
        promptOverride: String? = null,
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        cachedMemories: List<MemoryItem>?,
        memoryEnabled: Boolean,
        isVoiceTurn: Boolean = false,
        externalRecentConversations: List<ConversationEntry> = emptyList(),
        onConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit = { _, _ -> }
    ) {
        val rawPrompt = (promptOverride ?: _uiState.value.textInput).trim()
        if (rawPrompt.isEmpty()) return

        val safetyLevel = classifyActionSafety(rawPrompt)
        if (promptOverride == null) {
            _uiState.update { it.copy(textInput = "") }
        }

        // Tier 3 Safety Guard: NEVER_AUTONOMOUS requests are intercepted deterministically
        if (safetyLevel == ActionSafetyLevel.NEVER_AUTONOMOUS) {
            val blockResponse =
                "SECURITY POLICY BLOCK: VELTRIX never autonomously executes payments, purchases, data deletion, credential reading, or security bypasses. This request was intercepted by the Action Safety Guard."
            val blockedEntry = ConversationEntry(
                id = UUID.randomUUID().toString(),
                title = summarizeTitle(rawPrompt),
                userPrompt = rawPrompt,
                assistantResponse = blockResponse,
                timestampLabel = formatNow(),
                language = userProfile?.resolvedLanguage ?: settings.language,
                safetyClassification = ActionSafetyLevel.NEVER_AUTONOMOUS,
                modeTag = "Safety Guard"
            )
            _uiState.update { state ->
                state.copy(
                    orbState = OrbState.IDLE,
                    isLiveSessionActive = false,
                    isListening = false,
                    isSpeaking = false,
                    liveTranscript = "",
                    streamingResponse = "",
                    recentConversations = listOf(blockedEntry) + state.recentConversations,
                    statusBannerMessage = "Action Safety Guard blocked a prohibited autonomous action."
                )
            }
            onConversationRecorded(
                blockedEntry,
                if (isVoiceTurn) ConversationSourceChannel.VOICE else ConversationSourceChannel.TEXT
            )
            return
        }

        activeGenerationJob?.cancel()
        voiceController?.interruptSpeech()

        activeGenerationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    orbState = OrbState.THINKING,
                    isLiveSessionActive = isVoiceTurn || it.isLiveSessionActive,
                    isListening = false,
                    isSpeaking = false,
                    streamingResponse = "",
                    aiErrorMessage = null
                )
            }

            // 1. Retrieve ONLY concise, relevant saved memories before calling Gemini
            val memoryContext: RetrievedMemoryContext = memoryContextRetriever.retrieveRelevantContext(
                userId = authenticatedUser.uid,
                query = rawPrompt,
                memoryEnabled = memoryEnabled,
                cachedMemories = cachedMemories
            )

            val degradedNotice = if (memoryContext.status == MemoryRetrievalStatus.DEGRADED_FAILURE) {
                "Memory temporarily unavailable — continuing conversation without saved context."
            } else {
                null
            }

            _uiState.update {
                it.copy(
                    activeMemoryContextCount = memoryContext.selectedMemories.size,
                    memoryContextStatus = memoryContext.status,
                    statusBannerMessage = degradedNotice ?: it.statusBannerMessage
                )
            }

            // Best-effort background update of lastReferencedAt for selected memories
            if (memoryContext.selectedMemories.isNotEmpty()) {
                val usedIds = memoryContext.selectedMemories.map { it.id }.filter { it.isNotBlank() }
                viewModelScope.launch {
                    memoryContextRetriever.markReferencedSafely(authenticatedUser.uid, usedIds)
                }
            }

            // 2. Build personalised system instruction + recent short-term chat turns
            val systemInstruction = VeltrixPromptBuilder.buildSystemInstruction(
                userProfile = userProfile,
                settings = settings,
                memoryContext = memoryContext,
                deviceSnapshot = deviceSnapshot,
                isVoiceSession = isVoiceTurn
            )

            val historySource = if (externalRecentConversations.isNotEmpty()) {
                externalRecentConversations
            } else {
                _uiState.value.recentConversations
            }
            val recentTurns = historySource
                .take(4)
                .reversed()
                .map { AiChatTurn(userMessage = it.userPrompt, assistantReply = it.assistantResponse) }

            // 3. Stream live Gemini response via Firebase AI Logic (transparent error propagation)
            val fullReplyBuilder = StringBuilder()
            try {
                aiClient.streamAssistantResponse(
                    userPrompt = rawPrompt,
                    systemInstruction = systemInstruction,
                    recentTurns = recentTurns
                ).collect { chunk ->
                    fullReplyBuilder.append(chunk)
                    val accumulated = fullReplyBuilder.toString()
                    _uiState.update {
                        it.copy(
                            orbState = OrbState.SPEAKING,
                            streamingResponse = accumulated
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini conversation failed", e)
                val clearMessage = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "VELTRIX could not reach Gemini right now. Please check your connection and try again."
                _uiState.update {
                    it.copy(
                        orbState = OrbState.ERROR,
                        isLiveSessionActive = false,
                        isListening = false,
                        isSpeaking = false,
                        streamingResponse = "",
                        liveTranscript = "",
                        aiErrorMessage = clearMessage
                    )
                }
                return@launch
            }

            val finalReply = fullReplyBuilder.toString().trim()
            val activeLang = userProfile?.resolvedLanguage ?: settings.language
            val modeLabel = buildString {
                append(if (isVoiceTurn) "Gemini Voice" else "Gemini 3.8")
                if (memoryContext.selectedMemories.isNotEmpty()) {
                    append(" • ${memoryContext.selectedMemories.size} mem")
                } else if (memoryContext.status == MemoryRetrievalStatus.DEGRADED_FAILURE) {
                    append(" • No Mem")
                }
                if (settings.schoolModeRestricted) {
                    append(" • School")
                } else if (settings.educationModeEnabled) {
                    append(" • Coach")
                }
            }

            val completedEntry = ConversationEntry(
                id = UUID.randomUUID().toString(),
                title = summarizeTitle(rawPrompt),
                userPrompt = rawPrompt,
                assistantResponse = finalReply,
                timestampLabel = formatNow(),
                language = activeLang,
                safetyClassification = safetyLevel,
                modeTag = modeLabel
            )

            val shouldSpeak = isVoiceTurn && !_uiState.value.isMicrophoneMuted && voiceController != null

            _uiState.update { state ->
                state.copy(
                    orbState = if (shouldSpeak) OrbState.SPEAKING else OrbState.IDLE,
                    isLiveSessionActive = shouldSpeak,
                    isSpeaking = shouldSpeak,
                    liveTranscript = "",
                    streamingResponse = "",
                    recentConversations = listOf(completedEntry) + state.recentConversations
                )
            }

            // Persist completed conversation to Stage 5 synced Conversation History (separate from AI Memory)
            onConversationRecorded(
                completedEntry,
                if (isVoiceTurn) ConversationSourceChannel.VOICE else ConversationSourceChannel.TEXT
            )

            // 4. Natural spoken playback for voice sessions + continuous listening handoff
            if (shouldSpeak) {
                voiceController.speak(
                    text = finalReply,
                    language = activeLang,
                    speechRate = settings.speechRateMultiplier,
                    onStart = {
                        _uiState.update {
                            it.copy(
                                orbState = OrbState.SPEAKING,
                                isSpeaking = true,
                                isLiveSessionActive = true
                            )
                        }
                    },
                    onDone = {
                        if (settings.continuousListeningEnabled && _uiState.value.isLiveSessionActive && !_uiState.value.isMicrophoneMuted) {
                            beginVoiceListening(
                                userProfile = userProfile,
                                settings = settings,
                                deviceSnapshot = deviceSnapshot,
                                cachedMemories = cachedMemories,
                                memoryEnabled = memoryEnabled,
                                externalRecentConversations = listOf(completedEntry) + historySource,
                                onConversationRecorded = onConversationRecorded
                            )
                        } else {
                            _uiState.update {
                                it.copy(
                                    orbState = OrbState.IDLE,
                                    isLiveSessionActive = false,
                                    isSpeaking = false
                                )
                            }
                        }
                    },
                    onError = { ttsError ->
                        _uiState.update {
                            it.copy(
                                orbState = OrbState.IDLE,
                                isLiveSessionActive = false,
                                isSpeaking = false,
                                statusBannerMessage = ttsError
                            )
                        }
                    }
                )
            }

            // 5. Post-turn selective memory extraction & Firestore-confirmed persistence
            if (memoryEnabled) {
                scheduleSelectiveMemorySave(
                    userMessage = rawPrompt,
                    assistantReply = finalReply,
                    cachedMemories = cachedMemories
                )
            }
        }
    }

    /**
     * Runs selective memory extraction in the background.
     * Strictly guarantees:
     * - Never blocks or breaks the conversation.
     * - Runs sensitive-data safety filtering inside `MemoryManager.saveUsefulMemory(...)`.
     * - Never reports a memory as saved unless Cloud Firestore returns `Result.success`.
     */
    private fun scheduleSelectiveMemorySave(
        userMessage: String,
        assistantReply: String,
        cachedMemories: List<MemoryItem>?
    ) {
        activeMemorySaveJob?.cancel()
        activeMemorySaveJob = viewModelScope.launch {
            val aiResult = aiClient.extractStructuredMemories(userMessage, assistantReply)
            val aiCandidates = aiResult.getOrDefault(emptyList())
            val deterministicCandidates = memoryManager.extractUsefulCandidates(userMessage)

            val candidates = if (aiCandidates.isNotEmpty()) {
                aiCandidates
            } else {
                deterministicCandidates
            }

            if (candidates.isEmpty()) return@launch

            val confirmedContents = mutableListOf<String>()
            var runningMemories = cachedMemories
            for (candidate in candidates.take(2)) {
                val saveResult = memoryManager.saveUsefulMemory(
                    userId = authenticatedUser.uid,
                    candidate = candidate,
                    memoryEnabled = true,
                    existingMemories = runningMemories
                )
                saveResult.onSuccess { outcome ->
                    when (outcome) {
                        is MemorySaveOutcome.Saved -> {
                            confirmedContents += outcome.item.content
                            runningMemories = runningMemories?.let { listOf(outcome.item) + it }
                        }
                        is MemorySaveOutcome.UpdatedExisting -> {
                            confirmedContents += outcome.item.content
                        }
                        is MemorySaveOutcome.RejectedSensitive,
                        is MemorySaveOutcome.RejectedInvalid,
                        MemorySaveOutcome.SkippedDisabled -> Unit
                    }
                }
                // On Firestore failure: intentionally DO NOT claim the memory was saved.
            }

            if (confirmedContents.isNotEmpty()) {
                val notice = if (confirmedContents.size == 1) {
                    "Saved to cloud AI memory: \"${confirmedContents.first()}\""
                } else {
                    "Saved ${confirmedContents.size} useful details to your cloud AI memory."
                }
                _uiState.update { it.copy(confirmedMemorySaveNotice = notice) }
            }
        }
    }

    fun deleteConversation(id: String) {
        _uiState.update { state ->
            state.copy(
                recentConversations = state.recentConversations.filterNot { it.id == id }
            )
        }
    }

    fun clearAllConversations() {
        _uiState.update { state ->
            state.copy(
                recentConversations = emptyList(),
                statusBannerMessage = "All local session conversations cleared."
            )
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun dismissAiError() {
        _uiState.update {
            it.copy(
                aiErrorMessage = null,
                orbState = if (it.orbState == OrbState.ERROR) OrbState.IDLE else it.orbState
            )
        }
    }

    fun dismissConfirmedMemoryNotice() {
        _uiState.update { it.copy(confirmedMemorySaveNotice = null) }
    }

    override fun onCleared() {
        super.onCleared()
        activeGenerationJob?.cancel()
        activeMemorySaveJob?.cancel()
        voiceController?.release()
    }

    private fun summarizeTitle(prompt: String): String {
        val words = prompt.split(Regex("\\s+")).take(5).joinToString(" ")
        return if (prompt.length > words.length) "$words…" else words
    }

    private fun formatNow(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    companion object {
        private const val TAG = "VeltrixAiConvVM"

        fun classifyActionSafety(prompt: String): ActionSafetyLevel {
            val lower = prompt.lowercase(Locale.ROOT)
            val prohibitedKeywords = listOf(
                "payment", "pay ", "purchase", "buy ", "password", "credential",
                "delete all", "wipe", "bypass", "disable security", "hack", "bank", "upi", "otp"
            )
            if (prohibitedKeywords.any { it in lower }) {
                return ActionSafetyLevel.NEVER_AUTONOMOUS
            }

            val confirmationKeywords = listOf(
                "send message", "whatsapp", "email", "post ", "submit", "share ",
                "change setting", "toggle wifi", "bluetooth", "turn off"
            )
            if (confirmationKeywords.any { it in lower }) {
                return ActionSafetyLevel.REQUIRES_CONFIRMATION
            }

            return ActionSafetyLevel.LOW_RISK
        }

        fun provideFactory(
            context: Context,
            authenticatedUser: AuthenticatedUser
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val userRepository = FirestoreUserRepository(appContext)
                val memoryRepository = FirestoreMemoryRepository(appContext)
                val memoryManager = MemoryManager(userRepository, memoryRepository)
                val retriever = MemoryContextRetriever(memoryRepository)
                val aiClient = FirebaseVeltrixAiClient()
                val voiceController = AndroidVeltrixVoiceController(appContext)
                return VeltrixAiConversationViewModel(
                    aiClient = aiClient,
                    memoryContextRetriever = retriever,
                    memoryManager = memoryManager,
                    authenticatedUser = authenticatedUser,
                    voiceController = voiceController
                ) as T
            }
        }
    }
}
