/*
 * Headless-проверка v199: стартовый экран «О платформе» — светлее и «солнечнее»,
 * кнопка «Перейти к выбору роли» на 20 % меньше, чем в v198.
 * Запуск: node check-landing.mjs <chrome.exe> <outDir>
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9364;
const BASE = 'http://127.0.0.1:8765';
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v199-landing-chrome');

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
    } catch { /* ждём */ }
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
await waitFor(`document.readyState === 'complete'`, 'загрузка страницы');
await waitFor(`document.querySelector('.about-builder-preview-img')?.complete`, 'картинка конструктора');
await sleep(700);

async function metrics(label) {
  return evaluate(`(() => {
    const q = s => document.querySelector(s);
    const cs = e => e ? getComputedStyle(e) : null;
    const bg = q('.about-visual-bg');
    const img = q('.about-builder-preview-img');
    const primary = q('.about-v30-primary');
    const footerBtn = q('.about-v30-footer button');
    const roleBtn = q('.about-v30-footer button');
    const brand = q('.about-v30-brand');
    const h1 = q('.about-specialist-copy h1, .about-v30-copy h1');
    return {
      label: ${JSON.stringify(label)},
      viewport: { w: innerWidth, h: innerHeight },
      horizontalOverflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      favicon: q('link[rel="icon"]') && q('link[rel="icon"]').getAttribute('href'),
      title: document.title,
      screenBg: q('.about-screen') && cs(q('.about-screen')).backgroundImage,
      screenColor: q('.about-screen') && cs(q('.about-screen')).color,
      bg: bg && {
        image: cs(bg).backgroundImage,
        color: cs(bg).backgroundColor,
        attachment: cs(bg).backgroundAttachment
      },
      brand: brand && { color: cs(brand).color, text: brand.innerText.trim() },
      heading: h1 && { text: h1.innerText.trim(), font: cs(h1).fontSize, color: cs(h1).color },
      image: img && {
        src: img.getAttribute('src'),
        natural: [img.naturalWidth, img.naturalHeight],
        rendered: [Math.round(img.getBoundingClientRect().width), Math.round(img.getBoundingClientRect().height)],
        fit: cs(img).objectFit,
        radius: cs(img).borderRadius
      },
      preview: q('.about-builder-preview') && { padding: cs(q('.about-builder-preview')).padding, bg: cs(q('.about-builder-preview')).backgroundColor, radius: cs(q('.about-builder-preview')).borderRadius },
      primary: primary && { text: primary.innerText.trim(), w: Math.round(primary.getBoundingClientRect().width), h: Math.round(primary.getBoundingClientRect().height), font: cs(primary).fontSize, color: cs(primary).color, bg: cs(primary).backgroundColor },
      footer: footerBtn && { text: footerBtn.innerText.trim(), font: cs(footerBtn).fontSize, color: cs(footerBtn).color },
      rolesCardBg: q('.about-v30-roles') && cs(q('.about-v30-roles')).backgroundImage,
      roleHeadingColor: q('.about-v30-role-copy h2') && cs(q('.about-v30-role-copy h2')).color
    };
  })()`);
}

const desk = await metrics('desktop');
log.push('desktop: ' + JSON.stringify(desk, null, 2));
check('иконка вкладки — эмблема HealthDiary', /favicon\.svg/.test(desk.favicon || ''), desk.favicon);
const bgText = (desk.bg?.image || '') + (desk.screenBg || '');
check('фон: тёмно-зелёный градиент', /linear-gradient/.test(bgText), (desk.screenBg || '').slice(0, 90));
check('фон: листья растений', /healthdiary-leaves\.svg/.test(desk.bg?.image || ''), /healthdiary-leaves/.test(desk.bg?.image || ''));
// v198 знал подложки #1B3025/#20382B; v199 обязан быть светлее — сверяем по стопам градиента
check('фон: подложка светлее, чем в v198',
  !/rgb\(27, 48, 37\)|rgb\(32, 56, 43\)/.test(bgText) && /rgb\(44, 74, 54\)|rgb\(49, 82, 61\)/.test(bgText),
  (/rgb\(44, 74, 54\)|rgb\(49, 82, 61\)/.exec(bgText) || ['нет стопов'])[0]);
check('фон: тёплый «солнечный» блик сверху',
  /rgba\(233, 220, 164|rgba\(238, 226, 173/.test(bgText),
  (/rgba\(23[38], 22[06], 1[67]4[^)]*\)/.exec(bgText) || ['нет блика'])[0]);
check('картинка конструктора загружена', desk.image?.natural?.[0] === 3180 && desk.image?.natural?.[1] === 1648, desk.image?.natural);
check('картинка вписана без обрезки', desk.image?.fit === 'contain', desk.image?.fit);
check('кнопка «Начать работу» шире 228px', (desk.primary?.w || 0) >= 228, desk.primary?.w);
check('«Перейти к выбору роли» ≈ 22.4px (−20 % от v198)',
  parseFloat(desk.footer?.font || 0) >= 21.5 && parseFloat(desk.footer?.font || 0) <= 23.5,
  desk.footer?.font);
check('desktop: нет горизонтального скролла', desk.horizontalOverflow <= 0, desk.horizontalOverflow);
check('карточка ролей остаётся светлой', /gradient/.test(desk.rolesCardBg || ''), (desk.rolesCardBg || '').slice(0, 70));
const roleHeadingDark = (() => {
  const m = /rgb\((\d+),\s*(\d+),\s*(\d+)\)/.exec(desk.roleHeadingColor || '');
  return m ? (0.299 * +m[1] + 0.587 * +m[2] + 0.114 * +m[3]) < 110 : false;
})();
check('заголовок ролей тёмный на светлой карточке', roleHeadingDark, desk.roleHeadingColor);
const primaryContrast = (() => {
  const fg = /rgb\((\d+),\s*(\d+),\s*(\d+)\)/.exec(desk.primary?.color || '');
  const bg = /rgb\((\d+),\s*(\d+),\s*(\d+)\)/.exec(desk.primary?.bg || '');
  if (!fg || !bg) return 0;
  const lum = ([r, g, b]) => {
    const f = v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * f(+r) + 0.7152 * f(+g) + 0.0722 * f(+b);
  };
  const a = lum([fg[1], fg[2], fg[3]]), b = lum([bg[1], bg[2], bg[3]]);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
})();
check('текст «Начать работу» контрастнее 4.5:1', primaryContrast >= 4.5, Number(primaryContrast.toFixed(2)));

await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 900, deviceScaleFactor: 2, mobile: true });
await sleep(600);
const mobile = await metrics('390');
log.push('390: ' + JSON.stringify(mobile, null, 2));
check('390: нет горизонтального скролла', mobile.horizontalOverflow <= 0, mobile.horizontalOverflow);
check('390: «Перейти к выбору роли» ≈ 17.6px',
  parseFloat(mobile.footer?.font || 0) >= 16.5 && parseFloat(mobile.footer?.font || 0) <= 18.5,
  mobile.footer?.font);
check('390: картинка видна', mobile.image?.rendered?.[1] >= 180, mobile.image?.rendered);

await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1100, deviceScaleFactor: 1, mobile: false });
await sleep(400);
let shot = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
fs.writeFileSync(path.join(OUT, 'landing-1440.png'), Buffer.from(shot.data, 'base64'));
await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 900, deviceScaleFactor: 2, mobile: true });
await sleep(400);
shot = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
fs.writeFileSync(path.join(OUT, 'landing-390.png'), Buffer.from(shot.data, 'base64'));

fs.writeFileSync(path.join(OUT, 'landing-report.txt'), log.join('\n') + '\n');
console.log(log.join('\n'));
chrome.kill();
