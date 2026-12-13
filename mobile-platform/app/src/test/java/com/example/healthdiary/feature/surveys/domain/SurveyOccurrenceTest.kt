package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Прохождения одного опроса: будущие даты, повторы, «одно текущее».
 *
 * Жалоба «опрос назначился дважды: за 22 и 25 ноября, сегодня 22-е»
 * разбирается здесь: кэш держит прохождения на несколько дней вперёд,
 * и клиент показывал будущую карточку рядом с сегодняшней. Тесты
 * фиксируют правила: будущее не показывается раньше времени, один
 * шаблон в один день в одно время — одна карточка, а «несколько раз в
 * день» продолжает работать.
 */
class SurveyOccurrenceTest {

    private fun candidate(
        id: String,
        templateId: String? = "template-a",
        date: String = "2026-11-22",
        startedAt: String? = "2026-11-22T09:00:00Z",
        statusCode: String? = "active",
        status: String = "PENDING"
    ) = SurveyInstanceCandidate(
        id = id,
        templateId = templateId,
        category = "Неврология",
        questionsTotal = 5,
        statusCode = statusCode,
        status = status,
        date = date,
        startedAt = startedAt
    )

    @Test
    fun `прохождение будущего дня определяется по дате`() {

        val future = candidate(id = "future", date = "2026-11-25")
        val today = candidate(id = "today", date = "2026-11-22")

        assertTrue(SurveyOccurrence.isFuture(future, "2026-11-22"))
        assertFalse(SurveyOccurrence.isFuture(today, "2026-11-22"))
    }

    @Test
    fun `без сегодняшней даты фильтр выключен`() {

        val future = candidate(id = "future", date = "2026-11-25")

        assertFalse(SurveyOccurrence.isFuture(future, null))
        assertFalse(SurveyOccurrence.isFuture(future, "  "))
    }

    @Test
    fun `доступные и будущие прохождения разделяются`() {

        val today = candidate(id = "today", date = "2026-11-22")
        val tomorrow = candidate(id = "tomorrow", date = "2026-11-23")
        val later = candidate(id = "later", date = "2026-11-25")

        assertEquals(
            listOf("today"),
            SurveyOccurrence.available(listOf(today, tomorrow, later), "2026-11-22")
                .map { it.id }
        )

        assertEquals(
            listOf("tomorrow", "later"),
            SurveyOccurrence.upcoming(listOf(today, tomorrow, later), "2026-11-22")
                .map { it.id }
        )
    }

    @Test
    fun `повтор одного шаблона в один день и время схлопывается`() {

        /*
         * Сервер отдал одну и ту же карточку дважды (повторный запрос
         * списка): пациент видит «два одинаковых опроса».
         */
        val first = candidate(id = "first")
        val duplicate = candidate(id = "duplicate")

        assertEquals(
            listOf("first"),
            SurveyOccurrence.distinct(listOf(first, duplicate)).map { it.id }
        )
    }

    @Test
    fun `разные времена одного дня — разные прохождения`() {

        /* Режим «несколько раз в день»: 09:00 и 20:00 проходятся отдельно. */
        val morning = candidate(
            id = "morning",
            startedAt = "2026-11-22T09:00:00Z"
        )
        val evening = candidate(
            id = "evening",
            startedAt = "2026-11-22T20:00:00Z"
        )

        assertEquals(
            listOf("morning", "evening"),
            SurveyOccurrence.distinct(listOf(morning, evening)).map { it.id }
        )
    }

    @Test
    fun `разные шаблоны в один день не склеиваются`() {

        val a = candidate(id = "a", templateId = "template-a")
        val b = candidate(id = "b", templateId = "template-b")

        assertEquals(2, SurveyOccurrence.distinct(listOf(a, b)).size)
    }

    @Test
    fun `прохождение без шаблона не склеивается с другим`() {

        /*
         * Старый сервер: `templateId` нет, связи с шаблоном не
         * восстановить — склеивать такие строки нельзя.
         */
        val a = candidate(id = "a", templateId = null)
        val b = candidate(id = "b", templateId = null)

        assertEquals(2, SurveyOccurrence.distinct(listOf(a, b)).size)
    }

    @Test
    fun `текущее прохождение — самое раннее незавершённое из наступивших`() {

        val today = candidate(id = "today", date = "2026-11-22")
        val future = candidate(id = "future", date = "2026-11-25")
        val completed = candidate(
            id = "completed",
            date = "2026-11-21",
            statusCode = "completed",
            status = "COMPLETED"
        )

        val current = SurveyOccurrence.currentPerTemplate(
            candidates = listOf(future, completed, today),
            todayIso = "2026-11-22"
        )

        assertEquals("today", current["template-a"]?.id)
    }

    @Test
    fun `если наступивших дней нет, текущего прохождения нет`() {

        /* Карточка на 25 ноября не становится «текущей» 22-го. */
        val current = SurveyOccurrence.currentPerTemplate(
            candidates = listOf(candidate(id = "future", date = "2026-11-25")),
            todayIso = "2026-11-22"
        )

        assertTrue(current.isEmpty())
    }

    @Test
    fun `завершённые и заброшенные не считаются текущими`() {

        val current = SurveyOccurrence.currentPerTemplate(
            candidates = listOf(
                candidate(
                    id = "done",
                    statusCode = "completed",
                    status = "COMPLETED"
                ),
                candidate(id = "dropped", statusCode = "abandoned")
            ),
            todayIso = "2026-11-22"
        )

        assertTrue(current.isEmpty())
    }

    // ── Возобновлённое прохождение (v289) ──────────────────────────

    @Test
    fun `возобновлённый опрос снова к прохождению`() {

        /*
         * Сценарий дефекта: опрос пройден 21-го, потом возобновлён 22-го.
         * Сервер продолжает отдавать `active = false` (завершённое
         * прохождение у него есть), а «Мои опросы» показывали
         * «Пройден». Локальный кэш знает, что последнее прохождение не
         * закрыто.
         */
        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(
                candidate(
                    id = "done",
                    date = "2026-11-21",
                    statusCode = "completed",
                    status = "COMPLETED"
                ),
                candidate(
                    id = "resumed",
                    date = "2026-11-22",
                    statusCode = "active",
                    status = "PENDING"
                )
            ),
            todayIso = "2026-11-22"
        )

        assertEquals(setOf("template-a"), resumed)
    }

    @Test
    fun `частичное прохождение тоже считается возобновлённым`() {

        /* Сервер отдаёт `partial`: опрос начат и не закончен. */
        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(
                candidate(
                    id = "partial",
                    statusCode = "partial",
                    status = "PENDING"
                )
            ),
            todayIso = "2026-11-22"
        )

        assertEquals(setOf("template-a"), resumed)
    }

    @Test
    fun `старое незакрытое прохождение не делает опрос активным`() {

        /*
         * В кэше месяцами лежат незакрытые слоты, а пациент давно прошёл
         * опрос заново: последнее прохождение завершено — карточка
         * остаётся пройденной.
         */
        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(
                candidate(id = "old-open", date = "2026-09-01"),
                candidate(
                    id = "done",
                    date = "2026-11-20",
                    statusCode = "completed",
                    status = "COMPLETED"
                )
            ),
            todayIso = "2026-11-22"
        )

        assertTrue(resumed.isEmpty())
    }

    @Test
    fun `остановленный опрос не делается активным`() {

        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(
                candidate(
                    id = "dropped",
                    statusCode = "abandoned",
                    status = "PENDING"
                )
            ),
            todayIso = "2026-11-22"
        )

        assertTrue(resumed.isEmpty())
    }

    @Test
    fun `будущее прохождение не делает опрос возобновлённым`() {

        /* Карточка на 25 ноября лежит в кэше заранее — она не «начата». */
        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(
                candidate(
                    id = "done",
                    date = "2026-11-21",
                    statusCode = "completed",
                    status = "COMPLETED"
                ),
                candidate(id = "future", date = "2026-11-25")
            ),
            todayIso = "2026-11-22"
        )

        assertTrue(resumed.isEmpty())
    }

    @Test
    fun `прохождение без шаблона к карточке не привязывается`() {

        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = listOf(candidate(id = "no-template", templateId = null)),
            todayIso = "2026-11-22"
        )

        assertTrue(resumed.isEmpty())
    }
}
