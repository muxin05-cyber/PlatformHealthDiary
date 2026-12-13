package com.example.healthdiary.core.notifications

import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Ежедневный будильник «утреннее окно» фоновой проверки назначений.
 *
 * Зачем он нужен, если проверка и так идёт каждые 15 минут
 * ([com.example.healthdiary.core.diagnostics.AssignmentCheckPlan]).
 *
 * Практика показывает: «в некоторые дни уведомление не приходит». Среди
 * причин — не только Doze:
 *  - **периодическая задача WorkManager** после неудачных запусков и на
 *    «неактивном» приложении (App Standby bucket `restricted`/`rare`)
 *    откладывается на часы и сутки, а прошивки Huawei/Honor/Xiaomi
 *    могут не запускать её вовсе;
 *  - **15-минутный будильник** тоже может не дойти: точный
 *    `setExactAndAllowWhileIdle` расходует квоту «на 15 минут вперёд» и
 *    в глубоком Doze переносится, а неточный `setAndAllowWhileIdle`
 *    система вправе задержать на десятки минут;
 *  - пациент мог выключить оптимизацию не полностью, а частично
 *    («спящий режим» на One UI, «умный контроль» у Honor).
 *
 * Один ежедневный будильник на утро решает это иначе: он ставится
 * **раз в сутки** и попадает в утреннее окно, когда телефон гарантированно
 * просыпается (будильник пациента, снятие блокировки, начало дня), то
 * есть когда система уже вышла из глубокого Doze. Три механизма не
 * отменяют друг друга: если сработает хоть один, назначение покажется.
 *
 * Здесь только решение «когда»: момент ставит [DailyCheckAlarm], а
 * переставляет его получатель [MorningCheckReceiver] — сразу, не
 * дожидаясь результата проверки (иначе при отсутствии сети цепочка
 * оборвалась бы).
 */
object DailyMorningPlan {

    /** Час утреннего окна (локальное время устройства). */
    const val MORNING_HOUR = 8

    /** Минута утреннего окна. */
    const val MORNING_MINUTE = 0

    /**
     * Нижняя граница интервала между проверками при разблокировке
     * (`ACTION_USER_PRESENT`): сама разблокировка — не повод для
     * запроса, но и ждать полчаса нельзя.
     *
     * Совпадает с `AssignmentStartCheck.MIN_INTERVAL_MS`: «не чаще раза
     * в 5 минут» — одно правило на все автоматические проверки.
     */
    const val UNLOCK_INTERVAL_MS = 5L * 60L * 1000L

    /**
     * Момент следующего утреннего окна — **строго после** [now].
     *
     * Правила:
     *  - время всегда в будущем: будильник в прошлом сработал бы сразу
     *    и получился бы цикл «сработал — поставили в прошлое»;
     *  - ровно [MORNING_HOUR]:`MORNING_MINUTE` по часам устройства, а
     *    не «через 24 часа»: при переходе на летнее/зимнее время сутки
     *    бывают 23 и 25 часов, а окно должно остаться утром;
     *  - если сейчас ровно `08:00:00.000`, следующий — завтрашний:
     *    сегодняшний уже наступил, второй раз за день не будим.
     */
    fun nextMorningAt(
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Long {

        val calendar = Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, MORNING_HOUR)
            set(Calendar.MINUTE, MORNING_MINUTE)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (calendar.timeInMillis <= now) {
            /*
             * `add`, а не `+ 24 ч`: `add(DAY_OF_YEAR, 1)` сохраняет
             * календарный день и правильно переживает перевод часов.
             */
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }

        return calendar.timeInMillis
    }

    /**
     * Наступило ли утреннее окно для момента [now] (с точностью до
     * минуты): «сейчас 08:00–08:59».
     *
     * Нужно диагностике и тестам: «утренняя проверка не пришла» и
     * «сейчас ещё ночь» — разные диагнозы.
     */
    fun isMorningWindow(
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Boolean {

        val calendar = Calendar.getInstance(zone).apply {
            timeInMillis = now
        }

        return calendar.get(Calendar.HOUR_OF_DAY) == MORNING_HOUR
    }

    /**
     * Ставить ли утренний будильник.
     *
     * Тот же принцип, что у 15-минутного
     * ([com.example.healthdiary.core.diagnostics.AssignmentCheckPlan.plan]):
     * без аккаунта и серверной сессии запрос `mine` вернёт `401`, и
     * будить телефон каждое утро незачем.
     *
     * @return момент будильника либо `null` — ставить не нужно
     */
    fun plan(
        now: Long,
        hasAccount: Boolean,
        hasServerToken: Boolean,
        zone: TimeZone = TimeZone.getDefault()
    ): Long? = if (hasAccount && hasServerToken) {
        nextMorningAt(now, zone)
    } else {
        null
    }

    /**
     * Можно ли запустить проверку по разблокировке телефона
     * (`ACTION_USER_PRESENT`).
     *
     * Разблокировка случается десятки раз в день, а проверка — сетевой
     * запрос. Правило то же, что у проверки при старте приложения
     * (`AssignmentStartCheck`): не чаще [UNLOCK_INTERVAL_MS]. Часы
     * сдвинули назад — проверяем: иначе после смены времени проверок не
     * было бы до тех пор, пока время не догонит сохранённую отметку.
     *
     * @param lastCheckAt момент предыдущей автоматической проверки
     *        (0 — ещё не было)
     */
    fun unlockCheckAllowed(
        now: Long,
        lastCheckAt: Long,
        minIntervalMs: Long = UNLOCK_INTERVAL_MS
    ): Boolean {

        if (lastCheckAt <= 0L) return true

        if (now < lastCheckAt) return true

        return now - lastCheckAt >= minIntervalMs
    }

    /**
     * Потерян или просрочен ли уже поставленный будильник.
     *
     * AlarmManager не умеет рассказать, стоит ли будильник, поэтому
     * момент постановки хранится в prefs
     * (`PreferencesStore.assignmentAlarmAt` / `assignmentMorningAt`).
     * Правило простое:
     *  - момент в прошлом — будильник либо сработал, либо потерян:
     *    ставим заново;
     *  - момент в будущем — он уже стоит, переставлять нельзя.
     *
     * Второе правило критично для разблокировки телефона: экран
     * разблокируют десятки раз в день, и если переставлять исправный
     * 15-минутный будильник на «сейчас + 15 минут», отсчёт каждый раз
     * начинался бы с нуля и проверка не наступила бы никогда.
     *
     * @param storedAt записанный момент постановки (0 — не ставили)
     */
    fun isAlarmOverdue(
        storedAt: Long,
        now: Long
    ): Boolean = storedAt <= now

    /** Сколько осталось до утреннего окна — для диагностики и логов. */
    fun untilMorningLabel(
        now: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): String {
        val next = nextMorningAt(now, zone)

        val minutes = TimeUnit.MILLISECONDS.toMinutes(next - now).coerceAtLeast(0L)

        if (minutes < 60L) return "$minutes мин"

        val hours = minutes / 60L
        val restMinutes = minutes % 60L

        return if (restMinutes == 0L) "$hours ч" else "$hours ч $restMinutes мин"
    }
}
