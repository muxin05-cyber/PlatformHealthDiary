#!/usr/bin/env node
/**
 * check-scoring.mjs — headless-прогон самотестов движка подсчёта баллов.
 *
 * Запуск из корня репозитория:  node tools/check-scoring.mjs
 * Код возврата: 0 — все кейсы пройдены, 1 — есть упавшие кейсы или движок не загрузился.
 *
 * Зачем: `js/scoring-engine.js` — классический скрипт, который вешает API на
 * `window`, а его `runTests()` до сих пор запускался только вручную из
 * контекста страницы (см. AGENTS.md). Здесь тот же файл исполняется в
 * `node:vm` с пустым песочным `window`, поэтому проверка работает без браузера,
 * без сборщика и без установки зависимостей.
 *
 * Что НЕ проверяется: DOM-обвязка (`scoring-ui.js`), отрисовка диалогов и
 * поведение в браузере. Это статический прогон чистой логики движка.
 */
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(here, '..');
const enginePath = process.argv[2]
  ? resolve(process.argv[2])
  : join(repoRoot, 'HealthDiary_Constructor', 'js', 'scoring-engine.js');

let source;
try {
  source = readFileSync(enginePath, 'utf8');
} catch (error) {
  console.error(`Не удалось прочитать движок подсчёта: ${enginePath}`);
  console.error(String(error && error.message ? error.message : error));
  process.exit(1);
}

const sandbox = { console };
sandbox.window = sandbox;
sandbox.globalThis = sandbox;

let engine;
try {
  vm.createContext(sandbox);
  vm.runInContext(source, sandbox, { filename: enginePath });
  engine = sandbox.HealthDiaryScoringEngine;
} catch (error) {
  console.error('Движок подсчёта не загрузился:');
  console.error(String(error && error.stack ? error.stack : error));
  process.exit(1);
}

if (!engine || typeof engine.runTests !== 'function') {
  console.error('В движке нет HealthDiaryScoringEngine.runTests() — контракт изменился.');
  process.exit(1);
}

let result;
try {
  result = engine.runTests();
} catch (error) {
  console.error('runTests() бросил исключение:');
  console.error(String(error && error.stack ? error.stack : error));
  process.exit(1);
}

const cases = Array.isArray(result && result.cases) ? result.cases : [];
const failed = cases.filter((item) => !item || item.pass !== true);

const width = 62;
console.log('─'.repeat(width));
console.log(`HealthDiary — самотесты движка подсчёта (v${engine.version || '?'})`);
console.log('─'.repeat(width));
for (const item of failed) {
  console.log(`  FAIL ${item && item.name ? item.name : '(без имени)'}`);
  if (item && item.detail) console.log(`       ${item.detail}`);
}
console.log(`  ${result && result.passed != null ? result.passed : cases.length - failed.length} из ${
  result && result.total != null ? result.total : cases.length
} кейсов пройдено`);
console.log('─'.repeat(width));

if (failed.length || (result && result.ok !== true)) {
  console.log(`ПРОВАЛЕНО: ${failed.length || 'ok=false'}`);
  process.exit(1);
}

console.log('ВСЁ ЧИСТО');
