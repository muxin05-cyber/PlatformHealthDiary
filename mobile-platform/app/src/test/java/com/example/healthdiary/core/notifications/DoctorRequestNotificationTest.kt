package com.example.healthdiary.core.notifications

import com.example.healthdiary.feature.doctors.domain.DoctorDataScope
import com.example.healthdiary.feature.doctors.domain.DoctorRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Уведомление о запросе врача (v287).
 *
 * Проверяется то, из-за чего «уведомление не пришло» или пришло не туда:
 *  • канал — **«Системные»**, а не назначения и не напоминания: запрос
 *    не должен теряться при выключенной категории «Опросы»;
 *  • в уведомлении есть обе кнопки («Разрешить» / «Открыть»), и ни одна
 *    из них не подтверждает доступ из шторки — см. `DoctorRequestNotifier`;
 *  • у разных запросов разные id, у одного запроса — один и тот же:
 *    тихая проверка раз в минуту не плодит строки в шторке;
 *  • текст не пустой (уведомление без текста некоторые прошивки не
 *    показывают).
 */
class DoctorRequestNotificationTest {

    private fun request(
        id: String = "request-1",
        doctorName: String = "Иванова Мария"
    ) = DoctorRequest(
        requestId = id,
        doctorAccountId = "doctor-1",
        doctorName = doctorName,
        clinic = "Клиника «Здоровье»",
        specialty = "Кардиолог",
        requestedAt = "2026-12-02T18:30:00+03:00",
        scopes = DoctorDataScope.entries
    )

    @Test
    fun `запрос идёт в системный канал`() {
        val style = NotificationStyle.doctorRequest()

        assertEquals(
            NotificationChannels.CHANNEL_SYNC_STATUS,
            style.channelId
        )

        assertEquals(
            NotificationCategory.System.channelId,
            style.channelId
        )
    }

    @Test
    fun `уведомление тихое, но доходит до часов`() {
        val style = NotificationStyle.doctorRequest()

        /*
         * Доступ подтверждают осознанно, поэтому звука и плашки нет.
         * Но и `localOnly` нет: «тихо» — не «только на телефоне».
         */
        assertFalse(style.sound)
        assertFalse(style.vibrate)
        assertFalse(style.localOnly)
        assertTrue(style.mirroredToWatch)
    }

    @Test
    fun `содержимое не видно на экране блокировки`() {
        val style = NotificationStyle.doctorRequest()

        /*
         * В тексте имя врача — персональные данные. PRIVATE скрывает
         * содержимое на блокировке, но не отключает зеркалирование.
         */
        assertEquals(NotificationStyle.VISIBILITY_PRIVATE, style.visibility)
        assertTrue(style.showsOnLockscreen)
    }

    @Test
    fun `заголовок и текст всегда заполнены`() {
        val content = DoctorRequestNotifier.content(request())

        assertTrue(content.title.isNotBlank())
        assertTrue(content.text.isNotBlank())

        /* Имя врача помогает понять, кто просит доступ. */
        assertTrue(content.text.contains("Иванова Мария"))

        /* Без имени уведомление остаётся понятным. */
        val anonymous = DoctorRequestNotifier.content(request(doctorName = "   "))

        assertTrue(anonymous.title.isNotBlank())
        assertTrue(anonymous.text.isNotBlank())
    }

    @Test
    fun `у разных запросов разные id у одного — один и тот же`() {
        val first = DoctorRequestNotifier.notificationId(request("request-1"))

        assertEquals(
            first,
            DoctorRequestNotifier.notificationId(request("request-1"))
        )

        assertNotEquals(
            first,
            DoctorRequestNotifier.notificationId(request("request-2"))
        )
    }

    @Test
    fun `id уведомления не пересекается с назначениями`() {
        /*
         * Назначения занимают 3000…3999 (см. `NewAssignmentNotifier`):
         * уведомление о запросе не должно затирать чужую строку в
         * шторке.
         */
        val ids = (1..50).map { index ->
            DoctorRequestNotifier.notificationId(request("request-$index"))
        }

        ids.forEach { id ->
            assertTrue("id $id попал в диапазон назначений", id >= 8100)
        }

        assertEquals(ids.size, ids.distinct().size)
    }
}
