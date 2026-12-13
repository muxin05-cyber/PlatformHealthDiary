package com.example.healthdiary.core.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

/**
 * Ежедневный будильник «утреннее окно» (08:00 по часам устройства).
 *
 * Третий, независимый от WorkManager и 15-минутного будильника механизм
 * проверки назначений. Подробности — зачем он нужен — в
 * [DailyMorningPlan].
 *
 * Ставится **один раз в сутки**, на конкретный момент; следующий
 * ставится из получателя ([MorningCheckReceiver]) сразу после
 * срабатывания, не дожидаясь результата проверки. Постановка
 * идемпотентна: `PendingIntent` с тем же request-code и data-URI
 * заменяет прежний будильник, поэтому повторные вызовы (старт
 * приложения, старт после загрузки, каждая проверка) не создают второй
 * будильник и не сдвигают окно.
 *
 * Точность. Точный `setExactAndAllowWhileIdle` (Android 12+ требует
 * `SCHEDULE_EXACT_ALARM` — [ExactAlarmPermission]) сработает и в Doze.
 * Без разрешения — `setAndAllowWhileIdle`, который система вправе
 * задержать: для утреннего окна это допустимо, следующий день всё равно
 * наступит, а три остальных механизма продолжают работать.
 */
class DailyCheckAlarm(
    private val context: Context
) {

    private val alarmManager: AlarmManager?
        get() = runCatching {
            context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        }.getOrNull()

    /**
     * Поставить ежедневный будильник на момент [triggerAt].
     *
     * @return момент, на который будильник действительно поставлен,
     *         либо `null` — система отказала (тогда работают WorkManager
     *         и 15-минутный будильник)
     */
    fun armAt(triggerAt: Long): Long? {

        val manager = alarmManager ?: return null

        val pendingIntent = pendingIntent(create = true) ?: return null

        if (ExactAlarmPermission.isAllowed(context)) {
            try {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
                return triggerAt
            } catch (error: SecurityException) {
                Log.w(
                    TAG,
                    "Точный утренний будильник запрещён — ставлю неточный",
                    error
                )
            } catch (error: RuntimeException) {
                Log.w(TAG, "Точный утренний будильник не поставлен", error)
            }
        }

        try {
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
            return triggerAt
        } catch (error: RuntimeException) {
            Log.w(TAG, "setAndAllowWhileIdle утреннего будильника недоступен", error)
        }

        /*
         * Крайний случай: прошивка не дала поставить даже неточный
         * «пробуждающий» будильник. Обычный `set` разрешён всем — с
         * опозданием, но проверка будет.
         */
        return try {
            manager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            triggerAt
        } catch (error: RuntimeException) {
            Log.e(TAG, "Утренний будильник не поставлен", error)
            null
        }
    }

    /** Поставить будильник на ближайшее утреннее окно от [now]. */
    fun arm(now: Long = System.currentTimeMillis()): Long? =
        armAt(DailyMorningPlan.nextMorningAt(now))

    /** Снять будильник (`FLAG_NO_CREATE` — без побочной постановки). */
    fun cancel() {
        runCatching {
            val pendingIntent = pendingIntent(create = false) ?: return
            alarmManager?.cancel(pendingIntent)
        }.onFailure { error ->
            Log.w(TAG, "Утренний будильник не снят", error)
        }
    }

    /** Поставлен ли будильник (для диагностики и тестов). */
    fun isArmed(): Boolean =
        runCatching { pendingIntent(create = false) != null }.getOrDefault(false)

    private fun pendingIntent(create: Boolean): PendingIntent? = runCatching {

        val intent = Intent(context, MorningCheckReceiver::class.java).apply {
            /*
             * Стабильный data-URI: `Intent.filterEquals` учитывает data,
             * поэтому утренний будильник не «склеится» ни с 15-минутным
             * ([AssignmentCheckAlarm]), ни с напоминаниями.
             */
            data = Uri.parse(URI)
        }

        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }

        PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }.getOrNull()

    private companion object {

        private const val TAG = "MorningAlarm"

        /**
         * Request-code 4002: не пересекается ни со слотами напоминаний
         * (1001…1006), ни с опросными напоминаниями (2001…2050), ни с
         * уведомлениями о назначениях (3000+), ни с будильником
         * проверки (4001).
         */
        private const val REQUEST_CODE = 4002

        /** data-URI утреннего будильника. */
        private const val URI = "healthdiary://assignment/morning"
    }
}
