package com.example.healthdiary.feature.doctors.presentation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.components.HealthCard
import com.example.healthdiary.core.ui.components.StatusBadge
import com.example.healthdiary.core.ui.components.StatusBadgeTone
import com.example.healthdiary.core.ui.theme.AppTextStyles
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.feature.doctors.domain.Doctor
import com.example.healthdiary.feature.doctors.domain.DoctorFormatting
import com.example.healthdiary.feature.doctors.domain.DoctorRemoval
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting
import com.example.healthdiary.feature.surveys.presentation.components.NoticeTone
import com.example.healthdiary.feature.surveys.presentation.components.SurveyNoticeCard

/**
 * Раздел «Мои врачи» вкладки «Опросы» (v287).
 *
 * Карточка врача отвечает на два вопроса пациента: **кто** видит его
 * данные (имя, специальность и клиника) и **с какой даты** («Пациент с
 * 05.11.2026»). Внизу — «Запретить доступ» (v288; раньше «Удалить из
 * пациентов»): доступ закрывает сам пациент, без звонка в клинику, и
 * слово «запретить» говорит об этом прямо — история пациента при этом
 * остаётся.
 *
 * Ожидающие ответа запросы показываются отдельными карточками
 * («Ждёт вашего ответа» + кнопка «Ответить»): окно согласия — не
 * единственное место, откуда к запросу можно вернуться, если пациент
 * его закрыл.
 *
 * Пустой раздел говорит прямо: «Вас ещё не добавил ни один врач», и
 * объясняет, что будет, когда врач отправит запрос, — вместо пустого
 * экрана без подсказки.
 *
 * @param state состояние раздела (`DoctorsViewModel`)
 * @param onAnswerRequested «Ответить» на карточке ожидающего врача
 * @param onDoctorSelected нажатие на карточку подтверждённого врача:
 *        открывается окно «О враче» (v289)
 * @param onRemoveRequested «Запретить доступ» — сначала подтверждение
 * @param onRetry повторить загрузку после ошибки
 * @param onDismissMessage закрыть сообщение об успехе
 */
@Composable
fun DoctorsList(
    state: DoctorsUiState,
    onAnswerRequested: (Doctor) -> Unit,
    onDoctorSelected: (Doctor) -> Unit,
    onRemoveRequested: (Doctor) -> Unit,
    onRetry: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Dimens.screenPadding,
            end = Dimens.screenPadding,
            top = 10.dp,
            bottom = Dimens.screenPadding
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {

        if (state.message != null) {

            item {

                SurveyNoticeCard(
                    text = state.message.orEmpty(),
                    tone = NoticeTone.SUCCESS,
                    onDismiss = onDismissMessage
                )
            }
        }

        when {

            state.isLoading && !state.isLoaded -> {

                item {

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {

                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            state.error != null -> {

                item {

                    HealthCard {

                        Text(
                            text = state.error.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedButton(
                            onClick = onRetry,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Повторить")
                        }
                    }
                }
            }

            state.isEmpty -> {

                item { DoctorsEmptyCard() }
            }

            else -> {

                if (state.pendingDoctors.isNotEmpty()) {

                    item { SectionTitle("Ждут вашего ответа") }

                    items(
                        items = state.pendingDoctors,
                        key = { doctor -> "pending_${doctor.accountId}" }
                    ) { doctor ->

                        PendingDoctorCard(
                            doctor = doctor,
                            onAnswer = { onAnswerRequested(doctor) }
                        )
                    }
                }

                if (state.doctors.isNotEmpty()) {

                    /*
                     * Заголовок группы нужен, когда выше уже есть
                     * «Ждут вашего ответа»: без него подтверждённые
                     * врачи читались бы как продолжение запросов.
                     */
                    if (state.pendingDoctors.isNotEmpty()) {
                        item { SectionTitle("Видят ваши данные") }
                    }

                    items(
                        items = state.doctors,
                        key = { doctor -> "doctor_${doctor.accountId}" }
                    ) { doctor ->

                        DoctorCard(
                            doctor = doctor,
                            onClick = { onDoctorSelected(doctor) },
                            onRemove = { onRemoveRequested(doctor) }
                        )
                    }
                }
            }
        }
    }
}

/** Заголовок группы карточек — как в списке опросов. */
@Composable
private fun SectionTitle(text: String) {

    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
    )
}

/**
 * Пустой раздел.
 *
 * Текст сформулирован как ответ на вопрос «почему здесь ничего нет», а
 * не как ошибка: врача ещё не было — это нормальное состояние нового
 * пациента.
 */
@Composable
private fun DoctorsEmptyCard() {

    HealthCard {

        Row(verticalAlignment = Alignment.Top) {

            Icon(
                imageVector = Icons.Outlined.MedicalServices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(22.dp)
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = DoctorFormatting.EMPTY_TITLE,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = DoctorFormatting.EMPTY_HINT,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * Карточка подтверждённого врача: кто видит данные и с какой даты.
 *
 * v289: карточка кликабельна и открывает окно «О враче» — имя,
 * специальность, клиника, «Пациент с …», перечень данных, которые видит
 * врач, и «Запретить доступ». До этого карточка была только подписью:
 * пациент не мог посмотреть подробности, пока не решит закрыть доступ.
 *
 * Доступность: кликабельна **вся** площадь, роль — кнопка, а
 * `onClickLabel` объясняет действие («Открыть информацию о враче»), иначе
 * TalkBack читает карточку как текст с безымянной ссылкой. Кнопка
 * «Запретить доступ» остаётся отдельной целью — у неё своя роль.
 */
@Composable
private fun DoctorCard(
    doctor: Doctor,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {

    HealthCard(
        modifier = Modifier.clickable(
            onClickLabel = "Открыть информацию о враче",
            role = Role.Button,
            onClick = onClick
        )
    ) {

        Row(verticalAlignment = Alignment.Top) {

            DoctorAvatar(name = doctor.name)

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = DoctorFormatting.nameLabel(doctor.name),
                    style = AppTextStyles.cardTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val subtitle = DoctorFormatting.subtitle(doctor)

                if (subtitle.isNotEmpty()) {

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = DoctorFormatting.sinceLabel(doctor),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        /*
         * «Запретить доступ» (v288) — не «опасная кнопка на красном»:
         * доступ закрывают осознанно, но не в панике. Контур в цвете
         * ошибки плюс подтверждение с последствиями ([DoctorRemoval]):
         * история пациента остаётся на месте.
         */
        OutlinedButton(
            onClick = onRemove,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.smallButtonHeight)
        ) {

            Icon(
                imageVector = Icons.Outlined.PersonOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = DoctorRemoval.ACTION,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/**
 * Карточка врача, который прислал запрос: до ответа пациента он данных
 * не видит.
 */
@Composable
private fun PendingDoctorCard(
    doctor: Doctor,
    onAnswer: () -> Unit
) {

    HealthCard {

        Row(verticalAlignment = Alignment.Top) {

            DoctorAvatar(name = doctor.name)

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = DoctorFormatting.nameLabel(doctor.name),
                    style = AppTextStyles.cardTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val subtitle = DoctorFormatting.subtitle(doctor)

                if (subtitle.isNotEmpty()) {

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                StatusBadge(
                    text = DoctorFormatting.PENDING_LABEL,
                    tone = StatusBadgeTone.Pending
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        /*
         * Пока пациент не ответил, врач не видит ничего — это сказано
         * словами: иначе «ждёт вашего ответа» читалось бы как «уже
         * видит».
         */
        Text(
            text = "Пока вы не разрешите, врач не видит ваши данные.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onAnswer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(Dimens.smallButtonHeight)
        ) {

            Text(
                text = "Ответить на запрос",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/**
 * Аватар врача: инициалы в круге, а без имени — иконка медицины.
 *
 * Инициалы берутся тем же правилом, что в карточке опроса
 * ([SurveyFormatting.doctorInitials]): серверная заглушка «Врач» даёт
 * пустую строку, и «В» в аватаре не появляется.
 */
@Composable
private fun DoctorAvatar(name: String) {

    val initials = SurveyFormatting.doctorInitials(name)

    Box(
        modifier = Modifier
            .size(46.dp)
            .background(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {

        if (initials.isNotEmpty()) {

            Text(
                text = initials,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        } else {

            Icon(
                imageVector = Icons.Outlined.MedicalServices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
