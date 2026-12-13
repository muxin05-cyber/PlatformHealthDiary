/* Проверка метрики прохождения опроса в кабинете аналитика.
   Headless Chrome + CDP, без Puppeteer и node_modules — тот же приём, что у
   tools/analytics-guide-check.mjs, но без внешнего статического сервера:
   скрипт сам поднимает http-сервер на свободном порту и подменяет /api/**
   заранее заготовленными JSON-ответами.

   Что проверяется (v288 — процент заполненности снят с экранов):
     1. Правило hdSurveyCompletionPercent (v287) осталось как справка:
        завершённое прохождение с 3 из 8 ответов — 100 %, активное 3 из 8 —
        38 %, без ответов — 0 %, completedAt без statusCode — 100 %, поле
        сервера completionPercent — приоритет. Ни один экран его не рисует.
     2. Карточка опроса, строка журнала и карточка группы опросов показывают
        ФАКТ «Отвечено N из M»; процентных полосок и «N %» в них нет
        (v288: метрика answered/total убрана из кабинета аналитика).
     3. График прохождений: ось — число отвеченных вопросов, а не проценты;
        aria-подпись «Ответы по прохождениям опроса».
     4. Функция «средней заполненности» удалена из кода.
     5. Ошибок на странице (исключения JS, console.error) нет.

   Подробный разбор динамики по вопросам и «Анализа от ИИ» — в
   tools/analytics-dynamics-ai-check.mjs (v288).

   Запуск: node tools/analytics-completion-check.mjs
   Переменные окружения: HD_CHROME, HD_CDP_PORT. */

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.join(here, '..');
const projectRoot = path.join(repoRoot, 'HealthDiary_Constructor');
const CHROME = process.env.HD_CHROME || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const CDP_PORT = Number(process.env.HD_CDP_PORT || 9340);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const MIME = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.jpg': 'image/jpeg',
    '.jpeg': 'image/jpeg',
    '.webp': 'image/webp',
    '.ico': 'image/x-icon',
    '.woff': 'font/woff',
    '.woff2': 'font/woff2',
    '.ttf': 'font/ttf'
};

/* Ответы сервера: кабинету достаточно пустых списков. Данные для расчёта
   процента передаются в hdSurveyCompletionPercent напрямую из проверки. */
function apiBody(pathname) {
    if (pathname === '/api/clinician/profile') {
        return { firstName: 'Анна', lastName: 'Петрова', email: 'a.petrova@clinic.ru' };
    }
    return [];
}

function startServer() {
    const server = http.createServer((request, response) => {
        let pathname;
        try {
            pathname = decodeURIComponent(new URL(request.url, 'http://127.0.0.1').pathname);
        } catch {
            response.writeHead(400);
            response.end('bad request');
            return;
        }
        if (pathname.startsWith('/api/')) {
            response.writeHead(200, {
                'Content-Type': 'application/json; charset=utf-8',
                'Cache-Control': 'no-store'
            });
            response.end(JSON.stringify(apiBody(pathname)));
            return;
        }
        if (pathname === '/') pathname = '/analytics.html';
        const file = path.resolve(projectRoot, `.${pathname}`);
        if (file !== projectRoot && !file.startsWith(projectRoot + path.sep)) {
            response.writeHead(403);
            response.end('forbidden');
            return;
        }
        fs.readFile(file, (error, data) => {
            if (error) {
                response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
                response.end(`Не найдено: ${pathname}`);
                return;
            }
            response.writeHead(200, {
                'Content-Type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
                'Cache-Control': 'no-store'
            });
            response.end(data);
        });
    });
    return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port }));
    });
}

class Cdp {
    constructor(ws) {
        this.ws = ws;
        this.id = 0;
        this.waiting = new Map();
        this.listeners = [];
        ws.onmessage = (event) => {
            const message = JSON.parse(event.data);
            if (message.id && this.waiting.has(message.id)) {
                const { resolve, reject } = this.waiting.get(message.id);
                this.waiting.delete(message.id);
                if (message.error) reject(new Error(message.error.message));
                else resolve(message.result);
                return;
            }
            if (message.method) {
                this.listeners.forEach((listener) => {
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

async function waitHttp(url, attempts = 80) {
    for (let i = 0; i < attempts; i += 1) {
        try {
            const response = await fetch(url);
            if (response.ok) return await response.json();
        } catch {
            /* ещё стартует */
        }
        await sleep(150);
    }
    throw new Error('Chrome не поднял порт: ' + url);
}

/* Сессия аналитика до первого скрипта страницы: без неё router уводит на вход. */
const boot = (base) => `
(function(){
  try{
    sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'analytics',email:'a.petrova@clinic.ru'}));
    sessionStorage.setItem('healthdiary_login_role','analytics');
    sessionStorage.setItem('healthdiary_server_session_v1', JSON.stringify({
      token:'check-token', accountId:'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      displayName:'Анна Петрова', email:'a.petrova@clinic.ru', role:'clinician'
    }));
    localStorage.setItem('hd_api_base', '${base}');
    localStorage.setItem('healthdiary_doctor_settings_v1', JSON.stringify({
      theme:'light', language:'ru', fontSize:'normal',
      notifyPassages:true, notifyIncomplete:true, notifyWeekly:false
    }));
  }catch(e){}
})();`;

/* Моки и проверки выполняются функциями самой страницы: так проверяется не
   копия правила, а тот код, который реально рисует кабинет. */
const probe = `(function(){
  const failures=[];
  const ok=(name,condition,detail)=>{ if(!condition) failures.push(name+(detail?' — '+detail:'')); };
  const base={templateId:'tpl-1',title:'Опрос с ветвлением',date:'2026-11-01',
    startedAt:'2026-11-01T10:00:00+03:00',respondentCode:'patient',assignedByMe:true};
  const mk=(extra)=>Object.assign({},base,extra);
  const completed=mk({id:'c1',statusCode:'completed',status:'Завершён',questionsAnswered:3,questionsTotal:8,completedAt:'2026-11-01T10:20:00+03:00'});
  const completedEmpty=mk({id:'c2',statusCode:'completed',questionsAnswered:0,questionsTotal:8});
  const active=mk({id:'a1',statusCode:'active',questionsAnswered:3,questionsTotal:8});
  const fresh=mk({id:'f1',statusCode:'partial',questionsAnswered:0,questionsTotal:8});
  const byCompletedAt=mk({id:'x1',statusCode:'active',questionsAnswered:3,questionsTotal:8,completedAt:'2026-11-01T10:20:00+03:00'});
  const serverValue=mk({id:'s1',statusCode:'active',questionsAnswered:3,questionsTotal:8,completionPercent:42});
  const serverEmpty=mk({id:'s2',statusCode:'active',questionsAnswered:0,questionsTotal:8,completionPercent:61});

  const percent=(item)=>hdSurveyCompletionPercent(item);

  /* 1. Само правило. */
  ok('завершён 3/8 = 100', percent(completed)===100, String(percent(completed)));
  ok('завершён без ответов = 100', percent(completedEmpty)===100, String(percent(completedEmpty)));
  ok('активный 3/8 = 37–38', percent(active)>=37&&percent(active)<=38, String(percent(active)));
  ok('ноль ответов = 0', percent(fresh)===0, String(percent(fresh)));
  ok('completedAt без statusCode = 100', percent(byCompletedAt)===100, String(percent(byCompletedAt)));
  ok('completionPercent сервера — приоритет', percent(serverValue)===42, String(percent(serverValue)));
  ok('без ответов серверный процент не спасает', percent(serverEmpty)===0, String(percent(serverEmpty)));
  ok('пустой вход = 0', percent(null)===0&&percent(undefined)===0&&percent({})===0,
    [percent(null),percent(undefined),percent({})].join('/'));

  /* 2. Карточка опроса и журнал: факт ответов, без процента и полоски. */
  const factOf=(node)=>{
    const fact=node.querySelector('.hd-patient-survey-fact, .hd-journal-fact');
    return fact?fact.textContent.trim():'';
  };
  const card=hdPatientSurveyCard(completed);
  const cardActive=hdPatientSurveyCard(active);
  const row=hdPatientJournalRow(active);
  ok('карточка: «Отвечено 3 из 8»', factOf(card)==='Отвечено 3 из 8', factOf(card));
  ok('карточка: процента нет', card.textContent.indexOf('%')<0, card.textContent.trim());
  ok('карточка: полоски заполненности нет',
    !card.querySelector('.hd-patient-survey-progress i')&&!card.querySelector('.hd-patient-survey-score'));
  ok('журнал: «Отвечено 3 из 8»', factOf(row)==='Отвечено 3 из 8', factOf(row));
  ok('журнал: процента и полоски нет',
    row.textContent.indexOf('%')<0&&!row.querySelector('.hd-patient-survey-progress i'));
  ok('журнал: aria-подпись — про ответы', /отвечено 3 из 8 вопросов/.test(row.getAttribute('aria-label')||''),
    row.getAttribute('aria-label')||'');

  /* 3. Группа опросов: суммарный факт ответов. */
  const group=(items)=>hdPatientGroupSurveys(items)[0];
  const groupCard=(items)=>hdPatientSurveyGroupCard(group(items));
  const singleGroup=groupCard([completed]);
  const mixedGroup=groupCard([active,completed]);
  ok('группа из одного: «Отвечено 3 из 8»', factOf(singleGroup)==='Отвечено 3 из 8', factOf(singleGroup));
  ok('группа: «Отвечено 6 из 16»', factOf(mixedGroup)==='Отвечено 6 из 16', factOf(mixedGroup));
  ok('группа: процента нет', mixedGroup.textContent.indexOf('%')<0, mixedGroup.textContent.trim());
  ok('группа: aria-подпись — про ответы',
    /Отвечено 6 из 16/.test(mixedGroup.getAttribute('aria-label')||''), mixedGroup.getAttribute('aria-label')||'');
  ok('«средняя заполненность» удалена из кода',
    typeof hdPatientSurveyAverageFill==='undefined');

  /* 4. График: ось — ответы, а не проценты. */
  const chart=(items)=>{
    const wrap=document.createElement('div');
    wrap.innerHTML=hdPatientChart(items);
    return wrap;
  };
  const singleChart=chart([completed]);
  ok('график: одно прохождение — факт «3 из 8»', singleChart.textContent.indexOf('3 из 8')>=0,
    singleChart.textContent.trim());
  const multi=chart([active,completed]);
  const dots=[].slice.call(multi.querySelectorAll('.hd-patient-chart-dot'))
    .map((node)=>Number(node.getAttribute('cy')));
  const aria=(multi.querySelector('svg')||{}).getAttribute
    ? multi.querySelector('svg').getAttribute('aria-label') : '';
  ok('график: две точки динамики', dots.length===2, String(dots.length));
  ok('график: без процентов в тексте и подписи', multi.textContent.indexOf('%')<0, multi.textContent.trim());
  ok('график: aria-подпись «Ответы по прохождениям опроса»',
    aria==='Ответы по прохождениям опроса', aria);

  return {
    failures,
    values:{
      completed:percent(completed),active:percent(active),fresh:percent(fresh),
      byCompletedAt:percent(byCompletedAt),serverValue:percent(serverValue),
      serverEmpty:percent(serverEmpty)
    },
    ui:{
      cardFact:factOf(card),cardActiveFact:factOf(cardActive),journalFact:factOf(row),
      groupSingleFact:factOf(singleGroup),groupMixedFact:factOf(mixedGroup),
      chartDots:dots,chartAria:aria
    }
  };
})()`;

function fail(message) {
    console.error('ОШИБКА:', message);
    process.exitCode = 1;
}

async function main() {
    if (!fs.existsSync(CHROME)) throw new Error('Не найден Chrome: ' + CHROME);
    const { server, port } = await startServer();
    const base = `http://127.0.0.1:${port}`;
    const profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-completion-check-'));
    const chrome = spawn(CHROME, [
        '--headless=new', '--remote-debugging-port=' + CDP_PORT, '--user-data-dir=' + profileDir,
        '--no-first-run', '--no-default-browser-check', '--disable-extensions',
        '--disable-background-networking', '--hide-scrollbars', '--force-color-profile=srgb',
        'about:blank'
    ], { stdio: 'ignore' });

    let cdp;
    try {
        const version = await waitHttp(`http://127.0.0.1:${CDP_PORT}/json/version`);
        const ws = new WebSocket(version.webSocketDebuggerUrl);
        await new Promise((resolve, reject) => {
            ws.onopen = resolve;
            ws.onerror = () => reject(new Error('не удалось подключиться к Chrome'));
        });
        cdp = new Cdp(ws);
        const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
        const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
        const send = (method, params) => cdp.send(method, params, sessionId);

        const pageErrors = [];
        cdp.listeners.push({
            method: 'Runtime.exceptionThrown', sessionId,
            resolve: (params) => pageErrors.push('исключение: ' + (params.exceptionDetails.text || ''))
        });
        cdp.listeners.push({
            method: 'Runtime.consoleAPICalled', sessionId,
            resolve: (params) => {
                if (params.type === 'error') {
                    pageErrors.push('console.error: ' + (params.args || []).map((arg) => arg.value).join(' '));
                }
            }
        });

        await send('Page.enable');
        await send('Runtime.enable');

        const evaluate = async (expression) => {
            const result = await send('Runtime.evaluate', {
                expression, returnByValue: true, awaitPromise: true
            });
            if (result.exceptionDetails) {
                throw new Error('ошибка на странице: ' + JSON.stringify(result.exceptionDetails.text));
            }
            return result.result.value;
        };

        await send('Page.addScriptToEvaluateOnNewDocument', { source: boot(base) });
        const loaded = new Promise((resolve) => {
            cdp.listeners.push({ method: 'Page.loadEventFired', sessionId, resolve });
        });
        await send('Page.navigate', { url: base + '/analytics.html' });
        await loaded;

        let ready = false;
        for (let i = 0; i < 100; i += 1) {
            ready = await evaluate("typeof hdSurveyCompletionPercent==='function'"
                + "&& typeof hdPatientSurveyCard==='function'"
                + "&& typeof hdPatientJournalRow==='function'");
            if (ready) break;
            await sleep(80);
        }
        if (!ready) throw new Error('на странице нет функций кабинета аналитика');
        await sleep(300);

        const report = await evaluate(probe);
        report.pageErrors = pageErrors;
        console.log(JSON.stringify(report, null, 2));
        if (report.failures.length) {
            fail('провалено проверок: ' + report.failures.length + ' — ' + report.failures.join('; '));
        }
        if (pageErrors.length) {
            fail('ошибки страницы: ' + pageErrors.join('; '));
        }
    } finally {
        if (cdp) {
            try { cdp.ws.close(); } catch { /* уже закрыт */ }
        }
        chrome.kill();
        await sleep(300);
        try { fs.rmSync(profileDir, { recursive: true, force: true }); } catch { /* занят */ }
        await new Promise((resolve) => server.close(resolve));
    }
}

main().catch((error) => fail(error.message));
