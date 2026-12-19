package com.example.tputracking.data.local.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class Rfc3339ParserTest {

    @Test
    fun parsesUtcAndOffsetTimestamps() {
        val utc = Rfc3339Parser.parseToEpochMillis("2026-12-20T05:00:00Z")
        val withMillis = Rfc3339Parser.parseToEpochMillis("2026-12-20T05:00:00.250Z")
        val withOffset = Rfc3339Parser.parseToEpochMillis("2026-12-20T12:00:00+07:00")

        assertNotNull(utc)
        assertEquals(utc!! + 250L, withMillis)
        assertEquals(utc, withOffset)
    }

    @Test
    fun rejectsInvalidTimestamps() {
        assertNull(Rfc3339Parser.parseToEpochMillis(null))
        assertNull(Rfc3339Parser.parseToEpochMillis(""))
        assertNull(Rfc3339Parser.parseToEpochMillis("2026-12-20"))
        assertNull(Rfc3339Parser.parseToEpochMillis("2026-13-40T05:00:00Z"))
        assertNull(Rfc3339Parser.parseToEpochMillis("not-a-date"))
    }
}
