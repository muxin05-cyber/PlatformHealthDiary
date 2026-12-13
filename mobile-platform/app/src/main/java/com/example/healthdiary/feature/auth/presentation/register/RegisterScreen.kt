package com.example.healthdiary.feature.auth.presentation.register

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.feature.auth.presentation.components.AuthFormError
import com.example.healthdiary.feature.auth.presentation.components.AuthPrimaryButton
import com.example.healthdiary.feature.auth.presentation.components.AuthScreenContainer
import com.example.healthdiary.feature.auth.presentation.components.AuthTextField
import com.example.healthdiary.feature.auth.presentation.components.PasswordStrengthMeter

@Composable
fun RegisterScreen(
    authRepository: AuthRepository,
    onBack: () -> Unit,
    onSignIn: () -> Unit,
    viewModel: RegisterViewModel = viewModel(
        factory = viewModelFactory {
            RegisterViewModel(authRepository)
        }
    )
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var showConsentDialog by remember { mutableStateOf(false) }
    var showDataDialog by remember { mutableStateOf(false) }

    AuthScreenContainer(
        title = "Создание аккаунта",
        // Регистрация офлайн больше не создаётся: обещание «аккаунт
        // появится позже» было бы неправдой.
        subtitle = "Создание аккаунта требует интернета. Дальше приложение " +
                "работает и без сети, а данные восстанавливаются " +
                "на новом устройстве",
        onBack = onBack
    ) {

        AuthTextField(
            value = uiState.name,
            onValueChange = viewModel::onNameChanged,
            label = "Имя",
            placeholder = "Как вас зовут",
            leadingIcon = Icons.Outlined.Person,
            error = uiState.nameError,
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Next,
            enabled = !uiState.isLoading
        )

        Spacer(modifier = Modifier.height(14.dp))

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
            placeholder = "Не короче 8 символов",
            leadingIcon = Icons.Outlined.Lock,
            error = uiState.passwordError,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Next,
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

        if (uiState.password.isNotEmpty()) {

            Spacer(modifier = Modifier.height(8.dp))

            PasswordStrengthMeter(
                strength = uiState.passwordStrength
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        AuthTextField(
            value = uiState.passwordConfirmation,
            onValueChange = viewModel::onPasswordConfirmationChanged,
            label = "Повторите пароль",
            leadingIcon = Icons.Outlined.Lock,
            error = uiState.passwordConfirmationError,
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
            enabled = !uiState.isLoading,
            visualTransformation = if (passwordVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            }
        )

        Spacer(modifier = Modifier.height(18.dp))

        /*
         * Документы оформлены как прикреплённые файлы: видно, что
         * это два отдельных документа, и понятно, что по нажатию
         * откроется текст. Галочка согласия стоит под ними —
         * сначала читаем, потом соглашаемся.
         */
        DocumentWidget(
            title = "Согласие на обработку персональных данных",
            caption = "Текст согласия · 152-ФЗ",
            onClick = { showConsentDialog = true }
        )

        Spacer(modifier = Modifier.height(8.dp))

        DocumentWidget(
            title = "Какие данные хранятся",
            caption = "Перечень данных и где они хранятся",
            onClick = { showDataDialog = true }
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !uiState.isLoading) {
                    viewModel.onConsentChanged(!uiState.consentAccepted)
                },
            verticalAlignment = Alignment.CenterVertically
        ) {

            Checkbox(
                checked = uiState.consentAccepted,
                onCheckedChange = viewModel::onConsentChanged,
                enabled = !uiState.isLoading
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = "Я даю согласие на обработку персональных данных",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        uiState.consentError?.let { message ->

            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp)
            )
        }

        uiState.formError?.let { message ->

            Spacer(modifier = Modifier.height(12.dp))

            AuthFormError(message = message)
        }

        Spacer(modifier = Modifier.height(20.dp))

        /*
         * При несовпадении паролей кнопка недоступна: под полем
         * «Повторите пароль» в этот момент горит «Пароли не совпадают»,
         * так что причина видна (см. `RegisterUiState.canSubmit`).
         */
        AuthPrimaryButton(
            text = "Зарегистрироваться",
            onClick = viewModel::onSubmit,
            isLoading = uiState.isLoading,
            enabled = uiState.canSubmit
        )

        Spacer(modifier = Modifier.height(14.dp))

        TextButton(
            onClick = onSignIn,
            enabled = !uiState.isLoading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "У меня уже есть аккаунт",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    if (showConsentDialog) {
        ConsentTextDialog(
            onAccept = {
                viewModel.onConsentChanged(true)
                showConsentDialog = false
            },
            onDismiss = { showConsentDialog = false }
        )
    }

    if (showDataDialog) {
        ConsentDetailsDialog(
            onDismiss = { showDataDialog = false }
        )
    }

    /*
     * Сервер принял регистрацию (новый или занятый адрес — не различается)
     * и просит войти. Показываем его сообщение и переводим на вход:
     * сессия откроется только после ввода учётных данных.
     */
    uiState.awaitLoginMessage?.let { message ->

        AppDialog(
            icon = Icons.Outlined.CheckCircle,
            title = "Готово",
            description = message,
            confirmText = "Войти",
            onConfirm = {
                viewModel.onAwaitLoginDismissed()
                onSignIn()
            },
            onDismissRequest = {
                viewModel.onAwaitLoginDismissed()
            },
            dismissText = "Закрыть"
        )
    }
}

/**
 * Документ как прикреплённый файл: иконка, название, пояснение
 * и стрелка. Нажатие в любом месте открывает текст.
 */
@Composable
private fun DocumentWidget(
    title: String,
    caption: String,
    onClick: () -> Unit
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                /*
                 * Токены вместо констант: в светлой теме это прежняя
                 * светлая плашка, в тёмной — приглушённая зелёная.
                 */
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = "Открыть",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Полный текст согласия на обработку персональных данных.
 *
 * На экране регистрации его нет — оно открывается окном и
 * заканчивается кнопкой «Принять», чтобы галочка означала
 * осознанное действие, а не пролистанную простыню.
 */
@Composable
private fun ConsentTextDialog(
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {

    AppDialog(
        icon = Icons.Outlined.PrivacyTip,
        title = "Согласие на обработку данных",
        description = "Федеральный закон от 27.07.2006 № 152-ФЗ " +
                "«О персональных данных».",
        confirmText = "Принять",
        onConfirm = onAccept,
        onDismissRequest = onDismiss,
        dismissText = "Закрыть"
    ) {

        Text(
            text = "Я, субъект персональных данных, свободно, своей волей " +
                    "и в своём интересе даю согласие оператору " +
                    "«Дневник здоровья» на обработку моих персональных " +
                    "данных, включая сведения о состоянии здоровья " +
                    "(данные о заболеваниях, аллергиях, принимаемых " +
                    "препаратах и ответы на медицинские опросы).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Обработка включает сбор, запись, хранение и использование " +
                    "данных исключительно для работы приложения: на устройстве " +
                    "они хранятся в зашифрованном виде, а также передаются в " +
                    "защищённое хранилище оператора, чтобы их можно было " +
                    "восстановить после переустановки или на новом телефоне.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Согласие действует до его отзыва, в том числе путём " +
                    "удаления аккаунта в настройках приложения.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Что именно хранит приложение — короткий и честный разбор
 * вместо формальной галочки. Оформлено тем же диалогом, что
 * и остальные подтверждения в приложении.
 */
@Composable
private fun ConsentDetailsDialog(
    onDismiss: () -> Unit
) {
    AppDialog(
        icon = Icons.Outlined.PrivacyTip,
        title = "Какие данные хранит приложение",
        description = "Коротко о том, что записывается и куда уходит.",
        confirmText = "Понятно",
        onConfirm = onDismiss,
        onDismissRequest = onDismiss,
        dismissText = "Закрыть"
    ) {

        DataRow(
            icon = Icons.Outlined.Person,
            title = "Профиль",
            text = "Имя, возраст, город, хронические заболевания, " +
                    "аллергии, принимаемые препараты, заметки"
        )

        DataRow(
            icon = Icons.Outlined.Lock,
            title = "Аккаунт",
            text = "Почта и пароль: пароль хранится только в виде " +
                    "необратимого хеша"
        )

        DataRow(
            icon = Icons.Outlined.CheckCircle,
            title = "Опросы",
            text = "Ответы на вопросы и черновики незавершённых опросов"
        )

        DataRow(
            icon = Icons.Outlined.Forum,
            title = "Советчик",
            text = "История переписки — её можно удалить в настройках"
        )

        DataRow(
            icon = Icons.Outlined.Image,
            title = "Фото профиля",
            text = "Только если вы его добавили"
        )

        Spacer(modifier = Modifier.height(14.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(modifier = Modifier.padding(14.dp)) {

                Text(
                    text = "Где хранятся данные",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "На телефоне — в зашифрованной базе: ключ " +
                            "находится в защищённом модуле устройства и " +
                            "никуда не передаётся. Чтобы данные можно было " +
                            "восстановить после переустановки или на новом " +
                            "телефоне, они также передаются в защищённое " +
                            "хранилище оператора. Резервная копия Google " +
                            "отключена.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

/** Строка «иконка + что + пояснение» внутри диалога. */
@Composable
private fun DataRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    text: String
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            /* primary: в тёмной теме тёмно-зелёная иконка терялась. */
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column {

            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
