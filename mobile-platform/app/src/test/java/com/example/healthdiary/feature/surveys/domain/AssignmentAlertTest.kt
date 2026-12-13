package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Уведомление о новом назначении по эмиссии наблюдателя (v258).
 *
 * Жалоба «уведомления о назначении не приходят; окно появляется только
 * после перезапуска» разбирается в двух местах: окно перезапускалось
 * без проверки в реальном времени (см. `MySurveysViewModel.startWatching`),
 * а системное уведомление мог показать только фоновый воркер — экран
 * помечал назначение «виденным» молча. Здесь проверяется правило:
 * эмиссия нового назначения → уведомление, а «виденным» назначение
 * становится только после реального показа.
 */
class AssignmentAlertTest {

    private fun item(
        id: String,
        assignedAt: String? = "2026-11-22T09:00:00Z",
        assignedByKind: String? = MySurveyItem.ASSIGNED_BY_CLINICIAN
    ) = MySurveyItem(
        id = id,
        templateId = id,
        publicId = 100001,
        title = "Опрос $id",
        description = null,
        category = "Самочувствие",
        authorName = null,
        access = MySurveyItem.ACCESS_CLOSED,
        active = true,
        status = "PENDING",
        questions = 5,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = assignedByKind,
        assignedAt = assignedAt
    )

    @Test
    fun `новое назначение из наблюдателя показывает уведомление`() {

        val shown = mutableListOf<List<MySurveyItem>>()
        val seen = mutableListOf<List<MySurveyItem>>()

        val alert = AssignmentAlert(
            notify = { items -> items.also { shown.add(it) } },
            markSeen = { items -> seen.add(items) }
        )

        val fresh = item("template-a")
        val outcome = alert.onEmission(fresh = listOf(fresh), all = listOf(fresh))

        assertEquals(1, shown.size)
        assertEquals(listOf(fresh), shown.single())
        assertEquals(listOf(fresh), outcome.shown)
        assertTrue(outcome.failed.isEmpty())

        /* После успешного показа назначение помечается виденным. */
        assertEquals(listOf(listOf(fresh)), seen)
    }

    @Test
    fun `без разрешения на уведомления назначение не помечается виденным`() {

        var seenCalled = false

        val alert = AssignmentAlert(
            /* Система отказала: ни одно уведомление не ушло. */
            notify = { emptyList() },
            markSeen = { seenCalled = true }
        )

        val fresh = item("template-a")
        val outcome = alert.onEmission(fresh = listOf(fresh), all = listOf(fresh))

        assertEquals(listOf(fresh), outcome.failed)
        assertTrue(outcome.shown.isEmpty())
        assertEquals(false, seenCalled)
    }

    @Test
    fun `без новых назначений просто фиксируется виденное`() {

        val seen = mutableListOf<List<MySurveyItem>>()

        val alert = AssignmentAlert(
            notify = { error("уведомление не должно показываться") },
            markSeen = { items -> seen.add(items) }
        )

        val all = listOf(item("template-a"))

        val outcome = alert.onEmission(fresh = emptyList(), all = all)

        assertTrue(outcome.isNothingToShow)
        assertEquals(listOf(all), seen)
    }

    @Test
    fun `своё добавление не уведомляется`() {

        /* Пациент сам добавил опрос — он только что видел подтверждение. */
        val own = item("own", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)
        val seen = mutableListOf<List<MySurveyItem>>()

        var notified = false

        val alert = AssignmentAlert(
            notify = { notified = true; emptyList() },
            markSeen = { items -> seen.add(items) }
        )

        alert.onEmission(fresh = listOf(own), all = listOf(own))

        assertEquals(false, notified)
        assertEquals(listOf(listOf(own)), seen)
    }

    @Test
    fun `частичный показ отмечает виденным и сообщает об отказе`() {

        /* Канал выключен посередине: часть уведомлений всё же ушла. */
        val first = item("first", assignedAt = "2026-11-22T10:00:00Z")
        val second = item("second", assignedAt = "2026-11-22T11:00:00Z")

        var markSeenCalled = false

        val alert = AssignmentAlert(
            notify = { items -> items.filter { it.id == "first" } },
            markSeen = { markSeenCalled = true }
        )

        val outcome = alert.onEmission(
            fresh = listOf(first, second),
            all = listOf(first, second)
        )

        assertEquals(listOf(first), outcome.shown)
        assertEquals(listOf(second), outcome.failed)
        assertEquals(true, markSeenCalled)
    }
}
