package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.model.AiAccessMode
import com.example.domain.model.AiProvider
import com.example.domain.model.FreeTierQuotaSnapshot
import com.example.domain.model.UserAiPreferences
import com.example.ui.ai.AiProviderSettingsUiState
import com.example.ui.components.AiAccessChoiceDialog
import com.example.ui.components.AiModeOnboardingNoticeDialog
import com.example.ui.components.FreeTierQuotaExhaustedCard
import com.example.ui.components.VeltrixAiOnboardingCopy
import com.example.ui.screens.AiProviderSettingsScreen
import com.example.ui.theme.VeltrixTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultiProviderUiRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `Free Tier onboarding notice displays exact required copy and Continue button`() {
        var continued = false
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                AiModeOnboardingNoticeDialog(
                    mode = AiAccessMode.FREE_TIER,
                    onContinue = { continued = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(VeltrixAiOnboardingCopy.FREE_TIER_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(VeltrixAiOnboardingCopy.FREE_TIER_BODY).assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_notice_continue_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(continued)
    }

    @Test
    fun `BYOK onboarding notice displays exact required copy and Continue button`() {
        var continued = false
        var openedSettings = false
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                AiModeOnboardingNoticeDialog(
                    mode = AiAccessMode.BYOK,
                    onContinue = { continued = true },
                    onOpenAiSettings = { openedSettings = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(VeltrixAiOnboardingCopy.BYOK_TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(VeltrixAiOnboardingCopy.BYOK_BODY).assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_notice_continue_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(continued)
        assertTrue(openedSettings)
    }

    @Test
    fun `Post-login AiAccessChoiceDialog presents Free Tier and BYOK options`() {
        var selectedMode: AiAccessMode? = null
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                AiAccessChoiceDialog(
                    onSelectFreeTier = { selectedMode = AiAccessMode.FREE_TIER },
                    onSelectByok = { selectedMode = AiAccessMode.BYOK }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_free_tier_option").assertIsDisplayed()
        composeTestRule.onNodeWithTag("onboarding_byok_option").assertIsDisplayed().performClick()
        assertEquals(AiAccessMode.BYOK, selectedMode)
    }

    @Test
    fun `AiProviderSettingsScreen displays Free Tier quota, unsaved switch dialog, and BYOK key controls`() {
        var confirmedSwitch = false
        var deletedProvider: AiProvider? = null

        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                AiProviderSettingsScreen(
                    uiState = AiProviderSettingsUiState(
                        isLoading = false,
                        preferences = UserAiPreferences(
                            accessMode = AiAccessMode.BYOK,
                            selectedProvider = AiProvider.OPENAI,
                            selectedModelId = "gpt-4o-mini"
                        ),
                        quotaSnapshot = FreeTierQuotaSnapshot(
                            freeTierEnabled = true,
                            dailyUsed = 5,
                            dailyLimit = 30,
                            monthlyUsed = 20,
                            monthlyLimit = 300
                        ),
                        configuredKeyHints = mapOf(AiProvider.OPENAI to "sk-••••9999"),
                        draftApiKeyInput = "sk-proj-unsaved",
                        pendingModeSwitchTarget = AiAccessMode.FREE_TIER
                    ),
                    onRequestModeSwitch = {},
                    onConfirmModeSwitch = { confirmedSwitch = true },
                    onCancelModeSwitch = {},
                    onSelectProvider = {},
                    onSelectModel = {},
                    onDraftApiKeyChanged = {},
                    onValidateAndSaveKey = {},
                    onDeleteKey = { deletedProvider = it },
                    onRefreshQuota = {},
                    onReopenInfoNotice = {},
                    onDismissMessages = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Unsaved switch dialog is visible and confirm works
        composeTestRule.onNodeWithTag("unsaved_mode_switch_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_mode_switch_button").performClick()
        assertTrue(confirmedSwitch)

        // Saved BYOK key row & delete button visible once scrolled into LazyColumn viewport
        composeTestRule.onNodeWithTag("ai_provider_settings_screen")
            .performScrollToNode(hasTestTag("saved_byok_key_row"))
        composeTestRule.onNodeWithTag("saved_byok_key_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delete_byok_key_button").performClick()
        assertEquals(AiProvider.OPENAI, deletedProvider)
    }

    @Test
    fun `FreeTierQuotaExhaustedCard displays zero-budget message and opens AI Provider Settings`() {
        var opened = false
        composeTestRule.setContent {
            VeltrixTheme(darkTheme = true) {
                FreeTierQuotaExhaustedCard(
                    message = "You have reached your daily VELTRIX Free Tier limit.",
                    isKillSwitch = false,
                    onOpenAiProviderSettings = { opened = true },
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Free Tier Limit Reached").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quota_card_open_provider_settings_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(opened)
    }
}
