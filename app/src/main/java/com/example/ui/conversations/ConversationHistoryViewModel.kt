package com.example.ui.conversations

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.firebase.extractFirestoreException
import com.example.core.firebase.friendlyFirestoreErrorMessage
import com.example.data.conversations.ConversationRepository
import com.example.data.conversations.FirestoreConversationRepository
import com.example.data.user.FirestoreUserRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.UserProfile
import com.google.firebase.Timestamp
import java.util.UUID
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

private sealed interface ConversationStreamState {
    data object Waiting : ConversationStreamState
    data class Loaded(val records: List<ConversationRecord>) : ConversationStreamState
    data class Failed(val message: String) : ConversationStreamState
}

private data class ConversationMutationState(
    val isMutating: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val sessionOnlyRecords: List<ConversationRecord> = emptyList(),
    val pendingRetentionOverride: HistoryRetentionPolicy? = null
)

/**
 * UID-scoped ViewModel managing cross-device Cloud Firestore conversation history,
 * individual deletion, retention policy enforcement, and strict separation from
 * persistent AI memory (`/users/{uid}/memories`).
 */
class ConversationHistoryViewModel(
    private val conversationRepository: ConversationRepository,
    private val userRepository: UserRepository,
    private val authenticatedUser: AuthenticatedUser
) : ViewModel() {

    private val mutationState = MutableStateFlow(ConversationMutationState())
    private val streamRestartTrigger = MutableStateFlow(0)
    private var initialPruneExecuted = false

    @OptIn(ExperimentalCoroutinesApi::class)
    private val profileFlow: StateFlow<UserProfile?> =
        streamRestartTrigger
            .flatMapLatest {
                userRepository.observeUserProfile(authenticatedUser.uid)
                    .catch { error ->
                        val firestoreError = extractFirestoreException(error)
                        if (error is CancellationException && firestoreError == null) {
                            throw error
                        }
                        emit(null)
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cloudConversationsStream: StateFlow<ConversationStreamState> =
        streamRestartTrigger
            .flatMapLatest {
                conversationRepository.observeConversations(authenticatedUser.uid)
                    .map { records -> ConversationStreamState.Loaded(records) as ConversationStreamState }
                    .catch { error ->
                        val firestoreError = extractFirestoreException(error)
                        if (error is CancellationException && firestoreError == null) {
                            throw error
                        }
                        VeltrixDiagnostics.logFirestore(
                            event = "conversation_stream_failed",
                            uid = authenticatedUser.uid,
                            details = "code=${firestoreError?.code?.name ?: error.javaClass.simpleName}",
                            isError = true
                        )
                        emit(
                            ConversationStreamState.Failed(
                                friendlyFirestoreErrorMessage(
                                    firestoreError ?: error,
                                    fallback = "Unable to synchronise your conversation history."
                                )
                            )
                        )
                    }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = ConversationStreamState.Waiting
            )

    val uiState: StateFlow<ConversationHistoryUiState> =
        combine(cloudConversationsStream, profileFlow, mutationState) { stream, profile, status ->
            val effectivePolicy = status.pendingRetentionOverride
                ?: profile?.resolvedHistoryRetentionPolicy
                ?: HistoryRetentionPolicy.DAYS_30

            when (stream) {
                ConversationStreamState.Waiting -> {
                    if (status.sessionOnlyRecords.isNotEmpty()) {
                        ConversationHistoryUiState.Ready(
                            conversations = status.sessionOnlyRecords,
                            retentionPolicy = effectivePolicy,
                            isMutating = status.isMutating,
                            statusMessage = status.statusMessage,
                            errorMessage = status.errorMessage
                        )
                    } else {
                        ConversationHistoryUiState.Loading
                    }
                }

                is ConversationStreamState.Failed -> {
                    if (status.sessionOnlyRecords.isNotEmpty()) {
                        ConversationHistoryUiState.Ready(
                            conversations = status.sessionOnlyRecords,
                            retentionPolicy = effectivePolicy,
                            isMutating = status.isMutating,
                            statusMessage = status.statusMessage,
                            errorMessage = stream.message
                        )
                    } else {
                        ConversationHistoryUiState.Error(stream.message)
                    }
                }

                is ConversationStreamState.Loaded -> {
                    val combined = (status.sessionOnlyRecords + stream.records)
                        .distinctBy { it.id }
                    ConversationHistoryUiState.Ready(
                        conversations = combined,
                        retentionPolicy = effectivePolicy,
                        isMutating = status.isMutating,
                        statusMessage = status.statusMessage,
                        errorMessage = status.errorMessage
                    )
                }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ConversationHistoryUiState.Loading
        )

    init {
        viewModelScope.launch {
            profileFlow.collect { profile ->
                val policy = profile?.resolvedHistoryRetentionPolicy ?: return@collect
                if (!initialPruneExecuted) {
                    initialPruneExecuted = true
                    val days = policy.retentionDays
                    if (days != null) {
                        conversationRepository.pruneOlderThanDays(authenticatedUser.uid, days)
                    }
                }
            }
        }
    }

    /**
     * Records a completed conversation turn.
     * - When retention policy enables cloud sync (`KEEP_FOREVER`, `DAYS_30`, `DAYS_7`):
     *   persists to `/users/{uid}/conversations/{conversationId}` for cross-device sync.
     * - When retention policy is `SESSION_ONLY`:
     *   keeps the record strictly in memory for the current session with ZERO Firestore writes.
     */
    fun recordCompletedConversation(
        entry: ConversationEntry,
        sourceChannel: ConversationSourceChannel
    ) {
        val currentPolicy = resolveCurrentPolicy()
        if (!currentPolicy.cloudSyncEnabled) {
            val localRecord = ConversationRecord(
                id = "session_${entry.id.ifBlank { UUID.randomUUID().toString() }}",
                uid = authenticatedUser.uid,
                title = entry.title,
                userPrompt = entry.userPrompt,
                assistantResponse = entry.assistantResponse,
                language = entry.language.name,
                safetyClassification = entry.safetyClassification.name,
                modeTag = entry.modeTag,
                sourceChannel = sourceChannel.name,
                createdAt = Timestamp.now(),
                updatedAt = Timestamp.now()
            )
            mutationState.update { state ->
                state.copy(
                    sessionOnlyRecords = listOf(localRecord) + state.sessionOnlyRecords
                )
            }
            return
        }

        viewModelScope.launch {
            conversationRepository.saveConversation(
                userId = authenticatedUser.uid,
                title = entry.title,
                userPrompt = entry.userPrompt,
                assistantResponse = entry.assistantResponse,
                language = entry.language,
                safetyClassification = entry.safetyClassification,
                modeTag = entry.modeTag,
                sourceChannel = sourceChannel
            ).onFailure { error ->
                // Preserve locally for the session so the user never loses their active turn,
                // while surfacing the cloud sync error transparently.
                val fallbackRecord = ConversationRecord(
                    id = "local_${entry.id.ifBlank { UUID.randomUUID().toString() }}",
                    uid = authenticatedUser.uid,
                    title = entry.title,
                    userPrompt = entry.userPrompt,
                    assistantResponse = entry.assistantResponse,
                    language = entry.language.name,
                    safetyClassification = entry.safetyClassification.name,
                    modeTag = entry.modeTag,
                    sourceChannel = sourceChannel.name,
                    createdAt = Timestamp.now(),
                    updatedAt = Timestamp.now()
                )
                mutationState.update { state ->
                    state.copy(
                        sessionOnlyRecords = listOf(fallbackRecord) + state.sessionOnlyRecords,
                        errorMessage = friendlyFirestoreErrorMessage(
                            error,
                            fallback = "Conversation saved locally for this session; cloud sync failed."
                        )
                    )
                }
            }
        }
    }

    /**
     * Deletes an individual conversation from Cloud Firestore (or session-only memory)
     * without affecting persistent AI memory.
     */
    fun deleteConversation(conversationId: String) {
        val isLocalOnly = mutationState.value.sessionOnlyRecords.any { it.id == conversationId }
        if (isLocalOnly) {
            mutationState.update { state ->
                state.copy(
                    sessionOnlyRecords = state.sessionOnlyRecords.filterNot { it.id == conversationId },
                    statusMessage = "Conversation removed."
                )
            }
            return
        }

        viewModelScope.launch {
            mutationState.update { it.copy(isMutating = true, errorMessage = null, statusMessage = null) }
            conversationRepository.deleteConversation(authenticatedUser.uid, conversationId).fold(
                onSuccess = {
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            statusMessage = "Conversation deleted across signed-in devices. Saved AI memories were not affected."
                        )
                    }
                },
                onFailure = { error ->
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not delete conversation."
                            )
                        )
                    }
                }
            )
        }
    }

    fun retrySync() {
        VeltrixDiagnostics.logFirestore(
            event = "conversation_stream_retry",
            uid = authenticatedUser.uid
        )
        mutationState.update { it.copy(errorMessage = null, statusMessage = null) }
        streamRestartTrigger.update { it + 1 }
    }

    /**
     * Clears all conversation history (both cloud-synced and session-only) without deleting
     * persistent AI memories. Always clears local session-only records even when offline.
     */
    fun clearAllConversations() {
        viewModelScope.launch {
            val localCount = mutationState.value.sessionOnlyRecords.size
            val currentPolicy = resolveCurrentPolicy()
            val hasCloudRecords = (cloudConversationsStream.value as? ConversationStreamState.Loaded)
                ?.records
                ?.isNotEmpty() == true

            mutationState.update {
                it.copy(
                    isMutating = true,
                    sessionOnlyRecords = emptyList(),
                    errorMessage = null,
                    statusMessage = null
                )
            }

            if (!currentPolicy.cloudSyncEnabled && !hasCloudRecords) {
                mutationState.update {
                    it.copy(
                        isMutating = false,
                        statusMessage = if (localCount > 0) {
                            "Cleared $localCount session conversation${if (localCount == 1) "" else "s"}. Your persistent AI memories remain intact."
                        } else {
                            "Conversation history is already empty."
                        }
                    )
                }
                return@launch
            }

            conversationRepository.clearAllConversations(authenticatedUser.uid).fold(
                onSuccess = { deletedCloudCount ->
                    val total = deletedCloudCount + localCount
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            statusMessage = if (total > 0) {
                                "Cleared $total conversation${if (total == 1) "" else "s"}. Your persistent AI memories remain intact."
                            } else {
                                "Conversation history is already empty."
                            }
                        )
                    }
                },
                onFailure = { error ->
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            statusMessage = if (localCount > 0) {
                                "Cleared $localCount local session conversation${if (localCount == 1) "" else "s"}."
                            } else {
                                null
                            },
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not clear cloud conversation history."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Updates the user's cross-device history retention policy on `/users/{uid}`.
     * If switching to a time-bounded window (`DAYS_7` or `DAYS_30`), immediately prunes expired records.
     */
    fun updateRetentionPolicy(policy: HistoryRetentionPolicy) {
        viewModelScope.launch {
            mutationState.update {
                it.copy(
                    isMutating = true,
                    pendingRetentionOverride = policy,
                    errorMessage = null,
                    statusMessage = null
                )
            }
            userRepository.updateHistoryRetentionPolicy(authenticatedUser.uid, policy).fold(
                onSuccess = {
                    var prunedCount = 0
                    val days = policy.retentionDays
                    if (days != null) {
                        prunedCount = conversationRepository
                            .pruneOlderThanDays(authenticatedUser.uid, days)
                            .getOrDefault(0)
                    }
                    val message = buildString {
                        append("History retention set to ${policy.label}.")
                        if (prunedCount > 0) {
                            append(" Pruned $prunedCount expired conversation${if (prunedCount == 1) "" else "s"}.")
                        }
                    }
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            pendingRetentionOverride = null,
                            statusMessage = message
                        )
                    }
                },
                onFailure = { error ->
                    mutationState.update {
                        it.copy(
                            isMutating = false,
                            pendingRetentionOverride = null,
                            errorMessage = friendlyFirestoreErrorMessage(
                                error,
                                fallback = "Could not update history retention policy."
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Removes all `/users/{uid}/conversations` documents BEFORE permanent Firebase Auth deletion
     * so no orphaned subcollection records remain.
     */
    suspend fun deleteAllConversationsForAccountDeletion(): Result<Int> {
        mutationState.update { it.copy(sessionOnlyRecords = emptyList()) }
        return conversationRepository.clearAllConversations(authenticatedUser.uid)
    }

    fun clearStatusMessages() {
        mutationState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private fun resolveCurrentPolicy(): HistoryRetentionPolicy {
        return mutationState.value.pendingRetentionOverride
            ?: profileFlow.value?.resolvedHistoryRetentionPolicy
            ?: HistoryRetentionPolicy.DAYS_30
    }

    companion object {
        fun provideFactory(
            context: Context,
            authenticatedUser: AuthenticatedUser
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val appContext = context.applicationContext
                return ConversationHistoryViewModel(
                    conversationRepository = FirestoreConversationRepository(appContext),
                    userRepository = FirestoreUserRepository(appContext),
                    authenticatedUser = authenticatedUser
                ) as T
            }
        }
    }
}
