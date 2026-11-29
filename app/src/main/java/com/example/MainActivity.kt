package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.supabase.SupabaseAuthCallbackBus
import com.example.data.preferences.VeltrixPreferencesRepository
import com.example.domain.model.ThemePreference
import com.example.domain.model.VeltrixUserSettings
import com.example.ui.auth.AuthViewModel
import com.example.ui.navigation.VeltrixAppRoot
import com.example.ui.theme.VeltrixTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SupabaseAuthCallbackBus.emitIfAuthCallback(intent?.dataString)

        enableEdgeToEdge()
        setContent {
            val preferencesRepository = remember { VeltrixPreferencesRepository(applicationContext) }
            val settings by preferencesRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = VeltrixUserSettings()
            )
            val scope = rememberCoroutineScope()

            val authViewModel: AuthViewModel = viewModel(
                factory = AuthViewModel.provideFactory(applicationContext)
            )

            val useDarkTheme = when (settings.themePreference) {
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
                ThemePreference.SYSTEM -> isSystemInDarkTheme()
            }

            // Keep Android 15 edge-to-edge system bar icons legible when switching between
            // in-app Dark and Light themes regardless of system theme state.
            DisposableEffect(useDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (useDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            VeltrixTheme(darkTheme = useDarkTheme) {
                VeltrixAppRoot(
                    authViewModel = authViewModel,
                    userSettings = settings,
                    onCompleteOnboarding = {
                        scope.launch {
                            preferencesRepository.setOnboardingCompleted(true)
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SupabaseAuthCallbackBus.emitIfAuthCallback(intent.dataString)
    }
}
