/* Снимки кабинета аналитика для экрана «Инструкция» (analytics.html).
   Headless Chrome + CDP: подменяем серверные ответы /api/clinician/** на
   реалистичные демо-данные, входим «как приложение» (sessionStorage-сессия и
   роль analytics), снимаем нужные блоки экранов в WebP и считаем позиции
   маркеров «куда нажимать» в процентах от снимка.

   Запуск: node tools/analytics-guide-shots.mjs
   Результат: HealthDiary_Constructor/img/guide/analytics-*.webp + манифест
   (JSON в stdout) с размерами и координатами маркеров.

   Почему так: в проекте нет ни сборщика, ни Playwright/Puppeteer — только
   node и локальный Chrome, поэтому CDP-клиент написан на встроенном WebSocket.
   Сайт берём с локального статического сервера (127.0.0.1:8765), а API
   направляем на тот же origin (localStorage hd_api_base) — тогда Fetch
   перехватывает запросы без CORS-плясок и без запуска backend. */

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const guideDir = path.join(root, 'HealthDiary_Constructor', 'img', 'guide');
const CHROME = process.env.HD_CHROME || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const PORT = Number(process.env.HD_CDP_PORT || 9333);
const BASE = process.env.HD_SITE || 'http://127.0.0.1:8765';
const VIEWPORT = { width: 1440, height: 1600, dsf: 1.5 };

const day = (offset, hour = 10, minute = 20) => {
    const date = new Date();
    date.setDate(date.getDate() + offset);
    date.setHours(hour, minute, 0, 0);
    return date.toISOString();
};

/* ── демо-данные кабинета ────────────────────────────────────────────
   Форма ответов — ровно то, что читает код кабинета (hdClinicianPatientRow,
   hdCabinetRenderHome, hdHistoryRenderEvents, hdClinicianAddPatientRow). */
const patients = [
    {
        patientId: '11111111-1111-4111-8111-111111111111',
        displayName: 'Анна Соколова', email: 'a.sokolova@mail.ru',
        total: 28, completed: 25, lastSurveyTitle: 'Дневник головной боли',
        lastSurveyStatusCode: 'completed', lastActivityAt: day(-1, 9, 40), addedAt: day(-46, 12, 5)
    },
    {
        patientId: '22222222-2222-4222-8222-222222222222',
        displayName: 'Дмитрий Кузнецов', email: 'd.kuznetsov@yandex.ru',
        total: 12, completed: 9, lastSurveyTitle: 'Опросник тревоги GAD-7',
        lastSurveyStatusCode: 'partial', lastActivityAt: day(-2, 18, 15), addedAt: day(-31, 8, 30)
    },
    {
        patientId: '33333333-3333-4333-8333-333333333333',
        displayName: 'Мария Лебедева', email: 'm.lebedeva@gmail.com',
        total: 31, completed: 30, lastSurveyTitle: 'Дневник артериального давления',
        lastSurveyStatusCode: 'completed', lastActivityAt: day(0, 8, 5), addedAt: day(-60, 15, 45)
    },
    {
        patientId: '44444444-4444-4444-8444-444444444444',
        displayName: 'Илья Морозов', email: 'i.morozov@mail.ru',
        total: 8, completed: 5, lastSurveyTitle: 'Шкала депрессии PHQ-9',
        lastSurveyStatusCode: 'abandoned', lastActivityAt: day(-9, 21, 10), addedAt: day(-22, 10, 0)
    },
    {
        patientId: '55555555-5555-4555-8555-555555555555',
        displayName: 'Ольга Никитина', email: 'o.nikitina@yandex.ru',
        total: 4, completed: 3, lastSurveyTitle: 'Дневник сна',
        lastSurveyStatusCode: 'active', lastActivityAt: day(-5, 7, 50), addedAt: day(-12, 19, 20)
    }
];

const notMine = [
    {
        patientId: '66666666-6666-4666-8666-666666666666',
        displayName: 'Сергей Волков', email: 's.volkov@mail.ru',
        total: 3, completed: 2, lastSurveyTitle: 'Дневник сна',
        lastSurveyStatusCode: 'completed', lastActivityAt: day(-3, 11, 0), addedAt: null
    },
    {
        patientId: '77777777-7777-4777-8777-777777777777',
        displayName: 'Екатерина Орлова', email: 'e.orlova@gmail.com',
        total: 0, completed: 0, lastSurveyTitle: '',
        lastSurveyStatusCode: '', lastActivityAt: null, addedAt: null
    }
];

const removed = [
    {
        patientId: '88888888-8888-4888-8888-888888888888',
        displayName: 'Павел Захаров', email: 'p.zakharov@mail.ru',
        removedAt: day(-4, 16, 30)
    },
    {
        patientId: '99999999-9999-4999-8999-999999999999',
        displayName: 'Наталья Фомина', email: 'n.fomina@yandex.ru',
        removedAt: day(-11, 9, 15)
    }
];

const history = [
    { type: 'patient_added', at: day(-12, 19, 20), patient: { displayName: 'Ольга Никитина' }, details: {} },
    { type: 'survey_completed', at: day(-11, 8, 10), patient: { displayName: 'Мария Лебедева' }, details: { surveyTitle: 'Дневник артериального давления' } },
    { type: 'survey_completed', at: day(-10, 9, 5), patient: { displayName: 'Анна Соколова' }, details: { surveyTitle: 'Дневник головной боли' } },
    { type: 'note_added', at: day(-9, 17, 45), patient: { displayName: 'Дмитрий Кузнецов' }, details: { preview: 'Обсудили тревогу перед приёмом, следующий контроль через две недели' } },
    { type: 'survey_completed', at: day(-8, 8, 30), patient: { displayName: 'Мария Лебедева' }, details: { surveyTitle: 'Дневник артериального давления' } },
    { type: 'patient_removed', at: day(-4, 16, 30), patient: { displayName: 'Павел Захаров' }, details: {} },
    { type: 'survey_completed', at: day(-3, 8, 20), patient: { displayName: 'Анна Соколова' }, details: { surveyTitle: 'Дневник головной боли' } },
    { type: 'survey_completed', at: day(-3, 20, 5), patient: { displayName: 'Ольга Никитина' }, details: { surveyTitle: 'Дневник сна' } },
    { type: 'survey_removed', at: day(-2, 13, 40), patient: { displayName: 'Илья Морозов' }, details: { surveyTitle: 'Шкала депрессии PHQ-9' } },
    { type: 'survey_completed', at: day(-2, 18, 15), patient: { displayName: 'Дмитрий Кузнецов' }, details: { surveyTitle: 'Опросник тревоги GAD-7' } },
    { type: 'patient_restored', at: day(-1, 10, 0), patient: { displayName: 'Наталья Фомина' }, details: {} },
    { type: 'survey_completed', at: day(-1, 9, 40), patient: { displayName: 'Анна Соколова' }, details: { surveyTitle: 'Дневник головной боли' } },
    { type: 'survey_completed', at: day(0, 8, 5), patient: { displayName: 'Мария Лебедева' }, details: { surveyTitle: 'Дневник артериального давления' } }
];

const clinicianProfile = {
    firstName: 'Анна', lastName: 'Петрова', email: 'a.petrova@clinic.ru',
    speciality: 'врач-кардиолог', position: 'заведующая отделением',
    clinic: 'Городская клиника №1', city: 'Москва', phone: '+7 (495) 123-45-67'
};

const surveys = [
    { id: 's1', templateId: 's1', title: 'Дневник головной боли', respondentCode: 'patient', publishedVersionNumber: 3 },
    { id: 's2', templateId: 's2', title: 'Опросник тревоги GAD-7', respondentCode: 'patient', publishedVersionNumber: 2 },
    { id: 's3', templateId: 's3', title: 'Дневник артериального давления', respondentCode: 'patient', publishedVersionNumber: 5 }
];

function apiBody(url) {
    const pathname = new URL(url).pathname;
    if (pathname === '/api/clinician/patients') return patients;
    if (pathname === '/api/clinician/patients/all') return patients.concat(notMine);
    if (pathname === '/api/clinician/patients/removed') return removed;
    if (pathname === '/api/clinician/history') return history;
    if (pathname === '/api/clinician/profile') return clinicianProfile;
    if (pathname === '/api/clinician/surveys') return surveys;
    if (pathname === '/api/clinician/favorites') return surveys;
    if (/^\/api\/clinician\/patients\/[^/]+\/surveys$/.test(pathname)) return [];
    if (/^\/api\/clinician\/patients\/[^/]+$/.test(pathname)) {
        const id = decodeURIComponent(pathname.split('/').pop());
        const found = patients.concat(notMine).find(item => item.patientId === id);
        return found || {};
    }
    return [];
}

/* ── мини-клиент CDP ──────────────────────────────────────────────── */
class Cdp {
    constructor(ws) {
        this.ws = ws;
        this.id = 0;
        this.waiting = new Map();
        this.listeners = [];
        ws.onmessage = event => {
            const message = JSON.parse(event.data);
            if (message.id && this.waiting.has(message.id)) {
                const { resolve, reject } = this.waiting.get(message.id);
                this.waiting.delete(message.id);
                if (message.error) reject(new Error(message.error.message + ' (' + message.error.code + ')'));
                else resolve(message.result);
                return;
            }
            if (message.method) {
                this.listeners.forEach(listener => {
                    if (listener.method === message.method
                        && (!listener.sessionId || listener.sessionId === message.sessionId)) {
                        listener.resolve(message.params || {});
                    }
                });
            }
        };
    }
    send(method, params = {}, sessionId) {
        const id = ++this.id;
        const payload = { id, method, params };
        if (sessionId) payload.sessionId = sessionId;
        this.ws.send(JSON.stringify(payload));
        return new Promise((resolve, reject) => {
            this.waiting.set(id, { resolve, reject });
            setTimeout(() => {
                if (this.waiting.has(id)) {
                    this.waiting.delete(id);
                    reject(new Error('CDP timeout: ' + method));
                }
            }, 30000);
        });
    }
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function waitForHttp(url, attempts = 60) {
    for (let i = 0; i < attempts; i += 1) {
        try {
            const response = await fetch(url);
            if (response.ok) return await response.json();
        } catch (error) { /* Chrome ещё стартует */ }
        await sleep(200);
    }
    throw new Error('Chrome не поднял отладочный порт: ' + url);
}

/* Снимок: union-прямоугольник перечисленных селекторов. */
const SHOTS = [
    {
        file: 'analytics-home-kpi',
        view: 'home',
        clip: ['.hd-cab-home-hero', '#hdHomeKpi'],
        markers: [
            { selector: '.hd-cab-home-action.is-primary', label: 'Найти пациента' },
            { selector: '.hd-cab-home-action:not(.is-primary)', label: 'Мои опросы' },
            { selector: '#hdHomeKpi', label: 'KPI' },
            { selector: '#hdHomeStatus', label: 'статус кабинета' }
        ]
    },
    {
        file: 'analytics-home-news',
        view: 'home',
        clip: ['.hd-cab-home-news'],
        markers: [
            { selector: '.hd-cab-home-news .hd-cab-ghost', label: 'Вся история', anchor: 'left' },
            { selector: '.hd-home-news-row', label: 'новость' },
            { selector: '.hd-cab-home-news .hd-cab-panel-hint', label: 'пояснение', anchor: 'left' }
        ]
    },
    {
        file: 'analytics-home-charts',
        view: 'home',
        clip: ['.hd-cab-home-chart-panel'],
        markers: [
            { selector: '[data-hd-home-chart-range="7"]', label: '7 дней' },
            { selector: '[data-hd-home-chart-range="30"]', label: '30 дней' },
            { selector: '[data-hd-home-metric="passages"]', label: 'Прохождения' },
            { selector: '[data-hd-home-metric="share"]', label: 'Доля прохождений' }
        ]
    },
    {
        file: 'analytics-patients',
        view: 'patients',
        clip: ['#hdCabinetPatients .hd-cab-toolbar', '#hdCabinetPatients .hd-cab-grid'],
        markers: [
            { selector: '.hd-cab-add-patient', label: 'Добавить пациента' },
            { selector: '#hdCabinetPatients .hd-cab-panel-actions .hd-cab-ghost', label: 'Обновить' },
            { selector: '#hdFilterStatus', label: 'фильтр статуса' },
            { selector: '#hdFilterSurvey', label: 'фильтр опроса' },
            { selector: '#hdFilterPeriod', label: 'фильтр периода' },
            { selector: '.analytics-client-row', label: 'строка пациента' },
            { selector: '.hd-cab-row-action-remove', label: 'Убрать' }
        ]
    },
    {
        file: 'analytics-history',
        view: 'history',
        clip: ['#hdCabinetHistory .hd-cab-grid'],
        markers: [
            { selector: '.hd-history-day', label: 'дата события' },
            { selector: '.hd-history-kind', label: 'тип события' },
            { selector: '.hd-cab-history-removed-panel', label: 'удалённые' },
            { selector: '.hd-history-removed-restore', label: 'Вернуть' }
        ]
    },
    {
        file: 'analytics-settings',
        view: 'settings',
        /* Только уведомления и оформление: блок «Сессия и роль» в снимке
           инструкции не нужен, о нём говорит отдельный раздел. */
        clip: [
            '#hdProfilePanelSettings .hd-cab-panel:first-child',
            '#hdProfilePanelSettings .hd-cab-panel:nth-child(2)'
        ],
        markers: [
            { selector: '.hd-cab-switch', label: 'переключатель' },
            { selector: '[data-hd-theme-option="light"]', label: 'тема' },
            { selector: '[data-hd-font-option="normal"]', label: 'размер текста' },
            { selector: '#hdSettingLanguage', label: 'язык' }
        ]
    },
    {
        file: 'analytics-add-patient',
        view: 'patients',
        dialog: 'hdClinicianAddPatientOpen()',
        clip: ['.preview-modal'],
        clipMode: 'viewport',
        markers: [
            { selector: '[data-hd-add-query]', label: 'поиск' },
            { selector: '[data-hd-add-search]', label: 'Найти' },
            { selector: '.hd-add-patient-row .is-add', label: 'Добавить' },
            { selector: '[data-hd-add-status]', label: 'счётчик' }
        ]
    }
];

/* Скрипт входа: приложение читает сессию из sessionStorage (ключ
   healthdiary_server_session_v1), роль — из healthdiary_auth_v1, а адрес API
   переопределяется через localStorage hd_api_base. Темы и язык — как в
   «Настройках» кабинета. */
const bootScript = `
(function(){
  try{
    sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'analytics',email:'a.petrova@clinic.ru',name:'Анна Петрова'}));
    sessionStorage.setItem('healthdiary_login_role','analytics');
    sessionStorage.setItem('healthdiary_server_session_v1', JSON.stringify({
      token:'demo-token-for-guide-shots',
      accountId:'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      displayName:'Анна Петрова',
      email:'a.petrova@clinic.ru',
      role:'clinician'
    }));
    localStorage.setItem('hd_api_base', '${BASE}');
    localStorage.setItem('healthdiary_doctor_settings_v1', JSON.stringify({theme:'light',language:'ru',fontSize:'normal',notifyPassages:true,notifyIncomplete:true,notifyWeekly:false}));
  }catch(e){}
})();
`;

const measureScript = spec => `(function(){
  const spec = ${JSON.stringify(spec)};
  const rectOf = (selector) => {
    const el = document.querySelector(selector);
    if (!el) return null;
    const rect = el.getBoundingClientRect();
    return {left:rect.left,top:rect.top,width:rect.width,height:rect.height};
  };
  const parts = spec.clip.map(rectOf).filter(Boolean);
  if (!parts.length) return {error:'nothing to clip'};
  const left = Math.min.apply(null, parts.map(p => p.left));
  const top = Math.min.apply(null, parts.map(p => p.top));
  const right = Math.max.apply(null, parts.map(p => p.left + p.width));
  const bottom = Math.max.apply(null, parts.map(p => p.top + p.height));
  const clip = {x:left, y:top, width:right - left, height:bottom - top};
  const markers = spec.markers.map(marker => {
    const rect = rectOf(marker.selector);
    if (!rect) return {label:marker.label, selector:marker.selector, missing:true};
    /* Широкий элемент: маркер в центре закрывал бы середину фразы, поэтому
       для подписей-строк берём левый край (не больше 26 px отступа). */
    const centerX = marker.anchor === 'left'
        ? rect.left + Math.min(rect.width * 0.18, 26)
        : rect.left + rect.width / 2;
    return {
      label:marker.label, selector:marker.selector,
      x:Math.round((centerX - clip.x) / clip.width * 1000) / 10,
      y:Math.round(((rect.top + rect.height/2) - clip.y) / clip.height * 1000) / 10
    };
  });
  return {clip, markers, viewport:{width:innerWidth,height:innerHeight},
    scroll:{x:window.scrollX,y:window.scrollY},
    docScroll:{left:document.documentElement.scrollLeft,top:document.documentElement.scrollTop}};
})()`;

async function main() {
    if (!fs.existsSync(CHROME)) throw new Error('Не найден Chrome: ' + CHROME);
    fs.mkdirSync(guideDir, { recursive: true });
    const profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-guide-shots-'));
    const chrome = spawn(CHROME, [
        '--headless=new',
        '--remote-debugging-port=' + PORT,
        '--user-data-dir=' + profileDir,
        '--no-first-run', '--no-default-browser-check', '--disable-extensions',
        '--disable-background-networking', '--disable-sync', '--hide-scrollbars',
        '--force-color-profile=srgb', '--window-size=' + VIEWPORT.width + ',' + VIEWPORT.height,
        'about:blank'
    ], { stdio: 'ignore' });

    let cdp;
    try {
        const version = await waitForHttp('http://127.0.0.1:' + PORT + '/json/version');
        const ws = new WebSocket(version.webSocketDebuggerUrl);
        await new Promise((resolve, reject) => {
            ws.onopen = resolve;
            ws.onerror = () => reject(new Error('WebSocket не подключился'));
        });
        cdp = new Cdp(ws);

        const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
        const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
        const send = (method, params) => cdp.send(method, params, sessionId);

        let pausedCount = 0;
        const paused = [];
        cdp.listeners.push({
            method: 'Fetch.requestPaused',
            sessionId,
            resolve: params => {
                paused.push(params.request.url);
                pausedCount += 1;
                const url = params.request.url;
                if (!url.includes('/api/')) {
                    send('Fetch.continueRequest', { requestId: params.requestId }).catch(() => {});
                    return;
                }
                const body = JSON.stringify(apiBody(url));
                send('Fetch.fulfillRequest', {
                    requestId: params.requestId,
                    responseCode: 200,
                    responsePhrase: 'OK',
                    responseHeaders: [
                        { name: 'Content-Type', value: 'application/json; charset=utf-8' },
                        { name: 'Cache-Control', value: 'no-store' },
                        { name: 'Access-Control-Allow-Origin', value: '*' }
                    ],
                    body: Buffer.from(body, 'utf8').toString('base64')
                }).catch(() => {});
            }
        });

        await send('Page.enable');
        await send('Runtime.enable');
        await send('Emulation.setDeviceMetricsOverride', {
            width: VIEWPORT.width, height: VIEWPORT.height,
            deviceScaleFactor: VIEWPORT.dsf, mobile: false,
            screenWidth: VIEWPORT.width, screenHeight: VIEWPORT.height
        });
        await send('Page.addScriptToEvaluateOnNewDocument', { source: bootScript });
        await send('Fetch.enable', {
            patterns: [{ urlPattern: '*://127.0.0.1:8765/api/*', requestStage: 'Request' }]
        });

        const evaluate = async expression => {
            const result = await send('Runtime.evaluate', {
                expression, returnByValue: true, awaitPromise: true
            });
            if (result.exceptionDetails) {
                throw new Error('Ошибка на странице: ' + JSON.stringify(result.exceptionDetails.exception || result.exceptionDetails.text));
            }
            return result.result.value;
        };

        const loadEvent = new Promise(resolve => {
            cdp.listeners.push({ method: 'Page.loadEventFired', sessionId, resolve });
        });
        await send('Page.navigate', { url: BASE + '/analytics.html' });
        await loadEvent;

        /* Ждём, пока кабинет действительно отрисуется из подменённых ответов:
           KPI перестанут быть «—», а лента новостей наполнится. */
        for (let i = 0; i < 100; i += 1) {
            const ready = await evaluate(`(function(){
              const kpi=document.getElementById('hdHomeKpiPatients');
              const news=document.querySelectorAll('.hd-home-news-row').length;
              const chart=document.querySelector('#hdHomeChartPassages .hd-home-chart-bar');
              return !!(kpi && kpi.textContent.trim() && kpi.textContent.trim() !== '—' && news > 0 && chart);
            })()`);
            if (ready) break;
            await sleep(150);
        }
        const state = await evaluate(`({kpi:document.getElementById('hdHomeKpiPatients').textContent,
            news:document.querySelectorAll('.hd-home-news-row').length,
            bars:document.querySelectorAll('.hd-home-chart-bar').length,
            patients:document.querySelectorAll('.analytics-client-row').length})`);
        console.log('после загрузки:', JSON.stringify(state));

        const manifest = [];
        for (const shot of SHOTS) {
            if (shot.view === 'home') await evaluate("hdCabinetGo('home')");
            if (shot.view === 'patients') await evaluate("hdCabinetGo('patients')");
            if (shot.view === 'history') await evaluate("hdCabinetGo('history')");
            if (shot.view === 'settings') await evaluate("hdCabinetGo('settings')");
            await sleep(350);
            /* История и настройки догружают данные запросами — ждём их. */
            if (shot.view === 'history') {
                for (let i = 0; i < 40; i += 1) {
                    const ok = await evaluate("document.querySelectorAll('.hd-history-row').length>0 && document.querySelectorAll('.hd-history-removed-row').length>0");
                    if (ok) break;
                    await sleep(150);
                }
            }
            if (shot.dialog) { await evaluate(shot.dialog); await sleep(500); }

            /* Элемент — в начало контейнера прокрутки; страница не скроллится. */
            await evaluate(`(function(){
              const el=document.querySelector(${JSON.stringify(shot.clip[0])});
              if(el && el.scrollIntoView) { try{el.scrollIntoView({block:'start'});}catch(e){} }
              const shell=document.getElementById('analyticsScreen');
              if(shell && !${JSON.stringify(!!shot.dialog)}) { /* верх снимка у верха панели */ }
              return true;
            })()`);
            await sleep(250);

            let metrics = await evaluate(measureScript(shot));
            if (!metrics || metrics.error) throw new Error('Не измерить ' + shot.file + ': ' + JSON.stringify(metrics));
            /* Прокручиваем так, чтобы верх снимка совпал с верхом окна:
               внутри кабинета скроллится #analyticsScreen, страница — нет. */
            await evaluate(`(function(){
              const delta=${(shot.clipMode === 'viewport' ? 0 : metrics.clip.y)} - ${shot.clipMode === 'viewport' ? 0 : 8};
              const shell=document.getElementById('analyticsScreen');
              if(shell) shell.scrollTop += delta;
              return shell ? shell.scrollTop : 0;
            })()`);
            await sleep(250);
            metrics = await evaluate(measureScript(shot));

            const clip = {
                x: Math.max(0, Math.round(metrics.clip.x)),
                y: Math.max(0, Math.round(metrics.clip.y)),
                width: Math.round(metrics.clip.width),
                height: Math.round(metrics.clip.height),
                scale: 1
            };
            const png = await send('Page.captureScreenshot', {
                format: 'webp',
                quality: 88,
                clip,
                captureBeyondViewport: false,
                fromSurface: true,
                optimizeForSpeed: false
            });
            const buffer = Buffer.from(png.data, 'base64');
            const file = path.join(guideDir, shot.file + '.webp');
            fs.writeFileSync(file, buffer);
            manifest.push({
                file: 'img/guide/' + shot.file + '.webp',
                bytes: buffer.length,
                kb: Math.round(buffer.length / 1024),
                css: { width: clip.width, height: clip.height },
                px: { width: Math.round(clip.width * VIEWPORT.dsf), height: Math.round(clip.height * VIEWPORT.dsf) },
                markers: metrics.markers
            });
            console.log(shot.file, clip.width + 'x' + clip.height,
                'webp', Math.round(buffer.length / 1024) + ' KB');
        }

        console.log('перехвачено запросов:', pausedCount);
        console.log('MANIFEST ' + JSON.stringify(manifest, null, 2));
    } finally {
        if (cdp) { try { cdp.ws.close(); } catch (error) { /* уже закрыт */ } }
        chrome.kill();
        await sleep(400);
        try { fs.rmSync(profileDir, { recursive: true, force: true }); } catch (error) { /* занят */ }
    }
}

main().catch(error => {
    console.error('ОШИБКА:', error.message);
    process.exitCode = 1;
});
