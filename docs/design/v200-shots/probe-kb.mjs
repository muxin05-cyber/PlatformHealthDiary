/* Диагностика: что происходит на dashboard.html вокруг входа и модуля kb-documents.js. */
import { spawn } from 'node:child_process';
import path from 'node:path';

const CHROME = process.argv[2];
const PORT = 9371;
const BASE = 'http://127.0.0.1:8765';
const profileDir = path.join(process.env.TEMP || process.env.TMP, 'hd-probe-kb-' + Date.now());

const chrome = spawn(CHROME, [
  '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--hide-scrollbars', '--force-device-scale-factor=1',
  '--remote-debugging-port=' + PORT, '--user-data-dir=' + profileDir,
  '--window-size=1440,1200', 'about:blank'
], { stdio: 'ignore' });

const sleep = ms => new Promise(r => setTimeout(r, ms));
let seq = 0;
let ws;
const pending = new Map();
const events = [];

async function getJson(url) { return (await fetch(url)).json(); }
function rpc(method, params = {}) {
  const id = ++seq;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
}
async function connect() {
  let target;
  for (let i = 0; i < 100; i++) {
    try {
      target = await getJson('http://127.0.0.1:' + PORT + '/json/list');
      if (target.some(t => t.type === 'page')) break;
    } catch { }
    await sleep(200);
  }
  const page = target.find(t => t.type === 'page');
  ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((res, rej) => {
    ws.addEventListener('open', res, { once: true });
    ws.addEventListener('error', rej, { once: true });
  });
  ws.addEventListener('message', event => {
    const msg = JSON.parse(event.data);
    if (msg.method === 'Runtime.consoleAPICalled') {
      const text = (msg.params.args || []).map(a => a.value === undefined ? a.description : String(a.value)).join(' ');
      events.push('console.' + msg.params.type + ': ' + text.slice(0, 220));
    }
    if (msg.method === 'Runtime.exceptionThrown') {
      events.push('exception: ' + JSON.stringify(msg.params.exceptionDetails.text) + ' ' + ((msg.params.exceptionDetails.exception || {}).description || '').slice(0, 200));
    }
    if (msg.method === 'Page.frameNavigated') {
      events.push('navigated: ' + msg.params.frame.url);
    }
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error((msg.method || 'rpc') + ': ' + JSON.stringify(msg.error)));
      else resolve(msg.result);
    }
  });
  await rpc('Page.enable');
  await rpc('Runtime.enable');
}
async function evaluate(expression) {
  const result = await rpc('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true });
  if (result.exceptionDetails) {
    return { __error: (result.exceptionDetails.exception || {}).description || result.exceptionDetails.text };
  }
  return result.result.value;
}
async function waitFor(expression, label, timeout = 20000) {
  const started = Date.now();
  while (Date.now() - started < timeout) {
    const value = await evaluate(expression);
    if (value === true) return true;
    await sleep(200);
  }
  console.log('таймаут: ' + label);
  return false;
}

await connect();
await rpc('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1200, deviceScaleFactor: 1, mobile: false });

console.log('--- index.html ---');
await rpc('Page.navigate', { url: BASE + '/index.html' });
await waitFor(`location.pathname.endsWith('/index.html') && document.readyState === 'complete'`, 'index ready');
console.log(JSON.stringify(await evaluate(`(() => ({
  href: location.href,
  login: typeof hdServerLogin,
  kbInit: typeof hdKbInit
}))()`)));

await evaluate(`(() => {
  sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({
    role: 'creator', email: 'demo@healthdiary.ru', name: 'Демо Архитектор', loginAt: new Date().toISOString()
  }));
  sessionStorage.setItem('healthdiary_role', 'creator');
  return true;
})()`);

console.log('--- dashboard.html ---');
await rpc('Page.navigate', { url: BASE + '/dashboard.html' });
const ready = await waitFor(`document.readyState === 'complete' && typeof hdKbInit === 'function'`, 'dashboard ready', 25000);
console.log('ready=' + ready);
console.log(JSON.stringify(await evaluate(`(() => ({
  href: location.href,
  kbInit: typeof hdKbInit,
  kbRefresh: typeof hdKbRefresh,
  login: typeof hdServerLogin,
  selectRole: typeof selectRole,
  scripts: [...document.querySelectorAll('script[src]')].map(s => s.getAttribute('src')).filter(s => s.indexOf('kb') >= 0),
  hasPanel: !!document.getElementById('kbPanel'),
  docsText: (document.getElementById('kbDocuments') || {}).textContent
}))()`)));

console.log('--- selectRole ---');
console.log(JSON.stringify(await evaluate(`(() => { try { selectRole('creator'); return 'ok'; } catch (e) { return 'throw: ' + e.message; } })()`)));
await sleep(2000);
console.log(JSON.stringify(await evaluate(`(() => ({
  href: location.href,
  active: !!(document.getElementById('dashboardScreen') || {}).classList && document.getElementById('dashboardScreen').classList.contains('active'),
  kbRefresh: typeof hdKbRefresh,
  docsText: (document.getElementById('kbDocuments') || {}).textContent,
  summary: (document.getElementById('kbSummary') || {}).textContent
}))()`)));

console.log('--- login ---');
console.log(JSON.stringify(await evaluate(`(async () => {
  try {
    const r = await hdServerLogin('demo@healthdiary.ru', 'Demo12345');
    return { ok: r && r.ok, reason: r && r.reason, message: r && r.message, tokenLen: r && r.session && r.session.token ? r.session.token.length : 0 };
  } catch (e) { return { throw: e.message }; }
})()`)));

console.log('--- refresh ---');
console.log(JSON.stringify(await evaluate(`(async () => {
  try { await hdKbRefresh(); return { state: hdKbState.error, docs: hdKbState.documents.length, surveys: hdKbState.surveys.length, formats: hdKbState.formats.length }; }
  catch (e) { return { throw: e.message }; }
})()`)));
await sleep(1500);
console.log(JSON.stringify(await evaluate(`(() => ({
  cards: document.querySelectorAll('#kbDocuments .kb-doc').length,
  docsText: document.getElementById('kbDocuments').textContent.slice(0, 200)
}))()`)));

console.log('--- events ---');
console.log(events.slice(-40).join('\n'));
chrome.kill();
