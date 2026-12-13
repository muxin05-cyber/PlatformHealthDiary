package com.example.healthdiary.data.remote

import com.example.healthdiary.core.telemetry.Breadcrumbs
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException

/**
 * Единый вид «результат запроса» для репозиториев.
 *
 * До этого каждый метод сам оборачивал вызов в
 * `runCatching { … }.recoverCatching { throw IllegalStateException(…) }`
 * — пятнадцать копий одинаковой пятнадцатистрочной обёртки в двух
 * репозиториях, с разными (и не всегда согласованными) правилами:
 * где-то текст исключения уходил в интерфейс, где-то нет.
 *
 * Правила теперь одни:
 *  • успех — `Result.success`;
 *  • любая ошибка — `Result.failure` с `IllegalStateException`, текст
 *    которого уже готов к показу ([toUserMessage]), а исходная ошибка
 *    лежит в `cause` (её разбирают, например, чтобы отличить `401`);
 *  • отмена корутины не результат, а отмена: `CancellationException`
 *    пробрасывается дальше. Раньше `runCatching` глотал её и возвращал
 *    «ошибку загрузки» на закрытом экране.
 *
 * Один рабочий процесс. Здесь же пишется техническая метка журнала
 * действий (`http:<code>:<path>`) — это единственное место, где HTTP-код
 * запроса становится виден без разбора каждого экрана.
 *
 * @param messageOf текст для пользователя из исходной ошибки
 * @param path путь запроса **без query и без идентификаторов**
 *        (`api/surveys/catalog`); `null` — метку не писать
 */
suspend fun <T> remoteResult(
    messageOf: (Throwable) -> String,
    path: String? = null,
    block: suspend () -> T
): Result<T> = try {

    val value = block()

    if (path != null) {
        Breadcrumbs.event("http:200:${path.substringBefore('?')}")
    }

    Result.success(value)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {

    if (path != null) breadcrumbFailure(path.substringBefore('?'), error)

    Result.failure(IllegalStateException(messageOf(error), error))
}

/**
 * То же с постоянным текстом ошибки: `messageOf` — сообщение по
 * умолчанию для [toUserMessage] (серверный `{"error":"…"}` важнее).
 */
suspend fun <T> remoteResult(
    errorText: String,
    path: String? = null,
    block: suspend () -> T
): Result<T> = remoteResult(
    messageOf = { error -> error.toUserMessage(errorText) },
    path = path,
    block = block
)

/**
 * Метка отказа запроса в журнале действий.
 *
 * HTTP-код — главное, что нужно при разборе «почему не грузится»;
 * сетевые сбои отделены как `error:network`. Прочие ошибки пишутся
 * именем класса: текст исключения может содержать данные из ответа.
 */
internal fun breadcrumbFailure(path: String, error: Throwable) {

    when (error) {
        is HttpException -> Breadcrumbs.event("http:${error.code()}:$path")
        is IOException -> Breadcrumbs.event("error:network", path)
        else -> Breadcrumbs.event("error:${error.javaClass.simpleName}", path)
    }
}
