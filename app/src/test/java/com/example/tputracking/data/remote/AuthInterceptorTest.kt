package com.example.tputracking.data.remote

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
import org.junit.Before
import org.junit.Test

/**
 * Проверка AuthInterceptor:
 * - токен передаётся только на `/api/v1/attendance/...`;
 * - на `/api/v1/auth/login` и сторонние пути заголовок Authorization не добавляется;
 * - ответ HTTP 401 сбрасывает токен, но сохраняет профиль пользователя для подстановки email.
 */
class AuthInterceptorTest {

    private lateinit var server: MockWebServer
    private val sampleUser = User("ivanov", "Иванов Иван", "ivanov@tpu.ru", "8К31", User.ROLE_STUDENT)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun attendanceEndpoint_receivesBearerToken() {
        val storage = FakeSessionStorage(sampleUser, "jwt-secret-token")
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(storage)).build()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build())
            .execute().close()

        val recorded = server.takeRequest()
        assertEquals("Bearer jwt-secret-token", recorded.getHeader("Authorization"))
        assertEquals("jwt-secret-token", storage.currentToken)
    }

    @Test
    fun loginAndOtherEndpoints_doNotReceiveBearerToken() {
        val storage = FakeSessionStorage(sampleUser, "jwt-secret-token")
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(storage)).build()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        client.newCall(Request.Builder().url(server.url("/api/v1/auth/login")).build())
            .execute().close()
        client.newCall(Request.Builder().url(server.url("/health")).build())
            .execute().close()

        assertNull(server.takeRequest().getHeader("Authorization"))
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun http401OnAttendance_clearsOnlyTokenAndPreservesProfile() {
        val storage = FakeSessionStorage(sampleUser, "expired-jwt")
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(storage)).build()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"success":false,"code":"UNAUTHORIZED"}"""))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build())
            .execute().close()

        assertNull("Токен должен сбрасываться при 401", storage.currentToken)
        assertNotNull("Профиль сохраняется для индикации истёкшей сессии", storage.currentUser)
    }

    @Test
    fun http500OnAttendance_doesNotClearToken() {
        val storage = FakeSessionStorage(sampleUser, "valid-jwt")
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(storage)).build()
        server.enqueue(MockResponse().setResponseCode(500).setBody("Internal Server Error"))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build())
            .execute().close()

        assertEquals("valid-jwt", storage.currentToken)
    }

    @Test
    fun missingToken_sendsRequestWithoutAuthorizationHeader() {
        val storage = FakeSessionStorage(sampleUser, null)
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(storage)).build()
        server.enqueue(MockResponse().setResponseCode(401))

        client.newCall(Request.Builder().url(server.url("/api/v1/attendance/scan")).build())
            .execute().close()

        assertNull(server.takeRequest().getHeader("Authorization"))
    }
}
