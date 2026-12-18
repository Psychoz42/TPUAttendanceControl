package com.example.tputracking.data.repository

import com.example.tputracking.data.local.entity.AttendanceEntity
import com.example.tputracking.data.remote.ApiErrorMessages
import com.example.tputracking.data.remote.api.AuthApiService
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.User
import com.example.tputracking.testutil.FakeSessionStorage
import com.example.tputracking.testutil.InMemoryAttendanceDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * Проверка сценариев авторизации, ролей, обработки сетевых/серверных ошибок,
 * истечения JWT-сессии, изоляции истории между пользователями и очистки при выходе.
 */
class AuthRepositoryImplTest {

    private lateinit var server: MockWebServer
    private lateinit var storage: FakeSessionStorage
    private lateinit var dao: InMemoryAttendanceDao
    private lateinit var repository: AuthRepositoryImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(AuthApiService::class.java)
        storage = FakeSessionStorage()
        dao = InMemoryAttendanceDao()
        repository = AuthRepositoryImpl(api, storage, dao)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun jwtWithExp(expSeconds: Long): String {
        val header = """{"alg":"HS256"}""".encodeUtf8().base64Url().trimEnd('=')
        val payload = """{"sub":"student1","exp":$expSeconds}""".encodeUtf8().base64Url().trimEnd('=')
        return "$header.$payload.sig"
    }

    private fun studentLoginJson(
        username: String = "student1",
        email: String = "student1@tpu.ru",
        role: String = "student",
        token: String = jwtWithExp(System.currentTimeMillis() / 1000 + 3600)
    ): String = """
        {
          "success": true,
          "username": "$username",
          "fullName": "Иванов Иван",
          "email": "$email",
          "group": "8К31",
          "role": "$role",
          "token": "$token"
        }
    """.trimIndent()

    @Test
    fun validStudentLogin_savesSessionAndActivatesSession() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(studentLoginJson()))

        val result = repository.login("student1@tpu.ru", "pass123")

        assertEquals(AuthResult.Success, result)
        assertEquals("student1", storage.currentUser?.username)
        assertTrue(repository.isLoggedIn())
        assertTrue(repository.sessionActive().first())
        assertNull(repository.getExpiredSessionEmail())
    }

    @Test
    fun teacherRole_isRejectedBeforeSavingSession() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(studentLoginJson(role = "teacher")))

        val result = repository.login("teacher@tpu.ru", "pass123") as AuthResult.Error

        assertTrue(result.message.contains("для студентов"))
        assertNull(storage.currentUser)
        assertNull(storage.currentToken)
    }

    @Test
    fun loginErrorWithHttp200_returnsLocalizedErrorAndDoesNotSaveSession() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"success":false,"code":"LOGIN_ERROR","message":"invalid credentials"}""")
        )

        val result = repository.login("student1@tpu.ru", "wrong") as AuthResult.Error

        assertEquals("Неправильная почта или пароль", result.message)
        assertNull(storage.currentToken)
    }

    @Test
    fun http429WithRetryAfter_showsCooldownMessage() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "45")
                .setBody("""{"success":false,"code":"TOO_MANY_REQUESTS"}""")
        )

        val result = repository.login("student1@tpu.ru", "pass") as AuthResult.Error

        assertEquals("Слишком много попыток входа. Подождите 45 с", result.message)
    }

    @Test
    fun incompleteUserDataOrBlankToken_isRejected() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"success":true,"username":"s1","email":"s1@tpu.ru","role":"student","token":""}""")
        )

        val result = repository.login("s1@tpu.ru", "pass") as AuthResult.Error

        assertEquals("Данные пользователя неполные", result.message)
        assertNull(storage.currentUser)
    }

    @Test
    fun htmlProxy502OrMalformedJson_returnsSafeServerUnavailableMessage() = runTest {
        server.enqueue(MockResponse().setResponseCode(502).setBody("<html>Bad Gateway</html>"))
        val proxy502 = repository.login("s1@tpu.ru", "pass") as AuthResult.Error
        assertEquals("Сервер временно недоступен. Попробуйте позже", proxy502.message)

        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>Not JSON</html>"))
        val malformed = repository.login("s1@tpu.ru", "pass") as AuthResult.Error
        assertEquals("Сервер временно недоступен. Попробуйте позже", malformed.message)
    }

    @Test
    fun networkFailure_returnsNoConnectionWithoutTechnicalDetails() = runTest {
        server.shutdown()

        val result = repository.login("s1@tpu.ru", "pass") as AuthResult.Error

        assertEquals(ApiErrorMessages.NO_CONNECTION, result.message)
        assertFalse(result.message.contains("localhost", ignoreCase = true))
        assertFalse(result.message.contains("Exception", ignoreCase = true))
    }

    @Test
    fun logout_clearsProfileTokenAndLocalAttendanceHistory() = runTest {
        storage.saveSession(
            User("student1", "Иванов Иван", "student1@tpu.ru", "8К31", User.ROLE_STUDENT),
            jwtWithExp(System.currentTimeMillis() / 1000 + 3600)
        )
        dao.insertAll(listOf(AttendanceEntity(1L, "Физика", "", "06.11.2026, 10:00", true)))

        repository.logout()

        assertNull(storage.currentUser)
        assertNull(storage.currentToken)
        assertTrue("Локальная история должна очищаться при выходе", dao.items.isEmpty())
        assertFalse(repository.isLoggedIn())
        assertNull(repository.getExpiredSessionEmail())
    }

    @Test
    fun expiredJwtOnIsLoggedIn_clearsOnlyTokenAndKeepsEmailAndHistory() = runTest {
        storage.saveSession(
            User("student1", "Иванов Иван", "student1@tpu.ru", "8К31", User.ROLE_STUDENT),
            jwtWithExp(System.currentTimeMillis() / 1000 - 120)
        )
        dao.insertAll(listOf(AttendanceEntity(1L, "Математика", "", "06.11.2026, 09:00", true)))

        assertFalse(repository.isLoggedIn())
        assertNull(storage.currentToken)
        assertEquals("student1@tpu.ru", repository.getExpiredSessionEmail())
        assertEquals(1, dao.items.size)
    }

    @Test
    fun switchingUserOnSameDevice_clearsPreviousUsersAttendanceHistory() = runTest {
        storage.saveSession(
            User("student1", "Иванов Иван", "student1@tpu.ru", "8К31", User.ROLE_STUDENT),
            jwtWithExp(System.currentTimeMillis() / 1000 - 10)
        )
        dao.insertAll(listOf(AttendanceEntity(1L, "Чужая пара", "", "06.11.2026, 09:00", true)))

        // Повторный вход того же студента сохраняет историю
        server.enqueue(MockResponse().setResponseCode(200).setBody(studentLoginJson(username = "student1")))
        assertEquals(AuthResult.Success, repository.login("student1@tpu.ru", "pass1"))
        assertEquals(1, dao.items.size)

        // Вход другого студента обязан очистить чужую локальную историю
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(studentLoginJson(username = "student2", email = "student2@tpu.ru"))
        )
        assertEquals(AuthResult.Success, repository.login("student2@tpu.ru", "pass2"))
        assertTrue("История предыдущего пользователя должна удаляться при смене аккаунта", dao.items.isEmpty())
    }
}
