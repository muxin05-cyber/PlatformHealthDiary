package org.backend;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Характеризационный интеграционный тест удаления аккаунта (волна 2c,
 * §2.5 плана).
 *
 * <h2>Зачем</h2>
 *
 * Порядок {@code DELETE} по 20+ таблицам раньше жил прямо в
 * {@code AuthService.deleteAccount}/{@code deletePatientData} (~600 строк).
 * Ошибка в порядке — 500 на удалении аккаунта, и юнит-тесты на моках
 * {@code JdbcTemplate} её не видят: они лишь проверяют, что какой-то
 * запрос был вызван. Здесь данные настоящие, а проверка — по счётчикам
 * строк до и после: после {@code DELETE /api/auth/account/{id}} с
 * паролем (204) не остаётся ни одной строки ни в одной таблице, включая
 * заметку врача, документ KB и строку медиа вместе с файлом на диске.
 *
 * <h2>Что сеется</h2>
 *
 * Аккаунт регистрируется через сам API (как реальный клиент), остальное —
 * прямыми INSERT: шаблон с опубликованной версией и двумя вопросами,
 * назначение с расписанием, прохождение с вопросами и ответом, профиль,
 * болезнь, препарат, диалог советчика с сообщением, заметка врача,
 * документ KB на свой шаблон и строка медиа с файлом в {@code app.media.dir}.
 *
 * База — только {@code healthdiary_test}. Тест убирает за собой: после
 * HTTP-удаления (транзакция коммитится сама) {@link #cleanup()} снимает
 * остатки, если тест упал раньше, и временные справочники
 * ({@code helper.kb_file_formats}), которых в базе могло не быть.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AccountDeletionIT {

    private static final String PASSWORD = "ItAccount12345";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    /** Директория медиа — та же, что у приложения (по умолчанию {@code ./media}). */
    @Value("${app.media.dir:./media}")
    private String mediaDir;

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    private String accountId;
    private UUID accountUuid;
    private UUID patientId;

    private UUID templateId;
    private UUID versionId;
    private final List<UUID> questionIds = new ArrayList<>();
    private UUID assignmentId;
    private UUID instanceId;
    private final List<UUID> instanceQuestionIds = new ArrayList<>();
    private UUID conversationId;
    private UUID kbDocumentId;
    private UUID mediaId;

    private String email;

    /** Имя файла медиа в {@code app.media.dir}: удаляется после коммита. */
    private String mediaStorageKey;

    /** Справочник {@code .txt} создаём, только если его не было: потом уберём. */
    private boolean createdTxtFormat;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test), "
                        + "как AuthProfileIT: см. application-test.properties")
                .doesNotEndWith("/DB");

        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Аккаунт — через настоящий API: credentials, роли, связь и сессия
        // создаются тем же кодом, что и у клиента.
        String random = UUID.randomUUID().toString();
        email = "it_del_" + random.substring(0, 8) + "@test.ru";

        ResponseEntity<Map> register = rest.postForEntity(
                base() + "/api/auth/register",
                Map.of(
                        "id", random,
                        "email", email,
                        "password", PASSWORD,
                        "displayName", "IT Delete"
                ),
                Map.class
        );

        assertThat(register.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(register.getBody()).doesNotContainKey("token");

        // Регистрация токена не выдаёт: идентификатор и токен — из входа.
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);

        accountId = (String) login.getBody().get("accountId");
        accountUuid = UUID.fromString(accountId);

        patientId = jdbc.queryForObject(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?",
                UUID.class,
                accountUuid
        );

        seedSurveyData();
        seedPatientData();
        seedKbDocument();
        seedMedia();
    }

    /**
     * Удаление аккаунта через API: 204, строк не осталось, файл медиа
     * удалён после коммита.
     */
    @Test
    void deleteAccountRemovesEverythingAndReturns204() {
        // До удаления строки на месте — иначе проверка «пусто после» ничего не значит.
        assertThat(count("SELECT count(*) FROM surveys.survey_templates WHERE id = ?", templateId))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM helper.kb_documents WHERE id = ?", kbDocumentId))
                .isEqualTo(1);
        assertThat(mediaFile().toFile()).exists();

        String deleteToken = loginToken();

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(deleteToken);

        ResponseEntity<Void> delete = rest.exchange(
                base() + "/api/auth/account/" + accountId,
                HttpMethod.DELETE,
                new HttpEntity<>(Map.of("password", PASSWORD), headers),
                Void.class
        );

        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // Учётка и сессии.
        assertThat(count("SELECT count(*) FROM users.accounts WHERE id = ?", accountUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.credentials WHERE account_id = ?", accountUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.sessions WHERE account_id = ?", accountUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.account_roles WHERE account_id = ?", accountUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.account_patient_links WHERE account_id = ?", accountUuid)).isZero();
        assertThat(count("SELECT count(*) FROM users.doctor_profiles WHERE account_id = ?", accountUuid)).isZero();

        // Пациент, профиль, болезни, препараты, история советчика.
        assertThat(count("SELECT count(*) FROM users.users WHERE id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_profiles WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_diseases WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM users.patient_medications WHERE patient_id = ?", patientId)).isZero();
        assertThat(count("SELECT count(*) FROM helper.conversations WHERE id = ?", conversationId)).isZero();
        assertThat(count("SELECT count(*) FROM helper.messages WHERE conversation_id = ?", conversationId)).isZero();

        // Опрос, его дерево, прохождение и ответ.
        assertThat(count("SELECT count(*) FROM surveys.survey_templates WHERE id = ?", templateId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_template_versions WHERE survey_template_id = ?", templateId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_template_questions WHERE template_version_id = ?", versionId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_question_options WHERE template_question_id IN (?, ?)",
                questionIds.get(0), questionIds.get(1))).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_assignments WHERE id = ?", assignmentId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_assignment_schedules WHERE assignment_id = ?", assignmentId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_instances WHERE id = ?", instanceId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.survey_instance_questions WHERE instance_id = ?", instanceId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.answers WHERE instance_question_id = ?",
                instanceQuestionIds.get(0))).isZero();

        // Заметка врача по пациенту уходит каскадом вместе со строкой users.
        assertThat(count("SELECT count(*) FROM surveys.clinician_patient_notes WHERE patient_id = ?", patientId)).isZero();

        // Документ KB удалён вместе с шаблоном, строка медиа — с файлом.
        assertThat(count("SELECT count(*) FROM helper.kb_documents WHERE id = ?", kbDocumentId)).isZero();
        assertThat(count("SELECT count(*) FROM surveys.media_assets WHERE id = ?", mediaId)).isZero();
        assertThat(mediaFile().toFile())
                .as("Файл медиа удаляется после коммита, а не до него")
                .doesNotExist();

        // Сессия больше не работает: аккаунта нет, вход по нему невозможен.
        HttpHeaders stale = new HttpHeaders();
        stale.setBearerAuth(deleteToken);

        ResponseEntity<Map> profile = rest.exchange(
                base() + "/api/profile/" + accountId,
                HttpMethod.GET,
                new HttpEntity<>(stale),
                Map.class
        );
        assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private void seedSurveyData() {
        templateId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             created_by_account_id)
                        VALUES ('ИТ Удаление аккаунта', 'other', 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                accountUuid
        );

        versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             status, respondent_code, published_at, created_by_account_id)
                        VALUES (?, 1, 'ИТ Удаление v1', 'other', 'published', 'patient', now(), ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                accountUuid
        );

        for (int i = 1; i <= 2; i++) {
            UUID questionId = jdbc.queryForObject("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, question_code, question_text_snapshot,
                                 question_type_code, order_number)
                            VALUES (?, ?, ?, 'text', ?)
                            RETURNING id
                            """,
                    UUID.class,
                    versionId,
                    "Q" + i,
                    "Вопрос " + i,
                    i
            );

            questionIds.add(questionId);

            jdbc.update("""
                            INSERT INTO surveys.survey_question_options
                                (template_question_id, option_code, label, order_number)
                            VALUES (?, ?, ?, 1)
                            """,
                    questionId,
                    "O" + i,
                    "Вариант " + i
            );
        }

        assignmentId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, is_active,
                             assigned_by_account_id)
                        VALUES (?, ?, 'latest_published', true, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                accountUuid
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, 'daily', TIME '09:00', 'Europe/Moscow', true)
                        """,
                assignmentId
        );

        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);

        instanceId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, 'completed', 'complete', 2, 1)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                versionId,
                assignmentId,
                startedAt
        );

        for (int i = 0; i < questionIds.size(); i++) {
            UUID instanceQuestionId = jdbc.queryForObject("""
                            INSERT INTO surveys.survey_instance_questions
                                (instance_id, template_version_id, template_question_id,
                                 occurrence_number, order_number, question_text_snapshot,
                                 question_type_snapshot, display_status)
                            VALUES (?, ?, ?, 1, ?, ?, 'text', 'answered')
                            RETURNING id
                            """,
                    UUID.class,
                    instanceId,
                    versionId,
                    questionIds.get(i),
                    i + 1,
                    "Вопрос " + (i + 1)
            );

            instanceQuestionIds.add(instanceQuestionId);

            jdbc.update("""
                            INSERT INTO surveys.answers
                                (instance_question_id, template_question_id, answer_kind,
                                 value_text, answered_at)
                            VALUES (?, ?, 'text', 'ИТ-ответ', ?)
                            """,
                    instanceQuestionId,
                    questionIds.get(i),
                    startedAt.plusMinutes(5)
            );
        }

        // Заметка врача по пациенту: удаляется каскадом users.users.
        jdbc.update("""
                        INSERT INTO surveys.clinician_patient_notes
                            (clinician_account_id, patient_id, body_encrypted)
                        VALUES (?, ?, 'ИТ-заметка')
                        """,
                accountUuid,
                patientId
        );
    }

    private void seedPatientData() {
        jdbc.update("""
                        INSERT INTO users.patient_profiles (patient_id, age, health_notes)
                        VALUES (?, '40', 'ИТ')
                        ON CONFLICT (patient_id) DO NOTHING
                        """,
                patientId
        );

        jdbc.update("INSERT INTO users.patient_diseases (patient_id, disease) VALUES (?, 'ИТ-болезнь')", patientId);
        jdbc.update("INSERT INTO users.patient_medications (patient_id, name) VALUES (?, 'ИТ-препарат')", patientId);

        conversationId = jdbc.queryForObject("""
                        INSERT INTO helper.conversations (patient_id, title)
                        VALUES (?, 'ИТ-диалог')
                        RETURNING id
                        """,
                UUID.class,
                patientId
        );

        jdbc.update("""
                        INSERT INTO helper.messages (conversation_id, user_id, text, sender)
                        VALUES (?, ?, 'ИТ-сообщение', 'USER')
                        """,
                conversationId,
                patientId
        );
    }

    /** KB-документ на свой шаблон: удаляется каскадом {@code survey_templates}. */
    private void seedKbDocument() {
        createdTxtFormat = jdbc.update("""
                        INSERT INTO helper.kb_file_formats
                            (extension, mime_type, label, max_size_mb, extractor)
                        VALUES ('it_txt', 'text/plain', 'ИТ txt', 1, 'text')
                        ON CONFLICT DO NOTHING
                        """) > 0;

        kbDocumentId = jdbc.queryForObject("""
                        INSERT INTO helper.kb_documents
                            (survey_template_id, survey_version_id, title, file_name,
                             mime_type, extension, size_bytes, storage_key, sha256,
                             uploaded_by)
                        VALUES (?, ?, 'ИТ документ', 'it.txt', 'text/plain', 'it_txt',
                                12, 'it-account-deletion-kb.txt',
                                encode(sha256('ИТ документ'::bytea), 'hex'), ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                versionId,
                accountUuid
        );
    }

    /** Строка медиа шаблона + файл на диске: файл удаляется после коммита. */
    private void seedMedia() {
        mediaId = jdbc.queryForObject("""
                        INSERT INTO surveys.media_assets
                            (owner_kind, owner_id, mime_type, byte_size, sha256,
                             storage_key, uploaded_by)
                        VALUES ('template', ?, 'image/png', 8,
                                encode(sha256(?::bytea), 'hex'), ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                UUID.randomUUID().toString(),
                mediaStorageKey = "it-account-deletion-" + UUID.randomUUID() + ".png",
                accountUuid
        );

        try {
            Path file = mediaFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, "ИТ-медиа", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось создать файл медиа: " + e.getMessage(), e);
        }
    }

    // ── Мелочи ──────────────────────────────────────────────────────

    private String base() {
        return "http://localhost:" + port;
    }

    private String loginToken() {
        ResponseEntity<Map> login = rest.postForEntity(
                base() + "/api/auth/login",
                Map.of("email", email, "password", PASSWORD),
                Map.class
        );

        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) login.getBody().get("token");
    }

    private Path mediaFile() {
        return Paths.get(mediaDir).toAbsolutePath().normalize().resolve(mediaStorageKey);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    /**
     * Уборка за собой. После успешного HTTP-удаления всех строк уже нет —
     * вызовы ниже ничего не находят. Если тест упал раньше, они снимают
     * остатки в порядке, обратном FK, и не мешают друг другу: сбой одного
     * оператора не останавливает остальные.
     */
    @AfterEach
    void cleanup() {
        // Журнал панели (миграция 34): удаление своего аккаунта пишет
        // delete_account. FK нет — строку снимаем явно, иначе она осталась бы
        // в healthdiary_test навсегда.
        sweep("DELETE FROM users.admin_audit_log "
                + "WHERE target_account_id = ? OR actor_account_id = ?", accountUuid, accountUuid);

        sweep("DELETE FROM surveys.survey_answer_option_selections s "
                + "USING surveys.answers a WHERE s.answer_id = a.id AND a.instance_question_id IN "
                + "(SELECT id FROM surveys.survey_instance_questions WHERE instance_id = ?)", instanceId);

        sweep("DELETE FROM surveys.answers WHERE instance_question_id IN "
                + "(SELECT id FROM surveys.survey_instance_questions WHERE instance_id = ?)", instanceId);

        sweep("DELETE FROM surveys.survey_instance_questions WHERE instance_id = ?", instanceId);
        sweep("DELETE FROM surveys.survey_instances WHERE id = ?", instanceId);
        sweep("DELETE FROM surveys.survey_assignment_schedules WHERE assignment_id = ?", assignmentId);
        sweep("DELETE FROM surveys.survey_assignments WHERE id = ?", assignmentId);

        sweep("DELETE FROM helper.messages WHERE conversation_id = ?", conversationId);
        sweep("DELETE FROM helper.conversations WHERE id = ?", conversationId);

        sweep("DELETE FROM surveys.clinician_patient_notes WHERE patient_id = ?", patientId);
        sweep("DELETE FROM users.patient_diseases WHERE patient_id = ?", patientId);
        sweep("DELETE FROM users.patient_medications WHERE patient_id = ?", patientId);
        sweep("DELETE FROM users.patient_profiles WHERE patient_id = ?", patientId);
        sweep("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);

        sweep("DELETE FROM helper.kb_documents WHERE id = ?", kbDocumentId);
        sweep("DELETE FROM surveys.media_assets WHERE id = ?", mediaId);

        for (UUID questionId : questionIds) {
            sweep("DELETE FROM surveys.survey_question_options WHERE template_question_id = ?", questionId);
        }

        sweep("DELETE FROM surveys.survey_template_questions WHERE template_version_id = ?", versionId);
        sweep("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?", templateId);
        // Триггер аудита пишет строку журнала и на удаление версии, поэтому
        // журнал чистится после версий, а не до них.
        sweep("DELETE FROM surveys.definition_changes WHERE survey_template_version_id = ?", versionId);
        sweep("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);

        sweep("DELETE FROM users.users WHERE id = ?", patientId);

        sweep("DELETE FROM users.sessions WHERE account_id = ?", accountUuid);
        sweep("DELETE FROM users.credentials WHERE account_id = ?", accountUuid);
        sweep("DELETE FROM users.account_roles WHERE account_id = ?", accountUuid);
        sweep("DELETE FROM users.doctor_profiles WHERE account_id = ?", accountUuid);
        sweep("DELETE FROM users.account_patient_links WHERE account_id = ?", accountUuid);
        sweep("DELETE FROM users.accounts WHERE id = ?", accountUuid);

        if (createdTxtFormat) {
            sweep("DELETE FROM helper.kb_file_formats WHERE extension = 'it_txt'");
        }

        try {
            if (mediaStorageKey != null) {
                Files.deleteIfExists(mediaFile());
            }
        } catch (IOException ignored) {
            // Файл мог быть уже удалён вместе с аккаунтом.
        }
    }

    private void sweep(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (RuntimeException ignored) {
            // Остатки, которые уже сняты каскадом/предыдущим оператором.
        }
    }
}
