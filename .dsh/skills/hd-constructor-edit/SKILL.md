---
name: hd-constructor-edit
description: Use before editing any HTML/CSS/JS in HealthDiary_Constructor to respect the fixed <script> order, the CSS cascade, and global function overrides. This is the highest-risk edit in the repo.
---

# hd-constructor-edit — безопасная правка веб-конструктора

Цель: менять статический SPA, не сломав порядок загрузки и каскад.

## Когда применять

Любая правка в `HealthDiary_Constructor/` (HTML, CSS, JS) — не только «большие».

## Критические ограничения

(Источник: `HealthDiary_Constructor/AGENTS.md` и `docs/architecture/components/constructor.md`.)

- Порядок `<script>` критичен: точный порядок — `PAGES` в `tools/check-project.mjs`. Не сортировать, не переносить, не «оптимизировать».
- `css/style.css` — только загрузчик `@import` файлов `01`–`08`; каскад накопительный.
- Формат JSON-экспорта (`format`/`formatVersion`) не менять.

## Процедура правки JS-функции

1. `grep` имя функции по всем `js/*.js` — найди все определения и переопределения.
2. Определи, какая редакция выполняется последней (по порядку подключения на странице из `PAGES`).
3. Правь минимально; не удаляй исторические переопределения без явной просьбы.
4. При изменении порядка/состава модулей — правь и `PAGES` в `tools/check-project.mjs`.

## Процедура правки CSS

1. `grep` селектор по всем `css/*.css` (01–08 + admin.css) — найди все вхождения, включая `!important` и media queries.
2. Правь в нужной части каскада, не дублируя правило.

## Проверка

- `node tools/check-project.mjs` — обязательно.
- Затрагивается скоринг — `node tools/check-scoring.mjs`.
- UI/браузер — `node tools/browser-check.mjs http://127.0.0.1:8765`.

## Ограничения

- Не выдумывать баллы/пороги/ключи методик.
- Минимальный дифф; файлы целиком не перезаписывать.
