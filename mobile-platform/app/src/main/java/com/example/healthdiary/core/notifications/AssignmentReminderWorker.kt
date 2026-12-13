package com.example.healthdiary.core.notifications

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.di.AppContainer
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch

/**
 * Одно звено цепочки ежедневных напоминаний о назначении.
 *
 * Запускается через сутки после обнаружения назначения (и через сутки
 * после предыдущего звена). На каждом запуске:
 *  1. читает текущий список «Моих опросов» (без изменения состояния
 *     «виденного» — только чтение);
 *  2. если опрос пройден или назначения больше нет — цепочка
 *     прекращается ([AssignmentReminderPlan.shouldStop]);
 *  3. иначе показывает уведомление «Вам назначен опрос «…»» с
 *     **тем же id**, что у первого уведомления, — повтор заменяет
 *     предыдущую строку в шторке, а не добавляет вторую;
 *  4. если дни ещё остались — ставит следующее звено.
 *
 * Сеть обязательна (ограничение ставит
 * [AssignmentReminderScheduler]): без списка опросов нельзя понять,
 * нужно ли напоминать. Если запрос не удался — `retry()` с
 * экспоненциальной паузой; после [MAX_ATTEMPTS] попыток звено
 * сдаётся, чтобы цепочка не крутилась бесконечно.
 */
class AssignmentReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {

        val app = applicationContext as? HealthDiaryApp
            ?: return Result.failure()

        val container = app.container
        val preferences = container.preferences

        /* Нет аккаунта или сессии — проверять нечего, цепочка кончилась. */
        val accountId = preferences.accountId ?: return Result.success()

        if (preferences.serverToken.isNullOrBlank()) return Result.success()

        val key = inputData.getString(KEY_ASSIGNMENT) ?: return Result.success()

        val day = inputData.getInt(KEY_DAY, AssignmentReminderPlan.FIRST_DAY)

        if (!AssignmentReminderPlan.shouldRemind(day)) return Result.success()

        val items = container.assignmentWatcher.peek().getOrNull()

        if (items == null) {

            Log.w(TAG, "Список опросов не прочитан — напоминание дня $day отложено")

            /*
             * Сеть «есть», а сервер не ответил: обычный повтор с
             * паузой. Ограничение по попыткам нужно, чтобы звено не
             * висело сутками — следующий день всё равно поставится
             * при первом успешном запуске.
             */
            return if (runAttemptCount < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                scheduleNextDay(container, key, day)
                Result.success()
            }
        }

        val item = items.firstOrNull { AssignmentWatch.key(it) == key }

        if (item == null || AssignmentReminderPlan.shouldStop(item)) {
            Log.i(TAG, "Напоминания о назначении $key прекращены: опрос неактуален")
            return Result.success()
        }

        val shown = NewAssignmentNotifier.notify(
            context = app,
            assignments = listOf(item),
            reminderDay = day
        )

        /*
         * Даже если показать не удалось (нет разрешения, канал
         * выключен), цепочка продолжается: пациент может выдать
         * разрешение завтра — и напоминание всё равно придёт.
         */
        Log.i(
            TAG,
            "Напоминание дня $day о назначении $key: показано ${shown.size}"
        )

        scheduleNextDay(container, key, day)

        return Result.success()
    }

    /** Ставит звено следующего дня, если дни ещё остались. */
    private fun scheduleNextDay(
        container: AppContainer,
        key: String,
        day: Int
    ) {

        val next = AssignmentReminderPlan.nextDay(day) ?: return

        container.assignmentReminderScheduler.arm(key, next)
    }

    companion object {

        /** Ключ назначения (`AssignmentWatch.key`) во входных данных. */
        const val KEY_ASSIGNMENT = "assignment_key"

        /** Номер дня цепочки (1…[AssignmentReminderPlan.MAX_DAYS]). */
        const val KEY_DAY = "assignment_day"

        private const val TAG = "AssignmentReminders"

        /** Сколько раз повторять звено, если сервер не отвечает. */
        private const val MAX_ATTEMPTS = 3
    }
}
