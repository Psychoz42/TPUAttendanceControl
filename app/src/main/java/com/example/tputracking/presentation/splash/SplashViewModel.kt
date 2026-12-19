package com.example.tputracking.presentation.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.repository.AuthRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SplashViewModel(
    private val repository: AuthRepository
) : ViewModel() {

    val sessionState: StateFlow<SessionState> = repository.sessionState

    fun refreshProfile() {
        viewModelScope.launch {
            repository.refreshProfile()
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
        }
    }
}
