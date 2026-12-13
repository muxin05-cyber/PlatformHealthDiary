package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.AnswerDto
import com.example.healthdiary.data.remote.dto.AssignmentResultDto
import com.example.healthdiary.data.remote.dto.CatalogItemDto
import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto
import com.example.healthdiary.data.remote.dto.MySurveyItemDto
import com.example.healthdiary.data.remote.dto.RedeemRequestDto
import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
import com.example.healthdiary.data.remote.dto.SurveyCompletionDto
import com.example.healthdiary.data.remote.dto.SurveyInstanceDto
import com.example.healthdiary.data.remote.dto.SurveySearchItemDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface SurveysApi {

    /**
     * Прохождения на диапазон дат (сервер сам разворачивает расписание
     * назначений в конкретные дни). Даты — строки `yyyy-MM-dd`.
     */
    @GET("api/surveys")
    suspend fun getSurveys(
        @Query("from") from: String,
        @Query("to") to: String
    ): List<SurveyInstanceDto>

    /**
     * Совместимость со старым сервером: тот же список, но только за
     * сегодня. Оставлено, чтобы сборка работала с бэкендом без
     * нового эндпоинта; основной путь — [getSurveys].
     */
    @GET("api/surveys/today")
    suspend fun getTodaySurveys(
        @Query("userId") userId: String
    ): List<SurveyInstanceDto>

    @GET("api/surveys/{id}")
    suspend fun getSurveyById(
        @Path("id") surveyId: String
    ): SurveyInstanceDto

    /**
     * Ответы на опрос. Передаётся массив: один запрос на опрос
     * вместо запроса на каждый вопрос. `clientId` в каждом
     * элементе — ключ идемпотентности для безопасных повторов.
     */
    @POST("api/surveys/{id}/answers")
    suspend fun postAnswers(
        @Path("id") surveyId: String,
        @Body answers: List<AnswerDto>
    )

    /**
     * «Прохождение завершено» — отдельный вызов **после** успешной
     * отправки ответов ([postAnswers]).
     *
     * Зачем отдельный вызов. При ветвлении последний вопрос маршрута
     * не обязательно последний по списку, и сервер по одним ответам не
     * может отличить «пациент прошёл ветку до конца» от «пациент
     * остановился на середине и закрыл приложение». Раньше приложение
     * нигде об этом не сообщало.
     *
     * Идемпотентность: повторный вызов на завершённое прохождение
     * возвращает тот же `200` — поэтому очередь ответов и очередь
     * завершений можно безопасно повторять после обрыва связи.
     *
     * Тип — [Response], а не тело: `409` (прохождение заброшено) и
     * `404` (чужое прохождение) — **ожидаемые** исходы, а не сбой
     * разбора. Исключение на не-2xx поднимает
     * `RemoteSurveyCompleter`, где исход разбирается по коду.
     */
    @POST("api/surveys/{instanceId}/complete")
    suspend fun completeSurvey(
        @Path("instanceId") instanceId: String
    ): Response<SurveyCompletionDto>

    /**
     * Статистика по категориям опросов. Пациент определяется по токену,
     * поэтому `userId` не нужен: параметр оставлен только для старого
     * сервера, который его требовал. Сервер сверяет его с токеном.
     */
    @GET("api/statistics/categories")
    suspend fun getCategoriesStats(
        @Query("userId") userId: String? = null
    ): List<CategoryStatsDto>

    /**
     * Состояние каждого дня диапазона для календаря статистики.
     * Даты — ISO (`yyyy-MM-dd`); сервер принимает не больше 62 дней.
     */
    @GET("api/statistics/days")
    suspend fun getStatisticsDays(
        @Query("from") from: String,
        @Query("to") to: String
    ): List<DayStatsDto>

    /**
     * История прохождений: новые сверху, только опросы, которые больше
     * не актуальны.
     *
     * Зачем отдельный запрос. Основная статистика считается по опросам,
     * которые сейчас лежат в «Моих опросах»: удалённый или просроченный
     * опрос из неё исчезает, хотя прохождения и ответы остаются.
     * Здесь сервер отдаёт прохождения таких опросов: удалённых
     * пациентом (`removed`) и с истёкшим сроком назначения (`expired`).
     * Клиент фильтрует ответ повторно
     * ([com.example.healthdiary.feature.statistics.domain.inactiveHistoryGroups])
     * — старый сервер присылал всё, включая активные опросы.
     *
     * `limit` ограничивает список: история листается одним запросом,
     * а не постранично, и пятьдесят карточек — это уже далеко вглубь.
     */
    @GET("api/statistics/history")
    suspend fun getStatisticsHistory(
        @Query("limit") limit: Int? = null
    ): List<StatisticsHistoryItemDto>

    /** Каталог опубликованных опросов, доступных пациенту без врача. */
    @GET("api/surveys/catalog")
    suspend fun getCatalog(
        @Query("q") q: String? = null
    ): List<CatalogItemDto>

    /**
     * Поиск опросов пациентом (`v176`).
     *
     * Публичные ищутся по названию, имени врача и точному ID; закрытые
     * попадают в ответ **только** при точном совпадении 6-значного ID и
     * помечаются `codeRequired`. Пустой `q` — витрина всех публичных.
     */
    @GET("api/surveys/search")
    suspend fun searchSurveys(
        @Query("q") q: String? = null
    ): List<SurveySearchItemDto>

    /**
     * «Мои опросы»: назначенные врачом, добавленные из поиска и
     * открытые по коду, включая завершённые. Активные сервер отдаёт
     * первыми, но клиент всё равно сортирует сам — порядок не должен
     * зависеть от версии сервера.
     */
    @GET("api/surveys/mine")
    suspend fun getMySurveys(): List<MySurveyItemDto>

    /** «Взять себе»: идемпотентно, повторный вызов — то же назначение. */
    @POST("api/surveys/{id}/take")
    suspend fun takeSurvey(
        @Path("id") templateId: String
    ): AssignmentResultDto

    /**
     * Убрать опрос из «Моих опросов».
     *
     * Сервер гасит назначение и его расписание — новые прохождения
     * больше не создаются, — а история прохождений и ответы остаются
     * (на них ссылаются статистика и врач). Успешный ответ — `204 No
     * Content`: **тела нет вообще**. Поэтому тип — [Response]`<Unit>`,
     * а не `Unit`: с non-null `Unit` Retrofit падал на разборе
     * пустого тела («Response from ... was null but response body
     * type was declared as non-null»). Код проверяется в репозитории,
     * тело не читается.
     *
     * `204` приходит у любого успешного исхода, кроме отсутствующего
     * шаблона (`404`), поэтому повторное нажатие «Удалить» безопасно.
     */
    @DELETE("api/surveys/{templateId}/assignment")
    suspend fun removeAssignment(
        @Path("templateId") templateId: String
    ): Response<Unit>

    /** Ввод кода доступа, который врач передал пациенту. */
    @POST("api/surveys/redeem")
    suspend fun redeemCode(
        @Body request: RedeemRequestDto
    ): AssignmentResultDto
}
