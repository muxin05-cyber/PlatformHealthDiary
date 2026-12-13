package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Подбор прохождения для опроса из «Моих опросов».
 *
 * С v179 сервер отдаёт `templateId` и в опросе, и в прохождении, поэтому
 * основной путь — точное совпадение шаблона; категория и число вопросов
 * больше не решают. Тесты фиксируют это, а также fallback для старого
 * сервера (без `templateId`) и для строк кэша, сохранённых до обновления:
 * подбор идёт по моменту начала, категории и числу вопросов. Отдельно
 * проверяется «не угадываем»: прохождение другого шаблона не подставляется,
 * вместо этого `null`.
 */
class SurveyInstancePickerTest {

    private fun candidate(
        id: String,
        templateId: String? = null,
        category: String = "Неврология",
        questionsTotal: Int = 3,
        statusCode: String? = "active",
        status: String = "PENDING",
        date: String = "2026-10-26",
        startedAt: String? = "2026-10-26T17:00:00Z"
    ) = SurveyInstanceCandidate(
        id = id,
        templateId = templateId,
        category = category,
        questionsTotal = questionsTotal,
        statusCode = statusCode,
        status = status,
        date = date,
        startedAt = startedAt
    )

    @Test
    fun exactTemplateIdBeatsCategoryAndQuestionCount() {

        /*
         * Два опроса одной категории и с одинаковым числом вопросов —
         * старое ограничение выбирало «свежее» прохождение и открывало
         * не тот опрос. Точный templateId решает однозначно.
         */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "same-category-newer",
                    templateId = "template-b",
                    date = "2026-10-26",
                    startedAt = "2026-10-26T17:00:00Z"
                ),
                candidate(
                    id = "wanted-template",
                    templateId = "template-a",
                    date = "2026-10-20",
                    startedAt = "2026-10-20T09:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a"
        )

        assertEquals("wanted-template", picked?.id)
    }

    @Test
    fun exactTemplateIdIgnoresChangedQuestionCountAndCategory() {

        /* Перепубликация версии меняет число вопросов — это тот же опрос. */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "republished",
                    templateId = "template-a",
                    category = "Сон",
                    questionsTotal = 12
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a"
        )

        assertEquals("republished", picked?.id)
    }

    @Test
    fun exactTemplateStillUsesStartMomentToPickTheRun() {

        /* У опроса несколько прохождений: момент начала выбирает нужное. */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "newer-run",
                    templateId = "template-a",
                    date = "2026-10-26",
                    startedAt = "2026-10-26T17:00:00Z"
                ),
                candidate(
                    id = "run-from-mine",
                    templateId = "template-a",
                    date = "2026-10-25",
                    startedAt = "2026-10-25T17:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = "2026-10-25T17:00:00Z",
            preferCompleted = false,
            templateId = "template-a"
        )

        assertEquals("run-from-mine", picked?.id)
    }

    @Test
    fun foreignTemplateIsNeverPicked() {

        /*
         * Опрос есть в «Моих опросах», но его прохождения на устройстве нет:
         * подставить прохождение другого шаблона с той же категорией —
         * значит открыть пациенту чужой опрос.
         */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(id = "other-template", templateId = "template-b"),
                candidate(id = "other-template-2", templateId = "template-b", category = "Сон")
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a"
        )

        assertNull(picked)
    }

    @Test
    fun oldServerWithoutTemplateIdUsesHeuristics() {

        /* Сервер v176–v178 не присылает templateId нигде — как раньше. */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(id = "yesterday", date = "2026-10-25"),
                candidate(id = "today", date = "2026-10-26")
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertEquals("today", picked?.id)
    }

    @Test
    fun runCachedBeforeUpdateIsStillFound() {

        /*
         * Строка кэша без templateId (закэширована до обновления приложения)
         * остаётся кандидатом: иначе старые прохождения «пропали» бы.
         */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(id = "cached-before-v179", templateId = null, category = "Неврология"),
                candidate(id = "other-template", templateId = "template-b")
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a"
        )

        assertEquals("cached-before-v179", picked?.id)
    }

    @Test
    fun exactStartMomentWins() {

        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(id = "other-day", startedAt = "2026-10-27T17:00:00Z"),
                candidate(id = "same-moment", startedAt = "2026-10-25T17:00:00Z")
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = "2026-10-25T17:00:00Z",
            preferCompleted = false
        )

        assertEquals("same-moment", picked?.id)
    }

    @Test
    fun fractionsOfSecondDoNotBreakTheMatch() {

        val picked = pickSurveyInstance(
            candidates = listOf(candidate(id = "fraction", startedAt = "2026-10-25T17:00:00.000Z")),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = "2026-10-25T17:00:00Z",
            preferCompleted = false
        )

        assertEquals("fraction", picked?.id)
    }

    @Test
    fun activePrefersLatestUnfinished() {

        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(id = "yesterday", date = "2026-10-25"),
                candidate(id = "today", date = "2026-10-26"),
                candidate(
                    id = "finished",
                    date = "2026-10-26",
                    statusCode = "completed",
                    status = "COMPLETED"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertEquals("today", picked?.id)
    }

    @Test
    fun activeFallsBackToCompletedWhenNothingIsOpen() {

        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "done",
                    statusCode = "completed",
                    status = "COMPLETED"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertEquals("done", picked?.id)
    }

    @Test
    fun completedPrefersLatestCompletedRun() {

        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "older",
                    date = "2026-10-20",
                    statusCode = "completed",
                    status = "COMPLETED"
                ),
                candidate(
                    id = "newer",
                    date = "2026-10-24",
                    statusCode = "completed",
                    status = "COMPLETED"
                ),
                candidate(id = "pending", date = "2026-10-26")
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = true
        )

        assertEquals("newer", picked?.id)
    }

    @Test
    fun abandnedIsNotPickedAsLastResort() {

        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "abandoned",
                    statusCode = "abandoned",
                    status = "PENDING"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertNull(picked)
    }

    @Test
    fun otherCategoryIsNeverPicked() {

        val picked = pickSurveyInstance(
            candidates = listOf(candidate(id = "cardiology", category = "Кардиология")),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertNull(picked)
    }

    @Test
    fun otherQuestionCountIsNeverPicked() {

        val picked = pickSurveyInstance(
            candidates = listOf(candidate(id = "long", questionsTotal = 12)),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertNull(picked)
    }

    @Test
    fun blankCategoryAndZeroQuestionsSkipFilters() {

        val picked = pickSurveyInstance(
            candidates = listOf(candidate(id = "any", category = "Кардиология", questionsTotal = 7)),
            category = "",
            questionsTotal = 0,
            lastStartedAt = null,
            preferCompleted = false
        )

        assertEquals("any", picked?.id)
    }

    @Test
    fun sameMoment_comparesOnlyKnownMoments() {

        assertTrue(sameMoment("2026-10-25T17:00:00Z", "2026-10-25T17:00:00.123Z"))
        assertFalse(sameMoment("2026-10-25T17:00:00Z", "2026-10-25T17:00:01Z"))
        assertFalse(sameMoment(null, "2026-10-25T17:00:00Z"))
        assertFalse(sameMoment("2026-10-25T17:00:00Z", null))
        assertFalse(sameMoment("", ""))
    }

    // ── Будущие даты (v258) ─────────────────────────────────────────

    @Test
    fun todayWinsOverFutureInstance() {

        /*
         * Кэш держит прохождения на 3 дня вперёд. Раньше «самое свежее
         * по дате» открывало карточку 25 ноября, когда сегодня 22-е, —
         * опрос выглядел назначенным дважды.
         */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "today",
                    templateId = "template-a",
                    date = "2026-11-22",
                    startedAt = "2026-11-22T09:00:00Z"
                ),
                candidate(
                    id = "future",
                    templateId = "template-a",
                    date = "2026-11-25",
                    startedAt = "2026-11-25T09:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a",
            todayIso = "2026-11-22"
        )

        assertEquals("today", picked?.id)
    }

    @Test
    fun futureInstanceStaysFallbackWhenNothingElse() {

        /* Опрос назначен на завтра: «не готово» хуже, чем открыть его. */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "future",
                    templateId = "template-a",
                    date = "2026-11-25",
                    startedAt = "2026-11-25T09:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a",
            todayIso = "2026-11-22"
        )

        assertEquals("future", picked?.id)
    }

    @Test
    fun withoutTodayFilterFutureStaysPickable() {

        /* Прежнее поведение без даты — чтобы старые вызовы не менялись. */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "future",
                    templateId = "template-a",
                    date = "2026-11-25",
                    startedAt = "2026-11-25T09:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = false,
            templateId = "template-a"
        )

        assertEquals("future", picked?.id)
    }

    @Test
    fun completedInstanceOfTodayIsNotHiddenByFutureOne() {

        /*
         * Просмотр завершённого: сегодняшний уже пройден, а будущий не
         * дошёл — показываем сегодняшний, а не «опроса нет».
         */
        val picked = pickSurveyInstance(
            candidates = listOf(
                candidate(
                    id = "today-done",
                    templateId = "template-a",
                    statusCode = "completed",
                    status = "COMPLETED",
                    date = "2026-11-22",
                    startedAt = "2026-11-22T09:00:00Z"
                ),
                candidate(
                    id = "future",
                    templateId = "template-a",
                    date = "2026-11-25",
                    startedAt = "2026-11-25T09:00:00Z"
                )
            ),
            category = "Неврология",
            questionsTotal = 3,
            lastStartedAt = null,
            preferCompleted = true,
            templateId = "template-a",
            todayIso = "2026-11-22"
        )

        assertEquals("today-done", picked?.id)
    }
}
