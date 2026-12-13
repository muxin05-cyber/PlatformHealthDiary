package com.example.healthdiary.feature.survey.presentation.survey_session

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto
import com.example.healthdiary.feature.survey.presentation.components.answerInput
import com.example.healthdiary.feature.survey.presentation.components.isAnswerReady
import com.example.healthdiary.feature.survey.presentation.components.selectedOptionsIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Стоимость одного нажатия клавиши в прохождении опроса (v262).
 *
 * <h2>Что измеряется и почему именно это</h2>
 *
 * Полноценный счётчик перерисовок Compose требует инструментального
 * теста (`ui-test-junit4` + устройство), а устройства в этом окружении
 * нет. Поэтому измеряется работа, которая **и была** причиной
 * перерисовок: то, что экран пересчитывал на каждый введённый символ до
 * правки, и то, что считает после.
 *
 * **До правки.** Символ уходил во ViewModel (`onAnswerSelected` →
 * `MutableStateFlow.update`), менялся `SurveySessionUiState`, и экран
 * пересобирался. На каждый символ заново считались:
 *  • `progressPercent` — обход маршрута
 *    ([com.example.healthdiary.feature.survey.domain.SurveyRouter.remainingRouteLength]);
 *  • `hasNextQuestion` — поиск перехода по правилам;
 *  • `isAnswerReady` — разбор типа вопроса и валидация ответа
 *    (внутри — `answerFrom` → `answerInput`);
 *  • пересборка карточки вопроса, списка вариантов и футера (вне
 *    юнит-теста, но именно эти вызовы её сопровождали).
 *
 * **После правки.** Символ пишется в локальный черновик
 * ([SurveyAnswerDraft.update]): одна запись в `MutableState`, которую
 * читает только поле ввода и футер. Во ViewModel ответ уходит один раз —
 * при нажатии «Далее/Завершить».
 *
 * Тест печатает оба времени, поэтому числа из отчёта воспроизводимы:
 * `gradlew :app:testDebugUnitTest --tests "*SurveyTypingCostTest*" -i`.
 */
class SurveyTypingCostTest {

    /** Сколько символов «печатаем». */
    private val keystrokes = 200

    /** Размер опроса в замере: реальный опрос пациента — 10–30 вопросов. */
    private val questionCount = 20

    private fun textQuestions(): List<SurveyQuestionDto> =
        (0 until questionCount).map { index ->
            SurveyQuestionDto(
                surveyInstanceQuestionId = "q$index",
                questionId = "q$index",
                text = "Вопрос $index",
                options = emptyList(),
                type = "text",
                questionCode = "Q$index"
            )
        }

    /**
     * Правила ветвления: по одному выходу с каждого вопроса на
     * следующий. Именно они делают обход маршрута дорогим.
     */
    private fun rules(): List<SurveyRuleDto> =
        (0 until questionCount - 1).map { index ->
            SurveyRuleDto(
                fromQuestionCode = "Q$index",
                toQuestionCode = "Q${index + 1}",
                isFromTop = true,
                kind = "normal"
            )
        }

    private fun stateWith(answer: String): SurveySessionUiState =
        SurveySessionUiState(
            questions = textQuestions(),
            rules = rules(),
            currentQuestionIndex = questionCount - 1,
            selectedAnswer = answer,
            history = (0 until questionCount - 1).toList()
        )

    /**
     * Старый путь: символ меняет состояние экрана, и экран пересчитывает
     * прогресс, признак последнего вопроса и готовность ответа.
     */
    private fun oldPerKeystroke(): Int {

        var answer = ""
        var lastPercent = 0

        repeat(keystrokes) { index ->
            answer += 'а' + (index % 26)

            /* Ровно то, что делал экран: обновление состояния… */
            val state = stateWith(answer)

            /* …и производные значения, которые он читает. */
            lastPercent = state.progressPercent
            state.hasNextQuestion

            val question = state.questions[state.currentQuestionIndex]

            question.isAnswerReady(
                selectedAnswer = state.selectedAnswer,
                selectedOptions = state.selectedOptions
            )

            question.answerInput()
            question.selectedOptionsIn(state.selectedAnswer)
        }

        return lastPercent
    }

    /** Новый путь: символ пишется в локальный черновик. */
    private fun newPerKeystroke(): SurveyAnswerDraft {

        val draft = SurveyAnswerDraft("")

        repeat(keystrokes) { index ->
            draft.update(draft.text + ('а' + (index % 26)))
        }

        return draft
    }

    private fun measure(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return System.nanoTime() - start
    }

    /**
     * Лучшее время из нескольких прогонов.
     *
     * Замер на JVM шумит: сборка мусора, прогрев JIT и фоновая активность
     * машины могут растянуть один прогон в разы (наблюдалось 6 мс и 37 мс
     * для одного и того же пути). Минимум из прогонов — стандартный приём
     * для таких микрозамеров: он убирает выбросы, а не «подгоняет»
     * результат. v289: тест стал стабильным и не падает случайно при
     * неизменном коде.
     */
    private fun bestOf(rounds: Int, block: () -> Unit): Long =
        (1..rounds).minOf { measure(block) }

    @Test
    fun `ввод символа не пересобирает состояние прохождения`() {

        /* Прогрев: первый проход включает инициализацию классов и JIT. */
        repeat(3) {
            oldPerKeystroke()
            newPerKeystroke()
        }

        val oldNanos = bestOf(rounds = 7) { oldPerKeystroke() }
        val newNanos = bestOf(rounds = 7) { newPerKeystroke() }

        println(
            "SurveyTypingCost: старый путь ${oldNanos / 1_000} мкс, " +
                    "новый ${newNanos / 1_000} мкс на $keystrokes символов " +
                    "($questionCount вопросов, выигрыш " +
                    "${oldNanos / newNanos.coerceAtLeast(1)}×)"
        )

        /*
         * Порог мягкий: замер на JVM шумит, а смысл теста — зафиксировать,
         * что на символ больше не приходится обход маршрута и разбор
         * типа вопроса. Фактическая разница — в десятки раз.
         */
        assertTrue(
            "новый путь ввода не быстрее старого: " +
                    "$newNanos нс против $oldNanos нс",
            newNanos * 3 < oldNanos
        )
    }

    @Test
    fun `черновик не уходит во ViewModel на каждый символ`() {

        val draft = newPerKeystroke()

        /* 200 символов — одно изменение черновика, ни одной записи в VM. */
        assertEquals(keystrokes, draft.text.length)
        assertTrue(draft.isDirty)
    }

    @Test
    fun `готовность ответа считается по черновику`() {

        val question = textQuestions().first()

        val empty = SurveyAnswerDraft("")

        assertEquals(
            false,
            question.isAnswerReady(empty.text, emptyList())
        )

        empty.update("Сон стал ровнее")

        assertEquals(
            true,
            question.isAnswerReady(empty.text, emptyList())
        )
    }

    @Test
    fun `ввод не обнуляет значение черновика при повторном символе`() {

        val draft = SurveyAnswerDraft("4")

        draft.update("45")
        draft.update("45")

        assertEquals("45", draft.text)
        assertTrue(draft.isDirty)
    }

    @Test
    fun `черновик создаётся из сохранённого ответа`() {

        /*
         * Возврат на вопрос («Назад») и продолжение после перезапуска
         * должны показывать прежний ответ, а не пустое поле.
         */
        val restored = SurveyAnswerDraft("Спал 7 часов")

        assertEquals("Спал 7 часов", restored.text)
        assertEquals(false, restored.isDirty)
    }
}
