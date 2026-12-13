package com.example.healthdiary.feature.home.presentation.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.data.repository.SurveyRepository
import kotlinx.coroutines.launch

/** Длина кода доступа (см. миграцию 19 и конструктор). */
private const val CODE_LENGTH = 8

/**
 * Ввод кода доступа, который врач передал пациенту.
 *
 * Код работает и для опросов, закрытых для общего каталога.
 * Ошибки сервера показываются его же текстом («Код доступа не
 * найден», «Срок действия кода истёк», …) — так пациент понимает,
 * что именно не так, а не видит «HTTP 404».
 */
@Composable
fun RedeemCodeDialog(
    accountId: String,
    surveyRepository: SurveyRepository,
    onDismiss: () -> Unit,
    onRedeemed: () -> Unit
) {

    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    AppDialog(
        icon = Icons.Outlined.Key,
        title = "Ввести код доступа",
        description = "Восемь символов из письма или от врача. " +
                "Так можно получить опрос, который не открыт всем.",
        error = error,
        confirmText = "Получить опрос",
        confirmEnabled = code.length == CODE_LENGTH,
        isLoading = isLoading,
        onDismissRequest = onDismiss,
        onConfirm = {

            if (isLoading || code.length != CODE_LENGTH) return@AppDialog

            scope.launch {

                isLoading = true
                error = null

                surveyRepository.redeemCode(accountId, code)
                    .onSuccess {
                        isLoading = false
                        onRedeemed()
                    }
                    .onFailure { failure ->
                        isLoading = false
                        error = failure.message
                            ?: "Не удалось получить опрос по коду"
                    }
            }
        }
    ) {

        OutlinedTextField(
            value = code,
            onValueChange = { raw ->
                /*
                 * Код всегда в верхнем регистре и без разделителей:
                 * сервер нормализует так же, поэтому пациент может
                 * ввести «abcd-1234» и получить ABCD1234.
                 */
                code = raw
                    .uppercase()
                    .filter { symbol -> symbol in 'A'..'Z' || symbol in '0'..'9' }
                    .take(CODE_LENGTH)

                error = null
            },
            label = { Text("Код доступа") },
            placeholder = { Text("ABCD1234") },
            singleLine = true,
            enabled = !isLoading,
            isError = error != null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false
            ),
            supportingText = {
                Text("${code.length} из $CODE_LENGTH символов")
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(4.dp))
    }
}
