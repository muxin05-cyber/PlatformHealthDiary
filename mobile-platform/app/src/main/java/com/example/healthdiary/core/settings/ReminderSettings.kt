package com.example.healthdiary.core.settings

/**
 * Как показывать напоминание: со звуком и вибрацией или молча,
 * только в шторке уведомлений.
 */
enum class ReminderMode(val title: String, val description: String) {

    SOUND(
        title = "Со звуком",
        description = "Уведомление приходит со звуком и вибрацией"
    ),

    SILENT(
        title = "Без звука",
        description = "Тихо появляется в шторке уведомлений"
    )
}

/**
 * Настройки напоминаний об опросах.
 *
 * @param times список времён в формате "HH:mm"; сколько раз в день
 *        показывать напоминание, столько здесь и значений
 * @param days дни недели в ISO-нумерации (1 — понедельник,
 *        7 — воскресенье); пустой набор означает «не напоминать»
 * @param mode звуковое уведомление или тихое
 */
data class ReminderSettings(
    val enabled: Boolean = false,
    val times: List<String> = listOf(DEFAULT_TIME),
    val days: Set<Int> = ALL_DAYS,
    val mode: ReminderMode = ReminderMode.SOUND
) {

    val isActive: Boolean
        get() = enabled && times.isNotEmpty() && days.isNotEmpty()

    companion object {

        /**
         * Время напоминания по умолчанию — 10:00.
         * Миграция прежнего умолчания 20:00 — в [ReminderTimeDefaults].
         */
        const val DEFAULT_TIME = ReminderTimeDefaults.DEFAULT

        /** Максимум времён: больше — это уже не напоминание, а спам. */
        const val MAX_TIMES = 6

        val ALL_DAYS: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7)
        val WEEKDAYS: Set<Int> = setOf(1, 2, 3, 4, 5)
        val WEEKEND: Set<Int> = setOf(6, 7)

        /** Короткие подписи для чипов выбора дней. */
        val DAY_LABELS: List<Pair<Int, String>> = listOf(
            1 to "Пн",
            2 to "Вт",
            3 to "Ср",
            4 to "Чт",
            5 to "Пт",
            6 to "Сб",
            7 to "Вс"
        )

        fun dayLabel(day: Int): String =
            DAY_LABELS.firstOrNull { it.first == day }?.second ?: "?"
    }
}
