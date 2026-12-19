package com.example.tputracking.data.remote.auth

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

enum class CallbackRejectReason {
    MALFORMED_URI,
    INVALID_SCHEME,
    USER_INFO_NOT_ALLOWED,
    FRAGMENT_NOT_ALLOWED,
    HOST_MISMATCH,
    PORT_MISMATCH,
    PATH_MISMATCH,
    DUPLICATE_OR_INVALID_PARAMS,
    NO_PENDING_ATTEMPT,
    ATTEMPT_EXPIRED,
    STATE_MISMATCH,
    CONFLICTING_OR_MISSING_CODE_ERROR
}

sealed interface CallbackValidationResult {
    data class ValidCode(val code: String, val state: String) : CallbackValidationResult {
        override fun toString(): String = "ValidCode(code=***, state=***)"
    }

    data class ProviderError(val error: String, val state: String) : CallbackValidationResult {
        override fun toString(): String = "ProviderError(error=$error, state=***)"
    }

    data class Rejected(val reason: CallbackRejectReason) : CallbackValidationResult
}

/**
 * Строгая валидация App Link callback от сервера Attendance (раздел 3.1 ТЗ):
 * - только HTTPS;
 * - точное совпадение хоста, порта конфигурации и пути `/mobile/auth/android/callback`;
 * - запрет userinfo, fragment и дублирующихся/противоречащих query-параметров;
 * - наличие незавершённой непросроченной попытки входа и совпадение state;
 * - наличие ровно одного из параметров `code` или `error`.
 */
object AuthCallbackValidator {

    fun validate(
        rawCallbackUri: String,
        configuredBaseUrl: String,
        pendingAttempt: PendingAuthAttempt?,
        nowMillis: Long = System.currentTimeMillis()
    ): CallbackValidationResult {
        val callbackUri = try {
            URI(rawCallbackUri)
        } catch (_: Exception) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.MALFORMED_URI)
        }

        val originUri = try {
            URI(configuredBaseUrl)
        } catch (_: Exception) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.MALFORMED_URI)
        }

        if (!callbackUri.scheme.equals("https", ignoreCase = false)) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.INVALID_SCHEME)
        }

        if (callbackUri.rawUserInfo != null) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.USER_INFO_NOT_ALLOWED)
        }

        if (callbackUri.rawFragment != null) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.FRAGMENT_NOT_ALLOWED)
        }

        val expectedHost = originUri.host?.lowercase()
        val actualHost = callbackUri.host?.lowercase()
        if (expectedHost.isNullOrBlank() || actualHost != expectedHost) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.HOST_MISMATCH)
        }

        // Проверяем порт: нестандартный порт вне конфигурации запрещён
        val expectedPort = effectiveHttpsPort(originUri.port)
        val actualPort = effectiveHttpsPort(callbackUri.port)
        if (callbackUri.port != -1 && originUri.port == -1) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.PORT_MISMATCH)
        }
        if (actualPort != expectedPort) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.PORT_MISMATCH)
        }

        if (callbackUri.rawPath != MobileAuthPkce.CALLBACK_PATH) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.PATH_MISMATCH)
        }

        val params = parseStrictQuery(callbackUri.rawQuery)
            ?: return CallbackValidationResult.Rejected(CallbackRejectReason.DUPLICATE_OR_INVALID_PARAMS)

        if (pendingAttempt == null) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.NO_PENDING_ATTEMPT)
        }

        if (nowMillis > pendingAttempt.expiresAtMillis) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.ATTEMPT_EXPIRED)
        }

        val incomingState = params["state"]
        if (incomingState.isNullOrEmpty() || !constantTimeEquals(incomingState, pendingAttempt.state)) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.STATE_MISMATCH)
        }

        val hasCodeKey = params.containsKey("code")
        val hasErrorKey = params.containsKey("error")
        val code = params["code"]?.takeIf { it.isNotBlank() }
        val error = params["error"]?.takeIf { it.isNotBlank() }

        // Ровно один из параметров code / error должен присутствовать и быть непустым
        if (hasCodeKey && hasErrorKey) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.CONFLICTING_OR_MISSING_CODE_ERROR)
        }
        if (code == null && error == null) {
            return CallbackValidationResult.Rejected(CallbackRejectReason.CONFLICTING_OR_MISSING_CODE_ERROR)
        }

        return if (code != null) {
            CallbackValidationResult.ValidCode(code = code, state = incomingState)
        } else {
            CallbackValidationResult.ProviderError(error = error!!, state = incomingState)
        }
    }

    private fun effectiveHttpsPort(port: Int): Int = if (port == -1) 443 else port

    private fun parseStrictQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrEmpty()) return null
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split("&")) {
            if (pair.isEmpty()) return null
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) return null
            val rawKey = pair.substring(0, eqIdx)
            val rawVal = pair.substring(eqIdx + 1)
            val key = decodeComponent(rawKey) ?: return null
            val value = decodeComponent(rawVal) ?: return null
            if (key.isEmpty() || result.containsKey(key)) {
                return null
            }
            result[key] = value
        }
        return result
    }

    private fun decodeComponent(raw: String): String? =
        try {
            // URLDecoder декодирует %XX; '+' оставляем как '+' (RFC 3986), если нужен точный разбор
            URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            null
        }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}
