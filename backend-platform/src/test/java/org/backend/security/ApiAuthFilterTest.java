package org.backend.security;

import org.backend.config.CorsOrigins;
import org.backend.service.ClinicianAccess;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Поведение фильтра до контроллера (аудит: на пустой БД запрос уходил
 * мимо {@code @RestControllerAdvice} в стандартную страницу ошибки Spring
 * и в тело попадал SQL).
 *
 * Правила: без токена — 401 и никакого похода в БД; недоступная БД при
 * проверке токена — 503 с общим текстом, без SQL и без стека в теле.
 * Ответы 401/503 уходят мимо Spring MVC, поэтому CORS-заголовки ставит
 * сам фильтр (аудит SEC-14): без них SPA видит сетевую ошибку.
 *
 * Отдельная группа тестов — префикс панели супер-администратора
 * (миграция 34): с действующим токеном без роли {@code superadmin} — 403
 * до контроллера, роль проверяется только на этом префиксе, а вход
 * ({@code /api/superadmin/login}) публичен.
 */
class ApiAuthFilterTest {

    private static final String SQL = "select s.account_id from users.sessions s where s.token_hash = ?";
    private static final String ORIGIN = "http://127.0.0.1:8765";
    private static final String SUPERADMIN_DENIED =
            "Нет доступа: панель супер-администратора доступна только роли superadmin";

    /**
     * Фильтр с подменённой проверкой роли: по умолчанию ни у кого нет
     * {@code superadmin}. Мок нужен, чтобы тест не ходил в БД за
     * {@code users.account_roles}.
     */
    private static ApiAuthFilter filterWith(TokenService tokenService) {
        return filterWith(tokenService, false);
    }

    private static ApiAuthFilter filterWith(TokenService tokenService, boolean superadmin) {
        ClinicianAccess access = mock(ClinicianAccess.class);
        when(access.hasRole(any(UUID.class), anyString())).thenReturn(superadmin);

        return new ApiAuthFilter(tokenService, new CorsOrigins(ORIGIN), false, access);
    }

    /** Сервис без сессии: токен не разрешается, в БД не ходим. */
    private static TokenService tokenServiceWithoutSession() {
        return new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                return Optional.empty();
            }
        };
    }

    /** Токен отсутствует: 401, ответ формирует сам фильтр. */
    @Test
    void withoutTokenAnswersUnauthorized() throws Exception {
        ApiAuthFilter filter = filterWith(new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                // Как и настоящий TokenService: null/пустой токен — сессии нет,
                // в БД не ходим (поэтому SQL в ответе появиться не может).
                return Optional.empty();
            }
        });

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Запрос без токена не должен доходить до контроллера");
        });

        assertEquals(401, response.getStatus());
        assertEquals("{\"error\":\"unauthorized\"}", response.getContentAsString());
    }

    /** 401 для разрешённого origin содержит CORS-заголовки (SEC-14). */
    @Test
    void unauthorizedIncludesCorsHeadersForAllowedOrigin() throws Exception {
        ApiAuthFilter filter = filterWith(tokenServiceWithoutSession());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        request.addHeader("Origin", ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Запрос без токена не должен доходить до контроллера");
        });

        assertEquals(401, response.getStatus());
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
        assertEquals("Origin", response.getHeader("Vary"));
    }

    /** Чужой origin CORS-заголовок не получает: список из CorsOrigins. */
    @Test
    void unauthorizedDoesNotEchoForeignOrigin() throws Exception {
        ApiAuthFilter filter = filterWith(tokenServiceWithoutSession());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        request.addHeader("Origin", "https://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Запрос без токена не должен доходить до контроллера");
        });

        assertEquals(401, response.getStatus());
        assertNull(response.getHeader("Access-Control-Allow-Origin"));
        assertNull(response.getHeader("Vary"));
    }

    /** БД недоступна при проверке токена: 503 и общий текст, без SQL. */
    @Test
    void databaseFailureAnswersServiceUnavailableWithoutSql() throws Exception {
        ApiAuthFilter filter = filterWith(new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                throw new DataAccessException("JDBC exception executing SQL [" + SQL + "]") {
                };
            }
        });

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        request.addHeader("Authorization", "Bearer test-token");
        request.addHeader("Origin", ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("При недоступной БД до контроллера доходить не должно");
        });

        assertEquals(503, response.getStatus());
        String body = response.getContentAsString();
        assertEquals("{\"error\":\"Сервис временно недоступен\"}", body);
        assertFalse(body.toLowerCase().contains("select "), body);
        assertFalse(body.contains("users.sessions"), body);
        // 503 тоже уходит мимо MVC — CORS ставит фильтр.
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
    }

    /** Действующий токен: фильтр пускает дальше и кладёт accountId в атрибуты. */
    @Test
    void validTokenPassesThrough() throws Exception {
        UUID accountId = UUID.randomUUID();
        ApiAuthFilter filter = filterWith(new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                return Optional.of(accountId);
            }
        });

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        request.addHeader("Authorization", "Bearer test-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
        assertEquals(200, response.getStatus());
        assertEquals(accountId, request.getAttribute("accountId"));
        assertEquals("test-token", request.getAttribute("token"));
    }

    /** Публичные пути (в т.ч. media, login и health-проба) не требуют токена. */
    @Test
    void publicPathsSkipTokenCheck() throws Exception {
        ApiAuthFilter filter = filterWith(new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                throw new AssertionError("Публичный путь не должен проверять токен");
            }
        });

        for (String path : new String[]{
                "/api/auth/login", "/api/auth/register", "/api/auth/registration-options",
                "/api/health", "/api/media/x", "/error",
                // Вход в панель супер-администратора: роль проверяет сервис до
                // выдачи токена, а токена у входящего ещё нет.
                "/api/superadmin/login"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean(false);

            filter.doFilterInternal(request, response, (req, res) -> called.set(true));

            assertTrue(called.get(), path);
        }
    }

    /**
     * Миграция 41: приём отчётов об ошибках публичен только методом POST.
     * Отчёт шлёт упавшее приложение, часто до входа, — требовать токен значит
     * не получить отчёт именно о падении на входе. Чтение (GET) остаётся под
     * токеном: проверка зависит от метода, а не только от пути.
     */
    @Test
    void telemetryProtectionDependsOnMethod() throws Exception {
        ApiAuthFilter filter = filterWith(tokenServiceWithoutSession());

        MockHttpServletRequest accepted =
                new MockHttpServletRequest("POST", "/api/telemetry/errors");
        MockHttpServletResponse acceptedResponse = new MockHttpServletResponse();
        AtomicBoolean postCalled = new AtomicBoolean(false);

        filter.doFilterInternal(accepted, acceptedResponse, (req, res) -> postCalled.set(true));

        assertTrue(postCalled.get(), "POST /api/telemetry/errors без токена проходит");

        MockHttpServletRequest read =
                new MockHttpServletRequest("GET", "/api/telemetry/errors");
        MockHttpServletResponse readResponse = new MockHttpServletResponse();
        AtomicBoolean getCalled = new AtomicBoolean(false);

        filter.doFilterInternal(read, readResponse, (req, res) -> getCalled.set(true));

        assertEquals(401, readResponse.getStatus(), "GET отчётов — под токеном");
        assertFalse(getCalled.get(), "GET /api/telemetry/errors без токена до контроллера не доходит");
    }

    // ── Панель супер-администратора (миграция 34) ───────────────────

    /**
     * Действующий токен без роли {@code superadmin} не доходит до панели:
     * 403 с понятным текстом и CORS-заголовком (ответ мимо MVC).
     */
    @Test
    void superadminPathWithoutRoleIs403() throws Exception {
        UUID accountId = UUID.randomUUID();
        ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), false);

        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/superadmin/users");
        request.addHeader("Authorization", "Bearer test-token");
        request.addHeader("Origin", ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Без роли superadmin запрос до панели доходить не должен");
        });

        assertEquals(403, response.getStatus());
        assertEquals(
                "{\"error\":\"" + SUPERADMIN_DENIED + "\"}",
                response.getContentAsString()
        );
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
    }

    /** Роль есть — фильтр пускает дальше (права проверяют сервис и контроллер). */
    @Test
    void superadminPathWithRolePassesThrough() throws Exception {
        UUID accountId = UUID.randomUUID();
        ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), true);

        MockHttpServletRequest request =
                new MockHttpServletRequest("DELETE", "/api/superadmin/users/" + UUID.randomUUID());
        request.addHeader("Authorization", "Bearer test-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
        assertEquals(accountId, request.getAttribute("accountId"));
    }

    /**
     * Остальной API роль {@code superadmin} не проверяет: пациент с
     * действующим токеном проходит фильтр как раньше (регрессия «не
     * сломать остальной API»).
     */
    @Test
    void otherApiDoesNotCheckSuperadminRole() throws Exception {
        UUID accountId = UUID.randomUUID();
        ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        request.addHeader("Authorization", "Bearer test-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
    }

    // ── Нормализация пути (аудит P1-1) ──────────────────────────────

    /**
     * Сырой {@code getRequestURI()} расходится с путём, который
     * маршрутизирует Spring MVC: {@code ;}-параметр сегмента, повторные
     * слэши и percent-эскейп {@code %2e}. Раньше такой запрос без роли
     * проходил фильтр и доходил до панели. Теперь все варианты — 403 ещё
     * до контроллера.
     */
    @Test
    void superadminPathWithRawUriVariantsIs403() throws Exception {
        UUID accountId = UUID.randomUUID();

        for (String path : new String[]{
                "/api/superadmin;x/users",
                "//api//superadmin/users",
                "/api/superadmin/%2e/users",
                "/api/%2e%2e/api/superadmin/users"
        }) {
            ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), false);

            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.addHeader("Authorization", "Bearer test-token");
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean(false);

            filter.doFilterInternal(request, response, (req, res) -> called.set(true));

            assertEquals(403, response.getStatus(), path);
            assertFalse(called.get(), "Без роли superadmin запрос не должен доходить до панели: " + path);
        }
    }

    /** Роль есть — нормализованный путь панели по-прежнему пускает дальше. */
    @Test
    void superadminPathWithRawUriVariantsPassesWithRole() throws Exception {
        UUID accountId = UUID.randomUUID();

        ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), true);

        MockHttpServletRequest request =
                new MockHttpServletRequest("DELETE", "/api/superadmin;x/users/" + UUID.randomUUID());
        request.addHeader("Authorization", "Bearer test-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
        assertEquals(accountId, request.getAttribute("accountId"));
    }

    /**
     * Нормализация не задевает остальной API: путь не панели (в том числе
     * похожий по префиксу и с параметром сегмента) роль не проверяет.
     */
    @Test
    void pathNormalizationDoesNotGateOtherApi() throws Exception {
        UUID accountId = UUID.randomUUID();
        ApiAuthFilter filter = filterWith(tokenServiceFor(accountId), false);

        for (String path : new String[]{
                "/api/surveys;x",
                "//api//clinician//patients",
                "/api/superadminx/users",
                "/api/superadmin-not/users"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            request.addHeader("Authorization", "Bearer test-token");
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean(false);

            filter.doFilterInternal(request, response, (req, res) -> called.set(true));

            assertTrue(called.get(), path);
        }
    }

    /** Публичный вход с параметром сегмента остаётся публичным (его маршрутизирует MVC). */
    @Test
    void publicLoginPathWithPathParameterSkipsTokenCheck() throws Exception {
        ApiAuthFilter filter = filterWith(new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                throw new AssertionError("Публичный путь не должен проверять токен");
            }
        });

        for (String path : new String[]{
                "/api/auth/login;jsessionid=abc",
                "//api//auth//login"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean(false);

            filter.doFilterInternal(request, response, (req, res) -> called.set(true));

            assertTrue(called.get(), path);
        }
    }

    /**
     * БД недоступна при проверке роли панели: 503 с общим текстом, как и
     * при сбое проверки токена — «не знаю прав» не равно «права есть».
     */
    @Test
    void superadminRoleCheckWithDatabaseFailureIs503() throws Exception {
        UUID accountId = UUID.randomUUID();
        ClinicianAccess access = mock(ClinicianAccess.class);
        when(access.hasRole(any(UUID.class), anyString()))
                .thenThrow(new DataAccessException("JDBC exception executing SQL [" + SQL + "]") {
                });

        ApiAuthFilter filter = new ApiAuthFilter(
                tokenServiceFor(accountId), new CorsOrigins(ORIGIN), false, access);

        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/superadmin/audit");
        request.addHeader("Authorization", "Bearer test-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("При недоступной БД до панели доходить не должно");
        });

        assertEquals(503, response.getStatus());
        assertFalse(response.getContentAsString().toLowerCase().contains("select "));
    }

    /** Токен, за которым стоит указанный аккаунт. */
    private static TokenService tokenServiceFor(UUID accountId) {
        return new TokenService(null, 30) {
            @Override
            public Optional<UUID> resolveAccount(String token) {
                return Optional.of(accountId);
            }
        };
    }
}
