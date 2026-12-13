package com.example.healthdiary.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.core.sync.MySurveysWorker

/**
 * Срабатывание ежедневного утреннего будильника ([DailyCheckAlarm]).
 *
 * Делает ровно три вещи и всегда в этом порядке:
 *
 *  1. **переставляет утренний будильник на завтра** — сразу, до любой
 *     работы. Это главное правило цепочки: если поставить его «после
 *     проверки», то при отсутствии сети (или падении процесса) следующего
 *     утра просто не будет, и один пропуск превратился бы в тишину
 *     навсегда;
 *  2. **переставляет 15-минутный будильник проверки**
 *     ([AssignmentCheckAlarm]) — на случай, если он потерялся: утренний
 *     будильник как раз и нужен для восстановления цепочки;
 *  3. **ставит одноразовую проверку** `GET api/surveys/mine`
 *     (`MySurveysWorker`). Сам запрос здесь не выполняется:
 *     `BroadcastReceiver` обязан завершиться за секунды, а задача
 *     WorkManager переживёт закрытие процесса и дождётся сети.
 *
 * Проверка ставится независимо от того, есть ли сейчас сеть: утреннее
 * окно — единственный запуск за сутки, и лучше дождаться сети в очереди
 * WorkManager, чем пропустить день.
 */
class MorningCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {

        val app = context.applicationContext as? HealthDiaryApp ?: run {
            /*
             * Контейнера нет — процесс только поднимается. Будильники
             * переставит `BootReceiver` или следующий запуск
             * приложения; падать в получателе из-за этого нельзя.
             */
            Log.w(TAG, "Нет контейнера приложения — утренняя проверка не поставлена")
            return
        }

        val now = System.currentTimeMillis()

        val container = app.container

        /*
         * 1. Следующее утро — сразу. `arm` идемпотентен: прежний
         * будильник с тем же request-code/data заменяется.
         */
        container.scheduleDailyCheckAlarm(now)

        /*
         * 2. 15-минутная цепочка: после каждой проверки, в том числе
         * утренней. Если она цела, момент просто пересчитается от
         * текущего времени.
         */
        container.scheduleAssignmentAlarm(now)

        /*
         * 3. Одноразовая проверка. Источник — `morning`: в диагностике
         * видно, что сработал именно утренний будильник.
         */
        MySurveysWorker.enqueueNow(
            context = context,
            source = AssignmentCheckSource.MORNING
        )

        Log.i(
            TAG,
            "Утренняя проверка назначений поставлена; " +
                    "следующий утренний будильник — " +
                    DailyMorningPlan.untilMorningLabel(now)
        )
    }

    private companion object {
        const val TAG = "MorningAlarm"
    }
}
