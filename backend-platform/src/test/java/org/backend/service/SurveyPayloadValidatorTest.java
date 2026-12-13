package org.backend.service;

import org.backend.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Пределы payload конструктора (аудит P1-2): разделы ≤ 50, вопросы ≤ 500,
 * варианты ≤ 50 на вопрос, текст вопроса ≤ 4000 знаков, описание ≤ 10000.
 *
 * Тест без Spring и без БД. Проверяются коды и тексты, которые видит автор
 * опроса: они часть контракта клиента, поэтому закреплены строками.
 * Проверка вызывается до любых INSERT/UPDATE — сюда же перенесены тесты,
 * которые раньше жили в {@code ConstructorSurveyServiceTest}.
 */
class SurveyPayloadValidatorTest {

    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(new ObjectMapper());

    private final SurveyPayloadValidator validator = new SurveyPayloadValidator(codec);

    /** 501 вопрос — 400 с пределом в тексте, до любых INSERT. */
    @Test
    void tooManyQuestionsIs400() {
        ObjectNode payload = payloadWithQuestions(SurveyPayloadValidator.MAX_QUESTIONS + 1, 2);

        ApiException e = assertThrows(
                ApiException.class,
                () -> validator.validatePayload(payload)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("вопросов"));
        assertTrue(e.message().contains(String.valueOf(SurveyPayloadValidator.MAX_QUESTIONS)));
    }

    /** 51 вариант ответа у вопроса — 400. */
    @Test
    void tooManyOptionsIs400() {
        ObjectNode payload = new ObjectMapper().createObjectNode();
        payload.putObject("meta").put("title", "Опрос");

        ObjectNode question = payload.putArray("questions").addObject();
        question.put("text", "Вопрос");
        var options = question.putArray("options");
        for (int option = 0; option <= SurveyPayloadValidator.MAX_OPTIONS_PER_QUESTION; option++) {
            options.add("Вариант " + option);
        }

        ApiException e = assertThrows(
                ApiException.class,
                () -> validator.validatePayload(payload)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("вариантов ответа"));
    }

    /** 51 раздел — 400. */
    @Test
    void tooManySectionsIs400() {
        ObjectNode payload = new ObjectMapper().createObjectNode();
        payload.putObject("meta").put("title", "Опрос");

        var sections = payload.putArray("sections");
        for (int section = 0; section <= SurveyPayloadValidator.MAX_SECTIONS; section++) {
            sections.addObject().put("title", "Раздел " + section);
        }

        ApiException e = assertThrows(
                ApiException.class,
                () -> validator.validatePayload(payload)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("разделов"));
    }

    /** Текст вопроса длиннее 4000 знаков — 400. */
    @Test
    void tooLongQuestionTextIs400() {
        ObjectNode payload = payloadWithQuestions(1,
                SurveyPayloadValidator.MAX_QUESTION_TEXT_LENGTH + 1);

        ApiException e = assertThrows(
                ApiException.class,
                () -> validator.validatePayload(payload)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("текста вопроса"));
    }

    /** Описание опроса длиннее 10000 знаков — 400. */
    @Test
    void tooLongDescriptionIs400() {
        ObjectNode payload = new ObjectMapper().createObjectNode();
        ObjectNode meta = payload.putObject("meta");
        meta.put("title", "Опрос");
        meta.put("description", "а".repeat(SurveyPayloadValidator.MAX_DESCRIPTION_LENGTH + 1));

        ApiException e = assertThrows(
                ApiException.class,
                () -> validator.validatePayload(payload)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("описания опроса"));
    }

    /** Обычный опрос проходит проверку: лимиты не мешают работе. */
    @Test
    void normalPayloadPassesValidation() {
        ObjectNode payload = payloadWithQuestions(10, 200);
        payload.putObject("meta").put("title", "Опрос");

        validator.validatePayload(payload);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Payload с указанным числом вопросов и длиной текста каждого. */
    private static ObjectNode payloadWithQuestions(int questions, int textLength) {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode payload = mapper.createObjectNode();
        payload.putObject("meta").put("title", "Опрос");

        var array = payload.putArray("questions");

        for (int index = 0; index < questions; index++) {
            array.addObject().put("text", "а".repeat(textLength));
        }

        return payload;
    }
}
