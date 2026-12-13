---
name: hd-documentation-maintenance
description: Use after a change to update only the docs, registries, CHANGELOG and CONTEXT actually affected, and to assign or refresh document statuses.
---

# hd-documentation-maintenance — сопровождение документации

Цель: после изменения обновить только реально затронутые источники знаний, без лишних правок.

## Когда применять

После завершения изменения, перед/при commit.

## Шаги

1. Определи, какие документы реально затронуты (паспорт, домен, `CHANGELOG.md`, `CONTEXT.md`, реестры).
2. Обнови только их; не трогай исторические материалы без необходимости.
3. Обнови статусы в `docs/registries/documents.md` (`CURRENT`/`REFERENCE`/`HISTORICAL`/`SUPERSEDED`/`ARCHIVED`).
4. Добавь подтверждённые проблемы в `docs/registries/issues.md` (только подтверждённые).
5. Для существенного изменения добавь запись в `CHANGELOG.md`.

## Ограничения

- Не дублировать один текст в README/AGENTS/Skills/паспорта — «один тип информации — одно место».
- Не удалять исторические аудиты/CONTEXT без проверки ссылок и решения владельца.
