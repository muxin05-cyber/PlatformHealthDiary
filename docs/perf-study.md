# Производительность HealthDiary на слабых ноутбуках

Исследование и безопасные оптимизации, версия v270 (ноябрь 2026).
Замеры — `tools/perf-audit.mjs` (headless Chrome + CDP), парные прогоны —
`_perf/study/pair.mjs` (временный стенд, не входит в проект). JSON-прогоны и
скриншоты лежат в `_perf/study/`, репрезентативные снимки — в `docs/perf-shots/`.

## 1. Коротко

* На Slow 4G + CPU ×6 страница конструктора открывается **~16.5 с** (DCL) и
  **~16.6 с** (load); на её загрузку уходит **36 раскладок / 0.95 с**,
  **191 пересчёт стилей / 0.39 с** и **7.5 длинных задач / 1.34 с**. Это самый
  тяжёлый экран, дальше идут dashboard (0.42 с layout, 0.33 с long tasks) и
  analytics (0.25 с / 0.18 с).
* Основной вес — **2.96 МБ без сжатия**: CSS 1.16 МБ (из них
  `08-medical-dialogs-and-final-overrides.css` — **768 КБ**), JS 1.79 МБ
  (24 файла на builder, 20 — на login/index/analytics), 30–35 запросов.
  Это сетевая, а не вычислительная проблема: FCP ≈ момент окончания загрузки.
* Внедрено: **hd-lite** (облегчённый режим для слабых машин), rAF-склейка
  обработчиков drag, фильтр MutationObserver по слою связей,
  `content-visibility` для «Инструкции», размеры/lazy для картинок.
  В обычном режиме вид **попиксельно не изменился** (diff 0 по 12 снимкам).
* Парные замеры: набор текста в карточку вопроса — **script −14 %**, layout
  **−23 %**; drag карточки — **script −8 %**; сам hd-lite на загрузке —
  builder **task −6 %**, login **task −19 %**, drag — **layout −28 %,
  script −12 %**.
* Самый большой оставшийся рычаг — **сжатие на сервере**: тот же builder через
  gzip-стенд (как nginx) даёт **FCP 9.9 → 2.5 с**, DCL 16.5 → 4.3 с,
  трафик 2.96 МБ → 0.70 МБ. Дробление CSS/JS и сжатие — рекомендации
  (см. раздел 8), по правилам проекта их нельзя делать в статике без сборки.

## 2. Методика

**Стенд.** `tools/perf-audit.mjs` поднимает headless Chrome и открывает каждую
страницу в отдельной вкладке, эмулируя Slow 4G (RTT 150 мс, 200 КБ/с вниз,
93.75 КБ/с вверх) и CPU throttling ×4 или ×6. Кэш выключен
(`Network.setCacheDisabled`), окно 1366×900, deviceScaleFactor 1. Профиль
desktop не использовался: задача про слабые машины.

**Фикстура.** `_perf/seed.json`: роль `creator`, для analytics — `analytics`,
плюс черновик опроса в `healthdiary_builder_payload_v1` и `healthdiary_surveys_v3`.
Без фикстуры dashboard/analytics редиректят на login, а builder пуст — тогда
замеры не сопоставимы между прогонами. Для hd-lite — `_perf/seed-lite.json`
(та же фикстура + `healthdiary_lite_mode_v1: "1"`).

**Что считается.**
* FCP/LCP — paint entries и buffered `PerformanceObserver` (LCP с element/url);
* DCL/load — `performance.getEntriesByType('navigation')`;
* Long tasks — `PerformanceObserver('longtask')`: количество, сумма, максимум;
* ScriptDuration / TaskDuration / LayoutDuration / RecalcStyleDuration и
  LayoutCount / RecalcStyleCount — `Performance.getMetrics` (CDP);
* ресурсы — `performance.getEntriesByType('resource')`: `transferSize`,
  `encodedBodySize`/`decodedBodySize`, число запросов;
* интерактив — дельты `Performance.getMetrics` вокруг сценария + интервалы
  между `requestAnimationFrame` (средний/максимальный кадр), long tasks;
* CPU-профиль — `Profiler.start/stop` (sampling 200 мкс), top-10 по self time.

**Прогоны.** Загрузка: 2 прогона на страницу/профиль, медиана. Интерактив:
2 прогона на сценарий (в `perf-audit` ограничение 3), медиана. Парные прогоны:
`_perf/study/pair.mjs` в одном Chrome-окне попеременно открывает A и B
(порядок чередуется), по 3–6 повторов на сторону; медианы. Это главный
источник цифр «до/после»: последовательные прогоны в разное время на этой
машине расходятся до ±30 % из-за фоновой нагрузки, парные — в пределах ±5–10 %.

**Ограничения.**
* `--disable-gpu` → программный растеризатор; стоимость `backdrop-filter` и
  больших теней на реальной GPU не видна в Script/Layout, поэтому эффект
  hd-lite оценивается по TaskDuration/кадрам и вычисленным стилям, а не по
  «paint, мс».
* Headless не воспроизводит троттлинг конкретного ноутбука; цифры — для
  сравнения «до/после» и «обычный/lite», а не абсолютный прогноз.
* «До» для парных прогонов — снимок HEAD на `127.0.0.1:8767`
  (`_perf/before-site/`, `git archive HEAD`), «после» — рабочее дерево на
  `127.0.0.1:8765`.
* На login в ошибках висит `ERR_CONNECTION_REFUSED` (нет backend) — это
  ожидаемо и на скорость отрисовки не влияет.

## 3. Замеры «до»

### 3.1. Загрузка, Slow 4G + CPU ×4

| Страница | FCP, мс | LCP, мс | DCL, мс | load, мс | Long tasks, шт / мс | Script, мс | Layout, шт / мс | RecalcStyle, шт / мс | Трафик, КБ | Запросов |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| index.html | 14876 | 14876 | 14909.1 | 14912 | 1 / 131 | 40 | 3 / 329 | 4 / 47 | 2755 | 32.5 |
| login.html | 14774 | 14774 | 14800.1 | 14837.3 | 1 / 210.5 | 72.5 | 3 / 194.5 | 5 / 35 | 2775 | 30 |
| roles.html | 6588 | 6588 | 216.6 | 6906.8 | 0 / 0 | 1.5 | 1 / 140 | 2 / 26.5 | 1229 | 10 |
| dashboard.html | 9606 | 9606 | 15080.9 | 15194 | 1 / 129 | 137 | 5 / 228 | 6 / 47.5 | 2819 | 32 |
| analytics.html | 9688 | 9688 | 14540.7 | 14578.3 | 0.5 / 27.5 | 51.5 | 6 / 133 | 7.5 / 44 | 2712 | 30 |
| create.html | 9804 | 9804 | 15534.2 | 15542.7 | 0 / 0 | 45.5 | 6 / 384.5 | 9 / 47.5 | 2937 | 31 |
| builder.html | 9690 | 10530 | 15981.8 | 16010.5 | 2.5 / 549 | 306 | 32 / 573.5 | 193.5 / 233.5 | 2952 | 35 |
| admin.html | 1834 | 2578 | 2494 | 2498.3 | 1 / 130.5 | 27 | 4 / 200.5 | 15 / 26.5 | 387 | 8 |
| superadmin.html | 378 | 378 | 577.3 | 584.1 | 0 / 0 | 9.5 | 2 / 64.5 | 20 / 26 | 0 | 1 |

### 3.2. Загрузка, Slow 4G + CPU ×6

| Страница | FCP, мс | LCP, мс | DCL, мс | load, мс | Long tasks, шт / мс | Script, мс | Layout, шт / мс | RecalcStyle, шт / мс | Трафик, КБ | Запросов |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| index.html | 15098 | 15098 | 15163 | 15164.9 | 1 / 231.5 | 68 | 3 / 560 | 4 / 78.5 | 2755 | 32 |
| login.html | 14830 | 14830 | 14897.5 | 14940.5 | 3 / 523 | 107 | 3 / 374 | 5 / 70 | 2775 | 30 |
| roles.html | 6732 | 6732 | 239.2 | 6941.4 | 0.5 / 27 | 4.5 | 1 / 239.5 | 2 / 48 | 1229 | 10 |
| dashboard.html | 9808 | 9808 | 15095 | 15301.2 | 2.5 / 332 | 250 | 5 / 422 | 8 / 95.5 | 2819 | 32 |
| analytics.html | 9852 | 9852 | 14572.4 | 14634.4 | 2.5 / 184.5 | 98.5 | 6 / 254 | 8.5 / 86.5 | 2712 | 30 |
| create.html | 10190 | 10190 | 15551.3 | 15569.2 | 1 / 50.5 | 92.5 | 6.5 / 712.5 | 10 / 92.5 | 2937 | 31 |
| builder.html | 9878 | 10542 | 16532.2 | 16584.6 | 7.5 / 1343 | 573 | 36 / 946 | 191 / 394.5 | 2952 | 35 |
| admin.html | 1954 | 2724 | 2596.9 | 2602.3 | 1 / 198.5 | 53.5 | 4 / 318.5 | 13.5 / 36.5 | 387 | 8 |
| superadmin.html | 458 | 458 | 595.2 | 606.5 | 0 / 0 | 13 | 2.5 / 125.5 | 20 / 39 | 0 | 1 |

Что видно:

* **FCP ≈ конец загрузки.** На index/login FCP совпадает с DCL (14876/14909 и
  14774/14800): пока грузятся 8 CSS и 20 JS, рисовать нечего. На builder FCP
  9.7 с, LCP 10.5 с, DCL 16.0 с — контент появляется раньше, но полностью
  интерактивным холст становится только после выполнения всех модулей.
  `defer` уже стоит, скрипты парсинг не блокируют, но полоса 200 КБ/с всё
  равно отдаёт 3 МБ за ~15 с.
* **LCP.** index — hero `Example_of_builder.webp` (42 КБ, уже `preload` +
  `fetchpriority=high`), builder — декоративный `cabinet-leaves.svg` (LCP-элемент
  не контентный), у остальных LCP — текст.
* **Самый дорогой экран — builder.** Даже на ×4: 32 раскладки / 0.57 с, 193
  пересчёта / 0.23 с, 2–3 длинных задачи. На ×6: 36/0.95 с и 191/0.39 с,
  long tasks 1.34 с (две задачи ~0.32 и ~0.62 с при DCL, далее серия 50–100 мс
  после загрузки — догоняющие проходы `render`, `pushPass`, `updateSectionBounds`).
* **Dashboard/create** дороже по layout (0.42 с и 0.71 с на ×6), чем по скриптам:
  перестраиваются карточки/поля, много мелких перерасчётов.
* **admin/superadmin** — свои лёгкие страницы (387 КБ / 0 КБ, 1 запрос), их
  трогать не нужно.

### 3.3. Интерактив «до» (CPU ×6)

| Страница | Сценарий | sync, мс | Кадр средний / макс | LT, мс | Script, мс | Layout, шт / мс | Recalc, шт / мс |
|---|---|---:|---:|---:|---:|---:|---:|
| builder.html | drag-card | 412.5 | 29 / 166.7 | 205 | 145 | 18 / 38.7 | 63.5 / 76.2 |
| builder.html | drag-section | 263.5 | 15.8 / 16.8 | 0 | 72.2 | 20 / 42 | 26.5 / 54.1 |
| builder.html | draw-arrow | 313.7 | 17 / 25 | 0 | 137.7 | 21 / 39.4 | 74.5 / 95.5 |
| builder.html | type-question-text | 77.9 | 19 / 33.3 | 60.5 | 35.7 | 4.5 / 12.3 | 46.5 / 52 |
| builder.html | render-new-question | 471.2 | 141.3 / 191.7 | 276.5 | 46.7 | 26.5 / 90.1 | 67.5 / 142.1 |
| analytics.html | switch-cabinet-tabs | 213.9 | 29.8 / 50 | 47.5 | 1.7 | 5 / 82.4 | 13.5 / 66.2 |
| analytics.html | search-type | 70 | 17.2 / 20 | 26.5 | 12.5 | 2 / 6.7 | 7 / 18.7 |
| dashboard.html | filter-surveys | 48.8 | 10.6 / 16.7 | 0 | 10.1 | 5 / 80.1 | 5 / 11.9 |
| create.html | open-schedule-dialog | 123 | 30 / 66.7 | 57 | 1.3 | 2 / 34.9 | 2 / 13.2 |

(Полные таблицы ×4/×6 — `_perf/study/before-interact.json`, `tables-before-load.md`.)

## 4. Топ-10 узких мест

| № | Узкое место | Цифры (CPU ×6, Slow 4G) | Оценка выигрыша | Риск |
|---|---|---|---|---|
| 1 | CSS 08 — 768 КБ из 1.16 МБ CSS, блокирует отрисовку | FCP 9.7–15 с на всех страницах | gzip: FCP −7.4 с (builder), −12 с (index) — измерено | нет (сервер) |
| 2 | 20–24 JS-файла на каждой странице, login грузит конструктор | 1.55–1.79 МБ, 30–35 запросов | до −1.2 МБ на login при разбиении по страницам | средний (контракт порядка) |
| 3 | Каскад перестроек на builder при загрузке | 36 layout/0.95 с, 191 recalc/0.39 с, LT 1.34 с | частично снят (−6 % task у hd-lite, −8 % LT) | низкий |
| 4 | MutationObserver на `#svgLayer` при drag | каждый кадр — 4 обхода DOM | drag script −8 % (парно) | низкий |
| 5 | `updateSectionBounds()` на каждый mousemove | до 7 чтений offsetWidth/offsetHeight за событие | входит в −8 % drag | низкий |
| 6 | `backdrop-filter` 7–19 px и тени 80–100 px на больших площадях | login-card blur(18px)+тень 26/80 px, create-панель blur(19px)+32/90 px | hd-lite: task −19 % (login), drag layout −28 % | низкий (только hd-lite) |
| 7 | `render-new-question`: полный `render()` на добавление | 471 мс, кадр 141 мс, LT 276 мс | до −60 % при точечной вставке узла | высокий (геометрия связей) |
| 8 | Переключение вкладок analytics | 214 мс, layout 82 мс, recalc 66 мс | ~−20 % точечным обновлением | средний |
| 9 | Фильтры dashboard / диалог расписания в create | layout 80 мс / 35 мс | ~−10…20 % при отказе от перерисовки списка | средний |
| 10 | Декор и мусор в дереве | `profile-bg.png` 1.6 МБ, `Example_of_builder.png` 338 КБ, `create-bg.jpg` 184 КБ не грузятся (webp), но лежат | 0 КБ сети; чистка дерева — гигиена | низкий (удаление картинок — только с разрешения) |

Дополнительно проверено и **не является проблемой**: шрифты (системный стек,
webfonts не грузятся), guide-картинки на dashboard/analytics (лентяво и не
запрашиваются, пока «Инструкция» скрыта — 30 запросов без `img/guide/*`),
HTML 6–77 КБ, render-blocking `<script src>` (все с `defer`), CLS 0.
`content-visibility` для шагов «Инструкции» уже был (v269) — расширен.

## 5. Что внедрено

### 5.1. hd-lite — облегчённый режим для слабых машин

* Inline-скрипт в `<head>` **7 страниц приложения** (`index`, `login`, `roles`,
  `dashboard`, `analytics`, `create`, `builder`). Ставит класс `hd-lite` на
  `<html>` до первой отрисовки, если
  `navigator.hardwareConcurrency <= 4 || navigator.deviceMemory <= 4 ||
  prefers-reduced-motion: reduce`. Ручное управление:
  `localStorage.setItem('healthdiary_lite_mode_v1','1'|'0')` + перезагрузка.
  Порядок внешних `<script>` не менялся; inline-скрипт на порядок не влияет.
* `admin.html`/`superadmin.html` не подключают `css/08`, поэтому класс туда не
  добавлен — стили hd-lite на них всё равно не действуют.
* Новый блок в конце `css/08` (существующие правила не переписаны):
  * `backdrop-filter` выключен на всех элементах; у крупных «стеклянных»
    поверхностей плотнее заливка (login-card, панель create, hero аналитика,
    шапка кабинета) — читаемость без blur;
  * декоративные пятна (`filter: blur(55–70px)`), размытые полноэкранные фото
    (`about-v30-photo`, `start-v26-photo`) — без blur, saturate сохранён;
  * большие тени диалогов и карточек заменены на `0 8–10px 24–30px`;
  * `transition-duration: 0s`, `animation-duration: .001s`
    (`transitionend`/`animationend` в коде не используются — проверено);
  * hover-подъём и вторая тень у крупных карточек отключены;
  * `will-change` у `#canvasStage` **оставлен**: он держит холст в отдельном
    слое, без него зум дороже.
* Проверка вычисленных стилей (`_perf/study/check-lite-css.mjs`):

| Элемент | Обычный режим | hd-lite |
|---|---|---|
| `.login-card` | `blur(18px)`, тень `26/80` | `none`, тень `8/24`, фон `.82 → .98` |
| `.start-v26-panel` | `blur(19px)`, тень `32/90` | `none`, тень `8/24`, фон `.79 → .95` |
| `.soft-orb` | `filter: blur(55px)` | `none` |
| `.survey-card` | transition `0.16s` | `0s` |

### 5.2. JS-горячие места (без изменения поведения)

* `js/app-analytics-and-platform.js` — `updateSectionBounds()` при drag теперь
  раз в кадр (rAF), а не на каждое `mousemove`.
* `js/builder-form-polish.js`:
  * подсветка рамки-цели (`frameAt` + rect-чтения) — раз в кадр;
  * `restoreDragBase()` + `pushPass()` (перекладывание соседних карточек,
  чтение offset-геометрии) — раз в кадр;
  * наблюдатель `document.body` игнорирует мутации только внутри `#svgLayer`.
* `js/builder-answer-routing.js` — три наблюдателя по `#canvasStage`
  игнорируют перерисовку слоя связей (`svg.innerHTML` на каждом кадре drag).
* `index.html` — у картинки в диалоге-просмотрщике появились `width/height`,
  `loading="lazy"` (LCP-картинка не тронута: у неё уже был `preload`).

### 5.3. Ленивая отрисовка и картинки

* `css/08`: `.hd-guide-shot` и `.hd-guide-faq` получили
  `content-visibility:auto; contain-intrinsic-size:auto …` (продолжение v269).
* Guide-картинки уже с `width/height`, `loading="lazy"`, `decoding="async"` и
  не загружаются на скрытой «Инструкции» — подтверждено списком ресурсов.
* HTML/CSS/порядок скриптов не переставлялись, новых файлов `js/*.js` нет.

## 6. Замеры «после»

### 6.1. Парно «до → после» (обычный режим, CPU ×6, один Chrome)

Интерактив, медианы 3 прогонов на сторону:

| Сценарий | Script, мс | Layout, мс | Recalc, мс | Task, мс | wall, мс |
|---|---:|---:|---:|---:|---:|
| builder drag-card | 195.6 → **179.9** | 47.9 → 46.6 | 101.2 → 101.8 | 567.5 → **561.6** | 1210 → 1208 |
| builder type-question-text | 52.4 → **45.0** | 17.7 → **13.6** | 73.6 → **65.1** | 293.8 → **267.0** | 805 → **774** |
| builder add-question ×3 | 54.0 → 52.8 | 112.4 → 114.2 | 162.3 → 172.2 | 678.8 → 717.0 | 1130 → 1159 |
| analytics switch-tabs | 0.4 → 0.6 | 138.1 → 141.6 | 81.4 → 83.7 | 367.9 → 366.9 | 911 → 914 |
| analytics search | 18.5 → 17.5 | 54.3 → **48.3** | 34.7 → 39.0 | 178.3 → 181.4 | 783 → 773 |
| dashboard filter | 10.2 → 10.6 | 106.8 → 108.6 | 7.6 → 8.9 | 165.4 → 164.7 | 650 → 651 |
| create type | 4.9 → 4.9 | 11.4 → 13.4 | 6.6 → 8.3 | 40.3 → 43.9 | 663 → 679 |
| create schedule-dialog | 1.0 → 0.4 | 67.3 → 77.9 | 23.9 → 22.5 | 152.8 → 159.6 | 774 → 774 |

Вывод: изменения JS дают **устойчивое улучшение только там, где убирали
работу** (drag, ввод текста вопроса); остальные сценарии — в пределах шума
(±10 %). Ни один сценарий не ухудшился значимо.

Загрузка парно (3–4 прогона, CPU ×6, без сети): изменения в пределах шума по
Script/Layout/Recalc/Task, FCP сильно «плавает» (0.7–2.0 с) из-за момента
первой отрисовки в headless; поэтому вывод «вид и рендер на нормальной машине
не изменились» подтверждается **попиксельным сравнением**, а не FCP.

### 6.2. hd-lite против обычного (парно, CPU ×6)

Загрузка:

| Страница | Script, мс | Layout, мс | Task, мс | FCP, мс |
|---|---:|---:|---:|---:|
| index | 68.2 → 70.6 | 481.4 → **434.5** | 979.2 → **929.9** | 820 → 820 |
| login | 121.2 → **98.2** | 370.6 → **309.7** | 831.1 → **668.9** | 648 → 680 |
| builder | 702.6 → **626.7** | 1080.4 → **1045.3** | 2790.6 → **2619.8** | 824 → 1380 |
| dashboard | 255.0 → **232.2** | 363.5 → **349.7** | 1130.3 → **1057.0** | 632 → 592 |
| create | 83.8 → 89.7 | 722.5 → **702.7** | 1208.4 → 1191 | 1120 → 1068 |

Сумма long tasks на загрузке в headless сильно зависит от момента первой
отрисовки (разброс до сотен мс даже между соседними прогонами), поэтому в этой
таблице не приводится; для builder парный прогон дал 1797 → 1662 мс.

Интерактив:

| Сценарий | Script, мс | Layout, мс | Task, мс | Кадр ср./макс, мс |
|---|---:|---:|---:|---:|
| builder drag-card | 175.6 → **154.0** | 59.6 → **42.9** | 550.3 → **493.1** | 27.7/170.2 → **26.8/150.6** |
| analytics switch-tabs | 0.6 → 0.6 | 125.7 → 139.4 | 333.7 → **315.0** | 55.4/100.2 → 56.5/105.7 |
| builder add-question ×3 | 50.1 → 47.3 | 99.0 → 103.0 | 656.6 → 677.8 | 166.8/192.6 → 171.6/205.9 |

hd-lite помогает на загрузке (в основном за счёт меньшего числа перерисовок
стилей и раскладок) и на drag; на полной перерисовке холста (add-question)
разницы нет. Главный эффект `backdrop-filter`/теней — на GPU/растре, в headless
с `--disable-gpu` он недооценён.

### 6.3. Полные прогоны после (perf-audit)

Загрузка «после» (обычный режим, та же методика, 2 прогона на точку):

#### Slow 4G + CPU ×4

| Страница | FCP, мс | LCP, мс | DCL, мс | load, мс | Long tasks, шт / мс | Script, мс | Layout, шт / мс | RecalcStyle, шт / мс | Трафик, КБ | Запросов |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| index.html | 14908 | 14908 | 14931.9 | 14933.3 | 1 / 120 | 38.5 | 3 / 297 | 4 / 43 | 2763 | 32.5 |
| login.html | 14804 | 14804 | 14816.3 | 14853.5 | 1 / 219 | 68 | 3 / 202.5 | 5 / 35 | 2783 | 30 |
| roles.html | 6600 | 6600 | 214.5 | 6930.7 | 0 / 0 | 2.5 | 1 / 124 | 2 / 25 | 1234 | 10 |
| dashboard.html | 9618 | 9618 | 15096 | 15206.5 | 1 / 125.5 | 132.5 | 5 / 231.5 | 6 / 45 | 2827 | 32 |
| analytics.html | 9748 | 9748 | 14593.4 | 14625.5 | 0 / 0 | 54 | 6.5 / 143 | 7.5 / 41 | 2720 | 30 |
| create.html | 9798 | 9798 | 15579.3 | 15589.1 | 0 / 0 | 48 | 6 / 350 | 9 / 43.5 | 2946 | 31 |
| builder.html | 9698 | 10568 | 15987.4 | 16016.2 | 2.5 / 540.5 | 300.5 | 32 / 555 | 194 / 225.5 | 2961 | 35 |
| admin.html | 1858 | 2552 | 2479.1 | 2482.5 | 1 / 106.5 | 31 | 4 / 164.5 | 15.5 / 22 | 387 | 8 |
| superadmin.html | 382 | 382 | 582.8 | 588.8 | 0 / 0 | 7.5 | 2.5 / 57 | 19.5 / 19 | 0 | 1 |

#### Slow 4G + CPU ×6

| Страница | FCP, мс | LCP, мс | DCL, мс | load, мс | Long tasks, шт / мс | Script, мс | Layout, шт / мс | RecalcStyle, шт / мс | Трафик, КБ | Запросов |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| index.html | 15120 | 15120 | 15202.5 | 15204.4 | 1 / 222.5 | 75 | 3 / 555.5 | 4 / 80.5 | 2762 | 32 |
| login.html | 14854 | 14854 | 14921.4 | 14985.9 | 2 / 437 | 127.5 | 3 / 346.5 | 5 / 58 | 2783 | 30 |
| roles.html | 6760 | 6760 | 240 | 6954.4 | 0 / 0 | 6 | 1 / 244 | 2 / 47 | 1234 | 10 |
| dashboard.html | 9802 | 9802 | 15117.8 | 15319.7 | 2 / 287.5 | 243.5 | 5 / 384.5 | 7 / 85.5 | 2827 | 32 |
| analytics.html | 9900 | 9900 | 14595.9 | 14669.5 | 2 / 173 | 105 | 6 / 255 | 8.5 / 79.5 | 2720 | 30 |
| create.html | 10230 | 10230 | 15591.2 | 15606.6 | 0 / 0 | 87 | 6 / 731 | 10 / 83.5 | 2946 | 31 |
| builder.html | 9944 | 10582 | 16608.1 | 16660.4 | 8 / 1403 | 592 | 36 / 973 | 189.5 / 404.5 | 2961 | 35 |
| admin.html | 1986 | 2736 | 2613 | 2619.3 | 1 / 208.5 | 55 | 4 / 345.5 | 13.5 / 41 | 387 | 8 |
| superadmin.html | 448 | 448 | 585.4 | 596 | 0 / 0 | 13.5 | 3 / 115 | 19.5 / 26 | 0 | 1 |

Цифры совпадают с «до» в пределах разброса (builder ×6: DCL 16532 → 16608,
load 16585 → 16660, script 573 → 592, layout 946 → 973; dashboard ×6:
DCL 15095 → 15118). Это ожидаемо: правки касались рендера и взаимодействий, а
не объёма/сети. hd-lite-прогоны — `_perf/study/after-lite-load.json`; их медианы
в тот день попали под фоновую нагрузку хоста, поэтому в разделах 6.1–6.2
использованы парные прогоны.

| Профиль | Файл | Комментарий |
|---|---|---|
| Slow 4G ×4/×6, обычный | `_perf/study/after-load.json` | в пределах шума от «до» |
| Slow 4G ×4/×6, hd-lite | `_perf/study/after-lite-load.json` | тот прогон шёл при фоновой нагрузке хоста: брать парные цифры выше |
| Интерактив, обычный | `_perf/study/after-interact.json` | то же |
| Интерактив, hd-lite | `_perf/study/after-lite-interact.json` | то же |

Пример (builder, ×6): «до» FCP/DCL/load = 9878/16532/16585 мс, «после» =
9944/16608/16660 мс — то есть **сеть и объём не изменились**, как и ожидалось:
оптимизации были про рендер и взаимодействия.

### 6.4. Визуальная проверка

* `_perf/study/shots/{before,after,lite}/{light,dark}/{page}.png` — 6 страниц ×
  2 темы × 3 состояния.
* **Попиксельный diff before/after: 0 по всем 12 снимкам** (light и dark):
  на нормальных машинах вид не изменился.
* hd-lite визуально отличается только там, где были «стекло»/blur: login и
  create (см. `docs/perf-shots/lite-light-login.png`,
  `lite-light-create.png`, `lite-dark-create.png`). На dashboard/analytics/
  builder/index первый экран hd-lite попиксельно совпал с обычным — снятые
  эффекты там не видны до открытия модальных окон.
* Снимки: [до/после dashboard (light)](perf-shots/after-light-dashboard.png),
  [после dashboard (dark)](perf-shots/after-dark-dashboard.png),
  [после builder (light)](perf-shots/after-light-builder.png),
  [после create (light)](perf-shots/after-light-create.png),
  [lite login (light)](perf-shots/lite-light-login.png),
  [lite create (light)](perf-shots/lite-light-create.png),
  [lite create (dark)](perf-shots/lite-dark-create.png),
  [«Инструкция» после content-visibility](perf-shots/guide-instructions.png).

### 6.5. CPU-профиль

`Profiler` на builder при drag (CPU ×6, self time, мс; полные логи —
`_perf/study/prof-before-builder-drag.log`, `prof-after-builder-drag.log`):

| До | Функция | После | Функция |
|---:|---|---:|---|
| 59.8 | `hdCardSize` (`app-builder-core.js:842`) | 126.2 | `getBoundingClientRect` (native) |
| 59.6 | `getBoundingClientRect` (native) | 24.5 | обработчик `builder-connection-routing.js:1391` |
| 27.9 | обработчик `builder-connection-routing.js:1391` | 22.1 | `renderPanel` |
| 21.4 | `renderPanel` | 17.5 | `builder-branching-scoring.js:89` |
| 16.2 | `builder-branching-scoring.js:89` | 11.9 | `dispatchEvent` |
| 13.3 | `dispatchEvent` | 10.5 | `querySelectorAll` |
| 12.1 | `app-builder-core.js:733` | 8.3 | `appendChild` |
| 8.2 | `geometrySignature` | 8.2 | `builder-question-settings.js:260` |
| 7.7 | `builder-question-settings.js:260` | 7.7 | `app-builder-core.js:733` |
| 7.4 | `querySelectorAll` | 6.9 | `applyPanel233` |

Профиль подтверждает: `hdCardSize` (переизмерение карточек) ушёл из горячих,
но общая работа одного drag в пределах шума — выигрыш виден на медианах
(парные прогоны), а не на одном срезе. На загрузке builder профиль одинаков
до/после: `render` 34→33 мс, `hdCardSize` 21→22 мс; основное время — parse/
compile всех файлов, а не конкретная функция.

## 7. Что отложено и почему

| Что | Почему не сейчас |
|---|---|
| Дробление и минификация CSS, вынос `css/08` для login/index | Правила проекта: не менять порядок/состав CSS, нет сборщика; это следующий шаг вместе с сервером |
| Разбиение JS по страницам (login без builder-модулей) | `tools/check-project.mjs` фиксирует набор и порядок модулей на каждой странице; изменение контракта — отдельная задача с ревью |
| Точечная вставка узла в `addQuestion` вместо `render()` | 8 переопределений `addQuestion` и геометрия связей/разделов из JS: высокий риск сломать стрелки и рамки |
| `content-visibility` на списках карточек | Может менять высоту прокрутки и якоря; на текущих объёмах (5 опросов) выигрыша нет |
| Пережатие webp и удаление неиспользуемых картинок | Guide-картинки уже ленивые (0 запросов на скрытой «Инструкции»), hero — 42 КБ; `profile-bg.png` 1.6 МБ не грузится, но удаление картинок без явной просьбы запрещено |
| `will-change` у `#canvasStage` | Намеренно оставлен: держит холст в слое, без него зум дороже |
| Шрифты | Их нет: используется системный стек, запросов к webfonts нет |
| gzip/brotli, HTTP/2, кэш | Это настройки сервера (nginx), а не статика; измеренный эффект — раздел 8 |

## 8. Что делать дальше (по приоритету)

1. **Сжатие на сервере (самый большой выигрыш).** Тот же код через gzip-стенд
   (`_perf/serve-gzip.mjs`, как `gzip on` в nginx) на Slow 4G + CPU ×6:

   | Страница | FCP без / с gzip | DCL без / с gzip | Трафик |
   |---|---:|---:|---:|
   | builder.html | 9878 → **2456 мс** | 16532 → **4265 мс** | 2952 → **696 КБ** |
   | index.html | 15098 → **4428 мс** | 15163 → **4517 мс** | 2755 → **675 КБ** |
   | dashboard.html | 9808 → **2154 мс** | 15095 → **3906 мс** | 2819 → **658 КБ** |

   Включить `gzip` (или `brotli`) для `text/css`, `application/javascript`,
   `text/html`, `image/svg+xml`; статике — `Cache-Control: public, max-age=…`
   c хэшем в имени или `immutable` для версионированных файлов.
2. **HTTP/2 и один хост.** 28–35 запросов к одному origin: HTTP/2 убирает
   ограничение 6 соединений и очередь, особенно при 200 КБ/с.
3. **Дробление CSS по страницам + минификация** (в перспективе, когда можно
   менять правила): login/index не нуждаются в медицинских диалогах из
   `css/08`; вынести их в отдельный файл и подключать только на builder/
   create/dashboard/analytics. Ожидаемо −0.6…0.7 МБ на login/index.
4. **Разбиение JS по страницам** (login/index/analytics не грузят
   `builder-*`): −0.7…1.0 МБ и меньше parse/compile на слабых машинах.
5. **CDN для статики** и `preconnect` не нужны (один origin), но CDN даст
   близость и HTTP/2/3 из коробки.
6. **Точечные обновления DOM** в `addQuestion`/фильтрах вместо полного
   `render()` — потенциально −40…60 % на добавлении вопроса; отдельная задача
   с браузерными сценариями.
7. **Картинки:** `srcset`/AVIF для guide-снимков (125 КБ → ~60 КБ), удалить из
   дерева неиспользуемые `profile-bg.png` (1.6 МБ), `Example_of_builder.png`
   (338 КБ), `create-bg.jpg` (184 КБ) — только с явного разрешения.
8. **Кэш измерений** уже сделан в v269 (`hdCardSize`, `getStageRect`); при
   следующих правках конструктора сохранять этот подход.

## 9. Как проверить на слабом ноутбуке

1. Chrome → DevTools → **Performance** → шестерёнка → CPU: **6× slowdown**;
   Network → **Slow 4G**. Записать профиль загрузки builder.html и одного
   drag карточки. Смотреть: FCP/LCP, длинные задачи (жёлтые/красные блоки),
   кадры при drag (Main → Frames), Layout/Recalculate Style.
2. **hd-lite:** DevTools → Application → Local Storage →
   `healthdiary_lite_mode_v1 = 1` → перезагрузить. В Elements у `<html>` должен
   появиться класс `hd-lite`; в Computed у `.login-card`/`.start-v26-panel`
   `backdrop-filter: none`, тени 8/24 px. Снять скриншоты light/dark и сравнить
   глазами: «стекла» нет, текст читается, layout не поехал.
3. Выключить: `healthdiary_lite_mode_v1 = 0` (принудительно обычный режим) или
   удалить ключ (автоопределение).
4. Проверить функциональность после правок: перетаскивание карточек и рамок,
   стрелки (общий выход/по варианту), добавление вопроса, ввод текста, зум,
   сохранение/публикация, расписание, импорт, баллы — `tools/verify.ps1
   -SkipBackend` (статика, 42 самотеста подсчёта, 9 страниц в headless Chrome).

## 10. Воспроизведение

```powershell
# статический сервер
node tools/serve-constructor.mjs            # http://127.0.0.1:8765

# «до»: снимок HEAD на 8767 (один раз)
git archive -o _perf/before.tar HEAD HealthDiary_Constructor
mkdir _perf/before-site; tar -xf _perf/before.tar -C _perf/before-site
$env:PORT=8767; node tools/serve-constructor.mjs _perf/before-site/HealthDiary_Constructor

# загрузка «до/после» (2 профиля, 2 прогона)
node tools/perf-audit.mjs --out _perf/study/before-load.json --profiles slow,slow6 --runs 2 `
  --pages index.html,login.html,roles.html,dashboard.html,analytics.html,create.html,builder.html,admin.html,superadmin.html `
  --seed _perf/seed.json
node tools/perf-audit.mjs --out _perf/study/after-load.json --profiles slow,slow6 --runs 2 `
  --pages index.html,login.html,roles.html,dashboard.html,analytics.html,create.html,builder.html,admin.html,superadmin.html `
  --seed _perf/seed.json

# hd-lite
node tools/perf-audit.mjs --out _perf/study/after-lite-load.json --profiles slow,slow6 --runs 2 `
  --pages index.html,login.html,roles.html,dashboard.html,analytics.html,create.html,builder.html,admin.html,superadmin.html `
  --seed _perf/seed-lite.json

# интерактив
node tools/perf-audit.mjs --mode interact --out _perf/study/before-interact.json --profiles slow,slow6 --runs 2 `
  --pages dashboard.html,analytics.html,create.html,builder.html --seed _perf/seed.json

# парные прогоны (главный источник цифр «до/после» и «обычный/lite»)
node _perf/study/pair.mjs builder.html _perf/study/actions/builder-drag.js `
  before=http://127.0.0.1:8767 after=http://127.0.0.1:8765 3
node _perf/study/pair.mjs create.html load norm=http://127.0.0.1:8765 lite=http://127.0.0.1:8765 3 no lite

# скриншоты до/после/lite (light+dark) и попиксельный diff
node _perf/study/shots2.mjs
```

## 11. Файлы

* JSON: `_perf/study/before-load.json`, `after-load.json`,
  `after-lite-load.json`, `before-interact.json`, `after-interact.json`,
  `after-lite-interact.json`, `gzip-load.json`.
* Логи: `_perf/study/before-load.log`, `before-interact.log`,
  `prof-before-builder-drag.log`, `prof-after-builder-drag.log`,
  `prof-before-builder-load.log`, `prof-after-builder-load.log`.
* Профили CPU: `_perf/study/prof-{before,after}-builder-{load,with-action,action}.json`.
* Скриншоты: `_perf/study/shots/**` и `docs/perf-shots/*.png`.

## 12. Проверки

* `node tools/check-project.mjs` — **ВСЁ ЧИСТО** (31 JS, CSS 01–08, ссылки,
  порядок модулей на 9 страницах, defer).
* `node tools/check-scoring.mjs` — **42/42**.
* `node tools/browser-check.mjs http://127.0.0.1:8765` — **ВСЁ ЧИСТО**
  (0 исключений/ошибок/сбоев; login — только ожидаемый
  `net::ERR_CONNECTION_REFUSED` без backend).
* `tools/verify.ps1 -SkipBackend` — **ВСЁ ЧИСТО** (check-project 67 проверок,
  check-scoring 42/42, browser-check 9 страниц; лог — `_perf/study/verify-after.log`).
* Функциональный smoke: drag карточки, стрелки и связи, добавление вопроса,
  ввод текста, зум, фильтры, вкладки аналитики, диалог расписания — выполнялись
  в `pair.mjs`/`perf-audit` без исключений и с ожидаемым результатом
  (координаты меняются, связи рисуются, новые вопросы появляются).
* «Инструкция» после `content-visibility`: вид открывается, первый снимок
  загружается и масштабируется (1590×1620 → 960 px по высоте), остальные
  снимки подгружаются лениво по мере прокрутки — `_perf/study/guide-instructions.png`.
* hd-lite: класс появляется только при флаге/слабом железе, computed-стили
  меняются (таблица в 5.1), drag карточки в lite работает так же, как в обычном
  режиме (`_perf/study/check-lite.mjs`).
