-- 17_auth_profile.sql
-- Собственная аутентификация (email + пароль) и профиль пациента.
--
-- users.accounts по исходной схеме не хранит пароли (предполагался
-- внешний провайдер). Для мобильного клиента с email+паролем
-- добавляем отдельную таблицу credentials, не трогая accounts.
-- Сессии — opaque Bearer-токены (таблица sessions).
-- Профиль пациента — поля, которых нет в users.users.

BEGIN;

-- 1. Учётные данные (пароль отдельно от identity-таблицы).
CREATE TABLE IF NOT EXISTS users.credentials (
    account_id uuid PRIMARY KEY
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    password_hash text NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 2. Сессии: opaque Bearer-токен.
CREATE TABLE IF NOT EXISTS users.sessions (
    token text PRIMARY KEY,
    account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_account ON users.sessions(account_id);

-- 3. Профиль пациента (поля, которых нет в users.users).
CREATE TABLE IF NOT EXISTS users.patient_profiles (
    patient_id uuid PRIMARY KEY
        REFERENCES users.users(id) ON DELETE CASCADE,
    age text,
    place_of_inhabit text,
    allergies text,
    health_notes text,
    photo_base64 text,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS users.patient_diseases (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    disease text NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_patient_diseases_patient
    ON users.patient_diseases(patient_id);

CREATE TABLE IF NOT EXISTS users.patient_medications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    name text NOT NULL,
    dosage text,
    frequency text
);
CREATE INDEX IF NOT EXISTS idx_patient_medications_patient
    ON users.patient_medications(patient_id);

-- 4. Мобильное приложение не собирает дату рождения — только возраст.
ALTER TABLE users.users ALTER COLUMN birthday DROP NOT NULL;

-- 5. Логин по email: уникальность без учёта регистра.
CREATE UNIQUE INDEX IF NOT EXISTS idx_accounts_email_uniq
    ON users.accounts (lower(email))
    WHERE email IS NOT NULL;

COMMIT;
