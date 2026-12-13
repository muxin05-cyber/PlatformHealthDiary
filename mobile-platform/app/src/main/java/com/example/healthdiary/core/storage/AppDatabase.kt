package com.example.healthdiary.core.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.healthdiary.data.repository.DemoSurveys

/**
 * Локальная база приложения.
 *
 * Почему SQLiteOpenHelper, а не Room: Room требует кодогенерации
 * через KSP, а добавить эти артефакты в проект сейчас нельзя
 * (нет доступа к Maven). Схема и SQL — те же, что были бы в Room;
 * доступ спрятан за репозиториями, поэтому переход на Room позже
 * не затронет экраны и ViewModel.
 *
 * Все персональные поля хранятся в *_encrypted-колонках
 * (AES-256-GCM, ключ в Android Keystore).
 */
class AppDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    init {
        /*
         * WAL: запись не блокирует чтение. Без него каждый ответ
         * на опрос и каждая синхронизация тормозят экран на
         * медленных устройствах.
         */
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        SCHEMA.forEach(db::execSQL)
        PERFORMANCE_INDEXES.forEach(db::execSQL)
    }

    /**
     * Страховка на случай «прыжка» версии схемы.
     *
     * База в проекте пережила несколько версий (v1…v4), и если на
     * устройстве осталась таблица без колонки, которую добавляли
     * позже, запись ответов падала с SQLiteException и роняла
     * приложение. Здесь недостающие колонки добавляются на месте.
     */
    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)

        runCatching { ensureColumns(db) }

        /*
         * v270: таблица очереди «прохождение завершено» могла остаться
         * несозданной — база пришла с более старой версии, или её версию
         * откатили установкой прежней сборки поверх новой. Создаём
         * здесь, а не только в onUpgrade: тогда жалоба «завершение не
         * уходит» не превращается в SQLiteException на первом ответе.
         */
        runCatching { ensureCompletionQueue(db) }

        /*
         * v175: демонстрационные опросы больше не наполняются, а те,
         * что остались в базе у существующих пользователей, удаляем
         * здесь — при первом же обращении к БД, до чтения списка.
         * Иначе три выдуманные анкеты («Самочувствие», «Образ жизни»,
         * «Общее состояние») висели бы на Главной как настоящие
         * назначения врача.
         *
         * Удаляем по идентификаторам: настоящие опросы сервера
         * приходят с UUID и под фильтр не попадают.
         */
        runCatching { purgeDemoSurveys(db) }
    }

    /**
     * Удаляет демонстрационные опросы прошлых версий (все аккаунты).
     *
     * Идентификаторы демо-опросов заданы явно, плюс подстраховка
     * префиксом `mock_`: так удалятся и анкеты, если демо-набор
     * когда-нибудь расширяли. Строки настоящих назначений сервера
     * (UUID) остаются нетронутыми.
     */
    private fun purgeDemoSurveys(db: SQLiteDatabase) {

        val placeholders = DemoSurveys.IDS.joinToString(", ") { "?" }

        db.execSQL(
            "DELETE FROM $TABLE_SURVEYS " +
                    "WHERE id IN ($placeholders) OR id LIKE '${DemoSurveys.PREFIX}%'",
            DemoSurveys.IDS.toTypedArray()
        )
    }

    /** Дописывает отсутствующие колонки в известные таблицы. */
    private fun ensureColumns(db: SQLiteDatabase) {

        REQUIRED_COLUMNS.forEach { (table, columns) ->

            val existing = existingColumns(db, table)

            // Таблицы может не быть (совсем старая база) — тогда
            // её создаст/исправит обычная миграция.
            if (existing.isEmpty()) return@forEach

            columns.forEach { (name, definition) ->

                if (name !in existing) {
                    runCatching {
                        db.execSQL("ALTER TABLE $table ADD COLUMN $name $definition")
                    }
                }
            }
        }
    }

    private fun existingColumns(db: SQLiteDatabase, table: String): Set<String> =
        runCatching {
            db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                buildSet {
                    while (cursor.moveToNext()) {
                        add(cursor.getString(1))
                    }
                }
            }
        }.getOrDefault(emptySet())

    /**
     * Создаёт очередь завершений, если её ещё нет (v270).
     *
     * `IF NOT EXISTS` — чтобы вызов был безопасен и при открытии базы,
     * и в миграции, и при откате версии схемы.
     */
    private fun ensureCompletionQueue(db: SQLiteDatabase) {
        COMPLETION_QUEUE_SCHEMA.forEach(db::execSQL)
    }

    /**
     * Откат версии схемы (пользователь поставил более старую сборку поверх
     * новой).
     *
     * По умолчанию `SQLiteOpenHelper` бросает `SQLiteException: Can't
     * downgrade database` — приложение не открывается совсем, то есть
     * неотправленные ответы и черновики остаются недоступными, хотя
     * лежат в базе. Схема аддитивная, чтение старых колонок новым
     * кодом ничего не ломает, а недостающие колонки допишет
     * [ensureColumns] при открытии. Поэтому откат не ошибка: данные
     * сохраняются, приложение работает.
     */
    override fun onDowngrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int
    ) {
        runCatching { ensureColumns(db) }
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int
    ) {
        /*
         * v2: синхронизация профиля с сервером.
         * Добавляем состояние синхронизации и время серверной
         * ревизии; старые записи считаем локальными изменениями,
         * чтобы они один раз уехали на сервер.
         */
        if (oldVersion < 2) {
            db.execSQL(
                "ALTER TABLE $TABLE_PROFILE ADD COLUMN sync_state TEXT " +
                        "NOT NULL DEFAULT '${SYNC_PENDING}'"
            )
            db.execSQL(
                "ALTER TABLE $TABLE_PROFILE ADD COLUMN server_updated_at INTEGER"
            )
        }

        /*
         * v3: даты опросов в ISO и отдельный срок прохождения.
         *
         * `date` раньше писался как dd.MM.yyyy и сортировался
         * неправильно («01.02» вставал раньше «31.01»). Переводим
         * существующие строки в yyyy-MM-dd — это безопасно, формат
         * фиксированный, длина 10 символов.
         */
        if (oldVersion < 3) {

            db.execSQL(
                "ALTER TABLE $TABLE_SURVEYS ADD COLUMN deadline_at INTEGER"
            )

            db.execSQL(
                "UPDATE $TABLE_SURVEYS " +
                        "SET date = substr(date, 7, 4) || '-' || " +
                        "substr(date, 4, 2) || '-' || substr(date, 1, 2) " +
                        "WHERE length(date) = 10 AND date LIKE '__.__.____'"
            )
        }

        /*
         * v4: индексы под реальные запросы.
         *
         * Очередь отправки фильтруется по аккаунту и статусу,
         * а история Советчика читается по времени. Без составных
         * индексов эти выборки станут медленными, когда данных
         * накопится за несколько месяцев.
         */
        if (oldVersion < 4) {
            PERFORMANCE_INDEXES.forEach(db::execSQL)
        }

        /*
         * v5 (v270): очередь сообщений «прохождение завершено».
         *
         * Схема аддитивная: новая таблица, старые данные не трогаются.
         * Таблицу создаёт и [ensureCompletionQueue] при открытии —
         * повторный `CREATE TABLE IF NOT EXISTS` безвреден, поэтому
         * порядок вызовов значения не имеет.
         */
        if (oldVersion < 5) {
            ensureCompletionQueue(db)
        }
    }

    companion object {
        const val DATABASE_NAME = "health_diary.db"
        const val DATABASE_VERSION = 5

        /** Профиль ещё ни разу не отправлялся на сервер. */
        const val SYNC_PENDING = "PENDING"

        /** Профиль совпадает с серверной версией. */
        const val SYNC_SYNCED = "SYNCED"

        const val TABLE_ACCOUNTS = "accounts"
        const val TABLE_PROFILE = "profile"
        const val TABLE_DISEASES = "profile_diseases"
        const val TABLE_MEDICATIONS = "medications"
        const val TABLE_SURVEYS = "surveys"
        const val TABLE_ANSWER_DRAFTS = "answer_drafts"
        const val TABLE_OUTBOX = "answer_outbox"
        const val TABLE_CHAT = "chat_messages"

        /**
         * Очередь сообщений «прохождение завершено» (v270).
         *
         * Ключ `(account_id, survey_id)`: на одно прохождение — одно
         * событие, сколько бы раз пациент ни возвращался на экран
         * итога. Внешнего ключа на `accounts` намеренно нет: строка
         * должна пережить чистку кэша опросов (иначе завершение,
         * отложенное офлайн, терялось бы вместе с ней), а при удалении
         * аккаунта таблица чистится явно
         * ([com.example.healthdiary.data.repository.AccountDeletionService]).
         */
        const val TABLE_SURVEY_COMPLETIONS = "survey_completions"

        /** Новые индексы — и для свежей установки, и для миграции v4. */
        val PERFORMANCE_INDEXES = listOf(
            "CREATE INDEX IF NOT EXISTS idx_outbox_account_state " +
                    "ON $TABLE_OUTBOX(account_id, state)",
            "CREATE INDEX IF NOT EXISTS idx_outbox_account_time " +
                    "ON $TABLE_OUTBOX(account_id, answered_at)",
            "CREATE INDEX IF NOT EXISTS idx_drafts_account " +
                    "ON $TABLE_ANSWER_DRAFTS(account_id)"
        )

        /**
         * Очередь завершений: таблица и её индекс (v270).
         *
         * Список один на все пути — свежая установка ([SCHEMA] включает
         * его), миграция v5 и проверка при открытии базы. Дублировать
         * SQL по трём местам — значит рано или поздно разойтись в
         * колонках между новой установкой и обновлением.
         */
        private val COMPLETION_QUEUE_SCHEMA = listOf(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_SURVEY_COMPLETIONS (
                account_id TEXT NOT NULL,
                survey_id TEXT NOT NULL,
                completed_at INTEGER NOT NULL,
                state TEXT NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0,
                next_attempt_at INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                PRIMARY KEY (account_id, survey_id)
            )
            """.trimIndent(),

            "CREATE INDEX IF NOT EXISTS idx_completions_account_state " +
                    "ON $TABLE_SURVEY_COMPLETIONS(account_id, state)"
        )

        /**
         * Колонки, без которых сохранить ответы нельзя. Если на
         * устройстве осталась база старой версии — их допишет
         * [ensureColumns] при открытии.
         */
        private val REQUIRED_COLUMNS: Map<String, Map<String, String>> = mapOf(

            TABLE_OUTBOX to mapOf(
                "account_id" to "TEXT NOT NULL DEFAULT ''",
                "survey_id" to "TEXT NOT NULL DEFAULT ''",
                "question_id" to "TEXT NOT NULL DEFAULT ''",
                "question_text_encrypted" to "TEXT NOT NULL DEFAULT ''",
                "answer_encrypted" to "TEXT NOT NULL DEFAULT ''",
                "answered_at" to "INTEGER NOT NULL DEFAULT 0",
                "state" to "TEXT NOT NULL DEFAULT 'PENDING'",
                "retry_count" to "INTEGER NOT NULL DEFAULT 0",
                "next_attempt_at" to "INTEGER NOT NULL DEFAULT 0",
                "last_error" to "TEXT"
            ),

            TABLE_SURVEYS to mapOf(
                "date" to "TEXT NOT NULL DEFAULT ''",
                "status" to "TEXT NOT NULL DEFAULT 'PENDING'",
                "survey_type" to "TEXT NOT NULL DEFAULT 'daily'",
                "category" to "TEXT NOT NULL DEFAULT ''",
                "questions_total" to "INTEGER NOT NULL DEFAULT 0",
                "questions_answered" to "INTEGER NOT NULL DEFAULT 0",
                "available_until" to "INTEGER",
                "deadline_at" to "INTEGER",
                "payload_json" to "TEXT NOT NULL DEFAULT '{}'",
                "cached_at" to "INTEGER NOT NULL DEFAULT 0",
                "completed_at" to "INTEGER"
            ),

            TABLE_ANSWER_DRAFTS to mapOf(
                "survey_id" to "TEXT NOT NULL DEFAULT ''",
                "question_id" to "TEXT NOT NULL DEFAULT ''",
                "answer_encrypted" to "TEXT NOT NULL DEFAULT ''",
                "updated_at" to "INTEGER NOT NULL DEFAULT 0"
            ),

            TABLE_PROFILE to mapOf(
                "updated_at" to "INTEGER NOT NULL DEFAULT 0",
                "sync_state" to "TEXT NOT NULL DEFAULT '$SYNC_PENDING'",
                "server_updated_at" to "INTEGER"
            )
        )

        private val SCHEMA = listOf(

            // ── Аккаунты ────────────────────────────────────────────
            """
            CREATE TABLE $TABLE_ACCOUNTS (
                id TEXT PRIMARY KEY NOT NULL,
                email_hash TEXT NOT NULL UNIQUE,
                email_encrypted TEXT NOT NULL,
                display_name_encrypted TEXT NOT NULL,
                password_hash TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_login_at INTEGER
            )
            """.trimIndent(),

            // ── Профиль ─────────────────────────────────────────────
            """
            CREATE TABLE $TABLE_PROFILE (
                account_id TEXT PRIMARY KEY NOT NULL
                    REFERENCES $TABLE_ACCOUNTS(id) ON DELETE CASCADE,
                first_name_encrypted TEXT,
                second_name_encrypted TEXT,
                age_encrypted TEXT,
                place_encrypted TEXT,
                allergies_encrypted TEXT,
                notes_encrypted TEXT,
                photo_path TEXT,
                updated_at INTEGER NOT NULL,
                sync_state TEXT NOT NULL DEFAULT '$SYNC_PENDING',
                server_updated_at INTEGER
            )
            """.trimIndent(),

            """
            CREATE TABLE $TABLE_DISEASES (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                account_id TEXT NOT NULL
                    REFERENCES $TABLE_ACCOUNTS(id) ON DELETE CASCADE,
                disease_encrypted TEXT NOT NULL
            )
            """.trimIndent(),

            "CREATE INDEX idx_diseases_account ON $TABLE_DISEASES(account_id)",

            """
            CREATE TABLE $TABLE_MEDICATIONS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                account_id TEXT NOT NULL
                    REFERENCES $TABLE_ACCOUNTS(id) ON DELETE CASCADE,
                name_encrypted TEXT NOT NULL,
                dosage_encrypted TEXT,
                frequency_encrypted TEXT
            )
            """.trimIndent(),

            "CREATE INDEX idx_medications_account ON $TABLE_MEDICATIONS(account_id)",

            // ── Кэш опросов ─────────────────────────────────────────
            """
            CREATE TABLE $TABLE_SURVEYS (
                id TEXT PRIMARY KEY NOT NULL,
                account_id TEXT NOT NULL
                    REFERENCES $TABLE_ACCOUNTS(id) ON DELETE CASCADE,
                date TEXT NOT NULL,
                status TEXT NOT NULL,
                survey_type TEXT NOT NULL,
                category TEXT NOT NULL,
                questions_total INTEGER NOT NULL,
                questions_answered INTEGER NOT NULL,
                available_until INTEGER,
                deadline_at INTEGER,
                payload_json TEXT NOT NULL,
                cached_at INTEGER NOT NULL,
                completed_at INTEGER
            )
            """.trimIndent(),

            "CREATE INDEX idx_surveys_account ON $TABLE_SURVEYS(account_id, date)",

            // ── Ответы, которые ещё не завершены ────────────────────
            """
            CREATE TABLE $TABLE_ANSWER_DRAFTS (
                account_id TEXT NOT NULL,
                survey_id TEXT NOT NULL,
                question_id TEXT NOT NULL,
                answer_encrypted TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (account_id, survey_id, question_id)
            )
            """.trimIndent(),

            // ── Очередь отправки ответов ────────────────────────────
            """
            CREATE TABLE $TABLE_OUTBOX (
                client_id TEXT PRIMARY KEY NOT NULL,
                account_id TEXT NOT NULL,
                survey_id TEXT NOT NULL,
                question_id TEXT NOT NULL,
                question_text_encrypted TEXT NOT NULL,
                answer_encrypted TEXT NOT NULL,
                answered_at INTEGER NOT NULL,
                state TEXT NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0,
                next_attempt_at INTEGER NOT NULL DEFAULT 0,
                last_error TEXT
            )
            """.trimIndent(),

            "CREATE INDEX idx_outbox_state ON $TABLE_OUTBOX(state, next_attempt_at)",

            // ── История Советчика ───────────────────────────────────
            """
            CREATE TABLE $TABLE_CHAT (
                id TEXT PRIMARY KEY NOT NULL,
                account_id TEXT NOT NULL,
                sender TEXT NOT NULL,
                text_encrypted TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),

            "CREATE INDEX idx_chat_account ON $TABLE_CHAT(account_id, created_at)",

            // ── Очередь сообщений «прохождение завершено» (v270) ────
            *COMPLETION_QUEUE_SCHEMA.toTypedArray()
        )
    }
}
