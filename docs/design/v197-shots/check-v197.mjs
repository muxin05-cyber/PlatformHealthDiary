/*
 * Headless-проверка v197 кабинета врача.
 *
 * Проверяется:
 *   • базовый кегль вернулся к прежнему (--hd-font-scale = 1.0 у «Обычного»,
 *     заголовок 40 px, основной текст 15.5 px), ступени «Крупный / Очень
 *     крупный» = 1.08 / 1.16, настройка сохраняется и переживает reload;
 *   • самые мелкие подписи кабинета (kicker, meta, статусы, подписи фильтров
 *     и таблицы, легенды, даты заметок) крупнее, чем в v196: 13.5 px на
 *     десктопе и 12.5 px на 700 px и уже, при этом основной и заголовочный
 *     текст не выросли;
 *   • дата приёма больше не назначается отдельно: блока «Следующий приём»,
 *     чипа в шапке, диалога даты и вызовов PUT .../visit в UI нет;
 *   • в диалоге «Добавить заметку» есть необязательное поле «Ориентировочная
 *     дата следующего приёма»; дата сохраняется на сервере вместе с текстом,
 *     видна в списке заметок, переживает удаление/undo и офлайн-очередь;
 *   • убраны подписи «Сервер · локальный кэш», «По ним с вами свяжется
 *     клиника.», «Локально в браузере» (RU и EN), пустых блоков не осталось;
 *   • светлый фон стал темнее и зеленее (#CFE2D4 → #DDEDDD → #E9F3E9),
 *     карточки белые, контраст текста ≥ 4.5:1; тёмная тема не изменилась;
 *   • 1440/1024/390, светлая и тёмная тема, RU/EN, горизонтального скролла
 *     нет.
 *
 * Запуск: node check-v197.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через встроенный WebSocket Node 22+.
 * Backend 8080 и статика 8765 должны быть запущены.
 *
 * Демо-данные прогон возвращает в исходное состояние: заметки, созданные для
 * проверки даты, удаляются в конце, количество заметок до и после совпадает.
 * Офлайн-очередь проверяется подставленным транспортом (window.fetch), поэтому
 * «нет сети» не ломает сессию и не оставляет записей на сервере.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3]
  || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9357;
const BASE = 'http://127.0.0.1:8765';
const API = 'http://127.0.0.1:8080';

fs.mkdirSync(OUT, { recursive: true });
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v197-chrome');

const chrome = spawn(CHROME, [
  '--headless=new',
  '--disable-gpu',
  '--no-first-run',
  '--no-default-browser-check',
  '--hide-scrollbars',
  '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT,
  '--user-data-dir=' + profileDir,
  '--window-size=1440,1000',
  'about:blank'
], { stdio: 'ignore' });

const sleep = ms => new Promise(r => setTimeout(r, ms));

async function getJson(url) {
  const res = await fetch(url);
  return res.json();
}

async function waitDebugger() {
  for (let i = 0; i < 100; i++) {
    try {
      return await getJson('http://127.0.0.1:' + PORT + '/json/version');
    } catch {
      await sleep(200);
    }
  }
  throw new Error('Chrome не отвечает на debugging-порту');
}

const log = [];
const consoleErrors = [];
let seq = 0;
let ws;
const pending = new Map();

function rpc(method, params = {}) {
  const id = ++seq;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
}

async function connect() {
  const target = await getJson('http://127.0.0.1:' + PORT + '/json/list');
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
      return;
    }
    if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
      consoleErrors.push(msg.params.args.map(a => a.value || a.description || '').join(' '));
    }
    if (msg.method === 'Runtime.exceptionThrown') {
      consoleErrors.push('exception: ' + (msg.params.exceptionDetails.text || '')
        + ' ' + (msg.params.exceptionDetails.exception?.description || ''));
    }
  });
  await rpc('Page.enable');
  await rpc('Runtime.enable');
  await rpc('Log.enable');
  await rpc('Network.enable');
}

async function evaluate(expression) {
  const result = await rpc('Runtime.evaluate', {
    expression,
    awaitPromise: true,
    returnByValue: true,
    userGesture: true,
    includeCommandLineAPI: true
  });
  if (result.exceptionDetails) {
    throw new Error('eval: ' + JSON.stringify(result.exceptionDetails).slice(0, 900));
  }
  return result.result.value;
}

async function waitFor(expression, label, timeout = 25000) {
  const started = Date.now();
  while (Date.now() - started < timeout) {
    try {
      if (await evaluate(expression)) return true;
    } catch {
      /* страница перезагружается — просто повторяем */
    }
    await sleep(150);
  }
  throw new Error('таймаут ожидания: ' + label);
}

async function navigate(url) {
  await rpc('Page.navigate', { url });
  await sleep(900);
}

async function shot(name) {
  await evaluate(`(()=>{const toast=document.getElementById('toast');if(toast)toast.classList.remove('show');
    if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();return true})()`);
  await sleep(140);
  const result = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name + '.png'), Buffer.from(result.data, 'base64'));
  log.push('screenshot: ' + name + '.png');
}

function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

async function pressKey(key) {
  const map = { Escape: 27, Tab: 9, Enter: 13 };
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code: key,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code: key,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await sleep(240);
}

const viewport = { width: 1440, height: 1000 };

async function setViewport(width, height = 1000) {
  viewport.width = width;
  viewport.height = height;
  await rpc('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width <= 420
  });
  await sleep(340);
}

/* API с токеном текущей сессии — для сверки того, что ушло на сервер. */
async function api(pathname, method = 'GET', body) {
  return evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const init={method:'${method}',headers:{'Authorization':'Bearer '+(session&&session.token||'')}};
    ${body === undefined ? '' : `init.headers['Content-Type']='application/json;charset=UTF-8';
    init.body=${JSON.stringify(JSON.stringify(body))};`}
    const response=await fetch('${API}${pathname}',init);
    const text=await response.text();
    let json=null;
    try{json=text?JSON.parse(text):null}catch(e){}
    return {status:response.status,json};
  })()`);
}

/* Измерения в самой странице: скролл, контраст, шрифты. */
const HELPERS = `
window.__hdMeasure = (()=>{
  const parse=(value)=>{
    const match=String(value||'').match(/rgba?\\(([^)]+)\\)/);
    if(!match)return null;
    const parts=match[1].split(',').map(Number);
    return {r:parts[0],g:parts[1],b:parts[2],a:parts.length>3?parts[3]:1};
  };
  const luminance=color=>{
    const channel=value=>{
      const v=value/255;
      return v<=0.03928?v/12.92:Math.pow((v+0.055)/1.055,2.4);
    };
    return 0.2126*channel(color.r)+0.7152*channel(color.g)+0.0722*channel(color.b);
  };
  const over=(top,bottom)=>{
    const a=top.a==null?1:top.a;
    return {r:top.r*a+bottom.r*(1-a),g:top.g*a+bottom.g*(1-a),b:top.b*a+bottom.b*(1-a),a:1};
  };
  const background=(element)=>{
    let current=element,stack=[];
    while(current){
      const color=parse(getComputedStyle(current).backgroundColor);
      if(color&&color.a>0)stack.push(color);
      if(color&&color.a===1)break;
      current=current.parentElement;
    }
    const base={r:255,g:255,b:255,a:1};
    return stack.reverse().reduce((acc,color)=>over(color,acc),base);
  };
  return {
    overflow(){
      const root=document.documentElement;
      const screen=document.getElementById('analyticsScreen');
      const result={
        doc:root.scrollWidth-root.clientWidth,
        screen:screen?screen.scrollWidth-screen.clientWidth:0,
        body:document.body?document.body.scrollWidth-document.body.clientWidth:0
      };
      result.max=Math.max(result.doc,result.screen,result.body);
      return result;
    },
    contrast(selector){
      const element=document.querySelector(selector);
      if(!element)return null;
      const style=getComputedStyle(element);
      const foreground=parse(style.color)||{r:0,g:0,b:0,a:1};
      const bg=background(element);
      const text=over(foreground,bg);
      const l1=luminance(text),l2=luminance(bg);
      const ratio=(Math.max(l1,l2)+0.05)/(Math.min(l1,l2)+0.05);
      return {selector,ratio:Math.round(ratio*100)/100,color:style.color,bg:'rgb('+Math.round(bg.r)+','+Math.round(bg.g)+','+Math.round(bg.b)+')'};
    },
    font(selector){
      const element=document.querySelector(selector);
      if(!element)return null;
      return parseFloat(getComputedStyle(element).fontSize);
    },
    fonts(selectors){
      return selectors.map(selector=>{
        const element=document.querySelector(selector);
        return {selector,size:element?parseFloat(getComputedStyle(element).fontSize):null,
          text:element?String(element.textContent||'').trim().slice(0,30):null};
      });
    },
    luminanceOf(selector){
      const element=document.querySelector(selector);
      if(!element)return null;
      const bg=background(element);
      return {rgb:'rgb('+Math.round(bg.r)+','+Math.round(bg.g)+','+Math.round(bg.b)+')',L:luminance(bg)};
    }
  };
})();
true;
`;

/* Русский текст, оставшийся на видимых экранах английской версии. */
const RESIDUAL_SCAN = `(()=>{
  const skip=[
    '[data-hd-i18n-skip]','.hd-note-text',
    '.hd-patient-text','.hd-patient-meds','.hd-patient-tags',
    '.hd-patient-data-row dd:not(.is-empty)','.hd-patient-data-note:not(.is-empty)',
    '.hd-patient-identity-copy h2','.hd-patient-identity-copy p',
    '[data-hd-server-data]',
    '.hd-cab-cell-patient b','.hd-cab-cell-email','.hd-cab-row-email',
    '.hd-cab-cell-survey b','.hd-cab-cell-survey small','.hd-cab-user-copy b','.hd-cab-profile-copy b',
    '.hd-cab-active-item-head b','.hd-cab-home-row-copy b','.hd-cab-home-row-survey',
    '#hdHomeName',
    '.hd-cab-user-avatar','.hd-cab-avatar','.hd-cab-row-avatar',
    '.hd-patient-avatar','.hd-cal-day','.hd-cal-title',
    '.hd-note-author'
  ].join(',');
  const visible=(element)=>{
    let current=element;
    while(current&&current.nodeType===1){
      if(current.hasAttribute('hidden'))return false;
      const style=getComputedStyle(current);
      if(style.display==='none'||style.visibility==='hidden')return false;
      current=current.parentElement;
    }
    return true;
  };
  const roots=[document.getElementById('analyticsScreen'),document.getElementById('hdPatientScreen'),
    document.querySelector('.modal-backdrop[data-hd-cabinet-dialog]')].filter(Boolean);
  const found=new Map();
  roots.forEach(root=>{
    const walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,{acceptNode(node){
      const parent=node.parentNode;
      if(!parent||parent.nodeType!==1)return NodeFilter.FILTER_REJECT;
      if(/^(SCRIPT|STYLE)$/.test(parent.tagName))return NodeFilter.FILTER_REJECT;
      if(parent.closest(skip))return NodeFilter.FILTER_REJECT;
      return NodeFilter.FILTER_ACCEPT;
    }});
    let node=walker.nextNode();
    while(node){
      const text=String(node.nodeValue||'').trim();
      if(/[А-Яа-яЁё]/.test(text)&&text.length>1&&visible(node.parentNode)
        &&!(node.parentNode.offsetWidth===0&&node.parentNode.offsetHeight===0)){
        const where=node.parentNode.className||node.parentNode.id||node.parentNode.tagName;
        if(!found.has(text))found.set(text,String(where).slice(0,50));
      }
      node=walker.nextNode();
    }
  });
  return [...found].map(([text,where])=>text.slice(0,70)+' @'+where);
})()`;

const residualAll = new Map();
async function residualCheck(label) {
  const list = await evaluate(RESIDUAL_SCAN);
  list.forEach(item => {
    const key = item.replace(/ @.*$/, '');
    if (!residualAll.has(key)) residualAll.set(key, label);
  });
  log.push('scan ' + label + ': ' + list.length + ' строк(и) с кириллицей'
    + (list.length ? ' :: ' + JSON.stringify(list.slice(0, 8)) : ''));
  return list;
}

async function ensureLogin() {
  await navigate(BASE + '/login.html');
  await waitFor('typeof hdServerLogin === "function"', 'hdServerLogin');
  await evaluate(`(()=>{setAuth('analytics',AUTH_USERS.analytics);
    sessionStorage.setItem('healthdiary_login_role','analytics');return true})()`);
  await navigate(BASE + '/analytics.html');
  const login = await evaluate(`hdServerLogin('demo@healthdiary.ru','Demo12345')`);
  check('вход врачом', login && login.ok === true, login && { ok: login.ok });
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'список пациентов');
  await sleep(600);
}

async function cabinetGo(view) {
  await evaluate(`hdCabinetGo(${JSON.stringify(view)})`);
  await sleep(420);
}

async function openPatient() {
  await evaluate(`(()=>{if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    let n=0;while(document.getElementById('hdPatientScreen')&&n<8){
      const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
    }return true})()`);
  await sleep(250);
  await cabinetGo('patients');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'строки пациентов');
  await evaluate('document.querySelector(".analytics-client-row").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-tab]")', 'вкладки пациента');
  await sleep(700);
}

async function closePatient() {
  await evaluate(`(()=>{if(typeof hdPatientClose==='function'&&document.getElementById('hdPatientScreen'))hdPatientClose();
    return true})()`);
  await sleep(300);
}

async function notesTab() {
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="notes"]');
    if(tab)tab.click();return true})()`);
  await sleep(800);
}

/* Запись вызовов сети: проверяем, что PUT .../visit больше не вызывается. */
const RECORD_FETCH = `(()=>{
  if(window.__hdRecorder)return true;
  window.__hdRecorder=[];
  const original=window.fetch;
  window.__hdRecordedFetch=original;
  window.fetch=function(input,init){
    window.__hdRecorder.push(((init&&init.method)||'GET')+' '+String(typeof input==='string'?input:(input&&input.url)||''));
    return original.apply(this,arguments);
  };
  return true;
})()`;

const RESTORE_FETCH = `(()=>{
  if(window.__hdRecordedFetch)window.fetch=window.__hdRecordedFetch;
  window.__hdRecordedFetch=null;
  return true;
})()`;

let patientId = '';
let notesBefore = 0;

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  await ensureLogin();
  await evaluate(`(()=>{
    if(window.hdThemeApply)hdThemeApply('light');
    if(window.hdI18nSetLang)hdI18nSetLang('ru',{silent:true});
    if(window.hdFontApply)hdFontApply('normal');
    hdDoctorSettingsSave({theme:'light',language:'ru',fontSize:'normal'});
    return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после подготовки');
  await evaluate(HELPERS);
  await evaluate(RECORD_FETCH);

  /* ── 1. Базовый кегль и его сохранение ────────────────────────── */
  const fontBase = await evaluate(`({
    attr:document.documentElement.getAttribute('data-hd-font'),
    scale:getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale').trim(),
    body:parseFloat(getComputedStyle(document.body).fontSize),
    h1:__hdMeasure.font('#hdCabinetTitle'),
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').fontSize
  })`);
  check('шрифт: «Обычный» — ступень 1.0 и запись в healthdiary_doctor_settings_v1', (
    fontBase.attr === 'normal' && Math.abs(parseFloat(fontBase.scale) - 1) < 0.001
    && Math.abs(fontBase.body - 15.5) < 0.01 && fontBase.saved === 'normal'
  ), fontBase);

  const MAIN = ['.hd-cab-nav-item span', '#hdCabinetTitle', '.hd-cab-panel-head h2',
    '.hd-cab-cell-patient b', '.hd-cab-search input', '.hd-cab-lead'];
  const mainSizes = await evaluate(`__hdMeasure.fonts(${JSON.stringify(MAIN)})`);
  const mainOf = selector => (mainSizes.find(item => item.selector === selector) || {}).size;
  check('основной и заголовочный текст вернулись к прежнему кеглю (h1 40, навигация 15, текст 15)', (
    mainSizes.every(item => item.size != null)
    && Math.abs(mainOf('#hdCabinetTitle') - 40) < 0.6
    && Math.abs(mainOf('.hd-cab-nav-item span') - 15) < 0.6
    && Math.abs(mainOf('.hd-cab-cell-patient b') - 15) < 0.6
    && Math.abs(mainOf('.hd-cab-panel-head h2') - 21) < 0.6
  ), mainSizes);

  /* Мелкие подписи: было 11.77–12.84 (v196), стало 13.5 (v197). */
  const CAPTIONS = ['.hd-cab-kicker', '.hd-cab-panel-kicker', '.hd-cab-table-head',
    '.hd-cab-filter>span', '.hd-cab-stat small', '.hd-cab-stat em', '.hd-cab-pill',
    '.hd-cab-cell-survey small', '.hd-cab-active-meta', '.hd-cab-row-email'];
  const captionSizes = await evaluate(`__hdMeasure.fonts(${JSON.stringify(CAPTIONS)})`);
  const capMin = Math.min(...captionSizes.map(item => item.size == null ? 99 : item.size));
  const capMax = Math.max(...captionSizes.map(item => item.size == null ? 0 : item.size));
  check('мелкие подписи кабинета крупнее, чем в v196 (≥ 13 px и ровно 13.5 px)', (
    captionSizes.every(item => item.size != null)
    && capMin >= 13 && capMax <= 14
    && captionSizes.every(item => item.size >= 13.5 - 0.01)
  ), { min: capMin, max: capMax, sizes: captionSizes });
  check('мелкие подписи остаются меньше основного текста (13.5 < 15)', capMax < mainOf('.hd-cab-cell-patient b'),
    { caption: capMax, main: mainOf('.hd-cab-cell-patient b') });
  const shellBg = await evaluate(`(()=>{const el=document.getElementById('analyticsScreen');
    return el?getComputedStyle(el).backgroundImage:''})()`);
  const contrastLead = await evaluate(`__hdMeasure.contrast('.hd-cab-lead')`);
  const contrastKicker = await evaluate(`__hdMeasure.contrast('.hd-cab-kicker')`);
  const contrastTable = await evaluate(`__hdMeasure.contrast('.hd-cab-table-head')`);
  check('фон темнее прежнего: градиент #CFE2D4 → #DDEDDD → #E9F3E9', (
    /rgb\(207, 226, 212\)/.test(shellBg) && /rgb\(221, 237, 221\)/.test(shellBg)
    && /rgb\(233, 243, 233\)/.test(shellBg)
  ), shellBg.slice(0, 220));
  check('светлая тема: контраст подписей на фоне ≥ 4.5:1', (
    contrastLead && contrastLead.ratio >= 4.5
    && contrastKicker && contrastKicker.ratio >= 4.5
    && contrastTable && contrastTable.ratio >= 4.5
  ), { lead: contrastLead, kicker: contrastKicker, table: contrastTable });
  const panelBg = await evaluate(`(()=>{const el=document.querySelector('.hd-cab-panel');
    return el?getComputedStyle(el).backgroundColor:null})()`);
  check('карточки остались белыми', panelBg === 'rgb(255, 255, 255)', panelBg);
  await shot('01-patients-light-ru-1440');

  /* ── 2. Ступени «Крупный / Очень крупный» и reload ─────────────── */
  await cabinetGo('settings');
  const settings = await evaluate(`({
    chips:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.textContent),
    pressed:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.getAttribute('aria-pressed')),
    row:__hdMeasure.font('.hd-cab-setting-row'),
    hint:(document.getElementById('hdProfilePanelSettings').textContent||'')
  })`);
  check('настройки: блок «Размер текста» с тремя ступенями', (
    settings.chips.join('|') === 'Обычный|Крупный|Очень крупный'
    && settings.pressed.join('|') === 'true|false|false'
  ), settings.chips);
  check('настройки: подписей «Локально в браузере» больше нет', (
    !/Локально в браузере/.test(settings.hint)
    && (await evaluate(`document.querySelectorAll('#hdProfilePanelSettings .hd-cab-panel-note').length`)) === 0
  ), settings.hint.slice(0, 120));
  await shot('02-settings-light-ru-1440');

  const stepsAfter = {};
  for (const step of ['large', 'xlarge']) {
    await evaluate(`document.querySelector('[data-hd-font-option=${JSON.stringify(step)}]').click()`);
    await sleep(420);
    stepsAfter[step] = await evaluate(`({
      attr:document.documentElement.getAttribute('data-hd-font'),
      scale:parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale')),
      row:__hdMeasure.font('.hd-cab-setting-row'),
      cap:__hdMeasure.font('.hd-cab-stat small'),
      saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').fontSize,
      overflow:__hdMeasure.overflow()
    })`);
  }
  check('«Крупный» = 1.08, «Очень крупный» = 1.16, настройка сохраняется', (
    stepsAfter.large.attr === 'large' && Math.abs(stepsAfter.large.scale - 1.08) < 0.001
    && stepsAfter.large.saved === 'large'
    && stepsAfter.xlarge.attr === 'xlarge' && Math.abs(stepsAfter.xlarge.scale - 1.16) < 0.001
    && stepsAfter.xlarge.saved === 'xlarge'
  ), { large: stepsAfter.large.scale, xlarge: stepsAfter.xlarge.scale });
  check('ступени масштабируют и подписи, и текст (Очень крупный > Обычный)', (
    stepsAfter.xlarge.cap > 13.5 * 1.1 && stepsAfter.xlarge.row > settings.row
  ), { normal: settings.row, xlarge: stepsAfter.xlarge.row, cap: stepsAfter.xlarge.cap });
  await shot('03-settings-light-ru-xlarge-1440');

  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'reload xlarge');
  await evaluate(HELPERS);
  const afterReload = await evaluate(`({attr:document.documentElement.getAttribute('data-hd-font'),
    scale:parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale')),
    h1:__hdMeasure.font('#hdCabinetTitle')})`);
  check('крупный размер переживает reload', (
    afterReload.attr === 'xlarge' && Math.abs(afterReload.scale - 1.16) < 0.001 && afterReload.h1 >= 44
  ), afterReload);
  await shot('04-patients-light-xlarge-reload-1440');
  await evaluate(`(()=>{hdFontApply('normal');hdDoctorSettingsSave({fontSize:'normal'});return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'reload normal');
  await evaluate(HELPERS);

  /* ── 3. Профиль врача без подписей ────────────────────────────── */
  await cabinetGo('profile');
  await waitFor('!!document.getElementById("hdDoctorProfileForm")', 'форма профиля');
  await sleep(500);
  const profile = await evaluate(`({
    panelNotes:document.querySelectorAll('#hdProfilePanelProfile .hd-cab-panel-note').length,
    hasCache:document.body.textContent.includes('Сервер · локальный кэш'),
    hasContactsPhrase:document.body.textContent.includes('По ним с вами свяжется клиника.'),
    contactsHead:document.querySelector('#hdProfilePanelProfile .hd-cab-form-section:nth-of-type(3) .hd-cab-form-section-head')
      ?document.querySelectorAll('#hdProfilePanelProfile .hd-cab-form-section-head h3')[2].textContent:null,
    contactsParas:document.querySelectorAll('#hdProfilePanelProfile .hd-cab-form-section-head p').length,
    emptyRows:[...document.querySelectorAll('#hdProfilePanelProfile .hd-cab-form-section-head')]
      .filter(el=>el.children.length>1&&!String(el.children[1].textContent||'').trim()).length,
    sectionsTop:[...document.querySelectorAll('#hdProfilePanelProfile .hd-cab-form-section')]
      .map(el=>Math.round(el.getBoundingClientRect().height))
  })`);
  check('профиль: подпись «Сервер · локальный кэш» убрана', (
    profile.panelNotes === 0 && profile.hasCache === false
  ), profile.panelNotes);
  check('профиль: «По ним с вами свяжется клиника.» убрана, раздел «Контакты» на месте', (
    profile.hasContactsPhrase === false && profile.contactsHead === 'Контакты'
    && profile.contactsParas === 3 && profile.emptyRows === 0
  ), { head: profile.contactsHead, paras: profile.contactsParas, empty: profile.emptyRows });
  check('профиль: пустых строк и схлопнутых секций нет', profile.sectionsTop.every(h => h > 60),
    profile.sectionsTop);
  await shot('05-profile-light-ru-1440');

  /* ── 4. Карточка пациента: нет блоков приёма ──────────────────── */
  await openPatient();
  const visitUi = await evaluate(`({
    visitCard:document.querySelectorAll('[data-hd-patient-visit-card]').length,
    visitChip:document.querySelectorAll('.hd-patient-visit-chip').length,
    hasNextPhrase:document.body.textContent.indexOf('Следующий приём')>=0,
    assignButton:[...document.querySelectorAll('[data-hd-patient-actions] button, .hd-patient-actions button')]
      .map(el=>el.textContent.trim()).filter(text=>/Назначить приём/.test(text)).length,
    openDialog:typeof hdPatientOpenVisitDialog,
    saveVisit:typeof hdPatientVisitSave,
    visitSync:typeof hdDoctorVisitSync,
    visitRead:typeof hdDoctorVisitRead,
    observation:document.querySelectorAll('[data-hd-patient-observation]').length,
    profileCard:document.querySelectorAll('[data-hd-patient-profile], .hd-patient-profile-card').length,
    headerText:(document.querySelector('.hd-patient-identity-copy p')||{}).textContent||''
  })`);
  check('карточка: отдельного блока/чипа «Следующий приём» нет', (
    visitUi.visitCard === 0 && visitUi.visitChip === 0 && visitUi.hasNextPhrase === false
    && visitUi.assignButton === 0
  ), visitUi);
  check('карточка: функций диалога и сохранения даты приёма нет', (
    visitUi.openDialog === 'undefined' && visitUi.saveVisit === 'undefined'
    && visitUi.visitSync === 'undefined' && visitUi.visitRead === 'undefined'
  ), { open: visitUi.openDialog, save: visitUi.saveVisit });
  check('обзор: «Данные пациента» и «Наблюдение» на месте', (
    visitUi.observation === 1 && visitUi.profileCard >= 1
    && !/Приём/.test(visitUi.headerText)
  ), { observation: visitUi.observation, profile: visitUi.profileCard });
  await shot('06-patient-overview-light-ru-1440');

  await notesTab();
  const notesTabUi = await evaluate(`({
    cards:[...document.querySelectorAll('.hd-patient-notes, [data-hd-patient-notes]')].length,
    visitCard:document.querySelectorAll('[data-hd-patient-visit-card]').length,
    addButton:!!document.querySelector('[data-hd-note-add]')
  })`);
  check('вкладка «Заметки»: одна карточка заметок без блока приёма', (
    notesTabUi.cards >= 1 && notesTabUi.visitCard === 0 && notesTabUi.addButton === true
  ), notesTabUi);
  await shot('07-patient-notes-empty-light-ru-1440');

  /* Исходное состояние заметок и пациента — для сверки демо-данных.
     Перед замером убираем хвосты прошлых прогонов: локальный кэш кабинета
     (иначе он отправит старые тестовые заметки на сервер как «миграцию»
     localStorage → БД) и сами тестовые заметки на сервере. */
  patientId = await evaluate(`(document.querySelector('[data-hd-patient-id]')||{}).title||''`);
  await evaluate(`(()=>{
    ['healthdiary_doctor_notes_v1','healthdiary_doctor_notes_queue_v1',
     'healthdiary_doctor_notes_owner_v1'].forEach(key=>localStorage.removeItem(key));
    return true})()`);
  const preclean = await evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const headers={'Authorization':'Bearer '+(session&&session.token||'')};
    const url='${API}/api/clinician/patients/'+${JSON.stringify(patientId)}+'/notes';
    const list=await fetch(url,{headers}).then(r=>r.json());
    const doomed=(list.notes||[]).filter(note=>String(note.text||'').includes('Проверка v197'));
    for(const note of doomed){
      await fetch(url+'/'+note.id,{method:'DELETE',headers});
    }
    return doomed.length;
  })()`);
  log.push('предочистка: ' + preclean + ' старых тестовых заметок удалено');
  await evaluate(`(()=>{if(window.hdPatientRefresh)hdPatientRefresh();return true})()`);
  await sleep(1000);
  const notesState = await api('/api/clinician/patients/' + patientId + '/notes');
  notesBefore = (notesState.json && Array.isArray(notesState.json.notes)) ? notesState.json.notes.length : -1;
  check('API заметок отвечает, пациент известен', notesState.status === 200 && notesBefore >= 0,
    { status: notesState.status, notes: notesBefore, patientId });

  /* ── 5. Диалог заметки: поле даты ─────────────────────────────── */
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки');
  await sleep(350);
  const dialog = await evaluate(`({
    title:(document.querySelector('.hd-dialog-title')||{}).textContent||'',
    labels:[...document.querySelectorAll('.hd-note-dialog .hd-dialog-field')].map(el=>el.textContent.trim()),
    fieldType:(document.querySelector('#hdNoteNextVisit')||{}).type||'',
    fieldHint:(document.querySelector('#hdNoteNextVisitHint')||{}).textContent||'',
    describedBy:(document.querySelector('#hdNoteNextVisit')||{}).getAttribute
      ?document.querySelector('#hdNoteNextVisit').getAttribute('aria-describedby'):'',
    focusInside:!!(document.activeElement&&document.activeElement.id==='hdNoteText'),
    buttons:[...document.querySelectorAll('.hd-note-dialog button')].map(el=>el.textContent.trim())
  })`);
  check('диалог заметки: необязательное поле «Ориентировочная дата следующего приёма»', (
    dialog.title === 'Новая заметка'
    && dialog.labels.join('|') === 'Текст заметки|Ориентировочная дата следующего приёма'
    && dialog.fieldType === 'date'
    && /Необязательно/.test(dialog.fieldHint)
    && dialog.describedBy === 'hdNoteNextVisitHint'
  ), dialog);
  check('диалог заметки: фокус в тексте, «Добавить заметку»/«Отмена» на месте', (
    dialog.focusInside === true && dialog.buttons.includes('Добавить заметку')
    && dialog.buttons.includes('Отмена')
  ), dialog.buttons);
  await shot('08-note-dialog-light-ru-1440');

  /* Заметка с датой: сохраняется на сервере вместе с текстом. */
  const noteWithDate = 'Проверка v197: контроль через месяц';
  await evaluate(`(()=>{document.querySelector('#hdNoteText').value=${JSON.stringify(noteWithDate)};
    document.querySelector('#hdNoteNextVisit').value='2026-11-12';
    document.querySelector('[data-hd-note-save]').click();return true})()`);
  await waitFor(`!!document.querySelector('.hd-note-next')`, 'заметка с датой в списке');
  await sleep(700);
  const noteRow = await evaluate(`(()=>{const row=[...document.querySelectorAll('.hd-note')]
    .find(el=>el.textContent.includes(${JSON.stringify(noteWithDate)}));
    if(!row)return null;
    return {
      next:(row.querySelector('.hd-note-next')||{}).textContent||'',
      date:(row.querySelector('.hd-note-date')||{}).textContent||'',
      pending:!!row.querySelector('.hd-note-pending'),
      text:(row.querySelector('.hd-note-text')||{}).textContent||''
    };})()`);
  check('заметка с датой: «Следующий приём: 12.11.2026» рядом с датой заметки', (
    noteRow && noteRow.next === 'Следующий приём: 12.11.2026'
    && /^\d{2}\.\d{2}\.\d{4}/.test(noteRow.date) && noteRow.pending === false
  ), noteRow);
  const afterAdd = await api('/api/clinician/patients/' + patientId + '/notes');
  const savedNote = (afterAdd.json && afterAdd.json.notes || [])
    .find(note => String(note.text || '').trim() === noteWithDate);
  check('API: дата приёма сохранена в заметке на сервере', (
    afterAdd.status === 200 && !!savedNote && savedNote.nextVisitDate === '2026-11-12'
  ), savedNote && { id: savedNote.id, nextVisitDate: savedNote.nextVisitDate });
  check('API: текст заметки возвращается владельцу как есть', (
    !!savedNote && typeof savedNote.text === 'string' && savedNote.text === noteWithDate
  ), savedNote && savedNote.text);
  await shot('09-note-with-date-light-ru-1440');

  /* Заметка без даты: подписи приёма нет. */
  const noteNoDate = 'Проверка v197: без даты приёма';
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки 2');
  await sleep(300);
  await evaluate(`(()=>{document.querySelector('#hdNoteText').value=${JSON.stringify(noteNoDate)};
    document.querySelector('[data-hd-note-save]').click();return true})()`);
  await waitFor(`[...document.querySelectorAll('.hd-note-text')].some(el=>el.textContent.includes(${JSON.stringify(noteNoDate)}))`, 'заметка без даты');
  await sleep(600);
  const noDateRow = await evaluate(`(()=>{const row=[...document.querySelectorAll('.hd-note')]
    .find(el=>el.textContent.includes(${JSON.stringify(noteNoDate)}));
    return row?{next:!!row.querySelector('.hd-note-next'),
      text:(row.querySelector('.hd-note-text')||{}).textContent||''}:null;})()`);
  check('заметка без даты: подписи «Следующий приём» нет', (
    noDateRow && noDateRow.next === false
  ), noDateRow);

  /* Удаление и undo: дата возвращается вместе с текстом. */
  await evaluate(`(()=>{const row=[...document.querySelectorAll('.hd-note')]
    .find(el=>el.textContent.includes(${JSON.stringify(noteWithDate)}));
    if(!row)return false;
    row.querySelector('[data-hd-note-delete]').click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-note-undo]")', 'кнопка «Вернуть»');
  await sleep(500);
  const undoState = await evaluate(`({
    undo:(document.querySelector('.hd-note-undo')||{}).textContent||'',
    stillThere:[...document.querySelectorAll('.hd-note-text')]
      .some(el=>el.textContent.includes(${JSON.stringify(noteWithDate)}))
  })`);
  check('удаление заметки: появилась кнопка «Вернуть», записи в списке нет', (
    /Заметка удалена\./.test(undoState.undo) && undoState.stillThere === false
  ), undoState);
  await shot('10-note-deleted-undo-light-ru-1440');

  await evaluate(`document.querySelector('[data-hd-note-undo]').click()`);
  await waitFor(`[...document.querySelectorAll('.hd-note-next')]
    .some(el=>el.textContent.includes('12.11.2026'))`, 'заметка восстановлена с датой');
  await sleep(700);
  const restored = await evaluate(`(()=>{const row=[...document.querySelectorAll('.hd-note')]
    .find(el=>el.textContent.includes(${JSON.stringify(noteWithDate)}));
    return row?{next:(row.querySelector('.hd-note-next')||{}).textContent||''}:null;})()`);
  check('undo: заметка вернулась вместе с датой следующего приёма', (
    restored && restored.next === 'Следующий приём: 12.11.2026'
  ), restored);
  await shot('11-note-restored-light-ru-1440');

  /* ── 6. Офлайн-очередь помнит дату ────────────────────────────── */
  const OFFLINE_NOTE = 'Проверка v197: офлайн с датой';
  await evaluate(`(()=>{
    window.__hdOfflineFetch=window.fetch;
    window.fetch=function(input,init){
      const url=String(typeof input==='string'?input:(input&&input.url)||'');
      const method=((init&&init.method)||'GET').toUpperCase();
      if(/\\/notes$/.test(url)&&method==='POST'){
        return Promise.reject(new TypeError('Failed to fetch'));
      }
      return window.__hdOfflineFetch.apply(this,arguments);
    };
    return true})()`);
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки 3');
  await sleep(300);
  await evaluate(`(()=>{document.querySelector('#hdNoteText').value=${JSON.stringify(OFFLINE_NOTE)};
    document.querySelector('#hdNoteNextVisit').value='2026-12-01';
    document.querySelector('[data-hd-note-save]').click();return true})()`);
  await waitFor(`[...document.querySelectorAll('.hd-note-text')].some(el=>el.textContent.includes(${JSON.stringify(OFFLINE_NOTE)}))`, 'офлайн-заметка в списке');
  await sleep(600);
  const offlineState = await evaluate(`(()=>{
    const row=[...document.querySelectorAll('.hd-note')]
      .find(el=>el.textContent.includes(${JSON.stringify(OFFLINE_NOTE)}));
    const queue=JSON.parse(localStorage.getItem('healthdiary_doctor_notes_queue_v1')||'{}');
    const key=Object.keys(queue)[0]||'';
    return {
      pending:!!(row&&row.querySelector('.hd-note-pending')),
      next:(row&&row.querySelector('.hd-note-next')||{}).textContent||'',
      queued:(queue[key]&&Array.isArray(queue[key].add)?queue[key].add:[])
        .filter(item=>String(item.text||'').includes(${JSON.stringify(OFFLINE_NOTE)}))
        .map(item=>item.nextVisitDate||'')
    };})()`);
  check('офлайн: заметка помечена «ждёт отправки», дата в локальной очереди', (
    offlineState.pending === true && offlineState.next === 'Следующий приём: 01.12.2026'
    && offlineState.queued.length === 1 && offlineState.queued[0] === '2026-12-01'
  ), offlineState);

  /* Связь вернулась: очередь уходит целиком, дата не теряется. */
  await evaluate(`(()=>{window.fetch=window.__hdOfflineFetch;
    if(typeof hdPatientRefresh==='function')hdPatientRefresh();return true})()`);
  await waitFor(`!document.querySelector('.hd-note-pending')`, 'очередь отправлена', 30000);
  await sleep(900);
  const afterSync = await api('/api/clinician/patients/' + patientId + '/notes');
  const syncedNote = (afterSync.json && afterSync.json.notes || [])
    .find(note => String(note.text || '').trim() === OFFLINE_NOTE);
  check('синхронизация: офлайн-заметка ушла на сервер вместе с датой', (
    !!syncedNote && syncedNote.nextVisitDate === '2026-12-01'
  ), syncedNote && { id: syncedNote.id, nextVisitDate: syncedNote.nextVisitDate });
  await shot('12-note-offline-synced-light-ru-1440');

  /* ── 7. PUT .../visit из UI больше не вызывается ──────────────── */
  const calls = await evaluate('window.__hdRecorder||[]');
  check('UI не вызывает PUT .../visit', !calls.some(call => /\/visit\b/.test(call)), calls.slice(0, 12));
  check('UI вызывает только заметки кабинета', calls.every(call => (
    /\/notes/.test(call) || /\/api\/clinician\/(patients|profile)/.test(call)
    || /\/api\/(auth|clinician)/.test(call)
  )), calls.slice(0, 12));

  /* ── 8. Английский: дата в заметке и удалённые подписи ────────── */
  await evaluate(`(()=>{if(window.hdI18nSetLang)hdI18nSetLang('en',{silent:true});
    hdDoctorSettingsSave({language:'en'});return true})()`);
  await sleep(900);
  const enNote = await evaluate(`(()=>{const row=[...document.querySelectorAll('.hd-note')]
    .find(el=>el.textContent.includes('2026-11-12')||el.textContent.includes('12.11.2026'));
    return {
      next:(row&&row.querySelector('.hd-note-next')||{}).textContent||'',
      add:(document.querySelector('[data-hd-note-add]')||{}).textContent||''
    };})()`);
  check('EN: «Next appointment: 12.11.2026» в списке заметок', (
    enNote.next === 'Next appointment: 12.11.2026' && enNote.add === 'Add note'
  ), enNote);
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки EN');
  await sleep(350);
  const enDialog = await evaluate(`({
    labels:[...document.querySelectorAll('.hd-note-dialog .hd-dialog-field')].map(el=>el.textContent.trim()),
    hint:(document.querySelector('#hdNoteNextVisitHint')||{}).textContent||'',
    title:(document.querySelector('.hd-dialog-title')||{}).textContent||''
  })`);
  check('EN: подписи поля даты переведены', (
    enDialog.title === 'New note'
    && enDialog.labels.join('|') === 'Note text|Estimated date of the next appointment'
    && /Optional/.test(enDialog.hint)
  ), enDialog);
  await shot('13-note-dialog-en-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector("#hdNoteText")', 'диалог EN закрыт');
  await sleep(300);
  const enProfile = await evaluate(`({
    hasCache:/Server · local cache/.test(document.body.textContent),
    hasContacts:/reaches you through these/.test(document.body.textContent),
    hasBrowser:/Stored in this browser/.test(document.body.textContent)
  })`);
  check('EN: удалённых подписей нет', (
    enProfile.hasCache === false && enProfile.hasContacts === false && enProfile.hasBrowser === false
  ), enProfile);
  await residualCheck('notes EN');
  await shot('14-patient-notes-en-1440');
  await evaluate(`(()=>{if(window.hdI18nSetLang)hdI18nSetLang('ru',{silent:true});
    hdDoctorSettingsSave({language:'ru'});return true})()`);
  await sleep(900);

  /* ── 9. Тёмная тема ──────────────────────────────────────────── */
  await evaluate(`(()=>{hdThemeApply('dark');hdDoctorSettingsSave({theme:'dark'});return true})()`);
  await sleep(700);
  const dark = await evaluate(`({
    attr:document.documentElement.getAttribute('data-hd-theme'),
    bg:getComputedStyle(document.body).backgroundColor,
    noteBg:(()=>{const el=document.querySelector('.hd-note');return el?getComputedStyle(el).backgroundColor:null})(),
    contrast:__hdMeasure.contrast('.hd-note-date')
  })`);
  check('тёмная тема: фон #16211B, заметки читаемы', (
    dark.attr === 'dark' && dark.bg === 'rgb(22, 33, 27)'
    && dark.contrast && dark.contrast.ratio >= 4.5
  ), dark);
  await shot('15-patient-notes-dark-ru-1440');

  /* ── 10. 390 / 1024 и отсутствие скролла ─────────────────────── */
  await closePatient();
  await cabinetGo('patients');
  await sleep(600);
  await evaluate(`(()=>{hdThemeApply('light');hdDoctorSettingsSave({theme:'light'});return true})()`);
  await sleep(500);
  for (const width of [1024, 390]) {
    await setViewport(width, width === 390 ? 844 : 900);
    await sleep(500);
    const expected = width <= 700 ? 12.5 : 13.5;
    const small = await evaluate(`({
      overflow:__hdMeasure.overflow(),
      theme:document.documentElement.getAttribute('data-hd-theme'),
      captions:__hdMeasure.fonts(['.hd-cab-table-head','.hd-cab-filter>span','.hd-cab-kicker','.hd-cab-stat small']),
      main:__hdMeasure.font('.hd-cab-cell-patient b')
    })`);
    check(width + ' px светлая: подписи ' + expected + ' px, основной текст 15 px, без горизонтального скролла', (
      small.theme === 'light' && small.overflow.max <= 1
      && small.captions.every(item => item.size != null && Math.abs(item.size - expected) < 0.1)
      && Math.abs(small.main - 15) < 0.6
    ), { overflow: small.overflow, captions: small.captions, main: small.main });
    await shot('16-patients-light-ru-' + width);
  }
  await setViewport(390, 844);
  await openPatient();
  await notesTab();
  const mobileCard = await evaluate(`({
    overflow:__hdMeasure.overflow(),
    cardHead:__hdMeasure.font('.hd-patient-card-head span'),
    noteDate:__hdMeasure.font('.hd-note-date'),
    noteNext:__hdMeasure.font('.hd-note-next'),
    nextWrap:(()=>{const el=document.querySelector('.hd-note-next');
      return el?Math.round(el.getBoundingClientRect().height):null})()
  })`);
  check('390 px: карточка пациента и заметки без горизонтального скролла, подписи не мельче 12.5', (
    mobileCard.overflow.max <= 1 && mobileCard.cardHead >= 12.4
    && mobileCard.noteDate >= 12.4 && mobileCard.noteNext >= 12.4
  ), mobileCard);
  await shot('17-note-card-light-ru-390');

  /* Тёмная тема на тех же ширинах: подписи и пилюля даты не распирают карточку. */
  await evaluate(`(()=>{hdThemeApply('dark');hdDoctorSettingsSave({theme:'dark'});return true})()`);
  await sleep(600);
  const darkMobile = await evaluate(`({
    theme:document.documentElement.getAttribute('data-hd-theme'),
    bg:getComputedStyle(document.body).backgroundColor,
    overflow:__hdMeasure.overflow(),
    noteNext:__hdMeasure.font('.hd-note-next'),
    contrast:__hdMeasure.contrast('.hd-note-next')
  })`);
  check('390 px тёмная: фон #16211B, без скролла, дата приёма читаема', (
    darkMobile.theme === 'dark' && darkMobile.bg === 'rgb(22, 33, 27)'
    && darkMobile.overflow.max <= 1 && darkMobile.noteNext >= 12.4
    && darkMobile.contrast && darkMobile.contrast.ratio >= 4.5
  ), darkMobile);
  await shot('18-note-card-dark-ru-390');
  await setViewport(1024, 900);
  await closePatient();
  await sleep(500);
  const darkTable = await evaluate(`({overflow:__hdMeasure.overflow(),
    kicker:__hdMeasure.font('.hd-cab-kicker'), main:__hdMeasure.font('.hd-cab-cell-patient b')})`);
  check('1024 px тёмная: подписи 13.5 px, без горизонтального скролла', (
    darkTable.overflow.max <= 1 && Math.abs(darkTable.kicker - 13.5) < 0.1
    && Math.abs(darkTable.main - 15) < 0.6
  ), darkTable);
  await shot('19-patients-dark-ru-1024');
  await setViewport(1440, 1000);
  await sleep(500);
  await shot('20-patients-dark-ru-1440');

  /* ── 11. Демо-данные: количество заметок вернулось к исходному ── */
  await evaluate(`(()=>{if(window.hdPatientRefresh)hdPatientRefresh();return true})()`);
  await sleep(400);
  const cleanup = await evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const headers={'Authorization':'Bearer '+(session&&session.token||'')};
    const url='${API}/api/clinician/patients/'+${JSON.stringify(patientId)}+'/notes';
    const list=await fetch(url,{headers}).then(r=>r.json());
    const doomed=(list.notes||[]).filter(note=>String(note.text||'').includes('Проверка v197'));
    for(const note of doomed){
      await fetch(url+'/'+note.id,{method:'DELETE',headers});
    }
    /* Локальный кэш тоже чистим: иначе следующий вход отправит эти заметки
       на сервер снова (миграция localStorage → БД при загрузке вкладки). */
    ['healthdiary_doctor_notes_v1','healthdiary_doctor_notes_queue_v1',
     'healthdiary_doctor_notes_owner_v1'].forEach(key=>localStorage.removeItem(key));
    const final=await fetch(url,{headers}).then(r=>r.json());
    return {removed:doomed.length, notes:(final.notes||[]).length};
  })()`).catch(() => ({removed: -1, notes: -1}));
  check('демо-данные: тестовые заметки удалены, количество совпадает', (
    cleanup.notes === notesBefore
  ), { before: notesBefore, after: cleanup.notes, removed: cleanup.removed });

  /* ── 12. Возврат к исходному виду и reload ───────────────────── */
  await evaluate(`(()=>{hdThemeApply('light');hdI18nSetLang('ru',{silent:true});
    hdFontApply('normal');hdDoctorSettingsSave({theme:'light',language:'ru',fontSize:'normal'});
    return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'финальный reload');
  await evaluate(HELPERS);
  const finalState = await evaluate(`({
    theme:document.documentElement.getAttribute('data-hd-theme'),
    lang:document.documentElement.getAttribute('data-hd-lang'),
    font:document.documentElement.getAttribute('data-hd-font'),
    scale:parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale')),
    body:parseFloat(getComputedStyle(document.body).fontSize),
    overflow:__hdMeasure.overflow(),
    hasVisit:document.body.textContent.indexOf('Следующий приём')>=0
  })`);
  check('итог: light/RU/Обычный после reload, без блоков приёма и скролла', (
    finalState.theme !== 'dark' && finalState.lang !== 'en' && finalState.font === 'normal'
    && Math.abs(finalState.scale - 1) < 0.001 && Math.abs(finalState.body - 15.5) < 0.01
    && finalState.overflow.max <= 1 && finalState.hasVisit === false
  ), finalState);
  await shot('21-patients-final-light-ru-1440');

  const known = consoleErrors.filter(text => !/builder|scoring-engine|app-builder|builder-/.test(text));
  check('в консоли нет новых ошибок кабинета', known.length === 0, known.slice(0, 5));
  log.push('консольные ошибки (всего, включая известные builder-модули): ' + consoleErrors.length);
} finally {
  fs.writeFileSync(
    path.join(OUT, 'report.txt'),
    [...log, '', 'Итог: ' + log.filter(line => line.startsWith('OK')).length + ' OK, '
      + log.filter(line => line.startsWith('FAIL')).length + ' FAIL'].join('\n') + '\n',
    'utf8'
  );
  try { ws && ws.close(); } catch { }
  chrome.kill();
}
