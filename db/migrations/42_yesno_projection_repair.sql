-- 42_yesno_projection_repair.sql
-- Ремонт проекции вопросов «Да/Нет»: подписи вариантов вместо пустых строк.
--
-- Что было: у вопроса типа yes_no определение опроса хранит варианты как
-- ["", ""] (конструктор создаёт вопрос без подписей). Сервер подставлял
-- «Да»/«Нет» только при ПУСТОМ списке вариантов (SurveyProjectionWriter,
-- ветка labels.isEmpty()), а список из пустых строк пустым не считается —
-- в проекцию surveys.survey_question_options попадали два варианта с
-- подписью ''.
--
-- Чем это плохо: пациентский API отдаёт мобильному приложению options по
-- подписям проекции (SurveyService). На ["", ""] приложение показывает
-- поле ввода вместо выбора Да/Нет, а правило перехода по optionIndex
-- (definition.rules) не срабатывает — опрос завершается досрочно, ответ
-- не записывается.
--
-- Код исправлен: и запись проекции, и чтение для пациента считают варианты
-- незаполненными, если все подписи пустые после trim. Но у уже
-- опубликованных опросов проекция лежит в БД и сама не перезапишется —
-- нужна эта миграция.
--
-- Что делает миграция:
--
--   1. Дописывает недостающие варианты битым yes_no (вопрос без вариантов
--      или с одним) — пустыми подписями, их заполняет шаг 2. Оба шага
--      видят одно и то же множество вопросов: шаг 1 добавляет только
--      пустые подписи, поэтому условие «нет ни одной заполненной» не
--      меняется.
--
--   2. Ставит подписи первым двум вариантам по порядку order_number:
--      «Да» (индекс 0) и «Нет» (индекс 1). Порядок вариантов не
--      перенумеровывается: API читает их ORDER BY order_number, поэтому
--      первые два и есть индексы 0 и 1. Варианты сверх двух у битого
--      вопроса остаются как были — правило по optionIndex адресует только
--      первые два, а DELETE строк проекции небезопасен: на них ссылаются
--      ответы (FK RESTRICT).
--
--   3. Проверяет, что битых yes_no не осталось; если остались — падает
--      целиком (ROLLBACK), а не оставляет полуремонт.
--
-- Чего миграция НЕ делает:
--
--   * не трогает непустые подписи, в том числе свои у yes_no («Скорее да»)
--     и осмысленные варианты choice / multiple_choice;
--   * не трогает choice / multiple_choice с пустыми подписями: подстановка
--     «Да»/«Нет» верна только для yes_no (у остальных типов это другой
--     дефект и решается в определении опроса);
--   * не меняет definition версии: его перезапишет следующее сохранение
--     опроса из конструктора, а теперь оно уже с правильными подписями.
--
-- DDL нет — только данные, поэтому SchemaVerifier новых объектов не
-- требует. Повторный прогон безопасен: после ремонта оба шага не находят
-- строк (условие «нет ни одной заполненной подписи» уже ложно).
--
-- Проверка после применения:
--   SELECT count(*) FROM surveys.survey_template_questions q
--    WHERE q.question_type_code = 'yes_no'
--      AND NOT EXISTS (SELECT 1 FROM surveys.survey_question_options o
--                       WHERE o.template_question_id = q.id
--                         AND btrim(o.label) <> '');   -- 0

BEGIN;

-- 1. Недостающие варианты битым yes_no: доводим число строк до двух.
--    Номер и код варианта — за последним существующим: для вопроса без
--    вариантов это o1/1 и o2/2, для вопроса с одним — следующий номер,
--    поэтому конфликтов с (template_question_id, order_number) и
--    (template_question_id, option_code) нет.
INSERT INTO surveys.survey_question_options
    (template_question_id, option_code, label, order_number)
SELECT q.id,
       'o' || (m.max_order + slot.number),
       '',
       m.max_order + slot.number
  FROM surveys.survey_template_questions q
  JOIN LATERAL (
        SELECT coalesce(max(o.order_number), 0) AS max_order,
               count(*) AS existing
          FROM surveys.survey_question_options o
         WHERE o.template_question_id = q.id
       ) m ON true
 CROSS JOIN (VALUES (1), (2)) AS slot(number)
 WHERE q.question_type_code = 'yes_no'
   -- битый = ни одной подписи, кроме пустых строк и пробелов
   AND NOT EXISTS (
           SELECT 1
             FROM surveys.survey_question_options o
            WHERE o.template_question_id = q.id
              AND btrim(o.label) <> ''
       )
   -- добавляем ровно столько, чтобы вариантов стало два
   AND m.existing + slot.number <= 2
ON CONFLICT DO NOTHING;

-- 2. Подписи первым двум вариантам: индекс 0 — «Да», индекс 1 — «Нет».
WITH blank_questions AS (
    SELECT q.id
      FROM surveys.survey_template_questions q
     WHERE q.question_type_code = 'yes_no'
       AND NOT EXISTS (
               SELECT 1
                 FROM surveys.survey_question_options o
                WHERE o.template_question_id = q.id
                  AND btrim(o.label) <> ''
           )
),
ranked AS (
    SELECT o.id,
           row_number() OVER (
               PARTITION BY o.template_question_id
               ORDER BY o.order_number, o.option_code
           ) AS place
      FROM surveys.survey_question_options o
      JOIN blank_questions b ON b.id = o.template_question_id
)
UPDATE surveys.survey_question_options o
   SET label = CASE r.place WHEN 1 THEN 'Да' ELSE 'Нет' END
  FROM ranked r
 WHERE o.id = r.id
   AND r.place <= 2;

-- 3. Ни один yes_no не остался без подписей — иначе откат целиком.
DO $do$
DECLARE
    broken integer;
BEGIN
    SELECT count(*)
      INTO broken
      FROM surveys.survey_template_questions q
     WHERE q.question_type_code = 'yes_no'
       AND NOT EXISTS (
               SELECT 1
                 FROM surveys.survey_question_options o
                WHERE o.template_question_id = q.id
                  AND btrim(o.label) <> ''
           );

    IF broken > 0 THEN
        RAISE EXCEPTION '42_yesno_projection_repair: осталось % вопрос(ов) yes_no без подписей вариантов', broken;
    END IF;
END
$do$;

COMMIT;
