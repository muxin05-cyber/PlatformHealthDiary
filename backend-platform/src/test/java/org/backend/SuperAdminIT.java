package org.backend;

import org.backend.security.CryptoService;
import org.backend.security.PasswordHasher;
import org.backend.security.RateLimitService;
import org.backend.security.TokenService;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Интеграционный тест панели супер-администратора (миграция 34).
 *
 * <h2>Что проверяется</h2>
 *
 * Панель — единственное место, где пользователь удаляется <b>жёстко</b>, а не
 * архивируется, поэтому проверки идут по счётчикам строк до и после:
 * <ul>
 *   <li>пациент с прохождениями, ответами, назначением, профилем, болезнями,
 *       препаратами, диалогом советчика и заметкой врача удаляется целиком:
 *       после {@code DELETE /api/superadmin/users/{id}} (200) строк нет ни в
 *       одной ключевой таблице, а в журнале появляется {@code delete_patient}
 *       с actor, целью и сводкой;</li>
 *   <li>врач с опросом без чужих прохождений удаляется вместе со своим
 *       шаблоном, версией, вопросом и вариантом ({@code delete_doctor});</li>
 *   <li>врач, по чьему опросу проходил <b>другой</b> пациент, не удаляется:
 *       409 с понятным текстом, и в БД не меняется ничего — это и есть
 *       выбранная стратегия вместо стирания чужих медицинских данных;</li>
 *   <li>не-superadmin получает 403 на список, удаление и журнал;</li>
 *   <li>вход в панель: верный пароль без роли — 403 и ни одной новой сессии;
 *       с ролью — 200, токен и запись {@code login} в журнале;</li>
 *   <li>список фильтруется по роли и по расшифрованной почте и отдаёт роли со
 *       счётчиками;</li>
 *   <li>своё удаление запрещено (409), второй супер-администратор удаляется.</li>
 * </ul>
 *
 * <h2>Почему аккаунты заводятся SQL, а не через API</h2>
 *
 * Регистрация и вход идут через {@code RateLimitFilter}, а все IT-классы делят
 * один Spring-контекст и один {@code RateLimitService}: потолок — 100 попыток
 * на адрес за окно, и регистрация каждого теста через HTTP съедала бы квоту
 * соседних IT (429 вместо проверяемого ответа). Поэтому аккаунты создаются
 * прямым INSERT (email шифруется тем же {@link CryptoService}, пароль — тот же
 * {@link PasswordHasher}), а токен — {@link TokenService#issue}. HTTP-вход в
 * панель вызывается только там, где он и есть предмет проверки, а счётчики
 * лимитов сбрасываются до и после каждого теста — как в {@code AuthProfileIT}.
 *
 * <h2>База</h2>
 *
 * Только {@code healthdiary_test} (профиль {@code test}, см.
 * {@code application-test.properties}): тест отказывается работать с адресом,
 * оканчивающимся на {@code /DB}. За собой тест убирает: журнал, шаблоны,
 * данные пациентов и аккаунты.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SuperAdminIT {

    private static final String PASSWORD = "ItSuperadmin12345";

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

    @Autowired
    private RateLimitService rateLimitService;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Супер-администратор на весь класс: роль superadmin + токен панели. */
    private UUID adminUuid;
    private String adminEmail;
    private String adminToken;

    /** Обычный пациент: проверка 403 и входа без роли. */
    private UUID plainUuid;
    private String plainEmail;

    /** Аккаунты, созданные на класс (фикстуры): убираются в {@link #cleanupAccounts()}. */
    private final List<UUID> fixtureAccounts = new ArrayList<>();

    /** Аккаунты, созданные в тесте: убираются после каждого теста. */
    private final List<UUID> perTestAccounts = new ArrayList<>();

    /** Почта по accountId: {@code users.accounts.email} зашифрован, а нужен вход. */
    private final Map<UUID, String> emailByAccount = new HashMap<>();

    private UUID templateId;
    private UUID assignmentId;
    private UUID instanceId;
    private UUID instanceQuestionId;

    @BeforeAll
    void seedAccounts() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        adminEmail = uniqueEmail("it_super");
        adminUuid = createAccount(adminEmail, "Супер", "Админ", fixtureAccounts);
        addRole(adminUuid, "superadmin");
        adminToken = tokenService.issue(adminUuid);

        plainEmail = uniqueEmail("it_plain");
        plainUuid = createAccount(plainEmail, "Просто", "Пациент", fixtureAccounts);
    }

    /**
     * Сброс квоты {@code RateLimitFilter}: счётчики живут в памяти процесса и
     * общие для всех IT-классов контекста. Сами лимиты проверяет
     * {@code RateLimitFilterTest}, а здесь нужен доступ к API, а не 429.
     */
    @BeforeEach
    void resetRateLimits() {
        clearRateLimits();
    }

    /** После теста — тоже: его входы не должны съедать квоту соседних IT. */
    @AfterEach
    void resetRateLimitsAfterTest() {
        clearRateLimits();
    }

    // ── Удаление пациента ───────────────────────────────────────────

    /**
     * Пациент с полным набором данных удаляется целиком: не остаётся ни
     * строки ни в одной таблице, где он был, а журнал фиксирует удаление.
     */
    @Test
    void patientWithCompletionsIsDeletedCompletely() {
        UUID patientUuid = createAccount(uniqueEmail("it_patient"), "Пациент", "ИТ", perTestAccounts);
        String patientToken = tokenService.issue(patientUuid);
        UUID patientId = patientIdOf(patientUuid);

        seedSurvey(adminUuid, "ИТ Опрос пациента");
        seedAssignmentAndInstance(patientId, adminUuid);
        seedPatientRecords(patientId);
        seedClinicianNote(adminUuid, patientId);

        // До удаления строки на месте — иначе «пусто после» ничего не значит.
        assertThat(count("SELECT count(*) FROM surveys.survey_instances WHERE id = ?", instanceId))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM surveys.answers WHERE instance_question_id = ?",
                instanceQuestionId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM users.users WHERE id = ?", patientId)).isEqualTo(1);

        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + patientUuid, adminToken, null, Map.class);

        assertThat(delete.getStatusCode()).as("удаление пациента: %s", delete.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(delete.getBody()).containsEntry("action", "delete_patient");
        assertThat(delete.getBody().get("auditId")).isNotNull();

        // Учётная запись.
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", patientUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.credentials WHERE account_id = ?", patientUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.sessions WHERE account_id = ?", patientUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.account_roles WHERE account_id = ?", patientUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.account_patient_links WHERE account_id = ?", patientUuid)).isZero();

        // Пациент и его медицинские данные.
        assertThat(count("SELECT count(*) FROM users.users WHERE id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_profiles WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_diseases WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_medications WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM helper.conversations WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.clinician_patient_notes WHERE patient_id = ?", patientId)).isZero();

        // Прохождения, ответы, назначения и расписания.
        assertThat(count("SELECT count(*) FROM surveys.survey_instances WHERE id = ?", instanceId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_instance_questions WHERE id = ?", instanceQuestionId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.answers WHERE instance_question_id = ?", instanceQuestionId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_assignments WHERE id = ?", assignmentId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_assignment_schedules WHERE assignment_id = ?", assignmentId)).isZero();

        // Шаблон, созданный супер-администратором, остаётся: удалялся пациент.
        assertThat(count("SELECT count(*) FROM surveys.survey_templates WHERE id = ?", templateId))
                .isEqualTo(1);

        // Токен пациента больше не действует.
        assertThat(exchange("GET", "/api/profile/" + patientUuid, patientToken, null, Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Журнал: действие, actor, цель и краткая сводка.
        Map<String, Object> audit = auditRow(adminUuid, patientUuid);
        assertThat(audit).isNotNull();
        assertThat(audit.get("action")).isEqualTo("delete_patient");
        assertThat(audit.get("target_role")).isEqualTo("patient");
        assertThat((String) audit.get("details")).contains("Пациент ИТ");
    }

    // ── Удаление врача ──────────────────────────────────────────────

    /**
     * Врач с опросом, по которому никто не проходил, удаляется вместе со
     * своим шаблоном (выбранная стратегия: чужих данных нет — удаляем всё).
     */
    @Test
    void doctorWithOwnSurveyIsDeletedWithTemplates() {
        UUID doctorUuid = createAccount(uniqueEmail("it_doctor"), "Врач", "ИТ", perTestAccounts);
        addRole(doctorUuid, "clinician");

        seedSurvey(doctorUuid, "ИТ Опрос врача");
        UUID versionId = versionOf(templateId);

        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + doctorUuid, adminToken, null, Map.class);

        assertThat(delete.getStatusCode()).as("удаление врача: %s", delete.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(delete.getBody()).containsEntry("action", "delete_doctor");
        assertThat(delete.getBody().get("templatesDeleted")).isEqualTo(1);

        assertThat(count("SELECT count(*) FROM surveys.survey_templates WHERE id = ?", templateId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_template_versions WHERE id = ?", versionId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_template_questions WHERE template_version_id = ?",
                versionId)).isZero();
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", doctorUuid)).isZero();

        Map<String, Object> audit = auditRow(adminUuid, doctorUuid);
        assertThat(audit).isNotNull();
        assertThat(audit.get("action")).isEqualTo("delete_doctor");
        assertThat(audit.get("target_role")).isEqualTo("clinician");
    }

    /**
     * Врач, по чьему опросу уже проходил другой пациент, не удаляется: 409,
     * ничего не стёрто, записи журнала нет. Осознанная стратегия — ответы
     * пациентов не исчезают как побочный эффект удаления аккаунта автора.
     */
    @Test
    void doctorWithForeignCompletionsIs409AndNothingIsDeleted() {
        UUID doctorUuid = createAccount(uniqueEmail("it_doctor_used"), "Врач", "Занятый", perTestAccounts);
        addRole(doctorUuid, "clinician");

        UUID otherPatient = createAccount(uniqueEmail("it_other_patient"), "Другой", "Пациент", perTestAccounts);
        UUID otherPatientId = patientIdOf(otherPatient);

        seedSurvey(doctorUuid, "ИТ Опрос с прохождением");
        seedAssignmentAndInstance(otherPatientId, doctorUuid);

        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + doctorUuid, adminToken, null, Map.class);

        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) delete.getBody().get("error"))
                .as("текст 409 объясняет причину")
                .contains("другие пациенты");

        // Ничего не изменилось.
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", doctorUuid)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM surveys.survey_templates WHERE id = ?", templateId))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM surveys.survey_instances WHERE id = ?", instanceId))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM surveys.answers WHERE instance_question_id = ?",
                instanceQuestionId)).isEqualTo(1);

        // Журнал не получил запись об удалении врача.
        assertThat(count("SELECT count(*) FROM users.admin_audit_log "
                + "WHERE action = 'delete_doctor' AND target_account_id = ?", doctorUuid)).isZero();
    }

    // ── Доступ и вход ───────────────────────────────────────────────

    /** Не-superadmin: 403 на все методы панели, кроме входа. */
    @Test
    void nonSuperadminGetsForbiddenEverywhere() {
        String patientToken = tokenService.issue(plainUuid);

        assertThat(exchange("GET", "/api/superadmin/users", patientToken, null, Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(exchange("GET", "/api/superadmin/audit", patientToken, null, Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + adminUuid, patientToken, null, Map.class);
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat((String) delete.getBody().get("error")).contains("superadmin");

        // И сам аккаунт-администратор на месте.
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", adminUuid)).isEqualTo(1);
    }

    /** Вход в панель верным паролем с ролью: 200, токен и запись журнала. */
    @Test
    void superadminLoginIssuesSessionAndAudits() {
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/superadmin/login",
                Map.of("email", adminEmail, "password", PASSWORD),
                Map.class
        );

        assertThat(login.getStatusCode()).as("вход в панель: %s", login.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(login.getBody()).containsEntry("accountId", adminUuid.toString());
        assertThat((String) login.getBody().get("token")).isNotBlank();
        assertThat(login.getBody().get("email")).isEqualTo(adminEmail);

        // Выданный токен пускает в панель, а в журнале есть вход.
        String token = (String) login.getBody().get("token");
        assertThat(exchange("GET", "/api/superadmin/users?limit=1", token, null, Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(count("SELECT count(*) FROM users.admin_audit_log "
                + "WHERE action = 'login' AND actor_account_id = ?", adminUuid)).isGreaterThanOrEqualTo(1);
    }

    /** Вход в панель верным паролем без роли — 403 и ни одной новой сессии. */
    @Test
    void loginWithoutSuperadminRoleIs403AndCreatesNoSession() {
        int before = count("SELECT count(*) FROM users.sessions WHERE account_id = ?", plainUuid);

        ResponseEntity<Map> response = rest.postForEntity(
                base() + "/api/superadmin/login",
                Map.of("email", plainEmail, "password", PASSWORD),
                Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat((String) response.getBody().get("error")).contains("superadmin");
        assertThat(count("SELECT count(*) FROM users.sessions WHERE account_id = ?", plainUuid))
                .as("сессия панели не выдаётся без роли")
                .isEqualTo(before);
    }

    /** Неверный пароль — 401, как у обычного входа. */
    @Test
    void loginWithWrongPasswordIs401() {
        ResponseEntity<Map> response = rest.postForEntity(
                base() + "/api/superadmin/login",
                Map.of("email", adminEmail, "password", "WrongPassword123"),
                Map.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat((String) response.getBody().get("error")).isEqualTo("Неверная почта или пароль");
    }

    // ── Список и журнал ─────────────────────────────────────────────

    /** Список: роль и счётчики приходят из БД, фильтр по почте работает. */
    @Test
    void listUsersReturnsRolesCountersAndFilters() {
        UUID doctorUuid = createAccount(uniqueEmail("it_list_doctor"), "Врач", "Списка", perTestAccounts);
        addRole(doctorUuid, "clinician");
        seedSurvey(doctorUuid, "ИТ Опрос списка");
        String doctorEmail = emailOf(doctorUuid);

        ResponseEntity<Map> page = exchange(
                "GET", "/api/superadmin/users?query=" + doctorEmail + "&role=clinician",
                adminToken, null, Map.class);

        assertThat(page.getStatusCode()).as("список: %s", page.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody().get("total")).isEqualTo(1);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.getBody().get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("accountId")).isEqualTo(doctorUuid.toString());
        // Регистрация выдаёт ещё и patient: врач — это clinician + patient.
        assertThat(items.get(0).get("roles")).asList().containsExactly("clinician", "patient");
        assertThat(items.get(0).get("email")).isEqualTo(doctorEmail);
        assertThat(items.get(0).get("surveys")).isEqualTo(1);

        // Фильтр по роли, которой у аккаунта нет, ничего не находит.
        ResponseEntity<Map> superadmins = exchange(
                "GET", "/api/superadmin/users?query=" + doctorEmail + "&role=superadmin",
                adminToken, null, Map.class);
        assertThat(superadmins.getBody().get("total")).isEqualTo(0);

        // Неизвестная роль — 400.
        assertThat(exchange("GET", "/api/superadmin/users?role=doctor", adminToken, null, Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    /** Журнал отдаёт записи сверху и содержит вход в панель. */
    @Test
    void auditReturnsLoginEntries() {
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/superadmin/login",
                Map.of("email", adminEmail, "password", PASSWORD),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<List> audit = exchange(
                "GET", "/api/superadmin/audit?limit=20", adminToken, null, List.class);

        assertThat(audit.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(audit.getBody()).isNotEmpty();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries = (List<Map<String, Object>>) audit.getBody();

        assertThat(entries).anySatisfy(entry -> {
            assertThat(entry.get("action")).isEqualTo("login");
            assertThat(entry.get("actorAccountId")).isEqualTo(adminUuid.toString());
            assertThat(entry.get("createdAt")).isNotNull();
        });
    }

    /** Своё удаление запрещено — 409, аккаунт на месте. */
    @Test
    void selfDeletionIs409() {
        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + adminUuid, adminToken, null, Map.class);

        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat((String) delete.getBody().get("error")).contains("самого себя");
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", adminUuid)).isEqualTo(1);
    }

    /** Второй супер-администратор удаляется: последним можно остаться только самому. */
    @Test
    void secondSuperadminCanBeDeleted() {
        UUID otherAdmin = createAccount(uniqueEmail("it_super2"), "Второй", "Супер", perTestAccounts);
        addRole(otherAdmin, "superadmin");

        ResponseEntity<Map> delete = exchange(
                "DELETE", "/api/superadmin/users/" + otherAdmin, adminToken, null, Map.class);

        assertThat(delete.getStatusCode()).as("удаление второго админа: %s", delete.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", otherAdmin)).isZero();
        assertThat(count("SELECT count(*) FROM users.account_roles WHERE role_code = 'superadmin' "
                + "AND account_id = ?", adminUuid)).isEqualTo(1);
    }

    // ── Удаление своего аккаунта (аудит P2-5) ───────────────────────

    /**
     * Инвариант «последнего superadmin удалять нельзя» действует и на
     * {@code DELETE /api/auth/account/{id}}: обычный запрос владельца не
     * должен обходить защиту панели. Проверка идёт под тем же
     * advisory-lock, что в {@code SuperAdminService}.
     *
     * <p>Роль фикстурного администратора на время первого шага отзывается —
     * иначе цель не последняя; в {@code finally} роль возвращается, чтобы
     * остальные тесты класса видели панель. Второй шаг проверяет успешное
     * удаление (второй superadmin есть) и запись журнала: actor = цель
     * (после удаления FK обнуляет его), в details только id и роли, без PII.
     */
    @Test
    void lastSuperadminCannotDeleteOwnAccountThroughAuthEndpoint() {
        UUID target = createAccount(uniqueEmail("it_self_super"), "Последний", "Супер", perTestAccounts);
        addRole(target, "superadmin");

        String targetEmail = emailByAccount.get(target);
        String targetToken = tokenService.issue(target);

        jdbc.update("DELETE FROM users.account_roles "
                + "WHERE account_id = ? AND role_code = 'superadmin'", adminUuid);

        try {
            ResponseEntity<Map> refused = deleteOwnAccount(target, targetToken);

            assertThat(refused.getStatusCode()).as("последний админ: %s", refused.getBody())
                    .isEqualTo(HttpStatus.CONFLICT);
            assertThat((String) refused.getBody().get("error"))
                    .contains("последнего супер-администратора");

            // Отказ ничего не удалил и не записал в журнал.
            assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", target))
                    .isEqualTo(1);
            assertThat(count("SELECT count(*) FROM users.admin_audit_log "
                    + "WHERE action = 'delete_account' AND target_account_id = ?", target)).isZero();
        } finally {
            addRole(adminUuid, "superadmin");
        }

        // Второй супер-администратор есть — удаление проходит.
        ResponseEntity<Map> deleted = deleteOwnAccount(target, targetToken);

        assertThat(deleted.getStatusCode()).as("удаление своего аккаунта: %s", deleted.getBody())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", target)).isZero();
        assertThat(count("SELECT count(*) FROM users.sessions WHERE account_id = ?", target)).isZero();

        Map<String, Object> audit = jdbc.queryForMap(
                "SELECT actor_account_id, target_account_id, target_role, details::text AS details "
                        + "FROM users.admin_audit_log WHERE action = 'delete_account' "
                        + "AND target_account_id = ? ORDER BY id DESC LIMIT 1",
                target
        );

        // actor обнулён FK ON DELETE SET NULL, цель — в target_account_id.
        assertThat(audit.get("actor_account_id")).isNull();
        assertThat(audit.get("target_account_id")).isEqualTo(target);
        assertThat(audit.get("target_role")).isEqualTo("superadmin");
        assertThat((String) audit.get("details"))
                .as("в журнале только id и роли, без почты")
                .contains(target.toString())
                .doesNotContain(targetEmail);
    }

    // ── Подготовка данных ───────────────────────────────────────────

    /** Шаблон с опубликованной версией и одним вопросом с вариантом. */
    private void seedSurvey(UUID ownerAccountId, String title) {
        templateId = jdbc.queryForObject("""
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
                            (survey_template_id, version_number, title, category_code,
                             status, respondent_code, published_at, created_by_account_id)
                        VALUES (?, 1, ?, 'other', 'published', 'patient', now(), ?)
                        """,
                templateId,
                title + " v1",
                ownerAccountId
        );

        UUID questionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, 'Q1', 'Вопрос ИТ', 'text', 1)
                        RETURNING id
                        """,
                UUID.class,
                versionOf(templateId)
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_question_options
                            (template_question_id, option_code, label, order_number)
                        VALUES (?, 'O1', 'Вариант ИТ', 1)
                        """,
                questionId
        );
    }

    /** Назначение и завершённое прохождение с одним ответом. */
    private void seedAssignmentAndInstance(UUID patientId, UUID assignedBy) {
        assignmentId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, is_active,
                             assigned_by_account_id)
                        VALUES (?, ?, 'latest_published', true, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                assignedBy
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, 'daily', TIME '09:00', 'Europe/Moscow', true)
                        """,
                assignmentId
        );

        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
        UUID versionId = versionOf(templateId);

        instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, 'completed', 'complete', 1, 1)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                versionId,
                assignmentId,
                startedAt
        );

        UUID questionId = jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_questions WHERE template_version_id = ? "
                        + "ORDER BY order_number LIMIT 1",
                UUID.class,
                versionId
        );

        instanceQuestionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, 1, 'Вопрос ИТ', 'text', 'answered')
                        RETURNING id
                        """,
                UUID.class,
                instanceId,
                versionId,
                questionId
        );

        jdbc.update("""
                        INSERT INTO surveys.answers
                            (instance_question_id, template_question_id, answer_kind,
                             value_text, answered_at)
                        VALUES (?, ?, 'text', 'ИТ-ответ', ?)
                        """,
                instanceQuestionId,
                questionId,
                startedAt.plusMinutes(5)
        );
    }

    /** Профиль, болезни, препараты и диалог советчика. */
    private void seedPatientRecords(UUID patientId) {
        jdbc.update("""
                        INSERT INTO users.patient_profiles (patient_id, age, health_notes)
                        VALUES (?, '40', 'ИТ')
                        ON CONFLICT (patient_id) DO NOTHING
                        """,
                patientId
        );

        jdbc.update("INSERT INTO users.patient_diseases (patient_id, disease) VALUES (?, 'ИТ-болезнь')",
                patientId);
        jdbc.update("INSERT INTO users.patient_medications (patient_id, name) VALUES (?, 'ИТ-препарат')",
                patientId);

        UUID conversationId = jdbc.queryForObject("""
                        INSERT INTO helper.conversations (patient_id, title)
                        VALUES (?, 'ИТ-диалог')
                        RETURNING id
                        """,
                UUID.class,
                patientId
        );

        jdbc.update("""
                        INSERT INTO helper.messages (conversation_id, user_id, text, sender)
                        VALUES (?, ?, 'ИТ-сообщение', 'USER')
                        """,
                conversationId,
                patientId
        );
    }

    private void seedClinicianNote(UUID clinicianAccountId, UUID patientId) {
        jdbc.update("""
                        INSERT INTO surveys.clinician_patient_notes
                            (clinician_account_id, patient_id, body_encrypted)
                        VALUES (?, ?, 'ИТ-заметка')
                        """,
                clinicianAccountId,
                patientId
        );
    }

    // ── Аккаунты без HTTP ───────────────────────────────────────────

    /**
     * Аккаунт целиком, как его создаёт регистрация: строка {@code accounts}
     * (email зашифрован тем же {@link CryptoService}), {@code credentials} с
     * настоящим PBKDF2-хешем, пациентская строка {@code users.users}, связь и
     * роль {@code patient}. Возвращает {@code users.accounts.id}.
     */
    private UUID createAccount(String email, String name, String surname, List<UUID> bucket) {
        UUID accountId = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject,
                                                    email, email_hash, created_at)
                        VALUES (?, 'local', ?, ?, ?, now())
                        """,
                accountId,
                accountId.toString(),
                crypto.encrypt(email),
                crypto.emailHash(email)
        );

        jdbc.update("""
                        INSERT INTO users.credentials (account_id, password_hash, updated_at)
                        VALUES (?, ?, now())
                        """,
                accountId,
                PasswordHasher.hash(PASSWORD)
        );

        UUID patientId = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt(name),
                crypto.encrypt(surname)
        );

        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id, relationship_code)
                        VALUES (?, ?, 'self')
                        """,
                accountId,
                patientId
        );

        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) VALUES (?, 'patient')",
                accountId);

        bucket.add(accountId);
        emailByAccount.put(accountId, email);
        return accountId;
    }

    private String uniqueEmail(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru";
    }

    private String emailOf(UUID accountId) {
        return emailByAccount.get(accountId);
    }

    private void addRole(UUID accountId, String roleCode) {
        jdbc.update("INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", accountId, roleCode);
    }

    private UUID patientIdOf(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?",
                UUID.class,
                accountId
        );
    }

    private UUID versionOf(UUID ownerTemplateId) {
        return jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ? "
                        + "ORDER BY version_number DESC LIMIT 1",
                UUID.class,
                ownerTemplateId
        );
    }

    // ── HTTP ────────────────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    private <T> ResponseEntity<T> exchange(
            String method,
            String path,
            String token,
            Object body,
            Class<T> type
    ) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }

        return rest.exchange(base() + path, HttpMethod.valueOf(method),
                new HttpEntity<>(body, headers), type);
    }

    /** Удаление своего аккаунта: {@code DELETE /api/auth/account/{id}} с паролем. */
    private ResponseEntity<Map> deleteOwnAccount(UUID accountId, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        return rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", PASSWORD), headers),
                Map.class
        );
    }

    // ── Уборка ──────────────────────────────────────────────────────

    /**
     * Остатки текущего теста: журнал, данные его аккаунтов, шаблон.
     *
     * <p>Порядок задан {@code ON DELETE RESTRICT}: сначала журнал (он переживает
     * удаление цели из-за {@code ON DELETE SET NULL}), потом
     * прохождения/ответы/назначения пациентов, потом шаблон с деревом, и
     * только затем аккаунты.
     */
    @AfterEach
    void cleanupPerTestData() {
        for (UUID accountId : perTestAccounts) {
            sweep("DELETE FROM users.admin_audit_log WHERE target_account_id = ? OR actor_account_id = ?",
                    accountId, accountId);
        }

        for (UUID accountId : perTestAccounts) {
            deletePatientRows(accountId);
        }

        if (templateId != null) {
            deleteTemplate(templateId);
            templateId = null;
        }

        for (UUID accountId : perTestAccounts) {
            deleteAccount(accountId);
        }

        perTestAccounts.clear();
    }

    /** Фикстуры класса: тот же порядок, после всех тестов. */
    @AfterAll
    void cleanupAccounts() {
        for (UUID accountId : fixtureAccounts) {
            sweep("DELETE FROM users.admin_audit_log WHERE target_account_id = ? OR actor_account_id = ?",
                    accountId, accountId);
        }

        for (UUID accountId : fixtureAccounts) {
            deletePatientRows(accountId);
            deleteAccount(accountId);
        }

        fixtureAccounts.clear();
    }

    private void deletePatientRows(UUID accountId) {
        for (UUID patientId : patientIdsOfQuietly(accountId)) {
            sweep("DELETE FROM surveys.survey_answer_option_selections s USING surveys.answers a "
                    + "WHERE s.answer_id = a.id AND a.instance_question_id IN "
                    + "(SELECT id FROM surveys.survey_instance_questions WHERE instance_id IN "
                    + "(SELECT id FROM surveys.survey_instances WHERE user_id = ?))", patientId);
            sweep("DELETE FROM surveys.answers WHERE instance_question_id IN "
                    + "(SELECT id FROM surveys.survey_instance_questions WHERE instance_id IN "
                    + "(SELECT id FROM surveys.survey_instances WHERE user_id = ?))", patientId);
            sweep("DELETE FROM surveys.survey_instance_questions WHERE instance_id IN "
                    + "(SELECT id FROM surveys.survey_instances WHERE user_id = ?)", patientId);
            sweep("DELETE FROM surveys.survey_instances WHERE user_id = ?", patientId);
            sweep("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id IN "
                    + "(SELECT id FROM surveys.survey_assignments WHERE patient_id = ?)", patientId);
            sweep("DELETE FROM surveys.survey_assignments WHERE patient_id = ?", patientId);
            sweep("DELETE FROM helper.messages WHERE user_id = ?", patientId);
            sweep("DELETE FROM helper.conversations WHERE patient_id = ?", patientId);
            sweep("DELETE FROM surveys.clinician_patient_notes WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.clinician_patients WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.clinician_hidden_patients WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.patient_diseases WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.patient_medications WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.patient_profiles WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);
            sweep("DELETE FROM users.users WHERE id = ?", patientId);
        }
    }

    private void deleteTemplate(UUID removeTemplateId) {
        sweep("DELETE FROM surveys.survey_access_codes WHERE survey_template_id = ?", removeTemplateId);
        sweep("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id IN "
                + "(SELECT id FROM surveys.survey_assignments WHERE survey_template_id = ?)",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_assignments WHERE survey_template_id = ?", removeTemplateId);
        sweep("DELETE FROM surveys.survey_instances WHERE template_id = ?", removeTemplateId);

        for (UUID id : jdbc.query(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                removeTemplateId)) {
            sweep("DELETE FROM surveys.survey_transitions WHERE template_version_id = ?", id);
            sweep("DELETE FROM surveys.survey_visibility_rules WHERE template_version_id = ?", id);
        }

        sweep("DELETE FROM surveys.survey_question_options WHERE template_question_id IN "
                + "(SELECT id FROM surveys.survey_template_questions WHERE template_version_id IN "
                + "(SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?))",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_template_questions WHERE template_version_id IN "
                + "(SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?)",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_sections WHERE template_version_id IN "
                + "(SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?)",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_flow_nodes WHERE template_version_id IN "
                + "(SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?)",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?", removeTemplateId);
        // Триггер аудита пишет строку и на удаление версии.
        sweep("DELETE FROM surveys.definition_changes WHERE survey_template_version_id IN "
                + "(SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?)",
                removeTemplateId);
        sweep("DELETE FROM surveys.survey_templates WHERE id = ?", removeTemplateId);
    }

    /** Учётная запись: каскад снимет credentials, sessions, роли и профили. */
    private void deleteAccount(UUID accountId) {
        sweep("DELETE FROM users.sessions WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.credentials WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.doctor_profiles WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.account_patient_links WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.accounts WHERE id = ?", accountId);
    }

    private List<UUID> patientIdsOfQuietly(UUID accountId) {
        try {
            return jdbc.query(
                    "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?",
                    (rs, rowNum) -> rs.getObject("patient_id", UUID.class),
                    accountId
            );
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    /** Счётчики лимитов живут в памяти процесса — чистим через тот же бин сервиса. */
    private void clearRateLimits() {
        Object counters = ReflectionTestUtils.getField(rateLimitService, "counters");

        if (counters instanceof ConcurrentMap<?, ?> map) {
            map.clear();
        }
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    /** Запись журнала, где actor и цель — указанные аккаунты (newest first). */
    private Map<String, Object> auditRow(UUID actor, UUID target) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT action, target_role, details::text AS details, created_at "
                        + "FROM users.admin_audit_log WHERE actor_account_id = ? AND target_account_id = ? "
                        + "ORDER BY created_at DESC, id DESC LIMIT 1",
                actor,
                target
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    private void sweep(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (RuntimeException ignored) {
            // Остатки, которые уже сняты каскадом или предыдущим оператором.
        }
    }
}
