package com.example.healthdiary.core.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.notifications.ReminderSchedule
import com.example.healthdiary.core.settings.ReminderSettings
import java.util.concurrent.TimeUnit

/**
 * Ежедневное обновление списка опросов на сегодня.
 *
 * Раньше кэш опросов обновлялся при открытии приложения и при
 * синхронизации ответов; если пациент не открывал приложение до
 * напоминания, оно срабатывало по старому кэшу. Теперь раз в сутки —
 * в **05:00** — приложение в фоне запрашивает свежий список опросов,
 * чтобы к утру на Главной уже лежали назначения на сегодня.
 *
 * Периодическая задача WorkManager с начальной задержкой до
 * ближайших 05:00. Это не точный будильник: в Doze система может
 * сдвинуть запуск, но к моменту напоминания кэш обычно уже свежий.
 * Без сети задача ждёт подключения (`NetworkType.CONNECTED`), а
 * неудачный запрос повторяется по backoff.
 *
 * Задача не показывает уведомлений и не трогает расписание
 * напоминаний — только кэш опросов.
 */
class DailySurveyRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {

        val app = applicationContext as? HealthDiaryApp
            ?: return Result.failure()

        val preferences = app.container.preferences

        val accountId = preferences.accountId ?: return Result.success()

        // Без серверной сессии запрос всё равно вернёт 401.
        if (preferences.serverToken.isNullOrBlank()) return Result.success()

        val refreshed = runCatching {
            app.container.surveyRepository.refreshFromServer(accountId)
        }.getOrElse { false }

        return if (refreshed) Result.success() else Result.retry()
    }

    companion object {

        private const val UNIQUE_NAME = "health_diary_daily_refresh"

        private const val REFRESH_HOUR = 5
        private const val REFRESH_MINUTE = 0

        /** Ставит ежедневное обновление; дубликат не создаётся. */
        fun schedule(context: Context) {

            runCatching {

                val now = System.currentTimeMillis()

                val next = ReminderSchedule.nextTriggerAt(
                    now = now,
                    hour = REFRESH_HOUR,
                    minute = REFRESH_MINUTE,
                    days = ReminderSettings.ALL_DAYS,
                    toleranceMs = 5_000L
                ) ?: return

                val initialDelay = (next - now).coerceAtLeast(0L)

                val request = PeriodicWorkRequestBuilder<DailySurveyRefreshWorker>(
                    24,
                    TimeUnit.HOURS
                )
                    .setInitialDelay(initialDelay, TimeUnit.MILLISECONDS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
            }
        }
    }
}
