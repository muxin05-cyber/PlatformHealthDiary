package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.data.remote.dto.AssignedByDto
import com.example.healthdiary.data.remote.dto.MySurveyItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Новые назначения»: ключи, сравнение со «виденным» и очередь диалога.
 *
 * Проверяется именно то, от чего зависит поведение уведомлений: не
 * показывать одно назначение дважды, показать новое назначение того же
 * опроса (после удаления и повторного назначения) и не считать новые
 * все опросы разом у старого сервера.
 */
class AssignmentWatchTest {

    private fun item(
        id: String,
        templateId: String? = null,
        assignedAt: String? = null,
        assignedByKind: String? = null
    ) = MySurveyItem(
        id = id,
        templateId = templateId,
        publicId = 111111,
        title = "Опрос",
        description = null,
        category = "Неврология",
        authorName = "Врач",
        access = "closed",
        active = true,
        status = "PENDING",
        questions = 3,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = assignedByKind,
        assignedAt = assignedAt
    )

    @Test
    fun key_prefersTemplateIdAndKeepsAssignedAt() {

        val fresh = item(
            id = "template-a",
            templateId = "template-a",
            assignedAt = "2026-11-05T10:00:00Z"
        )

        assertEquals("template-a|2026-11-05T10:00:00Z", AssignmentWatch.key(fresh))
    }

    @Test
    fun key_fallsBackToIdForOldServer() {

        /* v179 и раньше: templateId нет, ключ строится по id опроса. */
        assertEquals("template-a|", AssignmentWatch.key(item(id = "template-a")))
    }

    @Test
    fun keys_isAStableSet() {

        assertEquals(
            setOf("a|2026-11-05T10:00:00Z", "b|"),
            AssignmentWatch.keys(
                listOf(
                    item(id = "a", assignedAt = "2026-11-05T10:00:00Z"),
                    item(id = "b")
                )
            )
        )
    }

    @Test
    fun fresh_returnsOnlyUnseenAssignments() {

        val known = item(id = "known", assignedAt = "2026-11-01T10:00:00Z")
        val unknown = item(id = "unknown", assignedAt = "2026-11-05T10:00:00Z")

        val fresh = AssignmentWatch.fresh(
            seen = setOf(AssignmentWatch.key(known)),
            items = listOf(known, unknown)
        )

        assertEquals(listOf("unknown"), fresh.map { it.id })
    }

    @Test
    fun fresh_treatsNewAssignedAtOfTheSameSurveyAsNew() {

        /*
         * Пациент удалил опрос и врач назначил его снова: шаблон тот же,
         * момент назначения другой — это новое назначение.
         */
        val reassigned = item(id = "template-a", assignedAt = "2026-11-10T10:00:00Z")

        val fresh = AssignmentWatch.fresh(
            seen = setOf("template-a|2026-11-01T10:00:00Z"),
            items = listOf(reassigned)
        )

        assertEquals(1, fresh.size)
    }

    @Test
    fun fresh_isEmptyWhenAssignedAtUnknown() {

        /*
         * Старый сервер момента назначения не отдаёт. Ключ «id|» стабилен,
         * поэтому после первого запоминания новых назначений нет — иначе
         * весь список каждый раз всплывал бы заново.
         */
        val seen = AssignmentWatch.keys(listOf(item(id = "a")))

        assertTrue(AssignmentWatch.fresh(seen, listOf(item(id = "a"))).isEmpty())
    }

    @Test
    fun fresh_keepsServerOrder() {

        val first = item(id = "first", assignedAt = "2026-11-01T10:00:00Z")
        val second = item(id = "second", assignedAt = "2026-11-05T10:00:00Z")

        val fresh = AssignmentWatch.fresh(emptySet(), listOf(first, second))

        assertEquals(listOf("first", "second"), fresh.map { it.id })
    }

    @Test
    fun pending_returnsQueuedDialogsNewestFirst() {

        val older = item(id = "older", assignedAt = "2026-11-01T10:00:00Z")
        val newer = item(id = "newer", assignedAt = "2026-11-05T10:00:00Z")
        val other = item(id = "other", assignedAt = "2026-11-03T10:00:00Z")

        val pending = AssignmentWatch.pending(
            pendingKeys = setOf(
                AssignmentWatch.key(older),
                AssignmentWatch.key(newer)
            ),
            items = listOf(older, other, newer)
        )

        assertEquals(listOf("newer", "older"), pending.map { it.id })
    }

    @Test
    fun pending_isEmptyWithoutQueue() {

        assertTrue(AssignmentWatch.pending(emptySet(), listOf(item(id = "a"))).isEmpty())
    }

    @Test
    fun newestFirst_sortsByAssignedAt() {

        val items = listOf(
            item(id = "middle", assignedAt = "2026-11-03T10:00:00Z"),
            item(id = "oldest", assignedAt = "2026-11-01T10:00:00Z"),
            item(id = "newest", assignedAt = "2026-11-05T10:00:00Z"),
            item(id = "unknown")
        )

        assertEquals(
            listOf("newest", "middle", "oldest", "unknown"),
            AssignmentWatch.newestFirst(items).map { it.id }
        )
    }

    // ── Один опрос — одно окно (v258) ───────────────────────────────

    @Test
    fun distinctByTemplate_keepsOneDialogPerSurvey() {

        /*
         * Ключ очереди — «шаблон + assignedAt», поэтому переотправка
         * назначения давала второе окно об том же опросе: пациент
         * читал это как «назначили дважды».
         */
        val first = item(
            id = "template-a",
            assignedAt = "2026-11-22T09:00:00Z"
        )
        val resend = item(
            id = "template-a",
            assignedAt = "2026-11-22T10:00:00Z"
        )
        val other = item(
            id = "template-b",
            assignedAt = "2026-11-22T11:00:00Z"
        )

        val distinct = AssignmentWatch.distinctByTemplate(
            listOf(resend, first, other)
        )

        assertEquals(listOf(resend, other), distinct)
    }

    @Test
    fun distinctByTemplate_fallsBackToIdForOldServer() {

        /* Старый сервер: templateId нет, ключ шаблона — id опроса. */
        val a = item(id = "a")
        val b = item(id = "b")

        assertEquals(2, AssignmentWatch.distinctByTemplate(listOf(a, b)).size)
        assertEquals(1, AssignmentWatch.distinctByTemplate(listOf(a, a)).size)
    }

    @Test
    fun pending_deduplicatesOneSurvey() {

        val older = item(id = "template-a", assignedAt = "2026-11-22T09:00:00Z")
        val newer = item(id = "template-a", assignedAt = "2026-11-22T10:00:00Z")

        val pending = AssignmentWatch.pending(
            pendingKeys = setOf(
                AssignmentWatch.key(older),
                AssignmentWatch.key(newer)
            ),
            items = listOf(older, newer)
        )

        assertEquals(listOf("template-a"), pending.map { it.id })
        assertEquals(newer.assignedAt, pending.single().assignedAt)
    }

    @Test
    fun shouldNotify_skipsOnlySelfAddedSurveys() {

        /* Врач назначил — это новость для пациента. */
        assertTrue(
            AssignmentWatch.shouldNotify(
                item(id = "1", assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN)
            )
        )

        /* Пациент добавил себе сам — он только что это сделал. */
        assertFalse(
            AssignmentWatch.shouldNotify(
                item(id = "2", assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT)
            )
        )

        /* Автор неизвестен (старые строки) — сообщаем. */
        assertTrue(
            AssignmentWatch.shouldNotify(
                item(id = "3", assignedByKind = MySurveyItem.ASSIGNED_BY_SYSTEM)
            )
        )

        /* Старый сервер поля не присылает — тоже сообщаем. */
        assertTrue(AssignmentWatch.shouldNotify(item(id = "4")))
    }

    @Test
    fun toItem_carriesAssignedByAndDates() {

        /* Gson-совместимость: поля необязательные, старый ответ без них
           не ломается, а новый — разбирается в подписи. */
        val dto = MySurveyItemDto(
            id = "template-a",
            templateId = "template-a",
            title = "Демо: сон",
            assignedBy = AssignedByDto(kind = "clinician", displayName = "Петрова А."),
            firstPassedAt = "2026-11-05T12:00:00Z",
            assignedAt = "2026-11-01T10:00:00Z"
        )

        val model = dto.toItem()

        assertEquals("clinician", model.assignedByKind)
        assertEquals("Петрова А.", model.assignedByDisplayName)
        assertEquals("2026-11-05T12:00:00Z", model.firstPassedAt)
        assertEquals("2026-11-01T10:00:00Z", model.assignedAt)

        val oldServer = MySurveyItemDto(id = "old", title = "Старый").toItem()

        assertEquals(null, oldServer.assignedByKind)
        assertFalse(
            SurveyFormatting.assignedByLabel(oldServer).isNotEmpty()
        )
    }
}
