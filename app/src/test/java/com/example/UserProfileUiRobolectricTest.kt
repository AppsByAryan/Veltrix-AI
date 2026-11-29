package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ResponseStyle
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.auth.AuthUiState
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
class UserProfileUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val signedInUser = AuthenticatedUser(
        uid = "supabase-uid-stage2",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = null
    )

    @Test
    fun `VeltrixSettingsScreen displays Cloud Profile Ready state and updates display name and style`() {
        var savedName: String? = null
        var selectedStyle: ResponseStyle? = null

        val profile = UserProfile(
            uid = signedInUser.uid,
            displayName = "Aarav Sharma",
            email = signedInUser.email,
            responseStyle = ResponseStyle.BALANCED.name
        )

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixSettingsScreen(
                    settings = VeltrixUserSettings(),
                    authenticatedUser = signedInUser,
                    authUiState = AuthUiState(authState = AuthState.Authenticated(signedInUser)),
                    profileUiState = UserProfileUiState.Ready(profile = profile),
                    onUpdateDisplayName = { savedName = it },
                    onUpdateResponseStyle = { selectedStyle = it },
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
        composeTestRule.onNodeWithTag("profile_sync_ready_badge").assertIsDisplayed()

        // Edit display name inline and save
        composeTestRule.onNodeWithTag("edit_profile_name_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("profile_display_name_input").performTextReplacement("Aarav V.")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("save_profile_name_button"))
        composeTestRule.onNodeWithTag("save_profile_name_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("Aarav V.", savedName)

        // Select Educational cloud response style
        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("response_style_chip_educational"))
        composeTestRule.onNodeWithTag("response_style_chip_educational").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ResponseStyle.EDUCATIONAL, selectedStyle)
    }

    @Test
    fun `VeltrixSettingsScreen surfaces Supabase profile sync error and retry action`() {
        var retryClicks = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixSettingsScreen(
                    settings = VeltrixUserSettings(),
                    authenticatedUser = signedInUser,
                    authUiState = AuthUiState(authState = AuthState.Authenticated(signedInUser)),
                    profileUiState = UserProfileUiState.Error(
                        message = "VELTRIX cloud profile sync is temporarily unreachable."
                    ),
                    onRetryProfileSync = { retryClicks++ },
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
        composeTestRule.onNodeWithTag("profile_sync_error_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("VELTRIX cloud profile sync is temporarily unreachable.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("profile_retry_sync_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, retryClicks)
    }
}
