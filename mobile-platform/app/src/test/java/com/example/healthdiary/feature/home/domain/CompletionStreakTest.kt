package com.example.healthdiary.feature.home.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Серия ежедневных прохождений.
 *
 * Проверяются границы: сегодня, «вчера ещё не поздно», разрыв
 * серии и пустой журнал. Именно эти случаи определяют, показывать
 * ли «0 дней», «1 день» или длинную серию на Главной.
 */
class CompletionStreakTest {

    @Test
    fun `серия считается от сегодняшнего дня назад`() {

        assertEquals(
            3,
            CompletionStreak.days(
                completedDates = setOf(
                    "2026-11-08",
                    "2026-11-09",
                    "2026-11-10"
                ),
                todayIso = "2026-11-10"
            )
        )
    }

    @Test
    fun `если сегодня ещё не проходили - серия от вчера`() {

        assertEquals(
            2,
            CompletionStreak.days(
                completedDates = setOf("2026-11-08", "2026-11-09"),
                todayIso = "2026-11-10"
            )
        )
    }

    @Test
    fun `день без прохождения обрывает серию`() {

        assertEquals(
            2,
            CompletionStreak.days(
                completedDates = setOf(
                    "2026-11-06",
                    "2026-11-08",
                    "2026-11-09"
                ),
                todayIso = "2026-11-09"
            )
        )
    }

    @Test
    fun `пустой журнал - нулевая серия`() {

        assertEquals(
            0,
            CompletionStreak.days(
                completedDates = emptySet(),
                todayIso = "2026-11-10"
            )
        )
    }

    @Test
    fun `нет прохождений сегодня и вчера - нулевая серия`() {

        assertEquals(
            0,
            CompletionStreak.days(
                completedDates = setOf("2026-11-01"),
                todayIso = "2026-11-10"
            )
        )
    }
}
