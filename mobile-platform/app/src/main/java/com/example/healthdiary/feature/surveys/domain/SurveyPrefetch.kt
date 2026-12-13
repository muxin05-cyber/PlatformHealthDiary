package com.example.healthdiary.feature.surveys.domain

/**
 * Нужно ли обновить кэш прохождений, чтобы назначенные опросы
 * открывались без сети.
 *
 * Само определение опроса (вопросы, варианты, правила ветвления)
 * приходит не в списке «Мои опросы», а в прохождениях
 * (`GET api/surveys`) и ложится в локальный кэш. Значит, одного факта
 * «опрос назначен» мало: без закэшированного прохождения пациент,
 * открывший приложение без интернета, увидит «Прохождение не готово».
 *
 * Проверка отвечает на вопрос «есть ли для **активных** опросов
 * незавершённое прохождение в кэше». Если хотя бы для одного нет —
 * список назначений только что изменился (врач назначил опрос, пациент
 * ввёл код, добавил опрос из поиска), и определения надо догрузить
 * сразу, пока сеть есть.
 *
 * Функция чистая — покрыта JVM-тестами.
 */
object SurveyPrefetch {

    /**
     * @param items опросы пациента из `GET api/surveys/mine`
     * @param cached прохождения из локального кэша
     */
    fun needsRefresh(
        items: List<MySurveyItem>,
        cached: List<SurveyInstanceCandidate>
    ): Boolean {

        val active = items.filter { it.active }

        if (active.isEmpty()) return false

        /*
         * Завершённые и заброшенные прохождения не подходят: активный
         * опрос означает, что на сервере есть незакрытое прохождение,
         * и в кэше оно тоже должно быть незакрытым.
         */
        val unfinished = cached.filterNot { it.isCompleted || it.isAbandoned }

        return active.any { item ->
            pickSurveyInstance(
                candidates = unfinished,
                category = item.category,
                questionsTotal = item.questions,
                lastStartedAt = item.lastStartedAt,
                preferCompleted = false,
                templateId = item.templateId
            ) == null
        }
    }
}
