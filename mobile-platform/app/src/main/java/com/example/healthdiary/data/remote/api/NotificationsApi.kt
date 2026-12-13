package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.NotificationsResponse
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Уведомления пациенту.
 *
 * Отдельный интерфейс, а не метод в [SurveysApi]: уведомления — своя
 * сущность сервера (появится ещё, например, «врач изменил опрос»), и
 * смешивать их со списком опросов значило бы каждый раз трогать
 * большой интерфейс.
 *
 * Авторизация — обычный Bearer-токен сессии: его подставляет
 * интерцептор [com.example.healthdiary.data.remote.RetrofitClient],
 * поэтому здесь нет ни `userId`, ни токена.
 */
interface NotificationsApi {

    /**
     * Непрочитанные уведомления.
     *
     * `unreadOnly = true` — только те, о которых пациенту ещё не
     * сообщили: прочитанные хранить на клиенте не нужно. `limit`
     * ограничивает список: приложение показывает уведомления по одному,
     * и двадцать — это уже далеко вглубь.
     */
    @GET("api/notifications")
    suspend fun getNotifications(
        @Query("limit") limit: Int? = null,
        @Query("unreadOnly") unreadOnly: Boolean? = null
    ): NotificationsResponse

    /**
     * «Уведомление прочитано».
     *
     * Успешный ответ — `204 No Content`: **тела нет вообще**. Поэтому
     * тип — [Response]`<Unit>`, а не `Unit`: с non-null `Unit` Retrofit
     * падал бы на разборе пустого тела (та же регрессия, что была у
     * `DELETE api/surveys/{id}/assignment`). Код проверяется в
     * репозитории, тело не читается.
     *
     * Ошибка сети или сервера здесь не критична: уведомление уже
     * показано, а отметка «прочитано» повторится при следующем запуске
     * ([com.example.healthdiary.data.repository.NotificationsRepository.retryPendingReads]).
     */
    @POST("api/notifications/{id}/read")
    suspend fun markRead(
        @Path("id") id: Long
    ): Response<Unit>

    /**
     * «Прочитать всё» (необязательный endpoint).
     *
     * Может отсутствовать на старом сервере — тогда придёт `404`.
     * Клиент не считает это ошибкой экрана: отметки по одному
     * уведомлению уже ушли, а повторная попытка будет при следующем
     * запуске.
     */
    @POST("api/notifications/read-all")
    suspend fun markAllRead(): Response<Unit>
}
