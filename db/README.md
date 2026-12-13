# HealthDiary · изменения БД: адаптивная модель

Миграция к целевой схеме из `HealthDiary_DB_Current_State_Handoff.md`, приведённая
в соответствие с конструктором v136. Один файл = одна часть ≤ 110 строк, как вы
просили для pgAdmin.

## Быстрый старт: пустая БД одной командой

**Схему с нуля поднимает снимок `db/schema_current.sql`** (полная схема после
миграций 16–41). Миграции — нет: `01`–`15` — исторические патчи, они
предполагают уже существующую базовую схему из
`HealthDiary_DB_Current_State_Handoff.md`, и на пустой базе `01_registry_core.sql`
падает на первой же строке — `psql:db/migrations/01_registry_core.sql:35:
ОШИБКА: схема "surveys" не существует` (exit 3). `16`–`41` — обновления уже
работающей базы.

Windows (PowerShell 5.1):

```powershell
.\db\bootstrap.ps1                                  # пустая база DB
.\db\bootstrap.ps1 -Database healthdiary_test       # тестовая база для integrationTest
.\db\bootstrap.ps1 -Database scratch -Force         # пересоздать непустую scratch
```

Если execution policy запрещает скрипты:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\db\bootstrap.ps1 -Database healthdiary_test
```

Linux / macOS:

```bash
./db/bootstrap.sh
./db/bootstrap.sh -d healthdiary_test
./db/bootstrap.sh -d scratch --force
```

Скрипт (`db/bootstrap.ps1`, `db/bootstrap.sh`):

1. находит `psql`/`createdb` и требует **клиент** psql 13+ (пересоздание базы
   идёт через `DROP DATABASE ... WITH (FORCE)`, это появилось в PostgreSQL 13;
   сервер при этом может быть любой версии 12+);
2. проверяет, что PostgreSQL доступен с указанными логином и паролем;
3. создаёт базу, если её нет;
4. если в базе уже есть таблицы и нет `-Force`/`--force` — **отказывается**
   работать и ничего не меняет;
5. применяет снимок (`psql -v ON_ERROR_STOP=1`, `PGCLIENTENCODING=UTF8`);
6. заполняет справочники из `db/reference_data.sql` (16 словарей, 89 строк,
   `ON CONFLICT DO NOTHING`);
7. проверяет те же ключевые объекты, что и `SchemaVerifier` при старте
   приложения (`users.accounts`, `users.credentials`, `users.sessions`,
   `surveys.survey_templates`, `surveys.survey_instances`,
   `surveys.media_assets`, `surveys.survey_access_codes`, `helper.messages`,
   `helper.kb_file_formats`, `helper.kb_documents`, `helper.kb_chunks`,
   колонки `users.accounts.email_hash`, `users.sessions.token_hash`,
   `surveys.answers.client_id`, `users.patient_profiles.updated_at`,
   `surveys.survey_templates.public_id`, `helper.kb_documents.survey_template_id`,
   `helper.kb_chunks.tsv`) и что
   справочники не пусты; падает со списком недостающего;
8. печатает счётчики объектов, строку подключения и путь к этому README.

Параметры: `-Database DB`, `-User postgres`, `-Password 12345` (по умолчанию —
`PGPASSWORD` из окружения, иначе `12345`), `-HostName localhost`, `-Port 5432`,
`-Force`. В `bootstrap.sh` — флаги `-d/-u/-h/-p/-f` и переменные `DB_NAME`,
`DB_USER`, `PGPASSWORD`.

`-Force`/`--force` — это **пересоздание**: непустая база удаляется
(`DROP DATABASE … WITH (FORCE)`) и создаётся заново, данные теряются. На уже
пустой базе `-Force` ничего не удаляет: снимок просто применяется. Служебные
`postgres`, `template0`, `template1` не пересоздаются никогда.

Итог — **рабочая пустая база**: схема + справочники, без демо-аккаунтов,
шаблонов и прохождений. Перенос локальных демо-данных — отдельная задача
(бэкап, см. ниже).

## Сид демо-аккаунтов: `seed-demo.ps1`

`db/seed-demo.ps1` идемпотентно создаёт пять локальных демо-учёток (источник —
`demo-users.txt`) и довыдаёт им роли. В отличие от
`bootstrap.ps1`, которому нужна только БД, сид требует **запущенный backend**:
аккаунты создаются через `POST /api/auth/register`, роли выдаются через psql
(`INSERT … ON CONFLICT DO NOTHING`).

| Учётка | Почта | Пароль | Роли |
|---|---|---|---|
| Врач (Иван Петров) | `ivan.petrov@healthdiary.local` | `IvanPetrov2026!` | `patient` (регистрацией) + `clinician`, `survey_architect`, `analytics_viewer` |
| Пациент 1 (Мухин Михаил) | `mihail.muhin@healthdiary.local` | `MuhinMihail2026!` | `patient` |
| Пациент 2 (Тест1) | `test1@healthdiary.local` | `Test1Pass2026!` | `patient` |
| Пациент 3 (Тест2) | `test2@healthdiary.local` | `Test2Pass2026!` | `patient` |
| Пациент 4 (Тест3) | `test3@healthdiary.local` | `Test3Pass2026!` | `patient` |

Запуск:

```powershell
# backend уже запущен (профиль dev), база healthdiary_test поднята
.\db\seed-demo.ps1 -Database healthdiary_test -ApiBase http://127.0.0.1:8097

# с подтверждением перед изменениями
.\db\seed-demo.ps1 -Database healthdiary_test -ApiBase http://127.0.0.1:8097 -Confirm
```

Параметры: `-Database` (`DB`), `-Host`/`-HostName` (`127.0.0.1`), `-Port`
(`5432`), `-DbUser` (`postgres`; пароль — `PGPASSWORD`, иначе `12345`),
`-ApiBase` (`http://127.0.0.1:8080`), `-Confirm`. Параметр называется
`-HostName` (как в `bootstrap.ps1`), потому что `$Host` — зарезервированная
переменная PowerShell; `-Host` работает как псевдоним.

**Идемпотентность.** Скрипт можно гонять сколько угодно раз: если почта уже
занята (логин успешен или регистрация вернула 409), аккаунт не создаётся
заново, а только довыдаются недостающие роли (`ON CONFLICT DO NOTHING`, PK
`users.account_roles` — `(account_id, role_code)`). Если почта занята *другим*
паролем — скрипт пропускает такую учётку с предупреждением и ничего не меняет.
`accountId` берётся прямо из ответа `register`/`login` (`AuthResponseDto`),
поэтому HMAC-поиск по `email_hash` не нужен.

**Про кириллицу.** Файл — UTF-8 с BOM, тело запроса уходит байтами UTF-8, а
после входа скрипт сверяет, что сервер вернул то же имя (иначе — предупреждение
о порче). См. `docs/testing-guide.md` и `tools/create-test-account.ps1`.

**Опросы сид не создаёт** (payload конструктора хрупко собирать скриптом) — они
заводятся вручную в конструкторе; об этом скрипт пишет в конце. Миграции 27/28
уже учтены в таблице миграций выше — сид их не дублирует.

## Справочники для пустой базы: `reference_data.sql`

Снимок схемы снят `pg_dump --schema-only`, поэтому сам по себе он даёт таблицы
без строк справочников, и создание опроса падало бы на внешнем ключе
`survey_templates_access_level_fk`. Поэтому `db/reference_data.sql` заполняет
все 16 словарей, которые есть в рабочей БД и нужны приложению, — **89 строк**:

| Справочник | Строк |
|---|---|
| `surveys.access_levels` | 8 (2 действующих: `public`, `closed`; 6 legacy с `is_legacy = true, is_active = false`) |
| `surveys.assignment_policies` | 5 |
| `surveys.schedule_modes` | 6 |
| `surveys.missing_policies` | 3 |
| `surveys.rights_statuses` | 5 |
| `surveys.formula_modes` | 9 |
| `surveys.reverse_modes` | 6 |
| `surveys.scoring_modes` | 4 |
| `surveys.question_type_registry` | 10 |
| `surveys.question_type_aliases` | 13 |
| `surveys.survey_categories` | 4 |
| `surveys.category_labels` | 3 |
| `surveys.respondent_kinds` | 3 |
| `surveys.edge_origins` | 2 |
| `surveys.media_owner_kinds` | 4 |
| `helper.kb_file_formats` | 4 (`pdf`, `docx`, `txt`, `md`; см. оговорку ниже) |

- Значения — копия рабочей базы: `pg_dump --data-only --inserts` + явные списки
  колонок, схема-квалифицированные имена, порядок «родители раньше детей»
  (`category_labels` → `survey_categories`, `question_type_aliases` →
  `question_type_registry`). Сиквенсов у справочников нет — ключи естественные.
- **Идемпотентность:** каждый `INSERT` — `ON CONFLICT DO NOTHING`, поэтому
  повторное применение файла (и повторный прогон bootstrap с `-Force`) ничего
  не меняет и не падает. Повторный запуск самого bootstrap на уже поднятой базе
  по-прежнему **отказывается** работать (это защита от случайной заливки в
  рабочую базу, а не ошибка сида): для обновления справочников применяйте файл
  напрямую.
- Применяется после схемы; bootstrap делает это сам. Вручную:
  `psql -v ON_ERROR_STOP=1 -f db/reference_data.sql`.
- **Не правьте значения в файле руками:** это копия, а не второй источник
  истины. Изменились справочники в рабочей БД — пересоберите файл тем же
  способом (`pg_dump --data-only --inserts` по 16 таблицам, `ON CONFLICT DO
  NOTHING`, порядок как выше) и проверьте, что `select count(*)` по словарям
  совпадают с живой базой.
- **Оговорка про `helper.kb_file_formats`:** этот блок — не из дампа, а копия
  четырёх строк из `db/migrations/26_kb_documents.sql` (натуральный ключ
  `extension`). Он нужен потому, что снимок создаёт таблицу пустой, а
  `KbDocumentService.requireFormat` без строк отвечает на любую загрузку
  `415`, и `GET /api/kb/formats` возвращает `[]`. `pg_dump` по 15 таблицам
  справочников `helper.*` не видит, поэтому после любого повторного снятия
  дампа этот блок нужно вернуть в файл руками.

Проверено на свежей базе: счётчики всех 16 справочников совпадают с рабочей
`DB` построчно (md5 агрегата), повторное применение файла — `exit 0`, а
создание и публикация опроса с `meta.access=assigned` проходят (`201`/`200`),
в каталоге опрос не появляется.


## Порядок запуска миграций (существующая база)

Выполнять **по номерам**, каждый файл целиком (внутри `BEGIN … COMMIT`).
Это относится к базе, где базовая схема уже есть: `01`–`15` — историческая
миграция с базовой схемы `HealthDiary_DB_Current_State_Handoff.md`, `16`–`23` —
доработки поверх неё. Пустую базу так поднять нельзя (см. выше).

| Файл | Что делает | Меняет данные |
|---|---|---|
| `00_preflight.sql` | Диагностика: таблицы, колонки, CHECK, FK, счётчики, дубликаты черновиков | нет |
| `01_registry_core.sql` | Справочники: доступ, аудитория, режимы расписания + `assert_base_schema()` | нет |
| `02_registry_scoring.sql` | Справочники: пропуски, права, режимы формулы, reverse, оценивание | нет |
| `03_registry_types.sql` | `question_type_aliases` (мост типов), `likert` в реестре, подписи категорий | добавляет `likert` |
| `04_import_provenance.sql` | `import_sources`, `id_map`, представление импортов | нет |
| `05_definition_payload.sql` | `definition` + метаданные импорта; `tags`/`instruction` у шаблона | нет |
| `06_question_option_attrs.sql` | `required`, `instruction`, `optionVisibility`, `optionHidden`, происхождение рёбер | нет |
| `07_question_scoring.sql` | `survey_question_scoring`; снятие `NOT NULL` с балла варианта | меняет ограничение |
| `08_scoring_profile_columns.sql` | `is_enabled`, `formula_mode`, `formula_text`, `normalization`, `scales[].weight` | добавляет `weight = 1` |
| `09_formula_refs.sql` | Ссылки формул по `question_code` | нет |
| `10_schedule_times.sql` | `survey_schedule_times` + перенос текущих времён | копирует `time_of_day` |
| `11_media_assets.sql` | Файлы вместо Base64 + `image_media_id` у вопроса | нет |
| `12_audit_invariants.sql` | Журнал изменений, неизменяемость опубликованной версии, один черновик | нет |
| `13_fk_rewiring.sql` | Снятие 8 CHECK, FK на справочники, приведение старых значений | нормализует значения |
| `14_indexes_views.sql` | Индексы, `refresh_definition_digest()`, представления | нет |
| `15_respondent.sql` | `respondent_kinds`, `respondent_code` у шаблона и версии | нет |
| `16_answers_client_id.sql` | `client_id` у ответов + уникальный индекс: идемпотентность повторной отправки | нет |
| `17_auth_profile.sql` | `credentials`, `sessions`, `patient_profiles`, `patient_diseases`, `patient_medications`; `birthday` nullable; уникальный email | нет |
| `18_email_hash.sql` | `email` шифруется, `email_hash` (HMAC) + уникальный индекс для логина | нет |
| `19_survey_access_codes.sql` | `survey_access_codes`: код доступа к опросу (8 символов, лимит использований, срок) | нет |
| `20_runtime_uniqueness.sql` | Уникальные индексы рантайма: одно активное назначение на «пациент + шаблон» и одно прохождение на «пациент + шаблон + дата» | нет |
| `21_instance_uniqueness_by_time.sql` | Уникальность прохождения по `(user_id, template_id, started_at)` вместо календарной даты: несколько прохождений в сутки (режим `times`) | нет (пересоздаёт индекс) |
| `22_hashed_sessions.sql` | `sessions.token` → `token_hash`: в БД лежит SHA-256 токена, а не сам токен | **да** — удаляет все строки сессий; повторный прогон безопасен (переименование под проверкой) |
| `23_survey_public_access.sql` | Новая модель доступа: `survey_templates.public_id` (с `111111`), два уровня `public`/`closed` вместо четырёх (`all` → `public`, остальное → `closed`), `clinician_survey_grants`, `clinician_favorites`, индексы поиска | **да** — перенумеровывает `access_level` шаблонов, выдаёт `public_id` существующим |
| `24_clinician_profile_notes.sql` | Профиль врача (`users.doctor_profiles`, тексты и фото в `*_encrypted`), личные заметки врача по пациенту (`surveys.clinician_patient_notes` + индекс по `(врач, пациент, created_at DESC)`) и дата следующего приёма (`surveys.clinician_patient_visits`, PK по паре) | нет — только новые таблицы |
| `25_note_next_visit_date.sql` | `surveys.clinician_patient_notes.next_visit_date date NULL` (v197): ориентировочная дата следующего приёма — необязательное поле самой заметки вместо отдельной таблицы; `ADD COLUMN IF NOT EXISTS`, старые заметки получают `NULL` | нет |
| `26_kb_documents.sql` | База знаний без RAG: `helper.kb_file_formats`, `helper.kb_documents` (+ `survey_template_id`), `helper.kb_chunks` с генерируемой колонкой `tsv` (`to_tsvector('russian', …) STORED`) и GIN-индексом; поиск лексический (`ts_rank`), эмбеддингов нет | нет — только новые таблицы |
| `27_survey_card.sql` | `surveys.v_survey_card` (v214): одна строка на шаблон — шаблон + последняя published-версия по `version_number DESC` + `count(*)` вопросов + `respondent_code`. Заменяет ~20 копий LATERAL в Java-сервисах; таблицы не трогает | нет — только вьюха (`CREATE OR REPLACE`, идемпотентно) |
| `28_patient_name_hash.sql` | Blind index поиска пациента по имени/фамилии (§2.6): `users.users.name_hash`, `users.users.surname_hash` (HMAC-SHA256 от нормализованного значения, ключ `app.crypto.email-hash-key`) + частичные btree-индексы `idx_users_name_hash` / `idx_users_surname_hash` (`WHERE … IS NOT NULL`). Хэши заполняет Java-раннер `PatientNameHashRunner` при старте: SQL без ключа HMAC их не посчитает | нет — только колонки и индексы; данные не переписываются |
| `29_answer_author.sql` | Автор ответа: `surveys.answers.author_account_id uuid NULL` (кто сохранил — аккаунт пациента или врача) и `surveys.answers.source text` (`patient` / `clinician`), чтобы перезапись врачом не была неотличима от ответа пациента | нет — только колонки |
| `30_clinician_hidden_patients.sql` | «Скрытые пациенты» врача (пункт 10): `users.clinician_hidden_patients` (`clinician_account_id` → `users.accounts`, `patient_id` → `users.users`, оба `ON DELETE CASCADE`, `hidden_at`) + индекс `idx_hidden_patients_clinician`. Личная настройка отображения: пациент пропадает из общего списка кабинета и из аналитики этого врача, у другого врача остаётся. **Deprecated с миграции 31** — эндпоинты оставлены ради веба, новый сценарий на таблицу не опирается | нет — только новая таблица |
| `31_clinician_patients.sql` | «Мои пациенты» врача (новый сценарий кабинета): `users.clinician_patients` (`clinician_account_id` → `users.accounts`, `patient_id` → `users.users`, оба `ON DELETE CASCADE`, `added_at`, PK по паре) + `idx_clinician_patients_clinician`; лента событий `users.clinician_history` (`event_type` с CHECK: `patient_added` / `patient_removed` / `patient_restored` / `note_added` / `survey_completed`, `details jsonb`, `created_at`, `patient_id` → `users.users` `ON DELETE SET NULL`) + `idx_clinician_history_clinician_time` (`clinician_account_id, created_at DESC`). Кабинет показывает только «моих», аналитика считается только по ним, удаление у врача — убрать из «моих» и записать событие | нет — только новые таблицы |
| `32_statistics_indexes.sql` | Индексы под датовые запросы статистики: `surveys.survey_instances(template_id)`, `surveys.survey_assignments(survey_template_id)`, `surveys.answers(template_question_id)` (`idx_instances_template`, `idx_assignments_template`, `idx_answers_template_question`) | нет |
| `33_clinician_history_survey_removed.sql` | Новый тип события ленты кабинета `survey_removed` (пациент отменил прохождение): CHECK `clinician_history_event_type_check` пересоздаётся с полным набором значений | нет — только CHECK |
| `34_superadmin.sql` | Панель супер-администратора: значение `superadmin` в CHECK `users.account_roles` (`account_roles_role_code_check`) и журнал действий `users.admin_audit_log` (`actor_account_id` → `users.accounts` `ON DELETE SET NULL`, `action`, `target_user_id`, `target_account_id`, `target_role`, `details jsonb`, `created_at`) + индекс `idx_admin_audit_created_at (created_at DESC, id DESC)`. Удаление пользователя из панели — жёсткое; чужой медицинский контент при этом не стирается (см. раздел «Миграция 34») | нет — только CHECK, таблица и индекс |
| `35_adaptive_repeat.sql` | Адаптивные повторные прохождения: `surveys.survey_templates.repeat_mode` (`standard` / `adaptive`), `repeat_cycle_days` (1–365), `repeat_low_score_percent` (1–100) и `surveys.survey_instances.repeat_type` (`full` / `focused`) + CHECK-ограничения и частичный индекс поиска последнего полного прохождения | нет — только колонки, CHECK и индекс |
| `36_audit_repeat_indexes.sql` | Индексы: `users.idx_admin_audit_actor` (FK `actor_account_id` с `ON DELETE SET NULL` — без него удаление аккаунта сканирует журнал) и `surveys.idx_instances_repeat_completed` (`user_id, template_id, completed_at DESC` где `repeat_type='full' AND status='completed'`). Индекс миграции 35 (по `started_at`) заменяется новым: те же ведущие колонки и предикат | нет — только индексы |
| `37_survey_archive_notifications.sql` | Остановка опроса врачом: след архивации у шаблона (`archived_at`, `archive_reason`, `archived_by_account_id`) и фактическое окончание назначения (`survey_assignments.ended_at`); лента пациента `surveys.patient_notifications` (`kind`, `title`, `body`, `reason`, `read_at`) с индексами непрочитанных | нет — только колонки, таблица и индексы |
| `38_repeat_absolute_threshold.sql` | Порог «низкого» балла в **абсолютных** единицах шкалы: `surveys.survey_templates.repeat_low_score_absolute integer NULL` (0–1000) + CHECK `survey_templates_repeat_low_score_absolute_check` и комментарий колонки. `NULL` (по умолчанию у всех существующих строк) — прежний режим процентов (`repeat_low_score_percent`), число — вопрос слабый, если его балл **без деления на максимум** строго меньше порога; абсолютный порог главнее процента. Состав повторных прохождений уже опубликованных опросов не меняется | нет — только колонка, CHECK и комментарий |
| `39_timeline_plan_repeat_type.sql` | Значение `review` в CHECK `survey_instances_repeat_type_check` (`full` / `focused` / `review`) для плана таймлайна адаптивного опроса (v256). План живёт в `definition.meta.repeatPlan` (JSONB) — колонок у него нет; новое значение нужно потому, что блок `kind = review` создаёт прохождение с `repeat_type = 'review'`, и старое ограничение отвергало бы вставку. Существующие строки не меняются, `DEFAULT 'full'` остаётся | нет — только CHECK и комментарий колонки |
| `40_plan_block_id.sql` | Связь прохождения с блоком плана таймлайна (v257): `surveys.survey_instances.plan_block_id text NULL` — id блока `definition.meta.repeatPlan.blocks[i].id`, по дню которого создано прохождение, + частичный индекс `surveys.idx_instances_plan_block` (`user_id, template_id, plan_block_id` где `plan_block_id IS NOT NULL`). Нужен блоку периода с `sourceTestId`: по этой колонке он находит последнее завершённое прохождение тест-блока и берёт из него ответы. У существующих строк `NULL` (прежнее поведение), `repeat_type` и CHECK не меняются — тестовое прохождение пишется как `review` | нет — только колонка, индекс и комментарии |
| `41_telemetry_errors.sql` | Приём анонимных отчётов об ошибках тестового мобильного приложения (`POST /api/telemetry/errors`, без авторизации): схема `ops` и таблица `ops.telemetry_errors` (`id uuid`, `received_at`, `client_hash` — анонимный хэш установки, `app_version`, `version_code`, `platform`, `os_version`, `device`, `kind` с CHECK `crash`/`error`/`anr`/`log`, `error_type`, `message`, `stack`, `occurred_at`, `breadcrumbs jsonb`, `ip_hash` — SHA-256 адреса с солью, **не IP**) + индексы `idx_telemetry_errors_received_at`, `idx_telemetry_errors_kind_received_at`, `idx_telemetry_errors_client_received_at` и комментарии. PII (email, токены) и длины полей вычищает сервер до INSERT (`TelemetrySanitizer`). Чтение — `GET /api/telemetry/errors` только роли `superadmin` | нет — только новая схема, таблица и индексы |
| `42_yesno_projection_repair.sql` | Ремонт проекции вопросов «Да/Нет» (v258): у `yes_no` в `surveys.survey_question_options` подписи вариантов заполняются «Да» (индекс 0) и «Нет» (индекс 1), если ни одной подписи нет (пустые строки/пробелы) или вариантов меньше двух; недостающие строки дописываются. Не трогает свои подписи yes_no и пустые подписи choice/multiple_choice. Причина — конструктор присылал для yesno варианты `["", ""]`, подстановка срабатывала только на пустом списке, и приложение получало пустые варианты: поле ввода вместо Да/Нет, правило по `optionIndex` не срабатывало, опрос завершался досрочно. Правка кода — `SurveyProjectionWriter` (запись) и `SurveyService` (выдача); миграция чинит уже опубликованные опросы, повторный прогон ничего не меняет | **да — только данные** (`survey_question_options`); DDL нет, `SchemaVerifier` новых объектов не требует |
| `43_future_instances_cleanup.sql` | Чистка прохождений «из будущего»: удаляет `surveys.survey_instances` со `started_at > now()`, `status='active'`, `completed_at IS NULL`, `questions_answered = 0` и без ответов/прогонов оценки — это карточки, которые прежний генератор создал заранее на будущие дни окна `from..today+3`, а пациент не открывал. Вместе с ними удаляются их снимки вопросов (`survey_instance_questions`, FK `ON DELETE RESTRICT`), восстанавливать их не нужно: они строятся из версии шаблона. Завершённые, начатые с ответами, история, шаблоны, назначения и расписания не затрагиваются; будущие строки с реальной активностью (ответы/прогоны/`completed_at`) не удаляются и не переводятся в `abandoned` — они только перечисляются в `NOTICE`. Отдельной связи «прохождение → расписание» в схеме нет (у `survey_instances` есть только `assignment_id`), поэтому «снять связь» не требуется: удаляется само прохождение, назначение остаётся активным. Правка кода — `SurveyInstanceGenerator` (создаёт только сегодняшние наступившие слоты) и `StatisticsService` (не считает будущие строки). Повторный прогон удаляет 0 строк | **да — только данные** (`survey_instances`, `survey_instance_questions`); DDL нет, `SchemaVerifier` новых объектов не требует |
| `44_clinician_patient_consent.sql` | Согласие пациента на добавление врача (режим «запрос → подтверждение»): `users.clinician_patients.status` (`pending` / `accepted` / `declined`, CHECK `clinician_patients_status_check`, `DEFAULT 'accepted'` — backfill существующих связей), `id` (публичный `requestId` для approve/decline + уникальный индекс `idx_clinician_patients_request_id`), `requested_at`, `responded_at`, `requested_by_account_id` (FK → `users.accounts`, `ON DELETE SET NULL`) и индекс `idx_clinician_patients_patient_status` (`patient_id, status`) под «Мои врачи»/«Запросы ко мне»; CHECK `clinician_history_event_type_check` пересоздаётся с событиями `patient_requested` / `patient_accepted` / `patient_declined` / `patient_unlinked` (`patient_added` остаётся для старых строк). Доступ врача к карточке, опросам, ответам, назначению и заметкам — только при `accepted`; в «Моих пациентах» и аналитике участвуют только подтверждённые связи | **да — только `status` существующих связей становится `accepted`** (это и есть backfill через `DEFAULT`); DDL меняет одну таблицу и CHECK |
| `zz_verify.sql` | Проверка: все объекты на месте, каждая строка `ok` | нет |

Перед запуском сохраните вывод `00_preflight.sql`: в нём есть определения CHECK,
которые часть 13 удаляет (единственное, что нельзя восстановить автоматически).

Статическая проверка файлов без сервера (баланс скобок, кавычек, `BEGIN/COMMIT`,
парность `$fn$`/`$do$`):

```
python db/tools/check-sql.py
```

Отдельной серверной проверки синтаксиса у миграций нет: `check-sql.py` ловит
только структурные ошибки (скобки, кавычки, `BEGIN/COMMIT`, парность
`$fn$`/`$do$`), а не семантику DDL. PostgreSQL 18 локально установлен —
семантику проверяет загрузка снимка на пустую базу (`db/bootstrap.ps1`,
`db/bootstrap.sh`).

## Миграция 23: публичный доступ к опросам (v176)

`23_survey_public_access.sql` — единственная обязательная миграция v176. Она
идемпотентна (повторный прогон ничего не меняет) и делает пять вещей:

1. **`survey_templates.public_id`** — публичный 6-значный ID опроса: `integer`,
   `UNIQUE`, `NOT NULL`, `DEFAULT nextval('surveys.survey_public_id_seq')`.
   Последовательность начинается с `111111`. Существующие строки нумеруются по
   `created_at, id`, поэтому демо-опрос «Демо: сон и самочувствие» получает
   `111111`; затем `setval` ставит последовательность за максимумом (на пустой
   базе — так, чтобы первый опрос получил `111111`). После `999999` нумерация
   продолжается 7 знаками, практически это недостижимо.
2. **Два уровня доступа вместо четырёх.** В `surveys.access_levels` добавляются
   `public` («Публичный») и `closed` («Закрытый»); шаблоны переводятся:
   `all` → `public`, всё остальное (`assigned`, `link`, `private`,
   `organization`, `groups`) → `closed`. Шесть старых строк реестра **не
   удаляются** — на них смотрит FK `survey_templates_access_level_fk`, и старая
   выгрузка иначе не восстановилась бы: они помечаются `is_legacy = true`,
   `is_active = false`. `DEFAULT` колонки меняется с `assigned` на `closed`
   («не задано» — закрытый), добавляется
   `CHECK (access_level IN ('public','closed'))`.
3. **`surveys.clinician_survey_grants`** — постоянный доступ врача к закрытому
   опросу, полученный вводом кода: `PK (account_id, template_id)`,
   `granted_at`, `source_code_id` (каким кодом выдан; `ON DELETE SET NULL` —
   отзыв кода доступ не отбирает).
4. **`surveys.clinician_favorites`** — избранные опросы врача:
   `PK (account_id, template_id)`, `created_at`.
5. **Индексы поиска:** `survey_templates_public_id_key` (уникальный),
   `idx_survey_templates_access_active (access_level, is_archived)`,
   `idx_survey_templates_title_lower (lower(title))`,
   `idx_clinician_favorites_template`, `idx_clinician_grants_template`.

Обновить существующую базу (в том числе `healthdiary_test` — иначе интеграционные
тесты не поднимутся: `SchemaVerifier` требует `public_id` и обе новые таблицы):

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/23_survey_public_access.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/23_survey_public_access.sql
```

Проверка после применения: `select id, public_id, access_level from
surveys.survey_templates order by public_id;` — `public_id` уникальны и не
пусты, `access_level` только `public`/`closed`; `select last_value, is_called
from surveys.survey_public_id_seq;` — следующий опрос получает максимум + 1.
Пустая база миграцию не требует: снимок `db/schema_current.sql` уже содержит её
результат.

## Миграция 24: профиль врача, заметки и приём (v194)

`24_clinician_profile_notes.sql` переносит данные кабинета врача из
`localStorage` в PostgreSQL. Миграция идемпотентна и данные не переписывает —
только создаёт три новые таблицы:

1. **`users.doctor_profiles`** — профиль врача, одна строка на аккаунт:
   `account_id uuid PRIMARY KEY REFERENCES users.accounts(id) ON DELETE CASCADE`,
   `first_name_encrypted`, `last_name_encrypted`, `profession_encrypted`,
   `position_encrypted`, `workplace_encrypted`, `city_encrypted`,
   `email_encrypted`, `phone_encrypted`, `bio_encrypted`, `photo_encrypted`
   (все `text`, NULL — поле не задано), `updated_at timestamptz NOT NULL
   DEFAULT now()`. Тексты и фото шифруются приложением (`CryptoService`,
   AES-256-GCM, формат `keyId:base64(iv):base64(ct)`) — как у
   `users.patient_profiles`; поэтому колонки называются `*_encrypted`, а в БД
   открытого текста нет.
2. **`surveys.clinician_patient_notes`** — личные заметки врача по пациенту:
   `id uuid PK DEFAULT gen_random_uuid()`, `clinician_account_id` (→
   `users.accounts`, CASCADE), `patient_id` (→ `users.users`, CASCADE),
   `body_encrypted text NOT NULL`, `created_at`; индекс
   `idx_clinician_notes_patient_time (clinician_account_id, patient_id,
   created_at DESC)` — под запрос «мои заметки по пациенту, новые сверху».
   Заметка видна только автору: API всегда фильтрует по текущему врачу.
3. **`surveys.clinician_patient_visits`** — дата следующего приёма:
   `PK (clinician_account_id, patient_id)`, `next_visit_date date` (NULL —
   приём не назначен), `updated_at`. Одна строка на пару «врач + пациент»,
   запись — upsert `ON CONFLICT`.

Применение к существующей базе (в том числе `healthdiary_test` — иначе
`SchemaVerifier` не пустит контекст) и проверка:

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/24_clinician_profile_notes.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/24_clinician_profile_notes.sql
& $psql -U postgres -d DB -c '\d users.doctor_profiles' -c '\d surveys.clinician_patient_notes' -c '\d surveys.clinician_patient_visits'
```

Проверка после применения: три таблицы и индекс
`idx_clinician_notes_patient_time` существуют; `select body_encrypted from
surveys.clinician_patient_notes limit 1;` показывает шифротекст (нет открытого
текста); демо-аккаунты и прохождения не изменились. Пустая база миграцию не
требует: снимок `db/schema_current.sql` уже содержит её результат.

## Миграция 25: дата следующего приёма в заметке (v197)

`25_note_next_visit_date.sql` — обязательная миграция v197. В кабинете больше
нет отдельного блока «Следующий приём»: дата стала необязательным полем самой
заметки («контроль через месяц»), поэтому колонка нужна в
`surveys.clinician_patient_notes`:

- `next_visit_date date NULL` — ISO-дата без времени; `NULL` — «дата не
  указана» (не пустая строка). Формат проверяет приложение
  (`ClinicianNotesService.parseVisitDate`), кривой — `400`;
- `ADD COLUMN IF NOT EXISTS`: повторное применение ничего не меняет, старые
  заметки не переписываются и получают `NULL`;
- таблица `surveys.clinician_patient_visits` и `PUT .../visit` остаются
  рабочими для совместимости, но кабинет их не вызывает, и миграция **не**
  переносит оттуда данные: к какой заметке относилась дата — неизвестно.

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/25_note_next_visit_date.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/25_note_next_visit_date.sql
& $psql -U postgres -d DB -c '\d surveys.clinician_patient_notes'
```

`SchemaVerifier` с v197 требует колонку `surveys.clinician_patient_notes.next_visit_date`
(сообщение «Примените … миграции 16–44»), её же проверяют `db/bootstrap.ps1` и
`db/bootstrap.sh`. Текст заметки по-прежнему шифруется (`body_encrypted`) —
дата открыта только потому, что это календарная метка, а не клинический текст.

## Миграция 28: blind index поиска пациента по имени (§2.6)

`28_patient_name_hash.sql` — миграция §2.6 плана
(`docs/backend-refactor-plan.md`). Поиск пациента в кабинете врача
(`GET /api/clinician/patients`) раньше расшифровывал имя, фамилию и почту
**всех** пациентов и фильтровал строки в памяти: SQL не сравнивает шифротекст
(`CryptoService`, AES-256-GCM). Миграция добавляет blind index — то же решение,
что `users.accounts.email_hash` для входа (миграция 18):

- `users.users.name_hash text NULL` — HMAC-SHA256 от нормализованного имени
  (trim + lower + схлопнутые пробелы), `surname_hash` — то же для фамилии.
  `NULL` — значение пустое/неизвестно **или** backfill ещё не выполнен;
- частичные btree-индексы `users.idx_users_name_hash` и
  `users.idx_users_surname_hash` (`WHERE … IS NOT NULL`): поиск идёт только по
  равенству хэша, NULL-строки в индексе не нужны;
- ключ **не новый**: тот же стабильный `app.crypto.email-hash-key` и тот же
  механизм HMAC, что у `email_hash`. Отдельный ключ сломал бы поиск при ротации
  `APP_CRYPTO_KEY`;
- миграция идемпотентна (`ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT
  EXISTS`) и **не переписывает данные**. Backfill в SQL невозможен: HMAC
  считается ключом, а ключа в SQL быть не должно. Хэши заполняет раннер
  `org.backend.security.PatientNameHashRunner` при старте: только NULL-строки,
  повторный прогон не меняет ни одной строки, нечитаемое имя/фамилия
  (шифротекст потерянного ключа) пропускается со счётчиком в логе. Выключается
  `APP_SEARCH_NAME_HASH_BACKFILL=false`.

Поиск при этом остаётся **точным**: HMAC не хранит подстроки и префиксы, поэтому
«Анн» не находит «Анна», а «анна петрова» не совпадает ни с `name_hash`, ни с
`surname_hash`. Это меняет поведение кабинета, поэтому **по умолчанию
`app.search.name-hash-enabled=false`**: поиск по-прежнему идёт перебором
расшифрованных строк, а хэши только пишутся (регистрация, профиль, раннер) —
индекс готов к включению. Быстрый путь включается
`APP_SEARCH_NAME_HASH_ENABLED=true`; тогда точное совпадение ищется по индексу,
а для строк без хэша остаётся прежний перебор. Включать вместе с решением об
изменении UX поиска (префиксы — отдельная задача: триграммы или хэши префиксов).
Пока хэш строки пуст (backfill не выполнен, поле не расшифровалось),
`ClinicianService` и при включённом флаге работает по-старому, поэтому порядок
«миграция → деплой» безопасен.

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/28_patient_name_hash.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/28_patient_name_hash.sql
& $psql -U postgres -d DB -c '\d+ users.users'
```

Проверка после применения — блок `patient_name_hash_columns` /
`patient_name_hash_indexes` в `db/migrations/zz_verify.sql` (индексы должны быть
частичными, иначе проверка пишет `FAIL: индекс не частичный`).

## Миграция 30: скрытые пациенты врача (пункт 10)

`30_clinician_hidden_patients.sql` — «скрытые пациенты» кабинета. Кабинет
показывает всех пациентов всем врачам, но длинный список мешает: врач убирает
из него разовые/завершённые наблюдения. Скрытие — **личная настройка
отображения**, а не запрет: прохождения, ответы, заметки и дата приёма
остаются, карточка пациента открывается по прямой ссылке, а другой врач
видит пациента как раньше.

- `users.clinician_hidden_patients` — пара «врач + пациент»
  (`clinician_account_id` → `users.accounts(id)` `ON DELETE CASCADE`,
  `patient_id` → `users.users(id)` `ON DELETE CASCADE`, `hidden_at`),
  первичный ключ по паре: повторное скрытие идемпотентно;
- `users.idx_hidden_patients_clinician` — индекс по врачу: фильтр
  «скрытые этого врача» стоит в списке пациентов и в аналитике;
- FK на `users.users` — потому что пациентские данные (прохождения, ответы,
  профиль) живут в `users.users`, а не в `users.accounts`;
- миграция идемпотентна (`CREATE TABLE IF NOT EXISTS`, `CREATE INDEX IF NOT
  EXISTS`) и данных не переписывает;
- `SchemaVerifier` требует таблицу и индекс (сейчас «миграции 16–44»), иначе
  старт на недомигрированной базе падал бы на «relation не существует».

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/30_clinician_hidden_patients.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/30_clinician_hidden_patients.sql
& $psql -U postgres -d DB -c '\d users.clinician_hidden_patients'
```

**С миграции 31 таблица — deprecated.** Кабинет больше не «скрывает», а ведёт
«моих пациентов»: удаление у врача — это `DELETE` из `users.clinician_patients`
плюс событие в `users.clinician_history`. Эндпоинты скрытия
(`POST/DELETE /api/clinician/patients/{id}/hide`, `GET /api/clinician/patients/hidden`)
оставлены рабочими, чтобы веб не падал до переделки. Скрытый пациент при этом
не остаётся в «моих» и не учитывается в аналитике; данные скрытых в «удалённые»
**не переносятся** — это разные действия.

## Миграция 31: «мои пациенты» и лента кабинета

`31_clinician_patients.sql` — новый сценарий кабинета врача. До него кабинет
показывал всех пациентов всем врачам, поэтому статистика считалась по чужим
пациентам, а длинный список приходилось скрывать вручную (миграция 30). Теперь:

- **«Мои пациенты»** — только те, кого врач сам добавил из общего списка
  (`GET /api/clinician/patients`); общий список остался источником для
  добавления и поиска (`GET /api/clinician/patients/all?q=`).
- **Аналитика кабинета** (`SurveyUsageRepository` / `SurveyUsageAnalyticsService`)
  считается только по «моим» пациентам: чужие цифры больше не попадают в
  сводку, разбивку по респондентам, график и распределения ответов.
- **Удаление пациента у врача** — `DELETE /api/clinician/patients/{id}/mine`:
  убирает пару из «моих» и пишет событие, данные пациента (прохождения, ответы,
  заметки) **не** удаляются. Восстановление — `POST .../restore`, список
  удалённых — `GET /api/clinician/patients/removed`.
- **«История»** — `GET /api/clinician/history?limit=50`: пациент добавлен /
  убран / восстановлен, добавлена заметка, пройден опрос; с именем пациента,
  датой и кратким описанием.

Что создаёт миграция:

1. `users.clinician_patients` — пара «врач + пациент»
   (`clinician_account_id` → `users.accounts(id)` `ON DELETE CASCADE`,
   `patient_id` → `users.users(id)` `ON DELETE CASCADE`, `added_at`,
   `PRIMARY KEY (clinician_account_id, patient_id)`): повторное добавление
   идемпотентно (`ON CONFLICT DO NOTHING`), а фильтр «пациенты этого врача»
   стоит в списке, в аналитике и в проверке «чужой пациент не мой».
2. `users.idx_clinician_patients_clinician` — индекс по `clinician_account_id`
   (тот же приём, что в миграции 30: явный индекс не зависит от того, что
   кто-то расширит первичный ключ).
3. `users.clinician_history` — лента событий:
   `id uuid PK default gen_random_uuid()`,
   `clinician_account_id` → `users.accounts(id)` `ON DELETE CASCADE`,
   `patient_id` → `users.users(id)` **`ON DELETE SET NULL`** (событие переживает
   пациента: имя, зафиксированное на момент события, лежит в
   `details.displayName` и отдаётся вместо ссылки),
   `event_type text NOT NULL` + CHECK `clinician_history_event_type_check`
   (`patient_added`, `patient_removed`, `patient_restored`, `note_added`,
   `survey_completed`), `details jsonb NOT NULL DEFAULT '{}'`,
   `created_at timestamptz NOT NULL DEFAULT now()`.
4. `users.idx_clinician_history_clinician_time` (`clinician_account_id,
   created_at DESC`) — под запрос «лента этого врача, новые сверху».

Что миграция **не** делает:

- не переписывает данные: пустая таблица «моих» — это «врач ещё никого не
  добавил», а не «у всех отобрали пациентов». Существующие кабинеты после
  миграции показывают пустой список «Мои пациенты» и полный — «Все пациенты»;
- не трогает `users.clinician_hidden_patients` (миграция 30, deprecated) и не
  переносит её строки в «удалённые»;
- не меняет вьюхи, функции и триггеры.

События `note_added` и `survey_completed` пишет приложение, а не SQL:
`ClinicianNotesService.addNote` (при создании заметки) и
`SurveyService.recomputeProgress` (при переходе прохождения в `completed`).
Оба вызова идут через `ClinicianHistoryService` и рассылают событие всем врачам,
у кого пациент в «моих»; сбой записи истории логируется и не отменяет заметку
или сохранение ответов.

Применение к существующей базе и проверка:

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/31_clinician_patients.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/31_clinician_patients.sql
& $psql -U postgres -d DB -c '\d users.clinician_patients' -c '\d users.clinician_history'
```

Проверка после применения: обе таблицы и оба индекса существуют; CHECK на
`event_type` на месте (`\d users.clinician_history`); повторный прогон файла —
`exit 0`, структура не меняется. `SchemaVerifier` с этой миграции требует
`users.clinician_patients`, `users.clinician_history` и оба индекса (подсказка
в сообщении — «миграции 16–44»), поэтому на базу без миграции 31 приложение не
стартует — это ожидаемо, домойдайте её.

**Пустая база.** Снимок `db/schema_current.sql` пересобран 12.11.2026 и включает
объекты миграции 31 (как и 29–36), поэтому отдельно применять её после
`bootstrap` не нужно.

## Миграция 34: панель супер-администратора (жёсткое удаление пользователей)

`34_superadmin.sql` — серверная часть «супер-админ» панели: вход отдельным
аккаунтом, список пациентов и врачей, **жёсткое (необратимое) удаление**
пользователя и журнал действий администратора. Миграция идемпотентна и данные
не переписывает.

### Что создаёт

1. **Роль `superadmin`** в CHECK `users.account_roles`
   (`account_roles_role_code_check`). До миграции допустимыми были только
   `patient`, `clinician`, `survey_architect`, `analytics_viewer`, `admin`,
   поэтому `INSERT` роли `superadmin` падал на CHECK. Роль **отдельная**, а не
   флаг `admin`: администратор базы знаний подтверждает права на документы, но
   не видит список аккаунтов и не удаляет пользователей. CHECK пересоздаётся
   только если значения в нём ещё нет (проверка через `pg_get_constraintdef`),
   комментарий к constraint обновляется.
2. **`users.admin_audit_log`** — журнал действий панели:
   - `id bigserial PRIMARY KEY` — стабильный порядок записей с одинаковым
     `created_at`;
   - `actor_account_id uuid REFERENCES users.accounts(id) ON DELETE SET NULL` —
     **не** `RESTRICT`: супер-администратора тоже можно удалить (второй
     `superadmin`), и жёсткое удаление не должно упираться в его же журнал.
     Запись остаётся, email администратора на момент действия дублируется в
     `details.actorEmail`;
   - `action text NOT NULL` — `login`, `delete_patient`, `delete_doctor`,
     `delete_account`; CHECK намеренно **нет**, набор действий панели будет
     расти;
   - `target_user_id` (`users.users.id`) и `target_account_id`
     (`users.accounts.id`) — **без FK**: запись журнала обязана переживать
     удаление цели, иначе `RESTRICT` заблокировал бы само удаление;
   - `target_role text` — роль цели на момент действия (после удаления роли её
     уже не восстановить), `details jsonb` — краткая сводка (email и имя цели,
     удалённые шаблоны, файлы, email администратора), `created_at timestamptz
     NOT NULL DEFAULT now()`.
3. **`users.idx_admin_audit_created_at (created_at DESC, id DESC)`** — под
   запрос «последние записи сверху»; `id` в `DESC` даёт стабильный порядок
   записей, попавших в одну микросекунду.

### Как завести супер-администратора

1. **Зарегистрировать обычный аккаунт** — через приложение или API:

   ```powershell
   # 1) регистрация (токен она не выдаёт)
   Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/auth/register `
     -ContentType 'application/json' `
     -Body '{"id":"11111111-1111-1111-1111-111111111111","email":"root@example.ru","password":"Superadmin12345","displayName":"Root"}'

   # 2) вход — из ответа берётся accountId
   Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/auth/login `
     -ContentType 'application/json' `
     -Body '{"email":"root@example.ru","password":"Superadmin12345"}'
   # → {"accountId":"11111111-1111-1111-1111-111111111111","email":"…","displayName":"…","token":"…"}
   ```

2. **Выдать роль SQL-ом** (`accountId` — из ответа входа; тот же id можно взять
   из `users.account_patient_links.account_id`, связь создаётся регистрацией):

   ```sql
   INSERT INTO users.account_roles (account_id, role_code)
   VALUES ('<users.accounts.id>', 'superadmin');
   ```

   Роль можно добавить и сняв остальные — панель проверяет только наличие
   `superadmin`, а пациентская/врачебная роль продолжает работать как обычно.

3. **Проверить и войти**:

   ```sql
   SELECT account_id, role_code FROM users.account_roles
    WHERE role_code = 'superadmin';
   ```

   ```powershell
   Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/superadmin/login `
     -ContentType 'application/json' `
     -Body '{"email":"root@example.ru","password":"Superadmin12345"}'
   ```

4. **Снять роль** (аккаунт остаётся, панель перестаёт пускать — 403):

   ```sql
   DELETE FROM users.account_roles
    WHERE account_id = '<users.accounts.id>' AND role_code = 'superadmin';
   ```

### Эндпоинты и контракты

Все методы, кроме входа, требуют роль `superadmin`: проверка стоит и в
`ApiAuthFilter` (на всём префиксе `/api/superadmin/**`, кроме входа), и в
сервисе. Без роли — **403** `{"error":"Нет доступа: панель супер-администратора
доступна только роли superadmin"}`, без токена — 401 от фильтра. Остальной API
проверка не затрагивает.

| Метод | Путь | Что делает |
|---|---|---|
| `POST` | `/api/superadmin/login` | вход в панель: `{"email","password"}` → та же сессия, что у обычного входа |
| `GET` | `/api/superadmin/users` | список аккаунтов: `query`, `role`, `limit`, `offset` |
| `DELETE` | `/api/superadmin/users/{userId}` | жёсткое удаление пользователя |
| `GET` | `/api/superadmin/audit` | последние записи журнала (`limit` 1…500) |

**Вход.** `{"email":"…","password":"…"}` → `200`
`{"accountId":"…","email":"…","displayName":"…","token":"…"}` — тот же
`AuthResponseDto`, что у `POST /api/auth/login` (тот же PBKDF2-хеш, тот же
opaque-токен в `users.sessions`, тот же TTL сессии), поэтому клиент панели
разбирает ответ тем же кодом. Коды: 401 «Неверная почта или пароль» (любая
причина неразличима), 403 — пароль верный, но роли `superadmin` нет; сессия в
этом случае **не создаётся**. Логин ограничен тем же rate-limit'ом, что обычный
вход (ключ «адрес + email», 10 неудач за 5 минут + жёсткий предел 30 попыток),
поэтому 429 с `Retry-After` — штатный ответ при переборе. Успешный вход
пишется в журнал (`action = login`).

**Список.** `GET /api/superadmin/users?query=&role=patient|clinician|architect&limit=50&offset=0` →
```json
{"items":[{"accountId":"…","userId":"…","roles":["clinician","patient"],
           "email":"root@example.ru","displayName":"Иван Врач",
           "registeredAt":"2026-11-11T10:00:00+03:00","surveys":3,"completions":0}],
 "total":1,"limit":50,"offset":0}
```
`query` — подстрока имени/фамилии/почты без регистра или префикс
`accountId`/`userId`; `role` — `patient`, `clinician`, `architect` (он же
`survey_architect`), `admin`, `analytics_viewer`, `superadmin`, иное значение —
**400** «Неизвестная роль: …». `limit` 1…200 (по умолчанию 50), `offset` ≥ 0;
`total` — число записей после фильтра, но до нарезки страницы. Почта и имя
возвращаются **полностью** (расшифрованными): это административная выдача, по
ней ищут и на неё смотрят перед необратимым удалением. Текстовый поиск идёт в
Java, потому что почта и имя зашифрованы (`CryptoService`), а SQL их не
сравнивает. Счётчики: `surveys` — сколько шаблонов создал аккаунт (врач),
`completions` — сколько прохождений у его пациентской строки, включая
незавершённые (пациент).

**Удаление.** `DELETE /api/superadmin/users/{userId}` → `200`
```json
{"accountId":"…","userId":"…","roles":["patient"],"action":"delete_patient",
 "templatesDeleted":0,"mediaRows":0,"mediaFiles":0,"auditId":17}
```
`{userId}` — `users.accounts.id` (он же `accountId` в списке); принимается и
`users.users.id` — сервис найдёт аккаунт по `users.account_patient_links`.

Коды отказа: **404** «Пользователь не найден»; **409** с понятным текстом:
- «Нельзя удалить самого себя: удаление выполняется из другого аккаунта
  супер-администратора»;
- «Нельзя удалить последнего супер-администратора: сначала выдайте роль
  superadmin второму аккаунту» (счёт под транзакционным advisory-lock, иначе
  два параллельных удаления двух последних администраторов прошли бы оба);
- «У аккаунта нет ни одной роли: удаление не выполнено, проверьте, что это тот
  же аккаунт»;
- «Нельзя удалить: у пользователя N опрос(ов), по которым проходили другие
  пациенты…» — см. ниже.

**Журнал.** `GET /api/superadmin/audit?limit=50` → массив
`[{"id":17,"actorAccountId":"…","action":"delete_doctor","targetUserId":"…",
"targetAccountId":"…","targetRole":"clinician","details":{…},"createdAt":"…"}]`,
новые сверху. `limit` 1…500. Если аккаунт администратора удалён позже,
`actorAccountId` = `null`, а email на момент действия остаётся в
`details.actorEmail`.

### Порядок удаления таблиц

Удаление — **одна транзакция** (частичного удаления не бывает), порядок
операторов уже зафиксирован в `AccountDeletionRepository` и покрыт
`AccountDeletionIT`; панель вызывает его же, поэтому второй копии порядка в
коде нет:

1. **данные пациента**: ответы → выбранные варианты → значения баллов → прогоны
   баллов → вопросы прохождения → прохождения → расписания → назначения;
2. история советчика (`helper.messages`, `helper.conversations`), профиль,
   болезни, препараты, связи `account_patient_links` и строка `users.users`
   (заметки и визиты врача по этому пациенту уходят каскадом
   `ON DELETE CASCADE`);
3. **шаблоны, где аккаунт автор** (у врача — его опросы): ответы/баллы/коды
   доступа/граф/история изменений по их прохождениям, затем балльные проекции
   (варианты, шкалы, границы), затем дерево: варианты → вопросы → разделы →
   узлы → версии → шаблон, затем строки `media_assets` (файлы стираются с диска
   **только после коммита**);
4. строка `users.accounts` — `credentials`, `sessions`, `account_roles`,
   `account_patient_links`, `doctor_profiles`, `clinician_favorites`,
   `clinician_survey_grants`, `clinician_patient_notes/visits`,
   `clinician_patients`, `clinician_hidden_patients` уходят каскадом.

### Что с врачом, у которого есть опубликованные опросы

Выбран **безопасный вариант: отказ с 409**, если у опросов пользователя есть
прохождения или назначения **других** пациентов («свои» — те, что связаны с
аккаунтом через `users.account_patient_links`; у врача это его собственная
строка из регистрации):

```
409 {"error":"Нельзя удалить: у пользователя N опрос(ов), по которым проходили
другие пациенты. Их ответы — медицинские данные других людей, и удаление
аккаунта автора не должно их стирать. Передайте опросы другому автору или
удалите их вместе с прохождениями, затем повторите удаление"}
```

Почему не «удалить вместе с ответами»: ответы пациентов — медицинские данные
третьих лиц, и стирать их как побочный эффект удаления аккаунта автора нельзя —
безвозвратно и без их согласия. Отказ оставляет решение человеку: опросы можно
передать другому автору или выгрузить ответы, и только потом удалить аккаунт.
Опросы автора **без** чужих данных (черновики, опросы, которые проходил только
сам автор) удаляются вместе с аккаунтом целиком.

Отличие от самоудаления: `DELETE /api/auth/account/{id}` при таких шаблонах
**архивирует** их и обнуляет владельца (владелец уходит сам, и стирать чужие
ответы сервер не решает). У супер-администратора варианта «архивировать и
забыть» нет: он пришёл удалять, поэтому получает явный отказ, а не молчаливую
архивацию.

### Необратимость

Удаление из панели **необратимо**: строки стираются из БД, а не помечаются
архивом, и восстановления нет. Журнал (`users.admin_audit_log`) сохраняет факт
действия, actor, цель, роль и краткую сводку, но **не данные**: ни ответов, ни
профиля, ни самих опросов в нём нет. Поэтому панель обязана спрашивать
подтверждение до вызова, а ответ `DELETE` содержит числа удалённого
(`templatesDeleted`, `mediaFiles`) для честного отчёта пользователю. Перед
необратимыми операциями делайте резервную копию (`db/backup-encrypted.ps1`).

### Применение и проверка

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/34_superadmin.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/34_superadmin.sql
& $psql -U postgres -d DB -c '\d users.admin_audit_log'
```

Проверка после применения: `select pg_get_constraintdef(oid) from pg_constraint
where conname = 'account_roles_role_code_check';` содержит `superadmin`;
`to_regclass('users.admin_audit_log')` и
`to_regclass('users.idx_admin_audit_created_at')` не `NULL`; повторный прогон
файла — `exit 0` и `ЗАМЕЧАНИЕ … уже существует` для таблицы и индекса.

`SchemaVerifier` с этой миграции требует `users.admin_audit_log`,
`users.idx_admin_audit_created_at` и (с миграции 36) `users.idx_admin_audit_actor`
(подсказка в сообщении — «миграции 16–44»), поэтому на базу без миграции 34
приложение не стартует — это ожидаемо, домойдайте её.

**Пустая база.** Снимок `db/schema_current.sql` пересобран 12.11.2026 и уже
содержит объекты миграций 29–36, поэтому `bootstrap` сразу даёт стартопригодную
схему: отдельно применять 29–36 после него не нужно (повторный прогон миграций
идемпотентен, но не требуется).

## Миграция 40: связь прохождения с блоком плана (v257)

`40_plan_block_id.sql` — единственная обязательная миграция v257. План
таймлайна (`definition.meta.repeatPlan`) получил два новых вида блока:

- `kind = "test"` — однодневное **тестирование**: ровно один день
  (`fromDay == toDay`), свои `uniformThreshold` / `threshold` /
  `questionThresholds` / `include` / `questionIds`. Это полноценное
  прохождение: оно создаётся генератором, завершается пациентом, а его
  ответы можно использовать как источник для последующих периодов;
- блок периода с `sourceTestId` — id блока-тестирования. Набор вопросов
  такого периода считается **по ответам указанного тестирования**, а не по
  последним ответам пациента; сравнение с порогом периода (лестница
  `questionThresholds` → `uniformThreshold`/`threshold` → порог вопроса
  определения → общий порог шаблона) не меняется.

Плану не нужны колонки (он часть версии, JSONB), но **связь «прохождение →
блок плана» в схеме отсутствовала**, а без неё поиск ответов тест-блока
пришлось бы выводить из даты (`starts_at` + `timezone_name` + правила
`anchoring`/`cycleDays`) — это хрупкая повторная реализация логики выбора
блока, которая ломается при правке плана задним числом и в режиме `times`.
Поэтому миграция добавляет:

| Объект | Что это |
|---|---|
| `surveys.survey_instances.plan_block_id text NULL` | id блока плана (`{"id": "..."}`), по дню которого генератор создал прохождение. `NULL` — плана нет, блок дня не найден, или прохождение «на приёме» у врача |
| `surveys.idx_instances_plan_block` | частичный btree `(user_id, template_id, plan_block_id) WHERE plan_block_id IS NOT NULL` — выбор последнего завершённого прохождения по тест-блоку |

Что важно знать:

- **`repeat_type` тестового прохождения — `review`** (миграция 39), CHECK не
  менялся: новое значение словаря — это изменение контракта статистики и
  ленты, а для «найти ответы теста» оно не нужно. Тождество прохождения
  задаёт `plan_block_id`, вид блока — план;
- **`plan_block_id` — текст, а не uuid**: id блока задаёт конструктор, он не
  обязан быть uuid, и сервер его не переписывает. Внешнего ключа нет: id
  живёт в JSONB определения;
- **старые данные не меняются**: у всех прохождений до v257 колонка `NULL`,
  состав и типы уже созданных карточек те же; определения без новых полей
  читаются как раньше;
- **терпимое чтение** уже сохранённого плана: неизвестный/битый
  `sourceTestId` игнорируется (как будто его нет), ссылка не на тест-блок или
  на блок не строго раньше периода — тоже; блок `kind = test` длиннее одного
  дня не обрезается и не отбрасывается, а живёт как тест на своём диапазоне
  (источник — последнее завершённое прохождение этого блока). Строгая
  проверка — только при сохранении (`RepeatPlan.validate`, `400`);
- **фолбэк без потерь**: если завершённого прохождения теста ещё нет,
  период считается по прежнему правилу (последние ответы) — падения нет;
- **первое прохождение пациента** остаётся полным (правило v256 приоритетнее
  вида блока), но связь с блоком дня записывается: тест-блок первого дня плана
  работает как источник ответов. Тип этого первого прохождения — `full`;
  у всех последующих тест-прохождений тип `review`;
- **`include` тест-блока по умолчанию — `all`**: ответы теста — источник для
  периодов, и обрезать их без явной настройки врача нельзя.

Проверка при сохранении (`RepeatPlan.validate`, `400` до любых INSERT/UPDATE):
тест-блок ровно один день и обязательно с `id` (на него ссылаются), тест-блок
не может иметь свой `sourceTestId`, `sourceTestId` обязан ссылаться на
существующий блок, это должен быть `kind = "test"`, не сам блок и тест должен
заканчиваться строго раньше начала периода; два блока с одинаковым `id`
неоднозначны — тоже `400`. Терпимое чтение уже сохранённого определения ничего
из этого не требует: битая ссылка просто перестаёт учитываться.

Применение и проверка (как у прошлых миграций):

```powershell
psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/40_plan_block_id.sql
psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/zz_verify.sql
```

`zz_verify.sql` проверяет колонку и частичный индекс (`timeline_plan_block_*`),
`schema_current.sql` содержит их сразу, `SchemaVerifier` требует оба объекта
на старте приложения, а `bootstrap.ps1`/`bootstrap.sh` проверяют колонку после
загрузки снимка. Миграция идемпотентна: `ADD COLUMN IF NOT EXISTS` +
`CREATE INDEX IF NOT EXISTS`.

## Миграция 43: чистка прохождений «из будущего»

`43_future_instances_cleanup.sql` — обязательная миграция для баз, где уже
успели поработать пациенты: она убирает строки, созданные прежним генератором
прохождений на будущие дни.

**Что было.** Клиент запрашивает `GET /api/surveys?from=сегодня&to=сегодня+3`
(диапазон нужен офлайн-кэшу мобильного приложения), а генератор разворачивал
расписание назначения **на каждую дату окна**. На каждый будущий день
появлялась строка `surveys.survey_instances` со `started_at` этого будущего
дня — например, первое прохождение пациента датировано 25 ноября при
сегодняшнем 22-м. Кабинет врача и история показывали прохождение, которого ещё
не было, `first_passed_at` уезжало в будущее, а завершение такой карточки
писалось будущим временем (`completed_at >= started_at`).

**Что стало.** Генератор создаёт прохождение только на сегодняшний день в зоне
расписания назначения и только на слоты, время которых уже наступило
(`SurveyInstanceGenerator.dueStarts`): `started_at` не бывает в будущем ни
датой, ни временем. Будущие слоты — это расписание назначения
(`survey_assignments` + `survey_assignment_schedules`, подсказка
`recommendedTime` в «Моих опросах»), и в `survey_instances` они не пишутся.
Идемпотентность не изменилась: уникальный индекс
`(user_id, template_id, started_at)` по-прежнему не даёт создать второй
экземпляр того же слота.

**Что делает миграция:**

1. Удаляет «не состоявшиеся» прохождения из будущего — `status = 'active'`,
   `completed_at IS NULL`, `started_at > now()`, `questions_answered = 0` и
   ни одного ответа/прогона оценки. Это ровно те карточки, которые генератор
   создал заранее, а пациент не открывал: факта прохождения за ними нет.
2. Удаляет их снимки вопросов (`survey_instance_questions`): внешний ключ —
   `ON DELETE RESTRICT`, поэтому дочерние строки удаляются первыми. Снимки
   восстанавливать не нужно — они строятся из опубликованной версии шаблона и
   создадутся заново, когда прохождение на этот день действительно появится.
3. **Не трогает** завершённые (`completed`), начатые с ответами (`partial`),
   брошенные (`abandoned`), историю, шаблоны, назначения и расписания.
4. Будущие строки с **реальной активностью** (ответы, прогоны оценки,
   `completed_at`) **не удаляет и не переводит в `abandoned`**: это
   записанный факт (пациент мог ответить на карточку, созданную заранее), а
   перевод в `abandoned` стёр бы реальный ответ из сводок; сдвигать
   `started_at` тоже нельзя — это уникальный ключ. Такие строки только
   перечисляются в `NOTICE` («оставлено будущих прохождений с активностью»),
   в кабинет врача они не попадают до наступления своего времени
   (`ClinicianService` отбирает `started_at <= now()`), а генератор больше
   таких строк не создаёт.
5. Отдельной связи «прохождение → расписание» в схеме нет: у
   `survey_instances` только `assignment_id` (FK на назначение), поэтому
   «снять связь с `assignment_schedules`» не требуется — удаляется само
   прохождение, назначение остаётся активным и сгенерирует карточку в свой
   день.

Идемпотентность: повторный прогон удаляет 0 строк и ничего не меняет.
DDL нет — миграция только данные, поэтому `SchemaVerifier` новых объектов не
требует (диапазон проверки — «миграции 16–44»), `schema_current.sql`
пересобирать не обязательно (схема не меняется), `zz_verify.sql` проверяет,
что «не состоявшихся» будущих прохождений не осталось
(`future_instances_cleanup`).

Применение и проверка:

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/43_future_instances_cleanup.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/43_future_instances_cleanup.sql
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/zz_verify.sql
```

Проверка после применения (должно быть 0 строк):

```sql
SELECT count(*) FROM surveys.survey_instances i
 WHERE i.status = 'active' AND i.completed_at IS NULL
   AND i.started_at > now() AND i.questions_answered = 0
   AND NOT EXISTS (SELECT 1 FROM surveys.survey_instance_questions q
                    JOIN surveys.answers a
                      ON a.instance_question_id = q.id
                     AND a.template_question_id = q.template_question_id
                   WHERE q.instance_id = i.id)
   AND NOT EXISTS (SELECT 1 FROM surveys.survey_instance_score_runs r
                    WHERE r.instance_id = i.id);
```

## Миграция 44: согласие пациента на добавление врача

`44_clinician_patient_consent.sql` — режим «запрос → подтверждение». До неё
`POST /api/clinician/patients/{id}/mine` сразу создавал действующую связь:
врач видел карточку, прохождения, ответы, статистику, назначал опросы и писал
заметки, а пациент об этом не узнавал. Теперь добавление в «Мои пациенты» —
это **запрос**, и доступ открывает только **согласие пациента**.

Миграция меняет одну существующую таблицу (`users.clinician_patients`) и
CHECK ленты; новой таблицы запросов нет — одна пара «врач + пациент» это и
есть одна связь с текущим состоянием:

1. **`status text NOT NULL DEFAULT 'accepted'`** — `pending` / `accepted` /
   `declined` (CHECK `clinician_patients_status_check`). `DEFAULT 'accepted'` —
   это и есть **backfill**: все строки, существовавшие до согласия, были
   действующими связями, и PostgreSQL заполняет их при добавлении колонки
   (`ADD COLUMN … NOT NULL DEFAULT`), поэтому отдельного `UPDATE` не нужно и
   повторный прогон ничего не переписывает. Тот же дефолт оставляет прежний
   смысл SQL-сидам и тестам; API всегда пишет статус явно (`pending` в
   `POST .../mine`).
2. **`id uuid NOT NULL DEFAULT gen_random_uuid()`** + уникальный индекс
   `users.idx_clinician_patients_request_id` — публичный `requestId`: по нему
   пациент подтверждает или отклоняет запрос
   (`POST /api/patients/doctor-requests/{id}/approve|decline`). Id не меняется
   при повторной отправке запроса: это одна и та же связь. Первичный ключ
   остаётся прежним (пара «врач + пациент») — `id` только адресует запрос в
   API.
3. **`requested_at timestamptz NOT NULL DEFAULT now()`** — когда врач отправил
   запрос. У существующих строк заполняется `added_at` (та же дата): backfill
   выполняется только при создании колонки (`DO`-блок), поэтому повторное
   применение не переписывает `requested_at` новых запросов.
4. **`responded_at timestamptz NULL`** — когда пациент ответил. `NULL` —
   ответа ещё нет (или связь существовала до согласия). «Пациент у врача с …»
   = `coalesce(responded_at, added_at)`.
5. **`requested_by_account_id uuid NULL REFERENCES users.accounts(id)
   ON DELETE SET NULL`** — кто отправил запрос (сейчас всегда аккаунт врача);
   у существующих строк заполняется `clinician_account_id`.
6. **`users.idx_clinician_patients_patient_status (patient_id, status)`** —
   запросы пациента: «Мои врачи» (accepted + pending) и «Запросы ко мне»
   (pending). Список врача идёт по префиксу первичного ключа, отдельный
   индекс по «врач + status» не нужен.
7. **CHECK `clinician_history_event_type_check`** пересоздаётся (как в
   миграции 33) с новыми типами событий ленты: `patient_requested`,
   `patient_accepted`, `patient_declined`, `patient_unlinked`.
   `patient_added` остаётся в наборе: старые события читаются и после
   миграции, а CHECK обязан пропускать уже записанные строки.

Чего миграция **не** делает: не удаляет и не переписывает существующие связи
(они становятся `accepted`), не трогает `users.clinician_hidden_patients`
(deprecated) и таблицы заметок/приёмов — доступ к ним закрывает API (`403`), а
не схема, поэтому после подтверждения врач снова видит свои заметки; не
создаёт событий задним числом.

Идемпотентность: `ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT EXISTS`,
CHECK — по `pg_constraint`; backfill `requested_at` — только при создании
колонки, `requested_by_account_id` — `UPDATE` только по `NULL`. Повторный
прогон ничего не меняет и не падает.

Применение и проверка:

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/44_clinician_patient_consent.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/44_clinician_patient_consent.sql
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/zz_verify.sql
& $psql -U postgres -d healthdiary_test -v ON_ERROR_STOP=1 -f db/migrations/zz_verify.sql
```

Проверка после применения:

```sql
SELECT status, count(*) AS links, count(responded_at) AS answered,
       count(requested_by_account_id) AS with_author
  FROM users.clinician_patients GROUP BY status;
```

Ожидаемо: у существующих связей `status = 'accepted'`, `with_author` = числу
строк (backfill автора), `answered` = 0 (ответа не было). `zz_verify.sql`
проверяет блоки `clinician_consent_columns`, `clinician_consent_objects`,
`clinician_consent_request_id_unique`, `clinician_consent_status_check`,
`clinician_consent_status_values`, `clinician_consent_history_check`,
`clinician_consent_pending_dates`.

Снимок `db/schema_current.sql` уже содержит результат миграции 44 (колонки,
CHECK, индексы и FK `requested_by_account_id`) — пустую базу домойдать не
нужно. `SchemaVerifier` требует колонки миграции 44 и оба индекса, поэтому
недомигрированная база не поднимется (`миграции 16–44`).

Документация контрактов (что видит врач до/после подтверждения, эндпоинты
пациента) — `backend-platform/README.md`, раздел «Согласие пациента на
добавление врача (миграция 44)».

## Снимок схемы: `schema_current.sql`

`schema_current.sql` — **полный снимок схемы после миграций 16–41** и
**источник схемы для пустой базы**: именно он создаёт схему с нуля, потому что
базовых таблиц (`users.users`, `surveys.survey_templates`, …) нет ни в одной
миграции. Миграции описывают **изменения уже работающей базы**: `01`–`15` —
историческая миграция с базовой схемы, `16`–`41` — доработки поверх неё. После
каждой новой миграции снимок нужно пересобирать из живой БД (`pg_dump
--schema-only --no-owner --no-privileges`), иначе «поднять сервер с нуля» будет
нечем.

Миграции 42 и 43 меняют только данные (DDL в них нет), поэтому снимок от них не
устаревает: пустая база из `schema_current.sql` сразу пригодна для работы, а
чистка «прохождений из будущего» на пустой базе и так нечего делать.

Снимок не заменяет миграции для работающей базы: на базу с данными он не
накатывается (объекты создаются с нуля и уже существуют), её обновляют
миграциями.

Миграция 42 меняет **только данные** (`surveys.survey_question_options`) и DDL
не содержит, поэтому снимок схемы от неё не меняется и по-прежнему описывает
состояние после миграций 16–41. Работающую базу при этом обновляют до 42:
иначе у опубликованных опросов с вопросом «Да/Нет» в проекции останутся пустые
подписи вариантов.

Дамп обновлён **22.11.2026** из живой БД (`pg_dump --schema-only --no-owner
--no-privileges`, PostgreSQL 18.4, UTF-8 без BOM). В нём есть объекты миграций
16–41: `surveys.answers.client_id` (+ уникальный `idx_answers_client_id`),
`users.credentials`, `users.sessions.token_hash`, `users.patient_profiles`,
`patient_diseases`, `patient_medications`, `users.accounts.email_hash` (+
`idx_accounts_email_hash`), `surveys.survey_access_codes`, уникальные индексы
`one_active_assignment_per_patient_template` и
`one_instance_per_patient_template_start`, а также `survey_schedule_times`,
`media_assets`, триггеры и функции, миграция 23:
`surveys.survey_templates.public_id` (UNIQUE, DEFAULT
`nextval('surveys.survey_public_id_seq')`, последовательность с `111111`),
CHECK `survey_templates_access_level_check (access_level IN ('public','closed'))`,
таблицы `surveys.clinician_survey_grants` и `surveys.clinician_favorites` с
индексами, миграция 24: `users.doctor_profiles`,
`surveys.clinician_patient_notes` (+ `idx_clinician_notes_patient_time`),
`surveys.clinician_patient_visits`, миграция 25:
`surveys.clinician_patient_notes.next_visit_date` (`date`, NULL) с комментарием
колонки, миграция 26: `helper.kb_file_formats`, `helper.kb_documents`
(+ `survey_template_id`), `helper.kb_chunks` с генерируемой колонкой `tsv`
(`to_tsvector('russian', …) STORED`) и GIN-индексом по ней, миграция 27:
`surveys.v_survey_card`, миграция 28: `users.users.name_hash` / `surname_hash`
и частичные индексы `idx_users_name_hash` / `idx_users_surname_hash`, миграция
29: `surveys.answers.author_account_id` / `source`, миграции 30–31:
`users.clinician_hidden_patients`, `users.clinician_patients`,
`users.clinician_history` с индексами, миграции 32–33: индексы статистики и
CHECK события `survey_removed`, миграция 34: `users.admin_audit_log` с
`idx_admin_audit_created_at`, миграция 35: `repeat_mode`, `repeat_cycle_days`,
`repeat_low_score_percent`, `repeat_type` с CHECK-ограничениями, миграция 36:
`users.idx_admin_audit_actor` и `surveys.idx_instances_repeat_completed`,
миграции 37–38: `surveys.patient_notifications` с индексами, след архивации
шаблона (`archived_at`, `archive_reason`, `archived_by_account_id`,
`survey_assignments.ended_at`) и `repeat_low_score_absolute` (0–1000 или NULL)
с CHECK `survey_templates_repeat_low_score_absolute_check`, миграция 39:
значение `review` в CHECK `survey_instances_repeat_type_check`, миграция 40:
`surveys.survey_instances.plan_block_id` с частичным индексом
`surveys.idx_instances_plan_block` и комментариями колонки и индекса, миграция
41: схема `ops` и таблица `ops.telemetry_errors` (отчёты об ошибках мобильного
приложения) с CHECK `telemetry_errors_kind_check`, тремя индексами
(`idx_telemetry_errors_received_at`, `idx_telemetry_errors_kind_received_at`,
`idx_telemetry_errors_client_received_at`) и комментариями таблицы, колонок и
индексов.

Применять **только на пустую** БД (дамп создаёт объекты с нуля). Схема без
строк справочников — половина дела: вторым шагом идёт `db/reference_data.sql`
(см. раздел «Справочники для пустой базы»). Готовая команда — `db/bootstrap.ps1` /
`db/bootstrap.sh` (см. «Быстрый старт»), вручную то же самое:

```powershell
$env:PGPASSWORD = '<пароль>'
createdb -U postgres healthdiary_schema_check
psql -U postgres -d healthdiary_schema_check -v ON_ERROR_STOP=1 -f db/schema_current.sql
psql -U postgres -d healthdiary_schema_check -v ON_ERROR_STOP=1 -f db/reference_data.sql
dropdb -U postgres healthdiary_schema_check
```

Проверено (22.11.2026, свежая база через `db/bootstrap.ps1` из снимка после
миграции 41): на пустой БД снимок загружается без ошибок, а состав объектов
совпадает с живой БД 1:1 — 71 таблица, 7 представлений, 187 индексов, 5 триггеров,
45 функций, расширения `pgcrypto`/`plpgsql`, схемы `helper`/`ops`/`public`/
`surveys`/`users`; справочники — 16 таблиц, 89 строк; проверка `bootstrap` видит
19 требуемых таблиц и 20 колонок миграций 16–41. Метакоманды `\restrict`/
`\unrestrict` и `SET transaction_timeout` (PostgreSQL 17) из снимка убраны,
поэтому файл загружается psql 13+ и требует сервер PostgreSQL 12+; проверено на
18.4. На существующую базу с данными его накатывать нельзя: работающую базу
переводят на новую схему миграциями `16`–`41` (и следующими), а не снимком.
Временная база после проверки удалена.

## Тестовая база для интеграционных тестов

`integrationTest` (`.\gradlew.bat integrationTest --no-watch-fs` из
`backend-platform`) запускает реальный Spring-контекст и PostgreSQL: тест
`AuthProfileIT` регистрирует, логинит и удаляет аккаунты. Поэтому он идёт под
профилем `test` (`backend-platform/src/test/resources/application-test.properties`)
и пишет **только в базу `healthdiary_test`** — рабочая `DB` не затрагивается.

Подготовка базы (один раз; схема из снимка + справочники, без демо-данных):

```powershell
.\db\bootstrap.ps1 -Database healthdiary_test
```

```bash
./db/bootstrap.sh -d healthdiary_test
```

Запуск:

```powershell
cd backend-platform
.\gradlew.bat integrationTest --no-watch-fs
```

- `application-test.properties` задаёт `spring.datasource.url=jdbc:postgresql://localhost:5432/healthdiary_test`,
  `DB_USER`/`DB_PASSWORD` по умолчанию (`postgres`/`12345`), тестовые ключи
  `app.crypto.key`/`app.crypto.email-hash-key` (**тестовые** константы из
  репозитория, не секреты: ими подписаны только выдуманные аккаунты IT),
  `app.schedule.timezone=Europe/Moscow`, springdoc выключен;
- `backend-platform/.env` в тестах **не импортируется** — импорт объявлен только
  в dev-профиле, поэтому ключи машины на тесты не влияют;
- адрес можно перенаправить на другую машину/порт переменной `TEST_DB_URL`
  (имя базы должно остаться тестовым: тест откажется работать с адресом,
  оканчивающимся на `/DB`);
- если базы нет, контекст не поднимется: `SchemaVerifier` напишет
  «База данных недоступна: …» и укажет URL — это ожидаемо, создайте базу
  bootstrap'ом;
- после прогона база остаётся пустой по данным: аккаунты тест удаляет сам,
  сессии уходят каскадом; справочники (89 строк) остаются — они нужны
  приложению. Удалить базу целиком: `dropdb -U postgres healthdiary_test`
  (дальше `integrationTest` снова потребует bootstrap).
- если база поднималась до v176 (снимком «после миграций 16–22»), её нужно
  домойдать миграцией 23 — `psql -f db/migrations/23_survey_public_access.sql`
  — иначе `SchemaVerifier` не пустит контекст: нет `public_id` и таблиц
  доступа врача;
- если база поднималась до v194 (снимком «после миграций 16–23»), её нужно
  домойдать миграцией 24 —
  `psql -f db/migrations/24_clinician_profile_notes.sql` — иначе в контексте
  не будет `users.doctor_profiles`, `surveys.clinician_patient_notes` и
  `surveys.clinician_patient_visits`;
- базы, поднятые снимком «после миграций 16–24», нужно домойдать миграциями
  25 (`25_note_next_visit_date.sql`) и 26 (`26_kb_documents.sql`); без 26
  `SchemaVerifier` не пустит контекст из-за отсутствия `helper.kb_*`;
- базы, поднятые снимком «после миграций 16–28» (в том числе свежий
  `bootstrap`), нужно домойдать миграцией 31
  (`psql -f db/migrations/31_clinician_patients.sql`): снимок под неё не
  пересобирался, а `SchemaVerifier` требует `users.clinician_patients`,
  `users.clinician_history` и их индексы. То же для рабочей `DB` — миграция
  31 уже применена к локальным `DB` и `healthdiary_test`;
- с миграции 34 (`34_superadmin.sql`) `SchemaVerifier` требует ещё
  `users.admin_audit_log` и `users.idx_admin_audit_created_at`: без них панель
  супер-администратора не работает (журнал пишется в той же транзакции, что и
  удаление). Миграция уже применена к локальным `DB` и `healthdiary_test`;
  интеграционный тест панели — `backend-platform/src/test/java/org/backend/SuperAdminIT.java`;
- с миграции 40 (`40_plan_block_id.sql`, v257) `SchemaVerifier` требует
  `surveys.survey_instances.plan_block_id` и индекс
  `surveys.idx_instances_plan_block`: по ним генератор записывает блок плана, а
  блок периода с `sourceTestId` находит ответы тестирования. Миграция уже
  применена к локальным `DB` и `healthdiary_test`; идемпотентность проверяет
  `backend-platform/src/test/java/org/backend/service/PlanBlockIdMigrationIT.java`
  (применяет файл миграции дважды);
- с миграции 41 (`41_telemetry_errors.sql`) `SchemaVerifier` требует
  `ops.telemetry_errors` и три индекса телеметрии
  (`ops.idx_telemetry_errors_received_at`, `…_kind_received_at`,
  `…_client_received_at`): без таблицы приём отчётов об ошибках мобильного
  приложения отвечал бы 500 «relation не существует». Миграция уже применена к
  локальным `DB` и `healthdiary_test`; идемпотентность проверяет
  `backend-platform/src/test/java/org/backend/service/TelemetryMigrationIT.java`
  (применяет файл миграции дважды), поведение приёма —
  `backend-platform/src/test/java/org/backend/TelemetryErrorsIT.java`;

Тесты не создают схему сами и не делают `@Transactional`-откат: тест ходит в
HTTP-эндпоинты, поэтому каждый шаг — отдельная транзакция сервера.

## Что создаём и почему именно так

### Новые таблицы (21)

| Таблица | Роль | Почему не обойтись колонкой |
|---|---|---|
| `access_levels` | уровни доступа | UI присылает `all, organization, link, groups`; в старом CHECK их не было |
| `assignment_policies` | `meta.assignment` | политике аудитории не было места вообще |
| `schedule_modes` | режимы расписания | нужен `times` — «несколько раз в день» |
| `missing_policies` | политика пропусков | `requireAll` (UI) ≠ `require_all` (БД) |
| `rights_statuses` | права на методику | коды UI: `unchecked, permission-needed, public-domain` |
| `formula_modes` | режимы формулы и агрегации | `weightedMean` не был предусмотрен; один справочник на профиль и шкалы |
| `reverse_modes` | обратное кодирование | добавлен `per_option` — reverse отдельного варианта |
| `scoring_modes` | как считается вопрос | три разных способа были в одном CHECK |
| `question_type_aliases` | `single→choice`, `likert→likert` | переименовывать коды опасно; новый тип = строка |
| `category_labels` | подписи категорий | конструктор присылает «Неврология», а не `neuro` |
| `import_sources` | журнал импортов: `payload`, `digest` | без него повторный импорт создаёт дубликаты |
| `id_map` | исходный ID → UUID | целые ID нельзя «превратить» в UUID без потери ссылок |
| `edge_origins` | `authored` / `generated` | сгенерированные рёбра разделов нельзя импортировать как нарисованные |
| `survey_question_scoring` | коэффициент, вкл/выкл, reverse, границы — **на вопрос** | в старой модели это существовало только внутри элемента субшкалы |
| `formula_refs` | `Q1` → конкретный вопрос | текстовую формулу нельзя проверить FK |
| `survey_schedule_times` | несколько времён в день | одна колонка `time_of_day` не вмещает `times[]` |
| `media_owner_kinds` | типы владельцев файлов | справочник вместо CHECK |
| `media_assets` | метаданные файлов | Base64 в БД ломает бэкапы и кеш |
| `definition_changes` | журнал изменений конфигурации | изменения порогов и весов должны быть прослеживаемы |
| `respondent_kinds` | `meta.respondent` | кто заполняет опрос: пациент, врач или смешанно |
| `survey_access_codes` | код доступа к опросу (часть 19) | у одного опроса может быть несколько кодов, у каждого — свой срок и лимит использований; колонкой в `survey_templates` это не выразить |

Тринадцать из них — справочники и таблицы соответствий на 5–10 строк: они
заменяют закрытые CHECK и не содержат бизнес-данных.

### Ключевое решение: слой `definition`

`surveys.survey_template_versions.definition` хранит объект `survey` из экспорта
**как есть** (`meta`, `sections`, `questions`, `rules`), а нормализованные таблицы
становятся его проекциями.

Причина: конструктор по соглашению проекта сохраняет неизвестные поля без потерь
(`CONTEXT.md`, разделы 6 и 6.3). В строгой схеме любое новое поле UI исчезает при
импорте. С payload-слоем:

- новое поле конструктора появляется в JSON → сразу сохраняется, миграция не нужна;
- когда поле начинает участвовать в запросах — добавляется колонка и бэкфилл;
- `definition_schema` задаёт версию JSON-схемы: миграции внутри JSON делает код, не DDL.

### Новые колонки, закрывающие известные пробелы

| Объект | Колонка | Что закрывает |
|---|---|---|
| версия | `definition`, `definition_schema`, `definition_digest`, `normalized_at` | сохранение JSON и контроль синхронизации проекций |
| версия | `instruction`, `category_label`, `extra`, `updated_at` | инструкция, подпись категории, неизвестные поля |
| шаблон | `tags`, `instruction`, `category_label`, `assignment_policy`, `extra` | `meta.tags` и аудитория не имели места |
| шаблон и версия | `respondent_code` | `meta.respondent`: кто заполняет опрос; версия хранит значение редакции |
| вопрос | `is_required`, `instruction`, `display_config`, `image_media_id` | обязательность, пояснение, VAS/шаг/подписи, картинка |
| вариант | `is_hidden`, `visibility_rule` | `optionHidden`, `optionVisibility` |
| переход | `origin`, `group_ref`, `is_general_exit`, `condition_branch_true` | `generatedSectionSequence`, `sectionGroupId`, `isFromTop`, ветки условия |
| профиль | `is_enabled`, `formula_mode`, `formula_text`, `normalization` | выключенный подсчёт, режим, нормировка |
| шкала | `weight`, `normalization`, `formula_text` | вес субшкалы (`raw × weight`) |
| расписание | `extra`; `time_of_day` синхронизируется с `survey_schedule_times` | режим `times` |

### Осознанные решения

- **Коды не переименовываются.** Старые значения остаются валидными строками
  справочника (`is_legacy = true`), переименование делает `question_type_aliases`
  на стороне импортёра. Это дешевле и обратимее.
- **`NULL` вместо `0`.** `survey_option_scores.numeric_value` теперь может быть
  `NULL` = «балл не задан». На этом различии держится проверка публикации в
  `scoring-engine.js`.
- **`definition_changes` без FK на версию.** Журнал должен переживать удаление
  версии; FK превратил бы каскадное удаление в ошибку.
- **Статусы версии (`draft/published/…`) остались CHECK.** Короткий устойчивый
  словарь, который не приходит из UI; выносить его в таблицу — шум.
- **Идемпотентность рантайма — индексами.** Миграция 20 добавляет два
  уникальных индекса: одно активное назначение на пару «пациент + шаблон» и
  одно прохождение на «пациент + шаблон + дата (UTC)». На них опирается
  `ON CONFLICT DO NOTHING` серверного генератора прохождений: повторный запрос
  за день не создаёт дубль и не перезаписывает завершённое прохождение.
  Без индекса проверка «а нет ли уже такого» в коде оставляла бы гонку двух
  параллельных запросов.
- **Уникальность прохождения — по времени начала, не по дате (миграция 21).**
  Индекс «одно прохождение на календарную дату» мешал режиму `times`
  (несколько раз в день): второй опрос за те же сутки конфликтовал с ним.
  Замена — уникальный индекс `one_instance_per_patient_template_start` по
  `(user_id, template_id, started_at)`: `started_at` уже содержит и дату, и
  время, поэтому идемпотентность генератора сохраняется (тот же момент второй
  раз не вставляется), а 09:00 / 14:00 / 20:00 дают три разные строки.
  Замечание: индекс не защищает от «сдвига» времени расписания — если у
  назначения изменить `time_of_day`, прохождение по новому времени появится;
  сейчас расписание меняется только вместе с новым назначением.
- **Сессии хранят хеш токена, а не токен (миграция 22).** `users.sessions.token`
  переименована в `token_hash` и содержит `sha256(Bearer-токен)` в hex (64
  символа). Токен нужен серверу только для сравнения, поэтому открытый текст
  в БД был лишним риском: чтение базы (SQL-инъекция, утёкший бэкап, доступ
  разработчика) давало живые сессии всех пользователей без пароля
  (аудит F-05). Хеш не солится и не HMAC — токен и так 32 случайных байта
  `SecureRandom`, а поиск идёт по первичному ключу. **Миграция удаляет все
  существующие строки сессий**: в них лежат сами токены, и после правки
  сервер ищет сессию по хешу, поэтому старые записи уже не находятся. Все
  выданные ранее токены перестают действовать — мобильное приложение и
  браузерный конструктор требуют повторного входа (демо-аккаунты
  перелогиниваются обычным способом). Ранее выданные бэкапы тоже содержат
  токены открытым текстом — их стоит считать скомпрометированными.

## Что намеренно НЕ входит

1. **API/импортёр.** Миграция создаёт хранилище, но не пишет в него JSON.
2. **`answers.instance_id`** (денормализация для аналитики) — отдельный шаг с
   бэкфиллом на живых данных.
3. **RLS и права доступа** — зависят от внешнего провайдера аутентификации.
4. **Неизменяемость дочерних таблиц** опубликованной версии (вопросы, варианты,
   переходы). Сейчас защищено только поле `definition`; расширение — после
   согласования инварианта «одна версия = одна редакция».
5. **`users.*` и `helper.*`** — не менялись.

## Откат

Миграция аддитивная, кроме части 13.

1. Восстановите удалённые CHECK из вывода `00_preflight.sql` (запрос 3).
2. Удалите FK, созданные в части 13 (список — в `zz_verify.sql`, блок `fkeys`).
3. Для части 15 удалите FK на `respondent_kinds`, иначе `DROP TABLE` не пройдёт:

```sql
ALTER TABLE surveys.survey_templates
  DROP CONSTRAINT IF EXISTS survey_templates_respondent_fk;
ALTER TABLE surveys.survey_template_versions
  DROP CONSTRAINT IF EXISTS survey_template_versions_respondent_fk;
```

4. Удалите новые объекты в обратном порядке:

```sql
DROP VIEW  IF EXISTS surveys.v_schedule_full, surveys.v_version_readiness,
                       surveys.v_broken_formula_refs, surveys.v_question_scoring,
                       surveys.v_unknown_question_types, surveys.v_import_overview;
DROP TABLE IF EXISTS surveys.definition_changes, surveys.respondent_kinds,
                     surveys.formula_refs,
                     surveys.survey_schedule_times, surveys.survey_question_scoring,
                     surveys.media_assets, surveys.media_owner_kinds,
                     surveys.id_map, surveys.import_sources;
DROP TABLE IF EXISTS surveys.edge_origins, surveys.category_labels,
                     surveys.question_type_aliases, surveys.scoring_modes,
                     surveys.reverse_modes, surveys.formula_modes,
                     surveys.rights_statuses, surveys.missing_policies;
DROP TABLE IF EXISTS surveys.schedule_modes, surveys.assignment_policies,
                     surveys.access_levels;
```

Колонки можно оставить: они аддитивные и не мешают старому коду.

## Что нужно от вас перед запуском

1. Вывод `00_preflight.sql` (или `pg_dump --schema-only`). Миграция написана под
   схему **из сводки**; если реальные имена отличаются, файл остановится на
   `assert_base_schema()` — это безопасно, всё в транзакции, данные не пострадают.
2. Подтверждение, что `survey_template_questions` действительно имеет
   `UNIQUE (id, template_version_id)`: на этом стоит составной FK в частях 07 и 09.

## Шифрованные бэкапы

`db/backup-encrypted.ps1` — `pg_dump` + AES-256-CBC + HMAC-SHA256
(Windows PowerShell 5.1 / .NET Framework, внешние утилиты не нужны).

```powershell
$env:PGPASSWORD  = "<пароль БД>"
$env:BACKUP_KEY  = "<base64, 32 байта>"
.\db\backup-encrypted.ps1 -Output ..\backups

# расшифровка
.\db\backup-encrypted.ps1 -Decrypt ..\backups\healthdiary_20261024_144153.hdbackup -OutFile restore.sql
```

Если execution policy запрещает скрипты:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\db\backup-encrypted.ps1 -Output ..\backups
```

Формат `.hdbackup`: `HDBAK1 | IV(16) | HMAC-SHA256(32) | AES-256-CBC`.
HMAC считается по `IV||ciphertext` (encrypt-then-MAC). Ключ `BACKUP_KEY`
не хранится в репозитории; при смене ключа старые бэкапы не расшифруются.
