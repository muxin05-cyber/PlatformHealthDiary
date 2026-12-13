package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.data.remote.dto.MySurveyItemDto
import com.example.healthdiary.data.remote.dto.SurveySearchItemDto

/**
 * Опрос пациента для вкладки «Мои опросы».
 *
 * Модель экрана, а не DTO: сервер отдаёт «сырые» коды (`access`,
 * `status`), а карточке нужны готовые подписи, признак «закрытый» и
 * момент последней активности. Перевод кодов в подписи живёт в
 * [SurveyFormatting] — чистых функциях, покрытых юнит-тестами.
 */
data class MySurveyItem(
    /** surveys.survey_templates.id. */
    val id: String,
    /**
     * `surveys.survey_templates.id` явным именем: по нему прохождение
     * находится точным совпадением с `SurveyInstanceDto.templateId`
     * (v179). null — сервер v176–v178, тогда работает прежний подбор
     * [pickSurveyInstance] по моменту начала, категории и числу вопросов.
     */
    val templateId: String?,
    val publicId: Int,
    val title: String,
    val description: String?,
    val category: String?,
    val authorName: String?,
    /** public | closed. */
    val access: String?,
    /** Есть незавершённое прохождение. */
    val active: Boolean,
    /** Статус последнего прохождения: PENDING | COMPLETED. */
    val status: String?,
    val questions: Int,
    /** Сколько прохождений было всего. */
    val runs: Int,
    val lastStartedAt: String?,
    val lastCompletedAt: String?,
    /**
     * Кто назначил: `clinician` | `patient` | `system`
     * (см. [ASSIGNED_BY_CLINICIAN]). null — старый сервер: подпись
     * не показывается, а не подставляется догадка.
     */
    val assignedByKind: String? = null,
    /** «Фамилия И.О.» врача; null для «Вы сами»/«Система». */
    val assignedByDisplayName: String? = null,
    /** Время первого прохождения (ISO-8601); null — ещё не проходили. */
    val firstPassedAt: String? = null,
    /** Когда создано назначение (ISO-8601); null — старый сервер. */
    val assignedAt: String? = null,
    /** Инструкция к опросу; сейчас сервер её не присылает. */
    val instruction: String? = null,
    /**
     * Рекомендованное время прохождения `"HH:mm"` (v251).
     *
     * Первое время расписания назначения: врач указал его при
     * назначении, а для самостоятельно добавленного опроса оно взято
     * из расписания версии. null — времени нет или сервер старый.
     * Разбор строки и решение «напоминать / не напоминать» —
     * [SurveyReminderPrompt] и `SurveyReminderDecision`.
     */
    val recommendedTime: String? = null,
    /**
     * Локальное прохождение начато заново (v289).
     *
     * Ставится на экране из **локального кэша**: у шаблона есть
     * незавершённое прохождение (active/partial) на наступивший день,
     * даже если сервер всё ещё считает опрос завершённым (`active =
     * false`). Сценарий, из-за которого поле появилось: опрос пройден,
     * затем возобновлён — «Мои опросы» показывали «Пройден», хотя
     * пациент только что продолжил его.
     */
    val resumed: Boolean = false
) {

    /** Закрытый опрос: добавлен по коду или назначен врачом. */
    val isClosed: Boolean get() = access == ACCESS_CLOSED

    /**
     * Опрос ещё нужно проходить: сервер говорит «есть незавершённое»
     * **или** локально начато новое прохождение.
     *
     * Одно правило на карточку, группы списка и меню: иначе карточка
     * говорила бы «Пройден», а лежала бы в группе «Активные».
     */
    val isActive: Boolean get() = active || resumed

    /**
     * Момент последней активности — по нему сортируются карточки.
     * Завершение важнее начала: у завершённого прохождения оно есть
     * всегда, а `lastStartedAt` может прийти и без него.
     */
    val lastActivityIso: String? get() = lastCompletedAt ?: lastStartedAt

    /** Опрос уже проходили хотя бы раз. */
    val wasRun: Boolean get() = runs > 0

    companion object {
        const val ACCESS_PUBLIC = "public"
        const val ACCESS_CLOSED = "closed"

        /** Опрос назначил врач. */
        const val ASSIGNED_BY_CLINICIAN = "clinician"

        /** Пациент добавил опрос себе сам. */
        const val ASSIGNED_BY_PATIENT = "patient"

        /** Автор назначения неизвестен (старые/импортированные строки). */
        const val ASSIGNED_BY_SYSTEM = "system"
    }
}

/**
 * Карточка поиска для пациента.
 *
 * `codeRequired` приходит от сервера: закрытый опрос виден только по
 * точному ID и только карточкой «нужен код» — вопросы до ввода кода
 * не отдаются.
 */
data class SurveySearchItem(
    /** id шаблона: нужен для `take`. */
    val id: String,
    val publicId: Int,
    val title: String,
    val description: String?,
    val category: String?,
    val authorName: String?,
    val access: String?,
    val codeRequired: Boolean,
    val alreadyAdded: Boolean,
    val questions: Int
) {

    /** Закрытый опрос — добавляется только кодом доступа. */
    val isClosed: Boolean get() = access == MySurveyItem.ACCESS_CLOSED

    /** Нужен код: сервер прямо сказал, либо опрос закрыт. */
    val needsCode: Boolean get() = codeRequired || isClosed
}

/** Разбор ответа `GET api/surveys/mine`. */
fun MySurveyItemDto.toItem(): MySurveyItem = MySurveyItem(
    id = id,
    templateId = templateId,
    publicId = publicId,
    title = title,
    description = description,
    category = category,
    authorName = authorName,
    access = access,
    active = active,
    status = status,
    questions = questions,
    runs = runs,
    lastStartedAt = lastStartedAt,
    lastCompletedAt = lastCompletedAt,
    assignedByKind = assignedBy?.kind,
    assignedByDisplayName = assignedBy?.displayName,
    firstPassedAt = firstPassedAt,
    assignedAt = assignedAt,
    instruction = instruction,
    recommendedTime = recommendedTime
)

/**
 * Пометить карточки, у которых локально начато новое прохождение (v289).
 *
 * @param resumedTemplates ключи шаблонов, у которых последнее наступившее
 *        прохождение не завершено ([SurveyOccurrence.resumedTemplates])
 *
 * Признак ставится **только** там, где сервер уже сказал «завершён»:
 * у активного опроса карточка и так «К прохождению», и подменять её на
 * «Начат» нельзя — пациент мог ещё не ответить ни на один вопрос.
 *
 * Сопоставление — по `id` опроса: это `survey_templates.id`, тот же ключ,
 * что `templateId` прохождения (v179).
 */
fun List<MySurveyItem>.withResumedProgress(
    resumedTemplates: Set<String>
): List<MySurveyItem> {

    if (isEmpty() || resumedTemplates.isEmpty()) return this

    return map { item ->
        if (!item.active && !item.resumed && item.id in resumedTemplates) {
            item.copy(resumed = true)
        } else {
            item
        }
    }
}

/**
 * Разбор ответа `GET api/surveys/search`.
 */
fun SurveySearchItemDto.toItem(): SurveySearchItem = SurveySearchItem(
    id = id,
    publicId = publicId,
    title = title,
    description = description,
    category = category,
    authorName = authorName,
    access = access,
    codeRequired = codeRequired,
    alreadyAdded = alreadyAdded,
    questions = questions
)
