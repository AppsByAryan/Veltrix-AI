package com.example.data.auth

import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SessionLoadState
import com.example.core.supabase.SupabaseHttpClient
import com.example.core.supabase.SupabaseSessionStore
import com.example.core.supabase.friendlySupabaseErrorMessage
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

/**
 * Contract for VELTRIX authentication session state, sign-out, and permanent account deletion.
 */
interface AuthRepository {
    val authStateFlow: Flow<AuthState>
    val currentUser: AuthenticatedUser?
    suspend fun signOut(): AuthActionResult
    suspend fun deleteAccount(): AuthActionResult
}

/**
 * Supabase Authentication session manager.
 *
 * Manages reactive auth state backed by SupabaseSessionStore, server-side logout,
 * local cache purging on account switch/sign-out, and cascading server-side account deletion
 * via the `delete-user-account` Supabase Edge Function.
 */
class SupabaseAuthRepository(
    private val sessionStore: SupabaseSessionStore,
    private val httpClient: SupabaseHttpClient,
    private val onClearLocalCaches: () -> Unit = {}
) : AuthRepository {

    override val authStateFlow: Flow<AuthState> = sessionStore.sessionState.map { loadState ->
        when (loadState) {
            SessionLoadState.Loading -> AuthState.Loading
            SessionLoadState.SignedOut -> AuthState.Unauthenticated
            is SessionLoadState.SignedIn -> AuthState.Authenticated(loadState.session.user)
        }
    }

    override val currentUser: AuthenticatedUser?
        get() = sessionStore.currentUser

    override suspend fun signOut(): AuthActionResult {
        val uid = currentUser?.uid
        return try {
            VeltrixDiagnostics.logAuth(event = "sign_out_start", uid = uid)
            httpClient.signOutRemote()
            sessionStore.clearSession()
            onClearLocalCaches()
            VeltrixDiagnostics.logAuth(event = "sign_out_success", uid = uid)
            AuthActionResult.Success(null)
        } catch (e: Exception) {
            sessionStore.clearSession()
            onClearLocalCaches()
            VeltrixDiagnostics.logAuth(
                event = "sign_out_failed",
                uid = uid,
                details = e.javaClass.simpleName,
                isError = true
            )
            AuthActionResult.Failure(
                friendlySupabaseErrorMessage(e, "Signed out locally, but cloud logout encountered an issue.")
            )
        }
    }

    override suspend fun deleteAccount(): AuthActionResult {
        val uid = currentUser?.uid
            ?: return AuthActionResult.Failure("No signed-in user found.")

        return try {
            VeltrixDiagnostics.logAuth(event = "account_delete_start", uid = uid)
            httpClient.invokeEdgeFunctionJson(
                functionName = "delete-user-account",
                payload = JSONObject(),
                authenticated = true
            )
            sessionStore.clearSession()
            onClearLocalCaches()
            VeltrixDiagnostics.logAuth(event = "account_delete_success", uid = uid)
            AuthActionResult.Success(null)
        } catch (e: Exception) {
            VeltrixDiagnostics.logAuth(
                event = "account_delete_failed",
                uid = uid,
                details = e.javaClass.simpleName,
                isError = true
            )
            AuthActionResult.Failure(
                friendlySupabaseErrorMessage(e, "Unable to delete your account right now.")
            )
        }
    }
}
