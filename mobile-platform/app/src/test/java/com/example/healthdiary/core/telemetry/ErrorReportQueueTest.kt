package com.example.healthdiary.core.telemetry

import com.example.healthdiary.core.util.DateFormats
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Очередь отчётов об ошибках и её отправка.
 *
 * Проверяется поведение без Android и без сети: отчёт переживает
 * офлайн-момент, повторная постановка не создаёт дубль, а суточная
 * квота в 20 отправок соблюдается и сбрасывается на следующий день.
 */
class ErrorReportQueueTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val start = 1_700_000_000_000L

    private fun queue(capacity: Int = ErrorReportQueue.DEFAULT_CAPACITY): ErrorReportQueue =
        ErrorReportQueue(
            directory = File(temporaryFolder.root, "pending"),
            capacity = capacity
        )

    private fun budget(
        limit: Int = TelemetryPolicy.DAILY_LIMIT,
        clock: () -> Long = { start }
    ): SendBudget = SendBudget(
        file = File(temporaryFolder.root, "budget.properties"),
        limit = limit,
        clock = clock
    )

    private fun payload(index: Int): ErrorReportPayload = ErrorReportPayload(
        clientId = "a".repeat(AnonymousClientId.LENGTH),
        appVersion = "1.27",
        versionCode = 28,
        osVersion = "10 (API 29)",
        device = "Test Device",
        kind = ErrorReportPayload.KIND_CRASH,
        errorType = "java.lang.IllegalStateException",
        message = "boom $index",
        stack = "stack $index",
        occurredAt = DateFormats.isoInstant(start + index * 1000L),
        breadcrumbs = listOf(
            BreadcrumbPayload(
                at = DateFormats.isoInstant(start + index * 1000L),
                name = "screen:home",
                detail = null
            )
        )
    )

    @Test
    fun `отчёт кладётся в файл и не принимается повторно`() {

        val queue = queue()
        val report = payload(1)

        assertTrue(queue.enqueue(report))
        assertFalse("тот же отчёт не должен появиться дважды", queue.enqueue(report))

        assertEquals(1, queue.size())
        assertEquals(1, queue.pending().size)
        assertTrue(queue.contains(report))

        val stored = queue.pending().single().payload

        assertEquals(report.errorType, stored.errorType)
        assertEquals(report.occurredAt, stored.occurredAt)
        assertEquals("screen:home", stored.breadcrumbs.single().name)
    }

    @Test
    fun `ожидающие отчёты отдаются старыми первыми`() {

        val queue = queue()

        queue.enqueue(payload(3))
        queue.enqueue(payload(1))
        queue.enqueue(payload(2))

        assertEquals(
            listOf("boom 1", "boom 2", "boom 3"),
            queue.pending().map { it.payload.message }
        )
    }

    @Test
    fun `отправленный отчёт исчезает из очереди`() {

        val queue = queue()
        val report = payload(1)
        queue.enqueue(report)

        val id = queue.pending().single().id
        queue.remove(id)

        assertEquals(0, queue.size())
    }

    @Test
    fun `офлайн оставляет отчёт в очереди и повтор уходит после появления сети`() =
        runBlocking {

            val queue = queue()
            val sent = mutableListOf<ErrorReportPayload>()
            var online = false

            val sender = ErrorReportSender(
                queue = queue,
                budget = budget(),
                send = { report ->
                    if (!online) throw IOException("нет сети")
                    sent += report
                }
            )

            queue.enqueue(payload(1))

            val offline = sender.flush()

            assertEquals(0, offline.sent)
            assertTrue("ошибка сети должна быть видна вызывающему", offline.failed)
            assertEquals("отчёт не должен потеряться", 1, queue.size())
            assertEquals("квота не тратится на неудачу", 0, budget().sentToday())

            online = true

            val retry = sender.flush()

            assertEquals(1, retry.sent)
            assertFalse(retry.failed)
            assertEquals(0, queue.size())
            assertEquals(1, sent.size)
        }

    @Test
    fun `суточная квота ограничивает отправку двадцатью`() = runBlocking {

        var now = start

        val queue = queue(capacity = 50)

        val sender = ErrorReportSender(
            queue = queue,
            budget = budget(clock = { now }),
            send = { }
        )

        repeat(25) { index -> queue.enqueue(payload(index)) }

        val first = sender.flush()

        assertEquals(TelemetryPolicy.DAILY_LIMIT, first.sent)
        assertEquals(5, first.remaining)
        assertTrue("квота должна считаться исчерпанной", first.limitReached)

        val second = sender.flush()

        assertEquals("до конца дня новых отправок нет", 0, second.sent)
        assertEquals(5, second.remaining)

        now += 24L * 60L * 60L * 1000L

        val nextDay = sender.flush()

        assertEquals("на следующий день квота снова доступна", 5, nextDay.sent)
        assertEquals(0, queue.size())
    }

    @Test
    fun `переполнение очереди убирает самые старые отчёты`() {

        val queue = queue(capacity = 3)

        repeat(5) { index -> queue.enqueue(payload(index)) }

        assertEquals(3, queue.size())

        val messages = queue.pending().map { it.payload.message }

        assertEquals(listOf("boom 2", "boom 3", "boom 4"), messages)
    }

    @Test
    fun `битый файл не блокирует очередь`() {

        val queue = queue()
        val directory = File(temporaryFolder.root, "pending")
        directory.mkdirs()

        val broken = File(directory, "broken.json")
        broken.writeText("{ это не JSON")

        assertTrue(queue.pending().isEmpty())
        assertFalse("битый файл должен быть убран", broken.exists())
    }
}
