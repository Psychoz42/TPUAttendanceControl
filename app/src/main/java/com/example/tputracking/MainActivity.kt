package com.example.tputracking

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.tputracking.data.remote.auth.MobileAuthPkce
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.navigation.AppNavGraph
import com.example.tputracking.presentation.AppViewModelProvider
import com.example.tputracking.ui.theme.AttendanceTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var callbackReceivedOnThisResume = false
    private var initialBootDone = false

    private val authRepository
        get() = (application as TPUTrackingApplication).container.authRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        val callbackUri = extractAuthCallbackUri(intent)
        if (callbackUri != null) {
            callbackReceivedOnThisResume = true
            initialBootDone = true
            // Очищаем data, чтобы поворот экрана не повторил уже обработанный callback
            intent.data = null
            lifecycleScope.launch {
                authRepository.handleAuthCallback(callbackUri)
            }
        } else if (savedInstanceState == null &&
            authRepository.sessionState.value is SessionState.Loading
        ) {
            initialBootDone = true
            lifecycleScope.launch {
                authRepository.initializeSession()
            }
        } else {
            initialBootDone = true
        }

        setContent {
            AttendanceTheme {
                AppNavGraph(
                    splashViewModel = viewModel(factory = AppViewModelProvider.Factory)
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val callbackUri = extractAuthCallbackUri(intent)
        if (callbackUri != null) {
            callbackReceivedOnThisResume = true
            intent.data = null
            lifecycleScope.launch {
                authRepository.handleAuthCallback(callbackUri)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val hadCallback = callbackReceivedOnThisResume
        callbackReceivedOnThisResume = false

        if (!initialBootDone || hadCallback) return

        val currentState = authRepository.sessionState.value
        lifecycleScope.launch {
            when (currentState) {
                is SessionState.BrowserAuthInProgress -> {
                    // Пользователь вернулся из браузера без App Link callback (закрыл вкладку)
                    authRepository.cancelPendingBrowserAuth()
                }
                is SessionState.Authorized,
                is SessionState.AccessDenied -> {
                    // При возврате из фона обновляем профиль и право canScan по серверу
                    authRepository.refreshProfile()
                }
                else -> Unit
            }
        }
    }

    private fun extractAuthCallbackUri(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.path != MobileAuthPkce.CALLBACK_PATH) return null
        return uri.toString()
    }
}
