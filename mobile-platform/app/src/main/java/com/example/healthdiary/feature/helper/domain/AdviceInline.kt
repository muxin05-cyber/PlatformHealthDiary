package com.example.healthdiary.feature.helper.domain

/**
 * Вид выделения фрагмента текста в ответе Советчика.
 *
 * Модель отвечает markdown-подобной разметкой, но markdown-рендера
 * в приложении нет. Разбирать разметку «в текст» нельзя: тогда
 * акценты теряются, а ответ превращается в серую стену. Здесь
 * разметка переводится в плоский список фрагментов, который экран
 * рисует разными стилями (жирный, подчёркнутый, курсив, код).
 */
enum class AdviceEmphasis {
    NONE,
    BOLD,
    UNDERLINE,
    ITALIC,
    CODE
}

/** Фрагмент текста с одним видом выделения. */
data class AdviceSpan(
    val text: String,
    val emphasis: AdviceEmphasis = AdviceEmphasis.NONE
)

/**
 * Разбор встроенной разметки ответа.
 *
 * Поддерживается минимум, который реально пишет модель:
 *  - `**текст**` — жирный;
 *  - `__текст__` — подчёркнутый (в ответах это акцент на важном);
 *  - `*текст*` — курсив;
 *  - `` `текст` `` — моноширинный фрагмент.
 *
 * Вложенные выделения не поддерживаются намеренно: ответ — это
 * медицинский текст, а не документ, и лишние правила разбора дают
 * больше ошибок, чем пользы. Непарные маркеры остаются обычным
 * текстом — звёздочка в середине фразы не должна «съедать» весь
 * остаток абзаца.
 *
 * Функция чистая (только строки), поэтому проверяется JVM-тестом.
 */
object AdviceInline {

    /*
     * Порядок веток важен: `**жирный**` должен разбираться раньше
     * одиночной звёздочки, иначе `*` из пары открыл бы курсив.
     * Курсив дополнительно запрещает соседние звёздочки и пробелы
     * у границ — иначе список «* пункт» (маркер уже срезан парсером
     * блоков) или «2 * 3» ломали бы разметку.
     */
    private val token = Regex(
        "\\*\\*(.+?)\\*\\*" +
                "|__(.+?)__" +
                "|`([^`]+)`" +
                "|(?<!\\*)\\*(?!\\*)(?!\\s)(.+?)(?<!\\s)\\*(?!\\*)"
    )

    /**
     * Остатки разметки, которые не образовали пары.
     *
     * Модель ошибается: ставит `**` без закрывающей пары, пишет `###`
     * посреди строки, ставит зачёркивание `~~`, которое мы не
     * поддерживаем. Раньше такие маркеры попадали в текст как есть —
     * человек читал «**важно**» и «### Итог». Здесь они убираются.
     *
     * Одиночная звёздочка **не трогается**: «5 * 3 = 15» — это
     * умножение, а не разметка. То же про одиночные «_», «#» и
     * «~»: они остаются текстом.
     */
    private val strayMarkers = Regex("\\*{2,}|_{2,}|#{2,}|~{2,}|`")

    /**
     * Разбирает строку на фрагменты. Пустая строка даёт пустой список;
     * строка без разметки — один фрагмент без выделения.
     */
    fun parse(text: String): List<AdviceSpan> {

        if (text.isEmpty()) return emptyList()

        val spans = mutableListOf<AdviceSpan>()

        var consumed = 0

        token.findAll(text).forEach { match ->

            if (match.range.first > consumed) {
                spans += AdviceSpan(
                    cleanStray(text.substring(consumed, match.range.first))
                )
            }

            val groups = match.groupValues

            val emphasis = when {
                groups[1].isNotEmpty() -> AdviceEmphasis.BOLD
                groups[2].isNotEmpty() -> AdviceEmphasis.UNDERLINE
                groups[3].isNotEmpty() -> AdviceEmphasis.CODE
                else -> AdviceEmphasis.ITALIC
            }

            val content = groups.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()

            if (content.isNotEmpty()) {
                spans += AdviceSpan(
                    // Внутри разметки маркеры тоже могут быть лишними.
                    text = cleanStray(content).ifEmpty { content },
                    emphasis = emphasis
                )
            }

            consumed = match.range.last + 1
        }

        if (consumed < text.length) {
            spans += AdviceSpan(
                cleanStray(text.substring(consumed))
            )
        }

        return spans.filter { it.text.isNotEmpty() }
    }

    /**
     * Текст без маркеров разметки — для поиска и длины.
     *
     * `trim()` обязателен: после снятия маркера в начале строки
     * (`### Итог`) в тексте остаётся ведущий пробел, и длина для
     * решения «это разбор или реплика» считалась бы с ним, а поиск по
     * началу строки не находил бы слово.
     */
    fun plain(text: String): String =
        parse(text).joinToString(separator = "") { it.text }.trim()

    private fun cleanStray(text: String): String =
        strayMarkers.replace(text, "")
}
