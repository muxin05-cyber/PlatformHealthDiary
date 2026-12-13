package com.example.healthdiary.feature.survey.presentation.survey_session

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto
import com.example.healthdiary.feature.survey.domain.SurveyProgress
import com.example.healthdiary.feature.survey.domain.SurveyRouter
import com.example.healthdiary.feature.survey.presentation.components.isAnswerReady
import com.example.healthdiary.feature.surveys.domain.SurveyRepeat

data class SurveySessionUiState(
    val surveyId: String = "",

    /** «Ежедневный», «Еженедельный», … — для шапки экрана. */
    val surveyTypeName: String = "",

    /** Категория опроса («Самочувствие», «Образ жизни», …). */
    val category: String = "",

    /**
     * Прохождение короткое (адаптивный повтор): только вопросы, по
     * которым в прошлый раз был низкий балл. Вычислено в ViewModel по
     * ответу сервера; false — обычный полный опрос и бейджа нет.
     */
    val isFocused: Boolean = false,

    /**
     * Длина цикла адаптивного режима в днях. Сервер пока её не
     * присылает: null — подсказка говорит «по итогам прошлого
     * прохождения» вместо выдуманного числа.
     */
    val repeatCycleDays: Int? = null,

    val questions: List<SurveyQuestionDto> = emptyList(),
    val currentQuestionIndex: Int = 0,
    val selectedAnswer: String? = null,

    /**
     * Отмеченные варианты множественного выбора (`multiple_choice`).
     * У остальных типов ответ — строка [selectedAnswer].
     */
    val selectedOptions: List<String> = emptyList(),

    /**
     * Правила переходов (ветвления). Пустой список — старый сервер или
     * опрос без ветвлений: вопросы идут линейно.
     */
    val rules: List<SurveyRuleDto> = emptyList(),

    /**
     * История пройденных вопросов для кнопки «Назад». При ветвлении
     * «следующий» — не `index + 1`, поэтому назад ведёт именно стек,
     * а не арифметика по индексу.
     */
    val history: List<Int> = emptyList(),

    val answers: Map<String, String> = emptyMap(),

    /**
     * «Отвечено N из M» для этого прохождения (v289).
     *
     * Считается из ответов маршрута и числа вопросов, а серверное
     * значение (`questions_answered` строки кэша) страхует случай, когда
     * черновики уже стёрты. Раньше прогресс нигде не сводился к числу, и
     * после остановки опроса пациент видел «0 из 8».
     */
    val progress: SurveyProgress = SurveyProgress.Empty,

    val isLoading: Boolean = false,
    val isCompleted: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null
) {

    /** «Назад» доступна, только если есть куда возвращаться. */
    val canGoBack: Boolean get() = history.isNotEmpty()

    /**
     * Пройдено, в процентах (0–99).
     *
     * Счётчик «вопрос 3 из 10» при ветвлении врёт: количество вопросов
     * на маршруте зависит от ответов и заранее неизвестно. Проценты
     * пересчитываются по мере изменения маршрута: числитель — сколько
     * вопросов уже позади, знаменатель — они плюс самый длинный
     * возможный остаток ([SurveyRouter.remainingRouteLength]).
     * 100 % показывает только экран завершения, поэтому здесь
     * значение ограничено 99.
     */
    val progressPercent: Int
        get() {

            if (questions.isEmpty()) return 0

            val remaining = SurveyRouter.remainingRouteLength(
                questions = questions,
                rules = rules,
                fromIndex = currentQuestionIndex
            )

            val done = history.size
            val total = done + remaining

            if (total <= 0) return 0

            return ((done * 100) / total).coerceIn(0, 99)
        }

    /**
     * Есть ли следующий вопрос на маршруте. `false` — текущий вопрос
     * последний, кнопка становится «Завершить».
     *
     * При непустых правилах это не «есть следующий по порядку»: опрос
     * идёт только по правилам, и если ни одно не сработало, прохождение
     * завершается (см. [SurveyRouter]). Пока ответ не выбран, конкретное
     * правило неизвестно — тогда смотрим, есть ли у вопроса вообще
     * исходящие переходы, иначе кнопка называлась бы «Завершить» ещё
     * до выбора варианта.
     */
    val hasNextQuestion: Boolean
        get() {

            val current = questions.getOrNull(currentQuestionIndex) ?: return false

            val answerReady = current.isAnswerReady(
                selectedAnswer = selectedAnswer,
                selectedOptions = selectedOptions
            )

            if (!answerReady) {
                return SurveyRouter.hasOutgoingRoute(
                    questions = questions,
                    rules = rules,
                    currentIndex = currentQuestionIndex
                )
            }

            return SurveyRouter.nextIndex(
                questions = questions,
                rules = rules,
                currentIndex = currentQuestionIndex,
                answer = selectedAnswer,
                selectedOptions = selectedOptions
            ) != null
        }

    /**
     * Заголовок бейджа «Короткое прохождение»; null — бейдж не нужен.
     *
     * Условие одно на оба экрана (прохождение и завершение):
     * `isFocused` из ответа сервера. Полный опрос, старый ответ без
     * поля и `repeatType = full` дают false.
     */
    val focusedBadgeTitle: String?
        get() = if (isFocused) SurveyRepeat.BADGE_TITLE else null

    /**
     * Подсказка под бейджем: почему вопросов мало и когда снова будет
     * полный опрос. null — прохождение полное, строку не рисуем.
     */
    val focusedHint: String?
        get() = if (isFocused) SurveyRepeat.hint(repeatCycleDays) else null

    /**
     * Строка экрана завершения. Короткая, без подсказки: пациент уже
     * прошёл опрос и ему нужен итог, а не объяснение ещё раз.
     */
    val focusedCompletedLine: String?
        get() = if (isFocused) SurveyRepeat.COMPLETED_LINE else null
}
