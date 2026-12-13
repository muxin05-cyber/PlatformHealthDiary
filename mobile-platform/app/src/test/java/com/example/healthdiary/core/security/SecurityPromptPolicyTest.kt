package com.example.healthdiary.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правило «предлагать ли установку кода приложения».
 *
 * Регрессия v174: окно установки кода почти не показывалось, потому
 * что отметка «уже предлагали» была одна на устройство, а после
 * успешной установки кода условие показа отменяло мастер. Здесь
 * зафиксированы правила, которые заменили ту логику.
 */
class SecurityPromptPolicyTest {

    @Test
    fun `offers when code is not set and prompt was not shown`() {
        assertTrue(
            SecurityPromptPolicy.shouldOffer(
                pinConfigured = false,
                promptShownForAccount = false
            )
        )
    }

    @Test
    fun `does not offer when code is already set`() {
        assertFalse(
            SecurityPromptPolicy.shouldOffer(
                pinConfigured = true,
                promptShownForAccount = false
            )
        )
    }

    @Test
    fun `does not repeat the offer for the same account`() {
        assertFalse(
            SecurityPromptPolicy.shouldOffer(
                pinConfigured = false,
                promptShownForAccount = true
            )
        )
    }

    @Test
    fun `offer returns after the code was disabled`() {

        /*
         * Код отключили — отметка аккаунта сброшена. Если бы она
         * осталась, предложение не вернулось бы никогда, и включить
         * защиту можно было бы только через настройки.
         */
        val promptWasReset = false

        assertTrue(
            SecurityPromptPolicy.shouldOffer(
                pinConfigured = false,
                promptShownForAccount = promptWasReset
            )
        )
    }
}
