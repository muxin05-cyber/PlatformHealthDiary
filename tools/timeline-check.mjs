#!/usr/bin/env node
/**
 * timeline-check.mjs — браузерный сценарий окна «Расписание прохождений»
 * (адаптивный опрос, v271: периоды вместо «день с/по», пустое расписание по умолчанию).
 *
 * Запуск (нужен статический сервер проекта на 8765):
 *   node tools/timeline-check.mjs [http://127.0.0.1:8765] [outDir]
 *
 * Что проверяет (headless Chrome через DevTools Protocol, без зависимостей):
 *   1.  у адаптивного опроса видна плашка «Адаптивный режим» со статусом
 *       «Расписание не задано…» и кнопкой «Настроить расписание»;
 *   2.  окно открывается пустым: пояснение, кнопки «Добавить период» и готовые
 *       наборы, ни одного периода, meta.repeatPlan отсутствует;
 *   3.  «Сохранить» без правок не пишет план (v234: без изменений — без версии);
 *   4.  три периода 7/6/1 (все / ниже нормы 50 % / итоговый 20 %) дают
 *       «Итого: 7 дней», плашки день 1 / дни 2–6 / день 7 и непрерывный payload;
 *   5.  «Отдельные вопросы»: Q2 «свой» = 3 переживает свёртывание/развёртывание
 *       и попадает в questionThresholds;
 *   6.  готовый набор «Неделя» по кнопке: 3 периода, 7 дней; «Месяц» — 12
 *       периодов, 28 дней;
 *   7.  «Очистить расписание» → пусто, meta без repeatPlan; перезагрузка
 *       восстанавливает сохранённый план и пустое состояние;
 *   8.  в видимом тексте окна и плашки нет слов «пул/таймлайн/срез/порог/блок»;
 *   9.  390 px, тёмная тема, английский язык — скриншоты в docs/audit-schedule/.
 *  10.  (v277) перестановка перетаскиванием: ручка ⋮⋮ в карточке (draggable,
 *       title/aria-label, aria-grabbed), плашки обзора тоже draggable; бросок
 *       наверх делает тест первым (1 test / 2–8 full / 9–14 below / 15 review),
 *       цели подсвечены .is-drop-before/.is-drop-after, источник .hdsch-dragging,
 *       невалидный sourceTestId сбрасывается с предупреждением, Esc отменяет
 *       жест, кнопки ↑/↓ работают как раньше, payload соответствует порядку.
 *  19.  (v281) закрытие окна не теряет правки: крестик «×» и Esc сохраняют план
 *       в meta с тостом «Изменения расписания сохранены», «Отмена» — закрывает
 *       без записи (подсказка «Закрыть без сохранения»), а при ошибке проверки
 *       окно остаётся открытым. У дня тестирования появился сегмент «Все
 *       вопросы / Только ниже нормы»: при «Все вопросах» норма не требуется,
 *       поля скрыты, в payload include:"all". В строке «Норма» — сегмент
 *       «меньше / больше» (threshold.direction и questionThresholds[qid].direction),
 *       чип полосы говорит «выше нормы 40 %» для greater, направление переживает
 *       перезагрузку. Окно расписания: 1180 px в ширину и min(92vh,900px) в
 *       высоту (на 1440×900 — 828 px, на 1920×1080 — 900 px), футер и кнопки
 *       видны, на 390 px — прежняя мобильная раскладка.
 *
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { mkdirSync, writeFileSync, mkdtempSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = process.argv[3] || join(repoRoot, 'docs', 'audit-schedule');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      /* Тело читаем целиком: на Node 24 невычитанный ответ при закрытии сокета
         роняет процесс ассертом undici (assert(!this.paused)). */
      const text = await response.text();
      if (response.ok) return text;
    } catch { /* ещё не поднялся */ }
    if (Date.now() - started > timeoutMs) throw new Error(`не дождались ${url}`);
    await sleep(250);
  }
}

class Cdp {
  constructor(socket) {
    this.socket = socket;
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = [];
    socket.addEventListener('message', (event) => {
      let message;
      try {
        message = JSON.parse(typeof event.data === 'string' ? event.data : String(event.data));
      } catch { return; }
      if (message.id && this.pending.has(message.id)) {
        const { resolve, reject } = this.pending.get(message.id);
        this.pending.delete(message.id);
        if (message.error) reject(new Error(`${message.error.message} (${message.error.code})`));
        else resolve(message.result);
        return;
      }
      for (const listener of this.listeners) listener(message);
    });
  }

  send(method, params = {}, sessionId) {
    const id = this.nextId++;
    const payload = { id, method, params };
    if (sessionId) payload.sessionId = sessionId;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify(payload));
      setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id);
          reject(new Error(`таймаут CDP-команды ${method}`));
        }
      }, 20000);
    });
  }

  on(listener) { this.listeners.push(listener); }
}

async function connect(wsUrl) {
  const socket = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, { once: true });
    socket.addEventListener('error', () => reject(new Error('не удалось подключиться к DevTools')), { once: true });
  });
  return new Cdp(socket);
}

const checks = [];
function check(name, ok, details) {
  checks.push({ name, ok: !!ok, details });
  console.log(`${ok ? 'ok  ' : 'FAIL'}  ${name}${details === undefined ? '' : '  → ' + (typeof details === 'string' ? details : JSON.stringify(details))}`);
}

function main() {
  return run().catch((error) => {
    console.error(error);
    process.exit(1);
  });
}

async function run() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  await waitForHttp(`${baseUrl}/index.html`).catch((error) => {
    console.error(`Сайт недоступен: ${error.message}`);
    console.error('Поднимите сервер: python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor');
    process.exit(1);
  });
  mkdirSync(outDir, { recursive: true });

  const profile = mkdtempSync(join(tmpdir(), 'hd-schedule-'));
  const port = 9300 + Math.floor(Math.random() * 400);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--window-size=1440,960',
    `--user-data-dir=${profile}`,
    `--remote-debugging-port=${port}`,
    'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => { try { chrome.kill(); } catch { /* уже завершён */ } };
  process.on('exit', cleanup);

  let cdp;
  try {
    const version = JSON.parse(await waitForHttp(`http://127.0.0.1:${port}/json/version`));
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const problems = [];
  /* Живой жест мыши (v277): с Input.setInterceptDrags браузер сам присылает
     данные начатого drag — по ним потом шлём dragEnter/dragOver/drop. */
  const interceptedDrags = [];
  cdp.on((message) => {
    if (message.method === 'Input.dragIntercepted' && message.params && message.params.data) {
      interceptedDrags.push(message.params.data);
    }
  });
  cdp.on((message) => {
    if (message.sessionId !== sessionId) return;
    if (message.method === 'Runtime.exceptionThrown') {
      const details = message.params.exceptionDetails || {};
      problems.push(`исключение: ${details.exception?.description || details.text || '?'}`);
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      problems.push(`console.error: ${(message.params.args || []).map((a) => a.value ?? a.description ?? '?').join(' ')}`);
    }
  });
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);

  const evaluate = async (expression) => {
    const result = await cdp.send('Runtime.evaluate', {
      expression: `(function(){try{return (${expression})}catch(e){return {__error:String(e&&e.message||e)}}})()`,
      returnByValue: true,
      awaitPromise: true,
    }, sessionId);
    if (result.exceptionDetails) {
      throw new Error(`${result.exceptionDetails.text || 'ошибка вычисления'}: ${JSON.stringify(result.exceptionDetails).slice(0, 600)}`);
    }
    return result.result.value;
  };
  const shot = async (name) => {
    await evaluate(`(() => {
      const toast = document.getElementById('toast');
      if (toast) toast.classList.remove('show');
      return true;
    })()`).catch(() => {});
    /* Тост прячется переходом — даём анимации закончиться, иначе он попадёт
       в кадр поверх окна. */
    await sleep(400);
    const image = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
    writeFileSync(join(outDir, `${name}.png`), Buffer.from(image.data, 'base64'));
  };
  const navigate = async (url, wait = 1800) => {
    await cdp.send('Page.navigate', { url }, sessionId);
    await sleep(wait);
  };
  const click = async (selector) => evaluate(`(() => {
    const node = document.querySelector(${JSON.stringify(selector)});
    if (!node) return false;
    node.click();
    return true;
  })()`);
  const setInput = async (selector, value) => evaluate(`(() => {
    const input = document.querySelector(${JSON.stringify(selector)});
    if (!input) return { ok: false };
    input.value = ${JSON.stringify(String(value))};
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('change', { bubbles: true }));
    return { ok: true, value: input.value };
  })()`);
  const openModal = async () => {
    const opened = await evaluate(`window.openRepeatTimeline()`);
    await sleep(350);
    return opened;
  };
  /* v281: крестик «×», Esc и клик по фону закрывают окно с автосохранением
     (window.closeRepeatTimeline === closeWithAutosave). Поэтому «просто
     закрыть, ничего не записывая» — только кнопка «Отмена» подвала
     (window.hdtlCancelSchedule). Все прежние «служебные» закрытия сценария
     переведены на неё: раньше closeRepeatTimeline и не писал план. */
  const closeModal = async () => {
    await evaluate(`window.closeRepeatTimeline()`);
    await sleep(220);
  };
  const discardModal = async () => {
    await evaluate(`window.hdtlCancelSchedule()`);
    await sleep(180);
  };
  const payload = async () => evaluate(`(() => {
    const definition = window.hdCollectSurveyDefinition({ commitEditors: false });
    return definition.meta.repeatPlan || null;
  })()`);
  const modalInfo = async () => evaluate(`(() => {
    const modal = document.getElementById('repeatTimelineModal');
    const empty = document.getElementById('hdschEmpty');
    const filled = document.getElementById('hdschFilled');
    return {
      open: modal ? modal.classList.contains('open') : false,
      title: document.getElementById('hdschTitle')?.textContent || '',
      description: document.getElementById('hdschDescription')?.textContent || '',
      emptyVisible: empty ? !empty.hidden : false,
      filledVisible: filled ? !filled.hidden : false,
      emptyText: document.getElementById('hdschEmptyText')?.textContent || '',
      presetsLabel: document.getElementById('hdschPresetsLabel')?.textContent || '',
      addEmpty: document.getElementById('hdschAddEmpty')?.textContent || '',
      addFilled: document.getElementById('hdschAddFilled')?.textContent || '',
      addTestEmpty: document.getElementById('hdschAddTestEmpty')?.textContent || '',
      addTestFilled: document.getElementById('hdschAddTestFilled')?.textContent || '',
      presetWeek: document.getElementById('hdschPresetWeek')?.textContent || '',
      presetMonth: document.getElementById('hdschPresetMonth')?.textContent || '',
      total: document.getElementById('hdschTotal')?.textContent || '',
      totalHidden: document.getElementById('hdschTotal')?.hidden ?? null,
      cards: [...document.querySelectorAll('#hdschList [data-period-id]')].map((card) => card.getAttribute('data-period-id')),
      days: [...document.querySelectorAll('#hdschList [data-hdsch-days]')].map((node) => node.textContent),
      chips: [...document.querySelectorAll('#hdschStrip .hdsch-chip')].map((chip) => chip.textContent.trim()),
      chipTitles: [...document.querySelectorAll('#hdschStrip .hdsch-chip')].map((chip) => chip.getAttribute('title') || ''),
      testCards: [...document.querySelectorAll('#hdschList .hdsch-kind-test')].map((card) => ({
        id: card.getAttribute('data-period-id'),
        aria: card.getAttribute('aria-label') || '',
        tag: card.querySelector('.hdsch-test-tag')?.textContent || '',
        kind: card.querySelector('.hdsch-test-kind')?.textContent || '',
        days: card.querySelector('[data-hdsch-days]')?.textContent || '',
        hasDuration: !!card.querySelector('[data-hdsch-duration]'),
        hasKindSelect: !!card.querySelector('[data-hdsch-kind]'),
        hasNorm: !!card.querySelector('[data-hdsch-norm]'),
        hasMore: !!card.querySelector('[data-hdsch-more]')
      })),
      sources: [...document.querySelectorAll('#hdschList [data-hdsch-source]')].map((select) => ({
        id: select.getAttribute('data-hdsch-source'),
        disabled: select.disabled,
        value: select.value,
        describedBy: select.getAttribute('aria-describedby') || '',
        options: [...select.options].map((option) => option.textContent)
      })),
      issues: document.getElementById('hdschIssues')?.textContent || '',
      clearDisabled: document.getElementById('hdschClear')?.disabled ?? null,
      visibleText: modal ? modal.textContent : '',
      banned: modal ? (modal.textContent.match(/(пул|таймлайн|срез|порог|блок)/gi) || []) : []
    };
  })()`);
  const adaptiveInfo = async () => evaluate(`(() => {
    const box = document.getElementById('builderAdaptiveBlock');
    return {
      exists: !!box,
      hidden: box ? box.classList.contains('hidden') : null,
      status: document.getElementById('builderAdaptiveStatus')?.textContent || '',
      title: document.getElementById('builderAdaptiveTitle')?.textContent || '',
      button: document.getElementById('builderAdaptiveBtn')?.textContent.trim() || '',
      buttonText: document.querySelector('#builderAdaptiveBtn .structure-adaptive-btn-text')?.textContent || '',
      banned: box ? (box.textContent.match(/(пул|таймлайн|срез|порог|блок)/gi) || []) : []
    };
  })()`);
  const debugState = async () => evaluate(`window.hdtlDebugState()`);
  const saveAndPayload = async () => {
    const saved = await evaluate(`window.saveRepeatTimeline()`);
    await sleep(250);
    return { saved, plan: await payload() };
  };
  const totalOf = (plan) => plan.blocks.reduce((sum, block) => sum + (block.toDay - block.fromDay + 1), 0);

  /* ── Подготовка: адаптивный опрос без расписания ─────────────── */
  await navigate(`${baseUrl}/index.html`, 900);
  await evaluate(`(() => {
    const payload = {
      currentSurveyId: 'schedule-v271',
      surveyMeta: {
        title: 'Расписание (тест)', type: 'Дневник', category: 'Тест', description: '',
        icon: 'leaf', access: 'closed',
        repeatMode: 'adaptive', repeatCycleDays: 30,
        schedule: { mode: 'daily', time: '09:00', times: ['09:00'], days: [0,1,2,3,4,5,6], monthDay: 1, timezone: 'Europe/Moscow' }
      },
      sections: [{ id: 1, title: 'Раздел 1', description: '', collapsed: false }],
      questions: [
        { id: 1, sectionId: 1, x: 80, y: 100, text: 'Вопрос 1: самочувствие', type: 'single', options: ['Да','Нет'], optionWeights: [0,1] },
        { id: 2, sectionId: 1, x: 420, y: 100, text: 'Вопрос 2: боль', type: 'single', options: ['Да','Нет'], optionWeights: [0,1] }
      ],
      rules: []
    };
    localStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1', JSON.stringify(payload));
    return 'seed';
  })()`);

  await navigate(`${baseUrl}/builder.html`, 1800);
  check('конструктор открылся', (await evaluate(`!!document.getElementById('builderScreen')`)) === true);

  /* ── 1. Плашка «Адаптивный режим» ───────────────────────────── */
  const block = await adaptiveInfo();
  check('плашка: статус «Расписание не задано…», кнопка «Настроить расписание»',
    block.exists && block.hidden === false
    && block.status === 'Расписание не задано — пациент проходит все вопросы каждый день'
    && block.buttonText === 'Настроить расписание'
    && block.title === 'Адаптивный режим',
    block);
  await shot('01-builder-adaptive-block');

  /* ── 2. Пустое окно ─────────────────────────────────────────── */
  check('окно расписания открывается', (await openModal()) === true);
  const empty = await modalInfo();
  check('окно пустое: пояснение, две кнопки, нет периодов и итога',
    empty.open === true
    && empty.title === 'Расписание прохождений'
    && empty.emptyVisible === true && empty.filledVisible === false
    && empty.emptyText === 'Расписание пока не задано. Сейчас пациент проходит все вопросы каждый день. Добавьте периоды или возьмите готовое.'
    && empty.presetsLabel === 'Взять готовое:'
    && /Добавить период/.test(empty.addEmpty)
    && /Добавить день тестирования/.test(empty.addTestEmpty)
    && empty.presetWeek === 'Неделя' && empty.presetMonth === 'Месяц'
    && empty.cards.length === 0 && empty.chips.length === 0
    && empty.totalHidden === true && empty.clearDisabled === true,
    empty);
  check('пустой план в meta не добавлен', (await evaluate(`Object.prototype.hasOwnProperty.call(surveyMeta,'repeatPlan')`)) === false);
  check('в видимом тексте окна нет слов пул/таймлайн/срез/порог/блок', empty.banned.length === 0, empty.banned);
  check('в плашке нет слов пул/таймлайн/срез/порог/блок', block.banned.length === 0, block.banned);
  const focusTrap = await evaluate(`(() => {
    const modal = document.getElementById('repeatTimelineModal');
    const focusables = [...modal.querySelectorAll('button,input,select,textarea,[tabindex="0"]')]
      .filter((element) => !element.disabled && element.offsetParent !== null);
    if (focusables.length < 2) return { ok: false, count: focusables.length };
    const last = focusables[focusables.length - 1];
    last.focus();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true }));
    return { ok: document.activeElement === focusables[0], count: focusables.length };
  })()`);
  check('клавиатура: Tab с последнего элемента возвращает фокус в окно', focusTrap.ok === true, focusTrap);
  const aria = await evaluate(`(() => {
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    return {
      role: dialog?.getAttribute('role') || '',
      modal: dialog?.getAttribute('aria-modal') || '',
      labelled: dialog?.getAttribute('aria-labelledby') || '',
      anchor: document.getElementById('hdschAnchor')?.getAttribute('role') || '',
      anchorLabel: document.getElementById('hdschAnchor')?.getAttribute('aria-label') || ''
    };
  })()`);
  check('aria: dialog + radiogroup отсчёта подписаны',
    aria.role === 'dialog' && aria.modal === 'true' && aria.labelled === 'hdschTitle'
    && aria.anchor === 'radiogroup' && aria.anchorLabel === 'Отсчёт дней', aria);
  await shot('02-schedule-empty-1440');

  /* Esc закрывает окно */
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await sleep(250);
  const escaped = await evaluate(`(() => ({
    closed: document.getElementById('repeatTimelineModal')?.classList.contains('open') === false,
    ariaHidden: document.getElementById('repeatTimelineModal')?.getAttribute('aria-hidden')
  }))()`);
  check('Esc закрывает окно расписания', escaped.closed === true && escaped.ariaHidden === 'true', escaped);

  /* ── 3. «Сохранить» без правок не пишет план ─────────────────── */
  await openModal();
  const untouched = await saveAndPayload();
  check('пустое окно без правок: план не записан, тост «не изменено»',
    untouched.saved === true && untouched.plan === null
    && /не изменено/.test(await evaluate(`document.getElementById('toast')?.textContent || ''`)), untouched);

  /* ── 4. Три периода 7/6/1 → 14 дней ──────────────────────────── */
  await openModal();
  await click('#hdschAddEmpty');
  await sleep(250);
  await click('#hdschAddFilled');
  await sleep(200);
  await click('#hdschAddFilled');
  await sleep(250);
  let afterAdd = await modalInfo();
  check('«Добавить период» добавил три периода', afterAdd.cards.length === 3, afterAdd);
  check('в заполненном окне под списком две кнопки — период и день тестирования',
    /Добавить период/.test(afterAdd.addFilled) && /Добавить день тестирования/.test(afterAdd.addTestFilled),
    { addFilled: afterAdd.addFilled, addTestFilled: afterAdd.addTestFilled });

  await setInput('[data-hdsch-duration="b2"]', '6');
  await setInput('[data-hdsch-duration="b3"]', '1');
  await sleep(200);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b2"]');
    select.value = 'below';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(250);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b3"]');
    select.value = 'review';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(250);
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '20');
  await sleep(250);

  afterAdd = await modalInfo();
  check('три периода: «Итого: 14 дней, затем начало заново»',
    afterAdd.total === 'Итого: 14 дней, затем начало заново'
    && afterAdd.totalHidden === false, afterAdd.total);
  check('плашки обзора: 1–7 / 8–13 / 14',
    afterAdd.chips.length === 3
    && /1–7/.test(afterAdd.chipTitles[0]) && /8–13/.test(afterAdd.chipTitles[1]) && /день 14/.test(afterAdd.chipTitles[2])
    && /все вопросы/.test(afterAdd.chipTitles[0]) && /ниже нормы 50 %/.test(afterAdd.chipTitles[1]) && /итоговый 20 %/.test(afterAdd.chipTitles[2]),
    afterAdd.chipTitles);
  check('в карточках подписаны дни 1–7 / 8–13 / 14',
    afterAdd.days.join('|') === 'дни 1–7|дни 8–13|день 14', afterAdd.days);
  check('без ошибок и предупреждений блок проверки пуст — надписи «Проверка пройдена» нет',
    afterAdd.issues.trim() === '' && !/Проверка пройдена/.test(afterAdd.visibleText)
    && afterAdd.banned.length === 0, { issues: afterAdd.issues, banned: afterAdd.banned });
  const cardAria = await evaluate(`(() => {
    const card = document.querySelector('[data-period-id="b2"]');
    const more = document.querySelector('[data-hdsch-more="b2"]');
    const norm = card?.querySelector('.hdsch-norm');
    return {
      card: card?.getAttribute('role') || '',
      cardLabel: card?.getAttribute('aria-label') || '',
      normRole: norm?.getAttribute('role') || '',
      normLabel: norm?.getAttribute('aria-label') || '',
      moreExpanded: more?.getAttribute('aria-expanded') || '',
      moreControls: more?.getAttribute('aria-controls') || ''
    };
  })()`);
  check('aria: группа периода, «Норма» и «Отдельные вопросы» подписаны',
    cardAria.card === 'group' && /^Период 2, дни 8–13/.test(cardAria.cardLabel)
    /* v281: .hdsch-norm стал role="group" — внутри две радиогруппы
       (направление «меньше/больше» и способ нормы «% / балл»), вложенные
       radiogroup были бы невалидной разметкой. */
    && cardAria.normRole === 'group' && /^Норма — Период 2/.test(cardAria.normLabel)
    && cardAria.moreExpanded === 'false' && cardAria.moreControls === 'hdschMore-b2', cardAria);
  await shot('03-schedule-three-periods');

  const savedThree = await saveAndPayload();
  const planThree = savedThree.plan;
  check('payload: cycleDays 14, непрерывные блоки 1–7 / 8–13 / 14–14',
    planThree && planThree.anchoring === 'cycle' && planThree.cycleDays === 14
    && planThree.blocks.length === 3
    && planThree.blocks.map((b) => `${b.fromDay}-${b.toDay}`).join('|') === '1-7|8-13|14-14',
    planThree && planThree.blocks.map((b) => `${b.fromDay}-${b.toDay}`));
  check('payload: типы все / ниже нормы / итоговый и нормы 50 / 50 / 20',
    planThree.blocks.map((b) => b.kind).join('|') === 'full|below|review'
    && planThree.blocks.map((b) => b.threshold.value).join('|') === '50|50|20'
    && planThree.blocks.map((b) => b.include).join('|') === 'all|below|below',
    planThree && planThree.blocks.map((b) => ({ kind: b.kind, value: b.threshold.value, include: b.include })));

  /* ── 5. Отдельные вопросы: Q2 «свой» = 3 ────────────────────── */
  await openModal();
  await click('[data-hdsch-more="b2"]');
  await sleep(250);
  const expanded = await evaluate(`(() => {
    const button = document.querySelector('[data-hdsch-more="b2"]');
    const panel = document.getElementById('hdschMore-b2');
    return {
      pressed: button?.getAttribute('aria-expanded') || '',
      panelVisible: panel ? !panel.hidden : false,
      hasOwnQ2: !!document.querySelector('[data-period-id="b2"] [data-hdsch-own="2"]'),
      hasPickQ2: !!document.querySelector('[data-period-id="b2"] [data-hdsch-pick="2"]'),
      include: [...document.querySelectorAll('[data-period-id="b2"] [data-hdsch-include]')].map((input) => input.value)
    };
  })()`);
  check('«Отдельные вопросы» раскрывается: «Какие вопросы» и список вопросов',
    expanded.pressed === 'true' && expanded.panelVisible === true
    && expanded.hasOwnQ2 === true && expanded.include.join('|') === 'all|below|selected', expanded);
  await evaluate(`document.querySelector('[data-period-id="b2"] [data-hdsch-uniform]').click()`);
  await sleep(200);
  await evaluate(`document.querySelector('[data-period-id="b2"] [data-hdsch-own="2"]').click()`);
  await sleep(200);
  await setInput('[data-period-id="b2"] [data-hdsch-qvalue="2"]', '3');
  await sleep(200);
  await shot('04-schedule-details');
  await click('[data-hdsch-more="b2"]');
  await sleep(200);
  await click('[data-hdsch-more="b2"]');
  await sleep(250);
  const persisted = await evaluate(`(() => {
    const input = document.querySelector('[data-period-id="b2"] [data-hdsch-qvalue="2"]');
    const own = document.querySelector('[data-period-id="b2"] [data-hdsch-own="2"]');
    return { value: input ? input.value : null, checked: own ? own.checked : null, disabled: input ? input.disabled : null };
  })()`);
  check('свёртывание/развёртывание сохраняет «свой» порог Q2 = 3',
    persisted.checked === true && persisted.value === '3' && persisted.disabled === false, persisted);
  const savedDetails = await saveAndPayload();
  const q2 = savedDetails.plan.blocks.find((b) => b.id === 'b2');
  check('payload: questionThresholds["2"] = { percent, 3 }',
    q2 && q2.questionThresholds && q2.questionThresholds['2']
    && q2.questionThresholds['2'].mode === 'percent' && q2.questionThresholds['2'].value === 3,
    q2 && q2.questionThresholds);

  /* ── 6. Пресеты «Неделя» / «Месяц» по кнопке ────────────────── */
  await openModal();
  await click('#hdschClear');
  await sleep(250);
  const clearedDraft = await modalInfo();
  check('«Очистить расписание» очищает черновик и показывает пустое состояние',
    clearedDraft.cards.length === 0 && clearedDraft.emptyVisible === true
    && clearedDraft.filledVisible === false && clearedDraft.clearDisabled === true, clearedDraft.cards);
  await click('#hdschPresetMonth');
  await sleep(350);
  const monthDraft = await debugState();
  check('готовый набор «Месяц»: 12 периодов, 28 дней',
    monthDraft && monthDraft.plan.blocks.length === 12 && monthDraft.total === 28
    && monthDraft.plan.cycleDays === 28, monthDraft && { blocks: monthDraft.plan.blocks.length, total: monthDraft.total });
  await click('#hdschClear');
  await sleep(250);
  await click('#hdschPresetWeek');
  await sleep(350);
  const weekInfo = await modalInfo();
  check('готовый набор «Неделя»: 3 периода, «Итого: 7 дней»',
    weekInfo.cards.length === 3 && weekInfo.total === 'Итого: 7 дней, затем начало заново'
    && weekInfo.days.join('|') === 'день 1|дни 2–6|день 7',
    { cards: weekInfo.cards.length, total: weekInfo.total, days: weekInfo.days });
  await shot('05-schedule-preset-week');
  const savedWeek = await saveAndPayload();
  check('payload «Недели»: 1–1 full 50 / 2–6 below 50 / 7–7 review 20, cycleDays 7',
    savedWeek.plan && savedWeek.plan.cycleDays === 7
    && savedWeek.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}:${b.kind}:${b.threshold.value}`).join('|') === '1-1:full:50|2-6:below:50|7-7:review:20',
    savedWeek.plan && savedWeek.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}:${b.kind}:${b.threshold.value}`));
  const sanitizedPayload = await evaluate(`(() => {
    const plan = window.hdtlNormalizePlan({
      anchoring: 'cycle',
      blocks: [{ id: 'b1', fromDay: 1, toDay: 9, kind: 'full', include: 'all',
        threshold: { mode: 'percent', value: null }, questionIds: [999] }]
    });
    return window.hdtlPlanPayload(plan);
  })()`);
  check('payload: пустая норма скрытого периода и чужой вопрос не ломают контракт',
    sanitizedPayload && sanitizedPayload.blocks[0].threshold.value === 50
    && Number.isInteger(sanitizedPayload.blocks[0].threshold.value)
    && sanitizedPayload.blocks[0].questionIds.length === 0, sanitizedPayload && sanitizedPayload.blocks[0]);

  /* ── 7. Перезагрузка восстанавливает план ───────────────────── */
  const beforeReload = await payload();
  await navigate(`${baseUrl}/builder.html`, 1900);
  const afterReload = await evaluate(`(() => ({
    plan: window.hdtlMetaPlan(),
    status: document.getElementById('builderAdaptiveStatus')?.textContent || ''
  }))()`);
  check('перезагрузка: план восстановлен из определения',
    afterReload.plan && JSON.stringify(afterReload.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}:${b.kind}`))
      === JSON.stringify(beforeReload.blocks.map((b) => `${b.fromDay}-${b.toDay}:${b.kind}`)),
    afterReload.plan && afterReload.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}:${b.kind}`));
  check('статус плашки: «7 дней · 3 периода»', afterReload.status === '7 дней · 3 периода', afterReload.status);

  /* ── 7b. Открыть/закрыть без правок ─────────────────────────── */
  await openModal();
  const unchangedPlan = await saveAndPayload();
  check('существующий план без правок не перезаписывается',
    unchangedPlan.saved === true && unchangedPlan.plan !== null
    && /не изменено/.test(await evaluate(`document.getElementById('toast')?.textContent || ''`)), unchangedPlan);

  /* ── 7c. Календарный отсчёт: границы месяца и покрытие ──────── */
  await openModal();
  const monthLength = await evaluate(`window.hdtlMonthDays()`);
  await evaluate(`(() => { const input = document.querySelector('#hdschAnchor input[value="calendar"]'); input.click(); return input.checked; })()`);
  await sleep(350);
  const calendar = await modalInfo();
  const calendarTotalText = await evaluate(`(() => {
    const length = window.hdtlMonthDays();
    const word = (typeof plural === 'function') ? plural(length, 'день', 'дня', 'дней') : 'дней';
    return 'Итого: весь месяц (' + length + ' ' + word + '); повторяется с 1-го числа месяца Последний период продлён до конца месяца.';
  })()`);
  check('календарный отсчёт: «Итого: весь месяц (N дней); повторяется с 1-го числа месяца»',
    calendar.total === calendarTotalText,
    { total: calendar.total, expected: calendarTotalText, monthLength });
  check('календарный отсчёт: последний период продлён до конца месяца (дни 7–N · до конца месяца)',
    calendar.days.join('|') === `день 1|дни 2–6|дни 7–${monthLength} · до конца месяца`,
    calendar.days);
  check('календарный отсчёт: полоса обзора показывает границы месяца (1 / 2–6 / 7–N)',
    calendar.chips.length === 3
    && /^1\b/.test(calendar.chips[0]) && /^2–6\b/.test(calendar.chips[1]) && new RegExp(`^7–${monthLength}\\b`).test(calendar.chips[2]),
    calendar.chips);
  const calendarPayload = await evaluate(`(() => {
    const draft = window.hdtlDebugState().plan;
    const plan = window.hdtlPlanPayload(draft);
    const problems = [];
    if (!plan) return { plan: null, problems: ['нет плана'] };
    if (!(plan.cycleDays >= 7 && plan.cycleDays <= 90)) problems.push('cycleDays ' + plan.cycleDays);
    plan.blocks.forEach((block, index) => {
      if (block.fromDay < 1 || block.toDay > 31) problems.push('день вне 1..31 у блока ' + (index + 1));
      if (block.fromDay > block.toDay) problems.push('fromDay > toDay у блока ' + (index + 1));
    });
    for (let i = 1; i < plan.blocks.length; i += 1) {
      if (plan.blocks[i].fromDay <= plan.blocks[i - 1].toDay) problems.push('пересечение блоков ' + i);
    }
    return { plan, problems };
  })()`);
  check('payload календаря: cycleDays = длине месяца, последний блок toDay = длине месяца, контракт RepeatPlan соблюдён',
    calendarPayload.plan
    && calendarPayload.plan.anchoring === 'calendar'
    && calendarPayload.plan.cycleDays === monthLength
    && calendarPayload.plan.blocks[calendarPayload.plan.blocks.length - 1].toDay === monthLength
    && calendarPayload.problems.length === 0,
    { anchoring: calendarPayload.plan && calendarPayload.plan.anchoring,
      cycleDays: calendarPayload.plan && calendarPayload.plan.cycleDays,
      blocks: calendarPayload.plan && calendarPayload.plan.blocks.map((block) => `${block.fromDay}-${block.toDay}`),
      problems: calendarPayload.problems });
  const calendarHintText = await evaluate(`document.getElementById('hdschHint')?.textContent || ''`);
  check('календарный отсчёт: подсказка объясняет продление до конца месяца',
    /Календарный отсчёт/.test(calendarHintText) && /продлевается до его конца/.test(calendarHintText),
    calendarHintText);
  await shot('02b-schedule-calendar-month');
  await evaluate(`(() => { const input = document.querySelector('#hdschAnchor input[value="cycle"]'); input.click(); return input.checked; })()`);
  await sleep(300);
  const backToCycle = await modalInfo();
  check('возврат к «Дням цикла»: дни и итог снова по длительностям (1 / 2–6 / 7, 7 дней)',
    backToCycle.days.join('|') === 'день 1|дни 2–6|день 7'
    && backToCycle.total === 'Итого: 7 дней, затем начало заново',
    { days: backToCycle.days, total: backToCycle.total });
  await discardModal();

  /* ── 7d. Пустая длительность блокирует сохранение ───────────── */
  await openModal();
  await setInput('[data-hdsch-duration="b1"]', '');
  await sleep(250);
  const emptyDuration = await evaluate(`(() => ({
    issues: document.getElementById('hdschIssues')?.textContent || '',
    saved: window.saveRepeatTimeline(),
    stillOpen: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true
  }))()`);
  check('пустая длительность: ошибка и сохранение заблокировано',
    /Укажите длительность периода 1/.test(emptyDuration.issues) && emptyDuration.saved === false && emptyDuration.stillOpen === true,
    emptyDuration);
  await setInput('[data-hdsch-duration="b1"]', '7');
  await sleep(200);
  await discardModal();

  /* ── 7f. Минимум 7 дней: контракт repeatPlan (cycleDays 7..90) ─ */
  await openModal();
  await click('#hdschClear');
  await sleep(200);
  await click('#hdschAddEmpty');
  await sleep(250);
  await setInput('[data-hdsch-duration="b1"]', '3');
  await sleep(250);
  const tooShort = await evaluate(`(() => ({
    issues: document.getElementById('hdschIssues')?.textContent || '',
    saved: window.saveRepeatTimeline(),
    stillOpen: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true
  }))()`);
  check('итого меньше 7 дней: ошибка и сохранение заблокировано',
    /меньше 7 дней/.test(tooShort.issues) && tooShort.saved === false && tooShort.stillOpen === true,
    tooShort);
  await discardModal();

  /* ── 7e. Нет периода «Все вопросы» — мягкое предупреждение ──── */
  await openModal();
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b1"]');
    select.value = 'below';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(300);
  const warningInfo = await modalInfo();
  const savedWarning = await saveAndPayload();
  check('нет «Все вопросы»: предупреждение, сохранение проходит',
    /Нет ни одного периода «Все вопросы»/.test(warningInfo.issues)
    && savedWarning.saved === true
    && /предупрежд/.test(await evaluate(`document.getElementById('toast')?.textContent || ''`))
    && savedWarning.plan && savedWarning.plan.blocks.every((b) => b.kind !== 'full'),
    { issues: warningInfo.issues, saved: savedWarning.saved });

  /* ── 8. Очистка и сохранение без repeatPlan ─────────────────── */
  await openModal();
  await click('#hdschClear');
  await sleep(250);
  await shot('06-schedule-cleared');
  const savedClear = await saveAndPayload();
  check('очистка: meta без repeatPlan, тост «Расписание очищено»',
    savedClear.saved === true && savedClear.plan === null
    && (await evaluate(`Object.prototype.hasOwnProperty.call(surveyMeta,'repeatPlan')`)) === false
    && /очищено/.test(await evaluate(`document.getElementById('toast')?.textContent || ''`)), savedClear);
  await navigate(`${baseUrl}/builder.html`, 1900);
  const afterClearReload = await evaluate(`(() => ({
    hasPlan: Object.prototype.hasOwnProperty.call(surveyMeta, 'repeatPlan'),
    status: document.getElementById('builderAdaptiveStatus')?.textContent || ''
  }))()`);
  check('перезагрузка после очистки: плана нет, статус пустого расписания',
    afterClearReload.hasPlan === false
    && afterClearReload.status === 'Расписание не задано — пациент проходит все вопросы каждый день', afterClearReload);

  /* Вернём план для визуальных проверок. */
  await openModal();
  await click('#hdschPresetWeek');
  await sleep(300);
  await evaluate(`window.saveRepeatTimeline()`);
  await sleep(300);

  /* ── 9. 390 px ──────────────────────────────────────────────── */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, sessionId);
  await sleep(300);
  await openModal();
  const mobile = await evaluate(`(() => {
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    const rect = dialog.getBoundingClientRect();
    const header = document.querySelector('.hdsch-head');
    return {
      width: Math.round(rect.width), viewport: window.innerWidth,
      overflowX: rect.right > window.innerWidth + 1 || rect.left < -1,
      scrollOverflow: document.documentElement.scrollWidth > window.innerWidth + 1,
      headerVisible: header ? header.getBoundingClientRect().height > 0 : false
    };
  })()`);
  check('390 px: окно помещается, горизонтальной прокрутки нет',
    mobile.overflowX === false && mobile.scrollOverflow === false && mobile.width <= mobile.viewport, mobile);
  await shot('07-schedule-390');
  await discardModal();
  await cdp.send('Emulation.clearDeviceMetricsOverride', {}, sessionId);

  /* ── 10. Тёмная тема ────────────────────────────────────────── */
  await evaluate(`document.documentElement.setAttribute('data-hd-theme','dark')`);
  await sleep(200);
  await openModal();
  const darkState = await evaluate(`(() => {
    const parse = (value) => (String(value).match(/\\d+/g) || []).slice(0, 3).map(Number);
    const sum = (values) => (values || []).reduce((total, item) => total + item, 0);
    const dialog = document.querySelector('.hdsch-dialog');
    const card = document.querySelector('.hdsch-period');
    const dialogStyle = dialog ? getComputedStyle(dialog) : null;
    const cardStyle = card ? getComputedStyle(card) : null;
    return {
      dialogDark: sum(parse(dialogStyle?.backgroundImage || '')) < 260,
      cardDark: sum(parse(cardStyle?.backgroundColor || '')) < 260,
      text: dialogStyle ? dialogStyle.color : ''
    };
  })()`);
  check('тёмная тема: окно и карточка периода тёмные', darkState.dialogDark === true && darkState.cardDark === true, darkState);
  await shot('08-schedule-dark');
  await discardModal();
  await evaluate(`document.documentElement.setAttribute('data-hd-theme','light')`);
  await sleep(150);

  /* ── 11. Английский язык ────────────────────────────────────── */
  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','en');
    document.documentElement.setAttribute('lang','en');
    if (typeof window.hdRepeatSyncAdaptiveBlock === 'function') window.hdRepeatSyncAdaptiveBlock();
    return 'en';
  })()`);
  await sleep(250);
  const enBlock = await adaptiveInfo();
  check('EN: плашка и кнопка переведены',
    enBlock.title === 'Adaptive mode' && enBlock.buttonText === 'Set up the schedule'
    && /^7 days · 3 periods$/.test(enBlock.status), enBlock);
  await openModal();
  const enModal = await modalInfo();
  const enTexts = await evaluate(`(() => ({
    title: document.getElementById('hdschTitle')?.textContent || '',
    empty: document.getElementById('hdschEmptyText')?.textContent || '',
    total: document.getElementById('hdschTotal')?.textContent || '',
    add: document.getElementById('hdschAddFilled')?.textContent || '',
    presets: document.getElementById('hdschPresetsLabel')?.textContent || '',
    week: document.getElementById('hdschPresetWeek')?.textContent || '',
    hint: document.getElementById('hdschHint')?.textContent || '',
    kindOptions: [...document.querySelectorAll('[data-hdsch-kind="b2"] option')].map((option) => option.textContent),
    chip: document.querySelector('#hdschStrip .hdsch-chip')?.textContent || '',
    more: document.querySelector('[data-hdsch-more="b2"]')?.textContent || ''
  }))()`);
  check('EN: окно, итог, пресеты и типы периодов переведены',
    enTexts.title === 'Survey schedule'
    && enTexts.total === 'Total: 7 days, then it starts over'
    && /Add a period/.test(enTexts.add) && enTexts.presets === 'Use a ready-made one:'
    && enTexts.week === 'Week'
    && enTexts.kindOptions.join('|') === 'All questions|Only below the norm|Final survey|Pause'
    && /all questions/.test(enTexts.chip)
    && /Individual questions/.test(enTexts.more)
    && /Duration, days/.test(enTexts.hint),
    enTexts);
  await shot('09-schedule-en');
  const enHint = await evaluate(`typeof hdT === 'function' ? hdT('Расписание прохождений настраивается в конструкторе (кнопка «Настроить расписание»).') : ''`);
  check('EN: подсказка на экране создания переведена словарём',
    /survey schedule is set up in the builder/i.test(enHint), enHint);
  await discardModal();
  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','ru');
    document.documentElement.setAttribute('lang','ru');
    if (typeof window.hdRepeatSyncAdaptiveBlock === 'function') window.hdRepeatSyncAdaptiveBlock();
    return 'ru';
  })()`);

  /* ── 12. Экран создания: подсказка про расписание ───────────── */
  await navigate(`${baseUrl}/create.html`, 1500);
  const createHint = await evaluate(`document.querySelector('#repeatDetails .repeat-timeline-hint')?.textContent || ''`);
  check('создание: подсказка «Настроить расписание» без слова «таймлайн»',
    /Настроить расписание/.test(createHint) && !/таймлайн/i.test(createHint), createHint);

  /* ── 13. Старый план: длительности из fromDay/toDay ─────────── */
  await navigate(`${baseUrl}/index.html`, 900);
  await evaluate(`(() => {
    const payload = {
      currentSurveyId: 'schedule-legacy',
      surveyMeta: {
        title: 'Старый план', type: 'Дневник', category: 'Тест', description: '',
        icon: 'leaf', access: 'closed', repeatMode: 'adaptive',
        repeatPlan: {
          anchoring: 'cycle', cycleDays: 30,
          blocks: [
            { id: 'b1', fromDay: 1, toDay: 7, kind: 'full', uniformThreshold: true,
              threshold: { mode: 'percent', value: 50 }, questionThresholds: {},
              include: 'all', questionIds: [], affectsNext: false, patientTitle: 'Все вопросы' },
            { id: 'b2', fromDay: 10, toDay: 20, kind: 'below', uniformThreshold: true,
              threshold: { mode: 'percent', value: 40 }, questionThresholds: {},
              include: 'below', questionIds: [], affectsNext: false, patientTitle: 'Короткое прохождение' }
          ]
        },
        schedule: { mode: 'daily', time: '09:00', times: ['09:00'], days: [0,1,2,3,4,5,6], monthDay: 1, timezone: 'Europe/Moscow' }
      },
      sections: [{ id: 1, title: 'Раздел 1', description: '', collapsed: false }],
      questions: [{ id: 1, sectionId: 1, x: 80, y: 100, text: 'Вопрос 1', type: 'single', options: ['Да','Нет'], optionWeights: [0,1] }],
      rules: []
    };
    localStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1', JSON.stringify(payload));
    return 'seed-legacy';
  })()`);
  await navigate(`${baseUrl}/builder.html`, 1800);
  await openModal();
  const legacy = await modalInfo();
  const legacyStatus = await evaluate(`document.getElementById('builderAdaptiveStatus')?.textContent || ''`);
  check('старый план с пропуском читается как 1–7 и 8–18, итого 18 дней',
    legacyStatus === '18 дней · 2 периода'
    && legacy.days.join('|') === 'дни 1–7|дни 8–18'
    && legacy.total === 'Итого: 18 дней, затем начало заново',
    { status: legacyStatus, days: legacy.days, total: legacy.total });
  const legacySave = await saveAndPayload();
  check('старый план без правок не перезаписывается в meta',
    legacySave.saved === true && legacySave.plan !== null
    && /не изменено/.test(await evaluate(`document.getElementById('toast')?.textContent || ''`))
    && legacySave.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}`).join('|') === '1-7|10-20',
    legacySave.plan && legacySave.plan.blocks.map((b) => `${b.fromDay}-${b.toDay}`));

  /* ── 14. Календарный режим: не длиннее 31 дня ───────────────── */
  await openModal();
  await click('#hdschClear');
  await sleep(200);
  await click('#hdschPresetMonth');
  await sleep(300);
  await click('#hdschAddEmpty');
  await sleep(300);
  await evaluate(`(() => { const input = document.querySelector('#hdschAnchor input[value="calendar"]'); input.click(); return input.checked; })()`);
  await sleep(300);
  const calendarLong = await evaluate(`(() => ({
    issues: document.getElementById('hdschIssues')?.textContent || '',
    total: document.getElementById('hdschTotal')?.textContent || '',
    saved: window.saveRepeatTimeline()
  }))()`);
  check('календарный режим: больше 31 дня блокируется с понятной ошибкой',
    /не больше 31 дня/.test(calendarLong.issues) && calendarLong.saved === false,
    calendarLong);
  await discardModal();

  /* ── 15. Правая панель: блока порога нет, старые значения не пишутся ── */
  await navigate(`${baseUrl}/builder.html`, 1800);
  const panel = await evaluate(`(() => {
    selectedQuestionId = questions[0].id;
    window.renderPanel();
    const props = document.getElementById('properties');
    const read = () => ({
      blocks: props.querySelectorAll('[data-hd-repeat-threshold]').length,
      title: props.textContent.indexOf('Порог для повторного прохождения')
    });
    const adaptive = read();
    surveyMeta.repeatMode = 'normal';
    window.renderPanel();
    const normal = read();
    surveyMeta.repeatMode = 'adaptive';
    window.renderPanel();
    return { adaptive, normal, title: document.getElementById('properties')?.textContent.slice(0, 0) || '' };
  })()`);
  check('в адаптивном режиме в правой панели нет блока «Порог для повторного прохождения»',
    panel.adaptive.blocks === 0 && panel.adaptive.title < 0, panel.adaptive);
  check('в обычном режиме в правой панели тоже нет блока порога',
    panel.normal.blocks === 0 && panel.normal.title < 0, panel.normal);
  const definition = await evaluate(`(() => {
    const questionId = questions[0].id;
    const target = questions[questions.length - 1];
    const collect = () => window.hdCollectSurveyDefinition({ commitEditors: false });
    const before = collect();
    const first = before.questions.find((question) => question.id === questionId) || {};
    const addedKeys = Object.prototype.hasOwnProperty.call(first, 'repeatThreshold')
      || Object.prototype.hasOwnProperty.call(first, 'repeatThresholdMode');
    /* Старое определение с порогом у вопроса: значение читается и доезжает до
       сборки без переписывания (v272: поле больше не редактируется в панели). */
    target.repeatThreshold = 60;
    target.repeatThresholdMode = 'percent';
    const withLegacy = collect();
    const legacyQuestion = withLegacy.questions.find((question) => question.id === target.id) || {};
    const kept = legacyQuestion.repeatThreshold === 60 && legacyQuestion.repeatThresholdMode === 'percent';
    const second = collect();
    const stable = JSON.stringify(second.questions) === JSON.stringify(withLegacy.questions);
    const addedToSecond = Object.prototype.hasOwnProperty.call(legacyQuestion, 'repeatThreshold');
    delete target.repeatThreshold;
    delete target.repeatThresholdMode;
    const restored = collect();
    const backToStart = JSON.stringify(restored.questions) === JSON.stringify(before.questions);
    return {
      addedKeys,
      kept,
      stable,
      addedToSecond,
      backToStart,
      keys: Object.keys(legacyQuestion).filter((key) => key.indexOf('repeatThreshold') === 0)
    };
  })()`);
  check('сборка определения не добавляет repeatThreshold* вопросам без порога',
    definition.addedKeys === false, definition);
  check('старый порог вопроса читается и попадает в определение без изменений',
    definition.kept === true && definition.stable === true && definition.backToStart === true, definition);

  /* ── 16. День тестирования и ссылка периода на него ─────────── */
  await openModal();
  await click('#hdschClear');
  await sleep(200);
  /* Период 2 дня → день тестирования → период 4 дня: сумма 7, тестирование
     оказывается в середине, и ссылаться на него может только нижний период. */
  await click('#hdschAddEmpty');
  await sleep(250);
  await setInput('[data-hdsch-duration="b1"]', '2');
  await sleep(200);
  await click('#hdschAddTestFilled');
  await sleep(300);
  await click('#hdschAddFilled');
  await sleep(300);
  await setInput('[data-hdsch-duration="b3"]', '4');
  await sleep(250);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b3"]');
    select.value = 'below';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(300);
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '40');
  await sleep(300);
  const built = await modalInfo();
  check('день тестирования добавился одним днём и стоит в общем порядке',
    built.cards.join('|') === 'b1|b2|b3'
    && built.days.join('|') === 'дни 1–2|день 3|дни 4–7'
    && built.testCards.length === 1, { cards: built.cards, days: built.days, testCards: built.testCards });
  check('карточка тестирования: «День · Тестирование», без длительности и выбора типа, с нормой и «Отдельными вопросами»',
    built.testCards[0].tag === 'День' && built.testCards[0].kind === 'Тестирование'
    && built.testCards[0].days === 'день 3'
    && built.testCards[0].hasDuration === false && built.testCards[0].hasKindSelect === false
    && built.testCards[0].hasNorm === true && built.testCards[0].hasMore === true
    && /^День тестирования 2, день 3/.test(built.testCards[0].aria),
    built.testCards[0]);
  check('«Итого: 7 дней»: тестирование добавило ровно один день',
    built.total === 'Итого: 7 дней, затем начало заново', built.total);
  await shot('10-schedule-test-day');
  check('селект источника: у «Все вопросы» его нет, у периода ниже нормы он есть',
    built.sources.length === 1 && built.sources.every((source) => source.id !== 'b1')
    && built.sources[0].id === 'b3' && built.sources[0].disabled === false,
    built.sources);
  const lowerSource = built.sources.find((source) => source.id === 'b3');
  check('селект источника: у периода после тестирования есть только раньше стоящие тестирования',
    lowerSource && lowerSource.disabled === false
    && lowerSource.options.join('|') === 'Нет (по последним ответам)|День 3 — тестирование',
    lowerSource);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-source="b3"]');
    select.value = 'b2';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(300);
  const withSource = await modalInfo();
  check('выбор «День 3 — тестирование» сохраняется в селекте периода',
    withSource.sources.find((source) => source.id === 'b3')?.value === 'b2',
    withSource.sources);
  await evaluate(`(() => {
    const list = document.getElementById('hdschList');
    if (list) list.scrollTop = list.scrollHeight;
    return list ? list.scrollTop : 0;
  })()`);
  await sleep(300);
  await shot('11-schedule-test-source');
  await evaluate(`(() => {
    const list = document.getElementById('hdschList');
    if (list) list.scrollTop = 0;
    return true;
  })()`);
  await sleep(150);
  /* Попытка подсунуть периоду более позднее тестирование: в селекте верхнего
     периода такой опции нет, а обработчик всё равно не записывает значение. */
  const forced = await evaluate(`(() => {
    const missing = !document.querySelector('[data-hdsch-source="b1"]');
    const select = document.querySelector('[data-hdsch-source="b3"]');
    if (!select) return { missing, forcedNull: false };
    select.value = 'b99';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return { missing, forcedNull: select.value === '' };
  })()`);
  /* Возвращаем валидный источник, иначе «мусорная» проверка выше обнулила бы его. */
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-source="b3"]');
    if (!select) return false;
    select.value = 'b2';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return true;
  })()`);
  await sleep(250);
  const forcedSaved = await saveAndPayload();
  check('у «Все вопросы» селекта нет, чужое/несуществующее значение не сохраняется',
    forced.missing === true && forced.forcedNull === true
    && forcedSaved.plan.blocks[0].sourceTestId === null, { forced, first: forcedSaved.plan.blocks[0] });
  const testPayload = forcedSaved.plan;
  check('payload: тестовый блок kind:"test", fromDay == toDay, норма и вопросы как у обычного',
    testPayload.cycleDays === 7 && testPayload.blocks.length === 3
    && testPayload.blocks[1].kind === 'test'
    && testPayload.blocks[1].fromDay === 3 && testPayload.blocks[1].toDay === 3
    && testPayload.blocks[1].threshold.value === 50
    && testPayload.blocks[1].include === 'below'
    && testPayload.blocks[1].uniformThreshold === true
    && typeof testPayload.blocks[1].questionThresholds === 'object',
    testPayload.blocks[1]);
  check('payload: у периода sourceTestId — id тестового блока, у периода без ссылки null',
    testPayload.blocks[2].sourceTestId === 'b2' && testPayload.blocks[0].sourceTestId === null
    && testPayload.blocks[2].threshold.value === 40,
    testPayload.blocks.map((block) => ({ id: block.id, kind: block.kind, sourceTestId: block.sourceTestId })));

  /* Пустая норма у дня тестирования блокирует сохранение. */
  await openModal();
  await setInput('[data-hdsch-norm-value="b2"][data-hdsch-norm-mode="percent"]', '');
  await sleep(300);
  const emptyTestNorm = await evaluate(`(() => ({
    issues: document.getElementById('hdschIssues')?.textContent || '',
    saved: window.saveRepeatTimeline(),
    open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true
  }))()`);
  check('пустая норма дня тестирования: ошибка и сохранение заблокировано',
    /Укажите норму для дня тестирования 2/.test(emptyTestNorm.issues)
    && emptyTestNorm.saved === false && emptyTestNorm.open === true, emptyTestNorm);
  await setInput('[data-hdsch-norm-value="b2"][data-hdsch-norm-mode="percent"]', '50');
  await sleep(250);
  await discardModal();

  /* Перезагрузка восстанавливает тестовый день и ссылку периода. */
  await navigate(`${baseUrl}/builder.html`, 1900);
  const restoredPlan = await evaluate(`window.hdtlMetaPlan()`);
  const restoredStatus = await evaluate(`document.getElementById('builderAdaptiveStatus')?.textContent || ''`);
  check('перезагрузка вернула план с днём тестирования и sourceTestId',
    restoredStatus === '7 дней · 3 периода'
    && restoredPlan && restoredPlan.blocks[1].kind === 'test'
    && restoredPlan.blocks[2].sourceTestId === 'b2',
    { status: restoredStatus, blocks: restoredPlan && restoredPlan.blocks.map((block) => [block.fromDay, block.toDay, block.kind, block.sourceTestId]) });
  await openModal();
  const restoredUi = await modalInfo();
  check('перезагрузка вернула карточку тестирования и выбранный источник',
    restoredUi.testCards.length === 1
    && restoredUi.sources.find((source) => source.id === 'b3')?.value === 'b2', restoredUi.sources);
  await discardModal();

  /* ── 16b. Перестановка элементов кнопками ↑/↓ ─────────────────── */
  const moveInfo = async () => evaluate(`(() => ({
    cards: [...document.querySelectorAll('#hdschList [data-period-id]')].map((card) => card.getAttribute('data-period-id')),
    days: [...document.querySelectorAll('#hdschList [data-hdsch-days]')].map((node) => node.textContent),
    chips: [...document.querySelectorAll('#hdschStrip .hdsch-chip b')].map((node) => node.textContent),
    buttons: [...document.querySelectorAll('#hdschList [data-hdsch-move]')].map((button) => ({
      id: button.getAttribute('data-hdsch-move'),
      dir: button.getAttribute('data-hdsch-dir'),
      tag: button.tagName,
      label: button.getAttribute('aria-label') || '',
      title: button.getAttribute('title') || '',
      disabled: button.disabled,
      focusable: button.tabIndex >= 0
    })),
    total: document.getElementById('hdschTotal')?.textContent || '',
    issues: document.getElementById('hdschIssues')?.textContent || '',
    sources: [...document.querySelectorAll('#hdschList [data-hdsch-source]')].map((select) => ({
      id: select.getAttribute('data-hdsch-source'), value: select.value
    }))
  }))()`);
  await openModal();
  const moveBefore = await moveInfo();
  check('в каждой карточке есть кнопки ↑/↓: <button> с aria-label «Переместить выше/ниже»',
    moveBefore.buttons.length === moveBefore.cards.length * 2
    && moveBefore.buttons.every((button) => button.tag === 'BUTTON' && button.focusable
      && /^Переместить (выше|ниже)$/.test(button.label.replace(/ — .*$/, ''))
      && /Переместить (выше|ниже)/.test(button.title)),
    moveBefore.buttons);
  const firstButtons = moveBefore.buttons.filter((button) => button.id === moveBefore.cards[0]);
  const lastButtons = moveBefore.buttons.filter((button) => button.id === moveBefore.cards[moveBefore.cards.length - 1]);
  check('у первой карточки «↑» отключена, у последней — «↓»',
    firstButtons.find((button) => button.dir === '-1')?.disabled === true
    && firstButtons.find((button) => button.dir === '1')?.disabled === false
    && lastButtons.find((button) => button.dir === '1')?.disabled === true,
    { first: firstButtons, last: lastButtons });
  check('исходный порядок и дни: b1|b2|b3 — дни 1–2 / день 3 / дни 4–7',
    moveBefore.cards.join('|') === 'b1|b2|b3'
    && moveBefore.days.join('|') === 'дни 1–2|день 3|дни 4–7', { days: moveBefore.days, cards: moveBefore.cards });

  /* День тестирования b2 уезжает вниз: дни пересчитываются, ссылка периода b3
     на тестирование становится невалидной и снимается с предупреждением. */
  await click('[data-hdsch-move="b2"][data-hdsch-dir="1"]');
  await sleep(350);
  const moveAfter = await moveInfo();
  check('«↓» на дне тестирования: порядок b1|b3|b2 и дни 1–2 / 3–6 / 7',
    moveAfter.cards.join('|') === 'b1|b3|b2'
    && moveAfter.days.join('|') === 'дни 1–2|дни 3–6|день 7',
    { cards: moveAfter.cards, days: moveAfter.days });
  check('после сдвига полоса обзора и «Итого» обновились',
    moveAfter.chips.join('|') === '1–2|3–6|7'
    && moveAfter.total === 'Итого: 7 дней, затем начало заново',
    { chips: moveAfter.chips, total: moveAfter.total });
  check('ссылка периода на тестирование снята и показано мягкое предупреждение',
    moveAfter.sources.find((source) => source.id === 'b3')?.value === ''
    && /Ссылка на день тестирования снята/.test(moveAfter.issues)
    && /тестирование оказалось ниже периода/.test(moveAfter.issues),
    { sources: moveAfter.sources, issues: moveAfter.issues });
  await shot('10b-schedule-move-down');
  const movedSave = await saveAndPayload();
  const movedPlan = movedSave.plan;
  check('перестановка попадает в payload: b1 1–2 full, b3 3–6 below без ссылки, b2 7–7 test',
    movedPlan && movedPlan.cycleDays === 7
    && movedPlan.blocks.map((block) => `${block.id}:${block.fromDay}-${block.toDay}:${block.kind}`).join('|')
      === 'b1:1-2:full|b3:3-6:below|b2:7-7:test'
    && movedPlan.blocks[1].sourceTestId === null,
    movedPlan && movedPlan.blocks.map((block) => [block.id, block.fromDay, block.toDay, block.kind, block.sourceTestId]));

  /* Возврат наверх — с клавиатуры: фокус на «↑» + Enter. */
  await openModal();
  const keyboardReady = await evaluate(`(() => {
    const button = document.querySelector('[data-hdsch-move="b2"][data-hdsch-dir="-1"]');
    if (!button) return null;
    button.focus();
    return { focused: document.activeElement === button, label: button.getAttribute('aria-label') };
  })()`);
  await cdp.send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 }, sessionId);
  await cdp.send('Input.dispatchKeyEvent', { type: 'char', key: 'Enter', text: '\r', unmodifiedText: '\r', windowsVirtualKeyCode: 13 }, sessionId);
  await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 }, sessionId);
  await sleep(400);
  const keyboardMoved = await moveInfo();
  check('«↑» работает с клавиатуры (фокус + Enter): b2 вернулся на второе место',
    keyboardReady && keyboardReady.focused === true
    && keyboardMoved.cards.join('|') === 'b1|b2|b3'
    && keyboardMoved.days.join('|') === 'дни 1–2|день 3|дни 4–7',
    { keyboardReady, cards: keyboardMoved.cards, days: keyboardMoved.days });
  const focusKept = await evaluate(`(() => {
    const active = document.activeElement;
    return {
      isMoveButton: !!(active && active.getAttribute && active.getAttribute('data-hdsch-move')),
      id: active && active.getAttribute ? active.getAttribute('data-hdsch-move') : null,
      dir: active && active.getAttribute ? active.getAttribute('data-hdsch-dir') : null
    };
  })()`);
  check('после перестановки фокус остаётся на кнопке того же блока',
    focusKept.isMoveButton === true && focusKept.id === 'b2', focusKept);
  await shot('10c-schedule-move-keyboard');
  /* Возврат наверх тоже должен попадать в определение — иначе следующие
     проверки увидели бы план с днём тестирования в конце. */
  const movedBackSave = await saveAndPayload();
  check('возврат порядка кнопкой «↑» сохраняется в определении (1–2 | 3–3 | 4–7)',
    movedBackSave.saved === true && movedBackSave.plan
    && movedBackSave.plan.blocks.map((block) => `${block.fromDay}-${block.toDay}`).join('|') === '1-2|3-3|4-7',
    movedBackSave.plan && movedBackSave.plan.blocks.map((block) => `${block.fromDay}-${block.toDay}:${block.kind}`));

  /* Новые элементы: 390 px, тёмная тема, английский язык. */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, sessionId);
  await sleep(300);
  await openModal();
  const mobileTest = await evaluate(`(() => {
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    const card = document.querySelector('#hdschList .hdsch-period.hdsch-kind-test');
    const source = document.querySelector('.hdsch-source');
    const rect = dialog.getBoundingClientRect();
    return {
      width: Math.round(rect.width), viewport: window.innerWidth,
      overflowX: rect.right > window.innerWidth + 1 || rect.left < -1,
      scrollOverflow: document.documentElement.scrollWidth > window.innerWidth + 1,
      cardWidth: card ? Math.round(card.getBoundingClientRect().width) : 0,
      sourceWidth: source ? Math.round(source.getBoundingClientRect().width) : 0,
      cardFits: card ? card.getBoundingClientRect().right <= rect.right + 1 : false,
      sourceFits: source ? source.getBoundingClientRect().right <= rect.right + 1 : false
    };
  })()`);
  check('390 px: карточка тестирования и селект источника помещаются без прокрутки',
    mobileTest.overflowX === false && mobileTest.scrollOverflow === false
    && mobileTest.cardFits === true && mobileTest.sourceFits === true, mobileTest);
  await shot('13-schedule-test-390');
  await discardModal();
  await cdp.send('Emulation.clearDeviceMetricsOverride', {}, sessionId);
  await sleep(200);

  await evaluate(`document.documentElement.setAttribute('data-hd-theme','dark')`);
  await sleep(250);
  await openModal();
  const darkTest = await evaluate(`(() => {
    const parse = (value) => (String(value).match(/\\d+/g) || []).slice(0, 3).map(Number);
    const sum = (values) => (values || []).reduce((total, item) => total + item, 0);
    const card = document.querySelector('.hdsch-period.hdsch-kind-test');
    const source = document.querySelector('.hdsch-source');
    const tag = document.querySelector('.hdsch-test-tag');
    return {
      cardDark: card ? sum(parse(getComputedStyle(card).backgroundColor)) < 260 : false,
      sourceDark: source ? sum(parse(getComputedStyle(source).backgroundColor)) < 260 : false,
      tagText: tag ? tag.textContent : ''
    };
  })()`);
  check('тёмная тема: карточка тестирования и селект источника тёмные',
    darkTest.cardDark === true && darkTest.sourceDark === true && darkTest.tagText === 'День', darkTest);
  await shot('14-schedule-test-dark');
  await discardModal();
  await evaluate(`document.documentElement.setAttribute('data-hd-theme','light')`);
  await sleep(200);

  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','en');
    document.documentElement.setAttribute('lang','en');
    if (typeof window.hdRepeatSyncAdaptiveBlock === 'function') window.hdRepeatSyncAdaptiveBlock();
    return 'en';
  })()`);
  await sleep(250);
  await openModal();
  const enTest = await evaluate(`(() => {
    const testCard = document.querySelector('#hdschList .hdsch-period.hdsch-kind-test');
    const source = document.querySelector('[data-hdsch-source="b3"]');
    const before = document.querySelector('[data-hdsch-source="b1"]');
    return {
      addTestEmpty: document.getElementById('hdschAddTestEmpty')?.textContent || '',
      addTestFilled: document.getElementById('hdschAddTestFilled')?.textContent || '',
      tag: testCard?.querySelector('.hdsch-test-tag')?.textContent || '',
      kind: testCard?.querySelector('.hdsch-test-kind')?.textContent || '',
      days: testCard?.querySelector('[data-hdsch-days]')?.textContent || '',
      aria: testCard?.getAttribute('aria-label') || '',
      options: source ? [...source.options].map((option) => option.textContent) : [],
      label: document.querySelector('.hdsch-source-label')?.textContent || '',
      chip: document.querySelector('#hdschStrip .hdsch-kind-test')?.textContent || '',
      hint: document.getElementById('hdschSourceHint-b1')?.textContent || '',
      beforeText: before ? before.options.length : 0
    };
  })()`);
  check('EN: день тестирования и селект источника переведены',
    /Add a testing day/.test(enTest.addTestEmpty) && /Add a testing day/.test(enTest.addTestFilled)
    && enTest.tag === 'Day' && enTest.kind === 'Testing' && enTest.days === 'day 3'
    && /^Testing day 2, day 3, testing$/.test(enTest.aria)
    && enTest.label === 'Questions are determined by the testing'
    && enTest.options.join('|') === 'No (based on the latest answers)|Day 3 — testing'
    && /testing/.test(enTest.chip)
    && (enTest.hint === '' || enTest.hint === 'Add a testing day above first'), enTest);
  await shot('15-schedule-test-en');
  await discardModal();
  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','ru');
    document.documentElement.setAttribute('lang','ru');
    if (typeof window.hdRepeatSyncAdaptiveBlock === 'function') window.hdRepeatSyncAdaptiveBlock();
    return 'ru';
  })()`);
  await sleep(200);

  /* ── 17. Минимальный шрифт во всех окнах конструктора ───────── */
  const fontInfo = async (rootSelector) => evaluate(`(() => {
    const root = document.querySelector(${JSON.stringify(rootSelector)});
    if (!root) return { error: 'нет окна' };
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
    let min = Infinity;
    let labelMin = Infinity;
    const small = [];
    let node;
    while ((node = walker.nextNode())) {
      const text = String(node.nodeValue || '').replace(/\\s+/g, ' ').trim();
      if (!text) continue;
      const element = node.parentElement;
      if (!element) continue;
      const style = getComputedStyle(element);
      if (style.display === 'none' || style.visibility === 'hidden') continue;
      const rect = element.getBoundingClientRect();
      if (rect.width < 1 || rect.height < 1) continue;
      const size = parseFloat(style.fontSize);
      if (size < min) min = size;
      if (element.tagName === 'LABEL' && size < labelMin) labelMin = size;
      if (size < 12) small.push({ size: size, tag: element.tagName, cls: String(element.className || ''), text: text.slice(0, 32) });
    }
    return { min: isFinite(min) ? min : null, labelMin: isFinite(labelMin) ? labelMin : null, small: small.slice(0, 6) };
  })()`);
  const FONT_DIALOGS = [
    { name: 'предпросмотр', slug: 'preview', open: 'preview()', root: '#previewModal .preview-modal', close: 'closePreview()' },
    { name: 'настройки доступа', slug: 'access', open: "openAccessSettings('draft')", root: '#accessSettingsModal .access-settings-modal', close: 'closeAccessSettings()' },
    { name: 'расписание', slug: 'schedule', open: 'window.openRepeatTimeline()', root: '#repeatTimelineModal .hdsch-dialog', close: 'window.closeRepeatTimeline()' },
    { name: 'настройки вариантов', slug: 'options', open: '(selectedQuestionId=1, window.openOptionSettings114())', root: '#hdx-option-settings-modal .hdx-dialog', close: 'window.closeOptionModal110?.()' },
    { name: 'подсчёт баллов', slug: 'scoring', open: 'window.openScoring104()', root: '#scorePanel104 .v110-modal', close: 'window.closeScoring104?.(); window.closeScoringInfo110?.()' },
    { name: 'справка о подсчёте', slug: 'scoring-info', open: 'window.openScoringInfo110()', root: '#scoringInfoModal110 .hd-info-dialog', close: 'window.closeScoringInfo110?.()' },
    { name: 'методика', slug: 'methodology', open: 'window.openMethodology118()', root: '#v118-methodology-modal .v118-methodology-dialog', close: 'window.closeMethodology118?.()' },
    { name: 'импорт вопросов', slug: 'import', open: 'window.openImportQuestions142()', root: '#hdImportModal142 .hd-import-dialog', close: 'window.closeImportQuestions142?.()' }
  ];
  for (const dialog of FONT_DIALOGS) {
    await evaluate(dialog.open);
    await sleep(500);
    const fonts = await fontInfo(dialog.root);
    check(`шрифт в окне «${dialog.name}» не мельче 12 px, подписи полей — 13 px`,
      fonts.min !== null && fonts.min >= 12
      && (fonts.labelMin === null || fonts.labelMin >= 13),
      fonts);
    await shot(`12-fonts-${dialog.slug}`);
    await evaluate(`(() => { try { ${dialog.close}; } catch (e) { return String(e); } return 'closed'; })()`);
    await sleep(300);
  }

  /* ── 18. Перестановка перетаскиванием (v277) ─────────────────────
   * HTML5 drag-and-drop: сначала карточки за ручку ⋮⋮, затем плашки полосы
   * обзора. События эмулируются `new DragEvent(...)` с настоящим
   * DataTransfer (headless Chrome не воспроизводит системный жест мыши через
   * CDP, поэтому проверяем ровно то, что висит на событиях: порядок блоков и
   * дни, подсветку цели, сброс ссылки, фокус, отмену по Esc). */
  const dragStart = async (selector) => evaluate(`(() => {
    const node = document.querySelector(${JSON.stringify(selector)});
    if (!node) return { ok: false };
    const data = new DataTransfer();
    const event = new DragEvent('dragstart', { bubbles: true, cancelable: true, dataTransfer: data });
    node.dispatchEvent(event);
    return { ok: true, prevented: event.defaultPrevented, text: data.getData('text/plain'), types: [...data.types] };
  })()`);
  const dragOverCard = async (targetId, half) => {
    const selector = `[data-period-id="${targetId}"]`;
    return evaluate(`(() => {
      const node = document.querySelector(${JSON.stringify(selector)});
      if (!node) return { ok: false };
      const rect = node.getBoundingClientRect();
      const event = new DragEvent('dragover', { bubbles: true, cancelable: true,
        dataTransfer: new DataTransfer(),
        clientX: rect.left + rect.width / 2,
        clientY: ${JSON.stringify(half)} === 'top' ? rect.top + 2 : rect.bottom - 2 });
      node.dispatchEvent(event);
      return { ok: true, prevented: event.defaultPrevented,
        before: node.classList.contains('is-drop-before'),
        after: node.classList.contains('is-drop-after'),
        dragging: !!document.querySelector('#hdschList .hdsch-dragging'),
        markers: document.querySelectorAll('#hdschList .is-drop-before, #hdschList .is-drop-after').length };
    })()`);
  };
  const dragOverChip = async (targetId, half) => {
    const selector = `#hdschStrip .hdsch-chip[data-hdsch-chip="${targetId}"]`;
    return evaluate(`(() => {
      const node = document.querySelector(${JSON.stringify(selector)});
      if (!node) return { ok: false };
      const rect = node.getBoundingClientRect();
      const event = new DragEvent('dragover', { bubbles: true, cancelable: true,
        dataTransfer: new DataTransfer(),
        clientX: ${JSON.stringify(half)} === 'left' ? rect.left + 2 : rect.right - 2,
        clientY: rect.top + rect.height / 2 });
      node.dispatchEvent(event);
      return { ok: true, prevented: event.defaultPrevented,
        before: node.classList.contains('is-drop-before'),
        after: node.classList.contains('is-drop-after'),
        dragging: !!document.querySelector('#hdschStrip .hdsch-chip.hdsch-dragging'),
        markers: document.querySelectorAll('#hdschStrip .is-drop-before, #hdschStrip .is-drop-after').length,
        cardMarkers: document.querySelectorAll('#hdschList .is-drop-before, #hdschList .is-drop-after').length };
    })()`);
  };
  const dragDrop = async (selector) => evaluate(`(() => {
    const node = document.querySelector(${JSON.stringify(selector)});
    if (!node) return { ok: false };
    const event = new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: new DataTransfer() });
    node.dispatchEvent(event);
    return { ok: true, prevented: event.defaultPrevented };
  })()`);
  const dragEnd = async () => evaluate(`(() => {
    ['hdschList', 'hdschStrip'].forEach((id) => {
      const node = document.getElementById(id);
      if (node) node.dispatchEvent(new DragEvent('dragend', { bubbles: true, cancelable: true, dataTransfer: new DataTransfer() }));
    });
    return { dragging: !!document.querySelector('.hdsch-dragging'),
      markers: document.querySelectorAll('.is-drop-before, .is-drop-after').length };
  })()`);
  const planOrder = async () => evaluate(`(() => {
    const plan = window.hdtlPlanPayload(window.hdtlDebugState().plan);
    return plan ? plan.blocks.map((block) => block.id + ':' + block.fromDay + '-' + block.toDay + ':' + block.kind).join('|') : '';
  })()`);
  /* Живой жест мыши, а не синтетический DragEvent: mousePressed + движение по
     ручке запускают настоящий браузерный drag (Input.setInterceptDrags), а
     dragEnter/dragOver/drop отправляются от имени браузера с его же данными.
     Если окружение не поддержало перехват — supported:false (проверка мягко
     пропускается, а не падает). */
  const realMouseDrag = async (fromSelector, toSelector, half) => {
    const geometry = await evaluate(`(() => {
      const from = document.querySelector(${JSON.stringify(fromSelector)});
      const to = document.querySelector(${JSON.stringify(toSelector)});
      if (!from || !to) return null;
      const fromRect = from.getBoundingClientRect();
      const toRect = to.getBoundingClientRect();
      return {
        from: { x: Math.round(fromRect.left + fromRect.width / 2), y: Math.round(fromRect.top + fromRect.height / 2) },
        to: { x: Math.round(toRect.left + toRect.width / 2),
          y: ${JSON.stringify(half)} === 'top' ? Math.round(toRect.top + 8) : Math.round(toRect.bottom - 8) }
      };
    })()`);
    if (!geometry) return { supported: false, reason: 'не нашлись ручка или цель' };
    const order = async () => evaluate(`(() => ({
      cards: [...document.querySelectorAll('#hdschList [data-period-id]')].map((card) => card.getAttribute('data-period-id')).join('|'),
      days: [...document.querySelectorAll('#hdschList [data-hdsch-days]')].map((node) => node.textContent)
    }))()`);
    const before = (await order()).cards;
    interceptedDrags.length = 0;
    try {
      await cdp.send('Input.setInterceptDrags', { enabled: true }, sessionId);
    } catch (error) {
      return { supported: false, reason: 'setInterceptDrags: ' + (error && error.message ? error.message : error) };
    }
    const mouse = (type, point, extra = {}) => cdp.send('Input.dispatchMouseEvent',
      { type, x: point.x, y: point.y, button: 'left', buttons: 1, clickCount: 1, ...extra }, sessionId);
    try {
      await mouse('mouseMoved', geometry.from, { buttons: 0, button: 'none' });
      await sleep(80);
      await mouse('mousePressed', geometry.from);
      await sleep(100);
      for (let step = 1; step <= 10; step += 1) {
        const x = Math.round(geometry.from.x + ((geometry.to.x - geometry.from.x) * step) / 10);
        const y = Math.round(geometry.from.y + ((geometry.to.y - geometry.from.y) * step) / 10);
        await mouse('mouseMoved', { x, y });
        await sleep(40);
      }
      for (let attempt = 0; attempt < 20 && interceptedDrags.length === 0; attempt += 1) await sleep(100);
      const data = interceptedDrags[0];
      if (!data) {
        await cdp.send('Input.dispatchDragEvent', { type: 'dragCancel', x: geometry.to.x, y: geometry.to.y, data: {} }, sessionId).catch(() => {});
        await mouse('mouseReleased', geometry.to, { buttons: 0 }).catch(() => {});
        await evaluate(`(() => {
          ['hdschList', 'hdschStrip'].forEach((id) => {
            const node = document.getElementById(id);
            if (node) node.dispatchEvent(new DragEvent('dragend', { bubbles: true }));
          });
          return true;
        })()`);
        return { supported: false, reason: 'браузер не прислал Input.dragIntercepted' };
      }
      const point = geometry.to;
      await cdp.send('Input.dispatchDragEvent', { type: 'dragEnter', x: point.x, y: point.y, data }, sessionId);
      await sleep(90);
      await cdp.send('Input.dispatchDragEvent', { type: 'dragOver', x: point.x, y: point.y, data }, sessionId);
      await sleep(180);
      const during = await evaluate(`(() => ({
        dragging: !!document.querySelector('.hdsch-dragging'),
        markers: document.querySelectorAll('.is-drop-before, .is-drop-after').length
      }))()`);
      await shot('20-schedule-drag-real');
      await cdp.send('Input.dispatchDragEvent', { type: 'drop', x: point.x, y: point.y, data }, sessionId);
      await sleep(300);
      await mouse('mouseReleased', point, { buttons: 0 }).catch(() => {});
      await sleep(300);
      const after = await order();
      return {
        supported: true,
        before,
        during,
        after: after.cards,
        days: after.days,
        focus: await evaluate(`document.activeElement && document.activeElement.getAttribute ? document.activeElement.getAttribute('data-hdsch-grip') : null`),
        dragging: await evaluate(`!!document.querySelector('.hdsch-dragging')`),
        mime: (data.items || []).map((item) => item.mimeType).join(',')
      };
    } finally {
      await cdp.send('Input.setInterceptDrags', { enabled: false }, sessionId).catch(() => {});
    }
  };

  /* План из задачи: 1–7 full / 8–13 below / 14 review / 15 test. */
  await openModal();
  await click('#hdschClear');
  await sleep(250);
  await click('#hdschAddEmpty');
  await sleep(300);
  await setInput('[data-hdsch-duration="b1"]', '7');
  await sleep(200);
  await click('#hdschAddFilled');
  await sleep(250);
  await setInput('[data-hdsch-duration="b2"]', '6');
  await sleep(200);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b2"]');
    select.value = 'below';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(250);
  await setInput('[data-hdsch-norm-value="b2"][data-hdsch-norm-mode="percent"]', '50');
  await sleep(200);
  await click('#hdschAddFilled');
  await sleep(250);
  await setInput('[data-hdsch-duration="b3"]', '1');
  await sleep(200);
  await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-kind="b3"]');
    select.value = 'review';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return select.value;
  })()`);
  await sleep(250);
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '20');
  await sleep(200);
  await click('#hdschAddTestFilled');
  await sleep(300);
  const dragSeed = await moveInfo();
  check('исходный план для перетаскивания: 1–7 / 8–13 / 14 / 15 test',
    dragSeed.cards.join('|') === 'b1|b2|b3|b4'
    && dragSeed.days.join('|') === 'дни 1–7|дни 8–13|день 14|день 15'
    && dragSeed.total === 'Итого: 15 дней, затем начало заново',
    { cards: dragSeed.cards, days: dragSeed.days, total: dragSeed.total });

  const grips = await evaluate(`(() => [...document.querySelectorAll('#hdschList [data-hdsch-grip]')].map((grip) => ({
    id: grip.getAttribute('data-hdsch-grip'),
    draggable: grip.getAttribute('draggable'),
    title: grip.getAttribute('title') || '',
    aria: grip.getAttribute('aria-label') || '',
    grabbed: grip.getAttribute('aria-grabbed'),
    focusable: grip.tabIndex >= 0,
    cursor: getComputedStyle(grip).cursor,
    dots: (grip.textContent || '').trim(),
    inCard: !!grip.closest('[data-period-id]'),
    cardDraggable: grip.closest('[data-period-id]').getAttribute('draggable')
  })))()`);
  check('ручка ⋮⋮ в каждой карточке: draggable, title/aria-label «Перетащите…», aria-grabbed, cursor grab',
    grips.length === 4
    && grips.every((grip) => grip.draggable === 'true' && grip.inCard === true
      && grip.title === 'Перетащите, чтобы изменить порядок'
      && grip.aria.indexOf('Перетащите, чтобы изменить порядок') === 0
      && grip.grabbed === 'false' && grip.focusable === true
      && grip.cursor === 'grab' && grip.dots === '⋮⋮'
      && grip.cardDraggable === null),
    grips);
  const chipHandles = await evaluate(`(() => [...document.querySelectorAll('#hdschStrip .hdsch-chip')].map((chip) => ({
    id: chip.getAttribute('data-hdsch-chip'),
    draggable: chip.getAttribute('draggable'),
    grabbed: chip.getAttribute('aria-grabbed'),
    cursor: getComputedStyle(chip).cursor
  })))()`);
  check('плашки обзора тянутся сами: draggable, aria-grabbed, cursor grab',
    chipHandles.length === 4 && chipHandles.every((chip) => chip.id && chip.draggable === 'true'
      && chip.grabbed === 'false' && chip.cursor === 'grab'), chipHandles);

  const inputDrag = await dragStart('[data-hdsch-duration="b1"]');
  const cardBodyDrag = await dragStart('[data-period-id="b1"]');
  check('dragstart по полю ввода и по телу карточки гасится — тянуть можно только за ручку',
    inputDrag.ok === true && inputDrag.prevented === true
    && cardBodyDrag.ok === true && cardBodyDrag.prevented === true,
    { inputDrag, cardBodyDrag });

  /* Тест b4 перетаскиваем наверх: клик в верхнюю половину карточки b1.
     Список прокручиваем: сначала к источнику (видна полупрозрачность), затем
     к цели — иначе в кадр помещается только что-то одно. */
  await evaluate(`(() => {
    const list = document.getElementById('hdschList');
    if (list) list.scrollTop = list.scrollHeight;
    return list ? list.scrollTop : null;
  })()`);
  await sleep(200);
  const startedCard = await dragStart('[data-hdsch-grip="b4"]');
  await sleep(90);
  const dragStateCard = await evaluate(`(() => ({
    dragging: document.querySelector('[data-period-id="b4"]')?.classList.contains('hdsch-dragging') === true,
    grabbed: document.querySelector('[data-hdsch-grip="b4"]')?.getAttribute('aria-grabbed'),
    dropeffect: document.getElementById('hdschList')?.getAttribute('aria-dropeffect')
  }))()`);
  await shot('16a-schedule-drag-source');
  await evaluate(`(() => {
    const list = document.getElementById('hdschList');
    if (list) list.scrollTop = 0;
    return list ? list.scrollTop : null;
  })()`);
  await sleep(200);
  const overTop = await dragOverCard('b1', 'top');
  check('dragstart с ручки: id в dataTransfer, карточка полупрозрачная, aria-grabbed/dropeffect',
    startedCard.ok === true && startedCard.text === 'b4'
    && startedCard.types.indexOf('text/plain') >= 0
    && dragStateCard.dragging === true && dragStateCard.grabbed === 'true'
    && dragStateCard.dropeffect === 'move',
    { startedCard, dragStateCard });
  check('dragover над верхней половиной цели: линия вставки сверху, источник ещё полупрозрачный',
    overTop.ok === true && overTop.prevented === true
    && overTop.before === true && overTop.after === false
    && overTop.markers === 1 && overTop.dragging === true, overTop);
  await shot('16b-schedule-drag-target');
  await dragDrop('[data-period-id="b1"]');
  await sleep(350);
  const afterCardDrag = await moveInfo();
  check('бросок наверх: тест встал первым — 1 test / 2–8 full / 9–14 below / 15 review',
    afterCardDrag.cards.join('|') === 'b4|b1|b2|b3'
    && afterCardDrag.days.join('|') === 'день 1|дни 2–8|дни 9–14|день 15'
    && afterCardDrag.chips.join('|') === '1|2–8|9–14|15', { cards: afterCardDrag.cards, days: afterCardDrag.days, chips: afterCardDrag.chips });
  check('после броска полоса обзора и «Итого» пересчитаны',
    afterCardDrag.total === 'Итого: 15 дней, затем начало заново', afterCardDrag.total);
  const focusAfterDrop = await evaluate(`(() => {
    const active = document.activeElement;
    return {
      grip: active && active.getAttribute ? active.getAttribute('data-hdsch-grip') : null,
      tag: active ? active.tagName : '',
      dragging: !!document.querySelector('.hdsch-dragging'),
      markers: document.querySelectorAll('.is-drop-before, .is-drop-after').length
    };
  })()`);
  check('фокус после броска — на ручке перемещённой карточки, подсветка снята',
    focusAfterDrop.grip === 'b4' && focusAfterDrop.dragging === false && focusAfterDrop.markers === 0,
    focusAfterDrop);
  await dragEnd();
  check('payload после переноса: b4 1–1 test, b1 2–8 full, b2 9–14 below, b3 15–15 review',
    (await planOrder()) === 'b4:1-1:test|b1:2-8:full|b2:9-14:below|b3:15-15:review',
    await planOrder());

  /* Ссылка периода на тестирование: пока тест выше — валидна. */
  const linkSet = await evaluate(`(() => {
    const select = document.querySelector('[data-hdsch-source="b2"]');
    if (!select) return null;
    select.value = 'b4';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    return { value: select.value, options: [...select.options].map((option) => option.textContent) };
  })()`);
  check('после переноса теста вверх период ниже может на него ссылаться',
    linkSet && linkSet.value === 'b4', linkSet);

  /* Тест b4 перетаскиваем обратно вниз — на нижнюю половину периода b2.
     Ссылка b2 на b4 становится невалидной и снимается с предупреждением. */
  await dragStart('[data-hdsch-grip="b4"]');
  await sleep(90);
  const overBottom = await dragOverCard('b2', 'bottom');
  check('dragover над нижней половиной цели: индикатор снизу',
    overBottom.ok === true && overBottom.after === true && overBottom.before === false, overBottom);
  await dragDrop('[data-period-id="b2"]');
  await sleep(350);
  const afterDownDrag = await moveInfo();
  const sourceReset = await evaluate(`(() => ({
    value: document.querySelector('[data-hdsch-source="b2"]')?.value ?? '',
    issues: document.getElementById('hdschIssues')?.textContent || '',
    toast: document.getElementById('toast')?.textContent || ''
  }))()`);
  check('бросок вниз: b1 / b2 / b4 test / b3 — дни 1–7 / 8–13 / 14 / 15',
    afterDownDrag.cards.join('|') === 'b1|b2|b4|b3'
    && afterDownDrag.days.join('|') === 'дни 1–7|дни 8–13|день 14|день 15',
    { cards: afterDownDrag.cards, days: afterDownDrag.days });
  check('невалидный sourceTestId сброшен: селект «Нет», предупреждение в блоке проверки и тост',
    sourceReset.value === ''
    && /Ссылка на день тестирования снята/.test(sourceReset.issues)
    && /тестирование оказалось ниже периода/.test(sourceReset.issues)
    && /Ссылка на день тестирования снята/.test(sourceReset.toast),
    sourceReset);
  const nullSource = await evaluate(`(() => {
    const plan = window.hdtlPlanPayload(window.hdtlDebugState().plan);
    const block = plan && plan.blocks.find((item) => item.id === 'b2');
    return block ? block.sourceTestId : 'нет блока';
  })()`);
  check('в payload sourceTestId сброшен в null', nullSource === null, { nullSource });
  await dragEnd();

  /* Esc во время перетаскивания: жест отменяется, окно открыто, план прежний. */
  const cancelOrder = (await moveInfo()).cards.join('|');
  await dragStart('[data-hdsch-grip="b4"]');
  await sleep(90);
  await dragOverCard('b1', 'top');
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await sleep(150);
  const afterEscKey = await evaluate(`(() => ({
    open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
    markers: document.querySelectorAll('.is-drop-before, .is-drop-after').length,
    dragging: !!document.querySelector('.hdsch-dragging'),
    grabbed: document.querySelector('[data-hdsch-grip="b4"]')?.getAttribute('aria-grabbed')
  }))()`);
  await dragDrop('[data-period-id="b1"]');
  await sleep(300);
  const afterEsc = await moveInfo();
  check('Esc отменяет перетаскивание: подсветка снята, окно открыто, порядок не изменился',
    afterEscKey.open === true && afterEscKey.markers === 0 && afterEscKey.dragging === false
    && afterEscKey.grabbed === 'false' && afterEsc.cards.join('|') === cancelOrder,
    { afterEscKey, cards: afterEsc.cards, cancelOrder });
  await dragEnd();

  /* Плашки полосы обзора: бросок на плашку b1 (левее середины) переставляет блок. */
  await dragStart('#hdschStrip .hdsch-chip[data-hdsch-chip="b4"]');
  await sleep(90);
  const overChip = await dragOverChip('b1', 'left');
  check('плашка-источник полупрозрачная, у цели подсветка слева (карточки не подсвечиваются)',
    overChip.ok === true && overChip.prevented === true
    && overChip.before === true && overChip.after === false
    && overChip.markers === 1 && overChip.dragging === true && overChip.cardMarkers === 0, overChip);
  await shot('17-schedule-drag-chip');
  await dragDrop('#hdschStrip .hdsch-chip[data-hdsch-chip="b1"]');
  await sleep(350);
  const afterChipDrag = await moveInfo();
  check('перетаскивание плашки меняет порядок: b4 test / b1 / b2 / b3 — 1 / 2–8 / 9–14 / 15',
    afterChipDrag.cards.join('|') === 'b4|b1|b2|b3'
    && afterChipDrag.days.join('|') === 'день 1|дни 2–8|дни 9–14|день 15'
    && afterChipDrag.chips.join('|') === '1|2–8|9–14|15',
    { cards: afterChipDrag.cards, days: afterChipDrag.days, chips: afterChipDrag.chips });
  await dragEnd();

  /* Кнопки ↑/↓ по-прежнему работают и после перетаскивания. */
  await click('[data-hdsch-move="b4"][data-hdsch-dir="1"]');
  await sleep(300);
  const afterButtonDown = await moveInfo();
  check('кнопка «↓» после перетаскивания: b1 / b4 test / b2 / b3 — 1–7 / 8 / 9–14 / 15',
    afterButtonDown.cards.join('|') === 'b1|b4|b2|b3'
    && afterButtonDown.days.join('|') === 'дни 1–7|день 8|дни 9–14|день 15',
    { cards: afterButtonDown.cards, days: afterButtonDown.days });
  await click('[data-hdsch-move="b4"][data-hdsch-dir="-1"]');
  await sleep(300);
  const afterButtonUp = await moveInfo();
  check('кнопка «↑» вернула тест наверх: b4 / b1 / b2 / b3',
    afterButtonUp.cards.join('|') === 'b4|b1|b2|b3', afterButtonUp.cards);
  await shot('18-schedule-drag-after');

  /* 390 px: ручка видна, карточка не выезжает за окно (кнопки — основной путь). */
  await evaluate(`window.saveRepeatTimeline()`);
  await sleep(350);
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, sessionId);
  await sleep(300);
  await openModal();
  const narrowDrag = await evaluate(`(() => {
    const grip = document.querySelector('#hdschList [data-hdsch-grip]');
    const card = grip ? grip.closest('.hdsch-period') : null;
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    const rect = dialog.getBoundingClientRect();
    return {
      has: !!grip,
      width: grip ? Math.round(grip.getBoundingClientRect().width) : 0,
      fits: card ? card.getBoundingClientRect().right <= rect.right + 1 : false,
      overflow: document.documentElement.scrollWidth > window.innerWidth + 1
    };
  })()`);
  check('390 px: ручка видна, карточка не выезжает за окно, горизонтальной прокрутки нет',
    narrowDrag.has === true && narrowDrag.width >= 26 && narrowDrag.fits === true && narrowDrag.overflow === false,
    narrowDrag);
  await shot('19-schedule-drag-390');
  await cdp.send('Emulation.clearDeviceMetricsOverride', {}, sessionId);
  await sleep(250);

  /* Итог: перетаскивание попадает в определение по «Сохранить» — окно при
     этом ещё открыто (saveRepeatTimeline работает с черновиком tlState). */
  const savedDrag = await saveAndPayload();
  check('перестановка перетаскиванием сохраняется по «Сохранить»',
    savedDrag.saved === true && savedDrag.plan && savedDrag.plan.cycleDays === 15
    && savedDrag.plan.blocks.map((block) => `${block.id}:${block.fromDay}-${block.toDay}:${block.kind}`).join('|')
      === 'b4:1-1:test|b1:2-8:full|b2:9-14:below|b3:15-15:review',
    savedDrag.plan && savedDrag.plan.blocks.map((block) => `${block.id}:${block.fromDay}-${block.toDay}:${block.kind}`));
  await navigate(`${baseUrl}/builder.html`, 1900);
  const afterDragReload = await evaluate(`(() => {
    const plan = window.hdtlMetaPlan();
    return {
      order: plan ? plan.blocks.map((block) => block.id + ':' + block.fromDay + '-' + block.toDay + ':' + block.kind).join('|') : '',
      status: document.getElementById('builderAdaptiveStatus')?.textContent || ''
    };
  })()`);
  check('перезагрузка: порядок из перетаскивания восстановлен, статус плашки «15 дней · 4 периода»',
    afterDragReload.order === 'b4:1-1:test|b1:2-8:full|b2:9-14:below|b3:15-15:review'
    && afterDragReload.status === '15 дней · 4 периода', afterDragReload);

  /* ── 18b. Живой жест мыши (браузерный drag, не синтетика) ────── */
  await openModal();
  const realGesture = await realMouseDrag('[data-hdsch-grip="b1"]', '[data-period-id="b4"]', 'top');
  if (!realGesture.supported) {
    console.log(`skip  живой жест мыши: ${realGesture.reason}`);
  } else {
    check('живой жест мыши: браузер запустил drag с ручки, drop переставил карточку и пересчитал дни',
      realGesture.mime.indexOf('text/plain') >= 0
      && realGesture.during.dragging === true && realGesture.during.markers === 1
      && realGesture.before === 'b4|b1|b2|b3' && realGesture.after === 'b1|b4|b2|b3'
      && realGesture.days.join('|') === 'дни 1–7|день 8|дни 9–14|день 15'
      && realGesture.focus === 'b1' && realGesture.dragging === false,
      realGesture);
  }
  await discardModal();

  /* ── 19. v281: автосохранение при закрытии, «Все вопросы» у дня
   *        тестирования, направление нормы и размер окна ──────────────
   * Свой чистый опрос: предыдущие секции оставляют черновик с
   * переставленным планом и раскрытыми панелями. Стартуем с готового набора
   * «Неделя» (1 день все вопросы / 5 дней ниже нормы 50 % / 1 день итоговый
   * 20 %) — на нём видно и автосохранение, и направление, и набор теста. */
  await navigate(`${baseUrl}/index.html`, 900);
  await evaluate(`(() => {
    const payload = {
      currentSurveyId: 'schedule-v281',
      surveyMeta: {
        title: 'Расписание v281', type: 'Дневник', category: 'Тест', description: '',
        icon: 'leaf', access: 'closed',
        repeatMode: 'adaptive', repeatCycleDays: 30,
        schedule: { mode: 'daily', time: '09:00', times: ['09:00'], days: [0,1,2,3,4,5,6], monthDay: 1, timezone: 'Europe/Moscow' }
      },
      sections: [{ id: 1, title: 'Раздел 1', description: '', collapsed: false }],
      questions: [
        { id: 1, sectionId: 1, x: 80, y: 100, text: 'Вопрос 1: самочувствие', type: 'single', options: ['Да','Нет'], optionWeights: [0,1] },
        { id: 2, sectionId: 1, x: 420, y: 100, text: 'Вопрос 2: боль', type: 'single', options: ['Да','Нет'], optionWeights: [0,1] }
      ],
      rules: []
    };
    localStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1', JSON.stringify(payload));
    return 'seed-v281';
  })()`);
  await navigate(`${baseUrl}/builder.html`, 1800);
  await openModal();
  await click('#hdschPresetWeek');
  await sleep(350);
  await evaluate(`window.saveRepeatTimeline()`);
  await sleep(300);

  /* 19a. Крестик «×» сохраняет изменения и только потом закрывает окно. */
  await openModal();
  await setInput('[data-hdsch-duration="b2"]', '6');
  await sleep(250);
  const closeHint = await evaluate(`document.getElementById('hdschClose')?.getAttribute('title') || ''`);
  await click('#hdschClose');
  await sleep(400);
  const afterCross = await evaluate(`(() => {
    const meta = window.hdCollectSurveyDefinition({ commitEditors: false }).meta.repeatPlan || null;
    return {
      open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
      ariaHidden: document.getElementById('repeatTimelineModal')?.getAttribute('aria-hidden'),
      toast: document.getElementById('toast')?.textContent || '',
      status: document.getElementById('builderAdaptiveStatus')?.textContent || '',
      days: meta ? meta.blocks.map((block) => block.fromDay + '-' + block.toDay).join('|') : '',
      cycleDays: meta ? meta.cycleDays : null
    };
  })()`);
  check('крестик «×» сохраняет правки: окно закрыто, план в meta (1 / 2–7 / 8), тост «Изменения расписания сохранены»',
    afterCross.open === false && afterCross.ariaHidden === 'true'
    && /Изменения расписания сохранены/.test(afterCross.toast)
    && afterCross.days === '1-1|2-7|8-8' && afterCross.cycleDays === 8
    && afterCross.status === '8 дней · 3 периода'
    && /сохранить изменения/i.test(closeHint),
    { afterCross, closeHint });

  /* 19b. Esc — тот же путь: сохранить и закрыть. */
  await openModal();
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '25');
  await sleep(250);
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))`);
  await sleep(400);
  const afterEscSave = await evaluate(`(() => {
    const plan = window.hdtlMetaPlan();
    const block = plan && plan.blocks.find((item) => item.id === 'b3');
    return {
      open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
      toast: document.getElementById('toast')?.textContent || '',
      value: block ? block.threshold.value : null
    };
  })()`);
  check('Esc сохраняет правки: окно закрыто, норма дня 8 = 25 в плане, тост об автосохранении',
    afterEscSave.open === false && afterEscSave.value === 25
    && /Изменения расписания сохранены/.test(afterEscSave.toast), afterEscSave);

  /* 19c. «Отмена» — единственный путь закрыть без записи; подсказка об этом
     видна до нажатия (title/aria-label). */
  await openModal();
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '35');
  await sleep(250);
  const cancelHint = await evaluate(`(() => {
    const button = document.getElementById('hdschCancel');
    return {
      text: button?.textContent || '',
      title: button?.getAttribute('title') || '',
      aria: button?.getAttribute('aria-label') || ''
    };
  })()`);
  await click('#hdschCancel');
  await sleep(350);
  const afterCancel = await evaluate(`(() => {
    const plan = window.hdtlMetaPlan();
    const block = plan && plan.blocks.find((item) => item.id === 'b3');
    return {
      open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
      value: block ? block.threshold.value : null
    };
  })()`);
  check('«Отмена» закрывает БЕЗ сохранения (норма 25 осталась в плане), подсказка «Закрыть без сохранения»',
    afterCancel.open === false && afterCancel.value === 25
    && cancelHint.text === 'Отмена' && cancelHint.title === 'Закрыть без сохранения'
    && /Закрыть без сохранения/.test(cancelHint.aria),
    { afterCancel, cancelHint });

  /* 19d. Если сохранить нельзя — окно остаётся открытым с ошибками. */
  await openModal();
  await setInput('[data-hdsch-duration="b2"]', '');
  await sleep(250);
  await click('#hdschClose');
  await sleep(400);
  const blockedClose = await evaluate(`(() => ({
    open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
    issues: document.getElementById('hdschIssues')?.textContent || '',
    first: document.querySelector('#hdschIssues .hdsch-issue')?.textContent || '',
    toast: document.getElementById('toast')?.textContent || '',
    days: (window.hdtlMetaPlan()?.blocks || []).find((item) => item.id === 'b2')?.toDay ?? null
  }))()`);
  check('валидация блокирует закрытие: окно открыто, ошибка в блоке проверки, план в meta не изменён',
    blockedClose.open === true
    && /Укажите длительность периода 2/.test(blockedClose.issues)
    && blockedClose.first !== '' && blockedClose.toast === blockedClose.first
    && blockedClose.days === 7,
    blockedClose);
  await setInput('[data-hdsch-duration="b2"]', '6');
  await sleep(250);
  await discardModal();

  /* 19e. День тестирования: сегмент «Все вопросы / Только ниже нормы» прямо
     на карточке. «Все вопросы» — норма не нужна, поля скрыты, в payload
     include:"all", индивидуальные нормы не пишутся. */
  await openModal();
  await click('#hdschAddTestFilled');
  await sleep(350);
  const testCardBefore = await evaluate(`(() => {
    const cards = [...document.querySelectorAll('#hdschList .hdsch-kind-test')];
    const card = cards[cards.length - 1];
    if (!card) return { id: '' };
    const inputs = [...card.querySelectorAll('[data-hdsch-test-include]')];
    return {
      id: card.getAttribute('data-period-id'),
      values: inputs.map((input) => input.value),
      checked: inputs.filter((input) => input.checked).map((input) => input.value),
      type: inputs[0] ? inputs[0].type : '',
      labels: [...card.querySelectorAll('.hdsch-test-include-opt span')].map((span) => span.textContent),
      role: card.querySelector('.hdsch-test-include')?.getAttribute('role') || '',
      hasNorm: !!card.querySelector('.hdsch-norm'),
      hasMore: !!card.querySelector('.hdsch-more-toggle')
    };
  })()`);
  check('день тестирования: на карточке сегмент «Все вопросы / Только ниже нормы» (радиокнопки), по умолчанию «Только ниже нормы»',
    testCardBefore.id !== '' && testCardBefore.role === 'radiogroup'
    && testCardBefore.values.join('|') === 'all|below'
    && testCardBefore.checked.join('|') === 'below'
    && testCardBefore.type === 'radio'
    && testCardBefore.labels.join('|') === 'Все вопросы|Только ниже нормы'
    && testCardBefore.hasNorm === true && testCardBefore.hasMore === true, testCardBefore);
  const testId = testCardBefore.id;
  await click(`[data-hdsch-test-include="${testId}"][value="all"]`);
  await sleep(350);
  const testCardAll = await evaluate(`(() => {
    const card = document.querySelector('[data-period-id="${testId}"]');
    if (!card) return { missing: true };
    const inputs = [...card.querySelectorAll('[data-hdsch-test-include]')];
    return {
      checked: inputs.filter((input) => input.checked).map((input) => input.value).join('|'),
      hasNorm: !!card.querySelector('.hdsch-norm'),
      hasMore: !!card.querySelector('.hdsch-more-toggle'),
      focus: document.activeElement === document.querySelector('[data-hdsch-test-include="${testId}"][value="all"]'),
      aria: card.querySelector('.hdsch-test-include')?.getAttribute('aria-label') || '',
      issues: document.getElementById('hdschIssues')?.textContent || '',
      chipTitle: document.querySelector('#hdschStrip .hdsch-chip[data-hdsch-chip="${testId}"]')?.getAttribute('title') || ''
    };
  })()`);
  check('«Все вопросы» у теста: норма и «Отдельные вопросы» скрыты, ошибки «Укажите норму» нет, фокус на сегменте',
    testCardAll.checked === 'all' && testCardAll.hasNorm === false && testCardAll.hasMore === false
    && testCardAll.focus === true
    && !/Укажите норму/.test(testCardAll.issues)
    && /^Какие вопросы — День тестирования/.test(testCardAll.aria), testCardAll);
  await shot('22-schedule-test-all');
  const savedTestAll = await saveAndPayload();
  const testBlockAll = savedTestAll.plan && savedTestAll.plan.blocks.find((item) => item.id === testId);
  check('payload: у дня тестирования include:"all", вопросов в наборе нет, индивидуальные нормы не пишутся',
    testBlockAll && testBlockAll.kind === 'test' && testBlockAll.include === 'all'
    && testBlockAll.fromDay === testBlockAll.toDay
    && testBlockAll.questionThresholds && Object.keys(testBlockAll.questionThresholds).length === 0,
    testBlockAll);

  /* 19f. Направление нормы: сегмент «меньше / больше», чип полосы и payload. */
  await openModal();
  await click('[data-hdsch-dir="b2"][value="greater"]');
  await sleep(350);
  const greaterUi = await evaluate(`(() => {
    const card = document.querySelector('[data-period-id="b2"]');
    const dir = card.querySelector('.hdsch-dir');
    const chip = document.querySelector('#hdschStrip .hdsch-chip[data-hdsch-chip="b2"]');
    return {
      role: dir?.getAttribute('role') || '',
      aria: dir?.getAttribute('aria-label') || '',
      checked: [...dir.querySelectorAll('[data-hdsch-dir]')].filter((input) => input.checked).map((input) => input.value).join('|'),
      labels: [...dir.querySelectorAll('.hdsch-dir-opt span')].map((span) => span.textContent),
      hint: card.querySelector('.hdsch-norm-hint')?.textContent || '',
      chip: chip?.textContent || '',
      chipTitle: chip?.getAttribute('title') || '',
      normRole: card.querySelector('.hdsch-norm')?.getAttribute('role') || '',
      normAria: card.querySelector('.hdsch-norm')?.getAttribute('aria-label') || '',
      modeLabels: [...card.querySelectorAll('.hdsch-norm-opt label')].map((label) => label.textContent)
    };
  })()`);
  check('«больше»: сегмент «меньше/больше» в строке «Норма», чип полосы — «выше нормы 50 %», подсказка о смысле',
    greaterUi.role === 'radiogroup' && /^Направление нормы — Период 2/.test(greaterUi.aria)
    && greaterUi.checked === 'greater'
    && greaterUi.labels.join('|') === 'меньше|больше'
    && greaterUi.chip === '2–7 выше нормы 50 %'
    && /выше нормы/.test(greaterUi.chipTitle)
    && greaterUi.hint === 'Показывать вопросы, где балл выше нормы'
    && greaterUi.normRole === 'group' && /^Норма — Период 2/.test(greaterUi.normAria)
    && greaterUi.modeLabels.join('|') === '% от максимума|балл',
    greaterUi);
  await shot('21-schedule-direction-greater');

  /* Индивидуальная норма вопроса со своим направлением. */
  await click('[data-hdsch-more="b2"]');
  await sleep(300);
  await evaluate(`document.querySelector('[data-period-id="b2"] [data-hdsch-uniform]').click()`);
  await sleep(250);
  await evaluate(`document.querySelector('[data-period-id="b2"] [data-hdsch-own="2"]').click()`);
  await sleep(250);
  const ownDirBefore = await evaluate(`(() => {
    const select = document.querySelector('[data-period-id="b2"] [data-hdsch-qdir="2"]');
    return {
      value: select?.value || '', disabled: select?.disabled,
      options: [...(select?.options || [])].map((option) => option.textContent)
    };
  })()`);
  await setInput('[data-period-id="b2"] [data-hdsch-qdir="2"]', 'greater');
  await sleep(250);
  await setInput('[data-period-id="b2"] [data-hdsch-qvalue="2"]', '4');
  await sleep(250);
  const ownDirUi = await evaluate(`document.querySelector('[data-period-id="b2"] [data-hdsch-qdir="2"]')?.value || ''`);
  check('своя норма вопроса: селект «меньше/больше» включён у отмеченного вопроса, значение «больше»',
    ownDirBefore.disabled === false && ownDirBefore.options.join('|') === 'меньше|больше'
    && ownDirBefore.value === 'greater' && ownDirUi === 'greater',
    { ownDirBefore, ownDirUi });
  const savedGreater = await saveAndPayload();
  const blockGreater = savedGreater.plan && savedGreater.plan.blocks.find((item) => item.id === 'b2');
  check('payload: threshold.direction = "greater" и questionThresholds["2"].direction = "greater"',
    blockGreater && blockGreater.threshold && blockGreater.threshold.direction === 'greater'
    && blockGreater.questionThresholds && blockGreater.questionThresholds['2']
    && blockGreater.questionThresholds['2'].direction === 'greater'
    && blockGreater.questionThresholds['2'].value === 4,
    blockGreater && { threshold: blockGreater.threshold, own: blockGreater.questionThresholds });

  /* Направление переживает перезагрузку: оно лежит в определении. */
  await navigate(`${baseUrl}/builder.html`, 1900);
  const restoredGreater = await evaluate(`(() => {
    const plan = window.hdtlMetaPlan();
    const block = plan && plan.blocks.find((item) => item.id === 'b2');
    return {
      threshold: block ? block.threshold.direction : null,
      own: block && block.questionThresholds && block.questionThresholds['2'] ? block.questionThresholds['2'].direction : null
    };
  })()`);
  check('перезагрузка: направление общей нормы и своей нормы восстановлено из определения',
    restoredGreater.threshold === 'greater' && restoredGreater.own === 'greater', restoredGreater);
  await openModal();
  const restoredDirectionUi = await evaluate(`(() => {
    const card = document.querySelector('[data-period-id="b2"]');
    return {
      checked: [...card.querySelectorAll('[data-hdsch-dir]')].filter((input) => input.checked).map((input) => input.value).join('|'),
      hint: card.querySelector('.hdsch-norm-hint')?.textContent || '',
      chip: document.querySelector('#hdschStrip .hdsch-chip[data-hdsch-chip="b2"]')?.textContent || '',
      testInclude: [...document.querySelectorAll('[data-hdsch-test-include]')].filter((input) => input.checked).map((input) => input.value).join('|')
    };
  })()`);
  check('после перезагрузки: сегмент «больше» выбран, чип «выше нормы», у дня тестирования «Все вопросы»',
    restoredDirectionUi.checked === 'greater' && /выше нормы/.test(restoredDirectionUi.chip)
    && restoredDirectionUi.hint === 'Показывать вопросы, где балл выше нормы'
    && restoredDirectionUi.testInclude === 'all', restoredDirectionUi);

  /* 19g. Размер окна: 1180 px в ширину, min(92vh,900px) в высоту. */
  const dialogBox = async () => evaluate(`(() => {
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    const footer = document.querySelector('#repeatTimelineModal .hdsch-footer');
    const save = document.getElementById('hdschSave');
    const list = document.getElementById('hdschList');
    const rect = dialog.getBoundingClientRect();
    const footerRect = footer.getBoundingClientRect();
    const saveRect = save.getBoundingClientRect();
    return {
      width: Math.round(rect.width), height: Math.round(rect.height),
      viewportWidth: window.innerWidth, viewportHeight: window.innerHeight,
      footerVisible: footerRect.height > 0 && footerRect.bottom <= rect.bottom + 1 && footerRect.top >= rect.top - 1,
      saveVisible: saveRect.height > 0 && saveRect.bottom <= rect.bottom + 1,
      pageScroll: document.documentElement.scrollHeight > window.innerHeight + 1,
      listHeight: Math.round(list.getBoundingClientRect().height)
    };
  })()`);
  const expectHeight = (box) => Math.round(Math.min(box.viewportHeight * 0.92, 900));
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false }, sessionId);
  await sleep(450);
  const box1440 = await dialogBox();
  check('1440×900: окно 1180 px в ширину и min(92vh,900px) в высоту, футер и «Сохранить» видны, страница не прокручивается',
    box1440.width === 1180 && Math.abs(box1440.height - expectHeight(box1440)) <= 1
    && box1440.footerVisible === true && box1440.saveVisible === true && box1440.pageScroll === false,
    box1440);
  await shot('20-schedule-window-1440');
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1366, height: 768, deviceScaleFactor: 1, mobile: false }, sessionId);
  await sleep(450);
  const box1366 = await dialogBox();
  check('1366×768: окно 1180×707 помещается, футер и кнопки видны, страница не прокручивается',
    box1366.width === 1180 && Math.abs(box1366.height - expectHeight(box1366)) <= 1
    && box1366.footerVisible === true && box1366.saveVisible === true && box1366.pageScroll === false,
    box1366);
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false }, sessionId);
  await sleep(450);
  const box1920 = await dialogBox();
  check('1920×1080: высота упирается в 900 px (окно ≥ 900 px по высоте), список периодов получил больше места',
    box1920.height === 900 && box1920.width === 1180 && box1920.listHeight > 430 && box1920.pageScroll === false,
    box1920);
  await cdp.send('Emulation.clearDeviceMetricsOverride', {}, sessionId);
  await sleep(300);

  /* 19h. 390 px: новые сегменты видны, влезают в окно, кегль не мельче 12 px. */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, sessionId);
  await sleep(400);
  const narrow281 = await evaluate(`(() => {
    const dialog = document.querySelector('#repeatTimelineModal .hdsch-dialog');
    const rect = dialog.getBoundingClientRect();
    const dir = document.querySelector('[data-period-id="b2"] .hdsch-dir');
    const dirRect = dir.getBoundingClientRect();
    const include = document.querySelector('.hdsch-test-include');
    const includeRect = include.getBoundingClientRect();
    const dirSpan = dir.querySelector('.hdsch-dir-opt span');
    const includeSpan = include.querySelector('.hdsch-test-include-opt span');
    return {
      width: Math.round(rect.width), viewport: window.innerWidth,
      pageScroll: document.documentElement.scrollWidth > window.innerWidth + 1,
      dirFits: dirRect.right <= rect.right + 1 && dirRect.width > 80,
      includeFits: includeRect.right <= rect.right + 1 && includeRect.width > 120,
      dirFont: parseFloat(getComputedStyle(dirSpan).fontSize),
      includeFont: parseFloat(getComputedStyle(includeSpan).fontSize),
      dirVisible: dirRect.height > 0 && dirRect.width > 0,
      includeVisible: includeRect.height > 0 && includeRect.width > 0
    };
  })()`);
  check('390 px: сегменты направления и набора вопросов видны и влезают в окно, кегль не мельче 12 px',
    narrow281.width <= narrow281.viewport && narrow281.pageScroll === false
    && narrow281.dirVisible === true && narrow281.dirFits === true
    && narrow281.includeVisible === true && narrow281.includeFits === true
    && narrow281.dirFont >= 12 && narrow281.includeFont >= 12, narrow281);
  /* В кадр — сама строка «Норма» с сегментом: список прокручиваем к карточке
     b2, иначе на 390 px видно только её верх. */
  await evaluate(`(() => {
    const norm = document.querySelector('[data-period-id="b2"] .hdsch-norm');
    if (norm) norm.scrollIntoView({ block: 'center' });
    return !!norm;
  })()`);
  await sleep(250);
  await shot('23-schedule-390-direction');
  await cdp.send('Emulation.clearDeviceMetricsOverride', {}, sessionId);
  await sleep(300);

  /* 19i. Тёмная тема: новые сегменты тёмные, как и остальные поля окна. */
  await evaluate(`document.documentElement.setAttribute('data-hd-theme','dark')`);
  await sleep(250);
  await discardModal();
  await openModal();
  const dark281 = await evaluate(`(() => {
    const parse = (value) => (String(value).match(/\\d+/g) || []).slice(0, 3).map(Number);
    const sum = (values) => (values || []).reduce((total, item) => total + item, 0);
    const dir = document.querySelector('[data-period-id="b2"] .hdsch-dir');
    const include = document.querySelector('.hdsch-test-include');
    const hint = document.querySelector('[data-period-id="b2"] .hdsch-norm-hint');
    return {
      dirDark: dir ? sum(parse(getComputedStyle(dir).backgroundColor)) < 260 : false,
      includeDark: include ? sum(parse(getComputedStyle(include).backgroundColor)) < 260 : false,
      hintDark: hint ? sum(parse(getComputedStyle(hint).color)) > 300 : false,
      dirText: dir ? getComputedStyle(dir.querySelector('.hdsch-dir-opt span')).color : '',
      includeText: include ? getComputedStyle(include.querySelector('.hdsch-test-include-opt span')).color : ''
    };
  })()`);
  check('тёмная тема: сегменты направления и набора вопросов тёмные, подписи светлые',
    dark281.dirDark === true && dark281.includeDark === true && dark281.hintDark === true
    && dark281.dirText !== '' && dark281.includeText !== '', dark281);
  await shot('25-schedule-v281-dark');
  await discardModal();
  await evaluate(`document.documentElement.setAttribute('data-hd-theme','light')`);
  await sleep(200);

  /* 19i. Английский язык: направления, набор теста и подсказки закрытия. */
  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','en');
    document.documentElement.setAttribute('lang','en');
    return 'en';
  })()`);
  await sleep(250);
  await discardModal();
  await openModal();
  const en281 = await evaluate(`(() => {
    const card = document.querySelector('[data-period-id="b2"]');
    return {
      dir: [...card.querySelectorAll('.hdsch-dir-opt span')].map((span) => span.textContent),
      dirAria: card.querySelector('.hdsch-dir')?.getAttribute('aria-label') || '',
      mode: [...card.querySelectorAll('.hdsch-norm-opt label')].map((label) => label.textContent),
      hint: card.querySelector('.hdsch-norm-hint')?.textContent || '',
      ownDir: [...(card.querySelector('[data-hdsch-qdir="2"]')?.options || [])].map((option) => option.textContent),
      include: [...document.querySelectorAll('.hdsch-test-include-opt span')].map((span) => span.textContent),
      chip: document.querySelector('#hdschStrip .hdsch-chip[data-hdsch-chip="b2"]')?.textContent || '',
      cancelTitle: document.getElementById('hdschCancel')?.getAttribute('title') || '',
      closeTitle: document.getElementById('hdschClose')?.getAttribute('title') || ''
    };
  })()`);
  check('EN: направление нормы, своя норма, набор теста и подсказки закрытия переведены',
    en281.dir.join('|') === 'below|above'
    && /Norm direction — Period 2/.test(en281.dirAria)
    && en281.mode.join('|') === '% of the maximum|points'
    && en281.hint === 'Show questions where the score is above the norm'
    && en281.ownDir.join('|') === 'below|above'
    && en281.include.join('|') === 'All questions|Only below the norm'
    && /above the norm/.test(en281.chip)
    && en281.cancelTitle === 'Close without saving'
    && en281.closeTitle === 'Close and save the changes', en281);
  await shot('24-schedule-v281-en');
  await discardModal();
  await evaluate(`(() => {
    document.documentElement.setAttribute('data-hd-lang','ru');
    document.documentElement.setAttribute('lang','ru');
    if (typeof window.hdRepeatSyncAdaptiveBlock === 'function') window.hdRepeatSyncAdaptiveBlock();
    return 'ru';
  })()`);
  await sleep(200);

  /* 19j. Клик по фону — тот же автосохраняющий путь, что у крестика и Esc. */
  await openModal();
  await setInput('[data-hdsch-norm-value="b3"][data-hdsch-norm-mode="percent"]', '30');
  await sleep(250);
  await evaluate(`document.getElementById('repeatTimelineModal').dispatchEvent(new MouseEvent('mousedown', { bubbles: true, cancelable: true }))`);
  await sleep(400);
  const afterBackdrop = await evaluate(`(() => {
    const block = (window.hdtlMetaPlan()?.blocks || []).find((item) => item.id === 'b3');
    return {
      open: document.getElementById('repeatTimelineModal')?.classList.contains('open') === true,
      toast: document.getElementById('toast')?.textContent || '',
      value: block ? block.threshold.value : null
    };
  })()`);
  check('клик по фону сохраняет правки и закрывает окно (как крестик и Esc)',
    afterBackdrop.open === false && afterBackdrop.value === 30
    && /Изменения расписания сохранены/.test(afterBackdrop.toast), afterBackdrop);

  /* ── Итог ───────────────────────────────────────────────────── */
  const failed = checks.filter((item) => !item.ok);
  check('нет исключений и ошибок консоли в сценарии', problems.length === 0, problems.slice(0, 6));

  writeFileSync(join(outDir, 'report.json'), JSON.stringify({
    generatedAt: new Date().toISOString(),
    baseUrl,
    checks,
    problems,
  }, null, 2));

  console.log('─'.repeat(78));
  console.log(`скриншоты и report.json: ${outDir}`);
  cleanup();
  if (failed.length) {
    console.log(`ПРОВАЛОВ: ${failed.length} из ${checks.length}`);
    process.exit(1);
  }
  console.log(`ВСЁ ЧИСТО (${checks.length} проверок)`);
}

main();
