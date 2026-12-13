package org.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.backend.service.ClinicianAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/**
 * Проверка Bearer-токена на всех /api/** (кроме регистрации/входа).
 *
 * Токен кладётся в атрибут запроса "accountId"; контроллеры читают
 * его через @RequestAttribute и сравнивают с тем, к чему обращаются.
 * Атрибут же использует {@link RateLimitFilter} для ключа лимита на
 * аутентифицированных путях, поэтому этот фильтр стоит <b>раньше</b>
 * ограничителя ({@link Ordered#HIGHEST_PRECEDENCE} + 5 против + 10).
 * Обратный порядок означал бы, что лимитер видит только адрес клиента, и
 * все аккаунты за одним NAT'ом делят одну квоту.
 *
 * Дополнительно в атрибут "token" кладётся сам предъявленный токен:
 * без него нельзя отозвать текущую сессию (POST api/auth/logout).
 *
 * <b>Префикс панели супер-администратора</b> ({@code /api/superadmin/**})
 * проверяется здесь же по роли {@code superadmin} (миграция 34): токен
 * любого другого аккаунта получает 403 ещё до контроллера. Проверка
 * ограничена этим префиксом — остальной API живёт по прежним правилам
 * (роли кабинета и владение проверяют сервисы). Действующая сессия
 * супер-администратора при этом обычная: роль — это атрибут аккаунта, а не
 * отдельный токен, поэтому «выход» и отзыв сессий работают как раньше.
 *
 * <p>Путь для обоих решений (публичный ли и панель ли) берётся
 * нормализованным — {@link RequestPaths} — тем же способом, каким его
 * маршрутизирует Spring MVC: сырой {@code getRequestURI()} расходится с
 * роутером на {@code ;}-параметрах, повторных слэшах и percent-эскейпах
 * (аудит P1-1).
 *
 * Ответы 401 и 503 формируются мимо Spring MVC, поэтому CORS-заголовки
 * для разрешённого origin ставятся здесь же (аудит SEC-14): без них
 * браузерный конструктор видит сетевую ошибку и считает сессию
 * «сервер недоступен» вместо «нужно войти заново».
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class ApiAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiAuthFilter.class);

    /**
     * Пути панели супер-администратора: только роль superadmin. Шаблон, а не
     * {@code startsWith}, — так же, как путь матчится в Spring MVC, и без
     * ложных совпадений вида {@code /api/superadminx}.
     */
    private static final PathPattern SUPERADMIN_PATHS =
            new PathPatternParser().parse("/api/superadmin/**");

    /**
     * Приём отчётов об ошибках мобильного приложения (миграция 41):
     * публичен только POST, чтение остаётся под токеном и ролью.
     */
    static final String TELEMETRY_ERRORS_PATH = "/api/telemetry/errors";

    private final TokenService tokenService;

    /** Тот же список origin'ов, что у MVC-CORS и ответа 429 (см. CorsOrigins). */
    private final CorsOrigins corsOrigins;

    /**
     * Проверка роли {@code superadmin} для префикса панели. Роли живут в
     * {@code users.account_roles}, и их SQL — только в {@link ClinicianAccess}
     * (второго списка ролей в проекте нет).
     */
    private final ClinicianAccess clinicianAccess;

    /**
     * Swagger/OpenAPI публичен только там, где springdoc включён (dev).
     * Вне dev документация выключена, и фильтр не делает для неё исключений.
     */
    private final boolean apiDocsEnabled;

    public ApiAuthFilter(
            TokenService tokenService,
            CorsOrigins corsOrigins,
            @Value("${springdoc.api-docs.enabled:false}") boolean apiDocsEnabled,
            ClinicianAccess clinicianAccess
    ) {
        this.tokenService = tokenService;
        this.corsOrigins = corsOrigins;
        this.apiDocsEnabled = apiDocsEnabled;
        this.clinicianAccess = clinicianAccess;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        /*
         * Путь — нормализованный (см. RequestPaths): Spring MVC маршрутизирует
         * уже декодированный путь без ;-параметров и лишних слэшей, поэтому
         * проверять сырой getRequestURI() нельзя — запрос
         * /api/superadmin;x/users доходил бы до панели без роли (аудит P1-1).
         */
        String path = RequestPaths.of(request);

        // CORS-preflight: браузер ещё не отправлял токен и не может его прислать.
        // Ответ с заголовками Access-Control-* формирует Spring MVC.
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        if (isPublic(path, request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String header = request.getHeader("Authorization");
        String token = null;
        if (header != null && header.startsWith("Bearer ")) {
            token = header.substring("Bearer ".length()).trim();
        }

        Optional<UUID> accountId;
        try {
            accountId = tokenService.resolveAccount(token);
        } catch (DataAccessException e) {
            /*
             * БД недоступна (умерла после старта, обрыв сети): запрос
             * не аутентифицировать. Исключение из фильтра ушло бы мимо
             * @RestControllerAdvice в стандартную страницу ошибки Spring,
             * поэтому отвечаем сами — 503 и общий текст, без SQL.
             */
            log.error("Проверка сессии невозможна: база данных недоступна", e);
            writeError(
                    request,
                    response,
                    HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "{\"error\":\"Сервис временно недоступен\"}"
            );
            return;
        }

        if (accountId.isEmpty()) {
            writeError(
                    request,
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "{\"error\":\"unauthorized\"}"
            );
            return;
        }

        request.setAttribute("accountId", accountId.get());
        request.setAttribute("token", token);

        /*
         * Панель супер-администратора: действующий токен — ещё не право
         * входа. Роль проверяется до контроллера, чтобы новый эндпоинт
         * панели нельзя было забыть закрыть. Остальной API проверка не
         * касается: там роли и владение решают сервисы.
         */
        if (isSuperAdminPath(path) && !hasSuperAdminRole(accountId.get(), response, request)) {
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Роль {@code superadmin} у аккаунта; при отсутствии — 403 и {@code false}.
     *
     * <p>Недоступная БД при этой проверке даёт тот же 503, что и сбой
     * проверки токена: без данных о ролях нельзя отличить «нет прав» от
     * «не знаю», а пускать наугад нельзя.
     */
    private boolean hasSuperAdminRole(
            UUID accountId,
            HttpServletResponse response,
            HttpServletRequest request
    ) throws IOException {

        boolean allowed;

        try {
            allowed = clinicianAccess.hasRole(accountId, ClinicianAccess.SUPERADMIN);
        } catch (DataAccessException e) {
            log.error("Проверка роли superadmin невозможна: база данных недоступна", e);
            writeError(
                    request,
                    response,
                    HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "{\"error\":\"Сервис временно недоступен\"}"
            );
            return false;
        }

        if (!allowed) {
            writeError(
                    request,
                    response,
                    HttpServletResponse.SC_FORBIDDEN,
                    "{\"error\":\"" + ClinicianAccess.NO_SUPERADMIN_ACCESS + "\"}"
            );
        }

        return allowed;
    }

    /** Путь панели супер-администратора (вход исключён как публичный). */
    private static boolean isSuperAdminPath(String path) {
        return SUPERADMIN_PATHS.matches(PathContainer.parsePath(path));
    }

    /**
     * Ответ мимо Spring MVC: JSON в общем формате API плюс CORS для
     * разрешённого origin. Без {@code Access-Control-Allow-Origin} браузер
     * не отдаёт тело ответа странице конструктора, и 401 превращается
     * в «сервер недоступен» (аудит SEC-14).
     */
    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String body
    ) throws IOException {

        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");

        String origin = request.getHeader("Origin");
        if (corsOrigins.allows(origin)) {
            response.setHeader("Access-Control-Allow-Origin", origin);
            response.addHeader("Vary", "Origin");
        }

        response.getWriter().write(body);
    }

    /**
     * Пути, доступные без Bearer-токена.
     *
     * {@code /api/health} — liveness-проба реверс-прокси (nginx,
     * балансировщик) и систем мониторинга: они проверяют живость процесса
     * запросом без заголовка Authorization. БД проба не трогает
     * (см. {@code HealthController}), поэтому утечки данных нет.
     *
     * {@code /api/auth/registration-options} — страница входа спрашивает
     * параметры регистрации <b>до</b> аутентификации: токена у пользователя
     * ещё нет, а форма решает, показывать ли выбор роли. Ответ содержит
     * только флаг стенда и два названия ролей — ни аккаунтов, ни почты,
     * поэтому перечислять через него нечего.
     *
     * {@code /api/auth/login} и {@code /api/superadmin/login} — точки входа
     * по паролю: токена у клиента ещё нет. Панель входит своим эндпоинтом
     * (отдельный аккаунт, отдельный контракт), и роль {@code superadmin}
     * проверяет сам сервис — до выдачи сессии.
     *
     * {@code POST /api/telemetry/errors} — приём анонимных отчётов об ошибках
     * мобильного приложения (миграция 41). Токена здесь быть не может: отчёт
     * шлёт упавшее приложение, часто до входа, а требовать авторизацию значит
     * не получить отчёт именно о падении на входе. Публичен только POST:
     * чтение отчётов ({@code GET /api/telemetry/errors}) — панель, и она
     * остаётся под токеном и ролью {@code superadmin}, поэтому проверка
     * зависит от метода, а не только от пути.
     */
    private boolean isPublic(String path, String method) {
        return path.equals("/api/auth/register")
                || path.equals("/api/auth/login")
                || path.equals("/api/superadmin/login")
                || path.equals("/api/auth/registration-options")
                || path.equals("/api/health")
                // Картинки вопросов: загрузчик мобильного клиента не умеет
                // заголовок Authorization. UUID случайный и неперебираемый.
                || path.startsWith("/api/media/")
                || (path.equals(TELEMETRY_ERRORS_PATH) && "POST".equalsIgnoreCase(method))
                || isApiDocsPath(path)
                || path.equals("/error");
    }

    /**
     * Swagger/OpenAPI (аудит F-21): документация открыта без токена только
     * когда springdoc действительно включён (dev-профиль). Вне dev springdoc
     * выключен, эти пути не зарегистрированы, и фильтр намеренно не делает
     * для них исключения — ответ 401, а не «404 без авторизации».
     */
    private boolean isApiDocsPath(String path) {
        if (!apiDocsEnabled) {
            return false;
        }
        return path.startsWith("/swagger-ui") || path.startsWith("/v3/api-docs");
    }
}
