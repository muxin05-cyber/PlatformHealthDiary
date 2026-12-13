-- ============================================================
-- HealthDiary · проверка после миграции (только чтение)
-- Запускать последним. Все строки должны быть ok.
-- ============================================================

WITH expectations(kind, name) AS (
  VALUES
    ('table','surveys.access_levels'),
    ('table','surveys.assignment_policies'),
    ('table','surveys.schedule_modes'),
    ('table','surveys.missing_policies'),
    ('table','surveys.rights_statuses'),
    ('table','surveys.formula_modes'),
    ('table','surveys.reverse_modes'),
    ('table','surveys.scoring_modes'),
    ('table','surveys.question_type_aliases'),
    ('table','surveys.category_labels'),
    ('table','surveys.import_sources'),
    ('table','surveys.id_map'),
    ('table','surveys.edge_origins'),
    ('table','surveys.survey_question_scoring'),
    ('table','surveys.formula_refs'),
    ('table','surveys.survey_schedule_times'),
    ('table','surveys.media_owner_kinds'),
    ('table','surveys.media_assets'),
    ('table','surveys.definition_changes'),
    ('table','surveys.respondent_kinds'),
    ('view','surveys.v_import_overview'),
    ('view','surveys.v_unknown_question_types'),
    ('view','surveys.v_question_scoring'),
    ('view','surveys.v_broken_formula_refs'),
    ('view','surveys.v_version_readiness'),
    ('view','surveys.v_schedule_full'),
    ('view','surveys.v_survey_card')
)
SELECT 'objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN to_regclass(name) IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM expectations
ORDER BY status DESC, name;

-- Новые колонки
WITH cols(tbl, col) AS (
  VALUES
    ('survey_templates','tags'), ('survey_templates','assignment_policy'),
    ('survey_templates','category_label'), ('survey_templates','extra'),
    ('survey_templates','respondent_code'),
    ('survey_template_versions','respondent_code'),
    ('survey_template_versions','definition'), ('survey_template_versions','definition_schema'),
    ('survey_template_versions','definition_digest'), ('survey_template_versions','normalized_at'),
    ('survey_template_versions','source_import_id'), ('survey_template_versions','instruction'),
    ('survey_template_versions','category_label'), ('survey_template_versions','updated_at'),
    ('survey_template_questions','is_required'), ('survey_template_questions','instruction'),
    ('survey_template_questions','display_config'), ('survey_template_questions','extra'),
    ('survey_template_questions','image_media_id'),
    ('survey_question_options','is_hidden'), ('survey_question_options','visibility_rule'),
    ('survey_question_options','extra'),
    ('survey_transitions','origin'), ('survey_transitions','group_ref'),
    ('survey_transitions','is_general_exit'), ('survey_transitions','condition_branch_true'),
    ('survey_scoring_profiles','is_enabled'), ('survey_scoring_profiles','formula_mode'),
    ('survey_scoring_profiles','formula_text'), ('survey_scoring_profiles','normalization'),
    ('survey_score_scales','weight'), ('survey_score_scales','normalization'),
    ('survey_score_scales','formula_text'),
    ('survey_assignment_schedules','extra')
)
SELECT 'columns' AS check_group, tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'surveys' AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM cols ORDER BY status DESC, check_name;

-- Закрытые словари действительно сняты. Два CHECK оставлены осознанно и
-- проверяются отдельным блоком ниже: access_level_check ввёл v176 (миграция 23,
-- только public/closed поверх FK на access_levels) и visibility_rules
-- missing_policy_check — единственный контроль этого поля, отдельного
-- справочника/FK для него нет.
SELECT 'checks_removed' AS check_group,
       conrelid::regclass::text || '.' || conname AS check_name,
       'FAIL: остался CHECK' AS status
FROM pg_constraint
WHERE contype = 'c'
  AND connamespace::regnamespace::text = 'surveys'
  AND conname NOT IN ('survey_templates_access_level_check',
                      'survey_visibility_rules_missing_policy_check')
  AND (pg_get_constraintdef(oid) ILIKE '%access_level%'
    OR pg_get_constraintdef(oid) ILIKE '%missing_policy%'
    OR pg_get_constraintdef(oid) ILIKE '%aggregation_method%'
    OR pg_get_constraintdef(oid) ILIKE '%reverse_method%'
    OR pg_get_constraintdef(oid) ILIKE '%frequency_type%'
    OR pg_get_constraintdef(oid) ILIKE '%rights_status%')
ORDER BY 2;

-- Осознанно сохранённые CHECK: они должны быть на месте.
SELECT 'checks_kept' AS check_group,
       conrelid::regclass::text || '.' || conname AS check_name,
       'ok' AS status
FROM pg_constraint
WHERE contype = 'c'
  AND conname IN ('survey_templates_access_level_check',
                  'survey_visibility_rules_missing_policy_check')
ORDER BY 2;

-- FK на справочники
SELECT 'fkeys' AS check_group, conname AS check_name, 'ok' AS status
FROM pg_constraint
WHERE contype = 'f'
  AND conname IN ('survey_templates_access_level_fk','survey_templates_assignment_policy_fk',
                  'scoring_profiles_missing_policy_fk','scoring_profiles_formula_mode_fk',
                  'score_scales_aggregation_fk','scale_items_scoring_mode_fk',
                  'scale_items_reverse_mode_fk','schedules_frequency_fk',
                  'methodology_versions_rights_fk',
                  'survey_templates_respondent_fk','survey_template_versions_respondent_fk')
ORDER BY 2;

-- Триггеры и инварианты
SELECT 'triggers' AS check_group, tgname AS check_name,
       CASE WHEN tgenabled = 'O' THEN 'ok' ELSE 'FAIL: выключен' END AS status
FROM pg_trigger t
JOIN pg_class c ON c.oid = t.tgrelid
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'surveys'
  AND tgname IN ('trg_audit_versions','trg_audit_scoring_profiles','trg_audit_cutoffs',
                 'trg_version_immutable','trg_schedule_times_sync')
ORDER BY 2;

-- Словари наполнены
SELECT 'dictionary_sizes' AS check_group,
       (SELECT count(*) FROM surveys.access_levels)        AS access_levels,
       (SELECT count(*) FROM surveys.assignment_policies)  AS assignment_policies,
       (SELECT count(*) FROM surveys.schedule_modes)       AS schedule_modes,
       (SELECT count(*) FROM surveys.missing_policies)     AS missing_policies,
       (SELECT count(*) FROM surveys.rights_statuses)      AS rights_statuses,
       (SELECT count(*) FROM surveys.formula_modes)        AS formula_modes,
       (SELECT count(*) FROM surveys.reverse_modes)        AS reverse_modes,
       (SELECT count(*) FROM surveys.scoring_modes)        AS scoring_modes,
       (SELECT count(*) FROM surveys.question_type_aliases) AS type_aliases,
       (SELECT count(*) FROM surveys.category_labels)      AS category_labels,
       (SELECT count(*) FROM surveys.respondent_kinds)     AS respondent_kinds;

-- Кто заполняет: обязательные значения справочника
SELECT 'respondent_kinds_values' AS check_group, code, ui_code,
       CASE WHEN ui_code IN ('patient','clinician','mixed') THEN 'ok' ELSE 'FAIL' END AS status
FROM surveys.respondent_kinds
ORDER BY code;

-- Готовность версий (должно быть пусто, если данных ещё нет)
SELECT * FROM surveys.v_version_readiness;

-- ============================================================
-- База знаний (26_kb_documents.sql)
-- ============================================================

WITH kb_expectations(kind, name) AS (
  VALUES
    ('table','helper.kb_file_formats'),
    ('table','helper.kb_documents'),
    ('table','helper.kb_chunks'),
    ('index','helper.idx_kb_chunks_tsv'),
    ('index','helper.idx_kb_documents_survey')
)
SELECT 'kb_objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN to_regclass(name) IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM kb_expectations
ORDER BY status DESC, name;

-- Разрешённые форматы: список ограничений в интерфейсе строится из этой таблицы
SELECT 'kb_formats' AS check_group, extension, mime_type, max_size_mb, extractor,
       CASE WHEN is_active THEN 'ok' ELSE 'FAIL: выключен' END AS status
FROM helper.kb_file_formats
ORDER BY extension;

-- Колонки базы знаний, на которые опирается код и SchemaVerifier
WITH kb_cols(tbl, col) AS (
  VALUES
    ('kb_documents','survey_template_id'), ('kb_documents','survey_version_id'),
    ('kb_documents','methodology_version_id'), ('kb_documents','sha256'),
    ('kb_documents','rights_status'), ('kb_documents','storage_key'),
    ('kb_documents','status'), ('kb_documents','chunk_count'),
    ('kb_documents','uploaded_by'), ('kb_documents','uploaded_at'),
    ('kb_chunks','doc_id'), ('kb_chunks','heading_path'),
    ('kb_chunks','page'), ('kb_chunks','tsv'), ('kb_chunks','embedding')
)
SELECT 'kb_columns' AS check_group, tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'helper' AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM kb_cols ORDER BY status DESC, check_name;

-- Привязка документов к опросам: FK и каскад
SELECT 'kb_fkeys' AS check_group,
       conname AS check_name,
       CASE WHEN pg_get_constraintdef(oid) ILIKE '%survey_templates(id)%' THEN 'ok'
            ELSE 'FAIL: не на опрос' END AS status
FROM pg_constraint
WHERE contype = 'f'
  AND conrelid = 'helper.kb_documents'::regclass
  AND conname LIKE '%survey_template%'
ORDER BY 2;

-- ============================================================
-- Blind index поиска пациента по имени и фамилии (28_patient_name_hash.sql)
-- ============================================================

-- Колонки users.users.name_hash / surname_hash, на которые опираются
-- ClinicianService.listPatients и PatientNameHashRunner.
WITH name_hash_cols(tbl, col) AS (
  VALUES
    ('users','name_hash'),
    ('users','surname_hash')
)
SELECT 'patient_name_hash_columns' AS check_group, 'users.' || tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'users' AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM name_hash_cols ORDER BY status DESC, check_name;

-- Индексы поиска: частичные btree (WHERE ... IS NOT NULL) — именно по ним
-- идёт точное сравнение хэша. Полный индекс тоже «есть», но занимает
-- место NULL-строками; проверяем, что предикат на месте.
SELECT 'patient_name_hash_indexes' AS check_group,
       expected.name AS check_name,
       CASE WHEN i.indexname IS NULL THEN 'FAIL: индекса нет'
            WHEN i.indexdef ILIKE '%WHERE%IS NOT NULL%' THEN 'ok'
            ELSE 'FAIL: индекс не частичный' END AS status
FROM (VALUES ('idx_users_name_hash'), ('idx_users_surname_hash')) AS expected(name)
LEFT JOIN pg_indexes i ON i.schemaname = 'users' AND i.indexname = expected.name
ORDER BY status DESC, check_name;

-- ============================================================
-- Автор ответа (29_answer_author.sql)
-- ============================================================

-- Колонки surveys.answers.author_account_id / source, на которые опираются
-- SurveyService (запись) и ClinicianService (чтение последнего ответа).
WITH answer_author_cols(tbl, col) AS (
  VALUES
    ('answers','author_account_id'),
    ('answers','source')
)
SELECT 'answer_author_columns' AS check_group, 'surveys.' || tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'surveys' AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM answer_author_cols ORDER BY status DESC, check_name;

-- ============================================================
-- Миграции 27-36: объекты, появившиеся после 26 (карточка опроса, «мои»
-- пациенты кабинета, журнал панели супер-администратора, адаптивные
-- повторные прохождения). Все строки должны быть ok: без них пустая база,
-- поднятая из db/schema_current.sql, всё равно не пройдёт SchemaVerifier.
-- ============================================================

WITH recent_objects(kind, name) AS (
  VALUES
    -- 27_survey_card.sql
    ('view',  'surveys.v_survey_card'),
    -- 30_clinician_hidden_patients.sql
    ('table', 'users.clinician_hidden_patients'),
    ('index', 'users.idx_hidden_patients_clinician'),
    -- 31_clinician_patients.sql
    ('table', 'users.clinician_patients'),
    ('table', 'users.clinician_history'),
    ('index', 'users.idx_clinician_patients_clinician'),
    ('index', 'users.idx_clinician_history_clinician_time'),
    -- 32_statistics_indexes.sql
    ('index', 'surveys.idx_instances_template'),
    ('index', 'surveys.idx_assignments_template'),
    ('index', 'surveys.idx_answers_template_question'),
    -- 34_superadmin.sql
    ('table', 'users.admin_audit_log'),
    ('index', 'users.idx_admin_audit_created_at'),
    -- 36_audit_repeat_indexes.sql
    ('index', 'users.idx_admin_audit_actor'),
    ('index', 'surveys.idx_instances_repeat_completed')
)
SELECT 'recent_objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN to_regclass(name) IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM recent_objects
ORDER BY status DESC, name;

-- Колонки миграций 29, 34 и 35, на которые опираются код и SchemaVerifier.
WITH recent_cols(tbl_schema, tbl, col) AS (
  VALUES
    -- 29_answer_author.sql — кто сохранил ответ
    ('surveys', 'answers', 'author_account_id'),
    ('surveys', 'answers', 'source'),
    -- 34_superadmin.sql — журнал панели
    ('users', 'admin_audit_log', 'actor_account_id'),
    ('users', 'admin_audit_log', 'action'),
    ('users', 'admin_audit_log', 'target_account_id'),
    ('users', 'admin_audit_log', 'details'),
    -- 35_adaptive_repeat.sql — режим и тип прохождения
    ('surveys', 'survey_templates', 'repeat_mode'),
    ('surveys', 'survey_templates', 'repeat_cycle_days'),
    ('surveys', 'survey_templates', 'repeat_low_score_percent'),
    ('surveys', 'survey_instances', 'repeat_type'),
    -- 38_repeat_absolute_threshold.sql — порог в абсолютных единицах
    ('surveys', 'survey_templates', 'repeat_low_score_absolute')
)
SELECT 'recent_columns' AS check_group,
       tbl_schema || '.' || tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = tbl_schema AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM recent_cols
ORDER BY status DESC, check_name;

-- ============================================================
-- Миграция 37: остановка опроса врачом и уведомления пациенту.
-- Без колонок след архивации не записать (DELETE /api/constructor/surveys/{id}
-- отвечал бы 500 на «column не существует»), без таблицы не работает лента
-- пациента (GET /api/notifications), без индексов лента и счётчик
-- непрочитанных шли бы сканом. Все строки должны быть ok.
-- ============================================================

WITH survey_archive_cols(tbl_schema, tbl, col) AS (
  VALUES
    ('surveys', 'survey_templates', 'archived_at'),
    ('surveys', 'survey_templates', 'archive_reason'),
    ('surveys', 'survey_templates', 'archived_by_account_id'),
    ('surveys', 'survey_assignments', 'ended_at'),
    ('surveys', 'patient_notifications', 'patient_id'),
    ('surveys', 'patient_notifications', 'survey_template_id'),
    ('surveys', 'patient_notifications', 'kind'),
    ('surveys', 'patient_notifications', 'title'),
    ('surveys', 'patient_notifications', 'body'),
    ('surveys', 'patient_notifications', 'reason'),
    ('surveys', 'patient_notifications', 'created_at'),
    ('surveys', 'patient_notifications', 'read_at')
)
SELECT 'survey_archive_columns' AS check_group,
       tbl_schema || '.' || tbl || '.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = tbl_schema AND c.table_name = tbl
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL' END AS status
FROM survey_archive_cols ORDER BY status DESC, check_name;

WITH survey_archive_objects(kind, name) AS (
  VALUES
    ('table', 'surveys.patient_notifications'),
    ('index', 'surveys.idx_patient_notifications_patient_created'),
    ('index', 'surveys.idx_patient_notifications_patient_unread')
)
SELECT 'survey_archive_objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN to_regclass(name) IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM survey_archive_objects
ORDER BY status DESC, name;

-- Ограничения и внешние ключи миграции 37.
WITH expected_archive_constraints(name, contype) AS (
  VALUES
    ('patient_notifications_kind_check', 'c'),
    ('patient_notifications_pkey', 'p'),
    ('patient_notifications_patient_id_fkey', 'f'),
    ('patient_notifications_survey_template_id_fkey', 'f'),
    ('survey_templates_archived_by_account_id_fkey', 'f')
)
SELECT 'survey_archive_constraints' AS check_group,
       expected.name AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM expected_archive_constraints expected
LEFT JOIN pg_constraint c ON c.conname = expected.name AND c.contype = expected.contype
ORDER BY status DESC, check_name;

-- Ограничения-значения миграций 34, 35 и 38 должны быть на месте.
WITH expected_checks(name) AS (
  VALUES
    ('account_roles_role_code_check'),
    ('survey_templates_repeat_mode_check'),
    ('survey_templates_repeat_cycle_days_check'),
    ('survey_templates_repeat_low_score_percent_check'),
    ('survey_templates_repeat_low_score_absolute_check'),
    ('survey_instances_repeat_type_check')
)
SELECT 'recent_checks' AS check_group,
       expected.name AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL' ELSE 'ok' END AS status
FROM expected_checks expected
LEFT JOIN pg_constraint c ON c.conname = expected.name AND c.contype = 'c'
ORDER BY status DESC, check_name;

-- ============================================================
-- Миграция 39: тип прохождения review для плана таймлайна.
-- CHECK на survey_instances.repeat_type обязан пропускать full, focused и
-- review: сервер пишет review для блоков kind=review плана
-- (definition.meta.repeatPlan), и со старым CHECK вставка падала бы на
-- наружении ограничения. Колонок миграция не добавляет — план живёт в JSONB
-- определения, поэтому проверяется только текст ограничения.
-- ============================================================

SELECT 'timeline_plan_repeat_type' AS check_group,
       'survey_instances_repeat_type_check' AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL: ограничения нет'
            WHEN pg_get_constraintdef(c.oid) ILIKE '%review%' THEN 'ok'
            ELSE 'FAIL: нет значения review' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_constraint c
       ON c.conname = 'survey_instances_repeat_type_check'
      AND c.contype = 'c'
      AND c.conrelid = 'surveys.survey_instances'::regclass;

-- ============================================================
-- Миграция 40: связь прохождения с блоком плана таймлайна.
-- survey_instances.plan_block_id хранит id блока
-- definition.meta.repeatPlan, по дню которого создано прохождение: по нему
-- блок периода с sourceTestId находит ответы тест-блока. Без колонки
-- генератор падал бы на «column не существует», без индекса поиск
-- последнего прохождения теста шёл бы сканом survey_instances.
-- ============================================================

SELECT 'timeline_plan_block_column' AS check_group,
       'surveys.survey_instances.plan_block_id' AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'surveys'
                           AND c.table_name = 'survey_instances'
                           AND c.column_name = 'plan_block_id') THEN 'ok'
            ELSE 'FAIL: колонки нет' END AS status
FROM (SELECT 1) AS dummy;

SELECT 'timeline_plan_block_index' AS check_group,
       'surveys.idx_instances_plan_block' AS check_name,
       CASE WHEN i.indexname IS NULL THEN 'FAIL: индекса нет'
            WHEN i.indexdef ILIKE '%plan_block_id%'
             AND i.indexdef ILIKE '%WHERE%IS NOT NULL%' THEN 'ok'
            ELSE 'FAIL: индекс не частичный по plan_block_id' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_indexes i
       ON i.schemaname = 'surveys'
      AND i.indexname = 'idx_instances_plan_block';

-- ============================================================
-- Миграция 41: приём анонимных отчётов об ошибках мобильного приложения.
-- Схема ops и таблица ops.telemetry_errors хранят принятые отчёты
-- POST /api/telemetry/errors, их читает панель (GET /api/telemetry/errors,
-- роль superadmin). Без таблицы приём отвечал бы 500 на «relation не
-- существует»; без индексов лента и разбор одной установки шли бы сканом;
-- без CHECK kind в выборки попадали бы строки с опечаткой вместо
-- crash / error / anr / log. Все строки должны быть ok.
-- ============================================================

WITH telemetry_columns(col) AS (
  VALUES
    ('id'), ('received_at'), ('client_hash'), ('app_version'), ('version_code'),
    ('platform'), ('os_version'), ('device'), ('kind'), ('error_type'),
    ('message'), ('stack'), ('occurred_at'), ('breadcrumbs'), ('ip_hash')
)
SELECT 'telemetry_columns' AS check_group,
       'ops.telemetry_errors.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                         WHERE c.table_schema = 'ops' AND c.table_name = 'telemetry_errors'
                           AND c.column_name = col) THEN 'ok' ELSE 'FAIL: колонки нет' END AS status
FROM telemetry_columns ORDER BY status DESC, check_name;

WITH telemetry_objects(kind, name) AS (
  VALUES
    ('schema', 'ops'),
    ('table', 'ops.telemetry_errors'),
    ('index', 'ops.idx_telemetry_errors_received_at'),
    ('index', 'ops.idx_telemetry_errors_kind_received_at'),
    ('index', 'ops.idx_telemetry_errors_client_received_at'),
    ('constraint', 'ops.telemetry_errors_kind_check')
)
SELECT 'telemetry_objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN kind = 'schema'
                 THEN (CASE WHEN EXISTS (SELECT 1 FROM pg_namespace n WHERE n.nspname = 'ops')
                            THEN 'ok' ELSE 'FAIL' END)
            WHEN kind = 'constraint'
                 THEN (CASE WHEN EXISTS (SELECT 1 FROM pg_constraint c
                                          WHERE c.conrelid = 'ops.telemetry_errors'::regclass
                                            AND c.conname = 'telemetry_errors_kind_check')
                            THEN 'ok' ELSE 'FAIL' END)
            ELSE (CASE WHEN to_regclass(name) IS NULL THEN 'FAIL' ELSE 'ok' END)
       END AS status
FROM telemetry_objects
ORDER BY status DESC, name;

-- CHECK на kind обязан пропускать все четыре вида записи: значение
-- crash/error/anr/log — часть контракта приложения и панели.
SELECT 'telemetry_kind_check' AS check_group,
       'telemetry_errors_kind_check' AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL: ограничения нет'
            WHEN pg_get_constraintdef(c.oid) LIKE '%crash%'
             AND pg_get_constraintdef(c.oid) LIKE '%error%'
             AND pg_get_constraintdef(c.oid) LIKE '%anr%'
             AND pg_get_constraintdef(c.oid) LIKE '%log%' THEN 'ok'
            ELSE 'FAIL: неполный словарь kind' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_constraint c
       ON c.conname = 'telemetry_errors_kind_check'
      AND c.contype = 'c'
      AND c.conrelid = 'ops.telemetry_errors'::regclass;

-- ============================================================
-- Миграция 43: чистка прохождений «из будущего».
-- Генератор создаёт прохождение только на сегодняшний день и только на
-- наступивший слот, поэтому строк survey_instances со started_at в будущем,
-- которые никто не открывал, быть не должно. Миграция 43 их удаляет;
-- проверка страхует от базы, куда она не применена (прежний бэкенд успел
-- создать карточки на «сегодня + 3 дня»). DDL в миграции нет — проверяется
-- только состояние данных. Ожидаемое значение — 0.
-- ============================================================

SELECT 'future_instances_cleanup' AS check_group,
       'survey_instances без будущих заглушек' AS check_name,
       CASE WHEN count(*) = 0 THEN 'ok'
            ELSE 'FAIL: не состоявшихся прохождений из будущего: ' || count(*)::text
       END AS status
FROM surveys.survey_instances i
WHERE i.status = 'active'
  AND i.completed_at IS NULL
  AND i.started_at > now()
  AND i.questions_answered = 0
  AND NOT EXISTS (SELECT 1
                    FROM surveys.survey_instance_questions q
                    JOIN surveys.answers a
                      ON a.instance_question_id = q.id
                     AND a.template_question_id = q.template_question_id
                   WHERE q.instance_id = i.id)
  AND NOT EXISTS (SELECT 1
                    FROM surveys.survey_instance_score_runs r
                   WHERE r.instance_id = i.id);

-- ============================================================
-- Миграция 44: согласие пациента на добавление врача.
-- users.clinician_patients хранит состояние связи (pending → accepted /
-- declined), id запроса, даты запроса и ответа и автора запроса. Без колонок
-- API согласия падал бы на «column не существует», без id нечем адресовать
-- ответ пациента (approve/decline), без индексов список «мои врачи» и
-- «запросы ко мне» шли бы сканом таблицы. CHECK на status обязан пропускать
-- ровно три состояния; CHECK ленты кабинета — четыре новых типа событий.
-- Все строки должны быть ok.
-- ============================================================

WITH consent_columns(col) AS (
  VALUES
    ('status'), ('id'), ('requested_at'), ('responded_at'),
    ('requested_by_account_id'), ('added_at'), ('clinician_account_id')
)
SELECT 'clinician_consent_columns' AS check_group,
       'users.clinician_patients.' || col AS check_name,
       CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns c
                          WHERE c.table_schema = 'users'
                            AND c.table_name = 'clinician_patients'
                            AND c.column_name = col) THEN 'ok'
            ELSE 'FAIL: колонки нет' END AS status
FROM consent_columns ORDER BY status DESC, check_name;

WITH consent_objects(kind, name) AS (
  VALUES
    ('index', 'users.idx_clinician_patients_request_id'),
    ('index', 'users.idx_clinician_patients_patient_status'),
    ('index', 'users.idx_clinician_patients_clinician')
)
SELECT 'clinician_consent_objects' AS check_group,
       kind || ' ' || name AS check_name,
       CASE WHEN to_regclass(name) IS NULL THEN 'FAIL: объекта нет'
            ELSE 'ok' END AS status
FROM consent_objects
ORDER BY status DESC, name;

-- Индекс запроса обязан быть уникальным: requestId адресует ровно одну связь,
-- иначе пациент мог бы подтвердить «не тот» запрос.
SELECT 'clinician_consent_request_id_unique' AS check_group,
       'users.idx_clinician_patients_request_id' AS check_name,
       CASE WHEN i.indexname IS NULL THEN 'FAIL: индекса нет'
            WHEN i.indexdef ILIKE 'CREATE UNIQUE%' THEN 'ok'
            ELSE 'FAIL: индекс не уникальный' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_indexes i
       ON i.schemaname = 'users'
      AND i.indexname = 'idx_clinician_patients_request_id';

-- CHECK статуса: набор значений — контракт API (pending/accepted/declined).
SELECT 'clinician_consent_status_check' AS check_group,
       'clinician_patients_status_check' AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL: ограничения нет'
            WHEN pg_get_constraintdef(c.oid) LIKE '%pending%'
             AND pg_get_constraintdef(c.oid) LIKE '%accepted%'
             AND pg_get_constraintdef(c.oid) LIKE '%declined%' THEN 'ok'
            ELSE 'FAIL: неполный словарь статусов' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_constraint c
       ON c.conname = 'clinician_patients_status_check'
      AND c.contype = 'c'
      AND c.conrelid = 'users.clinician_patients'::regclass;

-- Строк без статуса быть не может (NOT NULL): пустая строка — ошибка схемы.
SELECT 'clinician_consent_status_values' AS check_group,
       'строки clinician_patients без допустимого статуса' AS check_name,
       CASE WHEN count(*) = 0 THEN 'ok'
            ELSE 'FAIL: строк с недопустимым статусом: ' || count(*)::text
       END AS status
FROM users.clinician_patients
WHERE status IS NULL
   OR status NOT IN ('pending', 'accepted', 'declined');

-- CHECK ленты кабинета пропускает новые типы событий согласия и сохраняет
-- прежние: patient_added остаётся для строк, записанных до миграции 44.
SELECT 'clinician_consent_history_check' AS check_group,
       'clinician_history_event_type_check' AS check_name,
       CASE WHEN c.oid IS NULL THEN 'FAIL: ограничения нет'
            WHEN pg_get_constraintdef(c.oid) LIKE '%patient_requested%'
             AND pg_get_constraintdef(c.oid) LIKE '%patient_accepted%'
             AND pg_get_constraintdef(c.oid) LIKE '%patient_declined%'
             AND pg_get_constraintdef(c.oid) LIKE '%patient_unlinked%'
             AND pg_get_constraintdef(c.oid) LIKE '%patient_added%' THEN 'ok'
            ELSE 'FAIL: неполный словарь событий ленты' END AS status
FROM (SELECT 1) AS dummy
LEFT JOIN pg_constraint c
       ON c.conname = 'clinician_history_event_type_check'
      AND c.contype = 'c'
      AND c.conrelid = 'users.clinician_history'::regclass;

-- Согласованность дат: у запроса без ответа (pending) responded_at пуст.
-- Обратное неверно и проверкой не считается: у связей, существовавших до
-- миграции 44, статус accepted и responded_at = NULL (ответа не было, дата
-- связи — added_at). Ожидаемое значение — 0.
SELECT 'clinician_consent_pending_dates' AS check_group,
       'pending без responded_at' AS check_name,
       CASE WHEN count(*) = 0 THEN 'ok'
            ELSE 'FAIL: pending с responded_at: ' || count(*)::text
       END AS status
FROM users.clinician_patients
WHERE status = 'pending'
  AND responded_at IS NOT NULL;
