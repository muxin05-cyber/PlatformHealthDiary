package com.example.healthdiary.feature.home.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.components.StatusBadge
import com.example.healthdiary.core.ui.components.StatusBadgeTone
import com.example.healthdiary.core.ui.theme.AppTextStyles
import com.example.healthdiary.core.ui.theme.overdueAccent
import com.example.healthdiary.core.ui.theme.softOverdueContainer
import com.example.healthdiary.core.ui.theme.successAccent
import com.example.healthdiary.core.ui.theme.surveyCardCompleted
import com.example.healthdiary.core.ui.theme.surveyCardPending
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.dto.SurveyInstanceDto

private const val STATUS_COMPLETED = "COMPLETED"

/** Радиус карточки: v252 — 20 dp, «пастельная» форма без рамки. */
private val CardCorner = 20.dp

/**
 * Минимальная высота карточки списка опросов: 76 dp.
 *
 * Ширина карточки ограничена полями экрана, поэтому «крупнее/мельче»
 * на Главной делается высотой.
 */
private val CardMinHeight = 76.dp

/**
 * Внутренние отступы карточки списка опросов.
 *
 * Слева 15 dp — под кружок с иконкой, справа 13 dp — под кружок со
 * стрелкой. Одни и те же у карточки опроса и у пустого состояния
 * раздела: это один и тот же прямоугольник.
 */
private val CardPadding = PaddingValues(
    start = 15.dp,
    end = 13.dp,
    top = 13.dp,
    bottom = 13.dp
)

/** Диаметр кружка с иконкой. */
private val IconCircleSize = 38.dp

/** Диаметр кружка со стрелкой — цель поменьше, чтобы не давить. */
private val ArrowCircleSize = 34.dp

/**
 * Подпись даты карточки: «24.10.2026 · 09:00», а если время начала
 * неизвестно — только «24.10.2026».
 */
private fun surveyTimeLabel(survey: SurveyInstanceDto): String {
    val date = DateFormats.isoToDisplay(survey.date)
    val time = DateFormats.timeOfIso(survey.startedAt) ?: return date
    return "$date · $time"
}

/**
 * Контейнер карточки списка опросов: пастельная поверхность, радиус 20 dp,
 * минимальная высота 76 dp и отступы.
 *
 * v252: рамка и полоса состояния убраны. Состояние теперь читается по
 * оттенку подложки и по иконке в кружке, а справа стоит только стрелка —
 * карточка перестала быть «формой с пятью сигналами сразу».
 *
 * @param color пастельный оттенок по состоянию опроса
 * @param onClick нажатие на всю площадь; `null` — карточка не кликабельна.
 */
@Composable
private fun SurveyCardShell(
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(CardCorner)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = CardMinHeight)
            /*
             * v252: мягкая тень вместо рамки. Пастельная подложка на
             * тёплой бумаге фона почти не отличается от неё по цвету,
             * и без тени карточка «прилипала» к фону — на светлой теме
             * это особенно заметно у верхнего края экрана, где бумага
             * почти белая.
             */
            .shadow(
                elevation = 2.dp,
                shape = shape,
                clip = false
            )
            .clip(shape)
            .background(color)
            /*
             * Нажать можно на всю карточку, а не только на стрелку:
             * по большой цели проще попасть пальцем.
             */
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(CardPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * Карточка опроса на Главной.
 *
 * v230: полоса статуса у левого края.
 *
 * v231: лёгкая заливка по состоянию.
 *
 * v252: «пастель». Рамка и полоса убраны, действие — стрелка в кружке
 * вместо контурной кнопки «Начать/Пройти». Причина: в карточке
 * одновременно жили полоса, заливка, иконка, подпись статуса и кнопка —
 * пять сигналов на одну строку списка; на экране из нескольких опросов
 * это читалось как «стена форм».
 *
 * Что осталось от состояния:
 *  • оттенок подложки (зелёный / терракота / шалфей);
 *  • иконка в кружке: опрос → документ, начатый → «продолжить»,
 *    просроченный и пропущенный → часы, пройденный → галочка;
 *  • стрелка справа одна и та же: она значит «открыть», а не
 *    конкретное действие.
 *
 * Текстовый статус («Пройден», «В процессе», «3 вопроса») с карточки
 * убран: он дублировал иконку и оттенок, а количество вопросов видно
 * внутри опроса. Начатый опрос отличается от нового иконкой — это
 * единственное состояние, которое иначе не прочитать.
 */
@Composable
fun SurveyCard(
    survey: SurveyInstanceDto,
    isOverdue: Boolean,
    onSurveyClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isCompleted = survey.status == STATUS_COMPLETED
    val isAbandoned = survey.statusCode == "abandoned"
    val isStarted = survey.questionsAnswered > 0
    val category = survey.category.trim()

    /*
     * Акцент — из темы: в тёмной теме те же роли играют светлые
     * оттенки, иначе иконка и стрелка на тёмной подложке не читались.
     */
    val accentColor = when {
        isAbandoned || isOverdue -> overdueAccent()
        isCompleted -> successAccent()
        else -> MaterialTheme.colorScheme.primary
    }

    /*
     * Два оттенка зелёного (v262).
     *
     * «К прохождению» — насыщенный зелёный, «пройден» — спокойный
     * приглушённый: разницу видно, не читая подпись. Раньше активный
     * опрос был бежевым (`surfaceVariant`), и «что ещё не пройдено»
     * приходилось выяснять по иконке. Просроченные и брошенные
     * остаются в терракоте — это не «зелёное» состояние.
     */
    val cardColor = when {
        isAbandoned || isOverdue -> lerp(
            MaterialTheme.colorScheme.surface,
            softOverdueContainer(),
            0.60f
        )

        isCompleted -> surveyCardCompleted()

        else -> surveyCardPending()
    }

    /*
     * Иконка — единственный сигнал, который различает «начатый» и
     * «новый» опрос: после отказа от текстового статуса их подложки и
     * иконки документа совпадали бы.
     */
    val icon: ImageVector = when {
        isCompleted -> Icons.Outlined.CheckCircle
        isAbandoned || isOverdue -> Icons.Outlined.Schedule
        isStarted -> Icons.Outlined.PlayArrow
        else -> Icons.Outlined.Description
    }

    val typeLabel = "${survey.surveyType.displayName} опрос"

    /*
     * Бейдж состояния (v262). Подпись одна на карточку, поэтому она не
     * повторяет иконку, а прямо называет состояние: «К прохождению»,
     * «Начат», «Пройден», «Просрочен». Тон — из общей палитры
     * ([StatusBadge]): насыщенный зелёный для того, что ещё надо
     * пройти, приглушённый — для пройденного, терракота — для
     * просроченного.
     */
    val badgeLabel = when {
        isAbandoned -> "Остановлен"
        isOverdue -> "Просрочен"
        isCompleted -> "Пройден"
        isStarted -> "Начат"
        else -> "К прохождению"
    }

    val badgeTone = when {
        isAbandoned || isOverdue -> StatusBadgeTone.Overdue
        isCompleted -> StatusBadgeTone.Completed
        else -> StatusBadgeTone.Pending
    }

    /*
     * Название опроса с сервера (`title`) — заголовок карточки.
     * Пусто/нет поля (старый сервер, кэш, прохождение без шаблона) —
     * остаётся прежняя подпись по типу, чтобы заголовок не пропал.
     */
    val title = survey.title
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: typeLabel

    SurveyCardShell(
        color = cardColor,
        modifier = modifier,
        onClick = { onSurveyClick(survey.id) }
    ) {

        Box(
            modifier = Modifier
                .size(IconCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                /*
                 * Название — 18 sp ([AppTextStyles.cardTitle], как на
                 * «Моих опросах» и в истории Статистики). Длинное
                 * название переносится до трёх строк и только потом
                 * обрезается.
                 */
                text = title,
                style = AppTextStyles.cardTitle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                /*
                 * v235: категория опроса — на карточке, перед датой.
                 * Цветом темы, чтобы строка не сливалась с датой.
                 *
                 * Режим «несколько раз в день» даёт несколько карточек
                 * на одну дату — время начала различает их. Без
                 * startedAt (старый сервер) остаётся только дата.
                 *
                 * v252: 12 sp — строка должна влезать в одну строку
                 * рядом с кружками; иначе дата обрезалась бы у
                 * большинства опросов.
                 */
                text = buildAnnotatedString {

                    if (category.isNotBlank()) {

                        withStyle(
                            SpanStyle(
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        ) {
                            append(category)
                        }

                        append(" · ")
                    }

                    append(surveyTimeLabel(survey))
                },
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            StatusBadge(
                text = badgeLabel,
                tone = badgeTone
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        /*
         * Стрелка в кружке — единственное действие на карточке.
         * Нажимается вся карточка, поэтому отдельного обработчика у
         * стрелки нет: это визуальный намёк, а не вторая цель.
         */
        Box(
            modifier = Modifier
                .size(ArrowCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Пустое состояние раздела на Главной: иконка и строка текста.
 *
 * Контейнер общий с карточкой опроса ([SurveyCardShell]), поэтому
 * ширина, минимальная высота 76 dp, радиус 20 dp и отступы совпадают до
 * пикселя. Кружок под иконку здесь залит `surfaceVariant`, а не
 * поверхностью: на карточке того же цвета он был бы невидим, а
 * смещение текста относительно карточек ломало бы колонку списка.
 *
 * @param tint цвет иконки: зелёный у «сегодня», терракота у
 *        просроченных — тот же акцент, что и у заголовка раздела.
 */
@Composable
fun SurveyEmptyCard(
    icon: ImageVector,
    text: String,
    tint: Color,
    modifier: Modifier = Modifier
) {

    SurveyCardShell(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {

        Box(
            modifier = Modifier
                .size(IconCircleSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}
