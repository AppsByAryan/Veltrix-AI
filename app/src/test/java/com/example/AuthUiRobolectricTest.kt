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
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.auth.AuthUiState
import com.example.ui.screens.VeltrixAuthScreen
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
    fun `VeltrixAuthScreen displays Google Sign-In button and handles click`() {
        var signInClicks = 0
        var silentCalls = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixAuthScreen(
                    authUiState = AuthUiState(
                        authState = AuthState.Unauthenticated,
                        isBusy = false,
                        errorMessage = "Previous attempt failed"
                    ),
                    onAttemptSilentSignIn = { silentCalls++ },
                    onSignInWithGoogle = { signInClicks++ },
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(1, silentCalls)

        composeTestRule.onNodeWithTag("auth_error_banner")
            .performScrollTo()
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("google_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeTestRule.waitForIdle()
        assertEquals(1, signInClicks)
    }

    @Test
    fun `VeltrixAuthScreen disables button while signing in`() {
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixAuthScreen(
                    authUiState = AuthUiState(
                        authState = AuthState.Unauthenticated,
                        isBusy = true
                    ),
                    onAttemptSilentSignIn = {},
                    onSignInWithGoogle = {},
                    onDismissMessages = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("google_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
        composeTestRule.onNodeWithTag("google_sign_in_loading", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun `VeltrixSettingsScreen renders signed-in user identity and delete confirmation`() {
        val signedInUser = AuthenticatedUser(
            uid = "firebase-uid-999",
            displayName = "Priya Verma",
            email = "priya.verma@veltrix.test",
            photoUrl = null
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
