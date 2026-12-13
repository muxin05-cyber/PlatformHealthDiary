/*
 * v228 — визуальная проверка: «Мои опросы» и кабинет аналитика в светлой теме
 * (глубокий шалфей) и в тёмной (лесной вечер).
 * Запуск: node check-v228.mjs
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';

const ROOT = path.resolve('HealthDiary_Constructor');
const OUT = decodeURIComponent(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')));
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PORT = 8792;
const CDP = 9367;

const MIME = {
  '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8', '.svg': 'image/svg+xml',
  '.png': 'image/png', '.webp': 'image/webp', '.jpg': 'image/jpeg', '.json': 'application/json'
};
const server = http.createServer((req, res) => {
  const url = decodeURIComponent((req.url || '/').split('?')[0]);
  const file = path.join(ROOT, url === '/' ? 'index.html' : url);
  if (!file.startsWith(ROOT) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) { res.writeHead(404); res.end('not found'); return; }
  res.writeHead(200, { 'content-type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});
await new Promise(r => server.listen(PORT, '127.0.0.1', r));

const sleep = ms => new Promise(r => setTimeout(r, ms));
const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--force-device-scale-factor=1',
  '--remote-debugging-port=' + CDP,
  '--user-data-dir=' + path.join(process.env.TEMP || '.', 'hd-v228-chrome'),
  '--window-size=1440,940', 'about:blank'
], { stdio: 'ignore' });

let seq = 0, ws;
const pending = new Map();
function rpc(method, params = {}) {
  const id = ++seq;
  return new Promise((resolve, reject) => { pending.set(id, { resolve, reject }); ws.send(JSON.stringify({ id, method, params })); });
}
async function connect() {
  let list;
  for (let i = 0; i < 150; i++) {
    try { list = await (await fetch('http://127.0.0.1:' + CDP + '/json/list')).json(); if (list.some(t => t.type === 'page')) break; } catch {}
    await sleep(200);
  }
  if (!list) throw new Error('Chrome не поднялся');
  const page = list.find(t => t.type === 'page');
  ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.addEventListener('open', res, { once: true }); ws.addEventListener('error', rej, { once: true }); });
  ws.addEventListener('message', e => {
    const m = JSON.parse(e.data);
    if (m.id && pending.has(m.id)) { const p = pending.get(m.id); pending.delete(m.id); m.error ? p.reject(new Error(JSON.stringify(m.error))) : p.resolve(m.result); }
  });
  await rpc('Page.enable');
  await rpc('Runtime.enable');
}
async function evaluate(expression) {
  const r = await rpc('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
  if (r.exceptionDetails) throw new Error('eval: ' + JSON.stringify(r.exceptionDetails).slice(0, 600));
  return r.result.value;
}
async function waitFor(expr, label, timeout = 20000) {
  const t0 = Date.now();
  while (Date.now() - t0 < timeout) { try { if (await evaluate(expr)) return; } catch {} await sleep(150); }
  throw new Error('таймаут: ' + label);
}
async function shot(name) {
  const s = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name), Buffer.from(s.data, 'base64'));
}

await connect();
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await rpc('Page.navigate', { url: 'http://127.0.0.1:' + PORT + '/index.html' });
await waitFor(`document.readyState === 'complete'`, 'index');
await evaluate(`(() => {
  sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({ role:'creator', email:'demo@healthdiary.ru', name:'Демо Архитектор', loginAt:new Date().toISOString() }));
  sessionStorage.setItem('healthdiary_role','creator');
  const mk = (id, title, category, description, type, status, q, s) => ({
    id, status, updatedAt: '4 ноября 2026, 12:20',
    meta: { title, category, description, type },
    sections: Array.from({ length: s }, (_, i) => ({ id: 'sec' + id + i, title: 'Раздел ' + (i + 1) })),
    questions: Array.from({ length: q }, (_, i) => ({ id: 'q' + id + i, text: 'Вопрос ' + (i + 1), type: 'scale' }))
  });
  localStorage.setItem('healthdiary_surveys_v3', JSON.stringify([
    mk('s1','Дневник головной боли','Неврология','Ежедневная оценка частоты и интенсивности приступов головной боли.','Ежедневный','active',12,4),
    mk('s2','Шкала воспринимаемого стресса PSS-10','Психотерапия','Скрининг уровня стресса за последний месяц, 10 пунктов.','Ежемесячный','active',10,2),
    mk('s3','Контроль бронхиальной астмы ACT','Пульмонология','Тест контроля симптомов астмы: пять вопросов, итоговый балл.','Еженедельный','draft',5,1)
  ]));
  return true;
})()`);

async function openPage(file, readyExpr, role) {
  if (role) {
    await evaluate(`(() => {
      sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({ role:'${role}', email:'demo@healthdiary.ru', name:'Демо Врач', loginAt:new Date().toISOString() }));
      sessionStorage.setItem('healthdiary_role','${role}');
      return true;
    })()`);
  }
  await rpc('Page.navigate', { url: 'http://127.0.0.1:' + PORT + '/' + file });
  await waitFor(readyExpr, file);
  await sleep(1500);
}
async function theme(mode) {
  await evaluate(`(() => { document.documentElement.setAttribute('data-hd-theme','${mode}'); return true; })()`);
  await sleep(600);
}

/* «Мои опросы» */
await openPage('dashboard.html', `typeof selectRole === 'function'`);
await evaluate(`selectRole('creator')`);
await waitFor(`document.getElementById('dashboardScreen')?.classList.contains('active')`, 'dashboard');
await sleep(1200);
await theme('light');
await shot('v228-dashboard-light.png');
await theme('dark');
await shot('v228-dashboard-dark.png');

/* Кабинет аналитика */
await theme('light');
await openPage('analytics.html', `document.readyState === 'complete' && !!document.getElementById('analyticsScreen')`, 'analytics');
await sleep(1500);
const info = await evaluate(`(() => {
  const s = document.getElementById('analyticsScreen');
  const cs = s ? getComputedStyle(s) : null;
  return {
    shell: !!s, active: s?.classList.contains('active'),
    bg: cs?.backgroundImage?.slice(0, 240),
    header: document.querySelector('.hd-cab-header') ? getComputedStyle(document.querySelector('.hd-cab-header')).backgroundColor : null,
    text: document.getElementById('hdCabinetTitle')?.textContent || document.querySelector('.hd-cab-h1')?.textContent
  };
})()`);
console.log(JSON.stringify(info, null, 2));
await shot('v228-analytics-light.png');
await theme('dark');
await shot('v228-analytics-dark.png');

/* 390 px */
await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
await sleep(600);
await theme('light');
await shot('v228-analytics-light-390.png');
await theme('dark');
await shot('v228-analytics-dark-390.png');

/* «Мои опросы» на 390 */
await theme('light');
await openPage('dashboard.html', `typeof selectRole === 'function'`, 'creator');
await evaluate(`selectRole('creator')`);
await waitFor(`document.getElementById('dashboardScreen')?.classList.contains('active')`, 'dashboard 390');
await sleep(900);
await shot('v228-dashboard-light-390.png');
await theme('dark');
await shot('v228-dashboard-dark-390.png');

chrome.kill();
server.close();
console.log('готово');
