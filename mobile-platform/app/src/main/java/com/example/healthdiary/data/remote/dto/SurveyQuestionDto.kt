package com.example.healthdiary.data.remote.dto

import com.google.gson.annotations.SerializedName

/**
 * Вопрос опроса.
 *
 * @param imageUrl необязательная иллюстрация к вопросу. Поддерживается
 *        три вида значения:
 *        - `http(s)://…` — картинка с сервера, кэшируется на устройстве;
 *        - `drawable:<имя>` — встроенный ресурс (используется в демо-опросах);
 *        - `null` — вопроса без иллюстрации.
 */
data class SurveyQuestionDto(
    val surveyInstanceQuestionId: String,
    val questionId: String,
    val text: String,
    val options: List<String>,
    val type: String,

    @SerializedName("imageUrl")
    val imageUrl: String? = null,

    /**
     * Код вопроса в версии шаблона (`Q1`, `Q3`, …). По нему правила
     * переходов ([SurveyRuleDto.fromQuestionCode] /
     * [SurveyRuleDto.toQuestionCode]) адресуют вопросы.
     * `null` — старый сервер или кэш до v224: маршрут идёт линейно.
     */
    val questionCode: String? = null
)
