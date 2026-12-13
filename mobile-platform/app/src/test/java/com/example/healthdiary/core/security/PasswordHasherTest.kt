package com.example.healthdiary.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordHasherTest {

    @Test
    fun `хеш имеет ожидаемый формат`() {
        val hash = PasswordHasher.hash("Health2026".toCharArray())

        val parts = hash.split('$')

        assertEquals(4, parts.size)
        assertEquals("pbkdf2_sha256", parts[0])
        assertEquals(120_000, parts[1].toInt())
        assertEquals(32, parts[2].length) // 16 байт соли в hex
        assertEquals(64, parts[3].length) // 32 байта ключа в hex
    }

    @Test
    fun `верный пароль подтверждается`() {
        val hash = PasswordHasher.hash("Health2026".toCharArray())

        assertTrue(PasswordHasher.verify("Health2026".toCharArray(), hash))
    }

    @Test
    fun `неверный пароль не подтверждается`() {
        val hash = PasswordHasher.hash("Health2026".toCharArray())

        assertFalse(PasswordHasher.verify("Health2027".toCharArray(), hash))
        assertFalse(PasswordHasher.verify("".toCharArray(), hash))
    }

    @Test
    fun `соль делает хеши одинаковых паролей разными`() {
        val first = PasswordHasher.hash("Health2026".toCharArray())
        val second = PasswordHasher.hash("Health2026".toCharArray())

        assertNotEquals(first, second)

        // При этом оба хеша по-прежнему подтверждают пароль.
        assertTrue(PasswordHasher.verify("Health2026".toCharArray(), first))
        assertTrue(PasswordHasher.verify("Health2026".toCharArray(), second))
    }

    @Test
    fun `испорченная строка хеша не роняет проверку`() {
        assertFalse(PasswordHasher.verify("Health2026".toCharArray(), ""))
        assertFalse(PasswordHasher.verify("Health2026".toCharArray(), "pbkdf2_sha256"))
        assertFalse(
            PasswordHasher.verify(
                "Health2026".toCharArray(),
                "md5" + '$' + "1" + '$' + "aa" + '$' + "bb"
            )
        )
        assertFalse(
            PasswordHasher.verify(
                "Health2026".toCharArray(),
                "pbkdf2_sha256" + '$' + "120000" + '$' + "nothex" + '$' + "nothex"
            )
        )
    }

    @Test
    fun `пароль с кириллицей обрабатывается корректно`() {
        val hash = PasswordHasher.hash("Дневник2026".toCharArray())

        assertTrue(PasswordHasher.verify("Дневник2026".toCharArray(), hash))
        assertFalse(PasswordHasher.verify("дневник2026".toCharArray(), hash))
    }

    @Test
    fun `sha256 от email стабилен и не содержит исходной строки`() {
        val first = Hashing.sha256Hex("ivan@mail.ru")
        val second = Hashing.sha256Hex("ivan@mail.ru")

        assertEquals(first, second)
        assertEquals(64, first.length)
        assertFalse(first.contains("ivan"))
    }
}
