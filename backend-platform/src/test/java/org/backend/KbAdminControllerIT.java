package org.backend;

import org.backend.security.CryptoService;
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

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Характеризационный интеграционный тест серверного цикла проверки документов
 * ({@code /api/admin/kb}, {@code KbAdminController}).
 *
 * <h2>Почему аккаунты заводятся SQL, а не через API</h2>
 *
 * Вход и регистрация идут через {@code RateLimitFilter} (квота по адресу на
 * всё окно), и все IT-классы делят один Spring-контекст и один
 * {@code RateLimitService}. Регистрировать аккаунты через HTTP на каждый тест —
 * значит жечь общую квоту и ронять соседние IT (429). Поэтому аккаунт создаётся
 * прямым INSERT в {@code users.accounts} (email шифруется через
 * {@link CryptoService}), а токен — {@link TokenService#issue}, который пишет
 * строку в {@code users.sessions} и возвращает Bearer-токен. HTTP-вызовы
 * {@code /api/admin/kb/**} лимитом не ограничены.
 *
 * <h2>Что сеется</h2>
 *
 * Два аккаунта один раз на класс: администратор (роль {@code admin}) и обычный
 * аккаунт (без роли). Документы и шаблон опроса создаются заново на каждый тест
 * прямым INSERT: один документ {@code not_checked}, второй {@code permitted}.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>администратор видит оба документа списком и карточку с чанками;</li>
 *   <li>{@code approve} меняет {@code not_checked → permitted};</li>
 *   <li>{@code reject} меняет {@code permitted → restricted};</li>
 *   <li>аккаунт без роли {@code admin} получает 403;</li>
 *   <li>{@code stats} возвращает корректные счётчики.</li>
 * </ul>
 *
 * База — только {@code healthdiary_test}; тест убирает за собой.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class KbAdminControllerIT {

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

    private UUID adminAccountId;
    private String adminToken;

    private UUID nonAdminAccountId;
    private String nonAdminToken;

    private UUID templateId;
    private UUID notCheckedDocumentId;
    private UUID permittedDocumentId;

    @BeforeAll
    void seedAccounts() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Формат под тест: тестовая база может быть поднята без строк kb_file_formats
        // (таблица создаётся снимком пустой, строки кладёт только reference_data).
        jdbc.update("""
                        INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note)
                        VALUES ('it_kb_admin', 'text/plain', 'ИТ KB admin', 5, 'text', 'для KbAdminControllerIT')
                        ON CONFLICT DO NOTHING
                        """);

        // Уборка возможных остатков предыдущего неудачного прогона.
        sweep("DELETE FROM helper.kb_documents WHERE extension = 'it_kb_admin'");
        sweep("DELETE FROM surveys.survey_templates WHERE title = 'ИТ Админ KB'");

        adminAccountId = createAccount("it_kb_admin_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru");
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) VALUES (?, 'admin')", adminAccountId);
        adminToken = tokenService.issue(adminAccountId);

        nonAdminAccountId = createAccount("it_kb_user_" + UUID.randomUUID().toString().substring(0, 8) + "@test.ru");
        nonAdminToken = tokenService.issue(nonAdminAccountId);
    }

    @BeforeEach
    void seedDocuments() {
        templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code, created_by_account_id)
                        VALUES ('ИТ Админ KB', 'other', 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                adminAccountId
        );

        notCheckedDocumentId = insertDocument("ИТ документ не проверен", "not_checked", "uploaded");
        permittedDocumentId = insertDocument("ИТ документ разрешён", "permitted", "chunked");
    }

    @AfterEach
    void cleanupDocuments() {
        sweep("DELETE FROM helper.kb_documents WHERE id = ?", notCheckedDocumentId);
        sweep("DELETE FROM helper.kb_documents WHERE id = ?", permittedDocumentId);
        sweep("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
    }

    @AfterAll
    void cleanupAccounts() {
        sweepAccount(adminAccountId);
        sweepAccount(nonAdminAccountId);
        sweep("DELETE FROM helper.kb_file_formats WHERE extension = 'it_kb_admin'");
    }

    /** Администратор видит оба документа (по всем опросам), включая карточку с чанками. */
    @Test
    void adminListsAllDocumentsAndOpensDetailWithChunks() {
        ResponseEntity<List> list = adminGetList("/api/admin/kb/documents", adminToken);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) list.getBody()).hasSize(2);

        Map<String, Object> notChecked = findByStatus(list.getBody(), "not_checked");
        assertThat(notChecked.get("title")).isEqualTo("ИТ документ не проверен");
        assertThat(notChecked.get("fileName")).isEqualTo("not-checked.txt");
        assertThat(notChecked.get("rightsStatus")).isEqualTo("not_checked");
        assertThat(notChecked.get("status")).isEqualTo("uploaded");

        ResponseEntity<Map> detail = adminGet("/api/admin/kb/documents/" + notChecked.get("id"), adminToken);
        assertThat(detail.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detail.getBody()).containsKey("document");
        assertThat(detail.getBody()).containsKey("chunks");
        assertThat((List<?>) detail.getBody().get("chunks")).hasSize(2);
    }

    /** {@code approve} переводит {@code not_checked → permitted} и пишет в БД. */
    @Test
    void approveMovesNotCheckedToPermitted() {
        ResponseEntity<Map> approve = adminPost(
                "/api/admin/kb/documents/" + notCheckedDocumentId + "/approve", null, adminToken
        );

        assertThat(approve.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approve.getBody().get("rightsStatus")).isEqualTo("permitted");
        assertThat(count("SELECT count(*) FROM helper.kb_documents WHERE id = ? AND rights_status = 'permitted'",
                notCheckedDocumentId)).isEqualTo(1);
    }

    /** {@code reject} переводит {@code permitted → restricted} и пишет в БД. */
    @Test
    void rejectMovesPermittedToRestricted() {
        ResponseEntity<Map> reject = adminPost(
                "/api/admin/kb/documents/" + permittedDocumentId + "/reject",
                Map.of("reason", "ИТ: права не подтверждены"),
                adminToken
        );

        assertThat(reject.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reject.getBody().get("rightsStatus")).isEqualTo("restricted");
        assertThat(count("SELECT count(*) FROM helper.kb_documents WHERE id = ? AND rights_status = 'restricted'",
                permittedDocumentId)).isEqualTo(1);
    }

    /** Аккаунт без роли {@code admin} получает 403 и до сервиса не доходит. */
    @Test
    void nonAdminGetsForbidden() {
        assertThat(adminGet("/api/admin/kb/documents", nonAdminToken).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adminGet("/api/admin/kb/stats", nonAdminToken).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adminPost("/api/admin/kb/documents/" + notCheckedDocumentId + "/approve", null, nonAdminToken)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    /** Несуществующий документ — 404 «Документ не найден». */
    @Test
    void unknownDocumentIs404() {
        UUID missing = UUID.randomUUID();
        assertThat(adminGet("/api/admin/kb/documents/" + missing, adminToken).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    /** {@code stats} считает всего и разбивки по правам и статусу. */
    @Test
    void statsAreCorrect() {
        ResponseEntity<Map> stats = adminGet("/api/admin/kb/stats", adminToken);

        assertThat(stats.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stats.getBody().get("total")).isEqualTo(2);
        assertThat(stats.getBody().get("notChecked")).isEqualTo(1);
        assertThat(stats.getBody().get("permitted")).isEqualTo(1);
        assertThat(stats.getBody().get("restricted")).isEqualTo(0);
        assertThat(stats.getBody().get("uploaded")).isEqualTo(1);
        assertThat(stats.getBody().get("chunked")).isEqualTo(1);
        assertThat(stats.getBody().get("archived")).isEqualTo(0);
    }

    // ── Подготовка данных ───────────────────────────────────────────

    /** Аккаунт без HTTP: email шифруется тем же CryptoService, что у регистрации. */
    private UUID createAccount(String email) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email, email_hash, created_at)
                        VALUES (?, 'local', ?, ?, ?, now())
                        """,
                id,
                id.toString(),
                crypto.encrypt(email),
                crypto.emailHash(email)
        );
        return id;
    }

    private UUID insertDocument(String title, String rightsStatus, String status) {
        String storageKey = "it-admin-kb-" + rightsStatus + ".txt";
        String fileName = ("not_checked".equals(rightsStatus) ? "not-checked" : "permitted") + ".txt";

        UUID documentId = jdbc.queryForObject("""
                        INSERT INTO helper.kb_documents
                            (survey_template_id, title, file_name, mime_type, extension,
                             size_bytes, storage_key, sha256, rights_status, status,
                             page_count, chunk_count, token_count, uploaded_by)
                        VALUES (?, ?, ?, 'text/plain', 'it_kb_admin', 12, ?,
                                encode(sha256(?::bytea), 'hex'), ?, ?, 1, 2, 8, ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title,
                fileName,
                storageKey,
                storageKey,
                rightsStatus,
                status,
                adminAccountId
        );

        for (int i = 1; i <= 2; i++) {
            jdbc.update("""
                            INSERT INTO helper.kb_chunks (doc_id, ordinal, heading_path, page, text, token_count)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """,
                    documentId,
                    i,
                    "Раздел " + i,
                    i,
                    "Текст чанка " + i + " для «" + title + "»",
                    4
            );
        }

        return documentId;
    }

    // ── HTTP-мелочи ─────────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    private ResponseEntity<Map> adminGet(String path, String token) {
        return rest.exchange(base() + path, HttpMethod.GET, entity(token, null), Map.class);
    }

    private ResponseEntity<List> adminGetList(String path, String token) {
        return rest.exchange(base() + path, HttpMethod.GET, entity(token, null), List.class);
    }

    private ResponseEntity<Map> adminPost(String path, Map<?, ?> body, String token) {
        return rest.exchange(base() + path, HttpMethod.POST, entity(token, body), Map.class);
    }

    private HttpEntity<?> entity(String token, Map<?, ?> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        if (body != null) {
            headers.set("Content-Type", "application/json;charset=UTF-8");
        }
        return new HttpEntity<>(body, headers);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> findByStatus(List<?> body, String rightsStatus) {
        return (Map<String, Object>) body.stream()
                .filter(item -> item instanceof Map && rightsStatus.equals(((Map<?, ?>) item).get("rightsStatus")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Не найден документ со статусом " + rightsStatus));
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private void sweepAccount(UUID accountId) {
        sweep("DELETE FROM users.sessions WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
        sweep("DELETE FROM users.accounts WHERE id = ?", accountId);
    }

    private void sweep(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (RuntimeException ignored) {
            // Остатки, уже снятые каскадом/предыдущим оператором.
        }
    }
}
