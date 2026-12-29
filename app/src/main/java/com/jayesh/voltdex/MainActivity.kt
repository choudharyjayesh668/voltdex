package com.jayesh.voltdex

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jayesh.voltdex.data.local.VoltDexAppContainer
import com.jayesh.voltdex.data.supabase.AuthState
import com.jayesh.voltdex.domain.model.ThemeMode
import com.jayesh.voltdex.ui.navigation.VoltDexApp
import com.jayesh.voltdex.ui.screens.AuthScreen
import com.jayesh.voltdex.ui.theme.VoltDexTheme
import com.jayesh.voltdex.viewmodel.AppThemeViewModel
import com.jayesh.voltdex.viewmodel.AuthViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Register lifecycle/network observers only — sync NEVER starts until signed in.
        VoltDexAppContainer.getInstance(applicationContext)
            .catalogueSyncScheduler
            .registerAndStart()
        enableEdgeToEdge()
        setContent {
            val themeViewModel: AppThemeViewModel = viewModel()
            val authViewModel: AuthViewModel = viewModel()
            val themeMode by themeViewModel.themeMode.collectAsStateWithLifecycle()
            val authState by authViewModel.authState.collectAsStateWithLifecycle()
            val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            VoltDexTheme(darkTheme = isDarkTheme) {
                when (val session = authState) {
                    is AuthState.SignedIn -> {
                        VoltDexApp(
                            userId = session.userId,
                            userEmail = session.email,
                            isOwner = session.isOwner,
                            onSignOut = authViewModel::signOut
                        )
                    }
                    AuthState.Loading,
                    AuthState.SignedOut -> {
                        AuthScreen(
                            uiState = authUiState,
                            onSignIn = authViewModel::signIn,
                            onSignUp = authViewModel::signUp,
                            onNavigateToRegister = authViewModel::navigateToRegister,
                            onNavigateToLogin = authViewModel::navigateToLogin,
                            onClearFeedback = authViewModel::clearFeedback
                        )
                    }
                }
            }
        }
    }
}
