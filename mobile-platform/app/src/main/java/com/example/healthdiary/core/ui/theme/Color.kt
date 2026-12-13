package com.example.healthdiary.core.ui.theme

import androidx.compose.ui.graphics.Color

// ─────────────────────────────────────────────
// LIGHT
// ─────────────────────────────────────────────

/*
 * v215: палитра подтянута к макету «Дизайн мобильного приложения».
 * Фон — тёплый кремовый, карточки почти белые, границы едва
 * заметные; разница с v192 в пределах нескольких единиц канала,
 * поэтому контраст текста не меняется.
 */
val AppBackground = Color(0xFFF8F5ED)
val AppSurface = Color(0xFFFFFDF8)
val AppSurfaceSoft = Color(0xFFF3EFE6)

/*
 * Нижняя панель на макете светлее обычной поверхности и отделена
 * от фона мягкой тенью. Раньше панель красилась в surfaceVariant
 * (бежевый), из-за чего читалась как «полоса» под контентом.
 */
val NavSurface = Color(0xFFFCF9F2)
val NavBorder = Color(0xFFEDE7DA)

// Зеленые
val SageGreen = Color(0xFF6F947F)
val SageGreenDark = Color(0xFF466957)
val SageGreenLight = Color(0xFFDCE8DF)
val SageGreenPale = Color(0xFFEEF3EE)

// Бежевые
val BeigeNavigation = Color(0xFFEDE5D7)
val BeigeDark = Color(0xFFDCD0BD)

// Дополнительные
val BlueSoft = Color(0xFFDCEAF0)
val Blue = Color(0xFF6D9CAF)

val LavenderSoft = Color(0xFFE8E5F1)
val Lavender = Color(0xFF7779A5)

val PeachSoft = Color(0xFFF5E1D8)
val Peach = Color(0xFFC88772)

val YellowSoft = Color(0xFFF4E8C9)
val Yellow = Color(0xFFC69D4C)

/** Яркое солнце для иконки на главной. */
val SunYellow = Color(0xFFFFBE2E)

// Текст
val Graphite = Color(0xFF292B28)
val Charcoal = Color(0xFF646660)
val MutedText = Color(0xFF91928B)

// Границы
val BorderSoft = Color(0xFFE7E1D4)

// Ошибки
val SoftRed = Color(0xFFC98282)
val SoftRedLight = Color(0xFFF5E5E3)

/**
 * «Просроченные» опросы.
 *
 * Розово-красный оттенок в заголовке читался как ошибка; здесь
 * спокойная терракота — заметно, но без тревоги.
 */
val Overdue = Color(0xFF9C5D4E)
val OverdueSoft = Color(0xFFF1E4DE)

/*
 * v262: два оттенка зелёного для карточек опросов.
 *
 * «К прохождению» и «пройденный» раньше красились почти одинаково
 * (пастель от `softSuccessContainer` и `surfaceVariant`), и в списке
 * из десяти опросов приходилось читать каждую строку, чтобы понять,
 * что ещё не пройдено. Теперь активный опрос — заметно зелёный,
 * завершённый — приглушённый зелёный: разница видна боковым зрением,
 * но ни один вариант не превращает карточку в цветной блок.
 *
 * Контраст текста (`onSurface` #292B28 на светлом фоне, #F1F3EE на
 * тёмном) — 11–13:1, то есть заведомо выше AA (4.5:1).
 */
val SurveyPendingCard = Color(0xFFDCEBDD)
val SurveyCompletedCard = Color(0xFFEEF4EE)
val DarkSurveyPendingCard = Color(0xFF2C4838)
val DarkSurveyCompletedCard = Color(0xFF24332B)

/** Текст бейджа «просрочено»: темнее [Overdue] — AA на пастели (5.7:1). */
val OverdueText = Color(0xFF7E4A3E)
val DarkOverdueText = Color(0xFFD79C88)

val SoftYellow = Color(0xFFD0A85C)
val SoftYellowLight = Color(0xFFF5EBD4)

val White = Color(0xFFFFFFFF)

// ─────────────────────────────────────────────
// DARK
// ─────────────────────────────────────────────

val DarkBackground = Color(0xFF17231D)
val DarkSurface = Color(0xFF203028)
val DarkSurfaceSoft = Color(0xFF293A30)

val DarkGreen = Color(0xFF86AB96)
val DarkGreenLight = Color(0xFF314A3C)
val DarkGreenDark = Color(0xFFA8C4B2)

val DarkText = Color(0xFFF1F3EE)
val DarkTextSecondary = Color(0xFFB9C5BC)
val DarkBorder = Color(0xFF3B4C42)

val DarkNavigation = Color(0xFF202D26)

/*
 * Мягкие фоны для тёмной темы (см. AppColors.kt).
 *
 * Светлые константы выше (SoftRedLight, BlueSoft, SageGreenLight,
 * OverdueSoft, SoftYellowLight) на тёмном фоне давали белый текст по
 * почти белому. Здесь те же роли, но приглушённые: фон темнее
 * surface, чтобы плашка читалась как отдельный блок, а текст из
 * colorScheme оставался контрастным.
 */
val DarkErrorSoft = Color(0xFF3B2723)
val DarkWarningSoft = Color(0xFF3A3320)
val DarkInfoSoft = Color(0xFF23343B)
val DarkOverdueSoft = Color(0xFF3A2A24)

/** Акценты для тёмной темы: те же оттенки, но светлее фона. */
val DarkOverdue = Color(0xFFD79C88)
val DarkSuccess = Color(0xFF86AB96)

/** Песочный и терракотовый для календаря статистики в тёмной теме. */
val DarkPartial = Color(0xFFE0C182)
val DarkMissed = Color(0xFFC98A79)


