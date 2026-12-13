# Backend HealthDiary — план рефакторинга

Документ фиксирует, что уже сделано в **волне 1** (без изменения поведения и
контрактов API) и что осталось на **волну 2** и дальше. Основание — аудит
backend от 2026-10-24 (`docs/audit-2026-10-24.md`, `docs/code-review-2026-10-25.md`)
и код в `backend-platform/src/main/java`.

Правило всех волн: **контракт клиента не меняется**. JSON, тексты ошибок,
HTTP-коды, формат `definition` и схема БД — фиксированы. Всё, что их меняет,
делается только в отдельном `/api/v2` и только по решению пользователя.

---

## 1. Волна 1 — сделано (текущая версия)

Цель: убрать дублирование политик доступа и разнобой, не меняя поведение.

### 1.1. `service/SurveyAccessGuard` — единая точка политик доступа

Новый компонент `src/main/java/org/backend/service/SurveyAccessGuard.java`.
Заменяет копии проверок в сервисах и контроллере:

| Метод guard | Что проверяет | Код / текст ответа |
|---|---|---|
| `requireSurveyOwner(accountId, templateId)` | владение шаблоном (конструктор, база знаний) | 404 «Опрос не найден»; 403 «У опроса нет владельца: редактирование и выдача доступны только через администратора»; 403 «Чужой опрос» |
| `requireSurveyOwnerOrNotFound(accountId, templateId, message)` | то же, но для слоя базы знаний | 404 с текстом вызывающего («Документ не найден») |
| `requireCabinetRole(accountId)` | роль кабинета (`clinician` / `survey_architect` / `admin`) | 403 «Нет доступа: у аккаунта нет роли врача» |
| `hasCabinetRole(accountId)` | то же, без исключения (для ветвлений публикации) | — |
| `requireAdmin(accountId)` | роль `admin` (права на документы KB) | 403 «Нет доступа: подтверждать права на документы может только администратор» |

Решения:

* **SQL владельца — один**: `SELECT created_by_account_id FROM
  surveys.survey_templates WHERE id = ?` живёт только в guard. Раньше такая же
  выборка была в `ConstructorSurveyService.requireOwnership`, а в
  `KbDocumentService.delete` — инлайновая JOIN-копия с другим кодом ответа.
* **`ClinicianAccess` не тронут** как публичный контракт (`requireClinician`,
  `requireAdmin`, `hasCabinetRole` остались): guard делегирует в него, чтобы
  справочник ролей `users.account_roles` по-прежнему читался в одном месте.
* **Коды не унифицированы насильно.** Чужой шаблон в конструкторе — `403`,
  в базе знаний — `404` (нельзя перебирать идентификаторы по коду ответа).
  Для этого у guard два метода; разница задокументирована в Javadoc, а не
  спрятана. Менять её — значит менять ответ клиенту, поэтому нельзя.
* `ConstructorSurveyService.requireOwnership(UUID, UUID)` оставлен публичным
  делегатом: его вызывают `KbDocumentService` и `SurveyAccessCodeService`,
  поведение и тексты прежние.

Кто переведён на guard:

| Файл | Что заменено |
|---|---|
| `service/ConstructorSurveyService` | `requireOwnership` → `guard.requireSurveyOwner`; `hasCabinetRole` (публикация + сохранение публичного) → `guard.hasCabinetRole` |
| `service/KbDocumentService` | инлайновая SQL-копия владения в `delete` → `guard.requireSurveyOwnerOrNotFound`; `requireAdmin` → `guard.requireAdmin` |
| `service/AssignmentService` | `requireClinician` в `assign` → `guard.requireCabinetRole` |
| `service/ClinicianSurveyLibraryService` | 5× `requireClinician` → `guard.requireCabinetRole` |
| `controller/ClinicianController` | 14× `requireClinician` → `guard.requireCabinetRole` |

### 1.2. `util/DateParams` — один разбор дат

Новый `src/main/java/org/backend/util/DateParams.java`; используются в
`SurveyController` и `StatisticsController` вместо двух приватных `parseDate`.

Тексты **разные и сохранены дословно** (это контракт):

* `GET /api/surveys` — `parseOptional`: `null`/пустая строка → `null`
  (подставляется «сегодня»), битая дата → 400
  «Некорректная дата from: ожидается YYYY-MM-DD»;
* `GET /api/statistics/days` — `parseRequired`: пустое значение — такой же 400,
  текст «Дата должна быть в формате YYYY-MM-DD: from».

Приводить тексты к одному нельзя: панель опросов и статистика показывают их
пользователю как есть.

### 1.3. Один namespace `@Transactional`

`MessageService`, `StatisticsService`, `SurveyService` переведены с
`jakarta.transaction.Transactional` на
`org.springframework.transaction.annotation.Transactional` (как в остальных 13
файлах). Семантика та же: `REQUIRED`, откат на `RuntimeException`, `readOnly`
по умолчанию `false`.

### 1.4. Мёртвый код удалён

`SurveyNotFoundException` и `QuestionNotFoundException` не бросались нигде
(проверено `grep` по `main` и `test`) — удалены вместе с обработчиками в
`GlobalExceptionHandler`. Формат ответа не менялся: до удаления эти ветки были
недостижимы. В волне 2 доменные исключения появятся заново, но уже как часть
единого `ApiError` (см. §2.2), а не как заготовки.

### 1.5. Тесты волны 1

* `service/SurveyAccessGuardTest` — 12 тестов: владение (свой/чужой/«ничей»/
  отсутствует), 404-семантика Kb-слоя, роли кабинета и `admin`. Тексты и коды
  закреплены строками.
* `util/DateParamsTest` — 7 тестов: оба текста ошибок, `null`/пустое значение,
  пробелы.
* Обновлены конструкторы в `AssignmentServiceTest` и
  `ConstructorSurveyServiceTest` (guard — настоящий, `JdbcTemplate` — mock).

Результат: `compileJava` — успешно; `unitTest` — **342/342** (было 323);
`integrationTest` — **2/2** (`healthdiary_test`).

### 1.6. Волна 2a — сделано

* `exception/ApiErrors` — фабрики `notFound/forbidden/conflict/badRequest/unauthorized/gone/…`, возвращают прежний `ResponseStatusException` (тип не менялся, тесты на тип/тексты зелёные), плюс константы самых частых текстов. Заменено 140 конструкций в 19 файлах; `new ResponseStatusException` вне `ApiErrors`/`GlobalExceptionHandler` — 0. Тексты не менялись (сверено мультимножеством литералов).
* `SurveyAccessGuard.requireSameAccount` — 6 копий «Чужой аккаунт» в `SurveyController`, `StatisticsController`, `ProfileController`, `MessageController`, `AuthController` заменены; `null` по-прежнему означает «проверять нечего».
* `ClinicianController` — `requireCabinetRole` перед сервисом у `surveys/search`, `surveys/redeem-code`, `favorites` (GET/POST/DELETE); повторная проверка в сервисе оставлена как defense in depth.
* `SurveyAccessGuard.requireDocumentOwnerOrNotFound` — один JOIN вместо четырёх запросов в `KbDocumentService.delete`; 404 «Документ не найден» и «файл после коммита» сохранены.
* Тесты: `unitTest` **356/356** (+14), `integrationTest` 2/2, живой смоук 11/11. Новые `ClinicianControllerRoleTest` (6), `SurveyAccessGuardTest` (+4).

Осталось на 2b/2c: `ApiError`-record и доменные исключения (тип не меняли),
`SurveyCardRepository`/`v_survey_card` (§2.1), характеризационные IT на SQL,
`AccountDeletionRepository`, blind index, N+1, пагинация v2, `If-Match` врача.

### 1.7. Волна 2b — сделано (§2.1 закрыт)

* Миграция `27_survey_card.sql` — идемпотентная вьюха `surveys.v_survey_card`:
  одна строка на шаблон, последняя published-версия по `version_number DESC`,
  `count(*)` вопросов версии, `respondent_code`, `is_archived`. Таблиц не
  трогает; добавлена в `schema_current.sql` и `zz_verify.sql`.
* `repository/SurveyCardRepository` + record `SurveyCard`: весь SQL карточки
  (поиск/каталог/доступность врачу/флаги taken и favorite) в одном месте.
* Переведены `AssignmentService`, `PatientSurveyService`,
  `ClinicianSurveyLibraryService`, `ClinicianService.publishedSurveys`/
  `startForPatient`, `SurveyAccessCodeService.requireClosedPublished`.
  Остались запросы с другой семантикой: `SurveyInstanceGenerator`
  (pinned-версия), `ConstructorSurveyService` (draft-first),
  `KbDocumentService.currentVersionId` (версия на момент загрузки).
* Характеризационный `SurveyCardRepositoryIT` (11 тестов) сравнивает результат
  с дословно вставленными прежними SQL поле-в-поле и по порядку; в нём же
  зафиксированы найденные расхождения копий (архив в `mine`, доступность врача
  в SQL vs Java, поиск по `category_label`, а не по коду категории).
* Проверки: `unitTest` 356/356, `integrationTest` **13/13**, `check-sql.py` 0,
  снимок схемы поднимается на пустой БД. Живой смоук «HEAD ↔ новый код» на
  одних данных: 11 эндпоинтов ответили байт-в-байт одинаково.
* Риск: миграцию 27 нужно применять до выката — `SchemaVerifier` вьюху не
  проверяет (зона «не трогать»).

### 1.8. Волна 2c — сделано (§2.4 и §2.5 закрыты)

* **N+1 в `SurveyService.getSurveys` убран**: вместо `1 + N×(вопросы + варианты +
  шаблон/версия + расписание)` — 4 запроса на весь список (прохождения,
  вопросы по `IN`, варианты по `IN`, расписания по `IN`) и сборка из `Map`.
  Добавлены `findAllByInstanceIds`/`findAllByTemplateQuestionIds` и
  `@EntityGraph` на списке прохождений. Порядок (`startedAt`, `order_number`),
  `date` в зоне расписания, `surveyType`, пустые списки и фильтр диапазона
  сохранены.
* **`repository/AccountDeletionRepository`**: весь SQL удаления аккаунта собран
  в одном месте с прежним порядком операторов (`archiveSharedTemplates`,
  `deleteInstances`, `deletePatientRecords`, `deleteTemplateInstances`,
  `deleteScoring`, `deleteSurveys`, `deleteAuth`); `AuthService` сокращён
  796 → 501 строк, логи и коды ответа дословно прежние, файлы медиа удаляются
  после коммита.
* Тесты: `SurveyListIT` (7) — сравнение с дословно скопированной прежней
  реализацией через `usingRecursiveComparison`, включая ночное 00:30 MSK и
  `Asia/Novosibirsk`; `AccountDeletionIT` — 204 и нули по 22 таблицам, файл
  удалён, вход 401. `unitTest` 356/356, `integrationTest` **21/21**.
* Живой смоук: `register 201 → take 200 → GET /api/surveys 200 → answers 200
  (1/3, идемпотентно) → delete 204`; снимок JSON `GET /api/surveys` и
  `GET /api/surveys/{id}` до/после — байт-в-байт.

Что осталось из волны 2 (2d): `ApiError`-record и доменные исключения вместо
`ResponseStatusException` (смена типа исключений), пагинация — только через
`/api/v2` (ломает контракт), blind index для поиска по имени (миграция),
`If-Match` профиля врача (ломает контракт клиента), распил
`ConstructorSurveyService` на чтение/запись/публикацию/медиа/валидацию.

### 1.9. Волна 2d — сделано (без ломающих контракт пунктов)

* **Распил `ConstructorSurveyService`** 1506 → 456 строк: `SurveyDefinitionCodec`
  (JSONB definition), `SurveyPayloadValidator` (лимиты payload),
  `SurveyMediaService` (картинки: magic, 1 МБ, дедуп, файл), 
  `SurveyProjectionWriter` (проекции), `SurveyDraftVersionStore` (SQL версий),
  `SurveyPublicationService` (publish/archive/fork/copy). Публичные методы
  фасада и контроллер не менялись; `accessLevelForSave` переехал в
  `SurveyAccessGuard`. Тесты: `unitTest` 397/397, IT 21/21, смоук 60 проверок.
* **Blind index имени** (миграция 28): `users.users.name_hash`/`surname_hash`
  (HMAC-SHA256 тем же ключом, что `email_hash`), частичные индексы, Java-раннер
  `PatientNameHashRunner` для backfill, запись при регистрации и сохранении
  профиля. Поиск в `ClinicianService` умеет точный путь по индексу, но
  **по умолчанию выключен** (`app.search.name-hash-enabled=false`): HMAC не
  хранит подстроки, и включение меняет UX («Анн» перестаёт находить «Анна»).
  Пока выключен, поведение прежнее, а хэши только пишутся — индекс готов к
  включению. Префиксный поиск — отдельная задача (триграммы/хэши префиксов).
  Тесты: `unitTest` **419/419**, IT **28/28** (7 новых в
  `ClinicianPatientSearchIT`, включая сравнение с прежней логикой и
  задокументированное ограничение точного поиска).

### 1.10. Типизированные ошибки (§2.2) — сделано

* `exception/ApiError` — `record (HttpStatus status, String code, String message)`;
  `exception/ApiException` — `RuntimeException` с `error()/status()/message()`.
* `ApiErrors` (15 фабрик) возвращает `ApiException`; тексты и коды не менялись
  (в диффе main ни один литерал сообщения не изменён).
* `GlobalExceptionHandler` получил ветку `ApiException` → тот же
  `{"error": "…"}` и прежний `defaultText`; ветка `ResponseStatusException`
  оставлена как страховка для framework-путей.
* `new ResponseStatusException` в `src/main/java` — **0**; 148 сайтов фабрик
  (133 `throw`, 10 `orElseThrow`, 5 `return`). Типозависимые места адаптированы
  (`ClinicianService.loadProfile`, 2× `instanceof` в `KbExtractionService`).
* 18 тестовых файлов переведены на `ApiException`; `GlobalExceptionHandlerTest`
  переписан, добавлены тесты на фабрику, `code` и отсутствие SQL в 500.
* Проверки: `unitTest` **422/422**, `integrationTest` **28/28**, живой смоук:
  404 «Опрос не найден», 403 «Чужой опрос», 403 «нет роли врача», 400
  «Некорректный JSON», 409 «Нет черновика для публикации» — коды и тела прежние.

Что осознанно **не** вошло в волну 1: вынос проверки «свой аккаунт»
(`userId`/`accountId` из токена) — 5 копий в `SurveyController`,
`StatisticsController`, `ProfileController`, `MessageController`,
`AuthController` (×2). Это следующая дешёвая правка того же guard
(`requireSameAccount`), но она трогает конструкторы контроллеров и их тесты;
оставлена на волну 2, чтобы волна 1 осталась минимальной.

---

## 2. Волна 2 — что осталось

Приоритет сверху вниз. Каждый пункт — отдельный PR, с характеризационными
тестами **до** правки.

### 2.1. `SurveyCardRepository` + SQL-вью с латералом вместо копий

Сейчас запрос «шаблон + последняя published-версия + число вопросов +
доступность» скопирован ~20 раз по сервисам (`AssignmentService`,
`ClinicianService`, `ClinicianSurveyLibraryService`, `ConstructorSurveyService`,
`PatientSurveyService`, `SurveyAccessCodeService`, `SurveyInstanceGenerator`) —
то в виде `JOIN LATERAL`, то подзапросом. Копии расходятся: где-то версия
берётся по `status='published'`, где-то по `published_at`, где-то не
фильтруется архив.

План:

1. Вьюха `surveys.v_survey_card` (миграция, не ломает таблицы): одна строка на
   шаблон — `template_id, public_id, title, description, category, access_level,
   created_by_account_id, is_archived, version_id, version_number,
   respondent_code, questions_count`.
2. `repository/SurveyCardRepository` (JdbcTemplate) с типизированным `Record` и
   методами `findById`, `findAvailableFor(accountId)`, `findCatalog(...)`.
3. Сервисы читают карточку из репозитория; SQL уходит из сервисов.
4. Характеризационные IT на каждую вьюху: те же строки/поля/порядок, что у
   текущих запросов.

### 2.2. `ApiError` и доменные исключения вместо ~150 `ResponseStatusException`

`new ResponseStatusException(...)` встречается ~150 раз; часть — в
`Optional.orElseThrow`, часть — в статических методах. Следствие: HTTP-код
зашит в сервисы, а текст ответа нельзя переиспользовать.

План:

1. `exception/ApiError` — неизменяемая запись `{status, code, message,
   details}`; `GlobalExceptionHandler` формирует `{"error": ...}` из неё.
   **Внешний JSON не меняется**: сейчас отдаётся `{"error":"текст"}` — это
   контракт, менять его формат можно только в v2.
2. Доменные исключения (`SurveyNotFound`, `SurveyAccessDenied`,
   `CodeInvalid`, `TemplateArchived`, …) наследуют `ApiError`-исключение с
   сохранённым кодом/текстом.
3. Замена идёт по файлу за файлом, с тестами: сначала `GlobalExceptionHandler`
   и один сервис, затем остальные. Ни один текст не меняется.
4. Критерий готовности: `grep -c ResponseStatusException` = 0 вне
   `GlobalExceptionHandler`, все 300+ тестов зелёные, живой смоук повторён.

### 2.3. Пагинация списков — только с `/api/v2`

`GET /api/clinician/patients`, `/api/surveys`, `/api/kb/documents`,
`/api/statistics/*` отдают массив целиком. Для дипломного объёма это
приемлемо, для роста — нет.

**Внимание: это ломает контракт.** Массив → `{"items":[…],"next":…}` меняет
клиент. Поэтому:

* сначала v2-эндпоинты с `limit/offset` (или keyset), v1 отвечает как раньше;
* клиент переключается на v2 по флагу сборки;
* только после этого v1 уходит в deprecated.

До этого никакой пагинации в v1: ограничители `LIMIT` в существующих
запросах (`RESULT_LIMIT`, `MAX_SEARCH_RESULTS`) уже не дают выдать бесконечность.

### 2.4. N+1 в `SurveyService.getSurveys`

`getSurveys` на каждое прохождение делает:
`surveyInstanceQuestionRepository.findByInstanceIdOrderByOrderNumber` +
`readAssignmentSchedule` (JDBC) + чтение вопроса. Для 31-дневного окна это
десятки запросов.

План: один запрос прохождений + один запрос вопросов по `IN (instanceIds)` +
один запрос расписаний по `IN (assignmentIds)`, сборка в Map. Характеризационный
тест: тот же набор DTO, тот же порядок (`startedAt`), те же `date`/`surveyType`
на ночных прохождениях и в зоне расписания.

### 2.5. `AccountDeletionRepository`

`AuthService.deleteAccount` + `deletePatientData` — ~600 строк ручных `DELETE`
по 20+ таблицам в правильном порядке (плюс каскады БД). Ошибка в порядке — 500
на удалении аккаунта.

План: `repository/AccountDeletionRepository` с методами `deleteScoring(account)`,
`deleteInstances(account)`, `deleteSurveys(account)`, `deleteAuth(account)`;
порядок зафиксирован в одном месте и покрыт IT: «удалить аккаунт с опросом,
прохождением, заметкой, документом KB, LLM-историей → 204, строк не осталось».
Проверять счётчики по таблицам до/после.

### 2.6. Blind index для поиска по имени врача

`ClinicianService.listPatients` выгружает всех пациентов и фильтрует
**расшифрованные** имя/почту в памяти (AES-GCM в `CryptoService`). Работает, но
не масштабируется и не ищет по префиксу в БД.

План: blind index как у `email_hash` (HMAC-SHA256 от нормализованного значения,
ключ `app.crypto.email-hash-key` или отдельный `app.crypto.name-hash-key`):

1. Колонки `users.users.name_hash`, `surname_hash` (миграция + backfill).
2. Поддержка в `AuthService.register`/`ProfileService` при записи.
3. Поиск: точный по хэшу, префиксный — по хэшу с особым суффиксом/через
   триграммы (обсудить; HMAC не сохраняет префиксы). Минимум — точный поиск
   по имени высвобождает память и убирает расшифровку всех строк.
4. Не ломать: текущий поиск остаётся fallback'ом, пока индекс не заполнен.

### 2.7. Профиль врача: `If-Match`

`ClinicianProfileService.putProfile` использует `updatedAt` как epoch millis и
не защищён от перезаписи: два устройства врача перетирают правки друг друга.
`ProfileService` (пациентский) уже умеет `If-Match`/428
(`InvalidProfileVersionException`).

План: перенести ту же схему на `/api/clinician/profile` — `If-Match:
"<epochMillis>"`, при отсутствии заголовка — 428, при несовпадении — 409,
`InvalidProfileVersionException` — 400. Это **изменение контракта** (новый
обязательный заголовок), поэтому: включать только вместе с обновлённым
клиентом и/или флагом совместимости, иначе кабинет начнёт отдавать 428.

### 2.8. Прочее (мелкое, но заметное)

* `requireSameAccount` в guard — 5 копий «Чужой аккаунт» в контроллерах
  (см. §1.5).
* Репозитории пустые: 166 вызовов `JdbcTemplate` живут в сервисах. Вводить
  репозитории по одной доменной области (§2.1, §2.5), а не «всё сразу».
* `ConstructorSurveyService` — 1500 строк; распилить на
  «чтение/запись черновика», «публикация», «медиа», «валидация payload».
* `KbDocumentService.delete` — после волны 1 делает 2 запроса на документ
  (поиск + владелец) вместо одного JOIN; вернуть один JOIN можно внутри
  `SurveyAccessGuard`/репозитория, когда появится §2.1.

---

## 3. Scoring: декораторы (как добавлять правила начисления баллов)

Сейчас баллы в бэкенд **не проецируются**: `ConstructorSurveyService` пишет
`definition` целиком, а таблицы `surveys.survey_scoring_profiles`,
`survey_score_scales`, `survey_score_cutoffs`, `survey_question_scoring`,
`survey_instance_score_runs`, `survey_instance_score_values` — целевая схема
(см. `db/schema_current.sql`). Ниже — как включить подсчёт, не ломая формат
`definition`.

### 3.1. Границы ответственности

* **Конструктор** — единственный, кто понимает формулу. Он готовит из неё
  **AST** (массив узлов `{op, args, ref}`) и валидирует её у себя; на сервер
  уходит уже AST. Сервер **не парсит и не eval'ит** формулу: `eval`, скриптовые
  движки и «выражение строкой» в `definition` не используются.
* **Сервер** — применяет детерминированные правила к ответам: без сети, без
  LLM, без изменения входных данных.
* **Клинические пороги/интерпретации** — не в этой волне. Коды и тексты
  уровней задаёт методика (конструктор/администратор), сервер их только
  переносит; выдуманных баллов и порогов в коде нет.

### 3.2. Неизменяемый вход и выход

```java
public record ScoreInput(
        UUID instanceId,
        UUID templateVersionId,
        Map<UUID, AnswerValue> answers,   // по questionId, уже нормализованные
        ScoringConfig config              // projection definition.scoring
) {}

public record ScoreResult(
        List<ScaleValue> scales,          // по строке на шкалу
        String engineVersion,
        String inputDigest                // sha256 канонического входа
) {}

public record ScaleValue(
        String scaleCode,
        BigDecimal value,
        String interpretationCode,        // из cutoffs этой методики
        Map<String, Object> snapshot      // что именно применили
) {}
```

`ScoreInput` и `ScoreResult` — `record` без сеттеров: правило не может
«подправить» вход соседа. Вход канонизируется (порядок ключей, точность
`BigDecimal`) — от этого считается `input_digest`, он же идемпотентность:
повторный расчёт по тому же входу даёт тот же `input_digest`.

### 3.3. Цепочка `ScoreRule.apply`

```java
public interface ScoreRule {
    String code();                       // "reverse", "weighted", "post.normalize", …
    ScoreDraft apply(ScoreInput in, ScoreDraft draft);
}
```

* `ScoreDraft` — промежуточный изменяемый-ish результат, но каждая ступень
  возвращает **новый** экземпляр: `apply` не мутирует вход.
* Порядок задаётся явной конфигурацией (не порядком в `List.of(...)`), потому
  что он часть методики: `enabled rules` и их `order` лежат в
  `definition.scoring.rules`.
* Базовые правила: `weights`, `reverse`, `aggregate` (sum/mean/weighted),
  `normalize`. Кастомные — `post.*` (§3.4).
* Расширение = новый класс + строка конфигурации. `ScoreEngine` собирает
  цепочку по коду правила из `definition`, неизвестный код — ошибка
  валидации на publish, а не 500 при прохождении.

### 3.4. Конфигурация: `definition.scoring.postRules` → `config_jsonb`

В `definition` (часть JSON, формат которого **не меняется** структурно — новые
ключи опциональны и игнорируются старыми сборками):

```jsonc
"scoring": {
  "enabled": true,
  "rules": [ { "code": "weights", "order": 10 }, { "code": "reverse", "order": 20 } ],
  "postRules": [                       // ← правила «после агрегации»
    { "code": "post.cap", "order": 100, "params": { "max": 100 } },
    { "code": "post.formula", "order": 110,
      "ast": { "op": "add", "args": [ {"ref": "scale.total"}, {"const": 5} ] } }
  ]
}
```

Проекция при публикации (в `ConstructorSurveyService.publish`, рядом с
проекциями вопросов и вариантов):

* `survey_scoring_profiles(config_jsonb)` ← `scoring` целиком:
  `enabled, missing_policy, rules, postRules`;
* `survey_score_scales` ← `scales` (код, тип, агрегация, `formula_jsonb` = AST);
* `survey_score_cutoffs` ← `levels` (коды/подписи, `lower_bound`/`upper_bound`,
  `severity_code` — ровно как в методике, не придумываем);
* `survey_question_scoring` / `survey_option_scores` ← веса и reverse.

`postRules` — это то, что нельзя выразить колонками: их читает
`ScoreEngine` из `config_jsonb`, а не из `definition` в момент прохождения.
Так прохождение не зависит от правок конструктора после публикации (версия
опубликована и неизменяема).

### 3.5. Валидация при публикации — тот же `{level, code, message}`

Валидатор (`ScoringValidator`) возвращает список
`{level: "error"|"warning", code, message}` — тот же формат, что уже отдаёт
конструктор, поэтому коды, которые увидит автор на publish, совпадают с
подсказками конструктора. `publish` вызывает валидатор **до** смены статусов:

* ошибки → 400/409 с существующим форматом `{"error": …}` и списком issues
  (формат ответа v1 не меняем: расширение — только в v2);
* предупреждения не блокируют публикацию, пишутся в лог и в ответ;
* публикация без `scoring.enabled` — легальна: подсчёт не включается.

### 3.6. Один `score_run` и строки по шкалам

Расчёт — одна транзакция и одна запись в `surveys.survey_instance_score_runs`
(`instance_id`, `scoring_profile_id`, `template_version_id`, `engine_version`,
`input_digest`, `status queued→completed|failed`, `started_at/completed_at`,
`error_jsonb` при падении). Результат — по строке на шкалу в
`survey_instance_score_values` (`score_run_id`, `score_scale_id`,
`numeric_value`, `interpretation_code`, `interpretation_snapshot`).

Правила:

* повторный расчёт с тем же `input_digest` не создаёт второй run — возвращают
  существующий (идемпотентность);
* `engine_version` — версия цепочки; при её смене старые run'ы остаются
  историей, пересчёт не «затирает» их;
* `interpretation_snapshot` хранит, какие cutoffs применили: через год
  результат можно объяснить, даже если профиль уже изменили;
* при ошибке правила — `status='failed'` + `error_jsonb`, наружу 500 с общим
  текстом (никаких SQL и стеков).

### 3.7. Порядок включения (предлагаемый)

1. `ScoringConfig` + проекция `definition.scoring` в таблицы (без расчёта) —
   publish не меняет ответ клиенту, добавляются только строки.
2. `ScoreEngine` + `weights/reverse/aggregate` + один run на завершённое
   прохождение; тест: детерминизм, идемпотентность, `input_digest`.
3. `post.*`-правила и `postRules` из `config_jsonb`.
4. Валидатор на publish с тем же `{level, code, message}`.
5. Только после этого — отображение результатов в кабинете/статистике
   (отдельный контракт, при необходимости v2).

---

## 4. Проверка после каждой волны

```powershell
$env:GRADLE_USER_HOME='C:\guser'; $env:TEMP='C:\gtmp'; $env:TMP='C:\gtmp'
$env:JAVA_HOME='C:\Users\Паша\.jdks\corretto-23.0.2'
cd backend-platform
.\gradlew.bat compileJava --no-daemon
.\gradlew.bat unitTest --no-daemon        # сейчас 342, падение ниже — регресс
.\gradlew.bat integrationTest --no-daemon # 2/2 на healthdiary_test
```

Живой смоук — на пустой `DB` или на `healthdiary_test` (данные удалять за
собой): 403 на чужой шаблон, 404 у `GET /api/kb/documents/{id}` для чужого
документа, 403 без роли кабинета на `/api/clinician/**`, публикация и архив
своего опроса.

Характеризационные IT на SQL-правки обязательны: юнит-тесты мокают
`JdbcTemplate`, поэтому правила, живущие в SQL, ими не защищены. Правка без
такого теста — не сделана.

## 5. Жёсткие ограничения

* Не менять API/JSON, тексты ошибок, коды ответов (кроме осознанно
  задокументированных исключений), схему БД и формат `definition`.
* Не трогать `CryptoService`, `TokenHasher`, `PasswordHasher`, `ApiAuthFilter`,
  `TokenService`, `RateLimitFilter`, `SchemaVerifier`, `ScheduleTime` и
  поведение rate limit — по аудиту это зона «не трогать».
* Медицинские пороги, баллы и интерпретации не выдумывать: только из методики,
  которую вводит конструктор/администратор.
