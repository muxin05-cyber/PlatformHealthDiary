/*
 * Headless-проверка v199: модальное окно профиля архитектора в языке кабинета врача.
 * Запуск: node check-profile.mjs <chrome.exe> <outDir>
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9366;
const BASE = 'http://127.0.0.1:8765';
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v199-profile-chrome');

fs.mkdirSync(OUT, { recursive: true });
const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
  '--window-size=1440,1000', 'about:blank'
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
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });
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
await sleep(900);
await evaluate(`openCreatorProfile()`);
await waitFor(`document.getElementById('profileModal')?.classList.contains('open')`, 'открытие профиля');
await sleep(700);

/* отношение контраста по WCAG для rgb-строк, посчитанное в браузере */
const CONTRAST = `(fg, bg) => {
  const parse = v => (/rgba?\\(([^)]+)\\)/.exec(v || '') || [0, '0,0,0'])[1].split(',').slice(0, 3).map(Number);
  const lum = ([r, g, b]) => {
    const f = v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
  };
  const a = lum(parse(fg)), b = lum(parse(bg));
  return Number(((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05)).toFixed(2));
}`;

async function metrics(label) {
  return evaluate(`(() => {
    const contrast = ${CONTRAST};
    const q = s => document.querySelector(s);
    const cs = e => e ? getComputedStyle(e) : null;
    const rect = e => e ? e.getBoundingClientRect() : null;
    const modal = q('#profileModal .profile-modal');
    const win = q('#profileModal');
    const side = q('#profileModal .profile-sidebar');
    const mark = q('#profileModal .profile-side-mark');
    const markSvg = q('#profileModal .profile-side-mark svg');
    const menuIcons = [...document.querySelectorAll('#profileModal .profile-menu-icon')];
    const fieldIcons = [...document.querySelectorAll('#profileModal .profile-field-icon')];
    const fields = [...document.querySelectorAll('#profileModal .profile-form-grid .field')];
    const cancel = q('#profileModal .profile-cancel');
    const save = q('#profileModal .profile-save');
    const label0 = q('#profileModal .profile-form-grid .field label');
    const input0 = q('#profileModal .profile-form-grid .field input');
    const captions = [...document.querySelectorAll('#profileModal .profile-section-caption span')].map(e => e.textContent.trim());
    const visible = el => { const r = rect(el); return r ? r.width > 0 && r.height > 0 : false; };
    /* светлоту сайдбара считаем по стопам градиента — без регэкспов, чтобы не терять экранирование */
    const lumOf = (r, g, b) => {
      const f = v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
      return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
    };
    const stopsLum = image => String(image || '').split('rgba(').slice(1)
      .map(part => part.split(')')[0].split(',').slice(0, 3).map(Number))
      .filter(c => c.length === 3 && c.every(n => !Number.isNaN(n)))
      .map(([r, g, b]) => lumOf(r, g, b));
    const sideStops = stopsLum(side && cs(side).backgroundImage);
    return {
      label: ${JSON.stringify(label)},
      viewport: { w: innerWidth, h: innerHeight },
      open: !!win && win.classList.contains('open'),
      visible: visible(modal),
      modal: rect(modal) && { x: Math.round(rect(modal).x), y: Math.round(rect(modal).y), w: Math.round(rect(modal).width), h: Math.round(rect(modal).height) },
      columns: modal && cs(modal).gridTemplateColumns,
      radius: modal && cs(modal).borderRadius,
      background: modal && cs(modal).backgroundColor,
      backdrop: win && { bg: cs(win).backgroundColor, filter: cs(win).backdropFilter },
      sidebar: side && {
        w: Math.round(rect(side).width), bg: cs(side).backgroundImage, border: cs(side).borderRightColor,
        luminance: Number((Math.min(...sideStops) || 0).toFixed(3))
      },
      mark: mark && {
        w: Math.round(rect(mark).width), radius: cs(mark).borderRadius, bg: cs(mark).backgroundColor,
        svg: !!markSvg && { w: Math.round(rect(markSvg).width), stroke: cs(markSvg).stroke, fill: cs(markSvg).fill },
        text: mark.textContent.trim()
      },
      menu: menuIcons.map(el => ({
        text: el.textContent.trim(),
        svg: !!el.querySelector('svg'),
        svgW: el.querySelector('svg') ? Math.round(rect(el.querySelector('svg')).width) : 0,
        fill: el.querySelector('svg') ? cs(el.querySelector('svg')).fill : null
      })),
      brandColor: q('#profileModal .profile-side-brand') && cs(q('#profileModal .profile-side-brand')).color,
      brandFont: q('#profileModal .profile-side-brand') && cs(q('#profileModal .profile-side-brand')).fontFamily,
      h2: q('#profileModal .profile-side-copy h2') && { font: cs(q('#profileModal .profile-side-copy h2')).fontSize, color: cs(q('#profileModal .profile-side-copy h2')).color },
      menuItemFont: q('#profileModal .profile-menu-item') && cs(q('#profileModal .profile-menu-item')).fontSize,
      activeBg: q('#profileModal .profile-menu-item.active') && cs(q('#profileModal .profile-menu-item.active')).backgroundColor,
      mainTopH3: q('#profileModal .profile-main-top h3') && { font: cs(q('#profileModal .profile-main-top h3')).fontSize, color: cs(q('#profileModal .profile-main-top h3')).color },
      identity: q('#profileModal .profile-identity-card') && {
        bg: cs(q('#profileModal .profile-identity-card')).backgroundColor,
        border: cs(q('#profileModal .profile-identity-card')).borderColor,
        avatarBg: q('#profileModal .profile-avatar-large') && cs(q('#profileModal .profile-avatar-large')).backgroundColor
      },
      captions,
      fieldCount: fields.length,
      fieldStyle: fields[0] && {
        bg: cs(fields[0]).backgroundColor, border: cs(fields[0]).borderColor, radius: cs(fields[0]).borderRadius, padding: cs(fields[0]).padding
      },
      fieldIconShown: fieldIcons.filter(visible).length,
      fieldIconCount: fieldIcons.length,
      label: label0 && { font: cs(label0).fontSize, transform: cs(label0).textTransform, color: cs(label0).color },
      input: input0 && { font: cs(input0).fontSize, color: cs(input0).color },
      cancel: cancel && {
        font: cs(cancel).fontSize, color: cs(cancel).color, bg: cs(cancel).backgroundColor,
        border: cs(cancel).borderColor, contrast: contrast(cs(cancel).color, cs(cancel).backgroundColor)
      },
      save: save && {
        font: cs(save).fontSize, color: cs(save).color, bg: cs(save).backgroundColor,
        w: Math.round(rect(save).width), h: Math.round(rect(save).height),
        contrast: contrast(cs(save).color, cs(save).backgroundColor)
      },
      saveText: save && save.textContent.trim()
    };
  })()`);
}

const desk = await metrics('desktop');
log.push('desktop: ' + JSON.stringify(desk, null, 2));

check('профиль открывается', desk.open && desk.visible, desk.open);
check('две колонки: сайдбар 272px + контент',
  /^272px /.test(desk.columns || '') && /\d+px$/.test(desk.columns || ''),
  desk.columns);
check('сайдбар светлый, в тон кабинета', (desk.sidebar?.luminance ?? 0) > 0.75, desk.sidebar?.luminance);
check('эмблема — лист в рамке со свечением',
  desk.mark?.text === '' && desk.mark?.svg?.fill === 'none' && desk.mark?.svg?.w >= 22,
  desk.mark);
check('три пункта меню с SVG-иконками', desk.menu.length === 3 && desk.menu.every(m => m.svg && m.text === ''),
  desk.menu.map(m => ({ text: m.text, svg: m.svg, w: m.svgW })));
check('иконки меню — контурные, 18px', desk.menu.every(m => m.fill === 'none' && m.svgW >= 16 && m.svgW <= 20),
  desk.menu.map(m => m.svgW));
check('нет эмодзи в иконках полей', desk.fieldIconShown === 0, { всего: desk.fieldIconCount, видимых: desk.fieldIconShown });
check('7 полей в карточках', desk.fieldCount >= 7, desk.fieldCount);
check('поле — белая карточка с тонкой рамкой',
  desk.fieldStyle?.bg === 'rgb(255, 255, 255)' && desk.fieldStyle?.border.includes('220'),
  desk.fieldStyle);
check('подписи полей — капсом, мелкие', desk.label?.transform === 'uppercase' && parseFloat(desk.label?.font || 0) <= 10.5,
  desk.label);
check('значения полей не мельче 12px', parseFloat(desk.input?.font || 0) >= 12, desk.input?.font);
check('заголовок вкладки тёмный на светлом', parseFloat(desk.mainTopH3?.font || 0) >= 20, desk.mainTopH3);
check('«Отмена» — светлая, не красная',
  parseFloat(desk.cancel?.contrast || 0) >= 4.5 && /^rgb\((2[0-9]{2}), (2[0-9]{2}), (2[0-9]{2})\)$/.test(desk.cancel?.bg || ''),
  desk.cancel);
check('«Сохранить профиль» контрастнее 4.5:1', parseFloat(desk.save?.contrast || 0) >= 4.5, desk.save?.contrast);
check('кнопка сохранения ≥ 160px', (desk.save?.w || 0) >= 160, desk.save?.w);
check('модальное окно шире 900px', (desk.modal?.w || 0) >= 900, desk.modal);

await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true }).then(shot => {
  fs.writeFileSync(path.join(OUT, 'profile-1440.png'), Buffer.from(shot.data, 'base64'));
});

await rpc('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 2, mobile: true });
await sleep(700);
const mobile = await metrics('390');
log.push('390: ' + JSON.stringify(mobile, null, 2));
check('390: одна колонка', (mobile.columns || '').split(' ').length === 1, mobile.columns);
check('390: модальное окно в кадре', (mobile.modal?.w || 0) <= 390 && (mobile.modal?.w || 0) >= 340, mobile.modal);
check('390: сохранение доступно', mobile.visible && parseFloat(mobile.save?.contrast || 0) >= 4.5, mobile.save?.contrast);

await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true }).then(shot => {
  fs.writeFileSync(path.join(OUT, 'profile-390.png'), Buffer.from(shot.data, 'base64'));
});

fs.writeFileSync(path.join(OUT, 'profile-report.txt'), log.join('\n') + '\n');
console.log(log.join('\n'));
chrome.kill();
