package com.example.healthdiary.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Планирование будильника фоновой проверки назначений.
 *
 * Это тот самый участок, из-за которого «уведомление не пришло»: если
 * следующий будильник не поставить, проверок больше не будет, а
 * выключенный интернет при частых пробуждениях — это разряд батареи.
 * Логика чистая, поэтому проверяется на JVM без Android.
 */
class AssignmentCheckPlanTest {

    private val fifteenMinutes = 15L * 60L * 1000L

    @Test
    fun `интервал проверки — 15 минут, минимум платформы`() {
        assertEquals(15L, AssignmentCheckPlan.INTERVAL_MINUTES)
        assertEquals(fifteenMinutes, AssignmentCheckPlan.INTERVAL_MS)
    }

    @Test
    fun `следующий запуск — через интервал от текущего момента`() {
        val now = 1_000_000L

        assertEquals(
            now + fifteenMinutes,
            AssignmentCheckPlan.nextAlarmAt(now)
        )

        assertEquals(
            now + 60_000L,
            AssignmentCheckPlan.nextAlarmAt(now, intervalMs = 0L)
        )
    }

    @Test
    fun `следующий запуск не попадает в прошлое`() {
        val now = 5_000_000L

        // Отрицательный интервал (ошибка в настройках) не должен давать
        // время в прошлом: такой будильник сработал бы сразу, и
        // получился бы цикл «сработал — поставили в прошлое».
        assertTrue(AssignmentCheckPlan.nextAlarmAt(now, intervalMs = -1L) > now)
    }

    @Test
    fun `при срабатывании с сетью ставится немедленная проверка`() {
        assertEquals(
            AssignmentCheckPlan.AlarmAction.CheckNow,
            AssignmentCheckPlan.onAlarm(now = 10_000L, online = true)
        )
    }

    @Test
    fun `без сети проверка не ставится, только следующий будильник`() {
        val now = 10_000L

        val action = AssignmentCheckPlan.onAlarm(now = now, online = false)

        assertEquals(
            AssignmentCheckPlan.AlarmAction.ArmNext(now + fifteenMinutes),
            action
        )
    }

    @Test
    fun `без аккаунта будильник снимается`() {
        assertEquals(
            AssignmentCheckPlan.AlarmAction.Cancel,
            AssignmentCheckPlan.plan(
                now = 1000L,
                hasAccount = false,
                hasServerToken = false
            )
        )
    }

    @Test
    fun `без серверной сессии будильник снимается`() {
        assertEquals(
            AssignmentCheckPlan.AlarmAction.Cancel,
            AssignmentCheckPlan.plan(
                now = 1000L,
                hasAccount = true,
                hasServerToken = false
            )
        )
    }

    @Test
    fun `с аккаунтом и сессией будильник ставится на интервал`() {
        val now = 1000L

        val action = AssignmentCheckPlan.plan(
            now = now,
            hasAccount = true,
            hasServerToken = true
        )

        assertEquals(
            AssignmentCheckPlan.AlarmAction.ArmNext(now + fifteenMinutes),
            action
        )

        assertFalse(action is AssignmentCheckPlan.AlarmAction.Cancel)
    }
}
