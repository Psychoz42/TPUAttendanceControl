package com.example.tputracking.presentation

import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.tputracking.TPUTrackingApplication
import com.example.tputracking.presentation.history.HistoryViewModel
import com.example.tputracking.presentation.home.HomeViewModel
import com.example.tputracking.presentation.login.LoginViewModel
import com.example.tputracking.presentation.scanner.QRScannerViewModel
import com.example.tputracking.presentation.splash.SplashViewModel

object AppViewModelProvider {
    val Factory = viewModelFactory {
        initializer {
            SplashViewModel(
                tpuTrackingApplication().container.authRepository
            )
        }

        initializer {
            LoginViewModel(
                tpuTrackingApplication().container.authRepository
            )
        }

        initializer {
            HomeViewModel(
                tpuTrackingApplication().container.authRepository,
                tpuTrackingApplication().container.attendanceRepository
            )
        }

        initializer {
            HistoryViewModel(
                tpuTrackingApplication().container.attendanceRepository
            )
        }

        initializer {
            QRScannerViewModel(
                tpuTrackingApplication().container.attendanceRepository,
                tpuTrackingApplication().container.authRepository
            )
        }
    }
}

fun CreationExtras.tpuTrackingApplication(): TPUTrackingApplication =
    (this[AndroidViewModelFactory.APPLICATION_KEY] as TPUTrackingApplication)
