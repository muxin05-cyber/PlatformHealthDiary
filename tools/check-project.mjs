#!/usr/bin/env node
/**
 * check-project.mjs — статические проверки HealthDiary_Constructor.
 *
 * Запуск из корня репозитория:  node tools/check-project.mjs
 * Код возврата: 0 — всё в порядке, 1 — есть проблемы.
 *
 * Что проверяется:
 *   1. Синтаксис всех js/*.js (компиляция без выполнения).
 *   2. css/style.css: набор и порядок @import соответствует файлам 01–08.
 *   3. Существование локальных ссылок в HTML (script src, link href, img src).
 *   4. Существование локальных url(...) в CSS.
 *   5. Точный набор и порядок модулей на каждой странице (см. PAGES).
 *   6. Нет «осиротевших» js/*.js, которые не подключены ни на одной странице.
 *   7. На страницах приложения все <script src> подключены с defer.
 *
 * Почему список страниц задан явно. Порядок <script> — часть контракта: поздние
 * файлы переопределяют функции ранних (см. CONTEXT.md, раздел 4, и AGENTS.md).
 * Раньше здесь был один общий список из 18 модулей, а «хвостовые» файлы
 * (storage.js, scoring-engine.js, scoring-ui.js, router.js, builder-preview-fixes.js,
 * builder-form-polish.js, kb-documents.js) и страницы admin.html не проверялись
 * вовсе — перестановка в них проходила молча. Теперь порядок зафиксирован для
 * каждой страницы отдельно.
 */
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const here = dirname(fileURLToPath(import.meta.url));
const repoRoot = resolve(here, '..');
const project = process.argv[2]
  ? resolve(process.argv[2])
  : join(repoRoot, 'HealthDiary_Constructor');

const problems = [];
const lines = [];
let checks = 0;

const ok = (msg) => lines.push(`  ok   ${msg}`);
const fail = (msg) => {
  problems.push(msg);
  lines.push(`  FAIL ${msg}`);
};
const section = (msg) => lines.push(`\n${msg}`);

if (!existsSync(project)) {
  console.error(`Не найден каталог проекта: ${project}`);
  process.exit(1);
}

const stripBom = (s) => s.replace(/^\uFEFF/, '');
const isLocal = (ref) =>
  ref && !/^(?:[a-z]+:|\/\/|#|data:|javascript:|mailto:)/i.test(ref);
const cleanRef = (ref) => ref.split('#')[0].split('?')[0].trim();
const baseName = (ref) => ref.split('/').pop();

/* ---------- 0. Канонический порядок модулей по страницам ---------- */

/**
 * Ядро: одинаковый префикс на всех страницах приложения. Порядок менять
 * нельзя — это и есть проверяемый контракт.
 */
const CORE = [
  'storage.js',
  'app-state-dashboard.js',
  'app-builder-core.js',
  'app-creation-options-profile.js',
  'app-auth-and-roles.js',
  'app-analytics-and-platform.js',
  'app-creation-flow.js',
  'builder-interaction-polish.js',
  'builder-section-frame.js',
  'builder-section-connection-geometry.js',
  'builder-connection-routing.js',
  'builder-answer-routing.js',
  'builder-question-media-preview.js',
  'builder-question-settings.js',
  'builder-branching-scoring.js',
  'builder-advanced-functions.js',
  'builder-option-settings-dialog.js',
  'builder-dialog-behavior.js',
  'builder-medical-methodology.js',
];

const DASHBOARD_APP = CORE.slice(1).filter((name) => name !== 'storage.js');

/**
 * Ожидаемый набор скриптов для каждой страницы — в том порядке, в котором они
 * обязаны идти. Пустой массив означает «у страницы нет внешних модулей»
 * (roles.html и superadmin.html — самодостаточные страницы с инлайн-скриптами).
 */
const PAGES = {
  'index.html': [...CORE, 'router.js'],
  'login.html': [...CORE, 'router.js'],
  'analytics.html': [...CORE, 'router.js'],
  'create.html': [...CORE, 'router.js', 'builder-form-polish.js'],
  'builder.html': [
    ...CORE,
    'scoring-engine.js',
    'scoring-ui.js',
    'router.js',
    'builder-preview-fixes.js',
    'builder-form-polish.js',
  ],
  'dashboard.html': [
    'storage.js',
    'scoring-engine.js',
    ...DASHBOARD_APP,
    'kb-documents.js',
    'router.js',
  ],
  'admin.html': [
    'admin-store.js',
    'admin-ui.js',
    'admin-docs.js',
    'admin-review.js',
    'admin-knowledge.js',
    'admin-server.js',
  ],
  'roles.html': [],
  'superadmin.html': [],
};

/* ---------- 1. Синтаксис JS ---------- */
section('JS');
const jsDir = join(project, 'js');
const jsFiles = readdirSync(jsDir).filter((f) => f.endsWith('.js')).sort();
{
  let syntaxOk = true;
  for (const file of jsFiles) {
    const src = stripBom(readFileSync(join(jsDir, file), 'utf8'));
    checks++;
    try {
      new vm.Script(src, { filename: file });
    } catch (err) {
      syntaxOk = false;
      fail(`синтаксис js/${file}: ${err.message}`);
    }
  }
  if (syntaxOk) ok(`${jsFiles.length} файлов js/*.js компилируются`);
}

/* ---------- 2. CSS-загрузчик ---------- */
section('CSS');
const cssDir = join(project, 'css');
const entryPath = join(cssDir, 'style.css');
if (!existsSync(entryPath)) {
  fail('отсутствует css/style.css');
} else {
  checks++;
  const entry = stripBom(readFileSync(entryPath, 'utf8'));
  const imports = [...entry.matchAll(/@import\s+url\(\s*["']?([^"')]+)["']?\s*\)/gi)].map(
    (m) => m[1],
  );
  const parts = readdirSync(cssDir).filter((f) => /^\d\d-.+\.css$/.test(f)).sort();
  const cssOkBefore = problems.length;

  if (imports.length !== parts.length) {
    fail(`style.css импортирует ${imports.length} файлов, а частей найдено ${parts.length}`);
  }
  for (const part of parts) {
    if (!imports.includes(part)) fail(`css/${part} не импортирован в style.css`);
  }
  const positions = imports.map((i) => parts.indexOf(i)).filter((i) => i >= 0);
  const sorted = positions.every((v, i) => i === 0 || positions[i - 1] < v);
  if (!sorted) fail('порядок @import в css/style.css нарушает нумерацию 01–08');
  for (const imp of imports) {
    if (!existsSync(join(cssDir, imp))) fail(`css/style.css импортирует несуществующий ${imp}`);
  }
  if (problems.length === cssOkBefore) {
    ok(`css/style.css: ${imports.length} импортов, порядок 01–08 сохранён`);
  }
}

/* ---------- 3. Локальные url() в CSS ---------- */
{
  const cssFiles = readdirSync(cssDir).filter((f) => f.endsWith('.css'));
  let checked = 0;
  for (const file of cssFiles) {
    const src = stripBom(readFileSync(join(cssDir, file), 'utf8'));
    for (const m of src.matchAll(/url\(\s*["']?([^"')]+)["']?\s*\)/gi)) {
      const ref = cleanRef(m[1]);
      if (!isLocal(ref)) continue;
      checks++;
      checked++;
      if (!existsSync(resolve(cssDir, ref))) fail(`css/${file}: url() → отсутствует ${ref}`);
    }
  }
  ok(`css/*.css: локальные url() проверены (${checked})`);
}

/* ---------- 4. HTML: ссылки, порядок модулей, defer ---------- */
section('HTML');
const htmlFiles = readdirSync(project).filter((f) => f.endsWith('.html')).sort();
const referencedScripts = new Set();

for (const page of htmlFiles) {
  const src = stripBom(readFileSync(join(project, page), 'utf8'));
  checks++;

  const scripts = [...src.matchAll(/<script\b[^>]*\bsrc\s*=\s*["']([^"']+)["']/gi)].map((m) => m[1]);
  const links = [...src.matchAll(/<link\b[^>]*\bhref\s*=\s*["']([^"']+)["']/gi)].map((m) => m[1]);
  const imgs = [...src.matchAll(/<img\b[^>]*\bsrc\s*=\s*["']([^"']+)["']/gi)].map((m) => m[1]);

  for (const ref of [...scripts, ...links, ...imgs]) {
    const p = cleanRef(ref);
    if (!isLocal(p)) continue;
    if (!existsSync(resolve(project, p))) fail(`${page}: ссылка на отсутствующий файл ${ref}`);
  }

  const included = scripts.map(baseName).filter((n) => jsFiles.includes(n));
  included.forEach((n) => referencedScripts.add(n));

  const expected = PAGES[page];
  if (!expected) {
    fail(`${page}: страница не описана в PAGES (порядок модулей не проверяется)`);
    continue;
  }

  const pageProblemsBefore = problems.length;

  if (included.length !== expected.length) {
    fail(
      `${page}: подключено ${included.length} модулей, ожидалось ${expected.length} — ` +
        `(${included.join(', ')})`,
    );
  }

  const dupe = included.find((n, i) => included.indexOf(n) !== i);
  if (dupe) fail(`${page}: модуль подключён дважды (${dupe})`);

  const limit = Math.max(included.length, expected.length);
  for (let i = 0; i < limit; i++) {
    if (included[i] !== expected[i]) {
      fail(
        `${page}: позиция ${i + 1} — подключён ${included[i] || '(нет)'}, ` +
          `ожидался ${expected[i] || '(нет)'}`,
      );
      break;
    }
  }

  /* Страницы приложения грузят модули с defer: порядок задаётся разметкой,
     а не блокировкой парсинга. */
  if (expected.length >= 10) {
    const withoutDefer = [...src.matchAll(/<script\b[^>]*\bsrc\s*=\s*["']([^"']+)["'][^>]*>/gi)]
      .filter((m) => !/\bdefer\b/i.test(m[0]))
      .map((m) => baseName(m[1]));
    if (withoutDefer.length) {
      fail(`${page}: без defer подключены ${withoutDefer.join(', ')}`);
    }
  }

  if (problems.length === pageProblemsBefore) {
    ok(`${page}: ${expected.length} модулей в каноническом порядке`);
  }
}

/* ---------- 5. Осиротевшие модули ---------- */
{
  const orphans = jsFiles.filter((f) => !referencedScripts.has(f));
  checks++;
  if (orphans.length) {
    fail(`js/*.js не подключены ни на одной странице: ${orphans.join(', ')}`);
  } else {
    ok(`все ${jsFiles.length} файлов js/*.js подключены хотя бы на одной странице`);
  }
}

/* ---------- Итог ---------- */
const width = 62;
console.log('─'.repeat(width));
console.log(`HealthDiary — статическая проверка (${checks} проверок)`);
console.log('─'.repeat(width));
console.log(lines.join('\n'));
console.log('─'.repeat(width));

if (problems.length) {
  console.log(`ПРОВАЛЕНО: ${problems.length}`);
  process.exit(1);
}
console.log('ВСЁ ЧИСТО');
