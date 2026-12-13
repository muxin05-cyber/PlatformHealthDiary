/*
 * Headless-проверка v189: зелёный кабинет, «Главная» ≠ «Пациенты»,
 * «Мои опросы» без профиля врача, статистика «Да / Нет».
 * Запуск: node check-v189.mjs <chrome.exe> <outDir>
 * Без зависимостей: Chrome DevTools Protocol через встроенный WebSocket Node 22+.
 * Живой backend 8080 и статика 8765 должны быть запущены.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

const CHROME = process.argv[2];
const OUT = process.argv[3] || path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const PORT = 9339;
const BASE = 'http://127.0.0.1:8765';

fs.mkdirSync(OUT, { recursive: true });
const profile = path.join(process.env.TEMP, 'hd-v189-chrome');

const chrome = spawn(CHROME, [
  '--headless=new',
  '--disable-gpu',
  '--no-first-run',
  '--no-default-browser-check',
  '--hide-scrollbars',
  '--force-device-scale-factor=1',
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
  await waitFor('document.querySelectorAll("[data-hd-question]").length === 3', 'динамика по вопросам', 30000);
  await sleep(300);
}

try {
  const version = await waitDebugger();
  log.push('Chrome ' + version.Browser);
  await connect();

  // 0. Вход врачом (демо-учётка, сервер 8080).
  await navigate(BASE + '/login.html');
  await waitFor('typeof hdServerLogin === "function"', 'hdServerLogin');
  await evaluate(`(()=>{setAuth('analytics',AUTH_USERS.analytics);
    sessionStorage.setItem('healthdiary_login_role','analytics');return true})()`);
  await navigate(BASE + '/analytics.html');
  const login = await evaluate(`hdServerLogin('demo@healthdiary.ru','Demo12345')`);
  check('вход врачом', login && login.ok === true, login && { ok: login.ok });

  await navigate(BASE + '/analytics.html');
  await waitFor('document.querySelectorAll(".analytics-client-row").length > 0', 'список пациентов');
  await sleep(400);

  // 1. Зелёный фон и карточки.
  const theme = await evaluate(`(()=>{
    const shell=getComputedStyle(document.getElementById('analyticsScreen'));
    const sidebar=getComputedStyle(document.querySelector('.hd-cab-sidebar'));
    const header=getComputedStyle(document.querySelector('.hd-cab-header'));
    const card=getComputedStyle(document.querySelector('.hd-cab-panel'));
    const stat=getComputedStyle(document.querySelector('.hd-cab-stat'));
    const h1=getComputedStyle(document.querySelector('.hd-cab-h1'));
    const panelH2=getComputedStyle(document.querySelector('.hd-cab-panel-head h2'));
    const statStrong=getComputedStyle(document.querySelector('.hd-cab-stat strong'));
    return {
      shellBg:shell.backgroundImage,
      shellColor:shell.backgroundColor,
      sidebarBg:sidebar.backgroundImage,
      headerBg:header.backgroundImage,
      cardBg:card.backgroundColor,
      cardBorder:card.borderTopColor,
      cardRadius:card.borderTopLeftRadius,
      statBg:stat.backgroundColor,
      h1Font:h1.fontFamily,
      h1Weight:h1.fontWeight,
      panelFont:panelH2.fontFamily,
      statFont:statStrong.fontFamily,
      softFont:getComputedStyle(document.body).fontFamily
    };
  })()`);
  check('фон кабинета — sage/green градиент, не кремовый',
    /linear-gradient/.test(theme.shellBg) && /rgb\(220, 235, 224\)/.test(theme.shellBg)
    && /linear-gradient/.test(theme.sidebarBg) && /linear-gradient/.test(theme.headerBg), {
      shell: theme.shellBg.slice(0, 180), sidebar: theme.sidebarBg.slice(0, 120)
    });
  check('карточки белые с тонкой sage-рамкой и радиусом',
    theme.cardBg === 'rgb(255, 255, 255)' && theme.statBg === 'rgb(255, 255, 255)'
    && theme.cardBorder === 'rgb(220, 231, 220)' && theme.cardRadius === '18px', theme);
  check('шрифты — переменные конструктора (display/soft)',
    /Trebuchet MS/.test(theme.h1Font) && theme.h1Weight === '600'
    && /Trebuchet MS/.test(theme.panelFont) && /Trebuchet MS/.test(theme.statFont)
    && /Trebuchet MS/.test(theme.softFont), {
      h1: theme.h1Font, panel: theme.panelFont, stat: theme.statFont
    });

  // 2. Главная ≠ Пациенты.
  const initial = await evaluate(`(()=>({
    homeHidden:document.getElementById('hdCabinetHome').hidden,
    patientsHidden:document.getElementById('hdCabinetPatients').hidden,
    title:document.getElementById('hdCabinetTitle').textContent,
    nav:document.querySelector('[data-hd-cab-nav="patients"]').classList.contains('active')
  }))()`);
  check('по умолчанию открыта рабочая таблица «Пациенты», не главная',
    initial.homeHidden === true && initial.patientsHidden === false
    && initial.title === 'Пациенты и прохождения' && initial.nav === true, initial);
  await shot('02-patients-1440');

  await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
  await waitFor('!document.getElementById("hdCabinetHome").hidden', 'главная');
  await sleep(250);
  const home = await evaluate(`(()=>{
    const home=document.getElementById('hdCabinetHome');
    const patients=document.getElementById('hdCabinetPatients');
    const rows=[...home.querySelectorAll('#hdHomeRecentList .hd-cab-home-row')].map(row=>({
      name:row.querySelector('.hd-cab-home-row-copy b')?.textContent,
      survey:row.querySelector('.hd-cab-home-row-copy small')?.textContent,
      status:row.querySelector('.hd-cab-pill')?.textContent
    }));
    const attention=[...home.querySelectorAll('#hdHomeAttentionList .hd-cab-home-row')].map(row=>({
      name:row.querySelector('.hd-cab-home-row-copy b')?.textContent,
      status:row.querySelector('.hd-cab-pill')?.textContent
    }));
    return {
      homeHidden:home.hidden,
      patientsHidden:patients.hidden,
      title:document.getElementById('hdCabinetTitle').textContent,
      navHome:document.querySelector('[data-hd-cab-nav="home"]').classList.contains('active'),
      hello:home.querySelector('.hd-cab-home-hello')?.textContent.replace(/\\s+/g,' ').trim(),
      status:home.querySelector('.hd-cab-home-status')?.textContent,
      actions:[...home.querySelectorAll('.hd-cab-home-action')].map(b=>b.textContent.trim()),
      counters:[...home.querySelectorAll('.hd-cab-stat strong')].map(b=>b.textContent),
      countersLabels:[...home.querySelectorAll('.hd-cab-stat small')].map(b=>b.textContent),
      rows,attention,
      patientsGreeting:!!patients.querySelector('.hd-cab-home-hello')
    };
  })()`);
  check('«Главная» показывает отдельную секцию, «Пациенты» скрыта',
    !home.homeHidden && home.patientsHidden && home.title === 'Главная' && home.navHome === true, home);
  check('приветствие врача и короткий статус',
    /^Здравствуйте, .+/.test(home.hello || '') && /В кабинете 1 пациент, 9 прохождений; завершено 2/.test(home.status || ''), {
      hello: home.hello, status: home.status
    });
  check('4 сводных счётчика — навигационная сводка',
    home.counters.join('|') === '1|9|2|1'
    && home.countersLabels.join('|') === 'Всего пациентов|Пройдено опросов|Завершено|Активные сейчас', {
      counters: home.counters, labels: home.countersLabels
    });
  check('быстрые действия: Найти пациента / Мои опросы / Настройки',
    home.actions.length === 3 && home.actions[0] === 'Найти пациента'
    && home.actions[1] === 'Мои опросы' && home.actions[2] === 'Настройки', home.actions);
  check('последние пациенты: 1 строка из API',
    home.rows.length === 1 && home.rows[0].name === 'Демо Пациент'
    && /сон и самочувствие/.test(home.rows[0].survey || '') && home.rows[0].status === 'В процессе', home.rows);
  check('«Требуют внимания» — незавершённое последнее прохождение',
    home.attention.length === 1 && home.attention[0].name === 'Демо Пациент'
    && home.attention[0].status === 'В процессе', home.attention);
  check('на «Пациентах» нет дубля приветствия',
    home.patientsGreeting === false, home.patientsGreeting);
  await shot('01-home-1440');

  // 2b. «Найти пациента» ведёт в таблицу и фокусирует поиск.
  await evaluate('document.querySelector(".hd-cab-home-action.is-primary").click()');
  await waitFor('document.activeElement && document.activeElement.id==="clientSearch"', 'фокус в поиске');
  const find = await evaluate(`(()=>({
    homeHidden:document.getElementById('hdCabinetHome').hidden,
    patientsHidden:document.getElementById('hdCabinetPatients').hidden,
    focused:document.activeElement.id,
    title:document.getElementById('hdCabinetTitle').textContent
  }))()`);
  check('«Найти пациента» открывает «Пациентов» и фокусирует поиск',
    find.homeHidden && !find.patientsHidden && find.focused === 'clientSearch'
    && find.title === 'Пациенты и прохождения', find);

  // 3. «Мои опросы» — только библиотека, без профиля врача.
  await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
  await waitFor('!document.getElementById("hdProfileScreen").hidden', 'экран библиотеки');
  await sleep(600);
  const library = await evaluate(`(()=>{
    const screen=document.getElementById('hdProfileScreen');
    const tabs=screen.querySelector('.hd-cab-tabs');
    const profile=document.getElementById('hdProfilePanelProfile');
    const settings=document.getElementById('hdProfilePanelSettings');
    const libPanel=document.getElementById('hdProfilePanelLibrary');
    const lib=document.getElementById('hdCabinetLibrary');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      kicker:document.getElementById('hdCabinetKicker').textContent,
      navLabel:document.querySelector('[data-hd-cab-nav="library"] span').textContent,
      className:screen.className,
      tabsDisplay:tabs?getComputedStyle(tabs).display:null,
      profileDisplay:getComputedStyle(profile).display,
      settingsDisplay:getComputedStyle(settings).display,
      libPanelDisplay:getComputedStyle(libPanel).display,
      libHidden:lib.hasAttribute('hidden'),
      libText:lib.innerText,
      listText:document.getElementById('hdCabinetLibraryList').innerText.slice(0,300),
      doctorVisible:!!document.querySelector('#hdProfilePanelProfile .hd-cab-profile-name')?.getClientRects().length,
      firstName:document.getElementById('hdDoctorFirstName')?.value||''
    };
  })()`);
  check('пункт сайдбара и заголовок — «Мои опросы»',
    library.navLabel === 'Мои опросы' && library.title === 'Мои опросы' && library.kicker === 'МОИ ОПРОСЫ', library);
  check('вкладки профиля/библиотеки/настроек скрыты, профиль врача не показан',
    library.tabsDisplay === 'none' && library.profileDisplay === 'none'
    && library.settingsDisplay === 'none' && library.doctorVisible === false, library);
  check('библиотека открыта и инициализирована',
    library.libHidden === false && library.libPanelDisplay !== 'none'
    && /Избранное и доступные опросы/.test(library.libText)
    && !/Загружаем избранное/.test(library.listText), {
      list: library.listText, panel: library.libPanelDisplay
    });
  check('документ врача не дублируется в «Моих опросах»',
    library.firstName === '' || library.doctorVisible === false, library.firstName);

  // 3b. Прежние функции библиотеки не сломаны: глобальный поиск и возврат.
  const searchOpened = await evaluate(`(()=>{
    const button=[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')]
      .find(b=>/Глобальный поиск/.test(b.textContent));
    if(button)button.click();
    return !!button;
  })()`);
  await waitFor('!document.getElementById("hdCabinetLibrarySearch").hidden', 'строка глобального поиска');
  await sleep(700);
  const searchState = await evaluate(`(()=>{
    const search=document.getElementById('hdCabinetLibrarySearch');
    const input=document.getElementById('hdCabinetLibraryQuery');
    return {
      opened:${searchOpened},
      searchVisible:!search.hidden,
      focused:document.activeElement===input,
      hint:document.getElementById('hdCabinetLibraryHint')?.textContent,
      rows:document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row').length,
      list:document.getElementById('hdCabinetLibraryList').innerText.slice(0,160)
    };
  })()`);
  check('«Глобальный поиск» открывает строку поиска и не теряет фокус',
    searchState.opened === true && searchState.searchVisible === true
    && searchState.focused === true
    && /Публичные опросы видны всем врачам/.test(searchState.hint || ''), searchState);
  await evaluate(`(()=>{
    const button=[...document.querySelectorAll('#hdCabinetLibrary .analytics-v24-library-tabs button')]
      .find(b=>/Избранное/.test(b.textContent));
    if(button)button.click();
    return true;
  })()`);
  await sleep(250);
  const backToFavorites = await evaluate(`({
    searchHidden:document.getElementById('hdCabinetLibrarySearch').hasAttribute('hidden'),
    active:[...document.querySelectorAll('#hdCabinetLibrary [data-hd-library-tab]')]
      .filter(b=>b.classList.contains('active')).map(b=>b.textContent.trim()),
    list:document.getElementById('hdCabinetLibraryList').innerText.slice(0,80)
  })`);
  check('возврат в «Избранное» работает',
    backToFavorites.searchHidden === true
    && backToFavorites.active[0] === '★ Избранное'
    && /избранном пока пусто/.test(backToFavorites.list || ''), backToFavorites);
  await shot('03-library-1440');

  // 4. «Настройки» — профиль врача доступен.
  await evaluate('document.querySelector(\'[data-hd-cab-nav="settings"]\').click()');
  await waitFor('!document.getElementById("hdProfilePanelSettings").hidden', 'настройки');
  await sleep(250);
  const settings = await evaluate(`(()=>{
    const screen=document.getElementById('hdProfileScreen');
    const tabs=screen.querySelector('.hd-cab-tabs');
    return {
      title:document.getElementById('hdCabinetTitle').textContent,
      className:screen.className,
      tabsDisplay:tabs?getComputedStyle(tabs).display:null,
      profileDisplay:getComputedStyle(document.getElementById('hdProfilePanelProfile')).display,
      settingsDisplay:getComputedStyle(document.getElementById('hdProfilePanelSettings')).display,
      headings:[...screen.querySelectorAll('.hd-cab-tabpanel:not([hidden]) .hd-cab-panel-head h2')].map(e=>e.textContent)
    };
  })()`);
  check('«Настройки» открывают профиль врача с вкладками',
    settings.title === 'Настройки кабинета' && !/hd-cab-library-only/.test(settings.className)
    && settings.tabsDisplay !== 'none' && settings.profileDisplay === 'none'
    && settings.settingsDisplay !== 'none'
    && settings.headings.indexOf('Оповещения кабинета') >= 0, settings);
  await shot('04-settings-1440');

  await evaluate('document.querySelector(".hd-cab-user").click()');
  await waitFor('!document.getElementById("hdProfilePanelProfile").hidden', 'профиль врача');
  await sleep(250);
  const profile = await evaluate(`(()=>({
    title:document.getElementById('hdCabinetTitle').textContent,
    tabsDisplay:getComputedStyle(document.querySelector('#hdProfileScreen .hd-cab-tabs')).display,
    profileDisplay:getComputedStyle(document.getElementById('hdProfilePanelProfile')).display,
    heading:document.querySelector('#hdProfilePanelProfile .hd-cab-panel-head h2')?.textContent,
    name:document.getElementById('hdDoctorNamePreview')?.textContent
  }))()`);
  check('профиль врача открывается из меню и остаётся в «Настройках»/вкладках',
    profile.title === 'Профиль врача' && profile.tabsDisplay !== 'none'
    && profile.profileDisplay !== 'none' && profile.heading === 'Данные врача', profile);

  // 5. «Да / Нет» — статистика.
  await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
  await openPatientAndSurvey();
  const yesno = await evaluate(`(()=>{
    const key=String(__hdPatientState.surveyTemplateId||'');
    const record=__hdPatientState.surveyDetails[key];
    const items=(hdPatientSurveyGroup().items||[]).slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
    const withAnswers=items.filter(item=>{
      const detail=record.byId[String(item.id||'')];
      return detail&&Array.isArray(detail.questions)&&detail.questions.length;
    });
    const target=withAnswers.slice(-3);
    const answers=['Да','Нет','Иногда'];
    const dates=['2026-10-24T19:47:50.829Z','2026-10-25T19:47:50.829Z','2026-10-26T19:47:50.829Z'];
    target.forEach((item,index)=>{
      const detail=record.byId[String(item.id||'')];
      detail.questions.push({
        surveyInstanceQuestionId:'test-eyesno-'+index,
        text:'Есть ли у вас температура?',
        type:'yesno',
        options:[],
        answer:answers[index],
        answeredAt:dates[index]
      });
    });
    const latestId=String((hdPatientSurveyGroup().latest||{}).id||'');
    record.byId[latestId].questions.push({
      surveyInstanceQuestionId:'test-choice-yesno',
      text:'Требуется ли наблюдение?',
      type:'choice',
      options:['Нет','Да'],
      answer:'Да',
      answeredAt:'2026-10-26T19:47:50.829Z'
    });
    record.byId[latestId].questions.push({
      surveyInstanceQuestionId:'test-empty-yesno',
      text:'Есть ли одышка?',
      type:'yes_no',
      options:[],
      answer:null,
      answeredAt:null
    });
    hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
    const blocks=[...document.querySelectorAll('.hd-question')];
    const block=blocks.find(item=>item.querySelector('h4')?.textContent==='Есть ли у вас температура?');
    const choiceBlock=blocks.find(item=>item.querySelector('h4')?.textContent==='Требуется ли наблюдение?');
    const emptyBlock=blocks.find(item=>item.querySelector('h4')?.textContent==='Есть ли одышка?');
    const side=block?[...block.querySelectorAll('.hd-qyn-side')].map(e=>({
      label:e.querySelector('small')?.textContent,
      percent:e.querySelector('b')?.textContent,
      count:e.querySelector('em')?.textContent
    })):[];
    return {
      kind:block?.getAttribute('data-hd-question-kind'),
      type:block?.querySelector('.hd-question-type')?.textContent,
      sides:side,
      stack:block?[...block.querySelectorAll('.hd-qyn-stack i')].map(e=>e.className+':'+e.style.width):[],
      legend:block?[...block.querySelectorAll('.hd-qyn-legend span')].map(e=>e.textContent.trim()):[],
      foot:block?.querySelector('.hd-qyn-foot')?.textContent,
      unknown:block?.querySelector('.hd-qyn-unknown')?.textContent,
      rawText:/Текст/.test(block?.querySelector('.hd-question-type')?.textContent||''),
      hasLast:!!block?.querySelector('.hd-question-last'),
      choiceKind:choiceBlock?.getAttribute('data-hd-question-kind'),
      choiceType:choiceBlock?.querySelector('.hd-question-type')?.textContent,
      choiceSides:choiceBlock?[...choiceBlock.querySelectorAll('.hd-qyn-side b')].map(e=>e.textContent):[],
      emptyKind:emptyBlock?.getAttribute('data-hd-question-kind'),
      emptyType:emptyBlock?.querySelector('.hd-question-type')?.textContent,
      emptyText:emptyBlock?.querySelector('.hd-question-empty')?.textContent,
      blocks:blocks.length
    };
  })()`);
  check('yesno — отдельный вид «Да / Нет», не «Текст»',
    yesno.kind === 'yesno' && yesno.type === 'Да / Нет' && yesno.rawText === false, yesno);
  check('большие проценты и количество ответов: Да 33 % / Нет 33 %',
    yesno.sides.length === 2
    && yesno.sides[0].label === 'Да' && yesno.sides[0].percent === '33%'
    && yesno.sides[0].count === '1 ответ'
    && yesno.sides[1].label === 'Нет' && yesno.sides[1].percent === '33%'
    && yesno.sides[1].count === '1 ответ', yesno.sides);
  check('stacked-полоса: Да + Другое + Нет',
    yesno.stack.length === 3
    && /is-yes:33%/.test(yesno.stack[0])
    && /is-other:34%/.test(yesno.stack[1])
    && /is-no:33%/.test(yesno.stack[2]), yesno.stack);
  check('подпись «3 ответа», дата последнего и неизвестное значение сохранено',
    yesno.foot === '3 ответа · последний ответ 26.10.2026'
    && /«Иногда» — 1/.test(yesno.unknown || '')
    && yesno.legend.indexOf('Другое — 1') >= 0, yesno);
  check('choice с вариантами Да/Нет распознан как «Да / Нет»',
    yesno.choiceKind === 'yesno' && yesno.choiceType === 'Да / Нет', {
      kind: yesno.choiceKind, type: yesno.choiceType, sides: yesno.choiceSides
    });
  check('yesno без ответов — «Нет ответов» и подпись типа',
    yesno.emptyKind === 'yesno' && yesno.emptyType === 'Да / Нет' && yesno.emptyText === 'Нет ответов', {
      kind: yesno.emptyKind, type: yesno.emptyType, text: yesno.emptyText
    });
  await evaluate(`(()=>{
    const block=[...document.querySelectorAll('.hd-question')]
      .find(item=>item.querySelector('h4')?.textContent==='Есть ли у вас температура?');
    if(block)block.scrollIntoView({block:'center'});
    return !!block;
  })()`);
  await sleep(350);
  await shot('05-survey-yesno-1440');
  await metrics(1440, 1500);
  await sleep(300);
  await shot('06-survey-yesno-1440-full');
  await metrics(1440, 1000);
  await sleep(200);

  // 6. Адаптив 390/768/1024/1440, без горизонтального скролла.
  const sizes = [[390, 844], [768, 1000], [1024, 900], [1440, 1000]];
  for (const size of sizes) {
    await metrics(size[0], size[1]);
    const closePatient = `(()=>{let n=0;while(document.getElementById('hdPatientScreen')&&n<5){
      const back=document.querySelector('[data-hd-patient-back]');if(!back)break;back.click();n++;
    }return !document.getElementById('hdPatientScreen')})()`;
    await evaluate(closePatient);
    await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
    await sleep(350);
    const homeM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        actions:[...document.querySelectorAll('.hd-cab-home-action')].map(b=>Math.round(b.getBoundingClientRect().width)),
        heroWidth:Math.round(document.querySelector('.hd-cab-home-hero').getBoundingClientRect().width),
        mainWidth:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width),
        gridCols:getComputedStyle(document.querySelector('.hd-cab-home-grid')).gridTemplateColumns
      };
    })()`);
    check('адаптив ' + size[0] + 'px: главная без горизонтального скролла',
      homeM.docOverflowX === false && homeM.shellOverflowX === false
      && homeM.heroWidth <= homeM.mainWidth, homeM);
    await shot('07-home-' + size[0]);

    await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
    await sleep(300);
    const patientsM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      const row=document.querySelector('.analytics-client-row');
      const table=document.getElementById('analyticsClientList');
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        rowWidth:row?Math.round(row.getBoundingClientRect().width):null,
        tableWidth:table?Math.round(table.getBoundingClientRect().width):null,
        toolbarWidth:Math.round(document.querySelector('.hd-cab-toolbar').getBoundingClientRect().width),
        mainWidth:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width)
      };
    })()`);
    check('адаптив ' + size[0] + 'px: пациенты без горизонтального скролла',
      patientsM.docOverflowX === false && patientsM.shellOverflowX === false
      && patientsM.rowWidth <= patientsM.tableWidth
      && patientsM.toolbarWidth <= patientsM.mainWidth, patientsM);
    await shot('08-patients-' + size[0]);

    await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
    await sleep(400);
    const libraryM = await evaluate(`(()=>{
      const screen=document.getElementById('analyticsScreen');
      const lib=document.getElementById('hdCabinetLibrary');
      const rows=[...document.querySelectorAll('.analytics-v24-library-row')];
      return {
        docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
        shellOverflowX:screen.scrollWidth>screen.clientWidth,
        libWidth:Math.round(lib.getBoundingClientRect().width),
        mainWidth:Math.round(document.querySelector('.hd-cab-main').getBoundingClientRect().width),
        tabsDisplay:getComputedStyle(document.querySelector('#hdProfileScreen .hd-cab-tabs')).display,
        rowWidths:rows.map(r=>Math.round(r.getBoundingClientRect().width))
      };
    })()`);
    check('адаптив ' + size[0] + 'px: «Мои опросы» без скролла и без вкладок',
      libraryM.docOverflowX === false && libraryM.shellOverflowX === false
      && libraryM.libWidth <= libraryM.mainWidth && libraryM.tabsDisplay === 'none', libraryM);
    await shot('09-library-' + size[0]);

    if (size[0] === 390 || size[0] === 1024) {
      await evaluate('document.querySelector(\'[data-hd-cab-nav="settings"]\').click()');
      await sleep(300);
      const settingsM = await evaluate(`(()=>{
        const screen=document.getElementById('analyticsScreen');
        const panel=document.querySelector('#hdProfilePanelSettings .hd-cab-panel');
        return {
          docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
          shellOverflowX:screen.scrollWidth>screen.clientWidth,
          panelWidth:Math.round(panel.getBoundingClientRect().width),
          panelHeight:Math.round(panel.getBoundingClientRect().height),
          toggles:document.querySelectorAll('#hdProfilePanelSettings .hd-cab-switch').length
        };
      })()`);
      check('адаптив ' + size[0] + 'px: настройки без горизонтального скролла',
        settingsM.docOverflowX === false && settingsM.shellOverflowX === false
        && settingsM.panelWidth > 0 && settingsM.toggles === 3, settingsM);
      await shot('10-settings-' + size[0]);
    }

    // Да/Нет на телефоне.
    if (size[0] === 390) {
      await evaluate('document.querySelector(\'[data-hd-cab-nav="patients"]\').click()');
      await sleep(250);
      await openPatientAndSurvey();
      await evaluate(`(()=>{
        const key=String(__hdPatientState.surveyTemplateId||'');
        const record=__hdPatientState.surveyDetails[key];
        const items=(hdPatientSurveyGroup().items||[]).slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
        const target=items.filter(item=>{
          const detail=record.byId[String(item.id||'')];
          return detail&&Array.isArray(detail.questions)&&detail.questions.length;
        }).slice(-3);
        ['Да','Нет','Иногда'].forEach((answer,index)=>{
          record.byId[String(target[index].id||'')].questions.push({
            surveyInstanceQuestionId:'test-eyesno-m-'+index,
            text:'Есть ли у вас температура?',
            type:'yesno',options:[],answer,
            answeredAt:['2026-10-24T19:47:50.829Z','2026-10-25T19:47:50.829Z','2026-10-26T19:47:50.829Z'][index]
          });
        });
        hdPatientRenderSurveyDynamics(document.querySelector('[data-hd-survey-dynamics]'),hdPatientSurveyGroup());
        const block=[...document.querySelectorAll('.hd-question')].find(item=>item.querySelector('h4')?.textContent==='Есть ли у вас температура?');
        block.scrollIntoView({block:'center'});
        return true;
      })()`);
      await sleep(350);
      const yesnoM = await evaluate(`(()=>{
        const screen=document.getElementById('hdPatientScreen');
        const block=[...document.querySelectorAll('.hd-question')].find(item=>item.querySelector('h4')?.textContent==='Есть ли у вас температура?');
        return {
          docOverflowX:document.documentElement.scrollWidth>document.documentElement.clientWidth,
          screenOverflowX:screen.scrollWidth>screen.clientWidth,
          blockWidth:Math.round(block.getBoundingClientRect().width),
          bodyWidth:Math.round(document.querySelector('[data-hd-patient-body]').getBoundingClientRect().width),
          sidesCols:getComputedStyle(block.querySelector('.hd-qyn-sides')).gridTemplateColumns
        };
      })()`);
      check('390px: статистика «Да / Нет» без горизонтального скролла',
        yesnoM.docOverflowX === false && yesnoM.screenOverflowX === false
        && yesnoM.blockWidth <= yesnoM.bodyWidth, yesnoM);
      await shot('11-survey-yesno-390');
      await evaluate(`(()=>{const back=document.querySelector('[data-hd-patient-back]');if(back)back.click();return true})()`);
      await sleep(300);
    }
  }

  // 7. Focus/Esc: модалка «Ввести код» закрывается Esc.
  await metrics(1440, 1000);
  await evaluate('document.querySelector(\'[data-hd-cab-nav="library"]\').click()');
  await sleep(400);
  await evaluate(`(()=>{
    const button=[...document.querySelectorAll('#hdCabinetLibrary button')]
      .find(b=>/Ввести код/.test(b.textContent));
    if(button){button.focus();button.click();}
    return !!button;
  })()`);
  await waitFor('!!document.querySelector(".modal-backdrop.open")', 'модалка кода доступа');
  const modal = await evaluate(`(()=>({
    open:!!document.querySelector('.modal-backdrop.open'),
    input:!!document.querySelector('[data-hd-redeem-input]'),
    title:document.querySelector('.modal-backdrop.open .preview-title')?.textContent
  }))()`);
  await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`);
  await sleep(300);
  const modalClosed = await evaluate(`({
    open:document.querySelectorAll('.modal-backdrop.open').length,
    library:!document.getElementById('hdCabinetLibrary').hasAttribute('hidden'),
    focusInside:document.activeElement&&document.activeElement.closest?!!document.activeElement.closest('#hdCabinetLibrary'):false
  })`);
  check('«Ввести код» открывается и закрывается Esc, библиотека и фокус остаются',
    modal.open === true && modal.input === true
    && modalClosed.open === 0 && modalClosed.library === true
    && modalClosed.focusInside === true, { modal, modalClosed });

  // 8. Без серверной сессии — честные пустые состояния.
  await evaluate(`(()=>{sessionStorage.removeItem('healthdiary_server_session_v1');return true})()`);
  await navigate(BASE + '/analytics.html');
  await waitFor('!!document.getElementById("hdHomeStatus")', 'главная без сервера');
  await evaluate('document.querySelector(\'[data-hd-cab-nav="home"]\').click()');
  await sleep(300);
  const noServer = await evaluate(`(()=>{
    const home=document.getElementById('hdCabinetHome');
    return {
      status:home.querySelector('.hd-cab-home-status')?.textContent,
      recent:home.querySelector('#hdHomeRecentList')?.innerText,
      attention:home.querySelector('#hdHomeAttentionList')?.innerText,
      rows:home.querySelectorAll('.hd-cab-home-row').length
    };
  })()`);
  check('без серверной сессии главная показывает честные пустые состояния',
    /Демонстрационный режим/.test(noServer.status || '')
    && noServer.rows === 0
    && /Нет данных с сервера/.test(noServer.recent || '')
    && /Нет данных с сервера/.test(noServer.attention || ''), noServer);

  const relevantErrors = consoleErrors.filter(text => /hdSurvey|hdPatient|hdClinician|hdQuestion|hdCabinet/i.test(text));
  check('нет ошибок JS в коде кабинета', relevantErrors.length === 0, relevantErrors);
  log.push('консоль: всего ошибок ' + consoleErrors.length + ', по кабинету ' + relevantErrors.length);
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
