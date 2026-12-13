package com.example.healthdiary.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Стили текста, общие для нескольких экранов.
 *
 * Здесь лежит только то, что должно совпадать на разных экранах: если
 * стиль нужен в одном месте, он остаётся рядом с этим местом.
 */
object AppTextStyles {

    /**
     * Название опроса в карточке списка.
     *
     * v238: 18 sp вместо 16 sp на Главной. Раньше название на карточке
     * Главной набиралось `titleMedium` (16 sp), а под ним шла строка
     * категории и даты (13 sp): разница в три пункта на телефоне
     * почти не читалась, и название не выглядело заголовком карточки.
     * На «Моих опросах» то же название уже было 18 sp (`titleLarge`),
     * поэтому один экран выглядел крупнее другого.
     *
     * Теперь размер один на всех списках: Главная, «Мои опросы»,
     * история Статистики (удалённые и просроченные опросы). Medium
     * вместо Normal держит контраст с подписями 12–13 sp, но не
     * спорит с заголовками разделов (`titleLarge`, SemiBold).
     *
     * Начертание семейства берётся из `titleMedium` (`AppTypography`),
     * поэтому смена шрифта темы подхватится и здесь.
     */
    val cardTitle: TextStyle
        @Composable get() = MaterialTheme.typography.titleMedium.copy(
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Medium
        )
}
