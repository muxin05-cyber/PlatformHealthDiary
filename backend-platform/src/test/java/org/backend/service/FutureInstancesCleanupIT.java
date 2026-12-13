package org.backend.service;

import org.junit.jupiter.api.AfterEach;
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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Миграция 43 ({@code 43_future_instances_cleanup.sql}) на живой базе
 * {@code healthdiary_test}.
 *
 * <p>Проверяется то, что нельзя проверить unit-тестом: файл миграции удаляет
 * только «не состоявшиеся» прохождения из будущего и ничего лишнего, а
 * повторный прогон ничего не меняет. Это и есть обещание «повторный прогон
 * безопасен»: миграцию гоняют поверх уже мигрированной базы, когда не уверены,
 * применена ли она.
 *
 * <h2>Сценарий</h2>
 *
 * <p>Четыре строки, из которых удалить нужно ровно одну:
 *
 * <ol>
 *   <li>будущая, {@code active}, без ответов — <b>удаляется</b> вместе со
 *       снимком вопроса (это карточка, созданная генератором заранее);</li>
 *   <li>будущая, но с ответом — <b>остаётся</b>: это записанный факт;</li>
 *   <li>будущая, но завершённая — <b>остаётся</b> (завершённые не трогаем);</li>
 *   <li>прошедшая {@code active} без ответов — <b>остаётся</b> (не будущее).</li>
 * </ol>
 *
 * <p>Данные теста пишутся в отдельной транзакции и удаляются в
 * {@link #cleanup()}: класс НЕ помечен {@code @Transactional}, иначе строки
 * тестовой транзакции не были бы видны миграции, которая идёт на отдельном
 * соединении (в файле есть {@code BEGIN}/{@code COMMIT}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class FutureInstancesCleanupIT {

    /** Зона расписания тестовой базы ({@code app.schedule.timezone}). */
    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    /** Файл миграции: тест запускается из {@code backend-platform}. */
    private static final Path MIGRATION =
            Path.of("..", "db", "migrations", "43_future_instances_cleanup.sql");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Value("${spring.datasource.username}")
    private String username;

    @Value("${spring.datasource.password}")
    private String password;

    @Autowired
    private JdbcTemplate jdbc;

    /** Идентификаторы сценария: уникальны на прогон, чистятся в {@link #cleanup()}. */
    private UUID patientId;
    private UUID templateId;
    private UUID versionId;
    private UUID questionId;
    private UUID assignmentId;

    private UUID placeholder;      // будущая active без ответов — удалить
    private UUID answered;         // будущая active с ответом — оставить
    private UUID completed;        // будущая completed — оставить
    private UUID pastActive;       // прошедшая active без ответов — оставить

    /** Снимок вопроса последнего созданного прохождения ({@link #insertInstance}). */
    private UUID lastSnapshotId;

    private UUID placeholderSnapshot;

    @AfterEach
    void cleanup() {

        if (patientId == null) {
            return;
        }

        deleteScenario();
    }

    @Test
    void migrationRemovesOnlyUnpassedFutureInstancesAndIsIdempotent() throws Exception {

        assertThat(datasourceUrl)
                .as("миграция проверяется в живой базе, поэтому тест идёт только "
                        + "в healthdiary_test")
                .doesNotEndWith("/DB");

        assertThat(Files.exists(MIGRATION))
                .as("файл миграции на месте: %s", MIGRATION.toAbsolutePath())
                .isTrue();

        seed();

        assertThat(countInstances()).as("до миграции все четыре строки на месте").isEqualTo(4);

        // Первый прогон: удаляет только «заглушку» из будущего.
        runMigration();

        assertThat(instanceExists(placeholder)).as("будущая заглушка удалена").isFalse();
        assertThat(snapshotCount(placeholderSnapshot))
                .as("снимок вопроса удалённой заглушки тоже удалён (FK RESTRICT)")
                .isZero();
        assertThat(instanceExists(answered)).as("будущая строка с ответом сохранена").isTrue();
        assertThat(instanceExists(completed)).as("будущая завершённая сохранена").isTrue();
        assertThat(instanceExists(pastActive)).as("прошедшая строка сохранена").isTrue();
        assertThat(countInstances()).isEqualTo(3);

        // Второй прогон — на уже почищенной базе: ничего не удаляет и не падает.
        runMigration();

        assertThat(countInstances()).as("повторный прогон идемпотентен").isEqualTo(3);
        assertThat(instanceExists(answered)).isTrue();
        assertThat(instanceExists(completed)).isTrue();
        assertThat(instanceExists(pastActive)).isTrue();

        // Назначение и расписание миграция не трогает: удаляется прохождение,
        // а не назначение опроса.
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_assignments WHERE id = ?",
                Integer.class,
                assignmentId
        )).as("назначение осталось").isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_assignment_schedules WHERE assignment_id = ?",
                Integer.class,
                assignmentId
        )).as("расписание осталось").isEqualTo(1);
    }

    /**
     * Миграция прогоняется дважды и в ней нет DDL: «не состоявшихся» строк из
     * будущего после неё не остаётся, а критерий отбора не задевает
     * состоявшиеся прохождения.
     */
    @Test
    void migrationLeavesNoUnpassedFutureInstances() throws Exception {

        seed();

        runMigration();
        runMigration();

        Integer leftovers = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_instances i
                         WHERE i.user_id = ?
                           AND i.status = 'active'
                           AND i.completed_at IS NULL
                           AND i.started_at > now()
                           AND i.questions_answered = 0
                           AND NOT EXISTS (
                                 SELECT 1
                                   FROM surveys.survey_instance_questions q
                                   JOIN surveys.answers a
                                     ON a.instance_question_id = q.id
                                    AND a.template_question_id = q.template_question_id
                                  WHERE q.instance_id = i.id
                               )
                           AND NOT EXISTS (
                                 SELECT 1
                                   FROM surveys.survey_instance_score_runs r
                                  WHERE r.instance_id = i.id
                               )
                        """,
                Integer.class,
                patientId
        );

        assertThat(leftovers).isZero();
    }

    // ── Прогон миграции ─────────────────────────────────────────────

    /**
     * Выполняет файл миграции на отдельном соединении. Скрипт отправляется
     * одним {@code execute}: pgjdbc в простом протоколе выполняет несколько
     * операторов подряд, а {@code BEGIN}/{@code COMMIT} внутри файла держат
     * транзакцию сам. Так проверяется именно тот файл, который применяют
     * руками, а не его копия в тесте.
     */
    private void runMigration() throws Exception {

        String script = Files.readString(MIGRATION, StandardCharsets.UTF_8);

        try (Connection connection = DriverManager.getConnection(datasourceUrl, username, password);
             Statement statement = connection.createStatement()) {

            statement.execute(script);
        }
    }

    // ── Данные сценария ─────────────────────────────────────────────

    private void seed() {

        deleteScenario();

        patientId = jdbc.queryForObject(
                "INSERT INTO users.users (name, surname) VALUES ('ИТ', 'Миграция 43') RETURNING id",
                UUID.class
        );

        templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code)
                        VALUES ('ИТ миграция 43', 'other', 'Прочее', 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class
        );

        versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, 'ИТ миграция 43 v1', 'published', 'patient', now())
                        RETURNING id
                        """,
                UUID.class,
                templateId
        );

        questionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, 'Q1', 'Вопрос', 'text', 1)
                        RETURNING id
                        """,
                UUID.class,
                versionId
        );

        assignmentId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, is_active)
                        VALUES (?, ?, 'latest_published', true)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, 'daily', '09:00', 'Europe/Moscow', true)
                        """,
                assignmentId
        );

        // 1. Будущая заглушка без ответов — то, что создавал прежний генератор.
        // Снимок вопроса у неё есть (генератор создаёт его вместе со строкой),
        // и именно он мешал бы удалению без ON DELETE CASCADE.
        placeholder = insertInstance(2, "active", false, false);
        placeholderSnapshot = lastSnapshotId;

        // 2. Будущая строка с ответом: пациент успел ответить — это факт.
        answered = insertInstance(3, "active", true, true);

        // 3. Будущая завершённая строка — завершённые не трогаем.
        completed = insertInstance(4, "completed", true, true);

        // 4. Прошедшая active без ответов — не будущее, остаётся.
        pastActive = insertInstance(-2, "active", false, false);
    }

    /**
     * Прохождение на день {@code offset} от сегодня (09:00 MSK). Ответ
     * создаётся вместе со снимком вопроса, чтобы строка проходила критерий
     * «с реальной активностью».
     */
    private UUID insertInstance(int offset, String status, boolean withAnswer, boolean answered) {

        OffsetDateTime startedAt = LocalDate.now(MSK).plusDays(offset)
                .atTime(9, 0)
                .atZone(MSK)
                .toOffsetDateTime();

        OffsetDateTime completedAt = "completed".equals(status)
                ? startedAt.plusMinutes(10)
                : null;

        UUID instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', 1, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                versionId,
                assignmentId,
                startedAt,
                completedAt,
                status,
                answered ? 1 : 0
        );

        UUID instanceQuestion = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, 1, 'Вопрос', 'text', ?)
                        RETURNING id
                        """,
                UUID.class,
                instanceId,
                versionId,
                questionId,
                withAnswer ? "answered" : "unknown"
        );

        lastSnapshotId = instanceQuestion;

        if (withAnswer) {
            jdbc.update("""
                            INSERT INTO surveys.answers
                                (instance_question_id, template_question_id, answer_kind, value_text)
                            VALUES (?, ?, 'text', 'ответ')
                            """,
                    instanceQuestion,
                    questionId
            );
        }

        return instanceId;
    }

    private boolean instanceExists(UUID id) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE id = ?",
                Integer.class,
                id
        );
        return count != null && count > 0;
    }

    private int countInstances() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instances WHERE user_id = ?",
                Integer.class,
                patientId
        );
    }

    private int snapshotCount(UUID snapshotId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_instance_questions WHERE id = ?",
                Integer.class,
                snapshotId
        );
    }

    /** Убирает сценарий целиком: ответы → снимки → прохождения → назначение. */
    private void deleteScenario() {

        if (patientId == null) {
            return;
        }

        List<UUID> instances = jdbc.queryForList(
                "SELECT id FROM surveys.survey_instances WHERE user_id = ?",
                UUID.class,
                patientId
        );

        for (UUID instance : instances) {
            jdbc.update("""
                            DELETE FROM surveys.answers a
                             USING surveys.survey_instance_questions q
                             WHERE q.id = a.instance_question_id
                               AND q.instance_id = ?
                            """,
                    instance
            );
            jdbc.update("DELETE FROM surveys.survey_instance_questions WHERE instance_id = ?", instance);
        }

        jdbc.update("DELETE FROM surveys.survey_instances WHERE user_id = ?", patientId);
        jdbc.update("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id = ?", assignmentId);
        jdbc.update("DELETE FROM surveys.survey_assignments WHERE id = ?", assignmentId);
        jdbc.update("DELETE FROM surveys.survey_template_questions WHERE id = ?", questionId);
        jdbc.update("DELETE FROM surveys.survey_template_versions WHERE id = ?", versionId);
        jdbc.update("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
        jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);

        patientId = null;
        templateId = null;
        versionId = null;
        questionId = null;
        assignmentId = null;
    }
}
