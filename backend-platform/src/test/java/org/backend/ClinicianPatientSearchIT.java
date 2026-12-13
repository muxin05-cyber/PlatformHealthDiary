package org.backend;

import org.backend.dto.ClinicianPatientDto;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Характеризационный интеграционный тест поиска пациента в кабинете врача
 * после blind index (§2.6 плана).
 *
 * <h2>Что проверяется</h2>
 *
 * <p>Поиск {@code GET /api/clinician/patients?q=…} до §2.6 расшифровывал имя,
 * фамилию и почту всех пациентов и фильтровал строки в памяти. После изменения
 * точное совпадение ищется по {@code users.users.name_hash}/{@code surname_hash}
 * (миграция 28) и {@code users.accounts.email_hash} (миграция 18), а перебор
 * остался fallback'ом для строк без хэша. Поведение обязано остаться прежним,
 * поэтому тест:
 *
 * <ol>
 *   <li>сеет трёх пациентов с разным регистром и пробелами
 *       («Anna», «ANNA», «  Maria  ») и врача с ролью {@code clinician}
 *       (роль выдаётся в БД: регистрация даёт только {@code patient});</li>
 *   <li>сверяет выдачу с <b>дословно скопированной прежней реализацией</b>
 *       ({@code legacyListPatients} — тот же SQL, расшифровка, фильтр
 *       подстрокой и порядок), поле в поле и в том же порядке
 *       ({@code usingRecursiveComparison}) для пустого запроса, точного имени,
 *       точной фамилии и запроса с пробелами;</li>
 *   <li>фиксирует <b>ограничение</b> точного HMAC-поиска: подстрока («an») и
 *       строка «имя + фамилия» у пациента с заполненным индексом больше не
 *       находятся, тогда как прежний перебор их находил; падение числа
 *       результатов здесь ожидаемо и названо в отчёте §2.6.</li>
 * </ol>
 *
 * <p>База — только {@code healthdiary_test} (как {@code AuthProfileIT}). Тест
 * идёт через настоящий HTTP и настоящие эндпоинты, поэтому данные
 * коммитятся: в {@code @AfterAll} аккаунты удаляются тем же API удаления
 * аккаунта, что и в жизни, — строк в базе не остаётся.
 *
 * <p>Посев — один раз на класс, а не на метод: регистрация ограничена
 * {@code RateLimitFilter} (10 по адресу за 5 минут на весь прогон
 * интеграционных тестов), а тесту нужно четыре аккаунта — три пациента и врач.
 * Поэтому все проверки идут по одному посеву, а снимок хэшей сразу после
 * регистрации сохраняется в полях.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = "app.search.name-hash-enabled=true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ClinicianPatientSearchIT {

    private static final String PASSWORD = "Search12345";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private NameHasher nameHasher;

    /**
     * Страховка от случайного запуска на рабочей базе: запросы регистрации и
     * сохранения профиля пишут в базу, поэтому только healthdiary_test.
     */
    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    /** Созданные аккаунты: удаляются в {@link #deleteAccounts()}. */
    private final List<Account> created = new ArrayList<>();

    private Account anna;
    private Account annaUpper;
    private Account maria;
    private Account clinician;

    /**
     * Хэши сразу после регистрации «  Maria  » (до сохранения профиля):
     * регистрация знает только displayName, поэтому name_hash считается от
     * «Maria», а фамилия остаётся без хэша.
     */
    private Hashes mariaAfterRegistration;

    @BeforeAll
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест регистрирует аккаунты, поэтому идёт только в healthdiary_test "
                        + "(см. application-test.properties и db/README.md)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Разный регистр и пробелы — в самих данных и в запросах, см. тесты.
        anna = register("Anna");
        saveProfile(anna, "Anna", "Petrova");

        annaUpper = register("ANNA");
        saveProfile(annaUpper, "ANNA", "SIDOROVA");

        maria = register("  Maria  ");
        mariaAfterRegistration = hashes(maria.patientId());
        saveProfile(maria, "  Maria  ", "  Sidorova  ");

        // Врач: кабинет требует роль clinician, регистрация выдаёт только patient.
        clinician = register("Doctor House");
        jdbc.update(
                "INSERT INTO users.account_roles(account_id, role_code) "
                        + "VALUES (?::uuid, 'clinician') ON CONFLICT DO NOTHING",
                clinician.accountId()
        );
    }

    @AfterAll
    void deleteAccounts() {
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

    // ── Сравнение с прежней реализацией ─────────────────────────────

    /**
     * Пустой запрос — все пациенты: та же выдача и тот же порядок, что у
     * прежнего перебора.
     */
    @Test
    void blankQueryEqualsFormerImplementation() {
        List<ClinicianPatientDto> fresh = listPatients("");

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacyListPatients(""));
        assertThat(fresh).extracting(ClinicianPatientDto::patientId)
                .contains(anna.patientId(), annaUpper.patientId(), maria.patientId())
                .doesNotContain(clinician.patientId());
    }

    /**
     * Точное имя с другим регистром: находится по {@code name_hash}, набор и
     * порядок совпадают с прежним перебором.
     */
    @Test
    void exactNameSearchEqualsFormerImplementation() {
        List<ClinicianPatientDto> fresh = listPatients("ANNA");

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacyListPatients("ANNA"));
        assertThat(fresh).extracting(ClinicianPatientDto::patientId)
                .containsExactly(annaUpper.patientId(), anna.patientId());
    }

    /** Точная фамилия находится по {@code surname_hash}. */
    @Test
    void exactSurnameSearchEqualsFormerImplementation() {
        List<ClinicianPatientDto> fresh = listPatients("petrova");

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacyListPatients("petrova"));
        assertThat(fresh).extracting(ClinicianPatientDto::patientId)
                .containsExactly(anna.patientId());
    }

    /**
     * Пробелы в запросе: прежний код обрезал их по краям, новый — ещё и
     * нормализует, поэтому «  maria  » находит «Maria» обоими путями.
     */
    @Test
    void queryWithSpacesEqualsFormerImplementation() {
        List<ClinicianPatientDto> fresh = listPatients("  maria  ");

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacyListPatients("  maria  "));
        assertThat(fresh).extracting(ClinicianPatientDto::patientId)
                .containsExactly(maria.patientId());
    }

    // ── Ограничение: HMAC не ищет подстроку ─────────────────────────

    /**
     * Зафиксированное ограничение §2.6: у пациента с заполненным blind index
     * подстрока больше не совпадает. «an» находило «Anna» и «ANNA» перебором;
     * точный хэш — не находит. Это цена индексного поиска, а не регресс,
     * который тест «поймал»: прежнее поведение вернётся флагом
     * {@code app.search.name-hash-enabled=false}.
     */
    @Test
    void substringNoLongerMatchesHashedPatients() {
        List<ClinicianPatientDto> legacy = legacyListPatients("an");
        List<ClinicianPatientDto> fresh = listPatients("an");

        assertThat(legacy).extracting(ClinicianPatientDto::patientId)
                .as("Прежний перебор подстрокой находил «Anna»/«ANNA»")
                .contains(anna.patientId(), annaUpper.patientId());

        assertThat(fresh).extracting(ClinicianPatientDto::patientId)
                .as("Точный хэш подстроку не находит — ограничение названо в отчёте")
                .doesNotContain(anna.patientId(), annaUpper.patientId());
    }

    /**
     * Второе ограничение: запрос «имя + фамилия» одной строкой тоже не
     * совпадает ни с {@code name_hash}, ни с {@code surname_hash}.
     */
    @Test
    void fullNameDoesNotMatchSingleFieldHash() {
        assertThat(legacyListPatients("anna petrova"))
                .extracting(ClinicianPatientDto::patientId)
                .contains(anna.patientId());

        assertThat(listPatients("anna petrova"))
                .extracting(ClinicianPatientDto::patientId)
                .doesNotContain(anna.patientId());
    }

    // ── Запись хэшей ────────────────────────────────────────────────

    /**
     * Регистрация пишет {@code name_hash} из displayName, а фамилию оставляет
     * без хэша; сохранение профиля обновляет оба.
     */
    @Test
    void registrationAndProfileWriteHashes() {
        assertThat(mariaAfterRegistration.nameHash())
                .as("Регистрация: хэш от displayName после trim")
                .isEqualTo(nameHasher.hashOrNull("Maria"));
        assertThat(mariaAfterRegistration.surnameHash()).isNull();

        Hashes afterProfile = hashes(maria.patientId());

        assertThat(afterProfile.nameHash()).isEqualTo(nameHasher.hashOrNull("Maria"));
        assertThat(afterProfile.surnameHash()).isEqualTo(nameHasher.hashOrNull("Sidorova"));
    }

    // ── HTTP и данные ───────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    /**
     * GET /api/clinician/patients/all — общий список, как его вызывает кабинет.
     *
     * <p>С миграции 31 {@code /api/clinician/patients} отдаёт только «мои
     * пациенты», а поиск по всему кабинету (источник для добавления) живёт на
     * {@code /api/clinician/patients/all}. Поведение поиска не изменилось —
     * изменился адрес, поэтому тест сверяется с прежней реализацией именно на
     * общем списке.
     */
    private List<ClinicianPatientDto> listPatients(String query) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(clinician.token());

        ClinicianPatientDto[] patients = rest.exchange(
                base() + "/api/clinician/patients/all?q=" + encode(query),
                HttpMethod.GET,
                new HttpEntity<>(headers),
                ClinicianPatientDto[].class
        ).getBody();

        return Arrays.asList(patients);
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private Account register(String displayName) {
        String email = "it_search_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru";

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
        assertThat(response.getBody()).doesNotContainKey("token");

        // Регистрация токена не выдаёт: вход отдельно.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );
        assertThat(login.getStatusCode()).as("Вход «%s»", displayName)
                .isEqualTo(HttpStatus.OK);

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

    /** Первый PUT профиля: If-Match не нужен, версия в теле 0. */
    private void saveProfile(Account account, String firstName, String secondName) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(account.token());

        ResponseEntity<Map> response = rest.exchange(
                base() + "/api/profile/" + account.accountId(),
                HttpMethod.PUT,
                new HttpEntity<>(Map.of(
                        "accountId", account.accountId(),
                        "firstName", firstName,
                        "secondName", secondName,
                        "updatedAt", 0
                ), headers),
                Map.class
        );

        assertThat(response.getStatusCode()).as("Сохранение профиля").isEqualTo(HttpStatus.OK);
    }

    private Hashes hashes(UUID patientId) {
        return jdbc.queryForObject(
                "SELECT name_hash, surname_hash FROM users.users WHERE id = ?",
                (rs, rowNum) -> new Hashes(rs.getString("name_hash"), rs.getString("surname_hash")),
                patientId
        );
    }

    // ── Прежняя реализация: дословная копия до §2.6 ─────────────────

    /**
     * {@code ClinicianService.listPatients} до blind index: все пациенты,
     * расшифровка имени/фамилии/почты и фильтр подстрокой в памяти.
     *
     * Копия нужна как эталон выдачи: набор полей, порядок и «без имени»
     * обязаны совпасть. Импорт {@code crypto} тот же — сравнение честное.
     */
    private List<ClinicianPatientDto> legacyListPatients(String query) {

        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        List<ClinicianPatientDto> patients = jdbc.query("""
                        SELECT a.id AS account_id,
                               l.patient_id,
                               u.name,
                               u.surname,
                               a.email,
                               stats.total,
                               stats.completed,
                               last_instance.last_activity,
                               last_version.title AS last_survey_title,
                               last_instance.status AS last_survey_status
                          FROM users.accounts a
                          JOIN users.account_patient_links l ON l.account_id = a.id
                          JOIN users.users u ON u.id = l.patient_id
                          LEFT JOIN LATERAL (
                                SELECT count(*) AS total,
                                       count(*) FILTER (WHERE i.status = 'completed') AS completed
                                  FROM surveys.survey_instances i
                                 WHERE i.user_id = l.patient_id
                          ) stats ON true
                          LEFT JOIN LATERAL (
                                SELECT coalesce(i.completed_at, i.started_at) AS last_activity,
                                       i.template_version_id,
                                       i.status
                                  FROM surveys.survey_instances i
                                 WHERE i.user_id = l.patient_id
                                 ORDER BY coalesce(i.completed_at, i.started_at) DESC NULLS LAST,
                                          i.id
                                 LIMIT 1
                          ) last_instance ON true
                          LEFT JOIN surveys.survey_template_versions last_version
                            ON last_version.id = last_instance.template_version_id
                         WHERE a.disabled_at IS NULL
                           AND EXISTS (SELECT 1 FROM users.account_roles r
                                        WHERE r.account_id = a.id
                                          AND r.role_code = 'patient')
                           AND NOT EXISTS (SELECT 1 FROM users.account_roles r
                                            WHERE r.account_id = a.id
                                              AND r.role_code IN ('clinician', 'survey_architect', 'admin'))
                         ORDER BY last_instance.last_activity DESC NULLS LAST, l.created_at
                        """,
                (rs, rowNum) -> {
                    String name = crypto.decryptOrNull(rs.getString("name"));
                    String surname = crypto.decryptOrNull(rs.getString("surname"));
                    String email = crypto.decryptOrNull(rs.getString("email"));
                    String displayName = ((name == null ? "" : name) + " "
                            + (surname == null ? "" : surname)).trim();

                    if (displayName.isEmpty()) {
                        displayName = email == null || email.isBlank() ? "Пациент" : email;
                    }

                    return new ClinicianPatientDto(
                            rs.getObject("patient_id", UUID.class),
                            rs.getObject("account_id", UUID.class),
                            displayName,
                            email,
                            rs.getInt("completed"),
                            rs.getInt("total"),
                            rs.getObject("last_activity", java.time.OffsetDateTime.class),
                            rs.getString("last_survey_title"),
                            rs.getString("last_survey_status"),
                            // Общий список: пары «врач + пациент» нет (миграция 31),
                            // поэтому addedAt в эталоне тоже null; acceptedAt
                            // (миграция 44) — тоже null по той же причине.
                            null,
                            null
                    );
                }
        );

        List<ClinicianPatientDto> filtered = new ArrayList<>();

        for (ClinicianPatientDto patient : patients) {
            String name = patient.displayName() == null ? "" : patient.displayName().toLowerCase(Locale.ROOT);
            String email = patient.email() == null ? "" : patient.email().toLowerCase(Locale.ROOT);

            if (needle.isEmpty() || name.contains(needle) || email.contains(needle)) {
                filtered.add(patient);
            }
        }

        filtered.sort(Comparator
                .comparing(ClinicianPatientDto::lastActivityAt,
                        Comparator.nullsLast(Comparator.<java.time.OffsetDateTime>reverseOrder()))
                .thenComparing(ClinicianPatientDto::displayName));

        return filtered;
    }

    /** Аккаунт, созданный тестом: удаляется через API. */
    private record Account(String accountId, UUID patientId, String token) {
    }

    private record Hashes(String nameHash, String surnameHash) {
    }
}
