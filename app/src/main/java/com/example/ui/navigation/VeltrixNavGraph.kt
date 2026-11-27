package com.example.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.auth.ActivityAuthHost
import com.example.domain.model.AuthState
import com.example.domain.model.AuthenticatedUser
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.VeltrixViewModel
import com.example.ui.auth.AuthUiState
import com.example.ui.auth.AuthViewModel
import com.example.ui.memory.MemoryViewModel
import com.example.ui.profile.UserProfileViewModel
import com.example.ui.screens.ArchitectureOverviewScreen
import com.example.ui.screens.DeviceInfoScreen
import com.example.ui.screens.ScreenUnderstandingFoundationScreen
import com.example.ui.screens.VeltrixAuthScreen
import com.example.ui.screens.VeltrixHomeScreen
import com.example.ui.screens.VeltrixOnboardingScreen
import com.example.ui.screens.VeltrixSettingsScreen
import com.example.ui.screens.VeltrixSplashScreen
import com.example.ui.theme.ElectricCyan

object VeltrixRoutes {
    const val ROUTE_SPLASH = "splash"
    const val ROUTE_ONBOARDING = "onboarding"
    const val ROUTE_AUTH = "google_auth"
    const val ROUTE_HOME = "home_assistant"
    const val ROUTE_SCREEN_UNDERSTANDING = "screen_understanding"
    const val ROUTE_DEVICE_INFO = "device_information"
    const val ROUTE_ARCHITECTURE = "architecture_overview"
    const val ROUTE_SETTINGS = "settings_privacy"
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
        route = VeltrixRoutes.ROUTE_ARCHITECTURE,
        label = "Phases",
        icon = Icons.Default.AccountTree,
        testTag = "nav_architecture"
    ),
    TopLevelNavItem(
        route = VeltrixRoutes.ROUTE_SETTINGS,
        label = "Settings",
        icon = Icons.Default.Settings,
        testTag = "nav_settings"
    )
)

/**
 * Root composition enforcing Splash -> Onboarding -> Mandatory Google Sign-In Gate ->
 * UID-keyed Authenticated VELTRIX Workspace.
 */
@Composable
fun VeltrixAppRoot(
    authViewModel: AuthViewModel,
    userSettings: VeltrixUserSettings,
    onCompleteOnboarding: () -> Unit,
    startOnSplash: Boolean = true
) {
    val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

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
                    // Key composition and user-scoped ViewModels by Firebase UID so signing out
                    // or switching accounts tears down and recreates Firestore listeners cleanly.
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
                        VeltrixAuthenticatedWorkspace(
                            authenticatedUser = authState.user,
                            authUiState = authUiState,
                            veltrixViewModel = veltrixViewModel,
                            userProfileViewModel = userProfileViewModel,
                            memoryViewModel = memoryViewModel,
                            onSwitchAccount = {
                                activity?.let { authViewModel.switchAccount(ActivityAuthHost(it)) }
                            },
                            onSignOut = authViewModel::signOut,
                            onRequestDeleteAccount = authViewModel::requestDeleteAccount,
                            onDismissDeleteAccountDialog = authViewModel::dismissDeleteAccountDialog,
                            onConfirmDeleteAccount = {
                                activity?.let {
                                    authViewModel.confirmDeleteAccount(
                                        host = ActivityAuthHost(it),
                                        onBeforeAuthDelete = {
                                            val memCleanup = memoryViewModel.deleteAllMemoriesForAccountDeletion()
                                            if (memCleanup.isFailure) {
                                                Result.failure(
                                                    memCleanup.exceptionOrNull()
                                                        ?: IllegalStateException("Failed to remove saved AI memories.")
                                                )
                                            } else {
                                                userProfileViewModel.deleteCloudProfile()
                                            }
                                        }
                                    )
                                }
                            },
                            onDismissAuthMessages = authViewModel::clearMessages,
                            onReplayOnboarding = { replayingOnboarding = true }
                        )
                    }
                }

                AuthState.Loading, AuthState.Unauthenticated -> {
                    VeltrixAuthScreen(
                        authUiState = authUiState,
                        onAttemptSilentSignIn = {
                            activity?.let { authViewModel.attemptSilentSignInIfNeeded(ActivityAuthHost(it)) }
                        },
                        onSignInWithGoogle = {
                            activity?.let { authViewModel.signInWithGoogle(ActivityAuthHost(it)) }
                        },
                        onDismissMessages = authViewModel::clearMessages
                    )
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
    onSwitchAccount: () -> Unit,
    onSignOut: () -> Unit,
    onRequestDeleteAccount: () -> Unit,
    onDismissDeleteAccountDialog: () -> Unit,
    onConfirmDeleteAccount: () -> Unit,
    onDismissAuthMessages: () -> Unit,
    onReplayOnboarding: () -> Unit
) {
    val navController = rememberNavController()
    val uiState by veltrixViewModel.uiState.collectAsStateWithLifecycle()
    val userSettings by veltrixViewModel.userSettings.collectAsStateWithLifecycle()
    val profileUiState by userProfileViewModel.uiState.collectAsStateWithLifecycle()
    val memoryUiState by memoryViewModel.uiState.collectAsStateWithLifecycle()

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
                        VeltrixHomeScreen(
                            uiState = uiState,
                            userSettings = userSettings,
                            authenticatedUser = authenticatedUser,
                            profileUiState = profileUiState,
                            memoryUiState = memoryUiState,
                            onDismissMemoryNotice = memoryViewModel::dismissPersonalizationNotice,
                            onDismissMemoryStatus = memoryViewModel::clearStatusMessages,
                            onSelectOrbState = veltrixViewModel::setOrbState,
                            onToggleVoiceSession = veltrixViewModel::toggleVoicePreviewSession,
                            onToggleMute = veltrixViewModel::toggleMute,
                            onTextInputChanged = veltrixViewModel::onTextInputChanged,
                            onSubmitPrompt = { promptOverride ->
                                val rawText = (promptOverride ?: uiState.textInput).trim()
                                veltrixViewModel.submitTextPrompt(promptOverride)
                                if (rawText.isNotEmpty()) {
                                    memoryViewModel.processUserMessageForMemory(rawText)
                                }
                            },
                            onDeleteConversation = veltrixViewModel::deleteConversation,
                            onClearAllConversations = veltrixViewModel::clearAllConversations,
                            onDismissBanner = veltrixViewModel::dismissBanner,
                            onNavigateToScreenUnderstanding = {
                                navigateTopLevel(VeltrixRoutes.ROUTE_SCREEN_UNDERSTANDING)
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

                    composable(VeltrixRoutes.ROUTE_SCREEN_UNDERSTANDING) {
                        ScreenUnderstandingFoundationScreen(
                            snapshot = uiState.deviceSnapshot,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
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
                            onToggleMemoryEnabled = memoryViewModel::setMemoryEnabled,
                            onRetryMemoryInit = memoryViewModel::retryInitialization,
                            onDismissMemoryStatus = memoryViewModel::clearStatusMessages,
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
                            onClearConversationHistory = veltrixViewModel::clearAllConversations,
                            onResetPreferences = veltrixViewModel::resetAllPreferences,
                            onReplayOnboarding = onReplayOnboarding,
                            onBack = {
                                if (!navController.popBackStack()) {
                                    navigateTopLevel(VeltrixRoutes.ROUTE_HOME)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
