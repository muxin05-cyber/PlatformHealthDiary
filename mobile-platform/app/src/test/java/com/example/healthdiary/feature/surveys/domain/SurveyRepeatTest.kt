package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Адаптивный повтор: условие показа бейджа «Короткое прохождение» и
 * тексты подсказки.
 *
 * Проверяется то, что видит пациент, и главная защита — старый сервер
 * без полей `repeatType`/`isFocused` не должен показывать бейдж у
 * обычного полного опроса.
 */
class SurveyRepeatTest {

    @Test
    fun repeatTypeFocused_isFocused() {

        assertTrue(SurveyRepeat.isFocused("focused", null))
        assertTrue(SurveyRepeat.isFocused("FOCUSED", false))
        assertTrue(SurveyRepeat.isFocused(" focused ", null))
    }

    @Test
    fun repeatTypeFull_isNotFocusedEvenWithFlag() {

        assertFalse(SurveyRepeat.isFocused("full", null))
        assertFalse(SurveyRepeat.isFocused("FULL", true))
        assertFalse(SurveyRepeat.isFocused("full", false))
    }

    @Test
    fun missingRepeatType_usesServerFlag() {

        assertTrue(SurveyRepeat.isFocused(null, true))
        assertFalse(SurveyRepeat.isFocused(null, false))
        assertFalse(SurveyRepeat.isFocused(null, null))
    }

    @Test
    fun emptyOrUnknownRepeatType_isNotFocusedWithoutFlag() {

        assertFalse(SurveyRepeat.isFocused("", null))
        assertFalse(SurveyRepeat.isFocused("   ", null))
        assertFalse(SurveyRepeat.isFocused("weekly", null))
        assertTrue(SurveyRepeat.isFocused("weekly", true))
    }

    @Test
    fun daysWord_usesRussianPluralRules() {

        assertEquals("день", SurveyRepeat.daysWord(1))
        assertEquals("дня", SurveyRepeat.daysWord(2))
        assertEquals("дня", SurveyRepeat.daysWord(4))
        assertEquals("дней", SurveyRepeat.daysWord(5))
        assertEquals("дней", SurveyRepeat.daysWord(11))
        assertEquals("дней", SurveyRepeat.daysWord(14))
        assertEquals("день", SurveyRepeat.daysWord(21))
        assertEquals("дня", SurveyRepeat.daysWord(22))
        assertEquals("дней", SurveyRepeat.daysWord(25))
    }

    @Test
    fun hint_withCycleNamesFullSurveyPeriod() {

        val hint = SurveyRepeat.hint(14)

        assertEquals(
            "Здесь только вопросы, по которым в прошлый раз был низкий " +
                    "балл. Раз в 14 дней — полный опрос.",
            hint
        )
    }

    @Test
    fun hint_withoutCycle_fallsBackToPreviousSurvey() {

        val expected =
            "Здесь только вопросы, по которым в прошлый раз был низкий " +
                    "балл. Полный опрос — по итогам прошлого прохождения."

        assertEquals(expected, SurveyRepeat.hint(null))
        assertEquals(expected, SurveyRepeat.hint(0))
        assertEquals(expected, SurveyRepeat.hint(-3))
    }

    @Test
    fun hint_withSingleDayCycle_usesDayWord() {

        assertTrue(SurveyRepeat.hint(1).contains("Раз в 1 день — полный опрос."))
    }

    @Test
    fun texts_areReadableForPatient() {

        assertEquals("Короткое прохождение", SurveyRepeat.BADGE_TITLE)

        assertEquals(
            "Это было короткое прохождение (только вопросы с низким баллом)",
            SurveyRepeat.COMPLETED_LINE
        )
    }
}
