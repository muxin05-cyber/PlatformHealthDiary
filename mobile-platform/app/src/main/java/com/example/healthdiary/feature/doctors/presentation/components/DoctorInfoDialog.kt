package com.example.healthdiary.feature.doctors.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.feature.doctors.domain.Doctor
import com.example.healthdiary.feature.doctors.domain.DoctorDataScope
import com.example.healthdiary.feature.doctors.domain.DoctorFormatting
import com.example.healthdiary.feature.doctors.domain.DoctorRemoval
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

/**
 * Окно «О враче» (v289): что известно о враче и что он видит.
 *
 * <h2>Зачем</h2>
 *
 * Карточка в «Моих врачах» — это подпись и кнопка «Запретить доступ».
 * Пациент видел «Кардиолог · Клиника «Здоровье»» и дату, но не мог
 * посмотреть подробности: ни перечня данных, которые врач получает, ни
 * возможности закрыть доступ осознанно, прочитав последствия. Нажатие на
 * карточку ничего не делало.
 *
 * <h2>Что в окне</h2>
 *
 *  • имя и специальность/клиника;
 *  • «Пациент с …» — с какого дня врач наблюдает;
 *  • перечень данных, которые видит врач (коды сервера
 *    [DoctorDataScope], канонический порядок);
 *  • «Запретить доступ» — то же действие и то же подтверждение с
 *    последствиями, что и на карточке ([DoctorRemoval]);
 *  • «Закрыть».
 *
 * <h2>Доступность и тема</h2>
 *
 * Окно — `Dialog` с одной поверхностью темы (в тёмной теме цвета берутся
 * из `colorScheme`, светлых констант нет). Содержимое прокручивается:
 * при крупном системном шрифте (200 %) и на 390 px по ширине перечень
 * данных выше экрана, а кнопки должны оставаться на месте. Кнопки — не
 * ниже 50 dp (больше минимальной области касания 48 dp), крестик — 48 dp.
 * Весь блок перечня помечен `semantics { contentDescription }`: TalkBack
 * читает «Что видит врач» одним смысловым блоком, а не шестью строками
 * без заголовка.
 *
 * @param doctor подтверждённый врач (запрос ждёт ответа — тогда в окне
 *        было бы нечего запрещать: доступа ещё нет)
 * @param onRemove «Запретить доступ»: окно закроется, дальше —
 *        подтверждение с последствиями
 * @param onDismiss закрыть окно
 */
@Composable
fun DoctorInfoDialog(
    doctor: Doctor,
    onRemove: (Doctor) -> Unit,
    onDismiss: () -> Unit
) {

    Dialog(onDismissRequest = onDismiss) {

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {

            Column(modifier = Modifier.fillMaxWidth()) {

                /* Шапка: заголовок и крестик. */
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 10.dp, top = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Text(
                        modifier = Modifier.weight(1f),
                        text = "О враче",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {

                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Закрыть",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        /*
                         * Окно не выше экрана минус отступы: длинный
                         * перечень данных прокручивается, а кнопки внизу
                         * остаются доступными.
                         */
                        .heightIn(max = Dimens.dialogMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp)
                ) {

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {

                        DoctorAvatarLarge(name = doctor.name)

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {

                            Text(
                                text = DoctorFormatting.nameLabel(doctor.name),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )

                            val subtitle = DoctorFormatting.subtitle(doctor)

                            if (subtitle.isNotEmpty()) {

                                Spacer(modifier = Modifier.height(3.dp))

                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    /*
                     * «Пациент с 05.11.2026» — та же подпись, что на
                     * карточке: одна формулировка на весь раздел.
                     */
                    Text(
                        text = DoctorFormatting.sinceLabel(doctor),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    /* ── Что видит врач ───────────────────────────── */

                    Text(
                        text = DoctorFormatting.PROFILE_SCOPES_TITLE,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            /*
                             * Перечень читается одним смысловым блоком:
                             * TalkBack не должен проходить по четырём
                             * строкам без заголовка и повторять
                             * «Что видит врач» у каждой.
                             */
                            .semantics(mergeDescendants = true) {
                                contentDescription =
                                    DoctorFormatting.profileScopesDescription()
                            }
                    ) {

                        DoctorDataScope.entries.forEachIndexed { index, scope ->

                            ScopeRow(scope = scope)

                            if (index != DoctorDataScope.entries.lastIndex) {

                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = DoctorFormatting.PROFILE_SCOPES_NOTE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                /* ── Кнопки ───────────────────────────────────────── */

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)
                ) {

                    OutlinedButton(
                        onClick = { onRemove(doctor) },
                        shape = RoundedCornerShape(15.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {

                        Icon(
                            imageVector = Icons.Outlined.PersonOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        Text(
                            text = DoctorRemoval.ACTION,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(15.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {

                        Text(
                            text = "Закрыть",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Строка перечня: замок и описание данных.
 *
 * Иконка одна для всех строк: перечень читается как список равных
 * пунктов, а разные иконки выглядели бы как разные категории данных.
 */
@Composable
private fun ScopeRow(scope: DoctorDataScope) {

    Row(verticalAlignment = Alignment.Top) {

        Icon(
            imageVector = Icons.Outlined.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = scope.description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Аватар врача в окне: инициалы в круге, без имени — иконка медицины.
 *
 * Крупнее карточки (52 dp вместо 46): в окне нет других элементов, и
 * аватар — главный якорь внимания.
 */
@Composable
private fun DoctorAvatarLarge(name: String) {

    val initials = SurveyFormatting.doctorInitials(name)

    Box(
        modifier = Modifier
            .size(52.dp)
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
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
