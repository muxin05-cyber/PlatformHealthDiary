package com.example.healthdiary.feature.home.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Крупная карточка самочувствия на Главной.
 *
 * Заменяет прежнюю «пилюлю» с аватаром: на макете это главный
 * элемент экрана — заголовок засечками на две строки, под ним
 * метрика и ссылка «Открыть».
 *
 * v235: вместо «Пройдено N из M» карточка показывает **серию
 * ежедневных прохождений** — сколько дней подряд пациент завершал
 * хотя бы один опрос. Прежняя дробь дублировала раздел «Пройденные»
 * и ничего не говорила о регулярности; серия — понятная
 * мотивационная метрика.
 *
 * Число берётся из [com.example.healthdiary.feature.home.domain
 * .CompletionStreak]: считаются даты завершений из локального кэша,
 * сегодняшний день ещё не разрывает серию, если он не закончился.
 * Никаких выдуманных значений: нет завершённых опросов — «Пока без
 * серии» и подсказка, как её начать.
 *
 * @param streakDays сколько дней подряд есть завершённый опрос
 * @param onClick открывает статистику — то же действие, что и у
 *        прежней карточки со стрелкой
 */
@Composable
fun WellnessHeroCard(
    streakDays: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {

    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer

    /*
     * Мягкий переход от тона контейнера к поверхности: карточка
     * читается объёмнее плоской заливки, но остаётся в палитре темы
     * — в тёмной теме градиент уходит в тёмно-зелёный, а не светлеет.
     */
    val brush = Brush.verticalGradient(
        colors = listOf(
            container,
            lerp(
                container,
                MaterialTheme.colorScheme.surface,
                0.35f
            )
        )
    )

    val shape = RoundedCornerShape(22.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(brush)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {

        Text(
            text = "ВАШЕ САМОЧУВСТВИЕ",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                letterSpacing = 1.4.sp
            ),
            color = onContainer.copy(alpha = 0.65f)
        )

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = "Продолжайте заботиться о себе",
            /*
             * Засечки и две строки — как на макете: это заголовок
             * карточки, а не подпись под ним.
             */
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 19.sp,
                lineHeight = 24.sp
            ),
            fontWeight = FontWeight.SemiBold,
            color = onContainer
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            /*
             * Бейдж серии: у активной серии — число дней крупно,
             * у нулевой — огонёк-подсказка. Раньше здесь было кольцо
             * прогресса «сколько пройдено сегодня».
             */
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(
                        color = onContainer.copy(alpha = 0.14f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {

                if (streakDays > 0) {

                    Text(
                        text = streakDays.toString(),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = onContainer
                    )
                } else {

                    Icon(
                        imageVector = Icons.Outlined.LocalFireDepartment,
                        contentDescription = null,
                        tint = onContainer.copy(alpha = 0.7f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = if (streakDays > 0) {
                        "$streakDays ${dayWord(streakDays)} подряд"
                    } else {
                        "Пока без серии"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = onContainer
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = if (streakDays > 0) {
                        "ежедневные прохождения"
                    } else {
                        "пройдите опрос — начните серию"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = onContainer.copy(alpha = 0.65f)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = "Открыть",
                style = MaterialTheme.typography.labelLarge,
                color = onContainer.copy(alpha = 0.85f)
            )

            Spacer(modifier = Modifier.width(4.dp))

            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = onContainer.copy(alpha = 0.85f),
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

/**
 * «1 день», «2 дня», «5 дней» — склонение для подписи серии.
 */
private fun dayWord(count: Int): String = when {
    count % 100 in 11..14 -> "дней"
    count % 10 == 1 -> "день"
    count % 10 in 2..4 -> "дня"
    else -> "дней"
}
