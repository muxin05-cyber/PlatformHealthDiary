package com.example.healthdiary.feature.surveys.presentation.mine

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.components.HealthCard
import com.example.healthdiary.core.ui.components.StatusBadge
import com.example.healthdiary.core.ui.components.StatusBadgeTone
import com.example.healthdiary.core.ui.theme.AppTextStyles
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.theme.surveyCardCompleted
import com.example.healthdiary.core.ui.theme.surveyCardPending
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting
import com.example.healthdiary.feature.surveys.presentation.components.NoticeTone
import com.example.healthdiary.feature.surveys.presentation.components.SurveyNoticeCard

/**
 * Раздел «Мои опросы» вкладки «Опросы» (v287: вынесен из экрана).
 *
 * Здесь всё, что пациент уже получил: назначенные врачом, добавленные
 * из поиска и открытые по коду, включая завершённые. Вход один —
 * «Найти опрос» на всю ширину: закрытый опрос ищется по точному ID, а
 * код вводится уже в карточке поиска.
 *
 * Шапка экрана и переключатель разделов живут в `SurveysScreen`: этот
 * список — только содержимое раздела, поэтому его можно составить
 * рядом с «Моими врачами», не дублируя шапку.
 *
 * @param state состояние списка (`MySurveysViewModel`)
 * @param onOpenSearch открыть поиск (оверлей поверх вкладок)
 * @param onSurveySelected нажатие на карточку — детали опроса
 * @param onDeleteRequested «Удалить опрос» в меню карточки
 * @param onOpenAssignmentDialog плашка «Ждёт вашего решения»
 * @param onRetry повторить загрузку после ошибки
 * @param onDismissMessage закрыть сообщение об успехе
 */
@Composable
fun MySurveysList(
    state: MySurveysUiState,
    onOpenSearch: () -> Unit,
    onSurveySelected: (MySurveyItem) -> Unit,
    onDeleteRequested: (MySurveyItem) -> Unit,
    onOpenAssignmentDialog: () -> Unit,
    onRetry: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(Dimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {

        /*
         * Вход один — «Найти опрос» на всю ширину. Закрытый опрос
         * пациент ищет по точному ID, код вводится в карточке
         * результата; отдельной кнопки «Ввести код» нет.
         */
        item {

            Button(
                onClick = onOpenSearch,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Dimens.smallButtonHeight)
            ) {

                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "Найти опрос",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        if (state.message != null) {

            item {

                SurveyNoticeCard(
                    text = state.message.orEmpty(),
                    tone = NoticeTone.SUCCESS,
                    onDismiss = onDismissMessage
                )
            }
        }

        /*
         * Назначение ждёт решения (v259): «Позже» скрывает опрос из
         * списка, поэтому пациенту нужен явный путь обратно к окну
         * назначения — иначе опрос выглядел бы пропавшим до
         * перезапуска приложения или напоминания.
         */
        if (state.pendingAssignments > 0) {

            item {

                PendingAssignmentCard(
                    count = state.pendingAssignments,
                    onOpen = onOpenAssignmentDialog
                )
            }
        }

        when {

            state.isLoading && !state.isLoaded -> {

                item {

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {

                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            state.error != null -> {

                item {

                    HealthCard {

                        Text(
                            text = state.error.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedButton(
                            onClick = onRetry,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Повторить")
                        }
                    }
                }
            }

            /*
             * Пустой список и «нет принятых опросов» — разные вещи:
             * если назначение ждёт решения, о нём уже сказано плашкой
             * выше, и «Пока нет добавленных опросов» под ней только
             * запутало бы.
             */
            state.isEmpty && state.pendingAssignments == 0 -> {

                item {

                    HealthCard {

                        Text(
                            text = "Пока нет добавленных опросов",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "Найдите публичный опрос; закрытый откроется " +
                                    "по коду в поиске — врач мог передать его вам.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = onOpenSearch,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Найти опрос")
                        }
                    }
                }
            }

            else -> {

                if (state.active.isNotEmpty()) {

                    item { SectionTitle("Активные") }

                    items(
                        items = state.active,
                        key = { item -> "active_${item.id}" }
                    ) { item ->

                        MySurveyCard(
                            item = item,
                            onClick = { onSurveySelected(item) },
                            onDelete = { onDeleteRequested(item) }
                        )
                    }
                }

                if (state.completed.isNotEmpty()) {

                    item { SectionTitle("Завершённые") }

                    items(
                        items = state.completed,
                        key = { item -> "done_${item.id}" }
                    ) { item ->

                        MySurveyCard(
                            item = item,
                            onClick = { onSurveySelected(item) },
                            onDelete = { onDeleteRequested(item) }
                        )
                    }
                }
            }
        }
    }
}

/** Заголовок группы карточек. */
@Composable
private fun SectionTitle(text: String) {

    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
    )
}

/**
 * Плашка «Вам назначен опрос» (v259): назначение ждёт решения, а опрос
 * в списке не показывается.
 *
 * Нужна именно потому, что «Позже» скрывает опрос: без неё пациент,
 * закрывший окно, увидел бы список без этого опроса и не понял, куда он
 * делся. Кнопка возвращает к окну назначения — то же окно, что и при
 * новой проверке.
 */
@Composable
private fun PendingAssignmentCard(
    count: Int,
    onOpen: () -> Unit
) {

    HealthCard {

        Row(verticalAlignment = Alignment.Top) {

            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Assignment,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = "Ждёт вашего решения",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    /*
                     * Числительное не подставляем: падеж зависел бы от
                     * числа, а текст должен читаться одинаково при любом
                     * количестве назначений.
                     */
                    text = if (count == 1) {
                        "Пока вы не примете назначение, опрос не показывается " +
                                "в списке. Напомним о нём позже."
                    } else {
                        "Пока вы не примете назначения, эти опросы не показываются " +
                                "в списке. Напомним о них позже."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onOpen,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.smallButtonHeight)
        ) {

            Text(
                text = "Открыть назначение",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/**
 * Карточка опроса в списке: название крупно, кто назначил, краткое
 * описание, публичный ID/уровень/число вопросов, дата первого
 * прохождения, **«Пройден N раз»** (v288), статус и дата последней
 * активности. В меню карточки — «Удалить опрос».
 *
 * Счётчик прохождений появился потому, что сервер отдаёт одну запись на
 * шаблон (`lastCompletedAt`, `runs`): без счётчика карточка показывала
 * только последнее прохождение и читалась как «старые пропали».
 */
@Composable
private fun MySurveyCard(
    item: MySurveyItem,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {

    HealthCard(
        modifier = Modifier.clickable(onClick = onClick),
        /*
         * v262: подложка карточки — тоже по состоянию: активный опрос
         * заметно зелёный, пройденный — приглушённый. Список читается
         * с одного взгляда, а не по плашке в нижней строке.
         */
        backgroundColor = if (item.isActive) {
            surveyCardPending()
        } else {
            surveyCardCompleted()
        },
        /* Крупнее стандартной карточки: 20.dp воздуха вместо 18.dp. */
        contentPadding = PaddingValues(20.dp)
    ) {

        Row(verticalAlignment = Alignment.Top) {

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    /*
                     * v238: название опроса — тот же стиль, что и на
                     * карточках Главной и в истории Статистики
                     * ([AppTextStyles.cardTitle], 18 sp). Три строки
                     * вместо двух: длинные названия переносятся, а не
                     * обрываются точкой на узком экране.
                     */
                    text = SurveyFormatting.titleLabel(item.title),
                    style = AppTextStyles.cardTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                val assignedBy = SurveyFormatting.assignedByLabel(item)

                if (assignedBy.isNotEmpty()) {

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = assignedBy,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (!item.description.isNullOrBlank()) {

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = item.description.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = listOf(
                        SurveyFormatting.publicIdLabel(item.publicId),
                        SurveyFormatting.accessLabel(item.access),
                        SurveyFormatting.questionsLabel(item.questions)
                    ).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(2.dp))

            MySurveyMenu(onDelete = onDelete)
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = SurveyFormatting.firstPassedLabel(item),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        /*
         * v288: «Пройден 3 раза». Без счётчика карточка показывала только
         * последнее прохождение, и пациент после обновления приложения
         * видел «пропали прохождения».
         */
        SurveyFormatting.runsCountLabel(item)
            .takeIf { it.isNotEmpty() }
            ?.let { label ->

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

        Spacer(modifier = Modifier.height(10.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {

            StatusChip(item = item)

            Spacer(modifier = Modifier.weight(1f))

            SurveyFormatting.activityLabel(item)
                .takeIf { it.isNotEmpty() }
                ?.let { label ->

                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
        }
    }
}

/**
 * Меню карточки. Пока действие одно — «Удалить опрос»; меню вынесено
 * в отдельный компонент, чтобы удаление не путалось с нажатием на
 * карточку (карточка открывает детали).
 *
 * Оформление — как у карточек и диалогов приложения: поверхность
 * темы, тонкая граница, скругление [Dimens.smallCardRadius] и цвет
 * ошибки у пункта удаления. Без этого `DropdownMenu` берёт
 * `surfaceContainer` из стандартной схемы M3 (он в теме не
 * переопределён): в светлой это сиреневый, в тёмной —
 * почти фиолетовый фон поверх тёплых карточек.
 */
@Composable
private fun MySurveyMenu(onDelete: () -> Unit) {

    var expanded by remember { mutableStateOf(false) }

    Box {

        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(40.dp)
        ) {

            Icon(
                imageVector = Icons.Outlined.MoreVert,
                contentDescription = "Действия с опросом",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(Dimens.smallCardRadius),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline
            )
        ) {

            DropdownMenuItem(
                text = {

                    Text(
                        text = "Удалить опрос",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                },
                leadingIcon = {

                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                },
                onClick = {
                    expanded = false
                    onDelete()
                }
            )
        }
    }
}

/**
 * Плашка статуса: «К прохождению» / «Начат» / «Пройден».
 *
 * v262: цвета и форма — общие с карточками Главной ([StatusBadge]).
 * Раньше «в работе» на этой карточке было зелёным, а «завершён» —
 * бежевым (`surfaceVariant`), то есть пройденный опрос выглядел
 * «неактивной кнопкой», а не спокойным пройденным состоянием.
 *
 * v289: у возобновлённого опроса подпись «Начат», а не «К прохождению»:
 * пациент уже ответил на часть вопросов, и «к прохождению» читалось бы
 * как «ещё не открывал». Сервер при этом может продолжать отдавать
 * «завершён» — тогда карточка говорила «Пройден», хотя опрос продолжили.
 */
@Composable
private fun StatusChip(item: MySurveyItem) {

    val label: String
    val tone: StatusBadgeTone

    when {
        !item.isActive -> {
            label = "Пройден"
            tone = StatusBadgeTone.Completed
        }

        item.resumed -> {
            label = "Начат"
            tone = StatusBadgeTone.Pending
        }

        else -> {
            label = "К прохождению"
            tone = StatusBadgeTone.Pending
        }
    }

    StatusBadge(text = label, tone = tone)
}
