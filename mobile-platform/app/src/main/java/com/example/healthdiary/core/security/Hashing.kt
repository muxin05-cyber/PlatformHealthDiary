package com.example.healthdiary.core.security

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Хеширование и вспомогательные преобразования.
 *
 * Здесь нет ничего платформенного (android.*), поэтому модуль
 * покрывается обычными JVM-тестами.
 */
object Hashing {

    private const val HEX_DIGITS = "0123456789abcdef"

    fun hexDigit(value: Int): Char = HEX_DIGITS[value and 0x0F]

    /**
     * SHA-256 в hex. Используется для поиска аккаунта по email:
     * сам email хранится в зашифрованном виде, а по хешу
     * выполняется уникальный индекс.
     */
    fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))

        return digest.toHex()
    }

    fun randomBytes(size: Int): ByteArray {
        val bytes = ByteArray(size)
        SecureRandom().nextBytes(bytes)
        return bytes
    }

    /**
     * Сравнение без утечки по времени: перебираем весь массив,
     * не выходим на первом различии.
     */
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false

        var result = 0

        for (index in a.indices) {
            result = result or (a[index].toInt() xor b[index].toInt())
        }

        return result == 0
    }
}

fun ByteArray.toHex(): String {
    val chars = CharArray(size * 2)

    forEachIndexed { index, byte ->
        val value = byte.toInt() and 0xFF
        chars[index * 2] = Hashing.hexDigit(value ushr 4)
        chars[index * 2 + 1] = Hashing.hexDigit(value and 0x0F)
    }

    return String(chars)
}

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "Hex-строка должна иметь чётную длину" }

    return ByteArray(length / 2) { index ->
        val high = Character.digit(this[index * 2], 16)
        val low = Character.digit(this[index * 2 + 1], 16)

        require(high >= 0 && low >= 0) { "Некорректная hex-строка" }

        ((high shl 4) or low).toByte()
    }
}
