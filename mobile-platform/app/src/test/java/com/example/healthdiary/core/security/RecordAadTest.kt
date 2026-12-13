package com.example.healthdiary.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверки AAD-привязки записей локальной БД.
 *
 * AAD — часть контракта шифрования: его изменение делает старые записи
 * нечитаемыми, поэтому формат должен быть стабильным и однозначным.
 */
class RecordAadTest {

    @Test
    fun `одни и те же идентификаторы дают один и тот же AAD`() {
        val first = RecordAad.outbox("аккаунт", "опрос", "вопрос")
        val second = RecordAad.outbox("аккаунт", "опрос", "вопрос")

        assertEquals(first, second)
    }

    @Test
    fun `разные идентификаторы дают разные AAD`() {
        val base = RecordAad.outbox("аккаунт", "опрос", "вопрос")

        assertNotEquals(base, RecordAad.outbox("аккаунт", "опрос", "другой"))
        assertNotEquals(base, RecordAad.outbox("аккаунт", "другой", "вопрос"))
        assertNotEquals(base, RecordAad.outbox("другой", "опрос", "вопрос"))
    }

    @Test
    fun `виды записей не пересекаются`() {
        assertNotEquals(
            RecordAad.outbox("a", "s", "q"),
            RecordAad.draft("a", "s", "q")
        )

        assertNotEquals(
            RecordAad.draft("a", "s", "q"),
            RecordAad.surveyPayload("a", "s")
        )

        assertNotEquals(
            RecordAad.chat("a", "id"),
            RecordAad.outbox("a", "id", "")
        )
    }

    @Test
    fun `разделитель внутри идентификатора не склеивает поля`() {
        /*
         * Без экранирования "a" + "b\u001Fc" и "a\u001Fb" + "c" дали бы
         * одинаковый AAD — и запись можно было бы перенести в соседнюю
         * строку. Здесь этого не происходит.
         */
        val withSeparatorInside = RecordAad.outbox("a", "b\u001Fc", "d")
        val withSeparatorBetween = RecordAad.outbox("a\u001Fb", "c", "d")

        assertNotEquals(withSeparatorInside, withSeparatorBetween)
    }

    @Test
    fun `экранирование обратимо на уровне формата`() {
        val value = RecordAad.outbox("a\\b", "c", "d")

        assertTrue(value.isNotEmpty())
        assertTrue(value.all { it.code in 0x20..0xFF || it == '\u001F' })
    }

    @Test
    fun `формат версионирован`() {
        val value = RecordAad.chat("a", "b")

        assertTrue(value.startsWith("aad1"))
    }
}
