package com.example.healthdiary.core.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderSettingsTest {

    @Test
    fun `напоминания без дней или времён неактивны`() {

        assertFalse(
            ReminderSettings(enabled = true, days = emptySet()).isActive
        )

        assertFalse(
            ReminderSettings(enabled = true, times = emptyList()).isActive
        )

        assertFalse(
            ReminderSettings(enabled = false).isActive
        )
    }

    @Test
    fun `полностью заданные напоминания активны`() {

        val settings = ReminderSettings(
            enabled = true,
            times = listOf("08:30", "20:00"),
            days = ReminderSettings.WEEKDAYS
        )

        assertTrue(settings.isActive)
    }

    @Test
    fun `пресеты дней не пересекаются`() {

        val weekdays = ReminderSettings.WEEKDAYS
        val weekend = ReminderSettings.WEEKEND

        assertTrue(weekdays.intersect(weekend).isEmpty())
        assertTrue(weekdays.union(weekend) == ReminderSettings.ALL_DAYS)
    }

    @Test
    fun `у каждого дня есть подпись`() {

        ReminderSettings.ALL_DAYS.forEach { day ->
            assertTrue(day in 1..7)
            assertTrue(ReminderSettings.dayLabel(day).length == 2)
        }
    }
}
