#!/usr/bin/env node
/**
 * font-audit.mjs — аудит фактических computed font-size во всех модальных окнах
 * конструктора (builder.html) и скриншоты каждого окна.
 *
 * Запуск (нужен статический сервер проекта на 8765):
 *   node tools/font-audit.mjs [http://127.0.0.1:8765] [outDir]
 *
 * Что делает:
 *   1. сеет адаптивный опрос с вопросами, вариантами, баллами и расписанием;
 *   2. открывает каждое окно конструктора (превью, доступ, расписание, настройки
 *      варианта, подсчёт, справка о подсчёте, методика, пример дневника, импорт);
 *   3. обходит текстовые узлы окна и собирает computed font-size каждого;
 *   4. пишет outDir/font-audit.json (все записи + минимум по (тег, класс)),
 *      печатает offenders — текст мельче 12 px и подписи полей мельче 13 px;
 *   5. снимает скриншот каждого окна в outDir.
 *
 * Код возврата: 0 — мельче минимума ничего нет, 1 — есть нарушения.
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
const MIN_TEXT = 12;
const MIN_FIELD = 13;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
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

const AUDIT_FN = `(() => {
  const root = document.querySelector(ROOT);
  if (!root) return { error: 'нет корня окна', root: ROOT, entries: [] };
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
  const entries = [];
  const seen = new Set();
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
    const key = Math.round(size * 10) + '|' + element.tagName + '|' + (element.className || '') + '|' + text.slice(0, 24);
    if (seen.has(key)) continue;
    seen.add(key);
    const cls = typeof element.className === 'string' ? element.className.trim().split(/\\s+/).filter(Boolean) : [];
    let label = element.tagName.toLowerCase();
    if (element.id) label += '#' + element.id;
    if (cls.length) label += '.' + cls.join('.');
    entries.push({ size, label, tag: element.tagName.toLowerCase(), cls: element.className || '', text: text.slice(0, 60) });
  }
  return { entries };
})()`;

const DIALOGS = [
  { name: '01-preview', title: 'Предпросмотр (previewModal)', root: '#previewModal .preview-modal', open: 'preview()', close: 'closePreview()', steps: [] },
  { name: '02-access', title: 'Настройки доступа', root: '#accessSettingsModal .access-settings-modal', open: "openAccessSettings('draft')", close: 'closeAccessSettings()', steps: [] },
  { name: '03-schedule', title: 'Расписание прохождений', root: '#repeatTimelineModal .hdsch-dialog', open: 'window.openRepeatTimeline()', close: 'window.closeRepeatTimeline()', steps: [
    `(() => { const node = document.querySelector('[data-hdsch-more]'); if (node) node.click(); return 'more'; })()`,
  ] },
  { name: '03b-schedule-empty', title: 'Расписание: пустое состояние', root: '#repeatTimelineModal .hdsch-dialog', open: 'window.openRepeatTimeline()', close: 'window.closeRepeatTimeline()', steps: [
    `(() => { const node = document.getElementById('hdschClear'); if (node) node.click(); return 'clear'; })()`,
  ] },
  { name: '04-options', title: 'Настройки вариантов', root: '#hdx-option-settings-modal .hdx-dialog', open: '(selectedQuestionId=1, window.openOptionSettings114())', close: 'window.closeOptionModal110?.()', steps: [
    `(() => { const node = document.querySelectorAll('#hdx-option-settings-modal .hdx-tab')[1]; if (node) node.click(); return 'reverse'; })()`,
    `(() => { const node = document.querySelectorAll('#hdx-option-settings-modal .hdx-tab')[2]; if (node) node.click(); return 'hidden'; })()`,
    `(() => { const node = document.querySelectorAll('#hdx-option-settings-modal .hdx-tab')[3]; if (node) node.click(); return 'order'; })()`,
    `(() => { const node = document.querySelectorAll('#hdx-option-settings-modal .hdx-tab')[4]; if (node) node.click(); return 'condition'; })()`,
  ] },
  { name: '05-scoring', title: 'Подсчёт баллов', root: '#scorePanel104 .v110-modal', open: 'window.openScoring104()', close: 'window.closeScoring104?.()', steps: [
    `(() => { const list = document.querySelectorAll('#scorePanel104 .v110-tabs button'); if (list[1]) list[1].click(); return 'formula'; })()`,
    `(() => { const list = document.querySelectorAll('#scorePanel104 .v110-tabs button'); if (list[2]) list[2].click(); return 'cutoffs'; })()`,
    `(() => { if (window.addCutoff110) window.addCutoff110(); return 'add-cutoff'; })()`,
    `(() => { if (window.addScale110) window.addScale110(); return 'add-scale'; })()`,
  ] },
  { name: '06-scoring-info', title: 'Справка о подсчёте', root: '#scoringInfoModal110 .hd-info-dialog', open: 'window.openScoringInfo110()', close: 'window.closeScoringInfo110?.()', steps: [] },
  { name: '07-methodology', title: 'Методика', root: '#v118-methodology-modal .v118-methodology-dialog', open: 'window.openMethodology118()', close: 'window.closeMethodology118?.()', steps: [
    `(() => { window.selectInstrumentType118?.('calculator'); return 'calculator'; })()`,
    `(() => { window.selectInstrumentType118?.('diary'); return 'diary'; })()`,
    `(() => { window.selectInstrumentType118?.('clinical'); return 'clinical'; })()`,
  ] },
  { name: '08-diary-demo', title: 'Пример дневника', root: '#hd-inst-demo-modal .hd-inst-demo', open: '(window.toggleDiaryField118?.(2,true), window.openDiaryDemo118())', close: 'window.closeDiaryDemo118?.()', steps: [] },
  { name: '09-import', title: 'Импорт вопросов', root: '#hdImportModal142 .hd-import-dialog', open: 'window.openImportQuestions142()', close: 'window.closeImportQuestions142?.()', steps: [
    `(() => { insertImportSample142(); parseImportQuestions142(); return 'sample'; })()`,
    `(() => { const list = document.querySelectorAll('#hdImportModal142 .hd-import-tabs button'); if (list[1]) list[1].click(); return 'tab-2'; })()`,
    `(() => { const list = document.querySelectorAll('#hdImportModal142 .hd-import-tabs button'); if (list[2]) list[2].click(); return 'tab-3'; })()`,
  ] },
];

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  await waitForHttp(`${baseUrl}/index.html`).catch((error) => {
    console.error(`Сайт недоступен: ${error.message}`);
    console.error('Поднимите сервер: node tools/serve-constructor.mjs');
    process.exit(1);
  });
  mkdirSync(outDir, { recursive: true });

  const profile = mkdtempSync(join(tmpdir(), 'hd-fonts-'));
  const port = 9700 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--window-size=1440,1000',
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
    await sleep(350);
    const image = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
    writeFileSync(join(outDir, `${name}.png`), Buffer.from(image.data, 'base64'));
  };

  /* ── Подготовка: адаптивный опрос с вариантами и планом ───────── */
  await cdp.send('Page.navigate', { url: `${baseUrl}/index.html` }, sessionId);
  await sleep(1200);
  const seeded = await evaluate(`(() => {
    const payload = {
      currentSurveyId: 'font-audit',
      surveyMeta: {
        title: 'Аудит шрифтов', type: 'Дневник', category: 'Тест', description: 'Опрос для проверки размеров текста в окнах конструктора.',
        icon: 'leaf', access: 'closed',
        repeatMode: 'adaptive', repeatCycleDays: 30,
        repeatPlan: {
          anchoring: 'cycle', cycleDays: 7,
          blocks: [
            { id: 'b1', fromDay: 1, toDay: 1, kind: 'full', uniformThreshold: true, threshold: { mode: 'percent', value: 50 }, questionThresholds: {}, include: 'all', questionIds: [], affectsNext: false, patientTitle: 'Все вопросы' },
            { id: 'b2', fromDay: 2, toDay: 6, kind: 'below', uniformThreshold: true, threshold: { mode: 'percent', value: 50 }, questionThresholds: {}, include: 'below', questionIds: [], affectsNext: false, patientTitle: 'Короткое прохождение' },
            { id: 'b3', fromDay: 7, toDay: 7, kind: 'review', uniformThreshold: true, threshold: { mode: 'percent', value: 20 }, questionThresholds: {}, include: 'below', questionIds: [], affectsNext: false, patientTitle: 'Контрольный срез' }
          ]
        },
        schedule: { mode: 'daily', time: '09:00', times: ['09:00'], days: [0,1,2,3,4,5,6], monthDay: 1, timezone: 'Europe/Moscow' }
      },
      sections: [{ id: 1, title: 'Раздел 1', description: 'Первый раздел опроса.', collapsed: false }],
      questions: [
        { id: 1, sectionId: 1, x: 80, y: 120, text: 'Насколько выражена боль сегодня?', type: 'single', options: ['Нет боли','Слабая','Умеренная','Сильная'], optionWeights: [0,1,2,3] },
        { id: 2, sectionId: 1, x: 420, y: 120, text: 'Оцените общее самочувствие', type: 'scale', scaleMin: 1, scaleMax: 10 },
        { id: 3, sectionId: 1, x: 760, y: 120, text: 'Сколько шагов прошли за день?', type: 'number' }
      ],
      rules: []
    };
    localStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1', JSON.stringify(payload));
    return 'seed';
  })()`);
  await cdp.send('Page.navigate', { url: `${baseUrl}/builder.html` }, sessionId);
  await sleep(2000);
  const boot = await evaluate(`(() => ({
    seeded: ${JSON.stringify('seed')},
    url: location.pathname,
    questions: typeof questions !== 'undefined' && Array.isArray(questions) ? questions.length : -1,
    adaptive: typeof surveyMeta === 'object' && surveyMeta ? String(surveyMeta.repeatMode || '') : '',
    schedule: typeof window.openRepeatTimeline,
    option: typeof window.openOptionSettings114,
    scoring: typeof window.openScoring104
  }))()`);
  console.log('загрузка: ' + JSON.stringify(boot));

  const report = [];
  for (const dialog of DIALOGS) {
    const opened = await evaluate(`(() => { const value = ${dialog.open}; return value === false ? false : true; })()`);
    await sleep(600);
    const rootExpr = JSON.stringify(dialog.root);
    const collect = async () => {
      const info = await evaluate(`${AUDIT_FN.replace('ROOT', rootExpr)}`);
      const open = await evaluate(`(() => {
        const node = document.querySelector(${rootExpr});
        if (!node) return false;
        const rect = node.getBoundingClientRect();
        return rect.width > 0 && rect.height > 0;
      })()`);
      return { info, open };
    };
    const first = await collect();
    const entries = (first.info && first.info.entries) || [];
    let visible = first.open;
    for (const step of dialog.steps || []) {
      await evaluate(step);
      await sleep(400);
      const next = await collect();
      visible = visible || next.open;
      for (const entry of (next.info && next.info.entries) || []) entries.push(entry);
    }
    report.push({ dialog: dialog.name, title: dialog.title, opened, visible, error: first.info && first.info.error, entries });
    await shot(dialog.name);
    await evaluate(`(() => { try { ${dialog.close}; } catch (e) { return String(e); } return 'closed'; })()`);
    await sleep(350);
  }

  const fingerprint = (entry) => `${entry.tag}|${entry.cls}`;
  const grouped = new Map();
  for (const dialog of report) {
    for (const entry of dialog.entries) {
      const key = fingerprint(entry);
      const current = grouped.get(key);
      if (!current || entry.size < current.size) grouped.set(key, { ...entry, dialog: dialog.dialog });
    }
  }
  const rows = [...grouped.values()].sort((a, b) => a.size - b.size);
  const offenders = rows.filter((row) => row.size < MIN_TEXT);
  const fieldLabels = rows.filter((row) => row.size >= MIN_TEXT && row.size < MIN_FIELD && /^(label|span)$/.test(row.tag));

  writeFileSync(join(outDir, 'font-audit.json'), JSON.stringify({
    generatedAt: new Date().toISOString(),
    baseUrl,
    minText: MIN_TEXT,
    minField: MIN_FIELD,
    dialogs: report.map((dialog) => ({
      dialog: dialog.dialog,
      title: dialog.title,
      opened: dialog.opened,
      visible: dialog.visible,
      error: dialog.error,
      count: dialog.entries.length,
      min: dialog.entries.reduce((min, entry) => Math.min(min, entry.size), Infinity),
    })),
    rows,
    problems,
  }, null, 2));

  console.log('окно                                | видно | текстов | минимум');
  console.log('─'.repeat(78));
  for (const dialog of report) {
    const min = dialog.entries.reduce((value, entry) => Math.min(value, entry.size), Infinity);
    console.log(`${dialog.dialog.padEnd(35)} | ${String(dialog.visible).padEnd(5)} | ${String(dialog.entries.length).padStart(7)} | ${Number.isFinite(min) ? min + ' px' : '—'}`);
  }
  console.log('─'.repeat(78));
  console.log(`уникальных пар (тег, класс): ${rows.length}, мельче ${MIN_TEXT} px: ${offenders.length}`);
  for (const row of offenders) {
    console.log(`${String(row.size).padStart(5)} px  ${row.dialog}  ${row.label}  «${row.text}»`);
  }
  if (fieldLabels.length) {
    console.log(`подписи/span в диапазоне ${MIN_TEXT}–${MIN_FIELD - 1} px: ${fieldLabels.length}`);
    for (const row of fieldLabels) console.log(`${String(row.size).padStart(5)} px  ${row.dialog}  ${row.label}  «${row.text}»`);
  }
  if (problems.length) {
    console.log('ошибки в консоли:');
    for (const problem of problems.slice(0, 8)) console.log('  ' + problem);
  }
  console.log(`font-audit.json и скриншоты: ${outDir}`);
  cleanup();
  process.exit(offenders.length || problems.length ? 1 : 0);
}

main().catch((error) => { console.error(error); process.exit(1); });
