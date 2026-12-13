package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.repository.CachedSurvey
import com.example.healthdiary.feature.home.domain.model.SurveyType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Есть ли что проходить сегодня — проверка перед напоминанием.
 *
 * Без неё уведомление «пора пройти опрос» приходило и тогда, когда
 * все опросы уже пройдены или на сегодня ничего не назначено.
 */
class ReminderSurveyGateTest {

    private val now = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.NOVEMBER, 12, 10, 0, 0)
    }.timeInMillis

    private val today = DateFormats.todayIso(now)
    private val yesterday = DateFormats.plusDaysIso(today, -1)
    private val tomorrow = DateFormats.plusDaysIso(today, 1)

    private fun survey(
        date: String,
        status: String = "PENDING",
        statusCode: String? = null,
        deadlineAt: Long? = null,
        templateId: String? = null
    ) = CachedSurvey(
        id = "survey-$date-$status-$deadlineAt",
        date = date,
        status = status,
        surveyType = SurveyType.daily,
        category = "Самочувствие",
        questionsTotal = 3,
        questionsAnswered = 0,
        availableUntil = null,
        deadlineAt = deadlineAt,
        questions = emptyList<SurveyQuestionDto>(),
        completedAt = null,
        statusCode = statusCode,
        templateId = templateId
    )

    @Test
    fun `опрос на сегодня требует прохождения`() {
        assertTrue(ReminderSurveyGate.hasWork(listOf(survey(today)), now))
    }

    @Test
    fun `просроченный незавершённый опрос требует прохождения`() {
        assertTrue(
            ReminderSurveyGate.hasWork(
                listOf(
                    survey(
                        date = yesterday,
                        deadlineAt = now - 60 * 60 * 1000L
                    )
                ),
                now
            )
        )
    }

    @Test
    fun `пройденный опрос не требует напоминания`() {
        assertFalse(
            ReminderSurveyGate.hasWork(
                listOf(survey(today, status = "COMPLETED")),
                now
            )
        )
    }

    @Test
    fun `заброшенный опрос не требует напоминания`() {
        assertFalse(
            ReminderSurveyGate.hasWork(
                listOf(
                    survey(
                        date = yesterday,
                        statusCode = "abandoned",
                        deadlineAt = now - 60 * 60 * 1000L
                    )
                ),
                now
            )
        )
    }

    @Test
    fun `опрос на будущую дату не считается текущим`() {
        assertFalse(
            ReminderSurveyGate.hasWork(listOf(survey(tomorrow)), now)
        )
    }

    @Test
    fun `пустой кэш не требует напоминания`() {
        assertFalse(ReminderSurveyGate.hasWork(emptyList(), now))
    }

    // ── Напоминание по конкретному опросу (v251) ────────────────────

    @Test
    fun `напоминание по опросу нужно, когда он ждёт прохождения`() {
        assertTrue(
            ReminderSurveyGate.hasWorkFor(
                surveys = listOf(survey(today, templateId = "template-a")),
                templateId = "template-a",
                now = now
            )
        )
    }

    @Test
    fun `напоминание по опросу не нужно, если он уже пройден`() {
        assertFalse(
            ReminderSurveyGate.hasWorkFor(
                surveys = listOf(
                    survey(today, status = "COMPLETED", templateId = "template-a")
                ),
                templateId = "template-a",
                now = now
            )
        )
    }

    @Test
    fun `другой опрос в кэше не отменяет напоминание`() {
        assertTrue(
            ReminderSurveyGate.hasWorkFor(
                surveys = listOf(
                    survey(today, status = "COMPLETED", templateId = "template-b")
                ),
                templateId = "template-a",
                now = now
            )
        )
    }

    @Test
    fun `пустой кэш не мешает напомнить по опросу`() {
        assertTrue(
            ReminderSurveyGate.hasWorkFor(
                surveys = emptyList(),
                templateId = "template-a",
                now = now
            )
        )
    }
}
