-- ============================================================
-- HealthDiary · часть 14 из 14 — индексы, готовность версии, расписание
-- Плюс функция пересчёта отпечатка определения: по нему импортёр решает,
-- изменилось ли что-то относительно прошлого раза.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 14.1 Отпечаток определения ----------
CREATE OR REPLACE FUNCTION surveys.refresh_definition_digest(p_version uuid)
RETURNS text LANGUAGE plpgsql AS $fn$
DECLARE
  v_new    text;
  v_digest text;
BEGIN
  v_new := encode(sha256(convert_to(
             coalesce((SELECT definition FROM surveys.survey_template_versions WHERE id = p_version),
                      '{}'::jsonb)::text, 'UTF8')), 'hex');

  UPDATE surveys.survey_template_versions v
     SET definition_digest = v_new,
         updated_at        = now()
   WHERE v.id = p_version
     AND v.definition_digest IS DISTINCT FROM v_new
  RETURNING v.definition_digest INTO v_digest;

  IF v_digest IS NULL THEN
    SELECT definition_digest INTO v_digest
    FROM surveys.survey_template_versions WHERE id = p_version;
  END IF;
  RETURN v_digest;
END $fn$;
COMMENT ON FUNCTION surveys.refresh_definition_digest(uuid) IS
  'Пересчитывает definition_digest. Импортёр вызывает после загрузки payload. '
  'Пишет в таблицу только при реальном изменении, чтобы не засорять журнал изменений.';

-- ---------- 14.2 Индексы ----------
CREATE INDEX IF NOT EXISTS idx_versions_digest
  ON surveys.survey_template_versions (definition_digest);
CREATE INDEX IF NOT EXISTS idx_versions_template_status
  ON surveys.survey_template_versions (survey_template_id, status);
CREATE INDEX IF NOT EXISTS idx_template_questions_source
  ON surveys.survey_template_questions (source_question_id)
  WHERE source_question_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_options_with_visibility
  ON surveys.survey_question_options (template_question_id)
  WHERE visibility_rule IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_instances_assignment
  ON surveys.survey_instances (assignment_id)
  WHERE assignment_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_instances_version
  ON surveys.survey_instances (template_version_id, status);

-- ---------- 14.3 Готовность версии к публикации ----------
CREATE OR REPLACE VIEW surveys.v_version_readiness AS
SELECT v.id                                                       AS version_id,
       v.survey_template_id,
       v.version_number,
       v.status,
       v.definition_schema,
       (v.definition IS NOT NULL AND v.definition <> '{}'::jsonb) AS has_payload,
       v.definition_digest,
       v.normalized_at IS NOT NULL                                AS projections_synced,
       (SELECT count(*) FROM surveys.survey_template_questions q
         WHERE q.template_version_id = v.id)                      AS questions,
       (SELECT count(*) FROM surveys.survey_template_questions q
         WHERE q.template_version_id = v.id AND q.is_required)    AS required_questions,
       (SELECT count(*) FROM surveys.survey_question_options o
          JOIN surveys.survey_template_questions q ON q.id = o.template_question_id
         WHERE q.template_version_id = v.id)                      AS options,
       (SELECT count(*) FROM surveys.survey_transitions t
         WHERE t.template_version_id = v.id AND t.origin = 'generated') AS generated_edges,
       (SELECT count(*) FROM surveys.survey_question_scoring sc
         WHERE sc.template_version_id = v.id AND sc.is_enabled)   AS scoring_rows,
       (SELECT count(*) FROM surveys.formula_refs f
         WHERE f.template_version_id = v.id)                      AS formula_refs,
       (SELECT count(*) FROM surveys.survey_template_questions q
         WHERE q.template_version_id = v.id AND q.image_media_id IS NOT NULL) AS questions_with_image
FROM surveys.survey_template_versions v;

-- ---------- 14.4 Полное расписание для API ----------
CREATE OR REPLACE VIEW surveys.v_schedule_full AS
SELECT s.id             AS schedule_id,
       s.assignment_id,
       s.frequency_type,
       s.time_of_day,
       s.timezone_name,
       s.weekdays,
       s.month_day,
       s.custom_config_jsonb,
       s.is_active,
       COALESCE((SELECT array_agg(t.time_of_day ORDER BY t.order_number, t.time_of_day)
                 FROM surveys.survey_schedule_times t
                 WHERE t.schedule_id = s.id), ARRAY[]::TIME[]) AS times
FROM surveys.survey_assignment_schedules s;

COMMIT;
