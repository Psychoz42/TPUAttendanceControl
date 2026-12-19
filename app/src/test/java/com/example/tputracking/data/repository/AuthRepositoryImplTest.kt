package com.example.tputracking.data.repository

import com.example.tputracking.data.local.entity.AttendanceEntity
import com.example.tputracking.data.remote.ApiErrorMessages
import com.example.tputracking.data.remote.AuthInterceptor
import com.example.tputracking.data.remote.api.AuthApiService
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import com.example.tputracking.testutil.InMemoryAttendanceDao
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * Проверка нового браузерного SSO-входа (разделы 3 и A2 ТЗ), прав canScan,
 * устойчивости к временным сбоям (503/offline), серверного logout и изоляции по accountId.
 */
class AuthRepositoryImplTest {

    private lateinit var server: MockWebServer
    private lateinit var storage: FakeSessionStorage
    private lateinit var dao: InMemoryAttendanceDao
    private lateinit var repository: AuthRepositoryImpl
    private var fakeNow = 1_797_600_000_000L // ~Dec 2026

    private val httpsOrigin = "https://attendance.red.tpu.ru/"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        storage = FakeSessionStorage()
        dao = InMemoryAttendanceDao()
        val okHttp = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor(AuthInterceptor(storage, server.url("/").toString()))
            .build()
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AuthApiService::class.java)
        repository = AuthRepositoryImpl(
            api = api,
            sessionStorage = storage,
            attendanceDao = dao,
            configuredBaseUrl = httpsOrigin,
            nowMillis = { fakeNow }
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun exchangeSuccessJson(
        token: String = "opaque-attendance-token",
        expiresAt: String = "2027-01-01T00:00:00Z"
    ) = """{"token":"$token","expiresAt":"$expiresAt"}"""

    private fun profileJson(
        accountId: String = "acc-student-1",
        username: String = "test-login",
        fullName: String = "Тестовый Студент",
        canScan: Boolean = true,
        canTeach: Boolean = false
    ) = """
        {
          "accountId": "$accountId",
          "username": "$username",
          "fullName": "$fullName",
          "canTeach": $canTeach,
          "canScan": $canScan,
          "canModerateTeacherRequests": false
        }
    """.trimIndent()

    @Test
    fun ssoHappyPath_exchangesCodeFetchesProfileWithoutOptionalFieldsAndAuthorizes() = runTest {
        val startUrl = repository.startBrowserAuth().getOrThrow()
        assertTrue(startUrl.startsWith("https://attendance.red.tpu.ru/api/v1/auth/mobile/start?platform=android&"))
        assertEquals(SessionState.BrowserAuthInProgress, repository.sessionState.value)

        val pending = storage.currentPending!!
        server.enqueue(MockResponse().setResponseCode(200).setBody(exchangeSuccessJson()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(profileJson(canScan = true)))

        repository.handleAuthCallback(
            "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=ONE_TIME_CODE&state=${pending.state}"
        )

        val state = repository.sessionState.value as SessionState.Authorized
        assertEquals("acc-student-1", state.user.accountId)
        assertEquals("test-login", state.user.username)
        assertNull("email и group необязательны в новом профиле", state.user.email)
        assertNull(state.user.group)
        assertTrue(state.user.canScan)
        assertNull("Одноразовая попытка должна быть очищена", storage.currentPending)

        val exchangeReq = server.takeRequest()
        assertEquals("/api/v1/auth/mobile/exchange", exchangeReq.path)
        assertTrue(exchangeReq.body.readUtf8().contains(pending.codeVerifier))
        val meReq = server.takeRequest()
        assertEquals("/api/v1/auth/mobile/me", meReq.path)
        assertEquals("Bearer opaque-attendance-token", meReq.getHeader("Authorization"))
    }

    @Test
    fun ssoProfileWithCanScanFalse_opensAccessDeniedScreenInsteadOfAuthorized() = runTest {
        repository.startBrowserAuth()
        val pending = storage.currentPending!!
        server.enqueue(MockResponse().setResponseCode(200).setBody(exchangeSuccessJson()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(profileJson(canScan = false, canTeach = true)))

        repository.handleAuthCallback(
            "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=CODE&state=${pending.state}"
        )

        val state = repository.sessionState.value as SessionState.AccessDenied
        assertFalse(state.user.canScan)
        assertTrue(state.user.canTeach)
    }

    @Test
    fun foreignOrMismatchedCallback_doesNotAlterAlreadyAuthorizedSession() = runTest {
        val activeUser = User("acc-1", "student1", "Студент 1", canScan = true)
        storage.saveSession(
            activeUser,
            SessionCredential("s1", AuthMode.SSO, "tok-1", fakeNow + 60_000L)
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(profileJson("acc-1", "student1", "Студент 1", true)))
        repository.initializeSession()
        assertTrue(repository.sessionState.value is SessionState.Authorized)

        // Чужой домен и несуществующий state не должны менять открытую сессию
        repository.handleAuthCallback("https://evil.example.com/mobile/auth/android/callback?code=x&state=y")
        repository.handleAuthCallback("https://attendance.red.tpu.ru/mobile/auth/android/callback?code=x&state=wrong")

        assertTrue(repository.sessionState.value is SessionState.Authorized)
        assertEquals("tok-1", storage.currentToken)
    }

    @Test
    fun exchangeInvalidGrant400_returnsToUnauthenticatedWithLocalizedError() = runTest {
        repository.startBrowserAuth()
        val pending = storage.currentPending!!
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setBody("""{"success":false,"code":"INVALID_GRANT","message":"expired"}""")
        )

        repository.handleAuthCallback(
            "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=USED&state=${pending.state}"
        )

        val state = repository.sessionState.value as SessionState.Unauthenticated
        assertTrue(state.errorMessage!!.contains("истёк"))
        assertNull(storage.currentToken)
    }

    @Test
    fun refreshProfile503OrOffline_showsTemporaryErrorWithoutClearingHistoryOrToken() = runTest {
        val user = User("acc-1", "student1", "Студент 1", canScan = true)
        storage.saveSession(user, SessionCredential("s1", AuthMode.SSO, "tok-1", fakeNow + 60_000L))
        dao.insertIgnore(AttendanceEntity(accountId = "acc-1", subject = "Физика", dateTime = "19.12.2026, 10:00"))

        server.enqueue(MockResponse().setResponseCode(503))
        repository.initializeSession()

        assertTrue(repository.sessionState.value is SessionState.TemporaryError)
        assertEquals("Токен не должен сбрасываться при 503", "tok-1", storage.currentToken)
        assertEquals("Локальная история не должна удаляться при 503", 1, dao.items.size)
    }

    @Test
    fun refreshProfile401_clearsTokenAndPreservesHistoryForSameAccountReLogin() = runTest {
        val user = User("acc-1", "student1", "Студент 1", canScan = true)
        storage.saveSession(user, SessionCredential("s1", AuthMode.SSO, "tok-1", fakeNow + 60_000L))
        dao.insertIgnore(AttendanceEntity(accountId = "acc-1", subject = "Физика", dateTime = "19.12.2026, 10:00"))

        server.enqueue(MockResponse().setResponseCode(401))
        repository.initializeSession()

        val state = repository.sessionState.value as SessionState.Unauthenticated
        assertTrue(state.expiredNotice)
        assertNull(storage.currentToken)
        assertEquals(1, dao.items.size)
    }

    @Test
    fun ssoLogout_callsServerLogoutAndClearsSessionAndRoomHistory() = runTest {
        val user = User("acc-1", "student1", "Студент 1", canScan = true)
        storage.saveSession(user, SessionCredential("s1", AuthMode.SSO, "tok-1", fakeNow + 60_000L))
        dao.insertIgnore(AttendanceEntity(accountId = "acc-1", subject = "Физика", dateTime = "19.12.2026, 10:00"))

        server.enqueue(MockResponse().setResponseCode(204))
        repository.logout()

        assertEquals("/api/v1/auth/mobile/logout", server.takeRequest().path)
        assertNull(storage.currentToken)
        assertNull(storage.currentUser)
        assertTrue(dao.items.isEmpty())
        val state = repository.sessionState.value as SessionState.Unauthenticated
        assertNull(state.noticeMessage)
    }

    @Test
    fun ssoLogoutOffline_stillCompletesLocalLogoutWithNotice() = runTest {
        val user = User("acc-1", "student1", "Студент 1", canScan = true)
        storage.saveSession(user, SessionCredential("s1", AuthMode.SSO, "tok-1", fakeNow + 60_000L))
        dao.insertIgnore(AttendanceEntity(accountId = "acc-1", subject = "Физика", dateTime = "19.12.2026, 10:00"))
        server.shutdown()

        repository.logout()

        assertNull(storage.currentToken)
        assertNull(storage.currentUser)
        assertTrue(dao.items.isEmpty())
        val state = repository.sessionState.value as SessionState.Unauthenticated
        assertEquals(ApiErrorMessages.LOGOUT_LOCAL_ONLY, state.noticeMessage)
    }

    @Test
    fun switchingAccountViaSso_deletesPreviousAccountRoomHistory() = runTest {
        val prevUser = User("acc-old", "old", "Старый Студент", canScan = true)
        storage.saveSession(prevUser, SessionCredential("s-old", AuthMode.SSO, "tok-old", fakeNow - 10_000L))
        dao.insertIgnore(AttendanceEntity(accountId = "acc-old", subject = "Чужая пара", dateTime = "19.12.2026, 09:00"))

        repository.startBrowserAuth()
        val pending = storage.currentPending!!
        server.enqueue(MockResponse().setResponseCode(200).setBody(exchangeSuccessJson("tok-new")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(profileJson("acc-new", "new", "Новый Студент", true)))

        repository.handleAuthCallback(
            "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=CODE&state=${pending.state}"
        )

        assertTrue(repository.sessionState.value is SessionState.Authorized)
        assertTrue("История acc-old должна удаляться при входе acc-new", dao.items.isEmpty())
    }

    @Test
    fun legacyLoginCompatibility_stillWorksAndBlocksTeacherRole() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"success":true,"username":"t1","fullName":"Преподаватель","email":"t1@tpu.ru","group":"-","role":"teacher","token":"jwt"}"""
            )
        )
        val teacherRes = repository.login("t1@tpu.ru", "pass") as AuthResult.Error
        assertTrue(teacherRes.message.contains("для студентов"))
        assertNull(storage.currentToken)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"success":true,"username":"s1","fullName":"Студент","email":"s1@tpu.ru","group":"8К31","role":"student","token":"jwt"}"""
            )
        )
        assertEquals(AuthResult.Success, repository.login("s1@tpu.ru", "pass"))
        assertNotNull(storage.currentCredential)
        assertEquals(AuthMode.LEGACY, storage.currentCredential?.mode)
    }
}
