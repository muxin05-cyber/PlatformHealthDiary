package com.example.healthdiary.data.remote.dto

/**
 * Ответ на вопрос опроса.
 *
 * `clientId` — обязательный ключ идемпотентности: он генерируется
 * на устройстве и повторяется при ретраях. Сервер должен хранить
 * его с уникальным индексом, иначе после обрыва связи (типичный
 * случай для нестабильного мобильного интернета) ответ запишется
 * дважды.
 */
data class AnswerDto(
    val clientId: String,
    val questionText: String,
    val answerValue: String,
    val surveyInstanceQuestionId: String,
    val answeredAt: String
)
