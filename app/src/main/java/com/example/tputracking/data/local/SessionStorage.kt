package com.example.tputracking.data.local

import com.example.tputracking.domain.model.User
import kotlinx.coroutines.flow.Flow

/**
 * Хранилище локальной сессии пользователя (профиль и JWT-токен).
 * Вынесено в интерфейс для изоляции Android DataStore / Keystore в модульных тестах.
 */
interface SessionStorage {
    val user: Flow<User?>
    val token: Flow<String?>
    suspend fun saveSession(user: User, token: String)
    suspend fun clearToken()
    suspend fun clear()
}
