package org.backend.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.TelemetryErrorDto;
import org.backend.service.TelemetrySanitizer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * SQL телеметрии ошибок: запись принятого отчёта и чтение ленты панелью
 * ({@code ops.telemetry_errors}, миграция 41).
 *
 * <p>JdbcTemplate, а не JPA: отчёт — плоская строка без связей, а запись
 * должна быть одним INSERT без загрузки сущностей. Заодно нет соблазна
 * «дотянуть» отчёт через ленивую связь.
 *
 * <p>Строка уже очищена {@link TelemetrySanitizer} и сервисом (хэш IP),
 * поэтому репозиторий ничего не проверяет и не маскирует: его дело — SQL.
 */
@Component
public class TelemetryErrorRepository {

    /**
     * {@code RETURNING id} вместо KeyHolder: нужен ровно один
     * сгенерированный UUID, а лишний объект Spring тут ни к чему.
     *
     * <p>{@code ?::jsonb} — явное приведение, чтобы PostgreSQL понимал тип
     * параметра; {@code NULL} (крошек нет) остаётся NULL-ом, а не {@code 'null'}.
     */
    private static final String INSERT = """
            INSERT INTO ops.telemetry_errors (
                client_hash, app_version, version_code, platform, os_version, device,
                kind, error_type, message, stack, occurred_at, breadcrumbs, ip_hash
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
            RETURNING id
            """;

    /** Лента без фильтра: последние отчёты сверху (индекс по received_at). */
    private static final String SELECT_RECENT = """
            SELECT id, received_at, client_hash, app_version, version_code, platform,
                   os_version, device, kind, error_type, message, stack, occurred_at,
                   breadcrumbs::text AS breadcrumbs, ip_hash
              FROM ops.telemetry_errors
             ORDER BY received_at DESC, id DESC
             LIMIT ?
            """;

    /** Лента с фильтром по виду записи (индекс kind, received_at). */
    private static final String SELECT_RECENT_BY_KIND = """
            SELECT id, received_at, client_hash, app_version, version_code, platform,
                   os_version, device, kind, error_type, message, stack, occurred_at,
                   breadcrumbs::text AS breadcrumbs, ip_hash
              FROM ops.telemetry_errors
             WHERE kind = ?
             ORDER BY received_at DESC, id DESC
             LIMIT ?
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    /** Строка → DTO; поле, а не метод, чтобы не создавать лямбду на каждый SELECT. */
    private final RowMapper<TelemetryErrorDto> rowMapper = this::mapRow;

    public TelemetryErrorRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    /**
     * Сохраняет отчёт и возвращает его идентификатор (тот, что уходит клиенту
     * в ответе 202).
     *
     * @param error          очищенный отчёт
     * @param breadcrumbsJson JSON-массив крошек или {@code null}, если их нет
     * @param ipHash         SHA-256 от адреса клиента с солью (не адрес!)
     */
    public UUID insert(
            TelemetrySanitizer.Sanitized error,
            String breadcrumbsJson,
            String ipHash
    ) {
        return jdbc.queryForObject(
                INSERT,
                UUID.class,
                error.clientHash(),
                error.appVersion(),
                error.versionCode(),
                error.platform(),
                error.osVersion(),
                error.device(),
                error.kind(),
                error.errorType(),
                error.message(),
                error.stack(),
                error.occurredAt(),
                breadcrumbsJson,
                ipHash
        );
    }

    /**
     * Последние отчёты, новые сверху.
     *
     * @param limit сколько строк вернуть (проверен сервисом)
     * @param kind  вид записи или {@code null} — без фильтра
     */
    public List<TelemetryErrorDto> findRecent(int limit, String kind) {
        return kind == null
                ? jdbc.query(SELECT_RECENT, rowMapper, limit)
                : jdbc.query(SELECT_RECENT_BY_KIND, rowMapper, kind, limit);
    }

    /**
     * Строка таблицы в DTO. {@code breadcrumbs} читается текстом и разбирается
     * в JSON-дерево, чтобы отдать клиенту массив, а не строку с JSON внутри.
     */
    private TelemetryErrorDto mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TelemetryErrorDto(
                rs.getObject("id", UUID.class),
                rs.getObject("received_at", OffsetDateTime.class),
                rs.getString("client_hash"),
                rs.getString("app_version"),
                rs.getObject("version_code", Integer.class),
                rs.getString("platform"),
                rs.getString("os_version"),
                rs.getString("device"),
                rs.getString("kind"),
                rs.getString("error_type"),
                rs.getString("message"),
                rs.getString("stack"),
                rs.getObject("occurred_at", OffsetDateTime.class),
                parseBreadcrumbs(rs.getString("breadcrumbs")),
                rs.getString("ip_hash")
        );
    }

    /** JSON-массив крошек в узел; битый/пустой JSON — {@code null}, а не 500. */
    private JsonNode parseBreadcrumbs(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }

        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            // Строку писал сам сервер, поэтому битый JSON — сбой, а не данные
            // клиента; терять из-за него весь отчёт в ленте не нужно.
            return null;
        }
    }
}
