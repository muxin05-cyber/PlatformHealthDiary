package org.backend.service;

import org.backend.dto.MySurveyDto;
import org.backend.security.CryptoService;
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
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Интеграционный тест карточки «Мои опросы» ({@code GET /api/surveys/mine},
 * пункт 4): {@code assignedBy}, {@code firstPassedAt}, {@code assignedAt}.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>{@code assignedBy.kind = clinician} и подпись «Фамилия И.О.»
 *       («Петрова А.») — по профилю врача из {@code users.doctor_profiles},
 *       поля которого в БД зашифрованы;</li>
 *   <li>у врача без профиля подпись — его почта, а без почты и профиля —
 *       «Врач»;</li>
 *   <li>опрос, добавленный пациентом себе сам, — {@code kind = patient} и
 *       {@code displayName = null} (имя собственного аккаунта в подписи
 *       «вы добавили себе» не нужно);</li>
 *   <li>назначение без автора ({@code assigned_by_account_id = NULL}) —
 *       {@code kind = system};</li>
 *   <li>{@code firstPassedAt = null}, пока прохождений нет, и минимум из
 *       {@code started_at} после первого прохождения (открытое прохождение
 *       без {@code completed_at} не теряется);</li>
 *   <li>{@code assignedAt} — время создания назначения;</li>
 *   <li>прежние поля и смысл {@code active}/{@code status}/{@code runs}
 *       не изменились.</li>
 * </ul>
 *
 * База — только {@code healthdiary_test}: тест идёт в транзакции и
 * откатывается, строк в базе не остаётся.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PatientSurveyMineIT {

    private static final ZoneOffset MSK = ZoneOffset.ofHours(3);

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private PatientSurveyService patientSurveys;

    /** Аккаунт и пациент текущего пациента. */
    private UUID patientAccount;
    private UUID patientId;

    /** Врач с заполненным профилем. */
    private UUID clinicianAccount;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        patientAccount = insertAccount("it_mine_patient@test.ru");
        patientId = insertPatient("Анна", "Петрова");
        link(patientAccount, patientId);
        grantRole(patientAccount, "patient");

        clinicianAccount = insertAccount("it_mine_doctor@test.ru");
        grantRole(clinicianAccount, "clinician");
        insertDoctorProfile(clinicianAccount, "Анна", "Петрова");
    }

    // ── assignedBy ──────────────────────────────────────────────────

    /** Назначил врач с профилем: вид clinician, подпись «Фамилия И.О.». */
    @Test
    void assignmentByClinicianCarriesShortName() {
        UUID template = insertPublishedSurvey("Опрос врача", clinicianAccount);

        insertAssignment(patientId, template, clinicianAccount);

        MySurveyDto survey = onlyMine();

        assertThat(survey.assignedBy()).isNotNull();
        assertThat(survey.assignedBy().kind()).isEqualTo("clinician");
        assertThat(survey.assignedBy().displayName())
                .as("Фамилия + инициал имени: отчества в профиле нет")
                .isEqualTo("Петрова А.");
        assertThat(survey.assignedAt()).as("время создания назначения").isNotNull();
        assertThat(survey.firstPassedAt()).as("прохождений ещё не было").isNull();
    }

    /**
     * Профиль врача пуст — подпись берётся из почты аккаунта; почты нет —
     * «Врач». Оба случая — по-прежнему вид clinician.
     */
    @Test
    void clinicianWithoutProfileFallsBackToEmailAndThenToDoctor() {
        UUID withoutProfile = insertAccount("it_mine_doctor_email@test.ru");
        grantRole(withoutProfile, "clinician");

        UUID noEmailAndProfile = insertAccount(null);
        grantRole(noEmailAndProfile, "clinician");

        insertAssignment(patientId, insertPublishedSurvey("Без профиля", clinicianAccount),
                withoutProfile);
        insertAssignment(patientId, insertPublishedSurvey("Без почты", clinicianAccount),
                noEmailAndProfile);

        Map<String, MySurveyDto> byTitle = mineByTitle();

        assertThat(byTitle.get("Без профиля").assignedBy().displayName())
                .isEqualTo("it_mine_doctor_email@test.ru");
        assertThat(byTitle.get("Без почты").assignedBy().displayName()).isEqualTo("Врач");
        assertThat(byTitle.get("Без почты").assignedBy().kind()).isEqualTo("clinician");
    }

    /** Пациент добавил опрос себе сам: вид patient, подписи нет. */
    @Test
    void selfAssignmentIsPatientWithoutDisplayName() {
        UUID template = insertPublishedSurvey("Свой опрос", patientAccount);

        insertAssignment(patientId, template, patientAccount);

        MySurveyDto survey = onlyMine();

        assertThat(survey.assignedBy().kind()).isEqualTo("patient");
        assertThat(survey.assignedBy().displayName()).isNull();
    }

    /** Старое/импортированное назначение без автора — system. */
    @Test
    void assignmentWithoutAuthorIsSystem() {
        UUID template = insertPublishedSurvey("Импорт", clinicianAccount);

        insertAssignment(patientId, template, null);

        MySurveyDto survey = onlyMine();

        assertThat(survey.assignedBy().kind()).isEqualTo("system");
        assertThat(survey.assignedBy().displayName()).isNull();
    }

    // ── firstPassedAt ───────────────────────────────────────────────

    /**
     * Первое прохождение — минимум из {@code started_at} по всем
     * прохождениям: более позднее прохождение не сдвигает дату первого.
     */
    @Test
    void firstPassedAtIsEarliestStartedOrCompleted() {
        UUID template = insertPublishedSurvey("Пройденный", clinicianAccount);
        UUID version = publishedVersionOf(template);
        UUID assignment = insertAssignment(patientId, template, clinicianAccount);

        OffsetDateTime firstStart = OffsetDateTime.of(2026, 8, 1, 9, 0, 0, 0, MSK);
        OffsetDateTime firstCompleted = firstStart.plusHours(1);
        OffsetDateTime secondStart = OffsetDateTime.of(2026, 9, 1, 9, 0, 0, 0, MSK);

        insertInstance(patientId, template, version, assignment, firstStart, firstCompleted,
                "completed");
        insertInstance(patientId, template, version, assignment, secondStart, null, "active");

        MySurveyDto survey = onlyMine();

        assertThat(survey.firstPassedAt()).isEqualTo(firstStart);
        assertThat(survey.lastStartedAt()).isEqualTo(secondStart);
        assertThat(survey.lastCompletedAt()).isNull();
        assertThat(survey.runs()).isEqualTo(2);
        // Статус — по последнему прохождению (по времени начала), а не по
        // первому: последнее ещё открыто.
        assertThat(survey.status()).isEqualTo("PENDING");
        assertThat(survey.active()).isTrue();
    }

    /**
     * Открытое прохождение ({@code completed_at IS NULL}) не теряется:
     * {@code firstPassedAt} берётся из {@code min(started_at)}, а не из
     * {@code least(started_at, completed_at)} — последний на NULL-завершении
     * возвращал NULL, и такое прохождение выпадало из расчёта.
     */
    @Test
    void firstPassedAtCountsOpenInstanceByStartedAt() {
        UUID template = insertPublishedSurvey("Открытый", clinicianAccount);
        UUID version = publishedVersionOf(template);
        UUID assignment = insertAssignment(patientId, template, clinicianAccount);

        OffsetDateTime started = OffsetDateTime.of(2026, 8, 1, 9, 0, 0, 0, MSK);

        insertInstance(patientId, template, version, assignment, started, null, "active");

        MySurveyDto survey = onlyMine();

        assertThat(survey.firstPassedAt()).isEqualTo(started);
        assertThat(survey.lastCompletedAt()).isNull();
        assertThat(survey.runs()).isEqualTo(1);
    }

    // ── Прежние поля ────────────────────────────────────────────────

    /** Опрос без прохождений: активен, PENDING, runs = 0 — как до изменения. */
    @Test
    void unstartedSurveyStaysActiveWithZeroRuns() {
        UUID template = insertPublishedSurvey("Новый опрос", clinicianAccount);
        insertAssignment(patientId, template, clinicianAccount);

        MySurveyDto survey = onlyMine();

        assertThat(survey.title()).isEqualTo("Новый опрос");
        assertThat(survey.status()).isEqualTo("PENDING");
        assertThat(survey.active()).isTrue();
        assertThat(survey.runs()).isZero();
        assertThat(survey.assignmentId()).isNotNull();
        assertThat(survey.id()).isEqualTo(survey.templateId());
    }

    // ── Данные ──────────────────────────────────────────────────────

    private List<MySurveyDto> mine() {
        return patientSurveys.mine(patientAccount);
    }

    private MySurveyDto onlyMine() {
        List<MySurveyDto> mine = mine();
        assertThat(mine).as("в ленте ровно один опрос").hasSize(1);
        return mine.get(0);
    }

    private Map<String, MySurveyDto> mineByTitle() {
        return mine().stream().collect(Collectors.toMap(
                MySurveyDto::title,
                Function.identity(),
                (first, second) -> first
        ));
    }

    private UUID insertAccount(String email) {
        UUID id = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-mine-" + id,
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

    private void insertDoctorProfile(UUID accountId, String firstName, String lastName) {
        jdbc.update("""
                        INSERT INTO users.doctor_profiles
                            (account_id, first_name_encrypted, last_name_encrypted)
                        VALUES (?, ?, ?)
                        """,
                accountId,
                crypto.encrypt(firstName),
                crypto.encrypt(lastName)
        );
    }

    /** Опубликованный шаблон с одной published-версией: возвращает id шаблона. */
    private UUID insertPublishedSurvey(String title, UUID ownerAccountId) {
        UUID template = jdbc.queryForObject("""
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
                template,
                title
        );

        return template;
    }

    private UUID publishedVersionOf(UUID template) {
        return jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
                template
        );
    }

    private UUID insertAssignment(UUID patient, UUID template, UUID assignedBy) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, is_active)
                        VALUES (?, ?, ?, 'latest_published', true)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                template,
                assignedBy
        );
    }

    private void insertInstance(
            UUID patient,
            UUID template,
            UUID version,
            UUID assignment,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt,
            String status
    ) {
        jdbc.update("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', 0, 0)
                        """,
                patient,
                template,
                version,
                assignment,
                startedAt,
                completedAt,
                status
        );
    }
}
