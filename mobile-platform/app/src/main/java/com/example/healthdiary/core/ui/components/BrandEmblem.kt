package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.healthdiary.R
import com.example.healthdiary.core.ui.theme.SageGreenDark

/**
 * Эмблема приложения — тот же лист, что и в конструкторе опросов.
 *
 * Один компонент на все экраны: приветствие, шапка входа,
 * главная. Вектор, поэтому одинаково резкая на любой плотности.
 */
@Composable
fun BrandEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    tint: Color = SageGreenDark
) {
    Icon(
        painter = painterResource(R.drawable.ic_brand_emblem),
        contentDescription = "Эмблема «Дневник здоровья»",
        tint = tint,
        modifier = modifier.size(size)
    )
}
