# HealthDiary — навигация по знаниям

Главная карта репозитория. Агент начинает отсюда: определяет, что читать для конкретной задачи.

## Быстрый старт

1. `AGENTS.md` (корень) — общие правила и уровни риска A/B/C.
2. `project/current-state.md` — проверенное состояние проекта на дату.
3. Паспорт нужного компонента — ниже.

## Компоненты (паспорта)

| Компонент | Паспорт | Локальные правила |
|---|---|---|
| Конструктор (веб-СПА) | `architecture/components/constructor.md` | `HealthDiary_Constructor/AGENTS.md` |
| Backend | `architecture/components/backend.md` | `backend-platform/AGENTS.md` |
| Mobile | `architecture/components/mobile.md` | `mobile-platform/AGENTS.md` |
| База данных | `architecture/components/database.md` | `db/AGENTS.md` |

## Архитектура и домен

- `architecture/system-map.md` — четыре компонента, связи и потоки данных.
- `domain/survey-lifecycle.md` — жизненный цикл опроса (создание → публикация → назначение → прохождение → аналитика).
- `domain/scoring.md` — подсчёт баллов, формулы, пороги, веса, отказные пути.
- `domain/access-and-roles.md` — роли, доступы, согласие, приватность.
- `domain/export-json.md` — формат JSON-экспорта (запрещено менять без согласования).

## Проект и текущее состояние

- `project/product-overview.md` — продукт, пользователи, функциональные области.
- `project/current-state.md` — проверенное состояние на дату.

## Процесс и проверка

- `operations/owner-guide.md` — инструкция владельцу: как ставить задачу, проверять спецификации и работу агента.
- `operations/verification.md` — реальные команды проверки и ограничения среды.
- `operations/operating-concept-v1.0.md` — исходная концепция (справочно).
- `specifications/` — спецификации задач (active/completed).

## Реестры

- `registries/components.md` — реестр компонентов.
- `registries/documents.md` — реестр документов со статусами (CURRENT/REFERENCE/HISTORICAL/SUPERSEDED/ARCHIVED).
- `registries/issues.md` — подтверждённые открытые дефекты и техдолг.

## DSH Skills (`.dsh/skills/`)

Повторяемые пошаговые процедуры; загружаются при вызове, выбирать по `description`.

- `hd-project-orientation` — ориентирование по проекту.
- `hd-specify-change` — спецификация B/C.
- `hd-implement-change` — реализация в scope.
- `hd-constructor-edit` — безопасная правка конструктора.
- `hd-run-verification` — запуск проверок.
- `hd-verify-change` — независимая проверка diff.
- `hd-documentation-maintenance` — сопровождение доков/реестров.

## Существующие документы (без перемещений)

- `HealthDiary_Constructor/CONTEXT.md` — подробный источник правды по конструктору (читается по заголовкам).
- `HealthDiary_Constructor/CHANGELOG.md` — история изменений.
- README в каждом компоненте — запуск и обзор.
- Плоские доки `docs/` (`deployment.md`, `testing-guide.md`, `precloud-readiness.md`, `rag-*.md`, `backend-api-plan.md`, `backend-refactor-plan.md`, `spec-naznachenie-oprosa.md`, `doctor-cabinet-concept.md`, `analytics-dynamics-and-ai.md`) — см. статусы в `registries/documents.md`.
