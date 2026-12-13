/*
 * Headless-проверка v188: экран опроса в кабинете врача.
 * Запуск: node check-v188.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через встроенный WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9338;
const BASE = 'http://127.0.0.1:8765';

fs.mkdirSync(OUT, { recursive: true });
const profile = path.join(process.env.TEMP, 'hd-v188-chrome');

const chrome = spawn(CHROME, [
  '--headless=new',
  '--disable-gpu',
  '--no-first-run',
  '--no-default-browser-check',
  '--hide-scrollbars',
  '--remote-debugging-port=' + PORT,
  '--user-data-dir=' + profile,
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
    } catch (error) {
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
  const result = await rpc('Page.captureScreenshot', { format: 'png', fromSurface: true });
  fs.writeFileSync(path.join(OUT, name + '.png'), Buffer.from(result.data, 'base64'));
  log.push('screenshot: ' + name + '.png');
}

async function metrics(width, height) {
  await rpc('Emulation.setDeviceMetricsOverride', {
    width, height, deviceScaleFactor: 1, mobile: width < 700
  });
  await sleep(300);
}

function check(name, ok, detail) {
  log.push((ok ? 'OK   ' : 'FAIL ') + name + (detail === undefined ? '' : ' :: ' + JSON.stringify(detail)));
  if (!ok) process.exitCode = 1;
}

async function openPatientAndSurvey() {
  await evaluate('document.querySelector(".analytics-client-row").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-surveys] .hd-patient-survey")', 'карточка пациента');
  await evaluate('document.querySelector("[data-hd-patient-surveys] .hd-patient-survey").click()');
  await waitFor('!!document.querySelector("[data-hd-survey-view]")', 'экран опроса');
}

async function waitDynamics() {
  await waitFor('document.querySelectorAll("[data-hd-question]").length === 3', 'динамика по вопросам', 30000);
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  // 0. Вход врачом.
  await navigate(BASE + '/login.html');
  await waitFor('typeof hdServerLogin === "function"', 'hdServerLogin');
  await evaluate(`(()=>{setAuth('analytics',AUTH_USERS.analytics);
    sessionStorage.setItem('healthdiary_login_role','analytics');return true})()`);
  await navigate(BASE + '/analytics.html');
  const login = await evaluate(`hdServerLogin('demo@healthdiary.ru','Demo12345')`);
  check('вход врачом', login && login.ok === true, login && { ok: login.ok });

  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'список пациентов');
  const patients = await evaluate(`[...document.querySelectorAll('.analytics-client-row')].map(row=>row.querySelector('.client-main b')?.textContent||'')`);
  check('список пациентов из API', patients.length > 0, patients);
  await shot('00-analytics-1440');

  // Счётчик запросов GET /instances/{id}: кэш не должен повторять их.
  await evaluate(`(()=>{
    window.__hdInstanceRequests=0;
    if(window.__hdFetchWrapped)return true;
    const original=window.fetch.bind(window);
    window.__hdFetchWrapped=true;
    window.__hdOriginalFetch=original;
    window.fetch=function(input,init){
      const url=typeof input==='string'?input:(input&&input.url)||'';
      if(url.indexOf('/api/clinician/instances/')>=0)window.__hdInstanceRequests++;
      return original(input,init);
    };
    return true;
  })()`);

  // 1. Пациент → опрос.
  await openPatientAndSurvey();
  await waitDynamics();
  await sleep(300);
  const initialRequests = await evaluate('window.__hdInstanceRequests');
  check('ответы прохождений загружены (9 запросов)', initialRequests === 9, initialRequests);

  const survey = await evaluate(`(()=>{
    const root=document.querySelector('[data-hd-survey-view]');
    const stats=[...root.querySelectorAll('.hd-survey-stats .hd-patient-stat')].map(e=>({
      label:e.querySelector('small')?.textContent,
      value:e.querySelector('b')?.textContent
    }));
    const start=root.querySelector('[data-hd-survey-start]');
    const note=root.querySelector('.hd-survey-note');
    const status=root.querySelector('.hd-survey-head .hd-patient-status');
    return {
      view:(__hdPatientState||{}).view,
      back:document.querySelector('[data-hd-patient-back]')?.textContent,
      title:root.querySelector('h3')?.textContent,
      meta:root.querySelector('.hd-survey-meta')?.textContent,
      status:status?.textContent,
      statusFont:status?getComputedStyle(status).fontSize:null,
      stats,
      buttons:[...root.querySelectorAll('.hd-survey-actions button')].map(b=>({text:b.textContent,disabled:b.disabled})),
      note:note?note.textContent:null,
      noteId:note?note.id:null,
      describedBy:start?start.getAttribute('aria-describedby'):null,
      stub:document.body.innerText.indexOf('ещё в разработке')>=0,
      oldDashboard:document.querySelectorAll('[data-hd-survey-dashboard]').length,
      hint:root.querySelector('.hd-patient-hint')?.textContent
    };
  })()`);
  check('экран опроса открыт, без заглушки и без кнопки старой динамики',
    survey.view === 'survey' && survey.stub === false && survey.oldDashboard === 0
    && /К пациенту/.test(survey.back || ''), survey);
  check('заголовок, источник и статус',
    survey.title === 'Демо: сон и самочувствие'
    && /^Назначен врачом · заполняет пациент$/.test(survey.meta || '')
    && survey.status === 'В процессе', survey);
  check('общая статистика: 4 карточки',
    survey.stats.length === 4
    && survey.stats[0].label === 'Прохождений' && survey.stats[0].value === '9'
    && survey.stats[1].label === 'Завершено' && survey.stats[1].value === '2'
    && survey.stats[2].label === 'Средняя заполненность' && survey.stats[2].value === '22%'
    && survey.stats[3].label === 'Последняя дата' && survey.stats[3].value === '01.11.2026', survey.stats);
  check('кнопки экрана и disabled «Провести опрос на приёме»',
    survey.buttons.length === 3
    && survey.buttons[0].text === 'Журнал прохождений' && survey.buttons[0].disabled === false
    && survey.buttons[1].text === 'Провести опрос на приёме' && survey.buttons[1].disabled === true
    && survey.buttons[2].text === 'Назначить опрос' && survey.buttons[2].disabled === false, survey.buttons);
  check('подпись вместо тоста у недоступной кнопки',
    /Опрос заполняет пациент/.test(survey.note || '')
    && survey.noteId && survey.describedBy === survey.noteId, { note: survey.note, id: survey.noteId, describedBy: survey.describedBy });
  check('статус в шапке — 11.5px, не 10px', survey.statusFont === '11.5px', survey.statusFont);

  const dynamics = await evaluate(`(()=>{
    const root=document.querySelector('[data-hd-survey-questions]');
    const kinds=[...root.querySelectorAll('.hd-question-type')].map(e=>e.textContent);
    const texts=[...root.querySelectorAll('.hd-question-head h4')].map(e=>e.textContent);
    const last=[...root.querySelectorAll('.hd-question-last')].map(e=>e.textContent.replace(/\\s+/g,' ').trim());
    const bars=[...root.querySelectorAll('.hd-qbar')].map(e=>({
      label:e.querySelector('.hd-qbar-label b')?.textContent,
      value:e.querySelector('.hd-qbar-label em')?.textContent
    }));
    const chart=root.querySelector('.hd-qchart');
    const axis=[...root.querySelectorAll('.hd-qchart-axis span')].filter(e=>e.textContent).map(e=>e.textContent);
    const axisFont=root.querySelector('.hd-qchart-axis span')?getComputedStyle(root.querySelector('.hd-qchart-axis span')).fontSize:null;
    const values=[...root.querySelectorAll('.hd-qvalues li')].map(e=>e.textContent.replace(/\\s+/g,' ').trim());
    return {
      count:root.querySelectorAll('.hd-question').length,
      kinds,texts,last,bars,
      dots:root.querySelectorAll('.hd-qchart-dot').length,
      line:!!root.querySelector('.hd-qchart-line'),
      axis,axisFont,
      values,
      hint:root.querySelector('.hd-patient-hint')?.textContent,
      rawJson:/[{}]\\s*"/.test(root.innerText)||root.innerText.indexOf('"options"')>=0
    };
  })()`);
  check('динамика: 3 вопроса с текстом и типом',
    dynamics.count === 3
    && dynamics.texts.join('|') === 'Как вы спали?|Оцените качество сна|Что вас беспокоило ночью?'
    && dynamics.kinds.join('|') === 'Выбор варианта|Шкала|Текст', dynamics);
  check('последние ответы по вопросам',
    /Плохо/.test(dynamics.last[0] || '') && /26\.10\.2026/.test(dynamics.last[0] || '')
    && /1/.test(dynamics.last[1] || '')
    && /Ит/.test(dynamics.last[2] || ''), dynamics.last);
  check('варианты: распределение полосами 1/50% и 1/50%',
    dynamics.bars.length === 2
    && dynamics.bars[0].label === 'Хорошо' && dynamics.bars[0].value === '1 · 50%'
    && dynamics.bars[1].label === 'Плохо' && dynamics.bars[1].value === '1 · 50%', dynamics.bars);
  check('шкала: график из двух точек, подписи дат 12px',
    dynamics.dots === 2 && dynamics.line === true
    && dynamics.axis.join('|') === '24.10|26.10'
    && dynamics.axisFont === '12px', { dots: dynamics.dots, axis: dynamics.axis, font: dynamics.axisFont });
  check('текст: последние значения с датами',
    dynamics.values.length === 2
    && /Ит/.test(dynamics.values[0]) && /Немного болела голова/.test(dynamics.values[1]), dynamics.values);
  check('нет сырого JSON в динамике', dynamics.rawJson === false, dynamics.rawJson);

  // 1b. Пустые состояния: вопрос без ответов и опрос без единого ответа.
  const emptyStates = await evaluate(`(()=>{
    const key=String(__hdPatientState.surveyTemplateId||'');
    const record=__hdPatientState.surveyDetails[key];
    const latestId=String((hdPatientSurveyGroup().latest||{}).id||'');
    const detail=record.byId[latestId];
    detail.questions.push({surveyInstanceQuestionId:'test-empty',text:'Тестовый вопрос без ответов',type:'text',options:[],answer:null,answeredAt:null});
    hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
    const blocks=[...document.querySelectorAll('.hd-question')];
    const noAnswer=blocks[blocks.length-1].querySelector('.hd-question-empty')?.textContent;
    detail.questions.pop();
    const saved=[];
    Object.keys(record.byId).forEach(id=>{
      (record.byId[id].questions||[]).forEach(question=>{
        saved.push({question,answer:question.answer,answeredAt:question.answeredAt});
        question.answer=null;question.answeredAt=null;
      });
    });
    hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
    const allEmpty={
      empties:document.querySelectorAll('.hd-question-empty').length,
      hint:document.querySelector('[data-hd-survey-questions] .hd-patient-hint')?.textContent||''
    };
    saved.forEach(entry=>{entry.question.answer=entry.answer;entry.question.answeredAt=entry.answeredAt});
    hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
    return {noAnswer,allEmpty,restoredBars:document.querySelectorAll('.hd-qbar').length};
  })()`);
  check('вопрос без ответов показывает «Нет ответов»',
    emptyStates.noAnswer === 'Нет ответов', emptyStates);
  check('все прохождения пустые: «Нет ответов» и пояснение',
    emptyStates.allEmpty.empties === 3
    && /нет ни одного ответа/.test(emptyStates.allEmpty.hint || ''), emptyStates.allEmpty);
  check('после проверки пустых состояний динамика восстановлена',
    emptyStates.restoredBars === 2, emptyStates.restoredBars);

  // 2. Журнал прохождений.
  await evaluate('document.querySelector("[data-hd-survey-journal]").click()');
  await waitFor('!!document.querySelector("[data-hd-journal]")', 'журнал');
  await sleep(250);
  const journal = await evaluate(`(()=>{
    const root=document.querySelector('[data-hd-journal]');
    const rows=[...root.querySelectorAll('.hd-journal-row')].map(row=>({
      date:row.querySelector('.hd-journal-date b')?.textContent,
      time:row.querySelector('.hd-journal-date small')?.textContent||'',
      status:row.querySelector('.hd-patient-status')?.textContent,
      answered:row.querySelector('.hd-journal-progress em')?.textContent,
      respondent:row.querySelector('.hd-journal-respondent')?.textContent
    }));
    return {
      view:(__hdPatientState||{}).view,
      back:document.querySelector('[data-hd-patient-back]')?.textContent,
      count:rows.length,
      first:rows[0],
      completed:rows.filter(r=>r.status==='Завершён').length,
      empty:null,
      overflowX:document.querySelector('[data-hd-patient-body]').scrollWidth>document.querySelector('[data-hd-patient-body]').clientWidth
    };
  })()`);
  check('журнал: все 9 прохождений, дата/статус/answered/respondent',
    journal.view === 'journal' && journal.count === 9 && journal.completed === 2
    && journal.first.date === '01.11.2026'
    && journal.first.status === 'В процессе'
    && journal.first.answered === '0 из 3'
    && journal.first.respondent === 'заполняет пациент', journal);
  check('«Назад» из журнала ведёт к опросу', /К опросу/.test(journal.back || ''), journal.back);
  check('журнал без горизонтального скролла', journal.overflowX === false, journal.overflowX);
  await shot('01-journal-1440');

  // 3. Ответы из журнала (завершённое прохождение 26.10).
  await evaluate(`(()=>{
    const row=[...document.querySelectorAll('.hd-journal-row')]
      .find(r=>r.querySelector('.hd-journal-date b')?.textContent==='26.10.2026');
    if(row)row.click();
    return !!row;
  })()`);
  await waitFor('!!document.querySelector("[data-hd-patient-answers]")', 'ответы из журнала');
  await sleep(300);
  const answers = await evaluate(`(()=>{
    const root=document.querySelector('[data-hd-patient-answers]');
    return {
      view:(__hdPatientState||{}).view,
      back:document.querySelector('[data-hd-patient-back]')?.textContent,
      questions:root.querySelectorAll('.preview-question').length,
      values:[...root.querySelectorAll('.preview-option')].map(e=>e.textContent.trim()),
      head:root.querySelector('.hd-patient-section-head h4')?.textContent
    };
  })()`);
  check('ответы из журнала: 3 вопроса и значения',
    answers.questions === 3
    && answers.values.join('|') === 'Плохо|1|Ит'
    && answers.head === 'Ответы 3 из 3', answers);
  check('«Назад» из ответов ведёт к журналу', /К журналу/.test(answers.back || ''), answers.back);
  await shot('02-answers-1440');

  // 3b. Назад → журнал → назад → опрос. Ответы берутся из кэша (0 запросов).
  const requestsBeforeAnswers = await evaluate('window.__hdInstanceRequests');
  await evaluate('document.querySelector("[data-hd-patient-back]").click()');
  await waitFor('!!document.querySelector("[data-hd-journal]")', 'назад в журнал');
  await evaluate('document.querySelector("[data-hd-patient-back]").click()');
  await waitFor('!!document.querySelector("[data-hd-survey-view]")', 'назад в опрос');
  const requestsAfterAnswers = await evaluate('window.__hdInstanceRequests');
  check('возвраты journal → survey не повторяют запросы ответов',
    requestsAfterAnswers === requestsBeforeAnswers, { before: requestsBeforeAnswers, after: requestsAfterAnswers });

  // 4. Доступность «Провести опрос на приёме» по respondentCode.
  const runAvailability = await evaluate(`(()=>{
    const before={canRun:hdPatientSurveyCanRun(hdPatientSurveyGroup())};
    const items=__hdPatientState.surveys.map(item=>Object.assign({},item));
    items.forEach(item=>{item.respondentCode='clinician'});
    __hdPatientState.surveys=items;
    hdPatientSetView('survey');
    const root=document.querySelector('[data-hd-survey-view]');
    const start=root.querySelector('[data-hd-survey-start]');
    const enabled={disabled:start.disabled,note:!!root.querySelector('.hd-survey-note')};
    __hdPatientState.surveys=items.map(item=>Object.assign({},item,{respondentCode:'patient'}));
    hdPatientSetView('survey');
    const root2=document.querySelector('[data-hd-survey-view]');
    const disabled={disabled:root2.querySelector('[data-hd-survey-start]').disabled,note:!!root2.querySelector('.hd-survey-note')};
    return {before,enabled,disabled};
  })()`);
  check('clinician-опрос: кнопка приёма доступна, patient-опрос: disabled + подпись',
    runAvailability.before.canRun === false
    && runAvailability.enabled.disabled === false && runAvailability.enabled.note === false
    && runAvailability.disabled.disabled === true && runAvailability.disabled.note === true, runAvailability);

  // 5. «Назначить опрос» с экрана опроса: модалка выше слоя, Esc закрывает только её.
  await evaluate('document.querySelector("[data-hd-survey-assign]").click()');
  await waitFor('!!document.querySelector(".modal-backdrop.open")', 'модалка назначения');
  const assign = await evaluate(`(()=>{
    const modal=document.querySelector('.modal-backdrop.open');
    return {
      open:!!modal,
      screen:!!document.getElementById('hdPatientScreen'),
      view:(__hdPatientState||{}).view,
      title:modal.querySelector('.preview-title')?.textContent,
      favorites:!!modal.querySelector('[data-hd-assign-favorites]')
    };
  })()`);
  check('«Назначить опрос» открывается поверх экрана опроса',
    assign.open === true && assign.screen === true && assign.view === 'survey' && assign.favorites === true, assign);
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(300);
  const afterAssignEsc = await evaluate(`({
    modal:document.querySelectorAll('.modal-backdrop.open').length,
    screen:!!document.getElementById('hdPatientScreen'),
    survey:!!document.querySelector('[data-hd-survey-view]'),
    view:(__hdPatientState||{}).view
  })`);
  check('Esc закрывает модалку, экран опроса остаётся',
    afterAssignEsc.modal === 0 && afterAssignEsc.survey === true && afterAssignEsc.view === 'survey', afterAssignEsc);

  // 6. Кэш: выход в обзор и повторное открытие опроса — 0 новых запросов.
  await evaluate('document.querySelector("[data-hd-patient-back]").click()');
  await waitFor('!!document.querySelector("[data-hd-patient-profile]")', 'обзор');
  const beforeReopen = await evaluate('window.__hdInstanceRequests');
  await evaluate('document.querySelector("[data-hd-patient-surveys] .hd-patient-survey").click()');
  await waitFor('!!document.querySelector("[data-hd-survey-view]")', 'опрос повторно');
  await waitDynamics();
  await sleep(300);
  const afterReopen = await evaluate('window.__hdInstanceRequests');
  const cacheInfo = await evaluate(`(()=>{
    const key=String(__hdPatientState.surveyTemplateId||'');
    const record=__hdPatientState.surveyDetails[key];
    return {status:record.status,count:record.count,loaded:Object.keys(record.byId).length,failed:record.failed};
  })()`);
  check('повторное открытие опроса не перезапрашивает ответы',
    afterReopen === beforeReopen && cacheInfo.status === 'ready' && cacheInfo.loaded === 9, { before: beforeReopen, after: afterReopen, cacheInfo });

  // 7. Ошибка API: сообщение и «Повторить», затем повторный успех.
  await evaluate(`(()=>{
    window.__hdFetchBackup=window.fetch;
    window.fetch=function(input,init){
      const url=typeof input==='string'?input:(input&&input.url)||'';
      if(url.indexOf('/api/clinician/instances/')>=0)return Promise.reject(new TypeError('test network'));
      return window.__hdFetchBackup(input,init);
    };
    const key=String(__hdPatientState.surveyTemplateId||'');
    delete __hdPatientState.surveyDetails[key];
    hdPatientRenderSurvey(document.querySelector('[data-hd-patient-body]'));
    return true;
  })()`);
  await waitFor('!!document.querySelector("[data-hd-survey-questions] .hd-patient-error")', 'ошибка загрузки ответов');
  const errorState = await evaluate(`(()=>{
    const box=document.querySelector('[data-hd-survey-questions]');
    return {
      text:box.querySelector('.hd-patient-error')?.textContent,
      retry:!!box.querySelector('[data-hd-survey-retry]'),
      hint:box.querySelector('.hd-patient-hint')?.textContent||null
    };
  })()`);
  check('ошибка API: сообщение и «Повторить»',
    /Сервер недоступен/.test(errorState.text || '') && errorState.retry === true, errorState);
  await shot('03-error-retry-1440');
  const beforeRetry = await evaluate('window.__hdInstanceRequests');
  await evaluate(`(()=>{window.fetch=window.__hdFetchBackup;return true})()`);
  await evaluate('document.querySelector("[data-hd-survey-retry]").click()');
  await waitDynamics();
  await sleep(300);
  const afterRetry = await evaluate('window.__hdInstanceRequests');
  check('«Повторить» перезагружает динамику (9 запросов)',
    afterRetry - beforeRetry === 9, { before: beforeRetry, after: afterRetry });

  // 8. Адаптив 390 / 768 / 1440: экран опроса и журнал без горизонтального скролла.
  const closeAll = `(()=>{let n=0;while(document.getElementById('hdPatientScreen')&&n<5){
    const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
  }return !document.getElementById('hdPatientScreen')})()`;
  for (const size of [[390, 844], [768, 1000], [1440, 1100]]) {
    await metrics(size[0], size[1]);
    await evaluate(closeAll);
    await openPatientAndSurvey();
    await waitDynamics();
    await sleep(350);
    const responsive = await evaluate(`(()=>{
      const screen=document.getElementById('hdPatientScreen');
      const body=document.querySelector('[data-hd-patient-body]');
      const axis=document.querySelector('.hd-qchart-axis span');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        screenOverflowX:screen.scrollWidth>screen.clientWidth,
        bodyOverflowX:body.scrollWidth>body.clientWidth,
        statsCols:getComputedStyle(document.querySelector('.hd-survey-stats')).gridTemplateColumns,
        actionWidths:[...document.querySelectorAll('.hd-survey-actions button')].map(b=>Math.round(b.getBoundingClientRect().width)),
        axisFont:axis?getComputedStyle(axis).fontSize:null,
        questionWidth:Math.round(document.querySelector('.hd-question').getBoundingClientRect().width),
        bodyWidth:Math.round(body.getBoundingClientRect().width)
      };
    })()`);
    check('адаптив ' + size[0] + 'px: экран опроса без горизонтального скролла',
      responsive.docOverflowX === false && responsive.screenOverflowX === false
      && responsive.bodyOverflowX === false
      && responsive.questionWidth <= responsive.bodyWidth, responsive);
    check('адаптив ' + size[0] + 'px: подписи дат 12px',
      responsive.axisFont === '12px', responsive.axisFont);
    if (size[0] === 390) {
      check('390px: кнопки опроса на всю ширину',
        responsive.actionWidths.length === 3
        && Math.abs(responsive.actionWidths[0] - responsive.actionWidths[1]) <= 1
        && Math.abs(responsive.actionWidths[1] - responsive.actionWidths[2]) <= 1, responsive.actionWidths);
    }
    await shot('04-survey-' + size[0]);
    if (size[0] === 1440) {
      await metrics(1440, 1700);
      await sleep(350);
      await shot('06-survey-1440-full');
    }
    if (size[0] === 390) {
      await metrics(390, 1500);
      await sleep(350);
      await shot('06-survey-390-full');
    }
    if (size[0] === 390) {
      await evaluate('document.querySelector("[data-hd-survey-journal]").click()');
      await waitFor('!!document.querySelector("[data-hd-journal]")', 'журнал 390');
      await sleep(250);
      const mobileJournal = await evaluate(`(()=>{
        const screen=document.getElementById('hdPatientScreen');
        const body=document.querySelector('[data-hd-patient-body]');
        const row=document.querySelector('.hd-journal-row');
        return {
          docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
          screenOverflowX:screen.scrollWidth>screen.clientWidth,
          bodyOverflowX:body.scrollWidth>body.clientWidth,
          rowWidth:Math.round(row.getBoundingClientRect().width),
          bodyWidth:Math.round(body.getBoundingClientRect().width),
          cols:getComputedStyle(row).gridTemplateColumns
        };
      })()`);
      check('390px: журнал без горизонтального скролла',
        mobileJournal.docOverflowX === false && mobileJournal.screenOverflowX === false
        && mobileJournal.bodyOverflowX === false && mobileJournal.rowWidth <= mobileJournal.bodyWidth, mobileJournal);
      await shot('05-journal-390');
    }
    if (size[0] === 768) {
      await evaluate('document.querySelector("[data-hd-survey-journal]").click()');
      await waitFor('!!document.querySelector("[data-hd-journal]")', 'журнал 768');
      await sleep(250);
      const tabletJournal = await evaluate(`(()=>{
        const screen=document.getElementById('hdPatientScreen');
        const body=document.querySelector('[data-hd-patient-body]');
        const row=document.querySelector('.hd-journal-row');
        return {
          docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
          screenOverflowX:screen.scrollWidth>screen.clientWidth,
          bodyOverflowX:body.scrollWidth>body.clientWidth,
          rowWidth:Math.round(row.getBoundingClientRect().width),
          bodyWidth:Math.round(body.getBoundingClientRect().width),
          cols:getComputedStyle(row).gridTemplateColumns
        };
      })()`);
      check('768px: журнал без горизонтального скролла',
        tabletJournal.docOverflowX === false && tabletJournal.screenOverflowX === false
        && tabletJournal.bodyOverflowX === false && tabletJournal.rowWidth <= tabletJournal.bodyWidth, tabletJournal);
      await shot('05-journal-768');
    }
    await evaluate(closeAll);
    await waitFor('!document.getElementById("hdPatientScreen")', 'закрытие ' + size[0]);
  }

  // 9. Focus trap / Esc / возврат фокуса.
  await metrics(1440, 1000);
  await openPatientAndSurvey();
  await waitDynamics();
  const focusTest = await evaluate(`(()=>{
    const root=document.getElementById('hdPatientScreen');
    const items=hdPatientFocusables(root);
    items[items.length-1].focus();
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Tab',bubbles:true}));
    const wrapped=document.activeElement===items[0];
    document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));
    return {wrapped,view:(__hdPatientState||{}).view,overview:!!document.querySelector('[data-hd-patient-profile]')};
  })()`);
  check('Tab зациклен, Esc из опроса ведёт к пациенту', focusTest.wrapped === true
    && focusTest.view === 'overview' && focusTest.overview === true, focusTest);
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await waitFor('!document.getElementById("hdPatientScreen")', 'Esc закрыл карточку');
  const focusReturn = await evaluate(`({
    closed:!document.getElementById('hdPatientScreen'),
    row:document.activeElement&&document.activeElement.classList.contains('analytics-client-row')
  })`);
  check('Esc закрывает карточку, фокус возвращается на строку пациента',
    focusReturn.closed === true && focusReturn.row === true, focusReturn);

  const surveyErrors = consoleErrors.filter(text => /hdSurvey|hdPatient|hdClinician|hdQuestion/i.test(text));
  check('нет ошибок JS в коде экрана опроса', surveyErrors.length === 0, surveyErrors);
  log.push('консоль: всего ошибок ' + consoleErrors.length + ', по экрану опроса ' + surveyErrors.length);
  if (consoleErrors.length) log.push('фоновые: ' + JSON.stringify(consoleErrors.slice(0, 3)));
} catch (error) {
  log.push('ERROR ' + (error && error.stack || error));
  check('сценарий целиком', false, String(error && error.message || error));
} finally {
  try { await rpc('Browser.close'); } catch {}
  try { chrome.kill(); } catch {}
  fs.writeFileSync(path.join(OUT, 'report.txt'), log.join('\n') + '\n');
  console.log(log.join('\n'));
  process.exit(process.exitCode || 0);
}
