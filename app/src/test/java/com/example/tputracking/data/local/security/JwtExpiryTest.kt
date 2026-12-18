package com.example.tputracking.data.local.security

import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Проверка разбора срока действия JWT (`exp`) при локальной проверке сессии. */
class JwtExpiryTest {

    private fun jwtWithPayload(payloadJson: String): String {
        val header = """{"alg":"HS256","typ":"JWT"}""".encodeUtf8().base64Url().trimEnd('=')
        val payload = payloadJson.encodeUtf8().base64Url().trimEnd('=')
        return "$header.$payload.signature"
    }

    @Test
    fun futureExp_isNotExpired() {
        val now = 1_700_000_000_000L
        val token = jwtWithPayload("""{"sub":"student1","exp":1700003600}""")
        assertFalse(JwtExpiry.isExpired(token, nowMillis = now))
    }

    @Test
    fun pastExp_isExpired() {
        val now = 1_700_000_000_000L
        val token = jwtWithPayload("""{"sub":"student1","exp":1699999999}""")
        assertTrue(JwtExpiry.isExpired(token, nowMillis = now))
    }

    @Test
    fun exactBoundaryExp_isExpired() {
        val now = 1_700_000_000_000L
        val token = jwtWithPayload("""{"sub":"student1","exp":1700000000}""")
        assertTrue(JwtExpiry.isExpired(token, nowMillis = now))
    }

    @Test
    fun missingExpOrMalformedToken_delegatesDecisionToServer() {
        assertFalse(JwtExpiry.isExpired(jwtWithPayload("""{"sub":"student1"}""")))
        assertFalse(JwtExpiry.isExpired("not-a-jwt"))
        assertFalse(JwtExpiry.isExpired("a.!!!.c"))
        assertFalse(JwtExpiry.isExpired(""))
    }
}
