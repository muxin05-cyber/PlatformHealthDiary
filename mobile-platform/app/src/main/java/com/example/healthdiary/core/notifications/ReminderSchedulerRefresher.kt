package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.settings.ReminderSettings
import com.example.healthdiary.di.AppContainer

/**
 * Приводит будильники в соответствие с текущими настройками.
 *
 * Одна точка правды: вызывается при старте приложения, после
 * входа и выхода, при изменении настроек, после перезагрузки,
 * при возврате из системных настроек и при обновлении списка
 * опросов.
 *
 * v251: пересоздаёт и **опросные** будильники — те, что пациент
 * включил сам, согласившись напоминать в рекомендованное время
 * (`SurveyReminderRepository`). Они независимы от глобальных времён:
 * пациент мог не настраивать расписание вообще. От условия «есть
 * разрешение на уведомления и включён канал» они зависят так же, как
 * глобальные.
 */
object ReminderSchedulerRefresher {

    /**
     * Условия, без которых будильники не имеют смысла или ставятся
     * неточно. Снимок нужен, чтобы экран мог сравнить состояние до
     * ухода в системные настройки и после возврата: если появилось
     * разрешение на уведомления (или на точные будильники), включился
     * выключенный канал, расписание надо пересоздать — иначе остались
     * бы старые неточные будильники или их не было бы вовсе.
     */
    data class Conditions(
        val session: Boolean,
        val notifications: Boolean,
        val exactAlarms: Boolean,
        /** Включён ли системный канал напоминаний. */
        val channel: Boolean
    )

    fun conditions(container: AppContainer): Conditions {

        val context = container.appContext

        val mode = container.settingsRepository.settings.value.reminders.mode

        return Conditions(
            session = container.preferences.accountId != null,
            notifications = SurveyReminderNotifier.canPostNotifications(context),
            exactAlarms = container.reminderScheduler.canScheduleExactAlarms(),
            channel = NotificationChannels.isReminderChannelEnabled(context, mode)
        )
    }

    /**
     * @return true, если будильники поставлены; false — если сняты
     */
    fun refresh(container: AppContainer): Boolean = refresh(
        scheduler = container.reminderScheduler,
        reminders = container.settingsRepository.settings.value.reminders,
        hasSession = container.preferences.accountId != null,
        surveyReminders = container.surveyReminderRepository.decisions.value
    )

    /**
     * То же, но без контейнера: нужно экрану настроек, который знает
     * только планировщик, сессию и сохранённые решения по опросам
     * (например, после изменения времени напоминания или возврата из
     * системных настроек).
     *
     * @param surveyReminders решения по опросам (`templateId → "HH:mm" | "off"`).
     *        По умолчанию — пусто: тогда опросные будильники снимаются.
     *        Вызывающий, у которого решения есть, обязан их передать,
     *        иначе настройка глобального времени выключила бы
     *        напоминания по опросам.
     * @return true, если будильники поставлены; false — если сняты
     */
    fun refresh(
        scheduler: SurveyReminderScheduler,
        reminders: ReminderSettings,
        hasSession: Boolean,
        surveyReminders: Map<String, String> = emptyMap()
    ): Boolean {

        // Напоминания имеют смысл только для вошедшего пользователя и
        // только если система разрешает и уведомления, и их канал.
        val canNotify = scheduler.canPostNotifications() &&
                scheduler.isReminderChannelEnabled(reminders.mode)

        if (hasSession && canNotify) {

            /*
             * Глобальное расписание: выключено — снимаем только его
             * слоты, опросные будильники живут отдельно.
             */
            if (reminders.isActive) {
                scheduler.schedule(reminders)
            } else {
                scheduler.cancelAll()
            }

            val survey = scheduler.scheduleSurveyReminders(surveyReminders)

            return reminders.isActive || survey.alarms > 0
        }

        /*
         * Без сессии, без разрешения на уведомления или с выключенным
         * каналом будильники снимаются: иначе они срабатывали бы и
         * показывали напоминание человеку, который вышел из аккаунта,
         * или будили устройство ради уведомления, которое система
         * молча выбросит. Как только разрешение появится, экран или
         * возврат в приложение вызовут refresh повторно
         * (см. `SettingsScreen`, `MainActivity`, `AppContainer`).
         */
        scheduler.cancelAllReminders()
        return false
    }
}
