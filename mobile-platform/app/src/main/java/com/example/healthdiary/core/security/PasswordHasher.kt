package com.example.healthdiary.core.security

import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Хеширование паролей: PBKDF2-HMAC-SHA256.
 *
 * Формат хранения:
 *   pbkdf2_sha256$<итерации>$<соль hex>$<хеш hex>
 *
 * Пароль в открытом виде не сохраняется нигде: ни в БД,
 * ни в SharedPreferences, ни в логах.
 *
 * Модуль не использует android.* и покрывается JVM-тестами.
 */
object PasswordHasher {

    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    /**
     * 120 000 итераций — компромисс между стойкостью и скоростью
     * на бюджетных устройствах: вход занимает доли секунды.
     */
    private const val ITERATIONS = 120_000

    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    fun hash(password: CharArray): String {
        val salt = Hashing.randomBytes(SALT_BYTES)
        val derived = derive(password, salt, ITERATIONS)

        return buildString {
            append("pbkdf2_sha256")
            append('$')
            append(ITERATIONS)
            append('$')
            append(salt.toHex())
            append('$')
            append(derived.toHex())
        }
    }

    /**
     * Проверка пароля. Возвращает false на любых некорректных
     * данных, не бросая исключений наружу.
     */
    fun verify(password: CharArray, stored: String): Boolean {
        val parts = stored.split('$')

        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") {
            return false
        }

        val iterations = parts[1].toIntOrNull() ?: return false

        val salt = runCatching { parts[2].hexToBytes() }.getOrNull()
            ?: return false

        val expected = runCatching { parts[3].hexToBytes() }.getOrNull()
            ?: return false

        val actual = runCatching { derive(password, salt, iterations) }
            .getOrNull()
            ?: return false

        return Hashing.constantTimeEquals(expected, actual)
    }

    private fun derive(
        password: CharArray,
        salt: ByteArray,
        iterations: Int
    ): ByteArray {
        val spec = PBEKeySpec(
            password,
            salt,
            iterations,
            KEY_LENGTH_BITS
        )

        try {
            return SecretKeyFactory
                .getInstance(ALGORITHM)
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }
}
