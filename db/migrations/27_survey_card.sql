-- 27_survey_card.sql
-- Единая карточка опроса: одна строка на шаблон, вместо ~20 копий
-- «шаблон + JOIN LATERAL последней published-версии + число вопросов».
--
-- До миграции этот запрос был скопирован по сервисам
-- (AssignmentService, PatientSurveyService, ClinicianSurveyLibraryService,
-- ClinicianService, ConstructorSurveyService, SurveyAccessCodeService):
-- где-то JOIN LATERAL, где-то подзапрос, и копии расходились деталями
-- (фильтр архива, порядок выдачи, набор полей). Теперь состав карточки
-- описан один раз здесь, а чтение — в repository/SurveyCardRepository.
--
-- Что именно выбирается (сверено с копиями на момент миграции):
--
-- 1. Версия — последняя опубликованная: `status = 'published'`,
--    `ORDER BY version_number DESC LIMIT 1`. Все копии в коде используют
--    именно это правило; по `published_at` не сортирует ни одна, поэтому
--    порядок сохранён прежний. `published_at` у старых версий может быть
--    NULL (импорт/бэкфилл), а `version_number` уникален и не нулевой.
-- 2. Число вопросов — `count(*)` вопросов этой версии (без фильтра
--    is_active, как во всех копиях). Нет версии — 0.
-- 3. respondent_code — из версии, а не из шаблона: копии библиотеки врача
--    берут именно `survey_template_versions.respondent_code` (значение
--    редакции на момент публикации).
-- 4. category — `coalesce(category_label, category_code)`, как во всех
--    копиях.
-- 5. LEFT JOIN, а не JOIN: шаблон без опубликованной версии остаётся
--    строкой карточки с `version_id = NULL` (черновик). Копии с
--    `JOIN LATERAL` такие шаблоны не видели и не увидят: фильтр
--    `version_id IS NOT NULL` добавляет потребитель (репозиторий).
-- 6. Архивность шаблона не фильтруется: одни копии её исключали, другие
--    (лента «Мои опросы») — нет. Фильтр остаётся у потребителя по
--    `is_archived`, поэтому выдача не меняется.
-- 7. `updated_at` в карточке нет: каталог сортируется по `t.updated_at`
--    и отдаёт его в DTO, поэтому репозиторий добавляет поле одним JOIN
--    к `survey_templates` — сам состав карточки остаётся здесь.
--
-- Миграция идемпотентна: CREATE OR REPLACE VIEW, повторное применение
-- ничего не меняет. Таблицы не создаются и не изменяются.

BEGIN;

CREATE OR REPLACE VIEW surveys.v_survey_card AS
SELECT t.id                                           AS template_id,
       t.public_id                                    AS public_id,
       t.title                                        AS title,
       t.description                                  AS description,
       coalesce(t.category_label, t.category_code)    AS category,
       t.access_level                                 AS access_level,
       t.created_by_account_id                        AS created_by_account_id,
       t.is_archived                                  AS is_archived,
       v.id                                           AS version_id,
       v.version_number                               AS version_number,
       v.respondent_code                              AS respondent_code,
       (SELECT count(*)
          FROM surveys.survey_template_questions q
         WHERE q.template_version_id = v.id
       )::integer                                     AS questions_count
  FROM surveys.survey_templates t
  LEFT JOIN LATERAL (
       SELECT vv.id, vv.version_number, vv.respondent_code
         FROM surveys.survey_template_versions vv
        WHERE vv.survey_template_id = t.id
          AND vv.status = 'published'
        ORDER BY vv.version_number DESC
        LIMIT 1
  ) v ON true;

COMMENT ON VIEW surveys.v_survey_card IS
    'Карточка опроса: шаблон + последняя опубликованная версия + число вопросов. Одна строка на шаблон (version_id NULL — опубликованной версии нет).';
COMMENT ON COLUMN surveys.v_survey_card.version_id IS
    'Последняя опубликованная версия: status = published, ORDER BY version_number DESC. NULL — версия не опубликована.';
COMMENT ON COLUMN surveys.v_survey_card.questions_count IS
    'Число вопросов выбранной версии (count(*) без фильтра is_active); 0, если версии нет.';

COMMIT;
