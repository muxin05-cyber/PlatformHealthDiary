package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Разбор JSON-ответа модели.
 *
 * <h2>Зачем отдельный класс</h2>
 *
 * Два места просят у GigaChat именно JSON: классификатор темы Советчика
 * («{@code {"topic":"…","answer":"…"}}») и разбор опроса
 * ({@code SurveyAiAnalysisService}). Модель — не парсер: она может обернуть
 * JSON в {@code ```json}, добавить строку-приветствие перед ним, вернуть
 * <b>JSON строкой</b> (объект в кавычках) или не вернуть JSON вовсе. Обе
 * точки должны вести себя одинаково и <b>никогда не падать</b>: разбор —
 * вспомогательный шаг, а не повод отдать клиенту 500.
 *
 * <h2>Как ищется объект</h2>
 *
 * <ol>
 *   <li>весь ответ целиком разбирается как JSON: если это объект — он и
 *       вернулся; если это строка (модель прислала {@code "{\"summary\":…}"})
 *       — строка разбирается ещё раз;</li>
 *   <li>иначе в тексте ищется <b>первый сбалансированный</b> объект: скобки
 *       считаются с учётом строк и экранирования, поэтому фигурные скобки
 *       внутри значений и {@code ```json}-ограждения не сбивают поиск;</li>
 *   <li>если очередной кандидат не разбирается, поиск продолжается со
 *       следующей {@code &#123;} — мусор вокруг объекта не мешает.</li>
 * </ol>
 *
 * <p>Класс без Spring и без состояния — чистая функция над строкой,
 * покрыт обычными unit-тестами.
 */
public final class LlmJson {

    private static final Logger log = LoggerFactory.getLogger(LlmJson.class);

    /** Свой маппер, как в {@code RateLimitFilter}: настройки приложения не нужны. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Токен ограждения markdown — вместе с языком, если он указан
     * ({@code ```json}, {@code ```JSON}, просто {@code ```}).
     */
    private static final String FENCE = "(?i)```(json|javascript|js|markdown|md)?";

    private LlmJson() {
    }

    /**
     * Первый JSON-объект из ответа модели; {@code null} — объекта нет или он
     * не разбирается.
     *
     * <p>Границы объекта ищутся сбалансированно: первая {@code &#123;} и
     * парная ей {@code &#125;} с учётом кавычек и экранирования. Так
     * отбрасываются markdown-обёртка и текст вокруг, а фигурные скобки внутри
     * значений (например, в {@code summary}) не обрезают объект.
     */
    public static JsonNode object(String raw) {

        if (raw == null || raw.isBlank()) {
            return null;
        }

        String text = raw.trim();

        // 1. Весь ответ — уже JSON.
        JsonNode whole = parse(text);

        if (whole != null) {

            if (whole.isObject()) {
                return whole;
            }

            // JSON-строка: модель завернула объект в кавычки. Внутри — снова
            // JSON или обычный текст; рекурсия конечна: строка укорачивается.
            if (whole.isTextual()) {
                return object(whole.asText());
            }
        }

        // 2. Первый сбалансированный объект в тексте.
        return firstObject(text);
    }

    /** Непустое текстовое поле объекта; {@code null} — нет поля или оно пустое. */
    public static String text(JsonNode node, String field) {

        if (node == null || field == null) {
            return null;
        }

        JsonNode value = node.get(field);

        if (value == null || value.isNull()) {
            return null;
        }

        // Число/булево тоже принимаем: модель иногда пишет {"topic": true}.
        String text = value.isValueNode() ? value.asText() : value.toString().trim();

        return text == null || text.isBlank() ? null : text.trim();
    }

    /**
     * Список строк из поля: массив строк, одна строка вместо массива или
     * отсутствие поля.
     *
     * <p>Одна строка принимается намеренно: на «patterns» модель часто
     * отвечает одной фразой, и терять её из-за формы ответа бессмысленно.
     * Пустые элементы отбрасываются, текст обрезается по
     * {@code maxLength}.
     */
    public static List<String> strings(JsonNode node, String field, int maxLength) {

        if (node == null || field == null) {
            return List.of();
        }

        JsonNode value = node.get(field);

        if (value == null || value.isNull()) {
            return List.of();
        }

        List<String> result = new ArrayList<>();

        if (value.isArray()) {
            for (JsonNode item : value) {
                addString(result, item, maxLength);
            }
        } else {
            addString(result, value, maxLength);
        }

        return result;
    }

    /**
     * Элементы JSON-массива, если значение пришло <b>строкой</b>:
     * {@code "patterns":"[\"a\",\"b\"]"}.
     *
     * <p>Тот же дефект модели, что и JSON-объект в {@code summary}: структуру
     * заворачивают в строку. Пустой список — это не массив или он не
     * разбирается.
     */
    public static List<String> arrayStrings(String raw) {

        if (raw == null) {
            return List.of();
        }

        String text = raw.trim();

        if (!text.startsWith("[")) {
            return List.of();
        }

        JsonNode node = parse(text);

        if (node == null || !node.isArray()) {
            return List.of();
        }

        List<String> result = new ArrayList<>();

        for (JsonNode item : node) {

            if (item == null || item.isNull() || !item.isValueNode()) {
                continue;
            }

            String value = item.asText();

            if (value != null && !value.isBlank()) {
                result.add(value.trim());
            }
        }

        return result;
    }

    /**
     * Значение поля как обычный текст: без markdown-ограждений, без
     * обрамляющих кавычек и с раскрытым экранированием ({@code \n} →
     * перевод строки, {@code \"} → кавычка).
     *
     * <p>Нужен, когда модель положила в поле структуру или экранированный
     * текст: клиент должен показать читаемый текст, а не служебные символы.
     * {@code null} — после чистки ничего не осталось.
     */
    public static String plainText(String value) {

        if (value == null) {
            return null;
        }

        String text = unescape(stripFences(value));
        text = stripOuterQuotes(text).trim();

        return text.isEmpty() ? null : text;
    }

    // ── Служебное ───────────────────────────────────────────────────

    private static JsonNode parse(String candidate) {

        try {
            return MAPPER.readTree(candidate);
        } catch (Exception e) {
            // Текст ошибки содержит фрагмент ответа модели — его не логируем:
            // в нём могут оказаться данные пользователя.
            log.debug("Ответ модели не разобран как JSON ({} символов)", candidate.length());
            return null;
        }
    }

    /**
     * Первый разбираемый JSON-объект в тексте.
     *
     * <p>Перебор идёт по каждой {@code &#123;}: кандидат — от неё до парной
     * скобки. Не разобрался — двигаемся к следующей. Показательный случай:
     * {@code {битый {"summary":"ок"}}} — первая скобка парную не находит,
     * вторая даёт рабочий объект.
     */
    private static JsonNode firstObject(String text) {

        int from = 0;

        while (from < text.length()) {

            int start = text.indexOf('{', from);

            if (start < 0) {
                return null;
            }

            int end = matchingBrace(text, start);

            if (end > start) {

                JsonNode node = parse(text.substring(start, end + 1));

                if (node != null && node.isObject()) {
                    return node;
                }
            }

            from = start + 1;
        }

        return null;
    }

    /**
     * Индекс парной {@code &#125;} для {@code &#123;} в позиции {@code open};
     * {@code -1} — пара не найдена.
     *
     * <p>Строки и экранирование учитываются: {@code {"a":"}"}} закрывается
     * последней скобкой, а не той, что внутри значения.
     */
    private static int matchingBrace(String text, int open) {

        int depth = 0;
        boolean inString = false;
        boolean escaped = false;

        for (int index = open; index < text.length(); index++) {

            char current = text.charAt(index);

            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == '"') {
                    inString = false;
                }

                continue;
            }

            switch (current) {
                case '"' -> inString = true;
                case '{' -> depth++;
                case '}' -> {
                    depth--;

                    if (depth == 0) {
                        return index;
                    }
                }
                default -> {
                    // обычный символ — вне строки и вне скобок
                }
            }
        }

        return -1;
    }

    /** Markdown-ограждения убираются: {@code ```json}, {@code ```} и т. п. */
    private static String stripFences(String text) {

        if (text == null || !text.contains("```")) {
            return text;
        }

        return text.replaceAll(FENCE, "");
    }

    /** Обрамляющие кавычки (модель могла вернуть значение как JSON-строку). */
    private static String stripOuterQuotes(String text) {

        String result = text.trim();

        while (result.length() >= 2
                && result.charAt(0) == '"'
                && result.charAt(result.length() - 1) == '"') {
            result = result.substring(1, result.length() - 1).trim();
        }

        return result;
    }

    /**
     * Раскрывает экранирование в тексте значения: {@code \n}, {@code \r},
     * {@code \t}, {@code \"}, {@code \\}.
     *
     * <p>Jackson раскрывает экранирование сам, когда разбор удался; эта
     * функция нужна для путей, где текст берётся как есть (ответ модели без
     * структуры). Реальные переводы строк она не трогает — заменяются только
     * двухсимвольные последовательности.
     */
    private static String unescape(String value) {

        if (value == null || value.indexOf('\\') < 0) {
            return value;
        }

        StringBuilder out = new StringBuilder(value.length());

        for (int index = 0; index < value.length(); index++) {

            char current = value.charAt(index);

            if (current != '\\' || index + 1 >= value.length()) {
                out.append(current);
                continue;
            }

            char next = value.charAt(index + 1);

            switch (next) {
                case 'n', 'r' -> {
                    out.append('\n');
                    index++;
                }
                case 't' -> {
                    out.append('\t');
                    index++;
                }
                case '"' -> {
                    out.append('"');
                    index++;
                }
                case '\\' -> {
                    out.append('\\');
                    index++;
                }
                default -> out.append(current);
            }
        }

        return out.toString();
    }

    private static void addString(List<String> target, JsonNode item, int maxLength) {

        if (item == null || item.isNull()) {
            return;
        }

        String text = item.isValueNode() ? item.asText() : item.toString();

        if (text == null || text.isBlank()) {
            return;
        }

        String trimmed = text.trim();

        if (trimmed.length() > maxLength) {
            trimmed = trimmed.substring(0, maxLength);
        }

        target.add(trimmed);
    }
}
