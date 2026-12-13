package org.backend.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS для браузерного конструктора.
 *
 * Конструктор отдаётся отдельным сервером (в разработке —
 * http://127.0.0.1:8765 / http://localhost:8765), поэтому запросы к
 * API с другого origin — кросс-доменные. Токен передаётся заголовком
 * Authorization, cookie/Credentials не используются.
 *
 * Список origin'ов берётся из свойства {@code app.cors.allowed-origins}
 * (см. {@link CorsOrigins}): в разработке это прежние локальные адреса,
 * в проде — домен конструктора, например
 * {@code APP_CORS_ORIGINS=https://constructor.healthdiary.ru}. Один и
 * тот же список использует {@link org.backend.security.RateLimitFilter}
 * для ответа 429, поэтому констант-дубликатов больше нет.
 */
@Configuration
public class WebCorsConfig implements WebMvcConfigurer {

    private final CorsOrigins corsOrigins;

    public WebCorsConfig(CorsOrigins corsOrigins) {
        this.corsOrigins = corsOrigins;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(corsOrigins.asArray())
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                // If-Match — оптимистичная блокировка профиля
                // (PUT /api/profile/{accountId}): без него браузер
                // отбрасывает запрос до сервера (аудит SEC-13).
                .allowedHeaders("Authorization", "Content-Type", "If-Match")
                // ETag ответа профиля (GET/PUT) клиент присылает обратно
                // в If-Match — значит, заголовок должен быть доступен JS.
                .exposedHeaders("ETag")
                .maxAge(3600);
    }
}
