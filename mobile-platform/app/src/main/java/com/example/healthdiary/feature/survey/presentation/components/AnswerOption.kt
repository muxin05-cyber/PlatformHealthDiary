package com.example.healthdiary.feature.survey.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Вариант ответа.
 *
 * Выбор ощущается «живым»: карточка мягко подсвечивается, слегка
 * увеличивается, маркер с буквой заливается цветом, справа
 * появляется галочка, плюс короткая тактильная отдача.
 */
@Composable
fun AnswerOption(
    text: String,
    marker: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {

    val haptic = LocalHapticFeedback.current

    val animation = tween<Color>(durationMillis = 200)
    val floatAnimation = tween<Float>(durationMillis = 200)

    /*
     * Цвета выбора — токены темы. Раньше здесь стояли светлые
     * константы (SageGreenLight / SageGreenDark): в тёмной теме
     * выбранный вариант становился светлым блоком, а галочка в нём
     * была почти невидима. В светлой теме оттенки прежние.
     */
    val backgroundColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = animation,
        label = "answerBackground"
    )

    val borderColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            /*
             * Границы были почти невидимыми (alpha 0.22) — на светлом
             * фоне варианты сливались в один блок. Теперь контур
             * заметный, но всё ещё спокойный.
             */
            MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)
        },
        animationSpec = animation,
        label = "answerBorder"
    )

    val borderWidth by animateFloatAsState(
        targetValue = if (isSelected) 2.5f else 1.5f,
        animationSpec = floatAnimation,
        label = "answerBorderWidth"
    )

    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.015f else 1f,
        animationSpec = floatAnimation,
        label = "answerScale"
    )

    val markerBackground by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = animation,
        label = "markerBackground"
    )

    val markerTint by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = animation,
        label = "markerTint"
    )

    val checkAlpha by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = floatAnimation,
        label = "answerCheck"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(18.dp))
            .background(backgroundColor)
            .border(
                width = borderWidth.dp,
                color = borderColor,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .heightIn(min = 68.dp)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(30.dp)
                .background(
                    color = markerBackground,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = marker,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = markerTint
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.width(8.dp))

        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = "Выбрано",
            /* primary читается и на светлой, и на тёмной карточке выбора. */
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer { alpha = checkAlpha }
        )
    }
}

/**
 * Буквенный маркер варианта: А, Б, В, Г…
 */
fun answerMarker(index: Int): String {

    val alphabet = listOf(
        "А", "Б", "В", "Г", "Д", "Е", "Ж", "З",
        "И", "К", "Л", "М", "Н", "О", "П", "Р"
    )

    return alphabet.getOrElse(index) { "${index + 1}" }
}
