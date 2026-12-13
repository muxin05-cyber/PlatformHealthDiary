package com.example.healthdiary.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.healthdiary.R

/**
 * Шрифт приложения — текстовый (Body).
 *
 * В конструкторе опросов используется Trebuchet MS (заголовки —
 * Aptos Display), но эти гарнитуры проприетарные и в Android
 * отсутствуют. Fira Sans — открытый гуманистический аналог с
 * полной кириллицей и близким характером (мягкие формы, читаемые
 * цифры), поэтому интерфейс мобильного приложения и веб-конструктора
 * выглядят родственно.
 *
 * Лицензия: SIL Open Font License 1.1, см. licenses/OFL-FiraSans.txt.
 */
val AppFontFamily = FontFamily(
    Font(R.font.fira_sans_regular, FontWeight.Normal),
    Font(R.font.fira_sans_medium, FontWeight.Medium),
    Font(R.font.fira_sans_semibold, FontWeight.SemiBold),
    Font(R.font.fira_sans_bold, FontWeight.Bold)
)

/**
 * Шрифт заголовков — Display.
 *
 * На сайте HealthDiary заголовки и название бренда набраны
 * Georgia (`font-family: Georgia, "Times New Roman", serif`
 * в 02-auth-roles-create-analytics.css и 04-profile-and-global-refinements.css),
 * а весь текст — гуманистическим без засечек. Georgia есть не на
 * каждом телефоне, поэтому засечки набраны Gelasio: это открытая
 * гарнитура, метрически совместимая с Georgia (та же ширина знаков,
 * поэтому строки ломаются так же), с полной кириллицей.
 *
 * Лицензия: SIL Open Font License 1.1, см. licenses/OFL-Gelasio.txt.
 */
val AppSerifFontFamily = FontFamily(
    Font(R.font.gelasio_regular, FontWeight.Normal),
    Font(R.font.gelasio_medium, FontWeight.Medium),
    Font(R.font.gelasio_semibold, FontWeight.SemiBold),
    Font(R.font.gelasio_bold, FontWeight.Bold)
)

val AppTypography = Typography(

    headlineLarge = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.2).sp,
        color = Graphite
    ),

    headlineMedium = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
        color = Graphite
    ),

    titleLarge = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        color = Graphite
    ),

    titleMedium = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        color = Graphite
    ),

    bodyLarge = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = Graphite
    ),

    bodyMedium = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = Charcoal
    ),

    bodySmall = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = MutedText
    ),

    labelLarge = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),

    labelMedium = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),

    labelSmall = TextStyle(
        fontFamily = AppFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)