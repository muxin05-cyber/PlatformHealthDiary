-- ============================================================
-- HealthDiary · часть 10 из 14 — расписание: несколько времён в день
-- Режим times в конструкторе штатный: schedule = {mode:'times', times:[...]}.
-- Одна колонка time_of_day его не вмещает — нужна дочерняя таблица.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 10.1 Времена расписания ----------
CREATE TABLE IF NOT EXISTS surveys.survey_schedule_times (
  id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  schedule_id  UUID NOT NULL
      REFERENCES surveys.survey_assignment_schedules(id) ON DELETE CASCADE,
  time_of_day  TIME NOT NULL,
  order_number INTEGER NOT NULL DEFAULT 0,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (schedule_id, time_of_day)
);
COMMENT ON TABLE surveys.survey_schedule_times IS
  'Времена для режима times. Порядок — order_number; дубли времени запрещены.';

CREATE INDEX IF NOT EXISTS idx_schedule_times_schedule
  ON surveys.survey_schedule_times (schedule_id, order_number);

-- ---------- 10.2 Перенос уже существующего единственного времени ----------
INSERT INTO surveys.survey_schedule_times (schedule_id, time_of_day, order_number)
SELECT s.id, s.time_of_day, 0
FROM surveys.survey_assignment_schedules s
WHERE s.time_of_day IS NOT NULL
ON CONFLICT (schedule_id, time_of_day) DO NOTHING;

-- ---------- 10.3 Дополнительные поля расписания ----------
ALTER TABLE surveys.survey_assignment_schedules
  ADD COLUMN IF NOT EXISTS extra JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN surveys.survey_assignment_schedules.frequency_type IS
  'Режим расписания: daily, weekly, monthly, times, custom (плюс историческое weekdays). '
  'CHECK заменяется FK на schedule_modes в части 13.';
COMMENT ON COLUMN surveys.survey_assignment_schedules.time_of_day IS
  'Основное время. Для режима times — первое из survey_schedule_times (обратная совместимость).';
COMMENT ON COLUMN surveys.survey_assignment_schedules.weekdays IS
  'Дни недели 1–7 (ISO, понедельник = 1). Конструктор присылает 0–6 (Пн = 0): +1 при импорте, '
  'не путать с JS getDay(), где воскресенье = 0.';
COMMENT ON COLUMN surveys.survey_assignment_schedules.custom_config_jsonb IS
  'Свободный текст расписания (schedule.custom) и прочие настройки режима custom.';

-- ---------- 10.4 Основное время всегда равно первому из списка ----------
CREATE OR REPLACE FUNCTION surveys.sync_schedule_first_time() RETURNS trigger
LANGUAGE plpgsql AS $fn$
DECLARE v_schedule uuid;
BEGIN
  IF TG_OP = 'DELETE' THEN v_schedule := OLD.schedule_id; ELSE v_schedule := NEW.schedule_id; END IF;
  UPDATE surveys.survey_assignment_schedules s
     SET time_of_day = (SELECT t.time_of_day
                        FROM surveys.survey_schedule_times t
                        WHERE t.schedule_id = v_schedule
                        ORDER BY t.order_number, t.time_of_day
                        LIMIT 1)
   WHERE s.id = v_schedule
     AND s.frequency_type = 'times';
  RETURN NULL;
END $fn$;

COMMENT ON FUNCTION surveys.sync_schedule_first_time() IS
  'Держит time_of_day равным первому времени из survey_schedule_times (режим times).';

DROP TRIGGER IF EXISTS trg_schedule_times_sync ON surveys.survey_schedule_times;
CREATE TRIGGER trg_schedule_times_sync
  AFTER INSERT OR UPDATE OR DELETE ON surveys.survey_schedule_times
  FOR EACH ROW EXECUTE FUNCTION surveys.sync_schedule_first_time();

COMMIT;
