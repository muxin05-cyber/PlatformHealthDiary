package org.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.TelemetryErrorDto;
import org.backend.dto.TelemetryErrorRequestDto;
import org.backend.repository.TelemetryErrorRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Приём анонимных отчётов об ошибках тестового мобильного приложения
 * ({@code POST /api/telemetry/errors}) и их чтение для ручного разбора
 * ({@code GET /api/telemetry/errors}, миграция 41).
 *
 * <p><b>Приём.</b> Тело проверяется и чистится {@link TelemetrySanitizer}
 * (маскировка email/токенов, пределы длин, словарь {@code kind}), затем
 * строка пишется в {@code ops.telemetry_errors}. Адрес клиента здесь же
 * превращается в {@code ip_hash} — SHA-256 с солью: сырой IP не хранится,
 * но поток от одного источника различим.
 *
 * <p><b>Соль.</b> Берётся из {@code app.telemetry.ip-hash-salt}
 * (переменная окружения {@code APP_TELEMETRY_IP_HASH_SALT}); если свойство
 * пустое — константа {@link #DEFAULT_IP_HASH_SALT} из конфигурации проекта.
 * Приложение без настройки обязано работать: без соли пришлось бы либо
 * отказаться от хэша IP, либо хранить IP открытым.
 *
 * <p><b>Тело в лог не пишется.</b> В отчёте бывают имена экранов, чужие
 * адреса и куски URL; в журнал уходит только идентификатор и вид записи
 * (и то на уровне {@code debug}).
 *
 * <p><b>Чтение.</b> Только последние отчёты, новые сверху, с необязательным
 * фильтром по виду. Право на чтение проверяет контроллер через
 * {@link ClinicianAccess} (роль {@code superadmin}) — сервис прав не решает,
 * как и остальные сервисы проекта.
 */
@Service
public class TelemetryService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);

    /**
     * Соль хэша IP по умолчанию: константа проекта, а не секрет. Соль нужна,
     * чтобы по хэшу нельзя было перебором восстановить адрес (IPv4 — всего
     * 4 млрд вариантов), поэтому в бою её задают своей через
     * {@code APP_TELEMETRY_IP_HASH_SALT}.
     */
    public static final String DEFAULT_IP_HASH_SALT = "healthdiary-telemetry-ip-salt-v1";

    /** Сколько отчётов отдаётся по умолчанию (как у ленты журнала панели). */
    public static final int DEFAULT_LIMIT = 50;

    /** Потолок {@code limit}: больше 200 строк панель не читает. */
    public static final int MAX_LIMIT = 200;

    private final TelemetryErrorRepository repository;
    private final ObjectMapper objectMapper;
    private final String ipHashSalt;

    public TelemetryService(
            TelemetryErrorRepository repository,
            ObjectMapper objectMapper,
            @Value("${app.telemetry.ip-hash-salt:" + DEFAULT_IP_HASH_SALT + "}") String ipHashSalt
    ) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.ipHashSalt = ipHashSalt == null || ipHashSalt.isBlank()
                ? DEFAULT_IP_HASH_SALT
                : ipHashSalt;
    }

    /**
     * Принимает отчёт: проверяет, чистит и сохраняет.
     *
     * @param request  тело запроса
     * @param clientIp адрес клиента ({@code getRemoteAddr()}); может быть
     *                 {@code null} в тестах
     * @return идентификатор сохранённого отчёта (уходит клиенту в 202)
     * @throws org.backend.exception.ApiException 400 на неизвестный/пустой
     *                                             {@code kind}
     */
    public UUID accept(TelemetryErrorRequestDto request, String clientIp) {
        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(request);

        UUID id = repository.insert(
                sanitized,
                breadcrumbsJson(sanitized),
                ipHash(clientIp, ipHashSalt)
        );

        // Тело не логируется: в нём бывают чужие адреса и куски URL (см. javadoc класса).
        log.debug("Принят отчёт об ошибке мобильного приложения: id={}, kind={}",
                id, sanitized.kind());

        return id;
    }

    /**
     * Последние отчёты для панели.
     *
     * @param limit 1…{@link #MAX_LIMIT}; 0 и отрицательные заменяются на
     *              {@link #DEFAULT_LIMIT}, больше {@link #MAX_LIMIT} — урезаются
     * @param kind  вид записи или {@code null}; неизвестный вид — 400
     * @return отчёты, новые сверху
     */
    public List<TelemetryErrorDto> recent(int limit, String kind) {
        int safeLimit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);

        String normalizedKind = kind == null || kind.isBlank()
                ? null
                : TelemetrySanitizer.kind(kind);

        return repository.findRecent(safeLimit, normalizedKind);
    }

    /**
     * Хэш адреса клиента: {@code SHA-256(соль + ":" + адрес)} в hex.
     *
     * <p>Соль отделена двоеточием, чтобы разные соли не давали одинаковый
     * вход ({@code "ab"+"c"} против {@code "a"+"bc"}). Пустой адрес — {@code null}:
     * не «хэш пустой строки», а честное отсутствие адреса.
     *
     * @param ip   адрес клиента
     * @param salt соль из конфигурации
     * @return 64 символа hex или {@code null}, если адреса нет
     */
    public static String ipHash(String ip, String salt) {
        if (ip == null || ip.isBlank()) {
            return null;
        }

        String effectiveSalt = salt == null || salt.isBlank() ? DEFAULT_IP_HASH_SALT : salt;

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((effectiveSalt + ":" + ip).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 обязан быть в любой реализации JRE; если нет — это сбой
            // платформы, а не клиента.
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    /** Крошки в JSON для колонки {@code jsonb}; пустой список — {@code null}. */
    private String breadcrumbsJson(TelemetrySanitizer.Sanitized sanitized) {
        if (sanitized.breadcrumbs().isEmpty()) {
            return null;
        }

        try {
            return objectMapper.writeValueAsString(sanitized.breadcrumbs());
        } catch (JsonProcessingException e) {
            // В крошках только строки и OffsetDateTime, поэтому сбой сериализации
            // означает проблему конфигурации ObjectMapper, а не данные клиента.
            throw new IllegalStateException("Не удалось сериализовать breadcrumbs", e);
        }
    }
}
