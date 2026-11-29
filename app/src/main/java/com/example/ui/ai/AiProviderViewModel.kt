package com.example.ui.ai

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.MultiProviderAiClient
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.security.ByokKeyVault
import com.example.core.supabase.SupabaseClientProvider
import com.example.data.ai.AiProviderPreferencesRepository
import com.example.domain.model.AiAccessMode
import com.example.domain.model.AiModelCatalog
import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.FreeTierQuotaSnapshot
import com.example.domain.model.KeyValidationResult
import com.example.domain.model.UserAiPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AiProviderSettingsUiState(
    val isLoading: Boolean = true,
    val preferences: UserAiPreferences = UserAiPreferences(),
    val quotaSnapshot: FreeTierQuotaSnapshot? = null,
    val isLoadingQuota: Boolean = false,
    val quotaLoadError: String? = null,
    val configuredKeyHints: Map<AiProvider, String> = emptyMap(),
    val draftApiKeyInput: String = "",
    val isValidatingKey: Boolean = false,
    val lastKeyValidation: KeyValidationResult? = null,
    val pendingModeSwitchTarget: AiAccessMode? = null,
    val showPostLoginAccessChoice: Boolean = false,
    val activeOnboardingNoticeMode: AiAccessMode? = null,
    val isNoticeRevisitFromSettings: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val hasUnsavedKeyDraft: Boolean
        get() = draftApiKeyInput.isNotBlank()

    val selectedProviderHasSavedKey: Boolean
        get() = configuredKeyHints.containsKey(preferences.selectedProvider)

    val activeModelSpec: AiModelSpec
        get() = preferences.resolvedModel

    val activeModeSummaryLabel: String
        get() = when (preferences.accessMode) {
            AiAccessMode.FREE_TIER -> "Free Tier • ${activeModelSpec.displayName}"
            AiAccessMode.BYOK -> "BYOK • ${preferences.selectedProvider.displayName} • ${activeModelSpec.displayName}"
        }
}

/**
 * UID-scoped coordinator for VELTRIX's Multi-Provider & Zero-Budget AI system:
 * - Post-login access choice (Option A: Free Tier vs Option B: BYOK) and one-time onboarding notices
 * - Mode switching (Free Tier <-> BYOK) with confirmation dialog if unsaved API key edits exist
 * - Provider & model selection with strict Free Tier paid-model blocking
 * - Local Android Keystore AES-256-GCM BYOK key validation, storage, update, and deletion
 * - Live Free Tier daily/monthly quota and emergency kill switch inspection
 */
class AiProviderViewModel(
    private val userUid: String,
    private val preferencesRepository: AiProviderPreferencesRepository,
    private val keyVault: ByokKeyVault,
    private val aiClient: MultiProviderAiClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiProviderSettingsUiState())
    val uiState: StateFlow<AiProviderSettingsUiState> = _uiState.asStateFlow()

    init {
        loadInitialState()
    }

    fun loadInitialState() {
        viewModelScope.launch {
            val localPrefs = preferencesRepository.getPreferences(userUid)
            val keyHints = keyVault.observeConfiguredKeys(userUid).first()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    preferences = localPrefs,
                    configuredKeyHints = keyHints,
                    showPostLoginAccessChoice = !localPrefs.hasCompletedAiAccessChoice
                )
            }

            // Hydrate cross-device non-secret AI preferences from Supabase (never overwrites local BYOK keys)
            val syncedPrefs = preferencesRepository.syncFromCloud(userUid)
            _uiState.update { state ->
                state.copy(
                    preferences = syncedPrefs,
                    showPostLoginAccessChoice = !syncedPrefs.hasCompletedAiAccessChoice &&
                        state.activeOnboardingNoticeMode == null
                )
            }

            refreshFreeTierQuota()
        }
    }

    fun refreshFreeTierQuota() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingQuota = true, quotaLoadError = null) }
            aiClient.fetchFreeTierQuota()
                .onSuccess { snapshot ->
                    _uiState.update {
                        it.copy(
                            isLoadingQuota = false,
                            quotaSnapshot = snapshot,
                            quotaLoadError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingQuota = false,
                            quotaLoadError = err.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                                ?: "Unable to fetch Free Tier quota status right now."
                        )
                    }
                }
        }
    }

    /**
     * Triggered when the user selects Option A (Free Tier) or Option B (BYOK) on the post-login
     * access choice dialog. Saves their mode and presents the exact required notice once.
     */
    fun choosePostLoginAccessOption(mode: AiAccessMode) {
        viewModelScope.launch {
            val current = _uiState.value.preferences
            val nextProvider = if (mode == AiAccessMode.FREE_TIER) AiProvider.GEMINI else current.selectedProvider
            val nextModel = AiModelCatalog.defaultModelFor(mode, nextProvider)
            val updated = current.copy(
                accessMode = mode,
                selectedProvider = nextProvider,
                selectedModelId = nextModel.id,
                hasCompletedAiAccessChoice = true
            )
            preferencesRepository.savePreferences(userUid, updated)

            val shouldShowNotice = when (mode) {
                AiAccessMode.FREE_TIER -> !updated.freeTierNoticeAcknowledged
                AiAccessMode.BYOK -> !updated.byokNoticeAcknowledged
            }
            _uiState.update {
                it.copy(
                    preferences = updated,
                    showPostLoginAccessChoice = false,
                    activeOnboardingNoticeMode = if (shouldShowNotice) mode else null,
                    isNoticeRevisitFromSettings = false
                )
            }
            if (mode == AiAccessMode.FREE_TIER) {
                refreshFreeTierQuota()
            }
        }
    }

    /**
     * Triggered when the user taps Continue on either the Free Tier or BYOK onboarding notice.
     * Persists acknowledgement so the notice is not shown repeatedly on subsequent sessions.
     */
    fun acknowledgeOnboardingNotice() {
        val activeMode = _uiState.value.activeOnboardingNoticeMode ?: return
        val wasRevisit = _uiState.value.isNoticeRevisitFromSettings
        _uiState.update {
            it.copy(
                activeOnboardingNoticeMode = null,
                isNoticeRevisitFromSettings = false
            )
        }
        if (wasRevisit) return

        viewModelScope.launch {
            val current = _uiState.value.preferences
            val updated = when (activeMode) {
                AiAccessMode.FREE_TIER -> current.copy(
                    hasCompletedAiAccessChoice = true,
                    freeTierNoticeAcknowledged = true
                )
                AiAccessMode.BYOK -> current.copy(
                    hasCompletedAiAccessChoice = true,
                    byokNoticeAcknowledged = true
                )
            }
            preferencesRepository.savePreferences(userUid, updated)
            _uiState.update { it.copy(preferences = updated) }
        }
    }

    /**
     * Allows users to revisit either the Free Tier or BYOK onboarding notice from Settings anytime.
     */
    fun reopenInfoNotice(mode: AiAccessMode) {
        _uiState.update {
            it.copy(
                activeOnboardingNoticeMode = mode,
                isNoticeRevisitFromSettings = true
            )
        }
    }

    /**
     * Switches between Free Tier and BYOK. If the user has an unsaved API key typed in the
     * input field, prompts for confirmation before discarding the draft.
     */
    fun requestAccessModeSwitch(targetMode: AiAccessMode) {
        val state = _uiState.value
        if (state.preferences.accessMode == targetMode) return
        if (state.hasUnsavedKeyDraft) {
            _uiState.update { it.copy(pendingModeSwitchTarget = targetMode) }
            return
        }
        applyAccessModeSwitch(targetMode)
    }

    fun confirmPendingModeSwitch() {
        val target = _uiState.value.pendingModeSwitchTarget ?: return
        _uiState.update {
            it.copy(
                pendingModeSwitchTarget = null,
                draftApiKeyInput = "",
                lastKeyValidation = null
            )
        }
        applyAccessModeSwitch(target)
    }

    fun cancelPendingModeSwitch() {
        _uiState.update { it.copy(pendingModeSwitchTarget = null) }
    }

    private fun applyAccessModeSwitch(targetMode: AiAccessMode) {
        viewModelScope.launch {
            val current = _uiState.value.preferences
            val targetProvider = if (targetMode == AiAccessMode.FREE_TIER) {
                AiProvider.GEMINI
            } else {
                current.selectedProvider
            }
            val targetModel = AiModelCatalog.defaultModelFor(targetMode, targetProvider)
            val updated = current.copy(
                accessMode = targetMode,
                selectedProvider = targetProvider,
                selectedModelId = targetModel.id,
                hasCompletedAiAccessChoice = true
            )
            preferencesRepository.savePreferences(userUid, updated)

            val shouldShowFirstTimeNotice = when (targetMode) {
                AiAccessMode.FREE_TIER -> !updated.freeTierNoticeAcknowledged
                AiAccessMode.BYOK -> !updated.byokNoticeAcknowledged
            }

            _uiState.update {
                it.copy(
                    preferences = updated,
                    activeOnboardingNoticeMode = if (shouldShowFirstTimeNotice) targetMode else it.activeOnboardingNoticeMode,
                    isNoticeRevisitFromSettings = false,
                    errorMessage = null,
                    statusMessage = when (targetMode) {
                        AiAccessMode.FREE_TIER -> "Switched to VELTRIX Free Tier (${targetModel.displayName})."
                        AiAccessMode.BYOK -> "Switched to Bring Your Own API Key (${targetProvider.displayName})."
                    }
                )
            }
            if (targetMode == AiAccessMode.FREE_TIER) {
                refreshFreeTierQuota()
            }
        }
    }

    fun selectProvider(provider: AiProvider) {
        val current = _uiState.value.preferences
        if (current.accessMode == AiAccessMode.FREE_TIER && provider != AiProvider.GEMINI) {
            _uiState.update {
                it.copy(
                    errorMessage = "${provider.displayName} requires Bring Your Own API Key (BYOK). Switch to BYOK mode above to connect your ${provider.displayName} key.",
                    statusMessage = null
                )
            }
            return
        }

        viewModelScope.launch {
            val defaultModel = AiModelCatalog.defaultModelFor(current.accessMode, provider)
            val updated = current.copy(
                selectedProvider = provider,
                selectedModelId = defaultModel.id
            )
            preferencesRepository.savePreferences(userUid, updated)
            _uiState.update {
                it.copy(
                    preferences = updated,
                    draftApiKeyInput = "",
                    lastKeyValidation = null,
                    errorMessage = null,
                    statusMessage = "Selected ${provider.displayName} • ${defaultModel.displayName}."
                )
            }
        }
    }

    fun selectModel(model: AiModelSpec) {
        val current = _uiState.value.preferences
        if (current.accessMode == AiAccessMode.FREE_TIER && !model.isAllowedInVeltrixFreeTier) {
            _uiState.update {
                it.copy(
                    errorMessage = "${model.displayName} is blocked in VELTRIX Free Tier to protect against paid billing. Switch to BYOK mode to use it with your own API key.",
                    statusMessage = null
                )
            }
            return
        }

        viewModelScope.launch {
            val updated = current.copy(
                selectedProvider = model.provider,
                selectedModelId = model.id
            )
            preferencesRepository.savePreferences(userUid, updated)
            _uiState.update {
                it.copy(
                    preferences = updated,
                    errorMessage = null,
                    statusMessage = "Active model set to ${model.displayName} (${model.provider.displayName})."
                )
            }
        }
    }

    fun onDraftApiKeyChanged(newKey: String) {
        _uiState.update {
            it.copy(
                draftApiKeyInput = newKey,
                lastKeyValidation = null,
                errorMessage = null
            )
        }
    }

    /**
     * Validates the user's API key directly against the chosen provider before encrypting and
     * storing it locally in Android Keystore AES-256-GCM. Never persists invalid keys or sends
     * any key to VELTRIX's Supabase backend.
     */
    fun validateAndSaveByokKey() {
        val state = _uiState.value
        val provider = state.preferences.selectedProvider
        val rawKey = state.draftApiKeyInput.trim()

        if (rawKey.isEmpty()) {
            _uiState.update {
                it.copy(errorMessage = "Enter your ${provider.displayName} API key first.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isValidatingKey = true,
                    lastKeyValidation = null,
                    errorMessage = null,
                    statusMessage = null
                )
            }

            val validation = aiClient.validateByokKey(provider, rawKey)
            when (validation) {
                is KeyValidationResult.Valid -> {
                    val saveResult = runCatching {
                        keyVault.saveApiKey(userUid, provider, rawKey)
                        ByokKeyVault.maskKeyForDisplay(rawKey)
                    }
                    saveResult.onSuccess { maskedHint ->
                        VeltrixDiagnostics.logAuth(
                            event = "byok_key_saved_encrypted",
                            uid = userUid,
                            details = "provider=${provider.id}"
                        )
                        val refreshedHints = keyVault.observeConfiguredKeys(userUid).first()
                        _uiState.update {
                            it.copy(
                                isValidatingKey = false,
                                draftApiKeyInput = "",
                                configuredKeyHints = refreshedHints,
                                lastKeyValidation = validation,
                                errorMessage = null,
                                statusMessage = "${provider.displayName} key validated and encrypted locally ($maskedHint)."
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isValidatingKey = false,
                                errorMessage = err.localizedMessage
                                    ?: "Unable to encrypt API key on this device."
                            )
                        }
                    }
                }

                is KeyValidationResult.Invalid -> {
                    VeltrixDiagnostics.logAuth(
                        event = "byok_key_validation_rejected",
                        uid = userUid,
                        details = "provider=${provider.id} revoked=${validation.isRevokedOrExpired}",
                        isError = true
                    )
                    _uiState.update {
                        it.copy(
                            isValidatingKey = false,
                            lastKeyValidation = validation,
                            errorMessage = validation.reason,
                            statusMessage = null
                        )
                    }
                }

                is KeyValidationResult.NetworkOrOutage -> {
                    _uiState.update {
                        it.copy(
                            isValidatingKey = false,
                            lastKeyValidation = validation,
                            errorMessage = validation.reason,
                            statusMessage = null
                        )
                    }
                }
            }
        }
    }

    fun deleteByokKey(provider: AiProvider) {
        viewModelScope.launch {
            runCatching { keyVault.deleteApiKey(userUid, provider) }
                .onSuccess {
                    val refreshedHints = keyVault.observeConfiguredKeys(userUid).first()
                    _uiState.update {
                        it.copy(
                            configuredKeyHints = refreshedHints,
                            draftApiKeyInput = "",
                            lastKeyValidation = null,
                            errorMessage = null,
                            statusMessage = "${provider.displayName} API key permanently deleted from this device."
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            errorMessage = err.localizedMessage
                                ?: "Failed to delete stored API key."
                        )
                    }
                }
        }
    }

    fun dismissMessages() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    companion object {
        fun provideFactory(
            context: Context,
            userUid: String
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val container = SupabaseClientProvider.get(context.applicationContext)
                return AiProviderViewModel(
                    userUid = userUid,
                    preferencesRepository = container.aiProviderPreferencesRepository,
                    keyVault = container.byokKeyVault,
                    aiClient = container.createMultiProviderAiClient(userUid)
                ) as T
            }
        }
    }
}
