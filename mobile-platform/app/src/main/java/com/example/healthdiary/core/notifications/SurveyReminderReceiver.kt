package com.example.healthdiary.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.healthdiary.HealthDiaryApp
import com.example.healthdiary.core.settings.ReminderSettings
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Срабатывание напоминания.
 *
 * Два вида будильников приходят в один получатель:
 *  • **слот расписания** (глобальные настройки) — показываем
 *    уведомление, только если напоминания включены, сегодняшний день
 *    входит в выбранные пациентом и **есть что проходить**: хотя бы
 *    один текущий или просроченный опрос;
 *  • **напоминание по опросу** (v251, `EXTRA_SURVEY_TEMPLATE`) —
 *    пациент отдельно согласился напоминать в рекомендованное время
 *    именно по этому опросу. Глобальные времена и дни недели тут ни
 *    при чём: решение по опросу независимо от них.
 *
 * Настройки и кэш опросов читаются асинхронно (`goAsync`): SQLite
 * нельзя читать в основном потоке, а `BroadcastReceiver` обязан
 * закончить работу быстро. Пока проверка идёт, система держит
 * получателя живым; в конце — `pendingResult.finish()`.
 *
 * После этого расписание пересчитывается: будильники одноразовые,
 * повторяемость обеспечиваем сами (повторяющиеся будильники в Doze
 * ведут себя непредсказуемо). Это и есть ответ на «после срабатывания
 * планируется следующее».
 *
 * v228: показанное время отмечается в prefs. Резервная проверка
 * (`ReminderDeliveryWorker`) работает по тому же расписанию и может
 * сработать сразу после будильника — без отметки пациент получил бы
 * два уведомления об одном и том же напоминании.
 *
 * v251: время по опросу отмечается с префиксом `survey:` — одинаковые
 * отметки у глобального слота и у напоминания по опросу (в 09:00
 * бывает и то, и другое) не должны глушить друг друга.
 */
class SurveyReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {

        val app = context.applicationContext as? HealthDiaryApp

        val pendingResult = goAsync()

        if (app == null) {
            Log.w(TAG, "Нет контейнера приложения — напоминание не показано")
            pendingResult.finish()
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {

            try {

                val reminders =
                    app.container.settingsRepository.settings.value.reminders

                val now = System.currentTimeMillis()

                val surveyTemplate =
                    intent.getStringExtra(EXTRA_SURVEY_TEMPLATE)

                if (surveyTemplate != null) {

                    showSurveyIfNeeded(
                        app = app,
                        context = context,
                        reminders = reminders,
                        templateId = surveyTemplate,
                        time = intent.getStringExtra(EXTRA_SURVEY_TIME),
                        now = now
                    )
                } else {

                    /*
                     * Напоминание показываем только когда оно действительно
                     * нужно: включено и день недели из расписания. Иначе
                     * будильник, смещённый системой за полночь, показывал бы
                     * «просроченное» напоминание в невыбранный день.
                     */
                    val shouldNotify = reminders.isActive &&
                            ReminderSchedule.isScheduledDay(
                                now = now,
                                days = reminders.days
                            )

                    if (shouldNotify) {

                        showIfNeeded(
                            app = app,
                            context = context,
                            reminders = reminders,
                            time = intent.getStringExtra(EXTRA_REMINDER_TIME),
                            now = now
                        )

                    } else {
                        Log.i(
                            TAG,
                            "Напоминание не показываем: выключено или день не выбран " +
                                    "(дни ${reminders.days.sorted()})"
                        )
                    }
                }

                /*
                 * Будильники одноразовые: сразу ставим следующий, иначе
                 * напоминания больше не придут. `refresh` учитывает и
                 * сессию, и разрешения — если они пропали, будильники
                 * будут сняты.
                 */
                ReminderSchedulerRefresher.refresh(app.container)

            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                /*
                 * Получатель не должен ронять процесс: необработанное
                 * исключение в корутине без обработчика завершает
                 * приложение. Напоминание — не повод потерять открытый
                 * дневник, а сбой здесь и раньше не показывался
                 * пользователю.
                 */
                Log.e(TAG, "Напоминание: неожиданная ошибка", error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    /**
     * Напоминание по конкретному опросу (v251).
     *
     * Порядок проверок:
     *  1. решение пациента всё ещё «напоминать» (опрос не удалили,
     *     пациент не передумал);
     *  2. время в будильнике совпадает с решением: врач мог поменять
     *     время, а сработавший будильник остаться от прежнего;
     *  3. по этому опросу есть что проходить — иначе уведомление
     *     «пора пройти опрос» приходит про уже пройденное.
     *
     * Решение «не напоминать» и несовпадение времени — не ошибка:
     * будильник просто устарел, следующее пересоздание расписания
     * снимет его.
     */
    private suspend fun showSurveyIfNeeded(
        app: HealthDiaryApp,
        context: Context,
        reminders: ReminderSettings,
        templateId: String,
        time: String?,
        now: Long
    ) {

        val preferences = app.container.preferences

        val accountId = preferences.accountId ?: run {
            Log.i(TAG, "Нет аккаунта — напоминание по опросу не показываем")
            return
        }

        val decision = app.container.surveyReminderRepository.decisions.value[templateId]

        val agreedTime = SurveyReminderDecision.timeOf(decision) ?: run {
            Log.i(TAG, "Решение по опросу $templateId снято — будильник устарел")
            return
        }

        if (time != null && time != agreedTime) {
            Log.i(
                TAG,
                "Время напоминания по опросу $templateId изменилось " +
                        "($time → $agreedTime) — будильник устарел"
            )
            return
        }

        val slotTime = time ?: agreedTime

        val today = DateFormats.todayIso(now)

        /*
         * Отметка с префиксом: в 09:00 может сработать и глобальный
         * слот, и напоминание по опросу — одно не должно отменять
         * другое.
         */
        val shownKey = SURVEY_SHOWN_PREFIX + slotTime

        if (shownKey in preferences.reminderShownTimes(today)) {
            Log.i(TAG, "Напоминание по опросу на $slotTime уже показано сегодня")
            return
        }

        val surveys = loadSurveys(app, accountId)

        if (!ReminderSurveyGate.hasWorkFor(surveys, templateId, now)) {

            Log.i(
                TAG,
                "По опросу $templateId сегодня проходить нечего — " +
                        "напоминание пропущено"
            )

            /*
             * Отмечаем время показанным, чтобы повторная пересборка
             * расписания в ту же минуту не попыталась снова: следующий
             * будильник придёт завтра.
             */
            preferences.markReminderShown(today, shownKey)

            return
        }

        val shown = SurveyReminderNotifier.notify(
            context = context,
            mode = reminders.mode
        )

        if (shown) {
            preferences.markReminderShown(today, shownKey)
        }
    }

    /**
     * Проверяет, есть ли сегодня что проходить, и показывает
     * напоминание, если слот ещё не отмечен.
     */
    private suspend fun showIfNeeded(
        app: HealthDiaryApp,
        context: Context,
        reminders: ReminderSettings,
        time: String?,
        now: Long
    ) {

        val preferences = app.container.preferences

        val accountId = preferences.accountId ?: run {
            Log.i(TAG, "Нет аккаунта — напоминание не показываем")
            return
        }

        /*
         * Сначала смотрим локальный кэш: если в нём уже есть что
         * проходить, показываем сразу, не задерживая точное
         * напоминание сетевым запросом. Свежесть к 10:00 обеспечивает
         * ежедневный воркер в 05:00.
         */
        var surveys = loadSurveys(app, accountId)

        if (!ReminderSurveyGate.hasWork(surveys, now)) {

            /*
             * В кэше пусто — возможно, он устарел. Один запрос с
             * таймаутом 5 секунд. Если сеть недоступна, показываем
             * напоминание (fail-open), чтобы не потерять его совсем.
             */
            val refreshed = withTimeoutOrNull(5_000) {
                runCatching {
                    app.container.surveyRepository.refreshFromServer(accountId)
                }.getOrDefault(false)
            } ?: false

            if (refreshed) {
                surveys = loadSurveys(app, accountId)
            }

            if (refreshed && !ReminderSurveyGate.hasWork(surveys, now)) {

                Log.i(
                    TAG,
                    "Нет текущих или просроченных опросов — напоминание пропущено"
                )

                /*
                 * Отмечаем слот показанным, чтобы watchdog не пытался
                 * показывать его каждые 15 минут. Если опрос назначат
                 * позже, на следующий слот напоминание придёт как обычно.
                 */
                val today = DateFormats.todayIso(now)

                if (time != null) {
                    preferences.markReminderShown(today, time)
                }

                return
            }
        }

        val today = DateFormats.todayIso(now)

        val alreadyShown = time != null &&
                time in preferences.reminderShownTimes(today)

        if (alreadyShown) {

            Log.i(TAG, "Напоминание на $time уже показано сегодня")
            return
        }

        val shown = SurveyReminderNotifier.notify(
            context = context,
            mode = reminders.mode
        )

        if (shown && time != null) {
            preferences.markReminderShown(today, time)
        }
    }

    private suspend fun loadSurveys(
        app: HealthDiaryApp,
        accountId: String
    ): List<CachedSurvey> =
        runCatching {
            app.container.surveyRepository.cachedSurveys(accountId)
        }.getOrElse { error ->
            Log.w(TAG, "Не удалось прочитать кэш опросов", error)
            emptyList()
        }

    companion object {

        /** Время слота расписания (HH:mm), к которому относится будильник. */
        const val EXTRA_REMINDER_TIME =
            "com.example.healthdiary.EXTRA_REMINDER_TIME"

        /**
         * `survey_templates.id` — будильник поставлен по решению
         * пациента о напоминании в рекомендованное время (v251).
         * Есть в extras только у опросных будильников: по нему
         * получатель отличает их от слотов расписания.
         */
        const val EXTRA_SURVEY_TEMPLATE =
            "com.example.healthdiary.EXTRA_SURVEY_TEMPLATE"

        /** Время (HH:mm), на которое поставлен опросный будильник. */
        const val EXTRA_SURVEY_TIME =
            "com.example.healthdiary.EXTRA_SURVEY_TIME"

        /**
         * Префикс отметки «напоминание по опросу показано» в наборе
         * показанных времён: `survey:09:00`.
         */
        const val SURVEY_SHOWN_PREFIX = "survey:"

        private const val TAG = "SurveyReminder"
    }
}
