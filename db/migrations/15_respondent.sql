-- ============================================================
-- HealthDiary · часть 15 из 15 — кто заполняет опрос
-- Новое поле конструктора: meta.respondent = patient | clinician | mixed.
-- Значение хранится в definition, а здесь получает справочник и проекцию
-- для запросов «покажи опросы для врача» и «кто должен получить назначение».
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 15.1 Справочник respondent_kinds ----------
CREATE TABLE IF NOT EXISTS surveys.respondent_kinds (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  ui_code      TEXT UNIQUE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE surveys.respondent_kinds IS
  'Кто заполняет опрос. ui_code — значение meta.respondent из конструктора: patient, clinician, mixed.';
COMMENT ON COLUMN surveys.respondent_kinds.code IS
  'Стабильный код БД. Совпадает с ui_code, чтобы импорт не требовал перекодирования.';
COMMENT ON COLUMN surveys.respondent_kinds.ui_code IS
  'Значение из meta.respondent. NULL — только для устаревших строк.';

INSERT INTO surveys.respondent_kinds (code, display_name, ui_code) VALUES
  ('patient',   'Пациент',  'patient'),
  ('clinician', 'Врач',     'clinician'),
  ('mixed',     'Смешанно', 'mixed')
ON CONFLICT (code) DO NOTHING;

-- ---------- 15.2 Проекции на шаблон и версию ----------
-- Шаблон отвечает на вопрос «кто получает опрос сейчас»;
-- версия сохраняет значение на момент редакции, как instruction/category_label.
ALTER TABLE surveys.survey_templates
  ADD COLUMN IF NOT EXISTS respondent_code TEXT NOT NULL DEFAULT 'patient';

ALTER TABLE surveys.survey_template_versions
  ADD COLUMN IF NOT EXISTS respondent_code TEXT NOT NULL DEFAULT 'patient';

COMMENT ON COLUMN surveys.survey_templates.respondent_code IS
  'Текущее значение meta.respondent. По умолчанию patient — как у старых опросов.';
COMMENT ON COLUMN surveys.survey_template_versions.respondent_code IS
  'Значение meta.respondent на момент версии; синхронизируется импортёром вместе с definition.';

-- ---------- 15.3 FK на справочник ----------
DO $do$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conname = 'survey_templates_respondent_fk'
      AND conrelid = 'surveys.survey_templates'::regclass
  ) THEN
    ALTER TABLE surveys.survey_templates
      ADD CONSTRAINT survey_templates_respondent_fk
      FOREIGN KEY (respondent_code)
      REFERENCES surveys.respondent_kinds(code)
      ON UPDATE CASCADE ON DELETE RESTRICT;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint
    WHERE conname = 'survey_template_versions_respondent_fk'
      AND conrelid = 'surveys.survey_template_versions'::regclass
  ) THEN
    ALTER TABLE surveys.survey_template_versions
      ADD CONSTRAINT survey_template_versions_respondent_fk
      FOREIGN KEY (respondent_code)
      REFERENCES surveys.respondent_kinds(code)
      ON UPDATE CASCADE ON DELETE RESTRICT;
  END IF;
END $do$;

-- ---------- 15.4 Индекс для выборки врачебных опросов ----------
CREATE INDEX IF NOT EXISTS idx_survey_templates_respondent
  ON surveys.survey_templates (respondent_code);

COMMIT;
