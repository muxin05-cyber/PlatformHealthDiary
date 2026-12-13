# HealthDiary — текущее состояние БД и контекст для нового чата

Дата сводки: 21 октября 2026 г.

## 1. Зачем нужна эта сводка

Продолжить работу над PostgreSQL БД HealthDiary в другом чате без повторного разбора истории. Этот документ фиксирует последнюю согласованную целевую структуру, подготовленную в 11 SQL-частях для pgAdmin, а также известные вопросы, обнаруженные при проверке JSON экспорта конструктора.

**Важно различать проектную схему и состояние сервера.** Были подготовлены 11 SQL-файлов для полного сброса схем `users`, `surveys`, `helper` и пересоздания целевой структуры. Пользователь просил разбить их на части до 110 строк для pgAdmin. Сам факт того, что SQL был выполнен без ошибок на сервере, не подтверждён выданным выводом pgAdmin. Перед изменением БД следует запускать диагностические запросы и проверять реальный DDL. В текущем контексте нет подтверждённой выгрузки `pg_dump --schema-only` и нет результатов последнего набора проверок БД.

## 2. Основные принципы архитектуры

БД разделена на три схемы PostgreSQL:

- `users` — профили пациентов, учётные записи/роли и связи между аккаунтами и пациентами.
- `surveys` — каталог методик, шаблоны и их версии, вопросы, варианты, разделы, граф переходов, правила видимости, подсчёт, назначения, прохождения и ответы.
- `helper` — беседы и сообщения чат-помощника.

Схема `public` непосредственно не удалялась и не используется приложением по принятому описанию, но в reset-скрипте есть `DROP SCHEMA ... CASCADE` для `users`, `surveys`, `helper`.

Основные принципы:

1. `survey_templates` — стабильная идентичность опроса; `survey_template_versions` — конкретная редакция.
2. `questions` — библиотечная заготовка; `survey_template_questions` — экземпляр вопроса внутри конкретной версии опроса с текстовым снимком и типом.
3. Варианты ответов имеют собственные UUID в `survey_question_options`; переходы не должны полагаться на подпись ответа.
4. Содержание опроса, граф маршрутизации и правила видимости разделены.
5. Медицинский скоринг разделён на профиль, шкалы, элементы шкал, баллы вариантов и пороговые интерпретации.
6. Каждое прохождение (`survey_instances`) закрепляется за конкретной версией опроса; ответы и результаты расчёта хранят исторические снимки/версии.
7. Для меняющихся настроек типов вопросов используется `JSONB`, но связи, варианты, баллы, веса, назначение и результаты имеют нормализованные SQL-таблицы.
8. Создание схемы SQL само по себе не подключает фронтенд к PostgreSQL. Нужен серверный API, который записывает/читает эти таблицы и валидирует права и конфигурацию.

## 3. Схема `users`

### `users.users`
Профиль пациента.

Колонки: `id UUID PK DEFAULT gen_random_uuid()`, `name TEXT NOT NULL`, `surname TEXT NOT NULL`, `birthday DATE NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`.

### `users.accounts`
Учётная запись идентификации. Пароли в этой таблице не хранятся; предполагается внешний провайдер/безопасный механизм аутентификации.

Колонки: `id UUID PK`, `identity_provider TEXT NOT NULL`, `external_subject TEXT NOT NULL`, `email TEXT`, `created_at TIMESTAMPTZ`, `disabled_at TIMESTAMPTZ`; уникальность `(identity_provider, external_subject)`.

### `users.account_roles`
Роли аккаунта: `patient`, `clinician`, `survey_architect`, `analytics_viewer`, `admin`.

Колонки: `account_id UUID FK accounts ON DELETE CASCADE`, `role_code TEXT CHECK`, `granted_at TIMESTAMPTZ`; PK `(account_id, role_code)`.

### `users.account_patient_links`
Какие аккаунты связаны с какими пациентами.

Колонки: `account_id UUID FK accounts`, `patient_id UUID FK users`, `relationship_code TEXT DEFAULT 'self'`, `created_at TIMESTAMPTZ`; PK `(account_id, patient_id, relationship_code)`.

## 4. Схема `surveys`: справочники и каталог методик

### `surveys.survey_categories`
Справочник категорий: `code TEXT PK`, `display_name TEXT NOT NULL`, `description TEXT`, `is_active BOOLEAN DEFAULT TRUE`. Начальные коды: `neuro`, `cardio`, `psycho`, `other`.

### `surveys.question_type_registry`
Реестр типов: `code TEXT PK`, `display_name TEXT`, `config_schema JSONB`, `answer_schema JSONB`, `lifecycle_status TEXT`, `created_at TIMESTAMPTZ`.

Начальные типы из reset-скрипта: `choice`, `yes_no`, `scale`, `text`, `multiple_choice`, `number`, `date`, `matrix`, `ranking`. Первые четыре активны, остальные отмечены `experimental`.

### `surveys.survey_methodologies`
Каталог методик: `id UUID PK`, `code TEXT UNIQUE NOT NULL`, `official_name TEXT NOT NULL`, `publisher_or_author TEXT`, `official_url TEXT`, `notes TEXT`, `created_at TIMESTAMPTZ`.

### `surveys.survey_methodology_versions`
Конкретная версия/язык методики: `id UUID PK`, `methodology_id UUID FK`, `version_label TEXT`, `language_code TEXT`, `official_source_url TEXT`, `scoring_guide_version TEXT`, `rights_status TEXT`, `verification_status TEXT`, `notes TEXT`.

`rights_status`: `not_checked`, `permitted`, `restricted`, `public_domain`, `unknown`. `verification_status`: `unverified`, `technically_checked`, `clinically_reviewed`. Уникальности `(methodology_id, version_label, language_code)` и `(id, methodology_id)`.

## 5. Опросы и версии

### `surveys.survey_templates`
Постоянный объект опроса.

Колонки: `id UUID PK`, `title TEXT NOT NULL`, `description TEXT`, `category_code TEXT FK survey_categories DEFAULT 'other'`, `icon TEXT`, `access_level TEXT CHECK ('all','assigned','private') DEFAULT 'assigned'`, `created_by_account_id UUID FK users.accounts nullable`, `is_archived BOOLEAN DEFAULT FALSE`, `created_at TIMESTAMPTZ`, `updated_at TIMESTAMPTZ`.

### `surveys.survey_template_versions`
Редакция определения опроса.

Колонки: `id UUID PK`, `survey_template_id UUID FK survey_templates`, `version_number INTEGER > 0`, `title TEXT`, `description TEXT`, `category_code TEXT FK survey_categories`, `language_code TEXT DEFAULT 'ru'`, `status TEXT CHECK ('draft','published','retired','legacy') DEFAULT 'draft'`, `schema_version INTEGER DEFAULT 1`, `scoring_engine_code TEXT`, `scoring_engine_version TEXT`, `methodology_version_id UUID FK survey_methodology_versions nullable`, `created_by_account_id UUID FK users.accounts nullable`, `created_at TIMESTAMPTZ`, `published_at TIMESTAMPTZ`.

Ограничения: `UNIQUE (survey_template_id, version_number)`, `UNIQUE (id, survey_template_id)`. Правило дизайна: опубликованную версию не менять на месте; содержательные изменения создают новую версию.

## 6. Вопросы, разделы, узлы, варианты

### `surveys.questions`
Библиотека заготовок вопросов, не конкретная версия опроса.

Колонки: `id UUID PK`, `text TEXT NOT NULL`, `default_type_code TEXT FK question_type_registry nullable`, `category TEXT DEFAULT 'other'`, `tags TEXT[] DEFAULT '{}'`, `created_at TIMESTAMPTZ`.

В новом reset-скрипте `options TEXT[]` из старой модели больше нет: варианты должны находиться в таблице `survey_question_options`.

### `surveys.survey_sections`
Раздел внутри версии.

Колонки: `id UUID PK`, `template_version_id UUID FK survey_template_versions`, `title TEXT`, `description TEXT`, `order_number INTEGER DEFAULT 0`, `config_jsonb JSONB DEFAULT '{}'`, `flow_node_id UUID UNIQUE nullable`, `created_at TIMESTAMPTZ`.

Уникальности: `(id, template_version_id)` и `(template_version_id, order_number)`. `flow_node_id, template_version_id` связаны составным FK с `survey_flow_nodes`.

### `surveys.survey_template_questions`
Конкретное размещение вопроса в версии.

Колонки: `id UUID PK`, `template_version_id UUID FK`, `source_question_id UUID FK surveys.questions nullable`, `section_id UUID nullable`, `question_code TEXT`, `question_text_snapshot TEXT`, `question_type_code TEXT FK question_type_registry`, `order_number INTEGER DEFAULT 0`, `config_jsonb JSONB DEFAULT '{}'`, `flow_node_id UUID UNIQUE nullable`, `is_active BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMPTZ`.

Ограничения: уникальность `(id, template_version_id)`, `(id, template_version_id, section_id)`, `(template_version_id, question_code)`. `(section_id, template_version_id)` FK к соответствующему разделу. Снимок текста/типа/config обеспечивает историческую независимость от библиотеки.

### `surveys.survey_flow_nodes`
Узлы графа прохождения (начало, вопрос, раздел, завершение).

Колонки: `id UUID PK`, `template_version_id UUID FK`, `node_type TEXT CHECK ('start','question','section','end')`, `routing_mode TEXT CHECK ('none','default','by_option','conditions') DEFAULT 'none'`, `node_config_jsonb JSONB DEFAULT '{}'`, `created_at TIMESTAMPTZ`; уникальность `(id, template_version_id)`.

У вопросов и разделов есть `flow_node_id`; составные FK обеспечивают принадлежность узла той же версии.

### `surveys.survey_question_options`
Отдельные варианты ответа на вопрос конкретной версии.

Колонки: `id UUID PK`, `template_question_id UUID FK survey_template_questions`, `option_code TEXT NOT NULL`, `label TEXT NOT NULL`, `stored_value TEXT nullable`, `order_number INTEGER`, `is_other BOOLEAN DEFAULT FALSE`, `is_exclusive BOOLEAN DEFAULT FALSE`, `is_none_of_the_above BOOLEAN DEFAULT FALSE`, `value_jsonb JSONB nullable`, `config_jsonb JSONB DEFAULT '{}'`, `created_at TIMESTAMPTZ`.

Ограничения: уникальность `(template_question_id, option_code)`, `(template_question_id, order_number)`, `(id, template_question_id)`.

## 7. Маршрутизация и видимость

### `surveys.survey_transitions`
Колонки: `id UUID PK`, `template_version_id UUID FK`, `from_node_id UUID`, `to_node_id UUID`, `trigger_type TEXT CHECK ('always','option_selected','condition')`, `source_question_item_id UUID nullable`, `source_option_id UUID nullable`, `condition_jsonb JSONB nullable`, `priority INTEGER DEFAULT 100`, `is_default BOOLEAN DEFAULT FALSE`, `is_enabled BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMPTZ`.

FK к узлам одной версии, FK вопроса-источника к вопросу той же версии, FK `(source_option_id, source_question_item_id)` к варианту данного вопроса. CHECK требует источник и опцию для `option_selected`; `condition_jsonb` обязательно для `condition`.

### `surveys.survey_visibility_rules`
Колонки: `id UUID PK`, `template_version_id UUID FK`, `target_node_id UUID`, `effect TEXT CHECK ('show_when_true','hide_when_true')`, `condition_jsonb JSONB NOT NULL`, `missing_policy TEXT CHECK ('hide_target','show_target','treat_as_false','error') DEFAULT 'hide_target'`, `priority INTEGER DEFAULT 100`, `is_enabled BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMPTZ`.

Правило архитектуры: переход отвечает за маршрут; visibility rule — за то, показывать ли узел. Условия JSONB должны быть декларативными, не произвольными исполняемыми строками JS/SQL.

## 8. Скоринг

### `surveys.survey_scoring_profiles`
Колонки: `id UUID PK`, `template_version_id UUID FK`, `code TEXT`, `name TEXT`, `engine_code TEXT`, `engine_version TEXT`, `missing_policy TEXT CHECK ('require_all','ignore','zero') DEFAULT 'require_all'`, `config_jsonb JSONB DEFAULT '{}'`, `is_default BOOLEAN DEFAULT FALSE`, `created_at TIMESTAMPTZ`.

Уникальность `(template_version_id, code)`, `(id, template_version_id)`.

### `surveys.survey_score_scales`
Колонки: `id UUID PK`, `scoring_profile_id UUID`, `template_version_id UUID`, `code TEXT`, `name TEXT`, `scale_type TEXT CHECK ('total','subscale','domain')`, `parent_scale_id UUID nullable`, `aggregation_method TEXT CHECK ('sum','mean','weighted_sum','weighted_mean','min','max','formula')`, `formula_jsonb JSONB nullable`, `min_value NUMERIC nullable`, `max_value NUMERIC nullable`, `unit TEXT nullable`, `order_number INTEGER DEFAULT 0`, `created_at TIMESTAMPTZ`.

FK гарантируют связь с профилем той же версии и родительской шкалой того же профиля/версии. CHECK проверяет диапазон min/max и что шкала не родитель сама себе. Уникальности `(scoring_profile_id, code)`, `(id, scoring_profile_id, template_version_id)`, `(id, scoring_profile_id)`.

### `surveys.survey_score_scale_items`
Какие вопросы участвуют в шкале, вес и reverse.

Колонки: `id UUID PK`, `score_scale_id UUID`, `scoring_profile_id UUID`, `template_version_id UUID`, `template_question_id UUID`, `item_code TEXT`, `scoring_mode TEXT CHECK ('direct_numeric','option_map','formula')`, `question_weight NUMERIC DEFAULT 1 CHECK >= 0`, `reverse_method TEXT CHECK ('none','boolean','range','lookup','formula') DEFAULT 'none'`, `reverse_config JSONB DEFAULT '{}'`, `is_enabled BOOLEAN DEFAULT TRUE`, `order_number INTEGER DEFAULT 0`, `config_jsonb JSONB DEFAULT '{}'`, `created_at TIMESTAMPTZ`.

FK связывают элемент со шкалой/профилем и вопросом одной версии. CHECK для `reverse_method='range'` требует `min` и `max` в JSON и `min <= max`. Уникальности `(score_scale_id, item_code)`, `(id, template_question_id)`.

### `surveys.survey_option_scores`
Баллы вариантов внутри конкретного элемента шкалы.

Колонки: `id UUID PK`, `score_scale_item_id UUID`, `template_question_id UUID`, `option_id UUID`, `numeric_value NUMERIC NOT NULL`, `config_jsonb JSONB DEFAULT '{}'`.

FK требуют, чтобы элемент шкалы и option относились к одному question. Уникальность `(score_scale_item_id, option_id)`.

### `surveys.survey_score_cutoffs`
Пороговые диапазоны и интерпретация.

Колонки: `id UUID PK`, `score_scale_id UUID`, `scoring_profile_id UUID`, `code TEXT`, `label TEXT`, `lower_bound NUMERIC nullable`, `upper_bound NUMERIC nullable`, `interpretation_text TEXT nullable`, `severity_code TEXT nullable`, `priority INTEGER DEFAULT 100`, `config_jsonb JSONB DEFAULT '{}'`.

FK на шкалу и профиль, CHECK `lower_bound <= upper_bound` если обе границы заданы, уникальность `(score_scale_id, code)`. Пересечения диапазонов/полнота cutoff должны валидироваться отдельными запросами и логикой приложения.

## 9. Назначения и расписания

### `surveys.survey_assignments`
Колонки: `id UUID PK`, `patient_id UUID FK users.users`, `survey_template_id UUID FK survey_templates`, `assigned_by_account_id UUID FK users.accounts nullable`, `version_policy TEXT CHECK ('pinned','latest_published') DEFAULT 'latest_published'`, `pinned_version_id UUID nullable`, `starts_at TIMESTAMPTZ nullable`, `ends_at TIMESTAMPTZ nullable`, `is_active BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMPTZ`.

Составной FK `(pinned_version_id, survey_template_id)` к версии этого шаблона. CHECK требует pinned_version_id при `pinned` и NULL при `latest_published`; конец не раньше начала.

### `surveys.survey_assignment_schedules`
Колонки: `id UUID PK`, `assignment_id UUID FK`, `frequency_type TEXT CHECK ('daily','weekdays','weekly','monthly','custom')`, `time_of_day TIME nullable`, `timezone_name TEXT DEFAULT 'UTC'`, `weekdays SMALLINT[] nullable`, `month_day SMALLINT nullable (1–31)`, `custom_config_jsonb JSONB DEFAULT '{}'`, `is_active BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMPTZ`.

Пока поддерживает только одно `time_of_day`; если JSON конструктора содержит несколько времён в день (`times: ['09:00','14:00','20:00']`), целевую схему нужно расширить дочерней таблицей времени расписания или массивом/JSON с валидатором. Дни недели ожидаются 1–7, а экспорт JSON может передавать 0–6; при импорте нужно преобразование.

## 10. Прохождения и ответы

### `surveys.survey_instances`
Колонки: `id UUID PK`, `user_id UUID FK users.users`, `template_id UUID FK survey_templates`, `template_version_id UUID`, `assignment_id UUID nullable FK survey_assignments`, `started_at TIMESTAMPTZ`, `completed_at TIMESTAMPTZ nullable`, `status TEXT CHECK ('active','partial','completed','abandoned')`, `historical_fidelity_status TEXT CHECK ('complete','partial','reconstructed','unknown')`, `questions_total INTEGER >= 0`, `questions_answered INTEGER >= 0`.

Составной FK `(template_version_id, template_id)` требует, чтобы версия относилась к данному шаблону. Уникальность `(id, template_version_id)`. CHECK проверяет время завершения и счётчики.

### `surveys.survey_instance_questions`
Снимок конкретного вопроса в прохождении.

Колонки: `id UUID PK`, `instance_id UUID`, `template_version_id UUID`, `template_question_id UUID`, `occurrence_number INTEGER > 0 DEFAULT 1`, `order_number INTEGER`, `question_text_snapshot TEXT`, `question_type_snapshot TEXT`, `question_config_snapshot JSONB DEFAULT '{}'`, `displayed_at TIMESTAMPTZ nullable`, `display_status TEXT CHECK ('shown','answered','skipped','not_reached','unknown')`, `created_at TIMESTAMPTZ`.

FK гарантируют принадлежность прохождения и вопроса к одной версии. Уникальности `(id, template_question_id)`, `(instance_id, template_question_id, occurrence_number)`.

### `surveys.answers`
Колонки: `id UUID PK`, `instance_question_id UUID`, `template_question_id UUID`, `answer_kind TEXT CHECK ('text','number','boolean','date','json','single_choice','multiple_choice')`, `value_text TEXT nullable`, `value_number NUMERIC nullable`, `value_boolean BOOLEAN nullable`, `value_date DATE nullable`, `value_jsonb JSONB nullable`, `answered_at TIMESTAMPTZ`.

FK `(instance_question_id, template_question_id)` к вопросу прохождения; уникальность `(id, template_question_id)`. CHECK требует поле значения, соответствующее типу ответа.

### `surveys.survey_answer_option_selections`
Выбранные опции для single/multiple choice: `answer_id UUID`, `template_question_id UUID`, `option_id UUID`, `order_number INTEGER DEFAULT 0`; PK `(answer_id, option_id)`, FK на ответ и вариант этого вопроса.

## 11. История подсчёта

### `surveys.survey_instance_score_runs`
Одна попытка расчёта результата.

Колонки: `id UUID PK`, `instance_id UUID`, `scoring_profile_id UUID`, `template_version_id UUID`, `engine_version TEXT NOT NULL`, `status TEXT CHECK ('queued','completed','failed')`, `input_digest TEXT nullable`, `started_at TIMESTAMPTZ`, `completed_at TIMESTAMPTZ nullable`, `error_jsonb JSONB nullable`, `created_at TIMESTAMPTZ`.

FK на прохождение и профиль расчёта той же версии; уникальность `(id, scoring_profile_id)`; CHECK для времени завершения.

### `surveys.survey_instance_score_values`
Значения шкал для определённого запуска расчёта.

Колонки: `id UUID PK`, `score_run_id UUID`, `scoring_profile_id UUID`, `score_scale_id UUID`, `numeric_value NUMERIC nullable`, `interpretation_code TEXT nullable`, `interpretation_snapshot JSONB DEFAULT '{}'`, `created_at TIMESTAMPTZ`.

FK требуют тот же профиль у запуска и шкалы; уникальность `(score_run_id, score_scale_id)`.

## 12. Схема `helper`

### `helper.conversations`
Колонки: `id UUID PK`, `patient_id UUID FK users.users`, `title TEXT nullable`, `created_at TIMESTAMPTZ`, `closed_at TIMESTAMPTZ nullable`, `is_legacy BOOLEAN DEFAULT FALSE`.

### `helper.messages`
Колонки: `id UUID PK`, `conversation_id UUID FK helper.conversations`, `user_id UUID FK users.users`, `text TEXT NOT NULL`, `sender TEXT CHECK ('USER','ASSISTANT')`, `time_creation TIMESTAMPTZ`.

## 13. Индексы из части 11

- `idx_survey_templates_creator` — `survey_templates(created_by_account_id)`.
- `idx_template_versions_template` — `survey_template_versions(survey_template_id, version_number DESC)`.
- `idx_sections_version_order` — `survey_sections(template_version_id, order_number)`.
- `idx_template_questions_version_order` — `survey_template_questions(template_version_id, section_id, order_number)`.
- `idx_flow_nodes_version` — `survey_flow_nodes(template_version_id, node_type)`.
- `idx_options_question_order` — `survey_question_options(template_question_id, order_number)`.
- `idx_transitions_from_node` — `survey_transitions(template_version_id, from_node_id, priority)`.
- `idx_visibility_target` — `survey_visibility_rules(template_version_id, target_node_id, priority)`.
- `idx_assignments_patient_active` — `survey_assignments(patient_id, is_active)`.
- `idx_instances_user_date` — `survey_instances(user_id, started_at DESC)`.
- `idx_instance_questions_instance_order` — `survey_instance_questions(instance_id, order_number)`.
- `idx_answers_instance_question_time` — `answers(instance_question_id, answered_at DESC)`.
- `idx_score_runs_instance_time` — `survey_instance_score_runs(instance_id, started_at DESC)`.
- `idx_score_values_run` — `survey_instance_score_values(score_run_id)`.
- `idx_helper_messages_user_time` — `helper.messages(user_id, time_creation DESC)`.
- `idx_helper_messages_conversation_time` — `helper.messages(conversation_id, time_creation)`.

## 14. Проверка реального экспорта конструктора

Прикреплён JSON `Проверка JSON и БД.json`, экспорт от 2026-10-17, заголовок `Проверка JSON и БД`, survey ID `mvc8l3700nr4n`.

По факту JSON содержит:

- 3 раздела;
- 9 вопросов, с числовыми IDs 1–9;
- 12 правил перехода;
- включённый подсчёт, формула `sum`;
- одну шкалу `Новая субшкала`, `questionIds` содержит ID всех 9 вопросов в порядке `[1,3,5,7,9,2,4,6,8]`, вес `1`;
- один cutoff-заполнитель с пустыми `min` и `max`;
- массив расписания `times` с тремя временами `09:00`, `14:00`, `20:00`;
- изображение Base64 в поле `image` вопроса 9.

Типы в JSON: `scale`, `text`, `multiple`, `single`, `likert`, `number`, `yesno`. Словарь SQL пока включает `choice`, `yes_no`, `scale`, `text`, `multiple_choice`, `number`, `date`, `matrix`, `ranking`; типа `likert` нет. Нужен явный map типов: `single` → `choice`, `multiple` → `multiple_choice`, `yesno` → `yes_no`; `likert` добавить или осознанно конвертировать в поддерживаемый тип, не теряя min/max/labels.

Обнаруженные вопросы в JSON:
- `meta.source = RUS-AUDIT`, но `meta.methodology.code = MoCA`, то есть источник и методика противоречат друг другу.
- `meta.access = link`, но SQL `access_level` допускает только `all`, `assigned`, `private`; ссылочный доступ требует отдельного проектного решения.
- Вопрос 2 имеет `type=text`, но инструкция просит числовую оценку 0–5; `numberMin/numberMax` пусты.
- Вопрос 3 (`multiple`) имеет варианты `1`,`2`,`3`, `allowCustomOption=true`; `optionWeights` нулевые.
- Вопрос 4 (`single`) имеет варианты `2`,`3`,`4`,`0`,`1`; веса все нулевые.
- Вопрос 5 (`likert`) имеет пустые `options`, хотя диапазон 1–5 и нижняя/верхняя подписи заданы.
- Вопрос 6 (`number`) имеет пустые границы, хотя инструкция говорит об оценке 0–5.
- Вопросы 7 и 8 (`yesno`) имеют пустые placeholders в `options`; вопрос 7 `scoreWeight=0`.
- Вопрос 9 (`number`) просит о факте травмы, но имеет пустые числовые границы; в `image` лежит Base64 data URI.
- Большинство optionWeights нулевые; это не полноценный ключ медицинского подсчёта.
- Cutoff содержит пустые строковые границы; его нельзя как числовой cutoff импортировать.
- `activeFrom/activeUntil`: 2026-10-01 — 2026-10-02, срок закончился к дате экспортного анализа 2026-10-17.
- Правила переходов содержат несколько дублирующих `generatedSectionSequence` пар: 3/8, 4/9, 5/11 (у 5 есть `answer = "1"`, а 11 синтетическое правило), 6/12. Одно правило противоречиво: `answer = "1"`, `optionIndex=null`, `isFromTop=true`. Требует выбора intended behavior, нельзя молча нормализовать.
- JSON ID строка/числа, SQL PK UUID. Нужен mapping/таблица связей исходных и новых ID, не прямое преобразование числа в UUID.

Предварительная проверка JSON показала: 9 уникальных question IDs, 3 уникальных section IDs; все section references валидны; все правила ссылаются на существующие questions; ID в шкале существуют и уникальны. Это проверка структуры JSON, не проверки фактической БД.

## 15. Важные текущие пробелы и решения перед интеграцией

1. Нужно получить реальный `pg_dump --schema-only` или результаты `information_schema` и подтвердить, что 11 SQL-частей успешно выполнены. Сейчас фактический DDL сервера не представлен.
2. Конструктор v122 экспортирует JSON и сохраняет опросы в браузерный `localStorage`; серверного подключения к PostgreSQL в изученной сборке не было. Нужен API и импортёр/сохранение через API.
3. Нужно реализовать импорт из JSON: UUID mapping; типы question; варианты; разделы/узлы; transitions; visibility; scoring; изображение-файлы; расписание.
4. Не импортировать пустые options как реальные опции и не превращать все нулевые веса в валидные clinical scores.
5. Не смешивать RUS-AUDIT и MoCA; JSON пока тестовый, не клиническая версия.
6. У таблицы расписания есть только один `time_of_day`, но export JSON содержит `times[]` с тремя значениями. Нужна дополнительная таблица времён расписания или согласованное поле JSONB.
7. В таблице вложений/медиа текущей целевой схемы нет. Base64 image нужно вынести в object storage/file store, а в БД хранить metadata + storage key/URL/hash.
8. Нужны проверки FK, уникальностей, правильности отношений variant-option-question, version ownership, вложенных графов, отсутствия неоднозначных transitions и валидности cutoff ranges.
9. Наличие методики в каталоге не доказывает клиническую валидность. Формулировки, лицензия, алгоритмы и пороги должны быть сверены с официальным источником.

## 16. Какие файлы были подготовлены ранее

- `HealthDiary_DB_Full_Reset_Parts_v1.zip` — 11 частей сброса и пересоздания структуры; первая часть удаляет схемы `users`, `surveys`, `helper` через `CASCADE`.
- `HealthDiary_DB_Check_v1.zip` — SQL-проверки: таблицы, колонки, constraints/indexes, definitions, scoring, assignments/answers/helper.
- `HealthDiary_RUS_AUDIT_Constructor_to_DB_Guide.docx` и `.md` — инструкция, как создать тестовый опрос в конструкторе, получить JSON и сверять его с БД.
- `Проверка JSON и БД.json` — пользовательский JSON для сверки.

## 17. Инструкция для продолжения в новом чате

Сначала попросить пользователя прислать результат `01_DATABASE_AND_TABLES.sql` и при необходимости `02_REQUIRED_COLUMNS.sql` из `HealthDiary_DB_Check_v1.zip` или получить фактическую схему через `pg_dump --schema-only`. Только после подтверждения реальных таблиц составлять migration/import SQL. Затем исправить несоответствия тестового JSON и создать детальное mapping JSON → PostgreSQL. Не утверждать, что JSON уже сохранён в БД; без API он экспортирован из браузерного конструктора и ещё не записан на сервер.
