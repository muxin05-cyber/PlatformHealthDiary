package com.example.healthdiary.core.notifications

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import com.example.healthdiary.core.settings.ReminderMode

/**
 * Каналы уведомлений.
 *
 * Каналы создаются один раз при старте приложения: без них
 * на Android 8+ уведомление просто не покажется.
 *
 * Для напоминаний два канала — со звуком и тихий. Пользователь
 * выбирает режим в настройках, а система потом сама применяет
 * поведение канала, включая режим «не беспокоить».
 *
 * **Почему v2.** Важность канала (`IMPORTANCE_*`) задаётся один раз
 * при создании и после этого не меняется: у уже установленного
 * приложения канал `survey_reminders` навсегда остался
 * `IMPORTANCE_DEFAULT` — без всплывающей плашки, и напоминание легко
 * было не заметить. Поэтому каналы напоминаний пересозданы с новыми
 * ID: звуковой стал `IMPORTANCE_HIGH` (heads-up), тихий остался
 * `IMPORTANCE_LOW`. Старые ID не пересоздаются и не удаляются — они
 * просто перестают использоваться (удаление канала сбрасывало бы
 * настройки пользователя, а пересоздание с тем же ID всё равно
 * не подняло бы важность).
 */
object NotificationChannels {

    /** Звуковые напоминания (v2): heads-up поверх экрана. */
    const val CHANNEL_SURVEY_REMINDER = "survey_reminders_v2"

    /** Тихие напоминания (v2): только строка в шторке. */
    const val CHANNEL_SURVEY_REMINDER_SILENT = "survey_reminders_silent_v2"

    /**
     * Старые ID каналов напоминаний (до v182).
     *
     * Оставлены только для истории: на устройствах, где приложение
     * уже стояло, эти каналы существуют с `IMPORTANCE_DEFAULT`
     * и `IMPORTANCE_LOW`. Новые уведомления идут в v2.
     */
    @Deprecated("Каналы v1 не используются: важность канала менять нельзя")
    const val CHANNEL_SURVEY_REMINDER_V1 = "survey_reminders"

    @Deprecated("Каналы v1 не используются: важность канала менять нельзя")
    const val CHANNEL_SURVEY_REMINDER_SILENT_V1 = "survey_reminders_silent"

    const val CHANNEL_SYNC_STATUS = "sync_status"

    /**
     * Новые назначения опросов (v3): «Вам назначен опрос «…»».
     *
     * Отдельный канал, а не напоминания: пациент может отключить
     * ежедневные напоминания, но узнать, что врач назначил опрос,
     * всё равно должен.
     *
     * **Почему v3.** Первый канал назначений создавался с
     * `IMPORTANCE_DEFAULT`: сообщение тихо ложилось в шторку, без
     * всплывающей плашки и без звука поверх открытого экрана — на
     * практике его просто не замечали, и выглядело это как «о
     * назначении не приходит уведомление». Важность канала задаётся
     * один раз при создании и потом не меняется, поэтому канал
     * пересоздан с новым ID и `IMPORTANCE_HIGH`: назначение врача —
     * событие, о котором пациент должен узнать сразу.
     */
    const val CHANNEL_SURVEY_ASSIGNMENT = "survey_assignments_v3"

    /**
     * Прежний ID канала назначений (до v253).
     *
     * Оставлен только для истории: на устройствах, где приложение уже
     * стояло, канал существует с `IMPORTANCE_DEFAULT`. Новые
     * уведомления идут в v3, старый канал не пересоздаётся и не
     * удаляется — удаление сбрасывало бы настройки пользователя.
     */
    @Deprecated("Канал v1 не используется: важность канала менять нельзя")
    const val CHANNEL_SURVEY_ASSIGNMENT_V1 = "survey_assignments"

    /** Идентификатор канала под выбранный режим напоминаний. */
    fun reminderChannel(mode: ReminderMode): String = when (mode) {
        ReminderMode.SOUND -> CHANNEL_SURVEY_REMINDER
        ReminderMode.SILENT -> CHANNEL_SURVEY_REMINDER_SILENT
    }

    /**
     * Включён ли системный канал напоминаний.
     *
     * Пациент может выключить канал в настройках телефона — тогда
     * уведомление не покажется, хотя будильник сработает. Это одна из
     * причин «напоминание не пришло»: приложение считает, что всё
     * в порядке, а система молча выбрасывает уведомление. Экран
     * настроек по этой проверке показывает подсказку, а планировщик
     * не держит будильники канала, который всё равно ничего не покажет.
     *
     * До Android 8 каналов нет — там всегда `true`.
     * Отсутствующий канал — тоже `true`: он будет создан перед показом.
     */
    fun isReminderChannelEnabled(context: Context, mode: ReminderMode): Boolean {

        /*
         * До Android 8 каналов нет вовсе: выключить их нельзя, и любые
         * данные о канале здесь были бы выдуманными. Считаем включённым,
         * иначе на старых телефонах напоминания отключались бы целиком.
         */
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true

        val channel = NotificationManagerCompat
            .from(context)
            .getNotificationChannelCompat(reminderChannel(mode))
            ?: return true

        return channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    /**
     * Включён ли канал новых назначений.
     *
     * Пациент может выключить его в системных настройках — тогда
     * уведомление о назначении молча пропадёт. Проверка нужна, чтобы
     * не считать назначение доставленным и не терять его навсегда
     * (см. `MySurveysWorker`).
     */
    fun isAssignmentChannelEnabled(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true

        val channel = NotificationManagerCompat
            .from(context)
            .getNotificationChannelCompat(CHANNEL_SURVEY_ASSIGNMENT)
            ?: return true

        return channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    /**
     * Включён ли служебный канал («Системные»).
     *
     * В нём идут уведомления об отправке ответов и запросы врача на
     * добавление (v287). Пациент может выключить и его — тогда
     * уведомление о запросе молча пропадёт, а окно согласия появится
     * только при следующем открытии приложения.
     */
    fun isSyncChannelEnabled(context: Context): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true

        val channel = NotificationManagerCompat
            .from(context)
            .getNotificationChannelCompat(CHANNEL_SYNC_STATUS)
            ?: return true

        return channel.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    /**
     * Создаёт все каналы, описанные в [NotificationStyle.channels].
     *
     * Важность, вибрация и звук — не «оформление», а то, от чего зависит
     * показ уведомления **и его зеркалирование на часы**: канал с
     * `IMPORTANCE_HIGH` даёт плашку и звук (в том числе на Wear OS), а
     * `IMPORTANCE_NONE` выбрасывает уведомление ещё до моста. Значения
     * задаются один раз при создании, поэтому список каналов вынесен в
     * чистую спецификацию: её проверяет юнит-тест
     * (`NotificationStyleTest`), а здесь остаётся применение.
     */
    fun ensure(context: Context) {

        val manager = NotificationManagerCompat.from(context)

        val channels = NotificationStyle.channels().map { spec ->
            NotificationChannelCompat
                .Builder(spec.id, spec.importance)
                .setName(spec.name)
                .setDescription(spec.description)
                .setVibrationEnabled(spec.vibrate)
                /*
                 * Значок непрочитанного на иконке (v262). Для «Опросов»
                 * и «Напоминаний» он есть — это те же счётчики, что в
                 * VK/MAX на иконке приложения; у служебного канала
                 * выключен, иначе точка горела бы из-за отправки
                 * ответов.
                 */
                .setShowBadge(spec.badge)
                /*
                 * Тихий канал обязан быть тихим явно: `IMPORTANCE_LOW`
                 * звук и так не воспроизводит, но `setSound(null)`
                 * фиксирует это и после того, как пациент поднимет
                 * важность канала в настройках телефона.
                 */
                .apply { if (!spec.sound) setSound(null, null) }
                .build()
        }

        manager.createNotificationChannelsCompat(channels)
    }
}
