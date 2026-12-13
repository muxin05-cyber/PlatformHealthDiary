package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.feature.statistics.domain.model.DayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Месяцы статистики (v288).
 *
 * Новая возможность экрана — переключение периода «‹ месяц ›»: раньше
 * сводка, карточки и календарь считались за всё время, а месяц задавал
 * только сетку календаря. Здесь фиксируются правила, которые видит
 * пациент: какие месяцы предлагаются, где границы листания, что
 * показывает пустой месяц и сколько дней в сетке.
 */
class StatisticsMonthsTest {

    private fun record(
        date: String,
        templateId: String? = "tpl-1",
        completed: Boolean = true
    ) = SurveyProgressRecord(
        surveyId = "run-$date-$templateId",
        templateId = templateId,
        title = "Дневник давления",
        category = "Кардиология",
        typeLabel = "Ежедневный опрос",
        dateIso = date,
        startedAt = null,
        completed = completed,
        startedButNotFinished = false,
        questionsTotal = 10,
        questionsAnswered = if (completed) 10 else 0,
        attempted = true
    )

    // ── Модель месяца ───────────────────────────────────────────────

    @Test
    fun `месяц из ISO-даты`() {

        val month = requireNotNull(StatisticsMonth.of("2026-11-05"))

        assertEquals(2026, month.year)
        assertEquals(11, month.month)
        assertEquals("2026-11", month.key)
        assertEquals("Ноябрь 2026", month.title)
        assertEquals("2026-11-01", month.fromIso)
        assertEquals("2026-11-30", month.lastDayIso)
        assertEquals(30, month.dayCount)
    }

    @Test
    fun `мусор вместо даты не превращается в месяц`() {

        assertNull(StatisticsMonth.of(null))
        assertNull(StatisticsMonth.of(""))
        assertNull(StatisticsMonth.of("05.11.2026"))
        assertNull(StatisticsMonth.of("2026-13-01"))
        assertNull(StatisticsMonth.of("2026-00-01"))
        assertNull(StatisticsMonth.of("0001-01-01"))
        assertNull(StatisticsMonth.of(2026, 13))
    }

    @Test
    fun `дни месяца - високосный февраль и короткие месяцы`() {

        assertEquals(31, requireNotNull(StatisticsMonth.of(2026, 1)).dayCount)
        assertEquals(28, requireNotNull(StatisticsMonth.of(2026, 2)).dayCount)
        assertEquals(29, requireNotNull(StatisticsMonth.of(2028, 2)).dayCount)
        assertEquals(29, requireNotNull(StatisticsMonth.of(2000, 2)).dayCount)

        /* 2100 — не високосный: правило «каждый сотый год» важнее «каждый четвёртый». */
        assertEquals(28, requireNotNull(StatisticsMonth.of(2100, 2)).dayCount)

        assertEquals(30, requireNotNull(StatisticsMonth.of(2026, 4)).dayCount)
        assertEquals(31, requireNotNull(StatisticsMonth.of(2026, 12)).dayCount)
    }

    @Test
    fun `соседние месяцы переходят через год`() {

        val january = requireNotNull(StatisticsMonth.of(2026, 1))
        val december = requireNotNull(StatisticsMonth.of(2026, 12))

        assertEquals("2025-12", january.previous().key)
        assertEquals("2026-02", january.next().key)
        assertEquals("2026-11", december.previous().key)
        assertEquals("2027-01", december.next().key)
    }

    @Test
    fun `месяцы сравниваются по году и месяцу`() {

        val october = requireNotNull(StatisticsMonth.of(2026, 10))
        val november = requireNotNull(StatisticsMonth.of(2026, 11))
        val december2025 = requireNotNull(StatisticsMonth.of(2025, 12))

        assertTrue(october < november)
        assertTrue(december2025 < october)
        assertTrue(november > december2025)
    }

    @Test
    fun `прохождение относится к своему месяцу`() {

        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        assertTrue(november.contains("2026-11-01"))
        assertTrue(november.contains("2026-11-30"))
        assertFalse(november.contains("2026-12-01"))
        assertFalse(november.contains("2026-10-31"))
        assertFalse(november.contains(""))
        assertFalse(november.contains(null))
    }

    // ── Список месяцев с данными ────────────────────────────────────

    @Test
    fun `месяцы с данными - без повторов, новые сверху`() {

        val months = monthsWithData(
            listOf(
                "2026-09-10",
                "2026-11-05",
                "2026-10-20",
                "2026-11-06",
                null,
                "",
                "05.11.2026"
            )
        )

        assertEquals(
            listOf("2026-11", "2026-10", "2026-09"),
            months.map { it.key }
        )
    }

    @Test
    fun `моменты с временем относятся к месяцу по дате устройства`() {

        /* Полдень UTC — тот же день в любом часовом поясе. */
        assertEquals(
            listOf("2026-11", "2026-10"),
            monthsWithData(
                listOf("2026-10-20T12:00:00Z", "2026-11-05T12:00:00Z")
            ).map { it.key }
        )
    }

    @Test
    fun `без дат список месяцев пуст`() {

        assertTrue(monthsWithData(emptyList()).isEmpty())
        assertTrue(monthsWithData(listOf(null, "")).isEmpty())
    }

    // ── Границы листания ───────────────────────────────────────────

    @Test
    fun `назад листается до самого раннего месяца с данными`() {

        val earliest = requireNotNull(StatisticsMonth.of(2026, 9))
        val october = requireNotNull(StatisticsMonth.of(2026, 10))

        assertEquals(
            "2026-09",
            previousMonthOrNull(october, earliest)?.key
        )

        /* Самый ранний месяц — дальше назад некуда. */
        assertNull(previousMonthOrNull(earliest, earliest))

        /* Данных нет вовсе — листать нечего. */
        assertNull(previousMonthOrNull(october, null))
    }

    @Test
    fun `вперёд листается до текущего месяца`() {

        val today = requireNotNull(StatisticsMonth.of(2026, 11))
        val october = requireNotNull(StatisticsMonth.of(2026, 10))

        assertEquals("2026-11", nextMonthOrNull(october, today)?.key)

        /* В будущее статистики нет. */
        assertNull(nextMonthOrNull(today, today))
        assertNull(nextMonthOrNull(today, null))
    }

    // ── Рамки месяца для календаря ─────────────────────────────────

    @Test
    fun `текущий месяц - рамки целиком, включая будущие дни`() {

        val month = requireNotNull(StatisticsMonth.of("2026-11-05"))

        val range = monthRange(month, todayIso = "2026-11-05")

        /* v289: месяц показывается полностью, а не обрезается по сегодня. */
        assertEquals("2026-11-01", range.fromIso)
        assertEquals("2026-11-30", range.toIso)
        assertEquals("Ноябрь 2026", range.title)
    }

    @Test
    fun `прошлый месяц - рамки целиком`() {

        val month = requireNotNull(StatisticsMonth.of("2026-10-20"))

        val range = monthRange(month, todayIso = "2026-11-05")

        assertEquals("2026-10-01", range.fromIso)
        assertEquals("2026-10-31", range.toIso)
    }

    @Test
    fun `битая дата сегодня не ломает рамки`() {

        val month = requireNotNull(StatisticsMonth.of("2026-11-05"))

        val range = monthRange(month, todayIso = "")

        assertEquals("2026-11-30", range.toIso)
    }

    // ── Статистика за выбранный месяц ──────────────────────────────

    @Test
    fun `сводка считается за выбранный месяц, а не за всё время`() {

        val records = listOf(
            record("2026-10-05"),
            record("2026-10-06"),
            record("2026-11-04")
        )

        val october = requireNotNull(StatisticsMonth.of(2026, 10))
        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        val inOctober = buildMonthStatistics(records, october, todayIso = "2026-11-05")

        assertEquals(2, inOctober.totalSubmissions)
        assertEquals(2, inOctober.completedSubmissions)
        assertEquals("Октябрь 2026", inOctober.monthTitle)

        val inNovember = buildMonthStatistics(records, november, todayIso = "2026-11-05")

        assertEquals(1, inNovember.totalSubmissions)
        assertEquals("Ноябрь 2026", inNovember.monthTitle)
    }

    @Test
    fun `пустой месяц - данных нет, но календарь месяца строится`() {

        val records = listOf(
            record("2026-09-10"),
            record("2026-11-04")
        )

        val october = requireNotNull(StatisticsMonth.of(2026, 10))

        val statistics = buildMonthStatistics(records, october, todayIso = "2026-11-05")

        /* Пустое состояние «За этот месяц прохождений нет». */
        assertFalse(statistics.hasData)
        assertEquals(0, statistics.totalSubmissions)
        assertTrue(statistics.cards.isEmpty())
        assertEquals("Октябрь 2026", statistics.monthTitle)

        /* Сетка месяца на месте: пациент видит, за какой период пусто. */
        assertEquals(31, statistics.days.size)
        assertEquals("2026-10-01", statistics.days.first().isoDate)
        assertEquals("2026-10-31", statistics.days.last().isoDate)
    }

    @Test
    fun `календарь прошлого месяца строится целиком`() {

        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        val statistics = buildMonthStatistics(
            records = listOf(record("2026-11-02")),
            month = november,
            todayIso = "2026-12-20"
        )

        assertEquals(30, statistics.days.size)
        assertEquals("2026-11-30", statistics.days.last().isoDate)
    }

    @Test
    fun `календарь текущего месяца строится целиком, будущие дни без данных`() {

        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        val statistics = buildMonthStatistics(
            records = listOf(record("2026-11-02")),
            month = november,
            todayIso = "2026-11-05"
        )

        /* v289: весь месяц — 30 дней, а не «по сегодня». */
        assertEquals(30, statistics.days.size)
        assertEquals("2026-11-30", statistics.days.last().isoDate)

        /* День после сегодняшнего — «нет данных», а не «пропущен». */
        val future = statistics.days.first { day -> day.isoDate == "2026-11-20" }
        assertEquals(DayStatus.NONE, future.status)
    }

    @Test
    fun `дни до сегодняшнего без прохождений остаются без данных`() {

        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        val statistics = buildMonthStatistics(
            records = emptyList(),
            month = november,
            todayIso = "2026-11-05"
        )

        assertEquals(30, statistics.days.size)
        assertTrue(statistics.days.all { day -> day.status == DayStatus.NONE })
        assertFalse(statistics.hasData)
    }

    @Test
    fun `прохождения других месяцев в календарь не попадают`() {

        val november = requireNotNull(StatisticsMonth.of(2026, 11))

        val statistics = buildMonthStatistics(
            records = listOf(
                record("2026-10-31"),
                record("2026-11-01"),
                record("2026-12-01")
            ),
            month = november,
            todayIso = "2026-12-20"
        )

        assertEquals(1, statistics.totalSubmissions)
        assertTrue(statistics.days.all { day -> day.isoDate.startsWith("2026-11-") })
    }

    // ── Список месяцев для выбора (v289) ───────────────────────────

    @Test
    fun `список месяцев - весь диапазон от раннего до текущего`() {

        val earliest = requireNotNull(StatisticsMonth.of(2026, 9))
        val today = requireNotNull(StatisticsMonth.of(2026, 11))

        val months = monthList(earliest = earliest, latest = today)

        /* Новые сверху: текущий месяц — первым, самый ранний — последним. */
        assertEquals(
            listOf("2026-11", "2026-10", "2026-09"),
            months.map { month -> month.key }
        )
    }

    @Test
    fun `список месяцев - пустой месяц между непустыми тоже доступен`() {

        /*
         * Дефект до v289: в списке были только месяцы с прохождениями,
         * и октябрь (перерыв) нельзя было открыть — он выглядел
         * пропавшим.
         */
        val months = monthList(
            earliest = requireNotNull(StatisticsMonth.of(2026, 9)),
            latest = requireNotNull(StatisticsMonth.of(2026, 11))
        )

        assertTrue(months.any { month -> month.key == "2026-10" })
    }

    @Test
    fun `список месяцев - без данных остаётся текущий месяц`() {

        val today = requireNotNull(StatisticsMonth.of(2026, 11))

        assertEquals(
            listOf("2026-11"),
            monthList(earliest = null, latest = today).map { month -> month.key }
        )

        /* Нет и текущего — пустой список, а не выдуманный период. */
        assertTrue(monthList(earliest = null, latest = null).isEmpty())
    }

    @Test
    fun `список месяцев - переход через Новый год`() {

        val months = monthList(
            earliest = requireNotNull(StatisticsMonth.of(2025, 11)),
            latest = requireNotNull(StatisticsMonth.of(2026, 2))
        )

        assertEquals(
            listOf("2026-02", "2026-01", "2025-12", "2025-11"),
            months.map { month -> month.key }
        )
    }
}
