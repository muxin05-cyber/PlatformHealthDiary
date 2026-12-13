# HealthDiary · план backend API для конструктора опросов

Основание: код конструктора v136 и адаптивная схема БД из `db/migrations/`.
Документ описывает **контракт**, а не реализацию: серверного кода в проекте нет.

## 0. Общие принципы

| Решение | Почему так |
|---|---|
| Префикс `/api/v1` | конструктор живёт как статика без сборки; менять контракт придётся эволюционно |
| Сессия в `HttpOnly` cookie + CSRF-токен | в браузере уже есть `sessionStorage`-плумбинг (`healthdiary_auth_v1`), но пароль не должен ходить в JS |
| Роли: `survey_architect`, `analytics_viewer` | UI-роли `creator`/`analytics` мапятся на `users.account_roles` |
| Ошибки единым форматом | UI показывает `showToast`; нужен один разбор |
| `If-Match` на изменении черновика | автоперезапись конструктора иначе затирает правки друг друга |
| Единица работы — **версия**, а не опрос | `survey_templates` = идентичность, `survey_template_versions` = редакция |

Формат ошибки:

```json
{ "error": { "code": "validation_failed", "message": "3 ошибки в настройках подсчёта",
             "issues": [{ "code": "no-scoreable-questions", "level": "error",
                          "path": "scoring", "message": "…" }] } }
```

Коды HTTP: `400` плохой запрос, `401` не аутентифицирован, `403` нет роли,
`404` нет объекта, `409` конфликт версии/`If-Match`, `422` бизнес-валидация,
`429` лимит, `500`.

---

# Группа A — блокирующие

Без них конструктор не может сохранить ни одного опроса. Это MVP тестирования
с реальными пользователями.

## A1. Аутентификация и роль

| Метод | Путь | Назначение |
|---|---|---|
| `POST` | `/api/v1/auth/register` | регистрация (форма `#registerForm`: имя, фамилия, e-mail, пароль) |
| `POST` | `/api/v1/auth/login` | вход с ролью (`login.html?role=creator|analytics`) |
| `POST` | `/api/v1/auth/logout` | выход (`logoutUser`) |
| `GET` | `/api/v1/auth/me` | кто я и какие роли — гейт `selectRole` в `app-auth-and-roles.js:200` |

`POST /auth/register`
```json
{ "firstName": "Павел", "lastName": "Иванов", "email": "p@clinic.ru",
  "password": "…", "role": "survey_architect" }
```
→ `201 { "accountId", "roles": ["survey_architect"] }`

`POST /auth/login`
```json
{ "email": "…", "password": "…", "role": "creator" }
```
→ `200 { "accountId", "displayName", "roles": ["survey_architect"], "csrfToken" }`

Таблицы: `users.users`, `users.accounts`, `users.account_roles`.
Правило: `role=creator` → `survey_architect`, `role=analytics` → `analytics_viewer`;
роль из запроса только **проверяется**, но не выдаётся.

`GET /auth/me` → `200 { "accountId", "displayName", "roles": [], "patientIds": [] }`.

## A2. Список и карточки опросов

| Метод | Путь | Назначение |
|---|---|---|
| `GET` | `/api/v1/surveys` | дашборд «Мои опросы» (`renderDashboard`, `surveyCard`) |

Query: `?status=all|active|draft&q=&page=&limit=`
→
```json
{ "items": [ { "id": "uuid", "title": "…", "description": "…", "category": "Неврология",
               "icon": "leaf", "status": "draft", "questions": 9, "sections": 3,
               "updatedAt": "2026-10-22T12:00:00Z", "versionId": "uuid" } ],
  "total": 12 }
```
Таблицы: `survey_templates` + последняя версия. `status` в UI — `draft|active`
(`surveyCard`), на сервере `versions.status` (`active` → `published`).

## A3. Открыть опрос в конструкторе

`GET /api/v1/surveys/{templateId}` → полное определение, совместимое с
`editSurvey()` (объект `{id, meta, sections, questions, rules, status, updatedAt}`):

```json
{ "id": "uuid", "versionId": "uuid", "versionNumber": 3,
  "status": "draft", "definitionDigest": "sha256…",
  "meta": { "title": "…", "category": "Неврология", "access": "link",
            "respondent": "clinician",
            "schedule": { "mode": "times", "times": ["09:00","14:00"] },
            "scoring": { "enabled": true, "formulaMode": "sum",
                         "normalization": { "enabled": false }, "scales": [], "cutoffs": [] },
            "methodology": { "code": "MoCA", "rightsStatus": "unchecked" } },
  "sections": [ { "id": 1, "title": "…", "description": "", "collapsed": false } ],
  "questions": [ { "id": 1, "sectionId": 1, "x": 80, "y": 100, "text": "…",
                   "type": "single", "options": ["Да","Нет"],
                   "optionWeights": [1,0], "required": false, "image": null } ],
  "rules": [ { "id": 1, "from": 1, "to": 2, "answer": "Да",
               "optionIndex": 0, "isFromTop": false, "kind": "normal" } ] }
```

Источник: `survey_template_versions.definition` (payload). Проекции
(`questions`, `options`, `transitions`) сервер отдаёт только если
`definition = '{}'` — то есть для данных, импортированных без payload.

## A4. Создание опроса из мастера

`POST /api/v1/surveys` — принимает тот же объект, что сейчас кладётся в
`healthdiary_builder_payload_v1`:

```json
{ "meta": { … }, "sections": [ … ], "questions": [ … ], "rules": [] }
```
→ `201 { "id", "versionId", "versionNumber": 1, "definitionDigest", "status": "draft" }`

Сервер обязан: создать `survey_templates` + `survey_template_versions(status='draft')`,
записать `definition`, посчитать digest
(`surveys.refresh_definition_digest`), заполнить проекции, сохранить `id_map`
по `meta.nextQuestionId` не нужно — ID живут внутри JSON.
`meta.respondent` (`patient` / `clinician` / `mixed`) проецируется в
`survey_templates.respondent_code` и `survey_template_versions.respondent_code`.

## A5. Сохранение черновика

`PUT /api/v1/surveys/{templateId}/draft`

Заголовки: `If-Match: <definitionDigest>`, `Content-Type: application/json`,
`Idempotency-Key: <uuid>` (опционально).

Тело — полное определение (`meta`, `sections`, `questions`, `rules`).

| Код | Когда |
|---|---|
| `200` | сохранено, вернулся новый `definitionDigest` |
| `409` | digest не совпал — опрос правили в другой вкладке |
| `422` | структурно невалидное определение (см. A7) |

Ключевое отличие от нынешнего `saveSurvey()`: **публикация не создаёт новую
версию молча**. Правка черновика идёт в ту же версию, публикация — в A6.

## A6. Публикация и пауза

| Метод | Путь | Назначение |
|---|---|---|
| `POST` | `/api/v1/surveys/{templateId}/publish` | `toggleSurveyStatus` → `active` |
| `POST` | `/api/v1/surveys/{templateId}/unpublish` | `toggleSurveyStatus` → `draft` |

`POST …/publish` → `200 { "versionId", "versionNumber", "publishedAt" }`
или `422` со списком ошибок — ровно то, что сейчас делает
`validateScoringForPublish` (`app-builder-core.js:378`).

Серверная логика (обязательна, клиент не доверенный):
1. прогнать `scoring.validate` (порт `scoring-engine.js` на сервер);
2. проверить `definition` не пустой и `sections/questions` не пусты;
3. сменить `status` на `published`, заполнить `published_at`;
4. запретить дальнейшее изменение определения — триггер `trg_version_immutable`
   уже стоит, API возвращает `409` с кодом `published_version_immutable`.

Новая публикация **после** изменений = новая версия:
`POST /api/v1/surveys/{templateId}/versions` (создать `draft` следующего номера).
Это уже группа B, но правило важно зафиксировать сразу.

## A7. Валидация без сохранения

`POST /api/v1/surveys/{templateId}/validate` (или `{templateId} = new`)

Тело — определение; ответ — то же, что отдаёт движок:

```json
{ "ok": false,
  "issues": [ { "code": "no-scoreable-questions", "level": "error",
                "path": "scoring", "message": "…" },
              { "code": "zero-option-weights", "level": "warning", "path": "questions[2]" } ] }
```

Формально это небольшая часть, и её можно было бы отложить. Но кнопка
«Опубликовать» уже сейчас вызывает `validateScoringForPublish`, и без серверной
проверки публикация будет проходить по правилам, которые обходятся правкой JS.
Поэтому — в блокирующие.

## A8. Удаление

`DELETE /api/v1/surveys/{templateId}` → `204`.
Архивная схема (`is_archived`) позволяет вместо удаления ставить флаг —
рекомендую `DELETE` = soft delete, иначе прохождения останутся без шаблона.

---

# Группа B — важные, но тестирование можно начать без них

Это то, что делает конструктор удобным, но не мешает «создал → сохранил → открыл».

## B1. Импорт и экспорт JSON

| Метод | Путь | Назначение |
|---|---|---|
| `POST` | `/api/v1/surveys/import` | загрузка файла `healthdiary-survey` v1 |
| `GET` | `/api/v1/surveys/{templateId}/export` | тот же формат, что `exportSurveyJSON` |

Импорт:
```json
{ "payload": { "format": "healthdiary-survey", "formatVersion": 1,
               "exportedAt": "…", "survey": { … } } }
```
→ `201 { "id", "versionId", "importSourceId", "idMapApplied": true }`
Повторный импорт того же файла → `200` и тот же объект (по
`UNIQUE (kind, source_ref, digest)` в `surveys.import_sources`).
Конфликт «тот же `survey.id`, другой digest» → `409` с выбором: `?mode=append|overwrite|new`.

## B2. Версии

| Метод | Путь |
|---|---|
| `GET` | `/api/v1/surveys/{templateId}/versions` |
| `GET` | `/api/v1/surveys/{templateId}/versions/{versionId}` |
| `POST` | `/api/v1/surveys/{templateId}/versions` (форк опубликованной в новый draft) |
| `POST` | `/api/v1/surveys/{templateId}/versions/{versionId}/fork` |

## B3. Медиа

| Метод | Путь | Назначение |
|---|---|---|
| `POST` | `/api/v1/media` | загрузка картинки вопроса (`imageUploadEnabled`, Base64 сейчас) |
| `GET` | `/api/v1/media/{mediaId}` | отдача файла (URL подставляется в `question.image`) |
| `DELETE` | `/api/v1/media/{mediaId}` | удаление, если не используется |

`POST /media` — `multipart/form-data`, поле `file`; ответ
`201 { "id", "url": "/api/v1/media/uuid", "sha256", "width", "height" }`.
Лимит 10 МБ, `image/png|jpeg|webp`. Base64 в БД не пишем — метаданные идут в
`surveys.media_assets`, у вопроса остаётся `image_media_id`.

## B4. Профиль архитектора

| Метод | Путь | Назначение |
|---|---|---|
| `GET` | `/api/v1/me/profile` | имя, аватар (`healthdiary_creator_profile_v1`) |
| `PUT` | `/api/v1/me/profile` | сохранение |
| `POST` | `/api/v1/me/avatar` | фото профиля (сейчас тоже Base64) |

## B5. Справочники для UI

`GET /api/v1/dictionaries` → одним ответом то, что сейчас захардкожено в JS:

```json
{ "questionTypes": [ { "code": "likert", "displayName": "Шкала Лайкерта", "constructorCode": "likert" } ],
  "categories": [ { "code": "neuro", "label": "Неврология" } ],
  "accessLevels": [ … ], "scheduleModes": [ … ], "missingPolicies": [ … ],
  "formulaModes": [ … ], "rightsStatuses": [ … ] }
```

Источник — новые таблицы-справочники из миграции. Без этого списки в UI
и в БД неизбежно разъедутся.

## B6. Каталог методик

| Метод | Путь |
|---|---|
| `GET` | `/api/v1/methodologies?q=` |
| `POST` | `/api/v1/surveys/{templateId}/methodology` (привязать версию методики) |

Сейчас `METHOD_CATALOG` (20 записей) зашит в `builder-medical-methodology.js`.
Перенос на сервер убирает расхождение «UI знает методику, БД — нет».

## B7. Автосохранение и восстановление

| Метод | Путь | Назначение |
|---|---|---|
| `PUT` | `/api/v1/surveys/{templateId}/draft` с `?autosave=1` | каждые N секунд (сейчас `healthdiary_builder_recovery_v120`) |
| `GET` | `/api/v1/surveys/{templateId}/recovery` | «восстановить несохранённое» |

Отдельный endpoint нужен, чтобы автосейв не попадал в журнал изменений и не
конфликтовал с `If-Match` ручного сохранения.

## B8. Журнал изменений

`GET /api/v1/surveys/{templateId}/changes?entity=&from=&to=`
Источник: `surveys.definition_changes`. Кто и когда менял пороги и веса —
для медицинских опросников это не «приятно иметь».

---

# Группа C — нужные в перспективе

Появляются, когда есть прохождения пациентов и аналитика. Схема под них уже
создана, endpoints — нет.

## C1. Назначения и расписание

| Метод | Путь |
|---|---|
| `GET`/`POST` | `/api/v1/assignments` (пациент, опрос, `version_policy`) |
| `PATCH`/`DELETE` | `/api/v1/assignments/{id}` |
| `GET`/`PUT` | `/api/v1/assignments/{id}/schedule` (режим + `times[]`) |
| `POST` | `/api/v1/assignments/{id}/schedule/times` |

## C2. Прохождение (пациентский раннер)

| Метод | Путь | Назначение |
|---|---|---|
| `GET` | `/api/v1/patient/surveys` | что назначено сейчас |
| `POST` | `/api/v1/instances` | начать прохождение (фиксирует `template_version_id`) |
| `GET` | `/api/v1/instances/{id}` | состояние, текущий вопрос (маршрут считает сервер) |
| `PUT` | `/api/v1/instances/{id}/answers/{questionCode}` | ответ |
| `POST` | `/api/v1/instances/{id}/complete` | завершение + расчёт |
| `GET` | `/api/v1/instances/{id}/result` | балл, субшкалы, интерпретация |

Важно: **маршрут и видимость считает сервер**, а не клиент. Иначе переходы и
`optionVisibility` можно обойти, а в `survey_instance_questions` попадёт не то,
что реально показывали.

## C3. Подсчёт

| Метод | Путь |
|---|---|
| `POST` | `/api/v1/instances/{id}/score` (пересчёт) |
| `GET` | `/api/v1/instances/{id}/score-runs` (история) |
| `POST` | `/api/v1/surveys/{templateId}/scoring/preview` (проба конфигурации без пациента) |

Движок версионирован: `engine_code`/`engine_version` пишутся в
`survey_instance_score_runs`, старые результаты не пересчитываются молча.

## C4. Аналитика

| Метод | Путь | Назначение |
|---|---|---|
| `GET` | `/api/v1/analytics/summary` | карточки «клиенты / ответы / завершено» |
| `GET` | `/api/v1/analytics/clients?q=` | таблица `analyticsClientList` |
| `GET` | `/api/v1/analytics/surveys/{templateId}/results` | распределение баллов |
| `GET` | `/api/v1/analytics/export.csv` | выгрузка |

Сейчас `ANALYTICS_CLIENTS` — константа в `app-auth-and-roles.js:150`. Роль
`analytics_viewer`, данные из `survey_instances` + `survey_instance_score_values`.

## C5. Ассистент (`helper.*`)

| Метод | Путь |
|---|---|
| `GET`/`POST` | `/api/v1/helper/conversations` |
| `GET` | `/api/v1/helper/conversations/{id}/messages` |
| `POST` | `/api/v1/helper/conversations/{id}/messages` |

## C6. Администрирование

| Метод | Путь | Назначение |
|---|---|---|
| `GET`/`PATCH` | `/api/v1/admin/accounts/{id}/roles` | выдача ролей (`users.account_roles`) |
| `GET` | `/api/v1/admin/audit` | сквозной журнал |
| `POST`/`PATCH` | `/api/v1/admin/question-types` | реестр типов |
| `POST`/`PATCH` | `/api/v1/admin/categories` | категории |
| `POST` | `/api/v1/admin/media/gc` | удаление неиспользуемых файлов |

## C7. Интеграции

- `POST /api/v1/webhooks` — подписка на `instance.completed`;
- `GET /api/v1/reminders` — задания планировщику по `survey_schedule_times`
  (сам планировщик — отдельный сервис, не часть API).

---

# Порядок реализации

| Шаг | Endpoints | Что разблокирует |
|---|---|---|
| 1 | A1 (login/me/logout) | появление пользователя и роли |
| 2 | A2, A3, A4, A5, A8 | «создал → сохранил → открыл → удалил» |
| 3 | A7, A6 | безопасная публикация с серверной валидацией |
| 4 | B5, B1, B2 | справочники, импорт/экспорт, версии |
| 5 | B3, B4, B7, B8 | медиа, профиль, автосейв, журнал |
| 6 | B6 | каталог методик на сервере |
| 7 | C2, C3 | прохождения и подсчёт |
| 8 | C1 | назначения и расписания |
| 9 | C4 | аналитика |
| 10 | C5–C7 | ассистент, админка, интеграции |

## Минимальный контракт, который стоит менять только осознанно

- `format`/`formatVersion` экспорта (`healthdiary-survey` / `1`) — менять нельзя
  без согласования: это внешний формат (`AGENTS.md`).
- `question_code = Q<id>` — на нём держатся формулы `Q1 + Q2*0.5` и `formula_refs`.
- `definition` — источник истины; проекции пересобираются, а не правятся руками.
- Опубликованная версия неизменяема; изменения — новой версией.

## Что в этом документе не решено

1. **Пароли**: `users.accounts` их не хранит (по описанию схемы). Нужно решение —
   собственный auth (колонка `password_hash`) или внешний провайдер
   (`identity_provider`/`external_subject` уже есть).
2. **Кто выполняет валидацию**: порт `scoring-engine.js` на Node или хранимая
   процедура. Рекомендую порт — один код для UI и сервера исключает расхождение.
3. **Хранение медиа**: объектное хранилище или файловая система рядом с API.
   В схеме есть только `storage_key`.
4. **Идемпотентность автосейва**: `?autosave=1` без `If-Match` может перетереть
   ручное сохранение — нужно подтвердить политику.
