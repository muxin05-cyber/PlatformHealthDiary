package org.backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Миграция 41 ({@code ops.telemetry_errors}) — на живой базе
 * {@code healthdiary_test}.
 *
 * <p>Проверяется то, чего не проверит unit-тест: файл миграции применяется
 * <b>дважды подряд</b> без ошибок и даёт то же состояние — схема {@code ops},
 * таблица отчётов, CHECK по {@code kind} и три индекса ленты. Именно на этом
 * держится обещание «повторный прогон безопасен»: миграцию гоняют поверх уже
 * мигрированной базы, когда не уверены, применена ли она (CREATE SCHEMA/TABLE/
 * INDEX IF NOT EXISTS, а CHECK добавляется только если его нет).
 *
 * <p>Скрипт выполняется на отдельном соединении в собственной транзакции (в
 * файле есть {@code BEGIN}/{@code COMMIT}), поэтому класс НЕ помечен
 * {@code @Transactional}: иначе {@code CREATE INDEX} ждал бы снятия блокировки
 * тестовой транзакции. Данных тест не пишет, строки ничего не удаляют.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class TelemetryMigrationIT {

    /** Файл миграции: тест запускается из {@code backend-platform}. */
    private static final Path MIGRATION =
            Path.of("..", "db", "migrations", "41_telemetry_errors.sql");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${spring.datasource.username}")
    private String username;

    @Value("${spring.datasource.password}")
    private String password;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void migrationIsIdempotentAndCreatesSchemaTableAndIndexes() throws Exception {

        assertThat(datasourceUrl)
                .as("миграция проверяется в живой базе, поэтому тест идёт только "
                        + "в healthdiary_test")
                .doesNotEndWith("/DB");

        assertThat(Files.exists(MIGRATION))
                .as("файл миграции на месте: %s", MIGRATION.toAbsolutePath())
                .isTrue();

        List<String> statements = statementsOf(
                Files.readString(MIGRATION, StandardCharsets.UTF_8));

        assertThat(statements)
                .as("в миграции есть DDL и нет пустых операторов")
                .isNotEmpty();

        // Дважды подряд: второй прогон должен молча пройти на уже мигрированной
        // базе (CREATE … IF NOT EXISTS, CHECK — только если его нет).
        try (Connection connection = DriverManager.getConnection(datasourceUrl, username, password)) {

            for (int run = 1; run <= 2; run++) {

                for (String sql : statements) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(sql);
                    }
                }
            }
        }

        assertThat(schemaExists()).isTrue();
        assertThat(columns()).contains(
                "id", "received_at", "client_hash", "app_version", "version_code",
                "platform", "os_version", "device", "kind", "error_type",
                "message", "stack", "occurred_at", "breadcrumbs", "ip_hash"
        );
        assertThat(columnType("received_at")).isEqualTo("timestamp with time zone");
        assertThat(columnType("breadcrumbs")).isEqualTo("jsonb");
        assertThat(isNullable("kind")).isFalse();
        assertThat(isNullable("message")).isTrue();

        assertThat(kindCheck()).contains("crash", "error", "anr", "log");

        assertThat(indexDefinition("idx_telemetry_errors_received_at"))
                .contains("received_at DESC");
        assertThat(indexDefinition("idx_telemetry_errors_kind_received_at"))
                .contains("kind", "received_at DESC");
        assertThat(indexDefinition("idx_telemetry_errors_client_received_at"))
                .contains("client_hash", "received_at DESC");
    }

    private boolean schemaExists() {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'ops')",
                Boolean.class
        );

        return Boolean.TRUE.equals(exists);
    }

    private List<String> columns() {
        return jdbc.queryForList("""
                        SELECT column_name
                          FROM information_schema.columns
                         WHERE table_schema = 'ops' AND table_name = 'telemetry_errors'
                         ORDER BY ordinal_position
                        """,
                String.class
        );
    }

    private String columnType(String column) {
        return jdbc.queryForObject("""
                        SELECT data_type
                          FROM information_schema.columns
                         WHERE table_schema = 'ops'
                           AND table_name = 'telemetry_errors'
                           AND column_name = ?
                        """,
                String.class,
                column
        );
    }

    private boolean isNullable(String column) {
        String value = jdbc.queryForObject("""
                        SELECT is_nullable
                          FROM information_schema.columns
                         WHERE table_schema = 'ops'
                           AND table_name = 'telemetry_errors'
                           AND column_name = ?
                        """,
                String.class,
                column
        );

        return "YES".equals(value);
    }

    private String kindCheck() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT pg_get_constraintdef(oid) AS definition
                  FROM pg_constraint
                 WHERE conrelid = 'ops.telemetry_errors'::regclass
                   AND conname = 'telemetry_errors_kind_check'
                """);

        return rows.isEmpty() ? "" : String.valueOf(rows.get(0).get("definition"));
    }

    private String indexDefinition(String indexName) {
        return jdbc.queryForObject("""
                        SELECT indexdef
                          FROM pg_indexes
                         WHERE schemaname = 'ops' AND indexname = ?
                        """,
                String.class,
                indexName
        );
    }

    /**
     * Операторы миграции: {@code BEGIN}/{@code COMMIT} и пустые операторы
     * отбрасываются — соединение JDBC ведёт транзакцию само.
     *
     * <p>Делить по «;» недостаточно: в миграции есть блок {@code DO $do$ … $do$},
     * внутри которого свои точки с запятой. Разбор учитывает dollar-quoted
     * тела, строковые литералы и комментарии — иначе оператор развалился бы
     * на куски и второй прогон «идемпотентности» проверял бы не то.
     */
    private static List<String> statementsOf(String script) {

        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String dollarTag = null;
        int i = 0;

        while (i < script.length()) {

            if (dollarTag != null) {
                if (script.startsWith(dollarTag, i)) {
                    current.append(dollarTag);
                    i += dollarTag.length();
                    dollarTag = null;
                    continue;
                }

                current.append(script.charAt(i));
                i++;
                continue;
            }

            if (script.startsWith("--", i)) {
                int newline = script.indexOf('\n', i);
                i = newline < 0 ? script.length() : newline;
                current.append('\n');
                continue;
            }

            char ch = script.charAt(i);

            if (ch == '\'') {
                current.append(ch);
                i++;

                while (i < script.length()) {
                    char literal = script.charAt(i);
                    current.append(literal);
                    i++;

                    if (literal == '\'') {
                        if (i < script.length() && script.charAt(i) == '\'') {
                            current.append('\'');
                            i++;
                            continue;
                        }
                        break;
                    }
                }

                continue;
            }

            if (ch == '$') {
                int close = script.indexOf('$', i + 1);

                if (close > i) {
                    String candidate = script.substring(i, close + 1);

                    if (candidate.length() >= 2 && candidate.matches("\\$[A-Za-z_]*\\$")) {
                        dollarTag = candidate;
                        current.append(candidate);
                        i = close + 1;
                        continue;
                    }
                }
            }

            if (ch == ';') {
                addStatement(statements, current);
                current.setLength(0);
                i++;
                continue;
            }

            current.append(ch);
            i++;
        }

        addStatement(statements, current);

        return statements;
    }

    private static void addStatement(List<String> statements, StringBuilder current) {
        String statement = current.toString().trim();

        if (statement.isEmpty()
                || "BEGIN".equalsIgnoreCase(statement)
                || "COMMIT".equalsIgnoreCase(statement)) {
            return;
        }

        statements.add(statement);
    }
}
