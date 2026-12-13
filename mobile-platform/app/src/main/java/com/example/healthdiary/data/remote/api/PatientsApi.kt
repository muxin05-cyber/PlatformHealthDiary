package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.DoctorRequestDto
import com.example.healthdiary.data.remote.dto.PatientDoctorDto
import retrofit2.Response
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * Сторона пациента в модели согласия на добавление врача (v287).
 *
 * Отдельный интерфейс от [SurveysApi]: это своя сущность сервера
 * (`/api/patients/…`), хотя экран у неё общий — вкладка «Опросы».
 * Токен подставляет тот же интерцептор `RetrofitClient`, поэтому
 * «чужого» пациента в пути или теле передать нельзя: сервер берёт
 * пациента из связи с аккаунтом токена.
 *
 * Изменяющие методы возвращают `204 No Content` — тела нет вообще,
 * поэтому тип [Response]`<Unit>`, а не `Unit`: с non-null `Unit`
 * Retrofit падал на пустом теле («Response from … was null»). Успех
 * проверяется по коду, тело не читается.
 */
interface PatientsApi {

    /**
     * Запросы врачей, ожидающие ответа пациента: новые сверху.
     *
     * Отклонённые и уже подтверждённые запросы сервер не возвращает,
     * поэтому «не показывать отклонённый запрос» — свойство контракта,
     * а не логики экрана.
     */
    @GET("api/patients/doctor-requests")
    suspend fun doctorRequests(): List<DoctorRequestDto>

    /**
     * Подтвердить запрос: связь активна, врач видит данные пациента.
     *
     * Идемпотентно: повтор возвращает `204` без изменений. Чужой
     * `requestId` — `404`.
     */
    @POST("api/patients/doctor-requests/{requestId}/approve")
    suspend fun approveDoctorRequest(
        @Path("requestId") requestId: String
    ): Response<Unit>

    /**
     * Отклонить запрос: врач доступа не получает.
     *
     * Идемпотентно так же, как [approveDoctorRequest]: повтор — `204`.
     */
    @POST("api/patients/doctor-requests/{requestId}/decline")
    suspend fun declineDoctorRequest(
        @Path("requestId") requestId: String
    ): Response<Unit>

    /**
     * «Мои врачи»: подтверждённые связи (`pending = false`) и запросы,
     * ждущие ответа (`pending = true`).
     */
    @GET("api/patients/doctors")
    suspend fun doctors(): List<PatientDoctorDto>

    /**
     * Убрать врача из пациентов: доступ закрывается, история остаётся.
     *
     * Идемпотентно: несуществующий врач — тоже `204` (для пациента это
     * желаемое состояние).
     */
    @DELETE("api/patients/doctors/{doctorAccountId}")
    suspend fun removeDoctor(
        @Path("doctorAccountId") doctorAccountId: String
    ): Response<Unit>
}
