package com.example.healthdiary.core.diagnostics

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.healthdiary.core.notifications.ExactAlarmPermission
import com.example.healthdiary.core.notifications.NotificationChannels
import com.example.healthdiary.core.notifications.SurveyReminderNotifier
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.sync.MySurveysWorker

/**
 * Показания для экрана «Уведомления и фон».
 *
 * Собирает три независимых слоя, из которых складывается «почему
 * уведомление не пришло»:
 *
 *  1. **разрешения и каналы** — может ли система показать уведомление;
 *  2. **фон** — не заморожено ли приложение оптимизацией батареи;
 *  3. **расписание** — когда проверка была и когда будет следующая
 *     (WorkManager + будильник AlarmManager).
 *
 * Тексты строк — в [NotificationDiagnosticsFormat] (чистые функции, есть
 * юнит-тесты). Здесь только чтение состояния Android: его не проверить
 * на JVM, поэтому логики должно быть как можно меньше.
 *
 * Персональных данных нет: только признаки, время, счётчики и ключ
 * назначения без названия опроса.
 */
class NotificationDiagnostics(
    private val context: Context,
    private val preferences: PreferencesStore,
    private val checkLog: AssignmentCheckLog
) {

    /** Состояние периодической проверки в WorkManager. */
    data class WorkCheckState(
        /** `WorkInfo.State.name`: `ENQUEUED`, `RUNNING`, … */
        val state: String,
        /** Когда задача запустится; 0 — не запланировано. */
        val nextScheduleAt: Long
    )

    /**
     * Снимок показаний на момент [now].
     */
    data class Snapshot(
        val sdkInt: Int,
        val notificationsGranted: Boolean,
        val channelEnabled: Boolean,
        val channelImportance: Int,
        val ignoringBatteryOptimizations: Boolean,
        val huawei: Boolean,
        val lastCheck: AssignmentCheckRecord?,
        val lastNotification: AssignmentNotificationRecord?,
        /** Назначения, о которых приложение знает, но не показало. */
        val pendingAssignments: Int,
        /** Когда поставлен будильник проверки (0 — не поставлен). */
        val alarmAt: Long,
        /** Когда поставлен ежедневный утренний будильник (0 — не поставлен). */
        val morningAt: Long,
        val now: Long
    )

    /** Снимок разрешений, фона и журнала проверок. */
    fun snapshot(now: Long = System.currentTimeMillis()): Snapshot = Snapshot(
        sdkInt = Build.VERSION.SDK_INT,
        notificationsGranted = SurveyReminderNotifier.canPostNotifications(context),
        channelEnabled = NotificationChannels.isAssignmentChannelEnabled(context),
        channelImportance = assignmentChannelImportance(),
        ignoringBatteryOptimizations = isIgnoringBatteryOptimizations(),
        huawei = NotificationDiagnosticsFormat.isHuawei(
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND
        ),
        lastCheck = checkLog.lastCheck(),
        lastNotification = checkLog.lastNotification(),
        pendingAssignments = checkLog.pendingAssignments(preferences.accountId),
        alarmAt = checkLog.scheduledAlarmAt(),
        morningAt = checkLog.scheduledMorningAt(),
        now = now
    )

    /**
     * Нужно ли спрашивать разрешение на уведомления прямо из настроек.
     *
     * Только Android 13+ и только пока разрешения нет: до 13 системного
     * диалога не существует, а после выдачи спрашивать нечего.
     */
    fun canRequestNotificationPermission(snapshot: Snapshot): Boolean =
        snapshot.sdkInt >= NotificationDiagnosticsFormat.MIN_API_PERMISSION &&
                !snapshot.notificationsGranted

    /**
     * Состояние периодической проверки WorkManager.
     *
     * `WorkManager.getInstance` и запрос к его базе — асинхронные, а
     * экран не должен ждать их в композиции. Ошибка (например,
     * WorkManager ещё не инициализирован) не роняет экран: колбэк
     * получает `null`, и строка показывает «нет задачи».
     */
    fun readWorkState(onResult: (WorkCheckState?) -> Unit) {

        val workManager = runCatching { WorkManager.getInstance(context) }
            .getOrNull() ?: return onResult(null)

        val future = runCatching {
            workManager.getWorkInfosForUniqueWork(
                MySurveysWorker.UNIQUE_PERIODIC_NAME
            )
        }.getOrNull() ?: return onResult(null)

        runCatching {
            future.addListener(
                {
                    onResult(
                        runCatching { future.get() }
                            .getOrNull()
                            ?.firstOrNull()
                            ?.toWorkCheckState()
                    )
                },
                ContextCompat.getMainExecutor(context)
            )
        }.onFailure {
            onResult(null)
        }
    }

    /** Системный экран «Уведомления» этой карточки приложения. */
    fun notificationSettingsIntent(): Intent =

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        } else {
            /*
             * До Android 8 отдельного экрана уведомлений нет — ведём
             * в карточку приложения: там же общий переключатель.
             */
            ExactAlarmPermission.appSettingsIntent(context)
        }

    /**
     * Куда вести за разрешением работать в фоне.
     *
     * В тестовой сборке — системный диалог «Не ограничивать работу в
     * фоне» (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS). В обычной
     * сборке диалога нет: политика Google Play требует
     * `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` только для узкого круга
     * приложений, поэтому открываем карточку приложения — там есть и
     * ограничения батареи, и автозапуск.
     *
     * Вызывающий обязан поймать отказ (`ActivityNotFoundException`,
     * `SecurityException`): производитель мог не показать и этот экран.
     */
    fun batteryOptimizationIntent(testBuild: Boolean): Intent =

        if (testBuild) {
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            ExactAlarmPermission.appSettingsIntent(context)
        }

    /** Важность канала назначений; `IMPORTANCE_HIGH`, если канала ещё нет. */
    private fun assignmentChannelImportance(): Int {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            /*
             * До Android 8 каналов нет — важность задаётся приоритетом
             * самого уведомления, и он у назначений высокий.
             */
            return NotificationDiagnosticsFormat.IMPORTANCE_HIGH
        }

        val channel = runCatching {
            NotificationManagerCompat
                .from(context)
                .getNotificationChannelCompat(
                    NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT
                )
        }.getOrNull() ?: return NotificationDiagnosticsFormat.IMPORTANCE_HIGH

        return channel.importance
    }

    /**
     * Разрешено ли приложению работать в фоне без ограничений.
     *
     * Ошибку чтения трактуем как «ограничения есть»: экран покажет
     * подсказку, а пользователь ничего не потеряет, если ограничений на
     * самом деле нет.
     */
    private fun isIgnoringBatteryOptimizations(): Boolean {

        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false

        return runCatching {
            power.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    private fun WorkInfo.toWorkCheckState(): WorkCheckState =
        WorkCheckState(
            state = state.name,
            nextScheduleAt = runCatching { nextScheduleTimeMillis }
                .getOrDefault(0L)
        )
}
