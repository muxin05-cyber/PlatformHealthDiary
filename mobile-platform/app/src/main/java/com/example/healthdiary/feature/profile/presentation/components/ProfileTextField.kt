package com.example.healthdiary.feature.profile.presentation.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.healthdiary.core.ui.theme.Dimens

/**
 * Поле профиля, которое вне режима редактирования только показывает
 * значение, а в режиме редактирования — меняется.
 *
 * Раньше включённое поле почти не отличалось от выключенного: разница
 * была только в прозрачности рамки (0.45 против 0.35), и по экрану
 * нельзя было понять, что данные уже можно править. Теперь режимы
 * различаются фоном и рамкой:
 *
 * - **просмотр** — нейтральный фон `surface` и едва заметная рамка:
 *   поле читается как текст, а не как поле ввода;
 * - **редактирование** — лёгкий `primaryContainer` и заметная рамка
 *   `primary`: видно, что сюда можно писать.
 *
 * Цвета берутся из схемы темы, поэтому подсветка работает и в тёмной
 * теме: `primaryContainer` там приглушённый зелёный, а текст
 * `onSurface` на нём остаётся контрастным (ориентир WCAG AA).
 */
@Composable
fun ProfileInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    maxLines: Int = 1
) {

    val textColor = MaterialTheme.colorScheme.onSurface
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    /*
     * Фон и рамка зависят от режима. В редактировании фон — мягкая
     * заливка `primaryContainer` (в светлой теме светло-зелёная, в
     * тёмной — приглушённая), чтобы поле не выглядело выключенным.
     */
    val containerColor = if (enabled) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    val borderColor = if (enabled) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }

    val focusedBorderColor = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = {
            Text(
                text = label,
                color = labelColor
            )
        },
        enabled = enabled,
        singleLine = maxLines == 1,
        maxLines = maxLines,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = textColor
        ),
        shape = RoundedCornerShape(Dimens.inputRadius),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = textColor,
            unfocusedTextColor = textColor,
            disabledTextColor = textColor,

            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = labelColor,
            disabledLabelColor = labelColor,

            focusedContainerColor = containerColor,
            unfocusedContainerColor = containerColor,
            disabledContainerColor = containerColor,

            focusedBorderColor = focusedBorderColor,
            unfocusedBorderColor = borderColor,
            disabledBorderColor = borderColor,

            cursorColor = MaterialTheme.colorScheme.primary,

            disabledLeadingIconColor = labelColor,
            disabledTrailingIconColor = labelColor,

            disabledPlaceholderColor =
                labelColor.copy(alpha = 0.8f)
        )
    )
}
