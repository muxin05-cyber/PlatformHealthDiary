package org.backend.service;

import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.SurveyQuestionDto;
import org.backend.dto.SurveyRuleDto;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ветвление опроса в пациентском API (v224).
 *
 * <p>Снимок прохождения ({@code surveys.survey_instance_questions}) секций и
 * рёбер не хранит — правила живут в {@code definition} версии шаблона.
 * Тест публикует опросы с реальными проекциями
 * ({@link SurveyProjectionWriter}: код {@code Q<id>}, порядок
 * {@code order_number}) и проверяет DTO, который отдаёт
 * {@link SurveyService} контроллеру:
 *
 * <ol>
 *   <li>ветвление Q1 «Да» → Q3: пришло ровно одно правило с кодами
 *       {@code Q1}/{@code Q3}, служебные {@code generatedSectionSequence}
 *       не попали;</li>
 *   <li>опрос без правил — пустой список;</li>
 *   <li>битый definition (не объект / rules не массив) — пустой список и
 *       обычные вопросы, без 500.</li>
 * </ol>
 *
 * База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class SurveyRoutingIT {

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private SurveyService surveyService;

    @Autowired
    private SurveyProjectionWriter projections;

    @Autowired
    private SurveyDefinitionCodec codec;

    @Autowired
    private ScheduleTime scheduleTime;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID patientId;

    @BeforeEach
    void seedPatient() {
        assertThat(datasourceUrl)
                .as("Правила читаются из healthdiary_test: см. application-test.properties")
                .doesNotEndWith("/DB");

        patientId = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES ('ИТ Ветвление', 'ИТ')
                        RETURNING id
                        """,
                UUID.class
        );
    }

    /**
     * Q1 single «Да/Нет»: «Да» → Q3 (Q2 выпадает), служебная цепочка
     * разделов Q1→Q2→Q3 не отдаётся.
     */
    @Test
    void branchingSurveyExposesAnswerRuleAndHidesGeneratedRules() {

        String definition = """
                {
                  "meta": {"title": "ИТ Ветвление"},
                  "sections": [{"id": 1, "title": "Раздел 1"}],
                  "questions": [
                    {"id": 1, "sectionId": 1, "text": "Вопрос 1",
                     "type": "single", "options": ["Да", "Нет"]},
                    {"id": 2, "sectionId": 1, "text": "Вопрос 2", "type": "text"},
                    {"id": 3, "sectionId": 1, "text": "Вопрос 3", "type": "text"}
                  ],
                  "rules": [
                    {"id": 1, "from": 1, "to": 3, "answer": "Да", "optionIndex": 0,
                     "isFromTop": false, "kind": "normal"},
                    {"id": 2, "from": 1, "to": 2, "answer": "", "optionIndex": null,
                     "isFromTop": true, "kind": "normal",
                     "generatedSectionSequence": true},
                    {"id": 3, "from": 2, "to": 3, "answer": "", "optionIndex": null,
                     "isFromTop": true, "kind": "normal",
                     "generatedSectionSequence": true}
                  ]
                }
                """;

        Survey survey = publishedSurvey("ИТ Ветвление", definition);
        UUID instanceId = insertInstance(survey, questionsOf(survey.versionId()));

        SurveyInstanceDto dto = surveyService.getSurvey(instanceId, patientId);

        assertThat(dto.getQuestions())
                .extracting(SurveyQuestionDto::getQuestionCode)
                .containsExactly("Q1", "Q2", "Q3");

        assertThat(dto.getRules()).hasSize(1);

        SurveyRuleDto rule = dto.getRules().get(0);
        assertThat(rule.fromQuestionCode()).isEqualTo("Q1");
        assertThat(rule.toQuestionCode()).isEqualTo("Q3");
        assertThat(rule.answer()).isEqualTo("Да");
        assertThat(rule.optionIndex()).isEqualTo(0);
        assertThat(rule.isFromTop()).isFalse();
        assertThat(rule.kind()).isEqualTo("normal");

        // Тот же проход через список: правила читаются пачкой и тоже приходят.
        SurveyInstanceDto fromList = surveyService.getTodaySurveys(patientId).stream()
                .filter(item -> item.getId().equals(instanceId))
                .findFirst()
                .orElseThrow();

        assertThat(fromList.getRules()).usingRecursiveComparison().isEqualTo(dto.getRules());
    }

    /** Опрос без {@code rules} отдаёт пустой список, а не null. */
    @Test
    void surveyWithoutRulesHasEmptyList() {

        String definition = """
                {
                  "meta": {"title": "ИТ Без ветвления"},
                  "sections": [{"id": 1, "title": "Раздел 1"}],
                  "questions": [
                    {"id": 1, "sectionId": 1, "text": "Вопрос 1", "type": "text"},
                    {"id": 2, "sectionId": 1, "text": "Вопрос 2", "type": "text"}
                  ]
                }
                """;

        Survey survey = publishedSurvey("ИТ Без ветвления", definition);
        UUID instanceId = insertInstance(survey, questionsOf(survey.versionId()));

        SurveyInstanceDto dto = surveyService.getSurvey(instanceId, patientId);

        assertThat(dto.getQuestions()).hasSize(2);
        assertThat(dto.getRules()).isEmpty();
    }

    /** Битый definition не роняет прохождение: вопросы есть, правил нет. */
    @Test
    void brokenDefinitionDoesNotBreakSurvey() {

        String definition = """
                {"questions": [{"id": 1}, {"id": 2}], "rules": "oops"}
                """;

        Survey survey = publishedSurvey("ИТ Битое определение", definition);
        UUID instanceId = insertInstance(survey, questionsOf(survey.versionId()));

        SurveyInstanceDto dto = surveyService.getSurvey(instanceId, patientId);

        assertThat(dto.getQuestions()).hasSize(2);
        assertThat(dto.getRules()).isEmpty();
    }

    /** definition — не объект (JSONB допускает скаляр): тоже пустой список. */
    @Test
    void definitionThatIsNotAnObjectGivesEmptyRules() {

        UUID templateId = insertTemplate("ИТ Скалярное определение");
        UUID versionId = insertVersion(templateId, "ИТ Скалярное определение", "\"oops\"");

        // Проекции пишем вручную: writeProjections ждёт объект опроса.
        UUID first = insertTemplateQuestion(versionId, "Q1", "Вопрос 1", "text", 1);
        UUID second = insertTemplateQuestion(versionId, "Q2", "Вопрос 2", "text", 2);

        UUID instanceId = insertInstance(
                new Survey(templateId, versionId),
                List.of(
                        new TemplateQuestion(first, "Q1", "Вопрос 1", "text", 1),
                        new TemplateQuestion(second, "Q2", "Вопрос 2", "text", 2)
                )
        );

        SurveyInstanceDto dto = surveyService.getSurvey(instanceId, patientId);

        assertThat(dto.getQuestions()).hasSize(2);
        assertThat(dto.getRules()).isEmpty();
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private Survey publishedSurvey(String title, String definition) {

        UUID templateId = insertTemplate(title);
        UUID versionId = insertVersion(templateId, title, definition);

        projections.writeProjections(versionId, null, codec.definitionObject(definition), false);

        // Как в SurveyPublicationService: сначала проекции, потом статус.
        jdbc.update("""
                        UPDATE surveys.survey_template_versions
                           SET status = 'published', published_at = now(), updated_at = now()
                         WHERE id = ?
                        """,
                versionId
        );

        return new Survey(templateId, versionId);
    }

    private UUID insertTemplate(String title) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code)
                        VALUES (?, 'other', 'ИТ', 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class,
                title
        );
    }

    private UUID insertVersion(UUID templateId, String title, String definition) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             category_label, status, definition, definition_schema,
                             respondent_code)
                        VALUES (?, 1, ?, 'other', 'ИТ', 'draft', ?::jsonb, 1, 'patient')
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title,
                definition
        );
    }

    private UUID insertTemplateQuestion(
            UUID versionId,
            String code,
            String text,
            String typeCode,
            int orderNumber
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, ?, ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                versionId,
                code,
                text,
                typeCode,
                orderNumber
        );
    }

    /** Вопросы версии в порядке {@code order_number} — как у проекций. */
    private List<TemplateQuestion> questionsOf(UUID versionId) {
        return jdbc.query("""
                        SELECT id, question_code, question_text_snapshot,
                               question_type_code, order_number
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                         ORDER BY order_number
                         """,
                (rs, rowNum) -> new TemplateQuestion(
                        rs.getObject("id", UUID.class),
                        rs.getString("question_code"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code"),
                        rs.getInt("order_number")
                ),
                versionId
        );
    }

    /** Прохождение и его снимок вопросов (секций в снимке нет). */
    private UUID insertInstance(Survey survey, List<TemplateQuestion> questions) {

        UUID instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at,
                             status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, 'active', 'complete', ?, 0)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                survey.templateId(),
                survey.versionId(),
                OffsetDateTime.now(ZoneOffset.UTC),
                questions.size()
        );

        for (TemplateQuestion question : questions) {
            jdbc.update("""
                            INSERT INTO surveys.survey_instance_questions
                                (instance_id, template_version_id, template_question_id,
                                 occurrence_number, order_number, question_text_snapshot,
                                 question_type_snapshot, display_status)
                            VALUES (?, ?, ?, 1, ?, ?, ?, 'unknown')
                            """,
                    instanceId,
                    survey.versionId(),
                    question.id(),
                    question.orderNumber(),
                    question.text(),
                    question.typeCode()
            );
        }

        return instanceId;
    }

    private record Survey(UUID templateId, UUID versionId) {
    }

    private record TemplateQuestion(
            UUID id,
            String code,
            String text,
            String typeCode,
            int orderNumber
    ) {
    }
}
