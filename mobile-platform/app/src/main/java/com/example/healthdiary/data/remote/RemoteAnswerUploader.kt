package com.example.healthdiary.data.remote

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.api.SurveysApi
import com.example.healthdiary.data.remote.dto.AnswerDto
import com.example.healthdiary.data.repository.PendingAnswer
import com.example.healthdiary.data.sync.AnswerUploader

/**
 * Отправка ответов на сервер.
 *
 * Ответы одного опроса уходят одним запросом: на плохой связи
 * шесть отдельных POST вместо одного — это шесть шансов оборваться
 * и в шесть раз больше времени в эфире.
 *
 * Ключ идемпотентности (`clientId`) передаётся в теле: сервер
 * обязан хранить его с уникальным индексом, чтобы повтор после
 * обрыва не создал дубликат.
 */
class RemoteAnswerUploader(
    private val api: SurveysApi
) : AnswerUploader {

    override suspend fun upload(answers: List<PendingAnswer>) {

        if (answers.isEmpty()) return

        val surveyId = answers.first().surveyId

        api.postAnswers(
            surveyId = surveyId,
            answers = answers.map { answer ->
                AnswerDto(
                    clientId = answer.clientId,
                    questionText = answer.questionText,
                    answerValue = answer.answer,
                    surveyInstanceQuestionId = answer.questionId,
                    /*
                     * Формат момента (`yyyy-MM-dd'T'HH:mm:ss.SSSXXX`) — общий
                     * с остальными датами приложения: раньше здесь был свой
                     * `SimpleDateFormat` на каждую отправку, то есть разбор
                     * локали и шаблона на каждый ответ.
                     */
                    answeredAt = DateFormats.isoInstant(answer.answeredAt)
                )
            }
        )
    }
}
