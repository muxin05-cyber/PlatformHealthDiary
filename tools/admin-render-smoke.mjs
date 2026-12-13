/* Проверка рендера экранов админ-панели без браузера.
   Загружает admin-store.js + admin-ui.js + экраны в vm с заглушкой DOM и
   прогоняет render()/chrome() каждого экрана на всех маршрутах.

   Ловит то, чего не видит статическая проверка синтаксиса: обращения к
   несуществующим полям, «undefined» и «[object Object]» в разметке,
   кнопки data-act без обработчика.

   Запуск: node tools/admin-render-smoke.mjs */

import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const jsDir = path.join(root, 'HealthDiary_Constructor', 'js');

const files = [
    'admin-store.js',
    'admin-ui.js',
    'admin-docs.js',
    'admin-review.js',
    'admin-knowledge.js'
];

const memory = new Map();
const localStorageStub = {
    getItem: key => (memory.has(key) ? memory.get(key) : null),
    setItem: (key, value) => { memory.set(key, String(value)); },
    removeItem: key => { memory.delete(key); },
    clear: () => { memory.clear(); }
};

/* Минимальный DOM: экраны только собирают строки, поэтому нужен лишь
   настолько большой document, чтобы модули загрузились без запуска boot. */
const classListStub = { add() {}, remove() {}, toggle() { return false; }, contains() { return false; } };
const documentStub = {
    readyState: 'loading',
    activeElement: null,
    body: { classList: classListStub, appendChild() {} },
    addEventListener() {},
    removeEventListener() {},
    getElementById() { return null; },
    querySelector() { return null; },
    querySelectorAll() { return []; },
    createElement() {
        return {
            style: {}, classList: classListStub, setAttribute() {}, appendChild() {},
            addEventListener() {}, remove() {}, focus() {}
        };
    }
};

const sandbox = {
    document: documentStub,
    location: { hash: '', replace() {}, href: 'http://127.0.0.1/admin.html' },
    window: {
        scrollY: 0, addEventListener() {}, removeEventListener() {},
        matchMedia() { return { matches: false, addEventListener() {} }; }
    },
    navigator: { clipboard: null },
    localStorage: localStorageStub,
    console,
    Date,
    Math,
    JSON,
    Number,
    String,
    Array,
    Object,
    RegExp,
    isFinite,
    isNaN,
    parseInt,
    parseFloat,
    encodeURIComponent,
    decodeURIComponent,
    setTimeout,
    clearTimeout
};
sandbox.globalThis = sandbox;

const context = vm.createContext(sandbox);

for (const name of files) {
    const source = fs.readFileSync(path.join(jsDir, name), 'utf8');
    try {
        vm.runInContext(source, context, { filename: name });
    } catch (error) {
        console.log('Не удалось загрузить ' + name + ': ' + error.message);
        process.exitCode = 1;
        process.exit(1);
    }
}

const probe = `(function () {
    var problems = [];
    var missing = [];
    var seen = {};
    var count = 0;

    if (typeof hdAdmLoad !== 'function') return { problems: ['нет hdAdmLoad'], missing: [], acts: 0, renders: 0 };
    hdAdmLoad(true);

    var routes = [
        { key: 'dashboard', id: '', tab: '', query: {} },
        { key: 'documents', id: '', tab: '', query: {} },
        { key: 'documents', id: '', tab: '', query: { status: 'uploaded' } },
        { key: 'documents', id: '', tab: '', query: { status: 'rejected' } },
        { key: 'documents', id: '', tab: '', query: { status: 'indexed' } },
        { key: 'review', id: '', tab: '', query: {} },
        { key: 'review', id: '', tab: '', query: { show: 'decided' } },
        { key: 'cards', id: '', tab: '', query: {} },
        { key: 'search', id: '', tab: '', query: {} },
        { key: 'index', id: '', tab: '', query: {} },
        { key: 'letters', id: '', tab: '', query: {} },
        { key: 'letter', id: 'lt-1', tab: '', query: {} },
        { key: 'letter', id: 'lt-2', tab: '', query: {} },
        { key: 'letter', id: 'нет-такого', tab: '', query: {} },
        { key: 'audit', id: '', tab: '', query: {} },
        { key: 'settings', id: '', tab: '', query: {} }
    ];

    hdAdm.state.documents.forEach(function (doc) {
        ['view', 'text', 'chunks', 'qa', 'history'].forEach(function (tab) {
            routes.push({ key: 'doc', id: doc.id, tab: tab, query: {} });
        });
        routes.push({ key: 'review', id: doc.id, tab: '', query: {} });
    });

    function scan(key, html) {
        count += 1;
        if (html.length < 40) { problems.push(key + ': пустая разметка'); return; }
        if (html.indexOf('undefined') >= 0) problems.push(key + ': в разметке «undefined»');
        if (html.indexOf('NaN') >= 0) problems.push(key + ': в разметке «NaN»');
        if (html.indexOf('[object Object]') >= 0) problems.push(key + ': в разметке объект вместо значения');
        if (/\\s(?:id|class|data-act|data-id|href)=""/.test(html)) problems.push(key + ': пустой атрибут');
        if (html.indexOf('Infinity') >= 0) problems.push(key + ': в разметке «Infinity»');
        if (html.indexOf('Invalid') >= 0) problems.push(key + ': в разметке «Invalid» (дата или число не разобрались)');
        var re = /data-act="([^"]+)"/g;
        var match;
        while ((match = re.exec(html))) { seen[match[1]] = (seen[match[1]] || 0) + 1; }
    }

    routes.forEach(function (route) {
        var screen = admScreens[route.key];
        if (!screen) { problems.push('нет экрана ' + route.key); return; }
        var label = route.key + (route.id ? '/' + route.id : '') + (route.tab ? '/' + route.tab : '');
        try {
            scan(label, String(screen.render(route) || ''));
        } catch (error) {
            problems.push(label + ': ' + error.message);
        }
        if (typeof screen.chrome === 'function') {
            try {
                var chrome = screen.chrome(route);
                if (!chrome || typeof chrome.title !== 'string' || !chrome.title) {
                    problems.push(label + '.chrome: нет заголовка');
                }
            } catch (error) {
                problems.push(label + '.chrome: ' + error.message);
            }
        }
    });

    /* Полигон поиска: экран с непустой выдачей и обеими частями промпта. */
    var found = hdAdmSearch('усталость не проходит после отдыха');
    if (!found.ok) problems.push('поиск в полигоне не сработал: ' + found.message);
    admSearchState.result = found;
    admSearchState.part = 'stable';
    try {
        scan('search/result', String(admScreens.search.render({ key: 'search', id: '', tab: '', query: {} }) || ''));
    } catch (error) {
        problems.push('search/result: ' + error.message);
    }
    admSearchState.part = 'volatile';
    try {
        scan('search/prompt', String(admScreens.search.render({ key: 'search', id: '', tab: '', query: {} }) || ''));
    } catch (error) {
        problems.push('search/prompt: ' + error.message);
    }
    admSearchState.result = null;
    admSearchState.part = 'stable';

    Object.keys(seen).forEach(function (act) {
        if (!admActions[act]) missing.push(act);
    });

    return {
        problems: problems,
        missing: missing,
        acts: Object.keys(seen).length,
        renders: count,
        screens: Object.keys(admScreens).length
    };
})()`;

let outcome;
try {
    outcome = vm.runInContext(probe, context);
} catch (error) {
    console.log('Прогон упал: ' + error.message);
    process.exitCode = 1;
    process.exit(1);
}

const report = [];
if (outcome.screens !== 11) report.push('экранов зарегистрировано ' + outcome.screens + ', ожидалось 11');
if (outcome.problems.length) report.push('ошибки рендера:\n    ' + outcome.problems.join('\n    '));
if (outcome.missing.length) report.push('data-act без обработчика: ' + outcome.missing.join(', '));

console.log('Отрисовано маршрутов: ' + outcome.renders + ', экранов: ' + outcome.screens +
    ', действий в разметке: ' + outcome.acts);

if (report.length) {
    console.log('ПРОВАЛЕНО:');
    report.forEach(line => console.log('  ✗ ' + line));
    process.exitCode = 1;
} else {
    console.log('Все экраны отрисовываются, все кнопки имеют обработчики.');
}
