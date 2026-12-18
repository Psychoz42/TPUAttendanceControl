package com.example.tputracking.presentation.login

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    val isPasswordVisible: Boolean = false,
    val emailError: String? = null,
    val passwordError: String? = null,
    val isLoading: Boolean = false,
    val isAuthorized: Boolean = false,
    val errorMessage: String? = null,
    // Нейтральная подсказка, например «Сессия истекла»: поля не подсвечиваются как ошибка
    val infoMessage: String? = null
) {
    // Не раскрываем пароль при сериализации состояния в строку (логи, отладка, краш-отчёты)
    override fun toString(): String =
        "LoginUiState(email=$email, password=***, isPasswordVisible=$isPasswordVisible, " +
            "emailError=$emailError, passwordError=$passwordError, isLoading=$isLoading, " +
            "isAuthorized=$isAuthorized, errorMessage=$errorMessage, infoMessage=$infoMessage)"
}
