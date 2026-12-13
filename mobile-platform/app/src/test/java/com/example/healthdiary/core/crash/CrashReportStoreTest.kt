package com.example.healthdiary.core.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Файл отчёта и правила показа окна «Приложение закрылось в прошлый
 * раз».
 *
 * Проверяется то, что видно на телефоне: путь файла, удаление после
 * отправки и «не чаще одного раза за запуск». Всё на временной папке,
 * без Android.
 */
class CrashReportStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val report =
        "HealthDiary — отчёт о сбое\nИсключение: java.lang.RuntimeException"

    /** Хранилище в `filesDir/crash` временной папки. */
    private fun store(): CrashReportStore =
        CrashReportStore.inFilesDir(temporaryFolder.root)

    @Test
    fun `отчёт пишется в crash slash last_crash`() {

        val store = store()

        assertTrue(store.write(report))

        assertTrue(store.hasReport())
        assertTrue(store.file.isFile)

        assertEquals("last_crash.txt", store.file.name)
        assertEquals("crash", store.file.parentFile?.name)

        assertEquals(report, store.read())
    }

    @Test
    fun `после отправки файл удаляется`() {

        val store = store()

        store.write(report)

        val prompt = CrashReportPrompt(store)

        assertEquals(report, prompt.pendingReport())
        assertTrue(prompt.reportSent())

        // Файла больше нет — и в этом запуске, и в следующем.
        assertFalse(store.hasReport())
        assertFalse(store.file.exists())
        assertNull(store.read())
        assertNull(CrashReportPrompt(store).pendingReport())
    }

    @Test
    fun `не показывать дважды за запуск`() {

        val store = store()

        store.write(report)

        val prompt = CrashReportPrompt(store)

        assertEquals(report, prompt.pendingReport())

        // «Не сейчас».
        prompt.postpone()

        assertTrue(prompt.isAnswered())
        assertNull(prompt.pendingReport())

        // Файл остался: следующий запуск (новый объект) спросит снова.
        assertTrue(store.hasReport())
        assertEquals(report, CrashReportPrompt(store).pendingReport())
    }

    @Test
    fun `пустой файл отчётом не считается`() {

        val store = store()

        store.write("")

        assertFalse(store.hasReport())
        assertNull(store.read())
        assertNull(CrashReportPrompt(store).pendingReport())
    }

    @Test
    fun `без файла показывать нечего`() {

        val store = store()

        assertFalse(store.hasReport())
        assertNull(CrashReportPrompt(store).pendingReport())
    }
}
