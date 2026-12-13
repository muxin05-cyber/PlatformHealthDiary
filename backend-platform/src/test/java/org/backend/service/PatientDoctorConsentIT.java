package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientRequestDto;
import org.backend.dto.PatientDoctorDto;
import org.backend.dto.PatientDoctorRequestDto;
import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест согласия пациента на добавление врача (миграция 44) на
 * реальной {@code healthdiary_test}.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li><b>до approve доступа нет:</b> запрос (pending) не открывает ни
 *       карточку, ни прохождения, ни ответы, ни назначение, ни заметки —
 *       каждый врачебный эндпоинт отвечает {@code 403}, а аналитика по
 *       пациенту — {@code 403 «Чужой пациент»};</li>
 *   <li><b>approve открывает:</b> связь становится accepted, пациент
 *       появляется в «Моих пациентах» с датой {@code acceptedAt}, карточка и
 *       заметки работают; повторный approve идемпотентен (одно событие);</li>
 *   <li><b>decline доступа не даёт</b> и идемпотентен;</li>
 *   <li><b>чужой запрос — 404:</b> по коду ответа нельзя перебрать чужие
 *       requestId;</li>
 *   <li><b>пациент убирает врача</b> — доступ закрывается, врач получает
 *       событие {@code patient_unlinked}, повтор идемпотентен, а история
 *       (прохождения, заметки) остаётся в базе;</li>
 *   <li><b>«Мои врачи» / «Запросы»</b> отдают имя врача, {@code since} и
 *       {@code dataScopes};</li>
 *   <li><b>старые связи считаются accepted</b> (backfill): строка, вставленная
 *       SQL-ом без статуса, сразу даёт доступ — как до миграции.</li>
 * </ul>
 *
 * <p>База — только {@code healthdiary_test}. Тест не транзакционный: события
 * ленты пишутся в {@code REQUIRES_NEW} и коммитятся отдельно, поэтому данные
 * обязаны быть зафиксированы, чтобы лента их видела; убирает всё за собой
 * {@link #cleanup()}.
 */
@SpringBootTest
@ActiveProfiles("test")
class PatientDoctorConsentIT {

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private ClinicianService clinicians;

    @Autowired
    private ClinicianPatientsService patients;

    @Autowired
    private ClinicianNotesService notes;

    @Autowired
    private ClinicianHistoryService history;

    @Autowired
    private PatientDoctorsService doctors;

    @Autowired
    private SurveyAccessGuard accessGuard;

    private UUID clinician;
    private UUID patientAccount;
    private UUID patient;
    private UUID otherPatient;
    private UUID otherPatientAccount;

    private UUID template;
    private UUID instance;

    /** Все созданные аккаунты (врач и аккаунты пациентов) — для очистки. */
    private final List<UUID> accountIds = new ArrayList<>();

    /** Строки {@code users.users} пациентов — для очистки. */
    private final List<UUID> patientIds = new ArrayList<>();

    /** Шаблоны — для очистки прохождений и назначений. */
    private final List<UUID> templateIds = new ArrayList<>();

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        clinician = insertAccount("it_consent_doctor@test.ru", "clinician");
        patient = insertPatient("Анна", "Согласная");
        patientAccount = insertAccount("it_consent_patient@test.ru", "patient");
        linkAccount(patientAccount, patient);

        otherPatient = insertPatient("Пётр", "Посторонний");
        otherPatientAccount = insertAccount("it_consent_other@test.ru", "patient");
        linkAccount(otherPatientAccount, otherPatient);

        template = insertPublishedSurvey("Опрос согласия", clinician);
        instance = insertCompletedInstance(patient, template);
    }

    @AfterEach
    void cleanup() {
        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.clinician_history WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM surveys.clinician_patient_notes WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM surveys.clinician_patient_visits WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM users.clinician_patients WHERE clinician_account_id = ?", accountId);
        }

        for (UUID templateId : templateIds) {
            jdbc.update("""
                            DELETE FROM surveys.answers a
                             USING surveys.survey_instance_questions q, surveys.survey_instances i
                             WHERE a.instance_question_id = q.id
                               AND q.instance_id = i.id
                               AND i.template_id = ?
                            """,
                    templateId);
            jdbc.update("""
                            DELETE FROM surveys.survey_instance_questions
                             WHERE instance_id IN (SELECT id FROM surveys.survey_instances WHERE template_id = ?)
                            """,
                    templateId);
            jdbc.update("DELETE FROM surveys.survey_instances WHERE template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_assignments WHERE survey_template_id = ?", templateId);
            jdbc.update("""
                            DELETE FROM surveys.survey_template_questions
                             WHERE template_version_id IN (
                                   SELECT id FROM surveys.survey_template_versions
                                    WHERE survey_template_id = ?)
                            """,
                    templateId);
            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
        }

        for (UUID patientId : patientIds) {
            jdbc.update("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);
            jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);
        }

        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
            jdbc.update("DELETE FROM users.accounts WHERE id = ?", accountId);
        }
    }

    // ── До approve доступа нет ──────────────────────────────────────

    /**
     * Запрос (pending) не открывает ничего: каждый врачебный эндпоинт по
     * пациенту отвечает {@code 403}, а не отдаёт данные.
     */
    @Test
    void pendingRequestDoesNotGrantAccess() {
        patients.addMine(clinician, patient);

        assertDenied(() -> clinicians.patientDetail(clinician, patient));
        assertDenied(() -> clinicians.patientSurveys(patient, clinician));
        assertDenied(() -> clinicians.startForPatient(clinician, patient, template));
        assertDenied(() -> clinicians.assign(clinician, patient, template));
        assertDenied(() -> clinicians.instance(clinician, instance));
        assertDenied(() -> clinicians.saveAnswers(instance, List.<AnswerDto>of(), clinician));
        assertDenied(() -> notes.notes(clinician, patient));
        assertDenied(() -> notes.addNote(clinician, patient, "Заметка", null));
        assertDenied(() -> notes.deleteNote(clinician, patient, UUID.randomUUID()));
        assertDenied(() -> notes.putVisit(clinician, patient, "2026-12-01"));

        assertThat(clinicians.myPatients(clinician, ""))
                .as("в «Моих пациентах» пациента нет — он в «Запросах»")
                .isEmpty();
        assertThat(patients.pendingRequests(clinician))
                .extracting(ClinicianPatientRequestDto::patientId)
                .containsExactly(patient);
    }

    /**
     * Аналитика по пациенту — тоже данные пациента: до подтверждения
     * {@code 403 «Чужой пациент»}. До миграции 44 доступ открывало ещё
     * назначение опроса, теперь — только согласие.
     */
    @Test
    void analyticsOfUnconfirmedPatientIsForbidden() {
        patients.addMine(clinician, patient);

        assertThatThrownBy(() -> accessGuard.requirePatientAccess(clinician, patient))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.message()).isEqualTo("Чужой пациент");
                });
    }

    // ── Approve ─────────────────────────────────────────────────────

    /**
     * Подтверждение открывает данные, пациент появляется в «Моих пациентах» с
     * датой «у врача с …», а второе подтверждение ничего не меняет.
     */
    @Test
    void approveGrantsAccessAndIsIdempotent() {
        patients.addMine(clinician, patient);

        UUID requestId = patients.pendingRequests(clinician).get(0).requestId();

        // Пациент видит запрос: кто просит и какие данные откроются.
        List<PatientDoctorRequestDto> requests = doctors.requests(patientAccount);

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).requestId()).isEqualTo(requestId);
        assertThat(requests.get(0).doctorAccountId()).isEqualTo(clinician);
        assertThat(requests.get(0).dataScopes())
                .containsExactly("profile", "surveys", "answers", "dynamics");

        doctors.approve(patientAccount, requestId);
        doctors.approve(patientAccount, requestId);

        assertThatCode(() -> accessGuard.requirePatientAccess(clinician, patient))
                .as("аналитика по пациенту открыта после подтверждения")
                .doesNotThrowAnyException();

        List<ClinicianPatientDto> mine = clinicians.myPatients(clinician, "");

        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).patientId()).isEqualTo(patient);
        assertThat(mine.get(0).addedAt()).as("когда врач отправил запрос").isNotNull();
        assertThat(mine.get(0).acceptedAt()).as("«пациент у врача с …»").isNotNull();

        var card = clinicians.patientDetail(clinician, patient);

        assertThat(card.patientId()).isEqualTo(patient);
        assertThat(card.addedAt()).isNotNull();
        assertThat(card.acceptedAt()).isNotNull();

        assertThat(clinicians.patientSurveys(patient, clinician)).hasSize(1);
        assertThat(clinicians.instance(clinician, instance).questions()).isNotNull();
        assertThat(notes.notes(clinician, patient).notes()).isEmpty();
        assertThat(notes.addNote(clinician, patient, "Контроль", null).text()).isEqualTo("Контроль");

        assertThat(patients.pendingRequests(clinician)).isEmpty();

        List<PatientDoctorDto> myDoctors = doctors.doctors(patientAccount);
        assertThat(myDoctors).hasSize(1);
        assertThat(myDoctors.get(0).doctorAccountId()).isEqualTo(clinician);
        assertThat(myDoctors.get(0).since()).isNotNull();
        assertThat(myDoctors.get(0).pending()).isFalse();

        assertThat(eventsOf(clinician, ClinicianHistoryService.PATIENT_ACCEPTED))
                .as("повторный approve не пишет второе событие")
                .hasSize(1);
    }

    // ── Decline ─────────────────────────────────────────────────────

    /** Отклонение оставляет доступ закрытым; повтор не пишет второе событие. */
    @Test
    void declineKeepsAccessClosedAndIsIdempotent() {
        patients.addMine(clinician, patient);

        UUID requestId = patients.pendingRequests(clinician).get(0).requestId();

        doctors.decline(patientAccount, requestId);
        doctors.decline(patientAccount, requestId);

        assertDenied(() -> clinicians.patientDetail(clinician, patient));
        assertDenied(() -> notes.notes(clinician, patient));
        assertThat(clinicians.myPatients(clinician, "")).isEmpty();
        assertThat(doctors.doctors(patientAccount)).isEmpty();

        assertThat(eventsOf(clinician, ClinicianHistoryService.PATIENT_DECLINED)).hasSize(1);

        // Новый запрос врача снова pending: пациент может передумать.
        patients.addMine(clinician, patient);

        assertThat(mineStatus(clinician, patient)).isEqualTo(ClinicianPatientLinks.PENDING);
        assertThat(doctors.requests(patientAccount)).hasSize(1);
    }

    /** Чужой запрос неотличим от несуществующего — 404. */
    @Test
    void foreignRequestIsNotFound() {
        patients.addMine(clinician, patient);

        UUID requestId = patients.pendingRequests(clinician).get(0).requestId();

        assertThatThrownBy(() -> doctors.approve(otherPatientAccount, requestId))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.message()).isEqualTo("Запрос не найден");
                });

        assertThatThrownBy(() -> doctors.decline(otherPatientAccount, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.NOT_FOUND));

        assertThat(mineStatus(clinician, patient))
                .as("чужой запрос не изменил состояние")
                .isEqualTo(ClinicianPatientLinks.PENDING);
    }

    // ── Пациент убирает врача ───────────────────────────────────────

    /**
     * Пациент убирает врача из своих: доступ закрывается, врач получает
     * событие, история (прохождения и заметка) остаётся в базе, повтор
     * идемпотентен.
     */
    @Test
    void patientRemovesDoctorAndAccessIsClosed() {
        patients.addMine(clinician, patient);
        doctors.approve(patientAccount, patients.pendingRequests(clinician).get(0).requestId());

        notes.addNote(clinician, patient, "Закрытая заметка", null);

        doctors.removeDoctor(patientAccount, clinician);
        doctors.removeDoctor(patientAccount, clinician);

        assertDenied(() -> clinicians.patientDetail(clinician, patient));
        assertDenied(() -> notes.notes(clinician, patient));

        assertThat(clinicians.myPatients(clinician, "")).isEmpty();
        assertThat(doctors.doctors(patientAccount)).isEmpty();
        assertThat(mineStatus(clinician, patient)).isEqualTo(ClinicianPatientLinks.DECLINED);

        assertThat(eventsOf(clinician, ClinicianHistoryService.PATIENT_UNLINKED)).hasSize(1);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM surveys.clinician_patient_notes"
                        + " WHERE clinician_account_id = ? AND patient_id = ?",
                Integer.class,
                clinician,
                patient
        )).as("заметка не удалена — закрыт только доступ").isEqualTo(1);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ?",
                Integer.class,
                patient
        )).as("прохождения пациента не удалены").isEqualTo(1);
    }

    // ── Backfill и обратная совместимость ───────────────────────────

    /**
     * Связь, вставленная SQL-ом без статуса (как все строки до миграции 44),
     * считается подтверждённой: {@code DEFAULT 'accepted'} — тот же backfill,
     * что делает миграция для существующих строк.
     */
    @Test
    void legacyLinkWithoutStatusIsAccepted() {
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id)"
                + " VALUES (?, ?)", clinician, patient);

        assertThat(mineStatus(clinician, patient)).isEqualTo(ClinicianPatientLinks.ACCEPTED);

        assertThat(clinicians.patientDetail(clinician, patient).patientId()).isEqualTo(patient);
        assertThat(clinicians.myPatients(clinician, "")).hasSize(1);
    }

    /** Пациент видит врача в «Моих врачах» ещё до ответа — с pending = true. */
    @Test
    void doctorsListShowsPendingRequest() {
        patients.addMine(clinician, patient);

        List<PatientDoctorDto> myDoctors = doctors.doctors(patientAccount);

        assertThat(myDoctors).hasSize(1);
        assertThat(myDoctors.get(0).pending()).isTrue();
        assertThat(myDoctors.get(0).since()).isNull();
        assertThat(doctors.doctors(otherPatientAccount)).isEmpty();
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** 403 «Нет доступа: пациент не подтвердил добавление врача». */
    private static void assertDenied(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.message())
                            .isEqualTo(ClinicianPatientLinks.NOT_ACCEPTED);
                });
    }

    private String mineStatus(UUID clinicianAccountId, UUID patientId) {
        return jdbc.queryForObject("""
                        SELECT status
                          FROM users.clinician_patients
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                String.class,
                clinicianAccountId,
                patientId
        );
    }

    private List<String> eventsOf(UUID clinicianAccountId, String type) {
        return history.history(clinicianAccountId, 100).stream()
                .filter(event -> type.equals(event.type()))
                .map(event -> type)
                .toList();
    }

    private void linkAccount(UUID accountId, UUID patientId) {
        jdbc.update("INSERT INTO users.account_patient_links (account_id, patient_id)"
                + " VALUES (?, ?)", accountId, patientId);
    }

    private UUID insertAccount(String email, String role) {
        UUID id = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-consent-" + id,
                crypto.encrypt(email)
        );

        grantRole(id, role);
        accountIds.add(id);
        return id;
    }

    private UUID insertPatient(String name, String surname) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt(name),
                crypto.encrypt(surname)
        );

        patientIds.add(id);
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
                        VALUES (?, 'other', 'closed', 'mixed', ?)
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
                        VALUES (?, 1, ?, 'published', 'mixed', now())
                        """,
                created,
                title
        );

        templateIds.add(created);
        return created;
    }

    /** Завершённое прохождение пациента: читается карточкой и прохождением. */
    private UUID insertCompletedInstance(UUID patientId, UUID templateId) {
        UUID version = jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
                templateId
        );

        OffsetDateTime startedAt = OffsetDateTime.now().minusHours(2);

        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at, completed_at,
                             status, historical_fidelity_status, questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, 'completed', 'complete', 0, 0)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                version,
                startedAt,
                startedAt.plusMinutes(10)
        );
    }
}
