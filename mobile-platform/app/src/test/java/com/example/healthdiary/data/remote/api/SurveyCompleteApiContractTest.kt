package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.RemoteSurveyCompleter
import com.example.healthdiary.data.remote.dto.SurveyCompletionDto
import com.example.healthdiary.data.repository.SurveyCompleteDecision
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.InetSocketAddress

/**
 * Контракт `POST api/surveys/{instanceId}/complete` на живом
 * HTTP-обмене (v270).
 *
 * Локальный сервер отвечает ровно так, как по контракту отвечает
 * боевой: `200 {"status":"completed","completedAt":…}`, `409` для
 * заброшенного прохождения, `404` для чужого. Android и сеть не нужны —
 * поднимается `HttpServer` из JDK на `127.0.0.1`.
 *
 * Что проверяется:
 *  • путь и метод собраны верно (`/api/surveys/{id}/complete`), тело
 *    успешного ответа разбирается в DTO;
 *  • `409`/`404` **не** превращаются в ошибку разбора: они приходят
 *    ответом с кодом, а решение по ним принимает `SurveyCompleteDecision`
 *    (снятие события с очереди, без повторов).
 */
class SurveyCompleteApiContractTest {

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** Пути, к которым обращались: проверка сборки URL. */
    private val requested = mutableListOf<String>()

    /** Методы обращений: завершение — именно `POST`. */
    private val methods = mutableListOf<String>()

    private val api: SurveysApi by lazy {

        /* Успех: так отвечает боевой сервер. */
        server.createContext("/api/surveys/i-ok/complete") { exchange ->
            requested += exchange.requestURI.path
            methods += exchange.requestMethod
            val body = """{"status":"completed","completedAt":"2026-11-22T12:00:00Z"}"""
                .toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        /* 409: прохождение заброшено (abandoned). */
        server.createContext("/api/surveys/i-conflict/complete") { exchange ->
            requested += exchange.requestURI.path
            methods += exchange.requestMethod
            val body = """{"error":"Survey is abandoned"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(409, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        /* 404: чужое прохождение. */
        server.createContext("/api/surveys/i-foreign/complete") { exchange ->
            requested += exchange.requestURI.path
            methods += exchange.requestMethod
            val body = """{"error":"Survey not found"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(404, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }

        server.start()

        Retrofit.Builder()
            .baseUrl("http://127.0.0.1:${server.address.port}/")
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(SurveysApi::class.java)
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun `200 с телом completed — успешный ответ с разобранным DTO`() =
        runBlocking {

            val response = api.completeSurvey("i-ok")

            assertEquals(200, response.code())
            assertTrue(response.isSuccessful)

            val body: SurveyCompletionDto? = response.body()
            assertNotNull(body)
            assertEquals("completed", body?.status)
            assertEquals("2026-11-22T12:00:00Z", body?.completedAt)
            assertTrue(body?.isCompleted == true)

            /* Путь и метод — как в контракте. */
            assertEquals("/api/surveys/i-ok/complete", requested.last())
            assertEquals("POST", methods.last())
        }

    @Test
    fun `409 приходит ответом, а не исключением разбора`() = runBlocking {

        val response = api.completeSurvey("i-conflict")

        assertEquals(409, response.code())
        assertFalse(response.isSuccessful)

        /*
         * Политика по коду: событие снимается с очереди, повтор не
         * делается. Экран к этому моменту уже показал итог — завершение
         * локальное.
         */
        val error = HttpException(response)
        assertEquals(
            SurveyCompleteDecision.Outcome.DROPPED,
            SurveyCompleteDecision.of(error)
        )
    }

    @Test
    fun `404 приходит ответом и тоже снимает событие`() = runBlocking {

        val response = api.completeSurvey("i-foreign")

        assertEquals(404, response.code())

        val error = HttpException(response)
        assertEquals(
            SurveyCompleteDecision.Outcome.DROPPED,
            SurveyCompleteDecision.of(error)
        )
    }

    @Test
    fun `отправитель поднимает HttpException только на не-2xx`() = runBlocking {

        val completer = RemoteSurveyCompleter(api)

        /* 2xx — обычный путь, без исключений. */
        completer.complete("i-ok")

        /* 409 — исключение с кодом для политики повторов. */
        val failure = runCatching { completer.complete("i-conflict") }
            .exceptionOrNull()

        assertTrue(failure is HttpException)
        assertEquals(409, (failure as HttpException).code())

        /* 404 — то же самое. */
        val notFound = runCatching { completer.complete("i-foreign") }
            .exceptionOrNull()

        assertTrue(notFound is HttpException)
        assertEquals(404, (notFound as HttpException).code())
    }
}
