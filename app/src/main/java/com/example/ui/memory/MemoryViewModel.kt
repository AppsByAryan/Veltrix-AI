package com.example.ui.memory

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.friendlyFirestoreErrorMessage
import com.example.core.memory.MemoryManager
import com.example.data.memory.FirestoreMemoryRepository
import com.example.data.preferences.VeltrixPreferencesRepository
import com.example.data.user.FirestoreUserRepository
import com.example.data.user.UserRepository
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySaveOutcome
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class MemoryLocalStatus(
    val isWorking: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val initError: String? = null,
    val noticeDismissedInSession: Boolean = false
)

private sealed interface MemoryProfileStream {
    data object Waiting : MemoryProfileStream
    data class Loaded(val profile: UserProfile?) : MemoryProfileStream
    data class Failed(val message: String) : MemoryProfileStream
}

private sealed interface MemoryListStream {
    data object Waiting : MemoryListStream
    data class Loaded(val items: List<MemoryItem>) : MemoryListStream
    data class Failed(val message: String) : MemoryListStream
}

/**
 * UID-scoped ViewModel orchestrating Stage 3 Automatic AI Memory Initialisation on Google Sign-In,
 * cross-device Firestore synchronisation, Memory On/Off control, and safe candidate extraction.
 */
class MemoryViewModel(
    private val memoryManager: MemoryManager,
    private val userRepository: UserRepository,
    private val authenticatedUser: AuthenticatedUser,
    noticeDismissedFlow: Flow<Boolean> = flowOf(false),
    private val onPersistNoticeDismissed: suspend (String, Boolean) -> Unit = { _, _ -> }
) : ViewModel() {

    private val localStatus = MutableStateFlow(MemoryLocalStatus())
    private val streamRestartTrigger = MutableStateFlow(0)
    private var hasTriggeredAutoInit = false
    private var latestProfile: UserProfile? = null

    private val noticeDismissedPersisted: StateFlow<Boolean> = noticeDismissedFlow
        .catch { emit(false) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val profileStream: StateFlow<MemoryProfileStream> =
        streamRestartTrigger
            .flatMapLatest {
                userRepository.observeUserProfile(authenticatedUser.uid)
                    .map { profile -> MemoryProfileStream.Loaded(profile) as MemoryProfileStream }
                    .catch { error ->
                        val firestoreError = extractFirestoreException(error)
                        if (error is CancellationException && firestoreError == null) {
                            throw error
                        }
                        emit(
                            MemoryProfileStream.Failed(
                                friendlyFirestoreErrorMessage(
                                    firestoreError ?: error,
                                    fallback = "Unable to observe memory settings from your cloud profile."
                                )
                            )
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = MemoryProfileStream.Waiting
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val memoriesStream: StateFlow<MemoryListStream> =
        streamRestartTrigger
            .flatMapLatest {
                memoryManager.observeUserMemories(authenticatedUser.uid)
                    .map { items -> MemoryListStream.Loaded(items) as MemoryListStream }
                    .catch { error ->
                        val firestoreError = extractFirestoreException(error)
                        if (error is CancellationException && firestoreError == null) {
                            throw error
                        }
                        VeltrixDiagnostics.logFirestore(
                            event = "memory_list_stream_failed",
                            uid = authenticatedUser.uid,
                            details = "code=${firestoreError?.code?.name ?: error.javaClass.simpleName}",
                            isError = true
                        )
                        emit(
                            MemoryListStream.Failed(
                                friendlyFirestoreErrorMessage(
                                    firestoreError ?: error,
                                    fallback = "Unable to sync your saved AI memories."
                                )
                            )
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = MemoryListStream.Waiting
            )

    val uiState: StateFlow<MemoryUiState> =
        combine(
            profileStream,
            memoriesStream,
            noticeDismissedPersisted,
            localStatus
        ) { profileState, listState, persistedDismissed, status ->
            when {
                profileState is MemoryProfileStream.Failed -> MemoryUiState.Error(profileState.message)
                listState is MemoryListStream.Failed -> MemoryUiState.Error(listState.message)
                profileState is MemoryProfileStream.Loaded &&
                    profileState.profile != null &&
                    listState is MemoryListStream.Loaded -> {
                    val profile = profileState.profile
                    val shouldShowNotice = profile.memoryInitialized &&
                        !persistedDismissed &&
                        !status.noticeDismissedInSession
                    MemoryUiState.Ready(
                        memoryEnabled = profile.memoryEnabled,
                        memoryInitialized = profile.memoryInitialized,
                        memories = listState.items,
                        showPersonalizationNotice = shouldShowNotice,
                        isWorking = status.isWorking,
                        statusMessage = status.statusMessage,
                        errorMessage = status.errorMessage ?: status.initError
                    )
                }
                status.initError != null -> MemoryUiState.Error(status.initError)
                else -> MemoryUiState.Loading
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = MemoryUiState.Loading
        )

    init {
        viewModelScope.launch {
            profileStream.collect { state ->
                val profile = (state as? MemoryProfileStream.Loaded)?.profile ?: return@collect
                latestProfile = profile
                if (!hasTriggeredAutoInit) {
                    hasTriggeredAutoInit = true
                    runAutomaticInitialization(profile)
                }
            }
        }
    }

    fun retryInitialization() {
        localStatus.update { it.copy(initError = null, errorMessage = null) }
        val needsStreamRestart = profileStream.value is MemoryProfileStream.Failed ||
            memoriesStream.value is MemoryListStream.Failed ||
            latestProfile == null

        if (needsStreamRestart) {
            VeltrixDiagnostics.logFirestore(
                event = "memory_streams_retry",
                uid = authenticatedUser.uid
            )
            hasTriggeredAutoInit = false
            streamRestartTrigger.update { it + 1 }
            return
        }

        val profile = latestProfile ?: return
        hasTriggeredAutoInit = true
        viewModelScope.launch {
            runAutomaticInitialization(profile)
        }
    }

    private suspend fun runAutomaticInitialization(profile: UserProfile) {
        localStatus.update { it.copy(isWorking = true, initError = null, errorMessage = null) }
        memoryManager.initializeMemoryProfileForUser(authenticatedUser, profile).fold(
            onSuccess = { report ->
                VeltrixDiagnostics.logFirestore(
                    event = "memory_auto_init_succeeded",
                    uid = authenticatedUser.uid,
                    details = "newlyInitialized=${report.newlyInitialized}"
                )
                localStatus.update {
                    it.copy(
                        isWorking = false,
                        initError = null,
                        statusMessage = if (report.newlyInitialized) {
                            "Personal AI Memory automatically activated and synced to your account."
                        } else {
                            it.statusMessage
                        }
                    )
                }
            },
            onFailure = { error ->
                hasTriggeredAutoInit = false
                VeltrixDiagnostics.logFirestore(
                    event = "memory_auto_init_failed",
                    uid = authenticatedUser.uid,
                    details = "type=${error.javaClass.simpleName}",
                    isError = true
                )
                val msg = friendlyFirestoreErrorMessage(
                    error,
                    fallback = "Could not initialise your personal AI memory profile."
                )
                localStatus.update {
                    it.copy(
                        isWorking = false,
                        initError = msg,
                        errorMessage = msg
                    )
                }
            }
        )
    }

    fun setMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            memoryManager.setMemoryEnabled(authenticatedUser.uid, enabled).fold(
                onSuccess = {
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            statusMessage = if (enabled) {
                                "AI Memory enabled. VELTRIX will save useful non-sensitive context across your devices."
                            } else {
                                "AI Memory paused. Existing memories are preserved, and no new memories will be created or retrieved."
                            }
                        )
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Unable to update AI Memory setting."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Evaluates a user-submitted prompt for explicit, useful non-sensitive preferences/goals
     * and persists them only if Memory is enabled and Firestore confirms the write.
     */
    fun processUserMessageForMemory(userMessage: String) {
        val ready = uiState.value as? MemoryUiState.Ready ?: return
        if (!ready.memoryEnabled) return

        val candidates = memoryManager.extractUsefulCandidates(userMessage)
        if (candidates.isEmpty()) return

        viewModelScope.launch {
            var confirmedSaved = 0
            var confirmedUpdated = 0
            var blockedReason: String? = null

            for (candidate in candidates) {
                val result = memoryManager.saveUsefulMemory(
                    userId = authenticatedUser.uid,
                    candidate = candidate,
                    memoryEnabled = ready.memoryEnabled,
                    existingMemories = ready.memories
                )
                result.fold(
                    onSuccess = { outcome ->
                        when (outcome) {
                            is MemorySaveOutcome.Saved -> confirmedSaved++
                            is MemorySaveOutcome.UpdatedExisting -> confirmedUpdated++
                            is MemorySaveOutcome.RejectedSensitive -> blockedReason = outcome.reason
                            MemorySaveOutcome.SkippedDisabled,
                            is MemorySaveOutcome.RejectedInvalid -> Unit
                        }
                    },
                    onFailure = { error ->
                        localStatus.update {
                            it.copy(
                                errorMessage = friendlyFirestoreErrorMessage(
                                    error,
                                    fallback = "Could not confirm memory save with Cloud Firestore."
                                )
                            )
                        }
                    }
                )
            }

            when {
                confirmedSaved > 0 -> {
                    localStatus.update {
                        it.copy(
                            statusMessage = if (confirmedSaved == 1) {
                                "Saved 1 useful memory to your synced VELTRIX profile."
                            } else {
                                "Saved $confirmedSaved useful memories to your synced VELTRIX profile."
                            },
                            errorMessage = null
                        )
                    }
                }
                confirmedUpdated > 0 -> {
                    localStatus.update {
                        it.copy(
                            statusMessage = "Updated an existing memory in your synced VELTRIX profile.",
                            errorMessage = null
                        )
                    }
                }
                blockedReason != null -> {
                    localStatus.update { it.copy(errorMessage = blockedReason) }
                }
            }
        }
    }

    /**
     * Adds an explicit user-authored memory when Memory is enabled.
     * Respects Memory On/Off, runs sensitive-data filtering, and confirms via Cloud Firestore.
     */
    fun addManualMemory(
        category: MemoryCategory,
        content: String,
        pinned: Boolean = false
    ) {
        val ready = uiState.value as? MemoryUiState.Ready ?: return
        if (!ready.memoryEnabled) {
            localStatus.update {
                it.copy(
                    errorMessage = "AI Memory is currently paused. Turn Memory On to save new memories.",
                    statusMessage = null
                )
            }
            return
        }

        val trimmed = content.trim()
        if (trimmed.length < com.example.domain.model.MemoryConstraints.MIN_CONTENT_LENGTH) {
            localStatus.update {
                it.copy(
                    errorMessage = "Please enter at least ${com.example.domain.model.MemoryConstraints.MIN_CONTENT_LENGTH} characters.",
                    statusMessage = null
                )
            }
            return
        }

        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            val candidate = MemoryCandidate(
                category = category,
                content = trimmed,
                source = MemorySource.USER_EXPLICIT,
                confidence = 1.0,
                pinned = pinned
            )
            memoryManager.saveUsefulMemory(
                userId = authenticatedUser.uid,
                candidate = candidate,
                memoryEnabled = ready.memoryEnabled,
                existingMemories = ready.memories
            ).fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is MemorySaveOutcome.Saved -> localStatus.update {
                            it.copy(
                                isWorking = false,
                                statusMessage = "Saved new memory to your synced VELTRIX profile."
                            )
                        }
                        is MemorySaveOutcome.UpdatedExisting -> localStatus.update {
                            it.copy(
                                isWorking = false,
                                statusMessage = "Updated existing matching memory in your synced profile."
                            )
                        }
                        is MemorySaveOutcome.RejectedSensitive -> localStatus.update {
                            it.copy(isWorking = false, errorMessage = outcome.reason)
                        }
                        is MemorySaveOutcome.RejectedInvalid -> localStatus.update {
                            it.copy(isWorking = false, errorMessage = outcome.reason)
                        }
                        MemorySaveOutcome.SkippedDisabled -> localStatus.update {
                            it.copy(
                                isWorking = false,
                                errorMessage = "AI Memory is paused; new memories cannot be created while paused."
                            )
                        }
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not save memory to Cloud Firestore."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Edits an existing saved memory after enforcing safety filtering and Firestore confirmation.
     */
    fun editMemory(
        existing: MemoryItem,
        newCategory: MemoryCategory,
        newContent: String,
        pinned: Boolean
    ) {
        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            memoryManager.editSavedMemory(
                userId = authenticatedUser.uid,
                existing = existing,
                newCategory = newCategory,
                newContent = newContent,
                pinned = pinned
            ).fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is MemorySaveOutcome.UpdatedExisting,
                        is MemorySaveOutcome.Saved -> localStatus.update {
                            it.copy(
                                isWorking = false,
                                statusMessage = "Memory updated and synced across your signed-in devices."
                            )
                        }
                        is MemorySaveOutcome.RejectedSensitive -> localStatus.update {
                            it.copy(isWorking = false, errorMessage = outcome.reason)
                        }
                        is MemorySaveOutcome.RejectedInvalid -> localStatus.update {
                            it.copy(isWorking = false, errorMessage = outcome.reason)
                        }
                        MemorySaveOutcome.SkippedDisabled -> localStatus.update {
                            it.copy(isWorking = false)
                        }
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not update saved memory."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Toggles priority pinning for a saved memory item.
     */
    fun togglePinMemory(existing: MemoryItem) {
        val nextPinned = !existing.pinned
        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            memoryManager.editSavedMemory(
                userId = authenticatedUser.uid,
                existing = existing,
                newCategory = existing.resolvedCategory,
                newContent = existing.content,
                pinned = nextPinned
            ).fold(
                onSuccess = {
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            statusMessage = if (nextPinned) {
                                "Pinned memory for priority context during conversations."
                            } else {
                                "Unpinned memory."
                            }
                        )
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not update memory pin state."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Deletes a single saved memory from Cloud Firestore without affecting conversation history.
     */
    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            memoryManager.deleteMemory(authenticatedUser.uid, memoryId).fold(
                onSuccess = {
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            statusMessage = "Memory deleted across signed-in devices."
                        )
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not delete memory."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Permanently clears all saved AI memories for the user while leaving conversation history untouched.
     */
    fun clearAllMemories() {
        viewModelScope.launch {
            localStatus.update { it.copy(isWorking = true, errorMessage = null, statusMessage = null) }
            memoryManager.clearAllMemories(authenticatedUser.uid).fold(
                onSuccess = { count ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            statusMessage = if (count > 0) {
                                "Cleared $count saved AI memor${if (count == 1) "y" else "ies"}. Conversation history was not affected."
                            } else {
                                "No saved AI memories to clear."
                            }
                        )
                    }
                },
                onFailure = { error ->
                    localStatus.update {
                        it.copy(
                            isWorking = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not clear saved memories."
                            )
                        )
                    }
                }
            )
        }
    }

    fun dismissPersonalizationNotice() {
        localStatus.update { it.copy(noticeDismissedInSession = true) }
        viewModelScope.launch {
            runCatching { onPersistNoticeDismissed(authenticatedUser.uid, true) }
        }
    }

    fun clearStatusMessages() {
        localStatus.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    /**
     * Deletes all Cloud Firestore memory documents for this user prior to Firebase Auth deletion.
     */
    suspend fun deleteAllMemoriesForAccountDeletion(): Result<Int> {
        return memoryManager.clearAllMemories(authenticatedUser.uid)
    }

    companion object {
        fun provideFactory(
            context: Context,
            authenticatedUser: AuthenticatedUser
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                val userRepository = FirestoreUserRepository(appContext)
                val memoryRepository = FirestoreMemoryRepository(appContext)
                val memoryManager = MemoryManager(userRepository, memoryRepository)
                val prefs = VeltrixPreferencesRepository(appContext)
                return MemoryViewModel(
                    memoryManager = memoryManager,
                    userRepository = userRepository,
                    authenticatedUser = authenticatedUser,
                    noticeDismissedFlow = prefs.memoryNoticeDismissedFlow(authenticatedUser.uid),
                    onPersistNoticeDismissed = { uid, dismissed ->
                        prefs.setMemoryNoticeDismissed(uid, dismissed)
                    }
                ) as T
            }
        }
    }
}
