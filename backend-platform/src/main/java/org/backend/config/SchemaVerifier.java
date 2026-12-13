package org.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Проверка схемы БД до создания Spring-контекста (P0: «пустая БД даёт
 * зелёный старт, а все запросы — 500 с SQL в теле»).
 *
 * На неинициализированной базе приложение раньше поднималось, писало
 * «Started Main in …» и отвечало на запросы 500 с текстом SQL. Теперь
 * ключевые объекты схемы проверяются до того, как создадутся бины, JPA
 * и встроенный сервер: при их отсутствии или при недоступной БД старт
 * прерывается с понятным сообщением и кодом выхода 1, а порт не
 * открывается вовсе.
 *
 * Вызов — {@link ApplicationContextInitializer} (регистрация в
 * {@code META-INF/spring.factories}), поэтому проверка идёт раньше JPA:
 * Hibernate при инициализации сам подключается к БД, чтобы определить
 * диалект, и на мёртвом сервере падал бы первым с невнятным
 * «Unable to determine Dialect without JDBC metadata» — до того, как
 * приложение успело бы сказать, что база недоступна.
 *
 * Проверяется только чтение схемы ({@code to_regclass}, {@code pg_catalog}),
 * ничего не меняется. На живой БД — одна строка INFO, поведение не меняется.
 */
public class SchemaVerifier implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final Logger log = LoggerFactory.getLogger(SchemaVerifier.class);

    /** Таблицы, без которых приложение заведомо недееспособно. */
    static final List<String> REQUIRED_TABLES = List.of(
            "users.accounts",
            "users.credentials",
            "users.sessions",
            "surveys.survey_templates",
            "surveys.survey_instances",
            "surveys.media_assets",
            "helper.messages"
    );

    /**
     * Объекты, появившиеся в миграциях 16–44. Существующая, но не
     * домойденная база внешне выглядит рабочей: вход и чтение части
     * данных проходят, а всё остальное падает на SQL о недостающей
     * колонке. Такие базы надо отличать от пустых.
     *
     * В списке и колонки, и таблицы, и вьюха. Вид объекта определяет
     * {@link #isColumn}: два разделителя — колонка, одна точка — таблица
     * или вьюха (обе проверяются {@code to_regclass}, который видит вьюхи).
     */
    static final List<String> REQUIRED_MIGRATION_OBJECTS = List.of(
            "users.accounts.email_hash",
            "users.sessions.token_hash",
            "surveys.answers.client_id",
            "surveys.survey_access_codes",
            "users.patient_profiles.updated_at",
            "surveys.survey_templates.public_id",
            "surveys.clinician_favorites",
            "surveys.clinician_survey_grants",
            "users.doctor_profiles",
            "surveys.clinician_patient_notes",
            "surveys.clinician_patient_notes.next_visit_date",
            "surveys.clinician_patient_visits",
            // 26_kb_documents.sql — база знаний (docs/rag-agent-design.md, §9):
            // форматы, документы и канонические чанки.
            "helper.kb_file_formats",
            "helper.kb_documents",
            "helper.kb_documents.survey_template_id",
            "helper.kb_chunks",
            "helper.kb_chunks.tsv",
            // 27_survey_card.sql — единая карточка опроса. Вьюха (одна точка,
            // isColumn её колонкой не считает) — читается SurveyCardRepository
            // и SurveyUsageRepository, отсутствие даёт SQL «relation не существует».
            "surveys.v_survey_card",
            // 28_patient_name_hash.sql — blind index поиска пациента по
            // имени/фамилии (HMAC-SHA256, ключ app.crypto.email-hash-key).
            "users.users.name_hash",
            "users.users.surname_hash",
            // 29_answer_author.sql — автор ответа (кто сохранил: пациент или врач).
            // Кабинет врача читает source/author_account_id у последнего ответа,
            // а SurveyService пишет их при сохранении; отсутствие колонок дало бы
            // SQL «column не существует» на каждой записи/чтении ответа.
            "surveys.answers.author_account_id",
            "surveys.answers.source",
            // 30_clinician_hidden_patients.sql — «скрытые пациенты» врача.
            // Список пациентов кабинета и аналитика читают эту таблицу
            // (NOT EXISTS по clinician_account_id), поэтому её отсутствие
            // дало бы SQL «relation не существует» на каждом открытии списка.
            "users.clinician_hidden_patients",
            // 31_clinician_patients.sql — «мои пациенты» врача и лента событий
            // кабинета. Список GET /api/clinician/patients, аналитика и запись
            // истории (заметка, завершённое прохождение) читают эти таблицы,
            // поэтому их отсутствие дало бы SQL «relation не существует» на
            // каждом открытии кабинета и на каждом сохранении ответов.
            "users.clinician_patients",
            "users.clinician_history",
            // 34_superadmin.sql — панель супер-администратора: роль superadmin
            // в users.account_roles (CHECK account_roles_role_code_check) и
            // журнал действий. Таблица обязательна: без неё не работает ни
            // жёсткое удаление пользователя (запись delete_patient/delete_doctor
            // идёт в той же транзакции), ни GET /api/superadmin/audit.
            "users.admin_audit_log",
            // 35_adaptive_repeat.sql — адаптивные повторные прохождения.
            // Настройки режима читает кабинет конструктора при открытии опроса
            // (GET /api/constructor/surveys/{id}) и генератор прохождений;
            // тип прохождения пишут генератор и читают списки/история/кабинет.
            // Без колонок эти запросы падали бы на «column не существует».
            "surveys.survey_templates.repeat_mode",
            "surveys.survey_templates.repeat_cycle_days",
            "surveys.survey_templates.repeat_low_score_percent",
            "surveys.survey_instances.repeat_type",
            // 37_survey_archive_notifications.sql — остановка опроса врачом
            // с причиной и лента уведомлений пациента.
            // DELETE /api/constructor/surveys/{id} пишет archived_at,
            // archive_reason и archived_by_account_id: без колонок удаление
            // падало бы на «column не существует» (500), а причина и автор
            // остановки терялись бы. Таблицу читают GET /api/notifications,
            // отметка о прочтении и счётчик непрочитанных — без неё лента
            // пациента давала бы «relation не существует».
            "surveys.survey_templates.archived_at",
            "surveys.survey_templates.archive_reason",
            "surveys.survey_templates.archived_by_account_id",
            // ... и фактическое окончание назначения: остановка опроса пишет
            // ended_at (не путать с плановым ends_at), без колонки DELETE
            // падал бы на «column не существует».
            "surveys.survey_assignments.ended_at",
            "surveys.patient_notifications",
            // 38_repeat_absolute_threshold.sql — порог «низкого» балла в
            // абсолютных единицах шкалы. Колонку читает сохранение и открытие
            // опроса в конструкторе (GET /api/constructor/surveys/{id}),
            // генератор прохождений и копия опроса: без неё эти запросы падали
            // бы на «column не существует», а абсолютный порог молча терялся.
            // Колонка nullable — здесь проверяется только её наличие.
            "surveys.survey_templates.repeat_low_score_absolute",
            // 40_plan_block_id.sql — связь прохождения с блоком плана
            // таймлайна. Генератор пишет plan_block_id при создании
            // прохождения по плану, а блок периода с sourceTestId читает по
            // нему ответы тест-блока (SurveyRepeatSelector): без колонки оба
            // запроса падали бы на «column не существует», то есть не работал
            // бы ни генератор, ни отбор по ответам тестирования.
            "surveys.survey_instances.plan_block_id",
            // 41_telemetry_errors.sql — приём анонимных отчётов об ошибках
            // тестового мобильного приложения (POST /api/telemetry/errors) и их
            // ручной разбор панелью (GET /api/telemetry/errors, роль
            // superadmin). Без таблицы приём отвечал бы 500 «relation не
            // существует» на каждом падении приложения, то есть ровно тогда,
            // когда отчёт нужнее всего.
            "ops.telemetry_errors",
            // 44_clinician_patient_consent.sql — согласие пациента на
            // добавление врача. Список «Мои пациенты», карточка, опросы,
            // статистика и заметки читают status: без колонки кабинет падал бы
            // на «column не существует», а без проверки статуса врач видел бы
            // данные пациента, который запрос не подтвердил. id адресует запрос
            // (approve/decline), requested_at/responded_at — даты запроса и
            // ответа («пациент у врача с …»), requested_by_account_id — автор
            // запроса. Колонки nullable, кроме status/id/requested_at: здесь
            // проверяется только их наличие.
            "users.clinician_patients.status",
            "users.clinician_patients.id",
            "users.clinician_patients.requested_at",
            "users.clinician_patients.responded_at",
            "users.clinician_patients.requested_by_account_id"
    );

    /**
     * Индексы, которые обязаны быть на месте (миграции 28, 30, 31, 32, 34, 36, 37, 41 и 44).
     *
     * Проверяются отдельно от таблиц/колонок: колонки {@code name_hash}/
     * {@code surname_hash} могут быть на месте, а индексы — нет, и тогда
     * точный поиск {@code name_hash = ?} превращается в полный скан
     * {@code users.users}. Такую базу тоже надо отсечь до старта. Индекс
     * {@code users.idx_hidden_patients_clinician} (миграция 30) проверяется
     * по той же причине: фильтр «скрытые этого врача» стоит в списке
     * пациентов и в аналитике. Индексы миграции 31 — фильтр «пациенты этого
     * врача» (список кабинета и аналитика) и лента событий по времени.
     * Индексы миграции 32 (датовые запросы статистики) — без них выгрузка
     * прохождений по шаблону, назначений по шаблону и ответов по вопросу
     * шла бы seq scan'ом. Миграция 36 добавила индекс внешнего ключа журнала
     * панели (ON DELETE SET NULL без него сканирует журнал) и заменила
     * индекс поиска последнего полного прохождения на упорядоченный по
     * completed_at. Индексы миграции 44 — уникальный id запроса согласия
     * (approve/decline по нему) и список «мои врачи»/«запросы ко мне» по
     * паре «пациент + статус».
     */
    static final List<String> REQUIRED_MIGRATION_INDEXES = List.of(
            "users.idx_users_name_hash",
            "users.idx_users_surname_hash",
            "users.idx_hidden_patients_clinician",
            "users.idx_clinician_patients_clinician",
            "users.idx_clinician_history_clinician_time",
            "surveys.idx_instances_template",
            "surveys.idx_assignments_template",
            "surveys.idx_answers_template_question",
            // 34_superadmin.sql — лента журнала панели «последние записи
            // сверху». Без индекса GET /api/superadmin/audit сортировал бы
            // весь журнал целиком, а он растёт с каждым входом в панель.
            "users.idx_admin_audit_created_at",
            // 36_audit_repeat_indexes.sql — FK actor_account_id с
            // ON DELETE SET NULL: без индекса удаление аккаунта сканирует
            // весь журнал панели, чтобы обнулить ссылки.
            "users.idx_admin_audit_actor",
            // 36_audit_repeat_indexes.sql — поиск последнего завершённого
            // полного прохождения при каждом создании прохождения (генератор
            // расписания). Индекс миграции 35 (по started_at) заменён им:
            // те же ведущие колонки и предикат, порядок — completed_at DESC.
            "surveys.idx_instances_repeat_completed",
            // 37_survey_archive_notifications.sql — лента пациента и счётчик
            // непрочитанных. Без первого индекса GET /api/notifications
            // сортировал бы уведомления всех пациентов, без второго —
            // unread и «отметить всё прочитанным» шли бы полным сканом.
            "surveys.idx_patient_notifications_patient_created",
            "surveys.idx_patient_notifications_patient_unread",
            // 40_plan_block_id.sql — поиск последнего завершённого
            // прохождения по блоку плана: именно его читает блок периода с
            // sourceTestId, чтобы взять ответы тестирования. Без индекса этот
            // поиск шёл бы полным сканом survey_instances на каждом создании
            // прохождения периода.
            "surveys.idx_instances_plan_block",
            // 41_telemetry_errors.sql — три индекса телеметрии: лента
            // «последние отчёты сверху», та же лента с фильтром по виду
            // (kind) и разбор «что происходит у одной установки» по
            // client_hash. Без них каждый разбор падений шёл бы полным
            // сканом растущей таблицы отчётов.
            "ops.idx_telemetry_errors_received_at",
            "ops.idx_telemetry_errors_kind_received_at",
            "ops.idx_telemetry_errors_client_received_at",
            // 44_clinician_patient_consent.sql — уникальный id запроса
            // согласия: по нему пациент подтверждает или отклоняет запрос,
            // поэтому он обязан быть уникальным (иначе ответ адресовал бы
            // «не тот» запрос), и список пациента по паре «пациент + статус»
            // (GET /api/patients/doctors и /api/patients/doctor-requests).
            "users.idx_clinician_patients_request_id",
            "users.idx_clinician_patients_patient_status"
    );

    /** Что сделать пользователю — одинаковая подсказка для всех случаев. */
    static final String FIX_HINT =
            "Примените db/schema_current.sql (пустая БД) или миграции 16–44 "
                    + "(существующая), см. db/README.md.";

    private final ProbeFactory probeFactory;

    /** Конструктор для spring.factories: проверка идёт через JDBC-драйвер. */
    public SchemaVerifier() {
        this(SchemaVerifier::openJdbcProbe);
    }

    /** Конструктор для тестов без живой БД. */
    SchemaVerifier(ProbeFactory probeFactory) {
        this.probeFactory = probeFactory;
    }

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment environment = context.getEnvironment();

        verify(
                environment.getProperty("spring.datasource.url", ""),
                environment.getProperty("spring.datasource.username", ""),
                environment.getProperty("spring.datasource.password", "")
        );
    }

    /**
     * Проверка схемы.
     *
     * @throws IllegalStateException база недоступна или схема неполная;
     *                               текст исключения — для человека, без
     *                               SQL и без пароля
     */
    public void verify(String url, String username, String password) {
        String displayUrl = url == null || url.isBlank()
                ? "(spring.datasource.url не задан)"
                : maskUrlPassword(url);

        List<String> problems = new ArrayList<>();

        try (SchemaProbe probe = probeFactory.open(url, username, password)) {
            for (String table : REQUIRED_TABLES) {
                if (!probe.tableExists(table)) {
                    problems.add(table + " (таблица)");
                }
            }

            for (String object : REQUIRED_MIGRATION_OBJECTS) {
                if (isColumn(object)) {
                    String[] parts = object.split("\\.");
                    if (!probe.columnExists(parts[0], parts[1], parts[2])) {
                        problems.add(object + " (колонка)");
                    }
                } else if (!probe.tableExists(object)) {
                    problems.add(object + " (таблица)");
                }
            }

            for (String index : REQUIRED_MIGRATION_INDEXES) {
                String[] parts = index.split("\\.");
                if (!probe.indexExists(parts[0], parts[1])) {
                    problems.add(index + " (индекс)");
                }
            }
        } catch (SQLException e) {
            // SQLException — это обязательно проблема БД. Прочие RuntimeException
            // (баг в коде проверки) не маскируются под «база недоступна».
            throw unavailable(e, displayUrl);
        }

        if (!problems.isEmpty()) {
            String message = "База не инициализирована: не найдены объекты схемы: "
                    + String.join(", ", problems) + ". "
                    + FIX_HINT + " URL БД: " + displayUrl;
            log.error(message);
            throw new IllegalStateException(message);
        }

        log.info(
                "Схема БД проверена: {} таблиц, {} объектов и {} индексов миграций 16–44 на месте (URL: {})",
                REQUIRED_TABLES.size(), REQUIRED_MIGRATION_OBJECTS.size(),
                REQUIRED_MIGRATION_INDEXES.size(), displayUrl
        );
    }

    /** {@code users.sessions} — таблица, {@code users.sessions.token_hash} — колонка. */
    static boolean isColumn(String qualifiedName) {
        return qualifiedName.indexOf('.') != qualifiedName.lastIndexOf('.');
    }

    /**
     * JDBC URL без пароля (аудит SEC-23): {@code jdbc:postgresql://user:pass@host/db}
     * превращается в {@code jdbc:postgresql://user:***@host/db}.
     *
     * URL попадает в лог и в текст исключения, а пароль в логах — утечка.
     * Маскируется только userinfo (между {@code //} и первым {@code @}):
     * остальная часть URL, включая хост, порт и параметры, остаётся как есть,
     * чтобы по сообщению можно было понять, к какой БД шло подключение.
     * URL без userinfo или без пароля возвращается без изменений.
     */
    static String maskUrlPassword(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }

        int authorityStart = url.indexOf("//");
        if (authorityStart < 0) {
            return url;
        }
        authorityStart += 2;

        int authorityEnd = url.length();
        for (int i = authorityStart; i < url.length(); i++) {
            char ch = url.charAt(i);
            if (ch == '/' || ch == '?' || ch == '#') {
                authorityEnd = i;
                break;
            }
        }

        int at = url.indexOf('@', authorityStart);
        if (at < 0 || at > authorityEnd) {
            return url;
        }

        int colon = url.indexOf(':', authorityStart);
        if (colon < 0 || colon > at) {
            return url;
        }

        return url.substring(0, colon + 1) + "***" + url.substring(at);
    }

    /**
     * База недоступна: connection refused, нет такой БД, неверные реквизиты,
     * таймаут. Сообщение — до стека, полная причина остаётся в cause.
     */
    private IllegalStateException unavailable(Exception cause, String displayUrl) {
        String message = "База данных недоступна: " + displayUrl
                + ". Проверьте, что PostgreSQL запущен, база создана, "
                + "а логин и пароль (DB_USER/DB_PASSWORD) верны. "
                + "Схема не проверена, приложение остановлено.";
        log.error(message);
        Throwable root = rootCause(cause);
        log.error("Причина: {}: {}", root.getClass().getName(), root.getMessage());
        return new IllegalStateException(message, cause);
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static SchemaProbe openJdbcProbe(String url, String username, String password)
            throws SQLException {
        return new JdbcProbe(DriverManager.getConnection(url, username, password));
    }

    /** Чтение схемы: одно соединение на проверку, закрывается всегда. */
    interface SchemaProbe extends AutoCloseable {

        boolean tableExists(String qualifiedName) throws SQLException;

        boolean columnExists(String schema, String table, String column) throws SQLException;

        boolean indexExists(String schema, String index) throws SQLException;

        @Override
        void close();
    }

    /** Открывает соединение (в тестах подменяется набором объектов). */
    interface ProbeFactory {

        SchemaProbe open(String url, String username, String password) throws SQLException;
    }

    /**
     * Проверку прав пользователя сознательно не делаем: {@code to_regclass}
     * и {@code pg_catalog} видят объекты независимо от грантов, поэтому
     * «таблица есть, но нет доступа» не выдаётся за «схема не применена».
     */
    static final class JdbcProbe implements SchemaProbe {

        private static final String TABLE_EXISTS = "SELECT to_regclass(?) IS NOT NULL";

        private static final String COLUMN_EXISTS =
                "SELECT EXISTS ("
                        + "SELECT 1 FROM pg_catalog.pg_attribute a "
                        + "JOIN pg_catalog.pg_class c ON c.oid = a.attrelid "
                        + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                        + "WHERE n.nspname = ? AND c.relname = ? AND a.attname = ? "
                        + "AND a.attnum > 0 AND NOT a.attisdropped"
                        + ")";

        /**
         * Наличие индекса по его relname в схеме. Через {@code pg_catalog}
         * (pg_index + pg_class + pg_namespace), а не через {@code to_regclass}:
         * это отделяет индекс от таблицы/вьюхи и не зависит от грантов.
         */
        private static final String INDEX_EXISTS =
                "SELECT EXISTS ("
                        + "SELECT 1 FROM pg_catalog.pg_index i "
                        + "JOIN pg_catalog.pg_class c ON c.oid = i.indexrelid "
                        + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                        + "WHERE n.nspname = ? AND c.relname = ?"
                        + ")";

        private final Connection connection;

        JdbcProbe(Connection connection) {
            this.connection = connection;
        }

        @Override
        public boolean tableExists(String qualifiedName) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(TABLE_EXISTS)) {
                statement.setString(1, qualifiedName);
                return readBoolean(statement);
            }
        }

        @Override
        public boolean columnExists(String schema, String table, String column) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(COLUMN_EXISTS)) {
                statement.setString(1, schema);
                statement.setString(2, table);
                statement.setString(3, column);
                return readBoolean(statement);
            }
        }

        @Override
        public boolean indexExists(String schema, String index) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(INDEX_EXISTS)) {
                statement.setString(1, schema);
                statement.setString(2, index);
                return readBoolean(statement);
            }
        }

        private static boolean readBoolean(PreparedStatement statement) throws SQLException {
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }

        @Override
        public void close() {
            try {
                connection.close();
            } catch (SQLException e) {
                // Соединение проверки закрывается best-effort: на результат не влияет.
                log.debug("Не удалось закрыть соединение проверки схемы", e);
            }
        }
    }
}
