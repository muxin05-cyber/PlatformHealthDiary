package com.example.healthdiary.feature.surveys.domain

/**
 * Прохождения одного опроса: будущие даты, повторы и «одно активное».
 *
 * Сервер создаёт прохождения по расписанию назначения на несколько дней
 * вперёд (`SurveyRepository.PRELOAD_DAYS = 3`), чтобы опрос открывался без
 * сети. Из-за этого в кэше одновременно лежат карточки на сегодня и на
 * будущие дни, и в «Моих опросах» это читалось как «опрос назначен
 * дважды: за 22 и 25 ноября» (v258).
 *
 * Правила этого файла:
 *  • **будущее не показывается раньше времени** — карточка на 25 ноября
 *    не подменяет сегодняшнюю и не открывается по кнопке «Начать»;
 *  • **один опрос — одно текущее прохождение**: для открытия выбирается
 *    самое раннее незавершённое из наступивших дней, а не самое свежее
 *    по дате;
 *  • **дедупликация по шаблону + периоду**: один шаблон в один день в
 *    одно и то же время — одна карточка. Режим «несколько раз в день»
 *    при этом не ломается: у него разные моменты начала, то есть разные
 *    периоды внутри дня.
 *
 * Всё чистые функции без Android и сети — покрыты
 * `SurveyOccurrenceTest`.
 */
object SurveyOccurrence {

    /**
     * Дата прохождения ещё не наступила.
     *
     * Сравнение строк ISO-8601 (`2026-11-22`) лексикографически совпадает
     * с хронологическим, а разбирать дату незачем (и нельзя —
     * `java.time` на API 24 недоступен). Пустая сегодняшняя дата —
     * фильтр выключен: «дата неизвестна» не повод прятать карточку.
     */
    fun isFuture(
        candidate: SurveyInstanceCandidate,
        todayIso: String?
    ): Boolean {

        val today = todayIso?.trim().orEmpty()
        val date = candidate.date.trim()

        if (today.isEmpty() || date.isEmpty()) return false

        return date > today
    }

    /** Прохождения, чей день уже наступил (сегодня и раньше). */
    fun available(
        candidates: List<SurveyInstanceCandidate>,
        todayIso: String?
    ): List<SurveyInstanceCandidate> =
        candidates.filterNot { isFuture(it, todayIso) }

    /** Прохождения будущих дней: лежат в кэше, но ещё не показываются. */
    fun upcoming(
        candidates: List<SurveyInstanceCandidate>,
        todayIso: String?
    ): List<SurveyInstanceCandidate> =
        candidates.filter { isFuture(it, todayIso) }

    /**
     * Ключ периода: шаблон + день + время начала.
     *
     * Именно по нему схлопываются повторы. Время начала входит в ключ
     * намеренно: в режиме «несколько раз в день» (09:00, 14:00, 20:00)
     * это разные прохождения, и склеивать их в одно нельзя — пациент
     * проходит их отдельно.
     */
    fun periodKey(candidate: SurveyInstanceCandidate): String {

        val template = candidate.templateId?.trim().orEmpty()
        val subject = if (template.isEmpty()) candidate.id.trim() else template

        val time = candidate.startedAt?.trim().orEmpty().let { started ->
            /* Секунды и доли секунды для периода не важны. */
            if (started.length >= 16) started.substring(0, 16) else started
        }

        return "$subject|${candidate.date.trim()}|$time"
    }

    /**
     * Убирает повторы «один шаблон + период».
     *
     * Остаётся первое прохождение периода в исходном порядке: список
     * приходит из кэша, а он отсортирован по дате и времени начала, то
     * есть первым идёт то, которое пациент открывал раньше. Статусы при
     * этом не пересчитываются — склеиваются именно одинаковые карточки.
     */
    fun distinct(
        candidates: List<SurveyInstanceCandidate>
    ): List<SurveyInstanceCandidate> {

        val seen = HashSet<String>()

        return candidates.filter { candidate -> seen.add(periodKey(candidate)) }
    }

    /**
     * Одно текущее прохождение на опрос: самый ранний незавершённый
     * экземпляр из наступивших дней.
     *
     * Нужен, когда у шаблона несколько прохождений (прошлые, сегодняшнее,
     * будущее): «Начать» должен вести в сегодняшнее, а не в самое
     * свежее по дате (25 ноября вместо 22-го) и не в давно брошенное.
     *
     * @return id→прохождение для каждого шаблона; шаблоны без доступных
     *         прохождений в карту не попадают
     */
    fun currentPerTemplate(
        candidates: List<SurveyInstanceCandidate>,
        todayIso: String?
    ): Map<String, SurveyInstanceCandidate> {

        val result = LinkedHashMap<String, SurveyInstanceCandidate>()

        available(candidates, todayIso)
            .filterNot { it.isAbandoned || it.isCompleted }
            .sortedWith(
                compareBy<SurveyInstanceCandidate> { it.date }
                    .thenBy { it.startedAt.orEmpty() }
            )
            .forEach { candidate ->
                val key = templateKey(candidate)
                if (key.isNotEmpty() && key !in result) result[key] = candidate
            }

        return result
    }

    /**
     * Шаблон прохождения для группировки.
     *
     * `templateId` у старого сервера/кэша пустой — тогда ключом служит
     * `id` прохождения: у таких прохождений связи с шаблоном нет, и
     * склеивать их между собой нельзя.
     */
    fun templateKey(candidate: SurveyInstanceCandidate): String =
        candidate.templateId?.trim().orEmpty()

    /**
     * Опросы, у которых **последнее** прохождение не завершено (v289).
     *
     * Сценарий дефекта: опрос пройден, потом возобновлён. Сервер в
     * `GET api/surveys/mine` продолжает отдавать `active = false` и
     * `status = COMPLETED` (прохождение-то завершённое у него есть), а
     * «Мои опросы» показывали карточку «Пройден» — пациент видел
     * пройденным то, что сам только что продолжил.
     *
     * Правило: из наступивших прохождений шаблона берётся **последнее**
     * (по дате, затем по времени начала), и если оно не завершено и не
     * заброшено, опрос считается «к прохождению/начат».
     *
     * Почему «последнее», а не «есть хоть одно незавершённое»: в кэше
     * месяцами лежат старые незакрытые слоты, и «любое» вернуло бы
     * «К прохождению» опросу, который пациент давно закрыл.
     *
     * Заброшенное (`abandoned`) и завершённое последними быть могут
     * (см. `currentPerTemplate`) — они «К прохождению» не дают:
     * остановленное прохождение — это не начатое заново.
     *
     * @return ключи шаблонов (см. [templateKey]); прохождения без шаблона
     *         в набор не попадают — связать их с карточкой нельзя
     */
    fun resumedTemplates(
        candidates: List<SurveyInstanceCandidate>,
        todayIso: String?
    ): Set<String> {

        val latestByTemplate = available(candidates, todayIso)
            .filter { candidate -> templateKey(candidate).isNotEmpty() }
            .groupBy { candidate -> templateKey(candidate) }
            .mapValues { (_, instances) ->
                instances.maxWithOrNull(
                    compareBy<SurveyInstanceCandidate> { it.date }
                        .thenBy { it.startedAt.orEmpty() }
                )
            }

        return latestByTemplate
            .filterValues { instance ->
                instance != null && !instance.isCompleted && !instance.isAbandoned
            }
            .keys
    }
}
