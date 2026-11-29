package com.example

import com.example.core.supabase.ParsedAuthCallback
import com.example.core.supabase.SupabaseAuthOAuthHelper
import com.example.core.supabase.SupabaseConfig
import com.example.core.supabase.SupabaseSession
import com.example.data.auth.EmailAuthRepository
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.EmailAuthMode
import com.example.domain.model.EmailOtpRequestResult
import com.example.domain.model.EmailOtpVerifyResult
import com.example.domain.model.PasswordAuthResult
import com.example.domain.model.PasswordResetResult
import com.example.ui.auth.EmailAuthViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseStage2AuthAndRlsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `RFC 7636 PKCE verifier and S256 challenge match specification test vector`() {
        // RFC 7636 Appendix B official test vector
        val rfcVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, SupabaseAuthOAuthHelper.computeS256CodeChallenge(rfcVerifier))

        val v1 = SupabaseAuthOAuthHelper.generateCodeVerifier()
        val v2 = SupabaseAuthOAuthHelper.generateCodeVerifier()
        assertEquals(43, v1.length)
        assertNotEquals(v1, v2)
        assertTrue(v1.matches(Regex("^[A-Za-z0-9_-]{43}$")))
    }

    @Test
    fun `Google OAuth authorize URL targets Veltrix Supabase project with PKCE S256`() {
        val config = SupabaseConfig(
            url = "https://vkgqznryahkwoylzbtvw.supabase.co",
            anonKey = "sb_publishable_test_key_123"
        )
        assertTrue(config.isConfigured)
        assertFalse(
            SupabaseConfig(
                url = "https://vkgqznryahkwoylzbtvw.supabase.co",
                anonKey = "YOUR_SUPABASE_PUBLISHABLE_KEY"
            ).isConfigured
        )

        val challenge = SupabaseAuthOAuthHelper.computeS256CodeChallenge(
            SupabaseAuthOAuthHelper.generateCodeVerifier()
        )
        val url = SupabaseAuthOAuthHelper.buildGoogleOAuthAuthorizeUrl(config, challenge)
        assertTrue(url.startsWith("https://vkgqznryahkwoylzbtvw.supabase.co/auth/v1/authorize?"))
        assertTrue(url.contains("provider=google"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("code_challenge=$challenge"))
        assertTrue(url.contains("redirect_to=veltrix%3A%2F%2Fauth-callback"))
    }

    @Test
    fun `OAuth callback parser strictly validates veltrix auth-callback URI and rejects foreign URIs`() {
        val pkce = SupabaseAuthOAuthHelper.parseAuthCallbackUri(
            "veltrix://auth-callback?code=auth_code_xyz_123"
        )
        assertTrue(pkce is ParsedAuthCallback.PkceCode)
        assertEquals("auth_code_xyz_123", (pkce as ParsedAuthCallback.PkceCode).authCode)

        val err = SupabaseAuthOAuthHelper.parseAuthCallbackUri(
            "veltrix://auth-callback?error=access_denied&error_description=User+cancelled"
        )
        assertTrue(err is ParsedAuthCallback.OAuthError)
        assertEquals("User cancelled", (err as ParsedAuthCallback.OAuthError).description)

        val fragment = SupabaseAuthOAuthHelper.parseAuthCallbackUri(
            "veltrix://auth-callback#access_token=jwt_a&refresh_token=ref_b&expires_in=3600&type=recovery"
        )
        assertTrue(fragment is ParsedAuthCallback.FragmentSession)
        val parsedFragment = fragment as ParsedAuthCallback.FragmentSession
        assertEquals("jwt_a", parsedFragment.accessToken)
        assertEquals("ref_b", parsedFragment.refreshToken)
        assertEquals("recovery", parsedFragment.type)

        // Foreign schemes and hosts must be rejected
        assertEquals(
            ParsedAuthCallback.Ignored,
            SupabaseAuthOAuthHelper.parseAuthCallbackUri("https://evil.example/auth-callback?code=stolen")
        )
        assertEquals(
            ParsedAuthCallback.Ignored,
            SupabaseAuthOAuthHelper.parseAuthCallbackUri("veltrix://other-host?code=stolen")
        )
        assertEquals(
            ParsedAuthCallback.Ignored,
            SupabaseAuthOAuthHelper.parseAuthCallbackUri(null)
        )
    }

    @Test
    fun `SupabaseSession refresh boundary detects expiring and expired tokens accurately`() {
        val user = AuthenticatedUser(
            uid = "user-1",
            displayName = "Aryan",
            email = "aryan@veltrix.ai",
            providerId = "google"
        )
        val nowSec = 1_750_000_000L
        val validSession = SupabaseSession("acc", "ref", expiresAtEpochSec = nowSec + 1800L, user = user)
        val expiringSoon = SupabaseSession("acc", "ref", expiresAtEpochSec = nowSec + 30L, user = user)
        val expired = SupabaseSession("acc", "ref", expiresAtEpochSec = nowSec - 10L, user = user)

        assertFalse(validSession.isExpiredOrExpiringSoon(nowEpochSec = nowSec))
        assertTrue(expiringSoon.isExpiredOrExpiringSoon(nowEpochSec = nowSec))
        assertTrue(expired.isExpiredOrExpiringSoon(nowEpochSec = nowSec))

        assertEquals("Google (Supabase OAuth)", user.authProviderLabel)
        assertEquals("Email & Password", user.copy(providerId = "email_password").authProviderLabel)
        assertEquals("Email OTP", user.copy(providerId = "email_otp").authProviderLabel)
    }

    @Test
    fun `EmailAuthViewModel validates and executes password sign-in, registration, reset, and Google OAuth`() =
        runTest(testDispatcher) {
            val repo = FakeStage2AuthRepository()
            val vm = EmailAuthViewModel(repo)

            // 1. Registration validates password length & mismatch
            vm.selectAuthMode(EmailAuthMode.PASSWORD_REGISTER)
            vm.onEmailChanged("newuser@veltrix.ai")
            vm.onFullNameChanged("Aryan")
            vm.onPasswordChanged("short")
            vm.onConfirmPasswordChanged("short")
            vm.registerWithPassword()
            assertTrue(vm.uiState.value.passwordValidationError!!.contains("at least 8"))

            vm.onPasswordChanged("StrongPass123")
            vm.onConfirmPasswordChanged("DifferentPass123")
            vm.registerWithPassword()
            assertEquals("Passwords do not match.", vm.uiState.value.passwordValidationError)

            // 2. Valid registration returns confirmation-required state cleanly
            vm.onConfirmPasswordChanged("StrongPass123")
            vm.registerWithPassword()
            advanceUntilIdle()
            assertEquals(EmailAuthMode.PASSWORD_SIGN_IN, vm.uiState.value.authMode)
            assertTrue(vm.uiState.value.infoMessage!!.contains("confirm your email"))
            assertEquals("", vm.uiState.value.password)

            // 3. Password sign-in succeeds and clears secret password field
            vm.onPasswordChanged("StrongPass123")
            vm.signInWithPassword()
            advanceUntilIdle()
            assertNull(vm.uiState.value.errorMessage)
            assertEquals("", vm.uiState.value.password)
            assertEquals(1, repo.signInCalls)

            // 4. Password reset sends recovery email
            vm.selectAuthMode(EmailAuthMode.PASSWORD_RESET)
            vm.sendPasswordReset()
            advanceUntilIdle()
            assertEquals(1, repo.resetCalls)
            assertTrue(vm.uiState.value.infoMessage!!.contains("reset link"))

            // 5. Google OAuth PKCE prepares URL and completes callback
            vm.startGoogleOAuth()
            val launchUrl = vm.uiState.value.pendingOAuthLaunchUrl
            assertTrue(launchUrl!!.contains("provider=google"))
            vm.consumeOAuthLaunchUrl()
            assertNull(vm.uiState.value.pendingOAuthLaunchUrl)

            vm.handleOAuthCallbackUri("veltrix://auth-callback?code=valid_pkce_code")
            advanceUntilIdle()
            assertEquals(1, repo.oauthCallbackCalls)
            assertNull(vm.uiState.value.errorMessage)
        }

    @Test
    fun `Supabase SQL migrations enforce FORCE RLS, auth uid isolation, and auth user profile trigger on all user tables`() {
        val repoRoot = findRepoRoot()
        val m1 = File(repoRoot, "supabase/migrations/001_veltrix_schema.sql").readText()
        val m2 = File(repoRoot, "supabase/migrations/002_veltrix_auth_profile_sync_and_rls_verify.sql").readText()
        val combined = "$m1\n$m2"

        val userTables = listOf(
            "public.profiles",
            "public.user_settings",
            "public.ai_memories",
            "public.conversations",
            "public.user_app_data"
        )
        for (table in userTables) {
            assertTrue("Missing ENABLE RLS on $table", combined.contains("ALTER TABLE $table ENABLE ROW LEVEL SECURITY"))
            assertTrue("Missing FORCE RLS on $table", combined.contains("ALTER TABLE $table FORCE ROW LEVEL SECURITY"))
            assertTrue("Missing REVOKE anon on $table", combined.contains("REVOKE ALL ON TABLE $table FROM anon, public"))
        }

        assertTrue("Missing auth.uid() policy check", combined.contains("auth.uid() = id"))
        assertTrue("Missing auth.uid() = user_id policy check", combined.contains("auth.uid() = user_id"))
        assertTrue("Missing ownership immutability guard", combined.contains("guard_user_id_immutable"))
        assertTrue("Missing auth.users bootstrap trigger", combined.contains("on_auth_user_created_veltrix"))
        assertTrue("Missing private_auth schema revocation", combined.contains("REVOKE ALL ON SCHEMA private_auth FROM PUBLIC, anon, authenticated"))
    }

    private fun findRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "supabase/migrations").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    private class FakeStage2AuthRepository : EmailAuthRepository {
        var signInCalls = 0
        var resetCalls = 0
        var oauthCallbackCalls = 0

        override suspend fun requestEmailOtp(rawEmail: String): EmailOtpRequestResult =
            EmailOtpRequestResult.Sent()

        override suspend fun verifyEmailOtp(rawEmail: String, rawOtp: String): EmailOtpVerifyResult =
            EmailOtpVerifyResult.Authenticated(
                user = AuthenticatedUser(uid = "uid-otp", displayName = "User", email = rawEmail),
                isNewUser = false
            )

        override suspend fun signInWithPassword(rawEmail: String, password: String): PasswordAuthResult {
            signInCalls++
            return PasswordAuthResult.Authenticated(
                user = AuthenticatedUser(
                    uid = "uid-pass",
                    displayName = "Aryan",
                    email = rawEmail,
                    providerId = "email_password"
                ),
                isNewUser = false
            )
        }

        override suspend fun registerWithPassword(
            rawEmail: String,
            password: String,
            displayName: String?
        ): PasswordAuthResult = PasswordAuthResult.ConfirmationRequired(
            email = rawEmail,
            message = "Check your inbox to confirm your email address."
        )

        override suspend fun sendPasswordResetEmail(rawEmail: String): PasswordResetResult {
            resetCalls++
            return PasswordResetResult.Sent("If an account exists, a password reset link was sent.")
        }

        override fun prepareGoogleOAuthLaunchUrl(): Result<String> =
            Result.success("https://vkgqznryahkwoylzbtvw.supabase.co/auth/v1/authorize?provider=google")

        override suspend fun completeOAuthCallback(callbackUri: String): PasswordAuthResult {
            oauthCallbackCalls++
            return PasswordAuthResult.Authenticated(
                user = AuthenticatedUser(
                    uid = "uid-google",
                    displayName = "Aryan",
                    email = "aryan@gmail.com",
                    providerId = "google"
                ),
                isNewUser = false
            )
        }
    }
}
