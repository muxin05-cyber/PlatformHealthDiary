-- ============================================================
-- HealthDiary · часть 07 из 14 — баллы на уровне вопроса
-- В конструкторе веса вариантов, коэффициент, reverse и исключение
-- принадлежат ВОПРОСУ, а не элементу конкретной шкалы. Здесь появляется
-- место для них; плюс снимается NOT NULL с балла варианта, чтобы
-- «не задано» (NULL) отличалось от «0 баллов».
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 07.1 Настройка оценивания вопроса в профиле ----------
CREATE TABLE IF NOT EXISTS surveys.survey_question_scoring (
  id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  scoring_profile_id   UUID NOT NULL
      REFERENCES surveys.survey_scoring_profiles(id) ON DELETE CASCADE,
  template_version_id  UUID NOT NULL,
  template_question_id UUID NOT NULL,
  scoring_mode         TEXT NOT NULL DEFAULT 'per_option_weights'
      REFERENCES surveys.scoring_modes(code) ON UPDATE CASCADE,
  question_weight      NUMERIC NOT NULL DEFAULT 1 CHECK (question_weight >= 0),
  is_enabled           BOOLEAN NOT NULL DEFAULT TRUE,
  reverse_mode         TEXT NOT NULL DEFAULT 'none'
      REFERENCES surveys.reverse_modes(code) ON UPDATE CASCADE,
  reverse_config       JSONB NOT NULL DEFAULT '{}'::jsonb,
  bounds               JSONB NOT NULL DEFAULT '{}'::jsonb,
  extra                JSONB NOT NULL DEFAULT '{}'::jsonb,
  created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (scoring_profile_id, template_question_id),
  FOREIGN KEY (template_question_id, template_version_id)
      REFERENCES surveys.survey_template_questions (id, template_version_id)
      ON DELETE CASCADE
);
COMMENT ON TABLE surveys.survey_question_scoring IS
  'Одна строка на вопрос в конкретном профиле подсчёта. Веса вариантов — в survey_option_scores, '
  'здесь коэффициент вопроса, включение в подсчёт и правила reverse.';
COMMENT ON COLUMN surveys.survey_question_scoring.question_weight IS
  'scoreWeight вопроса. Применяется только в режиме weighted / weighted_mean.';
COMMENT ON COLUMN surveys.survey_question_scoring.is_enabled IS
  'scoringEnabled === false — вопрос исключён из подсчёта.';
COMMENT ON COLUMN surveys.survey_question_scoring.reverse_mode IS
  'per_option — optionReverse[i] (min+max-балл внутри вопроса); range — reverseScore.';
COMMENT ON COLUMN surveys.survey_question_scoring.bounds IS
  'Допустимый диапазон ответа: {"min":0,"max":10}. Для number пустые границы остаются NULL.';

CREATE INDEX IF NOT EXISTS idx_question_scoring_profile
  ON surveys.survey_question_scoring (scoring_profile_id);
CREATE INDEX IF NOT EXISTS idx_question_scoring_question
  ON surveys.survey_question_scoring (template_question_id);

-- ---------- 07.2 «Не задано» != 0 ----------
DO $do$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns
             WHERE table_schema = 'surveys' AND table_name = 'survey_option_scores'
               AND column_name = 'numeric_value' AND is_nullable = 'NO') THEN
    ALTER TABLE surveys.survey_option_scores ALTER COLUMN numeric_value DROP NOT NULL;
    RAISE NOTICE 'survey_option_scores.numeric_value: NOT NULL снят (NULL = балл не задан)';
  END IF;
END $do$;

ALTER TABLE surveys.survey_option_scores
  ADD COLUMN IF NOT EXISTS extra JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_option_scores.numeric_value IS
  'Балл варианта. NULL — балл не задан (движок конструктора считает это ошибкой конфигурации), '
  '0 — заданный нулевой балл.';

-- ---------- 07.3 Проверка «веса заданы» на уровне вопроса ----------
CREATE OR REPLACE VIEW surveys.v_question_scoring AS
SELECT qs.scoring_profile_id,
       qs.template_version_id,
       qs.template_question_id,
       q.question_code       AS question_code,
       q.question_type_code,
       qs.scoring_mode,
       qs.question_weight,
       qs.is_enabled,
       qs.reverse_mode,
       qs.bounds,
       count(DISTINCT os.option_id) FILTER (WHERE os.numeric_value IS NOT NULL) AS options_with_score,
       count(DISTINCT os.option_id) FILTER (WHERE os.numeric_value = 0)          AS options_zero_score,
       CASE WHEN count(DISTINCT os.option_id) FILTER (WHERE os.numeric_value IS NOT NULL) = 0
            THEN 'weights_not_set' ELSE 'ok' END                                 AS weights_status
FROM surveys.survey_question_scoring qs
JOIN surveys.survey_template_questions q
  ON q.id = qs.template_question_id
LEFT JOIN surveys.survey_score_scale_items si
  ON si.scoring_profile_id = qs.scoring_profile_id
 AND si.template_question_id = qs.template_question_id
LEFT JOIN surveys.survey_option_scores os
  ON os.score_scale_item_id = si.id
GROUP BY 1,2,3,4,5,6,7,8,9,10;

COMMIT;
