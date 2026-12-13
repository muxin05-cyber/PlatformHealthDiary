package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.exception.ApiErrors;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Чтение и запись JSONB-определения опроса ({@code surveys.survey_template_versions.definition}).
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8). Здесь живут
 * только операции над самим JSON — без SQL, без бизнес-правил:
 * <ul>
 *   <li>{@link #normalize} — «сырой» payload конструктора или экспортный файл
 *       с обёрткой {@code {survey: …}} → копия объекта опроса;</li>
 *   <li>{@link #readJson}/{@link #definitionObject} — разбор definition из БД
 *       (битый JSON и «не объект» не роняют чтение проекций);</li>
 *   <li>{@link #str}/{@link #textOf}/{@link #fallback} — чтение полей с
 *       обрезкой пробелов: пустая строка — это «не задано»;</li>
 *   <li>{@link #metaOf}/{@link #requireTitle}/{@link #tagsOf} — блок
 *       {@code meta} определения;</li>
 *   <li>{@link #toPgArray} — литерал {@code ?::text[]} для колонок-массивов
 *       {@code tags}.</li>
 * </ul>
 *
 * <p><b>Поведение не меняется:</b> тексты ошибок и правила чтения перенесены
 * дословно. Формат {@code definition} — контракт клиента, поэтому класс не
 * добавляет, не убирает и не переименовывает ключей.
 */
@Component
public class SurveyDefinitionCodec {

    private final ObjectMapper mapper;

    public SurveyDefinitionCodec(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * Принимаем и «сырой» объект конструктора, и экспортный файл с обёрткой
     * {@code {survey: …}}. Возвращается копия: дальше сервис правит её,
     * не трогая payload вызывающего.
     */
    public ObjectNode normalize(JsonNode payload) {

        if (payload == null || !payload.isObject()) {
            throw ApiErrors.badRequest("Ожидался JSON-объект опроса");
        }

        JsonNode survey = payload.has("survey") && payload.get("survey").isObject()
                ? payload.get("survey")
                : payload;

        if (!survey.isObject()) {
            throw ApiErrors.badRequest("Ожидался JSON-объект опроса");
        }

        return (ObjectNode) survey.deepCopy();
    }

    /**
     * JSON из БД. Пустое значение — пустой объект (старые строки без
     * определения читаются как «нет данных», а не падают).
     */
    public JsonNode readJson(String raw) {
        try {
            return mapper.readTree(raw == null || raw.isBlank() ? "{}" : raw);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось разобрать definition опроса", e);
        }
    }

    /** definition для проекций: всегда объект, даже если в БД лежит «мусор». */
    public ObjectNode definitionObject(String raw) {
        JsonNode node = readJson(raw);
        return node.isObject() ? (ObjectNode) node : mapper.createObjectNode();
    }

    /** Блок {@code meta} определения; нет объекта — пустой (а не исключение). */
    public ObjectNode metaOf(ObjectNode survey) {
        JsonNode meta = survey.path("meta");
        return meta.isObject() ? (ObjectNode) meta : mapper.createObjectNode();
    }

    /** 400 «У опроса нет названия», если {@code meta.title} пуст или отсутствует. */
    public String requireTitle(ObjectNode meta) {
        String title = str(meta, "title");
        if (title == null) {
            throw ApiErrors.badRequest("У опроса нет названия");
        }
        return title;
    }

    /** {@code meta.tags}: обрезанные непустые строки; остальное отбрасывается. */
    public List<String> tagsOf(ObjectNode meta) {
        List<String> tags = new ArrayList<>();
        JsonNode node = meta.path("tags");

        if (node.isArray()) {
            for (JsonNode tag : node) {
                String value = tag.asText("").trim();
                if (!value.isEmpty()) {
                    tags.add(value);
                }
            }
        }
        return tags;
    }

    /**
     * Строковое поле с обрезкой пробелов; {@code null} — поля нет, оно
     * {@code null} или состоит из пробелов.
     */
    public String str(JsonNode node, String field) {
        JsonNode value = node.path(field);

        if (value.isMissingNode() || value.isNull()) {
            return null;
        }

        String text = value.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * То же, что {@link #str}, но для значений, прочитанных из строки
     * ({@code definition::text}): ведущие и хвостовые пробелы не значимы.
     */
    public String textOf(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        String text = value.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    /** {@code value}, если он не {@code null} и не из пробелов; иначе — {@code fallback}. */
    public String fallback(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    /**
     * Литерал массива PostgreSQL для {@code ?::text[]}: пустой список —
     * {@code {}}, иначе {@code {"a","b"}}. Экранирование как в прежней
     * реализации: обратный слэш и кавычки.
     */
    public String toPgArray(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "{}";
        }

        StringBuilder builder = new StringBuilder("{");

        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append('"')
                    .append(values.get(i).replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"');
        }

        return builder.append('}').toString();
    }
}
