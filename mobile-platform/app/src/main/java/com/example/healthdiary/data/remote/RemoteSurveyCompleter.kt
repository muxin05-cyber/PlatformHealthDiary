package com.example.healthdiary.data.remote

import com.example.healthdiary.data.remote.api.SurveysApi
import com.example.healthdiary.data.sync.SurveyCompleter
import retrofit2.HttpException

/**
 * Отправка «прохождение завершено» на сервер (v270).
 *
 * Вызов делается **после** того, как ответы прохождения уже приняты
 * сервером: очередь ответов и очередь завершений разбирает одна
 * синхронизация, и `complete` берётся только когда по прохождению не
 * осталось неотправленных ответов (см. `SyncCoordinator`).
 *
 * Почему ошибки поднимаются исключением, а не возвращаются значением.
 * `409`/`404` — не сбой разбора, а **ожидаемые** исходы: прохождение
 * заброшено или принадлежит другому пациенту. Их разбирает
 * `SurveyCompleteDecision` по коду, а не этот класс: политика повторов
 * должна быть в одном месте и проверяться тестами без сети. Тело
 * успешного ответа здесь не читается — признак успеха это код `2xx`
 * (контракт: `200 {"status":"completed",…}`, повтор идемпотентен).
 */
class RemoteSurveyCompleter(
    private val api: SurveysApi
) : SurveyCompleter {

    override suspend fun complete(surveyId: String) {

        if (surveyId.isBlank()) return

        val response = api.completeSurvey(surveyId)

        /*
         * Response, а не тело: иначе не-2xx пришло бы исключением
         * разбора Retrofit, а нам нужен код ответа. HttpException
         * собираем сами — дальше его разбирает решение по коду.
         */
        if (!response.isSuccessful) throw HttpException(response)
    }
}
