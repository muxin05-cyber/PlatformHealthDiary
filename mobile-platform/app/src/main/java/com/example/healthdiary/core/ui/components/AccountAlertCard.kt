package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.theme.softErrorContainer
import com.example.healthdiary.core.ui.theme.softWarningContainer

/** Тон плашки: ошибка (нужно действие) или предупреждение. */
enum class AccountAlertTone { ERROR, WARNING }

/**
 * Плашка о состоянии серверной части аккаунта.
 *
 * Появилась вместе с задачей надёжности: смена пароля и удаление
 * аккаунта теперь гарантированные, а «сессия истекла» больше не
 * стирается молча. Пользователь должен видеть, что именно не
 * подтверждено на сервере, — иначе он считает операцию выполненной.
 *
 * - «Сессия истекла» — кнопка уводит на экран входа;
 * - «Пароль на сервере не изменён», «удаление не подтверждено» —
 *   кнопка просто скрывает прочитанное;
 * - «Профиль изменён на другом устройстве» — кнопка скрывает
 *   прочитанное, а сама плашка снимается и после успешной отправки
 *   профиля на сервер.
 */
@Composable
fun AccountAlertCard(
    title: String,
    text: String,
    actionText: String,
    onAction: () -> Unit,
    tone: AccountAlertTone,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.WarningAmber
) {

    /*
     * Тон плашки — из темы: светлые константы (SoftRedLight,
     * SoftYellowLight) в тёмной теме давали белый текст на почти
     * белом фоне, и «Сессия истекла» на Главной была нечитаемой.
     */
    val background: Color = when (tone) {
        AccountAlertTone.ERROR -> softErrorContainer()
        AccountAlertTone.WARNING -> softWarningContainer()
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = background,
                shape = RoundedCornerShape(Dimens.smallCardRadius)
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        TextButton(onClick = onAction) {
            Text(
                text = actionText,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/**
 * Баннер «сессия истекла».
 *
 * Отдельная обёртка, чтобы экран не собирал тексты вручную и
 * формулировка была одинаковой везде, где показывается состояние.
 */
@Composable
fun SessionExpiredCard(
    onReauthenticate: () -> Unit,
    modifier: Modifier = Modifier
) {
    AccountAlertCard(
        title = "Сессия истекла — войдите заново",
        text = "Ответы сохранены на устройстве и уйдут на сервер " +
                "после входа. Данные не потеряны.",
        actionText = "Войти",
        onAction = onReauthenticate,
        tone = AccountAlertTone.ERROR,
        icon = Icons.Outlined.Lock,
        modifier = modifier
    )
}

/** Баннер «пароль на сервере не изменён». */
@Composable
fun PasswordNotChangedCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AccountAlertCard(
        title = "Пароль на сервере не изменён",
        text = "Сервер не принял прежний пароль. Войдите с тем паролем, " +
                "который действует на сервере, или обратитесь в поддержку.",
        actionText = "Понятно",
        onAction = onDismiss,
        tone = AccountAlertTone.WARNING,
        modifier = modifier
    )
}

/** Баннер «удаление на сервере не подтверждено». */
@Composable
fun DeletionNotConfirmedCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AccountAlertCard(
        title = "Удаление на сервере не подтверждено",
        text = "Срок действия сессии истёк раньше, чем сервер подтвердил " +
                "удаление. Обратитесь в поддержку, чтобы удалить данные " +
                "на сервере.",
        actionText = "Понятно",
        onAction = onDismiss,
        tone = AccountAlertTone.ERROR,
        modifier = modifier
    )
}

/**
 * Баннер «отложенное действие не применилось».
 *
 * Запись очереди (смена пароля или удаление аккаунта) не расшифровалась:
 * ключ Keystore сменился или данные повреждены. Отправить её уже нельзя,
 * поэтому сервер о действии не узнал. Молча стереть такую запись нельзя —
 * пользователь считал бы операцию выполненной, поэтому плашка прямо
 * просит повторить действие.
 */
@Composable
fun PendingActionLostCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AccountAlertCard(
        title = "Отложенное действие не применилось",
        text = "Повторите смену пароля или удаление: запись очереди на " +
                "устройстве не читается, и сервер о ней не узнал.",
        actionText = "Понятно",
        onAction = onDismiss,
        tone = AccountAlertTone.ERROR,
        modifier = modifier
    )
}

/**
 * Баннер «профиль изменён на другом устройстве».
 *
 * При конфликте профиля локальные правки заменяются серверной
 * версией — это нельзя делать молча, иначе пользователь решит,
 * что сохранение сработало. Плашка висит до следующего успешного
 * сохранения профиля или нажатия «Понятно».
 */
@Composable
fun ProfileUpdatedElsewhereCard(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AccountAlertCard(
        title = "Профиль был изменён на другом устройстве",
        text = "Загружена серверная версия — правки, сделанные здесь " +
                "до синхронизации, заменены.",
        actionText = "Понятно",
        onAction = onDismiss,
        tone = AccountAlertTone.WARNING,
        modifier = modifier
    )
}
