package com.example.tputracking.data.local.security

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * Разбор UTC-времени RFC 3339 (например, `2026-12-20T05:00:00Z` или с дробными секундами/смещением).
 * Работает на Android API 24+ и в чистых JVM-тестах без java.time desugaring.
 */
object Rfc3339Parser {

    private val PATTERN = Regex(
        "^(\\d{4})-(\\d{2})-(\\d{2})[Tt](\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,9}))?([Zz]|([+-])(\\d{2}):(\\d{2}))$"
    )

    fun parseToEpochMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val match = PATTERN.matchEntire(raw.trim()) ?: return null

        return try {
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            val hour = match.groupValues[4].toInt()
            val minute = match.groupValues[5].toInt()
            val second = match.groupValues[6].toInt()
            val fraction = match.groupValues[7]
            val millis = if (fraction.isEmpty()) {
                0
            } else {
                fraction.padEnd(3, '0').substring(0, 3).toInt()
            }

            val cal = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
                isLenient = false
                clear()
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month - 1)
                set(Calendar.DAY_OF_MONTH, day)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, second)
                set(Calendar.MILLISECOND, millis)
            }

            var epochMillis = cal.timeInMillis
            val tz = match.groupValues[8]
            if (!tz.equals("Z", ignoreCase = true)) {
                val sign = if (match.groupValues[9] == "+") 1 else -1
                val offsetHours = match.groupValues[10].toInt()
                val offsetMinutes = match.groupValues[11].toInt()
                if (offsetHours > 23 || offsetMinutes > 59) return null
                val offsetMillis = (offsetHours * 60L + offsetMinutes) * 60_000L
                epochMillis -= sign * offsetMillis
            }
            epochMillis
        } catch (_: Exception) {
            null
        }
    }
}
