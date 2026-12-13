-- ============================================================
-- HealthDiary · часть 06 из 14 — атрибуты вопросов, вариантов, переходов
-- Закрывает поля, которых в схеме не было вовсе:
--   required, instruction, optionVisibility, optionHidden,
--   признак «ребро сгенерировано конструктором».
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 06.1 Происхождение ребра ----------
CREATE TABLE IF NOT EXISTS surveys.edge_origins (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.edge_origins IS
  'authored — ребро нарисовал пользователь; generated — последовательность внутри раздела, '
  'пересчитывается конструктором (sectionGroupId / generatedSectionSequence).';

INSERT INTO surveys.edge_origins (code, display_name) VALUES
  ('authored',  'Нарисовано пользователем'),
  ('generated', 'Сгенерировано для раздела')
ON CONFLICT (code) DO NOTHING;

-- ---------- 06.2 Вопрос версии ----------
ALTER TABLE surveys.survey_template_questions
  ADD COLUMN IF NOT EXISTS is_required    BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS instruction    TEXT,
  ADD COLUMN IF NOT EXISTS display_config JSONB NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS extra          JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_template_questions.is_required IS
  '«Обязательный вопрос» из панели настроек.';
COMMENT ON COLUMN surveys.survey_template_questions.instruction IS
  'Пояснение к вопросу (q.instruction).';
COMMENT ON COLUMN surveys.survey_template_questions.display_config IS
  'Презентация: scalePresentation, scaleStep, scaleLowLabel/HighLabel, numberStep, numberUnit, x, y. '
  'В аналитике не участвует, нужна для точного round-trip.';
COMMENT ON COLUMN surveys.survey_template_questions.extra IS
  'Семантические поля, для которых ещё нет колонки. Сохраняются без потерь.';

-- ---------- 06.3 Вариант ответа ----------
ALTER TABLE surveys.survey_question_options
  ADD COLUMN IF NOT EXISTS is_hidden       BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS visibility_rule JSONB,
  ADD COLUMN IF NOT EXISTS extra           JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_question_options.is_hidden IS
  'optionHidden[i]: вариант не показывается по умолчанию.';
COMMENT ON COLUMN surveys.survey_question_options.visibility_rule IS
  'optionVisibility[i]: {question_code, operator, value}. операторы: eq, neq, contains, gt, gte, lt, lte.';
COMMENT ON COLUMN surveys.survey_question_options.extra IS
  'Неизвестные поля варианта (stored_value/config_jsonb остаются как были).';

-- ---------- 06.4 Переходы ----------
ALTER TABLE surveys.survey_transitions
  ADD COLUMN IF NOT EXISTS origin               TEXT NOT NULL DEFAULT 'authored'
      REFERENCES surveys.edge_origins(code) ON UPDATE CASCADE,
  ADD COLUMN IF NOT EXISTS group_ref            TEXT,
  ADD COLUMN IF NOT EXISTS is_general_exit      BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS condition_branch_true BOOLEAN,
  ADD COLUMN IF NOT EXISTS extra                JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_transitions.origin IS
  'generated-рёбра нельзя импортировать как authored: реимпорт удвоил бы граф.';
COMMENT ON COLUMN surveys.survey_transitions.group_ref IS
  'sectionGroupId конструктора. Служебный, но нужен для пересборки группы.';
COMMENT ON COLUMN surveys.survey_transitions.is_general_exit IS
  'isFromTop: общий выход вопроса, а не выход конкретного варианта.';
COMMENT ON COLUMN surveys.survey_transitions.condition_branch_true IS
  'Для kind=condition: true — ветка «условие выполнено», false — «иначе», NULL — обычное ребро.';

-- ---------- 06.5 Индексы под новые поля ----------
CREATE INDEX IF NOT EXISTS idx_transitions_origin
  ON surveys.survey_transitions (template_version_id, origin);
CREATE INDEX IF NOT EXISTS idx_transitions_group
  ON surveys.survey_transitions (template_version_id, group_ref)
  WHERE group_ref IS NOT NULL;

COMMIT;
