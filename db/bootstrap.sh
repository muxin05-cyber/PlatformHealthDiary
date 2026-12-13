#!/usr/bin/env bash
#
# HealthDiary: поднять пустую базу одной командой (схема + справочники).
#
# Почему не миграциями: db/migrations/01-15 — исторические патчи, они
# предполагают уже существующую базовую схему, а на пустой базе
# 01_registry_core.sql падает на первой строке ("ОШИБКА: схема "surveys" не
# существует"). Полная схема (после миграций 16-36) лежит в снимке
# db/schema_current.sql, строки справочников — в db/reference_data.sql; этот
# скрипт создаёт базу, применяет оба файла и проверяет ключевые объекты — те же,
# что проверяет SchemaVerifier при старте приложения.
#
# Что делает:
#   1. находит psql/createdb и требует клиент psql 13+ (из-за
#      DROP DATABASE ... WITH (FORCE) в пересоздании; сервер PostgreSQL при этом
#      может быть любой версии 12+ — снимок от psql 18 больше не зависит);
#   2. проверяет, что PostgreSQL доступен;
#   3. создаёт базу, если её нет;
#   4. если в базе уже есть таблицы — отказывается работать (нужен --force);
#   5. применяет db/schema_current.sql (ON_ERROR_STOP=1, PGCLIENTENCODING=UTF8);
#   6. заполняет справочники из db/reference_data.sql (16 словарей, 89 строк;
#      файл идемпотентен, повторное применение ничего не меняет);
#   7. проверяет 18 таблиц и 18 колонок схемы и что справочники не пусты;
#   8. печатает итог.
#
# Данные не переносятся: снимок создаёт схему, reference_data.sql — только
# справочники. Демо-аккаунтов, шаблонов и прохождений в такой базе нет.
#
# --force означает «пересоздать базу с нуля»: непустая база удаляется
# (DROP DATABASE ... WITH (FORCE)) и создаётся заново. Необратимо — для рабочей
# базы сначала сделайте бэкап. На уже пустой базе --force ничего не удаляет.
#
# Примеры:
#   ./db/bootstrap.sh                                  # база DB
#   ./db/bootstrap.sh -d healthdiary_test              # тестовая база для IT
#   DB_USER=healthdiary DB_PASSWORD='...' ./db/bootstrap.sh -d healthdiary
#   ./db/bootstrap.sh -d healthdiary_bootstrap_check --force
#
# Переменные окружения: DB_NAME, DB_HOST, DB_PORT, DB_USER, PGPASSWORD.
# Пароль по умолчанию — 12345 (локальная база разработчика, см. db/README.md).

set -euo pipefail

DB_NAME="${DB_NAME:-DB}"
DB_HOST="${DB_HOST:-localhost}"
DB_PORT="${DB_PORT:-5432}"
DB_USER="${DB_USER:-postgres}"
SCHEMA_FILE=""
FORCE=0

usage() {
    cat <<'USAGE'
Использование: db/bootstrap.sh [параметры]

  -d, --database <имя>   имя базы (по умолчанию DB)
  -u, --user <роль>      роль PostgreSQL (по умолчанию postgres)
  -h, --host <хост>      хост сервера (по умолчанию localhost)
  -p, --port <порт>      порт сервера (по умолчанию 5432)
  -s, --schema <файл>    путь к снимку (по умолчанию db/schema_current.sql)
  -f, --force            пересоздать непустую базу (ДАННЫЕ БУДУТ ПОТЕРЯНЫ)
      --help             эта справка
USAGE
}

die() {
    echo "ОШИБКА: $*" >&2
    exit 1
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        -d|--database) DB_NAME="${2:?нет значения у $1}"; shift 2 ;;
        -u|--user)     DB_USER="${2:?нет значения у $1}"; shift 2 ;;
        -h|--host)     DB_HOST="${2:?нет значения у $1}"; shift 2 ;;
        -p|--port)     DB_PORT="${2:?нет значения у $1}"; shift 2 ;;
        -s|--schema)   SCHEMA_FILE="${2:?нет значения у $1}"; shift 2 ;;
        -f|--force)    FORCE=1; shift ;;
        --help)        usage; exit 0 ;;
        *)             usage >&2; die "неизвестный аргумент: $1" ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [[ -z "$SCHEMA_FILE" ]]; then
    SCHEMA_FILE="$SCRIPT_DIR/schema_current.sql"
fi
[[ -f "$SCHEMA_FILE" ]] || die "снимок схемы не найден: $SCHEMA_FILE"

# Справочники лежат рядом со снимком и применяются сразу после схемы: снимок
# снят --schema-only, без них создание опроса падает на FK на access_levels.
REFERENCE_FILE="$(dirname "$SCHEMA_FILE")/reference_data.sql"
[[ -f "$REFERENCE_FILE" ]] \
    || die "файл справочников не найден: $REFERENCE_FILE (ожидается db/reference_data.sql: без него создание опроса упадёт на survey_templates_access_level_fk)"

# Имя базы подставляется в SQL, поэтому — только безопасные символы.
[[ "$DB_NAME" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] \
    || die "недопустимое имя базы: '$DB_NAME' (латиница, цифры, подчёркивание; первый символ — не цифра)"

case "$DB_NAME" in
    postgres|template0|template1) die "база '$DB_NAME' служебная: её нельзя создать или пересоздать" ;;
esac

command -v psql >/dev/null 2>&1 || die "psql не найден в PATH (нужен клиент PostgreSQL 13+)"
command -v createdb >/dev/null 2>&1 || die "createdb не найден в PATH (пакет postgresql-client)"

PSQL_VERSION="$(psql --version)"
PSQL_MAJOR="$(printf '%s' "$PSQL_VERSION" | grep -oE '[0-9]+\.' | head -n1 | tr -d '.')"
if [[ -z "$PSQL_MAJOR" || "$PSQL_MAJOR" -lt 13 ]]; then
    die "нужен psql 13 или новее (найден: $PSQL_VERSION): скрипт пересоздаёт базу через DROP DATABASE ... WITH (FORCE), это появилось в PostgreSQL 13. Сервер при этом может быть старше 13, но не старше 12."
fi

: "${PGPASSWORD:=12345}"
export PGPASSWORD
export PGCLIENTENCODING=UTF8

psql_admin() {
    psql -X -q -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d postgres \
        -t -A -v ON_ERROR_STOP=1 -c "$1"
}

psql_db() {
    psql -X -q -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" \
        -t -A -v ON_ERROR_STOP=1 -c "$1"
}

echo "Снимок:     $SCHEMA_FILE"
echo "Сервер:     $DB_HOST:$DB_PORT, роль $DB_USER"
echo "База:       $DB_NAME"
echo

psql_admin 'SELECT 1' >/dev/null \
    || die "PostgreSQL недоступен ($DB_HOST:$DB_PORT, роль $DB_USER). Проверьте, что служба запущена, а логин и пароль верны (сообщение psql — выше)."

EXISTS="$(psql_admin "SELECT 1 FROM pg_database WHERE datname = '$DB_NAME'")"

TABLE_COUNT=0
if [[ "$EXISTS" == "1" ]]; then
    TABLE_COUNT="$(psql_db "SELECT count(*) FROM pg_catalog.pg_class c
        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
        WHERE c.relkind = 'r'
          AND n.nspname NOT IN ('pg_catalog', 'information_schema')
          AND n.nspname NOT LIKE 'pg_toast%'")"
fi

RECREATED=0

if [[ "$EXISTS" != "1" ]]; then
    echo "База '$DB_NAME' не найдена — создаю."
    createdb -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -E UTF8 "$DB_NAME" \
        || die "createdb не смог создать базу '$DB_NAME'"
elif [[ "$TABLE_COUNT" != "0" ]]; then
    if [[ "$FORCE" != "1" ]]; then
        die "в базе '$DB_NAME' уже есть таблицы ($TABLE_COUNT шт.): это не пустая база. Снимок создаёт объекты с нуля и на непустую базу не накатывается. Укажите другое имя базы или --force, чтобы УДАЛИТЬ '$DB_NAME' и создать её заново (данные будут потеряны)."
    fi
    echo "ВНИМАНИЕ: --force — база '$DB_NAME' ($TABLE_COUNT таблиц) будет УДАЛЕНА со всеми данными и создана заново."
    psql_admin "DROP DATABASE IF EXISTS \"$DB_NAME\" WITH (FORCE)" >/dev/null \
        || die "не удалось удалить базу '$DB_NAME'"
    createdb -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -E UTF8 "$DB_NAME" \
        || die "createdb не смог пересоздать базу '$DB_NAME'"
    RECREATED=1
else
    echo "База '$DB_NAME' уже есть и пуста — применяю снимок в неё."
fi

echo "Применяю снимок схемы (ON_ERROR_STOP=1)…"
# Вывод снимка не нужен: в дампе есть SELECT pg_catalog.set_config(...), и в
# консоли он печатается таблицей с подписью «(1 строка)». Ошибки psql идут в
# stderr и остаются видны.
psql -X -q -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" \
    -v ON_ERROR_STOP=1 -f "$SCHEMA_FILE" >/dev/null \
    || die "снимок не применён (сообщение PostgreSQL — выше). База '$DB_NAME' осталась в промежуточном состоянии: запустите скрипт ещё раз с --force."

echo "Заполняю справочники (reference_data.sql, ON CONFLICT DO NOTHING)…"
# Файл идемпотентен: повторное применение на уже заполненной базе ничего не
# меняет и не падает.
psql -X -q -h "$DB_HOST" -p "$DB_PORT" -U "$DB_USER" -d "$DB_NAME" \
    -v ON_ERROR_STOP=1 -f "$REFERENCE_FILE" >/dev/null \
    || die "справочники не применены (сообщение PostgreSQL — выше). Все INSERT'ы в db/reference_data.sql идемпотентны: после устранения причины примените файл ещё раз или пересоздайте базу с --force."

# SQL уходит в psql аргументом. Кириллицы в запросах намеренно нет: под
# msys/Windows аргументы доходят до psql в системной кодировке (cp1251), а
# клиент ждёт UTF-8 (PGCLIENTENCODING) — сервер отверг бы русский литерал как
# «неверную последовательность байт». Метки table:/column: переводятся ниже.
VERIFY_SQL="$(cat <<'SQL'
WITH required_tables (name) AS (
  VALUES
    ('users.accounts'),
    ('users.credentials'),
    ('users.sessions'),
    ('surveys.survey_templates'),
    ('surveys.survey_instances'),
    ('surveys.media_assets'),
    ('helper.messages'),
    ('surveys.survey_access_codes'),
    ('users.doctor_profiles'),
    ('users.clinician_patient_notes'),
    ('surveys.clinician_patient_visits'),
    ('helper.kb_file_formats'),
    ('helper.kb_documents'),
    ('helper.kb_chunks'),
    ('users.clinician_hidden_patients'),
    ('users.clinician_patients'),
    ('users.clinician_history'),
    ('users.admin_audit_log')
),
required_columns (schema_name, table_name, column_name) AS (
  VALUES
    ('users',   'accounts',         'email_hash'),
    ('users',   'sessions',         'token_hash'),
    ('surveys', 'answers',          'client_id'),
    ('users',   'patient_profiles', 'updated_at'),
    ('surveys', 'survey_templates', 'public_id'),
    ('users',   'doctor_profiles',  'updated_at'),
    ('surveys', 'clinician_patient_notes', 'body_encrypted'),
    ('surveys', 'clinician_patient_notes', 'next_visit_date'),
    ('helper',  'kb_documents',     'survey_template_id'),
    ('helper',  'kb_chunks',        'tsv'),
    ('users',   'users',            'name_hash'),
    ('users',   'users',            'surname_hash'),
    ('surveys', 'answers',          'author_account_id'),
    ('surveys', 'answers',          'source'),
    ('surveys', 'survey_templates', 'repeat_mode'),
    ('surveys', 'survey_templates', 'repeat_cycle_days'),
    ('surveys', 'survey_templates', 'repeat_low_score_percent'),
    ('surveys', 'survey_instances', 'repeat_type'),
    ('surveys', 'survey_templates', 'repeat_low_score_absolute'),
    -- 40_plan_block_id.sql: survey instance -> timeline plan block link.
    ('surveys', 'survey_instances', 'plan_block_id'),
    -- 44_clinician_patient_consent.sql: link state and request dates.
    ('users',   'clinician_patients', 'status'),
    ('users',   'clinician_patients', 'id'),
    ('users',   'clinician_patients', 'requested_at'),
    ('users',   'clinician_patients', 'responded_at'),
    ('users',   'clinician_patients', 'requested_by_account_id')
    -- 42_yesno_projection_repair.sql and 43_future_instances_cleanup.sql touch
    -- data only (no DDL), so there is nothing to require here: a freshly
    -- bootstrapped database has no rows for them to repair or clean.
)
SELECT 'table:' || rt.name
FROM required_tables rt
WHERE to_regclass(rt.name) IS NULL
UNION ALL
SELECT 'column:' || rc.schema_name || '.' || rc.table_name || '.' || rc.column_name
FROM required_columns rc
WHERE NOT EXISTS (
  SELECT 1
  FROM pg_catalog.pg_attribute a
  JOIN pg_catalog.pg_class c ON c.oid = a.attrelid
  JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname = rc.schema_name
    AND c.relname = rc.table_name
    AND a.attname = rc.column_name
    AND a.attnum > 0
    AND NOT a.attisdropped
)
ORDER BY 1
SQL
)"

MISSING_RAW="$(psql_db "$VERIFY_SQL")" \
    || die "проверка схемы не выполнилась (сообщение psql — выше)"
if [[ -n "$MISSING_RAW" ]]; then
    echo "ОШИБКА: снимок применён, но схема неполная — не найдены объекты:" >&2
    while IFS= read -r line; do
        case "$line" in
            table:*)  echo "  - таблица ${line#table:}" >&2 ;;
            column:*) echo "  - колонка ${line#column:}" >&2 ;;
            *)        echo "  - $line" >&2 ;;
        esac
    done <<< "$MISSING_RAW"
    echo "Приложение не запустится: SchemaVerifier остановит старт. Проверьте версию db/schema_current.sql и вывод psql выше." >&2
    exit 1
fi

COUNTS_SQL="$(cat <<'SQL'
SELECT
  (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    WHERE c.relkind = 'r' AND n.nspname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    WHERE c.relkind = 'v' AND n.nspname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_indexes WHERE schemaname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_catalog.pg_proc p
     JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname IN ('users', 'surveys', 'helper', 'public'))
SQL
)"
COUNTS="$(psql_db "$COUNTS_SQL")" || die "не удалось прочитать счётчики объектов"
IFS='|' read -r TABLES VIEWS INDEXES FUNCTIONS <<< "$COUNTS"

# Пустые справочники — та самая причина, по которой создание опроса падало на
# survey_templates_access_level_fk, поэтому проверяем их отдельно.
EMPTY_SQL="$(cat <<'SQL'
SELECT 'empty:' || name
FROM (VALUES
  ('surveys.access_levels'),
  ('surveys.survey_categories'),
  ('surveys.question_type_registry'),
  ('surveys.respondent_kinds'),
  ('surveys.scoring_modes'),
  ('surveys.formula_modes'),
  ('surveys.missing_policies'),
  ('surveys.rights_statuses'),
  ('surveys.reverse_modes'),
  ('surveys.schedule_modes'),
  ('surveys.assignment_policies'),
  ('helper.kb_file_formats')
) AS d(name)
WHERE (xpath('/row/cnt/text()',
        query_to_xml(format('SELECT count(*) AS cnt FROM %s', name), false, true, '')))[1]::text::bigint = 0
ORDER BY 1
SQL
)"
EMPTY_RAW="$(psql_db "$EMPTY_SQL")" || die "проверка справочников не выполнилась (сообщение psql — выше)"
if [[ -n "$EMPTY_RAW" ]]; then
    echo "ОШИБКА: схема применена, но справочники пусты:" >&2
    while IFS= read -r line; do
        echo "  - ${line#empty:}" >&2
    done <<< "$EMPTY_RAW"
    echo "Создание опроса на такой базе упадёт на внешнем ключе survey_templates_access_level_fk. Примените db/reference_data.sql (psql -v ON_ERROR_STOP=1 -f db/reference_data.sql) или пересоздайте базу с --force." >&2
    exit 1
fi

DICT_SQL="$(cat <<'SQL'
SELECT count(*) AS tables, coalesce(sum(cnt), 0) AS rows FROM (
  SELECT (xpath('/row/cnt/text()',
            query_to_xml(format('SELECT count(*) AS cnt FROM %s', name), false, true, '')))[1]::text::bigint AS cnt
  FROM (VALUES
    ('surveys.access_levels'),
    ('surveys.survey_categories'),
    ('surveys.question_type_registry'),
    ('surveys.question_type_aliases'),
    ('surveys.respondent_kinds'),
    ('surveys.scoring_modes'),
    ('surveys.formula_modes'),
    ('surveys.missing_policies'),
    ('surveys.rights_statuses'),
    ('surveys.reverse_modes'),
    ('surveys.schedule_modes'),
    ('surveys.assignment_policies'),
    ('surveys.category_labels'),
    ('surveys.edge_origins'),
    ('surveys.media_owner_kinds'),
    ('helper.kb_file_formats')
  ) AS d(name)
) s
SQL
)"
DICT="$(psql_db "$DICT_SQL")" || die "не удалось прочитать счётчики справочников"
IFS='|' read -r DICT_TABLES DICT_ROWS <<< "$DICT"

echo
echo "Готово: база '$DB_NAME' поднята из снимка схемы."
if [[ "$RECREATED" == "1" ]]; then
    echo "  База была непустой и пересоздана (--force): прежние данные удалены."
fi
echo "  Таблиц: ${TABLES}, представлений: ${VIEWS}, индексов: ${INDEXES}, функций: ${FUNCTIONS}"
echo "  Справочники: ${DICT_TABLES} таблиц, ${DICT_ROWS} строк (заполнены из reference_data.sql)."
echo "  Проверено объектов: 8 таблиц, 4 колонки — все на месте."
echo
echo "Демо-аккаунтов, шаблонов и прохождений в базе нет; справочники заполнены."
echo "Строка подключения: jdbc:postgresql://$DB_HOST:$DB_PORT/$DB_NAME"
echo "Подробности, миграции существующей базы и тестовая БД — db/README.md."
