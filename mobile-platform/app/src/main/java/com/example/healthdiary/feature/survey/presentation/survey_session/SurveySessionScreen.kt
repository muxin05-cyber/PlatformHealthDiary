package com.example.healthdiary.feature.survey.presentation.survey_session

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.core.ui.components.SoftBackground
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.SyncCoordinator

import com.example.healthdiary.feature.survey.domain.SurveyKeyboard
import com.example.healthdiary.feature.survey.presentation.components.AnswerField
import com.example.healthdiary.feature.survey.presentation.components.FocusedRepeatBadge
import com.example.healthdiary.feature.survey.presentation.components.QuestionCard
import com.example.healthdiary.feature.survey.presentation.components.isAnswerReady
import com.example.healthdiary.feature.survey.presentation.components.selectedOptionsIn
import com.example.healthdiary.feature.survey.presentation.components.usesKeyboardInput

@Composable
fun SurveySessionScreen(
    sessionId: String,
    accountId: String,
    surveyRepository: SurveyRepository,
    syncCoordinator: SyncCoordinator,
    loadQuestionImage: suspend (String) -> Bitmap?,
    onFinish: () -> Unit,
    viewModel: SurveySessionViewModel = viewModel(
        // Ключ по опросу: у каждого прохождения своя ViewModel,
        // иначе состояние предыдущего опроса могло бы «просочиться».
        key = "survey_$sessionId",
        factory = viewModelFactory {
            SurveySessionViewModel(
                accountId = accountId,
                surveyRepository = surveyRepository,
                syncCoordinator = syncCoordinator
            )
        }
    )
) {

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(sessionId) {
        viewModel.loadSession(sessionId)
    }

    /*
     * ── Клавиатура на служебных экранах (v289) ──────────────────────
     *
     * Экран завершения, ошибка, пустой опрос и загрузка не принимают
     * ввод: клавиатуру и фокус там нужно снимать явно. До этой правки
     * этого не делал никто, и отложенный запрос фокуса из поля ответа
     * успевал сработать уже поверх «Опрос завершён» — клавиатура
     * «вылезала» на итоговом экране.
     */
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    val hideKeyboard = SurveyKeyboard.shouldHideOnScreen(
        isCompleted = uiState.isCompleted,
        isLoading = uiState.isLoading,
        hasError = uiState.error != null,
        questionsEmpty = uiState.questions.isEmpty()
    )

    LaunchedEffect(hideKeyboard) {

        if (!hideKeyboard) return@LaunchedEffect

        /* Сначала фокус, потом IME: сброс фокуса сам закрывает клавиатуру. */
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    /*
     * Уход с экрана прохождения (вкладка «Назад», закрытие опроса):
     * клавиатура не должна остаться открытой поверх списка опросов, а
     * экраны под оверлеем должны узнать о сохранённых ответах (v289).
     */
    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            viewModel.onScreenClosed()
        }
    }

    SoftBackground {

        when {

            uiState.isLoading -> {

                LoadingSurveyScreen()
            }

            uiState.error != null -> {

                SurveyErrorScreen(
                    message = uiState.error
                        ?: "Не удалось загрузить опрос",
                    onBack = onFinish
                )
            }

            uiState.isCompleted -> {

                SurveyCompletedScreen(
                    focusedLine = uiState.focusedCompletedLine,
                    onFinish = onFinish
                )
            }

            uiState.questions.isEmpty() -> {

                EmptySurveyScreen(
                    onBack = onFinish
                )
            }

            else -> {

                SurveyQuestionScreen(
                    uiState = uiState,
                    loadQuestionImage = loadQuestionImage,
                    onBack = onFinish,
                    onPrevious = viewModel::onPreviousQuestion,
                    onAnswerSelected = viewModel::onAnswerSelected,
                    onOptionToggled = viewModel::onOptionToggled,
                    onNext = viewModel::onNextQuestion
                )
            }
        }
    }
}

/**
 * Экран прохождения опроса.
 *
 * Что сделано «живым»: анимированный прогресс и точки-индикаторы,
 * плавная смена вопросов с направлением (вперёд/назад), выделение
 * ответа с лёгким увеличением и тактильной отдачей.
 */
@Composable
private fun SurveyQuestionScreen(
    uiState: SurveySessionUiState,
    loadQuestionImage: suspend (String) -> Bitmap?,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onAnswerSelected: (String) -> Unit,
    onOptionToggled: (String) -> Unit,
    onNext: () -> Unit
) {

    if (uiState.questions.isEmpty()) {
        return
    }

    /*
     * Прогресс — в процентах, а не «вопрос 3 из 10»: при ветвлении
     * число вопросов на маршруте зависит от ответов, и счётчик
     * показывал бы неверный знаменатель. Процент пересчитывается
     * по мере изменения маршрута (см. `SurveySessionUiState`).
     *
     * v262: значение считается один раз на смену вопроса, а не на
     * каждую перерисовку. `progressPercent` обходит маршрут
     * (`SurveyRouter.remainingRouteLength`) — при вводе текста это
     * происходило на каждый символ.
     */
    val progressPercent = remember(
        uiState.questions,
        uiState.rules,
        uiState.currentQuestionIndex,
        uiState.history
    ) {
        uiState.progressPercent
    }

    val progress = progressPercent / 100f

    val isFirstQuestion = uiState.history.isEmpty()

    /*
     * «Завершить» — когда по правилам ветвления следующего вопроса нет,
     * а не когда текущий последний по списку: ветка может пропустить
     * вопросы, и последний по порядку не будет последним на маршруте.
     *
     * v262: тоже запоминается по входным данным ответа, а не считается
     * на каждый кадр.
     */
    val isLastQuestion = remember(
        uiState.questions,
        uiState.rules,
        uiState.currentQuestionIndex,
        uiState.selectedAnswer,
        uiState.selectedOptions
    ) {
        !uiState.hasNextQuestion
    }

    val currentQuestion = uiState.questions.getOrNull(uiState.currentQuestionIndex)

    /*
     * ── Черновик поля ответа (v262) ──────────────────────────────────
     *
     * Ввод текста/числа раньше на каждый символ уходил во ViewModel:
     * `selectedAnswer` менялся, `SurveySessionUiState` пересобирался, и
     * перерисовывался ВЕСЬ экран — шапка, полоса прогресса, карточка
     * вопроса, список вариантов и футер. На слабых телефонах это
     * читалось как «поле ввода лагает».
     *
     * Теперь символ пишется в локальный черновик: перерисовывается только
     * само поле, а во ViewModel ответ уходит в момент нажатия
     * «Далее/Завершить» (экран вызывает `onAnswerSelected(answerDraft.text)`
     * прямо перед переходом). Готовность кнопки считается из черновика
     * (см. [SurveyFooter]).
     *
     * Черновик принадлежит вопросу: при переходе к другому вопросу он
     * создаётся заново из сохранённого ответа, поэтому «Назад» и
     * возврат после перезапуска показывают прежнее значение.
     */
    val answerDraft = remember(currentQuestion?.surveyInstanceQuestionId) {
        SurveyAnswerDraft(uiState.selectedAnswer.orEmpty())
    }

    /*
     * ── Клавиатура при смене вопроса (v289) ────────────────────────
     *
     * Вопрос с вариантами или шкалой ввода не принимает: оставшуюся от
     * текстового вопроса клавиатуру нужно убрать и снять фокус, иначе
     * она висит поверх списка вариантов, а первое касание уходит в IME.
     *
     * Переход «текст → текст» сюда не попадает: поле ответа — один узел
     * на всё прохождение, и фокус с него не снимается (в этом и была
     * причина «мигания» клавиатуры на каждом «Далее»).
     */
    val sessionKeyboard = LocalSoftwareKeyboardController.current
    val sessionFocus = LocalFocusManager.current

    LaunchedEffect(currentQuestion?.surveyInstanceQuestionId) {

        if (!SurveyKeyboard.shouldHideForKeylessQuestion(currentQuestion)) {
            return@LaunchedEffect
        }

        sessionFocus.clearFocus(force = true)
        sessionKeyboard?.hide()
    }

    /*
     * Готов ли ответ на текущий вопрос прямо сейчас, с учётом
     * несохранённого черновика. Читает состояние черновика — значит,
     * вызывать её можно только внутри дочернего компонента
     * ([SurveyFooter]), иначе перерисовывался бы весь экран.
     */
    val readiness: () -> Boolean = {

        val question = currentQuestion

        question != null && question.isAnswerReady(
            selectedAnswer = if (question.usesKeyboardInput()) {
                answerDraft.text
            } else {
                uiState.selectedAnswer
            },
            selectedOptions = uiState.selectedOptions
        ) && !uiState.isSaving
    }

    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(
            durationMillis = 420,
            easing = FastOutSlowInEasing
        ),
        label = "surveyProgress"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            /*
             * Отступ от системной панели навигации: иначе кнопки
             * «Назад/Далее» упирались в самый низ экрана и визуально
             * накладывались на системную панель.
             */
            .navigationBarsPadding()
            /*
             * Клавиатура. `adjustResize` в манифесте поднимает окно
             * не на всех версиях: начиная с Android 15 (проект
             * собирается с targetSdk 36) окно рисуется «под» системными
             * панелями, и без отступа IME поле ответа и кнопки уезжали
             * за клавиатуру — казалось, что она «не открылась».
             * На старых версиях, где окно ужимает сама система,
             * отступ IME равен нулю, поэтому двойного отступа нет.
             */
            .imePadding()
            .padding(
                horizontal = 8.dp,
                vertical = 16.dp
            )
    ) {

        // ── Верхняя строка: назад, тип и категория опроса ──────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            IconButton(
                onClick = {
                    if (isFirstQuestion) {
                        onBack()
                    } else {
                        onPrevious()
                    }
                }
            ) {

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Назад",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = if (uiState.surveyTypeName.isBlank()) {
                        "Опрос"
                    } else {
                        "${uiState.surveyTypeName} опрос"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (uiState.category.isNotBlank()) {

                    Text(
                        text = uiState.category,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        /*
         * Адаптивный повтор: короткое прохождение объясняет бейдж с
         * подсказкой. У полного опроса и у ответа старого сервера
         * (поля нет) блока нет — экран остаётся прежним.
         */
        val focusedBadgeTitle = uiState.focusedBadgeTitle

        if (focusedBadgeTitle != null) {

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            FocusedRepeatBadge(
                title = focusedBadgeTitle,
                hint = uiState.focusedHint.orEmpty()
            )
        }

        Spacer(
            modifier = Modifier.height(14.dp)
        )

        /*
         * Полоса выполнения и процент справа от неё. Процент — та же
         * оценка маршрута, что и у полосы, поэтому они не расходятся.
         * Ширина под подпись фиксирована, чтобы полоса не «дёргалась»
         * при смене 9 % → 10 %.
         */
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .weight(1f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                /* Токены темы: в тёмной теме светлая дорожка прогресса
                   выглядела ярче самого прогресса. */
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(
                modifier = Modifier.width(10.dp)
            )

            Text(
                text = "$progressPercent%",
                modifier = Modifier.width(42.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End
            )
        }

        /*
         * ── «Отвечено N из M» (v289) ───────────────────────────────────
         *
         * Процент говорит, далеко ли до конца маршрута, а эта строка —
         * сколько ответов уже получено из скольких вопросов. Раньше
         * такого факта на экране не было вовсе: прогресс незавершённого
         * прохождения жил только в черновиках, и вернувшийся пациент
         * видел «0 из 8», хотя на платформе прогресс был. Значение
         * приходит из состояния (ответы маршрута + серверное число),
         * поэтому переживает перезапуск и синхронизацию.
         */
        val answerProgress = uiState.progress

        Spacer(
            modifier = Modifier.height(6.dp)
        )

        Text(
            text = answerProgress.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(
            modifier = Modifier.height(14.dp)
        )

        // ── Вопрос с плавной сменой ────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(10.dp)
        ) {

            /*
             * Прокрутка общая на вопрос и поле ответа: карточка вопроса
             * анимируется, а поле — постоянный узел (v289).
             */
            val scrollState = rememberScrollState()

            LaunchedEffect(currentQuestion?.surveyInstanceQuestionId) {
                /* Новый вопрос открывается сверху, а не «на середине». */
                scrollState.scrollTo(0)
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
            ) {

                AnimatedContent(
                    targetState = uiState.currentQuestionIndex,
                    transitionSpec = {

                        val direction = if (targetState > initialState) 1 else -1

                        (
                                slideInHorizontally(
                                    animationSpec = tween(durationMillis = 260)
                                ) { width -> direction * width / 4 } +
                                        fadeIn(animationSpec = tween(durationMillis = 200))
                                ) togetherWith (
                                slideOutHorizontally(
                                    animationSpec = tween(durationMillis = 220)
                                ) { width -> -direction * width / 4 } +
                                        fadeOut(animationSpec = tween(durationMillis = 160))
                                )
                    },
                    label = "questionTransition"
                ) { index ->

                    val question = uiState.questions.getOrNull(index)

                    if (question != null) {

                        val isCurrentQuestion =
                            index == uiState.currentQuestionIndex

                        val selectedAnswer =
                            uiState.answers[question.surveyInstanceQuestionId]
                                ?: uiState.selectedAnswer
                                    .takeIf { isCurrentQuestion }

                        val selectedOptions = if (isCurrentQuestion) {
                            uiState.selectedOptions
                        } else {
                            question.selectedOptionsIn(
                                uiState.answers[question.surveyInstanceQuestionId]
                            )
                        }

                        /*
                         * key по идентификатору вопроса: уходящая карточка
                         * принадлежит конкретному вопросу, а не позиции в
                         * анимации. При ветвлении (один и тот же индекс —
                         * разные вопросы) Compose иначе переиспользовал бы
                         * узел.
                         */
                        key(question.surveyInstanceQuestionId) {

                            QuestionCard(
                                question = question,
                                selectedAnswer = selectedAnswer,
                                selectedOptions = selectedOptions,
                                loadImage = loadQuestionImage,
                                onAnswerSelected = onAnswerSelected,
                                onOptionToggled = onOptionToggled
                            )
                        }
                    }
                }

                /*
                 * Поле ручного ответа — ОДИН узел на всё прохождение, вне
                 * анимируемого блока (v289). Пока поле жило внутри
                 * карточки, каждый переход между вопросами уничтожал его
                 * вместе с фокусом: IME закрывался и открывался заново —
                 * это и читалось как «клавиатура лагает при переключении».
                 *
                 * Черновик при этом принадлежит вопросу (создаётся заново
                 * из сохранённого ответа), поэтому «Назад» и возврат
                 * после перезапуска показывают прежнее значение.
                 */
                val answerQuestion = currentQuestion

                if (answerQuestion != null &&
                    SurveyKeyboard.needsKeyboard(answerQuestion)
                ) {

                    Spacer(
                        modifier = Modifier.height(18.dp)
                    )

                    AnswerField(
                        question = answerQuestion,
                        draft = answerDraft,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier.height(16.dp)
        )

        /*
         * Футер вынесен в отдельный компонент (v262): он читает
         * состояние черновика, и перерисовываться должен только он, а не
         * весь экран с карточкой вопроса. Подробности — в [SurveyFooter].
         *
         * Ответ из черновика сначала уходит во ViewModel («фиксируем»),
         * и только потом выполняется переход: `onNextQuestion` читает
         * ответ из состояния, и без фиксации увидел бы пустое поле.
         */
        SurveyFooter(
            showBack = uiState.canGoBack,
            isLastQuestion = isLastQuestion,
            readiness = readiness,
            /*
             * «Назад» тоже фиксирует черновик: иначе набранный текст
             * пропадал бы при возврате к вопросу (раньше он сразу жил в
             * состоянии, и такого не было).
             */
            onPrevious = {
                if (currentQuestion?.usesKeyboardInput() == true) {
                    onAnswerSelected(answerDraft.text)
                }

                onPrevious()
            },
            onNext = {
                /*
                 * Фиксируем черновик перед переходом: `onNextQuestion`
                 * читает ответ из состояния, и без этого шага введённый
                 * текст потерялся бы при нажатии «Далее».
                 */
                if (currentQuestion?.usesKeyboardInput() == true) {
                    onAnswerSelected(answerDraft.text)
                }

                onNext()
            }
        )
    }
}

/**
 * Футер прохождения: «Назад» слева, «Далее/Завершить» справа.
 *
 * Кнопки компактные — по ширине подписи, а не растянутые на весь экран:
 * действие одно, и оно не должно занимать полстроки.
 *
 * Почему отдельный компонент. Готовность кнопки зависит от того, что
 * пациент печатает **сейчас**, то есть от локального черновика, а не от
 * состояния ViewModel. Если бы экран читал это состояние сам, каждый
 * введённый символ перерисовывал бы весь экран (шапку, прогресс,
 * карточку). Здесь состояние читается внутри футера — перерисовывается
 * только он.
 *
 * @param readiness готов ли ответ прямо сейчас (читает черновик)
 */
@Composable
private fun SurveyFooter(
    showBack: Boolean,
    isLastQuestion: Boolean,
    readiness: () -> Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {

    /*
     * Единственное место, где читается локальный черновик при вводе:
     * значение передаётся в `enabled` в этом же составе.
     */
    val canProceed = readiness()

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        if (showBack) {

            OutlinedButton(
                onClick = onPrevious,
                modifier = Modifier.height(Dimens.smallButtonHeight),
                shape = RoundedCornerShape(15.dp),
                contentPadding = PaddingValues(horizontal = 18.dp)
            ) {

                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )

                Spacer(
                    modifier = Modifier.width(8.dp)
                )

                Text(
                    text = "Назад"
                )
            }
        }

        // Пружина футера: «Назад» прижата к левому краю,
        // «Далее» — к правому.
        Spacer(
            modifier = Modifier.weight(1f)
        )

        Button(
            onClick = onNext,
            enabled = canProceed,
            modifier = Modifier.height(Dimens.smallButtonHeight),
            shape = RoundedCornerShape(15.dp),
            contentPadding = PaddingValues(horizontal = 20.dp)
        ) {

            Text(
                text = if (isLastQuestion) {
                    "Завершить"
                } else {
                    "Далее"
                }
            )

            Spacer(
                modifier = Modifier.width(8.dp)
            )

            Icon(
                imageVector =
                    if (isLastQuestion) {
                        Icons.Outlined.CheckCircle
                    } else {
                        Icons.AutoMirrored.Filled.ArrowForward
                    },
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun LoadingSurveyScreen() {

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {

        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun EmptySurveyScreen(
    onBack: () -> Unit
) {

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {

        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text(
                text = "Вопросов нет",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(
                modifier = Modifier.height(8.dp)
            )

            Text(
                text = "В этом опросе пока нет доступных вопросов.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(
                modifier = Modifier.height(22.dp)
            )

            Button(
                onClick = onBack,
                shape = RoundedCornerShape(15.dp)
            ) {

                Text(
                    text = "Вернуться"
                )
            }
        }
    }
}

@Composable
private fun SurveyErrorScreen(
    message: String,
    onBack: () -> Unit
) {

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {

        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Text(
                text = "Не удалось открыть опрос",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(
                modifier = Modifier.height(10.dp)
            )

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(
                modifier = Modifier.height(22.dp)
            )

            Button(
                onClick = onBack,
                shape = RoundedCornerShape(15.dp)
            ) {

                Text(
                    text = "Вернуться"
                )
            }
        }
    }
}

/**
 * Финальный экран: галочка «выпрыгивает» пружиной, ниже — итог
 * прохождения и что будет с ответами дальше.
 *
 * Ответы здесь не показываются: после завершения прохождение закрыто,
 * а введённые значения пациенту на экране завершения не нужны — их
 * уже получили врач и статистика. Поэтому нет ни списка
 * «вопрос — ответ», ни счётчика ответов, ни кнопок «Назад»/
 * «Изменить»: завершённый опрос не редактируется, и экран говорит об
 * этом одной спокойной строкой крупным шрифтом.
 *
 * @param focusedLine строка «Это было короткое прохождение…»; null —
 *        прохождение полное, и строки нет
 */
@Composable
private fun SurveyCompletedScreen(
    focusedLine: String?,
    onFinish: () -> Unit
) {

    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        visible = true
    }

    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.6f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "completedScale"
    )

    val contentAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 350),
        label = "completedAlpha"
    )

    /*
     * Содержимое короткое, но прокрутка остаётся: в альбомной
     * ориентации и при крупном системном шрифте карточка выше экрана,
     * а кнопка «Вернуться на главную» должна оставаться доступной.
     */
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Box(
                modifier = Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    modifier = Modifier.size(54.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(
                modifier = Modifier.height(22.dp)
            )

            /*
             * Общий модификатор подписей: ширина на всю карточку, чтобы
             * текст честно центрировался, и мягкое появление вместе
             * с галочкой.
             */
            val fadeModifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = contentAlpha }

            Text(
                text = "Опрос завершён",
                modifier = fadeModifier,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 23.sp,
                    lineHeight = 30.sp
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            Text(
                text = "Спасибо за ваши ответы. Они уйдут на сервер " +
                        "автоматически, как только появится интернет.",
                modifier = fadeModifier,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            /*
             * Короткое прохождение: одна строка объясняет, почему
             * вопросов было меньше. Полный опрос строку не показывает.
             */
            focusedLine?.let { line ->

                Spacer(
                    modifier = Modifier.height(12.dp)
                )

                Text(
                    text = line,
                    modifier = fadeModifier,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(
                modifier = Modifier.height(20.dp)
            )

            Text(
                text = "Изменить ответы после завершения нельзя",
                modifier = fadeModifier,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(
                modifier = Modifier.height(26.dp)
            )

            Button(
                onClick = onFinish,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Dimens.buttonHeight),
                shape = RoundedCornerShape(15.dp)
            ) {

                Text(
                    text = "Вернуться на главную"
                )
            }
        }
    }
}
