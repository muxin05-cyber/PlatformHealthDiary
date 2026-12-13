package com.example.healthdiary.core.settings

/**
 * Частота напоминаний. Значение совпадает с ключом в prefs,
 * поэтому enum безопасно переживает перезапуск.
 */
enum class ReminderFrequency(val title: String) {
    DAILY("Каждый день"),
    WEEKDAYS("По будням"),
    WEEKLY("Раз в неделю");

    companion object {

        fun fromStorage(value: String?): ReminderFrequency =
            entries.firstOrNull { it.name == value } ?: DAILY
    }
}
