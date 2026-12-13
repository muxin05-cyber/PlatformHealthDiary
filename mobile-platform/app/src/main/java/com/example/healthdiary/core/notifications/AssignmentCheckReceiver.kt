package com.example.healthdiary.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.diagnostics.AssignmentCheckPlan
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.core.sync.MySurveysWorker

/**
 * Срабатывание будильника фоновой проверки назначений.
 *
 * Будильник ставит [AssignmentCheckAlarm] каждые 15 минут. Получатель
 * делает две вещи:
 *
 *  1. **ставит одноразовую проверку** (`MySurveysWorker`) — сам запрос к
 *     серверу здесь не выполняется: `BroadcastReceiver` обязан
 *     завершиться за секунды, а `GET api/surveys/mine` — сетевой вызов.
 *     Задача WorkManager переживёт закрытие процесса и дождётся сети;
 *  2. **ставит следующий будильник** — сразу, не дожидаясь результата
 *     проверки. Иначе при отсутствии сети задача осталась бы в очереди
 *     «ждёт подключения», а будильник — не поставленным, и цепочка
 *     проверок оборвалась бы до следующего запуска приложения.
 *
 * Если сети нет, немедленную проверку не ставим
 * ([AssignmentCheckPlan.onAlarm]): задача с ограничением «нужна сеть»
 * всё равно ждёт подключения, а повторные попытки вхолостую только
 * тратят батарею и засоряют журнал ошибок.
 */
class AssignmentCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {

        val container = runCatching {
            (context.applicationContext as? HealthDiaryApp)?.container
        }.getOrNull() ?: run {
            /*
             * Контейнера нет — процесс только поднимается. Будильник
             * переставит `BootReceiver`/следующий запуск приложения:
             * падать в получателе из-за этого нельзя.
             */
            Log.w(TAG, "Нет контейнера приложения — проверка не поставлена")
            return
        }

        val now = System.currentTimeMillis()

        val online = runCatching { container.networkMonitor.isOnline() }
            .getOrDefault(false)

        when (val action = AssignmentCheckPlan.onAlarm(now = now, online = online)) {

            AssignmentCheckPlan.AlarmAction.CheckNow -> {

                MySurveysWorker.enqueueNow(
                    context = context,
                    source = AssignmentCheckSource.ALARM
                )

                container.scheduleAssignmentAlarm(now)
            }

            is AssignmentCheckPlan.AlarmAction.ArmNext ->
                container.scheduleAssignmentAlarm(
                    now = now,
                    triggerAt = action.triggerAt
                )

            /*
             * Проверять не для кого (аккаунта/сессии нет): снимаем
             * будильник, а не будим устройство каждые 15 минут ради
             * запроса, который вернёт `401`.
             */
            AssignmentCheckPlan.AlarmAction.Cancel ->
                container.cancelAssignmentAlarm()
        }
    }

    private companion object {
        const val TAG = "AssignmentAlarm"
    }
}
