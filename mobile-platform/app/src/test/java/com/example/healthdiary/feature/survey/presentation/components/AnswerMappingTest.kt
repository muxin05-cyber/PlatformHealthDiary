package com.example.healthdiary.feature.survey.presentation.components

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Маппинг ответа в строку для сервера (MOB-01).
 *
 * Проверяются именно те места, где ответ мог уехать не тем, чем его
 * выбрал пациент:
 *  • порядок вариантов множественного выбора не должен зависеть от
 *    порядка нажатий (иначе один и тот же набор даёт разные строки);
 *  • одиночный выбор не должен принимать подпись, которой в вопросе
 *    уже нет (черновик прежней версии вопроса);
 *  • число принимается только конечное, а шкала Лайкерта с готовыми
 *    баллами отдаёт балл, а не подпись.
 */
class AnswerMappingTest {

    private fun question(
        type: String,
        options: List<String> = emptyList(),
        id: String = "siq-1"
    ) = SurveyQuestionDto(
        surveyInstanceQuestionId = id,
        questionId = "q-$id",
        text = "Вопрос",
        options = options,
        type = type
    )

    // ── Множественный выбор ────────────────────────────────────────

    @Test
    fun `порядок отметок не зависит от порядка нажатий`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух", "Сон"))

        // Пациент нажал «Сон», потом «Зрение».
        val first = listOf("Сон", "Зрение")

        // Тот же набор, но нажали в другом порядке.
        val second = listOf("Зрение", "Сон")

        assertEquals(
            "Зрение; Сон",
            multiple.answerFrom(selectedAnswer = null, selectedOptions = first)
        )
        assertEquals(
            multiple.answerFrom(selectedAnswer = null, selectedOptions = first),
            multiple.answerFrom(selectedAnswer = null, selectedOptions = second)
        )
    }

    @Test
    fun `повторная отметка варианта не дублирует его в ответе`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух", "Сон"))

        assertEquals(
            "Слух",
            multiple.answerFrom(
                selectedAnswer = null,
                selectedOptions = listOf("Слух", "Слух", " Слух ")
            )
        )
    }

    @Test
    fun `варианты, которых нет в вопросе, в ответ не попадают`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух"))

        assertNull(
            multiple.answerFrom(
                selectedAnswer = null,
                selectedOptions = listOf("Вкус", "Обоняние")
            )
        )

        assertEquals(
            "Слух",
            multiple.answerFrom(
                selectedAnswer = null,
                selectedOptions = listOf("Вкус", "Слух")
            )
        )
    }

    @Test
    fun `пустые отметки не считаются ответом`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух"))

        assertNull(multiple.answerFrom(selectedAnswer = null, selectedOptions = emptyList()))
        assertNull(multiple.answerFrom(selectedAnswer = null, selectedOptions = listOf("  ")))
        assertFalse(multiple.isAnswerReady(selectedAnswer = null, selectedOptions = listOf("")))
    }

    @Test
    fun `черновик множественного выбора читается обратно тем же набором`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух", "Сон"))

        val stored = multiple.answerFrom(
            selectedAnswer = null,
            selectedOptions = listOf("Сон", "Зрение")
        )

        assertEquals("Зрение; Сон", stored)
        assertEquals(listOf("Зрение", "Сон"), multiple.selectedOptionsIn(stored))

        // Вопрос множественного выбора не показывает одиночную строку.
        assertNull(multiple.answerFieldValue(stored))
    }

    // ── Одиночный выбор ────────────────────────────────────────────

    @Test
    fun `одиночный выбор не принимает подпись, которой нет в вопросе`() {

        val single = question("choice", listOf("Да", "Нет"))

        assertEquals("Да", single.answerFrom(selectedAnswer = "Да", selectedOptions = emptyList()))

        /*
         * Черновик прежней версии вопроса: подписи «Иногда» в списке
         * вариантов больше нет. Такой ответ не должен ни считаться
         * готовым, ни подсвечиваться на экране.
         */
        assertNull(single.answerFrom(selectedAnswer = "Иногда", selectedOptions = emptyList()))
        assertNull(single.answerFieldValue("Иногда"))
        assertFalse(single.isAnswerReady(selectedAnswer = "Иногда", selectedOptions = emptyList()))
    }

    @Test
    fun `подпись с пробелами совпадает с вариантом`() {

        val single = question("choice", listOf("Да", "Нет"))

        assertEquals("Да", single.answerFrom(selectedAnswer = "  Да ", selectedOptions = emptyList()))
        assertEquals("Да", single.answerFieldValue("  Да "))
    }

    @Test
    fun `да или нет сохраняются подписью варианта`() {

        val yesNo = question("yes_no", listOf("Да", "Нет"))

        assertEquals("Нет", yesNo.answerFrom(selectedAnswer = "Нет", selectedOptions = emptyList()))
        assertEquals("Нет", yesNo.answerFieldValue("Нет"))
    }

    @Test
    fun `да или нет со старым пустым options принимает ответ`() {

        // Старый кэш: подписи вариантов пришли пустыми строками.
        val yesNo = question("yes_no", listOf("", ""))

        assertEquals("Да", yesNo.answerFrom(selectedAnswer = "Да", selectedOptions = emptyList()))
        assertEquals("Нет", yesNo.answerFrom(selectedAnswer = "нет", selectedOptions = emptyList()))
        assertEquals("Да", yesNo.answerFieldValue("yes"))
        assertTrue(yesNo.isAnswerReady(selectedAnswer = "false", selectedOptions = emptyList()))
    }

    @Test
    fun `черновик да или нет из старого кэша нормализуется`() {

        val questions = listOf(question("yes_no", listOf("", "")))

        assertEquals(
            mapOf("siq-1" to "Да"),
            questions.normalizedDrafts(mapOf("siq-1" to "ДА"))
        )
        assertEquals(
            mapOf("siq-1" to "Нет"),
            questions.normalizedDrafts(mapOf("siq-1" to "no"))
        )
    }

    @Test
    fun `лайкерт с баллами отдаёт балл строкой`() {

        // Конструктор кладёт баллы шкалы в варианты ответа: «1»…«5».
        val likert = question("likert", listOf("1", "2", "3", "4", "5"))

        // Экран рисует шкалу, но ответ по-прежнему строка «4».
        assertTrue(likert.answerInput() is AnswerInput.Scale)
        assertEquals("4", likert.answerFrom(selectedAnswer = "4", selectedOptions = emptyList()))
        assertEquals("4", likert.answerFieldValue("4"))
    }

    @Test
    fun `шкала без вариантов отвечается числом`() {

        val scale = question("scale")

        assertEquals(AnswerInput.Number, scale.answerInput())
        assertEquals("7", scale.answerFrom(selectedAnswer = "7", selectedOptions = emptyList()))
        assertEquals("7", scale.answerFieldValue("7"))
    }

    // ── Число ──────────────────────────────────────────────────────

    @Test
    fun `число принимается только конечное`() {

        val number = question("number")

        assertEquals("42", number.answerFrom(selectedAnswer = " 42 ", selectedOptions = emptyList()))
        assertEquals("12.5", number.answerFrom(selectedAnswer = "12,5", selectedOptions = emptyList()))
        assertEquals("-5", number.answerFrom(selectedAnswer = "-5", selectedOptions = emptyList()))

        listOf("1e400", "Infinity", "NaN", "много", "", " ").forEach { value ->
            assertNull(
                "значение «$value» числом ответа не считается",
                number.answerFrom(selectedAnswer = value, selectedOptions = emptyList())
            )
        }
    }

    // ── Текст ──────────────────────────────────────────────────────

    @Test
    fun `текстовый ответ обрезается по краям, но не теряется`() {

        val text = question("text")

        assertEquals(
            "болит голова",
            text.answerFrom(selectedAnswer = "  болит голова ", selectedOptions = emptyList())
        )
        assertNull(text.answerFrom(selectedAnswer = "   ", selectedOptions = emptyList()))
        assertNull(text.answerFieldValue(null))
    }

    // ── Черновики из прежней версии определения ────────────────────

    @Test
    fun `черновик с исчезнувшей подписью ответом не считается`() {

        val questions = listOf(question("choice", listOf("Да", "Нет")))

        // «Иногда» пришло из прежней версии вопроса.
        assertTrue(
            questions.normalizedDrafts(mapOf("siq-1" to "Иногда")).isEmpty()
        )
    }

    @Test
    fun `черновики чужих вопросов отбрасываются`() {

        val questions = listOf(question("choice", listOf("Да", "Нет")))

        val normalized = questions.normalizedDrafts(
            mapOf("siq-1" to "Да", "чужой-вопрос" to "Да")
        )

        assertEquals(mapOf("siq-1" to "Да"), normalized)
    }

    @Test
    fun `черновики нормализуются по типу вопроса`() {

        val questions = listOf(
            question("text", id = "text"),
            question("number", id = "number"),
            question("multiple_choice", listOf("Зрение", "Слух"), id = "multi")
        )

        val normalized = questions.normalizedDrafts(
            mapOf(
                "text" to "  болит голова ",
                "number" to "12,5",
                // Варианта «Вкус» в вопросе нет.
                "multi" to "Слух; Вкус"
            )
        )

        assertEquals("болит голова", normalized["text"])
        assertEquals("12.5", normalized["number"])
        assertEquals("Слух", normalized["multi"])
    }

    @Test
    fun `нечисловой черновик числового вопроса ответом не считается`() {

        val questions = listOf(question("number", id = "number-1"))

        assertTrue(questions.normalizedDrafts(mapOf("number-1" to "много")).isEmpty())
    }

    @Test
    fun `пустой набор черновиков не пересобирается`() {

        val questions = listOf(question("choice", listOf("Да", "Нет")))

        assertTrue(questions.normalizedDrafts(emptyMap()).isEmpty())
    }
}
