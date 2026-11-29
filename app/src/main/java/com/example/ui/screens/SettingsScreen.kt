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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AssistantLanguage
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.HistoryRetentionPolicy
import com.example.domain.model.MemoryUiState
import com.example.domain.model.ResponseStyle
import com.example.domain.model.ThemePreference
import com.example.domain.model.UserProfileConstraints
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.ai.AiProviderSettingsUiState
import com.example.ui.auth.AuthUiState
import com.example.ui.components.UserProfileAvatar
import com.example.ui.components.VeltrixBrandHeaderLockup
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.VeltrixViolet
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VeltrixSettingsScreen(
    settings: VeltrixUserSettings,
    authenticatedUser: AuthenticatedUser? = null,
    authUiState: AuthUiState = AuthUiState(),
    profileUiState: UserProfileUiState = UserProfileUiState.Loading,
    memoryUiState: MemoryUiState = MemoryUiState.Loading,
    historyUiState: ConversationHistoryUiState = ConversationHistoryUiState.Loading,
    aiProviderUiState: AiProviderSettingsUiState? = null,
    onOpenAiProviderSettings: () -> Unit = {},
    onToggleMemoryEnabled: (Boolean) -> Unit = {},
    onRetryMemoryInit: () -> Unit = {},
    onOpenMemoryManagement: () -> Unit = {},
    onDismissMemoryStatus: () -> Unit = {},
    onUpdateHistoryRetentionPolicy: (HistoryRetentionPolicy) -> Unit = {},
    onOpenConversationHistory: () -> Unit = {},
    onDismissHistoryStatus: () -> Unit = {},
    onRetryProfileSync: () -> Unit = {},
    onUpdateDisplayName: (String) -> Unit = {},
    onUpdateResponseStyle: (ResponseStyle) -> Unit = {},
    onDismissProfileMessages: () -> Unit = {},
    onSwitchAccount: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onRequestDeleteAccount: () -> Unit = {},
    onDismissDeleteAccountDialog: () -> Unit = {},
    onConfirmDeleteAccount: () -> Unit = {},
    onDismissAuthMessages: () -> Unit = {},
    onUpdateTheme: (ThemePreference) -> Unit,
    onUpdateLanguage: (AssistantLanguage) -> Unit,
    onUpdateContinuousListening: (Boolean) -> Unit,
    onUpdateVoiceInterruption: (Boolean) -> Unit,
    onUpdateSpeechRate: (Float) -> Unit,
    onUpdateRequireConfirmation: (Boolean) -> Unit,
    onUpdateEducationMode: (Boolean) -> Unit,
    onUpdateSchoolMode: (Boolean) -> Unit,
    onUpdateMinimalDiagnostics: (Boolean) -> Unit,
    onClearConversationHistory: () -> Unit,
    onResetPreferences: () -> Unit,
    onReplayOnboarding: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (authUiState.showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = onDismissDeleteAccountDialog,
            title = {
                Text(
                    text = stringResource(R.string.auth_delete_confirm_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.auth_delete_confirm_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDeleteAccount,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusErrorCoral,
                        contentColor = MidnightNavy
                    ),
                    modifier = Modifier.testTag("confirm_delete_account_button")
                ) {
                    Text(stringResource(R.string.auth_delete_confirm_action))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissDeleteAccountDialog,
                    modifier = Modifier.testTag("cancel_delete_account_button")
                ) {
                    Text(stringResource(R.string.auth_cancel))
                }
            },
            modifier = Modifier.testTag("delete_account_confirmation_dialog")
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ScreenTopHeader(
                title = "Settings & Privacy Architecture",
                subtitle = "Account Identity, Persistent Preferences & Policy Controls",
                onBack = onBack
            )
        }

        // 0. VELTRIX Account & Supabase Cloud Profile Card
        if (authenticatedUser != null) {
            item {
                var isEditingName by rememberSaveable(authenticatedUser.uid) { mutableStateOf(false) }
                val readyProfile = (profileUiState as? UserProfileUiState.Ready)?.profile
                val currentDisplayName = readyProfile?.displayName?.takeIf { it.isNotBlank() }
                    ?: authenticatedUser.displayName
                    ?: authenticatedUser.firstName
                var draftDisplayName by rememberSaveable(authenticatedUser.uid, currentDisplayName) {
                    mutableStateOf(currentDisplayName)
                }

                SettingsSectionCard(title = "VELTRIX ACCOUNT & SUPABASE CLOUD PROFILE") {
                    AnimatedVisibility(visible = authUiState.errorMessage != null || authUiState.infoMessage != null) {
                        val isError = authUiState.errorMessage != null
                        val message = authUiState.errorMessage ?: authUiState.infoMessage.orEmpty()
                        val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_auth_feedback_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissAuthMessages,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss account notice",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Supabase Profile Sync Status Indicator
                    when (profileUiState) {
                        UserProfileUiState.Loading -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = ElectricCyan.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_sync_loading_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricCyan
                                    )
                                    Text(
                                        text = stringResource(R.string.profile_cloud_syncing),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ElectricCyan
                                    )
                                }
                            }
                        }

                        is UserProfileUiState.Error -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StatusErrorCoral.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_sync_error_banner")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudOff,
                                            contentDescription = null,
                                            tint = StatusErrorCoral,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.profile_cloud_error_title),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = StatusErrorCoral
                                        )
                                    }
                                    Text(
                                        text = profileUiState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    OutlinedButton(
                                        onClick = onRetryProfileSync,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("profile_retry_sync_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.profile_retry_sync))
                                    }
                                }
                            }
                        }

                        is UserProfileUiState.Ready -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StatusReadyEmerald.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, StatusReadyEmerald.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_sync_ready_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDone,
                                        contentDescription = null,
                                        tint = StatusReadyEmerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "${stringResource(R.string.profile_cloud_synced)} • Role: ${profileUiState.profile.accountRole}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = StatusReadyEmerald
                                    )
                                }
                            }

                            val syncMessage = profileUiState.errorMessage ?: profileUiState.feedbackMessage
                            if (syncMessage != null) {
                                val accent = if (profileUiState.errorMessage != null) StatusErrorCoral else ElectricCyan
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = accent.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("profile_sync_feedback_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = syncMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = onDismissProfileMessages,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss profile update notice",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        UserProfileAvatar(
                            user = authenticatedUser,
                            size = 56.dp,
                            modifier = Modifier.testTag("settings_user_avatar")
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = currentDisplayName,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("settings_user_display_name")
                            )
                            authenticatedUser.email?.let { email ->
                                Text(
                                    text = email,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("settings_user_email")
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = StatusReadyEmerald,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${authenticatedUser.authProviderLabel} • UID: ${authenticatedUser.uid}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("settings_user_uid")
                                )
                            }
                        }
                        if (profileUiState is UserProfileUiState.Ready) {
                            IconButton(
                                onClick = {
                                    draftDisplayName = currentDisplayName
                                    isEditingName = !isEditingName
                                },
                                modifier = Modifier.testTag("edit_profile_name_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit cloud display name",
                                    tint = ElectricCyan
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = isEditingName && profileUiState is UserProfileUiState.Ready) {
                        val isSavingProfile = (profileUiState as? UserProfileUiState.Ready)?.isSaving == true
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = draftDisplayName,
                                onValueChange = { next ->
                                    if (next.length <= UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH) {
                                        draftDisplayName = next
                                    }
                                },
                                label = { Text(stringResource(R.string.profile_display_name_label)) },
                                supportingText = {
                                    Text("${draftDisplayName.trim().length}/${UserProfileConstraints.MAX_DISPLAY_NAME_LENGTH}")
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_display_name_input")
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Button(
                                    onClick = {
                                        onUpdateDisplayName(draftDisplayName)
                                        isEditingName = false
                                    },
                                    enabled = !isSavingProfile && draftDisplayName.trim().isNotEmpty(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ElectricCyan,
                                        contentColor = MidnightNavy
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("save_profile_name_button")
                                ) {
                                    Text(stringResource(R.string.profile_save_name))
                                }
                                OutlinedButton(
                                    onClick = { isEditingName = false },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.auth_cancel))
                                }
                            }
                        }
                    }

                    if (readyProfile != null) {
                        Text(
                            text = stringResource(R.string.profile_response_style_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ResponseStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = readyProfile.resolvedResponseStyle == style,
                                    onClick = { onUpdateResponseStyle(style) },
                                    label = { Text(style.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = VeltrixViolet.copy(alpha = 0.22f),
                                        selectedLabelColor = VeltrixViolet
                                    ),
                                    modifier = Modifier.testTag("response_style_chip_${style.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.profile_security_footer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onSwitchAccount,
                            enabled = !authUiState.isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("switch_account_button")
                        ) {
                            if (authUiState.isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.SwitchAccount,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.auth_switch_account),
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = onSignOut,
                            enabled = !authUiState.isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sign_out_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.auth_sign_out),
                                maxLines = 1
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onRequestDeleteAccount,
                        enabled = !authUiState.isBusy,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("delete_account_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteForever,
                            contentDescription = null,
                            tint = StatusErrorCoral,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.auth_delete_account),
                            color = StatusErrorCoral
                        )
                    }
                }
            }
        }

        // 0a. Multi-Provider AI, Models & BYOK Settings Card
        if (authenticatedUser != null) {
            item {
                SettingsSectionCard(title = stringResource(R.string.ai_provider_settings_section_title)) {
                    val activeSummary = aiProviderUiState?.activeModeSummaryLabel
                        ?: "Free Tier • Gemini 2.5 Flash"
                    val quota = aiProviderUiState?.quotaSnapshot
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = ElectricCyan.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_ai_provider_summary_badge")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Active: $activeSummary",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = ElectricCyan
                            )
                            if (quota != null && aiProviderUiState.preferences.accessMode == com.example.domain.model.AiAccessMode.FREE_TIER) {
                                Text(
                                    text = "Free Tier Quota: ${quota.dailyRemaining}/${quota.dailyLimit} today • ${quota.monthlyRemaining}/${quota.monthlyLimit} this month",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.ai_provider_zero_budget_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Button(
                        onClick = onOpenAiProviderSettings,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = MidnightNavy
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_ai_provider_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.ai_provider_manage_button))
                    }
                }
            }
        }

        // 0b. Stage 3 — Automatic AI Memory & Cross-Device Sync Card
        if (authenticatedUser != null) {
            item {
                SettingsSectionCard(title = stringResource(R.string.memory_section_title)) {
                    when (memoryUiState) {
                        MemoryUiState.Loading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.testTag("settings_memory_loading")
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = VeltrixViolet
                                )
                                Text(
                                    text = stringResource(R.string.memory_syncing_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        is MemoryUiState.Error -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.testTag("settings_memory_error")
                            ) {
                                Text(
                                    text = memoryUiState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusErrorCoral
                                )
                                OutlinedButton(
                                    onClick = onRetryMemoryInit,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.testTag("settings_memory_retry_button")
                                ) {
                                    Text(stringResource(R.string.profile_retry_sync))
                                }
                            }
                        }

                        is MemoryUiState.Ready -> {
                            val badgeAccent = if (memoryUiState.memoryEnabled) StatusReadyEmerald else VeltrixViolet
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = badgeAccent.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, badgeAccent.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_memory_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDone,
                                        contentDescription = null,
                                        tint = badgeAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (memoryUiState.memoryEnabled) {
                                            "Active & Synced • ${memoryUiState.memories.size} saved"
                                        } else {
                                            "Paused • ${memoryUiState.memories.size} saved memories preserved"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = badgeAccent
                                    )
                                }
                            }

                            val memNotice = memoryUiState.errorMessage ?: memoryUiState.statusMessage
                            if (memNotice != null) {
                                val accent = if (memoryUiState.errorMessage != null) StatusErrorCoral else ElectricCyan
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = accent.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_memory_feedback_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = memNotice,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = onDismissMemoryStatus,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss memory status message",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsToggleRow(
                                title = stringResource(R.string.memory_toggle_title),
                                subtitle = stringResource(R.string.memory_toggle_subtitle),
                                checked = memoryUiState.memoryEnabled,
                                onCheckedChange = onToggleMemoryEnabled,
                                testTag = "toggle_ai_memory"
                            )

                            if (memoryUiState.memories.isNotEmpty()) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_memory_preview_list")
                                ) {
                                    Text(
                                        text = "SYNCED MEMORIES PREVIEW (${memoryUiState.memories.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    memoryUiState.memories.take(5).forEach { item ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = "${item.resolvedCategory.label} • ${item.resolvedSource.label}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ElectricCyan
                                                )
                                                Text(
                                                    text = item.content,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Text(
                                text = stringResource(R.string.memory_manage_all_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Button(
                                onClick = onOpenMemoryManagement,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = VeltrixViolet,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_open_memory_manager_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.memory_manage_all_button))
                            }
                        }
                    }
                }
            }
        }

        // 0c. Stage 5 — Conversation History & Retention Card (Separate from AI Memory)
        if (authenticatedUser != null) {
            item {
                SettingsSectionCard(title = stringResource(R.string.history_settings_section_title)) {
                    Text(
                        text = stringResource(R.string.history_separation_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    when (historyUiState) {
                        ConversationHistoryUiState.Loading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.testTag("settings_history_loading")
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = ElectricCyan
                                )
                                Text(
                                    text = stringResource(R.string.history_loading_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        is ConversationHistoryUiState.Error -> {
                            Text(
                                text = historyUiState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusErrorCoral,
                                modifier = Modifier.testTag("settings_history_error")
                            )
                        }

                        is ConversationHistoryUiState.Ready -> {
                            val syncAccent = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                StatusReadyEmerald
                            } else {
                                VeltrixViolet
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = syncAccent.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, syncAccent.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_history_status_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                            Icons.Default.CloudDone
                                        } else {
                                            Icons.Default.CloudOff
                                        },
                                        contentDescription = null,
                                        tint = syncAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                            "Cross-Device Sync Active • ${historyUiState.conversations.size} conversations"
                                        } else {
                                            "Session-Only Mode • ${historyUiState.conversations.size} in list"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = syncAccent
                                    )
                                }
                            }

                            val historyNotice = historyUiState.errorMessage ?: historyUiState.statusMessage
                            if (historyNotice != null) {
                                val accent = if (historyUiState.errorMessage != null) StatusErrorCoral else ElectricCyan
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = accent.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_history_feedback_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = historyNotice,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = onDismissHistoryStatus,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Dismiss history notice",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Text(
                                text = "History Retention Policy",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HistoryRetentionPolicy.entries.forEach { policy ->
                                    FilterChip(
                                        selected = historyUiState.retentionPolicy == policy,
                                        onClick = { onUpdateHistoryRetentionPolicy(policy) },
                                        label = { Text(policy.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                            selectedLabelColor = ElectricCyan
                                        ),
                                        modifier = Modifier.testTag("settings_retention_chip_${policy.name.lowercase()}")
                                    )
                                }
                            }
                            Text(
                                text = historyUiState.retentionPolicy.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenConversationHistory,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = MidnightNavy
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_open_history_button")
                        ) {
                            Text(stringResource(R.string.history_view_all_button))
                        }
                        OutlinedButton(
                            onClick = onClearConversationHistory,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_card_clear_history_button")
                        ) {
                            Text("Clear History", color = StatusErrorCoral)
                        }
                    }
                }
            }
        }

        // 1. Appearance & Theme Mode
        item {
            SettingsSectionCard(title = "DESIGN SYSTEM & APPEARANCE") {
                Text(
                    text = "Color Theme Mode",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemePreference.entries.forEach { themePref ->
                        FilterChip(
                            selected = settings.themePreference == themePref,
                            onClick = { onUpdateTheme(themePref) },
                            label = { Text(themePref.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                selectedLabelColor = ElectricCyan
                            ),
                            modifier = Modifier.testTag("theme_chip_${themePref.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 2. Voice & Language Configuration (English, Hindi, Hinglish)
        item {
            SettingsSectionCard(title = "VOICE & MULTILINGUAL ENGINE") {
                Text(
                    text = "Primary Assistant Language",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistantLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = settings.language == lang,
                            onClick = { onUpdateLanguage(lang) },
                            label = { Text(lang.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                selectedLabelColor = ElectricCyan
                            ),
                            modifier = Modifier.testTag("lang_chip_${lang.name.lowercase()}")
                        )
                    }
                }

                SettingsToggleRow(
                    title = "Interruptible AI Responses",
                    subtitle = "Allow natural barge-in speech interruption while VELTRIX is speaking",
                    checked = settings.voiceInterruptionEnabled,
                    onCheckedChange = onUpdateVoiceInterruption,
                    testTag = "toggle_voice_interruption"
                )

                SettingsToggleRow(
                    title = "Continuous Session Turn-Taking",
                    subtitle = "Keep conversation turn active after assistant finishes speaking",
                    checked = settings.continuousListeningEnabled,
                    onCheckedChange = onUpdateContinuousListening,
                    testTag = "toggle_continuous_listening"
                )

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Voice Cadence Multiplier",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fx", settings.speechRateMultiplier),
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan
                        )
                    }
                    Slider(
                        value = settings.speechRateMultiplier,
                        onValueChange = onUpdateSpeechRate,
                        valueRange = 0.75f..1.5f,
                        colors = SliderDefaults.colors(
                            thumbColor = ElectricCyan,
                            activeTrackColor = ElectricCyan
                        )
                    )
                }
            }
        }

        // 3. Action Safety & Education / School Mode
        item {
            SettingsSectionCard(title = "SAFETY, EDUCATION & SCHOOL MODE") {
                SettingsToggleRow(
                    title = "Mandatory Confirmation Gate",
                    subtitle = "Require explicit user confirmation before sending messages, submitting forms, or changing settings",
                    checked = settings.requireConfirmationForActions,
                    onCheckedChange = onUpdateRequireConfirmation,
                    testTag = "toggle_require_confirmation"
                )

                SettingsToggleRow(
                    title = "Education Coach Mode",
                    subtitle = "Explain concepts and math step-by-step without replacing student learning",
                    checked = settings.educationModeEnabled,
                    onCheckedChange = onUpdateEducationMode,
                    testTag = "toggle_education_mode"
                )

                SettingsToggleRow(
                    title = "School Mode Policy Guard",
                    subtitle = "Apply classroom privacy controls, age-appropriate guardrails, and zero student tracking",
                    checked = settings.schoolModeRestricted,
                    onCheckedChange = onUpdateSchoolMode,
                    testTag = "toggle_school_mode"
                )
            }
        }

        // 4. Privacy, Data Minimization & Deletion Controls
        item {
            SettingsSectionCard(title = "PRIVACY & USER DATA CONTROLS") {
                SettingsToggleRow(
                    title = "Minimal Diagnostic Logging",
                    subtitle = "Strip verbose session diagnostics and retain zero background audio/screen buffers",
                    checked = settings.minimalDiagnosticsOnly,
                    onCheckedChange = onUpdateMinimalDiagnostics,
                    testTag = "toggle_minimal_diagnostics"
                )

                Text(
                    text = "Cloud Processing Transparency: Email OTP authenticates via Supabase Auth & Edge Functions, profiles/memories/history sync with Row Level Security in Supabase PostgreSQL, and Gemini chat, vision & Live voice connect via encrypted authenticated backend endpoints.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onClearConversationHistory,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_clear_history_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Clear History", color = StatusErrorCoral)
                    }

                    OutlinedButton(
                        onClick = onResetPreferences,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_reset_prefs_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Reset Defaults")
                    }
                }
            }
        }

        // 5. About VELTRIX
        item {
            SettingsSectionCard(title = "ABOUT VELTRIX") {
                VeltrixBrandHeaderLockup()
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "VELTRIX is a next-generation Universal Personal AI Assistant designed for real-time voice conversations, visual screen understanding, universal Android device intelligence, and permission-based actions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Notice: VELTRIX is the provisional product name until trademark, domain, and app-store availability checks are completed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = VeltrixViolet
                )
                OutlinedButton(
                    onClick = onReplayOnboarding,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Replay Architectural Onboarding")
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan
            )
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ElectricCyan,
                checkedTrackColor = ElectricCyan.copy(alpha = 0.28f)
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
