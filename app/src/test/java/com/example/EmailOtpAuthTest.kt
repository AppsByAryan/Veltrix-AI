package com.example

import com.example.core.auth.EmailValidator
import com.example.data.auth.AuthRepository
import com.example.data.auth.EmailAuthRepository
import com.example.domain.model.AuthActionResult
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.EmailAuthStep
import com.example.domain.model.EmailOtpErrorReason
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
import com.example.ui.auth.AuthViewModel
import com.example.ui.auth.EmailAuthViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
class EmailOtpAuthTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakeEmailRepo: FakeEmailAuthRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeEmailRepo = FakeEmailAuthRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `EmailValidator normalizes valid emails and rejects malformed or header-injected inputs`() {
        assertEquals("aryan@veltrix.ai", EmailValidator.normalize("  Aryan@VELTRIX.AI "))
        assertTrue(EmailValidator.isValidEmail("student.one+school@edu.org"))
        assertFalse(EmailValidator.isValidEmail(""))
        assertFalse(EmailValidator.isValidEmail("invalid-email"))
        assertFalse(EmailValidator.isValidEmail("user@domain"))
        assertFalse(EmailValidator.isValidEmail("bad\r\n@veltrix.ai"))
        assertFalse(EmailValidator.isValidEmail("${"a".repeat(250)}@b.co"))

        assertEquals("482913", EmailValidator.sanitizeOtpInput("48-29 1399"))
        assertTrue(EmailValidator.isValidOtp("482913"))
        assertFalse(EmailValidator.isValidOtp("48291"))
    }

    @Test
    fun `sendOtp rejects invalid email client-side without calling Supabase Edge Functions`() = runTest {
        val vm = EmailAuthViewModel(fakeEmailRepo)

        vm.onEmailChanged("not-an-email")
        vm.sendOtp()
        advanceUntilIdle()

        assertEquals(0, fakeEmailRepo.requestCalls.size)
        assertEquals(EmailAuthStep.EMAIL_ENTRY, vm.uiState.value.step)
        assertNotNull(vm.uiState.value.emailValidationError)
    }

    @Test
    fun `new email registration transitions to OTP screen, ticks resend countdown, and authenticates`() = runTest {
        val newUser = AuthenticatedUser(
            uid = "uid-email-new-001",
            displayName = null,
            email = "newuser@veltrix.ai",
            photoUrl = null,
            isEmailVerified = true,
            providerId = "email_otp"
        )
        fakeEmailRepo.nextRequestResult = EmailOtpRequestResult.Sent(cooldownSeconds = 60, expiresInSeconds = 300)
        fakeEmailRepo.nextVerifyResult = EmailOtpVerifyResult.Authenticated(user = newUser, isNewUser = true)

        val vm = EmailAuthViewModel(fakeEmailRepo)
        vm.onEmailChanged("  NewUser@Veltrix.AI ")
        vm.sendOtp()
        runCurrent()

        assertEquals(EmailAuthStep.OTP_VERIFICATION, vm.uiState.value.step)
        assertEquals("newuser@veltrix.ai", vm.uiState.value.email)
        assertEquals(60, vm.uiState.value.resendCooldownSeconds)
        assertFalse(vm.uiState.value.canResendOtp)

        // Advance 10 seconds -> countdown updates live
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(50, vm.uiState.value.resendCooldownSeconds)
        assertEquals("00:50", vm.uiState.value.formattedCooldown)

        // Enter 6-digit OTP and verify
        vm.onOtpChanged("482913")
        assertTrue(vm.uiState.value.canVerifyOtp)
        vm.verifyOtp()
        advanceUntilIdle()

        assertEquals(1, fakeEmailRepo.verifyCalls.size)
        assertEquals("newuser@veltrix.ai" to "482913", fakeEmailRepo.verifyCalls.first())
        assertFalse(vm.uiState.value.isVerifyingOtp)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(newUser.isEmailOtpAccount)
        assertEquals("Email OTP", newUser.authProviderLabel)
    }

    @Test
    fun `incorrect, expired, reused, and rate-limited OTP responses surface clear errors`() = runTest {
        fakeEmailRepo.nextRequestResult = EmailOtpRequestResult.Sent(cooldownSeconds = 5, expiresInSeconds = 300)
        val vm = EmailAuthViewModel(fakeEmailRepo)

        vm.onEmailChanged("user@veltrix.ai")
        vm.sendOtp()
        runCurrent()

        // Incorrect OTP keeps code visible for correction
        fakeEmailRepo.nextVerifyResult = EmailOtpVerifyResult.Failure(
            reason = EmailOtpErrorReason.INCORRECT_OTP,
            message = "Incorrect verification code. 4 attempts remaining.",
            remainingAttempts = 4
        )
        vm.onOtpChanged("111111")
        vm.verifyOtp()
        runCurrent()
        assertEquals("Incorrect verification code. 4 attempts remaining.", vm.uiState.value.errorMessage)
        assertEquals("111111", vm.uiState.value.otpCode)

        // Expired OTP clears stale digits
        fakeEmailRepo.nextVerifyResult = EmailOtpVerifyResult.Failure(
            reason = EmailOtpErrorReason.OTP_EXPIRED,
            message = "This verification code has expired. Tap Resend OTP to receive a new code."
        )
        vm.verifyOtp()
        runCurrent()
        assertEquals("", vm.uiState.value.otpCode)
        assertTrue(vm.uiState.value.errorMessage!!.contains("expired", ignoreCase = true))

        // Already-used OTP clears digits and reports reuse
        fakeEmailRepo.nextVerifyResult = EmailOtpVerifyResult.Failure(
            reason = EmailOtpErrorReason.OTP_ALREADY_USED,
            message = "This verification code has already been used."
        )
        vm.onOtpChanged("222222")
        vm.verifyOtp()
        runCurrent()
        assertEquals("", vm.uiState.value.otpCode)
        assertTrue(vm.uiState.value.errorMessage!!.contains("already been used", ignoreCase = true))

        // Advance past cooldown and simulate rate-limited resend
        advanceTimeBy(5_500L)
        runCurrent()
        assertTrue(vm.uiState.value.canResendOtp)

        fakeEmailRepo.nextRequestResult = EmailOtpRequestResult.Failure(
            reason = EmailOtpErrorReason.RATE_LIMITED,
            message = "Too many OTP requests. Try again in 120s.",
            retryAfterSeconds = 120
        )
        vm.resendOtp()
        runCurrent()
        assertTrue(vm.uiState.value.errorMessage!!.contains("Too many", ignoreCase = true))
    }

    @Test
    fun `changeEmail resets OTP code, cancels cooldown, and returns to EMAIL_ENTRY`() = runTest {
        fakeEmailRepo.nextRequestResult = EmailOtpRequestResult.Sent(cooldownSeconds = 60, expiresInSeconds = 300)
        val vm = EmailAuthViewModel(fakeEmailRepo)

        vm.onEmailChanged("first@veltrix.ai")
        vm.sendOtp()
        runCurrent()
        vm.onOtpChanged("987654")

        vm.changeEmail()
        assertEquals(EmailAuthStep.EMAIL_ENTRY, vm.uiState.value.step)
        assertEquals("", vm.uiState.value.otpCode)
        assertEquals(0, vm.uiState.value.resendCooldownSeconds)
        assertEquals("first@veltrix.ai", vm.uiState.value.email)
    }

    @Test
    fun `AuthViewModel persists Email OTP session across app restart and isolates UID on sign-out`() = runTest {
        val persistedOtpUser = AuthenticatedUser(
            uid = "uid-persisted-otp-777",
            displayName = null,
            email = "persisted@veltrix.ai",
            photoUrl = null,
            isEmailVerified = true,
            providerId = "email_otp"
        )
        val repo = PersistedSessionAuthRepo(initialUser = persistedOtpUser)

        // Simulates cold app restart: Supabase session store restores current user
        val vm = AuthViewModel(repo)
        advanceUntilIdle()

        assertEquals(AuthState.Authenticated(persistedOtpUser), vm.uiState.value.authState)
        val owner = vm.getOrCreateSessionStoreOwner(persistedOtpUser.uid)
        assertNotNull(owner.viewModelStore)

        // Sign out clears authenticated state cleanly
        vm.signOut()
        advanceUntilIdle()
        assertEquals(AuthState.Unauthenticated, vm.uiState.value.authState)
    }

    private class FakeEmailAuthRepository : EmailAuthRepository {
        val requestCalls = mutableListOf<String>()
        val verifyCalls = mutableListOf<Pair<String, String>>()

        var nextRequestResult: EmailOtpRequestResult = EmailOtpRequestResult.Sent()
        var nextVerifyResult: EmailOtpVerifyResult = EmailOtpVerifyResult.Failure(
            reason = EmailOtpErrorReason.INCORRECT_OTP,
            message = "Incorrect code"
        )

        override suspend fun requestEmailOtp(rawEmail: String): EmailOtpRequestResult {
            requestCalls += rawEmail
            return nextRequestResult
        }

        override suspend fun verifyEmailOtp(rawEmail: String, rawOtp: String): EmailOtpVerifyResult {
            verifyCalls += rawEmail to rawOtp
            return nextVerifyResult
        }
    }

    private class PersistedSessionAuthRepo(initialUser: AuthenticatedUser?) : AuthRepository {
        private val flow = MutableStateFlow<AuthState>(
            if (initialUser != null) AuthState.Authenticated(initialUser) else AuthState.Unauthenticated
        )
        override val authStateFlow: Flow<AuthState> = flow
        override val currentUser: AuthenticatedUser?
            get() = (flow.value as? AuthState.Authenticated)?.user

        override suspend fun signOut(): AuthActionResult {
            flow.value = AuthState.Unauthenticated
            return AuthActionResult.Success(null)
        }

        override suspend fun deleteAccount(): AuthActionResult {
            flow.value = AuthState.Unauthenticated
            return AuthActionResult.Success(null)
        }
    }
}
