package com.example.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.data.user.UserAppDataRepository
import com.example.domain.model.AiAccessMode
import com.example.domain.model.AiModelCatalog
import com.example.domain.model.AiProvider
import com.example.domain.model.UserAiPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.json.JSONObject

private val Context.aiProviderPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "veltrix_ai_provider_preferences"
)

/**
 * Persists non-secret per-user AI access mode, selected provider, selected model, and
 * onboarding acknowledgement flags in:
 * 1. Local per-UID Jetpack DataStore (instant offline boot & persistence across logout/login)
 * 2. Supabase `public.user_app_data` (`data_key = "ai_provider_settings"`) for cross-device sync
 *
 * SECURITY INVARIANT: API keys are NEVER written here. Keys live strictly in `ByokKeyVault`.
 */
interface AiProviderPreferencesRepository {
    fun observePreferences(uid: String): Flow<UserAiPreferences>
    suspend fun getPreferences(uid: String): UserAiPreferences
    suspend fun syncFromCloud(uid: String): UserAiPreferences
    suspend fun savePreferences(uid: String, preferences: UserAiPreferences): Result<Unit>
    fun clearMemoryCache()
}

class SupabaseAiProviderPreferencesRepository(
    private val context: Context,
    private val userAppDataRepository: UserAppDataRepository
) : AiProviderPreferencesRepository {

    private val inMemoryByUid = MutableStateFlow<Map<String, UserAiPreferences>>(emptyMap())

    override fun observePreferences(uid: String): Flow<UserAiPreferences> =
        context.aiProviderPrefsStore.data.map { prefs ->
            inMemoryByUid.value[uid]
                ?: prefs[prefsKey(uid)]?.let { decodePreferences(it) }
                ?: UserAiPreferences()
        }

    override suspend fun getPreferences(uid: String): UserAiPreferences {
        inMemoryByUid.value[uid]?.let { return it }
        val localRaw = context.aiProviderPrefsStore.data.first()[prefsKey(uid)]
        val resolved = localRaw?.let { decodePreferences(it) } ?: UserAiPreferences()
        inMemoryByUid.update { it + (uid to resolved) }
        return resolved
    }

    override suspend fun syncFromCloud(uid: String): UserAiPreferences {
        val local = getPreferences(uid)
        val cloudRecords = userAppDataRepository.fetchAll(uid).getOrNull() ?: return local
        val cloudRecord = cloudRecords.firstOrNull { it.dataKey == DATA_KEY_AI_SETTINGS }
            ?: return local

        val cloudPrefs = decodePreferences(cloudRecord.payloadJson)
        val merged = mergePreferences(local = local, cloud = cloudPrefs)
        persistLocal(uid, merged)
        inMemoryByUid.update { it + (uid to merged) }
        return merged
    }

    override suspend fun savePreferences(
        uid: String,
        preferences: UserAiPreferences
    ): Result<Unit> {
        val sanitized = sanitizePreferences(preferences)
        persistLocal(uid, sanitized)
        inMemoryByUid.update { it + (uid to sanitized) }

        return userAppDataRepository.upsertEntry(
            uid = uid,
            dataKey = DATA_KEY_AI_SETTINGS,
            payload = encodePreferencesJson(sanitized)
        ).map { Unit }.onFailure { err ->
            VeltrixDiagnostics.logDatabase(
                event = "ai_provider_prefs_cloud_sync_deferred",
                uid = uid,
                details = err.javaClass.simpleName
            )
        }
    }

    override fun clearMemoryCache() {
        inMemoryByUid.value = emptyMap()
    }

    private suspend fun persistLocal(uid: String, preferences: UserAiPreferences) {
        val json = encodePreferencesJson(preferences).toString()
        context.aiProviderPrefsStore.edit { store ->
            store[prefsKey(uid)] = json
        }
    }

    private fun sanitizePreferences(raw: UserAiPreferences): UserAiPreferences {
        val safeProvider = if (raw.accessMode == AiAccessMode.FREE_TIER) {
            AiProvider.GEMINI
        } else {
            raw.selectedProvider
        }
        val candidate = AiModelCatalog.findById(raw.selectedModelId)
        val safeModelId = when (raw.accessMode) {
            AiAccessMode.FREE_TIER ->
                if (candidate != null && candidate.isAllowedInVeltrixFreeTier) {
                    candidate.id
                } else {
                    AiModelCatalog.DEFAULT_FREE_MODEL_ID
                }

            AiAccessMode.BYOK ->
                if (candidate != null && candidate.provider == safeProvider) {
                    candidate.id
                } else {
                    AiModelCatalog.defaultModelFor(AiAccessMode.BYOK, safeProvider).id
                }
        }
        return raw.copy(
            selectedProvider = safeProvider,
            selectedModelId = safeModelId
        )
    }

    private fun mergePreferences(
        local: UserAiPreferences,
        cloud: UserAiPreferences
    ): UserAiPreferences = sanitizePreferences(
        cloud.copy(
            hasCompletedAiAccessChoice = cloud.hasCompletedAiAccessChoice || local.hasCompletedAiAccessChoice,
            freeTierNoticeAcknowledged = cloud.freeTierNoticeAcknowledged || local.freeTierNoticeAcknowledged,
            byokNoticeAcknowledged = cloud.byokNoticeAcknowledged || local.byokNoticeAcknowledged
        )
    )

    private fun prefsKey(uid: String) = stringPreferencesKey("ai_prefs_$uid")

    companion object {
        const val DATA_KEY_AI_SETTINGS = "ai_provider_settings"

        fun encodePreferencesJson(prefs: UserAiPreferences): JSONObject =
            JSONObject()
                .put("accessMode", prefs.accessMode.storageValue)
                .put("selectedProvider", prefs.selectedProvider.id)
                .put("selectedModelId", prefs.selectedModelId)
                .put("hasCompletedAiAccessChoice", prefs.hasCompletedAiAccessChoice)
                .put("freeTierNoticeAcknowledged", prefs.freeTierNoticeAcknowledged)
                .put("byokNoticeAcknowledged", prefs.byokNoticeAcknowledged)

        fun decodePreferences(rawJson: String): UserAiPreferences {
            val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return UserAiPreferences()
            val mode = AiAccessMode.fromStorageValue(json.optString("accessMode"))
            val provider = AiProvider.fromId(json.optString("selectedProvider"))
            val modelId = json.optString("selectedModelId", AiModelCatalog.DEFAULT_FREE_MODEL_ID)
            return UserAiPreferences(
                accessMode = mode,
                selectedProvider = provider,
                selectedModelId = modelId,
                hasCompletedAiAccessChoice = json.optBoolean("hasCompletedAiAccessChoice", false),
                freeTierNoticeAcknowledged = json.optBoolean("freeTierNoticeAcknowledged", false),
                byokNoticeAcknowledged = json.optBoolean("byokNoticeAcknowledged", false)
            )
        }
    }
}
