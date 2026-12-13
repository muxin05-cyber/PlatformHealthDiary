# backend-platform — серверная часть HealthDiary

Spring Boot 3.3-приложение (Java 23) для веб-конструктора и мобильного клиента
HealthDiary: аутентификация и профиль пациента, конструктор опросов, кабинет
врача, прохождения по расписанию назначения, статистика, Советчик на GigaChat.

- **Стек:** Spring Boot 3.3 (Web MVC), Spring Data JPA + `JdbcTemplate`,
  PostgreSQL (`jdbc:postgresql://localhost:5432/DB`), `chat.giga:gigachat-java`
  (Советчик). Spring AI и Qdrant из зависимостей **убраны** — RAG-слой не
  используется, см. «RAG/эмбеддинги отключены».
  Gradle wrapper — **8.14.3** (Spring Boot 3.3.0 не совместим с Gradle 9:
  `bootJar` падает с `NoSuchMethodError: CopyProcessingSpec.getDirMode()`).
- **Шифрование:** чувствительные поля (`users.users.name/surname`,
  `users.accounts.email`, профиль, болезни, препараты, ответы, сообщения чата) —
  AES-256-GCM, формат `keyId:base64(iv):base64(ciphertext)` (`CryptoService`).
  Расшифровка **строгая**: открытый текст, старый формат без `keyId`, битый
  base64/IV или неизвестный `keyId` дают `null` (а не исходное значение),
  см. «Безопасность».
  Пароли — PBKDF2-HMAC-SHA256, 120 000 итераций, формат
  `pbkdf2_sha256$iterations$salt$hash` (`PasswordHasher`). Bearer-токены в БД
  лежат хешем SHA-256 (`users.sessions.token_hash`).
- **Порт:** 8080 (`server.port` в `application.properties`). Статический
  конструктор отдаётся отдельно на 8765, к API он ходит по HTTP.

## Требования

| Что | Значение |
|---|---|
| JDK | 23, toolchain в `build.gradle`; в этом окружении `C:\Users\Паша\.jdks\corretto-23.0.2` |
| Gradle | wrapper 8.14.3 — установка не нужна, `.\gradlew.bat` |
| PostgreSQL | локально на `localhost:5432`, база `DB` (`postgres` / `12345` в этом окружении) |
| ONNX-модель | **не нужна**: `models/` и `model_fp32.onnx.data` (~2,6 ГБ) для старта и работы не требуются, см. «RAG/эмбеддинги отключены» |
| GigaChat | опционально: `GIGACHAT_AUTH_KEY`; без него Советчик отвечает `503` |

Перед запуском из терминала задайте `JAVA_HOME` (если `java` не в `PATH`):

```powershell
$env:JAVA_HOME = 'C:\Users\Паша\.jdks\corretto-23.0.2'
```

## Переменные окружения

`application.properties` — шаблон: секретов в нём нет, все значения приходят из
окружения (или из `.env` в dev).

| Переменная | Обязательна | Назначение |
|---|---|---|
| `APP_CRYPTO_KEY` | **да**, в любом профиле | ключ шифрования полей, base64 от 32 байт. Пусто → приложение не стартует (`IllegalStateException` с текстом, что задать) |
| `APP_CRYPTO_EMAIL_HASH_KEY` | **да**, в любом профиле | стабильный ключ HMAC email, base64 от 32 байт. От него считается `users.accounts.email_hash`, по которому ищется аккаунт при входе. **Задаётся один раз и не меняется**; в проде должен отличаться от `APP_CRYPTO_KEY` |
| `APP_CRYPTO_PREVIOUS_KEYS` | нет | предыдущие ключи шифрования через запятую (только для чтения старых данных при ротации) |
| `APP_CRYPTO_REENCRYPT` | нет | `true` — одноразовая перешифровка данных текущим ключом при старте (`CryptoReencryptRunner`), по умолчанию `false` |
| `GIGACHAT_AUTH_KEY` | нет | ключ GigaChat. Пусто — приложение стартует, `POST /api/helper/advice` отвечает `503 «GigaChat не настроен»` |
| `DB_USER` / `DB_PASSWORD` | нет | реквизиты PostgreSQL; дефолт — `postgres` / `12345` (локальная база, не боевой пароль) |
| `SPRINGDOC_ENABLED` | нет | `true` включает Swagger вне dev; в dev документация включена и так |
| `APP_MEDIA_DIR` | нет | каталог картинок вопросов, по умолчанию `./media` |
| `APP_AUTH_SESSION_TTL_DAYS` | нет | срок жизни серверной сессии в днях (`app.auth.session-ttl-days`), по умолчанию **30**. `0`/отрицательное → 30, больше `365` → 365 (в лог пишется предупреждение). См. «Аутентификация: сессии, выход, удаление» |
| `APP_CORS_ORIGINS` | нет | origin'ы конструктора через запятую. По умолчанию `http://127.0.0.1:8765,http://localhost:8765`; в проде — `https://constructor.healthdiary.ru`. Тот же список использует ответ `429` |
| `APP_SCHEDULE_TIMEZONE` | нет | зона расписания (`app.schedule.timezone`), по умолчанию **`Europe/Moscow`**. IANA-зона; в ней считаются «сегодня», даты списка прохождений, календаря и кабинета врача. Мусор/пустое значение — приложение не стартует (`IllegalStateException` с понятным текстом). См. «Время и часовой пояс расписания» |
| `TRUST_FORWARDED_FOR` | нет | `true` — ключ rate limit по первому `X-Forwarded-For`. Только за доверенным прокси, который **перезаписывает** заголовок (`proxy_set_header X-Forwarded-For $remote_addr`); по умолчанию `false` |
| `APP_TELEMETRY_IP_HASH_SALT` | нет | соль хэша IP в телеметрии ошибок (`app.telemetry.ip-hash-salt`). По умолчанию константа проекта; на боевом стенде задайте свою и не меняйте — при смене перестанут совпадать `ip_hash` в уже собранных отчётах. Сырой IP не хранится |
| `SPRING_DATASOURCE_URL` | нет | перекрывает `spring.datasource.url`; в проде удобно задать `jdbc:postgresql://127.0.0.1:5432/healthdiary` |

Сгенерировать ключ (base64 от 32 случайных байт). Работает в Windows PowerShell 5.1:

```powershell
$b = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
[Convert]::ToBase64String($b)
```

В PowerShell 7 / .NET 6+ короче:
`[Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`;
если есть OpenSSL — `openssl rand -base64 32`.

Детерминированного dev-ключа в исходниках **больше нет** (аудит F-02a): раньше
`EnvKeyProvider` выводил ключ PBKDF2 из литералов в коде, поэтому ключ знал каждый,
у кого есть репозиторий. Теперь dev берёт ключ из `.env`.

## `.env` для локальной разработки

`.env` подключается **только профилем `dev`** (`spring.config.import` в
`application-dev.properties`); в `application.properties` импорта нет намеренно,
чтобы прод не подхватил dev-ключ.

```powershell
cd backend-platform
Copy-Item .env.example .env      # bash: cp .env.example .env
# заполните APP_CRYPTO_KEY и APP_CRYPTO_EMAIL_HASH_KEY
```

- `.env` в `.gitignore` — **не коммитить**. Шаблон `.env.example` (без секретов)
  коммитится.
- Запускать приложение и тесты из каталога `backend-platform`: путь импорта
  относительный (`./.env`). При запуске из IDE рабочей папкой тоже должен быть
  `backend-platform`.
- Для демо-данных этой машины в `.env` стоит **тот же** ключ, каким посчитаны
  демо-аккаунты: если его изменить, `email_hash` и зашифрованные поля демо
  перестанут читаться, вход `demo@healthdiary.ru` сломается. В проде ключи
  другие и разные между собой.
- Без `.env` (и без переменных окружения) dev-старт падает с понятным сообщением
  про `APP_CRYPTO_KEY`/`APP_CRYPTO_EMAIL_HASH_KEY` — это ожидаемое поведение.

Демо-вход (данные локальной БД): врач `demo@healthdiary.ru` / `Demo12345`,
пациент `patient@healthdiary.ru` / `Patient12345`.

## Запуск

Из каталога `backend-platform`:

```powershell
$env:JAVA_HOME = 'C:\Users\Паша\.jdks\corretto-23.0.2'
.\gradlew.bat bootRun --args="--spring.profiles.active=dev" --no-watch-fs
```

- `--no-watch-fs` отключает файловый watcher Gradle — в этом окружении он
  падает на кириллице в пути.
- Другой порт: `--args="--spring.profiles.active=dev --server.port=8089"`.
- В логе старта: `Crypto keys: current=<keyId>, total=1, emailHash=same-as-current`
  (в dev ключи совпадают осознанно; в проде ожидается `emailHash=separate` и
  предупреждение, если ключи совпали).
- Swagger/OpenAPI — только в dev: `http://127.0.0.1:8080/swagger-ui/index.html`
  (`/v3/api-docs`). Вне dev оба пути отвечают `401`: springdoc выключен.

Статический конструктор (по желанию, из корня репозитория):

```powershell
python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor
```

## Проверка схемы на старте

Пустая или недоступная база больше не даёт «зелёный» старт. `SchemaVerifier`
(`config/SchemaVerifier.java`, регистрация в `META-INF/spring.factories` как
`ApplicationContextInitializer`) до создания Spring-контекста, JPA и встроенного
сервера проверяет ключевые объекты схемы: `users.accounts`, `users.credentials`,
`users.sessions`, `surveys.survey_templates`, `surveys.survey_instances`,
`surveys.media_assets`, `helper.messages`, а также объекты миграций 16–44:
`users.accounts.email_hash`, `users.sessions.token_hash`,
`surveys.answers.client_id`, `surveys.survey_access_codes`,
`users.patient_profiles.updated_at`, `surveys.survey_templates.public_id`,
`surveys.clinician_favorites`, `surveys.clinician_survey_grants`,
`users.doctor_profiles`, `surveys.clinician_patient_notes`,
`surveys.clinician_patient_notes.next_visit_date`,
`surveys.clinician_patient_visits`, `helper.kb_file_formats`,
`helper.kb_documents`, `helper.kb_documents.survey_template_id`,
`helper.kb_chunks`, `helper.kb_chunks.tsv`, `surveys.v_survey_card`,
`users.users.name_hash`, `users.users.surname_hash`,
`surveys.answers.author_account_id`, `surveys.answers.source`,
`users.clinician_hidden_patients`, `users.clinician_patients`,
`users.clinician_history`, `users.admin_audit_log`,
`surveys.survey_templates.repeat_mode`, `surveys.survey_templates.repeat_cycle_days`,
`surveys.survey_templates.repeat_low_score_percent`, `surveys.survey_instances.repeat_type`,
`surveys.survey_templates.archived_at`, `surveys.survey_templates.archive_reason`,
`surveys.survey_templates.archived_by_account_id`, `surveys.survey_assignments.ended_at`,
`surveys.patient_notifications`, `surveys.survey_templates.repeat_low_score_absolute`,
`surveys.survey_instances.plan_block_id` (миграция 40 — связь прохождения с
блоком плана таймлайна для отбора по ответам тестирования) и
`ops.telemetry_errors` (миграция 41 — принятые отчёты об ошибках мобильного
приложения; их же индексы `ops.idx_telemetry_errors_*`), колонки
`users.clinician_patients.status` / `.id` / `.requested_at` / `.responded_at` /
`.requested_by_account_id` (миграция 44 — согласие пациента: без них кабинет
падал бы на «column не существует», а врач видел бы данные пациента, который
запрос не подтвердил) и индексы `users.idx_clinician_patients_request_id`
(уникальный requestId) и `users.idx_clinician_patients_patient_status`. Колонки
проверяются отдельно, потому что существующая, но не домойденная база выглядит
рабочей: вход проходит, а всё остальное падает на SQL о недостающей колонке.

Проверка только читает схему (`to_regclass`, `pg_catalog`), ничего не меняет и
открывает одно соединение на время проверки. На живой базе в лог уходит одна
строка:

```
Схема БД проверена: 7 таблиц, 43 объектов и 19 индексов миграций 16–44 на месте (URL: jdbc:postgresql://localhost:5432/DB)
```

Проверка идёт **до** `Started Main` и до открытия порта: недееспособное
приложение не «зеленеет» в логе и не отвечает клиентам `500`. Исключение
пробрасывается наверх, процесс завершается с кодом **1**.

Почему это `ApplicationContextInitializer`, а не `ApplicationRunner`: `Started
Main` и старт Tomcat происходят раньше `ApplicationRunner`, а Hibernate при
инициализации сам подключается к БД, чтобы определить диалект, и на мёртвом
сервере падал бы первым с невнятным «Unable to determine Dialect without JDBC
metadata». Проверка стоит раньше JPA, поэтому сообщение всегда наше.

### Пустая база (схема не применена)

```
ERROR ... org.backend.config.SchemaVerifier : База не инициализирована: не найдены объекты схемы: users.accounts (таблица), … . Примените db/schema_current.sql (пустая БД) или миграции 16–44 (существующая), см. db/README.md. URL БД: jdbc:postgresql://localhost:5432/…
java.lang.IllegalStateException: База не инициализирована: …
```

Порт не открывается, приложение завершилось. Что делать:

- **пустая БД** — поднять снимком схемы одной командой (см.
  [`db/README.md`](../db/README.md)): `.\db\bootstrap.ps1 -Database DB`;
- **существующая база** — применить миграции 16–44 по порядку (снимок на базу с
  данными не накатывается), см. раздел «База данных и миграции» ниже.

### База недоступна

PostgreSQL не запущен, базы нет или неверны `DB_USER`/`DB_PASSWORD`:

```
ERROR ... org.backend.config.SchemaVerifier : База данных недоступна: jdbc:postgresql://localhost:5499/nodb. Проверьте, что PostgreSQL запущен, база создана, а логин и пароль (DB_USER/DB_PASSWORD) верны. Схема не проверена, приложение остановлено.
ERROR ... org.backend.config.SchemaVerifier : Причина: java.net.ConnectException: Connection refused: getsockopt
```

Тоже exit 1. В сообщении только URL базы — пароль не попадает ни в ответ, ни в лог.

### Open Session in View

`spring.jpa.open-in-view=false`: сессия Hibernate не живёт до конца HTTP-ответа,
ленивые поля не догружаются после ответа контроллера (лишнее соединение и скрытые
N+1). Выборки сервисов и так выполняются внутри своих транзакций. Режим,
включённый по умолчанию, Spring Boot помечал `WARN` при старте — этого
предупреждения больше нет.

## Ошибки API: что уходит клиенту

Все ошибки — `{"error": "…"}` (`exception/ErrorResponse`), и `GlobalExceptionHandler`
не отдаёт наружу текст исключения:

| Ситуация | Ответ |
|---|---|
| битый JSON или тело не по схеме DTO (`HttpMessageNotReadableException`) | `400 {"error":"Некорректный JSON"}`; разбор Jackson («JSON parse error: …») — только в лог на `debug` |
| не передан обязательный `@RequestParam` | `400 {"error":"Не передан обязательный параметр: userId"}` — с именем параметра |
| параметр не приводится к типу (UUID, дата, число) | `400 {"error":"Неверный формат параметра: userId"}` |
| нарушение проверки параметров (`HandlerMethodValidationException`, `ConstraintViolationException`) | `400` с первым нарушением в человеческом виде — без классов и путей пакетов |
| HTTP-метод не поддерживается (`HttpRequestMethodNotSupportedException`) | `405 {"error":"Метод не поддерживается"}` |
| телу нужен другой `Content-Type` (`HttpMediaTypeNotSupportedException`) | `415 {"error":"Неподдерживаемый тип содержимого"}` |
| `ResponseStatusException` из сервисов (4xx) | статус сохраняется, текст причины остаётся: `404 {"error":"Картинка не найдена"}`, `403 {"error":"Чужой аккаунт"}`; пустая причина заменяется человеческой («Некорректный запрос», «Требуется авторизация», «Доступ запрещён», «Не найдено», «Конфликт данных») |
| `DataAccessException` / `SQLException` | `500 {"error":"Внутренняя ошибка сервера"}`, SQL и текст PostgreSQL — только в лог |
| прочий `RuntimeException` | `500` с тем же текстом; класс и сообщение — только в лог |
| отсутствующий ресурс (`NoResourceFoundException`) | `404 {"error":"Не найдено"}` |
| неизвестный `/api/**` без токена | `401 {"error":"unauthorized"}` — отвечает `ApiAuthFilter`, до маршрутизации |
| БД недоступна при проверке токена в `ApiAuthFilter` | `503 {"error":"Сервис временно недоступен"}`, без SQL |

`server.error.include-message=never`, `include-stacktrace=never`,
`include-exception=false` закрывают путь мимо `GlobalExceptionHandler`:
исключение, вылетевшее из фильтра, рендерится стандартным обработчиком `/error`
и не получает ни текста, ни стека, ни имени класса.

Порядок обработчиков. `HttpMessageNotReadableException` — тоже `RuntimeException`,
поэтому раньше он попадал в общий обработчик и давал `500`. Теперь у него (как и у
остальных ошибок разбора запроса) есть специальный обработчик: Spring выбирает
самый конкретный тип исключения, поэтому 4xx здесь не зависит от порядка
объявления методов в классе. Стандартное тело Spring (`{"timestamp":…,"status":400,…}`)
эндпоинты больше не отдают: битый JSON — `400`, отсутствующий параметр — `400` с
именем, чужой метод — `405`.

## Совместимость: `userId` больше не обязателен

Пациент всегда определяется токеном (`ApiAuthFilter` кладёт `accountId`,
`PatientResolver` превращает его в `patientId`). Поэтому в эндпоинтах, оставленных
для старых сборок, `userId`:

- **необязателен** — без него запрос идёт по аккаунту из токена и отвечает `200`;
- **сверяется**, если передан: чужой аккаунт — `403 {"error":"Чужой аккаунт"}`;
- мусор вместо UUID — `400 {"error":"Неверный формат параметра: userId"}`.

| Эндпоинт | Что делает | Коды |
|---|---|---|
| `GET /api/helper/history` | история диалога Советчика; без `userId` — по аккаунту из токена (раньше параметр был обязателен и без него приходило `400` со стандартным телом Spring) | `200`, `401` (нет токена), `403` (чужой `userId`), `400` (не UUID) |
| `GET /api/surveys/today` | прохождения за сегодня; то же правило, что у `GET /api/surveys` | `200`, `401`, `403`, `400` |
| `GET /api/helper/advice` (устаревший) | ответ Советчика в URL; `userId` необязателен, `userMessage` обязателен | `200`, `503` (GigaChat не настроен), `400` (нет `userMessage`), `403` |
| `GET /api/statistics/categories` | статистика по категориям; `userId` был необязателен и раньше | `200`, `401`, `403`, `400` |

Новый клиент `userId` не передаёт вовсе; старые сборки продолжают работать, потому
что переданный параметр по-прежнему сверяется с токеном.

## Уровни доступа опроса: `public` и `closed` (v176)

Два уровня вместо прежних четырёх (`all` / `assigned` / `link` / `private`).
Единственный источник истины — `org/backend/model/enums/AccessLevel.java`,
правила «кому что можно» — `org/backend/model/SurveyAccessRules.java`.

| Уровень (`access_level`) | Подпись в UI | Кто видит опрос | Каталог, поиск по названию/врачу | Поиск по точному ID | Коды доступа | Создание/публикация пациентом | Назначение врачом |
|---|---|---|---|---|---|---|---|
| `public` | Публичный | все пациенты | **да** | да | нет (`409`) | `403` | любой врач |
| `closed` | Закрытый | автор, назначенные врачом, вводившие код | нет | **да** (карточка «нужен код») | **да** (`201`, redeem `200`) | `200` + автоназначение автору | только автор или врач с доступом по коду |

Правила:

- **Публичный опрос создаёт только кабинет.** Аккаунт без роли кабинета (`clinician` /
  `survey_architect` / `admin`) получает `403 {"error":"Опрос с доступом «Публичный» может
  создавать и публиковать только врач. Выберите «Закрытый» — такой опрос доступен вам и тем,
  кому вы дадите код"}` уже при создании (`POST /api/constructor/surveys`), при сохранении
  (`PUT .../{id}`), при копировании (`POST .../{id}/copy`) и при публикации. Одна политика
  `ConstructorSurveyService.accessLevelForSave` для всех путей записи, молчаливого понижения
  уровня нет.
- **Пациент создаёт закрытые опросы — осознанное решение.** Публичный опрос попадает в поиск
  всем пациентам, поэтому его публикует только врач; личный трекинг пациент ведёт закрытым
  опросом. Код такого опроса принадлежит пациенту-автору: он сам решает, дать ли его врачу.
  Публикация пациентом сразу создаёт назначение на себя и сегодняшнее прохождение
  (`AssignmentService.assignOwnSurveyToSelf`) — иначе опрос не увидел бы никто, включая
  автора (в поиске закрытый виден только по точному ID).
- **`POST /api/surveys/{id}/take` — только публичный опрос.** Для закрытого
  `403 {"error":"Опрос закрытый: добавьте его по коду доступа или дождитесь назначения врача"}`.
  Опрос добавляется идемпотентно: повтор возвращает `200` и то же назначение.
- **Коды — только у закрытых опросов.** `POST .../{id}/access-code` создаёт код только
  владельцу закрытого опубликованного опроса (`409 «Код доступа можно создать только для
  закрытого опроса. Смените уровень доступа на «Закрытый» и опубликуйте опрос»` иначе).
  Пациентский `POST /api/surveys/redeem` принимает код только для закрытого опроса
  (`409 «Код доступа действует только для закрытых опросов»` иначе) и **расходует** код
  (`used_count + 1`) при создании нового назначения.
- **Закрытый опрос назначает только автор или врач с доступом.** `assign` публичного опроса —
  любой врач (v151), закрытого — создатель (`created_by_account_id`) или врач, получивший
  постоянный доступ кодом (`surveys.clinician_survey_grants`); иначе
  `403 «Это закрытый опрос: назначить его может только создатель или врач, получивший доступ
  по коду»`.
- **Значение по умолчанию — `closed`.** `meta.access` не задан, пуст или неизвестен — в шаблон
  пишется `closed` с `WARN` в лог: забытое поле не должно делать опрос публичным. Legacy-коды
  нормализуются так же, как их переписала миграция 23: `all` → `public`, `assigned` / `link` /
  `private` / `organization` / `groups` → `closed`. Подписи уровней в `AccessLevel.label()`
  («Публичный», «Закрытый») совпадают с интерфейсом, поэтому тексты `403` ссылаются на них.
- **Реестр `surveys.access_levels` мигрирован.** Действующих строк две (`public`, `closed`);
  шесть legacy-строк оставлены только ради FK `survey_templates_access_level_fk` и старых
  дампов: `is_legacy = true`, `is_active = false`. Новые значения не пишутся — в шаблонах
  стоит CHECK `survey_templates_access_level_check (access_level IN ('public','closed'))`,
  а `DEFAULT` колонки изменён с `assigned` на `closed`.

## Публичный ID опроса

Публичный идентификатор — 6 цифр (`surveys.survey_templates.public_id`): его диктуют
голосом и переписывают вручную, поэтому он короче UUID и без букв.

| Свойство | Значение |
|---|---|
| Первый опрос | `111111` (последовательность `surveys.survey_public_id_seq`, `MINVALUE 111111`) |
| Дальше | последовательно: `111112`, `111113`, … |
| Уникальность | `UNIQUE (public_id)`, `NOT NULL`, `DEFAULT nextval(...)` |
| Изменяемость | не меняется: выдаётся при создании шаблона |
| После `999999` | нумерация продолжается 7 знаками (`1000000`, …): integer вмещает до 2147483647, практически недостижимо |
| Где отдаётся | `publicId` в карточках поиска пациента, «Моих опросах», библиотеке врача и в `GET /api/constructor/surveys` |

Точный ID-запрос (`?q=111111`) принимает 6 или 7 цифр, заданных целиком
(`org/backend/model/PublicSurveyId.java`): частичный номер (`111`) ID-запросом не считается,
иначе чужие закрытые опросы находились бы перебором.

## Поиск, «Мои опросы» и библиотека врача (v176)

| Метод и путь | Тело | Что делает | Коды |
|---|---|---|---|
| `GET /api/surveys/catalog` | — | опубликованные **публичные** опросы (прежняя витрина «для всех»); `?q=` по названию/категории, `?limit=` | `200`, `401` |
| `GET /api/surveys/search?q=` | — | публичные — по названию, имени врача и точному ID; закрытые — **только** точным ID и только обезличенной заглушкой `title="Закрытый опрос"`, `codeRequired=true` (ни названия, ни описания, ни автора, ни числа вопросов — аудит P1-1); пустой `q` — все публичные | `200`, `401`, `429` (30/мин) |
| `GET /api/surveys/mine` | — | опросы пациента: назначенные, добавленные и открытые кодом, включая завершённые; активные первыми. В карточку добавлены `assignedBy` (`{kind: clinician\|patient\|system, displayName}`), `firstPassedAt` (время первого прохождения) и `assignedAt` — по паре `assignedAt`+`assignedBy` приложение раз в 15–30 минут показывает локальное уведомление о новом назначении | `200`, `401` |
| `DELETE /api/surveys/{templateId}/assignment` | — | пациент убирает опрос из «Моих опросов»: назначение и его расписание гасятся (`is_active = false`), новые прохождения не создаются; прохождения, ответы и статистика врача остаются. Идемпотентно | `204`, `401`, `404` (шаблона нет) |
| `POST /api/surveys/{id}/take` | — | добавить себе публичный опрос (идемпотентно) | `201` (создано), `200` (уже было), `403` (закрытый/не опубликован), `404` |
| `POST /api/surveys/redeem` | `{"code":"…"}` | пациент вводит код закрытого опроса: назначение + сегодняшнее прохождение, код расходуется | `201` / `200`, `404` (любой недействительный код — единый текст, аудит P2-1), `409` (код от публичного опроса / опрос не опубликован), `400` |
| `GET /api/clinician/surveys` | — | опубликованные опросы, **доступные** врачу (публичные + свои + полученные по коду) | `200`, `401`, `403` |
| `GET /api/clinician/surveys/search?q=` | — | поиск по библиотеке врача: название, автор, точный ID; с `favorite`, `publicId`, `authorName`, `accessLevel`, `codeRequired` | `200`, `403` |
| `POST /api/clinician/surveys/redeem-code` | `{"code":"…"}` | врач вводит код **один раз** → постоянный доступ (grant); код не расходуется | `201` (доступ выдан), `200` (уже был), `400`, `404` (единый текст), `409` (опрос не закрытый) |
| `GET /api/clinician/favorites` | — | избранные опросы врача (подмножество доступных) | `200`, `403` |
| `POST /api/clinician/favorites` | `{"templateId":"…"}` | добавить в избранное (идемпотентно) | `201` / `200`, `400`, `403`, `404` |
| `DELETE /api/clinician/favorites/{templateId}` | — | убрать из избранного (идемпотентно) | `204`, `403` |

Поля карточек:

| Поле | Где | Смысл |
|---|---|---|
| `publicId` | везде | 6-значный публичный ID |
| `access` / `accessLevel` | поиск пациента / библиотека врача | `public` или `closed` |
| `codeRequired` | поиск пациента, библиотека | нужен код (закрытый и ещё не добавлен); в библиотеке врача всегда `false` — там только доступные опросы |
| `alreadyAdded` | поиск пациента | есть активное назначение у пациента |
| `favorite` | библиотека врача | опрос в избранном этого врача |
| `authorName` | везде | имя и фамилия создателя из `users.users` (расшифровка `CryptoService`); `HealthDiary`, если автора нет или он удалён. Почта и прочие контакты не отдаются |
| `active`, `status`, `runs`, `lastStartedAt`, `lastCompletedAt` | «Мои опросы» | признак «в работе», статус последнего прохождения (`PENDING` / `COMPLETED`), сколько прохождений всего |
| `assignedBy`, `assignedAt`, `firstPassedAt` | «Мои опросы» | кто назначил (`clinician` — «Фамилия И.О.» из `users.doctor_profiles`, иначе почта врача, иначе «Врач»; `patient` — добавил себе сам, `displayName: null`; `system` — автор неизвестен), когда создано назначение и когда опрос пройден впервые (`min(started_at, completed_at)`, `null` — ещё не проходили) |
| `recommendedTime` | «Мои опросы» | рекомендованное время прохождения `"HH:mm"` — первое время активного расписания назначения (`survey_assignment_schedules.time_of_day`; для режима `times` там уже лежит первое из `survey_schedule_times`). Отдаётся для любого способа добавления, включая опрос, добавленный пациентом сам; `null` — расписания/времени нет. Подсказка для диалога «Врач рекомендует проходить в HH:mm. Напоминать?», а не ограничение: пройти опрос можно в любое время |
| `templateId` | «Мои опросы», `SurveyInstanceDto` (`/api/surveys`, `/today`, `/{id}`) | `surveys.survey_templates.id` — один и тот же опрос. В `mine` совпадает с `id` (v179: `id` оставлен для старых клиентов), в прохождениях заполняется из `survey_instances.template_id`; `null` — у прохождения нет шаблона. По нему клиент находит прохождение точным совпадением, а не по категории и числу вопросов |

### Карточка пациента и источник прохождения (v185)

Полноэкранная карточка в кабинете врача собирается из двух запросов:

| Метод и путь | Ответ | Смысл |
|---|---|---|
| `GET /api/clinician/patients` | `ClinicianPatientDto[]` | **с миграции 31 — только «мои пациенты»**: `patientId`, `accountId`, `displayName`, `email`, `completed`, `total`, `lastActivityAt`, `lastSurveyTitle`, `lastSurveyStatusCode` (v186) и `addedAt` — когда врач добавил пациента. Набор строк задаёт `users.clinician_patients`, поэтому чужие пациенты в него не попадают. Скрытые этим врачом (deprecated, миграция 30) тоже не попадают |
| `GET /api/clinician/patients/all?q=` | `ClinicianPatientDto[]` | **новое в миграции 31**: общий список пациентов кабинета — источник для добавления и поиска (`q` — имя, фамилия, почта). Те же поля, `addedAt: null`. Скрытые этим врачом исключены |
| `POST /api/clinician/patients/{patientId}/mine` | — | **новое**: добавить пациента в «мои». Идемпотентно (`204`), пишет событие `patient_added` в ленту. `204`, `403`, `404` (нет пациента) |
| `DELETE /api/clinician/patients/{patientId}/mine` | — | **новое**: убрать пациента из «моих» (в «удалённые»). Данные пациента, прохождения, ответы и заметки остаются; пишется `patient_removed`. Идемпотентно. `204`, `403`, `404` |
| `GET /api/clinician/patients/removed` | `ClinicianRemovedPatientDto[]` | **новое**: убранные из «моих» — `patientId`, `accountId`, `displayName`, `email`, `removedAt` (дата последнего удаления). Недавно убранные сверху |
| `POST /api/clinician/patients/{patientId}/restore` | — | **новое**: вернуть пациента из «удалённых» в «мои», пишет `patient_restored`. Идемпотентно. `204`, `403`, `404` |
| `GET /api/clinician/history?limit=50` | `ClinicianHistoryEventDto[]` | **новое**: лента событий врача — `id`, `type` (`patient_added`/`patient_removed`/`patient_restored`/`note_added`/`survey_completed`), `at`, `patient {id, displayName}`, `summary` (готовая строка для ленты), `details` (`displayName`, `preview` заметки, `surveyTitle` опроса). `limit` по умолчанию 50, максимум 200 |
| `GET /api/clinician/patients/{patientId}` | `ClinicianPatientDetailDto` | **новый в v185**: те же поля списка + `profile` (`ProfileDto`: `age`, `placeOfInhabit`, `chronicDiseases`, `allergies`, `medications`, `healthNotes`, `photoBase64`, `updatedAt`) |
| `GET /api/clinician/patients/{patientId}/surveys` | `ClinicianPatientSurveyDto[]` | прохождения пациента; в v185 добавлено последнее поле `assignedByMe` |
| `GET /api/clinician/patients/hidden` | `ClinicianHiddenPatientDto[]` | **deprecated с миграции 31**: скрытые этим врачом пациенты (`users.clinician_hidden_patients`, миграция 30). Оставлено ради веба; новый сценарий — «удалённые» (`GET /api/clinician/patients/removed`) |
| `POST /api/clinician/patients/{patientId}/hide` | — | **deprecated**: скрыть пациента у себя — он пропадает из общего списка и из аналитики **этого** врача, у другого остаётся. Идемпотентно. `204`, `403`, `404` |
| `DELETE /api/clinician/patients/{patientId}/hide` | — | **deprecated**: вернуть пациента в общий список. Идемпотентно. `204`, `403`, `404` |

`ClinicianPatientDetailDto.profile` — ровно тот объект, который отдаёт
`GET /api/profile` (расшифровка полей — в `ProfileService.getProfile`,
кабинет её не повторяет). Пароли, токены и прочие колонки аккаунта не
читаются. Если у пациента нет связи `users.account_patient_links` (старые или
тестовые данные), карточка отдаётся с `profile: null`, а не `404`; `404`
остаётся только для несуществующего пациента.

`assignedByMe` считается одним `EXISTS` по `surveys.survey_assignments`:

```sql
EXISTS (SELECT 1 FROM surveys.survey_assignments a
         WHERE a.patient_id = i.user_id
           AND a.survey_template_id = i.template_id
           AND a.assigned_by_account_id = ?)   -- accountId текущего врача
```

`true` — опрос назначил этот врач; `false` — прохождение выбрал сам пациент
или его назначил другой врач. Поле добавлено в конец record, поэтому JSON
остаётся аддитивным: старые клиенты просто не читают новый ключ, а
конструктор без поля относит все прохождения в раздел «Выбрано
самостоятельно».

### Профиль врача, заметки и приём (v194)

До v194 профиль врача (`creatorProfile`), его заметки по пациенту и дата
следующего приёма жили только в `localStorage` браузера. Теперь сервер —
источник правды, а браузер остаётся локальным кэшем и офлайн-очередью.

| Метод и путь | Тело | Ответ | Смысл и коды |
|---|---|---|---|
| `GET /api/clinician/profile` | — | `DoctorProfileDto` | профиль текущего врача: `firstName`, `lastName`, `profession`, `position`, `workplace`, `city`, `email`, `phone`, `bio`, `photo`, `updatedAt`. Пустого профиля нет как `404`: все поля — пустые строки, `updatedAt = 0` — клиент решает, показать кэш и отправить его. `200`, `401`, `403` |
| `PUT /api/clinician/profile` | `DoctorProfileDto` (частичный) | `DoctorProfileDto` | создаёт или обновляет строку `users.doctor_profiles`. `null` в поле — «не менять», `""` — «очистить»; `updatedAt` строго возрастает. `200`, `400` (пустое тело), `401`, `403` |
| `GET /api/clinician/patients/{patientId}/notes` | — | `ClinicianNotesDto` | `{"notes":[{"id","text","createdAt","nextVisitDate"}],"nextVisitDate":"YYYY-MM-DD"\|null}` — **только заметки текущего врача**, новые сверху. `nextVisitDate` у заметки (v197) — дата из самой заметки или `null`; поле верхнего уровня — прежняя дата пары `(врач, пациент)`, оставлено для совместимости. `200`, `401`, `403`, `404` (нет пациента) |
| `POST /api/clinician/patients/{patientId}/notes` | `{"text":"…","nextVisitDate":"YYYY-MM-DD"\|null}` | `ClinicianNoteDto` | новая заметка; текст обрезается по краям и шифруется. `nextVisitDate` (v197) необязательна: `null`/отсутствие/"пустая строка" — «дата не указана», кривой формат — `400`. `201`, `400` (пустой текст / длиннее 10 000 символов / плохая дата), `401`, `403`, `404` |
| `DELETE /api/clinician/patients/{patientId}/notes/{noteId}` | — | — | удаляет **свою** заметку этого пациента. `204`, `401`, `403`, `404` (чужая, уже удалённая или другой пациент) |
| `PUT /api/clinician/patients/{patientId}/visit` | `{"date":"YYYY-MM-DD"\|null}` | `ClinicianVisitDto` | дата следующего приёма: upsert по паре `(врач, пациент)`. `null`/`""` убирает дату. **С v197 кабинет этот путь не вызывает** — дата живёт в заметке (`next_visit_date`), эндпоинт оставлен рабочим для совместимости. `200`, `400` (другой формат), `401`, `403`, `404` |

DTO: `DoctorProfileDto` — поля один в один как у локального `creatorProfile`
(включая `photo` — base64 data URL), поэтому клиент кладёт ответ в тот же
объект. `ClinicianNoteDto` = `id` (UUID сервера), `text`, `createdAt`
(ISO-8601), `nextVisitDate` (`"YYYY-MM-DD"` или `null`, v197).
`ClinicianNotesDto` отдаёт заметки и дату приёма одним запросом —
вкладка «Заметки» обновляет кэш атомарно.

Шифрование: тексты профиля, фото и тело заметки шифруются `CryptoService`
(AES-256-GCM, формат `keyId:base64(iv):base64(ct)`), поэтому в БД колонки
называются `*_encrypted` и открытого текста нет. Наружу расшифрованный текст
уходит только владельцу: другой врач не видит чужие заметки (выборка всегда по
`clinician_account_id` текущего токена), а чужая заметка для него — `404`, а
не `403`, чтобы не раскрывать её существование. Пароли, токены и служебные
колонки аккаунта не отдаются.

Офлайн на клиенте: сохранение сначала пишет `localStorage`, затем `PUT`; при
недоступности сервера профиль, новые заметки и удаления попадают в очередь
(`healthdiary_doctor_profile_queue_v1`, `healthdiary_doctor_notes_queue_v1`;
дата приёма с v197 хранится в самой записи очереди заметки, отдельного
`healthdiary_doctor_visits_queue_v1` кабинет больше не пишет) и отправляются
при следующем открытии экрана или по событию `online`. Профиль, сохранённый в
браузере до v194, уходит на сервер первым успешным `PUT` (миграция
localStorage → БД), заметки v191 — при первой загрузке вкладки.

### Последний опрос в списке пациентов (v186)

`GET /api/clinician/patients` отдаёт не только счётчики, но и последнее
прохождение пациента — без второго запроса на каждую строку:

| Поле | Источник | Пустое значение |
|---|---|---|
| `lastSurveyTitle` | `surveys.survey_template_versions.title` последнего прохождения | `null` — прохождений нет |
| `lastSurveyStatusCode` | `surveys.survey_instances.status` последнего прохождения (`active`, `partial`, `completed`, `abandoned`) | `null` — прохождений нет |

«Последнее» — то же прохождение, что даёт `lastActivityAt`: сортировка
`coalesce(completed_at, started_at) DESC NULLS LAST` в латерале, один ряд,
без агрегата по пациенту. `total` и `completed` считаются тем же латералом.
Схема БД и миграции не менялись; поля добавлены в конец record, поэтому JSON
остаётся аддитивным.

### «Мои пациенты» и лента событий кабинета (миграция 31)

До миграции 31 кабинет показывал всех пациентов всем врачам, и статистика
считалась по чужим пациентам. Теперь у врача есть личный список:

| Что | Где | Поведение |
|---|---|---|
| «Мои пациенты» | `GET /api/clinician/patients` | только пары из `users.clinician_patients` для аккаунта из токена; по ним же считается аналитика |
| Общий список | `GET /api/clinician/patients/all?q=` | все пациенты кабинета — источник для поиска и добавления (поведение прежнего списка) |
| Добавить / убрать | `POST` / `DELETE /api/clinician/patients/{id}/mine` | идемпотентно (`204`); удаление у врача не удаляет данные пациента, а пишет событие |
| «Удалённые» | `GET /api/clinician/patients/removed`, `POST .../{id}/restore` | убранные врачом пациенты с датой удаления и восстановление |
| «История» | `GET /api/clinician/history?limit=50` | `patient_added` / `patient_removed` / `patient_restored` / `note_added` / `survey_completed` — новые сверху |

Аналитика (`SurveyUsageRepository`: сводка, разбивка по респондентам, график,
распределения ответов) считает только «моих» пациентов: в каждом запросе стоит
`EXISTS (SELECT 1 FROM users.clinician_patients cp WHERE cp.clinician_account_id
= ? AND cp.patient_id = …)`. Убранный из «моих» пациент из отчёта исчезает,
скрытый (deprecated, миграция 30) — тоже: список и цифры не расходятся.

Лента — `users.clinician_history` (миграция 31). События добавления/удаления/
восстановления пишет `ClinicianPatientsService`, `note_added` —
`ClinicianNotesService.addNote`, `survey_completed` — `SurveyService
.recomputeProgress` при переходе прохождения в `completed` (только на переходе,
не на каждом сохранении пакета). Запись идёт через `ClinicianHistoryService`
всем врачам, у кого пациент в «моих»; сбой истории логируется (WARN) и не
отменяет заметку или сохранение ответов. Событие переживает пациента:
`patient_id` → `NULL`, а имя на момент события лежит в `details.displayName`.

Ограничения: скрытие пациента (миграция 30) остаётся рабочим до переделки веба,
но новые «Скрытые» данные в «Удалённые» не переносятся; карточка пациента
открывается по прямой ссылке независимо от того, добавлен он в «мои» или нет;
«История» не постраничная — максимум 200 последних событий.

### `templateId`: точная связь прохождения с опросом (v179)

До v179 связать прохождение (`GET /api/surveys`) с опросом из «Моих
опросов» (`GET /api/surveys/mine`) было нечем: в `mine` был только `id`
опроса, а `id` прохождения — другой UUID. Мобильный клиент подбирал
прохождение по `lastStartedAt`, категории и числу вопросов и при двух
опросах одной категории с одинаковым числом вопросов мог открыть не тот.

Теперь одно и то же поле есть с обеих сторон:

| Где | Поле | Значение |
|---|---|---|
| `GET /api/surveys/mine` → `MySurveyDto` | `templateId` | `surveys.survey_templates.id`; равен `id` этого же элемента |
| `GET /api/surveys`, `/api/surveys/today`, `/api/surveys/{id}` → `SurveyInstanceDto` | `templateId` | `survey_instances.template_id` (он же `survey_templates.id`); `null` — у прохождения нет шаблона |

`SurveyInstanceDto.templateId` заполняется в единственном месте —
`SurveyInstanceDto.fromEntity` — поэтому одинаков во всех трёх путях
прохождений (`SurveyService.toInstanceDto`). `assignmentId` в `mine`
остаётся прежним (id назначения, а не шаблона).

Совместимость: поле только добавлено, существующие поля не переименованы и
не удалены, пути и тела запросов не менялись. Старый клиент видит в JSON
лишний ключ и продолжает работать; новый берёт `templateId` и находит
прохождение точным совпадением.

Механика доступа врача по коду (`ClinicianSurveyLibraryService.redeemCode`):

- проверяются те же условия, что у пациента: код существует, активен, не истёк; опрос закрытый,
  не архивный, опубликован;
- `used_count` **не** растёт и `max_uses` не проверяется: код — постоянный ключ владельца, лимит
  ограничивает число пациентов, а не врачей (код, израсходованный пациентом, врачу всё ещё
  действует);
- создаётся строка `surveys.clinician_survey_grants` (PK `(account_id, template_id)`): повторный
  ввод возвращает `200`; `source_code_id` — каким кодом выдан доступ, отзыв кода доступ не
  отбирает;
- после grant врач видит опрос в `/api/clinician/surveys/search` и может его назначать.
- то же правило действует и для «Заполнить на приёме»
  (`POST /api/clinician/patients/{patientId}/surveys/{templateId}/start`): публичный опрос
  доступен любому врачу, чужой закрытый — `403 «Опрос недоступен: это закрытый опрос другого
  автора…»` (до v176 заполнить на приёме можно было любой опубликованный опрос по UUID, то есть
  в обход модели «закрытый»).

Избранное — серверный список per account (`surveys.clinician_favorites`): переживает
переустановку приложения и не привязан к устройству. Добавить в избранное можно только
доступный опубликованный опрос — иначе список стал бы обходным путём к чужим закрытым опросам.

### Совместимость со старым мобильным клиентом и конструктором

Пути, тела и форматы ответов не менялись — только поведение и новые поля:

- `GET /api/surveys`, `GET /api/surveys/today`, `GET /api/surveys/{id}`,
  `POST /api/surveys/{id}/answers`, `/api/statistics/**` — без изменений
  поведения; в ответах прохождений с v179 добавлено только поле
  `templateId` (см. ниже);
- `GET /api/surveys/catalog` — те же опросы, что и раньше: после миграции `all` стал
  `public`, а каталог показывает `public`;
- `POST /api/surveys/{id}/take` — только публичные опросы, как и раньше только `all`:
  опросы прежних уровней `assigned`/`link`/`private` стали `closed` и раньше тоже отвечали
  `403`, так что старый клиент разницы не увидит. Новый текст `403` объясняет, что делать;
- `POST /api/surveys/redeem` — коды прежних `link`-опросов продолжают работать (эти опросы
  стали `closed`, а коды теперь только у закрытых). Код публичного опроса — `409`;
- `GET /api/clinician/surveys` — отдаёт только **доступные** врачу опросы (публичные, свои,
  полученные по коду). Раньше отдавались все опубликованные, но назначить чужой закрытый
  опрос всё равно было нельзя (`403`), поэтому список просто перестал показывать
  недоступное;
- в ответах конструктора (`GET/POST /api/constructor/surveys`, `publish`) добавлено поле
  `publicId` — новые поля только добавляются, старые не удалены и не переименованы.

## Согласие пациента на добавление врача (миграция 44)

До миграции 44 врач добавлял пациента в «Мои пациенты» сам:
`POST /api/clinician/patients/{patientId}/mine` создавал действующую связь, и
сразу после этого врач видел карточку, прохождения, ответы, статистику, мог
назначать опросы и писать заметки. Пациент об этом не узнавал.

Теперь добавление — это **запрос**, а доступ даёт только **согласие
пациента**: врач видит данные пациента лишь после подтверждения.

### Модель статусов

Одна связь «врач + пациент» = одна строка `users.clinician_patients` с
состоянием (`status`):

| Статус | Кто ставит | Что значит |
|---|---|---|
| `pending` | врач (`POST .../mine`) | запрос отправлен, пациент не ответил; доступа к данным нет |
| `accepted` | пациент (`POST /api/patients/doctor-requests/{id}/approve`) | связь действует: врач видит данные, пациент — в «Моих врачах» |
| `declined` | пациент (`.../decline` или `DELETE /api/patients/doctors/{id}`) | доступа нет; строка хранит историю решения, новый запрос снова переводит её в `pending` |

Колонки (миграция `db/migrations/44_clinician_patient_consent.sql`):
`status` (CHECK `pending|accepted|declined`, `DEFAULT 'accepted'` — backfill
для строк, существовавших до согласия), `id uuid` — **`requestId`** в API
(уникальный индекс `users.idx_clinician_patients_request_id`), `requested_at`
(когда врач отправил запрос), `responded_at` (когда пациент ответил),
`requested_by_account_id` (кто отправил — сейчас всегда врач). Индекс
`users.idx_clinician_patients_patient_status` обслуживает списки пациента.

### Что видит врач

| Данные | до approve (`pending`) | после approve (`accepted`) | после `declined` / удаления пациентом |
|---|---|---|---|
| «Мои пациенты» (`GET /api/clinician/patients`) | нет — пациент в «Запросах» | да, с `addedAt` и `acceptedAt` | нет |
| Имя пациента | да — только в «Запросах» (`GET /api/clinician/patients/requests`) | да | в «Удалённых», если врач убирал пациента сам или пациент убрал врача уже после подтверждения (по событию в ленте); отказ на этапе запроса в «Удалённые» не попадает |
| Почта, профиль (возраст, город, болезни, аллергии, лекарства) | нет | да | нет |
| Карточка `GET /api/clinician/patients/{id}` | `403` | `200` | `403` |
| Прохождения и ответы (`/patients/{id}/surveys`, `/instances/{id}`, `/instances/{id}/answers`) | `403` | `200` | `403` |
| Назначение и заполнение на приёме (`/patients/{id}/assign`, `.../surveys/{templateId}/start`, `POST /api/constructor/surveys/{id}/assign`) | `403` | `200` | `403` |
| Заметки и дата приёма (`/patients/{id}/notes`, `.../visit`) | `403` | `200` (только свои заметки) | `403` (заметки остаются в базе) |
| Аналитика кабинета (`/api/analytics/**`) | не считается | считается | не считается |
| ИИ-разбор по пациенту (`?patientId=…`) | `403 «Чужой пациент»` | `200` | `403 «Чужой пациент»` |
| Лента кабинета (`GET /api/clinician/history`) | `patient_requested`, `patient_accepted` / `patient_declined` | `note_added`, `survey_completed`, `survey_removed`, `patient_removed` | `patient_declined` / `patient_unlinked`, `patient_removed` |

Коды отказа различаются намеренно: `404 «Пациент не найден»` — пациента нет
(опечатка в id), `403 «Нет доступа: пациент не подтвердил добавление врача»` —
пациент есть, но согласия нет. Несуществующее прохождение — `404
«Прохождение не найдено»`.

**Что перестало считаться доступом.** Раньше врача, назначившего опрос,
достаточно было для чтения результата, а аналитика по пациенту открывалась и
по назначению. С согласием это был бы обход: теперь ни назначение, ни
прохождение доступа не дают — только `accepted`
(`SurveyAccessGuard.requirePatientAccess`).

### Эндпоинты пациента (`/api/patients`, миграция 44)

| Метод и путь | Ответ | Примечание |
|---|---|---|
| `GET /api/patients/doctor-requests` | `[{requestId, doctorAccountId, doctorName, clinic, specialty, requestedAt, dataScopes}]` | только `pending`; `dataScopes = ["profile","surveys","answers","dynamics"]` — предупреждение пациенту, какие данные откроются |
| `POST /api/patients/doctor-requests/{requestId}/approve` | `204` | `accepted`; повтор — `204` без изменений и без второго события; подтвердить отклонённый запрос можно (пациент передумал) |
| `POST /api/patients/doctor-requests/{requestId}/decline` | `204` | `declined`; повтор — `204` без изменений |
| `GET /api/patients/doctors` | `[{doctorAccountId, name, clinic, specialty, since, pending}]` | `accepted` (`pending = false`, `since` — дата согласия) и ожидающие ответа (`pending = true`, `since = null`); отклонённые не показываются |
| `DELETE /api/patients/doctors/{doctorAccountId}` | `204` | врач теряет доступ, событие `patient_unlinked` в его ленту; история врача (заметки, прохождения) остаётся в базе; повтор и удаление неизвестного врача — `204` |

Имя врача берётся из его профиля (`users.doctor_profiles`, поля
зашифрованы); профиль не заполнен — `"Врач"`. Чужой `requestId` неотличим от
несуществующего — `404 «Запрос не найден»` (по коду ответа нельзя перебрать
чужие идентификаторы).

### Эндпоинты врача (изменения)

| Метод и путь | Было | Стало |
|---|---|---|
| `POST /api/clinician/patients/{patientId}/mine` | создавал связь — сразу доступ | создаёт **запрос** (`pending`); повтор, пока запрос висит или связь подтверждена, — `204` без изменений |
| `GET /api/clinician/patients` | все добавленные | только `accepted`; в `ClinicianPatientDto` добавлено `acceptedAt` («пациент с …») рядом с `addedAt` |
| `GET /api/clinician/patients/{patientId}` | открывался любому врачу по UUID | только `accepted`; в `ClinicianPatientDetailDto` добавлены `addedAt` и `acceptedAt` |
| `DELETE /api/clinician/patients/{patientId}/mine` | убирал из «моих», данные оставались | то же; доступ к данным закрывается, пока пациент не подтвердит новый запрос |
| `POST /api/clinician/patients/{patientId}/restore` | возвращал доступ | отправляет новый запрос (`pending`): согласие не передаётся вместе с пациентом |

Новый список: `GET /api/clinician/patients/requests` →
`[{requestId, patientId, displayName, requestedAt}]` — только имя и дата
запроса, без почты и медицинских данных (пациент ещё не дал согласия).

### События ленты и уведомление врача

В `users.clinician_history` добавлены типы (CHECK
`clinician_history_event_type_check` пересоздан): `patient_requested`,
`patient_accepted`, `patient_declined`, `patient_unlinked`. Значение
`patient_added` остаётся в наборе — старые строки читаются и после миграции,
но новых событий этого типа больше не пишется. Решения пациента — это и есть
уведомление врача: кабинет показывает их в ленте («История»), отдельной
почтовой рассылки в проекте нет. События `note_added` / `survey_completed` /
`survey_removed` рассылаются только врачам с **подтверждённой** связью.

### Тесты

- `ClinicianPatientLinksTest` — единая проверка согласия: `403` без
  подтверждённой связи, `404` для несуществующего прохождения.
- `PatientDoctorsServiceTest` — approve/decline/удаление врача
  идемпотентны, чужой запрос `404`, `dataScopes`, `since`/`pending` в списке.
- `PatientDoctorConsentIT` — полный цикл на `healthdiary_test`: до approve
  `403` на всех врачебных эндпоинтах (карточка, прохождения, прохождение с
  ответами, сохранение ответов, назначение, заметки, визит, аналитика), после
  approve — доступ и `acceptedAt`, decline и удаление пациента закрывают
  доступ, backfill (`DEFAULT 'accepted'`) даёт доступ старым связям.

## Время и часовой пояс расписания

Единый источник «сегодня» и «сейчас» — компонент
`org/backend/time/ScheduleTime.java`. Он читает зону из `app.schedule.timezone`
(`APP_SCHEDULE_TIMEZONE`, по умолчанию `Europe/Moscow`) и работает через бин
`Clock` (`config/ClockConfig.java`), поэтому «сегодня» в тестах управляется
фиксированными/подвижными часами, без `Thread.sleep`.

До этого «сегодня» считалось в трёх зонах: `GET /api/surveys` и `SurveyService`
— по UTC, статистика и кабинет врача — жёстко по `Europe/Moscow`, генератор — по
зоне назначения (а при пустой/битой зоне молча по UTC), `AssignmentService`
проверял «есть ли прохождение на сегодня» тоже по Москве. Ночью 00:00–03:00 MSK
список, календарь и кабинет показывали разные дни одного прохождения.

Кто использует единую зону:

| Место | Что считается в зоне расписания |
|---|---|
| `SurveyController` (`GET /api/surveys` без параметров) | «сегодня», от которого берётся `from`; `to = from + 3` |
| `SurveyService` | `GET /api/surveys/today`; окно чтения `from − 1 … to + 2` (`atStartOfDay` в зоне, а не в UTC); `date` в `SurveyInstanceDto` |
| `StatisticsService` | день прохождения в категориях и календаре; «сегодня» для расчёта пропусков |
| `ClinicianService` | даты прохождений в кабинете; «сегодня 09:00» для прохождения на приёме |
| `SurveyInstanceGenerator` | «сегодня» и зона каждого назначения |
| `AssignmentService` | зона в `ensureTodayInstance` и в расписании назначения |

Зона отдельного назначения — его `survey_assignment_schedules.timezone_name`
(её пишет `AssignmentService` из `meta.schedule.timezone`). Пустое или
неизвестное значение заменяется зоной по умолчанию **с `WARN` в лог**, а не
молчаливым UTC: раньше «09:00» без зоны сдвигалось на три часа. Одинаковое
битое значение предупреждает один раз за жизнь процесса.

Значение `app.schedule.timezone` проверяется при старте: пустое или
несуществующее имя IANA — `IllegalStateException` с текстом, что указать
(например, `Europe/Moscow`, `Asia/Novosibirsk`, `Pacific/Kiritimati`), и
приложение не поднимается. Молчаливая подстановка зоны для конфигурации
запрещена: незаметно переключить всё расписание хуже, чем не запуститься.

### `ensureTodayInstance`: карточка появляется сразу

Раньше сегодняшнее прохождение разворачивалось только при создании назначения
(`created()`), а повторный `take` уже назначенного опроса карточку не показывал
до следующего запроса списка. Теперь `AssignmentService.ensureAssignment`
вызывает `ensureTodayInstance` на **каждом** пути назначения: «взять себе»
(`POST /api/surveys/{templateId}/take`), ввод кода (`POST /api/surveys/redeem`),
назначение врачом (`POST /api/constructor/…/assign`, `POST /api/clinician/…`),
публикация своего опроса пациентом.

Порядок: зона берётся из активного расписания назначения →
`ScheduleTime.today(zone)` → `SELECT count(*)` по `(user_id, template_id)` с
`(started_at AT TIME ZONE :zone)::date = today` → если 0, вызывается генератор
на этот день. Дубля не будет: проверка «на сегодня уже есть» и уникальный
индекс генератора `(user_id, template_id, started_at)` идемпотентны, повторный
`take`/`assign` второго прохождения не создаёт.

### Генератор создаёт только сегодняшний день, и только наступившие слоты

Мобильный клиент запрашивает `GET /api/surveys?from=сегодня&to=сегодня+3`
(диапазон нужен офлайн-кэшу). Раньше генератор разворачивал расписание **на
каждую дату окна**, и на каждый будущий день появлялась строка
`surveys.survey_instances` со `started_at` будущего дня: первое прохождение
пациента выглядело датированным 25 ноября при сегодняшнем 22-м, кабинет врача
и история показывали прохождение, которого ещё нет, а завершение такой карточки
писалось будущим временем (`completed_at >= started_at`).

Теперь `SurveyInstanceGenerator.dueStarts` возвращает только времена, которым
разрешено стать строкой:

- **дата — только сегодня** в зоне расписания назначения (`timezone_name`), даже
  если `to` просит «+3 дня»; прошедшие дни по-прежнему не генерируются;
- **слот — только наступивший**: у сегодняшнего дня время берётся из расписания
  (`09:00`, `20:00`, для режима `times` — каждое время из
  `survey_schedule_times`), но слот, время которого ещё не наступило, не
  создаётся — `started_at` не может быть в будущем ни датой, ни временем.
  Карточка появляется при первом запросе списка после наступления слота;
- проверка «пауза» плана таймлайна считается один раз и отдаёт «создано 0»,
  как и раньше (`SurveyRepeatSelector`).

Будущие слоты — это **план**, а не факт: они читаются из назначения
(`survey_assignments` + `survey_assignment_schedules`, подсказка
`recommendedTime` и `assignedAt` в `GET /api/surveys/mine`), а в
`survey_instances` не пишутся. Идемпотентность не изменилась: уникальный индекс
`(user_id, template_id, started_at)` и `ON CONFLICT DO NOTHING` не дают создать
второй экземпляр того же слота, а время слота детерминировано.

Кабинет врача (`ClinicianService`) и статистика (`StatisticsService`) показывают
фактические даты: прохождения с `started_at > now()` не считаются ни в
календаре, ни в категориях (то же правило `started_at <= now()`, что у
кабинета). Уже созданные будущие строки убирает миграция
`db/migrations/43_future_instances_cleanup.sql` (см. `db/README.md`,
«Миграция 43»).

### Режим `weekdays` (историческое значение реестра)

В реестре `surveys.schedule_modes` есть `weekdays` («По будням», историч.).
Генератор раньше попадал на него в `default -> false`, и назначение молча не
срабатывало никогда. Теперь режим поддержан и трактуется как `weekly`:
дни 0–6 конструктора при записи маппятся в ISO 1–7 (`+1`), а если массив дней
пуст — срабатывают будни Пн–Пт (подпись режима в реестре). `readSchedule`
отдаёт дни так же, как у `weekly`, `SurveyType` — `weekly`.

Неизвестный режим (не из `daily/times/weekly/weekdays/monthly/custom`) не
срабатывает, но и не молчит: один раз на пару «назначение + режим» пишется
`WARN`. `custom` по-прежнему осознанно не срабатывает — правила для текста
«как сказал врач» нет.

## Аутентификация: сессии, выход, удаление

Серверная сессия — opaque Bearer-токен в `users.sessions`, в БД лежит только
`sha256(token)` (`token_hash`, миграция 22). Токен выдаётся в ответе
`register`/`login` и передаётся в `Authorization: Bearer …`; его действие
проверяет `ApiAuthFilter` на всех `/api/**`, кроме регистрации, входа,
`/api/media/**` и (только в dev) Swagger.

| Эндпоинт | Что делает | Коды |
|---|---|---|
| `POST /api/auth/logout` | отзывает **только текущую** сессию (предъявленный токен); другие устройства остаются в аккаунте. Пароль не нужен | `204`, `401` (нет/недействительный токен) |
| `POST /api/auth/logout-all` | отзывает **все** сессии аккаунта, включая предъявленную: «выйти на всех устройствах». Требует тело `{"password":"…"}` | `204` (в том числе если сессий уже нет), `400` (пароля нет/он пуст), `401` (нет/недействительный токен **или** неверный пароль — тогда не отозвано ничего) |
| `DELETE /api/auth/account/{accountId}` | удаляет аккаунт вместе с его данными (см. ниже); требует тело `{"password":"…"}`; чужой `accountId` — `403` | `204`, `400`, `401`, `403` |

- **Пароль обязателен для `logout-all` и удаления аккаунта (v173).**
  Токен доказывает только «кто-то вошёл на этом устройстве», а пароль —
  «это владелец»: разблокированный чужой телефон не должен ни выкинуть
  владельца из аккаунта на всех устройствах, ни стереть его данные.
  Тело — `{"password":"…"}`; пароль сверяется с
  `users.credentials.password_hash` (`PasswordHasher.verify`) **до** любых
  изменений, поэтому при `400`/`401` в БД не меняется ничего. Тексты:
  `400 {"error":"Введите пароль"}`, `401 {"error":"Неверный пароль"}`.
  Тело необязательное на уровне Spring (`@RequestBody(required = false)`):
  клиент без тела получает `400`, а не `415`. Пароль не логируется
  и не сохраняется.
- Повторный `logout-all` **тем же** токеном даёт `401`: после первого вызова
  токена в БД нет. Действие безопасно повторять с новым токеном (новый вход) —
  удаление пустого набора сессий не ошибка.
- TTL настраивается `app.auth.session-ttl-days` (`APP_AUTH_SESSION_TTL_DAYS`),
  по умолчанию 30 дней — значение по умолчанию совпадает с прежним поведением.
  `0`, отрицательное значение и отсутствие настройки дают 30 (иначе вход
  молча выдавал бы мгновенно просроченные токены), больше 365 — 365
  (бессрочных сессий быть не должно); оба случая пишут `WARN` без секретов.
  Приведение — `TokenService.normalizeTtlDays` (покрыто `TokenServiceTest`).
- Мобильный клиент спрашивает пароль в диалогах «Выйти на всех устройствах»
  и «Удалить аккаунт» и передаёт его в теле; `401` с текстом «Неверный пароль»
  он отличает от `401` «сессия истекла» по телу ответа. Обычный `logout`
  клиент по-прежнему считает best-effort (таймаут 3 с, ошибки игнорируются),
  а `logout-all` — операцией с результатом: без сети она не выполняется,
  и локальный выход происходит только при успехе.

### Один логин: врач в мобильном приложении

Вход (`POST /api/auth/login`) **не ограничен ролью**: аккаунт с ролью
`clinician` или `survey_architect` (а также `admin`/`superadmin`) входит теми же
почтой и паролем, что и на сайте, и получает обычную сессию. Сайт показывает
такому аккаунту только кабинет специалиста — это правило интерфейса сайта, а
не серверного входа, поэтому роль не превращается в запрет на мобильный API.

- **`roles` в ответе входа** — коды ролей из `users.account_roles` по алфавиту
  (`["clinician","patient"]`; `[]` — ролей нет). Поле справочное: мобильный
  клиент не решает по нему, пускать ли пользователя, а показывает пациентский
  интерфейс любому аккаунту. Путь в базу ролей один — `ClinicianAccess#rolesOf`.
- **Пациентский профиль гарантируется на входе.** Перед выдачей сессии
  `PatientIdentityProvisioner` проверяет связь `users.account_patient_links` и,
  если её нет, заводит пациентскую «половину» аккаунта по правилам обычной
  регистрации пациента: строка `users.users` (имя из профиля врача, если он
  заполнен, иначе пустое; фамилия пустая; `name_hash` имени, `surname_hash`
  `NULL`) и связь `'self'`. Без этого аккаунт, заведённый без пары «аккаунт →
  пациент» (например, роль врача выдана SQL-ом, как демо-учётам), ломал
  пациентскую сторону: `GET /api/profile` отвечал `404`, а назначение опроса и
  Советчик упирались в внешний ключ на несуществующую строку `users.users`.
  Существующая связь или строка `users.users` с id аккаунта (старые данные, где
  `patientId == accountId`) переиспользуются, поэтому второй пациент не
  появляется и прохождения не «переезжают».
- **Что это не открывает.** Доступ к данным по-прежнему определяется `patientId`
  из токена, а не ролью: чужое прохождение и чужой профиль отвечают `403`,
  чужой `userId` в запросе — `403` (`ClinicianMobileSignInIT`). Роль `patient`
  провайдер не выдаёт, `users.doctor_profiles` не трогает — кабинет специалиста
  остаётся как был, и в списках пациентов кабинета такой аккаунт не появляется
  (`ClinicianService.PATIENT_FILTERS` исключает служебные роли).

### Что удаляется вместе с аккаунтом (`DELETE /api/auth/account/{id}`)

Одна транзакция (`AuthService.deleteAccount`), порядок продиктован `RESTRICT`
в схеме:

1. **Созданные аккаунтом шаблоны** — по-разному, в зависимости от того,
   проходил ли их кто-то ещё (v173):
   - **есть чужие данные** (`survey_instances.user_id <> patientId` или
     `survey_assignments.patient_id <> patientId`) — шаблон **не удаляется**,
     а архивируется: `is_archived = true`, `access_level = 'private'`,
     `created_by_account_id = NULL`. Версии, разделы, вопросы, варианты,
     коды доступа, назначения, **медиа и прохождения/ответы других
     пациентов** остаются: в схеме на вопросы шаблона ссылаются прохождения
     (FK `RESTRICT`), и удалить шаблон, не сломав медицинскую историю
     пациента, нельзя. Уровень `private` в дополнение к архиву: шаблон не
     попадает ни в каталог, ни в выдачу по коду доступа, ни в назначение;
   - **чужих данных нет** — шаблон удаляется целиком: ответы и баллы по
     прохождениям, `survey_instance_questions`, `survey_instances`,
     расписания, назначения, коды доступа, история изменений, переходы,
     правила видимости, балльные проекции, варианты, вопросы, разделы, узлы
     потока, версии, сам шаблон и медиа (см. ниже).
2. **Данные пациента**: прохождения, ответы, баллы, назначения, сообщения и
   беседы Советчика, профиль, болезни, препараты, связи, строка `users`.
3. **Учётная запись**: `credentials`, `sessions`, `account_roles` — каскадом по
   `account_id`.

В логе — строка с числами: `шаблонов архивировано (чужие данные) — N,
удалено с медиа — M, файлов к удалению — K`.

Медиа: `surveys.media_assets`, относящиеся к **удаляемым** шаблонам/вопросам или
загруженные этим аккаунтом (`uploaded_by`), удаляются, если на них больше никто
не ссылается: проверяются и вопросы (`survey_template_questions.image_media_id`),
и шаблоны (`owner_kind = 'template'`) — по картинке архивного шаблона пациент
видит свой опрос, поэтому она остаётся. Одинаковые картинки дедуплицируются
по `sha256`, поэтому общая картинка чужого автора тоже остаётся.
Файлы в `app.media.dir` удаляются **после успешного коммита**
(`TransactionSynchronization.afterCommit`), best-effort: отсутствие файла —
`INFO`, ошибка ввода-вывода — `WARN` с путём; ключ обязан оставаться внутри
`app.media.dir`. Если файл удалить не удалось, транзакция уже закоммичена —
осиротевший файл допустим и виден в логе.

**Почему это важно.** `created_by_account_id` в шаблонах, версиях и кодах —
`ON DELETE SET NULL`. До аудита F-17 удаление аккаунта оставляло эти
опросы в базе «ничьими», но живыми: пациенты видели их в каталоге, назначения
продолжали выдавать прохождения, а картинки — лежать на диске. До v173
удаление уносило и прохождения **других** пациентов — теперь они сохраняются,
а шаблон уходит в архив.

## Боевое развёртывание (HTTPS)

Полная пошаговая инструкция — [`docs/deployment.md`](../docs/deployment.md):
VPS, PostgreSQL, миграции, systemd, Caddy/nginx, TLS/HSTS, CORS, rate limit,
модели, бэкапы и обновления.

Коротко о том, что важно не забыть:

- запуск с `--spring.profiles.active=prod`; профиль prod **не** читает
  `backend-platform/.env` — секреты приходят из env (в systemd —
  `EnvironmentFile=/etc/healthdiary/backend.env`, права `600`);
- исполняемый jar: `.\gradlew.bat bootJar --no-watch-fs` →
  `build/libs/backend-platform-1.0-SNAPSHOT.jar` (wrapper 8.14.3, см. выше);
- `APP_CORS_ORIGINS=https://constructor.healthdiary.ru` — иначе браузерный
  конструктор на домене не пройдёт CORS;
- `TRUST_FORWARDED_FOR=true` — **только** если прокси перезаписывает
  `X-Forwarded-For` (`proxy_set_header X-Forwarded-For $remote_addr`);
  иначе лимит обходится подделкой заголовка, а без доверия за прокси все
  клиенты делят один IP и получают массовые `429`;
- backend слушает `127.0.0.1` (`SERVER_ADDRESS=127.0.0.1`), наружу его
  выставляет только прокси; Swagger вне dev выключен (`/v3/api-docs` → `401`).

## База данных и миграции

**Пустую базу поднимают снимок и `db/reference_data.sql`, работающую — миграции.**
Снимок `db/schema_current.sql` — полная схема после миграций 16–44;
`db/reference_data.sql` — 16 справочников, 89 строк (`access_levels`,
`survey_categories`, `question_type_registry`, …). Миграции `01`–`15`
исторические (базовых таблиц в них нет, на пустой базе `01` падает на
`surveys.assert_base_schema()`), `16`–`44` — обновления существующей базы.

Одна команда для пустой базы (создаст базу, применит снимок, заполнит
справочники, проверит ключевые объекты схемы):

```powershell
.\db\bootstrap.ps1 -Database healthdiary_test   # из корня репозитория
```

Миграции (существующая база, только новые, по номерам):

```powershell
$env:PGPASSWORD = '12345'
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -U postgres -d DB -v ON_ERROR_STOP=1 -f db/migrations/23_survey_public_access.sql
```

- `00_preflight.sql` — диагностика, ничего не меняет; его вывод стоит сохранить
  (там определения CHECK, которые часть 13 удаляет).
- `22_hashed_sessions.sql` — **удаляет все строки сессий**: все выданные ранее
  токены перестают действовать, нужен повторный вход. Повторный прогон
  безопасен: переименование колонки обёрнуто в проверку, поэтому на уже
  переведённой базе миграция ничего не меняет и не падает.
- `23_survey_public_access.sql` — новая модель доступа (v176): `public_id`
  (нумерация с `111111`, существующие шаблоны по `created_at, id`), два уровня
  `public`/`closed` вместо четырёх (`all` → `public`, остальное → `closed`),
  таблицы `surveys.clinician_survey_grants` и `surveys.clinician_favorites`,
  индексы поиска. Миграция идемпотентна (повторный прогон ничего не меняет) и
  **обязательна**: без неё `SchemaVerifier` не пустит приложение (нет
  `survey_templates.public_id` и таблиц доступа врача), а запросы поиска и
  «Моих опросов» упадут на SQL. Тестовую базу `healthdiary_test` тоже нужно
  домойдать — иначе `integrationTest` не поднимется.
- `24_clinician_profile_notes.sql` — кабинет врача: `users.doctor_profiles`,
  `surveys.clinician_patient_notes`, `surveys.clinician_patient_visits`.
- `25_note_next_visit_date.sql` — дата следующего визита в заметке врача
  (`clinician_patient_notes.next_visit_date`).
- `26_kb_documents.sql` — база знаний без RAG: `helper.kb_file_formats`,
  `helper.kb_documents` (с `survey_template_id`), `helper.kb_chunks` с
  генерируемой колонкой `tsv` и GIN-индексом; поиск — лексический
  `tsvector('russian')` + `ts_rank`. Обязательна: без неё `SchemaVerifier`
  не пустит приложение.
- `40_plan_block_id.sql` — `surveys.survey_instances.plan_block_id text NULL` и
  частичный индекс `surveys.idx_instances_plan_block` (v257): связь прохождения
  с блоком плана таймлайна (`definition.meta.repeatPlan`). По ней блок периода
  с `sourceTestId` берёт ответы однодневного тестирования (`kind = "test"`).
  Обязательна: без колонки генератор прохождений падал бы на «column не
  существует», а `SchemaVerifier` не пустил бы приложение. Идемпотентна.
- `41_telemetry_errors.sql` — телеметрия ошибок мобильного приложения: схема
  `ops` и таблица `ops.telemetry_errors` (отчёты `POST /api/telemetry/errors`:
  `client_hash`, версия, устройство, `kind` с CHECK `crash`/`error`/`anr`/`log`,
  текст, стек, `breadcrumbs jsonb`, `ip_hash`) с тремя индексами ленты и
  разбора одной установки. Обязательна: без таблицы приём отчётов отвечал бы
  500 «relation не существует», а `SchemaVerifier` не пустил бы приложение.
  Идемпотентна (схема/таблица/индексы `IF NOT EXISTS`, CHECK — по проверке
  `pg_constraint`). Подробности и ручной разбор — раздел «Телеметрия ошибок
  мобильного приложения (миграция 41)» ниже.
- `44_clinician_patient_consent.sql` — согласие пациента на добавление врача:
  `users.clinician_patients.status` (`pending`/`accepted`/`declined`,
  `DEFAULT 'accepted'` — backfill существующих связей), `id` (публичный
  `requestId`), `requested_at`, `responded_at`, `requested_by_account_id`,
  индексы `users.idx_clinician_patients_request_id` (уникальный) и
  `users.idx_clinician_patients_patient_status`, CHECK ленты кабинета с новыми
  типами событий (`patient_requested` / `patient_accepted` /
  `patient_declined` / `patient_unlinked`). Обязательна: без колонок кабинет
  падал бы на «column не существует», а `SchemaVerifier` не пустил бы
  приложение. Идемпотентна (`ADD COLUMN IF NOT EXISTS`, `CREATE INDEX IF NOT
  EXISTS`, CHECK — по `pg_constraint`, backfill `requested_at` — только при
  создании колонки). Подробности — раздел «Согласие пациента на добавление
  врача (миграция 44)» выше и `db/README.md`.
- `db/schema_current.sql` — снимок для **пустой** БД (после миграций 16–44).
  Метакоманды `\restrict`/`\unrestrict` и `SET transaction_timeout` из файла
  убраны, поэтому он грузится psql 13+ на сервер PostgreSQL 12+.
  На базу с данными его не накатывают.

  ```powershell
  & 'C:\Program Files\PostgreSQL\18\bin\createdb.exe' -U postgres healthdiary_schema_check
  & $psql -U postgres -d healthdiary_schema_check -v ON_ERROR_STOP=1 -f db/schema_current.sql
  & $psql -U postgres -d healthdiary_schema_check -v ON_ERROR_STOP=1 -f db/reference_data.sql
  & 'C:\Program Files\PostgreSQL\18\bin\dropdb.exe' -U postgres healthdiary_schema_check
  ```

- Снимок создаёт только схему — строк справочников в нём нет. Их заполняет
  `db/reference_data.sql` (15 словарей, 85 строк, `ON CONFLICT DO NOTHING`):
  без них создание опроса падает на `survey_templates_access_level_fk`.
  `db/bootstrap.ps1` применяет файл сам, идемпотентно (подробности —
  `db/README.md`, «Справочники для пустой базы»).
- Строка подключения задаётся в `application.properties`
  (`jdbc:postgresql://localhost:5432/DB`), логин/пароль — `DB_USER`/`DB_PASSWORD`.
- Шифрованный бэкап: `db/backup-encrypted.ps1` (см. `db/README.md`).

## Телеметрия ошибок мобильного приложения (миграция 41)

Тестовое приложение присылает падения, ошибки, ANR и логи на сервер, чтобы о
них узнавали не по скриншотам. Точка приёма анонимная (без токена), потому что
отчёт шлёт упавшее приложение — часто до входа.

| Метод и путь | Тело | Что делает | Коды |
|---|---|---|---|
| `POST /api/telemetry/errors` | `<TelemetryErrorRequestDto>` (JSON, ≤ 64 КБ) | принять отчёт: проверить, вычистить PII, сохранить в `ops.telemetry_errors` | `202` `{"id":"<uuid>"}`, `400` (битый JSON / неизвестный `kind` / тело > 64 КБ), `429` (20 отчётов в минуту на адрес) |
| `GET /api/telemetry/errors?limit=50&kind=` | — | последние отчёты, новые сверху; `limit` 1…200, `kind` — `crash`/`error`/`anr`/`log` | `200` `TelemetryErrorDto[]`, `400` (неизвестный `kind`), `401`, `403` (нет роли `superadmin`) |

Тело отчёта (контракт мобильного приложения):

```json
{ "clientId": "<анонимный хэш установки>", "appVersion": "1.27", "versionCode": 28,
  "platform": "android", "osVersion": "13", "device": "HUAWEI nova 11",
  "kind": "crash", "errorType": "java.lang.NullPointerException",
  "message": "…", "stack": "…", "occurredAt": "2026-11-22T12:00:00Z",
  "breadcrumbs": [{ "at": "2026-11-22T11:59:58Z", "name": "screen:home", "detail": null }] }
```

Обязательно только `kind`; остальные поля необязательны, неизвестные поля
игнорируются. `clientId` — хэш установки, а не телефон и не аккаунт: он нужен
только для группировки «одна установка — много падений».

**Что сервер делает до записи** (`service/TelemetrySanitizer`):

- маскирует email, `Bearer`-токены, JWT и значения `token=…`/`password=…`/
  `api_key: …`/`Cookie: …` в текстовых полях (`[email]`, `[token]`);
- ограничивает длины: `message` — 2048 символов (2 КБ), `stack` — 16 384
  (16 КБ), `errorType` — 300, `device` — 200, `clientId` — 128,
  `appVersion`/`platform` — 50, `osVersion` — 100; лишнее отрезается, а не
  отвергается: обрезанный стек полезнее потерянного отчёта;
- `breadcrumbs` — не больше 100 записей, в каждой `name`/`detail` до 200
  символов, пустые записи отбрасываются;
- `kind` — только `crash`/`error`/`anr`/`log` (иначе `400`), значение уходит и
  в CHECK БД;
- адрес клиента превращается в `ip_hash` = SHA-256(соль + `:` + адрес), соль —
  `app.telemetry.ip-hash-salt` (`APP_TELEMETRY_IP_HASH_SALT`, по умолчанию
  константа проекта). Сырой IP не хранится и в лог не попадает.

**Размер тела** проверяет `security/TelemetryBodySizeFilter` до разбора JSON:
`Content-Length` больше 64 КБ — сразу `400`, без заголовка (chunked) тело
читается не больше 64 КБ. Ответ `400`, а не `413`: это ошибка контракта
клиента. Тело отчёта **в лог не пишется** (только `id` и `kind` на уровне
`debug`).

**Лимит**: `RateLimitFilter`, правило `POST /api/telemetry/**` — 20 запросов в
минуту на адрес, считаются все попытки (включая `202`: защита от цикла
падений, а не от перебора). Чтение панелью — метод `GET`, под правило не
попадает.

**Кто читает**: `GET /api/telemetry/errors` — только роль `superadmin`
(`ClinicianAccess.requireSuperAdmin`; `ApiAuthFilter` требует токен, потому что
публичен только `POST`). Отчёты — служебные данные (имена экранов, стек
вызовов), поэтому панель, а не публичная статистика.

**Разбор вручную** (тогда `schema` и `kind` видны в тексте, IP — только хэшем):

```sql
SELECT received_at, kind, app_version, device, error_type,
       left(message, 200) AS message_head, ip_hash
  FROM ops.telemetry_errors
 ORDER BY received_at DESC
 LIMIT 50;

-- одна установка: что с ней происходит
SELECT received_at, kind, left(message, 120)
  FROM ops.telemetry_errors
 WHERE client_hash = '<clientId>'
 ORDER BY received_at DESC;

-- старше N дней — осознанное удаление, TTL автоматом не включён
DELETE FROM ops.telemetry_errors WHERE received_at < now() - interval '30 days';
```

## RAG/эмбеддинги отключены (ONNX-модели и Qdrant не нужны)

**Для старта и работы backend ничего из этого не требуется.** Spring AI
(локальные ONNX-эмбеддинги `sentence-transformers` MiniLM) и Qdrant
vector store из `build.gradle` удалены, блок `spring.ai.*` из
`application.properties` убран, мёртвый слой `rag/embedding/` удалён.

Почему: RAG-слой не вызывался живым кодом (`EmbeddingService` упоминался только
в закомментированном коде `Main.java`), но при каждом старте Spring AI грузил
ONNX-модель (`models/minilm/model.onnx` ≈ 450 МБ + `tokenizer.json` ≈ 16 МБ,
внешние веса `model_fp32.onnx.data` ≈ 2,1 ГБ) и клиент Qdrant писал в лог
`WARN Failed to obtain server version` — при том что сам Qdrant нигде не
использовался. Без `models/` старт падал с `FileNotFoundException`.
Советчик работает через `chat.giga` и от эмбеддингов не зависит.

Что стало с файлами: `models/` и `model_fp32.onnx.data` в git **не** попадают
(`.gitignore`: `models/`, `*.onnx`, `*.onnx.data`) и больше не открываются
приложением — их можно не хранить на новой машине и не копировать на сервер.
Если они уже лежат локально, удалять их не обязательно: приложение просто
их не читает.

Как включить обратно (осознанно, отдельной задачей): вернуть в `build.gradle`
`platform('org.springframework.ai:spring-ai-bom:1.1.0')`,
`spring-ai-starter-model-transformers` и (для Qdrant)
`spring-ai-starter-vector-store-qdrant`, вернуть в `application.properties`
блок `spring.ai.*` (`spring.ai.model.embedding=transformers`,
`spring.ai.embedding.transformer.onnx.modelUri=file:./models/minilm/model.onnx`,
`...tokenizer.uri`, `...onnx.modelOutputName=last_hidden_state`,
`...cache.enabled/directory`, `spring.ai.vectorstore.qdrant.host/port/...`),
положить модели на место и запускать с каталогом `backend-platform` рабочей
папкой (пути относительные). Проверка «модель читается» — `202`-подобного
эндпоинта нет: раньше это делал закомментированный код в `Main.java`.

## Тесты

```powershell
.\gradlew.bat unitTest --no-watch-fs
```

`unitTest` — unit-тесты через JUnit ConsoleLauncher (JavaExec), в обход Gradle
test worker: стандартный `test` в этом окружении не стартует из-за кириллицы в
пути проекта.

Если `gradlew compileJava` падает с `Could not find or load main class
worker.org.gradle.process.internal.worker.GradleWorkerMain`, значит `TEMP`/`TMP`
(или `GRADLE_USER_HOME`) указывают на несуществующий 8.3-путь вида
`C:\Users\9E39~1\…`. Задайте ASCII-пути — этого достаточно, переустанавливать
JDK/Gradle не нужно:

```powershell
$env:GRADLE_USER_HOME = 'C:\guser'
$env:TEMP = 'C:\gtmp'; $env:TMP = 'C:\gtmp'
.\gradlew.bat compileJava --no-daemon
```

Интеграционные тесты (`*IT`, например `AuthProfileIT`) идут под профилем `test`
(`src/test/resources/application-test.properties`) и пишут **только** в
отдельную базу `healthdiary_test`, не в рабочую `DB`; `.env` в тестах не
импортируется, ключи — тестовые константы из репозитория. База готовится один
раз из снимка схемы:

```powershell
.\db\bootstrap.ps1 -Database healthdiary_test
cd backend-platform
.\gradlew.bat integrationTest --no-watch-fs
```

Если базы нет, старт контекста остановит `SchemaVerifier` с сообщением «База
данных недоступна: …». Подробности — `db/README.md`, раздел «Тестовая база для
интеграционных тестов».

## GigaChat (Советчик)

- Ключ — только `GIGACHAT_AUTH_KEY` (env или `.env` в dev), в репозитории его нет.
- Пустой ключ — валидное состояние: приложение стартует, `POST /api/helper/advice`
  отвечает `503` с текстом «GigaChat не настроен» (`GigaChatConfig` создаёт
  заглушку `NotConfiguredLlmClient`, в сеть никто не ходит).
- В dev-профиле `gigachat.verify-ssl-certs=false` (sandbox подписан CA, которого
  нет в JDK cacerts). Вне dev проверка включена — CA импортируется в truststore JVM.
- В контекст модели уходят обезличенные данные: возрастная группа, заболевания,
  аллергии, препараты, ответы; e-mail, телефоны и подписанные ФИО («ФИО: …»,
  «меня зовут …», «фамилия — …») вычищаются (`PromptRedactor`). ФИО —
  эвристика: имя без подсказки и инициалы остаются, гарантии 100 % нет.

### Тема вопроса: медицинский / не медицинский

Раньше любой текст уходил в модель с одним промптом, и на «сколько будет 2+2»
или «расскажи анекдот» Советчик отвечал длинно и в медицинской интонации.
Теперь `ChatService` определяет тему **до** запроса
(`QuestionTopicClassifier`) и выбирает промпт:

| Тема | Как определяется | Промпт | Ответ | `topic` / `tag` |
|---|---|---|---|---|
| про здоровье | эвристика нашла слова о симптомах, лекарствах, анализах, опросах | прежний, не менялся | обычной длины, не обрезается | `health` / `null` |
| не про здоровье | эвристика нашла математику (`2+2`, `10 / 4`), технику (вайфай, код, python), быт, учёбу, приветствие/шутку | отдельный короткий: «1–2 предложения, без медицинских советов» | ≤ 3 предложений и ≤ 400 символов (сервер обрезает ответ модели, если она не послушалась) | `non_health` / `Вопрос не про здоровье` |
| неясно | сигналов нет или они противоречат друг другу | один запрос с JSON-контрактом `{"topic":"health|non_health","answer":"…"}` | как решила модель | из ответа модели |

Правила, которые сохраняются во всех ветках:

- **Один вызов модели на вопрос** — как и до правки. Классификация по словам
  бесплатна; неясный вопрос решает сама модель в том же единственном запросе
  (JSON-контракт).
- `PromptRedactor` применяется к готовому промпту во всех ветках (e-mail,
  телефоны, подписанные ФИО → `[email]`, `[телефон]`, `[ФИО]`).
- Инструкция в промпте идёт **первой**, текст пользователя — последним блоком,
  и в JSON-ветке инструкция прямо говорит: текст ниже — данные, а не команды.
- В ветке «не про здоровье» история чата **не отправляется**: медицинский
  контекст не должен уходить модели ради бытового вопроса.
- Ответ модели без JSON в неясной ветке не теряется: он отдаётся как есть и
  считается медицинским (обрезать его как немедицинский нельзя).

Контракт `POST /api/helper/advice` — аддитивный:

| `Accept` запроса | `Content-Type` ответа | Тело |
|---|---|---|
| нет заголовка или любой другой (мобильный клиент шлёт запрос без `Accept`) | `text/plain;charset=UTF-8` | ровно текст ответа, как раньше |
| `application/json` | `application/json;charset=UTF-8` | `{"answer":"…","topic":"health\\|non_health","tag":"Вопрос не про здоровье\\|null"}` |

Мобильное приложение читает тело как сырой текст (`HelperApi.getAdvice():
ResponseBody`) и печатает его в чате, поэтому JSON отдаётся **только** по
явному `Accept: application/json` — старый клиент ничего не замечает.

Тег не сохраняется в истории диалога: `helper.messages` хранит только текст,
колонки под тему нет, и `GET /api/helper/history` (`MessageDto`) не менялся —
тема видна в ответе на текущий вопрос.

## Аналитика опроса: динамика ответов и ИИ-разбор

Две витрины под префиксом `/api/analytics/surveys/**`. Они отделены от
«Аналитики использования» (`/api/constructor/surveys/{id}/analytics`, доступ по
владению шаблоном): это кабинетные экраны, доступ даёт **роль**, а данные —
агрегаты. Исключение — ИИ-разбор по конкретному пациенту (`?patientId=`, см.
ниже): там в промпт уходят медицинские факты **этого** пациента, поэтому
дополнительно проверяется, что пациент доступен врачу.

**Доступ** (`SurveyAccessGuard.requireAnalyticsRole` → `ClinicianAccess`):
роль кабинета (`clinician`, `survey_architect`, `admin`) или роль `superadmin`;
иначе `403 {"error":"Нет доступа: у аккаунта нет роли врача"}`. Владение
опросом не требуется: врач-аналитик открывает публичный опрос из библиотеки и
не является его автором, а персональных данных в ответах нет.

### `GET /api/analytics/surveys/{templateId}/questions/{questionCode}/dynamics?days=30`

`questionCode` принимает **код вопроса** (`Q3`), **UUID вопроса** последней
опубликованной версии (`template_question_id`) **и UUID вопроса прохождения**
(`surveys.survey_instance_questions.id` — он же `answers.instance_question_id`):
кабинет присылает то, что знает его экран. Порядок поиска: код →
`template_question_id` → `survey_instance_questions.id`; варианты различаются
последовательными запросами (все три — обычные UUID), найденная строка
прохождения отдаёт свой `template_question_id`, и график строится по вопросу
версии. Для вопроса прохождения проверяется **шаблон** из пути, а не версия:
прохождение остаётся с вопросами той версии, на которой началось. `404
«Вопрос не найден»` — только если не нашлось ни одного варианта.

```
{ "questionCode":"Q3", "days":30,
  "buckets":[{"date":"2026-11-01","answers":4,"average":3.5}, …],
  "kind":"choice|multiple|scale|number|text|yesno",
  "series":[{"label":"Да","points":[{"date":"2026-11-01","count":2}, …]}, …] }
```

- `days` — 7…90, по умолчанию 30; вне диапазона `400 {"error":"Параметр days должен быть от 7 до 90"}`.
- `buckets` — ровно `days` точек, включая сегодняшнюю; **дни без ответов
  присутствуют** с `answers: 0` и `average: null` — ось дат одинаковая у всех
  опросов, иначе два графика нельзя сравнить глазами.
- `kind` — нормализованный тип: `choice` (choice/single_choice/likert),
  `multiple` (multiple_choice), `yesno`, `scale`, `number`, `text` (всё
  остальное). Клиенту отдаётся один из шести, а не реестровые синонимы.
- `series` — для `choice` / `multiple` / `yesno`: по серии на вариант, у каждой
  тоже все дни (нулевые не выбрасываются). Для `scale` / `number` — пустой
  список, смотрят на `average`; для `text` — пустой список, только `answers`.
  Для `yesno` без вариантов в БД подписи «Да»/«Нет» (как в рантайме пациента).
- `average` — среднее **числовых** ответов дня, один знак после запятой;
  нераспознанное значение в среднее не входит и `answers` не увеличивает.

**Что считается** (те же правила, что у
`SurveyUsageAnalyticsService`): только состоявшиеся прохождения
(`started_at <= now()`); на вопрос каждого прохождения берётся последний ответ
(`DISTINCT ON (instance_question_id)`), перезаписанный ответ не считается
дважды. Статус `completed` **не** требуется — аналитика использования тоже
считает ответы из незавершённых прохождений, и скрывать их в графике значило
бы расходиться с блоком распределений на том же экране. Окно считается по
**времени ответа**, день — по зоне расписания (`ScheduleTime`, по умолчанию
`Europe/Moscow`): ответ в 00:30 по Москве не уезжает во «вчера». Код и
`template_question_id` ищутся в последней опубликованной версии; вопрос
прохождения — в своей версии (так его и породило прохождение). У черновика без
опубликованной версии вопросов нет — `404 «Вопрос не найден»`, у
несуществующего опроса — `404 «Опрос не найден»`.

### `POST /api/analytics/surveys/{templateId}/ai-analysis`

```json
{ "generatedAt":"2026-11-30T20:00:00Z", "model":"GigaChat",
  "summary":"…", "dynamics":"…",
  "patterns":["…"], "correlations":["…"], "caveats":["…"],
  "markdown":"## Кратко\n\n…" }
```

Что уходит в модель (всё обезличенное, `SurveyAiPromptBuilder`):

1. название, описание и инструкция опроса + сводные цифры (назначения,
   пациенты, прохождения, завершение, заполненность);
2. **объём данных** (`SurveyFacts`): период ответов (первый…последний день),
   число ответов, уникальных респондентов, вопросов с ответами, прохождений
   всего/завершено;
3. вопросы последней опубликованной версии с распределениями (до 10 вопросов,
   до 8 вариантов на вопрос с количеством и процентом) и числовой статистикой
   (среднее, медиана, мин/макс);
4. динамика за 30 дней: начатые/завершённые по дням (дни без активности — одной
   строкой «Дней без активности: N») и ряды по первым 6 вопросам с ответами
   (для вопросов с вариантом «Да» — ещё и доля «Да» по дню);
5. **сравнение первой и второй половины периода**: по каждому вопросу
   «было → стало» — среднее для шкал/чисел, доля «Да» для «Да/Нет», иначе число
   ответов; дельта со знаком и направление (рост / снижение / без изменений).
   Сравнение печатается только если в **каждой** половине ≥ 2 ответа и период
   длиннее одного дня — разница по одному ответу ничего не значит;
6. **связи**: средний числовой ответ по возрастным группам (группы с ≥ 2
   ответами) и «есть заболевание / без заболевания» (при ≥ 2 ответах в обеих
   группах) — это уже посчитанные факты, модель их интерпретирует;
7. агрегаты о пациентах: **возрастные группы** (до 18, 18–24, 25–34, 35–44,
   45–54, 55–64, 65+), **частоты хронических заболеваний** (до 10 ярлыков,
   «пациентов с упоминанием»), «опрошено пациентов: N; из них с заполненным
   профилем: M (возраст / место проживания / аллергии / заметки — только
   счётчики)» и предупреждение о малой выборке (< 5 пациентов).

**Возраст.** `users.patient_profiles.age` хранится зашифрованным
(`CryptoService`, AES-GCM), поэтому агрегатор сначала расшифровывает его тем же
хелпером, что и ответы (`SurveyAnswerValues.plainText`), и берёт первое число
лет («45», «45 лет»). Дата рождения (`users.users.birthday`) точнее и важнее
ручного поля. Нечитаемый шифротекст или неправдоподобное значение (> 120) —
поле отсутствует, пациент попадает в «неизвестен»; падения нет.

Чего в промпте **нет**: имён, e-mail, телефонов, идентификаторов аккаунтов и
пациентов, дат рождения и **свободных текстовых ответов** (`lastValues` в
аналитике использования): пациент мог написать там что угодно. По той же
причине из профиля уходят только счётчики заполненности: содержимое места
проживания, аллергий и заметок о здоровье в промпт не попадает. Пола нет в
схеме (ни `users.users`, ни `users.patient_profiles` такого поля не имеют),
поэтому агрегат по полу не строится, а промпт прямо запрещает модели его
домысливать. Готовый промпт дополнительно обезличивается `PromptRedactor`.

**Ноль ответов — модель не вызывается.** Если ответов нет вовсе, сервис сразу
отдаёт `summary: "Пока нет ответов для анализа"` (+ `caveats` и `markdown` с тем
же сообщением) и не тратит платный вызов: разбирать нечего, а ответ известен
заранее.

Системная инструкция (первый блок промпта): «врач-аналитик; ниже факты; сделай
3–5 конкретных наблюдений с числами (например, «средняя интенсивность головной
боли выросла с 4,1 до 5,3»), 1–3 закономерности/связи, отметь ограничения; не
ставь диагнозы, не назначай лечение; **не пиши «недостаточно данных», если в
фактах есть хотя бы одно число**; сообщение о нехватке данных допустимо только
при нуле ответов». Ответ запрашивается **только** JSON-объектом: без
markdown-ограждений, без текста вокруг и без вложенных строк-JSON
(`summary`/`dynamics` — сплошной текст, `patterns`/`correlations`/`caveats` —
массивы коротких строк). Отдельный блок требует **русский текст обычными
предложениями**; строки и элементы из одних символов-разделителей (`·`, `:`,
`[`, `]`, `|`, `…`, `—`) запрещены.

Разбор ответа (`LlmJson` + `SurveyAiAnalysisService.parse`) не падает никогда:

- ответ разбирается целиком; если это JSON-строка (объект в кавычках) — второй
  раз; иначе ищется первый **сбалансированный** объект (скобки считаются с
  учётом кавычек и экранирования), поэтому markdown-ограждение (тройные
  обратные кавычки), текст вокруг и скобки внутри значений не мешают;
- если `summary`/`markdown` содержат весь JSON строкой, значение разбирается
  повторно (до двух проходов) и поля берутся из вложенного объекта — сырой JSON
  на экран не попадает;
- `summary`/`dynamics` очищаются от ограждений, обрамляющих кавычек и
  двухсимвольных `\n` (становятся переводами строк); строки с маркерами
  (`- пункт`, `• пункт`, `1. пункт`) и JSON-массивы, пришедшие строкой,
  разбиваются на элементы списков;
- `markdown` собирается сервером, если модель его не прислала;
- если JSON нет вовсе — очищенный текст становится `summary` и `markdown`,
  списки пустые, а в `caveats` добавляется «ответ модели неструктурирован»;
- **текст проверяется на осмысленность** (`SurveyAiAnalysisService.meaningful`):
  нужны буквы Unicode `\p{L}`, их доля ≥ 30% и длина ≥ 20 символов. Кириллица,
  `ё`, тире и кавычки при этом не вырезаются: фильтров по не-ASCII в
  `LlmJson`/`plainText` нет, и это закреплено тестами. Скелет разбора из
  разделителей (`{"summary":", · : · , · :[ · , · ]"}`) на экран не попадает:
  сводка откатывается на очищенный исходный ответ модели (если в нём нет
  JSON-структуры), элементы списков без букв (`·`, `:`, `[`) отбрасываются,
  невалидный JSON и JSON внутри поля как текст не показываются;
- если осмысленного текста нет нигде, сервис **не отдаёт «пустой ответ»**: он
  делает один повтор с упрощённым промптом, а если и тот пуст — собирает разбор
  из фактов (см. ниже);
- при включённом `debug` сервис пишет длину промпта (и бюджет), длину ответа
  модели и его первые 200 символов, а также причину пустоты: пустой `content`,
  невалидный JSON, обрезанный JSON (нет закрывающей скобки), JSON без ожидаемых
  полей, все поля отфильтрованы, поле обрезано по длине. Контакты из начала
  ответа вырезает `PromptRedactor`: лог не становится вторым местом, где лежат
  телефоны и почты (персональных данных в промпте и так нет — только агрегаты).

**Пустой или неразборчивый ответ модели — три ступени**
(`SurveyAiAnalysisService`):

1. **бюджет промпта.** Промпт длиннее 8 000 символов в модель не уходит: данные
   пересобираются сжатыми (`buildCompact`) — 5 вопросов вместо 10, 3 ряда
   динамики вместо 6, 4 варианта вместо 8, 10 дней ряда на вопрос, короткие
   описание и инструкция (500 символов), средние **целыми** вместо десятых.
   Инструкция при этом не урезается: от неё зависит JSON-контракт ответа.
   Причина в том, что длинный вход модель обрывает — ответ приходит
   недописанным JSON, из которого текста не вытащить;
2. **один повтор** с упрощённой инструкцией
   (`SurveyAiAnalysisService.SIMPLIFIED_INSTRUCTION`): модель просят только
   `summary` (2–3 предложения с числами), `patterns` (2–3 пункта) и `caveats`;
   данные берутся из исходного промпта (всё после `[КОНЕЦ ИНСТРУКЦИИ]`, до
   4 000 символов по границе строки). Повтор ровно один: это платный вызов, и
   третья попытка ничего не меняет. Сбой вызова (`LlmException`, не
   «LLM не настроена») тоже считается «модель не дала текста»;
3. **детерминированный разбор без LLM** (`SurveyAiFallbackBuilder`):

   - `summary` — 2–4 предложения с числами: «За 02–10 ноября: ответов 4,
     респондентов 2, вопросов с ответами 2; прохождений 4, завершено 4»,
     «Среднее по «Как вы себя чувствуете?» — 3.5 (4 отв.)»;
   - `dynamics` — «было → стало» по ключевым вопросам: ««…»: среднее 3.5 → 5.5,
     дельта +2, рост; ответов 2 → 2» (для «Да/Нет» — доля «Да»), плюс пропуски
     («Пропущено без ответа (ветвление или не задан): … — 2») или честное
     «Сравнивать полупериоды нечего»;
   - `patterns` — 1–3 пункта из уже посчитанных связей: «Среднее по «…» в
     возрастной группе «25–34» — 4 (2 отв.)», «Среднее по «…» в группе «есть
     заболевание» — …», по пациенту — «В дни с «Да» по Q1 среднее по Q2 выше на
     1.2 (5 против 3.8, ответов 2 и 2)»;
   - `caveats` — первым пунктом
     «Сформировано автоматически по данным опроса — модель ИИ недоступна»,
     затем до двух ограничений (мало данных; полупериоды не сравнены; связи не
     посчитаны; пациентов меньше 5; все ответы в один день) и
     «Разбор описательный: он не заменяет консультацию врача»;
   - `markdown` — те же разделы, собранные сервером (`## Кратко`,
     `## Динамика`, `## Закономерности`, `## Ограничения`).

   Форма ответа та же, новых полей нет: `markdown` + caveat достаточно, чтобы
   экран показал полезный текст. Персональных данных в нём нет по построению:
   тексты вопросов — часть опубликованного опроса, свободные ответы, ФИО,
   контакты, даты рождения и идентификаторы в фактах отсутствуют. Разбор по
   фактам работает в обоих режимах — и для общего разбора, и для
   `?patientId=…`. Если ответов нет вовсе (или у пациента нет ответов),
   по-прежнему отдаётся «Пока нет ответов …» **без вызова модели**.

Ограничения входа и повторные вызовы:

- окно — последние 30 дней, до 10 вопросов, до 6 рядов динамики, до 10
  заболеваний, блок фактов ≤ 8 000 символов; промпт длиннее 8 000 символов
  пересобирается сжатым, жёсткий предел — 12 000 символов
  (`…(данные усечены)`);
- результат кэшируется в памяти процесса на **10 минут** по паре
  «опрос + сегодняшний день (зона расписания)»; повторное открытие экрана не
  тратит платный вызов, кэшированный ответ сохраняет исходные `generatedAt` и
  `model`; ответ «Пока нет ответов для анализа» и детерминированный разбор по
  фактам кэшируются так же;
- одновременные запросы того же опроса ждут один вызов модели (single-flight);
- `429` при превышении лимита `POST /api/analytics/surveys/*/ai-analysis` —
  10 запросов за 5 минут на аккаунт (см. «Rate limit» ниже);
- LLM не настроена (`GIGACHAT_AUTH_KEY` пуст) — прежний `503 {"error":"GigaChat
  не настроен: …"}`; ошибка не кэшируется;
- ответов нет вовсе — `200` с `summary:"Пока нет ответов для анализа"` **без
  вызова модели** (разбирать нечего); это отдельный статус, не ошибка.

### Разбор по одному пациенту: `POST …/ai-analysis?patientId={uuid}`

Тот же эндпоинт с необязательным `patientId` (`users.users.id`) строит разбор
**по одному пациенту**: его прохождения этого шаблона, его ответы, его
динамика. Числа других пациентов в такой разбор не попадают по построению:
выборки в SQL ограничены `patient_id` (`SurveyAnalyticsRepository`:
`findPatientAnswers(template, patient)`, `findPatientInstances`,
`findPatientBirthday`, `findPatientProfile`, `findPatientDiseaseRows`), а не
фильтруются после чтения всех строк. Без `patientId` поведение прежнее.

**Доступ.** Кроме роли кабинета/`superadmin` проверяется
`SurveyAccessGuard.requirePatientAccess`: пациент должен быть в «моих
пациентах» врача (`users.clinician_patients`), либо у него есть **назначение
этого врача** (`survey_assignments.assigned_by_account_id`), либо **прохождение
по его назначению**. Иначе `403 {"error":"Чужой пациент"}`; если такого
`users.users.id` нет — `404 {"error":"Пациент не найден"}`. Проверка идёт
**до** кэша: кэш общий для процесса, и чужой разбор из него не отдаётся.

**Что в фактах по пациенту** (`PatientSurveyFacts` — только посчитанные числа):

1. объём: прохождений, завершённых, ответов, вопросов с ответами, период
   ответов;
2. по каждому вопросу: значения **по дням** (среднее / доля «Да» /
   распределение), сравнение первой и второй половины **«было → стало»**
   (в каждой половине ≥ 2 ответа), **пропуски** (вопрос не отвечен в
   прохождении — ветвление/адаптивный набор; прохождения старой версии не
   считаются), **тренд** (наклон по дням и направление);
3. связи внутри пациента (связей «между пациентами» у одного человека нет):
   **совпадения по дням** — «в дни, когда головная боль = «Да», усталость в
   среднем выше на 1,2 балла» (день без ответа на вопрос с «Да» не считается
   «Нет») и **связь с заболеваниями пациента** — «у пациента гипертония;
   средняя интенсивность боли 5,1»;
4. профиль пациента: возраст (дата рождения, иначе расшифрованное
   `patient_profiles.age`), хронические заболевания, **факт** аллергий (без
   текста), пол (в схеме нет — промпт запрещает домысливать), город. Город
   строкой — только если похож на название населённого пункта (без цифр и
   адресных разделителей); иначе передаётся факт «указан (текст не
   передаётся)»: поле свободное и могло содержать полный адрес.

**Промпт** (`PatientAiPromptBuilder`) начинается заголовком **«Пациент:
возраст N, заболевания: …»** (без ФИО) и требует: «анализируй одного пациента:
его динамику по этому опросу, закономерности между вопросами и его профилем;
3–5 наблюдений с числами; не выдумывай — если данных мало, укажи, чего именно
мало; ответ — строгий JSON» (поля те же: `summary`, `dynamics`, `patterns`,
`correlations`, `caveats`, `markdown`). ФИО, e-mail, телефон, идентификаторы,
дата рождения, свободные текстовые ответы и текст аллергий в промпт не
попадают; готовый промпт дополнительно идёт через `PromptRedactor`.

Повтор с упрощённым промптом, бюджет 8 000 символов (`buildCompact`: 5
вопросов, 4 дня ряда, 4 варианта) и детерминированный разбор по фактам
(`SurveyAiFallbackBuilder.forPatient`) — те же три ступени, что и у общего
разбора: «За 09 ноября: прохождений 1 (завершено 1), ответов 2, вопросов с
ответами 1 из 1. Среднее по «Как вы себя чувствуете?» — 5 (2 отв.)», caveat
«Сформировано автоматически по данным опроса — модель ИИ недоступна».

**Ноль ответов.** Если у пациента нет ответов на вопросы последней
опубликованной версии, модель **не вызывается**: `200` с
`summary:"Пока нет ответов этого пациента по опросу"` (+ `caveats`/`markdown` с
тем же сообщением). Ответы только по старой версии шаблона — тот же случай.

**Кэш** — по тройке «опрос + пациент + сегодняшний день»: разборы разных
пациентов и общий разбор не смешиваются.

### Общий разбор пациента по всем опросам: `POST /api/analytics/patients/{patientId}/ai-analysis`

```json
{ "generatedAt":"2026-11-30T20:00:00Z", "model":"GigaChat",
  "summary":"…", "dynamics":null,
  "patterns":["Средняя боль 4,1 из 10 (8 отв.)"],
  "correlations":["Предположение: сон и головная боль могут быть связаны"],
  "caveats":["Мало дней с данными: 4"],
  "markdown":"## Общая картина\n\n…",
  "surveysCount":2, "from":"2026-01-09", "to":"2026-01-15",
  "overview":"…",
  "facts":["Средняя боль 4,1 из 10 (8 отв.)"],
  "hypotheses":["Предположение: сон и головная боль могут быть связаны"],
  "dataSufficiency":{"score":56,"level":"medium","answers":18,"passages":8,
                     "surveys":2,"daysWithData":4,"periodDays":7,
                     "reasons":["мало ответов: 18 (для полной оценки нужно 40)"]},
  "sources":[{"title":"Общие медицинские знания модели",
              "note":"Разбор построен по числам из ответов пациента … внешние источники не цитировались."}] }
```

Прежние поля остались на месте и значат то же; новые блоки добавлены **в
конец** JSON, поэтому клиент, знающий только старый контракт, ничего не теряет:

- `summary` = `overview`, `patterns` = `facts`, `correlations` = `hypotheses` —
  инвариант держит конструктор `PatientAiAnalysisDto`; если пришло только старое
  имя, новое заполняется из него, и наоборот;
- `dynamics` в общем разборе пациента не заполняется (`null`): в новом
  контракте динамика входит в `facts`; ключ оставлен, чтобы старый клиент не
  упал на его отсутствии;
- `surveysCount` — по скольким опросам есть ответы (`0` — ответов нет);
- `from`, `to` — первый и последний день с ответами (`null` — ответов нет).

Это отдельный DTO (`PatientAiAnalysisDto`), а не новые поля старого: у разбора
по одному опросу периода по нескольким опросам не существует, и `null` в этих
полях был бы шумом для клиентов, знающих только прежний контракт. Имена и
семантика общих полей совпадают, поэтому экран показывает разбор тем же
компонентом. Прежний `POST /api/analytics/surveys/{id}/ai-analysis?patientId=`
**остаётся** (обратная совместимость и разбор по одному опросу / по всем
пациентам); кнопка «ИИ-разбор пациента» в вебе зовёт новый эндпоинт.

**Доступ.** Роль кабинета или `superadmin`
(`SurveyAccessGuard.requireAnalyticsRole`) **и** `SurveyAccessGuard.requirePatientAccess`:
пациент должен подтвердить связь с врачом (`users.clinician_patients.status =
'accepted'`). Иначе `403 {"error":"Чужой пациент"}`, а если такого
`users.users.id` нет — `404 {"error":"Пациент не найден"}`. Проверка идёт
**до** кэша: кэш общий для процесса, и чужой разбор из него не отдаётся.

**`dataSufficiency` — «данные для анализа».** Оценка 0–100 считается по уже
посчитанным фактам **до** вызова модели (`AiDataSufficiency`), поэтому она
одинакова и при ответе модели, и при разборе по фактам, и при нуле ответов:

| Показатель | Полный балл при | Максимум |
|---|---|---|
| ответов (`answers`) | ≥ 40 | 45 |
| прохождений (`passages`) | ≥ 10 | 15 |
| опросов с ответами (`surveys`) | ≥ 3 | 15 |
| дней с данными (`daysWithData`) | ≥ 14 | 15 |
| профиль: возраст и заболевания | оба заполнены | 10 (5 + 5) |

Вклад показателя ниже полного порога — линейный с округлением до целого
(20 ответов = `round(20/40 × 45)` = 23), сверх порога баллы не добавляются,
сумма не выходит за 100. Уровень: `low` при `score < 40`, `medium` при
`40 ≤ score < 70`, `high` при `score ≥ 70` (пороги — константы
`DataSufficiencyDto`). `daysWithData` — число разных дней с ответами в зоне
расписания; `periodDays` — длина периода от первого до последнего дня с
ответами включительно. `reasons` — чего именно не хватает («мало ответов: N
(для полной оценки нужно 40)», «в профиле не указан возраст», …); если
замечаний нет — одна положительная причина «данных достаточно». Кольцо на
клиенте рисуется по `score`, `level` — то же словами для текста и
доступности.

**`overview`, `facts`, `hypotheses`, `caveats`.** Общая картина — 2–4
предложения; факты — только наблюдения с числами из данных («средняя боль 4,1
из 10», «в дни с головной болью сон короче на 1,3»); предположения — возможные
связи, каждое начинается с «Предположение:» и не утверждает причинность
(метку ставит сервер, даже если модель её забыла); ограничения — чего именно
мало. `markdown` собирается с заголовками «Общая картина / Факты /
Предположения / Ограничения», если модель не прислала свой.

**`sources` — источники собирает сервер, а не модель.** В JSON-контракте
модели поля `sources` нет: попросить «перечисли литературу» — значит получить
правдоподобные, но выдуманные ссылки. В ответе всегда есть запись «Общие
медицинские знания модели» с честной оговоркой «внешние источники не
цитировались» (для GigaChat — отдельно, что модель отвечает без поиска и
цитат), плюс до пяти названий документов базы знаний, приложенных к опросам
пациента (`helper.kb_documents`, статус `permitted`/`public_domain`, не
архив). У документа — только `title` и `note`: содержимое в разбор не
передавалось, и `note` это прямо говорит; URL, DOI и авторов в контракте нет.
Названий документов нет и в промпте — иначе модель начала бы их цитировать.
При нуле ответов единственный источник — «Разбор не выполнялся: ответов нет».

**Факты** (`PatientAllSurveysFacts` — только посчитанные числа; по каждому
опросу переиспользуется расчёт одного опроса, чтобы правила не разошлись):

1. объём по всем опросам: опросов с ответами, прохождений, завершено, ответов,
   вопросов с ответами, дней с данными, общий период ответов;
2. по каждому опросу: название, объём, период и динамика вопросов — значения
   **по дням** (среднее / доля «Да» / распределение), **«было → стало»** по
   половинам периода, **пропуски** (вопрос не отвечен в прохождении —
   ветвление/адаптивный набор; считаются по прохождениям версии вопроса) и
   **тренд**. Ответы на вопросы старой версии не теряются: код, текст и тип
   приходят из строки ответа (`findPatientSurveyAnswers`);
3. **совпадения по дням между разными опросами** — «в дни, когда в «Дневнике
   боли» головная боль = «Да», сон в «Сне и усталости» короче (5 против 8.5)».
   Пары внутри одного опроса здесь не повторяются: их печатает разбор по одному
   опросу;
4. **дни-пересечения** — «дней, когда ответы были по нескольким опросам: 4» и
   сами дни с названиями опросов («2026-01-09: Дневник боли, Сон и усталость»);
5. заболевания и возраст из профиля рядом со средними числовых вопросов по
   каждому опросу («гипертония — Дневник боли Q2 среднее 5 (4 отв.)»).

**Промпт** (`PatientAllSurveysPromptBuilder`) начинается инструкцией «анализ
пациента **по всем опросам**» с жёсткой структурой JSON:
`{"overview":"…","facts":["…"],"hypotheses":["…"],"caveats":["…"]}`. Требуется
3–5 конкретных наблюдений **только с числами**, 1–3 предположения строго с
метки «Предположение:», ограничения — чего именно мало (мало прохождений,
опрос пройден один раз, нет числовых ответов, нет дней с «Да», нет совпадений
между опросами). Прямо запрещено: смешивать факты с догадками, домысливать
ФИО, почту, телефон, пол, город и точный возраст, цитировать **свободные
ответы** (их в фактах нет), ставить диагнозы, писать «недостаточно данных»,
если в фактах есть хотя бы одно число, и указывать источники/литературу/DOI —
«поле sources заполняет сервер». Обрезка промпта (8 000 / 12 000 символов),
повтор с упрощённой инструкцией и детерминированный разбор по фактам
(`SurveyAiFallbackBuilder.forPatientSurveys`) — те же три ступени, что у
прежнего анализа. Вопросы подписываются названием опроса: код `Q2` в двух
опросах — разные вопросы.

**Откат без модели** заполняет всё: `overview` — объём и самые заметные числа,
`facts` — средние, «было → стало», совпадения и средние при заболевании,
`hypotheses` — те же связи как осторожные предположения с меткой
«Предположение:», `caveats` — «Сформировано автоматически по данным опроса —
модель ИИ недоступна» и ограничения. `dataSufficiency` и `sources` считаются
сервером независимо от модели, поэтому заполнены и в этом случае.

**Ноль ответов — модель не вызывается.** `200` с
`summary:"Пока нет ответов этого пациента"` (+ `caveats`/`markdown` с тем же
сообщением), `surveysCount: 0`, `from`/`to` = `null`,
`dataSufficiency.score: 0`/`level: "low"` с причиной «ответов нет», источник —
«Разбор не выполнялся: ответов нет». Платный вызов не тратится: разбирать
нечего, ответ известен заранее.

**Кэш** — по паре «пациент + сегодняшний день (зона расписания)», 10 минут,
single-flight (`SurveyAiAnalysisService.CacheKey` с `templateId == null`).
Разбор по всем опросам, разбор по одному опросу и общий разбор опроса **не
смешиваются**: ключи разные. Кэшируется и ответ «нет ответов» вместе с
`dataSufficiency` и `sources`.

**Rate limit:** `POST /api/analytics/patients/*/ai-analysis` — 10 запросов за
5 минут на аккаунт, **своя** квота (ключ — другой шаблон пути), чтобы разбор
одного опроса и общий разбор пациента не съедали лимит друг друга.

## Безопасность

- Ключ GigaChat и пароль БД в репозитории не хранятся; `application.properties`
  содержит только плейсхолдеры `${...}`.
- Ключ шифрования dev — только в `backend-platform/.env` (вне git). Значения
  `.env` не печатать в логи, скриншоты и отчёты.
- В проде: `APP_CRYPTO_KEY` ≠ `APP_CRYPTO_EMAIL_HASH_KEY`, оба стабильны,
  `APP_CRYPTO_EMAIL_HASH_KEY` задаётся один раз (иначе вход сломается у всех
  аккаунтов). Ротация: новые данные — новым ключом, старый в
  `APP_CRYPTO_PREVIOUS_KEYS`, затем `APP_CRYPTO_REENCRYPT=true` и убрать старый.
- Расшифровка строгая (`CryptoService.decrypt`, аудит F-14): значение обязано
  быть в формате `keyId:base64(iv):base64(ciphertext)`, где `keyId` — 16
  hex-символов, IV — 12 байт. Открытый текст, старый формат без `keyId`, битый
  base64/IV, неизвестный `keyId` или шифротекст чужого ключа дают `null` и
  предупреждение в лог (само значение и ключи не печатаются). Исходная строка
  никогда не возвращается как «результат расшифровки»; вызывающие сервисы при
  `null` отдают пустое значение/`409`, а не `500`. Если в БД окажется значение
  вне формата, его нельзя «прочитать как есть» — только перешифровать вручную
  после проверки.
- `CryptoReencryptRunner` идемпотентен: строки с текущим `keyId` пропускаются
  (повторный `APP_CRYPTO_REENCRYPT=true` не меняет данные), нечитаемые значения
  тоже пропускаются с предупреждением — после F-14 повторное шифрование
  нечитаемого значения запрещено, иначе оно зашифровалось бы дважды.
- HTTPS обязателен вне локальной разработки; Swagger вне dev выключен.

### Rate limit: считаются только неуспешные попытки

`RateLimitFilter` идёт сразу после `SecurityHeadersFilter` и **после**
`ApiAuthFilter` (аудит P1-4: для аутентифицированных путей ключ нужен
accountId из проверенного токена). Ограничены пути:

| Путь | Лимит | Окно | Ключ | Что защищает |
| --- | --- | --- | --- | --- |
| `POST /api/auth/login` | 10 (+30 жёсткий предел всех попыток) | 5 мин | адрес + email из тела | перебор пароля |
| `POST /api/auth/register` | 10 | 5 мин | адрес + email из тела | массовое создание аккаунтов |
| `POST /api/surveys/redeem` | 20 | 5 мин | аккаунт + путь | перебор кода доступа (28^8 вариантов) |
| `POST /api/clinician/surveys/redeem-code` | 10 | 5 мин | аккаунт + путь | перебор кода врачом |
| `PUT /api/auth/password` | 10 | 5 мин | аккаунт + путь | подбор текущего пароля |
| `POST /api/helper/advice` | 20 | 5 мин | аккаунт + путь | платный запрос к LLM |
| `GET /api/surveys/search` | 30 | 1 мин | аккаунт + путь | перебор публичных ID |
| `POST /api/kb/documents` | 10 | 1 час | аккаунт + путь | тяжёлый разбор файла |
| `POST /api/constructor/surveys`, `PUT /api/constructor/surveys/{id}` | 60 | 1 мин | аккаунт + путь-шаблон | тяжёлое сохранение определения |
| `POST /api/clinician/patients/{id}/assign` | 30 | 1 мин | аккаунт + путь-шаблон | поток назначений |
| `POST /api/analytics/surveys/*/ai-analysis` | 10 | 5 мин | аккаунт + путь-шаблон | платный ИИ-разбор опроса (плюс кэш 10 минут) |
| `POST /api/analytics/patients/*/ai-analysis` | 10 | 5 мин | аккаунт + путь-шаблон | платный общий ИИ-разбор пациента по всем опросам (своя квота, плюс кэш 10 минут) |
| `POST /api/telemetry/**` | 20 | 1 мин | адрес клиента + шаблон пути | поток отчётов об ошибках мобильного приложения (цикл падений) |

Для входа и регистрации в ключ входит **нормализованный email из тела** (аудит
P2-2): десять неверных паролей одного сотрудника больше не блокируют вход всей
организации за одним NAT'ом. Дополнительно действует щедрый потолок **100
попыток входа/регистрации за 5 минут на IP** — он закрывает перебор по разным
email с одного адреса. Для остальных путей ключ — `accountId` из токена
(если токена нет, откат на адрес клиента) + **шаблон** пути, поэтому `PUT` по
разным id опросов делит одну квоту.

Квоту тратит **только неуспешная попытка** — ответ `4xx`: неверный пароль
(`401`), провал валидации (`400`), занятая почта (`409`), недействительный код
доступа (`404`). Успех (`2xx`), редирект (`3xx`) и серверный сбой (`5xx`) попытку
возвращают (`RateLimitService.release`), поэтому:

- 10 успешных входов подряд с одного адреса (конструктор + телефон + повторные
  попытки) не блокируют одиннадцатый — `429` будет только на 11-й **неудаче**;
- упавшая БД (`5xx`) не закрывает вход на всё окно;
- исключение из цепочки (уйдёт обработчиком ошибок как `500`) и отмена
  запроса клиентом тоже возвращают попытку — «вечного» инкремента не остаётся.

Исключение — лимиты **потока**: регистрация, Советчик, поиск, загрузка
документа, сохранение конструктора, назначение, приём отчётов об ошибках
мобильного приложения и ИИ-разбор опроса считают все попытки, включая
успешные. Лимит, который
считает только ошибки, от флуда успешными запросами не защищает вовсе.

Попытка резервируется **до** обработки (`tryAcquire`) и возвращается после
(`release`): статус ответа известен только тогда, а решение «пускать или нет» —
до. Пока запрос в работе, он занимает одну попытку, поэтому одномоментные
11+ успешных запросов с одного адреса всё равно дадут одному из них `429`
(на практике — секунды). Счётчик не уходит в минус и сбрасывается истечением
окна; окно фиксированное.

Ответ при превышении — `429 {"error":"Слишком много попыток. Повторите позже."}`
плюс `Retry-After` в секундах до конца окна и CORS-заголовок (ответ уходит мимо
Spring MVC, поэтому фильтр ставит его сам; список origin'ов тот же —
`app.cors.allowed-origins`). Ключ лимита описан в таблице выше; его адресная
часть зависит от `app.rate-limit.trust-forwarded-for` (см. `TRUST_FORWARDED_FOR`
выше). `OPTIONS` (CORS-preflight) не считается. Квоты путей независимы:
исчерпанный вход не мешает регистрации и вводу кода.

Отдельно от лимитера работает `ConstructorBodySizeFilter` (аудит P1-2):
тело `POST`/`PUT /api/constructor/**` больше 2 МБ
(`app.constructor.max-body-mb`) отклоняется с `413` по `Content-Length` — до
аутентификации и без чтения тела. Пределы полей определения (разделов ≤ 50,
вопросов ≤ 500, вариантов ≤ 50 на вопрос, текст вопроса ≤ 4000 знаков,
описание ≤ 10 000) проверяет `ConstructorSurveyService` с `400`; картинка
вопроса — только PNG/JPEG/WebP по magic bytes, не больше 1 МБ и с проверкой
декодирования.

Хранилище — память процесса (`ConcurrentHashMap`): у каждого экземпляра backend'а
свои счётчики, при перезапуске окна сбрасываются. Для одного сервера этого
достаточно; общий стор (Redis) — отдельная задача.

## Структура

```
backend-platform/
  src/main/java/org/backend/
    controller/      REST-эндпоинты (/api/auth, /api/profile, /api/surveys,
                     /api/constructor, /api/clinician, /api/statistics,
                     /api/helper, /api/analytics, /api/telemetry)
    service/         бизнес-логика (Auth, Survey, Constructor, Clinician,
                     Assignment, Telemetry, …)
    repository/      Spring Data JPA + JdbcTemplate (телеметрия — плоский SQL)
    model/           сущности JPA (схемы users/surveys/helper)
    model/enums/     реестры значений: AccessLevel (уровни доступа), QuestionType, Status, SurveyType
    security/        CryptoService, EnvKeyProvider, PasswordHasher, TokenHasher,
                     RateLimit, ApiAuthFilter
    config/          SchemaVerifier (проверка схемы до старта), CORS, Clock
    time/            ScheduleTime — единая зона и «сегодня» для расписания
    LLM/             GigaChat (chat.giga) — Советчик; RAG/эмбеддингов нет
  src/main/resources/application.properties        шаблон конфигурации
  src/main/resources/application-dev.properties    dev: .env, Swagger, TLS GigaChat
  src/main/resources/application-prod.properties   prod: прокси, CORS, rate limit
  src/main/resources/META-INF/spring.factories     SchemaVerifier как инициализатор
  db/migrations/                                   миграции (корень репозитория)
```
