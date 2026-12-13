package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.security.CryptoService;
import org.backend.security.TokenService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Удаление опроса врачом = остановка с причиной и уведомлением пациента
 * (миграция 37) — на живой базе {@code healthdiary_test} и через HTTP.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>{@code DELETE /api/constructor/surveys/{id}} с телом
 *       {@code {"reason":"…"}} отвечает 204: шаблон архивируется с датой,
 *       причиной и автором; активные назначения гаснут
 *       ({@code is_active = false}, {@code ended_at}); расписания этих
 *       назначений тоже; открытые прохождения ({@code active}/{@code partial})
 *       становятся {@code abandoned}, а завершённое прохождение и его ответы
 *       остаются историей;</li>
 *   <li>пациент, у которого было и назначение, и прохождения, получает РОВНО
 *       одно уведомление (дедуп): {@code GET /api/notifications} отдаёт
 *       {@code kind/title/body/createdAt/readAt/surveyTemplateId/surveyTitle}
 *       и {@code unread = 1}; причина и название опроса — внутри {@code body};</li>
 *   <li>{@code POST /api/notifications/{id}/read} → 204, после него
 *       {@code readAt} заполнен, {@code unread = 0}, {@code unreadOnly=true}
 *       список пуст; повторная отметка не падает;</li>
 *   <li>повторный DELETE уже остановленного опроса — 204 без новых
 *       уведомлений и без перезаписи причины и даты первой остановки;</li>
 *   <li>удаление без причины и с причиной короче 3 символов — 400 «Укажите
 *       причину удаления (минимум 3 символа)», шаблон не архивирован;</li>
 *   <li>чужой опрос — 403 «Чужой опрос», шаблон не архивирован;</li>
 *   <li>пациент не видит чужие уведомления: у второго пациента лента пуста,
 *       а отметка о прочтении чужого уведомления даёт 404;</li>
 *   <li>{@code POST /api/notifications/read-all} отмечает всё и идемпотентен.</li>
 * </ul>
 *
 * <h2>Почему аккаунты заводятся SQL, а не через API</h2>
 *
 * Вход и регистрация идут через {@code RateLimitFilter}, а все IT-классы
 * делят один Spring-контекст и одну квоту: регистрировать аккаунты через
 * HTTP на каждый тест — значит ронять соседние IT ответом 429. Поэтому
 * аккаунты создаются прямым INSERT (email шифруется {@link CryptoService}),
 * а токен — {@link TokenService#issue}. HTTP вызывается только там, где он и
 * есть предмет проверки.
 *
 * <h2>База</h2>
 *
 * Только {@code healthdiary_test} (профиль {@code test}): тест отказывается
 * работать с адресом, оканчивающимся на {@code /DB}. Каждый тест заводит
 * своих пациентов и свой шаблон, поэтому лента одного теста не видит
 * уведомлений другого; за собой класс убирает всё в {@link #cleanup()}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SurveyArchiveNotificationsIT {

    private static final String REASON_REQUIRED = "Укажите причину удаления (минимум 3 символа)";
    private static final String SURVEY_ARCHIVED_TITLE = "Опрос остановлен";

    private final ObjectMapper mapper = new ObjectMapper();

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

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Врач-владелец опросов и его токен. */
    private UUID doctorAccount;
    private String doctorToken;

    /** Второй врач: его токен на чужой опрос даёт 403. */
    private String otherDoctorToken;

    /** Созданное тестом: убирается в {@link #cleanup()}. */
    private final List<UUID> templateIds = new ArrayList<>();
    private final List<UUID> accountIds = new ArrayList<>();
    private final List<UUID> patientIds = new ArrayList<>();

    @BeforeAll
    void seedAccounts() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        doctorAccount = createAccount("it_archive_doctor");
        grantRole(doctorAccount, "clinician");
        doctorToken = tokenService.issue(doctorAccount);

        UUID otherDoctor = createAccount("it_archive_other_doctor");
        grantRole(otherDoctor, "clinician");
        otherDoctorToken = tokenService.issue(otherDoctor);
    }

    // ── Остановка опроса ────────────────────────────────────────────

    /**
     * Полный сценарий: удаление с причиной останавливает назначения и
     * прохождения, а пациент видит уведомление и может отметить его
     * прочитанным.
     */
    @Test
    void doctorStopsSurveyWithReasonAndPatientGetsNotification() throws Exception {
        Survey survey = seedSurvey("ИТ Остановка опроса");
        Patient patient = createPatient("it_archive_patient");

        UUID assignment = insertAssignment(survey.templateId(), patient.patientId());
        insertSchedule(assignment);
        UUID active = insertInstance(survey, patient, assignment, "active", 0, null);
        UUID partial = insertInstance(survey, patient, assignment, "partial", 1, null);
        // Завершённое прохождение — история: completed_at заполняется
        // хелпером (CHECK survey_instances_check: не раньше started_at).
        UUID completed = insertInstance(survey, patient, assignment, "completed", 2, null);

        ResponseEntity<String> response = deleteSurvey(doctorToken, survey.templateId(), "Клинически устарел");

        assertThat(response.getStatusCode())
                .as("успех — тот же 204, что и раньше")
                .isEqualTo(HttpStatus.NO_CONTENT);

        // 1. Шаблон архивирован с причиной, датой и автором.
        var template = jdbc.queryForMap("""
                SELECT is_archived, archived_at, archive_reason, archived_by_account_id
                  FROM surveys.survey_templates WHERE id = ?
                """, survey.templateId());

        assertThat(template.get("is_archived")).isEqualTo(true);
        assertThat(template.get("archived_at")).isNotNull();
        assertThat(template.get("archive_reason")).isEqualTo("Клинически устарел");
        assertThat(template.get("archived_by_account_id")).isEqualTo(doctorAccount);

        // 2. Назначение и его расписание погашены, ended_at заполнен.
        var assignmentRow = jdbc.queryForMap("""
                SELECT is_active, ended_at FROM surveys.survey_assignments WHERE id = ?
                """, assignment);

        assertThat(assignmentRow.get("is_active")).isEqualTo(false);
        assertThat(assignmentRow.get("ended_at")).as("окончание назначения — first time").isNotNull();

        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM surveys.survey_assignment_schedules
                 WHERE assignment_id = ? AND is_active
                """, Integer.class, assignment))
                .as("генератор не должен видеть живое расписание")
                .isZero();

        // 3. Открытые прохождения остановлены, завершённое — нет.
        assertThat(instanceStatus(active)).isEqualTo("abandoned");
        assertThat(instanceStatus(partial)).isEqualTo("abandoned");
        assertThat(instanceStatus(completed))
                .as("историю не трогаем: завершённое прохождение остаётся completed")
                .isEqualTo("completed");
        assertThat(jdbc.queryForObject("""
                SELECT completed_at FROM surveys.survey_instances WHERE id = ?
                """, OffsetDateTime.class, completed))
                .as("completed_at остановленного прохождения не выдумывается")
                .isNotNull();

        // 4. Уведомлений ровно одно: пациент попал и в назначение, и в
        //    прохождения, но дубликатов быть не должно.
        assertThat(notificationCount(survey.templateId()))
                .as("один пациент — одно уведомление, хотя он и назначен, и проходил")
                .isEqualTo(1);

        // 5. Пациент видит уведомление: текст, название, причина.
        JsonNode page = getJson(patient.token(), "/api/notifications");

        assertThat(page.path("unread").asLong()).isEqualTo(1);
        assertThat(page.path("items").size()).isEqualTo(1);

        JsonNode item = page.path("items").get(0);

        assertThat(item.path("kind").asText()).isEqualTo("survey_archived");
        assertThat(item.path("title").asText()).isEqualTo(SURVEY_ARCHIVED_TITLE);
        assertThat(item.path("body").asText()).isEqualTo(
                "Врач остановил прохождение опроса «ИТ Остановка опроса». Причина: Клинически устарел");
        assertThat(item.path("createdAt").asText()).isNotBlank();
        assertThat(item.path("readAt").isNull()).as("новое уведомление непрочитано").isTrue();
        assertThat(item.path("surveyTemplateId").asText()).isEqualTo(survey.templateId().toString());
        assertThat(item.path("surveyTitle").asText()).isEqualTo("ИТ Остановка опроса");

        long notificationId = item.path("id").asLong();
        assertThat(notificationId).isPositive();

        // 6. Отметка о прочтении: 204, readAt заполнен, unread = 0.
        assertThat(post(patient.token(), "/api/notifications/" + notificationId + "/read").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        JsonNode afterRead = getJson(patient.token(), "/api/notifications");

        assertThat(afterRead.path("unread").asLong()).isZero();
        assertThat(afterRead.path("items").get(0).path("readAt").isNull()).isFalse();
        assertThat(afterRead.path("items").get(0).path("readAt").asText()).isNotBlank();

        // Повторная отметка идемпотентна.
        assertThat(post(patient.token(), "/api/notifications/" + notificationId + "/read").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        // unreadOnly=true больше ничего не отдаёт.
        JsonNode unreadOnly = getJson(patient.token(), "/api/notifications?unreadOnly=true");

        assertThat(unreadOnly.path("items")).isEmpty();
        assertThat(unreadOnly.path("unread").asLong()).isZero();
    }

    /** Повторный DELETE не плодит уведомления и не перезаписывает первую остановку. */
    @Test
    void repeatDeleteIsIdempotentAndCreatesNoNewNotifications() {
        Survey survey = seedSurvey("ИТ Повторное удаление");
        Patient patient = createPatient("it_archive_repeat_patient");

        UUID assignment = insertAssignment(survey.templateId(), patient.patientId());
        insertSchedule(assignment);

        assertThat(deleteSurvey(doctorToken, survey.templateId(), "Первая причина").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        var first = jdbc.queryForMap("""
                SELECT archived_at, archive_reason FROM surveys.survey_templates WHERE id = ?
                """, survey.templateId());

        int notificationsAfterFirst = notificationCount(survey.templateId());
        assertThat(notificationsAfterFirst).isEqualTo(1);

        assertThat(deleteSurvey(doctorToken, survey.templateId(), "Вторая причина").getStatusCode())
                .as("повторное удаление успешно")
                .isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(notificationCount(survey.templateId()))
                .as("новых уведомлений не появилось")
                .isEqualTo(notificationsAfterFirst);

        var second = jdbc.queryForMap("""
                SELECT archived_at, archive_reason FROM surveys.survey_templates WHERE id = ?
                """, survey.templateId());

        assertThat(second.get("archive_reason"))
                .as("первая причина — факт, повтор её не перезаписывает")
                .isEqualTo("Первая причина");
        assertThat(second.get("archived_at")).isEqualTo(first.get("archived_at"));

        assertThat(instanceStatuses(survey.templateId())).isEmpty();
    }

    /** Пациенту с прохождениями, но без назначения, уведомление тоже приходит. */
    @Test
    void patientWithInstancesButNoAssignmentIsNotified() {
        Survey survey = seedSurvey("ИТ Только прохождения");
        Patient patient = createPatient("it_archive_instance_patient");

        // Назначение уже погашено до остановки, но прохождение осталось.
        UUID assignment = insertAssignment(survey.templateId(), patient.patientId());
        jdbc.update("UPDATE surveys.survey_assignments SET is_active = false WHERE id = ?", assignment);

        insertInstance(survey, patient, assignment, "active", 0, null);

        assertThat(deleteSurvey(doctorToken, survey.templateId(), "Врач остановил опрос").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(notificationCount(survey.templateId())).isEqualTo(1);
        assertThat(instanceStatuses(survey.templateId())).containsExactly("abandoned");
    }

    // ── Отказы ──────────────────────────────────────────────────────

    /** Без причины и с причиной короче трёх символов — 400, шаблон цел. */
    @Test
    void deleteWithoutReasonIs400() throws Exception {
        Survey survey = seedSurvey("ИТ Без причины");

        ResponseEntity<String> noBody = deleteSurvey(doctorToken, survey.templateId(), null);

        assertThat(noBody.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorText(noBody)).isEqualTo(REASON_REQUIRED);

        ResponseEntity<String> blank = deleteSurvey(doctorToken, survey.templateId(), "   ");
        assertThat(blank.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorText(blank)).isEqualTo(REASON_REQUIRED);

        ResponseEntity<String> tooShort = deleteSurvey(doctorToken, survey.templateId(), "ok");
        assertThat(tooShort.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorText(tooShort)).isEqualTo(REASON_REQUIRED);

        assertThat(jdbc.queryForObject("""
                SELECT is_archived FROM surveys.survey_templates WHERE id = ?
                """, Boolean.class, survey.templateId()))
                .as("без причины опрос не архивируется")
                .isFalse();
    }

    /** Чужой опрос — 403 и никаких изменений. */
    @Test
    void deleteOfForeignSurveyIs403() throws Exception {
        Survey survey = seedSurvey("ИТ Чужой опрос");
        Patient patient = createPatient("it_archive_foreign_patient");
        insertAssignment(survey.templateId(), patient.patientId());

        ResponseEntity<String> response = deleteSurvey(otherDoctorToken, survey.templateId(), "Хочу удалить");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorText(response)).isEqualTo("Чужой опрос");

        assertThat(jdbc.queryForObject("""
                SELECT is_archived FROM surveys.survey_templates WHERE id = ?
                """, Boolean.class, survey.templateId()))
                .isFalse();
        assertThat(notificationCount(survey.templateId())).isZero();
    }

    // ── Изоляция пациентов ──────────────────────────────────────────

    /** Пациент не видит чужие уведомления и не может отметить их прочитанными. */
    @Test
    void patientDoesNotSeeOtherPatientsNotifications() throws Exception {
        Survey survey = seedSurvey("ИТ Чужие уведомления");
        Patient owner = createPatient("it_archive_owner_patient");
        Patient stranger = createPatient("it_archive_stranger_patient");

        insertAssignment(survey.templateId(), owner.patientId());

        assertThat(deleteSurvey(doctorToken, survey.templateId(), "Остановлен для всех").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        long ownerNotification = jdbc.queryForObject("""
                SELECT id FROM surveys.patient_notifications
                 WHERE survey_template_id = ? AND patient_id = ?
                """, Long.class, survey.templateId(), owner.patientId());

        // Чужой пациент: пустая лента.
        JsonNode strangerPage = getJson(stranger.token(), "/api/notifications");
        assertThat(strangerPage.path("items")).isEmpty();
        assertThat(strangerPage.path("unread").asLong()).isZero();

        // Чужое уведомление неотличимо от несуществующего — 404.
        ResponseEntity<String> readForeign =
                post(stranger.token(), "/api/notifications/" + ownerNotification + "/read");

        assertThat(readForeign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorText(readForeign)).isEqualTo("Уведомление не найдено");

        // И чужой 404 ничего не прочитал у владельца.
        assertThat(getJson(owner.token(), "/api/notifications").path("unread").asLong())
                .as("чужая отметка не могла отметиться у владельца")
                .isEqualTo(1);
    }

    /** «Отметить всё прочитанным» — 204, unread = 0, повтор не падает. */
    @Test
    void readAllMarksEverything() throws Exception {
        Survey survey = seedSurvey("ИТ Прочитать всё");
        Patient patient = createPatient("it_archive_readall_patient");

        insertAssignment(survey.templateId(), patient.patientId());

        assertThat(deleteSurvey(doctorToken, survey.templateId(), "Причина для всех").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(post(patient.token(), "/api/notifications/read-all").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        JsonNode page = getJson(patient.token(), "/api/notifications");
        assertThat(page.path("unread").asLong()).isZero();
        assertThat(page.path("items").get(0).path("readAt").isNull()).isFalse();

        // Идемпотентно: отмечать больше нечего, но ответ тот же.
        assertThat(post(patient.token(), "/api/notifications/read-all").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
    }

    // ── HTTP ────────────────────────────────────────────────────────

    /** DELETE с телом причины; {@code body == null} — старый клиент без тела. */
    private ResponseEntity<String> deleteSurvey(String token, UUID templateId, String reason) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        HttpEntity<String> entity;

        if (reason == null) {
            entity = new HttpEntity<>(headers);
        } else {
            headers.setContentType(MediaType.APPLICATION_JSON);
            // Текст причины экранируется Jackson'ом: кавычки и переводы строк
            // в причине врача не должны ломать JSON.
            String json = "{\"reason\":" + mapper.getNodeFactory().textNode(reason).toString() + "}";
            entity = new HttpEntity<>(json, headers);
        }

        return rest.exchange(
                "/api/constructor/surveys/" + templateId,
                HttpMethod.DELETE,
                entity,
                String.class
        );
    }

    private ResponseEntity<String> post(String token, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(headers), String.class);
    }

    private JsonNode getJson(String token, String path) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<String> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(response.getStatusCode())
                .as("GET " + path)
                .isEqualTo(HttpStatus.OK);

        return mapper.readTree(response.getBody());
    }

    private String errorText(ResponseEntity<String> response) throws Exception {
        return mapper.readTree(response.getBody()).path("error").asText();
    }

    // ── Работа с БД ─────────────────────────────────────────────────

    private record Survey(UUID templateId, UUID versionId) {
    }

    private record Patient(UUID accountId, UUID patientId, String token) {
    }

    private Survey seedSurvey(String title) {
        UUID templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code, created_by_account_id)
                        VALUES (?, 'other', 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                doctorAccount
        );

        templateIds.add(templateId);

        UUID versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, ?, 'published', 'patient', now())
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title
        );

        return new Survey(templateId, versionId);
    }

    private Patient createPatient(String emailPrefix) {
        UUID accountId = createAccount(emailPrefix);
        grantRole(accountId, "patient");

        UUID patientId = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt("ИТ"),
                crypto.encrypt("Пациент")
        );

        patientIds.add(patientId);

        jdbc.update("""
                INSERT INTO users.account_patient_links (account_id, patient_id)
                VALUES (?, ?)
                """, accountId, patientId);

        return new Patient(accountId, patientId, tokenService.issue(accountId));
    }

    private UUID insertAssignment(UUID templateId, UUID patientId) {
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
                doctorAccount
        );
    }

    private void insertSchedule(UUID assignmentId) {
        jdbc.update("""
                INSERT INTO surveys.survey_assignment_schedules
                    (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                VALUES (?, 'daily', '09:00'::time, 'Europe/Moscow', true)
                """, assignmentId);
    }

    /** Прохождение; {@code offsetMinutes} разводит started_at уникального индекса. */
    private UUID insertInstance(
            Survey survey,
            Patient patient,
            UUID assignment,
            String status,
            int offsetMinutes,
            OffsetDateTime completedAt
    ) {
        OffsetDateTime startedAt = OffsetDateTime.now().minusHours(2).plusMinutes(offsetMinutes);

        // Завершённое прохождение: completed_at не раньше started_at
        // (CHECK survey_instances_check); открытые — без completed_at.
        OffsetDateTime finishedAt = completedAt == null && "completed".equals(status)
                ? startedAt.plusMinutes(10)
                : completedAt;

        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', 0, 0)
                        RETURNING id
                        """,
                UUID.class,
                patient.patientId(),
                survey.templateId(),
                survey.versionId(),
                assignment,
                startedAt,
                finishedAt,
                status
        );
    }

    private String instanceStatus(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT status FROM surveys.survey_instances WHERE id = ?",
                String.class,
                instanceId
        );
    }

    private List<String> instanceStatuses(UUID templateId) {
        return jdbc.queryForList(
                "SELECT status FROM surveys.survey_instances WHERE template_id = ? ORDER BY status",
                String.class,
                templateId
        );
    }

    private int notificationCount(UUID templateId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.patient_notifications WHERE survey_template_id = ?",
                Integer.class,
                templateId
        );
    }

    private UUID createAccount(String emailPrefix) {
        UUID id = UUID.randomUUID();
        String email = emailPrefix + "_" + id.toString().substring(0, 8) + "@test.ru";

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-archive-" + id,
                crypto.encrypt(email)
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

    // ── Уборка ──────────────────────────────────────────────────────

    @AfterAll
    void cleanup() {
        for (UUID templateId : templateIds) {
            jdbc.update("DELETE FROM surveys.patient_notifications WHERE survey_template_id = ?", templateId);
            jdbc.update("""
                    DELETE FROM surveys.survey_instance_questions
                     WHERE instance_id IN (
                           SELECT id FROM surveys.survey_instances WHERE template_id = ?
                     )
                    """, templateId);
            jdbc.update("DELETE FROM surveys.survey_instances WHERE template_id = ?", templateId);
            jdbc.update("""
                    DELETE FROM surveys.survey_assignment_schedules
                     WHERE assignment_id IN (
                           SELECT id FROM surveys.survey_assignments WHERE survey_template_id = ?
                     )
                    """, templateId);
            jdbc.update("DELETE FROM surveys.survey_assignments WHERE survey_template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
        }

        for (UUID patientId : patientIds) {
            jdbc.update("DELETE FROM surveys.patient_notifications WHERE patient_id = ?", patientId);
            // patients FK — ON DELETE RESTRICT: связь аккаунт↔пациент убираем
            // раньше самой строки пациента.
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
