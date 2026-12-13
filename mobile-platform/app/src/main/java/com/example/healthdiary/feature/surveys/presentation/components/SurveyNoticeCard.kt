package com.example.healthdiary.feature.surveys.presentation.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Тон сообщения: ошибка или успех. */
enum class NoticeTone {
    ERROR,
    SUCCESS
}

/**
 * Плашка сообщения в стиле приложения.
 *
 * Ошибки сервера показываются его же текстом («Код доступа не найден»,
 * «Опрос закрытый…»), поэтому плашка не переформулирует их, а только
 * задаёт оформление: красное — ошибка, зелёное — успех. Сообщение не
 * сбрасывает список под ним, поэтому его можно закрыть крестиком.
 */
@Composable
fun SurveyNoticeCard(
    text: String,
    modifier: Modifier = Modifier,
    tone: NoticeTone = NoticeTone.ERROR,
    onDismiss: (() -> Unit)? = null
) {

    val container = when (tone) {
        NoticeTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        NoticeTone.SUCCESS -> MaterialTheme.colorScheme.primaryContainer
    }

    val content = when (tone) {
        NoticeTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        NoticeTone.SUCCESS -> MaterialTheme.colorScheme.onPrimaryContainer
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = container
    ) {

        Row(
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = content,
                modifier = Modifier.weight(1f)
            )

            if (onDismiss != null) {

                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {

                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Скрыть сообщение",
                        tint = content,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
