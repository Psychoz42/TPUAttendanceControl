package com.example.tputracking.data.remote

import com.example.tputracking.di.NetworkModule
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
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
 * Проверка сетевой безопасности OkHttp-клиента, URL-нормализации и отсутствия утечки секретов в логах.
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
    fun releaseClient_enforcesModernTlsNoRedirectsNoCookiesAndDisablesLogging() {
        val storage = FakeSessionStorage()
        val client = NetworkModule.provideOkHttp(storage, baseUrl = server.url("/").toString(), isDebug = false)

        assertEquals(listOf(ConnectionSpec.MODERN_TLS), client.connectionSpecs)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertEquals(CookieJar.NO_COOKIES, client.cookieJar)
        assertTrue(client.interceptors.none { it is HttpLoggingInterceptor })

        server.enqueue(MockResponse().setResponseCode(200))
        var failed = false
        try {
            client.newCall(Request.Builder().url(server.url("/api/v1/auth/mobile/exchange")).build()).execute().close()
        } catch (_: IOException) {
            failed = true
        }
        assertTrue("Release-клиент обязан блокировать cleartext HTTP", failed)
    }

    @Test
    fun debugClient_neverLogsPasswordJwtCookiesOrQuerySecrets() {
        val secretPassword = "SuperSecretPassword_987654"
        val secretToken = "opaque_attendance_session_token_999"
        val secretCode = "ONE_TIME_SECRET_CODE_777"
        val logs = mutableListOf<String>()

        val storage = FakeSessionStorage(
            initialUser = User("acc-1", "s1", "Студент", canScan = true),
            initialToken = secretToken,
            mode = AuthMode.SSO
        )
        val client = NetworkModule.provideOkHttp(
            sessionStorage = storage,
            baseUrl = server.url("/").toString(),
            isDebug = true,
            logger = { message -> logs.add(message) }
        )

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"token":"$secretToken"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"success":true}"""))

        val exchangeReq = Request.Builder()
            .url(server.url("/api/v1/auth/mobile/exchange?code=$secretCode&state=secret_state"))
            .post("""{"email":"s1@tpu.ru","password":"$secretPassword"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(exchangeReq).execute().close()

        val scanReq = Request.Builder()
            .url(server.url("/api/v1/attendance/scan"))
            .header("Cookie", "session=secret_cookie_value")
            .post("""{"qrCode":"cUItAEaYzhUjwCpm"}""".toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(scanReq).execute().close()

        val joined = logs.joinToString("\n")
        assertTrue(logs.isNotEmpty())
        assertFalse(joined.contains(secretPassword))
        assertFalse(joined.contains(secretToken))
        assertFalse(joined.contains(secretCode))
        assertFalse(joined.contains("secret_state"))
        assertFalse(joined.contains("secret_cookie_value"))
    }

    @Test
    fun normalizeBaseUrl_ensuresTrailingSlashAndNoDoubleApiPrefix() {
        assertEquals("https://attendance.red.tpu.ru/", NetworkModule.normalizeBaseUrl("https://attendance.red.tpu.ru"))
        assertEquals("https://attendance.red.tpu.ru/", NetworkModule.normalizeBaseUrl("https://attendance.red.tpu.ru/"))
        assertEquals("https://attendance.red.tpu.ru/", NetworkModule.normalizeBaseUrl("https://attendance.red.tpu.ru/api/v1"))
        assertEquals("https://attendance.red.tpu.ru/", NetworkModule.normalizeBaseUrl("https://attendance.red.tpu.ru/api/v1/"))
    }

    @Test
    fun okHttpTimeouts_matchHardenedLimits() {
        val client = NetworkModule.provideOkHttp(FakeSessionStorage(), baseUrl = server.url("/").toString(), isDebug = false)
        assertEquals(15_000, client.connectTimeoutMillis)
        assertEquals(20_000, client.readTimeoutMillis)
        assertEquals(20_000, client.writeTimeoutMillis)
    }
}
