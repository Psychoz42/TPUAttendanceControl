package com.example.tputracking.data.remote.auth

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.toByteString
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Параметры незавершённой попытки браузерного входа (PKCE + state).
 * Хранится зашифрованным на время перехода в системный браузер (TTL 5 минут).
 */
data class PendingAuthAttempt(
    val state: String,
    val codeVerifier: String,
    val platform: String = MobileAuthPkce.PLATFORM_ANDROID,
    val createdAtMillis: Long,
    val expiresAtMillis: Long
) {
    override fun toString(): String =
        "PendingAuthAttempt(platform=$platform, state=***, codeVerifier=***, expiresAtMillis=$expiresAtMillis)"
}

/**
 * Генерация криптостойких PKCE-параметров (RFC 7636 / RFC 8252) и сборка HTTPS URL входа ТПУ.
 */
object MobileAuthPkce {

    const val PLATFORM_ANDROID = "android"
    const val START_PATH = "/api/v1/auth/mobile/start"
    const val CALLBACK_PATH = "/mobile/auth/android/callback"
    const val PENDING_TTL_MILLIS = 5 * 60 * 1000L

    private const val RANDOM_BYTES = 32
    private val secureRandom = SecureRandom()

    fun generateState(): String = randomBase64Url()

    fun generateCodeVerifier(): String = randomBase64Url()

    /** code_challenge = base64url(SHA-256(ASCII(code_verifier))) без '='. */
    fun computeCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return digest.toByteString().base64Url().trimEnd('=')
    }

    fun createPendingAttempt(nowMillis: Long = System.currentTimeMillis()): PendingAuthAttempt =
        PendingAuthAttempt(
            state = generateState(),
            codeVerifier = generateCodeVerifier(),
            platform = PLATFORM_ANDROID,
            createdAtMillis = nowMillis,
            expiresAtMillis = nowMillis + PENDING_TTL_MILLIS
        )

    /**
     * Формирует HTTPS URL для запуска системного браузера / Custom Tabs.
     * Все query-параметры корректно URL-кодируются через OkHttp HttpUrl.
     */
    fun buildStartUrl(
        baseUrl: String,
        state: String,
        codeChallenge: String,
        platform: String = PLATFORM_ANDROID
    ): String {
        val origin = baseUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid baseUrl")
        require(origin.scheme.equals("https", ignoreCase = true)) {
            "Браузерный вход ТПУ разрешён только по HTTPS"
        }

        return origin.newBuilder()
            .encodedPath(START_PATH)
            .query(null)
            .fragment(null)
            .addQueryParameter("platform", platform)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", codeChallenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()
    }

    private fun randomBase64Url(): String {
        val bytes = ByteArray(RANDOM_BYTES)
        secureRandom.nextBytes(bytes)
        return bytes.toByteString().base64Url().trimEnd('=')
    }
}
