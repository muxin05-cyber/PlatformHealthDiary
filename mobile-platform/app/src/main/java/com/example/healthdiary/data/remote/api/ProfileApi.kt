package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.ProfileDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * Медицинский профиль на сервере.
 *
 * PUT вызывается при сохранении профиля на устройстве
 * (или при появлении сети), GET — при входе, чтобы восстановить
 * данные после переустановки приложения или на новом телефоне.
 *
 * 404 на GET означает «на сервере профиля ещё нет»: это
 * нормальный сценарий для только что зарегистрированного
 * пользователя, приложение просто отправит локальные данные.
 *
 * PUT возвращает сохранённый профиль: сервер сам проставляет
 * `updatedAt`, и именно это время клиент запоминает как последнюю
 * серверную ревизию (без него разрешение конфликтов невозможно).
 *
 * С F-23 у сервера есть оптимистическая блокировка: при уже
 * существующем профиле PUT обязан нести `If-Match` с версией
 * (`updatedAt`, epoch millis), на которой основана правка — это
 * значение только что получено из GET. Сервер отвечает `412`, если
 * между GET и PUT профиль изменили с другого устройства, и `428`,
 * если профиль есть, а версии в запросе нет. `null` в `ifMatch`
 * означает «версию не отправлять» — так вызывается первый PUT, когда
 * GET ответил `404` и профиля на сервере ещё нет.
 */
interface ProfileApi {

    @GET("api/profile/{accountId}")
    suspend fun getProfile(
        @Path("accountId") accountId: String
    ): ProfileDto

    @PUT("api/profile/{accountId}")
    suspend fun putProfile(
        @Path("accountId") accountId: String,
        @Body profile: ProfileDto,
        @Header("If-Match") ifMatch: String?
    ): ProfileDto
}
