package com.example.healthdiary.feature.auth.presentation.lock

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.security.AppLockGuard
import com.example.healthdiary.core.security.AppLockPinManager
import com.example.healthdiary.core.security.BiometricUnlock
import com.example.healthdiary.core.session.Session
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.components.AuthBackground
import com.example.healthdiary.core.ui.theme.Dimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PIN_LENGTH = 4

/**
 * Экран блокировки приложения.
 *
 * Модель как в системных приложениях: **код обязателен**, а отпечаток —
 * дополнительный, более быстрый способ входа, который пользователь
 * включает отдельно. Без кода защиты нет вовсе.
 *
 * Если код забыт, есть путь восстановления через пароль аккаунта
 * (он проверяется по PBKDF2-хешу): после него защита сбрасывается,
 * чтобы пользователь не оказался заперт навсегда.
 *
 * Защита от подбора: после серии неверных кодов включается растущая
 * пауза.
 */
@Composable
fun AppLockScreen(
    session: Session,
    pinManager: AppLockPinManager,
    appLockGuard: AppLockGuard,
    /** Разрешён ли вход по отпечатку: датчик есть и пользователь дал согласие. */
    biometricEnabled: Boolean = false,
    /** Проверка пароля аккаунта — восстановление доступа при забытом коде. */
    onVerifyPassword: suspend (String) -> Boolean = { false },
    /** Сброс защиты после успешного восстановления по паролю аккаунта. */
    onResetProtection: () -> Unit = {},
    onUnlocked: () -> Unit,
    onSignOut: () -> Unit
) {

    val context = LocalContext.current
    val activity = context as? Activity

    /** Отпечаток реально доступен и разрешён пользователем. */
    val biometricAllowed = remember {
        biometricEnabled && BiometricUnlock.canUse(context)
    }

    var enteredPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isChecking by remember { mutableStateOf(false) }
    var blockedRemaining by remember {
        mutableLongStateOf(appLockGuard.remainingMillis())
    }

    var showRecoveryDialog by remember { mutableStateOf(false) }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    var isRecovering by remember { mutableStateOf(false) }

    val isBlocked = blockedRemaining > 0L

    val scope = rememberCoroutineScope()

    // Отсчёт паузы после серии неверных попыток.
    LaunchedEffect(isBlocked) {
        while (blockedRemaining > 0L) {
            delay(1_000L)
            blockedRemaining = appLockGuard.remainingMillis()
        }
    }

    // Если отпечаток разрешён — предлагаем его чуть позже первого
    // кадра: системный диалог, открытый одновременно с появлением
    // экрана, добавлял заметную паузу.
    LaunchedEffect(Unit) {

        if (biometricAllowed && !isBlocked) {

            delay(180L)

            activity?.let { host ->
                BiometricUnlock.authenticate(
                    activity = host,
                    onSuccess = {
                        appLockGuard.reset()
                        onUnlocked()
                    }
                )
            }
        }
    }

    fun submit(pin: String) {

        if (isChecking) return

        isChecking = true

        // PBKDF2 на 120 000 итераций — не для главного потока:
        // иначе клавиатура кода подтормаживает на каждом вводе.
        scope.launch {

            val matches = withContext(Dispatchers.Default) {
                pinManager.verify(pin)
            }

            isChecking = false

            if (matches) {

                appLockGuard.reset()
                onUnlocked()

            } else {

                appLockGuard.registerFailure()

                blockedRemaining = appLockGuard.remainingMillis()

                error = if (blockedRemaining > 0L) {
                    "Слишком много попыток. Повторите через " +
                            "${(blockedRemaining + 999) / 1000} с"
                } else {
                    "Неверный код. Попробуйте ещё раз"
                }

                enteredPin = ""
            }
        }
    }

    fun onDigit(digit: Char) {

        if (isBlocked) return

        error = null

        val updated = enteredPin + digit

        if (updated.length < PIN_LENGTH) {
            enteredPin = updated
        } else {
            enteredPin = updated
            submit(updated)
        }
    }

    AuthBackground {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Box(
                modifier = Modifier
                    .size(84.dp)
                    /*
                     * Токены темы: в светлой — прежний светлый кружок
                     * с тёмным замком, в тёмной — приглушённый зелёный
                     * с читаемой иконкой. Светлая константа в тёмной
                     * теме выглядела как прожектор по центру экрана.
                     */
                    .background(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(38.dp)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Введите код приложения",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = session.email,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(26.dp))

            PinDots(
                filled = enteredPin.length,
                hasError = error != null
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = error ?: if (isBlocked) {
                    "Подождите ${(blockedRemaining + 999) / 1000} с"
                } else {
                    " "
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(26.dp))

            PinKeypad(
                enabled = !isBlocked && !isChecking,
                biometricAvailable = biometricAllowed,
                onDigit = ::onDigit,
                onBackspace = {
                    if (enteredPin.isNotEmpty()) {
                        enteredPin = enteredPin.dropLast(1)
                    }
                },
                onBiometric = {
                    activity?.let { host ->
                        BiometricUnlock.authenticate(
                            activity = host,
                            onSuccess = {
                                appLockGuard.reset()
                                onUnlocked()
                            },
                            onFailure = { message ->
                                error = message.takeIf { it.isNotBlank() }
                            }
                        )
                    }
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            TextButton(
                onClick = {
                    recoveryError = null
                    showRecoveryDialog = true
                },
                enabled = !isBlocked
            ) {
                Text(
                    text = "Забыли код?",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            /*
             * Выход из профиля разрешён и во время паузы: это не
             * обход защиты (после повторного входа код потребуется
             * снова), а способ не застрять на экране блокировки.
             */
            TextButton(
                onClick = onSignOut
            ) {
                Text(
                    text = "Выйти из профиля",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (showRecoveryDialog) {

        ForgotCodeDialog(
            error = recoveryError,
            isLoading = isRecovering,
            onDismiss = {
                showRecoveryDialog = false
                recoveryError = null
            },
            onSubmit = { password ->

                isRecovering = true

                scope.launch {

                    val valid = onVerifyPassword(password)

                    isRecovering = false

                    if (valid) {
                        showRecoveryDialog = false
                        appLockGuard.reset()
                        onResetProtection()
                        onUnlocked()
                    } else {

                        /*
                         * Неверный пароль в диалоге восстановления
                         * считается такой же неудачной попыткой, как
                         * и неверный код: иначе через него можно было
                         * бы перебирать пароль аккаунта без пауз.
                         */
                        appLockGuard.registerFailure()

                        blockedRemaining = appLockGuard.remainingMillis()

                        recoveryError = if (blockedRemaining > 0L) {
                            "Слишком много попыток. Повторите через " +
                                    "${(blockedRemaining + 999) / 1000} с"
                        } else {
                            "Неверный пароль аккаунта"
                        }

                        if (blockedRemaining > 0L) {
                            showRecoveryDialog = false
                        }
                    }
                }
            }
        )
    }
}

/**
 * Восстановление доступа по паролю аккаунта.
 *
 * После успешной проверки защита сбрасывается: пользователь задаёт
 * новый код в настройках. Иначе забытый код означал бы потерю доступа
 * к собственным данным.
 */
@Composable
private fun ForgotCodeDialog(
    error: String?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {

    var password by remember { mutableStateOf("") }

    AppDialog(
        icon = Icons.Outlined.Key,
        title = "Забыли код?",
        description = "Введите пароль аккаунта — это подтвердит, что " +
                "устройство ваше. После этого защита сбросится, " +
                "и новый код можно задать в настройках.",
        error = error,
        confirmText = "Сбросить код",
        confirmEnabled = password.isNotEmpty(),
        isLoading = isLoading,
        onConfirm = { onSubmit(password) },
        onDismissRequest = onDismiss
    ) {

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Пароль аккаунта") },
            singleLine = true,
            enabled = !isLoading,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Четыре точки: сколько цифр кода уже введено.
 * При ошибке точки краснеют, а введённый код сбрасывается.
 */
@Composable
private fun PinDots(
    filled: Int,
    hasError: Boolean
) {

    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        repeat(PIN_LENGTH) { index ->

            val isFilled = index < filled

            val color = when {
                hasError -> MaterialTheme.colorScheme.error
                /*
                 * `primary`, а не SageGreenDark: тёмно-зелёные точки
                 * на тёмном фоне были почти не видны, и не понимать,
                 * сколько цифр уже введено, — плохой экран блокировки.
                 */
                isFilled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            }

            Box(
                modifier = Modifier
                    .size(16.dp)
                    .background(color = color, shape = CircleShape)
            )
        }
    }
}

/**
 * Цифровая клавиатура. Слева внизу — отпечаток (если включён),
 * справа — удаление последней цифры.
 */
@Composable
private fun PinKeypad(
    enabled: Boolean,
    biometricAvailable: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onBiometric: () -> Unit
) {

    val rows = listOf(
        listOf('1', '2', '3'),
        listOf('4', '5', '6'),
        listOf('7', '8', '9')
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        rows.forEach { row ->

            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {

                row.forEach { digit ->

                    PinKey(
                        text = digit.toString(),
                        enabled = enabled,
                        onClick = { onDigit(digit) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            if (biometricAvailable) {

                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(
                            color = MaterialTheme.colorScheme
                                .primaryContainer
                                .copy(alpha = 0.7f),
                            shape = CircleShape
                        )
                        .clickable(enabled = enabled) { onBiometric() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Fingerprint,
                        contentDescription = "Войти по отпечатку",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(30.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(64.dp))
            }

            PinKey(
                text = "0",
                enabled = enabled,
                onClick = { onDigit('0') }
            )

            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = CircleShape
                    )
                    .clickable(enabled = enabled) { onBackspace() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = "Удалить цифру",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun PinKey(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit
) {

    Box(
        modifier = Modifier
            .size(64.dp)
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = CircleShape
            )
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 26.sp
            ),
            fontWeight = FontWeight.Medium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
