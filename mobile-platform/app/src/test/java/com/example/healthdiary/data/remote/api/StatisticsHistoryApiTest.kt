package com.example.healthdiary.data.remote.api

import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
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
 * Контракт `GET api/statistics/history` на живом HTTP-обмене.
 *
 * Проверяется ровно то, на чём чаще всего расходятся клиент и сервер:
 *  - параметр `limit` действительно уходит в запрос;
 *  - поля с `null`, `removed=true` и `expired=true` разбираются, а не
 *    роняют ответ (`/api/statistics/history` описывает контракт как
 *    «все поля nullable»);
 *  - порядок «новые сверху» — за сервером, а разбор не теряет строки.
 *
 * Android и сеть не нужны: поднимается `HttpServer` из JDK на
 * `127.0.0.1` с произвольным портом.
 */
class StatisticsHistoryApiTest {

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** Строка запроса последнего обращения — проверка параметров. */
    @Volatile
    private var lastQuery: String? = null

    private val api: SurveysApi by lazy {

        server.createContext("/api/statistics/history") { exchange ->

            lastQuery = exchange.requestURI.query

            val body = RESPONSE.toByteArray(Charsets.UTF_8)

            exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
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
    fun `limit уходит в запрос`() = runBlocking {

        api.getStatisticsHistory(limit = 50)

        assertEquals("limit=50", lastQuery)
    }

    @Test
    fun `строка истории разбирается со всеми полями`() = runBlocking {

        val first = api.getStatisticsHistory(limit = 50).first()

        assertEquals("t-1", first.templateId)
        assertEquals("Дневник головной боли", first.title)
        assertEquals("Неврология", first.category)
        assertEquals("2026-11-05T17:00:00Z", first.completedAt)
        assertEquals(8, first.answers)
        assertEquals(10, first.total)
        assertEquals("COMPLETED", first.status)
        assertFalse(first.removed == true)
        assertFalse(first.expired == true)
    }

    @Test
    fun `null поля не роняют разбор`() = runBlocking {

        val items = api.getStatisticsHistory(limit = 50)

        assertEquals(4, items.size)

        /*
         * Удалённый опрос: категорию сервер может не прислать,
         * `removed` — единственное, что отличает карточку.
         */
        val removed = items[1]

        assertEquals("t-2", removed.templateId)
        assertNull(removed.category)
        assertTrue(removed.removed == true)
        assertEquals(4, removed.answers)
        assertEquals(4, removed.total)

        /* Строка без необязательных полей — не повод терять прохождение. */
        val minimal: StatisticsHistoryItemDto = items[2]

        assertNull(minimal.templateId)
        assertNull(minimal.completedAt)
        assertNull(minimal.answers)
        assertFalse(minimal.removed == true)

        /* `expired` старый сервер не прислал — это «не истёк». */
        assertFalse(minimal.expired == true)
    }

    @Test
    fun `просроченная строка истории помечается`() = runBlocking {

        /*
         * Ответ уже только про неактуальные опросы: у назначения
         * прошла дата окончания, пациент его не удалял.
         */
        val expired = api.getStatisticsHistory(limit = 50)[3]

        assertEquals("t-4", expired.templateId)
        assertTrue(expired.expired == true)
        assertFalse(expired.removed == true)
    }

    private companion object {

        /*
         * Ответ боевого сервера в миниатюре: новые сверху, в истории
         * только неактуальные опросы — удалённый пациентом
         * (`removed = true`, категория не пришла) и с истёкшим сроком
         * (`expired = true`), а последний — старый сервер без служебных
         * полей.
         */
        const val RESPONSE = """
            [
              {
                "templateId": "t-1",
                "title": "Дневник головной боли",
                "category": "Неврология",
                "completedAt": "2026-11-05T17:00:00Z",
                "answers": 8,
                "total": 10,
                "status": "COMPLETED",
                "removed": false
              },
              {
                "templateId": "t-2",
                "title": "Сон",
                "completedAt": "2026-11-01T09:00:00Z",
                "answers": 4,
                "total": 4,
                "status": "COMPLETED",
                "removed": true
              },
              {
                "title": "Без служебных полей"
              },
              {
                "templateId": "t-4",
                "title": "Давление",
                "completedAt": "2026-10-20T09:00:00Z",
                "answers": 3,
                "total": 3,
                "status": "COMPLETED",
                "removed": false,
                "expired": true
              }
            ]
        """
    }
}
