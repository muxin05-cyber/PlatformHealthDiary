-- 18_email_hash.sql
-- Email аккаунта: шифруется, для поиска при логине — HMAC-SHA256.
--
-- Раньше users.accounts.email хранился открытым, и поиск шёл по
-- lower(email). Теперь email — шифротекст, а уникальность и поиск
-- держатся на email_hash (ключевой хеш, не восстанавливается словарём).

BEGIN;

ALTER TABLE users.accounts
    ADD COLUMN IF NOT EXISTS email_hash text;

-- Старый индекс по открытому email больше не нужен.
DROP INDEX IF EXISTS users.idx_accounts_email_uniq;

CREATE UNIQUE INDEX IF NOT EXISTS idx_accounts_email_hash
    ON users.accounts (email_hash)
    WHERE email_hash IS NOT NULL;

COMMIT;
