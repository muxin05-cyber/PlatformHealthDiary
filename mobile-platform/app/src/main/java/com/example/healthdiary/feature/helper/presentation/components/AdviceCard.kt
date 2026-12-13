package com.example.healthdiary.feature.helper.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.components.BrandEmblem
import com.example.healthdiary.core.ui.theme.AppSerifFontFamily
import com.example.healthdiary.core.ui.theme.softSuccessContainer
import com.example.healthdiary.core.ui.theme.successAccent
import com.example.healthdiary.feature.helper.domain.AdviceBlock
import com.example.healthdiary.feature.helper.domain.AdviceDocument
import com.example.healthdiary.feature.helper.domain.AdviceEmphasis
import com.example.healthdiary.feature.helper.domain.AdviceInline

/**
 * Предел высоты свёрнутого разбора в чате.
 *
 * На 20 % ниже [CollapsedMessageMaxHeight] пузыря: карточка разбора
 * и без того выше обычного ответа (у неё подпись, заголовок и
 * плашка рекомендации), и при прежнем пределе в 200 dp она занимала
 * почти весь экран, оставляя от переписки полоску. В свёрнутом виде
 * видно около пяти строк тела — этого достаточно, чтобы понять,
 * о чём разбор.
 */
val CollapsedAdviceMaxHeight = 160.dp

/**
 * Ширина карточки разбора относительно доступной ширины чата.
 *
 * На макете карточка уже пузырей: у экрана поля, а внутри поля
 * у карточки ещё немного воздуха с каждой стороны. Полная ширина
 * (как было) делала её «панелью во весь экран», а разбор — это
 * всё-таки сообщение в переписке, а не отдельный экран.
 */
private const val AdviceCardWidthFraction = 0.92f

/**
 * Карточка разбора Советчика (v215).
 *
 * Раньше ответ на готовый запрос («Оцени моё состояние», «Разбери
 * ответы за неделю») приходил в обычном пузыре: 5–8 пунктов текста
 * подряд, без заголовка и акцентов. В макете «Дизайн мобильного
 * приложения» такой ответ оформлен как карточка: подпись, крупный
 * заголовок, текст и выделенная плашка с рекомендацией. Здесь то же
 * самое, но содержимое — из реального ответа модели
 * (см. `AdviceParser`), а не из макета.
 *
 * Смысловые части:
 *  • [AdviceHeader] — подпись на светлой плашке и заголовок;
 *  • [AdviceBody] — абзацы, подзаголовки, списки и «Рекомендация: …»
 *    в зелёной плашке.
 *
 * Кнопки «Спасибо!» больше нет: она ничего не давала пользователю
 * (отметка жила до перезапуска и никуда не уходила), а занимала
 * полосу высотой с основную кнопку под каждым разбором. Освободившееся
 * место отдано содержимому.
 *
 * Длинный разбор свёрнут по высоте ([CollapsibleContent]): заголовок
 * видно всегда, а тело обрезается мягким градиентом, под которым
 * в отдельной полосе стоит «Показать полностью». Нажатие открывает
 * полный текст на весь экран ([ExpandedMessageDialog]) — туда
 * приходит [onExpand].
 */
@Composable
fun AdviceCard(
    document: AdviceDocument,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {

    val containerColor = MaterialTheme.colorScheme.surface

    AdviceCardFrame(
        modifier = modifier.fillMaxWidth(AdviceCardWidthFraction)
    ) {

        Column(
            /*
             * Внутренние отступы компактнее, чем в пузыре: карточка
             * и так забирает больше места, чем реплика, а воздух
             * по краям съедал строки текста.
             */
            modifier = Modifier.padding(
                horizontal = 16.dp,
                vertical = 14.dp
            )
        ) {

            AdviceHeader(document)

            Spacer(modifier = Modifier.height(10.dp))

            CollapsibleContent(
                collapsedMaxHeight = CollapsedAdviceMaxHeight,
                fadeColor = containerColor,
                onExpand = onExpand
            ) {
                AdviceBody(document)
            }
        }
    }
}

/**
 * Разбор без сворачивания — для полноэкранного просмотра.
 *
 * Та же карточка, что и в чате (фон, рамка, скругление), но текст
 * не обрезается, а между шапкой и телом стоит тонкий разделитель:
 * на весь экран читается как документ, а не как «сырой» текст
 * на фоне приложения.
 *
 * Длина строки (v262). На планшете и в альбомной ориентации карточка
 * растягивалась на всю ширину, и строка получалась в 120–140 символов —
 * глаз теряет начало следующей строки. Карточка ограничена
 * [AdviceReadingMaxWidth] и центрирована; на телефоне 390 px это
 * ограничение не действует.
 */
@Composable
fun AdviceFullCard(
    document: AdviceDocument,
    modifier: Modifier = Modifier
) {

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {

    AdviceCardFrame(
        /*
         * Сначала предел ширины, потом «занять доступное»: в обратном
         * порядке `fillMaxWidth` зафиксировал бы минимальную ширину
         * родителя, и ограничение 620 dp ничего не изменило бы.
         */
        modifier = modifier
            .widthIn(max = AdviceReadingMaxWidth)
            .fillMaxWidth()
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = 18.dp,
                vertical = 16.dp
            )
        ) {

            AdviceHeader(document)

            Spacer(modifier = Modifier.height(14.dp))

            AdviceDivider()

            Spacer(modifier = Modifier.height(14.dp))

            AdviceBody(document)
        }
    }
    }
}

/**
 * Предел ширины карточки разбора при чтении: 620 dp.
 *
 * Это ~80 символов основного текста 15 sp — верхняя граница комфортной
 * строки. На телефоне ограничение не срабатывает, на планшете карточка
 * перестаёт быть «простынёй».
 */
private val AdviceReadingMaxWidth = 620.dp

/**
 * Рамка карточки разбора: фон, тонкая обводка, скругление и тень.
 *
 * Вынесена в одно место, чтобы карточка в чате и полноэкранный
 * просмотр не разъезжались по оформлению. Цвета — токены темы:
 * в тёмной теме фон и обводка берутся из `colorScheme`, а не из
 * светлых констант палитры.
 */
@Composable
private fun AdviceCardFrame(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        content()
    }
}

/** Тонкая линия между шапкой и телом разбора. */
@Composable
private fun AdviceDivider() {

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
            )
    )
}

/**
 * Шапка разбора: тихая подпись на светлой плашке и заголовок.
 *
 * Вынесена отдельно, потому что показывается и в свёрнутой карточке,
 * и в полноэкранном просмотре: заголовок не должен прятаться за
 * «Показать полностью» — по нему решают, читать ли разбор.
 *
 * Подпись — засечками (как подпись в пузыре на макете), но мелко
 * и в цвете `secondary`; заголовок — 20 sp, на шаг меньше
 * `headlineMedium`, иначе на узкой карточке он занимает три строки.
 */
@Composable
fun AdviceHeader(
    document: AdviceDocument,
    modifier: Modifier = Modifier
) {

    Column(modifier = modifier) {

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp)
        ) {

            Text(
                text = document.kicker,
                modifier = Modifier.padding(
                    horizontal = 10.dp,
                    vertical = 5.dp
                ),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = AppSerifFontFamily,
                    /*
                     * v227: 12 sp, хотя минимальный кегль в теме теперь
                     * 12 sp — подпись остаётся исключением. Это чип на
                     * одну строку: «Разбор для вашего здоровья» при
                     * 13 sp занимает ~308 dp, а внутри карточки на
                     * 360–400 dp-экране доступно 262–309 dp, и плашка
                     * ломалась бы на две строки. 12 sp читается, потому
                     * что это тихая подпись, а не основной текст.
                     */
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                ),
                color = MaterialTheme.colorScheme.secondary
            )
        }

        document.title?.let { title ->

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium.copy(
                    /*
                     * v228: 18 sp вместо 20. Название разбора — это
                     * подпись к содержимому, а не заголовок экрана:
                     * на узкой карточке длинное название в 20 sp
                     * занимало три строки и вытесняло сам текст.
                     */
                    fontSize = 18.sp,
                    lineHeight = 23.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Тело разбора: абзацы, подзаголовки, списки и выделенная
 * рекомендация.
 *
 * Используется и свёрнутой карточкой, и полноэкранным просмотром —
 * поэтому это отдельный компонент, а не часть [AdviceCard]: текст
 * в обоих местах должен выглядеть одинаково.
 *
 * Типографика (v228): основной текст — `bodyLarge`, подзаголовки —
 * 15 sp полужирным в цвете темы. Раньше подзаголовок был 18 sp и
 * почти не отличался от заголовка карточки: длинный разбор читался
 * как набор равнозначных лозунгов. Отступы между блоками разные:
 * перед подзаголовком больше, чтобы он начинал новый смысловой
 * раздел, а не приклеивался к предыдущему абзацу.
 *
 * Встроенные выделения модели (`**жирный**`, `__подчёркнутый__`,
 * `*курсив*`) рисуются через [AdviceInlineText] — звёздочки не
 * попадают в текст, но смысловой акцент сохраняется.
 */
@Composable
fun AdviceBody(
    document: AdviceDocument,
    modifier: Modifier = Modifier
) {

    Column(modifier = modifier) {

        document.blocks.forEachIndexed { index, block ->

            val previous = document.blocks.getOrNull(index - 1)

            val gap = when {
                index == 0 -> 0.dp
                block is AdviceBlock.Heading -> 16.dp
                previous is AdviceBlock.Heading -> 7.dp
                block is AdviceBlock.Quote -> 12.dp
                block is AdviceBlock.Code -> 12.dp
                previous is AdviceBlock.Code -> 12.dp
                else -> 10.dp
            }

            if (gap > 0.dp) {
                Spacer(modifier = Modifier.height(gap))
            }

            when (block) {

                is AdviceBlock.Paragraph -> {

                    AdviceInlineText(
                        text = block.text,
                        style = adviceBodyStyle(),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                is AdviceBlock.Heading -> {

                    AdviceSectionHeading(block.text)
                }

                is AdviceBlock.Bullets -> {

                    Column(
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {

                        block.items.forEachIndexed { itemIndex, item ->

                            /*
                             * Нумерованный список сохраняет номера:
                             * «1. Спать 7–8 часов» — это шаги, и
                             * порядок в них смысл, а не оформление.
                             */
                            BulletRow(
                                text = item,
                                number = if (block.numbered) itemIndex + 1 else null
                            )
                        }
                    }
                }

                is AdviceBlock.Quote -> {

                    QuoteBlock(lines = block.lines)
                }

                is AdviceBlock.Code -> {

                    CodeBlock(text = block.text)
                }
            }
        }

        document.callout?.let { callout ->

            if (document.blocks.isNotEmpty()) {

                Spacer(modifier = Modifier.height(16.dp))
            }

            CalloutBox(
                label = callout.label,
                text = callout.text
            )
        }
    }
}

/**
 * Подзаголовок раздела: короткая цветная линия, сам заголовок и
 * увеличенный отступ перед ним.
 *
 * Линия — не украшение: подзаголовков в разборе бывает 3–4 подряд, и
 * без них они читались как «ещё один абзац пожирнее». Цвет и кегль — из
 * темы, поэтому в тёмной теме подзаголовок не сливается с текстом.
 */
@Composable
private fun AdviceSectionHeading(text: String) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .background(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(2.dp)
                )
        )

        Spacer(modifier = Modifier.width(8.dp))

        AdviceInlineText(
            text = text,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/**
 * Цитата: вертикальная линия слева, текст курсивом на мягкой подложке.
 *
 * Модель выделяет `>` предупреждения и чужие рекомендации. Раньше
 * маркер срезался, и цитата становилась обычным абзацем — по тексту
 * нельзя было понять, что это отдельная мысль.
 */
@Composable
private fun QuoteBlock(lines: List<String>) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
    ) {

        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(2.dp)
                )
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {

            lines.forEach { line ->

                AdviceInlineText(
                    text = line,
                    style = adviceBodyStyle().copy(fontStyle = FontStyle.Italic),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Блок кода: моноширинный текст на мягкой подложке, с горизонтальной
 * прокруткой.
 *
 * В ответах Советчика это показатели с единицами и короткие перечни;
 * переносить их как обычный текст нельзя — строки «150/95 мм рт. ст.»
 * ломались на середине, и таблица превращалась в кашу.
 */
@Composable
private fun CodeBlock(text: String) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp)
    ) {

        Box(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {

            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Текст с поддержкой встроенных выделений.
 *
 * Разбор идёт один раз на строку: список сообщений перерисовывается
 * при каждой прокрутке, и регулярка на кадр — лишняя работа.
 *
 * Стили выделений (v262):
 *  • `**жирный**` — полужирный, главный акцент модели;
 *  • `__важное__` — «маркер» на мягкой подложке: именно так модель
 *    помечает то, что нельзя пропустить (приём лекарств, красные
 *    флаги), и подчёркивание об этом говорило хуже, чем подсветка;
 *  • `*курсив*` — курсив;
 *  • `` `код` `` — моноширинный фрагмент на подложке.
 */
@Composable
private fun AdviceInlineText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {

    val highlight = MaterialTheme.colorScheme.secondaryContainer
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant

    val annotated = remember(text, highlight, codeBackground) {
        annotatedAdvice(
            text = text,
            highlight = highlight,
            codeBackground = codeBackground
        )
    }

    Text(
        text = annotated,
        modifier = modifier,
        style = style,
        color = color
    )
}

private fun annotatedAdvice(
    text: String,
    highlight: Color,
    codeBackground: Color
): AnnotatedString =
    buildAnnotatedString {
        AdviceInline.parse(text).forEach { span ->
            when (span.emphasis) {
                AdviceEmphasis.NONE -> append(span.text)

                AdviceEmphasis.BOLD -> withStyle(
                    SpanStyle(fontWeight = FontWeight.SemiBold)
                ) {
                    append(span.text)
                }

                AdviceEmphasis.UNDERLINE -> withStyle(
                    SpanStyle(
                        fontWeight = FontWeight.Medium,
                        background = highlight
                    )
                ) {
                    append(span.text)
                }

                AdviceEmphasis.ITALIC -> withStyle(
                    SpanStyle(fontStyle = FontStyle.Italic)
                ) {
                    append(span.text)
                }

                AdviceEmphasis.CODE -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBackground
                    )
                ) {
                    append(span.text)
                }
            }
        }
    }

/**
 * Пункт списка: маркер слева (точка или номер) и текст.
 *
 * Маркер — круг в цвете темы или номер пункта, а не системный «•»: он не
 * зависит от шрифта и не прыгает по вертикали при больших кеглях.
 * Небольшой отступ слева отделяет пункты от абзаца — список читается
 * как список, а не как продолжение текста.
 *
 * @param number номер пункта у нумерованного списка; `null` — точка
 */
@Composable
private fun BulletRow(
    text: String,
    number: Int? = null
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp),
        verticalAlignment = Alignment.Top
    ) {

        if (number == null) {

            Box(
                modifier = Modifier
                    .padding(top = 10.dp)
                    .size(5.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        shape = CircleShape
                    )
            )

            Spacer(modifier = Modifier.width(10.dp))
        } else {

            /*
             * Номер в собственной колонке фиксированной ширины: у
             * двузначных пунктов текст не «уезжает» вправо.
             */
            Text(
                text = "$number.",
                modifier = Modifier.width(22.dp),
                style = adviceBodyStyle().copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.secondary
            )
        }

        AdviceInlineText(
            text = text,
            style = adviceBodyStyle(),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * Выделенная рекомендация.
 *
 * Фон — мягкий зелёный (`softSuccessContainer`), поэтому плашка
 * читается и в тёмной теме. Иконка — эмблема приложения, а не
 * посторонняя пиктограмма: в макете там капля воды, но совет может
 * быть про сон, стресс или питание, и капля была бы неправдой.
 */
@Composable
private fun CalloutBox(
    label: String,
    text: String
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = softSuccessContainer(),
        shape = RoundedCornerShape(16.dp)
    ) {

        Row(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = 12.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {

            BrandEmblem(
                size = 22.dp,
                tint = successAccent()
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = successAccent()
                )

                Spacer(modifier = Modifier.height(2.dp))

                AdviceInlineText(
                    text = text,
                    style = adviceBodyStyle(),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/*
 * Основной текст разбора — `bodyLarge` темы.
 *
 * Один стиль на абзацы, пункты и плашку рекомендации, чтобы текст
 * не «прыгал» по размеру между смысловыми блоками.
 */
@Composable
private fun adviceBodyStyle() = MaterialTheme.typography.bodyLarge
