package com.example.healthdiary.core.notifications

import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Правила ежедневных напоминаний о необработанном назначении.
 *
 * Проверяется ровно то, что обещано пациенту: напоминания приходят
 * пять дней подряд, прекращаются после прохождения опроса, не
 * превращаются в дубли в шторке и не напоминают об удалённом опросе.
 */
class AssignmentReminderPlanTest {

    private fun item(
        id: String = "template-1",
        assignedAt: String? = "2026-11-01T10:00:00Z",
        status: String? = "PENDING",
        active: Boolean = true,
        runs: Int = 1
    ) = MySurveyItem(
        id = id,
        templateId = id,
        publicId = 111111,
        title = "Опросник тревожности",
        description = null,
        category = "Неврология",
        authorName = "Демо-врач",
        access = "closed",
        active = active,
        status = status,
        questions = 5,
        runs = runs,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
        assignedByDisplayName = "Петрова А.",
        assignedAt = assignedAt
    )

    // ── Пять дней ───────────────────────────────────────────────────

    @Test
    fun shouldRemind_coversExactlyFiveDays() {

        assertFalse(
            "исходное обнаружение — это уведомление о назначении, а не напоминание",
            AssignmentReminderPlan.shouldRemind(0)
        )

        val days = (1..AssignmentReminderPlan.MAX_DAYS)
            .filter(AssignmentReminderPlan::shouldRemind)

        assertEquals(5, AssignmentReminderPlan.MAX_DAYS)
        assertEquals(listOf(1, 2, 3, 4, 5), days)

        /* Шестой день — уже прекращаем, как и отрицательные значения. */
        assertFalse(AssignmentReminderPlan.shouldRemind(6))
        assertFalse(AssignmentReminderPlan.shouldRemind(99))
        assertFalse(AssignmentReminderPlan.shouldRemind(-1))
    }

    @Test
    fun nextDay_walksThroughTheChainAndStops() {

        assertEquals(2, AssignmentReminderPlan.nextDay(1))
        assertEquals(3, AssignmentReminderPlan.nextDay(2))
        assertEquals(4, AssignmentReminderPlan.nextDay(3))
        assertEquals(5, AssignmentReminderPlan.nextDay(4))

        /* После пятого дня цепочка прекращается. */
        assertNull(AssignmentReminderPlan.nextDay(5))
        assertNull(AssignmentReminderPlan.nextDay(6))
    }

    @Test
    fun chainIsFiveLinksLong() {

        var day: Int? = AssignmentReminderPlan.FIRST_DAY
        var links = 0

        while (day != null) {
            assertTrue(AssignmentReminderPlan.shouldRemind(day))
            links++
            check(links <= 100) { "цепочка не сходится" }
            day = AssignmentReminderPlan.nextDay(day)
        }

        assertEquals(AssignmentReminderPlan.MAX_DAYS, links)
    }

    @Test
    fun delayIsOneDay() {

        assertEquals(
            TimeUnit.HOURS.toMillis(24L),
            AssignmentReminderPlan.delayMs(1)
        )
        assertEquals(
            TimeUnit.HOURS.toMillis(24L),
            AssignmentReminderPlan.delayMs(5)
        )

        /* День вне диапазона — звена нет, и задержки тоже. */
        assertEquals(0L, AssignmentReminderPlan.delayMs(0))
        assertEquals(0L, AssignmentReminderPlan.delayMs(6))
    }

    // ── Когда прекращать ────────────────────────────────────────────

    @Test
    fun shouldStop_whenAssignmentDisappearedFromList() {

        /* Опрос удалён — напоминать не о чем. */
        assertTrue(AssignmentReminderPlan.shouldStop(null))
    }

    @Test
    fun shouldStop_whenSurveyIsCompleted() {

        assertTrue(
            AssignmentReminderPlan.shouldStop(
                item(status = "COMPLETED", active = false, runs = 1)
            )
        )

        /* Ответы сервера без status, но с завершённым прохождением. */
        assertTrue(
            AssignmentReminderPlan.shouldStop(
                item(status = null, active = false, runs = 1)
            )
        )
    }

    @Test
    fun keepsReminding_forAssignedButNotStartedSurvey() {

        /* Назначен, прохождение ещё не создано: runs = 0. */
        assertFalse(
            AssignmentReminderPlan.shouldStop(
                item(status = null, active = false, runs = 0)
            )
        )

        /* Прохождение создано и не завершено. */
        assertFalse(
            AssignmentReminderPlan.shouldStop(
                item(status = "PENDING", active = true, runs = 1)
            )
        )
    }

    // ── Идентификаторы: без дублей ──────────────────────────────────

    @Test
    fun notificationId_isStableForTheSameAssignment() {

        val key = AssignmentWatch.key(item())

        /*
         * Один id на все пять дней: повтор заменяет строку в шторке,
         * а не добавляет рядом вторую.
         */
        assertEquals(
            AssignmentReminderPlan.notificationId(key),
            AssignmentReminderPlan.notificationId(key)
        )
    }

    @Test
    fun notificationId_isInsideTheAssignmentRange() {

        listOf(
            "template-1|2026-11-01T10:00:00Z",
            "template-2|2026-11-02T10:00:00Z",
            "другой-опрос|2026-12-31T23:59:59Z",
            ""
        ).forEach { key ->
            val id = AssignmentReminderPlan.notificationId(key)
            assertTrue("id вне диапазона назначений: $id", id in 3000..3999)
        }
    }

    @Test
    fun notificationId_differsForRepeatedAssignment() {

        /* Опрос удалили и назначили снова — другой assignedAt, другой id. */
        assertNotEquals(
            AssignmentReminderPlan.notificationId("template-1|2026-11-01T10:00:00Z"),
            AssignmentReminderPlan.notificationId("template-1|2026-11-10T10:00:00Z")
        )
    }

    @Test
    fun uniqueWorkNames_areDistinctPerDayAndAssignment() {

        val names = AssignmentReminderPlan.uniqueWorkNames("template-1|2026-11-01T10:00:00Z")

        assertEquals(AssignmentReminderPlan.MAX_DAYS, names.size)
        assertEquals(names.size, names.toSet().size)

        /* Другое назначение — другие имена. */
        assertTrue(
            AssignmentReminderPlan.uniqueWorkNames("template-2|2026-11-01T10:00:00Z")
                .none { it in names }
        )
    }

    @Test
    fun reminderTitle_namesTheSurvey() {

        assertEquals(
            "Вам назначен опрос «Опросник тревожности»",
            AssignmentReminderPlan.reminderTitle("Опросник тревожности")
        )
    }
}
