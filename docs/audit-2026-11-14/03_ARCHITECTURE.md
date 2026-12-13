# 03 — Архитектура

Находки: `HD-ARCH-001…006` в `DEFECTS.md`. Здесь — карта, по которой их видно целиком.

## 1. Главная ловушка проекта: порядок `<script>` как неявный механизм сборки

Скрипты — классические `<script defer>`, модулей нет, поэтому «какая функция выполняется»
определяется позицией файла на странице. Полная карта страниц — `01_INVENTORY.md §2`,
закреплена в `PAGES` (`tools/check-project.mjs`).

Последствия, подтверждённые кодом:

* `builder.html` грузит 24 модуля, `index.html` — 20, `dashboard.html` — 22. Один и тот же
  файл на разных страницах окружён разными «соседями», поэтому поведение одной функции
  может отличаться между страницами.
* До v254 проверялись только 18 канонических модулей; «хвостовые» и `admin.html` — нет.

## 2. Карта переопределений: 32 имени, определённых 2–3 раза

Получено извлечением `^\s*(async )?function <name>` по всем `js/*.js` и группировкой по имени.
В скобках — победитель (последний по порядку на страницах, где встречается).

| Имя | Файлов | Где определено |
|---|---|---|
| `autoLayout` | 3 | app-auth-and-roles, app-builder-core, app-creation-options-profile (→ последний) |
| `makeSequential` | 3 | app-auth-and-roles, app-builder-core, app-creation-options-profile (→ app-auth-and-roles) |
| `renderDashboard` | 3 | app-analytics-and-platform, app-creation-options-profile, app-state-dashboard |
| `addOption`, `addQuestion`, `applyZoom`, `closePreview`, `fitCanvas`, `preview`, `selectCategoryChip`, `selectTypeChip`, `setType`, `toggleGrid` | 2 | app-builder-core ↔ app-creation-options-profile |
| `deleteRule`, `finishConnection`, `updateOption` | 2 | app-builder-core ↔ app-creation-flow |
| `setRule`, `setRuleTarget`, `renderNodes` | 2 | app-analytics-and-platform ↔ app-builder-core |
| `surveyCard`, `toggleSurveyStatus` | 2 | app-analytics-and-platform ↔ app-state-dashboard |
| `nodeEl`, `stagePoint` | 2 | builder-connection-routing ↔ builder-form-polish |
| `effectiveEdges`, `optionCount` | 2 | builder-section-frame ↔ (connection-routing / connection-geometry) |
| `freePosition`, `rectOverlap`, `sectionRect` | 2 | builder-interaction-polish ↔ builder-section-frame |
| `overlaps` | 2 | builder-interaction-polish ↔ builder-section-connection-geometry |
| `N` | 2 | builder-question-media-preview ↔ builder-section-frame |
| `typeLabel` | 2 | app-builder-core ↔ builder-medical-methodology |
| `loadSurveys` | 2 | storage.js (объект `HDStorageV120.loadSurveys`) ↔ app-state-dashboard (глобальная функция) |

Проверено отдельно: `HDStorageV120.loadSurveys` — свойство объекта, а глобальная
`loadSurveys()` в `app-state-dashboard.js` — самостоятельная функция; совпадение имён
не конфликт, но и подсказки читателю не даёт.

## 3. Цена типового изменения (по факту)

| Изменение | Сколько мест | Уверенность |
|---|---|---|
| Новый тип вопроса (клиент) | 8+ файлов JS: литералы типа встречаются в `builder-medical-methodology.js` (45), `app-auth-and-roles.js` (39), `scoring-engine.js` (38), `app-builder-core.js` (23), `app-creation-options-profile.js` (13), `admin-docs.js` (11), `builder-question-settings.js` (11), `builder-section-frame.js` (9) | code |
| Новый тип вопроса (сервер) | тип хранится строкой (`getQuestionTypeSnapshot`), поэтому валидатор + генератор + DTO; `enum QuestionType` не участвует (HD-ARCH-006) | code |
| Новый тип вопроса (Android) | `QuestionInput.kt` (4 ветки) + модель | code |
| Новое поле профиля | `ProfileDto` (бэкенд) + `ProfileService` + `ProfileScreen.kt` + `ProfileRepository.kt` + версии профиля (`ProfileVersion`) | code |
| Правка «очевидной» функции | сначала определить победителя из таблицы §2 — иначе правка не применится | confirmed |

## 4. Двойные источники правды (что проверить при любой правке)

| Что | Где живёт | Статус |
|---|---|---|
| Расчёт баллов | `js/scoring-engine.js` (v141, 42 теста) и `backend/.../SurveyQuestionScore.java` | не сверены между собой (HD-LOG-002) |
| `window.calculateScoring104` | `scoring-engine.js:624` (мёртвая) и `builder-branching-scoring.js:126` (рабочая) | HD-ARCH-003 |
| База API | `HD_API_BASE` (`app-auth-and-roles.js`) и `HD_ADM_API_BASE` (`admin-server.js`), общий ключ `hd_api_base` | HD-ARCH-004 |
| «Сегодня» | `ScheduleTime.today()` в контроллере, `now()` в SQL | HD-LOG-004 |
| Уровни доступа | реестр БД (2 действующих + 6 legacy), `HD_ACCESS_LEVELS`, `enum AccessLevel` | нормализовано в v176/v177; расхождений в коде не нашёл |
| Роли | `users.account_roles`, `AccessLevel`, `SpecialistRole`, `ClinicianAccess.require*` | три набора, но сведены через `requireCabinetRole` |

## 5. Слои: что соблюдено, что нет

**Бэкенд.** `controller → service → repository → model/dto` соблюдается в большинстве
контроллеров: контроллер делает роль-проверку и вызов сервиса, SQL — в сервисах
(`ClinicianService`, `AssignmentService`) и репозиториях. Исключения по стилю:
сервисы с `JdbcTemplate` содержат длинные SQL прямо в себе (`ClinicianService.patientDetail`
— 50 строк SQL внутри метода), что смешивает слой запросов и слой правил.

**Фронтенд.** Слоёв нет по конструкции (нет модулей): UI-рендер, доступ к `localStorage`
и HTTP живут в одних файлах. Это осознанное решение проекта, а не дефект; дефекты —
точечные: нет API-клиента (HD-PAT-001), дублирование базы адреса (HD-ARCH-004).

**Мобильный.** Слои `core / data / feature` соблюдены; `ViewModel` держит состояние,
Compose — только разметка (проверено по `SurveySessionViewModel`, `HomeViewModel`).

## 6. Мёртвый и полумёртвый код (только список, удаление не выполнялось)

* `enum QuestionType` — не используется (HD-ARCH-006).
* `window.calculateScoring104` из `scoring-engine.js:624` — перекрыт (HD-ARCH-003).
* Ранние редакции 32 функций (§2) — недостижимы на тех страницах, где подключён победитель.
* `js/builder-preview-fixes.js` — 55 строк без описания, зачем (HD-ARCH-005).
* `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml` — заводские шаблоны,
  ни на что не влияют (HD-SEC-006).
* `backend-platform/model_fp32.onnx.data` — 2,2 ГБ вне git (HD-DEP-003).

## 7. Что осталось непроверенным

* Поведение страниц в браузере (нет браузера в контуре): не утверждаю, что какая-либо
  из 32 перекрытых функций «работает правильно» — только то, какая редакция исполняется.
* Компиляция и тесты бэкенда/Android (нет JDK/SDK).
