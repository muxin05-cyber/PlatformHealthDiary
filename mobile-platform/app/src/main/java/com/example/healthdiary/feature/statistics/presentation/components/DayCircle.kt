package com.example.healthdiary.feature.statistics.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.example.healthdiary.core.ui.theme.DarkMissed
import com.example.healthdiary.core.ui.theme.DarkPartial
import com.example.healthdiary.core.ui.theme.Graphite
import com.example.healthdiary.core.ui.theme.White
import com.example.healthdiary.core.ui.theme.isAppInDarkTheme
import com.example.healthdiary.feature.statistics.domain.model.DayStatus

/**
 * Цвет «частично пройденного» дня. Тот же тёплый оттенок, что и в
 * полосе прогресса карточки категории, — легенда и календарь не
 * должны объяснять один цвет двумя разными красками.
 *
 * В тёмной теме берётся светлее (см. [dayStatusColor]): песочный
 * #D9B76C на фоне #203028 читается, а терракота #9C5D4E — почти нет.
 */
private val PartialColor = Color(0xFFD9B76C)

/**
 * Терракота для пропущенного дня: заметно, но не тревожно —
 * как «просроченные» опросы на Главной.
 */
private val MissedColor = Color(0xFF9C5D4E)

/**
 * Кружок одного дня в календаре статистики.
 *
 * Цвет состояния, а не только заливка «пройдено/нет»: пациенту важно
 * различать «не начинал» и «начал, но бросил» — это разные поводы
 * вернуться к опросу.
 *
 * Текст внутри кружка берётся из темы, поэтому день читается и в
 * тёмной теме, и при увеличенном системном шрифте (размер задаётся
 * `labelLarge` темы, а не фиксированным sp).
 */
@Composable
fun DayCircle(
    day: String,
    status: DayStatus,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(dayStatusColor(status)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = day,
            color = dayStatusTextColor(status),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

/** Заливка дня по его состоянию. */
@Composable
fun dayStatusColor(status: DayStatus): Color = when (status) {
    DayStatus.COMPLETED -> MaterialTheme.colorScheme.primary
    DayStatus.PARTIAL -> if (isAppInDarkTheme()) DarkPartial else PartialColor
    DayStatus.MISSED -> if (isAppInDarkTheme()) DarkMissed else MissedColor
    DayStatus.NONE -> MaterialTheme.colorScheme.surfaceVariant
}

/**
 * Цвет числа внутри кружка: контраст к заливке.
 *
 * «Частично» и «пропущено» красятся фиксированными оттенками, поэтому
 * текст тоже фиксированный: в тёмной теме `onSurface` белый, а на
 * светлой терракоте он не читается.
 */
@Composable
fun dayStatusTextColor(status: DayStatus): Color = when (status) {
    DayStatus.COMPLETED -> MaterialTheme.colorScheme.onPrimary
    DayStatus.PARTIAL -> Graphite
    DayStatus.MISSED -> if (isAppInDarkTheme()) Graphite else White
    DayStatus.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
}
