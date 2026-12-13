package com.example.healthdiary.data.repository

import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.remote.api.SurveysApi
import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto
import com.example.healthdiary.data.remote.remoteResult
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryCache
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryCodec
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryEntry
import com.example.healthdiary.feature.statistics.domain.StatisticsSnapshot
import com.example.healthdiary.feature.statistics.domain.StatisticsSnapshotCodec
import com.example.healthdiary.feature.statistics.domain.sortHistory
import com.example.healthdiary.feature.statistics.domain.toHistoryEntry
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/**
 * Статистика пациента с сервера.
 *
 * Отдельный репозиторий, а не `SurveyRepository`: тот держит локальный
 * кэш опросов и очередь ответов, а статистика считается сервером из
 * всех данных пациента.
 *
 * **Кэш.** С v175 последний успешный ответ сохраняется на устройстве
 * ([StatisticsSnapshot]): зашифрованный снимок на аккаунт, с месяцем и
 * временем сохранения. Это не «актуальная статистика» — экран обязан
 * помечать такие данные и датой, и текстом. Раньше кэша не было
 * намеренно, но цена оказалась выше пользы: без сети пациент видел
 * только ошибку, хотя данные уже были получены на этом же устройстве.
 * Теперь кэш есть, но он всегда «вчерашний» и всегда подписан.
 *
 * Ошибки превращаются в готовый текст для экрана: наружу не должны
 * попадать URL, коды и тело ответа.
 */
class StatisticsRepository(
    private val api: SurveysApi,
    private val preferences: PreferencesStore,
    /** Часы: в тестах и отладке время снимка подменяется. */
    private val now: () -> Long = System::currentTimeMillis
) {

    /** Статистика по категориям. Пациент определяется токеном. */
    suspend fun categories(accountId: String): Result<List<CategoryStatsDto>> =
        remoteResult("Не удалось загрузить статистику") {
            withContext(AppDispatchers.io) {
                /*
                 * accountId в запрос не уходит: сервер берёт пациента
                 * из токена. Параметр оставлен в сигнатуре, потому что
                 * он нужен ключу ViewModel и логам, и потому что старый
                 * сервер без токена ждал `userId`.
                 */
                api.getCategoriesStats()
            }
        }

    /**
     * Дни диапазона (`yyyy-MM-dd`, включительно) — для календаря.
     *
     * @return Result.success со списком либо Result.failure с текстом
     *         ошибки, который можно показать как есть
     */
    suspend fun days(from: String, to: String): Result<List<DayStatsDto>> =
        remoteResult("Не удалось загрузить календарь") {
            withContext(AppDispatchers.io) {
                api.getStatisticsDays(from = from, to = to)
            }
        }

    // ── История прохождений ─────────────────────────────────────────

    /**
     * История прохождений: новые сверху, только опросы, которые больше
     * не актуальны, — удалённые пациентом или с истёкшим сроком
     * назначения (`removed` / `expired` в ответе сервера).
     *
     * Основная статистика (`categories`, календарь) после серверной
     * правки считает только опросы, лежащие в «Моих опросах», поэтому
     * история — отдельный запрос, а не производная сводки. Фильтр по
     * `removed || expired` повторяется на клиенте
     * ([com.example.healthdiary.feature.statistics.domain.inactiveHistoryGroups]):
     * старый сервер мог отдать всё, включая активные опросы.
     *
     * @return Result.success со списком либо Result.failure с текстом
     *         ошибки, который можно показать как есть
     */
    suspend fun history(
        accountId: String,
        limit: Int = HISTORY_LIMIT
    ): Result<List<StatisticsHistoryEntry>> =
        remoteResult("Не удалось загрузить историю") {
            withContext(AppDispatchers.io) {
                /*
                 * accountId в запрос не уходит: сервер берёт пациента
                 * из токена. Параметр нужен ключу кэша и вызывающему
                 * коду — так же, как у [categories].
                 */
                api.getStatisticsHistory(limit = limit)
                    .map { item -> item.toHistoryEntry() }
            }
        }.map { entries ->
            /*
             * Порядок задаёт клиент: сервер уже отдаёт новые сверху,
             * но карточки не должны переставляться от смены серверной
             * версии.
             */
            sortHistory(entries)
        }

    /**
     * Сохранённая история аккаунта.
     *
     * Пустой список — «кэша нет» или «в прошлый раз история была
     * пуста»: для экрана это одно и то же, оба случая показывают
     * пустое состояние после ответа сервера.
     */
    suspend fun cachedHistory(accountId: String): List<StatisticsHistoryEntry> =
        withContext(AppDispatchers.io) {

            val json = runCatching {
                preferences.statisticsHistoryCacheJson(accountId)
            }.getOrNull()

            StatisticsHistoryCodec.decode(json)?.entries.orEmpty()
        }

    /**
     * Обновляет кэш истории после успешного ответа.
     *
     * Пустой ответ тоже сохраняется: если сервер больше не знает
     * прохождений, старая история на экране была бы неправдой.
     */
    suspend fun saveHistory(
        accountId: String,
        entries: List<StatisticsHistoryEntry>
    ) = withContext(AppDispatchers.io) {

        runCatching {
            preferences.setStatisticsHistoryCacheJson(
                accountId,
                StatisticsHistoryCodec.encode(StatisticsHistoryCache(entries))
            )
        }

        Unit
    }

    // ── Кэш последней успешной статистики ───────────────────────────

    /**
     * Сохранённый снимок аккаунта.
     *
     * Проверять месяц и «свежесть» — задача вызывающего
     * ([com.example.healthdiary.feature.statistics.domain.decideStatistics]):
     * репозиторий отдаёт то, что лежит на диске, и не притворяется,
     * что данные актуальны.
     */
    suspend fun cachedSnapshot(accountId: String): StatisticsSnapshot? =
        withContext(AppDispatchers.io) {

            val json = runCatching {
                preferences.statisticsCacheJson(accountId)
            }.getOrNull() ?: return@withContext null

            StatisticsSnapshotCodec.decode(json)
                /*
                 * Снимок другого аккаунта (ключ prefs перепутан,
                 * данные скопированы) не показываем никогда.
                 */
                ?.takeIf { it.accountId == accountId }
        }

    /**
     * Обновляет снимок после успешной загрузки.
     *
     * `toIso` не хранится: сетка календаря строится из самих дней, а
     * границы месяца задаёт `monthFromIso`. Так «вчерашний» снимок не
     * становится недействительным только из-за того, что наступил
     * новый день.
     */
    suspend fun saveSnapshot(
        accountId: String,
        monthFromIso: String,
        categories: List<CategoryStatsDto>,
        days: List<DayStatsDto>
    ) = withContext(AppDispatchers.io) {

        if (categories.isEmpty() && days.isEmpty()) return@withContext

        val snapshot = StatisticsSnapshot(
            accountId = accountId,
            monthFromIso = monthFromIso,
            categories = categories,
            days = days,
            cachedAt = now()
        )

        runCatching {
            preferences.setStatisticsCacheJson(
                accountId,
                StatisticsSnapshotCodec.encode(snapshot)
            )
        }

        Unit
    }

    /** Стирает кэш аккаунта (выход, удаление профиля, смена пользователя). */
    suspend fun clearCache(accountId: String) = withContext(AppDispatchers.io) {
        runCatching { preferences.setStatisticsCacheJson(accountId, null) }
        runCatching { preferences.setStatisticsHistoryCacheJson(accountId, null) }
        Unit
    }

    /**
     * Сервер ответил `401`: сессия истекла, а не «нет интернета».
     *
     * Разница важна: кэш в этом случае показывать как актуальный
     * нельзя, а пациенту нужен текст про повторный вход.
     *
     * Причина смотрится и в цепочке `cause`: `categories()` и `days()`
     * заворачивают исходную ошибку в `IllegalStateException` с готовым
     * текстом для экрана.
     */
    fun isUnauthorized(error: Throwable?): Boolean {

        var current = error
        var depth = 0

        while (current != null && depth < MAX_CAUSE_DEPTH) {
            if (current is HttpException && current.code() == 401) return true
            current = current.cause
            depth++
        }

        return false
    }

    companion object {

        /**
         * Сколько прохождений просит история.
         *
         * История листается одним запросом, без страниц: пятьдесят
         * карточек — это уже глубина нескольких месяцев ежедневного
         * опроса, а тянуть за собой пагинацию ради раздела статистики
         * незачем.
         */
        const val HISTORY_LIMIT = 50

        private const val MAX_CAUSE_DEPTH = 5
    }
}
