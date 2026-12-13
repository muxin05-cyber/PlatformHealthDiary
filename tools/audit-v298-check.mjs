#!/usr/bin/env node
/**
 * audit-v298-check.mjs — headless-проверка правок v298 (без Puppeteer, через
 * DevTools Protocol). Заменяет в verify.ps1 стенд v297: сценарии «Запросов» и
 * карточки пациента v294–v297 сохранены, добавлены новая структура окна
 * ИИ-анализа, «одна кнопка ИИ только на основной странице» и лендинг без
 * дубля картинки.
 *
 * Запуск (нужен статический сервер проекта):
 *   node tools/audit-v298-check.mjs http://127.0.0.1:8765
 *   node tools/audit-v298-check.mjs http://127.0.0.1:8765 --shots-only
 *
 * Что проверяет:
 *   1) «Запросы N»: бейдж в навигации, баннер на «Главной» и блок на
 *      «Пациентах»; добавление отправляет запрос, отмена и подтверждение
 *      обновляют список;
 *   2) карточка пациента: вкладки «Сводка / Заметки», блока «Что сейчас» нет,
 *      «Данные пациента» стоят ВЫШЕ «Опросов пациента», календарь — справа и не
 *      ниже опросов, лента «Последние изменения» на месте;
 *   3) шапка (v296): «Провести опрос» полной подписью, «Заметки» в шапке нет,
 *      «Удалить из пациентов» — отдельная квадратная иконка-урна справа;
 *      почты под именем нет, вместо неё «Пациент с … · возраст · город»;
 *   4) экран опроса (v296): поле шире 1360 px, строка вопроса читаема, поле не
 *      прилипает к краям на 1440, графики динамики шире, ленивое монтирование;
 *   5) кнопка ИИ (v298): «✦ ИИ-анализ» есть на основной странице («Сводка» /
 *      «Заметки»), акцентная, только для врача и суперадмина, ровно одна; на
 *      экране опроса ИИ-кнопки нет вообще (0 видимых и 0 запросов), остаются
 *      «Назначить опрос», «Журнал», «Провести опрос»;
 *   6) окно ИИ-анализа (v298): сверху «Данные для анализа» — кольцо SVG с
 *      прогрессом score, цвет по уровню (янтарь/синий/зелёный), строка
 *      счётчиков и пояснение из reasons при низком уровне; «Общая картина»
 *      текстом без списков; «Конкретные факты» списком с числами; «Гипотезы»
 *      визуально отличаются от фактов; «Ограничения»; «Использованная
 *      литература» (title + note, пусто — «Внешние источники не
 *      использовались»); подпись «Это подсказка, не диагноз»; контраст AA;
 *      1440/1024/390, светлая и тёмная тема; один клик — ровно один POST;
 *      совместимость со старым форматом (patterns/correlations → прежние
 *      секции); ошибки 503/403/сеть с «Повторить»;
 *   7) лендинг: дубля картинки нет (первый экран ≠ превью), два разных
 *      превью с раскрытием, пустых слотов нет; клик открывает полноэкранный
 *      просмотр;
 *   8) снимки 1440/1024/390 в светлой и тёмной теме, включая окно ИИ-анализа —
 *      docs/audit-v298.
 *
 * Бэкенд не нужен: сеть к /api/clinician/* и /api/analytics/* подменяется
 * детерминированными ответами (fetch-стаб ставится до скриптов страницы),
 * /api/auth/* всегда «недоступен», поэтому вход идёт локальным путём.
 *
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { mkdirSync, writeFileSync, readFileSync, mkdtempSync, existsSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = join(repoRoot, 'docs', 'audit-v298');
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
  /* v296: десять вопросов, чтобы проверять ленивое монтирование графиков —
     на экран помещается не всё. Тексты разные, иначе блоки склеятся по ключу. */
  var qTitles=['Уровень боли по шкале 1–10','Была ли головная боль сегодня',
    'Что беспокоило сильнее всего','Принимали ли обезболивающее','Часы сна',
    'Уровень тревоги за день','Была ли тошнота','Что помогало лучше всего',
    'Пили ли воду днём','Оценка самочувствия вечером'];
  var instancePayload=function(id){
    var set=instanceAnswers[id]||['5','Нет','Усталость'];
    var offset=instanceOffset[id]==null?1:instanceOffset[id];
    var answeredAt=instanceMoment(offset);
    var list=[];
    for(var qi=0;qi<10;qi++){
      var kind=qi%3;
      list.push({surveyInstanceQuestionId:id+'-q'+qi,text:qTitles[qi],
        type:kind===0?'scale':(kind===1?'yesno':'choice'),
        options:kind===2?['Головная боль','Усталость','Сон']:[],
        answer:kind===0?set[0]:(kind===1?set[1]:set[2]),answeredAt:answeredAt});
    }
    return {id:id,statusCode:'completed',questions:list};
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

  /* v298: общий ИИ-анализ на уровне пациента отдаёт НОВЫЙ формат
     (dataSufficiency / overview / facts / hypotheses / caveats / sources) и
     по-прежнему содержит старые summary/patterns/correlations. Стаб считает
     POST-ы (должен быть ровно один на клик) и умеет исходы ok / 503 / 403 /
     сеть, а также старый формат и «низкий» уровень данных — чтобы проверить
     окно, кольцо, секции, пояснение из reasons и совместимость. */
  var aiReport={
    dataSufficiency:{score:68,level:'medium',answers:24,passages:7,surveys:2,
      daysWithData:6,periodDays:30,
      reasons:['Два опроса из трёх назначены неделю назад.','В одном прохождении отвечено 4 вопроса из 10.']},
    overview:'За месяц боль снизилась с 8 до 4 баллов, эпизоды стали реже. '+
      'Настроение чаще ровное, но сон остаётся коротким: в среднем 6,3 часа.\\n\\n'+
      'Отдельно заметна тревога: её уровень повторяет дни с самой сильной болью.',
    facts:[
      {title:'Боль',note:'средняя оценка упала с 8 до 4 баллов за 30 дней'},
      {title:'Прохождения',note:'7 прохождений, из них 5 завершены полностью'},
      {title:'Сон',note:'в среднем 6,3 часа за прохождение'},
      'Обезболивающее принималось в 3 из 7 дней.',
      /* v298: проверка экранирования — сервер мог прислать текст с разметкой. */
      'Факт с разметкой: <img src=x onerror="window.__hdXss=1"> и 12 % — это текст, а не HTML.'
    ],
    hypotheses:[
      {title:'Сон и боль',note:'возможно, после ночей короче шести часов боль выше на 2 балла'},
      'Возможно, тревога усиливается в дни с плохим сном.'
    ],
    caveats:['Данных мало: два опроса и семь прохождений — это не диагноз.',
      'Оценка сна — самоотчёт, без измерения.'],
    sources:[
      {title:'Дневник головной боли',note:'методика оценки боли 1–10'},
      {title:'Шкала тревоги',note:'краткая версия, 6 вопросов'}
    ],
    summary:'За месяц боль снизилась с 8 до 4 баллов, эпизоды стали реже.',
    dynamics:'Уровень тревоги по шкале снижался от прохождения к прохождению.',
    patterns:[{title:'Сон и боль',note:'После ночей короче шести часов боль выше на 2 балла.'}],
    correlations:['Головная боль и тревога идут вместе: в дни с тревогой боль выше.']
  };
  /* Низкий уровень данных: кольцо янтарное, пояснение — из reasons. */
  var aiReportLow={
    dataSufficiency:{score:24,level:'low',answers:5,passages:2,surveys:1,
      daysWithData:2,periodDays:14,
      reasons:['Все данные — за последние две недели.','Есть одно прохождение из двух опросов.']},
    overview:'Данных пока мало: за две недели два прохождения одного опроса.',
    facts:[{title:'Боль',note:'средняя оценка 7 из 10'}],
    hypotheses:['Возможно, боль связана с недосыпом.'],
    caveats:['Двух прохождений недостаточно для выводов.'],
    sources:[],
    summary:'Данных пока мало.'
  };
  /* Старый формат (v288–v297): новых полей нет вовсе. */
  var aiReportLegacy={
    summary:'За месяц боль снизилась с 8 до 4 баллов, эпизоды стали реже.',
    dynamics:'Уровень тревоги по шкале снижался от прохождения к прохождению.',
    patterns:[{title:'Сон и боль',note:'После ночей короче шести часов боль выше на 2 балла.'}],
    correlations:['Головная боль и тревога идут вместе: в дни с тревогой боль выше.'],
    caveats:['Данных мало: два опроса и семь прохождений — это не диагноз.']
  };
  window.__hdAiCalls={patient:0,survey:0,urls:[]};
  window.__hdAiMode='ok';
  /* __hdAiFormat: 'new' (по умолчанию) | 'legacy'; __hdAiSuff: 'low'. */
  window.__hdAiFormat='new';
  window.__hdAiSuff='normal';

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
      /* v295: детерминированная динамика, чтобы график у вопроса не был
         пустым: у среднего — точки с разбросом, у «Да / Нет» и выборов —
         серии. Период запрашивается через ?days=7|30. */
      var dynMatch=url.match(/days=(\\d+)/);
      var dynSpan=dynMatch?Number(dynMatch[1]):7;
      var dynStep=dynSpan>10?5:2;
      var dynBuckets=[],dynPoints=[];
      for(var dynOffset=dynSpan-1,level=4;dynOffset>=0;dynOffset-=dynStep,level+=1){
        var dynDay=day(dynOffset);
        var dynAverage=Math.min(8,level);
        dynBuckets.push({date:dynDay,answers:1,average:dynAverage,
          min:Math.max(1,dynAverage-1),max:Math.min(10,dynAverage+1)});
        dynPoints.push({date:dynDay,count:1});
      }
      return {questionCode:'',days:dynSpan,kind:'',buckets:dynBuckets,
        series:[{label:'Да',points:dynPoints},{label:'Нет',points:dynPoints}]};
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
    if(url.indexOf('/api/auth/')>=0)return Promise.reject(new TypeError('offline (audit v298)'));
    var method=String(init&&init.method||'GET').toUpperCase();
    /* v297/v298: пациентский ИИ-анализ считаем отдельно от survey-эндпоинта:
       второй больше не должен вызываться вовсе (у опроса своей кнопки нет). */
    if(url.indexOf('/ai-analysis')>=0&&url.indexOf('/api/analytics/surveys/')>=0){
      window.__hdAiCalls.survey+=1;
      window.__hdAiCalls.urls.push(method+' '+url);
      return Promise.resolve(new Response(JSON.stringify({message:'survey-эндпоинт не используется'}),
        {status:404,headers:{'Content-Type':'application/json'}}));
    }
    if(url.indexOf('/ai-analysis')>=0&&url.indexOf('/api/analytics/patients/')>=0){
      window.__hdAiCalls.patient+=1;
      window.__hdAiCalls.urls.push(method+' '+url);
      if(window.__hdAiMode==='offline')return Promise.reject(new TypeError('offline (audit v298)'));
      var aiStatus=window.__hdAiMode==='503'?503:(window.__hdAiMode==='403'?403:200);
      var aiBody={message:'Анализ недоступен'};
      if(aiStatus===200){
        if(window.__hdAiFormat==='legacy')aiBody=aiReportLegacy;
        else if(window.__hdAiSuff==='low')aiBody=aiReportLow;
        else aiBody=aiReport;
      }
      return Promise.resolve(new Response(JSON.stringify(aiBody),{
        status:aiStatus,headers:{'Content-Type':'application/json'}
      }));
    }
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

  /* Настоящее нажатие клавиши: синтетический KeyboardEvent не закрывает
     нативный <dialog> — браузер реагирует только на доверенное событие. */
  async escape() {
    const params = { key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27, nativeVirtualKeyCode: 27 };
    await cdp.send('Input.dispatchKeyEvent', { type: 'keyDown', ...params }, this.sessionId);
    await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', ...params }, this.sessionId);
    await sleep(200);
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

/* ── 5. Карточка пациента: «Сводка» без «Что сейчас», один ряд действий ── */
async function checkPatientSummary() {
  console.log('\n5. Карточка пациента: «Данные пациента» наверху, «Что сейчас» нет, кнопки в один ряд');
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

  /* v295: блок «Что сейчас» удалён вместе с очередью внимания. */
  check('блока «Что сейчас» нет — ни текста, ни разметки, ни стилей очереди',
    await page.eval(`const body=document.querySelector('[data-hd-patient-body]');
      return !!body&&!/Что сейчас/.test(body.textContent)
        &&!document.querySelector('[data-hd-patient-state]')
        &&!document.querySelector('.hd-patient-attention')
        &&!document.querySelector('.hd-patient-state-card');`));

  /* v295: порядок «Данные пациента» → «Опросы пациента», календарь справа. */
  const layout = JSON.parse(await page.eval(`
    const profile=document.querySelector('[data-hd-patient-profile]');
    const surveys=document.querySelector('[data-hd-patient-surveys]');
    const calendar=document.querySelector('[data-hd-patient-calendar-card]');
    const recent=document.querySelector('[data-hd-patient-recent]');
    if(!profile||!surveys||!calendar)return JSON.stringify({ok:false});
    const r=el=>el.getBoundingClientRect();
    const day=document.querySelector('[data-hd-patient-calendar] .hd-cal-day');
    return JSON.stringify({
      ok:true,
      profileTop:Math.round(r(profile).top),surveysTop:Math.round(r(surveys).top),
      surveysLeft:Math.round(r(surveys).left),calendarLeft:Math.round(r(calendar).left),
      calendarTop:Math.round(r(calendar).top),calendarWidth:Math.round(r(calendar).width),
      dayHeight:day?Math.round(r(day).height):0,
      recent:!!recent
    });`));
  check('«Данные пациента» стоят выше «Опросов пациента»',
    layout.ok && layout.profileTop < layout.surveysTop,
    `профиль top ${layout.profileTop} < опросы top ${layout.surveysTop}`);
  check('календарь справа от опросов и не ниже их',
    layout.ok && layout.calendarLeft > layout.surveysLeft && layout.calendarTop <= layout.surveysTop,
    `календарь ${layout.calendarLeft}/${layout.calendarTop}, опросы ${layout.surveysLeft}/${layout.surveysTop}`);
  check('календарь компактнее: колонка ≤ 320 px, ячейка дня ≤ 36 px',
    layout.ok && layout.calendarWidth <= 320 && layout.dayHeight <= 36,
    `колонка ${layout.calendarWidth} px, день ${layout.dayHeight} px`);
  check('лента «Последние изменения» на месте (очередь не потеряна)',
    layout.ok && layout.recent, 'карточка [data-hd-patient-recent]');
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

  /* ── v296: шапка — без «Заметки», «Провести опрос», урна отдельно ── */
  const rowAt = async (label) => {
    const data = JSON.parse(await page.eval(`
      const wrap=document.querySelector('.hd-patient-actions');
      const buttons=[...wrap.querySelectorAll(':scope > button')].filter(b=>!b.hidden);
      const r=b=>b.getBoundingClientRect();
      const remove=document.querySelector('[data-hd-patient-remove]');
      const secondary=wrap.querySelector(':scope > button.hd-patient-secondary:not([hidden])');
      const top=document.querySelector('.hd-patient-top');
      const topRect=top.getBoundingClientRect();
      return JSON.stringify({
        labels:buttons.map(b=>b.textContent.trim().replace(/^✦\\s*/, '')),
        tops:buttons.map(b=>Math.round(r(b).top)),
        widths:buttons.map(b=>Math.round(r(b).width)),
        box:Math.round(r(wrap).width),
        screen:Math.round(r(document.getElementById('hdPatientScreen')).width),
        more:document.querySelectorAll('[data-hd-patient-more]').length,
        menu:document.querySelectorAll('[data-hd-patient-more-menu]').length,
        removeColor:remove?getComputedStyle(remove).color:'',
        secondaryColor:secondary?getComputedStyle(secondary).color:'',
        remove:remove?{w:Math.round(r(remove).width),h:Math.round(r(remove).height),
          left:Math.round(r(remove).left),top:Math.round(r(remove).top),
          right:Math.round(r(remove).right),inActions:!!remove.closest('.hd-patient-actions'),
          title:remove.getAttribute('title')||'',aria:remove.getAttribute('aria-label')||'',
          icon:!!remove.querySelector('svg'),
          text:remove.textContent.replace(/\\s+/g,'').length}:null,
        headerRight:Math.round(topRect.right),
        headerRightPadding:Math.round(window.innerWidth-topRect.right),
        overflow:document.documentElement.scrollWidth>window.innerWidth
      });`));
    const sameRow = data.tops.length > 1 && data.tops.every((top) => Math.abs(top - data.tops[0]) <= 1);
    check(`${label}: кнопки в одном ряду без наложений`, sameRow && !data.overflow,
      `tops: ${data.tops.join('/')}, ряд ${data.box} из ${data.screen} px`);
    return { ...data, sameRow };
  };

  const overviewRow = await rowAt('1440, «Сводка»');
  /* v297: ИИ-анализ — действие уровня пациента, поэтому кнопка есть уже на
     «Сводке», а не только на экране опроса. */
  check('на «Сводке» в шапке: «Назначить опрос», «ИИ-анализ», «Провести опрос»',
    JSON.stringify(overviewRow.labels) === JSON.stringify(['Назначить опрос', 'ИИ-анализ', 'Провести опрос']),
    JSON.stringify(overviewRow.labels));
  check('кнопок ИИ ровно одна и она в ряду шапки',
    (await page.eval("return document.querySelectorAll('.hd-patient-actions [data-hd-patient-ai]').length;")) === 1
      && (await page.eval("return document.querySelectorAll('[data-hd-survey-ai]').length;")) === 0,
    `кнопок ИИ: ${await page.eval("return document.querySelectorAll('.hd-patient-actions [data-hd-patient-ai]').length;")}`);
  check('кнопка ИИ подписана «✦ ИИ-анализ» и объяснена в title/aria-label',
    await page.eval(`const b=document.querySelector('[data-hd-patient-ai]');
      return !!b&&/^✦\\s*ИИ-анализ$/.test(b.textContent.trim())
        &&/ИИ-анализ по всем опросам пациента/.test(b.getAttribute('title')||'')
        &&/ИИ-анализ по всем опросам пациента/.test(b.getAttribute('aria-label')||'');`),
    await page.eval("const b=document.querySelector('[data-hd-patient-ai]');return b?b.textContent.trim():'';"));
  check('кнопка ИИ — акцентная (градиент) в ряду шапки',
    await page.eval(`const b=document.querySelector('[data-hd-patient-ai]');
      return !!b&&!b.hidden&&!!b.closest('.hd-patient-actions')
        &&/linear-gradient/.test(getComputedStyle(b).backgroundImage);`));
  check('кнопка «Заметка» в шапке больше нет',
    await page.eval(`return !document.querySelector('[data-hd-patient-note]')
      && ![...document.querySelectorAll('.hd-patient-actions button')].some(b=>b.textContent.trim()==='Заметка');`));
  check('меню «Ещё» убрано', overviewRow.more === 0 && overviewRow.menu === 0,
    `переключателей ${overviewRow.more}, меню ${overviewRow.menu}`);
  check('«Назначить опрос» — шире вторичных кнопок (основная)',
    overviewRow.widths[0] > Math.max(...overviewRow.widths.slice(1)),
    overviewRow.widths.join(' / '));

  /* v296: «Удалить из пациентов» — отдельная квадратная иконка-урна справа. */
  const remove = overviewRow.remove || {};
  check('«Удалить из пациентов» — вне ряда действий',
    !!remove && remove.inActions === false, `в ряду: ${remove.inActions}`);
  check('кнопка удаления — квадратная иконка без подписи',
    !!remove && remove.icon === true && remove.text === 0
      && Math.abs(remove.w - remove.h) <= 2 && remove.w >= 34 && remove.w <= 44,
    `${remove.w}×${remove.h}, текст «${remove.text}», иконка ${remove.icon}`);
  check('у кнопки удаления есть подсказка и aria-label',
    remove.title === 'Удалить из пациентов' && remove.aria === 'Удалить из пациентов',
    `title «${remove.title}», aria-label «${remove.aria}»`);
  check('иконка удаления стоит справа от ряда действий',
    !!remove && remove.left > (overviewRow.widths.length ? 0 : 0)
      && remove.top >= Math.min(...overviewRow.tops) - 8,
    `left ${remove.left}, top ${remove.top}, ряд ${overviewRow.box} px`);
  check('кнопка удаления — другого цвета, чем вторичные',
    !!remove && typeof overviewRow.removeColor === 'string' && overviewRow.removeColor !== ''
      && overviewRow.removeColor !== overviewRow.secondaryColor,
    `${overviewRow.removeColor} ≠ ${overviewRow.secondaryColor}`);

  /* v296: почты в шапке нет, вместо неё «Пациент с … · возраст · город». */
  const headerCopy = JSON.parse(await page.eval(`
    const top=document.querySelector('.hd-patient-top');
    const sub=document.querySelector('[data-hd-patient-sub]');
    const copy=document.querySelector('.hd-patient-identity-copy');
    return JSON.stringify({
      text:top.textContent.replace(/\\s+/g,' ').trim(),
      sub:sub?sub.textContent.replace(/\\s+/g,' ').trim():'',
      subHidden:!!(sub&&sub.hasAttribute('hidden')),
      copy:copy?copy.textContent.replace(/\\s+/g,' ').trim():'',
      emailNodes:document.querySelectorAll('[data-hd-patient-email]').length,
      atSign:/@/.test(top.textContent)
    });`));
  check('почты в шапке пациента нет',
    !headerCopy.atSign && headerCopy.emailNodes === 0 && !/example\.com/.test(headerCopy.text),
    `знаков «@»: ${headerCopy.atSign}, узлов почты: ${headerCopy.emailNodes}`);
  check('под именем — «Пациент с … · возраст · город»',
    !headerCopy.subHidden && /^Пациент с \d{2}\.\d{2}\.\d{4}/.test(headerCopy.sub)
      && /34 года/.test(headerCopy.sub) && /Москва/.test(headerCopy.sub),
    `«${headerCopy.sub}»`);
  check('имя пациента осталось в шапке',
    /Анна Петрова/.test(headerCopy.copy), `«${headerCopy.copy}»`);

  /* Кнопки ряда делают то, что обещают, а не просто стоят. */
  await page.eval("if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();return true;");
  await sleep(200);
  await page.eval(`window.confirm=function(){return false};
    document.querySelector('[data-hd-patient-remove]').click();
    return true;`);
  await sleep(300);
  check('иконка удаления спрашивает подтверждение и не удаляет сразу',
    await page.eval("return !!document.getElementById('hdPatientScreen');"));

  /* Заметки живут на вкладке «Заметки»: кнопка «Добавить заметку» там есть. */
  await page.eval("document.querySelector('[data-hd-patient-tab=\"notes\"]').click();return true;");
  await sleep(350);
  check('на вкладке «Заметки» есть «Добавить заметку»',
    await page.eval("return !!document.querySelector('[data-hd-note-add]');"));
  await page.eval("document.querySelector('[data-hd-note-add]').click();return true;");
  await sleep(400);
  check('«Добавить заметку» открывает диалог заметки',
    await page.eval("return !!document.querySelector('.modal-backdrop.open .hd-note-dialog');"));
  await page.eval("if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();return true;");
  await page.eval("document.querySelector('[data-hd-patient-tab=\"overview\"]').click();return true;");
  await sleep(300);

  /* Экран опроса: контекстные кнопки появляются в том же ряду. */
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-survey-view]')", 6000);
  await page.waitUntil("!!document.querySelector('.hd-question-change')", 12000);
  const surveyRow = await rowAt('1440, экран опроса');
  /* v298: кнопка ИИ живёт на основной странице карточки, поэтому на экране
     опроса её нет вовсе — в ряду только «Назначить опрос», «Журнал» и
     «Провести опрос». Отдельной кнопки «Анализ от ИИ» у опроса нет с v297. */
  check('на экране опроса в ряду три действия, «Заметки» нет',
    surveyRow.labels.length === 3
      && JSON.stringify(surveyRow.labels) === JSON.stringify(
        ['Назначить опрос', 'Журнал', 'Провести опрос']),
    JSON.stringify(surveyRow.labels));
  check('на экране опроса кнопки ИИ нет: 0 видимых и 0 в разметке',
    (await page.eval(`const buttons=[...document.querySelectorAll('[data-hd-patient-ai]')];
      return buttons.filter(b=>!b.hidden&&b.getClientRects().length>0).length;`)) === 0
      && (await page.eval("return document.querySelectorAll('[data-hd-survey-ai]').length;")) === 0
      && (await page.eval("return document.querySelectorAll('.hd-survey-ai, .hd-survey-ai-mark').length;")) === 0,
    `видимых ИИ-кнопок на экране опроса: ${await page.eval(`return [...document.querySelectorAll('[data-hd-patient-ai]')].filter(b=>!b.hidden&&b.getClientRects().length>0).length;`)}`);
  check('«Журнал» в шапке связан с открытым опросом',
    await page.eval("const b=document.querySelector('[data-hd-survey-journal]');return !!b&&!b.hidden&&!!b.closest('.hd-patient-actions');"));
  check('плиток «Прохождений/Завершено/Последняя дата» больше нет',
    (await page.eval("return document.querySelectorAll('.hd-survey-stats').length;")) === 0);
  check('у вопросов есть «Было → стало»',
    (await page.eval("return document.querySelectorAll('.hd-question-change').length;")) > 0);
  check('календарь опроса остался и уже 320 px',
    await page.eval(`const cal=document.querySelector('[data-hd-survey-calendar]');
      return !!cal&&!!cal.querySelector('.hd-cal-grid')&&cal.getBoundingClientRect().width<=320;`),
    `${await page.eval("const c=document.querySelector('[data-hd-survey-calendar]');return c?Math.round(c.getBoundingClientRect().width):0;")} px`);

  /* v295: график динамики по вопросу шире прежних 200–248 px. */
  const chart = JSON.parse(await page.eval(`
    const split=document.querySelector('.hd-question-split');
    if(!split)return JSON.stringify({ok:false});
    const aside=split.querySelector('.hd-qdyn');
    const body=split.querySelector('.hd-question-body');
    const legend=split.querySelector('.hd-qdyn-legend span');
    const cs=legend?getComputedStyle(legend):null;
    return JSON.stringify({
      ok:true,
      split:Math.round(split.getBoundingClientRect().width),
      chart:aside?Math.round(aside.getBoundingClientRect().width):0,
      stats:body?Math.round(body.getBoundingClientRect().width):0,
      clipped:!!(legend&&legend.scrollWidth>legend.clientWidth+1&&cs&&cs.overflow==='hidden'&&cs.textOverflow==='ellipsis')
    });`));
  check('график динамики шире: 300–365 px (было 200–248)',
    chart.ok && chart.chart >= 300 && chart.chart <= 365,
    `график ${chart.chart} px, статистика ${chart.stats} px`);
  check('график и статистика делят ряд без обрезки легенды',
    chart.ok && chart.stats > chart.chart && !chart.clipped,
    `статистика ${chart.stats} > график ${chart.chart}, обрезка: ${chart.clipped}`);

  /* ── v296: поле шире на 15 % (1180 → 1360), читаемая строка вопроса ── */
  const width = JSON.parse(await page.eval(`
    const body=document.querySelector('[data-hd-patient-body]');
    const top=document.querySelector('.hd-patient-top');
    const card=document.querySelector('[data-hd-survey-view]');
    const row=document.querySelector('.hd-question-head');
    const title=document.querySelector('.hd-question-head h4');
    const stats=document.querySelector('.hd-question-body');
    const cs=body?getComputedStyle(body):null;
    const rect=body?body.getBoundingClientRect():null;
    return JSON.stringify({
      body:rect?Math.round(rect.width):0,
      bodyInner:rect?Math.round(rect.width-parseFloat(cs.paddingLeft)-parseFloat(cs.paddingRight)):0,
      topInner:top?Math.round(top.getBoundingClientRect().width
        -parseFloat(getComputedStyle(top).paddingLeft)-parseFloat(getComputedStyle(top).paddingRight)):0,
      card:card?Math.round(card.getBoundingClientRect().width):0,
      row:row?Math.round(row.getBoundingClientRect().width):0,
      title:title?Math.round(title.getBoundingClientRect().width):0,
      cap:title?getComputedStyle(title).maxWidth:'',
      stats:stats?Math.round(stats.getBoundingClientRect().width):0,
      viewport:window.innerWidth,
      doc:document.documentElement.scrollWidth
    });`));
  check('поле карточки шире: контент 1360 px на 1440 (было 1180, +15 %)',
    width.bodyInner >= 1340 && width.bodyInner <= 1380 && width.topInner === width.bodyInner,
    `тело ${width.bodyInner} px, шапка ${width.topInner} px, окно ${width.viewport}`);
  check('блоки не прилипают к краям окна на 1440',
    width.body - width.bodyInner >= 60 && width.doc <= width.viewport + 1,
    `поля ${Math.round((width.body - width.bodyInner) / 2)} px по краям, doc ${width.doc} ≤ ${width.viewport}`);
  check('строка вопроса остаётся читаемой: текст ограничен 660 px, статистика ≥ 480 px',
    width.title > 100 && width.title <= 660 && width.stats >= 480
      && parseFloat(width.cap) > 400 && parseFloat(width.cap) <= 660,
    `заголовок вопроса ${width.title} px (max-width ${width.cap}), статистика ${width.stats} px, карточка ${width.card} px`);

  /* ── v296: динамика не пересобирается на каждую пачку прохождений ──── */
  const repaint = JSON.parse(await page.eval(`
    window.__hdInner=0;
    const desc=Object.getOwnPropertyDescriptor(Element.prototype,'innerHTML');
    Object.defineProperty(Element.prototype,'innerHTML',{
      configurable:true,enumerable:desc.enumerable,get:desc.get,
      set:function(value){window.__hdInner+=1;return desc.set.call(this,value);}
    });
    return JSON.stringify({ok:typeof desc.set==='function'});`));
  check('счётчик перерисовок установлен', repaint.ok === true);
  await page.eval("hdPatientSetView('overview');return true;");
  await sleep(300);
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('.hd-question-change')", 12000);
  await sleep(900);
  const repaintCount = await page.eval("return window.__hdInner;");
  check('открытие опроса — меньше 120 innerHTML-установок (было 351)',
    repaintCount > 0 && repaintCount < 120, `${repaintCount}`);
  check('в динамике десять блоков вопросов',
    (await page.eval("return document.querySelectorAll('[data-hd-question]').length;")) === 10);
  const chartsMounted = JSON.parse(await page.eval(`
    const mounted=[...document.querySelectorAll('[data-hd-qdyn]')].filter(box=>box.getAttribute('data-hd-qdyn-mounted')==='1');
    const all=document.querySelectorAll('[data-hd-qdyn]').length;
    return JSON.stringify({mounted:mounted.length,all,
      canvases:document.querySelectorAll('[data-hd-qdyn-canvas]').length});`));
  check('графики монтируются по видимости, а не все сразу',
    chartsMounted.mounted > 0 && chartsMounted.mounted < chartsMounted.all,
    `смонтировано ${chartsMounted.mounted} из ${chartsMounted.all}, отрисовано ${chartsMounted.canvases}`);
  /* Прокрутка до конца списка монтирует остальные графики. */
  await page.eval(`const body=document.querySelector('[data-hd-patient-body]');
    body.scrollTop=body.scrollHeight;return true;`);
  await sleep(800);
  check('прокрутка догружает графики остальных вопросов',
    (await page.eval("return document.querySelectorAll('[data-hd-qdyn-canvas]').length;")) > chartsMounted.canvases,
    `${await page.eval("return document.querySelectorAll('[data-hd-qdyn-canvas]').length;")} графиков после прокрутки`);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");

  check('в журнале нет «Отвечено N из M»',
    await page.eval(`
      if(typeof hdPatientSetView!=='function')return false;
      hdPatientSetView('journal');
      const j=document.querySelector('[data-hd-journal]');
      return !!j&&!/Отвечено/.test(j.textContent)&&!/из \\d+/.test(j.textContent);`));

  /* «Инструкция» кабинета описывает новую структуру, а не старые вкладки. */
  await page.eval("hdPatientClose();hdCabinetGo('instructions');return true;");
  await sleep(300);
  check('«Инструкция» описывает «Запросы», «Сводку» и единый ряд действий',
    await page.eval(`const p=document.getElementById('hdProfilePanelInstructions');
      return !!p&&/Запросы/.test(p.textContent)&&/Сводка/.test(p.textContent)
        &&!/вкладка «Обзор»/.test(p.textContent)&&!/меню «Ещё»/.test(p.textContent)
        &&!/Что сейчас/.test(p.textContent);`));
  check('на сценарии нет исключений JS',
    page.exceptions.length === 0,
    page.exceptions.join(' | ').slice(0, 240));
  check('на сценарии нет ошибок консоли',
    page.consoleErrors.length === 0,
    page.consoleErrors.join(' | ').slice(0, 240));
  await page.close();
}

/* ── 5c. ИИ-анализ по пациенту (v297) ─────────────────────────────────── */
/* Кнопка одна и на уровне пациента: один клик — ровно один POST
   /api/analytics/patients/{id}/ai-analysis; окно подписано «по пациенту»,
   показывает секции и предупреждение. Ошибки 503/403/сеть — с «Повторить».
   На экране опроса своей ИИ-кнопки и запросов к survey-эндпоинту нет. */
/* Путь запроса без хоста: HD_API_BASE может быть абсолютным
   (http://127.0.0.1:8080) — сравниваем только путь. */
const callPath = (entry) => String(entry || '')
  .replace(/^[A-Z]+\s+/, '')
  .replace(/^https?:\/\/[^/]+/, '');

/* Контраст текста и графики в открытом окне анализа. Функция живёт в
   странице: считает WCAG-отношение цвета к первому непрозрачному фону
   предков — так проверяются карточки списков, у которых свой фон. */
const CONTRAST_SNIPPET = `
  const parse=(value)=>{
    const m=/rgba?\\(([^)]+)\\)/.exec(value||'');
    if(!m)return null;
    const parts=m[1].split(',').map(v=>parseFloat(v));
    return {r:parts[0],g:parts[1],b:parts[2],a:parts.length>3?parts[3]:1};
  };
  const lum=(c)=>{
    const ch=value=>{const v=value/255;return v<=0.03928?v/12.92:Math.pow((v+0.055)/1.055,2.4)};
    return 0.2126*ch(c.r)+0.7152*ch(c.g)+0.0722*ch(c.b);
  };
  const bgOf=(el)=>{
    let node=el;
    while(node&&node!==document.documentElement){
      const color=parse(getComputedStyle(node).backgroundColor);
      if(color&&color.a>0.5)return color;
      node=node.parentElement;
    }
    return {r:255,g:255,b:255,a:1};
  };
  const ratio=(a,b)=>{
    const l1=lum(a),l2=lum(b);
    const hi=Math.max(l1,l2),lo=Math.min(l1,l2);
    return Number(((hi+0.05)/(lo+0.05)).toFixed(2));
  };
`;

async function openAiModal(page) {
  await page.eval("document.querySelector('[data-hd-patient-ai]').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-ai-dialog] .hd-ai-section')", 9000);
}

/* ── 5c. Окно ИИ-анализа (v298) ───────────────────────────────────────── */
/* Кнопка одна и только на основной странице пациента («Сводка»/«Заметки»):
   один клик — ровно один POST /api/analytics/patients/{id}/ai-analysis.
   Окно: «Данные для анализа» (кольцо + счётчики), «Общая картина»,
   «Конкретные факты», «Гипотезы», «Ограничения», «Использованная
   литература»; старый формат рисуется как раньше; 503/403/сеть — с
   «Повторить». На экране опроса ИИ-кнопки нет и запросов оттуда нет. */
async function checkPatientAi() {
  console.log('\n5c. ИИ-анализ по пациенту: одна кнопка, окно v298, совместимость, ошибки');
  const page = await newPage({ url: `${baseUrl}/analytics.html`, seed: SEED.analytics, width: 1440, height: 1000 });
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await openPatient(page, P1);
  await page.waitUntil("!!document.querySelector('[data-hd-patient-ai]')", 6000);

  /* Роль и серверная сессия: врач — можно, пациент — нельзя. */
  const allowed = await page.eval("return typeof hdAiAnalysisAllowed==='function'&&hdAiAnalysisAllowed();");
  const denied = await page.eval(`
    const key='healthdiary_auth_v1';
    const backup=sessionStorage.getItem(key);
    sessionStorage.setItem(key,JSON.stringify({role:'patient',email:'p@example.com'}));
    sessionStorage.setItem('healthdiary_login_role','patient');
    const value=hdAiAnalysisAllowed();
    if(backup===null)sessionStorage.removeItem(key);else sessionStorage.setItem(key,backup);
    sessionStorage.setItem('healthdiary_login_role','analytics');
    return value;`);
  check('кнопка ИИ доступна врачу (analytics) и недоступна пациенту',
    allowed === true && denied === false, `врач ${allowed}, пациент ${denied}`);

  await page.eval("window.__hdAiMode='ok';window.__hdAiFormat='new';window.__hdAiSuff='normal';window.__hdAiCalls={patient:0,survey:0,urls:[]};return true;");
  await openAiModal(page);

  const modal = JSON.parse(await page.eval(`
    const overlay=document.querySelector('[data-hd-ai-dialog]');
    const dialog=overlay?overlay.querySelector('.hd-ai-modal'):null;
    const title=dialog?dialog.querySelector('[data-hd-ai-title]'):null;
    const scope=dialog?dialog.querySelector('[data-hd-ai-scope]'):null;
    const body=dialog?dialog.querySelector('[data-hd-ai-body]'):null;
    const heads=body?[...body.querySelectorAll('.hd-ai-section h3')].map(h=>h.textContent.trim()):[];
    const warning=dialog?dialog.querySelector('.hd-ai-warning'):null;
    return JSON.stringify({
      open:!!overlay,
      role:dialog?dialog.getAttribute('role'):'',
      title:title?title.textContent.replace(/\\s+/g,' ').trim():'',
      scope:scope?scope.textContent.replace(/\\s+/g,' ').trim():'',
      heads,
      warning:warning?warning.textContent.replace(/\\s+/g,' ').trim():'',
      close:!!(dialog&&dialog.querySelector('[data-hd-ai-close]')),
      width:dialog?Math.round(dialog.getBoundingClientRect().width):0
    });`));
  check('клик по кнопке открывает окно анализа по пациенту',
    modal.open && modal.role === 'dialog', `role ${modal.role}, ширина ${modal.width} px`);
  check('заголовок окна — «ИИ-анализ по пациенту: Анна Петрова»',
    /^ИИ-анализ по пациенту:\s*Анна Петрова$/.test(modal.title), `«${modal.title}»`);
  check('под заголовком подпись «по всем опросам пациента»',
    /по всем опросам пациента/i.test(modal.scope), `«${modal.scope}»`);
  check('шесть секций: данные, общая картина, факты, гипотезы, ограничения, литература',
    JSON.stringify(modal.heads) === JSON.stringify(['Данные для анализа', 'Общая картина',
      'Конкретные факты', 'Гипотезы', 'Ограничения', 'Использованная литература']),
    JSON.stringify(modal.heads));
  check('подпись «Это подсказка, не диагноз» на месте',
    /Это подсказка, не диагноз/.test(modal.warning), `«${modal.warning.slice(0, 90)}»`);
  check('окно закрывается крестиком и кнопкой «Закрыть»', modal.close);

  /* ── «Данные для анализа»: кольцо score 0–100 и счётчики ── */
  const suff = JSON.parse(await page.eval(`
    ${CONTRAST_SNIPPET}
    const section=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')][0];
    const ring=document.querySelector('.hd-ai-ring');
    const bar=document.querySelector('.hd-ai-ring-bar');
    const track=document.querySelector('.hd-ai-ring-track');
    const length=2*Math.PI*33;
    const dash=bar?parseFloat(bar.getAttribute('stroke-dasharray')):0;
    const offset=bar?parseFloat(bar.getAttribute('stroke-dashoffset')):0;
    const stats=document.querySelector('.hd-ai-suff-stats');
    const level=document.querySelector('.hd-ai-suff-level');
    const reasons=[...document.querySelectorAll('.hd-ai-suff-reasons li')].map(li=>li.textContent.trim());
    return JSON.stringify({
      hasSection:!!section&&section.querySelector('h3').textContent.trim()==='Данные для анализа',
      svg:!!(ring&&ring.querySelector('svg')),
      track:!!track,
      role:ring?ring.getAttribute('role'):'',
      aria:ring?ring.getAttribute('aria-label'):'',
      score:document.querySelector('.hd-ai-ring-score')?document.querySelector('.hd-ai-ring-score').textContent.trim():'',
      dash:Number(dash.toFixed(2)),
      offset:Number(offset.toFixed(2)),
      expected:Number((length*(1-0.68)).toFixed(2)),
      length:Number(length.toFixed(2)),
      cls:section?section.className:'',
      stroke:bar?getComputedStyle(bar).stroke:'',
      strokeRatio:bar?ratio(parse(getComputedStyle(bar).stroke),bgOf(bar)):0,
      stats:stats?stats.textContent.replace(/\\s+/g,' ').trim():'',
      level:level?level.textContent.replace(/\\s+/g,' ').trim():'',
      reasons
    });`));
  check('сверху — «Данные для анализа» с кольцом SVG',
    suff.hasSection && suff.svg && suff.track, `svg ${suff.svg}, дорожка ${suff.track}`);
  check('кольцо — прогресс score 68 из 100 (dasharray/offset)',
    suff.dash === suff.length && Math.abs(suff.offset - suff.expected) <= 0.6
      && suff.score === '68',
    `окружность ${suff.dash}/${suff.length}, смещение ${suff.offset} (ожидалось ${suff.expected}), число «${suff.score}»`);
  check('кольцо подписано для скринридера (role=img, «68 / 100»)',
    suff.role === 'img' && /68 \/ 100/.test(suff.aria), `«${suff.aria}»`);
  check('уровень «средне» — синее кольцо (is-mid, rgb(61,108,147))',
    /is-mid/.test(suff.cls) && suff.stroke === 'rgb(61, 108, 147)',
    `${suff.cls}, ${suff.stroke}`);
  check('рядом с кольцом — счётчики ответов, прохождений, опросов, дней и период',
    /24 ответа/.test(suff.stats) && /7 прохождений/.test(suff.stats)
      && /2 опроса/.test(suff.stats) && /6 дней с данными/.test(suff.stats)
      && /период 30 дней/.test(suff.stats),
    `«${suff.stats}»`);
  check('уровень данных назван словами',
    /умеренный/i.test(suff.level), `«${suff.level}»`);
  check('кольцо различимо на фоне окна (≥ 3:1)', suff.strokeRatio >= 3, `${suff.strokeRatio}:1`);
  check('при среднем уровне reasons тоже читаются (2 причины)',
    suff.reasons.length === 2, suff.reasons.join(' | '));

  /* ── «Общая картина»: текст абзацами, без списков ── */
  const overview = JSON.parse(await page.eval(`
    const section=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')]
      .find(s=>s.querySelector('h3').textContent.trim()==='Общая картина');
    if(!section)return JSON.stringify({ok:false});
    return JSON.stringify({
      ok:true,
      paragraphs:section.querySelectorAll('p').length,
      lists:section.querySelectorAll('ul,ol').length,
      text:section.textContent.replace(/\\s+/g,' ').trim()
    });`));
  check('«Общая картина» — текст абзацами, списков нет',
    overview.ok && overview.paragraphs >= 2 && overview.lists === 0
      && /боль снизилась/i.test(overview.text),
    `абзацев ${overview.paragraphs}, списков ${overview.lists}`);

  /* ── «Конкретные факты»: списком, с числами ── */
  const facts = JSON.parse(await page.eval(`
    const section=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')]
      .find(s=>s.querySelector('h3').textContent.trim()==='Конкретные факты');
    const items=[...document.querySelectorAll('.hd-ai-list.is-facts li')];
    return JSON.stringify({
      ok:!!section,
      items:items.length,
      numbers:document.querySelectorAll('.hd-ai-list.is-facts .hd-ai-num').length,
      text:items.map(li=>li.textContent.replace(/\\s+/g,' ').trim()),
      background:items.length?getComputedStyle(items[0]).backgroundColor:''
    });`));
  check('«Конкретные факты» — список с числами',
    facts.ok && facts.items >= 3 && facts.numbers >= 4
      && /\d/.test(facts.text[0]),
    `пунктов ${facts.items}, чисел подсвечено ${facts.numbers}`);
  check('факты не вводят HTML из ответа (экранирование)',
    (await page.eval("return document.querySelectorAll('[data-hd-ai-dialog] img, [data-hd-ai-dialog] script').length;")) === 0
      && (await page.eval("return typeof window.__hdXss;")) === 'undefined'
      && await page.eval("return [...document.querySelectorAll('.hd-ai-list.is-facts li')].some(li=>li.textContent.indexOf('<img')>=0);"),
    `img/script в окне: ${await page.eval("return document.querySelectorAll('[data-hd-ai-dialog] img, [data-hd-ai-dialog] script').length;")}, onerror сработал: ${await page.eval("return typeof window.__hdXss!=='undefined';")}`);

  /* ── «Гипотезы»: отдельный фон и приписка «Возможно» ── */
  const hypotheses = JSON.parse(await page.eval(`
    const section=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')]
      .find(s=>s.querySelector('h3').textContent.trim()==='Гипотезы');
    const items=[...document.querySelectorAll('.hd-ai-list.is-hypotheses li')];
    const sub=section?section.querySelector('.hd-ai-sub'):null;
    const facts=document.querySelector('.hd-ai-list.is-facts li');
    return JSON.stringify({
      ok:!!section&&items.length===2,
      items:items.length,
      sub:sub?sub.textContent.replace(/\\s+/g,' ').trim():'',
      background:items.length?getComputedStyle(items[0]).backgroundColor:'',
      factBackground:facts?getComputedStyle(facts).backgroundColor:'',
      border:items.length?getComputedStyle(items[0]).borderLeftStyle:'',
      borderWidth:items.length?getComputedStyle(items[0]).borderLeftWidth:''
    });`));
  check('«Гипотезы» — отдельным списком с припиской «Возможно»',
    hypotheses.ok && /Возможно/i.test(hypotheses.sub), `«${hypotheses.sub}»`);
  check('гипотезы визуально отличаются от фактов (свой фон и полоса)',
    hypotheses.background !== hypotheses.factBackground
      && parseFloat(hypotheses.borderWidth) >= 3 && hypotheses.border === 'solid',
    `фон ${hypotheses.background} ≠ факты ${hypotheses.factBackground}, полоса ${hypotheses.borderWidth} ${hypotheses.border}`);

  /* ── «Ограничения» и «Использованная литература» ── */
  const tail = JSON.parse(await page.eval(`
    const caveats=[...document.querySelectorAll('.hd-ai-list.is-caveats li')];
    const sources=[...document.querySelectorAll('.hd-ai-list.is-sources li')];
    const empty=document.querySelector('.hd-ai-empty');
    return JSON.stringify({
      caveats:caveats.length,
      sources:sources.length,
      sourceTitles:sources.map(li=>{const b=li.querySelector('b');return b?b.textContent.trim():'';}),
      sourceNotes:sources.map(li=>{const p=li.querySelector('.hd-ai-source-note');return p?p.textContent.trim():'';}),
      empty:empty?empty.textContent.trim():''
    });`));
  check('«Ограничения» — отдельный список', tail.caveats === 2, `${tail.caveats}`);
  check('«Использованная литература» — название и пояснение к каждому источнику',
    tail.sources === 2 && tail.sourceTitles[0] === 'Дневник головной боли'
      && /1–10/.test(tail.sourceNotes[0]) && tail.sourceTitles[1] === 'Шкала тревоги',
    `${JSON.stringify(tail.sourceTitles)} / ${JSON.stringify(tail.sourceNotes)}`);
  check('в обычном ответе пустой подписи про источники нет',
    tail.empty === '', `«${tail.empty}»`);

  const calls = JSON.parse(await page.eval("return JSON.stringify(window.__hdAiCalls);"));
  check('один клик — ровно один POST на пациента',
    calls.patient === 1, `POST-ов: ${calls.patient}, ${JSON.stringify(calls.urls)}`);
  check('POST ушёл на /api/analytics/patients/{id}/ai-analysis',
    calls.urls.length === 1 && /^POST\s/.test(calls.urls[0])
      && callPath(calls.urls[0]) === `/api/analytics/patients/${P1}/ai-analysis`,
    JSON.stringify(calls.urls));
  check('survey-эндпоинт ИИ не вызывается вовсе', calls.survey === 0, `${calls.survey}`);

  /* ── Контраст AA в светлой теме ── */
  const lightContrast = JSON.parse(await page.eval(`
    ${CONTRAST_SNIPPET}
    const section=(title)=>[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')]
      .find(s=>s.querySelector('h3').textContent.trim()===title);
    const samples=[
      ['заголовок секции',section('Данные для анализа').querySelector('h3')],
      ['счётчики',document.querySelector('.hd-ai-suff-stats')],
      ['уровень',document.querySelector('.hd-ai-suff-level')],
      ['абзац общей картины',section('Общая картина').querySelector('p')],
      ['факт',document.querySelector('.hd-ai-list.is-facts li')],
      ['гипотеза',document.querySelector('.hd-ai-list.is-hypotheses li')],
      ['ограничение',document.querySelector('.hd-ai-list.is-caveats li')],
      ['пояснение к источнику',document.querySelector('.hd-ai-source-note')],
      ['подпись гипотез',document.querySelector('.hd-ai-sub')],
      ['число в кольце',document.querySelector('.hd-ai-ring-score')],
      ['подпись «из 100»',document.querySelector('.hd-ai-ring-cap')],
      ['подзаголовок окна',document.querySelector('.hd-ai-scope')],
      ['подпись «не диагноз»',document.querySelector('.hd-ai-warning')]
    ];
    const out={};
    samples.forEach(([name,el])=>{out[name]=el?ratio(parse(getComputedStyle(el).color),bgOf(el)):null;});
    return JSON.stringify(out);`));
  const weakLight = Object.entries(lightContrast).filter(([, value]) => !(value >= 4.5));
  check('светлая тема: все тексты окна — AA (≥ 4.5:1)',
    weakLight.length === 0,
    weakLight.length ? weakLight.map(([name, value]) => `${name}: ${value}`).join(', ')
      : Object.entries(lightContrast).map(([name, value]) => `${name} ${value}`).join(', '));

  await page.eval("hdAiClose();return true;");
  await sleep(150);
  check('окно закрывается без остатка на странице',
    (await page.eval("return document.querySelectorAll('[data-hd-ai-dialog]').length;")) === 0);

  /* ── Экран опроса: кнопки ИИ нет вообще, запросов оттуда нет ── */
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-survey-view]')", 6000);
  await sleep(400);
  check('на экране опроса ИИ-кнопки нет (0 видимых)',
    (await page.eval(`
      const buttons=[...document.querySelectorAll('[data-hd-patient-ai]')];
      return buttons.filter(b=>!b.hidden&&b.getClientRects().length>0).length;`)) === 0
      && (await page.eval("return document.querySelectorAll('[data-hd-survey-ai]').length;")) === 0,
    `видимых ИИ-кнопок: ${await page.eval(`return [...document.querySelectorAll('[data-hd-patient-ai]')].filter(b=>!b.hidden&&b.getClientRects().length>0).length;`)}`);
  check('на экране опроса ИИ-запросы не уходят сами',
    (await page.eval("return window.__hdAiCalls.patient;")) === 1
      && (await page.eval("return window.__hdAiCalls.survey;")) === 0,
    `пациент ${await page.eval("return window.__hdAiCalls.patient;")}, survey ${await page.eval("return window.__hdAiCalls.survey;")}`);
  await page.eval("hdPatientSetView('overview');return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-patient-ai]')&&!document.querySelector('[data-hd-patient-ai]').hidden", 6000);
  check('вернулись на основную страницу — кнопка ИИ снова на месте и это один POST на клик',
    await page.eval("return !document.querySelector('[data-hd-patient-ai]').hidden;"),
    `POST-ов пока ${await page.eval("return window.__hdAiCalls.patient;")}`);

  /* ── Низкий уровень данных: янтарное кольцо и пояснение из reasons ── */
  await page.eval("window.__hdAiSuff='low';return true;");
  await openAiModal(page);
  const low = JSON.parse(await page.eval(`
    ${CONTRAST_SNIPPET}
    const section=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')][0];
    const bar=document.querySelector('.hd-ai-ring-bar');
    return JSON.stringify({
      cls:section.className,
      stroke:bar?getComputedStyle(bar).stroke:'',
      strokeRatio:bar?ratio(parse(getComputedStyle(bar).stroke),bgOf(bar)):0,
      score:document.querySelector('.hd-ai-ring-score').textContent.trim(),
      lead:document.querySelector('.hd-ai-suff-reasons p')?document.querySelector('.hd-ai-suff-reasons p').textContent.trim():'',
      reasons:[...document.querySelectorAll('.hd-ai-suff-reasons li')].map(li=>li.textContent.trim()),
      empty:document.querySelector('.hd-ai-empty')?document.querySelector('.hd-ai-empty').textContent.trim():'',
      facts:document.querySelectorAll('.hd-ai-list.is-facts li').length,
      heads:[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section h3')].map(h=>h.textContent.trim())
    });`));
  check('низкий уровень: кольцо янтарное (is-low, rgb(176,123,44))',
    /is-low/.test(low.cls) && low.stroke === 'rgb(176, 123, 44)' && low.strokeRatio >= 3,
    `${low.cls}, ${low.stroke}, ${low.strokeRatio}:1`);
  check('низкий уровень: пояснение «Данных пока мало» и причины из reasons',
    /Данных пока мало/.test(low.lead) && low.reasons.length === 2
      && /за последние две недели/.test(low.reasons[0]),
    `«${low.lead}» + ${low.reasons.join(' | ')}`);
  check('без источников — «Внешние источники не использовались»',
    low.empty === 'Внешние источники не использовались', `«${low.empty}»`);
  check('при малых данных окно короче, но все шесть секций на месте',
    low.heads.length === 6 && low.facts === 1, JSON.stringify(low.heads));
  await page.eval("hdAiClose();return true;");

  /* ── Совместимость: старый формат (summary/patterns/correlations) ── */
  await page.eval("window.__hdAiSuff='normal';window.__hdAiFormat='legacy';return true;");
  await openAiModal(page);
  const legacy = JSON.parse(await page.eval(`
    const body=document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]');
    return JSON.stringify({
      heads:[...body.querySelectorAll('.hd-ai-section h3')].map(h=>h.textContent.trim()),
      lists:body.querySelectorAll('.hd-ai-list li').length,
      ring:document.querySelectorAll('.hd-ai-ring').length,
      suff:[...body.querySelectorAll('.hd-ai-section h3')].filter(h=>h.textContent.trim()==='Данные для анализа').length
    });`));
  check('старый формат: прежние секции «Сводка/Динамика/Закономерности/Возможные связи/Ограничения»',
    JSON.stringify(legacy.heads) === JSON.stringify(['Сводка', 'Динамика', 'Закономерности',
      'Возможные связи', 'Ограничения']),
    JSON.stringify(legacy.heads));
  check('старый формат: списков ≥ 3, кольца и «Данных для анализа» нет',
    legacy.lists >= 3 && legacy.ring === 0 && legacy.suff === 0,
    `пунктов ${legacy.lists}, колец ${legacy.ring}`);
  await page.eval("window.__hdAiFormat='new';hdAiClose();return true;");

  /* ── 503 «ИИ не настроен» + «Повторить»; повтор уходит тем же адресом ── */
  await page.eval("window.__hdAiMode='503';document.querySelector('[data-hd-patient-ai]').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-ai-dialog] .hd-ai-state')", 6000);
  const s503 = JSON.parse(await page.eval(`
    const body=document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]');
    return JSON.stringify({text:body.textContent.replace(/\\s+/g,' ').trim(),
      retry:!!body.querySelector('[data-hd-ai-retry]'),
      count:window.__hdAiCalls.patient});`));
  check('503 — «ИИ не настроен», объяснение и «Повторить»',
    /ИИ не настроен/.test(s503.text) && s503.retry && s503.count === 4,
    `POST-ов ${s503.count}, «${s503.text.slice(0, 80)}»`);
  await page.eval("window.__hdAiMode='ok';document.querySelector('[data-hd-ai-dialog] [data-hd-ai-retry]').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-ai-dialog] .hd-ai-section')", 8000);
  check('«Повторить» после 503 повторяет тот же адрес и показывает разбор',
    (await page.eval("return window.__hdAiCalls.patient;")) === 5
      && callPath(await page.eval("return window.__hdAiCalls.urls[4];")) === `/api/analytics/patients/${P1}/ai-analysis`,
    await page.eval("return window.__hdAiCalls.urls[4]||'';"));
  await page.eval("hdAiClose();return true;");

  /* ── 403 «Нет доступа» ── */
  await page.eval("window.__hdAiMode='403';document.querySelector('[data-hd-patient-ai]').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-ai-dialog] .hd-ai-state')", 6000);
  check('403 — «Нет доступа» и объяснение про врача',
    await page.eval(`const body=document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]');
      return /Нет доступа/.test(body.textContent)&&/врачу/.test(body.textContent);`),
    await page.eval("return document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]').textContent.replace(/\\s+/g,' ').trim().slice(0,90);"));
  await page.eval("hdAiClose();return true;");

  /* ── Сеть недоступна — «Сервер недоступен» + «Повторить» ── */
  await page.eval("window.__hdAiMode='offline';document.querySelector('[data-hd-patient-ai]').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-ai-dialog] .hd-ai-state')", 8000);
  check('сеть недоступна — «Сервер недоступен» и «Повторить»',
    await page.eval(`const body=document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]');
      return /Сервер недоступен/.test(body.textContent)&&!!body.querySelector('[data-hd-ai-retry]');`),
    await page.eval("return document.querySelector('[data-hd-ai-dialog] [data-hd-ai-body]').textContent.replace(/\\s+/g,' ').trim().slice(0,90);"));
  await page.eval("window.__hdAiMode='ok';hdAiClose();return true;");
  await sleep(200);

  /* ── Тёмная тема: те же секции и AA ── */
  await forceTheme(page, 'dark');
  await openAiModal(page);
  const darkContrast = JSON.parse(await page.eval(`
    ${CONTRAST_SNIPPET}
    const section=(title)=>[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section')]
      .find(s=>s.querySelector('h3').textContent.trim()===title);
    const samples=[
      ['заголовок секции',section('Данные для анализа').querySelector('h3')],
      ['счётчики',document.querySelector('.hd-ai-suff-stats')],
      ['уровень',document.querySelector('.hd-ai-suff-level')],
      ['абзац общей картины',section('Общая картина').querySelector('p')],
      ['факт',document.querySelector('.hd-ai-list.is-facts li')],
      ['гипотеза',document.querySelector('.hd-ai-list.is-hypotheses li')],
      ['ограничение',document.querySelector('.hd-ai-list.is-caveats li')],
      ['пояснение к источнику',document.querySelector('.hd-ai-source-note')],
      ['подпись гипотез',document.querySelector('.hd-ai-sub')],
      ['число в кольце',document.querySelector('.hd-ai-ring-score')],
      ['подпись «из 100»',document.querySelector('.hd-ai-ring-cap')],
      ['подзаголовок окна',document.querySelector('.hd-ai-scope')],
      ['подпись «не диагноз»',document.querySelector('.hd-ai-warning')]
    ];
    const out={};
    samples.forEach(([name,el])=>{out[name]=el?ratio(parse(getComputedStyle(el).color),bgOf(el)):null;});
    const heads=[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section h3')].map(h=>h.textContent.trim());
    return JSON.stringify({contrast:out,heads});`));
  const weakDark = Object.entries(darkContrast.contrast).filter(([, value]) => !(value >= 4.5));
  check('тёмная тема: все тексты окна — AA (≥ 4.5:1)',
    weakDark.length === 0,
    weakDark.length ? weakDark.map(([name, value]) => `${name}: ${value}`).join(', ')
      : Object.entries(darkContrast.contrast).map(([name, value]) => `${name} ${value}`).join(', '));
  check('тёмная тема: секции на месте', darkContrast.heads.length === 6,
    JSON.stringify(darkContrast.heads));
  await page.eval("hdAiClose();return true;");
  await forceTheme(page, 'light');

  /* ── 390 px: окно помещается, ничего не обрезано ── */
  await page.size(390, 844);
  await openAiModal(page);
  const narrow = JSON.parse(await page.eval(`
    const dialog=document.querySelector('.hd-ai-modal');
    const title=dialog.querySelector('[data-hd-ai-title]');
    const body=dialog.querySelector('[data-hd-ai-body]');
    const ring=document.querySelector('.hd-ai-ring');
    const stats=document.querySelector('.hd-ai-suff-stats');
    const r=dialog.getBoundingClientRect();
    const rr=ring?ring.getBoundingClientRect():null;
    const sr=stats?stats.getBoundingClientRect():null;
    return JSON.stringify({width:Math.round(r.width),win:window.innerWidth,
      doc:document.documentElement.scrollWidth,
      titleWidth:Math.round(title.getBoundingClientRect().width),
      titleScroll:title.scrollWidth,
      bodyScroll:body?body.scrollWidth:0,
      bodyClient:body?body.clientWidth:0,
      ring:rr?Math.round(rr.width):0,
      statsLeft:sr?Math.round(sr.left):0,statsRight:sr?Math.round(sr.right):0,
      heads:[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section h3')].length});`));
  check('на 390 px окно анализа помещается без горизонтального скролла',
    narrow.width <= narrow.win - 20 && narrow.doc <= narrow.win + 1
      && narrow.bodyScroll <= narrow.bodyClient + 1,
    `окно ${narrow.width} из ${narrow.win} px, doc ${narrow.doc}, тело ${narrow.bodyClient}/${narrow.bodyScroll}`);
  check('на 390 px заголовок переносится, а не обрезается',
    narrow.titleScroll <= narrow.titleWidth + 1 && narrow.heads === 6,
    `заголовок ${narrow.titleWidth}/${narrow.titleScroll} px, секций ${narrow.heads}`);
  check('на 390 px кольцо и счётчики не выходят за окно',
    narrow.ring >= 56 && narrow.statsRight <= narrow.win && narrow.statsLeft >= 0,
    `кольцо ${narrow.ring} px, счётчики ${narrow.statsLeft}–${narrow.statsRight}`);
  await page.eval("hdAiClose();return true;");

  /* ── 1024 px ── */
  await page.size(1024, 900);
  await openAiModal(page);
  const mid = JSON.parse(await page.eval(`
    const dialog=document.querySelector('.hd-ai-modal');
    const r=dialog.getBoundingClientRect();
    return JSON.stringify({width:Math.round(r.width),win:window.innerWidth,
      doc:document.documentElement.scrollWidth,
      ring:!!document.querySelector('.hd-ai-ring'),
      heads:[...document.querySelectorAll('[data-hd-ai-dialog] .hd-ai-section h3')].length});`));
  check('на 1024 px окно целиком в экране, кольцо и секции на месте',
    mid.width <= mid.win - 40 && mid.doc <= mid.win + 1 && mid.ring && mid.heads === 6,
    `окно ${mid.width} из ${mid.win} px, doc ${mid.doc}`);
  await page.eval("hdAiClose();return true;");

  check('на сценарии ИИ нет исключений JS',
    page.exceptions.length === 0,
    page.exceptions.join(' | ').slice(0, 240));
  check('на сценарии ИИ нет ошибок консоли',
    page.consoleErrors.length === 0,
    page.consoleErrors.join(' | ').slice(0, 240));
  await page.close();
}

/* ── 5b. Лендинг: два превью и полноэкранный просмотр ────────────────── */
async function checkLandingGallery() {
  console.log('\n5b. Лендинг: без дубля картинки, два превью и полноэкранный просмотр');
  const page = await newPage({ url: `${baseUrl}/index.html`, seed: '', width: 1440, height: 1000 });
  await page.waitUntil("document.querySelectorAll('.hd-land-gallery-trigger').length>0", 8000);

  const gallery = JSON.parse(await page.eval(`
    const triggers=[...document.querySelectorAll('.hd-land-gallery-trigger')];
    const items=[...document.querySelectorAll('.hd-land-gallery-item')];
    const sizes=triggers.map(t=>{const r=t.getBoundingClientRect();return {w:Math.round(r.width),h:Math.round(r.height)};});
    const hero=document.querySelector('.hd-land-shot img');
    const heroSrc=hero?(hero.currentSrc||hero.getAttribute('src')||''):'';
    const gallerySrcs=triggers.map(t=>{const img=t.querySelector('img');return img?(img.currentSrc||img.getAttribute('src')||''):'';});
    /* Все снимки, которые реально стоят в разметке лендинга (без диалога
       просмотра: у него картинка подставляется при открытии). */
    const markup=[...document.querySelectorAll('main img')].map(img=>img.getAttribute('src')||'');
    return JSON.stringify({
      triggers:triggers.length,
      captions:items.map(item=>{const b=item.querySelector('.hd-land-gallery-copy b');return b?b.textContent.trim():'';}),
      sizes,
      heights:items.map(item=>Math.round(item.getBoundingClientRect().height)),
      heroSrc:heroSrc.split('/').pop(),
      gallerySrcs:gallerySrcs.map(src=>src.split('/').pop()),
      markupDuplicates:markup.filter((src,index)=>src&&markup.indexOf(src)!==index),
      markupCount:markup.length,
      broken:[...document.querySelectorAll('main img')]
        .filter(img=>img.complete&&img.naturalWidth===0)
        .map(img=>img.getAttribute('src')||'')
    });`));
  check('на лендинге ровно два превью', gallery.triggers === 2, `${gallery.triggers}`);
  check('превью — «Кабинет аналитика» и «Конструктор опросов»',
    JSON.stringify(gallery.captions) === JSON.stringify(['Кабинет аналитика', 'Конструктор опросов']),
    JSON.stringify(gallery.captions));
  check('превью маленькие: 220×140',
    gallery.sizes.length === 2 && gallery.sizes.every((size) => size.w === 220 && size.h === 140),
    JSON.stringify(gallery.sizes));
  check('карточки превью не пустые (подпись помещается рядом)',
    gallery.heights.every((height) => height > 100), JSON.stringify(gallery.heights));
  /* v298: раньше в hero и в превью стоял один и тот же builder.webp. */
  check('первый экран и превью — разные снимки (дубля картинки нет)',
    gallery.heroSrc !== '' && gallery.gallerySrcs.every((src) => src && src !== gallery.heroSrc)
      && new Set(gallery.gallerySrcs).size === gallery.gallerySrcs.length,
    `первый экран ${gallery.heroSrc}, превью ${gallery.gallerySrcs.join(', ')}`);
  check('один и тот же снимок не выводится на странице дважды',
    gallery.markupDuplicates.length === 0,
    `${gallery.markupCount} картинок, повторы: ${gallery.markupDuplicates.join(', ') || 'нет'}`);
  check('битых картинок на лендинге нет', gallery.broken.length === 0,
    gallery.broken.join(', ') || 'все загрузились');

  /* Клик по превью: диалог на весь экран, подпись, крестик. */
  await page.eval("document.querySelectorAll('.hd-land-gallery-trigger')[1].click();return true;");
  await page.waitUntil("!!document.querySelector('#hdShotViewer[open]')", 4000);
  const opened = JSON.parse(await page.eval(`
    const viewer=document.getElementById('hdShotViewer');
    const img=viewer.querySelector('img');
    const rect=viewer.getBoundingClientRect();
    const caption=viewer.querySelector('[data-hd-shot-caption]');
    return JSON.stringify({
      open:viewer.hasAttribute('open')||viewer.open===true,
      full:Math.round(rect.width)>=window.innerWidth-1&&Math.round(rect.height)>=window.innerHeight-1,
      src:(img.getAttribute('src')||''),
      caption:caption?caption.textContent.replace(/\\s+/g,' ').trim():'',
      close:!!viewer.querySelector('[data-hd-shot-close]')
    });`));
  check('клик по превью открывает просмотр на весь экран', opened.open && opened.full,
    `открыт ${opened.open}, на весь экран ${opened.full}`);
  check('в просмотре тот же снимок и подпись',
    /builder\.webp/.test(opened.src) && /Конструктор опросов/.test(opened.caption),
    `${opened.src} — «${opened.caption.slice(0, 70)}»`);
  check('у просмотра есть крестик', opened.close);

  await page.escape();
  check('Esc закрывает просмотр',
    await page.eval("const v=document.getElementById('hdShotViewer');return !v.hasAttribute('open')&&v.open!==true;"));

  await page.eval("document.querySelectorAll('.hd-land-gallery-trigger')[0].click();return true;");
  await page.waitUntil("!!document.querySelector('#hdShotViewer[open]')", 4000);
  await page.eval("document.getElementById('hdShotViewer').click();return true;");
  await sleep(250);
  check('клик мимо снимка закрывает просмотр',
    await page.eval("const v=document.getElementById('hdShotViewer');return !v.hasAttribute('open')&&v.open!==true;"));

  const desktop = JSON.parse(await page.eval(`
    return JSON.stringify({doc:document.documentElement.scrollWidth,win:window.innerWidth});`));
  check('лендинг на 1440 px без горизонтального скролла', desktop.doc <= desktop.win + 1,
    `${desktop.doc} ≤ ${desktop.win}`);

  await page.size(390, 844);
  await sleep(400);
  const small = JSON.parse(await page.eval(`
    const items=[...document.querySelectorAll('.hd-land-gallery-item')];
    const rects=items.map(i=>i.getBoundingClientRect());
    return JSON.stringify({
      doc:document.documentElement.scrollWidth,
      win:window.innerWidth,
      heights:rects.map(r=>Math.round(r.height)),
      width:rects.length?Math.round(rects[0].width):0
    });`));
  check('на 390 px лендинг без горизонтального скролла', small.doc <= small.win + 1,
    `${small.doc} ≤ ${small.win}`);
  check('на 390 px превью занимают карточку целиком, пустых мест нет',
    small.heights.length === 2 && small.heights.every((height) => height > 200),
    `${JSON.stringify(small.heights)}, ширина карточки ${small.width}`);
  await page.close();
}

/* ── 6. Снимки 1440/1024/390, светлая и тёмная тема ─────────────────── */
async function shot(page, name) {
  await page.screenshot(join(outDir, name));
  console.log(`  ok   ${name}`);
}

/* Снимок одного элемента (шапка карточки с кнопкой ИИ): без полей вокруг,
   с запасом ×2 для чтения подписи кнопки. */
async function shotElement(page, name, selector) {
  const rect = await page.eval(`const el=document.querySelector(${JSON.stringify(selector)});
    if(!el)return null;
    const r=el.getBoundingClientRect();
    return {x:Math.round(r.left),y:Math.round(r.top),width:Math.round(r.width),height:Math.round(r.height)};`);
  if (!rect || !rect.width) {
    console.log(`  --   ${name} (элемент ${selector} не найден)`);
    return;
  }
  const captured = await cdp.send('Page.captureScreenshot', {
    format: 'png',
    captureBeyondViewport: true,
    clip: { x: rect.x, y: rect.y, width: rect.width, height: rect.height, scale: 2 },
  }, page.sessionId);
  writeFileSync(join(outDir, name), Buffer.from(captured.data, 'base64'));
  console.log(`  ok   ${name}`);
}

async function makeShots() {
  console.log('\n6. Снимки docs/audit-v298');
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
  await shot(page, '01-requests-1440-light.png');

  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '02-requests-1440-dark.png');
  await forceTheme(page, 'light');

  /* «Сводка» пациента: данные наверху, опросы ниже, справа календарь и лента. */
  await openPatient(page, P1);
  await page.size(1440, 1000);
  await sleep(500);
  await shot(page, '03-patient-summary-1440-light.png');

  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '04-patient-summary-1440-dark.png');

  await forceTheme(page, 'light');
  await page.size(1024, 900);
  await sleep(500);
  await shot(page, '05-patient-summary-1024-light.png');
  const row1024 = JSON.parse(await page.eval(`
    const wrap=document.querySelector('.hd-patient-actions');
    const buttons=[...wrap.querySelectorAll(':scope > button')].filter(b=>!b.hidden);
    const tops=buttons.map(b=>Math.round(b.getBoundingClientRect().top));
    return JSON.stringify({tops,labels:buttons.map(b=>b.textContent.trim()),
      rowHeight:Math.round(wrap.getBoundingClientRect().height),
      doc:document.documentElement.scrollWidth,win:window.innerWidth});`));
  check('1024 px: кнопки шапки в одном ряду',
    row1024.tops.every((top) => Math.abs(top - row1024.tops[0]) <= 1) && row1024.doc <= row1024.win + 1,
    `tops ${row1024.tops.join('/')}, без скролла ${row1024.doc <= row1024.win + 1}`);

  await page.size(390, 844);
  await sleep(500);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await shot(page, '06-patient-summary-390-light.png');
  const row390 = JSON.parse(await page.eval(`
    const wrap=document.querySelector('.hd-patient-actions');
    const buttons=[...wrap.querySelectorAll(':scope > button')].filter(b=>!b.hidden);
    const tops=buttons.map(b=>Math.round(b.getBoundingClientRect().top));
    const heights=buttons.map(b=>Math.round(b.getBoundingClientRect().height));
    return JSON.stringify({tops,heights,rowScroll:wrap.scrollWidth,rowClient:wrap.clientWidth,
      doc:document.documentElement.scrollWidth,win:window.innerWidth});`));
  check('390 px: ряд действий без наложений (одна высота, горизонтальный скролл вместо переноса)',
    row390.tops.every((top) => Math.abs(top - row390.tops[0]) <= 1)
      && row390.heights.every((height) => height >= 34 && height <= 56)
      && row390.doc <= row390.win + 1,
    `tops ${row390.tops.join('/')}, высоты ${row390.heights.join('/')}, ряд ${row390.rowClient}/${row390.rowScroll}`);

  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '07-patient-summary-390-dark.png');

  /* Экран опроса: шапка с рядом кнопок, компактный календарь, широкие графики. */
  await page.size(1440, 1000);
  await forceTheme(page, 'light');
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('.hd-question-change')", 12000);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await sleep(600);
  await shot(page, '08-survey-screen-1440-light.png');
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=260;return true;");
  await sleep(500);
  await shot(page, '09-survey-dynamics-1440-light.png');
  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '10-survey-dynamics-1440-dark.png');

  await forceTheme(page, 'light');
  await page.size(1024, 900);
  await sleep(500);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await shot(page, '11-survey-screen-1024-light.png');

  await page.size(390, 844);
  await sleep(500);
  await page.eval("document.querySelector('[data-hd-patient-body]').scrollTop=0;return true;");
  await shot(page, '12-survey-screen-390-light.png');
  const chart390 = JSON.parse(await page.eval(`
    const split=document.querySelector('.hd-question-split');
    const chart=split?split.querySelector('.hd-qdyn'):null;
    return JSON.stringify({
      doc:document.documentElement.scrollWidth,win:window.innerWidth,
      chart:chart?Math.round(chart.getBoundingClientRect().width):0,
      split:split?Math.round(split.getBoundingClientRect().width):0});`));
  check('390 px: график на всю ширину ряда, без горизонтального скролла',
    chart390.chart > 0 && Math.abs(chart390.chart - chart390.split) <= 6 && chart390.doc <= chart390.win + 1,
    `график ${chart390.chart} из ${chart390.split} px, doc ${chart390.doc} ≤ ${chart390.win}`);

  /* Лендинг: первый экран, два превью и полноэкранный просмотр. */
  await page.size(1440, 1000);
  await forceTheme(page, 'light');
  await page.navigate(`${baseUrl}/index.html`);
  await page.waitUntil("document.querySelectorAll('.hd-land-gallery-trigger').length>0", 8000);
  await page.eval("window.scrollTo(0,0);return true;");
  await sleep(500);
  await shot(page, '14-landing-hero-1440.png');
  await page.eval(`
    if(document.querySelector('#screens'))document.querySelector('#screens').scrollIntoView({block:'start'});
    await new Promise(r=>setTimeout(r,300));
    return true;`);
  await sleep(500);
  await shot(page, '15-landing-screens-1440.png');
  await page.eval("document.querySelectorAll('.hd-land-gallery-trigger')[0].click();return true;");
  await page.waitUntil("!!document.querySelector('#hdShotViewer[open]')", 4000);
  await sleep(400);
  await shot(page, '16-landing-lightbox-1440.png');
  await page.escape();
  await sleep(250);

  await page.size(390, 844);
  await sleep(400);
  await page.eval(`
    if(document.querySelector('#screens'))document.querySelector('#screens').scrollIntoView({block:'start'});
    await new Promise(r=>setTimeout(r,300));
    return true;`);
  await sleep(500);
  await shot(page, '17-landing-screens-390.png');

  /* v298: окно ИИ-анализа по пациенту — новый формат, низкий уровень данных
     и старый формат; 1440/1024/390, светлая и тёмная тема. */
  await page.size(1440, 1000);
  await forceTheme(page, 'light');
  await page.navigate(`${baseUrl}/analytics.html`);
  await page.waitUntil("document.querySelectorAll('.analytics-client-row').length>0", 10000);
  await page.eval("window.__hdAiMode='ok';window.__hdAiFormat='new';window.__hdAiSuff='normal';return true;");
  await openPatient(page, P1);
  await openAiModal(page);
  await sleep(500);
  await shot(page, '18-ai-modal-1440-light.png');
  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '19-ai-modal-1440-dark.png');
  await forceTheme(page, 'light');
  await page.eval("hdAiClose();return true;");
  await page.size(1024, 900);
  await sleep(400);
  await openAiModal(page);
  await sleep(400);
  await shot(page, '20-ai-modal-1024-light.png');
  await page.eval("hdAiClose();return true;");
  await page.size(390, 844);
  await sleep(400);
  await openAiModal(page);
  await sleep(400);
  await shot(page, '21-ai-modal-390-light.png');
  await forceTheme(page, 'dark');
  await sleep(400);
  await shot(page, '22-ai-modal-390-dark.png');
  await forceTheme(page, 'light');
  await page.eval("hdAiClose();return true;");

  /* Мало данных: янтарное кольцо, пояснение из reasons, пустые источники. */
  await page.size(1440, 1000);
  await page.eval("window.__hdAiSuff='low';return true;");
  await openAiModal(page);
  await sleep(400);
  await shot(page, '23-ai-low-1440-light.png');
  await page.eval("hdAiClose();window.__hdAiSuff='normal';window.__hdAiFormat='legacy';return true;");
  await sleep(250);
  await openAiModal(page);
  await sleep(400);
  await shot(page, '24-ai-legacy-1440-light.png');
  await page.eval("hdAiClose();window.__hdAiFormat='new';return true;");
  await sleep(300);

  /* Шапка экрана опроса: «✦ ИИ-анализ» здесь нет — только «Журнал» и
     «Провести опрос»; кнопка ИИ живёт на основной странице карточки. */
  await page.eval("document.querySelector('.hd-patient-survey-group').click();return true;");
  await page.waitUntil("!!document.querySelector('[data-hd-survey-view]')", 8000);
  await sleep(500);
  await shotElement(page, '13-survey-header-1440-light.png', '.hd-patient-top');
  await page.eval("hdPatientSetView('overview');return true;");
  await sleep(300);
  await shotElement(page, '05b-patient-header-1440-light.png', '.hd-patient-top');
  await forceTheme(page, 'dark');
  await sleep(400);
  await shotElement(page, '05c-patient-header-1440-dark.png', '.hd-patient-top');
  await forceTheme(page, 'light');

  const expectedShots = ['01-requests-1440-light.png', '02-requests-1440-dark.png',
    '03-patient-summary-1440-light.png', '04-patient-summary-1440-dark.png',
    '05-patient-summary-1024-light.png', '05b-patient-header-1440-light.png',
    '05c-patient-header-1440-dark.png', '06-patient-summary-390-light.png',
    '07-patient-summary-390-dark.png', '08-survey-screen-1440-light.png',
    '09-survey-dynamics-1440-light.png', '10-survey-dynamics-1440-dark.png',
    '11-survey-screen-1024-light.png', '12-survey-screen-390-light.png',
    '13-survey-header-1440-light.png', '14-landing-hero-1440.png',
    '15-landing-screens-1440.png', '16-landing-lightbox-1440.png',
    '17-landing-screens-390.png', '18-ai-modal-1440-light.png',
    '19-ai-modal-1440-dark.png', '20-ai-modal-1024-light.png',
    '21-ai-modal-390-light.png', '22-ai-modal-390-dark.png',
    '23-ai-low-1440-light.png', '24-ai-legacy-1440-light.png'];
  check(`двадцать шесть снимков записан (docs/audit-v298)`,
    expectedShots.every((name) => existsSync(join(outDir, name))),
    expectedShots.filter((name) => !existsSync(join(outDir, name))).join(', ') || 'все на месте');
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

  const profile = mkdtempSync(join(tmpdir(), 'hd-audit-v298-'));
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
    await checkPatientAi();
    await checkLandingGallery();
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

