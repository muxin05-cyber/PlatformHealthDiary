package com.example.healthdiary.core.notifications

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.healthdiary.MainActivity
import com.example.healthdiary.R
import com.example.healthdiary.core.settings.ReminderMode

/**
 * Напоминание «пора пройти опрос».
 *
 * Нажатие открывает приложение на главном экране со списком
 * опросов: пользователь сразу видит, что нужно сделать.
 *
 * <h2>Часы (Wear OS)</h2>
 *
 * Напоминание зеркалируется на часы, и это сознательно: пройти опрос
 * можно и с запястья. Со стороны приложения для этого нужно ровно
 * одно — **не** ставить `setLocalOnly(true)`; остальное делает мост
 * («Зеркалировать уведомления» в приложении Wear OS на телефоне).
 * Сам контракт — [NotificationStyle.reminder]: высокий канал со звуком
 * и вибрацией (кроме тихого режима), `CATEGORY_REMINDER`,
 * `VISIBILITY_PUBLIC` и непустые заголовок/текст. Что ещё должно быть
 * включено на телефоне и часах — README, раздел «Уведомления на
 * часах».
 */
object SurveyReminderNotifier {

    private const val NOTIFICATION_ID = 2001
    private const val REQUEST_CODE = 1002
    private const val TAG = "SurveyReminder"

    /** Заголовок напоминания: он же на часах. Не пустой. */
    private const val TITLE = "Пора пройти опрос"

    /** Текст напоминания: он же на часах. Не пустой. */
    private const val TEXT =
        "Ежедневные вопросы ждут вас — это займёт пару минут"

    /**
     * Показывает напоминание, если системе это разрешено.
     *
     * @return true, если уведомление действительно отдано системе.
     *         `false` — нет разрешения на уведомления, канал выключен
     *         в настройках телефона или система отказала в показе.
     *         Сигнал нужен для logcat и для проверок планировщика:
     *         молча проглоченное напоминание иначе не отличить от
     *         «сработало, но не пришло».
     */
    fun notify(
        context: Context,
        mode: ReminderMode = ReminderMode.SOUND
    ): Boolean {

        /*
         * Пользовательская настройка категории (v262): «Напоминания»
         * можно выключить целиком, а режим «только важные» отменяет их
         * без отдельного переключателя — важное у нас только
         * назначение врача.
         */
        if (!NotificationGate.allows(context, NotificationCategory.Reminders)) {
            Log.i(
                TAG,
                "Категория «${NotificationCategory.Reminders.title}» не разрешена — " +
                        "напоминание не показано"
            )
            return false
        }

        if (!canPostNotifications(context)) {
            Log.w(TAG, "Нет разрешения POST_NOTIFICATIONS — напоминание не показано")
            return false
        }

        NotificationChannels.ensure(context)

        /*
         * Канал мог быть выключен пациентом уже после установки
         * приложения. Уведомление в выключенный канал система всё
         * равно отбросит, поэтому честно сообщаем об этом в logcat
         * и не считаем показ успешным.
         */
        if (!NotificationChannels.isReminderChannelEnabled(context, mode)) {
            Log.w(
                TAG,
                "Канал ${NotificationChannels.reminderChannel(mode)} выключен " +
                        "в настройках телефона — напоминание не показано"
            )
            return false
        }

        val manager = NotificationManagerCompat.from(context)

        return runCatching {
            manager.notify(NOTIFICATION_ID, build(context, mode))
        }.onFailure { error ->
            Log.e(TAG, "Уведомление не показано", error)
        }.isSuccess
    }

    private fun build(
        context: Context,
        mode: ReminderMode,
        whenAt: Long = System.currentTimeMillis()
    ): Notification {

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val style = NotificationStyle.reminder(mode)

        return NotificationCompat
            .Builder(context, style.channelId)
            /*
             * Эмблема приложения (лист с прожилкой) белым: системная
             * иконка уведомления должна быть одноцветной — цвет
             * шторка задаёт сама.
             */
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(TITLE)
            .setContentText(TEXT)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(TEXT)
            )
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            /*
             * Кнопка «Открыть» (v262): в шторке видно, что можно
             * сделать, не разворачивая уведомление. Подпись — глагол, как
             * в уведомлениях VK/MAX.
             */
            .addAction(
                R.drawable.ic_notification,
                "Открыть",
                contentIntent
            )
            /*
             * `setWhen` + `setShowWhen`: на карточке (в том числе на
             * часах) видно, когда напоминание пришло. Идентификатор
             * напоминания постоянный — без явного времени карточка
             * показывала бы время первого показа.
             */
            .setWhen(whenAt)
            .setShowWhen(style.showWhen)
            /*
             * `setOnlyAlertOnce(false)`: следующий день — это новая
             * дата того же уведомления, и оно должно снова обратить на
             * себя внимание (и снова появиться на часах).
             */
            .setOnlyAlertOnce(style.alertOnce)
            /*
             * `setLocalOnly(false)` — явно: `true` оставил бы
             * напоминание только на телефоне, и на часы оно не пришло
             * бы никогда.
             */
            .setLocalOnly(style.localOnly)
            /*
             * CATEGORY_REMINDER: система понимает, что это напоминание
             * о событии, и не группирует его с перепиской; на часах
             * и в «Не беспокоить» такая категория ведёт себя как
             * будильник события.
             */
            .setCategory(style.category)
            /*
             * PUBLIC: текст виден на экране блокировки. В приложении
             * FLAG_SECURE скрывает окно, но само напоминание — это не
             * медицинские данные, а приглашение пройти опрос.
             * PUBLIC (а не PRIVATE) ещё и гарантирует, что мост на
             * часы передаст текст, а не «содержимое скрыто».
             */
            .setVisibility(style.visibility)
            .setPriority(style.priority)
            .apply {
                /*
                 * Звук и вибрация заданы на канале, но настройка может
                 * поменяться уже после создания канала — тогда явно
                 * гасим звук у самого уведомления.
                 */
                if (!style.sound) {
                    setSilent(true)
                    setSound(null)
                }

                if (!style.vibrate) setVibrate(null)
            }
            .build()
    }

    /**
     * Заголовок и текст напоминания — чистая функция для теста: пустой
     * заголовок или текст уведомление на часах показывает безымянной
     * строкой.
     */
    fun content(): Content = Content(title = TITLE, text = TEXT)

    /** Заголовок и текст напоминания. */
    data class Content(
        val title: String,
        val text: String
    )

    /**
     * На Android 13+ уведомления требуют разрешения.
     */
    fun canPostNotifications(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }

        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
