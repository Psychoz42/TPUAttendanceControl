package com.example.tputracking.data.remote

import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.domain.model.AuthMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Добавляет `Authorization: Bearer <token>` строго для согласованных защищённых API
 * и только при точном совпадении origin (scheme, host, port) с конфигурацией сервера:
 * - SSO: `/api/v1/attendance/`, `/api/v1/auth/mobile/me`, `/api/v1/auth/mobile/logout`;
 * - LEGACY: только `/api/v1/attendance/` (legacy JWT никогда не уходит в mobile/me и mobile/logout).
 *
 * Ответ 401 сбрасывает токен только если активная сессия совпадает с той, которая использовалась
 * в запросе (защита от гонки запоздалого 401 при смене аккаунта).
 */
class AuthInterceptor(
    private val sessionStorage: SessionStorage,
    configuredBaseUrl: String,
    private val onSessionInvalidated: (() -> Unit)? = null
) : Interceptor {

    private val allowedOrigin: HttpUrl? = configuredBaseUrl.toHttpUrlOrNull()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath

        val isAttendancePath = path.startsWith("/api/v1/attendance/")
        val isMobileProtectedPath =
            path == "/api/v1/auth/mobile/me" || path == "/api/v1/auth/mobile/logout"

        if (!isAttendancePath && !isMobileProtectedPath) {
            return proceedAndRejectRedirect(chain, request)
        }

        if (!matchesConfiguredOrigin(request.url)) {
            return proceedAndRejectRedirect(chain, request)
        }

        val credential = runBlocking { sessionStorage.credential.first() }
        val allowCredentialForPath = when (credential?.mode) {
            AuthMode.SSO -> true
            AuthMode.LEGACY -> isAttendancePath
            null -> false
        }

        val authorized = if (credential != null && allowCredentialForPath) {
            request.newBuilder()
                .header("Authorization", "Bearer ${credential.token}")
                .build()
        } else {
            request
        }

        val response = proceedAndRejectRedirect(chain, authorized)

        // При 401 на защищённом API (кроме logout) сбрасываем сессию только если sessionId всё ещё актуален
        if (response.code == 401 && credential != null && allowCredentialForPath && path != "/api/v1/auth/mobile/logout") {
            val invalidated = runBlocking {
                sessionStorage.clearTokenIfSessionMatches(credential.sessionId)
            }
            if (invalidated) {
                onSessionInvalidated?.invoke()
            }
        }
        return response
    }

    private fun matchesConfiguredOrigin(url: HttpUrl): Boolean {
        val origin = allowedOrigin ?: return false
        return url.scheme.equals(origin.scheme, ignoreCase = true) &&
            url.host.equals(origin.host, ignoreCase = true) &&
            url.port == origin.port
    }

    private fun proceedAndRejectRedirect(chain: Interceptor.Chain, request: okhttp3.Request): Response {
        val response = chain.proceed(request)
        if (response.isRedirect) {
            response.close()
            throw IOException("Неожиданное перенаправление API (${response.code})")
        }
        return response
    }
}
