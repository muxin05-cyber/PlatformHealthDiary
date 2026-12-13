package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.security.CryptoService;
import org.backend.security.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Вопрос «Да/Нет» ({@code yes_no}) с пустыми подписями вариантов: проекция,
 * выдача пациенту и ремонт уже опубликованных опросов (миграция 42).
 *
 * <h2>Почему это баг</h2>
 *
 * Конструктор присылает для yesno варианты {@code ["", ""]}. Подстановка
 * «Да»/«Нет» срабатывала только на <b>пустом</b> списке вариантов, а список из
 * пустых строк пустым не считается: в {@code surveys.survey_question_options}
 * попадали две подписи {@code ''}. Приложение получало пустые варианты,
 * показывало поле ввода вместо выбора, правило перехода по {@code optionIndex}
 * не срабатывало — опрос завершался досрочно.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li><b>Сохранение</b>: опрос с yesno {@code ["", ""]} пишется
 *       {@link SurveyProjectionWriter} — в проекции «Да»/«Нет»;</li>
 *   <li><b>Выдача</b>: {@code GET /api/surveys/{id}} (настоящий HTTP-запрос с
 *       токеном пациента) отдаёт {@code options: ["Да","Нет"]} и правило с
 *       {@code optionIndex};</li>
 *   <li><b>Ремонт</b>: опрос, опубликованный до исправления (в проекции пустые
 *       подписи, у одного вопроса вариантов нет вовсе), миграция
 *       {@code 42_yesno_projection_repair.sql} чинит в БД, второй прогон
 *       ничего не меняет;</li>
 *   <li>миграция не трогает свои подписи yes_no и пустые подписи choice.</li>
 * </ul>
 *
 * <h2>Почему тест не {@code @Transactional}</h2>
 *
 * Выдача проверяется настоящим HTTP-запросом: он исполняется в другом потоке и
 * незакоммиченных строк тестовой транзакции не видит. Поэтому тест пишет в базу
 * по-настоящему, а за собой убирает в {@link #cleanup()}; база — только
 * {@code healthdiary_test} (профиль {@code test}), и от {@code /DB} тест
 * отказывается работать.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class YesNoProjectionIT {

    /** Файл миграции: тест запускается из {@code backend-platform}. */
    private static final Path MIGRATION =
            Path.of("..", "db", "migrations", "42_yesno_projection_repair.sql");

    private static final String YES = "Да";
    private static final String NO = "Нет";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private SurveyProjectionWriter projections;

    @Autowired
    private SurveyDefinitionCodec codec;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Созданное тестом: убирается в {@link #cleanup()}. */
    private final List<UUID> templateIds = new ArrayList<>();
    private final List<UUID> accountIds = new ArrayList<>();
    private final List<UUID> patientIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");
    }

    // ── Сохранение и выдача ─────────────────────────────────────────

    /**
     * Yesno с {@code ["", ""]} в определении: сохранение даёт в проекции
     * «Да»/«Нет», а пациент видит варианты и правило перехода по индексу.
     */
    @Test
    void savedYesNoWithBlankOptionsIsServedWithYesNoAndRules() {

        Patient patient = createPatient("it_yesno_save");

        String definition = """
                {
                  "meta": {"title": "ИТ Да/Нет"},
                  "sections": [{"id": 1, "title": "Раздел 1"}],
                  "questions": [
                    {"id": 1, "sectionId": 1, "text": "Болит голова?",
                     "type": "yesno", "options": ["", ""]},
                    {"id": 2, "sectionId": 1, "text": "Комментарий", "type": "text"}
                  ],
                  "rules": [
                    {"id": 1, "from": 1, "to": 2, "answer": "Да", "optionIndex": 0,
                     "isFromTop": false, "kind": "normal"}
                  ]
                }
                """;

        UUID templateId = insertTemplate("ИТ Да/Нет сохранение");
        UUID versionId = insertVersion(templateId, "ИТ Да/Нет сохранение", definition);

        // Сохранение опроса: проекции пишет код, а не тест.
        projections.writeProjections(versionId, null, codec.definitionObject(definition), false);
        markPublished(versionId);

        List<TemplateQuestion> questions = questionsOf(versionId);
        UUID instanceId = insertInstance(templateId, versionId, patient.patientId(), questions);

        assertThat(projectedLabels(questions.get(0).id()))
                .as("yes_no с вариантами [\"\", \"\"] — в проекции «Да»/«Нет»")
                .containsExactly(YES, NO);

        JsonNode body = getSurvey(patient.token(), instanceId);

        assertThat(body.get("questions")).hasSize(2);
        assertThat(optionLabels(body.get("questions").get(0)))
                .as("выдача пациенту: варианты Да/Нет")
                .containsExactly(YES, NO);
        assertThat(optionLabels(body.get("questions").get(1)))
                .as("у текстового вопроса вариантов нет")
                .isEmpty();

        assertThat(body.get("rules")).as("правило перехода не потерялось").hasSize(1);

        JsonNode rule = body.get("rules").get(0);
        assertThat(rule.get("fromQuestionCode").asText()).isEqualTo("Q1");
        assertThat(rule.get("toQuestionCode").asText()).isEqualTo("Q2");
        assertThat(rule.get("answer").asText()).isEqualTo(YES);
        assertThat(rule.get("optionIndex").asInt()).as("optionIndex 0 — «Да»").isZero();
        assertThat(rule.get("isFromTop").asBoolean()).isFalse();
        assertThat(rule.get("kind").asText()).isEqualTo("normal");
    }

    /**
     * Опубликованный до исправления опрос: в проекции пустые подписи.
     *
     * Выдача уже отдаёт «Да»/«Нет» (чтение подставляет их само), а миграция 42
     * чинит строки в БД — ровно те, что битые; повторный прогон не меняет
     * ничего.
     */
    @Test
    void legacySurveyWithBlankYesNoIsRepairedByMigrationTwice() throws Exception {

        Patient patient = createPatient("it_yesno_legacy");

        // Так выглядит проекция, которую создала версия без исправления:
        // у yes_no подписи '', у Q4 вариантов нет вовсе.
        UUID templateId = insertTemplate("ИТ Да/Нет ремонт");
        UUID versionId = insertVersion(templateId, "ИТ Да/Нет ремонт", """
                {
                  "meta": {"title": "ИТ Да/Нет ремонт"},
                  "questions": [
                    {"id": 1, "text": "Болит голова?", "type": "yesno"},
                    {"id": 2, "text": "Стало легче?", "type": "yesno"},
                    {"id": 3, "text": "Что беспокоит?", "type": "single"},
                    {"id": 4, "text": "Была тошнота?", "type": "yesno"}
                  ],
                  "rules": [
                    {"id": 1, "from": 2, "to": 1, "answer": "Нет", "optionIndex": 1,
                     "isFromTop": false, "kind": "normal"}
                  ]
                }
                """);

        UUID blankYesNo = insertTemplateQuestion(versionId, "Q1", "Болит голова?", "yes_no", 1);
        UUID customYesNo = insertTemplateQuestion(versionId, "Q2", "Стало легче?", "yes_no", 2);
        UUID blankChoice = insertTemplateQuestion(versionId, "Q3", "Что беспокоит?", "choice", 3);
        UUID emptyYesNo = insertTemplateQuestion(versionId, "Q4", "Была тошнота?", "yes_no", 4);

        insertOption(blankYesNo, "o1", "", 1);
        insertOption(blankYesNo, "o2", "", 2);

        insertOption(customYesNo, "o1", "Скорее да", 1);
        insertOption(customYesNo, "o2", "Скорее нет", 2);

        // choice с пустыми подписями — другой дефект, миграция его не трогает.
        insertOption(blankChoice, "o1", "", 1);
        insertOption(blankChoice, "o2", "", 2);

        markPublished(versionId);
        UUID instanceId = insertInstance(templateId, versionId, patient.patientId(), questionsOf(versionId));

        assertThat(projectedLabels(blankYesNo))
                .as("до миграции в проекции пустые подписи")
                .containsExactly("", "");

        // Выдача не зависит от того, применена ли миграция.
        JsonNode before = getSurvey(patient.token(), instanceId);

        assertThat(optionLabels(before.get("questions").get(0)))
                .as("даже без миграции пациент видит Да/Нет")
                .containsExactly(YES, NO);
        assertThat(optionLabels(before.get("questions").get(2)))
                .as("пустые подписи choice не переписываются на Да/Нет")
                .containsExactly("", "");
        assertThat(optionLabels(before.get("questions").get(3)))
                .as("yes_no без вариантов тоже Да/Нет")
                .containsExactly(YES, NO);
        assertThat(before.get("rules").get(0).get("optionIndex").asInt()).isEqualTo(1);

        assertThat(Files.exists(MIGRATION))
                .as("файл миграции на месте: %s", MIGRATION.toAbsolutePath())
                .isTrue();

        applyMigration();

        assertThat(projectedLabels(blankYesNo))
                .as("миграция подставила Да/Нет в проекцию")
                .containsExactly(YES, NO);
        assertThat(projectedLabels(customYesNo))
                .as("свои подписи yes_no не перезаписываются")
                .containsExactly("Скорее да", "Скорее нет");
        assertThat(projectedLabels(blankChoice))
                .as("choice миграция не трогает")
                .containsExactly("", "");
        assertThat(projectedLabels(emptyYesNo))
                .as("вопросу yes_no без вариантов дописаны оба")
                .containsExactly(YES, NO);

        Map<String, List<String>> afterFirstRun = projectionSnapshot(versionId);

        // Второй прогон: ни вставок, ни изменений — миграция идемпотентна.
        applyMigration();

        assertThat(projectionSnapshot(versionId))
                .as("повторный прогон миграции ничего не меняет")
                .isEqualTo(afterFirstRun);

        // Опубликованный опрос после ремонта: варианты и правило на месте.
        JsonNode after = getSurvey(patient.token(), instanceId);

        assertThat(optionLabels(after.get("questions").get(0))).containsExactly(YES, NO);
        assertThat(after.get("rules")).hasSize(1);
        assertThat(after.get("rules").get(0).get("optionIndex").asInt()).isEqualTo(1);
    }

    // ── Пациентский API ─────────────────────────────────────────────

    /** {@code GET /api/surveys/{id}} токеном пациента — как его зовёт приложение. */
    private JsonNode getSurvey(String token, UUID instanceId) {

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<JsonNode> response = rest.exchange(
                base() + "/api/surveys/" + instanceId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                JsonNode.class
        );

        assertThat(response.getStatusCode()).as("прохождение пациента отдано").isEqualTo(HttpStatus.OK);

        return response.getBody();
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private static List<String> optionLabels(JsonNode question) {

        List<String> labels = new ArrayList<>();

        for (JsonNode option : question.path("options")) {
            labels.add(option.asText());
        }

        return labels;
    }

    // ── Миграция 42 ─────────────────────────────────────────────────

    /** Применить файл миграции так же, как его гоняют на базе. */
    private void applyMigration() throws Exception {

        String script = Files.readString(MIGRATION, StandardCharsets.UTF_8);

        jdbc.execute(withoutTransactionControl(script));
    }

    /**
     * Текст миграции без {@code BEGIN;}/{@code COMMIT;}: тест исполняет его в
     * автокоммите JdbcTemplate, а транзакцию открывать снаружи незачем.
     */
    static String withoutTransactionControl(String script) {

        StringBuilder result = new StringBuilder();

        for (String line : script.split("\\R")) {
            String trimmed = line.trim();

            if (trimmed.equalsIgnoreCase("BEGIN;") || trimmed.equalsIgnoreCase("COMMIT;")) {
                continue;
            }

            result.append(line).append('\n');
        }

        return result.toString();
    }

    /** Строки проекции версии: «вопрос/вариант/порядок» → подписи. */
    private Map<String, List<String>> projectionSnapshot(UUID versionId) {

        Map<String, List<String>> snapshot = new LinkedHashMap<>();

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT q.question_code, o.option_code, o.order_number, o.label
                  FROM surveys.survey_template_questions q
                  JOIN surveys.survey_question_options o ON o.template_question_id = q.id
                 WHERE q.template_version_id = ?
                 ORDER BY q.order_number, o.order_number
                """, versionId);

        for (Map<String, Object> row : rows) {
            String key = row.get("question_code") + "/" + row.get("option_code")
                    + "/" + row.get("order_number");

            snapshot.computeIfAbsent(key, k -> new ArrayList<>()).add(String.valueOf(row.get("label")));
        }

        return snapshot;
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private record Patient(UUID accountId, UUID patientId, String token) {
    }

    private record TemplateQuestion(UUID id, String code, String text, String typeCode, int orderNumber) {
    }

    /** Аккаунт, пациент, связь и токен — как у настоящего пациента. */
    private Patient createPatient(String emailPrefix) {

        UUID accountId = UUID.randomUUID();
        String email = emailPrefix + "_" + accountId.toString().substring(0, 8) + "@test.ru";

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                accountId,
                "it-yesno-" + accountId,
                crypto.encrypt(email)
        );

        accountIds.add(accountId);

        UUID patientId = jdbc.queryForObject("""
                        INSERT INTO users.users (id, name, surname)
                        VALUES (?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                accountId,
                crypto.encrypt("ИТ"),
                crypto.encrypt("ДаНет")
        );

        patientIds.add(patientId);

        jdbc.update("""
                        INSERT INTO users.account_roles (account_id, role_code)
                        VALUES (?, 'patient')
                        ON CONFLICT DO NOTHING
                        """,
                accountId
        );

        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id)
                        VALUES (?, ?)
                        """,
                accountId,
                patientId
        );

        return new Patient(accountId, patientId, tokenService.issue(accountId));
    }

    private UUID insertTemplate(String title) {

        UUID templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code)
                        VALUES (?, 'other', 'ИТ', 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class,
                title
        );

        templateIds.add(templateId);
        return templateId;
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

    /** Как в SurveyPublicationService: сначала проекции, потом статус. */
    private void markPublished(UUID versionId) {

        jdbc.update("""
                        UPDATE surveys.survey_template_versions
                           SET status = 'published', published_at = now(), updated_at = now()
                         WHERE id = ?
                        """,
                versionId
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

    private void insertOption(UUID templateQuestionId, String code, String label, int orderNumber) {

        jdbc.update("""
                        INSERT INTO surveys.survey_question_options
                            (template_question_id, option_code, label, order_number)
                        VALUES (?, ?, ?, ?)
                        """,
                templateQuestionId,
                code,
                label,
                orderNumber
        );
    }

    /** Подписи вариантов вопроса в проекции (порядок {@code order_number}). */
    private List<String> projectedLabels(UUID templateQuestionId) {

        return jdbc.queryForList("""
                        SELECT label
                          FROM surveys.survey_question_options
                         WHERE template_question_id = ?
                         ORDER BY order_number
                        """,
                String.class,
                templateQuestionId
        );
    }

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

    /** Прохождение и его снимок вопросов — как генератор прохождений. */
    private UUID insertInstance(
            UUID templateId,
            UUID versionId,
            UUID patientId,
            List<TemplateQuestion> questions
    ) {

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
                templateId,
                versionId,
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
                    versionId,
                    question.id(),
                    question.orderNumber(),
                    question.text(),
                    question.typeCode()
            );
        }

        return instanceId;
    }

    // ── Уборка ──────────────────────────────────────────────────────

    @AfterAll
    void cleanup() {

        for (UUID templateId : templateIds) {

            jdbc.update("""
                    DELETE FROM surveys.survey_instance_questions
                     WHERE instance_id IN (
                           SELECT id FROM surveys.survey_instances WHERE template_id = ?)
                    """, templateId);
            jdbc.update("DELETE FROM surveys.survey_instances WHERE template_id = ?", templateId);

            jdbc.update("""
                    DELETE FROM surveys.survey_question_options o
                     USING surveys.survey_template_questions q,
                           surveys.survey_template_versions v
                     WHERE o.template_question_id = q.id
                       AND q.template_version_id = v.id
                       AND v.survey_template_id = ?
                    """, templateId);
            jdbc.update("""
                    DELETE FROM surveys.survey_template_questions q
                     USING surveys.survey_template_versions v
                     WHERE q.template_version_id = v.id
                       AND v.survey_template_id = ?
                    """, templateId);
            jdbc.update("""
                    DELETE FROM surveys.survey_sections s
                     USING surveys.survey_template_versions v
                     WHERE s.template_version_id = v.id
                       AND v.survey_template_id = ?
                    """, templateId);
            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
        }

        for (UUID patientId : patientIds) {
            // FK связи аккаунт↔пациент — ON DELETE RESTRICT.
            jdbc.update("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);
            jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);
        }

        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.sessions WHERE account_id = ?", accountId);
            jdbc.update("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
            jdbc.update("DELETE FROM users.account_patient_links WHERE account_id = ?", accountId);
            jdbc.update("DELETE FROM users.accounts WHERE id = ?", accountId);
        }
    }
}
