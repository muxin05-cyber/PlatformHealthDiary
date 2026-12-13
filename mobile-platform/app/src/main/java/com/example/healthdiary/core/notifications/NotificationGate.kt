package com.example.healthdiary.core.notifications

import android.content.Context
import com.example.healthdiary.core.storage.PreferencesStore

/**
 * Проверка «этому уведомлению разрешено прийти» для фоновых процессов.
 *
 * <h2>Почему не `PreferencesStore`</h2>
 *
 * Уведомления показывают воркеры, будильники и приёмники — у них есть
 * только `Context`, а `PreferencesStore` собирается с `CryptoManager`
 * (шифрование токенов, ключ из keystore). Ради четырёх булевых значений
 * поднимать keystore нельзя: на некоторых прошивках он открывается
 * сотни миллисекунд, а уведомление опаздывает. Поэтому здесь чтение
 * тех же ключей напрямую, а имена ключей объявлены публично в
 * [PreferencesStore] — расходиться с настройками экрана они не могут.
 *
 * <h2>Что проверяется</h2>
 *
 * 1. Пользовательская категория («Опросы», «Напоминания», «Системные»)
 *    и режим «только важные» — [NotificationPreferences].
 * 2. Разрешение `POST_NOTIFICATIONS` и выключенный системный канал —
 *    это проверяют вызывающие (`SurveyReminderNotifier`), потому что
 *    там же пишется журнал отказа.
 *
 * Отказ по настройкам — не ошибка: вызывающий просто не показывает
 * уведомление. Но назначение при этом **не** помечается «виденным»
 * (см. `MySurveysWorker`): если пациент включит категорию снова, оно
 * придёт.
 */
object NotificationGate {

    /** Текущие настройки категорий из prefs. */
    fun preferences(context: Context): NotificationPreferences {

        val prefs = context.getSharedPreferences(
            PreferencesStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE
        )

        return NotificationPreferences(
            surveys = prefs.getBoolean(PreferencesStore.KEY_NOTIFY_SURVEYS, true),
            reminders = prefs.getBoolean(PreferencesStore.KEY_NOTIFY_REMINDERS, true),
            system = prefs.getBoolean(PreferencesStore.KEY_NOTIFY_SYSTEM, true),
            importantOnly = prefs.getBoolean(
                PreferencesStore.KEY_NOTIFY_IMPORTANT_ONLY,
                false
            )
        )
    }

    /** Можно ли показать уведомление категории [category]. */
    fun allows(context: Context, category: NotificationCategory): Boolean =
        preferences(context).allows(category)

    /**
     * Сколько непросмотренных назначений показывает индикатор на
     * вкладке «Мои опросы».
     *
     * Счётчик пишет [NewAssignmentNotifier] при показе уведомления, а
     * сбрасывает экран «Мои опросы», когда пациент его открыл.
     */
    fun unreadAssignments(context: Context): Int =
        context.getSharedPreferences(
            PreferencesStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE
        ).getInt(PreferencesStore.KEY_UNREAD_ASSIGNMENTS, 0).coerceAtLeast(0)

    /** Обнулить счётчик непросмотренных назначений. */
    fun clearUnreadAssignments(context: Context) {
        context.getSharedPreferences(
            PreferencesStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE
        ).edit().putInt(PreferencesStore.KEY_UNREAD_ASSIGNMENTS, 0).apply()
    }
}
