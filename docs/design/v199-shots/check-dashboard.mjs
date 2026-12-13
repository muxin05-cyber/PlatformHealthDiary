/*
 * Headless-проверка v199: «Мои опросы» — фон светлее и «солнечнее», из меню убрана «Главная».
 * Запуск: node check-dashboard.mjs <chrome.exe> <outDir>
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9365;
const BASE = 'http://127.0.0.1:8765';
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v199-chrome');

fs.mkdirSync(OUT, { recursive: true });
const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
  '--window-size=1440,1100', 'about:blank'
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
      if (msg.error) reject(new Error(msg.method + ': ' + JSON.stringify(msg.error)));
      else resolve(msg.result);
    }
  });
  await rpc('Page.enable');
  await rpc('Runtime.enable');
}
async function evaluate(expression) {
  const result = await rpc('Runtime.evaluate', {
    expression, awaitPromise: true, returnByValue: true, userGesture: true
  });
  if (result.exceptionDetails) throw new Error('eval: ' + JSON.stringify(result.exceptionDetails).slice(0, 700));
  return result.result.value;
}
async function waitFor(expression, label, timeout = 15000) {
  const started = Date.now();
  while (Date.now() - started < timeout) {
    try { if (await evaluate(expression)) return; } catch { /* reload */ }
    await sleep(150);
  }
  throw new Error('таймаут: ' + label);
}
function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

await connect();
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1100, deviceScaleFactor: 1, mobile: false });
await rpc('Page.navigate', { url: BASE + '/index.html' });
await waitFor(`location.pathname.endsWith('/index.html') && document.readyState === 'complete'`, 'стартовая страница');
await evaluate(`(() => {
  sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({
    role: 'creator', email: 'demo@healthdiary.ru', name: 'Демо Архитектор', loginAt: new Date().toISOString()
  }));
  sessionStorage.setItem('healthdiary_role', 'creator');
  return true;
})()`);
await rpc('Page.navigate', { url: BASE + '/dashboard.html' });
await waitFor(`typeof selectRole === 'function'`, 'загрузка модулей');
await evaluate(`selectRole('creator')`);
await waitFor(`document.getElementById('dashboardScreen')?.classList.contains('active')`, 'экран Мои опрос');
await sleep(1200);

async function metrics(label) {
  return evaluate(`(() => {
    const q = s => document.querySelector(s);
    const screen = q('#dashboardScreen');
    const side = q('.dash-sidebar');
    const panel = q('.survey-section');
    const grid = q('#surveyGrid');
    const cards = [...document.querySelectorAll('#surveyGrid .survey-card')];
    let probe = null;
    let empty = null;
    let emptyDisplay = '';
    if (!cards.length && grid) {
      probe = document.createElement('div');
      probe.className = 'survey-card';
      probe.style.height = '252px';
      grid.appendChild(probe);
      cards.push(probe);
      empty = document.getElementById('emptyDashboard');
      if (empty) { emptyDisplay = empty.style.display; empty.style.display = 'none'; }
    }
    const last = cards[cards.length - 1];
    const panelRect = panel ? panel.getBoundingClientRect() : null;
    const lastRect = last ? last.getBoundingClientRect() : null;
    const cs = e => e ? getComputedStyle(e) : null;
    const info = {
      label: ${JSON.stringify(label)},
      viewport: { w: innerWidth, h: innerHeight },
      horizontalOverflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      screen: cs(screen) && { display: cs(screen).display, columns: cs(screen).gridTemplateColumns, background: cs(screen).backgroundImage, height: screen.getBoundingClientRect().height },
      sidebar: side && { x: side.getBoundingClientRect().x, width: side.getBoundingClientRect().width, height: side.getBoundingClientRect().height, background: cs(side).backgroundImage },
      header: q('.dash-header') && { width: q('.dash-header').getBoundingClientRect().width },
      body: q('.dash-body') && { width: q('.dash-body').getBoundingClientRect().width, padding: cs(q('.dash-body')).padding },
      createButton: q('.dash-create') && { w: q('.dash-create').getBoundingClientRect().width, h: q('.dash-create').getBoundingClientRect().height, font: cs(q('.dash-create')).fontSize, color: cs(q('.dash-create')).color, bg: cs(q('.dash-create')).backgroundImage },
      roleButton: q('.dash-role-switch') && { font: cs(q('.dash-role-switch')).fontSize },
      panel: panelRect && { x: panelRect.x, width: panelRect.width, bottom: panelRect.bottom, paddingBottom: cs(panel).paddingBottom, bg: cs(panel).backgroundColor },
      grid: grid && { columns: cs(grid).gridTemplateColumns, marginBottom: cs(grid).marginBottom, cards: cards.length, cardHeight: cards[0] && cards[0].getBoundingClientRect().height },
      gapCardToPanel: (panelRect && lastRect) ? Math.round(panelRect.bottom - lastRect.bottom) : null,
      kickerColor: q('.dash-kicker') && cs(q('.dash-kicker')).color,
      h1: q('.dash-heading h1') && { font: cs(q('.dash-heading h1')).fontSize, color: cs(q('.dash-heading h1')).color },
      summaryFont: q('#surveySummary') && cs(q('#surveySummary')).fontSize,
      nav: [...document.querySelectorAll('.dash-nav-item')].map(a => a.textContent.trim()),
      statsColumns: q('.stats-grid') && cs(q('.stats-grid')).gridTemplateColumns
    };
    if (probe) probe.remove();
    if (empty) empty.style.display = emptyDisplay;
    return info;
  })()`);
}

const desk = await metrics('desktop');
log.push('desktop: ' + JSON.stringify(desk, null, 2));
check('desktop: сетка 248px + контент', desk.screen?.display === 'grid' && /248px/.test(desk.screen?.columns || ''), desk.screen?.columns);
check('desktop: тёмно-зелёный фон', /rgb\(30, 53, 41\)|linear-gradient/.test(desk.screen?.background || ''), desk.screen?.background?.slice(0, 80));
check('desktop: сайдбар 248px', Math.round(desk.sidebar?.width || 0) === 248, desk.sidebar?.width);
check('desktop: нет горизонтального скролла', desk.horizontalOverflow <= 0, desk.horizontalOverflow);
check('desktop: зазор карточки до границы панели ≥ 18px', (desk.gapCardToPanel ?? 0) >= 18, desk.gapCardToPanel);
check('desktop: в меню нет «Главной»',
  (desk.nav || []).length === 3 && !desk.nav.some(t => /Главная/i.test(t)),
  desk.nav);
check('desktop: первым идёт «Мои опросы»', /^Мои опросы/.test((desk.nav || [])[0] || ''), desk.nav?.[0]);
check('desktop: карточки 3 колонки', /repeat\(3|px .*px .*px/.test(desk.grid?.columns || '') || (desk.grid?.columns || '').split(' ').length === 3, desk.grid?.columns);

// 1024
await rpc('Emulation.setDeviceMetricsOverride', { width: 1024, height: 900, deviceScaleFactor: 1, mobile: false });
await sleep(500);
const tab = await metrics('1024');
log.push('1024: ' + JSON.stringify(tab, null, 2));
check('1024: нет горизонтального скролла', tab.horizontalOverflow <= 0, tab.horizontalOverflow);
check('1024: карточки 2 колонки', (tab.grid?.columns || '').split(' ').length === 2, tab.grid?.columns);
check('1024: зазор карточки до границы панели ≥ 18px', (tab.gapCardToPanel ?? 0) >= 18, tab.gapCardToPanel);

// 390
await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 900, deviceScaleFactor: 2, mobile: true });
await sleep(600);
const mobile = await metrics('390');
log.push('390: ' + JSON.stringify(mobile, null, 2));
check('390: одна колонка', mobile.screen?.display === 'grid' && (mobile.screen?.columns || '').split(' ').length === 1, mobile.screen?.columns);
check('390: нет горизонтального скролла', mobile.horizontalOverflow <= 0, mobile.horizontalOverflow);
check('390: сайдбар стал верхней панелью', Math.round(mobile.sidebar?.width || 0) === 390, mobile.sidebar?.width);
check('390: карточки в одну колонку', (mobile.grid?.columns || '').split(' ').length === 1, mobile.grid?.columns);

// скриншоты в двух размерах
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1100, deviceScaleFactor: 1, mobile: false });
await sleep(400);
let shot = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
fs.writeFileSync(path.join(OUT, 'dashboard-1440.png'), Buffer.from(shot.data, 'base64'));
await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 900, deviceScaleFactor: 2, mobile: true });
await sleep(400);
shot = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
fs.writeFileSync(path.join(OUT, 'dashboard-390.png'), Buffer.from(shot.data, 'base64'));

fs.writeFileSync(path.join(OUT, 'dashboard-report.txt'), log.join('\n') + '\n');
console.log(log.join('\n'));
chrome.kill();
