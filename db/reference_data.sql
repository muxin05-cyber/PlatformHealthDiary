-- ============================================================
-- HealthDiary · справочники для пустой базы (db/reference_data.sql)
--
-- Зачем этот файл. Снимок схемы db/schema_current.sql снят
-- `pg_dump --schema-only`: в свежей базе есть таблицы и ограничения, но нет
-- строк справочников. Приложение с такой базой поднимается и пускает в
-- профиль, но создание опроса падает на внешнем ключе:
--     INSERT или UPDATE в таблице "survey_templates" нарушает ограничение
--     внешнего ключа "survey_templates_access_level_fk"
--     Подробности: Ключ (access_level)=(assigned) отсутствует в таблице "access_levels".
-- Этот файл заполняет все словари, которые есть в рабочей БД и нужны
-- приложению, значениями из неё же: уровни доступа, политики аудитории,
-- режимы расписания, политики пропусков, статусы прав, режимы формулы,
-- reverse, режимы оценивания, реестр и алиасы типов вопросов, категории и их
-- подписи, типы респондентов, происхождение рёбер, владельцы файлов,
-- разрешённые форматы документов базы знаний.
--
-- Источник: `pg_dump --data-only --inserts` (PostgreSQL 18.4, БД DB,
-- 25.10.2026). В выгрузку внесены только механические правки: явные списки
-- колонок, схема-квалифицированные имена и `ON CONFLICT DO NOTHING`.
-- Порядок вставки — «родители раньше детей»:
--   category_labels → survey_categories,
--   question_type_aliases → question_type_registry.
-- Сиквенсов у справочников нет: ключи естественные (code/label/constructor_code).
--
-- Применение: после схемы, на пустую базу. `db/bootstrap.ps1` и
-- `db/bootstrap.sh` делают это сами; вручную:
--     psql -v ON_ERROR_STOP=1 -f db/reference_data.sql
--
-- Идемпотентность: каждый INSERT заканчивается `ON CONFLICT DO NOTHING`,
-- поэтому повторный запуск на уже заполненной базе ничего не меняет и не
-- падает ни по первичному ключу, ни по уникальным ui_code.
--
-- Обновлять только пересборкой из живой БД: это копия, а не второй источник
-- истины. Как пересобрать — db/README.md, раздел «Справочники для пустой
-- базы».
--
-- Всего 89 строк в 16 справочниках (survey_categories 4, category_labels 3,
-- question_type_registry 10, question_type_aliases 13, access_levels 8,
-- assignment_policies 5, schedule_modes 6, missing_policies 3,
-- rights_statuses 5, formula_modes 9, reverse_modes 6, scoring_modes 4,
-- respondent_kinds 3, edge_origins 2, media_owner_kinds 4,
-- helper.kb_file_formats 4).
-- ============================================================
BEGIN;

SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
-- surveys.survey_categories: 4 строк(и)
INSERT INTO surveys.survey_categories (code, display_name, description, is_active) VALUES ('neuro', 'Неврология', 'Опросники по неврологии', true) ON CONFLICT DO NOTHING;
INSERT INTO surveys.survey_categories (code, display_name, description, is_active) VALUES ('cardio', 'Кардиология', 'Опросники по кардиологии', true) ON CONFLICT DO NOTHING;
INSERT INTO surveys.survey_categories (code, display_name, description, is_active) VALUES ('psycho', 'Психология', 'Опросники по психологии', true) ON CONFLICT DO NOTHING;
INSERT INTO surveys.survey_categories (code, display_name, description, is_active) VALUES ('other', 'Другое', 'Другие категории', true) ON CONFLICT DO NOTHING;

-- surveys.category_labels: 3 строк(и)
INSERT INTO surveys.category_labels (label, category_code, created_at) VALUES ('Неврология', 'neuro', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.category_labels (label, category_code, created_at) VALUES ('Кардиология', 'cardio', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.category_labels (label, category_code, created_at) VALUES ('Психология', 'psycho', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;

-- surveys.question_type_registry: 10 строк(и)
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('choice', 'Один вариант ответа', '{}', '{}', 'active', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('yes_no', 'Да/Нет', '{}', '{}', 'active', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('scale', 'Числовая шкала', '{}', '{}', 'active', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('text', 'Текст', '{}', '{}', 'active', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('multiple_choice', 'Несколько вариантов ответа', '{}', '{}', 'experimental', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('number', 'Число', '{}', '{}', 'experimental', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('date', 'Дата', '{}', '{}', 'experimental', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('matrix', 'Матрица', '{}', '{}', 'experimental', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('ranking', 'Ранжирование', '{}', '{}', 'experimental', '2026-10-15 22:55:28.093756+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_registry (code, display_name, config_schema, answer_schema, lifecycle_status, created_at) VALUES ('likert', 'Шкала Лайкерта', '{}', '{}', 'active', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;

-- surveys.question_type_aliases: 13 строк(и)
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('single', 'choice', 'один вариант', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('multiple', 'multiple_choice', 'несколько вариантов', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('yesno', 'yes_no', 'да/нет', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('scale', 'scale', 'числовая шкала', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('text', 'text', 'свободный текст', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('number', 'number', 'число', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('likert', 'likert', 'добавлено миграцией', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('choice', 'choice', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('multiple_choice', 'multiple_choice', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('yes_no', 'yes_no', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('date', 'date', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('matrix', 'matrix', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note, created_at) VALUES ('ranking', 'ranking', 'код БД', '2026-10-21 17:52:48.294837+03') ON CONFLICT DO NOTHING;

-- surveys.access_levels: 8 строк(и) — два действующих уровня (v176) и шесть legacy.
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('public', 'Публичный', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('closed', 'Закрытый', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('all', 'Для всех', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('organization', 'Только моя организация', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('link', 'По ссылке', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('groups', 'Выбранные группы', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('assigned', 'Назначенным пациентам', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active, created_at) VALUES ('private', 'Приватный', true, false, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;

-- surveys.assignment_policies: 5 строк(и)
INSERT INTO surveys.assignment_policies (code, display_name, is_active, created_at) VALUES ('all', 'Всем подходящим пользователям', true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.assignment_policies (code, display_name, is_active, created_at) VALUES ('new_patients', 'Только новым пациентам', true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.assignment_policies (code, display_name, is_active, created_at) VALUES ('existing_patients', 'Только действующим пациентам', true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.assignment_policies (code, display_name, is_active, created_at) VALUES ('followup', 'Для контрольного наблюдения', true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.assignment_policies (code, display_name, is_active, created_at) VALUES ('manual', 'Назначение вручную', true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;

-- surveys.schedule_modes: 6 строк(и)
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('daily', 'Ежедневно', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('weekly', 'Еженедельно', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('monthly', 'Ежемесячно', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('times', 'Несколько раз в день', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('custom', 'Свой вариант', false, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.schedule_modes (code, display_name, is_legacy, is_active, created_at) VALUES ('weekdays', 'По будням (историч.)', true, true, '2026-10-21 17:52:23.231544+03') ON CONFLICT DO NOTHING;

-- surveys.missing_policies: 3 строк(и)
INSERT INTO surveys.missing_policies (code, display_name, ui_code, is_active, created_at) VALUES ('require_all', 'Требовать все ответы', 'requireAll', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.missing_policies (code, display_name, ui_code, is_active, created_at) VALUES ('ignore', 'Игнорировать пропуски', 'ignore', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.missing_policies (code, display_name, ui_code, is_active, created_at) VALUES ('zero', 'Считать пропуск нулём', 'zero', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;

-- surveys.rights_statuses: 5 строк(и)
INSERT INTO surveys.rights_statuses (code, display_name, ui_code, is_active, created_at) VALUES ('not_checked', 'Права не проверены', 'unchecked', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.rights_statuses (code, display_name, ui_code, is_active, created_at) VALUES ('permitted', 'Разрешение подтверждено', 'permitted', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.rights_statuses (code, display_name, ui_code, is_active, created_at) VALUES ('restricted', 'Требуется разрешение', 'permission-needed', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.rights_statuses (code, display_name, ui_code, is_active, created_at) VALUES ('public_domain', 'Общественное достояние', 'public-domain', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.rights_statuses (code, display_name, ui_code, is_active, created_at) VALUES ('unknown', 'Статус неизвестен', NULL, true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;

-- surveys.formula_modes: 9 строк(и)
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('sum', 'Простое суммирование', 'sum', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('weighted', 'Взвешенное суммирование', 'weighted', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('mean', 'Среднее значение', 'mean', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('weighted_mean', 'Взвешенное среднее', 'weightedMean', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('custom', 'Своя формула', 'custom', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('weighted_sum', 'Взвешенная сумма (БД)', NULL, true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('min', 'Минимум', NULL, true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('max', 'Максимум', NULL, true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.formula_modes (code, display_name, ui_code, is_active, created_at) VALUES ('formula', 'Формула (БД)', NULL, true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;

-- surveys.reverse_modes: 6 строк(и)
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('none', 'Без обратного кодирования', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('boolean', 'Булево (инверсия)', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('range', 'По диапазону шкалы', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('lookup', 'По таблице соответствий', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('formula', 'По формуле', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.reverse_modes (code, display_name, is_active, created_at) VALUES ('per_option', 'Обратный балл варианта', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;

-- surveys.scoring_modes: 4 строк(и)
INSERT INTO surveys.scoring_modes (code, display_name, is_active, created_at) VALUES ('direct_numeric', 'Число из ответа напрямую', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.scoring_modes (code, display_name, is_active, created_at) VALUES ('option_map', 'Балл по варианту ответа', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.scoring_modes (code, display_name, is_active, created_at) VALUES ('per_option_weights', 'Веса вариантов + коэффициент', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.scoring_modes (code, display_name, is_active, created_at) VALUES ('formula', 'Формула', true, '2026-10-21 17:52:37.869575+03') ON CONFLICT DO NOTHING;

-- surveys.respondent_kinds: 3 строк(и)
INSERT INTO surveys.respondent_kinds (code, display_name, ui_code, is_active, created_at) VALUES ('patient', 'Пациент', 'patient', true, '2026-10-24 13:38:41.805011+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.respondent_kinds (code, display_name, ui_code, is_active, created_at) VALUES ('clinician', 'Врач', 'clinician', true, '2026-10-24 13:38:41.805011+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.respondent_kinds (code, display_name, ui_code, is_active, created_at) VALUES ('mixed', 'Смешанно', 'mixed', true, '2026-10-24 13:38:41.805011+03') ON CONFLICT DO NOTHING;

-- surveys.edge_origins: 2 строк(и)
INSERT INTO surveys.edge_origins (code, display_name, created_at) VALUES ('authored', 'Нарисовано пользователем', '2026-10-21 17:53:37.896725+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.edge_origins (code, display_name, created_at) VALUES ('generated', 'Сгенерировано для раздела', '2026-10-21 17:53:37.896725+03') ON CONFLICT DO NOTHING;

-- surveys.media_owner_kinds: 4 строк(и)
INSERT INTO surveys.media_owner_kinds (code, display_name, created_at) VALUES ('template', 'Опрос', '2026-10-21 17:59:28.563639+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.media_owner_kinds (code, display_name, created_at) VALUES ('question', 'Вопрос версии', '2026-10-21 17:59:28.563639+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.media_owner_kinds (code, display_name, created_at) VALUES ('methodology_version', 'Версия методики', '2026-10-21 17:59:28.563639+03') ON CONFLICT DO NOTHING;
INSERT INTO surveys.media_owner_kinds (code, display_name, created_at) VALUES ('answer', 'Ответ пациента', '2026-10-21 17:59:28.563639+03') ON CONFLICT DO NOTHING;

-- helper.kb_file_formats: 4 строки(и)
-- Не словарь рабочей БД: строки заданы миграцией db/migrations/26_kb_documents.sql
-- и повторены здесь, иначе база, поднятая из снимка схемы, получает пустую
-- таблицу форматов. Тогда GET /api/kb/formats отдаёт пустой список, а любая
-- загрузка документа в базу знаний отклоняется с 415: сервис сверяет
-- расширение и MIME именно с этой таблицей. Ключ естественный (extension),
-- сиквенса нет.
INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note) VALUES ('pdf', 'application/pdf', 'PDF', 20, 'pdf', 'Только PDF с текстовым слоем. Сканы и фотографии страниц не поддерживаются: OCR на сервере нет.') ON CONFLICT DO NOTHING;
INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note) VALUES ('docx', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', 'DOCX', 20, 'docx', 'Word 2007 и новее. Старый формат .doc не поддерживается.') ON CONFLICT DO NOTHING;
INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note) VALUES ('txt', 'text/plain', 'TXT', 5, 'text', 'Обычный текст в UTF-8. Кодировки Windows-1251 не поддерживаются.') ON CONFLICT DO NOTHING;
INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note) VALUES ('md', 'text/markdown', 'Markdown', 5, 'text', 'Markdown в UTF-8: заголовки #, ##, ### становятся путём раздела.') ON CONFLICT DO NOTHING;

COMMIT;