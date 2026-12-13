package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Решение «сеть / кэш / ошибка» для экрана статистики.
 *
 * Здесь ошибаться нельзя: именно эта функция решает, покажет ли
 * пациент свежие данные, сохранённые (с пометкой) или ошибку. Тест
 * фиксирует четыре правила из [decideStatistics]:
 *  1. оба запроса удались — только свежие данные;
 *  2. `401` — кэш не подменяет истёкшую сессию;
 *  3. сетевая ошибка + подходящий снимок — сохранённые данные;
 *  4. иначе — ошибка.
 */
class StatisticsOutcomeTest {

    private val month = "2026-10-01"

    private val categories = listOf(
        CategoryStatsDto(
            category = "Неврология",
            categoryCode = "neuro",
            completedDays = 3,
            partialDays = 1,
            missedDays = 2,
            totalDays = 6
        )
    )

    private val days = listOf(
        DayStatsDto(date = "2026-10-01", status = "completed", completed = 1, total = 1),
        DayStatsDto(date = "2026-10-02", status = "missed", missed = 1, total = 0)
    )

    private fun snapshot(
        monthFromIso: String = month,
        categories: List<CategoryStatsDto> = this.categories,
        days: List<DayStatsDto> = this.days,
        cachedAt: Long = 1_700_000_000_000L
    ) = StatisticsSnapshot(
        accountId = "acc-1",
        monthFromIso = monthFromIso,
        categories = categories,
        days = days,
        cachedAt = cachedAt
    )

    @Test
    fun `both requests succeed - fresh data`() {

        val outcome = decideStatistics(
            categoriesResult = Result.success(categories),
            daysResult = Result.success(days),
            cache = snapshot(),
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Fresh)
        outcome as StatisticsOutcome.Fresh
        assertEquals(categories, outcome.categories)
        assertEquals(days, outcome.days)
    }

    @Test
    fun `network error with matching cache - stale data with timestamp`() {

        val cachedAt = 1_700_000_000_000L

        val outcome = decideStatistics(
            categoriesResult = Result.failure(IllegalStateException("Нет подключения к серверу")),
            daysResult = Result.failure(IllegalStateException("Нет подключения к серверу")),
            cache = snapshot(cachedAt = cachedAt),
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Stale)
        outcome as StatisticsOutcome.Stale
        assertEquals(categories, outcome.categories)
        assertEquals(days, outcome.days)
        assertEquals(cachedAt, outcome.cachedAt)
        assertTrue(outcome.reason.contains("Нет подключения"))
    }

    @Test
    fun `network error without cache - error`() {

        val outcome = decideStatistics(
            categoriesResult = Result.failure(IllegalStateException("Нет подключения к серверу")),
            daysResult = Result.failure(IllegalStateException("Нет подключения к серверу")),
            cache = null,
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Failed)
        outcome as StatisticsOutcome.Failed
        assertEquals("Нет подключения к серверу", outcome.message)
        assertTrue(outcome.categories.isEmpty())
        assertTrue(outcome.days.isEmpty())
    }

    @Test
    fun `401 - cache is not shown as actual`() {

        val outcome = decideStatistics(
            categoriesResult = Result.failure(IllegalStateException("Сессия истекла — войдите заново")),
            daysResult = Result.failure(IllegalStateException("Сессия истекла — войдите заново")),
            cache = snapshot(),
            monthFromIso = month,
            unauthorized = true
        )

        assertTrue(outcome is StatisticsOutcome.Failed)
        outcome as StatisticsOutcome.Failed
        assertTrue(outcome.message.contains("Сессия истекла"))
    }

    @Test
    fun `cache of another month is not used`() {

        val outcome = decideStatistics(
            categoriesResult = Result.failure(IllegalStateException("Нет подключения")),
            daysResult = Result.failure(IllegalStateException("Нет подключения")),
            cache = snapshot(monthFromIso = "2026-09-01"),
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Failed)
    }

    @Test
    fun `empty cache is not used`() {

        val outcome = decideStatistics(
            categoriesResult = Result.failure(IllegalStateException("Нет подключения")),
            daysResult = Result.failure(IllegalStateException("Нет подключения")),
            cache = snapshot(categories = emptyList(), days = emptyList()),
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Failed)
    }

    @Test
    fun `partial failure with cache - stale data wins`() {

        val outcome = decideStatistics(
            categoriesResult = Result.success(categories),
            daysResult = Result.failure(IllegalStateException("Не удалось загрузить календарь")),
            cache = snapshot(),
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Stale)
        outcome as StatisticsOutcome.Stale
        /* Оба раздела берутся из снимка: половинчатая смесь хуже. */
        assertEquals(categories, outcome.categories)
        assertEquals(days, outcome.days)
    }

    @Test
    fun `partial failure without cache - error keeps what arrived`() {

        val outcome = decideStatistics(
            categoriesResult = Result.success(categories),
            daysResult = Result.failure(IllegalStateException("Не удалось загрузить календарь")),
            cache = null,
            monthFromIso = month,
            unauthorized = false
        )

        assertTrue(outcome is StatisticsOutcome.Failed)
        outcome as StatisticsOutcome.Failed
        assertEquals("Не удалось загрузить календарь", outcome.message)
        assertEquals(categories, outcome.categories)
    }
}
