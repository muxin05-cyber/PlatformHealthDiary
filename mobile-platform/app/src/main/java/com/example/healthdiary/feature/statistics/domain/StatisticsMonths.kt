package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.core.util.DateFormats
import java.util.Locale

/**
 * Месяц статистики (v288): год и номер месяца 1…12.
 *
 * Зачем отдельный тип, а не `Calendar`/строка: экрану нужны три вещи
 * сразу — подпись («Ноябрь 2026»), границы месяца для запроса и
 * агрегации и сравнение для стрелок «‹ ›». Всё это чистые функции без
 * Android, поэтому правила проверяются юнит-тестами
 * (`StatisticsMonthsTest`), в том числе переход через Новый год и
 * високосный февраль.
 *
 * Сравнение — по году и месяцу (реализует [Comparable]), поэтому
 * «следующий» и «предыдущий» считаются без обращения к системным часам.
 */
data class StatisticsMonth(val year: Int, val month: Int) : Comparable<StatisticsMonth> {

    /** Ключ месяца `2026-11` — префикс ISO-даты этого месяца. */
    val key: String
        get() = String.format(Locale.US, "%04d-%02d", year, month)

    /** Подпись «Ноябрь 2026» — та же, что у календаря статистики. */
    val title: String
        get() = DateFormats.monthTitle(fromIso)

    /** Первое число месяца в ISO: `2026-11-01`. */
    val fromIso: String
        get() = "$key-01"

    /** Сколько дней в месяце (с учётом високосного года). */
    val dayCount: Int
        get() = daysInMonth()

    /** Последнее число месяца в ISO: `2026-11-30`. */
    val lastDayIso: String
        get() = "$key-${dayCount.toString().padStart(2, '0')}"

    /** Прохождение этого месяца: `2026-11-05` → `true`. */
    fun contains(iso: String?): Boolean {

        val value = iso?.trim().orEmpty()

        if (value.length != ISO_DATE_LENGTH) return false

        return value.startsWith("$key-")
    }

    /** Предыдущий месяц; у января — декабрь прошлого года. */
    fun previous(): StatisticsMonth =
        if (month <= 1) StatisticsMonth(year - 1, MONTHS_IN_YEAR) else StatisticsMonth(year, month - 1)

    /** Следующий месяц; у декабря — январь следующего года. */
    fun next(): StatisticsMonth =
        if (month >= MONTHS_IN_YEAR) StatisticsMonth(year + 1, 1) else StatisticsMonth(year, month + 1)

    override fun compareTo(other: StatisticsMonth): Int =
        compareValuesBy(this, other, { it.year }, { it.month })

    /** Дней в месяце: без `Calendar`, чтобы правило было проверяемым. */
    fun daysInMonth(): Int = when (month) {
        2 -> if (isLeapYear(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    companion object {

        /** Сколько месяцев в году. */
        const val MONTHS_IN_YEAR = 12

        /** Длина ISO-даты `yyyy-MM-dd`. */
        private const val ISO_DATE_LENGTH = 10

        /**
         * Месяц по ISO-дате `2026-11-05`.
         *
         * Строку разбираем сами (длина и разделители), а не через
         * `SimpleDateFormat`: нужны только год и номер месяца, а битая
         * дата должна давать `null`, а не «январь 1970».
         */
        fun of(iso: String?): StatisticsMonth? {

            val value = iso?.trim().orEmpty()

            if (value.length != ISO_DATE_LENGTH || value[4] != '-' || value[7] != '-') {
                return null
            }

            val year = value.substring(0, 4).toIntOrNull() ?: return null
            val month = value.substring(5, 7).toIntOrNull() ?: return null

            if (year < MIN_YEAR) return null

            return of(year, month)
        }

        /** Месяц по году и номеру; невалидный номер даёт `null`. */
        fun of(year: Int, month: Int): StatisticsMonth? {

            if (year < MIN_YEAR) return null
            if (month !in 1..MONTHS_IN_YEAR) return null

            return StatisticsMonth(year, month)
        }

        /** Месяц, в котором лежит «сегодня». */
        fun current(todayIso: String): StatisticsMonth? = of(todayIso)

        /** Високосный год по григорианскому правилу. */
        fun isLeapYear(year: Int): Boolean =
            (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

        /** Нижняя граница разумных годов: мусор в данных не «месяц». */
        private const val MIN_YEAR = 1900
    }
}

/**
 * Месяц, в котором случилось прохождение (ISO-дата или момент).
 *
 * Момент (`2026-11-05T17:00:00Z`) переводится в дату устройства — так же,
 * как подписи истории: пациент живёт в своём часовом поясе, и
 * прохождение в 23:30 UTC для него может быть уже следующим днём.
 */
fun monthOfIso(iso: String?): StatisticsMonth? {

    val value = iso?.trim().orEmpty()

    if (value.isEmpty()) return null

    if (value.length == DateFormats.ISO_PATTERN.length) {
        return StatisticsMonth.of(value)
    }

    val millis = historyEpochMillis(value) ?: return null

    return StatisticsMonth.of(DateFormats.isoOf(millis))
}

/**
 * Месяцы, в которых есть прохождения: новые сверху, без повторов.
 *
 * Принимает любые даты и моменты (локальные прохождения, история с
 * сервера): битые и пустые значения пропускаются, а не превращаются в
 * «январь 1970».
 */
fun monthsWithData(dates: List<String?>): List<StatisticsMonth> =
    dates.asSequence()
        .mapNotNull(::monthOfIso)
        .distinct()
        .sortedDescending()
        .toList()

/**
 * Рамки месяца для календаря и агрегации.
 *
 * `toIso` — **последнее** число месяца, в том числе для текущего: месяц
 * показывается целиком (v289). До этой правки сетка текущего месяца
 * обрывалась на сегодняшнем дне, и пациент видел «неполный месяц»:
 * спросить «а что дальше» было невозможно, а сам календарь выглядел
 * обрезанным посреди недели.
 *
 * Будущие дни — не ошибка и не «просрочено»: состояния у них нет, и
 * [dayStatus] отдаёт им «нет данных» (`DayStatus.NONE`). Прошедшие дни
 * без прохождений тоже остаются «нет данных»: назначений сервера на
 * устройстве может не быть вовсе.
 *
 * @param todayIso «сегодня» ISO-датой. Параметр сохранён в сигнатуре:
 *        правила состояния дней пользуются им, а не границей месяца.
 */
fun monthRange(
    month: StatisticsMonth,
    @Suppress("UNUSED_PARAMETER") todayIso: String
): StatisticsCalendar.MonthRange {

    return StatisticsCalendar.MonthRange(
        fromIso = month.fromIso,
        toIso = month.lastDayIso,
        title = month.title,
        leadingBlanks = DateFormats.weekdayIndex(month.fromIso) ?: 0
    )
}

/**
 * Месяцы для списка выбора периода: от [earliest] до [latest] включительно,
 * новые сверху (v289).
 *
 * Отличие от [monthsWithData]: там **только** месяцы с прохождениями, а
 * здесь — весь диапазон. Пациент должен иметь возможность открыть и
 * пустой месяц между двумя непустыми (отпуск, перерыв): раньше его
 * нельзя было выбрать из списка, только доехать стрелками, и он читался
 * как отсутствующий.
 *
 * Границы — как у стрелок (`previousMonthOrNull`/`nextMonthOrNull`):
 * самый ранний месяц с данными … текущий месяц. Пустая или
 * неопределённая граница даёт ровно [latest].
 */
fun monthList(
    earliest: StatisticsMonth?,
    latest: StatisticsMonth?
): List<StatisticsMonth> {

    val last = latest ?: return emptyList()

    val first = earliest?.takeIf { it <= last } ?: last

    val months = mutableListOf<StatisticsMonth>()

    var cursor = last

    /* Ограничение по числу итераций: битые границы не должны крутиться. */
    while (cursor >= first && months.size < MAX_MONTHS_IN_LIST) {
        months += cursor
        cursor = cursor.previous()
    }

    return months
}

/**
 * Предел списка месяцев: 20 лет истории.
 *
 * Список открывается выпадающим меню, а оно не ленивое: при битых данных
 * (`year = 1900` и раньше) диапазон мог бы дать 1500 строк. Реальная
 * история приложения — единицы лет, поэтому ограничение не отсекает
 * ничего осмысленного, но защищает экран.
 */
private const val MAX_MONTHS_IN_LIST = 240

/**
 * Предыдущий месяц для стрелки «‹» — или `null`, если дальше данных нет.
 *
 * Нижняя граница — самый ранний месяц с прохождениями: листать пустое
 * бесконечно незачем, пустое состояние видно и так (месяц без данных
 * внутри диапазона, например разрыв между январем и мартом).
 */
fun previousMonthOrNull(
    selected: StatisticsMonth,
    earliest: StatisticsMonth?
): StatisticsMonth? {

    if (earliest == null) return null

    val previous = selected.previous()

    return previous.takeIf { it >= earliest }
}

/**
 * Следующий месяц для стрелки «›» — или `null`, если дальше будущее.
 *
 * Верхняя граница — текущий месяц: статистики за будущее не бывает.
 */
fun nextMonthOrNull(
    selected: StatisticsMonth,
    today: StatisticsMonth?
): StatisticsMonth? {

    if (today == null) return null

    val next = selected.next()

    return next.takeIf { it <= today }
}
