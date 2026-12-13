package org.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Проверка схемы до создания контекста (P0: пустая БД больше не даёт
 * «зелёный» старт).
 *
 * Тест держит четыре правила: полная схема пропускается без ошибок,
 * отсутствующие объекты останавливают старт с понятным человеческим
 * текстом, недоступная БД тоже, а ошибка самого кода не выдаётся за
 * недоступную БД. Соединение с БД подменено набором объектов — живая
 * БД для теста не нужна.
 */
class SchemaVerifierTest {

    private static final String URL = "jdbc:postgresql://localhost:5432/healthdiary_schema_check_start";

    private static SchemaVerifier withProbe(SchemaVerifier.SchemaProbe probe) {
        return new SchemaVerifier((url, user, password) -> probe);
    }

    /** Полный набор объектов: таблицы + объекты и индексы миграций 16–44. */
    private static FakeProbe completeSchema() {
        FakeProbe probe = new FakeProbe();
        probe.tables.addAll(SchemaVerifier.REQUIRED_TABLES);
        // В REQUIRED_MIGRATION_OBJECTS лежат и колонки, и таблицы, и вьюха. Вид
        // объекта определяем тем же правилом, что и сама проверка (isColumn:
        // два разделителя — колонка), иначе список таблиц приходится дублировать
        // руками и он отстаёт от миграций (так и разошлось на 26).
        for (String object : SchemaVerifier.REQUIRED_MIGRATION_OBJECTS) {
            if (SchemaVerifier.isColumn(object)) {
                probe.columns.add(object);
            } else {
                probe.tables.add(object);
            }
        }
        probe.indexes.addAll(SchemaVerifier.REQUIRED_MIGRATION_INDEXES);
        return probe;
    }

    @Test
    void acceptsCompleteSchema() {
        FakeProbe probe = completeSchema();

        withProbe(probe).verify(URL, "postgres", "12345");

        assertEquals(
                SchemaVerifier.REQUIRED_TABLES.size() + SchemaVerifier.REQUIRED_MIGRATION_OBJECTS.size()
                        + SchemaVerifier.REQUIRED_MIGRATION_INDEXES.size(),
                probe.checks,
                "Проверяются все заявленные объекты"
        );
        assertTrue(probe.closed, "Соединение проверки закрывается всегда");
    }

    @Test
    void stopsStartupWhenTablesAreMissing() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("users.credentials");
        probe.tables.remove("surveys.survey_instances");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        String message = e.getMessage();
        assertTrue(message.startsWith("База не инициализирована"), message);
        assertTrue(message.contains("users.credentials (таблица)"), message);
        assertTrue(message.contains("surveys.survey_instances (таблица)"), message);
        assertTrue(message.contains("db/schema_current.sql"), message);
        assertTrue(message.contains("миграции 16–44"), message);
        assertTrue(message.contains("db/README.md"), message);
        assertTrue(message.contains(URL), message);
        assertFalse(message.toLowerCase().contains("select "), "В тексте не должно быть SQL");
        assertTrue(probe.closed, "Соединение закрывается и при ошибке схемы");
    }

    @Test
    void stopsStartupOnOldSchemaWithoutMigrationObjects() {
        FakeProbe probe = completeSchema();
        // Существующая база до миграции 22: таблица sessions есть, колонки нет.
        probe.columns.remove("users.sessions.token_hash");
        // ...и до миграции 19: таблицы кодов доступа нет.
        probe.tables.remove("surveys.survey_access_codes");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("users.sessions.token_hash (колонка)"), e.getMessage());
        assertTrue(
                e.getMessage().contains("surveys.survey_access_codes (таблица)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("db/schema_current.sql"), e.getMessage());
    }

    /**
     * Миграция 38: колонки абсолютного порога «низкого» балла нет — старт
     * отклоняется. Её читают открытие опроса в конструкторе, генератор
     * прохождений и копия опроса; без колонки они падали бы на «column не
     * существует», а порог молча терялся бы.
     */
    @Test
    void stopsStartupWithoutRepeatLowScoreAbsoluteColumn() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("surveys.survey_templates.repeat_low_score_absolute");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains(
                        "surveys.survey_templates.repeat_low_score_absolute (колонка)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * v197: база, где заметки уже есть, но без колонки даты приёма
     * (миграция 25 не применена), останавливает старт понятным текстом —
     * иначе POST заметки падал бы 500 на недостающей колонке.
     */
    @Test
    void stopsStartupWithoutNoteVisitDateColumn() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("surveys.clinician_patient_notes.next_visit_date");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.clinician_patient_notes.next_visit_date (колонка)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 27: вьюхи {@code surveys.v_survey_card} нет — старт отклоняется,
     * иначе SurveyCardRepository падал бы на «relation не существует».
     */
    @Test
    void stopsStartupWithoutSurveyCardView() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("surveys.v_survey_card");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("surveys.v_survey_card (таблица)"), e.getMessage());
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 28: колонок blind-индекса имени/фамилии нет — старт отклоняется.
     * Точный поиск пациента по имени/фамилии опирается на name_hash/surname_hash.
     */
    @Test
    void stopsStartupWithoutNameHashColumns() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("users.users.name_hash");
        probe.columns.remove("users.users.surname_hash");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("users.users.name_hash (колонка)"), e.getMessage());
        assertTrue(e.getMessage().contains("users.users.surname_hash (колонка)"), e.getMessage());
    }

    /**
     * Миграция 28: колонки есть, а частичных индексов нет — старт тоже
     * отклоняется: точный поиск по равенству хэша без индекса даёт полный
     * скан users.users.
     */
    @Test
    void stopsStartupWithoutNameHashIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_users_name_hash");
        probe.indexes.remove("users.idx_users_surname_hash");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("users.idx_users_name_hash (индекс)"), e.getMessage());
        assertTrue(e.getMessage().contains("users.idx_users_surname_hash (индекс)"), e.getMessage());
    }

    /**
     * Миграция 29: колонок автора ответа нет — старт отклоняется. Иначе
     * запись ответа (SurveyService) и чтение кабинета врача (ClinicianService)
     * падали бы на «column не существует».
     */
    @Test
    void stopsStartupWithoutAnswerAuthorColumns() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("surveys.answers.author_account_id");
        probe.columns.remove("surveys.answers.source");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("surveys.answers.author_account_id (колонка)"), e.getMessage());
        assertTrue(e.getMessage().contains("surveys.answers.source (колонка)"), e.getMessage());
    }

    /**
     * Миграция 30: таблицы «скрытых пациентов» нет — старт отклоняется.
     * Список пациентов кабинета и аналитика читают её на каждом запросе.
     */
    @Test
    void stopsStartupWithoutHiddenPatientsTable() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("users.clinician_hidden_patients");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.clinician_hidden_patients (таблица)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /** Миграция 30: таблица есть, индекса по врачу нет — тоже отказ до старта. */
    @Test
    void stopsStartupWithoutHiddenPatientsIndex() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_hidden_patients_clinician");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.idx_hidden_patients_clinician (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 31: таблиц «моих пациентов» и ленты кабинета нет — старт
     * отклоняется. Их читают список пациентов, аналитика и запись истории на
     * каждом сохранении ответов, поэтому недомигрированная база иначе падала
     * бы на «relation не существует».
     */
    @Test
    void stopsStartupWithoutClinicianPatientsTables() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("users.clinician_patients");
        probe.tables.remove("users.clinician_history");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("users.clinician_patients (таблица)"), e.getMessage());
        assertTrue(e.getMessage().contains("users.clinician_history (таблица)"), e.getMessage());
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 31: таблицы есть, индексов нет — отказ до старта. Фильтр
     * «пациенты этого врача» и лента по времени без индексов означали бы
     * полный скан на каждом открытии кабинета.
     */
    @Test
    void stopsStartupWithoutClinicianPatientsIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_clinician_patients_clinician");
        probe.indexes.remove("users.idx_clinician_history_clinician_time");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.idx_clinician_patients_clinician (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("users.idx_clinician_history_clinician_time (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 32: индексов под датовые запросы статистики нет — отказ до
     * старта. Без них выгрузка прохождений по шаблону, назначений по шаблону
     * и ответов по вопросу шла бы seq scan'ом.
     */
    @Test
    void stopsStartupWithoutStatisticsIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("surveys.idx_instances_template");
        probe.indexes.remove("surveys.idx_assignments_template");
        probe.indexes.remove("surveys.idx_answers_template_question");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.idx_instances_template (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.idx_assignments_template (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.idx_answers_template_question (индекс)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 34: таблицы журнала панели супер-администратора нет — старт
     * отклоняется. Без неё не работает ни вход в панель (запись
     * {@code login}), ни удаление пользователя: запись журнала идёт в той же
     * транзакции, поэтому отсутствие таблицы означало бы 500 на каждом
     * действии администратора.
     */
    @Test
    void stopsStartupWithoutAdminAuditLog() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("users.admin_audit_log");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("users.admin_audit_log (таблица)"), e.getMessage());
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /** Миграция 34: журнал есть, индекса ленты нет — тоже отказ до старта. */
    @Test
    void stopsStartupWithoutAdminAuditIndex() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_admin_audit_created_at");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.idx_admin_audit_created_at (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 35: колонок адаптивного режима нет — старт отклоняется. Их
     * читают кабинет конструктора (настройки опроса) и генератор прохождений;
     * без них запросы падали бы на «column не существует».
     */
    @Test
    void stopsStartupWithoutAdaptiveRepeatColumns() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("surveys.survey_templates.repeat_mode");
        probe.columns.remove("surveys.survey_instances.repeat_type");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("surveys.survey_templates.repeat_mode (колонка)"), e.getMessage());
        assertTrue(e.getMessage().contains("surveys.survey_instances.repeat_type (колонка)"), e.getMessage());
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /** Миграция 36: журнал есть, индекса внешнего ключа actor нет. */
    @Test
    void stopsStartupWithoutAdminAuditActorIndex() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_admin_audit_actor");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.idx_admin_audit_actor (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 36: индекса поиска последнего полного прохождения нет
     * (или остался старый индекс миграции 35, который заменён).
     */
    @Test
    void stopsStartupWithoutAdaptiveRepeatIndex() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("surveys.idx_instances_repeat_completed");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.idx_instances_repeat_completed (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 37: таблицы уведомлений пациента нет — старт отклоняется.
     * Её читают GET /api/notifications, отметка о прочтении и счётчик
     * непрочитанных; без таблицы лента пациента отвечала бы 500.
     */
    @Test
    void stopsStartupWithoutPatientNotificationsTable() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("surveys.patient_notifications");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.patient_notifications (таблица)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 37: колонок следа архивации нет — старт отклоняется.
     * DELETE /api/constructor/surveys/{id} пишет дату, причину и автора
     * остановки; без колонок удаление падало бы 500 на «column не существует».
     */
    @Test
    void stopsStartupWithoutSurveyArchiveColumns() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("surveys.survey_templates.archived_at");
        probe.columns.remove("surveys.survey_templates.archive_reason");
        probe.columns.remove("surveys.survey_templates.archived_by_account_id");
        probe.columns.remove("surveys.survey_assignments.ended_at");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.survey_templates.archived_at (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.survey_templates.archive_reason (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.survey_templates.archived_by_account_id (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.survey_assignments.ended_at (колонка)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 37: таблица уведомлений есть, индексов ленты и счётчика
     * непрочитанных нет — тоже отказ до старта: лента сортировала бы все
     * уведомления всех пациентов, а unread считался бы полным сканом.
     */
    @Test
    void stopsStartupWithoutPatientNotificationIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("surveys.idx_patient_notifications_patient_created");
        probe.indexes.remove("surveys.idx_patient_notifications_patient_unread");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("surveys.idx_patient_notifications_patient_created (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("surveys.idx_patient_notifications_patient_unread (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 41: таблицы принятых отчётов об ошибках нет — старт
     * отклоняется. Приём {@code POST /api/telemetry/errors} писал бы в
     * несуществующую таблицу, то есть отвечал бы 500 на каждом падении
     * тестового приложения — ровно тогда, когда отчёт нужнее всего.
     */
    @Test
    void stopsStartupWithoutTelemetryTable() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("ops.telemetry_errors");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("ops.telemetry_errors (таблица)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 41: таблица отчётов есть, а индексов ленты и разбора одной
     * установки нет — тоже отказ до старта: разбор падений шёл бы полным
     * сканом растущей таблицы отчётов.
     */
    @Test
    void stopsStartupWithoutTelemetryIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("ops.idx_telemetry_errors_received_at");
        probe.indexes.remove("ops.idx_telemetry_errors_kind_received_at");
        probe.indexes.remove("ops.idx_telemetry_errors_client_received_at");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("ops.idx_telemetry_errors_received_at (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("ops.idx_telemetry_errors_kind_received_at (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("ops.idx_telemetry_errors_client_received_at (индекс)"),
                e.getMessage()
        );
    }

    /**
     * Миграция 44: колонок согласия пациента нет — старт отклоняется. Список
     * «Мои пациенты», карточка, опросы, статистика и заметки читают
     * {@code status}: без колонки они падали бы на «column не существует», а
     * без статуса врач видел бы пациента, который запрос не подтвердил.
     */
    @Test
    void stopsStartupWithoutPatientConsentColumns() {
        FakeProbe probe = completeSchema();
        probe.columns.remove("users.clinician_patients.status");
        probe.columns.remove("users.clinician_patients.id");
        probe.columns.remove("users.clinician_patients.requested_at");
        probe.columns.remove("users.clinician_patients.responded_at");
        probe.columns.remove("users.clinician_patients.requested_by_account_id");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.clinician_patients.status (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("users.clinician_patients.id (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("users.clinician_patients.requested_at (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("users.clinician_patients.responded_at (колонка)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains(
                        "users.clinician_patients.requested_by_account_id (колонка)"),
                e.getMessage()
        );
        assertTrue(e.getMessage().contains("миграции 16–44"), e.getMessage());
    }

    /**
     * Миграция 44: колонки согласия есть, а индексов нет — отказ до старта.
     * Без уникального id запроса пациент подтверждал бы «не тот» запрос, а
     * «мои врачи» и «запросы ко мне» шли бы полным сканом таблицы.
     */
    @Test
    void stopsStartupWithoutPatientConsentIndexes() {
        FakeProbe probe = completeSchema();
        probe.indexes.remove("users.idx_clinician_patients_request_id");
        probe.indexes.remove("users.idx_clinician_patients_patient_status");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertTrue(
                e.getMessage().contains("users.idx_clinician_patients_request_id (индекс)"),
                e.getMessage()
        );
        assertTrue(
                e.getMessage().contains("users.idx_clinician_patients_patient_status (индекс)"),
                e.getMessage()
        );
    }

    @Test
    void stopsStartupWhenDatabaseIsUnavailable() {
        SchemaVerifier verifier = new SchemaVerifier((url, user, password) -> {
            throw new SQLException("Connection to localhost:5499 refused");
        });

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> verifier.verify(URL, "postgres", "12345")
        );

        assertTrue(e.getMessage().startsWith("База данных недоступна"), e.getMessage());
        assertTrue(e.getMessage().contains(URL), e.getMessage());
        assertFalse(e.getMessage().toLowerCase().contains("select "), "В тексте не должно быть SQL");
        assertTrue(e.getCause() instanceof SQLException, "Причина сохраняется для стека в логе");
    }

    /** Ошибка в коде проверки не маскируется под недоступную БД. */
    @Test
    void rethrowsProgrammingError() {
        FakeProbe probe = new FakeProbe() {
            @Override
            public boolean tableExists(String qualifiedName) {
                throw new IllegalStateException("баг в проверке");
            }
        };

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(URL, "postgres", "12345")
        );

        assertEquals("баг в проверке", e.getMessage());
    }

    /** Без URL в сообщении — честная пометка, а не пустая строка. */
    @Test
    void mentionsMissingDatasourceUrl() {
        FakeProbe probe = completeSchema();
        probe.tables.remove("helper.messages");

        IllegalStateException e = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify("", "postgres", "12345")
        );

        assertTrue(e.getMessage().contains("(spring.datasource.url не задан)"), e.getMessage());
    }

    /** Имена свойств, из которых берутся реквизиты (application.properties / env). */
    @Test
    void readsDatasourceSettingsFromEnvironment() {
        List<String> opened = new ArrayList<>();
        SchemaVerifier verifier = new SchemaVerifier((url, user, password) -> {
            opened.add(url + "|" + user + "|" + password);
            return completeSchema();
        });

        GenericApplicationContext context = new GenericApplicationContext();
        ConfigurableEnvironment environment = context.getEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "spring.datasource.url", URL,
                "spring.datasource.username", "healthdiary",
                "spring.datasource.password", "secret"
        )));

        verifier.initialize(context);

        assertEquals(List.of(URL + "|healthdiary|secret"), opened);
    }

    @Test
    void identifiesObjectKind() {
        assertFalse(SchemaVerifier.isColumn("surveys.survey_access_codes"));
        assertFalse(SchemaVerifier.isColumn("surveys.v_survey_card"));
        assertTrue(SchemaVerifier.isColumn("users.accounts.email_hash"));
    }

    /** Пароль из JDBC URL вырезается перед логом и текстом исключения (SEC-23). */
    @Test
    void masksPasswordInJdbcUrl() {
        assertEquals(
                "jdbc:postgresql://healthdiary:***@localhost:5432/healthdiary",
                SchemaVerifier.maskUrlPassword("jdbc:postgresql://healthdiary:SuperSecret@localhost:5432/healthdiary")
        );
        // URL без userinfo и URL без пароля не меняются.
        assertEquals(URL, SchemaVerifier.maskUrlPassword(URL));
        assertEquals(
                "jdbc:postgresql://healthdiary@localhost:5432/healthdiary",
                SchemaVerifier.maskUrlPassword("jdbc:postgresql://healthdiary@localhost:5432/healthdiary")
        );
        // Параметры подключения после хоста сохраняются.
        assertEquals(
                "jdbc:postgresql://healthdiary:***@localhost:5432/healthdiary?sslmode=require",
                SchemaVerifier.maskUrlPassword(
                        "jdbc:postgresql://healthdiary:SuperSecret@localhost:5432/healthdiary?sslmode=require"
                )
        );
    }

    /** Пароль не попадает ни в текст ошибки схемы, ни в текст «БД недоступна». */
    @Test
    void doesNotLeakPasswordInMessages() {
        String urlWithPassword = "jdbc:postgresql://healthdiary:SuperSecret@localhost:5432/healthdiary";

        FakeProbe probe = completeSchema();
        probe.tables.remove("users.credentials");
        IllegalStateException schemaError = assertThrows(
                IllegalStateException.class,
                () -> withProbe(probe).verify(urlWithPassword, "healthdiary", "SuperSecret")
        );
        assertFalse(schemaError.getMessage().contains("SuperSecret"), schemaError.getMessage());
        assertTrue(schemaError.getMessage().contains("healthdiary:***@localhost"), schemaError.getMessage());

        SchemaVerifier unavailable = new SchemaVerifier((url, user, password) -> {
            throw new SQLException("Connection refused");
        });
        IllegalStateException dbError = assertThrows(
                IllegalStateException.class,
                () -> unavailable.verify(urlWithPassword, "healthdiary", "SuperSecret")
        );
        assertFalse(dbError.getMessage().contains("SuperSecret"), dbError.getMessage());
        assertTrue(dbError.getMessage().contains("healthdiary:***@localhost"), dbError.getMessage());
    }

    /** Замена соединения: набор существующих таблиц, колонок и индексов. */
    private static class FakeProbe implements SchemaVerifier.SchemaProbe {

        final Set<String> tables = new LinkedHashSet<>();
        final Set<String> columns = new LinkedHashSet<>();
        final Set<String> indexes = new LinkedHashSet<>();
        int checks;
        boolean closed;

        @Override
        public boolean tableExists(String qualifiedName) {
            checks++;
            return tables.contains(qualifiedName);
        }

        @Override
        public boolean columnExists(String schema, String table, String column) {
            checks++;
            return columns.contains(schema + "." + table + "." + column);
        }

        @Override
        public boolean indexExists(String schema, String index) {
            checks++;
            return indexes.contains(schema + "." + index);
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}

