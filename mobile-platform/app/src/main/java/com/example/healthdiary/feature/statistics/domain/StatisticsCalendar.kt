package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.dto.DayStatsDto
import com.example.healthdiary.feature.statistics.domain.model.DayInfo
import com.example.healthdiary.feature.statistics.domain.model.DayStatus

/**
 * Сетка календаря статистики: «месяц по сегодняшний день».
 *
 * Логика вынесена из ViewModel в чистые функции, чтобы её можно было
 * проверить юнит-тестами без Android: сервер присылает состояния дней,
 * а расположение чисел в неделях и количество пустых клеток до первого
 * числа считаются здесь.
 *
 * Показываем именно текущий месяц с 1-го числа по сегодня: будущее
 * статистикой ещё не является, а прошлые месяцы сервер посчитает по
 * запросу — за это отвечает диапазон дат, а не форма календаря.
 */
object StatisticsCalendar {

    /** Подписи дней недели для шапки сетки, начиная с понедельника. */
    val weekDayLabels: List<String> =
        listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

    /**
     * Диапазон запроса и параметры сетки.
     *
     * @param fromIso       первое число месяца
     * @param toIso         сегодня
     * @param title         «Октябрь 2026»
     * @param leadingBlanks пустых клеток перед первым числом (Пн = 0)
     */
    data class MonthRange(
        val fromIso: String,
        val toIso: String,
        val title: String,
        val leadingBlanks: Int
    )

    /**
     * Текущий месяц по «сегодня».
     *
     * `todayMillis` передаётся явно, чтобы тест не зависел от
     * системных часов.
     */
    fun currentMonth(todayMillis: Long = System.currentTimeMillis()): MonthRange {

        val todayIso = DateFormats.todayIso(todayMillis)

        /*
         * Первое число того же месяца: ISO-строка фиксированной длины,
         * поэтому её достаточно обрезать, а не разбирать календарь.
         */
        val firstIso = todayIso.substring(0, 8) + "01"

        return MonthRange(
            fromIso = firstIso,
            toIso = todayIso,
            title = DateFormats.monthTitle(firstIso),
            leadingBlanks = DateFormats.weekdayIndex(firstIso) ?: 0
        )
    }

    /**
     * Дни для сетки из ответа сервера.
     *
     * Дни вне диапазона отбрасываются, порядок — по дате. Ответ сервера
     * уже содержит каждую дату диапазона, поэтому «дыр» в сетке не
     * бывает: отсутствие данных сервер отдаёт как `none`, а не пропуском.
     */
    fun buildDays(days: List<DayStatsDto>): List<DayInfo> =
        days.asSequence()
            .filter { it.date.isNotBlank() }
            .sortedBy { it.date }
            .mapNotNull { day ->
                val dayOfMonth = dayNumber(day.date) ?: return@mapNotNull null

                DayInfo(
                    isoDate = day.date,
                    dayOfMonth = dayOfMonth,
                    status = statusOf(day.status)
                )
            }
            .toList()

    /** Состояние дня из строки сервера. Неизвестное значение — «нет данных». */
    fun statusOf(status: String): DayStatus = when (status.trim().lowercase()) {
        "completed" -> DayStatus.COMPLETED
        "partial" -> DayStatus.PARTIAL
        "missed" -> DayStatus.MISSED
        else -> DayStatus.NONE
    }

    /**
     * Число месяца из ISO-даты (`2026-10-07` → 7).
     *
     * Формат проверяется посимвольно, а не только по длине: строка
     * `05.10.2026` тоже длиной 10, и без проверки разделителей она
     * дала бы «26-е число» — день, которого в месяце нет.
     */
    fun dayNumber(iso: String): Int? {

        if (iso.length != 10 || iso[4] != '-' || iso[7] != '-') {
            return null
        }

        val year = iso.substring(0, 4).toIntOrNull() ?: return null
        val month = iso.substring(5, 7).toIntOrNull() ?: return null
        val day = iso.substring(8, 10).toIntOrNull() ?: return null

        if (year < 1900 || month !in 1..12 || day !in 1..31) {
            return null
        }

        return day
    }
}
