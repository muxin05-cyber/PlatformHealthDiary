package org.backend.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Фильтр лимита попыток (аудит F-06, SEC-02, SEC-16, P1-4, P2-2 + развёртывание
 * за обратным прокси).
 *
 * Три группы проверок:
 * <ul>
 *   <li>выбор адреса клиента для ключа — чистая функция, Spring не нужен;</li>
 *   <li>учёт попыток: по умолчанию квоту тратит только 4xx (успех,
 *       редирект, 5xx и исключение из цепочки возвращают попытку);
 *       регистрация, Советчик и лимиты потока (поиск, конструктор, база
 *       знаний, назначение) считают все попытки, а вход дополнительно
 *       ограничен жёстким пределом 30 всех попыток за окно;</li>
 *   <li>ключ лимита: вход и регистрация — адрес + email из тела (один
 *       атакующий не блокирует организацию за NAT, аудит P2-2), остальные
 *       пути — accountId из токена + шаблон пути.</li>
 * </ul>
 * Часы фиксированные: окно в тесте не идёт, поэтому Retry-After
 * проверяется точно (300 секунд на 5-минутном окне, 60 — на минутном).
 */
class RateLimitFilterTest {

    private static final String REMOTE = "198.51.100.7";
    private static final String FORWARDED = "203.0.113.9, 10.0.0.1, 10.0.0.2";
    private static final String LOGIN = "/api/auth/login";
    private static final String REGISTER = "/api/auth/register";
    private static final String REDEEM = "/api/surveys/redeem";
    private static final String ADVICE = "/api/helper/advice";
    private static final String SEARCH = "/api/surveys/search";
    private static final String PASSWORD = "/api/auth/password";
    private static final String KB_UPLOAD = "/api/kb/documents";
    private static final String CONSTRUCTOR = "/api/constructor/surveys";
    private static final String CLINICIAN_REDEEM = "/api/clinician/surveys/redeem-code";
    private static final String ASSIGN = "/api/clinician/patients/"
            + "22222222-2222-2222-2222-222222222222/assign";
    private static final String TELEMETRY = "/api/telemetry/errors";
    private static final String ORIGIN = "http://127.0.0.1:8765";

    /** Без доверия заголовку X-Forwarded-For игнорируется целиком. */
    @Test
    void withoutTrustForwardedForIsIgnored() {
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, FORWARDED, false));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "203.0.113.9", false));
    }

    /** С доверием берётся первый адрес: прокси перезаписывает заголовок. */
    @Test
    void withTrustTakesFirstForwardedAddress() {
        assertEquals("203.0.113.9", RateLimitFilter.rateLimitKey(REMOTE, FORWARDED, true));
        assertEquals("203.0.113.9", RateLimitFilter.rateLimitKey(REMOTE, "  203.0.113.9  ", true));
        assertEquals(
                "2001:db8::1",
                RateLimitFilter.rateLimitKey(REMOTE, "2001:db8::1, 10.0.0.1", true)
        );
    }

    /** Пустой или битый заголовок — снова remoteAddr, а не мусорный ключ. */
    @Test
    void blankOrBrokenForwardedForFallsBackToRemoteAddr() {
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, null, true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "", true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "   ", true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, ", 203.0.113.9", true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "unknown", true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "не-ip, 203.0.113.9", true));
        assertEquals(REMOTE, RateLimitFilter.rateLimitKey(REMOTE, "999.1.1.1", true));
    }

    /**
     * Успешный вход попытку не тратит: три 200 подряд, затем десять
     * неуспешных 401 проходят все, 429 — только на одиннадцатой.
     */
    @Test
    void successfulLoginDoesNotConsumeQuota() throws Exception {
        Fixture fixture = new Fixture();

        for (int success = 1; success <= 3; success++) {
            assertEquals(200, fixture.request(LOGIN, 200), "успешный вход " + success);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401), "11-я неудача");
    }

    /** Неуспешный вход квоту тратит: 10 × 401, затем 429 с Retry-After. */
    @Test
    void failedLoginConsumesQuotaAndAnswers429() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        MockHttpServletRequest request = fixture.post(LOGIN);
        request.addHeader("Origin", ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedController = new AtomicBoolean(false);

        fixture.filter.doFilterInternal(request, response, (req, res) -> {
            reachedController.set(true);
            ((HttpServletResponse) res).setStatus(200);
        });

        assertEquals(429, response.getStatus());
        assertEquals("300", response.getHeader("Retry-After"));
        assertEquals("{\"error\":\"Слишком много попыток. Повторите позже.\"}", response.getContentAsString());
        // Ответ уходит мимо Spring MVC, CORS ставит сам фильтр.
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
        // Цепочка при 429 не вызывается: контроллер пароль даже не проверяет.
        assertFalse(reachedController.get());
    }

    /** После предела лимита успешный вход тоже 429 — это ожидаемое поведение. */
    @Test
    void successfulLoginIsRejectedWhileLimitExhausted() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401));
        }

        assertEquals(429, fixture.request(LOGIN, 200));
    }

    /**
     * Серверный сбой (5xx) квоту не тратит: иначе упавшая БД запретила бы
     * вход на всё окно.
     */
    @Test
    void serverErrorDoesNotConsumeQuota() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 20; failure++) {
            assertEquals(500, fixture.request(LOGIN, 500), "5xx " + failure);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Редирект (3xx) — не неуспешная попытка. */
    @Test
    void redirectDoesNotConsumeQuota() throws Exception {
        Fixture fixture = new Fixture();

        for (int redirect = 1; redirect <= 12; redirect++) {
            assertEquals(302, fixture.request(LOGIN, 302), "редирект " + redirect);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /**
     * Исключение из цепочки (ответ уйдёт обработчиком ошибок как 500)
     * попытку возвращает: «вечного» инкремента не остаётся.
     */
    @Test
    void exceptionFromChainReleasesAttempt() throws Exception {
        Fixture fixture = new Fixture();
        MockHttpServletRequest request = fixture.post(LOGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(
                IllegalStateException.class,
                () -> fixture.filter.doFilterInternal(request, response, (req, res) -> {
                    throw new IllegalStateException("клиент отменил запрос");
                })
        );

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Проверенное исключение цепочки (IOException) — тоже возврат попытки. */
    @Test
    void ioExceptionFromChainReleasesAttempt() throws Exception {
        Fixture fixture = new Fixture();
        MockHttpServletRequest request = fixture.post(LOGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(
                IOException.class,
                () -> fixture.filter.doFilterInternal(request, response, (req, res) -> {
                    throw new IOException("обрыв соединения");
                })
        );

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** ServletException (в т.ч. отменённый клиентом запрос) — возврат попытки. */
    @Test
    void servletExceptionFromChainReleasesAttempt() throws Exception {
        Fixture fixture = new Fixture();
        MockHttpServletRequest request = fixture.post(LOGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(
                ServletException.class,
                () -> fixture.filter.doFilterInternal(request, response, (req, res) -> {
                    throw new ServletException("client abort");
                })
        );

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Preflight (OPTIONS) не считается: его шлёт браузер, а не пользователь. */
    @Test
    void optionsRequestsAreNotCounted() throws Exception {
        Fixture fixture = new Fixture();

        for (int preflight = 1; preflight <= 30; preflight++) {
            MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", LOGIN);
            assertEquals(200, fixture.send(request, 200).getStatus(), "preflight " + preflight);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Другие POST мимо ограниченных путей квоту не трогают. */
    @Test
    void otherPathsAreNotLimited() throws Exception {
        Fixture fixture = new Fixture();

        for (int request = 1; request <= 30; request++) {
            assertEquals(401, fixture.request("/api/surveys", 401), "чужой путь " + request);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Вход и регистрация с одного адреса — разные ключи (своя квота). */
    @Test
    void loginAndRegisterHaveSeparateQuotas() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401));
        }
        assertEquals(429, fixture.request(LOGIN, 401));

        // Регистрация не затронута: 10 неуспешных (400) проходят.
        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(400, fixture.request(REGISTER, 400), "регистрация " + failure);
        }
        assertEquals(429, fixture.request(REGISTER, 400));
    }

    /**
     * Регистрация считает <b>все</b> попытки (SEC-02): успешный 200 тоже
     * тратит квоту, иначе ферма аккаунтов не ограничена.
     */
    @Test
    void registerCountsSuccessfulAttempts() throws Exception {
        Fixture fixture = new Fixture();

        for (int success = 1; success <= 10; success++) {
            assertEquals(200, fixture.request(REGISTER, 200), "регистрация " + success);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(REGISTER), 200);

        assertEquals(429, rejected.getStatus(), "11-я регистрация");
        assertEquals("300", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));
    }

    /**
     * Жёсткий предел входа (SEC-02, SEC-16): 30 попыток за окно, и он
     * не возвращается успехом. Без него атакующий чередовал бы свой
     * удачный вход (квота 10 неуспешных возвращается) с перебором.
     */
    @Test
    void loginHasHardLimitOfAllAttempts() throws Exception {
        Fixture fixture = new Fixture();

        for (int success = 1; success <= 30; success++) {
            assertEquals(200, fixture.request(LOGIN, 200), "успешный вход " + success);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(LOGIN), 200);

        assertEquals(429, rejected.getStatus(), "31-я попытка входа");
        assertEquals("300", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));
    }

    /**
     * Жёсткий предел считает и успешные входы: 25 успехов + 5 неудач — это
     * уже 30 попыток, и 31-я получает 429, хотя квота неуспешных (10)
     * ещё не исчерпана.
     */
    @Test
    void hardLoginLimitCountsSuccesses() throws Exception {
        Fixture fixture = new Fixture();

        for (int success = 1; success <= 25; success++) {
            assertEquals(200, fixture.request(LOGIN, 200), "успех " + success);
        }
        for (int failure = 1; failure <= 5; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "неудача " + failure);
        }

        assertEquals(429, fixture.request(LOGIN, 200));
    }

    /**
     * Советчик (SEC-16): 20 попыток за 5 минут на адрес+путь. Запрос
     * к LLM платный, поэтому успешный 200 квоту тоже тратит.
     */
    @Test
    void adviceLimitIsTwenty() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= 20; attempt++) {
            assertEquals(200, fixture.request(ADVICE, 200), "совет " + attempt);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(ADVICE), 200);

        assertEquals(429, rejected.getStatus(), "21-й совет");
        assertEquals("300", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));
    }

    /** Лимит Советчика — только POST: GET (легаси удалён) квоту не тратит. */
    @Test
    void adviceLimitCountsPostOnly() throws Exception {
        Fixture fixture = new Fixture();

        for (int get = 1; get <= 30; get++) {
            assertEquals(405, fixture.send(fixture.get(ADVICE), 405).getStatus(), "GET " + get);
        }

        // GET-запросы квоту не тронули: 20 POST проходят, 21-й — 429.
        for (int attempt = 1; attempt <= 20; attempt++) {
            assertEquals(200, fixture.request(ADVICE, 200), "совет " + attempt);
        }
        assertEquals(429, fixture.request(ADVICE, 200));
    }

    /** Ключ = адрес + путь: лимит Советчика не расходует лимит входа. */
    @Test
    void adviceAndLoginHaveSeparateQuotas() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= 20; attempt++) {
            assertEquals(200, fixture.request(ADVICE, 200));
        }
        assertEquals(429, fixture.request(ADVICE, 200));

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request(LOGIN, 401), "вход " + failure);
        }
        assertEquals(429, fixture.request(LOGIN, 401));
    }

    /** Ввод кода доступа: 20 неуспешных попыток, 21-я — 429. */
    @Test
    void redeemLimitIsTwenty() throws Exception {
        Fixture fixture = new Fixture();

        // Неверный код доступа — 404, это неуспешная попытка (как и 401 без токена).
        for (int failure = 1; failure <= 20; failure++) {
            assertEquals(404, fixture.request(REDEEM, 404), "код " + failure);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(REDEEM), 404);

        assertEquals(429, rejected.getStatus());
        assertEquals("300", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));
    }

    /** Фильтр, сервис с фиксированными часами и клиент с одного адреса. */
    private static final class Fixture {

        private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-24T12:00:00Z"), ZoneOffset.UTC);

        private final RateLimitService service = new RateLimitService(CLOCK);
        private final RateLimitFilter filter =
                new RateLimitFilter(service, new CorsOrigins(ORIGIN), false);

        private MockHttpServletRequest post(String path) {
            return request("POST", path);
        }

        /** GET-запрос: считается только на путях с правилом (например, поиск). */
        private MockHttpServletRequest get(String path) {
            return request("GET", path);
        }

        private MockHttpServletRequest request(String method, String path) {
            MockHttpServletRequest request = new MockHttpServletRequest(method, path);
            request.setRemoteAddr(REMOTE);
            return request;
        }

        /** Вход/регистрация: тело с email — по нему уточняется ключ (P2-2). */
        private MockHttpServletRequest withEmail(MockHttpServletRequest request, String email) {
            request.setContentType("application/json");
            request.setContent(("{\"email\":\"" + email + "\",\"password\":\"wrong\"}")
                    .getBytes(StandardCharsets.UTF_8));
            return request;
        }

        /** Аутентифицированный запрос: ApiAuthFilter кладёт accountId атрибутом. */
        private MockHttpServletRequest asAccount(MockHttpServletRequest request, UUID accountId) {
            request.setAttribute("accountId", accountId);
            return request;
        }

        /** Один вход с заданным email: статус ответа цепочки. */
        private int login(String email, int status) throws Exception {
            return send(withEmail(post(LOGIN), email), status).getStatus();
        }

        /** Прогон запроса через фильтр: цепочка «отвечает» заданным статусом. */
        private MockHttpServletResponse send(MockHttpServletRequest request, int status) throws Exception {
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilterInternal(request, response, (req, res) -> ((HttpServletResponse) res).setStatus(status));
            return response;
        }

        private int request(String path, int status) throws Exception {
            return send(post(path), status).getStatus();
        }

        private int request(String method, String path, int status) throws Exception {
            return send(request(method, path), status).getStatus();
        }

        private int requestAs(UUID accountId, String method, String path, int status) throws Exception {
            return send(asAccount(request(method, path), accountId), status).getStatus();
        }
    }

    // ── Лимиты потока (аудит P1-4) ─────────────────────────────────

    /**
     * Поиск опросов: 30 запросов в минуту на аккаунт. Раньше GET вообще не
     * считался, и перебор публичных ID шёл без ограничения (аудит P1-1/P1-4).
     * Успешные ответы квоту тратят — иначе лимит не защищал бы от флуда.
     */
    @Test
    void searchLimitIsThirtyPerMinute() throws Exception {
        Fixture fixture = new Fixture();

        for (int search = 1; search <= 30; search++) {
            assertEquals(200, fixture.send(fixture.get(SEARCH), 200).getStatus(), "поиск " + search);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.get(SEARCH), 200);

        assertEquals(429, rejected.getStatus(), "31-й поиск");
        assertEquals("60", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));
    }

    /** Ключ поиска — аккаунт: сосед по NAT не тратит чужую квоту. */
    @Test
    void searchLimitIsPerAccount() throws Exception {
        Fixture fixture = new Fixture();
        UUID first = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID second = UUID.fromString("22222222-2222-2222-2222-222222222222");

        for (int search = 1; search <= 30; search++) {
            assertEquals(200, fixture.requestAs(first, "GET", SEARCH, 200), "поиск " + search);
        }
        assertEquals(429, fixture.requestAs(first, "GET", SEARCH, 200), "поиск первого аккаунта");

        // Второй аккаунт с того же адреса — своя квота.
        for (int search = 1; search <= 30; search++) {
            assertEquals(200, fixture.requestAs(second, "GET", SEARCH, 200), "поиск 2 " + search);
        }
    }

    /** Без accountId (путь без аутентификации) ключ откатывается на адрес. */
    @Test
    void searchWithoutAccountFallsBackToAddress() throws Exception {
        Fixture fixture = new Fixture();

        for (int search = 1; search <= 30; search++) {
            assertEquals(200, fixture.request("GET", SEARCH, 200), "поиск " + search);
        }

        assertEquals(429, fixture.request("GET", SEARCH, 200));
    }

    /**
     * Конструктор: 60 сохранений в минуту. Ключ — шаблон пути, поэтому
     * {@code PUT} по разным id не даёт новой квоты на каждый опрос.
     */
    @Test
    void constructorSaveLimitIsSixtyPerMinute() throws Exception {
        Fixture fixture = new Fixture();

        for (int save = 1; save <= 60; save++) {
            assertEquals(201, fixture.request("POST", CONSTRUCTOR, 201), "создание " + save);
        }
        assertEquals(429, fixture.request("POST", CONSTRUCTOR, 201));

        for (int save = 1; save <= 60; save++) {
            String path = CONSTRUCTOR + "/" + UUID.randomUUID();
            assertEquals(200, fixture.request("PUT", path, 200), "сохранение " + save);
        }
        assertEquals(429, fixture.request("PUT", CONSTRUCTOR + "/" + UUID.randomUUID(), 200));
    }

    /** Загрузка документа в базу знаний: 10 в час на аккаунт. */
    @Test
    void kbUploadLimitIsTenPerHour() throws Exception {
        Fixture fixture = new Fixture();

        for (int upload = 1; upload <= 10; upload++) {
            assertEquals(201, fixture.request("POST", KB_UPLOAD, 201), "загрузка " + upload);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(KB_UPLOAD), 201);

        assertEquals(429, rejected.getStatus(), "11-я загрузка");
        assertEquals("3600", rejected.getHeader("Retry-After"));
    }

    /** Смена пароля: 10 неуспешных попыток за 5 минут на аккаунт. */
    @Test
    void passwordChangeLimitIsTen() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertEquals(401, fixture.request("PUT", PASSWORD, 401), "смена " + attempt);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.request("PUT", PASSWORD), 401);

        assertEquals(429, rejected.getStatus(), "11-я смена");
        assertEquals("300", rejected.getHeader("Retry-After"));
    }

    /** Ввод кода врачом: 10 неуспешных попыток за 5 минут на аккаунт. */
    @Test
    void clinicianRedeemLimitIsTen() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertEquals(404, fixture.request("POST", CLINICIAN_REDEEM, 404), "код " + attempt);
        }

        assertEquals(429, fixture.request("POST", CLINICIAN_REDEEM, 404));
    }

    /** Назначение пациенту: 30 в минуту; путь с UUID матчится шаблоном. */
    @Test
    void clinicianAssignLimitIsThirtyPerMinute() throws Exception {
        Fixture fixture = new Fixture();

        for (int assign = 1; assign <= 30; assign++) {
            assertEquals(201, fixture.request("POST", ASSIGN, 201), "назначение " + assign);
        }

        assertEquals(429, fixture.request("POST", ASSIGN, 201));

        // Другой пациент — тот же шаблон пути и та же квота.
        String other = "/api/clinician/patients/"
                + "33333333-3333-3333-3333-333333333333/assign";
        assertEquals(429, fixture.request("POST", other, 201));
    }

    /**
     * Приём отчётов об ошибках мобильного приложения: 20 запросов в минуту на
     * адрес, считаются все попытки (включая успешные 202). Квота общая для
     * всех POST под {@code /api/telemetry/**}, а GET (разбор панелью) в лимит
     * не попадает.
     */
    @Test
    void telemetryLimitIsTwentyPerMinuteAndCountsSuccess() throws Exception {
        Fixture fixture = new Fixture();

        for (int report = 1; report <= 20; report++) {
            assertEquals(202, fixture.request("POST", TELEMETRY, 202), "отчёт " + report);
        }

        MockHttpServletResponse rejected = fixture.send(fixture.post(TELEMETRY), 202);

        assertEquals(429, rejected.getStatus(), "21-й отчёт");
        assertEquals("60", rejected.getHeader("Retry-After"));
        assertTrue(rejected.getContentAsString().contains("Слишком много попыток"));

        // Чтение панелью — метод GET: правило POST его не трогает, поэтому
        // разбор падений не упирается в лимит приёма.
        assertNull(RateLimitFilter.ruleFor("GET", TELEMETRY));
        assertEquals(200, fixture.request("GET", TELEMETRY, 200));
    }

    /** Нелимитированные пути и методы правил не получают. */
    @Test
    void rulesMatchOnlyConfiguredMethodAndPath() {
        assertEquals(RateLimitFilter.SEARCH_LIMIT,
                RateLimitFilter.ruleFor("GET", SEARCH).limit());
        assertEquals(RateLimitFilter.CONSTRUCTOR_SAVE_LIMIT,
                RateLimitFilter.ruleFor("POST", CONSTRUCTOR).limit());
        assertEquals(RateLimitFilter.CONSTRUCTOR_SAVE_LIMIT,
                RateLimitFilter.ruleFor("PUT", CONSTRUCTOR + "/"
                        + "44444444-4444-4444-4444-444444444444").limit());
        assertEquals(RateLimitFilter.ASSIGN_LIMIT, RateLimitFilter.ruleFor("POST", ASSIGN).limit());

        assertNull(RateLimitFilter.ruleFor("GET", CONSTRUCTOR));
        assertNull(RateLimitFilter.ruleFor("DELETE", CONSTRUCTOR + "/x"));
        assertNull(RateLimitFilter.ruleFor("GET", KB_UPLOAD));
        assertNull(RateLimitFilter.ruleFor("POST", "/api/surveys"));
    }

    /**
     * Общий ИИ-разбор пациента по всем опросам — тоже платный вызов модели:
     * у правила та же квота, но свой шаблон пути, поэтому квота не делится с
     * разбором по одному опросу.
     */
    @Test
    void patientAiAnalysisHasItsOwnRule() {
        String path = "/api/analytics/patients/55555555-5555-5555-5555-555555555555/ai-analysis";

        assertEquals(RateLimitFilter.AI_ANALYSIS_LIMIT,
                RateLimitFilter.ruleFor("POST", path).limit());
        assertNull(RateLimitFilter.ruleFor("GET", path), "чтение не платное");
        assertNull(RateLimitFilter.ruleFor("POST", "/api/analytics/patients/x"),
                "без /ai-analysis правило не применяется");
    }

    /**
     * Путь для правила нормализуется так же, как его маршрутизирует Spring
     * MVC (аудит P1-1): {@code ;}-параметр, повторные слэши и
     * percent-эскейп не выводят вход/регистрацию из-под лимита.
     */
    @Test
    void rulesMatchNormalizedPath() {
        assertEquals(RateLimitFilter.LOGIN_LIMIT,
                RateLimitFilter.ruleFor("POST", LOGIN + ";jsessionid=abc").limit());
        assertEquals(RateLimitFilter.LOGIN_LIMIT,
                RateLimitFilter.ruleFor("POST", "//api//auth//login").limit());
        assertEquals(RateLimitFilter.LOGIN_LIMIT,
                RateLimitFilter.ruleFor("POST", "/api/auth/%2e/login").limit());
        assertEquals(RateLimitFilter.REGISTER_LIMIT,
                RateLimitFilter.ruleFor("POST", REGISTER + ";x").limit());

        // Нелимитированные пути нормализация не «подтягивает» к правилам.
        assertNull(RateLimitFilter.ruleFor("POST", "/api/surveys;x"));
        assertNull(RateLimitFilter.ruleFor("GET", CONSTRUCTOR + ";x"));
    }

    /**
     * Лимит входа нельзя обойти сырым URI: квота считается по шаблону пути,
     * поэтому все варианты одного эндпоинта делят её.
     */
    @Test
    void loginLimitCannotBeBypassedWithRawUriVariants() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.request("POST", LOGIN + ";jsessionid=" + failure, 401),
                    "неудача " + failure);
        }

        assertEquals(429, fixture.request("POST", LOGIN, 401));
        assertEquals(429, fixture.request("POST", "//api//auth//login", 401));
        assertEquals(429, fixture.request("POST", "/api/auth/%2e/login", 401));
    }


    // ── Ключ по email (аудит P2-2) ─────────────────────────────────

    /**
     * Один атакующий не блокирует вход всей организации за NAT: квота
     * входа считается на пару «адрес + email» (аудит P2-2). Раньше десять
     * неверных паролей одного человека давали 429 всем за тем же адресом.
     */
    @Test
    void loginQuotaIsSeparatedByEmail() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.login("first@example.test", 401), "неудача " + failure);
        }
        assertEquals(429, fixture.login("first@example.test", 401), "11-я неудача первого email");

        // Другой email с того же адреса — своя квота.
        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.login("second@example.test", 401), "неудача 2 " + failure);
        }
        assertEquals(429, fixture.login("second@example.test", 401));
    }

    /** Email из тела нормализуется: регистр и пробелы не дают новой квоты. */
    @Test
    void loginEmailIsNormalized() throws Exception {
        Fixture fixture = new Fixture();

        for (int failure = 1; failure <= 10; failure++) {
            assertEquals(401, fixture.login("  User@Example.Test ", 401), "неудача " + failure);
        }

        assertEquals(429, fixture.login("user@example.test", 401));
    }

    /**
     * Потолок на адрес: ключ по email не даёт блокировать организацию, но
     * позволяет перебирать разные email. 100 попыток за окно закрывают это,
     * не мешая живому входу.
     */
    @Test
    void authIpCeilingLimitsSpreadAcrossEmails() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= RateLimitFilter.AUTH_IP_LIMIT; attempt++) {
            assertEquals(200, fixture.login("user" + attempt + "@example.test", 200),
                    "вход " + attempt);
        }

        assertEquals(429, fixture.login("fresh@example.test", 200),
                "101-я попытка с того же адреса");
    }

    /** Другой адрес не задет потолком (это IP-потолок, а не глобальный). */
    @Test
    void authIpCeilingIsPerAddress() throws Exception {
        Fixture fixture = new Fixture();

        for (int attempt = 1; attempt <= RateLimitFilter.AUTH_IP_LIMIT; attempt++) {
            assertEquals(200, fixture.login("user" + attempt + "@example.test", 200));
        }
        assertEquals(429, fixture.login("fresh@example.test", 200));

        MockHttpServletRequest other = fixture.post(LOGIN);
        other.setRemoteAddr("203.0.113.50");
        fixture.withEmail(other, "fresh@example.test");

        assertEquals(200, fixture.send(other, 200).getStatus());
    }

    /**
     * Лимиты и окно: вход — 10 неуспешных + жёсткий предел 30 всех попыток,
     * регистрация — 10, код доступа — 20, Советчик — 20; окно 5 минут.
     * Новые лимиты (аудит P1-4): поиск — 30/мин, код врача и смена пароля —
     * 10/5 мин, база знаний — 10/час, конструктор — 60/мин, назначение — 30/мин,
     * приём отчётов об ошибках мобильного приложения — 20/мин,
     * потолок входа по адресу — 100/5 мин.
     */
    @Test
    void limitsAndWindowAreConfigured() {
        assertEquals(Duration.ofMinutes(5), RateLimitFilter.WINDOW);
        assertEquals(10, RateLimitFilter.LOGIN_LIMIT);
        assertEquals(30, RateLimitFilter.LOGIN_HARD_LIMIT);
        assertEquals(10, RateLimitFilter.REGISTER_LIMIT);
        assertEquals(20, RateLimitFilter.REDEEM_LIMIT);
        assertEquals(20, RateLimitFilter.ADVICE_LIMIT);

        assertEquals(30, RateLimitFilter.SEARCH_LIMIT);
        assertEquals(Duration.ofMinutes(1), RateLimitFilter.SEARCH_WINDOW);
        assertEquals(10, RateLimitFilter.CLINICIAN_REDEEM_LIMIT);
        assertEquals(10, RateLimitFilter.PASSWORD_LIMIT);
        assertEquals(10, RateLimitFilter.KB_UPLOAD_LIMIT);
        assertEquals(Duration.ofHours(1), RateLimitFilter.KB_UPLOAD_WINDOW);
        assertEquals(60, RateLimitFilter.CONSTRUCTOR_SAVE_LIMIT);
        assertEquals(Duration.ofMinutes(1), RateLimitFilter.CONSTRUCTOR_WINDOW);
        assertEquals(30, RateLimitFilter.ASSIGN_LIMIT);
        assertEquals(Duration.ofMinutes(1), RateLimitFilter.ASSIGN_WINDOW);
        assertEquals(20, RateLimitFilter.TELEMETRY_LIMIT);
        assertEquals(Duration.ofMinutes(1), RateLimitFilter.TELEMETRY_WINDOW);
        assertEquals(100, RateLimitFilter.AUTH_IP_LIMIT);
    }
}
