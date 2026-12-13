package com.example.healthdiary.feature.helper.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Предел высоты свёрнутого ответа Советчика в пузыре чата.
 *
 * Ответы модели — это 5–8 пунктов подряд, и в чате они занимают
 * два-три экрана. До нажатия «Показать полностью» видно около
 * семи строк основного текста (16 sp / 24 sp в пузыре): достаточно,
 * чтобы понять, о чём ответ, и не так много, чтобы переписка
 * перестала помещаться на экран.
 */
val CollapsedMessageMaxHeight = 200.dp

/** Высота «растворения» последней строки над подсказкой. */
private val FadeHeight = 48.dp

/**
 * Ответ Советчика, свёрнутый по высоте.
 *
 * Компонент не «додумывает» длину по количеству символов: содержимое
 * измеряется без ограничения высоты, и если оно выше
 * [collapsedMaxHeight], видимая часть обрезается по этому пределу,
 * низ прикрывается мягким градиентом в цвет подложки, а ниже —
 * в зарезервированной полосе — появляется «Показать полностью».
 * Короткий ответ, который целиком помещается в предел, остаётся
 * обычным текстом — без градиента, без подсказки и без реакции
 * на нажатие.
 *
 * Подсказка не лежит поверх текста. Раньше подсказка рисовалась
 * прямо на обрезанном тексте (у неё не было фона и отдельного места),
 * поэтому последние строки читались сквозь неё — «Показать
 * полностью» наезжало на ответ. Теперь высота раскладки — это
 * `видимая часть + высота подсказки`: у подсказки своя непрозрачная
 * полоса в цвет подложки, текст обрезается выше неё и не выходит
 * за рамку карточки или пузыря.
 *
 * Нажатие (и на текст, и на подсказку) передаёт [onExpand]: экран сам
 * решает, что показать — полноэкранный просмотр открывается на уровне
 * чата, а не внутри карточки.
 *
 * Содержимое измеряется с неограниченной высотой — это внутренний
 * блок ответа (абзацы, списки, пузырь текста), у которого нет
 * `fillMaxHeight` и ленивых списков.
 */
@Composable
fun CollapsibleContent(
    collapsedMaxHeight: Dp,
    fadeColor: Color,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    expandLabel: String = "Показать полностью",
    content: @Composable () -> Unit
) {

    SubcomposeLayout(modifier = modifier.clipToBounds()) { constraints ->

        val width = constraints.maxWidth

        val contentPlaceables = subcompose(SlotContent, content)
            .map { measurable ->
                measurable.measure(
                    Constraints(
                        minWidth = 0,
                        maxWidth = width,
                        minHeight = 0,
                        maxHeight = Constraints.Infinity
                    )
                )
            }

        val fullHeight = contentPlaceables.maxOfOrNull { it.height } ?: 0

        val limit = collapsedMaxHeight
            .roundToPx()
            .coerceAtMost(constraints.maxHeight)

        val collapsed = fullHeight > limit

        val visibleHeight = if (collapsed) limit else fullHeight

        /*
         * Место под подсказку резервируется заранее: она не должна
         * ни накрывать текст, ни выходить за границы карточки.
         */
        val hintPlaceable = if (collapsed) {
            subcompose(SlotHint) {
                ExpandHintRow(
                    label = expandLabel,
                    backgroundColor = fadeColor,
                    onClick = onExpand
                )
            }.first().measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = width,
                    minHeight = 0,
                    maxHeight = Constraints.Infinity
                )
            )
        } else {
            null
        }

        val hintHeight = hintPlaceable?.height ?: 0

        val fadeHeight = if (collapsed) {
            minOf(FadeHeight.roundToPx(), visibleHeight)
        } else {
            0
        }

        /*
         * Градиент — не украшение: резкий обрез по высоте читался бы
         * как сломанная вёрстка. Он плавно уводит последнюю строку
         * в цвет подложки (пузыря или карточки) и заканчивается
         * ровно там, где начинается полоса подсказки.
         */
        val fadePlaceable = if (collapsed) {
            subcompose(SlotFade) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(FadeHeight)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, fadeColor)
                            )
                        )
                )
            }.first().measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = width,
                    minHeight = 0,
                    maxHeight = fadeHeight
                )
            )
        } else {
            null
        }

        /*
         * Нажатие принимает вся видимая область свёрнутого текста,
         * а не только подсказка: попасть пальцем в строку проще.
         * Когда ответ короткий, этого слоя нет — и нажатия тоже.
         */
        val clickPlaceable = if (collapsed) {
            subcompose(SlotClick) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onExpand)
                )
            }.first().measure(
                Constraints(
                    minWidth = 0,
                    maxWidth = width,
                    minHeight = 0,
                    maxHeight = visibleHeight
                )
            )
        } else {
            null
        }

        layout(
            width = width,
            height = visibleHeight + hintHeight
        ) {
            contentPlaceables.forEach { placeable ->
                placeable.placeRelative(0, 0)
            }

            fadePlaceable?.placeRelative(0, visibleHeight - fadeHeight)

            clickPlaceable?.placeRelative(0, 0)

            hintPlaceable?.placeRelative(0, visibleHeight)
        }
    }
}

/**
 * «Показать полностью» в собственной непрозрачной полосе.
 *
 * Фон обязателен: под полосой лежит обрезанный текст, и без него
 * подсказка читалась бы вместе с ним. Цвет — как у градиента
 * (`fadeColor`), поэтому переход от затухающего текста к подсказке
 * не виден как отдельный блок.
 */
@Composable
private fun ExpandHintRow(
    label: String,
    backgroundColor: Color,
    onClick: () -> Unit
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.width(4.dp))

        Icon(
            imageVector = Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

private const val SlotContent = "collapsible_content"
private const val SlotFade = "collapsible_fade"
private const val SlotClick = "collapsible_click"
private const val SlotHint = "collapsible_hint"
