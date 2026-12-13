package com.example.healthdiary.core.telemetry

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.healthdiary.BuildConfig
import java.util.concurrent.TimeUnit

/**
 * Досылка очереди отчётов об ошибках.
 *
 * Отчёт мог не уйти сразу: сети не было, приложение закрылось, сработала
 * суточная квота. Воркер просыпается, когда сеть появилась (и
 * периодически — как страховка), и вызывает [ErrorReporter.flushNow].
 *
 * Отправка не влияет на работу приложения: ошибка сети — это `retry`,
 * а не падение, и пользователю ничего не показывается.
 */
class ErrorReportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result =
        runCatching { ErrorReporter.flushNow() }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )

    companion object {

        /** Уникальное имя одноразовой досылки: повторная заявка не плодит задачи. */
        private const val IMMEDIATE_NAME = "health_diary_error_reports_now"

        /** Периодическая страховка на случай потерянной одноразовой задачи. */
        private const val PERIODIC_NAME = "health_diary_error_reports_periodic"

        private const val PERIOD_MINUTES = 6L * 60L

        /**
         * Досылка «как только появится сеть».
         *
         * Ставится при каждой постановке отчёта в очередь; `KEEP` не
         * даёт десяти падениям создать десять задач.
         */
        fun enqueueNow(context: Context) {

            /* Вне тестовой сборки отчёты никуда не отправляются. */
            if (!BuildConfig.TEST_BUILD) return

            runCatching {
                val request = OneTimeWorkRequestBuilder<ErrorReportWorker>()
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                WorkManager.getInstance(context).enqueueUniqueWork(
                    IMMEDIATE_NAME,
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }

        /** Периодическая проверка очереди (раз в 6 часов, только при сети). */
        fun schedule(context: Context) {

            /* Вне тестовой сборки отправлять нечего — задача не нужна. */
            if (!BuildConfig.TEST_BUILD) return

            runCatching {
                val request = PeriodicWorkRequestBuilder<ErrorReportWorker>(
                    PERIOD_MINUTES,
                    TimeUnit.MINUTES
                )
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}
