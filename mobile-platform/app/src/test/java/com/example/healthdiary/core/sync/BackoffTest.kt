package com.example.healthdiary.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {

    @Test
    fun `задержка растёт по шагам`() {
        val delays = (0..4).map { Backoff.delayForRetry(it) }

        assertEquals(listOf(60_000L, 300_000L, 900_000L, 3_600_000L, 21_600_000L), delays)

        // Каждый следующий шаг больше предыдущего.
        delays.zipWithNext().forEach { (previous, next) ->
            assertTrue(next > previous)
        }
    }

    @Test
    fun `задержка не выходит за последний шаг`() {
        assertEquals(21_600_000L, Backoff.delayForRetry(5))
        assertEquals(21_600_000L, Backoff.delayForRetry(100))
        assertEquals(21_600_000L, Backoff.delayForRetry(Int.MAX_VALUE))
    }

    @Test
    fun `отрицательный счётчик трактуется как первая попытка`() {
        assertEquals(60_000L, Backoff.delayForRetry(-3))
    }

    @Test
    fun `время следующей попытки считается от текущего момента`() {
        val now = 1_000_000L

        assertEquals(now + 60_000L, Backoff.nextAttemptAt(now, 0))
        assertEquals(now + 300_000L, Backoff.nextAttemptAt(now, 1))
    }
}
