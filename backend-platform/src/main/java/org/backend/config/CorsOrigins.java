package org.backend.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Список origin'ов, которым разрешены кросс-доменные запросы к API.
 *
 * Раньше список был захардкожен в {@link WebCorsConfig} (локальный
 * конструктор на 127.0.0.1:8765/localhost:8765). При развёртывании
 * конструктора на домене это ломалось, поэтому origin'ы вынесены в
 * свойство {@code app.cors.allowed-origins} (через запятую). Значение
 * по умолчанию — прежние локальные адреса, поэтому dev-поведение не
 * меняется.
 *
 * Разбор один на всё приложение: тот же список использует
 * {@link org.backend.security.RateLimitFilter}, когда формирует ответ
 * 429 мимо Spring MVC и сам ставит {@code Access-Control-Allow-Origin}.
 * Дублировать константы в двух местах нельзя: они разъедутся.
 *
 * Пустые элементы и пробелы вокруг запятых отбрасываются; пустой
 * список означает «кросс-доменные запросы не разрешены никому» —
 * это безопасное значение по умолчанию для опечатки в конфигурации.
 */
@Component
public class CorsOrigins {

    /** Имя свойства в application.properties. */
    public static final String PROPERTY = "app.cors.allowed-origins";

    /** Значение по умолчанию — локальный конструктор (127.0.0.1 и localhost). */
    public static final String DEFAULT_ALLOWED_ORIGINS =
            "http://127.0.0.1:8765,http://localhost:8765";

    private final List<String> origins;

    public CorsOrigins(
            @Value("${" + PROPERTY + ":" + DEFAULT_ALLOWED_ORIGINS + "}") String raw
    ) {
        this.origins = parse(raw);
    }

    /**
     * Разбирает список origin'ов: запятая — разделитель, пробелы по краям
     * обрезаются, пустые элементы пропускаются, дубликаты схлопываются.
     * Один и тот же разбор используется и для MVC-CORS, и для ответа 429.
     */
    public static List<String> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }

        LinkedHashSet<String> parsed = new LinkedHashSet<>();

        for (String part : raw.split(",")) {
            String origin = part.trim();
            if (!origin.isEmpty()) {
                parsed.add(origin);
            }
        }

        return List.copyOf(new ArrayList<>(parsed));
    }

    /** Неизменяемый список origin'ов в порядке из конфигурации. */
    public List<String> origins() {
        return origins;
    }

    /** Тот же список в виде массива — так его ждёт {@code CorsRegistration}. */
    public String[] asArray() {
        return origins.toArray(new String[0]);
    }

    /** Разрешён ли конкретный origin (null и пустая строка — никогда). */
    public boolean allows(String origin) {
        return origin != null && !origin.isEmpty() && origins.contains(origin);
    }

    /** Ни одного origin'а не настроено: CORS-заголовки не выдаются. */
    public boolean isEmpty() {
        return origins.isEmpty();
    }
}
