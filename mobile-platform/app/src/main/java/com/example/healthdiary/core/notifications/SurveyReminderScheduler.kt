package com.example.healthdiary.core.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.healthdiary.core.settings.ReminderMode
import com.example.healthdiary.core.settings.ReminderSettings

/**
 * Планировщик напоминаний.
 *
 * WorkManager в проекте нет, поэтому используем AlarmManager.
 * На каждое выбранное время ставится свой будильник: пользователь
 * может задать, например, 08:30 и 20:00, и оба сработают.
 *
 * Точность будильников зависит от разрешения `SCHEDULE_EXACT_ALARM`
 * (Android 12+). Пока его нет, приложение продолжает работать, но
 * ставит **неточные** будильники: система вправе задержать их на час
 * и больше. Флаг точности возвращается из [schedule] и доступен
 * через [canScheduleExactAlarms], чтобы экран настроек мог
 * предложить пользователю выдать разрешение.
 *
 * v251: кроме глобального расписания у планировщика есть **опросные
 * будильники** — по одному на опрос, для которого пациент согласился
 * получать напоминание в рекомендованное врачом время
 * ([scheduleSurveyReminders]). Они живут в своём диапазоне
 * request-code и не зависят от [ReminderSettings.times]: пациент мог
 * вообще не настраивать глобальные напоминания.
 */
class SurveyReminderScheduler(
    private val context: Context
) {

    /**
     * Итог постановки расписания.
     *
     * @param alarms сколько будильников удалось поставить
     * @param exact все ли они точные (на Android 12+ без разрешения — нет)
     */
    data class ScheduleResult(
        val alarms: Int,
        val exact: Boolean
    )

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    /**
     * Можно ли ставить точные будильники прямо сейчас.
     *
     * На Android 11 и ниже ограничения нет; на Android 12+ ответ даёт
     * система (пользователь может выдать или отозвать разрешение
     * в любой момент, поэтому проверять нужно перед каждой постановкой).
     */
    fun canScheduleExactAlarms(): Boolean = ExactAlarmPermission.isAllowed(context)

    /**
     * Разрешены ли уведомления (Android 13+ требует POST_NOTIFICATIONS).
     *
     * Без разрешения будильники бессмысленны: они сработают, но шторка
     * ничего не покажет. Проверка нужна планировщику расписания
     * ([ReminderSchedulerRefresher]), чтобы не держать «мёртвые»
     * будильники и пересоздать их, когда разрешение появится.
     */
    fun canPostNotifications(): Boolean =
        SurveyReminderNotifier.canPostNotifications(context)

    /** Включён ли системный канал напоминаний для этого режима. */
    fun isReminderChannelEnabled(mode: ReminderMode): Boolean =
        NotificationChannels.isReminderChannelEnabled(context, mode)

    /**
     * Переставляет все будильники под текущие настройки.
     * Сначала снимает прежние — так не остаётся «осиротевших»
     * уведомлений со старого расписания.
     *
     * Снимаются только глобальные слоты: опросные будильники
     * (`healthdiary://reminder/survey/…`) от настройки глобальных времён
     * не зависят и остаются на месте — см. [cancelSurveyReminders].
     */
    fun schedule(settings: ReminderSettings): ScheduleResult {

        cancelAll()

        if (!settings.isActive) return ScheduleResult(alarms = 0, exact = false)

        val exactRequested = canScheduleExactAlarms()

        if (!exactRequested) {
            /*
             * Один раз на расписание, а не на каждый будильник: иначе
             * logcat забивается одинаковыми строками.
             */
            Log.i(
                TAG,
                "Точные будильники запрещены — ставлю неточные, " +
                        "напоминание может опоздать"
            )
        }

        val now = System.currentTimeMillis()

        var scheduled = 0
        var exactCount = 0

        settings.times.forEachIndexed { index, time ->

            val (hour, minute) = ReminderSchedule.parseTime(time) ?: return@forEachIndexed

            val triggerAt = ReminderSchedule.nextTriggerAt(
                now = now,
                hour = hour,
                minute = minute,
                days = settings.days,
                toleranceMs = 5_000L
            ) ?: return@forEachIndexed

            when (
                setAlarm(
                    triggerAt = triggerAt,
                    pendingIntent = buildPendingIntent(
                        slot = index,
                        time = time,
                        create = true
                    ),
                    exact = exactRequested,
                    label = "слот $index ($time)"
                )
            ) {
                SetOutcome.EXACT -> {
                    scheduled++
                    exactCount++
                }

                SetOutcome.INEXACT -> scheduled++

                SetOutcome.FAILED -> Unit
            }
        }

        /*
         * Итог в logcat: «напоминание не пришло» разбирается по нему —
         * видно, сколько будильников поставлено и были ли они точными.
         */
        Log.i(
            TAG,
            "Будильники напоминаний: поставлено $scheduled, " +
                    "точных $exactCount, дни ${settings.days.sorted()}, " +
                    "время ${settings.times}"
        )

        return ScheduleResult(
            alarms = scheduled,
            exact = scheduled > 0 && exactCount == scheduled
        )
    }

    /**
     * Ставит опросные будильники по сохранённым решениям (v251).
     *
     * Решение «напоминать в `HH:mm`» превращается в **ежедневный**
     * будильник на это время: дни недели здесь не спрашиваются — вопрос
     * пациенту был про время, а не про дни, и врач рекомендовал
     * проходить опрос каждый день. Решение `"off"` и мусор
     * пропускаются.
     *
     * Сначала снимаются прежние опросные будильники: карта решений
     * изменилась (пациент ответил, опрос удалили, врач поменял время) —
     * старые слоты иначе остались бы на своих временах.
     *
     * @param decisions `templateId → "HH:mm" | "off"`
     */
    fun scheduleSurveyReminders(
        decisions: Map<String, String>
    ): ScheduleResult {

        cancelSurveyReminders()

        val exactRequested = canScheduleExactAlarms()

        val now = System.currentTimeMillis()

        /*
         * Порядок — по id опроса: индекс слота в data-URI должен быть
         * стабильным при одинаковой карте решений. Иначе два
         * перепланирования подряд могли бы поставить два будильника на
         * один опрос (разные индексы при том же наборе).
         */
        val planned = decisions.entries
            .mapNotNull { entry ->
                val key = entry.key.trim()
                val time = SurveyReminderDecision.normalizeTime(entry.value)
                if (key.isEmpty() || time == null) null else key to time
            }
            .sortedBy { it.first }
            .take(MAX_SURVEY_REMINDERS)

        var scheduled = 0
        var exactCount = 0

        planned.forEachIndexed { index, (templateId, time) ->

            val (hour, minute) = ReminderSchedule.parseTime(time)
                ?: return@forEachIndexed

            val triggerAt = ReminderSchedule.nextTriggerAt(
                now = now,
                hour = hour,
                minute = minute,
                days = ReminderSettings.ALL_DAYS,
                toleranceMs = 5_000L
            ) ?: return@forEachIndexed

            when (
                setAlarm(
                    triggerAt = triggerAt,
                    pendingIntent = buildSurveyPendingIntent(
                        slot = index,
                        templateId = templateId,
                        time = time,
                        create = true
                    ),
                    exact = exactRequested,
                    label = "опрос $templateId в $time"
                )
            ) {
                SetOutcome.EXACT -> {
                    scheduled++
                    exactCount++
                }

                SetOutcome.INEXACT -> scheduled++

                SetOutcome.FAILED -> Unit
            }
        }

        Log.i(
            TAG,
            "Будильники по опросам: решений ${decisions.size}, " +
                    "поставлено $scheduled, точных $exactCount"
        )

        return ScheduleResult(
            alarms = scheduled,
            exact = scheduled > 0 && exactCount == scheduled
        )
    }

    /**
     * Снимает глобальные будильники напоминаний (слоты расписания).
     *
     * Опросные будильники не трогает: иначе настройка одного времени
     * в расписании выключала бы напоминания по опросам, о которых
     * пациент договорился отдельно.
     */
    fun cancelAll() {

        for (slot in 0 until ReminderSettings.MAX_TIMES) {
            /*
             * FLAG_NO_CREATE: не создаём и не мутируем PendingIntent
             * без необходимости. Раньше отмена собирала интент без
             * extras, а FLAG_UPDATE_CURRENT мог очистить время слота
             * у живого будильника — получатель не отмечал показ, и
             * watchdog показывал напоминание повторно.
             */
            val pendingIntent = buildPendingIntent(
                slot = slot,
                time = null,
                create = false
            ) ?: continue

            alarmManager.cancel(pendingIntent)

            /*
             * Совместимость с будильниками, поставленными до v237:
             * у них не было data-URI, поэтому это отдельный
             * PendingIntent. После обновления приложения его тоже
             * нужно снять, иначе старый слот сработает без времени.
             */
            legacyPendingIntent(slot)?.let { alarmManager.cancel(it) }
        }
    }

    /**
     * Снимает опросные будильники (v251).
     *
     * Номер слота — единственное, что известно при отмене: extras
     * (`template`, `time`) в сравнении PendingIntent не участвуют,
     * поэтому достаточно перебрать диапазон и снять всё, что есть.
     */
    fun cancelSurveyReminders() {

        for (slot in 0 until MAX_SURVEY_REMINDERS) {

            val pendingIntent = buildSurveyPendingIntent(
                slot = slot,
                templateId = null,
                time = null,
                create = false
            ) ?: continue

            alarmManager.cancel(pendingIntent)
        }
    }

    /**
     * Снимает всё: и глобальные слоты, и напоминания по опросам.
     *
     * Нужен там, где напоминаний не должно остаться совсем: выход из
     * аккаунта, удаление аккаунта, отозванные разрешения.
     */
    fun cancelAllReminders() {
        cancelAll()
        cancelSurveyReminders()
    }

    private enum class SetOutcome { EXACT, INEXACT, FAILED }

    /**
     * Ставит будильник на готовый PendingIntent.
     *
     * @param label что писать в logcat при ошибке (слот или опрос)
     */
    private fun setAlarm(
        triggerAt: Long,
        pendingIntent: PendingIntent?,
        exact: Boolean,
        label: String
    ): SetOutcome {

        if (pendingIntent == null) return SetOutcome.FAILED

        if (exact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
                return SetOutcome.EXACT
            } catch (error: Exception) {
                /*
                 * Разрешение отозвали между проверкой и постановкой
                 * (или политика устройства его запрещает). Раньше
                 * исключение глушилось молча и напоминание просто
                 * исчезало; теперь пишем в logcat и сразу пробуем
                 * неточный будильник — лучше с опозданием, чем никак.
                 */
                Log.w(
                    TAG,
                    "Точный будильник ($label) запрещён системой — " +
                            "перехожу на неточный",
                    error
                )
            }
        }

        /*
         * Неточный будильник, который всё же будит устройство в Doze:
         * время срабатывания может сместиться, но напоминание придёт.
         */
        try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
            return SetOutcome.INEXACT
        } catch (error: Exception) {
            Log.w(
                TAG,
                "setAndAllowWhileIdle ($label) недоступен — " +
                        "ставлю обычный будильник",
                error
            )
        }

        /*
         * Совсем крайний случай: прошивка не дала поставить даже
         * неточный «пробуждающий» будильник. Обычный `set` разрешён всем
         * и тоже сработает (с ещё большей задержкой): неточное
         * напоминание лучше, чем никакого.
         */
        return try {
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
            SetOutcome.INEXACT
        } catch (error: Exception) {
            /*
             * Совсем без напоминания: приложение продолжает работать,
             * а трейс в logcat объясняет, почему будильника нет.
             */
            Log.e(TAG, "Будильник ($label) не поставлен", error)
            SetOutcome.FAILED
        }
    }

    /**
     * PendingIntent старого формата (до data-URI) — только для
     * снятия «осиротевших» будильников после обновления приложения.
     */
    private fun legacyPendingIntent(slot: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_BASE + slot,
            Intent(context, SurveyReminderReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildPendingIntent(
        slot: Int,
        time: String?,
        create: Boolean
    ): PendingIntent? {

        val intent = Intent(context, SurveyReminderReceiver::class.java)

        /*
         * Уникальный data-URI на слот. RequestCode тоже разный, но
         * data делает каждый PendingIntent явно различимым и не даёт
         * разным слотам «склеиться» при обновлении extras.
         */
        intent.data = Uri.parse("healthdiary://reminder/slot/$slot")

        /*
         * Время напоминания попадает в extras: получатель должен
         * отметить именно этот слот как показанный, иначе резервная
         * проверка (`ReminderDeliveryWorker`) покажет его ещё раз.
         */
        if (time != null) {
            intent.putExtra(SurveyReminderReceiver.EXTRA_REMINDER_TIME, time)
        }

        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }

        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_BASE + slot,
            intent,
            flags
        )
    }

    /**
     * PendingIntent напоминания по опросу (v251).
     *
     * Схема и authority повторяют слоты расписания, а первый сегмент
     * пути `survey` отличает опросный будильник от глобального —
     * получатель решает по нему, какой сценарий выполнять.
     *
     * В data-URI стоит **только номер слота**, а не `template` и
     * `time`: PendingIntent ищется по `Intent.filterEquals`, который
     * учитывает data целиком. Положи время в data — и после смены
     * времени врачом отмена по старому URI не найдёт живой будильник:
     * он сработает «в никуда» и останется висеть. Поэтому опрос и его
     * время передаются в extras, а слот остаётся стабильным ключом.
     * В extras они и нужны получателю, который по ним проверяет
     * актуальность решения и отмечает показ.
     */
    private fun buildSurveyPendingIntent(
        slot: Int,
        templateId: String?,
        time: String?,
        create: Boolean
    ): PendingIntent? {

        val intent = Intent(context, SurveyReminderReceiver::class.java)

        intent.data = Uri.parse("$SURVEY_URI_PREFIX$slot")

        if (templateId != null) {
            intent.putExtra(SurveyReminderReceiver.EXTRA_SURVEY_TEMPLATE, templateId)
        }

        if (time != null) {
            intent.putExtra(SurveyReminderReceiver.EXTRA_SURVEY_TIME, time)
        }

        val flags = if (create) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        }

        return PendingIntent.getBroadcast(
            context,
            SURVEY_REQUEST_CODE_BASE + slot,
            intent,
            flags
        )
    }

    private companion object {
        const val REQUEST_CODE_BASE = 1001
        const val TAG = "ReminderScheduler"

        /**
         * Диапазон request-code опросных будильников: 2001…2050.
         * Не пересекается ни со слотами расписания (1001…1006), ни
         * с уведомлениями о назначениях (`NewAssignmentNotifier`,
         * 3000+).
         */
        const val SURVEY_REQUEST_CODE_BASE = 2001

        /** Верхняя граница числа опросных будильников. */
        const val MAX_SURVEY_REMINDERS = 50

        /** Префикс data-URI опросного будильника. */
        const val SURVEY_URI_PREFIX = "healthdiary://reminder/survey/"
    }
}
