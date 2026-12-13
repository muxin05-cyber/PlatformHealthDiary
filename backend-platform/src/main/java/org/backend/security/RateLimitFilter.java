package org.backend.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Ограничение попыток на вход, регистрацию, ввод кода доступа, Советчик и
 * «дорогие» чтения/записи API (аудит F-06, SEC-02, SEC-16, P1-4).
 *
 * <b>По умолчанию считаются только неуспешные попытки.</b> Квота тратится
 * ответом 4xx: неверный пароль (401), провал валидации (400), занятая
 * почта (409), недействительный код доступа (404). Успех (2xx), редирект
 * (3xx) и серверный сбой (5xx) резерв попытки возвращают
 * ({@code RateLimitService.release}):
 * <ul>
 *   <li>успешные входы не должны блокировать сами себя — 10 входов подряд
 *       с одного адреса это норма (конструктор + телефон + повторные
 *       попытки), а не перебор;</li>
 *   <li>5xx тоже не считаются: упавшая БД иначе заблокировала бы вход
 *       на всё окно, хотя пользователь ничего не нарушал.</li>
 * </ul>
 *
 * Исключения из этого правила ({@link Rule#allAttempts()}) — там, где лимит
 * защищает не от перебора секрета, а от потока запросов:
 * <ul>
 *   <li>регистрация — квоту тратит любая попытка, включая 201: иначе ферма
 *       аккаунтов создавала бы их без ограничения (успех возвращал квоту);</li>
 *   <li>Советчик — запрос к LLM платный, поэтому 20 попыток за окно
 *       считаются и удачные тоже;</li>
 *   <li>поиск опросов, загрузка документа в базу знаний, сохранение
 *       конструктора, назначение пациенту и приём отчётов об ошибках
 *       мобильного приложения считают все попытки: поток успешных запросов —
 *       это и есть атака, которую лимит ограничивает. Лимит, который считает
 *       только ошибки, от флуда не защищает вовсе;</li>
 *   <li>вход дополнительно ограничен жёстким пределом
 *       {@link #LOGIN_HARD_LIMIT} всех попыток, который не возвращается
 *       никогда: иначе атакующий чередовал бы свой удачный вход
 *       (квота возвращается) с перебором чужих паролей.</li>
 * </ul>
 *
 * Попытка резервируется <b>до</b> обработки (иначе параллельный перебор
 * проскочил бы мимо лимита), а возвращается после — статус ответа известен
 * только тогда. Исключение из цепочки (пойдёт через error-handler как 500)
 * и клиентская отмена тоже возвращают попытку: «вечного» инкремента
 * не остаётся.
 *
 * <b>Ключ лимита</b> ({@link Scope}) зависит от того, чем защищается путь:
 * <ul>
 *   <li>{@link Scope#CREDENTIALS} (вход, регистрация) — адрес клиента +
 *       <b>нормализованный email из тела запроса</b>. Раньше ключом был только
 *       IP, и десять неверных паролей одного сотрудника блокировали вход
 *       всей организации за одним NAT'ом на пять минут (аудит P2-2). Тело
 *       читается один раз и подменяется обёрткой с повторяемым потоком,
 *       поэтому контроллер получает его без изменений;</li>
 *   <li>{@link Scope#ACCOUNT} — accountId из проверенного токена
 *       ({@code ApiAuthFilter} кладёт его в атрибут запроса) + путь. Для
 *       этого фильтр стоит <b>после</b> аутентификации. Один аккаунт с
 *       нескольких устройств тратит одну квоту, а соседи по NAT — свои.
 *       Если accountId нет (путь почему-то не аутентифицирован), ключ
 *       откатывается на адрес клиента, а не на общий счётчик;</li>
 *   <li>{@link Scope#IP} — только адрес клиента.</li>
 * </ul>
 *
 * Дополнительно для входа и регистрации есть <b>щедрый потолок по адресу</b>
 * ({@link #AUTH_IP_LIMIT} за окно): ключ по email не даёт одному
 * атакующему заблокировать организацию, но позволяет ему перебирать
 * сколько угодно разных email. Потолок 100 за 5 минут закрывает эту
 * лазейку, не мешая живому входу (человек делает единицы попыток).
 *
 * Источник адреса клиента зависит от {@code app.rate-limit.trust-forwarded-for}:
 *
 * <ul>
 *   <li>{@code false} (по умолчанию) — {@code remoteAddr}. {@code X-Forwarded-For}
 *       игнорируется: заголовок подделывает клиент, и лимит обходится одной
 *       строкой.</li>
 *   <li>{@code true} — первый адрес {@code X-Forwarded-For}. Включать только
 *       тогда, когда перед backend'ом стоит доверенный обратный прокси,
 *       который <b>перезаписывает</b> заголовок своим значением, например
 *       {@code proxy_set_header X-Forwarded-For $remote_addr} (nginx) или
 *       Caddy по умолчанию. Если прокси дописывает заголовок к клиентскому
 *       значению, клиент подставит любой адрес первым и обойдёт лимит.</li>
 * </ul>
 *
 * CORS-preflight (OPTIONS) пропускается: у него нет тела и его шлёт браузер,
 * а не пользователь.
 *
 * Ответ при превышении — 429 и тело {@code {"error":"..."}} в формате
 * остального API, плюс Retry-After в секундах до конца окна.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    /** Длина окна по умолчанию (вход, регистрация, коды доступа, Советчик). */
    static final Duration WINDOW = Duration.ofMinutes(5);

    /** Вход: 10 неуспешных попыток за 5 минут на адрес+email. */
    static final int LOGIN_LIMIT = 10;

    /**
     * Вход: жёсткий предел всех попыток за то же окно. Не возвращается
     * успехом, поэтому чередование удачного входа с перебором упирается
     * в 30 запросов, а не в 10 неуспешных.
     */
    static final int LOGIN_HARD_LIMIT = 30;

    /** Регистрация: 10 попыток за 5 минут на адрес+email (массовое создание аккаунтов). */
    static final int REGISTER_LIMIT = 10;

    /** Ввод кода доступа пациентом: 20 попыток за 5 минут. */
    static final int REDEEM_LIMIT = 20;

    /** Советчик: 20 попыток за 5 минут (запрос к платному LLM). */
    static final int ADVICE_LIMIT = 20;

    /**
     * ИИ-разбор опроса ({@code POST /api/analytics/surveys/{id}/ai-analysis}):
     * 10 попыток за 5 минут на аккаунт.
     *
     * Запрос тоже платный (в промпт уходят статистика и агрегаты), но
     * отличие от Советчика в том, что результат кэшируется на 10 минут:
     * живой врач открывает экран единицами раз, а цикл «перезагрузить
     * страницу» упирается в 429 уже на 11-м запросе. Считаются все попытки,
     * включая успешные (кэш-промах — это вызов модели).
     */
    static final int AI_ANALYSIS_LIMIT = 10;

    /** Поиск опросов: 30 запросов в минуту на аккаунт (перебор публичных ID). */
    static final Duration SEARCH_WINDOW = Duration.ofMinutes(1);
    static final int SEARCH_LIMIT = 30;

    /** Ввод кода доступа врачом: 10 попыток за 5 минут на аккаунт. */
    static final int CLINICIAN_REDEEM_LIMIT = 10;

    /** Смена пароля: 10 попыток за 5 минут на аккаунт (подбор текущего пароля). */
    static final int PASSWORD_LIMIT = 10;

    /** Загрузка документа в базу знаний: 10 в час на аккаунт (тяжёлый разбор файла). */
    static final Duration KB_UPLOAD_WINDOW = Duration.ofHours(1);
    static final int KB_UPLOAD_LIMIT = 10;

    /** Сохранение конструктора: 60 запросов в минуту на аккаунт (автосохранение). */
    static final Duration CONSTRUCTOR_WINDOW = Duration.ofMinutes(1);
    static final int CONSTRUCTOR_SAVE_LIMIT = 60;

    /** Назначение опроса пациенту: 30 запросов в минуту на аккаунт. */
    static final Duration ASSIGN_WINDOW = Duration.ofMinutes(1);
    static final int ASSIGN_LIMIT = 30;

    /**
     * Отчёты об ошибках тестового мобильного приложения
     * ({@code POST /api/telemetry/errors}): 20 запросов в минуту на адрес.
     *
     * Путь публичный (токена у падающего приложения может не быть), поэтому
     * ключ — только адрес клиента: аккаунта здесь нет. Считаются все
     * попытки, включая успешные 202: лимит защищает не от перебора секрета,
     * а от потока отчётов — цикл падений в приложении иначе забил бы таблицу.
     * 20 в минуту хватает живому тестировщику (даже серия из десятка падений
     * проходит), а флуд упирается в 429 уже на 21-м запросе.
     */
    static final Duration TELEMETRY_WINDOW = Duration.ofMinutes(1);
    static final int TELEMETRY_LIMIT = 20;

    /**
     * Потолок всех попыток входа и регистрации с одного адреса за окно.
     * Щедрый по сравнению с квотой одного email: живой человек делает
     * единицы попыток, а перебор по разным email упирается в потолок.
     */
    static final int AUTH_IP_LIMIT = 100;

    private static final String LOGIN_PATH = "/api/auth/login";

    /**
     * Вход в панель супер-администратора (миграция 34): тот же лимит, что у
     * обычного входа, и тот же вид ключа — адрес клиента + email из тела.
     * Отдельный ключ (свой шаблон пути) чтобы квота панели не смешивалась с
     * квотой обычного входа того же человека.
     */
    private static final String SUPERADMIN_LOGIN_PATH = "/api/superadmin/login";
    private static final String REGISTER_PATH = "/api/auth/register";
    private static final String PASSWORD_PATH = "/api/auth/password";
    private static final String REDEEM_PATH = "/api/surveys/redeem";
    private static final String HELPER_ADVICE_PATH = "/api/helper/advice";
    private static final String SEARCH_PATH = "/api/surveys/search";
    private static final String CLINICIAN_REDEEM_PATH = "/api/clinician/surveys/redeem-code";
    private static final String KB_UPLOAD_PATH = "/api/kb/documents";
    private static final String CONSTRUCTOR_PATH = "/api/constructor/surveys";
    private static final String CLINICIAN_ASSIGN_PATH = "/api/clinician/patients/*/assign";

    /**
     * ИИ-разбор опроса. Шаблон пути, а не точный путь: квота одна на
     * аккаунт по всем опросам — иначе перебор шаблонов обходил бы лимит
     * платных вызовов.
     */
    private static final String AI_ANALYSIS_PATH = "/api/analytics/surveys/*/ai-analysis";

    /**
     * Общий ИИ-разбор пациента по всем опросам
     * ({@code POST /api/analytics/patients/{id}/ai-analysis}): тот же платный
     * вызов модели, поэтому та же квота и то же правило по существу.
     *
     * <p>Отдельный шаблон, а не расширение {@link #AI_ANALYSIS_PATH}: ключ
     * лимита строится по шаблону, и общий счётчик «опрос + пациент» давал бы
     * врачу 10 запросов на оба эндпоинта сразу. Квоты одного вида работ —
     * разбор одного опроса и разбор пациента целиком — должны считаться
     * раздельно, как и кэш у них разный.
     */
    private static final String PATIENT_AI_ANALYSIS_PATH = "/api/analytics/patients/*/ai-analysis";

    /**
     * Приём отчётов об ошибках мобильного приложения. Шаблон {@code **}, а не
     * точный путь: лимит должен накрывать и будущие точки приёма телеметрии,
     * чтобы новый эндпоинт не оказался без защиты по умолчанию. Квота общая
     * для всех путей шаблона — ключ лимита строится по шаблону, а не по
     * конкретному пути.
     *
     * Чтение отчётов панелью ({@code GET /api/telemetry/errors}) под правило
     * не попадает: это метод GET и путь под тем же шаблоном, но правило
     * задано на POST. Иначе супер-администратор упирался бы в 20 запросов в
     * минуту при разборе падений.
     */
    private static final String TELEMETRY_PATH = "/api/telemetry/**";

    /** Дополнительный ключ жёсткого предела входа: тот же ключ и суффикс. */
    private static final String HARD_LOGIN_KEY_SUFFIX = ":all";

    /** Ключ потолка входа по адресу: один на все пути {@link Scope#CREDENTIALS}. */
    private static final String AUTH_IP_KEY_PREFIX = "auth-ip:";

    /**
     * Сколько байт тела подсматривается ради email. Тело входа/регистрации —
     * сотни байт; более длинное тело ключ не уточняет (остаётся адрес), но
     * и не читается в память целиком.
     */
    private static final int MAX_PEEK_BYTES = 16 * 1024;

    /** Предел длины email в ключе: длиннее — обрезаем, чтобы не растить карту. */
    private static final int MAX_EMAIL_KEY_LENGTH = 254;

    /** Правила лимитов: метод + шаблон пути, квота, окно и вид ключа. */
    private static final List<Rule> RULES = List.of(
            rule("POST", LOGIN_PATH, LOGIN_LIMIT, WINDOW, Scope.CREDENTIALS, false, true),
            rule("POST", SUPERADMIN_LOGIN_PATH, LOGIN_LIMIT, WINDOW, Scope.CREDENTIALS, false, true),
            rule("POST", REGISTER_PATH, REGISTER_LIMIT, WINDOW, Scope.CREDENTIALS, true, false),
            rule("PUT", PASSWORD_PATH, PASSWORD_LIMIT, WINDOW, Scope.ACCOUNT, false, false),
            rule("POST", REDEEM_PATH, REDEEM_LIMIT, WINDOW, Scope.ACCOUNT, false, false),
            rule("POST", HELPER_ADVICE_PATH, ADVICE_LIMIT, WINDOW, Scope.ACCOUNT, true, false),
            rule("GET", SEARCH_PATH, SEARCH_LIMIT, SEARCH_WINDOW, Scope.ACCOUNT, true, false),
            rule("POST", CLINICIAN_REDEEM_PATH, CLINICIAN_REDEEM_LIMIT, WINDOW,
                    Scope.ACCOUNT, false, false),
            rule("POST", KB_UPLOAD_PATH, KB_UPLOAD_LIMIT, KB_UPLOAD_WINDOW,
                    Scope.ACCOUNT, true, false),
            rule("POST", CONSTRUCTOR_PATH, CONSTRUCTOR_SAVE_LIMIT, CONSTRUCTOR_WINDOW,
                    Scope.ACCOUNT, true, false),
            rule("PUT", CONSTRUCTOR_PATH + "/*", CONSTRUCTOR_SAVE_LIMIT, CONSTRUCTOR_WINDOW,
                    Scope.ACCOUNT, true, false),
            rule("POST", CLINICIAN_ASSIGN_PATH, ASSIGN_LIMIT, ASSIGN_WINDOW,
                    Scope.ACCOUNT, true, false),
            // ИИ-разбор опроса: платный вызов модели, поэтому считаются все
            // попытки (кэш-промах = вызов), ключ — аккаунт + шаблон пути.
            rule("POST", AI_ANALYSIS_PATH, AI_ANALYSIS_LIMIT, WINDOW,
                    Scope.ACCOUNT, true, false),
            // Общий разбор пациента по всем опросам: тот же платный вызов и
            // та же квота, но своя (ключ — другой шаблон пути).
            rule("POST", PATIENT_AI_ANALYSIS_PATH, AI_ANALYSIS_LIMIT, WINDOW,
                    Scope.ACCOUNT, true, false),
            // Отчёты об ошибках мобильного приложения: поток, а не перебор
            // секрета, — поэтому считаются все попытки и ключ по адресу.
            rule("POST", TELEMETRY_PATH, TELEMETRY_LIMIT, TELEMETRY_WINDOW,
                    Scope.IP, true, false)
    );

    private static Rule rule(
            String method,
            String pattern,
            int limit,
            Duration window,
            Scope scope,
            boolean allAttempts,
            boolean hardLimitAllAttempts
    ) {
        return new Rule(method, compile(pattern), limit, window, scope,
                allAttempts, hardLimitAllAttempts);
    }

    private static final String TOO_MANY_ATTEMPTS = "Слишком много попыток. Повторите позже.";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RateLimitService rateLimitService;
    private final CorsOrigins corsOrigins;
    private final boolean trustForwardedFor;

    public RateLimitFilter(
            RateLimitService rateLimitService,
            CorsOrigins corsOrigins,
            @Value("${app.rate-limit.trust-forwarded-for:false}") boolean trustForwardedFor
    ) {
        this.rateLimitService = rateLimitService;
        this.corsOrigins = corsOrigins;
        this.trustForwardedFor = trustForwardedFor;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // Preflight: браузер проверяет CORS и токен ещё не отправлял.
        // Ответ на него формирует Spring MVC, считать его в лимит нельзя.
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = path(request);
        Rule rule = ruleFor(request.getMethod(), path);

        if (rule == null) {
            filterChain.doFilter(request, response);
            return;
        }

        /*
         * Для входа и регистрации ключ уточняется email'ом из тела: десять
         * неверных паролей одного сотрудника не должны блокировать вход всей
         * организации за NAT (аудит P2-2). Тело читается один раз и
         * подменяется обёрткой с повторяемым потоком — контроллер видит его
         * без изменений.
         */
        HttpServletRequest effective = request;
        String email = null;

        if (rule.scope() == Scope.CREDENTIALS) {
            Peeked peeked = peekBody(request);
            if (peeked != null) {
                effective = peeked.request();
                email = peeked.email();
            }
        }

        String remote = rateLimitKey(
                originalRemoteAddr(request),
                request.getHeader("X-Forwarded-For"),
                trustForwardedFor
        );

        String key = keyOf(rule, remote, email, effective);

        if (!rateLimitService.tryAcquire(key, rule.limit(), rule.window())) {
            reject(request, response, key, rule.window());
            return;
        }

        /*
         * Потолок входа/регистрации по адресу: ключ по email защищает
         * организацию от чужой блокировки, но не мешает перебирать разные
         * email с одного адреса. Потолок считает все попытки и не
         * возвращается успехом — это предел потока, а не неудач.
         */
        String authIpKey = rule.scope() == Scope.CREDENTIALS
                ? AUTH_IP_KEY_PREFIX + remote
                : null;

        if (authIpKey != null
                && !rateLimitService.tryAcquire(authIpKey, AUTH_IP_LIMIT, WINDOW)) {
            rateLimitService.release(key);
            reject(request, response, authIpKey, WINDOW);
            return;
        }

        // Вход дополнительно упирается в жёсткий предел всех попыток.
        // Квота неуспешных возвращается успехом, поэтому без второго
        // счётчика атакующий чередовал бы свой вход с перебором.
        // Этот предел не возвращается никогда.
        String hardLoginKey = rule.hardLimitAllAttempts() ? key + HARD_LOGIN_KEY_SUFFIX : null;

        if (hardLoginKey != null
                && !rateLimitService.tryAcquire(hardLoginKey, LOGIN_HARD_LIMIT, WINDOW)) {
            // Основную попытку возвращаем: запрос до контроллера не дошёл.
            rateLimitService.release(key);
            reject(request, response, hardLoginKey, WINDOW);
            return;
        }

        try {
            filterChain.doFilter(effective, response);
        } catch (IOException | ServletException | RuntimeException e) {
            // Цепочка бросила исключение: ответ сформирует error-handler (500),
            // а клиент мог просто отменить запрос. Неудачной попыткой это
            // не считаем, иначе сбой или отмена съедали бы квоту.
            rateLimitService.release(key);
            throw e;
        }

        // Квоту тратит только неуспешная попытка, то есть 4xx: неверный пароль,
        // провал валидации, занятая почта, недействительный код. Успех (2xx),
        // редирект (3xx) и серверный сбой (5xx) попытку возвращают: 10 успешных
        // входов с одного адреса не должны блокировать одиннадцатый, а упавшая
        // БД не должна закрывать вход на всё окно.
        // Исключение — Rule#allAttempts: лимиты потока (регистрация, Советчик,
        // поиск, база знаний, конструктор, назначение) считают и успех.
        int status = response.getStatus();

        if (!rule.allAttempts() && (status < 400 || status >= 500)) {
            rateLimitService.release(key);
        }
    }

    /**
     * Правило для метода и пути. Возвращается первое совпадение: шаблоны
     * заданы так, чтобы не пересекаться. Неизвестный путь лимита не имеет.
     *
     * <p>Путь нормализуется так же, как его видит Spring MVC
     * ({@link RequestPaths}): {@code /api/auth/login;jsessionid=…},
     * {@code //api//auth//login} и {@code %2e}-варианты попадают в правило
     * входа, а не обходят лимит (аудит P1-1).
     */
    static Rule ruleFor(String method, String path) {
        if (method == null || path == null) {
            return null;
        }

        PathContainer container = PathContainer.parsePath(RequestPaths.of(path));

        for (Rule rule : RULES) {
            if (rule.method().equalsIgnoreCase(method) && rule.path().matches(container)) {
                return rule;
            }
        }

        return null;
    }

    /**
     * Ключ лимита по виду правила: email, аккаунт или адрес клиента.
     *
     * В ключ идёт <b>шаблон</b> пути, а не конкретный путь: иначе
     * {@code PUT /api/constructor/surveys/{id}} с разными id получал бы
     * отдельную квоту на каждый шаблон опроса, и лимит обходился бы
     * перебором идентификаторов.
     */
    static String keyOf(Rule rule, String remote, String email, HttpServletRequest request) {
        String pattern = rule.path().getPatternString();

        return switch (rule.scope()) {
            case CREDENTIALS -> "cred:" + remote
                    + ":" + (email == null ? "-" : email)
                    + ":" + pattern;
            case ACCOUNT -> {
                UUID accountId = accountIdOf(request);
                yield accountId == null
                        ? "ip:" + remote + ":" + pattern
                        : "acct:" + accountId + ":" + pattern;
            }
            case IP -> "ip:" + remote + ":" + pattern;
        };
    }

    /** accountId, проверенный {@link ApiAuthFilter} и переданный атрибутом. */
    private static UUID accountIdOf(HttpServletRequest request) {
        Object attribute = request.getAttribute("accountId");
        return attribute instanceof UUID accountId ? accountId : null;
    }

    /**
     * Подсматривает email из JSON-тела входа/регистрации и отдаёт запрос с
     * повторяемым телом.
     *
     * Тело читается только когда известна его длина и она в пределах
     * {@link #MAX_PEEK_BYTES}: читать неизвестно большой поток в фильтр
     * нельзя (это был бы свой собственный OOM), а прочитать неизвестный
     * поток частично и не отдать его дальше — сломать запрос. Если тело
     * не подсмотрено, ключ остаётся по адресу: лимит работает, просто грубее.
     *
     * @return запрос с повторяемым телом и email, либо null, если тело не читали
     */
    private static Peeked peekBody(HttpServletRequest request) {
        long length = request.getContentLengthLong();

        if (length <= 0 || length > MAX_PEEK_BYTES) {
            return null;
        }

        byte[] body;
        try {
            body = request.getInputStream().readAllBytes();
        } catch (IOException e) {
            // Чтение оборвалось: тело могло быть прочитано частично, поэтому
            // обёртку не ставим (иначе запрос потерял бы остаток), а ключ
            // остаётся по адресу. Оборванный вход и так не завершится успехом.
            return null;
        }

        return new Peeked(new ReplayRequest(request, body), emailOf(body));
    }

    /** Email из тела запроса входа/регистрации; null, если поля нет. */
    static String emailOf(byte[] body) {
        try {
            JsonNode node = MAPPER.readTree(body);
            return normalizeEmail(node.path("email").asText(""));
        } catch (IOException e) {
            return null;
        }
    }

    /** Email для ключа: без регистра, пробелов; не длиннее разумного предела. */
    static String normalizeEmail(String raw) {
        if (raw == null) {
            return null;
        }

        String value = raw.strip().toLowerCase(Locale.ROOT);

        if (value.isEmpty()) {
            return null;
        }

        return value.length() > MAX_EMAIL_KEY_LENGTH
                ? value.substring(0, MAX_EMAIL_KEY_LENGTH)
                : value;
    }

    /**
     * Адрес клиента для ключа лимита — чистая функция, без Spring и запроса,
     * поэтому проверяется юнит-тестом.
     *
     * Без доверия заголовку возвращается {@code remoteAddr}. С доверием
     * берётся <b>первый</b> адрес {@code X-Forwarded-For}: доверенный прокси
     * перезаписывает заголовок, поэтому первый адрес — это сам клиент, а не
     * цепочка прокси. Пустой, отсутствующий или синтаксически битый
     * заголовок (не IPv4/IPv6) не принимается: тогда снова {@code remoteAddr},
     * чтобы опечатка в конфигурации не отключала лимит молча.
     *
     * @param remoteAddr        адрес TCP-соединения (см. {@link #originalRemoteAddr})
     * @param forwardedFor      сырой {@code X-Forwarded-For} или null
     * @param trustForwardedFor доверяем ли заголовку (см. javadoc класса)
     * @return адрес для ключа; null не возвращается
     */
    static String rateLimitKey(String remoteAddr, String forwardedFor, boolean trustForwardedFor) {
        if (!trustForwardedFor || forwardedFor == null || forwardedFor.isBlank()) {
            return remoteAddr;
        }

        String first = forwardedFor.split(",", 2)[0].trim();

        if (first.isEmpty() || !isIpAddress(first)) {
            return remoteAddr;
        }

        return first;
    }

    /**
     * Адрес TCP-соединения, каким его видел контейнер.
     *
     * При {@code server.forward-headers-strategy=framework} Spring оборачивает
     * запрос в {@code ForwardedHeaderFilter}, и {@code getRemoteAddr()} может
     * вернуть адрес клиента из {@code X-Forwarded-For}. Для режима «не доверять
     * заголовку» это недопустимо: иначе подделанный клиентом заголовок всё
     * равно попал бы в ключ. Поэтому разворачиваем цепочку обёрток до
     * исходного запроса контейнера и берём его адрес.
     */
    private static String originalRemoteAddr(HttpServletRequest request) {
        HttpServletRequest current = request;

        while (current instanceof HttpServletRequestWrapper wrapper) {
            if (!(wrapper.getRequest() instanceof HttpServletRequest original)) {
                break;
            }
            current = original;
        }

        return current.getRemoteAddr();
    }

    /** Синтаксическая проверка IPv4/IPv6 без DNS и без сетевых вызовов. */
    private static boolean isIpAddress(String value) {
        return isIpv4(value) || isIpv6(value);
    }

    private static boolean isIpv4(String value) {
        String[] parts = value.split("\\.", -1);

        if (parts.length != 4) {
            return false;
        }

        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }

            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return false;
                }
            }

            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }

        return true;
    }

    private static boolean isIpv6(String value) {
        String candidate = value;

        if (candidate.startsWith("[") && candidate.endsWith("]")) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }

        int zone = candidate.indexOf('%');
        if (zone >= 0) {
            candidate = candidate.substring(0, zone);
        }

        if (candidate.indexOf(':') < 0 || !candidate.matches("[0-9A-Fa-f:.]+")) {
            return false;
        }

        return candidate.chars().filter(ch -> ch == ':').count() >= 2;
    }

    private void reject(
            HttpServletRequest request,
            HttpServletResponse response,
            String key,
            Duration window
    ) throws IOException {

        long retryAfter = Math.max(1, rateLimitService.retryAfterSeconds(key, window));

        response.setStatus(429);
        response.setHeader("Retry-After", Long.toString(retryAfter));
        response.setContentType("application/json;charset=UTF-8");

        // Ответ уходит мимо Spring MVC, поэтому заголовки CORS ставим сами:
        // без них браузерный конструктор увидит сетевую ошибку вместо текста.
        // Список origin'ов тот же, что у MVC (app.cors.allowed-origins).
        String origin = request.getHeader("Origin");
        if (corsOrigins.allows(origin)) {
            response.setHeader("Access-Control-Allow-Origin", origin);
            response.addHeader("Vary", "Origin");
        }

        response.getWriter().write("{\"error\":\"" + TOO_MANY_ATTEMPTS + "\"}");
    }

    /**
     * Путь без context path, параметров сегментов и лишних слэшей — тот же,
     * что маршрутизирует Spring MVC (см. {@link RequestPaths}).
     */
    private String path(HttpServletRequest request) {
        return RequestPaths.of(request);
    }

    /** Вид ключа лимита: чем различаются попытки (см. javadoc класса). */
    enum Scope {
        /** Адрес + email из тела (вход, регистрация). */
        CREDENTIALS,
        /** accountId из проверенного токена + путь, иначе адрес. */
        ACCOUNT,
        /** Только адрес клиента. */
        IP
    }

    /**
     * Правило лимита.
     *
     * @param method               HTTP-метод
     * @param path                 скомпилированный шаблон пути ({@code *} —
     *                             один сегмент)
     * @param limit                число попыток в окне
     * @param window               длина окна
     * @param scope                вид ключа
     * @param allAttempts          true — успех тоже тратит квоту (лимит потока)
     * @param hardLimitAllAttempts true — второй жёсткий предел всех попыток
     */
    record Rule(
            String method,
            PathPattern path,
            int limit,
            Duration window,
            Scope scope,
            boolean allAttempts,
            boolean hardLimitAllAttempts
    ) {
    }

    /** Компиляция шаблона пути: делается один раз при загрузке класса. */
    private static PathPattern compile(String pattern) {
        return new PathPatternParser().parse(pattern);
    }

    /** Тело, подсмотренное фильтром, и запрос с повторяемым потоком. */
    private record Peeked(HttpServletRequest request, String email) {
    }

    /**
     * Обёртка с повторно читаемым телом: исходный поток уже прочитан
     * фильтром, а Spring MVC должен получить его целиком.
     *
     * Кодировка — та, что задал контейнер, иначе UTF-8 (JSON по умолчанию).
     */
    private static final class ReplayRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        private ReplayRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ByteArrayServletInputStream(body);
        }

        @Override
        public BufferedReader getReader() {
            Charset charset = getCharacterEncoding() == null
                    ? StandardCharsets.UTF_8
                    : Charset.forName(getCharacterEncoding());

            return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), charset));
        }
    }

    /** {@link ServletInputStream} поверх массива байт. */
    private static final class ByteArrayServletInputStream extends ServletInputStream {

        private final ByteArrayInputStream stream;

        private ByteArrayServletInputStream(byte[] body) {
            this.stream = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return stream.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return stream.read(buffer, offset, length);
        }

        @Override
        public boolean isFinished() {
            return stream.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("Асинхронное чтение тела не поддерживается");
        }
    }
}
