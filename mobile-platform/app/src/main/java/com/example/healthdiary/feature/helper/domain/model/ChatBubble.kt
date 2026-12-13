package com.example.healthdiary.feature.helper.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.theme.AppSerifFontFamily
import com.example.healthdiary.feature.helper.domain.AdviceParser
import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.MessageSender

/**
 * Пузырь чата.
 *
 * v215: форма и типографика — как на макете: скругление 22, «хвост»
 * вниз к своей стороне, подпись «Советчик»/«Вы» набрана засечками
 * (на макете подпись в пузыре — Georgia), текст набран `bodyLarge`,
 * чтобы читать длинный ответ было легко.
 *
 * Ширина: ответ Советчика до 86 % экрана, реплика пользователя —
 * до 78 %: короткая фраза не должна выглядеть так же «весомо»,
 * как разбор.
 *
 * Длинный ответ Советчика свёрнут по высоте: пузырь с восемью
 * пунктами занимал два-три экрана и вытеснял переписку. Свёрнутый
 * текст обрезается мягким градиентом в цвет пузыря, под ним —
 * «Показать полностью», а нажатие открывает полный текст на весь
 * экран. Реплики пользователя не сворачиваются никогда: это его
 * собственный текст, и «показать полностью» на своей же фразе —
 * лишнее действие.
 */
@Composable
fun ChatBubble(
    message: ChatMessage,
    onExpand: () -> Unit = {}
) {
    val isUser =
        message.sender == MessageSender.USER

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),

        horizontalArrangement =
            if (isUser) {
                androidx.compose.foundation.layout
                    .Arrangement.End
            } else {
                androidx.compose.foundation.layout
                    .Arrangement.Start
            }
    ) {

        Column(
            modifier = Modifier
                .widthIn(max = if (isUser) 300.dp else 340.dp)
                .fillMaxWidth(if (isUser) 0.78f else 0.88f)
                .clip(
                    RoundedCornerShape(
                        topStart = 22.dp,
                        topEnd = 22.dp,
                        bottomStart =
                            if (isUser) {
                                22.dp
                            } else {
                                8.dp
                            },
                        bottomEnd =
                            if (isUser) {
                                8.dp
                            } else {
                                22.dp
                            }
                    )
                )
                .background(
                    if (isUser) {
                        MaterialTheme
                            .colorScheme
                            .primary
                    } else {
                        /*
                         * Ответ Советчика — `primaryContainer`:
                         * в светлой теме это прежний светло-зелёный,
                         * в тёмной — приглушённый зелёный. Раньше здесь
                         * стояла светлая константа, и в тёмной теме
                         * пузырь оставался светло-зелёным «фонарём».
                         */
                        MaterialTheme
                            .colorScheme
                            .primaryContainer
                    }
                )
                .padding(
                    horizontal = 18.dp,
                    vertical = 14.dp
                )
        ) {

            Text(
                text =
                    if (isUser) {
                        "Вы"
                    } else {
                        "Советчик"
                    },

                style =
                    MaterialTheme
                        .typography
                        .titleMedium
                        .copy(
                            fontFamily = AppSerifFontFamily,
                            fontSize = 14.sp,
                            lineHeight = 18.sp
                        ),

                color =
                    if (isUser) {
                        MaterialTheme
                            .colorScheme
                            .onPrimary
                            .copy(alpha = 0.82f)
                    } else {
                        MaterialTheme
                            .colorScheme
                            .onPrimaryContainer
                            .copy(alpha = 0.8f)
                    }
            )

            val textStyle =
                MaterialTheme
                    .typography
                    .bodyLarge

            /*
             * Текст на `primaryContainer`: `onPrimaryContainer`
             * корректен в обеих темах — раньше здесь было сравнение
             * `background == DarkBackground` и жёсткий DarkBackground.
             */
            val textColor =
                if (isUser) {
                    MaterialTheme
                        .colorScheme
                        .onPrimary
                } else {
                    MaterialTheme
                        .colorScheme
                        .onPrimaryContainer
                }

            if (isUser) {

                Text(
                    text = message.text,
                    style = textStyle,
                    color = textColor
                )

            } else {

                /*
                 * v262: короткий ответ Советчика рисуется тем же
                 * разбором, что и карточка (`AdviceParser.parseLoose`),
                 * только без шапки. Раньше сюда попадал сырой текст
                 * модели — с `**`, `###` и `>` внутри. Это и были
                 * «звёздочки» в переписке: карточкой становился лишь
                 * длинный структурированный ответ, а короткий —
                 * оставался текстом со всей разметкой.
                 */
                val document = remember(message.text) {
                    AdviceParser.parseLoose(message.text)
                }

                CollapsibleContent(
                    collapsedMaxHeight = CollapsedMessageMaxHeight,
                    fadeColor = MaterialTheme.colorScheme.primaryContainer,
                    onExpand = onExpand
                ) {

                    if (document != null) {

                        AdviceBody(document)

                    } else {

                        Text(
                            text = message.text,
                            style = textStyle,
                            color = textColor
                        )
                    }
                }
            }
        }
    }
}
