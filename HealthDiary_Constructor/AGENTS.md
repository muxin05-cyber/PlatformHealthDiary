# HealthDiary_Constructor — локальные правила

Компонент: веб-конструктор и кабинет врача (статический SPA). Паспорт: `docs/architecture/components/constructor.md`.

## Стек

HTML/CSS/JS без сборщика, без `package.json`/ES-модулей. Классические `<script>` с глобальными функциями.

## Хрупкие места (не нарушать без согласования)

- **Порядок `<script>` критичен** — 18 `app-*.js`/`builder-*.js` + «хвостовые» + `admin-*.js`. Точный порядок — `PAGES` в `tools/check-project.mjs`.
- **`css/style.css` — только загрузчик** `@import` 01–08; каскад накопительный (ищи селектор во всех частях).
- Перед правкой функции — найди все её определения/переопределения во всех `js/*.js`.
- Формат JSON-экспорта (`format`/`formatVersion`) не менять.

## Проверка

```powershell
node tools/check-project.mjs
node tools/check-scoring.mjs
node tools/browser-check.mjs http://127.0.0.1:8765
```

## Главные документы

`CONTEXT.md` (источник правды), `CHANGELOG.md`, `MEDICAL_METHODOLOGY_V118.md`, `MEDICAL_INSTRUMENTS_V141.md`, `QUESTION_IMPORT_V142.md`, `BROWSER_CONSISTENCY.md`.
