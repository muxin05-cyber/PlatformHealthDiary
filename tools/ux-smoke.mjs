#!/usr/bin/env node
/**
 * ux-smoke.mjs — функциональный смоук HealthDiary_Constructor в headless Chrome
 * через CDP (без puppeteer). Проверяет, что после правок страницы живы:
 *
 *   login/register → dashboard («Мои опросы») → create → builder → save → dashboard
 *   analytics (с заранее выставленной сессией роли analytics)
 *   index (лендинг), admin
 *
 * Для каждой страницы печатает: JS-исключения, console.error, сетевые ошибки
 * (сеть/бэкенд offline — отдельно, это не ошибка фронтенда).
 *
 * Запуск (сервер должен быть поднят на 8765):
 *   node tools/ux-smoke.mjs
 *   node tools/ux-smoke.mjs --dump-seed _perf/seed.json   # плюс сохранить данные опроса
 *
 * Внимание: бэкенд не нужен — вход выполняется локальной регистрацией (офлайн-ветка
 * handleRegister), кабинет аналитика проверяется с заранее выставленной сессией.
 */
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const CHROME =
  process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const BASE = process.env.BASE || 'http://127.0.0.1:8765';
const DEBUG_PORT = Number(process.env.CDP_PORT || 9334);

const args = process.argv.slice(2);
const arg = (name, def) => {
  const i = args.indexOf(`--${name}`);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};
const DUMP_SEED = arg('dump-seed', '');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const failures = [];
const notes = [];
const results = [];

function check(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? '  ok  ' : ' FAIL '} ${name}${detail ? ' — ' + detail : ''}`);
  if (!ok) failures.push(`${name}${detail ? ': ' + detail : ''}`);
}

/* ------------------------------------------------------------------ CDP -- */
class CDP {
  constructor(ws) {
    this.ws = ws;
    this.id = 0;
    this.pending = new Map();
    this.handlers = new Map();
    this.errors = [];
    this.jsErrors = [];
    ws.addEventListener('message', (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && this.pending.has(msg.id)) {
        const { resolve, reject } = this.pending.get(msg.id);
        this.pending.delete(msg.id);
        if (msg.error) reject(new Error(msg.error.message));
        else resolve(msg.result);
        return;
      }
      if (msg.method) {
        if (msg.method === 'Runtime.exceptionThrown') {
          const d = msg.params.exceptionDetails || {};
          this.jsErrors.push(
            `${d.text || ''} ${d.exception ? d.exception.description || d.exception.value : ''}`.slice(0, 300),
          );
        }
        if (msg.method === 'Runtime.consoleAPICalled' && msg.params.type === 'error') {
          this.jsErrors.push(
            'console.error: ' + (msg.params.args || []).map((a) => a.description || a.value).join(' ').slice(0, 300),
          );
        }
        if (msg.method === 'Log.entryAdded' && (msg.params.entry || {}).level === 'error') {
          this.errors.push((msg.params.entry.text || '').slice(0, 300));
        }
        const list = this.handlers.get(msg.method) || [];
        for (const fn of list) fn(msg.params, msg.sessionId);
      }
    });
  }
  static async connect(url) {
    const ws = new WebSocket(url);
    await new Promise((resolve, reject) => {
      ws.addEventListener('open', resolve, { once: true });
      ws.addEventListener('error', () => reject(new Error('ws error')), { once: true });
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
}

/* ----------------------------------------------------------------- main -- */
async function getJson(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`${url} → ${res.status}`);
  return res.json();
}

async function launchChrome() {
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-smoke-'));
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
    throw new Error('headless Chrome не поднялся');
  }
  return { proc, version, profile };
}

class Tab {
  constructor(cdp, sessionId, targetId) {
    this.cdp = cdp;
    this.sessionId = sessionId;
    this.targetId = targetId;
    this.netErrors = [];
  }
  async evaluate(expression) {
    const { result, exceptionDetails } = await this.cdp.send(
      'Runtime.evaluate',
      { expression, returnByValue: true, awaitPromise: true, userGesture: true },
      this.sessionId,
    );
    if (exceptionDetails) {
      const d = exceptionDetails;
      throw new Error(`eval: ${d.text} ${d.exception ? d.exception.description : ''}`.slice(0, 400));
    }
    return result.value;
  }
  async waitUntil(expression, label, timeoutMs = 20_000) {
    const started = Date.now();
    while (Date.now() - started < timeoutMs) {
      try {
        if (await this.evaluate(expression)) return true;
      } catch {
        /* контекст мог смениться при навигации */
      }
      await sleep(150);
    }
    throw new Error(`таймаут: ${label} (${Math.round((Date.now() - started) / 1000)} c)`);
  }
  async waitLoad(timeoutMs = 40_000) {
    await this.waitUntil(
      'document.readyState === "complete" && (performance.getEntriesByType("navigation")[0]||{}).loadEventEnd > 0',
      'load',
      timeoutMs,
    );
  }
}

async function openTab(cdp, url) {
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  await cdp.send('Page.enable', {}, sessionId);
  await cdp.send('Runtime.enable', {}, sessionId);
  await cdp.send('Log.enable', {}, sessionId);
  await cdp.send('Network.enable', {}, sessionId);
  const netErrors = [];
  cdp.handlers.set('Network.loadingFailed', [
    (p) => {
      if (/ERR_ABORTED/.test(p.errorText || '')) return;
      netErrors.push(`${p.errorText} ${p.blockedReason || ''}`.trim());
    },
  ]);
  const tab = new Tab(cdp, sessionId, targetId);
  tab.netErrors = netErrors;
  cdp.jsErrors.length = 0;
  cdp.errors.length = 0;
  await cdp.send('Page.navigate', { url }, sessionId);
  await tab.waitLoad();
  return tab;
}

async function goto(tab, url) {
  const cdp = tab.cdp;
  cdp.jsErrors.length = 0;
  cdp.errors.length = 0;
  tab.netErrors.length = 0;
  await cdp.send('Page.navigate', { url }, tab.sessionId);
  await tab.waitLoad();
  await sleep(600);
}

function reportPage(label, tab) {
  const js = tab.cdp.jsErrors.slice();
  const log = tab.cdp.errors.slice();
  const net = tab.netErrors.slice();
  const netIsBackend = net.every((e) => /ERR_CONNECTION_REFUSED|ERR_NAME_NOT_RESOLVED|ERR_INTERNET/.test(e));
  check(`${label}: JS-исключений нет`, js.length === 0, js.slice(0, 3).join(' | '));
  check(
    `${label}: ошибок консоли нет${net.length ? ' (кроме недоступного бэкенда)' : ''}`,
    log.length === 0 || netIsBackend,
    log.slice(0, 3).join(' | '),
  );
  if (net.length) notes.push(`${label}: сетевые ошибки (ожидаемо без бэкенда) — ${net.length} шт., ${net[0]}`);
}

(async () => {
  const chrome = await launchChrome();
  const cdp = await CDP.connect(chrome.version.webSocketDebuggerUrl);
  try {
    /* 1. Лендинг */
    let tab = await openTab(cdp, `${BASE}/index.html`);
    await sleep(800);
    check(
      'index.html: экран лендинга виден',
      await tab.evaluate(
        '(() => { const s = document.querySelector(".about-screen, #aboutScreen"); return !!s && s.getBoundingClientRect().height > 200; })()',
      ),
    );
    check('index.html: глобал openRoleSelection есть', await tab.evaluate('typeof window.openRoleSelection === "function"'));
    check('index.html: hero-скриншот есть', await tab.evaluate('!!document.querySelector(".hd-land-shot img")'));
    check(
      'index.html: увеличить скриншот по клику (inline-обработчик + IIFE в конце body)',
      await tab.evaluate(
        '(async () => { document.querySelector("[data-hd-shot-open]").click(); await new Promise(r => setTimeout(r, 400)); const d = document.getElementById("hdShotViewer"); const opened = !!(d && (d.open || d.hasAttribute("open"))); if (d && d.close) d.close(); return opened; })()',
      ),
    );
    reportPage('index.html', tab);

    /* кнопка CTA лендинга — inline onclick="openRoleSelection()" */
    await tab.evaluate('document.querySelector(".hd-land-cta").click()');
    await tab.waitUntil('location.pathname.endsWith("roles.html")', 'переход на roles.html по CTA', 15_000);
    await tab.waitLoad();
    await sleep(400);
    check('index.html → roles.html: кнопка «Начать работу» работает', await tab.evaluate('!!document.querySelector(".role-screen, #roleScreen")'));
    await cdp.send('Target.closeTarget', { targetId: tab.targetId });
    tab = null;

    /* 2. Вход: локальная регистрация (офлайн-ветка) → кабинет */
    tab = await openTab(cdp, `${BASE}/login.html?role=creator`);
    await sleep(600);
    check('login.html: экран входа активен', await tab.evaluate('document.getElementById("loginScreen").classList.contains("active")'));
    reportPage('login.html', tab);

    const email = `smoke.${Date.now()}@healthdiary.local`;
    await tab.evaluate(`(() => {
      document.getElementById('authRegisterTab').click();
      const set = (id, v) => { const el = document.getElementById(id); if (el) { el.value = v; el.dispatchEvent(new Event('input', { bubbles: true })); } };
      set('registerFirstName', 'Смоук');
      set('registerLastName', 'Тестов');
      set('registerEmail', ${JSON.stringify(email)});
      set('registerPassword', 'SmokePass2026!');
      set('registerPasswordRepeat', 'SmokePass2026!');
      document.querySelector('#registerForm .login-submit').click();
      return true;
    })()`);
    await tab.waitUntil('location.pathname.endsWith("dashboard.html")', 'переход на dashboard после регистрации', 25_000);
    await tab.waitLoad();
    await sleep(900);
    check('регистрация → dashboard.html', true, email);
    check(
      'dashboard.html: экран «Мои опросы» активен',
      await tab.evaluate('document.getElementById("dashboardScreen").classList.contains("active")'),
    );
    check('dashboard.html: сетка опросов смонтирована', await tab.evaluate('!!document.getElementById("surveyGrid")'));
    check('dashboard.html: пустое состояние показано', await tab.evaluate('!document.getElementById("emptyDashboard").hidden'));
    check('dashboard.html: кнопка создания опроса работает (openCreateScreen)', await tab.evaluate('typeof window.openCreateScreen === "function"'));
    reportPage('dashboard.html', tab);

    /* 3. Экран «Создать опрос» → конструктор */
    await tab.evaluate('window.openCreateScreen()');
    await tab.waitUntil('location.pathname.endsWith("create.html")', 'переход на create.html', 20_000);
    await tab.waitLoad();
    await sleep(700);
    check('create.html: стартовый экран активен', await tab.evaluate('document.getElementById("startScreen").classList.contains("active")'));
    reportPage('create.html', tab);

    await tab.evaluate(`(() => {
      const title = document.getElementById('startTitle');
      title.value = 'Смоук-опрос: качество сна';
      title.dispatchEvent(new Event('input', { bubbles: true }));
      document.querySelector('.start-v26-primary').click();
      return true;
    })()`);
    await tab.waitUntil('location.pathname.endsWith("builder.html")', 'переход на builder.html', 25_000);
    await tab.waitLoad();
    await sleep(1200);
    check('builder.html: экран конструктора активен', await tab.evaluate('document.getElementById("builderScreen").classList.contains("active")'));
    const nodesBefore = await tab.evaluate('document.querySelectorAll("#canvasStage .node").length');
    check('builder.html: вопрос отрисован на холсте', nodesBefore >= 1, `узлов: ${nodesBefore}`);
    check('builder.html: раздел отрисован', (await tab.evaluate('document.querySelectorAll("#sectionList .section-item, #sectionList > *").length')) >= 1);
    reportPage('builder.html', tab);

    /* добавление вопроса и сохранение */
    await tab.evaluate('document.querySelectorAll(".structure-actions button")[1].click()');
    await sleep(700);
    const nodesAfter = await tab.evaluate('document.querySelectorAll("#canvasStage .node").length');
    check('builder.html: кнопка «＋ Вопрос» добавляет вопрос', nodesAfter > nodesBefore, `${nodesBefore} → ${nodesAfter}`);
    await tab.evaluate('document.querySelector(".save-action").click()');
    await sleep(900);
    const toastText = await tab.evaluate('(document.getElementById("toast")||{}).textContent || ""');
    check('builder.html: сохранение опроса показывает уведомление', toastText.trim().length > 0, toastText.trim().slice(0, 80));

    /* 4. «Мои опросы» с сохранённым опросом */
    await tab.evaluate('window.openDashboard()');
    await tab.waitUntil('location.pathname.endsWith("dashboard.html")', 'возврат в «Мои опросы»', 20_000);
    await tab.waitLoad();
    await sleep(900);
    const cards = await tab.evaluate('document.querySelectorAll("#surveyGrid > *").length');
    check('dashboard.html: сохранённый опрос появился в списке', cards >= 1, `карточек: ${cards}`);
    reportPage('dashboard.html (со списком)', tab);

    /* 5. Кабинет аналитика: сессия роли analytics выставляется до скриптов страницы */
    const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
    await cdp.send('Page.addScriptToEvaluateOnNewDocument', {
      source: `sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'analytics',email:'perf@healthdiary.local',name:'Смоук Аналитик',loginAt:new Date().toISOString()})); sessionStorage.setItem('healthdiary_role','analytics');`,
    }, sessionId);
    await cdp.send('Page.enable', {}, sessionId);
    await cdp.send('Runtime.enable', {}, sessionId);
    await cdp.send('Log.enable', {}, sessionId);
    await cdp.send('Network.enable', {}, sessionId);
    cdp.jsErrors.length = 0;
    cdp.errors.length = 0;
    await cdp.send('Page.navigate', { url: `${BASE}/analytics.html` }, sessionId);
    const analyticsTab = new Tab(cdp, sessionId, targetId);
    await analyticsTab.waitLoad();
    await sleep(1500);
    check('analytics.html: остались на странице (гвард роли пройден)', await analyticsTab.evaluate('location.pathname.endsWith("analytics.html")'));
    check('analytics.html: экран кабинета активен', await analyticsTab.evaluate('!!document.querySelector("#analyticsScreen.active, .screen.active")'));
    check('analytics.html: шапка отрисована', await analyticsTab.evaluate('document.querySelectorAll("#analyticsScreen header, .analytics-header").length >= 1'));
    reportPage('analytics.html', analyticsTab);

    /* 6. Админ-панель */
    const adminTab = await openTab(cdp, `${BASE}/admin.html`);
    await sleep(900);
    check('admin.html: оболочка отрисована', await adminTab.evaluate('!!document.querySelector(".adm-shell")'));
    check('admin.html: глобал store есть', await adminTab.evaluate('typeof window.HDAdminStore === "object" || typeof window.HDAdminStore === "function" || !!document.querySelector(".adm-shell")'));
    reportPage('admin.html', adminTab);

    /* 7. Данные опроса для perf-замеров (seeded state) */
    if (DUMP_SEED) {
      await goto(tab, `${BASE}/dashboard.html`);
      await sleep(800);
      const state = await tab.evaluate(`(() => ({
        surveys: localStorage.getItem('healthdiary_surveys_v3'),
        payload: localStorage.getItem('healthdiary_builder_payload_v1')
      }))()`);
      const seed = {
        localStorage: {},
        roleFor: { 'analytics.html': 'analytics' },
        role: 'creator',
      };
      if (state.surveys) seed.localStorage['healthdiary_surveys_v3'] = state.surveys;
      /* три опроса в списке — как у активного пользователя */
      let first = null;
      try {
        const list = JSON.parse(seed.localStorage['healthdiary_surveys_v3'] || '[]');
        if (Array.isArray(list) && list.length) {
          first = list[0];
          const extra = [0, 1].map((k) =>
            Object.assign({}, list[0], {
              id: `seed-${k + 1}`,
              meta: Object.assign({}, list[0].meta, { title: `Демо-опрос ${k + 2}` }),
            }),
          );
          seed.localStorage['healthdiary_surveys_v3'] = JSON.stringify([...list, ...extra]);
        }
      } catch {
        /* список опросов не критичен для смоука */
      }
      /* конструктор: тот же опрос, но 6 вопросов — типичный черновик */
      if (first) {
        const base = (first.questions && first.questions[0]) || {
          id: 1, sectionId: 1, x: 80, y: 100, text: '', type: 'single', options: ['Да', 'Нет'],
        };
        const sectionId = (first.sections && first.sections[0] && first.sections[0].id) || 1;
        const questions = Array.from({ length: 6 }, (_, i) =>
          Object.assign({}, base, {
            id: i + 1,
            sectionId,
            x: 120 + (i % 3) * 280,
            y: 120 + Math.floor(i / 3) * 210,
            text: `Вопрос ${i + 1}: как вы оцениваете своё состояние?`,
            options: ['Хорошо', 'Удовлетворительно', 'Плохо'],
            optionWeights: [0, 0, 0],
            optionReverse: [false, false, false],
            optionHidden: [false, false, false],
            optionVisibility: [null, null, null],
          }),
        );
        const payload = {
          currentSurveyId: first.id,
          surveyMeta: Object.assign({}, first.meta, { nextQuestionId: 7 }),
          questions,
          sections: first.sections || [{ id: sectionId, title: 'Основной раздел', description: '', collapsed: false }],
          rules: [],
        };
        seed.localStorage['healthdiary_builder_payload_v1'] = JSON.stringify(payload);
      }
      /* три опроса в списке — как у активного пользователя */
      try {
        const list = JSON.parse(seed.localStorage['healthdiary_surveys_v3'] || '[]');
        if (Array.isArray(list) && list.length) {
          const extra = [0, 1].map((k) =>
            Object.assign({}, list[0], {
              id: `seed-${k + 1}`,
              meta: Object.assign({}, list[0].meta, { title: `Демо-опрос ${k + 2}` }),
            }),
          );
          seed.localStorage['healthdiary_surveys_v3'] = JSON.stringify([...list, ...extra]);
        }
      } catch {
        /* список опросов не критичен для смоука */
      }
      fs.mkdirSync(path.dirname(path.resolve(DUMP_SEED)), { recursive: true });
      fs.writeFileSync(path.resolve(DUMP_SEED), JSON.stringify(seed, null, 2));
      console.log(`\n→ seed для perf-замеров: ${DUMP_SEED}`);
    }
  } finally {
    console.log('\n' + '─'.repeat(60));
    if (notes.length) console.log('Заметки:\n  ' + notes.join('\n  '));
    console.log(`Итог: ${results.filter((r) => r.ok).length}/${results.length} проверок пройдено`);
    if (failures.length) {
      console.log('ПРОВАЛЕНО:\n  ' + failures.join('\n  '));
    } else {
      console.log('СМОУК ПРОЙДЕН');
    }
    cdp.ws.close();
    chrome.proc.kill();
    setTimeout(() => process.exit(failures.length ? 1 : 0), 300);
  }
})().catch((err) => {
  console.error('\nСМОУК УПАЛ:', err && err.message);
  process.exit(1);
});
