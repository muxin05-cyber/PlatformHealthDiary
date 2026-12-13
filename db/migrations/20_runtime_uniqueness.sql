-- 20_runtime_uniqueness.sql
-- Уникальность рантайма: одно активное назначение на пару
-- «пациент + шаблон» и одно прохождение на «пациент + шаблон + дата».
--
-- Первый индекс закрывает гонку «взять себе» / ввод кода: два
-- параллельных запроса не создадут два активных назначения, и
-- серверный генератор прохождений увидит ровно одно расписание.
--
-- Второй индекс — основа идемпотентности генератора: INSERT … ON
-- CONFLICT DO NOTHING возвращает строку только при первой генерации
-- за календарный день. Дата считается по UTC: расписание хранит
-- timezone_name, но на текущем этапе это всегда UTC (см. CONTEXT.md).

BEGIN;

CREATE UNIQUE INDEX IF NOT EXISTS one_active_assignment_per_patient_template
  ON surveys.survey_assignments (patient_id, survey_template_id) WHERE is_active;

CREATE UNIQUE INDEX IF NOT EXISTS one_instance_per_patient_template_date
  ON surveys.survey_instances (user_id, template_id, ((started_at AT TIME ZONE 'UTC')::date));

COMMIT;
