package org.backend.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Базовые security-заголовки для всех ответов API (аудит SEC-18).
 *
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff} — браузер не угадывает тип:
 *       JSON с медицинскими данными не должен открываться как HTML;</li>
 *   <li>{@code X-Frame-Options: DENY} — страницу нельзя встроить во фрейм
 *       (кликджекинг);</li>
 *   <li>{@code Referrer-Policy: no-referrer} — адреса API не уходят
 *       во внешние ресурсы в Referer.</li>
 * </ul>
 *
 * CSP намеренно не выставляется: API отдаёт JSON, а не HTML, и строгая
 * политика сломала бы только Swagger UI в dev.
 *
 * Заголовки ставятся до цепочки и не перезаписывают уже выставленные.
 * Порядок — {@link Ordered#HIGHEST_PRECEDENCE}: фильтр обязан выполниться
 * раньше тех, кто отвечает сам, не доходя до MVC (429 из RateLimitFilter,
 * 401/503 из ApiAuthFilter), иначе эти ответы уходили бы без nosniff.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        setIfMissing(response, "X-Content-Type-Options", "nosniff");
        setIfMissing(response, "X-Frame-Options", "DENY");
        setIfMissing(response, "Referrer-Policy", "no-referrer");

        filterChain.doFilter(request, response);
    }

    private static void setIfMissing(HttpServletResponse response, String name, String value) {
        if (response.getHeader(name) == null) {
            response.setHeader(name, value);
        }
    }
}
