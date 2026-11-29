package com.example

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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

    private val userAlpha = AuthenticatedUser(
        uid = "uid-alpha-001",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = "https://example.com/aarav.jpg",
        isEmailVerified = true,
        providerId = "email_otp"
    )

    private val userBeta = AuthenticatedUser(
        uid = "uid-beta-002",
        displayName = "Meera Patel",
        email = "meera@veltrix.test",
        photoUrl = null,
        isEmailVerified = true,
        providerId = "email_otp"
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
    fun `reactive Supabase authStateFlow transitions from Unauthenticated to Authenticated`() = runTest {
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)

        fakeRepo.setSignedInUser(userAlpha)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isBusy)
        assertNull(state.errorMessage)
        assertEquals(AuthState.Authenticated(userAlpha), state.authState)
        assertEquals("Aarav", userAlpha.firstName)
        assertEquals("AS", userAlpha.initials)
        assertEquals("Email OTP", userAlpha.authProviderLabel)
    }

    @Test
    fun `persisted Supabase session restores immediately on cold start`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)
        assertNotNull(vm.getOrCreateSessionStoreOwner(userAlpha.uid).viewModelStore)
    }

    @Test
    fun `switching authenticated UID clears prior UID ViewModelStore immediately`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        val ownerAlpha = vm.getOrCreateSessionStoreOwner(userAlpha.uid)
        val vmAlpha = ViewModelProvider(ownerAlpha)[TrackedVm::class.java]
        assertFalse(vmAlpha.cleared)

        fakeRepo.setSignedInUser(userBeta)
        advanceUntilIdle()

        assertTrue("Previous user's ViewModelStore must clear on account switch", vmAlpha.cleared)
        assertEquals(AuthState.Authenticated(userBeta), vm.uiState.value.authState)

        val ownerBeta = vm.getOrCreateSessionStoreOwner(userBeta.uid)
        val vmBeta = ViewModelProvider(ownerBeta)[TrackedVm::class.java]
        assertFalse(vmBeta.cleared)
        assertFalse(vmAlpha === vmBeta)
    }

    @Test
    fun `signOut clears session, resets UID store, and surfaces safe status`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        val owner = vm.getOrCreateSessionStoreOwner(userAlpha.uid)
        val tracked = ViewModelProvider(owner)[TrackedVm::class.java]

        vm.signOut()
        advanceUntilIdle()

        assertTrue(tracked.cleared)
        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(1, fakeRepo.signOutCount)
        assertEquals("Signed out safely.", vm.uiState.value.infoMessage)
    }

    @Test
    fun `two-step account deletion removes user and returns to Unauthenticated`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextDeleteResult = AuthActionResult.Success(null)
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.requestDeleteAccount()
        assertTrue(vm.uiState.value.showDeleteAccountDialog)

        vm.confirmDeleteAccount()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.showDeleteAccountDialog)
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
        assertEquals(1, fakeRepo.deleteCount)
        assertTrue(vm.uiState.value.infoMessage.orEmpty().contains("permanently deleted", ignoreCase = true))
    }

    @Test
    fun `account deletion failure keeps session active and surfaces error`() = runTest {
        fakeRepo.setSignedInUser(userAlpha)
        fakeRepo.nextDeleteResult = AuthActionResult.Failure("Unable to reach delete-user-account edge function")
        val vm = AuthViewModel(fakeRepo)
        advanceUntilIdle()

        vm.confirmDeleteAccount()
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(userAlpha), vm.uiState.value.authState)
        assertEquals("Unable to reach delete-user-account edge function", vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isBusy)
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

    class TrackedVm : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
            super.onCleared()
        }
    }

    private class FakeAuthRepository : AuthRepository {
        private val stateFlow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)
        override val authStateFlow: Flow<AuthState> = stateFlow
        override val currentUser: AuthenticatedUser?
            get() = (stateFlow.value as? AuthState.Authenticated)?.user

        var nextSignOutResult: AuthActionResult = AuthActionResult.Success(null)
        var nextDeleteResult: AuthActionResult = AuthActionResult.Success(null)

        var signOutCount = 0
        var deleteCount = 0

        fun setSignedInUser(user: AuthenticatedUser?) {
            stateFlow.value = if (user != null) AuthState.Authenticated(user) else AuthState.Unauthenticated
        }

        override suspend fun signOut(): AuthActionResult {
            signOutCount++
            stateFlow.value = AuthState.Unauthenticated
            return nextSignOutResult
        }

        override suspend fun deleteAccount(): AuthActionResult {
            deleteCount++
            val result = nextDeleteResult
            if (result is AuthActionResult.Success) {
                stateFlow.value = AuthState.Unauthenticated
            }
            return result
        }
    }
}
