-- 43_future_instances_cleanup.sql
-- Чистка прохождений «из будущего».
--
-- Что было: генератор прохождений (SurveyInstanceGenerator) разворачивал
-- расписание назначения на всё окно запроса, а клиент просит
-- GET /api/surveys?from=сегодня&to=сегодня+3 (офлайн-кэш). Поэтому на каждый
-- будущий день создавалась строка surveys.survey_instances со started_at
-- этого будущего дня. Первое прохождение пациента выглядело датированным
-- 25 ноября при сегодняшнем 22-м: кабинет врача, история и статистика
-- показывали прохождение, которого ещё нет, а первое прохождение
-- (min(started_at)) уезжало в будущее.
--
-- Код исправлен: генератор создаёт прохождение только на сегодняшний день
-- (в зоне расписания назначения) и только на слоты, время которых уже
-- наступило, — started_at больше никогда не бывает в будущем. Уже созданные
-- строки сами не исчезнут — их убирает эта миграция.
--
-- Что миграция делает:
--
--   1. Удаляет «не состоявшиеся» прохождения из будущего: status = 'active',
--      completed_at IS NULL, started_at > now(), questions_answered = 0 и ни
--      одного ответа/прогона оценки. Это ровно те карточки, которые генератор
--      создал заранее, а пациент не открывал: факта прохождения за ними нет,
--      удалять их безопасно.
--
--   2. Вместе с ними удаляет их снимки вопросов
--      (surveys.survey_instance_questions): внешний ключ — ON DELETE RESTRICT,
--      поэтому дочерние строки удаляются первыми. Восстанавливать снимки не
--      нужно: они построены из версии шаблона и создадутся заново, когда
--      прохождение на этот день действительно появится.
--
--   3. НЕ трогает:
--      * завершённые (status = 'completed'), начатые с ответами
--        (status = 'partial'), брошенные (status = 'abandoned'), историю и
--        шаблоны;
--      * будущие строки, по которым есть реальная активность — ответы,
--        прогоны оценки или completed_at. Это записанный факт (пациент мог
--        ответить на карточку, созданную заранее); удалять его нельзя, а
--        сдвигать started_at — тоже: он же и уникальный ключ
--        (user_id, template_id, started_at). Такие строки не удаляются и не
--        переводятся в 'abandoned' (перевод в 'abandoned' стёр бы реальный
--        ответ из сводок), они только перечисляются в NOTICE, чтобы оператор
--        видел их количество. В кабинет врача они не попадают до наступления
--        своего времени (ClinicianService отбирает started_at <= now()), а
--        генератор таких строк больше не создаёт;
--      * назначения и расписания: строки survey_assignments /
--        survey_assignment_schedules не меняются. Отдельной связи
--        «прохождение → расписание» в схеме нет (у survey_instances есть
--        только assignment_id — FK на назначение), поэтому «снять связь» не
--        требуется: удаляется само прохождение, назначение остаётся активным
--        и сгенерирует карточку в свой день.
--
-- Идемпотентность: повторный прогон на уже почищенной базе удаляет 0 строк и
-- ничего не меняет — критерий отбора видит только оставшиеся «не состоявшиеся»
-- будущие строки. DDL нет (миграция только данные), поэтому SchemaVerifier
-- новых объектов не требует; диапазон проверки — 16–43.
--
-- Проверка после применения (должно быть 0):
--   SELECT count(*) FROM surveys.survey_instances i
--    WHERE i.status = 'active'
--      AND i.completed_at IS NULL
--      AND i.started_at > now()
--      AND i.questions_answered = 0
--      AND NOT EXISTS (SELECT 1 FROM surveys.survey_instance_questions q
--                       JOIN surveys.answers a
--                         ON a.instance_question_id = q.id
--                        AND a.template_question_id = q.template_question_id
--                      WHERE q.instance_id = i.id)
--      AND NOT EXISTS (SELECT 1 FROM surveys.survey_instance_score_runs r
--                       WHERE r.instance_id = i.id);
--
-- Применить (см. db/README.md, раздел «Миграция 43»):
--   psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/43_future_instances_cleanup.sql
--   psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/43_future_instances_cleanup.sql

BEGIN;

-- ============================================================
-- 1. Кандидаты на удаление: «не состоявшиеся» прохождения из будущего.
--    Набор фиксируется один раз: между удалением снимков и удалением
--    прохождений критерий не пересчитывается.
-- ============================================================

CREATE TEMPORARY TABLE tmp_future_instances_43 (
    id uuid PRIMARY KEY
) ON COMMIT DROP;

INSERT INTO tmp_future_instances_43 (id)
SELECT i.id
  FROM surveys.survey_instances i
 WHERE i.status = 'active'
   AND i.completed_at IS NULL
   AND i.started_at > now()
   AND i.questions_answered = 0
   AND NOT EXISTS (
         SELECT 1
           FROM surveys.survey_instance_questions q
           JOIN surveys.answers a
             ON a.instance_question_id = q.id
            AND a.template_question_id = q.template_question_id
          WHERE q.instance_id = i.id
       )
   AND NOT EXISTS (
         SELECT 1
           FROM surveys.survey_instance_score_runs r
          WHERE r.instance_id = i.id
       );

-- ============================================================
-- 2. Снимки вопросов — дочерние строки (FK ON DELETE RESTRICT):
--    удаляются первыми, иначе удаление прохождения отвергнет FK.
-- ============================================================

DELETE FROM surveys.survey_instance_questions q
 USING tmp_future_instances_43 t
 WHERE q.instance_id = t.id;

-- ============================================================
-- 3. Сами «не состоявшиеся» прохождения.
-- ============================================================

DELETE FROM surveys.survey_instances i
 USING tmp_future_instances_43 t
 WHERE i.id = t.id;

-- ============================================================
-- 4. Отчёт оператору: сколько удалили и что осталось.
--    Оставшиеся будущие строки — только с реальной активностью (ответы,
--    прогоны оценки, completed_at): миграция их сознательно не трогает.
-- ============================================================

DO $do$
DECLARE
    removed integer;
    kept integer;
BEGIN
    SELECT count(*) INTO removed FROM tmp_future_instances_43;

    SELECT count(*) INTO kept
      FROM surveys.survey_instances i
     WHERE i.started_at > now()
       AND (i.status <> 'active'
            OR i.completed_at IS NOT NULL
            OR i.questions_answered > 0
            OR EXISTS (SELECT 1
                         FROM surveys.survey_instance_questions q
                         JOIN surveys.answers a
                           ON a.instance_question_id = q.id
                          AND a.template_question_id = q.template_question_id
                        WHERE q.instance_id = i.id)
            OR EXISTS (SELECT 1
                         FROM surveys.survey_instance_score_runs r
                        WHERE r.instance_id = i.id));

    RAISE NOTICE '43: удалено не состоявшихся прохождений из будущего: %', removed;

    IF kept > 0 THEN
        RAISE NOTICE '43: оставлено будущих прохождений с активностью (не удаляем): %', kept;
    END IF;
END;
$do$;

-- ============================================================
-- 5. Проверка: «не состоявшихся» будущих прохождений не осталось.
--    Если остались — вся транзакция откатывается (ROLLBACK), а не остаётся
--    полупочищенной базой.
-- ============================================================

DO $do$
DECLARE
    leftover integer;
BEGIN
    SELECT count(*) INTO leftover
      FROM surveys.survey_instances i
     WHERE i.status = 'active'
       AND i.completed_at IS NULL
       AND i.started_at > now()
       AND i.questions_answered = 0
       AND NOT EXISTS (
             SELECT 1
               FROM surveys.survey_instance_questions q
               JOIN surveys.answers a
                 ON a.instance_question_id = q.id
                AND a.template_question_id = q.template_question_id
              WHERE q.instance_id = i.id
           )
       AND NOT EXISTS (
             SELECT 1
               FROM surveys.survey_instance_score_runs r
              WHERE r.instance_id = i.id
           );

    IF leftover > 0 THEN
        RAISE EXCEPTION
            '43: после чистки осталось % не состоявшихся прохождений из будущего',
            leftover;
    END IF;
END;
$do$;

COMMIT;
