package com.example.healthdiary.core.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.util.DateFormats
import java.util.concurrent.TimeUnit

/**
 * Резервная проверка напоминаний, когда приложение закрыто.
 *
 * Основной механизм — будильники `AlarmManager` (см.
 * [SurveyReminderScheduler]). Начиная с Android 12 без разрешения
 * на точные будильники они становятся неточными, а в Doze система
 * вправе отложить их на часы; на некоторых прошивках «закрытое»
 * приложение вообще не получает будильник. В результате настройки
 * напоминаний выглядят включёнными, а уведомление не приходит.
 *
 * Эта периодическая задача — страховка: раз в 15 минут она
 * проверяет, не наступило ли время одного из напоминаний сегодня,
 * и если будильник не сработал — показывает уведомление сама.
 * Работает без сети: напоминание локальное.
 *
 * Защита от дублей — [com.example.healthdiary.core.storage
 * .PreferencesStore.reminderShownTimes]: и будильник, и эта проверка
 * отмечают показанное время; повторно одно и то же напоминание за
 * день не приходит. Слишком старое время (больше
 * [DELIVERY_WINDOW_MS] назад) не показываем: напоминание «пора пройти
 * опрос» в конце дня только раздражает.
 *
 * С 15 минутами период — системный минимум WorkManager; чаще нельзя.
 */
class ReminderDeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {

        val app = applicationContext as? HealthDiaryApp
            ?: return Result.failure()

        val container = app.container
        val preferences = container.preferences

        // Напоминания имеют смысл только для вошедшего пользователя.
        val accountId = preferences.accountId ?: return Result.success()

        val reminders = container.settingsRepository.settings.value.reminders

        if (!reminders.isActive) return Result.success()

        if (!SurveyReminderNotifier.canPostNotifications(app)) {
            return Result.success()
        }

        if (!NotificationChannels.isReminderChannelEnabled(app, reminders.mode)) {
            return Result.success()
        }

        val now = System.currentTimeMillis()

        if (!ReminderSchedule.isScheduledDay(now, reminders.days)) {
            return Result.success()
        }

        val today = DateFormats.todayIso(now)

        val shownToday = preferences.reminderShownTimes(today)

        /*
         * Собираем все слоты, время которых наступило и ещё актуально.
         * Показываем одно уведомление (у него один id), а отмечаем все
         * найденные: иначе следующий запуск снова увидел бы их
         * неотмеченными.
         */
        val due = reminders.times.filter { time ->

            val (hour, minute) = ReminderSchedule.parseTime(time)
                ?: return@filter false

            time !in shownToday &&
                    ReminderSchedule.isDueNow(
                        now = now,
                        hour = hour,
                        minute = minute,
                        windowMs = DELIVERY_WINDOW_MS
                    )
        }

        if (due.isEmpty()) return Result.success()

        /*
         * Обновляем кэш перед проверкой: ежедневный воркер мог не
         * сработать, и тогда по старому кэшу можно было бы ошибочно
         * решить, что проходить нечего. Ошибка сети не подавляет
         * напоминание — показываем (fail-open).
         */
        val refreshed = runCatching {
            container.surveyRepository.refreshFromServer(accountId)
        }.getOrDefault(false)

        val surveys = runCatching {
            container.surveyRepository.cachedSurveys(accountId)
        }.getOrDefault(emptyList())

        if (refreshed && !ReminderSurveyGate.hasWork(surveys, now)) {

            /*
             * Отмечаем слоты показанными, иначе watchdog будет
             * повторять запрос каждые 15 минут в окне до часа.
             */
            due.forEach { time ->
                preferences.markReminderShown(today, time)
            }

            return Result.success()
        }

        val shown = SurveyReminderNotifier.notify(
            context = app,
            mode = reminders.mode
        )

        if (shown) {
            due.forEach { time ->
                preferences.markReminderShown(today, time)
            }
        }

        /*
         * Заодно переставляем будильники: если основной механизм
         * потерял расписание (задача выполнилась, а будильник нет),
         * следующее напоминание снова будет запланировано. Делаем это
         * только после реального показа, чтобы не отменять будильник,
         * который сейчас должен сработать.
         */
        ReminderSchedulerRefresher.refresh(container)

        return Result.success()
    }

    companion object {

        private const val UNIQUE_NAME = "health_diary_reminder_watchdog"

        private const val INTERVAL_MINUTES = 15L

        /**
         * Насколько опоздавшее напоминание ещё имеет смысл показывать.
         * Час, а не четыре: при потере будильника напоминание не
         * должно всплывать ближе к вечеру, когда опрос уже неактуален.
         */
        private const val DELIVERY_WINDOW_MS = 60L * 60L * 1000L

        /** Ставит периодическую проверку; дубликат не создаётся. */
        fun schedule(context: Context) {

            runCatching {

                val request = PeriodicWorkRequestBuilder<ReminderDeliveryWorker>(
                    INTERVAL_MINUTES,
                    TimeUnit.MINUTES
                ).build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            }
        }
    }
}
