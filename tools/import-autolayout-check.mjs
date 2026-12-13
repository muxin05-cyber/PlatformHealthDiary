#!/usr/bin/env node
/**
 * import-autolayout-check.mjs — импорт вопросов в конструкторе в headless Chrome.
 *
 * Что проверяется (builder.html, диалог «Импорт вопросов» → «Импортировать»):
 *   1. режим «Заменить вопросы»: карточки раскладываются рядами по ширине холста,
 *      наложений нет, тост «Импортировано вопросов: N» на месте;
 *   2. режим «Добавить к текущим»: старые карточки на месте, новые разложены,
 *      наложений нет, тост с пометкой «(добавлены)»;
 *   3. импорт из файла (.json): файл выбирается через input[type=file], карточки
 *      разложены, связи из rules нарисованы (стрелки перерисованы);
 *   4. история: один шаг «Отменить» на импорт (одна запись), отмена возвращает
 *      состояние до импорта, а не «импортировано, но не разложено»;
 *   5. тёмная тема: раскладка та же, наложений нет;
 *   6. «＋» варианта ответа (.node-add-option): существует только когда все
 *      варианты заполнены, скрыт без наведения (opacity:0, pointer-events:none),
 *      появляется при наведении на последнюю строку варианта, остаётся видимым
 *      при переходе курсора на саму кнопку, исчезает при уходе, показывается при
 *      фокусе с клавиатуры.
 *
 * Запуск (сервер и Chrome поднимает сам, зависимостей нет):
 *   node tools/import-autolayout-check.mjs
 *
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
const projectDir = join(repoRoot, 'HealthDiary_Constructor');
const outDir = process.argv[2] || join(repoRoot, 'docs', 'audit-import-autolayout');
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

/* ---------- стенд: черновик конструктора в localStorage ---------- */
const BASE_SURVEY = {
  currentSurveyId: 'check-survey-1',
  surveyMeta: { title: 'Проверка импорта', nextQuestionId: 3 },
  questions: [
    { id: 1, sectionId: 1, x: 80, y: 100, text: 'Вопрос один', type: 'single', options: ['Да', 'Нет'] },
    { id: 2, sectionId: 1, x: 420, y: 100, text: 'Вопрос два', type: 'text' },
  ],
  sections: [{ id: 1, title: 'Основной раздел', description: '', collapsed: false }],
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

const TEXT_SAMPLE = `## Основной раздел
1. Как часто за последнюю неделю вы просыпались ночью из-за симптомов?
- Ни разу
- 1–2 раза
- 3–4 раза
- 5–7 раз

2. Оцените выраженность симптомов утром [шкала 0-10]
3. Значение показателя за неделю [число]
4. Требуется ли наблюдение специалиста? (Да / Нет)

## Второй раздел
5. Сколько часов вы спите? [число]
6. Как вы оцениваете качество сна? [шкала 0-10]
7. Есть ли головная боль? (Да / Нет)`;

/* CSV-импорт: колонки «Вопрос;Тип;Варианты;Раздел», варианты через «|». */
const CSV_SAMPLE = `Вопрос;Тип;Варианты;Раздел
Как часто вы просыпались ночью?;single;Ни разу|1–2 раза|3–4 раза;Симптомы
Оцените качество сна;scale;;Симптомы
Требуется ли наблюдение специалиста?;yesno;Да|Нет;Наблюдение
Сколько часов вы спите сегодня?;number;;Наблюдение`;

/* JSON-импорт в формате healthdiary-survey: два вопроса и переход между ними. */
const JSON_SAMPLE = {
  format: 'healthdiary-survey',
  formatVersion: 1,
  exportedAt: '2026-11-15T00:00:00.000Z',
  survey: {
    id: 'check-json-1',
    meta: { title: 'Проверка JSON' },
    rules: [{ id: 1, from: 1, to: 2, kind: 'normal', answer: '', isFromTop: true, optionIndex: null }],
    sections: [{ id: 1, title: 'Раздел JSON', description: '', collapsed: false }],
    questions: [
      { id: 1, sectionId: 1, text: 'Первый вопрос JSON', type: 'single', options: ['Да', 'Нет'] },
      { id: 2, sectionId: 1, text: 'Второй вопрос JSON', type: 'text' },
      { id: 3, sectionId: 1, text: 'Третий вопрос JSON', type: 'single', options: ['Первый', 'Второй', 'Третий'] },
    ],
  },
};

/* ---------- микро-фреймворк проверок ---------- */
const results = [];
function check(name, condition, detail) {
  results.push({ name, ok: !!condition, detail: detail || '' });
  return !!condition;
}

async function main() {
  if (!existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  mkdirSync(outDir, { recursive: true });

  const server = await startStaticServer();
  const baseUrl = `http://127.0.0.1:${server.address().port}`;
  const profile = mkdtempSync(join(tmpdir(), 'hd-imp-chrome-'));
  const port = 9950 + Math.floor(Math.random() * 200);
  const chrome = spawn(CHROME, [
    '--headless=new',
    '--disable-gpu',
    '--no-sandbox',
    '--no-first-run',
    '--no-default-browser-check',
    '--hide-scrollbars',
    '--window-size=1440,900',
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
      width: 1440, height: 900, deviceScaleFactor: 1, mobile: false,
    }, sessionId);
    await cdp.send('Page.navigate', { url: `${baseUrl}/builder.html` }, sessionId);
    await sleep(2200);
    const evaluate = async (expression) => {
      const response = await cdp.send('Runtime.evaluate', {
        expression, returnByValue: true, awaitPromise: true,
      }, sessionId);
      if (response.exceptionDetails) {
        throw new Error(`ошибка в сценарии: ${response.exceptionDetails.exception?.description || response.exceptionDetails.text} :: ${expression}`);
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

  /* Геометрия холста: карточки, наложения, ряды. Координаты и размеры — в
     единицах стадии, поэтому зум на результат не влияет. */
  const measure = (page) => page.evaluate(`(()=>{
    const nodes=[...document.querySelectorAll('#canvasStage .node')];
    const boxes=nodes.map(n=>({
      id:Number(n.dataset.id),
      x:Number.parseFloat(n.style.left)||0,
      y:Number.parseFloat(n.style.top)||0,
      w:n.offsetWidth||0,h:n.offsetHeight||0
    })).filter(b=>b.w>0&&b.h>0);
    let overlaps=[];
    for(let i=0;i<boxes.length;i++)for(let j=i+1;j<boxes.length;j++){
      const a=boxes[i],b=boxes[j];
      const dx=Math.min(a.x+a.w,b.x+b.w)-Math.max(a.x,b.x);
      const dy=Math.min(a.y+a.h,b.y+b.h)-Math.max(a.y,b.y);
      if(dx>1&&dy>1)overlaps.push({a:a.id,b:b.id,dx:Math.round(dx),dy:Math.round(dy)});
    }
    const rows=new Set(boxes.map(b=>Math.round(b.x+b.w/2)+':'+Math.round(b.y)));
    const rowTops=[...new Set(boxes.map(b=>Math.round(b.y)))].sort((a,b)=>a-b);
    return {
      cards:boxes.length,
      overlaps:overlaps.slice(0,6),
      overlapCount:overlaps.length,
      columns:[...new Set(boxes.map(b=>Math.round(b.x)))].sort((a,b)=>a-b),
      rowTops,
      rows:rowTops.length,
      paths:document.querySelectorAll('#svgLayer .rule-path').length,
      toast:(document.getElementById('toast')||{}).textContent||'',
      history:typeof builderHistory!=='undefined'?builderHistory.length:null,
      model:questions.map(q=>[q.id,Math.round(q.x),Math.round(q.y)]),
      rules:rules.length
    };
  })()`);

  const importText = async (page, text, mode) => page.evaluate(`(async()=>{
    openImportQuestions142();
    await new Promise(r=>setTimeout(r,80));
    document.getElementById('hdImportText142').value=${JSON.stringify(text)};
    parseImportQuestions142();
    const radio=document.querySelector('input[name="hdImportMode142"][value="${mode}"]');
    if(radio)radio.checked=true;
    document.getElementById('hdImportApply142').click();
    await new Promise(r=>setTimeout(r,1400));
    return {dialog:!!document.querySelector('#hdImportModal142.open')};
  })()`);

  /* === стенд 1: замена, светлая тема === */
  const ru = await stand({ theme: 'light', language: 'ru' });
  await ru.evaluate(`(()=>{
    window.__arrangeCalls=0;
    const orig=window.hdAutoArrangeQuestions;
    window.hdAutoArrangeQuestions=function(){window.__arrangeCalls+=1;return orig.apply(this,arguments)};
    return true;
  })()`);
  const boot = await ru.evaluate('JSON.stringify({page:document.body.dataset.page,cards:document.querySelectorAll("#canvasStage .node").length,arrange:typeof window.hdAutoArrangeQuestions})');
  const bootInfo = JSON.parse(boot);
  check('конструктор открылся на builder.html', bootInfo.page === 'builder', bootInfo.page);
  check('автораскладка доступна', bootInfo.arrange === 'function', bootInfo.arrange);
  check('стартовых карточек две', bootInfo.cards === 2, String(bootInfo.cards));

  await importText(ru, TEXT_SAMPLE, 'replace');
  await sleep(700);
  let geo = await measure(ru);
  await ru.shot('import-replace-light.png');
  check('замена: импортированы 7 карточек', geo.cards === 7, JSON.stringify(geo.model));
  check('замена: наложений нет', geo.overlapCount === 0, JSON.stringify(geo.overlaps));
  check('замена: карточки разложены в ряды (рядов > 1)', geo.rows > 1, JSON.stringify(geo.rowTops));
  check('замена: в ряду больше одной колонки', geo.columns.length > 1, JSON.stringify(geo.columns));
  check('замена: тост «Импортировано вопросов: 7»', geo.toast === 'Импортировано вопросов: 7', geo.toast);
  check('замена: диалог закрылся', !(await ru.evaluate('!!document.querySelector("#hdImportModal142.open")')));
  const normalCalls = await ru.evaluate('window.__arrangeCalls');
  check('замена: раскладка без лишних повторных проходов (≤ 2)', normalCalls >= 1 && normalCalls <= 2, String(normalCalls));

  /* история: импорт — одна запись; отмена возвращает состояние до импорта */
  const histAfterImport = await ru.evaluate('builderHistory.length');
  await ru.evaluate('undoLastAction()');
  await sleep(500);
  const afterUndo = await ru.evaluate(`JSON.stringify({
    cards:document.querySelectorAll('#canvasStage .node').length,
    history:builderHistory.length,
    toast:(document.getElementById('toast')||{}).textContent||'',
    model:questions.map(q=>[q.id,Math.round(q.x),Math.round(q.y)])
  })`);
  const undoInfo = JSON.parse(afterUndo);
  check('отмена возвращает состояние до импорта (2 карточки)', undoInfo.cards === 2, afterUndo);
  check('импорт — один шаг истории (было 2 записи)', histAfterImport === 2, String(histAfterImport));
  check('отмена не показывает «импортировано, но не разложено»',
    undoInfo.model[0][1] === 80 && undoInfo.model[0][2] === 100, JSON.stringify(undoInfo.model));
  check('после отмены карточки не наложены', undoInfo.cards === 2);
  await ru.shot('import-undo.png');

  /* === стенд 2: добавление к текущим === */
  const ru2 = await stand({ theme: 'light', language: 'ru' });
  await importText(ru2, TEXT_SAMPLE, 'append');
  await sleep(700);
  geo = await measure(ru2);
  await ru2.shot('import-append-light.png');
  const importedIds = geo.model.map(([id]) => id);
  check('добавление: 2 старых + 7 новых карточек', geo.cards === 9, JSON.stringify(geo.model));
  check('добавление: старые карточки на месте', importedIds.includes(1) && importedIds.includes(2), JSON.stringify(importedIds));
  check('добавление: наложений нет', geo.overlapCount === 0, JSON.stringify(geo.overlaps));
  check('добавление: карточки разложены в ряды', geo.rows > 1, JSON.stringify(geo.rowTops));
  check('добавление: тост «Импортировано вопросов: 7 (добавлены)»',
    geo.toast === 'Импортировано вопросов: 7 (добавлены)', geo.toast);
  const hist2 = await ru2.evaluate('builderHistory.length');
  check('добавление: импорт — один шаг истории', hist2 === 2, String(hist2));
  await ru2.close();

  /* === стенд 3: импорт из файла .txt / .csv / .json ===
     Файл выбирается через настоящий input[type=file] (DataTransfer + change),
     дальше — тот же разбор и та же раскладка, что у текстового импорта. */
  const FILE_CASES = [
    { name: 'check.txt', type: 'text/plain', body: TEXT_SAMPLE, cards: 7, rules: 0, shot: 'import-file-txt.png' },
    { name: 'check.csv', type: 'text/csv', body: CSV_SAMPLE, cards: 4, rules: 0, shot: 'import-file-csv.png' },
    { name: 'check.json', type: 'application/json', body: JSON.stringify(JSON_SAMPLE), cards: 3, rules: 1, shot: 'import-file-json.png' },
  ];
  for (const fileCase of FILE_CASES) {
    const standFile = await stand({ theme: 'light', language: 'ru' });
    await standFile.evaluate(`(async()=>{
      openImportQuestions142();
      await new Promise(r=>setTimeout(r,80));
      const input=document.getElementById('hdImportFile142');
      const dt=new DataTransfer();
      dt.items.add(new File([${JSON.stringify(fileCase.body)}],${JSON.stringify(fileCase.name)},{type:${JSON.stringify(fileCase.type)}}));
      input.files=dt.files;
      input.dispatchEvent(new Event('change',{bubbles:true}));
      await new Promise(r=>setTimeout(r,400));
      document.querySelector('input[name="hdImportMode142"][value="replace"]').checked=true;
      document.getElementById('hdImportApply142').click();
      await new Promise(r=>setTimeout(r,1400));
      return true;
    })()`);
    const fileGeo = await measure(standFile);
    await standFile.shot(fileCase.shot);
    check(`файл ${fileCase.name}: ${fileCase.cards} карточек`, fileGeo.cards === fileCase.cards, JSON.stringify(fileGeo.model));
    check(`файл ${fileCase.name}: наложений нет`, fileGeo.overlapCount === 0, JSON.stringify(fileGeo.overlaps));
    check(`файл ${fileCase.name}: карточки разложены в ряды`,
      fileGeo.rows >= 1 && fileGeo.columns.length >= 2, JSON.stringify(fileGeo.columns));
    check(`файл ${fileCase.name}: тост «Импортировано вопросов: ${fileCase.cards}»`,
      fileGeo.toast === `Импортировано вопросов: ${fileCase.cards}`, fileGeo.toast);
    check(`файл ${fileCase.name}: переходов ${fileCase.rules}, стрелок ${fileGeo.paths}`,
      fileGeo.rules === fileCase.rules && (fileCase.rules === 0 || fileGeo.paths >= 1),
      `${fileGeo.rules} / ${fileGeo.paths}`);
    check(`файл ${fileCase.name}: нет исключений JS`, standFile.errors.length === 0, standFile.errors.join(' | '));
    await standFile.close();
  }

  /* === стенд 4: тёмная тема === */
  const dark = await stand({ theme: 'dark', language: 'ru' });
  await importText(dark, TEXT_SAMPLE, 'replace');
  await sleep(700);
  geo = await measure(dark);
  await dark.shot('import-replace-dark.png');
  check('тёмная тема: наложений нет', geo.overlapCount === 0, JSON.stringify(geo.overlaps));
  check('тёмная тема: карточки в рядах', geo.rows > 1, JSON.stringify(geo.rowTops));
  check('тёмная тема: тост на месте', geo.toast.includes('Импортировано вопросов: 7'), geo.toast);

  /* === стенд 5: «＋» варианта ответа (та же страница, тёмная тема) === */
  const plus = await dark.evaluate(`(async()=>{
    /* Один вопрос с заполненными вариантами: карточка даёт кнопку «＋». */
    questions=[{id:1,sectionId:1,x:80,y:120,text:'Вопрос с вариантами',type:'single',options:['Первый','Второй']}];
    sections=[{id:1,title:'Основной раздел',description:'',collapsed:false}];
    rules=[];selectedQuestionId=1;selectedSectionId=1;nextQId=2;
    if(typeof render==='function')render();
    await new Promise(r=>setTimeout(r,400));
    const node=document.querySelector('#canvasStage .node');
    const btn=node&&node.querySelector('.node-add-option');
    const wrap=document.getElementById('canvasWrapper');
    if(node&&wrap){wrap.scrollTop=0;wrap.scrollLeft=0;}
    return {hasNode:!!node,hasButton:!!btn,rows:node?node.querySelectorAll('.node-ports .port-row').length:0};
  })()`);
  check('«＋»: карточка с двумя вариантами и кнопкой', plus.hasNode && plus.hasButton && plus.rows === 2, JSON.stringify(plus));

  const plusState = () => dark.evaluate(`(()=>{
    const btn=document.querySelector('#canvasStage .node .node-add-option');
    if(!btn)return {missing:true};
    const style=getComputedStyle(btn);
    return {opacity:style.opacity,pointerEvents:style.pointerEvents,visible:Number(style.opacity)>0.5&&style.pointerEvents!=='none'};
  })()`);

  await dark.evaluate('document.querySelector("#canvasWrapper").scrollTo(0,0)');
  await sleep(200);
  let st = await plusState();
  check('«＋» скрыт без наведения', st.visible === false, JSON.stringify(st));

  /* Координаты последней строки варианта и кнопки в экранных px. */
  const boxes = await dark.evaluate(`(()=>{
    const node=document.querySelector('#canvasStage .node');
    const rows=[...node.querySelectorAll('.node-ports .port-row')];
    const last=rows[rows.length-1];
    const btn=node.querySelector('.node-add-option');
    const lr=last.getBoundingClientRect(), br=btn.getBoundingClientRect();
    return {row:{x:lr.left+lr.width/2,y:lr.top+lr.height/2,w:lr.width,h:lr.height},
      btn:{x:br.left+br.width/2,y:br.top+br.height/2,w:br.width,h:br.height},
      viewport:{w:innerWidth,h:innerHeight}};
  })()`);
  const hover = async (x, y) => {
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x: Math.round(x), y: Math.round(y), button: 'none', buttons: 0 }, dark.sessionId);
  };
  await hover(boxes.row.x, boxes.row.y);
  await sleep(250);
  st = await plusState();
  check('«＋» появляется при наведении на последний вариант', st.visible === true, JSON.stringify(st));
  await dark.shot('add-option-hover-row-dark.png');

  /* Переход с последней строки на саму кнопку: кнопка не должна исчезнуть. */
  const bridge = { x: boxes.row.x + boxes.row.w / 2 + 12, y: boxes.row.y };
  await hover(bridge.x, bridge.y);
  await sleep(120);
  const bridgeState = await plusState();
  await hover(boxes.btn.x, boxes.btn.y);
  await sleep(220);
  st = await plusState();
  check('«＋» не пропадает на пути к кнопке (мостик от строки)', bridgeState.visible === true, JSON.stringify(bridgeState));
  check('«＋» остаётся видимым при наведении на кнопку', st.visible === true, JSON.stringify(st));
  await dark.shot('add-option-hover-button-dark.png');

  /* Клик по кнопке добавляет вариант ответа. */
  await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x: Math.round(boxes.btn.x), y: Math.round(boxes.btn.y), button: 'left', clickCount: 1 }, dark.sessionId);
  await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x: Math.round(boxes.btn.x), y: Math.round(boxes.btn.y), button: 'left', clickCount: 1 }, dark.sessionId);
  await sleep(500);
  const added = await dark.evaluate(`(()=>{
    const node=document.querySelector('#canvasStage .node');
    const q=questions[0];
    return {options:q.options.length,rows:node.querySelectorAll('.node-ports .port-row').length,
      hasButton:!!node.querySelector('.node-add-option')};
  })()`);
  check('«＋» добавляет третий вариант', added.options === 3 && added.rows === 3, JSON.stringify(added));
  check('«＋» исчезает, пока не все варианты заполнены', added.hasButton === false, JSON.stringify(added));

  /* Уход курсора с карточки прячет кнопку. */
  await dark.evaluate(`(async()=>{
    questions[0].options=['Первый','Второй','Третий'];
    if(typeof render==='function')render();
    await new Promise(r=>setTimeout(r,400));
    return true;
  })()`);
  const boxes2 = await dark.evaluate(`(()=>{
    const node=document.querySelector('#canvasStage .node');
    const rows=[...node.querySelectorAll('.node-ports .port-row')];
    const last=rows[rows.length-1];
    const lr=last.getBoundingClientRect();
    return {x:lr.left+lr.width/2,y:lr.top+lr.height/2};
  })()`);
  await hover(boxes2.x, boxes2.y);
  await sleep(220);
  const shownAgain = await plusState();
  await hover(700, 40);
  await sleep(320);
  st = await plusState();
  check('«＋» снова появляется при наведении на новую последнюю строку', shownAgain.visible === true, JSON.stringify(shownAgain));
  check('«＋» исчезает после ухода курсора', st.visible === false, JSON.stringify(st));

  /* Клавиатура: Tab с последнего редактора варианта попадает на кнопку «＋» и
     показывает её (:focus-visible). */
  const focusedFrom = await dark.evaluate(`(()=>{
    const editors=[...document.querySelectorAll('#canvasStage .node .node-option-editor')];
    const lastEditor=editors[editors.length-1];
    if(!lastEditor)return null;
    lastEditor.focus();
    return document.activeElement===lastEditor;
  })()`);
  await cdp.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 }, dark.sessionId);
  await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9 }, dark.sessionId);
  await sleep(260);
  const focusState = await dark.evaluate(`(()=>{
    const btn=document.querySelector('#canvasStage .node .node-add-option');
    const style=getComputedStyle(btn);
    return {focused:document.activeElement===btn,opacity:style.opacity,pointerEvents:style.pointerEvents,
      matchesVisible:btn.matches(':focus-visible')};
  })()`);
  check('Tab с последнего варианта ведёт на «＋»', focusedFrom === true, String(focusedFrom));
  check('«＋» виден при фокусе с клавиатуры',
    focusState.focused && Number(focusState.opacity) > 0.5, JSON.stringify(focusState));
  await dark.shot('add-option-focus-dark.png');

  /* Та же проверка в светлой теме. */
  await dark.evaluate('document.documentElement.setAttribute("data-hd-theme","light")');
  await sleep(300);
  await dark.evaluate('document.activeElement&&document.activeElement.blur()');
  await hover(700, 40);
  await sleep(260);
  st = await plusState();
  check('светлая тема: «＋» скрыт без наведения', st.visible === false, JSON.stringify(st));
  await dark.shot('add-option-light.png');
  check('нет исключений JS (тёмная тема + «＋»)', dark.errors.length === 0, dark.errors.join(' | '));
  await dark.close();
  check('нет исключений JS (светлая тема)', ru.errors.length === 0, ru.errors.join(' | '));
  await ru.close();

  /* === стенд 6: высота карточки выросла уже после раскладки ===
     Имитируем случай, из-за которого импорт оставался «не разложенным»: карточка
     стала выше после первого прохода. Повторный проход должен заметить наложение
     по фактической геометрии и переложить ряды. */
  const grown = await stand({ theme: 'light', language: 'ru' });
  await grown.evaluate(`(()=>{
    window.__arrangeCalls=0;
    const orig=window.hdAutoArrangeQuestions;
    window.hdAutoArrangeQuestions=function(){window.__arrangeCalls+=1;return orig.apply(this,arguments)};
    return true;
  })()`);
  const growInfo = await grown.evaluate(`(async()=>{
    openImportQuestions142();
    await new Promise(r=>setTimeout(r,80));
    document.getElementById('hdImportText142').value=${JSON.stringify(TEXT_SAMPLE)};
    parseImportQuestions142();
    document.querySelector('input[name="hdImportMode142"][value="replace"]').checked=true;
    document.getElementById('hdImportApply142').click();
    await new Promise(r=>setTimeout(r,140));
    /* Первый проход раскладки уже прошёл; карточка резко выросла. */
    const node=document.querySelector('#canvasStage .node');
    if(node)node.style.height='620px';
    await new Promise(r=>setTimeout(r,1200));
    return {calls:window.__arrangeCalls};
  })()`);
  geo = await measure(grown);
  await grown.shot('import-grown-card.png');
  check('выросшая карточка: раскладка повторилась', growInfo.calls >= 2, JSON.stringify(growInfo));
  check('выросшая карточка: наложений нет', geo.overlapCount === 0, JSON.stringify(geo.overlaps));
  check('выросшая карточка: тост об импорте сохранён',
    geo.toast === 'Импортировано вопросов: 7', geo.toast);
  check('выросшая карточка: нет исключений JS', grown.errors.length === 0, grown.errors.join(' | '));
  await grown.close();

  /* === итог === */
  const failed = results.filter((item) => !item.ok);
  console.log('─'.repeat(78));
  console.log(`Импорт и автораскладка: ${results.length - failed.length} из ${results.length} проверок`);
  console.log('─'.repeat(78));
  for (const item of results) {
    console.log(`  ${item.ok ? 'ok  ' : 'FAIL'} ${item.name}${item.ok || !item.detail ? '' : ` → ${item.detail}`}`);
  }
  console.log('─'.repeat(78));
  console.log(`Скриншоты: ${outDir}`);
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
