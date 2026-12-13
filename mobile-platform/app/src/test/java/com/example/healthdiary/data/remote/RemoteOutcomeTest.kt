package com.example.healthdiary.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Разбор ошибок запроса — то, что раньше было шестью копиями
 * `try/catch` в двух репозиториях.
 *
 * Проверяется главное, ради чего разбор вынесен в одно место:
 *  • код ответа сервера доходит до вызывающего;
 *  • сеть отличается от «сервер ответил ошибкой»;
 *  • неожиданная ошибка не теряется, а возвращается как есть;
 *  • отмена корутины остаётся отменой, а не «нет сети».
 */
class RemoteOutcomeTest {

    @Test
    fun `успешный запрос возвращает значение`() = runBlocking {
        val outcome = remoteOutcome { "профиль" }

        assertEquals(RemoteOutcome.Ok("профиль"), outcome)
    }

    @Test
    fun `код ответа сервера сохраняется`() = runBlocking {
        val outcome = remoteOutcome<Unit> { throw httpError(412) }

        assertTrue(outcome is RemoteOutcome.HttpError)
        assertEquals(412, (outcome as RemoteOutcome.HttpError).code)
    }

    @Test
    fun `сетевая ошибка отличается от ответа сервера`() = runBlocking {
        assertEquals(
            RemoteOutcome.Network,
            remoteOutcome<Unit> { throw SocketTimeoutException("таймаут") }
        )

        assertEquals(
            RemoteOutcome.Network,
            remoteOutcome<Unit> { throw IOException("Интернет недоступен") }
        )
    }

    @Test
    fun `неожиданная ошибка не теряется`() = runBlocking {
        val error = IllegalStateException("битый JSON")

        val outcome = remoteOutcome<Unit> { throw error }

        assertTrue(outcome is RemoteOutcome.Unexpected)
        assertEquals(error, (outcome as RemoteOutcome.Unexpected).error)
    }

    @Test(expected = CancellationException::class)
    fun `отмена корутины не превращается в сетевую ошибку`(): Unit = runBlocking {
        remoteOutcome<Unit> { throw CancellationException("экран закрыт") }
    }

    @Test
    fun `ошибка Result несёт готовый текст и исходную причину`() = runBlocking {
        val result = remoteResult("Не удалось загрузить каталог опросов") {
            throw IOException("таймаут")
        }

        assertTrue(result.isFailure)

        val error = result.exceptionOrNull()

        assertEquals(
            "Нет подключения к серверу — проверьте интернет",
            error?.message
        )
        assertTrue(error?.cause is IOException)
    }

    @Test
    fun `текст ошибки сервера важнее запасного`() = runBlocking {
        val result = remoteResult("Не удалось загрузить каталог опросов") {
            throw httpError(409, "{\"error\":\"Опрос уже назначен\"}")
        }

        assertEquals("Опрос уже назначен", result.exceptionOrNull()?.message)
    }

    @Test
    fun `успешный Result не содержит ошибки`() = runBlocking {
        val result = remoteResult("ошибка") { 42 }

        assertEquals(42, result.getOrNull())
        assertNull(result.exceptionOrNull())
    }

    @Test
    fun `свой разбор текста работает поверх общего`() = runBlocking {
        val result = remoteResult<String>(
            messageOf = { error -> "свой текст: ${error.message}" }
        ) {
            throw IllegalStateException("причина")
        }

        assertEquals("свой текст: причина", result.exceptionOrNull()?.message)
    }

    /** HTTP-ошибка Retrofit без сети: тело ответа задаётся строкой. */
    private fun httpError(code: Int, body: String = ""): HttpException =
        HttpException(
            Response.error<Unit>(
                code,
                body.toResponseBody("application/json".toMediaType())
            )
        )
}
