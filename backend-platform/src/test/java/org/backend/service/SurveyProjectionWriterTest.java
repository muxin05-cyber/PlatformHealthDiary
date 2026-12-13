package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Запись проекций {@code definition}: разделы, вопросы, варианты, очистка
 * перед перезаписью и делегирование картинки в {@link SurveyMediaService}.
 *
 * Тест без Spring и без БД: JdbcTemplate и медиа — mock-объекты. Проверяются
 * именно SQL-вызовы и их аргументы: порядок, коды {@code Q…}, тип
 * {@code question_type_registry} и «Да/Нет» по умолчанию — контракт проекций.
 */
class SurveyProjectionWriterTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID VERSION = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID SECTION = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID QUESTION = UUID.fromString("77777777-7777-7777-7777-777777777777");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyMediaService media = mock(SurveyMediaService.class);
    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(new ObjectMapper());

    private final SurveyProjectionWriter writer =
            new SurveyProjectionWriter(jdbc, codec, media);

    /**
     * Раздел → вопрос → варианты. Раздел связывается по {@code id},
     * код вопроса — {@code Q<id>}, тип {@code single} → {@code choice},
     * картинка уходит в медиа-сервис с флагом проверки.
     */
    @Test
    void projectionsInsertSectionsQuestionsAndOptions() {
        ObjectNode survey = surveyWith(
                """
                        {
                          "sections": [{"id": "s1", "title": "Раздел"}],
                          "questions": [{
                            "id": "q1",
                            "text": "Вопрос",
                            "type": "single",
                            "sectionId": "s1",
                            "options": ["Да", "Нет"]
                          }]
                        }
                        """
        );

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_sections"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(SECTION);
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(QUESTION);

        writer.writeProjections(VERSION, ACCOUNT, survey, true);

        verify(jdbc).queryForObject(
                contains("INSERT INTO surveys.survey_sections"),
                eq(UUID.class),
                eq(VERSION), eq("Раздел"), isNull(), eq(1)
        );

        // section_id — настоящий UUID раздела, а не строка «s1» из definition.
        verify(jdbc).queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                eq(VERSION), eq(SECTION), eq("Qq1"), eq("Вопрос"), eq("choice"),
                eq(1), anyString(), eq(false), isNull()
        );

        verify(jdbc).update(
                contains("INSERT INTO surveys.survey_question_options"),
                eq(QUESTION), eq("o1"), eq("Да"), eq(1), eq(false)
        );
        verify(jdbc).update(
                contains("INSERT INTO surveys.survey_question_options"),
                eq(QUESTION), eq("o2"), eq("Нет"), eq(2), eq(false)
        );
        verify(media).attachImage(QUESTION, ACCOUNT, survey.path("questions").get(0), true);
    }

    /** Да/Нет без явных вариантов — типовой случай yesno; флаг проверки — false. */
    @Test
    void yesNoWithoutOptionsGetsDefaultLabels() {
        ObjectNode survey = surveyWith("""
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "yesno"}]
                }
                """);

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(QUESTION);

        writer.writeProjections(VERSION, ACCOUNT, survey, false);

        verify(jdbc).update(
                contains("INSERT INTO surveys.survey_question_options"),
                eq(QUESTION), eq("o1"), eq("Да"), eq(1), eq(false)
        );
        verify(jdbc).update(
                contains("INSERT INTO surveys.survey_question_options"),
                eq(QUESTION), eq("o2"), eq("Нет"), eq(2), eq(false)
        );
        // Копия/вилка: размеры картинок повторно не проверяются.
        verify(media).attachImage(QUESTION, ACCOUNT, survey.path("questions").get(0), false);
    }

    /**
     * Yesno из конструктора с вариантами {@code ["", ""]}: пустые подписи —
     * это отсутствие вариантов, а не два безымянных варианта. В проекцию
     * должны попасть «Да»/«Нет»: иначе приложение показывает поле ввода, а
     * правило перехода по {@code optionIndex} не срабатывает.
     */
    @Test
    void yesNoWithBlankOptionLabelsGetsDefaultLabels() {
        assertYesNoLabels(List.of("Да", "Нет"), """
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "yesno",
                                 "options": ["", ""]}]
                }
                """);
    }

    /** Пробелы — та же пустота: у yesno всё равно «Да»/«Нет». */
    @Test
    void yesNoWithWhitespaceOptionLabelsGetsDefaultLabels() {
        assertYesNoLabels(List.of("Да", "Нет"), """
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "yesno",
                                 "options": [" ", ""]}]
                }
                """);
    }

    /** Свои подписи у yesno не перезаписываются. */
    @Test
    void yesNoWithCustomOptionLabelsKeepsThem() {
        assertYesNoLabels(List.of("Скорее да", "Скорее нет"), """
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "yesno",
                                 "options": ["Скорее да", "Скорее нет"]}]
                }
                """);
    }

    /**
     * Пустые варианты однотипного выбора (single → choice) не трогаем:
     * подстановка Да/Нет верна только для yesno, у choice это другой
     * дефект — его чинят в определении опроса.
     */
    @Test
    void singleWithBlankOptionLabelsIsNotRewritten() {
        assertYesNoLabels(List.of("", ""), """
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "single",
                                 "options": ["", ""]}]
                }
                """);
    }

    /** То же для multiple_choice: пустые подписи остаются как есть. */
    @Test
    void multipleChoiceWithBlankOptionLabelsIsNotRewritten() {
        assertYesNoLabels(List.of("", ""), """
                {
                  "questions": [{"id": "q1", "text": "Вопрос", "type": "multiple",
                                 "options": ["", ""]}]
                }
                """);
    }

    /** Коды вопросов уникальны, даже если в definition повторяется id. */
    @Test
    void duplicateQuestionIdsGetUniqueCodes() {
        ObjectNode survey = surveyWith("""
                {
                  "questions": [
                    {"id": "q1", "text": "Первый"},
                    {"id": "q1", "text": "Второй"}
                  ]
                }
                """);

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(QUESTION, QUESTION);

        writer.writeProjections(VERSION, ACCOUNT, survey, false);

        verify(jdbc).queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                eq(VERSION), isNull(), eq("Qq1"), eq("Первый"), eq("text"),
                eq(1), anyString(), eq(false), isNull()
        );
        verify(jdbc).queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                eq(VERSION), isNull(), eq("Qq1_2"), eq("Второй"), eq("text"),
                eq(2), anyString(), eq(false), isNull()
        );
    }

    /** Очистка перед перезаписью: сначала варианты, потом вопросы, потом разделы. */
    @Test
    void clearProjectionsDeletesInForeignKeyOrder() {
        writer.clearProjections(VERSION);

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).update(contains("DELETE FROM surveys.survey_question_options"), eq(VERSION));
        order.verify(jdbc).update(contains("DELETE FROM surveys.survey_template_questions"), eq(VERSION));
        order.verify(jdbc).update(contains("DELETE FROM surveys.survey_sections"), eq(VERSION));
    }

    /** base64-картинка не дублируется в config_jsonb; ссылка и остальное — остаются. */
    @Test
    void configJsonDropsInlineImageOnly() {
        ObjectMapper mapper = new ObjectMapper();

        ObjectNode withData = mapper.createObjectNode();
        withData.put("id", "q1");
        withData.put("text", "Вопрос");
        withData.put("image", "data:image/png;base64,AAAA");

        String stored = SurveyProjectionWriter.configJsonOf(withData);

        assertFalse(stored.contains("data:image"));
        assertTrue(stored.contains("\"text\":\"Вопрос\""));

        ObjectNode withLink = mapper.createObjectNode();
        withLink.put("text", "Вопрос");
        withLink.put("image", "https://example.test/a.png");

        assertEquals(withLink.toString(), SurveyProjectionWriter.configJsonOf(withLink));
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /**
     * Записать проекцию опроса с одним вопросом и проверить подписи
     * вариантов, ушедшие в INSERT.
     */
    private void assertYesNoLabels(List<String> expected, String json) {

        ObjectNode survey = surveyWith(json);

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_questions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(QUESTION);

        writer.writeProjections(VERSION, ACCOUNT, survey, false);

        assertEquals(expected, writtenLabels());
    }

    /** Подписи, ушедшие в INSERT вариантов, в порядке записи. */
    private List<String> writtenLabels() {

        ArgumentCaptor<String> labels = ArgumentCaptor.forClass(String.class);

        verify(jdbc, atLeastOnce()).update(
                contains("INSERT INTO surveys.survey_question_options"),
                any(), any(), labels.capture(), anyInt(), any()
        );

        return labels.getAllValues();
    }

    private static ObjectNode surveyWith(String json) {
        try {
            return (ObjectNode) new ObjectMapper().readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
