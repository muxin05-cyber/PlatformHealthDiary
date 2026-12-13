package com.example.healthdiary.feature.survey.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.feature.survey.domain.SurveyKeyboard
import com.example.healthdiary.feature.survey.presentation.survey_session.SurveyAnswerDraft

/**
 * Поле ручного ответа: одно на всё прохождение (v289).
 *
 * <h2>Почему вынесено из карточки вопроса</h2>
 *
 * Раньше поле рисовалось внутри `QuestionCard`, а карточка — внутри
 * `AnimatedContent` (анимация перехода между вопросами). Из-за этого на
 * каждое «Далее» узел поля уходил из композиции вместе с прежним
 * вопросом: IME закрывался, новое поле через кадр открывало его заново,
 * и переключение вопросов выглядело как «клавиатура мигает и тормозит».
 * На телефонах, где IME анимируется ~250 мс, это заметно как рывок.
 *
 * Теперь поле живёт **рядом** с анимируемым блоком и принадлежит
 * прохождению, а не вопросу: `key` у него постоянный
 * ([SurveyKeyboard.FIELD_KEY]), значение — из черновика вопроса
 * (`SurveyAnswerDraft`). Переход «текст → текст» фокус не теряет, IME
 * остаётся открытым; закрывается он только когда новый вопрос отвечается
 * вариантами или шкалой ([SurveyKeyboard.shouldHideForKeylessQuestion]).
 *
 * <h2>Что перерисовывается при вводе</h2>
 *
 * Только это поле и футер: символ пишется в `MutableState` черновика
 * (`SurveyAnswerDraft.update`), во ViewModel уходит один раз — в момент
 * «Далее/Завершить». Поэтому ввод не пересобирает экран (шапку, полосу
 * прогресса, карточку вопроса).
 *
 * @param question вопрос, который открыт сейчас: по нему выбирается тип
 *        клавиатуры и подпись поля
 * @param draft локальный черновик ответа текущего вопроса: он создан из
 *        сохранённого ответа, поэтому «Назад» и продолжение после
 *        перезапуска показывают прежнее значение
 */
@Composable
fun AnswerField(
    question: SurveyQuestionDto,
    draft: SurveyAnswerDraft,
    modifier: Modifier = Modifier
) {

    val answerFocus = remember { FocusRequester() }

    val keyboardController = LocalSoftwareKeyboardController.current

    val input = question.answerInput()

    val isText = input is AnswerInput.Text

    /*
     * Фокус — по смене вопроса, а не по каждому изменению значения:
     * эффект перезапускается ровно один раз на вопрос. Ключ —
     * идентификатор вопроса, поэтому ввод символа эффект не трогает и
     * клавиатура не «дёргается».
     */
    var focusedQuestionId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(question.surveyInstanceQuestionId) {

        val previous = focusedQuestionId

        val shouldFocus = SurveyKeyboard.shouldRequestFocus(
            previousQuestionId = previous,
            currentQuestionId = question.surveyInstanceQuestionId,
            needsKeyboard = true
        )

        if (!shouldFocus) return@LaunchedEffect

        /*
         * Первый кадр ждём специально: до прикрепления узла поля
         * `requestFocus()` бросает `IllegalStateException`, и клавиатура
         * молча не открывалась. Если узел ещё не готов (переходная
         * анимация), пробуем следующий кадр.
         */
        withFrameNanos { }

        var focused = false

        for (attempt in 0 until FOCUS_ATTEMPTS) {

            focused = runCatching { answerFocus.requestFocus() }.isSuccess

            if (focused) break

            withFrameNanos { }
        }

        if (focused) {

            focusedQuestionId = question.surveyInstanceQuestionId

            /*
             * `show()` страхует редкий случай, когда поле получило фокус,
             * но IME не появился (окно только что вернулось на передний
             * план). Если клавиатура уже открыта от предыдущего вопроса,
             * повторный show() ничего не меняет — IME не перерисовывается.
             */
            keyboardController?.show()
        }
    }

    /*
     * Значение читается из черновика: при вводе перерисовывается только
     * поле, а не карточка вопроса и не весь экран.
     */
    val value = draft.text

    Column(modifier = modifier.fillMaxWidth()) {

        Text(
            text = if (isText) "Введите ответ" else "Введите число",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = value,
            onValueChange = { newValue ->
                /*
                 * Символ пишется только в черновик, а не во ViewModel:
                 * иначе каждый символ менял бы состояние экрана и
                 * пересобирал всё прохождение (v262/v289). Во ViewModel
                 * ответ уходит один раз — в момент «Далее/Завершить».
                 */
                draft.update(newValue)
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(answerFocus),
            placeholder = {
                Text(
                    text = if (isText) "Введите ответ" else "Введите число"
                )
            },
            minLines = if (isText) 3 else 1,
            maxLines = if (isText) 6 else 1,
            singleLine = !isText,
            /*
             * Клавиатура и действие IME — по типу вопроса: у числового
             * поля «Готово» убирает клавиатуру, у текстового — обычный
             * ввод с переносом строки.
             */
            keyboardOptions = if (isText) {
                KeyboardOptions.Default
            } else {
                KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                )
            },
            keyboardActions = if (isText) {
                KeyboardActions.Default
            } else {
                KeyboardActions(onDone = { keyboardController?.hide() })
            },
            shape = RoundedCornerShape(18.dp)
        )
    }
}

/**
 * Сколько кадров ждать готовности поля ответа, прежде чем сдаться.
 * Обычно хватает первого: если `requestFocus()` не сработал и на
 * следующих кадрах, поле уже ушло из композиции (пользователь ушёл с
 * вопроса) — тогда фокус никому не нужен.
 */
private const val FOCUS_ATTEMPTS = 3
