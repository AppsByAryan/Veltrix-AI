package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.ThemePreference
import com.example.domain.model.VeltrixUserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.veltrixDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "veltrix_phase1_preferences"
)

class VeltrixPreferencesRepository(private val context: Context) {

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
        val LANGUAGE = stringPreferencesKey("assistant_language")
        val CONTINUOUS_LISTENING = booleanPreferencesKey("continuous_listening")
        val VOICE_INTERRUPTION = booleanPreferencesKey("voice_interruption")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val REQUIRE_ACTION_CONFIRMATION = booleanPreferencesKey("require_action_confirmation")
        val EDUCATION_MODE = booleanPreferencesKey("education_mode")
        val SCHOOL_MODE_RESTRICTED = booleanPreferencesKey("school_mode_restricted")
        val MINIMAL_DIAGNOSTICS = booleanPreferencesKey("minimal_diagnostics")
    }

    val settingsFlow: Flow<VeltrixUserSettings> = context.veltrixDataStore.data.map { prefs ->
        val themeName = prefs[Keys.THEME_PREFERENCE] ?: ThemePreference.DARK.name
        val langName = prefs[Keys.LANGUAGE] ?: AssistantLanguage.ENGLISH.name

        VeltrixUserSettings(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            themePreference = runCatching { ThemePreference.valueOf(themeName) }
                .getOrDefault(ThemePreference.DARK),
            language = runCatching { AssistantLanguage.valueOf(langName) }
                .getOrDefault(AssistantLanguage.ENGLISH),
            continuousListeningEnabled = prefs[Keys.CONTINUOUS_LISTENING] ?: true,
            voiceInterruptionEnabled = prefs[Keys.VOICE_INTERRUPTION] ?: true,
            speechRateMultiplier = prefs[Keys.SPEECH_RATE] ?: 1.0f,
            requireConfirmationForActions = prefs[Keys.REQUIRE_ACTION_CONFIRMATION] ?: true,
            educationModeEnabled = prefs[Keys.EDUCATION_MODE] ?: false,
            schoolModeRestricted = prefs[Keys.SCHOOL_MODE_RESTRICTED] ?: false,
            minimalDiagnosticsOnly = prefs[Keys.MINIMAL_DIAGNOSTICS] ?: true
        )
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.veltrixDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        context.veltrixDataStore.edit { it[Keys.THEME_PREFERENCE] = theme.name }
    }

    suspend fun setLanguage(language: AssistantLanguage) {
        context.veltrixDataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun setContinuousListening(enabled: Boolean) {
        context.veltrixDataStore.edit { it[Keys.CONTINUOUS_LISTENING] = enabled }
    }

    suspend fun setVoiceInterruption(enabled: Boolean) {
        context.veltrixDataStore.edit { it[Keys.VOICE_INTERRUPTION] = enabled }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.veltrixDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.75f, 1.5f) }
    }

    suspend fun setRequireActionConfirmation(required: Boolean) {
        context.veltrixDataStore.edit { it[Keys.REQUIRE_ACTION_CONFIRMATION] = required }
    }

    suspend fun setEducationMode(enabled: Boolean) {
        context.veltrixDataStore.edit { it[Keys.EDUCATION_MODE] = enabled }
    }

    suspend fun setSchoolModeRestricted(restricted: Boolean) {
        context.veltrixDataStore.edit { it[Keys.SCHOOL_MODE_RESTRICTED] = restricted }
    }

    suspend fun setMinimalDiagnostics(minimal: Boolean) {
        context.veltrixDataStore.edit { it[Keys.MINIMAL_DIAGNOSTICS] = minimal }
    }

    fun memoryNoticeDismissedFlow(userId: String): Flow<Boolean> {
        val key = booleanPreferencesKey("memory_notice_dismissed_$userId")
        return context.veltrixDataStore.data.map { prefs -> prefs[key] ?: false }
    }

    suspend fun setMemoryNoticeDismissed(userId: String, dismissed: Boolean) {
        val key = booleanPreferencesKey("memory_notice_dismissed_$userId")
        context.veltrixDataStore.edit { it[key] = dismissed }
    }

    suspend fun resetAllPreferences() {
        context.veltrixDataStore.edit { prefs ->
            val onboarding = prefs[Keys.ONBOARDING_COMPLETED] ?: true
            prefs.clear()
            prefs[Keys.ONBOARDING_COMPLETED] = onboarding
        }
    }
}
