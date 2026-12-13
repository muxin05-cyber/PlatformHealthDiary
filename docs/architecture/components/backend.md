# Паспорт компонента: `backend-platform/` (сервер)

Сверка: **2026-12-13**. Источник: `backend-platform/README.md`, `build.gradle`, `docs/*.md`, `tools/verify.ps1`.

## 1. Назначение и границы

Spring Boot-приложение (Java 23) — серверный API для веб-конструктора и мобильного клиента. Функции:
аутентификация/профиль, конструктор опросов, кабинет врача, прохождения по расписанию, статистика, Советчик на GigaChat.

Порт **8080**; конструктор отдаётся отдельно на 8765 и ходит к API по HTTP. **RAG/эмбеддинги отключены**
(Spring AI и Qdrant удалены) — Советчик работает через `chat.giga` и от эмбеддингов не зависит.

## 2. Стек и запуск

| Аспект | Значение |
|---|---|
| Рантайм | Java 23 (toolchain); в окружении `C:\Users\Паша\.jdks\corretto-23.0.2` |
| Фреймворк | Spring Boot 3.3.0 (Web MVC), Spring Data JPA + `JdbcTemplate` |
| БД | PostgreSQL `jdbc:postgresql://localhost:5432/DB` |
| Gradle | wrapper 8.14.3 (Spring Boot 3.3.0 несовместим с Gradle 9) |
| LLM | `chat.giga:gigachat-java:0.1.24` |
| Документы БЗ | pdfbox, poi-ooxml (OCR нет) |

Dev-запуск:
```powershell
$env:JAVA_HOME = 'C:\Users\Паша\.jdks\corretto-23.0.2'
.\gradlew.bat bootRun --args="--spring.profiles.active=dev" --no-watch-fs
```
Профили: `dev` (читает `.env`, Swagger on, TLS GigaChat off) и `prod` (`.env` не читает, секреты из env, TLS on).

## 3. Точки входа и ключевые каталоги

Точка входа: `src/main/java/org/backend/Main.java`.

Пакеты: `controller/` (22), `service/` (69), `repository/` (24), `dto/` (79), `model/` (20 + `enums/`),
`security/` (15: `CryptoService`, `TokenService`, `ApiAuthFilter`, `RateLimitFilter`, `SchemaVerifier`…),
`config/` (6: `CorsOrigins`, `SecurityHeadersFilter`…), `time/` (`ScheduleTime`), `LLM/` (GigaChat),
`recommendation/`, `exception/`, `util/`.

Ресурсы: `application.properties` (шаблон), `application-dev.properties`, `application-prod.properties`,
`META-INF/spring.factories` (регистрирует `SchemaVerifier`).

## 4. Основные подсистемы

- **API опросов/конструктора**: `SurveyController`, `SurveyCatalogController`, `ConstructorSurveyController`; сервисы
  `ConstructorSurveyService`, `SurveyService`, `SurveyPublicationService`, `SurveyAccessCodeService`, `SurveyAuthorResolver`.
  Уровни доступа — `model/enums/AccessLevel.java` (источник истины), правила — `model/SurveyAccessRules.java`.
- **Кабинет врача**: `ClinicianController(s)`; согласие пациента (миграция 44), «мои пациенты», заметки, приём, лента.
- **Аналитика/ИИ**: `SurveyAnalyticsController`, `PatientAnalyticsController`, `StatisticsController`, `SurveyUsageController`;
  `SurveyAiAnalysisService`, `PatientAllSurveysPromptBuilder`, `AiDataSufficiency` и др.
- **Советчик/GigaChat**: `MessageController`, `PromptRedactor` (обезличивание), классификация «медицинский/не медицинский».
- **Аутентификация/роли**: `AuthController`, `ApiAuthFilter`, `TokenService`; роли `clinician`/`survey_architect`/`admin`/`superadmin`/`patient` (`users.account_roles`).
- **Шифрование**: `CryptoService` (AES-256-GCM, формат `keyId:iv:ciphertext`), `NameHasher`, `CryptoReencryptRunner`.
- **Проверка схемы БД**: `config/SchemaVerifier` (до старта, падает exit 1 на пустой/недоступной БД).
- **Безопасность**: `RateLimitFilter`, `ConstructorBodySizeFilter`, `TelemetryBodySizeFilter`, `SecurityHeadersFilter`, `WebCorsConfig`.

## 5. Связанные компоненты / API / форматы

- **Таблицы** (проверяет `SchemaVerifier`): `users.*`, `surveys.*`, `helper.*`, `ops.telemetry_errors`.
- **Контракт с mobile**: `/api/auth/**`, `/api/profile`, `/api/surveys/**`, `/api/helper/**`, `/api/telemetry/errors`.
- **Контракт с конструктором**: `/api/constructor/surveys/**`, `/api/surveys/catalog|search|take|redeem`, `/api/clinician/**`, `/api/analytics/**`.
- **CORS** по умолчанию `http://127.0.0.1:8765,http://localhost:8765`; прод — `https://constructor.healthdiary.ru`.
- **Форматы**: экспорт опроса `healthdiary-survey`/`1` (не менять); `question_code = Q<id>`; `definition` — источник истины;
  шифротекст `keyId:base64(iv):base64(ciphertext)`; пароль `pbkdf2_sha256$…`; токен в БД — `sha256(token)`.

## 6. Критические инварианты (менять только по уровню C)

- Не менять API/JSON, тексты ошибок, коды ответов, схему БД, формат `definition`.
- **Не трогать**: `CryptoService`, `TokenHasher`, `PasswordHasher`, `ApiAuthFilter`, `TokenService`, `RateLimitFilter`, `SchemaVerifier`, `ScheduleTime`.
- `APP_CRYPTO_EMAIL_HASH_KEY` задаётся один раз и не меняется; в проде должен отличаться от `APP_CRYPTO_KEY`.
- Расшифровка строгая: битое значение → `null`; повторное шифрование нечитаемого значения запрещено.
- `application.properties` — только плейсхолдеры; секреты — env/`.env` (`.env` не коммитить).
- Swagger вне dev выключен.
- Медицинские пороги/баллы — только из методики, не выдумывать.

## 7. Команды проверки

```powershell
.\gradlew.bat --offline unitTest --console=plain        # 987 тестов
.\gradlew.bat --offline integrationTest --console=plain # 223 теста, нужна healthdiary_test
```
Таски `unitTest`/`integrationTest` — `JavaExec` с `ConsoleLauncher` (обход падения Gradle test worker на кириллице в пути).
Интеграционные тесты пишут только в `healthdiary_test`; подготовка: `.\db\bootstrap.ps1 -Database healthdiary_test`.
Общий прогон — `tools/verify.ps1` (шаг 6).

## 8. Авторитетные документы

`backend-platform/README.md` (главный), `docs/deployment.md`, `docs/precloud-readiness.md`,
`docs/backend-api-plan.md`, `docs/backend-refactor-plan.md`, `db/README.md`, `docs/analytics-dynamics-and-ai.md`.

## 9. Известные проблемы / ограничения

- Скоринг считается только в браузере; сервер и приложение результат не считают.
- Ветвление/условные переходы не исполняются при прохождении.
- `custom`-расписание не поддерживается (публикация → `409`); статусы `partial`/`abandoned` не выставляются.
- `GET /api/media/{id}` без авторизации (UUID — единственная защита, аудит F-40).
- Rate limit в памяти процесса (рестарт сбрасывает; второй инстанс не знает о первом).
- `TODO(api-v2)`: ключ идемпотентности не проверяется; сервер пишет только `answer_kind='text'`.
- ONNX-модели (~2,6 ГБ) для работы не нужны (RAG отключён).

## 10. Дата и объём сверки

2026-12-13. Прочитаны `README.md` (целиком), `build.gradle`, `.env.example`, `application*.properties`,
`spring.factories`, `tools/start-backend.ps1`, `tools/verify.ps1`; точечно `docs/deployment.md`, `docs/precloud-readiness.md`,
`docs/backend-api-plan.md`, `docs/backend-refactor-plan.md`. Структура `src/main/java` снята списком (без чтения каждого Java-файла).
Числа тестов 987/223 — из `AGENTS.md` (прогон 2026-12-02), прогоном в этой сессии не пересчитывались.
