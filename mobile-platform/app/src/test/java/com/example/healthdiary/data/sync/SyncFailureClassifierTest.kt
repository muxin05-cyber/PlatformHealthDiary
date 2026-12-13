package com.example.healthdiary.data.sync

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Классификация ошибок отправки без Android и без сети.
 *
 * Это то самое место, из-за которого протухшая сессия раньше уходила
 * в вечный повтор: 401 попадал в «временные» вместе с 5xx.
 */
class SyncFailureClassifierTest {

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    @Test
    fun `401 - сессия истекла, а не временная ошибка`() {
        assertEquals(
            SyncFailureKind.SESSION_EXPIRED,
            SyncFailureClassifier.classify(httpError(401))
        )
    }

    @Test
    fun `404 - не найдено, повтор с ограничением`() {
        assertEquals(
            SyncFailureKind.NOT_FOUND,
            SyncFailureClassifier.classify(httpError(404))
        )
    }

    @Test
    fun `5xx, 408 и 429 временные`() {
        listOf(500, 502, 503, 599, 408, 429).forEach { code ->
            assertEquals(
                "код $code",
                SyncFailureKind.TRANSIENT,
                SyncFailureClassifier.classify(httpError(code))
            )
        }
    }

    @Test
    fun `нет сети - временная ошибка`() {
        assertEquals(
            SyncFailureKind.TRANSIENT,
            SyncFailureClassifier.classify(IOException("timeout"))
        )
    }

    @Test
    fun `остальные 4xx окончательные`() {
        listOf(400, 403, 409, 422).forEach { code ->
            assertEquals(
                "код $code",
                SyncFailureKind.PERMANENT,
                SyncFailureClassifier.classify(httpError(code))
            )
        }
    }

    @Test
    fun `описание ошибки не раскрывает адрес запроса`() {
        assertEquals("HTTP 401", SyncFailureClassifier.describe(httpError(401)))

        val network = SyncFailureClassifier.describe(IOException("нет сети"))

        assertEquals("нет сети", network)
    }

    @Test
    fun `лимит повторов 404 задан и понятен пользователю`() {

        assertTrue(SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS in 3..20)

        val text = SyncFailureClassifier.giveUpMessage()

        assertTrue(text.contains(SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS.toString()))
        assertTrue(text.contains("404"))
        assertTrue(text.contains("Повторить"))
    }
}
