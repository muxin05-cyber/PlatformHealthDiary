# Анализ: описанная БД HealthDiary против конструктора v136

Дата: 21 октября 2026 г. Основание: `HealthDiary_DB_Current_State_Handoff.md` (сводка от 21.10.2026) и код в `HealthDiary_Constructor/` (HEAD `d36e991`, v136).

## 0. Что проверено и что нет

**Проверено по коду (выполнялось):** формат экспорта, состав `meta`/`sections`/`questions`/`rules`, конфигурация подсчёта, модель методики, расписание, доступы, типы вопросов, значения словарей. Все утверждения ниже со ссылками на файлы и строки.

**Не проверено (нельзя утверждать):**
- реальный DDL на сервере — его нет ни в репозитории, ни в сводке; 11 SQL-частей (`HealthDiary_DB_Full_Reset_Parts_v1.zip`) в рабочей папке отсутствуют, есть только их текстовое описание в §3–§13 сводки;
- что SQL вообще выполнялся без ошибок;
- поведение в браузере и клиническая корректность — не запускалось.

Поэтому ниже «БД» = **описанная в сводке целевая схема**, а не подтверждённое состояние сервера. Это ограничение само по себе остаётся пунктом №1 из §15 сводки.

## 1. Вердикт коротко

1. **Схема в целом совпадает с моделью конструктора по смыслу**, но **не по фактическому составу полей**: она спроектирована под JSON от 2026-10-17 и не учитывает изменения v123–v136, а также несколько полей, которые были в модели уже тогда (`optionVisibility`, `required`, `instruction`, `normalization`).
2. **Импорт в текущем виде не пройдёт** на четырёх точках: `access`, `category`, `missingPolicy`, `frequency/weekdays` — значения конструктора не входят в CHECK/FK-словари БД.
3. **Главная проблема архитектуры (не только рассинхрон):** БД описана как строгая нормализованная форма для изменчивой системы без слоя сохранения исходного определения. Конструктор по проектному соглашению обязан сохранять неизвестные поля без потерь (`CONTEXT.md:153`, `CONTEXT.md:214`), а в схеме нет ни одного места, куда они попадут. Любое новое поле конструктора будет молча теряться при импорте/экспорте.
4. **Адаптивность сейчас низкая:** не менее 20 словарей закрыты `CHECK`; новое значение типа вопроса, режима расписания, политики пропусков или права на методику требует миграции DDL, а не данных.

## 2. Версионная сверка handoff ↔ код

| Утверждение в сводке | Факт в коде | Итог |
|---|---|---|
| «Конструктор v122» (§15.2) | HEAD = v136, `CHANGELOG.md:3`; между ними v123–v136 | **устарело**; `CONTEXT.md` тоже отстал (описывает v126, история до v129) |
| Обёртка экспорта `format/formatVersion: 1` | `app-state-dashboard.js:113-118` — не менялась | актуально |
| `meta.access` = `link` не поддержан | `create.html`: `all`, `organization`, `link`, `groups` | подтверждено; **в CHECK БД нет и `organization`/`groups`** |
| `meta.activeFrom/activeUntil` = 2026-10-01…02, срок истёк | v132: поля **удалены из экрана создания** (`CHANGELOG.md:36`) | **устарело**: новые экспорты этих полей не содержат |
| `schedule.times = ['09:00','14:00','20:00']` — «если встретится» | `builder-question-media-preview.js:315-393`: режим `times` — первоклассный, минимум два времени, хранится как `schedule.times[]`, `mode:'times'` | подтверждено и усилено: это штатный режим, а не редкий случай |
| Дни недели 0–6 против 1–7 в SQL | `create.html:83`: `data-day="0"` = Пн … `"6"` = Вс | подтверждено; мапа **0→1 … 6→7 (Пн-первый)**, не путать с JS `getDay()` (Вс=0) |
| Типы: `scale,text,multiple,single,likert,number,yesno` | `scoring-engine.js:131,137,225` | подтверждено |
| `likert` нет в реестре типов | реестр §4 сводки | подтверждено |
| Нулевые `optionWeights`, пустые `options` у likert/yesno | `scoring-engine.js:177-185`, `builder-question-settings.js:12-24` | подтверждено |
| Base64 в `image` | `builder-question-media-preview.js:55-62,143-148` | подтверждено; в схеме нет таблицы медиа |
| Правила: `answer`, `optionIndex`, `isFromTop`, `kind` | `CONTEXT.md:216-239`, `builder-section-frame.js:212-214` | подтверждено |

**Чего в сводке нет вообще, а в коде есть:**

| Поле | Где | Почему важно |
|---|---|---|
| `optionVisibility[i] = {questionId, operator, value}` | `builder-advanced-functions.js:25-70`, `builder-option-settings-dialog.js:75-80` | условный показ **варианта ответа**; в БД правила видимости есть только для узлов → функция не представима |
| `required` | `builder-question-settings.js:205-208` | обязательность вопроса нет ни в одной таблице |
| `instruction` (вопрос) | `builder-question-settings.js:209-212` | нет колонки |
| `scoring.normalization {enabled, rawMin, rawMax, targetMin, targetMax}` | `builder-option-settings-dialog.js:14-17` | нормировки нет в схеме вообще |
| `formulaMode: 'weightedMean'` | v134, `CHANGELOG.md:19` | пятого режима нет в маппинге |
| `scalePresentation/scaleStep/scaleLowLabel/scaleHighLabel` | `builder-medical-methodology.js:93-106` | представление шкалы (VAS) |
| `numberStep`, `numberUnit` | `builder-question-settings.js:32-33` | параметры числового ответа |
| `imageUploadEnabled`, `nextQuestionId` | `builder-question-media-preview.js:213`, `app-state-dashboard.js:44` | служебные |
| `optionHidden[]`, `optionReverse[]` | `builder-question-settings.js:17` | скрытие варианта и reverse **варианта** (не шкалы) |
| Синтетические рёбра `sectionGroupId/generatedSectionSequence` | `builder-connection-routing.js:620-630` | в БД нет признака «сгенерировано», реимпорт их удвоит |
| `meta.instruction`, `meta.tags`, `meta.status`, `meta.type` | `app-creation-flow.js:224-244`, `app-builder-core.js:372` | часть не имеет места в схеме |

## 3. Карта соответствия по сущностям

Обозначения: ✅ есть и совпадает; ⚠️ есть, но нужен маппинг/доработка; ❌ в схеме нет.

### 3.1 Опрос (`meta`)

| Конструктор | БД (по сводке) | |
|---|---|---|
| `id` (строка `uid()`) | `survey_templates.id` UUID | ⚠️ нужна таблица `id_map`, в схеме её нет |
| `title`, `description` | `survey_templates` + `survey_template_versions` | ✅ (две копии — нормально: шаблон и редакция) |
| `instruction` | — | ❌ |
| `category` = «Неврология»/«Кардиология»/«Психология»/свободный ввод | `category_code` FK → `neuro, cardio, psycho, other` | ❌ **блокер**: значения — русские подписи, и поле свободное |
| `type` = «Ежедневно»/«Еженедельно» (подпись расписания) | — | ❌ и не нужно: производное от `schedule.mode` |
| `author`, `source` | `methodology.publisher_or_author`, `official_url`, `version.official_source_url` | ⚠️ частично; дублирует `methodology.source` |
| `language` (`ru,en,es,de,other`) | `version.language_code` | ⚠️ `other` не ISO-код |
| `tags[]` | у шаблона нет (есть только `questions.tags`) | ❌ |
| `icon` (`leaf,heart,pulse,check,star,sun`) | `survey_templates.icon` | ✅ |
| `access` (`all,organization,link,groups`) | `access_level CHECK ('all','assigned','private')` | ❌ **блокер** |
| `assignment` (`all,new_patients,existing_patients,followup,manual`) | — (`survey_assignments` — это назначение пациенту) | ❌ политика аудитории не представима |
| `schedule` | `survey_assignment_schedules` | ❌ см. 3.6 |
| `nextQuestionId` | — | ❌ служебное, только в payload |
| `status` (`draft`/`active`) | `versions.status ('draft','published',…)` | ✅ (`active`→`published`) |
| `updatedAt` = «Только что» | `updated_at` | ⚠️ значение не дата, брать серверное время |

### 3.2 Раздел

`id`, `title`, `description` → `survey_sections` ✅. `collapsed` → `config_jsonb` ✅. `order_number` — из порядка массива ✅.
`flow_node_id` — обязателен по замыслу, но в конструкторе узлов нет: импортёр должен создавать узел на каждый раздел и вопрос. Это скрытая работа, в сводке не оценённая.

### 3.3 Вопрос

| Конструктор | БД | |
|---|---|---|
| `id` (int, ссылка из `Q1`, субшкал, правил) | UUID + `question_code` | ⚠️ **критично**: `question_code` должен сохранять `Q<id>`, иначе формулы `Q1 + Q2*0.5` перестанут разрешаться |
| `sectionId` | `section_id` | ✅ |
| `text` | `question_text_snapshot` | ✅ |
| `type` | `question_type_code` FK реестра | ❌ коды не совпадают (`single/multiple/yesno/likert` против `choice/multiple_choice/yes_no/…`) |
| `options[]` (массив строк, может быть пустым/с `''`) | `survey_question_options` (label NOT NULL) | ⚠️ пустые строки не вставить; решение «не импортировать пустые» верное, но тогда вопрос остаётся без вариантов |
| `optionWeights[]` (`''`, `0`, число) | `survey_option_scores.numeric_value NOT NULL` | ❌ **потеря семантики**: БД не отличит «не задано» от `0`, а движок на этом различии строит ошибки (`scoring-engine.js:112-123,177-185`) |
| `optionReverse[]` | — (`reverse_method` живёт на элементе шкалы) | ❌ reverse варианта не представим: это `min+max−weight` **внутри** вопроса (`scoring-engine.js:114-117`) |
| `optionHidden[]` | — | ❌ (презентация, но влияет на предпросмотр) |
| `optionVisibility[]` | — | ❌ правило видимости варианта |
| `scaleMin/scaleMax` | — (`config_jsonb` только) | ❌ нет места для проверки диапазона ответа |
| `numberMin/Max/Step/Unit` | — | ❌ |
| `likertMin/Max`, `likertLowLabel/HighLabel` | — | ❌ |
| `scalePresentation/scaleStep/scaleLowLabel/scaleHighLabel` | — | ❌ |
| `required` | — | ❌ |
| `instruction` | — | ❌ |
| `image` (base64), `imageUploadEnabled` | — | ❌ нет таблицы медиа |
| `x`, `y` | — | ✅ правильно не хранить (геометрия вычисляется, `CONTEXT.md:180`) |
| `conditionLogic {type, operator, value, optionIndex}` | `survey_transitions.condition_jsonb` на двух рёбрах | ⚠️ предикат — свойство вопроса, а в БД дублируется в каждой ветке; риск рассинхрона |
| `scoreWeight` | `score_scale_items.question_weight` | ⚠️ только внутри шкалы |
| `scoringEnabled` | `score_scale_items.is_enabled` | ⚠️ то же |
| `reverseScore` | `score_scale_items.reverse_method='range'` | ⚠️ то же |

Системная проблема этого блока: **веса и флаги вопроса в конструкторе принадлежат вопросу, а в БД — элементу конкретной шкалы.** Если вопрос не входит ни в одну субшкалу, его баллы некуда записать; если входит в три — копия настроек в трёх строках.

### 3.4 Правила переходов

| Конструктор | БД | |
|---|---|---|
| `from`, `to` (id вопросов) | `from_node_id`, `to_node_id` | ✅ (через создание узлов) |
| `kind: normal/condition` | `trigger_type` (`always/option_selected/condition`) | ✅ |
| `answer` (текст варианта), `optionIndex` | `source_option_id` + `source_question_item_id` | ✅ по `optionIndex`, `answer` — только fallback: подписи меняются |
| `isFromTop` (общий выход) | — | ⚠️ нет колонки; смешивается с `trigger_type`/`priority` |
| `conditionBranch: true/false`, `conditionLabel` | `condition_jsonb` | ⚠️ нужна форма условия `{branch, op, value}`, в сводке не зафиксирована |
| `sectionGroupId`, `sectionSourceId`, `sectionTargetId`, `generatedSectionSequence` | — (переход в раздел = узел типа `section`) | ❌ **нет признака authored/generated**: реимпорт создаст дубли рёбер, а сводка (§14) уже описывает это как «дублирующие пары» |

### 3.5 Подсчёт

| Конструктор | БД | |
|---|---|---|
| `enabled: false` | — (`survey_scoring_profiles` без `is_enabled`) | ❌ «подсчёт выключен» не представим |
| `formulaMode: sum/weighted/mean/weightedMean/custom` | `survey_score_scales.aggregation_method` | ❌ у профиля нет режима; `weightedMean` нет в CHECK |
| `formula: "Q1 + Q2*0.5"` | `formula_jsonb` | ⚠️ не определено, на что ссылаются Q-коды; UUID их сломает |
| `missingPolicy: ignore/zero/requireAll` | `CHECK ('require_all','ignore','zero')` | ❌ **блокер**: `requireAll` ≠ `require_all` |
| `normalization {enabled, rawMin, rawMax, targetMin, targetMax}` | — | ❌ |
| `scales[].weight` | — | ❌ вес субшкалы (`score = raw*weight`, `scoring-engine.js:300`) негде хранить |
| `scales[].normalization`, `scales[].cutoffs` | `cutoffs.score_scale_id` ✅, нормализации нет | ⚠️ |
| `scales[].questionIds[]` | `score_scale_items` | ✅ |
| `cutoffs[] {min,max,label,text}` | `survey_score_cutoffs` (`lower/upper` nullable) | ✅ (пустые `min/max` = NULL — корректно) |

### 3.6 Методика, расписание, доступы

| Конструктор | БД | |
|---|---|---|
| `methodology.code/name/version/language/source` | методика + версия | ✅ |
| `purpose`, `completionMode`, `expectedItems`, `suggestedScoreMethod`, `suggestedDomains` | — | ❌ |
| `rightsStatus: unchecked/permitted/permission-needed/public-domain` | `not_checked/permitted/restricted/public_domain/unknown` | ❌ значения не совпадают |
| `schedule.mode: daily/weekly/monthly/times/custom` | `frequency_type: daily/weekdays/weekly/monthly/custom` | ❌ нет `times`, нет `mode` вообще как колонки |
| `schedule.times[]` | одна колонка `time_of_day` | ❌ |
| `schedule.days[0..6]` | `weekdays SMALLINT[]` (1–7) | ⚠️ конверсия |
| `schedule.custom` (текст) | `custom_config_jsonb` | ⚠️ |
| `schedule.activeFrom/Until` | `starts_at/ends_at` | ⚠️ поля больше не создаются (v132) |
| `schedule.assignment` | — | ❌ |

### 3.7 Прохождения и ответы

В конструкторе аналога нет: предпросмотр не сохраняет ответы. Поэтому таблицы `survey_instances`, `answers`, `score_runs` — это чистый backend-дизайн, сверять не с чем. Замечания к ним — в §5.

## 4. Проблемы по приоритетам

### P0 — импорт не пройдёт как есть

1. `access_level` CHECK не содержит `organization`, `groups` и вообще не содержит `link`.
2. `category_code` FK требует `neuro/cardio/…`, конструктор отдаёт «Неврология» либо произвольный текст.
3. `missingPolicy`: `requireAll` против `require_all`.
4. Типы вопросов: `likert` отсутствует в реестре; `single/multiple/yesno` требуют перевода.
5. `schedule.mode='times'` и массив `times[]` не входят в `frequency_type` и не помещаются в одну колонку `time_of_day`.

### P1 — потеря данных (тихая, опаснее падений)

6. **Нет места для неизвестных полей.** Прямое противоречие соглашению проекта (`CONTEXT.md:153,214`) и хрупкость: любое следующее поле UI исчезнет при round-trip.
7. **Веса вариантов `NOT NULL`** уничтожают различие «не настроено» / «0 баллов», а движок на нём держит валидацию публикации (`CHANGELOG.md:16`, `scoring-engine.js:177-185`).
8. **`optionVisibility`, `optionHidden`, `optionReverse`, `required`, `instruction`, `normalization`, `scales[].weight`** не представимы вовсе.
9. **Медиа нет**: Base64 в `questions.config_jsonb` — тупик (размер, бэкапы, кеширование).
10. **Синтетические рёбра не помечены**: `generatedSectionSequence` — вычисляемая структура, её нельзя импортировать как authored.

### P2 — схема как интеграционный контракт

11. **Нет идемпотентности импорта**: нет ни источника, ни карты исходных ID, ни хеша определения. Повторный экспорт создаст дубликаты версий, субшкал, порогов.
12. **21 закрытый словарь CHECK** (`access_level`, `status`×3, `trigger_type`, `effect`, `missing_policy`×2, `scale_type`, `aggregation_method`, `scoring_mode`, `reverse_method`, `answer_kind`, `display_status`, `historical_fidelity_status`, `frequency_type`, `sender`, `role_code`…). Каждое новое значение — миграция.
13. **`survey_flow_nodes` + `flow_node_id` 1:1 с вопросами/разделами** — лишняя сущность и второй источник истины; циклы всё равно не ловятся.
14. **`survey_question_options`**: три способа хранить одно значение (`stored_value`, `value_jsonb`, `value` в конфиге) без правила, какой главный.
15. **Нет инвариантов**: «опубликованная версия неизменяема», «один draft на шаблон» не выражены (нужен partial unique index + trigger).
16. **`answers` не денормализует `instance_id`** — аналитика по прохождению идёт через join; агрегаты по `(template_version_id, question)` без индексов.
17. **`survey_option_scores` привязан к элементу шкалы**, а не к паре (версия, вопрос) — отсюда п.7 и дубли весов.
18. **`helper.messages.user_id` дублирует `conversation.patient_id`** — потенциальное расхождение.
19. **Нет аудита**: кто и когда изменил конфигурацию подсчёта или пороги. Для медицинских порогов это не гигиена, а требование.

### P3 — гигиена самой сводки

20. Дата/версия: «v122» и JSON от 17.10, при HEAD v136; `CONTEXT.md` тоже отстал (v126/v129 против v136) — отсюда риск, что следующий чат снова будет проектировать под старую модель.
21. Утверждения «SQL выполнен» нигде не подтверждены; проверка сервера остаётся задачей №1.
22. `activeFrom/activeUntil` и «истёкший срок» описаны как проблема, хотя поля уже удалены из UI (v132). Надо переписать этот пункт.
23. §14 перечисляет проблемы **контента** (RUS-AUDIT против MoCA, текст вместо числа, нулевые веса) вперемешку с проблемами **схемы**. Контент — это качество тестового JSON, а не свойство БД; при смешении легко «починить» схему под случайный тестовый файл.

## 5. Как сделать БД адаптивной (основная рекомендация)

Ключевая мысль: конструктор — **изменчивый редактор определения**, а БД описана как жёсткая проекция одного среза формы. Разделите два слоя.

### 5.1 Двухслойная модель: payload + проекции

```sql
ALTER TABLE surveys.survey_template_versions
  ADD COLUMN definition            JSONB  NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN definition_schema     INTEGER NOT NULL DEFAULT 1,
  ADD COLUMN definition_digest     TEXT,
  ADD COLUMN source_format         TEXT,          -- 'healthdiary-survey'
  ADD COLUMN source_format_version INTEGER,       -- 1
  ADD COLUMN normalized_at         TIMESTAMPTZ;
```

- `definition` = объект `survey` из экспорта **как есть** (`meta`, `sections`, `questions`, `rules`), без потерь.
- Нормализованные таблицы становятся **проекциями** для запросов, скоринга и аналитики; их наполняет импортёр, а не человек.
- Новая настройка UI → сначала появляется в payload. Нужна в SQL-запросах/аналитике → добавляется колонка/таблица и бэкфилл. **Обратной зависимости нет.**
- `definition_schema` — версия JSON-схемы payload. Миграции внутри JSON делает код, а не DDL.

Это единственный способ одновременно выполнить «не терять неизвестные поля» и «иметь строгие FK для результатов».

### 5.2 Открытые словари вместо закрытых CHECK

Правило: если значение приходит из UI-списка, который может расшириться, — это **строка + справочник**, а не CHECK.

```sql
CREATE TABLE surveys.access_levels (code TEXT PRIMARY KEY, display_name TEXT, is_active BOOLEAN DEFAULT TRUE);
-- 'all','organization','link','groups'
INSERT INTO surveys.access_levels(code, display_name) VALUES
  ('all','Для всех'), ('organization','Моя организация'),
  ('link','По ссылке'), ('groups','Выбранные группы');

ALTER TABLE surveys.survey_templates
  DROP CONSTRAINT survey_templates_access_level_check;
ALTER TABLE surveys.survey_templates
  ADD CONSTRAINT survey_templates_access_level_fk FOREIGN KEY (access_level)
  REFERENCES surveys.access_levels(code) ON UPDATE CASCADE;
```

Так же — `question_type_registry` (уже есть, надо добавить `likert`, `number`, `single`, `multiple`, `yesno` либо колонку `aliases TEXT[]`), `missing_policy` (`require_all|ignore|zero` + колонка `ui_code` = `requireAll`), `rights_status`, `frequency_type` (+`times`), `assignment_policy`.

### 5.3 Каналы «неизвестное» на уровне строк

```sql
ALTER TABLE surveys.survey_template_questions
  ADD COLUMN is_required BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN instruction TEXT,
  ADD COLUMN extra JSONB NOT NULL DEFAULT '{}'::jsonb,   -- всё, что не разложено
  ADD COLUMN display_config JSONB NOT NULL DEFAULT '{}'::jsonb; -- scalePresentation, labels, step, numberUnit, x/y, collapsed

ALTER TABLE surveys.survey_question_options
  ADD COLUMN is_hidden BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN visibility_rule JSONB,          -- {question_code,operator,value} или null
  ADD COLUMN extra JSONB NOT NULL DEFAULT '{}'::jsonb;
```

Принцип разделения: `extra` — семантика, ещё не разложенная; `display_config` — презентация (в БД нужна только для round-trip, аналитикой не используется).

### 5.4 Настройка баллов — на уровне вопроса версии, а не элемента шкалы

```sql
CREATE TABLE surveys.survey_question_scoring (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  template_version_id UUID NOT NULL,
  template_question_id UUID NOT NULL,
  question_weight NUMERIC NOT NULL DEFAULT 1 CHECK (question_weight >= 0),
  is_enabled      BOOLEAN NOT NULL DEFAULT TRUE,
  reverse_mode    TEXT    NOT NULL DEFAULT 'none',   -- none | range | per_option
  scoring_mode    TEXT    NOT NULL DEFAULT 'direct_numeric',
  config_jsonb    JSONB   NOT NULL DEFAULT '{}'::jsonb,
  UNIQUE (template_version_id, template_question_id),
  FOREIGN KEY (template_question_id, template_version_id)
    REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE CASCADE
);

-- веса вариантов: NULL = «не задано», а не 0
ALTER TABLE surveys.survey_option_scores
  ALTER COLUMN numeric_value DROP NOT NULL;
```

`NULL` возвращает различие, на котором держится валидация публикации.

### 5.5 Расписание — дочерняя таблица времени и открытый режим

```sql
CREATE TABLE surveys.survey_schedule_times (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  schedule_id UUID NOT NULL REFERENCES surveys.survey_assignment_schedules(id) ON DELETE CASCADE,
  time_of_day TIME NOT NULL,
  order_number INTEGER NOT NULL DEFAULT 0,
  UNIQUE (schedule_id, time_of_day)
);
-- mode: daily|weekly|monthly|times|custom  (строкой + справочник)
-- weekdays: 1–7 ISO; конверсия only в импортёре/экспортёре (0→1 … 6→7)
```

### 5.6 Импорт: происхождение и идемпотентность

```sql
CREATE TABLE surveys.import_sources (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  kind TEXT NOT NULL,                       -- 'constructor-json'
  source_ref TEXT NOT NULL,                 -- survey.id из JSON
  format TEXT NOT NULL,
  format_version INTEGER NOT NULL,
  digest TEXT NOT NULL,                     -- sha256 канонического JSON
  payload JSONB NOT NULL,
  imported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (kind, source_ref, digest)
);

CREATE TABLE surveys.id_map (
  import_source_id UUID NOT NULL REFERENCES surveys.import_sources(id) ON DELETE CASCADE,
  entity TEXT NOT NULL,                     -- 'question','section','rule','scale','cutoff'
  source_ref TEXT NOT NULL,                 -- '3', 'q3', 'scale:v110_x'
  target_id UUID NOT NULL,
  PRIMARY KEY (import_source_id, entity, source_ref)
);
```

Без этого нельзя ни повторно импортировать, ни обновить версию, ни понять, откуда взялся вопрос. В сводке (§15.3) маппинг упомянут как задача — но для него нет таблиц.

### 5.7 Версии, неизменяемость, аудит

```sql
CREATE UNIQUE INDEX one_open_draft_per_template
  ON surveys.survey_template_versions (survey_template_id)
  WHERE status = 'draft';

CREATE TABLE surveys.definition_changes (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  survey_template_version_id UUID NOT NULL,
  entity_kind TEXT NOT NULL, entity_id UUID,
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  changed_by UUID REFERENCES users.accounts(id),
  operation TEXT NOT NULL,                  -- insert|update|delete|publish|import
  diff JSONB NOT NULL DEFAULT '{}'::jsonb
);
```

Триггер на `survey_template_versions` (запрет UPDATE полей `definition` при `status='published'`) закрывает заявленный в §5 инвариант, который сейчас только декларирован.

### 5.8 Медиа

```sql
CREATE TABLE surveys.media_assets (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_kind TEXT NOT NULL,                 -- 'template_question','template','methodology_version'
  owner_id UUID NOT NULL,
  mime_type TEXT NOT NULL,
  byte_size BIGINT NOT NULL,
  sha256 TEXT NOT NULL,
  storage_key TEXT NOT NULL,                -- путь в файловом хранилище, не Base64
  alt_text TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (sha256)
);
```

### 5.9 Формулы: ссылки по `question_code`

`question_code` должен сохранять исходный `Q<id>` (`Q1`,`Q2`,…) и быть уникальным внутри версии — он уже `UNIQUE (template_version_id, question_code)`. Формулу храните как `formula_text` + развёрнутые ссылки в отдельной таблице, чтобы переименование/удаление вопроса ловилось на уровне БД, а не в момент расчёта:

```sql
CREATE TABLE surveys.survey_formula_refs (
  owner_kind TEXT NOT NULL,                 -- 'profile','scale','scale_item','cutoff'
  owner_id UUID NOT NULL,
  question_code TEXT NOT NULL,
  template_question_id UUID NOT NULL,
  PRIMARY KEY (owner_kind, owner_id, question_code)
);
```

## 6. Порядок действий, который я рекомендую

1. **Сначала подтвердить сервер**: `pg_dump --schema-only` (или выгрузка `information_schema.columns` + `pg_constraint`) и сравнить с §3–§13 сводки. Пока этого нет, любые DDL-правки — вслепую.
2. **Ввести payload-слой** (§5.1) — он один снимает ~70% проблем «новое поле UI теряется».
3. **Импортёр + `import_sources`/`id_map`** (§5.6) и таблица соответствия типов/словарей.
4. **Открыть словари** (§5.2): `access`, `category`, `question_type`, `missing_policy`, `rights_status`, `frequency`.
5. **Вынести настройку баллов на уровень вопроса** (§5.4) и снять `NOT NULL` с веса варианта.
6. **Расписание**: `times` + справочник режимов (§5.5).
7. **Медиа** и **аудит** (§5.7–5.8).
8. Только после этого — тестовый импорт JSON и сверка; клиническую корректность не заявлять (наличие методики в каталоге её не доказывает).

## 7. Проверочные запросы к серверу (когда будет доступ)

```sql
-- Существуют ли заявленные таблицы
SELECT table_schema, table_name FROM information_schema.tables
WHERE table_schema IN ('users','surveys','helper') ORDER BY 1,2;

-- Что реально стоит в словарях
SELECT conrelid::regclass AS table_name, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE contype = 'c' AND connamespace::regnamespace::text IN ('users','surveys','helper')
ORDER BY 1;

-- Каскады и владение версией
SELECT conrelid::regclass, pg_get_constraintdef(oid)
FROM pg_constraint WHERE contype = 'f' ORDER BY 1;
```

## 8. Что требуется решить до проектирования импорта (вопросы, а не задачи)

1. **Тип-коды:** принимаем коды конструктора (`single/multiple/yesno/scale/text/number/likert`) как канонические в БД или держим перевод? Второй вариант дешевле по миграции фронтенда, но добавляет таблицу соответствий и риск дрейфа.
2. **`access` и `assignment`:** это политика публикации шаблона (колонка + справочник) или управление доступом на уровне API? Сейчас в схеме нет ни того, ни другого.
3. **`optionVisibility`:** переносим в общую модель видимости (объект = вариант ответа) или это свойство варианта в `visibility_rule`? Выбор определяет, будет ли `survey_visibility_rules` универсальным механизмом.
4. **Вес варианта `NULL` или `0`** для «не настроено»? Рекомендую `NULL`.
5. **Синтетические рёбра разделов:** хранить как данные с флагом `origin='generated'` или пересчитывать при загрузке и не хранить? Рекомендую второе + флаг, если всё же храните.
6. **Уровень payload:** вся версия целиком или и `meta` шаблона тоже (иконка, теги, доступ) — шаблон тоже меняется без новой редакции.
7. **`tags`, `instruction`, `author` на уровне шаблона** — добавляем колонки или живём в payload?

## 9. Статус: анализ и миграция

Анализ завершён; по нему написана миграция в `db/migrations/` (части 01–14 + `00_preflight.sql`, `zz_verify.sql`), карта решений — `db/README.md`. Файлы конструктора (HTML/CSS/JS) не менялись, `node tools/check-project.mjs` остаётся чистым.

Миграция аддитивная, кроме части 13 (`CHECK → справочники`): там старые ограничения снимаются. Определения снятых CHECK попадают в вывод `00_preflight.sql` — сохраните его до запуска.
