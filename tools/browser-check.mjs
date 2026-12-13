#!/usr/bin/env node
/**
 * browser-check.mjs — проверка страниц в настоящем браузере без Puppeteer.
 *
 * Запуск (нужен статический сервер проекта):
 *   python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor
 *   node tools/browser-check.mjs http://127.0.0.1:8765
 *
 * Что делает: поднимает Chrome в headless-режиме с DevTools Protocol, открывает каждую
 * страницу, ждёт загрузки, собирает исключения JS, ошибки console, неудачные загрузки
 * ресурсов и итоговый URL (перехват редиректа), сохраняет скриншот.
 *
 * Зачем: в проекте нет package.json и Puppeteer, поэтому до сих пор не было ни одной
 * браузерной проверки. Здесь используется только встроенный в Node WebSocket (Node >= 22),
 * никаких зависимостей не нужно.
 *
 * Код возврата: 0 — все страницы открылись без исключений и ошибок консоли,
 * 1 — есть проблемы (или Chrome/сервер недоступны).
 */
import { createServer } from 'node:http';
import { mkdirSync, writeFileSync, mkdtempSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import { tmpdir } from 'node:os';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = join(here, '..');
const baseUrl = (process.argv[2] || 'http://127.0.0.1:8765').replace(/\/+$/, '');
const outDir = process.argv[3] || join(repoRoot, 'docs', 'audit-2026-11-14', 'pentest', 'browser-out');
const PAGES = ['index', 'login', 'builder', 'create', 'dashboard', 'analytics', 'admin', 'superadmin', 'roles'];
const CHROME = process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForHttp(url, timeoutMs = 20000) {
  const started = Date.now();
  for (;;) {
    try {
      const response = await fetch(url);
      /* Тело читаем целиком: на Node 24 невычитанный ответ при закрытии сокета
         роняет процесс ассертом undici (assert(!this.paused)). */
      const text = await response.text();
      if (response.ok) return text;
    } catch {
      /* ещё не поднялся */
    }
    if (Date.now() - started > timeoutMs) throw new Error(`не дождались ${url}`);
    await sleep(250);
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

function pickChromePort() {
  return 9222 + Math.floor(Math.random() * 500);
}

async function main() {
  if (!(await import('node:fs')).existsSync(CHROME)) {
    console.error(`Chrome не найден: ${CHROME}. Задайте CHROME_PATH.`);
    process.exit(1);
  }
  await waitForHttp(`${baseUrl}/index.html`).catch((error) => {
    console.error(`Сайт недоступен: ${error.message}`);
    console.error('Поднимите сервер: python -m http.server 8765 --bind 127.0.0.1 --directory HealthDiary_Constructor');
    process.exit(1);
  });

  mkdirSync(outDir, { recursive: true });
  const profile = mkdtempSync(join(tmpdir(), 'hd-chrome-'));
  const port = pickChromePort();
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

  const cleanup = () => {
    try { chrome.kill(); } catch { /* уже завершён */ }
  };
  process.on('exit', cleanup);

  let cdp;
  try {
    const version = JSON.parse(await waitForHttp(`http://127.0.0.1:${port}/json/version`));
    cdp = await connect(version.webSocketDebuggerUrl);
  } catch (error) {
    console.error(`Chrome не поднялся: ${error.message}`);
    cleanup();
    process.exit(1);
  }

  const rows = [];
  let bad = 0;

  for (const page of PAGES) {
    const url = `${baseUrl}/${page}.html`;
    const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });

    const errors = [];
    const exceptions = [];
    const failedRequests = [];
    const offlineApi = [];
    const requestUrls = new Map();
    let loaded = false;
    cdp.on((message) => {
      if (message.sessionId !== sessionId) return;
      const { method, params } = message;
      if (method === 'Page.loadEventFired') loaded = true;
      if (method === 'Network.requestWillBeSent') {
        requestUrls.set(params.requestId, params.request?.url || '');
      }
      if (method === 'Runtime.exceptionThrown') {
        const details = params.exceptionDetails || {};
        exceptions.push(details.exception?.description || details.text || 'исключение');
      }
      if (method === 'Runtime.consoleAPICalled' && params.type === 'error') {
        errors.push((params.args || []).map((arg) => arg.value ?? arg.description ?? '?').join(' '));
      }
      if (method === 'Log.entryAdded' && params.entry.level === 'error') {
        /* Сетевые ошибки приходят и сюда, и в Network.loadingFailed. Для статической
           проверки важно только «своё»: запрос к API на другом порту падает, когда
           backend не запущен, — это не поломка страницы. */
        if (params.entry.source !== 'network') errors.push(`${params.entry.source}: ${params.entry.text}`);
      }
      if (method === 'Network.loadingFailed' && !params.canceled) {
        const url = requestUrls.get(params.requestId) || '';
        let sameOrigin = true;
        try {
          sameOrigin = new URL(url).origin === new URL(baseUrl).origin;
        } catch { /* относительный или пустой URL */ }
        if (sameOrigin) failedRequests.push(`${params.errorText} ${url}`);
        else offlineApi.push(`${params.errorText} ${url}`);
      }
    });

    await cdp.send('Page.enable', {}, sessionId);
    await cdp.send('Runtime.enable', {}, sessionId);
    await cdp.send('Log.enable', {}, sessionId);
    await cdp.send('Network.enable', {}, sessionId);
    await cdp.send('Page.navigate', { url }, sessionId);

    const deadline = Date.now() + 15000;
    while (!loaded && Date.now() < deadline) await sleep(100);
    await sleep(1200); // даём отработать отложенным скриптам

    const location = await cdp.send('Runtime.evaluate', {
      expression: 'JSON.stringify({href: location.href, title: document.title, body: document.body ? document.body.innerHTML.length : 0})',
      returnByValue: true,
    }, sessionId);
    let info = { href: url, title: '', body: 0 };
    try {
      info = JSON.parse(location.result.value);
    } catch { /* страница не ответила */ }

    let shot = '';
    try {
      const screenshot = await cdp.send('Page.captureScreenshot', { format: 'png' }, sessionId);
      const png = Buffer.from(screenshot.data, 'base64');
      writeFileSync(join(outDir, `${page}.png`), png);
      shot = png.length;
    } catch (error) {
      errors.push(`скриншот: ${error.message}`);
    }

    const redirected = !info.href.replace(/#.*$/, '').endsWith(`${page}.html`);
    const pageProblems = exceptions.length + errors.length + (shot === 0 ? 1 : 0);
    if (pageProblems > 0) bad++;

    writeFileSync(join(outDir, `${page}.json`), JSON.stringify({
      page, url, finalUrl: info.href, title: info.title, bodyLength: info.body, redirected,
      screenshotBytes: shot, exceptions, errors, failedRequests, offlineApi,
    }, null, 2));

    rows.push({
      page, kb: Math.round(shot / 1024), body: info.body, redirected,
      exceptions: exceptions.length, errors: errors.length,
      failed: failedRequests.length, offline: offlineApi.length,
    });
    await cdp.send('Target.closeTarget', { targetId });
  }

  console.log('─'.repeat(78));
  console.log('страница      скриншот,КБ  тело,DOM  редирект  исключений  ошибок  сбоев сети  API вне сети');
  console.log('─'.repeat(90));
  for (const row of rows) {
    console.log(
      `${row.page.padEnd(13)} ${String(row.kb).padStart(11)} ${String(row.body).padStart(9)} ${(row.redirected ? 'да' : 'нет').padStart(9)} ` +
      `${String(row.exceptions).padStart(11)} ${String(row.errors).padStart(7)} ${String(row.failed).padStart(11)} ${String(row.offline).padStart(13)}`,
    );
  }
  console.log('─'.repeat(78));
  console.log(`Подробности: ${outDir}`);

  cleanup();
  if (bad > 0) {
    console.log(`ПРОБЛЕМНЫХ СТРАНИЦ: ${bad} из ${rows.length}`);
    process.exit(1);
  }
  console.log('ВСЁ ЧИСТО');
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
