---
name: hd-project-orientation
description: Use at the start of any HealthDiary task to locate the relevant component, specs and constraints before touching code. Reads AGENTS.md, docs/index.md, the component passport and domain docs, and returns a context map.
---

# hd-project-orientation — ориентирование по проекту

Цель: за минимальное число чтений понять, где и что править, и какие инварианты соблюдать.

## Когда применять

В начале любой задачи, затрагивающей код или документацию HealthDiary, особенно когда неясно, какой компонент затронут.

## Шаги

1. Прочитай корневой `AGENTS.md` (уровни A/B/C, жёсткие ограничения).
2. Прочитай `docs/index.md` — навигацию по знаниям.
3. Прочитай `docs/project/current-state.md` — проверенное состояние.
4. Определи компонент(ы) задачи; открой их паспорта `docs/architecture/components/*.md`.
5. Найди связанные доменные документы `docs/domain/*.md` и реестры `docs/registries/*.md`.
6. Точечно (сначала `grep`, затем `read`) исследуй только нужные файлы, определения и тесты.

## Результат

Краткая карта: компонент, затронутые файлы/подсистемы, критические инварианты, команды проверки, неизвестные и найденные противоречия.

## Ограничения

- Не читать модули целиком «чтобы понять» — сначала grep, потом точечный read.
- Не изменять файлы на этом этапе.
- Не считать факт подтверждённым, пока не видел источник (файл/тест/README); непроверенное помечать `UNVERIFIED`.
