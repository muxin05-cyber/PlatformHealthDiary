package com.example.healthdiary.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Подписи экрана «Уведомления и фон».
 *
 * Экран существует ради одной жалобы — «назначили опрос, уведомление не
 * пришло, ждал двадцать минут». Поэтому проверяется не наличие строк, а
 * их смысл: запрещённые уведомления должны читаться как причина, а не
 * как нейтральный флаг, а состояние расписания — показывать оба
 * механизма (WorkManager и будильник).
 */
class NotificationDiagnosticsFormatTest {

    private val now = 1_000_000_000_000L

    private fun minutesAgo(minutes: Long): Long = now - minutes * 60_000L

    // ── Разрешение на уведомления ───────────────────────────────────

    @Test
    fun `до Android 13 уведомления считаются разрешёнными`() {
        val label = NotificationDiagnosticsFormat.permissionLabel(
            sdkInt = 31,
            granted = false
        )

        assertTrue(label.contains("разрешено"))

        val android12 = NotificationDiagnosticsFormat.permissionLabel(
            sdkInt = 32,
            granted = false
        )

        assertTrue(android12.contains("разрешено"))
    }

    @Test
    fun `на Android 13 без разрешения пишем запрещено`() {
        val label = NotificationDiagnosticsFormat.permissionLabel(
            sdkInt = 33,
            granted = false
        )

        assertTrue(label.contains("запрещено"))
    }

    @Test
    fun `с выданным разрешением пишем разрешено`() {
        assertEquals(
            "разрешено",
            NotificationDiagnosticsFormat.permissionLabel(
                sdkInt = 34,
                granted = true
            )
        )
    }

    // ── Канал ───────────────────────────────────────────────────────

    @Test
    fun `выключенный канал читается как причина`() {
        val label = NotificationDiagnosticsFormat.channelLabel(
            enabled = false,
            importance = NotificationDiagnosticsFormat.IMPORTANCE_HIGH
        )

        assertTrue(label.contains("выключен"))
    }

    @Test
    fun `у включённого канала видно важность`() {
        val label = NotificationDiagnosticsFormat.channelLabel(
            enabled = true,
            importance = NotificationDiagnosticsFormat.IMPORTANCE_HIGH
        )

        assertTrue(label.contains("включён"))
        assertTrue(label.contains("высокая"))
    }

    @Test
    fun `importance_none считается выключенным каналом`() {
        val label = NotificationDiagnosticsFormat.channelLabel(
            enabled = true,
            importance = NotificationDiagnosticsFormat.IMPORTANCE_NONE
        )

        assertTrue(label.contains("выключен"))
    }

    @Test
    fun `важности называются по-русски`() {
        assertEquals(
            "низкая (только строка в шторке)",
            NotificationDiagnosticsFormat.importanceLabel(
                NotificationDiagnosticsFormat.IMPORTANCE_LOW
            )
        )

        assertEquals(
            "неизвестная",
            NotificationDiagnosticsFormat.importanceLabel(77)
        )
    }

    // ── Оптимизация батареи ─────────────────────────────────────────

    @Test
    fun `ограничения батареи читаются как риск для проверки`() {
        val limited = NotificationDiagnosticsFormat.batteryLabel(
            ignoringOptimizations = false
        )

        assertTrue(limited.contains("ограничивает"))

        val free = NotificationDiagnosticsFormat.batteryLabel(
            ignoringOptimizations = true
        )

        assertTrue(free.contains("без ограничений"))
    }

    @Test
    fun `включённая оптимизация батареи даёт предупреждение, выключенная - нет`() {
        val warning = NotificationDiagnosticsFormat.batteryWarning(
            ignoringOptimizations = false
        )

        assertNotNull(warning)
        assertTrue(warning!!.contains("Оптимизация батареи включена"))
        assertTrue(warning.contains("Отключить оптимизацию"))

        assertNull(
            NotificationDiagnosticsFormat.batteryWarning(
                ignoringOptimizations = true
            )
        )
    }

    @Test
    fun `подсказка про автозапуск показывается только для Huawei и Honor`() {
        assertTrue(
            NotificationDiagnosticsFormat.isHuawei(
                manufacturer = "HUAWEI",
                brand = "HONOR"
            )
        )

        assertTrue(
            NotificationDiagnosticsFormat.isHuawei(
                manufacturer = "Huawei",
                brand = null
            )
        )

        assertFalse(
            NotificationDiagnosticsFormat.isHuawei(
                manufacturer = "samsung",
                brand = "samsung"
            )
        )

        assertFalse(
            NotificationDiagnosticsFormat.isHuawei(
                manufacturer = null,
                brand = null
            )
        )

        assertTrue(
            NotificationDiagnosticsFormat.HUAWEI_HINT.contains("Запуск приложений")
        )
    }

    // ── Последняя проверка ──────────────────────────────────────────

    @Test
    fun `без проверок пишем что проверки ещё не было`() {
        val label = NotificationDiagnosticsFormat.lastCheckLabel(
            record = null,
            now = now
        )

        assertTrue(label.contains("ещё не запускалась"))
    }

    @Test
    fun `успешная проверка показывает время, источник и число новых`() {
        val label = NotificationDiagnosticsFormat.lastCheckLabel(
            record = AssignmentCheckRecord(
                at = minutesAgo(5),
                ok = true,
                source = AssignmentCheckSource.SCREEN,
                freshCount = 2,
                error = null
            ),
            now = now
        )

        assertTrue(label.contains("5 мин назад"))
        assertTrue(label.contains("успешно"))
        assertTrue(label.contains("экран"))
        assertTrue(label.contains("новых: 2"))
    }

    @Test
    fun `ошибка проверки показывает причину и источник`() {
        val label = NotificationDiagnosticsFormat.lastCheckLabel(
            record = AssignmentCheckRecord(
                at = minutesAgo(20),
                ok = false,
                source = AssignmentCheckSource.WORKER,
                freshCount = 0,
                error = "Нет подключения к серверу"
            ),
            now = now
        )

        assertTrue(label.contains("20 мин назад"))
        assertTrue(label.contains("ошибка: Нет подключения к серверу"))
        assertTrue(label.contains("воркер"))
        assertFalse(label.contains("успешно"))
    }

    @Test
    fun `неизвестный источник не ломает строку`() {
        val label = NotificationDiagnosticsFormat.lastCheckLabel(
            record = AssignmentCheckRecord(
                at = minutesAgo(1),
                ok = true,
                source = null,
                freshCount = 0,
                error = null
            ),
            now = now
        )

        assertTrue(label.contains("источник неизвестен"))
    }

    // ── Следующий запуск ────────────────────────────────────────────

    @Test
    fun `следующий запуск показывает WorkManager и будильники отдельно`() {
        val label = NotificationDiagnosticsFormat.nextRunLabel(
            workState = "ENQUEUED",
            workNextAt = now + 12L * 60_000L,
            alarmAt = now + 15L * 60_000L,
            morningAt = now + 120L * 60_000L,
            now = now
        )

        assertTrue(label.contains("WorkManager: в очереди"))
        assertTrue(label.contains("через 12 мин"))
        assertTrue(label.contains("будильник: через 15 мин"))
        assertTrue(label.contains("утренний: через 2 ч"))
    }

    @Test
    fun `без задачи WorkManager и без будильников так и пишем`() {
        val label = NotificationDiagnosticsFormat.nextRunLabel(
            workState = null,
            workNextAt = 0L,
            alarmAt = 0L,
            morningAt = 0L,
            now = now
        )

        assertTrue(label.contains("WorkManager: нет задачи"))
        assertTrue(label.contains("будильник: не поставлен"))
        assertTrue(label.contains("утренний: не поставлен"))
    }

    @Test
    fun `просроченный запуск виден как просроченный`() {
        val label = NotificationDiagnosticsFormat.nextRunLabel(
            workState = "RUNNING",
            workNextAt = now - 3L * 60_000L,
            alarmAt = now - 60_000L,
            morningAt = now - 60L * 60_000L,
            now = now
        )

        assertTrue(label.contains("просрочено на 3 мин"))
        assertTrue(label.contains("выполняется"))
        assertTrue(label.contains("утренний: просрочено на 1 ч"))
    }

    // ── Последнее уведомление и очередь ─────────────────────────────

    @Test
    fun `последнее уведомление показывает время и ключ`() {
        val label = NotificationDiagnosticsFormat.lastNotificationLabel(
            record = AssignmentNotificationRecord(
                at = minutesAgo(7),
                key = "3f7c1a2b-0000|2026-11-22T18:00:00Z"
            ),
            now = now
        )

        assertTrue(label.contains("7 мин назад"))
        assertTrue(label.contains("ключ:"))
    }

    @Test
    fun `без уведомлений пишем что ещё не показывалось`() {
        assertTrue(
            NotificationDiagnosticsFormat
                .lastNotificationLabel(null, now)
                .contains("ещё не показывалось")
        )
    }

    @Test
    fun `счётчик ожидающих назначений`() {
        assertEquals(
            "нет",
            NotificationDiagnosticsFormat.pendingLabel(0)
        )

        assertTrue(
            NotificationDiagnosticsFormat.pendingLabel(3).startsWith("3")
        )
    }

    @Test
    fun `длинный ключ обрезается, короткий остаётся`() {
        val short = "abc|2026"

        assertEquals(
            short,
            NotificationDiagnosticsFormat.shortKeyLabel(short)
        )

        val long = "0123456789012345678901234567890|2026"

        val truncated = NotificationDiagnosticsFormat.shortKeyLabel(long)

        assertEquals(
            NotificationDiagnosticsFormat.KEY_LABEL_LIMIT + 1,
            truncated.length
        )

        assertTrue(truncated.endsWith("…"))
    }

    // ── Итог «Проверить сейчас» ─────────────────────────────────────

    @Test
    fun `итог проверки объясняет каждый исход`() {
        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.FoundNew(count = 1, shown = true)
            ).contains("уведомление показано")
        )

        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.FoundNew(count = 1, shown = false)
            ).contains("не показано")
        )

        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.NothingNew
            ).contains("Новых назначений нет")
        )

        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.NoSession
            ).contains("войдите заново")
        )

        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.Offline
            ).contains("Нет интернета")
        )

        assertTrue(
            NotificationDiagnosticsFormat.manualResultLabel(
                ManualCheckResult.Failed("Сервер временно недоступен")
            ).contains("Сервер временно недоступен")
        )
    }

    // ── Длительности ────────────────────────────────────────────────

    @Test
    fun `длительности читаются по-русски`() {
        assertEquals(
            "меньше минуты",
            NotificationDiagnosticsFormat.durationLabel(30_000L)
        )

        assertEquals("5 мин", NotificationDiagnosticsFormat.durationLabel(5L * 60_000L))
        assertEquals("2 ч", NotificationDiagnosticsFormat.durationLabel(2L * 3_600_000L))
        assertEquals(
            "2 ч 10 мин",
            NotificationDiagnosticsFormat.durationLabel(130L * 60_000L)
        )
        assertEquals("3 дн", NotificationDiagnosticsFormat.durationLabel(3L * 86_400_000L))
    }

    @Test
    fun `давнее событие считается в днях`() {
        val label = NotificationDiagnosticsFormat.elapsedLabel(
            at = now - 3L * 86_400_000L,
            now = now
        )

        assertEquals("3 дн назад", label)
    }
}
