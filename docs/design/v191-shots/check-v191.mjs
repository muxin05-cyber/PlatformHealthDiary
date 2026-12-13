/*
 * Headless-проверка v191: рабочий день на «Главной» (очередь внимания и
 * последние результаты), вкладки карточки пациента «Обзор / Опросы / Заметки»,
 * локальные заметки и следующий приём (localStorage), возврат «Опрос → Назад»,
 * 390/768/1440 без горизонтального скролла, focus trap/Esc.
 * Запуск: node check-v191.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 * Демо-данные не изменяются: фейковые пациенты и заметки живут только в
 * памяти страницы/в localStorage профиля headless-браузера.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9343;
const BASE = 'http://127.0.0.1:8765';

fs.mkdirSync(OUT, { recursive: true });
const profile = path.join(process.env.TEMP, 'hd-v191-chrome');

const chrome = spawn(CHROME, [
  '--headless=new',
  '--disable-gpu',
  '--no-first-run',
  '--no-default-browser-check',
  '--hide-scrollbars',
  '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT,
  '--user-data-dir=' + profile,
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
      // страница могла перезагружаться — просто повторяем
    }
    await sleep(150);
  }
  throw new Error('таймаут ожидания: ' + label);
}

async function navigate(url) {
  await rpc('Page.navigate', { url });
  await sleep(800);
}

async function shot(name) {
  /* Тост и фокус-ринг от программных кликов не должны попадать в кадр. */
  await evaluate(`(()=>{const toast=document.getElementById('toast');if(toast)toast.classList.remove('show');
    if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();return true})()`);
  await sleep(120);
  const result = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name + '.png'), Buffer.from(result.data, 'base64'));
  log.push('screenshot: ' + name + '.png');
}

async function metrics(width, height) {
  await rpc('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width < 700
  });
  await sleep(350);
}

function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

async function pressKey(key, modifiers = 0) {
  const map = { Escape: 27, Tab: 9, ArrowRight: 39, ArrowLeft: 37, Home: 36, End: 35 };
  const code = key;
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await sleep(250);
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
  await sleep(500);
}

async function reloadAnalytics() {
  await navigate(BASE + '/analytics.html');
  try {
    await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload', 9000);
  } catch {
    await ensureLogin();
    return;
  }
  await sleep(400);
}

async function gotoHome() {
  await evaluate(`(()=>{if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    hdCabinetGo('home');return true})()`);
  await waitFor('!document.getElementById("hdCabinetHome").hidden', 'главная');
  await sleep(300);
}

async function closePatient() {
  await evaluate(`(()=>{if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    let n=0;while(document.getElementById('hdPatientScreen')&&n<8){
      const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
    }return !document.getElementById('hdPatientScreen')})()`);
  await sleep(250);
}

async function openPatientFromList() {
  await closePatient();
  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await sleep(300);
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'строки пациентов');
  await evaluate('document.querySelector(".analytics-client-row").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-tab]")', 'вкладки пациента');
  await waitFor('!!document.querySelector("[data-hd-patient-panel]")', 'панель обзора');
  await sleep(500);
}

async function selectTab(key) {
  await evaluate(`(()=>{const b=document.querySelector('[data-hd-patient-tab="${key}"]');
    if(b){b.click();if(b.blur)b.blur();}return true})()`);
  await sleep(400);
  await waitFor(`!!document.querySelector('[data-hd-patient-panel="${key}"]')`, 'вкладка ' + key);
}

async function noHorizontalScroll() {
  return evaluate(`(()=>{
    const de=document.documentElement;
    const screen=document.getElementById('hdPatientScreen');
    const body=document.querySelector('[data-hd-patient-body]');
    const bar=document.querySelector('[data-hd-patient-tabsbar]');
    return {
      viewport:window.innerWidth,
      doc:de.scrollWidth,
      screen:screen?screen.scrollWidth:null,
      screenClient:screen?screen.clientWidth:null,
      body:body?body.scrollWidth:null,
      bodyClient:body?body.clientWidth:null,
      bar:bar?bar.scrollWidth:null,
      barClient:bar?bar.clientWidth:null
    };
  })()`);
}

function fits(scroll, client) {
  return scroll == null || client == null || scroll <= client + 1;
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  await ensureLogin();
  await evaluate(`(()=>{
    localStorage.removeItem('healthdiary_doctor_notes_v1');
    localStorage.removeItem('healthdiary_doctor_visits_v1');
    return true;
  })()`);

  // ── 1. Главная: два списка вместо таблицы ───────────────────────
  await gotoHome();
  const home = await evaluate(`(()=>{
    const rows=sel=>[...document.querySelectorAll(sel+' .hd-cab-home-row')].map(row=>({
      name:(row.querySelector('.hd-cab-home-row-copy b')||{}).textContent||'',
      survey:(row.querySelector('.hd-cab-home-row-copy small:not(.hd-cab-home-row-reason)')||{}).textContent||'',
      reason:(row.querySelector('.hd-cab-home-row-reason')||{}).textContent||'',
      status:(row.querySelector('.hd-cab-pill')||{}).textContent||'',
      statusClass:(row.querySelector('.hd-cab-pill')||{}).className||'',
      date:(row.querySelector('.hd-cab-home-row-side em')||{}).textContent||'',
      label:row.getAttribute('aria-label')||''
    }));
    return {
      greeting:(document.getElementById('hdHomeName')||{}).textContent||'',
      status:(document.getElementById('hdHomeStatus')||{}).textContent||'',
      attentionTitle:(document.getElementById('hdHomeAttentionTitle')||{}).textContent||'',
      resultsTitle:(document.getElementById('hdHomeResultsTitle')||{}).textContent||'',
      attention:rows('#hdHomeAttentionList'),
      results:rows('#hdHomeResultsList'),
      attentionEmpty:(document.querySelector('#hdHomeAttentionList .hd-cab-empty')||{}).textContent||'',
      resultsEmpty:(document.querySelector('#hdHomeResultsList .hd-cab-empty')||{}).textContent||'',
      homeRows:document.querySelectorAll('#hdCabinetHome .analytics-client-row').length,
      homeTable:!!document.querySelector('#hdCabinetHome .hd-cab-table'),
      quick:[...document.querySelectorAll('.hd-cab-home-action')].map(b=>b.textContent.trim()),
      stats:[...document.querySelectorAll('.hd-cab-stat strong')].map(el=>el.textContent)
    };
  })()`);
  const realPatients = await evaluate(`(()=>(Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[]).map(p=>({
    name:String(p.displayName||''),
    code:String(p.lastSurveyStatusCode||'').toLowerCase(),
    stamp:p.lastActivityAt?new Date(p.lastActivityAt).getTime():0,
    total:Number(p.total)||0
  })))()`);
  const now = Date.now();
  const expectedAttention = realPatients.filter(p => p.code !== 'completed' || !p.stamp
    || now - p.stamp > 7 * 24 * 60 * 60 * 1000);
  const expectedResults = realPatients.filter(p => p.code === 'completed');

  check('главная: приветствие и статус с очередью', /Здравствуйте/.test(await evaluate(`document.querySelector('.hd-cab-home-hello').textContent`))
    && /Требуют внимания:/.test(home.status), home.status);
  check('главная: два списка «Требуют внимания» и «Последние результаты»',
    home.attentionTitle === 'Требуют внимания' && home.resultsTitle === 'Последние результаты', {
      attention: home.attentionTitle, results: home.resultsTitle
    });
  check('главная: быстрые действия и счётчики на месте',
    home.quick.length >= 3 && home.quick[0].indexOf('Найти пациента') >= 0
    && home.stats.length === 4, { quick: home.quick, stats: home.stats });
  check('главная не дублирует таблицу пациентов',
    home.homeRows === 0 && home.homeTable === false, { rows: home.homeRows, table: home.homeTable });

  const attentionNames = home.attention.map(row => row.name).sort();
  const resultsNames = home.results.map(row => row.name).sort();
  check('внимание: списки совпадают с правилом 7 дней/незавершённости',
    JSON.stringify(attentionNames) === JSON.stringify(expectedAttention.map(p => p.name).sort())
    && JSON.stringify(resultsNames) === JSON.stringify(expectedResults.map(p => p.name).sort()), {
      attention: attentionNames, expectedAttention: expectedAttention.map(p => p.name),
      results: resultsNames, expectedResults: expectedResults.map(p => p.name)
    });
  check('внимание: строка = имя, последний опрос, дата, статус',
    home.attention.every(row => row.name && row.survey && row.status
      && (!row.date || /[.:]/.test(row.date)) && row.label.indexOf('Пациент') >= 0),
    home.attention.slice(0, 2));
  check('внимание: у каждого пациента причина внимания',
    home.attention.every(row => row.reason && /не завершено|больше 7 дней|нет прохождений|неизвестен/.test(row.reason)),
    home.attention.map(row => row.reason));
  check('результаты: только завершённые прохождения с датой',
    home.results.length === 0
      ? /Пока нет завершённых прохождений/.test(home.resultsEmpty)
      : home.results.every(row => /is-done/.test(row.statusClass) && row.status === 'Завершён' && row.date),
    home.results.length ? home.results : home.resultsEmpty);
  await shot('01-home-1440');

  // Рендер-проверка «последних результатов» на синтетических данных:
  // в демо-БД последнее прохождение не завершено, сервер не меняем.
  const fake = await evaluate(`(()=>{
    const list=[
      {patientId:'v191-old',displayName:'Архивный Пациент',total:3,completed:2,
       lastSurveyTitle:'Дневник давления',lastSurveyStatusCode:'completed',
       lastActivityAt:'2026-10-01T10:00:00Z'},
      {patientId:'v191-active',displayName:'Активный Пациент',total:4,completed:1,
       lastSurveyTitle:'Опрос самочувствия',lastSurveyStatusCode:'active',
       lastActivityAt:'2026-10-28T10:00:00Z'},
      {patientId:'v191-done',displayName:'Свежий Результат',total:2,completed:2,
       lastSurveyTitle:'Опрос сна',lastSurveyStatusCode:'completed',
       lastActivityAt:'2026-10-29T08:00:00Z'}
    ];
    hdCabinetRenderHome(list,{loading:false,error:''});
    const rows=sel=>[...document.querySelectorAll(sel+' .hd-cab-home-row')].map(row=>({
      name:(row.querySelector('.hd-cab-home-row-copy b')||{}).textContent||'',
      reason:(row.querySelector('.hd-cab-home-row-reason')||{}).textContent||''
    }));
    const attention=rows('#hdHomeAttentionList');
    const results=rows('#hdHomeResultsList');
    window.__hdOpenFromHome=null;
    window.__hdOpenOrig=hdClinicianOpenPatient;
    hdClinicianOpenPatient=function(patient){window.__hdOpenFromHome=patient&&patient.patientId};
    const first=document.querySelector('#hdHomeResultsList .hd-cab-home-row');
    if(first)first.click();
    const clicked=window.__hdOpenFromHome;
    hdClinicianOpenPatient=window.__hdOpenOrig;
    hdCabinetRenderHome(Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[],{loading:false,error:''});
    return {attention,results,clicked};
  })()`);
  check('внимание: завершённое, но старое прохождение попадает по правилу 7 дней',
    fake.attention.some(row => row.name === 'Архивный Пациент' && /больше 7 дней/.test(row.reason))
    && fake.attention.some(row => row.name === 'Активный Пациент' && /не завершено/.test(row.reason))
    && !fake.attention.some(row => row.name === 'Свежий Результат'), fake.attention);
  check('результаты: свежее завершённое прохождение в списке и открывает пациента',
    fake.results.some(row => row.name === 'Свежий Результат') && fake.clicked === 'v191-done',
    { results: fake.results, clicked: fake.clicked });

  // ── 2. Карточка пациента: вкладки ───────────────────────────────
  await openPatientFromList();
  const patientKey = await evaluate('String(__hdPatientState.patient.patientId)');
  const tabs = await evaluate(`(()=>{
    const list=document.querySelector('.hd-patient-tabs');
    const buttons=[...document.querySelectorAll('[data-hd-patient-tab]')];
    const panel=document.querySelector('[data-hd-patient-panel]');
    return {
      barHidden:document.querySelector('[data-hd-patient-tabsbar]').hidden,
      listRole:list?list.getAttribute('role'):null,
      listLabel:list?list.getAttribute('aria-label'):null,
      roles:buttons.map(b=>b.getAttribute('role')),
      labels:buttons.map(b=>b.textContent.trim()),
      selected:buttons.map(b=>b.getAttribute('aria-selected')),
      tabindex:buttons.map(b=>b.tabIndex),
      controls:buttons.map(b=>b.getAttribute('aria-controls')),
      panelRole:panel?panel.getAttribute('role'):null,
      panelTab:panel?panel.getAttribute('data-hd-patient-panel'):null,
      panelLabel:panel?panel.getAttribute('aria-labelledby'):null,
      hasPanels:buttons.every(b=>b.id && b.getAttribute('aria-controls') === 'hdPatientTab-' + b.getAttribute('data-hd-patient-tab')),
      headerActions:[...document.querySelectorAll('.hd-patient-actions button')].map(b=>b.textContent.trim()),
      overviewHasSurveys:!!document.querySelector('[data-hd-patient-panel] [data-hd-patient-surveys]'),
      overviewHasProfile:!!document.querySelector('[data-hd-patient-panel] [data-hd-patient-profile]'),
      overviewHasVisit:!!document.querySelector('[data-hd-patient-panel] [data-hd-patient-visit-card]'),
      overviewHasObservation:!!document.querySelector('[data-hd-patient-panel] [data-hd-patient-observation]'),
      noteBtn:document.querySelectorAll('[data-hd-patient-note]').length
    };
  })()`);
  check('карточка: три вкладки Обзор / Опросы / Заметки',
    tabs.labels.join('|') === 'Обзор|Опросы|Заметки' && tabs.roles.every(r => r === 'tab')
    && tabs.listRole === 'tablist', tabs);
  check('карточка: ARIA tabs — selected/tabindex/controls/panel',
    tabs.selected.join('|') === 'true|false|false' && tabs.tabindex.join('|') === '0|-1|-1'
    && tabs.panelRole === 'tabpanel' && tabs.panelTab === 'overview'
    && tabs.panelLabel === 'hdPatientTabBtn-overview' && tabs.hasPanels, tabs);
  check('обзор: профиль, следующий приём и наблюдение; списка всех опросов нет',
    tabs.overviewHasProfile && tabs.overviewHasVisit && tabs.overviewHasObservation
    && tabs.overviewHasSurveys === false, tabs);
  check('шапка: Провести опрос / Назначить опрос / Заметка',
    tabs.headerActions.join('|') === 'Провести опрос|Назначить опрос|Заметка' && tabs.noteBtn === 1,
    tabs.headerActions);
  await shot('02-patient-overview-1440');

  // Клавиатура вкладок: стрелки/Home/End + активация и roving tabindex.
  const focusOverview = await evaluate(`(()=>{document.querySelector('[data-hd-patient-tab="overview"]').focus();return document.activeElement.getAttribute('data-hd-patient-tab')})()`);
  await pressKey('ArrowRight');
  const arrowRight = await evaluate(`(()=>({
    focused:document.activeElement.getAttribute('data-hd-patient-tab'),
    tab:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel,
    selected:[...document.querySelectorAll('[data-hd-patient-tab]')].map(b=>b.getAttribute('aria-selected')),
    tabindex:[...document.querySelectorAll('[data-hd-patient-tab]')].map(b=>b.tabIndex)
  }))()`);
  await pressKey('ArrowLeft');
  const arrowLeft = await evaluate(`document.activeElement.getAttribute('data-hd-patient-tab')`);
  await pressKey('End');
  const endKey = await evaluate(`(()=>({focused:document.activeElement.getAttribute('data-hd-patient-tab'),
    tab:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel}))()`);
  await pressKey('Home');
  const homeKey = await evaluate(`(()=>({focused:document.activeElement.getAttribute('data-hd-patient-tab'),
    tab:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel}))()`);
  check('вкладки: стрелки и Home/End переключают и активируют',
    focusOverview === 'overview' && arrowRight.focused === 'surveys' && arrowRight.tab === 'surveys'
    && arrowLeft === 'overview' && endKey.focused === 'notes' && endKey.tab === 'notes'
    && homeKey.focused === 'overview' && homeKey.tab === 'overview'
    && arrowRight.selected.join('|') === 'false|true|false'
    && arrowRight.tabindex.join('|') === '-1|0|-1', { arrowRight, arrowLeft, endKey, homeKey });

  // ── 3. «Опросы»: уникальные карточки, опрос → назад ─────────────
  await selectTab('surveys');
  const surveyTab = await evaluate(`(()=>({
    cards:document.querySelectorAll('[data-hd-patient-panel="surveys"] .hd-patient-survey').length,
    groups:hdPatientGroupSurveys(__hdPatientState.surveys).length,
    instances:Array.isArray(__hdPatientState.surveys)?__hdPatientState.surveys.length:0,
    empty:!!document.querySelector('[data-hd-patient-panel="surveys"] .hd-patient-section-empty'),
    head:document.querySelector('[data-hd-patient-panel="surveys"] h3')?.textContent||''
  }))()`);
  check('опросы: одна карточка на опрос, не на прохождение',
    surveyTab.cards === surveyTab.groups && surveyTab.cards > 0
    && surveyTab.instances >= surveyTab.cards, surveyTab);
  await shot('03-patient-surveys-1440');

  await evaluate(`document.querySelector('[data-hd-patient-panel="surveys"] .hd-patient-survey').click()`);
  await waitFor('!!document.querySelector("[data-hd-survey-view]")', 'экран опроса');
  await sleep(600);
  const surveyView = await evaluate(`(()=>({
    tabsHidden:document.querySelector('[data-hd-patient-tabsbar]').hidden,
    back:(document.querySelector('[data-hd-patient-back]')||{}).textContent||''
  }))()`);
  check('экран опроса: вкладки скрыты, «Назад» ведёт к пациенту',
    surveyView.tabsHidden === true && /К пациенту/.test(surveyView.back), surveyView);
  await evaluate(`document.querySelector('[data-hd-patient-back]').click()`);
  await waitFor('!!document.querySelector("[data-hd-patient-panel]")', 'возврат в карточку');
  await sleep(400);
  const backState = await evaluate(`(()=>({
    selected:[...document.querySelectorAll('[data-hd-patient-tab]')].map(b=>({key:b.dataset.hdPatientTab,on:b.getAttribute('aria-selected')})),
    tab:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel,
    tabsHidden:document.querySelector('[data-hd-patient-tabsbar]').hidden
  }))()`);
  check('опрос → назад: остаётся вкладка «Опросы»',
    backState.tab === 'surveys' && backState.selected.find(t => t.key === 'surveys').on === 'true'
    && backState.tabsHidden === false, backState);

  // ── 4. «Заметки»: пустое состояние и локальная подпись ──────────
  await selectTab('notes');
  const notesEmpty = await evaluate(`(()=>({
    empty:(document.querySelector('[data-hd-patient-notes] .hd-patient-section-empty')||{}).textContent||'',
    hint:(document.querySelector('.hd-patient-note-hint')||{}).textContent||'',
    add:!!document.querySelector('[data-hd-note-add]'),
    visit:!!document.querySelector('[data-hd-patient-visit-card]'),
    notes:document.querySelectorAll('[data-hd-note-id]').length
  }))()`);
  check('заметки: пустое состояние и честная подпись «в этом браузере»',
    /Заметок пока нет/.test(notesEmpty.empty) && /в этом браузере/.test(notesEmpty.hint)
    && notesEmpty.add && notesEmpty.visit && notesEmpty.notes === 0, notesEmpty);

  // Диалог: Esc закрывает без записи, фокус возвращается на кнопку.
  await evaluate(`(()=>{const b=document.querySelector('[data-hd-patient-note]');b.focus();b.click();return true})()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open #hdNoteText")', 'диалог заметки');
  const dialogState = await evaluate(`(()=>({
    role:document.querySelector('.modal-backdrop.open [role="dialog"]')?.getAttribute('aria-modal'),
    focused:document.activeElement&&document.activeElement.id,
    hasTextarea:!!document.querySelector('#hdNoteText'),
    hasSave:!!document.querySelector('[data-hd-note-save]')
  }))()`);
  check('диалог заметки: aria-modal, фокус в поле ввода',
    dialogState.role === 'true' && dialogState.focused === 'hdNoteText' && dialogState.hasTextarea, dialogState);
  await shot('04-note-dialog-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector(".modal-backdrop.open")', 'Esc закрыл диалог заметки');
  const afterEsc = await evaluate(`(()=>({
    focus:(document.activeElement||{}).getAttribute&&document.activeElement.getAttribute('data-hd-patient-note'),
    stored:localStorage.getItem('healthdiary_doctor_notes_v1')
  }))()`);
  check('диалог заметки: Esc закрывает и возвращает фокус на кнопку',
    afterEsc.focus !== null && afterEsc.stored === null, afterEsc);

  // Валидация пустого текста.
  await evaluate(`document.querySelector('[data-hd-patient-note]').click()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open #hdNoteText")', 'диалог заметки 2');
  await evaluate(`document.querySelector('[data-hd-note-save]').click()`);
  await sleep(250);
  const validation = await evaluate(`(()=>({
    open:!!document.querySelector('.modal-backdrop.open'),
    errorHidden:document.getElementById('hdNoteError').hidden,
    error:document.getElementById('hdNoteError').textContent,
    focused:document.activeElement&&document.activeElement.id
  }))()`);
  check('заметка: пустой текст не сохраняется, видна ошибка',
    validation.open && validation.errorHidden === false && /Введите текст заметки/.test(validation.error)
    && validation.focused === 'hdNoteText', validation);

  // Добавление заметки.
  await evaluate(`(()=>{document.querySelector('#hdNoteText').value='Контроль давления: 130/85';
    document.querySelector('[data-hd-note-save]').click();return true})()`);
  await waitFor('!document.querySelector(".modal-backdrop.open")', 'заметка сохранена');
  await waitFor('document.querySelectorAll("[data-hd-note-id]").length === 1', 'заметка в списке');
  const added = await evaluate(`(()=>({
    tab:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel,
    rows:document.querySelectorAll('[data-hd-note-id]').length,
    text:document.querySelector('.hd-note-text')?.textContent||'',
    author:document.querySelector('.hd-note-author')?.textContent||'',
    date:document.querySelector('.hd-note-date')?.textContent||'',
    focus:(document.activeElement||{}).getAttribute&&document.activeElement.getAttribute('data-hd-note-add'),
    stored:JSON.parse(localStorage.getItem('healthdiary_doctor_notes_v1')||'{}')
  }))()`);
  check('заметка добавлена: вкладка «Заметки», автор «Вы», дата и текст',
    added.tab === 'notes' && added.rows === 1 && added.author === 'Вы'
    && /^\d{2}\.\d{2}\.\d{4}, \d{2}:\d{2}$/.test(added.date)
    && added.text === 'Контроль давления: 130/85', added);
  check('заметка в localStorage по patientId',
    Array.isArray(added.stored[patientKey]) && added.stored[patientKey].length === 1
    && added.stored[patientKey][0].text === 'Контроль давления: 130/85', added.stored);

  // Вторая заметка — новые сверху.
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open #hdNoteText")', 'диалог заметки 3');
  await evaluate(`(()=>{document.querySelector('#hdNoteText').value='Вторая заметка: сон 7 часов';
    document.querySelector('[data-hd-note-save]').click();return true})()`);
  await waitFor('document.querySelectorAll("[data-hd-note-id]").length === 2', 'две заметки');
  const two = await evaluate(`(()=>({
    texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
    stored:JSON.parse(localStorage.getItem('healthdiary_doctor_notes_v1')||'{}')
  }))()`);
  check('заметки: новые сверху, обе в localStorage',
    two.texts[0] === 'Вторая заметка: сон 7 часов' && two.texts[1] === 'Контроль давления: 130/85'
    && two.stored[patientKey].length === 2, two);
  await shot('05-patient-notes-1440');

  // Удаление с undo.
  await evaluate('document.querySelector("[data-hd-note-delete]").click()');
  await waitFor('document.querySelectorAll("[data-hd-note-id]").length === 1', 'заметка удалена');
  await sleep(200);
  const deleted = await evaluate(`(()=>({
    undo:!!document.querySelector('[data-hd-note-undo]'),
    undoText:(document.querySelector('.hd-note-undo')||{}).textContent||'',
    focusUndo:!!document.activeElement&&document.activeElement.hasAttribute('data-hd-note-undo'),
    stored:JSON.parse(localStorage.getItem('healthdiary_doctor_notes_v1')||'{}')
  }))()`);
  check('удаление заметки: остаётся одна, есть «Вернуть» и фокус на нём',
    deleted.undo && /Заметка удалена/.test(deleted.undoText) && deleted.focusUndo
    && deleted.stored[patientKey].length === 1, deleted);

  await evaluate('document.querySelector("[data-hd-note-undo]").click()');
  await waitFor('document.querySelectorAll("[data-hd-note-id]").length === 2', 'заметка восстановлена');
  const restored = await evaluate(`(()=>({
    texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
    undo:!!document.querySelector('[data-hd-note-undo]')
  }))()`);
  check('undo возвращает удалённую заметку, остальные не теряются',
    restored.texts.length === 2 && restored.texts.indexOf('Вторая заметка: сон 7 часов') >= 0
    && restored.texts.indexOf('Контроль давления: 130/85') >= 0 && restored.undo === false, restored);

  // Изоляция по другому patientId.
  const isolation = await evaluate(`(()=>{
    const key='healthdiary_doctor_notes_v1';
    const all=JSON.parse(localStorage.getItem(key)||'{}');
    all['v191-other-patient']=[{id:'other-1',text:'Чужая заметка',createdAt:'2026-10-01T10:00:00.000Z'}];
    localStorage.setItem(key,JSON.stringify(all));
    hdPatientSetView('overview');
    const visible=[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent);
    const own=hdDoctorNotesList('v191-other-patient').length;
    return {visible,own,hasForeign:visible.indexOf('Чужая заметка')>=0};
  })()`);
  check('заметки не попадают к другому patientId',
    isolation.own === 1 && isolation.hasForeign === false && isolation.visible.length === 2, isolation);

  // Следующий приём: дата, шапка, обзор, localStorage, reload.
  await evaluate(`document.querySelector('[data-hd-patient-visit-card] [data-hd-visit-open]').click()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open #hdVisitDate")', 'диалог приёма');
  const visitDialog = await evaluate(`(()=>({
    type:document.querySelector('#hdVisitDate').type,
    value:document.querySelector('#hdVisitDate').value,
    role:document.querySelector('.modal-backdrop.open [role="dialog"]')?.getAttribute('aria-modal')
  }))()`);
  check('следующий приём: нативный input type=date в диалоге',
    visitDialog.type === 'date' && visitDialog.role === 'true', visitDialog);
  await shot('06-visit-dialog-1440');
  await evaluate(`(()=>{const i=document.querySelector('#hdVisitDate');i.value='2026-12-15';
    document.querySelector('[data-hd-visit-save]').click();return true})()`);
  await waitFor('!document.querySelector(".modal-backdrop.open")', 'дата сохранена');
  await sleep(300);
  const visitSaved = await evaluate(`(()=>{
    const chip=document.querySelector('[data-hd-patient-visit]');
    return {
      chipHidden:chip.hidden,
      chip:chip.textContent,
      cardDate:(document.querySelector('[data-hd-patient-visit-card] .hd-patient-visit-date')||{}).textContent||'',
      visits:JSON.parse(localStorage.getItem('healthdiary_doctor_visits_v1')||'{}'),
      panel:document.querySelector('[data-hd-patient-panel]')?.dataset.hdPatientPanel
    };
  })()`);
  check('приём сохранён: шапка, карточка и localStorage',
    visitSaved.chipHidden === false && /15\.12\.2026/.test(visitSaved.chip)
    && /15\.12\.2026/.test(visitSaved.cardDate)
    && visitSaved.visits[patientKey] === '2026-12-15', visitSaved);

  await selectTab('overview');
  const overviewVisit = await evaluate(`(()=>({
    date:(document.querySelector('.hd-patient-overview-grid .hd-patient-visit-date')||{}).textContent||'',
    observation:!!document.querySelector('[data-hd-patient-observation]'),
    surveys:!!document.querySelector('[data-hd-patient-panel] [data-hd-patient-surveys]')
  }))()`);
  check('обзор: следующий приём виден, списка опросов по-прежнему нет',
    /15\.12\.2026/.test(overviewVisit.date) && overviewVisit.observation
    && overviewVisit.surveys === false, overviewVisit);

  // Reload: заметки и дата приёма сохраняются.
  await reloadAnalytics();
  await openPatientFromList();
  const afterReload = await evaluate(`(()=>({
    chip:(document.querySelector('[data-hd-patient-visit]')||{}).textContent||'',
    chipHidden:document.querySelector('[data-hd-patient-visit]').hidden
  }))()`);
  await selectTab('notes');
  const reloadNotes = await evaluate(`(()=>({
    rows:document.querySelectorAll('[data-hd-note-id]').length,
    texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
    date:(document.querySelector('[data-hd-patient-visit-card] .hd-patient-visit-date')||{}).textContent||''
  }))()`);
  check('reload: заметки и следующий приём сохраняются',
    afterReload.chipHidden === false && /15\.12\.2026/.test(afterReload.chip)
    && reloadNotes.rows === 2 && reloadNotes.texts.indexOf('Вторая заметка: сон 7 часов') >= 0
    && /15\.12\.2026/.test(reloadNotes.date), { afterReload, reloadNotes });

  // Удаление сохраняется после reload.
  await evaluate('document.querySelector("[data-hd-note-delete]").click()');
  await waitFor('document.querySelectorAll("[data-hd-note-id]").length === 1', 'удаление перед reload');
  await reloadAnalytics();
  await openPatientFromList();
  await selectTab('notes');
  const afterDeleteReload = await evaluate(`(()=>({
    rows:document.querySelectorAll('[data-hd-note-id]').length,
    texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent)
  }))()`);
  check('reload: удаление заметки сохраняется, вторая заметка цела',
    afterDeleteReload.rows === 1
    && afterDeleteReload.texts.indexOf('Вторая заметка: сон 7 часов') < 0
    && afterDeleteReload.texts.indexOf('Контроль давления: 130/85') >= 0, afterDeleteReload);

  // ── 5. Focus trap и Esc ─────────────────────────────────────────
  await selectTab('overview');
  await evaluate(`document.querySelector('[data-hd-patient-back]').focus()`);
  const trap = await evaluate(`(()=>{
    const root=document.getElementById('hdPatientScreen');
    const items=hdPatientFocusables(root);
    const first=items[0],last=items[items.length-1];
    last.focus();
    return {inside:root.contains(document.activeElement),
      firstText:first&&(first.getAttribute('data-hd-patient-tab')||first.textContent.trim()),
      lastText:last&&(last.getAttribute('data-hd-note')||last.textContent.trim().slice(0,30))};
  })()`);
  await pressKey('Tab');
  const trapTab = await evaluate(`(()=>({
    inside:document.getElementById('hdPatientScreen').contains(document.activeElement),
    back:(document.activeElement||{}).hasAttribute&&document.activeElement.hasAttribute('data-hd-patient-back')
  }))()`);
  await evaluate(`(()=>{const root=document.getElementById('hdPatientScreen');const items=hdPatientFocusables(root);items[0].focus();return true})()`);
  await pressKey('Tab', 8);
  const trapShift = await evaluate(`(()=>{
    const root=document.getElementById('hdPatientScreen');
    const items=hdPatientFocusables(root);
    return {inside:root.contains(document.activeElement),last:document.activeElement===items[items.length-1]};
  })()`);
  check('focus trap: Tab с последнего и Shift+Tab с первого остаются в карточке',
    trap.inside === true && trapTab.inside === true && trapTab.back === true
    && trapShift.inside === true && trapShift.last === true, { trap, trapTab, trapShift });

  await pressKey('Escape');
  await waitFor('!document.getElementById("hdPatientScreen")', 'Esc закрыл карточку');
  const focusReturn = await evaluate(`(()=>({
    row:!!document.activeElement&&document.activeElement.classList.contains('analytics-client-row'),
    list:!!document.activeElement&&!!document.activeElement.closest('#analyticsClientList')
  }))()`);
  check('Esc закрывает карточку и возвращает фокус в список пациентов',
    focusReturn.row && focusReturn.list, focusReturn);

  // ── 6. Обновление главной после возврата из карточки ────────────
  await gotoHome();
  await evaluate(`(()=>{
    window.__hdHomeRenderCount=0;
    window.__hdHomeOrig=hdCabinetRenderHome;
    hdCabinetRenderHome=function(){window.__hdHomeRenderCount+=1;return window.__hdHomeOrig.apply(this,arguments)};
    return true;
  })()`);
  await evaluate(`(()=>{
    const row=document.querySelector('#hdHomeAttentionList .hd-cab-home-row, #hdHomeResultsList .hd-cab-home-row');
    if(row)row.click();
    return !!row;
  })()`);
  await waitFor('!!document.getElementById("hdPatientScreen")', 'карточка с главной');
  await sleep(600);
  await pressKey('Escape');
  await waitFor('!document.getElementById("hdPatientScreen")', 'возврат на главную');
  await sleep(1800);
  const homeRefresh = await evaluate(`(()=>{
    const result={count:window.__hdHomeRenderCount,homeVisible:!document.getElementById('hdCabinetHome').hidden};
    hdCabinetRenderHome=window.__hdHomeOrig;
    return result;
  })()`);
  check('возврат с главной перечитывает пациентов и перерисовывает списки',
    homeRefresh.count >= 1 && homeRefresh.homeVisible, homeRefresh);

  // ── 7. Адаптив 390/768/1440 и диалог на телефоне ────────────────
  await closePatient();
  for (const width of [390, 768, 1440]) {
    await metrics(width, width === 390 ? 844 : (width === 768 ? 1024 : 1000));
    await gotoHome();
    const homeFit = await noHorizontalScroll();
    check('главная ' + width + ': нет горизонтального скролла',
      fits(homeFit.doc, homeFit.viewport), homeFit);
    if (width !== 1440) await shot('07-home-' + width);

    await openPatientFromList();
    const overviewFit = await noHorizontalScroll();
    check('карточка ' + width + ': обзор без горизонтального скролла',
      fits(overviewFit.doc, overviewFit.viewport)
      && fits(overviewFit.screen, overviewFit.screenClient)
      && fits(overviewFit.body, overviewFit.bodyClient)
      && fits(overviewFit.bar, overviewFit.barClient), overviewFit);
    if (width !== 1440) await shot('08-patient-overview-' + width);

    await selectTab('surveys');
    const surveysFit = await noHorizontalScroll();
    check('карточка ' + width + ': опросы без горизонтального скролла',
      fits(surveysFit.doc, surveysFit.viewport) && fits(surveysFit.body, surveysFit.bodyClient), surveysFit);
    if (width !== 1440) await shot('09-patient-surveys-' + width);

    await selectTab('notes');
    const notesFit = await noHorizontalScroll();
    check('карточка ' + width + ': заметки без горизонтального скролла',
      fits(notesFit.doc, notesFit.viewport) && fits(notesFit.body, notesFit.bodyClient), notesFit);
    if (width !== 1440) await shot('10-patient-notes-' + width);

    if (width === 390) {
      await evaluate(`document.querySelector('[data-hd-patient-note]').click()`);
      await waitFor('!!document.querySelector(".modal-backdrop.open #hdNoteText")', 'диалог на 390');
      const dialogFit = await evaluate(`(()=>{
        const de=document.documentElement;
        const dialog=document.querySelector('.hd-note-dialog');
        return {doc:de.scrollWidth,viewport:window.innerWidth,dialog:dialog.scrollWidth,client:dialog.clientWidth};
      })()`);
      check('диалог заметки 390: помещается без горизонтального скролла',
        fits(dialogFit.doc, dialogFit.viewport) && fits(dialogFit.dialog, dialogFit.client), dialogFit);
      await shot('11-note-dialog-390');
      await pressKey('Escape');
      await waitFor('!document.querySelector(".modal-backdrop.open")', 'диалог 390 закрыт');
    }
    await closePatient();
  }

  // Приём убирается — и это тоже сохраняется.
  await metrics(1440, 1000);
  await openPatientFromList();
  await selectTab('notes');
  await evaluate(`document.querySelector('[data-hd-patient-visit-card] [data-hd-visit-open]').click()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open #hdVisitDate")', 'диалог приёма 2');
  await evaluate(`document.querySelector('[data-hd-visit-remove]').click()`);
  await waitFor('!document.querySelector(".modal-backdrop.open")', 'дата убрана');
  await sleep(300);
  const visitCleared = await evaluate(`(()=>({
    chipHidden:document.querySelector('[data-hd-patient-visit]').hidden,
    visits:JSON.parse(localStorage.getItem('healthdiary_doctor_visits_v1')||'{}'),
    hasKey:Object.prototype.hasOwnProperty.call(JSON.parse(localStorage.getItem('healthdiary_doctor_visits_v1')||'{}'),${JSON.stringify(patientKey)})
  }))()`);
  check('следующий приём убирается: шапка и localStorage',
    visitCleared.chipHidden === true && visitCleared.hasKey === false, visitCleared);
  await closePatient();

  // ── 8. Быстрое действие и фильтры пациентов не сломаны ──────────
  await gotoHome();
  await evaluate(`(()=>{const button=[...document.querySelectorAll('.hd-cab-home-action')]
    .find(item=>item.textContent.indexOf('Найти пациента')>=0);
    if(button)button.click();return true})()`);
  await sleep(400);
  const quickFind = await evaluate(`(()=>({
    patientsVisible:!document.getElementById('hdCabinetPatients').hidden,
    homeHidden:document.getElementById('hdCabinetHome').hidden,
    focused:document.activeElement&&document.activeElement.id,
    activeItems:document.querySelectorAll('#hdCabinetActiveList .hd-cab-active-item').length
  }))()`);
  check('«Найти пациента» открывает таблицу и фокусирует поиск',
    quickFind.patientsVisible && quickFind.homeHidden && quickFind.focused === 'clientSearch'
    && quickFind.activeItems > 0, quickFind);

  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await sleep(300);
  const beforeFilter = await evaluate('document.querySelectorAll("#analyticsClientList .analytics-client-row").length');
  const filterResult = await evaluate(`(()=>{
    const select=document.getElementById('hdFilterStatus');
    const total=document.querySelectorAll('#analyticsClientList .analytics-client-row').length;
    select.value='completed';hdClinicianFiltersChanged();
    const completed=document.querySelectorAll('#analyticsClientList .analytics-client-row').length;
    select.value='progress';hdClinicianFiltersChanged();
    const progress=document.querySelectorAll('#analyticsClientList .analytics-client-row').length;
    hdClinicianResetFilters(true);
    const reset=document.querySelectorAll('#analyticsClientList .analytics-client-row').length;
    return {total,completed,progress,reset};
  })()`);
  check('фильтры пациентов: статус сужает список и сброс возвращает всех',
    filterResult.reset === beforeFilter && filterResult.total > 0
    && filterResult.completed <= filterResult.total && filterResult.progress <= filterResult.total
    && filterResult.completed + filterResult.progress <= filterResult.total, filterResult);

  // ── Итог ────────────────────────────────────────────────────────
  const relevantErrors = consoleErrors.filter(text =>
    /hdSurvey|hdPatient|hdClinician|hdQuestion|hdCabinet|hdCal|hdNote|hdDoctor/i.test(text));
  log.push('');
  log.push('консоль: всего ошибок ' + consoleErrors.length + ', по кабинету ' + relevantErrors.length);
  if (consoleErrors.length) log.push('фоновые: ' + JSON.stringify(consoleErrors.slice(0, 3)));
  check('нет ошибок JS в коде кабинета', relevantErrors.length === 0, relevantErrors);
  const failCount = log.filter(line => line.startsWith('FAIL')).length;
  log.push('');
  log.push(failCount === 0 ? 'ИТОГ: ВСЁ ЧИСТО (' + log.filter(l => /^(OK|FAIL) /.test(l)).length + ' проверок)' : 'ИТОГ: ПРОВАЛЕНО ' + failCount);

  fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n');
  console.log(log.join('\n'));
} catch (error) {
  log.push('FATAL ' + (error && error.stack || error));
  log.push('console errors at failure: ' + (consoleErrors.length ? consoleErrors.join(' | ') : 'нет'));
  try {
    fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n');
  } catch {}
  console.error(error);
  process.exitCode = 1;
} finally {
  try { chrome.kill(); } catch {}
}
