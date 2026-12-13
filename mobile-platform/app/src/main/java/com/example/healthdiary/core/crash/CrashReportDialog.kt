package com.example.healthdiary.core.crash

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.runtime.Composable
import com.example.healthdiary.core.ui.components.AppDialog

/**
 * Окно «Приложение закрылось в прошлый раз».
 *
 * Показывается на Главной один раз за запуск, если в
 * `filesDir/crash/last_crash.txt` лежит отчёт (см. [CrashReportPrompt]).
 * Смысл — дать тестировщику отправить лог в мессенджер прямо с
 * телефона, не подключая кабель и не вспоминая команды `adb`.
 *
 * @param onSend «Отправить отчёт»: открыть share intent и удалить файл
 * @param onDismiss «Не сейчас»: файл остаётся до следующего запуска
 */
@Composable
fun CrashReportDialog(
    onSend: () -> Unit,
    onDismiss: () -> Unit
) {

    AppDialog(
        icon = Icons.Outlined.BugReport,
        title = "Приложение закрылось в прошлый раз",
        /*
         * Объясняем ровно то, что человек боится отправить: в отчёте
         * нет его данных. Это не маркетинг, а факт — см. [CrashReport]:
         * только версия, модель телефона, версия Android и стек.
         */
        description = "Можно отправить разработчику отчёт о сбое. " +
                "В нём только технические сведения: версия приложения, " +
                "модель телефона, версия Android и текст ошибки. " +
                "Ответов на опросы, почты и паролей в отчёте нет.",
        confirmText = "Отправить отчёт",
        dismissText = "Не сейчас",
        /*
         * Кнопки столбиком: «Отправить отчёт» в половине ширины
         * диалога при 390 px переносится на вторую строку и обрезается
         * по высоте 50 dp (та же причина, что в диалоге напоминания).
         */
        buttonsVertical = true,
        onConfirm = onSend,
        onDismissRequest = onDismiss
    )
}
