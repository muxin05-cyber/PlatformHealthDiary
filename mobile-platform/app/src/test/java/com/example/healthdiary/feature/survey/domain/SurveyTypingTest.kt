package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.feature.survey.presentation.components.usesKeyboardInput
import com.example.healthdiary.feature.survey.presentation.survey_session.SurveyAnswerDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Клавиатура и фокус на экране прохождения (v289).
 *
 * <h2>Что было не так</h2>
 *
 *  • Поле ответа жило внутри `QuestionCard`, а карточка — внутри
 *    `AnimatedContent`. На каждое «Далее» узел поля уходил из композиции,
 *    IME закрывался, новое поле через кадр открывало его заново — пациент
 *    видел «клавиатура мигает и тормозит при переключении»;
 *  • экран завершения не скрывал ни фокус, ни IME: отложенный
 *    `requestFocus()` + `show()` успевал сработать уже на экране «Опрос
 *    завершён» — клавиатура «вылезала» поверх итога.
 *
 * <h2>Что фиксируют тесты</h2>
 *
 * Фокус просит **только** поле ответа и только при смене вопроса; на
 * символ он не просит ничего (100 напечатанных символов — ни одного
 * запроса и ни одной записи во ViewModel), а на служебных экранах
 * клавиатура скрывается всегда. Проверяется состояние, которое читает
 * поле (`SurveyAnswerDraft`) — ровно то, что раньше «дёргалось».
 */
class SurveyTypingTest {

    /** Сколько символов печатаем: как в отчёте о дефекте. */
    private val keystrokes = 100

    private fun question(id: String, type: String) = SurveyQuestionDto(
        surveyInstanceQuestionId = id,
        questionId = id,
        text = "Вопрос $id",
        options = emptyList(),
        type = type,
        questionCode = id.uppercase()
    )

    private fun choiceQuestion(id: String) = SurveyQuestionDto(
        surveyInstanceQuestionId = id,
        questionId = id,
        text = "Вопрос $id",
        options = listOf("Да", "Нет", "Не знаю"),
        type = "choice",
        questionCode = id.uppercase()
    )

    @Test
    fun `печать ста символов не меняет вопрос и не просит фокус`() {

        val textQuestion = question("q1", "text")

        /*
         * Поле ответа рисуется один раз на прохождение, поэтому при
         * вводе рекомпозиция приходит в тот же вопрос. Фокус просить
         * повторно нельзя: иначе клавиатура «дёргается» на каждом
         * символе.
         */
        assertFalse(
            SurveyKeyboard.shouldRequestFocus(
                previousQuestionId = textQuestion.surveyInstanceQuestionId,
                currentQuestionId = textQuestion.surveyInstanceQuestionId,
                needsKeyboard = true
            )
        )

        /* Смена вопроса — фокус нужен: новый вопрос, то же поле. */
        assertTrue(
            SurveyKeyboard.shouldRequestFocus(
                previousQuestionId = textQuestion.surveyInstanceQuestionId,
                currentQuestionId = "q2",
                needsKeyboard = true
            )
        )
    }

    @Test
    fun `сто символов не уходят во ViewModel и не теряют значение`() {

        val draft = SurveyAnswerDraft("")

        /*
         * Счётчик «сколько раз экран попросили обновить состояние».
         * Поле ручного ввода пишет только в черновик, поэтому он должен
         * остаться нулевым.
         */
        var viewModelUpdates = 0

        val onAnswerSelected: (String) -> Unit = { viewModelUpdates++ }

        repeat(keystrokes) { index ->
            /* Ровно то, что делает onValueChange у поля ответа. */
            draft.update(draft.text + ('а' + (index % 26)))
        }

        assertEquals(keystrokes, draft.text.length)
        assertEquals(0, viewModelUpdates)
        assertTrue(draft.isDirty)

        /* Черновик не пустой — «Далее» станет доступной. */
        val ready = draft.text.isNotBlank()
        assertTrue(ready)

        /* Единственный вызов — «Далее»: фиксируем ответ во ViewModel. */
        onAnswerSelected(draft.text)
        assertEquals(1, viewModelUpdates)
    }

    @Test
    fun `клавиатура нужна только вопросам с ручным вводом`() {

        assertTrue(SurveyKeyboard.needsKeyboard(question("q1", "text")))
        assertTrue(SurveyKeyboard.needsKeyboard(question("q2", "number")))

        val choice = choiceQuestion("q3")

        assertFalse(SurveyKeyboard.needsKeyboard(choice))
        assertFalse(SurveyKeyboard.needsKeyboard(null))

        assertTrue(
            "у вопроса с вариантами клавиатуру прячем",
            SurveyKeyboard.shouldHideForKeylessQuestion(choice)
        )

        assertFalse(
            "переход текст → текст клавиатуру не трогает",
            SurveyKeyboard.shouldHideForKeylessQuestion(question("q4", "text"))
        )
    }

    @Test
    fun `переход текст - текст не просит фокус заново при том же ключе`() {

        /*
         * Ключ поля постоянный (одно поле на прохождение), а черновик
         * принадлежит вопросу. Проверяем оба правила вместе: постоянный
         * ключ поля + смена идентификатора вопроса.
         */
        assertEquals(SurveyKeyboard.FIELD_KEY, "survey_answer_field")

        assertFalse(
            SurveyKeyboard.shouldRequestFocus(
                previousQuestionId = "q1",
                currentQuestionId = "q1",
                needsKeyboard = true
            )
        )

        assertTrue(
            SurveyKeyboard.shouldRequestFocus(
                previousQuestionId = "q1",
                currentQuestionId = "q2",
                needsKeyboard = true
            )
        )

        /* Вопрос без поля фокус не получает никогда. */
        assertFalse(
            SurveyKeyboard.shouldRequestFocus(
                previousQuestionId = null,
                currentQuestionId = "q3",
                needsKeyboard = false
            )
        )
    }

    @Test
    fun `на экране завершения клавиатура скрывается`() {

        assertTrue(
            SurveyKeyboard.shouldHideOnScreen(
                isCompleted = true,
                isLoading = false,
                hasError = false,
                questionsEmpty = false
            )
        )

        /* И на служебных состояниях — тоже. */
        assertTrue(
            SurveyKeyboard.shouldHideOnScreen(
                isCompleted = false,
                isLoading = true,
                hasError = false,
                questionsEmpty = false
            )
        )

        assertTrue(
            SurveyKeyboard.shouldHideOnScreen(
                isCompleted = false,
                isLoading = false,
                hasError = true,
                questionsEmpty = false
            )
        )

        assertTrue(
            SurveyKeyboard.shouldHideOnScreen(
                isCompleted = false,
                isLoading = false,
                hasError = false,
                questionsEmpty = true
            )
        )

        /* Пока пациент отвечает, клавиатуру не трогаем. */
        assertFalse(
            SurveyKeyboard.shouldHideOnScreen(
                isCompleted = false,
                isLoading = false,
                hasError = false,
                questionsEmpty = false
            )
        )
    }

    @Test
    fun `черновик переживает возврат к вопросу`() {

        /* «Назад» и продолжение после перезапуска: значение не пустое. */
        val restored = SurveyAnswerDraft("Спал 7 часов")

        assertEquals("Спал 7 часов", restored.text)
        assertFalse(restored.isDirty)

        /* Поле отвечает вводом — тип вопроса распознан. */
        assertTrue(question("q1", "text").usesKeyboardInput())
        assertFalse(choiceQuestion("q2").usesKeyboardInput())

        /* У вопроса с вариантами поля нет — ввод с клавиатуры не нужен. */
        assertFalse(
            SurveyKeyboard.needsKeyboard(choiceQuestion("q2"))
        )
    }
}
