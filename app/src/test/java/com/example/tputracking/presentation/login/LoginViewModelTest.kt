package com.example.tputracking.presentation.login

import com.example.tputracking.data.remote.dto.LoginRequest
import com.example.tputracking.data.remote.dto.MobileExchangeRequest
import com.example.tputracking.data.remote.dto.MobileExchangeResponse
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.model.User
import com.example.tputracking.domain.repository.AuthRepository
import com.example.tputracking.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeAuthRepository(
        private val expiredEmail: String? = null,
        private val loginResult: AuthResult = AuthResult.Success,
        private val browserStartResult: Result<String> =
            Result.success("https://attendance.red.tpu.ru/api/v1/auth/mobile/start?platform=android&state=s")
    ) : AuthRepository {
        override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.Unauthenticated())
        var loginCalls = 0
        var lastEmail: String? = null
        var lastPassword: String? = null

        override suspend fun startBrowserAuth(): Result<String> = browserStartResult
        override suspend fun handleAuthCallback(rawCallbackUri: String) = Unit
        override suspend fun cancelPendingBrowserAuth() = Unit
        override suspend fun initializeSession() = Unit
        override suspend fun refreshProfile() = Unit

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
    fun startTpuBrowserLogin_emitsHttpsStartUrl() = runTest {
        val repo = FakeAuthRepository()
        val vm = LoginViewModel(repo)
        var emitted: String? = null
        val job = launch { emitted = vm.browserAuthUrl.first() }

        vm.startTpuBrowserLogin()
        advanceUntilIdle()
        job.cancel()

        assertTrue(emitted!!.startsWith("https://attendance.red.tpu.ru/api/v1/auth/mobile/start"))
    }

    @Test
    fun nonTpuEmailOrEmptyPassword_blocksLegacyLoginRequest() = runTest {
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
    fun successfulLegacyLogin_clearsPasswordFromUiState() = runTest {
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
        assertEquals("", vm.uiState.value.password)
    }

    @Test
    fun toString_neverExposesSecretsAcrossAuthModels() {
        val secretPass = "FakePass_42"
        val secretCode = "FakeCode_99"
        val secretVerifier = "FakeVerifier_88"
        val secretToken = "FakeToken_77"

        val uiState = LoginUiState(email = "student@tpu.ru", password = secretPass)
        val loginReq = LoginRequest(email = "student@tpu.ru", password = secretPass)
        val exchangeReq = MobileExchangeRequest("android", secretCode, "FakeState_66", secretVerifier)
        val exchangeResp = MobileExchangeResponse(token = secretToken, expiresAt = "2027-01-01T00:00:00Z")
        val cred = SessionCredential("s1", AuthMode.SSO, secretToken, 123L)

        assertFalse(uiState.toString().contains(secretPass))
        assertFalse(loginReq.toString().contains(secretPass))
        assertFalse(exchangeReq.toString().contains(secretCode))
        assertFalse(exchangeReq.toString().contains(secretVerifier))
        assertFalse(exchangeResp.toString().contains(secretToken))
        assertFalse(cred.toString().contains(secretToken))
    }
}
