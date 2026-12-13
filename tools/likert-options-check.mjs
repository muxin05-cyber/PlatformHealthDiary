#!/usr/bin/env node
/**
 * likert-options-check.mjs — браузерный стенд для правок 10 и 11 конструктора.
 *
 * Что проверяет (builder.html, headless Chrome, без puppeteer и node_modules):
 *   1. Шкала Лайкерта: переключатель «5 баллов / 7 баллов» в правой панели
 *      обновляет модель (likertMax и options), первые подписи сохраняются,
 *      новые позиции получают номер балла. 5 → 7 → 5 без ошибок.
 *   2. Определение после правки: options — массив строк, likertMin/likertMax
 *      согласованы, scoring-engine считает такой вопрос как раньше (числовой
 *      ответ по диапазону шкалы).
 *   3. Удаление вариантов ответа сжимает карточку и раздел: карточка становится
 *      ниже и не съезжает вниз, ряд ниже поднимается, рамка раздела становится
 *      ниже, стрелки перерисовываются точно по портам (нет висящих стрелок).
 *   4. Undo возвращает высоты, позиции и рамки.
 *
 * Запуск: node tools/likert-options-check.mjs [outDir] [--verbose]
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
/* HD_PROJECT_DIR — прогнать стенд на копии проекта (например, на версии из HEAD,
   чтобы снять «до» и сравнить со «после»). */
const projectDir = process.env.HD_PROJECT_DIR ? resolve(process.env.HD_PROJECT_DIR) : join(repoRoot, 'HealthDiary_Constructor');
const args = process.argv.slice(2);
const outDir = args.find((a) => !a.startsWith('--')) || join(repoRoot, 'docs', 'audit-likert-options');
const verbose = args.includes('--verbose');
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

const sleep = (ms) => new Promise((done) => setTimeout(done, ms));

const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8',
  '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.webp': 'image/webp',
  '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.woff': 'font/woff', '.woff2': 'font/woff2',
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
      } catch { return; }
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
  on(listener) { this.listeners.push(listener); }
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
const stubSource = `
(function(){
  try{
    localStorage.clear();
    sessionStorage.clear();
    localStorage.setItem('healthdiary_builder_payload_v1', JSON.stringify(JSON.stringify({
      currentSurveyId:'check-likert-1',
      surveyMeta:{title:'Проверка Лайкерта',nextQuestionId:1},
      questions:[],sections:[],rules:[]
    })));
    localStorage.setItem('healthdiary_creator_settings_v1', JSON.stringify({theme:'light',language:'ru'}));
    sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'creator',name:'Тест',email:'test@example.com'}));
  }catch(e){}
})();
`;

/* Стенд «сетка»: раздел A — два ряда (в первом карточка с 4 вариантами и
   карточка с 2), раздел B — ниже. Связи: по варианту ответа из Q1 в Q2 и
   последовательные ниже — так видно и стрелку от порта варианта, и пересчёт. */
const BUILD_GRID = `(()=>{
  sections.length=0; questions.length=0; rules.length=0;
  const mkSection=(title)=>{const s={id:(sections.length?sections[sections.length-1].id:0)+1,title,description:'',collapsed:false};sections.push(s);return s};
  const mkQ=(sid,x,y,text,options)=>{const q={id:(questions.length?Math.max(...questions.map(q=>q.id)):0)+1,sectionId:sid,x,y,text,type:'single',options:options.slice(),scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
  const A=mkSection('Раздел A'),B=mkSection('Раздел B');
  const four=['Почти никогда','Иногда','Часто','Почти всегда'];
  const two=['Да','Нет'];
  const q1=mkQ(A.id,80,120,'Вопрос A1',four);
  const q2=mkQ(A.id,425,120,'Вопрос A2',two);
  const q3=mkQ(A.id,80,444,'Вопрос A3',two);
  const q4=mkQ(A.id,425,444,'Вопрос A4',two);
  const q5=mkQ(B.id,80,900,'Вопрос B1',two);
  const q6=mkQ(B.id,425,900,'Вопрос B2',two);
  nextRId=1;
  /* От порта варианта «Почти никогда» (индекс 0) — стрелка привязана к варианту. */
  rules.push({id:nextRId++,from:q1.id,to:q2.id,answer:four[0],optionIndex:0,isFromTop:false,kind:'normal'});
  rules.push({id:nextRId++,from:q3.id,to:q4.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  rules.push({id:nextRId++,from:q4.id,to:q5.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  rules.push({id:nextRId++,from:q5.id,to:q6.id,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
  render();
  if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
  return {questions:questions.map(q=>[q.id,q.sectionId,q.x,q.y,q.options.length]),sections:sections.map(s=>[s.id,s.title])};
})()`;

/* Измерения: карточки, рамки разделов и точки начала стрелок вместе с
   ожидаемым портом — так проверяется, что стрелки перерисованы по факту. */
const MEASURE = `(()=>{
  const stage=document.getElementById('canvasStage');
  const svg=document.getElementById('svgLayer');
  const stageRect=stage?stage.getBoundingClientRect():{left:0,top:0};
  const z=(typeof zoom==='number'&&zoom>0)?zoom:1;
  const cards={};
  const cardBoxes=[];
  (stage?stage.querySelectorAll('.node'):[]).forEach(node=>{
    const id=Number(node.dataset.id);
    const q=(typeof questions!=='undefined'?questions:[]).find(x=>Number(x.id)===id);
    const editor=node.querySelector('.node-question-editor');
    const ports=node.querySelector('.node-ports');
    const box={id,x:Math.round(Number.parseFloat(node.style.left)),y:Math.round(Number.parseFloat(node.style.top)),w:node.offsetWidth,h:node.offsetHeight,
      ports:node.querySelectorAll('.port-dot').length,
      sectionId:q?Number(q.sectionId):null,
      editors:node.querySelectorAll('.node-option-editor').length,
      addButton:!!node.querySelector('.node-add-option'),
      questionEditorHeight:editor?Math.round(editor.offsetHeight):null,
      portsHeight:ports?Math.round(ports.offsetHeight):null,
      options:q&&Array.isArray(q.options)?q.options.slice():[]};
    cards[id]=box;
    cardBoxes.push(box);
  });
  const frames={};
  (stage?stage.querySelectorAll('.section-canvas-block'):[]).forEach(block=>{
    frames[Number(block.dataset.sectionId)]={x:Math.round(Number.parseFloat(block.style.left)),y:Math.round(Number.parseFloat(block.style.top)),w:block.offsetWidth,h:block.offsetHeight};
  });
  /* Точка начала стрелки (в координатах холста) и ожидаемый порт-источник. */
  const ruleList=(typeof rules!=='undefined'?rules:[]);
  const anchorOf=rule=>{
    const from=(typeof questions!=='undefined'?questions:[]).find(q=>Number(q.id)===Number(rule.from));
    if(!from)return null;
    const node=stage?stage.querySelector('.node[data-id="'+Number(rule.from)+'"]'):null;
    if(!node)return null;
    if(rule.isFromTop){
      const r=node.getBoundingClientRect();
      return {x:Math.round((r.right-stageRect.left)/z*10)/10,y:Math.round((r.top+r.height/2-stageRect.top)/z*10)/10};
    }
    const dot=rule.optionIndex==null?null:node.querySelector('.port-dot[data-option-index="'+Number(rule.optionIndex)+'"]');
    /* Маршрутизатор ведёт стрелку от правого края карточки на высоте порта
       варианта, поэтому ожидаемая точка — (правый край, центр порта). */
    const nr=node.getBoundingClientRect();
    const r=(dot||node).getBoundingClientRect();
    return {x:Math.round((nr.right-stageRect.left)/z*10)/10,y:Math.round((r.top+r.height/2-stageRect.top)/z*10)/10};
  };
  const paths=(svg?[...svg.querySelectorAll('path.rule-path')]:[]).map(path=>{
    const rule=ruleList.find(r=>Number(r.id)===Number(path.dataset.ruleId));
    const pt=path.getPointAtLength(0);
    const anchor=rule?anchorOf(rule):null;
    return {
      ruleId:Number(path.dataset.ruleId),
      start:{x:Math.round(pt.x*10)/10,y:Math.round(pt.y*10)/10},
      anchor,
      distance:anchor?Math.round(Math.hypot(pt.x-anchor.x,pt.y-anchor.y)*10)/10:null
    };
  });
  return {zoom:z,cards,cardBoxes,frames,paths};
})()`;

const LIKERT_STATE = `(()=>{
  const q=(typeof questions!=='undefined'?questions:[]).find(x=>Number(x.id)===Number(selectedQuestionId));
  const props=document.getElementById('properties');
  const block=props?props.querySelector('.v103-likert-settings'):null;
  const preview=document.getElementById('previewContent');
  return {
    id:q?Number(q.id):null,
    type:q?q.type:null,
    likertMin:q?q.likertMin:null,
    likertMax:q?q.likertMax:null,
    likertLowLabel:q?q.likertLowLabel:null,
    likertHighLabel:q?q.likertHighLabel:null,
    options:q&&Array.isArray(q.options)?q.options.slice():null,
    panel:{present:!!block,
      active:block?[...block.querySelectorAll('.v103-likert-count-btn')].filter(b=>b.classList.contains('active')).map(b=>b.dataset.hdLikertCount):[],
      pressed:block?[...block.querySelectorAll('.v103-likert-count-btn')].filter(b=>b.getAttribute('aria-pressed')==='true').map(b=>b.dataset.hdLikertCount):[],
      chips:block?[...block.querySelectorAll('.v103-likert-chips span')].map(s=>s.textContent):[],
      rangeFields:block?[...block.querySelectorAll('.v103-inline-fields input')].map(i=>i.value):[]},
    previewButtons:preview?[...preview.querySelectorAll('.live-likert button')].map(b=>b.textContent):[]
  };
})()`;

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

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  mkdirSync(outDir, { recursive: true });
  const server = await startStaticServer();
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  const profile = mkdtempSync(join(tmpdir(), 'hd-likert-chrome-'));
  const port = 9350 + Math.floor(Math.random() * 300);
  const chrome = spawn(CHROME, [
    '--headless=new', '--disable-gpu', '--no-sandbox', '--no-first-run',
    '--no-default-browser-check', '--hide-scrollbars', '--window-size=1600,1000',
    `--user-data-dir=${profile}`, `--remote-debugging-port=${port}`, 'about:blank',
  ], { stdio: 'ignore' });
  const cleanup = () => { try { chrome.kill(); } catch { /* уже завершён */ } };
  process.on('exit', cleanup);

  let cdp;
  try {
    const version = JSON.parse(await (await waitForHttp(`http://127.0.0.1:${port}/json/version`)).text());
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const pageErrors = [];
  cdp.on((message) => {
    if (message.sessionId !== sessionId) return;
    if (message.method === 'Runtime.exceptionThrown') {
      const details = message.params.exceptionDetails || {};
      pageErrors.push(details.exception?.description || details.text || 'исключение');
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      pageErrors.push((message.params.args || []).map((arg) => arg.value ?? arg.description ?? '?').join(' '));
    }
  });
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: stubSource }, sessionId);
  await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1600, height: 1000, deviceScaleFactor: 1, mobile: false }, sessionId);
  await cdp.send('Page.navigate', { url: `${baseUrl}/builder.html` }, sessionId);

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
  };
  /* Геометрия после правки устаканивается не в одном кадре: редакторы карточек
     достраиваются в requestAnimationFrame, поэтому измеряем, пока подпись
     состояния (высоты/позиции/порты) не перестанет меняться. */
  const measureStable = async (timeoutMs = 3000) => {
    let previous = null;
    const started = Date.now();
    for (;;) {
      const current = await evaluate(MEASURE);
      const signature = JSON.stringify((current.cardBoxes || []).map((box) => [box.id, box.h, box.y, box.ports, box.editors]).concat((current.frames ? Object.entries(current.frames) : [])));
      if (previous && previous === signature) {
        await sleep(150);
        const settled = await evaluate(MEASURE);
        if (JSON.stringify((settled.cardBoxes || []).map((box) => [box.id, box.h, box.y, box.ports, box.editors])) === JSON.stringify((current.cardBoxes || []).map((box) => [box.id, box.h, box.y, box.ports, box.editors]))) return settled;
      }
      previous = signature;
      if (Date.now() - started > timeoutMs) return current;
      await sleep(120);
    }
  };

  /* Ждём готовности холста конструктора. */
  for (let attempt = 0; attempt < 80; attempt += 1) {
    const ready = await evaluate(`(()=>({href:location.href,ready:typeof questions!=='undefined'&&typeof render==='function'&&!!document.getElementById('canvasStage')}))()`).catch(() => ({ ready: false }));
    if (ready.ready) break;
    await sleep(200);
  }
  await sleep(1500);

  /* ================= 1. Лайкерт: 5 баллов по умолчанию ================= */
  const built = await evaluate(BUILD_GRID);
  note('stand', built);
  await sleep(900);

  await evaluate(`(()=>{selectedQuestionId=2;selectedSectionId=1;setType('likert');return true;})()`);
  await sleep(600);
  const like5 = await evaluate(LIKERT_STATE);
  note('likert-5', like5);
  check('Лайкерт: тип переключился, панель настроек шкалы видна',
    like5.type === 'likert' && like5.panel.present,
    JSON.stringify({ type: like5.type, panel: like5.panel }));
  check('Лайкерт 5: likertMax=5 и options = 5 числовых строк',
    Number(like5.likertMax) === 5 && Array.isArray(like5.options) && like5.options.length === 5
    && like5.options.join(',') === '1,2,3,4,5',
    JSON.stringify({ max: like5.likertMax, options: like5.options }));
  check('Лайкерт 5: переключатель показывает 5 и полосу 1–5',
    like5.panel.pressed.join(',') === '5' && like5.panel.chips.join(',') === '1,2,3,4,5',
    JSON.stringify(like5.panel));
  await shot('01-likert-5-panel.png');

  /* ================= 2. 5 → 7 баллов ================= */
  await evaluate(`(()=>{const b=document.querySelector('#properties .v103-likert-count-btn[data-hd-likert-count="7"]');if(!b)throw new Error('нет кнопки «7 баллов»');b.click();return true;})()`);
  await sleep(700);
  const like7 = await evaluate(LIKERT_STATE);
  note('likert-7', like7);
  check('Лайкерт 7: likertMax=7, options = 7 числовых строк',
    Number(like7.likertMax) === 7 && Array.isArray(like7.options) && like7.options.length === 7
    && like7.options.join(',') === '1,2,3,4,5,6,7',
    JSON.stringify({ max: like7.likertMax, options: like7.options }));
  check('Лайкерт 7: первые пять подписей сохранены',
    Array.isArray(like7.options) && like7.options.slice(0, 5).join(',') === (like5.options || []).slice(0, 5).join(','),
    JSON.stringify({ before: like5.options, after: like7.options }));
  check('Лайкерт 7: новые позиции получили «6» и «7»',
    Array.isArray(like7.options) && like7.options[5] === '6' && like7.options[6] === '7',
    JSON.stringify(like7.options));
  check('Лайкерт 7: переключатель и полоса показывают 7',
    like7.panel.pressed.join(',') === '7' && like7.panel.chips.join(',') === '1,2,3,4,5,6,7' && like7.panel.rangeFields.join(',') === '1,7',
    JSON.stringify(like7.panel));
  await shot('02-likert-7-panel.png');

  /* предпросмотр: кнопки-значения по числу баллов */
  await evaluate(`(()=>{previewState={history:[],answers:{},currentId:questions[1].id,finished:false};document.getElementById('previewModal').classList.add('open');document.getElementById('previewModal').setAttribute('aria-hidden','false');renderLivePreview();return true;})()`);
  await sleep(500);
  const previewState7 = await evaluate(LIKERT_STATE);
  note('likert-7-preview', previewState7.previewButtons);
  check('Лайкерт 7: в предпросмотре семь кнопок-значений',
    (previewState7.previewButtons || []).length === 7 && previewState7.previewButtons.join(',') === '1,2,3,4,5,6,7',
    JSON.stringify(previewState7.previewButtons));
  await shot('03-likert-7-preview.png');
  await evaluate(`(()=>{closePreview();return true;})()`);
  await sleep(300);

  /* ================= 3. Определение и подсчёт ================= */
  const definitionInfo = await evaluate(`(()=>{
    const def=hdCollectSurveyDefinition();
    const q=def.questions.find(x=>Number(x.id)===2);
    const engine=window.HealthDiaryScoringEngine;
    const scoring={enabled:true,formulaMode:'sum'};
    const validation=engine?engine.validate({questions:def.questions,scoring}):null;
    const calc=engine?engine.calculate({questions:def.questions,answers:{2:'6'},scoring}):null;
    return {
      type:q.type,
      likertMin:q.likertMin,
      likertMax:q.likertMax,
      optionsIsArray:Array.isArray(q.options),
      optionsAllStrings:Array.isArray(q.options)&&q.options.every(v=>typeof v==='string'),
      options:Array.isArray(q.options)?q.options:null,
      scoringEnabled:q.scoringEnabled!==false,
      validationOk:validation?validation.ok:null,
      validationErrors:validation?validation.issues.filter(i=>i.level==='error').map(i=>i.code):null,
      calcOk:calc?calc.ok:null,
      calcTotal:calc?calc.total:null,
      calcQuestionCount:calc?calc.questionCount:null
    };
  })()`);
  note('definition', definitionInfo);
  check('Определение: type=likert, likertMin=1, likertMax=7',
    definitionInfo.type === 'likert' && Number(definitionInfo.likertMin) === 1 && Number(definitionInfo.likertMax) === 7,
    JSON.stringify(definitionInfo));
  check('Определение: options — массив строк из семи баллов',
    definitionInfo.optionsIsArray && definitionInfo.optionsAllStrings && (definitionInfo.options || []).length === 7,
    JSON.stringify(definitionInfo.options));
  check('Подсчёт: определение с options проходит валидацию без ошибок',
    definitionInfo.validationOk === true && (definitionInfo.validationErrors || []).length === 0,
    JSON.stringify({ ok: definitionInfo.validationOk, errors: definitionInfo.validationErrors }));
  check('Подсчёт: ответ «6» по семи баллам даёт балл 6 (диапазон 1–7)',
    definitionInfo.calcOk === true && Number(definitionInfo.calcTotal) === 6,
    JSON.stringify({ ok: definitionInfo.calcOk, total: definitionInfo.calcTotal }));

  /* ================= 4. 7 → 5 баллов ================= */
  await evaluate(`(()=>{const b=document.querySelector('#properties .v103-likert-count-btn[data-hd-likert-count="5"]');if(!b)throw new Error('нет кнопки «5 баллов»');b.click();return true;})()`);
  await sleep(700);
  const back5 = await evaluate(LIKERT_STATE);
  note('likert-back-5', back5);
  check('Лайкерт 7→5: likertMax=5 и снова пять баллов',
    Number(back5.likertMax) === 5 && Array.isArray(back5.options) && back5.options.length === 5
    && back5.options.slice(0, 5).join(',') === (like7.options || []).slice(0, 5).join(','),
    JSON.stringify({ max: back5.likertMax, options: back5.options }));
  check('Лайкерт 7→5: переключатель снова на «5 баллов»',
    back5.panel.pressed.join(',') === '5' && back5.panel.chips.join(',') === '1,2,3,4,5',
    JSON.stringify(back5.panel));
  await shot('04-likert-back-to-5.png');

  /* ============ 4b. Старое определение: likert без options ============ */
  await evaluate(`(()=>{const q=questions[1];q.options=[];renderPanel();return true;})()`);
  await sleep(400);
  const legacy = await evaluate(LIKERT_STATE);
  note('likert-legacy', legacy);
  check('Старое определение (likert без options): открытие вопроса модель не переписывает',
    Array.isArray(legacy.options) && legacy.options.length === 0,
    JSON.stringify(legacy.options));
  check('Старое определение: панель показывает «5 баллов» и диапазон 1–5',
    legacy.panel.pressed.join(',') === '5' && legacy.panel.rangeFields.join(',') === '1,5',
    JSON.stringify(legacy.panel));
  await evaluate(`(()=>{const b=document.querySelector('#properties .v103-likert-count-btn[data-hd-likert-count="5"]');if(!b)throw new Error('нет кнопки «5 баллов»');b.click();return true;})()`);
  await sleep(600);
  const legacyFilled = await evaluate(LIKERT_STATE);
  note('likert-legacy-filled', legacyFilled);
  check('Старое определение: выбор «5 баллов» заполняет options баллами 1–5',
    Array.isArray(legacyFilled.options) && legacyFilled.options.join(',') === '1,2,3,4,5',
    JSON.stringify(legacyFilled.options));

  /* тёмная тема: блок шкалы должен остаться читаемым */
  await evaluate(`(()=>{document.documentElement.setAttribute('data-hd-theme','dark');return true;})()`);
  await sleep(400);
  await shot('05-likert-dark.png');
  const darkPanel = await evaluate(`(()=>{
    const box=document.querySelector('#properties .v103-likert-settings');
    if(!box)return null;
    const btn=box.querySelector('.v103-likert-count-btn.active');
    const style=box?getComputedStyle(box):null;
    const btnStyle=btn?getComputedStyle(btn):null;
    return {background:style?style.backgroundColor:null,border:style?style.borderColor:null,buttonBackground:btnStyle?btnStyle.backgroundColor:null};
  })()`);
  note('likert-dark-panel', darkPanel);
  const darkRgb = (value) => {
    const parts = String(value || '').match(/\d+/g) || [];
    if (parts.length < 3) return null;
    return { r: Number(parts[0]), g: Number(parts[1]), b: Number(parts[2]) };
  };
  const darkBackground = darkRgb(darkPanel && darkPanel.background);
  check('Тёмная тема: блок шкалы перекрашен (тёмный фон, а не светлый #F8FBF8)',
    !!darkBackground && darkBackground.r <= 60 && darkBackground.g <= 60 && darkBackground.b <= 60,
    JSON.stringify(darkPanel));
  await evaluate(`(()=>{document.documentElement.removeAttribute('data-hd-theme');return true;})()`);
  await sleep(300);

  /* ================= 5. Сжатие раздела после удаления вариантов ================= */
  await evaluate(`(()=>{setType('single');return true;})()`);
  await sleep(700);
  const builtAgain = await evaluate(`(()=>{
    /* Возвращаем исходный стенд: четыре варианта у Q1 и ручные позиции ряда. */
    questions[0].options=['Почти никогда','Иногда','Часто','Почти всегда'];
    questions[0].type='single';
    questions.forEach(q=>{if(Number(q.id)!==1)q.options=Number(q.id)===2?['Да','Нет']:q.options;});
    render();
    if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
    return true;
  })()`);
  note('stand-reset', builtAgain);
  await sleep(700);
  const before = await measureStable();
  note('layout-before', before);
  await shot('05-cards-before-remove.png');

  const q1Before = before.cards['1'];
  const q3Before = before.cards['3'];
  const frameBefore = before.frames['1'] || before.frames[Object.keys(before.frames)[0]];
  const row2Before = Math.min(...['3', '4'].map((id) => before.cards[id].y));

  /* Удаляем 2 из 4 вариантов через ту же функцию, что кнопка × в панели.
     Снимок истории — как mousedown по кнопке в панели. */
  await evaluate(`(()=>{if(typeof captureBuilderHistory==='function')captureBuilderHistory();selectedQuestionId=1;selectedSectionId=1;removeOption(3);removeOption(2);return true;})()`);
  await sleep(1200);
  const after = await measureStable();
  note('layout-after', after);
  await shot('06-cards-after-remove.png');

  const q1After = after.cards['1'];
  const q3After = after.cards['3'];
  const frameAfter = after.frames['1'] || after.frames[Object.keys(after.frames)[0]];
  const row2After = Math.min(...['3', '4'].map((id) => after.cards[id].y));

  check('Удаление вариантов: карточка стала ниже',
    q1After.h < q1Before.h,
    JSON.stringify({ before: q1Before.h, after: q1After.h }));
  check('Удаление вариантов: карточка не съехала вниз (верх карточки не опустился)',
    q1After.y <= q1Before.y + 1,
    JSON.stringify({ beforeY: q1Before.y, afterY: q1After.y }));
  check('Удаление вариантов: карточки ряда выровнены по одной высоте',
    Math.abs(q1After.y - after.cards['2'].y) <= 2,
    JSON.stringify({ card1: q1After.y, card2: after.cards['2'].y }));
  check('Удаление вариантов: следующий ряд поднялся',
    row2After < row2Before,
    JSON.stringify({ before: row2Before, after: row2After }));
  check('Удаление вариантов: рамка раздела стала ниже',
    Number(frameAfter.h) < Number(frameBefore.h),
    JSON.stringify({ before: frameBefore, after: frameAfter }));
  const sectionCardsAfter = after.cardBoxes.filter((box) => box.sectionId === 1);
  check('Удаление вариантов: рамка облегает карточки (карточки внутри рамки)',
    sectionCardsAfter.every((box) => box.x >= Number(frameAfter.x) && box.y >= Number(frameAfter.y)
      && box.x + box.w <= Number(frameAfter.x) + Number(frameAfter.w)
      && box.y + box.h <= Number(frameAfter.y) + Number(frameAfter.h)),
    JSON.stringify({ frame: frameAfter, cards: sectionCardsAfter }));
  const emptyBelow = Math.max(...sectionCardsAfter.map((box) => box.y + box.h));
  check('Удаление вариантов: под нижней карточкой нет лишней пустоты (>40 px)',
    (Number(frameAfter.y) + Number(frameAfter.h)) - emptyBelow <= 40,
    JSON.stringify({ frameBottom: Number(frameAfter.y) + Number(frameAfter.h), lowestCardBottom: emptyBelow }));
  const danglingArrows = (after.paths || []).filter((path) => path.distance != null && path.distance > 2);
  check('Удаление вариантов: стрелки перерисованы по портам',
    (after.paths || []).length === (before.paths || []).length && danglingArrows.length === 0,
    JSON.stringify({ before: before.paths, after: after.paths }));

  /* ================= 6. Undo ================= */
  await evaluate(`(()=>{undoLastAction();return true;})()`);
  await sleep(1200);
  const restored = await measureStable();
  note('layout-undo', restored);
  await shot('07-cards-after-undo.png');
  const q1Restored = restored.cards['1'];
  const frameRestored = restored.frames['1'] || restored.frames[Object.keys(restored.frames)[0]];
  const row2Restored = Math.min(...['3', '4'].map((id) => restored.cards[id].y));
  check('Undo: высота карточки вернулась',
    Math.abs(q1Restored.h - q1Before.h) <= 1,
    JSON.stringify({ before: q1Before.h, afterUndo: q1Restored.h }));
  check('Undo: позиции карточек и рамка раздела вернулись',
    Math.abs(q1Restored.y - q1Before.y) <= 1 && Math.abs(row2Restored - row2Before) <= 1
    && Math.abs(Number(frameRestored.h) - Number(frameBefore.h)) <= 2,
    JSON.stringify({ cardsBefore: before.cardBoxes, cardsUndo: restored.cardBoxes, frameBefore, frameUndo: frameRestored }));

  check('Ошибок JS на странице нет', pageErrors.length === 0, JSON.stringify(pageErrors.slice(0, 5)));

  /* ================= 7. Одиночная карточка в разделе ================= */
  await evaluate(`(()=>{
    sections.length=0; questions.length=0; rules.length=0;
    const A={id:1,title:'Одиночная',description:'',collapsed:false};
    const B={id:2,title:'Ниже',description:'',collapsed:false};
    sections.push(A,B);
    const mk=(sid,x,y,text,options)=>{const q={id:questions.length+1,sectionId:sid,x,y,text,type:'single',options:options.slice(),scaleMin:1,scaleMax:10,conditionLogic:null};questions.push(q);return q};
    mk(1,80,120,'Одна карточка',['Раз','Два','Три','Четыре']);
    mk(2,80,600,'Ниже',['Да','Нет']);
    nextRId=1;render();
    if(typeof window.hdForceConnectionsRedraw==='function')window.hdForceConnectionsRedraw();
    return true;
  })()`);
  await sleep(900);
  const soloBefore = await measureStable();
  note('solo-before', soloBefore);
  await shot('08-solo-before.png');
  await evaluate(`(()=>{if(typeof captureBuilderHistory==='function')captureBuilderHistory();selectedQuestionId=1;selectedSectionId=1;removeOption(3);removeOption(2);return true;})()`);
  await sleep(1200);
  const soloAfter = await measureStable();
  note('solo-after', soloAfter);
  await shot('09-solo-after.png');
  const soloFrameBefore = soloBefore.frames['1'];
  const soloFrameAfter = soloAfter.frames['1'];
  check('Одиночная карточка: карточка стала ниже, рамка сжалась вместе с ней',
    soloAfter.cards['1'].h < soloBefore.cards['1'].h && Number(soloFrameAfter.h) < Number(soloFrameBefore.h),
    JSON.stringify({ card: [soloBefore.cards['1'].h, soloAfter.cards['1'].h], frame: [soloFrameBefore, soloFrameAfter] }));
  check('Одиночная карточка: верх карточки и рамки не съехал',
    Math.abs(soloAfter.cards['1'].y - soloBefore.cards['1'].y) <= 1 && Math.abs(Number(soloFrameAfter.y) - Number(soloFrameBefore.y)) <= 1,
    JSON.stringify({ cardY: [soloBefore.cards['1'].y, soloAfter.cards['1'].y], frameY: [soloFrameBefore.y, soloFrameAfter.y] }));
  check('Одиночная карточка: раздел ниже остался на месте (его не двигали)',
    Math.abs(Number(soloAfter.frames['2'].y) - Number(soloBefore.frames['2'].y)) <= 1,
    JSON.stringify({ before: soloBefore.frames['2'], after: soloAfter.frames['2'] }));
  await evaluate(`(()=>{undoLastAction();return true;})()`);
  await sleep(1200);
  const soloUndo = await measureStable();
  note('solo-undo', soloUndo);
  check('Одиночная карточка: undo вернул высоту и рамку',
    Math.abs(soloUndo.cards['1'].h - soloBefore.cards['1'].h) <= 1
    && Math.abs(Number(soloUndo.frames['1'].h) - Number(soloFrameBefore.h)) <= 2,
    JSON.stringify({ card: soloUndo.cards['1'].h, frame: soloUndo.frames['1'], before: soloFrameBefore }));

  /* ---------- итог ---------- */
  const failed = results.filter((item) => !item.ok);
  writeFileSync(join(outDir, 'report.json'), JSON.stringify({ results, evidence, pageErrors }, null, 2));
  console.log('─'.repeat(78));
  console.log(`Лайкерт и сжатие карточек: ${results.length - failed.length} из ${results.length} проверок`);
  console.log('─'.repeat(78));
  for (const item of results) {
    console.log(`  ${item.ok ? 'ok  ' : 'FAIL'} ${item.name}${item.ok || !item.detail ? '' : ` → ${item.detail}`}`);
  }
  console.log('─'.repeat(78));
  console.log(`Скриншоты и report.json: ${outDir}`);
  await cdp.send('Target.closeTarget', { targetId });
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
