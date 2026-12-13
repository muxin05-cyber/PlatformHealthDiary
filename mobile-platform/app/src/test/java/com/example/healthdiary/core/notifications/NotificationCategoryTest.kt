package com.example.healthdiary.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Категории уведомлений и режим «только важные» (v262).
 *
 * Правила пользователя («все / только важные / никакие» на категорию)
 * должны считаться в одном месте: если настройка экрана и показа
 * разойдутся, пациент выключит напоминания, а они продолжат приходить
 * — это ровно та жалоба, из-за которой появился этот файл.
 */
class NotificationCategoryTest {

    @Test
    fun `категорий ровно три и у каждой есть канал`() {
        /*
         * Категория без канала означает уведомление, которое Android 8+
         * молча выбросит. Соответствие проверяется явно.
         */
        assertEquals(3, NotificationCategory.entries.size)

        NotificationCategory.entries.forEach { category ->
            assertTrue(
                "у категории ${category.key} нет канала",
                category.channelId.isNotBlank()
            )
            assertTrue(category.title.isNotBlank())
            assertTrue(category.description.isNotBlank())
        }

        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT,
            NotificationCategory.Surveys.channelId
        )
        assertEquals(
            NotificationChannels.CHANNEL_SURVEY_REMINDER,
            NotificationCategory.Reminders.channelId
        )
        assertEquals(
            NotificationChannels.CHANNEL_SYNC_STATUS,
            NotificationCategory.System.channelId
        )
    }

    @Test
    fun `важное — только назначения врача`() {
        assertTrue(NotificationCategory.Surveys.important)
        assertFalse(NotificationCategory.Reminders.important)
        assertFalse(NotificationCategory.System.important)
    }

    @Test
    fun `по умолчанию приходят все категории`() {
        val defaults = NotificationPreferences()

        NotificationCategory.entries.forEach { category ->
            assertTrue(
                "категория ${category.key} выключена по умолчанию",
                defaults.allows(category)
            )
        }

        assertFalse(defaults.importantOnly)
    }

    @Test
    fun `выключенная категория не пропускает уведомление`() {
        val prefs = NotificationPreferences(reminders = false)

        assertFalse(prefs.allows(NotificationCategory.Reminders))
        assertTrue(prefs.allows(NotificationCategory.Surveys))
    }

    @Test
    fun `только важные отменяет неважные категории`() {
        val prefs = NotificationPreferences(importantOnly = true)

        assertTrue(prefs.allows(NotificationCategory.Surveys))
        assertFalse(prefs.allows(NotificationCategory.Reminders))
        assertFalse(prefs.allows(NotificationCategory.System))
    }

    @Test
    fun `только важные сильнее включённого переключателя`() {
        /*
         * Переключатель «Напоминания» остаётся включённым, но режим
         * «только важные» их всё равно не пропускает: тихие
         * уведомления тоже занимают шторку.
         */
        val prefs = NotificationPreferences(
            reminders = true,
            importantOnly = true
        )

        assertTrue(prefs.enabled(NotificationCategory.Reminders))
        assertFalse(prefs.allows(NotificationCategory.Reminders))
    }

    @Test
    fun `важное нельзя отключить режимом только важные`() {
        val prefs = NotificationPreferences(surveys = false, importantOnly = true)

        assertFalse(prefs.allows(NotificationCategory.Surveys))
    }

    @Test
    fun `изменение категории не трогает остальные`() {
        val prefs = NotificationPreferences()
            .withCategory(NotificationCategory.System, false)

        assertFalse(prefs.allows(NotificationCategory.System))
        assertTrue(prefs.allows(NotificationCategory.Surveys))
        assertTrue(prefs.allows(NotificationCategory.Reminders))
    }

    @Test
    fun `категории не совпадают по ключу`() {
        assertEquals(
            NotificationCategory.entries.size,
            NotificationCategory.entries.map { it.key }.distinct().size
        )
    }
}
