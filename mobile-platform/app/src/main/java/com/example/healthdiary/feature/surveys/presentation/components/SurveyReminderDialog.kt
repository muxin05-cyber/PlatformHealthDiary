package com.example.healthdiary.feature.surveys.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.theme.AppTextStyles
import com.example.healthdiary.feature.surveys.domain.ReminderComparison
import com.example.healthdiary.feature.surveys.domain.SurveyReminderPrompt

/** Скругление карточек времени — как у карточек диалогов. */
private val CardRadius = 18.dp

/** Скругление hero-плашки — крупнее служебных карточек. */
private val HeroRadius = 20.dp

/**
 * Вопрос «присылать напоминание в рекомендованное время?» (v251,
 * переработано в v253).
 *
 * Появляется, когда у активного опроса есть `recommendedTime`, а
 * решения по нему ещё нет: врач назначил опрос с временем прохождения,
 * либо пациент добавил себе опрос, в котором время указано.
 *
 * <h2>Что видит пациент</h2>
 *
 * Hero-плашка будильника с рекомендованным временем крупно и
 * сравнение «рекомендация врача против моих напоминаний»: без второго
 * числа вопрос «включать ли 09:00?» приходилось решать вслепую, не
 * помня, что стоит в настройках.
 *
 * <h2>Кнопки</h2>
 *
 *  • «Напоминать в 09:00» — создаёт ежедневное напоминание по этому
 *    опросу на рекомендованное время;
 *  • «Оставить мои напоминания» — **ничего не создаёт и не меняет**:
 *    расписание из настроек приложения продолжает работать как есть,
 *    отдельного правила по опросу не появляется, а вопрос больше не
 *    задаётся.
 *
 * Раньше второй кнопкой было «Без напоминания», и она читалась как
 * выключатель напоминаний вообще: пациент, желающий сохранить свои
 * 10:00, отключал этим напоминания по опросу навсегда.
 *
 * Решение обязательное: закрыть тапом мимо или «Назад» нельзя
 * (`dismissible = false`), как у диалога нового назначения — иначе
 * непонятно, напоминать или нет.
 *
 * Из данных в диалоге только название опроса (как в списке) и времена:
 * ни категории, ни описания, ни заболевания — диалог не должен
 * превращаться в карточку с медицинскими подробностями, его читают
 * на бегу.
 *
 * @param surveyTitle название опроса, уже подготовленное к показу
 * @param time рекомендованное время `"HH:mm"`
 * @param currentTimes времена напоминаний из настроек приложения
 *        (пустой список — своих напоминаний нет)
 * @param fromClinician опрос назначил врач (текст вопроса другой)
 * @param onAgree «Напоминать в это время»
 * @param onKeepSettings «Оставить мои напоминания»
 */
@Composable
fun SurveyReminderDialog(
    surveyTitle: String,
    time: String,
    currentTimes: List<String>,
    fromClinician: Boolean,
    onAgree: () -> Unit,
    onKeepSettings: () -> Unit
) {

    val comparison = SurveyReminderPrompt.comparison(
        recommendedTime = time,
        currentTimes = currentTimes
    )

    val question = if (fromClinician) {
        "Врач рекомендует проходить этот опрос в $time. " +
                "Присылать уведомление в это время?"
    } else {
        "В опросе указано время $time. " +
                "Присылать уведомление в это время?"
    }

    AppDialog(
        icon = Icons.Outlined.NotificationsActive,
        title = "Напоминание",
        description = question,
        confirmText = "Напоминать в $time",
        dismissText = "Оставить мои напоминания",
        /*
         * Подписи длинные: в двух равных кнопках в строке текст
         * переносится и обрезается по высоте, поэтому здесь кнопки
         * столбиком на всю ширину.
         */
        buttonsVertical = true,
        dismissible = false,
        onConfirm = onAgree,
        onDismissRequest = onKeepSettings
    ) {

        Column(modifier = Modifier.fillMaxWidth()) {

            ReminderHero(
                surveyTitle = surveyTitle,
                comparison = comparison,
                fromClinician = fromClinician
            )

            Spacer(modifier = Modifier.height(12.dp))

            TimeComparisonCard(comparison)

            Spacer(modifier = Modifier.height(12.dp))

            /*
             * Пояснение к вторичной кнопке. Без него «Оставить мои
             * напоминания» снова читалось бы неоднозначно: оставить
             * что именно и что будет с этим опросом.
             */
            Text(
                text = keepSettingsExplanation(comparison),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Hero-плашка: иконка будильника, надпись источника и рекомендованное
 * время крупно.
 *
 * Время — самое важное в диалоге: его видно, не читая пояснение.
 */
@Composable
private fun ReminderHero(
    surveyTitle: String,
    comparison: ReminderComparison,
    fromClinician: Boolean
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(HeroRadius),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {

        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(14.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {

                    Icon(
                        imageVector = Icons.Outlined.Alarm,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {

                    Text(
                        text = if (fromClinician) {
                            "Врач рекомендует"
                        } else {
                            "В опросе указано время"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                            .copy(alpha = 0.75f)
                    )

                    Text(
                        text = comparison.recommendedTime.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 30.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            /*
             * Название опроса — в hero, как в диалоге нового
             * назначения: пациент сразу видит, о каком опросе речь.
             */
            Text(
                text = surveyTitle,
                style = AppTextStyles.cardTitle.copy(
                    fontSize = 16.sp,
                    lineHeight = 21.sp
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Сравнение «рекомендация врача» и «мои напоминания».
 *
 * Две строки с иконками: рекомендация подкрашена акцентом, свои
 * времена — нейтрально. Так видно, что именно изменится, если нажать
 * основную кнопку.
 */
@Composable
private fun TimeComparisonCard(comparison: ReminderComparison) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {

        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {

            ComparisonRow(
                icon = Icons.Outlined.Schedule,
                label = "Рекомендация",
                value = comparison.recommendedTime.ifBlank { "—" },
                highlighted = true
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                    )
            )

            ComparisonRow(
                icon = Icons.Outlined.NotificationsActive,
                label = "Ваши напоминания",
                value = comparison.currentTime ?: "не настроены",
                highlighted = false
            )
        }
    }
}

/** Строка сравнения: иконка в кружке, подпись и время. */
@Composable
private fun ComparisonRow(
    icon: ImageVector,
    label: String,
    value: String,
    highlighted: Boolean
) {

    val valueColor: Color = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(32.dp)
                .background(
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    shape = RoundedCornerShape(11.dp)
                ),
            contentAlignment = Alignment.Center
        ) {

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(17.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )

        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor
        )
    }
}

/**
 * Пояснение к кнопке «Оставить мои напоминания».
 *
 * Текст зависит от ситуации: если своих напоминаний нет — говорим, что
 * отдельного напоминания по этому опросу просто не будет; если время
 * уже совпадает — что менять нечего.
 */
private fun keepSettingsExplanation(comparison: ReminderComparison): String = when {

    comparison.same ->
        "Время уже совпадает с рекомендованным: «Оставить мои " +
                "напоминания» ничего не меняет."

    comparison.currentTime == null ->
        "«Оставить мои напоминания» сохранит текущие настройки: " +
                "отдельного напоминания по этому опросу не появится."

    else ->
        "«Оставить мои напоминания» сохранит ваши " +
                "${comparison.currentTime}: новое правило и будильник " +
                "на ${comparison.recommendedTime} не создаются."
}
