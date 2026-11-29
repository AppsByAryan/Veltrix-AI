package com.example.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.supabase.SupabaseClientProvider
import com.example.data.auth.AuthRepository
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    val authState: AuthState = AuthState.Loading,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val showDeleteAccountDialog: Boolean = false
)

class AuthViewModel(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AuthUiState(
            authState = authRepository.currentUser?.let { AuthState.Authenticated(it) }
                ?: AuthState.Loading
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    // Rotation-safe UID-scoped ViewModelStore registry.
    // Survives configuration changes for the active user, and immediately clears
    // all previous user-scoped ViewModels on sign-out or account switch.
    private var activeSessionUid: String? = authRepository.currentUser?.uid
    private var activeSessionStore: ViewModelStore? =
        if (activeSessionUid != null) ViewModelStore() else null

    @Synchronized
    fun getOrCreateSessionStoreOwner(uid: String): ViewModelStoreOwner {
        if (activeSessionUid != uid || activeSessionStore == null) {
            clearActiveSessionStore(reason = "switch_to_${VeltrixDiagnostics.uidTag(uid)}")
            activeSessionUid = uid
            activeSessionStore = ViewModelStore()
            VeltrixDiagnostics.logAuth(
                event = "session_store_created",
                uid = uid,
                details = "isolated_uid_scope=true"
            )
        }
        val store = requireNotNull(activeSessionStore)
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    @Synchronized
    private fun clearActiveSessionStore(reason: String) {
        val priorUid = activeSessionUid
        val priorStore = activeSessionStore
        activeSessionUid = null
        activeSessionStore = null
        if (priorStore != null) {
            priorStore.clear()
            VeltrixDiagnostics.logAuth(
                event = "session_store_cleared",
                uid = priorUid,
                details = "reason=$reason"
            )
        }
    }

    init {
        viewModelScope.launch {
            authRepository.authStateFlow.collect { state ->
                val newUid = (state as? AuthState.Authenticated)?.user?.uid
                if (activeSessionUid != null && activeSessionUid != newUid) {
                    clearActiveSessionStore(
                        reason = if (newUid == null) "signed_out" else "account_switched"
                    )
                }
                if (state !is AuthState.Loading) {
                    VeltrixDiagnostics.logAuth(
                        event = if (state is AuthState.Authenticated) "auth_state_authenticated" else "auth_state_unauthenticated",
                        uid = newUid,
                        details = "provider=${(state as? AuthState.Authenticated)?.user?.providerId ?: "none"}"
                    )
                }
                _uiState.update { current ->
                    current.copy(authState = state)
                }
            }
        }
    }

    override fun onCleared() {
        clearActiveSessionStore(reason = "auth_viewmodel_cleared")
        super.onCleared()
    }

    fun signOut() {
        if (_uiState.value.isBusy) return
        _uiState.update {
            it.copy(
                isBusy = true,
                errorMessage = null,
                infoMessage = null,
                showDeleteAccountDialog = false
            )
        }

        viewModelScope.launch {
            val signingOutUid = (_uiState.value.authState as? AuthState.Authenticated)?.user?.uid
            clearActiveSessionStore(reason = "explicit_sign_out")
            when (val result = authRepository.signOut()) {
                is AuthActionResult.Success -> {
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Unauthenticated,
                            isBusy = false,
                            errorMessage = null,
                            infoMessage = "Signed out safely."
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    _uiState.update { it.copy(isBusy = false) }
                }
                is AuthActionResult.Failure -> {
                    VeltrixDiagnostics.logAuth(
                        event = "sign_out_warning",
                        uid = signingOutUid,
                        details = result.message,
                        isError = true
                    )
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Unauthenticated,
                            isBusy = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun requestDeleteAccount() {
        _uiState.update { it.copy(showDeleteAccountDialog = true, errorMessage = null) }
    }

    fun dismissDeleteAccountDialog() {
        _uiState.update { it.copy(showDeleteAccountDialog = false) }
    }

    fun confirmDeleteAccount() {
        if (_uiState.value.isBusy) return
        val currentUid = (_uiState.value.authState as? AuthState.Authenticated)?.user?.uid
        _uiState.update {
            it.copy(
                showDeleteAccountDialog = false,
                isBusy = true,
                errorMessage = null,
                infoMessage = null
            )
        }

        viewModelScope.launch {
            // Cascading delete on Supabase Edge Function removes auth.users + profiles + user_settings + ai_memories + conversations.
            when (val result = authRepository.deleteAccount()) {
                is AuthActionResult.Success -> {
                    clearActiveSessionStore(reason = "account_deletion")
                    VeltrixDiagnostics.logAuth(event = "account_delete_succeeded", uid = currentUid)
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Unauthenticated,
                            isBusy = false,
                            infoMessage = "Your VELTRIX account and all synced cloud data have been permanently deleted."
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    _uiState.update { it.copy(isBusy = false, infoMessage = "Account deletion cancelled.") }
                }
                is AuthActionResult.Failure -> {
                    VeltrixDiagnostics.logAuth(
                        event = "account_delete_failed",
                        uid = currentUid,
                        details = result.message,
                        isError = true
                    )
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
                }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = SupabaseClientProvider.get(context.applicationContext)
                    return AuthViewModel(container.authRepository) as T
                }
            }
    }
}
