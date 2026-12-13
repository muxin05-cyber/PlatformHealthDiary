package com.example.healthdiary.feature.statistics.presentation.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.theme.AppTextStyles
import com.example.healthdiary.core.ui.theme.softSuccessContainer
import com.example.healthdiary.core.ui.theme.successAccent
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.StatisticsRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.NetworkStatus
import com.example.healthdiary.feature.statistics.domain.OfflineStatistics
import com.example.healthdiary.feature.statistics.domain.StatisticsCalendar
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryGroup
import com.example.healthdiary.feature.statistics.domain.StatisticsMonth
import com.example.healthdiary.feature.statistics.domain.SurveyStatisticsCard
import com.example.healthdiary.feature.statistics.domain.historyGroups
import com.example.healthdiary.feature.statistics.domain.model.DayInfo
import com.example.healthdiary.feature.statistics.domain.model.DayStatus
import com.example.healthdiary.feature.statistics.presentation.components.DayCircle
import com.example.healthdiary.feature.statistics.presentation.components.dayStatusColor

/**
 * Статистика пациента.
 *
 * С v192 данные берутся из локального кэша прохождений и считаются на
 * устройстве: экран открывается без сети и после перезапуска, сервер
 * только пополняет кэш. Несколько опросов показываются одновременно —
 * отдельными карточками, а не выбором одной категории; календарь
 * месяца общий.
 *
 * Экран разделён сегментами «Статистика | История». Сводка,
 * календарь и карточки остались как были; история — отдельный раздел
 * со списком завершённых прохождений, который приходит с сервера
 * (`GET api/statistics/history`). Основная статистика после серверной
 * правки считает только опросы, лежащие в «Моих опросах», а история
 * сохраняет и прохождения удалённых — они помечены в карточке.
 *
 * `accountId` нужен ключу ViewModel: после смены пользователя экран не
 * должен показывать статистику предыдущего аккаунта.
 */
@Composable
fun StatisticsScreen(
    accountId: String,
    surveyRepository: SurveyRepository,
    statisticsRepository: StatisticsRepository,
    networkMonitor: NetworkStatus,
    viewModel: StatisticsViewModel = viewModel(
        key = "statistics_$accountId",
        factory = viewModelFactory {
            StatisticsViewModel(
                accountId = accountId,
                surveyRepository = surveyRepository,
                statisticsRepository = statisticsRepository,
                network = networkMonitor
            )
        }
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    /*
     * «Открытие экрана» — это заход на вкладку, а не создание
     * ViewModel: страница `HorizontalPager` покидает композицию при
     * уходе, а ViewModel живёт дальше. Поэтому историю обновляем
     * здесь, при каждом показе экрана.
     */
    LaunchedEffect(Unit) {
        viewModel.onScreenOpened()
    }

    AppBackground(
        modifier = Modifier.fillMaxSize()
    ) {
        StatisticsContent(
            uiState = uiState,
            onRetry = viewModel::retry,
            onSelectSection = viewModel::selectSection,
            onRetryHistory = viewModel::retryHistory,
            onSelectMonth = viewModel::selectMonth,
            onPreviousMonth = viewModel::selectPreviousMonth,
            onNextMonth = viewModel::selectNextMonth
        )
    }
}

@Composable
private fun StatisticsContent(
    uiState: StatisticsUiState,
    onRetry: () -> Unit,
    onSelectSection: (StatisticsSection) -> Unit,
    onRetryHistory: () -> Unit,
    onSelectMonth: (StatisticsMonth) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    val statistics = uiState.statistics

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = 20.dp,
            vertical = 18.dp
        )
    ) {

        // ---------------------------------------------------------
        // HEADER
        // ---------------------------------------------------------

        item {

            ScreenHeader(
                title = "Статистика",
                subtitle = "Ваш прогресс по опросам"
            )

            Spacer(modifier = Modifier.height(18.dp))
        }

        // ---------------------------------------------------------
        // БАННЕР «ПОКАЗАНЫ СОХРАНЁННЫЕ ДАННЫЕ»
        // ---------------------------------------------------------

        /*
         * Без сети данные не исчезают: экран считает их из локального
         * кэша. Плашка не ошибка, а честная пометка: новые прохождения
         * появятся, когда сеть вернётся.
         */
        if (!uiState.isOnline) {

            item {

                SavedDataBanner(onRetry = onRetry)

                Spacer(modifier = Modifier.height(14.dp))
            }
        }

        // ---------------------------------------------------------
        // ВЫБОР РАЗДЕЛА: «СТАТИСТИКА | ИСТОРИЯ»
        // ---------------------------------------------------------

        item {

            StatisticsSectionSwitch(
                selected = uiState.section,
                onSelect = onSelectSection
            )

            Spacer(modifier = Modifier.height(18.dp))
        }

        if (uiState.section == StatisticsSection.HISTORY) {

            historySection(
                uiState = uiState,
                onRetryHistory = onRetryHistory
            )

            // -----------------------------------------------------
            // СВОДКА, КАЛЕНДАРЬ И КАРТОЧКИ ОПРОСОВ
            // -----------------------------------------------------
        } else {

            /*
             * Переключатель периода (v288). Стоит **над** сводкой,
             * потому что меняет все числа под собой: и сводку, и
             * календарь, и карточки опросов.
             */
            uiState.month?.let { month ->

                item {

                    StatisticsMonthSwitch(
                        month = month,
                        months = uiState.months,
                        canGoPrevious = uiState.canGoPreviousMonth,
                        canGoNext = uiState.canGoNextMonth,
                        onPrevious = onPreviousMonth,
                        onNext = onNextMonth,
                        onSelect = onSelectMonth
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            when {

                // -------------------------------------------------
                // LOADING
                // -------------------------------------------------

                uiState.isLoading && !statistics.hasData -> item {

                    LoadingCard()

                    Spacer(modifier = Modifier.height(80.dp))
                }

                // -------------------------------------------------
                // DATA: СВОДКА, КАЛЕНДАРЬ, КАРТОЧКИ ОПРОСОВ
                // -------------------------------------------------

                statistics.hasData -> {

                    item {

                        OverviewCard(
                            statistics = statistics,
                            monthTitle = uiState.month?.title
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (statistics.days.isNotEmpty()) {

                        item {

                            MonthCalendarCard(
                                monthTitle = statistics.monthTitle,
                                leadingBlanks = statistics.leadingBlanks,
                                days = statistics.days
                            )

                            Spacer(modifier = Modifier.height(18.dp))
                        }
                    }

                    item {

                        Text(
                            text = "Опросы",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(
                            modifier = Modifier.height(4.dp)
                        )

                        Text(
                            text = "Каждый опрос — отдельная карточка",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    items(
                        items = statistics.cards,
                        key = { card -> card.key }
                    ) { card ->

                        SurveyStatisticsCardView(card = card)

                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    item {

                        Spacer(modifier = Modifier.height(60.dp))
                    }
                }

                // -------------------------------------------------
                // ERROR (только ошибка чтения локальной базы)
                // -------------------------------------------------

                uiState.error != null -> item {

                    ErrorCard(
                        title = "Не удалось прочитать сохранённые прохождения",
                        message = uiState.error,
                        onRetry = onRetry
                    )

                    Spacer(modifier = Modifier.height(80.dp))
                }

                // -------------------------------------------------
                // EMPTY
                // -------------------------------------------------

                else -> {

                    /*
                     * Пустой месяц — не ошибка и не повод прятать
                     * календарь (v289): сетка месяца строится целиком,
                     * и по ней видно, что прохождений действительно не
                     * было, а не что месяц «не показался».
                     */
                    if (statistics.days.isNotEmpty()) {

                        item {

                            MonthCalendarCard(
                                monthTitle = statistics.monthTitle,
                                leadingBlanks = statistics.leadingBlanks,
                                days = statistics.days
                            )

                            Spacer(modifier = Modifier.height(18.dp))
                        }
                    }

                    item {

                        EmptyStatisticsCard(monthTitle = uiState.month?.title)

                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }
    }
}

// =================================================================
// РАЗДЕЛ «ИСТОРИЯ»
// =================================================================

/**
 * История пройденных опросов.
 *
 * С v288 здесь **все** завершённые прохождения, а не только архив
 * удалённых и просроченных опросов: раньше серверный список
 * (`GET api/statistics/history`) отдавал лишь архив и заменял локальный,
 * поэтому пациент видел «только последнее прохождение». Список теперь
 * собирается объединением локальной таблицы, сохранённой копии и ответа
 * сервера (`StatisticsViewModel.refreshHistory` →
 * [com.example.healthdiary.feature.statistics.domain.StatisticsHistoryMerge]).
 *
 * Карточка — это опрос: «Пройден N раз» и период прохождения. Архивные
 * опросы отличаются плашкой статуса, а не отдельным разделом.
 */
private fun LazyListScope.historySection(
    uiState: StatisticsUiState,
    onRetryHistory: () -> Unit
) {

    /*
     * Показываются все прохождения, а не только архив: прохождения
     * действующего опроса — тоже история (v288). Архивные опросы
     * отличаются плашкой статуса в карточке.
     */
    val groups = historyGroups(uiState.history)

    item {

        Text(
            text = "Пройденные опросы",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = if (groups.isEmpty()) {
                "Здесь появятся завершённые прохождения"
            } else {
                "Все ваши прохождения · ${groups.size}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))
    }

    when {

        // -----------------------------------------------------
        // ЗАГРУЗКА
        // -----------------------------------------------------

        uiState.isHistoryLoading && groups.isEmpty() -> item {

            HistoryLoadingCard()

            Spacer(modifier = Modifier.height(80.dp))
        }

        // -----------------------------------------------------
        // ОШИБКА: показать нечего вовсе
        // -----------------------------------------------------

        uiState.historyError != null && groups.isEmpty() -> item {

            ErrorCard(
                title = "Не удалось загрузить историю",
                message = uiState.historyError,
                onRetry = onRetryHistory
            )

            Spacer(modifier = Modifier.height(80.dp))
        }

        // -----------------------------------------------------
        // ПУСТО
        // -----------------------------------------------------

        groups.isEmpty() -> item {

            EmptyHistoryCard()

            Spacer(modifier = Modifier.height(80.dp))
        }

        // -----------------------------------------------------
        // ДАННЫЕ
        // -----------------------------------------------------

        else -> {

            /*
             * Сохранённая копия на экране, а обновить не удалось: это
             * не ошибка раздела — данные есть, — но источник надо
             * назвать. Без сети то же самое уже говорит баннер сверху,
             * поэтому здесь плашка только при живой сети.
             */
            if (uiState.historyError != null && uiState.isOnline) {

                item {

                    SavedDataBanner(
                        text = "Не удалось обновить историю — " +
                                "показаны сохранённые данные",
                        onRetry = onRetryHistory
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            itemsIndexed(
                items = groups,
                key = { index, group -> historyGroupKey(index, group) }
            ) { _, group ->

                HistoryCard(group = group)

                Spacer(modifier = Modifier.height(10.dp))
            }

            item {

                Spacer(modifier = Modifier.height(60.dp))
            }
        }
    }
}

/**
 * Ключ карточки истории.
 *
 * Карточка — это опрос (`templateId` + признаки «удалён» и «истёк»),
 * а не одно прохождение: сколько бы раз опрос ни проходили, карточка
 * у него одна, поэтому ключ по шаблону стабилен. У записей без
 * `templateId` (старый сервер) каждая карточка своя — в ключ
 * подмешивается индекс, чтобы избежать повторов ключей в `LazyColumn`.
 */
private fun historyGroupKey(
    index: Int,
    group: StatisticsHistoryGroup
): String {
    val templateId = group.templateId

    return if (templateId != null) {
        "history_${templateId}_${group.removed}_${group.expired}"
    } else {
        "history_null_${group.removed}_${group.expired}_${index}"
    }
}

/**
 * Карточка опроса в истории.
 *
 * Один опрос — одна карточка, сколько бы раз его ни проходили:
 * название, категория, «Пройден N раз» и период прохождения. Все
 * прохождения списком не раскрываются — пациент просил их не
 * показывать: карточка отвечает «что и когда», а не служит журналом.
 *
 * В истории все завершённые прохождения; архивные опросы отличаются
 * плашкой статуса ([StatisticsHistoryGroup.statusLabel]) — «Удалён из
 * «Моих опросов»» или «Срок прохождения истёк». Тон плашки спокойный:
 * ответы и результаты остались, опрос просто больше не актуален.
 */
@Composable
private fun HistoryCard(
    group: StatisticsHistoryGroup
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.width(13.dp))

                Column(
                    modifier = Modifier.weight(1f)
                ) {

                    Text(
                        /*
                         * v238: название опроса — 18 sp
                         * ([AppTextStyles.cardTitle]), как на Главной и
                         * на «Моих опросах». В истории карточки выше и
                         * многострочнее, но название должно читаться
                         * тем же кеглем: это тот же опрос.
                         */
                        text = group.title,
                        style = AppTextStyles.cardTitle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    group.categoryLabel?.let { category ->

                        Spacer(modifier = Modifier.height(3.dp))

                        Text(
                            text = category,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = group.runCountLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (group.periodLabel.isNotEmpty()) {

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = group.periodLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            group.statusLabel?.let { status ->

                Spacer(modifier = Modifier.height(12.dp))

                HistoryStatusNote(label = status)
            }
        }
    }
}

/**
 * Плашка статуса карточки истории.
 *
 * Тон — спокойный (поверхность темы, а не цвет ошибки): опрос просто
 * больше не актуален, история и ответы на месте. Текст задаёт домен
 * ([com.example.healthdiary.feature.statistics.domain.historyStatusLabel]):
 * у опроса, который и удалён, и просрочен, приоритет у «удалён».
 */
@Composable
private fun HistoryStatusNote(label: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = 10.dp,
                vertical = 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )

            Spacer(modifier = Modifier.width(7.dp))

            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Скелет списка истории: пока список грузится. */
@Composable
private fun HistoryLoadingCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {

            Text(
                text = "Загружаем историю…",
                style = MaterialTheme.typography.bodyLarge
            )

            Spacer(modifier = Modifier.height(14.dp))

            SkeletonBar(fraction = 0.9f)

            Spacer(modifier = Modifier.height(8.dp))

            SkeletonBar(fraction = 0.6f)

            Spacer(modifier = Modifier.height(8.dp))

            SkeletonBar(fraction = 0.75f)
        }
    }
}

/** Серая полоска-заглушка: рисует будущие строки карточек. */
@Composable
private fun SkeletonBar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth(fraction.coerceIn(0f, 1f))
            .height(10.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

/** Пустая история: завершённых прохождений нет — это не ошибка. */
@Composable
private fun EmptyHistoryCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(25.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "В истории пока пусто",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(5.dp))

            Text(
                text = "Пройдите опрос — здесь появятся все завершённые " +
                        "прохождения, включая опросы, которые вы удалили " +
                        "из «Моих опросов».",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

// =================================================================
// ПЕРЕКЛЮЧАТЕЛЬ РАЗДЕЛОВ
// =================================================================

/**
 * Сегменты «Статистика | История».
 *
 * Свой компонент, а не `TabRow`: вкладки приложения живут в нижней
 * панели, и вторые «вкладки» на экране читались бы как навигация.
 * Здесь это переключатель внутри одной страницы: две равные половины
 * на общей подложке, выбранная — на поверхности карточки в акцентном
 * цвете. Ширина делится `weight`, поэтому горизонтальной прокрутки
 * нет и на узком экране.
 */
@Composable
private fun StatisticsSectionSwitch(
    selected: StatisticsSection,
    onSelect: (StatisticsSection) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {

        StatisticsSection.entries.forEach { section ->

            val isSelected = section == selected

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .selectable(
                        selected = isSelected,
                        role = Role.Tab,
                        onClick = { onSelect(section) }
                    ),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.surface
                } else {
                    Color.Transparent
                },
                shadowElevation = if (isSelected) 1.dp else 0.dp
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 9.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Icon(
                        imageVector = if (section == StatisticsSection.STATISTICS) {
                            Icons.Default.BarChart
                        } else {
                            Icons.Default.History
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    Spacer(modifier = Modifier.width(6.dp))

                    Text(
                        text = section.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Medium
                        },
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// =================================================================
// ПЕРЕКЛЮЧАТЕЛЬ ПЕРИОДА: «‹ МЕСЯЦ ›» (v288)
// =================================================================

/**
 * Переключатель месяца статистики.
 *
 * Слева и справа — стрелки, в середине — название месяца. Стрелки
 * листают по месяцам, в которых есть прохождения (границы задаёт домен:
 * `previousMonthOrNull`/`nextMonthOrNull`), поэтому в пустое прошлое
 * уехать нельзя, а пустой месяц внутри диапазона показывается честно —
 * «За этот месяц прохождений нет».
 *
 * Нажатие на название открывает список месяцев **диапазона** (v289: от
 * самого раннего месяца с данными до текущего): прохождений за разные
 * месяцы может быть много, и листать стрелками с января — долго. Пустой
 * месяц в списке тоже есть — иначе перерыв между двумя непустыми месяцами
 * нельзя было открыть, и он читался как пропавший.
 *
 * Подписи стрелок — `contentDescription`, а не текст: «‹» в разметке
 * читался бы скринридером как «меньше».
 */
@Composable
private fun StatisticsMonthSwitch(
    month: StatisticsMonth,
    months: List<StatisticsMonth>,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (StatisticsMonth) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    val disabledTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)

    /*
     * Список открывается, когда есть из чего выбирать: у месяца без
     * данных и единственного месяца в истории он был бы пустой
     * подсказкой без выбора.
     */
    val hasChoices = months.any { option -> option != month }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {

        IconButton(
            onClick = onPrevious,
            enabled = canGoPrevious
        ) {

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "Предыдущий месяц",
                tint = if (canGoPrevious) {
                    MaterialTheme.colorScheme.primary
                } else {
                    disabledTint
                }
            )
        }

        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center
        ) {

            Text(
                text = month.title,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = hasChoices) { expanded = true }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {

                months.forEach { option ->

                    val isSelected = option == month

                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.title,
                                fontWeight = if (isSelected) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        },
                        onClick = {

                            expanded = false

                            onSelect(option)
                        }
                    )
                }
            }
        }

        IconButton(
            onClick = onNext,
            enabled = canGoNext
        ) {

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Следующий месяц",
                tint = if (canGoNext) {
                    MaterialTheme.colorScheme.primary
                } else {
                    disabledTint
                }
            )
        }
    }
}

// =================================================================
// ОБЩАЯ СВОДКА
// =================================================================

/**
 * Сводка по всем опросам сразу — **за выбранный месяц** (v288).
 *
 * Цифры — из тех же локальных прохождений, что и карточки ниже: одна
 * арифметика на экране, чтобы сводка и карточки не расходились. Месяц
 * стоит в подписи, иначе «12 завершено» читалось бы как «за всё время».
 *
 * @param monthTitle выбранный месяц; null — месяц ещё не определён
 */
@Composable
private fun OverviewCard(
    statistics: OfflineStatistics,
    monthTitle: String? = null
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Общая сводка",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(3.dp))

                    Text(
                        text = if (monthTitle == null) {
                            "По сохранённым прохождениям"
                        } else {
                            "По сохранённым прохождениям · $monthTitle"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Icon(
                    imageVector = Icons.Default.BarChart,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OverviewMetric(
                    modifier = Modifier.weight(1f),
                    value = statistics.cards.size.toString(),
                    title = "опросов"
                )

                OverviewMetric(
                    modifier = Modifier.weight(1f),
                    value = statistics.completedSubmissions.toString(),
                    title = "завершено"
                )
            }

            /*
             * v261: метрики «заполненность N%» больше нет. Вместо
             * процента — факт: сколько вопросов отвечено из скольких.
             * Процент ничего не объяснял пациенту и читался как оценка
             * («плохо заполнил»), а число отвеченных вопросов можно
             * сверить с самим опросом.
             *
             * v262: убрана и полоса заполнения под сводкой. Полоса без
             * числа — та же «заполненность»: её всё равно читают как
             * «на сколько процентов я молодец». Факты («Отвечено 12 из
             * 14 вопросов», «Прохождений: 3 из 4») остались строками.
             */
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = statistics.answers.label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Прохождений: ${statistics.completedSubmissions} " +
                            "из ${statistics.totalSubmissions}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                statistics.lastDateIso?.let { lastDate ->
                    Text(
                        text = "Последнее: ${DateFormats.isoToDisplay(lastDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OverviewMetric(
    modifier: Modifier,
    value: String,
    title: String
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// =================================================================
// КАРТОЧКА ОДНОГО ОПРОСА
// =================================================================

/**
 * Один опрос: сколько прохождений завершено, сколько вопросов отвечено,
 * последняя дата и прогресс завершения. Несколько опросов видны
 * одновременно — выбор категории больше не нужен.
 */
@Composable
private fun SurveyStatisticsCardView(
    card: SurveyStatisticsCard
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.BarChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.width(13.dp))

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        /*
                         * v238: название опроса — тот же кегль, что в
                         * истории и на Главной
                         * ([AppTextStyles.cardTitle], 18 sp).
                         */
                        text = card.title,
                        style = AppTextStyles.cardTitle,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    card.subtitle?.let { subtitle ->
                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                /*
                 * v262: вместо крупного процента справа от названия —
                 * бейдж статуса, как у карточек опросов на Главной и
                 * на «Моих опросах». Процент завершения дублировал
                 * факт «Завершено N из M прохождений» ниже и читался
                 * как «заполненность», которую из статистики убрали.
                 */
                StatisticsStatusBadge(status = card.statusLabel)
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Завершено ${card.completedCount} " +
                        "из ${card.totalCount} прохождений",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(3.dp))

            Text(
                /*
                 * v261: вместо «Средняя заполненность 86%» — факт
                 * «Отвечено 12 из 14 вопросов». Метрика процента
                 * заполненности убрана из статистики целиком.
                 */
                text = "${card.answersLabel} · " +
                        "последнее ${DateFormats.isoToDisplay(card.lastDateIso)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================
// БЕЙДЖ СТАТУСА ОПРОСА
// =================================================================

/**
 * Бейдж «Все пройдены» / «Завершено N из M» / «Есть незавершённые».
 *
 * Появился на месте крупного процента (v262). Цвета — из мягких
 * семантических токенов темы ([softSuccessContainer],
 * [successAccent]): в паре они дают контраст ≥ 4.5:1 в обеих темах,
 * потому что текст берётся не «белым по пастели», а тёмным акцентом
 * на светлом фоне (и светлым акцентом на тёмном).
 */
@Composable
private fun StatisticsStatusBadge(
    status: String
) {

    val showSuccess = status.startsWith("Все пройдены")

    val container = if (showSuccess) {
        softSuccessContainer()
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    /*
     * Цвет текста выбирается по фактической теме, а не по `primary`:
     * `primary` (#6F947F) на пастельном зелёном даёт ~2.4:1 — бейдж
     * был бы нечитаем именно в светлой теме.
     */
    val content = if (showSuccess) {
        successAccent()
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = container
    ) {
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

// =================================================================
// КАЛЕНДАРЬ МЕСЯЦА
// =================================================================

/**
 * Сетка дней месяца: по кружку на день, цвет — агрегированное
 * состояние по всем опросам сразу (не по одной категории).
 *
 * Сетка строится от понедельника; пустые клетки перед первым числом
 * приходят из [OfflineStatistics.leadingBlanks], поэтому числа стоят
 * под своим днём недели.
 */
@Composable
private fun MonthCalendarCard(
    monthTitle: String,
    leadingBlanks: Int,
    days: List<DayInfo>
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Column(
            modifier = Modifier.padding(18.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Календарь месяца",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(3.dp))

                    Text(
                        text = monthTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Icon(
                    imageVector = Icons.Default.DateRange,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StatisticsCalendar.weekDayLabels.forEach { label ->

                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            /*
             * Пустые клетки до первого числа — не дни: у них нет
             * состояния, поэтому они не кликаются и не подписаны.
             */
            val cells = buildList<DayInfo?> {
                repeat(leadingBlanks) { add(null) }
                addAll(days)
            }

            cells.chunked(DAYS_IN_WEEK).forEach { week ->

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {

                    week.forEach { day ->

                        if (day == null) {

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                            )
                        } else {

                            DayCircle(
                                day = day.dayOfMonth.toString(),
                                status = day.status,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Неполная последняя неделя: добиваем пустыми
                    // клетками, иначе числа уедут влево.
                    repeat(DAYS_IN_WEEK - week.size) {

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
            }

            Spacer(modifier = Modifier.height(10.dp))

            CalendarLegend(days = days)
        }
    }
}

private const val DAYS_IN_WEEK = 7

/**
 * Легенда календаря: что означает каждый цвет и сколько таких дней
 * в этом месяце.
 */
@Composable
private fun CalendarLegend(days: List<DayInfo>) {

    val completed = days.count { it.status == DayStatus.COMPLETED }
    val partial = days.count { it.status == DayStatus.PARTIAL }
    val missed = days.count { it.status == DayStatus.MISSED }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CalendarLegendItem(
                modifier = Modifier.weight(1f),
                status = DayStatus.COMPLETED,
                title = "Пройдено",
                value = completed
            )

            CalendarLegendItem(
                modifier = Modifier.weight(1f),
                status = DayStatus.PARTIAL,
                title = "Частично",
                value = partial
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CalendarLegendItem(
                modifier = Modifier.weight(1f),
                status = DayStatus.MISSED,
                title = "Пропущено",
                value = missed
            )

            CalendarLegendItem(
                modifier = Modifier.weight(1f),
                status = DayStatus.NONE,
                title = "Нет данных",
                value = days.count { it.status == DayStatus.NONE }
            )
        }
    }
}

@Composable
private fun CalendarLegendItem(
    modifier: Modifier,
    status: DayStatus,
    title: String,
    value: Int
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dayStatusColor(status))
        )

        Spacer(modifier = Modifier.width(6.dp))

        Text(
            text = "$title · $value",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// =================================================================
// БАННЕР СОХРАНЁННЫХ ДАННЫХ
// =================================================================

/**
 * Плашка «показаны сохранённые данные».
 *
 * Текст говорит ровно то, что происходит: данные уже на устройстве,
 * новые появятся после подключения. Это не ошибка пациента, поэтому
 * оформление спокойное (не error) и кнопка только «Обновить».
 *
 * [text] вынесен параметром: та же плашка объясняет и историю,
 * обновить которую не удалось, — вид одинаковый, слова разные.
 */
@Composable
private fun SavedDataBanner(
    text: String = "Показаны сохранённые данные; новые появятся при подключении",
    onRetry: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = text,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(onClick = onRetry) {
                Text("Обновить")
            }
        }
    }
}

// =================================================================
// LOADING
// =================================================================

@Composable
private fun LoadingCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Text(
                text = "Читаем сохранённые прохождения…",
                style = MaterialTheme.typography.bodyLarge
            )

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant
                    )
            )
        }
    }
}

// =================================================================
// ERROR
// =================================================================

/**
 * Карточка ошибки раздела.
 *
 * Заголовок параметром: у сводки ошибка — «не удалось прочитать
 * сохранённые прохождения», у истории — «не удалось загрузить
 * историю». Текст ошибки приходит готовым (репозиторий уже перевёл
 * исключение в человеческую фразу), а кнопка одна — «Повторить».
 */
@Composable
private fun ErrorCard(
    title: String,
    message: String?,
    onRetry: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(20.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = message ?: "Неизвестная ошибка",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = onRetry
            ) {
                Text("Повторить")
            }
        }
    }
}

// =================================================================
// EMPTY
// =================================================================

/**
 * Пустое состояние сводки.
 *
 * С v288 сводка считается за выбранный месяц, поэтому текст говорит об
 * этом прямо — «За этот месяц прохождений нет»: «Пока нет сохранённых
 * прохождений» при выбранном ноябре звучало бы как «всё потеряно».
 *
 * @param monthTitle выбранный месяц («Ноябрь 2026»); null — месяц ещё не
 *        определён (первый кадр до чтения кэша)
 */
@Composable
private fun EmptyStatisticsCard(monthTitle: String?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(25.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.BarChart,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "За этот месяц прохождений нет",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(5.dp))

            Text(
                text = if (monthTitle == null) {
                    "Пройдите опрос — здесь появятся все ваши опросы, " +
                            "отметки о прохождениях и календарь."
                } else {
                    "В месяце «$monthTitle» прохождений нет. Переключите " +
                            "месяц стрелками — прохождения за другие месяцы " +
                            "остались в «Истории»."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

// =================================================================
// HELPERS
// =================================================================

