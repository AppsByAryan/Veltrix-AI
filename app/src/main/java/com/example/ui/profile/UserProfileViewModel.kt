package com.example.ui.profile

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.friendlyFirestoreErrorMessage
import com.example.data.user.FirestoreUserRepository
import com.example.data.user.UserRepository
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileConstraints
import com.example.domain.model.UserProfileUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class ProfileMutationStatus(
    val isSaving: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
    val bootstrapError: String? = null,
    val bootstrapCompleted: Boolean = false
)

private sealed interface ProfileSnapshotStream {
    data object Waiting : ProfileSnapshotStream
    data class Loaded(val profile: UserProfile?) : ProfileSnapshotStream
    data class Failed(val message: String) : ProfileSnapshotStream
}

/**
 * UID-scoped ViewModel managing real-time Cloud Firestore user profile sync,
 * preference updates, and pre-deletion cloud profile cleanup.
 *
 * Scoped via key(uid) + viewModel(key = uid) in VeltrixNavGraph so account switches
 * tear down and recreate listeners cleanly.
 */
class UserProfileViewModel(
    private val userRepository: UserRepository,
    private val authenticatedUser: AuthenticatedUser,
    private val initialLanguage: AssistantLanguage = AssistantLanguage.ENGLISH,
    private val initialEducationMode: Boolean = false,
    private val initialSchoolMode: Boolean = false
) : ViewModel() {

    private val mutationStatus = MutableStateFlow(ProfileMutationStatus())
    private val streamRestartTrigger = MutableStateFlow(0)

    // Two-tier Flow error unwrapping: CancellationException wrapping FirebaseFirestoreException
    // is caught and converted to Failed state rather than crashing Compose collection.
    // flatMapLatest ensures tapping Retry Sync genuinely restarts a failed Firestore listener.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val snapshotStream: StateFlow<ProfileSnapshotStream> =
        streamRestartTrigger
            .flatMapLatest {
                userRepository.observeUserProfile(authenticatedUser.uid)
                    .map { profile -> ProfileSnapshotStream.Loaded(profile) as ProfileSnapshotStream }
                    .catch { error ->
                        val firestoreError = extractFirestoreException(error)
                        if (error is CancellationException && firestoreError == null) {
                            throw error
                        }
                        VeltrixDiagnostics.logFirestore(
                            event = "profile_stream_failed",
                            uid = authenticatedUser.uid,
                            details = "code=${firestoreError?.code?.name ?: error.javaClass.simpleName}",
                            isError = true
                        )
                        emit(
                            ProfileSnapshotStream.Failed(
                                friendlyFirestoreErrorMessage(
                                    firestoreError ?: error,
                                    fallback = "Unable to stream your Cloud Firestore profile."
                                )
                            )
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = ProfileSnapshotStream.Waiting
            )

    val uiState: StateFlow<UserProfileUiState> =
        combine(snapshotStream, mutationStatus) { snapshot, status ->
            when (snapshot) {
                ProfileSnapshotStream.Waiting -> {
                    if (status.bootstrapError != null) {
                        UserProfileUiState.Error(status.bootstrapError)
                    } else {
                        UserProfileUiState.Loading
                    }
                }

                is ProfileSnapshotStream.Failed -> {
                    UserProfileUiState.Error(snapshot.message)
                }

                is ProfileSnapshotStream.Loaded -> {
                    val profile = snapshot.profile
                    when {
                        profile != null -> UserProfileUiState.Ready(
                            profile = profile,
                            isSaving = status.isSaving,
                            feedbackMessage = status.feedbackMessage,
                            errorMessage = status.errorMessage
                        )
                        status.bootstrapError != null -> UserProfileUiState.Error(status.bootstrapError)
                        else -> UserProfileUiState.Loading
                    }
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = UserProfileUiState.Loading
        )

    init {
        ensureProfileSynced()
    }

    fun ensureProfileSynced() {
        if (snapshotStream.value is ProfileSnapshotStream.Failed) {
            VeltrixDiagnostics.logFirestore(
                event = "profile_stream_retry",
                uid = authenticatedUser.uid
            )
            streamRestartTrigger.update { it + 1 }
        }
        viewModelScope.launch {
            mutationStatus.update {
                it.copy(
                    isSaving = true,
                    bootstrapError = null,
                    errorMessage = null
                )
            }
            val result = userRepository.ensureUserProfile(
                user = authenticatedUser,
                defaultLanguage = initialLanguage,
                defaultEducationMode = initialEducationMode,
                defaultSchoolMode = initialSchoolMode
            )
            result.fold(
                onSuccess = {
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            bootstrapCompleted = true,
                            bootstrapError = null
                        )
                    }
                },
                onFailure = { error ->
                    val message = friendlyFirestoreErrorMessage(
                        error,
                        fallback = "Unable to initialize your Cloud Firestore profile."
                    )
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            bootstrapCompleted = true,
                            bootstrapError = message,
                            errorMessage = message
                        )
                    }
                }
            )
        }
    }

    fun updateDisplayName(newDisplayName: String) {
        val trimmed = newDisplayName.trim()
        if (trimmed.length !in UserProfileConstraints.MIN_DISPLAY_NAME_LENGTH..UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH) {
            mutationStatus.update {
                it.copy(
                    errorMessage = "Display name must be between 1 and ${UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH} characters.",
                    feedbackMessage = null
                )
            }
            return
        }

        viewModelScope.launch {
            mutationStatus.update { it.copy(isSaving = true, errorMessage = null, feedbackMessage = null) }
            userRepository.updateDisplayName(authenticatedUser.uid, trimmed).fold(
                onSuccess = {
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Cloud profile name updated."
                        )
                    }
                },
                onFailure = { error ->
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = friendlyFirestoreErrorMessage(error, "Could not update display name.")
                        )
                    }
                }
            )
        }
    }

    fun updateResponseStyle(style: ResponseStyle) {
        viewModelScope.launch {
            mutationStatus.update { it.copy(isSaving = true, errorMessage = null, feedbackMessage = null) }
            userRepository.updateAssistantPreferences(
                userId = authenticatedUser.uid,
                responseStyle = style
            ).fold(
                onSuccess = {
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Response style synced: ${style.label}."
                        )
                    }
                },
                onFailure = { error ->
                    mutationStatus.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = friendlyFirestoreErrorMessage(error, "Could not sync response style.")
                        )
                    }
                }
            )
        }
    }

    fun syncLanguagePreference(language: AssistantLanguage) {
        viewModelScope.launch {
            userRepository.updateAssistantPreferences(
                userId = authenticatedUser.uid,
                preferredLanguage = language
            ).onFailure { error ->
                mutationStatus.update {
                    it.copy(
                        errorMessage = friendlyFirestoreErrorMessage(error, "Could not sync language preference.")
                    )
                }
            }
        }
    }

    fun syncEducationMode(enabled: Boolean) {
        viewModelScope.launch {
            userRepository.updateAssistantPreferences(
                userId = authenticatedUser.uid,
                educationModeEnabled = enabled
            ).onFailure { error ->
                mutationStatus.update {
                    it.copy(
                        errorMessage = friendlyFirestoreErrorMessage(error, "Could not sync Education Mode.")
                    )
                }
            }
        }
    }

    fun syncSchoolMode(restricted: Boolean) {
        viewModelScope.launch {
            userRepository.updateAssistantPreferences(
                userId = authenticatedUser.uid,
                schoolModeRestricted = restricted
            ).onFailure { error ->
                mutationStatus.update {
                    it.copy(
                        errorMessage = friendlyFirestoreErrorMessage(error, "Could not sync School Mode.")
                    )
                }
            }
        }
    }

    fun syncHistoryRetentionPolicy(policy: HistoryRetentionPolicy) {
        viewModelScope.launch {
            userRepository.updateHistoryRetentionPolicy(
                userId = authenticatedUser.uid,
                policy = policy
            ).onFailure { error ->
                mutationStatus.update {
                    it.copy(
                        errorMessage = friendlyFirestoreErrorMessage(error, "Could not sync history retention setting.")
                    )
                }
            }
        }
    }

    /**
     * Deletes the signed-in user's /users/{uid} Cloud Firestore profile document BEFORE
     * FirebaseAuth deletes the auth account (while request.auth.uid is still valid).
     */
    suspend fun deleteCloudProfile(): Result<Unit> {
        mutationStatus.update { it.copy(isSaving = true, errorMessage = null, feedbackMessage = null) }
        val result = userRepository.deleteUserProfile(authenticatedUser.uid)
        result.fold(
            onSuccess = {
                mutationStatus.update { it.copy(isSaving = false) }
            },
            onFailure = { error ->
                mutationStatus.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = friendlyFirestoreErrorMessage(
                            error,
                            "Could not remove your cloud profile before account deletion."
                        )
                    )
                }
            }
        )
        return result
    }

    fun clearMessages() {
        mutationStatus.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }

    companion object {
        fun provideFactory(
            context: Context,
            authenticatedUser: AuthenticatedUser,
            initialLanguage: AssistantLanguage,
            initialEducationMode: Boolean,
            initialSchoolMode: Boolean
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return UserProfileViewModel(
                    userRepository = FirestoreUserRepository(context.applicationContext),
                    authenticatedUser = authenticatedUser,
                    initialLanguage = initialLanguage,
                    initialEducationMode = initialEducationMode,
                    initialSchoolMode = initialSchoolMode
                ) as T
            }
        }
    }
}
