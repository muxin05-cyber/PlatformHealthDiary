package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Фон экранов входа и регистрации.
 *
 * Оставлен как отдельное имя: на этих экранах листья чуть заметнее,
 * чем на рабочих (там контент важнее декора). v192: коэффициент 1.15 —
 * зелени больше, но листья всё ещё тени, а не рисунок поверх формы
 * входа. Реализация общая — [AppBackground], чтобы не дублировать
 * отрисовку.
 */
@Composable
fun AuthBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    AppBackground(
        modifier = modifier,
        leafAlpha = 1.15f,
        content = content
    )
}
