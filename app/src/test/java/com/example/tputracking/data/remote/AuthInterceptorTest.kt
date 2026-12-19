package com.example.tputracking.data.remote

import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * Проверка AuthInterceptor (раздел A2 ТЗ):
 * - SSO Bearer добавляется на /attendance/, /auth/mobile/me и /auth/mobile/logout при совпадении origin;
 * - LEGACY Bearer добавляется ТОЛЬКО на /attendance/, но НЕ на /auth/mobile/me и /auth/mobile/logout;
 * - токен никогда не уходит на /auth/login, /auth/mobile/exchange или сторонний хост;
 * - 3xx редиректы API отклоняются;
 * - запоздалый 401 от старого sessionId не сбрасывает новую активную сессию.
 */
class AuthInterceptorTest {

    private lateinit var server: MockWebServer
    private val sampleUser = User("acc-1", "ivanov", "Иванов Иван", canScan = true)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun clientFor(storage: FakeSessionStorage, configuredOrigin: String = server.url("/").toString()): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(AuthInterceptor(storage, configuredOrigin))
            .build()

    @Test
    fun ssoToken_attachedToProtectedEndpointsAndNotToLoginOrExchange() {
        val storage = FakeSessionStorage(sampleUser, "sso-token", mode = AuthMode.SSO)
        val client = clientFor(storage)
        repeat(5) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/me")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/logout")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/exchange")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/login")).build()).execute().close()

        assertEquals("Bearer sso-token", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer sso-token", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer sso-token", server.takeRequest().getHeader("Authorization"))
        assertNull(server.takeRequest().getHeader("Authorization"))
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun legacyToken_neverSentToNewMobileSsoEndpoints() {
        val storage = FakeSessionStorage(sampleUser, "legacy-jwt", mode = AuthMode.LEGACY)
        val client = clientFor(storage)
        repeat(3) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/me")).build()).execute().close()
        client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/logout")).build()).execute().close()

        assertEquals("Bearer legacy-jwt", server.takeRequest().getHeader("Authorization"))
        assertNull("Legacy JWT не должен уходить на mobile/me", server.takeRequest().getHeader("Authorization"))
        assertNull("Legacy JWT не должен уходить на mobile/logout", server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun mismatchedOrigin_neverReceivesBearerToken() {
        val storage = FakeSessionStorage(sampleUser, "sso-token", mode = AuthMode.SSO)
        // Конфигурация указывает на другой origin
        val client = clientFor(storage, configuredOrigin = "https://attendance.red.tpu.ru/")
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()

        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun unexpectedRedirect_isRejected() {
        val storage = FakeSessionStorage(sampleUser, "sso-token", mode = AuthMode.SSO)
        val client = clientFor(storage)
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example.com/steal"))

        var rejected = false
        try {
            client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()
        } catch (_: IOException) {
            rejected = true
        }
        assertTrue("Редиректы API должны отклоняться", rejected)
    }

    @Test
    fun http401_clearsOnlyMatchingSessionIdAndDoesNotWipeNewAccountSession() {
        val storage = FakeSessionStorage(
            initialUser = sampleUser,
            initialCredential = SessionCredential("session-A", AuthMode.SSO, "token-A", Long.MAX_VALUE)
        )
        // Эмулируем гонку: пока запрос от session-A летел, пользователь уже вошёл как session-B
        val raceClient = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(storage, server.url("/").toString()))
            .addInterceptor { chain ->
                kotlinx.coroutines.runBlocking {
                    storage.saveSession(
                        User("acc-2", "petrov", "Петров Пётр", canScan = true),
                        SessionCredential("session-B", AuthMode.SSO, "token-B", Long.MAX_VALUE)
                    )
                }
                chain.proceed(chain.request())
            }
            .build()

        server.enqueue(MockResponse().setResponseCode(401))
        raceClient.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()

        assertEquals("Запоздалый 401 от session-A не должен сбрасывать session-B", "session-B", storage.currentCredential?.sessionId)
        assertEquals("token-B", storage.currentToken)
    }

    @Test
    fun http401OnActiveSession_clearsTokenAndPreservesProfile() {
        val storage = FakeSessionStorage(sampleUser, "expired-token", mode = AuthMode.SSO, sessionId = "s1")
        val client = clientFor(storage)
        server.enqueue(MockResponse().setResponseCode(401))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build()).execute().close()

        assertNull(storage.currentToken)
        assertNotNull(storage.currentUser)
    }
}
