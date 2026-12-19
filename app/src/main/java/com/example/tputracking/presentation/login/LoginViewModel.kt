package com.example.tputracking.presentation.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.repository.AuthRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LoginViewModel(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    val sessionState: StateFlow<SessionState> = authRepository.sessionState

    private val _browserAuthUrl = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val browserAuthUrl: SharedFlow<String> = _browserAuthUrl.asSharedFlow()

    init {
        viewModelScope.launch {
            val email = authRepository.getExpiredSessionEmail() ?: return@launch
            if (_uiState.value.email.isEmpty()) {
                _uiState.value = _uiState.value.copy(
                    email = email,
                    infoMessage = "Сессия истекла, войдите снова"
                )
            }
        }
    }

    /** Основной сценарий: запуск браузерного входа ТПУ (PKCE + state). */
    fun startTpuBrowserLogin() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                errorMessage = null,
                infoMessage = null
            )
            authRepository.startBrowserAuth()
                .onSuccess { url ->
                    _browserAuthUrl.tryEmit(url)
                }
                .onFailure {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = "Не удалось открыть вход через ТПУ"
                    )
                }
        }
    }

    fun onBrowserLaunchFailed() {
        viewModelScope.launch {
            authRepository.cancelPendingBrowserAuth()
            _uiState.value = _uiState.value.copy(
                errorMessage = "На устройстве не найден браузер для входа через ТПУ"
            )
        }
    }

    // Методы временного legacy-входа (доступны в UI только в debug-сборке при включённом флаге)
    fun onEmailChanged(value: String) {
        _uiState.value = _uiState.value.copy(email = value, emailError = null)
    }

    fun onPasswordChanged(value: String) {
        _uiState.value = _uiState.value.copy(password = value, passwordError = null)
    }

    fun togglePasswordVisibility() {
        _uiState.value = _uiState.value.copy(isPasswordVisible = !_uiState.value.isPasswordVisible)
    }

    fun login() {
        val email = _uiState.value.email.trim()
        val password = _uiState.value.password

        var emailError: String? = null
        var passwordError: String? = null

        if (email.isEmpty()) {
            emailError = "Введите email"
        } else if (!email.endsWith("@tpu.ru")) {
            emailError = "Используйте TPU email"
        }

        if (password.isEmpty()) {
            passwordError = "Введите пароль"
        }

        _uiState.value = _uiState.value.copy(
            emailError = emailError,
            passwordError = passwordError
        )

        if (emailError == null && passwordError == null) {
            viewModelScope.launch {
                _uiState.value = _uiState.value.copy(
                    isLoading = true,
                    errorMessage = null,
                    infoMessage = null
                )

                val result = authRepository.login(email, password)

                when (result) {
                    is AuthResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            password = "",
                            isLoading = false,
                            isAuthorized = true
                        )
                    }

                    is AuthResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = result.message
                        )
                    }

                    AuthResult.Unauthorized -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = "Неверный логин или пароль"
                        )
                    }

                    AuthResult.Loading -> Unit
                }
            }
        }
    }

    override fun onCleared() {
        _uiState.value = _uiState.value.copy(password = "")
        super.onCleared()
    }
}
