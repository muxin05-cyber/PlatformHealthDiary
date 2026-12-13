# Реестр документов

Словарь статусов: `CURRENT` (проверено, соответствует) / `REFERENCE` (справочник) / `HISTORICAL` (история) / `SUPERSEDED` (заменён) / `ARCHIVED` (выведен из навигации).

Дата инвентаризации: **2026-12-13**.

| Документ | Область | Статус | Роль |
|---|---|---|---|
| `AGENTS.md` (корень) | всё | CURRENT | рабочее соглашение агента, уровни A/B/C |
| `docs/index.md` | навигация | CURRENT | карта знаний |
| `docs/project/product-overview.md` | продукт | CURRENT | обзор продукта |
| `docs/project/current-state.md` | состояние | CURRENT | проверенная сводка на дату |
| `docs/architecture/system-map.md` | архитектура | CURRENT | компоненты и потоки |
| `docs/architecture/components/constructor.md` | конструктор | CURRENT | паспорт |
| `docs/architecture/components/backend.md` | backend | CURRENT | паспорт |
| `docs/architecture/components/mobile.md` | mobile | CURRENT | паспорт |
| `docs/architecture/components/database.md` | БД | CURRENT | паспорт |
| `docs/domain/survey-lifecycle.md` | домен | CURRENT | жизненный цикл опроса |
| `docs/domain/scoring.md` | домен | CURRENT | скоринг |
| `docs/domain/access-and-roles.md` | домен | CURRENT | роли/доступы/приватность |
| `docs/domain/export-json.md` | домен | CURRENT | JSON-экспорт |
| `docs/operations/verification.md` | проверка | CURRENT | команды проверки |
| `docs/operations/owner-guide.md` | процесс | CURRENT | инструкция владельцу |
| `docs/operations/operating-concept-v1.0.md` | процесс | REFERENCE | исходная концепция |
| `HealthDiary_Constructor/CONTEXT.md` | конструктор | CURRENT | источник правды конструктора |
| `HealthDiary_Constructor/CHANGELOG.md` | история | CURRENT | история изменений |
| `HealthDiary_Constructor/README.md`, `backend-platform/README.md`, `mobile-platform/README.md`, `db/README.md` | компоненты | CURRENT | запуск/обзор |
| `project-description.md` (корень) | описание | REFERENCE | полное описание (до переноса) |
| `HealthDiary_DB_Current_State_Handoff.md` (корень) | БД | REFERENCE | историческая целевая схема |
| `docs/deployment.md`, `docs/precloud-readiness.md`, `docs/backend-api-plan.md`, `docs/backend-refactor-plan.md`, `docs/testing-guide.md`, `docs/testing-guide-short.md`, `docs/rag-*.md`, `docs/analytics-dynamics-and-ai.md`, `docs/spec-naznachenie-oprosa.*`, `docs/doctor-cabinet-concept.md`, `docs/design/` | cross-cutting | REFERENCE | планы/гайды/дизайн-справка (статус уточнять по задаче) |

Примечание: статус `REFERENCE` для плоских `docs/` означает «полезно, но не главный источник текущего состояния» — сверять с кодом перед использованием.
