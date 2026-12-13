package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey

/**
 * Есть ли сегодня что проходить.
 *
 * Напоминание «пора пройти опрос» бессмысленно, если:
 *  • все опросы на сегодня уже завершены;
 *  • на сегодня ничего не назначено;
 *  • доступные опросы заброшены/пропущены.
 *
 * Напоминание нужно, если есть хотя бы один **текущий** опрос (дата
 * уже наступила, срок не истёк) или **просроченный**, который ещё
 * можно открыть. Завершённые и заброшенные не считаются: первые
 * сделаны, вторые уже недоступны для прохождения.
 *
 * v251: та же проверка нужна напоминанию по конкретному опросу
 * ([hasWorkFor]) — пациент мог пройти его утром, и вечернее
 * напоминание только по этому опросу было бы шумом.
 *
 * Функции чистые (кэш опросов, момент времени), поэтому проверяются
 * JVM-тестом.
 */
object ReminderSurveyGate {

    fun hasWork(
        surveys: List<CachedSurvey>,
        now: Long
    ): Boolean {

        val todayIso = DateFormats.todayIso(now)

        return surveys.any { survey -> needsWork(survey, todayIso, now) }
    }

    /**
     * Есть ли что проходить **по этому опросу**.
     *
     * @param templateId `survey_templates.id` — тот же, по которому
     *        поставлен будильник
     *
     * Fail-open: если в кэше нет ни одного прохождения этого опроса
     * (кэш пуст или опрос ещё не попал в него), считаем, что
     * проходить есть что. Лучше напомнить, чем промолчать: сервер
     * создаёт прохождения по расписанию, и «пусто в кэше» не значит
     * «проходить нечего».
     */
    fun hasWorkFor(
        surveys: List<CachedSurvey>,
        templateId: String,
        now: Long
    ): Boolean {

        val matching = surveys.filter { it.templateId == templateId }

        if (matching.isEmpty()) return true

        val todayIso = DateFormats.todayIso(now)

        return matching.any { survey -> needsWork(survey, todayIso, now) }
    }

    private fun needsWork(
        survey: CachedSurvey,
        todayIso: String,
        now: Long
    ): Boolean {

        if (survey.isCompleted || survey.isAbandoned) return false

        val deadline = survey.effectiveDeadline()

        val isCurrent = survey.date <= todayIso &&
                (deadline == null || deadline >= now)

        val isOverdue = deadline != null && deadline < now

        return isCurrent || isOverdue
    }
}
