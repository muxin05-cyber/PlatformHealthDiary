# Паспорт компонента: `HealthDiary_Constructor/` (веб-конструктор)

Сверка: **2026-12-13**. Источники: `CONTEXT.md`, `README.md`, `tools/check-project.mjs`, `tools/verify.ps1`, `CHANGELOG.md`.

## 1. Назначение и границы

Веб-конструктор медицинских и обычных опросов + кабинет врача. Архитектор создаёт опрос (разделы, вопросы,
варианты, переходы, скоринг), есть превью, список опросов, профиль, демо-вход по ролям, экран аналитики.

**Границы:** это клиентский прототип на HTML/CSS/JS без сервера — данные в `localStorage`/`sessionStorage`.
Серверного API в этой папке нет; реальные данные — только при серверной сессии (`healthdiary_server_session_v1`).
Роли — демо-механизм, не защищают медицинские данные.

**Вне канона конструктора:** `admin.html` — самостоятельный сайт администратора базы знаний (RAG), со своими
`js/admin-*.js` и `css/admin.css`.

## 2. Стек и запуск

- Классические HTML + CSS + JS через `<script>`, **без** `package.json`/npm/ES-модулей/сборщика.
- Запуск: `python -m http.server 8000` → `http://localhost:8000` (README). Для проверок: порт 8765.
- Не открывать `.html` в отрыве от папки — нужны соседние `js/`, `css/`, `img/`.
- Все модули на страницах приложения подключены с `defer`.

## 3. Точки входа и ключевые каталоги

**Страницы (9):** `index.html` (лендинг), `roles.html`, `login.html` (демо-вход), `dashboard.html` («Мои опросы»),
`create.html` (мастер), `builder.html` (редактор), `analytics.html` (аналитика/кабинет), `admin.html` (RAG-админ),
`superadmin.html` (инлайн-скрипты).

**`js/` (31 файл):**
- `app-*.js` (6): `app-state-dashboard`, `app-builder-core`, `app-creation-options-profile`,
  `app-auth-and-roles`, `app-analytics-and-platform`, `app-creation-flow`.
- `builder-*.js` (12): `builder-interaction-polish`, `builder-section-frame`, `builder-section-connection-geometry`,
  `builder-connection-routing`, `builder-answer-routing`, `builder-question-media-preview`, `builder-question-settings`,
  `builder-branching-scoring`, `builder-advanced-functions`, `builder-option-settings-dialog`,
  `builder-dialog-behavior`, `builder-medical-methodology`.
- «Хвостовые» (7): `storage.js`, `scoring-engine.js`, `scoring-ui.js`, `router.js`, `builder-preview-fixes.js`,
  `builder-form-polish.js`, `kb-documents.js`.
- `admin-*.js` (6, только `admin.html`): `admin-store`, `admin-ui`, `admin-docs`, `admin-review`, `admin-knowledge`, `admin-server`.

**`css/` (10):** `style.css` (только загрузчик `@import` 01–08), `01-core-dashboard-builder.css` … `08-medical-dialogs-and-final-overrides.css`, `admin.css`.

**`img/`:** `img/guide/*.webp`, `img/landing/*.webp`, корневые `favicon.svg`, `healthdiary-leaves.svg`, `cabinet-leaves*.svg`, `profile-bg.*`, `auth-bg.jpg`, `create-bg.*`, `healthdiary-mobile-qr.png`, `Example_of_builder.*`.

## 4. Основные подсистемы

- **Конструктор** (`builder.html` + `builder-*.js`): холст, рамки разделов, соединения/трассировка графа, настройки вопросов/вариантов, ветвление/скоринг.
- **Превью/прохождение** и **скоринг**: `scoring-engine.js` (независимый расчётный движок, `window.HealthDiaryScoringEngine`) + `scoring-ui.js` (интерфейс). Баллы вариантов, обратное кодирование, коэффициенты, формулы (сумма/взвешенные/среднее/пользовательская с `Q1`,`Q2`), субшкалы, нормировка, пороги (`cutoffs`), политики пропусков (`ignore`/`zero`/`requireAll`). См. `domain/scoring.md`.
- **Импорт (v142):** текст, CSV/TSV, JSON, DOCX; режимы «Добавить»/«Заменить»; связи только при `rules`; лимиты 300 вопросов, 2 МБ (DOCX 10 МБ). PDF/`.doc` не читаются.
- **Кабинет врача/аналитика:** при серверной сессии грузит пациентов с сервера; иначе демо-режим (`analytics@healthdiary.ru`). Назначение опроса, «Заполнить на приёме», ИИ-анализ пациента.
- **Экспорт JSON:** `exportSurveyJSON(id)` в `app-state-dashboard.js` — один самодостаточный JSON. См. `domain/export-json.md`.
- **Сохранение:** мастер → `builder.html` → коллекция `healthdiary_surveys_v3`.

## 5. Связанные компоненты / API / форматы

- **Backend-эндпоинты** (при серверной сессии): `/api/auth/**`, `/api/profile/{accountId}` (ETag/If-Match),
  `/api/constructor/surveys/**` (mine/get/put/fork/publish/delete/versions/restore/access-code/assign/copy),
  `/api/surveys/catalog`, `/api/surveys/search`, `/api/surveys/{templateId}/take`, `/api/surveys/redeem`,
  `/api/clinician/**` (patients/surveys/instances/favorites/notes), `POST /api/analytics/patients/{id}/ai-analysis`.
  Устаревший `POST /api/surveys/create` → `410`.
- **JSON-экспорт** (`format`/`formatVersion` — критичный контракт, менять запрещено): см. `domain/export-json.md`.
- **Хранилище браузера** (ключи): `healthdiary_surveys_v3`, `healthdiary_creator_profile_v1`, `healthdiary_auth_v1`,
  `healthdiary_registered_users_v1`, `healthdiary_role`, `healthdiary_builder_payload_v1`, `healthdiary_server_session_v1`,
  `healthdiary_server_survey_ids_v1`, `hd_api_base`.

## 6. Критические инварианты (менять только с согласованием)

- **Порядок `<script>` критичен** — глобальные функции, поздние определения переопределяют ранние. Точный порядок — `PAGES` в `tools/check-project.mjs`. Не сортировать/переносить.
- **`css/style.css` — только загрузчик** `@import` 01–08; каскад накопительный.
- Перед правкой функции — найти все определения/переопределения во всех `js/*.js`.
- **Формат JSON-экспорта** `format`/`formatVersion` не менять.
- Инварианты ветвления: один общий выход (`isFromTop`) **или** выходы по вариантам, не одновременно; защита от циклов.
- Модель расширяема: не вводить строгую схему, теряющую неизвестные свойства.
- `HDStorageV120` блокирует запись при повреждённом хранилище — не обходить.
- Не выдумывать баллы/пороги/ключи методик.

## 7. Команды проверки

- `node tools/check-project.mjs` — синтаксис JS, порядок CSS, ссылки, порядок модулей на каждой странице (69 проверок).
- `node tools/check-scoring.mjs` — 42 самотеста `scoring-engine.js`.
- `node tools/browser-check.mjs http://127.0.0.1:8765` — 9 страниц в headless Chrome (нужен сервер на 8765).
- `tools/verify.ps1` — всё вместе + сценарные `audit-v293`/`audit-v298` + (не относится к конструктору) Java-тесты backend.
- Node fallback: `C:\Users\Паша\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe`.

## 8. Авторитетные документы

- `CONTEXT.md` — главный источник правды (читается по заголовкам).
- `CHANGELOG.md` — история изменений (последняя v298).
- `MEDICAL_METHODOLOGY_V118.md`, `MEDICAL_INSTRUMENTS_V141.md`, `QUESTION_IMPORT_V142.md`, `BROWSER_CONSISTENCY.md`.

## 9. Известные проблемы / ограничения

- Нет сервера/БД в статической поставке; роли — демо.
- `browser-check` требует Node ≥ 22 + Chrome; проверяет только загрузку/ошибки JS, E2E нет.
- Puppeteer-скрипты `tools/*.mjs` требуют node-зависимостей, которых нет.
- Импорт: нужен `DecompressionStream` (DOCX); лимиты 300 вопросов, 2 МБ (DOCX 10 МБ).

## 10. Дата и объём сверки

2026-12-13. Прочитаны `README.md`, `CONTEXT.md` §1–8, `check-project.mjs`, `verify.ps1`; `CHANGELOG.md` — начало.
Состав `js/`/`css/`/`img/` снят списком (без чтения каждого файла). `MEDICAL_*.md`/`BROWSER_CONSISTENCY.md` — по `CONTEXT.md`, не читались целиком (UNVERIFIED по содержимому).
