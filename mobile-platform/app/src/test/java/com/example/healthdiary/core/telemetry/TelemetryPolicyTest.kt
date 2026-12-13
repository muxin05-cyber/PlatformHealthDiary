package com.example.healthdiary.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Анонимный идентификатор и политика авто-отправки.
 *
 * Главное, что проверяется: clientId — хэш, а не телефон/аккаунт, он
 * стабилен внутри установки и различается у разных установок; а
 * автоматическая отправка невозможна в обычной сборке и уважает
 * выключенный переключатель.
 */
class TelemetryPolicyTest {

    @Test
    fun `clientId это sha256 в hex`() {

        val id = AnonymousClientId.compute(
            androidId = "9774d56d682e549c",
            packageName = "com.example.healthdiary",
            salt = "install-salt"
        )

        assertEquals(AnonymousClientId.LENGTH, id.length)
        assertTrue(AnonymousClientId.looksValid(id))
        assertFalse("телефона в идентификаторе быть не должно", id.contains("9774"))
    }

    @Test
    fun `clientId стабилен и зависит от соли установки`() {

        val first = AnonymousClientId.compute("android-id", "pkg", "salt-1")
        val again = AnonymousClientId.compute("android-id", "pkg", "salt-1")
        val otherInstall = AnonymousClientId.compute("android-id", "pkg", "salt-2")
        val otherDevice = AnonymousClientId.compute("android-id-2", "pkg", "salt-1")

        assertEquals(first, again)
        assertNotEquals(first, otherInstall)
        assertNotEquals(first, otherDevice)
    }

    @Test
    fun `отправка разрешена только тестовой сборке и включённому переключателю`() {

        assertTrue(TelemetryPolicy.isAutomaticSendAllowed(testBuild = true, enabledByUser = true))
        assertFalse(TelemetryPolicy.isAutomaticSendAllowed(testBuild = true, enabledByUser = false))
        assertFalse(TelemetryPolicy.isAutomaticSendAllowed(testBuild = false, enabledByUser = true))
        assertFalse(TelemetryPolicy.isAutomaticSendAllowed(testBuild = false, enabledByUser = false))
    }

    @Test
    fun `суточная квота двадцать отправок`() {

        assertTrue(TelemetryPolicy.canSendToday(0))
        assertTrue(TelemetryPolicy.canSendToday(TelemetryPolicy.DAILY_LIMIT - 1))
        assertFalse(TelemetryPolicy.canSendToday(TelemetryPolicy.DAILY_LIMIT))
        assertFalse(TelemetryPolicy.canSendToday(TelemetryPolicy.DAILY_LIMIT + 5))
        assertEquals(0, TelemetryPolicy.remainingToday(TelemetryPolicy.DAILY_LIMIT))
    }

    @Test
    fun `отпечаток отчёта различает содержимое`() {

        val first = report(message = "падение 1")
        val same = report(message = "падение 1")
        val other = report(message = "падение 2")

        assertEquals(first.id(), same.id())
        assertNotEquals(first.id(), other.id())
        assertEquals(64, first.id().length)
    }

    private fun report(message: String) = ErrorReportPayload(
        clientId = "a".repeat(AnonymousClientId.LENGTH),
        appVersion = "1.27",
        versionCode = 28,
        osVersion = "10 (API 29)",
        device = "Test Device",
        kind = ErrorReportPayload.KIND_CRASH,
        errorType = "java.lang.IllegalStateException",
        message = message,
        stack = "stack",
        occurredAt = "2026-11-22T12:20:50.123+03:00"
    )
}
