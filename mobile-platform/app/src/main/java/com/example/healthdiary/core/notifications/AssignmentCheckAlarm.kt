package com.example.healthdiary.core.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.healthdiary.core.diagnostics.AssignmentCheckPlan

/**
 * Будильник фоновой проверки назначений.
 *
 * Второй, независимый от WorkManager механизм. Зачем он нужен, если
 * периодическая задача уже стоит:
 *
 *  - в Doze WorkManager срабатывает «когда система решит», и назначение
 *    врача могло приходить через час и позже;
 *  - на прошивках Huawei/Honor, Xiaomi и им подобных задачи WorkManager
 *    не запускаются вовсе, если приложению запрещён автозапуск, — а
 *    `setExactAndAllowWhileIdle` будит устройство и в этом случае;
 *  - будильник ставится **заново после каждой проверки** и после
 *    перезагрузки ([BootReceiver]), поэтому потеря расписания не
 *    означает конец проверок.
 *
 * Точность зависит от разрешения `SCHEDULE_EXACT_ALARM` (Android 12+).
 * Без него ставим `setAndAllowWhileIdle`, а если прошивка запретила и
 * его — обычный `set`. Исключения не пробрасываются наружу: будильник
 * проверки не стоит того, чтобы ронять фоновую проверку или старт
 * приложения.
 *
 * Штатный путь после каждого пробуждения — [AssignmentCheckReceiver]:
 * он ставит одноразовую проверку и следующий будильник.
 */
class AssignmentCheckAlarm(
    private val context: Context
) {

    private val alarmManager: AlarmManager?
        get() = runCatching {
            context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        }.getOrNull()

    /**
     * Поставить будильник на момент [triggerAt].
     *
     * @return момент, на который будильник действительно поставлен,
     *         либо `null` — система отказала. `null` не ошибка сама по
     *         себе: периодическая задача WorkManager продолжает работать.
     */
    fun armAt(triggerAt: Long): Long? {

        val manager = alarmManager ?: return null

        val pendingIntent = pendingIntent(create = true) ?: return null

        /*
         * Точный «пробуждающий» будильник — то, что нужно: он сработает и
         * в Doze. Разрешение могло быть отозвано между проверкой и
         * постановкой, поэтому исключение ловим и переходим ниже.
         */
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
                    "Точный будильник проверки запрещён — ставлю неточный",
                    error
                )
            } catch (error: RuntimeException) {
                Log.w(TAG, "Точный будильник проверки не поставлен", error)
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
            Log.w(TAG, "setAndAllowWhileIdle проверки недоступен", error)
        }

        /*
         * Совсем крайний случай: прошивка не дала поставить даже
         * неточный «пробуждающий» будильник. Обычный `set` разрешён всем
         * и тоже сработает (с большей задержкой) — проверка с опозданием
         * лучше, чем никакой.
         */
        return try {
            manager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            triggerAt
        } catch (error: RuntimeException) {
            Log.e(TAG, "Будильник проверки не поставлен", error)
            null
        }
    }

    /** Поставить будильник на ближайший интервал от [now]. */
    fun arm(now: Long = System.currentTimeMillis()): Long? =
        armAt(AssignmentCheckPlan.nextAlarmAt(now))

    /**
     * Снять будильник проверки.
     *
     * `FLAG_NO_CREATE`: если будильника нет, `PendingIntent` не
     * создаётся — иначе отмена «создала» бы его и оставила в системе.
     */
    fun cancel() {
        runCatching {
            val pendingIntent = pendingIntent(create = false) ?: return
            alarmManager?.cancel(pendingIntent)
        }.onFailure { error ->
            Log.w(TAG, "Будильник проверки не снят", error)
        }
    }

    /** Поставлен ли будильник (для диагностики и тестов). */
    fun isArmed(): Boolean =
        runCatching { pendingIntent(create = false) != null }.getOrDefault(false)

    private fun pendingIntent(create: Boolean): PendingIntent? = runCatching {

        val intent = Intent(context, AssignmentCheckReceiver::class.java).apply {
            /*
             * Стабильный data-URI: `Intent.filterEquals` учитывает data,
             * поэтому будильник проверки не «склеится» с будильниками
             * напоминаний, у которых свои схемы путей.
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

        private const val TAG = "AssignmentAlarm"

        /**
         * Диапазон request-code будильника проверки: 4001.
         *
         * Не пересекается ни со слотами расписания (1001…1006), ни с
         * опросными напоминаниями (2001…2050), ни с уведомлениями о
         * назначениях (3000+).
         */
        private const val REQUEST_CODE = 4001

        /** data-URI будильника: отличает его от других будильников. */
        private const val URI = "healthdiary://assignment/check"
    }
}
