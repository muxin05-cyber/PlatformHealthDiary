# Code review HealthDiary — 25.10.2026

Независимая аудиторская сессия. Задача: проверить, **упадёт ли система при запуске и
работе**, и разобрать код на противоречия, дублирование, уровень абстракций и
адаптивность к изменениям.

- Репозиторий: `C:\Users\Паша\Documents\Programming HealthDiary`, ветка `master` (изменения не коммитились).
- Окно: 2026-10-25, 10:32–11:00 MSK (+03:00). Машина: Windows, путь с кириллицей, PostgreSQL 18 (порт 5432), JDK 23 (Corretto 23.0.2).
- Режим: только чтение кода и запуск **своих** экземпляров на портах 8090–8097 через `java -jar backend-platform/build/libs/backend-platform-1.0-SNAPSHOT.jar --spring.profiles.active=dev`. Работающие сервисы координатора (`:8080`) и статика (`:8765`) не останавливались и не перезапускались: холодный старт я воспроизвёл на своём экземпляре (`:8095`, ниже S0).
- Демо-данные не изменялись: все запросы к базе с данными были `GET`/анализ; пробы логина и rate limit шли в **временную** БД `healthdiary_empty_check` (создана и удалена), `healthdiary_mig_check` (создана и удалена под проверку миграции). В рабочей БД `DB` за сессию не появилось ни одной строки (2 аккаунта, 1 шаблон, 1 прохождение, 3 ответа, 0 назначений — как до начала).
- Разрешённые побочные эффекты и их уборка:
  - `backend-platform/.env` на 9 секунд переименован в `.env.audit-bak` и восстановлен (проверка «запуск без .env»); файл на месте.
  - `mobile-platform/app/build/generated/.../BuildConfig.java` перегенерирован (см. S15) и **возвращён к прежнему значению** `http://192.168.0.102:8080/`, т.е. к тому, что вшито в имеющийся `app-debug.apk`. Сам APK не пересобирался.
  - Фоновые экземпляры на 8090–8097 остановлены, листенеров на 809x нет.
- Не проверялось: браузер, эмулятор/устройство Android, реальный GigaChat (ключ пуст, запрос Советчика не отправлялся), нагрузка/многопоточность, прод-профиль.

---

## 1. Резюме

### 1.1. Упадёт ли система

**При корректной конфигурации — не упадёт.** Холодный старт из boot-jar с `.env` и живой БД: `Started Main in 9.558 seconds` (экземпляр на `:8095`), Tomcat 8080-подобный порт, JPA/Hikari поднялись, ключи загружены (`Crypto keys: current=dc0b8c603d8a6aa4, total=1, emailHash=same-as-current`), Qdrant — только WARN, GigaChat — только WARN. Это подтверждает наблюдение координатора.

**Падает на старте (процесс выходит с кодом 1, сервис не поднимается)** — в пяти сценариях, все воспроизведены (S2–S7). Причина всегда одна: сервис не умеет работать «частично» — любая обязательная зависимость (ключи, модель, БД, порт) валит контекст целиком.

**Не падает, но полностью недееспособна** — пустая БД без схемы (S8): приложение стартует за 16.1 с, отвечает `200` на `/v3/api-docs`, но **любой** запрос к данным даёт `500` с текстом SQL в теле ответа.

**Деградирует без падения** — Qdrant не запущен (WARN), GigaChat не настроен (`503` только на Советчике), конструктор без backend уходит в офлайн-демо, мобильный APK с чужим адресом API уходит в офлайн-режим.

**В рантайме процесс не падал ни разу** из проверенного: наблюдались `500`, `429`, тихие фолбэки и «демо-режим» вместо ошибки, но не крах JVM.

### 1.2. Топ-10 рисков

| # | Риск | Подтверждено | Почему дорого |
|---|---|---|---|
| R1 | **Пустая/недоинициализированная БД не диагностируется**: старт «успешен», каждый запрос — `500` с SQL и текстом ошибки PostgreSQL в теле, включая **публичный** `/api/media/**` | Да (S8) | Демо/деплой «всё зелёное», но ничего не работает; SQL-текст уходит наружу и **показывается пациенту** (мобильный клиент печатает `error` из тела — `ApiErrors.kt:42-46`) |
| R2 | **Ошибки клиента превращаются в 500 и утекают текстом исключения**: битый JSON (`S12`), чужой/несуществующий вопрос (`SurveyService.java:60,91,138,141`), `IllegalStateException` при разборе definition | Да (S12), остальное по коду | 500 вместо 400/404 путает клиента и мониторинг; наружу уходят имена классов, SQL, пути jar |
| R3 | **Rate limit 10/5 мин по IP, считает и успешные входы, живёт в памяти процесса** | Да (S11: 10 разрешено, 11-й → `429`, `Retry-After: 293`) | Демо с одного IP (конструктор + телефон + повторные попытки) упирается в блокировку на 5 минут; при двух инстансах лимит не работает; перезапуск сбрасывает счётчики |
| R4 | **Три разных «сегодня» и три часовых пояса** в одном продукте: UTC (`SurveyController.java:46`, `SurveyService.java:283`), `Europe/Moscow` (`StatisticsService.java:52`, `ClinicianService.java:45`), зона назначения (`SurveyInstanceGenerator.java:96-104`), при дефолте генератора `UTC` (`:69`) | По коду; эффект виден в окне 00:00–03:00 MSK | Ночью список прохождений, календарь статистики и кабинет врача расходятся по датам; «вчера/сегодня» в медицинской статистике |
| R5 | **Расписание живёт в двух местах**: `SurveyInstanceGenerator.generate` (по `timezone_name` назначения) и `AssignmentService.ensureTodayInstance` (жёстко `Europe/Moscow`) | По коду (`AssignmentService.java:322-341`) | Назначение может «не появиться» на Главной до следующего запроса; при нестандартной зоне — расхождение дня |
| R6 | **Модель ответа не поддерживает варианты**: `AnswerDto` без `optionId`, бэкенд пишет всё как `answer_kind='text'` в `value_text` (`SurveyService.java:79-83,162-174`) | По коду + БД (в `answers` 3 строки, `value_jsonb` не используется) | `survey_answer_option_selections`, `survey_option_scores`, шкалы/пороги — мёртвые таблицы: подсчёт баллов и статистика по вариантам невозможны без переделки контракта |
| R7 | **2.2 ГБ ONNX-модели — жёсткая зависимость старта, хотя RAG-слой мёртв**: `EmbeddingService` используется только в закомментированном коде (`Main.java:25-44`), Qdrant нигде не используется | Да (S5: без модели старт падает за 8.7 с с `FileNotFoundException: missing.onnx`) + по коду | Новый разработчик/деплой без 2.6 ГБ файлов получает невнятное падение; впустую тратится память и время старта |
| R8 | **Миграции несамодостаточны, раннера миграций нет**: `01_registry_core.sql` на пустой БД падает `схема "surveys" не существует` (проверено, S9); схема поднимается только дампом `db/schema_current.sql` | Да (S9) | «Пустая БД» — единственный документированный путь, и он ручной; забыли — получаем R1; `integrationTest` при этом пишет **в рабочую БД** (`AuthProfileIT.java:31-32`, `README.md:266-268`) |
| R9 | **Клиенты зашиты на адреса**: конструктор `HD_API_BASE = 'http://127.0.0.1:8080'` (`app-auth-and-roles.js:419`), в `app-debug.apk` вшит `http://192.168.0.102:8080/` (проверено разбором dex), release — `https://api.healthdiary.ru/` | Да (S14, S15) | Демо на другом компьютере/телефоне молча уходит в офлайн-режим; в конструкторе серверные ошибки (`5xx`) трактуются как «сервер недоступен» и включают демо-вход (`app-auth-and-roles.js:499`) |
| R10 | **Необратимые и «без пароля» операции на аккаунте**: `POST /api/auth/logout-all` (204 без пароля), `DELETE /api/auth/account/{id}` без пароля; удаление аккаунта врача удаляет **прохождения других пациентов** по его шаблонам (`AuthService.java:311-457`) | По коду (не запускал — запрещено) | Потерянный/украденный токен = снос всех сессий и всего аккаунта; у третьих лиц пропадает медицинская история без уведомления |

Дополнительно к топ-10 (в разделе 3): ключ шифрования dev совпадает с публично известным dev-ключом прошлого аудита (R11, высокий), `open-in-view` включён по умолчанию (R12), картинки вопросов публичны (R13), CORS разрешает только `Authorization`/`Content-Type`, а `If-Match` не разрешён (R14, риск для браузерного профиля).

---

## 2. Сценарии падения и деградации

Легенда: **Падает** — процесс завершается с кодом 1; **Деградирует** — работает частично; **Молчит** — работает «неправильно», без ошибки.

| # | Сценарий | Воспроизведение | Результат (код/сообщение, время) | Влияние | Рекомендация |
|---|---|---|---|---|---|
| S0 | Нормальный холодный старт (контроль) | `cd backend-platform; java -jar build/libs/backend-platform-1.0-SNAPSHOT.jar --spring.profiles.active=dev --server.port=8095` | `Started Main in 9.558 seconds`; `Crypto keys: current=dc0b8c603d8a6aa4`, `emailHash=same-as-current`; WARN `gigachat.auth-key не задан`; WARN Qdrant `Failed to obtain server version`; WARN `spring.jpa.open-in-view` | Работает | — (см. R11 про ключ) |
| S1 | Нет `GIGACHAT_AUTH_KEY` | (то же, в `.env` `GIGACHAT_AUTH_KEY=` пуст) | Старт ок; `POST /api/helper/advice` → `503` `{"error":"GigaChat не настроен..."}`; в консоли WARN с объяснением (`GigaChatConfig.java:45-50`) | Только Советчик; UI показывает текст ошибки | Оставить; для демо — заранее говорить «Советчик отключён» |
| S2 | **Нет `.env`** (файл временно переименован) | `java -jar ... --spring.profiles.active=dev --server.port=8097` | **Падает**, exit 1, **9.3 с**; корневая причина `IllegalStateException: app.crypto.key не задан. Задайте APP_CRYPTO_KEY ... backend-platform/.env` — но она **в конце стека из ~40 кадров**; блока `APPLICATION FAILED TO START`/`Action:` **нет** | Пользователь видит простыню стека; диагноз нужно вычитывать | Добавить `FailureAnalyzer`/`@Bean`-проверку на старте с описанием и действием; либо `ApplicationRunner`, печатающий «положите .env» |
| S3 | Пустые ключи (`APP_CRYPTO_KEY=`, `APP_CRYPTO_EMAIL_HASH_KEY=`) | `--app.crypto.key= --app.crypto.email-hash-key=` (аргументы важнее `.env`) | **Падает**, exit 1, **10.1 с**, та же причина (`EnvKeyProvider.java:157-168`) | Совпадает с S2 | То же |
| S4 | Мусор в base64 (`APP_CRYPTO_KEY=not-base64!!!`) | `--app.crypto.key=not-base64!!!` | **Падает**, exit 1, **11.1 с**; сообщение `java.lang.IllegalArgumentException: Illegal base64 character 2d` — **без указания свойства и без подсказки**, что это ключ шифрования (`EnvKeyProvider.java:170-176`) | Разработчик не понимает, что править | Обернуть: `IllegalStateException("APP_CRYPTO_KEY: не base64 (32 байта)")` |
| S5 | **Нет ONNX-модели** | `--spring.ai.embedding.transformer.onnx.modelUri=file:./missing.onnx` (порт 8090) | **Падает**, exit 1, **8.7 с** (10:43:15.626 → 10:43:24.360); `FileNotFoundException: missing.onnx (Не удается найти указанный файл)`; ни `APPLICATION FAILED TO START`, ни упоминания `models/` и `spring.ai.embedding...` | Понять, что нужны 2.6 ГБ `models/`, невозможно; README упоминает их, но старт этого не говорит | Либо `spring.ai.model.embedding=none` по умолчанию и включение флагом, либо свой `FailureAnalyzer` с текстом «положите models/minilm, см. README» |
| S6 | **Нет PostgreSQL** | `--spring.datasource.url=jdbc:postgresql://localhost:5433/nodb` (порт 8092) | **Падает**, exit 1, **5.2 с** (10:43:15.584 → 10:43:20.778). Видимая причина: `Unable to determine Dialect without JDBC metadata ...`; глубже — `NullPointerException: ... SqlExceptionHelper.convert(...) because ... is null`; строки `Connection refused`, `5433`, `nodb` **в логе отсутствуют** | Диагноз «нет базы» не читается; студент ищет «диалект Hibernate» | Включить `spring.datasource.hikari.initialization-fail-timeout`/явный `initialize-schema`-чек; логировать URL и причину `SQLException` до инициализации JPA |
| S7 | Занятый порт 8080 (второй экземпляр) | `--server.port=8080` при живом первом | **Падает**, exit 1, **17.2 с**; `APPLICATION FAILED TO START` / `Description: Web server failed to start. Port 8080 was already in use.` / `Action:` — **единственный дружелюбный сценарий** | Понятно | Так и оставить |
| S8 | **Пустая БД без миграций** | `createdb healthdiary_empty_check`; `--spring.datasource.url=.../healthdiary_empty_check --server.port=8091` | **Стартует**, `Started Main in 16.145 seconds`, `/v3/api-docs` 200. Затем: `POST /api/auth/login` → **500** `{"error":"JDBC exception executing SQL [select a1_0.id,... from users.accounts ...] [ОШИБКА: отношение \"users.accounts\" не существует]..."}`; `/api/media/<uuid>` (публичный) → **500** `{"error":"PreparedStatementCallback; bad SQL grammar [SELECT mime_type, storage_key FROM surveys.media_assets WHERE id = ?]"}`; `/api/surveys` без токена → **500** с дефолтным телом Spring (`timestamp/status/error/path`), а не 401 | Полная недееспособность без единого признака при старте; SQL и имена таблиц уходят наружу, в т.ч. неаутентифицированным | На старте проверять наличие схемы (`SELECT 1 FROM users.accounts LIMIT 1` + понятная ошибка «база не инициализирована, примените db/schema_current.sql»); вынести `/api/media` из-под исключения только по правам, а не по факту; 500 в фильтре — отдельный обработчик |
| S9 | **Миграции на пустой БД** | `createdb healthdiary_mig_check; psql -f db/migrations/01_registry_core.sql -v ON_ERROR_STOP=1` | **Падает** на строке 35: `ОШИБКА: схема "surveys" не существует` (exit 3). Базовых таблиц (`users.users`, `surveys.survey_templates`…) не создаёт **ни одна** миграция | «Источник истины — миграции» (`db/README.md:54-55`) неверно: схему задаёт дамп, миграции только патчат существующую базу | Либо базовый дамп в git как `00_base_schema.sql`, либо Flyway/Liquibase с baseline = `schema_current.sql`; добавить в `db/tools` проверку «дамп ↔ миграции» (сейчас `check-sql.py` проверяет только скобки/кавычки) |
| S10 | Запуск из корня репозитория (или из IDE с `Working directory = корень`) | `cd <repo root>; java -jar backend-platform/build/libs/... --spring.profiles.active=dev --server.port=8096` | **Падает**, exit 1, **11 с**, тот же `app.crypto.key не задан`; подсказки «рабочий каталог должен быть `backend-platform`» нет (в README это есть, в ошибке — нет) | Потеря времени; параллельно не нашлись бы и `./models` | В сообщении об ошибке печатать `user.dir` и ожидаемый путь `.env`/`models` |
| S11 | **Rate limit** login | 17 × `POST /api/auth/login` с одного IP (своя БД, порт 8091) | Попытки 1–10 → разрешены (любой ответ, включая 500), 11-я → **429**, тело `{"error":"Слишком много попыток. Повторите позже."}`, `Retry-After: 293` | Успешные входы тоже тратят квоту (`RateLimitFilter.java:21-27`); при демо с одного IP (конструктор + телефон + промахи) — блокировка на 5 минут; при 2+ инстансах лимит декоративен | Считать только неуспешные попытки (или отдельные квоты), ключ IP+аккаунт, общий стор (Redis/таблица), проброс `Retry-After` в UI |
| S12 | **Битый JSON** в `POST /api/auth/login` | `{"email":"x",,,"password":123}` | **500** `{"error":"JSON parse error: Unexpected character (',' (code 44)): was expecting double-quote to start field name"}` | 500 вместо 400, в тексте имя Jackson; клиент не отличит «битый запрос» от «сервер упал» | `@ExceptionHandler(HttpMessageNotReadableException)` → 400 `{"error":"Некорректный JSON"}` без деталей |
| S13 | `GET /api/helper/history` без `userId` | Запрос с валидным токеном, без параметра | **400** (подтверждено координатором; причина — `@RequestParam UUID userId` без `required=false`, `MessageController.java:34-41`). Тело — стандартная ошибка Spring, **не** `{"error":"..."}` | Клиент не получает объяснения; параметр при этом не нужен: пациент берётся из токена, `userId` используется только для сравнения с `accountId` | Сделать параметр необязательным (или убрать), привести тело к `{"error"}`; мобильный клиент этот эндпоинт **не вызывает вообще** (см. 3.6) |
| S14 | Адрес API в APK | Извлечение `classes*.dex` из `app-debug.apk` / `app-release-unsigned.apk` | debug APK содержит `http://192.168.0.102:8080/`; release — `https://api.healthdiary.ru/`. Документированный дефолт debug — `10.0.2.2` (`app/build.gradle.kts:13-14`) | Собранный APK работает только в сети 192.168.0.0/24; в другом окружении — офлайн-режим без объяснения; `api.healthdiary.ru` в DNS не резолвится (домен владельца) | Писать адрес в BuildConfig из CI/локального файла вне git; в приложении показывать текущий `API_BASE_URL` в настройках/диагностике |
| S15 | `-PapiBaseUrl` и configuration cache | `:app:generateDebugBuildConfig -PapiBaseUrl=http://10.1.2.3:8080/` дважды | Переопределение **работает**: BuildConfig меняется на `http://10.1.2.3:8080/`; повторный запуск — `up-to-date/Configuration cache entry reused`, значение сохраняется. **Опровержение гипотезы** о «старом адресе из кэша»: кэш инвалидируется по project property. **Но**: любой запуск задачи **без** `-PapiBaseUrl` (я запускал `:app:testDebugUnitTest`) молча перезаписывает BuildConfig на `10.0.2.2` — адрес меняется «сам» | Сборка с забытым флагом даёт APK с другим адресом, чем ожидалось; кэш тут не виноват | Значение по умолчанию — только в одном месте + предупреждение в логе сборки; в `assemble*` печатать итоговый `API_BASE_URL` |
| S16 | Конструктор при выключенном backend | По коду: `hdApiRequest` (fetch, 8 с таймаут, `app-auth-and-roles.js:454-489`) → `catch` → `offline:true` → `handleLogin` (v146, `:328-359`) входит локальным демо-аккаунтом `creator@healthdiary.ru / HealthDiary123` (`:144-145`) и показывает тост «Сервер недоступен — вход в демонстрационном режиме» | **Не падает**, офлайн-демо работает (проверено чтением кода, не в браузере) | Демо-пароли конструктора **не совпадают** с серверными (`demo@healthdiary.ru / Demo12345`): при живом сервере тот же ввод даёт 401 и **не** уходит в демо; а **любая 5xx** сервера (`:499`) трактуется как «offline» → демо-вход вместо ошибки | Разделить «нет сети» и «сервер ответил 5xx»; унифицировать демо-учётки в одном месте |
| S17 | `logout-all` без пароля | `POST /api/auth/logout-all` с Bearer-токеном (`AuthController.java:77-81`) | По коду: 204, все сессии аккаунта удалены, пароль не запрашивается | Украденный токен = разлогин всех устройств; пароль при этом не меняется | Требовать пароль/повторную аутентификацию для «выйти везде» и обязательно — для смены пароля/удаления |
| S18 | Удаление аккаунта | `DELETE /api/auth/account/{accountId}` (`AuthController.java:83-93`, `AuthService.java:274-290`) | По коду: без пароля; удаляются профиль, прохождения, чат, **а также шаблоны аккаунта с прохождениями и ответами других пациентов** и файлы картинок (`:311-457`, `:532-555`) | Необратимая потеря чужих данных; нет soft-delete и уведомления | Запретить физическое удаление шаблонов с чужими прохождениями (архив/передача владельцу); для аккаунта — анонимизация; подтверждение паролем |
| S19 | Интеграционные тесты на рабочей БД | `gradlew integrationTest` (`AuthProfileIT.java:31-32`, профиль `dev`) | По коду/README (`backend-platform/README.md:266-268`): тест поднимает приложение, регистрирует и удаляет аккаунты **в базе `DB`**, тратит квоту rate limit | Прогон тестов модифицирует демо-базу; при падении теста остаются мусорные аккаунты | Тестовая БД через Testcontainers/отдельный `healthdiary_test`, `@Transactional`+откат или отдельная схема |
| S20 | Qdrant не запущен | Штатный dev-старт | WARN `io.qdrant.client.QdrantGrpcClient: Failed to obtain server version...` | Ничего не ломает; вводит в заблуждение (Qdrant в коде не используется) | Убрать `spring-ai-starter-vector-store-qdrant` из зависимостей |
| S21 | Проверка «без .env» через `--spring.config.import=` | `--spring.config.import=` (порт 8095) | **Не сработало**: приложение стартовало за 9.6 с с ключами из `.env` (keyId `dc0b8c603d8a6aa4`) | Пустой CLI-аргумент не отменяет `spring.config.import` из `application-dev.properties:16` | Фиксирую как наблюдение: отключать `.env` нужно переименованием/`APP_*`-пустыми, иначе легко получить ложный «успешный» тест конфигурации |

---

## 3. Противоречия, дубли и «двойные источники правды»

### 3.1. Расписание: генератор против `ensureTodayInstance` против `meta.schedule`

| Место | Что делает | Противоречие |
|---|---|---|
| `SurveyInstanceGenerator.java:82-138` | Разворачивает назначения на диапазон, «сегодня» считает **в зоне назначения** (`:104`), дефолт зоны — **UTC** (`:69`) | Комментарий `:55` утверждает «Конструктор пишет `Europe/Moscow`; «сегодня» тоже считается в зоне расписания» — верно только при заполненном `timezone_name` |
| `AssignmentService.java:322-341` | После создания назначения проверяет «есть ли прохождение на сегодня» **жёстко в `Europe/Moscow`** (`DEFAULT_TIMEZONE`, `:51`) и вызывает `generate(today, today)` | Игнорирует фактическую зону расписания; при иной зоне (валидной по `:763-777`) проверяет не тот день |
| `AssignmentService.java:291-319` | `ensureTodayInstance` вызывается **только если `result.created()`** | Повторное «взять себе» уже существующего назначения не создаёт прохождение — карточка не появится, пока клиент не дёрнет `/api/surveys` (там сгенерируется) |
| `SurveyService.java:224-262` | `GET /api/surveys` вызывает `generate`, затем читает окно `from-1..to+2` в **UTC** (`:239-242`) и фильтрует по дате из DTO | Окно посчитано в UTC, дата прохождения — в зоне расписания: фильтр по датам может отрезать/пропустить граничные сутки |
| `ConstructorSurveyService.java:456-539` | Пишет расписание из `meta.schedule`: `daily/weekly/monthly/times/custom` | В реестре `surveys.schedule_modes` есть ещё `weekdays` (историч.); генератор его **не понимает** (`SurveyInstanceGenerator.java:566-579`, `default -> false`) → назначение молча не срабатывает никогда |
| `SurveyService.java:311-331` + `AssignmentService.java:589-656` | Читают расписание «для отдачи наружу» двумя разными преобразователями (дни недели 0–6 у конструктора и 1–7 в БД) | Два независимых маппинга ISO↔UI (`AssignmentService.java:490-511` и `:629-636`) — при правке одного второй тихо рассинхронизируется |

### 3.2. Таймзоны и «сегодня»: четыре ответа на один вопрос

| Файл:строка | Значение | Комментарий |
|---|---|---|
| `SurveyController.java:46` | `LocalDate.now(ZoneOffset.UTC)` — «сегодня» для `GET /api/surveys` | UTC |
| `SurveyService.java:282-285` | `getTodaySurveys` — UTC, с комментарием «расписание... на текущем этапе конструктор всегда пишет UTC» | Прямо противоречит `AssignmentService.java:41-43` («Конструктор пишет `Europe/Moscow`») и `DEFAULT_TIMEZONE` |
| `StatisticsService.java:52,87,143` | `Europe/Moscow` | Комментарий `:28-31`: «той же, в которой генератор создаёт прохождения, иначе 00:30 по Москве попадало бы во вчера» — верно только для московских назначений |
| `ClinicianService.java:45,329,504` | `Europe/Moscow` | Кабинет |
| `SurveyInstanceGenerator.java:69` | `DEFAULT_ZONE = ZoneOffset.UTC` | Молчаливая подмена при пустой/битой зоне |
| `SurveyInstanceDto.java:83` | `zone == null ? ZoneId.systemDefault() : zone` | На сервере в UTC — UTC; в dev на этой машине — MSK: поведение зависит от `user.timezone` |
| `ProfileService.java:230-242` | версия профиля — epoch millis в UTC | Третья шкала рядом с ISO и `OffsetDateTime` |

Практический эффект: между 00:00 и 03:00 MSK (UTC ещё вчера) `/api/surveys/today`, календарь статистики и карточка врача могут относить одно прохождение к разным дням. В остальное время расхождение не проявляется — поэтому `S0` и проверки координатора его не ловят.

### 3.3. Уровни доступа: 6 в БД, 4 в UI, 1 в проверках

- Реестр `surveys.access_levels`: `all`, `assigned`, `organization`, `link`, `groups`, `private` (проверено запросом). В коде набор продублирован: `ConstructorSurveyService.java:70-71`.
- UI конструктора предлагает только 4: `all`, `organization`, `link`, `groups` (`create.html:68`), значение по умолчанию — `all` (`app-state-dashboard.js:24`).
- Бэкенд **реально проверяет только `all`**: каталог (`AssignmentService.java:120`), «взять себе» (`:156-161`). `organization`, `link`, `groups`, `private`, `assigned` — неотличимы друг от друга и означают «нигде не показывать».
- `ConstructorSurveyService.resolveAccessLevel` (`:1041-1050`): `null` → **`all`** (публично), хотя комментарий рядом — «неизвестный уровень не должен случайно стать публичным». В `saveDraft` защита есть (`accessLevelForSave`, `:1066-1093`), в `createDraft` её **нет** (`:126`) — две разные политики для одного поля.
- Текст отказа при публикации (`:509-516`) предлагает «назначить пациентам», «по ссылке», «приватный» — первые двух в UI нет (`assigned` есть только в БД).
- `meta.access` (JSON конструктора) ↔ `survey_templates.access_level` (колонка) ↔ реестр — три представления; ни один код не проверяет согласованность.

### 3.4. Роли: три набора

- Бэкенд: `clinician`, `survey_architect`, `admin` (`ClinicianAccess.java:26-29`, дублируется в SQL `:54`).
- План API (`docs/backend-api-plan.md:12`): `survey_architect`, `analytics_viewer` — роли `analytics_viewer` в коде нет, `clinician` в плане нет.
- Конструктор: `creator` / `analytics` (`app-auth-and-roles.js:144-145`) — это UI-роли, они не связаны с серверными: любой пациент может нажать «Аналитик», но кабинет ответит `403`.
- `ClinicianAccess.CABINET_ROLES` (список ролей) **не используется** — дубликат SQL-строки.

### 3.5. Статусы и даты: три словаря

| Слой | Значения |
|---|---|
| БД `survey_instances.status` | `active`, `partial`, `completed`, `abandoned` |
| API `SurveyInstanceDto.status` | `COMPLETED` / `PENDING` (сведение всего остального, `SurveyInstanceDto.java:101-103`) |
| API `SurveyInstanceDto.statusCode` | сырое значение из БД |
| Мобильный клиент | читает оба (`SurveyInstanceDto.kt:8,18`), но домен использует `status` |
| `display_status` вопроса | `unknown` (снапшот, `SurveyInstanceGenerator.java:341`) → `answered` (`SurveyService.java:155`) |
| Календарь статистики | `completed`/`partial`/`missed`/`none` (`StatisticsService.java:221-233`) |

Даты: `yyyy-MM-dd` (DTO), ISO-момент `OffsetDateTime` (`startedAt`/`completedAt`), epoch millis (версия профиля, `updatedAt`), локальное время `HH:mm` (`time_of_day`), `LocalDate` (ожидаемые дни). Пять форматов в одном API-контуре — каждая новая интеграция будет спотыкаться.

### 3.6. Контракты mobile ↔ backend ↔ constructor

| Расхождение | Где | Чем грозит |
|---|---|---|
| `AnswerDto` без `optionId`/`selectedOptions`; `questionText` помечен устаревшим и всё равно присылается | `backend/dto/AnswerDto.java:12-26` ↔ `mobile/.../dto/AnswerDto.kt:12-18` | Выбор варианта сохраняется как текст; баллы/селекты невозможны (R6) |
| `GET /api/helper/history` требует `userId` (обязательный, неиспользуемый) | `MessageController.java:34-41`; mobile: `HelperApi.kt` содержит **только** `POST api/helper/advice` | Эндпоинт мёртв: 400 без параметра, мобильный клиент его не вызывает; тело 400 — не `{"error"}` |
| `GET /api/surveys/today` требует `userId`, `GET /api/surveys` — нет | `SurveyController.java:40-84`; mobile `SurveysApi.kt:22-36` | Эпоха «передаём userId» не закончена: клиент шлёт локальный `accountId`, который может не совпасть с серверным (`ProfileRepository.kt:511-512` умеет различать, `SurveyRepository.kt:341-343` — нет) → `403` в фолбэке |
| `GET /api/statistics/categories` принимает `userId` опционально | `StatisticsController.java:48-60`; mobile `SurveysApi.kt:59-62` (`userId = null`) | Лишний параметр-легаси в трёх эндпоинтах по-разному |
| `SurveyInstanceDto.surveyType` на клиенте — enum, на сервере — `SurveyType` с `daily` по умолчанию | `SurveyInstanceDto.java:55-59`, `SurveyService.java:354-364` | «times» отдаётся как `daily`; UI не может отличить 3 прохождения в день от 3 разных опросов |
| Ошибки: `{"error":"текст"}`, дефолтное тело Spring (`timestamp/status/error/path`) и `{"error":{code,message,issues}}` (план) | `GlobalExceptionHandler.java:68-73`, `ApiErrors.kt:42-46`, `docs/backend-api-plan.md:20-26` | Клиент парсит `error` как строку; на объект/дефолтное тело молча уходит в «Сервер временно недоступен» |
| `If-Match`/`ETag`: сервер требует для профиля, конструктор не отправляет вовсе | `ProfileController.java:44-73`, `mobile/.../ProfileApi.kt:41-46` ↔ `app-auth-and-roles.js` (нет `If-Match`) | Автосохранение конструктора перезаписывает чужие правки; план API (`backend-api-plan.md:14,128`) требовал `If-Match` на черновик — не реализовано |
| CORS разрешает только `Authorization`/`Content-Type` | `WebCorsConfig.java:35-36` | `If-Match` из браузера (если появится профиль в вебе) не пройдёт preflight → `404/400` без объяснения (R14) |

### 3.7. Дубли логики

| Дубль | Файлы | Комментарий |
|---|---|---|
| Версия профиля: клиент (`ProfileConflict`) + сервер (`If-Match`) | `mobile/.../sync/ProfileConflict.kt:50-68` ↔ `ProfileService.java:100-202`, `ProfileVersion.java` | Два независимых разрешения конфликта; клиент решает по времени, сервер — по версии; ветка `PUSH_LOCAL` с устаревшим `If-Match` даёт `412` и второй проход (`ProfileRepository.kt:339-357`) — работает, но правил два |
| Выход: `logout` best-effort + `logout-all` | `SessionManager.kt:127`, `AuthRepository.kt:534-560` ↔ `TokenService.java:129-159` | Разное поведение (204/401), разная обработка ошибок, две политики «что считать выходом» |
| Нормализация кода доступа | `AssignmentService.java:712-714` и `SurveyAccessCodeService.java:182-184` | Идентичные реализации, второй комментарий сам называет себя копией; разойдутся при правке алфавита |
| «Очереди» мобильного клиента | `OutboxRepository` (ответы), `AccountQueueProcessor` (пароль/удаление), `ServerJobCodec` | Три механизма с разными правилами ретраев; `SyncFailure` применяется только к outbox |
| Проверки владения | `MessageController.requireSameAccount` (`:70-74`), `SurveyController.requireSameAccount` (`:145-149`), `ProfileController.requireSameAccount` (`:75-79`), `StatisticsController` (`:53-55`) | Четыре копии одной проверки `userId == token.accountId`; в двух эндпоинтах значение берётся из токена, в двух — из параметра |
| Обработка 401/404 | `ApiErrors.kt:19-38` (текст) ↔ `SyncFailure.kt:52-71` (класс ошибки) ↔ `ApiAuthFilter.java:72-77` (тело 401) | Три места решают судьбу одного кода |
| `ensureTodayInstance` против `generate` | `AssignmentService.java:322-342` ↔ `SurveyInstanceGenerator.java:82-138` | Два способа «сделать сегодняшнее прохождение» |
| Профиль: клиентский `ProfileConflict` + серверные 412/428 | см. выше | — |

### 3.8. Мёртвый и легаси-код

| Объект | Файл:строка | Статус |
|---|---|---|
| `POST /api/surveys/create` → 410 | `SurveyController.java:96-106` | Намеренный отказ; ни один клиент не вызывает |
| `GET /api/helper/advice` (устаревший GET с медтекстом в URL) | `MessageController.java:59-68` | Живой вход, но противоречит собственному решению «медтекст не в URL»; мобильный клиент не использует |
| `EmbeddingService` / `SpringAiEmbeddingService` | `rag/embedding/*`, вызов только в комментарии `Main.java:25-44` | Мёртвый слой, но тянет 2.2 ГБ модель в старт (R7) |
| `QuestionSelector` / `SimpleQuestionSelector` | `recommendation/*` | Не используются нигде |
| Баллы в БД | `surveys.survey_question_scoring`, `survey_option_scores`, `survey_score_*` | Только `DELETE` при удалении аккаунта (`AuthService.java:382-402`), ни одной записи API не делает (`ConstructorSurveyService.java:44-46`) |
| `ClinicianAccess.CABINET_ROLES` | `ClinicianAccess.java:26-29` | Объявлен, не используется |
| Дубли `handleLogin`/`handleRegister` в конструкторе | `app-auth-and-roles.js:280-321` (мёртвая версия) и `:328-402` (рабочая) | Вторая переопределяет первую; при правке легко поправить не ту |
| `HD_API_BASE` | `app-auth-and-roles.js:419` | Захардкожен (документировано как ограничение, `docs/deployment.md:668-692`) |
| Демо-пароли в открытом виде | `app-auth-and-roles.js:144-145` | Локальные демо-учётки; расходятся с серверными |
| `docs/backend-api-plan.md` | `:4` — «серверного кода в проекте нет» | Документ противоречит репозиторию (15 контроллеров) |
| `MockData` | `mobile/.../data/mock/MockData.kt` | **Не мёртв**: фолбэк пустого каталога (`SurveyRepository.kt:282-307`) |

### 3.9. Обработка ошибок

- `GlobalExceptionHandler.java:62-66`: `RuntimeException` → **500 + `e.getMessage()`**. Это ловит всё, что не описано явно: `HttpMessageNotReadableException` (S12), `EmptyResultDataAccessException` (`ConstructorSurveyService.java:596-613`, `queryForObject` без строки), `DataIntegrityViolationException`, `InvalidMediaTypeException` (`MediaController.java:77`).
- `SurveyService.java:60,91,138,141` — `RuntimeException("Опрос не найден")`, `("Вопрос не найден")`, `("Вопрос не принадлежит этому опросу")`: должно быть 404/404/400, получается 500. `MessageService.java:47` — то же.
- `ConstructorSurveyService.java:821,1174,1212` — `IllegalStateException` → 500 с текстом.
- `ResponseStatusException` — 100+ мест, статус и текст в порядке, но `GlobalExceptionHandler.java:57-60` не логирует их вовсе (0 следов в логе) и делает `HttpStatus.valueOf(...)` — нестандартный числовой статус даст `IllegalArgumentException` → 500.
- Тела ошибок несовместимы: `{"error":"текст"}` (наш handler), дефолтное Spring-тело (`/api/media` при исключении в фильтре, S8), `{"error":{"code",...}}` (только в плане).
- Мобильный клиент печатает `error` **как есть** (`ApiErrors.kt:42-46`), поэтому SQL-текст и имена исключений доходят до экрана пациента.

### 3.10. Безопасность (по коду, без атак)

| Находка | Файл:строка | Оценка |
|---|---|---|
| **Ключ шифрования dev = keyId прошлого «публичного» dev-ключа**: `.env` даёт `current=dc0b8c603d8a6aa4`, и `docs/audit-2026-10-24.md:58` фиксирует, что именно этот keyId совпал с ключом, выводимым из литералов в исходниках (литералы удалены, ключ — тот же) | `.env:6`, `EnvKeyProvider.java:157-168`, аудит `:58` | **Высокий**: дамп/бэкап расшифровывается тем, у кого был репозиторий до фикса. Нужна ротация + `APP_CRYPTO_REENCRYPT=true` (раннер есть) и новый ключ в `.env` |
| `emailHash` = ключ шифрования | `.env:12`, лог `emailHash=same-as-current`, `EnvKeyProvider.java:67-76` | В dev предупреждения нет; вне dev — WARN. Ротация ключа шифрования сломает вход (в dev), т.к. `email_hash` посчитан тем же ключом |
| Rate limit in-memory, по IP, `MAX_KEYS=10 000` с полной очисткой карты | `RateLimitService.java:42,133-155` | Обход при 2+ инстансах; сброс при переполнении; IP-ключ при NAT — общий на всех |
| `X-Forwarded-For` учитывается только при `TRUST_FORWARDED_FOR=true` | `RateLimitFilter.java:151-186` | Реализовано аккуратно (сворачивание обёрток) — ок |
| Медиа публично | `ApiAuthFilter.java:84-92`, `MediaController.java:48-80`, `cachePublic()` `:78` | UUID неперебираем, но данные не аутентифицированы и кэшируются на сутки публично |
| CORS: список origin'ов, без `If-Match` | `CorsOrigins.java:36-37`, `WebCorsConfig.java:32-38` | См. R14 |
| `spring.jpa.open-in-view` = true (свойства нет) | `application.properties` (нет `spring.jpa.open-in-view`), WARN при старте | Ленивые сущности в контроллерах; в текущем коде не эксплуатируется, но это скрытая связность слоёв |
| Пароли: PBKDF2 | `PasswordHasher.java` | Ок; но политика минимальная (8 символов, без email-подтверждения и сброса — `README.md:...`) |
| Токены: opaque, SHA-256 в БД, TTL 30 дней | `TokenService.java:95-119` | Ок, но 30 дней + отсутствие «выйти везде по паролю» |
| Статические страницы/`/v3/api-docs` | dev — открыт, prod — закрыт (`ApiAuthFilter.java:100-105`, `application.properties:98-99`) | Ок |
| 500 с SQL/исключениями наружу | S8, S12 | Средний (информационное раскрытие) |

---

## 4. Архитектура, абстракции, адаптивность

### 4.1. Размер и связность

| Класс | Строк | Что внутри |
|---|---|---|
| `ConstructorSurveyService` | 1224 | CRUD шаблонов/версий, проекции вопросов/вариантов, картинки (base64→файл→sha256), расписание `meta.schedule`, публикация, форк, копия, владение, доступ, сериализация JSON |
| `AssignmentService` | 864 | Каталог, take/redeem/assign, расписание (запись+чтение+нормализация), коды доступа, ensureTodayInstance |
| `AuthService` | 608 | Регистрация/вход/смена пароля/logout/logout-all/**каскадное удаление аккаунта на ~150 строк raw SQL** + удаление файлов после коммита |
| `ClinicianService` | 533 | Кабинет: пациенты, прохождения, ответы, старт приёма |
| `SurveyInstanceGenerator` | 597 | Генерация + `expectedDays` + чтение назначений + снимки вопросов |
| `SurveyService` | 394 | Чтение прохождений, запись ответов, пересчёт прогресса |
| `StatisticsService` | 369 | Категории + календарь + пропуски |

Слои смешаны:
- **Бизнес-логика в контроллерах**: `SurveyController.java:40-71` (расчёт диапазона дат и UTC-«сегодня»), `StatisticsController.java:75-98` (разбор и ограничение диапазона), `ProfileController.java:68-73` (формирование `ETag`), `AuthController.java:40-42,89-91` (проверки владения).
- **JPA и JDBC в одном классе**: `AuthService` (≈30 raw SQL + репозитории), `ProfileService` (JPA), `AssignmentService`/`ConstructorSurveyService`/`SurveyInstanceGenerator` (только JDBC), `SurveyService` (JPA + `jdbc.queryForList` в `readAssignmentSchedule`).
- **Транзакции**: `jakarta.transaction.Transactional` (`SurveyService`) и `org.springframework.transaction.annotation.Transactional` (`AuthService`) вперемешку; `@Transactional(readOnly = true)` на методах, которые пишут (`SurveyInstanceGenerator.expectedDays` — только читает, ок; но `StatisticsService.getDaysStats` помечен `@Transactional` и вызывает генератор — пишет из «читающего» endpoint).
- **`GET`, который пишет**: `GET /api/surveys` и `GET /api/statistics/days` создают прохождения в БД → не идемпотентно на уровне кэшей/прокси, ломает read-replica.
- **Ошибки как API**: исключения используют текст как контракт (`ResponseStatusException(reason)` попадает в UI).

### 4.2. Что и сколько мест править при типовых изменениях

| Изменение | Где править | Объём/риск |
|---|---|---|
| **Новый тип вопроса** | `ConstructorSurveyService.TYPE_CODES:54-68`; `writeProjections`/`writeOptions`; реестр `surveys.question_type_registry`; `SurveyService.toDto:369-387`; mobile `QuestionCard.kt`/`AnswerOption.kt`; UI конструктора | 6–7 мест, 1–2 дня, высокий риск «сервер знает тип, клиент — нет» |
| **Новое поле профиля** | `ProfileDto`, `ProfileService.toDto/putProfile`, миграция (`users.patient_profiles`), mobile `ProfileDto`+`UserProfile`+`ProfileRepository` (SQL-колонки + версия `AppDatabase`), `ProfileScreen` | 8+ мест, 1 день; забытая миграция mobile = крэш SQLite |
| **Новая роль** | `ClinicianAccess` (SQL + неиспользуемая константа), `users.account_roles`, publish-guard (`ConstructorSurveyService.publish`), UI конструктора, `backend-api-plan.md` | 5 мест, полдня; легко забыть publish-guard |
| **Изменить расписание/таймзону** | `SurveyController:46`, `SurveyService:277-285`, `StatisticsService:52`, `ClinicianService:45`, `SurveyInstanceGenerator:69`, `AssignmentService:51,322-341`, `ConstructorSurveyService:456-539`, mobile `DateFormats.kt` | 8+ мест; центрального «Clock/ZoneProvider» нет — это главный техдолг |
| **Новый уровень доступа** | реестр `access_levels`, `ACCESS_LEVELS:70-71`, `resolveAccessLevel`, `accessLevelForSave`, `catalog:120`, `take:156`, `publish:506-516`, `create.html:68` | 7 мест; проверки доступа живут в 3 сервисах |
| **Смена LLM-провайдера** | `LLMClient`, `GigaChatConfig`, `ChatService`, `LLMService`, `PromptRedactor` | 4 места — **единственное хорошо абстрагированное изменение** (интерфейс есть) |
| **Новая версия API** | механизма нет: пути зашиты (`/api/...`) в контроллерах, в mobile Retrofit-интерфейсах, в конструкторе (`HD_API_BASE+path`), в плане (`/api/v1` так и не появился) | «0 из 0»: нужен префикс + хотя бы один слой клиента; сейчас любое ломающее изменение = одновременный релиз всех трёх клиентов |
| **Миграция БД** | `db/migrations/NN`, `db/schema_current.sql`, `db/README.md`, ручной прогон `psql` | Нет раннера, нет проверки дрейфа; миграции несамодостаточны (S9) |
| **Локализация** | строки в Kotlin (сотни), Java (тексты ошибок), JS конструктора; `strings.xml` — 70 байт | Фактически «нет»: потребуется вынести ~все пользовательские строки |
| **Смена адреса API** | mobile `app/build.gradle.kts:13-27` (+ флаг сборки), конструктор `app-auth-and-roles.js:419` + правка статики при деплое (`docs/deployment.md:680-688`) | 2 места, но оба «ручные»; для конструктора — правка файла в проде |

### 4.3. Слои и абстракции: итог

- Абстракции есть там, где больно (крипто: `KeyProvider`), и нет там, где нужно (время: нет единого `Clock`/`Zone`; расписание: два писателя; доступ: три уровня проверки).
- Контроллеры знают про даты, ETag и владение; сервисы знают про HTTP-статусы (`ResponseStatusException` в 6 сервисах); репозитории смешаны с raw SQL.
- DTO-слой формально есть (46 классов), но контракт фактически задаётся именами полей сущностей (`SurveyInstanceDto`, `ClinicianInstanceDto`).

---

## 5. Тесты и документация: расхождения

### 5.1. Что реально проверено тестами

| Набор | Факт | Покрытие |
|---|---|---|
| Backend unit | **74 теста, 0 падений**, `gradlew unitTest` 5 с (воспроизвёл). Файлов — 10 | Только чистая логика: крипто, ключи, токены/хеши, версия профиля, prompt-редактор, rate-limit сервис/ключ |
| Backend IT | `AuthProfileIT` — `@SpringBootTest` + профиль `dev` → **пишет в рабочую БД** | 1 сценарий register/login/profile/delete |
| Mobile unit | **Задокументированная команда `gradlew :app:testDebugUnitTest` падает** в этом окружении: `Process 'Gradle Test Executor 1' finished with non-zero exit value 1`, отчёт «1 tests 1 failures», 0 тестов выполнено (воспроизвёл) | README сам предупреждает (`mobile-platform/README.md:1034-1044`, команда — `:1034`) и предлагает запуск JUnit напрямую; **106 проверок я не воспроизвёл** |
| Frontend (конструктор) | `tools/check-project.mjs` — только синтаксис/ссылки/порядок скриптов | Поведения нет вообще |
| E2E / UI / миграции | Нет нигде | — |

Чего не покрыто вовсе: контроллеры и HTTP-коды (S12/S13 никто бы не заметил), права доступа, расписание/генератор, статистика, конструктор (сохранение/публикация), миграции, конвертация времени, интеграция с GigaChat.

### 5.2. Документация

| Документ | Расхождение |
|---|---|
| `docs/audit-2026-10-24.md` | **Устарел**: находки F-02a (dev-ключ), F-04 (ничей шаблон), F-06 (нет rate limit), F-14 (passthrough в `decrypt`), F-23 (нет серверной версии профиля), F-30 (устаревший дамп) в коде **исправлены** (S2/S3, `ConstructorSurveyService.java:978-987`, `RateLimitFilter`, `CryptoService.java:96-142`, `ProfileController`/`ProfileService`, `db/schema_current.sql` — 58 таблиц, совпадают с живой БД), но отчёт этого не отражает: статуса «исправлено» нет, читатель считает дыры открытыми |
| `docs/backend-api-plan.md:4` | «серверного кода в проекте нет» — противоречит 15 контроллерам; план описывает `/api/v1`, HttpOnly+CSRF, роли `survey_architect`/`analytics_viewer`, ошибки `{error:{code,message,issues}}` и `422` — в коде ничего этого нет |
| `db/README.md:9-36,52-84` | Честно про снимок, но «источник истины — миграции» (S9) не выполняется: миграции не создают базовую схему |
| `docs/deployment.md:668-692` | Захардкоженный `HD_API_BASE` задокументирован как известное ограничение (плюс), но мобильный адрес и private-IP в APK там не упомянуты |
| `backend-platform/README.md:100-101,109` | Демо-учётки сервера (`demo@…/Demo12345`) — верно; но конструктор в офлайне использует **другие** (`creator@…/HealthDiary123`) и это нигде не сопоставлено |
| `backend-platform/README.md:260-268` | Отмечает, что IT-тесты пишут в ту же базу — но не как ограничение, а как факт |
| `mobile-platform/README.md:999,1034-1044` | «106 проверок» + команда, которая в этом окружении не выполняется (проверено) |
| `docs/architecture` / `CONTEXT.md` | `HealthDiary_Constructor/CONTEXT.md` — про статический конструктор; серверной архитектуры (фильтры, слои, время) в документации нет |

---

## 6. Что проверено и что нет

### Проверено фактически (мои прогоны)

1. Холодный старт boot-jar с `.env` на 8095 — успешно (9.558 с).
2. Старт без `.env` (временное переименование) — падение за 9.3 с, код 1, текст причины есть.
3. Пустые ключи, мусор в base64 — падение за 10.1 с и 11.1 с.
4. Старт без ONNX-модели — падение за 8.7 с (`missing.onnx`).
5. Старт без PostgreSQL (5433/nodb) — падение за 5.2 с, причина замаскирована Hibernate/NPE.
6. Старт с пустой БД — успешен (16.145 с); login → 500 с SQL; `/api/media/<uuid>` → 500 с SQL; `/api/surveys` без токена → 500 дефолтным телом.
7. Занятый порт 8080 — понятная ошибка (`APPLICATION FAILED TO START`), 17.2 с.
8. Запуск из корня репозитория — падение за 11 с (тот же ключ).
9. Миграция 01 на пустой БД — ошибка «схема surveys не существует».
10. Rate limit: 10 разрешено, 11-й → 429 `Retry-After: 293`.
11. Битый JSON в login — 500 с текстом Jackson.
12. Сверка схемы: живая БД = 58 таблиц = `db/schema_current.sql`; индексы `idx_accounts_email_hash`, `idx_answers_client_id`, `one_active_assignment_per_patient_template`, `one_instance_per_patient_template_start` на месте; 6 представлений; колонки `sessions.token_hash`, `accounts.email_hash`, `answers.client_id` есть.
13. Реестры БД: `access_levels` (6), `assignment_policies` (5), `respondent_kinds` (3), `schedule_modes` (6, включая `weekdays`).
14. Backend unit-тесты: 74/74.
15. Mobile unit-тесты: документированная команда падает (0 тестов).
16. APK: debug содержит `http://192.168.0.102:8080/`, release — `https://api.healthdiary.ru/` (разбор dex).
17. `-PapiBaseUrl` меняет BuildConfig, configuration cache инвалидируется; запуск задачи без флага перезаписывает адрес на `10.0.2.2` (восстановил значение APK).
18. Косвенно (передано координатором, в коде согласуется): эндпоинты логина/профиля/опросов/статистики/кабинета/конструктора отвечают 200 на рабочем `:8080`; `GET /api/helper/history` без `userId` → 400; `POST /api/helper/advice` → 503 без ключа.

### Не проверено (и почему)

- **Браузер и эмулятор/телефон**: не запускались. Всё про конструктор и мобильный клиент — чтение кода; поведение UI (офлайн-демо, тосты, 429/500 на экране) не наблюдалось.
- **GigaChat**: ключа нет, запрос не отправлялся (запрещено условием); 503 подтверждается только кодом и логом конфигурации.
- **`logout-all`, удаление аккаунта, смена пароля на живых демо-аккаунтах**: не запускались по условию; выводы — из кода.
- **Интеграционные тесты**: не запускал (пишут в рабочую БД).
- **Нагрузка, конкурентность, transaction-гонки**: без нагрузочных прогонов; выводы о гонках — из чтения (блокировки строк в `ProfileService`/`AssignmentService.loadCode` есть).
- **Прод-профиль, HTTPS, обратный прокси, systemd**: не разворачивалось.
- **Миграции 01–22 целиком**: применить нельзя (нет базовой схемы, см. S9); проверял только снимок против живой БД и первую миграцию на пустой.
- **Ротация ключей / повторное шифрование**: не запускал (`APP_CRYPTO_REENCRYPT`), чтобы не портить данные.

### Быстрые шаги, которые дадут максимум (по возрастанию цены)

1. `@ExceptionHandler(HttpMessageNotReadableException)` + заменить `RuntimeException` на `ResponseStatusException` в `SurveyService`/`MessageService` — закрывает R2 и половину «странных 500».
2. Проверка схемы на старте (`users.accounts` существует?) — закрывает R1.
3. Один `ScheduleZone`/`Clock`-бин + замена шести мест — закрывает R4/R5.
4. `FailureAnalyzer` для ключей/модели — закрывает S2–S5.
5. Отдельная тестовая БД для IT + `GET`-эндпоинты без записи — гигиена.
6. Ротация `APP_CRYPTO_KEY` (R11) — самая дешёвая и самая важная мера по данным.
