-- 16_answers_client_id.sql
-- Ключ идемпотентности для ответов мобильного клиента.
--
-- Мобильное приложение шлёт ответы пакетом и повторяет запрос при
-- обрыве связи. client_id генерируется на устройстве (UUID) и должен
-- храниться на сервере, чтобы повтор не создал дубликат.
--
-- Колонка nullable (у старых записей её нет), уникальность — частичный
-- индекс только по непустым значениям: NULL не конфликтует сам с собой.

BEGIN;

ALTER TABLE surveys.answers
    ADD COLUMN IF NOT EXISTS client_id text;

CREATE UNIQUE INDEX IF NOT EXISTS idx_answers_client_id
    ON surveys.answers (client_id)
    WHERE client_id IS NOT NULL;

COMMIT;
