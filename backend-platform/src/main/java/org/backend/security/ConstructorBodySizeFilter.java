package org.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Предел размера тела запросов конструктора (аудит P1-2).
 *
 * Конструктор принимает определение опроса целиком: секции, вопросы,
 * варианты и картинки вопроса в виде data URL. Без предела сюда проходил
 * JSON на 8 МБ, из которого получались сотни вопросов и картинка на 6 МБ
 * (она ещё и оставалась base64 внутри {@code definition}).
 *
 * Фильтр стоит раньше всех остальных (после {@link SecurityHeadersFilter},
 * до аутентификации и лимитера): отказ по размеру дешевле проверки токена и
 * не должен занимать квоту лимита. Проверяется {@code Content-Length} —
 * без чтения тела, поэтому отказ не тратит память. Запрос без
 * {@code Content-Length} (chunked) пропускается: тело такого запроса всё
 * равно ограничено лимитами полей внутри {@code SurveyPayloadValidator}.
 *
 * Предел — {@link #DEFAULT_MAX_BODY_MB} МБ: обычный опрос занимает десятки
 * КБ, картинка к вопросу ограничена 1 МБ (base64 добавляет около трети
 * сверху), поэтому 2 МБ хватает с запасом. Значение настраивается
 * свойством {@code app.constructor.max-body-mb} — например, если появятся
 * опросы с несколькими иллюстрациями.
 *
 * Ответ — 413 и {@code {"error": …}} в формате остального API, с CORS для
 * разрешённого origin: запрос уходит мимо Spring MVC.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class ConstructorBodySizeFilter extends OncePerRequestFilter {

    /** Предел тела конструктора по умолчанию, МБ. */
    static final int DEFAULT_MAX_BODY_MB = 2;

    /** Префикс путей конструктора, для которых действует предел. */
    static final String CONSTRUCTOR_PREFIX = "/api/constructor/";

    static final String TOO_LARGE_BODY =
            "Слишком большое тело запроса: сохранение конструктора принимает не больше %d МБ. "
                    + "Уменьшите опрос (число вопросов или размер картинок) и повторите";

    private final long maxBodyBytes;
    private final int maxBodyMb;
    private final CorsOrigins corsOrigins;

    public ConstructorBodySizeFilter(
            CorsOrigins corsOrigins,
            @Value("${app.constructor.max-body-mb:" + DEFAULT_MAX_BODY_MB + "}") int maxBodyMb
    ) {
        this.corsOrigins = corsOrigins;
        this.maxBodyMb = maxBodyMb > 0 ? maxBodyMb : DEFAULT_MAX_BODY_MB;
        this.maxBodyBytes = this.maxBodyMb * 1024L * 1024L;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        if (!isConstructorRequest(request) || request.getContentLengthLong() <= maxBodyBytes) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(413);
        response.setContentType("application/json;charset=UTF-8");

        String origin = request.getHeader("Origin");
        if (corsOrigins.allows(origin)) {
            response.setHeader("Access-Control-Allow-Origin", origin);
            response.addHeader("Vary", "Origin");
        }

        response.getWriter().write("{\"error\":\"" + TOO_LARGE_BODY.formatted(maxBodyMb) + "\"}");
    }

    /** Путь конструктора без учёта context-path. */
    private static boolean isConstructorRequest(HttpServletRequest request) {
        String uri = request.getRequestURI();

        if (uri == null) {
            return false;
        }

        String contextPath = request.getContextPath();

        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }

        return uri.startsWith(CONSTRUCTOR_PREFIX);
    }

    /** Предел в байтах — для тестов и диагностики. */
    long maxBodyBytes() {
        return maxBodyBytes;
    }
}
