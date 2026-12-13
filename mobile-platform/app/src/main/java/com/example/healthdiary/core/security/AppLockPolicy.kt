package com.example.healthdiary.core.security

import com.example.healthdiary.core.util.AppClock

/**
 * Правила блокировки приложения при подборе пароля.
 *
 * Без ограничения попыток локальный перебор пароля — вопрос
 * времени: PBKDF2 замедляет его, но не останавливает. Здесь
 * после нескольких неудач включается растущая пауза.
 *
 * Чистая логика, покрыта JVM-тестами.
 */
object AppLockPolicy {

    /** Сколько попыток разрешено без паузы. */
    const val FREE_ATTEMPTS = 5

    private const val BASE_DELAY_MS = 30_000L
    private const val MAX_DELAY_MS = 5 * 60_000L

    /**
     * Пауза после [failedAttempts] неудачных попыток.
     * 0 — паузы нет.
     */
    fun blockDurationMs(failedAttempts: Int): Long {

        if (failedAttempts < FREE_ATTEMPTS) return 0L

        val steps = failedAttempts - FREE_ATTEMPTS + 1

        return (BASE_DELAY_MS * steps).coerceAtMost(MAX_DELAY_MS)
    }

    fun isBlocked(
        blockedUntil: Long,
        now: Long = AppClock.now()
    ): Boolean = blockedUntil > now

    fun remainingMillis(
        blockedUntil: Long,
        now: Long = AppClock.now()
    ): Long = (blockedUntil - now).coerceAtLeast(0L)

    /**
     * Прошло ли больше льготного окна с момента ухода в фон.
     *
     * Правило было приватной функцией `MainActivity`, то есть его
     * нельзя было проверить тестом, хотя от него зависит, спросят ли
     * код при возврате в приложение.
     *
     * @param backgroundedAt момент ухода в фон; 0 — первый запуск
     *        (окно не истекло, код не спрашиваем)
     * @param timeoutMs окно; 0 — код спрашивается при каждом возврате
     *        (изменённая среда, см. `DeviceIntegrity` и `AppIntegrity`)
     */
    fun timeoutExceeded(
        backgroundedAt: Long,
        timeoutMs: Long,
        now: Long = AppClock.now()
    ): Boolean = backgroundedAt > 0L && now - backgroundedAt > timeoutMs
}
