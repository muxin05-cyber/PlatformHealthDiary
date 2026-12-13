package com.example.healthdiary.data.repository

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Разбор ответа `DELETE api/surveys/{templateId}/assignment` — без
 * Android, базы и сети.
 *
 * Это то место, из-за которого удаление опроса падало: сервер отвечает
 * `204 No Content` (тела нет), а метод API был объявлен с non-null
 * `Unit`, и Retrofit бросал NullPointerException ещё до проверки кода.
 * Поэтому успех считается по коду, а не по наличию тела.
 */
class SurveyRemovalTest {

    private fun httpError(
        code: Int,
        body: String = ""
    ): HttpException = HttpException(
        Response.error<Unit>(
            code,
            body.toResponseBody("application/json".toMediaType())
        )
    )

    @Test
    fun `204 без тела — успех`() {

        assertTrue(SurveyRemoval.isSuccessful(204))
    }

    @Test
    fun `любой 2xx — успех`() {

        listOf(200, 201, 202, 204, 299).forEach { code ->
            assertTrue("код $code", SurveyRemoval.isSuccessful(code))
        }
    }

    @Test
    fun `3xx и 4xx — не успех`() {

        listOf(300, 400, 401, 403, 404, 409, 500).forEach { code ->
            assertFalse("код $code", SurveyRemoval.isSuccessful(code))
        }
    }

    @Test
    fun `404 — опрос уже удалён, текст говорит что делать`() {

        val text = SurveyRemoval.messageFor(httpError(404))

        assertTrue(text.contains("не найден"))
        assertTrue(text.contains("Обновите список"))
    }

    @Test
    fun `404 с разбором сервера — показываем текст сервера`() {

        val text = SurveyRemoval.messageFor(
            httpError(404, """{"error":"Опрос не найден"}""")
        )

        assertEquals("Опрос не найден", text)
    }

    @Test
    fun `404 с телом не-JSON — все равно понятный текст`() {

        val text = SurveyRemoval.messageFor(httpError(404, "<html>not found</html>"))

        assertTrue(text.contains("Обновите список"))
    }

    @Test
    fun `401 — сессия истекла`() {

        assertEquals(
            "Сессия истекла — войдите заново",
            SurveyRemoval.messageFor(httpError(401))
        )
    }

    @Test
    fun `403 — недостаточно прав`() {

        assertEquals(
            "Недостаточно прав для этого действия",
            SurveyRemoval.messageFor(httpError(403))
        )
    }

    @Test
    fun `5xx — сервер временно недоступен`() {

        assertEquals(
            "Сервер временно недоступен — попробуйте позже",
            SurveyRemoval.messageFor(httpError(503))
        )
    }

    @Test
    fun `офлайн — отдельный текст про сеть`() {

        listOf(
            IOException("timeout"),
            UnknownHostException("survey-hub.ru"),
            SocketTimeoutException("connect timed out")
        ).forEach { error ->
            assertEquals(
                SurveyRemoval.OFFLINE_TEXT,
                SurveyRemoval.messageFor(error)
            )
        }

        assertTrue(SurveyRemoval.OFFLINE_TEXT.contains("сеть"))
        assertTrue(SurveyRemoval.OFFLINE_TEXT.contains("Проверьте подключение"))
    }

    @Test
    fun `неожиданная ошибка — ее собственный текст`() {

        assertEquals(
            "boom",
            SurveyRemoval.messageFor(IllegalStateException("boom"))
        )
    }

    @Test
    fun `пустое сообщение ошибки не оставляет пациента без подсказки`() {

        assertEquals(
            "Не удалось удалить опрос",
            SurveyRemoval.messageFor(RuntimeException())
        )
    }
}
