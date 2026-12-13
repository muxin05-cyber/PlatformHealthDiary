package org.backend.service;

import org.backend.dto.ClinicianHiddenPatientDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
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

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест «скрытых пациентов» кабинета (пункт 10).
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>скрытие действует только на своего врача: у него пациент пропадает из
 *       {@link ClinicianService#listPatients(UUID, String)}, у другого врача
 *       остаётся;</li>
 *   <li>скрытый пациент не попадает в аналитику этого врача
 *       ({@link SurveyUsageAnalyticsService}): сводные цифры, разбивка,
 *       график и распределения ответов считаются без него;</li>
 *   <li>повторное скрытие идемпотентно (одна строка в
 *       {@code users.clinician_hidden_patients});</li>
 *   <li>возврат пациента (unhide) и повторный возврат тоже идемпотентны;</li>
 *   <li>список скрытых отдаёт пациента с именем и временем скрытия;</li>
 *   <li>несуществующий пациент — 404 «Пациент не найден».</li>
 * </ul>
 *
 * База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ClinicianHiddenPatientsIT {

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private ClinicianService clinicians;

    @Autowired
    private ClinicianHiddenPatientsService hiddenPatients;

    @Autowired
    private SurveyUsageAnalyticsService analytics;

    private UUID clinicianOne;
    private UUID clinicianTwo;

    private UUID patientOne;
    private UUID patientTwo;

    private UUID template;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        clinicianOne = insertClinician("it_hidden_doctor_one@test.ru");
        clinicianTwo = insertClinician("it_hidden_doctor_two@test.ru");

        patientOne = insertPatient("Иван", "Скрываев");
        patientTwo = insertPatient("Пётр", "Открытый");

        template = insertPublishedSurvey("Опрос для аналитики", clinicianOne);

        UUID version = jdbc.queryForObject(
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

        insertAnsweredInstance(patientOne, version, question, "Хорошо");
        insertAnsweredInstance(patientTwo, version, question, "Плохо");

        // Активные назначения обоим: счётчик назначений в аналитике тоже
        // должен перестать считать скрытого пациента.
        insertAssignment(patientOne, clinicianOne);
        insertAssignment(patientTwo, clinicianOne);

        /*
         * «Мои пациенты» (миграция 31): аналитика кабинета считается только по
         * ним, поэтому оба пациента добавлены врачу. Скрытие (миграция 30,
         * deprecated) продолжает исключать пациента из отчёта — именно это и
         * проверяет тест ниже.
         */
        insertMine(clinicianOne, patientOne);
        insertMine(clinicianOne, patientTwo);
    }

    // ── Список пациентов ────────────────────────────────────────────

    /** Скрытие у одного врача не влияет на список другого. */
    @Test
    void hideAffectsOnlyOwnCabinetList() {
        hiddenPatients.hide(clinicianOne, patientOne);

        assertThat(visibleTo(clinicianOne))
                .as("скрытый пациент исчез из списка этого врача")
                .doesNotContain(patientOne)
                .contains(patientTwo);

        assertThat(visibleTo(clinicianTwo))
                .as("другой врач по-прежнему видит пациента")
                .contains(patientOne, patientTwo);
    }

    /**
     * Скрытый пациент уходит и из «моих» (миграция 31): список кабинета и
     * аналитика считаются по одному набору, иначе цифры расходились бы с
     * экраном.
     */
    @Test
    void hiddenPatientIsAlsoOutOfMyPatients() {
        assertThat(myPatients(clinicianOne)).contains(patientOne);

        hiddenPatients.hide(clinicianOne, patientOne);

        assertThat(myPatients(clinicianOne))
                .as("скрытый пациент не остаётся в «моих»")
                .doesNotContain(patientOne)
                .contains(patientTwo);
    }

    /** Повторное скрытие идемпотентно: одна строка, без ошибки. */
    @Test
    void hideIsIdempotent() {
        hiddenPatients.hide(clinicianOne, patientOne);
        hiddenPatients.hide(clinicianOne, patientOne);

        assertThat(hiddenRows(clinicianOne))
                .as("строка скрытия ровно одна")
                .isEqualTo(1);
        assertThat(visibleTo(clinicianOne)).doesNotContain(patientOne);
    }

    /** Возврат пациента: снова в списке, скрытий нет; повтор — без ошибки. */
    @Test
    void unhideReturnsPatientToList() {
        hiddenPatients.hide(clinicianOne, patientOne);
        assertThat(visibleTo(clinicianOne)).doesNotContain(patientOne);

        hiddenPatients.unhide(clinicianOne, patientOne);

        assertThat(visibleTo(clinicianOne)).contains(patientOne);
        assertThat(hiddenRows(clinicianOne)).isZero();

        // Повторный возврат: скрытия уже нет — это не ошибка.
        hiddenPatients.unhide(clinicianOne, patientOne);
        assertThat(visibleTo(clinicianOne)).contains(patientOne);
    }

    /** Список скрытых: пациент с расшифрованным именем и временем скрытия. */
    @Test
    void hiddenListCarriesDisplayNameAndTimestamp() {
        hiddenPatients.hide(clinicianOne, patientOne);

        List<ClinicianHiddenPatientDto> hidden = hiddenPatients.hidden(clinicianOne);

        assertThat(hidden).hasSize(1);
        assertThat(hidden.get(0).patientId()).isEqualTo(patientOne);
        assertThat(hidden.get(0).displayName()).isEqualTo("Иван Скрываев");
        assertThat(hidden.get(0).hiddenAt()).isNotNull();

        assertThat(hiddenPatients.hidden(clinicianTwo))
                .as("у другого врача скрытых нет")
                .isEmpty();
    }

    /** Несуществующий пациент — 404 «Пациент не найден». */
    @Test
    void hideOfUnknownPatientIs404() {
        assertThatThrownBy(() -> hiddenPatients.hide(clinicianOne, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException api = (ApiException) error;
                    assertThat(api.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.message()).isEqualTo("Пациент не найден");
                });
    }

    // ── Аналитика ───────────────────────────────────────────────────

    /** Сводка, разбивка, график и ответы считаются без скрытого пациента. */
    @Test
    void analyticsExcludesHiddenPatient() {
        SurveyUsageAnalyticsDto before = analytics.cabinetAnalytics(clinicianOne, template);

        assertThat(before.totals().patients()).isEqualTo(2);
        assertThat(before.totals().instances()).isEqualTo(2);
        assertThat(before.totals().assignments()).isEqualTo(2);
        assertThat(before.questions().get(0).answered()).isEqualTo(2);

        hiddenPatients.hide(clinicianOne, patientOne);

        SurveyUsageAnalyticsDto after = analytics.cabinetAnalytics(clinicianOne, template);

        assertThat(after.totals().patients()).as("скрытый пациент не учтён").isEqualTo(1);
        assertThat(after.totals().instances()).isEqualTo(1);
        assertThat(after.totals().assignments()).as("и его назначение не учтено").isEqualTo(1);
        assertThat(after.byRespondent()).extracting(SurveyUsageAnalyticsDto.RespondentUsage::instances)
                .containsExactly(1);
        assertThat(after.questions().get(0).answered())
                .as("распределение ответов без скрытого пациента")
                .isEqualTo(1);
        assertThat(after.questions().get(0).lastValues()).containsExactly("Плохо");
        assertThat(timelineInstances(after)).isEqualTo(1);

        // Возврат — цифры снова прежние.
        hiddenPatients.unhide(clinicianOne, patientOne);
        assertThat(analytics.cabinetAnalytics(clinicianOne, template).totals().patients()).isEqualTo(2);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private List<UUID> visibleTo(UUID clinicianAccountId) {
        return clinicians.listPatients(clinicianAccountId, "").stream()
                .map(ClinicianPatientDto::patientId)
                .toList();
    }

    private List<UUID> myPatients(UUID clinicianAccountId) {
        return clinicians.myPatients(clinicianAccountId, "").stream()
                .map(ClinicianPatientDto::patientId)
                .toList();
    }

    private int hiddenRows(UUID clinicianAccountId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM users.clinician_hidden_patients WHERE clinician_account_id = ?",
                Integer.class,
                clinicianAccountId
        );
    }

    private static int timelineInstances(SurveyUsageAnalyticsDto dto) {
        return dto.timeline().stream().mapToInt(SurveyUsageAnalyticsDto.TimelinePoint::started).sum();
    }

    private UUID insertClinician(String email) {
        UUID accountId = insertAccount(email);
        grantRole(accountId, "clinician");
        return accountId;
    }

    /** Пара «врач + пациент»: аналитика кабинета считает только «моих» (31). */
    private void insertMine(UUID clinicianAccountId, UUID patientId) {
        jdbc.update("""
                        INSERT INTO users.clinician_patients
                            (clinician_account_id, patient_id)
                        VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                clinicianAccountId,
                patientId
        );
    }

    private UUID insertPatient(String name, String surname) {
        UUID accountId = insertAccount("it_hidden_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru");

        UUID patient = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt(name),
                crypto.encrypt(surname)
        );

        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id)
                        VALUES (?, ?)
                        """,
                accountId,
                patient
        );

        grantRole(accountId, "patient");

        return patient;
    }

    private UUID insertAccount(String email) {
        UUID id = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-hidden-" + id,
                email == null ? null : crypto.encrypt(email)
        );

        return id;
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

    private void insertAssignment(UUID patient, UUID assignedBy) {
        jdbc.queryForObject("""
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

    /** Завершённое прохождение с текстовым ответом: попадает в сводку и распределение. */
    private void insertAnsweredInstance(UUID patient, UUID versionId, UUID questionId, String answer) {
        /*
         * Время начала — в прошлом на пять минут, а не «сейчас».
         *
         * Тест идёт в @Transactional, поэтому now() в SQL — это время НАЧАЛА
         * транзакции, а не момент запроса. Прохождение, помеченное
         * OffsetDateTime.now() (часы JVM), оказывалось «из будущего»
         * относительно now(), и фильтр v235 («запланированные на будущее
         * экземпляры не считаются состоявшимися», SurveyUsageRepository
         * .findInstances) выбрасывал его из аналитики: сводка показывала 0
         * пациентов вместо 2. В рабочем приложении такого расхождения нет —
         * запрос идёт своей транзакцией, — это именно тестовая особенность.
         */
        OffsetDateTime startedAt = OffsetDateTime.now().minusMinutes(5);

        UUID instance = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, 'completed', 'complete', 1, 1)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                template,
                versionId,
                startedAt,
                startedAt.plusMinutes(5)
        );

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
                versionId,
                questionId
        );

        jdbc.update("""
                        INSERT INTO surveys.answers
                            (instance_question_id, template_question_id, answer_kind, value_text,
                             answered_at)
                        VALUES (?, ?, 'text', ?, ?)
                        """,
                instanceQuestion,
                questionId,
                crypto.encrypt(answer),
                startedAt.plusMinutes(3)
        );
    }
}
