package com.example.ui.vision

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.FirebaseVeltrixAiClient
import com.example.core.ai.VeltrixAiClient
import com.example.core.ai.VeltrixPromptBuilder
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.memory.MemoryContextRetriever
import com.example.data.memory.FirestoreMemoryRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.MemoryItem
import com.example.domain.model.UserProfile
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.assistant.VeltrixAiConversationViewModel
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

data class CameraVisionUiState(
    val visionPrompt: String = "",
    val isAnalyzing: Boolean = false,
    val lastAnalysisText: String = "",
    val lastPromptUsed: String = "",
    val lastCapturedTimestamp: String = "",
    val lensFacingFront: Boolean = false,
    val flashEnabled: Boolean = false,
    val hasFlashUnit: Boolean = false,
    val cameraBindError: String? = null,
    val analysisError: String? = null,
    val statusNotice: String? = null
)

/**
 * UID-scoped coordinator for CameraX live preview vision analysis via Firebase AI Logic
 * (`gemini-3.8-flash`) with 3-tier Action Safety Guard and concise memory context.
 */
class CameraVisionViewModel(
    private val aiClient: VeltrixAiClient,
    private val memoryContextRetriever: MemoryContextRetriever,
    private val authenticatedUser: AuthenticatedUser
) : ViewModel() {

    private val _uiState = MutableStateFlow(CameraVisionUiState())
    val uiState: StateFlow<CameraVisionUiState> = _uiState.asStateFlow()

    private var activeAnalysisJob: Job? = null

    fun onVisionPromptChanged(value: String) {
        _uiState.update { it.copy(visionPrompt = value) }
    }

    fun toggleCameraLens() {
        _uiState.update { state ->
            val nextFront = !state.lensFacingFront
            state.copy(
                lensFacingFront = nextFront,
                flashEnabled = if (nextFront) false else state.flashEnabled,
                cameraBindError = null
            )
        }
    }

    fun toggleFlash() {
        _uiState.update { state ->
            if (!state.hasFlashUnit || state.lensFacingFront) {
                state.copy(flashEnabled = false)
            } else {
                state.copy(flashEnabled = !state.flashEnabled)
            }
        }
    }

    fun updateCameraHardwareState(hasFlashUnit: Boolean, bindError: String? = null) {
        _uiState.update { state ->
            state.copy(
                hasFlashUnit = hasFlashUnit,
                flashEnabled = if (hasFlashUnit) state.flashEnabled else false,
                cameraBindError = bindError
            )
        }
    }

    fun reportStatusNotice(message: String) {
        _uiState.update { it.copy(statusNotice = message, analysisError = null) }
    }

    fun reportAnalysisError(message: String) {
        _uiState.update { it.copy(analysisError = message, isAnalyzing = false) }
    }

    fun analyzeCapturedBitmap(
        bitmap: Bitmap,
        promptOverride: String? = null,
        userProfile: UserProfile?,
        settings: VeltrixUserSettings,
        deviceSnapshot: DeviceCapabilitySnapshot?,
        cachedMemories: List<MemoryItem>?,
        memoryEnabled: Boolean,
        onConversationRecorded: (ConversationEntry, ConversationSourceChannel) -> Unit = { _, _ -> }
    ) {
        val rawPrompt = (promptOverride ?: _uiState.value.visionPrompt).trim().ifEmpty {
            DEFAULT_VISION_PROMPT
        }

        // Enforce Tier 3 Action Safety Guard before sending frame + prompt to Gemini
        val safetyLevel = VeltrixAiConversationViewModel.classifyActionSafety(rawPrompt)
        if (safetyLevel == ActionSafetyLevel.NEVER_AUTONOMOUS) {
            val blockMsg =
                "SECURITY POLICY BLOCK: VELTRIX Vision never reads credentials/passwords/OTPs for autonomous execution or performs payments or security bypasses."
            _uiState.update {
                it.copy(
                    isAnalyzing = false,
                    lastPromptUsed = rawPrompt,
                    lastAnalysisText = blockMsg,
                    lastCapturedTimestamp = formatNow(),
                    analysisError = null,
                    statusNotice = "Action Safety Guard blocked a prohibited vision request."
                )
            }
            return
        }

        activeAnalysisJob?.cancel()
        activeAnalysisJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAnalyzing = true,
                    analysisError = null,
                    statusNotice = null,
                    lastPromptUsed = rawPrompt
                )
            }

            val memoryContext = memoryContextRetriever.retrieveRelevantContext(
                userId = authenticatedUser.uid,
                query = rawPrompt,
                memoryEnabled = memoryEnabled,
                cachedMemories = cachedMemories
            )

            val systemInstruction = VeltrixPromptBuilder.buildSystemInstruction(
                userProfile = userProfile,
                settings = settings,
                memoryContext = memoryContext,
                deviceSnapshot = deviceSnapshot,
                isVoiceSession = false
            )

            try {
                val result = aiClient.analyzeVisionImage(
                    bitmap = bitmap,
                    prompt = rawPrompt,
                    systemInstruction = systemInstruction
                )

                result
                    .onSuccess { analysisText ->
                        val timestamp = formatNow()
                        _uiState.update {
                            it.copy(
                                isAnalyzing = false,
                                lastAnalysisText = analysisText,
                                lastPromptUsed = rawPrompt,
                                lastCapturedTimestamp = timestamp,
                                analysisError = null
                            )
                        }

                        val entry = ConversationEntry(
                            id = UUID.randomUUID().toString(),
                            title = "Vision: ${rawPrompt.take(36)}",
                            userPrompt = "[CameraX Vision] $rawPrompt",
                            assistantResponse = analysisText,
                            timestampLabel = timestamp,
                            language = userProfile?.resolvedLanguage ?: settings.language,
                            safetyClassification = safetyLevel,
                            modeTag = "Gemini Vision"
                        )
                        onConversationRecorded(entry, ConversationSourceChannel.TEXT)
                    }
                    .onFailure { err ->
                        VeltrixDiagnostics.logGemini(
                            event = "vision_viewmodel_error",
                            uid = authenticatedUser.uid,
                            details = "type=${err.javaClass.simpleName} msg=${err.message}",
                            isError = true
                        )
                        _uiState.update {
                            it.copy(
                                isAnalyzing = false,
                                analysisError = err.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                                    ?: "Unable to analyse the captured frame right now. Please try again."
                            )
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(analysisError = null) }
    }

    fun dismissStatus() {
        _uiState.update { it.copy(statusNotice = null) }
    }

    fun clearAnalysis() {
        _uiState.update {
            it.copy(
                lastAnalysisText = "",
                lastPromptUsed = "",
                lastCapturedTimestamp = "",
                analysisError = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        activeAnalysisJob?.cancel()
    }

    private fun formatNow(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    companion object {
        const val DEFAULT_VISION_PROMPT =
            "Describe what you see clearly and highlight any useful text, objects, or details."

        fun provideFactory(
            context: Context,
            authenticatedUser: AuthenticatedUser
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val memoryRepository = FirestoreMemoryRepository(appContext)
                val retriever = MemoryContextRetriever(memoryRepository)
                val aiClient = FirebaseVeltrixAiClient()
                return CameraVisionViewModel(
                    aiClient = aiClient,
                    memoryContextRetriever = retriever,
                    authenticatedUser = authenticatedUser
                ) as T
            }
        }
    }
}
