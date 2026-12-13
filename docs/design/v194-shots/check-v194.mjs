/*
 * Headless-проверка v194: профиль врача, заметки и следующий приём живут
 * в PostgreSQL, localStorage — кэш и офлайн-очередь.
 *
 * Проверяется: миграция localStorage → сервер, сохранение профиля (текст и
 * фото) через PUT и после reload, подпись «Сохранено на сервере», загрузка
 * заметок с сервера, добавление/удаление/undo, следующий приём, офлайн-
 * фолбэк (CDP Network offline): запись остаётся на устройстве с пометкой
 * «ждёт отправки», после возврата сети уходит на сервер. Фокус: диалог
 * забирает фокус в textarea, Esc закрывает его и возвращает фокус на
 * «Добавить заметку».
 *
 * Запуск: node check-v194.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 * Демо-данные: тест создаёт профиль/заметки/приём демо-врача и НЕ удаляет
 * их сам — очистка выполняется SQL после прогона (см. report.txt).
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9344;
const BASE = 'http://127.0.0.1:8765';
const API = 'http://127.0.0.1:8080';

fs.mkdirSync(OUT, { recursive: true });
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-v194-chrome');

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
      // страница могла перезагружаться — просто повторяем
    }
    await sleep(150);
  }
  throw new Error('таймаут ожидания: ' + label);
}

async function navigate(url) {
  await rpc('Page.navigate', { url });
  await sleep(800);
}

async function shot(name) {
  await evaluate(`(()=>{const toast=document.getElementById('toast');if(toast)toast.classList.remove('show');
    if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();return true})()`);
  await sleep(120);
  const result = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name + '.png'), Buffer.from(result.data, 'base64'));
  log.push('screenshot: ' + name + '.png');
}

function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

async function pressKey(key, modifiers = 0) {
  const map = { Escape: 27, Tab: 9 };
  const code = key;
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyDown', key, code, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await rpc('Input.dispatchKeyEvent', {
    type: 'keyUp', key, code, modifiers,
    windowsVirtualKeyCode: map[key] || 0, nativeVirtualKeyCode: map[key] || 0
  });
  await sleep(250);
}

async function setOffline(offline) {
  await rpc('Network.emulateNetworkConditions', {
    offline,
    latency: 0,
    downloadThroughput: offline ? 0 : -1,
    uploadThroughput: offline ? 0 : -1,
    connectionType: offline ? 'none' : 'wifi'
  });
  await sleep(200);
}

/* Запрос к живому API из страницы — тем же токеном сессии. */
async function api(pathname, method = 'GET', body) {
  const payload = body === undefined ? 'undefined' : JSON.stringify(JSON.stringify(body));
  return evaluate(`(async()=>{
    const session=JSON.parse(sessionStorage.getItem('healthdiary_server_session_v1')||'null');
    const response=await fetch('${API}${pathname}',{
      method:'${method}',
      headers:{'Authorization':'Bearer '+(session&&session.token||''),'Content-Type':'application/json'},
      body:${payload}
    });
    const text=await response.text();
    let json=null;
    try{json=text?JSON.parse(text):null}catch(e){}
    return {status:response.status,json};
  })()`);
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
  await sleep(500);
}

async function openPatient() {
  await evaluate(`(()=>{if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    let n=0;while(document.getElementById('hdPatientScreen')&&n<8){
      const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
    }return true})()`);
  await sleep(200);
  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await sleep(300);
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'строки пациентов');
  await evaluate('document.querySelector(".analytics-client-row").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-tab]")', 'вкладки пациента');
  await sleep(600);
}

async function openNotesTab() {
  await evaluate(`(()=>{const b=document.querySelector('[data-hd-patient-tab="notes"]');
    if(b){b.click();if(b.blur)b.blur();}return true})()`);
  await waitFor('!!document.querySelector("[data-hd-patient-notes]")', 'вкладка заметок');
  await sleep(400);
}

async function readNotesState() {
  return evaluate(`(()=>{
    const hint=document.querySelector('[data-hd-notes-hint]');
    return {
      hint:hint?hint.textContent:'',
      rows:document.querySelectorAll('[data-hd-note-id]').length,
      pending:document.querySelectorAll('.hd-note-pending').length,
      texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
      visitChip:(document.querySelector('[data-hd-patient-visit]')||{}).textContent||'',
      visitHidden:!!(document.querySelector('[data-hd-patient-visit]')||{}).hidden
    };
  })()`);
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  await ensureLogin();
  await evaluate(`(()=>{
    localStorage.removeItem('healthdiary_doctor_notes_v1');
    localStorage.removeItem('healthdiary_doctor_visits_v1');
    localStorage.removeItem('healthdiary_doctor_notes_queue_v1');
    localStorage.removeItem('healthdiary_doctor_visits_queue_v1');
    localStorage.removeItem('healthdiary_doctor_notes_owner_v1');
    localStorage.removeItem('healthdiary_doctor_profile_queue_v1');
    return true;
  })()`);

  // ── 1. Миграция localStorage → сервер ───────────────────────────
  await evaluate(`(()=>{
    localStorage.setItem(PROFILE_KEY,JSON.stringify({
      firstName:'Мигрант',lastName:'Кэшев',profession:'Терапевт',position:'Врач',
      workplace:'Клиника v193',city:'Москва',email:'doctor@example.org',
      phone:'+7 900 000-00-00',bio:'Профиль из localStorage',
      photo:'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=='
    }));
    return true;
  })()`);
  await evaluate(`hdCabinetGo('profile')`);
  await waitFor(`document.getElementById('hdDoctorSaveNote').getAttribute('data-hd-profile-sync')==='server'`, 'миграция профиля на сервер');
  const migrated = await evaluate(`({
    status:document.getElementById('hdDoctorSaveNote').textContent,
    firstName:document.getElementById('hdDoctorFirstName').value,
    photo:!!(document.getElementById('hdDoctorPhoto')||{}).querySelector
      &&!!document.querySelector('#hdDoctorPhoto img')
  })`);
  const apiMigrated = await api('/api/clinician/profile');
  check('миграция: профиль из localStorage ушёл на сервер', (
    apiMigrated.status === 200 && apiMigrated.json.firstName === 'Мигрант'
    && /^data:image\/png;base64,/.test(apiMigrated.json.photo || '')
    && migrated.status === 'Сохранено на сервере'
  ), { api: apiMigrated.json, ui: migrated });

  // ── 2. Сохранение профиля через форму ───────────────────────────
  await evaluate(`(()=>{
    const set=(id,v)=>{const el=document.getElementById(id);if(el)el.value=v};
    set('hdDoctorFirstName','Ирина');set('hdDoctorLastName','Проверова');
    set('hdDoctorSpeciality','Терапевт');set('hdDoctorPosition','Врач кабинета');
    set('hdDoctorClinic','Клиника v194');set('hdDoctorCity','Москва');
    set('hdDoctorEmail','irina@clinic.ru');set('hdDoctorPhone','+7 900 555-44-33');
    set('hdDoctorBio','Проверка сохранения профиля на сервере');
    return true;
  })()`);
  await evaluate(`document.querySelector('button[onclick="hdDoctorProfileSave()"]').click()`);
  await waitFor(`document.getElementById('hdDoctorSaveNote').textContent.indexOf('Сохранено на сервере')>=0`, 'сохранение профиля');
  const apiSaved = await api('/api/clinician/profile');
  check('PUT профиля: сервер отдаёт новые поля и сохранил фото', (
    apiSaved.status === 200 && apiSaved.json.firstName === 'Ирина'
    && apiSaved.json.clinic === undefined && apiSaved.json.workplace === 'Клиника v194'
    && apiSaved.json.photo === apiMigrated.json.photo
    && apiSaved.json.updatedAt > apiMigrated.json.updatedAt
  ), apiSaved.json);
  const captions = await evaluate(`[...document.querySelectorAll('#hdProfilePanelProfile .hd-cab-panel-note')].map(el=>el.textContent)`);
  check('в профиле нет подписи «Сохраняется в этом браузере»',
    captions.length > 0 && !captions.some(text => /браузере/.test(text)), captions);
  await shot('01-profile-server-1440');
  await evaluate(`document.querySelector('.hd-cab-form-actions').scrollIntoView({block:'center'})`);
  await sleep(250);
  await shot('01b-profile-save-status-1440');

  // ── 3. Профиль после reload ─────────────────────────────────────
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload');
  await evaluate(`hdCabinetGo('profile')`);
  await waitFor(`document.getElementById('hdDoctorSaveNote').getAttribute('data-hd-profile-sync')==='server'`, 'статус после reload');
  const afterReload = await evaluate(`({
    firstName:document.getElementById('hdDoctorFirstName').value,
    clinic:document.getElementById('hdDoctorClinic').value,
    status:document.getElementById('hdDoctorSaveNote').textContent,
    photo:!!document.querySelector('#hdDoctorPhoto img')
  })`);
  check('профиль после reload приходит с сервера (не из формы)',
    afterReload.firstName === 'Ирина' && afterReload.clinic === 'Клиника v194'
    && afterReload.status === 'Сохранено на сервере' && afterReload.photo === true, afterReload);

  // ── 4. Заметки: загрузка, добавление, сервер ────────────────────
  await openPatient();
  await openNotesTab();
  await waitFor(`document.querySelector('[data-hd-notes-hint]').textContent.indexOf('сервер')>=0`, 'подпись заметок');
  const notesInitial = await readNotesState();
  check('заметки: подпись «на сервере», список пуст', (
    /Заметки сохраняются на сервере/.test(notesInitial.hint) && notesInitial.rows === 0
  ), notesInitial);

  await evaluate(`(()=>{const b=document.querySelector('[data-hd-note-add]');
    if(b){b.focus();b.click();}return true})()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки');
  const focusDialog = await evaluate(`document.activeElement&&document.activeElement.id`);
  check('диалог заметки: фокус в textarea', focusDialog === 'hdNoteText', focusDialog);

  /* Esc закрывает диалог и возвращает фокус на кнопку, которая его открыла. */
  await pressKey('Escape');
  await waitFor('!document.querySelector("#hdNoteText")', 'Esc закрыл диалог');
  const focusBack = await evaluate(`!!document.activeElement&&document.activeElement.hasAttribute('data-hd-note-add')`);
  check('Esc: диалог закрыт, фокус вернулся на «Добавить заметку»', focusBack === true, focusBack);

  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог заметки снова');
  await evaluate(`(()=>{
    document.getElementById('hdNoteText').value='Проверка v194: заметка сохранена на сервере';
    document.querySelector('[data-hd-note-save]').click();
    return true;
  })()`);
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===1`, 'заметка в списке');
  const noteUi = await evaluate(`({
    text:(document.querySelector('.hd-note-text')||{}).textContent||'',
    author:(document.querySelector('.hd-note-author')||{}).textContent||'',
    pending:document.querySelectorAll('.hd-note-pending').length,
    focus:!!document.activeElement&&document.activeElement.hasAttribute('data-hd-note-add'),
    dialog:!!document.querySelector('#hdNoteText')
  })`);
  const apiNotes = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/notes');
  check('заметка добавлена и лежит на сервере', (
    noteUi.text === 'Проверка v194: заметка сохранена на сервере'
    && noteUi.author === 'Вы' && noteUi.pending === 0 && noteUi.dialog === false
    && apiNotes.status === 200 && apiNotes.json.notes.length === 1
    && apiNotes.json.notes[0].text === 'Проверка v194: заметка сохранена на сервере'
  ), { ui: noteUi, api: apiNotes.json });
  await shot('02-notes-server-1440');

  // ── 5. Заметка после reload ─────────────────────────────────────
  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'пациенты после reload заметок');
  await openPatient();
  await openNotesTab();
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===1`, 'заметка после reload');
  const notesReload = await readNotesState();
  check('заметка после reload приходит с сервера',
    notesReload.rows === 1 && /Заметки сохраняются на сервере/.test(notesReload.hint), notesReload);

  // ── 6. Удаление и undo ──────────────────────────────────────────
  await evaluate(`document.querySelector('[data-hd-note-delete]').click()`);
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===0`, 'заметка удалена');
  await waitFor(`!!document.querySelector('[data-hd-note-undo]')`, 'кнопка «Вернуть»');
  const afterDelete = await evaluate(`({
    undo:(document.querySelector('.hd-note-undo')||{}).textContent||'',
    focus:!!document.activeElement&&document.activeElement.hasAttribute('data-hd-note-undo')
  })`);
  const apiAfterDelete = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/notes');
  check('удаление: заметки нет ни в списке, ни на сервере; undo на месте', (
    afterDelete.undo.indexOf('Заметка удалена') >= 0 && afterDelete.focus === true
    && apiAfterDelete.json.notes.length === 0
  ), { ui: afterDelete, api: apiAfterDelete.json });

  await evaluate(`document.querySelector('[data-hd-note-undo]').click()`);
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===1`, 'заметка восстановлена');
  const apiRestored = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/notes');
  const restoredText = await evaluate(`(document.querySelector('.hd-note-text')||{}).textContent||''`);
  check('undo: заметка вернулась и снова на сервере', (
    apiRestored.json.notes.length === 1
    && apiRestored.json.notes[0].text === restoredText
    && restoredText === 'Проверка v194: заметка сохранена на сервере'
  ), { api: apiRestored.json, text: restoredText });

  // ── 7. Следующий приём ──────────────────────────────────────────
  await evaluate(`document.querySelector('[data-hd-patient-visit-card] [data-hd-visit-open]').click()`);
  await waitFor('!!document.querySelector("#hdVisitDate")', 'диалог приёма');
  await evaluate(`(()=>{
    document.getElementById('hdVisitDate').value='2026-11-05';
    document.querySelector('[data-hd-visit-save]').click();
    return true;
  })()`);
  await waitFor(`!document.querySelector('#hdVisitDate')`, 'диалог приёма закрыт');
  await waitFor(`!document.querySelector('[data-hd-patient-visit]').hidden`, 'чип приёма в шапке');
  const visit = await evaluate(`({
    chip:(document.querySelector('[data-hd-patient-visit]')||{}).textContent||'',
    card:(document.querySelector('[data-hd-patient-visit-card]')||{}).textContent||''
  })`);
  const apiVisit = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/notes');
  check('следующий приём: чип, карточка и сервер', (
    /Приём/.test(visit.chip) && /на сервере/.test(visit.card) && apiVisit.json.nextVisitDate === '2026-11-05'
  ), { ui: visit, api: apiVisit.json });
  await shot('03-notes-visit-1440');

  // ── 8. Офлайн: запись остаётся на устройстве ────────────────────
  await setOffline(true);
  await evaluate(`document.querySelector('[data-hd-note-add]').click()`);
  await waitFor('!!document.querySelector("#hdNoteText")', 'диалог офлайн-заметки');
  await evaluate(`(()=>{
    document.getElementById('hdNoteText').value='Офлайн-заметка v194';
    document.querySelector('[data-hd-note-save]').click();
    return true;
  })()`);
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===2`, 'офлайн-заметка в списке');
  const offlineState = await evaluate(`(()=>{
    const queue=JSON.parse(localStorage.getItem('healthdiary_doctor_notes_queue_v1')||'{}');
    const patientId=__hdPatientState.patient.patientId;
    return {
      hint:(document.querySelector('[data-hd-notes-hint]')||{}).textContent||'',
      pending:document.querySelectorAll('.hd-note-pending').length,
      texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
      queued:(queue[patientId]&&queue[patientId].add||[]).length
    };
  })()`);
  check('офлайн: заметка в списке, пометка «ждёт отправки», очередь заполнена', (
    offlineState.pending === 1
    && offlineState.queued === 1
    && offlineState.texts.indexOf('Офлайн-заметка v194') >= 0
    && /не отправлены|Сервер недоступен/.test(offlineState.hint)
  ), offlineState);
  await shot('04-notes-offline-1440');

  // Офлайн-удаление: заметка убирается локально, удаление — в очередь.
  await evaluate(`(()=>{
    const row=[...document.querySelectorAll('[data-hd-note-id]')]
      .find(el=>(el.querySelector('.hd-note-text')||{}).textContent==='Проверка v194: заметка сохранена на сервере');
    if(row)row.querySelector('[data-hd-note-delete]').click();
    return !!row;
  })()`);
  await waitFor(`document.querySelectorAll('[data-hd-note-id]').length===1`, 'офлайн-удаление');
  const offlineDelete = await evaluate(`(()=>{
    const queue=JSON.parse(localStorage.getItem('healthdiary_doctor_notes_queue_v1')||'{}');
    const patientId=__hdPatientState.patient.patientId;
    return {
      pending:document.querySelectorAll('.hd-note-pending').length,
      removed:(queue[patientId]&&queue[patientId].remove||[]).length
    };
  })()`);
  check('офлайн-удаление: запись убрана локально, DELETE в очереди', (
    offlineDelete.pending === 1 && offlineDelete.removed === 1
  ), offlineDelete);

  // ── 9. Возврат сети: очередь уходит на сервер ───────────────────
  await setOffline(false);
  await evaluate(`hdDoctorSyncOnReconnect()`);
  await waitFor(`document.querySelectorAll('.hd-note-pending').length===0`, 'очередь отправлена');
  const onlineState = await evaluate(`(()=>{
    const queue=JSON.parse(localStorage.getItem('healthdiary_doctor_notes_queue_v1')||'{}');
    const patientId=__hdPatientState.patient.patientId;
    return {
      rows:document.querySelectorAll('[data-hd-note-id]').length,
      pending:document.querySelectorAll('.hd-note-pending').length,
      texts:[...document.querySelectorAll('.hd-note-text')].map(el=>el.textContent),
      hint:(document.querySelector('[data-hd-notes-hint]')||{}).textContent||'',
      queueLeft:JSON.stringify(queue[patientId]||{})
    };
  })()`);
  const apiAfterSync = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/notes');
  check('возврат сети: офлайн-заметка ушла, удаление применилось', (
    onlineState.pending === 0
    && onlineState.rows === 1
    && onlineState.texts[0] === 'Офлайн-заметка v194'
    && /Заметки сохраняются на сервере/.test(onlineState.hint)
    && apiAfterSync.json.notes.length === 1
    && apiAfterSync.json.notes[0].text === 'Офлайн-заметка v194'
    && apiAfterSync.json.notes[0].pending === undefined
  ), { ui: onlineState, api: apiAfterSync.json });
  await shot('05-notes-synced-1440');

  // ── 10. Демо-данные и ошибки консоли ────────────────────────────
  const health = await api('/api/clinician/patients/' + (await evaluate(`__hdPatientState.patient.patientId`)) + '/surveys');
  check('прохождения демо-пациента по-прежнему читаются', health.status === 200 && Array.isArray(health.json), health.status);
  /*
   * На analytics.html загружаются и builder-модули (порядок скриптов общий
   * для всех страниц), а их IIFE вызывает render() без canvas: в консоли
   * падает renderList из app-builder-core.js. Это известная ошибка v186 и
   * раньше, к v194 отношения не имеет — считается отдельно, прогон не валит.
   */
  const knownBuilderNoise = text => /app-builder-core\.js|builder-connection-routing\.js|builder-section-frame\.js|builder-interaction-polish\.js/.test(text)
    && /Cannot set properties of null|Cannot read properties of null/.test(text);
  const ignored = consoleErrors.filter(knownBuilderNoise);
  const errors = consoleErrors.filter(text => !knownBuilderNoise(text)
    && !/favicon|net::ERR_INTERNET_DISCONNECTED|Failed to fetch|ERR_NETWORK_CHANGED/.test(text));
  check('в консоли нет ошибок JS от v194', errors.length === 0, errors.slice(0, 5));
  log.push('INFO известных ошибок builder-модулей на analytics.html: ' + ignored.length + ' (не v194)');

  log.push('');
  log.push('Итог: ' + log.filter(line => line.startsWith('OK')).length + ' OK, '
    + log.filter(line => line.startsWith('FAIL')).length + ' FAIL');
} catch (error) {
  check('прогон без исключений', false, String(error && error.message || error));
  log.push('EXCEPTION: ' + (error && error.stack || error));
} finally {
  try { await setOffline(false); } catch { /* браузер уже мог закрыться */ }
  fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n', 'utf8');
  console.log(log.join('\n'));
  try { chrome.kill(); } catch { /* уже закрыт */ }
}
