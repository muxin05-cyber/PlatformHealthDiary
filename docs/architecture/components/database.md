# Паспорт компонента: `db/` (база данных)

Сверка: **2026-12-13**. Источник: `db/README.md`, `HealthDiary_DB_Current_State_Handoff.md`, `schema_current.sql`, `tools/verify.ps1`.

## 1. Назначение и границы

PostgreSQL-схема HealthDiary и средства её создания/обновления: SQL-миграции, снимок полной схемы, справочники,
скрипты bootstrap/seed/бэкапа и проверки.

**Границы:** `db/` отвечает только за хранилище (DDL + справочники + демо-данные), **не** за API/импортёр и не за
чтение/запись JSON. Правка поведения поверх БД — в `backend-platform`. Вне границ: API/импортёр, RLS/права (зависит
от внешнего провайдера аутентификации).

## 2. Стек

- PostgreSQL (сервер 12+, проверено на 18.4); клиент `psql` 13+ (нужен для `DROP DATABASE … WITH (FORCE)`).
- Чистые SQL-миграции: один файл = одна часть ≤ 110 строк, каждая внутри `BEGIN … COMMIT`.
- Расширения: `pgcrypto`, `plpgsql`.
- Обёртки: PowerShell 5.1 (`bootstrap.ps1`, `seed-demo.ps1`, `backup-encrypted.ps1`) и bash.

## 3. Точки входа и ключевые файлы

| Файл | Роль |
|---|---|
| `db/README.md` | главный документ: правила, таблица миграций 00–44 |
| `db/schema_current.sql` | полный снимок схемы (`pg_dump --schema-only`), источник для пустой БД |
| `db/reference_data.sql` | 16 справочников, `ON CONFLICT DO NOTHING` |
| `db/bootstrap.ps1` / `.sh` | подъём пустой БД одной командой |
| `db/seed-demo.ps1` | идемпотентный сид 5 демо-аккаунтов через API backend |
| `db/backup-encrypted.ps1` | шифрованные бэкапы (AES-256-CBC + HMAC-SHA256) |
| `db/migrations/00_preflight.sql` … `44_clinician_patient_consent.sql` + `zz_verify.sql` | 45 миграций + проверка |
| `db/tools/check-sql.py` | статическая проверка файлов миграций |

Первые 15 миграций (00–15) — историческая миграция с базовой схемы handoff; 16–44 — доработки поверх работающей базы.

## 4. Основные подсистемы

- **Схемы PostgreSQL (5):** `users`, `surveys`, `helper`, `ops` (с миграции 41), `public` (не используется).
- **Справочники:** 16 словарей (access_levels, schedule_modes, missing_policies, question_type_registry, …).
- **Слой `definition`:** `survey_template_versions.definition` хранит JSON опроса «как есть»; нормализованные таблицы — проекции; новые поля конструктора не требуют миграций.
- **Seed:** 5 демо-аккаунтов (врач + 4 пациента) через API; опросы сид не создаёт.
- **Проверка:** `00_preflight.sql` (до), `zz_verify.sql` (после), `check-sql.py` (статика), `SchemaVerifier` в backend.

## 5. Связанные компоненты

- **`backend-platform`** — единственный потребитель БД (JDBC). Интеграционные тесты пишут только в `healthdiary_test`.
- **`SchemaVerifier`** при старте проверяет ключевые объекты (19 таблиц + колонки миграций 16–41) и не пускает контекст при несоответствии.
- **Конструктор не подключён к БД напрямую** — хранит опросы в `localStorage`, перенос в PostgreSQL через backend API.

## 6. Критические инварианты и правила миграций

1. Порядок строго по номерам, каждый файл целиком (внутри `BEGIN … COMMIT`).
2. Один файл = одна часть ≤ 110 строк.
3. Миграции аддитивные; применённые не переписываются (вывод из аддитивного дизайна, прямой цитаты нет — UNVERIFIED).
4. Идемпотентность: `ADD COLUMN IF NOT EXISTS`, `ON CONFLICT DO NOTHING`.
5. Неизменяемость опубликованной версии (миграция 12).
6. После новой DDL-миграции **пересобрать `schema_current.sql`** (`pg_dump --schema-only --no-owner --no-privileges`).
7. Перед прогоном сохранить вывод `00_preflight.sql` (CHECK-определения, удаляемые частью 13).
8. Справочники не правятся руками (копия рабочей БД; пересобираются `pg_dump --data-only --inserts`).
9. Коды не переименовываются: старые значения — `is_legacy`, соответствия — `question_type_aliases`.

## 7. Команды проверки

- `python db/tools/check-sql.py` — статическая проверка миграций (структура, не семантика).
- `db/migrations/zz_verify.sql` — read-only проверка объектов (каждая строка `ok`).
- `db/bootstrap.ps1` / `.sh` — подъём и проверка пустой БД.
- Ручная проверка снимка: `createdb` + `psql -v ON_ERROR_STOP=1 -f db/schema_current.sql` + `-f db/reference_data.sql` + `dropdb`.
- Общий прогон — `tools/verify.ps1` (шаг 6: backend unitTest/integrationTest; `integrationTest` требует `healthdiary_test`).

## 8. Авторитетные документы

`db/README.md` (главный), `HealthDiary_DB_Current_State_Handoff.md` (историческая целевая схема), `db/schema_current.sql`, `db/migrations/zz_verify.sql`.

## 9. Известные проблемы / ограничения

- **Расхождение версии снимка:** заголовок `schema_current.sql` и часть README говорят «после 16–41», но файл уже содержит объекты миграции 44 — документация отстала от файла.
- Миграции 42–43 — только данные (без DDL); применяются к работающей базе отдельно.
- Миграция 22 разрушительна: `sessions.token → token_hash` удаляет все сессии; старые бэкапы содержат токены открытым текстом.
- `check-sql.py` не проверяет семантику DDL.
- Снимок/бутстрап не переносит демо-данные.
- `seed-demo.ps1` требует запущенный backend и не создаёт опросы.
- Справочник `helper.kb_file_formats` — ручная копия; после переснятия дампа возвращать вручную (иначе 415).
- `users.clinician_hidden_patients` (мигр. 30) deprecated с мигр. 31.

## 10. Дата и объём сверки

2026-12-13. Прочитаны `db/README.md` (целиком), `HealthDiary_DB_Current_State_Handoff.md` (целиком), `check-sql.py`,
заголовки/фрагменты `schema_current.sql` и `zz_verify.sql`. Тела всех 45 миграций и полный `schema_current.sql` — точечно (не целиком).
Живое состояние серверной БД (реальный `pg_dump`) не проверялось.
