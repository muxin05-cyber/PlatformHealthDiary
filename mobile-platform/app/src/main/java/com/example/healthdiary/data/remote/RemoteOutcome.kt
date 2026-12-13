package com.example.healthdiary.data.remote

import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException

/**
 * Исход одного запроса к серверу — плоское перечисление того, что
 * вызывающему коду вообще нужно различать: получилось, сервер ответил
 * кодом, сети нет, случилось что-то ещё.
 *
 * Зачем: `try { api.…() } catch (e: HttpException) { … } catch (_:
 * IOException) { … } catch (_: Exception) { … }` был скопирован в
 * четырёх местах `ProfileRepository` и в двух `AuthRepository`, причём
 * в трёх копиях последняя ветка молча глотала ошибку без записи в
 * журнал. Здесь разбор сети/HTTP/I-O — в одном месте, а вызывающий
 * код пишет `when` по понятным случаям.
 */
sealed interface RemoteOutcome<out T> {

    /** Сервер ответил успешно. */
    data class Ok<T>(val value: T) : RemoteOutcome<T>

    /** Сервер ответил не-2xx; код нужен для решений (404, 412, 428…). */
    data class HttpError(val code: Int, val error: HttpException) :
        RemoteOutcome<Nothing>

    /** Сети нет или запрос не дошёл (`IOException` и наследники). */
    data object Network : RemoteOutcome<Nothing>

    /** Любая другая ошибка: разбор ответа, неожиданное состояние. */
    data class Unexpected(val error: Throwable) : RemoteOutcome<Nothing>
}

/**
 * Выполняет запрос и разбирает ошибку в [RemoteOutcome].
 *
 * Отмена корутины остаётся отменой: `CancellationException`
 * пробрасывается дальше, а не превращается в «нет сети».
 */
suspend fun <T> remoteOutcome(block: suspend () -> T): RemoteOutcome<T> = try {
    RemoteOutcome.Ok(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: HttpException) {
    RemoteOutcome.HttpError(code = error.code(), error = error)
} catch (_: IOException) {
    RemoteOutcome.Network
} catch (error: Exception) {
    RemoteOutcome.Unexpected(error)
}
