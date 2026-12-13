package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/**
 * Диалог в стиле приложения.
 *
 * Вместо системного AlertDialog: круглая иконка в цветном круге,
 * крупный заголовок, объяснение, произвольное содержимое снизу и
 * две равные кнопки. Деструктивные действия (удаление аккаунта)
 * красятся в цвет ошибки.
 *
 * @param destructive включает «опасное» оформление
 * @param isLoading блокирует кнопки и показывает индикатор
 * @param titleStyle кегль заголовка; по умолчанию — как у всех
 *        диалогов ([MaterialTheme.typography.titleLarge]). Детали
 *        опроса просят крупнее: там заголовок — название опроса из
 *        конструктора, а не короткая подпись действия.
 * @param titleMaxLines предел строк заголовка (по умолчанию — без
 *        предела): длинное название обрезается многоточием, а не
 *        вытесняет содержимое диалога за экран
 * @param dismissible можно ли закрыть диалог тапом вне окна или
 *        системной кнопкой «Назад». Для обязательного выбора
 *        (новое назначение) ставится `false`: остаются только кнопки
 * @param buttonsVertical кнопки столбиком на всю ширину вместо двух
 *        в ряд. Нужен, когда подписи длинные: две равные кнопки в
 *        строке оставляют под текст ~110 dp, и «Напоминать в 09:00»
 *        переносится на вторую строку и обрезается по высоте 50 dp.
 *        В столбике подпись читается целиком (диалог напоминания, v251)
 * @param dismissText подпись вторичной кнопки. `null` — у диалога
 *        ровно одна кнопка на всю ширину: так показываются сообщения
 *        без выбора («Опрос остановлен», кнопка «Понятно»). По
 *        умолчанию — «Отмена», как у остальных диалогов
 * @param showButtons рисовать ли нижний ряд кнопок. `false` — кнопки
 *        живут в содержимом (`content`), как в окне «Об опросе»
 *        (v258): два действия стоят сверху, над описанием опроса, и
 *        нижний ряд был бы третьим и четвёртым
 */
@Composable
fun AppDialog(
    icon: ImageVector,
    title: String,
    onDismissRequest: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    description: String? = null,
    error: String? = null,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    isLoading: Boolean = false,
    dismissText: String? = "Отмена",
    titleStyle: TextStyle = MaterialTheme.typography.titleLarge,
    titleMaxLines: Int = Int.MAX_VALUE,
    dismissible: Boolean = true,
    buttonsVertical: Boolean = false,
    showButtons: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {

    Dialog(
        onDismissRequest = {
            if (!isLoading && dismissible) onDismissRequest()
        }
    ) {

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {

            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                val iconBackground = if (destructive) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }

                val iconTint = if (destructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }

                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .background(color = iconBackground, shape = CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = title,
                    style = titleStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )

                if (description != null) {

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                if (content != null) {

                    Spacer(modifier = Modifier.height(18.dp))

                    content()
                }

                if (error != null) {

                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = error,
                            modifier = Modifier.padding(
                                horizontal = 12.dp,
                                vertical = 10.dp
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                if (showButtons) {

                    if (dismissText == null) {

                        /*
                         * Одна кнопка на всю ширину: диалог-сообщение, где
                         * выбора нет, — только «Понятно». Две равные кнопки
                         * с пустой второй смотрелись бы как сбой вёрстки.
                         * Высота 50 dp — та же, что у остальных кнопок
                         * диалогов (и больше 48 dp области касания).
                         */
                        DialogConfirmButton(
                            onConfirm = onConfirm,
                            enabled = confirmEnabled,
                            text = confirmText,
                            isLoading = isLoading,
                            destructive = destructive,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                        )
                    } else if (buttonsVertical) {

                        /*
                         * Столбиком: вторичная кнопка сверху, основная
                         * снизу — палец находит её там же, где в диалогах
                         * с двумя кнопками справа.
                         */
                        Column(modifier = Modifier.fillMaxWidth()) {

                            DialogDismissButton(
                                onDismissRequest = onDismissRequest,
                                enabled = !isLoading,
                                text = dismissText,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            DialogConfirmButton(
                                onConfirm = onConfirm,
                                enabled = confirmEnabled,
                                text = confirmText,
                                isLoading = isLoading,
                                destructive = destructive,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            )
                        }
                    } else {

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            DialogDismissButton(
                                onDismissRequest = onDismissRequest,
                                enabled = !isLoading,
                                text = dismissText,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                            )

                            Spacer(modifier = Modifier.width(10.dp))

                            DialogConfirmButton(
                                onConfirm = onConfirm,
                                enabled = confirmEnabled,
                                text = confirmText,
                                isLoading = isLoading,
                                destructive = destructive,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Вторичная кнопка диалога: контур, отмена или отказ. */
@Composable
private fun DialogDismissButton(
    onDismissRequest: () -> Unit,
    enabled: Boolean,
    text: String,
    modifier: Modifier = Modifier
) {

    OutlinedButton(
        onClick = onDismissRequest,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(15.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

/** Основная кнопка диалога: действие или подтверждение. */
@Composable
private fun DialogConfirmButton(
    onConfirm: () -> Unit,
    enabled: Boolean,
    text: String,
    isLoading: Boolean,
    destructive: Boolean,
    modifier: Modifier = Modifier
) {

    Button(
        onClick = onConfirm,
        enabled = enabled && !isLoading,
        modifier = modifier,
        shape = RoundedCornerShape(15.dp),
        colors = if (destructive) {
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            )
        } else {
            ButtonDefaults.buttonColors()
        }
    ) {

        if (isLoading) {

            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary
            )
        } else {

            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
