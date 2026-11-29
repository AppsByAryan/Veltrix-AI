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
class AuthUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `EmailAuthScreen displays error banner and Send OTP button cleanly`() {
        var sendClicks = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                EmailAuthScreen(
                    uiState = EmailAuthUiState(
                        email = "priya@veltrix.test",
                        isSendingOtp = false,
                        errorMessage = "Previous attempt failed"
                    ),
                    onEmailChanged = {},
                    onSendOtp = { sendClicks++ },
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
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, sendClicks)
    }

    @Test
    fun `OtpVerificationScreen disables Verify button while verifying OTP`() {
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                OtpVerificationScreen(
                    uiState = EmailAuthUiState(
                        step = EmailAuthStep.OTP_VERIFICATION,
                        email = "priya@veltrix.test",
                        otpCode = "482913",
                        isVerifyingOtp = true
                    ),
                    onOtpChanged = {},
                    onVerifyOtp = {},
                    onResendOtp = {},
                    onChangeEmail = {},
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verify_otp_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun `VeltrixSettingsScreen renders signed-in Supabase Email OTP identity and delete confirmation`() {
        val signedInUser = AuthenticatedUser(
            uid = "supabase-uid-999",
            displayName = "Priya Verma",
            email = "priya.verma@veltrix.test",
            photoUrl = null,
            providerId = "email_otp"
        )
        var signOutClicks = 0
        var switchClicks = 0
        var confirmDeleteClicks = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixSettingsScreen(
                    settings = VeltrixUserSettings(),
                    authenticatedUser = signedInUser,
                    authUiState = AuthUiState(
                        authState = AuthState.Authenticated(signedInUser),
                        showDeleteAccountDialog = true
                    ),
                    onSwitchAccount = { switchClicks++ },
                    onSignOut = { signOutClicks++ },
                    onConfirmDeleteAccount = { confirmDeleteClicks++ },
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
        composeTestRule.onNodeWithText("Priya Verma").assertIsDisplayed()
        composeTestRule.onNodeWithText("priya.verma@veltrix.test").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delete_account_confirmation_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_delete_account_button").performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, confirmDeleteClicks)
        assertEquals(0, signOutClicks)
        assertEquals(0, switchClicks)
    }
}
