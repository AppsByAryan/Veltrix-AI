package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.MemoryCategory
import com.example.domain.model.MemoryItem
import com.example.domain.model.MemorySource
import com.example.domain.model.MemoryUiState
import com.example.domain.model.UserProfile
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.VeltrixUiState
import com.example.ui.auth.AuthUiState
import com.example.ui.screens.VeltrixHomeScreen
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
class MemoryUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val signedInUser = AuthenticatedUser(
        uid = "supabase-uid-stage3",
        displayName = "Aarav Sharma",
        email = "aarav@veltrix.test",
        photoUrl = null
    )

    private val sampleMemory = MemoryItem(
        id = "init_language_style",
        uid = signedInUser.uid,
        category = MemoryCategory.LANGUAGE_STYLE.name,
        content = "Prefers Hinglish with a balanced response style.",
        normalizedKey = "language_style:profile_baseline",
        source = MemorySource.PROFILE_INIT.name
    )

    @Test
    fun `VeltrixHomeScreen shows Stage 3 personalisation notice and handles acknowledge click`() {
        var dismissed = 0

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixHomeScreen(
                    uiState = VeltrixUiState(),
                    userSettings = VeltrixUserSettings(),
                    authenticatedUser = signedInUser,
                    profileUiState = UserProfileUiState.Ready(
                        UserProfile(uid = signedInUser.uid, displayName = "Aarav Sharma")
                    ),
                    memoryUiState = MemoryUiState.Ready(
                        memoryEnabled = true,
                        memoryInitialized = true,
                        memories = listOf(sampleMemory),
                        showPersonalizationNotice = true
                    ),
                    onDismissMemoryNotice = { dismissed++ },
                    onSelectOrbState = {},
                    onToggleVoiceSession = {},
                    onToggleMute = {},
                    onTextInputChanged = {},
                    onSubmitPrompt = {},
                    onDeleteConversation = {},
                    onClearAllConversations = {},
                    onDismissBanner = {},
                    onNavigateToScreenUnderstanding = {},
                    onNavigateToDeviceInfo = {},
                    onNavigateToArchitecture = {},
                    onNavigateToSettings = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_screen_list")
            .performScrollToNode(hasTestTag("memory_personalization_notice_card"))
        composeTestRule.onNodeWithTag("memory_personalization_notice_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("memory_notice_acknowledge_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun `VeltrixSettingsScreen renders Stage 3 AI Memory preview and toggles Memory On Off`() {
        var toggledTo: Boolean? = null

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                VeltrixSettingsScreen(
                    settings = VeltrixUserSettings(),
                    authenticatedUser = signedInUser,
                    authUiState = AuthUiState(authState = AuthState.Authenticated(signedInUser)),
                    profileUiState = UserProfileUiState.Ready(
                        UserProfile(uid = signedInUser.uid, displayName = "Aarav Sharma")
                    ),
                    memoryUiState = MemoryUiState.Ready(
                        memoryEnabled = true,
                        memoryInitialized = true,
                        memories = listOf(sampleMemory)
                    ),
                    onToggleMemoryEnabled = { toggledTo = it },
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
        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("settings_memory_status_badge"))
        composeTestRule.onNodeWithTag("settings_memory_status_badge").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("toggle_ai_memory"))
        composeTestRule.onNodeWithTag("toggle_ai_memory").performClick()
        composeTestRule.waitForIdle()
        assertEquals(false, toggledTo)

        composeTestRule.onNodeWithTag("settings_screen")
            .performScrollToNode(hasTestTag("settings_memory_preview_list"))
        composeTestRule.onNodeWithText("Prefers Hinglish with a balanced response style.")
            .assertIsDisplayed()
    }
}
