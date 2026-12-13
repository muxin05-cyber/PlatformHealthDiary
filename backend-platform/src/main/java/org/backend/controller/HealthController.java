package org.backend.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Liveness-проба для реверс-прокси (nginx) и систем мониторинга.
 *
 * <p>Отвечает {@code 200 {"status":"ok"}} без обращения к БД: это проверка
 * живости процесса и встроенного сервера, а не готовности схемы. Readiness
 * (полнота схемы) проверяется до старта
 * {@link org.backend.config.SchemaVerifier}, поэтому дублировать её здесь не
 * нужно — иначе nginx считал бы «живым» процесс, у которого после старта
 * отвалилась БД, и слал бы трафик на экземпляр, отвечающий 500/503.
 *
 * <p>Путь публичный (без Bearer-токена) — см.
 * {@link org.backend.security.ApiAuthFilter}.
 */
@RestController
@RequestMapping("api/health")
public class HealthController {

    @GetMapping
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }
}
