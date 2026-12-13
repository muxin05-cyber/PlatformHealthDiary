package com.example.healthdiary.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class DateFormatsTest {

    @Test
    fun `дата в ISO форматируется в человеческий вид`() {
        assertEquals("05.02.2026", DateFormats.isoToDisplay("2026-02-05"))
        assertEquals("31.01.2026", DateFormats.isoToDisplay("2026-01-31"))
    }

    @Test
    fun `dd MM yyyy приводится к ISO`() {
        assertEquals("2026-02-05", DateFormats.normalizeToIso("05.02.2026"))
        assertEquals("2026-12-31", DateFormats.normalizeToIso("31.12.2026"))
    }

    @Test
    fun `ISO остаётся ISO`() {
        assertEquals("2026-02-05", DateFormats.normalizeToIso("2026-02-05"))
    }

    @Test
    fun `мусор заменяется запасной датой`() {
        val fallback = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.MARCH, 7, 12, 0)
        }.timeInMillis

        assertEquals(
            "2026-03-07",
            DateFormats.normalizeToIso("не дата", fallback)
        )
    }

    @Test
    fun `ISO сортируется как строка в правильном порядке`() {
        val dates = listOf("2026-02-05", "2026-01-31", "2026-01-02")
            .sorted()

        assertEquals(
            listOf("2026-01-02", "2026-01-31", "2026-02-05"),
            dates
        )
    }

    @Test
    fun `конец дня находится в последней секунде`() {
        val end = DateFormats.endOfDayMillis("2026-02-05")!!

        val calendar = Calendar.getInstance().apply { timeInMillis = end }

        assertEquals(5, calendar.get(Calendar.DAY_OF_MONTH))
        assertEquals(23, calendar.get(Calendar.HOUR_OF_DAY))
        assertEquals(59, calendar.get(Calendar.MINUTE))
        assertEquals(999, calendar.get(Calendar.MILLISECOND))
    }

    @Test
    fun `сравнение дат по строке работает`() {
        assertTrue(DateFormats.isSameOrBefore("2026-01-31", "2026-02-05"))
        assertTrue(DateFormats.isSameOrBefore("2026-02-05", "2026-02-05"))
        assertTrue(!DateFormats.isSameOrBefore("2026-02-06", "2026-02-05"))
    }

    @Test
    fun `сдвиг на дни переходит через границу месяца и года`() {
        // Предзагрузка опросов запрашивает диапазон «сегодня … +3»:
        // на границе месяца строка даты должна остаться корректной.
        assertEquals("2026-03-02", DateFormats.plusDaysIso("2026-02-27", 3))
        assertEquals("2026-01-01", DateFormats.plusDaysIso("2025-12-31", 1))
        assertEquals("2025-12-31", DateFormats.plusDaysIso("2026-01-01", -1))
        assertEquals("2026-02-05", DateFormats.plusDaysIso("2026-02-05", 0))
    }

    @Test
    fun `время начала прохождения выводится как ЧЧ ММ`() {
        // Сервер отдаёт момент в UTC: 06:00Z — это 09:00 по Москве,
        // поэтому сравниваем результат в зоне устройства.
        val expected = SimpleDateFormat("HH:mm", Locale.US)
            .format(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse("2026-10-24T06:00:00Z")!!)

        assertEquals(expected, DateFormats.timeOfIso("2026-10-24T06:00:00Z"))
        assertEquals(expected, DateFormats.timeOfIso("2026-10-24T09:00:00+03:00"))
        assertEquals(expected, DateFormats.timeOfIso("2026-10-24T06:00:00.123456Z"))
    }

    @Test
    fun `без startedAt время не выводится`() {
        assertEquals(null, DateFormats.timeOfIso(null))
        assertEquals(null, DateFormats.timeOfIso(""))
        assertEquals(null, DateFormats.timeOfIso("2026-10-24"))
        assertEquals(null, DateFormats.timeOfIso("не дата"))
    }

    @Test
    fun `название месяца русское независимо от локали устройства`() {
        assertEquals("Октябрь 2026", DateFormats.monthTitle("2026-10-01"))
        assertEquals("Январь 2027", DateFormats.monthTitle("2027-01-15"))
        assertEquals("Декабрь 2026", DateFormats.monthTitle("2026-12-31"))

        // Мусор возвращается как есть: подпись не должна врать.
        assertEquals("не дата", DateFormats.monthTitle("не дата"))
    }

    @Test
    fun `день недели считается от понедельника`() {
        // 1 июня 2026 — понедельник; 25 октября 2026 — воскресенье.
        assertEquals(0, DateFormats.weekdayIndex("2026-06-01"))
        assertEquals(3, DateFormats.weekdayIndex("2026-10-01"))
        assertEquals(6, DateFormats.weekdayIndex("2026-10-25"))
        assertEquals(null, DateFormats.weekdayIndex("не дата"))
    }

    @Test
    fun `дата и время прохождения форматируются компактно`() {

        /*
         * Пояс устройства в тестах неизвестен, поэтому проверяется
         * только формат «dd.MM, HH:mm»: он не зависит от часового
         * пояса, а конкретное время — уже забота пользователя.
         */
        val formatted = DateFormats.dateTimeOfIso("2026-10-25T17:00:00Z")

        assertTrue(
            "неожиданный формат: $formatted",
            Regex("""\d{2}\.\d{2}, \d{2}:\d{2}""").matches(formatted.orEmpty())
        )

        val withFraction = DateFormats.dateTimeOfIso("2026-10-25T17:00:00.123456Z")
        assertTrue(Regex("""\d{2}\.\d{2}, \d{2}:\d{2}""").matches(withFraction.orEmpty()))
    }

    @Test
    fun `момент из ISO переводится в миллисекунды`() {

        /*
         * История Советчика: сервер отдаёт timeCreation с долями
         * секунды и смещением. Сравниваем с эталоном, разобранным
         * тем же способом и в UTC, — зона устройства не важна.
         */
        val expected = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse("2026-11-06T09:00:00Z")!!.time

        assertEquals(expected, DateFormats.epochMillisOfIso("2026-11-06T09:00:00Z"))
        assertEquals(expected, DateFormats.epochMillisOfIso("2026-11-06T12:00:00+03:00"))
        assertEquals(expected, DateFormats.epochMillisOfIso("2026-11-06T12:00:00.123456+03:00"))
        assertEquals(expected, DateFormats.epochMillisOfIso("2026-11-06T09:00:00.000Z"))
    }

    @Test
    fun `момент без секунд и с отрицательным смещением разбирается`() {

        /*
         * Сервер форматирует момент через ISO_OFFSET_DATE_TIME и опускает
         * секунды: «2026-10-24T09:00+03:00». Раньше epochMillisOfIso
         * требовал «HH:mm:ss» и молча отбрасывал такие сообщения
         * Советчика. Все три варианта — один момент 06:00Z.
         */
        val expected = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.parse("2026-10-24T06:00:00Z")!!.time

        assertEquals(expected, DateFormats.epochMillisOfIso("2026-10-24T09:00+03:00"))
        assertEquals(expected, DateFormats.epochMillisOfIso("2026-10-24T03:00-03:00"))
        assertEquals(expected, DateFormats.epochMillisOfIso("2026-10-24T06:00Z"))
    }

    @Test
    fun `нераспознанный момент не превращается в ноль`() {

        // Ноль — это 1970 год: сообщение встало бы в начало истории.
        assertEquals(null, DateFormats.epochMillisOfIso(null))
        assertEquals(null, DateFormats.epochMillisOfIso(""))
        assertEquals(null, DateFormats.epochMillisOfIso("2026-11-06"))
        assertEquals(null, DateFormats.epochMillisOfIso("не дата"))
    }

    @Test
    fun `без момента прохождения дата не выводится`() {

        assertEquals(null, DateFormats.dateTimeOfIso(null))
        assertEquals(null, DateFormats.dateTimeOfIso(""))
        assertEquals(null, DateFormats.dateTimeOfIso("2026-10-25"))
        assertEquals(null, DateFormats.dateTimeOfIso("не дата"))
    }

    @Test
    fun `дата без времени нужна для первого прохождения`() {

        /*
         * Пояс устройства неизвестен, поэтому ожидаемое значение
         * считается тем же способом: UTC-момент в зоне устройства.
         */
        val expected = SimpleDateFormat("dd.MM.yyyy", Locale.US)
            .format(SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse("2026-11-05T12:00:00Z")!!)

        assertEquals(expected, DateFormats.dateOfIso("2026-11-05T12:00:00Z"))
        assertEquals(expected, DateFormats.dateOfIso("2026-11-05T15:00:00+03:00"))
        assertEquals(expected, DateFormats.dateOfIso("2026-11-05T12:00:00.123456Z"))
    }

    @Test
    fun `без момента дата без времени не выводится`() {

        assertEquals(null, DateFormats.dateOfIso(null))
        assertEquals(null, DateFormats.dateOfIso(""))
        assertEquals(null, DateFormats.dateOfIso("2026-11-05"))
        assertEquals(null, DateFormats.dateOfIso("не дата"))
    }

    @Test
    fun `момент ответа форматируется и разбирается обратно`() {

        /*
         * `answeredAt` ответа уходит на сервер строкой с миллисекундами
         * и смещением зоны. Раньше формат был собственным в
         * `RemoteAnswerUploader`, и разойтись с разбором моментов мог
         * незаметно. Теперь это один формат: то, что отформатировали,
         * обязано разобраться обратно в тот же момент.
         */
        val moment = 1_792_821_600_000L // 2026-10-24T06:00:00Z

        val formatted = DateFormats.isoInstant(moment)

        assertTrue(
            "неожиданный формат: $formatted",
            Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}[+-]\d{2}:\d{2}""")
                .matches(formatted)
        )

        assertEquals(moment, DateFormats.epochMillisOfIso(formatted))
    }

    @Test
    fun `сегодняшняя дата берётся из подменяемых часов`() {

        // Без подмены часов этот тест зависел бы от даты запуска.
        AppClock.override(FixedClock(1_792_821_600_000L))

        try {
            assertEquals("2026-10-24", DateFormats.todayIso())
        } finally {
            AppClock.reset()
        }

        assertTrue(DateFormats.todayIso().length == 10)
    }
}