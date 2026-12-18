package com.example.tputracking.data.remote

import com.example.tputracking.di.NetworkModule
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * Проверка сетевой безопасности OkHttp-клиента и отсутствия утечки секретов в логах:
 * - в release-сборке разрешён только ConnectionSpec.MODERN_TLS (HTTP и старые TLS отклоняются);
 * - в release-сборке HttpLoggingInterceptor не подключается;
 * - в debug-сборке в логи не попадают пароль из тела запроса, JWT из ответа и заголовок Authorization.
 */
class NetworkSecurityTest {

    private lateinit var server: MockWebServer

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
    fun releaseClient_enforcesModernTlsOnlyAndDisablesLogging() {
        val storage = FakeSessionStorage()
        val client = NetworkModule.provideOkHttp(storage, isDebug = false)

        assertEquals(listOf(ConnectionSpec.MODERN_TLS), client.connectionSpecs)
        assertTrue(
            "В release-сборке не должно быть HttpLoggingInterceptor",
            client.interceptors.none { it is HttpLoggingInterceptor }
        )

        // Попытка выполнить незашифрованный HTTP-запрос через release-клиент должна падать
        server.enqueue(MockResponse().setResponseCode(200))
        val request = Request.Builder().url(server.url("/api/v1/auth/login")).build()
        var failed = false
        try {
            client.newCall(request).execute().close()
        } catch (_: IOException) {
            failed = true
        }
        assertTrue("Release-клиент обязан блокировать cleartext HTTP", failed)
    }

    @Test
    fun debugClient_neverLogsPasswordOrJwtOrAuthorizationHeader() {
        val secretPassword = "SuperSecretPassword_987654"
        val secretJwt = "eyJhbGciOiJIUzI1NiJ9.super_secret_payload.signature"
        val logs = mutableListOf<String>()

        val storage = FakeSessionStorage(
            initialUser = User("s1", "Студент", "s1@tpu.ru", "8К31", User.ROLE_STUDENT),
            initialToken = secretJwt
        )
        val client = NetworkModule.provideOkHttp(
            sessionStorage = storage,
            isDebug = true,
            logger = { message -> logs.add(message) }
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Set-Cookie", "session=secret_cookie_value")
                .setBody("""{"success":true,"token":"$secretJwt"}""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true}"""))

        val loginReq = Request.Builder()
            .url(server.url("/api/v1/auth/login"))
            .post("""{"email":"s1@tpu.ru","password":"$secretPassword"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(loginReq).execute().close()

        val scanReq = Request.Builder()
            .url(server.url("/api/v1/attendance/scan"))
            .header("Cookie", "session=secret_cookie_value")
            .post("""{"qrCode":"cUItAEaYzhUjwCpm"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(scanReq).execute().close()

        val joined = logs.joinToString("\n")
        assertTrue("В debug-логах должны присутствовать базовые строки запросов", logs.isNotEmpty())
        assertFalse("Пароль не должен попадать в логи", joined.contains(secretPassword))
        assertFalse("JWT-токен не должен попадать в логи", joined.contains(secretJwt))
        assertFalse("Cookie не должны попадать в логи", joined.contains("secret_cookie_value"))
    }

    @Test
    fun okHttpTimeouts_matchHardenedLimits() {
        val client = NetworkModule.provideOkHttp(FakeSessionStorage(), isDebug = false)
        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(20_000, client.readTimeoutMillis)
        assertEquals(20_000, client.writeTimeoutMillis)
    }
}
