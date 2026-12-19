package com.example.tputracking.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.example.tputracking.R
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.navigation.main.mainNavGraph
import com.example.tputracking.presentation.AppViewModelProvider
import com.example.tputracking.presentation.login.LoginScreen
import com.example.tputracking.presentation.login.LoginViewModel
import com.example.tputracking.presentation.session.AccessDeniedScreen
import com.example.tputracking.presentation.session.TemporaryErrorScreen
import com.example.tputracking.presentation.splash.SplashScreen
import com.example.tputracking.presentation.splash.SplashViewModel

@Composable
fun AppNavGraph(
    splashViewModel: SplashViewModel
) {
    val sessionState by splashViewModel.sessionState.collectAsState()

    when (val state = sessionState) {
        SessionState.Loading -> {
            SplashScreen(statusText = stringResource(R.string.session_loading))
        }

        SessionState.ExchangingCode -> {
            SplashScreen(statusText = stringResource(R.string.session_exchanging))
        }

        SessionState.CheckingProfile -> {
            SplashScreen(statusText = stringResource(R.string.session_checking_profile))
        }

        SessionState.LoggingOut -> {
            SplashScreen(statusText = stringResource(R.string.session_logging_out))
        }

        is SessionState.Unauthenticated,
        SessionState.BrowserAuthInProgress -> {
            val loginViewModel: LoginViewModel = viewModel(factory = AppViewModelProvider.Factory)
            LoginScreen(viewModel = loginViewModel)
        }

        is SessionState.AccessDenied -> {
            AccessDeniedScreen(
                user = state.user,
                onRecheckPermissions = splashViewModel::refreshProfile,
                onLogout = splashViewModel::logout
            )
        }

        is SessionState.TemporaryError -> {
            TemporaryErrorScreen(
                message = state.message,
                onRetry = splashViewModel::refreshProfile,
                onLogout = splashViewModel::logout
            )
        }

        is SessionState.Authorized -> {
            // Привязываем NavHost к accountId: при смене пользователя или выходе
            // полностью пересоздаётся стек навигации и сбрасываются Paging-кэши.
            key(state.user.accountId) {
                val navController = rememberNavController()
                NavHost(
                    navController = navController,
                    route = Graph.MAIN,
                    startDestination = Routes.Home.route
                ) {
                    mainNavGraph(navController)
                }
            }
        }
    }
}
