# 02 — Автоматические прогоны

Все команды выполнены 2026-11-14 из корня репозитория. Полный журнал — `_commands.txt`.
`node` вызывался по полному пути
`C:\Users\Паша\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe`
(в `PATH` его нет).

## 1. `node tools/check-project.mjs` — до правок

```
HealthDiary — статическая проверка (66 проверок)
JS  ok 31 файлов js/*.js компилируются
CSS ok 8 импортов, порядок 01–08 сохранён; локальные url() проверены
HTML ok 9 страниц: ссылки и порядок модулей проверены
ВСЁ ЧИСТО
exit=0
```

**Важно:** проверка проходила, но контролировала только 18 канонических модулей.
На `builder.html` подключается 24 скрипта, на `dashboard.html` — 22, `admin.html` вообще
не участвовал в проверке порядка. Перестановка «хвостовых» модулей прошла бы молча.

## 2. `node tools/check-project.mjs` — после переписывания (v254)

```
HealthDiary — статическая проверка (67 проверок)
admin.html: 6 модулей в каноническом порядке
analytics.html: 20 …  builder.html: 24 …  create.html: 21 …  dashboard.html: 22 …
index.html: 20 …  login.html: 20 …  roles.html: 0 …  superadmin.html: 0
все 31 файлов js/*.js подключены хотя бы на одной странице
ВСЁ ЧИСТО
exit=0
```

**Негативный тест** (на копии в `%TEMP%`, чтобы проверить, что проверка действительно ловит):

```
1. скопировать js/, css/, builder.html в %TEMP%\hd-check-neg2
2. поменять местами <script src="js/scoring-ui.js"> и <script src="js/router.js">
3. node tools/check-project.mjs <tmp>
   FAIL builder.html: позиция 21 — подключён router.js, ожидался scoring-ui.js
   ПРОВАЛЕНО: 20
   exit=1
```

## 3. `node tools/check-scoring.mjs` — новый прогон (v254)

```
HealthDiary — самотесты движка подсчёта (v141.0.0)
42 из 42 кейсов пройдено
ВСЁ ЧИСТО
exit=0
```

Кейсы включают отказные пути: деление на ноль, неизвестный вопрос в формуле, вес < 0,
`requireAll` при неполном ответе, пустая анкета, нормировка субшкал, отключённый подсчёт.

## 4. `node --check` по всем `js/*.js`

Выполняется внутри `check-project.mjs` (компиляция в `vm.Script`), отдельный прогон не нужен:
31 файл компилируется.

## 5. Счётчики опасных конструкций (grep, до правок)

| Шаблон | Совпадений |
|---|---|
| `innerHTML` | 276 |
| `insertAdjacentHTML` | 18 |
| `outerHTML` | 0 |
| `eval(` / `new Function` | 0 |
| пустой `catch {}` | 136 |
| `localStorage` (set/get/remove) | 53 |
| `JSON.parse(` | 75 |
| инлайн `on*=` в HTML | 180 |
| `fetch(` в JS | 10 |
| `var ` | 6 |

## 6. Что НЕ запускалось и почему

| Проверка | Причина |
|---|---|
| `gradlew unitTest`, `integrationTest` | нет JDK/Gradle; интеграционным нужен PostgreSQL |
| `gradlew :app:testDebugUnitTest`, `assembleRelease` | нет Android SDK |
| `db/migrations/*`, `bootstrap.ps1`, `seed-demo.ps1` | запрещено планом: меняют БД |
| `db/backup-encrypted.ps1` | может перезаписать единственный бэкап |
| `tools/*-smoke.mjs`, `perf-audit.mjs` | нет `node_modules`/Puppeteer; в проекте нет `package.json` |
| `git log -S '<ключ>'` | git падает на этой машине: `couldn't create signal pipe` |
| браузерная проверка страниц | браузера в контуре нет; поведение не утверждается |

## 7. Второй проход (17:00–17:20): то, чего не было в первом

Окружение, которое нашлось на машине: JDK 23 (Corretto) и JDK 21 (JBR) в `~/.jdks`,
PostgreSQL 18 (служба запущена), Android SDK, Chrome 157. Node — v24.21 (встроенный).

| Прогон | Команда | Результат |
|---|---|---|
| Java unit-тесты | `gradlew --offline unitTest` (JAVA_HOME=corretto-23) | **615 тестов, 0 падений**, 65 контейнеров, BUILD SUCCESSFUL |
| Java интеграционные | `gradlew --offline integrationTest` | **123 теста, 0 падений**, 21 контейнер, база `healthdiary_test` |
| Схема vs снимок | `psql` + разбор `schema_current.sql` | 70 таблиц в снимке = 70 в базе, расхождений нет |
| Поднятие базы с нуля | `db/bootstrap.ps1 -Database hd_audit_check` | 70 таблиц, 7 представлений, 183 индекса, 45 функций, 89 строк справочников |
| Пентест | `docs/.../pentest/probe.ps1` | 51 попытка, обходов нет (см. `12_PENTEST_2026-11-14.md`) |
| Браузер | `node tools/browser-check.mjs` | 9 страниц: 0 исключений, 0 ошибок консоли, 0 сбоев сети |
| Единая проверка | `tools/verify.ps1 -SkipBackend` | check-project + check-scoring + browser-check — ВСЁ ЧИСТО |

Ограничение окружения, которое осталось: **Android unit-тесты** (`HD-TEST-005`) —
Gradle test worker не стартует при кириллице в пути (`GradleWorkerMain` не найден);
это та же причина, по которой бэкенд переведён на `JavaExec`. Для JUnit 4 нужен
аналог, работа не сделана.
