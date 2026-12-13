package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Разбор JSON-ответа модели: markdown-обёртка, текст вокруг, не JSON, списки,
 * JSON строкой, сбалансированные скобки внутри значений и очистка текста от
 * служебных символов.
 *
 * <p>Модель не обязана отвечать чистым JSON, а сервис не обязан падать из-за
 * формы ответа — поэтому проверяются и удачные, и «грязные» варианты.
 */
class LlmJsonTest {

    @Test
    void parsesPlainObject() {
        JsonNode node = LlmJson.object("{\"topic\":\"health\",\"answer\":\"ok\"}");

        assertEquals("health", LlmJson.text(node, "topic"));
        assertEquals("ok", LlmJson.text(node, "answer"));
    }

    @Test
    void parsesObjectInMarkdownFence() {
        JsonNode node = LlmJson.object("```json\n{\"summary\":\"текст\"}\n```");

        assertEquals("текст", LlmJson.text(node, "summary"));
    }

    @Test
    void parsesObjectSurroundedByText() {
        JsonNode node = LlmJson.object("Вот ответ: {\"summary\":\"ок\"} — и всё.");

        assertEquals("ок", LlmJson.text(node, "summary"));
    }

    @Test
    void textIsNullForMissingNullAndBlankValues() {
        JsonNode node = LlmJson.object("{\"a\":null,\"b\":\"  \"}");

        assertNull(LlmJson.text(node, "missing"));
        assertNull(LlmJson.text(node, "a"));
        assertNull(LlmJson.text(node, "b"));
        assertNull(LlmJson.text(null, "a"));
    }

    @Test
    void notJsonGivesNull() {
        assertNull(LlmJson.object("просто текст"));
        assertNull(LlmJson.object("{битый json"));
        assertNull(LlmJson.object(""));
        assertNull(LlmJson.object(null));
    }

    @Test
    void stringsAcceptsArray() {
        JsonNode node = LlmJson.object("{\"patterns\":[\"один\",\" два \",\"\"]}");

        assertEquals(java.util.List.of("один", "два"), LlmJson.strings(node, "patterns", 100));
    }

    @Test
    void stringsAcceptsSingleStringInsteadOfArray() {
        JsonNode node = LlmJson.object("{\"correlations\":\"одна фраза\"}");

        assertEquals(java.util.List.of("одна фраза"), LlmJson.strings(node, "correlations", 100));
    }

    @Test
    void stringsAreTrimmedToLimit() {
        JsonNode node = LlmJson.object("{\"caveats\":[\"abcdefghij\"]}");

        assertEquals(java.util.List.of("abcde"), LlmJson.strings(node, "caveats", 5));
    }

    @Test
    void stringsEmptyForMissingField() {
        JsonNode node = LlmJson.object("{}");

        assertTrue(LlmJson.strings(node, "patterns", 100).isEmpty());
        assertTrue(LlmJson.strings(null, "patterns", 100).isEmpty());
    }

    // ── Сбалансированный поиск объекта ──────────────────────────────

    /**
     * Фигурные скобки внутри значений не обрезают объект: границы считаются
     * с учётом строк. Раньше «первая { и последняя }» на таком ответе
     * разбирали мусор.
     */
    @Test
    void bracesAndQuotesInsideValuesDoNotBreakTheObject() {
        JsonNode node = LlmJson.object("{\"a\":\"}{\",\"b\":\"строка \\\"с кавычками\\\"\"}");

        assertEquals("}{", LlmJson.text(node, "a"));
        assertEquals("строка \"с кавычками\"", LlmJson.text(node, "b"));
    }

    /** Текст с JSON в середине: объект находится, даже если после него есть «}». */
    @Test
    void jsonInTheMiddleOfTextIsFound() {
        JsonNode node = LlmJson.object("""
                Вот разбор:
                ```json
                {"summary":"ок","nested":{"k":1}}
                ```
                Готово. Спасибо } символ
                """);

        assertEquals("ок", LlmJson.text(node, "summary"));
        assertEquals("1", LlmJson.text(node.get("nested"), "k"));
    }

    /** Модель вернула JSON строкой: объект в кавычках разбирается. */
    @Test
    void jsonWrappedIntoAStringIsUnwrapped() {
        JsonNode node = LlmJson.object("\"{\\\"summary\\\":\\\"ок\\\",\\\"dynamics\\\":\\\"рост\\\"}\"");

        assertEquals("ок", LlmJson.text(node, "summary"));
        assertEquals("рост", LlmJson.text(node, "dynamics"));
    }

    /** Мусор перед объектом не мешает: берётся первый разбираемый объект. */
    @Test
    void firstParsableObjectWins() {
        JsonNode node = LlmJson.object("{битый json {\"summary\":\"ок\"}");

        assertEquals("ок", LlmJson.text(node, "summary"));
    }

    // ── Обычный текст и массивы строкой ─────────────────────────────

    @Test
    void plainTextRemovesFencesQuotesAndEscapes() {
        assertEquals("текст", LlmJson.plainText("```json\nтекст\n```"));
        assertEquals("Строка один\nСтрока два", LlmJson.plainText("Строка один\\nСтрока два"));
        assertEquals("кавычки", LlmJson.plainText("\"\\\"кавычки\\\"\""));
        assertEquals("обычный текст", LlmJson.plainText("обычный текст"));
        assertNull(LlmJson.plainText("   "));
        assertNull(LlmJson.plainText(null));
    }

    @Test
    void arrayStringsParsesJsonArrayInAString() {
        assertEquals(java.util.List.of("один", "два"),
                LlmJson.arrayStrings("[\"один\",\" два \"]"));
        assertTrue(LlmJson.arrayStrings("[битый").isEmpty());
        assertTrue(LlmJson.arrayStrings("обычный текст").isEmpty());
        assertTrue(LlmJson.arrayStrings(null).isEmpty());
    }

    // ── Кириллица и не-ASCII: ничего не режется ─────────────────────

    /**
     * Ни один шаг разбора не фильтрует не-ASCII: кириллица, «ё», тире и
     * кавычки остаются как есть. Если бы регекс в чистке резал не-ASCII, от
     * русского разбора остались бы только знаки — ровно тот «мусор», что
     * видел врач.
     */
    @Test
    void cyrillicWithYoDashesAndQuotesSurvivesEveryStep() {
        String value = "Съешь ещё — «ёж» и ёлка: 18–29 лет.";

        JsonNode node = LlmJson.object("{\"summary\":\"" + value + "\"}");

        assertEquals(value, LlmJson.text(node, "summary"));
        assertEquals(value, LlmJson.plainText(value));
        assertEquals(java.util.List.of(value),
                LlmJson.strings(LlmJson.object("{\"patterns\":[\"" + value + "\"]}"), "patterns", 400));
        assertEquals(java.util.List.of(value, "ёщё"),
                LlmJson.arrayStrings("[\"" + value + "\",\"ёщё\"]"));

        // JSON строкой: объект внутри кавычек разворачивается без потерь.
        assertEquals("Ёлка растёт — «ёж» рядом.", LlmJson.text(
                LlmJson.object("\"{\\\"summary\\\":\\\"Ёлка растёт — «ёж» рядом.\\\"}\""), "summary"));
    }

    /**
     * {@link LlmJson#plainText} — чистка служебных символов, а не валидация:
     * разделители и знаки она не вырезает. Решает, можно ли показывать текст,
     * сервис разбора ({@code SurveyAiAnalysisService.meaningful}).
     */
    @Test
    void plainTextDoesNotStripPunctuation() {
        assertEquals(", · : · , · :[ · , · ]", LlmJson.plainText(", · : · , · :[ · , · ]"));
    }
}
