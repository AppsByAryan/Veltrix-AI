package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.domain.model.AiAccessMode
import com.example.domain.model.AiModelCatalog
import com.example.domain.model.AiModelSpec
import com.example.domain.model.AiProvider
import com.example.domain.model.ModelPricingTier
import com.example.ui.ai.AiProviderSettingsUiState
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiProviderSettingsScreen(
    uiState: AiProviderSettingsUiState,
    onRequestModeSwitch: (AiAccessMode) -> Unit,
    onConfirmModeSwitch: () -> Unit,
    onCancelModeSwitch: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSelectModel: (AiModelSpec) -> Unit,
    onDraftApiKeyChanged: (String) -> Unit,
    onValidateAndSaveKey: () -> Unit,
    onDeleteKey: (AiProvider) -> Unit,
    onRefreshQuota: () -> Unit,
    onReopenInfoNotice: (AiAccessMode) -> Unit,
    onDismissMessages: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var revealKeyText by rememberSaveable { mutableStateOf(false) }

    // Unsaved changes confirmation dialog when switching modes with an unsaved API key draft
    if (uiState.pendingModeSwitchTarget != null) {
        AlertDialog(
            onDismissRequest = onCancelModeSwitch,
            title = {
                Text(
                    text = "Discard Unsaved API Key?",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    text = "You have an unsaved API key entered in the input box. Switching to ${uiState.pendingModeSwitchTarget.displayLabel} will clear that unsaved draft.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmModeSwitch,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElectricCyan,
                        contentColor = MidnightNavy
                    ),
                    modifier = Modifier.testTag("confirm_mode_switch_button")
                ) {
                    Text("Switch Mode")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onCancelModeSwitch,
                    modifier = Modifier.testTag("cancel_mode_switch_button")
                ) {
                    Text("Stay Here")
                }
            },
            modifier = Modifier.testTag("unsaved_mode_switch_dialog")
        )
    }

    val prefs = uiState.preferences
    val isFreeTier = prefs.accessMode == AiAccessMode.FREE_TIER
    val selectedProvider = prefs.selectedProvider
    val savedKeyHint = uiState.configuredKeyHints[selectedProvider]
    val providerModels = AiModelCatalog.modelsForProvider(selectedProvider)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("ai_provider_settings_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = "AI Providers & Models",
                subtitle = "Free Tier Zero-Budget Guard & Encrypted BYOK Vault",
                onBack = onBack
            )
        }

        // Status / Error Feedback Banner
        if (uiState.errorMessage != null || uiState.statusMessage != null) {
            item {
                val isError = uiState.errorMessage != null
                val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("ai_provider_feedback_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.errorMessage ?: uiState.statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissMessages,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss message",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // 1. Access Mode Selector (Option A: Free Tier vs Option B: BYOK)
        item {
            ProviderSectionCard(title = "AI ACCESS MODE") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ModeToggleTile(
                        title = "Free Tier",
                        subtitle = "Google Gemini Free",
                        selected = isFreeTier,
                        accent = ElectricCyan,
                        onClick = { onRequestModeSwitch(AiAccessMode.FREE_TIER) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mode_toggle_free_tier")
                    )
                    ModeToggleTile(
                        title = "Own API Key",
                        subtitle = "BYOK • 4 Providers",
                        selected = !isFreeTier,
                        accent = VeltrixViolet,
                        onClick = { onRequestModeSwitch(AiAccessMode.BYOK) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mode_toggle_byok")
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isFreeTier) Icons.Default.Shield else Icons.Default.Key,
                            contentDescription = null,
                            tint = if (isFreeTier) StatusReadyEmerald else VeltrixViolet,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Active: ${uiState.activeModeSummaryLabel}",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("active_mode_summary_text")
                            )
                            Text(
                                text = if (isFreeTier) {
                                    "Routed through VELTRIX's secure backend using allowlisted Gemini free-tier models only. Never switches to paid models."
                                } else {
                                    "Requests go directly from your device to ${selectedProvider.displayName} using your encrypted API key. Billing and provider quotas belong to your ${selectedProvider.displayName} account."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 2. Free Tier Quota & Zero-Budget Protection Dashboard
        if (isFreeTier) {
            item {
                val quota = uiState.quotaSnapshot
                ProviderSectionCard(title = "FREE TIER USAGE & ZERO-BUDGET LIMITS") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (quota?.freeTierEnabled == false) {
                                "Kill Switch Active • Free Tier Paused"
                            } else {
                                "Zero-Budget Protection Active"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = if (quota?.freeTierEnabled == false) StatusErrorCoral else StatusReadyEmerald
                        )
                        OutlinedButton(
                            onClick = onRefreshQuota,
                            enabled = !uiState.isLoadingQuota,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("refresh_quota_button")
                        ) {
                            if (uiState.isLoadingQuota) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Refresh quota",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Refresh")
                        }
                    }

                    if (quota != null) {
                        if (!quota.freeTierEnabled && !quota.killSwitchMessage.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StatusErrorCoral.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("free_tier_kill_switch_banner")
                            ) {
                                Text(
                                    text = quota.killSwitchMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        QuotaProgressRow(
                            label = "Daily Requests Remaining",
                            used = quota.dailyUsed,
                            limit = quota.dailyLimit,
                            remaining = quota.dailyRemaining,
                            accent = if (quota.isDailyExhausted) StatusErrorCoral else ElectricCyan,
                            testTag = "daily_quota_progress"
                        )

                        QuotaProgressRow(
                            label = "Monthly Requests Remaining",
                            used = quota.monthlyUsed,
                            limit = quota.monthlyLimit,
                            remaining = quota.monthlyRemaining,
                            accent = if (quota.isMonthlyExhausted) StatusErrorCoral else VeltrixViolet,
                            testTag = "monthly_quota_progress"
                        )

                        Text(
                            text = "Burst limit: up to ${quota.rateLimitMaxRequests} requests per ${quota.rateLimitWindowSeconds}s • Paid fallback: Permanently Disabled.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (uiState.quotaLoadError != null) {
                        Text(
                            text = uiState.quotaLoadError,
                            style = MaterialTheme.typography.bodySmall,
                            color = StatusWarningAmber
                        )
                    } else {
                        Text(
                            text = "Checking your current daily and monthly free-tier usage…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 3. Provider Selection
        item {
            ProviderSectionCard(title = "AI PROVIDER") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiProvider.entries.forEach { provider ->
                        val isSelected = selectedProvider == provider
                        val isLockedInFreeTier = isFreeTier && provider != AiProvider.GEMINI
                        val hasKey = uiState.configuredKeyHints.containsKey(provider)
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectProvider(provider) },
                            label = {
                                Text(
                                    text = buildString {
                                        append(provider.displayName)
                                        if (!isFreeTier && hasKey) append(" ✓")
                                        if (isLockedInFreeTier) append(" (BYOK)")
                                    }
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = (if (isFreeTier) ElectricCyan else VeltrixViolet).copy(alpha = 0.22f),
                                selectedLabelColor = if (isFreeTier) ElectricCyan else VeltrixViolet
                            ),
                            modifier = Modifier.testTag("provider_chip_${provider.id}")
                        )
                    }
                }
                Text(
                    text = selectedProvider.billingNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 4. BYOK Encrypted API Key Vault Section (shown in BYOK mode)
        if (!isFreeTier) {
            item {
                ProviderSectionCard(title = "${selectedProvider.displayName.uppercase()} API KEY (LOCAL KEYSTORE)") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StatusReadyEmerald.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, StatusReadyEmerald.copy(alpha = 0.38f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = StatusReadyEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Encrypted on this device using Android Keystore AES-256-GCM. Never uploaded to VELTRIX servers or stored in plaintext. Your provider account handles all billing and usage limits.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (savedKeyHint != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = VeltrixViolet.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, VeltrixViolet.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("saved_byok_key_row")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = StatusReadyEmerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Saved Key: $savedKeyHint",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Enter a new key below to replace it, or delete it anytime.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onDeleteKey(selectedProvider) },
                                    modifier = Modifier.testTag("delete_byok_key_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete ${selectedProvider.displayName} API key",
                                        tint = StatusErrorCoral
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = uiState.draftApiKeyInput,
                        onValueChange = onDraftApiKeyChanged,
                        label = { Text("${selectedProvider.displayName} API Key") },
                        placeholder = { Text(selectedProvider.keyPrefixHint) },
                        singleLine = true,
                        visualTransformation = if (revealKeyText) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { revealKeyText = !revealKeyText },
                                modifier = Modifier.testTag("toggle_key_visibility_button")
                            ) {
                                Icon(
                                    imageVector = if (revealKeyText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (revealKeyText) "Hide API key" else "Show API key"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = VeltrixViolet,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("byok_api_key_input")
                    )

                    Button(
                        onClick = onValidateAndSaveKey,
                        enabled = !uiState.isValidatingKey && uiState.draftApiKeyInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VeltrixViolet,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("validate_save_byok_key_button")
                    ) {
                        if (uiState.isValidatingKey) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Validating Key with ${selectedProvider.displayName}…")
                        } else {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (savedKeyHint != null) "Validate & Update Key" else "Validate & Save Key")
                        }
                    }

                    Text(
                        text = "No Silent Fallback: If your BYOK key is missing, expired, or rate-limited, VELTRIX shows a clear error and never silently falls back to another provider or key.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Model Selector organized for the active provider
        item {
            ProviderSectionCard(title = "MODELS • ${selectedProvider.displayName.uppercase()}") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    providerModels.forEach { model ->
                        val isSelected = prefs.selectedModelId == model.id
                        val isBlockedInFree = isFreeTier && !model.isAllowedInVeltrixFreeTier
                        ModelOptionCard(
                            model = model,
                            selected = isSelected,
                            blockedInFreeTier = isBlockedInFree,
                            onClick = { onSelectModel(model) }
                        )
                    }
                }
            }
        }

        // 6. Revisit Onboarding Notices Anytime
        item {
            ProviderSectionCard(title = "ACCESS MODE GUIDES & BILLING TRANSPARENCY") {
                Text(
                    text = "Review the Free Tier or Bring Your Own API Key guidance notices at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onReopenInfoNotice(AiAccessMode.FREE_TIER) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("revisit_free_tier_notice_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Free Tier Info")
                    }
                    OutlinedButton(
                        onClick = { onReopenInfoNotice(AiAccessMode.BYOK) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("revisit_byok_notice_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("BYOK Info")
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = ElectricCyan
            )
            content()
        }
    }
}

@Composable
private fun ModeToggleTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun QuotaProgressRow(
    label: String,
    used: Int,
    limit: Int,
    remaining: Int,
    accent: androidx.compose.ui.graphics.Color,
    testTag: String
) {
    val progress = (used.toFloat() / limit.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "$remaining left ($used / $limit)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = accent
            )
        }
        LinearProgressIndicator(
            progress = { progress },
            color = accent,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}

@Composable
private fun ModelOptionCard(
    model: AiModelSpec,
    selected: Boolean,
    blockedInFreeTier: Boolean,
    onClick: () -> Unit
) {
    val badgeColor = when (model.pricingTier) {
        ModelPricingTier.FREE_TIER_INCLUDED -> StatusReadyEmerald
        ModelPricingTier.BYOK_FREE_OR_PAID -> ElectricCyan
        ModelPricingTier.PAID_BYOK_ONLY -> StatusWarningAmber
    }
    val capabilitiesLabel = buildList {
        if (model.supportsStreaming) add("Streaming")
        if (model.supportsVision) add("Vision")
        if (model.supportsAudioTranscription) add("Audio")
    }.joinToString(" / ")

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = when {
            selected -> ElectricCyan.copy(alpha = 0.14f)
            blockedInFreeTier -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) ElectricCyan else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("model_option_${model.id.replace("/", "_")}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = model.pricingTier.badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = model.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = buildString {
                    append("${model.provider.displayName} • $capabilitiesLabel • Context: ${model.contextWindowLabel}")
                    if (blockedInFreeTier) append(" • Switch to BYOK to unlock")
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (blockedInFreeTier) StatusWarningAmber else ElectricCyan
            )
        }
    }
}
