package com.example.healthdiary.feature.settings.presentation.settings

import com.example.healthdiary.core.notifications.NotificationPreferences
import com.example.healthdiary.core.settings.ReminderMode
import com.example.healthdiary.core.settings.ReminderSettings

data class SettingsUiState(
    // Оформление
    val fontSizeScale: Float = 1.0f,
    val isDarkTheme: Boolean = false,

    // Напоминания об опросах
    val remindersEnabled: Boolean = false,

    /** Времена напоминаний, например ["08:30", "20:00"]. */
    val reminderTimes: List<String> = listOf(ReminderSettings.DEFAULT_TIME),

    /** Дни недели (ISO): 1 — понедельник, 7 — воскресенье. */
    val reminderDays: Set<Int> = ReminderSettings.ALL_DAYS,

    /** Со звуком или тихо. */
    val reminderMode: ReminderMode = ReminderMode.SOUND,

    // Безопасность
    val appProtectionEnabled: Boolean = false,

    /** Вход по отпечатку включён пользователем (дополнительно к коду). */
    val biometricUnlockEnabled: Boolean = false,

    /**
     * Категории уведомлений (v262): «Опросы», «Напоминания»,
     * «Системные» и режим «только важные».
     */
    val notifications: NotificationPreferences = NotificationPreferences(),

    // Диагностика (только тестовая сборка)
    /**
     * «Отправлять отчёты об ошибках автоматически» (breadcrumbs и
     * падения уходят на сервер). В обычной сборке переключателя нет.
     */
    val autoSendErrors: Boolean = false
)
