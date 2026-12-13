package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.dto.SurveyQuestionDto;
import org.backend.dto.SurveyRuleDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Правила переходов (ветвления) опроса для пациентского API.
 *
 * <p>Источник правил — {@code surveys.survey_template_versions.definition}
 * (JSONB): {@code definition.questions} — вопросы в порядке вставки,
 * {@code definition.rules} — рёбра
 * {@code {from, to, answer, optionIndex, isFromTop, kind}}.
 * {@link SurveyProjectionWriter} присваивает вопросу
 * {@code order_number = индекс массива + 1}, поэтому числовой id вопроса
 * конструктора переводится так:
 * <pre>
 *   id вопроса → order_number (позиция в definition.questions) →
 *   SurveyQuestionDto с тем же order_number → его questionCode
 * </pre>
 * Правило попадает в ответ, только если оба конца нашлись среди вопросов
 * прохождения: иначе клиент не смог бы адресовать ребро.
 *
 * <p><b>Служебные рёбра не отдаются.</b> Правила с
 * {@code generatedSectionSequence: true} — вычисляемая последовательность
 * внутри раздела; она дублирует и без того линейный порядок, и клиенту,
 * который сам продолжает по порядку, она только мешает (реимпорт таких
 * рёбер в конструктор уже был источником дублей).
 *
 * <p>Битое или отсутствующее {@code definition} не роняет выдачу прохождения:
 * {@link #readDefinitions} и {@link #rulesFor} пишут WARN и возвращают пустой
 * результат — пациент видит опрос без ветвлений, а не 500.
 */
@Component
public class SurveyRoutingRules {

    private static final Logger log = LoggerFactory.getLogger(SurveyRoutingRules.class);

    /** definition версий: {@code definition::text}. */
    private static final String DEFINITIONS_SQL = """
            SELECT id, definition::text AS definition
              FROM surveys.survey_template_versions
             WHERE id IN (%s)
            """;

    private final JdbcTemplate jdbc;
    private final SurveyDefinitionCodec codec;

    public SurveyRoutingRules(JdbcTemplate jdbc, SurveyDefinitionCodec codec) {
        this.jdbc = jdbc;
        this.codec = codec;
    }

    /**
     * definition всех версий одним запросом.
     *
     * <p>Ключа нет, если строки версии нет, definition битый (не JSON
     * или не объект) или запрос не удался: вызывающий тогда отдаёт
     * прохождение с пустым списком правил. Каждый такой случай —
     * WARN: это дрейф данных, а не штатное «правил нет».
     */
    public Map<UUID, JsonNode> readDefinitions(Collection<UUID> versionIds) {

        List<UUID> ids = versionIds == null
                ? List.of()
                : versionIds.stream().filter(Objects::nonNull).distinct().toList();

        if (ids.isEmpty()) {
            return Map.of();
        }

        Map<UUID, String> raw;

        try {
            raw = jdbc.query(
                    String.format(DEFINITIONS_SQL, placeholders(ids.size())),
                    (ResultSetExtractor<Map<UUID, String>>) rs -> {
                        Map<UUID, String> rows = new LinkedHashMap<>();

                        while (rs.next()) {
                            rows.put(
                                    rs.getObject("id", UUID.class),
                                    rs.getString("definition")
                            );
                        }

                        return rows;
                    },
                    ids.toArray()
            );
        } catch (RuntimeException e) {
            log.warn("Не удалось прочитать definition версий опроса {}: "
                    + "правила переходов не отдаются", ids, e);
            return Map.of();
        }

        Map<UUID, JsonNode> definitions = new LinkedHashMap<>();

        for (UUID id : ids) {
            String text = raw == null ? null : raw.get(id);

            if (text == null) {
                log.warn("У версии опроса {} нет definition: "
                        + "правила переходов не отдаются", id);
                continue;
            }

            try {
                JsonNode definition = codec.readJson(text);

                if (!definition.isObject()) {
                    log.warn("definition версии опроса {} — не JSON-объект: "
                            + "правила переходов не отдаются", id);
                    continue;
                }

                definitions.put(id, definition);
            } catch (RuntimeException e) {
                log.warn("Битый definition версии опроса {}: "
                        + "правила переходов не отдаются", id, e);
            }
        }

        return definitions;
    }

    /**
     * Правила версии в терминах вопросов прохождения, в порядке
     * {@code definition.rules} (порядок важен: клиент берёт первое
     * подходящее ребро, как веб-предпросмотр).
     *
     * @param definition definition версии; {@code null} — версии нет
     * @param questions  вопросы прохождения с {@code orderNumber}
     *                   (порядок {@code order_number}) и {@code questionCode}
     */
    public List<SurveyRuleDto> rulesFor(JsonNode definition, List<SurveyQuestionDto> questions) {

        if (definition == null || definition.isNull()
                || questions == null || questions.isEmpty()) {
            return List.of();
        }

        JsonNode questionNodes = definition.path("questions");
        JsonNode ruleNodes = definition.path("rules");

        if (!questionNodes.isArray() || !ruleNodes.isArray()) {
            return List.of();
        }

        Map<String, Integer> orderByBuilderId = builderOrders(questionNodes);
        Map<Integer, String> codeByOrder = codesByOrder(questions);

        List<SurveyRuleDto> rules = new ArrayList<>();

        for (JsonNode rule : ruleNodes) {

            // Служебная последовательность разделов повторяет линейный
            // порядок: клиенту её отдавать нельзя (см. javadoc класса).
            if (rule.path("generatedSectionSequence").asBoolean(false)) {
                continue;
            }

            String fromCode = questionCode(rule.path("from"), orderByBuilderId, codeByOrder);
            String toCode = questionCode(rule.path("to"), orderByBuilderId, codeByOrder);

            if (fromCode == null || toCode == null) {
                continue;
            }

            rules.add(new SurveyRuleDto(
                    fromCode,
                    toCode,
                    text(rule, "answer", ""),
                    intOrNull(rule, "optionIndex"),
                    rule.path("isFromTop").asBoolean(false),
                    text(rule, "kind", null)
            ));
        }

        return List.copyOf(rules);
    }

    /** id вопроса конструктора → order_number (позиция в массиве, с 1). */
    private static Map<String, Integer> builderOrders(JsonNode questionNodes) {

        Map<String, Integer> orders = new LinkedHashMap<>();
        int orderNumber = 1;

        for (JsonNode question : questionNodes) {
            String builderId = builderId(question.path("id"));

            if (builderId != null) {
                orders.putIfAbsent(builderId, orderNumber);
            }

            orderNumber++;
        }

        return orders;
    }

    /** order_number → questionCode вопроса прохождения. */
    private static Map<Integer, String> codesByOrder(List<SurveyQuestionDto> questions) {

        Map<Integer, String> codes = new LinkedHashMap<>();

        for (SurveyQuestionDto question : questions) {

            if (question == null) {
                continue;
            }

            String code = question.getQuestionCode();

            if (code == null || code.isBlank()) {
                continue;
            }

            codes.putIfAbsent(question.getOrderNumber(), code);
        }

        return codes;
    }

    private static String questionCode(
            JsonNode builderIdNode,
            Map<String, Integer> orderByBuilderId,
            Map<Integer, String> codeByOrder
    ) {

        String builderId = builderId(builderIdNode);

        if (builderId == null) {
            return null;
        }

        return codeByOrder.get(orderByBuilderId.get(builderId));
    }

    /**
     * Числовой id конструктора как строка. JSON может нести число
     * ({@code 1}) или строку ({@code "1"}); {@code "1.0"} приводим
     * к {@code "1"}, чтобы сравнение не зависело от сериализации.
     */
    private static String builderId(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isIntegralNumber()) {
            return String.valueOf(node.asLong());
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            return null;
        }

        try {
            return String.valueOf((long) Double.parseDouble(text));
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /** Текстовое поле правила; отсутствие/null — {@code fallback}. */
    private static String text(JsonNode rule, String field, String fallback) {

        JsonNode value = rule.path(field);

        if (value.isMissingNode() || value.isNull()) {
            return fallback;
        }

        return value.asText(fallback);
    }

    /** {@code optionIndex}: число, числовая строка; остальное — {@code null}. */
    private static Integer intOrNull(JsonNode rule, String field) {

        JsonNode value = rule.path(field);

        if (value.isIntegralNumber()) {
            return value.asInt();
        }

        String text = value.asText("").trim();

        if (text.isEmpty()) {
            return null;
        }

        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }
}
