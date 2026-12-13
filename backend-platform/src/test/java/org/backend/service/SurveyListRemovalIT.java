package org.backend.service;

import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Удалённый пациентом опрос исчезает из списка прохождений
 * ({@code GET /api/surveys} и {@code GET /api/surveys/today}), но не из
 * истории.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>после {@code DELETE /api/surveys/{templateId}/assignment}
 *       ({@link AssignmentService#removeOwnAssignment}) прохождения удалённого
 *       опроса исчезают из {@link SurveyService#getSurveys} и
 *       {@link SurveyService#getTodaySurveys};</li>
 *   <li>прохождения активного опроса остаются;</li>
 *   <li>прохождение без назначения ({@code assignment_id IS NULL} — публичный/
 *       «на приёме у врача» сценарий) остаётся: пациент не мог его удалить;</li>
 *   <li>история пройденного не регрессировала: удалённый опрос отдаётся
 *       {@code GET /api/statistics/history} с {@code removed = true}, а
 *       действующий опрос и прохождение без назначения в историю не
 *       попадают (основная статистика покрыта {@link StatisticsHistoryIT}).</li>
 * </ul>
 *
 * <p>База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается (как {@code StatisticsHistoryIT}).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SurveyListRemovalIT {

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
    private SurveyService surveys;

    @Autowired
    private StatisticsService statistics;

    private UUID patientAccount;
    private UUID patientId;
    private UUID clinicianAccount;

    private UUID activeTemplate;
    private UUID activeVersion;
    private UUID activeAssignment;
    private UUID activeInstance;

    private UUID removedTemplate;
    private UUID removedVersion;
    private UUID removedAssignment;
    private UUID removedInstance;

    /** Опрос, пройденный без назначения (на приёме у врача). */
    private UUID standaloneTemplate;
    private UUID standaloneVersion;
    private UUID standaloneInstance;

    private LocalDate today;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        today = LocalDate.now(MSK);

        patientAccount = insertAccount("it_list_remove_patient@test.ru");
        patientId = insertPatient("Иван", "Списков");
        link(patientAccount, patientId);
        grantRole(patientAccount, "patient");

        clinicianAccount = insertAccount("it_list_remove_doctor@test.ru");
        grantRole(clinicianAccount, "clinician");

        activeTemplate = insertPublishedSurvey("Активный опрос", "neuro", "Неврология");
        activeVersion = versionOf(activeTemplate);
        activeAssignment = insertAssignment(activeTemplate);
        insertSchedule(activeAssignment, "daily", "09:00");
        activeInstance = insertInstance(
                activeTemplate, activeVersion, activeAssignment, today, "completed", 5, 3
        );

        removedTemplate = insertPublishedSurvey("Удаляемый опрос", "cardio", "Кардиология");
        removedVersion = versionOf(removedTemplate);
        removedAssignment = insertAssignment(removedTemplate);
        insertSchedule(removedAssignment, "daily", "09:00");
        removedInstance = insertInstance(
                removedTemplate, removedVersion, removedAssignment, today, "completed", 4, 2
        );

        standaloneTemplate = insertPublishedSurvey("Опрос на приёме", "other", "Прочее");
        standaloneVersion = versionOf(standaloneTemplate);
        standaloneInstance = insertInstance(
                standaloneTemplate, standaloneVersion, null, today, "completed", 3, 3
        );
    }

    // ── Список прохождений ──────────────────────────────────────────

    /**
     * До удаления в списке (и в /today) видны все три прохождения; после
     * удаления прохождение удалённого опроса исчезает, а активное и без
     * назначения остаются.
     */
    @Test
    void removedSurveyDisappearsFromListsButActiveAndStandaloneRemain() {

        List<UUID> before = surveyIds(surveys.getSurveys(patientId, today, today));
        assertThat(before)
                .as("до удаления видны активный, удаляемый и без назначения")
                .containsExactlyInAnyOrder(activeInstance, removedInstance, standaloneInstance);

        List<UUID> beforeToday = surveyIds(surveys.getTodaySurveys(patientId));
        assertThat(beforeToday)
                .as("/today отдаёт те же прохождения до удаления")
                .containsExactlyInAnyOrder(activeInstance, removedInstance, standaloneInstance);

        assignments.removeOwnAssignment(patientAccount, removedTemplate);

        List<UUID> after = surveyIds(surveys.getSurveys(patientId, today, today));
        assertThat(after)
                .as("прохождение удалённого опроса исчезло из списка")
                .doesNotContain(removedInstance);
        assertThat(after)
                .as("активный и без назначения остались в списке")
                .containsExactlyInAnyOrder(activeInstance, standaloneInstance);

        List<UUID> afterToday = surveyIds(surveys.getTodaySurveys(patientId));
        assertThat(afterToday)
                .as("прохождение удалённого опроса исчезло и из /today")
                .doesNotContain(removedInstance);
        assertThat(afterToday)
                .as("активный и без назначения остались в /today")
                .containsExactlyInAnyOrder(activeInstance, standaloneInstance);
    }

    /** Прохождение без назначения ({@code assignment_id IS NULL}) не исчезает. */
    @Test
    void instanceWithoutAssignmentStaysInLists() {

        List<UUID> before = surveyIds(surveys.getSurveys(patientId, today, today));
        assertThat(before).contains(standaloneInstance);

        // Удаление чужого опроса не должно затронуть запись «на приёме».
        assignments.removeOwnAssignment(patientAccount, removedTemplate);

        List<UUID> after = surveyIds(surveys.getSurveys(patientId, today, today));
        assertThat(after)
                .as("запись без назначения осталась в списке")
                .contains(standaloneInstance);
    }

    // ── История: только неактуальные опросы ─────────────────────────

    /**
     * История по-прежнему отдаёт удалённый опрос с флагом {@code removed},
     * но не отдаёт действующий опрос и прохождение без назначения: лента
     * показывает только снятые с пациента опросы.
     */
    @Test
    void removalKeepsSurveyInHistory() {

        assignments.removeOwnAssignment(patientAccount, removedTemplate);

        List<StatisticsHistoryItemDto> history = statistics.getHistory(patientId, null);

        assertThat(history)
                .as("в истории только удалённое прохождение")
                .hasSize(1)
                .extracting(StatisticsHistoryItemDto::templateId)
                .doesNotContain(activeTemplate, standaloneTemplate);

        StatisticsHistoryItemDto removed = history.stream()
                .filter(item -> removedTemplate.equals(item.templateId()))
                .findFirst()
                .orElseThrow();

        assertThat(removed.removed())
                .as("удалённый опрос помечен removed, но остаётся в истории")
                .isTrue();
        assertThat(removed.expired())
                .as("срок не задан — флаг expired выключен")
                .isFalse();
        assertThat(removed.title()).isEqualTo("Удаляемый опрос");
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static List<UUID> surveyIds(List<SurveyInstanceDto> surveys) {
        return surveys.stream().map(SurveyInstanceDto::getId).toList();
    }

    private UUID versionOf(UUID template) {
        return jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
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
                "it-list-remove-" + id,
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

    private UUID insertPublishedSurvey(String title, String categoryCode, String categoryLabel) {
        UUID created = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code,
                             created_by_account_id)
                        VALUES (?, ?, ?, 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                categoryCode,
                categoryLabel,
                clinicianAccount
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             category_label, status, respondent_code, published_at)
                        VALUES (?, 1, ?, ?, ?, 'published', 'patient', now())
                        """,
                created,
                title,
                categoryCode,
                categoryLabel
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

    /**
     * Прохождение пациента. {@code assignment == null} — прохождение без
     * назначения (публичный/«на приёме» сценарий). Завершённое получает
     * {@code completed_at} (+10 минут), начатое — только {@code started_at}.
     */
    private UUID insertInstance(
            UUID template,
            UUID version,
            UUID assignment,
            LocalDate day,
            String status,
            int total,
            int answered
    ) {
        OffsetDateTime startedAt = day.atTime(9, 0).atZone(MSK).toOffsetDateTime();
        OffsetDateTime completedAt = "completed".equals(status)
                ? startedAt.plusMinutes(10)
                : null;

        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                version,
                assignment,
                startedAt,
                completedAt,
                status,
                total,
                answered
        );
    }
}
