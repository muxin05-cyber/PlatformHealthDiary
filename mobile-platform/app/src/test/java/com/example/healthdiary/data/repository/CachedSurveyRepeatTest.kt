package com.example.healthdiary.data.repository

import com.example.healthdiary.feature.home.domain.model.SurveyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Адаптивный повтор в кэше прохождений: поля из `payload_json` должны
 * доезжать до экрана прохождения и обратно в DTO без потерь.
 *
 * Кэш — единственный источник для экрана прохождения (сеть не нужна),
 * поэтому потеря `repeatType` здесь означала бы, что пациент офлайн не
 * увидит, что опрос короткий.
 */
class CachedSurveyRepeatTest {

    private fun survey(
        repeatType: String? = null,
        isFocusedFlag: Boolean = false,
        repeatCycleDays: Int? = null
    ) = CachedSurvey(
        id = "i1",
        date = "2026-11-11",
        status = SurveyRepository.STATUS_PENDING,
        surveyType = SurveyType.daily,
        category = "Неврология",
        questionsTotal = 3,
        questionsAnswered = 0,
        availableUntil = null,
        deadlineAt = null,
        questions = emptyList(),
        completedAt = null,
        repeatType = repeatType,
        isFocusedFlag = isFocusedFlag,
        repeatCycleDays = repeatCycleDays
    )

    @Test
    fun focusedType_marksSurveyFocused() {

        val focused = survey(repeatType = "focused", repeatCycleDays = 14)

        assertTrue(focused.isFocused)
        assertEquals("focused", focused.toDto().repeatType)
        assertEquals(14, focused.toDto().repeatCycleDays)
    }

    @Test
    fun focusedFlag_marksSurveyFocusedWithoutType() {

        assertTrue(survey(isFocusedFlag = true).isFocused)
    }

    @Test
    fun fullType_isNotFocused() {

        val full = survey(repeatType = "full")

        assertFalse(full.isFocused)
        assertFalse(full.toDto().isFocused)
    }

    @Test
    fun emptyCacheRow_isNotFocused() {

        val cachedBeforeUpdate = survey()

        assertFalse(cachedBeforeUpdate.isFocused)
        assertFalse(cachedBeforeUpdate.toDto().isFocused)
    }
}
