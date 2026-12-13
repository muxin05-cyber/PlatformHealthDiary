package org.backend.service;

import org.backend.dto.DayStatsDto;
import org.backend.dto.MySurveyDto;
import org.backend.dto.SurveyInstanceDto;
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
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Прохождение не создаётся «из будущего»: {@code GET /api/surveys} с окном
 * «сегодня … +3» (именно так просит клиент ради офлайн-кэша) пишет строку
 * только на сегодняшний день, а {@code started_at} никогда не бывает позже
 * текущего момента.
 *
 * <h2>Что было</h2>
 *
 * <p>{@link SurveyInstanceGenerator} разворачивал расписание на каждую дату
 * окна, поэтому первое прохождение пациента могло быть датировано будущим
 * днём (25 ноября при сегодняшнем 22-м): кабинет врача и история показывали
 * прохождение, которого ещё нет, а {@code firstPassedAt} в «Моих опросах»
 * уезжало в будущее.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>окно {@code today..today+3} создаёт ровно одно прохождение — на
 *       сегодня, с {@code started_at <= now()}; повторный запрос его не
 *       дублирует (уникальный индекс по точному {@code started_at});</li>
 *   <li>окно целиком из будущих дней не создаёт строк вовсе;</li>
 *   <li>{@link PatientSurveyService#mine} показывает фактическую дату первого
 *       прохождения, а не будущую;</li>
 *   <li>календарь статистики не считает «прохождением» строку с
 *       {@code started_at} в будущем (например, оставшуюся от прежней версии
 *       бэкенда): день ещё не наступил, факта нет.</li>
 * </ul>
 *
 * <p>База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SurveyFutureInstancesIT {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SurveyService surveys;

    @Autowired
    private PatientSurveyService patientSurveys;

    @Autowired
    private StatisticsService statistics;

    @Autowired
    private CryptoService crypto;

    private UUID patientAccount;
    private UUID patientId;
    private UUID clinicianAccount;

    private UUID template;
    private UUID version;
    private UUID question;
    private UUID assignment;

    private LocalDate today;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        today = LocalDate.now(MSK);

        patientAccount = insertAccount("it_future_patient@test.ru");
        patientId = insertPatient("Иван", "Будущий");
        link(patientAccount, patientId);
        grantRole(patientAccount, "patient");

        clinicianAccount = insertAccount("it_future_doctor@test.ru");
        grantRole(clinicianAccount, "clinician");

        template = insertPublishedSurvey("ИТ без будущего", "neuro", "Неврология");
        version = versionOf(template);
        question = insertQuestion(version, "Q1");

        assignment = insertAssignment(template);

        /*
         * Время слота — полночь: слот сегодняшнего дня наступил при любом
         * запуске теста. Интересующее поведение проверяют сами даты окна, а не
         * то, в каком часу гоняется набор.
         */
        insertSchedule(assignment, "daily", LocalTime.MIDNIGHT);
    }

    // ── Окно запроса клиента ────────────────────────────────────────

    /**
     * Главный сценарий бага: окно «сегодня … +3» даёт одну карточку — на
     * сегодня, и она не в будущем.
     */
    @Test
    void windowWithFutureDaysCreatesOnlyTodaysInstance() {

        List<SurveyInstanceDto> list = surveys.getSurveys(patientId, today, today.plusDays(3));

        assertThat(list).as("на окно из четырёх дней — одно прохождение").hasSize(1);

        SurveyInstanceDto only = list.get(0);

        assertThat(only.getDate()).as("дата прохождения — сегодня").isEqualTo(today.toString());
        assertThat(only.getStartedAt()).isNotNull();
        assertThat(only.getStartedAt())
                .as("started_at не в будущем")
                .isBeforeOrEqualTo(OffsetDateTime.now());
        assertThat(only.getStartedAt().atZoneSameInstant(MSK).toLocalDate()).isEqualTo(today);

        assertThat(instanceCountForPatient())
                .as("ровно одна строка в БД")
                .isEqualTo(1);
        assertThat(futureInstanceCount())
                .as("строк с started_at в будущем нет")
                .isZero();

        // Повторный запрос того же окна (клиент делает его при каждом открытии)
        // строку не дублирует: ключ уникального индекса тот же.
        surveys.getSurveys(patientId, today, today.plusDays(3));

        assertThat(instanceCountForPatient()).as("повторный запрос дубля не создаёт").isEqualTo(1);
        assertThat(futureInstanceCount()).isZero();
    }

    /** Окно целиком из будущих дней: ни одной строки, ни одного «прохождения». */
    @Test
    void windowInTheFutureCreatesNothing() {

        List<SurveyInstanceDto> list = surveys.getSurveys(
                patientId,
                today.plusDays(1),
                today.plusDays(4)
        );

        assertThat(list).isEmpty();
        assertThat(instanceCountForPatient())
                .as("на будущие даты строк не создаётся")
                .isZero();
        assertThat(futureInstanceCount()).isZero();
    }

    /** «Мои опросы» показывают фактическую дату первого прохождения. */
    @Test
    void mineShowsActualFirstPassDate() {

        surveys.getSurveys(patientId, today, today.plusDays(3));

        List<MySurveyDto> mine = patientSurveys.mine(patientAccount);

        assertThat(mine).hasSize(1);

        MySurveyDto survey = mine.get(0);

        assertThat(survey.firstPassedAt())
                .as("опрос уже начат — время первого прохождения заполнено")
                .isNotNull();
        assertThat(survey.firstPassedAt())
                .as("первое прохождение не в будущем")
                .isBeforeOrEqualTo(OffsetDateTime.now());
        assertThat(survey.firstPassedAt().atZoneSameInstant(MSK).toLocalDate())
                .as("дата первого прохождения — сегодняшняя")
                .isEqualTo(today);
        assertThat(survey.runs()).isEqualTo(1);
    }

    // ── Статистика ──────────────────────────────────────────────────

    /**
     * Строка с {@code started_at} в будущем (осталась от прежней версии
     * бэкенда) не считается прохождением: календарь показывает фактические
     * даты, а не «будущие».
     */
    @Test
    void statisticsIgnoresFutureInstances() {

        LocalDate tomorrow = today.plusDays(1);

        insertInstance(
                tomorrow,
                LocalTime.MIDNIGHT,
                "active",
                false
        );

        List<DayStatsDto> days = statistics.getDaysStats(patientId, tomorrow, tomorrow);

        assertThat(days).hasSize(1);

        DayStatsDto day = days.get(0);

        assertThat(day.getTotal()).as("будущая строка в календарь не попадает").isZero();
        assertThat(day.getCompleted()).isZero();
        assertThat(day.getPartial()).isZero();
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private int instanceCountForPatient() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ?",
                Integer.class,
                patientId
        );
    }

    private int futureInstanceCount() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ? AND started_at > now()",
                Integer.class,
                patientId
        );
    }

    private UUID insertAccount(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-future-" + id,
                crypto.encrypt(email)
        );
        return id;
    }

    private UUID insertPatient(String name, String surname) {
        return jdbc.queryForObject(
                "INSERT INTO users.users (name, surname) VALUES (?, ?) RETURNING id",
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

    private UUID versionOf(UUID templateId) {
        return jdbc.queryForObject("""
                        SELECT id FROM surveys.survey_template_versions
                         WHERE survey_template_id = ?
                         ORDER BY version_number DESC LIMIT 1
                        """,
                UUID.class,
                templateId
        );
    }

    private UUID insertQuestion(UUID versionId, String code) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, ?, 'Вопрос', 'text', 1)
                        RETURNING id
                        """,
                UUID.class,
                versionId,
                code
        );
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

    private void insertSchedule(UUID assignmentId, String mode, LocalTime time) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, ?, ?, ?, true)
                        """,
                assignmentId,
                mode,
                time,
                MSK.getId()
        );
    }

    /**
     * Прохождение на дату с одним вопросом-снимком: так выглядела строка,
     * созданная прежним генератором на будущий день (заглушка без ответов).
     */
    private void insertInstance(LocalDate day, LocalTime time, String status, boolean answered) {

        OffsetDateTime startedAt = ZonedDateTime.of(day, time, MSK).toOffsetDateTime();

        UUID instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id, started_at,
                             status, historical_fidelity_status, questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, 'complete', 1, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                version,
                assignment,
                startedAt,
                status,
                answered ? 1 : 0
        );

        UUID instanceQuestion = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, 1, 'Вопрос', 'text', ?)
                        RETURNING id
                        """,
                UUID.class,
                instanceId,
                version,
                question,
                answered ? "answered" : "unknown"
        );

        if (answered) {
            jdbc.update("""
                            INSERT INTO surveys.answers
                                (instance_question_id, template_question_id, answer_kind, value_text)
                            VALUES (?, ?, 'text', 'ответ')
                            """,
                    instanceQuestion,
                    question
            );
        }
    }
}
