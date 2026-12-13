/* Мост «кабинет врача → очередь администратора»: smoke без браузера.
   Загружаем js/kb-documents.js в vm с заглушками document/localStorage и
   проверяем контракт, на который рассчитывает admin-store.js:

   - hdKbPushPending пишет ровно те поля, что читает hdAdmSyncPending;
   - ключи очереди и решений совпадают с константами admin-store.js;
   - заявка, отправленная врачом, лежит в очереди админки по её ключу;
   - hdKbDecisionFor находит решение администратора по sourceRef, docId, sha256;
   - hdKbSubmissionStatus отдаёт подпись и класс для карточки документа;
   - очередь не растёт бесконечно (срез 60) и не плодит дубли по id.

   Запуск: node tools/kb-bridge-smoke.mjs
*/
import fs from 'node:fs';
import vm from 'node:vm';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const file = path.join(root, 'HealthDiary_Constructor', 'js', 'kb-documents.js');
const adminFile = path.join(root, 'HealthDiary_Constructor', 'js', 'admin-store.js');

let passed = 0;
const failures = [];
function ok(condition, title, detail) {
    if (condition) {
        passed += 1;
        return;
    }
    failures.push(detail ? title + ' — ' + detail : title);
}

const storage = new Map();
const localStorage = {
    getItem: (key) => (storage.has(key) ? storage.get(key) : null),
    setItem: (key, value) => storage.set(key, String(value)),
    removeItem: (key) => storage.delete(key),
    clear: () => storage.clear(),
};

const document = {
    readyState: 'loading',
    addEventListener() {},
    getElementById() {
        return null;
    },
};

const context = vm.createContext({
    localStorage,
    document,
    window: {},
    console,
    Date,
    Math,
    JSON,
    Number,
    String,
    Array,
    Object,
    RegExp,
    Error,
    isNaN,
    isFinite,
    parseInt,
    parseFloat,
    setTimeout,
    clearTimeout,
});

vm.runInContext(fs.readFileSync(file, 'utf8'), context, { filename: file });

const run = (expression) => vm.runInContext(expression, context);

ok(run('typeof hdKbPushPending') === 'function', 'hdKbPushPending определена');
ok(run('typeof hdKbDecisionFor') === 'function', 'hdKbDecisionFor определена');
ok(run('typeof hdKbSubmissionStatus') === 'function', 'hdKbSubmissionStatus определена');
ok(run('typeof hdKbRenderReview') === 'function', 'hdKbRenderReview определена');
ok(run('HD_KB_PENDING_KEY') === 'hdAdminPending', 'ключ очереди совпадает с читателем админки');
ok(run('HD_KB_DECISIONS_KEY') === 'hdAdminDecisions', 'ключ решений совпадает с зеркалом писем');

/* 1. Заявка пишется в очередь с полным набором полей. */
run(`hdKbPushPending({
    id: 'kb-test-1',
    title: 'Методика оценки боли',
    fileName: 'pain-2025.pdf',
    surveyId: 's-pain',
    rights: 'permitted',
    sha256: 'a'.repeat(64),
    sizeBytes: 2048,
    pageCount: 6,
    mimeType: 'application/pdf',
    originalKind: 'pdf',
    author: 'Ирина Соколова',
    authorEmail: 'i.sokolova@clinic.ru',
    documentId: 'doc-1',
    note: 'Заявка из кабинета врача',
    at: '2026-01-10T09:00:00.000Z'
})`);

const saved = run('JSON.stringify(hdKbPendingList()[0])');
const item = JSON.parse(saved);
const expectedKeys = [
    'id', 'title', 'fileName', 'surveyId', 'rights', 'sha256', 'sizeBytes',
    'pageCount', 'mimeType', 'originalKind', 'author', 'authorEmail', 'at',
    'text', 'note', 'documentId',
];
for (const key of expectedKeys) {
    ok(Object.prototype.hasOwnProperty.call(item, key), 'поле заявки: ' + key);
}
ok(item.title === 'Методика оценки боли', 'название сохраняется как есть');
ok(item.originalKind === 'pdf', 'вид оригинала сохраняется для просмотра');
ok(item.documentId === 'doc-1', 'id документа сервера сохраняется ссылкой');

/* 2. Повтор с тем же id не создаёт дубль. */
ok(run("hdKbPushPending({id: 'kb-test-1', title: 'Дубль'})") === null, 'повтор id возвращает null');
ok(run('hdKbPendingList().length') === 1, 'дубль не попал в очередь');

/* 3. Пока решения нет — статус «на проверке». */
ok(run("hdKbSubmissionStatus('doc-1').label") === 'На проверке у администратора', 'без решения — на проверке');
ok(run("hdKbSubmissionStatus('doc-1').cls") === 'kb-pill-info', 'класс подписи ожидания');
ok(run("hdKbSubmissionStatus('doc-нет-такого')") === null, 'чужой документ без подписи');

/* 4. Решение администратора видно по каждому из трёх ключей. */
const decisions = [
    { sourceRef: 'kb-test-1', docId: 'doc-1', sha256: 'a'.repeat(64), state: 'approved', body: 'Документ подключён.' },
];
localStorage.setItem('hdAdminDecisions', JSON.stringify(decisions));
ok(run("hdKbSubmissionStatus('doc-1').label") === 'Одобрен, в RAG', 'решение по sourceRef видно врачу');
ok(run("hdKbSubmissionStatus('doc-1').cls") === 'kb-pill-ok', 'класс одобрения');

localStorage.setItem('hdAdminDecisions', JSON.stringify([{ docId: 'doc-1', state: 'rejected', comment: 'Нет подписи автора.' }]));
ok(run("hdKbSubmissionStatus('doc-1').label") === 'Возвращён с замечаниями', 'решение по docId видно врачу');
ok(run("hdKbSubmissionStatus('doc-1').cls") === 'kb-pill-warn', 'класс возврата');

localStorage.setItem('hdAdminDecisions', JSON.stringify([{ sha256: 'a'.repeat(64), state: 'rejected', comment: 'Нужны права.' }]));
ok(run("hdKbSubmissionStatus('doc-1').label") === 'Возвращён с замечаниями', 'решение по sha256 видно врачу');

/* 5. Порядок поиска: сначала заявка, потом документ, потом контрольная сумма. */
localStorage.setItem('hdAdminDecisions', JSON.stringify([
    { sourceRef: 'kb-test-1', state: 'approved' },
    { docId: 'doc-1', state: 'rejected' },
]));
ok(run("hdKbSubmissionStatus('doc-1').label") === 'Одобрен, в RAG', 'sourceRef приоритетнее docId');

/* 6. Очередь ограничена 60 записями, свежие — первыми. */
localStorage.clear();
run(`for (let i = 0; i < 70; i += 1) {
    hdKbPushPending({ id: 'kb-bulk-' + i, title: 'Документ ' + i, documentId: 'doc-bulk-' + i });
}`);
ok(run('hdKbPendingList().length') === 60, 'очередь срезана до 60');
ok(run("hdKbPendingList()[0].id") === 'kb-bulk-69', 'последняя заявка сверху');
ok(run("hdKbSubmissionOf('doc-bulk-69').title") === 'Документ 69', 'заявка документа находится');

/* 7. Пустой и битый localStorage не ломают панель. */
localStorage.setItem('hdAdminPending', '{ это не json');
ok(run('hdKbPendingList().length') === 0, 'битый JSON даёт пустую очередь');
ok(run("hdKbSubmissionStatus('doc-1')") === null, 'битый JSON не ломает подпись');
ok(run("hdKbRenderReview() === undefined") === true, 'рендер без хоста молчит');
ok(run("typeof hdKbDecisionFor(null)") === 'object', 'hdKbDecisionFor(null) не падает');

/* 8. Предпросмотр честно различает форматы: браузер показывает не все. */
ok(run("hdKbViewable({extension: 'pdf'})") === true, 'PDF открывается в браузере');
ok(run("hdKbViewable({fileName: 'photo.png'})") === true, 'картинка открывается по расширению файла');
ok(run("hdKbViewable({extension: 'md'})") === true, 'Markdown открывается как текст');
ok(run("hdKbViewable({fileName: 'protocol.docx'})") === false, 'DOCX не открывается — предлагаем скачать');
ok(run("hdKbViewable({})") === false, 'без расширения просмотр не обещаем');
ok(run('hdKbViewable(null)') === false, 'hdKbViewable(null) не падает');

/* 9. Контракт ключей: значения админки вычитываем из её исходника, а не
   сравниваем с литералами этого файла — иначе рассинхрон снова пройдёт молча. */
const adminSource = fs.readFileSync(adminFile, 'utf8');
const admPendingKey = (adminSource.match(/const HD_ADM_PENDING_KEY = '([^']+)'/) || [])[1];
const admDecisionsKey = (adminSource.match(/const HD_ADM_DECISIONS_KEY = '([^']+)'/) || [])[1];
ok(typeof admPendingKey === 'string' && admPendingKey.length > 0, 'HD_ADM_PENDING_KEY найдена в admin-store.js');
ok(typeof admDecisionsKey === 'string' && admDecisionsKey.length > 0, 'HD_ADM_DECISIONS_KEY найдена в admin-store.js');
ok(run('HD_KB_PENDING_KEY') === admPendingKey, 'ключ очереди совпадает с HD_ADM_PENDING_KEY', String(run('HD_KB_PENDING_KEY')) + ' ≠ ' + admPendingKey);
ok(run('HD_KB_DECISIONS_KEY') === admDecisionsKey, 'ключ решений совпадает с HD_ADM_DECISIONS_KEY', String(run('HD_KB_DECISIONS_KEY')) + ' ≠ ' + admDecisionsKey);

/* 10. Сквозная проверка моста: заявка врача видна админке по её собственному ключу. */
localStorage.clear();
run(`hdKbPushPending({ id: 'kb-e2e-1', title: 'Сквозная заявка', documentId: 'doc-e2e-1', at: '2026-01-11T09:00:00.000Z' })`);
const admQueueRaw = localStorage.getItem(admPendingKey);
let admQueue = null;
try {
    admQueue = admQueueRaw ? JSON.parse(admQueueRaw) : null;
} catch (error) {
    admQueue = null;
}
ok(Array.isArray(admQueue) && admQueue.some(record => record && record.id === 'kb-e2e-1'), 'заявка врача лежит в очереди админки по ключу ' + admPendingKey);
ok(run("hdKbPendingList()[0].id") === 'kb-e2e-1', 'заявка остаётся первой в очереди врача');

console.log('');
if (failures.length) {
    console.log('Провалено проверок: ' + failures.length);
    for (const failure of failures) console.log('  FAIL ' + failure);
    process.exitCode = 1;
} else {
    console.log('Проверено проверок: ' + passed);
    console.log('Мост «врач → администратор» согласован с admin-store.js.');
}
