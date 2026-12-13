package com.example.healthdiary.core.diagnostics

import java.util.concurrent.TimeUnit

/**
 * Планирование фоновой проверки назначений.
 *
 * Проверка «есть ли новое назначение» — обычный запрос `GET
 * api/surveys/mine`, push-уведомлений у проекта нет. Пока приложение
 * закрыто, разбудить его может только система, и делает она это
 * неохотно: периодическая задача WorkManager в Doze «плавает» на часы,
 * а на прошивках Huawei/Honor может не запускаться вовсе, если
 * приложению запрещён автозапуск.
 *
 * Поэтому проверку ставят три независимых механизма:
 *
 *  1. **WorkManager**, периодически, [INTERVAL_MINUTES] минут — системный
 *     минимум; задача сохраняется на диск и ждёт сети;
 *  2. **будильник AlarmManager** (`setExactAndAllowWhileIdle`,
 *     `RTC_WAKEUP`), тоже каждые 15 минут: в отличие от задачи
 *     WorkManager, он будит устройство даже в Doze, и получатель ставит
 *     одноразовую проверку;
 *  3. **старт приложения** — немедленная проверка, чтобы назначение,
 *     сделанное, пока пациент не открывал приложение, показалось сразу
 *     после открытия, а не через четверть часа;
 *  4. **ежедневный утренний будильник** в 08:00
 *     ([com.example.healthdiary.core.notifications.DailyMorningPlan]) —
 *     страховка на дни, когда оба частых механизма «промахнулись»:
 *     WorkManager отложен системой, а будильник потерялся в глубоком
 *     Doze.
 *
 * Про квоту Doze: `setExactAndAllowWhileIdle` система разрешает не чаще
 * одного раза в 9 минут, поэтому интервал в 15 минут безопасен — сам
 * будильник не попадает под ограничение и не переносится из-за него.
 * Переставляется же он после каждого срабатывания, поэтому длинная
 * пауза в Doze не удлиняет паузу между проверками.
 *
 * Здесь только чистые решения (что поставить, когда разбудили, надо ли
 * проверять сейчас): их поведение покрыто юнит-тестами
 * (`AssignmentCheckPlanTest`), а `AlarmManager` и WorkManager остаются
 * тонкой оболочкой.
 */
object AssignmentCheckPlan {

    /**
     * Интервал фоновой проверки.
     *
     * 15 минут — минимум периодических задач WorkManager; чаще система
     * не даст. До этой версии стояло 20 минут, и назначение врача могло
     * «не приходить» до получаса.
     */
    const val INTERVAL_MINUTES = 15L

    /** Тот же интервал в миллисекундах (вход `AlarmManager`). */
    val INTERVAL_MS: Long = TimeUnit.MINUTES.toMillis(INTERVAL_MINUTES)

    /** Что делать, когда сработал будильник проверки. */
    sealed interface AlarmAction {

        /**
         * Сети нет: немедленную проверку не ставим. Задача WorkManager с
         * ограничением «нужна сеть» всё равно ждёт подключения, а
         * повторные попытки без сети — это только разряд батареи и
         * записи об ошибках в диагностике.
         */
        data class ArmNext(val triggerAt: Long) : AlarmAction

        /** Сеть есть: поставить одноразовую проверку немедленно. */
        data object CheckNow : AlarmAction

        /** Проверять нечего и не для кого (нет аккаунта/сессии). */
        data object Cancel : AlarmAction
    }

    /**
     * Момент следующего срабатывания будильника.
     *
     * Никогда не возвращает прошедшее время: если системные часы
     * сдвинули назад, будильник в прошлом сработал бы сразу же, и
     * получился бы цикл «сработал — поставили в прошлое».
     */
    fun nextAlarmAt(
        now: Long,
        intervalMs: Long = INTERVAL_MS
    ): Long = now + intervalMs.coerceAtLeast(MIN_INTERVAL_MS)

    /**
     * Реакция получателя будильника.
     *
     * @param online есть ли сейчас сеть
     */
    fun onAlarm(
        now: Long,
        online: Boolean,
        intervalMs: Long = INTERVAL_MS
    ): AlarmAction = if (online) {
        AlarmAction.CheckNow
    } else {
        AlarmAction.ArmNext(nextAlarmAt(now, intervalMs))
    }

    /**
     * Ставить ли будильник вообще: без аккаунта и без серверной сессии
     * запрос `mine` вернёт `401`, и будильник только будил бы телефон.
     */
    fun plan(
        now: Long,
        hasAccount: Boolean,
        hasServerToken: Boolean,
        intervalMs: Long = INTERVAL_MS
    ): AlarmAction = if (hasAccount && hasServerToken) {
        AlarmAction.ArmNext(nextAlarmAt(now, intervalMs))
    } else {
        AlarmAction.Cancel
    }

    /**
     * Нижняя граница интервала: чаще раза в минуту будильник проверки не
     * нужен даже при ошибке в настройках — он разбудил бы устройство
     * ради того же самого запроса.
     */
    private const val MIN_INTERVAL_MS = 60_000L
}
