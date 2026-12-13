package com.example.healthdiary.feature.auth.domain

import com.example.healthdiary.core.validation.AuthValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверка совпадения паролей при регистрации (v1.21).
 *
 * Раньше подтверждение сравнивалось только по нажатию кнопки: ошибка
 * появлялась уже после попытки отправки, а кнопка оставалась
 * доступной. Здесь зафиксировано требуемое поведение — сравнение на
 * каждом изменении, недоступная кнопка при несовпадении и отказ
 * отправки до вызова репозитория.
 */
class RegisterFormRulesTest {

    private val validPassword = "Health2026"

    private fun submit(
        name: String = "Анна",
        email: String = "anna@mail.ru",
        password: String = validPassword,
        confirmation: String = validPassword,
        consent: Boolean = true
    ): RegisterSubmit = RegisterFormRules.submit(
        name = name,
        email = email,
        password = password,
        confirmation = confirmation,
        consentAccepted = consent
    )

    // ── Совпадение ──────────────────────────────────────────────────

    @Test
    fun `совпадающие пароли дают отправку без ошибок`() {

        val errors = RegisterFormRules.check(
            name = "Анна",
            email = "anna@mail.ru",
            password = validPassword,
            confirmation = validPassword,
            consentAccepted = true
        )

        assertFalse(errors.hasErrors)
        assertNull(errors.confirmation)
    }

    @Test
    fun `пароль с пробелами сравнивается точно и уходит без обрезки`() {

        val password = " Health 2026 "

        val decision = submit(password = password, confirmation = password)

        assertTrue(decision is RegisterSubmit.Proceed)
        assertEquals(password, (decision as RegisterSubmit.Proceed).password)

        /*
         * Обрезанный вариант — уже другой пароль: форма ничего не
         * нормализует, поэтому такой ввод не пройдёт как совпадение.
         */
        assertEquals(
            "Пароли не совпадают",
            AuthValidator.passwordConfirmationError(password, "Health 2026")
        )
    }

    // ── Несовпадение ────────────────────────────────────────────────

    @Test
    fun `несовпадение даёт понятную ошибку под полем`() {

        val errors = RegisterFormRules.check(
            name = "Анна",
            email = "anna@mail.ru",
            password = "Health2026",
            confirmation = "Health2027",
            consentAccepted = true
        )

        assertEquals("Пароли не совпадают", errors.confirmation)
        assertTrue(errors.hasErrors)
    }

    @Test
    fun `несовпадение одной буквы уже ошибка`() {

        assertEquals(
            "Пароли не совпадают",
            AuthValidator.passwordConfirmationError("Health2026", "health2026")
        )
    }

    @Test
    fun `разница в пробеле - тоже несовпадение`() {

        assertEquals(
            "Пароли не совпадают",
            AuthValidator.passwordConfirmationError("Health2026", "Health2026 ")
        )
    }

    // ── Пустое подтверждение ────────────────────────────────────────

    @Test
    fun `пустое подтверждение при отправке - ошибка`() {

        val decision = submit(confirmation = "")

        assertTrue(decision is RegisterSubmit.Rejected)

        val errors = (decision as RegisterSubmit.Rejected).errors

        assertEquals("Повторите пароль", errors.confirmation)
        assertTrue(errors.hasErrors)
    }

    @Test
    fun `пока подтверждение пустое - ошибки ещё нет, но кнопка доступна`() {

        /* Ошибка не появляется до первого символа: поле ещё не трогали. */
        assertNull(AuthValidator.livePasswordConfirmationError("Health2026", ""))

        /* Кнопка доступна, чтобы нажатие объяснило, чего не хватает. */
        assertTrue(RegisterFormRules.canSubmit("Health2026", ""))
    }

    // ── Отправка при несовпадении ───────────────────────────────────

    @Test
    fun `при несовпадении отправка отклоняется и данные запроса не создаются`() {

        /*
         * Проверка на уровне решения: `RegisterSubmit.Proceed` — это
         * единственное состояние, в котором `RegisterViewModel`
         * вызывает `authRepository.register`. Раз получен `Rejected`,
         * запрос на сервер не уходит.
         */
        val decision = submit(confirmation = "Health2027")

        assertTrue(decision is RegisterSubmit.Rejected)
        assertEquals(
            "Пароли не совпадают",
            (decision as RegisterSubmit.Rejected).errors.confirmation
        )
    }

    @Test
    fun `при совпадении отправка разрешена и значения не меняются`() {

        val decision = submit(
            name = " Анна ",
            email = " Anna@Mail.ru ",
            password = validPassword,
            confirmation = validPassword
        )

        val request = (decision as RegisterSubmit.Proceed)

        /* Почту и имя нормализует репозиторий — форма их не трогает. */
        assertEquals(" Анна ", request.displayName)
        assertEquals(" Anna@Mail.ru ", request.email)
        assertEquals(validPassword, request.password)
    }

    // ── Кнопка ──────────────────────────────────────────────────────

    @Test
    fun `кнопка недоступна при несовпадении и снова доступна после исправления`() {

        assertFalse(RegisterFormRules.canSubmit("Health2026", "Health2027"))

        assertTrue(RegisterFormRules.canSubmit("Health2026", "Health2026"))
    }

    @Test
    fun `ошибка снимается при исправлении на каждом символе`() {

        val password = "Health2026"

        /* Набрали подтверждение не до конца. */
        assertEquals(
            "Пароли не совпадают",
            AuthValidator.livePasswordConfirmationError(password, "Health2")
        )

        /* Стёрли — ошибки нет, пока поле пустое. */
        assertNull(AuthValidator.livePasswordConfirmationError(password, ""))

        /* Дописали до конца — ошибка снялась. */
        assertNull(
            AuthValidator.livePasswordConfirmationError(password, "Health2026")
        )
    }

    // ── Остальные поля формы ────────────────────────────────────────

    @Test
    fun `отправка проверяет и остальные поля`() {

        val decision = RegisterFormRules.submit(
            name = " ",
            email = "anna",
            password = "12345678",
            confirmation = "12345678",
            consentAccepted = false
        )

        val errors = (decision as RegisterSubmit.Rejected).errors

        assertTrue(errors.hasErrors)
        /* Подтверждение совпало — ошибка только в других полях. */
        assertNull(errors.confirmation)
        assertTrue(errors.name != null)
        assertTrue(errors.email != null)
        assertTrue(errors.password != null)
        assertEquals(RegisterFormRules.CONSENT_MESSAGE, errors.consent)
    }
}
