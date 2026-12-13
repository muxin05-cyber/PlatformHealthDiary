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
import com.example.healthdiary.feature.doctors.domain.DoctorRequest

/**
 * Уведомление «Врач хочет добавить вас в пациенты» (v287).
 *
 * <h2>Зачем отдельное уведомление</h2>
 *
 * Запрос врача появляется, когда приложение, скорее всего, закрыто:
 * врач нажал «добавить пациента» в своём кабинете. Пока пациент не
 * подтвердил, врач не видит ни профиль, ни ответы (это обеспечивает
 * сервер), но узнать о запросе иначе неоткуда — push-уведомлений у
 * проекта нет. Поэтому запрос показывается в шторке, а окно согласия —
 * при следующем открытии «Опросов».
 *
 * <h2>Почему канал «Системные»</h2>
 *
 * Требование продукта: запрос врача — не назначение опроса и не
 * напоминание, поэтому он идёт в служебный канал
 * ([NotificationChannels.CHANNEL_SYNC_STATUS], категория
 * `NotificationCategory.System`). Пациент может выключить «Опросы» и не
 * потерять при этом запрос на доступ.
 *
 * <h2>Почему «Разрешить» открывает приложение, а не подтверждает сразу</h2>
 *
 * Подтверждение доступа к медицинским данным — два шага: вопрос и
 * предупреждение «Врач увидит: имя, возраст, город, хронические
 * заболевания, ваши опросы и ответы» (см. `DoctorConsentDialog`). Один
 * тап в шторке, в том числе с экрана блокировки, не должен открывать
 * врачу доступ. Поэтому обе кнопки открывают приложение: «Разрешить» —
 * сразу с окном согласия по этому запросу
 * ([EXTRA_DOCTOR_REQUEST]), «Открыть» — раздел «Мои врачи».
 *
 * <h2>Одно уведомление — один запрос</h2>
 *
 * id считается из `requestId`, поэтому повторная проверка (раз в минуту,
 * пока экран открыт) не плодит строки в шторке, а разные врачи дают
 * разные уведомления. После ответа уведомление снимается
 * ([cancel]): «висящее» уведомление о уже решённом запросе пациент
 * читает как «что-то не отправилось».
 */
object DoctorRequestNotifier {

    /** Extra: открыть приложение на разделе «Мои врачи». */
    const val EXTRA_OPEN_DOCTORS =
        "com.example.healthdiary.EXTRA_OPEN_DOCTORS"

    /**
     * Extra: `requestId`, по которому нужно сразу показать окно
     * согласия (кнопка «Разрешить»).
     */
    const val EXTRA_DOCTOR_REQUEST =
        "com.example.healthdiary.EXTRA_DOCTOR_REQUEST"

    private const val TAG = "DoctorRequestNotifier"

    /*
     * Диапазоны request-code PendingIntent'ов и id уведомлений не
     * пересекаются с назначениями (3000…3999) и напоминаниями
     * (1001…2050): иначе одна кнопка открывала бы чужой экран, а
     * уведомление о запросе затирало бы назначение.
     *
     * request-code: 8000…8499 — «Разрешить», 8500…8999 — «Открыть».
     */
    private const val REQUEST_CODE_BASE = 8000

    private const val REQUEST_CODE_RANGE = 500

    private const val NOTIFICATION_ID_BASE = 8100

    /*
     * 2048 значений (8100…10147): диапазон не пересекается с
     * назначениями (3000…3999) и напоминаниями (1001…2050), а 256
     * значений давали совпадение id уже на полусотне запросов —
     * уведомление одного врача затирало бы уведомление другого.
     */
    private const val NOTIFICATION_ID_RANGE = 0x7FF

    /** Подписи кнопок. */
    private const val ALLOW_LABEL = "Разрешить"

    private const val OPEN_LABEL = "Открыть"

    /**
     * Показывает по уведомлению на каждый запрос.
     *
     * @return запросы, для которых уведомление действительно ушло
     *         системе. Пустой список — нет разрешения
     *         `POST_NOTIFICATIONS`, выключена категория «Системные» или
     *         канал. Вызывающий не должен считать такие запросы
     *         «показанными»: окно согласия всё равно появится на экране,
     *         когда пациент откроет приложение.
     */
    fun notify(
        context: Context,
        requests: List<DoctorRequest>
    ): List<DoctorRequest> {

        if (requests.isEmpty()) return emptyList()

        /*
         * Пользовательская настройка категории: пациент мог выключить
         * «Системные» в настройках приложения.
         */
        if (!NotificationGate.allows(context, NotificationCategory.System)) {
            Log.i(
                TAG,
                "Категория «${NotificationCategory.System.title}» выключена — " +
                        "уведомление о запросе врача не показано"
            )
            return emptyList()
        }

        if (!SurveyReminderNotifier.canPostNotifications(context)) {
            Log.w(
                TAG,
                "Нет разрешения POST_NOTIFICATIONS — уведомление о запросе " +
                        "врача не показано (${requests.size} шт.)"
            )
            return emptyList()
        }

        NotificationChannels.ensure(context)

        if (!NotificationChannels.isSyncChannelEnabled(context)) {
            Log.w(
                TAG,
                "Канал ${NotificationChannels.CHANNEL_SYNC_STATUS} выключен в " +
                        "настройках телефона — уведомление о запросе не показано"
            )
            return emptyList()
        }

        val manager = NotificationManagerCompat.from(context)

        return requests.filter { request ->
            runCatching {
                manager.notify(notificationId(request), build(context, request))
            }.onFailure { error ->
                Log.e(TAG, "Уведомление о запросе врача не показано", error)
            }.isSuccess
        }
    }

    /** Снимает уведомление о конкретном запросе (пациент ответил). */
    fun cancel(context: Context, request: DoctorRequest) {

        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationId(request))
        }
    }

    /** id уведомления запроса: стабилен для одного `requestId`. */
    fun notificationId(request: DoctorRequest): Int =
        NOTIFICATION_ID_BASE +
                (request.requestId.hashCode() and NOTIFICATION_ID_RANGE)

    private fun build(
        context: Context,
        request: DoctorRequest,
        whenAt: Long = System.currentTimeMillis()
    ): Notification {

        val content = content(request)

        val id = notificationId(request)

        val style = NotificationStyle.doctorRequest()

        /*
         * Кнопка «Разрешить»: открывает приложение и окно согласия по
         * этому запросу. Экран сам решит, показывать ли его (запрос мог
         * быть уже отвечен на другом устройстве).
         */
        val allowIntent = doctorsIntent(context, request.requestId)

        val openIntent = doctorsIntent(context, requestId = null)

        val allowAction = PendingIntent.getActivity(
            context,
            REQUEST_CODE_BASE + id % REQUEST_CODE_RANGE,
            allowIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAction = PendingIntent.getActivity(
            context,
            REQUEST_CODE_BASE + REQUEST_CODE_RANGE + id % REQUEST_CODE_RANGE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat
            .Builder(context, style.channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setAutoCancel(true)
            .setContentIntent(openAction)
            .addAction(
                R.drawable.ic_notification,
                ALLOW_LABEL,
                allowAction
            )
            .addAction(
                android.R.drawable.ic_menu_view,
                OPEN_LABEL,
                openAction
            )
            /*
             * `setWhen` + `setShowWhen`: в шторке видно, когда запрос
             * обнаружен. `setOnlyAlertOnce` не нужен: уведомление
             * переотправляется только пока запрос не отвечен, и
             * повторное обнаружение — тот же момент.
             */
            .setWhen(whenAt)
            .setShowWhen(style.showWhen)
            .setOnlyAlertOnce(style.alertOnce)
            /*
             * `setLocalOnly(false)` — явно: `true` оставил бы
             * уведомление на телефоне и не пустил на часы.
             */
            .setLocalOnly(style.localOnly)
            .setCategory(style.category)
            .setVisibility(style.visibility)
            .setPriority(style.priority)
            .build()
    }

    /** Intent «открыть Мои врачи» (и, если задан, окно согласия). */
    private fun doctorsIntent(context: Context, requestId: String?): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_DOCTORS, true)

            if (requestId != null) {
                putExtra(EXTRA_DOCTOR_REQUEST, requestId)
            }
        }

    /**
     * Заголовок и текст уведомления — чистая функция (проверяется
     * тестом).
     *
     * Имя врача есть в тексте: уведомление помечено
     * `VISIBILITY_PRIVATE`, поэтому на экране блокировки система
     * скрывает содержимое, а в шторке пациент видит, кто просит доступ.
     * Пустой заголовок некоторые прошивки не показывают вовсе, поэтому
     * у него есть только заголовок-константа.
     */
    fun content(request: DoctorRequest): Content {

        val from = request.doctorName.trim()

        val title = "Врач хочет добавить вас в пациенты"

        val text = if (from.isEmpty()) {
            "Откройте «Опросы» → «Мои врачи», чтобы разрешить или не разрешать доступ"
        } else {
            "$from просит доступ к вашим данным. " +
                    "Откройте «Опросы» → «Мои врачи», чтобы ответить"
        }

        return Content(title = title, text = text)
    }

    /** Заголовок и текст уведомления. */
    data class Content(
        val title: String,
        val text: String
    )
}
