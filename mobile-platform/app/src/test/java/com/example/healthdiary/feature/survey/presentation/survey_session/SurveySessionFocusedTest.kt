package com.example.healthdiary.feature.survey.presentation.survey_session

import com.example.healthdiary.feature.surveys.domain.SurveyRepeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Условие показа бейджа на экране прохождения и строки на экране
 * завершения: бейдж живёт в состоянии экрана, поэтому проверяется без
 * Compose — как чистое условие.
 */
class SurveySessionFocusedTest {

    @Test
    fun fullSurvey_hasNoBadgeAndNoCompletedLine() {

        val state = SurveySessionUiState(
            isFocused = false,
            repeatCycleDays = 14
        )

        assertNull(state.focusedBadgeTitle)
        assertNull(state.focusedHint)
        assertNull(state.focusedCompletedLine)
    }

    @Test
    fun focusedSurvey_showsBadgeWithFallbackHint() {

        val state = SurveySessionUiState(
            isFocused = true,
            repeatCycleDays = null
        )

        assertEquals(SurveyRepeat.BADGE_TITLE, state.focusedBadgeTitle)
        assertEquals(
            "Здесь только вопросы, по которым в прошлый раз был низкий " +
                    "балл. Полный опрос — по итогам прошлого прохождения.",
            state.focusedHint
        )
    }

    @Test
    fun focusedSurvey_withCycleNamesDays() {

        val state = SurveySessionUiState(
            isFocused = true,
            repeatCycleDays = 14
        )

        assertTrue(
            state.focusedHint.orEmpty()
                .contains("Раз в 14 дней — полный опрос.")
        )
    }

    @Test
    fun focusedSurvey_hasCompletedLine() {

        assertEquals(
            SurveyRepeat.COMPLETED_LINE,
            SurveySessionUiState(isFocused = true).focusedCompletedLine
        )
    }
}
