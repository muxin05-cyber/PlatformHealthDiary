# Кросс-браузерная согласованность HealthDiary Constructor (v238)

Задача: один и тот же сайт на разных ПК и в разных браузерах (Chrome, Edge, Firefox,
Safari, на Windows/macOS/Linux и на мобильных) должен открываться **одинаково** —
без смещённых карточек, обрезанных кнопок, «прыгающей» ширины и нечитаемого текста.
Документ фиксирует, что изучено, что и где изменено, чего сознательно не делали и
как проверять результат. Код — статическое SPA без сборки; CSS подключается
восемью `@import` в `css/style.css`, порядок 01→08 менять нельзя.

## 1. Почему интерфейс «плывёт» между браузерами

| Класс проблемы | Что происходит |
|---|---|
| Мобильная инфляция текста | Safari и Chrome на Android автоматически увеличивают шрифт блока, если его ширина больше вьюпорта; один и тот же экран в телефоне и на десктопе выглядит по-разному. |
| `100vh` на мобильных | Высота «100 % вьюпорта» считается без адресной строки: подвал, кнопки и нижняя часть модалки уезжают под панель браузера, а при скрытии панели интерфейс прыгает. |
| Классический скроллбар | На Windows/Linux полоса прокрутки занимает ~15 px: когда она появляется или исчезает, контент переливается; macOS/iOS рисуют overlay-скроллбар поверх, и там скачка нет. |
| Вендорные префиксы | `backdrop-filter` в Safari до 18 работает только как `-webkit-backdrop-filter`: без пары «стеклянные» панели превращаются в полупрозрачные, и текст на них теряет контраст. |
| Системные контролы | Нативные `select`/кнопки/чекбоксы рисуются ОС: у `select` своя стрелка (в Linux/Firefox она другая и в тёмной теме плохо читается), у кнопки без явного `color` — системный `ButtonText` (в тёмной теме чёрный текст на тёмном фоне). |
| `[hidden]` | Атрибут `hidden` в UA-стилях — это `display:none`, но класс с `display:flex` его перебивает; в части браузеров «скрытые» кнопки остаются видны. |
| Настройки доступности | «Отключить анимацию» в Windows и Reduce motion в macOS — разные системные флаги; без `prefers-reduced-motion` один и тот же пользователь видит разное поведение в Chrome/Firefox/Safari. |
| `color-scheme` | Без него нативные скроллбары, `select` и чекбоксы остаются светлыми на тёмной странице. |

## 2. Что изучено (источники)

- modern-normalize — рекомендуемая база нормализации (`box-sizing`, `text-size-adjust`, наследование шрифтов в формах, `[hidden]`, `img/svg` block, `hr`, `bolder`): <https://github.com/sindresorhus/modern-normalize>
- `scrollbar-gutter` — Baseline 2024, `stable` резервирует место под классический скроллбар при `overflow:auto/scroll/hidden`; при overlay-скроллбарах (macOS/iOS) не действует: <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Properties/scrollbar-gutter>
- `text-size-adjust` — мобильная инфляция текста (Safari/Chrome Android), отключается `100%`; свойство экспериментальное, исторический префикс `-webkit-`: <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Properties/text-size-adjust>
- Динамические единицы вьюпорта `dvh`/`svh`/`lvh` — `dvh` = текущая видимая высота, `svh` = минимальная, `lvh` = максимальная; решают классическую проблему `100vh` на мобильных: <https://developer.mozilla.org/en-US/docs/Web/CSS/Reference/Values/length>
- CSS `zoom` — Firefox получил поддержку только в 126 (май 2024), до этого свойство понимали только Chrome/Safari; сейчас «newly available» (Interop 2025/2026): <https://web-platform-dx.github.io/web-features-explorer/features/zoom/>
- `backdrop-filter` — в Safari нужен `-webkit-`; `@supports` — стандартный способ дать фолбэк: <https://developer.mozilla.org/en-US/docs/Web/CSS/backdrop-filter>
- Общий чек-лист кросс-браузерной проверки (шрифты, формы, вьюпорт, полосы прокрутки, префиксы, фолбэки): <https://www.browserstack.com/guide/make-website-compatible-with-all-browsers>

## 3. Матрица поддержки

| Возможность | Chrome/Edge | Firefox | Safari | Что делаем в проекте |
|---|---|---|---|---|
| `dvh` / `svh` / `lvh` | 108+ (2022) | 101+ (2022) | 15.4+ (2022) | Обёрнуто в `@supports (height:100dvh)`; без поддержки остаются прежние `100vh`/`100%`. |
| `scrollbar-gutter` | 94+ | 97+ | 18.2+ | Без `@supports` (ломать нечего: неизвестное свойство игнорируется); в Safari до 18.2 не работает, но там overlay-скроллбар и скачка ширины нет. |
| `backdrop-filter` | 76+ | 103+ | 9+ с `-webkit-`, 18+ без | У всех 67 объявлений есть `-webkit-` пара; без поддержки вообще — `@supports not`. |
| `text-size-adjust` | 54+ с `-webkit-` | не поддерживает (и не инфлирует текст) | 6+ с `-webkit-` | Кросс-браузерная запись `-webkit-`/`-moz-`/без префикса; свойство экспериментальное, но безвредное. |
| `:has()` (для gutter лендинга) | 105+ | 121+ | 15.4+ | Уже используется в проекте (`html:has(body[data-page="index"])` в css/08); старый браузер просто игнорирует правило. |
| `prefers-reduced-motion` | 74+ | 63+ | 10.1+ | Глобальный блок в css/01. |
| `color-scheme` | 81+ | 96+ | 13+ | `:root` + `html[data-hd-theme="dark"]`. |
| `accent-color` | 93+ | 92+ | 15.4+ | Для `checkbox`/`radio`/`progress` в css/01. |
| CSS `zoom` | 1+ | **126+** (до 126 игнорируется) | 3.1+ | Не трогали: `stage.style.zoom` в `js/app-creation-options-profile.js` — существующая логика масштаба холста; см. ограничения. |
| `appearance:none` у `select` | 84+ | 80+ | 15.4+ | Только `.right .section-select` и кабинетные селекты v203/v220. |

## 4. Что применено

### 4.1. Базовый слой нормализации — `css/01-core-dashboard-builder.css:5-41`

Отдельный блок «v238 — кросс-браузерный базовый слой» сразу после reset (строка 4) и до
всех компонентов, чтобы любой класс с собственным `color`/фоном его перекрывал.

| Строка | Правило | Зачем |
|---|---|---|
| 25–26 | `:root{color-scheme:light}`, `html[data-hd-theme="dark"]{color-scheme:dark}` | Нативные контролы и скроллбары в правильной схеме. Инлайн-`root.style.colorScheme`, который ставят prepaint-скрипты `dashboard/analytics/builder/create.html`, остаётся сильнее — конфликта нет. |
| 27 | `html{-webkit-text-size-adjust:100%;-moz-text-size-adjust:100%;text-size-adjust:100%;-webkit-tap-highlight-color:transparent}` | Отключает мобильную инфляцию текста и серую подсветку тапа. |
| 28 | `body{-moz-osx-font-smoothing:grayscale}` | Рядом с существующим `-webkit-font-smoothing:antialiased` — одинаковое сглаживание на macOS. |
| 29 | `[hidden]{display:none!important}` | Атрибут снова побеждает `display:flex` класса. |
| 30 | `button,input,select,textarea{color:inherit;letter-spacing:inherit}` | Кнопка без явного `color` не берёт системный `ButtonText` (в тёмной теме это давало чёрный текст), поля наследуют трекинг контейнера. |
| 31 | `input[type="checkbox"],input[type="radio"],progress{accent-color:var(--sage-dark,#5C7A67)}` | Единый цвет нативных чекбоксов/прогресса; 16 существующих `accent-color` (слайдеры и т.п.) сохраняются. |
| 32 | `::selection{background:rgba(111,148,127,.28);color:inherit}` | Раньше выделение было оформлено только у тёмной темы. |
| 33–41 | `@media (prefers-reduced-motion:reduce){…}` | Windows «Отключить анимацию» и macOS Reduce motion дают одинаковый неподвижный интерфейс. |

### 4.2. Динамические единицы вьюпорта — `css/08-medical-dialogs-and-final-overrides.css:8389-8437`

Блок `@supports (height:100dvh)` в конце последнего файла каскада. Значения и
медиа-условия скопированы у правил, которые реально выигрывают, специфичность та же,
поэтому «мобильные» `height:auto` не перебиваются.

Селекторы, получившие `100dvh`:

- `html,body` (базовая цепочка `.screen{height:100%}`), `#loginScreen`, `#roleScreen`;
- `.login-shell`, `#loginScreen .login-shell`, `.role-shell`, `#roleScreen .role-shell`;
- `.about-screen`; `.analytics-v24-screen`, `.start-v24-screen`, `.start-v25-screen`, `.start-v26-screen`;
- `#builderScreen.builder-fullscreen` и `#builderScreen.builder-fullscreen .builder-main`;
- `#dashboardScreen`, `.hd-shot-viewer`;
- кабинеты на `min-width:981px`: `.hd-cab-sidebar` (аналитика и архитектор), `.dash-sidebar`, `.dash-main-col`, `.hd-cab-main-col`, активные оболочки `#dashboardScreen.hd-cab-shell.active` и `.analytics-v24-screen.hd-cab-shell.active`;
- те же активные оболочки на `max-width:980px` — `min-height:100dvh`;
- полноэкранные модалки: `#profileModal .profile-modal` (`min(760px,calc(100dvh - 40px))`), `.access-settings-modal`, `.hd-import-dialog`, `.hd-inst-demo`, `.hd-info-dialog`, `.hd-note-dialog`, `.v118-methodology-dialog`, `.kb-modal`, `.v110-modal`, `#v110-option-modal .v110-options-modal`, `#scorePanel104 .v110-scoring-modal`, `#hdx-option-settings-modal .hdx-dialog` (+ мобильные варианты на 700/640/560 px).

Остальные `vh` (размеры карточек, отступы `clamp(…vh…)`, `max-height` текстовых
полей) не трогались: там `vh` — это доля экрана для декоративных размеров, а не
привязка оболочки к вьюпорту.

### 4.3. `scrollbar-gutter:stable` — `css/08-medical-dialogs-and-final-overrides.css:8443-8444`

- `html:has(body[data-page="index"])` — документный скроллер включается только на лендинге: страница всегда прокручивается, поэтому резерв под скроллбар уже занят и визуально ничего не сдвигается.
- `.left`, `#properties`, `.profile-scroll-area`, `.hd-import-body`, `.hd-patient-body` — контейнеры, у которых высота содержимого меняется от действий пользователя (добавили вопрос, переключили вкладку, вставили другой текст).
- `.hd-cab-main-col` (кабинет) получил `scrollbar-gutter:stable` ещё в v231 и не дублировался.

**Почему не на `html` целиком и не на центрированных экранах.** `stable` резервирует
место всегда, даже когда прокрутки нет. На `#roleScreen`/`#startScreen`/`#loginScreen`
контент обычно короче экрана: появился бы пустой желоб ~15 px, и центрированная
карточка сместилась бы влево на половину ширины скроллбара. Там полоса прокрутки
возникает только при переполнении (редко) и перекрывает край фона, а не контент,
поэтому gutter осознанно не включён. На macOS/iOS overlay-скроллбары игнорируют
`scrollbar-gutter`, так что для этих платформ правило и не нужно.

Для `.left`/`#properties`/модальных тел компромисс обратный: ширина панели фиксирована,
поэтому резерв слота не двигает раскладку, но убирает перелив карточек на 15 px при
появлении полосы. Контент внутри этих панелей всегда на ~15 px уже (в Chrome/Firefox с
классическим скроллбаром), в Safari — без изменений.

### 4.4. `-webkit-backdrop-filter` — 56 правил

Добавлен webkit-дубль с тем же значением в тот же declaration-блок (значения и
`!important` сохранены):

| Файл | Добавлено пар |
|---|---|
| `css/01-core-dashboard-builder.css` | 3 |
| `css/02-auth-roles-create-analytics.css` | 7 |
| `css/03-platform-and-builder-foundation.css` | 11 |
| `css/04-profile-and-global-refinements.css` | 12 |
| `css/07-question-settings-and-scoring.css` | 4 |
| `css/08-medical-dialogs-and-final-overrides.css` | 17 |
| `css/admin.css` | 2 |

Итого в `css/*` 67 объявлений `backdrop-filter` — пара есть у всех (у части правил
`-webkit-` уже был до v238: 5 в css/02, 2 в css/08). Проверка — скриптом по блокам:
для каждого `backdrop-filter` в том же блоке обязан быть `-webkit-backdrop-filter`.

### 4.5. Фолбэк без `backdrop-filter` — `css/08-medical-dialogs-and-final-overrides.css:8471-8480`

`@supports not ((backdrop-filter:blur(2px)) or (-webkit-backdrop-filter:blur(2px)))` —
для 8 главных «стеклянных» поверхностей задан плотный фон, чтобы текст оставался
читаемым без размытия: `#loginScreen .login-card`, `#roleScreen .role-card`,
`.start-card`, `.start-v25-card`, `.start-v26-panel`, `.dashboard-header`,
`.modal-backdrop`, `.hd-import-backdrop`.

### 4.6. Нативные `select` — `css/08-medical-dialogs-and-final-overrides.css:8447-8468`

- `.right .section-select` (правые панели конструктора): `appearance:none` (+`-webkit-`), `padding-right:34px!important`, собственная SVG-стрелка (`background-image` data-URI, `background-position:right 12px center`, 14×14).
- Тёмная тема — отдельное правило с более светлой стрелкой (`#A9C9B2`) и `!important`: тёмное правило `.right select{background:#1B2A22!important}` (css/08) сбрасывает `background-image`, поэтому для переопределения нужен `!important`.
- Тёмные `.hd-cab-select`, `.hd-cab-filter select`, `.hd-cabinet-filter select` получили светлую стрелку вместо тёмно-зелёной v220 — иначе на фоне `#1B2A22` она почти не видна.
- `.hd-cab-select`, `.kb-field select`, `.kb-form select`, `.login-input-wrap select` уже нормализованы в v203/v220 и не дублировались.

### 4.7. Мета-теги

`<meta name="viewport" content="width=device-width, initial-scale=1.0">` есть на всех
8 страницах (`index`, `roles`, `login`, `create`, `builder`, `dashboard`, `analytics`,
`admin`). `viewport-fit=cover` не добавлялся: `env(safe-area-inset-*)` в макете не
используется, а без них он только меняет зону под вырезом. `user-scalable=no` не
добавлялся — это ломает доступность (масштабирование страницы).

## 5. Чего сознательно не делали

- **Вэб-шрифты не подключались, шрифты и типографика не менялись.** Текущая схема —
  системные шрифты (`"Trebuchet MS"`, `"Segoe UI"`, `system-ui`, Georgia для
  заголовков): это дизайн-решение и требование офлайн-работы статического SPA.
  Следствие — текст рендерится системными шрифтами и на Linux отличается от Windows.
- **Редизайн, изменение сеток и цветов.** Правки — только базовый слой, единицы
  вьюпорта, резерв под скроллбар, префиксы, фолбэки и вид нативных `select`.
- **Не переписывали исторические блоки v231–v237.** Блок v238 дописан в конец
  css/08 и css/01; существующие правила не удалялись и не переставлялись.
- **Не трогали JS, JSON, backend и порядок `@import`/`<script>`.**

## 6. Известные ограничения

1. **Системные шрифты.** В Linux нет `Trebuchet MS`/`Segoe UI`/`Aptos Display` — браузер
   берёт DejaVu/Liberation, метрики и переносы строк отличаются от Windows/macOS.
   Это принятое ограничение (см. §5), а не регрессия v238.
2. **CSS `zoom` в Firefox < 126.** Масштаб холста конструктора ставится
   `stage.style.zoom` (`js/app-creation-options-profile.js`); до Firefox 126 свойство
   игнорировалось. Современный Firefox (126+, май 2024) работает как Chrome/Safari;
   для более старых версий — только `transform`, но менять существующую логику
   масштаба в этой сессии было запрещено.
3. **`text-size-adjust` — экспериментальное свойство.** Safari/Chrome используют
   `-webkit-`-префикс, Firefox свойства не поддерживает и мобильную инфляцию не
   применяет. Правило безвредно, но «официального» стандарта нет.
4. **Overlay-скроллбары игнорируют `scrollbar-gutter`.** На macOS/iOS резерва нет —
   там и скачка ширины нет; на Windows/Linux резерв занимает ~15 px постоянно (это и
   есть цена стабильности ширины).
5. **`dvh` меняется вместе с адресной строкой.** На мобильных при прокрутке высота
   оболочки пересчитывается; это ожидаемое поведение `dvh`, а не рывок вёрстки.
6. **`@supports not` — только 8 поверхностей.** Остальные полупрозрачные элементы без
   `backdrop-filter` могут стать чуть «плоскими» в очень старых браузерах (до
   Chrome 76 / Safari 9 / Firefox 103) — они и так вне поддерживаемого диапазона.

## 7. Как проверить

1. `node tools/check-project.mjs` — «ВСЁ ЧИСТО», exit 0 (проверяет JS, порядок CSS-импортов, локальные `src/href/url()`, порядок 18 JS-модулей).
2. Проверить пары префиксов: в каждом declaration-блоке с `backdrop-filter` есть `-webkit-backdrop-filter` (grep: `backdrop-filter` даёт 67 объявлений, webkit-пар столько же).
3. **Ctrl+F5** в Chrome/Edge/Firefox и **Cmd+Shift+R** в Safari — сбросить кэш CSS.
4. DevTools → device toolbar → **390×844** (iPhone 12/13) и **360×740** (Android): на
   `create.html` кнопки подвала не должны уезжать под адресную строку; `roles.html` и
   `login.html` — карточка целиком в кадре и по центру; `builder.html` — левая/правая
   панели одной ширины, модалки «Настройки вариантов» и «Подсчёт баллов» вписываются в
   высоту.
5. Windows: Параметры → Специальные возможности → «Отключить анимацию» (или
   `chrome://flags` → prefers-reduced-motion) — переходы/анимации должны исчезнуть во
   всех трёх браузерах одинаково.
6. Тема: «Настройки → Тема» (или системная тёмная тема) — проверить кабинеты
   (`dashboard.html`, `analytics.html`), `create.html`, `builder.html`; чекбоксы и
   стрелки `select` читаемы.
7. Safari (macOS/iOS): «стекло» на карточках ролей/логина и модалках должно быть
   размыто (webkit-пара), текст на нём — контрастным.
8. Сравнить скриншоты 1280×800 в Chrome/Firefox/Safari: центрированные экраны не
   должны смещаться, ширина контентных колонок — совпадать; в панелях конструктора
   допустима постоянная полоса-резерв (gutter) одинаковой ширины во всех состояниях.

## 8. Границы проверки этой сессии

Браузера и E2E-контура в окружении нет, скриншоты снимает пользователь. Здесь
выполнены только статические проверки: `node tools/check-project.mjs` («ВСЁ ЧИСТО»,
61 проверка), баланс скобок всех `css/*.css`, скрипт-аудит пар
`backdrop-filter`/`-webkit-backdrop-filter` (67/67), разбор каскада по файлам
(какое правило реально выигрывает на каждом брейкпоинте). Визуальное поведение
`dvh`, `scrollbar-gutter` и фолбэков в живом браузере **не проверялось**.
