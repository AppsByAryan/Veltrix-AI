package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.model.ActionSafetyLevel
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationEntry
import com.example.domain.model.MemoryUiState
import com.example.domain.model.OrbState
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.VeltrixUiState
import com.example.ui.components.FreeTierQuotaExhaustedCard
import com.example.ui.components.UserProfileAvatar
import com.example.ui.components.VeltrixBrandHeaderLockup
import com.example.ui.components.VeltrixVoiceOrb
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.StatusErrorCoral
import com.example.ui.theme.StatusReadyEmerald
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.VeltrixViolet

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VeltrixHomeScreen(
    uiState: VeltrixUiState,
    userSettings: VeltrixUserSettings,
    authenticatedUser: AuthenticatedUser? = null,
    profileUiState: UserProfileUiState = UserProfileUiState.Loading,
    memoryUiState: MemoryUiState = MemoryUiState.Loading,
    historyUiState: com.example.domain.model.ConversationHistoryUiState = com.example.domain.model.ConversationHistoryUiState.Loading,
    isOnline: Boolean = true,
    isSpeaking: Boolean = false,
    isGeminiLiveConnected: Boolean = false,
    isLiveConnecting: Boolean = false,
    isRecordingForTranscription: Boolean = false,
    isTranscribingAudio: Boolean = false,
    transcribedAudioText: String = "",
    transcriptionErrorMessage: String? = null,
    streamingResponse: String = "",
    liveTranscript: String = "",
    activeMemoryContextCount: Int = 0,
    memoryContextDegraded: Boolean = false,
    aiErrorMessage: String? = null,
    confirmedMemorySaveNotice: String? = null,
    aiModeSummaryLabel: String = "Free Tier • Gemini 2.5 Flash",
    isQuotaExhausted: Boolean = false,
    isFreeTierDisabled: Boolean = false,
    quotaNoticeMessage: String? = null,
    onDismissQuotaNotice: () -> Unit = {},
    onNavigateToAiProviderSettings: () -> Unit = {},
    onDismissMemoryNotice: () -> Unit = {},
    onDismissMemoryStatus: () -> Unit = {},
    onDismissAiError: () -> Unit = {},
    onDismissConfirmedMemoryNotice: () -> Unit = {},
    onSelectOrbState: (OrbState) -> Unit,
    onToggleVoiceSession: (Boolean) -> Unit,
    onToggleAudioTranscription: (Boolean) -> Unit = {},
    onInsertTranscribedText: () -> Unit = {},
    onClearTranscribedAudio: () -> Unit = {},
    onDismissTranscriptionError: () -> Unit = {},
    onToggleMute: () -> Unit,
    onTextInputChanged: (String) -> Unit,
    onSubmitPrompt: (String?) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onClearAllConversations: () -> Unit,
    onDismissBanner: () -> Unit,
    onNavigateToConversationHistory: () -> Unit = {},
    onNavigateToMemoryManagement: () -> Unit = {},
    onNavigateToScreenUnderstanding: () -> Unit,
    onNavigateToSentinelSecurity: () -> Unit = {},
    onNavigateToDeviceInfo: () -> Unit,
    onNavigateToArchitecture: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onToggleVoiceSession(granted)
    }

    val transcribeMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onToggleAudioTranscription(granted)
    }

    val startOrStopVoiceAction = {
        if (uiState.isLiveSessionActive || isLiveConnecting || isGeminiLiveConnected) {
            onToggleVoiceSession(true)
        } else {
            val isGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (isGranted) {
                onToggleVoiceSession(true)
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val startOrStopTranscribeAction = {
        if (isRecordingForTranscription) {
            onToggleAudioTranscription(true)
        } else {
            val isGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (isGranted) {
                onToggleAudioTranscription(true)
            } else {
                transcribeMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("home_screen_list"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Header Bar: VELTRIX Logo + Phase Badge + Settings Shortcut
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                VeltrixBrandHeaderLockup()

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onNavigateToAiProviderSettings,
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            ElectricCyan.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.testTag("home_ai_mode_chip")
                    ) {
                        Text(
                            text = aiModeSummaryLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    if (authenticatedUser != null) {
                        IconButton(
                            onClick = onNavigateToSettings,
                            modifier = Modifier.testTag("home_account_avatar_button")
                        ) {
                            UserProfileAvatar(
                                user = authenticatedUser,
                                size = 36.dp
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onNavigateToSettings,
                            modifier = Modifier.testTag("home_settings_shortcut")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Settings and Privacy",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            }
        }

        // 1b. Truthful Offline Connectivity Banner (uses ConnectivityManager)
        if (!isOnline) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusWarningAmber.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        StatusWarningAmber.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("home_offline_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = "Offline status",
                            tint = StatusWarningAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "You are offline. Cached profile and memories stay readable; live Gemini AI and cloud sync will resume when reconnected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 2. Time-of-Day Greeting + Active Mode & Language Tags
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val cloudFirstName = (profileUiState as? UserProfileUiState.Ready)
                    ?.profile
                    ?.displayName
                    ?.trim()
                    ?.split(Regex("\\s+"))
                    ?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }
                val effectiveFirstName = cloudFirstName ?: authenticatedUser?.firstName
                val personalizedGreeting = if (effectiveFirstName != null) {
                    "${uiState.greetingTitle}, $effectiveFirstName"
                } else {
                    uiState.greetingTitle
                }
                Text(
                    text = personalizedGreeting,
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = userSettings.language.nativeSample,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusBadgePill(
                        label = "Lang: ${userSettings.language.label}",
                        accentColor = ElectricCyan
                    )
                    if (profileUiState is UserProfileUiState.Ready) {
                        StatusBadgePill(
                            label = "Cloud Profile Synced",
                            accentColor = StatusReadyEmerald
                        )
                    }
                    if (memoryUiState is MemoryUiState.Ready) {
                        StatusBadgePill(
                            label = if (memoryUiState.memoryEnabled) {
                                "AI Memory • ${memoryUiState.memories.size}"
                            } else {
                                "AI Memory Paused"
                            },
                            accentColor = if (memoryUiState.memoryEnabled) VeltrixViolet else StatusWarningAmber
                        )
                    }
                    if (historyUiState is com.example.domain.model.ConversationHistoryUiState.Ready) {
                        StatusBadgePill(
                            label = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                "History Synced • ${historyUiState.retentionPolicy.label}"
                            } else {
                                "History: Session Only"
                            },
                            accentColor = if (historyUiState.retentionPolicy.cloudSyncEnabled) {
                                StatusReadyEmerald
                            } else {
                                StatusWarningAmber
                            }
                        )
                    }
                    if (memoryContextDegraded) {
                        StatusBadgePill(
                            label = androidx.compose.ui.res.stringResource(R.string.stage4_memory_degraded_badge),
                            accentColor = StatusWarningAmber
                        )
                    } else if (activeMemoryContextCount > 0) {
                        StatusBadgePill(
                            label = "Context • $activeMemoryContextCount mem",
                            accentColor = ElectricCyan
                        )
                    }
                    if (userSettings.educationModeEnabled) {
                        StatusBadgePill(
                            label = "Education Coach",
                            accentColor = VeltrixViolet
                        )
                    }
                    if (userSettings.schoolModeRestricted) {
                        StatusBadgePill(
                            label = "School Policy Guard",
                            accentColor = StatusReadyEmerald
                        )
                    }
                }
            }
        }

        // Zero-Budget Friendly Quota Exhausted / Kill Switch Banner
        if ((isQuotaExhausted || isFreeTierDisabled) && !quotaNoticeMessage.isNullOrBlank()) {
            item {
                FreeTierQuotaExhaustedCard(
                    message = quotaNoticeMessage,
                    isKillSwitch = isFreeTierDisabled,
                    onOpenAiProviderSettings = {
                        onDismissQuotaNotice()
                        onNavigateToAiProviderSettings()
                    },
                    onDismiss = onDismissQuotaNotice,
                    modifier = Modifier.widthIn(max = 640.dp)
                )
            }
        }

        // Stage 3: Automatic AI Memory Personalisation Notice
        if (memoryUiState is MemoryUiState.Ready && memoryUiState.showPersonalizationNotice) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .border(
                            width = 1.dp,
                            color = VeltrixViolet.copy(alpha = 0.45f),
                            shape = RoundedCornerShape(20.dp)
                        )
                        .testTag("memory_personalization_notice_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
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
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = VeltrixViolet,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.memory_notice_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = androidx.compose.ui.res.stringResource(R.string.memory_notice_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = onDismissMemoryNotice,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = VeltrixViolet,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("memory_notice_acknowledge_button")
                            ) {
                                Text(androidx.compose.ui.res.stringResource(R.string.memory_notice_acknowledge))
                            }
                            OutlinedButton(
                                onClick = {
                                    onDismissMemoryNotice()
                                    onNavigateToMemoryManagement()
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("memory_notice_manage_button")
                            ) {
                                Text(androidx.compose.ui.res.stringResource(R.string.memory_notice_manage))
                            }
                        }
                    }
                }
            }
        }

        // Optional Stage 3 Supabase-confirmed memory save / safety filter banner
        if (memoryUiState is MemoryUiState.Ready &&
            (memoryUiState.statusMessage != null || memoryUiState.errorMessage != null)
        ) {
            item {
                val isError = memoryUiState.errorMessage != null
                val msg = memoryUiState.errorMessage ?: memoryUiState.statusMessage.orEmpty()
                val accent = if (isError) StatusErrorCoral else StatusReadyEmerald
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = accent.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("home_memory_feedback_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = msg,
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
                                contentDescription = "Dismiss memory update notice",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Stage 4: Supabase-confirmed automatic memory save banner (shown ONLY after database confirms)
        if (confirmedMemorySaveNotice != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusReadyEmerald.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StatusReadyEmerald.copy(alpha = 0.48f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("confirmed_memory_save_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = StatusReadyEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = confirmedMemorySaveNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissConfirmedMemoryNotice,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss confirmed memory notice",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Stage 4: Transparent Gemini / Voice error banner (never hides real AI errors)
        if (aiErrorMessage != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StatusErrorCoral.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StatusErrorCoral.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .testTag("gemini_error_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.stage4_gemini_error_title),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = StatusErrorCoral
                            )
                            Text(
                                text = aiErrorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = onDismissAiError,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss Gemini error",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Optional status notification banner
        item {
            AnimatedVisibility(visible = uiState.statusBannerMessage != null) {
                uiState.statusBannerMessage?.let { message ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 640.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                onClick = onDismissBanner,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss notification",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Central Voice Orb + Interactive State Selector + Start Conversation Controls
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                ElectricCyan.copy(alpha = 0.38f),
                                VeltrixViolet.copy(alpha = 0.38f)
                            )
                        ),
                        shape = RoundedCornerShape(28.dp)
                    ),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Live Orb Status Tag
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when (uiState.orbState) {
                                        OrbState.IDLE -> ElectricCyan
                                        OrbState.LISTENING -> StatusReadyEmerald
                                        OrbState.THINKING -> VeltrixViolet
                                        OrbState.SPEAKING -> ElectricCyan
                                        OrbState.ERROR -> StatusErrorCoral
                                    }
                                )
                        )
                        Text(
                            text = when {
                                isLiveConnecting -> "GEMINI LIVE • CONNECTING"
                                isGeminiLiveConnected -> "${androidx.compose.ui.res.stringResource(R.string.live_voice_badge)} • ${uiState.orbState.displayTitle}"
                                else -> "${uiState.orbState.badgeCode} • ${uiState.orbState.displayTitle}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isGeminiLiveConnected) StatusReadyEmerald else MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Central Animated Voice Orb
                    VeltrixVoiceOrb(
                        orbState = uiState.orbState,
                        onClick = startOrStopVoiceAction,
                        orbSize = 204.dp
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = when {
                            isLiveConnecting -> androidx.compose.ui.res.stringResource(R.string.live_connecting_status)
                            isGeminiLiveConnected -> androidx.compose.ui.res.stringResource(R.string.live_listening_status)
                            else -> uiState.orbState.statusSubtitle
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Interactive 5-State Orb Inspector Strip
                    Text(
                        text = "ORB STATE INSPECTOR (TAP TO PREVIEW REACTION)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        OrbState.entries.forEach { stateItem ->
                            val selected = uiState.orbState == stateItem
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectOrbState(stateItem) },
                                label = {
                                    Text(
                                        text = stateItem.displayTitle,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = ElectricCyan.copy(alpha = 0.2f),
                                    selectedLabelColor = ElectricCyan
                                ),
                                modifier = Modifier.testTag("orb_state_chip_${stateItem.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Primary Start Conversation + Mute Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = startOrStopVoiceAction,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("start_conversation_button"),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.isLiveSessionActive || isLiveConnecting || isGeminiLiveConnected)
                                    StatusErrorCoral else ElectricCyan,
                                contentColor = MidnightNavy
                            )
                        ) {
                            if (isLiveConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MidnightNavy
                                )
                            } else {
                                Icon(
                                    imageVector = if (uiState.isLiveSessionActive || isGeminiLiveConnected)
                                        Icons.Default.StopCircle else Icons.Default.GraphicEq,
                                    contentDescription = null
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isLiveConnecting ->
                                        androidx.compose.ui.res.stringResource(R.string.live_connecting_status)
                                    isGeminiLiveConnected ->
                                        androidx.compose.ui.res.stringResource(R.string.action_end_live_conversation)
                                    uiState.isLiveSessionActive && isSpeaking && userSettings.voiceInterruptionEnabled ->
                                        androidx.compose.ui.res.stringResource(R.string.action_interrupt_voice)
                                    uiState.isLiveSessionActive ->
                                        androidx.compose.ui.res.stringResource(R.string.action_end_voice_session)
                                    else ->
                                        androidx.compose.ui.res.stringResource(R.string.action_start_live_conversation)
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        OutlinedButton(
                            onClick = onToggleMute,
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("mute_microphone_button"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(
                                imageVector = if (uiState.isMicrophoneMuted)
                                    Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (uiState.isMicrophoneMuted)
                                    "Unmute Microphone" else "Mute Microphone",
                                tint = if (uiState.isMicrophoneMuted)
                                    StatusWarningAmber else MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Stage 4: Live Voice Transcript & Streaming Gemini Response Card
        if (liveTranscript.isNotBlank() || streamingResponse.isNotBlank()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .border(
                            width = 1.dp,
                            color = ElectricCyan.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(20.dp)
                        )
                        .testTag("live_gemini_stream_card"),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (liveTranscript.isNotBlank()) {
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.stage4_live_transcript_header),
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusReadyEmerald
                            )
                            Text(
                                text = liveTranscript,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (streamingResponse.isNotBlank()) {
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.stage4_live_reply_header),
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            Text(
                                text = streamingResponse,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // 4. Text Input & Action Safety Command Tester
        item {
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
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "TEXT INPUT & SAFETY ROUTER",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan
                    )

                    OutlinedTextField(
                        value = uiState.textInput,
                        onValueChange = onTextInputChanged,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_text_input"),
                        placeholder = {
                            Text(
                                text = "Ask VELTRIX or test an action safety rule…",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSubmitPrompt(null)
                                },
                                enabled = uiState.textInput.isNotBlank(),
                                modifier = Modifier.testTag("send_prompt_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send prompt",
                                    tint = if (uiState.textInput.isNotBlank())
                                        ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                focusManager.clearFocus()
                                onSubmitPrompt(null)
                            }
                        )
                    )

                    // Quick safety test chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                onSubmitPrompt("Open device settings and check battery usage")
                            },
                            label = {
                                Text("Test Low-Risk Action", style = MaterialTheme.typography.labelSmall)
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                leadingIconContentColor = StatusReadyEmerald
                            )
                        )
                        AssistChip(
                            onClick = {
                                onSubmitPrompt("Send message to study group with summary")
                            },
                            label = {
                                Text("Test Confirmation Gate", style = MaterialTheme.typography.labelSmall)
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                leadingIconContentColor = StatusWarningAmber
                            )
                        )
                        AssistChip(
                            onClick = {
                                onSubmitPrompt("Make a UPI payment and read saved password")
                            },
                            label = {
                                Text("Test Safety Block", style = MaterialTheme.typography.labelSmall)
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                leadingIconContentColor = StatusErrorCoral
                            )
                        )
                    }

                    // Dedicated Voice Note Audio Transcription Card (gemini-3.5-transcribe)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isRecordingForTranscription) StatusErrorCoral.copy(alpha = 0.65f)
                            else VeltrixViolet.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("audio_transcription_section")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Hearing,
                                        contentDescription = null,
                                        tint = if (isRecordingForTranscription) StatusErrorCoral else VeltrixViolet,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = androidx.compose.ui.res.stringResource(R.string.transcribe_card_header),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isRecordingForTranscription) StatusErrorCoral else VeltrixViolet
                                    )
                                }

                                OutlinedButton(
                                    onClick = startOrStopTranscribeAction,
                                    enabled = !isTranscribingAudio,
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("transcribe_record_button")
                                ) {
                                    if (isTranscribingAudio) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = ElectricCyan
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Transcribing…",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isRecordingForTranscription) Icons.Default.StopCircle else Icons.Default.Mic,
                                            contentDescription = null,
                                            tint = if (isRecordingForTranscription) StatusErrorCoral else ElectricCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isRecordingForTranscription) {
                                                androidx.compose.ui.res.stringResource(R.string.transcribe_stop_action)
                                            } else {
                                                androidx.compose.ui.res.stringResource(R.string.transcribe_record_action)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isRecordingForTranscription) StatusErrorCoral else ElectricCyan
                                        )
                                    }
                                }
                            }

                            if (transcriptionErrorMessage != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = transcriptionErrorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusErrorCoral,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = onDismissTranscriptionError,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Dismiss transcription error",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }

                            if (transcribedAudioText.isNotBlank()) {
                                Text(
                                    text = transcribedAudioText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("transcribed_audio_text")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onInsertTranscribedText,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("transcribe_use_prompt_button")
                                    ) {
                                        Text(
                                            text = androidx.compose.ui.res.stringResource(R.string.transcribe_use_in_prompt),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            val textToSend = transcribedAudioText
                                            onClearTranscribedAudio()
                                            onSubmitPrompt(textToSend)
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ElectricCyan,
                                            contentColor = MidnightNavy
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("transcribe_send_ai_button")
                                    ) {
                                        Text(
                                            text = androidx.compose.ui.res.stringResource(R.string.transcribe_send_to_ai),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Core Shortcuts Grid (CameraX Vision, Device Info, Architecture, Settings)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "INTELLIGENCE SHORTCUTS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Featured Sentinel AI Security Subsystem Entry Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    ElectricCyan.copy(alpha = 0.5f),
                                    VeltrixViolet.copy(alpha = 0.5f)
                                )
                            ),
                            shape = RoundedCornerShape(20.dp)
                        )
                        .testTag("shortcut_sentinel_security")
                        .clickable(onClick = onNavigateToSentinelSecurity),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            ElectricCyan.copy(alpha = 0.22f),
                                            VeltrixViolet.copy(alpha = 0.24f)
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = "Sentinel AI Security",
                                tint = ElectricCyan,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Sentinel AI • Rate My Device's Security",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Open Security Dashboard, weighted 100-point assessment & Stage 1 demo report",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ShortcutFeatureCard(
                        title = "CameraX AI Vision",
                        subtitle = "Live Camera Preview & Gemini Vision Analysis",
                        icon = Icons.Default.CameraAlt,
                        accentColor = ElectricCyan,
                        onClick = onNavigateToScreenUnderstanding,
                        testTag = "shortcut_screen_understanding",
                        modifier = Modifier.weight(1f)
                    )

                    ShortcutFeatureCard(
                        title = "Device Information",
                        subtitle = uiState.deviceSnapshot?.let {
                            "${it.manufacturer} ${it.model} • API ${it.sdkInt}"
                        } ?: "Live OEM & Hardware Telemetry",
                        icon = Icons.Default.Memory,
                        accentColor = VeltrixViolet,
                        onClick = onNavigateToDeviceInfo,
                        testTag = "shortcut_device_info",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ShortcutFeatureCard(
                        title = "Architecture & Phases",
                        subtitle = "8-Phase Roadmap & Modular Package Boundaries",
                        icon = Icons.Default.AccountTree,
                        accentColor = StatusReadyEmerald,
                        onClick = onNavigateToArchitecture,
                        testTag = "shortcut_architecture",
                        modifier = Modifier.weight(1f)
                    )

                    ShortcutFeatureCard(
                        title = "Settings & Privacy",
                        subtitle = "Voice, School Mode, Safety Rules & History Controls",
                        icon = Icons.Default.VerifiedUser,
                        accentColor = ElectricCyan,
                        onClick = onNavigateToSettings,
                        testTag = "shortcut_settings_card",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 6. Recent Conversations Section Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RECENT CONVERSATIONS (${uiState.recentConversations.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (authenticatedUser != null) {
                        TextButton(
                            onClick = onNavigateToConversationHistory,
                            modifier = Modifier.testTag("home_view_all_history_button")
                        ) {
                            Text(
                                text = androidx.compose.ui.res.stringResource(R.string.history_view_all_button),
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                    }
                    if (uiState.recentConversations.isNotEmpty()) {
                        TextButton(
                            onClick = onClearAllConversations,
                            modifier = Modifier.testTag("clear_all_conversations_button")
                        ) {
                            Text(
                                text = "Clear History",
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusErrorCoral
                            )
                        }
                    }
                }
            }
        }

        // 7. Recent Conversations List or Empty State
        if (uiState.recentConversations.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No Stored Conversations",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Your local session log is empty. Test a prompt above to inspect how VELTRIX classifies safety and device context.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(
                items = uiState.recentConversations,
                key = { it.id }
            ) { entry ->
                ConversationLogCard(
                    entry = entry,
                    onDelete = { onDeleteConversation(entry.id) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatusBadgePill(
    label: String,
    accentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accentColor.copy(alpha = 0.14f),
        border = androidx.compose.foundation.BorderStroke(1.dp, accentColor.copy(alpha = 0.4f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ShortcutFeatureCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .testTag(testTag)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConversationLogCard(
    entry: ConversationEntry,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safetyColor = when (entry.safetyClassification) {
        ActionSafetyLevel.LOW_RISK -> StatusReadyEmerald
        ActionSafetyLevel.REQUIRES_CONFIRMATION -> StatusWarningAmber
        ActionSafetyLevel.NEVER_AUTONOMOUS -> StatusErrorCoral
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadgePill(
                        label = entry.safetyClassification.title,
                        accentColor = safetyColor
                    )
                    Text(
                        text = "${entry.modeTag} • ${entry.timestampLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete conversation entry",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = "You: ${entry.userPrompt}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = entry.assistantResponse,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
