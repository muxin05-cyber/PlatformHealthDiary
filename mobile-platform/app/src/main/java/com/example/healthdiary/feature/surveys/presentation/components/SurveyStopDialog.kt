package com.example.healthdiary.feature.surveys.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.feature.surveys.domain.SurveyStopNotice

/**
 * Предел высоты прокручиваемого содержимого: длинная причина не должна
 * выталкивать кнопку «Понятно» за край экрана. Приём тот же, что у
 * диалога нового назначения.
 */
private val ContentMaxHeight = 264.dp

private val HeroRadius = 20.dp
private val CardRadius = 18.dp

/**
 * Сообщение «Врач остановил опрос».
 *
 * Показывается на Главной после загрузки, когда сервер вернул
 * непрочитанное уведомление `survey_archived`. Пациент видит три вещи:
 *  • заголовок — «Опрос остановлен» (текст сервера, с запасным
 *    умолчанием для старого ответа);
 *  • название опроса — на мягкой зелёной плашке, как в диалоге нового
 *    назначения: тот же опрос, о котором уже приходило уведомление;
 *  • причину от врача — отдельной карточкой.
 *
 * Кнопка одна — «Понятно»: выбора здесь нет, сообщение нужно только
 * прочитать. Нажатие закрывает диалог и отправляет
 * `POST api/notifications/{id}/read`; ошибка сети диалог не возвращает
 * и интерфейс не блокирует.
 *
 * Если сервер не прислал отдельного названия или причину в тексте не
 * нашлась, показывается полный текст уведомления — сообщение врача
 * важнее красоты вёрстки.
 */
@Composable
fun SurveyStopDialog(
    notice: SurveyStopNotice,
    onAcknowledge: () -> Unit
) {

    val surveyTitle = notice.surveyTitle?.trim().orEmpty()
    val reason = notice.reason?.trim().orEmpty()
    val body = notice.body.trim()

    AppDialog(
        icon = Icons.Outlined.NotificationsOff,
        title = notice.title,
        confirmText = "Понятно",
        /*
         * Одна кнопка: вторичной «Отмена» у сообщения нет — отменять
         * нечего. AppDialog рисует её на всю ширину 50 dp.
         */
        dismissText = null,
        onConfirm = onAcknowledge,
        onDismissRequest = onAcknowledge
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = ContentMaxHeight)
                .verticalScroll(rememberScrollState())
        ) {

            if (surveyTitle.isNotEmpty()) {

                SurveyStopHero(title = surveyTitle)

                if (reason.isNotEmpty() || body.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                }
            }

            if (reason.isNotEmpty()) {

                ReasonCard(reason = reason)

            } else if (body.isNotEmpty()) {

                /*
                 * Причину вырезать не удалось (старый сервер, другой
                 * формат текста) — показываем сообщение целиком, чтобы
                 * пациент не остался без объяснения.
                 */
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * Название остановленного опроса крупно на мягкой зелёной плашке —
 * та же композиция, что у hero диалога нового назначения: акцентная
 * полоска, название, мелкая подпись.
 */
@Composable
private fun SurveyStopHero(title: String) {

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(HeroRadius),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = 16.dp,
                vertical = 14.dp
            )
        ) {

            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(3.dp)
                    .background(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(2.dp)
                    )
            )

            Spacer(modifier = Modifier.height(9.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 22.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            Spacer(modifier = Modifier.height(6.dp))

            /*
             * Подпись — только «от врача», то есть источник сообщения.
             * Более подробных утверждений (например, о будущих
             * назначениях) клиент не делает: это решает сервер.
             */
            Text(
                text = "От врача",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
                    .copy(alpha = 0.8f)
            )
        }
    }
}

/**
 * Карточка «Причина»: подпись акцентом и текст врача.
 *
 * Подпись и текст объединены в один семантический узел: экранный
 * диктор прочитает «Причина, <текст>» одной остановкой, а не двумя
 * фрагментами без связи.
 */
@Composable
private fun ReasonCard(reason: String) {

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {

        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = 12.dp
            )
        ) {

            Text(
                text = "Причина",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = reason,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
