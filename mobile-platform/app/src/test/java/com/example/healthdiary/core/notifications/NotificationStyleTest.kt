package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.settings.ReminderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Контракт уведомлений: канал, важность, категория, видимость,
 * приоритет, зеркалирование на часы.
 *
 * Зачем это тестируется данными. Жалоба «уведомление не приходит, пока
 * телефон в кармане» разбирается по трём вещам, которые задаются при
 * сборке уведомления и канала: выключенный канал (уведомление
 * выбрасывается), `setLocalOnly(true)` (уведомление не уходит на часы)
 * и тихий канал вместо `IMPORTANCE_HIGH` (нет ни плашки, ни звука).
 * Раньше это проверялось только чтением кода — Android-классы в
 * юнит-тестах не работают. Теперь решения описаны в [NotificationStyle],
 * а применяют их построители, поэтому тест проверяет то, что реально
 * попадает в уведомление.
 */
class NotificationStyleTest {

    // ── Значения совпадают с androidx ───────────────────────────────

    @Test
    fun `константы совпадают со значениями NotificationCompat`() {
        /*
         * Если это разойдётся, уведомления молча поменяют категорию или
         * видимость: NotificationCompat ждёт именно эти значения.
         */
        assertEquals("reminder", NotificationStyle.CATEGORY_REMINDER)
        assertEquals("event", NotificationStyle.CATEGORY_EVENT)

        assertEquals(0, NotificationStyle.VISIBILITY_PRIVATE)
        assertEquals(1, NotificationStyle.VISIBILITY_PUBLIC)
        assertEquals(-1, NotificationStyle.VISIBILITY_SECRET)

        assertEquals(1, NotificationStyle.PRIORITY_HIGH)
        assertEquals(0, NotificationStyle.PRIORITY_DEFAULT)
        assertEquals(-1, NotificationStyle.PRIORITY_LOW)

        assertEquals(4, NotificationStyle.IMPORTANCE_HIGH)
        assertEquals(2, NotificationStyle.IMPORTANCE_LOW)
        assertEquals(0, NotificationStyle.IMPORTANCE_NONE)
    }

    // ── Уведомление о назначении ────────────────────────────────────

    @Test
    fun `назначение идёт в свой канал высокой важности`() {
        val style = NotificationStyle.assignment()

        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT,
            style.channelId
        )
        assertEquals(NotificationStyle.IMPORTANCE_HIGH, style.channelImportance)
    }

    @Test
    fun `назначение помечено как напоминание`() {
        val style = NotificationStyle.assignment()

        assertEquals(NotificationStyle.CATEGORY_REMINDER, style.category)
        assertEquals(NotificationStyle.PRIORITY_HIGH, style.priority)
        assertTrue(style.headsUp)
    }

    @Test
    fun `название опроса не показывается на экране блокировки`() {
        val style = NotificationStyle.assignment()

        /*
         * Название опроса — медицинские данные, поэтому PRIVATE, но не
         * SECRET: SECRET прячет содержимое и от часов, и от моста.
         */
        assertEquals(NotificationStyle.VISIBILITY_PRIVATE, style.visibility)
        assertTrue(style.showsOnLockscreen)
        assertNotEquals(NotificationStyle.VISIBILITY_SECRET, style.visibility)
    }

    @Test
    fun `назначение зеркалируется на часы`() {
        val style = NotificationStyle.assignment()

        assertFalse("setLocalOnly(true) оставил бы уведомление на телефоне", style.localOnly)
        assertTrue(style.mirroredToWatch)
        assertTrue(style.sound)
        assertTrue(style.vibrate)
    }

    @Test
    fun `ежедневное напоминание о назначении звучит каждый день`() {
        val style = NotificationStyle.assignment()

        /*
         * Цепочка переотправляет уведомление с тем же id: при
         * `alertOnce = true` второй и следующие дни проходили бы молча,
         * и на часах ничего бы не появлялось.
         */
        assertFalse(style.alertOnce)
        assertTrue(style.showWhen)
    }

    // ── Напоминание «пора пройти опрос» ─────────────────────────────

    @Test
    fun `звуковое напоминание идёт в высокий канал со звуком и вибрацией`() {
        val style = NotificationStyle.reminder(ReminderMode.SOUND)

        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_REMINDER,
            style.channelId
        )
        assertEquals(NotificationStyle.IMPORTANCE_HIGH, style.channelImportance)
        assertEquals(NotificationStyle.CATEGORY_REMINDER, style.category)
        assertEquals(NotificationStyle.PRIORITY_HIGH, style.priority)
        assertTrue(style.sound)
        assertTrue(style.vibrate)
    }

    @Test
    fun `текст напоминания виден на экране блокировки и на часах`() {
        val style = NotificationStyle.reminder(ReminderMode.SOUND)

        assertEquals(NotificationStyle.VISIBILITY_PUBLIC, style.visibility)
        assertFalse(style.localOnly)
        assertTrue(style.mirroredToWatch)
    }

    @Test
    fun `тихое напоминание остаётся тихим, но до часов доходит`() {
        val style = NotificationStyle.reminder(ReminderMode.SILENT)

        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_REMINDER_SILENT,
            style.channelId
        )
        assertEquals(NotificationStyle.IMPORTANCE_LOW, style.channelImportance)
        assertEquals(NotificationStyle.PRIORITY_LOW, style.priority)
        assertFalse(style.sound)
        assertFalse(style.vibrate)

        /*
         * «Тихо» — это не «только на телефоне»: пациент выбрал без
         * звука, а не без часов.
         */
        assertFalse(style.localOnly)
        assertTrue(style.mirroredToWatch)
    }

    @Test
    fun `ни одно уведомление не ставит localOnly`() {
        val styles = listOf(
            NotificationStyle.assignment(),
            NotificationStyle.reminder(ReminderMode.SOUND),
            NotificationStyle.reminder(ReminderMode.SILENT)
        )

        styles.forEach { style ->
            assertFalse(
                "уведомление ${style.channelId} не должно быть localOnly",
                style.localOnly
            )
        }
    }

    @Test
    fun `канал напоминаний выбирается по режиму`() {
        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_REMINDER,
            NotificationStyle.reminderChannelId(ReminderMode.SOUND)
        )
        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_REMINDER_SILENT,
            NotificationStyle.reminderChannelId(ReminderMode.SILENT)
        )
    }

    // ── Каналы ──────────────────────────────────────────────────────

    @Test
    fun `каналы создаются ровно по спецификации и без повторов`() {
        val channels = NotificationStyle.channels()

        assertEquals(
            listOf(
                NotificationChannels.CHANNEL_SURVEY_REMINDER,
                NotificationChannels.CHANNEL_SURVEY_REMINDER_SILENT,
                NotificationChannels.CHANNEL_SYNC_STATUS,
                NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT
            ),
            channels.map { it.id }
        )

        assertEquals(
            channels.size,
            channels.map { it.id }.distinct().size
        )
    }

    @Test
    fun `ни один канал не выключен`() {
        /*
         * Канал с IMPORTANCE_NONE система выбрасывает вместе с
         * уведомлением: ни шторки, ни часов.
         */
        NotificationStyle.channels().forEach { channel ->
            assertTrue("канал ${channel.id} выключен", channel.enabled)
            assertNotEquals(NotificationStyle.IMPORTANCE_NONE, channel.importance)
        }
    }

    @Test
    fun `напоминания и назначения громкие, служебный канал тихий`() {
        assertTrue(NotificationStyle.reminderChannel().loud)
        assertTrue(NotificationStyle.assignmentChannel().loud)

        assertTrue(NotificationStyle.reminderChannel().vibrate)
        assertTrue(NotificationStyle.assignmentChannel().vibrate)

        assertFalse(NotificationStyle.silentReminderChannel().loud)
        assertFalse(NotificationStyle.syncChannel().loud)
        assertFalse(NotificationStyle.silentReminderChannel().vibrate)
    }

    @Test
    fun `у громких каналов есть название и описание`() {
        NotificationStyle.channels().forEach { channel ->
            assertTrue("у канала ${channel.id} нет названия", channel.name.isNotBlank())
            assertTrue(
                "у канала ${channel.id} нет описания",
                channel.description.isNotBlank()
            )
        }
    }
}
