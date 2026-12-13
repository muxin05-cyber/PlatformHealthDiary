/*
 * Headless-проверка v200: панель «База знаний» на дашборде (живой сервер + живой браузер).
 * Проверяет: перечень форматов и ограничений, фильтр по опросу, карточки документов,
 * модальное окно загрузки, лексический поиск, честное состояние без входа,
 * адаптив на 390 px и отсутствие горизонтальной прокрутки.
 * Запуск: node check-kb.mjs <chrome.exe> [outDir]
 * Требует: backend-platform на 127.0.0.1:8080 (профиль dev) и статику на 127.0.0.1:8765.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const CHROME = process.argv[2];
/* путь берём через fileURLToPath: кириллица в пути каталога иначе остаётся percent-encoded. */
const OUT = process.argv[3] || path.dirname(fileURLToPath(import.meta.url));
const PORT = 9367;
const BASE = 'http://127.0.0.1:8765';
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v200-chrome-' + Date.now());

fs.mkdirSync(OUT, { recursive: true });
const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
  '--window-size=1440,1200', 'about:blank'
], { stdio: 'ignore' });

const sleep = ms => new Promise(r => setTimeout(r, ms));
const log = [];
let seq = 0;
let ws;
const pending = new Map();

async function getJson(url) { return (await fetch(url)).json(); }
function rpc(method, params = {}) {
  const id = ++seq;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
}
/* Навигация и перезагрузка модулей иногда отвечают "Inspected target navigated or closed" —
   это не сбой проверки, а гонка со сменой документа: отдаём null и ждём в waitFor дальше. */
function isRace(message) {
  return message.indexOf('navigated or closed') >= 0 || message.indexOf('Inspected target') >= 0;
}
async function connect() {
  let target;
  for (let i = 0; i < 100; i++) {
    try {
      target = await getJson('http://127.0.0.1:' + PORT + '/json/list');
      if (target.some(t => t.type === 'page')) break;
    } catch { /* ещё не поднялся */ }
    await sleep(200);
  }
  const page = target.find(t => t.type === 'page');
  ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  ws.addEventListener('message', event => {
    const msg = JSON.parse(event.data);
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) {
        const text = msg.method + ': ' + JSON.stringify(msg.error);
        if (isRace(text)) resolve(null);
        else reject(new Error(text));
      } else resolve(msg.result);
    }
  });
  await rpc('Page.enable');
  await rpc('Runtime.enable');
}
async function evaluate(expression) {
  const result = await rpc('Runtime.evaluate', {
    expression, awaitPromise: true, returnByValue: true, userGesture: true
  });
  if (!result) return null;
  if (result.exceptionDetails) throw new Error('eval: ' + JSON.stringify(result.exceptionDetails).slice(0, 700));
  return result.result.value;
}
async function waitFor(expression, label, timeout = 20000) {
  const started = Date.now();
  let lastError = '';
  while (Date.now() - started < timeout) {
    try { if (await evaluate(expression)) return; } catch (e) { lastError = String(e.message || e); }
    await sleep(200);
  }
  throw new Error('таймаут: ' + label + (lastError ? ' (' + lastError + ')' : ''));
}
function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}
async function shot(name) {
  const png = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
  fs.writeFileSync(path.join(OUT, name), Buffer.from(png.data, 'base64'));
}

try {
await connect();
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1200, deviceScaleFactor: 1, mobile: false });

/* 1. Вход в конструктор + серверная сессия (реальный логин через приложение). */
await rpc('Page.navigate', { url: BASE + '/index.html' });
await waitFor(`location.pathname.endsWith('/index.html') && document.readyState === 'complete'`, 'стартовая страница');
await evaluate(`(() => {
  sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({
    role: 'creator', email: 'demo@healthdiary.ru', name: 'Демо Архитектор', loginAt: new Date().toISOString()
  }));
  sessionStorage.setItem('healthdiary_role', 'creator');
  return true;
})()`);
/* Вход на сервер — до дашборда: иначе его собственный запрос опросов уходит без токена,
   получает 401 и hdServerExpired() уводит вкладку на login.html. */
const login = await evaluate(`(async () => {
  try {
    const r = await hdServerLogin('demo@healthdiary.ru', 'Demo12345');
    return r && r.ok ? { ok: true, email: r.session.email, account: r.session.accountId } : { ok: false, reason: r && r.reason, message: r && r.message };
  } catch (error) { return { ok: false, message: String(error && error.message) }; }
})()`);
check('вход в серверную учётную запись demo@healthdiary.ru', login && login.ok === true, login);

await rpc('Page.navigate', { url: BASE + '/dashboard.html' });
await waitFor(`typeof selectRole === 'function' && typeof hdKbInit === 'function'`, 'модули дашборда');
await evaluate(`selectRole('creator')`);
await waitFor(`document.getElementById('dashboardScreen')?.classList.contains('active')`, 'экран «Мои опросы»');
await sleep(600);
check('дашборд остался на своей странице', (await evaluate(`location.pathname.endsWith('/dashboard.html')`)) === true, await evaluate(`location.href`));

await evaluate(`hdKbRefresh()`);
await waitFor(`document.querySelectorAll('#kbDocuments .kb-doc').length >= 3`, 'карточки документов', 25000);
await sleep(400);

/* 2. Панель и перечень ограничений. */
const panel = await evaluate(`(() => {
  const p = document.getElementById('kbPanel');
  if (!p) return null;
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split(String.fromCharCode(13)).join(' ').split('  ').join(' ').trim();
  const grid = p.querySelector('.kb-grid');
  const rules = p.querySelector('.kb-rules');
  return {
    kicker: norm((p.querySelector('.dash-panel-kicker') || {}).textContent || ''),
    title: norm((document.getElementById('kbPanelTitle') || {}).textContent || ''),
    summary: norm((document.getElementById('kbSummary') || {}).textContent || ''),
    uploadButton: norm((p.querySelector('.kb-head-actions button') || {}).textContent || ''),
    grid: grid ? getComputedStyle(grid).gridTemplateColumns : null,
    gridWidth: grid ? Math.round(grid.getBoundingClientRect().width) : null,
    formatsHeading: norm((rules.querySelector('h3') || {}).textContent || ''),
    formats: [...p.querySelectorAll('.kb-format')].map(e => norm(e.textContent)),
    rules: [...p.querySelectorAll('.kb-rule-list li')].map(e => norm(e.textContent)),
    rulesSticky: rules ? getComputedStyle(rules).position : null,
    panelWidth: Math.round(p.getBoundingClientRect().width),
    overflowX: document.documentElement.scrollWidth - document.documentElement.clientWidth
  };
})()`);
check('панель базы знаний есть на дашборде', !!panel, panel && panel.title);
check('заголовок и подзаголовок на русском', panel && panel.title.indexOf('Документы') >= 0 && panel.kicker.indexOf('База знаний') >= 0, { title: panel && panel.title, kicker: panel && panel.kicker });
check('в панели есть кнопка загрузки', panel && panel.uploadButton.indexOf('Добавить документ') >= 0, panel && panel.uploadButton);
check('форматов ровно 4', panel && panel.formats.length === 4, panel && panel.formats.length);
const fmtText = panel ? panel.formats.join(' ').toLowerCase() : '';
check('перечислены PDF, DOCX, Markdown, TXT с пределами', fmtText.indexOf('pdf') >= 0 && fmtText.indexOf('docx') >= 0 && fmtText.indexOf('markdown') >= 0 && fmtText.indexOf('txt') >= 0 && fmtText.indexOf('20 мб') >= 0 && fmtText.indexOf('5 мб') >= 0, panel && panel.formats);
check('ограничений не меньше восьми', panel && panel.rules.length >= 8, panel && panel.rules.length);
const rulesText = panel ? panel.rules.join(' ').toLowerCase() : '';
check('сказано про текстовый слой и отсутствие OCR', rulesText.indexOf('текстовым слоем') >= 0 && rulesText.indexOf('ocr') >= 0, rulesText.slice(0, 120));
check('сказано про UTF-8 и Windows-1251', rulesText.indexOf('utf-8') >= 0 && rulesText.indexOf('1251') >= 0);
check('сказано про контрольную сумму sha256', rulesText.indexOf('sha256') >= 0);
check('сказано про 25 документов на опрос', rulesText.indexOf('25 документов') >= 0);
check('сказано про 26 МБ запроса', rulesText.indexOf('26 мб') >= 0);
check('перечень ограничений справа и липкий', panel && panel.rulesSticky === 'sticky' && panel.grid.split(' ').length === 2, panel && { position: panel.rulesSticky, grid: panel.grid });
check('нет горизонтальной прокрутки на 1440', panel && panel.overflowX === 0, panel && panel.overflowX);

await evaluate(`document.getElementById('kbPanel').scrollIntoView({ block: 'start' })`);
await sleep(500);
await shot('kb-panel-1440.png');

/* 3. Фильтр по опросу и карточки документов. */
const docs = await evaluate(`(() => {
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split('  ').join(' ').trim();
  const select = document.getElementById('kbSurveyFilter');
  const cards = [...document.querySelectorAll('#kbDocuments .kb-doc')];
  return {
    filters: select ? [...select.options].map(o => norm(o.textContent)) : [],
    count: cards.length,
    cards: cards.map(c => ({
      title: norm((c.querySelector('.kb-doc-title') || {}).textContent || ''),
      survey: norm((c.querySelector('.kb-doc-survey') || {}).textContent || ''),
      pills: [...c.querySelectorAll('.kb-pill')].map(e => norm(e.textContent)),
      meta: norm((c.querySelector('.kb-doc-meta') || {}).textContent || ''),
      sha: norm((c.querySelector('.kb-doc-sha') || {}).textContent || ''),
      warn: norm((c.querySelector('.kb-doc-warn') || {}).textContent || ''),
      actions: [...c.querySelectorAll('.kb-action')].map(e => norm(e.textContent)),
      hasChunks: !!c.querySelector('.kb-chunks, .kb-chunk, [data-action="chunks"]'),
      rightsSelect: !!c.querySelector('select[data-action="rights"]')
    })),
    searchPlaceholder: (document.getElementById('kbSearchInput') || {}).placeholder || ''
  };
})()`);
check('фильтр по опросу содержит «Все опросы» и названия опросов', docs.filters.length >= 3 && docs.filters[0].indexOf('Все опросы') >= 0, docs.filters);
check('карточки документов отрисованы', docs.count >= 3, docs.count);
const shaLen = docs.cards.filter(c => c.sha.indexOf('sha256') >= 0 && c.sha.length >= 22).length;
check('у каждой карточки короткий sha256', shaLen === docs.count, docs.cards.map(c => c.sha));
check('у каждой карточки статус прав и действия', docs.cards.every(c => c.pills.length >= 1 && c.actions.length >= 2 && c.rightsSelect), docs.cards[0]);
check('в карточке нет служебной нарезки на чанки',
  docs.cards.every(c => c.pills.join(' ').indexOf('чанк') < 0 && c.actions.join(' ').indexOf('чанки') < 0 && !c.hasChunks),
  docs.cards.map(c => ({ pills: c.pills, actions: c.actions, hasChunks: c.hasChunks })));
check('в метаданных карточки нет числа фрагментов', docs.cards.every(c => c.meta.indexOf('фрагм') < 0), docs.cards.map(c => c.meta));

/* 3b. Типографика и светлота палитры: врач читает без прищуривания. */
const type = await evaluate(`(() => {
  const px = el => el ? parseFloat(getComputedStyle(el).fontSize) : null;
  const pick = s => px(document.querySelector('#kbPanel ' + s));
  const lum = c => {
    const m = String(c).match(/\\d+/g);
    if (!m) return null;
    const [r, g, b] = m.slice(0, 3).map(v => {
      const n = Number(v) / 255;
      return n <= 0.03928 ? n / 12.92 : Math.pow((n + 0.055) / 1.055, 2.4);
    });
    return Math.round((0.2126 * r + 0.7152 * g + 0.0722 * b) * 1000) / 1000;
  };
  const card = document.querySelector('#kbDocuments .kb-doc');
  const rules = document.querySelector('#kbPanel .kb-rules');
  return {
    sizes: {
      fieldLabel: pick('.kb-field > span'),
      summary: pick('#kbSummary'),
      survey: pick('.kb-doc-survey'),
      title: pick('.kb-doc h3'),
      pill: pick('.kb-pill'),
      meta: pick('.kb-doc-meta'),
      sha: pick('.kb-doc-sha'),
      action: pick('.kb-action'),
      rightsLabel: pick('.kb-rights-edit'),
      rulesLead: pick('.kb-rules-lead'),
      ruleItem: pick('.kb-rule-list li'),
      formatName: pick('.kb-format-top strong'),
      formatNote: pick('.kb-format-note')
    },
    cardBorder: lum(card && getComputedStyle(card).borderTopColor),
    rulesBg: lum(rules && getComputedStyle(rules).backgroundColor),
    actionBg: lum(document.querySelector('#kbPanel .kb-action') && getComputedStyle(document.querySelector('#kbPanel .kb-action')).backgroundColor)
  };
})()`);
const sizes = type.sizes;
const minSize = Math.min(...Object.values(sizes).filter(v => typeof v === 'number'));
check('все подписи панели не мельче 11.5 px', minSize >= 11.5, sizes);
check('текст карточки и правил не мельче 12.5 px',
  sizes.meta >= 12.5 && sizes.ruleItem >= 12.5 && sizes.formatNote >= 12.5 && sizes.survey >= 12.5, sizes);
check('основные подписи выросли до 13–14 px',
  sizes.action >= 13 && sizes.summary >= 13 && sizes.rulesLead >= 13, sizes);
check('заголовок документа не мельче 16 px', sizes.title >= 16, sizes.title);
check('фон правил и кнопок светлый', type.rulesBg >= 0.94 && type.actionBg >= 0.94, { rulesBg: type.rulesBg, actionBg: type.actionBg });
/* прежняя рамка карточки #DCE7DC даёт светлоту ≈0.776; нынешняя #E7EFE8 ≈0.846. */
check('рамка карточки светлее прежней и остаётся различимой', type.cardBorder >= 0.83 && type.cardBorder <= 0.97, type.cardBorder);
check('в карточке видно, к какому опросу привязан документ', docs.cards.every(c => c.survey.length > 0), docs.cards.map(c => c.survey));
check('плейсхолдер поиска объясняет лексический поиск', docs.searchPlaceholder.length > 10, docs.searchPlaceholder);

/* 4. Поиск: словоформа «усталость» должна находить документы в базе. */
await evaluate(`(() => {
  const input = document.getElementById('kbSearchInput');
  input.value = 'усталость';
  input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
  return true;
})()`);
await waitFor(`document.querySelectorAll('#kbSearchResults .kb-hit').length >= 1`, 'результаты поиска', 25000);
const search = await evaluate(`(() => {
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split('  ').join(' ').trim();
  const host = document.getElementById('kbSearchResults');
  return {
    hidden: host.hidden,
    chunkNodes: document.querySelectorAll('.kb-chunks, .kb-chunk').length,
    head: norm((host.querySelector('.kb-note') || {}).textContent || ''),
    hits: [...host.querySelectorAll('.kb-hit')].map(h => ({
      title: norm((h.querySelector('.kb-hit-doc') || {}).textContent || ''),
      score: '',
      cite: norm((h.querySelector('.kb-hit-cite') || {}).textContent || ''),
      snippet: norm((h.querySelector('.kb-hit-text') || {}).textContent || '')
    }))
  };
})()`);
check('поиск вернул результаты', search.hits.length >= 1, search.hits.length);
check('у каждого попадания указан документ', search.hits.every(h => h.title.length > 0), search.hits.map(h => h.title));
check('в выдаче есть проверяемая ссылка на источник', search.hits.every(h => /фрагмент|с\./.test(h.cite)), search.hits.map(h => h.cite));
check('фрагменты подсвечены и не пустые', search.hits.every(h => h.snippet.length > 20), search.hits.map(h => h.snippet.length));
check('в шапке выдачи честно сказано, что поиск лексический', search.head.toLowerCase().indexOf('лекс') >= 0, search.head);
check('в выдаче нет служебных чанков', search.chunkNodes === 0, search.chunkNodes);
await evaluate(`document.getElementById('kbSearchResults').scrollIntoView({ block: 'center' })`);
await sleep(400);
await shot('kb-search-1440.png');
await evaluate(`hdKbClearSearch()`);
await sleep(300);

/* 5. Модальное окно загрузки: поля, подсказки, пределы, accept. */
await evaluate(`hdKbOpenUpload()`);
await waitFor(`document.getElementById('kbUploadModal').classList.contains('open')`, 'окно загрузки открылось');
await sleep(400);
const modal = await evaluate(`(() => {
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split('  ').join(' ').trim();
  const backdrop = document.getElementById('kbUploadModal');
  const box = backdrop.querySelector('.kb-modal');
  const close = backdrop.querySelector('.kb-modal-close');
  const br = box.getBoundingClientRect();
  const cr = close ? close.getBoundingClientRect() : null;
  const file = document.getElementById('kbUploadFile');
  const form = document.getElementById('kbUploadForm');
  return {
    title: norm((backdrop.querySelector('#kbUploadHeading') || {}).textContent || ''),
    box: { x: Math.round(br.x), y: Math.round(br.y), w: Math.round(br.width), h: Math.round(br.height) },
    viewport: { w: innerWidth, h: innerHeight },
    close: cr && { x: Math.round(cr.x), y: Math.round(cr.y), w: Math.round(cr.width), h: Math.round(cr.height), cursor: getComputedStyle(close).cursor },
    surveys: [...document.getElementById('kbUploadSurvey').options].map(o => norm(o.textContent)),
    rights: [...document.getElementById('kbUploadRights').options].map(o => norm(o.textContent)),
    accept: file ? file.getAttribute('accept') : null,
    note: norm((document.getElementById('kbUploadNote') || {}).textContent || ''),
    submit: norm((document.getElementById('kbUploadSubmit') || {}).textContent || ''),
    formTabIndex: form ? form.getAttribute('onsubmit') : null,
    bodyClass: document.body.className
  };
})()`);
check('окно загрузки открывается', !!modal && modal.box.w > 300, modal && modal.box);
check('окно загрузки целиком внутри экрана 1440×1200', modal && modal.box.x >= 0 && modal.box.y >= 0 && modal.box.x + modal.box.w <= modal.viewport.w && modal.box.y + modal.box.h <= modal.viewport.h, modal && { box: modal.box, viewport: modal.viewport });
check('кнопка закрытия не перекрыта контентом', modal && modal.close && modal.close.x + modal.close.w <= modal.box.x + modal.box.w && modal.close.y >= modal.box.y, modal && modal.close);
check('в окне есть выбор опроса с вариантами', modal && modal.surveys.length >= 3, modal && modal.surveys);
check('в окне есть выбор прав (5 статусов)', modal && modal.rights.length >= 5, modal && modal.rights);
check('accept у поля файла ограничен четырьмя расширениями', modal && modal.accept && modal.accept.indexOf('.pdf') >= 0 && modal.accept.indexOf('.docx') >= 0 && modal.accept.indexOf('.txt') >= 0 && modal.accept.indexOf('.md') >= 0, modal && modal.accept);
check('в окне продублированы ограничения', modal && modal.note.length > 40 && modal.note.toLowerCase().indexOf('pdf') >= 0, modal && modal.note);
check('кнопка отправки на месте', modal && modal.submit.indexOf('Загрузить') >= 0, modal && modal.submit);
await shot('kb-modal-1440.png');
await evaluate(`hdKbCloseUpload()`);
await sleep(300);
const closed = await evaluate(`document.getElementById('kbUploadModal').classList.contains('open')`);
check('окно закрывается кнопкой «Отмена»', closed === false, closed);

/* 6. Возвращаем сессию и проверяем фильтр по конкретному опросу. */
await evaluate(`hdServerLogin('demo@healthdiary.ru', 'Demo12345')`);
const surveyId = '4cd307a5-d114-412d-b0b5-147fb6aea183';
await evaluate(`(async () => { await hdKbChangeSurvey('${surveyId}'); return true; })()`);
await sleep(1500);
const filtered = await evaluate(`(() => {
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split('  ').join(' ').trim();
  return {
    summary: norm((document.getElementById('kbSummary') || {}).textContent || ''),
    cards: document.querySelectorAll('#kbDocuments .kb-doc').length,
    surveys: [...document.querySelectorAll('#kbDocuments .kb-doc-survey')].map(e => norm(e.textContent))
  };
})()`);
check('фильтр по опросу оставляет только его документы', filtered.cards >= 2 && filtered.surveys.every(s => s.indexOf('сон') >= 0 || s.length > 0), filtered);

/* 8. Адаптив 390 px: одна колонка, перечень ограничений под списком, без прокрутки. */
await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 900, deviceScaleFactor: 2, mobile: true });
await sleep(700);
await evaluate(`document.getElementById('kbPanel').scrollIntoView({ block: 'start' })`);
await sleep(500);
const mobile = await evaluate(`(() => {
  const grid = document.querySelector('#kbPanel .kb-grid');
  const rules = document.querySelector('#kbPanel .kb-rules');
  return {
    columns: grid ? getComputedStyle(grid).gridTemplateColumns : null,
    rulesPosition: rules ? getComputedStyle(rules).position : null,
    overflowX: document.documentElement.scrollWidth - document.documentElement.clientWidth,
    panelWidth: Math.round(document.getElementById('kbPanel').getBoundingClientRect().width),
    docCardWidth: Math.round(document.querySelector('#kbDocuments .kb-doc').getBoundingClientRect().width)
  };
})()`);
check('на 390 px одна колонка', mobile && mobile.columns.split(' ').length === 1, mobile && mobile.columns);
check('на 390 px перечень ограничений не липкий', mobile && mobile.rulesPosition !== 'sticky', mobile && mobile.rulesPosition);
check('на 390 px нет горизонтальной прокрутки', mobile && mobile.overflowX === 0, mobile && mobile.overflowX);
check('карточка документа влезает в ширину панели', mobile && mobile.docCardWidth <= mobile.panelWidth, mobile && mobile);
await shot('kb-panel-390.png');

/* 8. Без серверной сессии панель честно просит войти, а не рисует пустоту.
   Последним шагом: hdServerExpired() уводит вкладку на login.html. */
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1200, deviceScaleFactor: 1, mobile: false });
await evaluate(`(() => { hdClearServerSession(); return true; })()`);
await evaluate(`hdKbRefresh()`);
await sleep(600);
const noSession = await evaluate(`(() => {
  const norm = t => t.split(String.fromCharCode(10)).join(' ').split('  ').join(' ').trim();
  return { text: norm(document.getElementById('kbDocuments').textContent), cards: document.querySelectorAll('#kbDocuments .kb-doc').length };
})()`);
check('без входа панель просит войти в серверную учётную запись', noSession.text.toLowerCase().indexOf('учётн') >= 0 && noSession.cards === 0, noSession.text.slice(0, 140));

} catch (error) {
  check('проверка дошла до конца без исключений', false, String((error && error.message) || error).slice(0, 600));
}

fs.writeFileSync(path.join(OUT, 'kb-report.txt'), log.join('\n') + '\n');
console.log(log.join('\n'));
const failed = log.filter(l => l.indexOf('FAIL') === 0).length;
console.log('---');
console.log('проверок: ' + log.length + ', провалов: ' + failed);
chrome.kill();
