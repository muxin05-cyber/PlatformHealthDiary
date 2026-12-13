-- 41_telemetry_errors.sql
-- Приём анонимных отчётов об ошибках тестового мобильного приложения.
--
-- Что было: тестовое приложение падало на устройстве, и узнать об этом можно
-- было только по скриншоту или словам тестировщика. Серверной точки приёма
-- отчётов не было вовсе, а складывать отчёты в users.admin_audit_log нельзя:
-- это журнал действий администратора (миграция 34), у него actor_account_id,
-- свои действия (delete_patient / login / …) и своя аудитория — панель
-- супер-администратора.
--
-- Что добавляет миграция:
--
-- 1. Схему ops — операционные данные, не медицинские и не пользовательские.
--    Схема отдельная по той же причине, что helper и surveys: у телеметрии
--    другой жизненный цикл (строки можно удалять пачками по возрасту, они не
--    участвуют в каскадах удаления аккаунта) и другие права на чтение.
--
-- 2. Таблицу ops.telemetry_errors — одна строка = один принятый отчёт
--    POST /api/telemetry/errors. Колонки повторяют контракт мобильного
--    приложения: анонимный хэш установки, версия приложения, устройство,
--    вид события, текст/стек и хлебные крошки.
--
--    * client_hash — анонимный идентификатор установки (хэш, который считает
--      само приложение). Ни телефона, ни аккаунта здесь нет и быть не должно;
--      поле нужно только для группировки «одна установка — много падений».
--    * ip_hash — SHA-256 от адреса клиента с солью (app.telemetry.ip-hash-salt).
--      Сам IP не хранится: контракт требует «хэш IP, не IP». Хэш нужен, чтобы
--      отличить поток от одного источника, не собирая персональные данные.
--    * kind — вид записи, словарь CHECK: crash / error / anr / log. Значение
--      проверяет и приложение (400 на неизвестный kind), и БД: строка с
--      опечаткой в kind не должна попадать в выборки панели.
--    * message/stack — уже очищенные сервером: email и токены замаскированы,
--      message обрезан до 2 КБ, stack — до 16 КБ (TelemetrySanitizer).
--    * breadcrumbs — jsonb-массив [{"at":…,"name":…,"detail":…}] (не больше
--      100 записей по 200 символов; обрезка тоже на сервере).
--    * occurred_at — время события на устройстве (может быть в прошлом и
--      немного во времени клиента); received_at — серверное время приёма.
--
-- 3. Три индекса под то, что реально читается:
--      idx_telemetry_errors_received_at (received_at DESC) — лента панели
--        «последние отчёты сверху» (GET /api/telemetry/errors);
--      idx_telemetry_errors_kind_received_at (kind, received_at DESC) — та же
--        лента с фильтром по виду (только падения, только ANR и т.д.);
--      idx_telemetry_errors_client_received_at (client_hash, received_at DESC) —
--        разбор «что происходит у одной установки» и группировка повторов.
--
-- 4. Комментарии к таблице и колонкам — смысл видно из \d+.
--
-- Чего миграция НЕ делает:
--   * не заводит внешних ключей и ссылок на users.accounts: отчёт анонимный и
--     обязан переживать удаление аккаунта; связи с аккаунтом нет by design;
--   * не хранит сырой IP, User-Agent, email и токены: всё это либо не
--     принимается, либо маскируется/хэшируется приложением до INSERT;
--   * не заводит триггеров и не пишет в users.admin_audit_log: приём отчёта —
--     не действие администратора, а журнал панели не должен пухнуть от
--     каждого падения тестового приложения;
--   * не задаёт политику хранения (TTL): удаление старых строк — осознанная
--     ручная операция (`DELETE FROM ops.telemetry_errors WHERE received_at < …`),
--     автоматом её не включаем, чтобы не потерять отчёт до разбора.
--
-- Миграция идемпотентна: CREATE SCHEMA/TABLE/INDEX IF NOT EXISTS, CHECK
-- добавляется только если его нет (CREATE TABLE IF NOT EXISTS на уже
-- существующей таблице ограничение не создаст), комментарии можно выполнять
-- повторно. Повторный прогон ничего не меняет.

BEGIN;

-- ── 1. Схема операционных данных ───────────────────────────────────────────

CREATE SCHEMA IF NOT EXISTS ops;

COMMENT ON SCHEMA ops IS
    'Операционные данные сервера, не медицинские и не пользовательские: '
    'телеметрия ошибок тестового мобильного приложения (миграция 41). '
    'Строки можно удалять по возрасту, они не участвуют в каскадах удаления аккаунта.';

-- ── 2. Принятые отчёты об ошибках ──────────────────────────────────────────

CREATE TABLE IF NOT EXISTS ops.telemetry_errors (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    received_at timestamptz NOT NULL DEFAULT now(),
    client_hash text,
    app_version text,
    version_code int,
    platform text,
    os_version text,
    device text,
    kind text NOT NULL,
    error_type text,
    message text,
    stack text,
    occurred_at timestamptz,
    breadcrumbs jsonb,
    ip_hash text
);

-- CHECK отдельным оператором: на таблице, созданной предыдущей версией
-- миграции (или вручную), CREATE TABLE IF NOT EXISTS его не добавит, а
-- словарь вида — часть контракта: в лентах и группировках ожидаются только
-- эти четыре значения.
DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'ops.telemetry_errors'::regclass
           AND c.conname = 'telemetry_errors_kind_check'
    ) THEN
        ALTER TABLE ops.telemetry_errors
            ADD CONSTRAINT telemetry_errors_kind_check
            CHECK (kind IN ('crash', 'error', 'anr', 'log'));
    END IF;
END $do$;

-- ── 3. Индексы под чтение ленты и разбор одной установки ───────────────────

CREATE INDEX IF NOT EXISTS idx_telemetry_errors_received_at
    ON ops.telemetry_errors (received_at DESC);

CREATE INDEX IF NOT EXISTS idx_telemetry_errors_kind_received_at
    ON ops.telemetry_errors (kind, received_at DESC);

CREATE INDEX IF NOT EXISTS idx_telemetry_errors_client_received_at
    ON ops.telemetry_errors (client_hash, received_at DESC);

-- ── 4. Комментарии ─────────────────────────────────────────────────────────

COMMENT ON TABLE ops.telemetry_errors IS
    'Анонимные отчёты об ошибках тестового мобильного приложения (POST /api/telemetry/errors): '
    'падения, ошибки, ANR и логи. PII вычищена сервером до записи, IP хранится только хэшем. '
    'Читает панель (GET /api/telemetry/errors, роль superadmin).';

COMMENT ON COLUMN ops.telemetry_errors.id IS
    'Идентификатор отчёта; возвращается клиенту в ответе 202 {"id": …}.';

COMMENT ON COLUMN ops.telemetry_errors.received_at IS
    'Когда отчёт принял сервер (now()). Лента панели читается по убыванию этой колонки.';

COMMENT ON COLUMN ops.telemetry_errors.client_hash IS
    'Анонимный хэш установки из тела отчёта (clientId). Не телефон и не аккаунт: нужен только для группировки «одна установка — много падений».';

COMMENT ON COLUMN ops.telemetry_errors.app_version IS
    'Версия приложения из отчёта (например, 1.27).';

COMMENT ON COLUMN ops.telemetry_errors.version_code IS
    'versionCode сборки Android из отчёта; NULL, если приложение его не прислало.';

COMMENT ON COLUMN ops.telemetry_errors.platform IS
    'Платформа устройства из отчёта (android, ios, …). Свободный текст: список платформ не ограничен CHECK.';

COMMENT ON COLUMN ops.telemetry_errors.os_version IS
    'Версия ОС из отчёта (например, 13, 17.2).';

COMMENT ON COLUMN ops.telemetry_errors.device IS
    'Модель устройства из отчёта (например, HUAWEI nova 11).';

COMMENT ON COLUMN ops.telemetry_errors.kind IS
    'Вид записи: crash / error / anr / log (CHECK telemetry_errors_kind_check). Неизвестное значение отклоняется 400 ещё до INSERT.';

COMMENT ON COLUMN ops.telemetry_errors.error_type IS
    'Тип исключения или ошибки из отчёта (например, java.lang.NullPointerException).';

COMMENT ON COLUMN ops.telemetry_errors.message IS
    'Текст ошибки после маскировки email/токенов и обрезки до 2 КБ (TelemetrySanitizer).';

COMMENT ON COLUMN ops.telemetry_errors.stack IS
    'Стек после маскировки email/токенов и обрезки до 16 КБ (TelemetrySanitizer).';

COMMENT ON COLUMN ops.telemetry_errors.occurred_at IS
    'Время события на устройстве из отчёта; сервер его не переписывает (часы клиента могут врать — сравнивать с received_at).';

COMMENT ON COLUMN ops.telemetry_errors.breadcrumbs IS
    'События перед ошибкой: jsonb-массив [{"at":…,"name":…,"detail":…}], не больше 100 записей по 200 символов (обрезка на сервере).';

COMMENT ON COLUMN ops.telemetry_errors.ip_hash IS
    'SHA-256 от адреса клиента с солью app.telemetry.ip-hash-salt. Сырой IP не хранится: хэш нужен, чтобы отличить поток от одного источника.';

COMMENT ON INDEX ops.idx_telemetry_errors_received_at IS
    'Лента панели «последние отчёты сверху» (GET /api/telemetry/errors) без сортировки всей таблицы.';

COMMENT ON INDEX ops.idx_telemetry_errors_kind_received_at IS
    'Лента панели с фильтром по виду записи (kind): падения отдельно от ANR и логов.';

COMMENT ON INDEX ops.idx_telemetry_errors_client_received_at IS
    'Разбор «что происходит у одной установки»: последние отчёты одного client_hash.';

COMMIT;
