package com.example.healthdiary.core.sync

/**
 * Экспоненциальная задержка между попытками отправки ответов.
 *
 * Сеть может пропасть на часы (дача, отключение мобильного
 * интернета при угрозе БПЛА), поэтому повторяем всё реже:
 * 1 мин → 5 мин → 15 мин → 1 час → 6 часов и дальше с шагом 6 часов.
 *
 * Чистая функция, покрыта JVM-тестами.
 */
object Backoff {

    private val DELAYS_MS = longArrayOf(
        60_000L,          // 1 минута
        5 * 60_000L,      // 5 минут
        15 * 60_000L,     // 15 минут
        60 * 60_000L,     // 1 час
        6 * 60 * 60_000L  // 6 часов
    )

    fun delayForRetry(retryCount: Int): Long =
        DELAYS_MS[retryCount.coerceIn(0, DELAYS_MS.lastIndex)]

    fun nextAttemptAt(
        now: Long,
        retryCount: Int
    ): Long = now + delayForRetry(retryCount)
}
