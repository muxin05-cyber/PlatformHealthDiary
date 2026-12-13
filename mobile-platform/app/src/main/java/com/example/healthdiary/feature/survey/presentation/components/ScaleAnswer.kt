package com.example.healthdiary.feature.survey.presentation.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * Размеры шкалы. Высота дорожки — 56 dp: палец должен попадать в
 * точку без прицеливания (материальные 48 dp минимум, здесь с запасом).
 *
 * v262: дорожка толще (8 dp вместо 6) и с мягким градиентом, точки
 * крупнее, у выбранной — кольцо. На 390 px прежняя шкала выглядела как
 * «полоска с точками» из конструктора: деления были тонкими, граница
 * дорожки не читалась, а выбранная точка отличалась только размером.
 */
private val SCALE_TRACK_HEIGHT = 56.dp
private val SCALE_TRACK_THICKNESS = 8.dp
private val SCALE_TICK_HEIGHT = 14.dp
private val SCALE_TICK_WIDTH = 2.dp
private val SCALE_DOT_RADIUS = 5.dp
private val SCALE_SELECTED_RADIUS = 7.dp
private val SCALE_SELECTED_RING_RADIUS = 12.5.dp
private val SCALE_SELECTED_RING_STROKE = 2.5.dp
private val SCALE_SELECTED_HALO = 17.dp

/**
 * Горизонтальная шкала ответа для `likert` и `scale` с вариантами.
 *
 * Так выглядит бумажный опросник: дорожка, точки, числа под ними.
 * Выбор — одна точка: тап по точке или по дорожке (берётся ближайшая),
 * выбранная точка крупнее и подсвечена, выбранное значение повторено
 * над шкалой («4 из 7»). Слова Лайкерта («Совсем нет» … «Совсем да»)
 * показываются под крайними точками и в строке над шкалой — под всеми
 * точками они не помещаются на 390 dp.
 *
 * Ответ уходит строкой — подписью варианта ([AnswerInput.Scale.labels]),
 * поэтому черновик, очередь отправки и подсчёт баллов не меняются.
 *
 * Ширина. До [SCALE_FIT_POINTS] точек шкала раскладывается по ширине
 * карточки (на 390 dp это ~50 dp на точку). Начиная с восьми точек
 * ячейка стала бы уже 40 dp, поэтому шкала прокручивается по
 * горизонтали с шагом [SCALE_SCROLL_STEP_DP] — палец всегда попадает
 * в свою точку, подписи не слипаются.
 *
 * Доступность. Дорожка — один узел-«ползунок»: TalkBack читает
 * «Шкала от 1 до 7, 4 из 7» и меняет значение свайпом вверх/вниз
 * (`progressBarRangeInfo` + `setProgress`). Словесная шкала озвучивает
 * подпись: «Скорее да, 4 из 5».
 *
 * @param selectedAnswer ответ из черновика: подпись варианта. Может
 *        быть числом прежней версии («4.0») — [AnswerInput.Scale.indexOf]
 *        приведёт его к подписи.
 */
@Composable
fun ScaleAnswer(
    scale: AnswerInput.Scale,
    selectedAnswer: String?,
    onSelect: (String) -> Unit
) {

    val count = scale.pointCount()

    /*
     * Шкала без точек не рисуется: у вопроса всегда есть варианты
     * (см. `answerInput`), но композабл не должен делить на ноль,
     * если его вызовут с пустой шкалой напрямую.
     */
    if (count == 0) return

    val selectedIndex = scale.indexOf(selectedAnswer)

    val haptic = LocalHapticFeedback.current

    /*
     * Выбор — и тап, и озвучка TalkBack идут сюда: смена ответа всегда
     * даёт тактильную отдачу и одно и то же строковое значение.
     */
    val selectPoint: (Int) -> Unit = { index ->
        val label = scale.labels.getOrNull(index)

        if (label != null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelect(label)
        }
    }

    Text(
        text = "Выберите значение на шкале",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(8.dp))

    /*
     * Строка выбранного значения над шкалой. Пустое место под неё
     * зарезервировано: иначе при первом тапе карточка «прыгала» бы
     * вниз на высоту строки.
     */
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 26.dp)
    ) {

        if (selectedIndex != null) {

            Text(
                text = scale.selectionText(selectedIndex),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        } else {

            Text(
                text = "Пока не выбрано",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    if (count <= SCALE_FIT_POINTS) {

        ScaleTrack(
            scale = scale,
            selectedIndex = selectedIndex,
            modifier = Modifier.fillMaxWidth(),
            onSelectPoint = selectPoint
        )
    } else {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {

            ScaleTrack(
                scale = scale,
                selectedIndex = selectedIndex,
                // Шаг фиксированный: ячейки не уже 44 dp, подписи читаются.
                modifier = Modifier.width(SCALE_SCROLL_STEP_DP.dp * count),
                onSelectPoint = selectPoint
            )
        }
    }
}

/**
 * Дорожка с точками и подписями.
 *
 * Раскладка: на каждую точку приходится ячейка шириной `ширина / N`,
 * точка — в её центре. Поэтому подписи в строке ниже стоят ровно под
 * точками, а дорожка идёт от центра первой точки до центра последней.
 *
 * v262 — оформление («красивее», но без потери смысла):
 *  • дорожка толще и залита мягким градиентом слева направо, поэтому
 *    видно направление шкалы, а не просто серую полоску;
 *  • у каждой точки — крупное деление (тик), у крайних оно выше:
 *    шкала читается как измерительная, а не как ряд кружков;
 *  • выбранная точка обведена кольцом с мягким ореолом, внутри —
 *    заливка; появление анимировано (кольцо «раскрывается»);
 *  • числа под точками — 13–14 sp вместо 12: на 390 px соседние
 *    подписи не сливаются, но и не приходится щуриться.
 *
 * Темы. Все цвета — из `colorScheme`, поэтому шкала одинаково читается
 * в светлой и тёмной теме: дорожка — `onSurface` с малой
 * прозрачностью (тёмная на светлом, светлая на тёмном), заливка —
 * `primary` → `secondary`, подписи — `secondary` (контраст ≥ 4.5:1 в
 * обеих темах, см. ниже).
 */
@Composable
private fun ScaleTrack(
    scale: AnswerInput.Scale,
    selectedIndex: Int?,
    modifier: Modifier,
    onSelectPoint: (Int) -> Unit
) {

    val count = scale.pointCount()

    val scheme = MaterialTheme.colorScheme

    /*
     * Дорожка — `onSurface` с малой прозрачностью: в светлой теме это
     * тёмно-серый на кремовом, в тёмной — светлый на тёмно-зелёном.
     * Раньше здесь стоял `surfaceVariant`, и в тёмной теме дорожка
     * почти не отличалась от карточки.
     */
    val trackStart = scheme.onSurface.copy(alpha = 0.10f)
    val trackEnd = scheme.onSurface.copy(alpha = 0.16f)
    val tickColor = scheme.onSurface.copy(alpha = 0.38f)
    val dotColor = scheme.onSurface.copy(alpha = 0.42f)

    val activeColor = scheme.primary
    val fillEnd = scheme.secondary

    /*
     * Выбранное число под точкой — `secondary`, а не `primary`: в
     * светлой теме `primary` (#6F947F) на карточке даёт ~3.3:1, для
     * текста 13 sp этого мало (WCAG AA — 4.5:1). `secondary` — тот же
     * зелёный, но тёмный в светлой теме (#466957 → 6:1) и светлый в
     * тёмной (#A8C4B2 → 7:1).
     */
    val selectedTickColor = scheme.secondary

    val numeric = scale.allNumeric

    /*
     * Числа у 5–7 точек — 14 sp (`labelLarge`), у длинной шкалы
     * (0…10) — 13 sp: иначе соседние подписи сливаются. Мельче 13 sp
     * не берём нигде (см. `Theme.kt`).
     */
    val tickStyle = if (count <= 5) {
        MaterialTheme.typography.labelLarge
    } else {
        MaterialTheme.typography.labelMedium
    }

    val fill by animateFloatAsState(
        targetValue = selectedIndex?.let { scale.positionAt(it) } ?: 0f,
        animationSpec = tween(
            durationMillis = 260,
            easing = FastOutSlowInEasing
        ),
        label = "scaleFill"
    )

    /*
     * Появление выбранного: кольцо «раскрывается» вместе с ореолом.
     * Одна анимация на все радиусы — иначе кольцо и заливка
     * расходились бы во времени и точка «дёргалась».
     */
    val selection by animateFloatAsState(
        targetValue = if (selectedIndex == null) 0f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "scaleSelection"
    )

    /*
     * Колбэк мог смениться между рекомпозициями (вопрос переехал на
     * другой экран прохождения): внутри pointerInput держим свежий.
     */
    val currentSelect = rememberUpdatedState(onSelectPoint)

    BoxWithConstraints(modifier = modifier) {

        val cell = maxWidth / count

        Column(modifier = Modifier.fillMaxWidth()) {

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SCALE_TRACK_HEIGHT)
                    .pointerInput(scale) {
                        detectTapGestures { offset ->
                            currentSelect.value(
                                scale.indexAtX(
                                    x = offset.x,
                                    width = size.width.toFloat()
                                )
                            )
                        }
                    }
                    .semantics {

                        contentDescription = scale.accessibilityLabel()

                        stateDescription = selectedIndex
                            ?.let { scale.accessibilityDescription(it) }
                            ?: "Не выбрано"

                        /*
                         * Семантика «шкала»: TalkBack видит ползунок,
                         * озвучивает «4 из 7» и меняет значение
                         * свайпом. Значение зажато в границы, иначе
                         * RangeInfo молча ломает узел.
                         */
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = selectedIndex
                                ?.let { scale.accessibilityValueAt(it) }
                                ?: scale.min.toFloat(),
                            range = scale.min.toFloat()..scale.max.toFloat(),
                            steps = scale.sliderSteps()
                        )

                        setProgress { value ->
                            currentSelect.value(scale.indexAtValue(value))
                            true
                        }
                    }
            ) {

                /*
                 * Дорожка, деления и точки рисуются на одном холсте:
                 * так центры точек геометрически совпадают с ячейками
                 * подписей.
                 */
                Canvas(modifier = Modifier.matchParentSize()) {

                    if (count == 0) return@Canvas

                    val cellWidth = size.width / count
                    val left = cellWidth / 2f
                    val right = size.width - cellWidth / 2f
                    val centerY = size.height / 2f
                    val thickness = SCALE_TRACK_THICKNESS.toPx()
                    val corner = CornerRadius(thickness / 2f)

                    val trackWidth = (right - left).coerceAtLeast(0f)

                    /*
                     * Дорожка — мягкий градиент, а не плоская плашка:
                     * он задаёт направление шкалы (от «совсем нет» к
                     * «совсем да») и в тёмной теме не выглядит
                     * провалом в карточке.
                     */
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(trackStart, trackEnd),
                            startX = left,
                            endX = right
                        ),
                        topLeft = Offset(left, centerY - thickness / 2f),
                        size = Size(trackWidth, thickness),
                        cornerRadius = corner
                    )

                    /*
                     * Заливка выбранного: тот же градиент, но цветной —
                     * от `primary` к `secondary`. Ширина анимируется
                     * (`fill`), так что выбор «доезжает» до точки, а не
                     * щёлкает.
                     */
                    if (selectedIndex != null && trackWidth > 0f) {

                        val filledWidth = (trackWidth * fill)
                            .coerceAtLeast(thickness)

                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(activeColor, fillEnd),
                                startX = left,
                                endX = left + trackWidth
                            ),
                            topLeft = Offset(left, centerY - thickness / 2f),
                            size = Size(filledWidth, thickness),
                            cornerRadius = corner
                        )
                    }

                    val tickHeight = SCALE_TICK_HEIGHT.toPx()
                    val tickWidth = SCALE_TICK_WIDTH.toPx()

                    for (index in 0 until count) {

                        val x = left + (right - left) * scale.positionAt(index)

                        /*
                         * Деление: крупное у крайних точек и заметное у
                         * внутренних. Это «линейка» — по ней видно, что
                         * точек ровно столько, сколько подписано.
                         */
                        val edge = index == 0 || index == count - 1

                        val tickHalf = if (edge) tickHeight / 2f else tickHeight / 3.2f

                        drawRoundRect(
                            color = tickColor,
                            topLeft = Offset(
                                x - tickWidth / 2f,
                                centerY - tickHalf
                            ),
                            size = Size(tickWidth, tickHalf * 2f),
                            cornerRadius = CornerRadius(tickWidth / 2f)
                        )
                    }

                    val dotRadius = SCALE_DOT_RADIUS.toPx()
                    val selectedRadius = SCALE_SELECTED_RADIUS.toPx()
                    val ringRadius = SCALE_SELECTED_RING_RADIUS.toPx()
                    val haloRadius = SCALE_SELECTED_HALO.toPx()

                    for (index in 0 until count) {

                        val x = left + (right - left) * scale.positionAt(index)
                        val center = Offset(x, centerY)

                        if (index == selectedIndex) {

                            /*
                             * Ореол появляется раньше кольца: он «дышит»
                             * от точки наружу, поэтому выбор читается
                             * как нажатие, а не как перерисовка.
                             */
                            drawCircle(
                                color = activeColor.copy(alpha = 0.14f * selection),
                                radius = haloRadius * selection,
                                center = center
                            )

                            /*
                             * Кольцо: обводка вокруг заливки. Именно оно
                             * отличает выбранную точку от остальных на
                             * любом фоне — заливка без кольца сливалась
                             * с толстой дорожкой.
                             */
                            if (selection > 0.01f) {
                                drawCircle(
                                    color = activeColor,
                                    radius = ringRadius * selection,
                                    center = center,
                                    style = Stroke(
                                        width = SCALE_SELECTED_RING_STROKE.toPx()
                                    )
                                )
                            }

                            drawCircle(
                                color = dotColor,
                                radius = dotRadius * (1f - selection) +
                                        selectedRadius * selection,
                                center = center
                            )

                            if (selection > 0.01f) {
                                drawCircle(
                                    color = activeColor,
                                    radius = selectedRadius * selection,
                                    center = center
                                )
                            }
                        } else {

                            drawCircle(
                                color = dotColor,
                                radius = dotRadius,
                                center = center
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (numeric) {

                /*
                 * Числовая шкала: число под каждой точкой. Выбранное
                 * число — в мягкой плашке и цветом акцента: так видно
                 * не только «какая точка больше», но и «что именно
                 * выбрано», когда точки стоят плотно.
                 */
                Row(modifier = Modifier.fillMaxWidth()) {

                    repeat(count) { index ->

                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {

                            val isSelected = index == selectedIndex

                            val labelModifier = if (isSelected) {
                                Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(activeColor.copy(alpha = 0.12f))
                                    .padding(
                                        horizontal = 6.dp,
                                        vertical = 2.dp
                                    )
                            } else {
                                Modifier
                            }

                            Text(
                                text = scale.tickLabel(index).orEmpty(),
                                modifier = labelModifier,
                                style = tickStyle,
                                fontWeight = if (isSelected) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                color = if (isSelected) {
                                    selectedTickColor
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }
            } else {

                /*
                 * Словесная шкала: под точками — только крайние
                 * значения, выровненные по центрам первой и последней
                 * точки. Значение остальных подписей видно в строке
                 * над шкалой, когда выбрано.
                 */
                val (firstLabel, lastLabel) = scale.edgeLabels()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = cell / 2)
                ) {

                    Text(
                        text = firstLabel,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = lastLabel,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End
                    )
                }
            }
        }
    }
}
