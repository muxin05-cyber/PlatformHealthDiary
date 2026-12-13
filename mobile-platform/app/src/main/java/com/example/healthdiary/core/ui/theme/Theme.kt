package com.example.healthdiary.core.ui.theme

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val LightColorScheme =
    lightColorScheme(

        primary = SageGreen,
        onPrimary = White,

        primaryContainer = SageGreenLight,
        onPrimaryContainer = SageGreenDark,

        secondary = SageGreenDark,
        onSecondary = White,

        secondaryContainer = SageGreenPale,
        onSecondaryContainer = SageGreenDark,

        background = AppBackground,
        onBackground = Graphite,

        surface = AppSurface,
        onSurface = Graphite,

        surfaceVariant = AppSurfaceSoft,
        onSurfaceVariant = Charcoal,

        outline = BorderSoft,
        outlineVariant = BorderSoft,

        error = SoftRed,
        onError = White
    )

private val DarkColorScheme =
    darkColorScheme(

        primary = DarkGreen,
        onPrimary = DarkBackground,

        primaryContainer = DarkGreenLight,
        onPrimaryContainer = DarkText,

        secondary = DarkGreenDark,
        onSecondary = DarkBackground,

        secondaryContainer = DarkSurfaceSoft,
        onSecondaryContainer = DarkText,

        background = DarkBackground,
        onBackground = DarkText,

        surface = DarkSurface,
        onSurface = DarkText,

        surfaceVariant = DarkSurfaceSoft,
        onSurfaceVariant = DarkText,

        outline = DarkBorder,
        outlineVariant = DarkBorder,

        error = SoftRed,
        onError = White
    )

private fun TextStyle.scaled(
    scale: Float
): TextStyle {

    return copy(
        fontSize = fontSize * scale,
        lineHeight =
            if (lineHeight.isSp) {
                lineHeight * scale
            } else {
                lineHeight
            }
    )
}

private fun Typography.scaled(
    scale: Float
): Typography {

    return copy(

        displayLarge =
            displayLarge.scaled(scale),

        displayMedium =
            displayMedium.scaled(scale),

        displaySmall =
            displaySmall.scaled(scale),

        headlineLarge =
            headlineLarge.scaled(scale),

        headlineMedium =
            headlineMedium.scaled(scale),

        headlineSmall =
            headlineSmall.scaled(scale),

        titleLarge =
            titleLarge.scaled(scale),

        titleMedium =
            titleMedium.scaled(scale),

        titleSmall =
            titleSmall.scaled(scale),

        bodyLarge =
            bodyLarge.scaled(scale),

        bodyMedium =
            bodyMedium.scaled(scale),

        bodySmall =
            bodySmall.scaled(scale),

        labelLarge =
            labelLarge.scaled(scale),

        labelMedium =
            labelMedium.scaled(scale),

        labelSmall =
            labelSmall.scaled(scale)
    )
}

private val BaseTypography =
    Typography(

        /*
         * Заголовки — засечки (Gelasio, метрически совместим с Georgia
         * с сайта), текст — Fira Sans. Так же устроен и сайт: Georgia
         * в заголовках, гуманистический гротеск в тексте.
         * `fontFamily = AppSerifFontFamily` стоит только у Display/
         * Headline/TitleLarge: ими набраны названия экранов, разделов,
         * заголовки диалогов и разбор Советчика. Карточки и подписи
         * внутри остаются без засечек, как в макете.
         */
        headlineLarge =
            TextStyle(
                fontFamily =
                    AppSerifFontFamily,
                fontWeight =
                    FontWeight.Medium,
                fontSize = 29.sp,
                lineHeight = 36.sp,
                letterSpacing = (-0.2).sp
            ),

        headlineMedium =
            TextStyle(
                fontFamily =
                    AppSerifFontFamily,
                fontWeight =
                    FontWeight.Medium,
                fontSize = 22.sp,
                lineHeight = 29.sp,
                letterSpacing = (-0.1).sp
            ),

        headlineSmall =
            TextStyle(
                fontFamily =
                    AppSerifFontFamily,
                fontWeight =
                    FontWeight.Medium,
                fontSize = 20.sp,
                lineHeight = 27.sp
            ),

        titleLarge =
            TextStyle(
                fontFamily =
                    AppSerifFontFamily,
                fontWeight =
                    FontWeight.SemiBold,
                fontSize = 19.sp,
                lineHeight = 25.sp
            ),

        titleMedium =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Medium,
                fontSize = 16.sp,
                lineHeight = 22.sp
            ),

        bodyLarge =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Normal,
                fontSize = 15.sp,
                lineHeight = 21.sp
            ),

        bodyMedium =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp
            ),

        bodySmall =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Normal,
                /*
                 * v227: 11 → 13 sp. Самый мелкий текст (подписи под
                 * полями, метаданные карточек, пояснения в диалогах)
                 * на телефоне читался с трудом: 11 sp — это 8–9 px
                 * при системном масштабе шрифта 0,85. Кегль поднят до
                 * `bodyMedium`, иерархия сохранена за счёт цвета
                 * (`MutedText`), а не размера. Межстрочный — 18 sp,
                 * по пропорции 13/18.
                 */
                fontSize = 13.sp,
                lineHeight = 18.sp
            ),

        labelLarge =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 18.sp
            ),

        labelMedium =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Medium,
                /*
                 * v227: 12 → 13 sp (см. [bodySmall]): подписи плиток и
                 * чипов были самыми мелкими после `labelSmall`.
                 */
                fontSize = 13.sp,
                lineHeight = 18.sp
            ),

        labelSmall =
            TextStyle(
                fontFamily =
                    AppFontFamily,
                fontWeight =
                    FontWeight.Medium,
                /*
                 * v227: 10 → 12 sp. Меньше 12 sp не набираем нигде:
                 * 10 sp при системном масштабе 0,85 — это 8,5 sp,
                 * нечитаемо. Единственное исключение — подписи нижней
                 * панели: там шесть вкладок делят ширину экрана,
                 * «Мои опросы» при 12 sp занимают ~69 dp, а пункт на
                 * 360 dp-экране — 60 dp (см. MainActivity,
                 * `navigationLabelStyle`).
                 */
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
    )

@Composable
fun NeuroAppTheme(
    darkTheme: Boolean = false,
    fontScale: Float = 1.0f,
    content: @Composable () -> Unit
) {

    val colorScheme =
        if (darkTheme) {
            DarkColorScheme
        } else {
            LightColorScheme
        }

    /*
     * Отключаем «растягивание» списков за границу (EdgeEffect/stretch
     * на Android 12+): при прокрутке до конца экран делал лишнее
     * движение — пользователю это читалось как рывок «по инерции».
     * Внутри приложения достаточно обычной прокрутки.
     */
    CompositionLocalProvider(
        LocalOverscrollFactory provides null
    ) {

        MaterialTheme(
            colorScheme = colorScheme,
            typography =
                BaseTypography.scaled(
                    fontScale.coerceIn(
                        0.8f,
                        1.5f
                    )
                ),
            content = content
        )
    }
}