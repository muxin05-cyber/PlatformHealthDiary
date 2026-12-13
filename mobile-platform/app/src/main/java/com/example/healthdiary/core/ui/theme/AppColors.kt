package com.example.healthdiary.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * Тематические «мягкие» фоны и акценты.
 *
 * Проблема, которую решает этот файл: часть экранов брала светлые
 * константы палитры (`SoftRedLight`, `BlueSoft`, `SageGreenLight`,
 * `Overdue`, `Graphite`) напрямую и красила ими и фон, и текст из
 * `colorScheme`. В тёмной теме получалось белое на почти белом:
 * нечитаемыми были «Ответы ждут отправки», «Сервис отклонил ответов»,
 * карточки пройденных и просроченных опросов, плашки об аккаунте.
 *
 * Здесь у каждого «мягкого» цвета два значения, и выбор идёт по
 * фактической теме, а не по системной настройке: тему приложения
 * переключает пользователь (Настройки → Тёмная тема), и
 * `isSystemInDarkTheme()` тут не годится.
 *
 * Светлые значения совпадают с прежними константами — светлая тема
 * выглядит как раньше. Тёмные подобраны так, чтобы текст
 * `onSurface`/`onSurfaceVariant` и иконки оставались контрастными
 * (ориентир WCAG AA: не ниже 4.5:1 для текста).
 */
@Composable
fun isAppInDarkTheme(): Boolean =
    MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Фон «выполнено»: пройденный опрос, успешное состояние. */
@Composable
fun softSuccessContainer(): Color =
    if (isAppInDarkTheme()) DarkGreenLight else SageGreenLight

/** Фон «просрочено/заброшено»: спокойная терракота. */
@Composable
fun softOverdueContainer(): Color =
    if (isAppInDarkTheme()) DarkOverdueSoft else OverdueSoft

/** Фон «ошибка»: сессия истекла, сервер отклонил ответы. */
@Composable
fun softErrorContainer(): Color =
    if (isAppInDarkTheme()) DarkErrorSoft else SoftRedLight

/** Фон «предупреждение»: пароль не изменён, профиль перезаписан. */
@Composable
fun softWarningContainer(): Color =
    if (isAppInDarkTheme()) DarkWarningSoft else SoftYellowLight

/** Фон «информация»: очередь ответов ждёт отправки. */
@Composable
fun softInfoContainer(): Color =
    if (isAppInDarkTheme()) DarkInfoSoft else BlueSoft

/** Акцент «просрочено» — заголовок раздела и иконки карточек. */
@Composable
fun overdueAccent(): Color =
    if (isAppInDarkTheme()) DarkOverdue else Overdue

/** Акцент «выполнено» — иконка пройденного опроса. */
@Composable
fun successAccent(): Color =
    if (isAppInDarkTheme()) DarkSuccess else SageGreen

/**
 * Фон нижней панели навигации.
 *
 * На макете панель светлее поверхности карточек (кремовая) и
 * отделена от содержимого тонкой линией, а не тенью. В тёмной теме
 * те же роли играет приглушённый тёмно-зелёный [DarkNavigation].
 */
@Composable
fun navigationSurface(): Color =
    if (isAppInDarkTheme()) DarkNavigation else NavSurface

/** Тонкая линия над нижней панелью. */
@Composable
fun navigationBorder(): Color =
    if (isAppInDarkTheme()) DarkBorder else NavBorder

// ── Карточки опросов: два оттенка зелёного (v262) ───────────────────

/**
 * Фон карточки опроса, который ещё надо пройти: насыщенный зелёный.
 *
 * Пара к [surveyCardCompleted]: в списке сразу видно, что осталось
 * сделать. В тёмной теме роль «насыщенного» играет более светлый и
 * более зелёный оттенок, а не тот же самый — иначе разница между
 * состояниями исчезала бы.
 */
@Composable
fun surveyCardPending(): Color =
    if (isAppInDarkTheme()) DarkSurveyPendingCard else SurveyPendingCard

/** Фон пройденного опроса: спокойный, приглушённый зелёный. */
@Composable
fun surveyCardCompleted(): Color =
    if (isAppInDarkTheme()) DarkSurveyCompletedCard else SurveyCompletedCard

/**
 * Плашка состояния «к прохождению»: тёмно-зелёная с белым текстом.
 *
 * `primary` (#6F947F) для заливки бейджа не годится: белый на нём даёт
 * ~2.6:1 — ниже AA. Здесь `secondary`-зелёный (в тёмной теме —
 * светлый зелёный с тёмным текстом).
 */
@Composable
fun badgePendingContainer(): Color =
    if (isAppInDarkTheme()) DarkGreen else SageGreenDark

@Composable
fun badgePendingContent(): Color =
    if (isAppInDarkTheme()) DarkBackground else White

/** Плашка состояния «пройден»: светлый зелёный с тёмно-зелёным текстом. */
@Composable
fun badgeCompletedContainer(): Color =
    if (isAppInDarkTheme()) DarkGreenLight else SageGreenLight

@Composable
fun badgeCompletedContent(): Color =
    if (isAppInDarkTheme()) DarkText else SageGreenDark

/** Плашка «просрочено/пропущено»: пастельная терракота с читаемым текстом. */
@Composable
fun badgeOverdueContainer(): Color = softOverdueContainer()

@Composable
fun badgeOverdueContent(): Color =
    if (isAppInDarkTheme()) DarkOverdueText else OverdueText
