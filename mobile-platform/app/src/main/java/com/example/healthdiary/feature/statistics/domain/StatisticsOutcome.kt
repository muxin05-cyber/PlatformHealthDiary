package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto

/**
 * Что показать на экране статистики.
 *
 * Три исхода вместо прежнего «данные или пусто»:
 *  - [Fresh] — сеть ответила, всё актуально;
 *  - [Stale] — сеть не ответила, показываем сохранённый снимок и
 *    честно помечаем его датой (истёкшая сессия сюда не относится);
 *  - [Failed] — показать нечего: ошибка сети и кэша за этот месяц нет.
 */
sealed interface StatisticsOutcome {

    data class Fresh(
        val categories: List<CategoryStatsDto>,
        val days: List<DayStatsDto>
    ) : StatisticsOutcome

    data class Stale(
        val categories: List<CategoryStatsDto>,
        val days: List<DayStatsDto>,
        val cachedAt: Long,
        /** Причина, по которой понадобился кэш (текст ошибки сети). */
        val reason: String
    ) : StatisticsOutcome

    /**
     * @param categories то, что успело прийти: частичный ответ лучше,
     *        чем пустой экран (календарь показывается отдельно)
     */
    data class Failed(
        val message: String,
        val categories: List<CategoryStatsDto>,
        val days: List<DayStatsDto>
    ) : StatisticsOutcome
}

/**
 * Решение «сеть / кэш / ошибка» для экрана статистики.
 *
 * Отдельная чистая функция, потому что это единственное место, где
 * можно ошибиться с медицинскими данными: показать чужой месяц,
 * выдать старый снимок за актуальный или спрятать истёкшую сессию за
 * «нет интернета». Логика покрыта юнит-тестами
 * (StatisticsOutcomeTest).
 *
 * Правила:
 *  1. Успех обоих запросов — только свежие данные.
 *  2. `401` — сессия истекла: кэш НЕ показываем как актуальный, иначе
 *     пациент не поймёт, что данные на сервере недоступны.
 *  3. Любая другая ошибка и подходящий снимок (тот же аккаунт —
 *     за это отвечает ключ хранения, — тот же месяц) — [StatisticsOutcome.Stale].
 *  4. Иначе — [StatisticsOutcome.Failed] с тем, что успело прийти.
 *
 * @param monthFromIso месяц, за который запрошена статистика
 * @param unauthorized сервер ответил `401`
 */
fun decideStatistics(
    categoriesResult: Result<List<CategoryStatsDto>>,
    daysResult: Result<List<DayStatsDto>>,
    cache: StatisticsSnapshot?,
    monthFromIso: String,
    unauthorized: Boolean
): StatisticsOutcome {

    val categories = categoriesResult.getOrNull()
    val days = daysResult.getOrNull()

    val error = categoriesResult.exceptionOrNull()
        ?: daysResult.exceptionOrNull()

    if (error == null && categories != null && days != null) {
        return StatisticsOutcome.Fresh(
            categories = categories,
            days = days
        )
    }

    val message = error?.message ?: "Не удалось загрузить статистику"

    if (unauthorized) {
        return StatisticsOutcome.Failed(
            message = message,
            categories = categories.orEmpty(),
            days = days.orEmpty()
        )
    }

    val usableCache = cache
        ?.takeIf { it.matchesMonth(monthFromIso) && it.hasData }

    if (usableCache != null) {
        return StatisticsOutcome.Stale(
            categories = usableCache.categories,
            days = usableCache.days,
            cachedAt = usableCache.cachedAt,
            reason = message
        )
    }

    return StatisticsOutcome.Failed(
        message = message,
        categories = categories.orEmpty(),
        days = days.orEmpty()
    )
}
