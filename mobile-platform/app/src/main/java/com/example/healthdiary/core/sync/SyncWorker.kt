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
import java.util.concurrent.TimeUnit

/**
 * Фоновая отправка очередей.
 *
 * Дополняет синхронизацию «внутри процесса» (см. SyncCoordinator):
 * CoroutineWorker переживает смерть процесса и запускается системой
 * при появлении сети или по расписанию. Одна попытка — один вызов
 * [com.example.healthdiary.data.sync.SyncCoordinator.syncNow], который
 * сам решает, какие ответы пора отправлять и как накапливать паузу.
 *
 * Здесь же разбираются очереди смены пароля и удаления аккаунта:
 * они не ответы на опросы, но тоже должны уйти на сервер без участия
 * пользователя — и пережить перезапуск приложения.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? HealthDiaryApp
            ?: return Result.failure()

        return runCatching {
            app.container.accountQueue.processAll()
            app.container.syncCoordinator.syncNow()
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }

    companion object {
        private const val UNIQUE_NAME = "health_diary_answer_sync"
        private const val INTERVAL_MINUTES = 15L

        /**
         * Ставит периодическую задачу отправки (раз в 15 минут, только
         * при сети). Повторный вызов не дублирует уже существующую.
         */
        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<SyncWorker>(
                    INTERVAL_MINUTES, TimeUnit.MINUTES
                )
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}
