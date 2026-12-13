package org.backend.service;

import org.backend.dto.ClinicianPatientSurveyDto;
import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.security.RateLimitService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Явное завершение ветвящегося опроса и процент прохождения в кабинете.
 *
 * <h2>Проблема</h2>
 *
 * <p>{@code SurveyService.recomputeProgress} ставит {@code completed} только
 * когда {@code questions_answered >= questions_total}. В опросе с ветвлением
 * часть вопросов пациенту не показывается, ответить на них он не может —
 * прохождение навсегда оставалось {@code active}/{@code partial}, а кабинет
 * показывал «меньше 100%» у полностью пройденного опроса.
 *
 * <h2>Что проверяется</h2>
 *
 * <ol>
 *   <li>{@code POST /api/surveys/{instanceId}/complete} завершает прохождение с
 *       ветвлением ({@code answered = 3 < total = 8}): {@code 200},
 *       {@code status = completed}, {@code completedAt} не раньше
 *       {@code started_at}, {@code questions_answered} — фактическое число
 *       ответов, событие {@code survey_completed} в ленте кабинета;</li>
 *   <li>повторный вызов идемпотентен: {@code 200} с тем же
 *       {@code completedAt}, второго события нет;</li>
 *   <li>чужое и несуществующее прохождение — {@code 404} (неразличимы
 *       намеренно), отменённое — {@code 409};</li>
 *   <li>кабинет ({@code GET /api/clinician/patients/{id}/surveys}) отдаёт
 *       {@code completionPercent}: {@code 100} у завершённого ветвящегося,
 *       {@code 0} у неначатого, долю ответов у начатого;</li>
 *   <li>история пациента ({@code StatisticsService.getHistory}) отдаёт
 *       {@code 100} для завершённого ветвящегося прохождения.</li>
 * </ol>
 *
 * <p>База — только {@code healthdiary_test}. Тест не транзакционный: событие
 * ленты пишется в {@code REQUIRES_NEW} и должно быть видно из {@code jdbc},
 * а endpoint идёт по настоящему HTTP (Bearer-токен пациента). Всё созданное
 * убирает {@link #cleanup()}: сначала данные шаблона и лента, затем аккаунты
 * тем же API удаления, что и в жизни.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurveyCompletionIT {

    private static final String PASSWORD = "Complete12345";

    /** Вопросов в шаблоне: 8, как в примере задачи (отвечено 3 из 8). */
    private static final int QUESTIONS_TOTAL = 8;

    private static final String SURVEY_TITLE = "ИТ Завершение с ветвлением";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private StatisticsService statistics;

    /** Страховка от случайного запуска на рабочей базе. */
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Созданные аккаунты: удаляются через API в {@link #cleanup()}. */
    private final List<Account> created = new ArrayList<>();

    private Account patient;
    private Account otherPatient;
    private Account clinician;

    private UUID templateId;
    private UUID versionId;

    /** Вопросы версии по {@code order_number}: из них собираются снимки. */
    private final List<UUID> templateQuestions = new ArrayList<>();

    /**
     * Счётчик прохождений теста: {@code started_at} обязан различаться.
     *
     * <p>Уникальный индекс {@code one_instance_per_patient_template_start}
     * (миграция 21) смотрит на «пациент + шаблон + точное время», а часы
     * Windows в плотном цикле вставок отдают одно и то же значение дважды:
     * тест изредка падал на {@code DuplicateKeyException} вместо проверки
     * процента. Разносим время начала на секунды — на смысл проверок это не
     * влияет, а флак уходит.
     */
    private int instanceSequence;

    // ── Посев и очистка ─────────────────────────────────────────────

    @BeforeAll
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест регистрирует аккаунты и пишет прохождения, поэтому идёт только "
                        + "в healthdiary_test (см. application-test.properties)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Квоты RateLimitFilter общие для всех IT-классов и живут в памяти
        // процесса: чужой расход не должен превращать регистрацию в 429.
        resetRateLimits();

        patient = register("ИТ Пациент Завершения");
        otherPatient = register("ИТ Чужой Пациент");
        clinician = register("ИТ Врач Завершения");

        // Кабинет требует роль clinician, регистрация выдаёт только patient.
        jdbc.update(
                "INSERT INTO users.account_roles(account_id, role_code) "
                        + "VALUES (?::uuid, 'clinician') ON CONFLICT DO NOTHING",
                clinician.accountId()
        );

        // Пациент в «моих» у врача: только тогда survey_completed попадает в ленту.
        jdbc.update("""
                        INSERT INTO users.clinician_patients (clinician_account_id, patient_id)
                        VALUES (?::uuid, ?)
                        ON CONFLICT DO NOTHING
                        """,
                clinician.accountId(),
                patient.patientId()
        );

        seedTemplate();
    }

    @BeforeEach
    @AfterEach
    void clearRateLimits() {
        resetRateLimits();
    }

    /**
     * Убирает всё, что создал тест: ленту кабинета, пару «врач + пациент»,
     * прохождения/назначения шаблона, сам шаблон и аккаунты (через API —
     * он же чистит сессии, связи и {@code users.users}).
     */
    @AfterAll
    void cleanup() {
        for (Account account : created) {
            UUID accountId = UUID.fromString(account.accountId());

            jdbc.update("DELETE FROM users.clinician_history WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM users.clinician_patients WHERE clinician_account_id = ?", accountId);
            jdbc.update("DELETE FROM users.clinician_hidden_patients WHERE clinician_account_id = ?", accountId);
        }

        if (templateId != null) {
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
                             WHERE instance_id IN (
                                   SELECT id FROM surveys.survey_instances WHERE template_id = ?)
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

        for (int i = created.size() - 1; i >= 0; i--) {
            Account account = created.get(i);

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(account.token());

            rest.exchange(
                    base() + "/api/auth/account/" + account.accountId(),
                    HttpMethod.DELETE,
                    new HttpEntity<>(Map.of("password", PASSWORD), headers),
                    Void.class
            );
        }

        created.clear();
    }

    // ── Явное завершение ────────────────────────────────────────────

    /**
     * Ветвление: отвечено 3 из 8, но прохождение завершается — статус
     * {@code completed}, время завершения не раньше начала, счётчик ответов
     * фактический, в ленте кабинета ровно одно событие {@code survey_completed}.
     */
    @Test
    void explicitCompletionFinishesBranchingSurvey() {
        UUID instanceId = insertInstance(patient.patientId(), "active", 3, null);

        OffsetDateTime startedAt = startedAtOf(instanceId);

        ResponseEntity<Map> response = complete(patient.token(), instanceId);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "completed");
        assertThat(response.getBody().get("completedAt")).isNotNull();

        InstanceRow row = instanceRow(instanceId);

        assertThat(row.status()).isEqualTo("completed");
        assertThat(row.questionsAnswered())
                .as("questions_answered — фактически отвечено, а не questions_total")
                .isEqualTo(3);
        assertThat(row.questionsTotal()).isEqualTo(QUESTIONS_TOTAL);

        assertThat(row.completedAt()).isNotNull();
        assertThat(row.completedAt())
                .as("CHECK survey_instances_check: completed_at >= started_at")
                .isAfterOrEqualTo(startedAt);

        assertThat(completedEvents(instanceId))
                .as("событие survey_completed в ленте кабинета")
                .isEqualTo(1);
    }

    /**
     * Повторный вызов — 200 с тем же временем завершения и без второго события.
     *
     * <p>Сравниваются мгновения, а не строки: первый ответ держит
     * {@code completed_at} из памяти процесса (наносекунды), второй — из
     * {@code timestamptz} (микросекунды), и ISO-строки различаются числом
     * знаков после запятой при одном и том же мгновении. Смещение ответа
     * нормализовано в зону расписания ({@code +03:00}), поэтому «часового»
     * расхождения между ответами нет.
     */
    @Test
    void explicitCompletionIsIdempotent() {
        UUID instanceId = insertInstance(patient.patientId(), "active", 3, null);

        ResponseEntity<Map> first = complete(patient.token(), instanceId);
        OffsetDateTime completedAt = completedAtOf(instanceId);

        ResponseEntity<Map> second = complete(patient.token(), instanceId);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).containsEntry("status", "completed");

        String firstTime = (String) first.getBody().get("completedAt");
        String secondTime = (String) second.getBody().get("completedAt");

        assertThat(OffsetDateTime.parse(secondTime).toInstant())
                .as("время завершения не перезаписывается")
                .isCloseTo(
                        OffsetDateTime.parse(firstTime).toInstant(),
                        within(1, ChronoUnit.MICROS)
                );

        assertThat(completedAtOf(instanceId))
                .as("completed_at в БД не изменился")
                .isEqualTo(completedAt);

        assertThat(completedEvents(instanceId))
                .as("идемпотентность: событие не дублируется")
                .isEqualTo(1);
    }

    /** Чужое прохождение и несуществующее — одинаковый 404. */
    @Test
    void completionOfForeignOrMissingSurveyIs404() {
        UUID foreign = insertInstance(patient.patientId(), "active", 3, null);

        assertThat(complete(otherPatient.token(), foreign).getStatusCode())
                .as("чужое прохождение — 404, а не 403: существование не раскрываем")
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(complete(patient.token(), UUID.randomUUID()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(instanceRow(foreign).status())
                .as("чужое прохождение не изменилось")
                .isEqualTo("active");
        assertThat(completedEvents(foreign)).isZero();
    }

    /** Отменённое прохождение не дозавершается: 409, статус прежний. */
    @Test
    void completionOfAbandonedSurveyIs409() {
        UUID abandoned = insertInstance(patient.patientId(), "abandoned", 2, null);

        assertThat(complete(patient.token(), abandoned).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThat(instanceRow(abandoned).status()).isEqualTo("abandoned");
        assertThat(completedEvents(abandoned)).isZero();
    }

    // ── Процент в кабинете и истории ────────────────────────────────

    /**
     * Кабинет: завершённый ветвящийся опрос — {@code 100}, неначатый —
     * {@code 0}, начатый — доля ответов ({@code 2 из 8 = 25}). Процент
     * считает сервер, клиенты его не выводят.
     */
    @Test
    void cabinetShowsCompletionPercentByServerRule() {
        UUID completedBranching = insertInstance(patient.patientId(), "completed", 3, null);
        UUID unstarted = insertInstance(patient.patientId(), "active", 0, null);
        UUID partial = insertInstance(patient.patientId(), "active", 2, null);

        List<ClinicianPatientSurveyDto> surveys = cabinetSurveys();

        assertThat(completionPercentOf(surveys, completedBranching))
                .as("ветвление: отвечено 3 из 8, но опрос завершён — 100%")
                .isEqualTo(100);
        assertThat(completionPercentOf(surveys, unstarted))
                .as("неначатый опрос — 0%")
                .isZero();
        assertThat(completionPercentOf(surveys, partial))
                .as("начатый опрос — answered / total × 100")
                .isEqualTo(25);

        // Сырые поля не сломаны: счётчики по-прежнему фактические.
        ClinicianPatientSurveyDto completed = surveys.stream()
                .filter(survey -> survey.id().equals(completedBranching))
                .findFirst()
                .orElseThrow();

        assertThat(completed.questionsAnswered()).isEqualTo(3);
        assertThat(completed.questionsTotal()).isEqualTo(QUESTIONS_TOTAL);
        assertThat(completed.statusCode()).isEqualTo("completed");
    }

    /**
     * История пациента: завершённое ветвящееся прохождение, назначение
     * которого уже снято, отдаёт {@code completionPercent = 100} — иначе
     * лента показывала бы «3 из 8 = 38%» у пройденного опроса.
     */
    @Test
    void historyShowsHundredForCompletedBranching() {
        UUID assignment = insertRemovedAssignment();
        insertInstance(patient.patientId(), "completed", 3, assignment);

        List<StatisticsHistoryItemDto> history = statistics.getHistory(patient.patientId(), 200);

        assertThat(history).isNotEmpty();
        assertThat(history).allSatisfy(item ->
                assertThat(item.completionPercent())
                        .as("в истории только completed — всегда 100%")
                        .isEqualTo(100));
        assertThat(history).anySatisfy(item -> {
            assertThat(item.title()).isEqualTo(SURVEY_TITLE);
            assertThat(item.answers()).isEqualTo(3);
            assertThat(item.total()).isEqualTo(QUESTIONS_TOTAL);
        });
    }

    // ── HTTP ────────────────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    /** {@code POST /api/surveys/{instanceId}/complete} с токеном пациента. */
    private ResponseEntity<Map> complete(String token, UUID instanceId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        return rest.exchange(
                base() + "/api/surveys/" + instanceId + "/complete",
                HttpMethod.POST,
                new HttpEntity<>(headers),
                Map.class
        );
    }

    /** {@code GET /api/clinician/patients/{patientId}/surveys} — как кабинет. */
    private List<ClinicianPatientSurveyDto> cabinetSurveys() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(clinician.token());

        ResponseEntity<ClinicianPatientSurveyDto[]> response = rest.exchange(
                base() + "/api/clinician/patients/" + patient.patientId() + "/surveys",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                ClinicianPatientSurveyDto[].class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();

        return List.of(response.getBody());
    }

    private static int completionPercentOf(List<ClinicianPatientSurveyDto> surveys, UUID instanceId) {
        return surveys.stream()
                .filter(survey -> survey.id().equals(instanceId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Прохождения " + instanceId + " нет в кабинете"))
                .completionPercent();
    }

    /**
     * Строка прохождения для проверок: читается типизированно
     * ({@code queryForMap} отдаёт {@code java.sql.Timestamp}).
     */
    private InstanceRow instanceRow(UUID instanceId) {
        return jdbc.query("""
                        SELECT status, completed_at, questions_answered, questions_total
                          FROM surveys.survey_instances
                         WHERE id = ?
                        """,
                (rs, rowNum) -> new InstanceRow(
                        rs.getString("status"),
                        rs.getObject("completed_at", OffsetDateTime.class),
                        rs.getInt("questions_answered"),
                        rs.getInt("questions_total")
                ),
                instanceId
        ).get(0);
    }

    private OffsetDateTime startedAtOf(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT started_at FROM surveys.survey_instances WHERE id = ?",
                OffsetDateTime.class,
                instanceId
        );
    }

    private OffsetDateTime completedAtOf(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT completed_at FROM surveys.survey_instances WHERE id = ?",
                OffsetDateTime.class,
                instanceId
        );
    }

    /** Сколько событий {@code survey_completed} по прохождению в ленте врача. */
    private int completedEvents(UUID instanceId) {
        Integer count = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM users.clinician_history
                         WHERE clinician_account_id = ?::uuid
                           AND event_type = 'survey_completed'
                           AND details ->> 'instanceId' = ?
                        """,
                Integer.class,
                clinician.accountId(),
                instanceId.toString()
        );

        return count == null ? 0 : count;
    }

    // ── Посев данных ────────────────────────────────────────────────

    private void seedTemplate() {
        templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code)
                        VALUES (?, 'other', 'ИТ', 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class,
                SURVEY_TITLE
        );

        versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             category_label, status, published_at, respondent_code)
                        VALUES (?, 1, ?, 'other', 'ИТ', 'published', now(), 'patient')
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                SURVEY_TITLE
        );

        for (int order = 1; order <= QUESTIONS_TOTAL; order++) {
            templateQuestions.add(jdbc.queryForObject("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, question_code, question_text_snapshot,
                                 question_type_code, order_number)
                            VALUES (?, ?, ?, 'text', ?)
                            RETURNING id
                            """,
                    UUID.class,
                    versionId,
                    "Q" + order,
                    "Вопрос " + order,
                    order
            ));
        }
    }

    /**
     * Прохождение с заданным статусом и снимком вопросов.
     *
     * @param answered сколько вопросов помечены {@code answered}; остальные —
     *                 {@code not_reached} (ветвление: пациенту не показывали)
     */
    private UUID insertInstance(
            UUID ownerId,
            String status,
            int answered,
            UUID assignmentId
    ) {
        OffsetDateTime startedAt = OffsetDateTime.now()
                .minusHours(2)
                .minusSeconds(instanceSequence++);

        UUID instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id, started_at,
                             completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                ownerId,
                templateId,
                versionId,
                assignmentId,
                startedAt,
                "completed".equals(status) ? startedAt.plusMinutes(20) : null,
                status,
                QUESTIONS_TOTAL,
                answered
        );

        for (int index = 0; index < templateQuestions.size(); index++) {
            int order = index + 1;

            jdbc.update("""
                            INSERT INTO surveys.survey_instance_questions
                                (instance_id, template_version_id, template_question_id,
                                 occurrence_number, order_number, question_text_snapshot,
                                 question_type_snapshot, display_status)
                            VALUES (?, ?, ?, 1, ?, ?, 'text', ?)
                            """,
                    instanceId,
                    versionId,
                    templateQuestions.get(index),
                    order,
                    "Вопрос " + order,
                    order <= answered ? "answered" : "not_reached"
            );
        }

        return instanceId;
    }

    /** Погашенное назначение — история пациента смотрит только на такие. */
    private UUID insertRemovedAssignment() {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, is_active, ended_at)
                        VALUES (?, ?, ?::uuid, 'latest_published', false, now())
                        RETURNING id
                        """,
                UUID.class,
                patient.patientId(),
                templateId,
                clinician.accountId()
        );
    }

    // ── Аккаунты ────────────────────────────────────────────────────

    private Account register(String displayName) {
        String email = "it_complete_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru";

        ResponseEntity<Map> response = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of(
                        "id", UUID.randomUUID().toString(),
                        "email", email,
                        "password", PASSWORD,
                        "displayName", displayName
                ),
                Map.class
        );

        assertThat(response.getStatusCode()).as("Регистрация «%s»", displayName)
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );

        assertThat(login.getStatusCode()).as("Вход «%s»", displayName)
                .isEqualTo(HttpStatus.OK);
        assertThat(login.getBody()).isNotNull();

        String accountId = (String) login.getBody().get("accountId");
        String token = (String) login.getBody().get("token");

        UUID patientId = jdbc.queryForObject(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?::uuid",
                UUID.class,
                accountId
        );

        Account account = new Account(accountId, patientId, token);
        created.add(account);

        return account;
    }

    /** Сброс квот {@code RateLimitFilter}: счётчики живут в памяти процесса. */
    private void resetRateLimits() {
        Object counters = ReflectionTestUtils.getField(rateLimitService, "counters");

        if (counters instanceof ConcurrentMap<?, ?> map) {
            map.clear();
        }
    }

    /** Аккаунт, созданный тестом: удаляется через API удаления аккаунта. */
    private record Account(String accountId, UUID patientId, String token) {
    }

    /** Строка прохождения: статус, время завершения и счётчики. */
    private record InstanceRow(
            String status,
            OffsetDateTime completedAt,
            int questionsAnswered,
            int questionsTotal
    ) {
    }
}
