-- 39_timeline_plan_repeat_type.sql
-- Тип прохождения «review» для плана таймлайна адаптивного опроса.
--
-- Что было (миграции 35 и 38): surveys.survey_instances.repeat_type допускал
-- только 'full' (полный набор) и 'focused' (короткий набор «слабых»
-- вопросов адаптивного режима). CHECK survey_instances_repeat_type_check
-- (repeat_type IN ('full', 'focused')) страхует ручную правку и держит
-- значение в одном словаре.
--
-- Что добавляет v256: план таймлайна (definition.meta.repeatPlan) задаёт не
-- только состав вопросов, но и вид блока: full / below / review / pause.
-- Вид review — «обзорное» прохождение: набор тоже собирается по порогу, но
-- врач назвал блок обзором, и статистика/лента показывают его отдельно от
-- focused. Сервер пишет repeat_type = 'review' при создании такого
-- прохождения (SurveyRepeatSelector.repeatTypeOf), поэтому CHECK обязан
-- пропускать это значение.
--
-- Что делает миграция:
--
--   1. Удаляет CHECK survey_instances_repeat_type_check, если он есть, и
--      создаёт его заново с тремя значениями: full, focused, review.
--   2. Обновляет описание колонки под новый словарь.
--
-- Чего миграция НЕ делает:
--   * не добавляет колонок — план живёт в definition (JSONB), отдельных
--     колонок у него нет и не нужно: план неотделим от редакции опроса;
--   * не трогает существующие строки: у всех прохождений до v256
--     repeat_type остаётся 'full' или 'focused', состав уже созданных
--     карточек не меняется;
--   * не меняет DEFAULT 'full' — прохождение без плана и «на приёме» у
--     врача по-прежнему полное.
--
-- Миграция идемпотентна: DROP CONSTRAINT IF EXISTS + ADD CONSTRAINT, то есть
-- повторный прогон даёт то же состояние. Значения словаря — только нижний
-- регистр, как у остальных CHECK режима повторов (миграции 35 и 38).

BEGIN;
SELECT surveys.assert_base_schema();

-- ── 1. repeat_type: full | focused | review ────────────────────────────────

ALTER TABLE surveys.survey_instances
    DROP CONSTRAINT IF EXISTS survey_instances_repeat_type_check;

ALTER TABLE surveys.survey_instances
    ADD CONSTRAINT survey_instances_repeat_type_check
    CHECK (repeat_type IN ('full', 'focused', 'review'));

-- ── 2. Описание колонки под новый словарь ──────────────────────────────────

COMMENT ON COLUMN surveys.survey_instances.repeat_type IS
    'Тип прохождения: full — полный набор вопросов (значение по умолчанию, все строки до '
    'миграции 35); focused — короткий набор «слабых» вопросов адаптивного режима; review — '
    'обзорное прохождение по блоку kind=review плана таймлайна (v256). Прохождение «на приёме» '
    'у врача всегда full. По full ищется «последнее полное прохождение», а план таймлайна '
    '(definition.meta.repeatPlan) смотрит на последнее завершённое любого типа '
    '(CHECK survey_instances_repeat_type_check).';

COMMIT;
