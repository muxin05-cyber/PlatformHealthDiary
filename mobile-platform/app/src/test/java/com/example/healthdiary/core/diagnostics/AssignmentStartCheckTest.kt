package com.example.healthdiary.core.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Немедленная проверка назначений при старте приложения.
 *
 * «Один раз, без дублей» — требование не косметическое: проверка — это
 * `GET api/surveys/mine`, и пересоздание Activity (поворот экрана,
 * возврат из фона) не должно превращать старт в поток запросов.
 */
class AssignmentStartCheckTest {

    private val now = 1_000_000_000L

    @Test
    fun `первый запуск — проверяем`() {
        assertTrue(
            AssignmentStartCheck.shouldRun(
                now = now,
                lastStartedAt = 0L,
                running = false
            )
        )
    }

    @Test
    fun `повторный запуск сразу после проверки не дублируется`() {
        assertFalse(
            AssignmentStartCheck.shouldRun(
                now = now + 1_000L,
                lastStartedAt = now,
                running = false
            )
        )

        // И через четыре минуты тоже: пауза — пять.
        assertFalse(
            AssignmentStartCheck.shouldRun(
                now = now + 4L * 60L * 1000L,
                lastStartedAt = now,
                running = false
            )
        )
    }

    @Test
    fun `пока проверка идёт, вторая не начинается`() {
        assertFalse(
            AssignmentStartCheck.shouldRun(
                now = now + 10L * 60L * 1000L,
                lastStartedAt = now,
                running = true
            )
        )
    }

    @Test
    fun `после паузы проверяем снова`() {
        assertTrue(
            AssignmentStartCheck.shouldRun(
                now = now + AssignmentStartCheck.MIN_INTERVAL_MS,
                lastStartedAt = now,
                running = false
            )
        )
    }

    @Test
    fun `сдвиг часов назад не блокирует проверку навсегда`() {
        assertTrue(
            AssignmentStartCheck.shouldRun(
                now = now - 60L * 60L * 1000L,
                lastStartedAt = now,
                running = false
            )
        )
    }
}
