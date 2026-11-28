package com.example

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.firebase.sanitizeEmailForDiagnosticLog
import com.example.core.memory.MemoryManager
import com.example.data.auth.AuthHost
import com.example.data.auth.AuthRepository
import com.example.data.conversations.ConversationRepository
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.ConversationRecord
import com.example.domain.model.ConversationSourceChannel
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileUiState
import com.example.ui.auth.AuthViewModel
import com.example.ui.conversations.ConversationHistoryViewModel
import com.example.ui.memory.MemoryViewModel
import com.example.ui.profile.UserProfileViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProductionAuditVerificationTest {

    private val testDispatcher = StandardTestDispatcher()

    private val testUser = AuthenticatedUser(
        uid = "audit_uid_001",
        displayName = "Aarav Sharma",
        email = "aarav.sharma@veltrix.test",
        photoUrl = null,
        isEmailVerified = true,
        providerId = "google.com"
    )

    private val fakeHost = object : AuthHost {}

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `confirmDeleteAccount never wipes Firestore data when recent login re-auth is cancelled`() = runTest {
        val repo = AuditFakeAuthRepository(
            initialUser = testUser,
            recentLoginResult = AuthActionResult.Cancelled
        )
        val vm = AuthViewModel(repo)
        advanceUntilIdle()

        var firestoreCleanupCalled = false
        vm.confirmDeleteAccount(fakeHost) {
            firestoreCleanupCalled = true
            Result.success(Unit)
        }
        advanceUntilIdle()

        assertFalse("Firestore cleanup must NOT run if re-authentication was cancelled", firestoreCleanupCalled)
        assertEquals(0, repo.deleteAccountCalls)
        assertTrue(vm.uiState.value.authState is AuthState.Authenticated)
        assertTrue(vm.uiState.value.infoMessage?.contains("not modified") == true)
    }

    @Test
    fun `confirmDeleteAccount never wipes Firestore data when recent login re-auth fails`() = runTest {
        val repo = AuditFakeAuthRepository(
            initialUser = testUser,
            recentLoginResult = AuthActionResult.Failure("Mismatched Google account")
        )
        val vm = AuthViewModel(repo)
        advanceUntilIdle()

        var firestoreCleanupCalled = false
        vm.confirmDeleteAccount(fakeHost) {
            firestoreCleanupCalled = true
            Result.success(Unit)
        }
        advanceUntilIdle()

        assertFalse("Firestore cleanup must NOT run if re-authentication failed", firestoreCleanupCalled)
        assertEquals(0, repo.deleteAccountCalls)
        assertEquals("Mismatched Google account", vm.uiState.value.errorMessage)
    }

    @Test
    fun `UserProfileViewModel ensureProfileSynced restarts failed Firestore stream on retry`() = runTest {
        val repo = FlakyUserRepository(testUser)
        val vm = UserProfileViewModel(
            userRepository = repo,
            authenticatedUser = testUser
        )

        val collector = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertTrue(
            "Expected initial Error state after stream failure, got ${vm.uiState.value}",
            vm.uiState.value is UserProfileUiState.Error
        )

        repo.failNextObserve = false
        vm.ensureProfileSynced()
        advanceUntilIdle()

        val recovered = vm.uiState.value
        assertTrue("Expected Ready state after Retry Sync, got $recovered", recovered is UserProfileUiState.Ready)
        assertEquals(testUser.displayName, (recovered as UserProfileUiState.Ready).profile.displayName)
        collector.cancel()
    }

    @Test
    fun `MemoryViewModel retryInitialization restarts failed Firestore streams and recovers`() = runTest {
        val userRepo = FlakyUserRepository(testUser)
        val memRepo = FlakyMemoryRepository()
        val manager = MemoryManager(userRepo, memRepo)
        val vm = MemoryViewModel(
            memoryManager = manager,
            userRepository = userRepo,
            authenticatedUser = testUser
        )

        val collector = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertTrue(
            "Expected Error state when initial memory streams fail, got ${vm.uiState.value}",
            vm.uiState.value is MemoryUiState.Error
        )

        userRepo.failNextObserve = false
        memRepo.failNextObserve = false
        vm.retryInitialization()
        advanceUntilIdle()

        val recovered = vm.uiState.value
        assertTrue("Expected Ready state after retryInitialization, got $recovered", recovered is MemoryUiState.Ready)
        collector.cancel()
    }

    @Test
    fun `ConversationHistoryViewModel recovers via retrySync and clears SESSION_ONLY records offline`() = runTest {
        val userRepo = FlakyUserRepository(
            user = testUser,
            retentionPolicy = HistoryRetentionPolicy.SESSION_ONLY
        ).apply { failNextObserve = false }
        val convRepo = FlakyConversationRepository()
        val vm = ConversationHistoryViewModel(
            conversationRepository = convRepo,
            userRepository = userRepo,
            authenticatedUser = testUser
        )

        val collector = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertTrue(
            "Expected Error state after initial history stream failure, got ${vm.uiState.value}",
            vm.uiState.value is ConversationHistoryUiState.Error
        )

        // Retry restarts the stream cleanly
        convRepo.failNextObserve = false
        vm.retrySync()
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ConversationHistoryUiState.Ready)

        // Record a session-only turn and clear while cloud repo would fail
        convRepo.failClearAll = true
        vm.recordCompletedConversation(
            entry = ConversationEntry(
                id = "turn_1",
                title = "Offline physics question",
                userPrompt = "Explain inertia",
                assistantResponse = "Inertia resists changes in velocity.",
                timestampLabel = "Just now",
                language = AssistantLanguage.ENGLISH,
                safetyClassification = ActionSafetyLevel.LOW_RISK,
                modeTag = "Education"
            ),
            sourceChannel = ConversationSourceChannel.TEXT
        )
        advanceUntilIdle()

        val beforeClear = vm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(1, beforeClear.conversations.size)

        vm.clearAllConversations()
        advanceUntilIdle()

        val afterClear = vm.uiState.value as ConversationHistoryUiState.Ready
        assertEquals(0, afterClear.conversations.size)
        assertNull(afterClear.errorMessage)
        assertTrue(afterClear.statusMessage?.contains("Cleared 1 session conversation") == true)
        collector.cancel()
    }

    @Test
    fun `sanitizeEmailForDiagnosticLog redacts personal email in release builds`() {
        assertEquals(
            "aarav.sharma@veltrix.test",
            sanitizeEmailForDiagnosticLog("aarav.sharma@veltrix.test", isDebugBuild = true)
        )
        assertEquals(
            "***@veltrix.test",
            sanitizeEmailForDiagnosticLog("aarav.sharma@veltrix.test", isDebugBuild = false)
        )
        assertEquals(
            "[redacted]",
            sanitizeEmailForDiagnosticLog("not-an-email", isDebugBuild = false)
        )
        assertNull(sanitizeEmailForDiagnosticLog(null, isDebugBuild = false))
    }

    @Test
    fun `VeltrixDiagnostics redacts emails tokens and hashes raw UIDs`() {
        val rawUid = "firebase_secret_uid_987654321"
        val line = VeltrixDiagnostics.formatLine(
            event = "google_signin_failed",
            uid = rawUid,
            details = "user=alice@example.com token=Bearer eyJhbGciOiJIUzI1NiJ9.abc.def key=AIzaSyDummySecretValue1234567890"
        )

        assertFalse("Raw UID must never appear in diagnostic log", line.contains(rawUid))
        assertFalse("Email must never appear in diagnostic log", line.contains("alice@example.com"))
        assertFalse("JWT/Bearer token must never appear in diagnostic log", line.contains("eyJhbGci"))
        assertFalse("API key pattern must never appear in diagnostic log", line.contains("AIzaSyDummy"))
        assertTrue("Expected hashed uid# tag", line.contains("account=uid#"))
        assertTrue("Expected email redaction marker", line.contains("[redacted-email]"))
        assertTrue("Expected token redaction marker", line.contains("[redacted-token]"))
    }

    @Test
    fun `AuthViewModel clears UID-scoped ViewModelStore on sign-out and account switch while preserving across rotation`() = runTest {
        val userB = testUser.copy(uid = "audit_uid_002", displayName = "Meera Patel", email = "meera@veltrix.test")
        val repo = AuditFakeAuthRepository(
            initialUser = testUser,
            recentLoginResult = AuthActionResult.Success(testUser),
            switchTarget = userB
        )
        val vm = AuthViewModel(repo)
        advanceUntilIdle()

        // Same UID returns identical ViewModelStore (rotation-safe)
        val ownerA1 = vm.getOrCreateSessionStoreOwner(testUser.uid)
        val ownerA2 = vm.getOrCreateSessionStoreOwner(testUser.uid)
        val trackedVmA = ViewModelProvider(ownerA1)[TrackedSessionViewModel::class.java]
        val trackedVmASame = ViewModelProvider(ownerA2)[TrackedSessionViewModel::class.java]
        assertTrue("Same UID must reuse ViewModel across recompositions/rotation", trackedVmA === trackedVmASame)
        assertFalse(trackedVmA.wasCleared)

        // Switching to Account B clears Account A's ViewModelStore immediately
        vm.switchAccount(fakeHost)
        advanceUntilIdle()
        assertTrue("Switching accounts must clear Account A's ViewModels & listeners", trackedVmA.wasCleared)

        val ownerB = vm.getOrCreateSessionStoreOwner(userB.uid)
        val trackedVmB = ViewModelProvider(ownerB)[TrackedSessionViewModel::class.java]
        assertFalse(trackedVmB.wasCleared)
        assertFalse("Account B must receive a distinct ViewModel instance", trackedVmA === trackedVmB)

        // Signing out clears Account B's ViewModelStore immediately
        vm.signOut()
        advanceUntilIdle()
        assertTrue("Signing out must clear Account B's ViewModels & listeners", trackedVmB.wasCleared)
    }

    class TrackedSessionViewModel : ViewModel() {
        var wasCleared = false
        override fun onCleared() {
            wasCleared = true
            super.onCleared()
        }
    }

    private class AuditFakeAuthRepository(
        initialUser: AuthenticatedUser?,
        private val recentLoginResult: AuthActionResult,
        private val switchTarget: AuthenticatedUser? = null
    ) : AuthRepository {
        private val state = MutableStateFlow(initialUser)
        var deleteAccountCalls = 0

        override val authStateFlow: Flow<AuthenticatedUser?> = state
        override val currentUser: AuthenticatedUser? get() = state.value

        override suspend fun attemptSilentSignIn(host: AuthHost): AuthActionResult = AuthActionResult.Cancelled
        override suspend fun signInWithGoogle(host: AuthHost): AuthActionResult = AuthActionResult.Cancelled
        override suspend fun switchAccount(host: AuthHost): AuthActionResult {
            return if (switchTarget != null) {
                state.value = switchTarget
                AuthActionResult.Success(switchTarget)
            } else {
                AuthActionResult.Cancelled
            }
        }
        override suspend fun signOut(): Result<Unit> {
            state.value = null
            return Result.success(Unit)
        }

        override suspend fun ensureRecentLoginForDeletion(host: AuthHost): AuthActionResult = recentLoginResult

        override suspend fun deleteAccount(host: AuthHost): AuthActionResult {
            deleteAccountCalls++
            state.value = null
            return AuthActionResult.Success(null)
        }
    }

    private class FlakyUserRepository(
        user: AuthenticatedUser,
        retentionPolicy: HistoryRetentionPolicy = HistoryRetentionPolicy.DAYS_30
    ) : UserRepository {
        var failNextObserve = true
        private val storedProfile = MutableStateFlow(
            UserProfile(
                uid = user.uid,
                email = user.email,
                displayName = user.displayName ?: "VELTRIX User",
                photoUrl = user.photoUrl,
                preferredLanguage = AssistantLanguage.ENGLISH.name,
                responseStyle = ResponseStyle.BALANCED.name,
                memoryEnabled = true,
                memoryInitialized = true,
                historyRetentionPolicy = retentionPolicy.name
            )
        )

        override fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
            if (failNextObserve) {
                throw IllegalStateException("Transient Firestore stream disconnect")
            }
            emit(storedProfile.value)
        }

        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> = Result.success(storedProfile.value)

        override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun updateAssistantPreferences(
            userId: String,
            preferredLanguage: AssistantLanguage?,
            responseStyle: ResponseStyle?,
            educationModeEnabled: Boolean?,
            schoolModeRestricted: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateMemorySettings(
            userId: String,
            memoryEnabled: Boolean?,
            memoryInitialized: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun updateHistoryRetentionPolicy(
            userId: String,
            policy: HistoryRetentionPolicy
        ): Result<Unit> = Result.success(Unit)

        override suspend fun deleteUserProfile(userId: String): Result<Unit> = Result.success(Unit)
    }

    private class FlakyMemoryRepository : MemoryRepository {
        var failNextObserve = true

        override fun observeMemories(userId: String): Flow<List<MemoryItem>> = flow {
            if (failNextObserve) {
                throw IllegalStateException("Transient memory stream disconnect")
            }
            emit(emptyList())
        }

        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> =
            Result.success(emptyList())

        override suspend fun createMemory(
            userId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            source: MemorySource,
            confidence: Double,
            pinned: Boolean,
            deterministicDocId: String?
        ): Result<MemoryItem> = Result.failure(UnsupportedOperationException())

        override suspend fun updateMemory(
            userId: String,
            memoryId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            confidence: Double?,
            pinned: Boolean?
        ): Result<Unit> = Result.success(Unit)

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
            Result.success(Unit)

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearAllMemories(userId: String): Result<Int> = Result.success(0)
    }

    private class FlakyConversationRepository : ConversationRepository {
        var failNextObserve = true
        var failClearAll = false

        override fun observeConversations(userId: String, limit: Long): Flow<List<ConversationRecord>> = flow {
            if (failNextObserve) {
                throw IllegalStateException("Transient history stream disconnect")
            }
            emit(emptyList())
        }

        override suspend fun saveConversation(
            userId: String,
            title: String,
            userPrompt: String,
            assistantResponse: String,
            language: AssistantLanguage,
            safetyClassification: ActionSafetyLevel,
            modeTag: String,
            sourceChannel: ConversationSourceChannel
        ): Result<ConversationRecord> = Result.failure(IllegalStateException("Offline"))

        override suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun clearAllConversations(userId: String): Result<Int> {
            return if (failClearAll) {
                Result.failure(IllegalStateException("Cloud unavailable"))
            } else {
                Result.success(0)
            }
        }

        override suspend fun pruneOlderThanDays(
            userId: String,
            retentionDays: Int,
            nowEpochMillis: Long
        ): Result<Int> = Result.success(0)
    }
}
