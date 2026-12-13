package com.example.healthdiary.data.remote.dto

/**
 * Ответ `POST api/surveys/{instanceId}/complete`.
 *
 * Контракт (v270): успешный ответ — `200` с телом
 * `{"status":"completed","completedAt":"<ISO>"}`. Вызов идемпотентен:
 * повтор на уже завершённое прохождение возвращает тот же `200` с
 * исходным `completedAt`, поэтому клиент может спокойно повторять его
 * после обрыва связи.
 *
 * Тело разбирается, но решений не принимает: признак успеха — код
 * ответа (`2xx`), как и у удаления опроса. Тело нужно для журнала и
 * на случай, если сервер начнёт присылать подробности. Поля
 * необязательные: старый сервер мог ответить `200 {}`.
 */
data class SurveyCompletionDto(
    /** `completed` у боевого сервера. */
    val status: String? = null,

    /** Момент завершения на сервере (ISO-8601), если сервер его прислал. */
    val completedAt: String? = null
) {

    /** Сервер сказал, что прохождение завершено. */
    val isCompleted: Boolean
        get() = status?.trim()?.lowercase() == STATUS_COMPLETED

    companion object {
        const val STATUS_COMPLETED = "completed"
    }
}
