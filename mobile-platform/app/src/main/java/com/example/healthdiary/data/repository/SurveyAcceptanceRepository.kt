package com.example.healthdiary.data.repository

import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.feature.surveys.domain.AssignmentAcceptance
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Принятие и отклонение назначений пациентом (v259).
 *
 * Хранилище — prefs на аккаунт (см.
 * [PreferencesStore.assignmentDecisions]); правила «когда опрос виден» —
 * чистые функции [AssignmentAcceptance]. Репозиторий только читает,
 * пишет и сообщает об изменениях.
 *
 * <h2>Почему сигнал об изменениях</h2>
 *
 * Скрытие непринятого опроса — общее для двух вкладок: «Мои опросы»
 * фильтруют список, а Главная — прохождения из локального кэша. Когда
 * пациент нажимает «Принять опрос», опрос должен появиться на Главной
 * сразу, а не после перезапуска: вкладка с Главной уже составлена и
 * сама ничего о решении не знает. Поэтому каждая запись поднимает
 * [changes], а Главная подписана.
 *
 * Состояние **не** кэшируется в памяти: prefs читаются на каждом
 * обращении (это чтение из памяти процесса), зато экран, воркер и окно
 * назначения видят одно и то же — расхождение кэшей здесь означало бы
 * «опрос то виден, то нет».
 */
class SurveyAcceptanceRepository(
    private val preferences: PreferencesStore
) {

    private val _changes = MutableStateFlow(0L)

    /**
     * Счётчик изменений: значение — не смысл, а повод перечитать.
     *
     * `StateFlow`, а не `SharedFlow`: подписчик, пришедший позже
     * (Главная составляет вкладку уже после решения), сразу получает
     * текущее значение и пересобирает список.
     */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** Решения по назначениям аккаунта: `шаблон|assignedAt → accepted|declined`. */
    fun decisions(accountId: String): Map<String, String> =
        AssignmentAcceptance.decode(preferences.assignmentDecisions(accountId))

    /** Опросы, которые можно показывать в списках. */
    fun visible(
        accountId: String,
        items: List<MySurveyItem>
    ): List<MySurveyItem> =
        AssignmentAcceptance.visible(decisions(accountId), items)

    /**
     * Шаблоны, прохождения которых на Главной показывать нельзя: их
     * текущее назначение ещё не принято.
     *
     * Ключи текущих назначений берутся из «виденного»
     * ([PreferencesStore.assignmentSeenKeys]) — это ровно те назначения,
     * которые сервер отдал в последней успешной проверке.
     *
     * Пока миграция v259 не выполнена, не скрывается **ничего**: иначе
     * первый запуск обновлённого приложения без сети (проверка
     * назначений ещё не прошла, решений нет, а набор «виденного» полон)
     * показал бы на Главной «На сегодня опросов нет» вместо опросов
     * пациента. Миграцию выполняет первая успешная проверка — та же, что
     * показывает окно назначения, поэтому к моменту, когда пациент может
     * нажать «Позже», скрытие уже работает.
     */
    fun hiddenTemplates(accountId: String): Set<String> =
        AssignmentAcceptance.hiddenTemplates(
            assignmentKeys = preferences.assignmentSeenKeys(accountId),
            decisions = decisions(accountId),
            migrated = preferences.isAssignmentAcceptanceMigrated(accountId)
        )

    /** «Принять опрос»: опрос становится видимым. */
    fun accept(accountId: String, item: MySurveyItem) {
        store(
            accountId = accountId,
            decisions = AssignmentAcceptance.accept(decisions(accountId), item)
        )
    }

    /** Принять несколько назначений (свой опрос, исходный набор). */
    fun acceptAll(accountId: String, items: List<MySurveyItem>) {

        if (items.isEmpty()) return

        store(
            accountId = accountId,
            decisions = AssignmentAcceptance.acceptAll(decisions(accountId), items)
        )
    }

    /** «Отклонить»: опрос остаётся скрытым, решение записывается. */
    fun decline(accountId: String, item: MySurveyItem) {
        store(
            accountId = accountId,
            decisions = AssignmentAcceptance.decline(decisions(accountId), item)
        )
    }

    /**
     * Запись решения по ключу назначения (таблица
     * [AssignmentAcceptance.effectOf]) — этим путём идут все три кнопки
     * окна.
     */
    fun setDecision(
        accountId: String,
        key: String,
        decision: String
    ) {
        store(
            accountId = accountId,
            decisions = AssignmentAcceptance.set(
                decisions = decisions(accountId),
                key = key,
                decision = decision
            )
        )
    }

    /**
     * Миграция v259: всё, что было известно до обновления, — принято.
     *
     * Выполняется один раз на аккаунт, при первой успешной проверке
     * назначений (её делает [SurveyAssignmentWatcher] — и экран, и
     * фоновая цепочка идут через него). Без этого обновление приложения
     * спрятало бы у существующих пациентов все уже назначенные опросы.
     */
    fun ensureMigrated(accountId: String, seenKeys: Set<String>) {

        if (preferences.isAssignmentAcceptanceMigrated(accountId)) return

        preferences.setAssignmentAcceptanceMigrated(accountId)

        if (seenKeys.isEmpty()) return

        store(
            accountId = accountId,
            decisions = decisions(accountId) +
                    AssignmentAcceptance.acceptedFromKeys(seenKeys)
        )
    }

    private fun store(accountId: String, decisions: Map<String, String>) {

        val entries = AssignmentAcceptance.encode(decisions)

        /* Без изменений — ни записи в prefs, ни лишней пересборки Главной. */
        if (entries == preferences.assignmentDecisions(accountId)) return

        preferences.setAssignmentDecisions(accountId, entries)

        _changes.value = _changes.value + 1
    }
}
