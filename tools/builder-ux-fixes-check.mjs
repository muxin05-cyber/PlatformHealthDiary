#!/usr/bin/env node
/**
 * builder-ux-fixes-check.mjs — браузерная проверка UX-правок (v277–v278).
 *
 * Что проверяет (headless Chrome через DevTools Protocol, без puppeteer/node_modules):
 *   1. roles.html: фон экрана выбора роли покрывает ВЕСЬ документ при любой
 *      прокрутке. Проверяются computed style фона (.role-bg) и псевдоэлемента
 *      body::before (position:fixed, background-attachment:fixed,
 *      background-size:cover, background-position:center), покрытие вьюпорта
 *      прямоугольником фона после прокрутки, и ЦВЕТ нижней строки пикселей:
 *      в «дыре» был бы виден цвет body (#FAF8F5). Отдельный прогон с
 *      transform у #roleScreen — это единственный реальный механизм, которым
 *      position:fixed потомка перестаёт быть фиксированным (тогда и появляется
 *      «обрыв» снизу); независимый слой body::before обязан закрыть вьюпорт.
 *   2. Стрелка не проходит по полю карточки-ПРИЁМНИКА: матрица «все пары» на
 *      двух раскладках (смешанные высоты карточек; приёмник правее в том же
 *      ряду) и на четырёх масштабах 40/67/100/160 %: ни одна точка пути, кроме
 *      входа в левую границу, не внутри прямоугольника приёмника; заодно не
 *      должно быть точек внутри любых других карточек.
 *   2b. (v278) Стрелка НИКОГДА не идёт ПОД карточкой, к которой направлена:
 *      ни одна точка пути не ниже target.bottom − 2 в полосе X целевой карточки;
 *      если источник правее цели (иначе к левой границе не подойти), линия
 *      обязана проходить НАД верхней границей цели (min Y в полосе X цели <
 *      target.top), а не огибать её снизу. Проверяется на всех парах четырёх
 *      раскладок, на четырёх масштабах и после перетаскивания карточки; отдельно
 *      выводятся пары «тот же ряд», «нижний ряд», «межраздельный».
 *   4. Автоскролл холста при протяжке связи: связь тянется из порта верхней
 *      карточки, курсор уходит в горячую зону у нижней границы #canvasWrapper —
 *      холст доезжает (>100 px), стрелка следует за курсором, отпускание
 *      создаёт связь с карточкой, которая до протяжки была за кадром. Плюс
 *      контроль: в середине холста (обычное движение) прокрутка не меняется.
 *   9. Клик по разделу в левой панели прокручивает холст к рамке раздела
 *      (по центру, с ограничением по пределам прокрутки), раздел при этом
 *      выделяется как раньше; переименование не запускается.
 *  10. (v278) ДВОЙНОЙ клик по строке вопроса и по шапке раздела в левой панели
 *      плавно прокручивает холст к карточке вопроса / рамке раздела (по центру,
 *      с ограничением пределами прокрутки), элемент при этом выделяется;
 *      одинарный клик по вопросу по-прежнему НЕ прокручивает холст, drag строки
 *      и inline-переименование не ломаются.
 *
 * Запуск: node tools/builder-ux-fixes-check.mjs [outDir] [--verbose]
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 * HD_PROJECT_DIR — прогнать на копии проекта (например, на версии из HEAD,
 * чтобы снять «до» и сравнить с «после»).
 */
import { createServer } from 'node:http';
import { mkdirSync, writeFileSync, mkdtempSync, existsSync, statSync, createReadStream } from 'node:fs';
import { join, dirname, extname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(here, '..');
const projectDir = process.env.HD_PROJECT_DIR ? resolve(process.env.HD_PROJECT_DIR) : join(repoRoot, 'HealthDiary_Constructor');
const args = process.argv.slice(2);
const outDir = args.find((a) => !a.startsWith('--')) || join(repoRoot, 'docs', 'audit-ux-fixes');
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
      }, 60000);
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

/* ---------- стенд конструктора: пустой черновик ---------- */
const BASE_SURVEY = {
  currentSurveyId: 'check-ux-1',
  surveyMeta: { title: 'Проверка правок', nextQuestionId: 1 },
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

/* ---------- 1. roles.html: фон покрывает документ ---------- */
const ROLES_STATE = `(()=>{
  const bg=document.querySelector('#roleScreen .role-bg');
  const screen=document.getElementById('roleScreen');
  const cs=bg?getComputedStyle(bg):null;
  const before=bg?getComputedStyle(bg,'::before'):null;
  const bodyBefore=getComputedStyle(document.body,'::before');
  const r=bg?bg.getBoundingClientRect():null;
  return {
    viewport:{w:innerWidth,h:innerHeight},
    screenScroll:{top:screen?screen.scrollTop:0,max:screen?Math.max(0,screen.scrollHeight-screen.clientHeight):0},
    docScroll:{y:Math.round(window.scrollY),max:Math.max(0,document.documentElement.scrollHeight-document.documentElement.clientHeight)},
    bodyColor:getComputedStyle(document.body).backgroundColor,
    bg:cs?{
      position:cs.position,
      attachment:cs.backgroundAttachment,
      size:cs.backgroundSize,
      positionXY:cs.backgroundPosition,
      top:Math.round(r.top),
      bottom:Math.round(r.bottom),
      coversViewport:(r.top<=0.5&&r.bottom>=innerHeight-0.5)
    }:null,
    bgBefore:before?{content:before.content,position:before.position,transform:before.transform}:null,
    bodyBefore:{content:bodyBefore.content,position:bodyBefore.position,zIndex:bodyBefore.zIndex,pointerEvents:bodyBefore.pointerEvents,size:bodyBefore.backgroundSize,attachment:bodyBefore.backgroundAttachment,positionXY:bodyBefore.backgroundPosition,image:bodyBefore.backgroundImage.slice(0,90)}
  };
})()`;

const ROLES_SCROLL = `(()=>{
  const screen=document.getElementById('roleScreen');
  if(screen)screen.scrollTop=Math.max(0,screen.scrollHeight-screen.clientHeight);
  window.scrollTo(0,Math.max(0,document.documentElement.scrollHeight-document.documentElement.clientHeight));
  return {screenTop:screen?screen.scrollTop:0,screenMax:screen?Math.max(0,screen.scrollHeight-screen.clientHeight):0,docY:Math.round(window.scrollY)};
})()`;

const ROLES_BREAK = `(()=>{
  /* Тот же механизм, которым «fixed» перестаёт быть фиксированным. */
  const s=document.getElementById('roleScreen');
  s.style.transform='translateZ(0)';
  return getComputedStyle(s).transform;
})()`;

/* Пиксели нижней строки: считаем «дыру», если хотя бы три из пяти точек
   совпали с цветом body (в «до»-версии там был ровно он). */
const SAMPLE_BOTTOM = `(async (dataUrl)=>{
  const img=new Image();
  img.src=dataUrl;
  await img.decode();
  const canvas=document.createElement('canvas');
  canvas.width=img.width;canvas.height=img.height;
  const ctx=canvas.getContext('2d');
  ctx.drawImage(img,0,0);
  const y=img.height-4;
  const xs=[4,Math.round(img.width/4),Math.round(img.width/2),Math.round((img.width*3)/4),img.width-5];
  const body=getComputedStyle(document.body).backgroundColor;
  const m=body.match(/\\d+/g)||[];
  const bodyRgb=[Number(m[0]),Number(m[1]),Number(m[2])];
  const points=xs.map((x)=>{
    const d=ctx.getImageData(x,y,1,1).data;
    const rgb=[d[0],d[1],d[2]];
    const near=Math.abs(rgb[0]-bodyRgb[0])<=4&&Math.abs(rgb[1]-bodyRgb[1])<=4&&Math.abs(rgb[2]-bodyRgb[2])<=4;
    return {x,y,rgb,bodyLike:near};
  });
  return {size:[img.width,img.height],body,bodyLike:points.filter((p)=>p.bodyLike).length,points};
})`;

/* ---------- 2. маршрут не пересекает карточку-приёмник ---------- */
const buildLayout = (cards) => `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const cards=${JSON.stringify(cards)};
  const maxSection=cards.reduce((max,c)=>Math.max(max,Number(c.sid)||1),1);
  for(let sid=1;sid<=maxSection;sid+=1)sections.push({id:sid,title:'Раздел '+sid,description:'',collapsed:false});
  let id=1;
  for(const c of cards){
    const opts=[];for(let i=0;i<c.opts;i+=1)opts.push('Вариант '+(i+1));
    questions.push({id:id,sectionId:Number(c.sid)||1,x:c.x,y:c.y,text:'Вопрос '+id,type:'single',options:opts,scaleMin:1,scaleMax:10,conditionLogic:null});
    id+=1;
  }
  nextRId=1;
  render();
  return questions.map(q=>[q.id,q.sectionId,q.x,q.y]);
})()`;

/* Матрица «все пары»: для каждой пары рисуется единственная связь, затем
   сэмплируется путь и проверяется, попадают ли точки внутрь прямоугольника
   приёмника (кроме входа в левую границу) и внутрь любых других карточек.
   Исключение — «хвост» порта источника (x правее source.right-32): там линия
   идёт по полю своей карточки по замыслу (порт варианта ответа стоит внутри). */
const ROUTE_MATRIX = `(()=>{
  const svg=document.getElementById('svgLayer');
  const stage=document.getElementById('canvasStage');
  const boxes=()=>[...stage.querySelectorAll('.node')].map((n)=>({id:Number(n.dataset.id),x:parseFloat(n.style.left)||0,y:parseFloat(n.style.top)||0,w:n.offsetWidth,h:n.offsetHeight}));
  const samplePath=(p)=>{
    const len=p.getTotalLength();
    const total=Math.max(2,Math.round(len/4));
    const out=[];
    for(let i=0;i<=total;i+=1){const pt=p.getPointAtLength(len*i/total);out.push([Math.round(pt.x*10)/10,Math.round(pt.y*10)/10]);}
    return out;
  };
  const inside=(s,b,inset)=>s[0]>b.x+inset&&s[0]<b.x+b.w-inset&&s[1]>b.y+inset&&s[1]<b.y+b.h-inset;
  /* v278: «под целью» — точка ниже target.bottom − 2 в полосе X карточки.
     Исключение — «поводок» порта: он выходит из карточки-ИСТОЧНИКА и 24 px
     правее её правой границы, к обходу приёмника отношения не имеет. */
  const inLeash=(s,src)=>!!src&&s[0]>src.x-1&&s[0]<src.x+src.w+24&&s[1]>src.y-1&&s[1]<src.y+src.h+1;
  const underCard=(s,b,src)=>s[1]>b.y+b.h-2&&s[0]>b.x+0.5&&s[0]<b.x+b.w-0.5&&!inLeash(s,src);
  /* v278: самая высокая точка пути в полосе X цели — по ней видно, проходит ли
     линия НАД верхней границей (обход сверху) или огибает карточку снизу. */
  const topMinY=(samples,b)=>{
    let min=null;
    for(const s of samples){
      if(s[0]>b.x-2&&s[0]<b.x+b.w+2&&(min===null||s[1]<min))min=s[1];
    }
    return min;
  };
  const ids=questions.map((q)=>q.id);
  const targetHits=[]; const otherHits=[]; const underTargets=[]; const overMissing=[]; const rendered=[];
  for(const f of ids){
    for(const t of ids){
      if(f===t)continue;
      rules.length=0;
      rules.push({id:1,from:f,to:t,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
      render();
      if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
      const p=svg.querySelector('path.rule-path');
      if(!p){rendered.push({from:f,to:t,error:'нет пути'});continue;}
      const samples=samplePath(p);
      const bs=boxes();
      const src=bs.find((b)=>b.id===f),tgt=bs.find((b)=>b.id===t);
      rendered.push({from:f,to:t,points:samples.length,d:(p.getAttribute('d')||'').slice(0,160)});
      const hitTgt=samples.filter((s)=>inside(s,tgt,1.5));
      if(hitTgt.length)targetHits.push({from:f,to:t,at:hitTgt.slice(0,3),d:(p.getAttribute('d')||'').slice(0,240)});
      const under=samples.filter((s)=>underCard(s,tgt,src));
      const minY=topMinY(samples,tgt);
      const gap=minY==null?null:Math.round((tgt.y-minY)*10)/10;
      if(under.length)underTargets.push({from:f,to:t,at:under.slice(0,3),gap,d:(p.getAttribute('d')||'').slice(0,240)});
      /* Источник правее цели: к левой границе можно подойти только обойдя цель
         сверху (низ запрещён) — над верхней границей обязана быть линия. */
      const srcRight=!!src&&src.x>tgt.x+tgt.w-1;
      if(srcRight&&!(minY!=null&&minY<tgt.y-1))overMissing.push({from:f,to:t,minY,gap,top:Math.round(tgt.y)});
      for(const b of bs){
        if(b.id===f||b.id===t)continue;
        const hits=samples.filter((s)=>inside(s,b,1.5));
        if(hits.length){otherHits.push({from:f,to:t,card:b.id,at:hits.slice(0,3)});break;}
      }
    }
  }
  return {pairs:rendered.length,targetHits,otherHits,underTargets,overMissing,rendered};
})()`;

/* Один путь для скриншота и для проверки на масштабах. */
const renderPair = (from, to) => `(()=>{
  rules.length=0;
  rules.push({id:1,from:${from},to:${to},answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return true;
})()`;

const PAIR_CHECK = (from, to) => `(()=>{
  const svg=document.getElementById('svgLayer');
  const stage=document.getElementById('canvasStage');
  const p=svg.querySelector('path.rule-path');
  if(!p)return {error:'нет пути'};
  const len=p.getTotalLength();
  const total=Math.max(2,Math.round(len/4));
  const samples=[];
  for(let i=0;i<=total;i+=1){const pt=p.getPointAtLength(len*i/total);samples.push([pt.x,pt.y]);}
  const box=(id)=>{const n=stage.querySelector('.node[data-id="'+id+'"]');return n?{id:id,x:parseFloat(n.style.left)||0,y:parseFloat(n.style.top)||0,w:n.offsetWidth,h:n.offsetHeight}:null;};
  const tgt=box(${to});
  const src=box(${from});
  const inside=(s,b,inset)=>s[0]>b.x+inset&&s[0]<b.x+b.w-inset&&s[1]>b.y+inset&&s[1]<b.y+b.h-inset;
  const hits=samples.filter((s)=>inside(s,tgt,1.5));
  /* v278: под целью (ниже target.bottom − 2 в полосе X) и обход сверху; «поводок»
     порта у карточки-источника (24 px правее её границы) в замер не входит. */
  const inLeash=(s)=>!!src&&s[0]>src.x-1&&s[0]<src.x+src.w+24&&s[1]>src.y-1&&s[1]<src.y+src.h+1;
  const under=samples.filter((s)=>s[1]>tgt.y+tgt.h-2&&s[0]>tgt.x+0.5&&s[0]<tgt.x+tgt.w-0.5&&!inLeash(s));
  let minY=null;
  for(const s of samples){if(s[0]>tgt.x-2&&s[0]<tgt.x+tgt.w+2&&(minY===null||s[1]<minY))minY=s[1];}
  const zoomNow=(typeof zoom==='number')?zoom:1;
  return {
    zoom:zoomNow,points:samples.length,
    targetHits:hits.length,at:hits.slice(0,3).map((s)=>[Math.round(s[0]),Math.round(s[1])]),
    underHits:under.length,underAt:under.slice(0,3).map((s)=>[Math.round(s[0]),Math.round(s[1])]),
    minY:minY==null?null:Math.round(minY*10)/10,
    gap:minY==null?null:Math.round((tgt.y-minY)*10)/10,
    overTop:minY!=null&&minY<tgt.y-1,
    srcRight:!!src&&src.x>tgt.x+tgt.w-1,
    src:{x:Math.round(src.x),y:Math.round(src.y)},
    tgt:{x:Math.round(tgt.x),y:Math.round(tgt.y),w:tgt.w,h:tgt.h},
    d:(p.getAttribute('d')||'').slice(0,200)
  };
})()`;

const setZoom = (level) => `(()=>{zoom=${level};applyZoom();if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw(true);return zoom;})()`;

/* ---------- 4. автоскролл при протяжке связи ---------- */
const AUTO_SCROLL_STAND = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const s={id:1,title:'Длинный раздел',description:'',collapsed:false};sections.push(s);
  let id=1;
  for(const y of [120,520,920,1320]){
    questions.push({id:id,sectionId:1,x:80,y:y,text:'Вопрос '+id,type:'single',options:['Да','Нет','Иногда','Никогда'],scaleMin:1,scaleMax:10,conditionLogic:null});
    id+=1;
  }
  nextRId=1;
  /* Масштаб 100 %: холст 2400×1800 — нижняя карточка гарантированно за кадром. */
  zoom=1;applyZoom();
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  const wrap=document.getElementById('canvasWrapper');
  wrap.scrollTop=0;wrap.scrollLeft=0;
  return {rules:rules.length,zoom:zoom,wrap:{w:wrap.clientWidth,h:wrap.clientHeight,scrollTop:wrap.scrollTop,scrollMaxTop:wrap.scrollHeight-wrap.clientHeight}};
})()`;

const AUTO_SCROLL_PROBE = `(()=>{
  const wrap=document.getElementById('canvasWrapper');
  const wr=wrap.getBoundingClientRect();
  const stage=document.getElementById('canvasStage');
  const sr=stage?stage.getBoundingClientRect():{left:0,top:0};
  const nodes=[...document.querySelectorAll('#canvasStage .node')].map((n)=>{const r=n.getBoundingClientRect();return {id:Number(n.dataset.id),left:r.left,top:r.top,right:r.right,bottom:r.bottom};});
  const port=[...document.querySelectorAll('#canvasStage .node[data-id="1"] .port-dot')][0];
  const pr=port?port.getBoundingClientRect():null;
  const preview=document.getElementById('hdPreviewPath');
  let previewEnd=null;
  if(preview){
    const len=preview.getTotalLength();
    const pt=preview.getPointAtLength(len);
    previewEnd={x:Math.round(pt.x*10)/10,y:Math.round(pt.y*10)/10};
  }
  return {
    scrollTop:Math.round(wrap.scrollTop),scrollLeft:Math.round(wrap.scrollLeft),
    wrap:{left:Math.round(wr.left),top:Math.round(wr.top),right:Math.round(wr.right),bottom:Math.round(wr.bottom),w:Math.round(wr.width),h:Math.round(wr.height)},
    stage:{left:Math.round(sr.left),top:Math.round(sr.top)},
    zoom:(typeof zoom==='number')?zoom:1,
    nodes,port:pr?{x:Math.round(pr.left+pr.width/2),y:Math.round(pr.top+pr.height/2)}:null,
    previewEnd,rules:rules.length
  };
})()`;

/* Сброс прокрутки холста: render() в builder-form-polish.js сохраняет и
   восстанавливает позицию прокрутки (в том числе на следующем кадре), поэтому
   обнулять надо ПОСЛЕ этого кадра, иначе значение «возвращается». */
const RESET_SCROLL = `(async()=>{
  const wrap=document.getElementById('canvasWrapper');
  const set=()=>{wrap.scrollTop=0;wrap.scrollLeft=0;};
  set();
  await new Promise((done)=>requestAnimationFrame(()=>requestAnimationFrame(done)));
  set();
  await new Promise((done)=>requestAnimationFrame(done));
  return {top:Math.round(wrap.scrollTop),left:Math.round(wrap.scrollLeft)};
})()`;

const AUTO_SCROLL_FINISH = `(()=>{
  const created=rules.filter((r)=>r.from===1);
  const last=rules[rules.length-1]||null;
  return {rules:rules.length,last:last?{id:last.id,from:last.from,to:last.to}:null,fromOne:created.map((r)=>r.to)};
})()`;

/* ---------- 9. клик по разделу в левой панели ---------- */
const SECTION_STAND = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  let sid=1,qid=1;
  for(const y of [120,800,1480]){
    sections.push({id:sid,title:'Раздел '+sid,description:'',collapsed:false});
    for(const x of [80,425]){
      questions.push({id:qid,sectionId:sid,x:x,y:y,text:'Вопрос '+qid,type:'single',options:['Да','Нет'],scaleMin:1,scaleMax:10,conditionLogic:null});
      qid+=1;
    }
    sid+=1;
  }
  nextRId=1;
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  const wrap=document.getElementById('canvasWrapper');
  wrap.scrollTop=0;
  return {sections:sections.map((s)=>s.id),wrapTop:Math.round(wrap.scrollTop)};
})()`;

/* Точка внутри шапки раздела в левой панели, где клик уходит именно в
   head.onclick: дети шапки (кнопки, input, ручка перетаскивания) гасят
   всплытие, поэтому ищем точку, где elementFromPoint === сама шапка. */
const SECTION_CLICK_POINT = `(()=>{
  const heads=[...document.querySelectorAll('#sectionList .section-head')];
  const head=heads[2]||heads[heads.length-1];
  if(!head)return null;
  const r=head.getBoundingClientRect();
  const xs=[];
  for(let x=Math.round(r.left)+1;x<Math.round(r.right);x+=3)xs.push(x);
  const ys=[];
  for(let y=Math.round(r.top)+1;y<Math.round(r.bottom);y+=2)ys.push(y);
  for(const y of ys){
    for(const x of xs){
      const el=document.elementFromPoint(x,y);
      if(el===head)return {x,y,heads:heads.length,index:heads.indexOf(head)};
    }
  }
  return {x:null,y:null,heads:heads.length,index:heads.indexOf(head)};
})()`;

const SECTION_STATE = `(()=>{
  const wrap=document.getElementById('canvasWrapper');
  const wr=wrap.getBoundingClientRect();
  const blocks=[...document.querySelectorAll('#canvasStage .section-canvas-block')].map((b)=>{
    const r=b.getBoundingClientRect();
    return {
      id:Number(b.dataset.sectionId),
      left:Math.round(r.left),top:Math.round(r.top),right:Math.round(r.right),bottom:Math.round(r.bottom),
      layoutLeft:parseFloat(b.style.left)||0,layoutTop:parseFloat(b.style.top)||0,layoutW:b.offsetWidth,layoutH:b.offsetHeight
    };
  });
  const activeHead=document.querySelector('#sectionList .section-head.active');
  return {
    scrollTop:Math.round(wrap.scrollTop),scrollLeft:Math.round(wrap.scrollLeft),
    scrollMaxTop:Math.max(0,wrap.scrollHeight-wrap.clientHeight),
    scrollMaxLeft:Math.max(0,wrap.scrollWidth-wrap.clientWidth),
    zoom:(typeof zoom==='number')?zoom:1,
    wrap:{left:Math.round(wr.left),top:Math.round(wr.top),right:Math.round(wr.right),bottom:Math.round(wr.bottom),w:Math.round(wr.width),h:Math.round(wr.height)},
    blocks,
    selectedSectionId:(typeof selectedSectionId==='number')?selectedSectionId:null,
    activeHeads:document.querySelectorAll('#sectionList .section-head.active').length,
    activeIndex:activeHead?[...document.querySelectorAll('#sectionList .section-head')].indexOf(activeHead):null,
    renameOpen:!!document.querySelector('#sectionList input.section-name-editor,#sectionList .section-rename-input,.section-name-editor'),
    sectionsOrder:sections.map((s)=>s.id),
    questionsCount:questions.length
  };
})()`;

/* ---------- 10. двойной клик по строке панели: прокрутка холста ---------- */
/* Точка на строке вопроса, где попадание приходится на обычный текст строки:
   кнопки, чекбокс, ручка и номер строки пропускаются (по ним двойной клик не
   должен прокручивать холст). */
const QUESTION_ROW_POINT = (qid) => `(()=>{
  const row=[...document.querySelectorAll('#sectionList .question-item')].find((r)=>Number(r.dataset.questionId)===${qid});
  if(!row)return null;
  const r=row.getBoundingClientRect();
  const ignoredSel='button,input,textarea,select,label,.section-drag,.q-check,.question-delete,.collapse-btn,.q-number';
  for(let x=Math.round(r.left)+4;x<Math.round(r.right)-4;x+=3){
    const y=Math.round(r.top+r.height/2);
    const hit=document.elementFromPoint(x,y);
    if(hit&&hit.closest&&hit.closest('.question-item')===row&&!hit.closest(ignoredSel)){
      return {x,y,qid:${qid},tag:hit.className};
    }
  }
  return null;
})()`;

const DBLCLICK_STATE = `(()=>{
  const wrap=document.getElementById('canvasWrapper');
  const wr=wrap.getBoundingClientRect();
  const qid=(typeof selectedQuestionId==='number')?selectedQuestionId:null;
  const node=qid!=null?document.querySelector('#canvasStage .node[data-id="'+qid+'"]'):null;
  const nr=node?node.getBoundingClientRect():null;
  const inView=(r)=>!!r&&r.top>=wr.top-2&&r.bottom<=wr.bottom+2&&r.left>=wr.left-2&&r.right<=wr.right+2;
  const frames=[...document.querySelectorAll('#canvasStage .section-canvas-block')].map((b)=>{
    const r=b.getBoundingClientRect();
    return {id:Number(b.dataset.sectionId),left:Math.round(r.left),top:Math.round(r.top),right:Math.round(r.right),bottom:Math.round(r.bottom),
      layoutLeft:parseFloat(b.style.left)||0,layoutTop:parseFloat(b.style.top)||0,layoutW:b.offsetWidth,layoutH:b.offsetHeight,inView:inView(r)};
  });
  const activeRow=document.querySelector('#sectionList .question-item.active');
  const activeHead=document.querySelector('#sectionList .section-head.active');
  return {
    scrollTop:Math.round(wrap.scrollTop),scrollLeft:Math.round(wrap.scrollLeft),
    scrollMaxTop:Math.max(0,wrap.scrollHeight-wrap.clientHeight),
    scrollMaxLeft:Math.max(0,wrap.scrollWidth-wrap.clientWidth),
    zoom:(typeof zoom==='number')?zoom:1,
    wrap:{left:Math.round(wr.left),top:Math.round(wr.top),right:Math.round(wr.right),bottom:Math.round(wr.bottom),w:Math.round(wr.width),h:Math.round(wr.height)},
    selectedQuestionId:qid,
    selectedSectionId:(typeof selectedSectionId==='number')?selectedSectionId:null,
    node:nr?{left:Math.round(nr.left),top:Math.round(nr.top),right:Math.round(nr.right),bottom:Math.round(nr.bottom),inView:inView(nr)}:null,
    nodeLayout:node?{left:parseFloat(node.style.left)||0,top:parseFloat(node.style.top)||0,w:node.offsetWidth,h:node.offsetHeight}:null,
    activeQuestionRow:activeRow?Number(activeRow.dataset.questionId):null,
    activeHeads:document.querySelectorAll('#sectionList .section-head.active').length,
    activeHeadIndex:activeHead?[...document.querySelectorAll('#sectionList .section-head')].indexOf(activeHead):null,
    frames,
    renameOpen:!!document.querySelector('#sectionList input.section-name-editor,#sectionList .section-rename-input,.section-name-editor'),
    flash:!!document.querySelector('#canvasStage .hd-scroll-focus'),
    errors:[]
  };
})()`;

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  mkdirSync(outDir, { recursive: true });

  const server = await startStaticServer();
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  const profile = mkdtempSync(join(tmpdir(), 'hd-uxfix-chrome-'));
  const port = 9410 + Math.floor(Math.random() * 300);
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

  const openPage = async (url, options = {}) => {
    const width = options.width || 1600;
    const height = options.height || 1000;
    const mobile = !!options.mobile;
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
    if (options.stub) {
      await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: options.stub }, sessionId);
    }
    await cdp.send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile }, sessionId);
    await cdp.send('Page.navigate', { url }, sessionId);
    await sleep(options.wait || 2000);
    const evaluate = async (expression) => {
      const response = await cdp.send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }, sessionId);
      if (response.exceptionDetails) {
        throw new Error(`ошибка в сценарии: ${response.exceptionDetails.exception?.description || response.exceptionDetails.text} :: ${expression.slice(0, 200)}`);
      }
      return response.result.value;
    };
    const shot = async (name) => {
      const screenshot = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
      writeFileSync(join(outDir, name), Buffer.from(screenshot.data, 'base64'));
      return screenshot.data;
    };
    const mouse = async (type, x, y, extra = {}) => {
      await cdp.send('Input.dispatchMouseEvent', { type, x, y, button: 'left', clickCount: 1, ...extra }, sessionId);
    };
    const close = async () => { await cdp.send('Target.closeTarget', { targetId }); };
    return { width, height, evaluate, shot, mouse, errors, close };
  };

  const builderStand = async (settings = { theme: 'light', language: 'ru' }) => {
    const page = await openPage(`${baseUrl}/builder.html`, {
      width: 1600, height: 1000, wait: 2300, stub: stubSource(settings),
    });
    return page;
  };

  /* ============ 1. roles.html: фон покрывает документ при прокрутке ============ */
  const rolesRows = [];
  for (const [width, height] of [[1280, 720], [1440, 900], [390, 844]]) {
    const page = await openPage(`${baseUrl}/roles.html`, { width, height, mobile: width < 500, wait: 1800 });
    const stateTop = await page.evaluate(ROLES_STATE);
    const scrolled = await page.evaluate(ROLES_SCROLL);
    await sleep(350);
    const stateBottom = await page.evaluate(ROLES_STATE);
    const dataUrl = await page.shot(`roles-${width}x${height}-bottom.png`);
    const sample = await page.evaluate(`${SAMPLE_BOTTOM}(${JSON.stringify(`data:image/png;base64,${dataUrl}`)})`);
    /* Тот же экран, но с transform у предка: «fixed» перестаёт быть
       фиксированным — это и есть механизм обрыва фона. */
    await page.evaluate(ROLES_BREAK);
    await sleep(250);
    await page.evaluate(ROLES_SCROLL);
    await sleep(350);
    const stateBroken = await page.evaluate(ROLES_STATE);
    const brokenUrl = await page.shot(`roles-${width}x${height}-broken-transform.png`);
    const brokenSample = await page.evaluate(`${SAMPLE_BOTTOM}(${JSON.stringify(`data:image/png;base64,${brokenUrl}`)})`);
    rolesRows.push({ size: `${width}x${height}`, stateTop, scrolled, stateBottom, sample, stateBroken, brokenSample, errors: page.errors });
    await page.close();
  }
  note('roles', rolesRows);

  /* computed style отдаёт center как «50% 50%» — принимаем обе записи. */
  const centred = (value) => {
    const text = String(value || '');
    return text.includes('center') || text.includes('50%');
  };
  const rolesOk = rolesRows.every((row) =>
    row.stateTop.bg
    && row.stateTop.bg.position === 'fixed'
    && String(row.stateTop.bg.attachment).includes('fixed')
    && String(row.stateTop.bg.size).includes('cover')
    && centred(row.stateTop.bg.positionXY)
    && row.stateTop.bodyBefore.position === 'fixed'
    && String(row.stateTop.bodyBefore.size).includes('cover')
    && String(row.stateTop.bodyBefore.attachment).includes('fixed')
    && centred(row.stateTop.bodyBefore.positionXY)
    && row.stateTop.bodyBefore.content !== 'none'
    && row.stateBottom.bg.coversViewport
    && row.sample.bodyLike < 3
    && row.brokenSample.bodyLike < 3
    /* На «коротком» экране прокрутки нет, поэтому фон и так покрывает вьюпорт;
       если прокрутка есть — сломанный fixed обязан обнажить низ. */
    && (row.scrolled.screenMax < 20 || row.stateBroken.bg.coversViewport === false));
  check('roles.html: фон закреплён (fixed/cover/center) и покрывает вьюпорт после прокрутки', rolesOk,
    JSON.stringify(rolesRows.map((row) => [row.size, row.stateTop.bg, row.stateBottom.bg.coversViewport, row.sample.bodyLike, row.brokenSample.bodyLike, row.scrolled.screenMax, row.stateBroken.bg.coversViewport])));
  check('roles.html: независимый фиксированный слой body::before закрывает вьюпорт, даже когда fixed у фона сломан transform-ом предка',
    rolesRows.every((row) => (row.scrolled.screenMax < 20 || row.stateBroken.bg.coversViewport === false) && row.brokenSample.bodyLike < 3),
    JSON.stringify(rolesRows.map((row) => [row.size, row.stateBroken.bg.bottom, row.brokenSample.bodyLike])));
  check('roles.html: ни одна проверка не вызвала исключений JS', rolesRows.every((row) => row.errors.length === 0),
    JSON.stringify(rolesRows.map((row) => [row.size, row.errors.slice(0, 2)])));

  /* ============ 2. маршрут не пересекает карточку-приёмника ============ */
  /* Раскладки 3×3 с дрожанием позиций и высот — на них ломался старый выбор
     кандидата (все «правильные» варианты упирались в соседнюю карточку, и в
     силу вступал последний кандидат БЕЗ проверок). */
  const LAYOUT_MIXED = [
    { x: 74, y: 122, opts: 3 }, { x: 452, y: 138, opts: 5 }, { x: 792, y: 116, opts: 4 },
    { x: 96, y: 486, opts: 6 }, { x: 430, y: 512, opts: 2 }, { x: 806, y: 500, opts: 5 },
    { x: 70, y: 848, opts: 4 }, { x: 466, y: 836, opts: 3 }, { x: 812, y: 862, opts: 6 },
  ];
  /* Эта раскладка — из фаззинга рандомных сеток (сид 20261120, раскладка 3):
     именно на ней «до» рисовало линию по полю приёмника в 3 из 9 пар. */
  const LAYOUT_SEEDED = [
    { x: 119, y: 126, opts: 5 }, { x: 468, y: 126, opts: 5 }, { x: 772, y: 126, opts: 2 },
    { x: 119, y: 474, opts: 4 }, { x: 468, y: 474, opts: 6 }, { x: 772, y: 474, opts: 5 },
    { x: 119, y: 850, opts: 4 }, { x: 468, y: 850, opts: 2 }, { x: 772, y: 850, opts: 6 },
  ];
  /* Приёмник правее источника в ТОМ ЖЕ ряду: линия не имеет права пересечь его
     поле по дороге к левой границе. */
  const LAYOUT_SAME_ROW = [
    { x: 80, y: 200, opts: 4 }, { x: 430, y: 204, opts: 4 }, { x: 800, y: 196, opts: 4 },
    { x: 100, y: 620, opts: 4 }, { x: 450, y: 616, opts: 4 }, { x: 810, y: 624, opts: 4 },
  ];
  /* Межраздельные связи: два раздела, приёмник в другом разделе — и справа, и
     слева, и на ряд ниже. */
  const LAYOUT_SECTIONS = [
    { x: 80, y: 150, opts: 4, sid: 1 }, { x: 430, y: 150, opts: 5, sid: 1 }, { x: 80, y: 520, opts: 3, sid: 1 },
    { x: 900, y: 520, opts: 4, sid: 2 }, { x: 1250, y: 520, opts: 4, sid: 2 }, { x: 900, y: 900, opts: 5, sid: 2 },
  ];

  const routePage = await builderStand();
  const routeRuns = [];
  for (const [name, layout] of [['mixed', LAYOUT_MIXED], ['seeded', LAYOUT_SEEDED], ['sameRow', LAYOUT_SAME_ROW], ['sections', LAYOUT_SECTIONS]]) {
    await routePage.evaluate(buildLayout(layout));
    await sleep(400);
    const matrix = await routePage.evaluate(ROUTE_MATRIX);
    routeRuns.push({ name, matrix });
    note(`route-${name}`, {
      pairs: matrix.pairs,
      targetHits: matrix.targetHits.length,
      otherHits: matrix.otherHits.length,
      underTargets: matrix.underTargets.length,
      overMissing: matrix.overMissing.length,
      firstTarget: matrix.targetHits.slice(0, 3),
      firstUnder: matrix.underTargets.slice(0, 2),
    });
  }
  const routeClean = routeRuns.every((run) => run.matrix.targetHits.length === 0 && run.matrix.otherHits.length === 0);
  check('стрелка не заходит на карточку-приёмник (все пары, четыре раскладки)', routeClean,
    JSON.stringify(routeRuns.map((run) => [run.name, run.matrix.pairs, run.matrix.targetHits.slice(0, 3), run.matrix.otherHits.slice(0, 3)])));
  check('стрелка не заходит и на остальные карточки', routeRuns.every((run) => run.matrix.otherHits.length === 0),
    JSON.stringify(routeRuns.map((run) => [run.name, run.matrix.otherHits.slice(0, 3)])));

  /* ============ 2b. v278: обход приёмника ТОЛЬКО сверху ============ */
  const allUnder = [];
  const allOverMissing = [];
  routeRuns.forEach((run) => {
    run.matrix.underTargets.forEach((item) => allUnder.push({ layout: run.name, ...item }));
    run.matrix.overMissing.forEach((item) => allOverMissing.push({ layout: run.name, ...item }));
  });
  note('route-under-target', { under: allUnder.length, overMissing: allOverMissing.length, firstUnder: allUnder.slice(0, 3) });
  check('стрелка НЕ проходит под карточкой-приёмником: ни одной точки ниже target.bottom − 2 в полосе X цели (все пары, четыре раскладки)',
    allUnder.length === 0,
    JSON.stringify(allUnder.slice(0, 4)));
  check('подход к приёмнику — СВЕРХУ: если источник правее цели, линия проходит над её верхней границей (min Y в полосе X < target.top)',
    allOverMissing.length === 0,
    JSON.stringify(allOverMissing.slice(0, 4)));

  /* Пары по направлениям отдельно: «тот же ряд», «нижний ряд», «межраздельный» —
     на них дефект «линия под целью» виден глазом, каждый снимается в файл. */
  const DETOUR_PAIRS = [
    { name: 'same-row', title: 'тот же ряд (цель левее источника)', layout: LAYOUT_SAME_ROW, from: 2, to: 1 },
    { name: 'lower-row', title: 'нижний ряд (цель ниже и левее)', layout: LAYOUT_SEEDED, from: 2, to: 4 },
    { name: 'between-sections', title: 'межраздельный (цель в другом разделе выше и левее)', layout: LAYOUT_SECTIONS, from: 4, to: 1 },
  ];
  const detourRows = [];
  for (const spec of DETOUR_PAIRS) {
    await routePage.evaluate(buildLayout(spec.layout));
    await sleep(350);
    await routePage.evaluate(renderPair(spec.from, spec.to));
    await sleep(450);
    const result = await routePage.evaluate(PAIR_CHECK(spec.from, spec.to));
    await routePage.shot(`detour-${spec.name}-target.png`);
    detourRows.push({ name: spec.name, title: spec.title, from: spec.from, to: spec.to, result });
  }
  note('route-detour-pairs', detourRows);
  check('обход цели сверху на парах «тот же ряд / нижний ряд / межраздельный»: под целью ноль точек, над верхней границей проходит линия',
    detourRows.every((row) => row.result && row.result.underHits === 0 && row.result.overTop === true),
    JSON.stringify(detourRows.map((row) => [row.title, row.result && row.result.underHits, row.result && row.result.gap, row.result && row.result.overTop])));

  /* Та же пара на масштабах 40 / 67 / 100 / 160 % и после перетаскивания
     карточки (маршрут считается в layout-единицах и не зависит от масштаба).
     v278: пара взята «цель левее источника» — именно она обязана обходить цель
     сверху, поэтому масштабы проверяют и этот случай. */
  await routePage.evaluate(buildLayout(LAYOUT_MIXED));
  await sleep(300);
  await routePage.evaluate(renderPair(3, 1));
  await sleep(300);
  const zoomRows = [];
  for (const level of [0.4, 0.67, 1, 1.6]) {
    await routePage.evaluate(setZoom(level));
    await sleep(450);
    zoomRows.push({ level, result: await routePage.evaluate(PAIR_CHECK(3, 1)) });
  }
  await routePage.evaluate(setZoom(1));
  await sleep(350);
  await routePage.shot('route-pair-3-1-same-row.png');
  await routePage.evaluate(renderPair(1, 3));
  await sleep(350);
  await routePage.shot('route-pair-1-3-mixed.png');
  await routePage.evaluate(renderPair(1, 5));
  await sleep(350);
  await routePage.shot('route-pair-1-5-mixed.png');
  note('route-zoom', zoomRows);
  check('пара «в тот же ряд»: приёмник не пересечён на 40/67/100/160 %',
    zoomRows.every((row) => row.result && row.result.targetHits === 0),
    JSON.stringify(zoomRows.map((row) => [row.level, row.result && row.result.targetHits, row.result && row.result.at])));
  check('пара «в тот же ряд» после зума: цель не под линией, а над ней — underHits 0 и обход сверху на 40/67/100/160 %',
    zoomRows.every((row) => row.result && row.result.underHits === 0 && row.result.overTop === true),
    JSON.stringify(zoomRows.map((row) => [row.level, row.result && row.result.underHits, row.result && row.result.gap, row.result && row.result.overTop])));

  /* После перетаскивания карточки: жёст настоящий (mousedown/mousemove/mouseup). */
  const dragInfo = await routePage.evaluate(`(()=>{
    const wrap=document.getElementById('canvasWrapper');
    const el=document.querySelector('#canvasStage .node[data-id="2"]');
    if(!el||!wrap)return null;
    wrap.scrollTop=Math.max(0,el.offsetTop-200);
    const r=el.getBoundingClientRect();
    return {x:Math.round(r.left+10),y:Math.round(r.bottom-12),before:[questions.find((q)=>q.id===2).x,questions.find((q)=>q.id===2).y]};
  })()`);
  if (dragInfo) {
    await routePage.mouse('mousePressed', dragInfo.x, dragInfo.y);
    for (const step of [12, 26, 40]) {
      await routePage.mouse('mouseMoved', dragInfo.x + step, dragInfo.y + Math.round(step * 0.8));
      await sleep(80);
    }
    await routePage.mouse('mouseReleased', dragInfo.x + 40, dragInfo.y + 32);
    await sleep(600);
  }
  await routePage.evaluate(renderPair(1, 3));
  await sleep(500);
  const afterDrag = await routePage.evaluate(PAIR_CHECK(1, 3));
  await routePage.shot('route-pair-1-3-after-drag.png');
  /* v278: после перетаскивания — пара «цель левее источника» (карточка 3 ушла
     вправо и вниз): линия обязана обойти цель сверху, под целью точек нет. */
  await routePage.evaluate(renderPair(3, 1));
  await sleep(450);
  const afterDragOver = await routePage.evaluate(PAIR_CHECK(3, 1));
  await routePage.shot('route-pair-3-1-after-drag.png');
  note('route-after-drag', { dragInfo, afterDrag, afterDragOver });
  check('после перетаскивания карточки приёмник по-прежнему не пересечён', afterDrag && afterDrag.targetHits === 0,
    JSON.stringify(afterDrag));
  check('после перетаскивания карточки цель обходится сверху: underHits 0 и линия над верхней границей',
    afterDragOver && afterDragOver.underHits === 0 && afterDragOver.overTop === true,
    JSON.stringify(afterDragOver));
  check('сценарий маршрутов прошёл без исключений JS', routePage.errors.length === 0, JSON.stringify(routePage.errors.slice(0, 3)));
  await routePage.close();

  /* ============ 4. автоскролл при протяжке связи ============ */
  const scrollPage = await builderStand();
  const scrollStand = await scrollPage.evaluate(AUTO_SCROLL_STAND);
  await sleep(400);
  await scrollPage.evaluate(RESET_SCROLL);
  const start = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
  const lastNode = start.nodes[start.nodes.length - 1];
  const targetWasHidden = lastNode && lastNode.top > start.wrap.bottom - 20;
  note('autoscroll-start', { stand: scrollStand, start, targetWasHidden, lastNode });
  check('стенд автоскролла: последняя карточка выше кадра (есть что прокручивать)', !!targetWasHidden,
    JSON.stringify({ lastNode, wrap: start.wrap }));

  if (start.port) {
    const cx = start.wrap.left + Math.round(start.wrap.w / 2);
    await scrollPage.mouse('mousePressed', start.port.x, start.port.y);
    await sleep(120);
    /* Обычное движение в середине холста — прокрутка обязана стоять. */
    await scrollPage.mouse('mouseMoved', cx, start.wrap.top + Math.round(start.wrap.h / 2));
    await sleep(350);
    const mid = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
    /* Курсор уходит к нижней границе холста — включается горячая зона. */
    await scrollPage.mouse('mouseMoved', cx, start.wrap.bottom - 12);
    await sleep(900);
    const afterHold = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
    await scrollPage.shot('autoscroll-4-during-drag.png');
    /* Из горячей зоны обратно в середину — прокрутка должна остановиться. */
    await scrollPage.mouse('mouseMoved', cx, start.wrap.top + Math.round(start.wrap.h / 2));
    await sleep(450);
    const afterStop = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
    await sleep(450);
    const afterStop2 = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
    /* Отпускание на карточке, которая до протяжки была за кадром. */
    const releasePoint = await scrollPage.evaluate(`(()=>{
      const nodes=[...document.querySelectorAll('#canvasStage .node')];
      const n=nodes[nodes.length-1];
      if(!n)return null;
      const r=n.getBoundingClientRect();
      const wrap=document.getElementById('canvasWrapper').getBoundingClientRect();
      const y=Math.min(r.top+12,wrap.bottom-8);
      const x=Math.min(Math.max(r.left+12,wrap.left+4),wrap.right-8);
      const hit=document.elementFromPoint(x,y);
      return {x:Math.round(x),y:Math.round(y),cardId:Number(n.dataset.id),inside:hit?!!hit.closest('.node'):false,cross:!!(hit&&hit.classList.contains('node-connect-zone'))||!!(hit&&hit.closest('.port-dot'))};
    })()`);
    if (releasePoint) {
      await scrollPage.mouse('mouseReleased', releasePoint.x, releasePoint.y);
      await sleep(700);
    }
    const finish = await scrollPage.evaluate(AUTO_SCROLL_FINISH);
    await scrollPage.shot('autoscroll-5-after-release.png');
    note('autoscroll-run', { mid, afterHold, afterStop, afterStop2, releasePoint, finish });

    const scrollGain = afterHold.scrollTop - start.scrollTop;
    check('протяжка связи: холст доезжает к нижней границе (>100 px)',
      scrollGain > 100, JSON.stringify({ before: start.scrollTop, after: afterHold.scrollTop, gain: scrollGain }));
    check('обычное движение в середине холста не прокручивает его',
      Math.abs(mid.scrollTop - start.scrollTop) <= 1, JSON.stringify({ before: start.scrollTop, mid: mid.scrollTop }));
    check('стрелка следует за курсором после автоскролла (острие превью у курсора)',
      (() => {
        if (!afterHold.previewEnd) return false;
        /* Курсор стоит на одной точке экрана; после прокрутки та же точка холста
           ниже, поэтому острие превью обязано совпасть с ней в координатах
           холста: (clientY - stage.top) / zoom. */
        const expectedY = (start.wrap.bottom - 12 - afterHold.stage.top) / afterHold.zoom;
        return Math.abs(afterHold.previewEnd.y - expectedY) <= 8;
      })(), JSON.stringify({ previewEnd: afterHold.previewEnd, cursorY: start.wrap.bottom - 12, zoom: afterHold.zoom }));
    check('вне горячей зоны автоскролл останавливается',
      Math.abs(afterStop2.scrollTop - afterStop.scrollTop) <= 2,
      JSON.stringify({ stop1: afterStop.scrollTop, stop2: afterStop2.scrollTop }));
    check('отпускание создаёт связь с карточкой, которая была за кадром',
      !!(releasePoint && finish.last && finish.last.from === 1 && finish.last.to === releasePoint.cardId),
      JSON.stringify({ releasePoint, finish }));
    check('после автоскролла карточка-приёмник стала видимой',
      !!(releasePoint && releasePoint.inside), JSON.stringify(releasePoint));
  } else {
    check('протяжка связи: порт найден', false, 'нет .port-dot у первой карточки');
  }
  check('сценарий автоскролла прошёл без исключений JS', scrollPage.errors.length === 0, JSON.stringify(scrollPage.errors.slice(0, 3)));

  /* То же для перетаскивания КАРТОЧКИ (не связи): карточка уходит к нижнему
     краю холста и тянет прокрутку за собой, оставаясь под курсором. */
  await scrollPage.evaluate(AUTO_SCROLL_STAND);
  await sleep(400);
  await scrollPage.evaluate(RESET_SCROLL);
  const dragStart = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
  if (dragStart.nodes.length) {
    const card = dragStart.nodes[0];
    const grabX = Math.round(card.left + 24);
    const grabY = Math.round(card.top + 18);
    const grabOffset = grabY - Math.round(card.top);
    const cx = dragStart.wrap.left + Math.round(dragStart.wrap.w / 2);
    const hotY = dragStart.wrap.bottom - 12;
    await scrollPage.mouse('mousePressed', grabX, grabY);
    await sleep(120);
    await scrollPage.mouse('mouseMoved', cx, hotY - 120);
    await sleep(120);
    await scrollPage.mouse('mouseMoved', cx, hotY);
    await sleep(900);
    const afterCardHold = await scrollPage.evaluate(AUTO_SCROLL_PROBE);
    const heldCard = afterCardHold.nodes[0];
    await scrollPage.shot('autoscroll-6-card-drag.png');
    await scrollPage.mouse('mouseReleased', cx, hotY);
    await sleep(500);
    const dragGain = afterCardHold.scrollTop - dragStart.scrollTop;
    const cardUnderCursor = heldCard ? Math.abs(heldCard.top + grabOffset - hotY) <= 24 : false;
    note('card-drag-autoscroll', { dragStart: dragStart.scrollTop, afterCardHold: afterCardHold.scrollTop, dragGain, heldCard, hotY, grabOffset, cardUnderCursor });
    check('перетаскивание карточки к нижнему краю: холст едет и карточка остаётся под курсором',
      dragGain > 100 && cardUnderCursor,
      JSON.stringify({ gain: dragGain, heldCardTop: heldCard && heldCard.top, hotY, grabOffset }));
  }
  await scrollPage.close();

  /* ============ 9. клик по разделу прокручивает холст к разделу ============ */
  const sectionPage = await builderStand();
  const sectionStand = await sectionPage.evaluate(SECTION_STAND);
  await sleep(600);
  const beforeClick = await sectionPage.evaluate(SECTION_STATE);
  const clickPoint = await sectionPage.evaluate(SECTION_CLICK_POINT);
  note('section-click-point', clickPoint);
  if (clickPoint && clickPoint.x) {
    await sectionPage.mouse('mousePressed', clickPoint.x, clickPoint.y);
    await sectionPage.mouse('mouseReleased', clickPoint.x, clickPoint.y);
  } else {
    await sectionPage.evaluate("(()=>{const heads=[...document.querySelectorAll('#sectionList .section-head')];if(heads[2])heads[2].click();return true})()");
  }
  await sleep(1200);
  const afterClick = await sectionPage.evaluate(SECTION_STATE);
  await sectionPage.shot('section-click-9.png');
  note('section-click', { stand: sectionStand, beforeClick, afterClick });
  const clickedId = afterClick.selectedSectionId;
  const frame = (afterClick.blocks || []).find((block) => block.id === clickedId);
  const frameVisible = frame && frame.bottom > afterClick.wrap.top && frame.top < afterClick.wrap.bottom
    && frame.right > afterClick.wrap.left && frame.left < afterClick.wrap.right;
  const centreOffset = frame ? Math.abs((frame.top + frame.bottom) / 2 - (afterClick.wrap.top + afterClick.wrap.bottom) / 2) : null;
  /* Ожидаемая прокрутка: центр рамки в центр видимой области, с ограничением
     пределами прокрутки холста (за ними «по центру» физически невозможно). */
  const clamp = (value, max) => Math.max(0, Math.min(max, value));
  const expectedTop = frame ? clamp((frame.layoutTop + frame.layoutH / 2) * afterClick.zoom - afterClick.wrap.h / 2, afterClick.scrollMaxTop) : null;
  const expectedLeft = frame ? clamp((frame.layoutLeft + frame.layoutW / 2) * afterClick.zoom - afterClick.wrap.w / 2, afterClick.scrollMaxLeft) : null;
  check('клик по разделу: холст прокрутился (scrollTop изменился)',
    Math.abs(afterClick.scrollTop - beforeClick.scrollTop) > 40,
    JSON.stringify({ before: beforeClick.scrollTop, after: afterClick.scrollTop }));
  check('клик по разделу: рамка в кадре, прокрутка = «центр рамки в центр холста» (с ограничением пределов)',
    !!frameVisible
    && expectedTop !== null
    && Math.abs(afterClick.scrollTop - Math.round(expectedTop)) <= 4
    && Math.abs(afterClick.scrollLeft - Math.round(expectedLeft)) <= 4,
    JSON.stringify({ frame, wrap: afterClick.wrap, centreOffset, expectedTop, expectedLeft, scroll: [afterClick.scrollTop, afterClick.scrollLeft], max: [afterClick.scrollMaxTop, afterClick.scrollMaxLeft] }));
  check('клик по разделу: раздел выделен как раньше (один активный, он же выбранный)',
    afterClick.activeHeads === 1 && afterClick.activeIndex === 2 && clickedId === 3,
    JSON.stringify({ activeHeads: afterClick.activeHeads, activeIndex: afterClick.activeIndex, clickedId }));
  check('клик по разделу не запустил переименование и не изменил структуру',
    afterClick.renameOpen === false
    && JSON.stringify(afterClick.sectionsOrder) === JSON.stringify(beforeClick.sectionsOrder)
    && afterClick.questionsCount === beforeClick.questionsCount,
    JSON.stringify({ renameOpen: afterClick.renameOpen, order: afterClick.sectionsOrder, questions: afterClick.questionsCount }));
  check('сценарий клика по разделу прошёл без исключений JS', sectionPage.errors.length === 0, JSON.stringify(sectionPage.errors.slice(0, 3)));
  await sectionPage.close();

  /* ============ 10. двойной клик по строке панели — прокрутка холста ============ */
  /* Стенд тот же, что у раздела 9: три раздела по два вопроса, ряды 120/800/1480 —
     карточка третьего раздела гарантированно за кадром, есть куда прокручивать. */
  const dblPage = await builderStand();
  const dblStand = await dblPage.evaluate(SECTION_STAND);
  await sleep(700);
  await dblPage.evaluate(RESET_SCROLL);
  await sleep(250);
  const dblBefore = await dblPage.evaluate(DBLCLICK_STATE);
  const rowPoint = await dblPage.evaluate(QUESTION_ROW_POINT(5));
  note('dblclick-stand', { stand: dblStand, point: rowPoint, before: { scrollTop: dblBefore.scrollTop, scrollLeft: dblBefore.scrollLeft } });
  const clickOnce = async (x, y) => {
    await dblPage.mouse('mousePressed', x, y, { clickCount: 1 });
    await dblPage.mouse('mouseReleased', x, y, { clickCount: 1 });
  };
  /* Двойной клик: два настоящих клика, у второго clickCount = 2 (как у браузера). */
  const clickDouble = async (x, y) => {
    await clickOnce(x, y);
    await sleep(70);
    await dblPage.mouse('mousePressed', x, y, { clickCount: 2 });
    await dblPage.mouse('mouseReleased', x, y, { clickCount: 2 });
  };
  check('стенд двойного клика: строка вопроса найдена, карточка за кадром', !!rowPoint && dblBefore.scrollTop === 0,
    JSON.stringify({ rowPoint, scrollTop: dblBefore.scrollTop, wrap: dblBefore.wrap }));

  /* Одинарный клик — прежнее поведение: строка выбрана, холст стоит на месте. */
  if (rowPoint) await clickOnce(rowPoint.x, rowPoint.y);
  await sleep(700);
  const afterSingle = await dblPage.evaluate(DBLCLICK_STATE);
  note('dblclick-single', afterSingle);
  check('одинарный клик по вопросу: строка выбрана, холст НЕ прокручен',
    afterSingle.selectedQuestionId === 5
    && afterSingle.activeQuestionRow === 5
    && Math.abs(afterSingle.scrollTop - dblBefore.scrollTop) <= 1,
    JSON.stringify({ selected: afterSingle.selectedQuestionId, active: afterSingle.activeQuestionRow, scroll: [dblBefore.scrollTop, afterSingle.scrollTop] }));

  /* Двойной клик по строке вопроса третьего раздела. */
  if (rowPoint) await clickDouble(rowPoint.x, rowPoint.y);
  await sleep(320);
  const afterDblEarly = await dblPage.evaluate(DBLCLICK_STATE);
  await sleep(1500);
  const afterDbl = await dblPage.evaluate(DBLCLICK_STATE);
  await dblPage.shot('dblclick-question-10.png');
  note('dblclick-question', { early: afterDblEarly, after: afterDbl });
  const expTop = afterDbl.nodeLayout
    ? Math.max(0, Math.min(afterDbl.scrollMaxTop, (afterDbl.nodeLayout.top + afterDbl.nodeLayout.h / 2) * afterDbl.zoom - afterDbl.wrap.h / 2))
    : null;
  check('двойной клик по вопросу третьего раздела: холст прокрутился (scrollTop изменился)',
    afterDbl.scrollTop - dblBefore.scrollTop > 40,
    JSON.stringify({ before: dblBefore.scrollTop, after: afterDbl.scrollTop }));
  check('двойной клик по вопросу: карточка в кадре и по центру видимой области (с ограничением пределов)',
    !!afterDbl.node && afterDbl.node.inView === true && expTop !== null && Math.abs(afterDbl.scrollTop - Math.round(expTop)) <= 4,
    JSON.stringify({ node: afterDbl.node, nodeLayout: afterDbl.nodeLayout, wrap: afterDbl.wrap, expTop, scroll: [afterDbl.scrollTop, afterDbl.scrollLeft] }));
  check('двойной клик по вопросу: строка и карточка выделены (selectedQuestionId, .active в панели)',
    afterDbl.selectedQuestionId === 5 && afterDbl.selectedSectionId === 3 && afterDbl.activeQuestionRow === 5 && afterDbl.activeHeads === 1 && afterDbl.activeHeadIndex === 2,
    JSON.stringify({ selected: afterDbl.selectedQuestionId, section: afterDbl.selectedSectionId, activeRow: afterDbl.activeQuestionRow, heads: afterDbl.activeHeads, headIndex: afterDbl.activeHeadIndex }));
  check('двойной клик по вопросу: элемент подсвечен (.hd-scroll-focus ещё висит в момент прокрутки)',
    afterDblEarly.flash === true, JSON.stringify({ early: afterDblEarly.flash, after: afterDbl.flash }));
  check('двойной клик по вопросу не запустил переименование', afterDbl.renameOpen === false, JSON.stringify({ renameOpen: afterDbl.renameOpen }));

  /* Двойной клик по шапке раздела (третий раздел). */
  await dblPage.evaluate(RESET_SCROLL);
  await sleep(250);
  const sectionPoint = await dblPage.evaluate(SECTION_CLICK_POINT);
  const beforeSectionDbl = await dblPage.evaluate(DBLCLICK_STATE);
  if (sectionPoint && sectionPoint.x) {
    await clickDouble(sectionPoint.x, sectionPoint.y);
  } else {
    await dblPage.evaluate("(()=>{const heads=[...document.querySelectorAll('#sectionList .section-head')];if(heads[2]){heads[2].click();heads[2].click()}return true})()");
  }
  await sleep(320);
  const sectionDblEarly = await dblPage.evaluate(DBLCLICK_STATE);
  await sleep(1500);
  const afterSectionDbl = await dblPage.evaluate(DBLCLICK_STATE);
  await dblPage.shot('dblclick-section-10.png');
  note('dblclick-section', { point: sectionPoint, before: beforeSectionDbl, early: sectionDblEarly, after: afterSectionDbl });
  const sectionFrame = (afterSectionDbl.frames || []).find((item) => item.id === 3) || null;
  const sectionExpectedTop = sectionFrame
    ? Math.max(0, Math.min(afterSectionDbl.scrollMaxTop, (sectionFrame.layoutTop + sectionFrame.layoutH / 2) * afterSectionDbl.zoom - afterSectionDbl.wrap.h / 2))
    : null;
  check('двойной клик по разделу: холст прокрутился и рамка третьего раздела в кадре',
    !!sectionFrame && sectionFrame.inView === true
    && afterSectionDbl.scrollTop - beforeSectionDbl.scrollTop > 40
    && sectionExpectedTop !== null
    && Math.abs(afterSectionDbl.scrollTop - Math.round(sectionExpectedTop)) <= 4,
    JSON.stringify({ frame: sectionFrame, before: beforeSectionDbl.scrollTop, after: afterSectionDbl.scrollTop, expected: sectionExpectedTop, wrap: afterSectionDbl.wrap }));
  check('двойной клик по разделу: раздел выделен как раньше и переименование не открылось',
    afterSectionDbl.activeHeads === 1 && afterSectionDbl.activeHeadIndex === 2 && afterSectionDbl.selectedSectionId === 3 && afterSectionDbl.renameOpen === false,
    JSON.stringify({ heads: afterSectionDbl.activeHeads, index: afterSectionDbl.activeHeadIndex, selected: afterSectionDbl.selectedSectionId, renameOpen: afterSectionDbl.renameOpen }));
  check('двойной клик по разделу: рамка подсвечена (.hd-scroll-focus)',
    sectionDblEarly.flash === true, JSON.stringify({ early: sectionDblEarly.flash }));

  /* Inline-переименование раздела живо: кнопка номера открывает редактор и
     холст при этом не прыгает (обработчик двойного клика её не перехватывает). */
  const indexPoint = await dblPage.evaluate(`(()=>{
    const btn=document.querySelector('#sectionList .section-head .section-index-btn');
    if(!btn)return null;
    const r=btn.getBoundingClientRect();
    return {x:Math.round(r.left+r.width/2),y:Math.round(r.top+r.height/2)};
  })()`);
  if (indexPoint) {
    await clickOnce(indexPoint.x, indexPoint.y);
    await sleep(400);
  }
  const renameState = await dblPage.evaluate(`(()=>({
    open:!!document.querySelector('#sectionList .section-head.is-renaming')||!!document.querySelector('#sectionList input[data-hd-renaming="1"]'),
    scrollTop:Math.round(document.getElementById('canvasWrapper').scrollTop)
  }))()`);
  check('inline-переименование раздела работает: кнопка номера открывает редактор, холст не прыгает',
    !!indexPoint && renameState.open === true && Math.abs(renameState.scrollTop - afterSectionDbl.scrollTop) <= 2,
    JSON.stringify({ indexPoint, renameState, sectionScroll: afterSectionDbl.scrollTop }));
  if (indexPoint) {
    /* Закрываем редактор Escape-ом, чтобы не оставлять открытый input. */
    await dblPage.mouse('mousePressed', indexPoint.x, indexPoint.y, { clickCount: 1 });
    await dblPage.mouse('mouseReleased', indexPoint.x, indexPoint.y, { clickCount: 1 });
    await dblPage.evaluate("(()=>{const i=document.querySelector('#sectionList input[data-hd-renaming=\"1\"]');if(i){i.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));}return true})()");
    await sleep(250);
  }
  check('сценарий двойного клика прошёл без исключений JS', dblPage.errors.length === 0, JSON.stringify(dblPage.errors.slice(0, 3)));
  await dblPage.close();

  /* ---------- итог ---------- */
  const failed = results.filter((result) => !result.ok);
  const lines = results.map((result) => `  ${result.ok ? 'ok  ' : 'FAIL'} ${result.name}${result.ok ? '' : `\n        ${result.detail.slice(0, 500)}`}`);
  console.log('');
  console.log('──────────────────────────────────────────────────────────────────────────────');
  console.log(`UX-правки (v277–v278): ${results.length - failed.length} из ${results.length} проверок`);
  console.log('──────────────────────────────────────────────────────────────────────────────');
  console.log(lines.join('\n'));
  console.log('──────────────────────────────────────────────────────────────────────────────');
  writeFileSync(join(outDir, 'report.json'), JSON.stringify({ results, evidence }, null, 2));
  console.log(`Скриншоты и report.json: ${outDir}`);
  cleanup();
  server.close();
  process.exit(failed.length ? 1 : 0);
}

main().catch((error) => {
  console.error(error.stack || error.message || String(error));
  process.exit(1);
});
