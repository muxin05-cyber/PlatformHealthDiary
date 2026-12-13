# Аудит адаптивного опроса — пункты 8–10

Задача: поле «Балл» у вариантов ответа, читаемый шрифт в конструкторе и дизайн
настроек адаптивного опроса (модалка «Повторные прохождения» и блок порога в
правой панели конструктора).

Все проверки выполнены на локальной статике
(`node tools/serve-constructor.mjs`, `http://127.0.0.1:8765`) в headless Chrome
через `tools/audit-adaptive-ui.mjs`. Backend не нужен: страница конструктора
получает черновик из `localStorage` (формат
`currentSurveyId/surveyMeta/questions/sections/rules`).

Воспроизведение:

```powershell
node tools/serve-constructor.mjs
node tools/audit-adaptive-ui.mjs fonts      # элементы конструктора с font-size < 12px
node tools/audit-adaptive-ui.mjs dialogs    # диалоги конструктора, включая скрытые вкладки
node tools/audit-adaptive-ui.mjs overflow   # переполнения панелей после подъёма шрифтов
node tools/audit-adaptive-ui.mjs behavior   # сценарии поля «Балл»
node tools/audit-adaptive-ui.mjs shots after
```

## Скриншоты

### «Повторные прохождения» (create.html), адаптивный режим

| Состояние | 1280 light | 1280 dark | 390 light | 390 dark |
|---|---|---|---|---|
| до | [before/…1280-light](before/create-repeat-adaptive-1280-light.png) | [before/…1280-dark](before/create-repeat-adaptive-1280-dark.png) | [before/…390-light](before/create-repeat-adaptive-390-light.png) | [before/…390-dark](before/create-repeat-adaptive-390-dark.png) |
| после | [after/…1280-light](after/create-repeat-adaptive-1280-light.png) | [after/…1280-dark](after/create-repeat-adaptive-1280-dark.png) | [after/…390-light](after/create-repeat-adaptive-390-light.png) | [after/…390-dark](after/create-repeat-adaptive-390-dark.png) |

### Блок «Балл» + порог в правой панели конструктора

| Состояние | 1280 light | 1280 dark | 390 light | 390 dark |
|---|---|---|---|---|
| до (панель, верх) | [before/…1280-light](before/builder-panel-1280-light.png) | [before/…1280-dark](before/builder-panel-1280-dark.png) | — | — |
| после (порог) | [after/…1280-light](after/builder-panel-1280-light.png) | [after/…1280-dark](after/builder-panel-1280-dark.png) | [after/…390-light](after/builder-panel-390-light.png) | [after/…390-dark](after/builder-panel-390-dark.png) |
| после (верх панели, баллы) | [after/…1280-light-top](after/builder-panel-1280-light-top.png) | [after/…1280-dark-top](after/builder-panel-1280-dark-top.png) | [after/…390-light-top](after/builder-panel-390-light-top.png) | [after/…390-dark-top](after/builder-panel-390-dark-top.png) |
| после (страница целиком) | [after/…1280-light-full](after/builder-panel-1280-light-full.png) | [after/…1280-dark-full](after/builder-panel-1280-dark-full.png) | [after/…390-light-full](after/builder-panel-390-light-full.png) | [after/…390-dark-full](after/builder-panel-390-dark-full.png) |

До-снимков правой панели на 390 px нет: в старой сборке панель была ниже
холста и в кадр не попадала. Для оценки старого вида порога на 1280 px
используется `before/builder-panel-1280-light.png` / `-dark.png`.

## Пункт 8 — поле «Балл»

Файлы: `js/app-builder-core.js` (поле, санитизация, сводка),
`css/08-…css` (стиль живой сводки).

Что изменилось:

- `<input type="number" min="0" max="1000" step="1" inputmode="numeric">` —
  стрелки вверх/вниз меняют значение ровно на 1 для single/multiple и для
  «Да/Нет».
- Санитизация на `beforeinput`: `insertText`/`insertFromPaste`/`insertFromDrop`
  с нецифровыми символами отменяются; из строки берутся только цифры, дробная
  часть после точки/запятой отбрасывается. Одиночный нецифровой символ просто
  не вставляется.
- Санитизация на `input` (страховка для автозамены/IME): из значения
  вычищаются минус, «+», «e», точки, запятые и буквы; панель при этом не
  перерисовывается, фокус не теряется.
- Модель `q.optionWeights[i]` всегда число: целое, 0…1000. Пустое поле во
  время ввода — это 0 в модели, но DOM остаётся пустым; на `blur`/`change`
  поле нормализуется в `0`, а значение больше 1000 — в `1000`.
- Под подсказкой появилась живая сводка «Сумма баллов: N» (`data-hd-option-weight-total`),
  она пересчитывается на каждый ввод/стрелку.
- В определении опроса (адаптивный режим) `optionWeights` нормализуются до
  целых (`hdNormalizeOptionWeights` в `hdCollectSurveyDefinition`); отрицательные
  значения не сглаживаются — их по-прежнему ловит валидация подсчёта.

Результаты headless-сценария (`behavior-check.json` / `behavior-check.txt`):

| Сценарий | Результат |
|---|---|
| Стрелка ↑ из 3 | значение `4`, модель `4` |
| Две стрелки ↓ из 4 | значение `2`, модель `2` |
| Стрелка ↓ из 1 / ещё раз | `0` / `0` (ниже нуля не уходит) |
| Стрелка ↑ из 1000 | `1000` (выше максимума не уходит) |
| Ввод `-5` | значение `5` (минус не прошёл) |
| Ввод `2.5` | значение `2` (точка/дробь не прошли) |
| Ввод `abc` | значение не изменилось (модель не тронута) |
| Вставка `-5` / `2.5` / `+5` / `1e3` / `abc` | `prevented:true`; `5` / `2` / `5` / `13` / без изменений |
| `1500` | модель `1000`; после blur поле `1000` |
| Пустое поле → blur | модель `0`, после blur значение `0`, фокус сохранялся во время ввода |
| Перерисовка панели | значение `12` и модель `12` сохраняются |
| Определение | `[12, 1, 2]`, все целые |
| Перезагрузка из черновика | поле `12`, адаптивный режим включён, 3 поля «Балл», блок порога на месте |
| Исключения JS | нет (`pageErrors: []`) |

## Пункт 9 — минимальный шрифт в конструкторе

Файл: `css/08-medical-dialogs-and-final-overrides.css`, блок v264 (в конце).
Область действия — только `body[data-page="builder"]`; остальные страницы не
затронуты.

Аудит до: 20 элементов с `font-size < 12px` на 1280 px и 19 на 390 px,
плюс мелкие элементы в диалогах. После: **0** на 1280 и 390, **0** в
скрытых узлах страницы и **0** в диалогах (включая скрытые вкладки).

| Было | Стало | Что это |
|---|---|---|
| 9 px | 12 px | `#zoomLabel`, `.zoom-control span` (масштаб холста) |
| 9 px | 12 px | `.section-canvas-label > span` (номер раздела «01») |
| 10 px | 12 px | `#questionRepeatThresholdHelp` / `.repeat-threshold-help` |
| 11 px | 12 px | `.header-kicker` («Конструктор опросов»), `.header-subtitle` |
| 10–11 px | 12 px | `.header-action`, `.header-zoom-button` |
| 11 px | 12 px | `.option-row-head`, `.option-head-text`, `.option-head-weight` |
| 11 px | 12 px | `.repeat-threshold-mode`, `.repeat-threshold-unit` |
| 11 px | 12 px | `.section-canvas-label`, `.section-canvas-label small` |
| 11 px | 13 px | `.section-canvas-label > div` (название раздела) |
| 11 px | 12 px | `.type-badge`, `.section-drag`, `#builderRepeatNote` |
| 11 px | 13 px | `.v103-setting-field label` (подписи полей панели) |
| 10 px | 12 px | `.hd-qmulti-target-label` (мультивыбор в левой панели) |
| 11–11.5 px | 12 px | `.hd-qmulti-clear`, `.hd-qmulti-move`, `.hd-qmulti-target` |
| 10 px | 12 px | `.hdx-table-head` и его `span`, `.hdx-weight-pill` |
| 10 px | 13 px | `.hdx-weight-field` (подпись «Вес» в диалоге вариантов) |
| 10–11 px | 12 px | `.hdx-add-option`, `.hdx-condition-row small/select/input` |
| 10.5 px | 12 px | `.v110-formula-help`, `.v104-help` |
| 11 px | 13 px | `.v110-formula-label` (подпись поля «Формула») |
| 11 px | 12 px | `.hd119-engine-note`, `.hd119-validation-summary` |
| 11 px | 12 px | `.hd-info-eyebrow`, `.hd-inst-current`, `.v118-method-tag` |
| 10.5–11.5 px | 12 px | `.hd-inst-card small`, `.hd-inst-head small`, `.hd-inst-card i` |
| 11.5 px | 12 px | `.hd-import-formats span`, `.is-accent` |
| 10 px | 12 px | `.live-question-number`, `.preview-section-pill`, `.preview-test-note` |
| 9–11.5 px | 12 px | `preview`-подписи (`.preview-section b/small`, `.preview-progress span`) |
| 11 px | 12 px | `.access-option small` (диалог доступа) |
| 9–11 px | 12–13 px | поля и подписи в диалогах подсчёта/методики/импорта |

Дополнительно:

- line-height поднят до 1.35–1.5 там, где текст переносится (подсказки,
  подписи, сноски), чтобы строки не слипались.
- `.option-weight-hint` уже был 12 px; добавлен стиль живой сводки
  (`.option-weight-hint-total`) 12 px, tabular-nums.
- `overflow`-аудит показывает только штатное переполнение холста
  (`#canvasStage` — сам скроллируемый холст), в панелях переполнений нет.
  В диалогах единственное переполнение — существующая квадратная кнопка
  `.preview-back` (29 px, текст «Назад»), она не связана с подъёмом шрифтов
  и осталась как была.
- На 390 px левая панель, карточки и правая панель остаются читаемыми;
  сегмент «Процент / Абсолютный балл» укладывается в одну строку.

## Пункт 10 — дизайн настроек адаптивного опроса

Логика не менялась: те же `id`, `data-mode`/`data-period`, `aria-pressed`,
класс `.active`, `setRepeatMode`/`setRepeatPeriod`, `touched` и
`hdRepeatValidate`. Меняются разметка оболочки (иконки режимов, галочка
выбора, заголовок с иконкой у порога), палитра, отступы и типографика.

### Модалка «Повторные прохождения» (create.html)

- Шапка: иконка в мягком квадрате 52×52, заголовок 23 px, описание 13 px;
  разделитель под шапкой.
- Карточки режимов: иконки (список / фильтр), название 13 px, описание 12 px,
  круглый индикатор выбора с галочкой у активного режима. Сетка 2×1 на
  десктопе и 1 колонка на 390 px.
- Период: компактный сегмент из трёх ячеек, активная — белая карточка в
  «дорожке» цвета sage; на 390 px остаётся три колонки, подписи переносятся
  на две строки.
- Поля: подписи 13 px, чипы 7/14/30 и числовое поле 38 px, единица измерения
  12 px; ошибки — под полем, 12 px.
- Пояснение — мягкая карточка с sage-акцентом слева; сводка «Оцениваемых
  вопросов» — строка с зелёной галочкой (или янтарным «!» для пустого случая).
- Кнопки: 42 px, 13 px, «Сохранить» — сделанная в палитре проекта sage-кнопка;
  на 390 px растягиваются на ширину строки.
- Тёмная тема — пары `html[data-hd-theme="dark"] body[data-page="create"]`:
  фон #23352B→#1D2C23, карточки #1B2821, активная #2B4436, текст #EAF2EC/#9FB2A5.

### Блок порога в правой панели конструктора

- Карточка с лёгким sage-градиентом, рамкой и внутренней подсветкой.
- Заголовок с иконкой 26×26, 13 px.
- Переключатель «Процент / Абсолютный балл» — сегмент с «дорожкой» и белой
  активной ячейкой; ширины ячеек по содержимому (одна строка на 311 px панели
  и на 390 px), подписи 12 px.
- Подпись «Порог» 13 px; поле 38 px с суффиксом-единицей («% от максимума» /
  «балл») в мягком чипе; подсказка 12 px.
- Тёмная тема: #24362B→#1F2E25, активная ячейка #2B4436, единица #263D2F,
  текст #DCEBDF/#93A79A.

## Проверки

```
powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify.ps1 -SkipBackend
```

- `check-project`: 67 проверок, **ВСЁ ЧИСТО** (JS, CSS-импорты, порядок
  модулей на 9 страницах);
- `check-scoring`: 42/42, **ВСЁ ЧИСТО**;
- `browser-check`: 9 страниц, 0 исключений, 0 ошибок консоли, 0 сбоев
  ресурсов, **ВСЁ ЧИСТО**;
- headless-аудит: шрифтов < 12 px — 0 (1280/390, включая скрытые узлы и
  диалоги), поле «Балл» — все сценарии прошли, исключений JS нет.

Готовые отчёты: [fonts-after.txt](fonts-after.txt),
[fonts-audit.json](fonts-audit.json), [dialogs-after.txt](dialogs-after.txt),
[behavior-check.txt](behavior-check.txt), [behavior-check.json](behavior-check.json).
