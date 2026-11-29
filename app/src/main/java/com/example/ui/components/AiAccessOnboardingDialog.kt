package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.AiAccessMode
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet

/**
 * Exact user-facing onboarding notification strings required for VELTRIX Free Tier and BYOK.
 */
object VeltrixAiOnboardingCopy {
    const val FREE_TIER_TITLE = "🎉 Good news!"
    const val FREE_TIER_BODY =
        "You can use VELTRIX with Google's Gemini API free tier. No personal API key or payment is required to get started.\n\nFree-tier usage limits apply. Enjoy VELTRIX! ☺️"

    const val BYOK_TITLE = "🔑 Bring Your Own API Key"
    const val BYOK_BODY =
        "You can connect your own API key from Google Gemini, OpenAI, Anthropic or OpenRouter.\n\n💡 Tip: Google Gemini offers a free API tier for selected models. Check its current usage limits and terms before using it."
}

/**
 * Post-login AI Access Choice modal allowing users to pick between:
 * - Option A: Use VELTRIX Free Tier (Google Gemini API free tier via secure backend)
 * - Option B: Bring Your Own API Key (Google Gemini, OpenAI, Anthropic, or OpenRouter)
 */
@Composable
fun AiAccessChoiceDialog(
    onSelectFreeTier: () -> Unit,
    onSelectByok: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { /* Explicit choice required once after login */ },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = ElectricCyan
                )
                Text(
                    text = "Choose Your AI Access Mode",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Select how VELTRIX connects to AI models. You can switch anytime in AI Provider Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ElectricCyan.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                    onClick = onSelectFreeTier,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_free_tier_option")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = StatusReadyEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Option A • Use Free Tier",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "Start immediately with Google's Gemini API free tier. No API key or payment required. Daily and monthly free-tier limits apply.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = VeltrixViolet.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.45f)),
                    onClick = onSelectByok,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_byok_option")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = VeltrixViolet,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Option B • Bring Your Own API Key",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "Connect your own key from Google Gemini, OpenAI, Anthropic, or OpenRouter. Keys stay encrypted on this device via Android Keystore.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSelectFreeTier,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = MidnightNavy
                ),
                modifier = Modifier.testTag("onboarding_start_free_tier_button")
            ) {
                Text("Use Free Tier")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onSelectByok,
                modifier = Modifier.testTag("onboarding_start_byok_button")
            ) {
                Text("Use Own Key")
            }
        },
        modifier = Modifier.testTag("ai_access_choice_dialog")
    )
}

/**
 * Exact onboarding notice modal for Free Tier and BYOK modes.
 * Shown once until the user taps Continue, and revisitable anytime from Settings.
 */
@Composable
fun AiModeOnboardingNoticeDialog(
    mode: AiAccessMode,
    onContinue: () -> Unit,
    onOpenAiSettings: (() -> Unit)? = null
) {
    val isFreeTier = mode == AiAccessMode.FREE_TIER
    val title = if (isFreeTier) VeltrixAiOnboardingCopy.FREE_TIER_TITLE else VeltrixAiOnboardingCopy.BYOK_TITLE
    val body = if (isFreeTier) VeltrixAiOnboardingCopy.FREE_TIER_BODY else VeltrixAiOnboardingCopy.BYOK_BODY

    AlertDialog(
        onDismissRequest = onContinue,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.testTag("onboarding_notice_title")
            )
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("onboarding_notice_body")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onContinue()
                    if (!isFreeTier && onOpenAiSettings != null) {
                        onOpenAiSettings()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isFreeTier) ElectricCyan else VeltrixViolet,
                    contentColor = if (isFreeTier) MidnightNavy else MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("onboarding_notice_continue_button")
            ) {
                Text("Continue")
            }
        },
        modifier = Modifier.testTag(
            if (isFreeTier) "free_tier_onboarding_notice_dialog" else "byok_onboarding_notice_dialog"
        )
    )
}

/**
 * Friendly Quota-Exhausted / Kill-Switch card rendered on HomeScreen or Vision when Free Tier
 * limits are reached. Clearly explains that VELTRIX never switches to paid billing automatically
 * and offers a direct button to connect a personal API key (BYOK) in AI Provider Settings.
 */
@Composable
fun FreeTierQuotaExhaustedCard(
    message: String,
    isKillSwitch: Boolean,
    onOpenAiProviderSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isKillSwitch) StatusErrorCoral else StatusWarningAmber
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("free_tier_quota_exhausted_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = accent.copy(alpha = 0.12f)
        ),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (isKillSwitch) {
                        "Free Tier Temporarily Paused"
                    } else {
                        "Free Tier Limit Reached"
                    },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "Zero-Budget Protection: VELTRIX never switches to paid billing automatically. You can wait for the free quota reset or connect your own API key (BYOK).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onOpenAiProviderSettings,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElectricCyan,
                        contentColor = MidnightNavy
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quota_card_open_provider_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Connect Own Key")
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("quota_card_dismiss_button")
                ) {
                    Text("Dismiss")
                }
            }
        }
    }
}
