package com.example.healthdiary.core.telemetry

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Журнал действий: кольцевой буфер, файл, обрезка, приватность.
 *
 * Проверяется то, на что опираются отчёт о сбое и авто-отправка:
 * последние события доступны из памяти, файл не растёт бесконечно,
 * подробности проходят через sanitize (адреса и токены в журнал не
 * попадают), а имена событий нормализуются до технических меток.
 */
class BreadcrumbsTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val logs = mutableListOf<BreadcrumbLog>()

    @After
    fun tearDown() {
        logs.forEach { it.shutdown() }
    }

    private fun inMemory(capacity: Int = BreadcrumbLog.MAX_EVENTS): BreadcrumbLog =
        BreadcrumbLog(
            filesDir = null,
            capacity = capacity,
            clock = { 1_700_000_000_000L }
        ).also(logs::add)

    private fun onDisk(
        root: File,
        capacity: Int = BreadcrumbLog.MAX_EVENTS,
        maxFileBytes: Long = BreadcrumbLog.MAX_FILE_BYTES
    ): BreadcrumbLog = BreadcrumbLog(
        filesDir = root,
        capacity = capacity,
        maxFileBytes = maxFileBytes,
        clock = { 1_700_000_000_000L }
    ).also(logs::add)

    @Test
    fun `кольцевой буфер хранит только последние события`() {

        val log = inMemory(capacity = 200)

        repeat(250) { index -> log.event("event:$index") }

        val snapshot = log.snapshot(limit = 1000)

        assertEquals(200, snapshot.size)
        assertEquals("event:50", snapshot.first().name)
        assertEquals("event:249", snapshot.last().name)
    }

    @Test
    fun `снимок отдаёт последние N событий в порядке старые новые`() {

        val log = inMemory(capacity = 10)

        repeat(10) { index -> log.event("event:$index") }

        val snapshot = log.snapshot(limit = 3)

        assertEquals(listOf("event:7", "event:8", "event:9"), snapshot.map { it.name })
    }

    @Test
    fun `снимок по умолчанию ограничен сотней событий`() {

        val log = inMemory()

        repeat(150) { index -> log.event("event:$index") }

        assertEquals(
            BreadcrumbLog.CRASH_SNAPSHOT,
            log.snapshot().size
        )
    }

    @Test
    fun `событие пишется в filesDir logs breadcrumbs log`() {

        val root = temporaryFolder.newFolder("files")
        val log = onDisk(root)

        log.event("screen:home")
        log.flush()

        val file = log.file

        assertNotNull(file)
        assertEquals("breadcrumbs.log", file!!.name)
        assertEquals("logs", file.parentFile?.name)
        assertTrue(file.readText().contains("screen:home"))
    }

    @Test
    fun `файл обрезается и не превышает лимит`() {

        val root = temporaryFolder.newFolder("files")
        val log = onDisk(root, capacity = 1000, maxFileBytes = 1024)

        repeat(200) { index ->
            log.event("event:$index", "detail-${index.toString().padStart(4, '0')}")
        }

        log.flush()

        val file = requireNotNull(log.file)

        assertTrue(
            "файл должен остаться в пределах лимита: ${file.length()}",
            file.length() <= 1024
        )

        val lines = file.readLines().filter { it.isNotBlank() }

        assertTrue("журнал не должен опустеть", lines.isNotEmpty())
        assertTrue(
            "последнее событие обязано сохраниться",
            lines.last().contains("event:199")
        )
        assertFalse(
            "самое старое событие должно быть отрезано",
            lines.any { it.contains("event:0 ") }
        )
    }

    @Test
    fun `подробности проходят через sanitize и не содержат персональных данных`() {

        val log = inMemory()

        log.event(
            name = "error:test",
            detail = "Вход user@mail.ru, token=abc123, password=qwerty"
        )

        val detail = log.snapshot().single().detail.orEmpty()

        assertFalse("адрес почты не должен попадать в журнал", detail.contains("user@mail.ru"))
        assertFalse("значение токена не должно попадать в журнал", detail.contains("abc123"))
        assertFalse("значение пароля не должно попадать в журнал", detail.contains("qwerty"))
        assertFalse("символа @ в журнале быть не должно", detail.contains("@"))
        assertTrue(detail.contains("почта скрыта"))
    }

    @Test
    fun `имя события нормализуется до технической метки`() {

        val log = inMemory()

        log.event("Screen:Home", "  лишние   пробелы  ")
        log.event("Действие:старт")
        log.event("   ")

        val events = log.snapshot()

        assertEquals("screen:home", events[0].name)
        assertEquals("лишние пробелы", events[0].detail)

        /* Кириллица в имени недопустима: такое событие отбрасывается. */
        assertEquals(1, events.size)
    }

    @Test
    fun `текст журнала содержит время и метки`() {

        val log = inMemory()

        log.event("sync:ok", "sent=3")
        log.flush()

        val text = log.text()

        assertTrue(text.contains("sync:ok sent=3"))
        assertTrue(
            "строка должна начинаться с даты и времени",
            Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} sync:ok sent=3")
                .containsMatchIn(text)
        )
    }

    @Test
    fun `clear стирает и память и файл`() {

        val root = temporaryFolder.newFolder("files")
        val log = onDisk(root)

        log.event("screen:home")
        log.flush()

        val file = requireNotNull(log.file)
        assertTrue(file.exists())

        log.clear()
        log.flush()

        assertTrue(log.snapshot().isEmpty())
        assertFalse(file.exists())
    }
}
