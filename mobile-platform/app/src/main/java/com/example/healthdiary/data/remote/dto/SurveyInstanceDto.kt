package com.example.healthdiary.data.remote.dto

import com.example.healthdiary.feature.home.domain.model.SurveyType
import com.google.gson.annotations.SerializedName

data class SurveyInstanceDto(
    val id: String,
    val date: String,
    val status: String,
    val questionsTotal: Int,
    val questionsAnswered: Int,
    val questions: List<SurveyQuestionDto>,
    val surveyType: SurveyType,
    val category: String,
    /**
     * Реальный статус из БД сервера: active | partial | completed | abandoned.
     * Приходит с бэкенда; null — старая версия сервера.
     */
    val statusCode: String? = null,
    /**
     * Момент начала прохождения, ISO-8601 с зоной (сервер отдаёт UTC:
     * «2026-10-24T06:00:00Z»). Нужен режиму «несколько раз в день»:
     * в один день бывает несколько прохождений, и карточки должны
     * различаться временем. null — старая версия сервера.
     */
    val startedAt: String? = null,
    /**
     * Момент завершения прохождения (ISO-8601 с зоной) — v237.
     * Сервер отдаёт `completedAt`; раньше клиент его не читал, и
     * прохождение, завершённое на другом устройстве, попадало в кэш
     * с `completed_at = null`: дата завершения подменялась датой
     * слота, а «Пройденные» и серия дней могли считать не тот день.
     *
     * null — прохождение ещё не завершено или старый сервер.
     */
    val completedAt: String? = null,
    /**
     * `surveys.survey_templates.id` — опрос, по которому создано
     * прохождение (v179). По нему «Мои опросы» находят прохождение точным
     * совпадением с `MySurveyItemDto.templateId`. null — старый сервер
     * (v176–v178): тогда связь восстанавливается эвристиками.
     */
    val templateId: String? = null,
    /**
     * Название опроса (v192): заголовок шаблона/снимка версии с сервера.
     * Нужно «Статистике»: карточка опроса подписывается названием, а не
     * категорией — в одной категории бывает несколько шаблонов.
     * null — старый сервер или прохождение без шаблона: тогда подписью
     * остаётся `category` (fallback).
     */
    val title: String? = null,
    /**
     * Правила переходов (ветвления) опроса (v224). Аддитивное поле:
     * старый сервер его не присылает, и прохождение идёт линейно.
     *
     * Gson создаёт объект без вызова конструктора, поэтому у payload
     * из кэша старой версии поле окажется `null`, несмотря на
     * `emptyList()`; читатель кэша нормализует это через
     * `payload?.rules.orEmpty()`.
     */
    @SerializedName("rules")
    val rules: List<SurveyRuleDto> = emptyList(),
    /**
     * Адаптивный повтор (миграция 35): `full` — полный набор вопросов,
     * `focused` — короткий набор вопросов с низким баллом. null — старый
     * сервер или строка кэша без поля: прохождение считается полным.
     *
     * Имя поля совпадает с JSON сервера, префикс `get` не нужен.
     */
    @SerializedName("repeatType")
    val repeatType: String? = null,
    /**
     * Флаг сервера «прохождение короткое». Сериализуется как `isFocused`
     * (Gson по имени Kotlin-поля, без `get`-префикса). false — старый
     * ответ без поля: `JsonReader.nextBoolean()` на отсутствующем
     * значении даёт false, поэтому старые ответы не падают.
     *
     * Источник правды — [repeatType]; флаг оставлен отдельно, чтобы
     * клиент не выводил значение сам, а читал решение сервера.
     */
    @SerializedName("isFocused")
    val isFocused: Boolean = false,
    /**
     * Длина цикла адаптивного режима в днях: «Раз в 14 дней — полный
     * опрос». Текущая версия сервера это поле в прохождении не отдаёт
     * (настройка живёт в шаблоне), поэтому null — обычный случай:
     * подсказка тогда говорит «по итогам прошлого прохождения».
     * Альтернативное имя `cycleDays` — на случай, если сервер назовёт
     * поле так, как в настройках повтора.
     */
    @SerializedName(value = "repeatCycleDays", alternate = ["cycleDays"])
    val repeatCycleDays: Int? = null
)
