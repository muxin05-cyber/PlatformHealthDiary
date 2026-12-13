package com.example.healthdiary.feature.home.domain

import com.example.healthdiary.data.sync.SyncResult
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Тексты о результате отправки на Главной.
 *
 * Раньше это были две «лестницы» `when` внутри `HomeViewModel` с
 * копиями одних и тех же строк. Тест фиксирует порядок приоритетов:
 * истёкшая сессия и отсутствие сети важнее счётчиков, отклонённые
 * ответы важнее отправленных.
 */
class SyncStatusMessagesTest {

    @Test
    fun `истёкшая сессия важнее всего остального`() {
        val message = SyncStatusMessages.afterSync(
            SyncResult(sent = 3, rejected = 2, remaining = 1, sessionExpired = true)
        )

        assertEquals(SyncStatusMessages.SESSION_EXPIRED, message)
    }

    @Test
    fun `нет сети сообщается своим текстом`() {
        assertEquals(
            SyncStatusMessages.OFFLINE,
            SyncStatusMessages.afterSync(SyncResult(skippedReason = "offline"))
        )
    }

    @Test
    fun `отклонённые ответы важнее отправленных`() {
        assertEquals(
            "Сервер отклонил ответов: 2. Они помечены как неотправленные",
            SyncStatusMessages.afterSync(SyncResult(sent = 5, rejected = 2))
        )
    }

    @Test
    fun `счётчики отправленных и оставшихся`() {
        assertEquals(
            "Отправлено ответов: 4",
            SyncStatusMessages.afterSync(SyncResult(sent = 4))
        )

        assertEquals(
            "Осталось в очереди: 3",
            SyncStatusMessages.afterSync(SyncResult(remaining = 3))
        )
    }

    @Test
    fun `пустая очередь — отдельный текст`() {
        assertEquals(
            "Все ответы уже отправлены",
            SyncStatusMessages.afterSync(SyncResult())
        )
    }

    @Test
    fun `нечего повторять`() {
        assertEquals(
            "Нечего повторять: отклонённых ответов нет",
            SyncStatusMessages.afterRequeue(requeued = 0, result = null)
        )
    }

    @Test
    fun `после повтора сообщение про результат второй отправки`() {
        assertEquals(
            "Отклонённые ответы отправлены: 2",
            SyncStatusMessages.afterRequeue(2, SyncResult(sent = 2))
        )

        assertEquals(
            "Сервер снова отклонил ответов: 2",
            SyncStatusMessages.afterRequeue(2, SyncResult(rejected = 2))
        )

        assertEquals(
            "Отклонённые ответы снова в очереди",
            SyncStatusMessages.afterRequeue(2, SyncResult(remaining = 2))
        )
    }

    @Test
    fun `при повторе без сети текст отличается от первой отправки`() {
        assertEquals(
            SyncStatusMessages.OFFLINE_REQUEUE,
            SyncStatusMessages.afterRequeue(1, SyncResult(skippedReason = "offline"))
        )

        assertEquals(
            SyncStatusMessages.SESSION_EXPIRED,
            SyncStatusMessages.afterRequeue(1, SyncResult(sessionExpired = true))
        )
    }
}
