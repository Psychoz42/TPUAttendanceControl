package com.example.tputracking.data.local.security

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Проверка алгоритма AES-256-GCM и формата хранения зашифрованных данных:
 * Base64(IV [12 байт] + шифротекст + GCM-тег [16 байт]).
 */
class CryptoManagerTest {

    private fun generateAes256Key(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun encryptAndDecrypt_preservesUtf8AndCyrillicProfile() {
        val key = generateAes256Key()
        val crypto = CryptoManager(keyProvider = { key })
        val payload = """{"username":"ivanov","fullName":"Иванов Иван Иванович","email":"ivanov@tpu.ru","group":"8К31","role":"student"}"""

        val encrypted = crypto.encrypt(payload)
        assertNotEquals(payload, encrypted)
        assertEquals(payload, crypto.decrypt(encrypted))
    }

    @Test
    fun encrypt_usesUniqueRandomIvOnEveryCall() {
        val key = generateAes256Key()
        val crypto = CryptoManager(keyProvider = { key })

        val first = crypto.encrypt("same-secret-token")
        val second = crypto.encrypt("same-secret-token")

        assertNotEquals("Одинаковый открытый текст должен давать разный шифротекст за счёт случайного IV", first, second)
        val firstIv = first.decodeBase64()!!.toByteArray().copyOfRange(0, CryptoManager.IV_SIZE)
        val secondIv = second.decodeBase64()!!.toByteArray().copyOfRange(0, CryptoManager.IV_SIZE)
        assertNotEquals(firstIv.toList(), secondIv.toList())
    }

    @Test
    fun decrypt_rejectsTamperedCiphertextViaGcmAuthTag() {
        val key = generateAes256Key()
        val crypto = CryptoManager(keyProvider = { key })

        val raw = crypto.encrypt("eyJhbGciOiJIUzI1NiJ9.payload.sig").decodeBase64()!!.toByteArray()
        // Портим один бит в шифротексте — тег аутентификации GCM должен отклонить данные
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0x01).toByte()
        val tampered = raw.toByteString().base64()

        assertNull(crypto.decrypt(tampered))
    }

    @Test
    fun decrypt_rejectsWrongKey() {
        val encryptor = CryptoManager(keyProvider = { generateAes256Key() })
        val decryptor = CryptoManager(keyProvider = { generateAes256Key() })

        val encrypted = encryptor.encrypt("confidential-profile")
        assertNull(decryptor.decrypt(encrypted))
    }

    @Test
    fun decrypt_returnsNullForTruncatedOrInvalidBase64() {
        val key = generateAes256Key()
        val crypto = CryptoManager(keyProvider = { key })

        assertNull(crypto.decrypt(""))
        assertNull(crypto.decrypt("!!!not-base64!!!"))
        // Короче чем IV (12) + GCM tag (16) = 28 байт
        val tooShort = ByteArray(20) { 1 }.toByteString().base64()
        assertNull(crypto.decrypt(tooShort))
    }

    @Test
    fun encryptAndDecrypt_handlesEmptyString() {
        val key = generateAes256Key()
        val crypto = CryptoManager(keyProvider = { key })

        val encrypted = crypto.encrypt("")
        assertEquals("", crypto.decrypt(encrypted))
    }
}
