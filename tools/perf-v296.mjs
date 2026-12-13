#!/usr/bin/env node
/**
 * perf-v296.mjs — замеры производительности кабинета врача (headless Chrome
 * через DevTools Protocol, без Puppeteer).
 *
 * Запуск (нужен статический сервер проекта):
 *   node tools/perf-v296.mjs http://127.0.0.1:8765 before
 *   node tools/perf-v296.mjs http://127.0.0.1:8765 after
 *
 * Что меряет (Performance API внутри страницы, ответы бэкенда — детерминированная
 * заглушка, поэтому цифры сравнимы между прогонами):
 *   1) открытие карточки пациента: мс от клика по строке до готовой «Сводки»,
 *      число запросов /api/..., число полных перерисовок (innerHTML),
 *      созданные SVG-узлы, длинные задачи (longtask);
 *   2) переключение вкладок «Сводка ↔ Заметки» ×5: мс на переключение,
 *      запросы (должно быть 0), перерисовки;
 *   3) открытие экрана опроса: мс до готовых блоков вопросов, запросы
 *      (GET /clinician/instances/* и dynamics по каждому вопросу), перерисовки
 *      блока динамики, созданные SVG;
 *   4) наведение на графики: частота кадров при движении мыши над графиком
 *      против простоя (rAF-счётчик за 1.2 с);
 *   5) повторное открытие экрана опроса (кэш): мс и запросы.
 *
 * Результат — JSON в _perf/v296-<label>.json и таблица в stdout.
 * Код возврата: 0 — замеры сняты, 1 — стенд не поднялся.
 *
 * Как снять честное «до» (код из HEAD) рядом с «после»:
 *   1) robocopy HealthDiary_Constructor _perf/v296-before-site /E /XD img
 *   2) для js/app-auth-and-roles.js, js/app-analytics-and-platform.js и
 *      css/08-medical-dialogs-and-final-overrides.css записать версию из HEAD
 *      (git show HEAD:<путь>);
 *   3) поднять статику на 8766 (_perf/serve-before.mjs <путь> 8766) и гонять
 *      замеры по очереди: before → 8766, after → 8765; сводка минимумов —
 *      _perf/v296-summary.mjs.
 */
import { mkdirSync, writeFileSync, mkdtempSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const label = (process.argv[3] || 'run').replace(/[^\w.-]/g, '');
const outDir = join(repoRoot, '_perf');
const outFile = join(outDir, `v296-${label}.json`);
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      await response.text();
      if (response.ok) return;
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

const P2 = '6a2b7c88-3f7e-4b91-a1c2-5d8e9f0a1b22';
const P3 = '7c3d8e99-4a8f-4c02-b2d3-6e9f0a1b2c33';
const P4 = '8d4e9faa-5b90-4d13-c3e4-7fa0b1c2d344';
const P5 = '9e5fa0bb-6ca1-4e24-d4f5-80b1c2d3e455';
const P6 = 'a06fb1cc-7db2-4f35-e506-91c2d3e4f566';
const P7 = 'b17ac2dd-8ec3-4a46-f617-a2d3e4f50677';
const P8 = 'c28bd3ee-9fd4-4b57-0728-b3e4f5061788';
const T1 = '8b1d3c44-2a5a-4d2e-8f3b-77c1a9d2e333';
const T2 = '9c2e4d55-3b6b-4e3f-9a4c-88d2bae3f444';
const P1 = '5e0f2a26-1d1c-4c47-9c3a-0b7a2f1a9c11';

const QUESTION_COUNT = 12;
const INSTANCE_COUNT = 9;

/* ── заглушка бэкенда + инструменты замера ─────────────────────────────── */
function bootstrap() {
  return `(function(){
  var P1='${P1}',P2='${P2}',P3='${P3}',P4='${P4}',P5='${P5}',P6='${P6}',P7='${P7}',P8='${P8}';
  var T1='${T1}',T2='${T2}';
  var QCOUNT=${QUESTION_COUNT},ICount=${INSTANCE_COUNT};
  var pad=function(n){return String(n).padStart(2,'0')};
  var day=function(offset){var d=new Date();d.setHours(0,0,0,0);d.setDate(d.getDate()-offset);return d.getFullYear()+'-'+pad(d.getMonth()+1)+'-'+pad(d.getDate())};
  var moment=function(offset,hour){return day(offset)+'T'+pad(hour==null?9:hour)+':20:00'};

  /* ── счётчики замера ─────────────────────────────────────────────── */
  window.__hdPerf={inner:0,innerTargets:{},svg:0,fetch:[],long:[],adjacent:0};
  var perf=window.__hdPerf;
  try{
    var desc=Object.getOwnPropertyDescriptor(Element.prototype,'innerHTML');
    Object.defineProperty(Element.prototype,'innerHTML',{
      configurable:true,enumerable:desc.enumerable,get:desc.get,
      set:function(value){
        perf.inner+=1;
        var key='';
        try{
          if(this.id)key='#'+this.id;
          else if(this.getAttribute&&this.hasAttribute('data-hd-survey-dynamics'))key='[dynamics]';
          else if(this.getAttribute&&this.hasAttribute('data-hd-patient-body'))key='[body]';
          else if(this.getAttribute&&this.hasAttribute('data-hd-question-list'))key='[question-list]';
          else if(this.classList&&this.classList.length)key='.'+this.classList[0];
        }catch(e){}
        if(key)perf.innerTargets[key]=(perf.innerTargets[key]||0)+1;
        return desc.set.call(this,value);
      }
    });
    var iah=Element.prototype.insertAdjacentHTML;
    if(iah)Element.prototype.insertAdjacentHTML=function(){perf.adjacent+=1;return iah.apply(this,arguments)};
    var cns=Document.prototype.createElementNS;
    Document.prototype.createElementNS=function(ns){
      if(String(ns)==='http://www.w3.org/2000/svg')perf.svg+=1;
      return cns.apply(this,arguments);
    };
    if(window.PerformanceObserver){
      try{
        new PerformanceObserver(function(list){
          list.getEntries().forEach(function(entry){perf.long.push(Math.round(entry.duration))});
        }).observe({type:'longtask',buffered:true});
      }catch(e){}
    }
  }catch(e){}

  window.__hdPerfReset=function(){perf.inner=0;perf.innerTargets={};perf.svg=0;perf.fetch=[];perf.long=[];perf.adjacent=0};

  /* ── данные ──────────────────────────────────────────────────────── */
  var names=[['Анна','Петрова'],['Игорь','Соколов'],['Ольга','Смирнова'],['Дмитрий','Орлов'],
    ['Павел','Новиков'],['Мария','Кузнецова'],['Сергей','Волков'],['Елена','Морозова']];
  var ids=[P1,P2,P3,P4,P5,P6,P7,P8];
  var patients=ids.map(function(id,index){
    var pair=names[index]||['Пациент','Номер'+index];
    return {patientId:id,firstName:pair[0],secondName:pair[1],
      email:(pair[0].toLowerCase()+'.'+index+'@example.com'),
      total:index===0?9:3,completed:index===0?7:2,
      lastSurveyTitle:index%2?'Шкала тревоги':'Дневник головной боли',
      lastSurveyStatusCode:index%2?'partial':'completed',
      lastActivityAt:moment(index+1),addedAt:moment(80+index),acceptedAt:moment(78)};
  });
  var surveys=[];
  for(var ti=0;ti<2;ti++){
    var total=ti===0?ICount:3;
    for(var ii=0;ii<total;ii++){
      surveys.push({id:'inst-'+(ti?'b':'a')+(ii+1),templateId:ti?T2:T1,
        title:ti?'Шкала тревоги':'Дневник головной боли',date:day(ii+ti),
        startedAt:moment(ii+ti,10),statusCode:ii%3===2?'partial':'completed',
        respondentCode:'patient',questionsAnswered:ti?4:QCOUNT,questionsTotal:ti?4:QCOUNT,
        assignedByMe:ti===0});
    }
  }
  var questions=(function(){
    var list=[];
    for(var i=0;i<QCOUNT;i++){
      var kind=i%4;
      var type=kind===0?'scale':(kind===1?'yesno':(kind===2?'choice':'text'));
      var options=kind===2?['Головная боль','Усталость','Сон']:[];
      list.push({surveyInstanceQuestionId:'q'+(i+1)+'-uuid',templateQuestionId:'tq'+(i+1),
        text:'Вопрос '+(i+1)+': как вы себя чувствовали в этот день',
        type:type,options:options,answeredAt:moment(1)});
    }
    return list;
  })();
  var instancePayload=function(id){
    var offset=Number(String(id).replace(/[^0-9]/g,''))||1;
    return {id:id,statusCode:'completed',questions:questions.map(function(question,index){
      var kind=index%4;
      var answer=kind===0?String(4+((index+offset)%5)):(kind===1?(offset%2?'Да':'Нет'):(kind===2?['Головная боль','Усталость','Сон'][offset%3]:'Текст ответа '+offset));
      return {surveyInstanceQuestionId:question.surveyInstanceQuestionId,
        templateQuestionId:question.templateQuestionId,text:question.text,type:question.type,
        options:question.options.slice(),answer:answer,answeredAt:moment(offset,10)};
    })};
  };
  var detail={patientId:P1,firstName:'Анна',secondName:'Петрова',email:'anna.petrova@example.com',
    total:9,completed:7,lastActivityAt:moment(1),addedAt:moment(80),acceptedAt:moment(78),
    profile:{firstName:'Анна',secondName:'Петрова',age:34,placeOfInhabit:'Москва',
      allergies:['Пенициллин'],chronicDiseases:[{name:'Мигрень'}],
      medications:[{name:'Магний B6',dosage:'2 таблетки в день'}],
      healthNotes:'Наблюдается с 2024 года, эпизоды 2–3 раза в месяц.'}};
  window.__hdCanned={patients:patients,surveys:surveys,detail:detail};

  function dynamics(){
    var buckets=[];
    for(var offset=6;offset>=0;offset--){
      buckets.push({date:day(offset),answers:2,average:4+(offset%4),min:2,max:8});
    }
    var points=[];
    for(var offset2=6;offset2>=0;offset2-=2)points.push({date:day(offset2),count:1+(offset2%3)});
    return {questionCode:'',days:7,kind:'',buckets:buckets,
      series:[{label:'Да',points:points},{label:'Нет',points:points}]};
  }

  function route(url,method){
    if(url.indexOf('/api/clinician/patients/requests')>=0)return [];
    if(url.indexOf('/api/clinician/patients/removed')>=0)return [];
    if(url.indexOf('/api/clinician/patients/all')>=0)return window.__hdCanned.patients;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys\\/[^/]+\\/start/.test(url))return {id:'instance-new',templateId:T1,date:day(0),statusCode:'active',questionsTotal:QCOUNT,questionsAnswered:0};
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/surveys/.test(url))return window.__hdCanned.surveys;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/notes/.test(url))return method==='GET'?[]:{id:'note-1',text:'Заметка',createdAt:moment(1)};
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/mine$/.test(url))return null;
    if(/\\/api\\/clinician\\/patients\\/[^/]+\\/restore$/.test(url))return null;
    if(/\\/api\\/clinician\\/patients\\/[^/]+$/.test(url)){
      var match=url.match(/patients\\/([^/]+)$/);
      var id=match?decodeURIComponent(match[1]):'';
      if(id===P1)return window.__hdCanned.detail;
      var person=window.__hdCanned.patients.filter(function(item){return item.patientId===id})[0]||{};
      return {patientId:id,firstName:person.firstName||'',secondName:person.secondName||'',
        email:person.email||'',total:person.total||0,completed:person.completed||0,
        acceptedAt:person.acceptedAt||null,addedAt:person.addedAt||null,
        profile:{firstName:person.firstName||'',secondName:person.secondName||'',age:41,
          placeOfInhabit:'Казань',allergies:[],chronicDiseases:[],medications:[],healthNotes:''}};
    }
    if(/\\/api\\/clinician\\/patients(\\?|$)/.test(url))return window.__hdCanned.patients;
    if(url.indexOf('/api/clinician/history')>=0)return [];
    if(/\\/api\\/clinician\\/instances\\//.test(url)){
      var im=url.match(/instances\\/([^/?#]+)/);
      return instancePayload(im?decodeURIComponent(im[1]):'inst-a1');
    }
    if(/\\/api\\/analytics\\/surveys\\/[^/]+\\/questions\\/[^/]+\\/dynamics/.test(url))return dynamics();
    if(url.indexOf('/api/clinician/surveys')>=0){
      return [{templateId:T1,title:'Дневник головной боли',publishedVersionNumber:1,respondentCode:'clinician'},
        {templateId:T2,title:'Шкала тревоги',publishedVersionNumber:1,respondentCode:'patient'}];
    }
    if(url.indexOf('/api/clinician/favorites')>=0)return [];
    if(url.indexOf('/api/clinician/profile')>=0)return {};
    return [];
  }
  window.fetch=function(input,init){
    var url=String(input&&input.url?input.url:input);
    var method=String(init&&init.method||'GET').toUpperCase();
    if(url.indexOf('/api/auth/')>=0)return Promise.reject(new TypeError('offline (perf v296)'));
    perf.fetch.push({url:url,method:method});
    var data=route(url,method);
    return Promise.resolve(new Response(JSON.stringify(data===undefined?null:data),{
      status:200,headers:{'Content-Type':'application/json'}
    }));
  };

  try{
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'analytics',email:'doc@example.com',name:'Анна Петрова',loginAt:new Date().toISOString()}));
    sessionStorage.setItem('healthdiary_server_session_v1',JSON.stringify({accountId:'acc-1',email:'doc@example.com',displayName:'Анна Петрова',token:'perf-token'}));
    sessionStorage.setItem('healthdiary_role','analytics');
    localStorage.setItem('healthdiary_doctor_settings_v1','{"theme":"light","fontSize":"normal","language":"ru"}');
  }catch(e){}
})();`;
}

class Page {
  constructor(sessionId, targetId) {
    this.sessionId = sessionId;
    this.targetId = targetId;
    this.exceptions = [];
    cdp.on((message) => {
      if (message.sessionId !== this.sessionId) return;
      if (message.method === 'Runtime.exceptionThrown') {
        const details = message.params.exceptionDetails || {};
        this.exceptions.push(details.exception?.description || details.text || 'исключение');
      }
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
  async waitUntil(expression, timeout = 10000, step = 60) {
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
    await sleep(1200);
  }
  async size(width, height) {
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width, height, deviceScaleFactor: 1, mobile: false,
    }, this.sessionId);
    await sleep(250);
  }
  async mouseMove(x, y) {
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y, buttons: 0 }, this.sessionId);
  }
  close() {
    return cdp.send('Target.closeTarget', { targetId: this.targetId }).catch(() => {});
  }
}

async function newPage() {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const page = new Page(sessionId, targetId);
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: 1440, height: 900, deviceScaleFactor: 1, mobile: false,
  }, sessionId);
  await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: bootstrap() }, sessionId);
  await page.navigate(`${baseUrl}/analytics.html`);
  return page;
}

const summarize = (perf) => {
  const byKind = {};
  (perf.fetch || []).forEach((item) => {
    const url = item.url;
    let kind = 'other';
    if (/\/patients\/[^/]+\/surveys/.test(url)) kind = 'surveys';
    else if (/\/patients\/[^/]+$/.test(url)) kind = 'patientDetail';
    else if (/\/patients\/[^/]+\/notes/.test(url)) kind = 'notes';
    else if (/\/instances\//.test(url)) kind = 'instances';
    else if (/\/dynamics/.test(url)) kind = 'dynamics';
    else if (/\/clinician\/surveys/.test(url)) kind = 'clinicianSurveys';
    else if (/\/clinician\/patients(\?|$)/.test(url)) kind = 'patients';
    byKind[kind] = (byKind[kind] || 0) + 1;
  });
  return {
    requests: (perf.fetch || []).length,
    byKind,
    innerHtml: perf.inner || 0,
    innerTargets: perf.innerTargets || {},
    svg: perf.svg || 0,
    adjacent: perf.adjacent || 0,
    longTasks: (perf.long || []).length,
    longTasksMax: (perf.long || []).reduce((max, value) => Math.max(max, value), 0),
    longTasksTotal: (perf.long || []).reduce((sum, value) => sum + value, 0),
  };
};

async function measurePatientOpen(page) {
  await page.eval("if(typeof hdCabinetGo==='function')hdCabinetGo('patients');return true;");
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 12000);
  await sleep(400);
  const result = await page.eval(`
    window.__hdPerfReset();
    const t0=performance.now();
    const row=document.querySelector('.analytics-client-row');
    row.click();
    await new Promise(resolve=>{
      const tick=()=>{
        if(document.querySelector('[data-hd-patient-summary]'))resolve();
        else requestAnimationFrame(tick);
      };
      tick();
    });
    const openMs=Math.round((performance.now()-t0)*10)/10;
    await new Promise(r=>setTimeout(r,120));
    return JSON.stringify({openMs,perf:window.__hdPerf});`);
  const parsed = JSON.parse(result);
  return { openMs: parsed.openMs, ...summarize(parsed.perf) };
}

async function measureTabs(page) {
  const result = await page.eval(`
    window.__hdPerfReset();
    const times=[];
    for(let i=0;i<5;i++){
      const target=i%2===0?'notes':'overview';
      const t0=performance.now();
      document.querySelector('[data-hd-patient-tab="'+target+'"]').click();
      await new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r)));
      times.push(Math.round((performance.now()-t0)*10)/10);
    }
    document.querySelector('[data-hd-patient-tab="overview"]').click();
    await new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r)));
    return JSON.stringify({times,perf:window.__hdPerf});`);
  const parsed = JSON.parse(result);
  const avg = Math.round((parsed.times.reduce((sum, value) => sum + value, 0) / parsed.times.length) * 10) / 10;
  return { switchAvgMs: avg, times: parsed.times, ...summarize(parsed.perf) };
}

/* Раскадровка кадров на время загрузки экрана: сколько кадров «провалилось»
   (дольше 32 мс) и какая была самая длинная пауза. Это и есть «подлагивание».
   Рядом — метрики CDP за то же окно: сколько мс ушло на скрипт, стили и раскладку. */
async function measureSurveyOpen(page) {
  const metric = async () => {
    const result = await cdp.send('Performance.getMetrics', {}, page.sessionId);
    const map = {};
    (result.metrics || []).forEach((item) => { map[item.name] = item.value; });
    return map;
  };
  const before = await metric();
  const result = await page.eval(`
    window.__hdPerfReset();
    const deltas=[];
    let last=performance.now();
    let sampling=true;
    const loop=()=>{
      if(!sampling)return;
      const now=performance.now();
      deltas.push(Math.round((now-last)*10)/10);
      last=now;
      requestAnimationFrame(loop);
    };
    requestAnimationFrame(loop);
    const t0=last;
    const group=document.querySelector('.hd-patient-survey-group');
    if(!group)return JSON.stringify({error:'нет карточки опроса'});
    /* Разбор по фазам: синхронная часть клика и суммарное время перерисовок
       блока динамики (обёртка над hdPatientRenderSurveyDynamics). */
    window.__dynStats={calls:0,ms:0};
    window.__partsStats={calls:0,ms:0};
    const origDyn=window.hdPatientRenderSurveyDynamics;
    if(typeof origDyn==='function'){
      window.hdPatientRenderSurveyDynamics=function(){
        const started=performance.now();
        const out=origDyn.apply(this,arguments);
        window.__dynStats.ms+=performance.now()-started;
        window.__dynStats.calls+=1;
        return out;
      };
    }
    const origParts=window.hdPatientQuestionParts;
    if(typeof origParts==='function'){
      window.hdPatientQuestionParts=function(){
        const started=performance.now();
        const out=origParts.apply(this,arguments);
        window.__partsStats.ms+=performance.now()-started;
        window.__partsStats.calls+=1;
        return out;
      };
    }
    const clickStart=performance.now();
    group.click();
    const syncMs=Math.round((performance.now()-clickStart)*10)/10;
    await new Promise(resolve=>{
      const tick=()=>{
        if(document.querySelector('.hd-question-change')||document.querySelector('.hd-question'))resolve();
        else requestAnimationFrame(tick);
      };
      tick();
    });
    const openMs=Math.round((performance.now()-t0)*10)/10;
    await new Promise(r=>setTimeout(r,700));
    sampling=false;
    const questions=document.querySelectorAll('[data-hd-question]').length;
    const charts=document.querySelectorAll('[data-hd-qdyn-canvas]').length;
    const gaps=deltas.slice(1);
    const stalls=gaps.filter(value=>value>32);
    return JSON.stringify({openMs,syncMs,dynCalls:window.__dynStats.calls,
      dynMs:Math.round(window.__dynStats.ms*10)/10,
      partsCalls:window.__partsStats.calls,partsMs:Math.round(window.__partsStats.ms*10)/10,questions,charts,frames:gaps.length,
      stallFrames:stalls.length,
      stallMax:gaps.length?Math.max.apply(null,gaps):0,
      perf:window.__hdPerf});`);
  const parsed = JSON.parse(result);
  if (parsed.error) throw new Error(parsed.error);
  const after = await metric();
  const ms = (value) => Math.round((Number(value) || 0) * 1000 * 10) / 10;
  const spent = {
    script: Math.round((ms(after.ScriptDuration) - ms(before.ScriptDuration)) * 10) / 10,
    style: Math.round((ms(after.RecalcStyleDuration) - ms(before.RecalcStyleDuration)) * 10) / 10,
    layout: Math.round((ms(after.LayoutDuration) - ms(before.LayoutDuration)) * 10) / 10,
    styleCount: Math.round((after.RecalcStyleCount || 0) - (before.RecalcStyleCount || 0)),
    layoutCount: Math.round((after.LayoutCount || 0) - (before.LayoutCount || 0)),
  };
  return {
    openMs: parsed.openMs,
    syncMs: parsed.syncMs,
    dynCalls: parsed.dynCalls,
    dynMs: parsed.dynMs,
    partsCalls: parsed.partsCalls,
    partsMs: parsed.partsMs,
    questions: parsed.questions,
    charts: parsed.charts,
    frames: parsed.frames,
    stallFrames: parsed.stallFrames,
    stallMax: parsed.stallMax,
    spent,
    ...summarize(parsed.perf),
  };
}

async function measureReopen(page) {
  const result = await page.eval(`
    window.__hdPerfReset();
    hdPatientSetView('overview');
    await new Promise(r=>requestAnimationFrame(r));
    const t0=performance.now();
    document.querySelector('.hd-patient-survey-group').click();
    await new Promise(resolve=>{
      const tick=()=>{
        if(document.querySelector('[data-hd-question]'))resolve();
        else requestAnimationFrame(tick);
      };
      tick();
    });
    const openMs=Math.round((performance.now()-t0)*10)/10;
    await new Promise(r=>setTimeout(r,200));
    return JSON.stringify({openMs,perf:window.__hdPerf});`);
  const parsed = JSON.parse(result);
  return { openMs: parsed.openMs, ...summarize(parsed.perf) };
}

/* Стоимость наведения на график: метрики CDP Performance за 1.2 с простоя и
   за 1.2 с движения мыши по графику. Разница — это работа, которую браузер
   делает из-за :hover и подсказок <title> в SVG. */
async function measureHover(page) {
  const box = JSON.parse(await page.eval(`
    const canvas=document.querySelector('.hd-qdyn-canvas');
    if(!canvas)return JSON.stringify({ok:false});
    const rect=canvas.getBoundingClientRect();
    return JSON.stringify({ok:true,x:Math.round(rect.left+rect.width/2),y:Math.round(rect.top+rect.height/2),
      w:Math.round(rect.width),h:Math.round(rect.height)});`));
  if (!box.ok) return { ok: false };

  const metrics = async () => {
    const result = await cdp.send('Performance.getMetrics', {}, page.sessionId);
    const map = {};
    (result.metrics || []).forEach((item) => { map[item.name] = item.value; });
    return map;
  };
  const ms = (value) => Math.round((Number(value) || 0) * 1000 * 10) / 10;
  const delta = (after, before) => ({
    script: Math.round((ms(after.ScriptDuration) - ms(before.ScriptDuration)) * 10) / 10,
    style: Math.round((ms(after.RecalcStyleDuration) - ms(before.RecalcStyleDuration)) * 10) / 10,
    layout: Math.round((ms(after.LayoutDuration) - ms(before.LayoutDuration)) * 10) / 10,
    styleCount: Math.round((after.RecalcStyleCount || 0) - (before.RecalcStyleCount || 0)),
    layoutCount: Math.round((after.LayoutCount || 0) - (before.LayoutCount || 0)),
  });

  await page.mouseMove(box.x, box.y);
  await page.mouseMove(10, 10);
  await sleep(300);
  let before = await metrics();
  await sleep(1200);
  let after = await metrics();
  const idle = delta(after, before);

  before = await metrics();
  const started = Date.now();
  let step = 0;
  while (Date.now() - started < 1200) {
    const x = box.x + Math.round(Math.cos(step / 3) * Math.min(60, box.w / 3));
    const y = box.y + Math.round(Math.sin(step / 4) * Math.min(20, box.h / 4));
    await page.mouseMove(x, y);
    await sleep(30);
    step += 1;
  }
  after = await metrics();
  const hover = delta(after, before);
  return { ok: true, idle, hover };
}

/* Полный сценарий врача: карточка → вкладки → опрос → назад → закрыть →
 * следующая карточка. Ищем повторные GET одного и того же адреса. */
async function measureSession(page) {
  const result = await page.eval(`
    window.__hdPerfReset();
    if(typeof hdPatientClose==='function')hdPatientClose();
    await new Promise(r=>setTimeout(r,250));
    if(typeof hdPatientClose==='function')hdPatientClose();
    await new Promise(r=>setTimeout(r,250));
    const opened=[];
    for(const index of [0,1,2]){
      document.querySelectorAll('.analytics-client-row')[index].click();
      await new Promise(resolve=>{
        const tick=()=>{
          if(document.querySelector('[data-hd-patient-summary]'))resolve();
          else requestAnimationFrame(tick);
        };
        tick();
      });
      if(opened.length===0){
        document.querySelector('[data-hd-patient-tab="notes"]').click();
        await new Promise(r=>requestAnimationFrame(r));
        document.querySelector('[data-hd-patient-tab="overview"]').click();
        await new Promise(r=>requestAnimationFrame(r));
      }
      opened.push(index+1);
      hdPatientClose();
      await new Promise(r=>setTimeout(r,250));
    }
    await new Promise(r=>setTimeout(r,300));
    return JSON.stringify({opened,perf:window.__hdPerf});`);
  const parsed = JSON.parse(result);
  const counts = {};
  (parsed.perf.fetch || []).forEach((item) => {
    const key = `${item.method} ${item.url}`;
    counts[key] = (counts[key] || 0) + 1;
  });
  const duplicates = Object.entries(counts).filter(([, count]) => count > 1)
    .map(([key, count]) => `${count}× ${key}`);
  return { patients: parsed.opened.length, ...summarize(parsed.perf), duplicates };
}

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  await waitForHttp(`${baseUrl}/index.html`).catch((error) => {
    console.error(`Сайт недоступен: ${error.message}`);
    process.exit(1);
  });
  mkdirSync(outDir, { recursive: true });

  const profile = mkdtempSync(join(tmpdir(), 'hd-perf-v296-'));
  const port = 9900 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new', '--disable-gpu', '--no-sandbox', '--no-first-run',
    '--no-default-browser-check', '--hide-scrollbars', '--force-device-scale-factor=1',
    '--window-size=1440,900', `--user-data-dir=${profile}`, `--remote-debugging-port=${port}`,
    'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => { try { chrome.kill(); } catch { /* уже */ } };
  process.on('exit', cleanup);

  try {
    await waitForHttp(`http://127.0.0.1:${port}/json/version`, 20000);
    const version = JSON.parse(await (await fetch(`http://127.0.0.1:${port}/json/version`)).text());
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  const report = { label, at: new Date().toISOString(), baseUrl };
  await cdp.send('Performance.enable', {}, null).catch(() => {});
  const page = await newPage();
  try {
    await cdp.send('Performance.enable', {}, page.sessionId).catch(() => {});
    await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 15000);
    report.bootInnerHtml = await page.eval('return window.__hdPerf.inner;');
    report.patientOpen = await measurePatientOpen(page);
    report.tabs = await measureTabs(page);
    report.surveyOpen = await measureSurveyOpen(page);
    report.surveyReopen = await measureReopen(page);
    report.hover = await measureHover(page);
    report.session = await measureSession(page);
    report.exceptions = page.exceptions;
  } catch (error) {
    console.error(`Замер упал: ${error.stack || error.message}`);
    cleanup();
    process.exit(1);
  }

  writeFileSync(outFile, JSON.stringify(report, null, 2));
  console.log(`\nзамер «${label}» записан: ${outFile}\n`);
  const rows = [
    ['открытие карточки, мс', report.patientOpen.openMs],
    ['  запросов', report.patientOpen.requests],
    ['  по видам', JSON.stringify(report.patientOpen.byKind)],
    ['  innerHTML-установок', report.patientOpen.innerHtml],
    ['  SVG-узлов', report.patientOpen.svg],
    ['  longtask', `${report.patientOpen.longTasks} / max ${report.patientOpen.longTasksMax} мс`],
    ['переключение вкладки, мс (среднее)', report.tabs.switchAvgMs],
    ['  запросов при переключении', report.tabs.requests],
    ['  innerHTML-установок', report.tabs.innerHtml],
    ['открытие экрана опроса, мс', report.surveyOpen.openMs],
    ['  синхронный клик, мс', report.surveyOpen.syncMs],
    ['  перерисовки динамики', `${report.surveyOpen.dynCalls} × = ${report.surveyOpen.dynMs} мс`],
    ['  расчёт блоков вопроса', `${report.surveyOpen.partsCalls} × = ${report.surveyOpen.partsMs} мс`],
    ['  вопросов / графиков', `${report.surveyOpen.questions} / ${report.surveyOpen.charts}`],
    ['  запросов', report.surveyOpen.requests],
    ['  по видам', JSON.stringify(report.surveyOpen.byKind)],
    ['  innerHTML-установок', report.surveyOpen.innerHtml],
    ['  innerTargets', JSON.stringify(report.surveyOpen.innerTargets)],
    ['  SVG-узлов', report.surveyOpen.svg],
    ['  longtask', `${report.surveyOpen.longTasks} / max ${report.surveyOpen.longTasksMax} мс`],
    ['повторное открытие опроса, мс', report.surveyReopen.openMs],
    ['  запросов', report.surveyReopen.requests],
    ['опрос: кадры/провалы (>32 мс)', `${report.surveyOpen.frames} / ${report.surveyOpen.stallFrames}, max ${report.surveyOpen.stallMax} мс`],
    ['опрос: script/style/layout, мс', `${report.surveyOpen.spent.script} / ${report.surveyOpen.spent.style} / ${report.surveyOpen.spent.layout}`],
    ['наведение: script/style/layout, мс', report.hover.ok
      ? `простой ${report.hover.idle.script}/${report.hover.idle.style}/${report.hover.idle.layout}`
        + ` → наведение ${report.hover.hover.script}/${report.hover.hover.style}/${report.hover.hover.layout}`
      : 'нет графика'],
    ['сессия: три карточки, запросов', report.session.requests],
    ['  повторы запросов', report.session.duplicates.length ? report.session.duplicates.join('; ') : 'нет'],
  ];
  const width = Math.max(...rows.map((row) => String(row[0]).length));
  rows.forEach(([name, value]) => console.log(`  ${String(name).padEnd(width)}  ${value}`));
  if (report.exceptions && report.exceptions.length) {
    console.log('\nИСКЛЮЧЕНИЯ JS:');
    report.exceptions.forEach((item) => console.log(`  - ${item}`));
  }
  cleanup();
  process.exit(0);
}

let cdp = null;
main().catch((error) => {
  console.error(`СТЕНД УПАЛ: ${error.stack || error.message}`);
  process.exit(1);
});

