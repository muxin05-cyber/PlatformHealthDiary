package com.example.healthdiary.data.remote.dto

/**
 * Одно завершённое прохождение для истории статистики
 * (`GET api/statistics/history`).
 *
 * Сервер отдаёт историю отдельным списком, и с новой версией контракта
 * здесь лежат **только опросы, которые больше не актуальны**: удалённые
 * пациентом (`removed`) или с истёкшим сроком назначения (`expired`).
 * Активные опросы в историю не попадают — они видны в «Моих опросах»
 * и в сводке. Клиент фильтрует повторно
 * ([com.example.healthdiary.feature.statistics.domain.inactiveHistoryGroups]):
 * старый сервер мог прислать всё подряд.
 *
 * Все поля nullable намеренно: контракт новый, старый сервер отвечает
 * `404`, а частично заполненный ответ не должен ронять экран. Разбор
 * в доменную модель — [com.example.healthdiary.feature.statistics.domain.toHistoryEntry],
 * там же подписи, период и порядок карточек.
 *
 * @param templateId опрос, по которому создано прохождение
 * @param title      название опроса на момент прохождения
 * @param category   человекочитаемая категория («Неврология»)
 * @param completedAt момент завершения в ISO-8601 (`2026-11-05T17:00:00Z`)
 * @param answers    сколько вопросов отвечено
 * @param total      сколько вопросов в опросе
 * @param status     статус прохождения с сервера (`COMPLETED` и т. п.):
 *        в истории показываются только завершённые, поэтому поле не
 *        выводится, но сохраняется в контракте
 * @param removed    опрос удалён пациентом из «Моих опросов», история
 *        при этом сохранена
 * @param expired    у назначения опроса прошла дата окончания, поэтому
 *        прохождение больше не актуально. Поля может не быть — старый
 *        сервер его не присылал, и это «не истёк»
 */
data class StatisticsHistoryItemDto(
    val templateId: String? = null,
    val title: String? = null,
    val category: String? = null,
    val completedAt: String? = null,
    val answers: Int? = null,
    val total: Int? = null,
    val status: String? = null,
    val removed: Boolean? = null,
    val expired: Boolean? = null
)
