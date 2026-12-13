/* Проверка экрана «Инструкция» кабинета аналитика в настоящем браузере.
   Headless Chrome + CDP, тот же вход, что у tools/analytics-guide-shots.mjs
   (сессия в sessionStorage, /api/** подменяется через Fetch).

   1. 1440 px, RU: все снимки инструкции загружены (naturalWidth > 0),
      FAQ раскрывается кликом, горизонтального скролла нет.
   2. EN: в панели инструкции не остаётся кириллицы (текст и alt).
   3. Тёмная тема: панель и карточки FAQ действительно тёмные.
   4. 1024 и 390 px: нет горизонтального скролла, снимки не шире колонки.
   5. Скриншоты для глаз — в tools/_shots_check/.

   Запуск: node tools/analytics-guide-check.mjs */

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const outDir = path.join(here, '_shots_check');
const CHROME = process.env.HD_CHROME || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const PORT = Number(process.env.HD_CDP_PORT || 9334);
const BASE = process.env.HD_SITE || 'http://127.0.0.1:8765';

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

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

const patients = [
    { patientId: 'p1', displayName: 'Анна Соколова', email: 'a.sokolova@mail.ru', total: 28, completed: 25, lastSurveyTitle: 'Дневник головной боли', lastSurveyStatusCode: 'completed', lastActivityAt: new Date().toISOString(), addedAt: new Date().toISOString() },
    { patientId: 'p2', displayName: 'Дмитрий Кузнецов', email: 'd.kuznetsov@yandex.ru', total: 12, completed: 9, lastSurveyTitle: 'Опросник тревоги GAD-7', lastSurveyStatusCode: 'partial', lastActivityAt: new Date().toISOString(), addedAt: new Date().toISOString() }
];
const history = [
    { type: 'patient_added', at: new Date().toISOString(), patient: { displayName: 'Ольга Никитина' }, details: {} },
    { type: 'survey_completed', at: new Date().toISOString(), patient: { displayName: 'Мария Лебедева' }, details: { surveyTitle: 'Дневник сна' } }
];

function apiBody(url) {
    const pathname = new URL(url).pathname;
    if (pathname === '/api/clinician/patients') return patients;
    if (pathname === '/api/clinician/patients/all') return patients;
    if (pathname === '/api/clinician/patients/removed') return [];
    if (pathname === '/api/clinician/history') return history;
    if (pathname === '/api/clinician/profile') return { firstName: 'Анна', lastName: 'Петрова', email: 'a.petrova@clinic.ru' };
    return [];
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

const panelProbe = `(function(){  const panel=document.getElementById('hdProfilePanelInstructions');
  if(!panel) return {error:'нет панели инструкции'};
  const imgs=[].slice.call(panel.querySelectorAll('img'));
  const cyr=/[\\u0400-\\u04FF]/;
  const bad=[];
  const walker=document.createTreeWalker(panel,NodeFilter.SHOW_TEXT,null);
  let node;
  while((node=walker.nextNode())){
    if(node.parentNode&&/^(SCRIPT|STYLE)$/.test(node.parentNode.tagName)) continue;
    if(cyr.test(node.nodeValue||'')) bad.push(node.nodeValue.trim().slice(0,60));
  }
  const badAlt=[];
  [].slice.call(panel.querySelectorAll('[alt]')).forEach(el=>{
    if(cyr.test(el.getAttribute('alt')||'')) badAlt.push(el.getAttribute('alt').slice(0,60));
  });
  return {
    imgs: imgs.map(img=>({src:img.getAttribute('src'),complete:img.complete,nw:img.naturalWidth,nh:img.naturalHeight,
        w:img.getAttribute('width'),h:img.getAttribute('height'),loading:img.getAttribute('loading')})),
    faqItems: panel.querySelectorAll('details').length,
    cyrillicTexts: bad,
    cyrillicAlts: badAlt,
    panelWidth: panel.getBoundingClientRect().width,
    docScrollWidth: document.documentElement.scrollWidth,
    docClientWidth: document.documentElement.clientWidth,
    shellScrollWidth: document.getElementById('analyticsScreen').scrollWidth,
    shellClientWidth: document.getElementById('analyticsScreen').clientWidth,
    innerWidth: innerWidth
  };
})()`;

async function main() {
    if (!fs.existsSync(CHROME)) throw new Error('Не найден Chrome: ' + CHROME);
    fs.mkdirSync(outDir, { recursive: true });
    const profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-guide-check-'));
    const chrome = spawn(CHROME, [
        '--headless=new', '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
        '--no-first-run', '--no-default-browser-check', '--disable-extensions',
        '--disable-background-networking', '--hide-scrollbars', '--force-color-profile=srgb',
        'about:blank'
    ], { stdio: 'ignore' });

    let cdp;
    let evaluate;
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
                send('Fetch.fulfillRequest', {
                    requestId: params.requestId, responseCode: 200, responsePhrase: 'OK',
                    responseHeaders: [{ name: 'Content-Type', value: 'application/json; charset=utf-8' }],
                    body: Buffer.from(JSON.stringify(apiBody(url)), 'utf8').toString('base64')
                }).catch(() => {});
            }
        });

        await send('Page.enable');
        await send('Runtime.enable');
        await send('Fetch.enable', { patterns: [{ urlPattern: '*://127.0.0.1:8765/api/*', requestStage: 'Request' }] });

        evaluate = async expression => {
            const result = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
            if (result.exceptionDetails) throw new Error('ошибка на странице: ' + JSON.stringify(result.exceptionDetails.text));
            return result.result.value;
        };

        const openPage = async (theme, lang, width, height, dsf = 1) => {
            await send('Emulation.setDeviceMetricsOverride', {
                width, height, deviceScaleFactor: dsf, mobile: width < 600,
                screenWidth: width, screenHeight: height
            });
            await send('Page.addScriptToEvaluateOnNewDocument', { source: boot(theme, lang) });
            const loaded = new Promise(resolve => cdp.listeners.push({ method: 'Page.loadEventFired', sessionId, resolve }));
            await send('Page.navigate', { url: BASE + '/analytics.html' });
            await loaded;
            for (let i = 0; i < 60; i += 1) {
                const ready = await evaluate("!!document.getElementById('hdHomeKpiPatients') && document.getElementById('hdHomeKpiPatients').textContent.trim() !== '—'");
                if (ready) break;
                await sleep(150);
            }
            await evaluate("hdCabinetGo('instructions')");
            await sleep(400);
            /* loading="lazy" грузит снимки по мере появления в окне, поэтому
               панель прокручивается до конца и обратно — иначе naturalWidth
               у нижних снимков честно равен нулю. */
            await evaluate(`(async function(){
              const shell=document.getElementById('analyticsScreen');
              const step=Math.max(200,shell.clientHeight-100);
              for(let top=0;top<=shell.scrollHeight;top+=step){
                shell.scrollTop=top;
                await new Promise(res=>setTimeout(res,60));
              }
              shell.scrollTop=shell.scrollHeight;
              await new Promise(res=>setTimeout(res,120));
              shell.scrollTop=0;
              return shell.scrollHeight;
            })()`);
            await sleep(500);
        };

        const report = {};

        /* 1. 1440, RU, светлая тема. */
        await openPage('light', 'ru', 1440, 1600);
        let probe = await evaluate(panelProbe);
        const faqAfterClick = await evaluate(`(function(){
          const item=document.querySelector('#hdProfilePanelInstructions details');
          if(!item) return {error:'нет details'};
          const before=item.open;
          item.querySelector('summary').click();
          const opened=item.open;
          item.querySelector('summary').click();
          return {before, opened, closedAgain:!item.open};
        })()`);
        const cyrRu = probe.cyrillicTexts.length;
        report.ru1440 = {
            images: probe.imgs.length,
            imagesLoaded: probe.imgs.filter(img => img.complete && img.nw > 0).length,
            imageSizes: probe.imgs.map(img => img.nw + 'x' + img.nh),
            lazyAndSize: probe.imgs.every(img => img.loading === 'lazy' && Number(img.w) > 0 && Number(img.h) > 0),
            faqItems: probe.faqItems,
            faq: faqAfterClick,
            cyrillicAfterRu: cyrRu,
            noHorizontalScroll: probe.docScrollWidth <= probe.docClientWidth && probe.shellScrollWidth <= probe.shellClientWidth,
            panelWidth: Math.round(probe.panelWidth)
        };
        await captureChunks(send, 'ru-1440', 1600, 6);

        /* 2. EN. */
        await openPage('light', 'en', 1440, 1600);
        probe = await evaluate(panelProbe);
        report.en1440 = {
            htmlLang: await evaluate('document.documentElement.lang'),
            cyrillicTexts: probe.cyrillicTexts,
            cyrillicAlts: probe.cyrillicAlts,
            imagesLoaded: probe.imgs.filter(img => img.complete && img.nw > 0).length,
            sample: await evaluate("document.querySelector('#hdProfilePanelInstructions h3').textContent")
        };
        await captureChunks(send, 'en-1440', 1200, 1);

        /* 3. Тёмная тема. */
        await openPage('dark', 'ru', 1440, 1600);
        report.dark = await evaluate(`(function(){
          const panel=document.querySelector('#hdProfilePanelInstructions .hd-cab-panel');
          const item=document.querySelector('#hdProfilePanelInstructions details');
          item.open=true;
          const card=getComputedStyle(panel);
          const faq=getComputedStyle(item);
          const text=getComputedStyle(document.querySelector('#hdProfilePanelInstructions .hd-guide-text'));
          const theme=document.documentElement.getAttribute('data-hd-theme');
          const dark=(rgb)=>{const m=/rgba?\\((\\d+), (\\d+), (\\d+)/.exec(rgb); if(!m) return null;
            return (Number(m[1])+Number(m[2])+Number(m[3]))/3 < 90;};
          return {theme, panelBg:card.backgroundColor, panelDark:dark(card.backgroundColor),
            faqBg:faq.backgroundColor, faqDark:dark(faq.backgroundColor),
            textColor:text.color};
        })()`);
        await captureChunks(send, 'dark-1440', 1000, 8);

        /* 4. 1024 и 390. */
        for (const width of [1024, 390]) {
            await openPage('light', 'ru', width, 1200, 1);
            probe = await evaluate(panelProbe);
            const imgsFit = await evaluate(`(function(){
              const panel=document.getElementById('hdProfilePanelInstructions');
              const col=panel.getBoundingClientRect().width;
              const wide=[].slice.call(panel.querySelectorAll('img')).filter(img=>img.getBoundingClientRect().width>col+1).length;
              return {wide, col:Math.round(col)};
            })()`);
            report['w' + width] = {
                imagesLoaded: probe.imgs.filter(img => img.complete && img.nw > 0).length,
                noHorizontalScroll: probe.docScrollWidth <= probe.docClientWidth && probe.shellScrollWidth <= probe.shellClientWidth,
                docScrollWidth: probe.docScrollWidth,
                docClientWidth: probe.docClientWidth,
                imageWiderThanColumn: imgsFit.wide,
                column: imgsFit.col
            };
            await captureChunks(send, 'ru-' + width, width === 390 ? 2400 : 1600, 1);
        }

        console.log(JSON.stringify(report, null, 2));
    } finally {
        if (cdp) { try { cdp.ws.close(); } catch (error) { /* закрыт */ } }
        chrome.kill();
        await sleep(300);
        try { fs.rmSync(profileDir, { recursive: true, force: true }); } catch (error) { /* занят */ }
    }

    /* Кусок панели инструкции: прокручиваем #analyticsScreen и снимаем окно. */
    async function captureChunks(send, name, viewportHeight, count = 3) {
        const scrollable = await evaluate("(function(){const s=document.getElementById('analyticsScreen');return {h:s.clientHeight, sh:s.scrollHeight};})()");
        const step = Math.max(200, scrollable.h - 120);
        for (let index = 0; index < count; index += 1) {
            const max = Math.max(0, scrollable.sh - scrollable.h);
            const actual = Math.min(index * step, max);
            await evaluate(`(function(){const s=document.getElementById('analyticsScreen');s.scrollTop=${actual};return s.scrollTop;})()`);
            await sleep(180);
            const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false, fromSurface: true });
            fs.writeFileSync(path.join(outDir, name + '-' + index + '.png'), Buffer.from(shot.data, 'base64'));
            if (actual >= max) break;
        }
        await evaluate("(function(){const s=document.getElementById('analyticsScreen');s.scrollTop=0;return 0;})()");
    }
}

main().catch(error => {
    console.error('ОШИБКА:', error.message);
    process.exitCode = 1;
});
