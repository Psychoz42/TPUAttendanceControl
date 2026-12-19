package com.example.tputracking.data.local

import com.example.tputracking.data.remote.auth.PendingAuthAttempt
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.User
import kotlinx.coroutines.flow.Flow

/**
 * Защищённое локальное хранилище сессии пользователя (профиль, учётные данные сессии и PKCE-попытка).
 */
interface SessionStorage {
    val user: Flow<User?>
    val credential: Flow<SessionCredential?>
    val token: Flow<String?>
    val pendingAuth: Flow<PendingAuthAttempt?>

    suspend fun saveSession(user: User, credential: SessionCredential)
    suspend fun updateUser(user: User)
    suspend fun savePendingAuth(attempt: PendingAuthAttempt)
    suspend fun clearPendingAuth()
    suspend fun clearToken()

    /** Сбрасывает токен только если активный sessionId совпадает с тем, которым выполнялся запрос. */
    suspend fun clearTokenIfSessionMatches(sessionId: String): Boolean

    suspend fun clear()
}
