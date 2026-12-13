package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.DayStatsDto
import com.example.healthdiary.feature.statistics.domain.model.DayStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

/**
 * Сетка календаря статистики: месяц, отступ до первого числа и
 * состояния дней. Проверяется на «сегодня» с фиксированными часами,
 * чтобы результат не зависел от дня запуска тестов.
 */
class StatisticsCalendarTest {

    private fun millis(
        year: Int,
        month: Int,
        day: Int
    ): Long = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, 12, 0, 0)
    }.timeInMillis

    @Test
    fun `месяц считается с первого числа по сегодня`() {
        // 24 октября 2026 — суббота.
        val month = StatisticsCalendar.currentMonth(millis(2026, 10, 24))

        assertEquals("2026-10-01", month.fromIso)
        assertEquals("2026-10-24", month.toIso)
        assertEquals("Октябрь 2026", month.title)
    }

    @Test
    fun `пустые клетки ставятся до первого числа по дню недели`() {
        // 1 октября 2026 — четверг: Пн, Вт, Ср пустые.
        assertEquals(
            3,
            StatisticsCalendar.currentMonth(millis(2026, 10, 24)).leadingBlanks
        )

        // 1 июня 2026 — понедельник: отступа нет.
        assertEquals(
            0,
            StatisticsCalendar.currentMonth(millis(2026, 6, 1)).leadingBlanks
        )

        // 1 ноября 2026 — воскресенье: шесть пустых клеток.
        assertEquals(
            6,
            StatisticsCalendar.currentMonth(millis(2026, 11, 1)).leadingBlanks
        )
    }

    @Test
    fun `сегодняшнее число входит в диапазон`() {
        val month = StatisticsCalendar.currentMonth(millis(2026, 10, 1))

        assertEquals("2026-10-01", month.fromIso)
        assertEquals("2026-10-01", month.toIso)
        assertEquals(3, month.leadingBlanks)
    }

    @Test
    fun `дни сортируются по дате и получают число месяца`() {
        val days = StatisticsCalendar.buildDays(
            listOf(
                DayStatsDto(date = "2026-10-03", status = "none"),
                DayStatsDto(date = "2026-10-01", status = "completed"),
                DayStatsDto(date = "2026-10-02", status = "missed")
            )
        )

        assertEquals(listOf("2026-10-01", "2026-10-02", "2026-10-03"), days.map { it.isoDate })
        assertEquals(listOf(1, 2, 3), days.map { it.dayOfMonth })
        assertEquals(
            listOf(DayStatus.COMPLETED, DayStatus.MISSED, DayStatus.NONE),
            days.map { it.status }
        )
    }

    @Test
    fun `все четыре состояния распознаются серверными строками`() {
        assertEquals(DayStatus.COMPLETED, StatisticsCalendar.statusOf("completed"))
        assertEquals(DayStatus.PARTIAL, StatisticsCalendar.statusOf("partial"))
        assertEquals(DayStatus.MISSED, StatisticsCalendar.statusOf("missed"))
        assertEquals(DayStatus.NONE, StatisticsCalendar.statusOf("none"))
    }

    @Test
    fun `неизвестный статус не превращается в пропуск`() {
        // Незнакомое значение от нового сервера не должно пугать
        // пациента красным днём: показываем «нет данных».
        assertEquals(DayStatus.NONE, StatisticsCalendar.statusOf("pending"))
        assertEquals(DayStatus.NONE, StatisticsCalendar.statusOf(""))
        assertEquals(DayStatus.COMPLETED, StatisticsCalendar.statusOf(" COMPLETED "))
    }

    @Test
    fun `битые даты пропускаются, а не сдвигают сетку`() {
        val days = StatisticsCalendar.buildDays(
            listOf(
                DayStatsDto(date = "2026-10-05", status = "completed"),
                DayStatsDto(date = "", status = "completed"),
                DayStatsDto(date = "05.10.2026", status = "completed")
            )
        )

        assertEquals(1, days.size)
        assertEquals("2026-10-05", days.single().isoDate)
    }

    @Test
    fun `число месяца берётся из ISO строки`() {
        assertEquals(1, StatisticsCalendar.dayNumber("2026-10-01"))
        assertEquals(24, StatisticsCalendar.dayNumber("2026-10-24"))
        assertEquals(null, StatisticsCalendar.dayNumber("2026-10"))
        assertEquals(null, StatisticsCalendar.dayNumber("2026-10-00"))

        // Строка другого формата той же длины не должна дать «26-е».
        assertEquals(null, StatisticsCalendar.dayNumber("05.10.2026"))
        assertEquals(null, StatisticsCalendar.dayNumber("2026-13-05"))
    }
}
