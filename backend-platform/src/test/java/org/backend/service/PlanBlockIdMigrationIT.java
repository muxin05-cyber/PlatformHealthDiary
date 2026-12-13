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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Миграция 40 ({@code surveys.survey_instances.plan_block_id}) — на живой
 * базе {@code healthdiary_test}.
 *
 * <p>Проверяется то, что нельзя проверить unit-тестом: файл миграции
 * применяется дважды подряд без ошибок и даёт то же состояние (колонка
 * {@code nullable text}, частичный индекс по блоку плана на месте). Именно на
 * этом держится обещание «повторный прогон безопасен»: миграцию гоняют поверх
 * уже мигрированной базы, когда не уверены, применена ли она.
 *
 * <p>Скрипт выполняется на отдельном соединении в отдельной транзакции (в
 * файле есть {@code BEGIN}/{@code COMMIT}), поэтому класс НЕ помечен
 * {@code @Transactional}: иначе {@code COMMENT ON} и {@code CREATE INDEX}
 * ждали бы снятия блокировки тестовой транзакции. Данных тест не пишет, строки
 * ничего не удаляют; файл идемпотентен, поэтому прогон ничего не меняет.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PlanBlockIdMigrationIT {

    /** Файл миграции: тест запускается из {@code backend-platform}. */
    private static final Path MIGRATION =
            Path.of("..", "db", "migrations", "40_plan_block_id.sql");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${spring.datasource.username}")
    private String username;

    @Value("${spring.datasource.password}")
    private String password;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void migrationIsIdempotentAndCreatesColumnAndIndex() throws Exception {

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
        // базе (ADD COLUMN IF NOT EXISTS / CREATE INDEX IF NOT EXISTS).
        try (Connection connection = DriverManager.getConnection(datasourceUrl, username, password)) {

            for (int run = 1; run <= 2; run++) {

                for (String sql : statements) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute(sql);
                    }
                }
            }
        }

        assertThat(columnType()).isEqualTo("text");
        assertThat(isNullable()).isTrue();
        assertThat(indexDefinition()).contains("plan_block_id");
        assertThat(indexDefinition()).contains("IS NOT NULL");
    }

    private String columnType() {
        return jdbc.queryForObject("""
                        SELECT data_type
                          FROM information_schema.columns
                         WHERE table_schema = 'surveys'
                           AND table_name = 'survey_instances'
                           AND column_name = 'plan_block_id'
                        """,
                String.class
        );
    }

    private boolean isNullable() {
        return "YES".equals(jdbc.queryForObject("""
                SELECT is_nullable
                  FROM information_schema.columns
                 WHERE table_schema = 'surveys'
                   AND table_name = 'survey_instances'
                   AND column_name = 'plan_block_id'
                """,
                String.class
        ));
    }

    private String indexDefinition() {
        return jdbc.queryForObject("""
                        SELECT indexdef
                          FROM pg_indexes
                         WHERE schemaname = 'surveys'
                           AND indexname = 'idx_instances_plan_block'
                        """,
                String.class
        );
    }

    /**
     * Операторы миграции: комментарии {@code -- …} и пустые операторы
     * отбрасываются, {@code BEGIN}/{@code COMMIT} тоже — соединение JDBC
     * ведёт транзакцию само. Кавычки в тексте миграции не содержат «;»,
     * поэтому простое деление по «;» безопасно.
     */
    private static List<String> statementsOf(String script) {

        StringBuilder code = new StringBuilder();

        for (String line : script.split("\\R")) {

            int comment = line.indexOf("--");
            code.append(comment < 0 ? line : line.substring(0, comment)).append('\n');
        }

        List<String> statements = new ArrayList<>();

        for (String part : code.toString().split(";")) {

            String statement = part.trim();

            if (statement.isEmpty()
                    || "BEGIN".equalsIgnoreCase(statement)
                    || "COMMIT".equalsIgnoreCase(statement)) {
                continue;
            }

            statements.add(statement);
        }

        return statements;
    }
}
