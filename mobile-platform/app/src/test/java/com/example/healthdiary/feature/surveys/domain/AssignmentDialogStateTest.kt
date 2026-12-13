package com.example.healthdiary.feature.surveys.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Окно «Вам назначен опрос»: сводка → «Подробнее» → добавить/отклонить.
 *
 * Если окно и очередь хранить двумя независимыми флагами экрана, легко
 * потерять очередь (после «Подробнее» следующее назначение не
 * показывалось) или сбросить открытый шаг тихой проверкой списка.
 * Здесь проверяются именно переходы.
 */
class AssignmentDialogStateTest {

    private fun item(
        id: String,
        templateId: String? = null,
        assignedAt: String? = null
    ) = MySurveyItem(
        id = id,
        templateId = templateId ?: id,
        publicId = 100001,
        title = "Опрос $id",
        description = null,
        category = "Самочувствие",
        authorName = null,
        access = MySurveyItem.ACCESS_PUBLIC,
        active = true,
        status = "PENDING",
        questions = 5,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedAt = assignedAt
    )

    @Test
    fun `окно закрыто по умолчанию`() {
        val state = AssignmentDialogState()

        assertFalse(state.isOpen)
        assertNull(state.item)
        assertFalse(state.showsDetails)
    }

    @Test
    fun `подробнее открывает второй шаг по текущему назначению`() {
        val state = AssignmentDialogState().open(listOf(item("a"), item("b")))

        assertEquals("a", state.item?.id)

        val details = state.showDetails()

        assertTrue(details.showsDetails)
        assertTrue(details.isOpen)
        assertEquals("a", details.item?.id)
    }

    @Test
    fun `назад из подробностей возвращает к сводке`() {
        val details = AssignmentDialogState()
            .open(listOf(item("a")))
            .showDetails()

        val summary = details.backToSummary()

        assertFalse(summary.showsDetails)
        assertEquals("a", summary.item?.id)

        /* Назад в сводке — не действие: состояние не меняется. */
        assertSame(summary, summary.backToSummary())
    }

    @Test
    fun `подробнее без назначения ничего не делает`() {
        val empty = AssignmentDialogState()

        assertSame(empty, empty.showDetails())
    }

    @Test
    fun `добавить в мои опросы закрывает текущее и показывает следующее`() {
        val state = AssignmentDialogState()
            .open(listOf(item("a"), item("b"), item("c")))
            .showDetails()

        /* «Добавить» = закрыть текущее назначение. */
        val next = state.closeCurrent()

        assertEquals("b", next.item?.id)
        assertFalse("новое назначение начинается со сводки", next.showsDetails)

        val last = next.closeCurrent().closeCurrent()

        assertFalse(last.isOpen)
        assertNull(last.item)
    }

    @Test
    fun `отклонить закрывает окно и очередь двигается дальше`() {
        /* «Отклонить» и «Позже» одинаково снимают назначение с показа. */
        val state = AssignmentDialogState().open(listOf(item("a"), item("b")))

        val afterDecline = state.remove(AssignmentWatch.key(item("a")))

        assertEquals("b", afterDecline.item?.id)
        assertFalse(afterDecline.showsDetails)

        assertEquals(
            0,
            afterDecline.remove(AssignmentWatch.key(item("b"))).queue.size
        )
    }

    @Test
    fun `закрытие окна целиком очищает очередь`() {
        val state = AssignmentDialogState()
            .open(listOf(item("a")))
            .showDetails()
            .closeAll()

        assertFalse(state.isOpen)
        assertFalse(state.showsDetails)
    }

    @Test
    fun `тихая проверка не сбрасывает открытые подробности`() {
        /*
         * Проверка назначений идёт раз в минуту. Если пациент в этот
         * момент читает «Подробнее», окно не должно вернуться к сводке
         * или закрыться.
         */
        val state = AssignmentDialogState()
            .open(listOf(item("a"), item("b")))
            .showDetails()

        val synced = state.sync(listOf(item("a"), item("b")))

        assertTrue(synced.showsDetails)
        assertEquals("a", synced.item?.id)
        assertEquals(2, synced.queue.size)
    }

    @Test
    fun `тихая проверка без назначений закрывает окно`() {
        val state = AssignmentDialogState().open(listOf(item("a")))

        val synced = state.sync(emptyList())

        assertFalse(synced.isOpen)
    }

    @Test
    fun `новое назначение вместо обработанного показывается со сводки`() {
        val state = AssignmentDialogState()
            .open(listOf(item("a")))
            .showDetails()

        val synced = state.sync(listOf(item("b")))

        assertEquals("b", synced.item?.id)
        assertFalse(synced.showsDetails)
    }

    @Test
    fun `закрытие одного назначения не снимает шаг у другого`() {
        val state = AssignmentDialogState().open(listOf(item("a")))

        val afterOther = state.remove(AssignmentWatch.key(item("b")))

        assertEquals("a", afterOther.item?.id)
        assertFalse(afterOther.showsDetails)
    }
}
