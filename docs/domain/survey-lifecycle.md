# Домен: жизненный цикл опроса

Устойчивое правило предметной области, общее для конструктора, backend и mobile.

## Путь опроса

```
создание (create.html → builder.html) → сохранение черновика → публикация
  → назначение врачу / код доступа / каталог → прохождение (mobile или на приёме)
  → ответы → завершение → аналитика / ИИ-анализ
```

## Ключевые точки

- **Хранение.** Конструктор держит опрос в `localStorage` (`healthdiary_surveys_v3`); при серверной сессии — в PostgreSQL через `/api/constructor/surveys/**`.
- **`definition` — источник истины.** `survey_template_versions.definition` хранит JSON опроса «как есть»; нормализованные таблицы (`survey_*`) — его проекции. Новые поля конструктора не требуют миграций.
- **Публикация и версии.** Публикация переводит прошлую опубликованную версию в `retired`; `fork` — черновик следующей версии; `DELETE` — мягкий архив (`is_archived`, `204`); архивный опрос не публикуется (`409`).
- **Назначение/доступ.** Врач назначает (`POST …/assign`); код доступа (`access-code`, `POST /api/surveys/redeem`); каталог (`POST /api/surveys/{templateId}/take`). Уровни доступа — `model/enums/AccessLevel` (см. `domain/access-and-roles.md`).
- **Прохождение.** Ответы — `POST /api/surveys/{id}/answers` (идемпотентно по `client_id`); завершение — `POST …/complete` (mobile v270). Статусы `statusCode`: `active`/`partial`/`completed`/`abandoned`.
- **Расписание.** `daily`/`weekly`/`monthly`/`times` (до 6 времён), `timezone Europe/Moscow`; `custom` не поддерживается (публикация → `409`).
- **Экспорт.** Один опрос → самодостаточный JSON (`format: healthdiary-survey`), см. `domain/export-json.md`.

## Инварианты

- Порядок mobile-синхронизации: событие `complete` уходит **только после** приёма сервером всех ответов прохождения.
- Опубликованная версия неизменяема (изменения — новой версией).
- Не менять формат `definition`, JSON-экспорт, схему БД без уровня C.

## Источники

`HealthDiary_Constructor/CONTEXT.md` §5–§6, паспорта `architecture/components/{constructor,backend,mobile,database}.md`, `docs/backend-api-plan.md`.
