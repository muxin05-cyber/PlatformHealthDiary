package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Цепочка восстановления после системных событий.
 *
 * Жалоба «в некоторые дни уведомление не приходит» чаще всего означает
 * одно: расписание потерялось (перезагрузка, обновление APK, смена
 * времени) и не было собрано заново, пока пациент не открыл
 * приложение. Здесь проверяется, что для каждого события план содержит
 * именно нужные шаги — и что после загрузки их ровно по одному, без
 * дублей.
 */
class BackgroundChainTest {

    private val now = 1_000_000_000_000L

    // ── Разбор действий ─────────────────────────────────────────────

    @Test
    fun `действия манифеста узнаются`() {
        assertEquals(
            BackgroundChain.Event.BOOT,
            BackgroundChain.eventOf("android.intent.action.BOOT_COMPLETED")
        )

        assertEquals(
            BackgroundChain.Event.PACKAGE_REPLACED,
            BackgroundChain.eventOf("android.intent.action.MY_PACKAGE_REPLACED")
        )

        assertEquals(
            BackgroundChain.Event.TIME_CHANGED,
            BackgroundChain.eventOf("android.intent.action.TIME_SET")
        )

        assertEquals(
            BackgroundChain.Event.TIMEZONE_CHANGED,
            BackgroundChain.eventOf("android.intent.action.TIMEZONE_CHANGED")
        )

        assertEquals(
            BackgroundChain.Event.EXACT_ALARM_PERMISSION,
            BackgroundChain.eventOf(
                "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
            )
        )

        assertEquals(
            BackgroundChain.Event.USER_PRESENT,
            BackgroundChain.eventOf("android.intent.action.USER_PRESENT")
        )
    }

    @Test
    fun `чужое и пустое действие ничего не делает`() {
        assertEquals(BackgroundChain.Event.IGNORED, BackgroundChain.eventOf(null))
        assertEquals(
            BackgroundChain.Event.IGNORED,
            BackgroundChain.eventOf("android.intent.action.SCREEN_OFF")
        )

        assertFalse(
            BackgroundChain.plan(
                event = BackgroundChain.Event.IGNORED,
                now = now,
                lastAutomaticCheckAt = 0L
            ).needsWork
        )
    }

    // ── После загрузки ──────────────────────────────────────────────

    @Test
    fun `после загрузки собирается всё и ровно по одному разу`() {
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.BOOT,
            now = now,
            lastAutomaticCheckAt = now
        )

        assertTrue(plan.refreshReminders)
        assertTrue(plan.restoreAssignmentReminders)
        assertTrue(plan.armAlarms)
        assertFalse(plan.repairAlarms)
        assertTrue(plan.immediateCheck)

        /*
         * Проверка одна, и ставится она задачей WorkManager: сеть может
         * появиться позже, а получатель обязан завершиться быстро.
         */
        assertEquals(AssignmentCheckSource.WORKER, plan.checkSource)
    }

    @Test
    fun `после обновления приложения цепочка та же, что после загрузки`() {
        val boot = BackgroundChain.plan(
            event = BackgroundChain.Event.BOOT,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        val replaced = BackgroundChain.plan(
            event = BackgroundChain.Event.PACKAGE_REPLACED,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        assertEquals(boot, replaced)
    }

    @Test
    fun `план загрузки не зависит от момента - дублей не будет`() {
        /*
         * Прошивка, присылающая BOOT_COMPLETED дважды, второй
         * будильник не создаст: план один и тот же, а постановка
         * идемпотентна (PendingIntent с тем же request-code и
         * data-URI заменяет прежний будильник).
         */
        val first = BackgroundChain.plan(
            event = BackgroundChain.Event.BOOT,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        val second = BackgroundChain.plan(
            event = BackgroundChain.Event.BOOT,
            now = now + 5_000L,
            lastAutomaticCheckAt = 0L
        )

        assertEquals(first.armAlarms, second.armAlarms)
        assertEquals(first.repairAlarms, second.repairAlarms)
        assertEquals(first.immediateCheck, second.immediateCheck)
    }

    // ── Смена времени и часового пояса ──────────────────────────────

    @Test
    fun `смена времени пересобирает расписание, но не запускает проверку`() {
        listOf(
            BackgroundChain.Event.TIME_CHANGED,
            BackgroundChain.Event.TIMEZONE_CHANGED
        ).forEach { event ->

            val plan = BackgroundChain.plan(
                event = event,
                now = now,
                lastAutomaticCheckAt = 0L
            )

            assertTrue("${event}: расписание напоминаний", plan.refreshReminders)
            assertFalse("${event}: звенья цепочки", plan.restoreAssignmentReminders)
            assertTrue("${event}: будильники", plan.armAlarms)
            assertFalse("${event}: проверка не нужна", plan.immediateCheck)
            assertNull(plan.checkSource)
        }
    }

    @Test
    fun `выдача разрешения на точные будильники переставляет будильники`() {
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.EXACT_ALARM_PERMISSION,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        assertTrue(plan.refreshReminders)
        assertTrue(plan.armAlarms)
        assertFalse(plan.immediateCheck)
    }

    // ── Разблокировка ───────────────────────────────────────────────

    @Test
    fun `разблокировка ставит одну проверку`() {
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.USER_PRESENT,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        assertTrue(plan.immediateCheck)
        assertEquals(AssignmentCheckSource.UNLOCK, plan.checkSource)
        assertTrue(plan.repairAlarms)
    }

    @Test
    fun `разблокировка не пересобирает расписание напоминаний`() {
        /*
         * Экран разблокируют десятки раз в день: пересборка всех
         * будильников на каждый раз — лишняя работа и риск потерять
         * расписание из-за гонки.
         */
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.USER_PRESENT,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        assertFalse(plan.refreshReminders)
        assertFalse(plan.restoreAssignmentReminders)
    }

    @Test
    fun `разблокировка не переставляет исправные будильники заново`() {
        /*
         * Если бы каждый разблокировка ставила будильник на «сейчас +
         * 15 минут», отсчёт начинался бы с нуля и проверка не наступила
         * бы никогда. Поэтому здесь — только восстановление потерянных.
         */
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.USER_PRESENT,
            now = now,
            lastAutomaticCheckAt = 0L
        )

        assertFalse(plan.armAlarms)
        assertTrue(plan.repairAlarms)
    }

    @Test
    fun `частые разблокировки не дают поток проверок`() {
        val recent = now - 60_000L

        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.USER_PRESENT,
            now = now,
            lastAutomaticCheckAt = recent
        )

        assertFalse(plan.immediateCheck)
        assertNull(plan.checkSource)

        /* Потерянные будильники всё равно восстанавливаются. */
        assertTrue(plan.repairAlarms)
    }

    @Test
    fun `после паузы разблокировка снова проверяет`() {
        val plan = BackgroundChain.plan(
            event = BackgroundChain.Event.USER_PRESENT,
            now = now,
            lastAutomaticCheckAt = now - DailyMorningPlan.UNLOCK_INTERVAL_MS - 1L
        )

        assertTrue(plan.immediateCheck)
        assertEquals(AssignmentCheckSource.UNLOCK, plan.checkSource)
    }

    // ── Восстановление потерянного будильника ───────────────────────

    @Test
    fun `исправный будильник восстановлению не подлежит`() {
        assertFalse(
            DailyMorningPlan.isAlarmOverdue(storedAt = now + 60_000L, now = now)
        )
    }

    @Test
    fun `просроченный или отсутствующий будильник ставится заново`() {
        assertTrue(
            DailyMorningPlan.isAlarmOverdue(storedAt = now - 1L, now = now)
        )

        assertTrue(
            DailyMorningPlan.isAlarmOverdue(storedAt = 0L, now = now)
        )
    }
}
