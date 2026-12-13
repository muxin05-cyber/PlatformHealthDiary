package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.dto.SurveyDefinitionDto;
import org.backend.dto.SurveyDraftSummaryDto;
import org.backend.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Настройки адаптивного режима в конструкторе (миграция 35) на живой базе
 * {@code healthdiary_test}.
 *
 * <p>Проверяется контракт сохранения и чтения:
 * <ul>
 *   <li>{@code POST /api/constructor/surveys} (createDraft) сохраняет
 *       {@code meta.repeatMode/repeatCycleDays/repeatLowScorePercent} в
 *       колонки шаблона;</li>
 *   <li>{@code GET /api/constructor/surveys/{id}} (getDefinition) отдаёт их
 *       отдельными полями DTO, не меняя {@code definition};</li>
 *   <li>{@code PUT} без ключей режима НЕ сбрасывает настройку (клиент, ещё не
 *       знающий о режиме, не должен её выключать);</li>
 *   <li>некорректный период — {@code 400}, настройка не меняется.</li>
 * </ul>
 *
 * <p>Тест идёт в транзакции и откатывается.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class ConstructorRepeatSettingsIT {

    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConstructorSurveyService service;

    private UUID accountId;

    @BeforeEach
    void seed() {

        assertThat(datasourceUrl)
                .as("Настройки режима проверяются в живой базе, поэтому тест идёт "
                        + "только в healthdiary_test")
                .doesNotEndWith("/DB");

        accountId = jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject)
                        VALUES ('test', ?)
                        RETURNING id
                        """,
                UUID.class,
                "repeat-settings-" + UUID.randomUUID()
        );
    }

    @Test
    void createDraftStoresRepeatSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ режим",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":30,\"repeatLowScorePercent\":40}"
        ));

        assertThat(repeatSettings(draft.id()))
                .containsExactly("adaptive", 30, 40);

        // GET отдаёт настройки полями DTO; сам definition сервер не дополняет
        // и не переписывает — в нём остаётся ровно то, что прислал клиент.
        SurveyDefinitionDto definition = service.getDefinition(accountId, draft.id());

        assertThat(definition.repeatMode()).isEqualTo("adaptive");
        assertThat(definition.repeatCycleDays()).isEqualTo(30);
        assertThat(definition.repeatLowScorePercent()).isEqualTo(40);
        assertThat(definition.definition().path("questions")).hasSize(1);

        // Режим по умолчанию — выключен, и в definition ключей режима нет:
        // настройка живёт в колонках шаблона, а не в JSON.
        SurveyDraftSummaryDto standard = service.createDraft(accountId, payload("ИТ по умолчанию", ""));
        assertThat(repeatSettings(standard.id())).containsExactly("standard", 7, 50);

        SurveyDefinitionDto standardDefinition = service.getDefinition(accountId, standard.id());
        assertThat(standardDefinition.definition().path("meta").path("repeatMode").isMissingNode())
                .as("сервер не дописывает настройки режима в definition")
                .isTrue();
    }

    @Test
    void saveDraftWithoutRepeatKeysKeepsSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ режим",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":30,\"repeatLowScorePercent\":40}"
        ));

        // Клиент, не знающий о режиме, присылает обычный payload без ключей.
        service.saveDraft(accountId, draft.id(), payload("ИТ режим, новое название", ""));

        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 30, 40);
    }

    @Test
    void saveDraftWithRepeatKeysUpdatesSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ режим",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":30,\"repeatLowScorePercent\":40}"
        ));

        service.saveDraft(accountId, draft.id(), payload(
                "ИТ режим",
                "{\"repeat\":{\"mode\":\"standard\",\"cycleDays\":14,\"lowScorePercent\":60}}"
        ));

        assertThat(repeatSettings(draft.id())).containsExactly("standard", 14, 60);
    }

    @Test
    void invalidRepeatPeriodIs400AndKeepsSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ режим",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":30,\"repeatLowScorePercent\":40}"
        ));

        assertThatThrownBy(() -> service.saveDraft(accountId, draft.id(), payload(
                "ИТ режим",
                "{\"repeatCycleDays\":0}"
        )))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(repeatSettings(draft.id()))
                .as("некорректное сохранение не меняет настройку")
                .containsExactly("adaptive", 30, 40);
    }

    // ── Абсолютный порог «низкого» балла (миграция 38) ──────────────

    /**
     * Абсолютный порог сохраняется вместе с остальными настройками режима и
     * отдаётся отдельным полем DTO. По умолчанию (ключ не прислан) — {@code
     * null}, то есть проценты: поведение уже опубликованных опросов не
     * меняется.
     */
    @Test
    void createDraftStoresAbsoluteThreshold() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ абсолютный порог",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14,"
                        + "\"repeatLowScorePercent\":30,\"repeatLowScoreAbsolute\":3}"
        ));

        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 14, 30);
        assertThat(repeatAbsolute(draft.id())).isEqualTo(3);

        SurveyDefinitionDto definition = service.getDefinition(accountId, draft.id());

        assertThat(definition.repeatLowScoreAbsolute()).isEqualTo(3);
        assertThat(definition.repeatLowScorePercent())
                .as("процент остаётся в настройках для случая, когда порог очистят")
                .isEqualTo(30);

        SurveyDraftSummaryDto standard = service.createDraft(accountId, payload("ИТ проценты", ""));

        assertThat(repeatAbsolute(standard.id())).isNull();
        assertThat(service.getDefinition(accountId, standard.id()).repeatLowScoreAbsolute()).isNull();
    }

    /** {@code PUT} без ключа абсолютного порога не сбрасывает его. */
    @Test
    void saveDraftWithoutAbsoluteKeyKeepsThreshold() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ абсолютный порог",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14,"
                        + "\"repeatLowScorePercent\":30,\"repeatLowScoreAbsolute\":3}"
        ));

        // Клиент знает о режиме (присылает остальные ключи), но о пороге — нет.
        service.saveDraft(accountId, draft.id(), payload(
                "ИТ абсолютный порог, новое название",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":21,\"repeatLowScorePercent\":40}"
        ));

        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 21, 40);
        assertThat(repeatAbsolute(draft.id()))
                .as("ключ не прислан — абсолютный порог остаётся прежним")
                .isEqualTo(3);
    }

    /**
     * Частичный payload (только абсолютный порог) не сбрасывает остальные
     * настройки режима: отсутствующие поля берутся из шаблона, а не из
     * значений по умолчанию.
     */
    @Test
    void saveDraftWithAbsoluteOnlyKeepsOtherSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ абсолютный порог",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14,"
                        + "\"repeatLowScorePercent\":30,\"repeatLowScoreAbsolute\":3}"
        ));

        service.saveDraft(accountId, draft.id(), payload(
                "ИТ абсолютный порог", "{\"repeatLowScoreAbsolute\":4}"));

        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 14, 30);
        assertThat(repeatAbsolute(draft.id())).isEqualTo(4);
    }

    /**
     * Явный {@code null} возвращает опрос к процентам: колонка очищается,
     * процент и остальные настройки остаются как были.
     */
    @Test
    void saveDraftWithExplicitNullClearsAbsoluteThreshold() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ абсолютный порог",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14,"
                        + "\"repeatLowScorePercent\":30,\"repeatLowScoreAbsolute\":3}"
        ));

        service.saveDraft(accountId, draft.id(), payload(
                "ИТ абсолютный порог", "{\"repeatLowScoreAbsolute\":null}"));

        assertThat(repeatAbsolute(draft.id())).isNull();
        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 14, 30);
    }

    /** Некорректный абсолютный порог — {@code 400}, настройка не меняется. */
    @Test
    void invalidAbsoluteThresholdIs400AndKeepsSettings() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payload(
                "ИТ абсолютный порог",
                "{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14,"
                        + "\"repeatLowScorePercent\":30,\"repeatLowScoreAbsolute\":3}"
        ));

        for (String json : new String[]{
                "{\"repeatLowScoreAbsolute\":-1}",
                "{\"repeatLowScoreAbsolute\":1001}",
                "{\"repeatLowScoreAbsolute\":\"abc\"}",
                "{\"repeatLowScoreAbsolute\":2.5}"
        }) {
            assertThatThrownBy(() -> service.saveDraft(
                    accountId, draft.id(), payload("ИТ абсолютный порог", json)))
                    .as(json)
                    .isInstanceOf(ApiException.class)
                    .satisfies(error -> assertThat(((ApiException) error).status())
                            .isEqualTo(HttpStatus.BAD_REQUEST));
        }

        assertThat(repeatAbsolute(draft.id()))
                .as("некорректное сохранение не меняет настройку")
                .isEqualTo(3);
        assertThat(repeatSettings(draft.id())).containsExactly("adaptive", 14, 30);
    }

    // ── Порог повтора у вопроса (v255) ──────────────────────────────

    /**
     * Тип и значение порога у вопроса сохраняются в определении как есть:
     * сервер не переписывает {@code definition}, а отбор читает эти поля из
     * него ({@link SurveyRepeatSelector}). Legacy-определение без типа
     * ({@code repeatThreshold: 0} — «повторять всегда», v249) остаётся
     * допустимым, чтобы сохранение старых опросов не падало.
     */
    @Test
    void questionRepeatThresholdIsStored() {

        SurveyDraftSummaryDto draft = service.createDraft(accountId, payloadWithQuestion(
                "ИТ порог вопроса",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"scaleMin\":0,\"scaleMax\":10,"
                        + "\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":3}"
        ));

        SurveyDefinitionDto definition = service.getDefinition(accountId, draft.id());

        assertThat(definition.definition().path("questions").get(0)
                .path("repeatThresholdMode").asText()).isEqualTo("absolute");
        assertThat(definition.definition().path("questions").get(0)
                .path("repeatThreshold").asInt()).isEqualTo(3);

        // Процентный режим и legacy-определение без типа.
        SurveyDraftSummaryDto percent = service.createDraft(accountId, payloadWithQuestion(
                "ИТ процент вопроса",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":40}"
        ));
        assertThat(service.getDefinition(accountId, percent.id()).definition()
                .path("questions").get(0).path("repeatThreshold").asInt()).isEqualTo(40);

        SurveyDraftSummaryDto legacy = service.createDraft(accountId, payloadWithQuestion(
                "ИТ legacy порог",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThreshold\":0}"
        ));
        assertThat(service.getDefinition(accountId, legacy.id()).definition()
                .path("questions").get(0).path("repeatThreshold").asInt()).isEqualTo(0);
    }

    /**
     * Некорректный тип или значение порога вопроса — {@code 400} до записи
     * (валидация {@link SurveyRepeatSettings#validateQuestionThresholds}).
     */
    @Test
    void invalidQuestionRepeatThresholdIs400() {

        for (String question : new String[]{
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"sometimes\",\"repeatThreshold\":40}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":0}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":101}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":-1}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":1001}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":\"abc\"}",
                "{\"id\":1,\"sectionId\":1,\"text\":\"Вопрос\",\"type\":\"scale\","
                        + "\"repeatThreshold\":150}"
        }) {
            assertThatThrownBy(() -> service.createDraft(
                    accountId, payloadWithQuestion("ИТ порог вопроса", question)))
                    .as(question)
                    .isInstanceOf(ApiException.class)
                    .satisfies(error -> assertThat(((ApiException) error).status())
                            .isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private Object[] repeatSettings(UUID templateId) {
        return jdbc.queryForObject(
                """
                        SELECT repeat_mode, repeat_cycle_days, repeat_low_score_percent
                          FROM surveys.survey_templates
                         WHERE id = ?
                        """,
                (rs, rowNum) -> new Object[]{
                        rs.getString("repeat_mode"),
                        rs.getInt("repeat_cycle_days"),
                        rs.getInt("repeat_low_score_percent")
                },
                templateId
        );
    }

    /** Абсолютный порог «низкого» балла (миграция 38); {@code null} — проценты. */
    private Integer repeatAbsolute(UUID templateId) {
        return jdbc.queryForObject(
                "SELECT repeat_low_score_absolute FROM surveys.survey_templates WHERE id = ?",
                Integer.class,
                templateId
        );
    }

    /**
     * Payload конструктора: один раздел и один вопрос; {@code metaExtra} —
     * JSON-поля блока {@code meta}, которые нужно добавить.
     */
    private ObjectNode payload(String title, String metaExtra) {

        ObjectNode meta = mapper.createObjectNode();
        meta.put("title", title);
        meta.put("access", "closed");

        if (!metaExtra.isBlank()) {
            try {
                meta.setAll((ObjectNode) mapper.readTree(metaExtra));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        ObjectNode section = mapper.createObjectNode();
        section.put("id", 1);
        section.put("title", "Раздел");

        ObjectNode question = mapper.createObjectNode();
        question.put("id", 1);
        question.put("text", "Вопрос");
        question.put("type", "text");
        question.put("sectionId", 1);

        ArrayNode sections = mapper.createArrayNode().add(section);
        ArrayNode questions = mapper.createArrayNode().add(question);

        ObjectNode survey = mapper.createObjectNode();
        survey.set("meta", meta);
        survey.set("sections", sections);
        survey.set("questions", questions);
        survey.set("rules", mapper.createArrayNode());

        return survey;
    }

    /**
     * Payload конструктора с одним вопросом, заданным JSON-строкой: так
     * проверяются поля, которых нет в базовом {@link #payload} (порог повтора
     * у вопроса, v255).
     */
    private ObjectNode payloadWithQuestion(String title, String questionJson) {

        ObjectNode survey = payload(title, "{\"repeatMode\":\"adaptive\"}");

        try {
            survey.set("questions", mapper.readTree("[" + questionJson + "]"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        return survey;
    }
}
