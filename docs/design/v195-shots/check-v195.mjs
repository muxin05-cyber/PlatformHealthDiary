/*
 * Headless-проверка v195: фон кабинета, тёмная тема, английский язык,
 * модалка назначения опроса, «Данные пациента» и профиль врача.
 *
 * Проверяется:
 *   • светлый фон стал темнее и зеленее (#D6E7DA → #ECF5EC), карточки белые;
 *   • тёмная тема: data-hd-theme на <html>, применяется переключателем в
 *     «Настройках → Тема и язык», сохраняется в localStorage и переживает reload;
 *   • английский: переключатель Русский/English, <html lang>, document.title,
 *     перевод сайдбара/шапки/таблицы/профиля/настроек/карточки/модалки,
 *     отсутствие «вспышек» русского текста там, где он переведён;
 *   • контраст текста (WCAG AA 4.5:1) и видимая рамка фокуса в обеих темах;
 *   • горизонтального скролла нет на 1440 / 1024 / 390;
 *   • «Данные пациента» — три группы, пустое значение — компактное «Не указано»;
 *   • профиль врача — форма не шире 840 px и разбита на секции;
 *   • модалка назначения — без декоративного значка, крупный текст, нет
 *     инлайновых font-size:12px;
 *   • в консоли нет ошибок от v195.
 *
 * Запуск: node check-v195.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 * Демо-данные проверка НЕ меняет: назначать опрос и сохранять профиль не нужно.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9346;
const BASE = 'http://127.0.0.1:8765';
const API = 'http://127.0.0.1:8080';

fs.mkdirSync(OUT, { recursive: true });
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v195-chrome');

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

/* Русский текст, оставшийся на видимых экранах английской версии. Сканы
 * копятся по всем экранам: один экран не доказывает перевод кабинета. */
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

async function pressKey(key, modifiers = 0) {
  const map = { Escape: 27, Tab: 9, Enter: 13 };
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code: key, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code: key, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await sleep(220);
}

/* Ширина окна: 1440 по умолчанию, 1024 и 390 — эмуляцией метрик. */
async function setViewport(width, height = 1000) {
  await rpc('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width <= 420
  });
  await sleep(320);
}

async function api(pathname, method = 'GET', body) {
  const payload = body === undefined ? 'undefined' : JSON.stringify(JSON.stringify(body));
  return evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const response=await fetch('${API}${pathname}',{
      method:'${method}',
      headers:{'Authorization':'Bearer '+(session&&session.token||''),'Content-Type':'application/json'},
      body:${payload}
    });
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
    text(selector){
      const element=document.querySelector(selector);
      return element?String(element.textContent||'').trim():null;
    }
  };
})();
true;
`;

const CONTRAST_TARGETS = [
  ['.hd-cab-lead', 'шапка: подзаголовок'],
  ['.hd-cab-panel-hint', 'панель: подсказка'],
  ['.hd-cab-cell-patient > b', 'таблица: имя пациента'],
  ['.hd-cab-cell-email', 'таблица: почта'],
  ['.hd-cab-stat small', 'сводка: подпись'],
  ['.hd-cab-stat em', 'сводка: пояснение'],
  ['.hd-cab-nav-item span', 'навигация'],
  ['.hd-cab-field label', 'профиль: подпись поля'],
  ['.hd-cab-setting-row > span', 'настройки: строка'],
  ['.hd-cab-chip', 'настройки: кнопка темы'],
  ['.hd-cab-panel-head h2', 'заголовок панели'],
  ['.hd-cab-kicker', 'надпись над заголовком']
];
const PATIENT_CONTRAST_TARGETS = [
  ['.hd-patient-hint', 'пациент: подсказка'],
  ['.hd-patient-data-row dt', 'пациент: подпись данных'],
  ['.hd-patient-data-row dd', 'пациент: значение данных'],
  ['.hd-patient-data-row dd.is-empty', 'пациент: пустое значение'],
  ['.hd-patient-data-title', 'пациент: заголовок группы'],
  ['.hd-patient-card-head h3', 'пациент: заголовок карточки'],
  ['.hd-patient-visit-note', 'пациент: пояснение приёма'],
  ['.hd-patient-tab', 'пациент: вкладка'],
  ['.hd-patient-counter b', 'пациент: счётчик'],
  ['.hd-patient-counter small', 'пациент: подпись счётчика']
];

async function contrastReport(targets, label) {
  const measured = await evaluate(`(${JSON.stringify(targets)}).map(([selector,target])=>{
    const result=__hdMeasure.contrast(selector);
    return result?{label:target,ratio:result.ratio}:{label:target,ratio:null};
  })`);
  const found = measured.filter(item => item.ratio != null);
  const low = found.filter(item => item.ratio < 4.5);
  check(label + ': контраст текста ≥ 4.5:1', low.length === 0,
    low.length ? low : found.length + ' элементов');
}

/* Сбор русского текста в английской версии: то, что осталось непереведённым
 * на видимых сейчас экранах. Скрытые секции и данные сервера не считаются. */
const RESIDUAL_SCAN = `(()=>{
  const skip=[
    '[data-hd-i18n-skip]','.hd-note-text','.hd-patient-text','.hd-patient-meds','.hd-patient-tags',
    '.hd-patient-data-row dd:not(.is-empty)','.hd-patient-data-note:not(.is-empty)',
    '.hd-patient-identity-copy h2','.hd-patient-identity-copy p','.hd-patient-survey-main b',
    '.hd-survey-title h3','[data-hd-server-data]',
    '.hd-patient-observation-body > b',
    '.hd-question-head h4','.hd-question-last b','.hd-qbar-label b','.hd-qvalues b','.analytics-v24-library-row b',
    '.access-option b','.hd-cab-cell-patient b','.hd-cab-cell-email','.hd-cab-row-email',
    '.hd-cab-cell-survey b','.hd-cab-cell-survey small','.hd-cab-home-row-copy b',
    '.hd-cab-home-row-survey','#hdHomeName',
    '.hd-cab-active-item-head b',
    '.hd-cab-user-copy b','.hd-cab-profile-copy b','.hd-cab-profile-name b',
    '.hd-cab-user-avatar','.hd-cab-avatar','.hd-cab-row-avatar','.hd-cab-home-row-avatar',
    '.hd-patient-avatar','.hd-patient-visit-date','.hd-cal-day','.hd-cal-title',
    '.hd-qchart-axis span','.hd-patient-chart-tick','.hd-patient-chart-scale-tick'
  ].join(',');
  /* Скрытое сейчас не в счёт: у кабинета несколько экранов в одном DOM. */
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
  const roots=[document.getElementById('analyticsScreen'),document.getElementById('hdPatientScreen'),document.querySelector('.modal-backdrop[data-hd-cabinet-dialog]')]
    .filter(Boolean);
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

async function openPatient() {
  await evaluate(`(()=>{if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    let n=0;while(document.getElementById('hdPatientScreen')&&n<8){
      const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
    }return true})()`);
  await sleep(250);
  await evaluate(`(()=>{const nav=document.querySelector('[data-hd-cab-nav="patients"]');
    if(nav)nav.click();return true})()`);
  await sleep(300);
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

async function cabinetGo(view) {
  await evaluate(`hdCabinetGo(${JSON.stringify(view)})`);
  await sleep(420);
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  await ensureLogin();
  await evaluate(`(()=>{
    const settings=window.hdDoctorSettings?hdDoctorSettings():null;
    if(window.hdThemeApply)hdThemeApply('light');
    if(window.hdI18nSetLang)hdI18nSetLang('ru',{silent:true});
    if(settings)hdDoctorSettingsSave({theme:'light',language:'ru'});
    return true;
  })()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после подготовки');
  await evaluate(HELPERS);

  /* ── 1. Светлая тема, русский ─────────────────────────────────── */
  const light = await evaluate(`({
    theme:document.documentElement.getAttribute('data-hd-theme'),
    lang:document.documentElement.getAttribute('lang'),
    title:document.title,
    nav:[...document.querySelectorAll('.hd-cab-nav-item span')].map(el=>el.textContent),
    h1:document.getElementById('hdCabinetTitle').textContent,
    lead:document.getElementById('hdCabinetLead').textContent,
    bg:getComputedStyle(document.getElementById('analyticsScreen')).backgroundColor,
    image:getComputedStyle(document.getElementById('analyticsScreen')).backgroundImage,
    card:getComputedStyle(document.querySelector('.hd-cab-panel')).backgroundColor
  })`);
  check('светлая тема: атрибут и русский интерфейс', (
    light.theme === 'light' && light.lang === 'ru'
    && light.nav.join('|') === 'Главная|Пациенты|Мои опросы|Настройки'
    && light.h1 === 'Пациенты и прохождения'
    && light.bg === 'rgb(236, 245, 236)' && /linear-gradient\(158deg/.test(light.image)
  ), light);
  check('карточки остались белыми на зелёном фоне', (
    /255, 255, 255/.test(light.card) && light.bg !== 'rgb(255, 255, 255)'
  ), { card: light.card, bg: light.bg });
  await shot('01-patients-light-ru-1440');

  const overflow1440 = await evaluate('__hdMeasure.overflow()');
  check('1440 светлая: горизонтального скролла нет', overflow1440.max <= 1, overflow1440);
  await contrastReport(CONTRAST_TARGETS, 'светлая тема');

  /* ── 2. Профиль врача: ширина и секции ────────────────────────── */
  await cabinetGo('profile');
  const profile = await evaluate(`({
    sections:[...document.querySelectorAll('.hd-cab-form-section h3')].map(el=>el.textContent),
    formWidth:Math.round(document.querySelector('.hd-cab-profile-form').getBoundingClientRect().width),
    panelWidth:Math.round(document.querySelector('#hdProfilePanelProfile .hd-cab-panel').getBoundingClientRect().width),
    columns:getComputedStyle(document.querySelector('.hd-cab-form-grid')).gridTemplateColumns.split(' ').length,
    saveWidth:Math.round(document.querySelector('.hd-cab-primary').getBoundingClientRect().width),
    status:document.getElementById('hdDoctorSaveNote').textContent
  })`);
  check('профиль врача: форма сужена и разбита на секции', (
    profile.formWidth <= 820 && profile.panelWidth <= 850
    && profile.sections.join('|') === 'Личные данные|Клиника|Контакты|О себе'
    && profile.columns === 2
  ), profile);
  check('профиль врача: кнопка сохранения заметная (шире 120 px)', profile.saveWidth >= 120, profile.saveWidth);
  await shot('02-profile-light-ru-1440');

  /* ── 3. Данные пациента: группы ───────────────────────────────── */
  await openPatient();
  const patient = await evaluate(`({
    groups:[...document.querySelectorAll('.hd-patient-data-group .hd-patient-data-title')]
      .map(el=>el.textContent.replace(/\\s+/g,' ').trim()),
    empty:[...document.querySelectorAll('.hd-patient-data-row dd.is-empty')].map(el=>el.textContent),
    emptyNote:(document.querySelector('.hd-patient-data-note.is-empty')||{}).textContent||'',
    legacyBoxes:document.querySelectorAll('.hd-patient-profile-grid .hd-patient-field').length,
    groupHeights:[...document.querySelectorAll('.hd-patient-data-group')].map(el=>Math.round(el.getBoundingClientRect().height))
  })`);
  check('данные пациента: три читаемые группы', (
    patient.groups.length === 3
    && /Основное/.test(patient.groups[0] || '') && /Медицина/.test(patient.groups[1] || '')
    && /Заметки/.test(patient.groups[2] || '') && patient.legacyBoxes === 0
  ), patient);
  check('пустые значения — компактная строка «Не указано»', (
    patient.empty.length > 0 ? patient.empty.every(text => text === 'Не указано') : patient.emptyNote === 'Не указано'
  ), { empty: patient.empty, note: patient.emptyNote });
  await contrastReport(PATIENT_CONTRAST_TARGETS, 'светлая тема, карточка пациента');
  await shot('03-patient-light-ru-1440');

  /* ── 4. Модалка назначения опроса ─────────────────────────────── */
  await evaluate(`(()=>{const button=document.querySelector('[data-hd-patient-assign], [data-hd-obs-assign], [data-hd-surveys-assign]');
    if(button)button.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-cabinet-dialog] [data-hd-assign-favorites]")', 'диалог назначения');
  await sleep(700);
  const assign = await evaluate(`({
    brandText:document.querySelector('[data-hd-cabinet-dialog] .preview-brand').textContent.trim(),
    hasMark:!!document.querySelector('[data-hd-cabinet-dialog] .preview-brand .preview-mark'),
    titleSize:parseFloat(getComputedStyle(document.querySelector('[data-hd-cabinet-dialog] .preview-title')).fontSize),
    optionTitleSize:(()=>{const el=document.querySelector('[data-hd-cabinet-dialog] .access-option b');
      return el?parseFloat(getComputedStyle(el).fontSize):null})(),
    optionMetaSize:(()=>{const el=document.querySelector('[data-hd-cabinet-dialog] .access-option small');
      return el?parseFloat(getComputedStyle(el).fontSize):null})(),
    searchSize:parseFloat(getComputedStyle(document.querySelector('[data-hd-cabinet-dialog] [data-hd-assign-query]')).fontSize),
    searchFont:document.querySelector('[data-hd-cabinet-dialog] [data-hd-assign-query]').getAttribute('style')||'',
    inlineSmallText:(()=>{const nodes=[...document.querySelectorAll('[data-hd-cabinet-dialog] [style*="font-size"]')]
      .map(el=>parseFloat(getComputedStyle(el).fontSize)).filter(size=>size<13);return nodes})(),
    sections:[...document.querySelectorAll('[data-hd-cabinet-dialog] .preview-section-title')].map(el=>el.textContent.trim()),
    status:(document.querySelector('[data-hd-assign-status]')||{}).textContent||''
  })`);
  check('назначение: у заголовка нет декоративного значка', (
    assign.hasMark === false && assign.brandText === 'Назначить опрос'
  ), assign.brandText);
  check('назначение: крупные названия и метаданные карточек', (
    (assign.optionTitleSize == null || assign.optionTitleSize >= 15)
    && (assign.optionMetaSize == null || assign.optionMetaSize >= 12.5)
    && assign.titleSize >= 22
  ), { title: assign.titleSize, option: assign.optionTitleSize, meta: assign.optionMetaSize });
  check('назначение: поиск и подписи не мельче 13 px', (
    assign.searchSize >= 13 && assign.inlineSmallText.length === 0
    && !/font-size:\s*12px/.test(assign.searchFont)
  ), { search: assign.searchSize, inline: assign.inlineSmallText });
  check('назначение: секции «Избранное» и «Глобальный поиск», понятный статус', (
    assign.sections.join('|') === 'Избранное|Глобальный поиск' && /Выберите опрос/.test(assign.status)
  ), { sections: assign.sections, status: assign.status });
  await shot('04-assign-light-ru-1440');

  /* Выбор опроса из избранного: статус «Будет назначено: …». */
  const picked = await evaluate(`(()=>{const option=document.querySelector('[data-hd-cabinet-dialog] .access-option');
    if(!option)return null;option.click();
    return {status:document.querySelector('[data-hd-assign-status]').textContent,
      active:option.classList.contains('active')};})()`);
  check('назначение: выбранный опрос подсвечен, статус говорит, что будет назначено',
    !picked || (/Будет назначено/.test(picked.status) && picked.active === true), picked);
  await pressKey('Escape');
  await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог закрыт по Esc');
  await closePatient();

  /* ── 5. Тёмная тема ───────────────────────────────────────────── */
  await cabinetGo('settings');
  const settingsLight = await evaluate(`({
    themePressed:(document.querySelector('[data-hd-theme-option="dark"]')||{}).getAttribute
      ?document.querySelector('[data-hd-theme-option="dark"]').getAttribute('aria-pressed'):null,
    language:document.getElementById('hdSettingLanguage').value,
    languageOptions:[...document.querySelectorAll('#hdSettingLanguage option')].map(el=>el.value)
  })`);
  check('настройки: переключатели темы и языка на месте',
    settingsLight.languageOptions.join('|') === 'ru|en' && settingsLight.language === 'ru', settingsLight);
  await evaluate(`document.querySelector('[data-hd-theme-option="dark"]').click()`);
  await sleep(400);
  const darkSettings = await evaluate(`({
    theme:document.documentElement.getAttribute('data-hd-theme'),
    colorScheme:document.documentElement.style.colorScheme,
    pressed:document.querySelector('[data-hd-theme-option="dark"]').getAttribute('aria-pressed'),
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').theme,
    bg:getComputedStyle(document.getElementById('analyticsScreen')).backgroundColor,
    card:getComputedStyle(document.querySelector('.hd-cab-panel')).backgroundColor,
    text:getComputedStyle(document.querySelector('.hd-cab-panel-head h2')).color
  })`);
  check('тёмная тема включается и сохраняется', (
    darkSettings.theme === 'dark' && darkSettings.colorScheme === 'dark'
    && darkSettings.pressed === 'true' && darkSettings.saved === 'dark'
    && /34, 51, 42/.test(darkSettings.card) && /22, 33, 27/.test(darkSettings.bg)
  ), darkSettings);
  await shot('05-settings-dark-ru-1440');

  const contrastDark = await evaluate(`(${JSON.stringify(CONTRAST_TARGETS)}).map(([selector,target])=>{
    const result=__hdMeasure.contrast(selector);
    return result?{label:target,ratio:result.ratio}:{label:target,ratio:null};
  })`);
  const lowDark = contrastDark.filter(item => item.ratio != null && item.ratio < 4.5);
  check('тёмная тема: контраст текста ≥ 4.5:1', lowDark.length === 0, lowDark.length ? lowDark : contrastDark.length + ' элементов');

  /* Фокус с клавиатуры: Tab с кнопки «Светлая» переводит фокус на «Тёмная»,
     и у неё должна быть видимая рамка (:focus-visible), а не только тень. */
  await evaluate(`document.querySelector('[data-hd-theme-option="light"]').focus()`);
  await pressKey('Tab');
  const focusRing = await evaluate(`(()=>{
    const el=document.activeElement;
    if(!el)return null;
    const style=getComputedStyle(el);
    return {
      theme:el.hasAttribute('data-hd-theme-option'),
      focusVisible:el.matches(':focus-visible'),
      outline:style.outlineStyle+' '+style.outlineWidth,
      color:style.outlineColor
    };
  })()`);
  check('настройки: клавиатурный фокус даёт видимую рамку', (
    focusRing && focusRing.theme === true && focusRing.focusVisible === true
    && /solid/.test(focusRing.outline) && parseFloat(focusRing.outline.split(' ')[1]) >= 2
  ), focusRing);

  await cabinetGo('patients');
  await shot('06-patients-dark-ru-1440');
  const overflowDark = await evaluate('__hdMeasure.overflow()');
  check('1440 тёмная: горизонтального скролла нет', overflowDark.max <= 1, overflowDark);

  await cabinetGo('profile');
  await shot('07-profile-dark-ru-1440');

  await openPatient();
  await shot('08-patient-dark-ru-1440');
  const darkPatient = await evaluate(`({
    card:getComputedStyle(document.querySelector('.hd-patient-card')).backgroundColor,
    group:getComputedStyle(document.querySelector('.hd-patient-data-group')).backgroundColor,
    title:getComputedStyle(document.querySelector('.hd-patient-data-title')).color
  })`);
  check('тёмная тема доходит до карточки пациента и «Данных пациента»', (
    /34, 51, 42|31, 47, 38/.test(darkPatient.card) && /31, 47, 38|34, 51, 42/.test(darkPatient.group)
  ), darkPatient);
  await contrastReport(PATIENT_CONTRAST_TARGETS, 'тёмная тема, карточка пациента');

  await evaluate(`(()=>{const button=document.querySelector('[data-hd-patient-assign], [data-hd-obs-assign], [data-hd-surveys-assign]');
    if(button)button.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-cabinet-dialog] [data-hd-assign-favorites]")', 'диалог назначения в тёмной теме');
  await sleep(650);
  await shot('09-assign-dark-ru-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог закрыт');
  await closePatient();

  /* ── 6. Английский язык ───────────────────────────────────────── */
  await cabinetGo('settings');
  await evaluate(`(()=>{const select=document.getElementById('hdSettingLanguage');
    select.value='en';select.dispatchEvent(new Event('change'));return true})()`);
  await sleep(700);
  const english = await evaluate(`({
    lang:document.documentElement.getAttribute('data-hd-lang'),
    htmlLang:document.documentElement.getAttribute('lang'),
    title:document.title,
    nav:[...document.querySelectorAll('.hd-cab-nav-item span')].map(el=>el.textContent),
    h1:document.getElementById('hdCabinetTitle').textContent,
    lead:document.getElementById('hdCabinetLead').textContent,
    settingsTitle:[...document.querySelectorAll('#hdProfilePanelSettings h2')].map(el=>el.textContent),
    themeChips:[...document.querySelectorAll('[data-hd-theme-option]')].map(el=>el.textContent),
    language:document.getElementById('hdSettingLanguage').value,
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').language
  })`);
  check('английский: атрибуты, <html lang>, заголовок окна', (
    english.lang === 'en' && english.htmlLang === 'en' && english.saved === 'en'
    && /Cabinet settings — HealthDiary/.test(english.title)
    && !/[А-Яа-яЁё]/.test(english.title)
  ), english);
  check('английский: сайдбар, шапка, настройки', (
    english.nav.join('|') === 'Home|Patients|My surveys|Settings'
    && english.h1 === 'Cabinet settings'
    && /Notifications, appearance and the doctor account/.test(english.lead)
    && english.settingsTitle.indexOf('Theme and language') >= 0
    && english.themeChips.join('|') === 'Light|Dark'
    && english.language === 'en'
  ), english);
  await shot('10-settings-dark-en-1440');
  await residualCheck('настройки');

  /* «Мои опросы»: избранное и глобальный поиск. */
  await cabinetGo('library');
  await waitFor('!!document.querySelector("#hdCabinetLibraryList [data-hd-library-row], #hdCabinetLibrary [data-hd-library-row], #hdCabinetLibraryList")', 'библиотека');
  await sleep(900);
  const libraryEnglish = await evaluate(`({
    tabs:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')].map(el=>el.textContent),
    hint:(document.getElementById('hdCabinetLibraryHint')||{}).textContent||'',
    title:(document.querySelector('#hdCabinetLibrary .analytics-v24-panel-head h2')||{}).textContent||'',
    rows:document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row').length
  })`);
  check('английский: «Мои опросы» (избранное и поиск)', (
    /Favourites/.test(libraryEnglish.tabs.join('|'))
    && /Global search/.test(libraryEnglish.tabs.join('|'))
    && libraryEnglish.title === 'Favourites and available surveys'
  ), libraryEnglish);
  await shot('10b-library-dark-en-1440');
  await residualCheck('мои опросы');

  await cabinetGo('patients');
  const patientsEnglish = await evaluate(`({
    heads:[...document.querySelectorAll('.hd-cab-table-head > span')].map(el=>el.textContent).filter(Boolean),
    searchPlaceholder:document.getElementById('clientSearch').getAttribute('placeholder'),
    statusPills:[...document.querySelectorAll('.hd-cab-pill')].map(el=>el.textContent).slice(0,3),
    home:document.getElementById('hdCabinetTitle').textContent
  })`);
  check('английский: таблица пациентов и поиск', (
    patientsEnglish.heads.join('|').indexOf('Patient|Email|Latest passage|Status') >= 0
    && /Name, surname or email/.test(patientsEnglish.searchPlaceholder)
  ), patientsEnglish);
  await shot('11-patients-dark-en-1440');
  await residualCheck('пациенты');

  await cabinetGo('home');
  const homeEnglish = await evaluate(`({
    status:document.getElementById('hdHomeStatus').textContent,
    stats:[...document.querySelectorAll('.hd-cab-stat small')].map(el=>el.textContent),
    panels:[...document.querySelectorAll('.hd-cab-home-panel h2')].map(el=>el.textContent),
    title:document.getElementById('hdCabinetTitle').textContent
  })`);
  check('английский: главная (рабочий день)', (
    homeEnglish.title === 'Home'
    && homeEnglish.stats.join('|') === 'Total patients|Surveys passed|Completed|Active now'
    && homeEnglish.panels.join('|') === 'Needs attention|Recent results'
  ), homeEnglish);
  await shot('12-home-dark-en-1440');
  await residualCheck('главная');

  await cabinetGo('profile');
  const profileEnglish = await evaluate(`({
    sections:[...document.querySelectorAll('.hd-cab-form-section h3')].map(el=>el.textContent),
    note:document.querySelector('#hdProfilePanelProfile .hd-cab-panel-note').textContent,
    save:document.querySelector('.hd-cab-primary').textContent,
    status:document.getElementById('hdDoctorSaveNote').textContent
  })`);
  check('английский: профиль врача', (
    profileEnglish.sections.join('|') === 'Personal details|Clinic|Contacts|About'
    && profileEnglish.save === 'Save profile'
    && /Server · local cache/.test(profileEnglish.note)
  ), profileEnglish);
  await shot('13-profile-dark-en-1440');
  await residualCheck('профиль');

  await openPatient();
  const patientEnglish = await evaluate(`({
    tabs:[...document.querySelectorAll('[data-hd-patient-tab]')].map(el=>el.textContent),
    groups:[...document.querySelectorAll('.hd-patient-data-title')].map(el=>el.textContent.trim()),
    rows:[...document.querySelectorAll('.hd-patient-data-row dt')].map(el=>el.textContent),
    empty:(document.querySelector('.hd-patient-data-row dd.is-empty')||{}).textContent||'',
    assignButton:(document.querySelector('[data-hd-patient-assign]')||{}).textContent||''
  })`);
  check('английский: карточка пациента и данные', (
    patientEnglish.tabs.join('|') === 'Overview|Surveys|Notes'
    && patientEnglish.groups.length === 3
    && /Basics/.test(patientEnglish.groups[0] || '') && /Medical/.test(patientEnglish.groups[1] || '')
    && patientEnglish.rows.indexOf('Age') >= 0 && patientEnglish.rows.indexOf('Allergies') >= 0
  ), patientEnglish);
  await shot('14-patient-dark-en-1440');
  await residualCheck('карточка пациента: обзор');

  /* Вкладка «Опросы»: карточки опросов и статусы. */
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="surveys"]');
    if(tab)tab.click();return true})()`);
  await sleep(800);
  const surveysEnglish = await evaluate(`({
    cards:document.querySelectorAll('[data-hd-patient-survey]').length,
    hint:(document.querySelector('.hd-patient-hint')||{}).textContent||'',
    statuses:[...document.querySelectorAll('.hd-patient-status')].map(el=>el.textContent).slice(0,3)
  })`);
  check('английский: вкладка «Опросы»', (
    surveysEnglish.cards > 0 && /One survey — one card/.test(surveysEnglish.hint)
  ), surveysEnglish);
  await shot('15-surveys-dark-en-1440');
  await residualCheck('вкладка опросы');

  /* Экран опроса: шапка, календарь, динамика по вопросам. */
  await evaluate(`(()=>{const card=document.querySelector('[data-hd-patient-survey]');
    if(card)card.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-survey-calendar]")', 'экран опроса');
  await sleep(1400);
  const surveyScreenEnglish = await evaluate(`({
    calendar:(document.querySelector('.hd-cal-kicker')||{}).textContent||'',
    month:(document.querySelector('.hd-cal-title')||{}).textContent||'',
    weekdays:[...document.querySelectorAll('.hd-cal-week span')].map(el=>el.textContent),
    legend:[...document.querySelectorAll('.hd-cal-legend span')].map(el=>el.textContent).join('|'),
    stats:[...document.querySelectorAll('.hd-patient-stat small')].map(el=>el.textContent),
    dynamics:(document.querySelector('.hd-patient-card-head span')||{}).textContent||''
  })`);
  check('английский: экран опроса и календарь', (
    surveyScreenEnglish.calendar === 'PASSAGE CALENDAR'
    && /[A-Z][a-z]+ \d{4}/.test(surveyScreenEnglish.month)
    && surveyScreenEnglish.weekdays.join('|') === 'Mon|Tue|Wed|Thu|Fri|Sat|Sun'
    && /No passage/.test(surveyScreenEnglish.legend)
  ), surveyScreenEnglish);
  await shot('15b-survey-screen-dark-en-1440');
  await residualCheck('экран опроса');

  /* Журнал прохождений. */
  const journalOpened = await evaluate(`(()=>{const button=document.querySelector('[data-hd-survey-journal]');
    if(!button)return false;button.click();return true})()`);
  if (journalOpened) {
    await sleep(900);
    await shot('15c-journal-dark-en-1440');
    await residualCheck('журнал');
    await evaluate(`(()=>{const back=document.querySelector('[data-hd-patient-back]');if(back)back.click();return true})()`);
    await sleep(700);
  }

  /* Вкладка «Заметки» и диалог заметки. */
  await evaluate(`(()=>{const back=document.querySelector('[data-hd-patient-back]');if(back)back.click();return true})()`);
  await sleep(700);
  const notesTabOpened = await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="notes"]');
    if(!tab)return false;tab.click();return true})()`);
  if (notesTabOpened) {
    await sleep(800);
    await shot('15d-notes-dark-en-1440');
    await residualCheck('заметки');
    const noteDialog = await evaluate(`(()=>{const button=document.querySelector('[data-hd-note-add]');
      if(!button)return false;button.click();return true})()`);
    if (noteDialog) {
      await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки');
      await sleep(300);
      await shot('15e-note-dialog-dark-en-1440');
      await residualCheck('диалог заметки');
      await pressKey('Escape');
      await waitFor('!document.querySelector("#hdNoteText")', 'диалог заметки закрыт');
    }
    await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="overview"]');
      if(tab)tab.click();return true})()`);
    await sleep(500);
  }

  await evaluate(`(()=>{const button=document.querySelector('[data-hd-patient-assign], [data-hd-obs-assign], [data-hd-surveys-assign]');
    if(button)button.click();return true})()`);
  const dialogOpened = await evaluate(`!!document.querySelector('[data-hd-cabinet-dialog] [data-hd-assign-favorites]')`);
  if (dialogOpened) {
    await sleep(650);
    const assignEnglish = await evaluate(`({
      brand:document.querySelector('[data-hd-cabinet-dialog] .preview-brand').textContent.trim(),
      sections:[...document.querySelectorAll('[data-hd-cabinet-dialog] .preview-section-title')].map(el=>el.textContent.trim()),
      status:document.querySelector('[data-hd-assign-status]').textContent,
      button:document.querySelector('[data-hd-assign-go]').textContent
    })`);
    check('английский: модалка назначения', (
      assignEnglish.brand === 'Assign a survey'
      && assignEnglish.sections.join('|') === 'Favourites|Global search'
      && assignEnglish.button === 'Assign selected'
    ), assignEnglish);
    await shot('16-assign-dark-en-1440');
    await residualCheck('диалог назначения');
    await pressKey('Escape');
    await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог закрыт');
  }

  /* Остатки русского в английском интерфейсе — по всем экранам сразу. */
  check('английский: переведён весь видимый кабинет (кроме данных сервера)',
    residualAll.size === 0, [...residualAll].slice(0, 15));
  log.push('INFO непереведённых строк в EN: ' + residualAll.size);

  await closePatient();

  /* ── 7. Светлая тема + английский ─────────────────────────────── */
  await cabinetGo('settings');
  await evaluate(`document.querySelector('[data-hd-theme-option="light"]').click()`);
  await sleep(400);
  await shot('17-settings-light-en-1440');
  await cabinetGo('patients');
  await shot('18-patients-light-en-1440');

  /* ── 8. Адаптив: 1024 и 390, обе темы ─────────────────────────── */
  await setViewport(1024, 900);
  await sleep(400);
  const overflow1024 = await evaluate('__hdMeasure.overflow()');
  check('1024 светлая (EN): горизонтального скролла нет', overflow1024.max <= 1, overflow1024);
  await shot('19-patients-light-en-1024');

  await cabinetGo('settings');
  await shot('20-settings-light-en-1024');

  await setViewport(390, 844);
  await sleep(400);
  const overflow390 = await evaluate('__hdMeasure.overflow()');
  check('390 светлая (EN): горизонтального скролла нет', overflow390.max <= 1, overflow390);
  await shot('21-settings-light-en-390');

  await cabinetGo('patients');
  await shot('22-patients-light-en-390');

  await evaluate(`document.querySelector('[data-hd-theme-option="dark"]')&&document.querySelector('[data-hd-theme-option="dark"]').click()`);
  await sleep(350);
  await cabinetGo('settings');
  await evaluate(`document.querySelector('[data-hd-theme-option="dark"]').click()`);
  await sleep(400);
  const overflow390dark = await evaluate('__hdMeasure.overflow()');
  check('390 тёмная: горизонтального скролла нет', overflow390dark.max <= 1, overflow390dark);
  await shot('23-settings-dark-en-390');

  await openPatient();
  const patient390 = await evaluate(`(()=>({
    overflow:__hdMeasure.overflow(),
    columns:getComputedStyle(document.querySelector('.hd-patient-data')).gridTemplateColumns.split(' ').length,
    rows:document.querySelectorAll('.hd-patient-data-row').length
  }))()`);
  check('390: «Данные пациента» в одну колонку и без скролла', (
    patient390.columns === 1 && patient390.overflow.max <= 1
  ), patient390);
  await shot('24-patient-dark-en-390');
  await closePatient();

  /* Возврат к 1440 для проверки сохранности настроек. */
  await setViewport(1440, 1000);

  /* ── 9. Reload: тема и язык сохранены ─────────────────────────── */
  await rpc('Page.addScriptToEvaluateOnNewDocument', {
    source: `document.addEventListener('DOMContentLoaded',()=>{window.__hdThemeAtDCL=document.documentElement.getAttribute('data-hd-theme');});`
  });
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload');
  await sleep(500);
  const afterReload = await evaluate(`({
    theme:document.documentElement.getAttribute('data-hd-theme'),
    atDcl:window.__hdThemeAtDCL,
    lang:document.documentElement.getAttribute('data-hd-lang'),
    nav:[...document.querySelectorAll('.hd-cab-nav-item span')].map(el=>el.textContent),
    title:document.title,
    language:document.getElementById('hdSettingLanguage').value
  })`);
  check('reload сохраняет тёмную тему и английский', (
    afterReload.theme === 'dark' && afterReload.lang === 'en'
    && afterReload.nav.join('|') === 'Home|Patients|My surveys|Settings'
    && afterReload.language === 'en' && afterReload.atDcl === 'dark'
  ), afterReload);
  await shot('25-patients-dark-en-reload-1440');

  /* ── 10. Русская версия не сломана ────────────────────────────── */
  await cabinetGo('settings');
  await evaluate(`(()=>{const select=document.getElementById('hdSettingLanguage');
    select.value='ru';select.dispatchEvent(new Event('change'));return true})()`);
  await sleep(700);
  const backToRussian = await evaluate(`({
    lang:document.documentElement.getAttribute('data-hd-lang'),
    nav:[...document.querySelectorAll('.hd-cab-nav-item span')].map(el=>el.textContent),
    settingsTitle:[...document.querySelectorAll('#hdProfilePanelSettings h2')].map(el=>el.textContent),
    themeChips:[...document.querySelectorAll('[data-hd-theme-option]')].map(el=>el.textContent),
    language:document.getElementById('hdSettingLanguage').value,
    hidden:(()=>{const select=document.getElementById('hdSettingLanguage');
      return getComputedStyle(select).display;})(),
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').language
  })`);
  check('возврат к русскому: интерфейс снова русский', (
    backToRussian.lang === 'ru'
    && backToRussian.nav.join('|') === 'Главная|Пациенты|Мои опросы|Настройки'
    && backToRussian.settingsTitle.indexOf('Тема и язык') >= 0
    && backToRussian.themeChips.join('|') === 'Светлая|Тёмная'
    && backToRussian.language === 'ru' && backToRussian.saved === 'ru'
  ), backToRussian);
  await shot('26-settings-dark-ru-back-1440');

  /* Вернуть светлую тему: после прогона в браузере не должно остаться тёмной. */
  await evaluate(`document.querySelector('[data-hd-theme-option="light"]').click()`);
  await sleep(300);

  /* ── 11. Демо-данные и ошибки консоли ─────────────────────────── */
  const health = await api('/api/clinician/patients');
  check('демо-данные пациента читаются', (
    health.status === 200 && Array.isArray(health.json) && health.json.length > 0
  ), { status: health.status, patients: Array.isArray(health.json) ? health.json.length : null });

  /*
   * Известный шум builder-модулей на analytics.html (renderList без canvas,
   * v186 и раньше) считается отдельной строкой INFO и прогон не валит.
   */
  const knownBuilderNoise = text => /app-builder-core\.js|builder-connection-routing\.js|builder-section-frame\.js|builder-interaction-polish\.js/.test(text)
    && /Cannot set properties of null|Cannot read properties of null/.test(text);
  const ignored = consoleErrors.filter(knownBuilderNoise);
  const errors = consoleErrors.filter(text => !knownBuilderNoise(text)
    && !/favicon|net::ERR_INTERNET_DISCONNECTED|Failed to fetch|ERR_NETWORK_CHANGED/.test(text));
  check('в консоли нет ошибок JS от v195', errors.length === 0, errors.slice(0, 5));
  log.push('INFO известных ошибок builder-модулей на analytics.html: ' + ignored.length + ' (не v195)');

  log.push('');
  log.push('Итог: ' + log.filter(line => line.startsWith('OK')).length + ' OK, '
    + log.filter(line => line.startsWith('FAIL')).length + ' FAIL');
} catch (error) {
  check('прогон без исключений', false, String(error && error.message || error));
  log.push('EXCEPTION: ' + (error && error.stack || error));
} finally {
  fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n', 'utf8');
  console.log(log.join('\n'));
  try { chrome.kill(); } catch { /* уже закрыт */ }
}
