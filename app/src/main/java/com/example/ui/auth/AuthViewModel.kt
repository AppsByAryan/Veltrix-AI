package com.example.ui.auth

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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

    init {
        viewModelScope.launch {
            authRepository.authStateFlow.collect { user ->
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
            val result = authRepository.signOut()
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

            // STEP 3: Delete Firebase Authentication account and clear Credential Manager state.
            when (val result = authRepository.deleteAccount(host)) {
                is AuthActionResult.Success -> {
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
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            infoMessage = "Account deletion cancelled."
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
