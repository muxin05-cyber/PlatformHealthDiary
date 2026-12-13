package com.example.healthdiary.core.notifications

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.healthdiary.MainActivity
import com.example.healthdiary.R
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

/**
 * Уведомление «Вам назначен опрос «Название»».
 *
 * Показывается фоновой проверкой (`MySurveysWorker`), когда приложение
 * закрыто: иначе пациент узнал бы о новом назначении, только зайдя в
 * «Мои опросы». Нажатие открывает приложение сразу на этой вкладке
 * (extra [EXTRA_OPEN_MY_SURVEYS]).
 *
 * <h2>Одно уведомление — одно назначение</h2>
 *
 * id считается из ключа «шаблон + assignedAt»
 * ([AssignmentReminderPlan.notificationId]), поэтому:
 *  - повторная проверка того же назначения не плодит записи в шторке;
 *  - ежедневное напоминание ([AssignmentReminderWorker]) **заменяет**
 *    исходное уведомление, а не добавляет рядом второе;
 *  - новое назначение того же опроса (после удаления) получает другой
 *    `assignedAt` — другой ключ — и приходит заново.
 *
 * <h2>Почему показ может не состояться</h2>
 *
 * Уведомление не покажется, если пациент не выдал разрешение
 * `POST_NOTIFICATIONS` (Android 13+) или выключил канал назначений в
 * системных настройках. Оба случая — единственные, когда «уведомление
 * не приходит»; раньше они проглатывались молча (`return emptyList()`
 * без записи в logcat), и причину приходилось угадывать. Теперь каждый
 * отказ пишется в logcat с тегом [TAG], а вызывающий
 * (`MySurveysWorker`) не помечает назначение «виденным»: назначение
 * не теряется и будет показано снова, как только разрешение появится.
 *
 * Текст виден на экране блокировки? Нет: название опроса — медицинские
 * данные («Опросник тревожности»), поэтому visibility PRIVATE. В
 * отличие от напоминания «пора пройти опрос», где текста о пациенте
 * нет вовсе (см. [SurveyReminderNotifier]).
 *
 * <h2>Часы (Wear OS)</h2>
 *
 * Уведомление должно дойти и до часов: это обязательное требование к
 * приложению, которым пользуются на ходу. Мост «телефон → часы» ставит
 * система, но приложение обязано не мешать ему:
 *  - **нет `setLocalOnly(true)`** — такое уведомление остаётся на
 *    телефоне навсегда;
 *  - канал назначений — `IMPORTANCE_HIGH` с вибрацией: выключенный или
 *    тихий канал часы не покажут;
 *  - категория [NotificationStyle.CATEGORY_REMINDER] (напоминание о
 *    событии) и `PRIORITY_HIGH` — карточка на часах и плашка;
 *  - непустые заголовок и текст: строку без текста мост не отрисует.
 *
 * Всё это описано данными в [NotificationStyle.assignment] и проверяется
 * юнит-тестом (`NotificationStyleTest`). Что зависит от настроек
 * телефона и часов — в README, раздел «Уведомления на часах».
 */
object NewAssignmentNotifier {

    /** Extra: открыть приложение на вкладке «Опросы». */
    const val EXTRA_OPEN_MY_SURVEYS =
        "com.example.healthdiary.EXTRA_OPEN_MY_SURVEYS"

    private const val TAG = "AssignmentNotifier"

    /*
     * Диапазон request-code PendingIntent'ов назначений: не
     * пересекается с request-code напоминаний (1001…2050).
     */
    private const val REQUEST_CODE_BASE = 3000

    /** Request-code кнопки «Пройти» — свой диапазон, чтобы не перетёрся. */
    private const val REQUEST_CODE_OPEN_ACTION = 5000

    /** Request-code кнопки «Позже». */
    private const val REQUEST_CODE_LATER_ACTION = 6000

    /** Request-code сводки группы. */
    private const val REQUEST_CODE_SUMMARY = 7000

    /**
     * Id сводки группы «Опросы»: вне диапазона отдельных назначений
     * (3000…3999), чтобы сводка не перетирала строку назначения.
     */
    private const val SUMMARY_ID = 2999

    /** Сколько названий показывать в сводке (дальше — «Ещё N»). */
    private const val SUMMARY_LINES = 5

    /** Подписи кнопок в уведомлении. */
    private const val OPEN_ACTION_LABEL = "Пройти"

    private const val LATER_ACTION_LABEL = "Позже"

    /** Текст сводки. */
    private const val SUMMARY_TEXT = "Нажмите, чтобы открыть «Опросы»"

    /**
     * Показывает по уведомлению на каждое назначение.
     *
     * @param reminderDay 0 — первое уведомление об обнаруженном
     *        назначении; 1…[AssignmentReminderPlan.MAX_DAYS] —
     *        ежедневное напоминание о необработанном назначении
     * @return назначения, для которых уведомление действительно ушло
     *         системе. Пустой список — нет разрешения, канал выключен
     *         или система отказала. Вызывающий не должен помечать
     *         такие назначения «виденными», иначе уведомление
     *         потеряется навсегда.
     */
    fun notify(
        context: Context,
        assignments: List<MySurveyItem>,
        reminderDay: Int = 0
    ): List<MySurveyItem> {

        if (assignments.isEmpty()) return emptyList()

        /*
         * Пользовательская настройка категории (v262): пациент мог
         * выключить «Опросы» в настройках приложения или включить
         * «только важные» (назначения остаются важными, поэтому
         * проходят). Отказ не считается показом: назначение не
         * помечается «виденным».
         */
        if (!NotificationGate.allows(context, NotificationCategory.Surveys)) {
            Log.i(
                TAG,
                "Категория «${NotificationCategory.Surveys.title}» выключена — " +
                        "уведомление о назначении не показано"
            )
            return emptyList()
        }

        if (!SurveyReminderNotifier.canPostNotifications(context)) {
            Log.w(
                TAG,
                "Нет разрешения POST_NOTIFICATIONS — уведомление о назначении " +
                        "не показано (${assignments.size} шт.)"
            )
            return emptyList()
        }

        NotificationChannels.ensure(context)

        if (!NotificationChannels.isAssignmentChannelEnabled(context)) {
            Log.w(
                TAG,
                "Канал ${NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT} выключен " +
                        "в настройках телефона — уведомление не показано"
            )
            return emptyList()
        }

        val manager = NotificationManagerCompat.from(context)

        val shown = assignments.filter { item ->
            runCatching {
                manager.notify(
                    AssignmentReminderPlan.notificationId(AssignmentWatch.key(item)),
                    build(context, item, reminderDay)
                )
            }.onFailure { error ->
                Log.e(
                    TAG,
                    "Уведомление о назначении ${AssignmentWatch.key(item)} не показано",
                    error
                )
            }.isSuccess
        }

        if (shown.isEmpty()) return emptyList()

        /*
         * Группировка (v262). Каждое назначение — отдельная строка в
         * группе «Опросы», а сводка делает из них одну стопку в шторке:
         * при пяти назначениях пациент видит «Новые опросы: 5», а не
         * пять независимых карточек. Так же устроены уведомления одного
         * чата в VK/MAX.
         *
         * Сводка нужна только когда строк больше одной: при одном
         * назначении отдельная стопка — лишнее нажатие.
         */
        runCatching {
            if (shown.size > 1 || reminderDay > 0) {
                manager.notify(SUMMARY_ID, buildSummary(context, shown))
            } else {
                manager.cancel(SUMMARY_ID)
            }
        }

        /*
         * Счётчик непросмотренных для индикатора на вкладке «Мои
         * опросы». Растёт ровно на число показанных уведомлений;
         * сбрасывается, когда вкладка открыта.
         */
        val unread = NotificationGate.unreadAssignments(context) + shown.size

        context.getSharedPreferences(
            PreferencesStore.PREFERENCES_NAME,
            Context.MODE_PRIVATE
        ).edit()
            .putInt(PreferencesStore.KEY_UNREAD_ASSIGNMENTS, unread)
            .apply()

        return shown
    }

    /**
     * Снимает уведомление назначения — например, когда опрос открыт и
     * ежедневные напоминания больше не нужны.
     *
     * Вместе с ним снимается сводка группы: пустая стопка «Новые
     * опросы: 0» в шторке выглядит как ошибка.
     */
    fun cancel(
        context: Context,
        item: MySurveyItem
    ) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)

            manager.cancel(
                AssignmentReminderPlan.notificationId(AssignmentWatch.key(item))
            )
        }
    }

    /** Снимает сводку группы «Опросы». */
    fun cancelSummary(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(SUMMARY_ID)
        }
    }

    private fun build(
        context: Context,
        item: MySurveyItem,
        reminderDay: Int,
        whenAt: Long = System.currentTimeMillis()
    ): Notification {

        val content = content(item, reminderDay)

        val notificationId =
            AssignmentReminderPlan.notificationId(AssignmentWatch.key(item))

        val intent = mySurveysIntent(context)

        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_BASE + notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        /*
         * Кнопка «Пройти» (v262). Открывает приложение сразу на «Моих
         * опросах» — том же экране, что и нажатие на само уведомление,
         * но действие подписано словом: в шторке не нужно угадывать,
         * что произойдёт.
         */
        val openAction = PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_ACTION + notificationId,
            mySurveysIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        /*
         * Кнопка «Позже» (v262): убрать уведомление, не открывая
         * приложение. Обрабатывается `NotificationActionReceiver`.
         * Ежедневная цепочка при этом не снимается: опрос не пройден,
         * и завтра напоминание вернётся.
         */
        val laterAction = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_LATER_ACTION + notificationId,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationStyle.ACTION_LATER
                putExtra(NotificationStyle.EXTRA_NOTIFICATION_ID, notificationId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val style = NotificationStyle.assignment()

        return NotificationCompat
            .Builder(context, style.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(content.text)
            )
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            /*
             * Группа «Опросы»: одна стопка в шторке. Внутри — отдельные
             * строки назначений, сверху — сводка
             * ([buildSummary]).
             */
            .setGroup(NotificationStyle.GROUP_SURVEYS)
            .addAction(
                R.drawable.ic_notification,
                OPEN_ACTION_LABEL,
                openAction
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                LATER_ACTION_LABEL,
                laterAction
            )
            /*
             * `setWhen` + `setShowWhen`: в шторке видно, когда назначение
             * обнаружено, а не «только что» при каждом обновлении того
             * же уведомления. Часы показывают это время на карточке.
             */
            .setWhen(whenAt)
            .setShowWhen(style.showWhen)
            /*
             * `setOnlyAlertOnce(false)`: ежедневная цепочка
             * переотправляет уведомление с тем же id — оно должно
             * звучать и появляться на часах каждый раз, а не «только
             * в первый раз».
             */
            .setOnlyAlertOnce(style.alertOnce)
            /*
             * `setLocalOnly(false)` — явно, хотя это и значение по
             * умолчанию: `true` означал бы «оставить только на
             * телефоне», то есть уведомление никогда не дойдёт до часов.
             */
            .setLocalOnly(style.localOnly)
            /*
             * CATEGORY_REMINDER + PRIORITY_HIGH: напоминание о событии
             * (не переписка), у самого уведомления приоритет поднят —
             * на Android 7 и ниже, где каналов нет, плашку даёт именно
             * он. На часах такое уведомление показывается карточкой
             * напоминания.
             */
            .setCategory(style.category)
            .setVisibility(style.visibility)
            .setPriority(style.priority)
            .build()
    }

    /** Intent «открыть Мои опросы» — общий для карточки и кнопки. */
    private fun mySurveysIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_MY_SURVEYS, true)
        }

    /**
     * Сводка группы «Опросы»: «Новые опросы: N» и перечень названий.
     *
     * Нужна, чтобы пять назначений не превращали шторку в пять
     * отдельных карточек: сводка сворачивает их в одну стопку, а внутри
     * видно, какие именно опросы пришли (до пяти строк, как в
     * системных InboxStyle-уведомлениях). Нажатие открывает «Мои
     * опросы» — то же, что и у отдельной строки.
     */
    private fun buildSummary(
        context: Context,
        items: List<MySurveyItem>,
        whenAt: Long = System.currentTimeMillis()
    ): Notification {

        val style = NotificationStyle.assignment()

        val inbox = NotificationCompat.InboxStyle()

        items.take(SUMMARY_LINES).forEach { item ->
            inbox.addLine(content(item).title)
        }

        if (items.size > SUMMARY_LINES) {
            inbox.setSummaryText("Ещё ${items.size - SUMMARY_LINES}")
        }

        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE_SUMMARY,
            mySurveysIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat
            .Builder(context, style.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(summaryTitle(items.size))
            .setContentText(SUMMARY_TEXT)
            .setStyle(inbox)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .setGroup(NotificationStyle.GROUP_SURVEYS)
            .setGroupSummary(true)
            /*
             * `setNumber`: то самое «счётчик» из настроек VK/MAX —
             * значение видно как число рядом с названием приложения и
             * на иконке (если лаунчер показывает значки).
             */
            .setNumber(items.size)
            .setShowWhen(style.showWhen)
            .setWhen(whenAt)
            .setLocalOnly(style.localOnly)
            .setCategory(style.category)
            .setVisibility(style.visibility)
            .setPriority(style.priority)
            .build()
    }

    /**
     * Заголовок сводки — чистая функция (проверяется тестом): без
     * числа и с числом, чтобы фраза не ломалась на «1 опросов».
     */
    fun summaryTitle(count: Int): String = when {
        count <= 0 -> "Новые опросы"
        count == 1 -> "Новый опрос"
        count in 2..4 -> "Новых опроса: $count"
        else -> "Новых опросов: $count"
    }

    /**
     * Заголовок и текст уведомления — чистая функция.
     *
     * Вынесена из [build] ради теста: содержимое не должно быть пустым
     * (уведомление без заголовка часы показывают безымянной строкой, а
     * некоторые прошивки не показывают вовсе), а у опроса без названия
     * заголовок раньше получался «Вам назначен опрос «»».
     */
    fun content(
        item: MySurveyItem,
        reminderDay: Int = 0
    ): Content {

        val title = SurveyFormatting
            .titleLabel(item.title)
            .ifEmpty { FALLBACK_TITLE }

        val contentTitle = AssignmentReminderPlan.reminderTitle(title)

        val details = buildList {
            SurveyFormatting.assignmentSourceLabel(item)
                .takeIf { it.isNotEmpty() }
                ?.let { add(it) }

            if (item.questions > 0) {
                add(SurveyFormatting.questionsLabel(item.questions))
            }

            SurveyFormatting.assignedDateLabel(item)
                .takeIf { it.isNotEmpty() }
                ?.let { add(it) }
        }.joinToString(" · ")

        val text = listOfNotNull(
            if (reminderDay > 0) "Напоминаем: опрос ещё не пройден" else null,
            details.takeIf { it.isNotEmpty() }
        )
            .joinToString(" · ")
            .ifEmpty { FALLBACK_TEXT }

        return Content(title = contentTitle, text = text)
    }

    /** Заголовок и текст уведомления. */
    data class Content(
        val title: String,
        val text: String
    )

    /** Заголовок, если у опроса нет названия. */
    private const val FALLBACK_TITLE = "Опрос"

    /** Текст, если про опрос нечего сказать. */
    private const val FALLBACK_TEXT = "Откройте «Опросы», чтобы начать"
}
