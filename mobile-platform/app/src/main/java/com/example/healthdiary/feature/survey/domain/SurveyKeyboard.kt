package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.feature.survey.presentation.components.usesKeyboardInput

/**
 * Правила клавиатуры и фокуса на экране прохождения (v289).
 *
 * <h2>Что было не так</h2>
 *
 * Клавиатура на экране ручного ввода вела себя рывками:
 *  • поле ответа жило **внутри** анимируемой карточки вопроса, поэтому
 *    при каждом «Далее» прежний узел поля уходил из композиции вместе с
 *    анимацией, IME закрывался, а новое поле через кадр открывало его
 *    заново — пациент видел «клавиатура мигает и тормозит», особенно на
 *    медленных телефонах, где IME анимируется ~250 мс в каждую сторону;
 *  • `LaunchedEffect` карточки запрашивал фокус **на каждый** вопрос и
 *    дополнительно вызывал `show()`, то есть второй раз просил уже
 *    открытую клавиатуру;
 *  • экран завершения не скрывал IME и не сбрасывал фокус: если
 *    «Завершить» нажимали сразу после ввода, отложенный запрос фокуса
 *    успевал сработать уже поверх итога — клавиатура «вылезала» на
 *    экране «Опрос завершён».
 *
 * <h2>Правила, которые проверяются тестом</h2>
 *
 * Поле ввода теперь **один узел на все вопросы с клавиатурой** (оно
 * нарисовано вне анимируемой карточки), и это тот же `@Stable`-черновик
 * ([com.example.healthdiary.feature.survey.presentation.survey_session.SurveyAnswerDraft]):
 *  • фокус запрашивается только при **смене вопроса** — не на символ и не
 *    на перерисовку ([shouldRequestFocus]);
 *  • у вопроса без ввода (варианты, шкала) клавиатура скрывается и фокус
 *    снимается ([shouldHideForKeylessQuestion]);
 *  • на экране завершения, ошибки и пустого опроса клавиатура скрывается
 *    всегда ([shouldHideOnScreen]).
 *
 * Функции чистые (никакого Android), поэтому проверяются JVM-тестом
 * `SurveyTypingTest`.
 */
object SurveyKeyboard {

    /** Вопрос отвечается вводом с экрана: свободный текст или число. */
    fun needsKeyboard(question: SurveyQuestionDto?): Boolean =
        question != null && question.usesKeyboardInput()

    /**
     * Нужно ли просить фокус у поля.
     *
     * @param previousQuestionId вопрос, который был открыт до этого;
     *        `null` — поле только что появилось (вход в прохождение)
     * @param currentQuestionId вопрос, который открыт сейчас
     * @param needsKeyboard у текущего вопроса есть поле ввода
     *
     * Один и тот же вопрос — `false`: рекомпозиция от введённого символа,
     * сохранения черновика или перерисовки фона фокус не сбрасывает и не
     * перезапрашивает (иначе клавиатура «дёргалась» на каждом символе).
     */
    fun shouldRequestFocus(
        previousQuestionId: String?,
        currentQuestionId: String?,
        needsKeyboard: Boolean
    ): Boolean {

        if (!needsKeyboard || currentQuestionId.isNullOrBlank()) return false

        return previousQuestionId != currentQuestionId
    }

    /**
     * Нужно ли спрятать клавиатуру при переходе на другой вопрос.
     *
     * Да — если у нового вопроса нет поля ввода: варианты ответа, шкала,
     * пустой экран. Нет — если оба вопроса отвечаются с клавиатуры: тогда
     * фокус остаётся на том же узле поля, IME не закрывается и не
     * открывается заново (в этом и была половина «лагов переключения»).
     */
    fun shouldHideForKeylessQuestion(question: SurveyQuestionDto?): Boolean =
        !needsKeyboard(question)

    /**
     * Нужно ли спрятать клавиатуру на служебных состояниях экрана.
     *
     * Экран завершения, ошибка, пустой опрос и загрузка — ввод не нужен
     * ни в одном из них. До v289 клавиатура оставалась видимой (или
     * появлялась отложенным `show()`), потому что скрывать её было
     * некому.
     */
    fun shouldHideOnScreen(
        isCompleted: Boolean,
        isLoading: Boolean,
        hasError: Boolean,
        questionsEmpty: Boolean
    ): Boolean = isCompleted || isLoading || hasError || questionsEmpty

    /**
     * Ключ поля ответа: один на прохождение.
     *
     * Не зависит от вопроса — это и делает узел поля постоянным. Значение
     * поля берётся из черновика, который, наоборот, принадлежит вопросу.
     */
    const val FIELD_KEY: String = "survey_answer_field"
}
