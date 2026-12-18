package com.example.tputracking.presentation.login

import com.example.tputracking.data.remote.dto.LoginRequest
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.User
import com.example.tputracking.domain.repository.AuthRepository
import com.example.tputracking.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Проверка безопасности экрана входа:
 * - валидация домена @tpu.ru и непустого пароля;
 * - очистка пароля из состояния после успешного входа;
 * - маскировка пароля в toString() моделей состояния и сетевого запроса;
 * - подстановка email при истёкшей сессии.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeAuthRepository(
        private val expiredEmail: String? = null,
        private val loginResult: AuthResult = AuthResult.Success
    ) : AuthRepository {
        var loginCalls = 0
        var lastEmail: String? = null
        var lastPassword: String? = null

        override suspend fun login(email: String, password: String): AuthResult {
            loginCalls++
            lastEmail = email
            lastPassword = password
            return loginResult
        }

        override suspend fun logout() = Unit
        override suspend fun isLoggedIn(): Boolean = false
        override fun sessionActive(): Flow<Boolean> = MutableStateFlow(false)
        override suspend fun getExpiredSessionEmail(): String? = expiredEmail
        override fun getUser(): Flow<User?> = MutableStateFlow(null)
    }

    @Test
    fun nonTpuEmailOrEmptyPassword_blocksLoginRequest() = runTest {
        val repo = FakeAuthRepository()
        val vm = LoginViewModel(repo)
        advanceUntilIdle()

        vm.onEmailChanged("user@gmail.com")
        vm.onPasswordChanged("")
        vm.login()
        advanceUntilIdle()

        assertEquals(0, repo.loginCalls)
        assertEquals("Используйте TPU email", vm.uiState.value.emailError)
        assertEquals("Введите пароль", vm.uiState.value.passwordError)
    }

    @Test
    fun successfulLogin_clearsPasswordFromUiStateAndPreservesPasswordSpaces() = runTest {
        val repo = FakeAuthRepository(loginResult = AuthResult.Success)
        val vm = LoginViewModel(repo)
        advanceUntilIdle()

        vm.onEmailChanged("  student@tpu.ru  ")
        vm.onPasswordChanged(" pass with spaces ")
        vm.login()
        advanceUntilIdle()

        assertEquals("student@tpu.ru", repo.lastEmail)
        assertEquals(" pass with spaces ", repo.lastPassword)
        assertTrue(vm.uiState.value.isAuthorized)
        assertEquals("Пароль обязан очищаться из памяти после входа", "", vm.uiState.value.password)
    }

    @Test
    fun expiredSession_prefillsEmailAndShowsNeutralInfoMessage() = runTest {
        val repo = FakeAuthRepository(expiredEmail = "ivanov@tpu.ru")
        val vm = LoginViewModel(repo)
        advanceUntilIdle()

        assertEquals("ivanov@tpu.ru", vm.uiState.value.email)
        assertEquals("Сессия истекла, войдите снова", vm.uiState.value.infoMessage)
    }

    @Test
    fun toString_neverExposesRawPassword() {
        val secret = "MyVerySecretTpuPassword_42"
        val uiState = LoginUiState(email = "student@tpu.ru", password = secret)
        val request = LoginRequest(email = "student@tpu.ru", password = secret)

        assertFalse(uiState.toString().contains(secret))
        assertFalse(request.toString().contains(secret))
        assertTrue(uiState.toString().contains("password=***"))
        assertTrue(request.toString().contains("password=***"))
    }
}
