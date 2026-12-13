# Паспорт компонента: `mobile-platform/` (Android-клиент)

Сверка: **2026-12-13**. Источник: `mobile-platform/README.md`, `app/build.gradle.kts`, `gradle/libs.versions.toml`, `AndroidManifest.xml`.

## 1. Назначение и границы

Android-приложение «Дневника здоровья» на Kotlin + Jetpack Compose. **Offline-first**: опросы, ответы и медицинские
данные живут на устройстве, сеть нужна только для обмена с сервером.

Границы: только Android-клиент. Backend (`backend-platform/`) и веб-конструктор — отдельные компоненты.

## 2. Стек и сборка

- Kotlin 2.2.10, Jetpack Compose (BOM 2025.09.00, Material 3), Navigation Compose 2.9.5.
- AGP 9.1.0, Gradle wrapper 9.4.1, JDK 21 (`jbr-21.0.11-1`); compileSdk/targetSdk 36, minSdk 24.
- versionCode 41 / versionName «1.40».
- Retrofit 2.9.0 + Gson, OkHttp, WorkManager 2.9.1.
- Осознанные замены (нет Maven/KSP в среде сборки): Room → `SQLiteOpenHelper`, DataStore → SharedPreferences, Coil → BitmapFactory.
- Адрес API через `BuildConfig.API_BASE_URL`: debug `http://10.0.2.2:8080/`, release — HTTPS (в `build.gradle.kts` дефолт `https://survey-hub.ru/`; в README указан `api.healthdiary.ru` — README, вероятно, устарел).

Сборка:
```powershell
.\gradlew.bat :app:assembleDebug --no-watch-fs
.\gradlew.bat :app:assembleDebug --no-watch-fs -PapiBaseUrl=http://192.168.x.x:8080/
.\gradlew.bat :app:assembleRelease --no-watch-fs -PreleaseApiBaseUrl=https://...
.\gradlew.bat :app:testDebugUnitTest
```
`android.overridePathCheck=true` в `gradle.properties` — обязателен из-за кириллицы в пути.

## 3. Точки входа и ключевые каталоги

- `HealthDiaryApp` (Application) — инициализация DI; `MainActivity` — единственная activity (LAUNCHER).
- Фоновые receivers (все `exported=false`): `SurveyReminderReceiver`, `AssignmentCheckReceiver`, `MorningCheckReceiver`, `NotificationActionReceiver`, `BootReceiver`.
- Пакеты `com/example/healthdiary/`:
  - `core/` — `crash`, `diagnostics`, `navigation`, `network`, `notifications`, `security`, `session`, `settings`, `storage`, `sync`, `telemetry`, `ui`, `util`, `validation`.
  - `data/` — `remote` (api + dto), `repository`, `sync`; `di/` — `AppContainer` (ручной DI).
  - `feature/` — `auth`, `doctors`, `helper` (Советчик), `home`, `onboarding`, `profile`, `settings`, `statistics`, `survey`, `surveys`.

## 4. Основные подсистемы

- **Offline-first/очередь/синхронизация.** Предзагрузка кэша опросов (`PRELOAD_DAYS=3`). SQLite `health_diary.db` (WAL) — профиль, кэш, черновики, очередь `answer_outbox` (`PENDING`, ключ идемпотентности `client_id`), `survey_completions`. Отправка — `SyncCoordinator` (по сети, раз в 15 мин, кнопка); `SyncFailureClassifier`: временные → backoff 1 мин→…→6 ч; `401` → только флаг «сессия истекла»; `404` у ответов — до 8 попыток; завершение `POST …/complete` уходит **только после** приёма ответов.
- **Напоминания (+Wear OS).** До 6 времён/день + дни недели. Каналы `survey_reminders_v2` (HIGH), `survey_assignments_v3` (HIGH), `sync_status` (LOW). Три механизма надёжности: WorkManager 15 мин, AlarmManager 15 мин, утренний 08:00, `USER_PRESENT`, цепочка после boot. Wear OS — зеркалирование уведомлений (без `<uses-feature watch>`, отдельного APK нет).
- **Советчик/GigaChat.** `HelperContextBuilder` собирает контекст; в GigaChat уходит только обезличенный минимум (возрастная группа, без ФИО/города/точного возраста/фото/e-mail); серверный `PromptRedactor` чистит контакты. Одноразовое согласие (`helper_consent_accepted_<accountId>`). Запрос — `POST api/helper/advice`.
- **Безопасность.** Пароли PBKDF2-HMAC-SHA256 (120 000 итераций). Медицинские данные AES-256-GCM (ключ в Android Keystore, отдельный на аккаунт). Поиск по email — HMAC-SHA256. Фото шифруется. AppLock: 4-значный код + биометрия (`BiometricPrompt`), растущая пауза после неудач. `allowBackup=false` + backup rules. Проверка сертификата release (`AppIntegrity`).
- **Серверные сценарии.** Регистрация (UUID генерирует клиент), вход/локальный аккаунт, смена пароля/удаление через очередь `AccountQueueProcessor`, `logout-all`, конфликт профиля last-write-wins.

## 5. Связанные API / форматы

- `/api/auth/**`, `/api/profile/{accountId}` (ETag/If-Match, 412/428), `/api/surveys/**` (today/search/mine/catalog/take/redeem/answers/complete), `/api/statistics/**` (в UI не используется — статистика офлайн), `/api/helper/advice`.
- Токен в `Authorization: Bearer`, хранится зашифрованным. `startedAt` ISO-8601 UTC; `date` `yyyy-MM-dd` в `Europe/Moscow`.
- Прохождение: `status` (клиентский COMPLETED/PENDING) и `statusCode` (active/partial/completed/abandoned).

## 6. Критические инварианты (менять только по уровню C)

- Порядок синхронизации: `complete` только после приёма всех ответов; `401` не переводит ответы в `FAILED`; идемпотентность через `client_id` / `INSERT OR IGNORE`.
- Криптографическая изоляция данных по аккаунту (не только `WHERE account_id`).
- **Никаких демо/фиктивных опросов** (`MockData` удалён, `mock_%` чистятся).
- `allowBackup=false`, шифрование, формат хеша пароля, подпись release, `AppIntegrity` — не откатывать.
- `testBuild`-флаг по умолчанию включён (APK помечается «Тестовая сборка»); снимать только `-PtestBuild=false`. R8 выключен осознанно.

## 7. Команды проверки

Сборка — `assembleDebug`/`assembleRelease`/`testDebugUnitTest` (см. §2). Проверка подписи — `apksigner verify --print-certs`.
**Ограничение:** тестовый воркер Gradle на Windows не стартует при кириллице в пути (обход — `-Dfile.encoding=cp1251` или JUnitCore напрямую). В среде нет устройства/эмулятора.

## 8. Авторитетные документы

`mobile-platform/README.md` (главный, 4542 строки), `app/build.gradle.kts`, `gradle/libs.versions.toml`, `AndroidManifest.xml`. `docs/deployment.md` (боевая сборка) — не перепроверялся.

## 9. Известные проблемы / ограничения

- Android unit-тесты не запускаются в среде с кириллицей в пути (известное ограничение).
- Нет устройства/эмулятора — IME, анимации, Wear OS, реальные уведомления не проверены «глазами».
- R8 не включён; строки захардкожены в Kotlin (нет локализации).
- Нет: синхронизации истории Советчика, push-уведомлений, восстановления пароля, экспорта/импорта, instrumented-тестов.
- Выход без сети — best-effort (серверная сессия живёт до TTL).
- Ветвящееся прохождение при пропуске вопросов вне маршрута сервер считает `partial` — нужна правка backend.

## 10. Дата и объём сверки

2026-12-13. Прочитаны `README.md` (вводная, релизы v253–v289, архитектура, хранилище, шифрование, напоминания, Советчик, офлайн/синхронизация, API, сборка, тесты, ограничения), `app/build.gradle.kts`, `libs.versions.toml`, `settings.gradle.kts`, `gradle.properties`, `AndroidManifest.xml`. Структура пакетов — обходом каталога; содержимое `.kt`-файлов точечно не читалось.
