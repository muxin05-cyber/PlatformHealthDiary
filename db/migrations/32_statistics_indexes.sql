-- 32_statistics_indexes.sql
-- Индексы под датовые запросы статистики (аудит производительности).
--
-- Статистика пациента (StatisticsService) и кабинет врача читают прохождения
-- и ответы по внешним ключам, у которых раньше не было индексов:
--
--   * statisticsService.getCategoriesStats/getDaysStats выбирают прохождения
--     пациента в окне времени и разворачивают их шаблон (@EntityGraph);
--     фильтр/связь по surveys.survey_instances.template_id без индекса —
--     seq scan при каждой выгрузке;
--   * SurveyInstanceGenerator и «Мои опросы» (PatientSurveyService) читают
--     назначения пациента по surveys.survey_assignments.survey_template_id;
--   * пачечная загрузка вариантов ответа (ClinicianService.loadOptions) и
--     чтение ответов статистикой идут по surveys.answers.template_question_id.
--
-- Индексы btree по одному столбцу, именование — как у соседних индексов
-- миграции 14 (idx_instances_*, idx_assignments_*, idx_answers_*).
--
-- Миграция идемпотентна: CREATE INDEX IF NOT EXISTS, повторное применение
-- ничего не меняет и данных не переписывает.

BEGIN;

CREATE INDEX IF NOT EXISTS idx_instances_template
    ON surveys.survey_instances (template_id);

CREATE INDEX IF NOT EXISTS idx_assignments_template
    ON surveys.survey_assignments (survey_template_id);

CREATE INDEX IF NOT EXISTS idx_answers_template_question
    ON surveys.answers (template_question_id);

COMMIT;
