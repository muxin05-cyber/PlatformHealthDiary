#!/usr/bin/env node
/**
 * audit-adaptive-ui.mjs — headless-проверка пунктов 8–10 (поле «Балл», мелкий
 * шрифт конструктора, дизайн настроек адаптивного опроса).
 *
 * Требуется статический сервер проекта:
 *   python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor
 *
 * Запуск:
 *   node tools/audit-adaptive-ui.mjs fonts        — элементы builder.html с шрифтом < 12px
 *   node tools/audit-adaptive-ui.mjs shots before — скриншоты текущего состояния
 *   node tools/audit-adaptive-ui.mjs shots after  — скриншоты после правок
 *   node tools/audit-adaptive-ui.mjs behavior     — сценарии поля «Балл»
 *
 * Скриншоты: docs/audit-adaptive-ui/<before|after>/.
 */
import { mkdirSync, writeFileSync, mkdtempSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.env.HD_BASE_URL || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const shotsRoot = join(repoRoot, 'docs', 'audit-adaptive-ui');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const SURVEY = {
  currentSurveyId: null,
  surveyMeta: {
    title: 'Оценка уровня стресса',
    category: 'Психология',
    type: 'Ежедневный',
    description: 'Проверка адаптивного режима повторных прохождений.',
    repeatMode: 'adaptive',
    repeatCycleDays: 7,
    nextQuestionId: 4,
    scoring: { enabled: true, formulaMode: 'sum' },
  },
  sections: [
    { id: 1, title: 'Основной раздел', description: '', collapsed: false },
  ],
  questions: [
    {
      id: 1, sectionId: 1, x: 80, y: 100, type: 'single',
      text: 'Как вы оцениваете свой уровень стресса сегодня?',
      options: ['Низкий', 'Средний', 'Высокий'],
      optionWeights: [0, 1, 2],
      repeatThresholdMode: 'percent', repeatThreshold: 50,
    },
    {
      id: 2, sectionId: 1, x: 480, y: 100, type: 'yesno',
      text: 'Были ли сегодня трудности с концентрацией?',
      options: ['Да', 'Нет'], optionWeights: [2, 0],
    },
    {
      id: 3, sectionId: 1, x: 880, y: 100, type: 'multiple',
      text: 'Что помогало справиться со стрессом?',
      options: ['Прогулка', 'Отдых'], optionWeights: [1, 1],
    },
  ],
  rules: [],
};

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
      }, 30000);
    });
  }
  on(listener) { this.listeners.push(listener); }
}

async function waitForHttp(url, timeoutMs = 25000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      if (response.ok) return response;
    } catch { /* ещё не поднялся */ }
    if (Date.now() - started > timeoutMs) throw new Error(`не дождались ${url}`);
    await sleep(250);
  }
}

async function connect(wsUrl) {
  const socket = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, { once: true });
    socket.addEventListener('error', () => reject(new Error('не удалось подключиться к DevTools')), { once: true });
  });
  return new Cdp(socket);
}

async function launchChrome() {
  const profile = mkdtempSync(join(tmpdir(), 'hd-chrome-'));
  const port = 9800 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new', '--disable-gpu', '--no-sandbox', '--no-first-run',
    '--no-default-browser-check', '--hide-scrollbars', '--window-size=1280,900',
    `--user-data-dir=${profile}`, `--remote-debugging-port=${port}`, 'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => { try { chrome.kill(); } catch { /* уже завершён */ } };
  process.on('exit', cleanup);
  const version = await (await waitForHttp(`http://127.0.0.1:${port}/json/version`)).json();
  const cdp = await connect(version.webSocketDebuggerUrl);
  return { cdp, cleanup };
}

async function openPage(cdp, url, { width = 1280, height = 900, theme = 'light', seed = null } = {}) {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width < 480,
  }, sessionId);
  const evaluate = async (expression) => {
    const result = await cdp.send('Runtime.evaluate', {
      expression, returnByValue: true, awaitPromise: true,
    }, sessionId);
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
    }
    return result.result?.value;
  };
  const errors = [];
  cdp.on((message) => {
    if (message.sessionId !== sessionId) return;
    if (message.method === 'Runtime.exceptionThrown') {
      const details = message.params.exceptionDetails || {};
      errors.push(details.exception?.description || details.text || 'исключение');
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      errors.push((message.params.args || []).map((arg) => arg.value ?? arg.description ?? '?').join(' '));
    }
  });
  // Сначала открываем origin, чтобы записать seed в localStorage.
  await cdp.send('Page.navigate', { url: `${baseUrl}/index.html` }, sessionId);
  await sleep(700);
  await evaluate(`(() => {
    try {
      localStorage.setItem('healthdiary_creator_settings_v1', JSON.stringify({theme: ${JSON.stringify(theme)}, fontSize: 'normal', language: 'ru'}));
      ${seed ? `localStorage.setItem('healthdiary_builder_payload_v1', ${JSON.stringify(JSON.stringify(seed))});` : ''}
      sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role: 'creator', email: 'doctor@example.com', name: 'Врач'}));
    } catch (e) {}
    return true;
  })()`);
  await cdp.send('Page.navigate', { url }, sessionId);
  await sleep(2200);
  await evaluate(`document.documentElement.setAttribute('data-hd-theme', ${JSON.stringify(theme)}); true`);
  await sleep(250);
  return { targetId, sessionId, evaluate, errors };
}

async function closePage(cdp, targetId) {
  try { await cdp.send('Target.closeTarget', { targetId }); } catch { /* уже закрыт */ }
}

async function shot(cdp, sessionId, outPath, clip = null) {
  mkdirSync(dirname(outPath), { recursive: true });
  const params = { format: 'png' };
  if (clip) params.clip = { ...clip, scale: 1 };
  const { data } = await cdp.send('Page.captureScreenshot', params, sessionId);
  writeFileSync(outPath, Buffer.from(data, 'base64'));
  console.log(`  → ${outPath}`);
}

async function rectOf(evaluate, selector) {
  return evaluate(`(() => {
    const el = document.querySelector(${JSON.stringify(selector)});
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return {x: Math.max(0, r.x - 8), y: Math.max(0, r.y - 8), width: r.width + 16, height: r.height + 16};
  })()`);
}

async function scrollPanelTo(evaluate, selector) {
  await evaluate(`(() => {
    const props = document.getElementById('properties');
    const el = props && props.querySelector(${JSON.stringify(selector)});
    if (props && el) props.scrollTop = Math.max(0, el.offsetTop - 80);
    return true;
  })()`);
  await sleep(300);
}

/* ── fonts: элементы с мелким шрифтом в конструкторе ───────────────────── */
async function runFonts(cdp) {
  const page = await openPage(cdp, `${baseUrl}/builder.html`, { seed: SURVEY });
  if (page.errors.length) console.log('ошибки страницы:', page.errors);
  const collect = (includeHidden = false) => page.evaluate(`(() => {
    const rows = [];
    const skip = new Set(['SCRIPT', 'STYLE', 'SVG', 'PATH', 'DEFS', 'MARKER', 'LINEARGRADIENT', 'STOP']);
    const root = document.body;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    let node;
    while ((node = walker.nextNode())) {
      if (skip.has(node.tagName)) continue;
      const style = getComputedStyle(node);
      const r = node.getBoundingClientRect();
      const hidden = style.display === 'none' || style.visibility === 'hidden' || r.width < 1 || r.height < 1;
      if (hidden && !${includeHidden}) continue;
      if (!hidden && (r.width < 1 || r.height < 1)) continue;
      const size = parseFloat(style.fontSize);
      if (!(size >= 1 && size < 12)) continue;
      const text = (node.childElementCount ? '' : (node.textContent || '')).trim().replace(/\\s+/g, ' ').slice(0, 60);
      const chain = [];
      let p = node;
      for (let i = 0; i < 4 && p && p !== document.body; i++) {
        chain.push(p.id ? '#' + p.id : (p.className && typeof p.className === 'string' ? '.' + p.className.trim().split(/\\s+/).slice(0, 2).join('.') : p.tagName.toLowerCase()));
        p = p.parentElement;
      }
      rows.push({
        sel: node.id ? '#' + node.id : (node.className && typeof node.className === 'string' ? '.' + node.className.trim().split(/\\s+/).join('.') : node.tagName.toLowerCase()),
        chain: chain.join(' < '),
        hidden,
        tag: node.tagName.toLowerCase(),
        size,
        text,
        inPanel: !!node.closest('#properties'),
        inLeft: !!node.closest('#leftPanel'),
      });
    }
    rows.sort((a, b) => a.size - b.size);
    return rows;
  })()`);
  const at1280 = await collect();
  console.log(`\nшрифт < 12px в builder.html (1280×900): ${at1280.length}`);
  const bySize = new Map();
  at1280.forEach((row) => {
    const key = `${row.size}px | ${row.sel}`;
    if (!bySize.has(key)) bySize.set(key, { ...row, count: 0 });
    bySize.get(key).count += 1;
  });
  [...bySize.values()].sort((a, b) => a.size - b.size || a.sel.localeCompare(b.sel)).forEach((row) => {
    console.log(`  ${String(row.size).padStart(5)}px ×${String(row.count).padStart(2)}  ${row.inPanel ? 'R' : row.inLeft ? 'L' : 'C'}  ${row.sel}  ← ${row.chain}${row.text ? '  «' + row.text + '»' : ''}`);
  });

  const hidden1280 = await collect(true);
  const hiddenOnly = hidden1280.filter((row) => row.hidden);
  console.log(`\nшрифт < 12px в скрытых узлах builder.html: ${hiddenOnly.length}`);
  const byHidden = new Map();
  hiddenOnly.forEach((row) => {
    const key = `${row.size}px | ${row.sel}`;
    if (!byHidden.has(key)) byHidden.set(key, { ...row, count: 0 });
    byHidden.get(key).count += 1;
  });
  [...byHidden.values()].sort((a, b) => a.size - b.size || a.sel.localeCompare(b.sel)).forEach((row) => {
    console.log(`  ${String(row.size).padStart(5)}px ×${String(row.count).padStart(2)}  ${row.inPanel ? 'R' : row.inLeft ? 'L' : 'C'}  ${row.sel}  ← ${row.chain}${row.text ? '  «' + row.text + '»' : ''}`);
  });

  // 390px: панели открываются поверх холста; проверяем после раскрытия панели вопроса.
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: 390, height: 844, deviceScaleFactor: 1, mobile: true,
  }, page.sessionId);
  await sleep(400);
  await page.evaluate(`(() => { try { document.getElementById('properties')?.classList.remove('hidden'); } catch(e){} return true; })()`);
  const at390 = await collect();
  console.log(`\nшрифт < 12px в builder.html (390×844): ${at390.length}`);
  const bySize390 = new Map();
  at390.forEach((row) => {
    const key = `${row.size}px | ${row.sel}`;
    if (!bySize390.has(key)) bySize390.set(key, { ...row, count: 0 });
    bySize390.get(key).count += 1;
  });
  [...bySize390.values()].sort((a, b) => a.size - b.size || a.sel.localeCompare(b.sel)).slice(0, 60).forEach((row) => {
    console.log(`  ${String(row.size).padStart(5)}px ×${String(row.count).padStart(2)}  ${row.inPanel ? 'R' : row.inLeft ? 'L' : 'C'}  ${row.sel}${row.text ? '  «' + row.text + '»' : ''}`);
  });
  writeFileSync(join(shotsRoot, 'fonts-audit.json'), JSON.stringify({ at1280, hidden1280, at390 }, null, 2));
  await closePage(cdp, page.targetId);
}

/* ── shots: до/после ────────────────────────────────────────────────────── */
async function runShots(cdp, stage) {
  const dir = join(shotsRoot, stage);

  // 1. Модалка «Повторные прохождения» (create.html), адаптивный режим.
  for (const [theme, width, height, suffix] of [
    ['light', 1280, 900, 'create-repeat-adaptive-1280-light'],
    ['dark', 1280, 900, 'create-repeat-adaptive-1280-dark'],
    ['light', 390, 844, 'create-repeat-adaptive-390-light'],
    ['dark', 390, 844, 'create-repeat-adaptive-390-dark'],
  ]) {
    const page = await openPage(cdp, `${baseUrl}/create.html`, { width, height, theme });
    if (page.errors.length) console.log(`  ошибки ${suffix}:`, page.errors);
    await page.evaluate(`(() => {
      window.__hdRepeatSurvey = {
        meta: { scoring: { enabled: true } },
        questions: [
          { id: 1, type: 'single', options: ['A','B'], optionWeights: [0,1] },
          { id: 2, type: 'scale', scaleMin: 0, scaleMax: 10 }
        ]
      };
      openRepeatMenu();
      setRepeatMode('adaptive');
      return true;
    })()`);
    await sleep(500);
    await shot(cdp, page.sessionId, join(dir, `${suffix}.png`));
    await closePage(cdp, page.targetId);
  }

  // 2. Правая панель конструктора: баллы вариантов + порог повтора.
  for (const [theme, width, height, suffix] of [
    ['light', 1280, 900, 'builder-panel-1280-light'],
    ['dark', 1280, 900, 'builder-panel-1280-dark'],
    ['light', 390, 844, 'builder-panel-390-light'],
    ['dark', 390, 844, 'builder-panel-390-dark'],
  ]) {
    const page = await openPage(cdp, `${baseUrl}/builder.html`, { width, height, theme, seed: SURVEY });
    if (page.errors.length) console.log(`  ошибки ${suffix}:`, page.errors);
    await sleep(500);
    await shot(cdp, page.sessionId, join(dir, `${suffix}-full.png`));
    if (width < 900) {
      // На ≤700 px панели складываются в колонку: правая панель ниже холста.
      await page.evaluate(`(() => { document.getElementById('properties')?.scrollIntoView({block:'start'}); return true; })()`);
      await sleep(400);
    }
    const topRect = await rectOf(page.evaluate, '#properties');
    if (topRect) await shot(cdp, page.sessionId, join(dir, `${suffix}-top.png`), topRect);
    await scrollPanelTo(page.evaluate, '.repeat-threshold-field');
    const rect = await rectOf(page.evaluate, '#properties');
    if (rect) await shot(cdp, page.sessionId, join(dir, `${suffix}.png`), rect);
    await closePage(cdp, page.targetId);
  }
}

/* ── behavior: поле «Балл» (п.8) ────────────────────────────────────────── */
async function pressKey(cdp, sessionId, key, code, vk) {
  await cdp.send('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk,
  }, sessionId);
  await cdp.send('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk,
  }, sessionId);
  await sleep(120);
}

async function runBehavior(cdp) {
  const page = await openPage(cdp, `${baseUrl}/builder.html`, { seed: SURVEY });
  await sleep(300);
  const { sessionId, evaluate } = page;
  const steps = [];
  const log = (name, value) => steps.push({ name, value });
  const read = () => evaluate(`(() => {
    const q = questions.find(x => x.id === 1);
    const el = document.querySelector('#properties .option-row .option-weight input');
    return {
      value: el ? el.value : null,
      focused: !!el && document.activeElement === el,
      model: q ? q.optionWeights : null,
      sameNode: el === document.querySelector('#properties .option-row .option-weight input'),
      attrs: el ? { min: el.min, max: el.max, step: el.step, inputmode: el.getAttribute('inputmode') } : null,
    };
  })()`);
  const setValue = (value) => evaluate(`(() => {
    const el = document.querySelector('#properties .option-row .option-weight input');
    if (!el) return false;
    el.focus();
    el.value = ${JSON.stringify(value)};
    el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: ${JSON.stringify(value)} }));
    return true;
  })()`);
  try {
    log('initial', await read());

    // 1. Стрелка вверх/вниз — шаг 1 (нативное поведение input[type=number]).
    await setValue('3');
    await pressKey(cdp, sessionId, 'ArrowUp', 'ArrowUp', 38);
    log('arrowUpFrom3', await read());
    await pressKey(cdp, sessionId, 'ArrowDown', 'ArrowDown', 40);
    await pressKey(cdp, sessionId, 'ArrowDown', 'ArrowDown', 40);
    log('arrowDownFrom4', await read());
    await setValue('1');
    await pressKey(cdp, sessionId, 'ArrowDown', 'ArrowDown', 40);
    log('arrowDownToZero', await read());
    await pressKey(cdp, sessionId, 'ArrowDown', 'ArrowDown', 40);
    log('arrowDownStaysZero', await read());
    await setValue('1000');
    await pressKey(cdp, sessionId, 'ArrowUp', 'ArrowUp', 38);
    log('arrowUpStaysMax', await read());

    // 2. Реальный ввод «-5» через клавиатуру: минус не должен появиться.
    await evaluate(`(() => { const el = document.querySelector('#properties .option-row .option-weight input'); el.focus(); el.select(); return true; })()`);
    await cdp.send('Input.insertText', { text: '-5' }, sessionId);
    await sleep(200);
    log('typedMinus5', await read());

    // 3. Реальный ввод «2.5».
    await evaluate(`(() => { const el = document.querySelector('#properties .option-row .option-weight input'); el.focus(); el.select(); return true; })()`);
    await cdp.send('Input.insertText', { text: '2.5' }, sessionId);
    await sleep(200);
    log('typedDecimal', await read());

    // 4. Реальный ввод «abc».
    await evaluate(`(() => { const el = document.querySelector('#properties .option-row .option-weight input'); el.focus(); el.select(); return true; })()`);
    await cdp.send('Input.insertText', { text: 'abc' }, sessionId);
    await sleep(200);
    log('typedLetters', await read());

    // 5. Вставка (insertFromPaste): остаются только цифры, знаки и точка — нет.
    log('pasteSanitize', await evaluate(`(() => {
      const el = document.querySelector('#properties .option-row .option-weight input');
      const results = {};
      ['-5', '2.5', '+5', '1e3', 'abc'].forEach((text) => {
        el.value = '9';
        const event = new InputEvent('beforeinput', { bubbles: true, cancelable: true, inputType: 'insertFromPaste', data: text });
        el.dispatchEvent(event);
        const q = questions.find(x => x.id === 1);
        results[text] = { prevented: event.defaultPrevented, value: el.value, model: q.optionWeights[0] };
      });
      return results;
    })()`));

    // 6. Кламп сверху 0…1000.
    await setValue('1500');
    log('clampHigh', await read());
    await setValue('7');
    log('normal', await read());
    log('hintTotal', await evaluate(`document.querySelector('#properties .option-weight-hint-total')?.textContent || null`));

    // 6. Пустое поле: 0 в модели, поле не перерисовывается, фокус на месте.
    await evaluate(`(() => { const el = document.querySelector('#properties .option-row .option-weight input'); el.focus(); el.select(); return true; })()`);
    await pressKey(cdp, sessionId, 'Backspace', 'Backspace', 8);
    log('emptyWhileTyping', await read());
    await evaluate(`(() => { const el = document.querySelector('#properties .option-row .option-weight input'); el.blur(); return true; })()`);
    await sleep(250);
    log('emptyAfterBlur', await read());

    // 7. Перерисовка панели и определение.
    await setValue('12');
    await evaluate(`(() => { renderPanel(); return true; })()`);
    await sleep(250);
    log('afterRerender', await read());
    log('definition', await evaluate(`(() => {
      const q = questions.find(x => x.id === 1);
      return { weights: q.optionWeights, allIntegers: q.optionWeights.every(n => Number.isInteger(n)) };
    })()`));

    // 8. «Да / Нет»: те же атрибуты и санитизация.
    await evaluate(`(() => {
      selectedQuestionId = 2;
      renderPanel();
      return true;
    })()`);
    await sleep(250);
    log('yesnoField', await evaluate(`(() => {
      const inputs = document.querySelectorAll('#properties .yesno-weights input');
      const el = inputs[0];
      if (!el) return null;
      el.focus();
      el.value = '3';
      el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: '3' }));
      const before = questions.find(x => x.id === 2).optionWeights.slice();
      el.value = '2.5';
      el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: '2.5' }));
      return {
        count: inputs.length,
        attrs: { min: el.min, max: el.max, step: el.step, inputmode: el.getAttribute('inputmode') },
        before, after: questions.find(x => x.id === 2).optionWeights.slice(),
        value: el.value,
      };
    })()`));

    // 9. «Сохранение/перезагрузка»: определение через штатный сборщик,
    //    затем — загрузка новой страницы из черновика реального формата
    //    (currentSurveyId/surveyMeta/questions/sections/rules).
    const saved = await evaluate(`(() => {
      const def = hdCollectSurveyDefinition({ commitEditors: false });
      return { currentSurveyId: def.id, surveyMeta: def.meta, questions: def.questions, sections: def.sections, rules: def.rules };
    })()`);
    log('savedDefinitionWeights', saved.questions.find((x) => x.id === 1).optionWeights);
    log('savedDefinitionIntegers', saved.questions.find((x) => x.id === 1).optionWeights.every((n) => Number.isInteger(n)));
    await closePage(cdp, page.targetId);
    const reloaded = await openPage(cdp, `${baseUrl}/builder.html`, { seed: saved });
    await sleep(800);
    log('afterReload', await reloaded.evaluate(`(() => {
      const el = document.querySelector('#properties .option-row .option-weight input');
      const q = questions.find(x => x.id === 1);
      return {
        value: el ? el.value : null,
        model: q ? q.optionWeights : null,
        adaptive: hdBuilderAdaptiveMode(),
        weightInputs: document.querySelectorAll('#properties .option-row .option-weight input').length,
        thresholdVisible: !!document.querySelector('#properties .repeat-threshold-field'),
      };
    })()`));
    await closePage(cdp, reloaded.targetId);
    steps.push({ name: 'pageErrorsReloaded', value: reloaded.errors });
  } catch (error) {
    steps.push({ name: 'exception', value: String(error && error.stack || error) });
  }
  steps.push({ name: 'pageErrors', value: page.errors });
  console.log(JSON.stringify({ steps }, null, 2));
  writeFileSync(join(shotsRoot, 'behavior-check.json'), JSON.stringify({ steps }, null, 2));
  await closePage(cdp, page.targetId);
}

/* ── dialogs: мелкий шрифт в диалогах конструктора ─────────────────────── */
async function runDialogs(cdp) {
  const dialogs = [
    ['Настройки вариантов', 'openOptionModal108()'],
    ['Подсчёт баллов', 'openScoring104()'],
    ['Методика', 'openMethodology118()'],
    ['Импорт вопросов', 'openImportQuestions142()'],
    ['Предпросмотр', 'preview()'],
    ['Пояснение к подсчёту', 'openScoringInfo110()'],
  ];
  const all = {};
  for (const [name, call] of dialogs) {
    const page = await openPage(cdp, `${baseUrl}/builder.html`, { seed: SURVEY });
    try {
      await page.evaluate(`(() => { try { ${call}; return true; } catch (e) { return String(e); } })()`);
      await sleep(700);
      const rows = await page.evaluate(`(() => {
        const skip = new Set(['SCRIPT', 'STYLE', 'SVG', 'PATH', 'DEFS', 'MARKER', 'LINEARGRADIENT', 'STOP']);
        const rows = [];
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT);
        let node;
        while ((node = walker.nextNode())) {
          if (skip.has(node.tagName)) continue;
          const style = getComputedStyle(node);
          const r = node.getBoundingClientRect();
          const hidden = style.display === 'none' || style.visibility === 'hidden' || r.width < 1 || r.height < 1;
          const size = parseFloat(style.fontSize);
          if (!(size >= 1 && size < 12)) continue;
          const chain = [];
          let p = node;
          for (let i = 0; i < 4 && p && p !== document.body; i++) {
            chain.push(p.id ? '#' + p.id : (p.className && typeof p.className === 'string' ? '.' + p.className.trim().split(/\\s+/).slice(0, 2).join('.') : p.tagName.toLowerCase()));
            p = p.parentElement;
          }
          rows.push({ hidden, size, sel: node.id ? '#' + node.id : (node.className && typeof node.className === 'string' ? '.' + node.className.trim().split(/\\s+/).join('.') : node.tagName.toLowerCase()), chain: chain.join(' < '), text: (node.textContent || '').trim().replace(/\\s+/g, ' ').slice(0, 50) });
        }
        return rows;
      })()`);
      const unique = new Map();
      rows.forEach((row) => {
        const key = `${row.size}px | ${row.sel}`;
        if (!unique.has(key)) unique.set(key, { ...row, count: 0 });
        unique.get(key).count += 1;
      });
      const list = [...unique.values()].sort((a, b) => a.size - b.size || a.sel.localeCompare(b.sel));
      all[name] = list;
      console.log(`\n${name}: ${list.length}`);
      list.forEach((row) => console.log(`  ${String(row.size).padStart(5)}px ×${String(row.count).padStart(2)}${row.hidden ? ' [hidden]' : '         '}  ${row.sel}  ← ${row.chain}${row.text ? '  «' + row.text + '»' : ''}`));
      const overflow = await page.evaluate(`(() => {
        const root = document.querySelector('.modal-backdrop.open, .hdx-backdrop.open');
        if (!root) return null;
        const rows = [];
        root.querySelectorAll('*').forEach((el) => {
          if (!(el instanceof HTMLElement)) return;
          const style = getComputedStyle(el);
          if (style.display === 'none' || style.visibility === 'hidden') return;
          const r = el.getBoundingClientRect();
          if (r.width < 1 || r.height < 1) return;
          if (el.scrollWidth > el.clientWidth + 1 && style.overflowX === 'visible') {
            rows.push({ sel: el.id ? '#' + el.id : (el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\\s+/).join('.') : el.tagName.toLowerCase()), scroll: el.scrollWidth, client: el.clientWidth });
          }
        });
        return rows.slice(0, 20);
      })()`);
      if (overflow && overflow.length) {
        console.log(`  переполнения: ${overflow.length}`);
        overflow.forEach((row) => console.log(`    ${row.sel} ${row.scroll} > ${row.client}`));
      }
    } finally {
      await closePage(cdp, page.targetId);
    }
  }
  writeFileSync(join(shotsRoot, 'fonts-dialogs.json'), JSON.stringify(all, null, 2));
}

/* ── overflow: не сломался ли layout после подъёма шрифтов ─────────────── */
async function runOverflow(cdp) {
  for (const [width, height] of [[1280, 900], [390, 844]]) {
    const page = await openPage(cdp, `${baseUrl}/builder.html`, { width, height, seed: SURVEY });
    const data = await page.evaluate(`(() => {
      const out = [];
      const panel = document.getElementById('properties');
      const collect = (root, label) => {
        if (!root) return;
        root.querySelectorAll('*').forEach((el) => {
          if (!(el instanceof HTMLElement)) return;
          const style = getComputedStyle(el);
          if (style.display === 'none' || style.visibility === 'hidden') return;
          const r = el.getBoundingClientRect();
          if (r.width < 1 || r.height < 1) return;
          if (el.scrollWidth > el.clientWidth + 1 && style.overflowX === 'visible') {
            out.push({ label, sel: el.id ? '#' + el.id : el.className ? '.' + String(el.className).trim().split(/\\s+/).join('.') : el.tagName.toLowerCase(), scroll: el.scrollWidth, client: el.clientWidth });
          }
        });
      };
      collect(document.querySelector('.app-header'), 'header');
      collect(document.getElementById('leftPanel'), 'left');
      collect(panel, 'right');
      collect(document.querySelector('.canvas-area'), 'canvas');
      const modes = [...document.querySelectorAll('.repeat-threshold-mode')].map((el) => {
        const cs = getComputedStyle(el);
        const ctx = document.createElement('canvas').getContext('2d');
        ctx.font = cs.fontWeight + ' ' + cs.fontSize + ' ' + cs.fontFamily;
        return {
          text: el.textContent.trim(), width: Math.round(el.getBoundingClientRect().width),
          scroll: el.scrollWidth, height: Math.round(el.getBoundingClientRect().height),
          font: cs.fontSize, padding: cs.padding, textWidth: Math.round(ctx.measureText(el.textContent.trim()).width),
        };
      });
      return { out, modes, panelWidth: panel ? Math.round(panel.getBoundingClientRect().width) : 0 };
    })()`);
    console.log(`\n${width}×${height}: панель ${data.panelWidth}px, переполнений ${data.out.length}`);
    data.out.slice(0, 20).forEach((row) => console.log(`  ${row.label}: ${row.sel} ${row.scroll} > ${row.client}`));
    data.modes.forEach((row) => console.log(`  mode «${row.text}» ${row.width}px, scroll ${row.scroll}, h=${row.height}, font ${row.font}, padding ${row.padding}, text ${row.textWidth}px`));
    await closePage(cdp, page.targetId);
  }
}

async function main() {
  const command = process.argv[2] || 'fonts';
  const stage = process.argv[3] === 'before' ? 'before' : 'after';
  mkdirSync(shotsRoot, { recursive: true });
  const { cdp, cleanup } = await launchChrome();
  try {
    if (command === 'fonts') await runFonts(cdp);
    else if (command === 'dialogs') await runDialogs(cdp);
    else if (command === 'overflow') await runOverflow(cdp);
    else if (command === 'shots') await runShots(cdp, stage);
    else if (command === 'behavior') await runBehavior(cdp);
    else throw new Error(`неизвестная команда: ${command}`);
  } finally {
    cleanup();
  }
}

main().catch((error) => { console.error(error); process.exit(1); });
