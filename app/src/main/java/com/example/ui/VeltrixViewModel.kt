package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.device.DeviceCompatibilityInspector
import com.example.data.preferences.VeltrixPreferencesRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.ArchitectureModuleStatus
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.ConversationEntry
import com.example.domain.model.DeviceCapabilitySnapshot
import com.example.domain.model.OrbState
import com.example.domain.model.ThemePreference
import com.example.domain.model.VeltrixUserSettings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VeltrixUiState(
    val orbState: OrbState = OrbState.IDLE,
    val isLiveSessionActive: Boolean = false,
    val isMicrophoneMuted: Boolean = false,
    val textInput: String = "",
    val greetingTitle: String = "Good Morning",
    val deviceSnapshot: DeviceCapabilitySnapshot? = null,
    val architectureModules: List<ArchitectureModuleStatus> = emptyList(),
    val recentConversations: List<ConversationEntry> = emptyList(),
    val statusBannerMessage: String? = null
)

class VeltrixViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesRepository = VeltrixPreferencesRepository(application)
    private val deviceInspector = DeviceCompatibilityInspector(application)

    val userSettings: StateFlow<VeltrixUserSettings> = preferencesRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = VeltrixUserSettings()
        )

    private val _uiState = MutableStateFlow(
        VeltrixUiState(
            greetingTitle = computeTimeOfDayGreeting(),
            deviceSnapshot = deviceInspector.inspectDevice(),
            architectureModules = deviceInspector.getPhaseArchitectureRegistry(),
            recentConversations = initialFoundationConversations(deviceInspector.inspectDevice())
        )
    )
    val uiState: StateFlow<VeltrixUiState> = _uiState.asStateFlow()

    private var sessionCycleJob: Job? = null

    fun refreshDeviceIntelligence() {
        val snapshot = deviceInspector.inspectDevice()
        _uiState.update { state ->
            state.copy(
                greetingTitle = computeTimeOfDayGreeting(),
                deviceSnapshot = snapshot
            )
        }
    }

    fun setOrbState(newState: OrbState) {
        sessionCycleJob?.cancel()
        _uiState.update { state ->
            state.copy(
                orbState = newState,
                isLiveSessionActive = newState == OrbState.LISTENING ||
                    newState == OrbState.THINKING ||
                    newState == OrbState.SPEAKING
            )
        }
    }

    fun toggleVoicePreviewSession(hasMicPermission: Boolean) {
        val current = _uiState.value
        if (current.isLiveSessionActive) {
            sessionCycleJob?.cancel()
            _uiState.update {
                it.copy(
                    orbState = OrbState.IDLE,
                    isLiveSessionActive = false,
                    statusBannerMessage = "Voice preview session ended • Engine returned to Standby."
                )
            }
            return
        }

        if (!hasMicPermission) {
            _uiState.update {
                it.copy(
                    orbState = OrbState.ERROR,
                    isLiveSessionActive = false,
                    statusBannerMessage = "Microphone permission is required for live voice input. Please grant RECORD_AUDIO or use the Orb State Inspector."
                )
            }
            return
        }

        refreshDeviceIntelligence()
        _uiState.update {
            it.copy(
                orbState = OrbState.LISTENING,
                isLiveSessionActive = true,
                statusBannerMessage = "Phase 1 Audio Pipeline Active • Demonstrating Listening → Thinking → Speaking state transitions (Gemini Live WebSocket staged for Phase 2)."
            )
        }
    }

    fun toggleMute() {
        _uiState.update { state ->
            val nextMute = !state.isMicrophoneMuted
            state.copy(
                isMicrophoneMuted = nextMute,
                statusBannerMessage = if (nextMute) "Microphone muted" else "Microphone unmuted"
            )
        }
    }

    fun onTextInputChanged(newText: String) {
        _uiState.update { it.copy(textInput = newText) }
    }

    fun submitTextPrompt(promptOverride: String? = null) {
        val rawPrompt = (promptOverride ?: _uiState.value.textInput).trim()
        if (rawPrompt.isEmpty()) return

        val settings = userSettings.value
        val snapshot = _uiState.value.deviceSnapshot ?: deviceInspector.inspectDevice()
        val safetyLevel = classifyActionSafety(rawPrompt)

        sessionCycleJob?.cancel()
        sessionCycleJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    textInput = if (promptOverride == null) "" else it.textInput,
                    orbState = OrbState.THINKING,
                    isLiveSessionActive = true
                )
            }
            delay(320)

            val responseText = buildFoundationResponse(
                prompt = rawPrompt,
                safetyLevel = safetyLevel,
                snapshot = snapshot,
                settings = settings
            )

            val newEntry = ConversationEntry(
                id = UUID.randomUUID().toString(),
                title = summarizeTitle(rawPrompt),
                userPrompt = rawPrompt,
                assistantResponse = responseText,
                timestampLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()),
                language = settings.language,
                safetyClassification = safetyLevel,
                modeTag = when {
                    settings.schoolModeRestricted -> "School Guard"
                    settings.educationModeEnabled -> "Education Coach"
                    else -> "Phase 1 Foundation"
                }
            )

            _uiState.update { state ->
                state.copy(
                    orbState = OrbState.SPEAKING,
                    recentConversations = listOf(newEntry) + state.recentConversations
                )
            }
            delay(900)
            _uiState.update { state ->
                state.copy(
                    orbState = OrbState.IDLE,
                    isLiveSessionActive = false
                )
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
                statusBannerMessage = "All local conversation history cleared."
            )
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    // Settings actions backed by DataStore
    fun completeOnboarding() {
        viewModelScope.launch { preferencesRepository.setOnboardingCompleted(true) }
    }

    fun updateThemePreference(theme: ThemePreference) {
        viewModelScope.launch { preferencesRepository.setThemePreference(theme) }
    }

    fun updateLanguage(language: AssistantLanguage) {
        viewModelScope.launch { preferencesRepository.setLanguage(language) }
    }

    fun updateContinuousListening(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setContinuousListening(enabled) }
    }

    fun updateVoiceInterruption(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setVoiceInterruption(enabled) }
    }

    fun updateSpeechRate(rate: Float) {
        viewModelScope.launch { preferencesRepository.setSpeechRate(rate) }
    }

    fun updateRequireActionConfirmation(required: Boolean) {
        viewModelScope.launch { preferencesRepository.setRequireActionConfirmation(required) }
    }

    fun updateEducationMode(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setEducationMode(enabled) }
    }

    fun updateSchoolModeRestricted(restricted: Boolean) {
        viewModelScope.launch { preferencesRepository.setSchoolModeRestricted(restricted) }
    }

    fun updateMinimalDiagnostics(minimal: Boolean) {
        viewModelScope.launch { preferencesRepository.setMinimalDiagnostics(minimal) }
    }

    fun resetAllPreferences() {
        viewModelScope.launch {
            preferencesRepository.resetAllPreferences()
            _uiState.update {
                it.copy(statusBannerMessage = "All preferences reset to Phase 1 secure defaults.")
            }
        }
    }

    private fun classifyActionSafety(prompt: String): ActionSafetyLevel {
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

    private fun buildFoundationResponse(
        prompt: String,
        safetyLevel: ActionSafetyLevel,
        snapshot: DeviceCapabilitySnapshot,
        settings: VeltrixUserSettings
    ): String {
        return when (safetyLevel) {
            ActionSafetyLevel.NEVER_AUTONOMOUS ->
                "SECURITY POLICY BLOCK: VELTRIX never autonomously executes payments, purchases, data deletion, credential reading, or security bypasses. This request was intercepted by the Action Safety Guard."

            ActionSafetyLevel.REQUIRES_CONFIRMATION ->
                "CONFIRMATION GATE (${safetyLevel.title}): Your request involves modifying state or sending external data on ${snapshot.manufacturer} ${snapshot.model} (Android ${snapshot.androidRelease}). In Phase 5 Action Engine, this action requires explicit user confirmation and post-action verification before execution."

            ActionSafetyLevel.LOW_RISK -> {
                val langNote = when (settings.language) {
                    AssistantLanguage.ENGLISH -> "Evaluated in English mode."
                    AssistantLanguage.HINDI -> "हिन्दी मोड में विश्लेषित।"
                    AssistantLanguage.HINGLISH -> "Hinglish mode mein evaluate kiya gaya."
                }
                "Phase 1 Foundation Router [${safetyLevel.title}]: Detected ${snapshot.manufacturer} ${snapshot.model} running ${snapshot.oemProfile.customOsName} (API ${snapshot.sdkInt}, ${snapshot.availableRamMb} MB free RAM). $langNote Ready for Phase 2 Gemini Live attachment."
            }
        }
    }

    private fun summarizeTitle(prompt: String): String {
        val words = prompt.split(Regex("\\s+")).take(5).joinToString(" ")
        return if (prompt.length > words.length) "$words…" else words
    }

    private fun computeTimeOfDayGreeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 5..11 -> "Good Morning"
            in 12..16 -> "Good Afternoon"
            in 17..21 -> "Good Evening"
            else -> "Good Evening"
        }
    }

    private fun initialFoundationConversations(
        snapshot: DeviceCapabilitySnapshot
    ): List<ConversationEntry> = listOf(
        ConversationEntry(
            id = "seed-1",
            title = "Device Capability Diagnostic",
            userPrompt = "Inspect my device hardware and Android compatibility.",
            assistantResponse = "Detected ${snapshot.manufacturer} ${snapshot.model} on Android ${snapshot.androidRelease} (SDK ${snapshot.sdkInt}). Display: ${snapshot.screenWidthPx}×${snapshot.screenHeightPx}px (${snapshot.densityDpi} dpi). OEM Profile: ${snapshot.oemProfile.customOsName}. MediaProjection & Accessibility APIs supported.",
            timestampLabel = "Ready",
            language = AssistantLanguage.ENGLISH,
            safetyClassification = ActionSafetyLevel.LOW_RISK,
            modeTag = "Device Intelligence"
        ),
        ConversationEntry(
            id = "seed-2",
            title = "Action Safety Policy Verification",
            userPrompt = "How does VELTRIX verify actions before modifying settings?",
            assistantResponse = "Every tool call passes through a 3-tier safety classifier: Low Risk (navigation/reading), Explicit Confirmation (messages/settings), and Never Autonomous (payments, credentials, data deletion). Post-action verification checks UI state before reporting success.",
            timestampLabel = "Verified",
            language = AssistantLanguage.ENGLISH,
            safetyClassification = ActionSafetyLevel.REQUIRES_CONFIRMATION,
            modeTag = "Safety Guard"
        )
    )
}
