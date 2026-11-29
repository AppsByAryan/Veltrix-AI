package com.example.data.user

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseOperationType
import com.example.core.supabase.handleSupabaseError
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileConstraints
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Contract for UID-isolated user profile persistence and reactive observation.
 */
interface UserRepository {
    fun observeUserProfile(userId: String): Flow<UserProfile?>

    suspend fun ensureUserProfile(
        user: AuthenticatedUser,
        defaultLanguage: AssistantLanguage = AssistantLanguage.ENGLISH,
        defaultEducationMode: Boolean = false,
        defaultSchoolMode: Boolean = false
    ): Result<UserProfile>

    suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit>

    suspend fun updateAssistantPreferences(
        userId: String,
        preferredLanguage: AssistantLanguage? = null,
        responseStyle: ResponseStyle? = null,
        educationModeEnabled: Boolean? = null,
        schoolModeRestricted: Boolean? = null
    ): Result<Unit>

    suspend fun updateMemorySettings(
        userId: String,
        memoryEnabled: Boolean? = null,
        memoryInitialized: Boolean? = null
    ): Result<Unit>

    suspend fun updateHistoryRetentionPolicy(
        userId: String,
        policy: HistoryRetentionPolicy
    ): Result<Unit> = Result.success(Unit)

    suspend fun deleteUserProfile(userId: String): Result<Unit>
}

/**
 * UID-isolated Supabase PostgreSQL repository for `public.profiles` (protected by RLS `auth.uid() = id`).
 *
 * Maintains a shared per-user reactive StateFlow so profile updates propagate instantaneously
 * across Profile, Memory, Conversation History, and Settings ViewModels.
 */
class SupabaseUserRepository(
    private val httpClient: SupabaseHttpClient
) : UserRepository {

    private val cacheMutex = Mutex()
    private val profileCache = MutableStateFlow<Pair<String, UserProfile?>?>(null)

    fun clearCache() {
        profileCache.value = null
    }

    override fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val initial = fetchUserProfileRemote(userId)
        publishToCache(userId, initial)
        emitAll(
            profileCache.map { entry ->
                if (entry?.first == userId) entry.second else null
            }
        )
    }

    suspend fun getUserProfileOnce(userId: String): Result<UserProfile?> = runCatching {
        val fetched = fetchUserProfileRemote(userId)
        publishToCache(userId, fetched)
        fetched
    }

    override suspend fun ensureUserProfile(
        user: AuthenticatedUser,
        defaultLanguage: AssistantLanguage,
        defaultEducationMode: Boolean,
        defaultSchoolMode: Boolean
    ): Result<UserProfile> = runCatching {
        val existing = fetchUserProfileRemote(user.uid)
        val nowIso = SupabaseHttpClient.nowIsoUtc()

        if (existing != null) {
            val patch = JSONObject()
                .put("last_sign_in_at", nowIso)
            if (!user.email.isNullOrBlank()) {
                patch.put("email", user.email.take(UserProfileConstraints.MAX_EMAIL_LENGTH))
            }
            if (!user.photoUrl.isNullOrBlank()) {
                patch.put("photo_url", user.photoUrl.take(UserProfileConstraints.MAX_PHOTO_URL_LENGTH))
            }
            val updatedArr = httpClient.postgrestPatch(
                table = UserProfileConstraints.TABLE_PROFILES,
                queryParams = listOf("id" to "eq.${user.uid}"),
                payload = patch
            )
            val resolved = if (updatedArr.length() > 0) {
                parseProfile(updatedArr.getJSONObject(0))
            } else {
                existing.copy(lastSignInAt = System.currentTimeMillis())
            }
            publishToCache(user.uid, resolved)
            VeltrixDiagnostics.logDatabase(event = "profile_refreshed", uid = user.uid)
            return@runCatching resolved
        }

        val resolvedDisplayName = sanitizeDisplayName(
            user.displayName ?: user.email?.substringBefore("@") ?: "VELTRIX User"
        )
        val payload = JSONObject()
            .put("id", user.uid)
            .put("display_name", resolvedDisplayName)
            .put("preferred_language", defaultLanguage.name)
            .put("response_style", ResponseStyle.BALANCED.name)
            .put("account_role", UserProfileConstraints.ROLE_STANDARD)
            .put("memory_enabled", true)
            .put("memory_initialized", false)
            .put("education_mode_enabled", defaultEducationMode)
            .put("school_mode_restricted", defaultSchoolMode)
            .put("history_retention_policy", HistoryRetentionPolicy.DAYS_30.name)
            .put("last_sign_in_at", nowIso)
        if (!user.email.isNullOrBlank()) {
            payload.put("email", user.email.take(UserProfileConstraints.MAX_EMAIL_LENGTH))
        }
        if (!user.photoUrl.isNullOrBlank()) {
            payload.put("photo_url", user.photoUrl.take(UserProfileConstraints.MAX_PHOTO_URL_LENGTH))
        }

        val createdJson = httpClient.postgrestInsertOrUpsert(
            table = UserProfileConstraints.TABLE_PROFILES,
            payload = payload,
            upsert = true,
            onConflict = "id"
        )
        val created = parseProfile(createdJson)
        publishToCache(user.uid, created)
        VeltrixDiagnostics.logDatabase(event = "profile_created", uid = user.uid)
        created
    }.onFailure { err ->
        VeltrixDiagnostics.logDatabase(
            event = "profile_ensure_failed",
            uid = user.uid,
            details = err.javaClass.simpleName,
            isError = true
        )
    }

    override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> = runCatching {
        val cleaned = displayName.trim()
        require(cleaned.length in UserProfileConstraints.MIN_DISPLAY_NAME_LENGTH..UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH) {
            "Display name must be between ${UserProfileConstraints.MIN_DISPLAY_NAME_LENGTH} and ${UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH} characters."
        }
        patchProfile(userId, JSONObject().put("display_name", cleaned))
    }

    override suspend fun updateAssistantPreferences(
        userId: String,
        preferredLanguage: AssistantLanguage?,
        responseStyle: ResponseStyle?,
        educationModeEnabled: Boolean?,
        schoolModeRestricted: Boolean?
    ): Result<Unit> = runCatching {
        val payload = JSONObject()
        if (preferredLanguage != null) payload.put("preferred_language", preferredLanguage.name)
        if (responseStyle != null) payload.put("response_style", responseStyle.name)
        if (educationModeEnabled != null) payload.put("education_mode_enabled", educationModeEnabled)
        if (schoolModeRestricted != null) payload.put("school_mode_restricted", schoolModeRestricted)
        if (payload.length() > 0) {
            patchProfile(userId, payload)
        }
    }

    override suspend fun updateMemorySettings(
        userId: String,
        memoryEnabled: Boolean?,
        memoryInitialized: Boolean?
    ): Result<Unit> = runCatching {
        val payload = JSONObject()
        if (memoryEnabled != null) {
            payload.put("memory_enabled", memoryEnabled)
        }
        if (memoryInitialized != null) {
            payload.put("memory_initialized", memoryInitialized)
        }
        if (payload.length() > 0) {
            patchProfile(userId, payload)
        }
    }

    override suspend fun updateHistoryRetentionPolicy(
        userId: String,
        policy: HistoryRetentionPolicy
    ): Result<Unit> = runCatching {
        patchProfile(userId, JSONObject().put("history_retention_policy", policy.name))
    }

    override suspend fun deleteUserProfile(userId: String): Result<Unit> = runCatching {
        try {
            httpClient.postgrestDelete(
                table = UserProfileConstraints.TABLE_PROFILES,
                queryParams = listOf("id" to "eq.$userId")
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.DELETE,
                resourcePath = "profiles/$userId",
                uid = userId
            )
        }
        publishToCache(userId, null)
    }

    private suspend fun patchProfile(userId: String, payload: JSONObject) {
        val arr = try {
            httpClient.postgrestPatch(
                table = UserProfileConstraints.TABLE_PROFILES,
                queryParams = listOf("id" to "eq.$userId"),
                payload = payload
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.UPDATE,
                resourcePath = "profiles/$userId",
                uid = userId
            )
        }
        if (arr.length() > 0) {
            publishToCache(userId, parseProfile(arr.getJSONObject(0)))
        } else {
            val refreshed = fetchUserProfileRemote(userId)
            publishToCache(userId, refreshed)
        }
    }

    private suspend fun fetchUserProfileRemote(userId: String): UserProfile? {
        val rows = try {
            httpClient.postgrestGetArray(
                table = UserProfileConstraints.TABLE_PROFILES,
                queryParams = listOf(
                    "select" to "*",
                    "id" to "eq.$userId",
                    "limit" to "1"
                )
            )
        } catch (e: Exception) {
            handleSupabaseError(
                error = e,
                operation = SupabaseOperationType.GET,
                resourcePath = "profiles/$userId",
                uid = userId
            )
        }
        if (rows.length() == 0) return null
        return parseProfile(rows.getJSONObject(0))
    }

    private suspend fun publishToCache(userId: String, profile: UserProfile?) {
        cacheMutex.withLock {
            profileCache.value = userId to profile
        }
    }

    companion object {
        internal fun parseProfile(json: JSONObject): UserProfile {
            return UserProfile(
                uid = json.optString("id"),
                displayName = json.optString("display_name", "VELTRIX User"),
                email = json.optString("email").takeIf { it.isNotBlank() && it != "null" },
                photoUrl = json.optString("photo_url").takeIf { it.isNotBlank() && it != "null" },
                preferredLanguage = json.optString("preferred_language", AssistantLanguage.ENGLISH.name),
                responseStyle = json.optString("response_style", ResponseStyle.BALANCED.name),
                accountRole = json.optString("account_role", UserProfileConstraints.ROLE_STANDARD),
                memoryEnabled = json.optBoolean("memory_enabled", true),
                memoryInitialized = json.optBoolean("memory_initialized", false),
                educationModeEnabled = json.optBoolean("education_mode_enabled", false),
                schoolModeRestricted = json.optBoolean("school_mode_restricted", false),
                historyRetentionPolicy = json.optString("history_retention_policy")
                    .takeIf { it.isNotBlank() && it != "null" },
                createdAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("created_at")),
                updatedAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("updated_at")),
                lastSignInAt = SupabaseHttpClient.parseIsoTimestampMillis(json.optString("last_sign_in_at"))
            )
        }

        private fun sanitizeDisplayName(raw: String): String =
            raw.trim()
                .ifBlank { "VELTRIX User" }
                .take(UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH)
    }
}
