#!/usr/bin/env node
/**
 * caret-import-names-check.mjs — регрессионный стенд v286 в headless Chrome.
 *
 * Запуск (нужен статический сервер проекта):
 *   node tools/serve-constructor.mjs
 *   node tools/caret-import-names-check.mjs [папка-для-скриншотов]
 *
 * Что проверяет:
 *  1) каретка в правой панели конструктора: клик мышью ставит курсор в середину
 *     текста (selectionStart по месту нажатия), ввод не сбрасывает фокус, подпись
 *     в левой панели обновляется без полного renderList(); «Диапазон шкалы»
 *     держит фокус (раньше на каждый символ вызывался render()); клик из
 *     редактора варианта на карточке в поле панели тоже ставит каретку;
 *  2) импорт опроса из JSON-файла на «Мои опросы»: экспорт healthdiary-survey и
 *     «сырой» объект сохраняются как ЧЕРНОВИК (status:'draft', карточка
 *     «Черновик», публикации нет), открываются в конструкторе; при незавершённом
 *     опросе сначала окно «Импорт создаст новую копию»; битый JSON, чужой
 *     format/formatVersion и файл без вопросов дают понятные сообщения;
 *  3) имена пациентов в кабинете аналитика: почта никогда не имя
 *     (displayName-почта → «Пациент»), firstName/secondName собираются в
 *     «Имя Фамилия», карточка берёт имя из profile, заголовок назначения — тоже
 *     имя, а не почта.
 *
 * Данные аналитики подменяются ответом hdApiRequest: бэкенд для стенда не нужен.
 * Код возврата: 0 — все проверки прошли, 1 — есть падения.
 */
import { spawn } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const baseUrl = 'http://127.0.0.1:8765';
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const outDir = process.argv[2] || join(here, '..', 'docs', 'audit-v286');
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const results = [];
const record = (name, ok, detail) => { results.push({ name, ok: !!ok, detail: String(detail ?? '') }); console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`); };

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try { const r = await fetch(url); const text = await r.text(); if (r.ok) return text; } catch { /* not yet */ }
    if (Date.now() - started > timeoutMs) throw new Error('no ' + url);
    await sleep(200);
  }
}

class Cdp {
  constructor(socket) {
    this.socket = socket; this.nextId = 1; this.pending = new Map(); this.listeners = [];
    socket.addEventListener('message', (event) => {
      let message; try { message = JSON.parse(typeof event.data === 'string' ? event.data : String(event.data)); } catch { return; }
      if (message.id && this.pending.has(message.id)) {
        const { resolve, reject } = this.pending.get(message.id); this.pending.delete(message.id);
        if (message.error) reject(new Error(message.error.message)); else resolve(message.result); return;
      }
      for (const listener of this.listeners) listener(message);
    });
  }
  send(method, params = {}, sessionId) {
    const id = this.nextId++; const payload = { id, method, params };
    if (sessionId) payload.sessionId = sessionId;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify(payload));
      setTimeout(() => { if (this.pending.has(id)) { this.pending.delete(id); reject(new Error('timeout ' + method)); } }, 20000);
    });
  }
  on(listener) { this.listeners.push(listener); }
}

async function connect(wsUrl) {
  const socket = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, { once: true });
    socket.addEventListener('error', () => reject(new Error('ws')), { once: true });
  });
  return new Cdp(socket);
}

mkdirSync(outDir, { recursive: true });
await waitForHttp(`${baseUrl}/index.html`);

const profile = mkdtempSync(join(tmpdir(), 'hd-chrome-'));
const port = 9800 + Math.floor(Math.random() * 200);
const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-sandbox', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--window-size=1440,900', `--user-data-dir=${profile}`,
  `--remote-debugging-port=${port}`, 'about:blank',
], { stdio: 'ignore' });
const cleanup = () => { try { chrome.kill(); } catch { /* done */ } };
process.on('exit', cleanup);

const version = JSON.parse(await waitForHttp(`http://127.0.0.1:${port}/json/version`));
const cdp = await connect(version.webSocketDebuggerUrl);

async function newPage() {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const errors = [];
  cdp.on((message) => {
    if (message.sessionId !== sessionId) return;
    if (message.method === 'Runtime.exceptionThrown') {
      errors.push('EXC ' + (message.params.exceptionDetails?.exception?.description || message.params.exceptionDetails?.text || '').split('\n')[0]);
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      errors.push('ERR ' + (message.params.args || []).map((arg) => arg.value ?? arg.description ?? '?').join(' '));
    }
  });
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('DOM.enable', {}, sessionId);
  const evaluate = async (expression) => {
    const response = await cdp.send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true }, sessionId);
    if (response.exceptionDetails) throw new Error('eval: ' + (response.exceptionDetails.exception?.description || response.exceptionDetails.text));
    return response.result.value;
  };
  const click = async (x, y) => {
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseMoved', x, y }, sessionId);
    await cdp.send('Input.dispatchMouseEvent', { type: 'mousePressed', x, y, button: 'left', clickCount: 1 }, sessionId);
    await cdp.send('Input.dispatchMouseEvent', { type: 'mouseReleased', x, y, button: 'left', clickCount: 1 }, sessionId);
  };
  const clickModalButton = async (label) => {
    const found = await evaluate(`(()=>{
      const modal=document.getElementById('hdSurveyImportModal');
      if(!modal||!modal.classList.contains('open'))return false;
      const button=[...modal.querySelectorAll('.hd-import-footer button')].find(item=>item.textContent.trim()===${JSON.stringify(label)});
      if(!button)return false;
      button.click();
      return true;
    })()`);
    await sleep(250);
    return found;
  };
  const type = async (text) => { await cdp.send('Input.insertText', { text }, sessionId); };
  const shot = async (name) => {
    const image = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
    const file = join(outDir, name + '.png');
    writeFileSync(file, Buffer.from(image.data, 'base64'));
    return file;
  };
  const setFiles = async (selector, files) => {
    const { root } = await cdp.send('DOM.getDocument', {}, sessionId);
    const { nodeId } = await cdp.send('DOM.querySelector', { nodeId: root.nodeId, selector }, sessionId);
    if (!nodeId) throw new Error('no node ' + selector);
    await cdp.send('DOM.setFileInputFiles', { nodeId, files }, sessionId);
  };
  const goto = async (url) => { await cdp.send('Page.navigate', { url }, sessionId); await sleep(2000); };
  return { sessionId, evaluate, click, type, shot, setFiles, goto, errors, clickModalButton };
}

/* ───────────────────────── fixtures ───────────────────────── */
const fixtureDir = mkdtempSync(join(tmpdir(), 'hd-import-'));
const validExport = {
  format: 'healthdiary-survey',
  formatVersion: 1,
  exportedAt: new Date().toISOString(),
  survey: {
    id: 'local-exported',
    meta: { title: 'Импортированный опрос сна', category: 'Неврология', type: 'Ежедневный', description: 'Проверка импорта', instruction: 'Заполняйте вечером', access: 'closed', icon: 'leaf' },
    sections: [
      { id: 1, title: 'Сон', description: '', collapsed: false },
      { id: 2, title: 'День', description: '', collapsed: false },
    ],
    questions: [
      { id: 1, sectionId: 1, x: 80, y: 100, text: 'Как вы спали?', type: 'single', options: ['Хорошо', 'Плохо'] },
      { id: 2, sectionId: 2, x: 80, y: 380, text: 'Была ли дневная сонливость?', type: 'yesno' },
    ],
    rules: [{ id: 1, from: 1, to: 2, answer: 'Плохо', optionIndex: 1, isFromTop: false }],
  },
};
const rawSurvey = {
  meta: { title: 'Сырой объект опроса' },
  sections: [{ id: 5, title: 'Единственный раздел' }],
  questions: [{ id: 9, sectionId: 5, text: 'Вопрос без координат', type: 'text' }],
  rules: [],
};
const brokenJson = '{"format":"healthdiary-survey", "survey": {"meta": {"title": "Сломанный"}, }';
const wrongFormat = { format: 'some-other-app', formatVersion: 3, survey: { meta: { title: 'Чужой файл' }, questions: [{ id: 1, text: 'x' }] } };
const noQuestions = { format: 'healthdiary-survey', formatVersion: 1, survey: { meta: { title: 'Пустой' }, questions: [] } };
const files = {
  valid: join(fixtureDir, 'valid-export.json'),
  raw: join(fixtureDir, 'raw-survey.json'),
  broken: join(fixtureDir, 'broken.json'),
  wrong: join(fixtureDir, 'wrong-format.json'),
  empty: join(fixtureDir, 'no-questions.json'),
};
writeFileSync(files.valid, JSON.stringify(validExport, null, 2), 'utf8');
writeFileSync(files.raw, JSON.stringify(rawSurvey, null, 2), 'utf8');
writeFileSync(files.broken, brokenJson, 'utf8');
writeFileSync(files.wrong, JSON.stringify(wrongFormat, null, 2), 'utf8');
writeFileSync(files.empty, JSON.stringify(noQuestions, null, 2), 'utf8');

/* ───────────────── 1. Caret in the builder panel ───────────────── */
{
  const page = await newPage();
  await page.goto(`${baseUrl}/create.html`);
  await page.evaluate(`(()=>{const t=document.getElementById('startTitle');if(t)t.value='Проверка каретки';window.startBuilder();return true})()`);
  await sleep(2600);
  await page.evaluate(`(()=>{
    const q=getSel();
    q.text='Пациент жалуется на головную боль по утрам ежедневно и днём';
    q.options=['Редко','Часто'];
    renderPanel();
    const ta=document.querySelector('#properties textarea[oninput*="updateText"]');
    ta.dataset.hdProbe='question-text';
    return true;
  })()`);
  await sleep(400);
  const textField = `document.querySelector('#properties textarea[oninput*="updateText"]')`;
  const geometry = await page.evaluate(`(()=>{const ta=${textField};const r=ta.getBoundingClientRect();const cs=getComputedStyle(ta);return {x:r.left,y:r.top,w:r.width,h:r.height,pl:parseFloat(cs.paddingLeft),pt:parseFloat(cs.paddingTop),lh:parseFloat(cs.lineHeight)}})()`);
  const midX = geometry.x + geometry.pl + 120;
  const midY = geometry.y + geometry.pt + (geometry.lh || 20) / 2;
  await page.click(midX, midY);
  await sleep(250);
  const clickedCaret = await page.evaluate(`(()=>{const ta=${textField};return {focused:document.activeElement===ta,sel:ta.selectionStart}})()`);
  record('каретка: клик мышью ставит курсор в середину текста', clickedCaret.focused && clickedCaret.sel > 5, `selectionStart=${clickedCaret.sel}`);

  await page.evaluate(`(()=>{window.__renderListCalls=0;const original=renderList;window.renderList=function(){window.__renderListCalls++;return original.apply(this,arguments)};try{renderList=window.renderList}catch(e){}window.__listTextBefore=(document.querySelector('#sectionList .question-item[data-question-id="'+getSel().id+'"] .q-text')||{}).textContent;return true})()`);
  await sleep(100);
  await page.type('ЖЖ');
  await sleep(350);
  const typed = await page.evaluate(`(()=>{
    const ta=${textField};
    const state=window.__hdProbeSpace||{};
    return {
      focused: document.activeElement===ta,
      sel: ta.selectionStart,
      value: ta.value.slice(0, 60),
      model: getSel().text.slice(0, 60),
      listCalls: window.__renderListCalls,
      listText: (document.querySelector('#sectionList .question-item[data-question-id="'+getSel().id+'"] .q-text')||{}).textContent,
    };
  })()`);
  record('ввод: фокус и каретка не сбрасываются, модель совпадает с полем', typed.focused && typed.model === typed.value && typed.value.indexOf('ЖЖ') > 0, `selectionStart=${typed.sel}`);
  record('ввод: левая панель обновляется без полного renderList()', typed.listCalls === 0 && String(typed.listText || '').indexOf('ЖЖ') > 0 && String(typed.model || '').indexOf('ЖЖ') > 0, `renderList=${typed.listCalls}, listText=${JSON.stringify(typed.listText)}, model=${JSON.stringify(typed.model)}`);

  // Клик в поле «Диапазон шкалы» (раньше на каждый символ вызывался render()).
  await page.evaluate(`(()=>{setType('scale');return true})()`);
  await sleep(400);
  const scale = await page.evaluate(`(()=>{const el=document.querySelector('#properties input[oninput*="updateScale"]');if(!el)return null;try{el.scrollIntoView({block:'center'})}catch(e){}const r=el.getBoundingClientRect();return {x:r.left,y:r.top,w:r.width,h:r.height,vh:innerHeight,vw:innerWidth}})()`);
  if (scale) {
    await page.evaluate(`(()=>{window.__renderPanelCalls=0;const original=window.renderPanel;window.renderPanel=function(){window.__renderPanelCalls++;return original.apply(this,arguments)};try{renderPanel=window.renderPanel}catch(e){}return true})()`);
    const where = await page.evaluate(`(()=>{const el=document.querySelector('#properties input[oninput*="updateScale"]');const target=document.elementFromPoint(${scale.x + 18}, ${scale.y + scale.h / 2});return {tag:target&&target.tagName,cls:target&&String(target.className),same:target===el,rect:[Math.round(${scale.x}),Math.round(${scale.y}),${scale.w},${scale.h}],vh:${scale.vh}}})()`);
    await page.click(scale.x + 18, scale.y + scale.h / 2);
    await sleep(220);
    const afterClick = await page.evaluate(`(()=>{const el=document.querySelector('#properties input[oninput*="updateScale"]');const ae=document.activeElement;return {focused:ae===el,tag:ae&&ae.tagName,cls:ae&&String(ae.className),val:el.value}})()`);
    await page.type('7');
    await sleep(300);
    const scaleState = await page.evaluate(`(()=>{const el=document.querySelector('#properties input[oninput*="updateScale"]');const ae=document.activeElement;return {focused:ae===el,rp:window.__renderPanelCalls,model:getSel().scaleMin,value:el.value}})()`);
    record('поле «Диапазон шкалы» держит фокус при вводе', scaleState.focused && scaleState.rp === 0, `renderPanel=${scaleState.rp}, значение=${scaleState.value}, нажатие=${JSON.stringify(where)}, послеКлика=${JSON.stringify(afterClick)}`);
  } else {
    record('поле «Диапазон шкалы» держит фокус при вводе', false, 'поле не найдено');
  }

  // Синхронная перерисовка панели во время ввода (например, из подсчёта баллов)
  // не должна выбрасывать каретку: выделение переносится в новое поле.
  const restored = await page.evaluate(`(()=>{
    const sel='#properties textarea[oninput*="updateText"]';
    const ta=document.querySelector(sel);
    ta.focus();
    ta.setSelectionRange(3,9);
    const before={start:ta.selectionStart,end:ta.selectionEnd};
    renderPanel();
    const now=document.querySelector(sel);
    return {before,focused:document.activeElement===now,start:now.selectionStart,end:now.selectionEnd,sameNode:now===ta};
  })()`);
  record('каретка и выделение переживают перерисовку панели', restored.focused && !restored.sameNode && restored.start === 3 && restored.end === 9, JSON.stringify(restored));

  // Клик из редактора варианта на карточке в поле «Текст вопроса» панели.
  await page.evaluate(`(()=>{setType('single');const q=getSel();q.options=['Редко','Часто'];render();return true})()`);
  await sleep(500);
  const cardOption = await page.evaluate(`(()=>{const el=document.querySelector('#canvasStage .node .node-option-editor');if(!el)return null;const r=el.getBoundingClientRect();return {x:r.left,y:r.top,w:r.width,h:r.height}})()`);
  if (cardOption) {
    await page.click(cardOption.x + 20, cardOption.y + cardOption.h / 2);
    await sleep(200);
    await page.type('-X');
    await sleep(200);
    const textGeoAgain = await page.evaluate(`(()=>{const ta=${textField};try{ta.scrollIntoView({block:'center'})}catch(e){}const r=ta.getBoundingClientRect();const cs=getComputedStyle(ta);return {x:r.left,y:r.top,w:r.width,h:r.height,pl:parseFloat(cs.paddingLeft),pt:parseFloat(cs.paddingTop),lh:parseFloat(cs.lineHeight)}})()`);
    const textMidX = textGeoAgain.x + textGeoAgain.pl + 40;
    const textMidY = textGeoAgain.y + textGeoAgain.pt + (textGeoAgain.lh || 20) / 2;
    await page.click(textMidX, textMidY);
    await sleep(400);
    const afterCross = await page.evaluate(`(()=>{const ta=${textField};return {focused:document.activeElement===ta,sel:ta.selectionStart}})()`);
    await page.type('QQ');
    await sleep(250);
    const afterCrossType = await page.evaluate(`(()=>{const ta=${textField};return {focused:document.activeElement===ta,sel:ta.selectionStart,val:ta.value.slice(0,60)}})()`);
    record('клик из редактора на карточке в панель ставит каретку', afterCross.focused && afterCross.sel > 0, `selectionStart=${afterCross.sel}, после ввода=${afterCrossType.sel}, rect=${JSON.stringify(textGeoAgain)}`);
    record('после такого клика ввод попадает в поле', afterCrossType.focused && afterCrossType.val.indexOf('QQ') > 0, afterCrossType.val.slice(0, 40));
  } else {
    record('клик из редактора на карточке в панель ставит каретку', false, 'редактор варианта не найден');
  }
  await page.shot('01-builder-caret');
  record('консоль конструктора чистая', page.errors.length === 0, page.errors.slice(0, 3).join(' | '));
  await cdp.send('Target.closeTarget', { targetId: (await cdp.send('Target.getTargets')).targetInfos.at(-1).targetId }).catch(() => {});
}

/* ────────── 2. Survey import from JSON on «Мои опросы» ────────── */
{
  const page = await newPage();
  await page.goto(`${baseUrl}/index.html`);
  await page.evaluate(`(()=>{sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'creator',email:'doctor@example.com',name:'Доктор Тестов',loginAt:new Date().toISOString()}));sessionStorage.setItem('healthdiary_role','creator');localStorage.removeItem('healthdiary_surveys_v3');localStorage.removeItem('healthdiary_builder_payload_v1');localStorage.removeItem('healthdiary_builder_recovery_v120');sessionStorage.removeItem('healthdiary_current_builder_survey_id');return true})()`);
  await page.goto(`${baseUrl}/dashboard.html`);
  await sleep(2200);
  const pageCheck = await page.evaluate(`({href:location.href, page:document.body.dataset.page, hasButton:!!document.getElementById('hdImportSurveyBtn'), hasGrid:!!document.getElementById('surveyGrid')})`);
  record('дашборд: кнопка «Импорт из файла» есть в «Мои опросы»', pageCheck.page === 'dashboard' && pageCheck.hasButton, JSON.stringify(pageCheck));
  await page.shot('02-dashboard-import-button');

  // валидный экспорт
  await page.evaluate(`(()=>{hdImportSurveyOpen();return true})()`);
  await sleep(300);
  await page.setFiles('#hdImportSurveyFile', [files.valid]);
  await sleep(900);
  const success = await page.evaluate(`(()=>{
    const modal=document.getElementById('hdSurveyImportModal');
    const text=(modal&&modal.querySelector('[data-hd-survey-import-actions]')?modal.textContent:'');
    return {open:!!modal&&modal.classList.contains('open'), title:(modal&&modal.querySelector('[data-hd-survey-import-title]')||{}).textContent, lead:(modal&&modal.querySelector('[data-hd-survey-import-lead]')||{}).textContent, facts:[...(modal?modal.querySelectorAll('.hd-import-survey-facts li'):[])].map(li=>li.textContent)};
  })()`);
  record('импорт валидного экспорта: диалог «черновик»', success.open && /черновик/i.test(success.title), `${success.title} | ${success.lead}`);
  const stored = await page.evaluate(`(()=>{const list=JSON.parse(localStorage.getItem('healthdiary_surveys_v3')||'[]');const item=list[0]||null;return {count:list.length,status:item&&item.status,title:item&&item.meta&&item.meta.title,q:item&&item.questions&&item.questions.length,sec:item&&item.sections&&item.sections.length,rules:item&&item.rules&&item.rules.length}})()`);
  record('импорт: payload сохранён со status draft', stored.count === 1 && stored.status === 'draft', JSON.stringify(stored));
  await page.evaluate(`(()=>{hdImportSurveyDialogClose();return true})()`);
  await sleep(400);
  const card = await page.evaluate(`(()=>{const grid=document.getElementById('surveyGrid');const cards=[...grid.querySelectorAll('.survey-card')];return cards.map(card=>({title:(card.querySelector('h3')||{}).textContent,status:(card.querySelector('.status-pill')||{}).textContent,actions:[...card.querySelectorAll('.card-action')].map(b=>b.textContent)}))})()`);
  const draftCard = card.find((item) => /Импортированный опрос сна/.test(item.title || ''));
  record('импорт: карточка со статусом «Черновик»', !!draftCard && /Черновик/.test(draftCard.status || ''), JSON.stringify(card).slice(0, 240));
  record('импорт: публикация не выполнялась (нет «Опубликован»)', !card.some((item) => /Опубликован/.test(item.status || '')), JSON.stringify(card.map((item) => item.status)));
  await page.shot('03-dashboard-imported-draft');

  // «открытый опрос в конструкторе»: кладём снимок восстановления и проверяем
  // предупреждение «импорт создаст новую копию» + импорт «сырого» объекта.
  await page.evaluate(`(()=>{localStorage.setItem('healthdiary_builder_recovery_v120',JSON.stringify({version:1,currentSurveyId:null,surveyMeta:{title:'Незавершённый опрос'},questions:[{id:1,sectionId:1,text:'x',type:'text'}],sections:[{id:1,title:'Раздел 1'}],rules:[],savedAt:Date.now()}));return true})()`);
  await page.evaluate(`(()=>{hdImportSurveyOpen();return true})()`);
  await sleep(350);
  const needConfirm = await page.evaluate(`(()=>{const modal=document.getElementById('hdSurveyImportModal');return modal&&modal.classList.contains('open')?modal.textContent.replace(/\\s+/g,' ').slice(0,200):''})()`);
  record('импорт при открытом черновике: предлагает копию', /Импорт создаст новую копию/.test(needConfirm) && /Незавершённый опрос/.test(needConfirm), needConfirm.slice(0, 120));
  await page.shot('03b-import-open-survey-warning');
  await page.clickModalButton('Продолжить импорт');
  await page.setFiles('#hdImportSurveyFile', [files.raw]);
  await sleep(900);
  const rawStored = await page.evaluate(`(()=>{const list=JSON.parse(localStorage.getItem('healthdiary_surveys_v3')||'[]');const item=list.find(x=>x.meta&&/Сырой объект/.test(x.meta.title||''));return {count:list.length,found:!!item,status:item&&item.status,q:item&&item.questions&&item.questions.length,x:item&&item.questions&&item.questions[0]&&item.questions[0].x,y:item&&item.questions&&item.questions[0]&&item.questions[0].y}})()`);
  record('импорт «сырого» объекта без обёртки', rawStored.found && rawStored.status === 'draft' && Number.isFinite(rawStored.x), JSON.stringify(rawStored));
  await page.evaluate(`(()=>{hdImportSurveyDialogClose();return true})()`);
  await sleep(300);

  // битый JSON
  await page.evaluate(`(()=>{localStorage.removeItem('healthdiary_builder_recovery_v120');hdImportSurveyOpen();return true})()`);
  await sleep(250);
  await page.setFiles('#hdImportSurveyFile', [files.broken]);
  await sleep(700);
  const broken = await page.evaluate(`(()=>{const modal=document.getElementById('hdSurveyImportModal');return {title:(modal.querySelector('[data-hd-survey-import-title]')||{}).textContent,error:(modal.querySelector('[data-hd-survey-import-error]')||{}).textContent,open:modal.classList.contains('open')}})()`);
  record('битый JSON: понятное сообщение об ошибке', broken.open && /не является корректным JSON/i.test(broken.error || ''), `${broken.title} | ${broken.error}`.slice(0, 200));
  await page.shot('04-import-broken-json');

  // чужой формат
  await page.clickModalButton('Выбрать другой файл');
  await page.setFiles('#hdImportSurveyFile', [files.wrong]);
  await sleep(700);
  const wrong = await page.evaluate(`(()=>{const modal=document.getElementById('hdSurveyImportModal');return (modal.querySelector('[data-hd-survey-import-error]')||{}).textContent||''})()`);
  record('чужой format/formatVersion: ошибка с ожидаемым форматом', /healthdiary-survey/.test(wrong), wrong.slice(0, 160));

  // нет вопросов
  await page.clickModalButton('Выбрать другой файл');
  await page.setFiles('#hdImportSurveyFile', [files.empty]);
  await sleep(700);
  const empty = await page.evaluate(`(()=>{const modal=document.getElementById('hdSurveyImportModal');return (modal.querySelector('[data-hd-survey-import-error]')||{}).textContent||''})()`);
  record('файл без вопросов: ошибка «импортировать нечего»', /нет вопросов/i.test(empty), empty.slice(0, 160));
  await page.evaluate(`(()=>{hdImportSurveyDialogClose();return true})()`);
  record('консоль дашборда чистая', page.errors.length === 0, page.errors.slice(0, 3).join(' | '));
}

/* ─── 2b. Импорт открывается в конструкторе как черновик ─── */
{
  const page = await newPage();
  await page.goto(`${baseUrl}/index.html`);
  await page.evaluate(`(()=>{sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'creator',email:'doctor@example.com',name:'Доктор Тестов',loginAt:new Date().toISOString()}));localStorage.removeItem('healthdiary_surveys_v3');localStorage.removeItem('healthdiary_builder_payload_v1');localStorage.removeItem('healthdiary_builder_recovery_v120');sessionStorage.removeItem('healthdiary_current_builder_survey_id');return true})()`);
  await page.goto(`${baseUrl}/dashboard.html`);
  await sleep(2000);
  await page.evaluate(`(()=>{hdImportSurveyOpen();return true})()`);
  await sleep(250);
  await page.setFiles('#hdImportSurveyFile', [files.valid]);
  await sleep(900);
  const opened = await page.clickModalButton('Открыть в конструкторе');
  await sleep(2600);
  const builder = await page.evaluate(`(()=>({href:location.href, page:document.body.dataset.page, questions:(typeof questions!=='undefined'?questions.length:null), title:(typeof surveyMeta!=='undefined'&&surveyMeta?surveyMeta.title:null), listRows:document.querySelectorAll('#sectionList .question-item').length, panel:!!document.querySelector('#properties textarea[oninput*="updateText"]')}))()`);
  record('импортированный черновик открывается в конструкторе', opened && /builder\.html$/.test(builder.href) && builder.questions >= 2 && /Импортированный/.test(String(builder.title || '')), JSON.stringify(builder));
  await page.shot('11-import-opened-in-builder');
  record('консоль конструктора после импорта чистая', page.errors.length === 0, page.errors.slice(0, 3).join(' | '));
}

/* ───────── 3. Patient names in the analytics cabinet ───────── */
{
  const page = await newPage();
  await page.goto(`${baseUrl}/index.html`);
  await page.evaluate(`(()=>{sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'analytics',email:'doctor@example.com',name:'Доктор Тестов',loginAt:new Date().toISOString()}));sessionStorage.setItem('healthdiary_role','analytics');sessionStorage.setItem('healthdiary_server_session_v1',JSON.stringify({accountId:'acc-1',email:'doctor@example.com',displayName:'Доктор Тестов',token:'demo-token'}));return true})()`);
  await page.goto(`${baseUrl}/analytics.html`);
  await sleep(2200);
  const pageInfo = await page.evaluate(`({href:location.href, page:document.body.dataset.page, list:!!document.getElementById('analyticsClientList')})`);
  const patients = [
    { patientId: 'p-1', accountId: 'a-1', displayName: 'Анна Смирнова', email: 'anna@example.com', completed: 3, total: 4, lastActivityAt: '2026-11-20T09:00:00Z', lastSurveyTitle: 'Дневник сна', addedAt: '2026-10-01T09:00:00Z' },
    { patientId: 'p-2', accountId: 'a-2', displayName: 'ivan.petrov@example.com', email: 'ivan.petrov@example.com', completed: 1, total: 2, lastActivityAt: '2026-11-19T09:00:00Z', lastSurveyTitle: 'Дневник сна', addedAt: '2026-10-02T09:00:00Z' },
    { patientId: 'p-3', accountId: 'a-3', displayName: 'Пациент', email: '', completed: 0, total: 0, lastActivityAt: null, lastSurveyTitle: null, addedAt: '2026-10-03T09:00:00Z' },
    { patientId: 'p-4', accountId: 'a-4', displayName: 'olga.kim@example.com', firstName: 'Ольга', secondName: 'Ким', email: 'olga.kim@example.com', completed: 2, total: 2, lastActivityAt: '2026-11-21T09:00:00Z', lastSurveyTitle: 'Дневник сна', addedAt: '2026-10-04T09:00:00Z' },
  ];
  const stub = await page.evaluate(`(()=>{
    window.__hdPatients=${JSON.stringify(patients)};
    window.hdApiRequest=async function(method,url){
      if(/\\/api\\/clinician\\/patients$/.test(String(url)))return {ok:true,status:200,payload:window.__hdPatients};
      if(/\\/api\\/clinician\\/patients\\/all/.test(String(url)))return {ok:true,status:200,payload:window.__hdPatients};
      if(/\\/api\\/clinician\\/patients\\/p-2$/.test(String(url)))return {ok:true,status:200,payload:{patientId:'p-2',accountId:'a-2',displayName:'ivan.petrov@example.com',email:'ivan.petrov@example.com',completed:1,total:2,profile:{firstName:'Иван',secondName:'Петров'}}};
      if(/\\/api\\/clinician\\/patients\\/p-1$/.test(String(url)))return {ok:true,status:200,payload:{patientId:'p-1',accountId:'a-1',displayName:'Анна Смирнова',email:'anna@example.com',completed:3,total:4,profile:{firstName:'Анна',secondName:'Смирнова'}}};
      if(/\\/api\\/clinician\\/patients\\/p-3$/.test(String(url)))return {ok:true,status:200,payload:{patientId:'p-3',accountId:'a-3',displayName:'Пациент',email:'',completed:0,total:0,profile:null}};
      if(/surveys|notes|history|favorites/.test(String(url)))return {ok:true,status:200,payload:[]};
      return {ok:true,status:200,payload:[]};
    };
    try{hdClinicianLoadPatients(true);}catch(error){return String(error)}
    return 'ok';
  })()`);
  await sleep(900);
  const listState = await page.evaluate(`(()=>{
    const rows=[...document.querySelectorAll('#analyticsClientList .analytics-client-row, #analyticsClientList .hd-cab-row')];
    const names=[...document.querySelectorAll('#analyticsClientList .hd-cab-cell-patient b')].map(el=>el.textContent);
    const prefixes=[...document.querySelectorAll('#analyticsClientList .hd-cab-row-avatar')].map(el=>el.textContent);
    return {rows:rows.length,names,prefixes,html:document.getElementById('analyticsClientList').textContent.replace(/\\s+/g,' ').slice(0,300)};
  })()`);
  record('пациенты: список загрузился', listState.rows >= 3, `строк=${listState.rows}`);
  const emailAsName = (listState.names || []).filter((name) => String(name).includes('@'));
  record('пациенты: почта не показывается как имя', emailAsName.length === 0, `имена=${JSON.stringify(listState.names)}`);
  record('пациенты: у пациента без имени подпись «Пациент»', (listState.names || []).includes('Пациент'), JSON.stringify(listState.names));
  record('пациенты: firstName/secondName собираются в «Имя Фамилия»', (listState.names || []).includes('Ольга Ким'), JSON.stringify(listState.names));
  const initials = listState.prefixes || [];
  record('пациенты: инициалы не из почты', initials.every((value) => String(value).indexOf('@') < 0), JSON.stringify(initials));
  await page.evaluate(`(()=>{if(typeof hdCabinetGo==='function')hdCabinetGo('patients');return true})()`);
  await sleep(600);
  await page.shot('05-analytics-patients-names');

  // карточка пациента: имя из profile.firstName/secondName
  await page.evaluate(`(()=>{const row=[...document.querySelectorAll('#analyticsClientList .analytics-client-row')].find(el=>/ivan\\.petrov/i.test(el.textContent));if(row)row.click();return true})()`);
  await sleep(1200);
  const cardState = await page.evaluate(`(()=>{const screen=document.getElementById('hdPatientScreen');return {open:!!screen,heading:screen?(screen.querySelector('.hd-patient-identity-copy h2')||{}).textContent:'',email:screen?(screen.querySelector('[data-hd-patient-email]')||{}).textContent:''}})()`);
  record('карточка пациента: «Имя Фамилия» из profile, почта отдельно', cardState.open && /Иван Петров/.test(cardState.heading || '') && /@/.test(cardState.email || ''), JSON.stringify(cardState));
  await page.shot('06-analytics-patient-card');
  await page.evaluate(`(()=>{if(typeof hdPatientClose==='function')hdPatientClose({refresh:false});return true})()`);
  await sleep(300);

  // модалка «Назначить опрос»
  const assign = await page.evaluate(`(async()=>{
    const patient={patientId:'p-2',accountId:'a-2',displayName:'ivan.petrov@example.com',email:'ivan.petrov@example.com'};
    try{ await hdClinicianOpenAssign(patient); }catch(error){ return 'ERR '+String(error); }
    const title=document.querySelector('.preview-title');
    return {title:title?title.textContent:null};
  })()`);
  record('назначение опроса: заголовок — имя пациента, не почта', !!assign && !/@/.test(String(assign.title || '')), JSON.stringify(assign));
  await page.shot('07-analytics-assign-dialog');
  record('консоль аналитики чистая', page.errors.length === 0, page.errors.slice(0, 3).join(' | '));
}

console.log('\n' + '─'.repeat(70));
const failed = results.filter((item) => !item.ok);
console.log(`ПРОЙДЕНО: ${results.length - failed.length} из ${results.length}`);
if (failed.length) {
  console.log('НЕ ПРОЙДЕНО:');
  failed.forEach((item) => console.log(' - ' + item.name + ': ' + item.detail));
}
console.log('Скриншоты: ' + outDir);
cleanup();
process.exit(failed.length ? 1 : 0);
