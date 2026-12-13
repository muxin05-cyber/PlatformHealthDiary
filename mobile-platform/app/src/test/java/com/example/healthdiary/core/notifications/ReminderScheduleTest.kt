package com.example.healthdiary.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ReminderScheduleTest {

    /**
     * Собирает момент времени в локальной зоне тестовой JVM —
     * так же, как это делает приложение на устройстве.
     */
    private fun moment(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): Long = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

    private fun calendarAt(timestamp: Long): Calendar =
        Calendar.getInstance().apply { timeInMillis = timestamp }

    private val everyDay = setOf(1, 2, 3, 4, 5, 6, 7)
    private val weekdays = setOf(1, 2, 3, 4, 5)

    @Test
    fun `напоминание срабатывает сегодня, если время ещё не прошло`() {
        // 21 октября 2026, 10:00 — напоминание на 20:00.
        val now = moment(2026, 10, 21, 10, 0)

        val trigger = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 20,
            minute = 0,
            days = everyDay
        )

        assertNotNull(trigger)

        val at = calendarAt(trigger!!)

        assertEquals(21, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(20, at.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, at.get(Calendar.MINUTE))
        assertTrue(trigger > now)
    }

    @Test
    fun `напоминание переносится на завтра, если время прошло`() {
        val now = moment(2026, 10, 21, 21, 30)

        val trigger = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 20,
            minute = 0,
            days = everyDay
        )!!

        val at = calendarAt(trigger)

        assertEquals(22, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(20, at.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `по будням напоминание не попадает на выходные`() {
        // 24 октября 2026 — суббота.
        val saturday = moment(2026, 10, 24, 10, 0)

        assertEquals(
            Calendar.SATURDAY,
            calendarAt(saturday).get(Calendar.DAY_OF_WEEK)
        )

        val trigger = ReminderSchedule.nextTriggerAt(
            now = saturday,
            hour = 9,
            minute = 0,
            days = weekdays
        )!!

        assertEquals(
            Calendar.MONDAY,
            calendarAt(trigger).get(Calendar.DAY_OF_WEEK)
        )
        assertTrue(trigger > saturday)
    }

    @Test
    fun `выбран только один день в неделю`() {
        val now = moment(2026, 10, 21, 10, 0)
        val currentWeekday = calendarAt(now).get(Calendar.DAY_OF_WEEK)

        val isoDay = when (currentWeekday) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }

        // Время уже прошло (9:00 при 10:00), значит следующий раз —
        // ровно через неделю в тот же день.
        val trigger = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 9,
            minute = 0,
            days = setOf(isoDay)
        )!!

        assertEquals(currentWeekday, calendarAt(trigger).get(Calendar.DAY_OF_WEEK))
        assertTrue(trigger - now <= 7L * 24 * 60 * 60 * 1000)
        assertTrue(trigger > now)
    }

    @Test
    fun `без выбранных дней расписание не строится`() {
        assertNull(
            ReminderSchedule.nextTriggerAt(
                now = moment(2026, 10, 21, 10, 0),
                hour = 20,
                minute = 0,
                days = emptySet()
            )
        )
    }

    @Test
    fun `время напоминания разбирается корректно`() {
        assertEquals(20 to 0, ReminderSchedule.parseTime("20:00"))
        assertEquals(9 to 5, ReminderSchedule.parseTime("09:05"))
        assertEquals(0 to 0, ReminderSchedule.parseTime("00:00"))
        assertEquals(23 to 59, ReminderSchedule.parseTime("23:59"))
    }

    @Test
    fun `некорректное время отклоняется`() {
        assertNull(ReminderSchedule.parseTime(""))
        assertNull(ReminderSchedule.parseTime("24:00"))
        assertNull(ReminderSchedule.parseTime("20:60"))
        assertNull(ReminderSchedule.parseTime("8"))
        assertNull(ReminderSchedule.parseTime("вечером"))
    }

    @Test
    fun `время форматируется с ведущими нулями`() {
        assertEquals("08:05", ReminderSchedule.formatTime(8, 5))
        assertEquals("20:00", ReminderSchedule.formatTime(20, 0))
    }

    // ── День срабатывания (проверка на стороне получателя) ─────────

    @Test
    fun `день срабатывания сверяется с расписанием пациента`() {

        // 24 октября 2026 — суббота.
        val saturday = moment(2026, 10, 24, 20, 0)

        assertEquals(
            Calendar.SATURDAY,
            calendarAt(saturday).get(Calendar.DAY_OF_WEEK)
        )

        // По будням в субботу напоминание не показываем: будильник мог
        // сместиться системой, а напоминание — «за пятницу».
        assertFalse(ReminderSchedule.isScheduledDay(saturday, weekdays))
        assertTrue(ReminderSchedule.isScheduledDay(saturday, setOf(6)))
        assertTrue(ReminderSchedule.isScheduledDay(saturday, everyDay))
    }

    @Test
    fun `без выбранных дней срабатывание не считается нужным`() {

        assertFalse(
            ReminderSchedule.isScheduledDay(
                now = moment(2026, 10, 21, 20, 0),
                days = emptySet()
            )
        )
    }

    @Test
    fun `время ровно в момент напоминания уже считается прошедшим`() {

        /*
         * Будильник срабатывает примерно в 20:00:00, и пересчёт
         * расписания не должен ставить тот же момент снова — иначе
         * напоминание повторялось бы в цикле.
         */
        val now = moment(2026, 10, 21, 20, 0)

        val trigger = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 20,
            minute = 0,
            days = everyDay
        )!!

        assertTrue("следующее напоминание строго позже", trigger > now)
        assertEquals(22, calendarAt(trigger).get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `напоминание ставится на ближайший день из расписания`() {

        // 25 октября 2026 — воскресенье; выбран только вторник.
        val sunday = moment(2026, 10, 25, 12, 0)

        assertEquals(
            Calendar.SUNDAY,
            calendarAt(sunday).get(Calendar.DAY_OF_WEEK)
        )

        val trigger = ReminderSchedule.nextTriggerAt(
            now = sunday,
            hour = 10,
            minute = 0,
            days = setOf(2)
        )!!

        val at = calendarAt(trigger)

        assertEquals(Calendar.TUESDAY, at.get(Calendar.DAY_OF_WEEK))
        assertEquals(27, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(10, at.get(Calendar.HOUR_OF_DAY))
        assertTrue(trigger - sunday <= 7L * 24 * 60 * 60 * 1000)
    }

    @Test
    fun `два времени в день - два ближайших момента`() {

        val now = moment(2026, 10, 21, 9, 0)

        val morning = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 10,
            minute = 0,
            days = everyDay
        )!!

        val evening = ReminderSchedule.nextTriggerAt(
            now = now,
            hour = 20,
            minute = 0,
            days = everyDay
        )!!

        assertEquals(10, calendarAt(morning).get(Calendar.HOUR_OF_DAY))
        assertEquals(20, calendarAt(evening).get(Calendar.HOUR_OF_DAY))
        assertTrue(morning < evening)
        assertTrue(calendarAt(morning).get(Calendar.DAY_OF_MONTH) == 21)
    }

    // ── Резервная проверка (ReminderDeliveryWorker) ─────────────────

    @Test
    fun `момент сегодняшнего напоминания не зависит от текущего времени`() {

        val now = moment(2026, 10, 21, 23, 40)

        val trigger = ReminderSchedule.triggerAtToday(
            now = now,
            hour = 10,
            minute = 0
        )

        val at = calendarAt(trigger)

        assertEquals(21, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(10, at.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, at.get(Calendar.MINUTE))
        assertTrue(trigger < now)
    }

    @Test
    fun `напоминание актуально в окне и не актуально слишком поздно`() {

        val now = moment(2026, 10, 21, 11, 30)

        assertTrue(
            ReminderSchedule.isDueNow(
                now = now,
                hour = 10,
                minute = 0,
                windowMs = 4L * 60 * 60 * 1000
            )
        )

        // Через шесть часов после выбранного времени показывать
        // напоминание уже поздно.
        assertFalse(
            ReminderSchedule.isDueNow(
                now = now,
                hour = 5,
                minute = 0,
                windowMs = 4L * 60 * 60 * 1000
            )
        )
    }

    @Test
    fun `напоминание не срабатывает раньше выбранного времени`() {

        val now = moment(2026, 10, 21, 9, 59)

        assertFalse(
            ReminderSchedule.isDueNow(
                now = now,
                hour = 10,
                minute = 0,
                windowMs = 4L * 60 * 60 * 1000
            )
        )
    }

    @Test
    fun `нулевое окно не делает напоминание актуальным`() {

        val now = moment(2026, 10, 21, 10, 0)

        assertFalse(
            ReminderSchedule.isDueNow(
                now = now,
                hour = 10,
                minute = 0,
                windowMs = 0L
            )
        )
    }

    @Test
    fun `пересборка ровно в момент напоминания не переносит слот на завтра`() {

        val now = moment(2026, 10, 21, 10, 0)

        val trigger = ReminderSchedule.nextTriggerAt(
            now = now + 3_000L,
            hour = 10,
            minute = 0,
            days = everyDay,
            toleranceMs = 5_000L
        )!!

        val at = calendarAt(trigger)

        assertEquals(21, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(10, at.get(Calendar.HOUR_OF_DAY))
    }}

