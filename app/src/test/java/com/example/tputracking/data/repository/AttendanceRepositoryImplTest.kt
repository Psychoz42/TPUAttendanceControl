package com.example.tputracking.data.repository

import com.example.tputracking.data.remote.ApiErrorMessages
import com.example.tputracking.data.remote.api.AttendanceApiService
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.ScanErrorReason
import com.example.tputracking.domain.model.ScanException
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import com.example.tputracking.testutil.InMemoryAttendanceDao
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/** Разбор ответов /attendance/scan, изоляция по accountId, 403/429/UNCONFIRMED и сбой локального журнала. */
class AttendanceRepositoryImplTest {

    private lateinit var server: MockWebServer
    private lateinit var dao: InMemoryAttendanceDao
    private lateinit var storage: FakeSessionStorage
    private lateinit var repository: AttendanceRepositoryImpl

    private val validCode = "cUItAEaYzhUjwCpm"
    private val activeUser = User("acc-1", "student1", "Иванов Иван", canScan = true)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AttendanceApiService::class.java)
        dao = InMemoryAttendanceDao()
        storage = FakeSessionStorage(activeUser, "tok-1", mode = AuthMode.SSO, sessionId = "s1")
        repository = AttendanceRepositoryImpl(api, dao, storage, currentDate = { "19.12.2026" })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun enqueueJson(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body)
        )
    }

    private fun failureOf(result: Result<*>): ScanException =
        result.exceptionOrNull() as ScanException

    @Test
    fun success_savesLessonBoundToAccountIdAndSendsOnlyQrCode() = runTest {
        enqueueJson("""{"success": true, "subject": "Математика", "time": "09:05"}""")

        val result = repository.scanQrCode(validCode)

        assertTrue(result.isSuccess)
        val data = result.getOrThrow()
        assertEquals("Математика", data.subject)
        assertTrue(data.savedLocally)
        assertEquals(1, dao.items.size)
        assertEquals("acc-1", dao.items[0].accountId)
        assertEquals("19.12.2026, 09:05", dao.items[0].dateTime)

        val request = server.takeRequest()
        assertEquals("/api/v1/attendance/scan", request.path)
        assertEquals("""{"qrCode":"$validCode"}""", request.body.readUtf8())
    }

    @Test
    fun repeatedScan_doesNotDuplicateHistory() = runTest {
        enqueueJson("""{"success": true, "subject": "Математика", "time": "09:05"}""")
        enqueueJson("""{"success": true, "subject": "Математика", "time": "09:05"}""")

        repository.scanQrCode(validCode)
        val second = repository.scanQrCode(validCode)

        assertTrue(second.isSuccess)
        assertEquals(1, dao.items.size)
    }

    @Test
    fun localDbInsertFailure_stillReturnsServerConfirmedWithSavedLocallyFalse() = runTest {
        dao.failOnInsert = true
        enqueueJson("""{"success": true, "subject": "Физика", "time": "10:25"}""")

        val result = repository.scanQrCode(validCode)

        assertTrue("Серверное подтверждение не должно объявляться неудачей", result.isSuccess)
        assertFalse(result.getOrThrow().savedLocally)
        assertTrue(dao.items.isEmpty())
    }

    @Test
    fun invalidTimeOrBlankSubjectWithSuccessTrue_isTreatedAsUnconfirmed() = runTest {
        enqueueJson("""{"success": true, "subject": "Математика", "time": "25:99"}""")
        val badTime = failureOf(repository.scanQrCode(validCode))
        assertEquals(ScanErrorReason.UNCONFIRMED, badTime.reason)
        assertEquals(ApiErrorMessages.SCAN_UNCONFIRMED, badTime.message)

        enqueueJson("""{"success": true, "subject": "   ", "time": "09:05"}""")
        val blankSubject = failureOf(repository.scanQrCode(validCode))
        assertEquals(ScanErrorReason.UNCONFIRMED, blankSubject.reason)
        assertTrue(dao.items.isEmpty())
    }

    @Test
    fun invalidQrWithHttp200_isTypedErrorAndNotSaved() = runTest {
        enqueueJson("""{"success": false, "code": "INVALID_QR", "message": "QR code is invalid or expired"}""")

        val error = failureOf(repository.scanQrCode(validCode))

        assertEquals(ScanErrorReason.INVALID_QR, error.reason)
        assertTrue(error.message!!.startsWith("QR-код устарел"))
        assertTrue(dao.items.isEmpty())
    }

    @Test
    fun http403_returnsDedicatedForbiddenReasonWithoutCallingUserTeacher() = runTest {
        enqueueJson("""{"success": false, "code": "FORBIDDEN"}""", code = 403)

        val error = failureOf(repository.scanQrCode(validCode))

        assertEquals(ScanErrorReason.FORBIDDEN, error.reason)
        assertFalse(error.message!!.contains("преподавател", ignoreCase = true))
        assertTrue(dao.items.isEmpty())
    }

    @Test
    fun http429_returnsDedicatedRateLimitedReasonWithRetryAfter() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "45")
                .setBody("""{"success": false, "code": "TOO_MANY_REQUESTS"}""")
        )
        val withHeader = failureOf(repository.scanQrCode(validCode))
        assertEquals(ScanErrorReason.RATE_LIMITED, withHeader.reason)
        assertEquals(45, withHeader.retryAfterSeconds)

        server.enqueue(MockResponse().setResponseCode(429))
        val withoutHeader = failureOf(repository.scanQrCode(validCode))
        assertEquals(ScanErrorReason.RATE_LIMITED, withoutHeader.reason)
        assertEquals(60, withoutHeader.retryAfterSeconds)
    }

    @Test
    fun dbErrorHtml502AndNetworkLoss_returnUnconfirmedWithoutWritingHistory() = runTest {
        enqueueJson("""{"success": false, "code": "DB_ERROR"}""")
        assertEquals(ScanErrorReason.UNCONFIRMED, failureOf(repository.scanQrCode(validCode)).reason)

        server.enqueue(MockResponse().setResponseCode(502).setBody("<html>Bad Gateway</html>"))
        assertEquals(ScanErrorReason.UNCONFIRMED, failureOf(repository.scanQrCode(validCode)).reason)

        server.shutdown()
        val offline = failureOf(repository.scanQrCode(validCode))
        assertEquals(ScanErrorReason.UNCONFIRMED, offline.reason)
        assertEquals(ApiErrorMessages.SCAN_UNCONFIRMED, offline.message)
        assertTrue(dao.items.isEmpty())
    }

    @Test
    fun invalidQrFormat_doesNotCallServer() = runTest {
        for (content in listOf("https://example.com/abc", "short", "cUItAEaYzhUjwCp!", "")) {
            val error = failureOf(repository.scanQrCode(content))
            assertEquals(content, ScanErrorReason.INVALID_FORMAT, error.reason)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun accountChangedDuringInFlightScan_doesNotWriteToNewUsersJournal() = runTest {
        val switchingApi = object : AttendanceApiService {
            override suspend fun scanQrCode(request: com.example.tputracking.data.remote.dto.ScanQrRequest) =
                retrofit2.Response.success(
                    com.example.tputracking.data.remote.dto.ScanQrResponse(
                        success = true,
                        subject = "Математика",
                        time = "09:05"
                    )
                ).also {
                    // Эмулируем смену пользователя, пока сетевой запрос выполнялся
                    storage.saveSession(
                        User("acc-2", "other", "Другой Студент", canScan = true),
                        SessionCredential("s2", AuthMode.SSO, "tok-2", Long.MAX_VALUE)
                    )
                }
        }
        val repo = AttendanceRepositoryImpl(switchingApi, dao, storage, currentDate = { "19.12.2026" })

        val result = repo.scanQrCode(validCode)

        assertTrue(result.isFailure)
        assertEquals(ScanErrorReason.UNAUTHORIZED, failureOf(result).reason)
        assertTrue("Отметка старой сессии не должна писаться после смены аккаунта", dao.items.isEmpty())
    }
}
