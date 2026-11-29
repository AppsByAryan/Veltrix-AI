package com.example.core.supabase

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AuthenticatedUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.supabaseSessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "veltrix_supabase_session"
)

data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val user: AuthenticatedUser
) {
    fun isExpiredOrExpiringSoon(nowEpochSec: Long = System.currentTimeMillis() / 1000L, leewaySec: Long = 60L): Boolean =
        expiresAtEpochSec <= nowEpochSec + leewaySec
}

sealed interface SessionLoadState {
    data object Loading : SessionLoadState
    data object SignedOut : SessionLoadState
    data class SignedIn(val session: SupabaseSession) : SessionLoadState
}

/**
 * Private DataStore-backed session store for Supabase Auth tokens and user identity.
 * Uses app-private storage (excluded from cloud backup via backup_rules.xml / data_extraction_rules.xml).
 */
class SupabaseSessionStore(context: Context) {

    private val dataStore = context.applicationContext.supabaseSessionDataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _sessionState = MutableStateFlow<SessionLoadState>(SessionLoadState.Loading)
    val sessionState: StateFlow<SessionLoadState> = _sessionState.asStateFlow()

    val currentSession: SupabaseSession?
        get() = (_sessionState.value as? SessionLoadState.SignedIn)?.session

    val currentUser: AuthenticatedUser?
        get() = currentSession?.user

    init {
        scope.launch {
            restoreFromDisk()
        }
    }

    suspend fun awaitInitialLoad(): SupabaseSession? {
        if (_sessionState.value is SessionLoadState.Loading) {
            restoreFromDisk()
        }
        return currentSession
    }

    private suspend fun restoreFromDisk() {
        mutex.withLock {
            if (_sessionState.value !is SessionLoadState.Loading) return
            val prefs = runCatching { dataStore.data.first() }.getOrNull()
            val accessToken = prefs?.get(KEY_ACCESS_TOKEN)?.takeIf { it.isNotBlank() }
            val refreshToken = prefs?.get(KEY_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
            val uid = prefs?.get(KEY_USER_ID)?.takeIf { it.isNotBlank() }
            if (accessToken != null && refreshToken != null && uid != null) {
                val session = SupabaseSession(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    expiresAtEpochSec = prefs[KEY_EXPIRES_AT] ?: 0L,
                    user = AuthenticatedUser(
                        uid = uid,
                        displayName = prefs[KEY_DISPLAY_NAME],
                        email = prefs[KEY_EMAIL],
                        photoUrl = prefs[KEY_PHOTO_URL],
                        isEmailVerified = prefs[KEY_EMAIL_VERIFIED] ?: true,
                        providerId = prefs[KEY_PROVIDER_ID] ?: "email_otp"
                    )
                )
                _sessionState.value = SessionLoadState.SignedIn(session)
            } else {
                _sessionState.value = SessionLoadState.SignedOut
            }
        }
    }

    suspend fun saveSession(session: SupabaseSession) {
        withContext(NonCancellable + Dispatchers.IO) {
            mutex.withLock {
                dataStore.edit { prefs ->
                    prefs[KEY_ACCESS_TOKEN] = session.accessToken
                    prefs[KEY_REFRESH_TOKEN] = session.refreshToken
                    prefs[KEY_EXPIRES_AT] = session.expiresAtEpochSec
                    prefs[KEY_USER_ID] = session.user.uid
                    if (session.user.displayName != null) {
                        prefs[KEY_DISPLAY_NAME] = session.user.displayName
                    } else {
                        prefs.remove(KEY_DISPLAY_NAME)
                    }
                    if (session.user.email != null) {
                        prefs[KEY_EMAIL] = session.user.email
                    } else {
                        prefs.remove(KEY_EMAIL)
                    }
                    if (session.user.photoUrl != null) {
                        prefs[KEY_PHOTO_URL] = session.user.photoUrl
                    } else {
                        prefs.remove(KEY_PHOTO_URL)
                    }
                    prefs[KEY_EMAIL_VERIFIED] = session.user.isEmailVerified
                    prefs[KEY_PROVIDER_ID] = session.user.providerId
                }
                _sessionState.value = SessionLoadState.SignedIn(session)
            }
        }
    }

    suspend fun clearSession() {
        withContext(NonCancellable + Dispatchers.IO) {
            mutex.withLock {
                runCatching { dataStore.edit { it.clear() } }
                _sessionState.value = SessionLoadState.SignedOut
            }
        }
    }

    companion object {
        private val KEY_ACCESS_TOKEN = stringPreferencesKey("access_token")
        private val KEY_REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        private val KEY_EXPIRES_AT = longPreferencesKey("expires_at_epoch_sec")
        private val KEY_USER_ID = stringPreferencesKey("user_id")
        private val KEY_DISPLAY_NAME = stringPreferencesKey("display_name")
        private val KEY_EMAIL = stringPreferencesKey("email")
        private val KEY_PHOTO_URL = stringPreferencesKey("photo_url")
        private val KEY_EMAIL_VERIFIED = booleanPreferencesKey("email_verified")
        private val KEY_PROVIDER_ID = stringPreferencesKey("provider_id")
    }
}
