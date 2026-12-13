-- 31_clinician_patients.sql
-- «Мои пациенты» врача и лента событий кабинета (новый сценарий кабинета).
--
-- До этой миграции кабинет показывал ВСЕХ пациентов всем врачам: пациенты не
-- «принадлежали» врачу. Из-за этого статистика кабинета считалась по чужим
-- пациентам, а длинный общий список приходилось скрывать вручную (миграция 30,
-- users.clinician_hidden_patients). Новый сценарий:
--
--   * «Мои пациенты» — те, кого врач сам добавил из общего списка;
--   * анализ и списки кабинета считаются только по ним;
--   * удаление пациента у врача = убрать из «моих» (данные пациента остаются:
--     прохождения, ответы, заметки);
--   * «История» — лента событий: пациент добавлен / удалён / восстановлен,
--     добавлена заметка, пройден опрос.
--
-- Что создаёт миграция:
--
-- 1. users.clinician_patients — одна строка на пару «врач + пациент».
--    Первичный ключ по паре даёт идемпотентность добавления (повторный POST
--    не создаёт вторую строку, ON CONFLICT DO NOTHING). clinician_account_id —
--    users.accounts.id аккаунта врача (кабинет работает с аккаунтами),
--    patient_id — users.users.id пациента (прохождения, ответы и профиль
--    пациента привязаны к users.users, как в миграциях 24 и 30).
--    added_at — когда врач добавил пациента (пригодится кабинету для
--    сортировки и карточки).
--
-- 2. idx_clinician_patients_clinician — индекс по clinician_account_id.
--    Префикс первичного ключа его покрывает, но индекс объявлен отдельно, как
--    и в миграции 30: явный индекс не зависит от того, что кто-то расширит
--    первичный ключ, а фильтр «пациенты этого врача» стоит в списке, в
--    аналитике и в проверке «чужой пациент не твой».
--
-- 3. users.clinician_history — события кабинета врача:
--    * clinician_account_id — чей кабинет (ON DELETE CASCADE: удалили
--      аккаунт врача — его лента уходит вместе с ним);
--    * patient_id — о ком событие; ON DELETE SET NULL, потому что событие
--      переживает пациента: при удалении аккаунта пациента строка остаётся,
--      а имя, зафиксированное на момент события, лежит в details.displayName
--      и отдаётся вместо ссылки на пациента;
--    * event_type — patient_added | patient_removed | patient_restored |
--      note_added | survey_completed (CHECK constraint);
--    * details jsonb — краткое описание события (displayName, текст заметки,
--      название опроса и т. п.); NOT NULL DEFAULT '{}';
--    * created_at — когда событие произошло; лента читается по убыванию.
--
-- 4. idx_clinician_history_clinician_time (clinician_account_id, created_at
--    DESC) — под запрос «лента этого врача, новые сверху», который выполняется
--    при каждом открытии экрана «История».
--
-- Что миграция НЕ делает:
--   * не удаляет users.clinician_hidden_patients (миграция 30). Таблица
--     остаётся ради совместимости и «Скрытых» до переделки веба, но новая
--     логика кабинета на неё не опирается: удаление пациента у врача — это
--     DELETE из users.clinician_patients, событие — строка в
--     users.clinician_history. Данные из скрытых в «удалённые» НЕ переносятся:
--     скрытие и удаление — разные действия, и делать из одного другое молча
--     нельзя;
--   * не переписывает существующие данные: пустая таблица «моих» — это
--     «врач ещё никого не добавил», а не «у всех отобрали пациентов»;
--   * не меняет вьюхи, функции и триггеры.
--
-- Миграция идемпотентна: CREATE TABLE IF NOT EXISTS, CREATE INDEX IF NOT EXISTS
-- и проверка CHECK по pg_constraint, поэтому повторное применение ничего не
-- меняет и не падает.

BEGIN;

CREATE TABLE IF NOT EXISTS users.clinician_patients (
    clinician_account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    added_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinician_account_id, patient_id)
);

CREATE INDEX IF NOT EXISTS idx_clinician_patients_clinician
    ON users.clinician_patients(clinician_account_id);

CREATE TABLE IF NOT EXISTS users.clinician_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    clinician_account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    patient_id uuid NULL
        REFERENCES users.users(id) ON DELETE SET NULL,
    event_type text NOT NULL,
    details jsonb NOT NULL DEFAULT '{}',
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_clinician_history_clinician_time
    ON users.clinician_history(clinician_account_id, created_at DESC);

DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'users.clinician_history'::regclass
           AND c.conname = 'clinician_history_event_type_check'
    ) THEN
        ALTER TABLE users.clinician_history
            ADD CONSTRAINT clinician_history_event_type_check
            CHECK (event_type IN (
                'patient_added',
                'patient_removed',
                'patient_restored',
                'note_added',
                'survey_completed'
            ));
    END IF;
END $do$;

COMMENT ON TABLE users.clinician_patients IS
    '«Мои пациенты» врача: пары «врач + пациент», добавленные врачом вручную. По ним считаются список кабинета и аналитика. Удаление строки — это «убрать из моих», данные пациента не удаляются.';

COMMENT ON COLUMN users.clinician_patients.clinician_account_id IS
    'users.accounts.id врача; удаление аккаунта убирает и его список «мои» (ON DELETE CASCADE).';

COMMENT ON COLUMN users.clinician_patients.patient_id IS
    'users.users.id пациента (прохождения, ответы, профиль живут в users.users); удаление пациента убирает строку.';

COMMENT ON COLUMN users.clinician_patients.added_at IS
    'Когда врач добавил пациента в «мои»; повторный POST строку не меняет.';

COMMENT ON TABLE users.clinician_history IS
    'Лента событий кабинета врача: пациент добавлен/удалён/восстановлен, добавлена заметка, пройден опрос. Событие переживает пациента (patient_id → NULL), имя фиксируется в details.displayName.';

COMMENT ON COLUMN users.clinician_history.clinician_account_id IS
    'Чей кабинет: users.accounts.id врача; удаление аккаунта удаляет его ленту (ON DELETE CASCADE).';

COMMENT ON COLUMN users.clinician_history.patient_id IS
    'О ком событие; NULL — пациент удалён из базы, имя берётся из details.displayName.';

COMMENT ON COLUMN users.clinician_history.event_type IS
    'patient_added | patient_removed | patient_restored | note_added | survey_completed (CHECK clinician_history_event_type_check).';

COMMENT ON COLUMN users.clinician_history.details IS
    'Краткое описание события (JSON): displayName, текст заметки или название опроса, связанные id. Показывается в ленте без дополнительных запросов.';

COMMENT ON COLUMN users.clinician_history.created_at IS
    'Когда событие произошло (серверное время); лента читается по убыванию.';

COMMIT;
