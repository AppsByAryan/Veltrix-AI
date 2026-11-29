package com.example

import com.example.data.user.UserRepository
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileConstraints
import com.example.domain.model.UserProfileUiState
import com.example.core.supabase.SupabaseApiException
import com.example.ui.profile.UserProfileViewModel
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserProfileViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepo: FakeUserRepository

    private val alice = AuthenticatedUser(
        uid = "uid-alice-001",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = "https://example.com/aarav.jpg",
        isEmailVerified = true
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeUserRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initializes new user profile automatically on sign-in and streams Ready state`() = runTest {
        val vm = UserProfileViewModel(
            userRepository = fakeRepo,
            authenticatedUser = alice,
            initialLanguage = AssistantLanguage.HINGLISH,
            initialEducationMode = true,
            initialSchoolMode = false
        )

        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertEquals(1, fakeRepo.ensureCallCount)
        val state = vm.uiState.value
        assertTrue("Expected Ready state, got $state", state is UserProfileUiState.Ready)
        val profile = (state as UserProfileUiState.Ready).profile
        assertEquals(alice.uid, profile.uid)
        assertEquals("Aarav Sharma", profile.displayName)
        assertEquals(AssistantLanguage.HINGLISH, profile.resolvedLanguage)
        assertEquals(ResponseStyle.BALANCED, profile.resolvedResponseStyle)
        assertEquals(UserProfileConstraints.ROLE_STANDARD, profile.accountRole)
        assertTrue(profile.educationModeEnabled)
        assertFalse(profile.schoolModeRestricted)

        collectorJob.cancel()
    }

    @Test
    fun `preserves existing profile preferences for returning users without creating duplicates`() = runTest {
        fakeRepo.seedProfile(
            UserProfile(
                uid = alice.uid,
                displayName = "Custom Name",
                email = alice.email,
                preferredLanguage = AssistantLanguage.HINDI.name,
                responseStyle = ResponseStyle.EDUCATIONAL.name,
                educationModeEnabled = true,
                schoolModeRestricted = true
            )
        )

        val vm = UserProfileViewModel(
            userRepository = fakeRepo,
            authenticatedUser = alice,
            initialLanguage = AssistantLanguage.ENGLISH,
            initialEducationMode = false,
            initialSchoolMode = false
        )

        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val state = vm.uiState.value as UserProfileUiState.Ready
        assertEquals("Custom Name", state.profile.displayName)
        assertEquals(AssistantLanguage.HINDI, state.profile.resolvedLanguage)
        assertEquals(ResponseStyle.EDUCATIONAL, state.profile.resolvedResponseStyle)
        assertTrue(state.profile.schoolModeRestricted)
        assertEquals(1, fakeRepo.storedProfiles.size)

        collectorJob.cancel()
    }

    @Test
    fun `validates display name bounds before writing and updates cloud profile cleanly`() = runTest {
        val vm = UserProfileViewModel(fakeRepo, alice)
        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Blank display name rejected locally without touching repository
        vm.updateDisplayName("   ")
        advanceUntilIdle()
        val afterBlank = vm.uiState.value as UserProfileUiState.Ready
        assertNotNull(afterBlank.errorMessage)
        assertEquals(0, fakeRepo.updateNameCallCount)

        // Valid display name updates Supabase profile
        vm.updateDisplayName("Dr. Aarav Sharma")
        advanceUntilIdle()
        val afterValid = vm.uiState.value as UserProfileUiState.Ready
        assertEquals("Dr. Aarav Sharma", afterValid.profile.displayName)
        assertEquals(1, fakeRepo.updateNameCallCount)
        assertEquals("Cloud profile name updated.", afterValid.feedbackMessage)

        collectorJob.cancel()
    }

    @Test
    fun `updates response style, language, and education toggles in Supabase`() = runTest {
        val vm = UserProfileViewModel(fakeRepo, alice)
        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        vm.updateResponseStyle(ResponseStyle.CONCISE)
        vm.syncLanguagePreference(AssistantLanguage.HINDI)
        vm.syncEducationMode(true)
        vm.syncSchoolMode(true)
        advanceUntilIdle()

        val profile = (vm.uiState.value as UserProfileUiState.Ready).profile
        assertEquals(ResponseStyle.CONCISE, profile.resolvedResponseStyle)
        assertEquals(AssistantLanguage.HINDI, profile.resolvedLanguage)
        assertTrue(profile.educationModeEnabled)
        assertTrue(profile.schoolModeRestricted)

        collectorJob.cancel()
    }

    @Test
    fun `two-tier Flow unwrapping catches CancellationException wrapping SupabaseApiException`() = runTest {
        val wrappedPermissionError = CancellationException(
            "Stream cancelled by row-level security error"
        ).apply {
            initCause(
                SupabaseApiException(
                    statusCode = 403,
                    reason = "PERMISSION_DENIED",
                    message = "Row-level security policy violation"
                )
            )
        }
        fakeRepo.streamError = wrappedPermissionError

        val vm = UserProfileViewModel(fakeRepo, alice)
        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue("Expected Error state, got $state", state is UserProfileUiState.Error)
        assertTrue((state as UserProfileUiState.Error).message.contains("row-level security", ignoreCase = true))

        collectorJob.cancel()
    }

    @Test
    fun `deleteCloudProfile removes stored profile document before auth account deletion`() = runTest {
        val vm = UserProfileViewModel(fakeRepo, alice)
        val collectorJob = launch { vm.uiState.collect() }
        advanceUntilIdle()

        assertTrue(fakeRepo.storedProfiles.containsKey(alice.uid))

        val result = vm.deleteCloudProfile()
        assertTrue(result.isSuccess)
        assertFalse(fakeRepo.storedProfiles.containsKey(alice.uid))
        assertEquals(1, fakeRepo.deleteCallCount)

        collectorJob.cancel()
    }

    private class FakeUserRepository : UserRepository {
        val storedProfiles = linkedMapOf<String, UserProfile>()
        private val stream = MutableStateFlow<UserProfile?>(null)

        var ensureCallCount = 0
        var updateNameCallCount = 0
        var deleteCallCount = 0
        var streamError: Throwable? = null

        fun seedProfile(profile: UserProfile) {
            storedProfiles[profile.uid] = profile
            stream.value = profile
        }

        override fun observeUserProfile(userId: String): Flow<UserProfile?> {
            val forcedError = streamError
            if (forcedError != null) {
                return flow { throw forcedError }
            }
            return stream
        }

        override suspend fun ensureUserProfile(
            user: AuthenticatedUser,
            defaultLanguage: AssistantLanguage,
            defaultEducationMode: Boolean,
            defaultSchoolMode: Boolean
        ): Result<UserProfile> {
            ensureCallCount++
            val existing = storedProfiles[user.uid]
            if (existing != null) {
                stream.value = existing
                return Result.success(existing)
            }
            val created = UserProfile(
                uid = user.uid,
                displayName = user.displayName ?: user.firstName,
                email = user.email,
                photoUrl = user.photoUrl,
                preferredLanguage = defaultLanguage.name,
                responseStyle = ResponseStyle.BALANCED.name,
                accountRole = UserProfileConstraints.ROLE_STANDARD,
                memoryEnabled = true,
                memoryInitialized = false,
                educationModeEnabled = defaultEducationMode,
                schoolModeRestricted = defaultSchoolMode
            )
            storedProfiles[user.uid] = created
            stream.value = created
            return Result.success(created)
        }

        override suspend fun updateDisplayName(userId: String, displayName: String): Result<Unit> {
            updateNameCallCount++
            val existing = storedProfiles[userId] ?: return Result.failure(IllegalStateException("Missing"))
            val updated = existing.copy(displayName = displayName.trim())
            storedProfiles[userId] = updated
            stream.value = updated
            return Result.success(Unit)
        }

        override suspend fun updateAssistantPreferences(
            userId: String,
            preferredLanguage: AssistantLanguage?,
            responseStyle: ResponseStyle?,
            educationModeEnabled: Boolean?,
            schoolModeRestricted: Boolean?
        ): Result<Unit> {
            val existing = storedProfiles[userId] ?: return Result.failure(IllegalStateException("Missing"))
            val updated = existing.copy(
                preferredLanguage = preferredLanguage?.name ?: existing.preferredLanguage,
                responseStyle = responseStyle?.name ?: existing.responseStyle,
                educationModeEnabled = educationModeEnabled ?: existing.educationModeEnabled,
                schoolModeRestricted = schoolModeRestricted ?: existing.schoolModeRestricted
            )
            storedProfiles[userId] = updated
            stream.value = updated
            return Result.success(Unit)
        }

        override suspend fun updateMemorySettings(
            userId: String,
            memoryEnabled: Boolean?,
            memoryInitialized: Boolean?
        ): Result<Unit> {
            val existing = storedProfiles[userId] ?: return Result.failure(IllegalStateException("Missing"))
            val updated = existing.copy(
                memoryEnabled = memoryEnabled ?: existing.memoryEnabled,
                memoryInitialized = memoryInitialized ?: existing.memoryInitialized
            )
            storedProfiles[userId] = updated
            stream.value = updated
            return Result.success(Unit)
        }

        override suspend fun deleteUserProfile(userId: String): Result<Unit> {
            deleteCallCount++
            storedProfiles.remove(userId)
            stream.value = null
            return Result.success(Unit)
        }
    }
}
