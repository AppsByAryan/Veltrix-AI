package com.example.ui.assistant

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiChatTurn
import com.example.core.ai.DirectGeminiAiClient
import com.example.core.ai.VeltrixAiClient
import com.example.core.ai.VeltrixPromptBuilder
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.memory.MemoryContextRetriever
import com.example.core.memory.MemoryManager
import com.example.core.memory.MemoryRetrievalStatus
import com.example.core.memory.RetrievedMemoryContext
import com.example.core.supabase.SupabaseClientProvider
import com.example.core.voice.AndroidAudioRecorder
import com.example.core.voice.AndroidVeltrixVoiceController
import com.example.core.voice.AudioRecorder
import com.example.core.voice.DirectGeminiLiveVoiceClient
import com.example.core.voice.LiveVoiceSessionClient
import com.example.core.voice.VoiceSessionController
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AiProviderException
import com.example.domain.model.AssistantLanguage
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VeltrixAiUiState(
    val orbState: OrbState = OrbState.IDLE,
    val isLiveSessionActive: Boolean = false,
    val isGeminiLiveConnected: Boolean = false,
    val isLiveConnecting: Boolean = false,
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
    val confirmedMemorySaveNotice: String? = null,
    val isRecordingForTranscription: Boolean = false,
    val isTranscribingAudio: Boolean = false,
    val transcribedAudioText: String = "",
    val transcriptionErrorMessage: String? = null,
    val isQuotaExhausted: Boolean = false,
    val isFreeTierDisabled: Boolean = false,
    val quotaNoticeMessage: String? = null
)

/**
 * UID-scoped AI, Gemini Live Voice, and Audio Transcription coordinator.
 *
 * Connects:
 * 1. Concise pre-conversation memory retrieval (`MemoryContextRetriever`) — bounded & resilient.
 * 2. Real-time full-duplex Gemini Live API voice conversations via `DirectGeminiLiveVoiceClient`.
 * 3. Dedicated microphone audio transcription via `AudioRecorder` + `DirectGeminiAiClient`.
 * 4. Streaming text Gemini responses (`gemini-2.5-flash`) via authenticated `gemini-proxy`.
 * 5. Post-turn selective memory extraction + safety filter + Supabase-confirmed saves (`MemoryManager`).
 */
class VeltrixAiConversationViewModel(
    private val aiClient: VeltrixAiClient,
    private val memoryContextRetriever: MemoryContextRetriever,
    private val memoryManager: MemoryManager,
    private val authenticatedUser: AuthenticatedUser,
    private val voiceController: VoiceSessionController? = null,
    private val liveVoiceClient: LiveVoiceSessionClient? = null,
    private val audioRecorder: AudioRecorder? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow(VeltrixAiUiState())
    val uiState: StateFlow<VeltrixAiUiState> = _uiState.asStateFlow()

    private var activeGenerationJob: Job? = null
    private var activeLiveSessionJob: Job? = null
    private var activeTranscriptionJob: Job? = null
    private var activeMemorySaveJob: Job? = null

    // Active Gemini Live session context for persisting completed spoken turns
    private var liveSessionLanguage: AssistantLanguage = AssistantLanguage.ENGLISH
    private var liveSessionMemoryEnabled: Boolean = true
    private var liveSessionCachedMemories: List<MemoryItem>? = null
    private var liveSessionOnConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit = { _, _ -> }
    private var liveUserTurnBuffer = StringBuilder()
    private var liveAssistantTurnBuffer = StringBuilder()
    private val liveTranscriptLock = Any()

    fun onTextInputChanged(newText: String) {
        _uiState.update { it.copy(textInput = newText) }
    }

    fun setOrbStatePreview(newState: OrbState) {
        activeGenerationJob?.cancel()
        if (_uiState.value.isGeminiLiveConnected || _uiState.value.isLiveConnecting) {
            stopGeminiLiveSession(statusMessage = null)
        }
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
        val wasLive = _uiState.value.isGeminiLiveConnected || _uiState.value.isLiveConnecting
        val nextMuted = !_uiState.value.isMicrophoneMuted
        if (nextMuted) {
            if (wasLive) {
                stopGeminiLiveSession(statusMessage = "Microphone muted • Gemini Live session paused.")
            }
            voiceController?.stopListening()
            voiceController?.interruptSpeech()
            if (_uiState.value.isRecordingForTranscription) {
                audioRecorder?.cancelRecording()
            }
        }
        _uiState.update { state ->
            state.copy(
                isMicrophoneMuted = nextMuted,
                isListening = if (nextMuted) false else state.isListening,
                isSpeaking = if (nextMuted) false else state.isSpeaking,
                isRecordingForTranscription = if (nextMuted) false else state.isRecordingForTranscription,
                statusBannerMessage = if (nextMuted) {
                    if (wasLive) "Microphone muted • Gemini Live session ended." else "Microphone & voice output muted"
                } else {
                    "Microphone & voice output unmuted"
                }
            )
        }
    }

    /**
     * Starts or stops a real-time voice conversation.
     * Uses Direct Gemini Live API (via authenticated ephemeral tokens) when configured,
     * with seamless fallback to on-device SpeechRecognizer + TTS when Live client is absent.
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
        if (liveVoiceClient != null) {
            toggleGeminiLiveSession(
                hasMicPermission = hasMicPermission,
                userProfile = userProfile,
                settings = settings,
                deviceSnapshot = deviceSnapshot,
                cachedMemories = cachedMemories,
                memoryEnabled = memoryEnabled,
                onConversationRecorded = onConversationRecorded
            )
            return
        }

        val current = _uiState.value

        // Legacy fallback barge-in interruption for SpeechRecognizer + TTS mode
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

        // End active fallback voice session
        if (current.isLiveSessionActive) {
            endVoiceSession(statusMessage = "Voice conversation ended • VELTRIX returned to Standby.")
            return
        }

        if (!hasMicPermission) {
            reportMicPermissionDenied()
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

    private fun toggleGeminiLiveSession(
        hasMicPermission: Boolean,
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        cachedMemories: List<MemoryItem>?,
        memoryEnabled: Boolean,
        onConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit
    ) {
        val current = _uiState.value
        if (current.isLiveSessionActive || current.isLiveConnecting || current.isGeminiLiveConnected) {
            stopGeminiLiveSession(statusMessage = "Gemini Live voice conversation ended • VELTRIX returned to Standby.")
            return
        }

        if (!hasMicPermission) {
            reportMicPermissionDenied()
            return
        }

        // Stop any active audio clip recording to avoid microphone hardware conflict
        if (current.isRecordingForTranscription) {
            audioRecorder?.cancelRecording()
            _uiState.update { it.copy(isRecordingForTranscription = false) }
        }

        if (current.isMicrophoneMuted) {
            _uiState.update { it.copy(isMicrophoneMuted = false) }
        }

        activeGenerationJob?.cancel()
        activeLiveSessionJob?.cancel()
        synchronized(liveTranscriptLock) {
            liveUserTurnBuffer = StringBuilder()
            liveAssistantTurnBuffer = StringBuilder()
        }

        val activeLang = userProfile?.resolvedLanguage ?: settings.language
        liveSessionLanguage = activeLang
        liveSessionMemoryEnabled = memoryEnabled
        liveSessionCachedMemories = cachedMemories
        liveSessionOnConversationRecorded = onConversationRecorded

        activeLiveSessionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    orbState = OrbState.THINKING,
                    isLiveSessionActive = true,
                    isLiveConnecting = true,
                    isGeminiLiveConnected = false,
                    isListening = false,
                    isSpeaking = false,
                    liveTranscript = "",
                    streamingResponse = "",
                    aiErrorMessage = null,
                    statusBannerMessage = "Connecting to Gemini Live…"
                )
            }

            // 1. Pre-warm relevant saved memories (gracefully degrades on network/database error)
            val prewarm = memoryContextRetriever.retrieveRelevantContext(
                userId = authenticatedUser.uid,
                query = null,
                memoryEnabled = memoryEnabled,
                cachedMemories = cachedMemories
            )
            if (prewarm.selectedMemories.isNotEmpty()) {
                val usedIds = prewarm.selectedMemories.map { it.id }.filter { it.isNotBlank() }
                viewModelScope.launch {
                    memoryContextRetriever.markReferencedSafely(authenticatedUser.uid, usedIds)
                }
            }

            val degradedNotice = if (prewarm.status == MemoryRetrievalStatus.DEGRADED_FAILURE) {
                "Memory temporarily unavailable — continuing Gemini Live without saved context."
            } else {
                null
            }

            _uiState.update {
                it.copy(
                    activeMemoryContextCount = prewarm.selectedMemories.size,
                    memoryContextStatus = prewarm.status
                )
            }

            // 2. Build personalised system instruction
            val systemInstruction = VeltrixPromptBuilder.buildSystemInstruction(
                userProfile = userProfile,
                settings = settings,
                memoryContext = prewarm,
                deviceSnapshot = deviceSnapshot,
                isVoiceSession = true
            )

            // 3. Connect and launch full-duplex real-time audio conversation via Gemini Live API
            val client = liveVoiceClient ?: return@launch
            val result = client.startLiveConversation(
                systemInstruction = systemInstruction,
                language = activeLang,
                enableInterruptions = settings.voiceInterruptionEnabled,
                onConnected = {
                    _uiState.update {
                        it.copy(
                            orbState = OrbState.LISTENING,
                            isLiveSessionActive = true,
                            isLiveConnecting = false,
                            isGeminiLiveConnected = true,
                            isListening = true,
                            isSpeaking = false,
                            aiErrorMessage = null,
                            statusBannerMessage = degradedNotice
                                ?: "Gemini Live connected • Speak naturally or interrupt anytime."
                        )
                    }
                },
                onUserTranscript = { chunk ->
                    handleLiveUserTranscriptChunk(chunk)
                },
                onAssistantTranscript = { chunk ->
                    handleLiveAssistantTranscriptChunk(chunk)
                },
                onGoAway = { notice ->
                    flushPendingLiveTurnIfReady()
                    _uiState.update {
                        it.copy(statusBannerMessage = notice)
                    }
                },
                onError = { errorText ->
                    flushPendingLiveTurnIfReady()
                    _uiState.update {
                        it.copy(
                            orbState = OrbState.ERROR,
                            isLiveSessionActive = false,
                            isLiveConnecting = false,
                            isGeminiLiveConnected = false,
                            isListening = false,
                            isSpeaking = false,
                            aiErrorMessage = errorText
                        )
                    }
                }
            )

            result.onFailure { err ->
                val message = err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Unable to connect to Gemini Live right now. Please check your connection and try again."
                _uiState.update {
                    it.copy(
                        orbState = OrbState.ERROR,
                        isLiveSessionActive = false,
                        isLiveConnecting = false,
                        isGeminiLiveConnected = false,
                        isListening = false,
                        isSpeaking = false,
                        aiErrorMessage = it.aiErrorMessage ?: message
                    )
                }
            }
        }
    }

    private fun handleLiveUserTranscriptChunk(chunk: String) {
        val currentUserText: String
        synchronized(liveTranscriptLock) {
            // Starting a fresh user utterance after VELTRIX spoke -> persist the completed exchange
            if (liveAssistantTurnBuffer.isNotBlank() && liveUserTurnBuffer.isNotBlank()) {
                val finishedUser = liveUserTurnBuffer.toString().trim()
                val finishedAssistant = liveAssistantTurnBuffer.toString().trim()
                liveUserTurnBuffer = StringBuilder()
                liveAssistantTurnBuffer = StringBuilder()
                recordLiveCompletedTurn(finishedUser, finishedAssistant)
            }
            liveUserTurnBuffer.append(chunk)
            currentUserText = liveUserTurnBuffer.toString().trim()
        }
        _uiState.update {
            it.copy(
                orbState = OrbState.LISTENING,
                isListening = true,
                isSpeaking = false,
                liveTranscript = currentUserText
            )
        }
    }

    private fun handleLiveAssistantTranscriptChunk(chunk: String) {
        val currentAssistantText: String
        synchronized(liveTranscriptLock) {
            liveAssistantTurnBuffer.append(chunk)
            currentAssistantText = liveAssistantTurnBuffer.toString().trim()
        }
        _uiState.update {
            it.copy(
                orbState = OrbState.SPEAKING,
                isListening = false,
                isSpeaking = true,
                streamingResponse = currentAssistantText
            )
        }
    }

    private fun flushPendingLiveTurnIfReady() {
        val finishedUser: String
        val finishedAssistant: String
        synchronized(liveTranscriptLock) {
            finishedUser = liveUserTurnBuffer.toString().trim()
            finishedAssistant = liveAssistantTurnBuffer.toString().trim()
            liveUserTurnBuffer = StringBuilder()
            liveAssistantTurnBuffer = StringBuilder()
        }
        if (finishedUser.isNotEmpty() && finishedAssistant.isNotEmpty()) {
            recordLiveCompletedTurn(finishedUser, finishedAssistant)
        }
    }

    private fun recordLiveCompletedTurn(userPrompt: String, assistantReply: String) {
        val safetyLevel = classifyActionSafety(userPrompt)
        val entry = ConversationEntry(
            id = UUID.randomUUID().toString(),
            title = summarizeTitle(userPrompt),
            userPrompt = userPrompt,
            assistantResponse = assistantReply,
            timestampLabel = formatNow(),
            language = liveSessionLanguage,
            safetyClassification = safetyLevel,
            modeTag = "Gemini Live"
        )
        _uiState.update { state ->
            state.copy(
                recentConversations = listOf(entry) + state.recentConversations
            )
        }
        liveSessionOnConversationRecorded(entry, ConversationSourceChannel.VOICE)

        if (liveSessionMemoryEnabled) {
            scheduleSelectiveMemorySave(
                userMessage = userPrompt,
                assistantReply = assistantReply,
                cachedMemories = liveSessionCachedMemories
            )
        }
    }

    private fun stopGeminiLiveSession(statusMessage: String?) {
        activeLiveSessionJob?.cancel()
        activeLiveSessionJob = null
        flushPendingLiveTurnIfReady()
        viewModelScope.launch {
            liveVoiceClient?.stopLiveConversation()
        }
        _uiState.update {
            it.copy(
                orbState = OrbState.IDLE,
                isLiveSessionActive = false,
                isLiveConnecting = false,
                isGeminiLiveConnected = false,
                isListening = false,
                isSpeaking = false,
                liveTranscript = "",
                streamingResponse = "",
                statusBannerMessage = statusMessage
            )
        }
    }

    /**
     * Streams a JPEG camera snapshot directly into an active Gemini Live (`gemini-3.8-live`)
     * conversation so the user can discuss what their CameraX viewfinder sees in real time.
     */
    fun sendLiveCameraFrame(
        jpegBytes: ByteArray,
        promptHint: String? = null,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        val client = liveVoiceClient
        if (client == null || !_uiState.value.isGeminiLiveConnected) {
            onResult(Result.failure(IllegalStateException("Start a Gemini Live voice conversation first.")))
            return
        }
        viewModelScope.launch {
            val frameResult = client.sendVideoFrame(jpegBytes)
            if (frameResult.isSuccess && !promptHint.isNullOrBlank()) {
                client.sendTextPrompt(promptHint.trim())
            }
            onResult(frameResult)
        }
    }

    /**
     * Starts or stops microphone audio capture and transcribes it using `gemini-3.5-transcribe`.
     */
    fun toggleAudioTranscriptionRecording(
        hasMicPermission: Boolean,
        language: AssistantLanguage
    ) {
        val recorder = audioRecorder
        if (recorder == null) {
            _uiState.update {
                it.copy(transcriptionErrorMessage = "Audio recording is unavailable on this device.")
            }
            return
        }

        if (_uiState.value.isTranscribingAudio) {
            return
        }

        if (_uiState.value.isRecordingForTranscription) {
            // Stop recording and send bytes to gemini-3.5-transcribe
            activeTranscriptionJob?.cancel()
            activeTranscriptionJob = viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        isRecordingForTranscription = false,
                        isTranscribingAudio = true,
                        transcriptionErrorMessage = null
                    )
                }

                val recordedResult = withContext(ioDispatcher) {
                    recorder.stopAndReadAudio()
                }
                val recorded = recordedResult.getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            isTranscribingAudio = false,
                            transcriptionErrorMessage = err.localizedMessage
                                ?: "Could not capture microphone audio. Please try again."
                        )
                    }
                    return@launch
                }

                val transcribeResult = aiClient.transcribeAudio(
                    audioBytes = recorded.bytes,
                    mimeType = recorded.mimeType,
                    language = language
                )

                transcribeResult
                    .onSuccess { transcript ->
                        _uiState.update {
                            it.copy(
                                isTranscribingAudio = false,
                                transcribedAudioText = transcript,
                                transcriptionErrorMessage = null,
                                statusBannerMessage = "Audio transcribed with ${DirectGeminiAiClient.MODEL_AUDIO_TRANSCRIBE}."
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isTranscribingAudio = false,
                                transcriptionErrorMessage = err.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                                    ?: "Audio transcription failed. Check your connection and try again."
                            )
                        }
                    }
            }
            return
        }

        // Starting a new audio recording
        if (!hasMicPermission) {
            VeltrixDiagnostics.logVoice(
                event = "transcribe_mic_permission_denied",
                uid = authenticatedUser.uid,
                isError = true
            )
            _uiState.update {
                it.copy(
                    transcriptionErrorMessage = "Microphone permission (RECORD_AUDIO) is required to record audio for transcription."
                )
            }
            return
        }

        // Release microphone from any active voice session before recording
        if (_uiState.value.isGeminiLiveConnected || _uiState.value.isLiveConnecting) {
            stopGeminiLiveSession(statusMessage = null)
        } else if (_uiState.value.isLiveSessionActive) {
            endVoiceSession(statusMessage = null)
        }

        val startResult = recorder.startRecording()
        startResult
            .onSuccess {
                _uiState.update {
                    it.copy(
                        isRecordingForTranscription = true,
                        isMicrophoneMuted = false,
                        transcriptionErrorMessage = null,
                        statusBannerMessage = "Recording voice note… Tap Stop & Transcribe when finished."
                    )
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        isRecordingForTranscription = false,
                        transcriptionErrorMessage = err.localizedMessage
                            ?: "Unable to start microphone recording."
                    )
                }
            }
    }

    fun insertTranscribedTextIntoPrompt() {
        val transcript = _uiState.value.transcribedAudioText.trim()
        if (transcript.isEmpty()) return
        _uiState.update { state ->
            val merged = if (state.textInput.isBlank()) {
                transcript
            } else {
                "${state.textInput.trim()} $transcript"
            }
            state.copy(
                textInput = merged,
                transcribedAudioText = ""
            )
        }
    }

    fun clearTranscribedAudio() {
        _uiState.update {
            it.copy(
                transcribedAudioText = "",
                transcriptionErrorMessage = null
            )
        }
    }

    fun dismissTranscriptionError() {
        _uiState.update { it.copy(transcriptionErrorMessage = null) }
    }

    private fun reportMicPermissionDenied() {
        VeltrixDiagnostics.logVoice(
            event = "mic_permission_denied",
            uid = authenticatedUser.uid,
            isError = true
        )
        _uiState.update {
            it.copy(
                orbState = OrbState.ERROR,
                isLiveSessionActive = false,
                isLiveConnecting = false,
                isGeminiLiveConnected = false,
                isListening = false,
                aiErrorMessage = "Microphone permission (RECORD_AUDIO) is required for live voice conversations."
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
     * 2. Concise pre-conversation memory retrieval (gracefully degrades on database error).
     * 3. Streaming Gemini 2.5 Flash response via authenticated Gemini proxy.
     * 4. Optional natural TTS playback for fallback voice sessions.
     * 5. Background selective memory extraction + Supabase-confirmed persistence.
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
                    aiErrorMessage = null,
                    isQuotaExhausted = false,
                    isFreeTierDisabled = false,
                    quotaNoticeMessage = null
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

            // 3. Stream live Gemini response via authenticated Gemini proxy (transparent error propagation)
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
                VeltrixDiagnostics.logGemini(
                    event = "conversation_turn_failed",
                    uid = authenticatedUser.uid,
                    details = "voice=$isVoiceTurn memStatus=${memoryContext.status} type=${e.javaClass.simpleName} msg=${e.message}",
                    isError = true
                )
                val clearMessage = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "VELTRIX could not reach the selected AI provider right now. Please check your connection and try again."
                val quotaHit = e is AiProviderException.QuotaExhaustedException
                val freeDisabled = e is AiProviderException.FreeTierDisabledException
                _uiState.update {
                    it.copy(
                        orbState = OrbState.ERROR,
                        isLiveSessionActive = false,
                        isListening = false,
                        isSpeaking = false,
                        streamingResponse = "",
                        liveTranscript = "",
                        isQuotaExhausted = quotaHit,
                        isFreeTierDisabled = freeDisabled,
                        quotaNoticeMessage = if (quotaHit || freeDisabled) clearMessage else null,
                        aiErrorMessage = if (quotaHit || freeDisabled) null else clearMessage
                    )
                }
                return@launch
            }

            val finalReply = fullReplyBuilder.toString().trim()
            val activeLang = userProfile?.resolvedLanguage ?: settings.language
            val modeLabel = buildString {
                append(if (isVoiceTurn) "Gemini Voice" else "Gemini 2.5")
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

            // 4. Natural spoken playback for fallback voice sessions + continuous listening handoff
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

            // 5. Post-turn selective memory extraction & Supabase-confirmed persistence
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
     * - Never reports a memory as saved unless Supabase PostgreSQL returns `Result.success`.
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
                // On database failure: intentionally DO NOT claim the memory was saved.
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

    fun dismissQuotaNotice() {
        _uiState.update {
            it.copy(
                isQuotaExhausted = false,
                isFreeTierDisabled = false,
                quotaNoticeMessage = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeGenerationJob?.cancel()
        activeLiveSessionJob?.cancel()
        activeTranscriptionJob?.cancel()
        activeMemorySaveJob?.cancel()
        audioRecorder?.cancelRecording()
        liveVoiceClient?.release()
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
                val container = SupabaseClientProvider.get(appContext)
                val memoryManager = MemoryManager(container.userRepository, container.memoryRepository)
                val retriever = MemoryContextRetriever(container.memoryRepository)
                val aiClient = container.createMultiProviderAiClient(authenticatedUser.uid)
                val voiceController = AndroidVeltrixVoiceController(appContext)
                val liveVoiceClient = DirectGeminiLiveVoiceClient(appContext, container.httpClient)
                val audioRecorder = AndroidAudioRecorder(appContext)
                return VeltrixAiConversationViewModel(
                    aiClient = aiClient,
                    memoryContextRetriever = retriever,
                    memoryManager = memoryManager,
                    authenticatedUser = authenticatedUser,
                    voiceController = voiceController,
                    liveVoiceClient = liveVoiceClient,
                    audioRecorder = audioRecorder
                ) as T
            }
        }
    }
}
