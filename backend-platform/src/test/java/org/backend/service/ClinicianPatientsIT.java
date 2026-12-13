package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.ClinicianHistoryEventDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientRequestDto;
import org.backend.dto.ClinicianRemovedPatientDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест «моих пациентов» и ленты событий кабинета (миграция 31).
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>добавление в «мои» идемпотентно: одна пара
 *       {@code users.clinician_patients} и одно событие {@code patient_added}
 *       на повторный вызов;</li>
 *   <li>список «моих» содержит только своих: у второго врача его собственный
 *       набор, общий список ({@link ClinicianService#listPatients}) при этом
 *       по-прежнему показывает всех;</li>
 *   <li>удаление убирает пациента из «моих», пишет {@code patient_removed} и
 *       <b>не</b> удаляет данные: прохождения, ответы и заметки остаются;</li>
 *   <li>восстановление возвращает пациента и пишет {@code patient_restored};
 *       в «удалённых» его уже нет;</li>
 *   <li>аналитика кабинета считается только по «моим» пациентам, и убранный
 *       пациент из неё исчезает;</li>
 *   <li>лента содержит события заметки ({@code note_added}) и завершённого
 *       прохождения ({@code survey_completed}) с именем пациента и описанием;</li>
 *   <li>другой врач не видит ни чужих пациентов в «моих», ни чужих событий.</li>
 * </ul>
 *
 * <p>База — только {@code healthdiary_test}. Тест не транзакционный:
 * события истории пишутся в {@code REQUIRES_NEW} и коммитятся отдельно,
 * поэтому данные обязаны быть зафиксированы, чтобы лента их видела; убирает
 * всё за собой {@link #cleanup()}.
 */
@SpringBootTest
@ActiveProfiles("test")
class ClinicianPatientsIT {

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
    private ClinicianHistoryService historyService;

    @Autowired
    private ClinicianNotesService notes;

    @Autowired
    private SurveyService surveys;

    @Autowired
    private SurveyUsageAnalyticsService analytics;

    private UUID clinicianOne;
    private UUID clinicianTwo;

    private UUID patientOne;
    private UUID patientTwo;

    private UUID template;

    /** Все созданные аккаунты (врачи и аккаунты пациентов) — для очистки. */
    private final List<UUID> accountIds = new ArrayList<>();

    /** Все созданные строки {@code users.users} пациентов — для очистки. */
    private final List<UUID> patientIds = new ArrayList<>();

    /** Все созданные шаблоны опросов — для очистки прохождений и ответов. */
    private final List<UUID> templateIds = new ArrayList<>();

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        clinicianOne = insertClinician("it_mine_doctor_one@test.ru");
        clinicianTwo = insertClinician("it_mine_doctor_two@test.ru");

        patientOne = insertPatient("Иван", "Мойпациентов");
        patientTwo = insertPatient("Пётр", "Общийсписок");

        template = insertPublishedSurvey("Опрос для моих пациентов", clinicianOne);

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

        insertAssignment(patientOne);
        insertAssignment(patientTwo);
    }

    /**
     * Убирает всё, что создал тест: события истории и записи кабинета по
     * аккаунтам, затем прохождения/ответы/назначения/шаблоны, затем связи и
     * людей. Порядок обратный FK.
     */
    @AfterEach
    void cleanup() {
        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.clinician_history WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM surveys.clinician_patient_notes WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM surveys.clinician_patient_visits WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM users.clinician_patients WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM users.clinician_hidden_patients WHERE clinician_account_id = ?", accountId);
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
                            DELETE FROM surveys.survey_question_options
                             WHERE template_question_id IN (
                                   SELECT id FROM surveys.survey_template_questions
                                    WHERE template_version_id IN (
                                          SELECT id FROM surveys.survey_template_versions
                                           WHERE survey_template_id = ?))
                            """,
                    templateId);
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

    // ── Добавление ──────────────────────────────────────────────────

    /**
     * POST .../mine создаёт <b>запрос</b> (миграция 44), а не действующую
     * связь: ровно одна строка со статусом {@code pending}, пациент в «Моих
     * пациентах» не появляется, а запрос виден в отдельном списке «Запросы».
     * Повтор не создаёт вторую строку и второе событие.
     */
    @Test
    void addMineCreatesSinglePendingRequest() {
        patients.addMine(clinicianOne, patientOne);
        patients.addMine(clinicianOne, patientOne);

        assertThat(mineRows(clinicianOne)).as("пара «врач + пациент» ровно одна").isEqualTo(1);
        assertThat(connectionStatus(clinicianOne, patientOne))
                .isEqualTo(ClinicianPatientLinks.PENDING);
        assertThat(myPatients(clinicianOne))
                .as("до подтверждения пациента в «моих» нет")
                .isEmpty();

        assertThat(patients.pendingRequests(clinicianOne))
                .extracting(ClinicianPatientRequestDto::patientId)
                .containsExactly(patientOne);

        assertThat(historyOf(clinicianOne))
                .filteredOn(event -> ClinicianHistoryService.PATIENT_REQUESTED.equals(event.type()))
                .hasSize(1);
    }

    /** «Мои пациенты» у каждого свои; общий список показывает всех. */
    @Test
    void myPatientsAreOnlyMine() {
        linkAccepted(clinicianOne, patientOne);
        linkAccepted(clinicianTwo, patientTwo);

        assertThat(myPatients(clinicianOne)).containsExactly(patientOne);
        assertThat(myPatients(clinicianTwo)).containsExactly(patientTwo);

        assertThat(clinicians.listPatients(clinicianOne, "").stream()
                .map(ClinicianPatientDto::patientId).toList())
                .as("общий список — источник для добавления, в нём все")
                .contains(patientOne, patientTwo);

        ClinicianPatientDto mine = clinicians.myPatients(clinicianOne, "").get(0);

        assertThat(mine.addedAt()).as("в «моих» есть дата добавления").isNotNull();
        assertThat(mine.acceptedAt())
                .as("и дата согласия — «пациент у врача с …» (миграция 44)")
                .isNotNull();
    }

    /** Несуществующий пациент — 404 «Пациент не найден». */
    @Test
    void addOfUnknownPatientIs404() {
        assertThatThrownBy(() -> patients.addMine(clinicianOne, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException api = (ApiException) error;
                    assertThat(api.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.message()).isEqualTo("Пациент не найден");
                });
    }

    // ── Удаление и восстановление ───────────────────────────────────

    /**
     * Удаление убирает из «моих» и пишет событие, но данные пациента целы:
     * прохождения, ответы и заметки остаются в базе. Доступ к ним при этом
     * закрывается — пациент не подтверждал повторный запрос.
     */
    @Test
    void removeDropsFromMineAndKeepsPatientData() {
        linkAccepted(clinicianOne, patientOne);
        notes.addNote(clinicianOne, patientOne, "Контроль через месяц", null);

        patients.removeMine(clinicianOne, patientOne);

        assertThat(myPatients(clinicianOne)).doesNotContain(patientOne);
        assertThat(mineRows(clinicianOne)).isZero();

        assertThat(historyOf(clinicianOne))
                .filteredOn(event -> "patient_removed".equals(event.type()))
                .hasSize(1);

        List<ClinicianRemovedPatientDto> removed = patients.removed(clinicianOne);

        assertThat(removed).hasSize(1);
        assertThat(removed.get(0).patientId()).isEqualTo(patientOne);
        assertThat(removed.get(0).displayName()).isEqualTo("Иван Мойпациентов");
        assertThat(removed.get(0).removedAt()).isNotNull();

        assertThat(countInstances(patientOne)).as("прохождения пациента не удалены").isEqualTo(1);
        assertThat(countAnswers(patientOne)).isEqualTo(1);
        assertThat(countNotes(clinicianOne))
                .as("заметка осталась в базе, хотя доступ к пациенту закрыт")
                .isEqualTo(1);

        assertThatThrownBy(() -> notes.notes(clinicianOne, patientOne))
                .as("удаление из «моих» закрывает доступ к заметкам")
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    /** Повторное удаление — 204 без второго события. */
    @Test
    void removeIsIdempotent() {
        linkAccepted(clinicianOne, patientOne);

        patients.removeMine(clinicianOne, patientOne);
        patients.removeMine(clinicianOne, patientOne);

        assertThat(historyOf(clinicianOne))
                .filteredOn(event -> "patient_removed".equals(event.type()))
                .hasSize(1);
    }

    /**
     * Восстановление — это новый запрос (миграция 44), а не возврат доступа:
     * согласие не передаётся вместе с пациентом, поэтому пациент снова
     * оказывается в «Запросах», а не в «Моих пациентах».
     */
    @Test
    void restoreSendsNewRequest() {
        linkAccepted(clinicianOne, patientOne);
        patients.removeMine(clinicianOne, patientOne);

        patients.restore(clinicianOne, patientOne);

        assertThat(connectionStatus(clinicianOne, patientOne))
                .isEqualTo(ClinicianPatientLinks.PENDING);
        assertThat(myPatients(clinicianOne)).isEmpty();
        assertThat(patients.removed(clinicianOne))
                .as("пациент вернулся в «Запросы», а не в «удалённые»")
                .isEmpty();
        assertThat(patients.pendingRequests(clinicianOne))
                .extracting(ClinicianPatientRequestDto::patientId)
                .containsExactly(patientOne);

        patients.restore(clinicianOne, patientOne);

        assertThat(mineRows(clinicianOne)).as("повтор не создаёт второй строки").isEqualTo(1);
        assertThat(historyOf(clinicianOne))
                .filteredOn(event -> ClinicianHistoryService.PATIENT_REQUESTED.equals(event.type()))
                .hasSize(1);
    }

    // ── Аналитика ───────────────────────────────────────────────────

    /**
     * Аналитика кабинета считается только по подтверждённым «моим» пациентам:
     * чужой пациент и пациент с неподтверждённым запросом не попадают ни в
     * сводку, ни в разбивку, ни в ответы; после удаления из «моих» исчезает и
     * свой.
     */
    @Test
    void analyticsCountsOnlyMyPatients() {
        linkAccepted(clinicianOne, patientOne);

        SurveyUsageAnalyticsDto afterAdd = analytics.cabinetAnalytics(clinicianOne, template);

        assertThat(afterAdd.totals().patients()).as("только мой пациент").isEqualTo(1);
        assertThat(afterAdd.totals().instances()).isEqualTo(1);
        assertThat(afterAdd.totals().assignments()).as("назначение чужого не считается").isEqualTo(1);
        assertThat(afterAdd.questions().get(0).answered()).isEqualTo(1);
        assertThat(afterAdd.questions().get(0).lastValues()).containsExactly("Хорошо");

        patients.removeMine(clinicianOne, patientOne);

        SurveyUsageAnalyticsDto afterRemove = analytics.cabinetAnalytics(clinicianOne, template);

        assertThat(afterRemove.totals().patients()).as("убранный пациент не считается").isZero();
        assertThat(afterRemove.totals().instances()).isZero();
        assertThat(afterRemove.questions().get(0).answered()).isZero();
    }

    /**
     * Неподтверждённый запрос аналитику не наполняет (миграция 44): doctor
     * видит пациента в «Запросах», но его прохождения не попадают в цифры
     * кабинета, пока пациент не подтвердил связь.
     */
    @Test
    void pendingRequestDoesNotCountInAnalytics() {
        patients.addMine(clinicianOne, patientOne);

        SurveyUsageAnalyticsDto analyticsDto = analytics.cabinetAnalytics(clinicianOne, template);

        assertThat(analyticsDto.totals().patients()).isZero();
        assertThat(analyticsDto.totals().instances()).isZero();
        assertThat(analyticsDto.totals().assignments()).isZero();
    }

    /**
     * Другой врач не видит пациентов первого ни в «моих», ни в «удалённых»,
     * ни в ленте. Аналитика здесь не спрашивается: чужой опрос закрыт для
     * него отдельной проверкой ({@code 403 «Чужой опрос»}), а расчёт только по
     * своим пациентам проверен в {@link #analyticsCountsOnlyMyPatients}.
     */
    @Test
    void otherClinicianDoesNotSeeMyPatients() {
        linkAccepted(clinicianOne, patientOne);

        assertThat(myPatients(clinicianTwo)).isEmpty();
        assertThat(patients.removed(clinicianTwo)).isEmpty();
        assertThat(patients.pendingRequests(clinicianTwo)).isEmpty();
        assertThat(historyOf(clinicianTwo)).isEmpty();
    }

    // ── История ─────────────────────────────────────────────────────

    /**
     * Лента: запрос, заметка и завершённое прохождение — с именем пациента,
     * датой и кратким описанием, новые сверху.
     */
    @Test
    void historyContainsAddNoteAndSurveyEvents() {
        linkAccepted(clinicianOne, patientOne);

        notes.addNote(clinicianOne, patientOne, "Жалобы на головную боль", null);

        UUID version = jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
                template
        );

        UUID instance = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at, status,
                             historical_fidelity_status, questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, 'active', 'complete', 1, 0)
                        RETURNING id
                        """,
                UUID.class,
                patientOne,
                template,
                version,
                OffsetDateTime.now().minusMinutes(30)
        );

        UUID instanceQuestion = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        SELECT ?, ?, id, 1, 1, 'Как самочувствие?', 'text', 'shown'
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                         ORDER BY order_number
                         LIMIT 1
                        RETURNING id
                        """,
                UUID.class,
                instance,
                version,
                version
        );

        AnswerDto answer = new AnswerDto();
        answer.setSurveyInstanceQuestionId(instanceQuestion);
        answer.setClientId("it-mine-" + UUID.randomUUID());
        answer.setAnswerValue("Хорошо");

        surveys.saveAnswersAsClinician(instance, List.of(answer), clinicianOne);

        /*
         * Статус прохождения читаем не из БД: изменения JPA уходят в базу на
         * коммите транзакции (обёртка теста откатывает её в конце), поэтому
         * jdbc-запрос видит старую строку. Признак завершения — событие
         * survey_completed: оно пишется в том же переходе и уже проверяется
         * ниже.
         */
        List<ClinicianHistoryEventDto> history = historyOf(clinicianOne);

        assertThat(history).extracting(ClinicianHistoryEventDto::type)
                .contains("note_added", "survey_completed");

        assertThat(history).allSatisfy(event -> {
            assertThat(event.at()).isNotNull();
            assertThat(event.patient().id()).isEqualTo(patientOne);
            assertThat(event.patient().displayName()).isEqualTo("Иван Мойпациентов");
            assertThat(event.summary()).isNotBlank();
        });

        ClinicianHistoryEventDto note = history.stream()
                .filter(event -> "note_added".equals(event.type()))
                .findFirst()
                .orElseThrow();

        assertThat(note.details().get("preview")).isNull();
        assertThat(note.details().get("noteId")).isNotNull();
        assertThat(note.summary()).isEqualTo("Новая заметка о пациенте Иван Мойпациентов");

        ClinicianHistoryEventDto completed = history.stream()
                .filter(event -> "survey_completed".equals(event.type()))
                .findFirst()
                .orElseThrow();

        assertThat(completed.details().get("surveyTitle")).isEqualTo("Опрос для моих пациентов");
        assertThat(completed.summary()).contains("Опрос для моих пациентов");

        assertThat(history.get(0).at())
                .as("новые события сверху")
                .isAfterOrEqualTo(history.get(history.size() - 1).at());
    }

    /** Лента ограничена текущим врачом: чужих событий в ней нет. */
    @Test
    void historyIsScopedToClinician() {
        linkAccepted(clinicianOne, patientOne);
        notes.addNote(clinicianOne, patientOne, "Заметка первого врача", null);

        assertThat(historyOf(clinicianTwo)).isEmpty();
    }

    /**
     * Пациент не в «моих» и связь не подтверждена — событий по нему нет:
     * лента не должна показывать работу с пациентами, которых врач себе не
     * добавлял, а заметку по такому пациенту писать нельзя вовсе (403).
     */
    @Test
    void historyIgnoresPatientsThatAreNotMine() {
        assertThatThrownBy(() -> notes.addNote(
                clinicianOne, patientTwo, "Заметка по чужому пациенту", null))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(historyOf(clinicianOne)).isEmpty();
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private List<UUID> myPatients(UUID clinicianAccountId) {
        return clinicians.myPatients(clinicianAccountId, "").stream()
                .map(ClinicianPatientDto::patientId)
                .toList();
    }

    private List<ClinicianHistoryEventDto> historyOf(UUID clinicianAccountId) {
        return historyService.history(clinicianAccountId, 100);
    }

    private int mineRows(UUID clinicianAccountId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM users.clinician_patients WHERE clinician_account_id = ?",
                Integer.class,
                clinicianAccountId
        );
    }

    /**
     * Подтверждённая связь — то, что появляется после
     * {@code POST /api/patients/doctor-requests/{id}/approve}. Событий не
     * пишет: лента пациента-стороны проверяется отдельным IT
     * ({@code PatientDoctorConsentIT}).
     */
    private void linkAccepted(UUID clinician, UUID patient) {
        jdbc.update("""
                        INSERT INTO users.clinician_patients AS cp
                            (clinician_account_id, patient_id, status,
                             requested_at, responded_at, requested_by_account_id)
                        VALUES (?, ?, 'accepted', now(), now(), ?)
                        ON CONFLICT (clinician_account_id, patient_id) DO UPDATE
                           SET status = 'accepted',
                               responded_at = now()
                        """,
                clinician,
                patient,
                clinician
        );
    }

    private String connectionStatus(UUID clinician, UUID patient) {
        return jdbc.queryForObject("""
                        SELECT status
                          FROM users.clinician_patients
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                String.class,
                clinician,
                patient
        );
    }

    private int countNotes(UUID clinician) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.clinician_patient_notes"
                        + " WHERE clinician_account_id = ?",
                Integer.class,
                clinician
        );
    }

    private int countInstances(UUID patientId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ?",
                Integer.class,
                patientId
        );
    }

    private int countAnswers(UUID patientId) {
        return jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.answers a
                          JOIN surveys.survey_instance_questions q ON q.id = a.instance_question_id
                          JOIN surveys.survey_instances i ON i.id = q.instance_id
                         WHERE i.user_id = ?
                        """,
                Integer.class,
                patientId
        );
    }

    private UUID insertClinician(String email) {
        UUID accountId = insertAccount(email);
        grantRole(accountId, "clinician");
        return accountId;
    }

    private UUID insertPatient(String name, String surname) {
        UUID accountId = insertAccount("it_mine_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru");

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

        patientIds.add(patient);
        return patient;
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

        accountIds.add(id);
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

    private void insertAssignment(UUID patient) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, is_active)
                        VALUES (?, ?, ?, 'latest_published', true)
                        """,
                patient,
                template,
                clinicianOne
        );
    }

    /** Завершённое прохождение с текстовым ответом: попадает в сводку и ответы. */
    private void insertAnsweredInstance(UUID patient, UUID versionId, UUID questionId, String answer) {
        OffsetDateTime startedAt = OffsetDateTime.now();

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
