package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.settings.ReminderMode

/**
 * Как собраны уведомления и каналы: канал, категория, видимость,
 * приоритет, звук, вибрация.
 *
 * Зачем отдельный объект. Всё это задаётся вызовами
 * `NotificationCompat.Builder` и `NotificationChannelCompat.Builder` —
 * то есть кодом, который на JVM не запускается (Android-классы в
 * юнит-тестах — заглушки). Из-за этого контракт «уведомление должно
 * уходить на часы и звучать» раньше держался только на чтении кода: ни
 * один тест не проверял, что канал назначений действительно
 * `IMPORTANCE_HIGH`, что категория — напоминание, а видимость — не
 * `SECRET`. Здесь решения описаны данными, а построители
 * ([NotificationChannels], [NewAssignmentNotifier],
 * [SurveyReminderNotifier]) только применяют их. Поведение проверяется
 * юнит-тестом (`NotificationStyleTest`).
 *
 * **Значения констант совпадают с `NotificationCompat` /
 * `NotificationManagerCompat`** (`CATEGORY_REMINDER = "reminder"`,
 * `VISIBILITY_PRIVATE = 0`, `VISIBILITY_PUBLIC = 1`,
 * `VISIBILITY_SECRET = -1`, `PRIORITY_HIGH = 1`, `PRIORITY_LOW = -1`,
 * `IMPORTANCE_HIGH = 4`, `IMPORTANCE_LOW = 2`). Объявлены здесь по той
 * же причине, что и `NotificationDiagnosticsFormat.IMPORTANCE_*`:
 * чтобы решение проверялось тестом без Android.
 *
 * <h2>Что зависит от часов, а что от телефона</h2>
 *
 * Зеркалирование уведомлений на Wear OS настраивает не приложение, а
 * пара «телефон ↔ часы»:
 *  - приложение Wear OS («Часы» / Wear OS by Google) на телефоне
 *    установлено и связано с часами;
 *  - в нём включено «Уведомления» → «Показывать на часах»
 *    (в новых версиях — «Зеркалировать уведомления»);
 *  - на часах не включён режим «Только часы»/«Не беспокоить», а
 *    приложение не отключено в «Настройки → Уведомления».
 *
 * Со стороны приложения зеркалирование ломают ровно две вещи, и обе
 * проверяются здесь:
 *  - **`setLocalOnly(true)`** — такое уведомление остаётся на телефоне
 *    навсегда (для часов это «уведомления нет»). Мы его не ставим:
 *    [Style.localOnly] всегда `false`;
 *  - **выключенный канал** (`IMPORTANCE_NONE`) — система выбрасывает
 *    уведомление ещё до моста: [Style.mirroredToWatch] требует
 *    ненулевую важность канала.
 *
 * Категория и приоритет на зеркалирование прямо не влияют, но от них
 * зависит вид карточки на часах и поведение в «Не беспокоить»:
 * `CATEGORY_REMINDER` — напоминание о событии (не переписка), при
 * `IMPORTANCE_HIGH` часы показывают его плашкой, а не строкой в списке.
 */
object NotificationStyle {

    // ── Значения NotificationCompat ─────────────────────────────────

    /** Совпадает с `NotificationCompat.CATEGORY_EVENT`. */
    const val CATEGORY_EVENT = "event"

    /** Совпадает с `NotificationCompat.CATEGORY_REMINDER`. */
    const val CATEGORY_REMINDER = "reminder"

    /** Совпадает с `NotificationCompat.VISIBILITY_SECRET`. */
    const val VISIBILITY_SECRET = -1

    /** Совпадает с `NotificationCompat.VISIBILITY_PRIVATE`. */
    const val VISIBILITY_PRIVATE = 0

    /** Совпадает с `NotificationCompat.VISIBILITY_PUBLIC`. */
    const val VISIBILITY_PUBLIC = 1

    /** Совпадает с `NotificationCompat.PRIORITY_MIN`. */
    const val PRIORITY_MIN = -2

    /** Совпадает с `NotificationCompat.PRIORITY_LOW`. */
    const val PRIORITY_LOW = -1

    /** Совпадает с `NotificationCompat.PRIORITY_DEFAULT`. */
    const val PRIORITY_DEFAULT = 0

    /** Совпадает с `NotificationCompat.PRIORITY_HIGH`. */
    const val PRIORITY_HIGH = 1

    /** Совпадает с `NotificationManagerCompat.IMPORTANCE_NONE`. */
    const val IMPORTANCE_NONE = 0

    /** Совпадает с `NotificationManagerCompat.IMPORTANCE_MIN`. */
    const val IMPORTANCE_MIN = 1

    /** Совпадает с `NotificationManagerCompat.IMPORTANCE_LOW`. */
    const val IMPORTANCE_LOW = 2

    /** Совпадает с `NotificationManagerCompat.IMPORTANCE_DEFAULT`. */
    const val IMPORTANCE_DEFAULT = 3

    /** Совпадает с `NotificationManagerCompat.IMPORTANCE_HIGH`. */
    const val IMPORTANCE_HIGH = 4

    /**
     * Описание одного канала уведомлений.
     *
     * Важность задаётся один раз при создании канала и после этого не
     * меняется, поэтому перепутанное значение здесь означает
     * «уведомление навсегда без плашки» — именно так в проекте и
     * появлялись каналы v2 и v3.
     */
    data class ChannelSpec(
        val id: String,
        val name: String,
        val description: String,
        val importance: Int,
        /** Вибрация канала (на телефоне и, через мост, на часах). */
        val vibrate: Boolean,
        /** Звук не отключён: при `IMPORTANCE_HIGH` звучит системный. */
        val sound: Boolean,
        /**
         * Точка-счётчик на иконке приложения (v262).
         *
         * `setShowBadge(true)` включает значок непрочитанного на
         * иконке — так «счётчик» из настроек VK/MAX виден и без шторки.
         * Для системных сообщений значок не нужен: они служебные.
         */
        val badge: Boolean = true
    ) {

        /** Канал включён: система не выбрасывает его уведомления. */
        val enabled: Boolean
            get() = importance != IMPORTANCE_NONE

        /** Канал даёт плашку и звук, а не тихую строку в шторке. */
        val loud: Boolean
            get() = importance >= IMPORTANCE_DEFAULT
    }

    /**
     * Настройки одного уведомления.
     *
     * @param alertOnce `setOnlyAlertOnce` — `true` для обновлений, которые
     *        не должны звучать повторно; `false` там, где то же
     *        уведомление переотправляется и должно напомнить о себе
     *        снова (ежедневное напоминание о не пройденном опросе)
     * @param showWhen явный `setWhen`: показывать время события, а не
     *        время, когда уведомление попало в шторку
     * @param localOnly `setLocalOnly(true)` — уведомление не уйдёт на
     *        часы. У нас всегда `false`
     */
    data class Style(
        val channelId: String,
        val channelImportance: Int,
        val category: String,
        val visibility: Int,
        val priority: Int,
        val alertOnce: Boolean,
        val showWhen: Boolean,
        val localOnly: Boolean,
        val sound: Boolean,
        val vibrate: Boolean
    ) {

        /**
         * Дойдёт ли уведомление до часов (при включённом зеркалировании
         * в приложении Wear OS на телефоне).
         */
        val mirroredToWatch: Boolean
            get() = !localOnly && channelImportance != IMPORTANCE_NONE

        /** Видно ли содержимое на экране блокировки. */
        val showsOnLockscreen: Boolean
            get() = visibility != VISIBILITY_SECRET

        /** Звучит ли уведомление поверх открытого экрана (heads-up). */
        val headsUp: Boolean
            get() = priority == PRIORITY_HIGH || channelImportance == IMPORTANCE_HIGH
    }

    // ── Уведомления ─────────────────────────────────────────────────

    /**
     * «Вам назначен опрос «…»» (и ежедневное напоминание о нём).
     *
     * Категория — `CATEGORY_REMINDER`: это напоминание о событии, а не
     * переписка; на часах такая карточка ведёт себя как напоминание
     * календаря. Видимость — `VISIBILITY_PRIVATE`: название опроса
     * («Опросник тревожности») — медицинские данные, на экране
     * блокировки его быть не должно. `localOnly = false` и высокий
     * канал — уведомление зеркалируется на часы.
     */
    fun assignment(): Style = Style(
        channelId = NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT,
        channelImportance = IMPORTANCE_HIGH,
        category = CATEGORY_REMINDER,
        visibility = VISIBILITY_PRIVATE,
        priority = PRIORITY_HIGH,
        // Ежедневная цепочка переотправляет уведомление с тем же id —
        // оно должно звучать каждый день, а не «только один раз».
        alertOnce = false,
        showWhen = true,
        localOnly = false,
        sound = true,
        vibrate = true
    )

    /**
     * «Пора пройти опрос» — обычное напоминание.
     *
     * Текста о пациенте нет вовсе (какое-то напоминание, не диагноз),
     * поэтому на экране блокировки видно содержимое: `VISIBILITY_PUBLIC`.
     * Тихий режим отличается всем, чем должен: низкий канал, низкий
     * приоритет, без звука и вибрации.
     */
    fun reminder(mode: ReminderMode): Style = when (mode) {
        ReminderMode.SOUND -> Style(
            channelId = NotificationChannels.CHANNEL_SURVEY_REMINDER,
            channelImportance = IMPORTANCE_HIGH,
            category = CATEGORY_REMINDER,
            visibility = VISIBILITY_PUBLIC,
            priority = PRIORITY_HIGH,
            alertOnce = false,
            showWhen = true,
            localOnly = false,
            sound = true,
            vibrate = true
        )

        ReminderMode.SILENT -> Style(
            channelId = NotificationChannels.CHANNEL_SURVEY_REMINDER_SILENT,
            channelImportance = IMPORTANCE_LOW,
            category = CATEGORY_REMINDER,
            visibility = VISIBILITY_PUBLIC,
            priority = PRIORITY_LOW,
            alertOnce = false,
            showWhen = true,
            localOnly = false,
            sound = false,
            vibrate = false
        )
    }

    /** Уведомление выбранного режима напоминаний. */
    fun reminderChannelId(mode: ReminderMode): String = reminder(mode).channelId

    /**
     * «Врач хочет добавить вас в пациенты» (v287).
     *
     * Канал — **системный** ([NotificationChannels.CHANNEL_SYNC_STATUS],
     * категория `NotificationCategory.System`): это не назначение опроса
     * и не напоминание, а служебное событие доступа. Канал тихий
     * (`IMPORTANCE_LOW`, без значка-точки), поэтому уведомление
     * появляется строкой в шторке и не звучит поверх экрана: пациент
     * подтверждает доступ осознанно, из приложения.
     *
     * Видимость — `VISIBILITY_PRIVATE`: в тексте есть имя врача (и могло
     * бы быть «кардиолог клиники N»), а это персональные данные. На
     * часах уведомление показывается без содержимого; отключать
     * зеркалирование (`localOnly`) нельзя.
     *
     * Категория — `CATEGORY_EVENT`: доступ к данным — событие, а не
     * напоминание календаря. `alertOnce = false`: пока запрос не
     * отвечен, уведомление переотправляется только при реальном
     * обнаружении (повторной проверки в шторке нет — id тот же).
     */
    fun doctorRequest(): Style = Style(
        channelId = NotificationChannels.CHANNEL_SYNC_STATUS,
        channelImportance = IMPORTANCE_LOW,
        category = CATEGORY_EVENT,
        visibility = VISIBILITY_PRIVATE,
        priority = PRIORITY_DEFAULT,
        alertOnce = true,
        showWhen = true,
        localOnly = false,
        sound = false,
        vibrate = false
    )

    // ── Каналы ──────────────────────────────────────────────────────

    /**
     * Все каналы, которые приложение создаёт при старте.
     *
     * [NotificationChannels.ensure] собирает их именно по этому списку:
     * важность и вибрация канала задаются один раз и навсегда, поэтому
     * расхождение между «что задумано» и «что создано» — это тихое
     * «уведомление не пришло» на установленном приложении.
     */
    fun channels(): List<ChannelSpec> = listOf(
        reminderChannel(),
        silentReminderChannel(),
        syncChannel(),
        assignmentChannel()
    )

    /** Звуковые напоминания: плашка, звук, вибрация. */
    fun reminderChannel(): ChannelSpec = ChannelSpec(
        id = NotificationChannels.CHANNEL_SURVEY_REMINDER,
        name = NotificationCategory.Reminders.title,
        description = NotificationCategory.Reminders.description,
        importance = IMPORTANCE_HIGH,
        vibrate = true,
        sound = true
    )

    /** Тихие напоминания: только строка в шторке. */
    fun silentReminderChannel(): ChannelSpec = ChannelSpec(
        id = NotificationChannels.CHANNEL_SURVEY_REMINDER_SILENT,
        name = "Напоминания без звука",
        description = "Те же напоминания, но без звука и вибрации",
        importance = IMPORTANCE_LOW,
        vibrate = false,
        sound = false
    )

    /** Служебные сообщения об отправке ответов. */
    fun syncChannel(): ChannelSpec = ChannelSpec(
        id = NotificationChannels.CHANNEL_SYNC_STATUS,
        name = NotificationCategory.System.title,
        description = NotificationCategory.System.description,
        importance = IMPORTANCE_LOW,
        vibrate = false,
        sound = false,
        /* Служебное сообщение не должно «светить» точку на иконке. */
        badge = false
    )

    /** Новые назначения и не пройденные опросы. */
    fun assignmentChannel(): ChannelSpec = ChannelSpec(
        id = NotificationChannels.CHANNEL_SURVEY_ASSIGNMENT,
        name = NotificationCategory.Surveys.title,
        description = NotificationCategory.Surveys.description,
        importance = IMPORTANCE_HIGH,
        vibrate = true,
        sound = true
    )

    /**
     * Группа «Опросы»: назначения и ежедневные напоминания о них.
     *
     * Одна группа — одна свёрнутая стопка в шторке, как уведомления
     * одного чата в VK/MAX. Внутри стопки каждое назначение остаётся
     * отдельной строкой (у него свой id), а сводка показывает «Новые
     * опросы: N» и открывает «Мои опросы» одним нажатием.
     */
    const val GROUP_SURVEYS = "group_surveys"

    /**
     * Ключ действия «Позже» в уведомлении о назначении.
     *
     * Действие обрабатывает `NotificationActionReceiver`: убрать
     * уведомление из шторки, не открывая приложение. Ежедневная цепочка
     * напоминаний при этом не снимается — завтра напоминание вернётся,
     * потому что опрос всё ещё не пройден.
     */
    const val ACTION_LATER = "com.example.healthdiary.action.NOTIFICATION_LATER"

    /** Extra: id уведомления, к которому относится действие. */
    const val EXTRA_NOTIFICATION_ID = "com.example.healthdiary.extra.NOTIFICATION_ID"
}
