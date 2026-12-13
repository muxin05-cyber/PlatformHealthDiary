#!/usr/bin/env node
/**
 * perf-audit.mjs — замер загрузки страниц HealthDiary_Constructor через headless
 * Chrome + CDP (без puppeteer: только встроенный WebSocket Node 22+).
 *
 * Запуск (сервер должен быть уже поднят):
 *   node tools/perf-audit.mjs --out _perf/before.json --profiles desktop,slow --runs 3
 *
 * Что собирает на каждую навигацию:
 *   - DCL / load / FCP / LCP / CLS / TBT-подобная сумма long tasks
 *   - все ресурсы: url, тип, байты (transfer/encoded/decoded), длительность, старт
 *   - ошибки консоли и необработанные исключения
 *   - CDP Performance.getMetrics (ScriptDuration, TaskDuration, LayoutDuration)
 *
 * Ничего не меняет в проекте: только читает страницы.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const CHROME =
  process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const BASE = process.env.BASE || 'http://127.0.0.1:8765';
const DEBUG_PORT = Number(process.env.CDP_PORT || 9333);

const args = process.argv.slice(2);
const arg = (name, def) => {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};

const OUT = arg('out', '_perf/run.json');
const MODE = arg('mode', 'load'); // load — метрики загрузки; interact — стоимость взаимодействий
const SEED_FILE = arg('seed', '');
const PAGES = arg(
  'pages',
  'index.html,login.html,dashboard.html,analytics.html,create.html,builder.html,admin.html',
).split(',');
const RUNS = Number(arg('runs', '3'));
const PROFILE_NAMES = arg('profiles', 'desktop,slow,slow6').split(',');

const PROFILES = {
  desktop: { cpu: 1, net: null, label: 'desktop (без throttling)' },
  slow: {
    cpu: 4,
    net: { offline: false, latency: 150, downloadThroughput: 200_000, uploadThroughput: 93_750 },
    label: 'Slow 4G + CPU x4',
  },
  slow6: {
    cpu: 6,
    net: { offline: false, latency: 150, downloadThroughput: 200_000, uploadThroughput: 93_750 },
    label: 'Slow 4G + CPU x6',
  },
};

/* ------------------------------------------------------------------ CDP -- */
class CDP {
  constructor(ws) {
    this.ws = ws;
    this.id = 0;
    this.pending = new Map();
    this.handlers = new Map();
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(`${msg.error.message} (${JSON.stringify(msg.error.data || '')})`));
        else resolve(msg.result);
        return;
      }
      if (msg.method) {
        const list = this.handlers.get(msg.method) || [];
        for (const fn of list) fn(msg.params, msg.sessionId);
      }
    });
  }
  static async connect(url) {
    const ws = new WebSocket(url);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve, { once: true });
      ws.addEventListener('error', (e) => reject(new Error(`ws error: ${e.message || 'unknown'}`)), {
        once: true,
      });
    });
    return new CDP(ws);
  }
  send(method, params = {}, sessionId) {
    const id = ++this.id;
    const payload = { id, method, params };
    if (sessionId) payload.sessionId = sessionId;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify(payload));
    });
  }
  on(method, fn) {
    if (!this.handlers.has(method)) this.handlers.set(method, []);
    this.handlers.get(method).push(fn);
  }
  waitEvent(method, sessionId, timeoutMs = 60_000) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`timeout waiting ${method}`)), timeoutMs);
      const fn = (params, sid) => {
        if (sessionId && sid !== sessionId) return;
        clearTimeout(timer);
        const list = this.handlers.get(method) || [];
        const idx = list.indexOf(fn);
        if (idx >= 0) list.splice(idx, 1);
        resolve(params);
      };
      this.on(method, fn);
    });
  }
}

/* ------------------------------------------------------------ injected -- */
const INSTRUMENT = `
window.__hdperf = { lcp: [], longtasks: [], cls: 0 };
try {
  new PerformanceObserver(function (list) {
    var es = list.getEntries();
    for (var i = 0; i < es.length; i++) {
      var e = es[i];
      window.__hdperf.lcp.push({ t: e.startTime, size: e.size, url: e.url || '', el: e.element ? (e.element.tagName || '') : '' });
    }
  }).observe({ type: 'largest-contentful-paint', buffered: true });
} catch (e) {}
try {
  new PerformanceObserver(function (list) {
    var es = list.getEntries();
    for (var i = 0; i < es.length; i++) {
      var e = es[i];
      window.__hdperf.longtasks.push({ start: e.startTime, dur: e.duration, name: e.name });
    }
  }).observe({ type: 'longtask', buffered: true });
} catch (e) {}
try {
  new PerformanceObserver(function (list) {
    var es = list.getEntries();
    for (var i = 0; i < es.length; i++) { if (!es[i].hadRecentInput) window.__hdperf.cls += es[i].value; }
  }).observe({ type: 'layout-shift', buffered: true });
} catch (e) {}
`;

const COLLECT = `(() => {
  const nav = performance.getEntriesByType('navigation')[0] || null;
  const paints = {};
  for (const p of performance.getEntriesByType('paint')) paints[p.name] = p.startTime;
  const res = performance.getEntriesByType('resource').map(r => ({
    name: r.name,
    type: r.initiatorType,
    start: Math.round(r.startTime * 10) / 10,
    end: Math.round(r.responseEnd * 10) / 10,
    dur: Math.round(r.duration * 10) / 10,
    transfer: r.transferSize || 0,
    encoded: r.encodedBodySize || 0,
    decoded: r.decodedBodySize || 0
  }));
  const perf = window.__hdperf || { lcp: [], longtasks: [], cls: 0 };
  const lcp = perf.lcp.length ? perf.lcp[perf.lcp.length - 1] : null;
  const lts = perf.longtasks || [];
  return {
    dcl: nav ? Math.round(nav.domContentLoadedEventEnd * 10) / 10 : null,
    dclStart: nav ? Math.round(nav.domContentLoadedEventStart * 10) / 10 : null,
    load: nav ? Math.round(nav.loadEventEnd * 10) / 10 : null,
    responseStart: nav ? Math.round(nav.responseStart * 10) / 10 : null,
    responseEnd: nav ? Math.round(nav.responseEnd * 10) / 10 : null,
    domInteractive: nav ? Math.round(nav.domInteractive * 10) / 10 : null,
    fp: paints['first-paint'] != null ? Math.round(paints['first-paint'] * 10) / 10 : null,
    fcp: paints['first-contentful-paint'] != null ? Math.round(paints['first-contentful-paint'] * 10) / 10 : null,
    lcp: lcp ? Math.round(lcp.t * 10) / 10 : null,
    lcpUrl: lcp ? lcp.url : '',
    lcpSize: lcp ? lcp.size : 0,
    cls: Math.round((perf.cls || 0) * 1000) / 1000,
    longTasks: lts.length,
    longTaskTotal: Math.round(lts.reduce((s, e) => s + e.dur, 0) * 10) / 10,
    longestTask: lts.length ? Math.round(Math.max(...lts.map(e => e.dur)) * 10) / 10 : 0,
    longTasksList: lts.slice(0, 40).map(e => ({ start: Math.round(e.start), dur: Math.round(e.dur) })),
    resources: res,
    readyState: document.readyState
  };
})()`;

/* ----------------------------------------------------------------- main -- */
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/* Форма ответа Runtime.evaluate отличается между сборками CDP: иногда значение
   лежит в msg.result.value, иногда в msg.result.result.value. Берём первое, что
   действительно содержит value, иначе метрики молча остаются пустыми. */
function evalValue(response) {
  if (!response) return undefined;
  if (response.result && response.result.value !== undefined) return response.result.value;
  if (response.value !== undefined) return response.value;
  return undefined;
}

async function getJson(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`${url} → ${res.status}`);
  return res.json();
}

async function launchChrome() {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-perf-'));
  const proc = spawn(
    CHROME,
    [
      '--headless=new',
      '--disable-gpu',
      '--no-first-run',
      '--no-default-browser-check',
      '--disable-extensions',
      '--disable-background-networking',
      '--disable-sync',
      '--disable-translate',
      '--hide-scrollbars',
      '--mute-audio',
      '--window-size=1366,900',
      `--user-data-dir=${profile}`,
      `--remote-debugging-port=${DEBUG_PORT}`,
      'about:blank',
    ],
    { stdio: 'ignore' },
  );
  let version = null;
  for (let i = 0; i < 100; i++) {
    try {
      version = await getJson(`http://127.0.0.1:${DEBUG_PORT}/json/version`);
      break;
    } catch {
      await sleep(150);
    }
  }
  if (!version) {
    proc.kill();
    throw new Error('headless Chrome не поднялся на порту ' + DEBUG_PORT);
  }
  return { proc, version, profile };
}

function seedSource(seed, page) {
  if (!seed) return '';
  const role = (seed.roleFor && seed.roleFor[page]) || seed.role || 'creator';
  const auth = { role, email: 'perf@healthdiary.local', name: 'Perf Test', loginAt: new Date(0).toISOString() };
  const session = Object.assign({ healthdiary_auth_v1: JSON.stringify(auth), healthdiary_role: role }, seed.sessionStorage || {});
  const local = seed.localStorage || {};
  return `(() => {
  try {
    const S = ${JSON.stringify(session)};
    for (const k of Object.keys(S)) sessionStorage.setItem(k, S[k]);
    const L = ${JSON.stringify(local)};
    for (const k of Object.keys(L)) localStorage.setItem(k, typeof L[k] === 'string' ? L[k] : JSON.stringify(L[k]));
  } catch (e) { console.error('seed failed', e && e.message); }
})();`;
}

/* Открывает страницу в отдельной вкладке в заданном профиле (CPU/сеть) и ждёт load.
   Возвращает живой таргет: и режим загрузки, и режим интерактивности работают
   с одной и той же подготовкой, чтобы цифры были сопоставимы. */
async function openPage(cdp, profileName, page, browserSession, seed) {
  const cfg = PROFILES[profileName];
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' }, browserSession);
  const { sessionId } = await cdp.send(
    'Target.attachToTarget',
    { targetId, flatten: true },
    browserSession,
  );
  const errors = [];
  const requests = new Map();
  const failed = [];
  {
    await Promise.all([
      cdp.send('Page.enable', {}, sessionId),
      cdp.send('Network.enable', {}, sessionId),
      cdp.send('Runtime.enable', {}, sessionId),
      cdp.send('Log.enable', {}, sessionId),
      cdp.send('Performance.enable', {}, sessionId),
    ]);
    await cdp.send('Network.setCacheDisabled', { cacheDisabled: true }, sessionId);
    await cdp.send(
      'Emulation.setDeviceMetricsOverride',
      { width: 1366, height: 900, deviceScaleFactor: 1, mobile: false },
      sessionId,
    );
    await cdp.send(
      'Emulation.setCPUThrottlingRate',
      { rate: cfg.cpu },
      sessionId,
    );
    if (cfg.net) await cdp.send('Network.emulateNetworkConditions', cfg.net, sessionId);
    else
      await cdp.send(
        'Network.emulateNetworkConditions',
        { offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1 },
        sessionId,
      );
    await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: INSTRUMENT }, sessionId);
    const seedCode = seedSource(seed, page);
    if (seedCode)
      await cdp.send('Page.addScriptToEvaluateOnNewDocument', { source: seedCode }, sessionId);

    cdp.on('Runtime.exceptionThrown', (p, sid) => {
      if (sid !== sessionId) return;
      const d = p.exceptionDetails || {};
      errors.push(
        `exception: ${d.text || ''} ${d.exception ? d.exception.description || d.exception.value : ''}`
          .replace(/\s+/g, ' ')
          .slice(0, 300),
      );
    });
    cdp.on('Runtime.consoleAPICalled', (p, sid) => {
      if (sid !== sessionId) return;
      if (p.type !== 'error' && p.type !== 'assert') return;
      const text = (p.args || [])
        .map((a) => a.description || a.value || a.type || '')
        .join(' ')
        .replace(/\s+/g, ' ')
        .slice(0, 300);
      errors.push(`console.${p.type}: ${text}`);
    });
    cdp.on('Log.entryAdded', (p, sid) => {
      if (sid !== sessionId) return;
      const e = p.entry || {};
      if (e.level !== 'error') return;
      errors.push(`log: ${(e.text || '').replace(/\s+/g, ' ').slice(0, 300)}`);
    });
    cdp.on('Network.responseReceived', (p, sid) => {
      if (sid !== sessionId) return;
      const r = p.response || {};
      requests.set(p.requestId, { url: r.url, status: r.status, mime: r.mimeType, fromDisk: r.fromDiskCache });
    });
    cdp.on('Network.loadingFailed', (p, sid) => {
      if (sid !== sessionId) return;
      const req = requests.get(p.requestId);
      if (/ERR_ABORTED/.test(p.errorText || '')) return;
      failed.push({ url: req ? req.url : '(unknown)', errorText: p.errorText || '' });
    });

    const url = `${BASE}/${page}`;
    await cdp.send('Page.navigate', { url }, sessionId);
    // ждём load (или таймаут), затем даём странице дорисоваться
    const deadline = Date.now() + 90_000;
    let loaded = false;
    while (Date.now() < deadline) {
      await sleep(200);
      try {
        const probe = await cdp.send(
          'Runtime.evaluate',
          {
            expression:
              '(document.readyState === "complete") && (performance.getEntriesByType("navigation")[0]||{}).loadEventEnd > 0',
            returnByValue: true,
          },
          sessionId,
        );
        if (evalValue(probe)) {
          loaded = true;
          break;
        }
      } catch {
        /* страница ещё грузится */
      }
    }
    if (!loaded) errors.push('таймаут ожидания load');
    await sleep(2500);
  }
  return { sessionId, targetId, errors, requests, failed };
}

function closePage(cdp, targetId, browserSession) {
  cdp.send('Target.closeTarget', { targetId }, browserSession).catch(() => {});
}

async function runOnce(cdp, profileName, page, browserSession, seed) {
  const opened = await openPage(cdp, profileName, page, browserSession, seed);
  const { sessionId, targetId, errors, requests, failed } = opened;
  try {
    const collected = await cdp.send(
      'Runtime.evaluate',
      { expression: COLLECT, returnByValue: true, awaitPromise: false },
      sessionId,
    );
    const metricsRaw = await cdp.send('Performance.getMetrics', {}, sessionId);
    const metrics = {};
    for (const m of metricsRaw.metrics || []) metrics[m.name] = Math.round(m.value * 1000) / 1000;
    const data = evalValue(collected) || {};
    const bad = [...requests.values()].filter((r) => r.status >= 400);
    for (const b of bad) errors.push(`HTTP ${b.status}: ${b.url}`);
    for (const f of failed) errors.push(`network: ${f.errorText} ${f.url}`);
    return {
      page,
      profile: profileName,
      title: await (async () => {
        const t = await cdp.send('Runtime.evaluate', { expression: 'document.title', returnByValue: true }, sessionId);
        return evalValue(t);
      })(),
      ...data,
      scriptDuration: metrics.ScriptDuration ?? null,
      taskDuration: metrics.TaskDuration ?? null,
      layoutDuration: metrics.LayoutDuration ?? null,
      recalcStyleDuration: metrics.RecalcStyleDuration ?? null,
      layoutCount: metrics.LayoutCount ?? null,
      recalcStyleCount: metrics.RecalcStyleCount ?? null,
      errors,
      requestCount: requests.size,
    };
  } finally {
    closePage(cdp, targetId, browserSession);
  }
}

const median = (arr) => {
  const a = arr.filter((v) => typeof v === 'number' && Number.isFinite(v)).sort((x, y) => x - y);
  if (!a.length) return null;
  const mid = Math.floor(a.length / 2);
  return a.length % 2 ? a[mid] : Math.round(((a[mid - 1] + a[mid]) / 2) * 10) / 10;
};

function summarizeRun(run) {
  const byType = {};
  for (const r of run.resources) {
    const t = r.type || 'other';
    byType[t] = byType[t] || { count: 0, bytes: 0 };
    byType[t].count++;
    byType[t].bytes += r.transfer || r.encoded || 0;
  }
  const css = run.resources.filter((r) => r.name.endsWith('.css') || r.type === 'css').sort((a, b) => a.start - b.start);
  return { byType, css };
}

function summarizeProfile(runs) {
  const numeric = [
    'fp', 'fcp', 'lcp', 'dcl', 'load', 'domInteractive', 'responseStart', 'responseEnd',
    'longTasks', 'longTaskTotal', 'longestTask', 'cls', 'scriptDuration', 'taskDuration',
    'layoutDuration', 'recalcStyleDuration', 'requestCount',
  ];
  const out = { runs: runs.length, metrics: {}, bytes: {}, counts: {}, errors: [], lcpUrls: [] };
  for (const key of numeric) out.metrics[key] = median(runs.map((r) => r[key]));
  // байты и количество по типам — по медианному прогону (объём почти детерминирован)
  const sizes = runs.map((r) => {
    const s = summarizeRun(r);
    return {
      byType: s.byType,
      total: r.resources.reduce((acc, x) => acc + (x.transfer || x.encoded || 0), 0),
      decoded: r.resources.reduce((acc, x) => acc + (x.decoded || 0), 0),
    };
  });
  const pick = sizes.slice().sort((a, b) => a.total - b.total)[Math.floor(sizes.length / 2)];
  out.bytes.total = pick.total;
  out.bytes.decoded = pick.decoded;
  out.bytes.byType = pick.byType;
  const errSet = new Set();
  for (const r of runs) for (const e of r.errors) errSet.add(e);
  out.errors = [...errSet];
  out.lcpUrls = [...new Set(runs.map((r) => r.lcpUrl).filter(Boolean))];
  out.cssChain = runs.map((r) =>
    summarizeRun(r).css.map((c) => `${c.name.split('/').pop()}@${c.start}-${c.end}`),
  )[0];
  return out;
}

/* ---------------------------------------------- стоимость взаимодействий -- */
/* Режим --mode interact: страница уже загружена, дальше меряем не загрузку, а
   действия пользователя (drag, zoom, прокрутка, вкладки, ввод, диалог).
   Внутри страницы: PerformanceObserver(longtask) + кадры rAF между событиями;
   снаружи: дельты CDP Performance.getMetrics (ScriptDuration, LayoutCount,
   RecalcStyleCount и их длительности). */
const INSTALL_M = `
window.__hdM = window.__hdM || (function(){
  var lt = [];
  try {
    new PerformanceObserver(function(list){
      var es = list.getEntries();
      for (var i = 0; i < es.length; i++) lt.push({ t: es[i].startTime, d: es[i].duration });
    }).observe({ type: 'longtask' });
  } catch (e) {}
  return {
    mark: function(){ return { t: performance.now(), i: lt.length }; },
    since: function(m){
      var s = lt.slice(m.i), tot = 0, mx = 0;
      for (var k = 0; k < s.length; k++) { tot += s[k].d; if (s[k].d > mx) mx = s[k].d; }
      return { tasks: s.length, total: Math.round(tot * 10) / 10, max: Math.round(mx * 10) / 10 };
    }
  };
})();
window.__hdA = window.__hdA || {
  fire: function(target, type, x, y, extra){
    var init = { bubbles: true, cancelable: true, clientX: x || 0, clientY: y || 0, button: 0, view: window };
    if (extra) for (var k in extra) init[k] = extra[k];
    target.dispatchEvent(type === 'wheel' ? new WheelEvent('wheel', init) : new MouseEvent(type, init));
    return true;
  },
  type: function(el, value, count){
    var n = Math.min(count || 1, String(value).length || 1);
    for (var i = 1; i <= n; i++) {
      el.value = String(value).slice(0, Math.max(1, Math.round(String(value).length * i / n)));
      el.dispatchEvent(new Event('input', { bubbles: true }));
    }
  },
  scroller: function(){
    var best = null, bestArea = 0;
    var all = document.querySelectorAll('div,main,section,ul');
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (el.scrollHeight <= el.clientHeight + 40) continue;
      var st = getComputedStyle(el);
      if (st.overflowY !== 'auto' && st.overflowY !== 'scroll') continue;
      var area = el.clientWidth * el.clientHeight;
      if (area > bestArea) { bestArea = area; best = el; }
    }
    if (best) return best;
    var doc = document.scrollingElement || document.documentElement;
    return doc && doc.scrollHeight > doc.clientHeight + 40 ? doc : null;
  },
  nextFrame: function(){ return new Promise(function(res){ requestAnimationFrame(function(ts){ res(ts); }); }); },
  jank: function(gaps){
    if (!gaps.length) return { frames: 0, mean: 0, max: 0, over50: 0 };
    var s = 0, mx = 0;
    for (var i = 0; i < gaps.length; i++) { s += gaps[i]; if (gaps[i] > mx) mx = gaps[i]; }
    var heavy = 0;
    for (var j = 0; j < gaps.length; j++) if (gaps[j] > 50) heavy++;
    return { frames: gaps.length, mean: Math.round(s / gaps.length * 10) / 10, max: Math.round(mx * 10) / 10, over50: heavy };
  },
  r1: function(v){ return Math.round(v * 10) / 10; }
};
`;

const SCENARIO_TAIL = `
  var j = __hdA.jank(gaps), lt = __hdM.since(m);
  return { sync: A.r1(performance.now() - t0), frames: j.frames, frameMean: j.mean, frameMax: j.max, janky: j.over50,
           longTasks: lt.tasks, longTaskTotal: lt.total, longest: lt.max };
`;

const SCENARIOS = {
  'builder.html': [
    {
      name: 'drag-card',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var node=document.querySelector('#canvasStage .node');
        if(!node)return {skipped:'нет карточек на холсте'};
        var r=node.getBoundingClientRect(),x=r.left+r.width/2,y=r.top+18;
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.fire(node,'mousedown',x,y);
        for(var i=1;i<=14;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;A.fire(document,'mousemove',x+i*6,y+i*5);}
        var sync=A.r1(performance.now()-t0);
        A.fire(document,'mouseup',x+84,y+70);
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'drag-section',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var block=document.querySelector('#canvasStage .section-canvas-block');
        if(!block)return {skipped:'нет рамки раздела'};
        var r=block.getBoundingClientRect(),x=r.left+12,y=r.top+8;
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.fire(block,'mousedown',x,y);
        for(var i=1;i<=12;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;A.fire(document,'mousemove',x+i*4,y+i*4);}
        A.fire(document,'mouseup',x+48,y+48);
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'zoom-ctrl-wheel',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var wrap=document.getElementById('canvasWrapper');
        if(!wrap)return {skipped:'нет #canvasWrapper'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<6;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;
          A.fire(wrap,'wheel',120,160,{deltaY:i%2?-120:120,ctrlKey:true});}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'canvas-scroll',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var wrap=document.getElementById('canvasWrapper');
        if(!wrap)return {skipped:'нет #canvasWrapper'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<12;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;
          wrap.scrollTop+=36;A.fire(wrap,'scroll');}
        wrap.scrollTop=0;
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'open-section-panel',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var card=document.querySelector('#canvasStage .node');
        if(!card)return {skipped:'нет карточек'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        card.click();
        if(typeof openSectionSettings==='function'){var sid=Number(card.dataset.id);
          var q=(typeof questions!=='undefined'?questions:[]).find(function(x){return Number(x.id)===sid;});
          openSectionSettings(q&&q.sectionId?Number(q.sectionId):1);}
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'draw-arrow',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var zone=document.querySelector('#canvasStage .node .node-connect-zone, #canvasStage .node .node-connect-handle');
        if(!zone)return {skipped:'нет выхода связи'};
        var r=zone.getBoundingClientRect(),x=r.left+r.width/2,y=r.top+r.height/2;
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.fire(zone,'mousedown',x,y);
        for(var i=1;i<=12;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;A.fire(document,'mousemove',x+i*18,y+i*9);}
        A.fire(document,'mouseup',x+216,y+108);
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'type-question-text',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var card=document.querySelector('#canvasStage .node');
        if(!card)return {skipped:'нет карточек'};
        card.click();
        await A.nextFrame();
        var area=document.querySelector('#properties textarea');
        if(!area)return {skipped:'нет поля текста вопроса'};
        area.focus();
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.type(area,'Как вы оцениваете своё самочувствие сегодня',10);
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'render-new-question',
      src: `(async()=>{var M=__hdM,A=__hdA;
        if(typeof addQuestion!=='function')return {skipped:'нет addQuestion'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<3;i++){addQuestion();var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
  ],
  'analytics.html': [
    {
      name: 'switch-cabinet-tabs',
      src: `(async()=>{var M=__hdM,A=__hdA;
        if(typeof hdCabinetGo!=='function')return {skipped:'нет hdCabinetGo'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        var views=['patients','history','library','home','settings'];
        for(var i=0;i<views.length;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;hdCabinetGo(views[i]);}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'search-type',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var input=document.getElementById('clientSearch');
        if(!input)return {skipped:'нет #clientSearch'};
        if(typeof hdCabinetGo==='function')hdCabinetGo('patients');
        await A.nextFrame();
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.type(input,'иванов',10);
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'open-profile-menu',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var btn=document.getElementById('analyticsProfileButton');
        if(!btn)return {skipped:'нет analyticsProfileButton'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        btn.click();
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        var menu=document.getElementById('analyticsProfileMenu');
        if(menu&&menu.classList.contains('open'))btn.click();
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'scroll-view',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var el=A.scroller();
        if(!el)return {skipped:'нет прокручиваемой области'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<12;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;el.scrollTop+=60;}
        el.scrollTop=0;
        ${SCENARIO_TAIL}})()`,
    },
  ],
  'dashboard.html': [
    {
      name: 'kb-search-type',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var input=document.getElementById('kbSearchInput');
        if(!input)return {skipped:'нет #kbSearchInput'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.type(input,'опрос',8);
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'filter-surveys',
      src: `(async()=>{var M=__hdM,A=__hdA;
        if(typeof filterSurveys!=='function')return {skipped:'нет filterSurveys'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        var chips=document.querySelectorAll('.filter-chip');
        var n=Math.min(chips.length,4);
        for(var i=0;i<n;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;chips[i].click();}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'scroll-page',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var el=A.scroller();
        if(!el)return {skipped:'нет прокручиваемой области'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<12;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;el.scrollTop+=80;}
        el.scrollTop=0;
        ${SCENARIO_TAIL}})()`,
    },
  ],
  'create.html': [
    {
      name: 'type-description',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var ta=document.getElementById('startDescription');
        if(!ta)return {skipped:'нет #startDescription'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        A.type(ta,'Короткое описание опроса для проверки авторазмера поля ввода',10);
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'open-schedule-dialog',
      src: `(async()=>{var M=__hdM,A=__hdA;
        if(typeof openScheduleMenu!=='function')return {skipped:'нет openScheduleMenu'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        openScheduleMenu();
        for(var i=0;i<4;i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;}
        if(typeof closeScheduleMenu==='function')closeScheduleMenu();
        ${SCENARIO_TAIL}})()`,
    },
    {
      name: 'pick-category',
      src: `(async()=>{var M=__hdM,A=__hdA;
        var chips=document.querySelectorAll('#categoryChips .chip');
        if(!chips.length)return {skipped:'нет категорий'};
        var m=M.mark(),t0=performance.now(),gaps=[],last=t0;
        for(var i=0;i<Math.min(chips.length,4);i++){var ts=await A.nextFrame();gaps.push(ts-last);last=ts;chips[i].click();}
        ${SCENARIO_TAIL}})()`,
    },
  ],
};

async function readMetrics(cdp, sessionId) {
  const raw = await cdp.send('Performance.getMetrics', {}, sessionId);
  const out = {};
  for (const m of raw.metrics || []) out[m.name] = m.value;
  return out;
}

async function runInteraction(cdp, sessionId, scenario) {
  await cdp.send('Runtime.evaluate', { expression: INSTALL_M, returnByValue: true }, sessionId);
  const before = await readMetrics(cdp, sessionId);
  const started = Date.now();
  const evaluated = await cdp.send(
    'Runtime.evaluate',
    { expression: scenario.src, awaitPromise: true, returnByValue: true },
    sessionId,
  );
  await sleep(500); // даём досчитаться отложенным rAF/layout после жеста
  const after = await readMetrics(cdp, sessionId);
  const data0 = evalValue(evaluated);
  const data = (data0 && (data0.sync !== undefined || data0.skipped)) ? data0 : {
    evalError: String(
      evaluated?.exceptionDetails?.exception?.description ||
      evaluated?.exceptionDetails?.text ||
      evaluated?.result?.description ||
      'evaluate вернул пусто',
    ).slice(0, 300),
    debug: JSON.stringify(evaluated).slice(0, 600),
  };
  if (process.env.HD_PERF_DEBUG) console.log('RAW: ' + JSON.stringify(evaluated).slice(0, 900) + ' || data=' + JSON.stringify(data).slice(0, 400));
  const ms = (key) => Math.round(((after[key] || 0) - (before[key] || 0)) * 10000) / 10;
  return {
    ...data,
    wall: Date.now() - started,
    scriptMs: ms('ScriptDuration'),
    layoutCount: Math.round((after.LayoutCount || 0) - (before.LayoutCount || 0)),
    layoutMs: ms('LayoutDuration'),
    recalcCount: Math.round((after.RecalcStyleCount || 0) - (before.RecalcStyleCount || 0)),
    recalcMs: ms('RecalcStyleDuration'),
    taskMs: ms('TaskDuration'),
  };
}

async function runInteractionsMode(cdp, seed, result) {
  result.scenarios = {};
  for (const profileName of PROFILE_NAMES) {
    const cfg = PROFILES[profileName];
    if (!cfg) throw new Error(`неизвестный профиль ${profileName}`);
    result.scenarios[profileName] = {};
    for (const page of PAGES) {
      const list = SCENARIOS[page] || [];
      const opened = await openPage(cdp, profileName, page, undefined, seed);
      const out = {};
      try {
        for (const scenario of list) {
          const runs = [];
          for (let i = 0; i < Math.min(RUNS, 3); i++) {
            try {
              runs.push(await runInteraction(cdp, opened.sessionId, scenario));
            } catch (error) {
              runs.push({ error: String(error && error.message).slice(0, 200) });
            }
          }
          const keys = ['sync', 'frameMean', 'frameMax', 'janky', 'longTasks', 'longTaskTotal', 'longest', 'scriptMs', 'layoutCount', 'layoutMs', 'recalcCount', 'recalcMs', 'taskMs'];
          const summary = { runs: runs.length };
          for (const key of keys) summary[key] = median(runs.map((r) => r[key]));
          summary.skipped = runs.every((r) => r.skipped) ? runs[0].skipped : '';
          out[scenario.name] = { runs, summary };
          console.log(
            `${profileName.padEnd(7)} ${page.padEnd(15)} ${scenario.name.padEnd(20)} sync ${String(summary.sync).padStart(7)}  кадр ${String(summary.frameMean).padStart(6)}/${String(summary.frameMax).padStart(6)}  LT ${String(summary.longTaskTotal).padStart(7)}  script ${String(summary.scriptMs).padStart(7)}  layout ${String(summary.layoutCount).padStart(4)}/${String(summary.layoutMs).padStart(6)}  recalc ${String(summary.recalcCount).padStart(4)}/${String(summary.recalcMs).padStart(6)}${summary.skipped ? '  пропуск: ' + summary.skipped : ''}${summary.evalError ? '  ОШИБКА: ' + summary.evalError.slice(0, 200) + ' | ' + (summary.debug || '') : ''}`,
          );
        }
      } finally {
        closePage(cdp, opened.targetId);
      }
      result.scenarios[profileName][page] = out;
    }
  }
}

(async () => {
  const chrome = await launchChrome();
  process.on('exit', () => chrome.proc.kill());
  const cdp = await CDP.connect(chrome.version.webSocketDebuggerUrl);
  const { targetId: browserSession } = { targetId: undefined };
  const seed = SEED_FILE
    ? JSON.parse(fs.readFileSync(path.resolve(SEED_FILE), 'utf8'))
    : null;

  const result = { generated: new Date().toISOString(), base: BASE, runs: RUNS, profiles: {} };
  try {
    if (MODE === 'interact') {
      await runInteractionsMode(cdp, seed, result);
    } else {
      for (const profileName of PROFILE_NAMES) {
      const cfg = PROFILES[profileName];
      if (!cfg) throw new Error(`неизвестный профиль ${profileName}`);
      result.profiles[profileName] = { label: cfg.label, pages: {} };
      for (const page of PAGES) {
        const runs = [];
        for (let i = 0; i < RUNS; i++) {
          try {
            runs.push(await runOnce(cdp, profileName, page, browserSession, seed));
          } catch (err) {
            runs.push({ page, profile: profileName, error: String(err && err.message), resources: [], errors: [String(err && err.message)] });
          }
        }
        result.profiles[profileName].pages[page] = { runs, summary: summarizeProfile(runs) };
        const s = result.profiles[profileName].pages[page].summary;
        console.log(
          `${profileName.padEnd(7)} ${page.padEnd(15)} FCP ${String(s.metrics.fcp).padStart(6)}  LCP ${String(s.metrics.lcp).padStart(6)}  DCL ${String(s.metrics.dcl).padStart(6)}  load ${String(s.metrics.load).padStart(7)}  req ${String(s.metrics.requestCount).padStart(3)}  kb ${(s.bytes.total / 1024).toFixed(0).padStart(5)}  LT ${String(s.metrics.longTasks).padStart(3)} (${String(s.metrics.longTaskTotal).padStart(7)} ms)  err ${s.errors.length}`,
        );
      }
    }
    }
  } finally {
    fs.mkdirSync(path.dirname(path.resolve(OUT)), { recursive: true });
    fs.writeFileSync(path.resolve(OUT), JSON.stringify(result, null, 2));
    console.log(`\n→ ${OUT}`);
    cdp.ws.close();
    chrome.proc.kill();
    setTimeout(() => process.exit(0), 300);
  }
})().catch((err) => {
  console.error(err);
  process.exit(1);
});

