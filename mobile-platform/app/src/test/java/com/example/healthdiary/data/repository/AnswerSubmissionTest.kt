package com.example.healthdiary.data.repository

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сборка пакета ответов для отправки.
 *
 * Главный дефект, который здесь закреплён: пациент, вернувшийся назад и
 * изменивший ответ, оставлял в памяти ответы вопросов, которые новая
 * ветка уже не задаёт. Они уходили на сервер вместе с итоговым
 * набором — вопрос получал ответ, которого пациент на своём маршруте
 * не давал, прогресс опроса завышался, а врач видел противоречие
 * «переход ведёт мимо вопроса, но ответ на него есть».
 */
class AnswerSubmissionTest {

    private fun question(id: String, text: String = "Вопрос $id") =
        SurveyQuestionDto(
            surveyInstanceQuestionId = id,
            questionId = "q-$id",
            text = text,
            options = listOf("Да", "Нет"),
            type = "choice"
        )

    // ── Ответы только по маршруту ──────────────────────────────────

    @Test
    fun `ответы брошенной ветки на сервер не уходят`() {

        val questions = listOf(
            question("q1"),
            question("q2"), // задаётся только при ответе «Нет»
            question("q3")
        )

        // Пациент ответил «Нет» → q2, потом вернулся, ответил «Да» → q3.
        val answers = mapOf(
            "q1" to "Да",
            "q2" to "Нет",
            "q3" to "Да"
        )

        // Итоговый маршрут: q1 → q3.
        val route = AnswerSubmission.routeQuestionIds(questions, listOf(0, 2))

        assertEquals(listOf("q1", "q3"), route)

        val submitted = AnswerSubmission.onRoute(answers, route)

        assertEquals(mapOf("q1" to "Да", "q3" to "Да"), submitted)
        assertNull(submitted["q2"])
    }

    @Test
    fun `изменённый ответ заменяет прежний, а не добавляется вторым`() {

        val questions = listOf(question("q1"), question("q2"))

        val answers = linkedMapOf("q1" to "Да", "q2" to "Нет")
        // Пациент вернулся на q1 и ответил иначе: в карте одно значение.
        answers["q1"] = "Нет"

        val submitted = AnswerSubmission.onRoute(
            answers = answers,
            routeQuestionIds = AnswerSubmission.routeQuestionIds(questions, listOf(0, 1))
        )

        assertEquals(2, submitted.size)
        assertEquals("Нет", submitted["q1"])
    }

    @Test
    fun `порядок ответов - порядок маршрута, а не порядок ключей карты`() {

        val questions = listOf(question("q1"), question("q2"), question("q3"))

        // Ключи легли в другом порядке (например, после возврата назад).
        val answers = linkedMapOf(
            "q3" to "Да",
            "q1" to "Нет",
            "q2" to "Да"
        )

        val submitted = AnswerSubmission.onRoute(
            answers = answers,
            routeQuestionIds = listOf("q1", "q2", "q3")
        )

        assertEquals(listOf("q1", "q2", "q3"), submitted.keys.toList())
    }

    @Test
    fun `неизвестный маршрут не обнуляет ответы`() {

        val answers = mapOf("q1" to "Да")

        assertEquals(answers, AnswerSubmission.onRoute(answers, emptyList()))
    }

    @Test
    fun `индексы маршрута вне списка вопросов пропускаются`() {

        val questions = listOf(question("q1"))

        assertEquals(
            listOf("q1"),
            AnswerSubmission.routeQuestionIds(questions, listOf(0, 5, -1))
        )
    }

    // ── Время каждого ответа ───────────────────────────────────────

    @Test
    fun `в очередь пишется время своего ответа`() {

        val questions = listOf(question("q1"), question("q2"))

        val saved = AnswerSubmission.toSavedAnswers(
            questions = questions,
            answers = mapOf("q1" to "Да", "q2" to "Нет"),
            answeredAt = mapOf("q1" to 1_000L, "q2" to 2_000L),
            now = 9_000L
        )

        assertEquals(2, saved.size)
        assertEquals(1_000L, saved[0].answeredAt)
        assertEquals(2_000L, saved[1].answeredAt)
        assertEquals("Вопрос q1", saved[0].questionText)
    }

    @Test
    fun `ответ без известного времени получает момент завершения`() {

        val questions = listOf(question("q1"))

        val saved = AnswerSubmission.toSavedAnswers(
            questions = questions,
            answers = mapOf("q1" to "Да"),
            answeredAt = emptyMap(),
            now = 9_000L
        )

        assertEquals(9_000L, saved.single().answeredAt)
    }

    @Test
    fun `ответы вопросов, которых нет в прохождении, отбрасываются`() {

        val questions = listOf(question("q1"))

        val saved = AnswerSubmission.toSavedAnswers(
            questions = questions,
            answers = mapOf("q1" to "Да", "чужой-вопрос" to "Нет"),
            answeredAt = emptyMap(),
            now = 1L
        )

        assertEquals(listOf("q1"), saved.map { it.questionId })
    }

    @Test
    fun `частичное прохождение отправляет только пройденные вопросы`() {

        val questions = listOf(question("q1"), question("q2"), question("q3"))

        // Ветка закончилась после второго вопроса: q3 не задавали.
        val saved = AnswerSubmission.toSavedAnswers(
            questions = questions,
            answers = AnswerSubmission.onRoute(
                answers = mapOf("q1" to "Да", "q2" to "Нет"),
                routeQuestionIds = AnswerSubmission.routeQuestionIds(questions, listOf(0, 1))
            ),
            answeredAt = emptyMap(),
            now = 5L
        )

        assertEquals(listOf("q1", "q2"), saved.map { it.questionId })
        assertTrue(saved.none { it.questionId == "q3" })
    }
}
