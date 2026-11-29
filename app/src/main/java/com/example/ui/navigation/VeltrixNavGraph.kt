package com.example.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import android.content.Intent
import android.net.Uri
import com.example.core.diagnostics.VeltrixDiagnostics
import com.example.core.memory.MemoryRetrievalStatus
import com.example.core.network.NetworkConnectivityMonitor
import com.example.core.supabase.SupabaseAuthCallbackBus
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.ConversationHistoryUiState
import com.example.domain.model.EmailAuthStep
import com.example.domain.model.MemoryUiState
import com.example.domain.model.UserProfileUiState
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.VeltrixViewModel
import com.example.ui.ai.AiProviderViewModel
import com.example.ui.assistant.VeltrixAiConversationViewModel
import com.example.ui.auth.AuthUiState
import com.example.ui.auth.AuthViewModel
import com.example.ui.auth.EmailAuthViewModel
import com.example.ui.components.AiAccessChoiceDialog
import com.example.ui.components.AiModeOnboardingNoticeDialog
import com.example.ui.conversations.ConversationHistoryViewModel
import com.example.ui.memory.MemoryViewModel
import com.example.ui.profile.UserProfileViewModel
import com.example.ui.screens.AiProviderSettingsScreen
import com.example.ui.screens.ArchitectureOverviewScreen
import com.example.ui.screens.CameraVisionScreen
import com.example.ui.screens.ConversationHistoryScreen
import com.example.ui.screens.DeviceInfoScreen
import com.example.ui.screens.EmailAuthScreen
import com.example.ui.screens.MemoryManagementScreen
import com.example.ui.screens.OtpVerificationScreen
import com.example.ui.screens.VeltrixHomeScreen
import com.example.ui.screens.VeltrixOnboardingScreen
import com.example.ui.screens.VeltrixSettingsScreen
import com.example.ui.screens.VeltrixSplashScreen
import com.example.ui.security.SecurityDashboardScreen
import com.example.ui.security.SecurityReportScreen
import com.example.ui.security.SentinelSecurityViewModel
import com.example.ui.security.ThreatDetailsScreen
import com.example.ui.theme.ElectricCyan
import com.example.ui.vision.CameraVisionViewModel

object VeltrixRoutes {
    const val ROUTE_SPLASH = "splash"
    const val ROUTE_ONBOARDING = "onboarding"
    const val ROUTE_AUTH = "email_auth"
    const val ROUTE_HOME = "home_assistant"
    const val ROUTE_CONVERSATION_HISTORY = "conversation_history"
    const val ROUTE_MEMORY_MANAGEMENT = "memory_management"
    const val ROUTE_SCREEN_UNDERSTANDING = "screen_understanding"
    const val ROUTE_DEVICE_INFO = "device_information"
    const val ROUTE_ARCHITECTURE = "architecture_overview"
    const val ROUTE_SETTINGS = "settings_privacy"
    const val ROUTE_AI_PROVIDER_SETTINGS = "ai_provider_settings"
    const val ROUTE_SENTINEL_DASHBOARD = "sentinel_security_dashboard"
    const val ROUTE_SENTINEL_REPORT = "sentinel_security_report"
    const val ROUTE_SENTINEL_THREAT_DETAIL = "sentinel_threat_detail/{findingId}"

    fun sentinelThreatDetailRoute(findingId: String): String =
        "sentinel_threat_detail/${android.net.Uri.encode(findingId)}"
}

private data class TopLevelNavItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

private val topLevelDestinations = listOf(
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_HOME,
        label = "Assistant",
        icon = Icons.Default.Home,
        testTag = "nav_home"
    ),
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_SENTINEL_DASHBOARD,
        label = "Security",
        icon = Icons.Default.Shield,
        testTag = "nav_security"
    ),
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_SCREEN_UNDERSTANDING,
        label = "Vision",
        icon = Icons.AutoMirrored.Filled.ScreenShare,
        testTag = "nav_vision"
    ),
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_DEVICE_INFO,
        label = "Device",
        icon = Icons.Default.Memory,
        testTag = "nav_device"
    ),
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_SETTINGS,
        label = "Settings",
        icon = Icons.Default.Settings,
        testTag = "nav_settings"
    )
)

/**
 * Root composition enforcing Splash -> Onboarding -> Passwordless Email OTP Gate ->
 * UID-keyed Authenticated VELTRIX Workspace.
 */
@Composable
fun VeltrixAppRoot(
    authViewModel: AuthViewModel,
    userSettings: VeltrixUserSettings,
    onCompleteOnboarding: () -> Unit,
    startOnSplash: Boolean = true,
    emailAuthViewModel: EmailAuthViewModel? = null
) {
    val context = LocalContext.current
    val resolvedEmailAuthViewModel: EmailAuthViewModel = emailAuthViewModel ?: viewModel(
        factory = EmailAuthViewModel.provideFactory(context.applicationContext)
    )
    val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
    val emailAuthUiState by resolvedEmailAuthViewModel.uiState.collectAsStateWithLifecycle()

    // Receive validated `veltrix://auth-callback` OAuth PKCE & recovery redirects from MainActivity
    LaunchedEffect(resolvedEmailAuthViewModel) {
        SupabaseAuthCallbackBus.callbackUris.collect { callbackUri ->
            resolvedEmailAuthViewModel.handleOAuthCallbackUri(callbackUri)
        }
    }

    // Launch browser for Supabase Google OAuth PKCE when prepared
    LaunchedEffect(emailAuthUiState.pendingOAuthLaunchUrl) {
        val url = emailAuthUiState.pendingOAuthLaunchUrl ?: return@LaunchedEffect
        resolvedEmailAuthViewModel.consumeOAuthLaunchUrl()
        runCatching {
            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
        }.onFailure { err ->
            VeltrixDiagnostics.logAuth(
                event = "supabase_oauth_browser_launch_failed",
                details = err.javaClass.simpleName,
                isError = true
            )
        }
    }

    var splashCompleted by rememberSaveable { mutableStateOf(!startOnSplash) }
    var replayingOnboarding by rememberSaveable { mutableStateOf(false) }

    when {
        !splashCompleted -> {
            VeltrixSplashScreen(
                onSplashFinished = { splashCompleted = true }
            )
        }

        !userSettings.onboardingCompleted || replayingOnboarding -> {
            VeltrixOnboardingScreen(
                onCompleteOnboarding = {
                    onCompleteOnboarding()
                    replayingOnboarding = false
                }
            )
        }

        else -> {
            when (val authState = authUiState.authState) {
                is AuthState.Authenticated -> {
                    // Provide a dedicated UID-scoped ViewModelStoreOwner owned by AuthViewModel:
                    // survives screen rotation while signed in, and immediately clears all user
                    // ViewModels (detaching Supabase streams & releasing voice resources) on
                    // sign-out or account switch.
                    val sessionStoreOwner = remember(authState.user.uid) {
                        authViewModel.getOrCreateSessionStoreOwner(authState.user.uid)
                    }
                    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionStoreOwner) {
                        key(authState.user.uid) {
                            val veltrixViewModel: VeltrixViewModel = viewModel(key = authState.user.uid)
                        val userProfileViewModel: UserProfileViewModel = viewModel(
                            key = "profile_${authState.user.uid}",
                            factory = UserProfileViewModel.provideFactory(
                                context = context.applicationContext,
                                authenticatedUser = authState.user,
                                initialLanguage = userSettings.language,
                                initialEducationMode = userSettings.educationModeEnabled,
                                initialSchoolMode = userSettings.schoolModeRestricted
                            )
                        )
                        val memoryViewModel: MemoryViewModel = viewModel(
                            key = "memory_${authState.user.uid}",
                            factory = MemoryViewModel.provideFactory(
                                context = context.applicationContext,
                                authenticatedUser = authState.user
                            )
                        )
                        val aiConversationViewModel: VeltrixAiConversationViewModel = viewModel(
                            key = "ai_conv_${authState.user.uid}",
                            factory = VeltrixAiConversationViewModel.provideFactory(
                                context = context.applicationContext,
                                authenticatedUser = authState.user
                            )
                        )
                        val conversationHistoryViewModel: ConversationHistoryViewModel = viewModel(
                            key = "conv_history_${authState.user.uid}",
                            factory = ConversationHistoryViewModel.provideFactory(
                                context = context.applicationContext,
                                authenticatedUser = authState.user
                            )
                        )
                        val cameraVisionViewModel: CameraVisionViewModel = viewModel(
                            key = "camera_vision_${authState.user.uid}",
                            factory = CameraVisionViewModel.provideFactory(
                                context = context.applicationContext,
                                authenticatedUser = authState.user
                            )
                        )
                        val sentinelSecurityViewModel: SentinelSecurityViewModel = viewModel(
                            key = "sentinel_security_${authState.user.uid}",
                            factory = SentinelSecurityViewModel.provideFactory(
                                userUid = authState.user.uid
                            )
                        )
                        val aiProviderViewModel: AiProviderViewModel = viewModel(
                            key = "ai_provider_${authState.user.uid}",
                            factory = AiProviderViewModel.provideFactory(
                                context = context.applicationContext,
                                userUid = authState.user.uid
                            )
                        )
                        VeltrixAuthenticatedWorkspace(
                            authenticatedUser = authState.user,
                            authUiState = authUiState,
                            veltrixViewModel = veltrixViewModel,
                            userProfileViewModel = userProfileViewModel,
                            memoryViewModel = memoryViewModel,
                            aiConversationViewModel = aiConversationViewModel,
                            conversationHistoryViewModel = conversationHistoryViewModel,
                            cameraVisionViewModel = cameraVisionViewModel,
                            sentinelSecurityViewModel = sentinelSecurityViewModel,
                            aiProviderViewModel = aiProviderViewModel,
                            onSwitchAccount = {
                                resolvedEmailAuthViewModel.resetFlow()
                                authViewModel.signOut()
                            },
                            onSignOut = {
                                resolvedEmailAuthViewModel.resetFlow()
                                authViewModel.signOut()
                            },
                            onRequestDeleteAccount = authViewModel::requestDeleteAccount,
                            onDismissDeleteAccountDialog = authViewModel::dismissDeleteAccountDialog,
                            onConfirmDeleteAccount = {
                                resolvedEmailAuthViewModel.resetFlow()
                                authViewModel.confirmDeleteAccount()
                            },
                            onDismissAuthMessages = authViewModel::clearMessages,
                            onReplayOnboarding = { replayingOnboarding = true }
                        )
                        }
                    }
                }

                AuthState.Loading, AuthState.Unauthenticated -> {
                    when (emailAuthUiState.step) {
                        EmailAuthStep.EMAIL_ENTRY -> {
                            EmailAuthScreen(
                                uiState = emailAuthUiState,
                                globalAuthError = authUiState.errorMessage,
                                globalAuthInfo = authUiState.infoMessage,
                                onEmailChanged = resolvedEmailAuthViewModel::onEmailChanged,
                                onSendOtp = resolvedEmailAuthViewModel::sendOtp,
                                onSelectAuthMode = resolvedEmailAuthViewModel::selectAuthMode,
                                onFullNameChanged = resolvedEmailAuthViewModel::onFullNameChanged,
                                onPasswordChanged = resolvedEmailAuthViewModel::onPasswordChanged,
                                onConfirmPasswordChanged = resolvedEmailAuthViewModel::onConfirmPasswordChanged,
                                onSignInWithPassword = resolvedEmailAuthViewModel::signInWithPassword,
                                onRegisterWithPassword = resolvedEmailAuthViewModel::registerWithPassword,
                                onSendPasswordReset = resolvedEmailAuthViewModel::sendPasswordReset,
                                onContinueWithGoogle = resolvedEmailAuthViewModel::startGoogleOAuth,
                                onDismissMessages = {
                                    resolvedEmailAuthViewModel.dismissMessages()
                                    authViewModel.clearMessages()
                                }
                            )
                        }

                        EmailAuthStep.OTP_VERIFICATION -> {
                            OtpVerificationScreen(
                                uiState = emailAuthUiState,
                                onOtpChanged = resolvedEmailAuthViewModel::onOtpChanged,
                                onVerifyOtp = resolvedEmailAuthViewModel::verifyOtp,
                                onResendOtp = resolvedEmailAuthViewModel::resendOtp,
                                onChangeEmail = resolvedEmailAuthViewModel::changeEmail,
                                onDismissMessages = resolvedEmailAuthViewModel::dismissMessages
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VeltrixAuthenticatedWorkspace(
    authenticatedUser: AuthenticatedUser,
    authUiState: AuthUiState,
    veltrixViewModel: VeltrixViewModel,
    userProfileViewModel: UserProfileViewModel,
    memoryViewModel: MemoryViewModel,
    aiConversationViewModel: VeltrixAiConversationViewModel,
    conversationHistoryViewModel: ConversationHistoryViewModel,
    cameraVisionViewModel: CameraVisionViewModel,
    sentinelSecurityViewModel: SentinelSecurityViewModel,
    aiProviderViewModel: AiProviderViewModel,
    onSwitchAccount: () -> Unit,
    onSignOut: () -> Unit,
    onRequestDeleteAccount: () -> Unit,
    onDismissDeleteAccountDialog: () -> Unit,
    onConfirmDeleteAccount: () -> Unit,
    onDismissAuthMessages: () -> Unit,
    onReplayOnboarding: () -> Unit
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val connectivityMonitor = remember(context.applicationContext) {
        NetworkConnectivityMonitor(context.applicationContext)
    }
    DisposableEffect(connectivityMonitor) {
        connectivityMonitor.start()
        onDispose { connectivityMonitor.stop() }
    }
    val isOnline by connectivityMonitor.isOnline.collectAsStateWithLifecycle()

    val uiState by veltrixViewModel.uiState.collectAsStateWithLifecycle()
    val userSettings by veltrixViewModel.userSettings.collectAsStateWithLifecycle()
    val profileUiState by userProfileViewModel.uiState.collectAsStateWithLifecycle()
    val memoryUiState by memoryViewModel.uiState.collectAsStateWithLifecycle()
    val aiUiState by aiConversationViewModel.uiState.collectAsStateWithLifecycle()
    val historyUiState by conversationHistoryViewModel.uiState.collectAsStateWithLifecycle()
    val visionUiState by cameraVisionViewModel.uiState.collectAsStateWithLifecycle()
    val sentinelUiState by sentinelSecurityViewModel.uiState.collectAsStateWithLifecycle()
    val aiProviderUiState by aiProviderViewModel.uiState.collectAsStateWithLifecycle()

    // Automatically recover any Supabase streams that entered an Error state while offline
    // as soon as real Android connectivity returns.
    var hadOfflineTransition by remember { mutableStateOf(false) }
    LaunchedEffect(isOnline) {
        if (!isOnline) {
            hadOfflineTransition = true
        } else if (hadOfflineTransition) {
            hadOfflineTransition = false
            val recoveringProfile = profileUiState is UserProfileUiState.Error
            val recoveringMemory = memoryUiState is MemoryUiState.Error
            val recoveringHistory = historyUiState is ConversationHistoryUiState.Error
            VeltrixDiagnostics.logNetwork(
                event = "reconnect_recovery_check",
                details = "profileRetry=$recoveringProfile memoryRetry=$recoveringMemory historyRetry=$recoveringHistory"
            )
            if (recoveringProfile) userProfileViewModel.ensureProfileSynced()
            if (recoveringMemory) memoryViewModel.retryInitialization()
            if (recoveringHistory) conversationHistoryViewModel.retrySync()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val navigateTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(VeltrixRoutes.ROUTE_HOME) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Post-login AI access mode onboarding dialogs (shown once until acknowledged, revisitable in Settings)
    if (aiProviderUiState.showPostLoginAccessChoice) {
        AiAccessChoiceDialog(
            onSelectFreeTier = {
                aiProviderViewModel.choosePostLoginAccessOption(com.example.domain.model.AiAccessMode.FREE_TIER)
            },
            onSelectByok = {
                aiProviderViewModel.choosePostLoginAccessOption(com.example.domain.model.AiAccessMode.BYOK)
            }
        )
    } else if (aiProviderUiState.activeOnboardingNoticeMode != null) {
        val activeNoticeMode = aiProviderUiState.activeOnboardingNoticeMode!!
        AiModeOnboardingNoticeDialog(
            mode = activeNoticeMode,
            onContinue = aiProviderViewModel::acknowledgeOnboardingNotice,
            onOpenAiSettings = if (!aiProviderUiState.isNoticeRevisitFromSettings) {
                {
                    navController.navigate(VeltrixRoutes.ROUTE_AI_PROVIDER_SETTINGS) {
                        launchSingleTop = true
                    }
                }
            } else {
                null
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        topLevelDestinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = item.label,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ElectricCyan,
                                    selectedTextColor = ElectricCyan,
                                    indicatorColor = ElectricCyan.copy(alpha = 0.16f)
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        topLevelDestinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = VeltrixRoutes.ROUTE_HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(VeltrixRoutes.ROUTE_HOME) {
                        val activeProfile = (profileUiState as? UserProfileUiState.Ready)?.profile
                        val readyMemory = memoryUiState as? MemoryUiState.Ready
                        val readyHistory = historyUiState as? ConversationHistoryUiState.Ready
                        val effectiveMemoryEnabled = readyMemory?.memoryEnabled
                            ?: activeProfile?.memoryEnabled
                            ?: true
                        val cachedMemories = readyMemory?.memories
                        val syncedEntries = readyHistory?.conversationEntries ?: aiUiState.recentConversations

                        val mergedHomeUiState = uiState.copy(
                            orbState = aiUiState.orbState,
                            isLiveSessionActive = aiUiState.isLiveSessionActive,
                            isMicrophoneMuted = aiUiState.isMicrophoneMuted,
                            textInput = aiUiState.textInput,
                            recentConversations = syncedEntries.take(8),
                            statusBannerMessage = aiUiState.statusBannerMessage
                                ?: readyHistory?.statusMessage
                                ?: uiState.statusBannerMessage
                        )

                        VeltrixHomeScreen(
                            uiState = mergedHomeUiState,
                            userSettings = userSettings,
                            authenticatedUser = authenticatedUser,
                            profileUiState = profileUiState,
                            memoryUiState = memoryUiState,
                            historyUiState = historyUiState,
                            isOnline = isOnline,
                            isSpeaking = aiUiState.isSpeaking,
                            isGeminiLiveConnected = aiUiState.isGeminiLiveConnected,
                            isLiveConnecting = aiUiState.isLiveConnecting,
                            isRecordingForTranscription = aiUiState.isRecordingForTranscription,
                            isTranscribingAudio = aiUiState.isTranscribingAudio,
                            transcribedAudioText = aiUiState.transcribedAudioText,
                            transcriptionErrorMessage = aiUiState.transcriptionErrorMessage,
                            streamingResponse = aiUiState.streamingResponse,
                            liveTranscript = aiUiState.liveTranscript,
                            activeMemoryContextCount = aiUiState.activeMemoryContextCount,
                            memoryContextDegraded = aiUiState.memoryContextStatus == MemoryRetrievalStatus.DEGRADED_FAILURE,
                            aiErrorMessage = aiUiState.aiErrorMessage,
                            confirmedMemorySaveNotice = aiUiState.confirmedMemorySaveNotice,
                            aiModeSummaryLabel = aiProviderUiState.activeModeSummaryLabel,
                            isQuotaExhausted = aiUiState.isQuotaExhausted,
                            isFreeTierDisabled = aiUiState.isFreeTierDisabled,
                            quotaNoticeMessage = aiUiState.quotaNoticeMessage,
                            onDismissQuotaNotice = aiConversationViewModel::dismissQuotaNotice,
                            onNavigateToAiProviderSettings = {
                                navController.navigate(VeltrixRoutes.ROUTE_AI_PROVIDER_SETTINGS) {
                                    launchSingleTop = true
                                }
                            },
                            onDismissMemoryNotice = memoryViewModel::dismissPersonalizationNotice,
                            onDismissMemoryStatus = memoryViewModel::clearStatusMessages,
                            onDismissAiError = aiConversationViewModel::dismissAiError,
                            onDismissConfirmedMemoryNotice = aiConversationViewModel::dismissConfirmedMemoryNotice,
                            onSelectOrbState = aiConversationViewModel::setOrbStatePreview,
                            onToggleVoiceSession = { hasMicPermission ->
                                aiConversationViewModel.toggleVoiceSession(
                                    hasMicPermission = hasMicPermission,
                                    userProfile = activeProfile,
                                    settings = userSettings,
                                    deviceSnapshot = uiState.deviceSnapshot,
                                    cachedMemories = cachedMemories,
                                    memoryEnabled = effectiveMemoryEnabled,
                                    externalRecentConversations = syncedEntries,
                                    onConversationRecorded = conversationHistoryViewModel::recordCompletedConversation
                                )
                            },
                            onToggleAudioTranscription = { hasMicPermission ->
                                aiConversationViewModel.toggleAudioTranscriptionRecording(
                                    hasMicPermission = hasMicPermission,
                                    language = activeProfile?.resolvedLanguage ?: userSettings.language
                                )
                            },
                            onInsertTranscribedText = aiConversationViewModel::insertTranscribedTextIntoPrompt,
                            onClearTranscribedAudio = aiConversationViewModel::clearTranscribedAudio,
                            onDismissTranscriptionError = aiConversationViewModel::dismissTranscriptionError,
                            onToggleMute = aiConversationViewModel::toggleMute,
                            onTextInputChanged = aiConversationViewModel::onTextInputChanged,
                            onSubmitPrompt = { promptOverride ->
                                aiConversationViewModel.submitPrompt(
                                    promptOverride = promptOverride,
                                    userProfile = activeProfile,
                                    settings = userSettings,
                                    deviceSnapshot = uiState.deviceSnapshot,
                                    cachedMemories = cachedMemories,
                                    memoryEnabled = effectiveMemoryEnabled,
                                    isVoiceTurn = false,
                                    externalRecentConversations = syncedEntries,
                                    onConversationRecorded = conversationHistoryViewModel::recordCompletedConversation
                                )
                            },
                            onDeleteConversation = { convId ->
                                conversationHistoryViewModel.deleteConversation(convId)
                                aiConversationViewModel.deleteConversation(convId)
                            },
                            onClearAllConversations = {
                                conversationHistoryViewModel.clearAllConversations()
                                aiConversationViewModel.clearAllConversations()
                            },
                            onDismissBanner = {
                                aiConversationViewModel.dismissBanner()
                                conversationHistoryViewModel.clearStatusMessages()
                                veltrixViewModel.dismissBanner()
                            },
                            onNavigateToConversationHistory = {
                                navController.navigate(VeltrixRoutes.ROUTE_CONVERSATION_HISTORY) {
                                    launchSingleTop = true
                                }
                            },
                            onNavigateToMemoryManagement = {
                                navController.navigate(VeltrixRoutes.ROUTE_MEMORY_MANAGEMENT) {
                                    launchSingleTop = true
                                }
                            },
                            onNavigateToScreenUnderstanding = {
                                navigateTopLevel(VeltrixRoutes.ROUTE_SCREEN_UNDERSTANDING)
                            },
                            onNavigateToSentinelSecurity = {
                                navigateTopLevel(VeltrixRoutes.ROUTE_SENTINEL_DASHBOARD)
                            },
                            onNavigateToDeviceInfo = {
                                veltrixViewModel.refreshDeviceIntelligence()
                                navigateTopLevel(VeltrixRoutes.ROUTE_DEVICE_INFO)
                            },
                            onNavigateToArchitecture = {
                                navigateTopLevel(VeltrixRoutes.ROUTE_ARCHITECTURE)
                            },
                            onNavigateToSettings = {
                                navigateTopLevel(VeltrixRoutes.ROUTE_SETTINGS)
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_CONVERSATION_HISTORY) {
                        ConversationHistoryScreen(
                            historyUiState = historyUiState,
                            onUpdateRetentionPolicy = conversationHistoryViewModel::updateRetentionPolicy,
                            onDeleteConversation = { convId ->
                                conversationHistoryViewModel.deleteConversation(convId)
                                aiConversationViewModel.deleteConversation(convId)
                            },
                            onClearAllConversations = {
                                conversationHistoryViewModel.clearAllConversations()
                                aiConversationViewModel.clearAllConversations()
                            },
                            onDismissStatusMessages = conversationHistoryViewModel::clearStatusMessages,
                            onRetrySync = conversationHistoryViewModel::retrySync,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_MEMORY_MANAGEMENT) {
                        MemoryManagementScreen(
                            memoryUiState = memoryUiState,
                            onToggleMemoryEnabled = memoryViewModel::setMemoryEnabled,
                            onRetryMemoryInit = memoryViewModel::retryInitialization,
                            onAddMemory = memoryViewModel::addManualMemory,
                            onEditMemory = memoryViewModel::editMemory,
                            onTogglePinMemory = memoryViewModel::togglePinMemory,
                            onDeleteMemory = memoryViewModel::deleteMemory,
                            onClearAllMemories = memoryViewModel::clearAllMemories,
                            onDismissStatusMessages = memoryViewModel::clearStatusMessages,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_SCREEN_UNDERSTANDING) {
                        val activeProfile = (profileUiState as? UserProfileUiState.Ready)?.profile
                        val readyMemory = memoryUiState as? MemoryUiState.Ready
                        val effectiveMemoryEnabled = readyMemory?.memoryEnabled
                            ?: activeProfile?.memoryEnabled
                            ?: true

                        CameraVisionScreen(
                            visionUiState = visionUiState,
                            snapshot = uiState.deviceSnapshot,
                            isOnline = isOnline,
                            isGeminiLiveConnected = aiUiState.isGeminiLiveConnected,
                            onVisionPromptChanged = cameraVisionViewModel::onVisionPromptChanged,
                            onToggleCameraLens = cameraVisionViewModel::toggleCameraLens,
                            onToggleFlash = cameraVisionViewModel::toggleFlash,
                            onCameraHardwareUpdated = cameraVisionViewModel::updateCameraHardwareState,
                            onCapturedForVisionAnalysis = { bitmap, promptOverride ->
                                cameraVisionViewModel.analyzeCapturedBitmap(
                                    bitmap = bitmap,
                                    promptOverride = promptOverride,
                                    userProfile = activeProfile,
                                    settings = userSettings,
                                    deviceSnapshot = uiState.deviceSnapshot,
                                    cachedMemories = readyMemory?.memories,
                                    memoryEnabled = effectiveMemoryEnabled,
                                    onConversationRecorded = conversationHistoryViewModel::recordCompletedConversation
                                )
                            },
                            onSendSnapshotToLiveVoice = { jpegBytes ->
                                aiConversationViewModel.sendLiveCameraFrame(
                                    jpegBytes = jpegBytes,
                                    promptHint = visionUiState.visionPrompt.takeIf { it.isNotBlank() }
                                ) { result ->
                                    result
                                        .onSuccess {
                                            cameraVisionViewModel.reportStatusNotice(
                                                "Camera snapshot sent to your active Gemini Live voice session."
                                            )
                                        }
                                        .onFailure { err ->
                                            cameraVisionViewModel.reportAnalysisError(
                                                err.localizedMessage ?: "Failed to share camera frame with Gemini Live."
                                            )
                                        }
                                }
                            },
                            onCaptureError = cameraVisionViewModel::reportAnalysisError,
                            onDismissError = cameraVisionViewModel::dismissError,
                            onDismissStatus = cameraVisionViewModel::dismissStatus,
                            onClearAnalysis = cameraVisionViewModel::clearAnalysis,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_SENTINEL_DASHBOARD) {
                        SecurityDashboardScreen(
                            uiState = sentinelUiState,
                            onStartAssessment = sentinelSecurityViewModel::startSecurityAssessment,
                            onCancelAssessment = sentinelSecurityViewModel::cancelSecurityAssessment,
                            onOpenFullReport = {
                                navController.navigate(VeltrixRoutes.ROUTE_SENTINEL_REPORT) {
                                    launchSingleTop = true
                                }
                            },
                            onSelectReportHistory = sentinelSecurityViewModel::selectReport,
                            onOpenFindingDetail = { findingId ->
                                navController.navigate(VeltrixRoutes.sentinelThreatDetailRoute(findingId)) {
                                    launchSingleTop = true
                                }
                            },
                            onDismissError = sentinelSecurityViewModel::dismissError
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_SENTINEL_REPORT) {
                        SecurityReportScreen(
                            report = sentinelUiState.activeReport,
                            onOpenFindingDetail = { findingId ->
                                navController.navigate(VeltrixRoutes.sentinelThreatDetailRoute(findingId)) {
                                    launchSingleTop = true
                                }
                            },
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_SENTINEL_DASHBOARD)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_SENTINEL_THREAT_DETAIL) { backStackEntry ->
                        val encodedId = backStackEntry.arguments?.getString("findingId").orEmpty()
                        val findingId = android.net.Uri.decode(encodedId)
                        ThreatDetailsScreen(
                            finding = sentinelUiState.findFinding(findingId),
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_SENTINEL_DASHBOARD)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_DEVICE_INFO) {
                        DeviceInfoScreen(
                            snapshot = uiState.deviceSnapshot,
                            onRefresh = veltrixViewModel::refreshDeviceIntelligence,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_ARCHITECTURE) {
                        ArchitectureOverviewScreen(
                            modules = uiState.architectureModules,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_SETTINGS) {
                        VeltrixSettingsScreen(
                            settings = userSettings,
                            authenticatedUser = authenticatedUser,
                            authUiState = authUiState,
                            profileUiState = profileUiState,
                            memoryUiState = memoryUiState,
                            historyUiState = historyUiState,
                            aiProviderUiState = aiProviderUiState,
                            onOpenAiProviderSettings = {
                                aiProviderViewModel.refreshFreeTierQuota()
                                navController.navigate(VeltrixRoutes.ROUTE_AI_PROVIDER_SETTINGS) {
                                    launchSingleTop = true
                                }
                            },
                            onToggleMemoryEnabled = memoryViewModel::setMemoryEnabled,
                            onRetryMemoryInit = memoryViewModel::retryInitialization,
                            onOpenMemoryManagement = {
                                navController.navigate(VeltrixRoutes.ROUTE_MEMORY_MANAGEMENT) {
                                    launchSingleTop = true
                                }
                            },
                            onDismissMemoryStatus = memoryViewModel::clearStatusMessages,
                            onUpdateHistoryRetentionPolicy = conversationHistoryViewModel::updateRetentionPolicy,
                            onOpenConversationHistory = {
                                navController.navigate(VeltrixRoutes.ROUTE_CONVERSATION_HISTORY) {
                                    launchSingleTop = true
                                }
                            },
                            onDismissHistoryStatus = conversationHistoryViewModel::clearStatusMessages,
                            onRetryProfileSync = userProfileViewModel::ensureProfileSynced,
                            onUpdateDisplayName = userProfileViewModel::updateDisplayName,
                            onUpdateResponseStyle = userProfileViewModel::updateResponseStyle,
                            onDismissProfileMessages = userProfileViewModel::clearMessages,
                            onSwitchAccount = onSwitchAccount,
                            onSignOut = onSignOut,
                            onRequestDeleteAccount = onRequestDeleteAccount,
                            onDismissDeleteAccountDialog = onDismissDeleteAccountDialog,
                            onConfirmDeleteAccount = onConfirmDeleteAccount,
                            onDismissAuthMessages = onDismissAuthMessages,
                            onUpdateTheme = veltrixViewModel::updateThemePreference,
                            onUpdateLanguage = { language ->
                                veltrixViewModel.updateLanguage(language)
                                userProfileViewModel.syncLanguagePreference(language)
                            },
                            onUpdateContinuousListening = veltrixViewModel::updateContinuousListening,
                            onUpdateVoiceInterruption = veltrixViewModel::updateVoiceInterruption,
                            onUpdateSpeechRate = veltrixViewModel::updateSpeechRate,
                            onUpdateRequireConfirmation = veltrixViewModel::updateRequireActionConfirmation,
                            onUpdateEducationMode = { enabled ->
                                veltrixViewModel.updateEducationMode(enabled)
                                userProfileViewModel.syncEducationMode(enabled)
                            },
                            onUpdateSchoolMode = { restricted ->
                                veltrixViewModel.updateSchoolModeRestricted(restricted)
                                userProfileViewModel.syncSchoolMode(restricted)
                            },
                            onUpdateMinimalDiagnostics = veltrixViewModel::updateMinimalDiagnostics,
                            onClearConversationHistory = {
                                conversationHistoryViewModel.clearAllConversations()
                                aiConversationViewModel.clearAllConversations()
                                veltrixViewModel.clearAllConversations()
                            },
                            onResetPreferences = veltrixViewModel::resetAllPreferences,
                            onReplayOnboarding = onReplayOnboarding,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }

                    composable(VeltrixRoutes.ROUTE_AI_PROVIDER_SETTINGS) {
                        AiProviderSettingsScreen(
                            uiState = aiProviderUiState,
                            onRequestModeSwitch = aiProviderViewModel::requestAccessModeSwitch,
                            onConfirmModeSwitch = aiProviderViewModel::confirmPendingModeSwitch,
                            onCancelModeSwitch = aiProviderViewModel::cancelPendingModeSwitch,
                            onSelectProvider = aiProviderViewModel::selectProvider,
                            onSelectModel = aiProviderViewModel::selectModel,
                            onDraftApiKeyChanged = aiProviderViewModel::onDraftApiKeyChanged,
                            onValidateAndSaveKey = aiProviderViewModel::validateAndSaveByokKey,
                            onDeleteKey = aiProviderViewModel::deleteByokKey,
                            onRefreshQuota = aiProviderViewModel::refreshFreeTierQuota,
                            onReopenInfoNotice = aiProviderViewModel::reopenInfoNotice,
                            onDismissMessages = aiProviderViewModel::dismissMessages,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_SETTINGS)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
