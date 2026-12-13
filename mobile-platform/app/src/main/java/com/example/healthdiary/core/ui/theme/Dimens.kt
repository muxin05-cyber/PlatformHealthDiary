package com.example.healthdiary.core.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Dimens {

    val screenPadding = 20.dp
    val screenPaddingSmall = 16.dp
    val screenPaddingLarge = 24.dp

    val sectionSpacing = 24.dp
    val elementSpacing = 14.dp
    val smallSpacing = 8.dp
    val tinySpacing = 4.dp

    val cardRadius = 20.dp
    val smallCardRadius = 16.dp
    val cardPadding = 18.dp
    val cardElevation = 1.dp

    val buttonHeight = 50.dp
    val smallButtonHeight = 44.dp
    val buttonRadius = 25.dp

    val inputRadius = 16.dp
    val inputHeight = 52.dp

    val navigationHeight = 76.dp

    val iconContainerSize = 46.dp
    val avatarSize = 58.dp

    /**
     * Предельная высота прокручиваемого содержимого диалога (v289).
     *
     * 520 dp — «две трети» типичного телефона с учётом системных панелей:
     * при крупном системном шрифте (200 %) длинный перечень данных
     * прокручивается, а кнопки внизу диалога остаются на экране.
     */
    val dialogMaxHeight = 520.dp

    val titleFontSize = 30.sp
    val titleFontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
}