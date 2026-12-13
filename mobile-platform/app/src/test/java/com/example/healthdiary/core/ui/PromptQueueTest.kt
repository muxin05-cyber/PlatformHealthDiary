package com.example.healthdiary.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тесты очереди всплывающих окон.
 *
 * Проверяют то, из-за чего окна накладывались друг на друга: за один
 * раз показывается ровно одно окно, порядок задан приоритетом, а
 * отработанное окно не возвращается.
 */
class PromptQueueTest {

    @Test
    fun `пустая очередь ничего не показывает`() {

        val queue = PromptQueue()

        assertNull(queue.next())
        assertTrue(queue.isIdle)

        /* Занимать слот нечем — очередь остаётся пустой. */
        assertEquals(PromptQueue(), queue.advance())
    }

    @Test
    fun `порядок приоритетов - онбординг, код, будильники, согласие врача, назначение, напоминание`() {

        assertEquals(
            listOf(
                AppPrompt.ONBOARDING,
                AppPrompt.SECURITY_CODE,
                AppPrompt.EXACT_ALARM,
                AppPrompt.DOCTOR_REQUEST,
                AppPrompt.NEW_ASSIGNMENT,
                AppPrompt.SURVEY_REMINDER
            ),
            AppPrompt.byPriority
        )
    }

    @Test
    fun `окна показываются в порядке приоритета независимо от порядка заявок`() {

        /*
         * Заявляем в обратном порядке: назначение пришло раньше, чем
         * приложение успело предложить код-пароль.
         */
        var queue = PromptQueue()
            .offer(AppPrompt.SURVEY_REMINDER)
            .offer(AppPrompt.NEW_ASSIGNMENT)
            .offer(AppPrompt.DOCTOR_REQUEST)
            .offer(AppPrompt.EXACT_ALARM)
            .offer(AppPrompt.SECURITY_CODE)
            .offer(AppPrompt.ONBOARDING)

        val shown = mutableListOf<AppPrompt>()

        repeat(AppPrompt.byPriority.size) {
            queue = queue.advance()
            val current = queue.active ?: return@repeat
            shown += current
            queue = queue.dismiss(current).advance()
        }

        assertEquals(AppPrompt.byPriority, shown)
    }

    @Test
    fun `новое окно не появляется поверх открытого`() {

        var queue = PromptQueue()
            .offer(AppPrompt.SECURITY_CODE)
            .advance()

        assertEquals(AppPrompt.SECURITY_CODE, queue.active)

        /*
         * Пока открыт мастер код-пароля, «Вам назначен опрос» с более
         * высоким приоритетом не встаёт: он ждёт в очереди.
         */
        queue = queue.offer(AppPrompt.NEW_ASSIGNMENT).advance()

        assertEquals(AppPrompt.SECURITY_CODE, queue.next())
        assertEquals(AppPrompt.SECURITY_CODE, queue.active)
        assertTrue(AppPrompt.NEW_ASSIGNMENT in queue.pending)
    }

    @Test
    fun `после закрытия предыдущего показывается следующее`() {

        var queue = PromptQueue()
            .offer(AppPrompt.SECURITY_CODE)
            .offer(AppPrompt.NEW_ASSIGNMENT)
            .advance()

        assertEquals(AppPrompt.SECURITY_CODE, queue.next())

        queue = queue.close(AppPrompt.SECURITY_CODE).advance()

        assertEquals(AppPrompt.NEW_ASSIGNMENT, queue.next())
        assertEquals(AppPrompt.NEW_ASSIGNMENT, queue.active)
    }

    @Test
    fun `отработанное окно больше не показывается`() {

        var queue = PromptQueue()
            .offer(AppPrompt.SECURITY_CODE)
            .advance()
            .dismiss(AppPrompt.SECURITY_CODE)

        assertNull(queue.next())

        /* Условие снова стало верным — окно всё равно не возвращается. */
        queue = queue.offer(AppPrompt.SECURITY_CODE).advance()

        assertNull(queue.next())
        assertTrue(AppPrompt.SECURITY_CODE in queue.handled)
    }

    @Test
    fun `закрытое окно можно заявить заново - например следующее назначение`() {

        var queue = PromptQueue()
            .offer(AppPrompt.NEW_ASSIGNMENT)
            .advance()
            .close(AppPrompt.NEW_ASSIGNMENT)

        assertNull(queue.next())

        queue = queue.offer(AppPrompt.NEW_ASSIGNMENT).advance()

        assertEquals(AppPrompt.NEW_ASSIGNMENT, queue.next())
    }

    @Test
    fun `повторная заявка того же окна не создаёт второго`() {

        val queue = PromptQueue()
            .offer(AppPrompt.EXACT_ALARM)
            .offer(AppPrompt.EXACT_ALARM)

        assertEquals(setOf(AppPrompt.EXACT_ALARM), queue.pending)

        /* Окно уже показывается — заявка по-прежнему ничего не меняет. */
        assertEquals(queue, queue.offer(AppPrompt.EXACT_ALARM))
    }

    @Test
    fun `снятие заявки не закрывает открытое окно`() {

        var queue = PromptQueue()
            .offer(AppPrompt.SECURITY_CODE)
            .advance()

        /*
         * Мастер код-пароля установил код: условие «предложить код»
         * стало ложным, но сам мастер ещё доигрывает шаг с отпечатком.
         */
        queue = queue.withdraw(AppPrompt.SECURITY_CODE)

        assertEquals(AppPrompt.SECURITY_CODE, queue.next())
    }

    @Test
    fun `снятие заявки убирает окно из очереди`() {

        val queue = PromptQueue()
            .offer(AppPrompt.EXACT_ALARM)
            .withdraw(AppPrompt.EXACT_ALARM)

        assertNull(queue.next())
        assertTrue(queue.pending.isEmpty())
    }

    @Test
    fun `очередь неизменяемая - каждый шаг возвращает новое состояние`() {

        val empty = PromptQueue()

        val offered = empty.offer(AppPrompt.NEW_ASSIGNMENT)

        /* Исходная очередь не изменилась: так её можно держать в состоянии Compose. */
        assertSame(empty, empty.withdraw(AppPrompt.NEW_ASSIGNMENT))
        assertTrue(empty.pending.isEmpty())
        assertEquals(setOf(AppPrompt.NEW_ASSIGNMENT), offered.pending)
    }

    // ── Порядок окон «Моих опросов» (v259) ──────────────────────────

    /**
     * «Вам назначен опрос» → «Врач рекомендует 09:00», а не наоборот.
     *
     * Раньше рекомендация времени всплывала первой: назначение ещё
     * висело в очереди, а вопрос про время уже занимал слот.
     */
    @Test
    fun `назначение показывается раньше вопроса о напоминании`() {

        var queue = PromptQueue()

        mySurveysPrompts(hasAssignment = true, hasReminder = true)
            .forEach { prompt -> queue = queue.offer(prompt) }

        queue = queue.advance()

        assertEquals(AppPrompt.NEW_ASSIGNMENT, queue.next())

        /* Назначение приняли — очередь свободна. */
        queue = queue.close(AppPrompt.NEW_ASSIGNMENT)

        mySurveysPrompts(hasAssignment = false, hasReminder = true)
            .forEach { prompt -> queue = queue.offer(prompt) }

        queue = queue.advance()

        assertEquals(AppPrompt.SURVEY_REMINDER, queue.next())
    }

    /**
     * Требование v259: пока есть непоказанное назначение, вопрос о
     * рекомендованном времени не заявляется вообще — ни первым, ни
     * вторым. Иначе после закрытия назначения он всплывал бы сразу, ещё
     * до того, как пациент увидел опрос.
     */
    @Test
    fun `пока назначение не принято, вопрос о напоминании не заявляется`() {

        assertEquals(
            listOf(AppPrompt.NEW_ASSIGNMENT),
            mySurveysPrompts(hasAssignment = true, hasReminder = true)
        )
    }

    @Test
    fun `вопрос о напоминании заявляется без назначения`() {

        assertEquals(
            listOf(AppPrompt.SURVEY_REMINDER),
            mySurveysPrompts(hasAssignment = false, hasReminder = true)
        )
    }

    @Test
    fun `без назначения и без вопроса очередь вкладки пуста`() {

        assertTrue(
            mySurveysPrompts(hasAssignment = false, hasReminder = false).isEmpty()
        )
    }

    @Test
    fun `снятое назначение не тянет за собой вопрос о напоминании`() {

        var queue = PromptQueue()

        mySurveysPrompts(hasAssignment = true, hasReminder = true)
            .forEach { prompt -> queue = queue.offer(prompt) }

        queue = queue.advance()

        /* «Позже»: назначение снято с показа, вопрос о времени не заявлен. */
        queue = queue.close(AppPrompt.NEW_ASSIGNMENT)

        assertNull(queue.next())
        assertTrue(AppPrompt.SURVEY_REMINDER !in queue.pending)
    }
}
