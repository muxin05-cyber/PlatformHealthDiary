package com.example.healthdiary.feature.helper.presentation.helper

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.repository.ChatRepository
import com.example.healthdiary.data.repository.HelperHistoryRepository
import com.example.healthdiary.data.repository.ProfileRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.helper.domain.AdviceParser
import com.example.healthdiary.feature.helper.domain.HelperContextBuilder
import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.HelperPreset
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import com.example.healthdiary.feature.helper.presentation.components.AdviceCard
import com.example.healthdiary.feature.helper.presentation.components.ChatBubble
import com.example.healthdiary.feature.helper.presentation.components.ExpandedMessageDialog

@Composable
fun HelperScreen(
    accountId: String,
    chatRepository: ChatRepository,
    historyRepository: HelperHistoryRepository,
    surveyRepository: SurveyRepository,
    profileRepository: ProfileRepository,
    preferences: PreferencesStore,
    /**
     * Общее состояние «нижняя панель вкладок скрыта».
     *
     * `null` — экран показан без оболочки с вкладками (превью, тесты):
     * тогда скрывать нечего, и экран ведёт себя как обычный.
     */
    chromeState: HelperChromeState? = null,
    viewModel: HelperViewModel = viewModel(
        key = "helper_$accountId",
        factory = viewModelFactory {
            HelperViewModel(
                accountId = accountId,
                chatRepository = chatRepository,
                historyRepository = historyRepository,
                contextBuilder = HelperContextBuilder(
                    accountId = accountId,
                    surveyRepository = surveyRepository,
                    profileRepository = profileRepository
                ),
                preferences = preferences
            )
        }
    )
) {
    val uiState by viewModel.uiState
        .collectAsStateWithLifecycle()

    val listState =
        rememberLazyListState()

    /*
     * Какое сообщение открыто на весь экран («Показать полностью»)
     * и готовый запрос, по которому оно получено (если получено).
     * Живёт в экране, а не в ViewModel: это состояние просмотра,
     * а не данные диалога.
     */
    var expandedMessage by remember {
        mutableStateOf<ExpandedItem?>(null)
    }

    /*
     * Окно «Готовые запросы». Раньше здесь было выпадающее меню
     * с двумя строками на пункт: по нему нельзя было понять, что
     * произойдёт после нажатия. Теперь это отдельное окно с
     * описанием каждого разбора.
     */
    var presetsDialogVisible by remember { mutableStateOf(false) }

    /*
     * Сфокусировано ли поле ввода. Нужно для подсказок готовых запросов:
     * они показываются только когда поле пустое и активно, и исчезают,
     * как только пользователь начинает набирать хотя бы один символ.
     */
    var inputFocused by remember { mutableStateOf(false) }

    /*
     * Тап по ленте сообщений (или по пустому месту экрана) убирает фокус
     * с поля ввода: вместе с фокусом закрывается клавиатура и панель
     * подсказок готовых запросов — «выпадающее меню» не остаётся висеть
     * поверх чата, если пользователь передумал.
     */
    val focusManager = LocalFocusManager.current

    /*
     * История с сервера: при каждом показе экрана (в том числе после
     * возврата с другой вкладки) ViewModel решает, нужно ли её
     * перезапрашивать (см. [HelperViewModel.onScreenOpened]).
     */
    LaunchedEffect(Unit) {
        viewModel.onScreenOpened()
    }

    LaunchedEffect(
        uiState.messages.size,
        uiState.isPrinting
    ) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(
                uiState.messages.lastIndex
            )
        }
    }

    /*
     * ── Панель вкладок и прокрутка переписки (v262) ─────────────────
     *
     * Панель скрывается, когда пользователь читает старое: лента
     * «уезжает» вниз, и освободившиеся ~57 dp уходят сообщениям. Как
     * только он возвращается к последним сообщениям — панель
     * возвращается.
     *
     * Порог. Состояние меняется не на каждом пикселе, а когда прокрутка
     * прошла хотя бы [CHROME_THRESHOLD_DP] в одну сторону от точки
     * последней смены. Без порога панель дёргалась бы на каждом кадре
     * инерционной прокрутки вверх-вниз, и анимация не успевала бы
     * доиграть.
     *
     * Направление. Следим за позицией первого видимого элемента:
     * уменьшается — читаем вверх (скрываем), увеличивается — вниз
     * (показываем). Дойдя до конца ленты, панель показываем всегда:
     * под последним сообщением и так ничего нет.
     */
    val chrome = chromeState

    LaunchedEffect(listState, chrome) {

        if (chrome == null) return@LaunchedEffect

        val threshold = CHROME_THRESHOLD_DP

        var anchor = visibleAnchor(listState)

        snapshotFlow {
            Triple(
                listState.isScrollInProgress,
                visibleAnchor(listState),
                listState.canScrollForward
            )
        }.collect { (scrolling, position, canScrollForward) ->

            if (!scrolling) {
                anchor = position
                return@collect
            }

            if (!canScrollForward) {
                chrome.showNavigation()
                anchor = position
                return@collect
            }

            val delta = position - anchor

            if (kotlin.math.abs(delta) < threshold) return@collect

            if (delta < 0f) {
                chrome.hideNavigation()
            } else {
                chrome.showNavigation()
            }

            anchor = position
        }
    }

    /*
     * Полный ответ открывается поверх экрана: панель на это время
     * скрыта. При закрытии — возвращается, даже если до открытия
     * пользователь читал старое: он вернулся к переписке и ждёт
     * навигацию на месте.
     */
    LaunchedEffect(expandedMessage) {

        if (chrome == null) return@LaunchedEffect

        if (expandedMessage != null) {
            chrome.hideNavigation()
        } else {
            chrome.showNavigation()
        }
    }

    AppBackground(
        modifier = Modifier.fillMaxSize()
    ) {

        Box(modifier = Modifier.fillMaxSize()) {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
            ) {

                /*
                 * v228: шапка Советчика компактнее, чем на других
                 * вкладках. Здесь под ней начинается переписка,
                 * и каждая лишняя строка отнимает место у сообщений —
                 * особенно заметно на невысоких экранах. Верхний
                 * отступ убран совсем, название — 18 sp, эмблема
                 * и кнопка готовых запросов меньше обычных.
                 *
                 * v229: отступы теперь у каждой части свои. Шапка
                 * шире общей колонки (12 dp по краям вместо 20), а
                 * панель ввода уже её (28 dp): строка «Советчик»
                 * читается как заголовок во всю ширину, а поле ввода
                 * не растягивается на весь экран.
                 */

                ScreenHeader(
                    title = "Советчик",
                    modifier = Modifier.padding(
                        start = 12.dp,
                        end = 12.dp
                    ),
                    emblemSize = 26.dp,
                    titleStyle = MaterialTheme.typography.titleLarge,
                    actions = {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable(
                                    enabled = !uiState.isPrinting
                                ) {
                                    presetsDialogVisible = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = "Готовые запросы",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                )

                // ─────────────────────────────
                // Сообщения
                // ─────────────────────────────

                /*
                 * Лента и всплывающие подсказки лежат в одном Box:
                 * подсказки прижимаются к низу области чата, то есть
                 * ровно над панелью ввода, и при открытой клавиатуре
                 * остаются над ней, а не уезжают за экран.
                 */
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                ) {

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures {
                                focusManager.clearFocus()
                            }
                        },
                    state = listState,
                    contentPadding = PaddingValues(top = 6.dp, bottom = 4.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(6.dp)
                ) {

                    itemsIndexed(
                        items = uiState.messages,
                        key = { _, message -> message.id }
                    ) { index, message ->

                        /*
                         * Готовый запрос, по которому получен ответ:
                         * подпись над карточкой разбора должна быть
                         * своя у каждого запроса, а не общая
                         * «Разбор для вашего здоровья». Определяем
                         * по предыдущей реплике пациента — текст
                         * готового запроса совпадает с его названием,
                         * поэтому подпись восстанавливается и после
                         * перезапуска, когда в истории есть только
                         * текст сообщений.
                         */
                        val preset = if (message.sender == MessageSender.ASSISTANT) {
                            uiState.messages
                                .getOrNull(index - 1)
                                ?.takeIf { it.sender == MessageSender.USER }
                                ?.let { HelperPreset.forTitle(it.text) }
                        } else {
                            null
                        }

                        /*
                         * Разбор на блоки — один раз на текст сообщения:
                         * в кадре (а их во время прокрутки много) парсер
                         * не должен запускаться заново.
                         */
                        val advice = remember(message.text, preset) {
                            if (message.sender == MessageSender.ASSISTANT) {
                                AdviceParser.parse(
                                    raw = message.text,
                                    kicker = preset?.kicker
                                )
                            } else {
                                null
                            }
                        }

                        if (advice != null) {

                            AdviceCard(
                                document = advice,
                                onExpand = {
                                    expandedMessage = ExpandedItem(
                                        message = message,
                                        preset = preset
                                    )
                                },
                                modifier = Modifier.padding(vertical = 4.dp)
                            )

                        } else {

                            ChatBubble(
                                message = message,
                                onExpand = {
                                    expandedMessage = ExpandedItem(
                                        message = message,
                                        preset = preset
                                    )
                                }
                            )
                        }
                    }

                    if (uiState.isPrinting) {

                        item {

                            /*
                             * «Печатает» — маленькая плашка слева, в цвете
                             * ответа Советчика, а не карточка на всю
                             * ширину: она часть переписки, а не отдельный
                             * блок.
                             */
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 22.dp,
                                    topEnd = 22.dp,
                                    bottomStart = 8.dp,
                                    bottomEnd = 22.dp
                                ),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {

                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 12.dp
                                    ),
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {

                                    CircularProgressIndicator(
                                        modifier =
                                            Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )

                                    Spacer(
                                        modifier =
                                            Modifier.width(10.dp)
                                    )

                                    Text(
                                        text =
                                            "Советчик печатает...",
                                        style =
                                            MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme
                                            .onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                /*
                 * Подсказки готовых запросов — поверх переписки, у её
                 * нижнего края. Ширина ограничена текстом внутри, а не
                 * шириной экрана: на широком телефоне меню не
                 * превращается в пустую панель.
                 */
                val suggestionsVisible = inputFocused &&
                        uiState.inputText.isEmpty() &&
                        !uiState.isPrinting

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 4.dp, end = 4.dp, bottom = 6.dp)
                ) {

                    PresetSuggestionsPopup(
                        visible = suggestionsVisible,
                        onPresetSelected = { preset ->
                            focusManager.clearFocus()
                            viewModel.onPresetSelected(preset)
                        }
                    )
                }
                }

                // ─────────────────────────────
                // Поле ввода
                // ─────────────────────────────

                /*
                 * v232: панель ввода — во всю ширину телефона, и поле
                 * внутри тоже растянуто вдоль экрана (по 8 dp воздуха
                 * с краёв). На вкладке Советчика панель занимает место
                 * нижней навигации (см. MainActivity).
                 */
                HelperComposer(
                    inputText = uiState.inputText,
                    enabled = !uiState.isPrinting,
                    onTextChange = viewModel::onInputTextChanged,
                    onFocusChange = { inputFocused = it },
                    onSend = {
                        focusManager.clearFocus()
                        viewModel.onSendMessage()
                    }
                )
            }

        }

        /*
         * Согласие спрашивается только по попытке отправки, а не
         * при показе экрана: вкладка Советчика компонуется и вне
         * видимой области, и диалог всплыл бы поверх Главной.
         */
        if (uiState.consentDialogVisible) {

            ConsentDialog(
                onAccept = viewModel::acceptConsent,
                onDismiss = viewModel::onConsentDialogDismiss
            )
        }

        /*
         * Полный текст свёрнутого ответа. Разбор парсится заново
         * только при открытии просмотра: `remember` по тексту не
         * даёт парсеру работать при каждой перерисовке списка.
         */
        expandedMessage?.let { item ->

            val message = item.message

            val document = remember(message.text, item.preset) {
                if (message.sender == MessageSender.ASSISTANT) {
                    /*
                     * Полный текст того же разбора. Если ответ короткий
                     * и карточкой не стал (`parse` вернул null), всё
                     * равно показываем его разобранным: иначе на весь
                     * экран открывался бы сырой markdown с `**` и `###`.
                     */
                    AdviceParser.parse(
                        raw = message.text,
                        kicker = item.preset?.kicker
                    ) ?: AdviceParser.parseLoose(message.text)
                } else {
                    null
                }
            }

            ExpandedMessageDialog(
                title = if (message.sender == MessageSender.USER) {
                    "Вы"
                } else {
                    "Советчик"
                },
                text = message.text,
                document = document,
                onDismiss = { expandedMessage = null }
            )
        }

        /*
         * Окно готовых запросов: описание того, что произойдёт после
         * нажатия, а не просто список пунктов.
         */
        if (presetsDialogVisible) {

            AssistantPresetDialog(
                enabled = !uiState.isPrinting,
                onPresetSelected = { preset ->
                    presetsDialogVisible = false
                    focusManager.clearFocus()
                    viewModel.onPresetSelected(preset)
                },
                onDismiss = { presetsDialogVisible = false }
            )
        }
    }
}

/** Сообщение, открытое на весь экран, и готовый запрос к нему. */
private data class ExpandedItem(
    val message: ChatMessage,
    val preset: HelperPreset?
)

/**
 * Позиция начала переписки одним числом: «элемент × [CHROME_ITEM_SPAN] +
 * смещение».
 *
 * Нужна, чтобы сравнивать две позиции прокрутки и понимать направление.
 * Смещение внутри элемента меньше [CHROME_ITEM_SPAN], поэтому слагаемые
 * не пересекаются и знак разницы всегда верный.
 */
private const val CHROME_ITEM_SPAN = 100_000f

private fun visibleAnchor(state: LazyListState): Float =
    state.firstVisibleItemIndex * CHROME_ITEM_SPAN +
            state.firstVisibleItemScrollOffset

/**
 * Порог прокрутки, после которого панель вкладок скрывается или
 * возвращается.
 *
 * 12 dp ≈ палец сдвинулся на десятую часть сообщения. Меньше — панель
 * «дёргалась» бы при каждом дрожании пальца, больше — она появлялась бы
 * с заметным запозданием.
 */
private const val CHROME_THRESHOLD_DP = 12f

/**
 * Панель ввода Советчика.
 *
 * v235: панель занимает всю ширину телефона и по высоте совпадает
 * с нижней навигацией (~56–58 dp). Стандартное M3-поле имело
 * минимальную высоту 56 dp и не давало ужать панель, поэтому здесь
 * `BasicTextField` в собственной плашке: поле 44 dp, растёт только
 * при многострочном вводе (до четырёх строк). Многострочность,
 * фокус и подсказки готовых запросов сохранены.
 */
@Composable
private fun HelperComposer(
    inputText: String,
    enabled: Boolean,
    onTextChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        shadowElevation = 3.dp
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            /*
             * v234: не M3 `OutlinedTextField`, а `BasicTextField`
             * с собственной плашкой. Стандартное поле имеет
             * минимальную высоту 56 dp и не давало сделать панель
             * вровень с нижней навигацией; здесь поле — 44 dp,
             * а растёт только при многострочном вводе.
             */
            var fieldFocused by remember { mutableStateOf(false) }

            BasicTextField(
                value = inputText,
                onValueChange = onTextChange,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged {
                        fieldFocused = it.isFocused
                        onFocusChange(it.isFocused)
                    },
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                maxLines = 4,
                decorationBox = { innerTextField ->

                    val shape = RoundedCornerShape(18.dp)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .background(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = shape
                            )
                            .then(
                                if (fieldFocused) {
                                    Modifier.border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.primary
                                            .copy(alpha = 0.55f),
                                        shape = shape
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(
                                horizontal = 14.dp,
                                vertical = 9.dp
                            )
                    ) {

                        if (inputText.isEmpty()) {

                            Text(
                                text = "Введите сообщение...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }

                        innerTextField()
                    }
                }
            )

            IconButton(
                onClick = onSend,
                enabled = inputText.isNotBlank() && enabled,
                modifier = Modifier.size(44.dp)
            ) {

                Surface(
                    modifier = Modifier.size(38.dp),
                    shape = CircleShape,
                    color = if (inputText.isNotBlank() && enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {

                    Box(contentAlignment = Alignment.Center) {

                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Отправить",
                            tint = if (inputText.isNotBlank() && enabled) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Подсказки готовых запросов над полем ввода.
 *
 * Показываются, когда поле ввода пустое и сфокусировано. Каждая
 * подсказка — та же команда, что и пункт окна в шапке: тап отправляет
 * готовый запрос.
 *
 * Ширина не на весь экран: карточка подстраивается под длину текста
 * внутри (в пределах [SuggestionsMaxWidth]), поэтому на широком экране
 * меню не превращается в пустую панель с двумя короткими строками.
 */
/**
 * Появление и уход подсказок готовых запросов.
 *
 * Отдельная маленькая функция, а не вызов `AnimatedVisibility` по месту:
 * внутри `Column` компилятор выбирает `ColumnScope`-перегрузку, а она
 * не применима в `BoxScope` (DslMarker Compose). Здесь нет неявного
 * получателя — вызывается обычная перегрузка.
 */
@Composable
private fun PresetSuggestionsPopup(
    visible: Boolean,
    onPresetSelected: (HelperPreset) -> Unit
) {

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(
            animationSpec = tween(durationMillis = 140)
        ) + slideInVertically(
            animationSpec = tween(durationMillis = 160)
        ) { height -> height / 4 },
        exit = fadeOut(
            animationSpec = tween(durationMillis = 120)
        )
    ) {
        PresetSuggestions(onPresetSelected = onPresetSelected)
    }
}

private val SuggestionsMaxWidth = 292.dp


@Composable
private fun PresetSuggestions(
    onPresetSelected: (HelperPreset) -> Unit
) {
    Surface(
        modifier = Modifier.widthIn(max = SuggestionsMaxWidth),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
        ),
        tonalElevation = 2.dp,
        shadowElevation = 4.dp
    ) {
        Column {
            HelperPreset.entries.filter { it != HelperPreset.WEEK }.forEach { preset ->
                Row(
                    modifier = Modifier
                        .clickable {
                            onPresetSelected(preset)
                        }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )

                    Spacer(modifier = Modifier.width(9.dp))

                    Column {
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(1.dp))

                        Text(
                            text = preset.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * Окно «Готовые запросы».
 *
 * Раньше кнопка в шапке открывала выпадающее меню: название и
 * подзаголовок, без объяснения, что произойдёт. Теперь это окно
 * с описанием каждого разбора — сколько данных посмотрит Советчик,
 * что именно разберёт и чего не будет (например, диагноза).
 *
 * Список прокручивается: на невысоком экране три пункта с описанием
 * выше доступной высоты, а кнопка «Закрыть» должна оставаться
 * на месте.
 */
@Composable
private fun AssistantPresetDialog(
    enabled: Boolean,
    onPresetSelected: (HelperPreset) -> Unit,
    onDismiss: () -> Unit
) {

    Dialog(onDismissRequest = onDismiss) {

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {

            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .heightIn(max = 560.dp)
            ) {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .background(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Готовые запросы",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = "Советчик использует ваши обезличенные " +
                                    "данные. Выберите, что разобрать.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Закрыть",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {

                    HelperPreset.entries
                        .filter { it != HelperPreset.WEEK }
                        .forEach { preset ->

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = enabled) {
                                        onPresetSelected(preset)
                                    },
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outline
                                        .copy(alpha = 0.35f)
                                )
                            ) {

                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp,
                                        vertical = 12.dp
                                    )
                                ) {

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {

                                        Text(
                                            text = preset.title,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )

                                        Icon(
                                            imageVector =
                                                Icons.AutoMirrored.Filled.ArrowForward,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Text(
                                        text = preset.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                }

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Text(text = "Закрыть")
                }
            }
        }
    }
}

/**
 * Диалог согласия на передачу данных в GigaChat.
 *
 * Показывается по попытке отправить сообщение или готовый запрос,
 * если согласия ещё нет. «Согласен» сохраняет флаг для текущего
 * аккаунта (диалог больше не появится), «Отмена» просто закрывает
 * его — отправка остаётся заблокированной, и следующая попытка
 * покажет диалог снова.
 *
 * Это единственное место, где пользователь узнаёт, что уходит во
 * внешний сервис: постоянная плашка с тем же смыслом убрана (v175),
 * но само согласие — отдельное требование, и оно осталось.
 *
 * v227: диалог собран на общем [AppDialog] — карточка, круглая иконка,
 * заголовок, описание и две равные кнопки, как у остальных диалогов
 * приложения. Раньше это был системный `AlertDialog` с кнопками-
 * ссылками: он выбивался из стиля и в тёмной теме выглядел иначе.
 * Цвета — токены схемы (`surface`, `surfaceVariant`,
 * `onSurfaceVariant`), поэтому диалог одинаково читается в обеих темах.
 */
@Composable
private fun ConsentDialog(
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {

    AppDialog(
        icon = Icons.Outlined.CloudUpload,
        title = "Передача данных в GigaChat",
        description = "Советчик отвечает с помощью GigaChat — " +
                "внешнего сервиса.",
        confirmText = "Согласен",
        dismissText = "Отмена",
        onConfirm = onAccept,
        onDismissRequest = onDismiss
    ) {

        /*
         * Что именно уходит — отдельной плашкой, а не абзацем
         * по центру: это перечень данных, его читают построчно.
         * Оформление то же, что у подсказки об ошибке в [AppDialog].
         */
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {

            Text(
                text = "В запрос уходят обезличенные данные: возрастная " +
                        "группа, заболевания, аллергии, препараты, " +
                        "заметки и ответы за последние 7 дней. Не " +
                        "отправляйте ФИО, адрес и телефон.",
                modifier = Modifier.padding(
                    horizontal = 12.dp,
                    vertical = 10.dp
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
