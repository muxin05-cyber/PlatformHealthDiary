package com.example.healthdiary.data.remote.dto

import com.google.gson.JsonObject

/**
 * Карточка опроса в пациентском каталоге (`GET api/surveys/catalog`).
 *
 * `taken` — у пациента уже есть активное назначение на этот опрос,
 * повторное «Взять» сервер обработает идемпотентно, но в интерфейсе
 * кнопка должна быть неактивна.
 */
data class CatalogItemDto(
    val id: String,
    val title: String,
    val description: String? = null,
    val category: String? = null,
    val questions: Int = 0,
    /** ISO-время последнего изменения шаблона; в UI пока не показывается. */
    val updatedAt: String? = null,
    val taken: Boolean = false
)

/**
 * Ответ на «взять себе» и на ввод кода доступа — одинаковая форма
 * у обоих путей.
 *
 * `schedule` намеренно `JsonObject`, а не типизированный класс:
 * расписание задаёт конструктор, и набор полей (`mode`, `time`,
 * `days`, `monthDay`, `custom`, `timezone`) может расшириться.
 * Жёсткий DTO ломал бы разбор ответа при первом же новом поле.
 */
data class AssignmentResultDto(
    val assignmentId: String,
    val templateId: String,
    val title: String,
    val schedule: JsonObject? = null
)

/** Тело запроса `POST api/surveys/redeem`. */
data class RedeemRequestDto(
    val code: String
)
