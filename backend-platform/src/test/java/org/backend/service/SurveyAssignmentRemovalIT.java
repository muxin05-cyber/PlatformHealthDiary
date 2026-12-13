package org.backend.service;

import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест удаления опроса пациентом
 * ({@code DELETE /api/surveys/{templateId}/assignment}, пункт 3).
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>после удаления опрос исчезает из «Моих опросов»
 *       ({@link PatientSurveyService#mine});</li>
 *   <li>новые прохождения больше не создаются: назначение и расписание
 *       погашены, поэтому {@link SurveyInstanceGenerator} по ним не
 *       срабатывает;</li>
 *   <li>история остаётся: строки прохождений, снимки вопросов и ответы на
 *       месте (статистика врача не ломается);</li>
 *   <li>повторный DELETE и DELETE шаблона без назначения — успех без
 *       изменений (идемпотентность, на уровне сервиса исключения нет);</li>
 *   <li>несуществующий шаблон — 404 «Опрос не найден».</li>
 * </ul>
 *
 * База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SurveyAssignmentRemovalIT {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private AssignmentService assignments;

    @Autowired
    private PatientSurveyService patientSurveys;

    @Autowired
    private SurveyInstanceGenerator generator;

    private UUID patientAccount;
    private UUID patientId;
    private UUID clinicianAccount;

    private UUID template;
    private UUID version;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        patientAccount = insertAccount("it_remove_patient@test.ru");
        patientId = insertPatient("Иван", "Удаляев");
        link(patientAccount, patientId);
        grantRole(patientAccount, "patient");

        clinicianAccount = insertAccount("it_remove_doctor@test.ru");
        grantRole(clinicianAccount, "clinician");

        template = insertPublishedSurvey("Опрос на удаление", clinicianAccount);
        version = jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
                template
        );

        UUID question = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, 'Q1', 'Как самочувствие?', 'text', 1)
                        RETURNING id
                        """,
                UUID.class,
                version
        );

        UUID assignment = insertAssignment(template);
        // Полночь: генератор создаёт прохождение только на наступивший слот
        // сегодняшнего дня, и «наступившим» он считается при любом запуске.
        insertSchedule(assignment, "daily", "00:00");

        // Прошлое прохождение с ответом: после удаления всё это должно остаться.
        UUID instance = insertInstance(assignment, LocalDate.now(MSK).minusDays(3));

        UUID instanceQuestion = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, 1, 'Как самочувствие?', 'text', 'answered')
                        RETURNING id
                        """,
                UUID.class,
                instance,
                version,
                question
        );

        jdbc.update("""
                        INSERT INTO surveys.answers
                            (instance_question_id, template_question_id, answer_kind, value_text)
                        VALUES (?, ?, 'text', ?)
                        """,
                instanceQuestion,
                question,
                crypto.encrypt("Хорошо")
        );
    }

    // ── Удаление ────────────────────────────────────────────────────

    /** После удаления опрос не в ленте, новые прохождения не создаются, история на месте. */
    @Test
    void removalHidesSurveyAndStopsNewInstancesButKeepsHistory() {
        // До удаления генератор по этому назначению срабатывает. Время слота —
        // полночь: генератор создаёт прохождение только на наступивший слот
        // сегодняшнего дня, и «наступившим» он считается при любом запуске.
        int generatedBefore = generator.generate(
                patientId,
                scheduleToday(),
                scheduleToday().plusDays(3)
        );
        assertThat(generatedBefore).as("назначение действует до удаления").isEqualTo(1);

        int instancesBefore = countInstances();
        int answersBefore = countAnswers();

        assignments.removeOwnAssignment(patientAccount, template);

        assertThat(patientSurveys.mine(patientAccount))
                .as("опрос исчез из «Моих опросов»")
                .isEmpty();

        int generatedAfter = generator.generate(
                patientId,
                scheduleToday(),
                scheduleToday().plusDays(5)
        );
        assertThat(generatedAfter).as("по погашенному назначению прохождения не создаются").isZero();
        assertThat(countInstances()).as("новых прохождений не появилось").isEqualTo(instancesBefore);

        assertThat(countAnswers()).as("ответы за прошлое не удалены").isEqualTo(answersBefore);
        assertThat(instanceCountForTemplate())
                .as("история прохождений не тронута")
                .isEqualTo(instancesBefore);
        assertThat(completedInstances())
                .as("завершённое прохождение за прошлое на месте")
                .isEqualTo(1);

        assertThat(isAssignmentActive()).as("назначение погашено, а не удалено").isFalse();
        assertThat(activeSchedules()).as("расписание тоже погашено").isZero();
    }

    /** Повторное удаление и удаление опроса без назначения — без ошибки. */
    @Test
    void removalIsIdempotent() {
        assignments.removeOwnAssignment(patientAccount, template);

        assignments.removeOwnAssignment(patientAccount, template);

        // Существующий, но не назначенный этому пациенту шаблон — тоже успех:
        // для пациента он неотличим от уже удалённого.
        UUID otherTemplate = insertPublishedSurvey("Чужой для пациента", clinicianAccount);
        assignments.removeOwnAssignment(patientAccount, otherTemplate);

        assertThat(patientSurveys.mine(patientAccount)).isEmpty();
    }

    /** Несуществующий шаблон — 404 «Опрос не найден». */
    @Test
    void removalOfUnknownTemplateIs404() {
        assertThatThrownBy(() -> assignments.removeOwnAssignment(patientAccount, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException api = (ApiException) error;
                    assertThat(api.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.message()).isEqualTo("Опрос не найден");
                });
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private LocalDate scheduleToday() {
        return LocalDate.now(MSK);
    }

    private int countInstances() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ?",
                Integer.class,
                patientId
        );
    }

    private int instanceCountForTemplate() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ? AND template_id = ?",
                Integer.class,
                patientId,
                template
        );
    }

    /** Завершённые прохождения пациента по этому шаблону — история «за прошлое». */
    private int completedInstances() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances"
                        + " WHERE user_id = ? AND template_id = ? AND status = 'completed'",
                Integer.class,
                patientId,
                template
        );
    }

    private int countAnswers() {        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.answers a"
                        + " JOIN surveys.survey_instance_questions q ON q.id = a.instance_question_id"
                        + " JOIN surveys.survey_instances i ON i.id = q.instance_id"
                        + " WHERE i.user_id = ?",
                Integer.class,
                patientId
        );
    }

    private boolean isAssignmentActive() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT is_active FROM surveys.survey_assignments WHERE patient_id = ? AND survey_template_id = ?",
                Boolean.class,
                patientId,
                template
        ));
    }

    private int activeSchedules() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_assignment_schedules s"
                        + " JOIN surveys.survey_assignments a ON a.id = s.assignment_id"
                        + " WHERE a.patient_id = ? AND a.survey_template_id = ? AND s.is_active = true",
                Integer.class,
                patientId,
                template
        );
    }

    private UUID insertAccount(String email) {
        UUID id = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-remove-" + id,
                email == null ? null : crypto.encrypt(email)
        );

        return id;
    }

    private UUID insertPatient(String name, String surname) {
        return jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt(name),
                crypto.encrypt(surname)
        );
    }

    private void link(UUID accountId, UUID patient) {
        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id)
                        VALUES (?, ?)
                        """,
                accountId,
                patient
        );
    }

    private void grantRole(UUID accountId, String roleCode) {
        jdbc.update("""
                        INSERT INTO users.account_roles (account_id, role_code)
                        VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                accountId,
                roleCode
        );
    }

    private UUID insertPublishedSurvey(String title, UUID ownerAccountId) {
        UUID created = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             created_by_account_id)
                        VALUES (?, 'other', 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                ownerAccountId
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, ?, 'published', 'patient', now())
                        """,
                created,
                title
        );

        return created;
    }

    private UUID insertAssignment(UUID templateId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, is_active)
                        VALUES (?, ?, ?, 'latest_published', true)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                clinicianAccount
        );
    }

    private void insertSchedule(UUID assignmentId, String mode, String time) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, ?, ?::time, ?, true)
                        """,
                assignmentId,
                mode,
                time,
                MSK.getId()
        );
    }

    private UUID insertInstance(UUID assignmentId, LocalDate day) {
        OffsetDateTime startedAt = day.atTime(9, 0).atZone(MSK).toOffsetDateTime();

        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, 'completed', 'complete', 1, 1)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                version,
                assignmentId,
                startedAt,
                startedAt.plusMinutes(10)
        );
    }
}
