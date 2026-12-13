package org.backend;

import org.backend.security.RateLimitService;
import org.backend.service.AuthService;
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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Интеграционные тесты против реального Spring-контекста и PostgreSQL.
 *
 * Профиль {@code test} (src/test/resources/application-test.properties): база
 * <b>healthdiary_test</b>, тестовые ключи шифрования из этого же файла, dev-окружение
 * и backend-platform/.env не используются. Раньше тест шёл под профилем dev и писал
 * в рабочую базу {@code DB}: регистрировал и удалял аккаунты, тратил квоту rate limit
 * и оставлял мусор при падении.
 *
 * Базу готовит bootstrap из снимка схемы (одна команда, из корня репозитория):
 *
 * <pre>
 *   .\db\bootstrap.ps1 -Database healthdiary_test
 *   ./db/bootstrap.sh -d healthdiary_test
 * </pre>
 *
 * Если базы нет, тест падает на старте контекста с сообщением SchemaVerifier
 * «База данных недоступна: …» — это ожидаемо, см. db/README.md.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthProfileIT {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RateLimitService rateLimitService;

    /**
     * Страховка от случайного запуска на рабочей базе: адрес виден из
     * application-test.properties (или TEST_DB_URL), и если он указывает на
     * {@code DB}, тест не должен выполнять ни одного запроса.
     */
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /**
     * HttpURLConnection не умеет 401 на POST с телом (HttpRetryException),
     * поэтому используем JDK HttpClient.
     */
    @BeforeEach
    void configureHttpClient() {
        assertThat(datasourceUrl)
                .as("Интеграционные тесты пишут в базу, поэтому идут только в тестовую "
                        + "(healthdiary_test). Рабочая база DB не должна появляться в "
                        + "spring.datasource.url — см. backend-platform/src/test/resources/"
                        + "application-test.properties и db/README.md")
                .doesNotEndWith("/DB");
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    /**
     * Сброс квоты {@code RateLimitFilter}: счётчики живут в памяти процесса и
     * общие для всех IT-классов одного Spring-контекста, поэтому регистрации
     * и входы этого класса складывались с чужими попытками, и в конце серии
     * запросы получали 429 вместо проверяемого ответа (потолок — 100
     * попыток на адрес за окно). Сбрасываем до и после каждого теста:
     * сами лимиты проверяются отдельно ({@code RateLimitFilterTest}),
     * а здесь нужен доступ к API, а не 429.
     */
    @BeforeEach
    @AfterEach
    void resetRateLimits() {
        Object counters = ReflectionTestUtils.getField(rateLimitService, "counters");

        if (counters instanceof ConcurrentMap<?, ?> map) {
            map.clear();
        }
    }

    /**
     * Журнал панели: удаление аккаунта через API пишет {@code delete_account},
     * а строка переживает удаление цели (FK {@code actor_account_id} —
     * {@code ON DELETE SET NULL}). Тест убирает за собой такие записи, иначе
     * в {@code healthdiary_test} они копились бы между прогонами.
     */
    @AfterEach
    void removeSelfDeletionAudit() {
        jdbc.update("DELETE FROM users.admin_audit_log l "
                + "WHERE l.action = 'delete_account' AND l.target_account_id IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM users.accounts a WHERE a.id = l.target_account_id)");
    }

    private String base() {
        return "http://localhost:" + port;
    }

    @Test
    void registerLoginProfileAndDelete() {
        String id = UUID.randomUUID().toString();
        String email = "it_" + id.substring(0, 8) + "@test.ru";
        String password = "Test12345";

        ResponseEntity<Map> register = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", id, "email", email, "password", password, "displayName", "IT Test"),
                Map.class
        );
        assertThat(register.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(register.getBody()).doesNotContainKey("token");

        // Токен теперь выдаёт только вход, а не регистрация.
        ResponseEntity<Map> firstLogin = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        );
        assertThat(firstLogin.getStatusCode()).isEqualTo(HttpStatus.OK);

        String token = (String) firstLogin.getBody().get("token");
        String accountId = (String) firstLogin.getBody().get("accountId");
        assertThat(token).isNotBlank();
        assertThat(accountId).isNotBlank();

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<Map> emptyProfile = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(emptyProfile.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> profile = Map.of(
                "accountId", accountId,
                "firstName", "Ivan",
                "secondName", "Ivanov",
                "age", "45",
                "placeOfInhabit", "Moscow",
                "chronicDiseases", List.of("Asthma"),
                "allergies", "Dust",
                "medications", List.of(Map.of("name", "Inhaler", "dosage", "2", "frequency", "day")),
                "healthNotes", "OK",
                "updatedAt", 0
        );

        ResponseEntity<Map> put = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.PUT,
                new HttpEntity<>(profile, headers),
                Map.class
        );
        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(put.getBody().get("firstName")).isEqualTo("Ivan");

        ResponseEntity<Map> got = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(got.getBody().get("placeOfInhabit")).isEqualTo("Moscow");
        assertThat(got.getBody().get("chronicDiseases")).isEqualTo(List.of("Asthma"));

        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login.getBody().get("token")).isNotNull();

        ResponseEntity<String> surveys = rest.exchange(
                base() + "/api/surveys/today?userId=" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class
        );
        assertThat(surveys.getStatusCode()).isEqualTo(HttpStatus.OK);

        /*
         * Второй вход — вторая сессия: logout-all обязан отозвать обе,
         * а не только предъявленную.
         */
        String secondToken = (String) login.getBody().get("token");

        ResponseEntity<Map> logoutAllNoBody = rest.exchange(
                base() + "/api/auth/logout-all",
                HttpMethod.POST,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(logoutAllNoBody.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(logoutAllNoBody.getBody().get("error")).isEqualTo("Введите пароль");

        ResponseEntity<Map> logoutAllWrongPassword = rest.exchange(
                base() + "/api/auth/logout-all",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("password", "WrongPass1"), headers),
                Map.class
        );
        assertThat(logoutAllWrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(logoutAllWrongPassword.getBody().get("error")).isEqualTo("Неверный пароль");

        // Неверный пароль ничего не отозвал: сессия по-прежнему работает.
        assertThat(profileStatus(accountId, token)).isEqualTo(HttpStatus.OK);

        ResponseEntity<Void> logoutAll = rest.exchange(
                base() + "/api/auth/logout-all",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("password", password), headers),
                Void.class
        );
        assertThat(logoutAll.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(profileStatus(accountId, token)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(profileStatus(accountId, secondToken)).isEqualTo(HttpStatus.UNAUTHORIZED);

        /*
         * Удаление аккаунта тоже требует пароля: без тела — 400,
         * с неверным — 401 и аккаунт цел, с верным — 204.
         */
        String deleteToken = (String) rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        ).getBody().get("token");

        HttpHeaders deleteHeaders = new HttpHeaders();
        deleteHeaders.setBearerAuth(deleteToken);

        ResponseEntity<Map> deleteNoBody = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(deleteHeaders),
                Map.class
        );
        assertThat(deleteNoBody.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(deleteNoBody.getBody().get("error")).isEqualTo("Введите пароль");

        ResponseEntity<Map> deleteWrongPassword = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", "WrongPass1"), deleteHeaders),
                Map.class
        );
        assertThat(deleteWrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(deleteWrongPassword.getBody().get("error")).isEqualTo("Неверный пароль");

        // Данные на месте: 401 при удалении ничего не стёр.
        assertThat(profileStatus(accountId, deleteToken)).isEqualTo(HttpStatus.OK);

        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", password), deleteHeaders),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    /**
     * Регрессия кодировки: имя и профиль с кириллицей возвращаются теми же
     * символами, что и были отправлены.
     *
     * <p>Тестовые профили раньше создавали через Windows PowerShell 5.1,
     * который читает UTF-8 без BOM как ANSI (CP1251) — в базу попадали
     * «РђРЅРЅР°». Сервер получал уже испорченную строку, поэтому чинить нужно
     * было клиент; этот тест держит весь путь регистрация → users.users →
     * профиль → ответ API и не даст сломать UTF-8 на серверной стороне.
     */
    @Test
    void cyrillicNameRoundTripsThroughRegisterAndProfile() {
        String id = UUID.randomUUID().toString();
        String email = "it_cyr_" + id.substring(0, 8) + "@test.ru";
        String password = "Test12345";
        String displayName = "Анна Петрова";

        ResponseEntity<Map> register = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", id, "email", email, "password", password, "displayName", displayName),
                Map.class
        );
        assertThat(register.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(register.getBody()).doesNotContainKey("token");

        // JSON-ответы объявляют UTF-8 явно: клиенты без charset (PS 5.1)
        // иначе декодируют кириллицу как ISO-8859-1 и показывают «Ð…».
        assertThat(register.getHeaders().getContentType()).isNotNull();
        assertThat(register.getHeaders().getContentType().getCharset())
                .isEqualTo(StandardCharsets.UTF_8);

        // Имя и токен теперь приходят из входа, а не из регистрации.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login.getBody().get("displayName")).isEqualTo(displayName);

        String token = (String) login.getBody().get("token");
        String accountId = (String) login.getBody().get("accountId");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        Map<String, Object> profile = Map.of(
                "firstName", "Анна",
                "secondName", "Петрова",
                "placeOfInhabit", "Москва",
                "allergies", "Пыль",
                "healthNotes", "Проверка кодировки UTF-8"
        );

        ResponseEntity<Map> put = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.PUT,
                new HttpEntity<>(profile, headers),
                Map.class
        );
        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(put.getBody().get("firstName")).isEqualTo("Анна");
        assertThat(put.getBody().get("secondName")).isEqualTo("Петрова");

        ResponseEntity<Map> got = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        );
        assertThat(got.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(got.getBody().get("firstName")).isEqualTo("Анна");
        assertThat(got.getBody().get("secondName")).isEqualTo("Петрова");
        assertThat(got.getBody().get("placeOfInhabit")).isEqualTo("Москва");
        assertThat(got.getBody().get("allergies")).isEqualTo("Пыль");
        assertThat(got.getBody().get("healthNotes")).isEqualTo("Проверка кодировки UTF-8");

        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", password), headers),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    /**
     * Кабинет врача — тот экран, где пользователь и увидел «битые» имена.
     * Пациент с кириллицей должен появиться в /api/clinician/patients ровно
     * с тем именем, которое вернул сервер, без потерь на шифровании
     * (users.users.name) и расшифровке.
     *
     * <p>С миграции 31 {@code GET /api/clinician/patients} отдаёт только «моих
     * пациентов», поэтому шаг добавления обязателен: он же проверяет, что
     * путь «добавил из общего списка — увидел в кабинете» не меняет прежнее
     * поведение экрана.
     */
    @Test
    void clinicianPatientsKeepCyrillicDisplayName() {
        String password = "Test12345";

        String patientId = UUID.randomUUID().toString();
        String patientEmail = "it_cyrpat_" + patientId.substring(0, 8) + "@test.ru";
        String patientName = "Анна Петрова";

        String clinicianId = UUID.randomUUID().toString();
        String clinicianEmail = "it_cyrdoc_" + clinicianId.substring(0, 8) + "@test.ru";

        ResponseEntity<Map> patient = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", patientId, "email", patientEmail,
                        "password", password, "displayName", patientName),
                Map.class
        );
        assertThat(patient.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> clinician = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", clinicianId, "email", clinicianEmail,
                        "password", password, "displayName", "Ирина Волкова"),
                Map.class
        );
        assertThat(clinician.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Регистрация токена не выдаёт: идентификаторы и токен — из входа.
        ResponseEntity<Map> patientLogin = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", patientEmail, "password", password),
                Map.class
        );
        assertThat(patientLogin.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> clinicianLogin = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", clinicianEmail, "password", password),
                Map.class
        );
        assertThat(clinicianLogin.getStatusCode()).isEqualTo(HttpStatus.OK);

        String patientAccountId = (String) patientLogin.getBody().get("accountId");
        String clinicianAccountId = (String) clinicianLogin.getBody().get("accountId");

        // Роль выдаётся SQL: отдельного API для назначения врача нет.
        jdbc.update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, 'clinician')",
                UUID.fromString(clinicianAccountId)
        );

        HttpHeaders clinicianHeaders = new HttpHeaders();
        clinicianHeaders.setBearerAuth((String) clinicianLogin.getBody().get("token"));

        HttpHeaders patientHeaders = new HttpHeaders();
        patientHeaders.setBearerAuth((String) patientLogin.getBody().get("token"));

        /*
         * «Мои пациенты» (миграции 31 и 44): кабинет показывает только тех,
         * кого врач добавил И кто подтвердил добавление. Поэтому сначала —
         * запрос, как это делает веб, потом подтверждение пациентом.
         * Идентификатор пациента в users.users отличается от accountId, его
         * даёт связь account_patient_links.
         */
        UUID patientUserId = jdbc.queryForObject(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?::uuid",
                UUID.class,
                patientAccountId
        );
        assertThat(patientUserId).isNotNull();

        ResponseEntity<Void> added = rest.exchange(
                base() + "/api/clinician/patients/" + patientUserId + "/mine",
                HttpMethod.POST,
                new HttpEntity<>(clinicianHeaders),
                Void.class
        );
        assertThat(added.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(getList(base() + "/api/clinician/patients", clinicianHeaders))
                .as("до подтверждения пациента в «моих» нет (pending)")
                .noneSatisfy(item -> assertThat(item.get("accountId")).isEqualTo(patientAccountId));

        /*
         * Пациент видит запрос: кто просит, что откроется после подтверждения
         * (dataScopes) и когда запрос отправлен.
         */
        List<Map<String, Object>> requests =
                getList(base() + "/api/patients/doctor-requests", patientHeaders);

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).get("dataScopes"))
                .isEqualTo(List.of("profile", "surveys", "answers", "dynamics"));
        assertThat(requests.get(0).get("requestedAt")).isNotNull();

        String requestId = (String) requests.get(0).get("requestId");

        ResponseEntity<Void> approved = rest.exchange(
                base() + "/api/patients/doctor-requests/" + requestId + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(patientHeaders),
                Void.class
        );
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<List<Map<String, Object>>> patients = rest.exchange(
                base() + "/api/clinician/patients",
                HttpMethod.GET,
                new HttpEntity<>(clinicianHeaders),
                new ParameterizedTypeReference<>() {
                }
        );
        assertThat(patients.getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> row = patients.getBody().stream()
                .filter(item -> patientAccountId.equals(item.get("accountId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Пациент не попал в список кабинета"));
        assertThat(row.get("displayName")).isEqualTo(patientName);
        assertThat(row.get("acceptedAt"))
                .as("«пациент у врача с …» — дата подтверждения (миграция 44)")
                .isNotNull();

        assertThat(getList(base() + "/api/patients/doctors", patientHeaders))
                .as("пациент видит врача в «Моих врачах» с датой")
                .anySatisfy(doctor -> {
                    assertThat(doctor.get("doctorAccountId")).isEqualTo(clinicianAccountId);
                    assertThat(doctor.get("since")).isNotNull();
                    assertThat(doctor.get("pending")).isEqualTo(false);
                });

        /*
         * Остальные маршруты «моих пациентов» (миграция 31) проверяются здесь
         * же, на уже созданных аккаунтах: лишняя регистрация упиралась бы в
         * RateLimitFilter. Общий список — источник добавления, лента — история
         * кабинета, «удалённые» — то, что убрали из «моих».
         */
        assertThat(getList(base() + "/api/clinician/patients/all", clinicianHeaders))
                .as("общий список содержит пациента — его есть откуда добавить")
                .anySatisfy(item -> assertThat(item.get("accountId")).isEqualTo(patientAccountId));

        assertThat(getList(base() + "/api/clinician/history", clinicianHeaders))
                .as("запрос и подтверждение попали в ленту событий")
                .anySatisfy(event -> {
                    assertThat(event.get("type")).isEqualTo("patient_requested");
                    assertThat(((Map<?, ?>) event.get("patient")).get("displayName"))
                            .isEqualTo(patientName);
                });

        assertThat(getList(base() + "/api/clinician/history", clinicianHeaders))
                .extracting(event -> event.get("type"))
                .contains("patient_accepted");

        ResponseEntity<Void> removed = rest.exchange(
                base() + "/api/clinician/patients/" + patientUserId + "/mine",
                HttpMethod.DELETE,
                new HttpEntity<>(clinicianHeaders),
                Void.class
        );
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(getList(base() + "/api/clinician/patients", clinicianHeaders))
                .as("убранный пациент исчез из «моих»")
                .noneSatisfy(item -> assertThat(item.get("accountId")).isEqualTo(patientAccountId));

        assertThat(getList(base() + "/api/clinician/patients/removed", clinicianHeaders))
                .as("пациент попал в «удалённые»")
                .anySatisfy(item -> {
                    assertThat(item.get("patientId")).isEqualTo(patientUserId.toString());
                    assertThat(item.get("displayName")).isEqualTo(patientName);
                });

        ResponseEntity<Void> restored = rest.exchange(
                base() + "/api/clinician/patients/" + patientUserId + "/restore",
                HttpMethod.POST,
                new HttpEntity<>(clinicianHeaders),
                Void.class
        );
        assertThat(restored.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(getList(base() + "/api/clinician/patients", clinicianHeaders))
                .as("восстановление — новый запрос: до ответа пациента доступа нет")
                .noneSatisfy(item -> assertThat(item.get("accountId")).isEqualTo(patientAccountId));

        List<Map<String, Object>> newRequests =
                getList(base() + "/api/patients/doctor-requests", patientHeaders);

        assertThat(newRequests).hasSize(1);

        ResponseEntity<Void> approvedAgain = rest.exchange(
                base() + "/api/patients/doctor-requests/"
                        + newRequests.get(0).get("requestId") + "/approve",
                HttpMethod.POST,
                new HttpEntity<>(patientHeaders),
                Void.class
        );
        assertThat(approvedAgain.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(getList(base() + "/api/clinician/patients", clinicianHeaders))
                .as("после повторного подтверждения пациент снова в «моих»")
                .anySatisfy(item -> assertThat(item.get("accountId")).isEqualTo(patientAccountId));

        // Убираем обоих: тест не должен оставлять мусор в healthdiary_test.
        deleteAccount(patientAccountId, (String) patientLogin.getBody().get("token"), password);
        deleteAccount(clinicianAccountId, (String) clinicianLogin.getBody().get("token"), password);
    }

    /** GET, который отвечает массивом объектов; статус проверяется здесь же. */
    private List<Map<String, Object>> getList(String url, HttpHeaders headers) {
        ResponseEntity<List<Map<String, Object>>> response = rest.exchange(
                url,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                new ParameterizedTypeReference<>() {
                }
        );
        assertThat(response.getStatusCode()).as(url).isEqualTo(HttpStatus.OK);

        return response.getBody() == null ? List.of() : response.getBody();
    }

    /** Удаление аккаунта по токену и паролю — общий шаг тестов выше. */
    private void deleteAccount(String accountId, String token, String password) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", password), headers),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    /** Код ответа GET профиля: 200 — сессия жива, 401 — уже нет. */
    private HttpStatus profileStatus(String accountId, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        return HttpStatus.valueOf(rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                Map.class
        ).getStatusCode().value());
    }

    @Test
    void unauthorizedAndRegisterParity() {
        ResponseEntity<Void> noToken = rest.getForEntity(
                base() + "/api/profile/" + UUID.randomUUID(),
                Void.class
        );
        assertThat(noToken.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String email = "dup_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru";

        ResponseEntity<Map> first = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of(
                        "id", UUID.randomUUID().toString(),
                        "email", email,
                        "password", "Test12345",
                        "displayName", "Dup One"
                ),
                Map.class
        );
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody()).doesNotContainKey("token");

        // Занятая почта неотличима от новой: тот же статус и то же тело.
        ResponseEntity<Map> second = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of(
                        "id", UUID.randomUUID().toString(),
                        "email", email,
                        "password", "Test12345",
                        "displayName", "Dup Two"
                ),
                Map.class
        );
        assertThat(second.getStatusCode()).isEqualTo(first.getStatusCode());
        assertThat(second.getBody()).isEqualTo(first.getBody());

        ResponseEntity<Map> wrongPassword = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", "WrongPass1"),
                Map.class
        );
        assertThat(wrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Токен — из входа.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", "Test12345"),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);

        String token = (String) login.getBody().get("token");
        String accountId = (String) login.getBody().get("accountId");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", "Test12345"), headers),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    /**
     * Регистрация специалиста при выключенном флаге стенда (по умолчанию
     * false): 403 с понятным текстом и <b>никакого</b> аккаунта — проверяется
     * прямым запросом к БД (входа не делаем: он тратил бы общую квоту
     * RateLimitFilter, см. {@link #resetRateLimits()}).
     */
    @Test
    void specialistRegistrationIsForbiddenWhenFlagIsOff() {
        for (String role : List.of("clinician", "survey_architect")) {
            String id = UUID.randomUUID().toString();
            String email = "it_roleoff_" + id.substring(0, 8) + "@test.ru";

            ResponseEntity<Map> denied = rest.postForEntity(
                    base() + "/api/auth/register",
                    Map.of("id", id, "email", email, "password", "Test12345",
                            "displayName", "Off " + role, "role", role),
                    Map.class
            );

            assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(denied.getBody().get("error"))
                    .isEqualTo(AuthService.SPECIALIST_REGISTRATION_DISABLED);
            assertThat(denied.getBody()).doesNotContainKey("token");

            Integer accounts = jdbc.queryForObject(
                    "SELECT count(*) FROM users.accounts WHERE id = ?",
                    Integer.class,
                    UUID.fromString(id)
            );
            assertThat(accounts).as("аккаунт не должен появиться (%s)", role).isZero();
        }
    }

    /** admin и мусор в поле role — 400 «Недопустимая роль», аккаунт не создан. */
    @Test
    void invalidRegistrationRoleIsRejectedWith400() {
        for (String role : List.of("admin", "analytics_viewer", "doctor")) {
            String id = UUID.randomUUID().toString();
            String email = "it_rolebad_" + id.substring(0, 8) + "@test.ru";

            ResponseEntity<Map> rejected = rest.postForEntity(
                    base() + "/api/auth/register",
                    Map.of("id", id, "email", email, "password", "Test12345",
                            "displayName", "Bad Role", "role", role),
                    Map.class
            );

            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(rejected.getBody().get("error")).isEqualTo(AuthService.INVALID_ROLE);

            Integer accounts = jdbc.queryForObject(
                    "SELECT count(*) FROM users.accounts WHERE id = ?",
                    Integer.class,
                    UUID.fromString(id)
            );
            assertThat(accounts).as("аккаунт не должен появиться (%s)", role).isZero();
        }
    }

    /**
     * {@code GET /api/auth/registration-options} доступен без токена (фильтр
     * не требует Bearer) и при выключенном флаге отдаёт enabled=false, но
     * полный список ролей: форма строится по нему всегда.
     */
    @Test
    void registrationOptionsArePublicAndFlagIsOff() {
        ResponseEntity<Map> options = rest.getForEntity(
                base() + "/api/auth/registration-options",
                Map.class
        );

        assertThat(options.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(options.getBody().get("enabled")).isEqualTo(false);
        assertThat(options.getBody().get("roles")).isEqualTo(List.of(
                Map.of("code", "clinician", "label", "Врач"),
                Map.of("code", "survey_architect", "label", "Архитектор опросов")
        ));
    }

    /**
     * Регистрация не раскрывает, занят ли email: новая и занятая почта
     * дают одинаковый статус и одинаковое тело (без токена). Токен после
     * регистрации не выдаётся — вход отдельным POST /api/auth/login;
     * идемпотентный повтор того же клиентского id возвращает сессию.
     */
    @Test
    void registerHidesEmailExistenceAndLoginWorks() {
        String id = UUID.randomUUID().toString();
        String email = "it_hide_" + id.substring(0, 8) + "@test.ru";
        String password = "Test12345";

        ResponseEntity<Map> fresh = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", id, "email", email, "password", password, "displayName", "IT Hide"),
                Map.class
        );
        assertThat(fresh.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fresh.getBody()).containsKey("message");
        assertThat(fresh.getBody()).doesNotContainKey("token");
        assertThat(fresh.getBody()).doesNotContainKey("accountId");

        ResponseEntity<Map> taken = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", UUID.randomUUID().toString(), "email", email,
                        "password", password, "displayName", "IT Hide 2"),
                Map.class
        );
        assertThat(taken.getStatusCode()).isEqualTo(fresh.getStatusCode());
        assertThat(taken.getBody()).isEqualTo(fresh.getBody());

        // Повтор того же id — возобновление сессии: возвращается токен.
        ResponseEntity<Map> resume = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of("id", id, "email", email, "password", password, "displayName", "IT Hide"),
                Map.class
        );
        assertThat(resume.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resume.getBody().get("token")).isNotNull();

        // После регистрации вход работает и возвращает единственный аккаунт.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", password),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login.getBody().get("token")).isNotNull();
        assertThat(login.getBody().get("accountId")).isEqualTo(id);

        // Уборка.
        String token = (String) login.getBody().get("token");
        String accountId = (String) login.getBody().get("accountId");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", password), headers),
                Void.class
        );
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }
}
