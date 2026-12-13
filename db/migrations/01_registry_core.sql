-- ============================================================
-- HealthDiary · часть 01 из 14 — базовые справочники
-- Принцип: значения из UI больше не живут в CHECK. Новое значение
-- (уровень доступа, политика назначения, режим расписания) — это INSERT
-- строки, а не миграция DDL.
-- ============================================================
BEGIN;

-- Проверка предпосылок: одна функция на всю миграцию.
CREATE OR REPLACE FUNCTION surveys.assert_base_schema() RETURNS void
LANGUAGE plpgsql AS $fn$
DECLARE missing text;
BEGIN
  SELECT string_agg(t, ', ') INTO missing
  FROM unnest(ARRAY[
    'users.users','users.accounts',
    'surveys.survey_categories','surveys.question_type_registry',
    'surveys.survey_methodologies','surveys.survey_methodology_versions',
    'surveys.survey_templates','surveys.survey_template_versions',
    'surveys.questions','surveys.survey_sections','surveys.survey_template_questions',
    'surveys.survey_flow_nodes','surveys.survey_question_options',
    'surveys.survey_transitions','surveys.survey_visibility_rules',
    'surveys.survey_scoring_profiles','surveys.survey_score_scales',
    'surveys.survey_score_scale_items','surveys.survey_option_scores',
    'surveys.survey_score_cutoffs','surveys.survey_assignments',
    'surveys.survey_assignment_schedules','surveys.survey_instances',
    'surveys.survey_instance_questions','surveys.answers',
    'surveys.survey_answer_option_selections','surveys.survey_instance_score_runs',
    'surveys.survey_instance_score_values','helper.conversations','helper.messages'
  ]) AS t
  WHERE to_regclass(t) IS NULL;
  IF missing IS NOT NULL THEN
    RAISE EXCEPTION 'Базовые таблицы не найдены: %. Выполните 00_preflight.sql и сверьте схему сервера.', missing;
  END IF;
END $fn$;

SELECT surveys.assert_base_schema();

-- ---------- 01.1 Уровни доступа к опросу ----------
CREATE TABLE IF NOT EXISTS surveys.access_levels (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_legacy    BOOLEAN NOT NULL DEFAULT FALSE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.access_levels IS
  'Уровни доступа. Коды конструктора: all, organization, link, groups. is_legacy — значения из старого CHECK.';

INSERT INTO surveys.access_levels (code, display_name, is_legacy) VALUES
  ('all',          'Для всех',               FALSE),
  ('organization', 'Только моя организация', FALSE),
  ('link',         'По ссылке',              FALSE),
  ('groups',       'Выбранные группы',       FALSE),
  ('assigned',     'Назначенным пациентам',  TRUE),
  ('private',      'Приватный',              TRUE)
ON CONFLICT (code) DO NOTHING;

-- ---------- 01.2 Политика аудитории (meta.assignment) ----------
CREATE TABLE IF NOT EXISTS surveys.assignment_policies (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.assignment_policies IS
  'Кому предназначен опрос (meta.assignment). Это не назначение пациенту — за него отвечает survey_assignments.';

INSERT INTO surveys.assignment_policies (code, display_name) VALUES
  ('all',               'Всем подходящим пользователям'),
  ('new_patients',      'Только новым пациентам'),
  ('existing_patients', 'Только действующим пациентам'),
  ('followup',          'Для контрольного наблюдения'),
  ('manual',            'Назначение вручную')
ON CONFLICT (code) DO NOTHING;

-- ---------- 01.3 Режимы расписания (schedule.mode) ----------
CREATE TABLE IF NOT EXISTS surveys.schedule_modes (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_legacy    BOOLEAN NOT NULL DEFAULT FALSE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.schedule_modes IS
  'Режимы расписания. times — несколько времён в день (survey_schedule_times). weekdays — историческое значение БД.';

INSERT INTO surveys.schedule_modes (code, display_name, is_legacy) VALUES
  ('daily',    'Ежедневно',              FALSE),
  ('weekly',   'Еженедельно',            FALSE),
  ('monthly',  'Ежемесячно',             FALSE),
  ('times',    'Несколько раз в день',   FALSE),
  ('custom',   'Свой вариант',           FALSE),
  ('weekdays', 'По будням (историч.)',   TRUE)
ON CONFLICT (code) DO NOTHING;

COMMIT;
