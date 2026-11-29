package com.example.core.supabase

import android.content.Context
import com.example.data.auth.AuthRepository
import com.example.data.auth.EmailAuthRepository
import com.example.data.auth.SupabaseAuthRepository
import com.example.data.auth.SupabaseEmailAuthRepository
import com.example.data.conversations.ConversationRepository
import com.example.data.conversations.SupabaseConversationRepository
import com.example.data.memory.MemoryRepository
import com.example.data.memory.SupabaseMemoryRepository
import com.example.data.preferences.SupabaseSettingsRepository
import com.example.data.user.SupabaseUserAppDataRepository
import com.example.data.user.SupabaseUserRepository
import com.example.data.user.UserAppDataRepository
import com.example.data.user.UserRepository

/**
 * Process-scoped dependency container sharing a single SupabaseSessionStore, SupabaseHttpClient,
 * and reactive per-user repository caches across all ViewModels.
 *
 * Clearing account caches on sign-out or account switch prevents stale user data from bleeding
 * across accounts.
 */
object SupabaseClientProvider {

    @Volatile
    private var instance: SupabaseAppContainer? = null

    fun get(context: Context): SupabaseAppContainer {
        return instance ?: synchronized(this) {
            instance ?: SupabaseAppContainer(context.applicationContext).also { instance = it }
        }
    }

    internal fun resetForTesting() {
        synchronized(this) {
            instance = null
        }
    }
}

class SupabaseAppContainer(context: Context) {
    val config: SupabaseConfig = SupabaseConfig.fromBuildConfig()
    val sessionStore: SupabaseSessionStore = SupabaseSessionStore(context)
    val httpClient: SupabaseHttpClient = SupabaseHttpClient(config, sessionStore)

    private val supabaseUserRepository = SupabaseUserRepository(httpClient)
    private val supabaseUserAppDataRepository = SupabaseUserAppDataRepository(httpClient)
    private val supabaseMemoryRepository = SupabaseMemoryRepository(httpClient)
    private val supabaseConversationRepository = SupabaseConversationRepository(httpClient)

    val userRepository: UserRepository = supabaseUserRepository
    val userAppDataRepository: UserAppDataRepository = supabaseUserAppDataRepository
    val memoryRepository: MemoryRepository = supabaseMemoryRepository
    val conversationRepository: ConversationRepository = supabaseConversationRepository
    val settingsRepository: SupabaseSettingsRepository = SupabaseSettingsRepository(httpClient)
    val authRepository: AuthRepository = SupabaseAuthRepository(
        sessionStore = sessionStore,
        httpClient = httpClient,
        onClearLocalCaches = { clearAccountCaches() }
    )
    val emailAuthRepository: EmailAuthRepository = SupabaseEmailAuthRepository(
        httpClient = httpClient,
        sessionStore = sessionStore,
        onClearLocalCaches = { clearAccountCaches() }
    )

    fun clearAccountCaches() {
        supabaseUserRepository.clearCache()
        supabaseUserAppDataRepository.clearCache()
        supabaseMemoryRepository.clearCache()
        supabaseConversationRepository.clearCache()
    }
}
