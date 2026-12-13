package org.backend.service;

import org.backend.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Чтение/запись JSONB {@code definition}: обёртка экспортного файла, пустое и
 * битое значение, поля {@code meta}, массивы PostgreSQL.
 *
 * Тест без Spring и без БД. Формат {@code definition} — контракт клиента,
 * поэтому проверяется и то, что нормализация не теряет ключи и не меняет
 * исходный payload (клон).
 */
class SurveyDefinitionCodecTest {

    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(new ObjectMapper());

    /** Экспортный файл {survey: …} разворачивается, исходный объект не мутируется. */
    @Test
    void normalizeUnwrapsExportWrapperAndCopies() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode payload = mapper.createObjectNode();
        payload.putObject("survey").putObject("meta").put("title", "Опрос");

        ObjectNode survey = codec.normalize(payload);
        survey.putObject("meta").put("title", "Изменено");

        assertEquals("Опрос", payload.path("survey").path("meta").path("title").asText());
        assertEquals("Изменено", survey.path("meta").path("title").asText());
    }

    /** «Сырой» объект конструктора принимается как есть (без обёртки). */
    @Test
    void normalizeAcceptsRawSurveyObject() {
        ObjectNode payload = new ObjectMapper().createObjectNode();
        payload.putArray("questions").addObject().put("text", "Вопрос");

        ObjectNode survey = codec.normalize(payload);

        assertEquals(1, survey.path("questions").size());
    }

    /** Не объект — 400 с прежним текстом. */
    @Test
    void normalizeRejectsNonObject() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> codec.normalize(new ObjectMapper().createArrayNode())
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Ожидался JSON-объект опроса", e.message());
    }

    /** Нет названия — 400 «У опроса нет названия». */
    @Test
    void requireTitleIs400WithoutTitle() {
        ObjectNode meta = new ObjectMapper().createObjectNode();

        ApiException e = assertThrows(
                ApiException.class,
                () -> codec.requireTitle(meta)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("У опроса нет названия", e.message());
    }

    /** Пустое определение читается как пустой объект, а не падает. */
    @Test
    void blankDefinitionReadsAsEmptyObject() {
        assertTrue(codec.readJson(null).isObject());
        assertTrue(codec.readJson("   ").isObject());
        assertEquals(0, codec.readJson(" ").size());
    }

    /** «Мусор» вместо объекта не роняет проекции: definitionObject всегда объект. */
    @Test
    void garbageDefinitionBecomesEmptyObject() {
        ObjectNode definition = codec.definitionObject("[1,2,3]");

        assertTrue(definition.isObject());
        assertEquals(0, definition.size());
    }

    /** Теги: пробелы обрезаются, пустые строки отбрасываются. */
    @Test
    void tagsAreTrimmedAndEmptyDropped() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode meta = mapper.createObjectNode();
        var tags = meta.putArray("tags");
        tags.add(" нейро ");
        tags.add("");
        tags.add("сон");

        assertEquals(List.of("нейро", "сон"), codec.tagsOf(meta));
    }

    /** Пустой массив тегов — литерал {}: колонка tags принимает ?::text[]. */
    @Test
    void emptyTagsBecomeEmptyPgArray() {
        assertEquals("{}", codec.toPgArray(List.of()));
    }

    /** Кавычки и обратные слэши в тегах экранируются как раньше. */
    @Test
    void toPgArrayEscapesQuotesAndBackslashes() {
        assertEquals(
                "{\"a\\\"b\",\"c\\\\d\"}",
                codec.toPgArray(List.of("a\"b", "c\\d"))
        );
    }

    /** fallback подставляет значение только для null/пустой строки. */
    @Test
    void fallbackKeepsNonBlankValue() {
        assertEquals("x", codec.fallback("x", "patient"));
        assertEquals("patient", codec.fallback(null, "patient"));
        assertEquals("patient", codec.fallback("  ", "patient"));
    }

    /** str обрезает пробелы и отличает отсутствующее поле от пустого. */
    @Test
    void strTrimsAndReadsMissingAsNull() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode node = mapper.createObjectNode();
        node.put("text", "  Вопрос  ");
        node.put("blank", "   ");
        node.putNull("absent");

        assertEquals("Вопрос", codec.str(node, "text"));
        assertNull(codec.str(node, "blank"));
        assertNull(codec.str(node, "absent"));
        assertNull(codec.str(node, "missing"));
    }
}
