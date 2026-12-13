-- 19_survey_access_codes.sql
-- Коды доступа к опросу: короткий код, который врач передаёт пациенту.
--
-- Пациент вводит код в приложении и получает назначение на опрос,
-- даже если опрос не доступен всем (access_level <> 'all'). Код
-- нормализуется в верхний регистр без дефисов, хранится уникальным.
-- Ограничения max_uses / expires_at позволяют врачу выдать временный
-- или ограниченный по числу пациентов код.

BEGIN;

CREATE TABLE IF NOT EXISTS surveys.survey_access_codes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    survey_template_id uuid NOT NULL REFERENCES surveys.survey_templates(id) ON DELETE CASCADE,
    code text NOT NULL UNIQUE,
    created_by_account_id uuid REFERENCES users.accounts(id) ON DELETE SET NULL,
    expires_at timestamptz,
    max_uses integer,
    used_count integer NOT NULL DEFAULT 0,
    is_active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT survey_access_codes_max_uses_check CHECK (max_uses IS NULL OR max_uses > 0),
    CONSTRAINT survey_access_codes_used_count_check CHECK (used_count >= 0)
);

CREATE INDEX IF NOT EXISTS idx_access_codes_template
    ON surveys.survey_access_codes(survey_template_id);

COMMIT;
