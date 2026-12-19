package com.example.tputracking.domain.repository

import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.model.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {

    val sessionState: StateFlow<SessionState>

    /** Создаёт PKCE + state, сохраняет попытку и возвращает HTTPS URL для системного браузера. */
    suspend fun startBrowserAuth(): Result<String>

    /** Обрабатывает возврат по App Link (code/error + state). Ошибочная ссылка не меняет сессию. */
    suspend fun handleAuthCallback(rawCallbackUri: String)

    /** Вызывается при возврате из браузера без callback (пользователь закрыл вкладку). */
    suspend fun cancelPendingBrowserAuth()

    /** Инициализация при запуске приложения (восстановление сессии / проверка профиля). */
    suspend fun initializeSession()

    /** Обновление профиля и права canScan с сервера (при старте, возврате из фона и после 403). */
    suspend fun refreshProfile()

    /** Временный legacy-вход (только для согласованного изолированного тестового режима). */
    suspend fun login(
        email: String,
        password: String
    ): AuthResult

    /** Явный выход: серверный отзыв сессии (для SSO), очистка токена, профиля и локального журнала. */
    suspend fun logout()

    suspend fun isLoggedIn(): Boolean

    fun sessionActive(): Flow<Boolean>

    suspend fun getExpiredSessionEmail(): String?

    fun getUser(): Flow<User?>
}
