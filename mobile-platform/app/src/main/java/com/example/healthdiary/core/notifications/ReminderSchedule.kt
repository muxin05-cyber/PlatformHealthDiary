package com.example.healthdiary.core.notifications

import java.util.Calendar

/**
 * Расчёт момента следующего напоминания.
 *
 * Используется Calendar, а не java.time: библиотека java.time
 * доступна только с API 26, а minSdk проекта — 24.
 *
 * Дни недели передаются в ISO-нумерации (1 — понедельник,
 * 7 — воскресенье), а Calendar нумерует с воскресенья — конверсия
 * делается внутри.
 *
 * Функция чистая (зависит только от аргументов и часового пояса
 * устройства), поэтому проверяется JVM-тестами.
 */
object ReminderSchedule {

    /**
     * @param days ISO-дни недели, в которые нужно напоминать
     * @return ближайший момент или null, если дни не выбраны
     */
    fun nextTriggerAt(
        now: Long,
        hour: Int,
        minute: Int,
        days: Set<Int>,
        /**
         * Допуск «время уже прошло». Пересборка расписания ровно в
         * 10:00:00.000 не должна переносить сегодняшний слот на
         * завтра: с допуском в несколько секунд он остаётся на
         * сегодня и срабатывает сразу.
         */
        toleranceMs: Long = 0L
    ): Long? {

        if (days.isEmpty()) return null

        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        /*
         * Время сегодня уже прошло — начинаем поиск со следующего дня.
         * Без допуска «ровно сейчас» считается прошедшим (прежнее
         * поведение); с допуском — остаётся на сегодня, чтобы
         * пересборка расписания в момент срабатывания не переносила
         * слот на завтра.
         */
        val alreadyPassed = if (toleranceMs > 0L) {
            calendar.timeInMillis < now - toleranceMs
        } else {
            calendar.timeInMillis <= now
        }

        if (alreadyPassed) {
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }

        // Ищем ближайший день из выбранных (не дольше недели).
        repeat(DAYS_IN_WEEK) {

            if (calendar.get(Calendar.DAY_OF_WEEK).toIsoDay() in days) {
                return calendar.timeInMillis
            }

            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }

        return null
    }

    /**
     * Входит ли день переданного момента в выбранные дни недели.
     *
     * Проверка нужна на срабатывании будильника: настройки могли
     * измениться уже после того, как будильник был поставлен, а
     * неточный будильник система вправе сдвинуть на несколько часов —
     * вплоть до следующего дня. Тогда напоминание за «вчерашний»
     * день показывать нельзя.
     *
     * Функция чистая (зависит только от аргументов и часового пояса
     * устройства), поэтому проверяется JVM-тестом.
     *
     * @param days ISO-дни недели (1 — понедельник, 7 — воскресенье)
     */
    fun isScheduledDay(
        now: Long,
        days: Set<Int>
    ): Boolean {

        if (days.isEmpty()) return false

        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
        }

        return calendar.get(Calendar.DAY_OF_WEEK).toIsoDay() in days
    }

    /**
     * Момент сегодняшнего напоминания на указанное время.
     *
     * Не зависит от того, прошло ли время: нужен резервной проверке,
     * которая решает «напоминание на сегодня уже наступило и ещё
     * актуально?». Чистая функция, проверяется JVM-тестом.
     */
    fun triggerAtToday(
        now: Long,
        hour: Int,
        minute: Int
    ): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /**
     * Пора ли показать напоминание на это время: оно уже наступило,
     * но прошло не больше [windowMs].
     *
     * Резервная проверка (`ReminderDeliveryWorker`) запускается редко
     * и может опоздать. Слишком старое напоминание показывать нельзя:
     * «пора пройти опрос» в конце дня, когда опрос уже просрочен, —
     * это шум, а не помощь. Чистая функция, проверяется JVM-тестом.
     */
    fun isDueNow(
        now: Long,
        hour: Int,
        minute: Int,
        windowMs: Long
    ): Boolean {

        if (windowMs <= 0L) return false

        val trigger = triggerAtToday(now, hour, minute)

        return now >= trigger && now - trigger <= windowMs
    }

    fun parseTime(time: String): Pair<Int, Int>? {        val parts = time.split(":")

        if (parts.size != 2) return null

        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null

        if (hour !in 0..23 || minute !in 0..59) return null

        return hour to minute
    }

    fun formatTime(hour: Int, minute: Int): String =
        "%02d:%02d".format(hour, minute)

    private fun Int.toIsoDay(): Int = when (this) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        else -> 7
    }

    private const val DAYS_IN_WEEK = 7
}
