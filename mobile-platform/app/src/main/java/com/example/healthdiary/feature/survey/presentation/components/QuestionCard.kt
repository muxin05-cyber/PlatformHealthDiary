package com.example.healthdiary.feature.survey.presentation.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ImageNotSupported
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Вопрос и варианты ответа — **без поля ручного ввода** (v289).
 *
 * Вид ответа зависит от `type` вопроса (см. `answerInput()`): один
 * вариант, несколько вариантов или шкала (дорожка с точками —
 * [`ScaleAnswer`], а не столбик карточек). Раньше рисовались только
 * `options`, поэтому вопросы `text`/`number`/`scale` было нечем
 * заполнить и опрос нельзя было завершить.
 *
 * **Почему поле ввода здесь больше не рисуется.** Карточка живёт внутри
 * `AnimatedContent` (анимация перехода между вопросами), поэтому поле
 * из неё уходило из композиции вместе с прежним вопросом: IME
 * закрывался, а новое поле через кадр открывало его заново — пациент
 * видел мигание и рывок клавиатуры при каждом «Далее». Теперь поле — один
 * постоянный узел на всё прохождение ([AnswerField]) рядом с анимируемым
 * блоком, поэтому переход «текст → текст» не трогает ни фокус, ни
 * клавиатуру.
 *
 * Варианты пронумерованы буквами (А, Б, В…), а не только текстом:
 * так проще ориентироваться и отвечать «на глаз», не перечитывая.
 * Если у вопроса есть иллюстрация (`imageUrl`), она показывается
 * между текстом вопроса и вариантами ответа.
 */
@Composable
fun QuestionCard(
    question: SurveyQuestionDto,
    selectedAnswer: String?,
    selectedOptions: List<String>,
    loadImage: suspend (String) -> Bitmap?,
    onAnswerSelected: (String) -> Unit,
    onOptionToggled: (String) -> Unit
) {

    Column(modifier = Modifier.fillMaxWidth()) {

        Text(
            text = question.text,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        if (!question.imageUrl.isNullOrBlank()) {

            Spacer(modifier = Modifier.height(14.dp))

            QuestionImage(
                url = question.imageUrl,
                loadImage = loadImage
            )

            Spacer(modifier = Modifier.height(6.dp))
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (val input = question.answerInput()) {

            /*
             * Поле ручного ввода рисует [AnswerField] — постоянным узлом
             * рядом с карточкой (v289). Здесь его нет специально: карточка
             * анимируется, и поле внутри неё теряло фокус на каждом
             * переходе между вопросами.
             */
            AnswerInput.Text, AnswerInput.Number -> Unit

            is AnswerInput.SingleChoice -> {

                AnswerOptionsList(
                    hint = if (input.options.size > 1) {
                        "Выберите один вариант"
                    } else {
                        "Один вариант"
                    },
                    options = input.options,
                    isSelected = { option -> option == selectedAnswer },
                    onOptionClick = onAnswerSelected
                )
            }

            is AnswerInput.Scale -> {

                /*
                 * Шкала — дорожка с точками, а не столбик карточек:
                 * ответ по-прежнему строкой (подпись варианта), поэтому
                 * вызываем тот же onAnswerSelected.
                 */
                ScaleAnswer(
                    scale = input,
                    selectedAnswer = selectedAnswer,
                    onSelect = onAnswerSelected
                )
            }

            is AnswerInput.MultipleChoice -> {

                AnswerOptionsList(
                    hint = "Можно выбрать несколько вариантов",
                    options = input.options,
                    isSelected = { option -> option in selectedOptions },
                    onOptionClick = onOptionToggled
                )
            }
        }
    }
}

/**
 * Список вариантов ответа: с одним отмеченным или с несколькими.
 */
@Composable
private fun AnswerOptionsList(
    hint: String,
    options: List<String>,
    isSelected: (String) -> Boolean,
    onOptionClick: (String) -> Unit
) {

    Text(
        text = hint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Spacer(modifier = Modifier.height(16.dp))

    options.forEachIndexed { index, option ->

        AnswerOption(
            text = option,
            marker = answerMarker(index),
            isSelected = isSelected(option),
            onClick = {
                onOptionClick(option)
            }
        )

        if (index != options.lastIndex) {

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}


private sealed interface QuestionImageState {
    data object Loading : QuestionImageState
    data class Loaded(val bitmap: Bitmap) : QuestionImageState
    data object Failed : QuestionImageState
}

/**
 * Иллюстрация к вопросу: грузится в фоне с индикатором.
 * Если картинку получить не удалось (нет сети и нет кэша),
 * показывается аккуратная заглушка — вопрос остаётся читаемым.
 */
@Composable
private fun QuestionImage(
    url: String,
    loadImage: suspend (String) -> Bitmap?
) {

    val state by produceState<QuestionImageState>(
        initialValue = QuestionImageState.Loading,
        key1 = url
    ) {

        value = withContext(Dispatchers.IO) {
            runCatching { loadImage(url) }.getOrNull()
        }?.let { QuestionImageState.Loaded(it) }
            ?: QuestionImageState.Failed
    }

    when (val current = state) {

        is QuestionImageState.Loaded -> {

            Image(
                bitmap = current.bitmap.asImageBitmap(),
                contentDescription = "Иллюстрация к вопросу",
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(18.dp)),
                contentScale = ContentScale.Crop
            )
        }

        QuestionImageState.Loading -> {

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        QuestionImageState.Failed -> {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = Icons.Outlined.ImageNotSupported,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = "Иллюстрация недоступна",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
