package com.example.healthdiary.feature.statistics.domain

/**
 * Карточка опроса в разделе «История».
 *
 * История раньше выводила каждое завершённое прохождение отдельной
 * карточкой: один опрос, пройденный несколько раз, занимал столько же
 * карточек подряд. Теперь прохождения одного опроса собираются в одну
 * карточку — так же, как в «Моих опросах» опрос показан одной
 * карточкой, а не списком прохождений.
 *
 * В историю попадают все завершённые прохождения, в том числе опросов,
 * которые всё ещё лежат в «Моих опросах» (v288). Архивные опросы —
 * удалённые пациентом ([removed]) или с истёкшим сроком назначения
 * ([expired]) — отличаются плашкой статуса. Опрос может быть и тем и
 * другим сразу — тогда плашка одна, «удалён»: это действие пациента, а
 * не истёкший срок.
 *
 * @param templateId шаблон опроса (null — у старого сервера: такие
 *        прохождения не группируются)
 * @param title      название опроса (из последнего прохождения)
 * @param category   категория, если она не совпадает с названием
 * @param removed    опрос удалён из «Моих опросов»
 * @param expired    у назначения опроса прошла дата окончания
 * @param runs       прохождения опроса, новые сверху
 */
data class StatisticsHistoryGroup(
    val templateId: String?,
    val title: String,
    val category: String?,
    val removed: Boolean,
    val expired: Boolean,
    val runs: List<StatisticsHistoryEntry>
) {

    /** Сколько раз опрос пройден. */
    val runCount: Int get() = runs.size

    /** Момент последнего прохождения (первое в [runs]). */
    val lastCompletedAtIso: String? get() = runs.firstOrNull()?.completedAtIso

    /** Подпись «Пройден N раз». */
    val runCountLabel: String get() = historyRunsLabel(runCount)

    /**
     * Подпись периода прохождения: «Период: 01.10.2026 — 05.11.2026».
     *
     * Считается по всем датам завершения ([StatisticsHistoryEntry.completedAtIso]),
     * а не по «первому и последнему прохождению»: список уже отсортирован,
     * но период должен остаться верным и после перестановки. Пустая
     * строка — ни одной разобранной даты: строку в карточке не рисуем.
     */
    val periodLabel: String
        get() = historyPeriodLabel(runs.map { it.completedAtIso })

    /** Категория для подписи: пустая, если совпадает с названием. */
    val categoryLabel: String?
        get() = category?.takeIf { it.isNotEmpty() && it != title }

    /** Опрос больше не актуален: удалён пациентом или истёк срок. */
    val isInactive: Boolean get() = removed || expired

    /**
     * Плашка статуса карточки: «Удалён из „Моих опросов“», «Срок
     * прохождения истёк» или `null`, если опрос всё ещё активен.
     */
    val statusLabel: String? get() = historyStatusLabel(removed, expired)
}

/**
 * Группирует историю по опросу.
 *
 * Прохождения одного шаблона ([StatisticsHistoryEntry.templateId])
 * собираются в одну карточку; карточки идут по последнему прохождению —
 * новые сверху. Записи без `templateId` (старый сервер) не группируются:
 * доказать, что это один опрос, нельзя, поэтому каждая остаётся
 * отдельной карточкой.
 */
fun groupHistory(
    entries: List<StatisticsHistoryEntry>
): List<StatisticsHistoryGroup> {

    val sorted = sortHistory(entries)

    /*
     * `linkedMapOf` сохраняет порядок вставки. `sorted` уже «новые
     * сверху», поэтому первое прохождение каждой группы — последнее по
     * времени, а порядок групп совпадает с порядком их последних
     * прохождений.
     */
    val runsByKey = linkedMapOf<GroupKey, MutableList<StatisticsHistoryEntry>>()

    var singletonSeq = 0

    for (entry in sorted) {

        val key = when (val id = entry.templateId) {
            null -> GroupKey(null, entry.removed, "single_${singletonSeq++}")
            else -> GroupKey(id, entry.removed, null)
        }

        runsByKey.getOrPut(key) { mutableListOf() }.add(entry)
    }

    return runsByKey.values.map { runs -> runs.toGroup() }
}

/**
 * Карточки раздела «История»: все пройденные опросы (v288).
 *
 * Раньше раздел показывал только архив — опросы, которые больше не
 * актуальны. Вместе с заменой серверного списка это давало жалобу
 * «вижу только последнее прохождение»: прохождения действующего опроса
 * в архив не попадают вообще, а сервер отдаёт лишь по одной строке на
 * шаблон. Теперь карточка — это опрос, а внутри неё — все его
 * прохождения ([StatisticsHistoryGroup.runs]), и архивный опрос
 * отличается только плашкой статуса.
 *
 * @param onlyInactive `true` — прежний режим «только архив» (см.
 *        [inactiveHistoryGroups]); по умолчанию показываются все
 */
fun historyGroups(
    entries: List<StatisticsHistoryEntry>,
    onlyInactive: Boolean = false
): List<StatisticsHistoryGroup> {

    val groups = groupHistory(entries)

    return if (onlyInactive) groups.filter { it.isInactive } else groups
}

/**
 * Карточки раздела «История»: только опросы, которые больше не
 * актуальны ([StatisticsHistoryGroup.isInactive]).
 *
 * Оставлено для случаев, когда нужен именно архив (например, будущий
 * фильтр «только неактуальные»): правило проверяется тестами
 * `StatisticsHistoryGroupTest`. Раздел «История» показывает все
 * прохождения ([historyGroups]).
 *
 * Порядок карточек не меняется: фильтр сохраняет его, а он уже задан
 * последним прохождением ([groupHistory]).
 */
fun inactiveHistoryGroups(
    entries: List<StatisticsHistoryEntry>
): List<StatisticsHistoryGroup> = historyGroups(entries, onlyInactive = true)

/**
 * Ключ группы: шаблон опроса плюс признак удаления.
 *
 * Один шаблон, у которого одно прохождение пришло до удаления, а другое —
 * после, должен давать две карточки: у второй плашка «Удалён из „Моих
 * опросов“», а у первой — нет. Записи без `templateId` получают
 * уникальный дискриминатор: каждая — своя карточка.
 */
private data class GroupKey(
    val templateId: String?,
    val removed: Boolean,
    val discriminator: String?
)

/** Прохождения одной группы → карточка опроса. */
private fun List<StatisticsHistoryEntry>.toGroup(): StatisticsHistoryGroup {

    val newest = first()

    return StatisticsHistoryGroup(
        templateId = newest.templateId,
        title = newest.title,
        category = newest.category,
        removed = newest.removed,
        /*
         * Признак удаления одинаков у всех записей группы — он входит
         * в ключ, — а срок мог истечь у одного прохождения из
         * нескольких: тогда весь опрос больше не актуален.
         */
        expired = any { it.expired },
        runs = this
    )
}

/**
 * Подпись «Пройден N раз».
 *
 * Слово «раз» склоняется: «1 раз», «2 раза», «5 раз», «11 раз».
 */
fun historyRunsLabel(count: Int): String {

    val runs = count.coerceAtLeast(0)

    return "Пройден $runs ${historyRunsWord(runs)}"
}

/** «раз», «раза» — форма слова для числа прохождений. */
fun historyRunsWord(count: Int): String {

    val runs = count.coerceAtLeast(0)

    val mod100 = runs % 100
    val mod10 = runs % 10

    return when {
        mod100 in 11..14 -> "раз"
        mod10 == 1 -> "раз"
        mod10 in 2..4 -> "раза"
        else -> "раз"
    }
}

/** Плашка опроса, удалённого пациентом из «Моих опросов». */
const val HISTORY_REMOVED_LABEL = "Удалён из «Моих опросов»"

/** Плашка опроса, у которого прошла дата окончания назначения. */
const val HISTORY_EXPIRED_LABEL = "Срок прохождения истёк"

/**
 * Подпись статуса карточки.
 *
 * Приоритет у удаления: если опрос и удалён, и просрочен, пациенту
 * важнее то, что он сделал сам, — «удалён». `null` — опрос активен.
 */
fun historyStatusLabel(removed: Boolean, expired: Boolean): String? = when {
    removed -> HISTORY_REMOVED_LABEL
    expired -> HISTORY_EXPIRED_LABEL
    else -> null
}
