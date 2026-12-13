-- ============================================================
-- HealthDiary · часть 13 из 14 — CHECK -> справочники (FK)
-- Значения не переименовываются: старые коды остаются валидными строками
-- справочника. Удаляются только CHECK-ограничения, чтобы новое значение
-- добавлялось INSERT-ом, а не миграцией.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 13.1 Помощники ----------
CREATE OR REPLACE FUNCTION surveys.drop_checks_on(p_table regclass, p_column text)
RETURNS integer LANGUAGE plpgsql AS $fn$
DECLARE r record; n integer := 0;
BEGIN
  FOR r IN SELECT conname FROM pg_constraint
           WHERE conrelid = p_table AND contype = 'c'
             AND pg_get_constraintdef(oid) ILIKE '%' || p_column || '%'
  LOOP
    EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', p_table, r.conname);
    n := n + 1;
  END LOOP;
  RETURN n;
END $fn$;

CREATE OR REPLACE FUNCTION surveys.ensure_fk(p_table regclass, p_name text, p_column text,
                                              p_ref regclass, p_ref_column text)
RETURNS void LANGUAGE plpgsql AS $fn$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = p_table AND conname = p_name) THEN
    EXECUTE format('ALTER TABLE %s ADD CONSTRAINT %I FOREIGN KEY (%I) REFERENCES %s (%I) ON UPDATE CASCADE',
                   p_table, p_name, p_column, p_ref, p_ref_column);
  END IF;
END $fn$;

CREATE OR REPLACE FUNCTION surveys.assert_dict_values(p_table regclass, p_column text,
                                                       p_dict regclass, p_dict_column text)
RETURNS void LANGUAGE plpgsql AS $fn$
DECLARE bad text;
BEGIN
  EXECUTE format('SELECT string_agg(DISTINCT %I, '', '') FROM %s WHERE %I IS NOT NULL '
                 'AND %I NOT IN (SELECT %I FROM %s)',
                 p_column, p_table, p_column, p_column, p_dict_column, p_dict) INTO bad;
  IF bad IS NOT NULL THEN
    RAISE EXCEPTION 'В %.% значения вне справочника %: %. Добавьте их в справочник и повторите.',
                    p_table, p_column, p_dict, bad;
  END IF;
END $fn$;

-- ---------- 13.2 Приведение исторических значений ----------
UPDATE surveys.survey_scoring_profiles SET missing_policy = 'require_all'
 WHERE missing_policy IN ('requireAll','require-all','requireall');

UPDATE surveys.survey_methodology_versions SET rights_status = 'not_checked'
 WHERE rights_status IN ('unchecked','not-checked');
UPDATE surveys.survey_methodology_versions SET rights_status = 'restricted'
 WHERE rights_status = 'permission-needed';
UPDATE surveys.survey_methodology_versions SET rights_status = 'public_domain'
 WHERE rights_status IN ('public-domain','publicdomain');

-- ---------- 13.3 Ни одного неизвестного значения перед FK ----------
SELECT surveys.assert_dict_values('surveys.survey_templates'::regclass, 'access_level',
                                  'surveys.access_levels'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_templates'::regclass, 'assignment_policy',
                                  'surveys.assignment_policies'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_scoring_profiles'::regclass, 'missing_policy',
                                  'surveys.missing_policies'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_scoring_profiles'::regclass, 'formula_mode',
                                  'surveys.formula_modes'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_score_scales'::regclass, 'aggregation_method',
                                  'surveys.formula_modes'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_score_scale_items'::regclass, 'scoring_mode',
                                  'surveys.scoring_modes'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_score_scale_items'::regclass, 'reverse_method',
                                  'surveys.reverse_modes'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_assignment_schedules'::regclass, 'frequency_type',
                                  'surveys.schedule_modes'::regclass, 'code');
SELECT surveys.assert_dict_values('surveys.survey_methodology_versions'::regclass, 'rights_status',
                                  'surveys.rights_statuses'::regclass, 'code');

-- ---------- 13.4 Снять закрытые словари ----------
SELECT surveys.drop_checks_on('surveys.survey_templates'::regclass, 'access_level');
SELECT surveys.drop_checks_on('surveys.survey_scoring_profiles'::regclass, 'missing_policy');
SELECT surveys.drop_checks_on('surveys.survey_scoring_profiles'::regclass, 'formula_mode');
SELECT surveys.drop_checks_on('surveys.survey_score_scales'::regclass, 'aggregation_method');
SELECT surveys.drop_checks_on('surveys.survey_score_scale_items'::regclass, 'scoring_mode');
SELECT surveys.drop_checks_on('surveys.survey_score_scale_items'::regclass, 'reverse_method');
SELECT surveys.drop_checks_on('surveys.survey_assignment_schedules'::regclass, 'frequency_type');
SELECT surveys.drop_checks_on('surveys.survey_methodology_versions'::regclass, 'rights_status');

-- ---------- 13.5 Поставить FK на справочники ----------
SELECT surveys.ensure_fk('surveys.survey_templates'::regclass, 'survey_templates_access_level_fk',
                         'access_level', 'surveys.access_levels'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_templates'::regclass, 'survey_templates_assignment_policy_fk',
                         'assignment_policy', 'surveys.assignment_policies'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_scoring_profiles'::regclass, 'scoring_profiles_missing_policy_fk',
                         'missing_policy', 'surveys.missing_policies'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_scoring_profiles'::regclass, 'scoring_profiles_formula_mode_fk',
                         'formula_mode', 'surveys.formula_modes'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_score_scales'::regclass, 'score_scales_aggregation_fk',
                         'aggregation_method', 'surveys.formula_modes'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_score_scale_items'::regclass, 'scale_items_scoring_mode_fk',
                         'scoring_mode', 'surveys.scoring_modes'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_score_scale_items'::regclass, 'scale_items_reverse_mode_fk',
                         'reverse_method', 'surveys.reverse_modes'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_assignment_schedules'::regclass, 'schedules_frequency_fk',
                         'frequency_type', 'surveys.schedule_modes'::regclass, 'code');
SELECT surveys.ensure_fk('surveys.survey_methodology_versions'::regclass, 'methodology_versions_rights_fk',
                         'rights_status', 'surveys.rights_statuses'::regclass, 'code');

COMMIT;
