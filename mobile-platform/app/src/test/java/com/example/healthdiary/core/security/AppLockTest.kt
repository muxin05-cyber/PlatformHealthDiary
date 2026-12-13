package com.example.healthdiary.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    private class FakeStore : AppLockStateStore {
        override var appLockFailedAttempts: Int = 0
        override var appLockBlockedUntil: Long = 0L
    }

    @Test
    fun `до пятой попытки паузы нет`() {
        assertEquals(0L, AppLockPolicy.blockDurationMs(1))
        assertEquals(0L, AppLockPolicy.blockDurationMs(4))
    }

    @Test
    fun `после пятой попытки появляется пауза и растёт`() {
        val first = AppLockPolicy.blockDurationMs(5)
        val second = AppLockPolicy.blockDurationMs(6)

        assertTrue(first > 0)
        assertTrue(second > first)
    }

    @Test
    fun `пауза не превышает максимум`() {
        assertEquals(5 * 60_000L, AppLockPolicy.blockDurationMs(100))
    }

    @Test
    fun `guard ставит блокировку после серии ошибок`() {
        val store = FakeStore()
        val guard = AppLockGuard(store)
        val now = 1_000_000L

        repeat(4) { guard.registerFailure(now) }

        assertFalse(guard.isBlocked(now))

        guard.registerFailure(now)

        assertTrue(guard.isBlocked(now))
        assertEquals(30_000L, guard.remainingMillis(now))
    }

    @Test
    fun `успешный вход сбрасывает блокировку`() {
        val store = FakeStore()
        val guard = AppLockGuard(store)
        val now = 1_000_000L

        repeat(6) { guard.registerFailure(now) }

        assertTrue(guard.isBlocked(now))

        guard.reset()

        assertFalse(guard.isBlocked(now))
        assertEquals(0, store.appLockFailedAttempts)
    }

    @Test
    fun `пауза истекает`() {
        val store = FakeStore()
        val guard = AppLockGuard(store)
        val now = 1_000_000L

        repeat(5) { guard.registerFailure(now) }

        assertTrue(guard.isBlocked(now + 29_999L))
        assertFalse(guard.isBlocked(now + 30_000L))
    }

    @Test
    fun `первый запуск не запирает приложение`() {
        // backgroundedAt = 0 — приложение ещё не уходило в фон.
        assertFalse(
            AppLockPolicy.timeoutExceeded(
                backgroundedAt = 0L,
                timeoutMs = 60_000L,
                now = 10_000_000L
            )
        )
    }

    @Test
    fun `окно ещё не истекло — код не спрашивается`() {
        assertFalse(
            AppLockPolicy.timeoutExceeded(
                backgroundedAt = 1_000_000L,
                timeoutMs = 60_000L,
                now = 1_060_000L
            )
        )
    }

    @Test
    fun `окно истекло — код спрашивается`() {
        assertTrue(
            AppLockPolicy.timeoutExceeded(
                backgroundedAt = 1_000_000L,
                timeoutMs = 60_000L,
                now = 1_060_001L
            )
        )
    }

    @Test
    fun `нулевое окно требует код при каждом возврате`() {
        assertTrue(
            AppLockPolicy.timeoutExceeded(
                backgroundedAt = 1_000_000L,
                timeoutMs = 0L,
                now = 1_000_001L
            )
        )
    }
}
