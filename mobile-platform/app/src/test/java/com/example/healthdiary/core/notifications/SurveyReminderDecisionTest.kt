package com.example.healthdiary.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Решения о напоминании по опросам (v251): разбор и валидация.
 *
 * Строка решений — единственное место, где ошибка формата тихо
 * превращается в «пациенту снова задают уже отвеченный вопрос» или,
 * наоборот, в будильник на невалидное время. Поэтому проверяются и
 * нормальный формат, и мусор.
 */
class SurveyReminderDecisionTest {

    @Test
    fun `время приводится к двузначному виду`() {
        assertEquals("09:00", SurveyReminderDecision.normalizeTime("09:00"))
        assertEquals("09:05", SurveyReminderDecision.normalizeTime("9:05"))
        assertEquals("21:30", SurveyReminderDecision.normalizeTime(" 21:30 "))
    }

    @Test
    fun `невалидное время не принимается`() {
        assertNull(SurveyReminderDecision.normalizeTime("24:00"))
        assertNull(SurveyReminderDecision.normalizeTime("23:60"))
        assertNull(SurveyReminderDecision.normalizeTime("09-00"))
        assertNull(SurveyReminderDecision.normalizeTime("abc"))
        assertNull(SurveyReminderDecision.normalizeTime(""))
        assertNull(SurveyReminderDecision.normalizeTime(null))
    }

    @Test
    fun `решением считается время или off`() {
        assertTrue(SurveyReminderDecision.isDecision("09:00"))
        assertTrue(SurveyReminderDecision.isDecision("off"))
        assertFalse(SurveyReminderDecision.isDecision("on"))
        assertFalse(SurveyReminderDecision.isDecision(""))
        assertFalse(SurveyReminderDecision.isDecision(null))
    }

    @Test
    fun `время из решения`() {
        assertEquals("09:00", SurveyReminderDecision.timeOf("9:00"))
        assertNull(SurveyReminderDecision.timeOf("off"))
        assertNull(SurveyReminderDecision.timeOf(""))
        assertNull(SurveyReminderDecision.timeOf(null))
    }

    @Test
    fun `пустая карта решений пишется пустой строкой`() {
        assertEquals("", SurveyReminderDecision.encode(emptyMap()))
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse(""))
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse(null))
    }

    @Test
    fun `решения переживают запись и чтение`() {
        val decisions = mapOf(
            "template-a" to "09:00",
            "template-b" to SurveyReminderDecision.OFF
        )

        val encoded = SurveyReminderDecision.encode(decisions)

        assertEquals(decisions, SurveyReminderDecision.parse(encoded))
    }

    @Test
    fun `ключи сортируются — одна карта даёт одну строку`() {
        val first = SurveyReminderDecision.encode(mapOf("b" to "09:00", "a" to "20:00"))
        val second = SurveyReminderDecision.encode(mapOf("a" to "20:00", "b" to "09:00"))

        assertEquals(first, second)
        assertEquals("{\"a\":\"20:00\",\"b\":\"09:00\"}", first)
    }

    @Test
    fun `время нормализуется при чтении`() {
        assertEquals(
            mapOf("template-a" to "09:00"),
            SurveyReminderDecision.parse("{\"template-a\":\"9:00\"}")
        )
    }

    @Test
    fun `невалидные пары отбрасываются, валидные остаются`() {
        val parsed = SurveyReminderDecision.parse(
            "{\"a\":\"25:00\",\"b\":\"off\",\"c\":\"\",\"d\":\"10:15\"}"
        )

        assertEquals(
            mapOf(
                "b" to SurveyReminderDecision.OFF,
                "d" to "10:15"
            ),
            parsed
        )
    }

    @Test
    fun `мусор вместо строки решений не роняет разбор`() {
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse("не json"))
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse("{"))
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse("[]"))
        assertEquals(emptyMap<String, String>(), SurveyReminderDecision.parse("{}"))
    }

    @Test
    fun `битая запись в середине не теряет прочитанное до неё`() {
        val parsed = SurveyReminderDecision.parse(
            "{\"a\":\"09:00\",\"b\":офф}"
        )

        assertEquals(mapOf("a" to "09:00"), parsed)
    }

    @Test
    fun `кавычки в ключе не ломают формат`() {
        val decisions = mapOf("id\"with\\quotes" to "09:00")

        val encoded = SurveyReminderDecision.encode(decisions)

        assertEquals(decisions, SurveyReminderDecision.parse(encoded))
    }

    // ── «Оставить мои напоминания» (v253) ───────────────────────────

    @Test
    fun `keep — допустимое решение`() {
        assertTrue(SurveyReminderDecision.isDecision(SurveyReminderDecision.KEEP))
        assertTrue(SurveyReminderDecision.isDecision("  keep "))
    }

    @Test
    fun `keep не даёт времени — отдельного будильника не будет`() {
        /*
         * Планировщик ставит будильник только там, где есть время:
         * разобранный null означает «отдельного правила нет».
         */
        assertNull(SurveyReminderDecision.timeOf(SurveyReminderDecision.KEEP))
    }

    @Test
    fun `keep и off — разные решения`() {
        assertFalse(SurveyReminderDecision.KEEP == SurveyReminderDecision.OFF)
        assertEquals("keep", SurveyReminderDecision.KEEP)
    }

    @Test
    fun `решение keep переживает запись и чтение`() {
        val decisions = mapOf(
            "template-a" to "09:00",
            "template-b" to SurveyReminderDecision.KEEP,
            "template-c" to SurveyReminderDecision.OFF
        )

        val encoded = SurveyReminderDecision.encode(decisions)

        assertEquals(decisions, SurveyReminderDecision.parse(encoded))

        val parsed = SurveyReminderDecision.parse(encoded)

        assertEquals("09:00", parsed["template-a"])
        assertEquals(SurveyReminderDecision.KEEP, parsed["template-b"])
        assertEquals(SurveyReminderDecision.OFF, parsed["template-c"])
    }

    // ── «Отложено» после «Позже» (v258) ─────────────────────────────

    @Test
    fun `later — допустимое решение`() {
        assertTrue(SurveyReminderDecision.isDecision(SurveyReminderDecision.LATER))
        assertTrue(SurveyReminderDecision.isDecision("  later "))
        assertEquals("later", SurveyReminderDecision.LATER)
    }

    @Test
    fun `later не даёт времени — будильника нет`() {
        assertNull(SurveyReminderDecision.timeOf(SurveyReminderDecision.LATER))
    }

    @Test
    fun `решение later переживает запись и чтение`() {
        /*
         * Отметка «отложено» должна пережить перезапуск: иначе после
         * «Позже» вопрос о времени вернулся бы при следующем запуске.
         */
        val decisions = mapOf(
            "template-a" to SurveyReminderDecision.LATER,
            "template-b" to "09:00"
        )

        val parsed = SurveyReminderDecision.parse(
            SurveyReminderDecision.encode(decisions)
        )

        assertEquals(SurveyReminderDecision.LATER, parsed["template-a"])
        assertEquals("09:00", parsed["template-b"])
    }

    @Test
    fun `later и keep — разные решения`() {
        assertFalse(SurveyReminderDecision.LATER == SurveyReminderDecision.KEEP)
        assertFalse(SurveyReminderDecision.LATER == SurveyReminderDecision.OFF)
    }
}
