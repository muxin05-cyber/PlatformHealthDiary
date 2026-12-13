/* Проверка «Описание опроса» в кабинете аналитика в настоящем браузере.
   Headless Chrome + CDP, тот же вход и подмена /api/**, что у
   tools/analytics-guide-check.mjs.

   1. Библиотека «Мои опросы»: карточки focusable (tabindex, role=button),
      клик мышью и Enter/Space открывают диалог «Описание опроса».
   2. Диалог: название, теги, факты (автор, категория, версия, вопросы),
      полное описание, вопросы по разделам, «Открыть в конструкторе»
      у своего опроса и честное сообщение у чужого (403 от
      GET /api/constructor/surveys/{id}).
   3. Закрытие: Esc, клик по фону, крестик, «Закрыть»; фокус возвращается
      на карточку, Tab не выходит из диалога.
   4. Поиск: найденный опрос открывается, пустой результат — прежнее
      пустое состояние.
   5. Фильтр «Опрос» в «Моих пациентах»: рядом появляется «Описание опроса»,
      кнопка открывает карточку выбранного опроса.
   6. 390 px без горизонтального скролла, тёмная тема и EN-подписи.
   Скриншоты — tools/_shots_check/.

   Запуск: node tools/analytics-survey-desc-check.mjs */

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.join(here, '_shots_check');
const CHROME = process.env.HD_CHROME || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const PORT = Number(process.env.HD_CDP_PORT || 9336);
const BASE = process.env.HD_SITE || 'http://127.0.0.1:8765';

const OWN_ID = '11111111-1111-4111-8111-111111111111';
const OTHER_ID = '22222222-2222-4222-8222-222222222222';

const favorites = [
    {
        id: OWN_ID, publicId: 123456, title: 'Опрос сна',
        description: 'Короткий опрос о качестве сна за последнюю неделю.\nОтветы помогают врачу увидеть динамику.',
        category: 'Сон', authorName: 'Анна Петрова', accessLevel: 'public',
        codeRequired: false, favorite: true, respondentCode: 'patient',
        questions: 3, publishedVersionNumber: 2
    },
    {
        id: OTHER_ID, publicId: 654321, title: 'GAD-7',
        description: 'Шкала тревоги GAD-7.',
        category: 'Тревога', authorName: 'Другой Врач', accessLevel: 'closed',
        codeRequired: false, favorite: true, respondentCode: 'patient',
        questions: 7, publishedVersionNumber: 1
    }
];

const patients = [
    {
        patientId: 'p1', displayName: 'Анна Соколова', email: 'a.sokolova@mail.ru',
        total: 4, completed: 3, lastSurveyTitle: 'GAD-7', lastSurveyStatusCode: 'completed',
        lastActivityAt: new Date().toISOString(), addedAt: new Date().toISOString()
    },
    {
        patientId: 'p2', displayName: 'Дмитрий Кузнецов', email: 'd.kuznetsov@yandex.ru',
        total: 2, completed: 1, lastSurveyTitle: 'Опрос сна', lastSurveyStatusCode: 'partial',
        lastActivityAt: new Date().toISOString(), addedAt: new Date().toISOString()
    },
    {
        patientId: 'p3', displayName: 'Ольга Никитина', email: 'o.nikitina@mail.ru',
        total: 1, completed: 0, lastSurveyTitle: 'Опрос без доступа', lastSurveyStatusCode: 'partial',
        lastActivityAt: new Date().toISOString(), addedAt: new Date().toISOString()
    }
];

const definition = {
    id: OWN_ID,
    versionId: '33333333-3333-4333-8333-333333333333',
    versionNumber: 2,
    status: 'published',
    updatedAt: '2026-11-01T10:15:00+03:00',
    definition: {
        meta: { title: 'Опрос сна' },
        sections: [{ id: 1, title: 'Раздел сна' }],
        questions: [
            { id: 1, sectionId: 1, type: 'single', text: 'Как вы спали на этой неделе?', options: ['Хорошо', 'Плохо'] },
            { id: 2, sectionId: 1, type: 'scale', text: 'Оцените сон по шкале', scaleMin: 1, scaleMax: 10 },
            { id: 3, sectionId: 1, type: 'yesno', text: 'Просыпались ночью?' }
        ],
        rules: []
    }
};

function searchItems(query) {
    const needle = String(query || '').trim().toLowerCase();
    if (!needle) return favorites;
    return favorites.filter(item => String(item.title).toLowerCase().includes(needle)
        || String(item.authorName).toLowerCase().includes(needle)
        || String(item.publicId) === needle);
}

/* Ответ подменённого API: {status, body}. */
function apiResponse(url) {
    let parsed;
    try { parsed = new URL(url); } catch (error) { return { status: 200, body: [] }; }
    const pathname = parsed.pathname;
    if (pathname === '/api/clinician/patients') return { status: 200, body: patients };
    if (pathname === '/api/clinician/patients/all') return { status: 200, body: patients };
    if (pathname === '/api/clinician/patients/removed') return { status: 200, body: [] };
    if (pathname === '/api/clinician/history') return { status: 200, body: [] };
    if (pathname === '/api/clinician/profile') {
        return { status: 200, body: { firstName: 'Анна', lastName: 'Петрова', email: 'a.petrova@clinic.ru' } };
    }
    if (pathname === '/api/clinician/favorites') return { status: 200, body: favorites };
    if (pathname === '/api/clinician/surveys/search') {
        return { status: 200, body: searchItems(parsed.searchParams.get('q')) };
    }
    if (pathname.startsWith('/api/constructor/surveys/')) {
        const id = pathname.split('/').pop();
        if (id === OWN_ID) return { status: 200, body: definition };
        return { status: 403, body: { error: 'Этот опрос создан другим врачом' } };
    }
    return { status: 200, body: [] };
}

const boot = (theme, lang) => `
(function(){
  try{
    sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'analytics',email:'a.petrova@clinic.ru'}));
    sessionStorage.setItem('healthdiary_login_role','analytics');
    sessionStorage.setItem('healthdiary_server_session_v1', JSON.stringify({
      token:'check-token', accountId:'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      displayName:'Анна Петрова', email:'a.petrova@clinic.ru', role:'clinician'
    }));
    localStorage.setItem('hd_api_base', '${BASE}');
    localStorage.setItem('healthdiary_doctor_settings_v1', JSON.stringify({
      theme:'${theme}', language:'${lang}', fontSize:'normal',
      notifyPassages:true, notifyIncomplete:true, notifyWeekly:false
    }));
  }catch(e){}
})();`;

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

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
                if (message.error) reject(new Error(message.error.message));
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

async function waitHttp(url, attempts = 60) {
    for (let i = 0; i < attempts; i += 1) {
        try {
            const response = await fetch(url);
            if (response.ok) return await response.json();
        } catch (error) { /* ещё стартует */ }
        await sleep(200);
    }
    throw new Error('Chrome не поднял порт: ' + url);
}

const descProbe = `(function(){
  const overlay=document.querySelector('[data-hd-survey-desc]');
  if(!overlay) return {open:false};
  const panel=overlay.querySelector('.preview-modal');
  const facts={};
  [].slice.call(panel.querySelectorAll('.hd-sd-fact')).forEach(f=>{
    const dt=f.querySelector('dt'),dd=f.querySelector('dd');
    if(dt&&dd)facts[dt.textContent]=dd.textContent;
  });
  const builder=panel.querySelector('[data-hd-sd-builder]');
  return {
    open:true,
    brand:(panel.querySelector('.preview-brand')||{}).textContent||'',
    title:(panel.querySelector('.preview-title')||{}).textContent||'',
    tags:[].slice.call(panel.querySelectorAll('.hd-sd-tag')).map(x=>x.textContent),
    facts,
    sectionTitles:[].slice.call(panel.querySelectorAll('.preview-section-title')).map(x=>x.textContent),
    description:[].slice.call(panel.querySelectorAll('.hd-sd-text')).map(x=>x.textContent).join(' '),
    questionCountText:(panel.querySelector('[data-hd-sd-count]')||{}).textContent||'',
    questions:[].slice.call(panel.querySelectorAll('.hd-sd-q')).map(q=>q.innerText),
    options:[].slice.call(panel.querySelectorAll('.hd-sd-q-options li')).map(x=>x.textContent),
    sections:[].slice.call(panel.querySelectorAll('.hd-sd-q-section')).map(x=>x.textContent),
    builderHidden:builder?builder.hidden:null,
    builderText:builder?builder.textContent:'',
    closeText:(panel.querySelector('[data-hd-sd-close]')||{}).textContent||'',
    activeInside:panel.contains(document.activeElement),
    panelWidth:Math.round(panel.getBoundingClientRect().width),
    panelBg:getComputedStyle(panel).backgroundColor,
    questionBg:(function(){const q=panel.querySelector('.hd-sd-q');return q?getComputedStyle(q).backgroundColor:''})()
  };
})()`;

async function main() {
    if (!fs.existsSync(CHROME)) throw new Error('Не найден Chrome: ' + CHROME);
    fs.mkdirSync(outDir, { recursive: true });
    const profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-survey-desc-'));
    const chrome = spawn(CHROME, [
        '--headless=new', '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
        '--no-first-run', '--no-default-browser-check', '--disable-extensions',
        '--disable-background-networking', '--hide-scrollbars', '--force-color-profile=srgb',
        'about:blank'
    ], { stdio: 'ignore' });

    const failures = [];
    const report = {};
    const check = (name, condition, detail) => {
        if (!condition) failures.push(name + (detail === undefined ? '' : ' — ' + JSON.stringify(detail)));
    };
    let cdp;
    try {
        const version = await waitHttp('http://127.0.0.1:' + PORT + '/json/version');
        const ws = new WebSocket(version.webSocketDebuggerUrl);
        await new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = () => reject(new Error('ws')); });
        cdp = new Cdp(ws);
        const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
        const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
        const send = (method, params) => cdp.send(method, params, sessionId);

        cdp.listeners.push({
            method: 'Fetch.requestPaused', sessionId,
            resolve: params => {
                const url = params.request.url;
                if (!url.includes('/api/')) { send('Fetch.continueRequest', { requestId: params.requestId }).catch(() => {}); return; }
                const answer = apiResponse(url);
                send('Fetch.fulfillRequest', {
                    requestId: params.requestId,
                    responseCode: answer.status,
                    responsePhrase: answer.status === 200 ? 'OK' : 'Forbidden',
                    responseHeaders: [{ name: 'Content-Type', value: 'application/json; charset=utf-8' }],
                    body: Buffer.from(JSON.stringify(answer.body), 'utf8').toString('base64')
                }).catch(() => {});
            }
        });

        await send('Page.enable');
        await send('Runtime.enable');
        await send('Fetch.enable', { patterns: [{ urlPattern: '*://127.0.0.1:8765/api/*', requestStage: 'Request' }] });

        const pageErrors = [];
        cdp.listeners.push({
            method: 'Runtime.exceptionThrown', sessionId,
            resolve: params => pageErrors.push(String((params.exceptionDetails && params.exceptionDetails.text) || 'exception'))
        });
        cdp.listeners.push({
            method: 'Runtime.consoleAPICalled', sessionId,
            resolve: params => {
                if (params.type !== 'error') return;
                pageErrors.push((params.args || []).map(arg => arg.value || arg.description || '').join(' '));
            }
        });

        const evaluate = async expression => {
            const result = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
            if (result.exceptionDetails) {
                throw new Error('ошибка на странице: ' + JSON.stringify(result.exceptionDetails.text || result.exceptionDetails));
            }
            return result.result.value;
        };
        const waitFor = async (expression, timeout = 6000) => {
            const started = Date.now();
            while (Date.now() - started < timeout) {
                const value = await evaluate(expression);
                if (value) return value;
                await sleep(100);
            }
            throw new Error('истёк таймаут: ' + expression);
        };
        const key = async (name, code, vk, modifiers = 0) => {
            await send('Input.dispatchKeyEvent', {
                type: 'keyDown', key: name, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk, modifiers
            });
            await send('Input.dispatchKeyEvent', {
                type: 'keyUp', key: name, code, windowsVirtualKeyCode: vk, nativeVirtualKeyCode: vk, modifiers
            });
        };
        const capture = async name => {
            const { data } = await send('Page.captureScreenshot', { format: 'png' });
            fs.writeFileSync(path.join(outDir, name + '.png'), Buffer.from(data, 'base64'));
        };
        const openPage = async (theme, lang, width, height) => {
            await send('Emulation.setDeviceMetricsOverride', {
                width, height, deviceScaleFactor: 1, mobile: width < 600,
                screenWidth: width, screenHeight: height
            });
            await send('Page.addScriptToEvaluateOnNewDocument', { source: boot(theme, lang) });
            const loaded = new Promise(resolve => cdp.listeners.push({ method: 'Page.loadEventFired', sessionId, resolve }));
            await send('Page.navigate', { url: BASE + '/analytics.html' });
            await loaded;
            await waitFor("!!document.getElementById('hdHomeKpiPatients')");
        };
        const openLibrary = async () => {
            await evaluate("hdCabinetGo('library')");
            await waitFor("document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row').length===2");
        };
        const openFirstRow = async () => {
            await evaluate("(function(){const r=document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')[0];r.focus();r.click();return true})()");
            await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        };

        /* 1. Карточки библиотеки: клавиатура и клик. */
        await openPage('light', 'ru', 1440, 1100);
        await openLibrary();
        const rowMeta = await evaluate(`(function(){
          return [].slice.call(document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')).map(r=>({
            tab:r.getAttribute('tabindex'), role:r.getAttribute('role'), aria:r.getAttribute('aria-label'),
            title:r.querySelector('b').textContent
          }));
        })()`);
        check('карточки: tabindex=0', rowMeta.every(row => row.tab === '0'), rowMeta);
        check('карточки: role=button', rowMeta.every(row => row.role === 'button'), rowMeta);
        check('карточки: aria-label', rowMeta.every(row => row.aria && row.aria.includes(row.title)), rowMeta);

        await openFirstRow();
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const own = await evaluate(descProbe);
        check('описание: заголовок окна', own.brand === 'Описание опроса', own.brand);
        check('описание: название опроса', own.title === 'Опрос сна', own.title);
        check('описание: теги', own.tags.includes('ID 123456') && own.tags.includes('Публичный')
            && own.tags.includes('Опубликован') && own.tags.includes('заполняет пациент'), own.tags);
        check('описание: автор', own.facts['Автор'] === 'Анна Петрова', own.facts);
        check('описание: категория', own.facts['Категория'] === 'Сон', own.facts);
        check('описание: версия', own.facts['Версия'] === 'v2', own.facts);
        check('описание: число вопросов', own.facts['Вопросов'] === '3', own.facts);
        check('описание: разделы', own.facts['Разделов'] === '1', own.facts);
        check('описание: дата обновления', /10:15/.test(own.facts['Обновлён'] || ''), own.facts['Обновлён']);
        check('описание: полный текст', own.description.includes('Короткий опрос о качестве сна'), own.description);
        check('описание: вопросы', own.questions.length === 3, own.questions);
        check('описание: варианты', own.options.includes('Хорошо') && own.options.includes('Плохо'), own.options);
        check('описание: раздел вопроса', own.sections.includes('Раздел сна'), own.sections);
        check('описание: «Открыть в конструкторе»',
            own.builderHidden === false && own.builderText === 'Открыть в конструкторе', own);
        check('описание: «Закрыть»', own.closeText === 'Закрыть', own.closeText);
        check('описание: фокус внутри', own.activeInside === true, own.activeInside);
        await capture('survey-desc-light-1440');

        /* 2. Фокус-ловушка Tab/Shift+Tab. */
        const trap = [];
        for (let i = 0; i < 8; i += 1) {
            await key('Tab', 'Tab', 9);
            trap.push(await evaluate("document.querySelector('[data-hd-survey-desc] .preview-modal').contains(document.activeElement)"));
        }
        for (let i = 0; i < 4; i += 1) {
            await key('Tab', 'Tab', 9, 8);
            trap.push(await evaluate("document.querySelector('[data-hd-survey-desc] .preview-modal').contains(document.activeElement)"));
        }
        check('диалог: Tab не выходит наружу', trap.every(Boolean), trap);

        /* 3. Esc закрывает и возвращает фокус на карточку. */
        await key('Escape', 'Escape', 27);
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");
        const focusBack = await evaluate("document.activeElement===document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')[0]");
        check('Esc: фокус вернулся на карточку', focusBack === true, focusBack);

        /* 4. Enter на карточке открывает описание. */
        await evaluate("document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')[0].focus()");
        await key('Enter', 'Enter', 13);
        await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const enterOpened = await evaluate("!!document.querySelector('[data-hd-survey-desc] .hd-sd-q')");
        check('Enter: описание открылось', enterOpened === true, enterOpened);
        await evaluate("document.querySelector('[data-hd-survey-desc] .modal-close').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");

        /* 5. Space на карточке. */
        await evaluate("document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')[1].focus()");
        await key(' ', 'Space', 32);
        await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        const spaceTitle = await evaluate("document.querySelector('[data-hd-survey-desc] .preview-title').textContent");
        check('Space: открылось описание второй карточки', spaceTitle === 'GAD-7', spaceTitle);
        await evaluate("document.querySelector('[data-hd-survey-desc] [data-hd-sd-close]').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");

        /* 6. Клик по фону закрывает. */
        await openFirstRow();
        await evaluate("document.querySelector('[data-hd-survey-desc]').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");
        check('фон: диалог закрыт', true);

        /* 7. Чужой опрос: 403 → сообщение, без кнопки конструктора. */
        await evaluate("(function(){const r=document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row')[1];r.focus();r.click();return true})()");
        await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        await waitFor("(document.querySelector('[data-hd-sd-questions]')||{}).textContent.indexOf('Полный список вопросов доступен автору')>=0");
        const other = await evaluate(descProbe);
        check('чужой опрос: сообщение о доступе', other.questions.length === 0
            && !other.facts['Разделов'] && !other.facts['Обновлён'], other);
        check('чужой опрос: кнопки конструктора нет', other.builderHidden === true, other.builderHidden);
        check('чужой опрос: описание из карточки', other.description.includes('Шкала тревоги GAD-7'), other.description);
        await evaluate("document.querySelector('[data-hd-survey-desc] [data-hd-sd-close]').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");

        /* 8. Поиск: найденный и пустой. */
        await evaluate("hdCabinetShowSearch()");
        await waitFor("document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row').length===2");
        await evaluate("(function(){document.getElementById('hdCabinetLibraryQuery').value='GAD-7';return true})()");
        await evaluate("hdCabinetSearchNow()");
        await waitFor("document.querySelectorAll('#hdCabinetLibraryList .analytics-v24-library-row').length===1");
        const searchTitle = await evaluate("document.querySelector('#hdCabinetLibraryList .analytics-v24-library-row b').textContent");
        check('поиск: найдена GAD-7', searchTitle === 'GAD-7', searchTitle);
        await openFirstRow();
        await waitFor("(document.querySelector('[data-hd-sd-questions]')||{}).textContent.indexOf('Полный список вопросов доступен автору')>=0");
        await evaluate("document.querySelector('[data-hd-survey-desc] .modal-close').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");

        await evaluate("(function(){document.getElementById('hdCabinetLibraryQuery').value='нет такого опроса';return true})()");
        await evaluate("hdCabinetSearchNow()");
        await waitFor("!!document.querySelector('#hdCabinetLibraryList .analytics-v24-library-empty')");
        const emptyText = await evaluate("document.querySelector('#hdCabinetLibraryList .analytics-v24-library-empty').textContent");
        check('поиск: прежнее пустое состояние', emptyText.includes('Ничего не найдено'), emptyText);

        /* 9. Фильтр «Опрос» в «Моих пациентах». */
        await evaluate("hdCabinetGo('patients')");
        await waitFor("document.querySelectorAll('#hdFilterSurvey option').length>=3");
        const filterButton = await evaluate(`(function(){
          const button=document.querySelector('[data-hd-filter-survey-info]');
          const select=document.getElementById('hdFilterSurvey');
          if(!button||!select)return null;
          select.value='GAD-7';
          hdClinicianFiltersChanged();
          const name=button.querySelector('[data-hd-filter-survey-name]');
          return {hidden:button.hidden, name:name?name.textContent:'', label:button.textContent, snapshot:true};
        })()`);
        check('фильтр: кнопка описания появилась', filterButton && filterButton.hidden === false, filterButton);
        check('фильтр: подпись с названием', filterButton && String(filterButton.name).includes('GAD-7')
            && String(filterButton.label).includes('Описание опроса'), filterButton);
        await capture('survey-desc-filter-1440');
        await evaluate("document.querySelector('[data-hd-filter-survey-info]').click()");
        await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        await waitFor("(document.querySelector('[data-hd-sd-questions]')||{}).textContent.indexOf('Полный список вопросов доступен автору')>=0");
        const byFilter = await evaluate(descProbe);
        check('фильтр: открылось описание выбранного опроса', byFilter.title === 'GAD-7', byFilter.title);
        await evaluate("document.querySelector('[data-hd-survey-desc] [data-hd-sd-close]').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");
        const filterReset = await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='all';
          hdClinicianFiltersChanged();
          return document.querySelector('[data-hd-filter-survey-info]').hidden;
        })()`);
        check('фильтр: «Все опросы» прячет кнопку', filterReset === true, filterReset);

        /* 9b. Опрос из прохождения, которого нет в библиотеке: понятное сообщение. */
        await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='Опрос без доступа';
          hdClinicianFiltersChanged();
          document.querySelector('[data-hd-filter-survey-info]').click();
          return true;
        })()`);
        await waitFor("!!document.querySelector('[data-hd-survey-missing]')");
        const missing = await evaluate(`(function(){
          const panel=document.querySelector('[data-hd-survey-missing] .preview-modal');
          return {title:panel.querySelector('.preview-title').textContent,
            text:panel.textContent,
            search:(panel.querySelector('[data-hd-sd-search]')||{}).textContent||''};
        })()`);
        check('фильтр: нет доступа — понятное сообщение', missing.title === 'Опрос без доступа'
            && missing.text.includes('нет в вашей библиотеке')
            && missing.search.includes('Открыть поиск'), missing);
        await evaluate("document.querySelector('[data-hd-survey-missing] [data-hd-sd-search]').click()");
        await waitFor("!document.querySelector('[data-hd-survey-missing]')");
        const searchFallback = await evaluate(`(function(){
          const query=document.getElementById('hdCabinetLibraryQuery');
          return {value:query?query.value:'', view:!document.getElementById('hdProfilePanelLibrary').hidden};
        })()`);
        check('фильтр: «Открыть поиск» ведёт в библиотеку с запросом',
            searchFallback.value === 'Опрос без доступа' && searchFallback.view === true, searchFallback);

        await evaluate("hdCabinetGo('patients')");
        await waitFor("document.querySelectorAll('#hdFilterSurvey option').length>=4");
        await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='Опрос сна';
          hdClinicianFiltersChanged();
          document.querySelector('[data-hd-filter-survey-info]').click();
          return true;
        })()`);
        await waitFor("!!document.querySelector('[data-hd-survey-desc]')");
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const filterOwn = await evaluate(descProbe);
        check('фильтр: свой опрос открывается с вопросами', filterOwn.builderHidden === false
            && filterOwn.questions.length === 3, filterOwn);

        /* 10. Тёмная тема. */
        await openPage('dark', 'ru', 1440, 1100);
        await openLibrary();
        await openFirstRow();
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const dark = await evaluate(descProbe);
        const darkEnough = color => {
            const match = /rgba?\((\d+), (\d+), (\d+)/.exec(color || '');
            return match ? (Number(match[1]) + Number(match[2]) + Number(match[3])) / 3 < 90 : false;
        };
        check('тёмная тема: фон окна', darkEnough(dark.panelBg), dark.panelBg);
        check('тёмная тема: карточка вопроса', darkEnough(dark.questionBg), dark.questionBg);
        await capture('survey-desc-dark-1440');

        await evaluate("document.querySelector('[data-hd-survey-desc] .modal-close').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");
        await evaluate("hdCabinetGo('patients')");
        await waitFor("document.querySelectorAll('#hdFilterSurvey option').length>=4");
        const darkFilter = await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='GAD-7';
          hdClinicianFiltersChanged();
          const button=document.querySelector('[data-hd-filter-survey-info]');
          const style=getComputedStyle(button);
          return {hidden:button.hidden, bg:style.backgroundColor, color:style.color, border:style.borderColor};
        })()`);
        check('тёмная тема: кнопка фильтра', darkFilter.hidden === false
            && darkEnough(darkFilter.bg), darkFilter);
        await capture('survey-desc-filter-dark-1440');

        /* 11. 390 px: без горизонтального скролла. */
        await openPage('light', 'ru', 390, 844);
        await openLibrary();
        const narrowPage = await evaluate(`(function(){
          return {doc:document.documentElement.scrollWidth, client:document.documentElement.clientWidth,
            shell:document.getElementById('analyticsScreen').scrollWidth,
            shellClient:document.getElementById('analyticsScreen').clientWidth};
        })()`);
        check('390: страница без скролла', narrowPage.doc <= narrowPage.client && narrowPage.shell <= narrowPage.shellClient, narrowPage);
        await openFirstRow();
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const narrow = await evaluate(`(function(){
          const panel=document.querySelector('[data-hd-survey-desc] .preview-modal');
          const overflowing=[].slice.call(panel.querySelectorAll('.hd-sd-q,.hd-sd-tag,.hd-sd-fact')).filter(el=>
            el.scrollWidth>el.clientWidth+1).length;
          return {doc:document.documentElement.scrollWidth, client:document.documentElement.clientWidth,
            panel:Math.round(panel.getBoundingClientRect().width),
            innerWidth:window.innerWidth, overflowing};
        })()`);
        check('390: без горизонтального скролла', narrow.doc <= narrow.client, narrow);
        check('390: окно помещается', narrow.panel <= 390, narrow);
        check('390: карточки не переполнены', narrow.overflowing === 0, narrow.overflowing);
        await capture('survey-desc-390');

        /* 11b. 390 px: кнопка «Описание опроса» у фильтра помещается. */
        await evaluate("document.querySelector('[data-hd-survey-desc] .modal-close').click()");
        await waitFor("!document.querySelector('[data-hd-survey-desc]')");
        await evaluate("hdCabinetGo('patients')");
        await waitFor("document.querySelectorAll('#hdFilterSurvey option').length>=3");
        const narrowFilter = await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='GAD-7';
          hdClinicianFiltersChanged();
          const button=document.querySelector('[data-hd-filter-survey-info]');
          const rect=button.getBoundingClientRect();
          return {hidden:button.hidden,
            right:Math.round(rect.right), left:Math.round(rect.left), width:Math.round(rect.width),
            doc:document.documentElement.scrollWidth, client:document.documentElement.clientWidth,
            innerWidth:window.innerWidth};
        })()`);
        check('390: кнопка фильтра видна и помещается', narrowFilter.hidden === false
            && narrowFilter.right <= narrowFilter.innerWidth && narrowFilter.left >= 0, narrowFilter);
        check('390: фильтр без горизонтального скролла', narrowFilter.doc <= narrowFilter.client, narrowFilter);
        await capture('survey-desc-filter-390');

        /* 12. EN-подписи. */
        await openPage('light', 'en', 1440, 1100);
        await openLibrary();
        await openFirstRow();
        await waitFor("document.querySelectorAll('[data-hd-survey-desc] .hd-sd-q').length===3");
        const en = await evaluate(descProbe);
        check('EN: заголовок', en.brand === 'Survey description', en.brand);
        check('EN: разделы описания', en.sectionTitles.includes('Full description')
            && en.sectionTitles.some(title => title.startsWith('Questions')), en.sectionTitles);
        check('EN: подписи фактов', en.facts['Author'] === 'Анна Петрова' && en.facts['Version'] === 'v2'
            && en.facts['Questions'] === '3' && en.facts['Sections'] === '1', en.facts);
        check('EN: кнопки', en.builderText === 'Open in the builder' && en.closeText === 'Close', en);
        check('EN: теги', en.tags.includes('Public') && en.tags.includes('Published')
            && en.tags.includes('patient fills in'), en.tags);
        check('EN: тексты вопросов не переводятся', en.questions[0].includes('Как вы спали'), en.questions[0]);
        await capture('survey-desc-en-1440');

        /* 13. Кнопка «Описание опроса» не ломает поиск и вкладки. */
        await evaluate("hdCabinetGo('patients')");
        await waitFor("document.querySelectorAll('#hdFilterSurvey option').length>=3");
        const enFilter = await evaluate(`(function(){
          const select=document.getElementById('hdFilterSurvey');
          select.value='GAD-7';
          hdClinicianFiltersChanged();
          hdSettingsLanguage('en');
          const button=document.querySelector('[data-hd-filter-survey-info]');
          const name=button.querySelector('[data-hd-filter-survey-name]');
          return {hidden:button.hidden, label:button.textContent, name:name?name.textContent:''};
        })()`);
        check('EN: кнопка фильтра переведена', enFilter.hidden === false
            && enFilter.label.includes('Survey description')
            && enFilter.name.includes('GAD-7'), enFilter);
        const backToRu = await evaluate(`(function(){
          hdSettingsLanguage('ru');
          const button=document.querySelector('[data-hd-filter-survey-info]');
          const name=button.querySelector('[data-hd-filter-survey-name]');
          return {hidden:button.hidden, label:button.textContent, name:name?name.textContent:''};
        })()`);
        check('RU после EN: кнопка фильтра на русском', backToRu.label.includes('Описание опроса')
            && backToRu.name.includes('GAD-7'), backToRu);

        /* 14. Вкладка «Мои опросы» на месте. */
        const tabs = await evaluate(`(function(){
          const favorites=!!document.querySelector('#hdCabinetLibraryList .analytics-v24-library-row');
          return {favorites};
        })()`);
        check('вкладка «Мои опросы» на месте', tabs.favorites === true, tabs);
        check('консоль без ошибок', pageErrors.length === 0, pageErrors);

        report.light1440 = { tags: own.tags, facts: own.facts, questions: own.questions.length };
        report.dark1440 = { panelBg: dark.panelBg, questionBg: dark.questionBg };
        report.narrow390 = narrow;
        report.en = { facts: en.facts, buttons: [en.builderText, en.closeText] };
        report.failures = failures;

        console.log(JSON.stringify(report, null, 2));
        if (failures.length) {
            console.error('\nПРОВАЛЫ:\n- ' + failures.join('\n- '));
            process.exitCode = 1;
        } else {
            console.log('\nВСЁ ЧИСТО');
        }
    } finally {
        try { chrome.kill(); } catch (error) { /* ignore */ }
        if (cdp) try { cdp.ws.close(); } catch (error) { /* ignore */ }
    }
}

main().catch(error => {
    console.error('Ошибка проверки:', error && error.message ? error.message : error);
    process.exit(1);
});
