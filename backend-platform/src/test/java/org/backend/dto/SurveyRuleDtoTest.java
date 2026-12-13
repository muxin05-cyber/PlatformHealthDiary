package org.backend.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.model.SurveyInstance;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JSON-контракт правил перехода (v224).
 *
 * <p>Мобильный клиент читает правило по именам полей, поэтому
 * {@code isFromTop} обязан уходить именно так: у boolean-поля с именем
 * {@code isFromTop} Lombok/Jackson без явной аннотации отдали бы
 * {@code fromTop} и клиент молча потерял бы общий выход.
 */
class SurveyRuleDtoTest {

    @Test
    void ruleSerializesWithExpectedFieldNames() throws Exception {

        SurveyRuleDto rule = new SurveyRuleDto(
                "Q1", "Q3", "Да", 0, false, "normal"
        );

        String json = new ObjectMapper().writeValueAsString(rule);

        assertTrue(json.contains("\"fromQuestionCode\":\"Q1\""), json);
        assertTrue(json.contains("\"toQuestionCode\":\"Q3\""), json);
        assertTrue(json.contains("\"answer\":\"Да\""), json);
        assertTrue(json.contains("\"optionIndex\":0"), json);
        assertTrue(json.contains("\"isFromTop\":false"), json);
        assertTrue(json.contains("\"kind\":\"normal\""), json);

        // Ни «fromTop», ни других имён-двойников быть не должно.
        assertFalse(json.contains("\"fromTop\""), json);
    }

    /** Прохождение без definition отдаёт пустой массив, а не null. */
    @Test
    void instanceWithoutRulesSerializesEmptyArray() throws Exception {

        SurveyInstance instance = new SurveyInstance();
        instance.setId(java.util.UUID.randomUUID());

        SurveyInstanceDto dto = SurveyInstanceDto.fromEntity(
                instance,
                List.of(),
                ZoneId.of("Europe/Moscow")
        );

        assertEquals(List.of(), dto.getRules());
        assertTrue(
                new ObjectMapper().writeValueAsString(dto).contains("\"rules\":[]")
        );
    }
}
