package com.example.healthdiary.feature.survey.presentation.components

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ответ на вопрос по его типу (MOB-01).
 *
 * Функции чистые (только DTO и строки), поэтому проверяются
 * обычными JVM-тестами: текст, число, один вариант, несколько.
 */
class QuestionInputTest {

    private fun question(
        type: String,
        options: List<String> = emptyList()
    ) = SurveyQuestionDto(
        surveyInstanceQuestionId = "siq-1",
        questionId = "q-1",
        text = "Вопрос",
        options = options,
        type = type
    )

    // ── Свободный текст ────────────────────────────────────────────

    @Test
    fun `текстовый вопрос отвечается полем ввода`() {

        val text = question("text")

        assertEquals(AnswerInput.Text, text.answerInput())
        assertNull(text.answerFrom(selectedAnswer = null, selectedOptions = emptyList()))
        assertNull(text.answerFrom(selectedAnswer = "   ", selectedOptions = emptyList()))
        assertEquals(
            "болит голова",
            text.answerFrom(selectedAnswer = "болит голова ", selectedOptions = emptyList())
        )
    }

    // ── Число ──────────────────────────────────────────────────────

    @Test
    fun `числовой вопрос принимает только число`() {

        val number = question("number")

        assertEquals(AnswerInput.Number, number.answerInput())
        assertNull(number.answerFrom(selectedAnswer = "много", selectedOptions = emptyList()))
        assertEquals("42", number.answerFrom(selectedAnswer = " 42 ", selectedOptions = emptyList()))

        // Запятая — тоже число: подсчёт баллов ждёт точку.
        assertEquals("12.5", number.answerFrom(selectedAnswer = "12,5", selectedOptions = emptyList()))
    }

    @Test
    fun `шкала без вариантов - число, с вариантами - шкала`() {

        val scaleWithoutOptions = question("scale")
        assertEquals(AnswerInput.Number, scaleWithoutOptions.answerInput())
        assertEquals(
            "7",
            scaleWithoutOptions.answerFrom(selectedAnswer = "7", selectedOptions = emptyList())
        )

        val likertWithOptions = question("likert", listOf("Совсем нет", "Скорее да"))
        assertEquals(
            AnswerInput.Scale(
                min = 1.0,
                max = 2.0,
                step = 1.0,
                labels = listOf("Совсем нет", "Скорее да")
            ),
            likertWithOptions.answerInput()
        )
        assertEquals(
            "Скорее да",
            likertWithOptions.answerFrom(selectedAnswer = "Скорее да", selectedOptions = emptyList())
        )
    }

    // ── Один вариант ───────────────────────────────────────────────

    @Test
    fun `одиночный выбор - как раньше`() {

        listOf("choice", "single_choice", "yes_no", "yesno", "single").forEach { type ->
            val single = question(type, listOf("Да", "Нет"))
            assertTrue("тип $type", single.answerInput() is AnswerInput.SingleChoice)
            assertEquals("Да", single.answerFrom(selectedAnswer = "Да", selectedOptions = emptyList()))
            assertFalse(single.isAnswerReady(selectedAnswer = null, selectedOptions = emptyList()))
        }
    }

    // ── «Да/нет» ───────────────────────────────────────────────────

    @Test
    fun `вопрос да или нет всегда варианты, даже если подписи пустые`() {

        /*
         * Сервер присылал `options: ["", ""]`: пустые строки отсеивались,
         * и вопрос «Была ли у вас сегодня головная боль?» рисовался
         * текстовым полем. Ответ-текст не совпадал с правилом перехода
         * по `optionIndex`, и опрос заканчивался после первого вопроса.
         */
        listOf(
            emptyList(),
            listOf("", ""),
            listOf(" ", ""),
            listOf("", "  ")
        ).forEach { options ->

            val yesNo = question("yes_no", options)

            assertEquals(
                "options=$options",
                AnswerInput.SingleChoice(listOf("Да", "Нет")),
                yesNo.answerInput()
            )
            assertFalse("options=$options", yesNo.usesKeyboardInput())

            assertEquals(
                "Да",
                yesNo.answerFrom(selectedAnswer = "Да", selectedOptions = emptyList())
            )
            assertEquals("Нет", yesNo.answerFieldValue("Нет"))
        }

        // Старый код типа тоже понимаем — он мог остаться в кэше.
        assertEquals(
            AnswerInput.SingleChoice(listOf("Да", "Нет")),
            question("yesno").answerInput()
        )
    }

    @Test
    fun `кастомные подписи да или нет показываются как есть`() {

        val custom = question("yes_no", listOf("Есть", "Нет"))

        assertEquals(AnswerInput.SingleChoice(listOf("Есть", "Нет")), custom.answerInput())
        assertFalse(custom.usesKeyboardInput())

        assertEquals(
            "Есть",
            custom.answerFrom(selectedAnswer = "Есть", selectedOptions = emptyList())
        )
        assertEquals(
            "Нет",
            custom.answerFrom(selectedAnswer = "Нет", selectedOptions = emptyList())
        )

        // Ответ сервера словами приводится к подписи вопроса.
        assertEquals(
            "Нет",
            custom.answerFrom(selectedAnswer = " no ", selectedOptions = emptyList())
        )
    }

    // ── Несколько вариантов ────────────────────────────────────────

    @Test
    fun `множественный выбор склеивается через точку с запятой`() {

        val multiple = question("multiple_choice", listOf("Зрение", "Слух", "Сон"))

        assertTrue(multiple.usesMultipleInput())
        assertNull(
            "ничего не отмечено — «Далее» недоступна",
            multiple.answerFrom(selectedAnswer = null, selectedOptions = emptyList())
        )
        assertEquals(
            "Зрение; Сон",
            multiple.answerFrom(
                selectedAnswer = null,
                selectedOptions = listOf("Зрение", "Сон")
            )
        )
        assertTrue(
            multiple.isAnswerReady(
                selectedAnswer = null,
                selectedOptions = listOf("Слух")
            )
        )

        // Строка одиночного ответа множественному вопросу не подходит.
        assertNull(multiple.answerFieldValue("Сон"))
        assertEquals(
            listOf("Зрение", "Сон"),
            multiple.selectedOptionsIn("Зрение; Сон")
        )
    }

    @Test
    fun `вопрос без вариантов отвечается текстом, неизвестный тип не блокирует опрос`() {

        val choiceWithoutOptions = question("choice")
        assertEquals(AnswerInput.Text, choiceWithoutOptions.answerInput())
        assertEquals(
            "свой вариант",
            choiceWithoutOptions.answerFrom(
                selectedAnswer = "свой вариант",
                selectedOptions = emptyList()
            )
        )

        val unknown = question("matrix", listOf("А", "Б"))
        assertTrue(unknown.answerInput() is AnswerInput.SingleChoice)
    }

    // ── Клавиатура: когда она вообще нужна ─────────────────────────

    @Test
    fun `клавиатура нужна только вопросам с вводом текста`() {

        // Свободный текст, число и «шкала без вариантов» (тоже число).
        assertTrue(question("text").usesKeyboardInput())
        assertTrue(question("textarea").usesKeyboardInput())
        assertTrue(question("number").usesKeyboardInput())
        assertTrue(question("scale").usesKeyboardInput())
        assertTrue(question("likert").usesKeyboardInput())

        /*
         * Вопрос без готовых вариантов отвечается полем: тип
         * неизвестен, но печатать есть что.
         */
        assertTrue(question("choice").usesKeyboardInput())
        assertTrue(question("multiple_choice").usesKeyboardInput())
    }

    @Test
    fun `для вопросов с вариантами клавиатура не открывается`() {

        assertFalse(question("choice", listOf("Да", "Нет")).usesKeyboardInput())
        assertFalse(question("single", listOf("Да", "Нет")).usesKeyboardInput())
        assertFalse(question("yes_no", listOf("Да", "Нет")).usesKeyboardInput())
        assertFalse(question("scale", listOf("1", "2", "3")).usesKeyboardInput())
        assertFalse(question("likert", listOf("Нет", "Скорее нет")).usesKeyboardInput())
        assertFalse(
            question("multiple_choice", listOf("Зрение", "Слух")).usesKeyboardInput()
        )
    }
}
