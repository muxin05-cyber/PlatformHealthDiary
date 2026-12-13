package com.example.healthdiary.feature.helper.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.healthdiary.core.ui.theme.AppSerifFontFamily
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.feature.helper.domain.AdviceDocument

/**
 * Полный текст ответа Советчика на весь экран.
 *
 * В чате длинный ответ показывается свёрнутым по высоте (см.
 * [CollapsibleContent]): иначе переписка превращается в ленту на
 * несколько экранов. Сюда попадает либо свёрнутый разбор, либо
 * свёрнутый текстовый пузырь — по нажатию «Показать полностью».
 *
 * Почему отдельный экран, а не раскрытие на месте: развёрнутый на
 * месте ответ уводил бы ленту вниз и терял точку, на которой
 * пользователь читал; полноэкранный просмотр сохраняет место
 * в переписке.
 *
 * Оформление: разбор показывается той же карточкой, что и в чате
 * ([AdviceFullCard]) — фон `surface`, тонкая обводка, скругление,
 * разделитель между шапкой и телом. Раньше здесь был «голый» текст
 * на фоне приложения: заголовок, подзаголовки и плашка совета
 * выглядели как отдельные налепленные блоки без общей рамки.
 *
 * Закрыть можно крестиком в шапке или системной кнопкой «Назад»:
 * диалог системный, поэтому «Назад» обрабатывается сам и вызывает
 * [onDismiss].
 *
 * @param title подпись шапки: от чьего лица ответ
 * @param text исходный текст сообщения (для обычного пузыря)
 * @param document разбор, если текст удалось разложить по смыслу;
 *        тогда показывается та же вёрстка карточки, но целиком
 */
@Composable
fun ExpandedMessageDialog(
    title: String,
    text: String,
    document: AdviceDocument?,
    onDismiss: () -> Unit
) {

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false
        )
    ) {

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = Dimens.screenPadding,
                        vertical = Dimens.screenPaddingSmall
                    )
            ) {

                DialogHeader(
                    title = title,
                    subtitle = if (document != null) {
                        "Полный разбор"
                    } else {
                        "Ваше сообщение"
                    },
                    onDismiss = onDismiss
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {

                    if (document != null) {

                        AdviceFullCard(document)

                    } else {

                        /*
                         * Своё сообщение тоже в карточке: «голый» текст
                         * на фоне экрана читался как обрывок интерфейса,
                         * а не как сообщение диалога.
                         */
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(22.dp)
                        ) {

                            Text(
                                text = text,
                                modifier = Modifier.padding(16.dp),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

/**
 * Шапка полноэкранного просмотра: кто отвечает, короткая подпись
 * и крестик.
 *
 * Подпись отделяет «чей это экран» от «что именно показано»:
 * название экрана набрано засечками (как в шапке Советчика),
 * вид содержимого — мелким обычным текстом.
 */
@Composable
private fun DialogHeader(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFamily = AppSerifFontFamily,
                    fontSize = 21.sp,
                    lineHeight = 27.sp
                ),
                color = MaterialTheme.colorScheme.secondary
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = subtitle,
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
}
