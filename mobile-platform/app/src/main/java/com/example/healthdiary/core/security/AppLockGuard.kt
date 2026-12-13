package com.example.healthdiary.core.security

/**
 * Минимальное хранилище состояния блокировки.
 * Реализуется PreferencesStore; в тестах — простым фейком.
 */
interface AppLockStateStore {
    var appLockFailedAttempts: Int
    var appLockBlockedUntil: Long
}

/**
 * Учёт неудачных попыток разблокировки.
 */
class AppLockGuard(
    private val store: AppLockStateStore
) {

    fun isBlocked(now: Long = System.currentTimeMillis()): Boolean =
        AppLockPolicy.isBlocked(store.appLockBlockedUntil, now)

    fun remainingMillis(now: Long = System.currentTimeMillis()): Long =
        AppLockPolicy.remainingMillis(store.appLockBlockedUntil, now)

    /**
     * Фиксирует неудачную попытку и, если порог превышен,
     * ставит паузу до указанного момента.
     */
    fun registerFailure(now: Long = System.currentTimeMillis()) {

        val attempts = store.appLockFailedAttempts + 1

        store.appLockFailedAttempts = attempts

        val delay = AppLockPolicy.blockDurationMs(attempts)

        if (delay > 0) {
            store.appLockBlockedUntil = now + delay
        }
    }

    fun reset() {
        store.appLockFailedAttempts = 0
        store.appLockBlockedUntil = 0L
    }
}
