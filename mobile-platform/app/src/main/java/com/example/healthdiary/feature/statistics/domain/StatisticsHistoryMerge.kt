package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey
import kotlin.math.abs

/**
 * Слияние истории прохождений из трёх источников (v288).
 *
 * <h2>Почему понадобилось слияние</h2>
 *
 * Раньше раздел «История» показывал ровно то, что пришло в
 * `GET api/statistics/history`, и кэш истории на устройстве
 * **перезаписывался** тем же ответом
 * ([com.example.healthdiary.data.repository.StatisticsRepository.saveHistory]).
 * Список сервера — не вся история пациента:
 *
 *  • сервер отдаёт только прохождения опросов, которые больше не
 *    актуальны (удалённых пациентом или с истёкшим сроком назначения),
 *    и не больше `HISTORY_LIMIT` строк;
 *  • «Мои опросы» (`GET api/surveys/mine`) — **одна запись на шаблон**
 *    (`lastCompletedAt`, `runs`), то есть по ней видно только последнее
 *    прохождение;
 *  • прохождения лежат в локальной таблице `surveys`, но экран истории
 *    их не читал.
 *
 * Поэтому после обновления приложения пациент видел «только последнее
 * прохождение»: локальные строки целы, а показать их было некому.
 *
 * Теперь история собирается объединением трёх списков — локальные
 * завершённые прохождения ([CachedSurvey.toHistoryEntry]),
 * сохранённая на устройстве копия истории и свежий ответ сервера, — и
 * сохраняется объединением, а не заменой. Правила здесь чистые и
 * покрыты тестами (`StatisticsHistoryMergeTest`).
 */
object StatisticsHistoryMerge {

    /**
     * Насколько моменты завершения могут разойтись, оставаясь **одним**
     * прохождением.
     *
     * Локальная строка пишет момент кэша устройства
     * (`System.currentTimeMillis()` в `finishSurvey`), а сервер — свой
     * момент обработки `POST complete`: это один и тот же конец
     * прохождения, но миллисекунды расходятся всегда, а секунды — при
     * расхождении часов. Минуты достаточно: два настоящих прохождения
     * одного опроса в пределах минуты невозможны, а один и тот же
     * прохождение иначе показалось бы дважды («Пройден 2 раза» вместо
     * одного).
     */
    const val SAME_RUN_WINDOW_MS = 60_000L

    /**
     * Сколько строк сервер отдаёт в истории за один запрос.
     *
     * Повтор значения из `StatisticsRepository.HISTORY_LIMIT`: домен не
     * должен тянуть за собой репозиторий только ради константы.
     */
    const val HISTORY_LIMIT = 50

    /**
     * Опрос записи истории: шаблон, а если сервер его не прислал —
     * подпись. По этому ключу определяется, что две записи относятся к
     * одному опросу.
     */
    fun templateKey(entry: StatisticsHistoryEntry): String =
        entry.templateId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "template:$it" }
            ?: "title:${entry.title.trim()}"

    /**
     * Точный ключ одного прохождения: опрос плюс **момент завершения**.
     *
     * Момент сравнивается в миллисекундах, а не строкой: локальная
     * строка сериализуется с миллисекундами и смещением устройства
     * (`…T09:00:00.000+03:00`), а сервер присылает UTC без долей
     * (`…T06:00:00Z`). Строки разные — прохождение одно.
     *
     * Запись без даты не выбрасывается: её ключ собирается из подписи и
     * чисел, то есть две одинаковые записи схлопнутся, а разные
     * останутся разными.
     */
    fun runKey(entry: StatisticsHistoryEntry): String {

        val moment = historyEpochMillis(entry.completedAtIso)

        val momentKey = if (moment != null) {
            "t$moment"
        } else {
            "undated:${entry.title.trim()}:${entry.answers}:${entry.total}:" +
                    "${entry.removed}:${entry.expired}"
        }

        return "${templateKey(entry)}|$momentKey"
    }

    /**
     * Объединение двух списков истории.
     *
     * @param base     то, что уже известно (локальные прохождения, кэш)
     * @param incoming то, что пришло позже: при совпадении ключа его
     *        запись **заменяет** базовую — у сервера точнее подпись,
     *        число ответов и признаки `removed`/`expired`; запись базы,
     *        отличающаяся только временем в пределах
     *        [SAME_RUN_WINDOW_MS], считается тем же прохождением и не
     *        дублируется
     * @return история без повторов, новые прохождения сверху
     */
    fun merge(
        base: List<StatisticsHistoryEntry>,
        incoming: List<StatisticsHistoryEntry>
    ): List<StatisticsHistoryEntry> {

        if (incoming.isEmpty()) return sortHistory(base)
        if (base.isEmpty()) return sortHistory(incoming)

        /*
         * Моменты уже пришедших записей — по опросу. По ним видно, что
         * локальная строка описывает то же прохождение, которое сервер
         * уже прислал: момент у сервера и у устройства расходится на
         * миллисекунды (а при расхождении часов — на секунды).
         */
        val incomingRuns = incoming.mapNotNull { entry ->
            historyEpochMillis(entry.completedAtIso)?.let { moment ->
                templateKey(entry) to moment
            }
        }

        val merged = LinkedHashMap<String, StatisticsHistoryEntry>(base.size + incoming.size)

        /* Пришедшие записи кладутся первыми: они выигрывают при совпадении. */
        incoming.forEach { entry -> merged[runKey(entry)] = entry }

        base.forEach { entry ->

            val key = runKey(entry)

            if (key in merged) return@forEach

            val moment = historyEpochMillis(entry.completedAtIso)

            val sameRun = moment != null && incomingRuns.any { (template, at) ->
                template == templateKey(entry) && abs(at - moment) <= SAME_RUN_WINDOW_MS
            }

            if (!sameRun) merged[key] = entry
        }

        return sortHistory(merged.values.toList())
    }

    /**
     * Объединение любого числа источников: побеждает последний.
     *
     * Порядок вызова в экране истории — от самого старого к самому
     * свежему: локальные прохождения, сохранённая копия, ответ сервера.
     */
    fun mergeAll(
        vararg sources: List<StatisticsHistoryEntry>
    ): List<StatisticsHistoryEntry> =
        sources.fold(emptyList()) { merged, source -> merge(merged, source) }
}

/**
 * Завершённое прохождение локального кэша → запись истории.
 *
 * Локальная таблица `surveys` хранит каждое прохождение отдельной
 * строкой (в том числе прошедшее дни назад — чистка кэша завершённые
 * строки не трогает, см. `SurveyCachePrune`), поэтому именно она
 * спасает историю, когда сервер присылает только последнее
 * прохождение.
 *
 * @return запись либо `null`, если прохождение не завершено: история —
 *         это только завершённые прохождения
 */
fun CachedSurvey.toHistoryEntry(): StatisticsHistoryEntry? {

    if (!isCompleted) return null

    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
    val cleanCategory = category.trim().takeIf { it.isNotEmpty() }

    /*
     * Момент завершения есть у всех строк, завершённых на этом
     * устройстве (пишет `SurveyRepository.finishSurvey`), и у строк,
     * пришедших с сервера (колонка `completed_at` или `payload_json`).
     * Совсем старая строка без момента получает дату самого опроса,
     * конец дня: строку нельзя ни выбросить, ни поставить в «сегодня».
     */
    val finishedAt = completedAt
        ?: DateFormats.endOfDayMillis(date)
        ?: return null

    return StatisticsHistoryEntry(
        templateId = templateId?.trim()?.takeIf { it.isNotEmpty() },
        title = cleanTitle ?: cleanCategory ?: "Опрос",
        category = cleanCategory,
        completedAtIso = DateFormats.isoInstant(finishedAt),
        answers = questionsAnswered.coerceAtLeast(0),
        total = questionsTotal.coerceAtLeast(0),
        /*
         * Локальная строка не знает, удалён ли опрос из «Моих опросов»:
         * удаление чистит кэш шаблона. Поэтому признак не выдумывается,
         * а уточняется серверной записью при слиянии.
         */
        removed = false,
        expired = false
    )
}
