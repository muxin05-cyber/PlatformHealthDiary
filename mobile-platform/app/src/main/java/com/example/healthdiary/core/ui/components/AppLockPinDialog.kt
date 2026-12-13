package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Установка четырёхзначного кода-пароля.
 *
 * Один диалог на два места: настройки и предложение защиты
 * после первого входа. Код вводится дважды — опечатка в четыре
 * цифры иначе означает потерянный доступ к приложению.
 */
@Composable
fun AppLockPinDialog(
    error: String?,
    isLoading: Boolean,
    biometricAvailable: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {

    var pin by remember { mutableStateOf("") }
    var repeatedPin by remember { mutableStateOf("") }

    val pinsMatch = pin.length == 4 && pin == repeatedPin

    AppDialog(
        icon = Icons.Outlined.Lock,
        title = "Код для входа в приложение",
        description = if (biometricAvailable) {
            "Придумайте четыре цифры. Это код приложения, а не пароль " +
                    "аккаунта. Позже можно будет входить и по отпечатку."
        } else {
            "Придумайте четыре цифры. Это код приложения, " +
                    "а не пароль аккаунта."
        },
        error = error,
        confirmText = "Сохранить",
        confirmEnabled = pinsMatch,
        isLoading = isLoading,
        onConfirm = { onConfirm(pin) },
        onDismissRequest = onDismiss
    ) {

        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter(Char::isDigit).take(4) },
            label = { Text("Код приложения") },
            placeholder = { Text("0000") },
            singleLine = true,
            enabled = !isLoading,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = repeatedPin,
            onValueChange = { repeatedPin = it.filter(Char::isDigit).take(4) },
            label = { Text("Повторите код приложения") },
            placeholder = { Text("0000") },
            singleLine = true,
            enabled = !isLoading,
            isError = repeatedPin.isNotEmpty() && repeatedPin != pin,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
