package com.example.healthdiary.feature.surveys.presentation.components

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
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

/**
 * Предел высоты прокручиваемого содержимого диалога.
 *
 * Диалог не должен вырастать на весь экран: на невысоких телефонах
 * длинная инструкция выталкивала бы кнопки за край. Всё, что не
 * помещается, прокручивается внутри карточки.
 */
private val ContentMaxHeight = 300.dp

/** Скругления: hero крупнее служебных карточек, как на других экранах. */
private val HeroRadius = 20.dp
private val CardRadius = 18.dp

/**
 * Диалог «Вам назначен опрос» — всплывает, когда приложение открыто
 * и обнаружено новое назначение (из фоновой проверки, из тихой проверки
 * в реальном времени или при обновлении списка).
 *
 * v258: заголовок окна и **название опроса** стали мельче — раньше
 * название набиралось `headlineSmall` (21 sp) и спорило с заголовком
 * окна: на 390 px строка занимала три строки и вытесняла факты.
 * Сейчас название — `titleMedium` 18 sp с medium-насыщенностью: оно
 * остаётся главным в hero-плашке, но читается как название карточки, а
 * не как заголовок экрана.
 *
 * Диалог собран из трёх ясных частей, как карточки приложения:
 *  • **hero-плашка** с аватаром врача (инициалы), надписью «Назначил»,
 *    названием опроса и бейджами «Новый» / «N вопросов»;
 *  • строка с иконкой — «Когда назначен»;
 *  • короткое описание, если оно есть (полностью — в «Подробнее»).
 *
 * Кнопки (v258, v259): **«Позже»** — откладывает решение: опрос не
 * появляется ни в «Моих опросах», ни на Главной, назначение остаётся в
 * очереди окон, напоминания о нём идут, а диалог вернётся при следующей
 * проверке; **«Подробнее»** — открывает карточку опроса
 * ([SurveyDetailDialog]) с двумя действиями сверху: «Отклонить» и
 * «Принять опрос». Раньше второй кнопкой было «Пройти»: пациент
 * открывал прохождение, ещё не понимая, что за опрос и от кого.
 *
 * <h2>Кто назначил</h2>
 *
 * Показывается **имя врача** из `assignedBy.displayName` («Петрова А.»),
 * а если имени нет — «Ваш врач». Почта врача не показывается никогда:
 * сервер, когда у врача не заполнен профиль, подставляет в
 * `displayName` адрес почты, и раньше пациент видел в диалоге вместо
 * имени врача его e-mail (см. `SurveyFormatting.doctorName`).
 *
 * Закрыть окно тапом мимо или системной «Назад» нельзя:
 * `dismissible = false` — остаются два осознанных выбора.
 */
@Composable
fun NewAssignmentDialog(
    item: MySurveyItem,
    onLater: () -> Unit,
    onDetails: () -> Unit
) {

    val description = item.description?.trim().orEmpty()

    AppDialog(
        icon = Icons.AutoMirrored.Outlined.Assignment,
        title = "Вам назначен опрос",
        confirmText = "Подробнее",
        dismissText = "Позже",
        dismissible = false,
        onConfirm = onDetails,
        onDismissRequest = onLater
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = ContentMaxHeight)
                .verticalScroll(rememberScrollState())
        ) {

            AssignmentHero(
                title = SurveyFormatting.titleLabel(item.title).ifBlank { "Опрос" },
                meta = assignmentMeta(item),
                doctorLabel = SurveyFormatting.assignedByAssignLabel(item),
                doctorInitials = SurveyFormatting.doctorInitials(
                    SurveyFormatting.doctorName(item)
                ),
                questions = item.questions
            )

            val assignedDate = SurveyFormatting.assignedDateLabel(item)

            if (assignedDate.isNotBlank()) {

                Spacer(modifier = Modifier.height(12.dp))

                AssignmentCard {

                    AssignmentInfoRow(
                        icon = Icons.Outlined.Event,
                        label = "Когда назначен",
                        value = assignedDate
                    )
                }
            }

            /*
             * В сводке — только начало описания: целиком оно в
             * «Подробнее». Две строки дают понять, о чём опрос, и не
             * вытесняют кнопки за край экрана.
             */
            if (description.isNotEmpty()) {

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

/**
 * Подпись под названием: категория и уровень доступа — то же, что на
 * экране информации об опросе. Пустые части не оставляют лишних
 * разделителей.
 */
private fun assignmentMeta(item: MySurveyItem): String = listOf(
    SurveyFormatting.categoryLabel(item.category),
    SurveyFormatting.accessLabel(item.access)
).filter { it.isNotBlank() }.joinToString(" · ")

/** Карточка-плашка со строками фактов: светлый фон и тонкая граница. */
@Composable
private fun AssignmentCard(content: @Composable () -> Unit) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)
        ),
        tonalElevation = 0.dp
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = 4.dp
            )
        ) {
            content()
        }
    }
}

/**
 * Hero-блок диалога: аватар врача, кто назначил, название опроса и
 * бейджи.
 *
 * Композиция повторяет hero экрана информации об опросе, но
 * компактнее: диалог — не полноэкранная страница, и большой отступ
 * здесь съел бы место у фактов.
 */
@Composable
private fun AssignmentHero(
    title: String,
    meta: String,
    doctorLabel: String,
    doctorInitials: String,
    questions: Int
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(HeroRadius),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = 16.dp,
                vertical = 14.dp
            )
        ) {

            if (doctorLabel.isNotBlank()) {

                Row(verticalAlignment = Alignment.CenterVertically) {

                    DoctorAvatar(
                        initials = doctorInitials
                    )

                    Spacer(modifier = Modifier.width(11.dp))

                    Column(modifier = Modifier.weight(1f)) {

                        Text(
                            text = "Назначил",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                .copy(alpha = 0.72f)
                        )

                        Text(
                            text = doctorLabel,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            /*
             * Название — главное в hero-плашке, но кегль — как у карточки
             * списка (v258): 18 sp вместо 21 sp. Длинное название
             * конструктора переносится до трёх строк и не спорит с
             * заголовком окна.
             */
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            if (meta.isNotBlank()) {

                Spacer(modifier = Modifier.height(5.dp))

                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                        .copy(alpha = 0.78f)
                )
            }

            Spacer(modifier = Modifier.height(11.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {

                HeroBadge(
                    text = "Новый",
                    filled = true
                )

                if (questions > 0) {

                    Spacer(modifier = Modifier.width(8.dp))

                    HeroBadge(
                        text = SurveyFormatting.questionsLabel(questions),
                        filled = false
                    )
                }
            }
        }
    }
}

/**
 * Аватар врача: инициалы в кружке на акцентном фоне.
 *
 * Без имени (заглушка «Ваш врач», старый сервер) буквы выдумывать
 * нельзя — рисуется иконка человека.
 */
@Composable
private fun DoctorAvatar(initials: String) {

    Box(
        modifier = Modifier
            .size(42.dp)
            .background(
                color = MaterialTheme.colorScheme.primary,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {

        if (initials.isBlank()) {

            Icon(
                imageVector = Icons.Outlined.PersonOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(21.dp)
            )
        } else {

            Text(
                text = initials,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
}

/**
 * Бейдж hero-плашки: «Новый» — заливкой, «N вопросов» — контуром.
 *
 * Тени не используются: плашка лежит на том же цветовом слое, что и
 * hero, и «тяжёлая» тень здесь читалась бы как отдельное окно.
 */
@Composable
private fun HeroBadge(
    text: String,
    filled: Boolean
) {

    val background = if (filled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }

    val contentColor = if (filled) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(11.dp),
        color = background,
        tonalElevation = 0.dp,
        border = if (filled) {
            null
        } else {
            BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            )
        }
    ) {

        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Medium
            ),
            color = contentColor
        )
    }
}

/**
 * Строка «иконка в кружке — подпись и значение».
 *
 * Раньше здесь была таблица «подпись — значение» в серой плашке:
 * она читалась как выписка из базы, а не как карточка приложения.
 */
@Composable
private fun AssignmentInfoRow(
    icon: ImageVector,
    label: String,
    value: String
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(32.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(1.dp))

            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}