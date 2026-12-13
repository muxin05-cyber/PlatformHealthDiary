#!/usr/bin/env node
/**
 * audit-v293-check.mjs — headless-проверка семи правок v293 (без Puppeteer).
 *
 * Запуск (нужен статический сервер проекта):
 *   node tools/audit-v293-check.mjs http://127.0.0.1:8765
 *
 * Что проверяет:
 *   1) F5 сохраняет страницу: раздел кабинета и карточка пациента/опроса в
 *      адресе, восстановление после reload, «Назад» браузера;
 *   2) «Запомнить меня»: вход переживает новую вкладку (закрытие браузера)
 *      только с галочкой, TTL записи и очистка по выходу;
 *   3) третий период «Всё время» у графиков главной аналитики (включая данные
 *      без дат);
 *   4) «Удалить из пациентов»: подпись кнопки, подтверждение и уведомление;
 *   5) календарь прохождений — карточка с сеткой, три состояния, легенда,
 *      тёмная тема и 390 px;
 *   6) «Анализ от ИИ» — акцентный градиент и контраст;
 *   7) лендинг: актуальные снимки, отсутствие старых ссылок, 1440/390.
 * Скриншоты — в docs/audit-v293, снимки для лендинга — в img/landing.
 *
 * Бэкенд не нужен: сеть к /api/clinician/* подменяется детерминированными
 * ответами (fetch-стаб ставится до скриптов страницы), а /api/auth/* всегда
 * «недоступен», поэтому вход идёт локальным путём.
 *
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { mkdirSync, writeFileSync, mkdtempSync, readFileSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const siteRoot = join(repoRoot, 'HealthDiary_Constructor');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = join(repoRoot, 'docs', 'audit-v293');
const landingDir = join(siteRoot, 'img', 'landing');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const shotsOnly = process.argv.includes('--shots-only');
const skipShots = process.argv.includes('--no-shots');

const P1 = '5e0f2a26-1d1c-4c47-9c3a-0b7a2f1a9c11';
const T1 = '8b1d3c44-2a5a-4d2e-8f3b-77c1a9d2e333';
const P2 = '6a2b7c88-3f7e-4b91-a1c2-5d8e9f0a1b22';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      const text = await response.text();
      if (response.ok) return text;
    } catch {
      /* ещё не поднялся */
    }
    if (Date.now() - started > timeoutMs) throw new Error(`не дождались ${url}`);
    await sleep(200);
  }
}

class Cdp {
  constructor(socket) {
    this.socket = socket;
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = [];
    socket.addEventListener('message', (event) => {
      let message;
      try {
        message = JSON.parse(typeof event.data === 'string' ? event.data : String(event.data));
      } catch {
        return;
      }
      if (message.id && this.pending.has(message.id)) {
        const { resolve, reject } = this.pending.get(message.id);
        this.pending.delete(message.id);
        if (message.error) reject(new Error(`${message.error.message} (${message.error.code})`));
        else resolve(message.result);
        return;
      }
      for (const listener of this.listeners) listener(message);
    });
  }

  send(method, params = {}, sessionId) {
    const id = this.nextId++;
    const payload = { id, method, params };
    if (sessionId) payload.sessionId = sessionId;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify(payload));
      setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id);
          reject(new Error(`таймаут CDP-команды ${method}`));
        }
      }, 25000);
    });
  }

  on(listener) {
    this.listeners.push(listener);
  }
}

async function connect(wsUrl) {
  const socket = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, { once: true });
    socket.addEventListener('error', () => reject(new Error('не удалось подключиться к DevTools')), { once: true });
  });
  return new Cdp(socket);
}

/* ── фальшивый backend ─────────────────────────────────────────────────────
 * Стаб ставится до скриптов страницы. /api/auth/* всегда падает (офлайн →
 * локальный вход), остальные запросы получают детерминированные данные.
 * Даты считаются от «сейчас» браузера, поэтому «Всё время» и календарь
 * проверяются на живых относительных датах, а не на жёстких числах.
 */
function bootstrapScript(seed) {
  return `(function(){
  var P='${P1}', T='${T1}', P2='${P2}';
  var pad=function(n){return String(n).padStart(2,'0')};
  var day=function(offset){var d=new Date();d.setHours(0,0,0,0);d.setDate(d.getDate()-offset);return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())};
  var moment=function(offset){return day(offset)+'T09:'+pad(10+(offset%40))+':00'};
  /* Прохождения текущего месяца: календарь открывается на нём, поэтому нужны
     и завершённые дни, и незавершённые — иначе состояния не проверить.
     v297: сегодняшнее прохождение ставится на две минуты назад. Кабинет
     намеренно не учитывает будущие прохождения (hdPatientPastPassages), а
     прежние 10:(20+N) до полудня попадали в будущее — стенд падал утром и
     сразу после полуночи с «0 незавершённых дней». */
  var now=new Date();
  var monthDay=function(dayNumber){return now.getFullYear()+'-'+pad(now.getMonth()+1)+'-'+pad(dayNumber)};
  var localStamp=function(date){
    return date.getFullYear()+'-'+pad(date.getMonth()+1)+'-'+pad(date.getDate())
      +'T'+pad(date.getHours())+':'+pad(date.getMinutes())+':'+pad(date.getSeconds());
  };
  var monthMoment=function(dayNumber){
    if(dayNumber===now.getDate())return localStamp(new Date(Date.now()-2*60*1000));
    return monthDay(dayNumber)+'T10:'+pad(20+dayNumber)+':00';
  };
  var todayNum=now.getDate();
  var thisMonth=[];
  for(var d=1;d<=todayNum;d+=1){
    if(d===todayNum)thisMonth.push({id:'month-'+d,day:d,status:'active',answered:0});
    else if(d%3===0)thisMonth.push({id:'month-'+d,day:d,status:'partial',answered:6});
    else thisMonth.push({id:'month-'+d,day:d,status:'completed',answered:12});
  }
  var patients=[
    {patientId:P,firstName:'Анна',secondName:'Петрова',email:'anna.petrova@example.com',
     total:8,completed:6,lastSurveyTitle:'Дневник головной боли',lastSurveyStatusCode:'completed',
     lastActivityAt:moment(2),addedAt:moment(140),createdAt:moment(140)},
    {patientId:P2,firstName:'Игорь',secondName:'Соколов',email:'igor.sokolov@example.com',
     total:4,completed:3,lastSurveyTitle:'Шкала тревоги',lastSurveyStatusCode:'partial',
     lastActivityAt:moment(9),addedAt:moment(20),createdAt:moment(20)}
  ];
  var surveys=[
    {id:'inst-1',templateId:T,title:'Дневник головной боли',date:day(31),startedAt:moment(31),statusCode:'completed',respondentCode:'patient',questionsAnswered:12,questionsTotal:12,assignedByMe:true},
    {id:'inst-2',templateId:T,title:'Дневник головной боли',date:day(24),startedAt:moment(24),statusCode:'completed',respondentCode:'patient',questionsAnswered:12,questionsTotal:12,assignedByMe:true},
    {id:'inst-3',templateId:T,title:'Дневник головной боли',date:day(17),startedAt:moment(17),statusCode:'partial',respondentCode:'patient',questionsAnswered:5,questionsTotal:12,assignedByMe:true},
    {id:'inst-4',templateId:T,title:'Дневник головной боли',date:day(11),startedAt:moment(11),statusCode:'completed',respondentCode:'patient',questionsAnswered:12,questionsTotal:12,assignedByMe:true},
    {id:'inst-5',templateId:T,title:'Дневник головной боли',date:day(6),startedAt:moment(6),statusCode:'completed',respondentCode:'patient',questionsAnswered:12,questionsTotal:12,assignedByMe:true}
  ].concat(thisMonth.map(function(item){
    return {id:item.id,templateId:T,title:'Дневник головной боли',
      date:monthDay(item.day),startedAt:monthMoment(item.day),
      statusCode:item.status,respondentCode:'patient',
      questionsAnswered:item.answered,questionsTotal:12,assignedByMe:true};
  }));
  var detail={patientId:P,firstName:'Анна',secondName:'Петрова',email:'anna.petrova@example.com',
    total:8,completed:6,
    profile:{firstName:'Анна',secondName:'Петрова',age:34,placeOfInhabit:'Москва',
      allergies:['Пенициллин'],chronicDiseases:[{name:'Мигрень'}],
      medications:[{name:'Магний B6',dosage:'2 таблетки в день'}],
      healthNotes:'Наблюдается с 2024 года, эпизоды 2–3 раза в месяц.'}};
  var events=[
    {id:'e1',type:'patient_added',at:moment(140),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e2',type:'patient_added',at:moment(52),patient:{patientId:P2,firstName:'Игорь',secondName:'Соколов'},details:{}},
    {id:'e3',type:'note_added',at:moment(20),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e4',type:'survey_completed',at:moment(31),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e5',type:'survey_completed',at:moment(24),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e6',type:'survey_completed',at:moment(11),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e7',type:'survey_completed',at:moment(6),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e8',type:'survey_completed',at:moment(2),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e9',type:'survey_completed',at:moment(170),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e10',type:'survey_completed',at:moment(95),patient:{patientId:P,firstName:'Анна',secondName:'Петрова'},details:{}}
  ];
  window.__hdCanned={patients:patients,surveys:surveys,detail:detail,events:events};
  function route(url,method){
    if(url.indexOf('/api/clinician/patients/removed')>=0)return [];
    if(url.indexOf('/api/clinician/patients/all')>=0)return patients;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys\\/[^/]+\\/start/.test(url))return {id:'instance-new',templateId:T,date:day(0),statusCode:'active',questionsTotal:12,questionsAnswered:0};
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys/.test(url))return surveys;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/notes/.test(url))return method==='GET'?[]:{id:'note-1',text:'Тестовая заметка',createdAt:moment(1)};
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/mine/.test(url))return null;
    if(/\\/api\\/clinician\\/patients\\/[^/]+$/.test(url))return detail;
    if(/\\/api\\/clinician\\/patients(\\?|$)/.test(url))return patients;
    if(url.indexOf('/api/clinician/history')>=0)return events;
    if(/\\/api\\/clinician\\/instances\\//.test(url))return {id:'inst-1',patientId:P,templateId:T,statusCode:'completed',questions:[]};
    if(url.indexOf('/api/clinician/surveys')>=0)return [];
    if(url.indexOf('/api/clinician/favorites')>=0)return [];
    if(url.indexOf('/api/clinician/profile')>=0)return {};
    return [];
  }
  var origFetch=window.fetch?window.fetch.bind(window):null;
  window.fetch=function(input,init){
    var url=String(input&&input.url?input.url:input);
    /* Бэкенда авторизации в проверке нет: офлайн → локальная учётная запись. */
    if(url.indexOf('/api/auth/')>=0)return Promise.reject(new TypeError('offline (audit)'));
    var method=String(init&&init.method||'GET').toUpperCase();
    var data=route(url,method);
    return Promise.resolve(new Response(JSON.stringify(data===undefined?null:data),{
      status:200,headers:{'Content-Type':'application/json'}
    }));
  };
  ${seed || ''}
})();`;
}

/* ▸ семена хранилища: то, что пользователь «уже сделал» до проверки */
const SEED = {
  analytics: `
  try{
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'analytics',email:'anna.doc@example.com',name:'Анна Петрова',loginAt:new Date().toISOString()}));
    sessionStorage.setItem('healthdiary_server_session_v1',JSON.stringify({accountId:'acc-1',email:'anna.doc@example.com',displayName:'Анна Петрова',token:'audit-token'}));
    sessionStorage.setItem('healthdiary_role','analytics');
  }catch(e){}`,
  'local-account': `
  try{
    localStorage.setItem('healthdiary_registered_users_v1',JSON.stringify({analytics:[{email:'anna.doc@example.com',password:'secret123',name:'Анна Петрова',firstName:'Анна',lastName:'Петрова'}],creator:[]}));
  }catch(e){}`,
  creator: `
  try{
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'creator',email:'arch@example.com',name:'Архитектор опросов',loginAt:new Date().toISOString()}));
    sessionStorage.setItem('healthdiary_role','creator');
  }catch(e){}`,
  builder: `
  try{
    localStorage.setItem('healthdiary_builder_payload_v1',JSON.stringify(window.__hdAuditBuilderPayload||{}));
  }catch(e){}`,
  /* Снимки для лендинга — всегда в светлой теме: интерфейс кабинета показывает
     то оформление, которое выбрано в настройках этого браузера. */
  'analytics-light': `
  try{
    localStorage.setItem('healthdiary_doctor_settings_v1','{"theme":"light","fontSize":"normal","language":"ru"}');
    localStorage.removeItem('healthdiary_creator_settings_v1');
  }catch(e){}`,
};

let cdp = null;
const results = [];
const pageErrors = [];

function ok(name, detail) {
  results.push({ ok: true, name, detail });
  console.log(`  OK   ${name}${detail ? ` — ${detail}` : ''}`);
}
function fail(name, detail) {
  results.push({ ok: false, name, detail });
  console.log(`  FAIL ${name}${detail ? ` — ${detail}` : ''}`);
}
function check(name, condition, detail) {
  if (condition) ok(name, detail);
  else fail(name, detail);
  return !!condition;
}

class Page {
  constructor(sessionId, targetId) {
    this.sessionId = sessionId;
    this.targetId = targetId;
    this.exceptions = [];
    this.consoleErrors = [];
    this.loadWaiters = [];
    cdp.on((message) => {
      if (message.sessionId !== this.sessionId) return;
      const { method, params } = message;
      if (method === 'Page.loadEventFired') {
        const waiters = this.loadWaiters.splice(0);
        waiters.forEach((resolve) => resolve());
      }
      if (method === 'Runtime.exceptionThrown') {
        const details = params.exceptionDetails || {};
        this.exceptions.push(details.exception?.description || details.text || 'исключение');
      }
      if (method === 'Runtime.consoleAPICalled' && params.type === 'error') {
        this.consoleErrors.push((params.args || []).map((arg) => arg.value ?? arg.description ?? '?').join(' '));
      }
    });
  }

  waitLoad(timeout = 20000) {
    return new Promise((resolve) => {
      const timer = setTimeout(resolve, timeout);
      this.loadWaiters.push(() => {
        clearTimeout(timer);
        resolve();
      });
    });
  }

  async eval(expression) {
    const result = await cdp.send('Runtime.evaluate', {
      expression: `(async function(){ ${expression} })()`,
      awaitPromise: true,
      returnByValue: true,
    }, this.sessionId);
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text || 'ошибка evaluate');
    }
    return result.result.value;
  }

  async waitUntil(expression, timeout = 8000, step = 120) {
    const started = Date.now();
    for (;;) {
      const value = await this.eval(`return (${expression});`).catch(() => false);
      if (value) return value;
      if (Date.now() - started > timeout) return false;
      await sleep(step);
    }
  }

  async navigate(url) {
    await cdp.send('Page.navigate', { url }, this.sessionId);
    await this.waitLoad();
    await sleep(400);
  }

  async reload() {
    await cdp.send('Page.reload', {}, this.sessionId);
    await this.waitLoad();
    await sleep(600);
  }

  async screenshot(file, options = {}) {
    let clip = options.clip;
    if (options.selector) {
      clip = await this.eval(`
        const el=document.querySelector(${JSON.stringify(options.selector)});
        if(!el)return null;
        const r=el.getBoundingClientRect();
        return {x:Math.max(0,r.x),y:Math.max(0,r.y),width:Math.round(r.width),height:Math.round(r.height)};`);
      if (!clip || !clip.width || !clip.height) throw new Error(`элемент не найден: ${options.selector}`);
    }
    if (options.fullPage) {
      const metrics = await cdp.send('Page.getLayoutMetrics', {}, this.sessionId);
      const size = metrics.cssContentSize || metrics.contentSize;
      clip = { x: 0, y: 0, width: Math.ceil(size.width), height: Math.ceil(size.height), scale: 1 };
    }
    const shot = await cdp.send('Page.captureScreenshot', {
      format: 'webp',
      quality: options.quality || 86,
      captureBeyondViewport: !!options.fullPage || !!clip,
      ...(clip ? { clip: { ...clip, scale: options.scale || 1 } } : {}),
    }, this.sessionId);
    const buffer = Buffer.from(shot.data, 'base64');
    writeFileSync(file, buffer);
    return buffer.length;
  }

  close() {
    return cdp.send('Target.closeTarget', { targetId: this.targetId }).catch(() => {});
  }
}

async function newPage(options = {}) {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const page = new Page(sessionId, targetId);
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('Log.enable', {}, sessionId);
  await cdp.send('Network.enable', {}, sessionId);
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: options.width || 1440,
    height: options.height || 900,
    deviceScaleFactor: 1,
    mobile: !!options.mobile,
  }, sessionId);
  await cdp.send('Page.addScriptToEvaluateOnNewDocument', {
    source: bootstrapScript(options.seed || ''),
  }, sessionId);
  await page.navigate(options.url || `${baseUrl}/index.html`);
  return page;
}

const state = (page) => page.eval('return JSON.stringify({hash:location.hash,view:__hdPatientState?__hdPatientState.view:"",survey:__hdPatientState?String(__hdPatientState.surveyTemplateId||""):"",patient:__hdPatientState?String(__hdPatientState.patient.patientId||""):""});');

/* Оформление — общая настройка браузера, поэтому проверки явно ставят тему:
   иначе снимок «светлой темы» может достаться от предыдущего сценария. */
async function forceTheme(page, theme) {
  await page.eval(`
    try{
      const key='healthdiary_doctor_settings_v1';
      const settings=JSON.parse(localStorage.getItem(key)||'{}');
      settings.theme='${theme}';
      localStorage.setItem(key,JSON.stringify(settings));
    }catch(e){}
    document.documentElement.setAttribute('data-hd-theme','${theme}');
    return true;`);
  await sleep(250);
}

/* ── 1. F5 сохраняет страницу ─────────────────────────────────────────── */
async function checkPageRestore() {
  console.log('\n1. Перезагрузка сохраняет страницу (analytics.html)');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  const listReady = await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 9000);
  if (!check('список пациентов загружен (заглушка API)', listReady, `${listReady} строк`)) return;

  await page.eval("hdCabinetGo('patients');");
  await sleep(200);
  check('раздел «Пациенты» записан в адрес', (await page.eval('return location.hash;')) === '#view=patients',
    await page.eval('return location.hash;'));

  await page.eval("document.querySelector('.analytics-client-row').click();");
  const opened = await page.waitUntil("!!document.getElementById('hdPatientScreen')", 6000);
  check('карточка пациента открылась', opened);
  check('адрес карточки — #patient=<id>', (await page.eval('return location.hash;')) === `#patient=${P1}`,
    await page.eval('return location.hash;'));

  await page.eval(`hdPatientOpenSurvey('${T1}','Дневник головной боли');`);
  const surveyReady = await page.waitUntil("!!document.querySelector('[data-hd-survey-calendar]')", 9000);
  check('экран опроса с календарём отрисован', surveyReady);
  const hashSurvey = await page.eval('return location.hash;');
  check('адрес опроса — #patient=<id>&survey=<templateId>', hashSurvey === `#patient=${P1}&survey=${T1}`, hashSurvey);

  await page.eval("hdPatientSetView('journal');");
  await sleep(250);
  const hashJournal = await page.eval('return location.hash;');
  check('шаг «журнал» тоже в адресе', hashJournal === `#patient=${P1}&survey=${T1}&step=journal`, hashJournal);

  /* --- F5: полная перезагрузка документа --- */
  await page.reload();
  const restored = await page.waitUntil("!!document.getElementById('hdPatientScreen')", 12000);
  await sleep(600);
  const afterReload = JSON.parse(await state(page));
  check('после F5 открыта та же карточка, опрос и шаг журнала',
    restored && afterReload.survey === T1 && afterReload.view === 'journal', JSON.stringify(afterReload));
  check('раздел после F5 — «Пациенты», а не «Главная»',
    await page.eval("return document.getElementById('hdCabinetPatients').hidden===false;"));

  /* --- «Назад» браузера: журнал → опрос → карточка → список --- */
  await page.eval('history.back();');
  await page.waitUntil("__hdPatientState&&__hdPatientState.view==='survey'", 5000);
  check('«Назад» вернул из журнала на экран опроса', (await page.eval("return __hdPatientState?__hdPatientState.view:'';")) === 'survey');
  const calendarBack = await page.waitUntil("!!document.querySelector('[data-hd-survey-calendar]')", 5000);
  check('экран опроса после «Назад» отрисован с календарём', !!calendarBack);
  await page.screenshot(join(outDir, '02-analytics-after-reload-1440.webp'));

  await page.eval('history.back();');
  await page.waitUntil("__hdPatientState&&__hdPatientState.view==='overview'", 5000);
  check('«Назад» вернул из опроса в карточку', (await page.eval("return __hdPatientState?__hdPatientState.view:'';")) === 'overview');

  await page.eval('history.back();');
  await page.waitUntil("!document.getElementById('hdPatientScreen')", 5000);
  const closedHash = await page.eval('return location.hash;');
  check('«Назад» закрыл карточку и вернул список', closedHash === '#view=patients', closedHash);

  /* --- раздел после F5 тоже сохраняется --- */
  await page.eval("hdCabinetGo('settings');");
  await sleep(200);
  await page.reload();
  await page.waitUntil("!!document.getElementById('hdProfileScreen')", 6000);
  const settingsKept = await page.eval("return document.getElementById('hdCabinetSettings')?document.getElementById('hdCabinetSettings').hidden===false:(document.getElementById('hdProfileScreen')&&document.getElementById('hdProfileScreen').hidden===false);");
  check('раздел «Настройки» сохраняется после F5', !!settingsKept,
    await page.eval("return document.getElementById('hdProfileScreen').dataset.hdScreen||'';"));
  await page.screenshot(join(outDir, '01-analytics-settings-after-reload-1440.webp'));

  /* --- dashboard.html: раздел кабинета архитектора --- */
  const dash = await newPage({ url: `${baseUrl}/dashboard.html`, seed: SEED.creator });
  await dash.waitUntil("typeof hdCreatorGo==='function'", 8000);
  await dash.eval("hdCreatorGo('settings');");
  await sleep(250);
  const dashHash = await dash.eval('return location.hash;');
  check('dashboard: раздел записан в адрес', dashHash === '#view=settings', dashHash);
  await dash.reload();
  const dashKept = await dash.waitUntil("document.getElementById('hdCreatorSettingsScreen')&&document.getElementById('hdCreatorSettingsScreen').hidden===false", 8000);
  const dashDiag = await dash.eval("return JSON.stringify({hash:location.hash,page:document.body.dataset.page,view:typeof __hdCreatorView==='undefined'?'?':__hdCreatorView});");
  check('dashboard: раздел сохраняется после F5', !!dashKept, dashDiag);
  await dash.eval("hdCreatorGo('surveys');");
  await sleep(200);
  await dash.eval('history.back();');
  await dash.waitUntil("document.getElementById('hdCreatorSettingsScreen').hidden===false", 5000);
  check('dashboard: «Назад» браузера переключает раздел', await dash.eval("return document.getElementById('hdCreatorSettingsScreen').hidden===false;"));
  pageErrors.push(...page.exceptions, ...dash.exceptions);
  await dash.close();
  await page.close();
}

/* ── 1b. Конструктор: F5 не теряет открытый опрос ─────────────────────── */
function builderSeed() {
  return `${SEED.analytics}
  try{localStorage.setItem('healthdiary_builder_payload_v1',${JSON.stringify(JSON.stringify(BUILDER_PAYLOAD))});}catch(e){}`;
}

async function checkBuilderRestore() {
  console.log('\n1b. Конструктор: F5 сохраняет открытый опрос');
  const page = await newPage({ url: `${baseUrl}/builder.html`, seed: builderSeed() });
  const ready = await page.waitUntil("typeof questions!=='undefined'&&questions.length===4", 9000);
  if (!check('конструктор открыл опрос из переданных данных', ready)) {
    pageErrors.push(...page.exceptions);
    await page.close();
    return;
  }
  const before = JSON.parse(await page.eval("return JSON.stringify({count:questions.length,title:surveyMeta.title||'',sections:sections.length});"));
  await page.reload();
  const again = await page.waitUntil("typeof questions!=='undefined'&&questions.length>0", 9000);
  const after = JSON.parse(await page.eval("return JSON.stringify({count:typeof questions!=='undefined'?questions.length:0,title:typeof surveyMeta!=='undefined'?(surveyMeta.title||''):'',sections:typeof sections!=='undefined'?sections.length:0,page:document.body.dataset.page});"));
  check('после F5 в конструкторе тот же опрос и то же число вопросов',
    !!again && after.count === before.count && after.title === before.title, JSON.stringify(after));
  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── 2. «Запомнить меня» ──────────────────────────────────────────────── */
async function loginAs(page, remember) {
  await page.eval(`
    document.getElementById('loginEmail').value='anna.doc@example.com';
    document.getElementById('loginPassword').value='secret123';
    document.getElementById('rememberLogin').checked=${remember ? 'true' : 'false'};
    document.getElementById('loginForm').requestSubmit();
    return true;`);
  await page.waitUntil("document.body.dataset.page==='analytics'", 9000);
}

async function checkRememberMe() {
  console.log('\n2. «Запомнить меня» на входе');
  const login = await newPage({ url: `${baseUrl}/login.html?role=analytics`, seed: SEED['local-account'] });
  await login.waitUntil("typeof hdRememberInit==='function'", 6000);
  const label = await login.eval("return document.querySelector('#rememberLogin').closest('label').textContent.trim();");
  check('чекбокс на входе подписан «Запомнить меня»', label === 'Запомнить меня', label);
  await login.screenshot(join(outDir, '08-login-remember-1440.webp'), { selector: '.login-card' });

  await loginAs(login, true);
  const stored = await login.eval(`return JSON.stringify({
    ls:!!localStorage.getItem('healthdiary_remember_login_v1'),
    rec:JSON.parse(localStorage.getItem('healthdiary_remember_login_v1')||'null'),
    ss:!!sessionStorage.getItem('healthdiary_auth_v1')
  });`);
  const parsed = JSON.parse(stored);
  check('с галочкой вход сохранён в localStorage', parsed.ls === true);
  check('в сохранённой записи есть роль пользователя',
    !!(parsed.rec && parsed.rec.auth && parsed.rec.auth.role === 'analytics'),
    parsed.rec && parsed.rec.auth ? parsed.rec.auth.role : 'нет auth');
  const ttlDays = parsed.rec ? Math.round((parsed.rec.expiresAt - parsed.rec.savedAt) / 86400000) : 0;
  check('срок хранения — 30 дней', ttlDays === 30, `${ttlDays} дн.`);

  /* Серверная сессия с галочкой тоже становится «долгой»: токен живёт в записи
     и достаётся из неё, когда sessionStorage вкладки пуст. */
  const sessionRecord = await login.eval(`
    hdStoreServerSession({accountId:'acc-9',email:'anna.doc@example.com',displayName:'Анна Петрова',token:'audit-token'},true);
    sessionStorage.removeItem('healthdiary_server_session_v1');
    return JSON.stringify({
      stored:!!(hdRememberRead()&&hdRememberRead().session&&hdRememberRead().session.token==='audit-token'),
      session:(hdServerSession()||{}).token||''
    });`);
  const sessionParsed = JSON.parse(sessionRecord);
  check('серверный токен сохраняется в «долгой» записи', sessionParsed.stored === true);
  check('токен восстанавливается из записи после очистки вкладки', sessionParsed.session === 'audit-token', sessionParsed.session);

  /* «Перезапуск браузера»: новая вкладка — своя sessionStorage, общий localStorage */
  const restart = await newPage({ url: `${baseUrl}/analytics.html`, seed: '' });
  const stayed = await restart.waitUntil("!!document.querySelector('.hd-cab-main')", 8000);
  const finalUrl = await restart.eval('return location.pathname;');
  check('после «перезапуска» вход сохранился с галочкой', stayed && finalUrl === '/analytics.html', finalUrl);
  check('кабинет узнал роль из сохранённой сессии',
    (await restart.eval("return (getAuth()||{}).role||'';")) === 'analytics');
  await restart.close();

  /* Без галочки: тот же сценарий должен разлогинить */
  const plain = await newPage({ url: `${baseUrl}/login.html?role=analytics`, seed: SEED['local-account'] });
  await plain.waitUntil("typeof hdRememberInit==='function'", 6000);
  await plain.eval("localStorage.removeItem('healthdiary_remember_login_v1');localStorage.removeItem('healthdiary_remember_login_pref_v1');");
  await loginAs(plain, false);
  const plainStored = await plain.eval(`return JSON.stringify({
    ls:!!localStorage.getItem('healthdiary_remember_login_v1'),
    ss:!!sessionStorage.getItem('healthdiary_auth_v1')
  });`);
  const plainParsed = JSON.parse(plainStored);
  check('без галочки в localStorage ничего нет', plainParsed.ls === false);
  check('без галочки вход живёт в sessionStorage вкладки', plainParsed.ss === true);

  const restart2 = await newPage({ url: `${baseUrl}/analytics.html`, seed: '' });
  await restart2.waitUntil("document.body.dataset.page==='roles'||!!document.querySelector('.hd-cab-main')", 8000);
  const url2 = await restart2.eval('return location.pathname;');
  check('без галочки после «перезапуска» кабинет требует вход', url2 === '/roles.html', url2);
  check('без галочки новая вкладка не авторизована',
    (await restart2.eval("return !!(typeof getAuth==='function'?getAuth():sessionStorage.getItem('healthdiary_auth_v1'));")) === false);
  await restart2.close();

  /* Истёкший срок: запись удаляется, вход не восстанавливается */
  const expired = await newPage({ url: `${baseUrl}/login.html?role=analytics`, seed: SEED['local-account'] });
  await expired.waitUntil("typeof getAuth==='function'", 6000);
  await expired.eval(`
    localStorage.setItem('healthdiary_remember_login_v1',JSON.stringify({
      auth:{role:'analytics',email:'old@example.com',name:'Старый'},
      session:{token:'old'},
      savedAt:Date.now()-40*24*3600*1000,
      expiresAt:Date.now()-10*24*3600*1000
    }));
    return true;`);
  const expiredResult = await expired.eval(`return JSON.stringify({auth:getAuth(),left:!!localStorage.getItem('healthdiary_remember_login_v1')});`);
  const expiredParsed = JSON.parse(expiredResult);
  check('просроченная запись (40 дней) не восстанавливает вход', expiredParsed.auth === null);
  check('просроченная запись удаляется из localStorage', expiredParsed.left === false);

  /* Выход гасит сохранённый вход */
  await expired.eval(`
    localStorage.setItem('healthdiary_remember_login_v1',JSON.stringify({auth:{role:'analytics',email:'a@b.c',name:'А'},session:{token:'t'},savedAt:Date.now(),expiresAt:Date.now()+86400000}));
    return true;`);
  await expired.eval("if(typeof hdRememberClear==='function')hdRememberClear();return true;");
  check('выход (hdRememberClear) стирает сохранённый вход',
    (await expired.eval("return !!localStorage.getItem('healthdiary_remember_login_v1');")) === false);
  await expired.close();

  pageErrors.push(...login.exceptions, ...plain.exceptions);
  await login.close();
  await plain.close();
}

/* ── 3. «Всё время» ───────────────────────────────────────────────────── */
async function checkAllTime() {
  console.log('\n3. Третий период «Всё время»');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('[data-hd-home-chart-range]').length===3", 8000);
  const chips = await page.eval("return Array.from(document.querySelectorAll('[data-hd-home-chart-range]')).map(b=>b.textContent.trim()).join('|');");
  check('в переключателе три периода', chips === '7 дней|30 дней|Всё время', chips);

  await page.eval("document.querySelector('[data-hd-home-chart-range=\"all\"]').click();");
  await sleep(400);
  const snapshot = JSON.parse(await page.eval(`return JSON.stringify({
    hash:location.hash,
    active:Array.from(document.querySelectorAll('[data-hd-home-chart-range]')).filter(b=>b.classList.contains('active')).map(b=>b.textContent.trim()),
    passCaption:(document.querySelector('#hdHomeChartPassages .hd-home-chart-total')||{}).textContent||'',
    passBars:document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar').length,
    barsWithValue:Array.from(document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar u')).filter(u=>parseFloat(u.style.height)>0).length,
    patCaption:(document.querySelector('#hdHomeChartPatients .hd-home-chart-total')||{}).textContent||'',
    patDots:document.querySelectorAll('#hdHomeChartPatients .hd-home-trend-dot').length,
    axisLabels:Array.from(document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar small')).map(s=>s.textContent.trim()).filter(t=>t&&t!=='\\u00a0').slice(0,6),
    nan:/NaN|undefined|null/.test(document.querySelector('#hdHomeChart').textContent),
    barLabels:Array.from(document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar')).map(b=>b.getAttribute('aria-label')).slice(0,3)
  });`));
  check('«Всё время» — активный чип', snapshot.active.length === 1 && snapshot.active[0] === 'Всё время', snapshot.active.join(','));
  check('подпись прохождений говорит «за всё время»', /за всё время/.test(snapshot.passCaption), snapshot.passCaption);
  check('столбики нарисованы', snapshot.passBars > 0 && snapshot.barsWithValue > 0, `${snapshot.passBars} корзин, ${snapshot.barsWithValue} с данными`);
  check('линия «Пациенты» нарисована', snapshot.patDots > 1, `${snapshot.patDots} точек`);
  check('подпись «Пациенты» считает добавления за всё время', /за всё время/.test(snapshot.patCaption), snapshot.patCaption);
  check('подписи корзин — месяцы/дни, без NaN', !snapshot.nan && snapshot.axisLabels.length > 0, snapshot.axisLabels.join(' '));
  const groupAria = await page.eval("return (document.querySelector('#hdHomeChartPassages .hd-home-chart-bars')||{}).getAttribute?document.querySelector('#hdHomeChartPassages .hd-home-chart-bars').getAttribute('aria-label'):'';");
  check('сводная aria-подпись графика называет период', /за всё время/.test(groupAria), groupAria);
  /* Панель выше вьюпорта: временно увеличиваем окно, чтобы элемент целиком
     попал на кадр (скролл-контейнер кабинета прокручивается плавно, и клип по
     элементу успевал «уехать»). */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1900, deviceScaleFactor: 1, mobile: false }, page.sessionId);
  await page.eval("document.querySelector('.hd-cab-home-chart-panel').scrollIntoView({block:'center',behavior:'instant'});return true;");
  await sleep(500);
  await page.screenshot(join(outDir, '03-analytics-alltime-1440.webp'), { selector: '.hd-cab-home-chart-panel' });
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false }, page.sessionId);
  await sleep(300);

  /* 7 и 30 дней продолжают работать */
  await page.eval("document.querySelector('[data-hd-home-chart-range=\"30\"]').click();");
  await sleep(300);
  const bars30 = await page.eval("return document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar').length;");
  check('переключение на «30 дней» даёт 30 корзин', bars30 === 30, String(bars30));

  /* Данных без дат — не должно быть ни исключения, ни NaN */
  const noDates = await page.eval(`
    __hdCabinetPatients=[{patientId:'nodate-1',firstName:'Без',secondName:'Дат',total:2,completed:1}];
    __hdHomeEvents=[];
    const before=document.querySelector('#hdHomeChart').textContent;
    hdHomeChartRange('all');
    return JSON.stringify({
      text:document.querySelector('#hdHomeChart').textContent,
      bars:document.querySelectorAll('#hdHomeChartPassages .hd-home-chart-bar').length,
      nan:/NaN|undefined/.test(document.querySelector('#hdHomeChart').textContent)
    });`);
  const noDatesParsed = JSON.parse(noDates);
  check('«Всё время» без дат не ломает графики', !noDatesParsed.nan && noDatesParsed.bars >= 1,
    `${noDatesParsed.bars} корзин, NaN=${noDatesParsed.nan}`);

  /* 390 px */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId);
  await page.eval("hdHomeChartRange('all');document.getElementById('hdCabinetHome').hidden=false;return true;");
  await sleep(400);
  const overflow = await page.eval(`return JSON.stringify({
    doc:document.documentElement.scrollWidth,
    win:window.innerWidth,
    chart:document.getElementById('hdHomeChart').scrollWidth,
    box:document.getElementById('hdHomeChart').clientWidth
  });`);
  const overflowParsed = JSON.parse(overflow);
  check('на 390 px графики не вылезают за экран',
    overflowParsed.chart <= overflowParsed.box + 2, `${overflowParsed.chart} из ${overflowParsed.box}`);
  await page.eval("document.getElementById('hdCabinetHome').scrollIntoView();return true;");
  await page.screenshot(join(outDir, '04-analytics-alltime-390.webp'));

  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── 4. «Удалить из пациентов» ────────────────────────────────────────── */
async function checkRemoveButton() {
  console.log('\n4. «Удалить из пациентов» в «Моих пациентах»');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 9000);
  await page.eval("hdCabinetGo('patients');");
  await sleep(300);
  const label = await page.eval("return (document.querySelector('.hd-cab-row-action-remove')||{}).textContent||'';");
  check('кнопка в строке подписана «Удалить из пациентов»', label === 'Удалить из пациентов', label);
  const aria = await page.eval("return document.querySelector('.hd-cab-row-action-remove').getAttribute('aria-label');");
  check('aria-label кнопки объясняет действие', /Удалить пациента/.test(aria), aria);

  const flow = await page.eval(`
    const asked=[];
    window.confirm=(text)=>{asked.push(text);return true;};
    const patient=__hdCabinetPatients[0];
    const button=document.querySelector('.hd-cab-row-action-remove');
    await hdClinicianRemovePatient(patient,button);
    await new Promise(r=>setTimeout(r,150));
    return JSON.stringify({asked:asked[0]||'',toast:(document.getElementById('toast')||{}).textContent||'',rows:document.querySelectorAll('.hd-cab-row').length,removedName:hdPatientDisplayName(patient)});`);
  const flowParsed = JSON.parse(flow);
  check('подтверждение называет действие «Удалить»', /Удалить пациента/.test(flowParsed.asked), flowParsed.asked.split('\n')[0]);
  check('подтверждение объясняет последствия и возврат', /вернуть можно в «Истории»/.test(flowParsed.asked));
  check('после действия приходит уведомление', /удалён из «Моих пациентов»/.test(flowParsed.toast), flowParsed.toast);
  check('пациент исчез из списка', flowParsed.rows === 1, `${flowParsed.rows} строк осталось`);

  await page.eval("hdCabinetGo('patients');return true;");
  await page.screenshot(join(outDir, '07-patients-delete-button-1440.webp'), { selector: '.hd-cab-table-panel' });

  /* Таблица не должна вылезать за панель на узком ноутбуке: колонка действия
     стала шире, и раньше это грозило горизонтальным скроллом. */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1024, height: 900, deviceScaleFactor: 1, mobile: false }, page.sessionId);
  await sleep(400);
  const narrow = JSON.parse(await page.eval(`return JSON.stringify({
    panel:document.querySelector('.hd-cab-table-panel').clientWidth,
    table:document.querySelector('.hd-cab-table').scrollWidth,
    label:(document.querySelector('.hd-cab-row-action-remove')||{}).textContent||'',
    rows:document.querySelectorAll('.hd-cab-row').length,
    head:(document.querySelector('.hd-cab-table-head span:nth-child(3)')||{}).textContent||''
  });`));
  check('на 1024 px таблица пациентов помещается в панель',
    narrow.table <= narrow.panel + 2, `таблица ${narrow.table} ≤ панель ${narrow.panel}`);
  check('на 1024 px подпись кнопки не обрезана',
    narrow.label === 'Удалить из пациентов' && narrow.rows > 0, `${narrow.rows} строк, «${narrow.head}»`);
  await page.screenshot(join(outDir, '07b-patients-delete-button-1024.webp'), { selector: '.hd-cab-table-panel' });
  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── 5. Календарь прохождений ─────────────────────────────────────────── */
async function openSurveyScreen(page) {
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 9000);
  await page.eval("hdCabinetGo('patients');return true;");
  await sleep(200);
  await page.eval("document.querySelector('.analytics-client-row').click();return true;");
  await page.waitUntil("!!document.getElementById('hdPatientScreen')", 6000);
  await page.waitUntil("!!hdPatientSurveyGroup()", 9000);
  await page.eval(`hdPatientOpenSurvey('${T1}','Дневник головной боли');return true;`);
  return page.waitUntil("!!document.querySelector('[data-hd-survey-calendar]')", 9000);
}

async function checkCalendar() {
  console.log('\n5. Календарь прохождений в карточке пациента');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  const ready = await openSurveyScreen(page);
  if (!check('экран опроса открылся', ready)) {
    page.close();
    return;
  }
  const info = JSON.parse(await page.eval(`return JSON.stringify({
    done:document.querySelectorAll('.hd-cal-day.is-done').length,
    partial:document.querySelectorAll('.hd-cal-day.is-partial').length,
    legend:Array.from(document.querySelectorAll('.hd-cal-legend span')).map(s=>s.textContent.trim()),
    title:(document.querySelector('[data-hd-cal-title]')||{}).textContent||'',
    card:getComputedStyle(document.querySelector('[data-hd-survey-calendar]')).borderRadius,
    cells:document.querySelectorAll('.hd-cal-day').length,
    aspect:getComputedStyle(document.querySelector('.hd-cal-day')).borderRadius,
    days:Array.from(document.querySelectorAll('[data-hd-cal-day]')).map(b=>b.getAttribute('data-hd-cal-day')+':'+(b.classList.contains('is-done')?'done':'partial')),
    passages:(hdPatientSurveyGroup()||{items:[]}).items.map(i=>i.date+'='+i.statusCode)
  });`));
  check('в сетке есть завершённые дни', info.done > 0, `${info.done} дней: ${info.days.join(' ')} | ${info.passages.join(' ')}`);
  check('в сетке есть незавершённые дни', info.partial > 0, `${info.partial} дней`);
  check('легенда объясняет три состояния', info.legend.length === 3 && info.legend[0] === 'Завершено' && info.legend[1] === 'Не завершено' && info.legend[2] === 'Нет прохождения', info.legend.join(' / '));
  check('календарь — карточка со скруглением 18 px', info.card === '18px', info.card);
  check('в сетке ровно один месяц дней (28–31 + сдвиг)', info.cells >= 28, `${info.cells} ячеек`);
  await page.eval("document.querySelector('[data-hd-survey-calendar]').scrollIntoView({block:'center'});return true;");
  await sleep(200);
  await page.screenshot(join(outDir, '05-calendar-light-1440.webp'), { selector: '[data-hd-survey-calendar]', scale: 2 });
  await page.screenshot(join(outDir, '05b-survey-screen-1440.webp'));

  /* Тёмная тема */
  await page.eval(`
    document.documentElement.setAttribute('data-hd-theme','dark');
    localStorage.setItem('healthdiary_doctor_settings_v1',JSON.stringify(Object.assign({},JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}'),{theme:'dark'})));
    return true;`);
  await sleep(350);
  const dark = JSON.parse(await page.eval(`return JSON.stringify({
    bg:getComputedStyle(document.querySelector('[data-hd-survey-calendar]')).backgroundColor,
    kicker:getComputedStyle(document.querySelector('.hd-cal-kicker')).color
  });`));
  check('календарь перекрашивается в тёмной теме', dark.bg !== 'rgb(246, 250, 245)', dark.bg);
  await page.eval("document.querySelector('[data-hd-survey-calendar]').scrollIntoView({block:'center'});return true;");
  await sleep(200);
  await page.screenshot(join(outDir, '06-calendar-dark-1440.webp'), { selector: '[data-hd-survey-calendar]', scale: 2 });

  /* 390 px */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId);
  await page.eval("document.documentElement.setAttribute('data-hd-theme','light');return true;");
  await sleep(400);
  const mobile = JSON.parse(await page.eval(`return JSON.stringify({
    doc:document.documentElement.scrollWidth,
    win:window.innerWidth,
    cal:document.querySelector('[data-hd-survey-calendar]').getBoundingClientRect().width,
    screen:document.querySelector('[data-hd-patient-body]').clientWidth
  });`));
  check('на 390 px календарь помещается без горизонтального скролла',
    mobile.doc <= mobile.win + 1, `doc ${mobile.doc} ≤ win ${mobile.win}, календарь ${Math.round(mobile.cal)} px`);
  await page.eval("document.querySelector('[data-hd-survey-calendar]').scrollIntoView({block:'start'});return true;");
  await sleep(300);
  await page.screenshot(join(outDir, '06b-calendar-390.webp'));

  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── 6. Кнопка «✦ ИИ-анализ» пациента ─────────────────────────────────── */
async function checkAiButton() {
  console.log('\n6. Кнопка «✦ ИИ-анализ»');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  const ready = await openSurveyScreen(page);
  /* v298: кнопка ИИ живёт на ОСНОВНОЙ странице карточки («Сводка»/«Заметки»),
     поэтому с экрана опроса её нет. Сначала убеждаемся в этом, затем
     возвращаемся на «Сводку» и меряем стиль кнопки там. */
  const hiddenOnSurvey = await page.eval(`
    const b=document.querySelector('[data-hd-patient-ai]');
    return !b||b.hidden;`);
  const found = ready && !!hiddenOnSurvey && await page.eval(`
    hdPatientSetView('overview');
    const b=document.querySelector('[data-hd-patient-ai]');
    return !!b&&!b.hidden;`);
  check('на экране опроса кнопки ИИ нет (она на основной странице карточки)',
    ready && hiddenOnSurvey, `скрыта: ${hiddenOnSurvey}`);
  if (!check('кнопка «✦ ИИ-анализ» есть в шапке карточки пациента', found)) {
    pageErrors.push(...page.exceptions);
    await page.close();
    return;
  }
  await sleep(300);
  await forceTheme(page, 'light');
  await page.eval("document.querySelector('[data-hd-patient-ai]').scrollIntoView({block:'center'});return true;");
  await sleep(250);
  const style = JSON.parse(await page.eval(`
    const el=document.querySelector('[data-hd-patient-ai]');
    const cs=getComputedStyle(el);
    const neighbor=document.querySelector('[data-hd-patient-assign]');
    const csn=neighbor?getComputedStyle(neighbor):null;
    return JSON.stringify({
      bg:cs.backgroundImage, color:cs.color, radius:cs.borderRadius, height:Math.round(el.getBoundingClientRect().height),
      neighborBg:csn?csn.backgroundColor:'', neighborImage:csn?csn.backgroundImage:'',
      text:el.textContent.trim()
    });`));
  check('у кнопки градиентная заливка', /linear-gradient/.test(style.bg), style.bg.slice(0, 70));
  check('текст кнопки белый', style.color === 'rgb(255, 255, 255)', style.color);
  check('кнопка отличается от соседней второстепенной', !/linear-gradient/.test(style.neighborImage) && style.neighborBg !== style.bg,
    `соседняя: ${style.neighborBg || style.neighborImage}`);
  check('размер и скругление — как у соседних кнопок', style.radius === '12px' && style.height >= 42, `${style.radius}, ${style.height}px`);

  /* Контраст текста с обоими концами градиента */
  const contrast = await page.eval(`
    function lum(rgb){const c=rgb.map(v=>v/255).map(v=>v<=0.03928?v/12.92:Math.pow((v+0.055)/1.055,2.4));return 0.2126*c[0]+0.7152*c[1]+0.0722*c[2]}
    function ratio(a,b){const l1=lum(a),l2=lum(b);const hi=Math.max(l1,l2),lo=Math.min(l1,l2);return (hi+0.05)/(lo+0.05)}
    const el=document.querySelector('[data-hd-patient-ai]');
    const bg=getComputedStyle(el).backgroundImage;
    const stops=(bg.match(/rgb\\([^)]+\\)/g)||[]).map(s=>s.replace(/[^0-9,]/g,'').split(',').map(Number).slice(0,3));
    return JSON.stringify(stops.map(stop=>Number(ratio(stop,[255,255,255]).toFixed(2))));`);
  const contrasts = JSON.parse(contrast);
  check('контраст белого текста с градиентом ≥ 4.5:1 (AA)',
    contrasts.length > 0 && contrasts.every((value) => value >= 4.5), `AA = ${contrasts.join(' / ')}`);

  await page.eval("document.querySelector('[data-hd-patient-ai]').scrollIntoView({block:'center'});return true;");
  await sleep(200);
  /* v295: кнопки опроса переехали в ряд действий шапки карточки. */
  await page.screenshot(join(outDir, '09-ai-button-light-1440.webp'), { selector: '.hd-patient-actions' });

  await page.eval("document.documentElement.setAttribute('data-hd-theme','dark');return true;");
  await sleep(300);
  const darkStyle = JSON.parse(await page.eval(`const cs=getComputedStyle(document.querySelector('[data-hd-patient-ai]'));return JSON.stringify({bg:cs.backgroundImage,color:cs.color});`));
  check('в тёмной теме кнопка сохраняет акцентную заливку', /linear-gradient/.test(darkStyle.bg) && darkStyle.color === 'rgb(255, 255, 255)');
  await page.eval("document.querySelector('[data-hd-patient-ai]').scrollIntoView({block:'center'});return true;");
  await sleep(200);
  await page.screenshot(join(outDir, '10-ai-button-dark-1440.webp'), { selector: '.hd-patient-actions' });

  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── 7. Лендинг ───────────────────────────────────────────────────────── */
async function checkLanding() {
  console.log('\n7. Лендинг (index.html)');
  const source = readFileSync(join(siteRoot, 'index.html'), 'utf8');
  /* Видимый текст без комментариев и скриптов: внутренние пометки версий
     (v270 в сценарии облегчённого режима) — не «старая версия платформы». */
  const visible = source
    .replace(/<!--[\s\S]*?-->/g, ' ')
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ');
  const staleVersions = visible.match(/\bv[12]\d{2}\b/gi) || [];
  check('в тексте лендинга нет старых обозначений версий (v196 и т.п.)', staleVersions.length === 0, staleVersions.join(', '));
  const staleFiles = /Example_of_builder|docs\//.test(source);
  check('лендинг не ссылается на старый скриншот и файлы docs/', staleFiles === false);
  check('старый скриншот конструктора больше не единственный снимок',
    /img\/landing\//.test(source), (source.match(/img\/landing\/[a-z0-9-]+\.webp/g) || []).join(', '));
  const refs = Array.from(source.matchAll(/(?:src|href)="((?:img\/)[^"]+)"/g)).map((match) => match[1]);
  const missing = [];
  for (const ref of new Set(refs)) {
    if (!existsSync(join(siteRoot, ref))) missing.push(ref);
  }
  check('все локальные картинки лендинга существуют', missing.length === 0, missing.join(', ') || `${new Set(refs).size} ссылок`);

  const page = await newPage({ url: `${baseUrl}/index.html`, seed: '' });
  await page.waitUntil("document.querySelectorAll('.hd-land-gallery-trigger').length>0", 6000);
  const landing = JSON.parse(await page.eval(`return JSON.stringify({
    shots:document.querySelectorAll('.hd-land-gallery-trigger').length,
    hero:(document.querySelector('.hd-land-shot img')||{}).currentSrc||'',
    broken:Array.from(document.images).filter(i=>i.complete&&i.naturalWidth===0).map(i=>i.getAttribute('src')),
    width:document.documentElement.scrollWidth,
    win:window.innerWidth
  });`));
  check('на лендинге два актуальных превью (v295: кабинет и конструктор)', landing.shots === 2, `${landing.shots}`);
  check('ни одна картинка не битая', landing.broken.length === 0, landing.broken.join(', '));
  /* Снимки в сетке отложенные (loading=lazy): прокручиваем страницу, чтобы
     браузер их декодировал, иначе на общем снимке они останутся пустыми. */
  await page.eval(`
    for(let y=0;y<document.body.scrollHeight;y+=600){window.scrollTo(0,y);await new Promise(r=>setTimeout(r,60));}
    window.scrollTo(0,0);
    await new Promise(r=>setTimeout(r,400));
    return true;`);
  await sleep(500);
  await page.screenshot(join(outDir, '11-landing-1440.webp'), { fullPage: true });

  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: true }, page.sessionId);
  await page.eval(`
    for(let y=0;y<document.body.scrollHeight;y+=600){window.scrollTo(0,y);await new Promise(r=>setTimeout(r,60));}
    window.scrollTo(0,0);
    await new Promise(r=>setTimeout(r,300));
    return true;`);
  await sleep(500);
  const mobile = JSON.parse(await page.eval(`return JSON.stringify({doc:document.documentElement.scrollWidth,win:window.innerWidth});`));
  check('лендинг на 390 px без горизонтального скролла', mobile.doc <= mobile.win + 1, `${mobile.doc} ≤ ${mobile.win}`);
  await page.screenshot(join(outDir, '12-landing-390.webp'), { fullPage: true });
  pageErrors.push(...page.exceptions);
  await page.close();
}

/* ── снимки для лендинга ──────────────────────────────────────────────── */
const BUILDER_PAYLOAD = {
  currentSurveyId: null,
  surveyMeta: {
    title: 'Дневник головной боли', category: 'Неврология', type: 'Ежедневный',
    description: 'Короткий ежедневный опрос для наблюдения за головной болью.',
    instruction: 'Отвечайте раз в день, вечером.',
    access: 'closed', icon: 'leaf', scoring: { enabled: true, scale: 'score' }
  },
  sections: [
    { id: 1, title: 'Самочувствие', description: '', collapsed: false },
    { id: 2, title: 'Триггеры', description: '', collapsed: false }
  ],
  questions: [
    { id: 1, sectionId: 1, x: 80, y: 90, text: 'Как вы оцениваете головную боль сегодня?', type: 'scale', scaleMin: 1, scaleMax: 10, options: [] },
    { id: 2, sectionId: 1, x: 80, y: 300, text: 'Сколько часов длился приступ?', type: 'number', options: [] },
    { id: 3, sectionId: 2, x: 560, y: 90, text: 'Что предшествовало приступу?', type: 'multiple', options: ['Недосып', 'Стресс', 'Погода', 'Пропуск приёма пищи'] },
    { id: 4, sectionId: 2, x: 560, y: 320, text: 'Приняли обезболивающее?', type: 'yesno', options: ['Да', 'Нет'] }
  ],
  rules: [ { id: 1, from: 1, to: 3, condition: 'always' } ]
};

async function makeLandingShots() {
  console.log('\nСнимки платформы для лендинга (img/landing)');
  mkdirSync(landingDir, { recursive: true });

  /* главная аналитика */
  const analytics = await newPage({
    url: `${baseUrl}/analytics.html`,
    seed: `${SEED['analytics-light']}\n${SEED.analytics}`,
    width: 1440,
    height: 1180,
  });
  await analytics.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 9000);
  await analytics.eval("document.documentElement.removeAttribute('data-hd-theme');hdHomeChartRange(30);return true;");
  await sleep(800);
  let bytes = await analytics.screenshot(join(landingDir, 'analytics-home.webp'), { quality: 88 });
  console.log(`  ok   analytics-home.webp — ${Math.round(bytes / 1024)} КБ`);

  /* карточка пациента: обзор — профиль и наблюдение заполняют экран */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 940, deviceScaleFactor: 1, mobile: false }, analytics.sessionId);
  await analytics.eval("hdCabinetGo('patients');return true;");
  await sleep(200);
  await analytics.eval("document.querySelector('.analytics-client-row').click();return true;");
  await analytics.waitUntil("!!document.getElementById('hdPatientScreen')", 6000);
  await analytics.waitUntil("hdPatientGroupSurveys(__hdPatientState.surveys).length>0", 9000);
  await analytics.eval("document.querySelector('[data-hd-patient-tab=\"overview\"]').click();return true;");
  await sleep(700);
  bytes = await analytics.screenshot(join(landingDir, 'patient-card.webp'), { quality: 88 });
  console.log(`  ok   patient-card.webp — ${Math.round(bytes / 1024)} КБ`);

  /* экран опроса с календарём: кадр ниже — карточка опроса заполняет его целиком */
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 660, deviceScaleFactor: 1, mobile: false }, analytics.sessionId);
  await analytics.eval(`hdPatientOpenSurvey('${T1}','Дневник головной боли');return true;`);
  await analytics.waitUntil("!!document.querySelector('[data-hd-survey-calendar]')", 9000);
  await analytics.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await sleep(900);
  bytes = await analytics.screenshot(join(landingDir, 'survey.webp'), { quality: 88 });
  console.log(`  ok   survey.webp — ${Math.round(bytes / 1024)} КБ`);
  await analytics.close();

  /* конструктор */
  const builder = await newPage({
    url: `${baseUrl}/builder.html`,
    width: 1440,
    height: 900,
    seed: builderSeed(),
  });
  await builder.waitUntil("typeof questions!=='undefined'&&questions.length>0", 9000);
  await builder.eval(`
    if(typeof fitCanvas==='function')fitCanvas();
    if(typeof questions!=='undefined'&&questions.length&&typeof selectedQuestionId!=='undefined'){
      selectedQuestionId=questions[0].id;
      if(typeof render==='function')render();
    }
    return true;`);
  await sleep(1400);
  bytes = await builder.screenshot(join(landingDir, 'builder.webp'), { quality: 88 });
  console.log(`  ok   builder.webp — ${Math.round(bytes / 1024)} КБ`);
  await builder.close();
}

/* ── main ─────────────────────────────────────────────────────────────── */
async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  await waitForHttp(`${baseUrl}/index.html`).catch((error) => {
    console.error(`Сайт недоступен: ${error.message}`);
    console.error('Поднимите сервер: node tools/serve-constructor.mjs');
    process.exit(1);
  });
  mkdirSync(outDir, { recursive: true });

  const profile = mkdtempSync(join(tmpdir(), 'hd-audit-v293-'));
  const port = 9300 + Math.floor(Math.random() * 500);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--force-device-scale-factor=1',
    '--window-size=1440,900',
    `--user-data-dir=${profile}`,
    `--remote-debugging-port=${port}`,
    'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => {
    try {
      chrome.kill();
    } catch {
      /* уже завершён */
    }
  };
  process.on('exit', cleanup);

  try {
    const version = JSON.parse(await waitForHttp(`http://127.0.0.1:${port}/json/version`));
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  if (!shotsOnly) {
    await checkPageRestore();
    await checkBuilderRestore();
    await checkRememberMe();
    await checkAllTime();
    await checkRemoveButton();
    await checkCalendar();
    await checkAiButton();
  }
  /* --no-shots: не перезаписывать img/landing (так скрипт зовёт verify.ps1). */
  if (!skipShots) await makeLandingShots();
  if (!shotsOnly) await checkLanding();

  console.log('\n' + '─'.repeat(70));
  const failed = results.filter((item) => !item.ok);
  if (pageErrors.length) {
    console.log(`Исключения JS на страницах (${pageErrors.length}):`);
    for (const error of pageErrors.slice(0, 10)) console.log('   ' + String(error).split('\n')[0]);
  }
  console.log(`Проверок: ${results.length}, пройдено: ${results.length - failed.length}, упало: ${failed.length}`);
  console.log(`Скриншоты: ${outDir}`);
  console.log(`Снимки лендинга: ${landingDir}`);
  cleanup();
  if (failed.length) {
    console.log('ПРОБЛЕМЫ:');
    for (const item of failed) console.log(`   • ${item.name} — ${item.detail || ''}`);
    process.exit(1);
  }
  console.log('ВСЁ ЧИСТО');
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
