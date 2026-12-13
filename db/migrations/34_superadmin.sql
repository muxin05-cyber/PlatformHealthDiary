-- 34_superadmin.sql
-- Серверная часть панели супер-администратора: роль superadmin и журнал
-- действий администратора.
--
-- Что делает миграция:
--
-- 1. Добавляет значение 'superadmin' в CHECK users.account_roles
--    (constraint account_roles_role_code_check). До неё роли панели в схеме
--    не было: account_roles принимал только patient / clinician /
--    survey_architect / analytics_viewer / admin, поэтому INSERT роли
--    superadmin падал бы на CHECK.
--
--    Роль — это отдельный аккаунт, а не флаг «admin»: вход в панель идёт
--    отдельным эндпоинтом POST /api/superadmin/login, и обычный
--    администратор базы знаний (admin) прав на удаление пользователей
--    не получает. Роль выдаётся вручную:
--        INSERT INTO users.account_roles(account_id, role_code)
--        VALUES ('<users.accounts.id>', 'superadmin');
--
-- 2. Создаёт users.admin_audit_log — журнал действий супер-администратора:
--    кто (actor_account_id), что (action: delete_patient / delete_doctor /
--    delete_account / login / …), над кем (target_account_id,
--    target_user_id, target_role) и когда (created_at), плюс краткая
--    сводка в details (jsonb). Журнал пишет приложение (SuperAdminService),
--    а не триггер: событие «вход в панель» в БД не выражается, а удаление
--    пользователя и вход должны попадать в один журнал.
--
--    Внешних ключей на target НЕТ и быть не должно: запись журнала обязана
--    переживать удаление пользователя, иначе жёсткое удаление падало бы на
--    RESTRICT или уносило бы с собой след самого удаления.
--
--    actor_account_id → users.accounts(id) с ON DELETE SET NULL, а не
--    RESTRICT: супер-администратора тоже можно удалить (второй
--    superadmin), и жёсткое удаление аккаунта не должно упираться в его же
--    журнал. Запись при этом остаётся: email администратора на момент
--    действия дублируется в details.actorEmail, а строка журнала — это
--    история действия, а не ссылка на живую учётку.
--
-- 3. Индекс idx_admin_audit_created_at (created_at DESC, id DESC) — под
--    запрос панели «последние записи по убыванию времени». По одному
--    created_at индекс не даёт стабильного порядка для записей, попавших
--    в одну микросекунду: id в DESC добирает его без сортировки в памяти.
--
-- Чего миграция НЕ делает:
--   * не проверяет, что в базе останется хотя бы один superadmin при
--     удалении роли (это делает приложение: 409 «последний
--     супер-администратор»), и не заводит триггеров — DDL-триггер
--     помешал бы ручному восстановлению доступа;
--   * не выдаёт роль ни одному аккаунту: супер-администратор заводится
--     вручную (см. db/README.md, «Супер-администратор панели»);
--   * не меняет users.account_patient_links, doctor_profiles и прочие
--     таблицы удаления: порядок удаления живёт в AccountDeletionRepository
--     и покрыт AccountDeletionIT.
--
-- Миграция идемпотентна: CHECK пересоздаётся только если значения
-- 'superadmin' в нём нет, таблица и индекс — CREATE … IF NOT EXISTS,
-- комментарии можно выполнять повторно. Повторный прогон ничего не меняет.

BEGIN;

-- ── 1. Роль superadmin в CHECK users.account_roles ─────────────────────────

DO $do$
DECLARE
    current_def text;
BEGIN
    SELECT pg_catalog.pg_get_constraintdef(c.oid)
      INTO current_def
      FROM pg_catalog.pg_constraint c
     WHERE c.conrelid = 'users.account_roles'::regclass
       AND c.conname = 'account_roles_role_code_check';

    IF current_def IS NULL THEN
        -- Constraint нет вовсе (схема собрана иначе) — заводим с полным
        -- списком значений, включая исторические.
        ALTER TABLE users.account_roles
            ADD CONSTRAINT account_roles_role_code_check
            CHECK (role_code IN (
                'patient',
                'clinician',
                'survey_architect',
                'analytics_viewer',
                'admin',
                'superadmin'
            ));
    ELSIF current_def NOT LIKE '%superadmin%' THEN
        -- Разбор строки определения устойчивее, чем «IF EXISTS + ADD»:
        -- проверяется именно наличие значения, а не факт constraint.
        ALTER TABLE users.account_roles
            DROP CONSTRAINT account_roles_role_code_check;

        ALTER TABLE users.account_roles
            ADD CONSTRAINT account_roles_role_code_check
            CHECK (role_code IN (
                'patient',
                'clinician',
                'survey_architect',
                'analytics_viewer',
                'admin',
                'superadmin'
            ));
    END IF;
END $do$;

COMMENT ON CONSTRAINT account_roles_role_code_check ON users.account_roles IS
    'Допустимые роли аккаунта: patient, clinician, survey_architect, analytics_viewer, admin, superadmin (панель супер-администратора, миграция 34).';

-- ── 2. Журнал действий супер-администратора ────────────────────────────────

CREATE TABLE IF NOT EXISTS users.admin_audit_log (
    id bigserial PRIMARY KEY,
    actor_account_id uuid
        REFERENCES users.accounts(id) ON DELETE SET NULL,
    action text NOT NULL,
    target_user_id uuid,
    target_account_id uuid,
    target_role text,
    details jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- ── 3. Индекс «последние записи сверху» ────────────────────────────────────

CREATE INDEX IF NOT EXISTS idx_admin_audit_created_at
    ON users.admin_audit_log (created_at DESC, id DESC);

COMMENT ON TABLE users.admin_audit_log IS
    'Журнал действий супер-администратора: вход в панель, жёсткое удаление пациента/врача. Пишет приложение (SuperAdminService), запись переживает удаление цели.';

COMMENT ON COLUMN users.admin_audit_log.id IS
    'Порядковый номер записи (bigserial): даёт стабильный порядок записей с одинаковым created_at.';

COMMENT ON COLUMN users.admin_audit_log.actor_account_id IS
    'Кто выполнил действие: users.accounts.id супер-администратора. ON DELETE SET NULL — удаление администратора не отменяет удаление его учётки и не стирает журнал; email на момент действия лежит в details.actorEmail.';

COMMENT ON COLUMN users.admin_audit_log.action IS
    'Что сделано: delete_patient / delete_doctor / delete_account / login. Свободный текст (CHECK нет осознанно): набор действий панели будет расти.';

COMMENT ON COLUMN users.admin_audit_log.target_user_id IS
    'users.users.id цели (строка пациента врача/пациента). FK нет: цель удаляется этой же операцией, которую журнал и фиксирует.';

COMMENT ON COLUMN users.admin_audit_log.target_account_id IS
    'users.accounts.id цели. FK нет по той же причине: запись обязана переживать удаление аккаунта.';

COMMENT ON COLUMN users.admin_audit_log.target_role IS
    'Роль цели на момент действия (clinician / survey_architect / patient / …): после удаления по account_roles её уже не восстановить.';

COMMENT ON COLUMN users.admin_audit_log.details IS
    'Краткая сводка действия (JSON): email и имя цели, число удалённых шаблонов и файлов, actorEmail администратора.';

COMMENT ON COLUMN users.admin_audit_log.created_at IS
    'Когда действие произошло (серверное время, now()). Лента читается по убыванию.';

COMMIT;
