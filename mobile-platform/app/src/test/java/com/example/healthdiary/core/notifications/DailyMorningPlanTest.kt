package com.example.healthdiary.core.notifications

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ежедневный утренний будильник и проверка при разблокировке.
 *
 * Проверяется то, из-за чего «в некоторые дни уведомление не приходит»:
 * окно всегда в будущем (иначе будильник срабатывал бы сразу и
 * зацикливался), окно остаётся утром после перевода часов, постановка
 * идемпотентна (дублей нет), без сессии будильник не ставится вовсе, а
 * разблокировка не превращается в поток запросов.
 */
class DailyMorningPlanTest {

    private val moscow: TimeZone = TimeZone.getTimeZone("Europe/Moscow")

    private fun localMillis(
        zone: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int = 0
    ): Long = Calendar.getInstance(zone).apply {
        clear()
        set(year, month - 1, day, hour, minute, 0)
    }.timeInMillis

    private fun hourOf(at: Long, zone: TimeZone): Int =
        Calendar.getInstance(zone).apply { timeInMillis = at }
            .get(Calendar.HOUR_OF_DAY)

    private fun minuteOf(at: Long, zone: TimeZone): Int =
        Calendar.getInstance(zone).apply { timeInMillis = at }
            .get(Calendar.MINUTE)

    private fun dayOf(at: Long, zone: TimeZone): Int =
        Calendar.getInstance(zone).apply { timeInMillis = at }
            .get(Calendar.DAY_OF_MONTH)

    // ── Когда срабатывает ───────────────────────────────────────────

    @Test
    fun `до восьми утра будильник срабатывает сегодня`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 7, minute = 10)

        val next = DailyMorningPlan.nextMorningAt(now, moscow)

        assertEquals(DailyMorningPlan.MORNING_HOUR, hourOf(next, moscow))
        assertEquals(0, minuteOf(next, moscow))
        assertEquals(24, dayOf(next, moscow))
        assertTrue(next > now)
    }

    @Test
    fun `после восьми утра будильник срабатывает завтра`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 23, minute = 0)

        val next = DailyMorningPlan.nextMorningAt(now, moscow)

        assertEquals(25, dayOf(next, moscow))
        assertEquals(DailyMorningPlan.MORNING_HOUR, hourOf(next, moscow))
    }

    @Test
    fun `ровно в восемь следующий будильник завтра`() {
        /*
         * Иначе наступившее окно поставили бы снова и получили цикл
         * «сработал — сразу же переставил в прошлое».
         */
        val now = localMillis(moscow, 2026, 11, 24, hour = 8, minute = 0)

        val next = DailyMorningPlan.nextMorningAt(now, moscow)

        assertEquals(25, dayOf(next, moscow))
        assertTrue(next > now)
    }

    @Test
    fun `будильник никогда не ставится в прошлое`() {
        val moments = listOf(
            localMillis(moscow, 2026, 11, 24, hour = 0, minute = 0),
            localMillis(moscow, 2026, 11, 24, hour = 8, minute = 0),
            localMillis(moscow, 2026, 11, 24, hour = 8, minute = 1),
            localMillis(moscow, 2026, 11, 24, hour = 12, minute = 30),
            localMillis(moscow, 2026, 12, 31, hour = 23, minute = 59)
        )

        moments.forEach { now ->
            val next = DailyMorningPlan.nextMorningAt(now, moscow)

            assertTrue("$now → $next", next > now)
        }
    }

    @Test
    fun `на границе месяца окно переезжает в следующий месяц`() {
        val now = localMillis(moscow, 2026, 11, 30, hour = 9, minute = 0)

        val next = DailyMorningPlan.nextMorningAt(now, moscow)

        val calendar = Calendar.getInstance(moscow).apply { timeInMillis = next }

        assertEquals(Calendar.DECEMBER, calendar.get(Calendar.MONTH))
        assertEquals(1, calendar.get(Calendar.DAY_OF_MONTH))
        assertEquals(DailyMorningPlan.MORNING_HOUR, calendar.get(Calendar.HOUR_OF_DAY))
    }

    @Test
    fun `перевод часов не сдвигает окно с утра`() {
        /*
         * Berlin: 29 марта 2026 — переход на летнее время, 25 октября —
         * на зимнее. Окно должно остаться в 08:00 местного времени, а
         * не «через 24 часа» (тогда оно уехало бы на 07:00 или 09:00).
         */
        val berlin = TimeZone.getTimeZone("Europe/Berlin")

        val springNow = localMillis(berlin, 2026, 3, 28, hour = 21, minute = 0)
        val autumnNow = localMillis(berlin, 2026, 10, 24, hour = 21, minute = 0)

        listOf(springNow, autumnNow).forEach { now ->
            val next = DailyMorningPlan.nextMorningAt(now, berlin)

            assertEquals(8, hourOf(next, berlin))
            assertEquals(0, minuteOf(next, berlin))
            assertTrue(next > now)
        }
    }

    @Test
    fun `окно наступает не позже суток`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 8, minute = 5)

        val next = DailyMorningPlan.nextMorningAt(now, moscow)

        assertTrue(next - now <= 24L * 60L * 60L * 1000L)
    }

    @Test
    fun `постановка идемпотентна - дублей нет`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 6, minute = 0)

        val first = DailyMorningPlan.nextMorningAt(now, moscow)
        val second = DailyMorningPlan.nextMorningAt(now, moscow)

        /*
         * Повторная постановка (старт приложения, каждая проверка) даёт
         * тот же момент: будильник заменяется, второй не появляется и
         * окно не сдвигается вперёд.
         */
        assertEquals(first, second)
    }

    @Test
    fun `после срабатывания переставляется следующее утро`() {
        /*
         * Главное правило цепочки: получатель ставит завтрашний
         * будильник сразу, до результата проверки. Один пропущенный
         * день не должен обрывать цепочку.
         */
        val fired = localMillis(moscow, 2026, 11, 24, hour = 8, minute = 0)

        val next = DailyMorningPlan.nextMorningAt(fired, moscow)
        val afterNext = DailyMorningPlan.nextMorningAt(next, moscow)

        assertEquals(25, dayOf(next, moscow))
        assertEquals(26, dayOf(afterNext, moscow))

        assertTrue(afterNext > next)
        assertTrue(
            "между срабатываниями ровно сутки",
            afterNext - next in 23L * 60L * 60L * 1000L..25L * 60L * 60L * 1000L
        )
    }

    @Test
    fun `утреннее окно узнаётся по часу`() {
        assertTrue(
            DailyMorningPlan.isMorningWindow(
                localMillis(moscow, 2026, 11, 24, hour = 8, minute = 30),
                moscow
            )
        )

        assertFalse(
            DailyMorningPlan.isMorningWindow(
                localMillis(moscow, 2026, 11, 24, hour = 7, minute = 59),
                moscow
            )
        )

        assertFalse(
            DailyMorningPlan.isMorningWindow(
                localMillis(moscow, 2026, 11, 24, hour = 9, minute = 0),
                moscow
            )
        )
    }

    // ── Ставить ли будильник ────────────────────────────────────────

    @Test
    fun `с аккаунтом и сессией будильник ставится`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 10)

        val at = DailyMorningPlan.plan(
            now = now,
            hasAccount = true,
            hasServerToken = true,
            zone = moscow
        )

        assertNotNull(at)
        assertEquals(DailyMorningPlan.nextMorningAt(now, moscow), at)
    }

    @Test
    fun `без аккаунта или сессии будильник не ставится`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 10)

        assertNull(
            DailyMorningPlan.plan(
                now = now,
                hasAccount = false,
                hasServerToken = true,
                zone = moscow
            )
        )

        assertNull(
            DailyMorningPlan.plan(
                now = now,
                hasAccount = true,
                hasServerToken = false,
                zone = moscow
            )
        )
    }

    // ── Проверка при разблокировке ──────────────────────────────────

    @Test
    fun `первая разблокировка сразу даёт проверку`() {
        assertTrue(DailyMorningPlan.unlockCheckAllowed(now = 1_000_000L, lastCheckAt = 0L))
    }

    @Test
    fun `частые разблокировки не становятся запросами`() {
        val now = 1_000_000_000_000L

        assertFalse(
            DailyMorningPlan.unlockCheckAllowed(
                now = now,
                lastCheckAt = now - 60_000L
            )
        )

        assertFalse(
            DailyMorningPlan.unlockCheckAllowed(
                now = now,
                lastCheckAt = now - DailyMorningPlan.UNLOCK_INTERVAL_MS + 1L
            )
        )
    }

    @Test
    fun `после паузы разблокировка снова проверяет`() {
        val now = 1_000_000_000_000L

        assertTrue(
            DailyMorningPlan.unlockCheckAllowed(
                now = now,
                lastCheckAt = now - DailyMorningPlan.UNLOCK_INTERVAL_MS - 1L
            )
        )
    }

    @Test
    fun `сдвиг часов назад не блокирует проверку`() {
        val now = 1_000_000_000_000L

        assertTrue(
            DailyMorningPlan.unlockCheckAllowed(
                now = now,
                lastCheckAt = now + 60_000L
            )
        )
    }

    @Test
    fun `подпись до утра читается по-русски`() {
        val now = localMillis(moscow, 2026, 11, 24, hour = 7, minute = 0)

        assertEquals("1 ч", DailyMorningPlan.untilMorningLabel(now, moscow))

        val late = localMillis(moscow, 2026, 11, 24, hour = 20, minute = 30)

        assertEquals("11 ч 30 мин", DailyMorningPlan.untilMorningLabel(late, moscow))
    }
}
