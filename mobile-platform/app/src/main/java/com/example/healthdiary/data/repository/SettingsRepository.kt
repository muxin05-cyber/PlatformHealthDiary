package com.example.healthdiary.data.repository

import com.example.healthdiary.core.notifications.NotificationCategory
import com.example.healthdiary.core.notifications.NotificationPreferences
import com.example.healthdiary.core.notifications.ReminderSchedule
import com.example.healthdiary.core.settings.ReminderMode
import com.example.healthdiary.core.settings.ReminderSettings
import com.example.healthdiary.core.settings.ReminderTimeDefaults
import com.example.healthdiary.core.storage.PreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class AppSettings(
    val isDarkTheme: Boolean = false,
    val fontSizeScale: Float = 1.0f,
    val reminders: ReminderSettings = ReminderSettings(),
    /** Защита выключена по умолчанию — включает только пользователь. */
    val appLockEnabled: Boolean = false,
    /**
     * Вход по отпечатку — дополнительный способ поверх кода.
     * По умолчанию выключен: нужно явное согласие пользователя.
     */
    val biometricUnlockEnabled: Boolean = false,
    /**
     * Автоматическая отправка отчётов об ошибках (только тестовая
     * сборка). Умолчание — `TEST_BUILD`: тестировщик должен получать
     * отчёты, не заходя в настройки, а обычная сборка их не шлёт вовсе.
     */
    val autoSendErrors: Boolean = false,
    /**
     * Категории уведомлений (v262): «Опросы», «Напоминания»,
     * «Системные» и режим «только важные».
     *
     * Лежат в общих настройках (а не в настройках напоминаний), потому
     * что относятся ко всем трём каналам сразу, а не к расписанию.
     */
    val notifications: NotificationPreferences = NotificationPreferences()
)

/**
 * Настройки оформления и напоминаний.
 *
 * Напоминания описываются набором времён и набором дней недели:
 * пользователь может, например, напоминать в 08:30 и 20:00 только
 * по будням. Старые настройки (одно время + «частота») переносятся
 * в новую модель при первом чтении.
 */
class SettingsRepository(
    private val preferences: PreferencesStore
) {

    private val _settings = MutableStateFlow(read())

    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun setDarkTheme(isDark: Boolean) {
        preferences.isDarkTheme = isDark
        _settings.update { it.copy(isDarkTheme = isDark) }
    }

    fun setFontScale(scale: Float) {
        val normalized = scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        preferences.fontSizeScale = normalized
        _settings.update { it.copy(fontSizeScale = normalized) }
    }

    // ── Напоминания ─────────────────────────────────────────────────

    fun setRemindersEnabled(enabled: Boolean) {
        preferences.remindersEnabled = enabled
        _settings.update {
            it.copy(reminders = it.reminders.copy(enabled = enabled))
        }
    }

    fun addReminderTime(time: String): Boolean {

        val normalized = normalizeTime(time) ?: return false

        val current = _settings.value.reminders

        if (current.times.size >= ReminderSettings.MAX_TIMES) return false
        if (normalized in current.times) return false

        val updated = (current.times + normalized).sorted()

        preferences.reminderTimes = updated

        _settings.update {
            it.copy(reminders = it.reminders.copy(times = updated))
        }

        return true
    }

    fun removeReminderTime(time: String) {

        val current = _settings.value.reminders

        // Последнее время не удаляем: иначе напоминание станет
        // бессмысленным, а пользователь этого не заметит.
        if (current.times.size <= 1) return

        val updated = current.times - time

        preferences.reminderTimes = updated

        _settings.update {
            it.copy(reminders = it.reminders.copy(times = updated))
        }
    }

    fun toggleReminderDay(day: Int): Boolean {

        if (day !in 1..7) return false

        val current = _settings.value.reminders

        val updated = if (day in current.days) {
            current.days - day
        } else {
            current.days + day
        }

        // Хотя бы один день должен остаться выбранным.
        if (updated.isEmpty()) return false

        preferences.reminderDays = updated

        _settings.update {
            it.copy(reminders = it.reminders.copy(days = updated))
        }

        return true
    }

    fun setReminderDays(days: Set<Int>) {

        val cleaned = days.filter { it in 1..7 }.toSet()

        if (cleaned.isEmpty()) return

        preferences.reminderDays = cleaned

        _settings.update {
            it.copy(reminders = it.reminders.copy(days = cleaned))
        }
    }

    /** Со звуком или тихо — влияет на канал уведомления. */
    fun setReminderMode(mode: ReminderMode) {

        preferences.reminderMode = mode.name

        _settings.update {
            it.copy(reminders = it.reminders.copy(mode = mode))
        }
    }

    /**
     * Блокировка приложения паролем аккаунта. Пароль не хранится
     * в настройках: проверка выполняется по хешу в таблице accounts.
     */
    fun setAppLockEnabled(enabled: Boolean) {
        preferences.appLockEnabled = enabled
        _settings.update { it.copy(appLockEnabled = enabled) }
    }

    /** Разрешить (или запретить) отпечаток: дополнительный вход к коду. */
    fun setBiometricUnlockEnabled(enabled: Boolean) {
        preferences.biometricUnlockEnabled = enabled
        _settings.update { it.copy(biometricUnlockEnabled = enabled) }
    }

    /**
     * Переключатель «Отправлять отчёты об ошибках автоматически».
     *
     * Само значение живёт в общих prefs, потому что его читает ещё и
     * `ErrorReporter` (в обработчике падения, до создания контейнера).
     * Здесь — единственный путь записи из интерфейса.
     */
    fun setAutoSendErrors(enabled: Boolean) {
        preferences.autoSendErrors = enabled
        _settings.update { it.copy(autoSendErrors = enabled) }
    }

    // ── Категории уведомлений (v262) ────────────────────────────────

    /**
     * Включает или выключает категорию уведомлений.
     *
     * Пишем и в prefs, и в состояние: prefs читают фоновые процессы
     * ([com.example.healthdiary.core.notifications.NotificationGate]),
     * а состояние — экран настроек. Расписание напоминаний после этого
     * не пересобирается: выключенная категория проверяется в момент
     * показа уведомления, а не при постановке будильника — так
     * включение категории начинает работать сразу, без повторной
     * постановки будильников.
     */
    fun setNotificationCategoryEnabled(
        category: NotificationCategory,
        enabled: Boolean
    ) {
        when (category) {
            NotificationCategory.Surveys -> preferences.notifySurveysEnabled = enabled
            NotificationCategory.Reminders -> preferences.notifyRemindersEnabled = enabled
            NotificationCategory.System -> preferences.notifySystemEnabled = enabled
        }

        _settings.update {
            it.copy(
                notifications = it.notifications.withCategory(category, enabled)
            )
        }
    }

    /** Режим «только важные»: важное — новые назначения от врача. */
    fun setNotificationsImportantOnly(enabled: Boolean) {
        preferences.notifyImportantOnly = enabled
        _settings.update {
            it.copy(notifications = it.notifications.copy(importantOnly = enabled))
        }
    }

    /**
     * Полный сброс защиты устройства при регистрации нового аккаунта
     * и при восстановлении доступа по паролю аккаунта.
     *
     * Важно менять и prefs, и закэшированное состояние: иначе UI
     * до перезапуска продолжал бы считать защиту включённой.
     *
     * Отметка «предложение защиты показано» теперь хранится на
     * аккаунт: у нового пользователя её заведомо нет, поэтому окно
     * установки кода появится. Дополнительно чистим отметку текущего
     * аккаунта (если он известен) и старый глобальный ключ — иначе
     * предложение осталось бы скрытым после сброса.
     */
    fun resetLock() {
        preferences.appLockEnabled = false
        preferences.appLockPinHash = null
        preferences.resetSecurityPromptShown(preferences.accountId)
        preferences.biometricUnlockEnabled = false

        _settings.update {
            it.copy(
                appLockEnabled = false,
                biometricUnlockEnabled = false
            )
        }
    }

    /**
     * Код отключён — предложение установки защиты должно вернуться.
     *
     * Сбрасывается только отметка своего аккаунта: решение других
     * профилей на этом устройстве не трогаем.
     */
    fun resetSecurityPrompt(accountId: String?) {
        preferences.resetSecurityPromptShown(accountId)
    }

    // ── Чтение и миграция ───────────────────────────────────────────

    private fun read(): AppSettings = AppSettings(
        isDarkTheme = preferences.isDarkTheme,
        fontSizeScale = preferences.fontSizeScale,
        reminders = readReminders(),
        appLockEnabled = preferences.appLockEnabled,
        biometricUnlockEnabled = preferences.biometricUnlockEnabled,
        autoSendErrors = preferences.autoSendErrors,
        notifications = NotificationPreferences(
            surveys = preferences.notifySurveysEnabled,
            reminders = preferences.notifyRemindersEnabled,
            system = preferences.notifySystemEnabled,
            importantOnly = preferences.notifyImportantOnly
        )
    )

    /**
     * Читает новую модель и при необходимости переносит старую:
     * одно время (`reminder_time`) и «частоту» (`reminder_frequency`).
     */
    private fun readReminders(): ReminderSettings {

        migrateDefaultReminderTime()

        val storedTimes = preferences.reminderTimes

        val times = if (storedTimes.isEmpty()) {

            val legacyTime = normalizeTime(preferences.reminderTime)
                ?: ReminderSettings.DEFAULT_TIME

            val migrated = listOf(legacyTime)

            preferences.reminderTimes = migrated

            migrated
        } else {
            storedTimes.sorted()
        }

        val storedDays = preferences.reminderDays

        val days = if (storedDays.isEmpty()) {

            val migrated = when (preferences.reminderFrequency) {
                PreferencesStore.FREQUENCY_WEEKDAYS -> ReminderSettings.WEEKDAYS
                PreferencesStore.FREQUENCY_WEEKLY -> ReminderSettings.ALL_DAYS
                else -> ReminderSettings.ALL_DAYS
            }

            preferences.reminderDays = migrated

            migrated
        } else {
            storedDays
        }

        return ReminderSettings(
            enabled = preferences.remindersEnabled,
            times = times,
            days = days,
            mode = readMode()
        )
    }

    private fun readMode(): ReminderMode = when (preferences.reminderMode) {
        PreferencesStore.MODE_SILENT -> ReminderMode.SILENT
        else -> ReminderMode.SOUND
    }

    /**
     * Одноразовая миграция прежнего умолчания 20:00 → 10:00.
     *
     * Отметку «уже мигрировали» ставим в любом случае — даже если
     * менять было нечего: иначе проверка повторялась бы при каждом
     * запуске, а время, выбранное пациентом после миграции, при
     * следующем чтении снова сравнивалось бы с прежним умолчанием.
     *
     * Почему 20:00 меняем, даже если пациент мог выбрать его сам:
     * отличить одно от другого в prefs нельзя (флага «время менял
     * пользователь» прежние версии не писали), а вечернее умолчание —
     * именно то, что осталось у большинства установок. Меняем только
     * ОДИНОЧНОЕ время: несколько времён пациент точно настраивал сам.
     */
    private fun migrateDefaultReminderTime() {

        if (preferences.reminderDefaultTimeMigrated) return

        val stored = preferences.reminderTimes

        val migrated = ReminderTimeDefaults.migrate(stored)

        if (migrated != null) {

            preferences.reminderTimes = migrated
        } else if (stored.isEmpty()) {

            /*
             * Совсем старые версии хранили одно время отдельным ключом
             * (`reminder_time`). Он тоже мог остаться с умолчанием 20:00.
             */
            val legacy = ReminderTimeDefaults.migrate(
                listOf(preferences.reminderTime)
            )

            if (legacy != null) {
                preferences.reminderTime = ReminderTimeDefaults.DEFAULT
                preferences.reminderTimes = legacy
            }
        }

        preferences.reminderDefaultTimeMigrated = true
    }

    private fun normalizeTime(value: String): String? {

        val (hour, minute) = ReminderSchedule.parseTime(value) ?: return null

        return ReminderSchedule.formatTime(hour, minute)
    }

    companion object {
        const val MIN_FONT_SCALE = 0.8f
        const val MAX_FONT_SCALE = 1.5f
    }
}
