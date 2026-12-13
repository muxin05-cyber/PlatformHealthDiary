package com.example.healthdiary.feature.helper.domain

/**
 * Разбор, который вернул Советчик, разложенный по смыслу.
 *
 * Модель отвечает обычным текстом (часто с markdown-разметкой и
 * списками). Показывать такой текст «просто пузырём» на экране
 * телефона неудобно: в ответе на готовый запрос бывает 5–8 пунктов,
 * и в узком пузыре они превращаются в серую стену.
 *
 * Здесь текст разбирается на заголовок, абзацы, разделы со списками
 * и одну ключевую рекомендацию — из этого уже строится карточка
 * разбора (см. `AdviceCard`), как на макете «Дизайн мобильного
 * приложения»: подпись, заголовок, текст и выделенная плашка
 * с рекомендацией.
 *
 * Встроенная разметка (`**жирный**`, `__подчёркнутый__`, `*курсив*`)
 * НЕ срезается: она передаётся в текст блоков как есть, а экран
 * рисует её через [AdviceInline]. Так акценты модели доходят до
 * пользователя, а не превращаются в текст со звёздочками.
 *
 * Разбор ничего не «додумывает»: если текст не похож на разбор
 * (короткая реплика, служебное сообщение «Функции Советчика…»),
 * [AdviceParser] возвращает `null`, и сообщение остаётся обычным
 * пузырём чата.
 */
data class AdviceDocument(
    /** Надпись над заголовком: «Оценка вашего состояния» и т. п. */
    val kicker: String,
    /** Заголовок-совет, если модель его дала. */
    val title: String?,
    val blocks: List<AdviceBlock>,
    /** Выделенная рекомендация (если в ответе есть «Рекомендация: …»). */
    val callout: AdviceCallout?
)

/** Блок разбора: абзац, подзаголовок, список, цитата или код. */
sealed interface AdviceBlock {

    data class Paragraph(val text: String) : AdviceBlock

    data class Heading(val text: String) : AdviceBlock

    /**
     * Список пунктов.
     *
     * @param numbered список был нумерованным (`1.`, `2)`) — экран
     *        рисует номера, а не точки. Раньше маркер просто срезался,
     *        и «1. Спать 7–8 часов» превращалось в безымянный пункт:
     *        порядок шагов терялся, хотя модель его задала.
     */
    data class Bullets(
        val items: List<String>,
        val numbered: Boolean = false
    ) : AdviceBlock

    /**
     * Цитата (`> …`) — модель так выделяет мысль или предупреждение.
     * Раньше маркер `>` срезался, и цитата становилась обычным абзацем:
     * по тексту нельзя было понять, что это отдельная реплика.
     */
    data class Quote(val lines: List<String>) : AdviceBlock

    /**
     * Блок кода или моноширинный фрагмент (```` ``` ````).
     * В ответах Советчика это чаще всего показатели с единицами
     * измерения или список команд — их нельзя переносить как прозу.
     */
    data class Code(val text: String) : AdviceBlock
}

/** Выделенная рекомендация: короткая подпись и сам совет. */
data class AdviceCallout(
    val label: String,
    val text: String
)

/**
 * Разбор ответа Советчика на блоки.
 *
 * Правила намеренно простые и предсказуемые — это не полноценный
 * markdown-парсер:
 *  • пустая строка делит ответ на блоки;
 *  • строки `# Заголовок`, `**Заголовок**`, `__Заголовок__` и строка,
 *    заканчивающаяся двоеточием (не длиннее 70 символов), становятся
 *    подзаголовком;
 *  • строки, начинающиеся с «-», «•», «—», «*», собираются в список
 *    (маркер срезается, текст пункта сохраняется); нумерованные
 *    пункты («1.», «2)») — в список с номерами;
 *  • строки с «>» собираются в цитату, а ` ``` ` — в блок кода
 *    (внутри кода разметка не разбирается);
 *  • первый короткий абзац (или подзаголовок) без точки в конце —
 *    заголовок карточки;
 *  • блок, начинающийся с «Рекомендация», «Совет», «Важно» или
 *    «Обратите внимание», выносится в плашку-выделение;
 *  • встроенные выделения (`**`, `__`, `*`, обратные кавычки)
 *    сохраняются для отрисовки ([AdviceInline]), а структурные
 *    маркеры (`#`, `>`) убираются.
 */
object AdviceParser {

    /** С какого размера ответ считается разбором, а не репликой. */
    private const val MIN_STRUCTURED_LENGTH = 180

    /** Максимальная длина строки-заголовка. */
    private const val MAX_TITLE_LENGTH = 80

    /** Максимальная длина подзаголовка с двоеточием. */
    private const val MAX_HEADING_LENGTH = 70

    /**
     * С какой длины строка с двоеточием ещё считается подзаголовком,
     * а не обычной фразой. 48 символов — примерно «Обратите внимание
     * на следующее:»; длинная строка с двоеточием — это предложение,
     * которое просто кончилось двоеточием, и делать из него заголовок
     * нельзя (иначе абзац разваливался на заголовок и хвост).
     */
    private const val MAX_COLON_HEADING_LENGTH = 48

    /** Маркер пункта списка в начале строки: «- », «• ». */
    private val bulletPrefix =
        Regex("^\\s*(?:[-–—•*·▪])\\s+")

    /** Нумерованный пункт: «1. », «2) ». Номер рисуется отдельно. */
    private val orderedPrefix = Regex("^\\s*(\\d{1,2})[.)]\\s+")

    /** Заголовок markdown: «#», «##», … с пробелом или без. */
    private val headingPrefix = Regex("^#{1,6}\\s*")

    /** Ограждение блока кода: ``` или ```язык. */
    private val codeFence = Regex("^\\s*```")

    /** Цитата markdown: маркер «>» в начале строки. */
    private val quotePrefix = Regex("^>+\\s*")

    /** Горизонтальная линия: «---», «***», «___». */
    private val horizontalRule = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$")

    /** Строка целиком в «жирном»: модель часто так пишет подзаголовки. */
    private val boldLine = Regex("^\\*\\*(.+?)\\*\\*$|^__(.+?)__$")

    /**
     * Начало рекомендации. Допускает markdown-выделение вокруг слова:
     * `**Рекомендация:** …` — частый формат ответа модели.
     */
    private val recommendationPrefix = Regex(
        "^\\s*(?:\\*\\*|__)?\\s*" +
                "(Рекомендаци[а-яё]*|Рекомендуется|Рекомендую|Совет|" +
                "Важно|Обратите внимание)\\s*[:—–-]\\s*" +
                "(?:\\*\\*|__)?\\s*",
        RegexOption.IGNORE_CASE
    )

    /**
     * Разбирает ответ.
     *
     * @param kicker подпись над карточкой. Готовые запросы передают
     *        своё название (см. `HelperPreset.kicker`); `null` —
     *        подпись выбирается по форме ответа.
     * @return разбор или `null`, если ответ — короткая реплика,
     *         служебное сообщение или просто одна фраза.
     */
    fun parse(raw: String, kicker: String? = null): AdviceDocument? {

        val normalized = clean(raw)

        if (normalized.isBlank()) return null

        val blocks = splitIntoBlocks(normalized)

        if (blocks.isEmpty()) return null

        val structured = blocks.size > 1 ||
                blocks.any { it is AdviceBlock.Bullets } ||
                AdviceInline.plain(normalized).length >= MIN_STRUCTURED_LENGTH

        if (!structured) return null

        val withoutCallout = extractCallout(blocks)

        val remaining = withoutCallout.first.toMutableList()

        val title = takeTitle(remaining)

        return AdviceDocument(
            kicker = kicker?.trim()?.takeIf { it.isNotEmpty() }
                ?: kickerFor(
                    hasLists = withoutCallout.first.any {
                        it is AdviceBlock.Bullets
                    },
                    hasCallout = withoutCallout.second != null
                ),
            title = title,
            blocks = remaining,
            callout = withoutCallout.second
        )
    }

    /**
     * Разбор «как есть»: любой ответ модели превращается в блоки, даже
     * короткий.
     *
     * Нужен пузырю чата. [parse] отвечает «это разбор или реплика» и
     * возвращает `null` для короткого текста — такой текст рисуется
     * обычным `Text`, и markdown-разметка (`**`, `###`, `>`) оставалась
     * в нём сырым текстом. Здесь структура извлекается всегда, а экран
     * решает, показывать её карточкой или компактным телом пузыря.
     *
     * Заголовок карточки не вырезается: у пузыря нет шапки, и первая
     * строка должна остаться на месте.
     */
    fun parseLoose(raw: String): AdviceDocument? {

        val normalized = clean(raw)

        if (normalized.isBlank()) return null

        val blocks = splitIntoBlocks(normalized)

        if (blocks.isEmpty()) return null

        val withoutCallout = extractCallout(blocks)

        return AdviceDocument(
            kicker = "Советчик",
            title = null,
            blocks = withoutCallout.first,
            callout = withoutCallout.second
        )
    }

    /**
     * Приводит текст к строкам: единые переводы строк, без хвостовых
     * пробелов и структурных маркеров. Встроенная разметка остаётся.
     */
    private fun clean(raw: String): String =
        raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .joinToString("\n") { line ->
                line.trimEnd()
            }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    /** Строка ответа с уже распознанной ролью. */
    private data class SourceLine(
        val text: String,
        val kind: Kind
    ) {
        /**
         * [COLON] — строка, кончающаяся двоеточием. Станет заголовком,
         * только если стоит первой в группе и похожа на подзаголовок;
         * иначе это обычная фраза (см. [blocksOf]).
         *
         * [ORDERED] — пункт нумерованного списка: маркер срезан, номер
         * восстанавливается при отрисовке по порядку пунктов.
         *
         * [QUOTE] — цитата: маркер `>` срезан, строки идут отдельным
         * блоком.
         */
        enum class Kind { BULLET, ORDERED, QUOTE, HEADING, COLON, TEXT }
    }

    /**
     * Делит ответ на блоки.
     *
     * Пустая строка разделяет группы строк, а группа разбирается в
     * блоки ([blocksOf]). Огороженный код (` ``` `) собирается как есть:
     * внутри него markdown-разметка не разбирается — иначе показатели
     * с подчёркиваниями превращались бы в «курсив».
     */
    private fun splitIntoBlocks(text: String): List<AdviceBlock> {

        val result = mutableListOf<AdviceBlock>()

        val group = mutableListOf<SourceLine>()
        val code = mutableListOf<String>()

        var inCode = false

        fun flushGroup() {
            if (group.isNotEmpty()) {
                result += blocksOf(group.toList())
                group.clear()
            }
        }

        fun flushCode() {
            if (code.isNotEmpty()) {
                result += AdviceBlock.Code(code.joinToString("\n").trimEnd())
                code.clear()
            }
        }

        text.lines().forEach { rawLine ->

            if (codeFence.containsMatchIn(rawLine)) {

                if (inCode) {
                    flushCode()
                    inCode = false
                } else {
                    flushGroup()
                    inCode = true
                }

                return@forEach
            }

            if (inCode) {
                code += rawLine.trimEnd()
                return@forEach
            }

            if (rawLine.isBlank()) {
                flushGroup()
            } else {
                sourceLine(rawLine)?.let { group += it }
            }
        }

        /* Незакрытое ограждение: блок всё равно показываем как код. */
        flushCode()

        flushGroup()

        return result
    }

    /**
     * Разбирает одну строку. `null` — пустая строка или
     * горизонтальная линия: разделитель, а не содержимое.
     */
    private fun sourceLine(line: String): SourceLine? {

        var text = line.trim()

        if (text.isEmpty()) return null
        if (horizontalRule.matches(text)) return null

        /*
         * Цитата: строка уходит в отдельный блок. Маркер срезаем, но
         * содержимое дальше не разбираем на заголовки/пункты — это
         * чужой текст внутри цитаты.
         */
        if (quotePrefix.containsMatchIn(text)) {
            return SourceLine(
                text = text.replaceFirst(quotePrefix, "").trim(),
                kind = SourceLine.Kind.QUOTE
            )
        }

        headingPrefix.find(text)?.let { match ->
            return SourceLine(
                text = text.removeRange(match.range).trim(),
                kind = SourceLine.Kind.HEADING
            )
        }

        boldLine.find(text)?.let { match ->
            val inner = match.groupValues
                .drop(1)
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
                .trim()

            /*
             * Целиком жирная строка — заголовок, только если она
             * короткая и не предложение. «**Это не диагноз.**»
             * внутри абзаца — акцент, а не раздел: оставляем строку
             * текстом, чтобы жирный отрисовался встроенно.
             */
            val looksLikeHeading = inner.length <= MAX_COLON_HEADING_LENGTH &&
                    !inner.endsWith(".") &&
                    !inner.endsWith("!") &&
                    !inner.endsWith("?")

            if (inner.isNotEmpty() && looksLikeHeading) {
                return SourceLine(
                    text = inner.removeSuffix(":").trim(),
                    kind = SourceLine.Kind.HEADING
                )
            }
        }

        orderedPrefix.find(text)?.let { match ->
            return SourceLine(
                text = text.removeRange(match.range).trim(),
                kind = SourceLine.Kind.ORDERED
            )
        }

        if (bulletPrefix.containsMatchIn(text)) {
            return SourceLine(
                text = text.replaceFirst(bulletPrefix, "").trim(),
                kind = SourceLine.Kind.BULLET
            )
        }

        if (isHeading(text)) {
            return SourceLine(
                text = text.trimEnd().removeSuffix(":").trim(),
                kind = SourceLine.Kind.COLON
            )
        }

        return SourceLine(text = text, kind = SourceLine.Kind.TEXT)
    }

    /**
     * Собирает блоки из строк одной группы: подряд идущие обычные
     * строки — один абзац, подряд идущие пункты — один список,
     * подряд идущие цитаты — одна цитата.
     */
    private fun blocksOf(lines: List<SourceLine>): List<AdviceBlock> {

        val result = mutableListOf<AdviceBlock>()

        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                result += AdviceBlock.Paragraph(
                    paragraph.joinToString(separator = " ")
                )
                paragraph.clear()
            }
        }

        var index = 0

        while (index < lines.size) {

            val line = lines[index]

            when (line.kind) {

                SourceLine.Kind.HEADING -> {
                    flushParagraph()
                    result += AdviceBlock.Heading(line.text)
                    index++
                }

                SourceLine.Kind.COLON -> {

                    /*
                     * Строка с двоеточием — заголовок, только если она
                     * открывает группу и действительно похожа на
                     * подзаголовок: короткая или перед списком. Иначе
                     * это обычное предложение, и резать по нему абзац
                     * нельзя — текст разваливался бы на «заголовок»
                     * и безымянный хвост.
                     */
                    val startsGroup = index == 0
                    val followedByBullets = lines
                        .drop(index + 1)
                        .all { it.kind == SourceLine.Kind.BULLET }
                    val shortEnough =
                        line.text.length <= MAX_COLON_HEADING_LENGTH

                    val becomesHeading = startsGroup &&
                            (lines.size == 1 || shortEnough || followedByBullets)

                    if (becomesHeading) {
                        flushParagraph()
                        result += AdviceBlock.Heading(line.text)
                    } else {
                        paragraph += "${line.text}:"
                    }

                    index++
                }

                SourceLine.Kind.BULLET,
                SourceLine.Kind.ORDERED -> {

                    flushParagraph()

                    val numbered = line.kind == SourceLine.Kind.ORDERED

                    val items = mutableListOf<String>()

                    var cursor = index

                    while (
                        cursor < lines.size &&
                        (
                                lines[cursor].kind == SourceLine.Kind.BULLET ||
                                        lines[cursor].kind == SourceLine.Kind.ORDERED
                                )
                    ) {
                        items += lines[cursor].text
                        cursor++
                    }

                    result += AdviceBlock.Bullets(
                        items = items,
                        numbered = numbered
                    )

                    index = cursor
                }

                SourceLine.Kind.QUOTE -> {

                    flushParagraph()

                    val quoted = mutableListOf<String>()

                    var cursor = index

                    while (
                        cursor < lines.size &&
                        lines[cursor].kind == SourceLine.Kind.QUOTE
                    ) {
                        quoted += lines[cursor].text
                        cursor++
                    }

                    result += AdviceBlock.Quote(quoted)

                    index = cursor
                }

                SourceLine.Kind.TEXT -> {
                    paragraph += line.text
                    index++
                }
            }
        }

        flushParagraph()

        return result
    }

    private fun isHeading(line: String): Boolean =
        line.endsWith(":") &&
                line.length <= MAX_HEADING_LENGTH &&
                !bulletPrefix.containsMatchIn(line)

    /**
     * Выносит рекомендацию в отдельную плашку.
     *
     * Ищем только одну — первую: несколько «рекомендаций» подряд
     * снова превратились бы в список, а смысл плашки — один главный
     * вывод.
     */
    private fun extractCallout(
        blocks: List<AdviceBlock>
    ): Pair<List<AdviceBlock>, AdviceCallout?> {

        blocks.forEachIndexed { index, block ->

            when (block) {

                is AdviceBlock.Paragraph -> {

                    val match = recommendationPrefix.find(block.text)
                        ?: return@forEachIndexed

                    val text = block.text.removeRange(match.range).trim()

                    if (AdviceInline.plain(text).length < 3) {
                        return@forEachIndexed
                    }

                    return blocks.without(index) to AdviceCallout(
                        label = labelFor(match.groupValues[1]),
                        text = text
                    )
                }

                is AdviceBlock.Bullets -> {

                    block.items.forEachIndexed { itemIndex, item ->

                        val match = recommendationPrefix.find(item)
                            ?: return@forEachIndexed

                        val text = item.removeRange(match.range).trim()

                        if (AdviceInline.plain(text).length < 3) {
                            return@forEachIndexed
                        }

                        val items = block.items.toMutableList()
                        items.removeAt(itemIndex)

                        val newBlocks = blocks.toMutableList()

                        if (items.isEmpty()) {
                            newBlocks.removeAt(index)
                        } else {
                            newBlocks[index] = AdviceBlock.Bullets(items)
                        }

                        return newBlocks to AdviceCallout(
                            label = labelFor(match.groupValues[1]),
                            text = text
                        )
                    }
                }

                is AdviceBlock.Heading -> Unit

                /*
                 * Цитата и код рекомендацией не считаются: плашка
                 * «Рекомендация» — короткий вывод модели, а не
                 * выделенный ею текст.
                 */
                is AdviceBlock.Quote,
                is AdviceBlock.Code -> Unit
            }
        }

        return blocks to null
    }

    /** «Рекомендуем…» → «Рекомендация», «Важно:» → «Важно». */
    private fun labelFor(matched: String): String {

        val lower = matched.trim().lowercase()

        return when {
            lower.startsWith("рекоменд") -> "Рекомендация"
            lower.startsWith("важно") -> "Важно"
            lower.startsWith("обратите") -> "Обратите внимание"
            lower.startsWith("совет") -> "Совет"
            else -> "Совет"
        }
    }

    /**
     * Забирает заголовок карточки, если первый блок на него похож:
     * короткий абзац или подзаголовок без точки в конце.
     */
    private fun takeTitle(blocks: MutableList<AdviceBlock>): String? {

        val first = blocks.firstOrNull() ?: return null

        val candidate = when (first) {
            is AdviceBlock.Paragraph -> first.text
            is AdviceBlock.Heading -> first.text
            is AdviceBlock.Bullets -> return null
            /* Цитата и код заголовком карточки не становятся. */
            is AdviceBlock.Quote -> return null
            is AdviceBlock.Code -> return null
        }.trim()

        val looksLikeTitle = candidate.length <= MAX_TITLE_LENGTH &&
                !candidate.endsWith(".") &&
                !candidate.endsWith("!") &&
                !candidate.endsWith("?")

        if (!looksLikeTitle) return null

        blocks.removeAt(0)

        return candidate
    }

    private fun kickerFor(
        hasLists: Boolean,
        hasCallout: Boolean
    ): String = when {
        hasLists -> "Разбор для вашего здоровья"
        hasCallout -> "Небольшой совет для вашего здоровья"
        else -> "Советчик"
    }
}

private fun <T> List<T>.without(index: Int): List<T> =
    filterIndexed { i, _ -> i != index }
