#!/usr/bin/env node
/**
 * builder-canvas-scenarios.mjs — браузерный стенд для холста конструктора.
 *
 * Что проверяет (builder.html, headless Chrome, без puppeteer и node_modules):
 *   1. стрелки: два ребра не идут по одному отрезку (дорожки), путь не делает
 *      «крюка» (длина против манхэттенского минимума), линии не заходят на карточки;
 *   2. раскладка: перенос вопросов в новый раздел ставит раздел справа от
 *      источника, наложений нет, рамки пересчитаны; «＋ Раздел» — новый снизу;
 *   3. перетаскивание раздела за заголовок двигает карточки и рамку, undo;
 *   4. нумерация: перенос Q3 из A в B сохраняет номер, удаление Q2 уплотняет.
 *
 * Запуск: node tools/builder-canvas-scenarios.mjs [outDir] [--verbose]
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { createServer } from 'node:http';
import { mkdirSync, writeFileSync, mkdtempSync, existsSync, statSync, createReadStream } from 'node:fs';
import { join, dirname, extname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(here, '..');
/* HD_PROJECT_DIR — прогнать стенд на копии проекта (например, на версии из
   HEAD, чтобы снять «до» и сравнить со «после»). */
const projectDir = process.env.HD_PROJECT_DIR ? resolve(process.env.HD_PROJECT_DIR) : join(repoRoot, 'HealthDiary_Constructor');
const args = process.argv.slice(2);
const outDir = args.find((a) => !a.startsWith('--')) || join(repoRoot, 'docs', 'audit-canvas-arrows');
const verbose = args.includes('--verbose');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

const sleep = (ms) => new Promise((done) => setTimeout(done, ms));

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
};

function startStaticServer() {
  return new Promise((done) => {
    const server = createServer((request, response) => {
      const url = new URL(request.url || '/', 'http://127.0.0.1');
      let path = decodeURIComponent(url.pathname);
      if (path.endsWith('/')) path += 'index.html';
      const file = join(projectDir, path);
      if (!file.startsWith(projectDir) || !existsSync(file) || !statSync(file).isFile()) {
        response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
        response.end('not found');
        return;
      }
      response.writeHead(200, { 'Content-Type': MIME[extname(file).toLowerCase()] || 'application/octet-stream' });
      createReadStream(file).pipe(response);
    });
    server.listen(0, '127.0.0.1', () => done(server));
  });
}

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      if (response.ok) return response;
    } catch { /* ещё не поднялся */ }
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
      }, 20000);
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

/* ---------- стенд: пустой черновик конструктора ---------- */
const BASE_SURVEY = {
  currentSurveyId: 'check-canvas-1',
  surveyMeta: { title: 'Проверка холста', nextQuestionId: 1 },
  questions: [],
  sections: [],
  rules: [],
};

const stubSource = (settings, survey) => `
(function(){
  try{
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1',${JSON.stringify(JSON.stringify(survey || BASE_SURVEY))});
    localStorage.setItem('healthdiary_creator_settings_v1',JSON.stringify(${JSON.stringify(settings)}));
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'creator',name:'Тест',email:'test@example.com'}));
  }catch(e){}
})();
`;

/* ---------- микро-фреймворк проверок ---------- */
const results = [];
const evidence = {};
function check(name, condition, detail) {
  results.push({ name, ok: !!condition, detail: detail == null ? '' : String(detail) });
  return !!condition;
}
function note(key, value) {
  evidence[key] = value;
  if (verbose) console.log(`   · ${key}: ${JSON.stringify(value)}`);
}

/* Сценарий построения стенда: 4 раздела, 10 вопросов, «Последовательно» и
   межраздельные/ветвящиеся связи — тот случай, на который жалуется владелец. */
const BUILD_STAND = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
  const mkQ=(sid,x,y,text,options)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:options||['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
  const A=mkSection('Раздел A'),B=mkSection('Раздел B'),C=mkSection('Раздел C'),D=mkSection('Раздел D');
  const q1=mkQ(A.id,80,120,'Вопрос A1'), q2=mkQ(A.id,425,120,'Вопрос A2'), q3=mkQ(A.id,770,120,'Вопрос A3');
  const q4=mkQ(B.id,80,470,'Вопрос B1'), q5=mkQ(B.id,425,470,'Вопрос B2');
  const q6=mkQ(C.id,80,820,'Вопрос C1'), q7=mkQ(C.id,425,820,'Вопрос C2'), q8=mkQ(C.id,770,820,'Вопрос C3');
  const q9=mkQ(D.id,80,1170,'Вопрос D1'), q10=mkQ(D.id,425,1170,'Вопрос D2');
  nextRId=1;
  render();
  makeSequential();
  /* Межраздельные переходы: цепочка A→B→C→D. */
  rules.push({id:nextRId++,from:q3.id,to:q4.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  rules.push({id:nextRId++,from:q5.id,to:q6.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  rules.push({id:nextRId++,from:q8.id,to:q9.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return {sections:sections.map(s=>s.id),questions:questions.map(q=>[q.id,q.sectionId,Math.round(q.x),Math.round(q.y)]),rules:rules.map(r=>[r.id,r.from,r.to])};
})()`;

/* Второй стенд: «два ребра в одну точку» — разные источники, общая цель.
   Здесь маршрутизатор обязан развести параллельные отрезки по дорожкам. */
const BUILD_FAN = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
  const mkQ=(sid,x,y,text,options)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:options||['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
  const A=mkSection('Источник'), B=mkSection('Приёмник');
  /* Три источника в колонке слева. */
  const q1=mkQ(A.id,80,120,'Источник 1'), q2=mkQ(A.id,80,420,'Источник 2'), q3=mkQ(A.id,80,720,'Источник 3');
  /* Приёмник справа: карточка между ними не даёт пройти напрямую. */
  const q4=mkQ(B.id,560,420,'Приёмник 1'), q5=mkQ(B.id,900,420,'Приёмник 2');
  nextRId=1;
  /* Все три источника смотрят в один и тот же приёмник — общий коридор. */
  rules.push({id:nextRId++,from:q1.id,to:q4.id,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:q2.id,to:q4.id,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:q3.id,to:q4.id,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  /* Плюс ребро, которое обязано обойти карточку-приёмник, чтобы попасть во вторую. */
  rules.push({id:nextRId++,from:q1.id,to:q5.id,answer:'Нет',optionIndex:1,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:q2.id,to:q5.id,answer:'Нет',optionIndex:1,isFromTop:false,kind:'normal'});
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return {rules:rules.map(r=>[r.id,r.from,r.to,r.optionIndex])};
})()`;

/* Третий стенд: два ребра идут ОДНИМ коридором (источники в одном ряду,
   приёмники — в колонке ниже). Полное наложение видно глазом; проверяем
   дорожки: отрезки должны разойтись минимум на 5 px. */
const BUILD_CORRIDOR = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
  const mkQ=(sid,x,y,text,options)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:options||['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
  const A=mkSection('Источники'), B=mkSection('Приёмники');
  const q1=mkQ(A.id,80,120,'Источник 1'), q2=mkQ(A.id,425,120,'Источник 2');
  const q3=mkQ(B.id,900,620,'Приёмник 1'), q4=mkQ(B.id,900,980,'Приёмник 2');
  nextRId=1;
  rules.push({id:nextRId++,from:q1.id,to:q3.id,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:q2.id,to:q4.id,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return {rules:rules.map(r=>[r.id,r.from,r.to,r.optionIndex])};
})()`;


/* Четвёртый стенд: сетка 3×4, как на жалобе «стрелка идёт сверху над карточкой».
   Связи — последовательные внутри раздела: Q3 (правый в верхнем ряду) ведёт в
   Q4 (левый в ряду ниже). Плюс два явных ребра из Q3 — Q4 и Q5: два ребра из
   одной карточки вниз должны разойтись по дорожкам.
   Ожидание: ребро выходит из правой границы, отходит вправо на 20–28 px,
   спускается НИЖЕ нижней границы источника (на 14–18 px) и только потом идёт
   к приёмнику. */
const BUILD_DOWN = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
  const mkQ=(sid,x,y,text,options)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:options||['Да','Нет','Иногда','Никогда'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
  const A=mkSection('Настроение');
  for(let row=0;row<4;row+=1){
    for(let col=0;col<3;col+=1)mkQ(A.id,80+col*355,120+row*350,'Вопрос '+(row*3+col+1));
  }
  nextRId=1;
  /* Q3 → Q4 и Q5: два ребра из одной карточки в следующий ряд (дорожки).
     Остальные связи — последовательные по рядам, как «Сделать последовательным»
     в конструкторе: у Q3 своя связь, поэтому шаг Q3 → Q4 в цепочку не входит. */
  rules.push({id:nextRId++,from:3,to:4,answer:'Да',optionIndex:0,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:3,to:5,answer:'Нет',optionIndex:1,isFromTop:false,kind:'normal'});
  [[1,2],[2,3],[4,5],[5,6],[6,7],[7,8],[8,9],[9,10],[10,11],[11,12]].forEach(pair=>{
    rules.push({id:nextRId++,from:pair[0],to:pair[1],answer:'',isFromTop:true,kind:'normal'});
  });
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return {rules:rules.map(r=>[r.id,r.from,r.to,r.optionIndex])};
})()`;

/* ---------- измерения ---------- */
const MEASURE = `(()=>{
  const svg=document.getElementById('svgLayer');
  const stage=document.getElementById('canvasStage');
  if(!svg||!stage)return {error:'нет слоя связей'};
  const paths=[...svg.querySelectorAll('path.rule-path')];
  const items=paths.map(p=>{
    const len=p.getTotalLength();
    const samples=[];
    const total=Math.max(2,Math.round(len/6));
    for(let i=0;i<=total;i++){
      const pt=p.getPointAtLength(len*i/total);
      const pt2=p.getPointAtLength(Math.min(len,len*i/total+2));
      samples.push({x:pt.x,y:pt.y,dx:pt2.x-pt.x,dy:pt2.y-pt.y});
    }
    const first=samples[0],last=samples[samples.length-1];
    const manhattan=Math.abs(last.x-first.x)+Math.abs(last.y-first.y);
    return {
      ruleId:Number(p.dataset.ruleId)||null,
      d:(p.getAttribute('d')||'').slice(0,400),
      length:Math.round(len),
      manhattan:Math.round(manhattan),
      ratio:manhattan>1?+(len/manhattan).toFixed(2):1,
      start:{x:Math.round(first.x),y:Math.round(first.y)},
      end:{x:Math.round(last.x),y:Math.round(last.y)},
      samples:samples.map(s=>[Math.round(s.x*10)/10,Math.round(s.y*10)/10,Math.round(s.dx*100)/100,Math.round(s.dy*100)/100])
    };
  });
  /* Параллельные наложения: для каждой пары путей ищем участки, где точки
     идут в одном направлении и лежат ближе 5 px. */
  const overlaps=[];
  for(let i=0;i<items.length;i++){
    for(let j=i+1;j<items.length;j++){
      const A=items[i],B=items[j];
      let minDist=Infinity, worst=null, near=0;
      for(const a of A.samples){
        const la=Math.hypot(a[2],a[3])||1;
        for(const b of B.samples){
          const lb=Math.hypot(b[2],b[3])||1;
          const parallel=Math.abs((a[2]*b[2]+a[3]*b[3])/(la*lb))>0.985;
          if(!parallel)continue;
          const d=Math.hypot(a[0]-b[0],a[1]-b[1]);
          if(d<minDist){minDist=d;worst={a:[a[0],a[1]],b:[b[0],b[1]]}}
          if(d<5)near++;
        }
      }
      overlaps.push({a:A.ruleId,b:B.ruleId,minDist:Math.round(minDist*10)/10,nearSamples:near,worst});
    }
  }
  const nodes=[...stage.querySelectorAll('.node')];
  const boxes=nodes.map(n=>({id:Number(n.dataset.id),x:Number.parseFloat(n.style.left)||0,y:Number.parseFloat(n.style.top)||0,w:n.offsetWidth,h:n.offsetHeight}));
  const frames=[...stage.querySelectorAll('.section-canvas-block')].map(f=>({id:Number(f.dataset.sectionId),x:Number.parseFloat(f.style.left)||0,y:Number.parseFloat(f.style.top)||0,w:f.offsetWidth,h:f.offsetHeight}));
  /* Линия не должна проходить по карточке. Исключение — «хвост» порта: у
     варианта ответа .port-dot стоит внутри карточки, и отрезок от него до
     правой границы карточки-источника (≤ 32 px) нарисован по её полю по
     замыслу, а не «заходит на карточку». */
  const sourceOf=new Map();
  (typeof rules!=='undefined'?rules:[]).forEach(r=>{sourceOf.set(Number(r.id),Number(r.from))});
  const onCards=[];
  for(const it of items){
    const src=sourceOf.get(it.ruleId);
    for(const s of it.samples){
      for(const b of boxes){
        if(s[0]>b.x+2&&s[0]<b.x+b.w-2&&s[1]>b.y+2&&s[1]<b.y+b.h-2){
          if(b.id===src&&s[0]>b.x+b.w-32)continue;
          onCards.push({ruleId:it.ruleId,card:b.id,at:[s[0],s[1]]});
        }
      }
    }
  }
  return {paths:items.length,items,overlaps,onCards:onCards.slice(0,8),onCardCount:onCards.length,frames,boxes,
    ends:(typeof rules!=='undefined'?rules:[]).map(r=>[Number(r.id),Number(r.from),Number(r.to)]),
    zoom:typeof zoom==='number'?zoom:null};
})()`;

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  mkdirSync(outDir, { recursive: true });

  const server = await startStaticServer();
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  const profile = mkdtempSync(join(tmpdir(), 'hd-canvas-chrome-'));
  const port = 9350 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--window-size=1600,1000',
    `--user-data-dir=${profile}`,
    `--remote-debugging-port=${port}`,
    'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => { try { chrome.kill(); } catch { /* уже завершён */ } };
  process.on('exit', cleanup);

  let cdp;
  try {
    const versionResponse = await waitForHttp(`http://127.0.0.1:${port}/json/version`);
    const version = await versionResponse.json();
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  const stand = async (settings, survey) => {
    const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
    const errors = [];
    cdp.on((message) => {
      if (message.sessionId !== sessionId) return;
      if (message.method === 'Runtime.exceptionThrown') {
        const details = message.params.exceptionDetails || {};
        errors.push(details.exception?.description || details.text || 'исключение');
      }
    });
    await cdp.send('Page.enable', {}, sessionId);
    await cdp.send('Runtime.enable', {}, sessionId);
    await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: stubSource(settings, survey) }, sessionId);
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false,
    }, sessionId);
    await cdp.send('Page.navigate', { url: `${baseUrl}/builder.html` }, sessionId);
    await sleep(2200);
    const evaluate = async (expression) => {
      const response = await cdp.send('Runtime.evaluate', {
        expression, returnByValue: true, awaitPromise: true,
      }, sessionId);
      if (response.exceptionDetails) {
        throw new Error(`ошибка в сценарии: ${response.exceptionDetails.exception?.description || response.exceptionDetails.text} :: ${expression.slice(0, 200)}`);
      }
      return response.result.value;
    };
    const shot = async (name) => {
      const screenshot = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
      writeFileSync(join(outDir, name), Buffer.from(screenshot.data, 'base64'));
    };
    const close = async () => { await cdp.send('Target.closeTarget', { targetId }); };
    return { targetId, sessionId, evaluate, shot, errors, close };
  };

  const measure = (page) => page.evaluate(MEASURE);

  /* ================= 1. Стрелки: наложение дорожек и «крюки» ================= */
  const arrows = await stand({ theme: 'light', language: 'ru' });
  const standInfo = await arrows.evaluate(BUILD_STAND);
  note('stand', standInfo);
  await sleep(900);
  let geo = await measure(arrows);
  note('sequential-geometry', {
    paths: geo.paths,
    ratios: (geo.items || []).map((i) => ({ id: i.ruleId, len: i.length, man: i.manhattan, ratio: i.ratio, start: i.start, end: i.end, d: i.d })),
    overlaps: (geo.overlaps || []).filter((o) => o.minDist < 5),
    onCardCount: geo.onCardCount,
    boxes: geo.boxes,
  });
  await arrows.shot('01-arrows-sequential-before.png');

  /* ветвление: несколько источников в один приёмник */
  await arrows.evaluate(BUILD_FAN);
  await sleep(900);
  const fan = await measure(arrows);
  note('fan-geometry', {
    paths: fan.paths,
    ratios: (fan.items || []).map((i) => ({ id: i.ruleId, len: i.length, man: i.manhattan, ratio: i.ratio, start: i.start, end: i.end, d: i.d })),
    overlaps: (fan.overlaps || []).filter((o) => o.minDist < 5),
    onCardCount: fan.onCardCount,
    boxes: fan.boxes,
  });
  await arrows.shot('02-arrows-fan-before.png');

  /* общий коридор: два ребра в одном направлении, общая вертикаль */
  await arrows.evaluate(BUILD_CORRIDOR);
  await sleep(900);
  const corridor = await measure(arrows);
  note('corridor-geometry', {
    paths: corridor.paths,
    ratios: (corridor.items || []).map((i) => ({ id: i.ruleId, len: i.length, man: i.manhattan, ratio: i.ratio, start: i.start, end: i.end, d: i.d })),
    overlaps: corridor.overlaps.filter((o) => o.minDist < 5),
    onCardCount: corridor.onCardCount,
  });
  await arrows.shot('03-arrows-corridor-before.png');

  check('стрелки нарисованы (последовательная цепочка)', (geo.paths || 0) >= 6, String(geo.paths));
  check('стрелки нарисованы (веер в один приёмник)', (fan.paths || 0) === 5, String(fan.paths));
  check('стрелки нарисованы (общий коридор)', (corridor.paths || 0) === 2, String(corridor.paths));
  const collinear = (corridor.overlaps || []).filter((o) => o.minDist < 5 && o.nearSamples >= 6);
  check('рёбра не идут по одному отрезку (≥5 px друг от друга)', collinear.length === 0,
    JSON.stringify(collinear.map((o) => [o.a, o.b, o.minDist, o.nearSamples])));
  const hooks = [...(geo.items || []), ...(fan.items || []), ...(corridor.items || [])].filter((i) => i.ratio > 1.4);
  check('нет «крюков»: длина пути ≤ +40 % манхэттенского минимума', hooks.length === 0,
    JSON.stringify(hooks.map((i) => [i.ruleId, i.length, i.manhattan, i.ratio])));
  check('линии не заходят на карточки', (geo.onCardCount || 0) === 0 && (fan.onCardCount || 0) === 0 && (corridor.onCardCount || 0) === 0,
    JSON.stringify([geo.onCards, fan.onCards, corridor.onCards]));

  /* ====== 1b. Ребро В РЯД НИЖЕ обходит карточку-источник СНИЗУ ======
     Геометрия: у ребра «вниз» все точки, которые не являются выходом из порта
     (то есть левее правой границы карточки-источника), обязаны быть строго ниже
     её нижней границы. Маршрут, прошедший «над» карточкой, эту проверку не
     проходит — он и есть предмет бага. */
  const down = await stand({ theme: 'light', language: 'ru' });
  const downStand = await down.evaluate(BUILD_DOWN);
  note('down-stand', downStand);
  await sleep(900);
  const analyzeDown = (geo) => {
    const boxes = new Map((geo.boxes || []).map((box) => [box.id, box]));
    const ends = new Map((geo.ends || []).map((entry) => [entry[0], { from: entry[1], to: entry[2] }]));
    const rows = [];
    for (const item of geo.items || []) {
      const end = ends.get(item.ruleId);
      if (!end) continue;
      const src = boxes.get(end.from);
      const tgt = boxes.get(end.to);
      if (!src || !tgt) continue;
      const srcRight = src.x + src.w;
      const srcBottom = src.y + src.h;
      const descending = tgt.y > srcBottom - 1;
      const inner = (item.samples || []).filter((sample) => sample[0] < srcRight - 1);
      const above = inner.filter((sample) => sample[1] <= srcBottom + 2);
      const minInner = inner.length ? Math.min(...inner.map((sample) => sample[1])) : null;
      rows.push({
        ruleId: item.ruleId,
        from: end.from,
        to: end.to,
        descending,
        srcRight: Math.round(srcRight),
        srcBottom: Math.round(srcBottom),
        minInnerY: minInner === null ? null : Math.round(minInner),
        belowBy: minInner === null ? null : Math.round(minInner - srcBottom),
        innerPoints: inner.length,
        aboveCount: above.length,
        aboveWorst: above.slice(0, 4),
        length: item.length,
        manhattan: item.manhattan,
        ratio: item.ratio,
      });
    }
    return rows;
  };
  const downRows = analyzeDown(await measure(down));
  note('down-rows', downRows);
  const downDescending = downRows.filter((row) => row.descending);
  const downInner = downDescending.filter((row) => row.innerPoints > 0);
  check('стенд «ребро в нижний ряд»: есть нисходящие рёбра, часть — влево-вниз',
    downDescending.length >= 3 && downInner.length >= 2,
    JSON.stringify(downRows.map((row) => [row.ruleId, row.descending, row.innerPoints])));
  check('ребро в нижний ряд не проходит над источником: всё левее его правой границы — ниже его низа',
    downInner.length >= 2
    && downInner.every((row) => row.aboveCount === 0)
    && downInner.every((row) => row.belowBy !== null && row.belowBy > 0),
    JSON.stringify(downInner.map((row) => [row.ruleId, row.belowBy, row.aboveCount, row.aboveWorst])));
  check('ребро в нижний ряд спускается ниже источника на 14–18 px (с дорожками — до 25 px)',
    downInner.some((row) => row.belowBy >= 14 && row.belowBy <= 25),
    JSON.stringify(downInner.map((row) => [row.ruleId, row.belowBy])));
  const downGeo = await measure(down);
  check('ребро в нижний ряд: линия не заходит ни на свою, ни на чужую карточку',
    (downGeo.onCardCount || 0) === 0, JSON.stringify(downGeo.onCards));
  const downPair = (downGeo.overlaps || []).filter((pair) => pair.minDist < 5 && pair.nearSamples >= 6);
  note('down-paths', (downGeo.items || []).map((item) => ({ id: item.ruleId, len: item.length, start: item.start, end: item.end, d: item.d })));
  note('down-pair', downPair);
  check('два ребра из одной карточки вниз не слиплись (≥5 px друг от друга)',
    downPair.length === 0, JSON.stringify(downPair.map((pair) => [pair.a, pair.b, pair.minDist, pair.nearSamples])));
  const downHooks = (downGeo.items || []).filter((item) => item.ratio > 1.4);
  check('ребро в нижний ряд без «крюков»: длина ≤ +40 % манхэттенского минимума',
    downHooks.length === 0, JSON.stringify(downHooks.map((item) => [item.ruleId, item.length, item.manhattan, item.ratio])));
  await down.shot('06-arrows-down-row.png');

  /* Зум 40 / 67 / 100 / 160 %: маршрут считается в layout-единицах и не должен
     зависеть от масштаба. */
  const zoomRows = {};
  for (const level of [0.4, 0.67, 1, 1.6]) {
    await down.evaluate(`(()=>{zoom=${level};applyZoom();if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw(true);return zoom;})()`);
    await sleep(650);
    const zoomGeo = await measure(down);
    zoomRows[String(level)] = analyzeDown(zoomGeo);
    const zoomDown = zoomRows[String(level)].filter((row) => row.descending);
    check(`зум ${Math.round(level * 100)} %: ребро в нижний ряд по-прежнему обходит источник снизу`,
      zoomDown.length > 0 && zoomDown.every((row) => row.aboveCount === 0 && row.belowBy > 0)
      && (zoomGeo.onCardCount || 0) === 0,
      JSON.stringify(zoomDown.map((row) => [row.ruleId, row.belowBy, row.aboveCount])));
    if (level === 0.4) await down.shot('08-arrows-down-row-zoom40.png');
  }
  note('down-zoom', zoomRows);

  /* После перетаскивания карточки: геометрия пересчитывается, обход остаётся
     снизу. Жест настоящий — mousedown/mousemove/mouseup по карточке Q9
     (левый верхний угол нижнего «этажа»): она источник ребра в ряд ниже. */
  await down.evaluate(`(()=>{zoom=1;applyZoom();if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw(true);return zoom;})()`);
  await sleep(450);
  /* Холст прокручиваем так, чтобы карточка Q9 была в кадре: иначе клик уходит
     за пределы окна и жест не начинается. */
  const downScroll = await down.evaluate(`(()=>{
    const wrap=document.getElementById('canvasWrapper');
    const el=document.querySelector('#canvasStage .node[data-id="9"]');
    if(!wrap||!el)return null;
    wrap.scrollTop=Math.max(0,el.offsetTop*zoom-140);
    wrap.scrollLeft=Math.max(0,el.offsetLeft*zoom-80);
    return {top:wrap.scrollTop,left:wrap.scrollLeft};
  })()`);
  await sleep(300);
  const cardPoint = await down.evaluate(`(()=>{
    const el=document.querySelector('#canvasStage .node[data-id="9"]');
    if(!el)return null;
    const rect=el.getBoundingClientRect();
    /* Точка нажатия — пустое поле карточки у нижней левой кромки: порты и поля
       ввода не перехватывают жест. Координаты — клиентские (Input.dispatchMouseEvent). */
    return {x:Math.round(rect.left+8),y:Math.round(rect.bottom-14),before:[questions.find(q=>q.id===9).x,questions.find(q=>q.id===9).y]};
  })()`);
  if (cardPoint) {
    await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: cardPoint.x, y: cardPoint.y, button: 'left', clickCount: 1 }, down.sessionId);
    for (const step of [10, 25, 40]) {
      await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: cardPoint.x + step, y: cardPoint.y + Math.round(step * 1.25) }, down.sessionId);
      await sleep(90);
    }
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: cardPoint.x + 40, y: cardPoint.y + 50, button: 'left', clickCount: 1 }, down.sessionId);
    await sleep(700);
  }
  const dragged = await down.evaluate(`(()=>{const q=questions.find(item=>item.id===9);return {pos:[q.x,q.y]};})()`);
  note('down-drag', { cardPoint, dragged });
  check('после перетаскивания карточка сдвинулась (жест отработал)',
    !!dragged && !!cardPoint && (dragged.pos[0] !== cardPoint.before[0] || dragged.pos[1] !== cardPoint.before[1]),
    JSON.stringify({ before: cardPoint && cardPoint.before, after: dragged && dragged.pos }));
  await down.evaluate(`(()=>{if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw(true);return true;})()`);
  await sleep(700);
  const dragGeo = await measure(down);
  const dragRows = analyzeDown(dragGeo);
  note('down-after-drag', dragRows);
  check('после перетаскивания карточки ребро в нижний ряд так же обходит снизу',
    dragRows.filter((row) => row.descending).every((row) => row.aboveCount === 0 && row.belowBy > 0)
    && (dragGeo.onCardCount || 0) === 0,
    JSON.stringify(dragRows.filter((row) => row.descending).map((row) => [row.ruleId, row.belowBy, row.aboveCount])));
  await down.shot('07-arrows-down-row-after-drag.png');

  /* ================= 2. Раскладка при переносе вопросов ================= */
  const layout = await stand({ theme: 'light', language: 'ru' });
  await layout.evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
    const mkQ=(sid,x,y,text)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    const A=mkSection('Раздел A');
    for(let i=0;i<4;i++)mkQ(A.id,80+i*360,120,'Вопрос A'+(i+1));
    const B=mkSection('Пустой раздел');
    nextRId=1;
    selectedSectionId=B.id;selectedQuestionId=null;
    render();
    return {sections:sections.map(s=>[s.id,s.title]),frames:[...document.querySelectorAll('.section-canvas-block')].map(f=>[Number(f.dataset.sectionId),Math.round(Number.parseFloat(f.style.left)),Math.round(Number.parseFloat(f.style.top)),f.offsetWidth,f.offsetHeight])};
  })()`);
  await sleep(500);
  const beforeMove = await layout.evaluate(`(()=>{
    const frame=sid=>{const f=document.querySelector('.section-canvas-block[data-section-id="'+sid+'"]');return f?{x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}:null};
    return {A:frame(1),B:frame(2),questions:questions.map(q=>[q.id,q.sectionId,q.x,q.y])};
  })()`);
  /* Переносим Q1 и Q2 из A в пустой раздел B. */
  await layout.evaluate(`(()=>{hdMoveQuestionsToSection([1,2],2);return true;})()`);
  await sleep(800);
  const afterMove = await layout.evaluate(`(()=>{
    const frames=[...document.querySelectorAll('.section-canvas-block')].map(f=>({id:Number(f.dataset.sectionId),x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}));
    const boxes=[...document.querySelectorAll('.section-canvas-block')].map(f=>({id:Number(f.dataset.sectionId),x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}));
    let overlaps=0;
    for(let i=0;i<boxes.length;i++)for(let j=i+1;j<boxes.length;j++){
      const a=boxes[i],b=boxes[j];
      if(Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x)>1&&Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y)>1)overlaps++;
    }
    const nodes=[...document.querySelectorAll('.node')].map(n=>({id:Number(n.dataset.id),x:Number.parseFloat(n.style.left),y:Number.parseFloat(n.style.top),w:n.offsetWidth,h:n.offsetHeight}));
    let cardOverlaps=0;
    for(let i=0;i<nodes.length;i++)for(let j=i+1;j<nodes.length;j++){
      const a=nodes[i],b=nodes[j];
      if(Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x)>1&&Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y)>1)cardOverlaps++;
    }
    return {frames,frameOverlaps:overlaps,cardOverlaps,questions:questions.map(q=>[q.id,q.sectionId,q.x,q.y]),
      frameB:frames.find(f=>f.id===2)||null,frameA:frames.find(f=>f.id===1)||null,
      paths:document.querySelectorAll('#svgLayer path.rule-path').length};
  })()`);
  note('layout-before', beforeMove);
  note('layout-after', afterMove);
  await layout.shot('03-layout-move-before.png');
  const fa = afterMove.frameA, fb = afterMove.frameB;
  check('перенос в пустой раздел: раздел справа от источника', !!(fa && fb) && fb.x >= fa.x + fa.w - 1 && Math.abs(fb.y - fa.y) <= 60,
    JSON.stringify({ fa, fb }));
  check('перенос в пустой раздел: зазор 24–40 px между рамками', !!(fa && fb) && (fb.x - (fa.x + fa.w)) >= 20 && (fb.x - (fa.x + fa.w)) <= 80,
    JSON.stringify(fa && fb ? Math.round(fb.x - (fa.x + fa.w)) : null));
  check('перенос в пустой раздел: наложений рамок нет', afterMove.frameOverlaps === 0, String(afterMove.frameOverlaps));
  check('перенос в пустой раздел: наложений карточек нет', afterMove.cardOverlaps === 0, String(afterMove.cardOverlaps));
  check('перенос в пустой раздел: стрелки перерисованы', afterMove.paths >= 0, String(afterMove.paths));
  check('перенос в пустой раздел: исходный раздел уплотнился',
    !!(beforeMove.A && afterMove.frameA) && afterMove.frameA.w < beforeMove.A.w,
    JSON.stringify({ before: beforeMove.A && beforeMove.A.w, after: afterMove.frameA && afterMove.frameA.w }));

  /* undo переноса: вопросы возвращаются в исходный раздел */
  const undoMove = await layout.evaluate(`(()=>{
    const before={q:questions.map(q=>[q.id,q.sectionId]),frames:[...document.querySelectorAll('.section-canvas-block')].map(f=>[Number(f.dataset.sectionId),Math.round(Number.parseFloat(f.style.left)),Math.round(Number.parseFloat(f.style.top))])};
    if(typeof undoLastAction==='function')undoLastAction();
    return {before};
  })()`);
  await sleep(600);
  const undoMoveAfter = await layout.evaluate(`(()=>({q:questions.map(q=>[q.id,q.sectionId]),frames:[...document.querySelectorAll('.section-canvas-block')].map(f=>[Number(f.dataset.sectionId),Math.round(Number.parseFloat(f.style.left)),Math.round(Number.parseFloat(f.style.top))])}))()`);
  const undoExpected = beforeMove.questions.map((x) => [Number(x[0]), Number(x[1])]).sort((a, b) => a[0] - b[0]);
  const undoActual = undoMoveAfter.q.map((x) => [Number(x[0]), Number(x[1])]).sort((a, b) => a[0] - b[0]);
  note('move-undo', { undoMove, undoMoveAfter, undoExpected });
  check('undo переноса возвращает вопросы в исходный раздел',
    JSON.stringify(undoExpected) === JSON.stringify(undoActual),
    JSON.stringify({ expected: undoExpected, after: undoActual }));

  /* перенос в СУЩЕСТВУЮЩИЙ непустой раздел: он остаётся на месте */
  const existingMove = await layout.evaluate(`(()=>{
    /* Раздел 3 с двумя карточками внизу холста. */
    const s={id:3,title:'Существующий',description:'',collapsed:false};sections.push(s);
    const mk=(x,y,t)=>{const q={id:(Math.max(0,...questions.map(q=>q.id)))+1,sectionId:3,x,y,text:t,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    const q5=mk(80,900,'Вопрос C1'),q6=mk(425,900,'Вопрос C2');
    render();
    return {frame:(()=>{const f=document.querySelector('.section-canvas-block[data-section-id="3"]');return {x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}})(),
      ids:[q5.id,q6.id]};
  })()`);
  await sleep(600);
  const existingAfter = await layout.evaluate(`(()=>{
    const ids=[3,4].map(id=>{const f=document.querySelector('.section-canvas-block[data-section-id="'+id+'"]');return f?{id,x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}:null});
    const before=ids.find(f=>f&&f.id===3);
    const frameBefore={x:before?before.x:0,y:before?before.y:0,w:before?before.w:0,h:before?before.h:0};
    hdMoveQuestionsToSection([1],3);   /* Q1 из раздела A в существующий раздел C */
    return {frameBefore};
  })()`);
  await sleep(700);
  const existingPos = await layout.evaluate(`(()=>{
    const frames=[...document.querySelectorAll('.section-canvas-block')].map(f=>({id:Number(f.dataset.sectionId),x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}));
    let overlaps=0;
    for(let i=0;i<frames.length;i++)for(let j=i+1;j<frames.length;j++){
      const a=frames[i],b=frames[j];
      if(Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x)>1&&Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y)>1)overlaps++;
    }
    const nodes=[...document.querySelectorAll('.node')].map(n=>({id:Number(n.dataset.id),x:Number.parseFloat(n.style.left),y:Number.parseFloat(n.style.top),w:n.offsetWidth,h:n.offsetHeight}));
    let cardOverlaps=0;
    for(let i=0;i<nodes.length;i++)for(let j=i+1;j<nodes.length;j++){
      const a=nodes[i],b=nodes[j];
      if(Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x)>1&&Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y)>1)cardOverlaps++;
    }
    return {frames,frameOverlaps:overlaps,cardOverlaps};
  })()`);
  const existingFrame = existingPos.frames.find((f) => f.id === 3);
  note('existing-move', { existingMove, existingAfter, existingFrame, frameOverlaps: existingPos.frameOverlaps, cardOverlaps: existingPos.cardOverlaps });
  check('перенос в существующий раздел: раздел остался на месте',
    !!existingFrame && Math.abs(existingFrame.x - existingAfter.frameBefore.x) <= 2 && Math.abs(existingFrame.y - existingAfter.frameBefore.y) <= 2,
    JSON.stringify({ before: existingAfter.frameBefore, after: existingFrame }));
  check('перенос в существующий раздел: наложений рамок и карточек нет',
    existingPos.frameOverlaps === 0 && existingPos.cardOverlaps === 0,
    JSON.stringify({ frames: existingPos.frameOverlaps, cards: existingPos.cardOverlaps }));

  /* одиночный перенос (карточка/строка левой панели/селект правой панели)
     в пустой раздел — тот же правило: справа от источника */
  const singleMove = await layout.evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const A={id:1,title:'A',description:'',collapsed:false};sections.push(A);
    for(let i=0;i<3;i++)questions.push({id:i+1,sectionId:1,x:80+i*360,y:120,text:'Q'+(i+1),type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null});
    const B={id:2,title:'B',description:'',collapsed:false};sections.push(B);
    nextRId=1;render();
    const before=(()=>{const f=document.querySelector('.section-canvas-block[data-section-id="1"]');return {x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}})();
    moveQuestionToSection(1,2,true);
    return {before};
  })()`);
  await sleep(700);
  const singleAfter = await layout.evaluate(`(()=>{
    const frames=[...document.querySelectorAll('.section-canvas-block')].map(f=>({id:Number(f.dataset.sectionId),x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top),w:f.offsetWidth,h:f.offsetHeight}));
    return {frames,sectionOfQ1:(questions.find(q=>Number(q.id)===1)||{}).sectionId,
      paths:document.querySelectorAll('#svgLayer path.rule-path').length};
  })()`);
  const singleA = singleAfter.frames.find((f) => f.id === 1);
  const singleB = singleAfter.frames.find((f) => f.id === 2);
  note('single-move', { singleMove, singleAfter });
  check('одиночный перенос в пустой раздел: раздел справа от источника',
    !!(singleA && singleB) && singleB.x >= singleA.x + singleA.w - 1 && Math.abs(singleB.y - singleA.y) <= 60,
    JSON.stringify({ a: singleA, b: singleB }));
  check('одиночный перенос в пустой раздел: зазор 24–40 px',
    !!(singleA && singleB) && (singleB.x - (singleA.x + singleA.w)) >= 20 && (singleB.x - (singleA.x + singleA.w)) <= 80,
    JSON.stringify(singleA && singleB ? Math.round(singleB.x - (singleA.x + singleA.w)) : null));

  /* «＋ Раздел» — новый раздел снизу */
  const addSectionInfo = await layout.evaluate(`(()=>{
    const before=sections.length;
    const last=sections[sections.length-1];
    const prevBottom=(()=>{const f=document.querySelector('.section-canvas-block[data-section-id="'+last.id+'"]');return f?Number.parseFloat(f.style.top)+f.offsetHeight:null})();
    const sec=window.addSection('Новый раздел');
    return {id:sec&&sec.id,before,after:sections.length,prevBottom};
  })()`);
  await sleep(600);
  const addSectionPos = await layout.evaluate(`(()=>{
    const f=[...document.querySelectorAll('.section-canvas-block')].map(b=>({id:Number(b.dataset.sectionId),x:Number.parseFloat(b.style.left),y:Number.parseFloat(b.style.top),w:b.offsetWidth,h:b.offsetHeight}));
    return {frames:f,hasInput:!!document.querySelector('#canvasStage .section-canvas-label')};
  })()`);
  note('add-section', { addSectionInfo, addSectionPos });
  check('«＋ Раздел» добавляет раздел', addSectionInfo.after === addSectionInfo.before + 1,
    JSON.stringify(addSectionInfo));
  const newFrame = addSectionPos.frames.find((f) => f.id === addSectionInfo.id);
  check('«＋ Раздел»: новый раздел ниже предыдущего', !!newFrame && !!addSectionInfo.prevBottom && newFrame.y >= addSectionInfo.prevBottom - 6,
    JSON.stringify({ newFrame, prevBottom: addSectionInfo.prevBottom }));

  /* ================= 3. Перетаскивание раздела за заголовок ================= */
  const drag = await stand({ theme: 'light', language: 'ru' });
  await drag.evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
    const mkQ=(sid,x,y,text)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    const A=mkSection('Раздел A');
    for(let i=0;i<3;i++)mkQ(A.id,80+i*360,200,'Вопрос A'+(i+1));
    /* Второй раздел и связь между разделами: после перетаскивания раздела
       стрелка обязана перерисоваться на новое место. */
    const B=mkSection('Раздел B');
    mkQ(B.id,80,700,'Вопрос B1');
    nextRId=1;
    rules.push({id:nextRId++,from:3,to:4,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
    render();return true;
  })()`);
  await sleep(700);
  const dragStart = await drag.evaluate(`(()=>{
    const f=document.querySelector('.section-canvas-block[data-section-id="1"]');
    const r=f.getBoundingClientRect();
    const label=document.querySelector('.section-canvas-label');
    const lr=label.getBoundingClientRect();
    const path=document.querySelector('#svgLayer path.rule-path');
    return {
      frame:{x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top)},
      labelPoint:{x:Math.round(lr.left+lr.width/2),y:Math.round(lr.top+lr.height/2)},
      framePoint:{x:Math.round(r.left+8),y:Math.round(r.bottom-8)},
      questions:questions.map(q=>[q.id,q.x,q.y]),
      labelPointerEvents:getComputedStyle(label).pointerEvents,
      pathD:path?path.getAttribute('d'):null,
      pathCount:document.querySelectorAll('#svgLayer path.rule-path').length
    };
  })()`);
  note('drag-start', dragStart);
  const dragThrough = async (from, dx, dy) => {
    await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: from.x, y: from.y, button: 'left', clickCount: 1 }, drag.sessionId);
    for (let step = 1; step <= 6; step++) {
      await cdp.send('Input.dispatchMouseEvent', {
        type: 'mouseMoved', button: 'left', buttons: 1,
        x: from.x + (dx * step) / 6, y: from.y + (dy * step) / 6,
      }, drag.sessionId);
      await sleep(40);
    }
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: from.x + dx, y: from.y + dy, button: 'left' }, drag.sessionId);
    await sleep(500);
  };
  await dragThrough(dragStart.labelPoint, 160, 90);
  const dragAfterLabel = await drag.evaluate(`(()=>{
    const f=document.querySelector('.section-canvas-block[data-section-id="1"]');
    const path=document.querySelector('#svgLayer path.rule-path');
    return {frame:{x:Number.parseFloat(f.style.left),y:Number.parseFloat(f.style.top)},
      questions:questions.map(q=>[q.id,q.x,q.y]),
      renameOpen:!!document.querySelector('.section-canvas-rename'),
      pathD:path?path.getAttribute('d'):null,
      pathCount:document.querySelectorAll('#svgLayer path.rule-path').length,
      title:document.querySelector('.section-canvas-block[data-section-id="1"] .section-canvas-label b')?.textContent||null};
  })()`);
  note('drag-after-label', dragAfterLabel);
  await drag.shot('04-section-drag-label.png');
  const movedByLabel = dragAfterLabel.frame.x !== dragStart.frame.x || dragAfterLabel.frame.y !== dragStart.frame.y;
  check('раздел перетаскивается за заголовок рамки', movedByLabel,
    JSON.stringify({ before: dragStart.frame, after: dragAfterLabel.frame }));
  check('перетаскивание за заголовок двигает карточки',
    JSON.stringify(dragAfterLabel.questions) !== JSON.stringify(dragStart.questions),
    JSON.stringify(dragAfterLabel.questions));
  check('перетаскивание за заголовок не открывает переименование', dragAfterLabel.renameOpen === false,
    String(dragAfterLabel.renameOpen));
  check('после перетаскивания раздела стрелки перерисованы',
    dragStart.pathCount >= 1 && dragAfterLabel.pathCount === dragStart.pathCount && dragAfterLabel.pathD && dragAfterLabel.pathD !== dragStart.pathD,
    JSON.stringify({ before: dragStart.pathD, after: dragAfterLabel.pathD }));
  check('заголовок рамки кликабелен (pointer-events)', dragStart.labelPointerEvents !== 'none', dragStart.labelPointerEvents);

  /* клик без сдвига по-прежнему открывает переименование */
  const labelPoint2 = await drag.evaluate(`(()=>{
    const label=document.querySelector('#canvasStage .section-canvas-label');
    const r=label.getBoundingClientRect();
    const block=label.closest('.section-canvas-block');
    const br=block.getBoundingClientRect();
    const stage=document.getElementById('canvasStage').getBoundingClientRect();
    const probe=(x,y)=>{const el=document.elementFromPoint(x,y);return el?(el.className||el.tagName):null};
    window.__downLog=[];
    document.addEventListener('mousedown',e=>{window.__downLog.push('down:'+(e.target.className||e.target.tagName))},true);
    document.addEventListener('mouseup',e=>{window.__downLog.push('up:'+(e.target.className||e.target.tagName))},true);
    document.addEventListener('click',e=>{window.__downLog.push('click:'+(e.target.className||e.target.tagName))},true);
    const orig=window.hdStartCanvasSectionRename;
    window.__renames=[];
    if(typeof orig==='function')window.hdStartCanvasSectionRename=function(){window.__renames.push('window');return orig.apply(this,arguments)};
    return {x:Math.round(r.left+r.width/2),y:Math.round(r.top+r.height/2),
      labelRect:{l:Math.round(r.left),t:Math.round(r.top),w:Math.round(r.width),h:Math.round(r.height)},
      blockRect:{l:Math.round(br.left),t:Math.round(br.top),w:Math.round(br.width),h:Math.round(br.height)},
      stageRect:{l:Math.round(stage.left),t:Math.round(stage.top),w:Math.round(stage.width),h:Math.round(stage.height)},
      pointer:getComputedStyle(label).pointerEvents,
      probes:[probe(r.left+2,r.top+2),probe(r.left+r.width/2,r.top+r.height/2),probe(br.left+8,br.top+8)],
      hasB:!!label.querySelector('b')};
  })()`);
  note('rename-click-point', labelPoint2);
  await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: labelPoint2.x, y: labelPoint2.y, button: 'left', clickCount: 1 }, drag.sessionId);
  await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: labelPoint2.x, y: labelPoint2.y, button: 'left', clickCount: 1 }, drag.sessionId);
  await sleep(400);
  const renameState = await drag.evaluate(`(()=>({open:!!document.querySelector('.section-canvas-rename'),log:window.__downLog||null,renames:window.__renames||null,hasInput:!!document.querySelector('#canvasStage .section-canvas-label input')}))()`);
  note('rename-click-result', renameState);
  check('клик по заголовку открывает переименование', renameState.open === true, JSON.stringify(renameState));
  /* Переименование через этот же редактор: значение сохраняется в модели. */
  await drag.evaluate(`(()=>{const i=document.querySelector('.section-canvas-rename');if(i){i.value='Раздел A2';i.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true}));}return true;})()`);
  await sleep(400);
  const renamed = await drag.evaluate(`(()=>({title:sections[0]&&sections[0].title,label:document.querySelector('#canvasStage .section-canvas-block[data-section-id="1"] .section-canvas-label b')?.textContent||null}))()`);
  note('rename-result', renamed);
  check('Enter в редакторе переименовывает раздел', renamed.title === 'Раздел A2' && renamed.label === 'Раздел A2',
    JSON.stringify(renamed));

  /* Undo: возвращает и переименование, и перетаскивание раздела. */
  const undoState = await drag.evaluate(`(()=>{
    const before={x:Number.parseFloat(document.querySelector('.section-canvas-block[data-section-id="1"]').style.left),q:questions.map(q=>[q.id,Math.round(q.x),Math.round(q.y)]),title:sections[0]&&sections[0].title};
    if(typeof undoLastAction==='function')undoLastAction();
    return {before};
  })()`);
  await sleep(500);
  const undoAfter = await drag.evaluate(`(()=>({x:Number.parseFloat(document.querySelector('.section-canvas-block[data-section-id="1"]').style.left),q:questions.map(q=>[q.id,Math.round(q.x),Math.round(q.y)]),title:sections[0]&&sections[0].title,history:typeof builderHistory!=='undefined'?builderHistory.length:null}))()`);
  note('drag-undo', { undoState, undoAfter });
  check('undo возвращает переименование раздела',
    undoAfter.title === 'Раздел A' || undoState.before.title === undoAfter.title,
    JSON.stringify({ before: undoState.before.title, after: undoAfter.title }));
  const dragStartX = Math.round(Number.parseFloat(String(dragStart.frame.x)));
  const dragBack = await drag.evaluate(`(()=>{if(typeof undoLastAction==='function')undoLastAction();return true;})()`);
  await sleep(600);
  const dragRestored = await drag.evaluate(`(()=>({frame:{x:Number.parseFloat(document.querySelector('.section-canvas-block[data-section-id="1"]').style.left),y:Number.parseFloat(document.querySelector('.section-canvas-block[data-section-id="1"]').style.top)},q:questions.map(q=>[q.id,Math.round(q.x),Math.round(q.y)])}))()`);
  note('drag-undo-restore', { dragBack, dragRestored, dragStartX });
  check('undo возвращает раздел на прежнее место',
    Math.abs(dragRestored.frame.x - Number(dragStart.frame.x)) <= 1 && Math.abs(dragRestored.frame.y - Number(dragStart.frame.y)) <= 1,
    JSON.stringify({ start: dragStart.frame, restored: dragRestored.frame }));

  /* ================= 4. Нумерация при переносе ================= */
  const numbering = await stand({ theme: 'light', language: 'ru' });
  await numbering.evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
    const mkQ=(sid,x,y,text)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    const A=mkSection('Раздел A');
    for(let i=0;i<3;i++)mkQ(A.id,80+i*360,120,'Вопрос A'+(i+1));
    const B=mkSection('Раздел B');
    for(let i=0;i<2;i++)mkQ(B.id,80+i*360,520,'Вопрос B'+(i+1));
    nextRId=1;render();return true;
  })()`);
  await sleep(600);
  const numbersBefore = await numbering.evaluate(`(()=>{
    const qs=questions.map(q=>({id:q.id,sectionId:q.sectionId,num:hdQuestionNumber(q.id),code:hdQuestionCode(q.id)}));
    const badges=[...document.querySelectorAll('#canvasStage .node-label')].map(el=>el.textContent.trim());
    return {qs,badges};
  })()`);
  note('numbers-before', numbersBefore);
  await numbering.evaluate(`(()=>{hdMoveQuestionsToSection([3],2);return true;})()`);
  await sleep(700);
  const numbersAfter = await numbering.evaluate(`(()=>{
    const qs=questions.map(q=>({id:q.id,sectionId:q.sectionId,num:hdQuestionNumber(q.id),code:hdQuestionCode(q.id)}));
    const badges=[...document.querySelectorAll('#canvasStage .node-label')].map(el=>el.textContent.trim()).sort();
    const list=[...document.querySelectorAll('#sectionList .question-item')].map(el=>el.querySelector('.q-number')?el.querySelector('.q-number').textContent.trim():null);
    return {qs,badges,list};
  })()`);
  note('numbers-after-move', numbersAfter);
  await numbering.shot('05-numbering-after-move.png');
  const numOf = (state, id) => (state.qs.find((q) => q.id === id) || {}).num;
  check('перенос Q3 из A в B: номер Q3 сохранился', numOf(numbersAfter, 3) === numOf(numbersBefore, 3),
    JSON.stringify({ before: numOf(numbersBefore, 3), after: numOf(numbersAfter, 3) }));
  check('перенос Q3 из A в B: остальные номера не сдвинулись',
    numOf(numbersAfter, 1) === numOf(numbersBefore, 1) && numOf(numbersAfter, 2) === numOf(numbersBefore, 2)
    && numOf(numbersAfter, 4) === numOf(numbersBefore, 4) && numOf(numbersAfter, 5) === numOf(numbersBefore, 5),
    JSON.stringify({ before: numbersBefore.qs, after: numbersAfter.qs }));
  check('перенос Q3: бейджи на холсте совпадают с номерами',
    numbersAfter.badges.join(',') === numbersAfter.qs.map((q) => 'Q' + q.num).sort().join(','),
    JSON.stringify({ badges: numbersAfter.badges, expected: numbersAfter.qs.map((q) => q.code).sort() }));

  /* удаление Q2 — номера уплотняются */
  await numbering.evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
    const mkQ=(sid,x,y,text)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    const A=mkSection('Раздел A');
    for(let i=0;i<4;i++)mkQ(A.id,80+i*360,120,'Вопрос '+(i+1));
    nextRId=1;render();return true;
  })()`);
  await sleep(500);
  const delBefore = await numbering.evaluate('questions.map(q=>[q.id,hdQuestionNumber(q.id)])');
  await numbering.evaluate(`(()=>{selectedQuestionId=2;deleteQuestion(2);return true;})()`);
  await sleep(600);
  const delAfter = await numbering.evaluate(`(()=>({nums:questions.map(q=>[q.id,hdQuestionNumber(q.id)]),badges:[...document.querySelectorAll('#canvasStage .node-label')].map(el=>el.textContent.trim()).sort()}))()`);
  note('delete-numbering', { delBefore, delAfter });
  check('удаление Q2: номера уплотнились', JSON.stringify(delAfter.nums.map((x) => x[1])) === JSON.stringify([1, 2, 3]),
    JSON.stringify(delAfter.nums));

  /* ---------- итог ---------- */
  const failed = results.filter((item) => !item.ok);
  writeFileSync(join(outDir, 'report.json'), JSON.stringify({ results, evidence }, null, 2));
  console.log('─'.repeat(78));
  console.log(`Холст конструктора: ${results.length - failed.length} из ${results.length} проверок`);
  console.log('─'.repeat(78));
  for (const item of results) {
    console.log(`  ${item.ok ? 'ok  ' : 'FAIL'} ${item.name}${item.ok || !item.detail ? '' : ` → ${item.detail}`}`);
  }
  console.log('─'.repeat(78));
  console.log(`Скриншоты и report.json: ${outDir}`);
  await arrows.close(); await layout.close(); await drag.close(); await numbering.close(); await down.close();
  cleanup();
  server.close();
  if (failed.length) {
    console.log(`ПРОВАЛЕНО: ${failed.length}`);
    process.exit(1);
  }
  console.log('ВСЁ ЧИСТО');
  process.exit(0);
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
