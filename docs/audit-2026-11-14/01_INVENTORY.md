# 01 — Инвентаризация

Дата: 2026-11-14. Точка: `HEAD = 06488d6` (v253, см. `_commands.txt`). Все цифры ниже получены командами из
`AUDIT_PLAN.md §6` на этой машине; ничего не взято из документации проекта.

## 1. Подсистемы

| Подсистема | Состав | Объём (факт) |
|---|---|---|
| `HealthDiary_Constructor/` | 9 страниц HTML, 31 JS, 9 CSS | JS 29 105 строк / ≈1,9 МБ; CSS 21 055 строк; `08-…css` 663 281 Б; `app-auth-and-roles.js` 8 936 строк / 610 061 Б |
| `backend-platform/` | 211 java-файлов `src/main`, 82 тестовых | 17 контроллеров, **89 endpoint'ов**; крупнейшие: `AssignmentService` 63,9 КБ, `ClinicianService` 59,7 КБ, `SuperAdminService` 58,2 КБ |
| `mobile-platform/` | Kotlin + Compose | ≈40 311 строк Kotlin; 47 unit-тестов, 1 инструментальный |
| `db/` | PostgreSQL | 38 SQL-файлов миграций (`00`…`36` + `zz_verify`), `schema_current.sql` 177 КБ, 6 369 строк SQL |
| `tools/` | скрипты проверок | 2 статических проверки на node (было 1), 6 Puppeteer-скриптов, ps1/python-утилиты |
| `docs/` | документация | `CONTEXT.md` 297 407 Б, `CHANGELOG.md` 661 КБ, README бэкенда 99 КБ, мобильного 196 КБ |

## 2. Карта скриптов по страницам (проверяется `tools/check-project.mjs`, константа `PAGES`)

| Страница | Модулей | Хвостовые отличия |
|---|---|---|
| `builder.html` | 24 | + `scoring-engine.js`, `scoring-ui.js`, `router.js`, `builder-preview-fixes.js`, `builder-form-polish.js` |
| `dashboard.html` | 22 | `scoring-engine.js` вторым, `kb-documents.js`, `router.js`; без `scoring-ui.js` |
| `create.html` | 21 | `router.js`, `builder-form-polish.js` |
| `index.html`, `login.html`, `analytics.html` | 20 | общее ядро + `router.js` |
| `admin.html` | 6 | `admin-store`, `admin-ui`, `admin-docs`, `admin-review`, `admin-knowledge`, `admin-server` (без `defer`) |
| `roles.html`, `superadmin.html` | 0 | самодостаточные страницы с инлайн-скриптами |

Ядро (одинаковый префикс всех приложений): `storage.js`, `app-state-dashboard.js`,
`app-builder-core.js`, `app-creation-options-profile.js`, `app-auth-and-roles.js`,
`app-analytics-and-platform.js`, `app-creation-flow.js`, `builder-interaction-polish.js`,
`builder-section-frame.js`, `builder-section-connection-geometry.js`,
`builder-connection-routing.js`, `builder-answer-routing.js`,
`builder-question-media-preview.js`, `builder-question-settings.js`,
`builder-branching-scoring.js`, `builder-advanced-functions.js`,
`builder-option-settings-dialog.js`, `builder-dialog-behavior.js`,
`builder-medical-methodology.js`.

## 3. API (89 endpoint'ов, 17 контроллеров)

`api/auth/*` (6), `api/profile/{accountId}` (2), `api/surveys/*` (5), `api/statistics/*` (3),
`api/helper/*` (2), `api/questions` (1), `api/health` (1), `api/clinician/*` (21),
`api/clinician/patients/*` (7), `api/constructor/*` (14), `api/kb/*` (8),
`api/admin/kb*` (5), `api/media/*` (1), `api/surveys/catalog|search|mine|take|redeem` (5),
`api/superadmin/*` (4).

## 4. Мобильное приложение

`applicationId` `com.example.healthdiary`, `versionCode 17` / `versionName 1.16`,
`minSdk 24`, `targetSdk 36`, `compileSdk 36`, Java 11. Слои `core / data / feature`
(data/remote — Retrofit+OkHttp, data/sync — WorkManager), `AppLock`, `PreferencesStore`,
`AppDatabase` (SQLite).

## 5. Окружение аудита

| Инструмент | Наличие | Следствие |
|---|---|---|
| node | нет в PATH, есть по полному пути | проверки выполнены |
| java / javac / gradle | нет | Java-тесты и сборка бэкенда — не проверено |
| psql / PostgreSQL | нет | сверка схемы и миграций — не проверено |
| Android SDK | нет | сборка и прогон Android — не проверено |
| Python | есть | не использовался |
| git | есть, но `git log -S` падает (`msys signal pipe`) | история на секреты — не проверено |
| Puppeteer / node_modules | нет | браузерные скрипты `tools/*.mjs` не запускались |

## 6. Что в проекте уже было до аудита

- `tools/check-project.mjs` — 66 проверок (синтаксис, CSS-импорты, ссылки, порядок 18 модулей).
- `runTests()` внутри `scoring-engine.js` — запускался только вручную из страницы.
- Два прошлых аудита: `docs/audit-2026-10-24.md` (F-01…F-29), `docs/code-review-2026-10-25.md`.
- Комментарии в коде со ссылками на прошлые аудиты (`аудит F-02a`, `F-21`, `P1-1`) — часть
  из них подтвердилась, часть нет (см. `11_PREVIOUS_AUDITS.md`).
