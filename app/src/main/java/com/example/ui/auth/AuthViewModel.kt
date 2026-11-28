package com.example.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.data.auth.AuthHost
import com.example.data.auth.AuthRepository
import com.example.data.auth.FirebaseAuthRepository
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
    val showDeleteAccountDialog: Boolean = false,
    val hasAttemptedSilentSignIn: Boolean = false
)

class AuthViewModel(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        AuthUiState(
            authState = authRepository.currentUser?.let { AuthState.Authenticated(it) }
                ?: AuthState.Unauthenticated
        )
    )
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    // Rotation-safe UID-scoped ViewModelStore registry.
    // Survives configuration changes for the active user, and immediately invokes onCleared()
    // on all previous user-scoped ViewModels (detaching Firestore listeners & voice resources)
    // the moment the user signs out or switches Firebase accounts.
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
            authRepository.authStateFlow.collect { user ->
                val newUid = user?.uid
                if (activeSessionUid != null && activeSessionUid != newUid) {
                    clearActiveSessionStore(
                        reason = if (newUid == null) "signed_out" else "account_switched"
                    )
                }
                VeltrixDiagnostics.logAuth(
                    event = if (user != null) "auth_state_authenticated" else "auth_state_unauthenticated",
                    uid = newUid,
                    details = "provider=${user?.providerId ?: "none"}"
                )
                _uiState.update { state ->
                    state.copy(
                        authState = if (user != null) {
                            AuthState.Authenticated(user)
                        } else {
                            AuthState.Unauthenticated
                        }
                    )
                }
            }
        }
    }

    override fun onCleared() {
        clearActiveSessionStore(reason = "auth_viewmodel_cleared")
        super.onCleared()
    }

    fun attemptSilentSignInIfNeeded(host: AuthHost) {
        val current = _uiState.value
        if (current.hasAttemptedSilentSignIn || current.authState is AuthState.Authenticated) {
            return
        }

        _uiState.update { it.copy(hasAttemptedSilentSignIn = true, isBusy = true) }
        viewModelScope.launch {
            when (val result = authRepository.attemptSilentSignIn(host)) {
                is AuthActionResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            authState = result.user?.let { AuthState.Authenticated(it) }
                                ?: state.authState,
                            isBusy = false,
                            errorMessage = null
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    _uiState.update { it.copy(isBusy = false) }
                }
                is AuthActionResult.RequiresRecentLogin -> {
                    _uiState.update { it.copy(isBusy = false, infoMessage = result.message) }
                }
                is AuthActionResult.Failure -> {
                    _uiState.update { it.copy(isBusy = false) }
                }
            }
        }
    }

    fun signInWithGoogle(host: AuthHost) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }

        viewModelScope.launch {
            when (val result = authRepository.signInWithGoogle(host)) {
                is AuthActionResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            authState = result.user?.let { AuthState.Authenticated(it) }
                                ?: state.authState,
                            isBusy = false,
                            errorMessage = null,
                            infoMessage = "Signed in with Google."
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            infoMessage = "Sign-in was cancelled. Select a Google account to continue."
                        )
                    }
                }
                is AuthActionResult.RequiresRecentLogin -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
                }
                is AuthActionResult.Failure -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
                }
            }
        }
    }

    fun switchAccount(host: AuthHost) {
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(isBusy = true, errorMessage = null, infoMessage = null) }

        viewModelScope.launch {
            when (val result = authRepository.switchAccount(host)) {
                is AuthActionResult.Success -> {
                    _uiState.update { state ->
                        state.copy(
                            authState = result.user?.let { AuthState.Authenticated(it) }
                                ?: state.authState,
                            isBusy = false,
                            errorMessage = null,
                            infoMessage = "Switched Google account successfully."
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            infoMessage = "Account switch cancelled."
                        )
                    }
                }
                is AuthActionResult.RequiresRecentLogin -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
                }
                is AuthActionResult.Failure -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
                }
            }
        }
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
            VeltrixDiagnostics.logAuth(event = "sign_out_started", uid = signingOutUid)
            // Tear down user-scoped ViewModels & Firestore listeners BEFORE revoking auth
            // to avoid transient PERMISSION_DENIED errors on active listeners.
            clearActiveSessionStore(reason = "explicit_sign_out")
            val result = authRepository.signOut()
            VeltrixDiagnostics.logAuth(
                event = if (result.isSuccess) "sign_out_succeeded" else "sign_out_failed",
                uid = signingOutUid,
                details = result.exceptionOrNull()?.javaClass?.simpleName.orEmpty(),
                isError = result.isFailure
            )
            _uiState.update { state ->
                state.copy(
                    authState = AuthState.Unauthenticated,
                    isBusy = false,
                    hasAttemptedSilentSignIn = true,
                    errorMessage = result.exceptionOrNull()?.localizedMessage,
                    infoMessage = if (result.isSuccess) "Signed out safely." else null
                )
            }
        }
    }

    fun requestDeleteAccount() {
        _uiState.update { it.copy(showDeleteAccountDialog = true, errorMessage = null) }
    }

    fun dismissDeleteAccountDialog() {
        _uiState.update { it.copy(showDeleteAccountDialog = false) }
    }

    fun confirmDeleteAccount(
        host: AuthHost,
        onBeforeAuthDelete: (suspend (uid: String) -> Result<Unit>)? = null
    ) {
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
            // STEP 1: Verify recent login BEFORE permanently wiping Cloud Firestore data so
            // cancelling or failing Google re-authentication never leaves the user with wiped data.
            when (val preAuth = authRepository.ensureRecentLoginForDeletion(host)) {
                is AuthActionResult.Success -> Unit
                AuthActionResult.Cancelled -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            infoMessage = "Account deletion cancelled. Your cloud data was not modified."
                        )
                    }
                    return@launch
                }
                is AuthActionResult.RequiresRecentLogin -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = preAuth.message) }
                    return@launch
                }
                is AuthActionResult.Failure -> {
                    _uiState.update { it.copy(isBusy = false, errorMessage = preAuth.message) }
                    return@launch
                }
            }

            // STEP 2: Delete user-owned Firestore documents while request.auth.uid is still valid.
            if (onBeforeAuthDelete != null && currentUid != null) {
                val cleanupResult = onBeforeAuthDelete(currentUid)
                if (cleanupResult.isFailure) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = cleanupResult.exceptionOrNull()?.localizedMessage
                                ?: "Unable to delete your cloud profile data. Account deletion was cancelled."
                        )
                    }
                    return@launch
                }
            }

            // STEP 3: Clear active Firestore listeners before deleting Firebase Auth account.
            clearActiveSessionStore(reason = "account_deletion")
            when (val result = authRepository.deleteAccount(host)) {
                is AuthActionResult.Success -> {
                    VeltrixDiagnostics.logAuth(event = "account_delete_succeeded", uid = currentUid)
                    _uiState.update {
                        it.copy(
                            authState = AuthState.Unauthenticated,
                            isBusy = false,
                            hasAttemptedSilentSignIn = true,
                            infoMessage = "Your VELTRIX account and cloud profile have been permanently deleted."
                        )
                    }
                }
                AuthActionResult.Cancelled -> {
                    VeltrixDiagnostics.logAuth(event = "account_delete_cancelled", uid = currentUid)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            infoMessage = "Account deletion cancelled."
                        )
                    }
                }
                is AuthActionResult.RequiresRecentLogin -> {
                    VeltrixDiagnostics.logAuth(
                        event = "account_delete_requires_recent_login",
                        uid = currentUid,
                        isError = true
                    )
                    _uiState.update { it.copy(isBusy = false, errorMessage = result.message) }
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
                    return AuthViewModel(FirebaseAuthRepository(context.applicationContext)) as T
                }
            }
    }
}
