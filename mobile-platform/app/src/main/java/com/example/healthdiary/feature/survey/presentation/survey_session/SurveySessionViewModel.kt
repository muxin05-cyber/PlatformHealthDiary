package com.example.healthdiary.feature.survey.presentation.survey_session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto
import com.example.healthdiary.data.repository.AnswerSubmission
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.SyncCoordinator
import com.example.healthdiary.feature.survey.domain.SurveyProgress
import com.example.healthdiary.feature.survey.domain.SurveyRouter
import com.example.healthdiary.feature.survey.domain.surveyProgress
import com.example.healthdiary.feature.survey.presentation.components.answerFieldValue
import com.example.healthdiary.feature.survey.presentation.components.answerFrom
import com.example.healthdiary.feature.survey.presentation.components.normalizedDrafts
import com.example.healthdiary.feature.survey.presentation.components.selectedOptionsIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Прохождение опроса.
 *
 * Ключевое для офлайн-режима:
 *  • вопросы берутся из локального кэша, сеть не нужна;
 *  • каждый ответ сразу пишется черновиком — закрытие приложения
 *    не теряет прогресс;
 *  • после последнего вопроса ответы уходят в очередь отправки
 *    и лежат там до появления интернета.
 *
 * Маршрут: если у опроса есть правила ветвления — идём **только** по ним
 * ([SurveyRouter]), и ответ без правила завершает прохождение; линейный
 * порядок остаётся для опросов без правил. «Назад» ведёт по истории, так
 * что прыжок вперёд и возврат не ломают маршрут, а изменённый ответ
 * пересчитывает дальнейшие переходы.
 *
 * Завершённое прохождение не редактируется: правки ответов, «Далее» и
 * «Назад» после `isCompleted` ничего не меняют, а экран показывает
 * только итог — сами ответы после завершения не выводятся.
 *
 * В очередь отправки уходят ответы **текущего маршрута**. Отказ от этого
 * правила означает лишние данные на сервере: пациент, вернувшись назад
 * и изменив ответ, оставлял в памяти ответы вопросов, которые новая
 * ветка уже не задаёт (см. `AnswerSubmission`).
 */
class SurveySessionViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository,
    private val syncCoordinator: SyncCoordinator
) : ViewModel() {

    private val _uiState = MutableStateFlow(SurveySessionUiState())

    val uiState: StateFlow<SurveySessionUiState> =
        _uiState.asStateFlow()

    /**
     * Когда пациент принял ответ на вопрос (нажал «Далее»).
     *
     * Нужно, чтобы очередь отправки хранила время **каждого** ответа, а не
     * момент завершения прохождения: иначе вся анкета получает одну
     * отметку времени, и врач видит ответы в случайном порядке. У ответов,
     * продолживших прохождение после перезапуска, времени нет — для них
     * берётся момент завершения.
     */
    private val answeredAt = mutableMapOf<String, Long>()

    /**
     * Сколько ответов прохождения знал сервер на момент открытия (v289).
     *
     * Нужно, чтобы «отвечено N из M» не уменьшалось: локально ответы
     * пишутся в черновики, а серверное число живёт в строке кэша и
     * переживает переустановку и синхронизацию.
     */
    private var answeredOnServer: Int = 0

    /**
     * Очередь записи черновиков.
     *
     * Черновик сохраняется в фоне, чтобы «Далее» не ждала диска. Без
     * этой блокировки две записи одного вопроса могли лечь в разном
     * порядке: пациент нажал «Далее», вернулся и ответил иначе — и в
     * базе остался **прежний** ответ (запись с опозданием перекрывала
     * новую). При продолжении прохождения пациент видел бы не тот
     * ответ, который выбрал.
     *
     * Завершение прохождения идёт через ту же очередь: иначе запись
     * черновика, начатая до «Завершить», могла закончиться уже после
     * удаления черновиков и оставить осиротевшую строку (M7).
     */
    private val draftWrites = Mutex()

    fun loadSession(sessionId: String) {

        if (sessionId.isBlank()) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = "Не указан идентификатор опроса"
                )
            }
            return
        }

        viewModelScope.launch {

            /*
             * Только факт открытия прохождения: ни названия опроса, ни
             * ответов в журнале нет.
             */
            Breadcrumbs.event("action:start_survey")

            _uiState.update {
                it.copy(
                    surveyId = sessionId,
                    isLoading = true,
                    error = null
                )
            }

            val survey = surveyRepository.loadSurvey(accountId, sessionId)

            if (survey == null) {
                Breadcrumbs.event("error:survey_not_found")

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Опрос не найден на устройстве"
                    )
                }
                return@launch
            }

            // Пользователь мог начать опрос раньше: продолжаем по уже
            // пройденному маршруту (при ветвлении «первый неотвеченный»
            // по порядку мог быть пропущенным вопросом).
            //
            // Черновики приводятся к текущему определению вопросов: ответ
            // прежней версии (подписи вариантов поменялись) не считается
            // ответом и не уходит на сервер «как будто его выбрали сейчас»
            // (см. [normalizedDrafts]).
            val drafts = survey.questions.normalizedDrafts(
                surveyRepository.loadDrafts(accountId, sessionId)
            )

            /*
             * Завершённый опрос дописывать нельзя: черновики при
             * завершении удаляются, а ответы уже лежат в очереди
             * отправки. Возвращать их на экран завершения не нужно —
             * пациент видит итог, а не введённые значения.
             */
            val answers = drafts

            /*
             * v270: прохождение завершено, а события «прохождение
             * завершено» в очереди нет — например, опрос закончили
             * сборкой до появления контракта. Ставим событие здесь:
             * экран итога открывают редко, запись идемпотентна, а
             * сервер узнаёт о завершении при следующей синхронизации.
             */
            if (survey.isCompleted) {
                runCatching {
                    surveyRepository.ensureCompletionQueued(
                        accountId = accountId,
                        surveyId = sessionId,
                        completedAt = survey.completedAt
                            ?: System.currentTimeMillis()
                    )
                }
            }

            val (currentIndex, history) = if (survey.isCompleted) {
                // Пройденный опрос открывается экраном завершения,
                // а не по вопросам.
                0 to emptyList<Int>()
            } else {
                resumePath(
                    questions = survey.questions,
                    rules = survey.rules,
                    drafts = answers
                )
            }

            val currentQuestion = survey.questions.getOrNull(currentIndex)

            val currentDraft =
                currentQuestion?.let { question ->
                    answers[question.surveyInstanceQuestionId]
                }

            answeredOnServer = survey.questionsAnswered

            _uiState.update {
                it.copy(
                    surveyId = sessionId,
                    surveyTypeName = survey.surveyType.displayName,
                    category = survey.category,
                    questions = survey.questions,
                    rules = survey.rules,
                    history = history,
                    answers = answers,
                    currentQuestionIndex = currentIndex,
                    selectedAnswer = currentQuestion?.answerFieldValue(currentDraft),
                    selectedOptions =
                        currentQuestion?.selectedOptionsIn(currentDraft).orEmpty(),
                    isLoading = false,
                    isCompleted = survey.isCompleted,
                    /*
                     * Адаптивный повтор: короткое прохождение объясняется
                     * бейджем на экране вопросов и строкой на экране
                     * завершения. Полный опрос и старый кэш дают false.
                     */
                    isFocused = survey.isFocused,
                    repeatCycleDays = survey.repeatCycleDays,
                    /*
                     * v289: «отвечено N из M» восстанавливается из
                     * черновиков ЭТОГО прохождения и из значения
                     * сервера в строке кэша. Раньше прогресс жил только
                     * в черновиках и нигде не сводился к числу.
                     */
                    progress = progressOf(
                        questions = survey.questions,
                        answers = answers,
                        history = history,
                        currentIndex = currentIndex,
                        answeredOnServer = survey.questionsAnswered
                    ),
                    error = null
                )
            }
        }
    }

    /**
     * Экран прохождения закрыт (v289).
     *
     * Если прохождение не завершено, а ответы уже есть, экранам под
     * оверлеем нужно об этом сказать: карточка на Главной и «Мои опросы»
     * показывают «Начат», статистика — «Отвечено 5 из 8», а строка кэша
     * хранит число ответов (`saveDraft`). Сигнал один на уход с экрана, а
     * не на каждый вопрос: `changes` перечитывает и списки с сервера.
     */
    fun onScreenClosed() {

        val state = _uiState.value

        if (state.isCompleted || state.answers.isEmpty()) return

        runCatching { surveyRepository.progressChanged() }
    }

    /**
     * Прогресс прохождения: ответы текущего маршрута против числа
     * вопросов (v289).
     *
     * Ответы брошенной ветки (пациент вернулся и ответил иначе) в
     * прогресс не идут: они не отправляются и в прохождении не
     * считаются (`AnswerSubmission`). Число вопросов — из определения, а
     * серверное значение подстраховывает старый кэш без вопросов.
     */
    private fun progressOf(
        questions: List<SurveyQuestionDto>,
        answers: Map<String, String>,
        history: List<Int>,
        currentIndex: Int,
        answeredOnServer: Int
    ): SurveyProgress {

        val route = AnswerSubmission.routeQuestionIds(
            questions = questions,
            route = history + currentIndex
        )

        val onRoute = answers.filterKeys { questionId -> questionId in route }

        return surveyProgress(
            drafts = onRoute,
            totalInDefinition = questions.size,
            totalOnServer = 0,
            answeredOnServer = answeredOnServer
        )
    }

    fun onAnswerSelected(answer: String) {

        // Завершённый опрос только читают: правок больше нет.
        if (_uiState.value.isCompleted) {
            return
        }

        _uiState.update {
            it.copy(selectedAnswer = answer)
        }
    }

    /**
     * Множественный выбор: отметка/снятие одного варианта.
     * Готовый ответ склеивается через "; " при переходе дальше.
     */
    fun onOptionToggled(option: String) {

        // Завершённый опрос только читают: правок больше нет.
        if (_uiState.value.isCompleted) {
            return
        }

        _uiState.update { state ->
            state.copy(
                selectedOptions = if (option in state.selectedOptions) {
                    state.selectedOptions - option
                } else {
                    state.selectedOptions + option
                }
            )
        }
    }

    fun onNextQuestion() {

        val state = _uiState.value

        val currentIndex = state.currentQuestionIndex
        val questions = state.questions

        if (questions.isEmpty()) {
            return
        }

        // Завершённый опрос только читают: «Далее» уже ничего не меняет.
        if (state.isCompleted) {
            return
        }

        /*
         * Быстрая защита от дублей (MOB-04): пока идёт сохранение
         * последнего ответа, второй «Далее/Завершить» создал бы ещё
         * один комплект ответов с новым client_id. Идемпотентность
         * сервера это не заменяет, но второй комплект не появляется.
         */
        if (state.isSaving) {
            return
        }

        val currentQuestion = questions.getOrNull(currentIndex) ?: return

        val answer = currentQuestion.answerFrom(
            selectedAnswer = state.selectedAnswer,
            selectedOptions = state.selectedOptions
        ) ?: return

        /* Ответ принят: ни текста вопроса, ни значения ответа не пишем. */
        Breadcrumbs.event("action:answer")

        // Время именно этого ответа: очередь отправки сохранит его вместе
        // с ответом (см. [answeredAt]).
        val answeredNow = System.currentTimeMillis()
        answeredAt[currentQuestion.surveyInstanceQuestionId] = answeredNow

        val updatedAnswers =
            state.answers + (currentQuestion.surveyInstanceQuestionId to answer)

        /*
         * Следующий вопрос — по правилам перехода (ветвление), а не
         * `index + 1`. Нет следующего — прохождение завершено; это не
         * `currentIndex == lastIndex`: ветка может пропустить последний
         * вопрос списка или увести вперёд.
         */
        val nextIndex = SurveyRouter.nextIndex(
            questions = questions,
            rules = state.rules,
            currentIndex = currentIndex,
            answer = answer,
            selectedOptions = state.selectedOptions
        )

        if (nextIndex == null) {

            /*
             * Завершение: последний ответ должен лечь в черновик ДО того,
             * как finishSurvey удалит все черновики опроса. Сохранять его
             * параллельно (fire-and-forget) нельзя — после удаления мог
             * остаться осиротевший черновик (M7), поэтому finishSurvey
             * сам дожидается записи черновика и только потом удаляет их.
             *
             * Маршрут передаётся целиком: ответы, набранные на брошенной
             * ветке (пациент вернулся и ответил иначе), в очередь
             * отправки не попадают (см. [AnswerSubmission.onRoute]).
             */
            val route = AnswerSubmission.routeQuestionIds(
                questions = questions,
                route = state.history + currentIndex
            )

            viewModelScope.launch {
                finishSurvey(
                    surveyId = state.surveyId,
                    questions = questions,
                    answers = updatedAnswers,
                    routeQuestionIds = route,
                    lastQuestionId = currentQuestion.surveyInstanceQuestionId,
                    lastAnswer = answer
                )
            }

        } else {

            // Черновик сохраняем сразу: даже если приложение выключат,
            // ответ уже на устройстве. Записи одного вопроса идут
            // строго по очереди ([draftWrites]).
            viewModelScope.launch {
                draftWrites.withLock {
                    surveyRepository.saveDraft(
                        accountId = accountId,
                        surveyId = state.surveyId,
                        questionId = currentQuestion.surveyInstanceQuestionId,
                        answer = answer
                    )
                }
            }

            /*
             * При прыжке вперёд черновики пропущенных вопросов не
             * удаляем: ответы уже лежат в `answers`, а «Назад» ведёт по
             * истории, а не по порядку индексов.
             */
            val nextQuestion = questions.getOrNull(nextIndex) ?: return

            val nextAnswer =
                updatedAnswers[nextQuestion.surveyInstanceQuestionId]

            _uiState.update {
                it.copy(
                    answers = updatedAnswers,
                    currentQuestionIndex = nextIndex,
                    history = state.history + currentIndex,
                    selectedAnswer = nextQuestion.answerFieldValue(nextAnswer),
                    selectedOptions =
                        nextQuestion.selectedOptionsIn(nextAnswer).orEmpty(),
                    /*
                     * «Отвечено N из M» растёт вместе с маршрутом: считаем
                     * по тем же ответам, что уйдут в очередь.
                     */
                    progress = progressOf(
                        questions = questions,
                        answers = updatedAnswers,
                        history = state.history + currentIndex,
                        currentIndex = nextIndex,
                        answeredOnServer = answeredOnServer
                    )
                )
            }
        }
    }

    fun onPreviousQuestion() {

        val state = _uiState.value

        // Завершённый опрос только читают: возвращаться некуда.
        if (state.isCompleted) {
            return
        }

        /*
         * Назад — по истории, а не `index - 1`: при ветвлении прохождение
         * могло прыгнуть вперёд, и предыдущий по списку вопрос не тот,
         * с которого пришли.
         */
        val previousIndex = state.history.lastOrNull() ?: return

        val previousQuestion =
            state.questions.getOrNull(previousIndex) ?: return

        val previousAnswer =
            previousQuestion.let {
                state.answers[it.surveyInstanceQuestionId]
            }

        _uiState.update {
            it.copy(
                currentQuestionIndex = previousIndex,
                history = state.history.dropLast(1),
                selectedAnswer = previousQuestion.answerFieldValue(previousAnswer),
                selectedOptions =
                    previousQuestion.selectedOptionsIn(previousAnswer).orEmpty()
            )
        }
    }

    /**
     * Продолжение прерванного прохождения: идём по сохранённым ответам
     * тем же маршрутом, что и при прохождении, и останавливаемся на
     * первом неотвеченном вопросе. Линейный «первый неотвеченный» не
     * подходит: при ветвлении пропущенные вопросы остаются без черновика
     * и пациент возвращался бы не туда.
     *
     * @return индекс текущего вопроса и история для «Назад»
     */
    private fun resumePath(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        drafts: Map<String, String>
    ): Pair<Int, List<Int>> {

        if (questions.isEmpty()) {
            return 0 to emptyList()
        }

        val history = mutableListOf<Int>()
        var index = 0
        var steps = 0

        /*
         * Маршрут не длиннее списка вопросов: ограничение защищает от
         * битого или циклического определения (сервер уже отфильтровал
         * правила, но кэш мог остаться с прежнего сервера).
         */
        while (steps < questions.size) {

            val question = questions[index]

            val draft = drafts[question.surveyInstanceQuestionId]
                ?: return index to history

            val next = SurveyRouter.nextIndex(
                questions = questions,
                rules = rules,
                currentIndex = index,
                answer = question.answerFieldValue(draft),
                selectedOptions = question.selectedOptionsIn(draft)
            ) ?: return index to history

            history += index
            index = next
            steps++
        }

        return index to history
    }

    /**
     * Завершение: ответы попадают в очередь отправки,
     * затем пробуем отправить их сразу (если сеть есть).
     *
     * Вместе с ответами `finishSurvey` ставит в очередь отдельное
     * событие «прохождение завершено» (v270,
     * `POST api/surveys/{instanceId}/complete`). Здесь его не
     * отправляют: тот же [syncCoordinator] сначала выгружает ответы
     * прохождения и только потом сообщает серверу о завершении —
     * поэтому в офлайне событие ждёт сети, как и ответы, а ошибки
     * `409`/`404` уже не влияют на экран: он показывает итог сразу
     * после локального завершения.
     *
     * @param routeQuestionIds вопросы текущего маршрута: ответы вне его —
     *        след брошенной ветки, на сервер они не уходят
     */
    private suspend fun finishSurvey(
        surveyId: String,
        questions: List<SurveyQuestionDto>,
        answers: Map<String, String>,
        routeQuestionIds: List<String>,
        lastQuestionId: String,
        lastAnswer: String
    ) {

        // Второй заход на уже идущее сохранение не нужен: он дал бы
        // второй комплект ответов (MOB-04).
        if (_uiState.value.isSaving) {
            return
        }

        Breadcrumbs.event("action:finish_survey")

        val routeAnswers = AnswerSubmission.onRoute(answers, routeQuestionIds)

        val savedAnswers = AnswerSubmission.toSavedAnswers(
            questions = questions,
            answers = routeAnswers,
            answeredAt = answeredAt,
            now = System.currentTimeMillis()
        )

        _uiState.update {
            it.copy(isSaving = true)
        }

        /*
         * Последний ответ сначала ложится черновиком и дожидается записи:
         * finishSurvey ниже удаляет ВСЕ черновики опроса в одной
         * транзакции. Сохрани черновик после удаления — остался бы
         * осиротевший черновик (M7). Запись best-effort: её сбой не
         * должен помешать завершению — ответы всё равно уйдут в очередь.
         *
         * Через [draftWrites] ждём и те записи, что были запущены
         * раньше: «Завершить» не должно обгонять незаписанный черновик.
         */
        val saved = draftWrites.withLock {
            runCatching {
                surveyRepository.saveDraft(
                    accountId = accountId,
                    surveyId = surveyId,
                    questionId = lastQuestionId,
                    answer = lastAnswer
                )
            }

            /*
             * Сохранение не должно ронять приложение: при ошибке
             * (битая схема, сбой шифрования) транзакция откатывается,
             * ответы остаются в черновиках, экран показывает ошибку
             * и опрос можно завершить повторно.
             */
            runCatching {
                surveyRepository.finishSurvey(
                    accountId = accountId,
                    surveyId = surveyId,
                    answers = savedAnswers
                )
            }.getOrDefault(false)
        }

        if (!saved) {

            Breadcrumbs.event("error:survey_save")

            _uiState.update {
                it.copy(
                    isSaving = false,
                    error = "Не удалось сохранить ответы на устройстве. " +
                            "Они остались в черновике — откройте опрос " +
                            "снова и завершите его ещё раз."
                )
            }

            return
        }

        _uiState.update {
            it.copy(
                answers = routeAnswers,
                selectedAnswer = null,
                selectedOptions = emptyList(),
                isSaving = false,
                isCompleted = true,
                /*
                 * Прогресс закрытого прохождения: отвечено всё, что
                 * было на маршруте. Экран итога его не показывает, но
                 * строка кэша (`finishSurvey`) и статистика говорят то
                 * же число.
                 */
                progress = SurveyProgress(
                    answered = routeAnswers.size,
                    total = questions.size
                )
            )
        }

        // Синхронизация сама решит, есть ли сеть.
        // Её сбой не должен ломать уже сохранённый результат.
        runCatching { syncCoordinator.syncNow() }
    }
}
