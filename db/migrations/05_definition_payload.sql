-- ============================================================
-- HealthDiary · часть 05 из 14 — слой определения (payload)
-- Главное решение архитектуры: версия хранит объект survey из экспорта
-- как есть. Нормализованные таблицы становятся проекциями, а новое поле
-- конструктора не требует миграции и не теряется.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 05.1 Версия: определение + метаданные импорта ----------
ALTER TABLE surveys.survey_template_versions
  ADD COLUMN IF NOT EXISTS definition             JSONB NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS definition_schema      INTEGER NOT NULL DEFAULT 1,
  ADD COLUMN IF NOT EXISTS definition_digest      TEXT,
  ADD COLUMN IF NOT EXISTS source_format          TEXT,
  ADD COLUMN IF NOT EXISTS source_format_version  INTEGER,
  ADD COLUMN IF NOT EXISTS source_import_id       UUID REFERENCES surveys.import_sources(id) ON DELETE SET NULL,
  ADD COLUMN IF NOT EXISTS normalized_at          TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS instruction            TEXT,
  ADD COLUMN IF NOT EXISTS category_label         TEXT,
  ADD COLUMN IF NOT EXISTS extra                  JSONB NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS updated_at             TIMESTAMPTZ NOT NULL DEFAULT now();

COMMENT ON COLUMN surveys.survey_template_versions.definition IS
  'Полный объект survey из JSON конструктора (meta, sections, questions, rules). Источник истины при round-trip.';
COMMENT ON COLUMN surveys.survey_template_versions.definition_schema IS
  'Версия JSON-схемы payload. Миграции внутри JSON делает код, не DDL.';
COMMENT ON COLUMN surveys.survey_template_versions.definition_digest IS
  'sha256 канонического definition. Позволяет понять, что определение не изменилось.';
COMMENT ON COLUMN surveys.survey_template_versions.normalized_at IS
  'Когда проекции (questions/options/transitions/scoring) были синхронизированы с definition.';
COMMENT ON COLUMN surveys.survey_template_versions.category_label IS
  'Подпись категории как её прислал конструктор, если её нет в category_labels.';

-- ---------- 05.2 Шаблон: метаданные, которые живут вне версии ----------
ALTER TABLE surveys.survey_templates
  ADD COLUMN IF NOT EXISTS tags              TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
  ADD COLUMN IF NOT EXISTS instruction       TEXT,
  ADD COLUMN IF NOT EXISTS category_label    TEXT,
  ADD COLUMN IF NOT EXISTS assignment_policy TEXT,
  ADD COLUMN IF NOT EXISTS extra             JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_templates.tags IS
  'meta.tags из конструктора. Раньше места не было: tags были только у questions.';
COMMENT ON COLUMN surveys.survey_templates.assignment_policy IS
  'meta.assignment. FK на surveys.assignment_policies ставится в части 12.';

-- ---------- 05.3 category_code не должен валить импорт ----------
ALTER TABLE surveys.survey_templates
  ALTER COLUMN category_code SET DEFAULT 'other';

ALTER TABLE surveys.survey_template_versions
  ALTER COLUMN category_code SET DEFAULT 'other';

DO $do$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns
             WHERE table_schema = 'surveys' AND table_name = 'survey_templates'
               AND column_name = 'category_code' AND is_nullable = 'NO') THEN
    ALTER TABLE surveys.survey_templates ALTER COLUMN category_code DROP NOT NULL;
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.columns
             WHERE table_schema = 'surveys' AND table_name = 'survey_template_versions'
               AND column_name = 'category_code' AND is_nullable = 'NO') THEN
    ALTER TABLE surveys.survey_template_versions ALTER COLUMN category_code DROP NOT NULL;
  END IF;
END $do$;

-- ---------- 05.4 Индекс поиска по payload ----------
CREATE INDEX IF NOT EXISTS idx_versions_definition_gin
  ON surveys.survey_template_versions USING gin (definition jsonb_path_ops);

COMMIT;
