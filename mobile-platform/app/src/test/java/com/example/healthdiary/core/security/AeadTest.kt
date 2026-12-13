package com.example.healthdiary.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Проверки AES-GCM с дополнительными данными (AAD) и собственного
 * Base64.
 *
 * Ключ здесь создаётся обычным JVM-генератором, а не через Android
 * Keystore: формат и аутентификация те же, поэтому поведение при
 * подмене записи проверяется без устройства.
 */
class AeadTest {

    private val key: SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val otherKey: SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun `запись расшифровывается с тем же AAD`() {
        val sealed = Aead.seal(key, "ответ на вопрос", aad = "outbox|опрос|вопрос")

        assertEquals("ответ на вопрос", Aead.open(key, sealed, "outbox|опрос|вопрос"))
    }

    @Test
    fun `запись без AAD читается как раньше`() {
        val sealed = Aead.seal(key, "старые данные")

        assertEquals("старые данные", Aead.open(key, sealed))
    }

    @Test
    fun `переставленная запись не расшифровывается`() {
        /*
         * Главная проверка исправления: строку, зашифрованную для
         * одного вопроса, нельзя перенести в другой — тег GCM
         * считается вместе с AAD.
         */
        val sealed = Aead.seal(key, "ответ", aad = "outbox|опрос1|вопрос1")

        assertNull(Aead.open(key, sealed, "outbox|опрос2|вопрос2"))
        assertNull(Aead.open(key, sealed, "outbox|опрос1|вопрос2"))
    }

    @Test
    fun `запись с AAD не читается без него`() {
        val sealed = Aead.seal(key, "ответ", aad = "outbox|опрос|вопрос")

        assertNull(Aead.open(key, sealed))
    }

    @Test
    fun `чужой ключ не расшифровывает запись`() {
        val sealed = Aead.seal(key, "ответ", aad = "outbox|опрос|вопрос")

        assertNull(Aead.open(otherKey, sealed, "outbox|опрос|вопрос"))
    }

    @Test
    fun `подмена шифротекста обнаруживается`() {
        val sealed = Aead.seal(key, "ответ", aad = "outbox|опрос|вопрос")

        val separator = sealed.indexOf(':')
        val iv = sealed.substring(0, separator)
        val payload = sealed.substring(separator + 1)

        val tampered = iv + ":" + payload.reversed()

        assertNull(Aead.open(key, tampered, "outbox|опрос|вопрос"))
    }

    @Test
    fun `повреждённый формат не роняет приложение`() {
        assertNull(Aead.open(key, null))
        assertNull(Aead.open(key, ""))
        assertNull(Aead.open(key, "нет-разделителя"))
        assertNull(Aead.open(key, ":без-iv"))
        assertNull(Aead.open(key, "AAAA:BBBB"))
    }

    @Test
    fun `каждая запись получает свой IV`() {
        val first = Aead.seal(key, "текст", aad = "aad")
        val second = Aead.seal(key, "текст", aad = "aad")

        assertNotEquals(first, second)

        assertEquals("текст", Aead.open(key, first, "aad"))
        assertEquals("текст", Aead.open(key, second, "aad"))
    }

    @Test
    fun `пустая строка шифруется отдельно`() {
        // CryptoManager не вызывает seal для пустых значений, но сам
        // модуль должен вести себя предсказуемо.
        val sealed = Aead.seal(key, "")

        assertEquals("", Aead.open(key, sealed))
    }
}

/** Base64 — совместимость с форматом `android.util.Base64.NO_WRAP`. */
class Base64CodecTest {

    @Test
    fun `кодирование совпадает со стандартным`() {
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            Base64Codec.decode(Base64Codec.encode(byteArrayOf(1, 2, 3)))
        )

        // Контрольные значения RFC 4648: без выравнивания длины не бывает.
        assertEquals("TWFu", Base64Codec.encode("Man".toByteArray()))
        assertEquals("TWE=", Base64Codec.encode("Ma".toByteArray()))
        assertEquals("TQ==", Base64Codec.encode("M".toByteArray()))
    }

    @Test
    fun `декодирование поддерживает выравнивание`() {
        assertArrayEquals("Man".toByteArray(), Base64Codec.decode("TWFu"))
        assertArrayEquals("Ma".toByteArray(), Base64Codec.decode("TWE="))
        assertArrayEquals("M".toByteArray(), Base64Codec.decode("TQ=="))
    }

    @Test
    fun `некорректная строка не декодируется`() {
        assertNull(Base64Codec.decode("TWF"))
        assertNull(Base64Codec.decode("T==="))
        assertNull(Base64Codec.decode("TW!u"))
        // Выравнивание допустимо только в конце.
        assertNull(Base64Codec.decode("TW==TWFu"))
    }

    @Test
    fun `двоичные данные переживают цикл`() {
        val bytes = ByteArray(256) { index -> (index and 0xFF).toByte() }

        assertArrayEquals(bytes, Base64Codec.decode(Base64Codec.encode(bytes)))
    }

    @Test
    fun `кодирование использует только алфавит Base64`() {
        val encoded = Base64Codec.encode(ByteArray(256) { (it and 0xFF).toByte() })

        val allowed = buildSet {
            ('A'..'Z').forEach { add(it) }
            ('a'..'z').forEach { add(it) }
            ('0'..'9').forEach { add(it) }
            add('+')
            add('/')
            add('=')
        }

        assertTrue(encoded.all { it in allowed })
    }
}
