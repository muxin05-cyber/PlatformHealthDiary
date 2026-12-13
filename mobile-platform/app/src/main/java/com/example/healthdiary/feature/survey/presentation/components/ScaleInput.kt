package com.example.healthdiary.feature.survey.presentation.components

import kotlin.math.abs

/**
 * Геометрия, подписи и разбор ответа для шкалы [AnswerInput.Scale].
 *
 * Модель ответа остаётся строковой: ответом служит **подпись**
 * выбранного варианта ([AnswerInput.Scale.labels]), как у
 * [AnswerInput.SingleChoice]. Здесь только чистые функции, которые
 * нужны экрану и JVM-тестам:
 *  • где стоит точка на дорожке (0…1);
 *  • какая точка ближе к месту тапа (по дорожке и по значению);
 *  • что написать над шкалой («4 из 7») и под точками;
 *  • как озвучить значение для TalkBack.
 *
 * Ни Compose, ни Android здесь нет — функции проверяются обычными
 * JVM-тестами, а композабл (`ScaleAnswer`) только рисует то, что они
 * вернули. Поэтому «выбор точки» и «подпись ответа» нельзя развести:
 * и экран, и тесты считают одно и то же.
 */

/** Сколько точек шкала вмещает по ширине без прокрутки (390 dp). */
internal const val SCALE_FIT_POINTS = 7

/** Шаг точек в режиме прокрутки: не меньше 40 dp на палец. */
internal const val SCALE_SCROLL_STEP_DP = 44

/**
 * Число из подписи варианта: «7» и «12,5» — числа, «Совсем нет» — нет.
 *
 * Запятую приводим к точке так же, как числовое поле ответа: подпись
 * могла прийти из русской локали.
 */
internal fun scaleNumberOrNull(label: String): Double? =
    label.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

/**
 * Шкала из готовых вариантов вопроса.
 *
 * Если подписи — возрастающие числа («1»…«7»), шкала числовая:
 * [AnswerInput.Scale.min]/[AnswerInput.Scale.max]/[AnswerInput.Scale.step]
 * берутся из самих подписей, а точки стоят по значениям (шкала «0, 10,
 * 20, 30» нарисована с равными промежутками по значению).
 *
 * Иначе (слова Лайкерта) шкала текстовая: `min = 1`, `max = N`,
 * `step = 1` — это номера точек, а не значения. Порядок подписей
 * задаёт сервер (конструктор), поэтому пересортировки здесь нет.
 */
fun scaleOf(options: List<String>): AnswerInput.Scale {

    val numbers = options.map { scaleNumberOrNull(it) }

    val increasing = numbers.size > 1 &&
            numbers.all { it != null } &&
            numbers.zipWithNext().all { (previous, next) ->
                previous != null && next != null && next > previous
            }

    if (!increasing) {
        return AnswerInput.Scale(
            min = 1.0,
            max = options.size.toDouble(),
            step = 1.0,
            labels = options
        )
    }

    val values = numbers.map { it ?: 0.0 }

    return AnswerInput.Scale(
        min = values.first(),
        max = values.last(),
        step = values.zipWithNext().minOf { (previous, next) -> next - previous },
        labels = options
    )
}

/** Сколько точек у шкалы (варианты — это и есть точки). */
fun AnswerInput.Scale.pointCount(): Int = labels.size

/**
 * Подписи — числа (под точками можно печатать числа).
 *
 * Возрастание здесь не проверяется: у шкалы, пришедшей с сервера,
 * порядок задан. Для геометрии есть отдельный признак [numeric].
 */
val AnswerInput.Scale.allNumeric: Boolean
    get() = labels.isNotEmpty() && labels.all { scaleNumberOrNull(it) != null }

/**
 * Подписи — **возрастающие** числа: точки стоят по значениям, а над
 * шкалой можно написать «4 из 7». У словесной шкалы Лайкерта — `false`.
 */
val AnswerInput.Scale.numeric: Boolean
    get() {
        val values = labels.map { scaleNumberOrNull(it) }
        if (values.size < 2 || values.any { it == null }) return false

        return values.zipWithNext().all { (previous, next) ->
            previous != null && next != null && next > previous
        }
    }

/**
 * Шкала «1…N»: значение точки совпадает с её номером. Только у такой
 * шкалы «4 из 7» читается однозначно.
 */
val AnswerInput.Scale.oneBased: Boolean
    get() = numeric && min == 1.0 && step == 1.0 && labels.size == max.toInt()

/**
 * Числовое значение точки. У словесной шкалы значения нет — `null`.
 */
fun AnswerInput.Scale.numberAt(index: Int): Double? =
    labels.getOrNull(index)?.let { scaleNumberOrNull(it) }

/**
 * Место точки на дорожке: 0 — левый край, 1 — правый.
 *
 * Числовая шкала раскладывается по значениям, словесная — по номерам
 * подписей: слова нельзя сравнить, но их порядок задан.
 */
fun AnswerInput.Scale.positionAt(index: Int): Float {

    val count = labels.size

    if (count <= 1) return 0f

    if (numeric) {
        val span = max - min
        val value = numberAt(index) ?: return 0f

        if (span > 0.0) {
            return ((value - min) / span).toFloat().coerceIn(0f, 1f)
        }
    }

    return (index.toFloat() / (count - 1)).coerceIn(0f, 1f)
}

/** Ближайшая к положению [fraction] точка. Тап по дорожке — «ближайшее». */
fun AnswerInput.Scale.indexAt(fraction: Float): Int {

    val count = labels.size

    if (count <= 1) return 0

    val position = fraction.coerceIn(0f, 1f)

    var best = 0
    var bestDistance = Float.MAX_VALUE

    for (index in 0 until count) {
        val distance = abs(positionAt(index) - position)

        if (distance < bestDistance) {
            bestDistance = distance
            best = index
        }
    }

    return best
}

/**
 * Точка под координатой тапа [x] на дорожке шириной [width].
 *
 * Центр i-й точки — `width · (i + 0.5) / count` (ячейка на точку, как
 * в раскладке `ScaleAnswer`), поэтому между точками тап не «проваляется»:
 * ближайшая определяется по всей ширине, а не только по самой точке.
 */
fun AnswerInput.Scale.indexAtX(x: Float, width: Float): Int {

    val count = labels.size

    if (count <= 1 || width <= 0f) return 0

    val cell = width / count
    val usable = width - cell

    if (usable <= 0f) return 0

    val fraction = ((x - cell / 2f) / usable).coerceIn(0f, 1f)

    return indexAt(fraction)
}

/**
 * Точка, ближайшая к числовому [value] — для TalkBack: он меняет
 * значение шкалы «ползунком» на шаг, а не тапом по координате.
 *
 * У словесной шкалы [value] — номер точки (1…N).
 */
fun AnswerInput.Scale.indexAtValue(value: Float): Int {

    val count = labels.size

    if (count <= 1) return 0

    if (!numeric) {
        val span = (max - min).toFloat()

        return if (span > 0f) {
            indexAt(((value - min.toFloat()) / span).coerceIn(0f, 1f))
        } else {
            0
        }
    }

    var best = 0
    var bestDistance = Double.MAX_VALUE

    for (index in 0 until count) {
        val number = numberAt(index) ?: continue
        val distance = abs(number - value.toDouble())

        if (distance < bestDistance) {
            bestDistance = distance
            best = index
        }
    }

    return best
}

/**
 * Индекс подписи ответа или `null`.
 *
 * Сначала точное совпадение (так ответ и сохраняется). Затем — по
 * числу: черновик прежних версий мог быть записан числовым полем
 * («4.0», « 4 ») или прийти из очереди отправки, где число
 * нормализовано. Подпись, которой на шкале уже нет, ответом не
 * считается — вопрос будет задан заново.
 */
fun AnswerInput.Scale.indexOf(answer: String?): Int? {

    val value = answer?.trim()?.takeIf { it.isNotEmpty() } ?: return null

    labels.indexOf(value).takeIf { it >= 0 }?.let { return it }

    val number = scaleNumberOrNull(value) ?: return null

    return labels
        .indexOfFirst { scaleNumberOrNull(it) == number }
        .takeIf { it >= 0 }
}

/** Подпись варианта — она же строка ответа. */
fun AnswerInput.Scale.canonicalAnswer(answer: String?): String? =
    indexOf(answer)?.let { labels[it] }

/**
 * Надпись над шкалой с выбранным значением.
 *
 * Числовая шкала «1…7» — «4 из 7». Словесная — ««Скорее да» · 4 из 5»:
 * слова важнее номера, поэтому сначала подпись, потом место.
 */
fun AnswerInput.Scale.selectionText(index: Int): String {

    val label = labels.getOrNull(index) ?: return ""

    return when {
        oneBased -> "$label из ${labels.size}"
        numeric -> "$label · ${formatScaleNumber(min)}–${formatScaleNumber(max)}"
        else -> "«$label» · ${index + 1} из ${labels.size}"
    }
}

/**
 * Подпись под точкой: у числовой шкалы — число, у словесной — `null`
 * (слова под всеми точками не помещаются; крайние рисуются отдельно,
 * см. [edgeLabels]).
 */
fun AnswerInput.Scale.tickLabel(index: Int): String? =
    if (allNumeric) labels.getOrNull(index) else null

/** Подписи крайних точек — их видно и у словесной шкалы. */
fun AnswerInput.Scale.edgeLabels(): Pair<String, String> =
    labels.firstOrNull().orEmpty() to labels.lastOrNull().orEmpty()

/**
 * Числовое положение точки для семантики ползунка: значение числовой
 * шкалы, номер точки — у словесной. Всегда внутри `min..max`, иначе
 * [androidx.compose.ui.semantics.ProgressBarRangeInfo] не соберётся.
 */
fun AnswerInput.Scale.accessibilityValueAt(index: Int): Float =
    numberAt(index)?.toFloat() ?: (index + 1).toFloat()

/**
 * Озвучка выбранного значения для TalkBack: «4 из 7» у числовой шкалы,
 * «Скорее да, 4 из 5» у словесной.
 */
fun AnswerInput.Scale.accessibilityDescription(index: Int): String {

    val label = labels.getOrNull(index) ?: return ""

    return when {
        oneBased -> "$label из ${labels.size}"
        numeric -> "$label, шкала от ${formatScaleNumber(min)} до ${formatScaleNumber(max)}"
        else -> "$label, ${index + 1} из ${labels.size}"
    }
}

/** Озвучка самой шкалы (заголовок узла для TalkBack). */
fun AnswerInput.Scale.accessibilityLabel(): String =
    if (numeric) {
        "Шкала от ${formatScaleNumber(min)} до ${formatScaleNumber(max)}"
    } else {
        "Шкала из ${labels.size} значений"
    }

/**
 * Число шагов между крайними точками для семантики ползунка: «1…7» —
 * 5 промежуточных значений. У шкалы с неединичным шагом ползунок
 * непрерывный (0) — TalkBack всё равно попадёт в ближайшую точку.
 */
fun AnswerInput.Scale.sliderSteps(): Int =
    if (oneBased) (labels.size - 2).coerceAtLeast(0) else 0

/** `1.0` → «1», `2.5` → «2,5»: без хвоста `.0` в подписях шкалы. */
private fun formatScaleNumber(value: Double): String =
    if (value % 1.0 == 0.0) {
        value.toLong().toString()
    } else {
        value.toString().replace('.', ',')
    }
