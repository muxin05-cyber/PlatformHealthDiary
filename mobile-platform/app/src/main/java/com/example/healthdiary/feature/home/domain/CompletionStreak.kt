package com.example.healthdiary.feature.home.domain

import com.example.healthdiary.core.util.DateFormats

/**
 * Серия ежедневных прохождений: сколько дней подряд пациент
 * завершал хотя бы один опрос.
 *
 * Нужна карточке «Продолжайте заботиться о себе»: раньше она
 * показывала «Пройдено N из M» за сегодня, но это дублировало
 * раздел «Пройденные» и не говорило о регулярности. Серия —
 * понятная мотивационная метрика.
 *
 * Правила:
 *  • если сегодня опрос уже пройден — считаем от сегодняшнего дня;
 *  • если сегодня ещё нет, но вчера был — серия не считается
 *    прерванной, пока день не закончился: считаем от вчера;
 *  • иначе серия 0 (сегодня ещё можно начать новую);
 *  • дни без единого завершённого опроса разрывают серию.
 *
 * Функция чистая (только строки ISO и календарь), поэтому
 * проверяется JVM-тестом.
 */
object CompletionStreak {

    /**
     * @param completedDates ISO-даты (`yyyy-MM-dd`), в которые был
     *        завершён хотя бы один опрос
     * @param todayIso сегодняшняя дата в ISO
     * @return длина серии в днях (0 — серии нет)
     */
    fun days(completedDates: Set<String>, todayIso: String): Int {

        if (completedDates.isEmpty()) return 0

        var cursor = if (todayIso in completedDates) {
            todayIso
        } else {
            DateFormats.plusDaysIso(todayIso, -1)
        }

        var streak = 0

        /*
         * Ограничение от зацикливания на битых данных: серия
         * длиннее десяти лет в дневнике здоровья невозможна.
         */
        while (cursor in completedDates && streak < MAX_DAYS) {
            streak++
            cursor = DateFormats.plusDaysIso(cursor, -1)
        }

        return streak
    }

    private const val MAX_DAYS = 3650
}
