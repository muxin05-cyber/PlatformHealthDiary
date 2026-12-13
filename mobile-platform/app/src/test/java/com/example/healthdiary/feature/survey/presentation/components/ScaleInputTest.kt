package com.example.healthdiary.feature.survey.presentation.components

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Шкала Лайкерта: ответ точкой на дорожке (MOB-01).
 *
 * `likert` (и `scale` с вариантами-числами) рисуется горизонтальной
 * шкалой, а не столбиком карточек. Ответ по-прежнему уходит на сервер
 * **подписью варианта строкой**, поэтому здесь проверены обе стороны:
 * что экран строит правильную геометрию/подписи и что выбор точки даёт
 * именно ту строку, которую ждали раньше.
 *
 * Функции чистые (ни Compose, ни Android), поэтому проверяются
 * обычными JVM-тестами.
 */
class ScaleInputTest {

    private val seven = listOf("1", "2", "3", "4", "5", "6", "7")

    private val five = listOf("1", "2", "3", "4", "5")

    private val words = listOf(
        "Совсем нет",
        "Скорее нет",
        "Нейтрально",
        "Скорее да",
        "Совсем да"
    )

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

    private fun scale(
        type: String = "likert",
        options: List<String> = seven
    ): AnswerInput.Scale = question(type, options).answerInput() as AnswerInput.Scale

    // ── Вид вопроса ────────────────────────────────────────────────

    @Test
    fun `likert с баллами - шкала, а не список кнопок`() {

        assertEquals(
            AnswerInput.Scale(min = 1.0, max = 7.0, step = 1.0, labels = seven),
            question("likert", seven).answerInput()
        )

        // Клавиатура для шкалы не нужна: печатать нечего.
        assertFalse(question("likert", seven).usesKeyboardInput())
    }

    @Test
    fun `обычный выбор остаётся списком`() {

        val choice = listOf("Да", "Нет", "Иногда")

        assertEquals(
            AnswerInput.SingleChoice(choice),
            question("choice", choice).answerInput()
        )
        assertFalse(question("choice", choice).usesKeyboardInput())
    }

    @Test
    fun `scale с числовыми вариантами - шкала, с текстовыми - список`() {

        assertTrue(question("scale", five).answerInput() is AnswerInput.Scale)

        assertEquals(
            AnswerInput.SingleChoice(listOf("Низкий", "Средний", "Высокий")),
            question("scale", listOf("Низкий", "Средний", "Высокий")).answerInput()
        )
    }

    @Test
    fun `шкала без вариантов остаётся числом`() {

        assertEquals(AnswerInput.Number, question("likert").answerInput())
        assertEquals(AnswerInput.Number, question("scale").answerInput())
        assertTrue(question("likert").usesKeyboardInput())
    }

    @Test
    fun `один вариант - список, а не шкала из одной точки`() {

        assertEquals(
            AnswerInput.SingleChoice(listOf("5")),
            question("likert", listOf("5")).answerInput()
        )
    }

    // ── Пять и семь баллов ─────────────────────────────────────────

    @Test
    fun `пятибалльная шкала`() {

        val input = scale(options = five)

        assertEquals(5, input.pointCount())
        assertTrue(input.numeric)
        assertTrue(input.oneBased)
        assertEquals(1.0, input.min, 0.0)
        assertEquals(5.0, input.max, 0.0)
        assertEquals(1.0, input.step, 0.0)

        // Точки разложены равномерно: 0, 0.25, 0.5, 0.75, 1.
        assertEquals(0f, input.positionAt(0), 0.0001f)
        assertEquals(0.25f, input.positionAt(1), 0.0001f)
        assertEquals(0.5f, input.positionAt(2), 0.0001f)
        assertEquals(0.75f, input.positionAt(3), 0.0001f)
        assertEquals(1f, input.positionAt(4), 0.0001f)

        assertEquals("3 из 5", input.selectionText(2))
        assertEquals("5 из 5", input.selectionText(4))
    }

    @Test
    fun `семибалльная шкала`() {

        val input = scale()

        assertEquals(7, input.pointCount())
        assertTrue(input.oneBased)

        assertEquals(0f, input.positionAt(0), 0.0001f)
        assertEquals(0.5f, input.positionAt(3), 0.0001f)
        assertEquals(1f, input.positionAt(6), 0.0001f)

        // «4 из 7»: значение выбрано посередине.
        assertEquals("4 из 7", input.selectionText(3))
        assertEquals("1 из 7", input.selectionText(0))
        assertEquals("7 из 7", input.selectionText(6))

        // Семь точек помещаются без прокрутки — это граница раскладки.
        assertTrue(input.pointCount() <= SCALE_FIT_POINTS)
    }

    @Test
    fun `крайние значения шкалы`() {

        val input = scale()

        assertEquals("1" to "7", input.edgeLabels())
        assertEquals("1", input.tickLabel(0))
        assertEquals("4", input.tickLabel(3))
        assertEquals("7", input.tickLabel(6))

        // Подписи под точками — только у числовой шкалы.
        assertEquals("1" to "5", scale(options = five).edgeLabels())
        assertNull(scale(options = words).tickLabel(0))
        assertEquals("Совсем нет" to "Совсем да", scale(options = words).edgeLabels())
    }

    // ── Выбор точки ────────────────────────────────────────────────

    @Test
    fun `выбор точки даёт подпись варианта`() {

        val input = scale()
        val question = question("likert", seven)

        // Дорожка 350 px, семь ячеек по 50 px: центр 4-й точки — 175 px.
        val width = 350f

        assertEquals(0, input.indexAtX(x = 25f, width = width))
        assertEquals(3, input.indexAtX(x = 175f, width = width))
        assertEquals(6, input.indexAtX(x = 325f, width = width))

        // Ответ — строка-подпись, как раньше у списка вариантов.
        assertEquals("4", question.answerFrom(selectedAnswer = "4", selectedOptions = emptyList()))
        assertEquals("7", question.answerFieldValue("7"))
        assertTrue(question.isAnswerReady(selectedAnswer = "4", selectedOptions = emptyList()))
    }

    @Test
    fun `тап по дорожке выбирает ближайшую точку`() {

        val input = scale()
        val width = 350f

        // Чуть левее центра 4-й точки — всё равно «4».
        assertEquals(3, input.indexAtX(x = 168f, width = width))

        // Чуть правее центра 2-й точки (75 px) — «2».
        assertEquals(1, input.indexAtX(x = 84f, width = width))

        // Тап за пределами дорожки прижимается к крайним точкам.
        assertEquals(0, input.indexAtX(x = -40f, width = width))
        assertEquals(6, input.indexAtX(x = 400f, width = width))
    }

    @Test
    fun `ответ вне шкалы не считается`() {

        val input = scale()

        assertNull(input.indexOf("8"))
        assertNull(input.indexOf("много"))
        assertNull(input.indexOf(null))
        assertNull(input.indexOf("  "))

        // Слово из другой шкалы числовой шкале не подходит.
        assertNull(input.canonicalAnswer("Совсем да"))
    }

    // ── Черновики ──────────────────────────────────────────────────

    @Test
    fun `старые черновики с баллом восстанавливаются`() {

        val input = scale()
        val question = question("likert", seven)

        // Раньше выбор был списком кнопок и сохранял ту же строку «4».
        assertEquals("4", input.canonicalAnswer("4"))
        assertEquals(3, input.indexOf("4"))

        // Пробелы и число из числового поля прежней версии (4.0).
        assertEquals("4", input.canonicalAnswer(" 4 "))
        assertEquals("4", input.canonicalAnswer("4.0"))
        assertEquals(2, input.indexOf("3,0"))

        // Черновик прохождения нормализуется тем же маппингом.
        assertEquals(
            mapOf("siq-1" to "4"),
            listOf(question).normalizedDrafts(mapOf("siq-1" to "4"))
        )
        assertEquals(
            mapOf("siq-1" to "7"),
            listOf(question).normalizedDrafts(mapOf("siq-1" to "7"))
        )
    }

    @Test
    fun `словесная шкала лайкерта`() {

        val input = scale(options = words)

        assertFalse(input.numeric)
        assertFalse(input.allNumeric)
        assertNull(input.tickLabel(0))

        assertEquals(0.25f, input.positionAt(1), 0.0001f)
        assertEquals("«Скорее да» · 4 из 5", input.selectionText(3))

        // Подписи сохраняются как есть — это строки ответа.
        assertEquals(
            "Скорее да",
            question("likert", words).answerFrom(
                selectedAnswer = "Скорее да",
                selectedOptions = emptyList()
            )
        )
        assertEquals("Нейтрально", input.canonicalAnswer("Нейтрально"))

        // Пробелы вокруг подписи не мешают, а чужой подписи на шкале нет.
        assertEquals("Совсем да", input.canonicalAnswer("  Совсем да "))
        assertNull(input.canonicalAnswer("Совсем да!"))
    }

    // ── Числовая шкала с другим шагом ──────────────────────────────

    @Test
    fun `шкала ноль-десять раскладывается по значениям и прокручивается`() {

        val zeroToTen = (0..10).map { it.toString() }

        val input = scale(type = "scale", options = zeroToTen)

        assertEquals(11, input.pointCount())
        assertTrue(input.numeric)
        assertFalse(input.oneBased)
        assertEquals(0.0, input.min, 0.0)
        assertEquals(10.0, input.max, 0.0)

        // Одиннадцать точек в ширину карточки не помещаются: экран
        // переключится на горизонтальную прокрутку.
        assertTrue(input.pointCount() > SCALE_FIT_POINTS)

        assertEquals(0f, input.positionAt(0), 0.0001f)
        assertEquals(0.4f, input.positionAt(4), 0.0001f)
        assertEquals(1f, input.positionAt(10), 0.0001f)

        // «4» — это значение, а не «4 из 11».
        assertEquals("4 · 0–10", input.selectionText(4))
    }

    @Test
    fun `неравномерные числа раскладываются по значению`() {

        val input = scaleOf(listOf("0", "25", "50", "100"))

        assertEquals(0.0, input.min, 0.0)
        assertEquals(100.0, input.max, 0.0)
        assertEquals(25.0, input.step, 0.0)

        assertEquals(0f, input.positionAt(0), 0.0001f)
        assertEquals(0.25f, input.positionAt(1), 0.0001f)
        assertEquals(0.5f, input.positionAt(2), 0.0001f)
        assertEquals(1f, input.positionAt(3), 0.0001f)
    }

    // ── Доступность ────────────────────────────────────────────────

    @Test
    fun `выбранное значение озвучивается`() {

        val input = scale()

        assertEquals("Шкала от 1 до 7", input.accessibilityLabel())
        assertEquals("4 из 7", input.accessibilityDescription(3))
        assertEquals("1 из 7", input.accessibilityDescription(0))

        // Ползунок TalkBack: «1…7» — пять промежуточных значений.
        assertEquals(5, input.sliderSteps())

        val wordScale = scale(options = words)

        assertEquals("Шкала из 5 значений", wordScale.accessibilityLabel())
        assertEquals("Скорее да, 4 из 5", wordScale.accessibilityDescription(3))
        assertEquals(0, wordScale.sliderSteps())
    }

    @Test
    fun `ползунок докручивает до ближайшей точки`() {

        val input = scale()

        assertEquals(3, input.indexAtValue(4f))
        assertEquals(3, input.indexAtValue(3.6f))
        assertEquals(0, input.indexAtValue(-10f))
        assertEquals(6, input.indexAtValue(99f))

        val wordScale = scale(options = words)

        // Словесная шкала: «значение» ползунка — номер точки 1…5.
        assertEquals(3, wordScale.indexAtValue(4f))
        assertEquals(0, wordScale.indexAtValue(1f))
        assertEquals(4, wordScale.indexAtValue(5f))
    }
}
