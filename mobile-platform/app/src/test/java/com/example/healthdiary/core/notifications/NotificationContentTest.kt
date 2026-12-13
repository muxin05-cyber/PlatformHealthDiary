package com.example.healthdiary.core.notifications

import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Заголовок и текст уведомлений.
 *
 * Уведомление без заголовка или без текста часы показывают пустой
 * строкой, а часть прошивок не показывает вовсе — поэтому проверяется
 * не «строка есть», а «строка не пустая» для всех вариантов, включая
 * опрос без названия и назначение без подробностей.
 */
class NotificationContentTest {

    private fun item(
        title: String = "Опросник тревожности",
        questions: Int = 0,
        assignedAt: String? = null,
        assignedByKind: String? = MySurveyItem.ASSIGNED_BY_CLINICIAN
    ) = MySurveyItem(
        id = "template",
        templateId = "template",
        publicId = 100001,
        title = title,
        description = null,
        category = "Самочувствие",
        authorName = null,
        access = MySurveyItem.ACCESS_CLOSED,
        active = true,
        status = "PENDING",
        questions = questions,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = assignedByKind,
        assignedAt = assignedAt
    )

    // ── Напоминание «пора пройти опрос» ─────────────────────────────

    @Test
    fun `у напоминания непустые заголовок и текст`() {
        val content = SurveyReminderNotifier.content()

        assertTrue(content.title.isNotBlank())
        assertTrue(content.text.isNotBlank())
    }

    // ── Назначение опроса ───────────────────────────────────────────

    @Test
    fun `заголовок назначения содержит название опроса`() {
        val content = NewAssignmentNotifier.content(item())

        assertTrue(content.title.contains("Опросник тревожности"))
        assertTrue(content.title.isNotBlank())
        assertTrue(content.text.isNotBlank())
    }

    @Test
    fun `опрос без названия не даёт пустой заголовок`() {
        val content = NewAssignmentNotifier.content(item(title = "   "))

        assertTrue(content.title.isNotBlank())
        assertFalse(content.title.contains("«»"))
    }

    @Test
    fun `ежедневное напоминание объясняет, что опрос не пройден`() {
        val first = NewAssignmentNotifier.content(item(), reminderDay = 0)
        val later = NewAssignmentNotifier.content(item(), reminderDay = 2)

        assertFalse(first.text.contains("не пройден"))
        assertTrue(later.text.contains("не пройден"))
        assertTrue(later.text.isNotBlank())
    }

    @Test
    fun `подробности назначения попадают в текст`() {
        val content = NewAssignmentNotifier.content(
            item(questions = 7, assignedAt = "2026-11-22T09:00:00Z")
        )

        assertTrue(content.text.contains("7"))
        assertTrue(content.text.isNotBlank())
    }

    @Test
    fun `назначение без подробностей всё равно с текстом`() {
        val content = NewAssignmentNotifier.content(
            item(title = "Опрос", assignedByKind = null)
        )

        assertTrue(content.text.isNotBlank())
        assertTrue(content.title.isNotBlank())
    }
}
