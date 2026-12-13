-- ============================================================
-- HealthDiary · часть 08 из 14 — конфигурация профиля и шкал
-- Закрывает: scoring.enabled, scoring.formulaMode, scoring.normalization,
-- scales[].weight, scales[].normalization, текст формулы.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 08.1 Профиль подсчёта версии ----------
ALTER TABLE surveys.survey_scoring_profiles
  ADD COLUMN IF NOT EXISTS is_enabled     BOOLEAN NOT NULL DEFAULT TRUE,
  ADD COLUMN IF NOT EXISTS formula_mode   TEXT,
  ADD COLUMN IF NOT EXISTS formula_text   TEXT,
  ADD COLUMN IF NOT EXISTS normalization  JSONB NOT NULL DEFAULT '{"enabled": false}'::jsonb,
  ADD COLUMN IF NOT EXISTS extra          JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_scoring_profiles.is_enabled IS
  'scoring.enabled. false — подсчёт выключен, настройки сохраняются.';
COMMENT ON COLUMN surveys.survey_scoring_profiles.formula_mode IS
  'scoring.formulaMode: sum, weighted, mean, weighted_mean, custom. FK на formula_modes — часть 13.';
COMMENT ON COLUMN surveys.survey_scoring_profiles.formula_text IS
  'Текст пользовательской формулы как в конструкторе: Q1 + Q2*0.5. Ссылки Q<N> разрешаются по question_code.';
COMMENT ON COLUMN surveys.survey_scoring_profiles.normalization IS
  '{"enabled":bool,"rawMin":n,"rawMax":n,"targetMin":n,"targetMax":n}. В прежней схеме отсутствовала.';

-- ---------- 08.2 Шкала / субшкала ----------
ALTER TABLE surveys.survey_score_scales
  ADD COLUMN IF NOT EXISTS weight         NUMERIC NOT NULL DEFAULT 1,
  ADD COLUMN IF NOT EXISTS normalization  JSONB NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS formula_text   TEXT,
  ADD COLUMN IF NOT EXISTS extra          JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_score_scales.weight IS
  'scales[].weight: итог субшкалы = raw * weight. В прежней схеме колонки не было.';
COMMENT ON COLUMN surveys.survey_score_scales.normalization IS
  'Нормировка конкретной субшкалы, если задана отдельно от профиля.';

DO $do$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
                 WHERE conrelid = 'surveys.survey_score_scales'::regclass
                   AND conname = 'survey_score_scales_weight_nonneg') THEN
    ALTER TABLE surveys.survey_score_scales
      ADD CONSTRAINT survey_score_scales_weight_nonneg CHECK (weight >= 0);
  END IF;
END $do$;

-- ---------- 08.3 Пороги: комментарий к временно пустым границам ----------
COMMENT ON COLUMN surveys.survey_score_cutoffs.lower_bound IS
  'NULL = «от минус бесконечности». В конструкторе граница задаётся пустой строкой — это NULL, а не 0.';
COMMENT ON COLUMN surveys.survey_score_cutoffs.upper_bound IS
  'NULL = «до плюс бесконечности».';

COMMIT;
