package com.example.healthdiary.feature.onboarding.presentation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AccountBox
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.BrandEmblem
import com.example.healthdiary.core.ui.components.LocalAppBackgroundProvided
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.theme.softInfoContainer
import com.example.healthdiary.core.ui.theme.softSuccessContainer
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.feature.auth.presentation.components.AuthTextField
import com.example.healthdiary.feature.onboarding.domain.OnboardingSaver
import com.example.healthdiary.feature.onboarding.domain.OnboardingStartup
import com.example.healthdiary.feature.onboarding.domain.OnboardingValidation
import com.example.healthdiary.feature.profile.presentation.components.AddDiseaseDialog
import com.example.healthdiary.feature.profile.presentation.components.DiseaseChips
import kotlinx.coroutines.launch


/**
 * Онбординг нового пользователя: **один** шаг «О себе».
 *
 * Показывается после входа, пока аккаунт его не прошёл (флаг — в
 * `OnboardingFlags`), и занимает место Главной: пациент сначала
 * рассказывает о себе, а не попадает в пустой экран. Кнопка
 * «Продолжить» сразу завершает онбординг: профиль записан, отметка
 * поставлена, открыта Главная. «Пропустить» вверху справа тоже
 * считается прохождением — вернуться сюда он уже не сможет.
 *
 * Перед показом экран коротко «думает»: если профиль с сервера уже
 * содержит имя и фамилию (пациент переустановил приложение), шаг
 * считается пройденным и не показывается вовсе
 * ([OnboardingStartup]). Пока решение не принято, вместо формы виден
 * индикатор — онбординг не «мигает».
 *
 * Инструкции «Как пользоваться» на этом экране больше нет: её слайды
 * открываются из «Настройки → О приложении → Как пользоваться»
 * ([HowToUseScreen]) — и после регистрации, и в любой другой момент.
 *
 * Экран собран на тех же элементах, что вход и регистрация: фон с
 * листьями, эмблема, поля `AuthTextField`, кнопки того же радиуса.
 * Поэтому переход «регистрация → вход → онбординг → Главная» не
 * меняет оформление посреди потока.
 *
 * @param startup решает, нужен ли шаг (отметка на устройстве или
 *        заполненный профиль с сервера)
 * @param onProfileSaved просьба синхронизировать профиль: данные
 *        «О себе» пишутся в него ещё до Главной, чтобы попасть на
 *        сервер при первой возможности
 * @param onFinished онбординг пройден (или пропущен) — открыть Главную
 */
@Composable
fun OnboardingScreen(
    accountId: String,
    saver: OnboardingSaver,
    startup: OnboardingStartup,
    fallbackDisplayName: String,
    onProfileSaved: suspend () -> Unit,
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = viewModel(
        key = "onboarding_$accountId",
        factory = viewModelFactory {
            OnboardingViewModel(
                accountId = accountId,
                saver = saver,
                startup = startup,
                fallbackDisplayName = fallbackDisplayName,
                onProfileSaved = onProfileSaved
            )
        }
    )
) {

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    /*
     * Закрываем экран ровно один раз: флаг в состоянии меняется один
     * раз, а повторный вызов пересоздал бы переход на Главную.
     */
    LaunchedEffect(uiState.isFinished) {
        if (uiState.isFinished) onFinished()
    }

    OnboardingContent(
        state = uiState,
        onFirstNameChanged = viewModel::onFirstNameChanged,
        onSecondNameChanged = viewModel::onSecondNameChanged,
        onAgeChanged = viewModel::onAgeChanged,
        onCityChanged = viewModel::onCityChanged,
        onDiseaseAdded = viewModel::onDiseaseAdded,
        onDiseaseRemoved = viewModel::onDiseaseRemoved,
        onNext = viewModel::onNext,
        onSkip = viewModel::onSkip
    )
}

@Composable
private fun OnboardingContent(
    state: OnboardingUiState,
    onFirstNameChanged: (String) -> Unit,
    onSecondNameChanged: (String) -> Unit,
    onAgeChanged: (String) -> Unit,
    onCityChanged: (String) -> Unit,
    onDiseaseAdded: (String) -> Unit,
    onDiseaseRemoved: (String) -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit
) {

    var showAddDisease by remember { mutableStateOf(false) }

    /*
     * «Пропустить» доступно всегда, кроме момента записи профиля:
     * предзаполнение шага ему не нужно. Кнопка шага ждёт готовности
     * полей — иначе «Продолжить» нажали бы раньше, чем известны старые
     * значения профиля.
     */
    val buttonsEnabled = !state.isSaving && !state.isLoading

    AppBackground(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                /*
                 * Один отступ на все системные края сразу: строку
                 * состояния, панель навигации и клавиатуру. Иначе
                 * клавиатура перекрывала бы поля «О себе», а
                 * «навигация + IME» давали бы двойной отступ.
                 */
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {

            // ── Шапка: эмблема и «Пропустить» ───────────────────────

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.screenPadding, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {

                BrandEmblem(
                    size = 32.dp,
                    tint = MaterialTheme.colorScheme.secondary
                )

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = "Дневник здоровья",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = onSkip,
                    enabled = !state.isSaving,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "Пропустить",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            if (state.isLoading) {

                ProfileCheckIndicator(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {

                /*
                 * Шаг «О себе» прокручивается, кнопка внизу стоит на
                 * месте: на маленьком экране с открытой клавиатурой до
                 * неё всё равно можно дотянуться.
                 */
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Dimens.screenPadding)
                ) {

                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = "Давайте знакомиться",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Пара слов о себе — и можно начинать. " +
                                "Инструкция «Как пользоваться» — в настройках.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    AboutMeStep(
                        state = state,
                        onFirstNameChanged = onFirstNameChanged,
                        onSecondNameChanged = onSecondNameChanged,
                        onAgeChanged = onAgeChanged,
                        onCityChanged = onCityChanged,
                        onDiseaseRemoved = onDiseaseRemoved,
                        onAddDiseaseClick = { showAddDisease = true }
                    )

                    Spacer(modifier = Modifier.height(24.dp))
                }

                // ── Кнопка шага ─────────────────────────────────────

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = Dimens.screenPadding,
                            vertical = 12.dp
                        )
                ) {

                    Button(
                        onClick = onNext,
                        enabled = buttonsEnabled,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(Dimens.buttonRadius)
                    ) {

                        if (state.isSaving) {

                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {

                            Text(
                                text = OnboardingSteps.CONTINUE_BUTTON,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 16.sp
                                ),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDisease) {

        AddDiseaseDialog(
            onDismiss = { showAddDisease = false },
            onConfirm = { disease ->
                onDiseaseAdded(disease)
                showAddDisease = false
            }
        )
    }
}

/**
 * «Профиль проверяется»: вместо формы шага — индикатор и объяснение.
 *
 * Появляется на секунду при входе: приложение смотрит, есть ли уже
 * заполненный профиль на сервере, и решает, показывать ли «О себе».
 * Без этого объяснения короткий индикатор читался бы как зависание.
 */
@Composable
private fun ProfileCheckIndicator(modifier: Modifier = Modifier) {

    Box(
        modifier = modifier.padding(horizontal = Dimens.screenPadding),
        contentAlignment = Alignment.Center
    ) {

        Column(horizontalAlignment = Alignment.CenterHorizontally) {

            CircularProgressIndicator(
                modifier = Modifier.size(34.dp),
                strokeWidth = 3.dp
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Загружаем профиль…",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Если данные уже есть на сервере, вводить их " +
                        "заново не придётся",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Шаг 1: имя, фамилия, возраст, город и (по желанию) хронические
 * заболевания.
 *
 * Имя и фамилия обязательны: врач в кабинете видит пациента как «имя
 * фамилия», поэтому без фамилии профиль был бы неполным. Подсказка
 * [com.example.healthdiary.feature.onboarding.domain.OnboardingValidation.NAME_HINT]
 * объясняет, зачем второе поле, — иначе оно выглядело бы формальностью.
 *
 * Поля — те же [AuthTextField], что на входе и регистрации: экран
 * продолжает тот же поток, и второй набор «почти таких же» полей
 * выглядел бы как другое приложение. Возраст набирается числом, но
 * проверяется [com.example.healthdiary.feature.onboarding.domain.OnboardingValidation]:
 * пустое поле допустимо, а «0» или «300» — ошибка с понятным текстом.
 */
@Composable
private fun AboutMeStep(
    state: OnboardingUiState,
    onFirstNameChanged: (String) -> Unit,
    onSecondNameChanged: (String) -> Unit,
    onAgeChanged: (String) -> Unit,
    onCityChanged: (String) -> Unit,
    onDiseaseRemoved: (String) -> Unit,
    onAddDiseaseClick: () -> Unit
) {

    val editable = !state.isSaving && !state.isLoading

    AuthTextField(
        value = state.firstName,
        onValueChange = onFirstNameChanged,
        label = "Имя",
        placeholder = "Как вас зовут",
        leadingIcon = Icons.Outlined.Person,
        error = state.firstNameError,
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Next,
        enabled = editable
    )

    Spacer(modifier = Modifier.height(Dimens.elementSpacing))

    AuthTextField(
        value = state.secondName,
        onValueChange = onSecondNameChanged,
        label = "Фамилия",
        placeholder = "Как в медицинской карте",
        leadingIcon = Icons.Outlined.AccountBox,
        error = state.secondNameError,
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Next,
        enabled = editable
    )

    Spacer(modifier = Modifier.height(6.dp))

    Text(
        text = OnboardingValidation.NAME_HINT,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(Dimens.elementSpacing))

    AuthTextField(
        value = state.age,
        onValueChange = onAgeChanged,
        label = "Возраст",
        placeholder = "Необязательно",
        leadingIcon = Icons.Outlined.Badge,
        error = state.ageError,
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Next,
        enabled = editable
    )

    Spacer(modifier = Modifier.height(Dimens.elementSpacing))

    AuthTextField(
        value = state.city,
        onValueChange = onCityChanged,
        label = "Город",
        placeholder = "Необязательно",
        leadingIcon = Icons.Outlined.LocationOn,
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Done,
        enabled = editable
    )

    Spacer(modifier = Modifier.height(22.dp))

    Text(
        text = "Хронические заболевания",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface
    )

    Spacer(modifier = Modifier.height(4.dp))

    Text(
        text = "Необязательно. Поможет врачу подобрать опросы по делу",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    if (state.diseases.isNotEmpty()) {

        Spacer(modifier = Modifier.height(10.dp))

        DiseaseChips(
            diseases = state.diseases,
            onRemoveDisease = onDiseaseRemoved,
            enabled = editable
        )
    }

    TextButton(
        onClick = onAddDiseaseClick,
        enabled = editable,
        contentPadding = PaddingValues(
            horizontal = 8.dp,
            vertical = 0.dp
        ),
        modifier = Modifier.heightIn(min = 48.dp)
    ) {

        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )

        Spacer(modifier = Modifier.width(6.dp))

        Text(
            text = "Добавить заболевание",
            style = MaterialTheme.typography.labelLarge
        )
    }

    Spacer(modifier = Modifier.height(4.dp))

    Text(
        text = "Всё это можно изменить позже в профиле",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * Экран «Как пользоваться»: три слайда с нарисованными макетами.
 *
 * Раньше это был второй шаг онбординга после регистрации. Теперь
 * онбординг — только «О себе», а инструкция открывается из
 * «Настройки → О приложении → Как пользоваться»
 * ([HowToUseContent.SETTINGS_TITLE]) и в любой другой момент.
 *
 * Управление прежнее: свайп, точки-индикаторы, «Назад» и «Далее»,
 * на последнем слайде — «Понятно» (закрывает экран). «Готово» в шапке
 * и системная «Назад» на первом слайде тоже закрывают экран.
 *
 * @param onClose закрыть экран и вернуться в настройки
 */
@Composable
fun HowToUseScreen(onClose: () -> Unit) {

    val slides = rememberPagerState(
        pageCount = { HowToUseContent.slideCount }
    )

    LaunchedEffect(Unit) {
        Breadcrumbs.event("screen:howto")
    }

    val scope = rememberCoroutineScope()

    val isLastSlide = slides.currentPage == HowToUseContent.slideCount - 1

    /*
     * Системная «Назад»: на слайдах — к предыдущему, на первом —
     * закрыть экран. Иначе жест выхода из приложения срабатывал бы
     * прямо из инструкции.
     */
    BackHandler {
        if (slides.currentPage > 0) {
            scope.launch {
                slides.animateScrollToPage(slides.currentPage - 1)
            }
        } else {
            onClose()
        }
    }

    /*
     * Настройки лежат внутри общего фона вкладок и сообщают об этом
     * через CompositionLocal. Инструкция — отдельный полноэкранный
     * слой: ей нужен собственный непрозрачный фон, иначе сквозь неё
     * были бы видны строки настроек.
     */
    CompositionLocalProvider(LocalAppBackgroundProvided provides false) {

    AppBackground(
        modifier = Modifier
            .fillMaxSize()
            /*
             * Экран полноэкранный поверх настроек. Пустые места
             * перехватывают нажатия: иначе тап по фону инструкции
             * «проваливался» бы в строку настроек под ней.
             */
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { }
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Dimens.screenPadding, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {

                BrandEmblem(
                    size = 32.dp,
                    tint = MaterialTheme.colorScheme.secondary
                )

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = HowToUseContent.SCREEN_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1
                )

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = "Готово",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            InstructionSlides(
                slides = slides,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )

            // ── Кнопки листания ─────────────────────────────────────

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = Dimens.screenPadding,
                        vertical = 12.dp
                    ),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            slides.animateScrollToPage(slides.currentPage - 1)
                        }
                    },
                    enabled = slides.currentPage > 0,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    shape = RoundedCornerShape(Dimens.buttonRadius)
                ) {
                    Text(
                        text = "Назад",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 16.sp
                        )
                    )
                }

                Button(
                    onClick = {
                        if (isLastSlide) {
                            onClose()
                        } else {
                            scope.launch {
                                slides.animateScrollToPage(
                                    slides.currentPage + 1
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    shape = RoundedCornerShape(Dimens.buttonRadius)
                ) {
                    Text(
                        text = if (isLastSlide) "Понятно" else "Далее",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 16.sp
                        ),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
    }
}

/**
 * Инструкция: горизонтальный pager со слайдами и точки-индикаторы.
 *
 * Свайп, точки и кнопки внизу двигают одну и ту же страницу. Кнопки
 * нарисованы вне pager'а, поэтому состояние страницы приходит сюда
 * параметром (см. [HowToUseScreen]).
 */
@Composable
private fun InstructionSlides(
    slides: PagerState,
    modifier: Modifier = Modifier
) {

    Column(modifier = modifier) {

        HorizontalPager(
            state = slides,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            /* Соседний слайд готов заранее — свайп не «подгружает» его. */
            beyondViewportPageCount = 1
        ) { page ->

            InstructionSlidePage(slide = HowToUseContent.slides[page])
        }

        SlideDots(
            count = HowToUseContent.slideCount,
            current = slides.currentPage
        )
    }
}

/**
 * Один слайд: макет, заголовок и одна строка подписи.
 *
 * Содержимое центрируется, а на маленьком экране или при крупном
 * системном шрифте — прокручивается: подпись не должна обрезаться.
 */
@Composable
private fun InstructionSlidePage(slide: HowToUseSlide) {

    Box(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.screenPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Spacer(modifier = Modifier.height(8.dp))

            SlideMockup(slide = slide)

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = slide.title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = slide.caption,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

/**
 * Точки-индикаторы слайдов.
 *
 * Активная — вытянутая «таблетка», как в онбордингах современных
 * приложений. Точки декоративные: единственная информация здесь —
 * номер слайда, и она целиком отдана экранному диктору через
 * `stateDescription`.
 */
@Composable
private fun SlideDots(count: Int, current: Int) {

    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                stateDescription = "Слайд ${current + 1} из $count"
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {

        repeat(count) { index ->

            val selected = index == current

            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .height(6.dp)
                    .width(if (selected) 22.dp else 6.dp)
                    .background(
                        color = if (selected) active else inactive,
                        shape = RoundedCornerShape(3.dp)
                    )
            )
        }
    }
}

/**
 * Нарисованный макет части интерфейса.
 *
 * Это не картинка-файл, а те же Compose-элементы и токены темы, что в
 * приложении: макет совпадает с реальным экраном и в светлой, и в
 * тёмной теме, и при увеличенном шрифте.
 *
 * Для экранного диктора макет — одна фраза: внутренние подписи мелкие
 * и служебные, а смысл слайда уже сказан заголовком и подписью.
 */
@Composable
private fun SlideMockup(slide: HowToUseSlide) {

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = slide.illustrationDescription
            }
    ) {

        when (slide) {
            HowToUseSlide.SURVEYS -> SurveysMockup()
            HowToUseSlide.OFFLINE -> OfflineMockup()
            HowToUseSlide.PROGRESS -> ProgressMockup()
        }
    }
}

/** Рамка «куска экрана»: поверхность с тонкой границей, как у карточек. */
@Composable
private fun MockupFrame(content: @Composable ColumnScope.() -> Unit) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
        )
    ) {

        Column(
            modifier = Modifier.padding(14.dp),
            content = content
        )
    }
}

/** Мини-заголовок экрана: иконка в мягком квадрате и подпись. */
@Composable
private fun MockupHeader(icon: ImageVector, text: String) {

    Row(verticalAlignment = Alignment.CenterVertically) {

        Box(
            modifier = Modifier
                .size(26.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(9.dp)
                ),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(15.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Карточка внутри макета. `dimmed` — карточка «позади» в списке. */
@Composable
private fun MockupCardSurface(
    dimmed: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.smallCardRadius),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(
            alpha = if (dimmed) 0.55f else 1f
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(
                alpha = if (dimmed) 0.25f else 0.45f
            )
        )
    ) {

        Column(
            modifier = Modifier.padding(12.dp),
            content = content
        )
    }
}

/**
 * Бейдж «Новый».
 *
 * Мягкая заливка `primaryContainer` и текст `onPrimaryContainer`, а не
 * насыщенный акцент: 12 sp-подпись белым по `primary` даёт контраст
 * около 3,4:1 — ниже AA для мелкого текста. Здесь те же роли, что у
 * плашек приложения.
 */
@Composable
private fun MockupBadge(text: String) {

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {

        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** Кнопка «Пройти» в макете: та же форма, что у кнопок приложения. */
@Composable
private fun MockupActionButton(text: String) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(14.dp)
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {

        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimary
        )

        Spacer(modifier = Modifier.width(6.dp))

        Icon(
            imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(16.dp)
        )
    }
}

/** Серая «строка текста» в приглушённой карточке. */
@Composable
private fun MockupLine(width: Dp, height: Dp = 8.dp) {

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .background(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape = RoundedCornerShape(height * 0.5f)
            )
    )
}

/** Полоса прогресса в макете. */
@Composable
private fun MockupProgressBar(fraction: Float) {

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .background(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                shape = RoundedCornerShape(4.dp)
            )
    ) {

        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(8.dp)
                .background(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(4.dp)
                )
        )
    }
}

/**
 * Слайд 1 «Опросы — от врача»: главная с карточкой нового опроса.
 *
 * Нарисовано ровно то, что пациент увидит через минуту: бейдж «Новый»,
 * название, кто назначил, и кнопка «Пройти».
 */
@Composable
private fun SurveysMockup() {

    MockupFrame {

        MockupHeader(
            icon = Icons.Outlined.Description,
            text = "Главная"
        )

        Spacer(modifier = Modifier.height(10.dp))

        /* Приглушённая карточка позади — видно, что это список. */
        MockupCardSurface(dimmed = true) {

            Row(verticalAlignment = Alignment.CenterVertically) {

                MockupLine(width = 104.dp)

                Spacer(modifier = Modifier.weight(1f))

                MockupLine(width = 36.dp)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        MockupCardSurface {

            Row(verticalAlignment = Alignment.CenterVertically) {

                MockupBadge(text = "Новый")

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "8 вопросов",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Боль в спине",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = "Назначил врач",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            MockupActionButton(text = "Пройти")
        }
    }
}

/**
 * Слайд 2 «Можно без интернета»: карточка ответов и статус отправки.
 *
 * Облачко и строка «Отправится позже» — именно то место, где пациент
 * увидит, что ответы не потерялись.
 */
@Composable
private fun OfflineMockup() {

    MockupFrame {

        MockupHeader(
            icon = Icons.Outlined.CloudOff,
            text = "Мои ответы"
        )

        Spacer(modifier = Modifier.height(10.dp))

        MockupCardSurface {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Text(
                    text = "Сон за неделю",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "3 из 8",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            MockupProgressBar(fraction = 0.375f)

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = softInfoContainer(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = Icons.Outlined.CloudUpload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "Отправится позже",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * Слайд 3 «Прогресс и напоминания»: кольцо прохождения и время
 * напоминания.
 */
@Composable
private fun ProgressMockup() {

    MockupFrame {

        MockupHeader(
            icon = Icons.Outlined.Schedule,
            text = "Опросы"
        )

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {

            ProgressRing(fraction = 0.6f)
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = softSuccessContainer(),
                    shape = RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Icon(
                imageVector = Icons.Outlined.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = "Напоминание в 9:00",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Кольцо прогресса прохождения: «3 из 5».
 *
 * Рисуется `Canvas`, а не `CircularProgressIndicator`: у индикатора
 * анимируется значение, а в макете нужна статичная картинка — на
 * экране онбординга нечему «догонять».
 */
@Composable
private fun ProgressRing(fraction: Float) {

    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    val accent = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier.size(112.dp),
        contentAlignment = Alignment.Center
    ) {

        Canvas(modifier = Modifier.fillMaxSize()) {

            val stroke = 9.dp.toPx()

            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )

            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {

            Text(
                text = "3 из 5",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "пройдено",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


