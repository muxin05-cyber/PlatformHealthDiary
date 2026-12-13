package com.example.healthdiary.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.core.sync.MySurveysWorker

/**
 * Восстановление расписания после системных событий: перезагрузка,
 * обновление приложения, смена времени/часового пояса, выдача
 * разрешения на точные будильники и разблокировка телефона.
 *
 * Будильники AlarmManager не переживают выключение телефона, а при
 * `MY_PACKAGE_REPLACED` система снимает их вместе со старой версией
 * APK — без этого получателя проверки продолжились бы только со
 * следующего открытия приложения. Задачи WorkManager сохраняются на
 * диск и обычно переживают и перезагрузку, и обновление, но запись
 * может потеряться (сбой обновления, очистка данных WorkManager,
 * ограничения прошивки).
 *
 * **Решение — не здесь.** Что именно делать при каждом событии, описано
 * данными в [BackgroundChain] и проверяется юнит-тестом
 * (`BackgroundChainTest`): получатель только применяет план. Так
 * «цепочку после boot» видно целиком, а не по ветвям `if` в
 * `onReceive`.
 *
 * <h2>Цепочка после загрузки — ровно один раз</h2>
 *
 * При `BOOT_COMPLETED`:
 *  1. расписание напоминаний собирается заново
 *     ([ReminderSchedulerRefresher]);
 *  2. доставляются недостающие звенья ежедневной цепочки напоминаний о
 *     необработанных назначениях (источник правды — очередь диалога
 *     «Вам назначен опрос»; постановка идемпотентна через
 *     `enqueueUniqueWork(KEEP)`);
 *  3. ставятся оба будильника проверки: 15-минутный и утренний
 *     (08:00). Оба — `PendingIntent` с постоянными request-code и
 *     data-URI, поэтому повторная постановка заменяет прежний
 *     будильник, а не добавляет второй: прошивка, присылающая
 *     `BOOT_COMPLETED` дважды, второй будильник не создаст;
 *  4. ставится **одна** немедленная проверка (`MySurveysWorker`):
 *     пока телефон был выключен, назначение могло появиться.
 *
 * При `USER_PRESENT` (разблокировка) расписание напоминаний **не**
 * пересобирается — это случается десятки раз в день. Восстанавливаются
 * только **потерянные и просроченные** будильники проверки
 * ([com.example.healthdiary.di.AppContainer.repairAssignmentAlarms]:
 * исправный будильник переставлять нельзя — отсчёт «через 15 минут»
 * каждый раз начинался бы с нуля) и, не чаще раза в 5 минут, одна
 * проверка назначений ([DailyMorningPlan.unlockCheckAllowed]).
 * Разблокировка — хороший момент: телефон уже проснулся и сеть есть.
 *
 * `ACTION_USER_PRESENT` приходит только когда на телефоне есть
 * блокировка экрана; без неё эквивалент — обычный запуск приложения,
 * где проверка и так ставится при старте.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {

        val app = context.applicationContext as? HealthDiaryApp ?: return

        val container = app.container

        val now = System.currentTimeMillis()

        val event = BackgroundChain.eventOf(intent.action)

        val plan = BackgroundChain.plan(
            event = event,
            now = now,
            lastAutomaticCheckAt = container.assignmentCheckLog.immediateCheckAt()
        )

        if (!plan.needsWork) return

        if (plan.refreshReminders) {
            ReminderSchedulerRefresher.refresh(container)
        }

        if (plan.restoreAssignmentReminders) {
            restoreAssignmentReminders(app)
        }

        /*
         * Будильники. `scheduleAssignmentAlarm` ставит оба — и
         * 15-минутный, и утренний: вызывающих много, и все они должны
         * получить оба расписания.
         *
         * Для разблокировки (`repairAlarms`) — только восстановление
         * потерянных: переставлять исправный будильник на «сейчас + 15
         * минут» при каждой разблокировке нельзя, проверка не наступила
         * бы никогда.
         */
        if (plan.armAlarms) {
            container.scheduleAssignmentAlarm(now)
        }

        if (plan.repairAlarms) {
            container.repairAssignmentAlarms(now)
        }

        if (plan.immediateCheck) {
            /*
             * Отметка о запуске — до постановки задачи: иначе десять
             * разблокировок подряд до первого результата поставили бы
             * десять проверок.
             */
            container.assignmentCheckLog.markImmediateCheck(now)

            MySurveysWorker.enqueueNow(
                context = app,
                source = plan.checkSource ?: AssignmentCheckSource.WORKER
            )
        }

        Log.i(
            TAG,
            "Событие ${intent.action}: проверка " +
                    if (plan.immediateCheck) "поставлена" else "не нужна"
        )
    }

    /**
     * Доставляет недостающие звенья цепочки напоминаний о назначениях,
     * о которых пациент ещё не знает.
     *
     * `KEEP` не трогает уже стоящие задачи: если цепочка жива, ничего
     * не меняется (отсчёт не сбрасывается), если потеряна — звено
     * восстановится.
     */
    private fun restoreAssignmentReminders(app: HealthDiaryApp) {

        val container = app.container

        val accountId = container.preferences.accountId ?: return

        val pending = container.preferences.pendingAssignmentDialogKeys(accountId)

        if (pending.isEmpty()) return

        container.assignmentReminderScheduler.armPending(pending)
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
