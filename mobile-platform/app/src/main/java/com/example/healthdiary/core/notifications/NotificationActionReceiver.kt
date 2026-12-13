package com.example.healthdiary.core.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.example.healthdiary.core.storage.PreferencesStore

/**
 * Приёмник действий из уведомлений: «Позже».
 *
 * <h2>Зачем</h2>
 *
 * В уведомлении о назначении две кнопки — «Пройти» и «Позже» (v262).
 * «Пройти» открывает приложение напрямую (`PendingIntent.getActivity`),
 * а «Позже» не должно ничего открывать: пациент увидел уведомление,
 * но сейчас занят. Ожидаемое поведение — уведомление исчезает из
 * шторки, приложение не запускается.
 *
 * Без приёмника единственным способом убрать уведомление было бы
 * открыть приложение и нажать «Позже» в диалоге — то есть сделать
 * ровно то, чего пациент пытался избежать.
 *
 * <h2>Что происходит</h2>
 *
 *  • уведомление назначения снимается из шторки;
 *  • счётчик непросмотренных уменьшается на единицу (индикатор на
 *    вкладке «Мои опросы» не должен врать);
 *  • ежедневная цепочка напоминаний **не** снимается: опрос не пройден,
 *    и завтра напоминание вернётся. Это и есть «Позже», а не «не
 *    напоминать никогда» — последнее делается удалением опроса или
 *    выключением категории в настройках.
 *
 * Приёмник объявлен в манифесте с `android:exported="false"`: действия
 * приходят только из `PendingIntent` нашего приложения.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {

        if (intent?.action != NotificationStyle.ACTION_LATER) return

        val notificationId = intent.getIntExtra(
            NotificationStyle.EXTRA_NOTIFICATION_ID,
            0
        )

        if (notificationId <= 0) return

        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }.onFailure { error ->
            Log.w(TAG, "Не удалось убрать уведомление $notificationId", error)
        }

        /*
         * Счётчик — отдельно от снятия уведомления: если предпочтения
         * недоступны, уведомление всё равно должно исчезнуть.
         */
        runCatching {
            val prefs = context.getSharedPreferences(
                PreferencesStore.PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )

            val unread = prefs.getInt(PreferencesStore.KEY_UNREAD_ASSIGNMENTS, 0)

            val remaining = (unread - 1).coerceAtLeast(0)

            prefs.edit()
                .putInt(PreferencesStore.KEY_UNREAD_ASSIGNMENTS, remaining)
                .apply()

            /*
             * Больше непросмотренных нет — сводка группы тоже не
             * нужна: пустая стопка «Новые опросы: 1» врёт.
             */
            if (remaining == 0) {
                NewAssignmentNotifier.cancelSummary(context)
            }
        }.onFailure { error ->
            Log.w(TAG, "Не удалось обновить счётчик непросмотренных", error)
        }
    }

    private companion object {
        const val TAG = "NotificationAction"
    }
}
