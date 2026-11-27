package com.example

import com.example.data.auth.AuthHost
import com.example.data.auth.AuthRepository
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.ui.auth.AuthViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeRepo: FakeAuthRepository
    private val fakeHost = object : AuthHost {}

    private val userAlpha = AuthenticatedUser(
        uid = "uid-alpha-001",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = "https://example.com/aarav.jpg",
        isEmailVerified = true
    )

    private val userBeta = AuthenticatedUser(
        uid = "uid-beta-002",
        displayName = "Meera Patel",
        email = "meera@veltrix.test",
        photoUrl = null,
        isEmailVerified = true
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeAuthRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `interactive Google Sign-In updates state to Authenticated with Firebase UID`() = runTest {
        fakeRepo.nextSignInResult = AuthActionResult.Success(userAlpha)
        val vm = AuthViewModel(fakeRepo)

        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)

        vm.signInWithGoogle(fakeHost)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isBusy)
        assertNull(state.errorMessage)
        assertEquals(AuthState.Authenticated(userAlpha), state.authState)
        assertEquals("Aarav", userAlpha.firstName)
        assertEquals("AS", userAlpha.initials)
    }

    @Test
    fun `cancelled Google Sign-In resets busy flag and keeps unauthenticated state`() = runTest {
        fakeRepo.nextSignInResult = AuthActionResult.Cancelled
        val vm = AuthViewModel(fakeRepo)

        vm.signInWithGoogle(fakeHost)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isBusy)
        assertEquals(AuthState.Unauthenticated, state.authState)
        assertNull(state.errorMessage)
        assertNotNull(state.infoMessage)
    }

    @Test
    fun `failed Google Sign-In surfaces error message cleanly`() = runTest {
        fakeRepo.nextSignInResult = AuthActionResult.Failure("Network timeout during Google OAuth")
        val vm = AuthViewModel(fakeRepo)

        vm.signInWithGoogle(fakeHost)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isBusy)
        assertEquals(AuthState.Unauthenticated, state.authState)
        assertEquals("Network timeout during Google OAuth", state.errorMessage)
    }

    @Test
    fun `switchAccount transitions smoothly to new Firebase UID`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextSwitchResult = AuthActionResult.Success(userBeta)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)

        vm.switchAccount(fakeHost)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userBeta), vm.uiState.value.authState)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `signOut clears session and blocks silent auto sign-in replay`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.signOut()
        advanceUntilIdle()

        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
        assertTrue(vm.uiState.value.hasAttemptedSilentSignIn)
        assertEquals(1, fakeRepo.signOutCount)
    }

    @Test
    fun `two-step account deletion removes user and returns to Unauthenticated`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextDeleteResult = AuthActionResult.Success(null)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.requestDeleteAccount()
        assertTrue(vm.uiState.value.showDeleteAccountDialog)

        vm.confirmDeleteAccount(fakeHost)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.showDeleteAccountDialog)
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
        assertEquals(1, fakeRepo.deleteCount)
    }

    @Test
    fun `account deletion failure keeps session active and surfaces error`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextDeleteResult = AuthActionResult.Failure("Recent login verification failed")
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.confirmDeleteAccount(fakeHost)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)
        assertEquals("Recent login verification failed", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `confirmDeleteAccount invokes cloud profile cleanup before deleting auth account`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextDeleteResult = AuthActionResult.Success(null)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        val events = mutableListOf<String>()
        vm.confirmDeleteAccount(fakeHost) { uid ->
            assertEquals(userAlpha.uid, uid)
            assertEquals(0, fakeRepo.deleteCount)
            events += "cloud_profile_deleted"
            Result.success(Unit)
        }
        advanceUntilIdle()

        assertEquals(listOf("cloud_profile_deleted"), events)
        assertEquals(1, fakeRepo.deleteCount)
        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
    }

    @Test
    fun `confirmDeleteAccount aborts auth deletion if cloud profile cleanup fails`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.confirmDeleteAccount(fakeHost) {
            Result.failure(IllegalStateException("Offline: could not remove cloud profile"))
        }
        advanceUntilIdle()

        assertEquals(0, fakeRepo.deleteCount)
        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)
        assertEquals("Offline: could not remove cloud profile", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isBusy)
    }

    @Test
    fun `silent sign-in runs once and authenticates returning user`() = runTest {
        fakeRepo.nextSilentResult = AuthActionResult.Success(userAlpha)
        val vm = AuthViewModel(fakeRepo)

        vm.attemptSilentSignInIfNeeded(fakeHost)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)
        assertEquals(1, fakeRepo.silentSignInCount)

        // Subsequent call must be a no-op
        vm.attemptSilentSignInIfNeeded(fakeHost)
        advanceUntilIdle()
        assertEquals(1, fakeRepo.silentSignInCount)
    }

    @Test
    fun `AuthenticatedUser derives safe firstName and initials fallbacks`() {
        val emailOnly = AuthenticatedUser(
            uid = "u-1",
            displayName = null,
            email = "developer@veltrix.ai",
            photoUrl = null
        )
        assertEquals("developer", emailOnly.firstName)
        assertEquals("DE", emailOnly.initials)

        val emptyProfile = AuthenticatedUser(
            uid = "u-2",
            displayName = "   ",
            email = null,
            photoUrl = null
        )
        assertEquals("Explorer", emptyProfile.firstName)
        assertEquals("VX", emptyProfile.initials)
    }

    private class FakeAuthRepository : AuthRepository {
        private val userFlow = MutableStateFlow<AuthenticatedUser?>(null)
        override val authStateFlow: Flow<AuthenticatedUser?> = userFlow
        override val currentUser: AuthenticatedUser? get() = userFlow.value

        var nextSilentResult: AuthActionResult = AuthActionResult.Cancelled
        var nextSignInResult: AuthActionResult = AuthActionResult.Cancelled
        var nextSwitchResult: AuthActionResult = AuthActionResult.Cancelled
        var nextDeleteResult: AuthActionResult = AuthActionResult.Success(null)

        var silentSignInCount = 0
        var signOutCount = 0
        var deleteCount = 0

        fun setSignedInUser(user: AuthenticatedUser?) {
            userFlow.value = user
        }

        override suspend fun attemptSilentSignIn(host: AuthHost): AuthActionResult {
            silentSignInCount++
            val result = nextSilentResult
            if (result is AuthActionResult.Success) {
                userFlow.value = result.user
            }
            return result
        }

        override suspend fun signInWithGoogle(host: AuthHost): AuthActionResult {
            val result = nextSignInResult
            if (result is AuthActionResult.Success) {
                userFlow.value = result.user
            }
            return result
        }

        override suspend fun switchAccount(host: AuthHost): AuthActionResult {
            val result = nextSwitchResult
            if (result is AuthActionResult.Success) {
                userFlow.value = result.user
            }
            return result
        }

        override suspend fun signOut(): Result<Unit> {
            signOutCount++
            userFlow.value = null
            return Result.success(Unit)
        }

        override suspend fun deleteAccount(host: AuthHost): AuthActionResult {
            deleteCount++
            val result = nextDeleteResult
            if (result is AuthActionResult.Success) {
                userFlow.value = null
            }
            return result
        }
    }
}
