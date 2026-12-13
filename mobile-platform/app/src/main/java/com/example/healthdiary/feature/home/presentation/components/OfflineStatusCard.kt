package com.example.healthdiary.feature.home.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.theme.softErrorContainer
import com.example.healthdiary.core.ui.theme.softInfoContainer
import com.example.healthdiary.feature.home.domain.offlineBannerState

/**
 * Плашка состояния офлайн-режима на Главной.
 *
 * Показывается, когда нет интернета, на устройстве лежат
 * неотправленные ответы или сервер отклонил часть из них.
 *
 * v192:
 *  - офлайн с сохранёнными опросами говорит «показаны сохранённые
 *    опросы», а не общее «нет интернета»: список доступен и его можно
 *    проходить;
 *  - кнопки ручной отправки у обычной очереди больше нет: ответы
 *    уходят сами при стабильной сети. «Повторить» осталась только для
 *    отклонённых сервером ответов — там без действия пациента не
 *    обойтись.
 */
@Composable
fun OfflineStatusCard(
    isOnline: Boolean,
    pendingAnswers: Int,
    rejectedAnswers: Int,
    hasSavedSurveys: Boolean,
    isSyncing: Boolean,
    statusMessage: String?,
    onRetryRejected: () -> Unit
) {

    val banner = offlineBannerState(
        isOnline = isOnline,
        pendingAnswers = pendingAnswers,
        rejectedAnswers = rejectedAnswers,
        hasSavedSurveys = hasSavedSurveys
    ) ?: return

    val hasRejected = rejectedAnswers > 0

    /*
     * Фон плашки — из темы, а не светлая константа: раньше в тёмной
     * теме здесь получался почти белый блок с белым текстом
     * («Ответы ждут отправки» не читалось вовсе).
     *
     * Офлайн с сохранёнными опросами — спокойный информационный фон:
     * это известное ограничение, а не ошибка пациента.
     */
    val background = when {
        hasRejected -> softErrorContainer()
        isOnline || hasSavedSurveys -> softInfoContainer()
        else -> softErrorContainer()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = background,
                shape = RoundedCornerShape(Dimens.smallCardRadius)
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        if (isSyncing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Icon(
                imageVector = when {
                    hasRejected -> Icons.Outlined.ErrorOutline
                    isOnline -> Icons.Outlined.CloudQueue
                    else -> Icons.Outlined.CloudOff
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = banner.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = statusMessage ?: banner.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        /*
         * Кнопка осталась только у отклонённых ответов. Ручной
         * «Отправить» у обычной очереди нет: отправка автоматическая,
         * а кнопка заставляла думать, что без неё ответы не уйдут.
         */
        if (hasRejected) {

            Spacer(modifier = Modifier.width(6.dp))

            TextButton(
                onClick = onRetryRejected,
                enabled = !isSyncing
            ) {
                Text(
                    text = "Повторить",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
