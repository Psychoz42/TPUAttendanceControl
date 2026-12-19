package com.example.tputracking.data.remote.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверка генерации PKCE/state и строгой валидации App Link callback (раздел 3.1 и A1 ТЗ).
 */
class MobileAuthPkceAndCallbackTest {

    private val origin = "https://attendance.red.tpu.ru/"
    private val now = 1_700_000_000_000L
    private val pending = PendingAuthAttempt(
        state = "valid_state_value_123",
        codeVerifier = "valid_verifier_value_456",
        createdAtMillis = now - 5_000L,
        expiresAtMillis = now + 295_000L
    )

    @Test
    fun pkce_generatesIndependent32ByteBase64UrlWithoutPaddingAndValidS256() {
        val state = MobileAuthPkce.generateState()
        val verifier = MobileAuthPkce.generateCodeVerifier()

        assertEquals(43, state.length)
        assertEquals(43, verifier.length)
        assertNotEquals(state, verifier)
        assertFalse(state.contains('='))
        assertFalse(verifier.contains('='))

        // Контрольный вектор RFC 7636 Appendix B
        val rfcVerifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val rfcExpectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(rfcExpectedChallenge, MobileAuthPkce.computeCodeChallenge(rfcVerifier))
    }

    @Test
    fun buildStartUrl_buildsEncodedHttpsUrlAndRejectsHttp() {
        val url = MobileAuthPkce.buildStartUrl(
            baseUrl = origin,
            state = "abc_123",
            codeChallenge = "xyz_789"
        )
        assertEquals(
            "https://attendance.red.tpu.ru/api/v1/auth/mobile/start?platform=android&state=abc_123&code_challenge=xyz_789&code_challenge_method=S256",
            url
        )

        var rejectedHttp = false
        try {
            MobileAuthPkce.buildStartUrl("http://attendance.red.tpu.ru/", "a", "b")
        } catch (_: IllegalArgumentException) {
            rejectedHttp = true
        }
        assertTrue(rejectedHttp)
    }

    @Test
    fun validator_acceptsValidCodeAndProviderError() {
        val ok = AuthCallbackValidator.validate(
            rawCallbackUri = "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=ONE_TIME_CODE&state=valid_state_value_123",
            configuredBaseUrl = origin,
            pendingAttempt = pending,
            nowMillis = now
        )
        assertEquals(
            CallbackValidationResult.ValidCode("ONE_TIME_CODE", "valid_state_value_123"),
            ok
        )

        val denied = AuthCallbackValidator.validate(
            rawCallbackUri = "https://attendance.red.tpu.ru/mobile/auth/android/callback?error=access_denied&state=valid_state_value_123",
            configuredBaseUrl = origin,
            pendingAttempt = pending,
            nowMillis = now
        )
        assertEquals(
            CallbackValidationResult.ProviderError("access_denied", "valid_state_value_123"),
            denied
        )
    }

    @Test
    fun validator_rejectsForeignOriginHttpPortUserInfoFragmentAndWrongPath() {
        val cases = listOf(
            "http://attendance.red.tpu.ru/mobile/auth/android/callback?code=c&state=valid_state_value_123" to CallbackRejectReason.INVALID_SCHEME,
            "https://evil.example.com/mobile/auth/android/callback?code=c&state=valid_state_value_123" to CallbackRejectReason.HOST_MISMATCH,
            "https://attendance.red.tpu.ru:8443/mobile/auth/android/callback?code=c&state=valid_state_value_123" to CallbackRejectReason.PORT_MISMATCH,
            "https://user:pass@attendance.red.tpu.ru/mobile/auth/android/callback?code=c&state=valid_state_value_123" to CallbackRejectReason.USER_INFO_NOT_ALLOWED,
            "https://attendance.red.tpu.ru/mobile/auth/android/callback?code=c&state=valid_state_value_123#frag" to CallbackRejectReason.FRAGMENT_NOT_ALLOWED,
            "https://attendance.red.tpu.ru/mobile/auth/ios/callback?code=c&state=valid_state_value_123" to CallbackRejectReason.PATH_MISMATCH
        )
        for ((uri, expectedReason) in cases) {
            val res = AuthCallbackValidator.validate(uri, origin, pending, now)
            assertEquals(uri, CallbackValidationResult.Rejected(expectedReason), res)
        }
    }

    @Test
    fun validator_rejectsDuplicateParamsMissingOrConflictingCodeErrorStateAndExpiry() {
        val base = "https://attendance.red.tpu.ru/mobile/auth/android/callback"

        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.DUPLICATE_OR_INVALID_PARAMS),
            AuthCallbackValidator.validate("$base?code=a&code=b&state=valid_state_value_123", origin, pending, now)
        )
        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.CONFLICTING_OR_MISSING_CODE_ERROR),
            AuthCallbackValidator.validate("$base?code=a&error=access_denied&state=valid_state_value_123", origin, pending, now)
        )
        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.CONFLICTING_OR_MISSING_CODE_ERROR),
            AuthCallbackValidator.validate("$base?state=valid_state_value_123", origin, pending, now)
        )
        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.STATE_MISMATCH),
            AuthCallbackValidator.validate("$base?code=a&state=wrong_state", origin, pending, now)
        )
        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.NO_PENDING_ATTEMPT),
            AuthCallbackValidator.validate("$base?code=a&state=valid_state_value_123", origin, null, now)
        )
        assertEquals(
            CallbackValidationResult.Rejected(CallbackRejectReason.ATTEMPT_EXPIRED),
            AuthCallbackValidator.validate("$base?code=a&state=valid_state_value_123", origin, pending, pending.expiresAtMillis + 1)
        )
    }
}
