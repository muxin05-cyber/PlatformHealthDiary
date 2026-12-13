package com.example.healthdiary.feature.auth.presentation.login

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.session.SessionManager
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.feature.auth.presentation.components.AuthFormError
import com.example.healthdiary.feature.auth.presentation.components.AuthPrimaryButton
import com.example.healthdiary.feature.auth.presentation.components.AuthScreenContainer
import com.example.healthdiary.feature.auth.presentation.components.AuthTextField

@Composable
fun LoginScreen(
    authRepository: AuthRepository,
    sessionManager: SessionManager,
    onSignedIn: (accountId: String) -> Unit,
    onBack: () -> Unit,
    onCreateAccount: () -> Unit,
    viewModel: LoginViewModel = viewModel(
        factory = viewModelFactory {
            LoginViewModel(authRepository, sessionManager, onSignedIn)
        }
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var showRecoveryDialog by remember { mutableStateOf(false) }

    AuthScreenContainer(
        title = "Вход",
        subtitle = "Введите почту и пароль, указанные при регистрации",
        onBack = onBack
    ) {

        AuthTextField(
            value = uiState.email,
            onValueChange = viewModel::onEmailChanged,
            label = "Электронная почта",
            placeholder = "name@mail.ru",
            leadingIcon = Icons.Outlined.Email,
            error = uiState.emailError,
            keyboardType = KeyboardType.Email,
            imeAction = ImeAction.Next,
            enabled = !uiState.isLoading
        )

        Spacer(modifier = Modifier.height(14.dp))

        AuthTextField(
            value = uiState.password,
            onValueChange = viewModel::onPasswordChanged,
            label = "Пароль",
            leadingIcon = Icons.Outlined.Lock,
            error = uiState.passwordError,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            enabled = !uiState.isLoading,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(
                    onClick = { passwordVisible = !passwordVisible }
                ) {
                    Icon(
                        imageVector = if (passwordVisible) {
                            Icons.Filled.VisibilityOff
                        } else {
                            Icons.Filled.Visibility
                        },
                        contentDescription = if (passwordVisible) {
                            "Скрыть пароль"
                        } else {
                            "Показать пароль"
                        }
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(6.dp))

        TextButton(
            onClick = { showRecoveryDialog = true },
            enabled = !uiState.isLoading
        ) {
            Text(
                text = "Забыли пароль?",
                style = MaterialTheme.typography.bodySmall
            )
        }

        uiState.formError?.let { message ->

            Spacer(modifier = Modifier.height(4.dp))

            AuthFormError(message = message)

            Spacer(modifier = Modifier.height(14.dp))
        }

        Spacer(modifier = Modifier.height(6.dp))

        AuthPrimaryButton(
            text = "Войти",
            onClick = viewModel::onSubmit,
            isLoading = uiState.isLoading
        )

        Spacer(modifier = Modifier.height(18.dp))

        TextButton(
            onClick = onCreateAccount,
            enabled = !uiState.isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Создать новый аккаунт",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    if (showRecoveryDialog) {
        PasswordRecoveryDialog(
            onDismiss = { showRecoveryDialog = false }
        )
    }
}

/**
 * Восстановление пароля пока невозможно: аккаунт локальный,
 * и серверу нечего сверять. Говорим это прямо, вместо
 * неработающей кнопки «отправить письмо».
 */
@Composable
private fun PasswordRecoveryDialog(
    onDismiss: () -> Unit
) {
    AppDialog(
        icon = Icons.Outlined.Lock,
        title = "Восстановление пароля",
        description = "Аккаунт привязан к серверу, но восстановление " +
                "по почте пока не подключено. Если пароль забыт, " +
                "можно создать новый аккаунт — данные предыдущего " +
                "останутся на устройстве.",
        confirmText = "Понятно",
        onConfirm = onDismiss,
        onDismissRequest = onDismiss,
        dismissText = "Закрыть"
    )
}
