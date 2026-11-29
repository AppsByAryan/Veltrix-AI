package com.example

import com.example.core.memory.MemoryManager
import com.example.core.memory.MemorySafetyFilter
import com.example.core.memory.MemorySafetyResult
import com.example.data.memory.MemoryRepository
import com.example.data.user.UserRepository
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.MemoryCandidate
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryConstraints
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySaveOutcome
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.core.supabase.SupabaseApiException
import com.example.ui.memory.MemoryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryManagerAndViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeUserRepo: FakeUserRepo
    private lateinit var fakeMemoryRepo: FakeMemoryRepo
    private lateinit var memoryManager: MemoryManager

    private val alice = AuthenticatedUser(
        uid = "uid-alice-stage3",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = null
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeUserRepo = FakeUserRepo()
        fakeMemoryRepo = FakeMemoryRepo()
        memoryManager = MemoryManager(fakeUserRepo, fakeMemoryRepo)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `automatically initialises new user memory profile once without duplicates`() = runTest {
        val freshProfile = UserProfile(
            uid = alice.uid,
            displayName = "Aarav Sharma",
            preferredLanguage = AssistantLanguage.HINGLISH.name,
            responseStyle = ResponseStyle.BALANCED.name,
            memoryEnabled = true,
            memoryInitialized = false
        )
        fakeUserRepo.seed(freshProfile)

        val firstReport = memoryManager.initializeMemoryProfileForUser(alice, freshProfile).getOrThrow()
        assertTrue(firstReport.newlyInitialized)
        assertTrue(firstReport.memoryEnabled)
        assertTrue(firstReport.baselineSeeded)
        assertEquals(1, firstReport.existingMemoryCount)
        assertTrue(fakeUserRepo.profileFlow.value!!.memoryInitialized)
        assertEquals(1, fakeMemoryRepo.stored.size)
        assertEquals(MemoryManager.BASELINE_LANGUAGE_STYLE_KEY, fakeMemoryRepo.stored.first().normalizedKey)

        // Calling again with initialized profile must NOT create duplicates
        val updatedProfile = fakeUserRepo.profileFlow.value!!
        val secondReport = memoryManager.initializeMemoryProfileForUser(alice, updatedProfile).getOrThrow()
        assertFalse(secondReport.newlyInitialized)
        assertFalse(secondReport.baselineSeeded)
        assertEquals(1, fakeMemoryRepo.stored.size)
    }

    @Test
    fun `preserves existing memories and paused setting for returning users`() = runTest {
        val returningProfile = UserProfile(
            uid = alice.uid,
            displayName = "Aarav Sharma",
            memoryEnabled = false,
            memoryInitialized = true
        )
        fakeUserRepo.seed(returningProfile)
        fakeMemoryRepo.seed(
            MemoryItem(
                id = "mem-existing-1",
                uid = alice.uid,
                category = MemoryCategory.EDUCATIONAL_GOAL.name,
                content = "Preparing for JEE Advanced Physics",
                normalizedKey = "educational_goal:preparing_for_jee_advanced_physics",
                source = MemorySource.CONVERSATION.name
            )
        )

        val report = memoryManager.initializeMemoryProfileForUser(alice, returningProfile).getOrThrow()
        assertFalse(report.newlyInitialized)
        assertFalse(report.memoryEnabled)
        assertFalse(report.baselineSeeded)
        assertEquals(1, report.existingMemoryCount)
        assertEquals(1, fakeMemoryRepo.stored.size)
        assertFalse(fakeUserRepo.profileFlow.value!!.memoryEnabled)
    }

    @Test
    fun `MemorySafetyFilter blocks passwords, OTPs, cards, tokens, and government IDs`() {
        val sensitiveInputs = listOf(
            "My password is SuperSecret123!",
            "Remember my UPI PIN 4829",
            "My card number is 4532 1488 0343 6467",
            "API key sk-1234567890abcdef12345678",
            "Aadhaar 1234 5678 9012",
            "OTP: 849201"
        )
        sensitiveInputs.forEach { secret ->
            val result = MemorySafetyFilter.inspect(secret)
            assertTrue("Expected sensitive input to be blocked: $secret", result is MemorySafetyResult.Blocked)
        }

        val safeInputs = listOf(
            "Prefers concise Kotlin and Jetpack Compose examples",
            "Studying Class 12 Calculus for board exams",
            "Working on a robotics competition line-follower bot"
        )
        safeInputs.forEach { safe ->
            val result = MemorySafetyFilter.inspect(safe)
            assertEquals("Expected safe input to be allowed: $safe", MemorySafetyResult.Allowed, result)
        }
    }

    @Test
    fun `extractUsefulCandidates ignores routine questions and captures explicit goals and projects`() {
        assertTrue(memoryManager.extractUsefulCandidates("What time is it right now?").isEmpty())
        assertTrue(memoryManager.extractUsefulCandidates("Remember my password is hello123").isEmpty())

        val candidates = memoryManager.extractUsefulCandidates(
            "I am working on an Android AI assistant and I prefer concise explanations."
        )
        assertEquals(2, candidates.size)
        assertTrue(candidates.any { it.category == MemoryCategory.PROJECT })
        assertTrue(candidates.any { it.category == MemoryCategory.PREFERENCE })
    }

    @Test
    fun `disabling memory stops new saves without deleting existing memories`() = runTest {
        fakeMemoryRepo.seed(
            MemoryItem(
                id = "mem-1",
                uid = alice.uid,
                category = MemoryCategory.INTEREST.name,
                content = "Interested in astronomy",
                normalizedKey = "interest:interested_in_astronomy",
                source = MemorySource.USER_EXPLICIT.name
            )
        )

        val outcome = memoryManager.saveUsefulMemory(
            userId = alice.uid,
            candidate = MemoryCandidate(
                category = MemoryCategory.PROJECT,
                content = "Building a telescope mount",
                source = MemorySource.CONVERSATION
            ),
            memoryEnabled = false
        ).getOrThrow()

        assertEquals(MemorySaveOutcome.SkippedDisabled, outcome)
        assertEquals(1, fakeMemoryRepo.stored.size)
    }

    @Test
    fun `MemoryViewModel auto-initialises on sign-in, shows notice, toggles memory, and saves confirmed candidate`() = runTest {
        fakeUserRepo.seed(
            UserProfile(
                uid = alice.uid,
                displayName = "Aarav Sharma",
                preferredLanguage = AssistantLanguage.ENGLISH.name,
                responseStyle = ResponseStyle.BALANCED.name,
                memoryEnabled = true,
                memoryInitialized = false
            )
        )

        var persistedDismiss = false
        val vm = MemoryViewModel(
            memoryManager = memoryManager,
            userRepository = fakeUserRepo,
            authenticatedUser = alice,
            onPersistNoticeDismissed = { _, dismissed -> persistedDismiss = dismissed }
        )

        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val ready = vm.uiState.value as MemoryUiState.Ready
        assertTrue(ready.memoryInitialized)
        assertTrue(ready.memoryEnabled)
        assertTrue(ready.showPersonalizationNotice)
        assertEquals(1, ready.memories.size)

        // Dismiss personalisation notice
        vm.dismissPersonalizationNotice()
        advanceUntilIdle()
        assertTrue(persistedDismiss)
        assertFalse((vm.uiState.value as MemoryUiState.Ready).showPersonalizationNotice)

        // Process explicit useful user message -> saved & confirmed
        vm.processUserMessageForMemory("Remember that I prefer step-by-step physics derivations.")
        advanceUntilIdle()
        assertEquals(2, (vm.uiState.value as MemoryUiState.Ready).memories.size)

        // Toggle Memory OFF -> preserves existing 2 memories
        vm.setMemoryEnabled(false)
        advanceUntilIdle()
        val paused = vm.uiState.value as MemoryUiState.Ready
        assertFalse(paused.memoryEnabled)
        assertEquals(2, paused.memories.size)

        // Account deletion cleanup removes all memories
        val cleared = vm.deleteAllMemoriesForAccountDeletion().getOrThrow()
        assertEquals(2, cleared)
        assertTrue(fakeMemoryRepo.stored.isEmpty())

        job.cancel()
    }

    @Test
    fun `MemoryViewModel two-tier Flow unwrapping handles Supabase permission errors gracefully`() = runTest {
        fakeUserRepo.seed(
            UserProfile(
                uid = alice.uid,
                displayName = "Aarav Sharma",
                memoryEnabled = true,
                memoryInitialized = true
            )
        )
        fakeMemoryRepo.streamError = CancellationException("Cancelled by RLS").apply {
            initCause(
                SupabaseApiException(
                    statusCode = 403,
                    reason = "PERMISSION_DENIED",
                    message = "Row-level security policy violation"
                )
            )
        }

        val vm = MemoryViewModel(
            memoryManager = memoryManager,
            userRepository = fakeUserRepo,
            authenticatedUser = alice
        )

        val job = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue("Expected Error state, got $state", state is MemoryUiState.Error)
        assertTrue((state as MemoryUiState.Error).message.contains("row-level security", ignoreCase = true))

        job.cancel()
    }

    private class FakeUserRepo : UserRepository {
        val profileFlow = MutableStateFlow<UserProfile?>(null)

        fun seed(profile: UserProfile) {
            profileFlow.value = profile
        }

        override fun observeUserProfile(userId: String): Flow<UserProfile?> = profileFlow

        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> = Result.success(profileFlow.value!!)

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
        ): Result<Unit> {
            val current = profileFlow.value ?: return Result.failure(IllegalStateException("Missing profile"))
            profileFlow.value = current.copy(
                memoryEnabled = memoryEnabled ?: current.memoryEnabled,
                memoryInitialized = memoryInitialized ?: current.memoryInitialized
            )
            return Result.success(Unit)
        }

        override suspend fun deleteUserProfile(userId: String): Result<Unit> {
            profileFlow.value = null
            return Result.success(Unit)
        }
    }

    private class FakeMemoryRepo : MemoryRepository {
        val stored = mutableListOf<MemoryItem>()
        private val stream = MutableStateFlow<List<MemoryItem>>(emptyList())
        private var nextId = 1
        var streamError: Throwable? = null

        fun seed(item: MemoryItem) {
            stored.add(item)
            stream.value = stored.toList()
        }

        override fun observeMemories(userId: String): Flow<List<MemoryItem>> {
            val forced = streamError
            if (forced != null) {
                return flow { throw forced }
            }
            return stream
        }

        override suspend fun getMemoriesOnce(userId: String): Result<List<MemoryItem>> =
            Result.success(stored.toList())

        override suspend fun createMemory(
            userId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            source: MemorySource,
            confidence: Double,
            pinned: Boolean,
            deterministicDocId: String?
        ): Result<MemoryItem> {
            val id = deterministicDocId ?: "mem_${nextId++}"
            stored.removeAll { it.id == id }
            val item = MemoryItem(
                id = id,
                uid = userId,
                category = category.name,
                content = content.trim(),
                normalizedKey = normalizedKey,
                source = source.name,
                confidence = confidence,
                pinned = pinned
            )
            stored.add(0, item)
            stream.value = stored.toList()
            return Result.success(item)
        }

        override suspend fun updateMemory(
            userId: String,
            memoryId: String,
            category: MemoryCategory,
            content: String,
            normalizedKey: String,
            confidence: Double?,
            pinned: Boolean?
        ): Result<Unit> {
            val index = stored.indexOfFirst { it.id == memoryId }
            if (index < 0) return Result.failure(IllegalStateException("Not found"))
            val existing = stored[index]
            stored[index] = existing.copy(
                category = category.name,
                content = content.trim(),
                normalizedKey = normalizedKey,
                confidence = confidence ?: existing.confidence,
                pinned = pinned ?: existing.pinned
            )
            stream.value = stored.toList()
            return Result.success(Unit)
        }

        override suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
            stored.removeAll { it.id == memoryId }
            stream.value = stored.toList()
            return Result.success(Unit)
        }

        override suspend fun clearAllMemories(userId: String): Result<Int> {
            val count = stored.size
            stored.clear()
            stream.value = emptyList()
            return Result.success(count)
        }

        override suspend fun touchLastReferenced(userId: String, memoryIds: List<String>): Result<Unit> =
            Result.success(Unit)
    }
}
