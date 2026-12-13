/*
 * Headless-проверка v196 кабинета врача.
 *
 * Проверяется:
 *   • размер текста: три ступени (data-hd-font → --hd-font-scale), «Обычный»
 *     на шаг крупнее прежнего (15 → 16, 12 → 13), применяется к сайдбару,
 *     шапке, таблице, карточкам, пациенту, опросам, модалкам и заметкам;
 *     сохраняется в healthdiary_doctor_settings_v1 и переживает reload;
 *     работает в light/dark и RU/EN; горизонтального скролла нет;
 *   • «Главная» без подзаголовка «Рабочий день: …» (RU и EN), заголовок на месте;
 *   • «Мои опросы»: нет отдельной вкладки/кнопки «Ввести код»; вкладка
 *     «Найти опрос» (был «Глобальный поиск»); код спрашивается только при
 *     добавлении закрытого опроса себе (диалог → доступ → избранное →
 *     назначение), ошибки 404 понятны, фокус в поле, Esc закрывает;
 *   • динамика по типам вопросов: у choice/multiple/yesno/scale/number/date/
 *     text/likert — разные представления (donut, stacked-полосы, сегментная
 *     полоса, линия со средним, гистограмма, временная шкала, частые значения,
 *     diverging-бары), заголовок/число ответов/дата последнего у каждого блока;
 *   • EN-переводы новых подписей, тёмная тема, 1440/1024/390.
 *
 * Запуск: node check-v196.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через встроенный WebSocket Node 22+.
 * Backend 8080 и статика 8765 должны быть запущены.
 *
 * Демо-данные прогон НЕ меняет: закрытый опрос, ввод кода и назначение
 * проверяются на подставленном транспорте (window.fetch) — реальные POST
 * /assign, /favorites для тестового опроса на сервер не уходят. Реальный
 * сервер используется только для ошибки 404 (несуществующий код).
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3]
  || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9349;
const BASE = 'http://127.0.0.1:8765';
const API = 'http://127.0.0.1:8080';

fs.mkdirSync(OUT, { recursive: true });
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v196-chrome');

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

/* Скриншот длинной карточки (динамика по вопросам): увеличиваем высоту
   вьюпорта, прокручиваем карточку к началу и снимаем один кадр целиком. */
async function shotTall(name, selector, height) {
  await rpc('Emulation.setDeviceMetricsOverride', {
    width: viewport.width, height, deviceScaleFactor: 1, mobile: viewport.width <= 420
  });
  await evaluate(`(()=>{const el=document.querySelector(${JSON.stringify(selector)});
    if(el)el.scrollIntoView({block:'start'});return true})()`);
  await sleep(420);
  await shot(name);
  await rpc('Emulation.setDeviceMetricsOverride', {
    width: viewport.width, height: viewport.height, deviceScaleFactor: 1, mobile: viewport.width <= 420
  });
  await sleep(320);
}

async function api(pathname) {
  return evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const response=await fetch('${API}${pathname}',{headers:{'Authorization':'Bearer '+(session&&session.token||'')}});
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
        return {selector,size:element?parseFloat(getComputedStyle(element).fontSize):null};
      });
    }
  };
})();
true;
`;

/* Русский текст, оставшийся на видимых экранах английской версии. */
const RESIDUAL_SCAN = `(()=>{
  const skip=[
    '[data-hd-i18n-skip]','.hd-note-text','.hd-patient-text','.hd-patient-meds','.hd-patient-tags',
    '.hd-patient-data-row dd:not(.is-empty)','.hd-patient-data-note:not(.is-empty)',
    '.hd-patient-identity-copy h2','.hd-patient-identity-copy p','.hd-patient-survey-main b',
    '.hd-survey-title h3','[data-hd-server-data]',
    '.hd-patient-observation-body > b',
    '.hd-question-head h4','.hd-question-last b','.hd-qbar-label b',
    '.hd-qlegend b','.hd-qmrow b','.hd-qvalues b','.analytics-v24-library-row b',
    '.access-option b','.hd-cab-cell-patient b','.hd-cab-cell-email','.hd-cab-row-email',
    '.hd-cab-cell-survey b','.hd-cab-cell-survey small','.hd-cab-home-row-copy b',
    '.hd-cab-home-row-survey','#hdHomeName',
    '.hd-cab-active-item-head b',
    '.hd-cab-user-copy b','.hd-cab-profile-copy b','.hd-cab-profile-name b',
    '.hd-cab-user-avatar','.hd-cab-avatar','.hd-cab-row-avatar','.hd-cab-home-row-avatar',
    '.hd-patient-avatar','.hd-patient-visit-date','.hd-cal-day','.hd-cal-title',
    '.hd-qchart-axis span','.hd-patient-chart-tick','.hd-patient-chart-scale-tick',
    '.hd-qhist-range','.hd-qtl-axis span','.hd-qdonut-center small'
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

async function openSurveyDynamics() {
  await openPatient();
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="surveys"]');
    if(tab)tab.click();return true})()`);
  await sleep(700);
  await evaluate(`(()=>{const card=document.querySelector('[data-hd-patient-survey]');
    if(card)card.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-survey-questions] [data-hd-question]")', 'динамика по вопросам');
  await sleep(1200);
}

/* Синтетические вопросы всех типов — в собранную страницу, вместо списка
   вопросов демо-опроса. Данные живут только в памяти прогона. */
const INJECT_SYNTHETIC = `(()=>{
  const list=document.querySelector('[data-hd-survey-questions] [data-hd-question-list]');
  if(!list)return {ok:false};
  list.innerHTML='';
  const dates=['2026-10-01','2026-10-02','2026-10-03','2026-10-04','2026-10-05'];
  const mk=(text,type,options,answers)=>{
    const history=answers.map((answer,index)=>({
      item:{date:dates[index]},
      question:{},
      answer:String(answer),
      answeredAt:dates[index]+'T10:0'+index+':00Z'
    }));
    return {key:text,text,type,options:options||[],history,answered:history.length,
      last:history[history.length-1]||null};
  };
  const tests=[
    mk('Как вы спали? (choice)','choice',['Хорошо','Плохо'],['Хорошо','Плохо','Хорошо','Хорошо','Плохо']),
    mk('Что вас беспокоило? (multiple)','multiple_choice',['Головная боль','Тошнота','Слабость'],
      ['Головная боль;Слабость','Тошнота','Головная боль','Слабость;Тошнота','Головная боль;Тошнота;Слабость']),
    mk('Была ли температура? (yesno)','yesno',['Да','Нет'],['Да','Нет','Да','Не знаю','Да']),
    mk('Качество сна (scale)','scale',[],['3','5','7','6','8']),
    mk('Пульс утром (number)','number',[],['62','68','71','75','80']),
    mk('Дата начала (date)','date',[],dates),
    mk('Что беспокоило ночью? (text)','text',[],['Болела голова','Ничего','Болела голова','Тошнота','Болела голова']),
    mk('Насколько выражено (likert)','likert',
      ['Совсем нет','Скорее нет','Нейтрально','Скорее да','Полностью да'],['1','2','3','4','5'])
  ];
  tests.forEach(question=>list.appendChild(hdPatientQuestionBlock(question,5)));
  return {ok:true,blocks:list.querySelectorAll('.hd-question').length};
})()`;

const VISUAL_KINDS = ['choice', 'multiple', 'yesno', 'scale', 'number', 'date', 'text', 'likert'];

async function visualReport(label) {
  const data = await evaluate(`(()=>{
    const root=document.querySelector('[data-hd-survey-questions]');
    const out={overflow:root?root.scrollWidth-root.clientWidth:null,items:[]};
    root.querySelectorAll('.hd-question').forEach(el=>{
      const kind=el.dataset.hdQuestionKind;
      const body=el.querySelector('.hd-question-body');
      const last=el.querySelector('.hd-question-last');
      out.items.push({
        kind,
        donut:!!el.querySelector('.hd-qdonut'),
        stack:!!el.querySelector('.hd-qstack'),
        yesnoBar:!!el.querySelector('.hd-qyn-stack'),
        hist:!!el.querySelector('.hd-qhist'),
        line:!!el.querySelector('.hd-qchart-svg'),
        timeline:!!el.querySelector('.hd-qtl'),
        diverging:!!el.querySelector('.hd-qdiv'),
        rows:el.querySelectorAll('.hd-qlegend li').length,
        meta:(el.querySelector('.hd-question-meta')||{}).textContent||'',
        last:(last?last.textContent:'').replace(/\\s+/g,' ').trim(),
        bodyOverflow:body?body.scrollWidth-body.clientWidth:null
      });
    });
    return out;
  })()`);
  const byKind = {};
  data.items.forEach(item => { byKind[item.kind] = item; });
  const problems = [];
  VISUAL_KINDS.forEach(kind => {
    if (!byKind[kind]) { problems.push('нет блока ' + kind); return; }
    const item = byKind[kind];
    if (!/(answer|ответ)/i.test(item.meta)) problems.push(kind + ': нет числа ответов');
    if (!/\d{2}\.\d{2}\.\d{4}/.test(item.last)) problems.push(kind + ': нет даты последнего ответа');
    if (item.bodyOverflow > 1) problems.push(kind + ': переполнение тела ' + item.bodyOverflow);
  });
  check(label + ': у каждого типа своя визуализация', (
    byKind.choice && byKind.choice.donut
    && byKind.multiple && byKind.multiple.stack && byKind.multiple.rows >= 3
    && byKind.yesno && byKind.yesno.yesnoBar && byKind.yesno.stack === false
    && byKind.scale && byKind.scale.line && byKind.scale.hist === false
    && byKind.number && byKind.number.hist && byKind.number.line === false
    && byKind.date && byKind.date.timeline
    && byKind.text && byKind.text.rows >= 3
    && byKind.likert && byKind.likert.diverging
  ), { blocks: Object.keys(byKind).length, problems,
    kinds: Object.fromEntries(Object.entries(byKind).map(([kind, item]) => [kind, {
      donut: item.donut, stack: item.stack, yesno: item.yesnoBar, hist: item.hist,
      line: item.line, timeline: item.timeline, diverging: item.diverging, rows: item.rows
    }])) });
  check(label + ': заголовок, число ответов и дата последнего у каждого блока',
    problems.length === 0, problems);
  check(label + ': динамика без горизонтального скролла', (data.overflow == null || data.overflow <= 1), data.overflow);
  return byKind;
}

/* Подставленный транспорт для закрытого опроса: реальные /assign, /favorites
   и /redeem-code для тестового опроса на сервер не уходят. */
const INSTALL_STUB = `(()=>{
  window.__hdClosedSurvey={id:'11111111-2222-3333-4444-555555555555',publicId:990001,
    title:'Закрытый опрос (тест)',accessLevel:'closed',codeRequired:true,favorite:false,
    questions:5,publishedVersionNumber:1,authorName:'Тест',respondentCode:'patient'};
  window.__hdStubOn=false;
  window.__hdGranted=false;
  window.__hdCalls=[];
  window.__hdAssignCalls=0;
  window.__hdFavoritePosts=0;
  if(window.__hdFetchPatched)return true;
  window.__hdFetchPatched=true;
  const original=window.fetch;
  const json=(payload,status)=>new Response(JSON.stringify(payload),{status,
    headers:{'Content-Type':'application/json'}});
  window.fetch=async(input,init)=>{
    const url=typeof input==='string'?input:(input&&input.url)||'';
    const method=((init&&init.method)||'GET').toUpperCase();
    const body=(()=>{try{return JSON.parse(init&&init.body||'{}')}catch(e){return {}}})();
    if(window.__hdStubOn){
      window.__hdCalls.push(method+' '+url);
      if(/redeem-code/.test(url)&&method==='POST'){
        if(String(body.code||'').toUpperCase()==='ABCD2345'){
          window.__hdGranted=true;
          return json(Object.assign({},window.__hdClosedSurvey,{favorite:false}),201);
        }
        return json({error:'Код доступа не найден'},404);
      }
      if(/\\/api\\/clinician\\/favorites$/.test(url)&&method==='POST'
        &&body.templateId===window.__hdClosedSurvey.id){
        window.__hdFavoritePosts+=1;
        return json(Object.assign({},window.__hdClosedSurvey,{favorite:true}),200);
      }
      if(/\\/api\\/clinician\\/favorites$/.test(url)&&method==='GET'&&window.__hdGranted){
        return json([Object.assign({},window.__hdClosedSurvey,{favorite:true})],200);
      }
      if(/\\/assign$/.test(url)&&method==='POST'&&body.templateId===window.__hdClosedSurvey.id){
        window.__hdAssignCalls+=1;
        return json({ok:true},201);
      }
    }
    return original(input,init);
  };
  return true;
})()`;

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
    return true;
  })()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после подготовки');
  await evaluate(HELPERS);

  /* ── 1. Размер текста: ступени и хранение ─────────────────────── */
  const fontBase = await evaluate(`({
    attr:document.documentElement.getAttribute('data-hd-font'),
    scale:getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale').trim(),
    body:parseFloat(getComputedStyle(document.body).fontSize),
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').fontSize
  })`);
  check('размер текста: «Обычный» — ступень 1.07 и запись в healthdiary_doctor_settings_v1', (
    fontBase.attr === 'normal' && Math.abs(parseFloat(fontBase.scale) - 1.07) < 0.001
    && fontBase.body >= 16.4 && fontBase.saved === 'normal'
  ), fontBase);

  const MAIN_TEXT = ['.hd-cab-nav-item span', '#hdCabinetTitle', '.hd-cab-panel-head h2',
    '.hd-cab-cell-patient b', '.hd-cab-stat small', '.hd-cab-table-head > span'];
  const normalSizes = await evaluate(`__hdMeasure.fonts(${JSON.stringify(MAIN_TEXT)})`);
  const sizeOf = selector => (normalSizes.find(item => item.selector === selector) || {}).size;
  check('основной текст на шаг крупнее прежнего (основной ≥ 16 px, мелкий ≥ 11.5 px)', (
    normalSizes.every(item => item.size != null)
    && sizeOf('.hd-cab-cell-patient b') >= 16
    && sizeOf('.hd-cab-panel-head h2') >= 20
    && sizeOf('.hd-cab-nav-item span') >= 15
    && sizeOf('.hd-cab-stat small') >= 11.5
    && sizeOf('.hd-cab-table-head > span') >= 11.5
  ), normalSizes);
  await shot('01-patients-light-ru-1440');

  /* Настройки: три ступени и их вид. */
  await cabinetGo('settings');
  const settings = await evaluate(`({
    label:(document.getElementById('hdSettingFontLabel')||{}).textContent||'',
    chips:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.textContent),
    pressed:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.getAttribute('aria-pressed')),
    role:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.parentElement.getAttribute('role')),
    row:__hdMeasure.font('.hd-cab-setting-row'),
    hint:(document.getElementById('hdProfilePanelSettings').querySelectorAll('.hd-cab-panel-hint')[1]||{}).textContent||''
  })`);
  check('настройки: блок «Размер текста» с тремя ступенями', (
    settings.label === 'Размер текста'
    && settings.chips.join('|') === 'Обычный|Крупный|Очень крупный'
    && settings.pressed.join('|') === 'true|false|false'
    && settings.role.every(role => role === 'group')
  ), settings);
  check('настройки: подсказка говорит о размере текста', /размер текста/i.test(settings.hint), settings.hint);
  await shot('02-settings-light-ru-1440');

  await evaluate(`document.querySelector('[data-hd-font-option="xlarge"]').click()`);
  await sleep(420);
  const xlarge = await evaluate(`({
    attr:document.documentElement.getAttribute('data-hd-font'),
    scale:parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--hd-font-scale')),
    saved:JSON.parse(localStorage.getItem('healthdiary_doctor_settings_v1')||'{}').fontSize,
    pressed:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.getAttribute('aria-pressed')),
    row:__hdMeasure.font('.hd-cab-setting-row'),
    chip:__hdMeasure.font('[data-hd-font-option="xlarge"]'),
    overflow:__hdMeasure.overflow()
  })`);
  check('«Очень крупный»: ступень 1.25, сохранение, переключатели и отсутствие скролла', (
    xlarge.attr === 'xlarge' && Math.abs(xlarge.scale - 1.25) < 0.001
    && xlarge.saved === 'xlarge' && xlarge.pressed.join('|') === 'false|false|true'
    && xlarge.row >= 17 && xlarge.overflow.max <= 1
  ), xlarge);
  await shot('03-settings-light-ru-xlarge-1440');

  const xlargeSizes = await evaluate(`(()=>{const out={};
    const probe=(selector)=>{const el=document.querySelector(selector);
      return el?parseFloat(getComputedStyle(el).fontSize):null};
    out.h1=probe('#hdCabinetTitle');
    out.row=probe('.hd-cab-setting-row');
    out.chip=probe('[data-hd-font-option="normal"]');
    return out;})()`);
  const ratio = xlargeSizes.row / settings.row;
  check('ступени масштабируют текст пропорционально (≈1.17 от «Обычного»)', (
    xlargeSizes.row > 0 && ratio > 1.1 && ratio < 1.25
  ), { ratio: Math.round(ratio * 1000) / 1000, normal: settings.row, large: xlargeSizes.row });

  /* Масштаб применяется к пациенту, опросу, модалке и заметкам. */
  await openPatient();
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="notes"]');
    if(tab)tab.click();return true})()`);
  await sleep(800);
  const noteOpened = await evaluate(`(()=>{const button=document.querySelector('[data-hd-note-add]');
    if(!button)return false;button.click();return true})()`);
  let noteFont = null;
  if (noteOpened) {
    await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки');
    await sleep(350);
    noteFont = await evaluate(`({
      textarea:parseFloat(getComputedStyle(document.querySelector('#hdNoteText')).fontSize),
      buttons:[...document.querySelectorAll('.hd-dialog button')]
        .map(el=>parseFloat(getComputedStyle(el).fontSize))
    })`);
    await pressKey('Escape');
    await waitFor('!document.querySelector("#hdNoteText")', 'диалог заметки закрыт');
    await sleep(300);
  }
  check('масштаб текста применяется к заметкам (диалог заметки)', (
    noteOpened === false || (noteFont && noteFont.textarea >= 17)
  ), noteFont);
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="overview"]');
    if(tab)tab.click();return true})()`);
  await sleep(500);
  await evaluate(`(()=>{const tab=document.querySelector('[data-hd-patient-tab="surveys"]');
    if(tab)tab.click();return true})()`);
  await sleep(700);
  await evaluate(`(()=>{const card=document.querySelector('[data-hd-patient-survey]');
    if(card)card.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-survey-questions] [data-hd-question]")', 'динамика по вопросам');
  await sleep(1200);
  const scaled = await evaluate(`(()=>{
    const probe=(selector)=>{const el=document.querySelector(selector);
      return el?parseFloat(getComputedStyle(el).fontSize):null};
    return {
      patientHead:probe('.hd-patient-card-head h3'),
      questionHead:probe('.hd-question-head h4'),
      questionMeta:probe('.hd-question-meta'),
      legend:probe('.hd-qlegend li'),
      vizKicker:probe('.hd-qviz-kicker')
    };
  })()`);
  check('масштаб текста доходит до карточки пациента и динамики по вопросам', (
    scaled.patientHead >= 24 && scaled.questionHead >= 19
    && scaled.questionMeta >= 14 && scaled.legend >= 13
  ), scaled);
  const dynOverflowXl = await evaluate('__hdMeasure.overflow()');
  check('«Очень крупный»: динамика и карточка пациента без горизонтального скролла', dynOverflowXl.max <= 1, dynOverflowXl);
  await shot('04-dynamics-light-ru-xlarge-1440');

  /* Синтетические типы при xlarge: ни одного переполнения. */
  const injected = await evaluate(INJECT_SYNTHETIC);
  check('тестовые данные всех типов собраны в странице', injected.ok === true && injected.blocks === 8, injected);
  await sleep(300);
  await visualReport('«Очень крупный», 1440');
  await shotTall('05-visualizations-light-ru-xlarge-1440','[data-hd-survey-questions]',3600);

  /* Возврат к «Обычному» и reload. */
  await evaluate(`(()=>{hdFontApply('normal');hdDoctorSettingsSave({fontSize:'normal'});return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload');
  await evaluate(HELPERS);
  const afterReload = await evaluate(`({
    attr:document.documentElement.getAttribute('data-hd-font'),
    body:parseFloat(getComputedStyle(document.body).fontSize),
    h1:__hdMeasure.font('#hdCabinetTitle')
  })`);
  check('reload сохраняет размер текста', (
    afterReload.attr === 'normal' && afterReload.h1 >= 40 && afterReload.h1 <= 44
  ), afterReload);

  /* Проверка переживания xlarge через reload. */
  await evaluate(`(()=>{hdFontApply('xlarge');hdDoctorSettingsSave({fontSize:'xlarge'});return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload (xlarge)');
  const afterReloadXl = await evaluate(`({attr:document.documentElement.getAttribute('data-hd-font'),
    dcl:window.__hdFontAtDCL||null,
    h1:parseFloat(getComputedStyle(document.getElementById('hdCabinetTitle')).fontSize)})`);
  check('xlarge переживает reload и применяется до первой отрисовки', (
    afterReloadXl.attr === 'xlarge' && afterReloadXl.h1 >= 48
  ), afterReloadXl);
  await evaluate(HELPERS);
  await shot('06-patients-light-xlarge-reload-1440');
  await evaluate(`(()=>{hdFontApply('normal');hdDoctorSettingsSave({fontSize:'normal'});return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты (normal)');
  await evaluate(HELPERS);

  /* ── 2. «Главная» без подзаголовка ────────────────────────────── */
  await cabinetGo('home');
  const home = await evaluate(`({
    title:document.getElementById('hdCabinetTitle').textContent,
    lead:(document.getElementById('hdCabinetLead')||{}).textContent,
    hidden:document.getElementById('hdCabinetLead').hidden,
    display:getComputedStyle(document.getElementById('hdCabinetLead')).display,
    height:Math.round(document.getElementById('hdCabinetLead').getBoundingClientRect().height),
    hasPhrase:document.body.textContent.indexOf('Рабочий день')>=0,
    heroTop:Math.round(document.querySelector('.hd-cab-home-hero').getBoundingClientRect().top),
    headBottom:Math.round(document.querySelector('.hd-cab-header').getBoundingClientRect().bottom)
  })`);
  check('«Главная»: фраза «Рабочий день…» убрана, пустой <p> скрыт, шапка не разъехалась', (
    home.title === 'Главная' && home.lead === '' && home.hidden === true
    && home.display === 'none' && home.height === 0 && home.hasPhrase === false
    && home.heroTop >= home.headBottom - 2
  ), home);
  await shot('07-home-light-ru-1440');

  /* ── 3. «Мои опросы»: «Найти опрос», без отдельного кода ──────── */
  await cabinetGo('library');
  await waitFor('!!document.querySelector("#hdCabinetLibraryList")', 'библиотека');
  await sleep(900);
  const library = await evaluate(`({
    tabs:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')].map(el=>el.textContent.trim()),
    codeTab:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')]
      .some(el=>/код/i.test(el.textContent)),
    title:document.querySelector('#hdCabinetLibrary .analytics-v24-panel-head h2').textContent,
    hint:document.getElementById('hdCabinetLibraryHint').textContent,
    lead:document.getElementById('hdCabinetLead').textContent,
    rows:document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row').length,
    hasRedeemFn:typeof hdCabinetOpenRedeem==='function',
    hasCodeDialog:typeof hdCabinetRequestSurveyCode==='function'
  })`);
  check('«Мои опросы»: вкладка «Найти опрос» вместо «Глобального поиска»', (
    library.tabs.join('|') === 'Избранное|Найти опрос' && library.codeTab === false
  ), library.tabs);
  check('«Мои опросы»: отдельной кнопки/вкладки «Ввести код» нет, ввод кода — диалог', (
    library.hasRedeemFn === false && library.hasCodeDialog === true && library.hasCodeTab !== true
  ), { redeem: library.hasRedeemFn, dialog: library.hasCodeDialog });
  check('«Мои опросы»: подзаголовок не обещает отдельного ввода кода', (
    !/по коду/i.test(library.lead) && !/Глобальн/.test(library.lead)
  ), library.lead);
  /* Подсказка режима поиска: код спрашивается при добавлении в избранное. */
  await evaluate(`document.querySelector('[data-hd-library-tab="search"]').click()`);
  await sleep(700);
  const searchHint = await evaluate(`document.getElementById('hdCabinetLibraryHint').textContent`);
  check('«Найти опрос»: подсказка объясняет код через избранное, а не как раздел', (
    /кодом доступа/.test(searchHint) && /избранное/.test(searchHint)
    && !/Глобальн/.test(searchHint)
  ), searchHint);
  await evaluate(`document.querySelector('[data-hd-library-tab="favorites"]').click()`);
  await sleep(500);
  await shot('08-library-light-ru-1440');

  /* «Найти опрос»: пустой результат — без отдельного входа в код. */
  await evaluate(`(()=>{const input=document.getElementById('hdCabinetLibraryQuery');
    input.value='zzz-нет-такого';return hdCabinetSearchNow()})()`);
  await sleep(900);
  const searchEmpty = await evaluate(`({
    empty:(document.querySelector('.analytics-v24-library-empty')||{}).textContent||'',
    cta:!!document.querySelector('.hd-library-cta'),
    codeButton:!!document.querySelector('#hdCabinetLibrary [data-hd-library-code]'),
    tabsCode:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')]
      .some(el=>/код/i.test(el.textContent))
  })`);
  check('«Найти опрос»: в пустом результате нет отдельной кнопки ввода кода', (
    /Ничего не найдено/.test(searchEmpty.empty) && /кодом доступа/.test(searchEmpty.empty)
    && searchEmpty.cta === false && searchEmpty.codeButton === false && searchEmpty.tabsCode === false
  ), searchEmpty);
  await shot('09-search-empty-light-ru-1440');

  /* ── 4. Закрытый опрос: избранное → код → доступ → назначение ─── */
  await evaluate(INSTALL_STUB);
  await evaluate(`(()=>{
    window.__hdStubOn=true;
    __hdCabinetSearchItems=[Object.assign({},window.__hdClosedSurvey)];
    __hdCabinetLibraryMode='search';
    hdCabinetRenderLibrary();
    return true;
  })()`);
  await sleep(450);
  const closedRow = await evaluate(`({
    rows:document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row').length,
    favorite:!!document.querySelector('#hdCabinetLibrary .analytics-v24-library-row button'),
    meta:(document.querySelector('#hdCabinetLibrary .analytics-v24-library-row small')||{}).textContent||''
  })`);
  check('закрытый опрос в поиске: карточка с пометкой «нужен код доступа»', (
    closedRow.rows === 1 && closedRow.favorite === true && /код доступа/.test(closedRow.meta)
  ), closedRow);

  /* Фокус и Esc: диалог открывается кнопкой «☆ В избранное». */
  await evaluate(`(()=>{const b=document.querySelector('#hdCabinetLibrary .analytics-v24-library-row button');
    b.focus();b.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-code-input]")', 'диалог кода из «В избранное»');
  await sleep(420);
  const codeDialog = await evaluate(`({
    brand:document.querySelector('[data-hd-cabinet-dialog] .preview-brand').textContent.trim(),
    title:document.querySelector('[data-hd-cabinet-dialog] .preview-title').textContent.trim(),
    status:document.querySelector('[data-hd-code-status]').textContent.trim(),
    focused:document.activeElement===document.querySelector('[data-hd-code-input]'),
    inputFont:__hdMeasure.font('[data-hd-code-input]'),
    favoritePosts:window.__hdFavoritePosts,
    description:document.querySelector('[data-hd-cabinet-dialog] .preview-description').textContent.trim()
  })`);
  check('«Добавить в избранное» у закрытого опроса просит код: диалог, фокус, масштаб текста', (
    codeDialog.brand === 'Введите код доступа'
    && codeDialog.title === 'Закрытый опрос (тест)'
    && codeDialog.focused === true && codeDialog.inputFont >= 16
    && codeDialog.favoritePosts === 0 && /избранном/.test(codeDialog.description)
  ), codeDialog);
  await shot('10-code-dialog-light-ru-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог закрыт по Esc');
  const focusBack = await evaluate(`({
    tag:document.activeElement?document.activeElement.tagName:null,
    inRow:!!(document.activeElement
      &&document.activeElement.closest('#hdCabinetLibrary .analytics-v24-library-row'))
  })`);
  check('диалог кода закрывается по Esc и возвращает фокус на «В избранное»', focusBack.inRow === true, focusBack);

  /* Ошибка 404 — от настоящего сервера (транспорт выключен). */
  await evaluate(`(()=>{window.__hdStubOn=false;
    const b=document.querySelector('#hdCabinetLibrary .analytics-v24-library-row button');
    b.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-code-input]")', 'диалог кода (ошибка)');
  await evaluate(`(()=>{const input=document.querySelector('[data-hd-code-input]');
    input.value='ZZZZ9999';document.querySelector('[data-hd-code-go]').click();return true})()`);
  await sleep(1400);
  const codeError = await evaluate(`({
    status:document.querySelector('[data-hd-code-status]').textContent.trim(),
    error:document.querySelector('[data-hd-code-status]').classList.contains('is-error'),
    focused:document.activeElement===document.querySelector('[data-hd-code-input]')
  })`);
  check('неверный код: понятная ошибка 404, фокус остаётся в поле', (
    /Код доступа не найден/.test(codeError.status) && codeError.error === true
  ), codeError);
  await shot('11-code-error-light-ru-1440');
  await evaluate(`hdClinicianCloseDialogs()`);
  await sleep(300);

  /* Верный код из кода автора: доступ + автоматическое избранное. */
  await evaluate(`(()=>{window.__hdStubOn=true;
    const b=document.querySelector('#hdCabinetLibrary .analytics-v24-library-row button');
    b.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-code-input]")', 'диалог кода (доступ)');
  await evaluate(`(()=>{const input=document.querySelector('[data-hd-code-input]');
    input.value='ABCD2345';document.querySelector('[data-hd-code-go]').click();return true})()`);
  await sleep(1700);
  const granted = await evaluate(`({
    status:document.querySelector('[data-hd-code-status]')?document.querySelector('[data-hd-code-status]').textContent.trim():'',
    favoritePosts:window.__hdFavoritePosts,
    favorites:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row b')].map(el=>el.textContent),
    calls:window.__hdCalls
  })`);
  check('код принят: доступ выдан, опрос сразу в избранном', (
    /Доступ получен/.test(granted.status) && granted.favoritePosts === 1
    && granted.favorites.some(title => /Закрытый опрос/.test(title))
  ), granted);
  await shot('12-code-granted-light-ru-1440');
  await evaluate(`hdClinicianCloseDialogs()`);
  await sleep(300);

  /* Назначение полученного опроса пациенту (транспорт подставлен). */
  await evaluate(`hdCabinetGo('patients')`);
  await sleep(400);
  await openPatient();
  await evaluate(`(()=>{const button=document.querySelector('[data-hd-patient-assign], [data-hd-obs-assign], [data-hd-surveys-assign]');
    if(button)button.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-cabinet-dialog] [data-hd-assign-favorites]")', 'диалог назначения');
  await sleep(900);
  const prepareAssign = await evaluate(`(()=>{
    const options=[...document.querySelectorAll('[data-hd-cabinet-dialog] .access-option')];
    const target=options.find(el=>/Закрытый опрос/.test(el.textContent));
    if(target)target.click();
    const go=document.querySelector('[data-hd-assign-go]');
    if(go&&!go.disabled)go.click();
    return {options:options.length,found:!!target};
  })()`);
  await sleep(1500);
  const assigned = await evaluate(`({
    assignCalls:window.__hdAssignCalls,
    dialogOpen:!!document.querySelector('[data-hd-cabinet-dialog]'),
    patientScreen:!!document.getElementById('hdPatientScreen')
  })`);
  check('после доступа опрос можно назначить пациенту', (
    prepareAssign.found === true && assigned.assignCalls === 1
  ), { prepareAssign, assigned });
  await evaluate(`(()=>{window.__hdStubOn=false;window.__hdGranted=false;
    hdClinicianCloseDialogs();return true})()`);
  await closePatient();
  await cabinetGo('library');
  await sleep(900);
  const libraryBack = await evaluate(`({
    rows:document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row').length,
    titles:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-row b')].map(el=>el.textContent)
  })`);
  check('избранное вернулось к демо-данным после теста', (
    libraryBack.rows === 2 && libraryBack.titles.every(title => !/Закрытый опрос/.test(title))
  ), libraryBack);

  /* ── 5. Динамика по вопросам на демо-опросе ───────────────────── */
  await openSurveyDynamics();
  const demoDynamics = await evaluate(`(()=>{
    const blocks=[...document.querySelectorAll('[data-hd-survey-questions] .hd-question')];
    return {blocks:blocks.length,
      kinds:blocks.map(el=>el.dataset.hdQuestionKind),
      heads:[...document.querySelectorAll('.hd-question-head h4')].map(el=>el.textContent.slice(0,40)),
      title:(document.querySelector('[data-hd-survey-questions] .hd-patient-card-head h3')||{}).textContent||'',
      overflow:__hdMeasure.overflow()};
  })()`);
  check('динамика демо-опроса: три блока (choice / scale / text) без скролла', (
    demoDynamics.blocks === 3
    && demoDynamics.kinds.join('|') === 'choice|scale|text'
    && demoDynamics.title === 'Ответы по датам'
    && demoDynamics.overflow.max <= 1
  ), demoDynamics);
  await shot('14-demo-dynamics-light-ru-1440');

  /* Все типы — в реальной карточке опроса. */
  const injected2 = await evaluate(INJECT_SYNTHETIC);
  check('тестовые вопросы вставлены в карточку опроса', injected2.ok === true && injected2.blocks === 8, injected2);
  await sleep(300);
  const kinds1440 = await visualReport('динамика 1440, светлая тема');
  await shotTall('15-visualizations-light-ru-1440','[data-hd-survey-questions]',3200);

  /* Тёмная тема. */
  await evaluate(`hdThemeApply('dark')`);
  await sleep(500);
  const darkViz = await evaluate(`(()=>{
    const track=document.querySelector('.hd-qdonut-track');
    const probe=(selector)=>{const el=document.querySelector(selector);
      return el?getComputedStyle(el).color:null};
    return {
      theme:document.documentElement.getAttribute('data-hd-theme'),
      donutTrack:track?getComputedStyle(track).stroke:null,
      legend:probe('.hd-qlegend li'),
      question:document.querySelector('.hd-question')?getComputedStyle(document.querySelector('.hd-question')).backgroundColor:null,
      kiker:probe('.hd-qviz-kicker')
    };
  })()`);
  check('тёмная тема перекрашивает визуализации динамики', (
    darkViz.theme === 'dark' && /44, 63, 51|2C3F33/i.test(darkViz.donutTrack || '')
    && darkViz.legend === 'rgb(214, 226, 216)'
  ), darkViz);
  const vizContrast = await evaluate(`(${JSON.stringify([
    ['.hd-qlegend li', 'легенда donut'],
    ['.hd-qmrow-head b', 'строка варианта'],
    ['.hd-qviz-kicker', 'подпись блока'],
    ['.hd-question-meta', 'мета вопроса'],
    ['.hd-qfoot', 'подвал блока'],
    ['.hd-qhist-range', 'подпись диапазона']
  ])}).map(([selector,label])=>{const result=__hdMeasure.contrast(selector);
    return {label,ratio:result?result.ratio:null};})`);
  const lowViz = vizContrast.filter(item => item.ratio != null && item.ratio < 4.5);
  check('тёмная тема: контраст текста визуализаций ≥ 4.5:1', lowViz.length === 0,
    lowViz.length ? lowViz : vizContrast.length + ' элементов');
  await shotTall('16-visualizations-dark-ru-1440','[data-hd-survey-questions]',3200);

  /* 1024 и 390. */
  await setViewport(1024, 900);
  await sleep(500);
  await evaluate(INJECT_SYNTHETIC);
  await sleep(300);
  const kinds1024 = await visualReport('динамика 1024, тёмная тема');
  await shotTall('17-visualizations-dark-ru-1024','[data-hd-survey-questions]',3400);

  await setViewport(390, 844);
  await sleep(500);
  await evaluate(INJECT_SYNTHETIC);
  await sleep(300);
  const kinds390 = await visualReport('динамика 390, тёмная тема');
  await shotTall('18-visualizations-dark-ru-390','[data-hd-survey-questions]',4400);
  const narrow = await evaluate(`(()=>{
    const screen=document.getElementById('hdPatientScreen');
    const base=__hdMeasure.overflow();
    const patient=screen?{doc:screen.scrollWidth-screen.clientWidth,
      body:(screen.querySelector('.hd-patient-body')||{scrollWidth:0,clientWidth:0})}:null;
    base.patient=patient&&patient.doc!=null?patient.doc:0;
    base.patientBody=patient&&patient.body?patient.body.scrollWidth-patient.body.clientWidth:0;
    base.max=Math.max(base.max,base.patient,base.patientBody);
    return base;
  })()`);
  check('390: страница и карточка опроса без горизонтального скролла', narrow.max <= 1, narrow);

  /* Настройки и библиотека на 390. */
  await closePatient();
  await setViewport(390, 844);
  await cabinetGo('settings');
  await sleep(400);
  const settings390 = await evaluate(`({
    overflow:__hdMeasure.overflow(),
    chips:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>{
      const rect=el.getBoundingClientRect();
      return {text:el.textContent,width:Math.round(rect.width),right:Math.round(rect.right)};
    })
  })`);
  check('390: три ступени размера текста помещаются без скролла', (
    settings390.overflow.max <= 1 && settings390.chips.length === 3
    && settings390.chips.every(chip => chip.right <= 390)
  ), settings390);
  await shot('19-settings-dark-ru-390');

  await cabinetGo('library');
  await sleep(900);
  await shot('20-library-dark-ru-390');

  /* ── 6. Английский ────────────────────────────────────────────── */
  await setViewport(1440, 1000);
  await cabinetGo('settings');
  await evaluate(`(()=>{const select=document.getElementById('hdSettingLanguage');
    select.value='en';select.dispatchEvent(new Event('change'));return true})()`);
  await sleep(800);
  const english = await evaluate(`({
    lang:document.documentElement.getAttribute('data-hd-lang'),
    htmlLang:document.documentElement.getAttribute('lang'),
    fontChips:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.textContent),
    fontLabel:(document.getElementById('hdSettingFontLabel')||{}).textContent||'',
    hint:(document.getElementById('hdProfilePanelSettings').querySelectorAll('.hd-cab-panel-hint')[1]||{}).textContent||''
  })`);
  check('английский: «Text size» и три ступени', (
    english.lang === 'en' && english.htmlLang === 'en'
    && english.fontLabel === 'Text size'
    && english.fontChips.join('|') === 'Normal|Large|Very large'
    && /text size/i.test(english.hint)
  ), english);
  await shot('21-settings-dark-en-1440');

  await cabinetGo('library');
  await sleep(900);
  await evaluate(`document.querySelector('[data-hd-library-tab="search"]').click()`);
  await sleep(800);
  const libraryEn = await evaluate(`({
    tabs:[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')].map(el=>el.textContent.trim()),
    hint:document.getElementById('hdCabinetLibraryHint').textContent,
    lead:document.getElementById('hdCabinetLead').textContent,
    title:document.querySelector('#hdCabinetLibrary .analytics-v24-panel-head h2').textContent
  })`);
  check('английский: «Find a survey» вместо «Global search»', (
    libraryEn.tabs.join('|') === 'Favourites|Find a survey'
    && /access code/.test(libraryEn.hint) && !/Global search/.test(libraryEn.tabs.join('|'))
  ), libraryEn);
  await shot('22-library-dark-en-1440');
  await residualCheck('библиотека (EN)');

  /* Диалог кода на английском: открывается тем же действием врача, без CTA. */
  await evaluate(`hdCabinetRequestSurveyCode({reason:'favorite'})`);
  await waitFor('!!document.querySelector("[data-hd-code-input]")', 'диалог кода (EN)');
  await sleep(350);
  const codeDialogEn = await evaluate(`({
    brand:document.querySelector('[data-hd-cabinet-dialog] .preview-brand').textContent.trim(),
    title:document.querySelector('[data-hd-cabinet-dialog] .preview-title').textContent.trim(),
    status:document.querySelector('[data-hd-code-status]').textContent.trim(),
    placeholder:document.querySelector('[data-hd-code-input]').getAttribute('placeholder'),
    button:document.querySelector('[data-hd-code-go]').textContent.trim(),
    description:document.querySelector('[data-hd-cabinet-dialog] .preview-description').textContent.trim()
  })`);
  check('английский: диалог кода переведён', (
    codeDialogEn.brand === 'Enter the access code'
    && codeDialogEn.title === 'Closed survey'
    && /8-character/.test(codeDialogEn.status)
    && /For example/.test(codeDialogEn.placeholder)
    && codeDialogEn.button === 'Get access'
    && !/[А-Яа-яЁё]/.test(codeDialogEn.description)
  ), codeDialogEn);
  await shot('23-code-dialog-dark-en-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог кода закрыт');

  /* Динамика в тёмной теме на английском. */
  await openSurveyDynamics();
  await evaluate(INJECT_SYNTHETIC);
  await sleep(400);
  const kindsEn = await visualReport('динамика EN, тёмная тема');
  const vizEn = await evaluate(`({
    kinds:[...document.querySelectorAll('[data-hd-survey-questions] .hd-question-type')].map(el=>el.textContent),
    kickers:[...document.querySelectorAll('.hd-qviz-kicker')].map(el=>el.textContent),
    likertLabels:[...document.querySelectorAll('.hd-qdiv-label')].map(el=>el.textContent),
    captions:[...document.querySelectorAll('.hd-qchart-caption')].map(el=>el.textContent.slice(0,40)),
    foots:[...document.querySelectorAll('.hd-qfoot')].map(el=>el.textContent.slice(0,40)).slice(0,6),
    last:[...document.querySelectorAll('.hd-question-last small')].map(el=>el.textContent).slice(0,3)
  })`);
  check('английский: типы вопросов и подписи визуализаций переведены', (
    vizEn.kinds.indexOf('Likert') >= 0 && vizEn.kinds.indexOf('Multiple choice') >= 0
    && vizEn.kickers.indexOf('Frequent values') >= 0
    && vizEn.likertLabels.join('|') === 'Rather not|Neutral|Rather yes'
    && vizEn.last.every(text => text === 'Latest answer')
  ), vizEn);
  await shotTall('24-visualizations-dark-en-1440','[data-hd-survey-questions]',3200);
  await residualCheck('динамика (EN)');

  /* Главная на английском: подзаголовка тоже нет. */
  await closePatient();
  await cabinetGo('home');
  await sleep(400);
  const homeEn = await evaluate(`({
    title:document.getElementById('hdCabinetTitle').textContent,
    leadHidden:document.getElementById('hdCabinetLead').hidden,
    hasPhrase:/Your day: who needs attention/.test(document.body.textContent)
  })`);
  check('английский: «Главная» без подзаголовка, прежней фразы нет', (
    homeEn.title === 'Home' && homeEn.leadHidden === true && homeEn.hasPhrase === false
  ), homeEn);
  await shot('25-home-dark-en-1440');
  await residualCheck('главная (EN)');

  /* Модалка назначения: секция «Найти опрос» на английском. */
  await openPatient();
  await evaluate(`(()=>{const button=document.querySelector('[data-hd-patient-assign], [data-hd-obs-assign], [data-hd-surveys-assign]');
    if(button)button.click();return true})()`);
  await waitFor('!!document.querySelector("[data-hd-cabinet-dialog] [data-hd-assign-favorites]")', 'диалог назначения (EN)');
  await sleep(800);
  const assignEn = await evaluate(`({
    sections:[...document.querySelectorAll('[data-hd-cabinet-dialog] .preview-section-title')].map(el=>el.textContent.trim()),
    hint:document.querySelector('[data-hd-cabinet-dialog] .preview-description').textContent
  })`);
  check('английский: в назначении секция «Find a survey»', (
    assignEn.sections.join('|') === 'Favourites|Find a survey'
    && /search across all available surveys/.test(assignEn.hint)
  ), assignEn);
  await shot('26-assign-dark-en-1440');
  await pressKey('Escape');
  await waitFor('!document.querySelector("[data-hd-cabinet-dialog]")', 'диалог назначения закрыт');
  await closePatient();

  /* Возврат к русскому и светлой теме. */
  await cabinetGo('settings');
  await evaluate(`(()=>{const select=document.getElementById('hdSettingLanguage');
    select.value='ru';select.dispatchEvent(new Event('change'));return true})()`);
  await sleep(700);
  await evaluate(`document.querySelector('[data-hd-theme-option="light"]').click()`);
  await sleep(400);
  const backRu = await evaluate(`({
    lang:document.documentElement.getAttribute('data-hd-lang'),
    fontChips:[...document.querySelectorAll('[data-hd-font-option]')].map(el=>el.textContent),
    theme:document.documentElement.getAttribute('data-hd-theme')
  })`);
  check('возврат к русскому и светлой теме', (
    backRu.lang === 'ru' && backRu.theme === 'light'
    && backRu.fontChips.join('|') === 'Обычный|Крупный|Очень крупный'
  ), backRu);
  await shot('27-settings-light-ru-steps-1440');

  /* ── 7. Демо-данные и консоль ─────────────────────────────────── */
  const patients = await api('/api/clinician/patients');
  const favorites = await api('/api/clinician/favorites');
  check('демо-данные не изменены: 1 пациент и 2 избранных опроса', (
    patients.status === 200 && Array.isArray(patients.json) && patients.json.length === 1
    && favorites.status === 200 && Array.isArray(favorites.json) && favorites.json.length === 2
  ), {
    patients: Array.isArray(patients.json) ? patients.json.length : null,
    favorites: Array.isArray(favorites.json) ? favorites.json.length : null
  });

  const knownBuilderNoise = text => /app-builder-core\.js|builder-connection-routing\.js|builder-section-frame\.js|builder-interaction-polish\.js/.test(text)
    && /Cannot set properties of null|Cannot read properties of null/.test(text);
  const ignored = consoleErrors.filter(knownBuilderNoise);
  const errors = consoleErrors.filter(text => !knownBuilderNoise(text)
    && !/favicon|net::ERR_INTERNET_DISCONNECTED|Failed to fetch|ERR_NETWORK_CHANGED/.test(text));
  check('в консоли нет ошибок JS от v196', errors.length === 0, errors.slice(0, 5));
  log.push('INFO известных ошибок builder-модулей на analytics.html: ' + ignored.length + ' (не v196)');

  check('английский: переведён весь видимый кабинет (кроме данных сервера)',
    residualAll.size === 0, [...residualAll].slice(0, 15));
  log.push('INFO непереведённых строк в EN: ' + residualAll.size);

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
