package com.example.healthdiary.data.repository

import com.example.healthdiary.core.notifications.SurveyReminderDecision
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.feature.surveys.domain.SurveyReminderPrompt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Решения пациента о напоминании по отдельным опросам (v251).
 *
 * Хранилище — те же prefs, что и глобальные настройки напоминаний
 * (`survey_reminder_times_v1`, JSON-строка `id → "HH:mm" | "off"`).
 * Решение живёт на устройстве: сервер о нём не знает и слать его не
 * должен — расписание врача и выбор пациента это разные вещи.
 *
 * Репозиторий держит карту в памяти (`StateFlow`), чтобы планировщику,
 * получателю будильника и экрану не читать prefs каждый раз. Запись
 * идёт через `SurveyReminderDecision.encode`: одна строка, стабильный
 * порядок ключей.
 */
class SurveyReminderRepository(
    private val preferences: PreferencesStore
) {

    private val _decisions = MutableStateFlow(
        SurveyReminderDecision.parse(preferences.surveyReminderDecisions)
    )

    /** Текущие решения: `templateId → "HH:mm" | "off"`. */
    val decisions: StateFlow<Map<String, String>> = _decisions.asStateFlow()

    /**
     * «Напоминать в это время»: запоминаем выбор пациента.
     *
     * @return false, если время не `"HH:mm"` (тогда решение не пишется)
     */
    fun agree(templateId: String, time: String): Boolean {

        val key = templateId.trim()
        val normalized = SurveyReminderDecision.normalizeTime(time) ?: return false

        if (key.isEmpty()) return false

        store(_decisions.value + (key to normalized))

        return true
    }

    /** «Без напоминания»: запоминаем отказ, вопрос больше не задаётся. */
    fun decline(templateId: String) {

        val key = templateId.trim()

        if (key.isEmpty()) return

        store(_decisions.value + (key to SurveyReminderDecision.OFF))
    }

    /**
     * «Оставить мои напоминания» (v253): запоминаем, что отдельное
     * правило по этому опросу пациенту не нужно.
     *
     * Ключевое отличие от [decline]: напоминания **не** отключаются —
     * расписание из настроек приложения продолжает работать как есть.
     * Отдельного будильника на рекомендованное время не создаётся
     * (значение `"keep"` планировщик пропускает: времени в нём нет),
     * уже существующие правила по другим опросам не трогаются, а
     * вопрос по этому опросу больше не задаётся.
     */
    fun keepCurrent(templateId: String) {

        val key = templateId.trim()

        if (key.isEmpty()) return

        store(_decisions.value + (key to SurveyReminderDecision.KEEP))
    }

    /**
     * «Позже» / «Отклонить» в окне нового назначения (v258): вопрос о
     * рекомендованном времени откладывается до тех пор, пока пациент не
     * откроет опрос.
     *
     * Отдельного будильника не создаёт: `"later"` — не время, и
     * планировщик его пропускает так же, как `"off"` и `"keep"`.
     */
    fun postpone(templateId: String) {

        val key = templateId.trim()

        if (key.isEmpty()) return

        store(
            SurveyReminderPrompt.postpone(
                decisions = _decisions.value,
                templateId = key
            )
        )
    }

    /**
     * Опрос открыт: снимаем отметку «отложено», и вопрос о напоминании
     * снова может быть задан. Ответы «напоминать в 09:00», «оставить
     * как в настройках» и «не напоминать» не трогаются.
     */
    fun resumeAfterOpen(templateId: String) {

        val key = templateId.trim()

        if (key.isEmpty()) return

        store(
            SurveyReminderPrompt.resumeAfterOpen(
                decisions = _decisions.value,
                templateId = key
            )
        )
    }

    /**
     * Опрос удалён — решение и напоминание больше не нужны.
     *
     * Вызывается после успешного удаления: без этого будильник по
     * удалённому опросу продолжал бы приходить.
     */
    fun forget(templateId: String) {

        val key = templateId.trim()

        if (key.isEmpty() || key !in _decisions.value) return

        store(_decisions.value - key)
    }

    /**
     * Заменяет карту целиком.
     *
     * Нужен для тихого обновления времени, когда врач поменял
     * рекомендованное время (`SurveyReminderPrompt.refreshTimes`).
     * Пишем только при реальном изменении: иначе каждый возврат на
     * вкладку переписывал бы prefs.
     */
    fun replaceAll(decisions: Map<String, String>) {

        if (decisions == _decisions.value) return

        store(decisions)
    }

    private fun store(decisions: Map<String, String>) {

        /*
         * Без изменений — ни записи в prefs, ни уведомления планировщику:
         * «Позже» по уже отложенному опросу и открытие опроса без
         * отметки не должны переписывать файл настроек.
         */
        if (decisions == _decisions.value) return

        preferences.surveyReminderDecisions = SurveyReminderDecision.encode(decisions)

        _decisions.value = decisions
    }
}
