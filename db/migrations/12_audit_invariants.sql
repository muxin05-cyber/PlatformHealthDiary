-- ============================================================
-- HealthDiary · часть 12 из 14 — аудит и инварианты версий
-- 1) кто и когда менял определение, профиль подсчёта и пороги; 2) «опубликованную
-- версию не правят на месте» — на уровне БД; 3) один открытый черновик на шаблон.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();
-- ---------- 12.1 Журнал изменений ----------
CREATE TABLE IF NOT EXISTS surveys.definition_changes (
  id                         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  survey_template_version_id UUID,          -- без FK: журнал должен переживать удаление версии
  entity_kind                TEXT NOT NULL, -- таблица-источник
  entity_id                  UUID,
  operation                  TEXT NOT NULL, -- INSERT | UPDATE | DELETE
  changed_at                 TIMESTAMPTZ NOT NULL DEFAULT now(),
  changed_by                 UUID REFERENCES users.accounts(id) ON DELETE SET NULL,
  diff                       JSONB NOT NULL DEFAULT '{}'::jsonb
);
COMMENT ON TABLE surveys.definition_changes IS
  'История изменений конфигурации. Пишется триггерами; changed_by заполняет API через set_config.';
CREATE INDEX IF NOT EXISTS idx_definition_changes_version
  ON surveys.definition_changes (survey_template_version_id, changed_at DESC);
CREATE INDEX IF NOT EXISTS idx_definition_changes_entity
  ON surveys.definition_changes (entity_kind, entity_id, changed_at DESC);
-- ---------- 12.2 Универсальный триггер журнала ----------
CREATE OR REPLACE FUNCTION surveys.fn_log_definition_change() RETURNS trigger
LANGUAGE plpgsql AS $fn$
DECLARE v_version uuid; v_row jsonb; v_old jsonb; v_entity uuid;
BEGIN
  IF TG_OP = 'DELETE' THEN
    v_row := to_jsonb(OLD); v_old := v_row;
  ELSIF TG_OP = 'UPDATE' THEN
    v_row := to_jsonb(NEW); v_old := to_jsonb(OLD);
  ELSE
    v_row := to_jsonb(NEW); v_old := '{}'::jsonb;
  END IF;

  IF TG_TABLE_NAME = 'survey_template_versions' THEN
    v_version := (v_row->>'id')::uuid;
  ELSIF v_row ? 'template_version_id' THEN
    v_version := (v_row->>'template_version_id')::uuid;
  ELSIF TG_TABLE_NAME = 'survey_score_cutoffs' THEN
    SELECT p.template_version_id INTO v_version
    FROM surveys.survey_scoring_profiles p
    WHERE p.id = (v_row->>'scoring_profile_id')::uuid;
  END IF;

  v_entity := (v_row->>'id')::uuid;
  INSERT INTO surveys.definition_changes
    (survey_template_version_id, entity_kind, entity_id, operation, diff)
  VALUES (
    v_version, TG_TABLE_NAME, v_entity, TG_OP,
    CASE WHEN TG_OP = 'UPDATE'
         THEN jsonb_build_object('before', v_old - 'definition', 'after', v_row - 'definition')
         ELSE jsonb_build_object('row', v_row - 'definition') END);
  RETURN NULL;
END $fn$;
-- ---------- 12.3 Подключение журнала к трём таблицам ----------
DO $do$
DECLARE pair text;
BEGIN
  FOREACH pair IN ARRAY ARRAY['versions:survey_template_versions',
                              'scoring_profiles:survey_scoring_profiles',
                              'cutoffs:survey_score_cutoffs'] LOOP
    EXECUTE format('DROP TRIGGER IF EXISTS trg_audit_%s ON surveys.%I',
                   split_part(pair, ':', 1), split_part(pair, ':', 2));
    EXECUTE format('CREATE TRIGGER trg_audit_%s AFTER INSERT OR UPDATE OR DELETE ON surveys.%I ' ||
                   'FOR EACH ROW EXECUTE FUNCTION surveys.fn_log_definition_change()',
                   split_part(pair, ':', 1), split_part(pair, ':', 2));
  END LOOP;
END $do$;

-- ---------- 12.4 Опубликованная версия неизменяема ----------
CREATE OR REPLACE FUNCTION surveys.fn_forbid_published_change() RETURNS trigger
LANGUAGE plpgsql AS $fn$
BEGIN
  IF current_setting('healthdiary.allow_published_edit', true) = 'on' THEN
    RETURN NEW;
  END IF;
  IF OLD.status IN ('published','retired','legacy')
     AND coalesce(OLD.definition, '{}'::jsonb) <> '{}'::jsonb
     AND NEW.definition IS DISTINCT FROM OLD.definition THEN
    RAISE EXCEPTION 'Версия % опубликована (%). Содержательные изменения — только новой версией. '
                    'Разовый обход: SET healthdiary.allow_published_edit = ''on'';',
                    OLD.id, OLD.status;
  END IF;
  RETURN NEW;
END $fn$;

DROP TRIGGER IF EXISTS trg_version_immutable ON surveys.survey_template_versions;
CREATE TRIGGER trg_version_immutable
  BEFORE UPDATE ON surveys.survey_template_versions
  FOR EACH ROW EXECUTE FUNCTION surveys.fn_forbid_published_change();
-- ---------- 12.5 Один открытый черновик на шаблон ----------
DO $do$
DECLARE dup integer;
BEGIN
  SELECT count(*) INTO dup FROM (
    SELECT survey_template_id FROM surveys.survey_template_versions
    WHERE status = 'draft' GROUP BY survey_template_id HAVING count(*) > 1) d;
  IF dup > 0 THEN
    RAISE WARNING 'У % шаблонов больше одного черновика — уникальный индекс не создан. '
                  'Разберите их (см. запрос 6 в 00_preflight.sql) и повторите часть 12.', dup;
  ELSE
    EXECUTE 'CREATE UNIQUE INDEX IF NOT EXISTS one_open_draft_per_template
             ON surveys.survey_template_versions (survey_template_id) WHERE status = ''draft''';
  END IF;
END $do$;

COMMIT;
