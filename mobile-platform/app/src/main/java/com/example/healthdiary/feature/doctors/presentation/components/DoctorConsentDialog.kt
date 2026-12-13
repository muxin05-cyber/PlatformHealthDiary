package com.example.healthdiary.feature.doctors.presentation.components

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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.feature.doctors.domain.Doctor
import com.example.healthdiary.feature.doctors.domain.DoctorConsentDialogState
import com.example.healthdiary.feature.doctors.domain.DoctorFormatting
import com.example.healthdiary.feature.doctors.domain.DoctorRemoval

/**
 * Окно согласия на добавление врача (v287) — два шага.
 *
 * <h2>Шаг 1 — вопрос</h2>
 *
 * «Врач Иванова Мария хочет добавить вас в пациенты», кто он
 * (специальность и клиника), и **перечень данных**, которые откроются:
 * профиль, опросы, ответы, динамика. Кнопки «Разрешить» и
 * «Не разрешать». Пациент должен понимать, что именно подтверждает: без
 * перечня «хочет добавить вас в пациенты» звучит как добавление в
 * список, а не как доступ к медицинским данным.
 *
 * <h2>Шаг 2 — предупреждение</h2>
 *
 * «Разрешить» не открывает доступ сразу: показывается второе окно с
 * точным текстом «Врач увидит: имя, возраст, город, хронические
 * заболевания, ваши опросы и ответы» и кнопкой **«Подтвердить»**. Один
 * тап в шторке или на карточке не должен молча открывать врачу
 * медицинские данные пациента.
 *
 * Оба шага — [AppDialog]: он же даёт одинаковое с остальным приложением
 * оформление (круглая иконка, крупный заголовок, две равные кнопки) и
 * блокирует кнопки, пока идёт запрос ([isAnswering]).
 *
 * @param state очередь запросов и текущий шаг
 * @param isAnswering идёт ответ серверу: кнопки заблокированы
 * @param error ошибка ответа — показывается в том же окне, чтобы пациент
 *        мог повторить, а не искал, что произошло
 * @param onAllow «Разрешить» — переход к предупреждению
 * @param onConfirm «Подтвердить» — `approve` на сервере
 * @param onDecline «Не разрешать» — `decline` на сервере
 * @param onBackFromWarning возврат из предупреждения к вопросу
 * @param onDismiss окно закрыто без ответа (тап мимо, «Назад»)
 */
@Composable
fun DoctorConsentDialog(
    state: DoctorConsentDialogState,
    isAnswering: Boolean,
    error: String?,
    onAllow: () -> Unit,
    onConfirm: () -> Unit,
    onDecline: () -> Unit,
    onBackFromWarning: () -> Unit,
    onDismiss: () -> Unit
) {

    val request = state.request ?: return

    if (state.showsWarning) {

        /*
         * Второй шаг. Окно нельзя закрыть тапом мимо: это подтверждение
         * доступа к медицинским данным, и «случайно закрылось» здесь
         * означало бы непонятное состояние — доступ открыт или нет.
         * Отказ — кнопка «Назад» (возврат к вопросу) и «Не разрешать»
         * на первом шаге.
         */
        AppDialog(
            icon = Icons.Outlined.HealthAndSafety,
            title = "Подтвердить доступ?",
            description = DoctorFormatting.ACCESS_WARNING,
            error = error,
            confirmText = "Подтвердить",
            dismissText = "Назад",
            isLoading = isAnswering,
            dismissible = !isAnswering,
            onConfirm = onConfirm,
            onDismissRequest = onBackFromWarning
        ) {
            ConsenterBadge(
                name = DoctorFormatting.nameLabel(request.doctorName),
                subtitle = DoctorFormatting.requestSubtitle(request)
            )
        }
    } else {

        AppDialog(
            icon = Icons.Outlined.HealthAndSafety,
            title = DoctorFormatting.requestTitle(request),
            description = DoctorFormatting.REQUEST_INTRO,
            error = error,
            confirmText = "Разрешить",
            dismissText = "Не разрешать",
            buttonsVertical = false,
            isLoading = isAnswering,
            /*
             * Тап мимо и системная «Назад» — отложить вопрос, а не
             * ответить. В этой сессии окно больше не всплывает, при
             * следующем запуске вопрос вернётся.
             */
            dismissible = !isAnswering,
            onConfirm = onAllow,
            onDismissRequest = onDismiss
        ) {

            Column(modifier = Modifier.fillMaxWidth()) {

                ConsenterBadge(
                    name = DoctorFormatting.nameLabel(request.doctorName),
                    subtitle = DoctorFormatting.requestSubtitle(request)
                )

                val requested = DoctorFormatting.requestedLabel(request)

                if (requested.isNotEmpty()) {

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = requested,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Врач увидит:",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(6.dp))

                DoctorFormatting.scopesLines(request).forEach { line ->

                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {

                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(16.dp)
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = DoctorFormatting.DECLINE_HINT,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Плашка с врачом внутри окна согласия: имя крупно, специальность и
 * клиника — мельче. Нужна, чтобы вопрос «хотите?» был про конкретного
 * врача, а не про «какого-то врача»: пациент мог получать запросы от
 * нескольких.
 */
@Composable
private fun ConsenterBadge(name: String, subtitle: String) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.smallCardRadius),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {

        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {

            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (subtitle.isNotEmpty()) {

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Подтверждение «Запретить доступ» (v287; текст переименован в v288).
 *
 * Отдельное окно — и именно с пояснением последствий: запрет доступа не
 * удаляет историю и ответы, он закрывает врачу доступ к данным. Без
 * этого пациент боялся бы нажимать («а если потеряется история?»), а с
 * одним нажатием — запрещал бы доступ случайно.
 *
 * Действие «опасное»: кнопка подтверждения красная ([AppDialog.destructive]).
 *
 * @param doctor врач, которому закрывают доступ
 * @param isRemoving идёт запрос: кнопки заблокированы
 * @param error ошибка запроса — в этом же окне
 */
@Composable
fun DoctorRemoveDialog(
    doctor: Doctor,
    isRemoving: Boolean,
    error: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {

    AppDialog(
        icon = Icons.Outlined.PersonOff,
        title = DoctorRemoval.TITLE,
        description = DoctorRemoval.description(doctor),
        error = error,
        confirmText = DoctorRemoval.CONFIRM,
        dismissText = DoctorRemoval.DISMISS,
        destructive = true,
        isLoading = isRemoving,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss
    )
}
