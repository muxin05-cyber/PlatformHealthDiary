package com.example.healthdiary.data.remote.api

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.net.InetSocketAddress

/**
 * Контракт `DELETE api/surveys/{templateId}/assignment` на живом
 * HTTP-обмене: локальный сервер отвечает ровно так же, как боевой —
 * `204 No Content` **без тела**.
 *
 * Это регрессия на ошибку «Response from ... was null but response body
 * type was declared as non-null». При non-null `Unit` Retrofit падал на
 * пустом теле, хотя назначение на сервере уже было снято. Теперь тело
 * не разбирается вовсе, а успех определяется по коду ответа.
 *
 * Android и сеть не нужны: поднимается `HttpServer` из JDK на
 * `127.0.0.1` с произвольным портом.
 */
class SurveysApiContractTest {

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    private val api: SurveysApi by lazy {

        /* Успешное удаление — так отвечает боевой сервер. */
        server.createContext("/api/surveys/t1/assignment") { exchange ->
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }

        /* Шаблона нет: сервер отвечает 404 с телом-ошибкой. */
        server.createContext("/api/surveys/t404/assignment") { exchange ->
            val body = """{"error":"Опрос не найден"}""".toByteArray()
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
    fun `204 без тела — успешный ответ, а не исключение`() = runBlocking {

        val response = api.removeAssignment("t1")

        assertEquals(204, response.code())
        assertTrue(response.isSuccessful)

        /* Тела нет вовсе — именно на этом раньше падал разбор. */
        assertNull(response.body())
    }

    @Test
    fun `404 — не исключение разбора, а ответ с кодом`() = runBlocking {

        val response = api.removeAssignment("t404")

        assertEquals(404, response.code())
        assertFalse(response.isSuccessful)
        assertNull(response.body())
    }
}
