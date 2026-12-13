package com.example.healthdiary.core.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Формат отчёта о сбое: что в нём есть и чего в нём быть не должно.
 *
 * Тесты работают на настоящих исключениях (стек у них заполняется
 * сам), поэтому проверяется именно то, что увидит разработчик в
 * сообщении от тестировщика.
 */
class CrashReportFormatTest {

    private val environment = CrashEnvironment(
        versionName = "1.24",
        versionCode = 25,
        manufacturer = "HUAWEI",
        model = "EML-L29",
        androidRelease = "10",
        sdkInt = 29
    )

    /** Время падения — фиксированное, чтобы отчёт был предсказуем. */
    private val fixedTime = 1_800_000_000_000L

    /** Исключение с реальным стеком вызовов (кадры этого теста). */
    private fun crash(message: String): Throwable =
        runCatching { throw IllegalStateException(message) }.exceptionOrNull()!!

    @Test
    fun `отчёт о падении содержит версию, устройство и стек`() {

        val error = crash("деление на ноль")

        val report = CrashReport.format(
            CrashReport.detailsOf(error, "main", fixedTime),
            environment
        )

        // Версия приложения и её номер.
        assertTrue(report, report.contains("1.24"))
        assertTrue(report, report.contains("25"))

        // Устройство и система.
        assertTrue(report, report.contains("HUAWEI"))
        assertTrue(report, report.contains("EML-L29"))
        assertTrue(report, report.contains("API 29"))
        assertTrue(report, report.contains("Android: 10"))

        // Тип, сообщение, поток.
        assertTrue(report, report.contains("java.lang.IllegalStateException"))
        assertTrue(report, report.contains("деление на ноль"))
        assertTrue(report, report.contains("Поток: main"))

        // Время.
        assertTrue(report, report.contains("Время:"))

        // Стек: кадры этого теста — значит трейс не пустой.
        assertTrue(report, report.contains("\tat "))
        assertTrue(report, report.contains("CrashReportFormatTest"))
    }

    @Test
    fun `стек не обрезается и причина попадает в отчёт`() {

        val cause = IllegalArgumentException("низ")
        val top = RuntimeException("верх", cause)

        val details = CrashReport.detailsOf(top, "main", fixedTime)

        // Каждый кадр верхнего исключения — в тексте.
        top.stackTrace.forEach { frame ->
            assertTrue(details.stackTrace, details.stackTrace.contains(frame.toString()))
        }

        // Каждый кадр причины — тоже: обрезания по числу кадров нет.
        cause.stackTrace.forEach { frame ->
            assertTrue(details.stackTrace, details.stackTrace.contains(frame.toString()))
        }

        assertTrue(details.stackTrace.contains("java.lang.RuntimeException: верх"))
        assertTrue(
            details.stackTrace.contains("Caused by: java.lang.IllegalArgumentException: низ")
        )
    }

    @Test
    fun `в отчёте нет почты, токенов и паролей`() {

        val error = IllegalArgumentException(
            "Вход не удался: user@mail.ru, token=abc123, password=Qwerty1"
        )

        val report = CrashReport.format(
            CrashReport.detailsOf(error, "main", fixedTime),
            environment
        )

        val lower = report.lowercase()

        // Ни одного символа «@»: отчёт не должен превращаться в ссылку
        // на почту в чужом мессенджере.
        assertFalse(report, report.contains("@"))

        // Ни значений, ни самих слов-ключей.
        assertFalse(report, report.contains("user@mail.ru"))
        assertFalse(report, lower.contains("abc123"))
        assertFalse(report, lower.contains("qwerty1"))
        assertFalse(report, lower.contains("token"))
        assertFalse(report, lower.contains("password"))

        // Заглушки на месте — видно, что именно скрыли.
        assertTrue(report, report.contains(CrashReport.MASK_EMAIL))
        assertTrue(report, report.contains(CrashReport.MASK_SECRET))
    }

    @Test
    fun `отчёт без падения содержит сведения о сборке`() {

        val report = CrashReport.formatBuildInfo(environment, fixedTime)

        assertTrue(report, report.contains(CrashReport.TITLE_BUILD))
        assertTrue(report, report.contains("1.24"))
        assertTrue(report, report.contains("HUAWEI"))
        assertTrue(report, report.contains("EML-L29"))
        assertTrue(report, report.contains("API 29"))
        assertFalse(report, report.contains("Стек вызовов:"))
        assertFalse(report, report.contains("@"))
    }

    @Test
    fun `очистка маскирует адрес и секреты, но не имена классов`() {

        assertEquals(
            "Вход: ‹почта скрыта›, ‹скрыто›",
            CrashReport.sanitize("Вход: user@mail.ru, token=abc123")
        )

        /*
         * Имя класса из стека — техническая информация, по ней ищут
         * причину. Слово «Password» внутри «PasswordHasher» — не секрет
         * и маскироваться не должно.
         */
        val frame = "at com.example.healthdiary.core.security.PasswordHasher.hash"
        assertEquals(frame, CrashReport.sanitize(frame))
    }
}
