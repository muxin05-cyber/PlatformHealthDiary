package com.example.healthdiary.feature.survey.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.theme.NeuroAppTheme

/**
 * Превью шкалы для Android Studio (Compose preview), тёмная тема,
 * ширина телефона 390 dp.
 *
 * Это единственное место, где шкала смотрится без запуска приложения:
 * экран прохождения требует сети и прохождения опроса, поэтому
 * посмотреть, как выглядят 5 и 7 баллов и словесный Лайкерт, иначе
 * можно только на устройстве.
 *
 * Превью не входит в поведение приложения: это обычные @Composable-
 * функции, которые вызывает только tooling.
 */
@Composable
private fun ScalePreview(
    scale: AnswerInput.Scale,
    selectedAnswer: String?
) {

    NeuroAppTheme(darkTheme = true) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(8.dp)
        ) {

            Column(
                modifier = Modifier
                    .background(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(22.dp)
                    )
                    .padding(10.dp)
            ) {

                ScaleAnswer(
                    scale = scale,
                    selectedAnswer = selectedAnswer,
                    onSelect = { }
                )
            }
        }
    }
}

private val PREVIEW_FIVE = listOf("1", "2", "3", "4", "5")

private val PREVIEW_SEVEN = listOf("1", "2", "3", "4", "5", "6", "7")

private val PREVIEW_WORDS = listOf(
    "Совсем нет",
    "Скорее нет",
    "Нейтрально",
    "Скорее да",
    "Совсем да"
)

@Preview(
    name = "Шкала 5 баллов (тёмная тема)",
    widthDp = 390,
    heightDp = 320,
    showBackground = true,
    backgroundColor = 0xFF17231D
)
@Composable
private fun ScaleFivePreview() {

    ScalePreview(
        scale = scaleOf(PREVIEW_FIVE),
        selectedAnswer = "3"
    )
}

@Preview(
    name = "Шкала 7 баллов (тёмная тема)",
    widthDp = 390,
    heightDp = 320,
    showBackground = true,
    backgroundColor = 0xFF17231D
)
@Composable
private fun ScaleSevenPreview() {

    ScalePreview(
        scale = scaleOf(PREVIEW_SEVEN),
        selectedAnswer = "5"
    )
}

@Preview(
    name = "Шкала со словами (тёмная тема)",
    widthDp = 390,
    heightDp = 360,
    showBackground = true,
    backgroundColor = 0xFF17231D
)
@Composable
private fun ScaleWordsPreview() {

    ScalePreview(
        scale = scaleOf(PREVIEW_WORDS),
        selectedAnswer = "Скорее да"
    )
}
