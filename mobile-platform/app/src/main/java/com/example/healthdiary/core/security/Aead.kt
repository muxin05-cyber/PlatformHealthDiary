package com.example.healthdiary.core.security

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM с дополнительными аутентифицируемыми данными (AAD).
 *
 * Вынесено из [CryptoManager] отдельным модулем без android.*: без этого
 * криптографию нельзя было проверить обычным JVM-тестом (Android Keystore
 * в тестах недоступен), а именно её поведение при подмене данных и надо
 * закрепить тестом.
 *
 * Формат записи остался прежним — `base64(iv):base64(шифротекст)` — а
 * Base64 совпадает с `android.util.Base64.NO_WRAP` (стандартный алфавит,
 * с выравниванием), поэтому все уже сохранённые строки читаются как
 * раньше. Новое — необязательный [aad]: GCM считает тег и по нему,
 * значит запись, зашифрованная с `aad = "опрос A, вопрос 1"`, не
 * расшифруется, если её переставить в строку «опрос B, вопрос 2».
 * Это и закрывает подмену офлайн-данных: переставленные местами строки
 * очереди больше не уходят на сервер «молча под другим вопросом», а
 * помечаются как нерасшифрованные (см. `OutboxRepository`).
 *
 * Записи, созданные до появления AAD, читаются отдельной попыткой без
 * AAD — иначе обновление приложения потеряло бы уже накопленные ответы.
 */
object Aead {

    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** Длина тега GCM: 128 бит — стандарт, поддерживается везде. */
    private const val GCM_TAG_LENGTH_BITS = 128

    /** Минимальная длина IV для GCM; Keystore выдаёт 12 байт. */
    private const val MIN_IV_LENGTH = 12

    private const val SEPARATOR = ':'

    /**
     * Шифрует строку.
     *
     * @param aad дополнительные аутентифицируемые данные (например,
     *        идентификаторы строки). `null` — прежний формат без AAD.
     */
    fun seal(key: SecretKey, plain: String, aad: String? = null): String {

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)

        if (aad != null) {
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        }

        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))

        return Base64Codec.encode(cipher.iv) +
                SEPARATOR +
                Base64Codec.encode(cipherText)
    }

    /**
     * Расшифровывает строку.
     *
     * @return открытый текст либо `null` — если запись повреждена,
     *         подменена или зашифрована с другим AAD. Исключения
     *         наружу не выходят: вызывающий код должен уметь
     *         обработать «не расшифровалось».
     */
    fun open(key: SecretKey, stored: String?, aad: String? = null): String? {

        if (stored.isNullOrEmpty()) return null

        val separator = stored.indexOf(SEPARATOR)
        if (separator <= 0) return null

        val iv = Base64Codec.decode(stored.substring(0, separator)) ?: return null
        val payload = Base64Codec.decode(stored.substring(separator + 1)) ?: return null

        if (iv.size < MIN_IV_LENGTH) return null

        return runCatching {

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            )

            if (aad != null) {
                cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
            }

            String(cipher.doFinal(payload), Charsets.UTF_8)
        }.getOrNull()
    }
}

/**
 * Стандартный Base64 (RFC 4648, алфавит `A–Z a–z 0–9 + /`, с
 * выравниванием `=`).
 *
 * Свой, а не `android.util.Base64`: тот доступен только на Android, и
 * модуль перестал бы покрываться JVM-тестами. И не `java.util.Base64`:
 * он появился только в API 26, а `minSdk` проекта — 24.
 *
 * Декодирование возвращает `null` на любую некорректную строку: битые
 * записи в базе должны читаться как «не расшифровалось», а не падать.
 */
object Base64Codec {

    private const val ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private const val PADDING = '='

    fun encode(bytes: ByteArray): String {

        if (bytes.isEmpty()) return ""

        val out = StringBuilder((bytes.size + 2) / 3 * 4)

        var index = 0

        while (index + 2 < bytes.size) {

            val chunk = (bytes[index].toInt() and 0xFF shl 16) or
                    (bytes[index + 1].toInt() and 0xFF shl 8) or
                    (bytes[index + 2].toInt() and 0xFF)

            out.append(ALPHABET[chunk ushr 18 and 0x3F])
            out.append(ALPHABET[chunk ushr 12 and 0x3F])
            out.append(ALPHABET[chunk ushr 6 and 0x3F])
            out.append(ALPHABET[chunk and 0x3F])

            index += 3
        }

        when (bytes.size - index) {
            1 -> {
                val chunk = bytes[index].toInt() and 0xFF shl 16
                out.append(ALPHABET[chunk ushr 18 and 0x3F])
                out.append(ALPHABET[chunk ushr 12 and 0x3F])
                out.append(PADDING)
                out.append(PADDING)
            }

            2 -> {
                val chunk = (bytes[index].toInt() and 0xFF shl 16) or
                        (bytes[index + 1].toInt() and 0xFF shl 8)
                out.append(ALPHABET[chunk ushr 18 and 0x3F])
                out.append(ALPHABET[chunk ushr 12 and 0x3F])
                out.append(ALPHABET[chunk ushr 6 and 0x3F])
                out.append(PADDING)
            }
        }

        return out.toString()
    }

    fun decode(value: String): ByteArray? {

        if (value.isEmpty()) return ByteArray(0)

        if (value.length % 4 != 0) return null

        val out = ByteArray(value.length / 4 * 3)
        var outIndex = 0

        var index = 0

        while (index < value.length) {

            val a = digit(value[index])
            val b = digit(value[index + 1])
            val c = value[index + 2]
            val d = value[index + 3]

            val cDigit = if (c == PADDING) 0 else digit(c)
            val dDigit = if (d == PADDING) 0 else digit(d)

            if (a < 0 || b < 0 || cDigit < 0 || dDigit < 0) return null

            // Выравнивание допустимо только в конце и только с соглашением
            // «два `=` после одного байта, один `=` после двух».
            val padding = when {
                c == PADDING && d == PADDING -> 2
                d == PADDING -> 1
                c == PADDING -> return null
                else -> 0
            }

            if (padding > 0 && index + 4 != value.length) return null

            val chunk = (a shl 18) or (b shl 12) or (cDigit shl 6) or dDigit

            out[outIndex++] = (chunk ushr 16 and 0xFF).toByte()

            if (padding < 2) {
                if (outIndex >= out.size) return null
                out[outIndex++] = (chunk ushr 8 and 0xFF).toByte()
            }

            if (padding < 1) {
                if (outIndex >= out.size) return null
                out[outIndex++] = (chunk and 0xFF).toByte()
            }

            index += 4
        }

        return out.copyOf(outIndex)
    }

    private fun digit(symbol: Char): Int = when (symbol) {
        in 'A'..'Z' -> symbol - 'A'
        in 'a'..'z' -> symbol - 'a' + 26
        in '0'..'9' -> symbol - '0' + 52
        '+' -> 62
        '/' -> 63
        else -> -1
    }
}
