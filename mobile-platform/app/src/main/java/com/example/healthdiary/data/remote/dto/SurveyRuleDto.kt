package com.example.healthdiary.data.remote.dto

/**
 * Правило перехода (ребро ветвления) опроса с сервера.
 *
 * Сервер переводит числовые id вопросов конструктора в коды вопросов
 * ([SurveyQuestionDto.questionCode]), поэтому концы ребра — строки
 * вида `Q1`, `Q3`.
 *
 * @param fromQuestionCode код вопроса, из которого выходит ребро
 * @param toQuestionCode код вопроса, в который ведёт ребро
 * @param answer текст варианта ответа для вариантного выхода;
 *        пустая строка/`null` — выхода по варианту нет
 * @param optionIndex индекс варианта ответа, если ребро привязано
 *        к варианту; `null` — не задан
 * @param isFromTop `true` — общий выход с вопроса, а не выход
 *        конкретного варианта
 * @param kind `normal` | `condition`; `null` — старый сервер
 */
data class SurveyRuleDto(
    val fromQuestionCode: String? = null,
    val toQuestionCode: String? = null,
    val answer: String? = null,
    val optionIndex: Int? = null,
    val isFromTop: Boolean = false,
    val kind: String? = null
)
