# Реестр компонентов

Дата проверки: **2026-12-13**.

| Компонент | Каталог | Стек | Паспорт | Локальные правила | Проверка |
|---|---|---|---|---|---|
| Конструктор | `HealthDiary_Constructor/` | HTML/CSS/JS SPA без сборщика | `docs/architecture/components/constructor.md` | `HealthDiary_Constructor/AGENTS.md` | `check-project`, `check-scoring`, `browser-check` |
| Backend | `backend-platform/` | Spring Boot 3.3 / Java 23 / PostgreSQL | `docs/architecture/components/backend.md` | `backend-platform/AGENTS.md` | `gradlew unitTest`/`integrationTest` |
| Mobile | `mobile-platform/` | Kotlin / Jetpack Compose | `docs/architecture/components/mobile.md` | `mobile-platform/AGENTS.md` | `gradlew assembleDebug`/`testDebugUnitTest` |
| БД | `db/` | PostgreSQL, SQL-миграции | `docs/architecture/components/database.md` | `db/AGENTS.md` | `check-sql.py`, `bootstrap.ps1` |
