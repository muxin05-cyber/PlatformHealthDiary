package com.example.healthdiary.core.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AuthValidatorTest {

    @Test
    fun `корректный email проходит проверку`() {
        assertNull(AuthValidator.emailError("patient@mail.ru"))
        assertNull(AuthValidator.emailError("  Ivan.Petrov+test@yandex.ru  "))
    }

    @Test
    fun `пустой email даёт ошибку`() {
        assertNotNull(AuthValidator.emailError(""))
        assertNotNull(AuthValidator.emailError("   "))
    }

    @Test
    fun `email без домена или собаки отклоняется`() {
        assertNotNull(AuthValidator.emailError("ivan"))
        assertNotNull(AuthValidator.emailError("ivan@"))
        assertNotNull(AuthValidator.emailError("ivan@mail"))
        assertNotNull(AuthValidator.emailError("@mail.ru"))
        assertNotNull(AuthValidator.emailError("ivan mail@mail.ru"))
    }

    @Test
    fun `email нормализуется в нижний регистр`() {
        assertEquals(
            "ivan@mail.ru",
            AuthValidator.normalizeEmail("  IVAN@Mail.RU ")
        )
    }

    @Test
    fun `короткий пароль отклоняется`() {
        assertNotNull(AuthValidator.passwordError("A1b2c3"))
    }

    @Test
    fun `пароль без цифры отклоняется`() {
        assertNotNull(AuthValidator.passwordError("abcdefghij"))
    }

    @Test
    fun `пароль без буквы отклоняется`() {
        assertNotNull(AuthValidator.passwordError("123456789"))
    }

    @Test
    fun `пароль из букв и цифр нужной длины принимается`() {
        assertNull(AuthValidator.passwordError("Health2026"))
    }

    @Test
    fun `несовпадение паролей ловится`() {
        assertNotNull(
            AuthValidator.passwordConfirmationError("Health2026", "Health2027")
        )
        assertNull(
            AuthValidator.passwordConfirmationError("Health2026", "Health2026")
        )
    }

    @Test
    fun `надёжность растёт вместе с паролем`() {
        assertEquals(0, AuthValidator.passwordStrength(""))

        val weak = AuthValidator.passwordStrength("abcdefgh")
        val strong = AuthValidator.passwordStrength("Health2026!x")

        assertEquals(true, strong > weak)
        assertEquals(3, strong)
    }

    @Test
    fun `имя короче двух символов отклоняется`() {
        assertNotNull(AuthValidator.nameError(""))
        assertNotNull(AuthValidator.nameError(" И "))
        assertNull(AuthValidator.nameError("Иван"))
    }
}
