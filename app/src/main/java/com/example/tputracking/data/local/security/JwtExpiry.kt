package com.example.tputracking.data.local.security

import com.google.gson.JsonParser
import okio.ByteString.Companion.decodeBase64

/**
 * Срок действия JWT из поля `exp` (секунды Unix).
 * Подпись клиент не проверяет и не должен: это делает сервер.
 */
object JwtExpiry {

    /** true, если срок токена вышел. Токен, который не удалось разобрать, считаем действующим: решит сервер. */
    fun isExpired(token: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val expSeconds = try {
            val payload = token.split(".").getOrNull(1) ?: return false
            val bytes = payload.decodeBase64()?.toByteArray() ?: return false
            val json = String(bytes, Charsets.UTF_8)
            val expElement = JsonParser.parseString(json).asJsonObject.get("exp")
            if (expElement != null && expElement.isJsonPrimitive) expElement.asLong else 0L
        } catch (e: Exception) {
            0L
        }
        return expSeconds > 0 && expSeconds * 1000 <= nowMillis
    }
}
