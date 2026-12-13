package com.example.healthdiary.data.repository

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto

/**
 * Сборка пакета ответов для очереди отправки.
 *
 * Прохождение с ветвлением может «переиграть» маршрут: пациент вернулся
 * назад и ответил иначе, после чего часть вопросов больше не задаётся.
 * Ответы, набранные на прежней ветке, остаются в памяти экрана — и без
 * этой фильтрации они уехали бы на сервер вместе с итоговым набором:
 * вопрос, который пациент на итоговом маршруте не видел, получил бы
 * ответ, прогресс опроса завысился бы, а врач увидел бы противоречивые
 * данные («переход «Нет» ведёт мимо вопроса, но ответ на него есть»).
 *
 * Поэтому в очередь уходят только ответы вопросов **текущего маршрута**
 * (история «Назад» плюс текущий вопрос). Всё остальное — след брошенной
 * ветки, и его место не в опроснике.
 *
 * Модуль чистый (без Android и БД), поэтому проверяется JVM-тестами.
 */
object AnswerSubmission {

    /**
     * Идентификаторы вопросов маршрута в порядке прохождения.
     *
     * @param questions вопросы прохождения
     * @param route индексы вопросов по порядку прохождения
     *              (`history` экрана плюс текущий индекс)
     */
    fun routeQuestionIds(
        questions: List<SurveyQuestionDto>,
        route: List<Int>
    ): List<String> = route.mapNotNull { index ->
        questions.getOrNull(index)?.surveyInstanceQuestionId
    }

    /**
     * Ответы только по маршруту: значения вопросов вне его отбрасываются.
     *
     * Порядок сохраняется тем, в котором вопросы проходились (а не тем,
     * как легли ключи в `Map`): от него зависит порядок строк в очереди
     * отправки и хронология, которую видит врач.
     */
    fun onRoute(
        answers: Map<String, String>,
        routeQuestionIds: List<String>
    ): Map<String, String> {

        /*
         * Маршрут неизвестен (пустой список) — отдать ответы как есть.
         * Терять прохождение из-за неизвестного маршрута нельзя:
         * пустой пакет сервер не примет, а «завершено без ответов»
         * выглядело бы как пройденный опрос.
         */
        if (routeQuestionIds.isEmpty()) return answers

        // LinkedHashMap: порядок маршрута — это порядок прохождения,
        // он же порядок строк в очереди отправки.
        val ordered = LinkedHashMap<String, String>(routeQuestionIds.size)

        routeQuestionIds.forEach { questionId ->
            answers[questionId]?.let { value -> ordered[questionId] = value }
        }

        return ordered
    }

    /**
     * Строки для очереди отправки: только вопросы, которые есть в
     * прохождении, со временем **своего** ответа.
     *
     * @param answeredAt моменты, когда пациент нажал «Далее» по вопросу.
     *        Для ответов, время которых неизвестно (продолжение
     *        прохождения после перезапуска), берётся [now]: сервер всё
     *        равно не примет отметку раньше начала прохождения.
     */
    fun toSavedAnswers(
        questions: List<SurveyQuestionDto>,
        answers: Map<String, String>,
        answeredAt: Map<String, Long>,
        now: Long
    ): List<SavedAnswer> = answers.mapNotNull { (questionId, value) ->

        val question = questions.firstOrNull {
            it.surveyInstanceQuestionId == questionId
        } ?: return@mapNotNull null

        SavedAnswer(
            questionId = questionId,
            questionText = question.text,
            answer = value,
            answeredAt = answeredAt[questionId] ?: now
        )
    }
}
