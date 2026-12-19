package com.example.tputracking.domain.model

enum class AuthMode {
    SSO,
    LEGACY
}

data class SessionCredential(
    val sessionId: String,
    val mode: AuthMode,
    val token: String,
    val expiresAtMillis: Long?
) {
    override fun toString(): String =
        "SessionCredential(sessionId=$sessionId, mode=$mode, token=***, expiresAtMillis=$expiresAtMillis)"
}

/**
 * Явные состояния сессии и прав доступа (раздел 3.3 ТЗ).
 */
sealed interface SessionState {
    data object Loading : SessionState

    data class Unauthenticated(
        val expiredNotice: Boolean = false,
        val noticeMessage: String? = null,
        val errorMessage: String? = null
    ) : SessionState

    data object BrowserAuthInProgress : SessionState

    data object ExchangingCode : SessionState

    data object CheckingProfile : SessionState

    data class Authorized(
        val user: User,
        val mode: AuthMode
    ) : SessionState

    data class AccessDenied(
        val user: User,
        val mode: AuthMode
    ) : SessionState

    data class TemporaryError(
        val message: String,
        val user: User? = null
    ) : SessionState

    data object LoggingOut : SessionState
}
