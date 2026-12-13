#!/usr/bin/env node
/**
 * delete-survey-dialog-check.mjs — сценарий удаления опроса в headless Chrome.
 *
 * Что проверяется (dashboard.html, «Мои опросы», карточка → «Удалить»):
 *   1. клик открывает модальное окно: role=dialog, aria-modal, заголовок,
 *      предупреждение, поле «Причина удаления», счётчик, «Отмена»/«Удалить опрос»;
 *   2. «Удалить опрос» недоступна с пустой причиной и с 2 символами, доступна с 3;
 *   3. «Отмена», Esc и клик по фону закрывают окно;
 *   4. подтверждение отправляет DELETE /api/constructor/surveys/{id} с телом
 *      {"reason":"…"} и Content-Type: application/json;
 *   5. ответ 400 показывается в окне и окно не закрывается;
 *   6. успех — тост, карточка исчезает, счётчики обнуляются;
 *   7. 390 px: окно в экране, textarea не вылезает, нет горизонтального скролла;
 *   8. тёмная тема и английский интерфейс (i18n);
 *   9. v263: черновик (status=draft, publishedVersionNumber=null) удаляется без
 *      вопроса о причине — окно «Удалить черновик?», кнопка доступна сразу,
 *      в DELETE уходит служебная причина «Черновик удалён»;
 *  10. v263: опубликованный опрос с открытым черновиком следующей версии
 *      (status='draft' в списке, но publishedVersionNumber есть) по-прежнему
 *      требует причину — иначе сервер не уведомит пациентов.
 *
 * Запуск (сервер и Chrome поднимает сам, зависимостей нет):
 *   node tools/delete-survey-dialog-check.mjs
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
const outDir = process.argv[2] || join(repoRoot, 'docs', 'audit-delete-survey');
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

/* ---------- статический сервер проекта ---------- */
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

/* ---------- стенд: подмена /api/** и сессия сервера ---------- */
const SURVEY_ID = '11111111-1111-4111-8111-111111111111';
const DRAFT_ID = '22222222-2222-4222-8222-222222222222';
const PUBLISHED_WITH_DRAFT_ID = '33333333-3333-4333-8333-333333333333';
const REASON_400 = 'Укажите причину удаления (минимум 3 символа)';

const LOCAL_SURVEY = {
  id: 'local-1', status: 'active', updatedAt: 'Только что',
  meta: { title: 'Опрос-черновик', category: 'Сон', description: 'Локальный опрос', type: 'Ежедневно' },
  sections: [{ id: 1, title: 'Основной раздел' }],
  questions: [{ id: 1, text: 'Вопрос', type: 'single', options: ['Да', 'Нет'] }],
  rules: [],
};

/* settings — настройки кабинета; serverMode=false — демо-режим: серверной
   сессии нет, в localStorage лежит локальный опрос.
   surveys — карточки серверного списка (по умолчанию опубликованный опрос). */
const stubSource = (settings, serverMode = true, surveys = null) => `
(function(){
  window.__hdCalls=[];
  window.__hdSurveys=${JSON.stringify(surveys || [{
    id: SURVEY_ID, title: 'Шкала тревоги', accessLevel: 'closed',
    status: 'published', publishedVersionNumber: 1, hasDraft: false, versionNumber: 1,
    questions: 10, sections: 2, updatedAt: '2026-11-10T10:00:00Z', publicId: 'HD-1',
  }])};
  /* '400' — сервер отвечает 400 на DELETE, null — успех (204). */
  window.__hdDeleteResponse=null;
  window.fetch=function(input,init){
    const url=typeof input==='string'?input:((input&&input.url)||'');
    const method=String((init&&init.method)||'GET').toUpperCase();
    const headers=(init&&init.headers)||{};
    window.__hdCalls.push({url:url,method:method,headers:Object.assign({},headers),body:init&&init.body!=null?String(init.body):null});
    if(url.indexOf('/api/constructor/surveys')>=0){
      if(method==='GET'&&/\\/api\\/constructor\\/surveys$/.test(url)){
        return Promise.resolve(new Response(JSON.stringify(window.__hdSurveys),{status:200,headers:{'Content-Type':'application/json'}}));
      }
      if(method==='DELETE'){
        if(window.__hdDeleteResponse==='400'){
          return Promise.resolve(new Response(JSON.stringify({error:'${REASON_400}'}),{status:400,headers:{'Content-Type':'application/json'}}));
        }
        window.__hdSurveys=[];
        return Promise.resolve(new Response(null,{status:204}));
      }
      return Promise.resolve(new Response('{}',{status:200,headers:{'Content-Type':'application/json'}}));
    }
    if(url.indexOf('/api/')>=0){
      return Promise.resolve(new Response(url.indexOf('/api/kb')>=0?'[]':'{}',{status:200,headers:{'Content-Type':'application/json'}}));
    }
    return Promise.resolve(new Response('',{status:404}));
  };
  try{
    localStorage.setItem('healthdiary_creator_settings_v1',JSON.stringify(${JSON.stringify(settings)}));
    sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'creator',name:'Тест',email:'test@example.com'}));
    if(${serverMode})sessionStorage.setItem('healthdiary_server_session_v1',JSON.stringify({token:'test-token',email:'test@example.com',displayName:'Тест'}));
    else{
      localStorage.setItem('healthdiary_surveys_v3',JSON.stringify([${JSON.stringify(LOCAL_SURVEY)}]));
      sessionStorage.removeItem('healthdiary_server_session_v1');
    }
  }catch(e){}
})();
`;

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
  const profile = mkdtempSync(join(tmpdir(), 'hd-del-chrome-'));
  const port = 9900 + Math.floor(Math.random() * 200);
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

  /* === стенд 1: русский интерфейс, светлая тема, десктоп === */
  const stand = async (initSource, width, height) => {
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
    await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: initSource }, sessionId);
    await cdp.send('Emulation.setDeviceMetricsOverride', {
      width, height, deviceScaleFactor: 1, mobile: width <= 480,
    }, sessionId);
    await cdp.send('Page.navigate', { url: `${baseUrl}/dashboard.html` }, sessionId);
    await sleep(1800);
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
    return { targetId, sessionId, evaluate, shot, errors };
  };

  const openDialog = async (page) => {
    await page.evaluate('document.querySelector(".survey-card .danger-action").click()');
    await sleep(250);
    return page.evaluate(`(()=>{
      const overlay=document.querySelector('[data-hd-delete-dialog]');
      if(!overlay)return {open:false};
      const panel=overlay.querySelector('.preview-modal');
      const textarea=overlay.querySelector('[data-hd-delete-reason]');
      const confirm=overlay.querySelector('[data-hd-delete-confirm]');
      const cancel=overlay.querySelector('[data-hd-delete-cancel]');
      return {
        open:true,
        role:panel.getAttribute('role'),
        ariaModal:panel.getAttribute('aria-modal'),
        focused: document.activeElement===textarea,
        confirmFocused: document.activeElement===confirm,
        heading:(overlay.querySelector('#hdDeleteSurveyTitle')||{}).textContent||'',
        lead:(overlay.querySelector('#hdDeleteSurveyLead')||{}).textContent||'',
        name:(overlay.querySelector('.hd-delete-name')||{}).textContent||'',
        hasTextarea:!!textarea,
        required:!!(textarea&&textarea.required),
        maxlength:Number(textarea&&textarea.getAttribute('maxlength')),
        html:textarea?textarea.outerHTML.slice(0,220):'',
        counter:(overlay.querySelector('[data-hd-delete-counter]')||{}).textContent||'',
        confirmText:(confirm||{}).textContent||'',
        confirmDisabled:!!(confirm&&confirm.disabled),
        cancelText:(cancel||{}).textContent||''
      };
    })()`);
  };

  const setReason = (page, value) => page.evaluate(`(function(){
    const field=document.querySelector('[data-hd-delete-reason]');
    field.value=${JSON.stringify(value)};
    field.dispatchEvent(new Event('input',{bubbles:true}));
    const confirm=document.querySelector('[data-hd-delete-confirm]');
    const counter=document.querySelector('[data-hd-delete-counter]');
    return {disabled:!!confirm.disabled,counter:counter?counter.textContent:''};
  })()`);

  const ru = await stand(stubSource({ theme: 'light', language: 'ru' }), 1440, 900);

  /* карточка серверного опроса отрисовалась */
  let cards = await ru.evaluate('document.querySelectorAll(".survey-card:not(.survey-card-skeleton)").length');
  check('карточка серверного опроса на экране', cards === 1, `карточек: ${cards}`);

  let state = await openDialog(ru);
  await ru.shot('dialog-light.png');
  check('клик «Удалить» открывает окно', state.open, JSON.stringify(state));
  check('role=dialog', state.role === 'dialog', state.role);
  check('aria-modal=true', state.ariaModal === 'true', state.ariaModal);
  check('заголовок «Удалить опрос из общей базы?»', state.heading.trim() === 'Удалить опрос из общей базы?', state.heading);
  check('предупреждение про «Удалённые» и пациентов',
    state.lead.includes('Удалённые') && state.lead.includes('пациенты получат сообщение'), state.lead);
  check('в окне название опроса', state.name.includes('Шкала тревоги'), state.name);
  check('поле «Причина удаления» обязательно', state.hasTextarea && state.required, JSON.stringify(state));
  check('maxlength поля = 500', state.maxlength === 500, `${state.maxlength} :: ${state.html}`);
  check('счётчик символов на нуле', state.counter === '0 / 500', state.counter);
  check('кнопки «Отмена» и «Удалить опрос»', state.cancelText.trim() === 'Отмена' && state.confirmText.trim() === 'Удалить опрос',
    `${state.cancelText} / ${state.confirmText}`);
  check('кнопка «Удалить опрос» недоступна без причины', state.confirmDisabled);
  check('фокус сразу в поле причины', state.focused);

  let typed = await setReason(ru, 'ok');
  check('2 символа — кнопка недоступна', typed.disabled && typed.counter === '2 / 500', JSON.stringify(typed));
  typed = await setReason(ru, 'цап');
  check('3 символа — кнопка доступна', !typed.disabled && typed.counter === '3 / 500', JSON.stringify(typed));
  typed = await setReason(ru, 'устарел');
  check('счётчик считает длину', typed.counter === '7 / 500', typed.counter);

  await ru.evaluate('document.querySelector("[data-hd-delete-cancel]").click()');
  await sleep(150);
  check('«Отмена» закрывает окно', await ru.evaluate('!document.querySelector("[data-hd-delete-dialog]")'));

  await openDialog(ru);
  await cdp.send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 }, ru.sessionId);
  await cdp.send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 }, ru.sessionId);
  await sleep(200);
  check('Esc закрывает окно', await ru.evaluate('!document.querySelector("[data-hd-delete-dialog]")'));

  await openDialog(ru);
  await ru.evaluate('document.querySelector("[data-hd-delete-dialog]").click()');
  await sleep(150);
  check('клик по фону закрывает окно', await ru.evaluate('!document.querySelector("[data-hd-delete-dialog]")'));

  /* 400: причина отклонена сервером — ошибка в окне, окно не закрывается */
  await openDialog(ru);
  await setReason(ru, 'тестовая причина удаления');
  await ru.evaluate('window.__hdDeleteResponse="400"');
  await ru.evaluate('document.querySelector("[data-hd-delete-confirm]").click()');
  await sleep(500);
  const after400 = await ru.evaluate(`(()=>{
    const overlay=document.querySelector('[data-hd-delete-dialog]');
    if(!overlay)return {open:false};
    const error=overlay.querySelector('[data-hd-delete-error]');
    const confirm=overlay.querySelector('[data-hd-delete-confirm]');
    return {open:true,errorText:error?error.textContent:'',errorHidden:error?error.hidden:true,
      confirmDisabled:!!confirm.disabled,cards:document.querySelectorAll('.survey-card:not(.survey-card-skeleton)').length};
  })()`);
  check('400 показывается в окне и окно остаётся открытым', after400.open, JSON.stringify(after400));
  check('текст 400 — серверный', after400.errorText.includes('Укажите причину удаления'), after400.errorText);
  check('после 400 карточка на месте', after400.cards === 1, String(after400.cards));

  const deleteCall = await ru.evaluate(`(()=>{
    const calls=window.__hdCalls.filter(c=>c.method==='DELETE');
    return calls.length?calls[calls.length-1]:null;
  })()`);
  check('DELETE ушёл на /api/constructor/surveys/{id}',
    !!deleteCall && deleteCall.url.endsWith(`/api/constructor/surveys/${SURVEY_ID}`), deleteCall && deleteCall.url);
  check('Content-Type: application/json',
    !!deleteCall && /application\/json/i.test(deleteCall.headers['Content-Type'] || ''), deleteCall && deleteCall.headers['Content-Type']);
  let bodyOk = false;
  try {
    const parsed = JSON.parse(deleteCall.body);
    bodyOk = parsed && parsed.reason === 'тестовая причина удаления' && Object.keys(parsed).length === 1;
  } catch { /* тело не JSON */ }
  check('тело {"reason":"…"}', bodyOk, deleteCall && deleteCall.body);

  /* успех: тост, карточка исчезла, счётчики обновились */
  await ru.evaluate('window.__hdDeleteResponse=null');
  const beforeRetry = await setReason(ru, 'тестовая причина удаления');
  await ru.evaluate('document.querySelector("[data-hd-delete-confirm]").click()');
  await sleep(700);
  const retryDebug = await ru.evaluate(`(()=>({
    beforeRetry:${JSON.stringify(beforeRetry)},
    deletes:window.__hdCalls.filter(c=>c.method==='DELETE').length,
    errorText:(document.querySelector('[data-hd-delete-error]')||{}).textContent||'',
    confirmDisabled:!!(document.querySelector('[data-hd-delete-confirm]')||{}).disabled,
    busy:(document.querySelector('.hd-delete-modal')||{}).getAttribute?document.querySelector('.hd-delete-modal').getAttribute('aria-busy'):null
  }))()`);
  const afterOk = await ru.evaluate(`(()=>({
    dialog:!!document.querySelector('[data-hd-delete-dialog]'),
    toast:(document.getElementById('toast')||{}).textContent||'',
    toastShown:!!(document.getElementById('toast')||{classList:null}) && document.getElementById('toast').classList.contains('show'),
    cards:document.querySelectorAll('.survey-card:not(.survey-card-skeleton)').length,
    total:(document.getElementById('statTotal')||{}).textContent||'',
    summary:(document.getElementById('surveySummary')||{}).textContent||''
  }))()`);
  check('успех закрывает окно', !afterOk.dialog, JSON.stringify(retryDebug));
  check('тост «Опрос удалён и перенесён в «Удалённые»…»',
    afterOk.toast.includes('Опрос удалён и перенесён в «Удалённые»') && afterOk.toast.includes('Пациенты получат причину'), afterOk.toast);
  check('карточка исчезла из активных', afterOk.cards === 0, String(afterOk.cards));
  check('счётчики обновились', afterOk.total === '0', `${afterOk.total} / ${afterOk.summary}`);
  await ru.shot('dashboard-after-delete.png');

  /* тёмная тема */
  await ru.evaluate(`(function(){
    window.__hdSurveys=[{id:'${SURVEY_ID}',title:'Шкала тревоги',accessLevel:'closed',
      publishedVersionNumber:1,hasDraft:false,versionNumber:1,questions:10,sections:2,
      updatedAt:'2026-11-10T10:00:00Z',publicId:'HD-1'}];
    document.documentElement.setAttribute('data-hd-theme','dark');
    renderDashboard();
  })()`);
  await sleep(400);
  await openDialog(ru);
  const dark = await ru.evaluate(`(()=>{
    const panel=document.querySelector('[data-hd-delete-dialog] .preview-modal');
    const field=document.querySelector('[data-hd-delete-reason]');
    const style=getComputedStyle(panel);
    return {panel:style.backgroundColor,title:getComputedStyle(panel.querySelector('.hd-delete-title')).color,
      field:getComputedStyle(field).backgroundColor,fieldColor:getComputedStyle(field).color};
  })()`);
  check('тёмная тема: поверхность окна', /rgb\(34, 51, 42\)/.test(dark.panel), dark.panel);
  check('тёмная тема: поле ввода', /rgb\(27, 42, 34\)/.test(dark.field) && /rgb\(234, 242, 236\)/.test(dark.fieldColor), JSON.stringify(dark));
  await ru.shot('dialog-dark.png');

  /* 390 px: окно и textarea в экране */
  await cdp.send('Emulation.setDeviceMetricsOverride', {
    width: 390, height: 844, deviceScaleFactor: 1, mobile: true,
  }, ru.sessionId);
  await sleep(400);
  const mobile = await ru.evaluate(`(()=>{
    const overlay=document.querySelector('[data-hd-delete-dialog]');
    const panel=overlay.querySelector('.preview-modal');
    const field=overlay.querySelector('[data-hd-delete-reason]');
    const actions=overlay.querySelector('.hd-delete-actions');
    const box=panel.getBoundingClientRect(), fieldBox=field.getBoundingClientRect(), actionsBox=actions.getBoundingClientRect();
    return {
      panel:{left:box.left,right:box.right,width:box.width,top:box.top,bottom:box.bottom},
      field:{left:fieldBox.left,right:fieldBox.right,width:fieldBox.width},
      actions:{right:actionsBox.right},
      viewport:{w:innerWidth,h:innerHeight},
      scrollWidth:document.documentElement.scrollWidth,
      scrollHeight:document.documentElement.scrollHeight
    };
  })()`);
  check('390px: окно не выходит за экран',
    mobile.panel.left >= 0 && mobile.panel.right <= mobile.viewport.w && mobile.panel.width <= mobile.viewport.w,
    JSON.stringify(mobile.panel));
  check('390px: textarea внутри окна',
    mobile.field.right <= mobile.panel.right && mobile.field.left >= mobile.panel.left,
    JSON.stringify(mobile.field));
  check('390px: кнопки внутри окна', mobile.actions.right <= mobile.panel.right, JSON.stringify(mobile.actions));
  check('390px: нет горизонтального скролла', mobile.scrollWidth <= mobile.viewport.w, `${mobile.scrollWidth} > ${mobile.viewport.w}`);
  await ru.shot('dialog-390.png');

  check('нет исключений JS (RU-стенд)', ru.errors.length === 0, ru.errors.join(' | '));
  await cdp.send('Target.closeTarget', { targetId: ru.targetId });

  /* === стенд 2: английский интерфейс, тёмная тема === */
  const enSettings = { theme: 'dark', language: 'en' };
  const en = await stand(stubSource(enSettings), 1440, 900);
  const enState = await openDialog(en);
  await sleep(200);
  const enText = await en.evaluate(`(()=>{
    const overlay=document.querySelector('[data-hd-delete-dialog]');
    return {lang:document.documentElement.getAttribute('data-hd-lang'),
      heading:(overlay.querySelector('#hdDeleteSurveyTitle')||{}).textContent||'',
      lead:(overlay.querySelector('#hdDeleteSurveyLead')||{}).textContent||'',
      label:(overlay.querySelector('.hd-delete-label')||{}).textContent||'',
      placeholder:(overlay.querySelector('[data-hd-delete-reason]')||{}).placeholder||'',
      cancel:(overlay.querySelector('[data-hd-delete-cancel]')||{}).textContent||'',
      confirm:(overlay.querySelector('[data-hd-delete-confirm]')||{}).textContent||''
    };
  })()`);
  check('EN: язык интерфейса включён', enText.lang === 'en', enText.lang);
  check('EN: заголовок переведён', enText.heading.includes('shared library'), enState.heading);
  check('EN: предупреждение переведено', /Deleted/.test(enText.lead) && /patients receive/.test(enText.lead), enText.lead);
  check('EN: подпись поля переведена', enText.label.includes('Reason for deletion'), enText.label);
  check('EN: placeholder переведён', /For example/.test(enText.placeholder), enText.placeholder);
  check('EN: кнопки переведены', enText.cancel.trim() === 'Cancel' && enText.confirm.trim() === 'Delete survey', `${enText.cancel} / ${enText.confirm}`);
  await en.shot('dialog-en-dark.png');
  check('нет исключений JS (EN-стенд)', en.errors.length === 0, en.errors.join(' | '));
  await cdp.send('Target.closeTarget', { targetId: en.targetId });

  /* === стенд 2b: черновик — окно без причины (v263) === */
  const DRAFT_CARD = {
    id: DRAFT_ID, title: 'Черновик шкалы сна', accessLevel: 'closed',
    status: 'draft', hasDraft: true, publishedVersionNumber: null, versionNumber: 1,
    questions: 3, sections: 1, updatedAt: '2026-11-14T10:00:00Z', publicId: 'HD-7',
  };
  const draftStand = await stand(stubSource({ theme: 'light', language: 'ru' }, true, [DRAFT_CARD]), 1440, 900);
  const draftCards = await draftStand.evaluate('document.querySelectorAll(".survey-card:not(.survey-card-skeleton)").length');
  check('черновик: карточка серверного опроса на экране', draftCards === 1, String(draftCards));
  const draftState = await openDialog(draftStand);
  await draftStand.shot('dialog-draft-light.png');
  check('черновик: окно открывается без поля причины', draftState.open && !draftState.hasTextarea, JSON.stringify(draftState));
  check('черновик: заголовок «Удалить черновик?»', draftState.heading.trim() === 'Удалить черновик?', draftState.heading);
  check('черновик: в предупреждении сказано, что он не опубликован',
    /не опубликован/.test(draftState.lead), draftState.lead);
  check('черновик: в окне название', draftState.name.includes('Черновик шкалы сна'), draftState.name);
  check('черновик: кнопка «Удалить черновик» доступна сразу',
    draftState.confirmText.trim() === 'Удалить черновик' && draftState.confirmDisabled === false,
    `${draftState.confirmText} / disabled=${draftState.confirmDisabled}`);
  check('черновик: фокус на кнопке подтверждения', draftState.focused === false && draftState.confirmFocused === true,
    JSON.stringify(draftState));

  await draftStand.evaluate('document.querySelector("[data-hd-delete-confirm]").click()');
  await sleep(700);
  const draftAfter = await draftStand.evaluate(`(()=>({
    dialog:!!document.querySelector('[data-hd-delete-dialog]'),
    toast:(document.getElementById('toast')||{}).textContent||'',
    cards:document.querySelectorAll('.survey-card:not(.survey-card-skeleton)').length,
    deletes:window.__hdCalls.filter(c=>c.method==='DELETE').map(c=>({url:c.url,body:c.body}))
  }))()`);
  const draftDelete = draftAfter.deletes[draftAfter.deletes.length - 1] || null;
  let draftBody = null;
  try { draftBody = JSON.parse(draftDelete.body); } catch { /* не JSON */ }
  check('черновик: DELETE ушёл на /api/constructor/surveys/{id}',
    !!draftDelete && draftDelete.url.endsWith(`/api/constructor/surveys/${DRAFT_ID}`), draftDelete && draftDelete.url);
  check('черновик: в запросе служебная причина «Черновик удалён»',
    !!draftBody && draftBody.reason === 'Черновик удалён', draftDelete && draftDelete.body);
  check('черновик: окно закрылось', !draftAfter.dialog, JSON.stringify(draftAfter));
  check('черновик: тост «Черновик удалён из базы.»',
    draftAfter.toast.includes('Черновик удалён из базы'), draftAfter.toast);
  check('черновик: карточка исчезла', draftAfter.cards === 0, String(draftAfter.cards));
  await draftStand.shot('dashboard-after-draft-delete.png');

  /* Опубликованный опрос с открытым черновиком следующей версии: в списке у него
     status='draft' (listMine берёт черновик первым), но публикация есть — причина
     по-прежнему обязательна. */
  const mixed = await draftStand.evaluate(`(async()=>{
    window.__hdSurveys=[{
      id:${JSON.stringify(PUBLISHED_WITH_DRAFT_ID)},title:'Опубликован с черновиком',accessLevel:'closed',
      status:'draft',hasDraft:true,publishedVersionNumber:2,versionNumber:3,
      questions:4,sections:1,updatedAt:'2026-11-14T10:00:00Z',publicId:'HD-8'
    }];
    renderDashboard();
    await new Promise(r=>setTimeout(r,500));
    return document.querySelectorAll('.survey-card:not(.survey-card-skeleton)').length;
  })()`);
  check('опубликован + черновик: карточка на экране', mixed === 1, String(mixed));
  const mixedState = await openDialog(draftStand);
  check('опубликован + черновик: окно с причиной',
    mixedState.open && mixedState.hasTextarea && mixedState.heading.trim() === 'Удалить опрос из общей базы?',
    JSON.stringify(mixedState));
  check('опубликован + черновик: кнопка недоступна без причины', mixedState.confirmDisabled === true, String(mixedState.confirmDisabled));
  await draftStand.evaluate('document.querySelector("[data-hd-delete-cancel]").click()');
  await sleep(200);
  await cdp.send('Target.closeTarget', { targetId: draftStand.targetId });

  /* === стенд 2c: черновик, английский интерфейс === */
  const draftEn = await stand(stubSource({ theme: 'dark', language: 'en' }, true, [DRAFT_CARD]), 1440, 900);
  const draftEnState = await openDialog(draftEn);
  const draftEnText = await draftEn.evaluate(`(()=>{
    const overlay=document.querySelector('[data-hd-delete-dialog]');
    return {lang:document.documentElement.getAttribute('data-hd-lang'),
      heading:(overlay.querySelector('#hdDeleteSurveyTitle')||{}).textContent||'',
      confirm:(overlay.querySelector('[data-hd-delete-confirm]')||{}).textContent||''};
  })()`);
  check('EN черновик: язык включён', draftEnText.lang === 'en', draftEnText.lang);
  check('EN черновик: заголовок переведён', /Delete the draft/i.test(draftEnText.heading), draftEnText.heading);
  check('EN черновик: кнопка переведена', /Delete draft/i.test(draftEnText.confirm), draftEnText.confirm);
  check('EN черновик: нет исключений JS', draftEn.errors.length === 0, draftEn.errors.join(' | '));
  await draftEn.shot('dialog-draft-en-dark.png');
  await cdp.send('Target.closeTarget', { targetId: draftEn.targetId });

  /* === стенд 3: демо-режим — локальный опрос, без причины === */
  const demo = await stand(stubSource({ theme: 'light', language: 'ru' }, false), 1440, 900);
  const demoCards = await demo.evaluate('document.querySelectorAll(".survey-card:not(.survey-card-skeleton)").length');
  check('демо: локальная карточка на экране', demoCards === 1, String(demoCards));
  const demoState = await openDialog(demo);
  check('демо: окно открывается без поля причины', demoState.open && !demoState.hasTextarea, JSON.stringify(demoState));
  check('демо: заголовок «Удалить опрос?»', demoState.heading.trim() === 'Удалить опрос?', demoState.heading);
  check('демо: кнопка доступна сразу', demoState.confirmDisabled === false);
  await demo.evaluate('document.querySelector("[data-hd-delete-confirm]").click()');
  await sleep(400);
  const demoAfter = await demo.evaluate(`(()=>({
    dialog:!!document.querySelector('[data-hd-delete-dialog]'),
    cards:document.querySelectorAll('.survey-card:not(.survey-card-skeleton)').length,
    toast:(document.getElementById('toast')||{}).textContent||'',
    stored:JSON.parse(localStorage.getItem('healthdiary_surveys_v3')||'[]').length,
    deletes:window.__hdCalls.filter(c=>c.method==='DELETE').length
  }))()`);
  check('демо: карточка удалена', !demoAfter.dialog && demoAfter.cards === 0 && demoAfter.stored === 0, JSON.stringify(demoAfter));
  check('демо: тост «Опрос удалён»', demoAfter.toast.includes('Опрос удалён'), demoAfter.toast);
  check('демо: запрос на сервер не уходил', demoAfter.deletes === 0, String(demoAfter.deletes));
  check('демо: нет исключений JS', demo.errors.length === 0, demo.errors.join(' | '));
  await cdp.send('Target.closeTarget', { targetId: demo.targetId });

  /* === итог === */
  const failed = results.filter((item) => !item.ok);
  console.log('─'.repeat(78));
  console.log(`Удаление опроса: окно с причиной — ${results.length - failed.length} из ${results.length} проверок`);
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
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
