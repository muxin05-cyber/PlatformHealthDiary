package com.example.healthdiary.feature.survey.presentation.components

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.feature.survey.domain.YES_NO_OPTIONS
import com.example.healthdiary.feature.survey.domain.isYesNoQuestion
import com.example.healthdiary.feature.survey.domain.yesNoBranchIndex

/**
 * Чем отвечается вопрос — единственный источник правды и для отрисовки
 * ([QuestionCard]), и для проверки ответа перед «Далее»
 * (`SurveySessionViewModel`).
 *
 * Тип приходит с сервера строкой: конструктор приводит свои коды
 * к реестру (`TYPE_CODES` в `ConstructorSurveyService`), поэтому
 * реально встречаются `text`, `choice`, `multiple_choice`, `yes_no`,
 * `number`, `scale`, `likert`. Старые коды (`single`, `multiple`,
 * `yesno`) тоже понимаем — в кэше могли остаться опросы прежних версий.
 *
 * Готовые варианты (`options`) у `scale`/`likert` бывают не всегда:
 * если они есть — рисуется горизонтальная шкала ([Scale]), если нет —
 * числовое поле. Порядок вариантов — возрастание шкалы.
 *
 * Вопрос «да/нет» (`yes_no`, `yesno`) — всегда выбор варианта, даже если
 * сервер прислал пустые подписи (`options: ["", ""]`): тогда показываются
 * [YES_NO_OPTIONS]. Текстового поля у него нет никогда: ответ «Да»/«Нет»
 * должен совпадать с правилом перехода по `optionIndex` (0 — «Да»,
 * 1 — «Нет»), а свободный текст с ним не совпадёт и закончит опрос.
 */
sealed interface AnswerInput {

    /** Свободный текст (`text`, а также вопрос без вариантов). */
    data object Text : AnswerInput

    /** Число: `number`, а также `scale`/`likert` без готовых вариантов. */
    data object Number : AnswerInput

    /** Один вариант из списка (`choice`, `single_choice`, `yes_no`). */
    data class SingleChoice(val options: List<String>) : AnswerInput

    /** Несколько вариантов (чекбоксы): `multiple_choice`. */
    data class MultipleChoice(val options: List<String>) : AnswerInput

    /**
     * Шкала (`likert`, а также `scale` с вариантами-числами): точки на
     * горизонтальной дорожке, как в бумажном опроснике, а не столбик
     * карточек с вариантами.
     *
     * Ответ остаётся строкой — подписью выбранного варианта
     * (`labels[index]`), поэтому черновик, очередь отправки, правила
     * перехода и подсчёт баллов не меняются.
     *
     * @param min значение первой точки. У числовой шкалы это её
     *        минимум (`1` для «1…7»), у текстовой — номер первой
     *        подписи (`1`), потому что числа у неё нет.
     * @param max значение последней точки: `7` у «1…7», `N` у
     *        текстовой шкалы из N подписей.
     * @param step шаг между соседними точками (обычно 1); для
     *        текстовой шкалы он тоже 1 — это шаг нумерации.
     * @param labels подписи вариантов **в порядке возрастания**: они же
     *        строки ответа. У «1…7» — числа, у Лайкерта бывают слова
     *        («Совсем нет» … «Совсем да»).
     */
    data class Scale(
        val min: Double,
        val max: Double,
        val step: Double,
        val labels: List<String>
    ) : AnswerInput
}

/** Разделитель ответов множественного выбора — как в веб-кабинете. */
const val MULTIPLE_ANSWER_SEPARATOR = "; "

private enum class QuestionTypeCode {
    TEXT,
    NUMBER,
    SCALE,
    LIKERT,
    MULTIPLE,
    YES_NO,
    SINGLE
}

private fun SurveyQuestionDto.typeCode(): QuestionTypeCode =
    when (type.trim().lowercase()) {
        "text", "textarea", "long_text" -> QuestionTypeCode.TEXT
        "number" -> QuestionTypeCode.NUMBER
        "scale" -> QuestionTypeCode.SCALE
        "likert" -> QuestionTypeCode.LIKERT
        "multiple", "multiple_choice" -> QuestionTypeCode.MULTIPLE
        "yes_no", "yesno" -> QuestionTypeCode.YES_NO
        // choice, single, single_choice, а также незнакомый тип:
        // показываем варианты, если они есть.
        else -> QuestionTypeCode.SINGLE
    }

private fun SurveyQuestionDto.readyOptions(): List<String> =
    options.map { it.trim() }.filter { it.isNotEmpty() }

/**
 * Готовые варианты шкалы: горизонтальная шкала или список.
 *
 * @param acceptTextLabels `likert` рисуется шкалой и со словесными
 *        подписями; `scale` — только когда варианты числа.
 */
private fun List<String>.stackedOrScale(acceptTextLabels: Boolean): AnswerInput {

    if (isEmpty()) return AnswerInput.Number

    // Один вариант — не шкала: рисовать дорожку из одной точки незачем.
    if (size < 2) return AnswerInput.SingleChoice(this)

    val scale = scaleOf(this)

    return if (acceptTextLabels || scale.allNumeric) {
        scale
    } else {
        AnswerInput.SingleChoice(this)
    }
}

fun SurveyQuestionDto.answerInput(): AnswerInput {

    val ready = readyOptions()

    return when (typeCode()) {
        QuestionTypeCode.TEXT -> AnswerInput.Text
        QuestionTypeCode.NUMBER -> AnswerInput.Number
        /*
         * Шкала. Без готовых вариантов границ в DTO нет — остаётся
         * числовое поле. С вариантами рисуем горизонтальную шкалу:
         *  • `likert` — всегда (подписи бывают и словами: «Совсем нет»
         *    … «Совсем да»);
         *  • `scale` — когда варианты именно числа («1»…«7»): шкала с
         *    числовыми подписями. Текстовые варианты у `scale` остаются
         *    списком, как раньше, — это перечисление, а не шкала.
         * Один вариант — вырожденный случай: показываем как список.
         */
        QuestionTypeCode.SCALE -> ready.stackedOrScale(acceptTextLabels = false)

        QuestionTypeCode.LIKERT -> ready.stackedOrScale(acceptTextLabels = true)

        QuestionTypeCode.MULTIPLE -> if (ready.isEmpty()) {
            AnswerInput.Text
        } else {
            AnswerInput.MultipleChoice(ready)
        }

        /*
         * «Да/нет» — всегда два варианта. Пустые подписи с сервера
         * (`["", ""]`) не повод рисовать текстовое поле: правило
         * перехода привязано к индексу варианта, а не к тексту.
         */
        QuestionTypeCode.YES_NO -> AnswerInput.SingleChoice(
            ready.ifEmpty { YES_NO_OPTIONS }
        )

        QuestionTypeCode.SINGLE -> if (ready.isEmpty()) {
            AnswerInput.Text
        } else {
            AnswerInput.SingleChoice(ready)
        }
    }
}

/** Вопрос отвечается отметкой нескольких вариантов. */
fun SurveyQuestionDto.usesMultipleInput(): Boolean =
    answerInput() is AnswerInput.MultipleChoice

/**
 * Вопрос отвечается вводом с экранной клавиатуры (свободный текст или
 * число).
 *
 * Нужно экрану прохождения: клавиатура открывается и получает фокус
 * **только** для таких вопросов, иначе она выскакивала бы поверх
 * вариантов ответа, где печатать нечего. Функция чистая (только DTO),
 * поэтому проверяется JVM-тестом.
 */
fun SurveyQuestionDto.usesKeyboardInput(): Boolean =
    when (answerInput()) {
        AnswerInput.Text, AnswerInput.Number -> true
        is AnswerInput.SingleChoice,
        is AnswerInput.MultipleChoice,
        is AnswerInput.Scale -> false
    }

/**
 * Ответ на вопрос или `null`, если он не заполнен/некорректен.
 * Готовое значение уходит в черновик и в очередь отправки строкой.
 *
 * Одиночный выбор принимает **только** подпись из своего списка
 * вариантов. Без этой проверки ответ прежней версии вопроса (названия
 * вариантов поменялись) считался бы свежим: экран не подсвечивал бы
 * ни один вариант, «Далее» была бы доступна, а на сервер ушла бы
 * подпись, которой в вопросе уже нет.
 *
 * Исключение — «да/нет»: подписи могли не прийти вовсе (`["", ""]`),
 * а ответ — прийти словами сервера (`yes`/`no`, `1`/`0`, `true`/`false`)
 * или из старого черновика. Тогда ответом становится подпись вопроса
 * под индексом ветки (0 — «Да», 1 — «Нет»), см. [canonicalChoice].
 *
 * Множественный выбор склеивается **в порядке вариантов вопроса**, а не
 * в порядке нажатий: одна и та же галочная отметка должна давать один и
 * тот же ответ независимо от того, что пациент нажал первым (так же
 * склеивает веб-кабинет, а подсчёт баллов разбирает строку по `; `).
 */
fun SurveyQuestionDto.answerFrom(
    selectedAnswer: String?,
    selectedOptions: List<String>
): String? = when (val input = answerInput()) {

    AnswerInput.Text -> selectedAnswer?.trim()?.takeIf { it.isNotEmpty() }

    AnswerInput.Number -> selectedAnswer?.trim()?.let { raw ->
        // «12,5» тоже число: запятую приводим к точке, иначе сервер
        // и подсчёт баллов увидят текст.
        val normalized = raw.replace(',', '.')
        // NaN/Infinity (и «1e400») числом ответа не считаем: сервер и подсчёт
        // баллов должны получить конечное значение.
        normalized.takeIf { it.toDoubleOrNull()?.isFinite() == true }
    }

    is AnswerInput.SingleChoice -> canonicalChoice(input.options, selectedAnswer)

    is AnswerInput.Scale -> input.canonicalAnswer(selectedAnswer)

    is AnswerInput.MultipleChoice -> input.options
        .filter { option -> selectedOptions.any { it.trim() == option } }
        .distinct()
        .takeIf { it.isNotEmpty() }
        ?.joinToString(MULTIPLE_ANSWER_SEPARATOR)
}

/**
 * Подпись выбранного варианта, если она есть в вопросе.
 *
 * Сначала точное совпадение с вариантом (как раньше). Для «да/нет» —
 * ещё и нормализация: если точного совпадения нет, берётся подпись
 * варианта под индексом ветки, который определяется по самому ответу.
 */
private fun SurveyQuestionDto.canonicalChoice(
    options: List<String>,
    chosen: String?
): String? {

    val value = chosen?.trim()?.takeIf { it.isNotEmpty() } ?: return null

    options.firstOrNull { it == value }?.let { return it }

    if (!isYesNoQuestion()) return null

    return options.getOrNull(yesNoBranchIndex(value) ?: return null)
}

/** Ответ готов: «Далее» можно включать. */
fun SurveyQuestionDto.isAnswerReady(
    selectedAnswer: String?,
    selectedOptions: List<String>
): Boolean = answerFrom(selectedAnswer, selectedOptions) != null

/**
 * Черновик множественного выбора (`"а; б"`) превращаем обратно
 * в список отмеченных вариантов. Для остальных типов — пусто.
 */
fun SurveyQuestionDto.selectedOptionsIn(answer: String?): List<String> =
    when (val input = answerInput()) {
        is AnswerInput.MultipleChoice -> answer
            ?.split(MULTIPLE_ANSWER_SEPARATOR)
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it in input.options }
            ?: emptyList()

        else -> emptyList()
    }

/**
 * Черновики прохождения, приведённые к текущему определению вопросов.
 *
 * Черновик живёт в локальной базе между запусками приложения, а
 * определение опроса может за это время обновиться (новая версия
 * шаблона, другие подписи вариантов). Ответ прежней версии нельзя ни
 * показать на экране, ни отправить: в вопросе такой подписи уже нет.
 * Поэтому при открытии прохождения черновики приводятся тем же
 * маппингом, что и живые ответы ([answerFrom]):
 *  • подпись, которой нет среди вариантов, ответом не считается —
 *    вопрос будет задан заново;
 *  • множественный выбор остаётся только теми вариантами, которые есть
 *    в вопросе, и склеивается в порядке вариантов;
 *  • число нормализуется («12,5» → «12.5»);
 *  • черновики чужих вопросов (идентификатора нет в прохождении)
 *    отбрасываются: иначе ответ уехал бы на сервер «под чужим
 *    вопросом» либо потерялся бы при завершении молча.
 *
 * Функция чистая — проверяется JVM-тестами.
 */
fun List<SurveyQuestionDto>.normalizedDrafts(
    drafts: Map<String, String>
): Map<String, String> {

    if (drafts.isEmpty()) return drafts

    val byId = associateBy { it.surveyInstanceQuestionId }

    val normalized = LinkedHashMap<String, String>(drafts.size)

    drafts.forEach { (questionId, stored) ->

        val question = byId[questionId] ?: return@forEach

        val answer = question.answerFrom(
            selectedAnswer = question.answerFieldValue(stored) ?: stored,
            selectedOptions = question.selectedOptionsIn(stored)
        ) ?: return@forEach

        normalized[questionId] = answer
    }

    return normalized
}

/**
 * Значение для строки ввода/выбора: у множественного выбора его
 * хранит список отмеченных вариантов, а не одиночная строка.
 *
 * У одиночного выбора возвращается **подпись из списка вариантов**:
 * черновик, сохранённый для прежней версии вопроса, не подсвечивает
 * пустоту и не считается готовым ответом. Это же значение читает
 * маршрутизация ([com.example.healthdiary.feature.survey.domain.SurveyRouter])
 * при продолжении прерванного прохождения.
 */
fun SurveyQuestionDto.answerFieldValue(answer: String?): String? =
    when (val input = answerInput()) {
        is AnswerInput.MultipleChoice -> null

        is AnswerInput.SingleChoice -> canonicalChoice(input.options, answer)

        is AnswerInput.Scale -> input.canonicalAnswer(answer)

        AnswerInput.Text, AnswerInput.Number -> answer
    }
