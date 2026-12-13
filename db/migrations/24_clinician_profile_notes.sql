-- 24_clinician_profile_notes.sql
-- Серверный источник правды для кабинета врача: профиль врача, заметки
-- врача по пациенту и дата следующего приёма.
--
-- До v194 профиль врача (creatorProfile: имя, фамилия, специальность,
-- должность, клиника, город, почта, телефон, «о себе», фото) и заметки с
-- датой приёма жили только в localStorage браузера. Смена браузера или
-- устройства теряла данные, а подпись в интерфейсе («хранится в этом
-- браузере») была честной, но неудобной. Теперь сервер — источник правды,
-- а localStorage остаётся локальным кэшем и офлайн-очередью.
--
-- Что создаёт миграция:
--
-- 1. users.doctor_profiles — профиль врача, одна строка на аккаунт
--    (account_id — PK, ON DELETE CASCADE). Персональные текстовые поля
--    шифруются прикладным ключом (AES-256-GCM, CryptoService), поэтому
--    колонки называются *_encrypted: в БД лежит тот же формат
--    keyId:base64(iv):base64(ciphertext), что у users.patient_profiles.
--    Фото тоже шифруется (это персональные данные, base64 data URL внутри
--    шифротекста — как photo_base64 у пациента, только имя колонки честное).
--    updated_at — версия строки для ответа API (updatedAt в DTO).
--
-- 2. surveys.clinician_patient_notes — заметки врача по пациенту.
--    Заметки личные: они не видны другим врачам и пациенту, поэтому
--    выборка всегда идёт по clinician_account_id = текущий врач.
--    body_encrypted — текст заметки в шифрованном виде: заметка содержит
--    клиническую информацию, в БД открытым текстом её быть не должно.
--    Индекс (clinician_account_id, patient_id, created_at DESC) — ровно
--    под запрос «мои заметки по этому пациенту, новые сверху».
--
-- 3. surveys.clinician_patient_visits — дата следующего приёма у врача
--    для пациента: одна строка на пару (врач, пациент), PK по ней же.
--    next_visit_date nullable: «дата не назначена» — это NULL, а не
--    пустая строка. updated_at — когда дата менялась в последний раз.
--
-- Миграция идемпотентна: все объекты — CREATE … IF NOT EXISTS, повторное
-- применение ничего не меняет. Данные не переписываются: таблицы новые,
-- существующие строки (демо-аккаунты, опросы, прохождения) не трогаются.

BEGIN;

-- ── 1. Профиль врача ────────────────────────────────────────────────────────

CREATE TABLE IF NOT EXISTS users.doctor_profiles (
    account_id uuid PRIMARY KEY
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    first_name_encrypted text,
    last_name_encrypted text,
    profession_encrypted text,
    position_encrypted text,
    workplace_encrypted text,
    city_encrypted text,
    email_encrypted text,
    phone_encrypted text,
    bio_encrypted text,
    photo_encrypted text,
    updated_at timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE users.doctor_profiles IS
    'Профиль врача (creatorProfile конструктора): одна строка на аккаунт; текстовые поля и фото зашифрованы AES-256-GCM.';

COMMENT ON COLUMN users.doctor_profiles.account_id IS
    'Аккаунт врача; профиль удаляется вместе с аккаунтом (ON DELETE CASCADE).';

COMMENT ON COLUMN users.doctor_profiles.first_name_encrypted IS
    'Имя врача, шифротекст CryptoService (keyId:base64(iv):base64(ct)).';

COMMENT ON COLUMN users.doctor_profiles.photo_encrypted IS
    'Фото врача: base64 data URL внутри шифротекста, как photo_base64 у пациента.';

COMMENT ON COLUMN users.doctor_profiles.updated_at IS
    'Версия профиля: updatedAt в ответе API, строго возрастает при каждом PUT.';

-- ── 2. Заметки врача по пациенту ────────────────────────────────────────────

CREATE TABLE IF NOT EXISTS surveys.clinician_patient_notes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    clinician_account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    body_encrypted text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_clinician_notes_patient_time
    ON surveys.clinician_patient_notes(clinician_account_id, patient_id, created_at DESC);

COMMENT ON TABLE surveys.clinician_patient_notes IS
    'Личные заметки врача по пациенту: видны только этому врачу, текст зашифрован.';

COMMENT ON COLUMN surveys.clinician_patient_notes.body_encrypted IS
    'Текст заметки, шифротекст CryptoService; открытый текст в БД не хранится.';

COMMENT ON COLUMN surveys.clinician_patient_notes.clinician_account_id IS
    'Автор заметки: выборка и удаление всегда ограничены текущим врачом.';

-- ── 3. Следующий приём ──────────────────────────────────────────────────────

CREATE TABLE IF NOT EXISTS surveys.clinician_patient_visits (
    clinician_account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    next_visit_date date,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinician_account_id, patient_id)
);

COMMENT ON TABLE surveys.clinician_patient_visits IS
    'Дата следующего приёма у врача для пациента: одна строка на пару (врач, пациент).';

COMMENT ON COLUMN surveys.clinician_patient_visits.next_visit_date IS
    'Дата приёма без времени; NULL — приём не назначен.';

COMMIT;
