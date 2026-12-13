package com.example.healthdiary.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сравнение отпечатка сертификата подписи.
 *
 * Сам APK в тесте не подписать, поэтому проверяется правило сравнения,
 * на котором держится детект перепакованного приложения.
 */
class AppIntegrityTest {

    private val expected =
        "a1b2c3d4e5f60718293a4b5c6d7e8f901a2b3c4d5e6f708192a3b4c5d6e7f809"

    @Test
    fun `совпадающий отпечаток принимается`() {
        assertTrue(AppIntegrity.matchesSignature(expected, listOf(expected)))
    }

    @Test
    fun `чужой отпечаток отвергается`() {
        val attacker = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"

        assertFalse(AppIntegrity.matchesSignature(expected, listOf(attacker)))
        assertFalse(AppIntegrity.matchesSignature(expected, listOf(attacker, expected + "0")))
    }

    @Test
    fun `регистр и пробелы не мешают`() {
        assertTrue(
            AppIntegrity.matchesSignature(
                "  ${expected.uppercase()}  ",
                listOf(" $expected ")
            )
        )
    }

    @Test
    fun `пустой ожидаемый отпечаток выключает проверку`() {
        // Сборка без ключа: проверять нечего, приложение не должно
        // считать себя перепакованным.
        assertTrue(AppIntegrity.matchesSignature("", listOf()))
        assertTrue(AppIntegrity.matchesSignature("   ", listOf("что-угодно")))
    }

    @Test
    fun `отсутствие сертификатов не проходит при заданном ожидании`() {
        assertFalse(AppIntegrity.matchesSignature(expected, emptyList()))
    }
}
