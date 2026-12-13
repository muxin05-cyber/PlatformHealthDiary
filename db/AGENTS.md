# db — локальные правила

Компонент: PostgreSQL-схема и миграции. Паспорт: `docs/architecture/components/database.md`.

## Правила миграций

- Порядок строго по номерам, каждый файл целиком (`BEGIN…COMMIT`), одна часть ≤ 110 строк.
- Аддитивные; применённые не переписывать; идемпотентность (`IF NOT EXISTS`, `ON CONFLICT DO NOTHING`).
- После новой DDL-миграции **пересобрать `schema_current.sql`** (`pg_dump --schema-only --no-owner --no-privileges`).
- Справочники не править руками; коды не переименовывать (`is_legacy` + `question_type_aliases`).

## Проверка

```powershell
python db/tools/check-sql.py
db/bootstrap.ps1   # подъём и проверка пустой БД — НЕ на рабочей/пользовательской базе
```

## Главные документы

`README.md` (главный), `HealthDiary_DB_Current_State_Handoff.md` (историческая целевая схема).
