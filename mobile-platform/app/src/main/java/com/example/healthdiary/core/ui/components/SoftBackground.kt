package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Спокойный фон рабочих экранов (опрос, завершение, список).
 *
 * Те же листья и световые пятна, что и на экранах входа, но тише:
 * на экранах с контентом декор не должен спорить с текстом.
 */
@Composable
fun SoftBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    AppBackground(
        modifier = modifier,
        leafAlpha = 0.7f,
        content = content
    )
}
