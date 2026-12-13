# Проверка HealthDiary — реальные команды и ограничения

Фактические команды проверки. Не выдумывать команды, которых здесь нет.

## Основная команда

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify.ps1
```

Параметры: `-SkipBrowser` (без Chrome/сервера), `-SkipBackend` (без JDK/БД), `-NodePath <путь>`.

## Шаги verify.ps1 (по порядку)

1. `node tools/check-project.mjs` — синтаксис JS, порядок CSS-импортов, локальные ссылки, порядок модулей на каждой странице (69 проверок).
2. `node tools/check-scoring.mjs` — 42 самотеста движка подсчёта.
3. `node tools/browser-check.mjs http://127.0.0.1:8765` — 9 страниц в headless Chrome (исключения JS, ошибки консоли, сбои ресурсов, скриншоты). Нужен статический сервер на 8765 — verify поднимает его сам через python.
4. `node tools/audit-v293-check.mjs http://127.0.0.1:8765 --no-shots` — сценарная проверка v293.
5. `node tools/audit-v298-check.mjs http://127.0.0.1:8765` — сценарная проверка v298 (150 проверок).
6. `backend-platform\gradlew.bat --offline unitTest` и `integrationTest` — Java-тесты backend (нужны JDK и PostgreSQL).

## Node

Если `node` нет в PATH — verify.ps1 сам подставит fallback:
`C:\Users\Паша\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe`

## Статический сервер для браузерных проверок

```powershell
python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor
```

## Известные ограничения среды

- Java-тесты backend требуют JDK и PostgreSQL; без них шаг пропускается (`-SkipBackend` или авто-пропуск при отсутствии JDK).
- Android unit-тесты в этой среде не запускаются: Gradle test worker не стартует при кириллице в пути к дистрибутиву (`GradleWorkerMain` не найден) — известное ограничение, а не сломанный тест.
- Браузерных E2E-сценариев (клики/ввод) нет: `browser-check` проверяет только загрузку страниц и ошибки JS. Не утверждать, что поведение в браузере проверено целиком, если сценарий не проходил руками.
- Скрипты `tools/*.mjs` на Puppeteer (`ux-smoke`, `admin-smoke`, `perf-audit`, `analytics-*`) требуют установки node-зависимостей, которых в репозитории нет.

## Что проверять по типу изменения

- **HTML/CSS/JS конструктора** — `check-project`; скоринг — `check-scoring`; UI/браузер — `browser-check` (+ применимый `audit-*-check`).
- **Backend** — `gradlew unitTest` / `integrationTest`, при затрагивании схемы — проверка миграций.
- **Mobile** — Gradle-команды из `mobile-platform/README.md` (в этой среде unit-тесты ограничены, см. выше).
- **DB** — статическая проверка SQL, миграция на тестовой/восстановимой базе, согласованность `schema_current.sql`. **Не запускать** destructive bootstrap на рабочей/пользовательской базе.
- **Межкомпонентное** — проверки всех затронутых компонентов и контрактов между ними.

## Baseline (2026-12-13)

- `check-project` — 69/69, «ВСЁ ЧИСТО».
- `check-scoring` — 42/42, «ВСЁ ЧИСТО».
- Полный `verify.ps1` (браузер + backend) в этой сессии не прогонялся.
