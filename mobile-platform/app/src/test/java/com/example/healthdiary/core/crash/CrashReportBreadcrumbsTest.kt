package com.example.healthdiary.core.crash

import com.example.healthdiary.core.telemetry.Breadcrumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Журнал действий в отчёте о сбое.
 *
 * Тестировщик должен видеть, что пациент делал перед падением, но
 * журнал не должен превращаться в свалку: в отчёт попадают последние
 * 100 событий, а адреса и секреты в них маскируются.
 */
class CrashReportBreadcrumbsTest {

    private val environment = CrashEnvironment(
        versionName = "1.27",
        versionCode = 28,
        manufacturer = "HUAWEI",
        model = "EML-L29",
        androidRelease = "10",
        sdkInt = 29
    )

    private val fixedTime = 1_700_000_000_000L

    private fun breadcrumbs(count: Int): List<Breadcrumb> =
        (0 until count).map { index ->
            Breadcrumb(
                at = fixedTime + index * 1000L,
                name = "event:$index",
                detail = null
            )
        }

    private fun details(breadcrumbs: List<Breadcrumb>): CrashDetails = CrashDetails(
        occurredAtMillis = fixedTime,
        threadName = "main",
        exceptionType = "java.lang.IllegalStateException",
        message = "деление на ноль",
        stackTrace = "java.lang.IllegalStateException: деление на ноль\n\tat Test.kt:1\n",
        breadcrumbs = breadcrumbs
    )

    @Test
    fun `отчёт о сбое содержит последние сто событий`() {

        val report = CrashReport.format(details(breadcrumbs(105)), environment)

        assertTrue(report.contains(CrashReport.BREADCRUMBS_HEADER))

        val eventLines = report.lines().filter { it.contains("event:") }

        assertEquals(CrashReport.MAX_BREADCRUMBS, eventLines.size)
        assertTrue(eventLines.first().contains("event:5"))
        assertTrue(eventLines.last().contains("event:104"))
        assertFalse(
            "самые старые события не должны попадать в отчёт",
            eventLines.any { it.endsWith("event:4") }
        )
    }

    @Test
    fun `пустой журнал честно отмечен в отчёте`() {

        val report = CrashReport.format(details(emptyList()), environment)

        assertTrue(report.contains(CrashReport.NO_BREADCRUMBS))
    }

    @Test
    fun `отчёт о сборке включает журнал`() {

        val report = CrashReport.formatBuildInfo(
            environment = environment,
            collectedAtMillis = fixedTime,
            breadcrumbs = breadcrumbs(3)
        )

        assertTrue(report.contains(CrashReport.TITLE_BUILD))
        assertTrue(report.contains(CrashReport.BREADCRUMBS_HEADER))
        assertTrue(report.contains("event:0"))
        assertTrue(report.contains("event:2"))
    }

    @Test
    fun `отдельный лог действий начинается со своего заголовка`() {

        val report = CrashReport.formatLog(
            environment = environment,
            collectedAtMillis = fixedTime,
            breadcrumbs = breadcrumbs(2)
        )

        assertTrue(report.contains(CrashReport.TITLE_LOG))
        assertTrue(report.contains(CrashReport.BREADCRUMBS_HEADER))
        assertFalse(
            "лог не должен выглядеть как отчёт о падении",
            report.contains(CrashReport.TITLE_CRASH)
        )
    }

    @Test
    fun `адреса и секреты в журнале маскируются`() {

        val sensitive = listOf(
            Breadcrumb(
                at = fixedTime,
                name = "error:test",
                detail = "Вход user@mail.ru, token=abc123"
            )
        )

        val report = CrashReport.format(details(sensitive), environment)

        assertFalse(report.contains("user@mail.ru"))
        assertFalse(report.contains("abc123"))
        assertFalse("в тексте не должно остаться символа @", report.contains("@"))
    }
}
