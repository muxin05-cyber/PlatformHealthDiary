package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.SurveyQuestionDto;
import org.backend.dto.SurveyRuleDto;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Перевод {@code definition.rules} в правила прохождения (v224).
 *
 * <p>Проверяется ровно то, на что опирается мобильный клиент: концы ребра —
 * коды вопросов, а не числовые id конструктора; порядок рёбер сохраняется;
 * служебные {@code generatedSectionSequence} и рёбра с пропавшими концами
 * не отдаются. Здесь же — «битый definition»: пустой список, а не исключение.
 */
class SurveyRoutingRulesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SurveyRoutingRules rules =
            new SurveyRoutingRules(mock(JdbcTemplate.class), new SurveyDefinitionCodec(MAPPER));

    /** Q1 «Да/Нет»: «Да» → Q3, Q2 выпадает. */
    @Test
    void answerRuleMapsBuilderIdsToQuestionCodes() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "meta": {"title": "Ветвление"},
                  "sections": [{"id": 1, "title": "Раздел"}],
                  "questions": [
                    {"id": 1, "sectionId": 1, "text": "Q1", "type": "single",
                     "options": ["Да", "Нет"]},
                    {"id": 2, "sectionId": 1, "text": "Q2", "type": "text"},
                    {"id": 3, "sectionId": 1, "text": "Q3", "type": "text"}
                  ],
                  "rules": [
                    {"id": 1, "from": 1, "to": 3, "answer": "Да",
                     "optionIndex": 0, "isFromTop": false, "kind": "normal"}
                  ]
                }
                """);

        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(2, "Q2"), question(3, "Q3"))
        );

        assertEquals(1, result.size());

        SurveyRuleDto rule = result.get(0);
        assertEquals("Q1", rule.fromQuestionCode());
        assertEquals("Q3", rule.toQuestionCode());
        assertEquals("Да", rule.answer());
        assertEquals(0, rule.optionIndex());
        assertEquals(false, rule.isFromTop());
        assertEquals("normal", rule.kind());
    }

    /** Общий выход: {@code isFromTop=true}, варианта нет. */
    @Test
    void commonExitIsKeptWithoutAnswer() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "questions": [{"id": 1}, {"id": 2}],
                  "rules": [{"from": 1, "to": 2, "isFromTop": true}]
                }
                """);

        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(2, "Q2"))
        );

        assertEquals(1, result.size());
        assertEquals("", result.get(0).answer());
        assertNull(result.get(0).optionIndex());
        assertTrue(result.get(0).isFromTop());
        assertNull(result.get(0).kind());
    }

    /** Служебные рёбра разделов дублируют линейный порядок — не отдаются. */
    @Test
    void generatedSectionSequenceIsNotExposed() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "questions": [{"id": 1}, {"id": 2}, {"id": 3}],
                  "rules": [
                    {"from": 1, "to": 2, "isFromTop": true, "kind": "normal",
                     "generatedSectionSequence": true},
                    {"from": 2, "to": 3, "isFromTop": true, "kind": "normal",
                     "generatedSectionSequence": true},
                    {"from": 1, "to": 3, "answer": "Да", "optionIndex": 0,
                     "isFromTop": false, "kind": "normal"}
                  ]
                }
                """);

        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(2, "Q2"), question(3, "Q3"))
        );

        assertEquals(1, result.size());
        assertEquals("Q1", result.get(0).fromQuestionCode());
        assertEquals("Q3", result.get(0).toQuestionCode());
    }

    /** Ребро отбрасывается, если его конец не среди вопросов прохождения. */
    @Test
    void ruleWithMissingEndIsDropped() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "questions": [{"id": 1}, {"id": 2}, {"id": 3}],
                  "rules": [
                    {"from": 1, "to": 3, "answer": "Да", "isFromTop": false},
                    {"from": 99, "to": 3, "answer": "Нет", "isFromTop": false},
                    {"from": 1, "to": 99, "isFromTop": true}
                  ]
                }
                """);

        // В прохождении есть Q1 и Q3, а Q2 отсутствует: у Q3 order_number = 3.
        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(3, "Q3"))
        );

        assertEquals(1, result.size());
        assertEquals("Q1", result.get(0).fromQuestionCode());
        assertEquals("Q3", result.get(0).toQuestionCode());
    }

    /** Числовой id в правиле и строковый id в вопросе — один и тот же вопрос. */
    @Test
    void numericAndTextualBuilderIdsMatch() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "questions": [{"id": "1"}, {"id": "2"}],
                  "rules": [{"from": 1, "to": 2, "isFromTop": true}]
                }
                """);

        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(2, "Q2"))
        );

        assertEquals(1, result.size());
        assertEquals("Q2", result.get(0).toQuestionCode());
    }

    /**
     * Короткое прохождение адаптивного режима (миграция 35): в набор попали
     * не все вопросы, поэтому ребро, ведущее на выпавший вопрос, не отдаётся.
     * Клиент продолжает линейно по порядку — перехода на несуществующий
     * адресат нет, а сам вопрос в набор не добавляется.
     */
    @Test
    void focusedPassDropsRulesPointingOutsideTheSet() throws Exception {

        JsonNode definition = MAPPER.readTree("""
                {
                  "questions": [
                    {"id": 1, "text": "Q1", "type": "single", "options": ["Да", "Нет"]},
                    {"id": 2, "text": "Q2", "type": "single", "options": ["Да", "Нет"]},
                    {"id": 3, "text": "Q3", "type": "scale"}
                  ],
                  "rules": [
                    {"from": 1, "to": 2, "answer": "Да", "optionIndex": 0, "isFromTop": false},
                    {"from": 2, "to": 3, "answer": "Да", "optionIndex": 0, "isFromTop": false},
                    {"from": 1, "to": 3, "isFromTop": true}
                  ]
                }
                """);

        // Короткий набор: Q1 и Q3 (Q2 слабым не оказался и в набор не попал).
        List<SurveyRuleDto> result = rules.rulesFor(
                definition,
                List.of(question(1, "Q1"), question(3, "Q3"))
        );

        assertEquals(1, result.size());
        assertEquals("Q1", result.get(0).fromQuestionCode());
        assertEquals("Q3", result.get(0).toQuestionCode());
        assertTrue(result.get(0).isFromTop());
    }

    /** Нет/битое определение или вопросы без кодов — пустой список, не 500. */
    @Test
    void missingOrBrokenDefinitionGivesEmptyList() throws Exception {

        List<SurveyQuestionDto> questions = List.of(question(1, "Q1"), question(2, "Q2"));

        assertEquals(List.of(), rules.rulesFor(null, questions));
        assertEquals(List.of(), rules.rulesFor(MAPPER.readTree("{}"), questions));
        assertEquals(
                List.of(),
                rules.rulesFor(MAPPER.readTree("{\"questions\": \"oops\"}"), questions)
        );
        assertEquals(
                List.of(),
                rules.rulesFor(MAPPER.readTree("""
                        {"questions": [{"id": 1}, {"id": 2}],
                         "rules": "oops"}
                        """), questions)
        );

        // Определение есть, но в прохождении нет кодов вопросов — адресовать
        // ребро нечем: правила не отдаются.
        assertEquals(
                List.of(),
                rules.rulesFor(
                        MAPPER.readTree("""
                                {"questions": [{"id": 1}, {"id": 2}],
                                 "rules": [{"from": 1, "to": 2, "isFromTop": true}]}
                                """),
                        List.of(question(1, null), question(2, ""))
                )
        );
    }

    private static SurveyQuestionDto question(int orderNumber, String questionCode) {

        SurveyQuestionDto question = new SurveyQuestionDto();
        question.setOrderNumber(orderNumber);
        question.setQuestionCode(questionCode);
        return question;
    }
}
