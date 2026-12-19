package com.example.tputracking.data.local

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.tputracking.data.local.security.CryptoManager
import com.example.tputracking.data.remote.auth.PendingAuthAttempt
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Старые ключи открытого профиля (удаляются миграцией)
private val LEGACY_KEY_USERNAME = stringPreferencesKey("username")
private val LEGACY_KEY_FULL_NAME = stringPreferencesKey("full_name")
private val LEGACY_KEY_EMAIL = stringPreferencesKey("email")
private val LEGACY_KEY_GROUP = stringPreferencesKey("group")

// Устаревший ключ отдельного JWT без метаданных сессии
private val LEGACY_KEY_TOKEN_ENCRYPTED = stringPreferencesKey("token_encrypted")

private val KEY_USER_ENCRYPTED = stringPreferencesKey("user_encrypted")
private val KEY_CREDENTIAL_ENCRYPTED = stringPreferencesKey("credential_encrypted")
private val KEY_PENDING_AUTH_ENCRYPTED = stringPreferencesKey("pending_auth_encrypted")

private val cryptoManager by lazy { CryptoManager() }

private val Context.dataStore by preferencesDataStore(
    name = "user_prefs",
    produceMigrations = { listOf(CleanupLegacyKeysMigration) }
)

/** Удаляет устаревшие незашифрованные ключи и переносит старый профиль в зашифрованный формат без присвоения SSO accountId. */
private object CleanupLegacyKeysMigration : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData.contains(LEGACY_KEY_USERNAME) ||
            currentData.contains(LEGACY_KEY_FULL_NAME) ||
            currentData.contains(LEGACY_KEY_EMAIL) ||
            currentData.contains(LEGACY_KEY_GROUP)

    override suspend fun migrate(currentData: Preferences): Preferences {
        val prefs = currentData.toMutablePreferences()
        prefs.remove(LEGACY_KEY_USERNAME)
        prefs.remove(LEGACY_KEY_FULL_NAME)
        prefs.remove(LEGACY_KEY_EMAIL)
        prefs.remove(LEGACY_KEY_GROUP)
        return prefs.toPreferences()
    }

    override suspend fun cleanUp() = Unit
}

private fun User.toJson(): String =
    JSONObject()
        .put("accountId", accountId)
        .put("username", username)
        .put("fullName", fullName)
        .put("canScan", canScan)
        .put("canTeach", canTeach)
        .put("canModerateTeacherRequests", canModerateTeacherRequests)
        .put("email", email ?: JSONObject.NULL)
        .put("group", group ?: JSONObject.NULL)
        .put("role", role)
        .toString()

private fun userFromJson(json: String): User? {
    return try {
        val obj = JSONObject(json)
        val username = obj.optString("username")
        if (username.isBlank()) return null
        val accountId = obj.optString("accountId").ifBlank { "" }
        User(
            accountId = accountId,
            username = username,
            fullName = obj.optString("fullName"),
            canScan = obj.optBoolean("canScan", false),
            canTeach = obj.optBoolean("canTeach", false),
            canModerateTeacherRequests = obj.optBoolean("canModerateTeacherRequests", false),
            email = obj.optString("email").takeIf { it.isNotBlank() && !obj.isNull("email") },
            group = obj.optString("group").takeIf { it.isNotBlank() && !obj.isNull("group") },
            role = obj.optString("role")
        )
    } catch (_: Exception) {
        null
    }
}

private fun SessionCredential.toJson(): String =
    JSONObject()
        .put("sessionId", sessionId)
        .put("mode", mode.name)
        .put("token", token)
        .put("expiresAtMillis", expiresAtMillis ?: JSONObject.NULL)
        .toString()

private fun credentialFromJson(json: String): SessionCredential? {
    return try {
        val obj = JSONObject(json)
        val sessionId = obj.getString("sessionId")
        val mode = AuthMode.valueOf(obj.getString("mode"))
        val token = obj.getString("token")
        val expiresAtMillis = if (obj.isNull("expiresAtMillis")) null else obj.getLong("expiresAtMillis")
        if (sessionId.isBlank() || token.isBlank()) return null
        SessionCredential(
            sessionId = sessionId,
            mode = mode,
            token = token,
            expiresAtMillis = expiresAtMillis
        )
    } catch (_: Exception) {
        null
    }
}

private fun PendingAuthAttempt.toJson(): String =
    JSONObject()
        .put("state", state)
        .put("codeVerifier", codeVerifier)
        .put("platform", platform)
        .put("createdAtMillis", createdAtMillis)
        .put("expiresAtMillis", expiresAtMillis)
        .toString()

private fun pendingAuthFromJson(json: String): PendingAuthAttempt? {
    return try {
        val obj = JSONObject(json)
        val state = obj.getString("state")
        val verifier = obj.getString("codeVerifier")
        if (state.isBlank() || verifier.isBlank()) return null
        PendingAuthAttempt(
            state = state,
            codeVerifier = verifier,
            platform = obj.optString("platform", "android"),
            createdAtMillis = obj.getLong("createdAtMillis"),
            expiresAtMillis = obj.getLong("expiresAtMillis")
        )
    } catch (_: Exception) {
        null
    }
}

/**
 * Профиль, учётные данные сессии (token + expiresAt + sessionId + mode) и временная PKCE-попытка
 * хранятся в DataStore в зашифрованном виде (AES-256-GCM, ключ в Android Keystore).
 */
class UserPreferences(private val context: Context) : SessionStorage {

    override val user: Flow<User?> = context.dataStore.data.map { prefs ->
        val encrypted = prefs[KEY_USER_ENCRYPTED] ?: return@map null
        cryptoManager.decrypt(encrypted)?.let(::userFromJson)
    }.flowOn(Dispatchers.IO)

    override val credential: Flow<SessionCredential?> = context.dataStore.data.map { prefs ->
        val encrypted = prefs[KEY_CREDENTIAL_ENCRYPTED]
        if (encrypted != null) {
            return@map cryptoManager.decrypt(encrypted)?.let(::credentialFromJson)
        }
        // Безопасная обратная совместимость со старым ключом token_encrypted:
        // интерпретируется строго как LEGACY и не допускается к новым SSO-эндпоинтам.
        val legacyToken = prefs[LEGACY_KEY_TOKEN_ENCRYPTED]?.let(cryptoManager::decrypt)
            ?: return@map null
        SessionCredential(
            sessionId = "legacy-migrated",
            mode = AuthMode.LEGACY,
            token = legacyToken,
            expiresAtMillis = null
        )
    }.flowOn(Dispatchers.IO)

    override val token: Flow<String?> = credential.map { it?.token }

    override val pendingAuth: Flow<PendingAuthAttempt?> = context.dataStore.data.map { prefs ->
        val encrypted = prefs[KEY_PENDING_AUTH_ENCRYPTED] ?: return@map null
        cryptoManager.decrypt(encrypted)?.let(::pendingAuthFromJson)
    }.flowOn(Dispatchers.IO)

    /** Профиль и учётные данные сессии пишутся атомарно в одном edit. */
    override suspend fun saveSession(user: User, credential: SessionCredential) {
        val (encryptedUser, encryptedCred) = withContext(Dispatchers.IO) {
            cryptoManager.encrypt(user.toJson()) to cryptoManager.encrypt(credential.toJson())
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_USER_ENCRYPTED] = encryptedUser
            prefs[KEY_CREDENTIAL_ENCRYPTED] = encryptedCred
            prefs.remove(LEGACY_KEY_TOKEN_ENCRYPTED)
        }
    }

    override suspend fun updateUser(user: User) {
        val encryptedUser = withContext(Dispatchers.IO) {
            cryptoManager.encrypt(user.toJson())
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_USER_ENCRYPTED] = encryptedUser
        }
    }

    override suspend fun savePendingAuth(attempt: PendingAuthAttempt) {
        val encrypted = withContext(Dispatchers.IO) {
            cryptoManager.encrypt(attempt.toJson())
        }
        context.dataStore.edit { prefs ->
            prefs[KEY_PENDING_AUTH_ENCRYPTED] = encrypted
        }
    }

    override suspend fun clearPendingAuth() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_PENDING_AUTH_ENCRYPTED)
        }
    }

    /** Сбрасывает только токен: профиль остаётся для идентификации повторного входа того же аккаунта. */
    override suspend fun clearToken() {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_CREDENTIAL_ENCRYPTED)
            prefs.remove(LEGACY_KEY_TOKEN_ENCRYPTED)
        }
    }

    override suspend fun clearTokenIfSessionMatches(sessionId: String): Boolean {
        var cleared = false
        context.dataStore.edit { prefs ->
            val current = prefs[KEY_CREDENTIAL_ENCRYPTED]
                ?.let(cryptoManager::decrypt)
                ?.let(::credentialFromJson)
            if (current != null && current.sessionId == sessionId) {
                prefs.remove(KEY_CREDENTIAL_ENCRYPTED)
                prefs.remove(LEGACY_KEY_TOKEN_ENCRYPTED)
                cleared = true
            } else if (current == null && sessionId == "legacy-migrated" && prefs.contains(LEGACY_KEY_TOKEN_ENCRYPTED)) {
                prefs.remove(LEGACY_KEY_TOKEN_ENCRYPTED)
                cleared = true
            }
        }
        return cleared
    }

    override suspend fun clear() {
        context.dataStore.edit { prefs ->
            prefs.clear()
        }
    }
}
