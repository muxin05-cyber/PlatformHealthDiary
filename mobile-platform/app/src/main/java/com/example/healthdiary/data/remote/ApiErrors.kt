package com.example.healthdiary.data.remote

import com.google.gson.Gson
import retrofit2.HttpException
import java.io.IOException

/**
 * Текст ошибки для пользователя.
 *
 * Сервер отвечает JSON `{"error": "..."}` (кириллицей), и без разбора
 * тела пациент видел бы «HTTP 404» вместо «Код доступа не найден».
 * Поэтому сначала пробуем достать поле `error`, затем — общий текст
 * по коду ответа, и только в последнюю очередь — запасную строку.
 *
 * Текст исключения наружу не отдаём: там бывают URL и внутренние
 * подробности, а экраны медицинского приложения должны говорить
 * по-человечески.
 */
fun Throwable.toUserMessage(fallback: String): String = when (this) {

    is HttpException -> serverMessage() ?: when (code()) {
        401 -> "Сессия истекла — войдите заново"
        403 -> "Недостаточно прав для этого действия"
        404 -> "Не найдено"
        409 -> "Действие сейчас невозможно — попробуйте позже"
        429 -> "Слишком много попыток — подождите немного"
        in 500..599 -> "Сервер временно недоступен — попробуйте позже"
        else -> fallback
    }

    /*
     * Сеть: UnknownHostException, SocketTimeoutException, ConnectException
     * и т. п. — все наследники IOException.
     */
    is IOException -> "Нет подключения к серверу — проверьте интернет"

    else -> message?.takeIf { it.isNotBlank() } ?: fallback
}

private val gson = Gson()

/**
 * Текст поля `error` из ответа сервера (`null`, если тела нет или оно
 * другого формата).
 *
 * Нужен там, где один код ответа означает разные причины. Пример —
 * `401` после введения пароля: сервер отвечает `{"error":"Неверный
 * пароль"}` (пароль не подошёл) либо `{"error":"unauthorized"}`
 * (токен уже недействителен). По коду их не различить, по тексту —
 * можно, и пользователю показывается разное.
 */
fun Throwable.serverErrorText(): String? = (this as? HttpException)?.serverMessage()

private fun HttpException.serverMessage(): String? = runCatching {
    val body = response()?.errorBody()?.string() ?: return@runCatching null

    gson.fromJson(body, ServerError::class.java)?.error
}.getOrNull()?.takeIf { it.isNotBlank() }

/** Формат ошибки API: `{"error":"..."}`. */
private data class ServerError(val error: String?)
