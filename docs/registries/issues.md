# Реестр проблем (подтверждённые дефекты и техдолг)

Правило: сюда вносятся только **подтверждённые актуальные** проблемы (с источником/воспроизведением), а не механический перенос всех старых аудитов. Старые аудиты удалены при миграции 2026-12-13.

Статусы: `OPEN` / `CONFIRMED` / `IN_PROGRESS` / `RESOLVED` / `WONTFIX`.

## Открытые (на 2026-12-13)

| ID | Компонент | Описание | Источник | Приоритет |
|---|---|---|---|---|
| HD-001 | db | Заголовок `schema_current.sql` и часть README говорят «после 16–41», но файл уже содержит миграцию 44 | `docs/architecture/components/database.md` §9 | низкий (док) |
| HD-002 | mobile | Расхождение дефолтного release-домена API: README (`api.healthdiary.ru`) vs `app/build.gradle.kts` (`survey-hub.ru`) | `docs/architecture/components/mobile.md` §2/§9 | средний |
| HD-003 | backend | `GET /api/media/{id}` без авторизации (UUID — единственная защита; аудит F-40) | `docs/architecture/components/backend.md` §9 | средний |
| HD-004 | backend | Rate limit в памяти процесса (рестарт сбрасывает) | `docs/architecture/components/backend.md` §9 | низкий |
| HD-005 | backend/mobile | Ветвящееся прохождение с пропуском вопросов вне маршрута сервер считает `partial` | `docs/architecture/components/mobile.md` §9 | средний |
| HD-006 | backend | `TODO(api-v2)`: ключ идемпотентности не проверяется; сервер пишет только `answer_kind='text'` | `docs/architecture/components/backend.md` §9 | средний |
| HD-007 | mobile | Нет: синхронизации истории Советчика, push, восстановления пароля, экспорта/импорта, instrumented-тестов | `docs/architecture/components/mobile.md` §9 | низкий |

Дата: 2026-12-13.
