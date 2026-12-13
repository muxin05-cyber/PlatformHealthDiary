package com.example.healthdiary.data.repository

import com.example.healthdiary.data.sync.SurveyCompletionState
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Правила очереди «прохождение завершено» (v270) — без Android и без
 * базы, как и [CompletionGuard].
 *
 * Что закреплено:
 *  • событие ставится один раз на прохождение (повторный финиш его не
 *    дублирует);
 *  • `complete` не обгоняет ответы;
 *  • `409`/`404` — ожидаемые исходы: событие снимается и **не**
 *    повторяется (иначе опрос «завершался» бы вечно);
 *  • нет сети и `5xx` — откладываются, `400`/`403`/`422` — окончательный
 *    отказ.
 */
class SurveyCompletionQueueTest {

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    // ── Постановка в очередь ───────────────────────────────────────

    @Test
    fun `первое завершение ставит событие в очередь`() {

        assertTrue(SurveyCompletionGuard.shouldEnqueue(existingState = null))
    }

    @Test
    fun `неотправленное событие не пересоздаётся`() {

        // Строка уже ждёт отправки (например, прохождение завершили
        // офлайн и вернулись на экран итога): второй записи не нужно,
        // но и мешать нечему.
        assertTrue(
            SurveyCompletionGuard.shouldEnqueue(SurveyCompletionState.PENDING)
        )
    }

    @Test
    fun `повторный финиш не дублирует закрытое событие`() {

        // Сервер уже знает о завершении: второй POST дал бы на сервере
        // второе событие (идемпотентность спасает от дубля в БД, но
        // лишний запрос и риск «пинг-понга» завершений не нужен).
        assertFalse(
            SurveyCompletionGuard.shouldEnqueue(SurveyCompletionState.SENT)
        )

        // `409`/`404`: прохождение заброшено или чужое. Повторять
        // бессмысленно — код ответа не изменится.
        assertFalse(
            SurveyCompletionGuard.shouldEnqueue(SurveyCompletionState.DROPPED)
        )

        // Окончательный отказ сервера.
        assertFalse(
            SurveyCompletionGuard.shouldEnqueue(SurveyCompletionState.FAILED)
        )
    }

    // ── Порядок: ответы, потом завершение ──────────────────────────

    @Test
    fun `complete отправляется только когда ответы уже на сервере`() {

        assertTrue(SurveyCompletionGuard.isReadyToSend(unsentAnswers = 0))

        // Ждут отправки, отложены или отклонены — событие ждёт.
        assertFalse(SurveyCompletionGuard.isReadyToSend(unsentAnswers = 1))
        assertFalse(SurveyCompletionGuard.isReadyToSend(unsentAnswers = 42))
    }

    // ── Разбор исхода ──────────────────────────────────────────────

    @Test
    fun `успешный ответ подтверждает завершение`() {

        assertEquals(
            SurveyCompleteDecision.Outcome.CONFIRMED,
            SurveyCompleteDecision.of(error = null)
        )
    }

    @Test
    fun `409 и 404 снимают событие и не повторяются`() {

        // 409: прохождение заброшено (abandoned) — завершать нечего.
        assertEquals(
            SurveyCompleteDecision.Outcome.DROPPED,
            SurveyCompleteDecision.of(httpError(409))
        )

        // 404: прохождение не принадлежит пациенту. Для ответов 404 —
        // временная ошибка (офлайн-регистрация), но `complete` уходит
        // только после успешной отправки ответов этого прохождения,
        // значит на сервере оно существует.
        assertEquals(
            SurveyCompleteDecision.Outcome.DROPPED,
            SurveyCompleteDecision.of(httpError(404))
        )
    }

    @Test
    fun `401 требует повторного входа`() {

        assertEquals(
            SurveyCompleteDecision.Outcome.SESSION_EXPIRED,
            SurveyCompleteDecision.of(httpError(401))
        )
    }

    @Test
    fun `сеть и 5xx откладываются`() {

        listOf(500, 502, 503, 504).forEach { code ->
            assertEquals(
                "HTTP $code",
                SurveyCompleteDecision.Outcome.RETRY,
                SurveyCompleteDecision.of(httpError(code))
            )
        }

        assertEquals(
            SurveyCompleteDecision.Outcome.RETRY,
            SurveyCompleteDecision.of(httpError(408))
        )
        assertEquals(
            SurveyCompleteDecision.Outcome.RETRY,
            SurveyCompleteDecision.of(httpError(429))
        )

        // Нет сети, таймаут, обрыв.
        assertEquals(
            SurveyCompleteDecision.Outcome.RETRY,
            SurveyCompleteDecision.of(IOException("нет сети"))
        )
    }

    @Test
    fun `прочие 4xx окончательны`() {

        listOf(400, 403, 422).forEach { code ->
            assertEquals(
                "HTTP $code",
                SurveyCompleteDecision.Outcome.FAILED,
                SurveyCompleteDecision.of(httpError(code))
            )
        }
    }

    // ── Журнал ─────────────────────────────────────────────────────

    @Test
    fun `причина для журнала не содержит идентификаторов`() {

        assertEquals("ok", SurveyCompleteDecision.reason(null))
        assertEquals("http_409", SurveyCompleteDecision.reason(httpError(409)))
        assertEquals("http_404", SurveyCompleteDecision.reason(httpError(404)))
        assertEquals("network", SurveyCompleteDecision.reason(IOException("x")))
    }
}
