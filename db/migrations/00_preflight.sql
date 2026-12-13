-- ============================================================
-- HealthDiary · 00 — ДИАГНОСТИКА (только чтение, вне нумерации частей)
-- Ничего не меняет. Запускать первым, вывод сохранить:
-- в нём есть текущие определения CHECK, которые часть 13 удаляет.
-- ============================================================

-- 1. Какие таблицы реально существуют
SELECT 'tables' AS section, table_schema, table_name
FROM information_schema.tables
WHERE table_schema IN ('users','surveys','helper')
ORDER BY 1,2,3;

-- 2. Колонки ключевых таблиц (сверка с описанием в сводке)
SELECT 'columns' AS section, table_name, ordinal_position AS pos, column_name,
       data_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = 'surveys'
  AND table_name IN ('survey_templates','survey_template_versions',
                     'survey_template_questions','survey_question_options',
                     'survey_transitions','survey_scoring_profiles',
                     'survey_score_scales','survey_score_scale_items',
                     'survey_option_scores','survey_score_cutoffs',
                     'survey_assignment_schedules','question_type_registry',
                     'survey_categories','survey_methodology_versions')
ORDER BY 2,3;

-- 3. Все CHECK-ограничения: это закрытые словари, часть 13 их заменит на FK
SELECT 'checks' AS section, conrelid::regclass::text AS table_name, conname,
       pg_get_constraintdef(oid) AS definition
FROM pg_constraint
WHERE contype = 'c'
  AND connamespace::regnamespace::text IN ('users','surveys','helper')
ORDER BY 2,3;

-- 4. Внешние ключи и ON DELETE (оценка каскадов)
SELECT 'fkeys' AS section, conrelid::regclass::text AS table_name, conname,
       pg_get_constraintdef(oid) AS definition
FROM pg_constraint
WHERE contype = 'f'
  AND connamespace::regnamespace::text IN ('users','surveys','helper')
ORDER BY 2,3;

-- 5. Сколько данных реально есть (миграция должна быть безболезненной)
SELECT 'counts' AS section,
       (SELECT count(*) FROM surveys.survey_templates)          AS templates,
       (SELECT count(*) FROM surveys.survey_template_versions)  AS versions,
       (SELECT count(*) FROM surveys.survey_template_questions) AS questions,
       (SELECT count(*) FROM surveys.survey_question_options)   AS options,
       (SELECT count(*) FROM surveys.survey_transitions)        AS transitions,
       (SELECT count(*) FROM surveys.survey_instances)          AS instances,
       (SELECT count(*) FROM surveys.answers)                    AS answers;

-- 6. Блокер для уникального индекса «один черновик на шаблон»
SELECT 'duplicate_drafts' AS section, survey_template_id, count(*) AS drafts
FROM surveys.survey_template_versions
WHERE status = 'draft'
GROUP BY survey_template_id
HAVING count(*) > 1
ORDER BY 3 DESC;

-- 7. Значения, которых может не быть в новых справочниках
SELECT 'access_values' AS section, access_level, count(*) AS rows
FROM surveys.survey_templates GROUP BY 1,2 ORDER BY 1,3 DESC;

SELECT 'missing_policy_values' AS section, missing_policy, count(*) AS rows
FROM surveys.survey_scoring_profiles GROUP BY 1,2 ORDER BY 1,3 DESC;

SELECT 'frequency_values' AS section, frequency_type, count(*) AS rows
FROM surveys.survey_assignment_schedules GROUP BY 1,2 ORDER BY 1,3 DESC;

SELECT 'rights_values' AS section, rights_status, count(*) AS rows
FROM surveys.survey_methodology_versions GROUP BY 1,2 ORDER BY 1,3 DESC;

-- 8. Версия PostgreSQL (миграция требует 13+ из-за gen_random_uuid)
SELECT 'server' AS section, version() AS postgres_version;
