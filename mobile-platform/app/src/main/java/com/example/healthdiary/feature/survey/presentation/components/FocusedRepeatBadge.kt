package com.example.healthdiary.feature.survey.presentation.components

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
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.healthdiary.feature.surveys.domain.SurveyRepeat

/**
 * Бейдж «Короткое прохождение» и пояснение под ним.
 *
 * Появляется только у адаптивного повтора, где сервер прислал
 * `repeatType = focused` / `isFocused = true`: пациент видит, что вопросов
 * меньше обычного, и понимает, почему. Тексты — [SurveyRepeat], экран их
 * не сочиняет.
 *
 * Пояснение всегда видно, а не спрятано в tooltip: держать палец на
 * маленьком чипе ради подсказки пациенту неудобно, а скринридер читает
 * обе строки сразу.
 *
 * @param title заголовок бейджа ([SurveyRepeat.BADGE_TITLE])
 * @param hint готовая подсказка ([SurveyRepeat.hint])
 */
@Composable
fun FocusedRepeatBadge(
    title: String,
    hint: String,
    modifier: Modifier = Modifier
) {

    Column(modifier = modifier.fillMaxWidth()) {

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {

            Row(
                modifier = Modifier.padding(
                    horizontal = 10.dp,
                    vertical = 5.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = Icons.Outlined.Bolt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(15.dp)
                )

                Spacer(modifier = Modifier.width(5.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
