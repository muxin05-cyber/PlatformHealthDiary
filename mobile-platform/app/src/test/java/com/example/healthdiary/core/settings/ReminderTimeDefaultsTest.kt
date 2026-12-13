package com.example.healthdiary.core.settings

import com.example.healthdiary.core.notifications.ReminderSchedule
import com.example.healthdiary.core.storage.PreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Умолчание времени напоминания и одноразовая миграция прежнего
 * умолчания (20:00 → 10:00).
 *
 * Функции чистые (только строки и списки), поэтому проверяются
 * обычными JVM-тестами: логика та же, что на устройстве.
 */
class ReminderTimeDefaultsTest {

    // ── Умолчание ──────────────────────────────────────────────────

    @Test
    fun `умолчание напоминания - 10 часов утра`() {

        assertEquals("10:00", ReminderTimeDefaults.DEFAULT)

        // Одно и то же значение у всех трёх потребителей: настройки,
        // модель и старые ключи prefs.
        assertEquals("10:00", ReminderSettings.DEFAULT_TIME)
        assertEquals("10:00", PreferencesStore.DEFAULT_REMINDER_TIME)

        assertEquals(listOf("10:00"), ReminderSettings().times)
    }

    @Test
    fun `умолчание разбирается планировщиком`() {

        val (hour, minute) = ReminderSchedule.parseTime(
            ReminderTimeDefaults.DEFAULT
        )!!

        assertEquals(10, hour)
        assertEquals(0, minute)
    }

    // ── Миграция прежнего умолчания ────────────────────────────────

    @Test
    fun `прежнее умолчание 20_00 переносится на 10_00`() {

        assertEquals(
            listOf("10:00"),
            ReminderTimeDefaults.migrate(listOf("20:00"))
        )

        // Пробелы в значении миграции не мешают.
        assertEquals(
            listOf("10:00"),
            ReminderTimeDefaults.migrate(listOf(" 20:00 "))
        )
    }

    @Test
    fun `уже изменённое время не трогаем`() {

        assertNull(ReminderTimeDefaults.migrate(listOf("10:00")))
        assertNull(ReminderTimeDefaults.migrate(listOf("08:30")))
        assertNull(ReminderTimeDefaults.migrate(listOf("07:00")))
    }

    @Test
    fun `несколько времён означают ручную настройку`() {

        /*
         * Если пациент добавил второе время, он точно открывал
         * настройки — даже если одно из времён совпадает с прежним
         * умолчанием, переселять расписание нельзя.
         */
        assertNull(ReminderTimeDefaults.migrate(listOf("20:00", "08:00")))
        assertNull(ReminderTimeDefaults.migrate(listOf("09:00", "20:00")))
    }

    @Test
    fun `пустое расписание мигрировать нечего`() {

        assertNull(ReminderTimeDefaults.migrate(emptyList()))
    }

    @Test
    fun `прежнее умолчание отличается от нового`() {

        // Иначе миграция была бы бесконечной: значение совпадало бы
        // само с собой и перезаписывалось бы при каждом чтении.
        assertEquals("20:00", ReminderTimeDefaults.LEGACY_DEFAULT)

        assertNotEquals(
            ReminderTimeDefaults.LEGACY_DEFAULT,
            ReminderTimeDefaults.DEFAULT
        )
    }
}
