package org.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.security.CryptoService;
import org.backend.security.RateLimitService;
import org.backend.security.TokenService;
import org.backend.service.TelemetrySanitizer;
import org.backend.service.TelemetryService;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Приём анонимных отчётов об ошибках мобильного приложения (миграция 41) на
 * живой базе {@code healthdiary_test}.
 *
 * <h2>Что проверяется</h2>
 * <ul>
 *   <li>{@code POST /api/telemetry/errors} без токена сохраняет строку в
 *       {@code ops.telemetry_errors} и отвечает 202 с идентификатором;</li>
 *   <li>PII вычищена до записи: email и токен из {@code message}/{@code stack}
 *       замаскированы, длина полей и число крошек ограничены, адрес клиента
 *       лежит только хэшем (и одинаков у двух отчётов с одного адреса);</li>
 *   <li>битый JSON, неизвестный {@code kind} и тело больше 64 КБ — 400, строка
 *       при этом не создаётся;</li>
 *   <li>21-й отчёт за минуту с одного адреса — 429 (правило
 *       {@code RateLimitFilter} для {@code /api/telemetry/**});</li>
 *   <li>чтение {@code GET /api/telemetry/errors} — только роль
 *       {@code superadmin}: без токена 401, обычному аккаунту 403,
 *       супер-администратору 200 с фильтром по {@code kind}.</li>
 * </ul>
 *
 * <h2>Почему аккаунты заводятся SQL, а не через API</h2>
 *
 * Регистрация и вход идут через {@code RateLimitFilter}, а все IT-классы делят
 * один Spring-контекст и один {@code RateLimitService}. Поэтому аккаунты
 * создаются прямым INSERT (email шифруется тем же {@link CryptoService}, токен
 * выдаёт {@link TokenService#issue}), а счётчики лимитов сбрасываются до и
 * после каждого теста — как в {@code SuperAdminIT}.
 *
 * <h2>База</h2>
 *
 * Только {@code healthdiary_test} (профиль {@code test}): тест пишет строки в
 * {@code ops.telemetry_errors} и отказывается работать с адресом,
 * оканчивающимся на {@code /DB}. За собой убирает: отчёты с меткой
 * {@code it-telemetry-} и созданные аккаунты.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TelemetryErrorsIT {

    /** Метка тестовых отчётов: по ней чистится таблица после прогона. */
    private static final String CLIENT_MARKER = "it-telemetry-";

    private static final String PATH = "/api/telemetry/errors";

    private static final OffsetDateTime OCCURRED_AT =
            OffsetDateTime.of(2026, 11, 22, 12, 0, 0, 0, ZoneOffset.UTC);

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

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${app.telemetry.ip-hash-salt}")
    private String ipHashSalt;

    /** Супер-администратор: читает ленту отчётов. */
    private UUID adminId;
    private String adminToken;

    /** Обычный пациент: на чтении получает 403. */
    private UUID plainId;
    private String plainToken;

    /** Идентификаторы отчётов, принятых в тесте: убираются после каждого. */
    private final List<UUID> createdReports = new ArrayList<>();

    @BeforeAll
    void seedAccounts() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(
                new org.springframework.http.client.JdkClientHttpRequestFactory());

        adminId = createAccount("it_telemetry_admin");
        addRole(adminId, "superadmin");
        adminToken = tokenService.issue(adminId);

        plainId = createAccount("it_telemetry_plain");
        plainToken = tokenService.issue(plainId);
    }

    /** Квоты лимитов живут в памяти процесса и общие для всех IT-классов. */
    @BeforeEach
    void resetRateLimits() {
        clearRateLimits();
    }

    @AfterEach
    void cleanup() {
        clearRateLimits();

        for (UUID id : createdReports) {
            jdbc.update("DELETE FROM ops.telemetry_errors WHERE id = ?", id);
        }
        createdReports.clear();

        jdbc.update("DELETE FROM ops.telemetry_errors WHERE client_hash LIKE ?",
                CLIENT_MARKER + "%");
    }

    @AfterAll
    void cleanupAccounts() {
        sweep("DELETE FROM ops.telemetry_errors WHERE client_hash LIKE ?", CLIENT_MARKER + "%");

        for (UUID accountId : new UUID[]{adminId, plainId}) {
            sweep("DELETE FROM users.sessions WHERE account_id = ?", accountId);
            sweep("DELETE FROM users.credentials WHERE account_id = ?", accountId);
            sweep("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
            sweep("DELETE FROM users.accounts WHERE id = ?", accountId);
        }
    }

    // ── Приём ───────────────────────────────────────────────────────

    /**
     * Отчёт принят: 202, идентификатор, строка в БД. PII вычищена, адрес
     * клиента — только хэшем.
     */
    @Test
    void acceptedReportIsStoredWithMaskedPiiAndHashedIp() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();

        Map<String, Object> body = reportBody(clientId, "crash");
        body.put("message", "Падение при входе: user@example.test");
        body.put("stack", "POST /api/auth/login Authorization: Bearer abcdef1234567890 "
                + "token=secretvalue123");
        body.put("breadcrumbs", List.of(
                breadcrumb("screen:home", "tap token=secretvalue123")
        ));

        ResponseEntity<Map> response = post(body);

        assertThat(response.getStatusCode()).as("приём отчёта: %s", response.getBody())
                .isEqualTo(HttpStatus.ACCEPTED);

        UUID id = UUID.fromString(String.valueOf(response.getBody().get("id")));
        createdReports.add(id);

        Map<String, Object> row = rowOf(id);

        assertThat(row.get("kind")).isEqualTo("crash");
        assertThat(row.get("client_hash")).isEqualTo(clientId);
        assertThat(row.get("app_version")).isEqualTo("1.27");
        assertThat(row.get("version_code")).isEqualTo(28);
        assertThat(row.get("platform")).isEqualTo("android");

        String message = (String) row.get("message");
        assertThat(message).contains("[email]");
        assertThat(message).doesNotContain("user@example.test");

        String stack = (String) row.get("stack");
        assertThat(stack).contains("[token]");
        assertThat(stack).doesNotContain("secretvalue123");
        assertThat(stack).doesNotContain("abcdef1234567890");

        String ipHash = (String) row.get("ip_hash");
        assertThat(ipHash).as("адрес клиента хранится только хэшем").matches("[0-9a-f]{64}");
        assertThat(ipHash).isNotEqualTo("127.0.0.1");
        // Адрес TCP-соединения в тесте — localhost, но какая именно форма
        // (IPv4 или IPv6) зависит от машины; важно, что хэш посчитан от адреса.
        assertThat(ipHash).isIn(
                TelemetryService.ipHash("127.0.0.1", ipHashSalt),
                TelemetryService.ipHash("::1", ipHashSalt),
                TelemetryService.ipHash("0:0:0:0:0:0:0:1", ipHashSalt)
        );

        JsonNode breadcrumbs = readJson((String) row.get("breadcrumbs"));
        assertThat(breadcrumbs).hasSize(1);
        assertThat(breadcrumbs.get(0).path("name").asText()).isEqualTo("screen:home");
        assertThat(breadcrumbs.get(0).path("detail").asText()).contains("[token]");
        assertThat(breadcrumbs.get(0).path("at").asText()).isEqualTo(OCCURRED_AT.toString());

        // Время события не переписано сервером.
        assertThat(count("SELECT count(*) FROM ops.telemetry_errors "
                + "WHERE id = ? AND occurred_at = '2026-11-22T12:00:00Z'::timestamptz", id))
                .isEqualTo(1);
    }

    /** Длина {@code message} и {@code stack} ограничена уже при записи. */
    @Test
    void longMessageAndStackAreTruncated() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();

        Map<String, Object> body = reportBody(clientId, "crash");
        body.put("message", "m".repeat(4000));
        body.put("stack", "s".repeat(20_000));

        ResponseEntity<Map> response = post(body);
        assertThat(response.getStatusCode()).as("тело: %s", response.getBody())
                .isEqualTo(HttpStatus.ACCEPTED);

        UUID id = UUID.fromString(String.valueOf(response.getBody().get("id")));
        createdReports.add(id);

        Map<String, Object> row = rowOf(id);

        assertThat(((String) row.get("message")).length())
                .isEqualTo(TelemetrySanitizer.MAX_MESSAGE_CHARS);
        assertThat(((String) row.get("message")).length()).isEqualTo(2048);
        assertThat(((String) row.get("stack")).length())
                .isEqualTo(TelemetrySanitizer.MAX_STACK_CHARS);
        assertThat(((String) row.get("stack")).length()).isEqualTo(16_384);
    }

    /** Крошек не больше 100, и каждая запись обрезана до 200 символов. */
    @Test
    void breadcrumbsAreLimitedAndTruncated() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();

        List<Map<String, Object>> breadcrumbs = new ArrayList<>();
        for (int i = 0; i < 110; i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("at", OCCURRED_AT.toString());
            item.put("name", "screen:" + i + "-" + "n".repeat(300));
            item.put("detail", null);
            breadcrumbs.add(item);
        }

        Map<String, Object> body = reportBody(clientId, "anr");
        body.put("breadcrumbs", breadcrumbs);

        ResponseEntity<Map> response = post(body);
        assertThat(response.getStatusCode()).as("тело: %s", response.getBody())
                .isEqualTo(HttpStatus.ACCEPTED);

        UUID id = UUID.fromString(String.valueOf(response.getBody().get("id")));
        createdReports.add(id);

        Map<String, Object> row = rowOf(id);

        try {
            JsonNode stored = objectMapper.readTree((String) row.get("breadcrumbs"));
            assertThat(stored).hasSize(TelemetrySanitizer.MAX_BREADCRUMBS);
            assertThat(stored).hasSize(100);
            assertThat(stored.get(0).path("name").asText().length())
                    .isEqualTo(TelemetrySanitizer.MAX_BREADCRUMB_CHARS);
            assertThat(stored.get(0).path("detail").isNull()).isTrue();
        } catch (Exception e) {
            throw new AssertionError("breadcrumbs не разобраны: " + row.get("breadcrumbs"), e);
        }
    }

    /** Неизвестный {@code kind} — 400, строка не создаётся. */
    @Test
    void unknownKindIsRejectedAndNothingIsStored() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();

        Map<String, Object> body = reportBody(clientId, "fatal");

        ResponseEntity<Map> response = post(body);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(response.getBody().get("error"))).contains("crash");
        assertThat(count("SELECT count(*) FROM ops.telemetry_errors WHERE client_hash = ?", clientId))
                .isZero();
    }

    /** Пустой JSON: {@code kind} обязателен — 400. */
    @Test
    void emptyJsonIsRejected() {
        ResponseEntity<Map> response = post(Map.of());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(response.getBody().get("error"))).contains("kind");
    }

    /** Битый JSON — 400 «Некорректный JSON», а не 500. */
    @Test
    void brokenJsonIsRejected() {
        ResponseEntity<Map> response = postRaw("{\"kind\":\"crash\",");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(response.getBody().get("error"))).contains("JSON");
    }

    /** Тело больше 64 КБ — 400 (контракт) и строка не создаётся. */
    @Test
    void oversizedBodyIsRejectedWith400() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();

        Map<String, Object> body = reportBody(clientId, "log");
        body.put("message", "m".repeat(70 * 1024));

        ResponseEntity<Map> response = post(body);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(String.valueOf(response.getBody().get("error"))).contains("64 КБ");
        assertThat(count("SELECT count(*) FROM ops.telemetry_errors WHERE client_hash = ?", clientId))
                .isZero();
    }

    /** 21-й отчёт за минуту с одного адреса — 429 и Retry-After. */
    @Test
    void twentyFirstReportPerMinuteIsRejectedWith429() {
        for (int report = 1; report <= 20; report++) {
            ResponseEntity<Map> accepted = post(reportBody(
                    CLIENT_MARKER + "limit-" + report, "log"));
            assertThat(accepted.getStatusCode())
                    .as("отчёт %d", report)
                    .isEqualTo(HttpStatus.ACCEPTED);
            createdReports.add(UUID.fromString(String.valueOf(accepted.getBody().get("id"))));
        }

        ResponseEntity<Map> rejected = post(reportBody(CLIENT_MARKER + "limit-21", "log"));

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(rejected.getHeaders().getFirst("Retry-After")).isEqualTo("60");
        assertThat(String.valueOf(rejected.getBody().get("error")))
                .contains("Слишком много попыток");
    }

    // ── Чтение ──────────────────────────────────────────────────────

    /** Без токена — 401, обычному аккаунту — 403, супер-администратору — 200. */
    @Test
    void readRequiresSuperadminRole() {
        String clientId = CLIENT_MARKER + UUID.randomUUID();
        ResponseEntity<Map> accepted = post(reportBody(clientId, "crash"));
        createdReports.add(UUID.fromString(String.valueOf(accepted.getBody().get("id"))));

        assertThat(status(PATH, null)).isEqualTo(HttpStatus.UNAUTHORIZED);

        assertThat(status(PATH, plainToken)).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<List> list = get(PATH, adminToken);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody()).isNotEmpty();

        Map<String, Object> first = (Map<String, Object>) list.getBody().get(0);
        assertThat(first).containsKeys("id", "receivedAt", "kind", "message", "ipHash");
        assertThat(String.valueOf(first.get("kind"))).isIn("crash", "error", "anr", "log");
    }

    /** Фильтр по виду работает, неизвестный вид — 400, большие limit урезаются. */
    @Test
    void readFiltersByKindAndValidatesParameters() {
        String crashClient = CLIENT_MARKER + "crash-" + UUID.randomUUID();
        String anrClient = CLIENT_MARKER + "anr-" + UUID.randomUUID();

        createdReports.add(UUID.fromString(String.valueOf(
                post(reportBody(crashClient, "crash")).getBody().get("id"))));
        createdReports.add(UUID.fromString(String.valueOf(
                post(reportBody(anrClient, "anr")).getBody().get("id"))));

        ResponseEntity<List> crashes = get(PATH + "?kind=crash&limit=200", adminToken);
        assertThat(crashes.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<String> kinds = new ArrayList<>();
        List<String> clients = new ArrayList<>();
        for (Object item : crashes.getBody()) {
            Map<?, ?> row = (Map<?, ?>) item;
            kinds.add(String.valueOf(row.get("kind")));
            clients.add(String.valueOf(row.get("clientHash")));
        }

        assertThat(kinds).containsOnly("crash");
        assertThat(clients).contains(crashClient).doesNotContain(anrClient);

        assertThat(status(PATH + "?kind=fatal", adminToken))
                .isEqualTo(HttpStatus.BAD_REQUEST);

        // limit=0 → значение по умолчанию, limit=10000 → потолок 200: оба ответа 200.
        assertThat(status(PATH + "?limit=0", adminToken)).isEqualTo(HttpStatus.OK);
        assertThat(status(PATH + "?limit=10000", adminToken)).isEqualTo(HttpStatus.OK);
    }

    // ── Фикстуры ────────────────────────────────────────────────────

    /** Тело валидного отчёта: тест меняет только то поле, которое проверяет. */
    private static Map<String, Object> reportBody(String clientId, String kind) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", clientId);
        body.put("appVersion", "1.27");
        body.put("versionCode", 28);
        body.put("platform", "android");
        body.put("osVersion", "13");
        body.put("device", "HUAWEI nova 11");
        body.put("kind", kind);
        body.put("errorType", "java.lang.NullPointerException");
        body.put("message", "Тестовое падение");
        body.put("stack", "java.lang.NullPointerException\n\tat HomeScreen.kt:42");
        body.put("occurredAt", OCCURRED_AT.toString());
        body.put("breadcrumbs", List.of());
        return body;
    }

    private String base() {
        return "http://localhost:" + port;
    }

    /** Одна запись {@code breadcrumbs}: время, имя события и подробность. */
    private static Map<String, Object> breadcrumb(String name, String detail) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("at", OCCURRED_AT.toString());
        item.put("name", name);
        item.put("detail", detail);
        return item;
    }

    /** POST JSON: тело — Map (RestTemplate сериализует Jackson'ом). */
    private ResponseEntity<Map> post(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        return rest.exchange(
                base() + PATH,
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                Map.class
        );
    }

    /** POST сырой строкой: нужно для битого JSON. */
    private ResponseEntity<Map> postRaw(String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        return rest.exchange(
                base() + PATH,
                HttpMethod.POST,
                new HttpEntity<>(body, headers),
                Map.class
        );
    }

    private ResponseEntity<List> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();

        if (token != null) {
            headers.setBearerAuth(token);
        }

        return rest.exchange(
                base() + path,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                List.class
        );
    }

    /**
     * Только статус ответа: тело может быть и массивом (200), и объектом
     * {@code {"error":…}} (401/403/400), поэтому разбор отключён — строкой.
     */
    private HttpStatus status(String path, String token) {
        HttpHeaders headers = new HttpHeaders();

        if (token != null) {
            headers.setBearerAuth(token);
        }

        return HttpStatus.valueOf(rest.exchange(
                base() + path,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class
        ).getStatusCode().value());
    }

    private UUID createAccount(String prefix) {
        UUID accountId = UUID.randomUUID();
        String email = prefix + "_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru";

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

        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) VALUES (?, 'patient')",
                accountId);

        return accountId;
    }

    private void addRole(UUID accountId, String roleCode) {
        jdbc.update("INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", accountId, roleCode);
    }

    /** Одна строка телеметрии в виде карты: имя колонки → значение. */
    private Map<String, Object> rowOf(UUID id) {
        return jdbc.queryForMap("""
                        SELECT kind, client_hash, app_version, version_code, platform,
                               message, stack, ip_hash, breadcrumbs::text AS breadcrumbs,
                               occurred_at
                          FROM ops.telemetry_errors
                         WHERE id = ?
                        """,
                id
        );
    }

    /** Разбор JSON из БД: сбой разбора — провал теста, а не молчаливый null. */
    private JsonNode readJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new AssertionError("JSON не разобран: " + json, e);
        }
    }

    /** Счётчики лимитов: тот же приём, что в SuperAdminIT. */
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

    private void sweep(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (RuntimeException ignored) {
            // Остатки, которые уже сняты каскадом или предыдущим оператором.
        }
    }
}
