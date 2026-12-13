package com.example.healthdiary.feature.profile.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.components.AppFormDialog
import com.example.healthdiary.core.ui.theme.Dimens

/**
 * «Добавить заболевание» (v192).
 *
 * Раньше — системный `AlertDialog` с кнопками-ссылками: на соседних
 * экранах диалоги выглядят иначе. Теперь [AppFormDialog]: одна карточка,
 * заголовок с иконкой, подпись, поле с нормальными отступами и кнопки
 * «Отмена / Добавить».
 *
 * Ввод: поле получает фокус при открытии; Enter (на клавиатуре) или
 * Ctrl+Enter добавляют запись. Пустое название не сохраняется и
 * объясняется текстом ошибки — раньше кнопка просто не реагировала.
 */
@Composable
fun AddDiseaseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember {
        mutableStateOf("")
    }

    var showError by remember {
        mutableStateOf(false)
    }

    val focusRequester = remember {
        FocusRequester()
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun submit() {

        val value = text.trim()

        if (value.isEmpty()) {
            showError = true
            return
        }

        onConfirm(value)
    }

    AppFormDialog(
        icon = Icons.Default.LocalHospital,
        title = "Добавить заболевание",
        description = "Так врач увидит, что важно учитывать в опросах",
        onDismissRequest = onDismiss,
        confirmText = "Добавить",
        onConfirm = { submit() },
        error = if (showError) {
            "Укажите название заболевания"
        } else {
            null
        },
        confirmEnabled = text.isNotBlank()
    ) {
        Column {

            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    showError = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    /*
                     * Ctrl+Enter подтверждает с любой раскладки и с
                     * внешней клавиатуры; обычный Enter — по кнопке
                     * «Готово» на экранной клавиатуре.
                     */
                    .onPreviewKeyEvent { event ->
                        if (
                            event.type == KeyEventType.KeyDown &&
                            event.key == Key.Enter &&
                            event.isCtrlPressed
                        ) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                label = {
                    Text("Название заболевания")
                },
                placeholder = {
                    Text("Например, мигрень")
                },
                singleLine = true,
                isError = showError,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submit() }
                ),
                shape = RoundedCornerShape(Dimens.inputRadius)
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Название можно изменить позже в профиле",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
