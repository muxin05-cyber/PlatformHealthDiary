package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.feature.statistics.domain.model.DayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Офлайн-статистика: агрегация считается из локального кэша
 * прохождений, а не из ответа сервера.
 *
 * Здесь проверяется то, что видит пациент: карточки опросов
 * (а не категорий), факт по вопросам вместо процента заполненности
 * (v261: «Отвечено 12 из 14 вопросов»), последняя дата и общий
 * календарь месяца. Ошибка в этих числах — ложь о состоянии пациента,
 * поэтому тест фиксирует правила из [buildOfflineStatistics].
 */
class OfflineStatisticsTest {

    private val month = StatisticsCalendar.currentMonth(millis(2026, 10, 24))

    private fun millis(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }.timeInMillis

    private fun record(
        id: String,
        date: String,
        templateId: String? = "tpl-1",
        title: String? = "Дневник давления",
        category: String = "Кардиология",
        typeLabel: String = "Ежедневный опрос",
        startedAt: String? = null,
        completed: Boolean = false,
        startedButNotFinished: Boolean = false,
        questionsTotal: Int = 10,
        questionsAnswered: Int = 0,
        attempted: Boolean = true
    ) = SurveyProgressRecord(
        surveyId = id,
        templateId = templateId,
        title = title,
        category = category,
        typeLabel = typeLabel,
        dateIso = date,
        startedAt = startedAt,
        completed = completed,
        startedButNotFinished = startedButNotFinished,
        questionsTotal = questionsTotal,
        questionsAnswered = questionsAnswered,
        attempted = attempted
    )

    // ── Карточки ─────────────────────────────────────────────────────

    @Test
    fun `несколько опросов одной категории не сливаются в одну карточку`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(
                    id = "a",
                    date = "2026-10-20",
                    templateId = "tpl-1",
                    title = "Дневник давления"
                ),
                record(
                    id = "b",
                    date = "2026-10-21",
                    templateId = "tpl-2",
                    title = "Шкала тревоги"
                )
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(2, stats.cards.size)
        assertEquals(
            listOf("Шкала тревоги", "Дневник давления"),
            stats.cards.map { it.title }
        )
    }

    @Test
    fun `строка без шаблона группируется по категории`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", templateId = null, title = null),
                record(id = "b", date = "2026-10-21", templateId = null, title = null)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(1, stats.cards.size)
        /* Названия нет — подписью становится категория. */
        assertEquals("Кардиология", stats.cards.single().title)
        assertEquals(2, stats.cards.single().totalCount)
        assertEquals("category:Кардиология", stats.cards.single().key)
    }

    @Test
    fun `название приходит из title а категория становится подписью`() {

        val stats = buildOfflineStatistics(
            records = listOf(record(id = "a", date = "2026-10-20")),
            month = month,
            todayIso = "2026-10-24"
        )

        val card = stats.cards.single()

        assertEquals("Дневник давления", card.title)
        assertEquals("Кардиология", card.subtitle)
    }

    @Test
    fun `без названия подписью становится тип опроса`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(
                    id = "a",
                    date = "2026-10-20",
                    title = null,
                    category = "Неврология"
                )
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        val card = stats.cards.single()

        assertEquals("Неврология", card.title)
        assertEquals("Ежедневный опрос", card.subtitle)
    }

    @Test
    fun `счётчики, прогресс и статус карточки`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", completed = true, questionsAnswered = 10),
                record(id = "b", date = "2026-10-21", completed = true, questionsAnswered = 10),
                record(
                    id = "c",
                    date = "2026-10-22",
                    startedButNotFinished = true,
                    questionsAnswered = 5
                )
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        val card = stats.cards.single()

        assertEquals(2, card.completedCount)
        assertEquals(3, card.totalCount)
        assertEquals(66, card.progressPercent)
        assertEquals("Завершено 2 из 3", card.statusLabel)

        assertEquals(3, stats.totalSubmissions)
        assertEquals(2, stats.completedSubmissions)
        assertEquals("2026-10-22", stats.lastDateIso)
    }

    @Test
    fun `все прохождения завершены - статус Все пройдены`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", completed = true),
                record(id = "b", date = "2026-10-21", completed = true)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals("Все пройдены", stats.cards.single().statusLabel)
        assertEquals(100, stats.cards.single().progressPercent)
    }

    @Test
    fun `ни одного завершённого - карточка честно говорит о незавершённых`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20"),
                record(id = "b", date = "2026-10-21")
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals("Есть незавершённые", stats.cards.single().statusLabel)
        assertEquals(0, stats.cards.single().progressPercent)
    }

    @Test
    fun `вместо процента заполненности показывается факт по вопросам`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", questionsAnswered = 10),
                record(id = "b", date = "2026-10-21", questionsAnswered = 5),
                record(id = "c", date = "2026-10-22", questionsAnswered = 0)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        /*
         * v261: метрики «процент заполненности» больше нет — 10 + 5 + 0
         * ответов из 30 вопросов читается как факт.
         */
        assertEquals(15, stats.answers.answeredTotal)
        assertEquals(30, stats.answers.questionsTotal)
        assertEquals("Отвечено 15 из 30 вопросов", stats.answers.label)

        assertEquals(
            "Отвечено 15 из 30 вопросов",
            stats.cards.single().answersLabel
        )
    }

    @Test
    fun `опрос без вопросов не даёт выдуманного процента`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", questionsTotal = 0, questionsAnswered = 0),
                record(id = "b", date = "2026-10-21", questionsAnswered = 5)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        /* Вопросы известны только у второй попытки: 5 из 10. */
        assertEquals(5, stats.answers.answeredTotal)
        assertEquals(10, stats.answers.questionsTotal)
        assertEquals("Отвечено 5 из 10 вопросов", stats.answers.label)
    }

    @Test
    fun `отвеченных больше, чем вопросов - факт не врёт`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", questionsTotal = 4, questionsAnswered = 9)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        /*
         * Битый кэш: ответов больше, чем вопросов. «Отвечено 4 из 4» —
         * честная граница, а не «9 из 4» и не «225%».
         */
        assertEquals("Отвечено 4 из 4 вопроса", stats.answers.label)
    }

    @Test
    fun `без известных вопросов пишем что данных нет`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", questionsTotal = 0)
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals("нет данных о вопросах", stats.answers.label)
        assertEquals("нет данных о вопросах", stats.cards.single().answersLabel)
    }

    @Test
    fun `карточки сортируются по последней дате`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-05", templateId = "tpl-1", title = "Старый"),
                record(id = "b", date = "2026-10-21", templateId = "tpl-2", title = "Свежий")
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(listOf("Свежий", "Старый"), stats.cards.map { it.title })
        assertEquals("2026-10-21", stats.cards.first().lastDateIso)
    }

    // ── Будущее и мусор ─────────────────────────────────────────────

    @Test
    fun `будущие прохождения в статистику не входят`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20", completed = true),
                /* Предзагрузка: опрос ещё не наступил. */
                record(id = "b", date = "2026-10-26", templateId = "tpl-2")
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(1, stats.cards.size)
        assertEquals(1, stats.totalSubmissions)
        assertEquals(
            listOf(DayStatus.COMPLETED),
            stats.days.filter { it.status != DayStatus.NONE }.map { it.status }
        )
    }

    @Test
    fun `битые даты пропускаются`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-20"),
                record(id = "b", date = "20.10.2026"),
                record(id = "c", date = "")
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(1, stats.totalSubmissions)
    }

    // ── Календарь ───────────────────────────────────────────────────

    @Test
    fun `календарь агрегирует дни по всем опросам`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-01", templateId = "tpl-1", completed = true),
                record(
                    id = "b",
                    date = "2026-10-02",
                    templateId = "tpl-2",
                    startedButNotFinished = true
                ),
                record(id = "c", date = "2026-10-03", templateId = "tpl-1")
            ),
            month = month,
            todayIso = "2026-10-04"
        )

        val byDate = stats.days.associate { it.isoDate to it.status }

        assertEquals(DayStatus.COMPLETED, byDate["2026-10-01"])
        assertEquals(DayStatus.PARTIAL, byDate["2026-10-02"])
        /* Прохождение было, день прошёл, ничего не начато. */
        assertEquals(DayStatus.MISSED, byDate["2026-10-03"])
        /* Сегодняшний день без данных — не «пропущен». */
        assertEquals(DayStatus.NONE, byDate["2026-10-04"])

        assertEquals("Октябрь 2026", stats.monthTitle)
        assertEquals(3, stats.leadingBlanks)
        /* Сетка — с 1-го числа по сегодня включительно. */
        assertEquals(4, stats.days.size)
        assertEquals(listOf(1, 2, 3, 4), stats.days.map { it.dayOfMonth })
    }

    @Test
    fun `день с завершённым и незавершённым считается пройденным`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(id = "a", date = "2026-10-02", templateId = "tpl-1", completed = true),
                record(id = "b", date = "2026-10-02", templateId = "tpl-2")
            ),
            month = month,
            todayIso = "2026-10-04"
        )

        val day = stats.days.single { it.isoDate == "2026-10-02" }

        assertEquals(DayStatus.COMPLETED, day.status)
    }

    @Test
    fun `сегодняшнее незавершённое прохождение - частично, а не пропущено`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(
                    id = "a",
                    date = "2026-10-24",
                    startedButNotFinished = true,
                    questionsAnswered = 3
                )
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(
            DayStatus.PARTIAL,
            stats.days.single { it.isoDate == "2026-10-24" }.status
        )
    }

    @Test
    fun `дни без сохранённых прохождений не красятся как пропущенные`() {

        val stats = buildOfflineStatistics(
            records = listOf(record(id = "a", date = "2026-10-24", completed = true)),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(
            DayStatus.NONE,
            stats.days.single { it.isoDate == "2026-10-20" }.status
        )
    }

    // ── Пустое состояние ────────────────────────────────────────────

    @Test
    fun `без прохождений данных нет, но календарь месяца строится`() {

        val stats = buildOfflineStatistics(
            records = emptyList(),
            month = month,
            todayIso = "2026-10-24"
        )

        assertFalse(stats.hasData)
        assertTrue(stats.cards.isEmpty())
        assertNull(stats.lastDateIso)
        assertEquals(0, stats.answers.answeredTotal)
        assertEquals(0, stats.answers.questionsTotal)
        assertEquals("нет данных о вопросах", stats.answers.label)
        assertEquals(24, stats.days.size)
        assertTrue(stats.days.all { it.status == DayStatus.NONE })
    }

    @Test
    fun `сегодня вне месяца - календарь не строится`() {

        val stats = buildOfflineStatistics(
            records = listOf(record(id = "a", date = "2026-10-20")),
            month = month,
            todayIso = "2026-11-02"
        )

        assertTrue(stats.days.isEmpty())
        /* Прохождение за прошлый месяц при этом не теряется. */
        assertEquals(1, stats.totalSubmissions)
    }

    @Test
    fun `предзагруженный неоткрытый слот не считается прохождением`() {

        val stats = buildOfflineStatistics(
            records = listOf(
                record(
                    id = "slot",
                    date = "2026-10-24",
                    templateId = "tpl-1",
                    attempted = false
                ),
                record(
                    id = "passed",
                    date = "2026-10-23",
                    templateId = "tpl-2",
                    title = "Шкала тревоги",
                    completed = true,
                    attempted = true
                )
            ),
            month = month,
            todayIso = "2026-10-24"
        )

        assertEquals(1, stats.totalSubmissions)
        assertEquals(1, stats.completedSubmissions)
        assertEquals(1, stats.cards.size)
        assertEquals(1, stats.cards.first().totalCount)
    }}

