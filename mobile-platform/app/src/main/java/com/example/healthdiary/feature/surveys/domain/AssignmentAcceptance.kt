package com.example.healthdiary.feature.surveys.domain

/**
 * Принятие и отклонение назначения пациентом (v259).
 *
 * До этой версии назначенный опрос появлялся в «Моих опросах» и на
 * Главной **сразу**, как только сервер его отдал. Кнопка «Позже» только
 * закрывала окно — и пациент видел в списке опрос, который ещё не
 * принимал. Кроме того, порядок окон был обратным: после «Позже» поверх
 * всплывал вопрос «Врач рекомендует проходить в 09:00. Присылать?» —
 * то есть про время спрашивали раньше, чем пациент увидел опрос.
 *
 * Теперь опрос, которого пациент ещё не принял, в списках **не
 * показывается**:
 *  • «Позже» — решение не принято, опрос скрыт, назначение остаётся в
 *    очереди окон и напоминания о нём продолжают приходить;
 *  • «Отклонить» — то же, но с явной отметкой «отклонено»;
 *  • «Принять опрос» — опрос появляется в «Моих опросах» и на Главной,
 *    и только после этого уместен вопрос о рекомендованном времени.
 *
 * <h2>Ключ состояния</h2>
 *
 * Одно назначение = один шаблон + один момент назначения, поэтому ключ —
 * тот же, что у окна и уведомления: `шаблон|assignedAt`
 * ([AssignmentWatch.key]). Повторное назначение того же опроса даёт
 * новый ключ, и пациент принимает его заново: это новое назначение, а не
 * прежнее.
 *
 * Здесь только чистые функции: хранение — `SurveyAcceptanceRepository`
 * (prefs), экраны и фильтрация списков — тонкие вызывающие. Правила
 * покрыты `AssignmentAcceptanceTest` без Android.
 *
 * @see AssignmentWatch
 * @see SurveyAcceptanceRepository
 */
object AssignmentAcceptance {

    /** Пациент принял назначение: опрос виден в списках. */
    const val ACCEPTED = "accepted"

    /** Пациент отклонил назначение: опрос скрыт, но напоминания идут. */
    const val DECLINED = "declined"

    /** Разделитель «решение|ключ» в строке prefs. */
    private const val ENTRY_SEPARATOR = '|'

    /** Ключ назначения: «шаблон + assignedAt» ([AssignmentWatch.key]). */
    fun key(item: MySurveyItem): String = AssignmentWatch.key(item)

    /** Шаблон из ключа назначения — часть до первого `|`. */
    fun templateOfKey(key: String): String =
        key.substringBefore(ENTRY_SEPARATOR)

    /** Сохранённое решение по назначению или null, если его ещё нет. */
    fun decisionOf(
        decisions: Map<String, String>,
        key: String
    ): String? = decisions[key]

    /** Назначение принято. */
    fun isAccepted(decisions: Map<String, String>, item: MySurveyItem): Boolean =
        decisions[key(item)] == ACCEPTED

    /** Назначение отклонено пациентом. */
    fun isDeclined(decisions: Map<String, String>, item: MySurveyItem): Boolean =
        decisions[key(item)] == DECLINED

    /**
     * Опрос добавлен пациентом себе сам (поиск, код доступа, «добавить
     * себе»). Такое назначение не о чем спрашивать: пациент только что
     * сам его добавил, и опрос должен быть виден сразу.
     *
     * `null` (старый сервер, автора не отдаёт) к этой категории не
     * относится: там назначение считается внешним — так же, как в
     * [AssignmentWatch.shouldNotify].
     */
    fun isOwnSurvey(item: MySurveyItem): Boolean =
        item.assignedByKind == MySurveyItem.ASSIGNED_BY_PATIENT

    /**
     * Показывать ли опрос в «Моих опросах» и на Главной.
     *
     * Скрывается только **активное** назначение, которое пациент ещё не
     * принял. Завершённые прохождения не скрываются никогда: назначение
     * уже выполнено, и история прохождений — не предложение что-то
     * принять. Опрос, добавленный пациентом себе сам, тоже виден сразу.
     */
    fun isVisible(decisions: Map<String, String>, item: MySurveyItem): Boolean =
        !item.active || isOwnSurvey(item) || isAccepted(decisions, item)

    /** Список без непринятых назначений (порядок исходного списка). */
    fun visible(
        decisions: Map<String, String>,
        items: List<MySurveyItem>
    ): List<MySurveyItem> = items.filter { isVisible(decisions, it) }

    /**
     * Назначения, которые ждут решения: они скрыты из списка, и вкладка
     * «Мои опросы» говорит о них отдельной строкой — иначе пациент,
     * нажавший «Позже», видел бы пустой список и не понял, куда делся
     * опрос.
     */
    fun pending(
        decisions: Map<String, String>,
        items: List<MySurveyItem>
    ): List<MySurveyItem> = items.filterNot { isVisible(decisions, it) }

    /**
     * «Принять опрос»: опрос становится виден в списках.
     */
    fun accept(
        decisions: Map<String, String>,
        item: MySurveyItem
    ): Map<String, String> = set(decisions, key(item), ACCEPTED)

    /** Принять сразу несколько назначений (миграция, свой опрос). */
    fun acceptAll(
        decisions: Map<String, String>,
        items: List<MySurveyItem>
    ): Map<String, String> {

        var result = decisions

        items.forEach { item -> result = accept(result, item) }

        return result
    }

    /** «Отклонить»: опрос скрыт, как и после «Позже», но решение записано. */
    fun decline(
        decisions: Map<String, String>,
        item: MySurveyItem
    ): Map<String, String> = set(decisions, key(item), DECLINED)

    /** Запись решения по ключу; невалидное значение не пишется. */
    fun set(
        decisions: Map<String, String>,
        key: String,
        decision: String
    ): Map<String, String> {

        val cleanKey = key.trim()
        val cleanDecision = normalizeDecision(decision) ?: return decisions

        if (cleanKey.isEmpty()) return decisions
        if (decisions[cleanKey] == cleanDecision) return decisions

        return LinkedHashMap(decisions).apply { put(cleanKey, cleanDecision) }
    }

    /** Решение или null, если оно не из этого словаря. */
    fun normalizeDecision(raw: String?): String? =
        when (raw?.trim()) {
            ACCEPTED -> ACCEPTED
            DECLINED -> DECLINED
            else -> null
        }

    /**
     * Шаблоны, прохождения которых на Главной показывать нельзя: у них
     * есть текущее назначение без решения «принято».
     *
     * Ключи текущих назначений — это набор «виденного» из
     * [AssignmentWatch] (`шаблон|assignedAt`), он же читается фоновым
     * воркером и окном назначения. Если по ключу решения нет вообще
     * (пациент нажал «Позже») или записано «отклонено», опрос скрыт.
     *
     * Шаблон считается видимым, если хотя бы один его текущий ключ
     * принят: лучше показать опрос, который пациент уже принимал, чем
     * спрятать его из-за переотправки назначения с новым `assignedAt`
     * (у части шаблонов сервер обновляет момент назначения при
     * переопубликации).
     */
    fun hiddenTemplates(
        assignmentKeys: Set<String>,
        decisions: Map<String, String>
    ): Set<String> {

        if (assignmentKeys.isEmpty()) return emptySet()

        val accepted = assignmentKeys.filter { decisions[it] == ACCEPTED }

        val templates = assignmentKeys
            .map(::templateOfKey)
            .filter { it.isNotEmpty() }
            .toSet()

        if (accepted.isEmpty()) return templates

        val visible = accepted.map(::templateOfKey).toSet()

        return templates - visible
    }

    /**
     * Скрывать ли прохождение на Главной (v288).
     *
     * Скрывается только **незавершённое** прохождение шаблона с
     * непринятым назначением. Завершённое прохождение — история
     * пациента, а не предложение что-то принять: если врач назначил
     * опрос повторно, уже пройденная карточка не должна исчезать с
     * Главной (раньше исчезала). Это то же правило, что у
     * [isVisible]: «завершённые прохождения не скрываются никогда».
     *
     * @param hiddenTemplates результат [hiddenTemplates]
     * @param templateId      шаблон прохождения; null — строка кэша до
     *        v179, по ней решение не проверить, поэтому не скрываем
     * @param completed       прохождение завершено
     */
    fun hidesProgress(
        hiddenTemplates: Set<String>,
        templateId: String?,
        completed: Boolean
    ): Boolean {

        if (templateId == null) return false
        if (completed) return false

        return templateId in hiddenTemplates
    }

    /**
     * Миграция v259: всё, что было известно до обновления, считается
     * принятым.
     *
     * У существующего пациента в prefs уже лежит набор «виденного»
     * ([com.example.healthdiary.core.storage.PreferencesStore.assignmentSeenKeys])
     * — это и есть назначения, которые он видел до обновления. Без этой
     * миграции список «Мои опросы» и Главная опустели бы сразу после
     * обновления приложения, пока пациент не примет каждый опрос заново.
     *
     * @param seenKeys ключи назначений, известных до обновления
     */
    fun acceptedFromKeys(seenKeys: Set<String>): Map<String, String> {

        val result = LinkedHashMap<String, String>()

        seenKeys.forEach { key ->
            val cleanKey = key.trim()
            if (cleanKey.isNotEmpty()) result[cleanKey] = ACCEPTED
        }

        return result
    }

    /**
     * То же, что [hiddenTemplates], но с учётом миграции.
     *
     * Пока миграция v259 не выполнена, не скрывается **ничего**: у
     * обновлённого приложения без сети решений ещё нет, а набор
     * «виденного» полон — Главная показала бы «На сегодня опросов нет»
     * вместо опросов пациента. Первое успешное чтение списка миграцию
     * выполняет, поэтому к моменту, когда пациент может нажать «Позже»,
     * скрытие уже работает.
     *
     * @param migrated миграция «всё до обновления принято» уже выполнена
     */
    fun hiddenTemplates(
        assignmentKeys: Set<String>,
        decisions: Map<String, String>,
        migrated: Boolean
    ): Set<String> {
        if (!migrated) return emptySet()

        return hiddenTemplates(assignmentKeys, decisions)
    }

    /** Запись решений в prefs: набор строк `решение|ключ`. */
    fun encode(decisions: Map<String, String>): Set<String> =
        decisions.entries
            .mapNotNull { entry ->
                val decision = normalizeDecision(entry.value) ?: return@mapNotNull null
                val key = entry.key.trim()
                if (key.isEmpty()) null else "$decision$ENTRY_SEPARATOR$key"
            }
            .toSet()

    /**
     * Разбор решений из prefs. Битые строки пропускаются по одной:
     * испорченная запись не должна прятать или открывать остальные
     * опросы.
     */
    fun decode(raw: Set<String>?): Map<String, String> {

        if (raw.isNullOrEmpty()) return emptyMap()

        val result = LinkedHashMap<String, String>()

        raw.forEach { entry ->

            val decision = normalizeDecision(entry.substringBefore(ENTRY_SEPARATOR))
                ?: return@forEach

            val key = entry.substringAfter(ENTRY_SEPARATOR, "").trim()

            if (key.isNotEmpty()) result[key] = decision
        }

        return result
    }

    /**
     * Что делает ответ на окно назначения.
     *
     * Таблица намеренно отдельная от экрана: «Позже» и «Отклонить» НЕ
     * закрывают назначение окончательно (окно вернётся при следующей
     * проверке, напоминания продолжатся), а «Принять» закрывает и
     * записывает решение.
     */
    enum class Choice {

        /** «Позже»: отложить решение — опрос скрыт, окно вернётся. */
        LATER,

        /** «Принять опрос»: добавить в «Мои опросы» и больше не спрашивать. */
        ACCEPT,

        /** «Отклонить»: скрыть назначение, не добавляя в список. */
        DECLINE
    }

    /**
     * @param decision значение для карты решений; null — не записывать
     * @param closeDialog убрать назначение из очереди окон навсегда
     *        (окно больше не всплывёт); `false` — окно вернётся при
     *        следующей проверке, а напоминания о назначении продолжатся
     */
    data class Effect(
        val decision: String?,
        val closeDialog: Boolean
    )

    /** Правила ответов на окно назначения — одна таблица на все три кнопки. */
    fun effectOf(choice: Choice): Effect = when (choice) {

        Choice.LATER -> Effect(decision = null, closeDialog = false)

        Choice.ACCEPT -> Effect(decision = ACCEPTED, closeDialog = true)

        Choice.DECLINE -> Effect(decision = DECLINED, closeDialog = false)
    }
}
