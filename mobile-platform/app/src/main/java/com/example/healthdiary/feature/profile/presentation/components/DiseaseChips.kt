package com.example.healthdiary.feature.profile.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Чипы хронических заболеваний.
 *
 * Цвета — из схемы темы (`primaryContainer`/`onPrimaryContainer`):
 * в светлой теме это прежний светло-зелёный чип с тёмно-зелёным
 * текстом, в тёмной — приглушённый, читаемый. Константы SageGreen*
 * в тёмной теме давали яркие светлые чипы, которые спорили с фоном.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiseaseChips(
    diseases: List<String>,
    onRemoveDisease: (String) -> Unit,
    enabled: Boolean
) {

    val container = MaterialTheme.colorScheme.primaryContainer
    val ink = MaterialTheme.colorScheme.onPrimaryContainer

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement =
            Arrangement.spacedBy(8.dp),
        verticalArrangement =
            Arrangement.spacedBy(6.dp)
    ) {

        diseases.forEach { disease ->

            AssistChip(
                onClick = {
                    if (enabled) {
                        onRemoveDisease(disease)
                    }
                },
                enabled = enabled,
                label = {
                    Text(
                        text = disease,
                        color = ink
                    )
                },
                trailingIcon = {

                    if (enabled) {

                        Icon(
                            imageVector =
                                Icons.Default.Close,
                            contentDescription =
                                "Удалить",
                            tint = ink
                        )
                    }
                },
                colors =
                    AssistChipDefaults.assistChipColors(
                        containerColor = container,
                        labelColor = ink,
                        leadingIconContentColor = ink,
                        trailingIconContentColor = ink,
                        disabledContainerColor = container,
                        disabledLabelColor = ink,
                        disabledTrailingIconContentColor = ink
                    )
            )
        }
    }
}
