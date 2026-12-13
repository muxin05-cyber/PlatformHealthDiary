/*
 * v226 — пять вариантов зелёного градиентного фона для экрана «Мои опросы»
 * (рабочее пространство архитектора). Снимает реальный dashboard.html в
 * headless Chrome и по очереди подставляет CSS-вариант фона слоем листьев
 * healthdiary-leaves.svg (перекрашенного под каждый вариант).
 *
 * Запуск: node shoot.mjs
 * Результат: ./bg-1.png … ./bg-5.png, ./bg-0-current.png, ./variants.css
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';

const ROOT = path.resolve('HealthDiary_Constructor');
const OUT = decodeURIComponent(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')));
const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PORT = 8791;
const CDP = 9366;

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
  '--user-data-dir=' + path.join(process.env.TEMP || '.', 'hd-v226-chrome'),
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
    try {
      list = await (await fetch('http://127.0.0.1:' + CDP + '/json/list')).json();
      if (list.some(t => t.type === 'page')) break;
    } catch { /* ещё не поднялся */ }
    await sleep(200);
  }
  if (!list) throw new Error('Chrome не поднял отладочный порт ' + CDP);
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
  while (Date.now() - t0 < timeout) { try { if (await evaluate(expr)) return; } catch { /* перезагрузка */ } await sleep(150); }
  throw new Error('таймаут: ' + label);
}
async function shot(name) {
  const s = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name), Buffer.from(s.data, 'base64'));
}

/* ── листья: botanical-ветвь для верхней полосы рабочего пространства ──────── */
const leavesSource = fs.readFileSync(path.join(OUT, 'leaves-band.svg'), 'utf8');
function leavesDataUri(stroke, fill, strokeSoft) {
  const svg = leavesSource
    .replace(/#C7E0CD/g, stroke)
    .replace(/#BCD9C3/g, fill)
    .replace(/#D7EADB/g, strokeSoft);
  return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg).replace(/'/g, '%27');
}

/* ── варианты ──────────────────────────────────────────────────────────────── */
const VARIANTS = [
  {
    id: 1, name: 'Изумрудная дымка', note: 'светлый изумруд, диагональ слева направо',
    leaves: leavesDataUri('#7FB79A', '#8FC1A5', '#B7DCC4'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 90% -8%,rgba(150,214,178,.55),transparent 48%),
    radial-gradient(circle at 0% 100%,rgba(206,238,219,.60),transparent 46%),
    linear-gradient(122deg,#EAF6F0 0%,#CFE9DA 48%,#A6CEBA 100%)!important;`
  },
  {
    id: 2, name: 'Шалфей и солнце', note: 'тёплый шалфей с солнечным бликом справа сверху',
    leaves: leavesDataUri('#9AAE7C', '#A6B98A', '#CBD8B4'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 78% -2%,rgba(242,226,160,.62),transparent 46%),
    radial-gradient(circle at 2% 102%,rgba(186,212,158,.55),transparent 46%),
    linear-gradient(122deg,#F7F8E8 0%,#E1EBCB 46%,#B8CE9C 100%)!important;`
  },
  {
    id: 3, name: 'Мятная прохлада', note: 'холодный мятно-бирюзовый, много воздуха',
    leaves: leavesDataUri('#77A79B', '#84B3A7', '#BCDDD4'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 94% -6%,rgba(168,222,214,.62),transparent 48%),
    radial-gradient(circle at 0% 100%,rgba(206,236,232,.65),transparent 46%),
    linear-gradient(118deg,#E7F5F4 0%,#C9E3DE 46%,#9BC9C0 100%)!important;`
  },
  {
    id: 4, name: 'Глубокий шалфей', note: 'насыщеннее и зеленее нынешнего, но ещё светлый',
    leaves: leavesDataUri('#6E9C74', '#7CA982', '#B4D2B8'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 86% -8%,rgba(158,204,166,.60),transparent 48%),
    radial-gradient(circle at 2% 102%,rgba(140,188,150,.52),transparent 46%),
    linear-gradient(124deg,#D6EAD9 0%,#B4D3B9 46%,#86B48F 100%)!important;`
  },
  {
    id: 5, name: 'Лесной вечер', note: 'тёмно-зелёный ботанический, как стартовый экран платформы',
    leaves: leavesDataUri('#D8EFDE', '#CBE8D3', '#E8F6EC'),
    blend: 'screen',
    dark: true,
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 84% 2%,rgba(146,192,155,.34),transparent 46%),
    radial-gradient(circle at 4% 98%,rgba(226,214,160,.16),transparent 42%),
    linear-gradient(125deg,#1D3A29 0%,#2A4C38 48%,#3A674E 100%)!important;`
  }
];

/* ── подварианты «Глубокого шалфея» (вариант 4) ───────────────────────────── */
const SAGE_VARIANTS = [
  {
    id: 41, name: 'Глубокий шалфей · темнее', note: 'тот же шалфей, но заметно глубже к правому нижнему углу',
    leaves: leavesDataUri('#65936B', '#739E79', '#AACBAE'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 86% -8%,rgba(146,192,158,.58),transparent 48%),
    radial-gradient(circle at 2% 102%,rgba(122,172,134,.50),transparent 46%),
    linear-gradient(124deg,#CFE6D3 0%,#A9CCB0 46%,#74A47F 100%)!important;`
  },
  {
    id: 42, name: 'Глубокий шалфей · прохладнее', note: 'шалфей с бирюзовой примесью, ближе к мяте',
    leaves: leavesDataUri('#5F9186', '#6C9C91', '#A6CBC0'),
    blend: 'multiply',
    leafSize: '1320px auto',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 90% -6%,rgba(150,196,186,.55),transparent 48%),
    radial-gradient(circle at 0% 100%,rgba(126,176,166,.48),transparent 46%),
    linear-gradient(120deg,#D2E7E0 0%,#ADD0C4 46%,#7CAD9F 100%)!important;`
  },
  {
    id: 43, name: 'Глубокий шалфей · теплее', note: 'оливковый оттенок шалфея, тёплый и «травяной»',
    leaves: leavesDataUri('#7C9C5F', '#89A96C', '#BBD3A4'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 78% -2%,rgba(228,222,160,.50),transparent 46%),
    radial-gradient(circle at 2% 102%,rgba(160,196,130,.50),transparent 46%),
    linear-gradient(122deg,#DCEBCB 0%,#BCD5A6 46%,#8FB878 100%)!important;`
  },
  {
    id: 44, name: 'Глубокий шалфей · с бликом', note: 'кремовый верхний левый угол → глубокая зелень справа, больше контраста',
    leaves: leavesDataUri('#6B9A72', '#78A47F', '#B0D0B4'),
    blend: 'multiply',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 84% -6%,rgba(240,228,176,.55),transparent 48%),
    radial-gradient(circle at 6% 104%,rgba(120,170,132,.45),transparent 44%),
    linear-gradient(126deg,#EAF3DE 0%,#B7D5B4 48%,#7CA886 100%)!important;`
  },
  {
    id: 45, name: 'Глубокий шалфей · мох', note: 'плотнее листва (крупнее ветвь) и чуть ровнее тон',
    leaves: leavesDataUri('#5E8E62', '#6C9B70', '#A4C8A6'),
    blend: 'multiply',
    leafSize: '1560px auto',
    css: `background:
    url("__LEAVES__") center top/__LEAFSIZE__ no-repeat,
    radial-gradient(circle at 88% -8%,rgba(140,186,150,.60),transparent 50%),
    radial-gradient(circle at 0% 100%,rgba(110,160,124,.50),transparent 46%),
    linear-gradient(123deg,#CFE6CE 0%,#A5C8A4 48%,#79A87E 100%)!important;`
  }
];

const DARK_TEXT = `
body[data-page="dashboard"] .hd-cab-kicker{color:#A7C7AF!important}
body[data-page="dashboard"] .hd-cab-h1{color:#F0F7F1!important}
body[data-page="dashboard"] .hd-cab-lead{color:#C0D3C4!important}
body[data-page="dashboard"] .hd-cab-ghost{background:rgba(255,255,255,.10)!important;border-color:rgba(198,224,204,.42)!important;color:#EAF4EC!important}
body[data-page="dashboard"] .hd-cab-sidebar{background:linear-gradient(180deg,rgba(24,44,33,.90) 0%,rgba(30,54,40,.86) 58%,rgba(22,41,31,.92) 100%)!important;border-right:1px solid rgba(186,214,192,.20)}
body[data-page="dashboard"] .hd-cab-brand-copy b{color:#EAF4EC!important}
body[data-page="dashboard"] .hd-cab-brand-copy small{color:#9FBCA6!important}
body[data-page="dashboard"] .hd-cab-nav-item{color:#C3D8C7!important}
body[data-page="dashboard"] .hd-cab-nav-item:hover{background:rgba(255,255,255,.10)!important;color:#F1F8F2!important}
body[data-page="dashboard"] .hd-cab-nav-item.active{background:rgba(198,228,203,.18)!important;color:#F3FAF4!important;box-shadow:inset 0 0 0 1px rgba(198,228,203,.26)!important}
body[data-page="dashboard"] .hd-cab-user{background:rgba(255,255,255,.07)!important;border-color:rgba(198,224,204,.28)!important;color:#EAF4EC!important}
body[data-page="dashboard"] .hd-cab-user-copy b{color:#EAF4EC!important}
body[data-page="dashboard"] .hd-cab-user-copy small{color:#9FBCA6!important}
body[data-page="dashboard"] .hd-cab-emblem{background:rgba(255,255,255,.10)!important;border-color:rgba(198,224,204,.32)!important}
body[data-page="dashboard"] .hd-cab-emblem svg{stroke:#E8F6EC!important;fill:none}
`;

const HEADER_LIGHT = `body[data-page="dashboard"] .hd-cab-header{
  background:transparent!important;
  backdrop-filter:none!important;
  border-bottom-color:rgba(112,152,122,.30)!important;
}
`;
const HEADER_DARK = `body[data-page="dashboard"] .hd-cab-header{
  background:transparent!important;
  backdrop-filter:none!important;
  border-bottom-color:rgba(198,224,204,.22)!important;
}
`;

function variantCss(v) {
  const body = v.css.replace('__LEAVES__', v.leaves).replace('__LEAFSIZE__', v.leafSize || '1440px auto');
  const blendParts = [v.blend, 'normal', 'normal', 'normal'].join(', ');
  return `body[data-page="dashboard"] #dashboardScreen.hd-cab-shell.active{\n  ${body}\n  background-color:transparent;\n  background-blend-mode:${blendParts};\n}\n`
    + (v.dark ? HEADER_DARK + DARK_TEXT : HEADER_LIGHT);
}

/* ── съёмка ────────────────────────────────────────────────────────────────── */
await connect();
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await rpc('Page.navigate', { url: 'http://127.0.0.1:' + PORT + '/index.html' });
await waitFor(`document.readyState === 'complete'`, 'стартовая страница');
await evaluate(`(() => {
  sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({ role:'creator', email:'demo@healthdiary.ru', name:'Демо Архитектор', loginAt:new Date().toISOString() }));
  sessionStorage.setItem('healthdiary_role','creator');
  return true;
})()`);
/* Демо-опросы для локального режима: без backend дашборд пустой, а для выбора
   фона нужен обычный рабочий экран с карточками. */
await evaluate(`(() => {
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
await rpc('Page.navigate', { url: 'http://127.0.0.1:' + PORT + '/dashboard.html' });
await waitFor(`typeof selectRole === 'function'`, 'модули страницы');
await evaluate(`selectRole('creator')`);
await waitFor(`document.getElementById('dashboardScreen')?.classList.contains('active')`, 'экран «Мои опросы»');
await sleep(1800);

console.log(JSON.stringify(await evaluate(`(() => ({
  cards: document.querySelectorAll('#surveyGrid .survey-card').length,
  emptyShown: (() => { const e = document.getElementById('emptyDashboard'); return e ? getComputedStyle(e).display !== 'none' : null; })(),
  stats: [...document.querySelectorAll('.hd-cab-stat strong')].map(n => n.textContent.trim()),
  title: document.getElementById('hdCreatorTitle')?.textContent,
  bot: (() => { const b = document.querySelector('.hd-cab-botanical'); const cs = b && getComputedStyle(b); return cs ? { display: cs.display, opacity: cs.opacity } : null; })()
}))()`), null, 2));

await shot('bg-0-current.png');

let cssOut = '/* v226 — варианты зелёного фона «Мои опросы» (превью) */\n\n';
const ALL_VARIANTS = [...VARIANTS, ...SAGE_VARIANTS];
for (const v of ALL_VARIANTS) {
  cssOut += `/* Вариант ${v.id} — ${v.name}: ${v.note} */\n` + variantCss(v).replace(/data:image\/svg\+xml[^"]+/, 'dashboard-leaves.svg') + '\n';
}
fs.writeFileSync(path.join(OUT, 'variants.css'), cssOut);

const only = process.argv.slice(2).map(Number).filter(n => Number.isFinite(n) && n > 0);
for (const v of ALL_VARIANTS) {
  if (only.length && !only.includes(v.id)) continue;
  await evaluate(`(() => {
    document.querySelectorAll('style[data-hd-bg-variant]').forEach(n => n.remove());
    const s = document.createElement('style');
    s.dataset.hdBgVariant = '${v.id}';
    s.textContent = ${JSON.stringify(variantCss(v))};
    document.head.appendChild(s);
    window.scrollTo(0, 0);
    return true;
  })()`);
  await sleep(700);
  await shot('bg-' + v.id + '.png');
  console.log('снят вариант ' + v.id + ' — ' + v.name);
}
fs.writeFileSync(path.join(OUT, 'variants.css'), cssOut);

chrome.kill();
server.close();
console.log('готово: ' + OUT);
