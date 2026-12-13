-- 21_instance_uniqueness_by_time.sql
-- Уникальность прохождений по точному времени начала, а не по дате.
--
-- Индекс из миграции 20 закрывал «одно прохождение на пациента,
-- шаблон и календарную дату». Этого хватает для daily/weekly/monthly,
-- но режим times (несколько раз в день) требует несколько прохождений
-- в одни сутки — по одному на каждое время расписания.
--
-- started_at уже содержит дату, время и хранится как TIMESTAMPTZ,
-- поэтому пара (user_id, template_id, started_at) даёт ту же
-- идемпотентность генератора (INSERT … ON CONFLICT DO NOTHING) и
-- одновременно разрешает 09:00 / 14:00 / 20:00 в один день.
--
-- Замечание на будущее: индекс по точному started_at защищает от
-- повторной генерации того же времени, но не от «сдвига» времени
-- расписания — при изменении time_of_day у назначения появится
-- прохождение по новому времени. Пока расписание меняется только
-- вместе с новым назначением, это не проявляется.

BEGIN;

DROP INDEX IF EXISTS surveys.one_instance_per_patient_template_date;

CREATE UNIQUE INDEX IF NOT EXISTS one_instance_per_patient_template_start
  ON surveys.survey_instances (user_id, template_id, started_at);

COMMIT;
