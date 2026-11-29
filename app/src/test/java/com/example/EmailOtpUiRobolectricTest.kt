package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.EmailAuthStep
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.auth.AuthUiState
import com.example.ui.auth.EmailAuthUiState
import com.example.ui.screens.EmailAuthScreen
import com.example.ui.screens.OtpVerificationScreen
import com.example.ui.screens.VeltrixSettingsScreen
import com.example.ui.theme.VeltrixTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmailOtpUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `EmailAuthScreen renders VELTRIX branding, email input, Send OTP button, and Supabase Google OAuth without legacy Firebase button`() {
        var typedEmail = ""
        var sendClicks = 0
        var googleOAuthClicks = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                EmailAuthScreen(
                    uiState = EmailAuthUiState(
                        email = "student@veltrix.ai",
                        errorMessage = null
                    ),
                    onEmailChanged = { typedEmail = it },
                    onSendOtp = { sendClicks++ },
                    onContinueWithGoogle = { googleOAuthClicks++ },
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Welcome to VELTRIX").assertIsDisplayed()
        composeTestRule.onNodeWithText("Your intelligence, securely connected.").assertIsDisplayed()

        // Legacy Firebase Google Sign-In button must NOT exist
        composeTestRule.onNodeWithTag("google_sign_in_button").assertDoesNotExist()
        composeTestRule.onNodeWithText("Sign in with Google").assertDoesNotExist()

        composeTestRule.onNodeWithTag("email_auth_input")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("send_otp_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeTestRule.onNodeWithTag("supabase_google_oauth_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, sendClicks)
        assertEquals(1, googleOAuthClicks)
        assertEquals("", typedEmail)
    }

    @Test
    fun `EmailAuthScreen renders Password Sign-In, Registration, and Password Reset modes`() {
        var signInClicks = 0
        var forgotClicks = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                EmailAuthScreen(
                    uiState = EmailAuthUiState(
                        authMode = com.example.domain.model.EmailAuthMode.PASSWORD_SIGN_IN,
                        email = "aryan@veltrix.ai",
                        password = "StrongPassword123!"
                    ),
                    onEmailChanged = {},
                    onSendOtp = {},
                    onSelectAuthMode = {
                        if (it == com.example.domain.model.EmailAuthMode.PASSWORD_RESET) forgotClicks++
                    },
                    onSignInWithPassword = { signInClicks++ },
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("password_auth_input")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("password_sign_in_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.onNodeWithTag("forgot_password_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, signInClicks)
        assertEquals(1, forgotClicks)
    }

    @Test
    fun `EmailAuthScreen displays validation error and disables button while sending OTP`() {
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                EmailAuthScreen(
                    uiState = EmailAuthUiState(
                        email = "user@veltrix.ai",
                        isSendingOtp = true,
                        errorMessage = "Network unreachable"
                    ),
                    onEmailChanged = {},
                    onSendOtp = {},
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("email_auth_error_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("send_otp_button")
            .performScrollTo()
            .assertIsNotEnabled()
        composeTestRule.onNodeWithTag("send_otp_loading", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `OtpVerificationScreen shows destination email, 6-digit input, countdown, Verify and Change email controls`() {
        var verifyClicks = 0
        var resendClicks = 0
        var changeEmailClicks = 0
        var lastOtpInput = ""

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                OtpVerificationScreen(
                    uiState = EmailAuthUiState(
                        step = EmailAuthStep.OTP_VERIFICATION,
                        email = "aarav@veltrix.ai",
                        otpCode = "482913",
                        resendCooldownSeconds = 45
                    ),
                    onOtpChanged = { lastOtpInput = it },
                    onVerifyOtp = { verifyClicks++ },
                    onResendOtp = { resendClicks++ },
                    onChangeEmail = { changeEmailClicks++ },
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Verify your email").assertIsDisplayed()
        composeTestRule.onNodeWithTag("otp_destination_email").assertIsDisplayed()
        composeTestRule.onNodeWithText("aarav@veltrix.ai").assertIsDisplayed()

        // Resend button disabled during active countdown
        composeTestRule.onNodeWithTag("resend_otp_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // Verify & Continue enabled when 6 digits present
        composeTestRule.onNodeWithTag("verify_otp_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        // Change email action works
        composeTestRule.onNodeWithTag("change_email_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, verifyClicks)
        assertEquals(0, resendClicks)
        assertEquals(1, changeEmailClicks)
        assertEquals("", lastOtpInput)
    }

    @Test
    fun `VeltrixSettingsScreen displays Email OTP provider identity cleanly without legacy link controls`() {
        val otpUser = AuthenticatedUser(
            uid = "uid-supabase-otp-1",
            displayName = "Aryan",
            email = "aryan@veltrix.ai",
            photoUrl = null,
            isEmailVerified = true,
            providerId = "email_otp"
        )

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixSettingsScreen(
                    settings = VeltrixUserSettings(),
                    authenticatedUser = otpUser,
                    authUiState = AuthUiState(authState = AuthState.Authenticated(otpUser)),
                    onUpdateTheme = {},
                    onUpdateLanguage = {},
                    onUpdateContinuousListening = {},
                    onUpdateVoiceInterruption = {},
                    onUpdateSpeechRate = {},
                    onUpdateRequireConfirmation = {},
                    onUpdateEducationMode = {},
                    onUpdateSchoolMode = {},
                    onUpdateMinimalDiagnostics = {},
                    onClearConversationHistory = {},
                    onResetPreferences = {},
                    onReplayOnboarding = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Aryan").assertIsDisplayed()
        composeTestRule.onNodeWithText("aryan@veltrix.ai").assertIsDisplayed()
        composeTestRule.onNodeWithTag("link_email_otp_button").assertDoesNotExist()
    }
}
