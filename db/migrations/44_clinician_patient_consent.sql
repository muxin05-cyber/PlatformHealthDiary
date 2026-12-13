-- 44_clinician_patient_consent.sql
-- Согласие пациента на добавление врача (режим «запрос → подтверждение»).
--
-- До этой миграции врач добавлял пациента в «Мои пациенты» сразу
-- (POST /api/clinician/patients/{id}/mine → строка в
-- users.clinician_patients), и с этого момента видел всё: карточку,
-- прохождения, ответы, статистику, мог назначать опросы и писать заметки.
-- Пациент об этом не узнавал и повлиять не мог. Новый сценарий:
--
--   * врач отправляет ЗАПРОС (POST .../mine) → status = 'pending';
--   * пациент видит запрос (GET /api/patients/doctor-requests), видит, кто
--     его приглашает, и какие данные откроются после подтверждения
--     (dataScopes), и подтверждает или отклоняет
--     (POST .../doctor-requests/{id}/approve | .../decline);
--   * врач видит пациента в «Моих пациентах» ТОЛЬКО со status = 'accepted';
--     до подтверждения ни один врачебный эндпоинт по пациенту не отдаёт
--     данных (403), pending-запросы показываются отдельным списком
--     (GET /api/clinician/patients/requests: имя и дата запроса, без
--     медицинских данных);
--   * пациент может убрать врача из своих (DELETE /api/patients/doctors/{id})
--     → status = 'declined', доступ закрывается, врач получает событие в
--     ленту кабинета.
--
-- Что создаёт миграция (всё — в существующей таблице users.clinician_patients,
-- отдельная таблица запросов не нужна: одна пара «врач + пациент» = одна
-- связь, у которой есть текущее состояние):
--
-- 1. status text NOT NULL DEFAULT 'accepted'
--    Текущее состояние связи: 'pending' | 'accepted' | 'declined'
--    (CHECK clinician_patients_status_check). DEFAULT 'accepted' — потому что
--    строка таблицы исторически означала именно действующую связь: так
--    существующие данные, SQL-сиды и тесты остаются в прежнем смысле, а
--    API всегда пишет статус явно ('pending' при запросе). Обратная
--    последовательность (DEFAULT 'pending' + UPDATE всех строк на
--    'accepted') дала бы тот же результат для уже существующих строк, но
--    любой INSERT в обход API молча создавал бы невидимого пациента.
--
-- 2. id uuid NOT NULL DEFAULT gen_random_uuid() + уникальный индекс
--    idx_clinician_patients_request_id. Публичный идентификатор запроса:
--    пациент подтверждает запрос по нему
--    (POST /api/patients/doctor-requests/{requestId}/approve), поэтому id не
--    должен меняться при повторной отправке запроса — это одна и та же
--    связь. Первичный ключ остаётся прежним: пара «врач + пациент» —
--    естественный ключ, id только адресует запрос в API.
--
-- 3. requested_at timestamptz NOT NULL DEFAULT now()
--    Когда запрос отправлен. У существующих строк заполняется added_at:
--    это одна и та же дата (до миграции добавление и было запросом),
--    и backfill идёт только в момент создания колонки, поэтому повторное
--    применение миграции не переписывает requested_at новых запросов.
--
-- 4. responded_at timestamptz NULL
--    Когда пациент ответил (подтвердил или отклонил). NULL — ответа ещё нет
--    (pending) или строка существовала до согласия. Вместе с status даёт
--    «пациент у врача с …» = coalesce(responded_at, added_at).
--
-- 5. requested_by_account_id uuid NULL REFERENCES users.accounts(id)
--    Кто отправил запрос. Сейчас это всегда аккаунт врача (пациентский
--    эндпоинт «добавить врача» не существует), но колонка фиксирует факт
--    явно и переживает будущие сценарии (запрос от администратора клиники).
--    У существующих строк заполняется clinician_account_id — тоже врач.
--    ON DELETE SET NULL: удаление аккаунта автора не должно удалять связь
--    (её удаляет каскад по clinician_account_id).
--
-- 6. idx_clinician_patients_patient_status (patient_id, status) — под запросы
--    пациента: «мои врачи» (accepted + pending) и «запросы ко мне» (pending).
--    Список врача идёт по префиксу первичного ключа (clinician_account_id),
--    поэтому отдельного индекса по паре «врач + status» не нужно.
--
-- 7. CHECK clinician_history_event_type_check пересоздаётся с новыми типами
--    событий ленты кабинета (миграция 31 + 33 дали шесть значений):
--      patient_requested — врач отправил запрос пациенту;
--      patient_accepted  — пациент подтвердил (связь активна);
--      patient_declined  — пациент отклонил запрос;
--      patient_unlinked  — пациент убрал врача из своих.
--    Значение patient_added остаётся в наборе: старые события ленты читаются
--    и после миграции, а CHECK обязан пропускать уже записанные строки.
--
-- Чего миграция НЕ делает:
--   * не удаляет и не переписывает существующие связи: они становятся
--     accepted (это и есть backfill — до согласия все они были действующими);
--   * не трогает users.clinician_hidden_patients (deprecated, миграция 30) и
--     surveys.clinician_patient_notes / clinician_patient_visits: заметки и
--     даты приёма остаются, доступ к ним закрывает API (403), а не схема —
--     врач снова увидит их, когда пациент подтвердит запрос;
--   * не создаёт событий в users.clinician_history задним числом.
--
-- Миграция идемпотентна: ADD COLUMN IF NOT EXISTS, CREATE INDEX IF NOT
-- EXISTS и проверка ограничения по pg_constraint. Backfill requested_at
-- выполняется только при создании колонки (DO-блок), безусловный UPDATE
-- заполняет только NULL в requested_by_account_id — повторный прогон ничего
-- не меняет и не падает.

BEGIN;

-- 1. Состояние связи. DEFAULT 'accepted': строка таблицы всегда означала
--    действующую связь, поэтому существующие данные и SQL-сиды сохраняют
--    смысл, а API пишет 'pending' явно.
ALTER TABLE users.clinician_patients
    ADD COLUMN IF NOT EXISTS status text NOT NULL DEFAULT 'accepted';

DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'users.clinician_patients'::regclass
           AND c.conname = 'clinician_patients_status_check'
    ) THEN
        ALTER TABLE users.clinician_patients
            ADD CONSTRAINT clinician_patients_status_check
            CHECK (status IN ('pending', 'accepted', 'declined'));
    END IF;
END $do$;

-- 2. Идентификатор запроса: по нему пациент подтверждает/отклоняет.
ALTER TABLE users.clinician_patients
    ADD COLUMN IF NOT EXISTS id uuid NOT NULL DEFAULT gen_random_uuid();

CREATE UNIQUE INDEX IF NOT EXISTS idx_clinician_patients_request_id
    ON users.clinician_patients(id);

-- 3. Когда запрос отправлен. У существующих строк — added_at (та же дата):
--    backfill выполняется только при создании колонки, чтобы повторный
--    прогон не переписывал requested_at новых запросов.
DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM information_schema.columns c
         WHERE c.table_schema = 'users'
           AND c.table_name = 'clinician_patients'
           AND c.column_name = 'requested_at'
    ) THEN
        ALTER TABLE users.clinician_patients
            ADD COLUMN requested_at timestamptz NOT NULL DEFAULT now();

        UPDATE users.clinician_patients
           SET requested_at = added_at;
    END IF;
END $do$;

-- 4. Когда пациент ответил. NULL — ответа ещё нет.
ALTER TABLE users.clinician_patients
    ADD COLUMN IF NOT EXISTS responded_at timestamptz;

-- 5. Кто отправил запрос: аккаунт врача (см. комментарий выше).
DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM information_schema.columns c
         WHERE c.table_schema = 'users'
           AND c.table_name = 'clinician_patients'
           AND c.column_name = 'requested_by_account_id'
    ) THEN
        ALTER TABLE users.clinician_patients
            ADD COLUMN requested_by_account_id uuid NULL
                REFERENCES users.accounts(id) ON DELETE SET NULL;

        UPDATE users.clinician_patients
           SET requested_by_account_id = clinician_account_id;
    END IF;

    -- Новые строки (запросы) заполняют колонку в API; страховка для строк,
    -- вставленных SQL-ом напрямую: автор запроса = врач.
    UPDATE users.clinician_patients
       SET requested_by_account_id = clinician_account_id
     WHERE requested_by_account_id IS NULL;
END $do$;

-- 6. Индексы пациента: «мои врачи» (accepted + pending) и «запросы ко мне».
CREATE INDEX IF NOT EXISTS idx_clinician_patients_patient_status
    ON users.clinician_patients(patient_id, status);

-- 7. Новые типы событий ленты кабинета. PostgreSQL не умеет дополнять CHECK
--    на месте (ALTER CONSTRAINT меняет только отложенность), поэтому
--    ограничение пересоздаётся — как в миграции 33.
DO $do$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'users.clinician_history'::regclass
           AND c.conname = 'clinician_history_event_type_check'
    ) THEN
        ALTER TABLE users.clinician_history
            DROP CONSTRAINT IF EXISTS clinician_history_event_type_check;
    END IF;

    ALTER TABLE users.clinician_history
        ADD CONSTRAINT clinician_history_event_type_check
        CHECK (event_type IN (
            'patient_added',
            'patient_removed',
            'patient_restored',
            'note_added',
            'survey_completed',
            'survey_removed',
            'patient_requested',
            'patient_accepted',
            'patient_declined',
            'patient_unlinked'
        ));
END $do$;

COMMENT ON TABLE users.clinician_patients IS
    'Связь «врач + пациент» с согласием пациента: status pending → accepted/declined. В «Моих пациентах» и в аналитике кабинета участвуют только accepted. Строка не удаляется при отказе: она хранит историю запроса, повторный запрос меняет статус на pending.';

COMMENT ON COLUMN users.clinician_patients.status IS
    'Состояние связи: pending (врач отправил запрос, пациент не ответил) | accepted (пациент подтвердил, врач видит данные) | declined (пациент отклонил или убрал врача). CHECK clinician_patients_status_check. DEFAULT accepted — для строк, вставленных SQL-ом в обход API; API всегда пишет статус явно.';

COMMENT ON COLUMN users.clinician_patients.id IS
    'Публичный id запроса (requestId): по нему пациент подтверждает или отклоняет запрос. Не меняется при повторной отправке — это одна и та же связь.';

COMMENT ON COLUMN users.clinician_patients.requested_at IS
    'Когда врач отправил запрос. У строк до миграции 44 равно added_at.';

COMMENT ON COLUMN users.clinician_patients.responded_at IS
    'Когда пациент ответил на запрос (подтвердил или отклонил); NULL — ответа ещё нет. «Пациент у врача с …» = coalesce(responded_at, added_at).';

COMMENT ON COLUMN users.clinician_patients.requested_by_account_id IS
    'users.accounts.id того, кто отправил запрос (сейчас всегда аккаунт врача); NULL — запрос создан до миграции 44 и не заполнен.';

COMMENT ON COLUMN users.clinician_patients.added_at IS
    'Когда врач впервые добавил пациента (дата первого запроса); повторный запрос после отказа её не меняет — дата отказа/ответа в responded_at.';

COMMENT ON COLUMN users.clinician_history.event_type IS
    'patient_added | patient_removed | patient_restored | note_added | survey_completed | survey_removed | patient_requested | patient_accepted | patient_declined | patient_unlinked (CHECK clinician_history_event_type_check).';

COMMENT ON TABLE users.clinician_history IS
    'Лента событий кабинета врача: запрос пациенту и его ответ (подтвердил/отклонил/убрал врача), пациент добавлен/убран/восстановлен, добавлена заметка, пройден опрос, пациент отменил опрос. Событие переживает пациента (patient_id → NULL), имя фиксируется в details.displayName.';

COMMIT;
