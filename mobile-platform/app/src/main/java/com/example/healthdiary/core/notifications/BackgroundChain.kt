package com.example.healthdiary.core.notifications

import com.example.healthdiary.core.diagnostics.AssignmentCheckSource

/**
 * Цепочка восстановления фоновых проверок после системных событий.
 *
 * Все поводы, по которым расписание напоминаний и проверок приходится
 * собирать заново, собраны здесь данными: что обновить, какие
 * будильники переставить и нужна ли немедленная проверка. Получатель
 * ([BootReceiver]) только применяет решение — поэтому цепочку можно
 * проверить юнит-тестом (`BackgroundChainTest`) без Android, а не
 * «на глаз по коду».
 *
 * Поводы:
 *  - **загрузка** (`BOOT_COMPLETED`) — будильники AlarmManager не
 *    переживают выключение питания;
 *  - **обновление APK** (`MY_PACKAGE_REPLACED`) — будильники снимаются
 *    при установке новой версии, а задачи WorkManager могут потеряться
 *    при неудачном обновлении;
 *  - **смена времени/часового пояса** — RTC-будильники остались на
 *    прежних абсолютных моментах, а «утро» и «выбранное время
 *    напоминания» — это местное время;
 *  - **выдано разрешение на точные будильники** — до этого расписание
 *    было неточным, и его надо пересобрать;
 *  - **разблокировка телефона** (`USER_PRESENT`) — повод поставить
 *    будильники, если их нет, и (не чаще раза в 5 минут) проверить
 *    назначения: телефон проснулся, сеть есть.
 *
 * <h2>Почему «без дублей»</h2>
 *
 * План не содержит списка будильников, а только флаги «поставить»:
 * постановка идемпотентна — `PendingIntent` с тем же request-code и
 * data-URI заменяет прежний будильник ([AssignmentCheckAlarm],
 * [DailyCheckAlarm]), а не добавляет второй. Поэтому и повторный
 * `BOOT_COMPLETED` (некоторые прошивки присылают его дважды), и десять
 * разблокировок подряд дают ровно одно срабатывание в час.
 */
object BackgroundChain {

    /** Действие, известное из манифеста ([BootReceiver]). */
    enum class Event {
        /** Телефон включили: расписание потеряно. */
        BOOT,

        /** Установили обновление приложения. */
        PACKAGE_REPLACED,

        /** Поменяли системное время. */
        TIME_CHANGED,

        /** Поменяли часовой пояс. */
        TIMEZONE_CHANGED,

        /** Выдали разрешение на точные будильники. */
        EXACT_ALARM_PERMISSION,

        /** Телефон разблокировали. */
        USER_PRESENT,

        /** Действие не наше: ничего не делаем. */
        IGNORED
    }

    /**
     * Что сделать при событии [Event].
     *
     * @param refreshReminders пересобрать расписание напоминаний
     *        (`ReminderSchedulerRefresher.refresh`)
     * @param restoreAssignmentReminders доставить недостающие звенья
     *        ежедневной цепочки напоминаний о необработанных назначениях
     * @param armAlarms поставить будильники проверки (15-минутный и
     *        утренний) заново. Абсолютные моменты при этом пересчитываются
     *        от текущего времени — так делают только события, после
     *        которых будильники заведомо потеряны
     * @param repairAlarms восстановить **только потерянные или
     *        просроченные** будильники ([DailyMorningPlan.isAlarmOverdue]).
     *        Так делает разблокировка: переставлять исправный будильник
     *        каждые несколько минут нельзя — отсчёт до проверки
     *        сдвигался бы вперёд и она не наступила бы никогда
     * @param immediateCheck поставить одну немедленную проверку
     * @param checkSource источник для журнала диагностики (`null` —
     *        проверки не будет)
     */
    data class Plan(
        val refreshReminders: Boolean,
        val restoreAssignmentReminders: Boolean,
        val armAlarms: Boolean,
        val repairAlarms: Boolean,
        val immediateCheck: Boolean,
        val checkSource: AssignmentCheckSource?
    ) {

        /** Нужно ли вообще что-то делать: иначе получатель молчит. */
        val needsWork: Boolean
            get() = refreshReminders ||
                    restoreAssignmentReminders ||
                    armAlarms ||
                    repairAlarms ||
                    immediateCheck
    }

    /** Строка действия из манифеста → событие цепочки. */
    fun eventOf(action: String?): Event = when (action) {
        ACTION_BOOT_COMPLETED -> Event.BOOT
        ACTION_MY_PACKAGE_REPLACED -> Event.PACKAGE_REPLACED
        ACTION_TIME_CHANGED -> Event.TIME_CHANGED
        ACTION_TIMEZONE_CHANGED -> Event.TIMEZONE_CHANGED
        ACTION_EXACT_ALARM_PERMISSION_CHANGED -> Event.EXACT_ALARM_PERMISSION
        ACTION_USER_PRESENT -> Event.USER_PRESENT
        else -> Event.IGNORED
    }

    /**
     * План для события [event].
     *
     * @param now текущий момент
     * @param lastAutomaticCheckAt когда в последний раз ставили
     *        автоматическую (не ручную) проверку: по нему решается,
     *        нужна ли проверка при разблокировке
     */
    fun plan(
        event: Event,
        now: Long,
        lastAutomaticCheckAt: Long
    ): Plan = when (event) {

        /*
         * Загрузка и обновление: и то и другое стирает будильники.
         * Проверка — обязательно: пока телефон был выключен (или пока
         * ставилось обновление), назначение могло появиться.
         */
        Event.BOOT,
        Event.PACKAGE_REPLACED -> Plan(
            refreshReminders = true,
            restoreAssignmentReminders = true,
            armAlarms = true,
            repairAlarms = false,
            immediateCheck = true,
            checkSource = AssignmentCheckSource.WORKER
        )

        /*
         * Смена времени и часового пояса: местное время напоминаний и
         * «утро» поехали. Будильники переставляем, но проверку не
         * запускаем — пациент в этот момент мог менять настройки
         * телефона, а назначения никуда не делись.
         */
        Event.TIME_CHANGED,
        Event.TIMEZONE_CHANGED -> Plan(
            refreshReminders = true,
            restoreAssignmentReminders = false,
            armAlarms = true,
            repairAlarms = false,
            immediateCheck = false,
            checkSource = null
        )

        /*
         * Выдали разрешение на точные будильники: пересобрать
         * расписание, чтобы оно стало точным, и переставить проверки.
         */
        Event.EXACT_ALARM_PERMISSION -> Plan(
            refreshReminders = true,
            restoreAssignmentReminders = false,
            armAlarms = true,
            repairAlarms = false,
            immediateCheck = false,
            checkSource = null
        )

        /*
         * Разблокировка: телефон проснулся и сеть, скорее всего, есть —
         * самый дешёвый момент проверить назначения. Но не чаще раза в
         * [DailyMorningPlan.UNLOCK_INTERVAL_MS], иначе каждая
         * разблокировка стала бы запросом к серверу.
         *
         * Будильники при этом **не переставляются заново**: экран
         * разблокируют десятки раз в день, и отсчёт «через 15 минут»
         * каждый раз начинался бы с нуля — проверка не наступила бы
         * никогда. Восстанавливаются только потерянные и просроченные.
         */
        Event.USER_PRESENT -> {

            val checkAllowed = DailyMorningPlan.unlockCheckAllowed(
                now = now,
                lastCheckAt = lastAutomaticCheckAt
            )

            Plan(
                refreshReminders = false,
                restoreAssignmentReminders = false,
                armAlarms = false,
                repairAlarms = true,
                immediateCheck = checkAllowed,
                checkSource = if (checkAllowed) {
                    AssignmentCheckSource.UNLOCK
                } else {
                    null
                }
            )
        }

        Event.IGNORED -> Plan(
            refreshReminders = false,
            restoreAssignmentReminders = false,
            armAlarms = false,
            repairAlarms = false,
            immediateCheck = false,
            checkSource = null
        )
    }

    /** `Intent.ACTION_BOOT_COMPLETED`. */
    const val ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"

    /** `Intent.ACTION_MY_PACKAGE_REPLACED`. */
    const val ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"

    /** `Intent.ACTION_TIME_CHANGED` (`TIME_SET`). */
    const val ACTION_TIME_CHANGED = "android.intent.action.TIME_SET"

    /** `Intent.ACTION_TIMEZONE_CHANGED`. */
    const val ACTION_TIMEZONE_CHANGED = "android.intent.action.TIMEZONE_CHANGED"

    /** `Intent.ACTION_USER_PRESENT`. */
    const val ACTION_USER_PRESENT = "android.intent.action.USER_PRESENT"

    /**
     * `AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`
     * (API 31). Строкой — значение стабильно, а константы может не быть
     * в SDK, на котором собирают проект.
     */
    const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
        "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
}
