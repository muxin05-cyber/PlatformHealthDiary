/*
 * Headless-проверка v190: IA кабинета (профиль/настройки/опросы без вкладок,
 * меню профиля, без бейджа «Врач»), крупнее шрифт, мягче зелёный фон,
 * статистика каждого вопроса, календарь прохождений, кнопка «Провести опрос».
 * Запуск: node check-v190.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через встроенный WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9341;
const BASE = 'http://127.0.0.1:8765';

fs.mkdirSync(OUT, { recursive: true });
const profile = path.join(process.env.TEMP, 'hd-v190-chrome');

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
  const result = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name + '.png'), Buffer.from(result.data, 'base64'));
  log.push('screenshot: ' + name + '.png');
}

async function metrics(width, height) {
  await rpc('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width < 700
  });
  await sleep(300);
}

function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

async function closePatient() {
  await evaluate(`(()=>{let n=0;while(document.getElementById('hdPatientScreen')&&n<6){
    const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
  }return !document.getElementById('hdPatientScreen')})()`);
  await sleep(250);
}

async function openPatient() {
  await closePatient();
  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await sleep(250);
  await evaluate('document.querySelector(".analytics-client-row").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-surveys] .hd-patient-survey")', 'карточка пациента');
  await sleep(300);
}

async function openSurvey() {
  await evaluate('document.querySelector("[data-hd-patient-surveys] .hd-patient-survey").click()');
  await waitFor('!!document.querySelector("[data-hd-survey-view]")', 'экран опроса');
  await waitFor('document.querySelectorAll("[data-hd-question]").length >= 3', 'вопросы опроса', 30000);
  await sleep(400);
}

/* Тестовые вопросы на статистику: да/нет, число, дата, множественный выбор.
   Данные демо в БД не меняются — правки живут только в памяти страницы. */
const INJECT = `(()=>{
  const key=String(__hdPatientState.surveyTemplateId||'');
  const record=__hdPatientState.surveyDetails[key];
  const items=(hdPatientSurveyGroup().items||[]).slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
  const answered=items.filter(item=>{
    const detail=record.byId[String(item.id||'')];
    return detail&&Array.isArray(detail.questions)&&detail.questions.length;
  });
  const plan=[
    {text:'Есть ли у вас температура?',type:'yesno',options:[],answers:['Да','Иногда','Нет']},
    {text:'Температура тела, °C',type:'number',options:[],answers:['36,6','37,2','36,9']},
    {text:'Дата последнего приёма',type:'date',options:[],answers:['2026-10-20','2026-10-24','2026-10-28']},
    {text:'Что беспокоило за неделю?',type:'multiple',options:['Головная боль','Слабость','Кашель'],answers:['Головная боль;Слабость','Головная боль','Кашель']}
  ];
  const used={yesno:[],number:[],date:[],multiple:[]};
  answered.forEach((item,index)=>{
    const detail=record.byId[String(item.id||'')];
    plan.forEach((entry,position)=>{
      const answer=entry.answers[index%entry.answers.length];
      used[entry.type].push(answer);
      detail.questions.push({
        surveyInstanceQuestionId:'v190-'+position+'-'+index,
        text:entry.text,
        type:entry.type,
        options:entry.options,
        answer,
        answeredAt:['2026-10-24T19:47:50.829Z','2026-10-25T19:47:50.829Z','2026-10-26T19:47:50.829Z'][index%3]
      });
    });
  });
  hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
  return {count:answered.length,used};
})()`;

function toNumber(text) {
  return Number(String(text).replace(',', '.'));
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  // 0. Вход врачом (демо-учётка, сервер 8080).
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

  // 1. Шапка: название + меню профиля, без бейджа «Врач».
  const header = await evaluate(`(()=>{
    const header=document.querySelector('.hd-cab-header');
    const menu=document.getElementById('analyticsProfileMenu');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      badge:!!document.getElementById('analyticsRoleBadge'),
      roleBadges:document.querySelectorAll('#analyticsRoleBadge,.hd-cab-role-badge').length,
      menuHidden:menu?menu.hasAttribute('hidden'):null,
      items:menu?[...menu.querySelectorAll('button')].map(b=>b.textContent.trim()):[],
      logoutButton:!!document.querySelector('.hd-cab-logout'),
      expanded:document.getElementById('analyticsProfileButton').getAttribute('aria-expanded'),
      profileName:document.getElementById('analyticsHeaderName').textContent
    };
  })()`);
  check('в шапке нет бейджа «Врач»', header.badge === false && header.roleBadges === 0, {
    badge: header.badge, badges: header.roleBadges
  });
  check('меню профиля: Мой профиль / Сменить роль / Выйти',
    header.menuHidden === true && header.items.join('|') === 'Мой профиль|Сменить роль|Выйти'
    && header.logoutButton === false && header.expanded === 'false', header);
  check('в шапке остаются название и профиль',
    header.title === 'Пациенты и прохождения' && /Демо-врач/.test(header.profileName), header);

  // 2. Шрифт и фон кабинета.
  const typography = await evaluate(`(()=>{
    const size=sel=>{const el=document.querySelector(sel);return el?Math.round(parseFloat(getComputedStyle(el).fontSize)*10)/10:null};
    const shell=getComputedStyle(document.getElementById('analyticsScreen'));
    const card=getComputedStyle(document.querySelector('.hd-cab-panel'));
    return {
      shellBg:shell.backgroundImage,
      shellColor:shell.backgroundColor,
      cardBg:card.backgroundColor,
      lead:size('.hd-cab-lead'),
      nav:size('.hd-cab-nav-item'),
      kicker:size('.hd-cab-kicker'),
      statLabel:size('.hd-cab-stat small'),
      statNote:size('.hd-cab-stat em'),
      panelH2:size('.hd-cab-panel-head h2'),
      panelKicker:size('.hd-cab-panel-kicker'),
      panelHint:size('.hd-cab-panel-hint'),
      tableHead:size('.hd-cab-table-head'),
      rowName:size('.hd-cab-cell-patient>b'),
      rowSurvey:size('.hd-cab-cell-survey>b'),
      rowEmail:size('.hd-cab-cell-email'),
      pill:size('.hd-cab-pill'),
      font:getComputedStyle(document.body).fontFamily
    };
  })()`);
  check('фон кабинета мягче и зеленее: #E4F0E6 → #F6FAF5',
    /rgb\(228, 240, 230\)/.test(typography.shellBg) && /rgb\(246, 250, 245\)/.test(typography.shellBg)
    && /linear-gradient/.test(typography.shellBg) && typography.cardBg === 'rgb(255, 255, 255)', {
      bg: typography.shellBg.slice(0, 220), card: typography.cardBg
    });
  check('базовый текст 15–16 px и метки 11–12 px',
    typography.lead >= 15 && typography.nav >= 15 && typography.kicker >= 11
    && typography.statLabel >= 12 && typography.statNote >= 11
    && typography.panelKicker >= 11 && typography.panelHint >= 13, typography);
  check('таблица и строки 14–16 px, заголовки панелей крупнее',
    typography.tableHead >= 11 && typography.rowName >= 15 && typography.rowSurvey >= 14
    && typography.rowEmail >= 14 && typography.pill >= 11 && typography.panelH2 >= 21, typography);
  check('шрифты конструктора без внешних подключений',
    /Trebuchet MS/.test(typography.font), typography.font);
  await shot('02-patients-1440');

  // 3. IA: «Пациенты» / «Главная» / «Мои опросы» / «Настройки» / «Профиль».
  const patientsView = await evaluate(`(()=>({
    home:document.getElementById('hdCabinetHome').hidden,
    patients:document.getElementById('hdCabinetPatients').hidden,
    secondary:document.getElementById('hdProfileScreen').hidden,
    title:document.getElementById('hdCabinetTitle').textContent,
    table:!!document.getElementById('analyticsClientList'),
    nav:document.querySelector('[data-hd-cab-nav="patients"]').classList.contains('active')
  }))()`);
  check('«Пациенты» — только таблица пациентов',
    patientsView.home === true && patientsView.patients === false
    && patientsView.secondary === true && patientsView.title === 'Пациенты и прохождения'
    && patientsView.nav === true, patientsView);

  await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
  await sleep(350);
  const homeView = await evaluate(`(()=>({
    home:document.getElementById('hdCabinetHome').hidden,
    patients:document.getElementById('hdCabinetPatients').hidden,
    secondary:document.getElementById('hdProfileScreen').hidden,
    title:document.getElementById('hdCabinetTitle').textContent,
    hello:document.querySelector('.hd-cab-home-hello')?.textContent.replace(/\\s+/g,' ').trim(),
    actions:[...document.querySelectorAll('.hd-cab-home-action')].map(b=>b.textContent.trim()),
    rows:document.querySelectorAll('.hd-cab-home-row').length
  }))()`);
  check('«Главная» — приветствие, быстрые действия и последние пациенты',
    homeView.home === false && homeView.patients === true && homeView.secondary === true
    && homeView.title === 'Главная' && /^Здравствуйте, /.test(homeView.hello || '')
    && homeView.actions.join('|') === 'Найти пациента|Мои опросы|Настройки' && homeView.rows === 2, homeView);
  await shot('01-home-1440');

  await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
  await waitFor('!document.getElementById("hdProfileScreen").hidden', 'экран «Мои опросы»');
  await sleep(700);
  const libraryView = await evaluate(`(()=>{
    const lib=document.getElementById('hdCabinetLibrary');
    const name=document.querySelector('#hdProfileScreen .hd-cab-profile-name');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      kicker:document.getElementById('hdCabinetKicker').textContent,
      tabs:!!document.getElementById('hdProfileTabProfile'),
      libraryPanel:!document.getElementById('hdProfilePanelLibrary').hidden,
      profilePanel:document.getElementById('hdProfilePanelProfile').hidden,
      settingsPanel:document.getElementById('hdProfilePanelSettings').hidden,
      libHidden:lib.hasAttribute('hidden'),
      libText:lib.innerText.slice(0,120),
      doctorVisible:!!(name&&name.getClientRects().length)
    };
  })()`);
  check('«Мои опросы» — только библиотека, без вкладок',
    libraryView.title === 'Мои опросы' && libraryView.kicker === 'МОИ ОПРОСЫ'
    && libraryView.tabs === false && libraryView.libraryPanel === true
    && libraryView.profilePanel === true && libraryView.settingsPanel === true
    && libraryView.libHidden === false && /Избранное и доступные опросы/.test(libraryView.libText), libraryView);
  check('в «Моих опросах» нет данных врача', libraryView.doctorVisible === false, libraryView);
  await shot('03-library-1440');

  await evaluate('document.querySelector(\'[data-hd-cab-nav="settings"]\').click()');
  await sleep(350);
  const settingsView = await evaluate(`(()=>{
    const panel=document.getElementById('hdProfilePanelSettings');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      kicker:document.getElementById('hdCabinetKicker').textContent,
      settingsPanel:!panel.hidden,
      profilePanel:document.getElementById('hdProfilePanelProfile').hidden,
      libraryPanel:document.getElementById('hdProfilePanelLibrary').hidden,
      tabs:!!document.getElementById('hdProfileTabSettings'),
      headings:[...panel.querySelectorAll('.hd-cab-panel-head h2')].map(e=>e.textContent),
      switches:panel.querySelectorAll('.hd-cab-switch').length,
      profileFields:panel.querySelectorAll('#hdDoctorFirstName, #hdDoctorBio').length,
      libraryInside:!!panel.querySelector('#hdCabinetLibrary')
    };
  })()`);
  check('«Настройки» — только настройки, без профиля и библиотеки',
    settingsView.title === 'Настройки кабинета' && settingsView.kicker === 'НАСТРОЙКИ'
    && settingsView.settingsPanel === true && settingsView.profilePanel === true
    && settingsView.libraryPanel === true && settingsView.tabs === false
    && settingsView.profileFields === 0 && settingsView.libraryInside === false
    && settingsView.headings.join('|') === 'Оповещения кабинета|Тема и язык|Сессия и роль'
    && settingsView.switches === 3, settingsView);
  await shot('04-settings-1440');

  // Профиль врача — отдельный экран из меню профиля.
  await evaluate('document.getElementById("analyticsProfileButton").click()');
  await waitFor('!document.getElementById("analyticsProfileMenu").hasAttribute("hidden")', 'меню профиля');
  const menuOpen = await evaluate(`({
    open:!document.getElementById('analyticsProfileMenu').hasAttribute('hidden'),
    expanded:document.getElementById('analyticsProfileButton').getAttribute('aria-expanded'),
    focus:document.activeElement?document.activeElement.textContent.trim():''
  })`);
  check('меню профиля открывается и забирает фокус',
    menuOpen.open === true && menuOpen.expanded === 'true' && menuOpen.focus === 'Мой профиль', menuOpen);
  await shot('05-profile-menu-1440');
  await evaluate('[...document.querySelectorAll("#analyticsProfileMenu button")].find(b=>b.textContent.trim()==="Мой профиль").click()');
  await sleep(450);
  const profileView = await evaluate(`(()=>{
    const screen=document.getElementById('hdProfileScreen');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      kicker:document.getElementById('hdCabinetKicker').textContent,
      secondary:screen.hidden,
      profilePanel:!document.getElementById('hdProfilePanelProfile').hidden,
      settingsPanel:document.getElementById('hdProfilePanelSettings').hidden,
      libraryPanel:document.getElementById('hdProfilePanelLibrary').hidden,
      tabs:document.querySelectorAll('#hdProfileScreen .hd-cab-tabs, #hdProfileScreen [data-hd-profile-tab]').length,
      fields:screen.querySelectorAll('#hdProfilePanelProfile .hd-cab-field input').length,
      menuClosed:document.getElementById('analyticsProfileMenu').hasAttribute('hidden')
    };
  })()`);
  check('«Профиль врача» — отдельный экран без вкладок',
    profileView.title === 'Профиль врача' && profileView.secondary === false
    && profileView.profilePanel === true && profileView.settingsPanel === true
    && profileView.libraryPanel === true && profileView.tabs === 0
    && profileView.fields >= 8 && profileView.menuClosed === true, profileView);
  await shot('06-profile-1440');

  // Совместимость старых функций.
  const compat = await evaluate(`(()=>({
    go:typeof hdCabinetGo,
    tab:typeof hdCabinetProfileTab,
    open:typeof hdCabinetOpenProfile,
    scrollTo:typeof hdCabinetScrollTo,
    action:typeof hdAnalyticsProfileAction
  }))()`);
  check('старые функции кабинета сохранены',
    compat.go === 'function' && compat.tab === 'function' && compat.open === 'function'
    && compat.scrollTo === 'function' && compat.action === 'function', compat);
  await evaluate('hdCabinetProfileTab("settings")');
  await sleep(300);
  const compatSettings = await evaluate(`({
    title:document.getElementById('hdCabinetTitle').textContent,
    settings:!document.getElementById('hdProfilePanelSettings').hidden,
    profile:document.getElementById('hdProfilePanelProfile').hidden
  })`);
  check('hdCabinetProfileTab("settings") открывает настройки', compatSettings.title === 'Настройки кабинета'
    && compatSettings.settings === true && compatSettings.profile === true, compatSettings);

  // 4. Кнопка «Провести опрос» на экране пациента — всегда видна.
  await openPatient();
  const runButton = await evaluate(`(()=>{
    const button=document.querySelector('[data-hd-patient-run]');
    const rect=button.getBoundingClientRect();
    return {
      exists:!!button,
      hidden:button.hidden,
      disabled:button.disabled,
      width:Math.round(rect.width),
      title:button.getAttribute('title')||'',
      available:button.getAttribute('data-hd-run-available'),
      assign:!!document.querySelector('[data-hd-patient-assign]')
    };
  })()`);
  check('«Провести опрос» видна на экране пациента рядом с «Назначить опрос»',
    runButton.exists === true && runButton.hidden === false && runButton.disabled === false
    && runButton.width > 0 && runButton.assign === true, runButton);
  await shot('07-patient-1440');
  // 4b. Фильтры таблицы пациентов и «Назначить опрос» (Esc) — не сломаны.
  await closePatient();
  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await sleep(300);
  const filters = await evaluate(`(async()=>{
    const status=document.getElementById('hdFilterStatus');
    const rowsBefore=document.querySelectorAll('.analytics-client-row').length;
    status.value='completed';
    status.dispatchEvent(new Event('change',{bubbles:true}));
    await new Promise(r=>setTimeout(r,250));
    const rowsCompleted=document.querySelectorAll('.analytics-client-row').length;
    const empty=!!document.querySelector('.analytics-empty-search');
    status.value='all';
    status.dispatchEvent(new Event('change',{bubbles:true}));
    await new Promise(r=>setTimeout(r,250));
    const rowsAfter=document.querySelectorAll('.analytics-client-row').length;
    return {rowsBefore,rowsCompleted,empty,rowsAfter};
  })()`);
  check('фильтр статуса работает и сбрасывается',
    filters.rowsBefore === 1 && filters.rowsCompleted === 0 && filters.empty === true
    && filters.rowsAfter === 1, filters);

  await openPatient();
  const assign = await evaluate(`(async()=>{
    document.querySelector('[data-hd-patient-assign]').click();
    await new Promise(r=>setTimeout(r,600));
    const open=!!document.querySelector('.modal-backdrop.open');
    const brand=(document.querySelector('.modal-backdrop.open .preview-brand')||{}).textContent||'';
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await new Promise(r=>setTimeout(r,350));
    return {
      open,brand,
      closed:document.querySelectorAll('.modal-backdrop.open').length===0,
      patient:!!document.getElementById('hdPatientScreen')
    };
  })()`);
  check('«Назначить опрос» открывается и закрывается Esc, карточка пациента остаётся',
    assign.open === true && /Назначить опрос/.test(assign.brand) && assign.closed === true
    && assign.patient === true, assign);

  await evaluate('document.querySelector("[data-hd-patient-run]").click()');
  await waitFor('!!document.querySelector("[data-hd-run-view]")', 'экран «Провести опрос»');
  await sleep(700);
  const runView = await evaluate(`(()=>{
    const view=document.querySelector('[data-hd-run-view]');
    return {
      text:view.innerText.replace(/\\s+/g,' ').trim().slice(0,320),
      empty:!!view.querySelector('.hd-patient-section-empty'),
      assign:!!view.querySelector('[data-hd-run-assign]')
    };
  })()`);
  check('«Провести опрос» ведёт на экран с честным пустым состоянием',
    runView.empty === true && /Опросов для приёма нет/.test(runView.text)
    && /Нет опросов, которые заполняет врач/.test(runView.text) && runView.assign === true, runView);
  await shot('08-run-empty-1440');
  await evaluate('document.querySelector("[data-hd-patient-back]").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-surveys]")', 'обзор пациента');
  await sleep(250);

  // 5. Экран опроса: календарь текущего месяца + статистика вопросов.
  await openSurvey();
  const calendar = await evaluate(`(()=>{
    const cal=document.querySelector('[data-hd-survey-calendar]');
    const title=cal.querySelector('[data-hd-cal-title]').textContent.trim();
    const days=[...cal.querySelectorAll('.hd-cal-day')];
    const months={ 'январь':0,'февраль':1,'март':2,'апрель':3,'май':4,'июнь':5,'июль':6,'август':7,'сентябрь':8,'октябрь':9,'ноябрь':10,'декабрь':11 };
    const parts=title.split(' ');
    const now=new Date();
    const group=hdPatientSurveyGroup();
    return {
      exists:!!cal,
      title,
      current:parts.length===2&&months[parts[0]]===now.getMonth()&&Number(parts[1])===now.getFullYear(),
      dayButtons:days.length,
      done:cal.querySelectorAll('.hd-cal-day.is-done').length,
      partial:cal.querySelectorAll('.hd-cal-day.is-partial').length,
      legend:[...cal.querySelectorAll('.hd-cal-legend span')].map(e=>e.textContent.trim()),
      prev:!!cal.querySelector('[data-hd-cal-prev]'),
      next:!!cal.querySelector('[data-hd-cal-next]'),
      dates:(group.items||[]).map(item=>String(item.date||''))
    };
  })()`);
  check('календарь на экране опроса показывает текущий месяц',
    calendar.exists === true && calendar.current === true && calendar.dayButtons >= 28
    && calendar.prev === true && calendar.next === true, calendar);
  check('календарь отмечает дни прохождений и показывает легенду',
    calendar.done + calendar.partial > 0 && calendar.legend.length === 3
    && /Завершено/.test(calendar.legend[0]) && /Не завершено/.test(calendar.legend[1])
    && /Нет прохождения/.test(calendar.legend[2]), {
      done: calendar.done, partial: calendar.partial, legend: calendar.legend
    });
  const markedDay = await evaluate(`(()=>{
    const cal=document.querySelector('[data-hd-survey-calendar]');
    const day=cal.querySelector('.hd-cal-day.is-done, .hd-cal-day.is-partial');
    if(!day)return null;
    const key=day.getAttribute('data-hd-cal-day');
    day.click();
    const after=document.querySelector('[data-hd-survey-calendar]');
    const detail=after.querySelector('.hd-cal-detail');
    return {
      key,
      selected:after.querySelectorAll('.hd-cal-day.is-selected').length,
      detail:detail?detail.textContent.replace(/\\s+/g,' ').trim():'',
      journal:!!after.querySelector('[data-hd-cal-journal]'),
      focus:document.activeElement?document.activeElement.getAttribute('data-hd-cal-day'):null
    };
  })()`);
  check('клик по дню с прохождением показывает дату и журнал',
    markedDay && markedDay.selected === 1 && markedDay.key.split('-').reverse().join('.') === markedDay.detail.slice(0, 10)
    && markedDay.journal === true && markedDay.focus === markedDay.key, markedDay);
  const monthSwitch = await evaluate(`(()=>{
    const cal=()=>document.querySelector('[data-hd-survey-calendar]');
    const before=cal().querySelector('[data-hd-cal-title]').textContent.trim();
    cal().querySelector('[data-hd-cal-prev]').click();
    const prevTitle=cal().querySelector('[data-hd-cal-title]').textContent.trim();
    cal().querySelector('[data-hd-cal-next]').click();
    cal().querySelector('[data-hd-cal-next]').click();
    const nextTitle=cal().querySelector('[data-hd-cal-title]').textContent.trim();
    cal().querySelector('[data-hd-cal-prev]').click();
    const backTitle=cal().querySelector('[data-hd-cal-title]').textContent.trim();
    return { before, prevTitle, nextTitle, backTitle };
  })()`);
  check('календарь переключает месяцы ←/→',
    monthSwitch.prevTitle !== monthSwitch.before && monthSwitch.nextTitle !== monthSwitch.before
    && monthSwitch.backTitle === monthSwitch.before, monthSwitch);

  const injected = await evaluate(INJECT);
  await sleep(450);
  check('тестовые вопросы добавлены в память страницы', injected && injected.count >= 1, injected && injected.count);
  const numbers = (injected && injected.used && injected.used.number) || [];
  const expectedMean = numbers.length
    ? Math.round(numbers.reduce((sum, value) => sum + toNumber(value), 0) / numbers.length * 10) / 10
    : null;

  const questions = await evaluate(`(()=>{
    const block=text=>[...document.querySelectorAll('.hd-question')].find(item=>item.querySelector('h4')?.textContent===text);
    const yesno=block('Есть ли у вас температура?');
    const number=block('Температура тела, °C');
    const choice=[...document.querySelectorAll('.hd-question')].find(item=>item.getAttribute('data-hd-question-kind')==='choice');
    const scale=[...document.querySelectorAll('.hd-question')].find(item=>item.getAttribute('data-hd-question-kind')==='scale');
    const text=[...document.querySelectorAll('.hd-question')].find(item=>item.getAttribute('data-hd-question-kind')==='text');
    const multiple=block('Что беспокоило за неделю?');
    const date=block('Дата последнего приёма');
    const numStats=number?[...number.querySelectorAll('.hd-qnum-stat')].map(e=>({
      label:e.querySelector('small').textContent,
      value:e.querySelector('b').textContent
    })):[];
    return {
      total:document.querySelectorAll('.hd-question').length,
      kinds:[...document.querySelectorAll('.hd-question')].map(e=>e.getAttribute('data-hd-question-kind')),
      yesno:yesno?{
        type:yesno.querySelector('.hd-question-type').textContent,
        sides:[...yesno.querySelectorAll('.hd-qyn-side')].map(e=>e.querySelector('small').textContent+':'+e.querySelector('b').textContent),
        stack:yesno.querySelectorAll('.hd-qyn-stack i').length,
        unknown:!!yesno.querySelector('.hd-qyn-unknown'),
        body:yesno.querySelector('.hd-question-body').innerText.slice(0,80)
      }:null,
      numStats,
      numChart:number?number.querySelectorAll('.hd-qchart svg').length:0,
      numCaption:number?number.querySelector('.hd-qchart-caption').textContent:'',
      choice:choice?{
        bars:choice.querySelectorAll('.hd-qbar').length,
        labels:[...choice.querySelectorAll('.hd-qbar-label')].map(e=>e.textContent.trim()),
        foot:choice.querySelector('.hd-qfoot')?choice.querySelector('.hd-qfoot').textContent:''
      }:null,
      scale:scale?{
        stats:scale.querySelectorAll('.hd-qnum-stat').length,
        chart:scale.querySelectorAll('.hd-qchart svg').length
      }:null,
      text:text?{
        foot:text.querySelector('.hd-qfoot')?text.querySelector('.hd-qfoot').textContent:'',
        values:text.querySelectorAll('.hd-qvalues li').length
      }:null,
      multiple:multiple?{
        bars:multiple.querySelectorAll('.hd-qbar').length,
        foot:multiple.querySelector('.hd-qfoot')?multiple.querySelector('.hd-qfoot').textContent:''
      }:null,
      date:date?{
        foot:date.querySelector('.hd-qfoot')?date.querySelector('.hd-qfoot').textContent:'',
        values:date.querySelectorAll('.hd-qvalues li').length
      }:null,
      rawJson:/\\{\\s*"/.test(document.querySelector('[data-hd-survey-dynamics]').innerText)
    };
  })()`);
  check('у каждого вопроса своя статистика: виды вопросов',
    questions.total >= 7 && questions.kinds.indexOf('yesno') >= 0 && questions.kinds.indexOf('choice') >= 0
    && questions.kinds.indexOf('scale') >= 0 && questions.kinds.indexOf('text') >= 0
    && questions.kinds.indexOf('number') >= 0 && questions.kinds.indexOf('multiple') >= 0
    && questions.kinds.indexOf('date') >= 0 && questions.rawJson === false, {
      total: questions.total, kinds: questions.kinds
    });
  check('число/шкала: среднее, медиана, min, max и количество ответов',
    questions.numStats.length === 5
    && questions.numStats[0].label === 'Среднее'
    && (expectedMean === null || toNumber(questions.numStats[0].value) === expectedMean)
    && questions.numStats[1].label === 'Медиана' && toNumber(questions.numStats[1].value) > 36
    && questions.numStats[2].label === 'Минимум' && questions.numStats[2].value === '36,6'
    && questions.numStats[3].label === 'Максимум' && questions.numStats[3].value === '37,2'
    && questions.numStats[4].label === 'Ответов' && Number(questions.numStats[4].value) === numbers.length
    && questions.numChart === 1 && /от 36,6 до 37,2/.test(questions.numCaption), {
      stats: questions.numStats, mean: expectedMean, caption: questions.numCaption
    });
  check('шкала: статистика + график',
    questions.scale && questions.scale.stats === 5 && questions.scale.chart === 1, questions.scale);
  check('выбор варианта: count и % на полосах',
    questions.choice && questions.choice.bars === 2
    && /\d+ · \d+%/.test(questions.choice.labels[0])
    && /ответ/.test(questions.choice.foot), questions.choice);
  check('несколько вариантов: распределение по отметкам',
    questions.multiple && questions.multiple.bars === 3
    && /Отмечено/.test(questions.multiple.foot), questions.multiple);
  check('текст/дата: сколько ответили и последние значения',
    questions.text && /Ответили/.test(questions.text.foot) && questions.text.values >= 1
    && questions.date && /Ответили/.test(questions.date.foot) && questions.date.values >= 1, {
      text: questions.text, date: questions.date
    });
  check('«Да / Нет» — отдельный блок с процентами, не текст',
    questions.yesno && questions.yesno.type === 'Да / Нет'
    && questions.yesno.sides.length === 2 && questions.yesno.stack >= 2
    && !/^\{/.test(questions.yesno.body), questions.yesno);

  await evaluate(`(()=>{
    const card=document.querySelector('[data-hd-survey-view]');
    if(card)card.scrollIntoView({block:'start'});
    return true;
  })()`);
  await sleep(400);
  await shot('09-survey-1440');
  await evaluate(`(()=>{
    const num=[...document.querySelectorAll('.hd-question')].find(e=>e.querySelector('h4')?.textContent==='Температура тела, °C');
    if(num)num.scrollIntoView({block:'center'});
    return !!num;
  })()`);
  await sleep(350);
  await shot('10-survey-questions-1440');
  await metrics(1440, 1900);
  await sleep(350);
  await shot('11-survey-full-1440');
  await metrics(1440, 1000);
  await sleep(200);

  // 6. Адаптив 390/768/1024/1440 без горизонтального скролла.
  const sizes = [[390, 844], [768, 1000], [1024, 900], [1440, 1000]];
  for (const size of sizes) {
    const width = size[0];
    const fullSet = width === 390 || width === 1440;
    await metrics(width, size[1]);
    await closePatient();
    await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
    await sleep(350);
    const homeM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        hero:Math.round(document.querySelector('.hd-cab-home-hero').getBoundingClientRect().width),
        main:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width),
        actions:[...document.querySelectorAll('.hd-cab-home-action')].map(b=>Math.round(b.getBoundingClientRect().width))
      };
    })()`);
    check('адаптив ' + width + 'px: главная без горизонтального скролла',
      homeM.docOverflowX === false && homeM.shellOverflowX === false && homeM.hero <= homeM.main, homeM);
    await shot('12-home-' + width);

    await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
    await sleep(300);
    const patientsM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      const table=document.getElementById('analyticsClientList');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        table:Math.round(table.getBoundingClientRect().width),
        main:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width),
        toolbar:Math.round(document.querySelector('.hd-cab-toolbar').getBoundingClientRect().width)
      };
    })()`);
    check('адаптив ' + width + 'px: пациенты без горизонтального скролла',
      patientsM.docOverflowX === false && patientsM.shellOverflowX === false
      && patientsM.table <= patientsM.main && patientsM.toolbar <= patientsM.main, patientsM);
    await shot('13-patients-' + width);

    await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
    await sleep(450);
    const libraryM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      const lib=document.getElementById('hdCabinetLibrary');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        lib:Math.round(lib.getBoundingClientRect().width),
        main:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width)
      };
    })()`);
    check('адаптив ' + width + 'px: «Мои опросы» без горизонтального скролла',
      libraryM.docOverflowX === false && libraryM.shellOverflowX === false && libraryM.lib <= libraryM.main, libraryM);
    if (fullSet) await shot('14-library-' + width);

    await evaluate('document.querySelector(\'[data-hd-cab-nav="settings"]\').click()');
    await sleep(350);
    const settingsM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      const panel=document.querySelector('#hdProfilePanelSettings .hd-cab-panel');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        panel:Math.round(panel.getBoundingClientRect().width),
        main:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width),
        switches:document.querySelectorAll('#hdProfilePanelSettings .hd-cab-switch').length
      };
    })()`);
    check('адаптив ' + width + 'px: настройки без горизонтального скролла',
      settingsM.docOverflowX === false && settingsM.shellOverflowX === false
      && settingsM.panel <= settingsM.main && settingsM.switches === 3, settingsM);
    if (fullSet) await shot('15-settings-' + width);

    await openPatient();
    await openSurvey();
    await evaluate(INJECT);
    await sleep(450);
    const surveyM = await evaluate(`(()=>{
      const screen=document.getElementById('hdPatientScreen');
      const cal=document.querySelector('[data-hd-survey-calendar]');
      const hero=document.querySelector('.hd-survey-hero');
      const head=document.querySelector('.hd-survey-hero-head');
      const body=document.querySelector('[data-hd-patient-body]');
      const num=[...document.querySelectorAll('.hd-question')].find(e=>e.querySelector('h4')?.textContent==='Температура тела, °C');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        screenOverflowX:screen.scrollWidth>screen.clientWidth,
        cal:Math.round(cal.getBoundingClientRect().width),
        body:Math.round(body.getBoundingClientRect().width),
        heroCols:getComputedStyle(hero).gridTemplateColumns,
        calAfterHead:cal.getBoundingClientRect().top>=head.getBoundingClientRect().bottom-1,
        numStats:num?Math.round(num.querySelector('.hd-qnum-stats').getBoundingClientRect().width):0,
        numBlock:num?Math.round(num.getBoundingClientRect().width):0,
        calDays:cal.querySelectorAll('.hd-cal-day').length
      };
    })()`);
    check('адаптив ' + width + 'px: экран опроса и календарь без скролла',
      surveyM.docOverflowX === false && surveyM.screenOverflowX === false
      && surveyM.cal <= surveyM.body && surveyM.calDays >= 28
      && surveyM.numStats <= surveyM.numBlock, surveyM);
    if (width < 900) {
      check('адаптив ' + width + 'px: календарь под шапкой опроса',
        surveyM.calAfterHead === true, surveyM.heroCols);
    } else {
      check('адаптив ' + width + 'px: календарь справа от шапки опроса',
        surveyM.calAfterHead === false && surveyM.cal <= 340, surveyM.heroCols);
    }
    await shot('16-survey-' + width);
  }

  // 7. Фокус и Esc.
  await metrics(1440, 1000);
  await sleep(250);
  const escPatient = await evaluate(`(async()=>{
    const inSurvey=!!document.querySelector('[data-hd-survey-view]');
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await new Promise(r=>setTimeout(r,400));
    const backToOverview=!!document.querySelector('[data-hd-patient-surveys]')
      &&!document.querySelector('[data-hd-survey-view]');
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await new Promise(r=>setTimeout(r,400));
    return {
      inSurvey,backToOverview,
      closed:!document.getElementById('hdPatientScreen'),
      focusReturned:document.activeElement&&document.activeElement!==document.body,
      focusTag:document.activeElement?document.activeElement.className:''
    };
  })()`);
  check('Esc: опрос → к пациенту → закрытие карточки с возвратом фокуса',
    escPatient.inSurvey === true && escPatient.backToOverview === true
    && escPatient.closed === true && escPatient.focusReturned === true, escPatient);

  const menuEsc = await evaluate(`(async()=>{
    document.getElementById('analyticsProfileButton').click();
    await new Promise(r=>setTimeout(r,250));
    const open=!document.getElementById('analyticsProfileMenu').hasAttribute('hidden');
    const inside=document.activeElement&&document.activeElement.closest
      ?!!document.activeElement.closest('#analyticsProfileMenu'):false;
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await new Promise(r=>setTimeout(r,250));
    return {
      open,inside,
      closed:document.getElementById('analyticsProfileMenu').hasAttribute('hidden'),
      focus:document.activeElement?document.activeElement.id:'',
      expanded:document.getElementById('analyticsProfileButton').getAttribute('aria-expanded')
    };
  })()`);
  check('меню профиля: фокус внутри, Esc закрывает и возвращает фокус',
    menuEsc.open === true && menuEsc.inside === true && menuEsc.closed === true
    && menuEsc.focus === 'analyticsProfileButton' && menuEsc.expanded === 'false', menuEsc);

  // Модалка «Ввести код» — Esc и возврат фокуса в библиотеку.
  await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
  await sleep(450);
  const modal = await evaluate(`(async()=>{
    const button=[...document.querySelectorAll('#hdCabinetLibrary button')].find(b=>/Ввести код/.test(b.textContent));
    if(button){button.focus();button.click();}
    await new Promise(r=>setTimeout(r,350));
    const open=!!document.querySelector('.modal-backdrop.open');
    const input=!!document.querySelector('[data-hd-redeem-input]');
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    await new Promise(r=>setTimeout(r,350));
    return {
      open,input,
      closed:document.querySelectorAll('.modal-backdrop.open').length===0,
      library:!document.getElementById('hdCabinetLibrary').hasAttribute('hidden'),
      focusInside:document.activeElement&&document.activeElement.closest?!!document.activeElement.closest('#hdCabinetLibrary'):false
    };
  })()`);
  check('«Ввести код»: Esc закрывает модалку, фокус остаётся в библиотеке',
    modal.open === true && modal.input === true && modal.closed === true
    && modal.library === true && modal.focusInside === true, modal);

  // 8. Без серверной сессии — честные пустые состояния.
  await evaluate(`(()=>{sessionStorage.removeItem('healthdiary_server_session_v1');return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('!!document.getElementById("hdHomeStatus")', 'главная без сервера');
  await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
  await sleep(300);
  const noServer = await evaluate(`(()=>{
    const home=document.getElementById('hdCabinetHome');
    return {
      status:home.querySelector('.hd-cab-home-status')?.textContent,
      rows:home.querySelectorAll('.hd-cab-home-row').length
    };
  })()`);
  check('без серверной сессии главная показывает честное пустое состояние',
    /Демонстрационный режим/.test(noServer.status || '') && noServer.rows === 0, noServer);

  const relevantErrors = consoleErrors.filter(text => /hdSurvey|hdPatient|hdClinician|hdQuestion|hdCabinet|hdCal/i.test(text));
  check('нет ошибок JS в коде кабинета', relevantErrors.length === 0, relevantErrors);
  log.push('консоль: всего ошибок ' + consoleErrors.length + ', по кабинету ' + relevantErrors.length);
  if (consoleErrors.length) log.push('фоновые: ' + JSON.stringify(consoleErrors.slice(0, 3)));
} catch (error) {
  log.push('ERROR ' + (error && error.stack || error));
  check('сценарий целиком', false, String(error && error.message || error));
} finally {
  try { await rpc('Browser.close'); } catch {}
  try { chrome.kill(); } catch {}
  fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n');
  console.log(log.join('\n'));
  process.exit(process.exitCode || 0);
}
