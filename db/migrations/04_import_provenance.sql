-- ============================================================
-- HealthDiary · часть 04 из 14 — происхождение импорта
-- Без этих двух таблиц повторный импорт JSON создаёт дубликаты версий,
-- субшкал, порогов и рёбер, а происхождение вопроса неизвестно.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 04.1 Один импорт = один файл с известным хешем ----------
CREATE TABLE IF NOT EXISTS surveys.import_sources (
  id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  kind           TEXT NOT NULL DEFAULT 'constructor-json',
  source_ref     TEXT NOT NULL,                     -- survey.id из JSON
  format         TEXT NOT NULL DEFAULT 'healthdiary-survey',
  format_version INTEGER NOT NULL DEFAULT 1,        -- formatVersion из JSON
  digest         TEXT NOT NULL,                     -- sha256 канонического JSON
  payload        JSONB NOT NULL,                    -- исходный объект survey как есть
  survey_template_id UUID REFERENCES surveys.survey_templates(id) ON DELETE SET NULL,
  imported_by    UUID REFERENCES users.accounts(id) ON DELETE SET NULL,
  imported_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  notes          TEXT,
  UNIQUE (kind, source_ref, digest)
);
COMMENT ON TABLE surveys.import_sources IS
  'Журнал импортов. UNIQUE(kind,source_ref,digest) делает повторный импорт того же файла идемпотентным.';

CREATE INDEX IF NOT EXISTS idx_import_sources_ref
  ON surveys.import_sources (kind, source_ref, imported_at DESC);

-- ---------- 04.2 Карта исходных идентификаторов ----------
CREATE TABLE IF NOT EXISTS surveys.id_map (
  import_source_id UUID NOT NULL REFERENCES surveys.import_sources(id) ON DELETE CASCADE,
  entity           TEXT NOT NULL,                   -- question|section|rule|scale|cutoff|option
  source_ref       TEXT NOT NULL,                   -- '3', 'q3', 'scale:v110_x', 'rule:12'
  target_id        UUID NOT NULL,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (import_source_id, entity, source_ref)
);
COMMENT ON TABLE surveys.id_map IS
  'Целые ID конструктора не превращаются в UUID напрямую: связь хранится здесь. '
  'Для вопросов дополнительно сохраняется question_code = Q<id>, чтобы формулы Q1+Q2 оставались валидными.';

CREATE INDEX IF NOT EXISTS idx_id_map_target
  ON surveys.id_map (entity, target_id);
CREATE INDEX IF NOT EXISTS idx_id_map_source_ref
  ON surveys.id_map (source_ref);

-- ---------- 04.3 Контроль: сколько записей уже привязано ----------
CREATE OR REPLACE VIEW surveys.v_import_overview AS
SELECT i.id                        AS import_source_id,
       i.kind,
       i.source_ref,
       i.format_version,
       i.digest,
       i.imported_at,
       i.survey_template_id,
       t.title                     AS template_title,
       (SELECT count(*) FROM surveys.id_map m WHERE m.import_source_id = i.id AND m.entity = 'question') AS mapped_questions,
       (SELECT count(*) FROM surveys.id_map m WHERE m.import_source_id = i.id AND m.entity = 'section')  AS mapped_sections,
       (SELECT count(*) FROM surveys.id_map m WHERE m.import_source_id = i.id AND m.entity = 'rule')     AS mapped_rules
FROM surveys.import_sources i
LEFT JOIN surveys.survey_templates t ON t.id = i.survey_template_id;

COMMIT;
