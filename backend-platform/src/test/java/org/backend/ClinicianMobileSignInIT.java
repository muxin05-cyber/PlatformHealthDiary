package org.backend;

import org.backend.security.CryptoService;
import org.backend.security.PasswordHasher;
import org.backend.security.RateLimitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Один логин для кабинета и для прохождения опросов: вход врача в
 * <b>мобильный</b> API.
 *
 * <p>Владелец просил, чтобы специалист входил в мобильное приложение теми же
 * почтой и паролем, что и на сайте: он может проходить опросы как пациент сам
 * у себя. На сайте при этом остаётся только кабинет специалиста — интерфейс
 * сайта не меняется, роль решает не серверный вход, а страница.
 *
 * <p>Проверяется то, что раньше мешало такому сценарию:
 * <ul>
 *   <li>вход аккаунта с ролью {@code clinician} проходит и отдаёт токен и
 *       роли в ответе — роль не является запретом на вход;</li>
 *   <li>пациентские эндпоинты мобильного клиента работают у врача как у
 *       пациента: {@code /api/surveys}, {@code /today}, {@code /mine},
 *       {@code /api/profile} (чтение и запись);</li>
 *   <li>аккаунт <b>без</b> пациентского профиля (роль выдана SQL-ом, как это
 *       было с демо-врачами) получает его при входе: строка
 *       {@code users.users} и связь {@code account_patient_links} создаются
 *       по правилам регистрации пациента, повторный вход второй профиль не
 *       создаёт;</li>
 *   <li>чужие данные по-прежнему недоступны: чужое прохождение и чужой
 *       профиль — {@code 403}, чужой {@code userId} в запросе — {@code 403}.
 *       </li>
 * </ul>
 *
 * База — только {@code healthdiary_test} (профиль {@code test}). Тест создаёт
 * настоящие аккаунты через API и удаляет их в {@link #cleanup()} штатным
 * {@code DELETE /api/auth/account/{id}}, поэтому мусора в базе не остаётся
 * даже при падении проверки.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ClinicianMobileSignInIT {

    private static final String PASSWORD = "Test12345";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private RateLimitService rateLimitService;

    /** Страховка от случайного запуска на рабочей базе (как в AuthProfileIT). */
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Созданные тестом аккаунты — для уборки штатным DELETE. */
    private final List<Created> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        assertThat(datasourceUrl)
                .as("Интеграционные тесты пишут в базу, поэтому идут только в тестовую "
                        + "(healthdiary_test)")
                .doesNotEndWith("/DB");

        // HttpURLConnection не умеет 401 на POST с телом (HttpRetryException).
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Квоты RateLimitFilter живут в памяти процесса и общие для IT-классов:
        // сбрасываем, чтобы вход получал ответ, а не 429.
        Object counters = ReflectionTestUtils.getField(rateLimitService, "counters");
        if (counters instanceof ConcurrentMap<?, ?> map) {
            map.clear();
        }
    }

    @AfterEach
    void cleanup() {
        for (Created account : created) {

            // Без токена удалять нечем (вход не состоялся) — такой аккаунт
            // убирает следующий прогон через bootstrap тестовой базы.
            if (account.token == null) {
                continue;
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(account.token);

            // Аккаунт мог быть удалён самим тестом — повторный DELETE даёт 401,
            // и это нормально: уборка best effort, главное не оставить данные.
            try {
                rest.exchange(
                        base() + "/api/auth/account/" + account.accountId,
                        HttpMethod.DELETE,
                        new HttpEntity<>(Map.of("password", account.password), headers),
                        Void.class
                );
            } catch (RuntimeException ignored) {
                // Сеть/таймаут в уборке не должны прятать результат проверок.
            }
        }

        created.clear();
    }

    // ── Сценарии ────────────────────────────────────────────────────

    /**
     * Врач, зарегистрированный на сайте (роль выдана SQL-ом), входит тем же
     * логином в мобильный API и видит свой пациентский интерфейс.
     */
    @Test
    void clinicianSignsInToMobileApiAndUsesPatientEndpoints() {
        Created doctor = register("it_mob_doc");
        grantRole(doctor.accountId, "clinician");

        ResponseEntity<Map> login = login(doctor.email);
        assertThat(login.getStatusCode()).as("вход врача не ограничен ролью")
                .isEqualTo(HttpStatus.OK);

        @SuppressWarnings("unchecked")
        List<String> roles = (List<String>) login.getBody().get("roles");
        assertThat(roles)
                .as("сервер сообщает роли, но не решает по ним о входе")
                .contains("clinician", "patient");

        doctor.token = (String) login.getBody().get("token");
        HttpHeaders headers = bearer(doctor.token);

        // Пациентские эндпоинты мобильного клиента.
        assertThat(status(base() + "/api/surveys", headers)).isEqualTo(HttpStatus.OK);
        assertThat(status(base() + "/api/surveys/today", headers)).isEqualTo(HttpStatus.OK);
        assertThat(status(base() + "/api/surveys/mine", headers)).isEqualTo(HttpStatus.OK);
        assertThat(status(base() + "/api/profile/" + doctor.accountId, headers))
                .isEqualTo(HttpStatus.OK);

        // Профиль пациента врач тоже может заполнить — он пациент сам у себя.
        ResponseEntity<Map> put = rest.exchange(
                base() + "/api/profile/" + doctor.accountId,
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("firstName", "Ирина", "secondName", "Волкова"), headers),
                Map.class
        );
        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(put.getBody().get("firstName")).isEqualTo("Ирина");

        // Свои же данные после сохранения видны через тот же токен.
        ResponseEntity<Map> profile = rest.exchange(
                base() + "/api/profile/" + doctor.accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(profile.getBody().get("secondName")).isEqualTo("Волкова");
    }

    /**
     * Аккаунт с ролью кабинета, но без пациентского профиля (так заводили
     * демо-врачей — SQL-ом): при входе профиль создаётся по правилам
     * регистрации пациента, и пациентские запросы начинают работать.
     */
    @Test
    void accountWithoutPatientProfileGetsOneOnSignIn() {
        Created doctor = insertAccountWithoutPatientProfile("it_mob_sql_doc");
        grantRole(doctor.accountId, "clinician");

        UUID accountId = UUID.fromString(doctor.accountId);

        assertThat(countLinks(accountId)).as("до входа пациентского профиля нет").isZero();
        assertThat(countUserRows(accountId)).isZero();

        ResponseEntity<Map> login = login(doctor.email);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        doctor.token = (String) login.getBody().get("token");

        assertThat(countUserRows(accountId))
                .as("вход создал строку пациента users.users").isEqualTo(1);
        assertThat(countLinks(accountId))
                .as("и связь account → patient").isEqualTo(1);

        UUID patientId = linkedPatient(accountId);
        assertThat(patientId).as("patientId аккаунта выдаётся связью").isEqualTo(accountId);

        HttpHeaders headers = bearer(doctor.token);

        // Без строки users.users эти запросы раньше падали: 404 у профиля и
        // ошибка внешнего ключа при сохранении.
        assertThat(status(base() + "/api/surveys", headers)).isEqualTo(HttpStatus.OK);
        assertThat(status(base() + "/api/surveys/mine", headers)).isEqualTo(HttpStatus.OK);
        assertThat(status(base() + "/api/profile/" + doctor.accountId, headers))
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> put = rest.exchange(
                base() + "/api/profile/" + doctor.accountId,
                HttpMethod.PUT,
                new HttpEntity<>(Map.of("firstName", "Пётр"), headers),
                Map.class
        );
        assertThat(put.getStatusCode()).as("профиль пациента врача пишется").isEqualTo(HttpStatus.OK);

        // Повторный вход второй пациентский профиль не создаёт: данные не «переезжают».
        ResponseEntity<Map> second = login(doctor.email);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(countUserRows(accountId)).isEqualTo(1);
        assertThat(countLinks(accountId)).isEqualTo(1);

        ResponseEntity<Map> profile = rest.exchange(
                base() + "/api/profile/" + doctor.accountId,
                HttpMethod.GET,
                new HttpEntity<>(bearer((String) second.getBody().get("token"))),
                Map.class
        );
        assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(profile.getBody().get("firstName")).isEqualTo("Пётр");
    }

    /**
     * Врач проходит опрос как пациент: публичный опубликованный опрос
     * добавляется себе (`POST /api/surveys/{id}/take`) — это запись
     * назначения и прохождения с ссылкой на пациента, то есть именно тот путь,
     * который раньше упирался в отсутствующую строку {@code users.users}.
     */
    @Test
    void clinicianTakesAPublicSurveyAsPatient() {
        Created doctor = register("it_mob_doc_take");
        grantRole(doctor.accountId, "clinician");

        UUID template = insertPublicSurvey(UUID.fromString(doctor.accountId));

        doctor.token = (String) login(doctor.email).getBody().get("token");
        HttpHeaders headers = bearer(doctor.token);

        ResponseEntity<Map> take = rest.exchange(
                base() + "/api/surveys/" + template + "/take",
                HttpMethod.POST,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(take.getStatusCode())
                .as("опрос добавлен себе")
                .isIn(HttpStatus.OK, HttpStatus.CREATED);

        ResponseEntity<List<Map<String, Object>>> mine = rest.exchange(
                base() + "/api/surveys/mine",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {
                }
        );
        assertThat(mine.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mine.getBody())
                .as("опрос врача в его же «Моих опросах»")
                .anySatisfy(item -> assertThat(item.get("templateId"))
                        .isEqualTo(template.toString()));

        // Прохождение на сегодня создано сервером: есть что заполнять.
        ResponseEntity<List<Map<String, Object>>> instances = rest.exchange(
                base() + "/api/surveys",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {
                }
        );
        assertThat(instances.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(instances.getBody())
                .as("прохождение опроса у врача как у пациента")
                .anySatisfy(instance -> assertThat(instance.get("templateId"))
                        .isEqualTo(template.toString()));
    }

    /**
     * Вход врача не открывает чужие данные: чужое прохождение, чужой профиль
     * и чужой {@code userId} в запросе — {@code 403}.
     */
    @Test
    void clinicianCannotReadOtherPatientsData() {
        Created doctor = register("it_mob_doc_foreign");
        grantRole(doctor.accountId, "clinician");

        Created patient = register("it_mob_patient");
        UUID patientId = linkedPatient(UUID.fromString(patient.accountId));
        UUID foreignInstance = insertInstance(patientId, UUID.fromString(patient.accountId));

        doctor.token = (String) login(doctor.email).getBody().get("token");
        HttpHeaders headers = bearer(doctor.token);

        assertThat(status(base() + "/api/surveys/" + foreignInstance, headers))
                .as("чужое прохождение врачу недоступно")
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(status(base() + "/api/profile/" + patient.accountId, headers))
                .as("чужой профиль недоступен")
                .isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(status(base() + "/api/surveys/today?userId=" + patient.accountId, headers))
                .as("чужой userId в запросе — 403")
                .isEqualTo(HttpStatus.FORBIDDEN);

        // Свой список при этом по-прежнему читается — 403 не «залип».
        ResponseEntity<List<Map<String, Object>>> mine = rest.exchange(
                base() + "/api/surveys",
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {
                }
        );
        assertThat(mine.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mine.getBody()).isEmpty();
    }

    // ── HTTP ────────────────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    /**
     * Код ответа GET-запроса. Тело читается строкой: одни эндпоинты отдают
     * массив (список опросов), другие объект, а проверяется здесь только
     * статус.
     */
    private HttpStatus status(String url, HttpHeaders headers) {
        return HttpStatus.valueOf(rest.exchange(
                url,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class
        ).getStatusCode().value());
    }

    private ResponseEntity<Map> login(String email) {
        return rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );
    }

    // ── Данные ──────────────────────────────────────────────────────

    /** Аккаунт, созданный через API — как это делает и сайт, и приложение. */
    private Created register(String prefix) {
        UUID id = UUID.randomUUID();
        Created account = new Created(
                id.toString(),
                "it_" + prefix + "_" + id.toString().substring(0, 8) + "@test.ru",
                PASSWORD,
                null
        );

        ResponseEntity<Map> register = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of(
                        "id", account.accountId,
                        "email", account.email,
                        "password", PASSWORD,
                        "displayName", "IT " + prefix
                ),
                Map.class
        );
        assertThat(register.getStatusCode()).isEqualTo(HttpStatus.OK);

        created.add(account);
        return account;
    }

    /**
     * Аккаунт «как демо-врач из SQL»: строка accounts, пароль и роль, но без
     * строки пациента и без связи — именно это ломалось в мобильном клиенте.
     */
    private Created insertAccountWithoutPatientProfile(String prefix) {
        UUID id = UUID.randomUUID();
        String email = "it_" + prefix + "_" + id.toString().substring(0, 8) + "@test.ru";

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email, email_hash)
                        VALUES (?, 'it', ?, ?, ?)
                        """,
                id,
                "it-mobile-" + id,
                crypto.encrypt(email),
                crypto.emailHash(email)
        );

        jdbc.update("""
                        INSERT INTO users.credentials (account_id, password_hash, updated_at)
                        VALUES (?, ?, now())
                        """,
                id,
                PasswordHasher.hash(PASSWORD)
        );

        Created account = new Created(id.toString(), email, PASSWORD, null);
        created.add(account);
        return account;
    }

    private void grantRole(String accountId, String roleCode) {
        jdbc.update("""
                        INSERT INTO users.account_roles (account_id, role_code)
                        VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                UUID.fromString(accountId),
                roleCode
        );
    }

    private UUID linkedPatient(UUID accountId) {
        return jdbc.queryForObject(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ? " +
                        "ORDER BY created_at LIMIT 1",
                UUID.class,
                accountId
        );
    }

    private int countLinks(UUID accountId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM users.account_patient_links WHERE account_id = ?",
                Integer.class,
                accountId
        );
        return count == null ? 0 : count;
    }

    private int countUserRows(UUID patientId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM users.users WHERE id = ?",
                Integer.class,
                patientId
        );
        return count == 0 ? 0 : count;
    }

    /** Публичный опубликованный опрос: его пациент добавляет себе сам. */
    private UUID insertPublicSurvey(UUID ownerAccountId) {
        UUID template = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             created_by_account_id)
                        VALUES ('IT публичный опрос врача', 'other', 'public', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                ownerAccountId
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, 'IT публичный опрос врача', 'published', 'patient', now())
                        """,
                template
        );

        return template;
    }

    /** Опубликованный шаблон и открытое прохождение другого пациента. */
    private UUID insertInstance(UUID patientId, UUID ownerAccountId) {

        UUID template = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             created_by_account_id)
                        VALUES ('IT мобильный врач', 'other', 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                ownerAccountId
        );

        UUID version = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, 'IT мобильный врач', 'published', 'patient', now())
                        RETURNING id
                        """,
                UUID.class,
                template
        );

        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at,
                             status, historical_fidelity_status, questions_total,
                             questions_answered)
                        VALUES (?, ?, ?, now(), 'active', 'complete', 0, 0)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                version
        );
    }

    /** Созданный аккаунт: для уборки нужны id, почта, пароль и токен (если был вход). */
    private static final class Created {

        private final String accountId;
        private final String email;
        private final String password;
        private String token;

        private Created(String accountId, String email, String password, String token) {
            this.accountId = accountId;
            this.email = email;
            this.password = password;
            this.token = token;
        }
    }
}
