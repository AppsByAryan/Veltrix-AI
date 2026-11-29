package com.example.data.preferences

import com.example.core.supabase.SupabaseHttpClient
import com.example.domain.model.ThemePreference
import com.example.domain.model.UserProfileConstraints
import com.example.domain.model.VeltrixUserSettings
import org.json.JSONObject

/**
 * Supabase PostgreSQL sync adapter for `public.user_settings` (RLS `auth.uid() = user_id`).
 * Complements local DataStore preferences so settings sync cleanly across signed-in devices.
 */
class SupabaseSettingsRepository(
    private val httpClient: SupabaseHttpClient
) {

    suspend fun fetchSettings(userId: String): Result<VeltrixUserSettings?> = runCatching {
        val rows = httpClient.postgrestGetArray(
            table = UserProfileConstraints.TABLE_USER_SETTINGS,
            queryParams = listOf(
                "select" to "*",
                "user_id" to "eq.$userId",
                "limit" to "1"
            )
        )
        if (rows.length() == 0) return@runCatching null
        val row = rows.getJSONObject(0)
        val theme = ThemePreference.entries.firstOrNull {
            it.name == row.optString("theme_preference")
        } ?: ThemePreference.DARK

        VeltrixUserSettings(
            themePreference = theme,
            continuousListeningEnabled = row.optBoolean("continuous_listening", true),
            voiceInterruptionEnabled = row.optBoolean("voice_interruption_enabled", true),
            speechRateMultiplier = row.optDouble("speech_rate", 1.0).toFloat().coerceIn(0.75f, 1.5f),
            requireConfirmationForActions = row.optBoolean("require_action_confirmation", true),
            minimalDiagnosticsOnly = row.optBoolean("minimal_diagnostics", true)
        )
    }

    suspend fun upsertSettings(userId: String, settings: VeltrixUserSettings): Result<Unit> =
        runCatching {
            val payload = JSONObject()
                .put("user_id", userId)
                .put("theme_preference", settings.themePreference.name)
                .put("continuous_listening", settings.continuousListeningEnabled)
                .put("voice_interruption_enabled", settings.voiceInterruptionEnabled)
                .put("speech_rate", settings.speechRateMultiplier.coerceIn(0.75f, 1.5f).toDouble())
                .put("require_action_confirmation", settings.requireConfirmationForActions)
                .put("minimal_diagnostics", settings.minimalDiagnosticsOnly)

            httpClient.postgrestInsertOrUpsert(
                table = UserProfileConstraints.TABLE_USER_SETTINGS,
                payload = payload,
                upsert = true,
                onConflict = "user_id"
            )
        }
}
