package com.example.healthdiary.feature.surveys.presentation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.home.domain.model.SurveyType
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

// ─────────────────────────────────────────────
// СЕТКА ЭКРАНА
// ─────────────────────────────────────────────

/** Воздух между крупными блоками: шапка → факты → тексты → удаление. */
private val BlockSpacing = 20.dp

/** Расстояние между «плитками» быстрых фактов. */
private val TileSpacing = 12.dp

/**
 * Ширина экрана, начиная с которой факты идут в две колонки.
 *
 * Порог именно по ширине окна, а не содержимого: на 390 px две
 * колонки дают плитку около 170 dp — подпись «Первое прохождение»
 * и значение «Ещё не проходили» в неё помещаются. На 320 px плитка
 * вышла бы около 130 dp, и всё это ломалось бы по слогам — там
 * одна колонка.
 */
private val TwoColumnMinWidth = 360.dp

/** Скругления экрана: шапка-герой крупнее служебных плиток. */
private val HeroRadius = 24.dp
private val TileRadius = 18.dp
private val SectionCardRadius = 20.dp

/**
 * Экран информации об опросе — полноэкранный, а не маленький диалог.
 *
 * Композиция сверху вниз:
 *  1. закреплённая шапка «Информация об опросе» с крестиком;
 *  2. hero-блок: мягкий градиент от шалфея к поверхности, иконка
 *     опроса в круге, название засечками, плашка статуса и строка
 *     «Категория · Публичный/Закрытый»;
 *  3. строка-резюме чипами: «12 вопросов», «5 прохождений»;
 *  4. «Сведения» — плитки фактов в две колонки (на узком экране
 *     в одну): кто назначил, автор, когда назначен, периодичность,
 *     первое и последнее прохождение;
 *  5. «Описание» и «Инструкция» — карточки с иконками и текстом
 *     `bodyLarge`;
 *  6. «Удалить опрос» — текстовая кнопка в цвете ошибки после
 *     разделителя.
 *
 * Раньше здесь был ровный фон и таблица «подпись — значение»
 * в несколько столбцов: экран читался как выписка, а не как
 * страница опроса. Теперь у него есть визуальный центр (hero),
 * иерархия размеров (23 → 20/18 → bodyLarge → labelLarge) и одинаковая
 * сетка отступов 16–20 dp.
 *
 * Кнопки перехода к прохождению здесь нет: экран информационный.
 * Начать или продолжить опрос можно карточками Главной и диалогом
 * нового назначения, а «Мои опросы» — это библиотека опросов, где
 * пациент читает условия, а не проходит.
 *
 * <h2>Два входа (v259)</h2>
 *
 * Экран открывается в двух ролях, и различаются они только действиями:
 *  • **из «Моих опросов»** — внизу тихое «Удалить опрос»;
 *  • **из окна «Вам назначен опрос» → «Подробнее»** — под шапкой две
 *    кнопки, «Отклонить» слева и «Принять опрос» справа, а удаления нет:
 *    опроса в списке ещё нет. Крестик и системная «Назад» возвращают к
 *    диалогу назначения, не принимая его — пациент мог просто посмотреть.
 *
 * Почему окно на весь экран, а не отдельный маршрут: вкладка «Мои
 * опросы» живёт в pager'е, и переход уничтожал бы его состояние.
 * Полноэкранный `Dialog` не разрушает pager, перекрывает вкладки и
 * нижнюю панель, а системная кнопка «Назад» закрывает его сама.
 *
 * Прокручивается только содержимое: шапка с крестиком закреплена
 * сверху, иначе на 390 px длинное описание уводило бы кнопку
 * закрытия за экран.
 *
 * @param item опрос из «Моих опросов»
 * @param accountId аккаунт пациента (нужен для кэша прохождений)
 * @param surveyRepository репозиторий: из него берётся периодичность
 * @param onDismiss закрыть экран
 * @param onDelete запросить удаление опроса (подтверждение — у экрана);
 *        `null` — удаление не предлагается (опрос ещё не в «Моих опросах»)
 * @param onDecline «Отклонить» — действие назначения (v259), `null` —
 *        экран открыт из списка, а не из окна назначения
 * @param onAccept «Принять опрос» — действие назначения (v259)
 */
@Composable
fun SurveyDetailDialog(
    item: MySurveyItem,
    accountId: String,
    surveyRepository: SurveyRepository,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onDecline: (() -> Unit)? = null,
    onAccept: (() -> Unit)? = null
) {

    val title = SurveyFormatting.titleLabel(item.title).ifBlank { "Опрос" }

    /*
     * Строка под названием: категория и доступ. Публичный ID сюда не
     * входит — он уже стоит в карточке списка, а в деталях важнее
     * смысл («что это за опрос»), а не шестизначный код.
     * Пустые части не дают лишних разделителей.
     */
    val meta = listOf(
        SurveyFormatting.categoryLabel(item.category),
        SurveyFormatting.accessLabel(item.access)
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    val assignedBy = SurveyFormatting.assignedByLabel(item)
    val assignedDate = SurveyFormatting.assignedDateLabel(item)
    val firstPassedDate = SurveyFormatting.firstPassedDateLabel(item)
    val lastActivityDate = SurveyFormatting.lastActivityDateLabel(item)

    /*
     * Автор показывается только когда он не совпадает с тем, кто
     * назначил: у опроса от врача это одно и то же лицо, и плитка
     * повторяла бы соседнюю.
     */
    val authorName = item.authorName?.trim().orEmpty()

    val showAuthor = authorName.isNotEmpty() &&
            !authorName.equals(
                item.assignedByDisplayName?.trim(),
                ignoreCase = true
            )

    /*
     * Периодичность: в `MySurveyItem` её нет — сервер отдаёт частоту
     * только вместе с прохождением. Подгружаем асинхронно, чтобы
     * карточка не ждала базу: пока значения нет, плитки просто нет.
     */
    val frequency by produceState<String?>(
        initialValue = null,
        item.id,
        item.templateId,
        accountId
    ) {
        value = resolveFrequencyLabel(
            accountId = accountId,
            surveyRepository = surveyRepository,
            item = item
        )
    }

    /*
     * Плитки быстрых фактов. Пустые поля сюда не попадают — экран не
     * должен показывать прочерки там, где сервер ничего не прислал.
     * «Первое прохождение» есть всегда: «Ещё не проходили» — это
     * нормальное состояние, а не отсутствие данных.
     */
    val facts = buildList {

        if (assignedBy.isNotEmpty()) {

            add(
                Fact(
                    label = "Кто назначил",
                    /* Без двоеточия: подпись плитки уже говорит «кто». */
                    value = SurveyFormatting.assignedByAssignLabel(item),
                    icon = Icons.Outlined.PersonOutline
                )
            )
        }

        if (showAuthor) {

            add(
                Fact(
                    label = "Автор",
                    value = authorName,
                    icon = Icons.Outlined.Badge
                )
            )
        }

        if (assignedDate.isNotEmpty()) {

            add(
                Fact(
                    label = "Когда назначен",
                    value = assignedDate,
                    icon = Icons.Outlined.Event
                )
            )
        }

        frequency?.let { label ->

            add(
                Fact(
                    label = "Периодичность",
                    value = label,
                    icon = Icons.Outlined.Repeat
                )
            )
        }

        add(
            Fact(
                label = "Первое прохождение",
                value = firstPassedDate,
                icon = Icons.Outlined.Flag
            )
        )

        if (lastActivityDate.isNotEmpty()) {

            add(
                Fact(
                    label = "Последнее прохождение",
                    value = lastActivityDate,
                    icon = Icons.Outlined.History
                )
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {

        /*
         * Окно диалога прозрачное, свой фон он обязан нарисовать сам.
         * Здесь — ровный фон темы (как у полноэкранного просмотра
         * Советчика): декор приложения нарисован один раз под
         * pager'ом и в отдельное окно не попадает.
         */
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {

            /*
             * Появление экрана — мягкий подъём на пару десятков
             * пикселей с растворением: заметно, что экран «пришёл»,
             * но без пружин и масштабирования.
             */
            val visibleState = remember { MutableTransitionState(false) }

            visibleState.targetState = true

            AnimatedVisibility(
                visibleState = visibleState,
                enter = fadeIn(
                    animationSpec = tween(durationMillis = 180)
                ) + slideInVertically(
                    animationSpec = tween(durationMillis = 260),
                    initialOffsetY = { fullHeight -> fullHeight / 26 }
                )
            ) {

                Column(modifier = Modifier.fillMaxSize()) {

                    InfoTopBar(onClose = onDismiss)

                    /*
                     * Действия назначения (v259) — под шапкой, вне
                     * прокрутки: решение о назначении не должно уезжать
                     * за экран вместе с длинным описанием.
                     */
                    if (onDecline != null || onAccept != null) {

                        AssignmentActions(
                            onDecline = onDecline,
                            onAccept = onAccept
                        )
                    }

                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {

                        val twoColumns = maxWidth >= TwoColumnMinWidth

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = Dimens.screenPadding)
                        ) {

                            Spacer(modifier = Modifier.height(12.dp))

                            SurveyHero(
                                title = title,
                                /*
                                 * v289: состояние берётся из [MySurveyItem.isActive] —
                                 * локально возобновлённое прохождение важнее
                                 * серверного «завершён», иначе в диалоге стояло
                                 * «Завершён», а кнопка вела в незакрытое
                                 * прохождение.
                                 */
                                active = item.isActive,
                                meta = meta
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            SummaryChips(
                                questions = item.questions,
                                runs = item.runs
                            )

                            Spacer(modifier = Modifier.height(BlockSpacing))

                            SectionTitle(text = "Сведения")

                            Spacer(modifier = Modifier.height(12.dp))

                            FactTiles(
                                facts = facts,
                                twoColumns = twoColumns
                            )

                            Spacer(modifier = Modifier.height(BlockSpacing))

                            InfoCard(
                                icon = Icons.Outlined.Description,
                                title = "Описание",
                                text = item.description,
                                emptyText = "Создатель опроса не заполнил описание"
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            InfoCard(
                                icon = Icons.AutoMirrored.Outlined.MenuBook,
                                title = "Инструкция",
                                text = item.instruction,
                                emptyText = "Создатель опроса не заполнил инструкцию"
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            /*
                             * Удаление — второстепенное действие, в цвете
                             * ошибки. В окне назначения его нет: опроса в
                             * «Моих опросах» ещё нет, и «удалять» нечего.
                             */
                            onDelete?.let { delete ->

                                Hairline()

                                Spacer(modifier = Modifier.height(4.dp))

                                DeleteAction(onDelete = delete)

                                Spacer(modifier = Modifier.height(24.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Действия назначения (v259): слева «Отклонить», справа «Принять опрос».
 *
 * Тот же экран, что и в «Моих опросах», но назначение требует решения —
 * и оно стоит первым, до описания: пациент видит оба варианта, не
 * прокручивая карточку.
 *
 * «Отклонить» — контурная кнопка, «Принять опрос» — залитая: принятие
 * основное действие, но отказ не спрятан и не мельче. Обе занимают
 * половину ширины: на 390 px подпись «Принять опрос» переносится только
 * при очень крупном системном шрифте, и тогда высота растёт, а не
 * обрезается.
 *
 * Доступность: подписи кнопок — обычный текст 15 sp (не иконки), высота
 * 48 dp — не меньше минимальной области нажатия; порядок обхода
 * экранным диктором слева направо совпадает с порядком на экране.
 */
@Composable
private fun AssignmentActions(
    onDecline: (() -> Unit)?,
    onAccept: (() -> Unit)?
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = Dimens.screenPadding,
                end = Dimens.screenPadding,
                top = 12.dp,
                bottom = 4.dp
            ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        if (onDecline != null) {

            OutlinedButton(
                onClick = onDecline,
                shape = RoundedCornerShape(15.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {

                Text(
                    text = "Отклонить",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp
                    ),
                    maxLines = 2
                )
            }
        }

        if (onAccept != null) {

            Button(
                onClick = onAccept,
                shape = RoundedCornerShape(15.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
            ) {

                Text(
                    text = "Принять опрос",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 2
                )
            }
        }
    }
}

// ─────────────────────────────────────────────
// ШАПКА ЭКРАНА
// ─────────────────────────────────────────────

/**
 * Закреплённая шапка: подпись «Информация об опросе» и круглая
 * кнопка «Закрыть».
 *
 * Название опроса сюда не поднимается — оно живёт в hero-блоке
 * крупным засечным шрифтом, и в шапке повторялось бы дважды.
 */
@Composable
private fun InfoTopBar(onClose: () -> Unit) {

    Column(modifier = Modifier.fillMaxWidth()) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = Dimens.screenPadding,
                    end = 12.dp,
                    top = 10.dp,
                    bottom = 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = "Информация об опросе",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.4.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = CircleShape
                    )
            ) {

                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Закрыть",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Hairline(alpha = 0.5f)
    }
}

// ─────────────────────────────────────────────
// HERO
// ─────────────────────────────────────────────

/**
 * Hero-блок: иконка опроса в круге, название засечками, статус и тип.
 *
 * Фон — не «фонарь», а две близкие точки темы: `primaryContainer`,
 * подмешанный к `surfaceVariant`, и обычная `surface` снизу. В светлой
 * теме это мягкий шалфей, уходящий в кремовый, в тёмной — чуть более
 * светлая зелень, уходящая в поверхность карточек. Никаких светлых
 * констант палитры: в тёмной теме они дали бы белое пятно.
 *
 * Декоративный элемент — одно размытое пятно в правом верхнем углу:
 * оно ловится фоном под иконкой и не конкурирует с текстом.
 */
@Composable
private fun SurveyHero(
    title: String,
    active: Boolean,
    meta: String
) {

    val scheme = MaterialTheme.colorScheme

    val shape = RoundedCornerShape(HeroRadius)

    /*
     * Градиент строится из токенов: верх — смесь поверхности с
     * зелёным контейнером, низ — сама поверхность. Пересобирается
     * вместе со сменой темы, а не в каждом кадре.
     */
    val backgroundBrush = remember(
        scheme.surfaceVariant,
        scheme.primaryContainer,
        scheme.surface
    ) {
        Brush.verticalGradient(
            colors = listOf(
                lerp(scheme.surfaceVariant, scheme.primaryContainer, 0.85f),
                scheme.surface
            )
        )
    }

    val glowBrush = remember(scheme.primary) {
        Brush.radialGradient(
            colors = listOf(
                scheme.primary.copy(alpha = 0.22f),
                Color.Transparent
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(brush = backgroundBrush, shape = shape)
            .border(
                width = 1.dp,
                color = scheme.outline.copy(alpha = 0.9f),
                shape = shape
            )
            /*
             * Клип стоит последним: он обрезает декоративное пятно по
             * скруглению, но не срезает градиент и рамку.
             */
            .clip(shape)
    ) {

        /* Мягкое пятно: половина круга уходит за верхний правый угол. */
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 58.dp, y = (-74).dp)
                .size(190.dp)
                .background(brush = glowBrush, shape = CircleShape)
        )

        Column(
            modifier = Modifier.padding(Dimens.screenPadding)
        ) {

            Box(
                modifier = Modifier
                    .size(60.dp)
                    .background(
                        color = scheme.primary,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Assignment,
                    contentDescription = null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 23.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = scheme.onSurface
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {

                StatusPill(active = active)

                if (meta.isNotEmpty()) {

                    Spacer(modifier = Modifier.width(10.dp))

                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        /*
                         * Вес без `fill`: на широком экране текст стоит
                         * сразу за плашкой, на узком — переносится
                         * внутри оставшегося места.
                         */
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            /* Акцентная полоска: подчёркивает hero, но не шумит. */
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(3.dp)
                    .background(
                        color = scheme.primary.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(2.dp)
                    )
            )
        }
    }
}

/** Плашка статуса: «В работе» / «Завершён» — как у карточки списка. */
@Composable
private fun StatusPill(active: Boolean) {

    val container = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }

    val content = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = container
    ) {

        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            /* Точка-индикатор: статус читается даже боковым зрением. */
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = content, shape = CircleShape)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = SurveyFormatting.statusLabel(active),
                style = MaterialTheme.typography.labelLarge,
                color = content
            )
        }
    }
}

// ─────────────────────────────────────────────
// СТРОКА-РЕЗЮМЕ
// ─────────────────────────────────────────────

/**
 * Резюме опроса чипами: «12 вопросов», «5 прохождений».
 *
 * `FlowRow`, а не `Row`: на 320 px две подписи в строку не влезают,
 * а рвать их или уменьшать шрифт ниже 14 sp нельзя.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryChips(questions: Int, runs: Int) {

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {

        SummaryChip(
            icon = Icons.Outlined.Quiz,
            text = SurveyFormatting.questionsLabel(questions)
        )

        SummaryChip(
            icon = Icons.Outlined.Autorenew,
            text = runsLabel(runs)
        )
    }
}

/** Один чип резюме: иконка в акценте темы и подпись. */
@Composable
private fun SummaryChip(icon: ImageVector, text: String) {

    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {

        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 14.sp,
                    lineHeight = 18.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * «1 прохождение», «2 прохождения», «5 прохождений».
 *
 * Отдельная функция, а не ветка в тексте: склонение нужно и чипу,
 * и будущим правкам, а `questionsWord` в [SurveyFormatting] — про
 * вопросы, у него другое слово.
 */
private fun runsLabel(count: Int): String {

    if (count <= 0) return "Нет прохождений"

    val word = when {

        count % 100 in 11..14 -> "прохождений"

        count % 10 == 1 -> "прохождение"

        count % 10 in 2..4 -> "прохождения"

        else -> "прохождений"
    }

    return "$count $word"
}

// ─────────────────────────────────────────────
// БЫСТРЫЕ ФАКТЫ
// ─────────────────────────────────────────────

/** Одна плитка быстрых фактов: иконка, мелкая подпись, крупное значение. */
private data class Fact(
    val label: String,
    val value: String,
    val icon: ImageVector
)

/**
 * Сетка фактов: две колонки на ширине от 360 dp, иначе одна.
 *
 * В строке из двух плиток высота выравнивается по более высокой
 * ([IntrinsicSize.Min]): иначе «Ещё не проходили» в двух строках
 * оставляло бы соседнюю плитку заметно ниже и сетка выглядела бы
 * рваной.
 */
@Composable
private fun FactTiles(facts: List<Fact>, twoColumns: Boolean) {

    if (twoColumns) {

        Column(verticalArrangement = Arrangement.spacedBy(TileSpacing)) {

            facts.chunked(2).forEach { pair ->

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(TileSpacing)
                ) {

                    pair.forEach { fact ->

                        FactTile(
                            fact = fact,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }

                    /* Нечётное число: вторая половина строки пустая. */
                    if (pair.size == 1) {

                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    } else {

        Column(verticalArrangement = Arrangement.spacedBy(TileSpacing)) {

            facts.forEach { fact ->

                FactTile(
                    fact = fact,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/** Плитка факта: иконка с подписью сверху, значение — крупно снизу. */
@Composable
private fun FactTile(fact: Fact, modifier: Modifier = Modifier) {

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(TileRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)
        ),
        tonalElevation = 0.dp
    ) {

        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        ) {

            Row(verticalAlignment = Alignment.Top) {

                Icon(
                    imageVector = fact.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(17.dp)
                )

                Spacer(modifier = Modifier.width(7.dp))

                Text(
                    text = fact.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 14.sp,
                        lineHeight = 18.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = fact.value,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

// ─────────────────────────────────────────────
// ТЕКСТОВЫЕ РАЗДЕЛЫ
// ─────────────────────────────────────────────

/** Заголовок раздела: засечки, 18 sp — на шаг ниже названия опроса. */
@Composable
private fun SectionTitle(text: String) {

    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = 18.sp,
            lineHeight = 24.sp
        ),
        color = MaterialTheme.colorScheme.onSurface
    )
}

/**
 * Карточка «Описание» или «Инструкция»: иконка в мягком круге,
 * заголовок и текст 16 sp при межстрочном 24 sp.
 *
 * Пустой текст — не ошибка и не поломка: карточка перекрашивается
 * в `surfaceVariant`, а вместо пустого места стоит спокойная
 * подсказка с иконкой сведения — пациент видит, что автор опрос не
 * описал, а не что приложение не загрузило данные. Это не цвет
 * ошибки: отсутствие описания ничего не сломало.
 */
@Composable
private fun InfoCard(
    icon: ImageVector,
    title: String,
    text: String?,
    emptyText: String
) {

    val scheme = MaterialTheme.colorScheme

    val body = text?.trim().orEmpty()

    val filled = body.isNotEmpty()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(SectionCardRadius),
        color = if (filled) scheme.surface else scheme.surfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = scheme.outline.copy(alpha = 0.75f)
        ),
        tonalElevation = 0.dp
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = Dimens.screenPaddingSmall,
                vertical = 16.dp
            )
        ) {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(
                            color = if (filled) {
                                scheme.primaryContainer
                            } else {
                                scheme.surface
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {

                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (filled) {
                            scheme.primary
                        } else {
                            scheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 18.sp,
                        lineHeight = 24.sp
                    ),
                    color = scheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (filled) {

                Text(
                    text = body,
                    style = bodyTextStyle(),
                    color = scheme.onSurface
                )
            } else {

                Row(verticalAlignment = Alignment.Top) {

                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .size(18.dp)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = emptyText,
                        style = bodyTextStyle(),
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Текст описания и инструкции — `bodyLarge` темы.
 */
@Composable
private fun bodyTextStyle(): TextStyle =
    MaterialTheme.typography.bodyLarge

// ─────────────────────────────────────────────
// НИЗ ЭКРАНА
// ─────────────────────────────────────────────

/** Тонкая линия-разделитель: цвет и прозрачность из темы. */
@Composable
private fun Hairline(alpha: Float = 0.45f) {

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                MaterialTheme.colorScheme.outline.copy(alpha = alpha)
            )
    )
}

/**
 * «Удалить опрос» — текстовая кнопка на всю ширину в цвете ошибки
 * после разделителя.
 *
 * Это единственное действие экрана и оно разрушающее, поэтому
 * выглядит тихо: без заливки, без акцентной рамки. Подтверждение
 * покажет отдельный диалог вкладки.
 */
@Composable
private fun DeleteAction(onDelete: () -> Unit) {

    TextButton(
        onClick = onDelete,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.error
        )
    ) {

        Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = "Удалить опрос",
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

// ─────────────────────────────────────────────
// ПЕРИОДИЧНОСТЬ
// ─────────────────────────────────────────────

/**
 * Периодичность прохождения словами: «Ежедневно», «Еженедельно»,
 * «Ежемесячно».
 *
 * Частоты нет в `MySurveyItem`, поэтому она берётся из прохождений:
 * `SurveyInstanceDto.surveyType` (`DAILY`/`WEEKLY`/`MONTHLY`).
 */
private fun frequencyLabel(type: SurveyType): String = when (type) {

    SurveyType.daily -> "Ежедневно"

    SurveyType.weekly -> "Еженедельно"

    SurveyType.monthly -> "Ежемесячно"
}

/**
 * Подпись периодичности для опроса — или null, если её не узнать.
 *
 * Источник — кэш прохождений: его наполняет `GET api/surveys` (на
 * старом сервере — `GET api/surveys/today`), и у каждого прохождения
 * есть `surveyType`. Сопоставляем по `templateId` шаблона.
 *
 * Если прохождения в кэше нет, один раз просим обновление: расписание
 * могло появиться на сервере после последней синхронизации. Сеть
 * недоступна или частоты всё равно нет — возвращаем null, и плитку
 * «Периодичность» экран не рисует: выдуманная частота в медицинском
 * приложении хуже пустого места.
 */
private suspend fun resolveFrequencyLabel(
    accountId: String,
    surveyRepository: SurveyRepository,
    item: MySurveyItem
): String? {

    val templateKey = item.templateId?.takeIf { it.isNotBlank() } ?: item.id

    cachedSurveyType(accountId, surveyRepository, templateKey)
        ?.let { return frequencyLabel(it) }

    runCatching { surveyRepository.refreshFromServer(accountId) }

    return cachedSurveyType(accountId, surveyRepository, templateKey)
        ?.let { frequencyLabel(it) }
}

/**
 * Частота прохождения шаблона по кэшу прохождений.
 *
 * Ошибку чтения базы не пробрасываем: экран информации не должен
 * падать из-за отсутствующей строки кэша.
 */
private suspend fun cachedSurveyType(
    accountId: String,
    surveyRepository: SurveyRepository,
    templateKey: String
): SurveyType? = runCatching {
    surveyRepository.cachedSurveys(accountId)
        .firstOrNull { survey -> survey.templateId == templateKey }
        ?.surveyType
}.getOrNull()
