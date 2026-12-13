package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.ClinicianInstanceDto;
import org.backend.exception.ApiException;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест автора ответа (миграция 29).
 *
 * <h2>Что проверяется</h2>
 *
 * surveys.answers теперь хранит, кто последним сохранил ответ —
 * {@code author_account_id} (аккаунт) и {@code source} ({@code patient} /
 * {@code clinician}). Тест на живой {@code healthdiary_test} (реальная БД и
 * реальный {@link CryptoService}) проверяет полный цикл:
 *
 * <ol>
 *   <li>пациент отвечает — строка пишется с {@code source='patient'} и
 *       аккаунтом пациента;</li>
 *   <li>врач перезаписывает тот же вопрос (новый clientId) — последний
 *       ответ становится {@code source='clinician'} с аккаунтом врача;</li>
 *   <li>повторный ответ пациента с тем же clientId не создаёт дубликат;</li>
 *   <li>чтение кабинета врача ({@code ClinicianService.instance}) отдаёт
 *       {@code source} и {@code authorAccountId} последнего ответа;</li>
 *   <li>чужой пациент не может записать ответы в чужое прохождение (403).</li>
 * </ol>
 *
 * База — только {@code healthdiary_test}. Тест идёт в транзакции и
 * откатывается: после него в базе не остаётся ни строк.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class AnswerAuthorIT {

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private SurveyService surveyService;

    @Autowired
    private ClinicianService clinicianService;

    @Autowired
    private ScheduleTime scheduleTime;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID patientId;
    private UUID patientAccountId;
    private UUID clinicianAccountId;
    private UUID foreignPatientId;

    private UUID instanceId;
    private UUID instanceQuestionId;

    private OffsetDateTime startedAt;
    private OffsetDateTime patientAnsweredAt;
    private OffsetDateTime clinicianAnsweredAt;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет ответы, поэтому идёт только в healthdiary_test "
                        + "(см. application-test.properties)")
                .doesNotEndWith("/DB");

        patientId = insertUser("ИТ Автор");
        foreignPatientId = insertUser("ИТ Чужой автор");
        patientAccountId = insertAccount("patient");
        clinicianAccountId = insertAccount("clinician");
        linkAccountToPatient(patientAccountId, patientId);

        // Согласие пациента (миграция 44): без подтверждённой связи кабинет
        // не читает прохождение. Строка со статусом accepted по умолчанию.
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id)"
                + " VALUES (?, ?)", clinicianAccountId, patientId);

        UUID templateId = insertTemplate();
        UUID versionId = insertVersion(templateId);
        UUID questionId = insertQuestion(versionId);

        OffsetDateTime now = scheduleTime.now();
        startedAt = now.minusMinutes(10);
        patientAnsweredAt = now.minusMinutes(5);
        clinicianAnsweredAt = now.minusMinutes(2);

        instanceId = insertInstance(patientId, templateId, versionId);
        instanceQuestionId = insertInstanceQuestion(instanceId, versionId, questionId);
    }

    @Test
    void patientThenClinicianOverwriteIsTrackedAndReadable() {
        // 1. Пациент отвечает.
        AnswerDto patientAnswer = answer("болит голова", patientAnsweredAt, "client-patient-1");
        surveyService.saveAnswers(instanceId, List.of(patientAnswer), patientId, patientAccountId);

        assertThat(latestSource()).isEqualTo("patient");
        assertThat(latestAuthorAccountId()).isEqualTo(patientAccountId);
        assertThat(answerCount()).isEqualTo(1);

        // 2. Врач перезаписывает тот же вопрос (другой clientId).
        AnswerDto clinicianAnswer = answer("врач: болит сильнее", clinicianAnsweredAt, "client-clinician-1");
        surveyService.saveAnswersAsClinician(instanceId, List.of(clinicianAnswer), clinicianAccountId);

        assertThat(latestSource()).isEqualTo("clinician");
        assertThat(latestAuthorAccountId()).isEqualTo(clinicianAccountId);
        assertThat(answerCount()).isEqualTo(2);

        // 3. Повторный ответ пациента с тем же clientId не дублирует.
        surveyService.saveAnswers(instanceId, List.of(patientAnswer), patientId, patientAccountId);
        assertThat(answerCount()).isEqualTo(2);
        assertThat(latestSource()).isEqualTo("clinician");

        // 4. Чтение кабинета врача отдаёт source и authorAccountId последнего ответа.
        ClinicianInstanceDto instance = clinicianService.instance(clinicianAccountId, instanceId);
        assertThat(instance.questions()).hasSize(1);

        ClinicianInstanceDto.Question question = instance.questions().get(0);
        assertThat(question.source()).isEqualTo("clinician");
        assertThat(question.authorAccountId()).isEqualTo(clinicianAccountId);
        assertThat(question.answer()).isEqualTo("врач: болит сильнее");
    }

    @Test
    void foreignPatientCannotWriteAnswers() {
        AnswerDto answer = answer("чужой ответ", patientAnsweredAt, "client-foreign-1");

        assertThatThrownBy(() ->
                surveyService.saveAnswers(instanceId, List.of(answer), foreignPatientId, clinicianAccountId))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException api = (ApiException) e;
                    assertThat(api.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(api.message()).isEqualTo("Чужое прохождение опроса");
                });

        assertThat(answerCount()).isZero();
    }

    // ── Чтение состояния ответов ────────────────────────────────────

    private String latestSource() {
        return jdbc.queryForObject("""
                        SELECT source
                          FROM surveys.answers
                         WHERE instance_question_id = ?
                         ORDER BY answered_at DESC
                         LIMIT 1
                        """,
                String.class,
                instanceQuestionId
        );
    }

    private UUID latestAuthorAccountId() {
        return jdbc.queryForObject("""
                        SELECT author_account_id
                          FROM surveys.answers
                         WHERE instance_question_id = ?
                         ORDER BY answered_at DESC
                         LIMIT 1
                        """,
                UUID.class,
                instanceQuestionId
        );
    }

    private int answerCount() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.answers WHERE instance_question_id = ?",
                Integer.class,
                instanceQuestionId
        );
        return count == null ? 0 : count;
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private AnswerDto answer(String value, OffsetDateTime answeredAt, String clientId) {
        AnswerDto dto = new AnswerDto();
        dto.setSurveyInstanceQuestionId(instanceQuestionId);
        dto.setAnswerValue(value);
        dto.setAnsweredAt(answeredAt);
        dto.setClientId(clientId);
        dto.setAnswerKind("text");
        return dto;
    }

    private UUID insertUser(String name) {
        return jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, 'ИТ')
                        RETURNING id
                        """,
                UUID.class,
                name
        );
    }

    private UUID insertAccount(String subject) {
        return jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject)
                        VALUES ('local', ?)
                        RETURNING id
                        """,
                UUID.class,
                subject
        );
    }

    private void linkAccountToPatient(UUID accountId, UUID patient) {
        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id)
                        VALUES (?, ?)
                        """,
                accountId,
                patient
        );
    }

    private UUID insertTemplate() {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code)
                        VALUES ('ИТ Автор ответа', 'other', 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class
        );
    }

    private UUID insertVersion(UUID templateId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             status, respondent_code, published_at)
                        VALUES (?, 1, 'ИТ Автор ответа v1', 'other', 'published', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                Timestamp.valueOf(LocalDateTime.now().minusDays(20))
        );
    }

    private UUID insertQuestion(UUID versionId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, 'Q1', 'Как болит?', 'text', 1)
                        RETURNING id
                        """,
                UUID.class,
                versionId
        );
    }

    private UUID insertInstance(UUID patient, UUID templateId, UUID versionId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id,
                             started_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, 'active', 'complete', 1, 0)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                templateId,
                versionId,
                startedAt
        );
    }

    private UUID insertInstanceQuestion(UUID instance, UUID versionId, UUID questionId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, 1, 'Как болит?', 'text', 'unknown')
                        RETURNING id
                        """,
                UUID.class,
                instance,
                versionId,
                questionId
        );
    }
}
