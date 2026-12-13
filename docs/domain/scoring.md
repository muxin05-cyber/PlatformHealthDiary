# Домен: подсчёт баллов (скоринг)

Правила подсчёта баллов и интерпретации медицинских/обычных опросов.

## Где живёт

- **Движок:** `HealthDiary_Constructor/js/scoring-engine.js` — независимый расчётный модуль, экспортирует `window.HealthDiaryScoringEngine`; 42 самотеста в `tools/check-scoring.mjs`.
- **Интерфейс настройки:** `js/scoring-ui.js`.
- **Где считается:** только в браузере конструктора. Сервер и мобильное приложение результат **не считают** (см. `docs/precloud-readiness.md`).

## Возможности

- Баллы вариантов, обратное кодирование (`reverse`), коэффициенты.
- Формулы: сумма / взвешенное среднее / среднее / пользовательская (ссылки `Q1`, `Q2`, … на `question_code`).
- Субшкалы, нормировка, пороги интерпретации (`cutoffs`).
- Политики пропусков: `ignore` / `zero` / `requireAll`.
- Переменные и контрольные примеры (`scoring.variables`, `scoring.testCases`) — для «расширенного вычислителя» (`meta.instrument: calculator`).
- Функции `min`/`max`/`abs`/`round`/`clamp`.

## Инварианты и правила

- Баллы, пороги и ключи методик **не выдумывать** — только из утверждённой методики (`MEDICAL_METHODOLOGY_V118.md`, `MEDICAL_INSTRUMENTS_V141.md`).
- `enabled: false` действительно отключает расчёт.
- Вопрос с нулевыми весами исключается из подсчёта (предупреждение, не блокировка публикации).
- Отрицательный вес варианта — ошибка.
- Провал контрольного примера блокирует публикацию.

## Проверка

```powershell
node tools/check-scoring.mjs   # 42/42 самотестов (node:vm, пустой window)
```

## Источники

`HealthDiary_Constructor/CONTEXT.md` §6.5, `MEDICAL_*.md`, `tools/check-scoring.mjs`, паспорт `architecture/components/constructor.md`.
