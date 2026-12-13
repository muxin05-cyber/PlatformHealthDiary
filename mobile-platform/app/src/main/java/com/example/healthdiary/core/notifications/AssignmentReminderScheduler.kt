package com.example.healthdiary.core.notifications

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import java.util.concurrent.TimeUnit

/**
 * Постановка и снятие ежедневных напоминаний о необработанном
 * назначении.
 *
 * Одно назначение — одна цепочка одноразовых задач WorkManager:
 * через сутки, ещё через сутки и так [AssignmentReminderPlan.MAX_DAYS]
 * дней (см. [AssignmentReminderPlan]). Цепочка сохраняется на диск,
 * поэтому переживает перезагрузку телефона, обновление приложения и
 * смерть процесса — в отличие от счётчика в памяти или в
 * `SharedPreferences`.
 *
 * Все методы безопасны к повторным вызовам: постановка идёт через
 * `enqueueUniqueWork(KEEP)`, снятие — через `cancelUniqueWork` по всем
 * дням. Ошибки WorkManager не пробрасываются наружу: фоновая
 * оптимизация не должна ронять показ списка опросов, но и молчать
 * нельзя — пишем в logcat.
 */
class AssignmentReminderScheduler(
    private val context: Context
) {

    /**
     * Ставит цепочку напоминаний по обнаруженным назначениям.
     *
     * Вызывается из [com.example.healthdiary.data.repository
     * .SurveyAssignmentWatcher], то есть из обоих путей обнаружения:
     * фонового воркера и экрана «Мои опросы».
     */
    fun arm(items: List<MySurveyItem>) {
        items.forEach { item -> arm(AssignmentWatch.key(item)) }
    }

    /**
     * Ставит звено цепочки по ключу назначения.
     *
     * @param day 1 — первые сутки после обнаружения;
     *        значения больше [AssignmentReminderPlan.MAX_DAYS] и
     *        меньшие единицы игнорируются
     */
    fun arm(key: String, day: Int = AssignmentReminderPlan.FIRST_DAY) {

        if (key.isBlank() || !AssignmentReminderPlan.shouldRemind(day)) return

        runCatching {

            val request = OneTimeWorkRequestBuilder<AssignmentReminderWorker>()
                /*
                 * Задержка отсчитывается от постановки, а не от
                 * момента назначения: цепочку ставит фоновая проверка
                 * вскоре после назначения, а после перезагрузки
                 * недостающее звено доставляет BootReceiver — и в обоих
                 * случаях «через сутки после обнаружения» и есть
                 * правильный отсчёт.
                 */
                .setInitialDelay(
                    AssignmentReminderPlan.delayMs(day),
                    TimeUnit.MILLISECONDS
                )
                /*
                 * Без сети назначение не проверить, а напоминание о
                 * давно пройденном опросе раздражает. Задача с
                 * ограничением просто ждёт сети.
                 */
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(
                    workDataOf(
                        AssignmentReminderWorker.KEY_ASSIGNMENT to key,
                        AssignmentReminderWorker.KEY_DAY to day
                    )
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                AssignmentReminderPlan.uniqueWorkName(key, day),
                /*
                 * KEEP: повторное обнаружение того же назначения (экран
                 * и воркер работают независимо) не должно сбрасывать
                 * отсчёт и не должно создавать вторую цепочку.
                 */
                ExistingWorkPolicy.KEEP,
                request
            )
        }.onFailure { error ->
            Log.w(TAG, "Цепочка напоминаний о назначении $key не поставлена", error)
        }
    }

    /**
     * Прекращает напоминания по назначению [key]: опрос открыт или
     * пройден, «Позже» больше не актуально.
     *
     * Снимаются все дни сразу: в очереди WorkManager может быть
     * несколько звеньев, если день уже наступил и поставил следующее.
     */
    fun disarm(key: String) {

        if (key.isBlank()) return

        runCatching {

            val manager = WorkManager.getInstance(context)

            AssignmentReminderPlan.uniqueWorkNames(key).forEach { name ->
                manager.cancelUniqueWork(name)
            }
        }.onFailure { error ->
            Log.w(TAG, "Цепочка напоминаний о назначении $key не снята", error)
        }
    }

    /** Прекращает напоминания по списку назначений. */
    fun disarm(items: List<MySurveyItem>) {
        items.forEach { item -> disarm(AssignmentWatch.key(item)) }
    }

    /**
     * Доставляет недостающие звенья цепочки по уже известным
     * необработанным назначениям.
     *
     * Нужен после перезагрузки телефона и обновления приложения:
     * WorkManager восстанавливает свои задачи сам, но если запись
     * потерялась (очистка данных WorkManager, сбой обновления),
     * очередь необработанных назначений — единственный источник правды
     * о том, о чём пациент ещё не знает.
     *
     * @param pendingKeys ключи из очереди диалога «Вам назначен опрос»
     *        (`PreferencesStore.pendingAssignmentDialogKeys`)
     */
    fun armPending(pendingKeys: Collection<String>) {
        pendingKeys.forEach { key -> arm(key, AssignmentReminderPlan.FIRST_DAY) }
    }

    private companion object {
        const val TAG = "AssignmentReminders"
    }
}
