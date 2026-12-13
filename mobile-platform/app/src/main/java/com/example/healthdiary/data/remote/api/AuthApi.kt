package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.AuthResponseDto
import com.example.healthdiary.data.remote.dto.ChangePasswordRequestDto
import com.example.healthdiary.data.remote.dto.ConfirmPasswordRequestDto
import com.example.healthdiary.data.remote.dto.LoginRequestDto
import com.example.healthdiary.data.remote.dto.RegisterRequestDto
import com.example.healthdiary.data.remote.dto.RegisterResponseDto
import retrofit2.http.Body
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * Аутентификация на сервере.
 *
 * Вход возвращает токен и подтверждает идентификатор аккаунта;
 * регистрация — либо `{"message":…}` (новый/занятый адрес), либо
 * полный ответ с токеном (resume того же id). Локальный вход работает
 * и без сервера — это резервный путь, а не основной.
 */
interface AuthApi {

    /**
     * Регистрация на сервере.
     *
     * Ответ — одна из двух форм (см. [RegisterResponseDto]):
     *  - `{"message":…}` для нового и уже занятого адреса (токена нет);
     *  - полный `AuthResponseDto` с токеном — только resume того же
     *    клиентского id с совпавшими почтой и паролем.
     */
    @POST("api/auth/register")
    suspend fun register(
        @Body request: RegisterRequestDto
    ): RegisterResponseDto

    @POST("api/auth/login")
    suspend fun login(
        @Body request: LoginRequestDto
    ): AuthResponseDto

    @PUT("api/auth/password")
    suspend fun changePassword(
        @Body request: ChangePasswordRequestDto
    )

    /**
     * Выход: отзыв текущей серверной сессии.
     *
     * `authorization` передаётся явно: локальная сессия уже стёрта,
     * а токен нужен в заголовке. Ответ 204 — сессия отозвана;
     * 401 — токен уже недействителен (клиент ошибку игнорирует).
     *
     * Пароль здесь не нужен: отзывается ровно эта сессия, и обычный
     * выход работает без него даже офлайн.
     */
    @POST("api/auth/logout")
    suspend fun logout(
        @Header("Authorization") authorization: String
    )

    /**
     * Выход на всех устройствах: сервер удаляет **все** сессии аккаунта
     * (телефоны, планшеты, эмуляторы), включая ту, которой предъявлен
     * запрос.
     *
     * Тело `{"password":"…"}` обязательно: одного токена серверу мало.
     * В отличие от [logout], вызов не best-effort: результат нужен
     * пользователю. `204` — сессии отозваны; `400` — пароль не передан;
     * `401` — пароль неверный (ничего не отозвано) или токена сервер
     * уже не знает; сеть — `IOException`, операция не выполнена.
     */
    @POST("api/auth/logout-all")
    suspend fun logoutAll(
        @Header("Authorization") authorization: String,
        @Body request: ConfirmPasswordRequestDto
    )

    /**
     * Удаление аккаунта. Право пользователя на удаление данных
     * должно работать и на сервере, а не только на устройстве.
     *
     * `@HTTP(method = "DELETE", hasBody = true)` вместо `@DELETE`:
     * Retrofit-аннотация `@DELETE` тело не разрешает, а сервер требует
     * подтверждение паролем в теле `{"password":"…"}` — без него `400`,
     * при неверном `401` (и тогда на сервере не меняется ничего).
     *
     * `authorization` передаётся явно: локальные данные стираются
     * сразу, и токен к моменту фонового запроса уже удалён из
     * настроек — поэтому берём его заранее.
     */
    @HTTP(method = "DELETE", path = "api/auth/account/{accountId}", hasBody = true)
    suspend fun deleteAccount(
        @Path("accountId") accountId: String,
        @Header("Authorization") authorization: String? = null,
        @Body request: ConfirmPasswordRequestDto
    )
}
