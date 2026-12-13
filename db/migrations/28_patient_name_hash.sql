-- 28_patient_name_hash.sql
-- Blind index для поиска пациента по имени и фамилии (§2.6 плана
-- рефакторинга backend).
--
-- Поиск в кабинете врача (GET /api/clinician/patients) раньше расшифровывал
-- имя, фамилию и почту каждого пациента и фильтровал строки в памяти: SQL не
-- сравнивает шифротекст. После миграции точное совпадение ищется по
-- HMAC-SHA256 от нормализованного значения (trim + lower + пробелы
-- схлопнуты) — тем же механизмом, что вход по почте ищет
-- users.accounts.email_hash (миграция 18).
--
-- Что создаёт миграция:
--
-- 1. users.users.name_hash text — HMAC-SHA256 от нормализованного имени;
--    users.users.surname_hash text — то же для фамилии. Обе колонки
--    nullable. NULL означает «значение пустое/неизвестно» или «backfill ещё
--    не выполнен». Открытые данные не появляются: имя и фамилия остаются
--    шифротекстом CryptoService (AES-256-GCM), а хэш необратим и без ключа
--    HMAC словарём не восстанавливается.
--
-- 2. Частичные btree-индексы по каждой колонке (WHERE ... IS NOT NULL):
--    поиск всегда идёт по равенству хэша, NULL-строки в индексе не нужны.
--
-- Backfill намеренно НЕ в SQL: HMAC считается ключом
-- app.crypto.email-hash-key, а ключа в SQL нет и быть не должно (иначе он
-- попал бы в файл репозитория и в дамп базы). Строки заполняет Java-раннер
-- security/PatientNameHashRunner при старте приложения: идемпотентно, только
-- NULL-строки, числа пишутся в лог. Пока колонки пусты, поиск врача работает
-- по-старому — перебором расшифрованных строк (ClinicianService), поэтому
-- порядок «сначала миграция, потом деплой» безопасен.
--
-- Миграция идемпотентна: ADD COLUMN IF NOT EXISTS + CREATE INDEX IF NOT
-- EXISTS, повторное применение ничего не меняет и данные не переписывает.

BEGIN;

ALTER TABLE users.users
    ADD COLUMN IF NOT EXISTS name_hash text,
    ADD COLUMN IF NOT EXISTS surname_hash text;

COMMENT ON COLUMN users.users.name_hash IS
    'Blind index (§2.6): HMAC-SHA256 от нормализованного имени (trim + lower + схлопнутые пробелы), ключ app.crypto.email-hash-key. NULL — имя пустое/неизвестно или backfill не выполнен.';

COMMENT ON COLUMN users.users.surname_hash IS
    'Blind index (§2.6): HMAC-SHA256 от нормализованной фамилии (trim + lower + схлопнутые пробелы), ключ app.crypto.email-hash-key. NULL — фамилия пустая/неизвестна или backfill не выполнен.';

CREATE INDEX IF NOT EXISTS idx_users_name_hash
    ON users.users (name_hash)
    WHERE name_hash IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_users_surname_hash
    ON users.users (surname_hash)
    WHERE surname_hash IS NOT NULL;

COMMIT;
