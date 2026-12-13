#!/usr/bin/env node
/**
 * audit-v294-check.mjs — ИСТОРИЧЕСКИЙ стенд выпуска v294.
 *
 * ВАЖНО: verify.ps1 с выпуска v295 запускает tools/audit-v295-check.mjs —
 * здесь остались проверки старой разметки (блок «Что сейчас», меню «Ещё»,
 * сетка из четырёх снимков на лендинге), которых в текущей сборке уже нет.
 * Скрипт оставлен как запись того, что проверялось в v294; на актуальном коде
 * он падает намеренно. Актуальный сценарий — audit-v295-check.mjs.
 *
 * audit-v294-check.mjs — headless-проверка «Запросов» и новой карточки пациента
 * (без Puppeteer, через DevTools Protocol).
 *
 * Запуск (нужен статический сервер проекта):
 *   node tools/audit-v294-check.mjs http://127.0.0.1:8765
 *
 * Что проверяет:
 *   1) «Запросы N»: бейдж в навигации, баннер на «Главной» и блок на
 *      «Пациентах»; имя, дата, статус «Ожидает подтверждения», кнопка
 *      «Отменить запрос» (DELETE /patients/{id}/mine);
 *   2) «Добавить» отправляет запрос: сообщение «Запрос отправлен пациенту»,
 *      кнопка в диалоге — «Запрос отправлен», счётчик запросов растёт;
 *   3) после «подтверждения пациентом» (фокус окна) список «Запросов»
 *      уменьшается, а «Мои пациенты» пополняются без F5;
 *   4) карточка пациента: вкладки только «Сводка» и «Заметки», вкладки
 *      «Наблюдения»/«Опросы» нет; «Обзор» и «Опросы» не дублируются: один
 *      экран с профилем, состоянием, карточками опросов и календарём;
 *   5) «Отвечено N из M» в списке опросов отсутствует, есть дата, статус,
 *      число ответов в последнем прохождении и мини-график;
 *   6) экран опроса: «Было → стало» у вопросов, «Анализ от ИИ», календарь;
 *      плиток «Проведений/Завершено/Последняя дата» больше нет;
 *   7) снимки 1440/1024/390 в светлой и тёмной теме — docs/audit-v294.
 *
 * Бэкенд не нужен: сеть к /api/clinician/* подменяется детерминированными
 * ответами (fetch-стаб ставится до скриптов страницы), /api/auth/* всегда
 * «недоступен», поэтому вход идёт локальным путём, как в cabinet.
 *
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { mkdirSync, writeFileSync, mkdtempSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = join(repoRoot, 'docs', 'audit-v294');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const shotsOnly = process.argv.includes('--shots-only');

const P1 = '5e0f2a26-1d1c-4c47-9c3a-0b7a2f1a9c11';
const P2 = '6a2b7c88-3f7e-4b91-a1c2-5d8e9f0a1b22';
const P3 = '7c3d8e99-4a8f-4c02-b2d3-6e9f0a1b2c33';
const P4 = '8d4e9faa-5b90-4d13-c3e4-7fa0b1c2d344';
const P5 = '9e5fa0bb-6ca1-4e24-d4f5-80b1c2d3e455';
const T1 = '8b1d3c44-2a5a-4d2e-8f3b-77c1a9d2e333';
const T2 = '9c2e4d55-3b6b-4e3f-9a4c-88d2bae3f444';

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
    await sleep(250);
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
 * Стаб ставится до скриптов страницы. Массивы patients/requests/allPatients
 * лежат в window.__hdCanned: проверка меняет их, изображая подтверждение
 * пациентом в приложении, и кабинет должен обновиться сам.
 */
function bootstrapScript(seed) {
  return `(function(){
  var P1='${P1}',P2='${P2}',P3='${P3}',P4='${P4}',P5='${P5}',T1='${T1}',T2='${T2}';
  var pad=function(n){return String(n).padStart(2,'0')};
  var day=function(offset){var d=new Date();d.setHours(0,0,0,0);d.setDate(d.getDate()-offset);return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())};
  var moment=function(offset,hour){return day(offset)+'T'+pad(hour==null?9:hour)+':20:00'};
  var now=new Date();
  /* Прошедшие даты считаются от «сейчас»: будущие прохождения кабинет
     намеренно не учитывает, поэтому заглушка не должна их создавать. */
  var pastToday=function(){return day(0)+'T00:10:00'};
  var instanceMoment=function(offset){return offset===0?pastToday():moment(offset,10)};

  var patients=[
    {patientId:P1,firstName:'Анна',secondName:'Петрова',email:'anna.petrova@example.com',
     total:9,completed:7,lastSurveyTitle:'Дневник головной боли',lastSurveyStatusCode:'completed',
     lastActivityAt:moment(1),addedAt:moment(80),acceptedAt:moment(78)},
    {patientId:P2,firstName:'Игорь',secondName:'Соколов',email:'igor.sokolov@example.com',
     total:4,completed:3,lastSurveyTitle:'Шкала тревоги',lastSurveyStatusCode:'partial',
     lastActivityAt:moment(9),addedAt:moment(20),acceptedAt:moment(19)}
  ];
  var requests=[
    {requestId:'req-1',patientId:P3,displayName:'Ольга Смирнова',requestedAt:moment(2,14)},
    {requestId:'req-2',patientId:P4,displayName:'Дмитрий Орлов',requestedAt:moment(5,11)}
  ];
  var allPatients=patients.concat([
    {patientId:P3,firstName:'Ольга',secondName:'Смирнова',email:'olga.smirnova@example.com',total:3,completed:2},
    {patientId:P4,firstName:'Дмитрий',secondName:'Орлов',email:'dmitry.orlov@example.com',total:2,completed:1},
    {patientId:P5,firstName:'Павел',secondName:'Новиков',email:'pavel.novikov@example.com',total:0,completed:0}
  ]);

  /* Прохождения: два опроса, прошедшие даты (один — сегодня) — календарь
     открывается на текущем месяце, поэтому дни с прохождением точно есть. */
  var surveys=[
    {id:'inst-1',templateId:T1,title:'Дневник головной боли',date:day(0),startedAt:pastToday(),statusCode:'completed',respondentCode:'patient',questionsAnswered:10,questionsTotal:10,assignedByMe:true},
    {id:'inst-2',templateId:T1,title:'Дневник головной боли',date:day(1),startedAt:moment(1,10),statusCode:'completed',respondentCode:'patient',questionsAnswered:9,questionsTotal:10,assignedByMe:true},
    {id:'inst-3',templateId:T1,title:'Дневник головной боли',date:day(3),startedAt:moment(3,10),statusCode:'partial',respondentCode:'patient',questionsAnswered:4,questionsTotal:10,assignedByMe:true},
    {id:'inst-4',templateId:T1,title:'Дневник головной боли',date:day(5),startedAt:moment(5,10),statusCode:'completed',respondentCode:'patient',questionsAnswered:10,questionsTotal:10,assignedByMe:true},
    {id:'inst-5',templateId:T1,title:'Дневник головной боли',date:day(7),startedAt:moment(7,10),statusCode:'completed',respondentCode:'patient',questionsAnswered:8,questionsTotal:10,assignedByMe:true},
    {id:'t2-1',templateId:T2,title:'Шкала тревоги',date:day(2),startedAt:moment(2,10),statusCode:'completed',respondentCode:'patient',questionsAnswered:6,questionsTotal:6,assignedByMe:false},
    {id:'t2-2',templateId:T2,title:'Шкала тревоги',date:day(4),startedAt:moment(4,10),statusCode:'completed',respondentCode:'patient',questionsAnswered:6,questionsTotal:6,assignedByMe:false}
  ];
  var instanceAnswers={
    'inst-1':['8','Да','Головная боль'],
    'inst-2':['7','Да','Головная боль'],
    'inst-3':['6','Нет','Усталость'],
    'inst-4':['5','Да','Сон'],
    'inst-5':['4','Нет','Усталость'],
    't2-1':['7','Да','Тревога'],
    't2-2':['4','Нет','Сон']
  };
  var instanceOffset={'inst-1':0,'inst-2':1,'inst-3':3,'inst-4':5,'inst-5':7,'t2-1':2,'t2-2':4};
  var instancePayload=function(id){
    var set=instanceAnswers[id]||['5','Нет','Усталость'];
    var offset=instanceOffset[id]==null?1:instanceOffset[id];
    var answeredAt=instanceMoment(offset);
    return {id:id,statusCode:'completed',questions:[
      {surveyInstanceQuestionId:id+'-q1',text:'Уровень боли по шкале 1–10',type:'scale',options:[],answer:set[0],answeredAt:answeredAt},
      {surveyInstanceQuestionId:id+'-q2',text:'Была ли головная боль сегодня',type:'yesno',options:['Да','Нет'],answer:set[1],answeredAt:answeredAt},
      {surveyInstanceQuestionId:id+'-q3',text:'Что беспокоило сильнее всего',type:'choice',options:['Головная боль','Усталость','Сон'],answer:set[2],answeredAt:answeredAt}
    ]};
  };
  var detail={
    patientId:P1,firstName:'Анна',secondName:'Петрова',email:'anna.petrova@example.com',
    total:9,completed:7,lastActivityAt:moment(1),addedAt:moment(80),acceptedAt:moment(78),
    profile:{firstName:'Анна',secondName:'Петрова',age:34,placeOfInhabit:'Москва',
      allergies:['Пенициллин'],chronicDiseases:[{name:'Мигрень'}],
      medications:[{name:'Магний B6',dosage:'2 таблетки в день'}],
      healthNotes:'Наблюдается с 2024 года, эпизоды 2–3 раза в месяц.'}
  };
  var events=[
    {id:'e1',type:'patient_added',at:moment(78),patient:{patientId:P1,firstName:'Анна',secondName:'Петрова'},details:{}},
    {id:'e2',type:'patient_requested',at:moment(5),patient:{patientId:P4,firstName:'Дмитрий',secondName:'Орлов'},details:{}},
    {id:'e3',type:'patient_requested',at:moment(2),patient:{patientId:P3,firstName:'Ольга',secondName:'Смирнова'},details:{}}
  ];
  window.__hdCanned={patients:patients,requests:requests,allPatients:allPatients,surveys:surveys,detail:detail,events:events};

  function route(url,method){
    if(url.indexOf('/api/clinician/patients/requests')>=0){
      return window.__hdCanned.requests;
    }
    if(url.indexOf('/api/clinician/patients/removed')>=0)return [];
    if(url.indexOf('/api/clinician/patients/all')>=0)return window.__hdCanned.allPatients;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys\\/[^/]+\\/start/.test(url)){
      return {id:'instance-new',templateId:T1,date:day(0),statusCode:'active',questionsTotal:10,questionsAnswered:0};
    }
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys/.test(url))return window.__hdCanned.surveys;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/notes/.test(url))return method==='GET'?[]:{id:'note-1',text:'Заметка проверки',createdAt:moment(1)};
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/mine$/.test(url)){
      if(method==='DELETE'){
        var m=url.match(/patients\\/([^/]+)\\/mine/);
        var pid=m?decodeURIComponent(m[1]):'';
        window.__hdCanned.requests=window.__hdCanned.requests.filter(function(item){return item.patientId!==pid});
        requests=window.__hdCanned.requests;
      }else if(method==='POST'){
        var m2=url.match(/patients\\/([^/]+)\\/mine/);
        var pid2=m2?decodeURIComponent(m2[1]):'';
        var known=window.__hdCanned.requests.some(function(item){return item.patientId===pid2});
        if(!known){
          var person=window.__hdCanned.allPatients.filter(function(item){return item.patientId===pid2})[0]||{};
          window.__hdCanned.requests.push({requestId:'req-new-'+pid2,patientId:pid2,
            displayName:((person.firstName||'')+' '+(person.secondName||'')).trim()||'Пациент',
            requestedAt:new Date().toISOString()});
          requests=window.__hdCanned.requests;
        }
      }
      return null;
    }
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/restore$/.test(url))return null;
    if(/\\/api\\/clinician\\/patients\\/[^/]+$/.test(url)){
      var match=url.match(/patients\\/([^/]+)$/);
      var id=match?decodeURIComponent(match[1]):'';
      if(id===P1)return window.__hdCanned.detail;
      var person=window.__hdCanned.patients.filter(function(item){return item.patientId===id})[0]
        ||window.__hdCanned.allPatients.filter(function(item){return item.patientId===id})[0]||{};
      return {patientId:id,firstName:person.firstName||'',secondName:person.secondName||'',
        email:person.email||'',total:person.total||0,completed:person.completed||0,
        acceptedAt:person.acceptedAt||null,addedAt:person.addedAt||null,
        profile:{firstName:person.firstName||'',secondName:person.secondName||'',age:41,placeOfInhabit:'Казань',
          allergies:[],chronicDiseases:[],medications:[],healthNotes:''}};
    }
    if(/\\/api\\/clinician\\/patients(\\?|$)/.test(url))return window.__hdCanned.patients;
    if(url.indexOf('/api/clinician/history')>=0)return window.__hdCanned.events;
    if(/\\/api\\/clinician\\/instances\\//.test(url)){
      var im=url.match(/instances\\/([^/?#]+)/);
      return instancePayload(im?decodeURIComponent(im[1]):'inst-1');
    }
    if(/\\/api\\/analytics\\/surveys\\/[^/]+\\/questions\\/[^/]+\\/dynamics/.test(url)){
      return {questionCode:'',days:30,kind:'scale',buckets:[],series:[]};
    }
    if(url.indexOf('/api/clinician/surveys')>=0){
      return [{templateId:T1,title:'Дневник головной боли',publishedVersionNumber:1,respondentCode:'patient'},
        {templateId:T2,title:'Шкала тревоги',publishedVersionNumber:1,respondentCode:'patient'}];
    }
    if(url.indexOf('/api/clinician/favorites')>=0)return [];
    if(url.indexOf('/api/clinician/profile')>=0)return {};
    return [];
  }
  var origFetch=window.fetch?window.fetch.bind(window):null;
  window.fetch=function(input,init){
    var url=String(input&&input.url?input.url:input);
    if(url.indexOf('/api/auth/')>=0)return Promise.reject(new TypeError('offline (audit v294)'));
    var method=String(init&&init.method||'GET').toUpperCase();
    var data=route(url,method);
    return Promise.resolve(new Response(JSON.stringify(data===undefined?null:data),{
      status:200,headers:{'Content-Type':'application/json'}
    }));
  };
  ${seed || ''}
})();`;
}

/* ▸ семена хранилища: врач уже вошёл, светлая тема */
const SEED = {
  analytics: `
  try{
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'analytics',email:'anna.doc@example.com',name:'Анна Петрова',loginAt:new Date().toISOString()}));
    sessionStorage.setItem('healthdiary_server_session_v1',JSON.stringify({accountId:'acc-1',email:'anna.doc@example.com',displayName:'Анна Петрова',token:'audit-token'}));
    sessionStorage.setItem('healthdiary_role','analytics');
    localStorage.setItem('healthdiary_doctor_settings_v1','{"theme":"light","fontSize":"normal","language":"ru"}');
  }catch(e){}`,
};

let cdp = null;
const results = [];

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

  async screenshot(file) {
    const shot = await cdp.send('Page.captureScreenshot', { format: 'png' }, this.sessionId);
    writeFileSync(file, Buffer.from(shot.data, 'base64'));
    return true;
  }

  async size(width, height) {
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width, height, deviceScaleFactor: 1, mobile: false,
    }, this.sessionId);
    await sleep(250);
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
    mobile: false,
  }, sessionId);
  await cdp.send('Page.addScriptToEvaluateOnNewDocument', {
    source: bootstrapScript(options.seed || ''),
  }, sessionId);
  await page.navigate(options.url || `${baseUrl}/analytics.html`);
  return page;
}

async function forceTheme(page, theme) {
  await page.eval(`
    try{
      const key='healthdiary_doctor_settings_v1';
      const settings=JSON.parse(localStorage.getItem(key)||'{}');
      settings.theme='${theme}';
      localStorage.setItem(key,JSON.stringify(settings));
    }catch(e){}
    if(typeof hdThemeApply==='function')hdThemeApply('${theme}');
    else document.documentElement.setAttribute('data-hd-theme','${theme}');
    return true;`);
  await sleep(250);
}

async function openPatient(page, patientId) {
  await page.eval(`hdCabinetGo('patients');return true;`);
  await sleep(200);
  const clicked = await page.eval(`
    const row=document.querySelector('.hd-cab-row[data-patient-id="${patientId}"] .analytics-client-row');
    if(!row)return false;
    row.click();
    return true;`);
  if (!clicked) throw new Error(`строка пациента ${patientId} не найдена`);
  await page.waitUntil("!!document.getElementById('hdPatientScreen')", 6000);
  await page.waitUntil("!!document.querySelector('[data-hd-patient-summary]')", 9000);
  await sleep(400);
}

/* ── 1. «Запросы» ────────────────────────────────────────────────────── */
async function checkRequests() {
  console.log('\n1. «Запросы»: бейдж, баннер и блок');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.waitUntil("typeof __hdCabinetRequests!=='undefined'&&Array.isArray(__hdCabinetRequests)", 6000);
  await sleep(500);

  check('загружены два ожидающих запроса',
    (await page.eval('return __hdCabinetRequests.length;')) === 2,
    `запросов: ${await page.eval('return __hdCabinetRequests.length;')}`);

  await page.eval("hdCabinetGo('patients');return true;");
  await page.waitUntil("!document.getElementById('hdCabinetRequests').hidden", 6000);
  check('блок «Запросы» виден на «Пациентах»',
    await page.eval("return !document.getElementById('hdCabinetRequests').hidden;"));
  check('счётчик запросов — 2',
    (await page.eval("return document.getElementById('hdCabinetRequestsCount').textContent.trim();")) === '2');
  check('в блоке две строки запросов',
    (await page.eval("return document.querySelectorAll('.hd-cab-request-row').length;")) === 2);
  check('статус строки — «Ожидает подтверждения»',
    (await page.eval("return document.querySelector('.hd-cab-request-status').textContent.trim();")) === 'Ожидает подтверждения');
  check('у каждого запроса есть «Отменить запрос»',
    (await page.eval("return document.querySelectorAll('.hd-cab-request-cancel').length;")) === 2);
  check('в строке есть имя и дата запроса',
    await page.eval("const r=document.querySelector('.hd-cab-request-row');return /Ольга Смирнова/.test(r.textContent)&&/Запрос отправлен /.test(r.textContent);"));
  check('в строке пациента дата — согласие, а не отправка запроса',
    await page.eval("const r=document.querySelector('.hd-cab-row[data-patient-id=\"" + P1 + "\"]');return !!r&&/Пациент с /.test(r.textContent)&&!/Добавлен /.test(r.textContent);"));
  check('бейдж «2» в навигации',
    (await page.eval("const b=document.getElementById('hdNavRequestsBadge');return b&&!b.hidden&&b.textContent.trim();")) === '2');

  await page.eval("hdCabinetGo('home');return true;");
  await sleep(300);
  check('баннер «Запросы N» на «Главной»',
    await page.eval("const b=document.getElementById('hdHomeRequests');return !!b&&!b.hidden&&/Запросы/.test(b.textContent)&&/2/.test(document.getElementById('hdHomeRequestsCount').textContent);"));
  await page.close();
}

/* ── 2. «Добавить» отправляет запрос, а не добавляет ──────────────────── */
async function checkAddRequest() {
  console.log('\n2. «Добавить пациента» → запрос пациенту');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.eval("hdCabinetGo('patients');hdClinicianAddPatientOpen();return true;");
  await page.waitUntil("!!document.querySelector('.hd-add-patient-row')", 8000);
  const clicked = await page.eval(`
    const row=document.querySelector('.hd-add-patient-row[data-patient-id="${P5}"]');
    if(!row)return false;
    const button=row.querySelector('button.is-add');
    if(!button)return false;
    button.click();
    return true;`);
  check('в диалоге есть кнопка «Добавить» для нового человека', clicked);
  const toast = await page.waitUntil(`document.getElementById('toast').textContent.includes('Запрос отправлен пациенту')`, 6000);
  check('сообщение — «Запрос отправлен пациенту», а не «добавлен»', !!toast,
    await page.eval("return document.getElementById('toast').textContent.trim();"));
  check('кнопка строки стала «Запрос отправлен»',
    (await page.eval(`const row=document.querySelector('.hd-add-patient-row[data-patient-id="${P5}"]');const b=row.querySelector('button');return b.textContent.trim()+(b.disabled?'|disabled':'');`))
      === 'Запрос отправлен|disabled');
  await page.waitUntil('__hdCabinetRequests.length===3', 6000);
  check('счётчик запросов вырос до 3',
    (await page.eval('return __hdCabinetRequests.length;')) === 3);
  check('пациент не появился в «Моих пациентах» до подтверждения',
    (await page.eval(`return !!document.querySelector('.hd-cab-row[data-patient-id="${P5}"]');`)) === false);
  await page.eval('hdClinicianCloseDialogs();return true;');
  await page.close();
}

/* ── 3. «Отменить запрос» ────────────────────────────────────────────── */
async function checkCancelRequest() {
  console.log('\n3. «Отменить запрос»');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.waitUntil('Array.isArray(__hdCabinetRequests)&&__hdCabinetRequests.length===2', 8000);
  await page.eval("window.confirm=()=>true;hdCabinetGo('patients');return true;");
  await sleep(300);
  await page.eval("document.querySelectorAll('.hd-cab-request-cancel')[0].click();return true;");
  const toast = await page.waitUntil("document.getElementById('toast').textContent.includes('отменён')", 6000);
  check('уведомление «Запрос … отменён»', !!toast,
    await page.eval("return document.getElementById('toast').textContent.trim();"));
  check('строка запроса исчезла из блока',
    (await page.eval("return document.querySelectorAll('.hd-cab-request-row').length;")) === 1);
  check('счётчик уменьшился до 1',
    (await page.eval("return document.getElementById('hdCabinetRequestsCount').textContent.trim();")) === '1');
  check('запрос снят в данных (DELETE …/mine)',
    (await page.eval('return __hdCabinetRequests.length;')) === 1);
  await page.close();
}

/* ── 4. Подтверждение пациентом: список обновляется сам ─────────────── */
async function checkApproveRefresh() {
  console.log('\n4. Подтверждение пациентом → «Мои пациенты» обновляются');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.waitUntil('Array.isArray(__hdCabinetRequests)&&__hdCabinetRequests.length===2', 8000);
  await page.eval("hdCabinetGo('patients');return true;");
  await sleep(300);
  const before = await page.eval("return document.querySelectorAll('.hd-cab-row').length;");
  /* Пациент подтвердил в приложении: запрос исчез, пациент попал в список. */
  await page.eval(`
    window.__hdCanned.requests=window.__hdCanned.requests.filter(function(item){return item.patientId!=='${P4}'});
    window.__hdCanned.patients.push({patientId:'${P4}',firstName:'Дмитрий',secondName:'Орлов',
      email:'dmitry.orlov@example.com',total:2,completed:1,lastSurveyTitle:'Шкала тревоги',
      lastSurveyStatusCode:'partial',lastActivityAt:new Date().toISOString(),
      addedAt:new Date(Date.now()-8*86400000).toISOString(),acceptedAt:new Date().toISOString()});
    __hdCabinetRequestsFocusAt=0;
    window.dispatchEvent(new Event('focus'));
    return true;`);
  await page.waitUntil(`document.querySelectorAll('.hd-cab-row').length>${before}`, 8000);
  check('список «Мои пациенты» пополнился после подтверждения',
    (await page.eval("return document.querySelectorAll('.hd-cab-row').length;")) === before + 1,
    `${before} → ${await page.eval("return document.querySelectorAll('.hd-cab-row').length;")}`);
  check('запрос исчез из «Запросов»',
    (await page.eval("return __hdCabinetRequests.length;")) === 1);
  check('подтверждённый пациент есть в списке',
    await page.eval(`return !!document.querySelector('.hd-cab-row[data-patient-id="${P4}"]');`));
  /* Все запросы закрыты — блок и бейдж не должны висеть пустыми. */
  await page.eval(`
    window.__hdCanned.requests=[];
    __hdCabinetRequestsFocusAt=0;
    window.dispatchEvent(new Event('focus'));
    return true;`);
  await page.waitUntil('__hdCabinetRequests.length===0', 6000);
  check('без запросов блок и бейдж скрыты',
    await page.eval("return document.getElementById('hdCabinetRequests').hidden&&document.getElementById('hdNavRequestsBadge').hidden;"));
  /* Карточка подтверждённого: дата согласия подставлена из acceptedAt. */
  await openPatient(page, P4);
  check('в карточке видно «Пациент с …» (acceptedAt)',
    await page.eval("const s=document.querySelector('[data-hd-patient-summary]');return !!s&&/Пациент с \\d{2}\\.\\d{2}\\.\\d{4}/.test(s.textContent);"),
    await page.eval("const s=document.querySelector('[data-hd-patient-summary]');return s?s.textContent.replace(/\\s+/g,' ').slice(0,160):'';"));
  await page.close();
}

/* ── 5. Карточка пациента: один экран «Сводка» ──────────────────────── */
async function checkPatientSummary() {
  console.log('\n5. Карточка пациента: «Сводка» вместо «Обзора» и «Опросов»');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics, width: 1440, height: 1000 });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await openPatient(page, P1);

  const tabs = await page.eval("return [...document.querySelectorAll('[data-hd-patient-tab]')].map(b=>b.textContent.trim());");
  check('вкладки карточки — только «Сводка» и «Заметки»',
    JSON.stringify(tabs) === JSON.stringify(['Сводка', 'Заметки']), JSON.stringify(tabs));
  check('вкладки «Наблюдения» нет',
    await page.eval("return ![...document.querySelectorAll('[data-hd-patient-tab]')].some(b=>/Наблюдени/i.test(b.textContent));"));
  check('отдельной вкладки «Опросы» нет',
    await page.eval("return ![...document.querySelectorAll('[data-hd-patient-tab]')].some(b=>b.textContent.trim()==='Опросы');"));
  check('блок «НАБЛЮДЕНИЕ» больше не выводится',
    (await page.eval("return document.querySelectorAll('[data-hd-patient-observation]').length;")) === 0);
  check('«Обзор» и «Опросы» не дублируются: один список опросов',
    (await page.eval("return document.querySelectorAll('[data-hd-patient-surveys]').length;")) === 1);
  check('сводка: имя, возраст, город, «Пациент с …»',
    await page.eval(`const s=document.querySelector('[data-hd-patient-summary]').textContent.replace(/\\s+/g,' ');
      return /Анна Петрова/.test(s)&&/34 года/.test(s)&&/Москва/.test(s)&&/Пациент с \\d{2}\\.\\d{2}\\.\\d{4}/.test(s);`),
    await page.eval("return document.querySelector('[data-hd-patient-summary]').textContent.replace(/\\s+/g,' ').slice(0,160);"));
  check('состояние: блок «Что сейчас» и очередь внимания',
    await page.eval("const c=document.querySelector('[data-hd-patient-state]');return !!c&&/Что сейчас/.test(c.textContent)&&!!c.querySelector('.hd-patient-attention');"));
  check('последние изменения — до четырёх строк',
    (await page.eval("return document.querySelectorAll('.hd-patient-change').length;")) > 0
      && (await page.eval("return document.querySelectorAll('.hd-patient-change').length;")) <= 4);
  check('карточки опросов: два опроса с мини-графиком',
    (await page.eval("return document.querySelectorAll('.hd-patient-survey-group').length;")) === 2
      && (await page.eval("return document.querySelectorAll('.hd-patient-spark-svg').length;")) === 2);
  check('в списке опросов нет «Отвечено N из M»',
    await page.eval(`const c=document.querySelector('[data-hd-patient-surveys]');
      return !/Отвечено/.test(c.textContent)&&!/из \\d+ (ответ|вопрос)/.test(c.textContent);`));
  check('в опросах есть дата и статус',
    await page.eval("const c=document.querySelector('[data-hd-patient-surveys]');return /\\d{1,2}\\s+[а-я]{3,}\\./.test(c.textContent)&&/Завершён|Частично|В процессе|Просрочен/.test(c.textContent);"));
  check('календарь на «Сводке»: сетка дней и выбор дня',
    await page.eval("const c=document.querySelector('[data-hd-patient-calendar]');return !!c&&!!c.querySelector('.hd-cal-grid')&&c.querySelectorAll('[data-hd-cal-day]').length>0;"));
  await page.eval("document.querySelector('[data-hd-patient-calendar] [data-hd-cal-day]').click();return true;");
  await sleep(250);
  check('выбранный день показывает опросы этого дня',
    await page.eval("const d=document.querySelector('[data-hd-patient-calendar] .hd-cal-detail.is-active');return !!d&&d.querySelectorAll('[data-hd-cal-survey]').length>0;"));
  check('данные профиля на месте (медицина)',
    await page.eval("const p=document.querySelector('[data-hd-patient-profile]');return !!p&&/Пенициллин/.test(p.textContent)&&/Мигрень/.test(p.textContent);"));

  /* Меню «Ещё»: одна основная кнопка, редкие действия внутри. */
  await page.eval("document.querySelector('[data-hd-patient-more]').click();return true;");
  await sleep(150);
  check('меню «Ещё» открывается',
    await page.eval("return !document.querySelector('[data-hd-patient-more-menu]').hidden;"));
  check('в меню: приём, заметка и «Удалить из пациентов»',
    (await page.eval("return document.querySelectorAll('[data-hd-patient-more-menu] [role=\"menuitem\"]').length;")) === 3);
  check('«Провести опрос на приёме» — в меню, а не в шапке',
    await page.eval("const b=document.querySelector('[data-hd-patient-run]');return !!b&&!!b.closest('[data-hd-patient-more-menu]');"));
  await page.eval("document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));return true;");
  await sleep(120);
  check('Esc закрывает меню, но не карточку',
    await page.eval("return document.querySelector('[data-hd-patient-more-menu]').hidden&&!!document.getElementById('hdPatientScreen');"));

  /* Экран опроса: детали и кнопки. */
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-survey-view]')", 6000);
  await page.waitUntil("!!document.querySelector('.hd-question-change')", 12000);
  check('экран опроса: «Анализ от ИИ» — главная кнопка',
    await page.eval("const b=document.querySelector('[data-hd-survey-ai]');return !!b&&b.classList.contains('hd-patient-primary');"));
  check('плиток «Прохождений/Завершено/Последняя дата» больше нет',
    (await page.eval("return document.querySelectorAll('.hd-survey-stats').length;")) === 0);
  check('у вопросов есть «Было → стало»',
    (await page.eval("return document.querySelectorAll('.hd-question-change').length;")) > 0);
  check('календарь опроса остался',
    await page.eval("return !!document.querySelector('[data-hd-survey-calendar] .hd-cal-grid');"));
  check('в журнале нет «Отвечено N из M»',
    await page.eval(`
      if(typeof hdPatientSetView!=='function')return false;
      hdPatientSetView('journal');
      const j=document.querySelector('[data-hd-journal]');
      return !!j&&!/Отвечено/.test(j.textContent)&&!/из \\d+/.test(j.textContent);`));

  /* «Инструкция» кабинета описывает новую структуру, а не старые вкладки. */
  await page.eval("hdPatientClose();hdCabinetGo('instructions');return true;");
  await sleep(300);
  check('«Инструкция» описывает «Запросы» и «Сводку»',
    await page.eval(`const p=document.getElementById('hdProfilePanelInstructions');
      return !!p&&/Запросы/.test(p.textContent)&&/Сводка/.test(p.textContent)&&!/вкладка «Обзор»/.test(p.textContent);`));
  check('на сценарии нет исключений JS',
    page.exceptions.length === 0,
    page.exceptions.join(' | ').slice(0, 240));
  check('на сценарии нет ошибок консоли',
    page.consoleErrors.length === 0,
    page.consoleErrors.join(' | ').slice(0, 240));
  await page.close();
}

/* ── 6. Снимки 1440/1024/390, светлая и тёмная тема ─────────────────── */
async function makeShots() {
  console.log('\n6. Снимки docs/audit-v294');
  mkdirSync(outDir, { recursive: true });
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics, width: 1440, height: 1000 });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.waitUntil('Array.isArray(__hdCabinetRequests)&&__hdCabinetRequests.length>0', 8000);
  await page.eval("hdCabinetGo('patients');return true;");
  await sleep(500);

  await forceTheme(page, 'light');
  await page.size(1440, 1000);
  await page.eval("document.getElementById('analyticsScreen').scrollTop=0;return true;");
  await sleep(400);
  await page.screenshot(join(outDir, '01-requests-1440-light.png'));
  console.log('  ok   01-requests-1440-light.png');

  await forceTheme(page, 'dark');
  await sleep(400);
  await page.screenshot(join(outDir, '02-requests-1440-dark.png'));
  console.log('  ok   02-requests-1440-dark.png');

  /* Блок «Запросы» на телефоне: строки переносятся, кнопка отмены во всю
     ширину, горизонтального скролла нет. */
  await forceTheme(page, 'light');
  await page.size(390, 844);
  await page.eval(`
    try{window.scrollTo(0,330)}catch(e){}
    try{document.scrollingElement.scrollTop=330}catch(e){}
    const screen=document.getElementById('analyticsScreen');
    if(screen)screen.scrollTop=330;
    const main=document.querySelector('.hd-cab-main-col');
    if(main)main.scrollTop=330;
    return true;`);
  await sleep(400);
  await page.screenshot(join(outDir, '12-requests-390-light.png'));
  console.log('  ok   12-requests-390-light.png');
  await forceTheme(page, 'dark');
  await sleep(400);
  await page.screenshot(join(outDir, '13-requests-390-dark.png'));
  console.log('  ok   13-requests-390-dark.png');
  check('на 390 px блок «Запросы» без горизонтального скролла',
    await page.eval("return document.documentElement.scrollWidth<=window.innerWidth;"),
    `doc ${await page.eval('return document.documentElement.scrollWidth;')} ≤ win ${await page.eval('return window.innerWidth;')}`);

  await forceTheme(page, 'light');
  await page.size(1440, 1000);
  await openPatient(page, P1);
  await page.size(1440, 1000);
  await sleep(500);
  await page.screenshot(join(outDir, '03-patient-summary-1440-light.png'));
  console.log('  ok   03-patient-summary-1440-light.png');

  await forceTheme(page, 'dark');
  await sleep(400);
  await page.screenshot(join(outDir, '04-patient-summary-1440-dark.png'));
  console.log('  ok   04-patient-summary-1440-dark.png');

  await forceTheme(page, 'light');
  await page.size(1024, 900);
  await sleep(500);
  await page.screenshot(join(outDir, '05-patient-summary-1024-light.png'));
  console.log('  ok   05-patient-summary-1024-light.png');

  await page.size(390, 844);
  await sleep(500);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await page.screenshot(join(outDir, '06-patient-summary-390-light.png'));
  console.log('  ok   06-patient-summary-390-light.png');

  await forceTheme(page, 'dark');
  await sleep(400);
  await page.screenshot(join(outDir, '07-patient-summary-390-dark.png'));
  console.log('  ok   07-patient-summary-390-dark.png');

  /* Экран опроса в обеих темах: динамика, «Было → стало», распределения. */
  await page.size(1440, 1000);
  await forceTheme(page, 'light');
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('.hd-question-change')", 12000);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=260;return true;");
  await sleep(700);
  await page.screenshot(join(outDir, '08-survey-detail-1440-light.png'));
  console.log('  ok   08-survey-detail-1440-light.png');
  await forceTheme(page, 'dark');
  await sleep(400);
  await page.screenshot(join(outDir, '09-survey-detail-1440-dark.png'));
  console.log('  ok   09-survey-detail-1440-dark.png');

  /* Диалог добавления: строка после «Добавить» показывает «Запрос отправлен». */
  await forceTheme(page, 'light');
  await page.eval("hdPatientClose();hdCabinetGo('patients');hdClinicianAddPatientOpen();return true;");
  await page.waitUntil("!!document.querySelector('.hd-add-patient-row[data-patient-id=\"" + P5 + "\"]')", 8000);
  await page.eval(`const row=document.querySelector('.hd-add-patient-row[data-patient-id="${P5}"]');row.querySelector('button.is-add').click();return true;`);
  await page.waitUntil("document.getElementById('toast').textContent.includes('Запрос отправлен пациенту')", 6000);
  await page.size(1440, 1000);
  await sleep(400);
  await page.screenshot(join(outDir, '10-add-patient-request-1440-light.png'));
  console.log('  ok   10-add-patient-request-1440-light.png');
  await page.size(390, 844);
  await sleep(400);
  await page.screenshot(join(outDir, '11-add-patient-request-390-light.png'));
  console.log('  ok   11-add-patient-request-390-light.png');

  check('тринадцать снимков записаны',
    ['01-requests-1440-light.png', '02-requests-1440-dark.png',
      '03-patient-summary-1440-light.png', '04-patient-summary-1440-dark.png',
      '05-patient-summary-1024-light.png', '06-patient-summary-390-light.png',
      '07-patient-summary-390-dark.png', '08-survey-detail-1440-light.png',
      '09-survey-detail-1440-dark.png', '10-add-patient-request-1440-light.png',
      '11-add-patient-request-390-light.png', '12-requests-390-light.png',
      '13-requests-390-dark.png'].every((name) => existsSync(join(outDir, name))));
  await page.close();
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

  const profile = mkdtempSync(join(tmpdir(), 'hd-audit-v294-'));
  const port = 9600 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--force-device-scale-factor=1',
    '--window-size=1440,1000',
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
    await checkRequests();
    await checkAddRequest();
    await checkCancelRequest();
    await checkApproveRefresh();
    await checkPatientSummary();
  }
  await makeShots();

  console.log('\n' + '─'.repeat(70));
  const failed = results.filter((item) => !item.ok);
  if (failed.length) {
    console.log(`ПРОВАЛЕНО: ${failed.length} из ${results.length}`);
    failed.forEach((item) => console.log(`  - ${item.name}${item.detail ? `: ${item.detail}` : ''}`));
    cleanup();
    process.exit(1);
  }
  console.log(`ВСЁ ЧИСТО: ${results.length} проверок`);
  cleanup();
  process.exit(0);
}

main().catch((error) => {
  console.error(`СТЕНД УПАЛ: ${error.stack || error.message}`);
  process.exit(1);
});
