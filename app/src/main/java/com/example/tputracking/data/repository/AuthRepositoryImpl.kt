package com.example.tputracking.data.repository

import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.data.local.dao.AttendanceDao
import com.example.tputracking.data.local.security.JwtExpiry
import com.example.tputracking.data.local.security.Rfc3339Parser
import com.example.tputracking.data.remote.ApiErrorMessages
import com.example.tputracking.data.remote.api.AuthApiService
import com.example.tputracking.data.remote.auth.AuthCallbackValidator
import com.example.tputracking.data.remote.auth.CallbackRejectReason
import com.example.tputracking.data.remote.auth.CallbackValidationResult
import com.example.tputracking.data.remote.auth.MobileAuthPkce
import com.example.tputracking.data.remote.dto.LoginRequest
import com.example.tputracking.data.remote.dto.LoginResponse
import com.example.tputracking.data.remote.dto.MobileExchangeRequest
import com.example.tputracking.data.remote.dto.MobileProfileResponse
import com.example.tputracking.data.remote.errorCode
import com.example.tputracking.data.remote.retryAfterSeconds
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.model.User
import com.example.tputracking.domain.repository.AuthRepository
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class AuthRepositoryImpl(
    private val api: AuthApiService,
    private val sessionStorage: SessionStorage,
    private val attendanceDao: AttendanceDao,
    private val configuredBaseUrl: String = "https://attendance.red.tpu.ru/",
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) : AuthRepository {

    companion object {
        private const val INCOMPLETE_USER_DATA = "Данные пользователя неполные"
        private const val TEACHER_NOT_ALLOWED =
            "Приложение предназначено для студентов. Преподавателям нужно использовать сайт."
    }

    private val _sessionState = MutableStateFlow<SessionState>(SessionState.Loading)
    override val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()

    private val logoutInProgress = AtomicBoolean(false)

    /** Вызывается из AuthInterceptor при сбросе актуальной сессии по HTTP 401. */
    fun notifySessionInvalidated() {
        val current = _sessionState.value
        if (current !is SessionState.LoggingOut) {
            _sessionState.value = SessionState.Unauthenticated(
                expiredNotice = true,
                noticeMessage = ApiErrorMessages.AUTH_EXPIRED
            )
        }
    }

    override suspend fun startBrowserAuth(): Result<String> {
        return try {
            val attempt = MobileAuthPkce.createPendingAttempt(nowMillis())
            val challenge = MobileAuthPkce.computeCodeChallenge(attempt.codeVerifier)
            val startUrl = MobileAuthPkce.buildStartUrl(
                baseUrl = configuredBaseUrl,
                state = attempt.state,
                codeChallenge = challenge
            )
            sessionStorage.savePendingAuth(attempt)
            _sessionState.value = SessionState.BrowserAuthInProgress
            Result.success(startUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _sessionState.value = SessionState.Unauthenticated(
                errorMessage = "Не удалось подготовить вход через ТПУ"
            )
            Result.failure(e)
        }
    }

    override suspend fun cancelPendingBrowserAuth() {
        if (_sessionState.value is SessionState.BrowserAuthInProgress) {
            sessionStorage.clearPendingAuth()
            _sessionState.value = SessionState.Unauthenticated(
                noticeMessage = ApiErrorMessages.AUTH_CANCELLED
            )
        }
    }

    override suspend fun handleAuthCallback(rawCallbackUri: String) {
        val pending = sessionStorage.pendingAuth.first()
        val validation = AuthCallbackValidator.validate(
            rawCallbackUri = rawCallbackUri,
            configuredBaseUrl = configuredBaseUrl,
            pendingAttempt = pending,
            nowMillis = nowMillis()
        )

        when (validation) {
            is CallbackValidationResult.Rejected -> {
                // Чужие, повторные или некорректные ссылки НЕ изменяют уже открытую сессию.
                if (validation.reason == CallbackRejectReason.ATTEMPT_EXPIRED && pending != null) {
                    sessionStorage.clearPendingAuth()
                    if (_sessionState.value is SessionState.BrowserAuthInProgress ||
                        _sessionState.value is SessionState.Loading
                    ) {
                        _sessionState.value = SessionState.Unauthenticated(
                            errorMessage = "Время ожидания входа истекло. Попробуйте войти снова"
                        )
                    }
                }
                return
            }

            is CallbackValidationResult.ProviderError -> {
                sessionStorage.clearPendingAuth()
                val msg = if (validation.error == "access_denied") {
                    ApiErrorMessages.AUTH_PROVIDER_DENIED
                } else {
                    "Не удалось выполнить вход через ТПУ. Попробуйте снова"
                }
                _sessionState.value = SessionState.Unauthenticated(errorMessage = msg)
                return
            }

            is CallbackValidationResult.ValidCode -> {
                val activeAttempt = pending ?: return
                // Сразу очищаем попытку, чтобы повторный Intent не мог обменять код дважды
                sessionStorage.clearPendingAuth()
                exchangeCodeAndFetchProfile(
                    code = validation.code,
                    state = validation.state,
                    codeVerifier = activeAttempt.codeVerifier
                )
            }
        }
    }

    private suspend fun exchangeCodeAndFetchProfile(
        code: String,
        state: String,
        codeVerifier: String
    ) {
        _sessionState.value = SessionState.ExchangingCode

        val previousUser = sessionStorage.user.first()

        val credential = try {
            val response = api.exchangeMobileCode(
                MobileExchangeRequest(
                    platform = MobileAuthPkce.PLATFORM_ANDROID,
                    code = code,
                    state = state,
                    codeVerifier = codeVerifier
                )
            )
            if (!response.isSuccessful) {
                _sessionState.value = SessionState.Unauthenticated(
                    errorMessage = ApiErrorMessages.exchange(
                        response.errorCode(),
                        response.retryAfterSeconds()
                    )
                )
                return
            }

            val body = response.body()
            val token = body?.token?.takeIf { it.isNotBlank() }
            val expiresAtMillis = Rfc3339Parser.parseToEpochMillis(body?.expiresAt)

            if (body == null || body.success == false || body.code != null ||
                token == null || expiresAtMillis == null || expiresAtMillis <= nowMillis()
            ) {
                _sessionState.value = SessionState.Unauthenticated(
                    errorMessage = ApiErrorMessages.exchange(
                        body?.code,
                        response.retryAfterSeconds()
                    )
                )
                return
            }

            SessionCredential(
                sessionId = UUID.randomUUID().toString(),
                mode = AuthMode.SSO,
                token = token,
                expiresAtMillis = expiresAtMillis
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: MalformedJsonException) {
            _sessionState.value = SessionState.Unauthenticated(
                errorMessage = ApiErrorMessages.exchange(null, 0)
            )
            return
        } catch (_: JsonParseException) {
            _sessionState.value = SessionState.Unauthenticated(
                errorMessage = ApiErrorMessages.exchange(null, 0)
            )
            return
        } catch (_: IOException) {
            _sessionState.value = SessionState.Unauthenticated(
                errorMessage = ApiErrorMessages.NO_CONNECTION
            )
            return
        } catch (_: Exception) {
            _sessionState.value = SessionState.Unauthenticated(
                errorMessage = ApiErrorMessages.exchange(null, 0)
            )
            return
        }

        // Сохраняем новый токен, сохраняя предыдущий профиль до сверки accountId на /mobile/me
        val placeholderUser = previousUser ?: User(
            accountId = "",
            username = "",
            fullName = "",
            canScan = false
        )
        sessionStorage.saveSession(placeholderUser, credential)

        fetchAndApplySsoProfile(
            expectedSessionId = credential.sessionId,
            previousAccountId = previousUser?.accountId
        )
    }

    override suspend fun initializeSession() {
        val credential = sessionStorage.credential.first()
        val storedUser = sessionStorage.user.first()

        if (credential == null) {
            val expired = storedUser != null && storedUser.username.isNotBlank()
            _sessionState.value = SessionState.Unauthenticated(
                expiredNotice = expired,
                noticeMessage = if (expired) ApiErrorMessages.AUTH_EXPIRED else null
            )
            return
        }

        if (isCredentialExpired(credential)) {
            sessionStorage.clearTokenIfSessionMatches(credential.sessionId)
            _sessionState.value = SessionState.Unauthenticated(
                expiredNotice = true,
                noticeMessage = ApiErrorMessages.AUTH_EXPIRED
            )
            return
        }

        when (credential.mode) {
            AuthMode.LEGACY -> {
                if (storedUser == null || storedUser.username.isBlank()) {
                    sessionStorage.clearTokenIfSessionMatches(credential.sessionId)
                    _sessionState.value = SessionState.Unauthenticated()
                } else {
                    _sessionState.value = SessionState.Authorized(storedUser, AuthMode.LEGACY)
                }
            }

            AuthMode.SSO -> {
                fetchAndApplySsoProfile(
                    expectedSessionId = credential.sessionId,
                    previousAccountId = storedUser?.accountId
                )
            }
        }
    }

    override suspend fun refreshProfile() {
        val currentState = _sessionState.value
        if (currentState is SessionState.LoggingOut ||
            currentState is SessionState.BrowserAuthInProgress ||
            currentState is SessionState.ExchangingCode
        ) {
            return
        }

        val credential = sessionStorage.credential.first() ?: return
        if (isCredentialExpired(credential)) {
            sessionStorage.clearTokenIfSessionMatches(credential.sessionId)
            _sessionState.value = SessionState.Unauthenticated(
                expiredNotice = true,
                noticeMessage = ApiErrorMessages.AUTH_EXPIRED
            )
            return
        }

        if (credential.mode != AuthMode.SSO) return

        val storedUser = sessionStorage.user.first()
        fetchAndApplySsoProfile(
            expectedSessionId = credential.sessionId,
            previousAccountId = storedUser?.accountId
        )
    }

    private suspend fun fetchAndApplySsoProfile(
        expectedSessionId: String,
        previousAccountId: String?
    ) {
        _sessionState.value = SessionState.CheckingProfile

        try {
            val response = api.getMobileProfile()

            if (response.code() == 401) {
                val clearedNow = sessionStorage.clearTokenIfSessionMatches(expectedSessionId)
                val noActiveSession = sessionStorage.credential.first() == null
                // Если 401 сбросил именно эту сессию (напрямую или через AuthInterceptor)
                // и не успел войти новый аккаунт — переводим в Unauthenticated.
                if (clearedNow || noActiveSession) {
                    _sessionState.value = SessionState.Unauthenticated(
                        expiredNotice = true,
                        noticeMessage = ApiErrorMessages.AUTH_EXPIRED
                    )
                }
                return
            }

            // Если за время сетевого запроса пользователь вышел или сменил аккаунт — игнорируем устаревший ответ
            val currentCred = sessionStorage.credential.first()
            if (currentCred == null || currentCred.sessionId != expectedSessionId) {
                return
            }

            if (!response.isSuccessful) {
                val cachedUser = sessionStorage.user.first()?.takeIf { it.accountId.isNotBlank() }
                _sessionState.value = SessionState.TemporaryError(
                    message = ApiErrorMessages.PROFILE_TEMPORARY_ERROR,
                    user = cachedUser
                )
                return
            }

            val profile = response.body()?.toDomainUserOrNull()
            if (profile == null) {
                val cachedUser = sessionStorage.user.first()?.takeIf { it.accountId.isNotBlank() }
                _sessionState.value = SessionState.TemporaryError(
                    message = INCOMPLETE_USER_DATA,
                    user = cachedUser
                )
                return
            }

            // Изоляция локального журнала: если вошёл другой подтверждённый accountId,
            // записи прежнего аккаунта не показываются и удаляются.
            if (!previousAccountId.isNullOrBlank() && previousAccountId != profile.accountId) {
                attendanceDao.deleteForAccount(previousAccountId)
            }

            // Повторно проверяем, что сессия не сменилась до сохранения
            if (sessionStorage.credential.first()?.sessionId != expectedSessionId) {
                return
            }

            sessionStorage.updateUser(profile)
            _sessionState.value = if (profile.canScan) {
                SessionState.Authorized(profile, AuthMode.SSO)
            } else {
                SessionState.AccessDenied(profile, AuthMode.SSO)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            if (sessionStorage.credential.first()?.sessionId != expectedSessionId) return
            val cachedUser = sessionStorage.user.first()?.takeIf { it.accountId.isNotBlank() }
            _sessionState.value = SessionState.TemporaryError(
                message = ApiErrorMessages.NO_CONNECTION,
                user = cachedUser
            )
        } catch (_: JsonParseException) {
            if (sessionStorage.credential.first()?.sessionId != expectedSessionId) return
            val cachedUser = sessionStorage.user.first()?.takeIf { it.accountId.isNotBlank() }
            _sessionState.value = SessionState.TemporaryError(
                message = ApiErrorMessages.PROFILE_TEMPORARY_ERROR,
                user = cachedUser
            )
        } catch (_: Exception) {
            if (sessionStorage.credential.first()?.sessionId != expectedSessionId) return
            val cachedUser = sessionStorage.user.first()?.takeIf { it.accountId.isNotBlank() }
            _sessionState.value = SessionState.TemporaryError(
                message = ApiErrorMessages.PROFILE_TEMPORARY_ERROR,
                user = cachedUser
            )
        }
    }

    /** Временный legacy-вход для изолированного тестового режима совместимости. */
    override suspend fun login(
        email: String,
        password: String
    ): AuthResult {
        try {
            val response = api.login(LoginRequest(email = email, password = password))

            if (!response.isSuccessful) {
                return AuthResult.Error(
                    ApiErrorMessages.login(response.errorCode(), response.retryAfterSeconds())
                )
            }

            val body = response.body()
            if (body == null || body.success == false || body.code != null) {
                return AuthResult.Error(
                    ApiErrorMessages.login(body?.code, response.retryAfterSeconds())
                )
            }

            val user = body.toLegacyUserOrNull()
            val token = body.token
            if (user == null || token.isNullOrBlank()) {
                return AuthResult.Error(INCOMPLETE_USER_DATA)
            }

            when (user.role) {
                User.ROLE_STUDENT -> Unit
                User.ROLE_TEACHER -> return AuthResult.Error(TEACHER_NOT_ALLOWED)
                else -> return AuthResult.Error(INCOMPLETE_USER_DATA)
            }

            val previousUser = sessionStorage.user.first()
            if (previousUser != null && previousUser.accountId != user.accountId) {
                if (previousUser.accountId.isNotBlank()) {
                    attendanceDao.deleteForAccount(previousUser.accountId)
                } else {
                    attendanceDao.clearAll()
                }
            }

            val credential = SessionCredential(
                sessionId = UUID.randomUUID().toString(),
                mode = AuthMode.LEGACY,
                token = token,
                expiresAtMillis = null
            )
            sessionStorage.saveSession(user, credential)
            _sessionState.value = SessionState.Authorized(user, AuthMode.LEGACY)
            return AuthResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (_: MalformedJsonException) {
            return AuthResult.Error(ApiErrorMessages.login(null, 0))
        } catch (_: JsonParseException) {
            return AuthResult.Error(ApiErrorMessages.login(null, 0))
        } catch (_: IOException) {
            return AuthResult.Error(ApiErrorMessages.NO_CONNECTION)
        } catch (_: Exception) {
            return AuthResult.Error("Неизвестная ошибка")
        }
    }

    override suspend fun logout() {
        if (!logoutInProgress.compareAndSet(false, true)) return
        try {
            _sessionState.value = SessionState.LoggingOut
            val credential = sessionStorage.credential.first()
            var serverLogoutUnavailable = false

            if (credential?.mode == AuthMode.SSO) {
                try {
                    val response = api.logoutMobile()
                    // 204/2xx и 401 (сессия уже недействительна) считаются завершённым выходом
                    if (!response.isSuccessful && response.code() != 401) {
                        serverLogoutUnavailable = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    serverLogoutUnavailable = true
                }
            }

            sessionStorage.clear()
            attendanceDao.clearAll()

            _sessionState.value = SessionState.Unauthenticated(
                noticeMessage = if (serverLogoutUnavailable) ApiErrorMessages.LOGOUT_LOCAL_ONLY else null
            )
        } finally {
            logoutInProgress.set(false)
        }
    }

    override suspend fun isLoggedIn(): Boolean {
        val user = sessionStorage.user.first() ?: return false
        val credential = sessionStorage.credential.first() ?: return false
        if (isCredentialExpired(credential)) {
            sessionStorage.clearTokenIfSessionMatches(credential.sessionId)
            return false
        }
        return user.username.isNotBlank()
    }

    override fun sessionActive(): Flow<Boolean> =
        sessionStorage.credential
            .map { it != null }
            .distinctUntilChanged()

    override suspend fun getExpiredSessionEmail(): String? {
        val user = sessionStorage.user.first() ?: return null
        if (sessionStorage.credential.first() != null) return null
        return user.email?.takeIf { it.isNotBlank() }
    }

    override fun getUser(): Flow<User?> = sessionStorage.user

    private fun isCredentialExpired(credential: SessionCredential): Boolean =
        when (credential.mode) {
            AuthMode.SSO -> credential.expiresAtMillis == null || credential.expiresAtMillis <= nowMillis()
            AuthMode.LEGACY -> JwtExpiry.isExpired(credential.token, nowMillis())
        }

    private fun MobileProfileResponse.toDomainUserOrNull(): User? {
        val id = accountId?.takeIf { it.isNotBlank() } ?: return null
        val login = username?.takeIf { it.isNotBlank() } ?: return null
        val name = fullName?.takeIf { it.isNotBlank() } ?: return null
        val scanAllowed = canScan ?: return null
        return User(
            accountId = id,
            username = login,
            fullName = name,
            canScan = scanAllowed,
            canTeach = canTeach ?: false,
            canModerateTeacherRequests = canModerateTeacherRequests ?: false,
            email = email?.takeIf { it.isNotBlank() },
            group = group?.takeIf { it.isNotBlank() }
        )
    }

    private fun LoginResponse.toLegacyUserOrNull(): User? {
        val fields = listOf(username, fullName, email, group, role)
        if (fields.any { it.isNullOrBlank() }) return null
        return User(
            accountId = "legacy:${username!!}",
            username = username!!,
            fullName = fullName!!,
            canScan = role == User.ROLE_STUDENT,
            canTeach = role == User.ROLE_TEACHER,
            email = email,
            group = group,
            role = role!!
        )
    }
}
