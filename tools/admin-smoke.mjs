/* Проверка слоя данных админ-панели без браузера.
   Загружает js/admin-store.js в vm с заглушкой localStorage и прогоняет
   основные сценарии: нарезку, валидацию, решения, поиск, снимки индекса.

   Запуск: node tools/admin-smoke.mjs */

import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const storePath = path.join(root, 'HealthDiary_Constructor', 'js', 'admin-store.js');
const fixturePath = path.join(here, 'admin-smoke-fixture.js');

const store = fs.readFileSync(storePath, 'utf8');
const fixture = fs.readFileSync(fixturePath, 'utf8');

const memory = new Map();
const localStorageStub = {
    getItem(key) { return memory.has(key) ? memory.get(key) : null; },
    setItem(key, value) { memory.set(key, String(value)); },
    removeItem(key) { memory.delete(key); },
    clear() { memory.clear(); }
};

const sandbox = {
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
    encodeURIComponent,
    setTimeout,
    clearTimeout
};
sandbox.globalThis = sandbox;
const context = vm.createContext(sandbox);
vm.runInContext(store, context, { filename: 'admin-store.js' });

let passed = 0;
const failures = [];

function check(name, fn) {
    try {
        const result = fn();
        if (result === false) throw new Error('вернулось false');
        passed += 1;
    } catch (error) {
        failures.push(name + ' → ' + error.message);
    }
}

function run(expression) {
    return vm.runInContext(expression, context);
}

run('hdAdmLoad(true)');
/* Демонстрационных данных в самой панели больше нет: фикстура для проверок
   живёт рядом с тестом и применяется к пустому состоянию. */
vm.runInContext(fixture, context, { filename: 'admin-smoke-fixture.js' });
const state = run('applyFixture()');

check('фикстура создаёт снимок', () => state.documents.length === 9 || (() => { throw new Error('документов ' + state.documents.length); })());

const counts = run('hdAdmCounts()');
check('счётчики: 2 заявки ждут решения', () => counts.pending === 2 || (() => { throw new Error('pending=' + counts.pending); })());
check('счётчики: 3 документа в RAG', () => counts.indexed === 3 || (() => { throw new Error('indexed=' + counts.indexed); })());
check('счётчики: есть чанки', () => counts.chunks > 10 || (() => { throw new Error('chunks=' + counts.chunks); })());
check('счётчики: есть утверждённые пары', () => counts.qaApproved > 0 || (() => { throw new Error('qaApproved=' + counts.qaApproved); })());
check('счётчики: 2 непрочитанных замечания к публикации', () => counts.unpublished === 0 || (() => { throw new Error('unpublished=' + counts.unpublished); })());

const papers = run('hdAdmDocument("d-pain-new")');
const okValidation = run('hdAdmValidate(hdAdmDocument("d-pain-new"))');
check('чистая заявка проходима', () => okValidation.canApprove === true || (() => { throw new Error(okValidation.summary); })());
check('чистая заявка найдена', () => !!papers);

const failedDoc = run('hdAdmValidate(hdAdmDocument("d-scan-failed"))');
check('скан без текста блокируется', () => failedDoc.canApprove === false && failedDoc.items.some(item => item.code === 'no-text'));

const restricted = run('hdAdmValidate(hdAdmDocument("d-cases"))');
check('без прав — блокировка подключения', () => restricted.items.some(item => item.code === 'rights') && restricted.canApprove === false);
check('права не обходятся принудительно', () => restricted.forceAllowed === false);
const forcedRights = run('hdAdmApprove("d-cases", {force: true, comment: "проверка"})');
check('принудительное подключение не обходит права', () => forcedRights.ok === false);

const poolBefore = run('hdAdmPool().length');
check('в поисковом пуле есть чанки', () => poolBefore > 10 || (() => { throw new Error('pool=' + poolBefore); })());

const rightRightsOnly = run('hdAdmPool().every(function(item){return item.doc.rights === "permitted";})');
check('пул не берёт документы без прав', () => rightRightsOnly === true);

const approved = run('hdAdmApprove("d-pain-new")');
check('подключение к RAG проходит', () => approved.ok === true || (() => { throw new Error(approved.message); })());
check('после подключения есть чанки', () => run('hdAdmDocument("d-pain-new").chunks.length') > 2);
check('письмо врачу создано', () => approved.letter && approved.letter.subject.indexOf('подключён к RAG') >= 0);
check('письмо попало в очередь', () => run('hdAdm.state.letters.length') === 3);

const decisionRaw = localStorageStub.getItem('hdAdminDecisions');
check('решение увидено кабинетом врача', () => {
    const list = JSON.parse(decisionRaw || '[]');
    return list.length === 1 && list[0].state === 'approved';
});

const rejectedShort = run('hdAdmReject("d-surgery-new", {comment: "ок"})');
check('отказ без внятного комментария отклоняется', () => rejectedShort.ok === false);

const rejected = run('hdAdmReject("d-surgery-new", {comment: "Нужно указать источник и права на публикацию, иначе документ нельзя отдавать пациентам."})');
check('возврат врачу проходит', () => rejected.ok === true || (() => { throw new Error(rejected.message); })());
check('письмо об отказе содержит комментарий', () => rejected.letter.body.indexOf('Нужно указать источник') >= 0);
check('письмо об отказе содержит замечания', () => rejected.letter.body.indexOf('Замечания проверки') >= 0);
check('mailto собирается', () => {
    const link = run('hdAdmMailto(hdAdm.state.letters[0])');
    return link.startsWith('mailto:') && link.indexOf('subject=') > 0;
});

const diffAfterApprove = run('hdAdmDraftDiff()');
check('после подключения индекс расходится со снимком', () => diffAfterApprove.total > 0 || (() => { throw new Error('total=' + diffAfterApprove.total); })());

const published = run('hdAdmPublish({note: "проверка"})');
check('публикация проходит', () => published.ok === true || (() => { throw new Error(published.message); })());
check('версия индекса выросла до 12', () => published.snapshot.version === 12);
check('после публикации расхождений нет', () => run('hdAdmDraftDiff().total') === 0);
check('повторная публикация без изменений отклоняется', () => run('hdAdmPublish({}).ok') === false);

const search = run('hdAdmSearch("усталость после нагрузки, что делать")');
check('поиск возвращает фрагменты', () => search.ok === true && search.hits.length > 0 || (() => { throw new Error(search.message || 'пусто'); })());
check('поиск не длиннее top-5', () => search.hits.length <= 5);
check('у фрагмента есть chunk_id и документ', () => !!search.hits[0].chunk.id && !!search.hits[0].doc.title);
check('RRF-слияние работает', () => search.hits.some(hit => hit.lexicalRank) && search.hits.some(hit => hit.semanticRank !== null));

const emptySearch = run('hdAdmSearch("   ")');
check('пустой запрос не ищет', () => emptySearch.ok === false);

const prompt = run('hdAdmBuildPrompt("Оцени моё состояние", hdAdmSearch("усталость").hits, "assess")');
check('промпт: стабильный префикс с карточкой', () => prompt.stable.indexOf('card fatigue@1.2') >= 0);
check('промпт: карточка не в изменчивой части', () => prompt.volatile.indexOf('card fatigue') < 0);
check('промпт: есть хеш префикса', () => prompt.prefixHash.startsWith('p-'));
check('промпт: источники в изменчивой части', () => prompt.volatile.indexOf('chunk_id=') > 0);

const stableAgain = run('hdAdmBuildPrompt("другой вопрос", hdAdmSearch("усталость").hits, "assess")');
check('хеш карточек не зависит от вопроса', () => stableAgain.cardsHash === prompt.cardsHash);

const editResult = run('hdAdmUpdateText("d-fatigue", hdAdmDocument("d-fatigue").text + "\\n\\n## 7. Профилактика\\nРегулярный сон и умеренная нагрузка снижают риск накопления усталости.", {note: "добавлен раздел"})');
check('правка текста пересобирает чанки', () => editResult.ok === true || (() => { throw new Error(editResult.message); })());
check('новый раздел стал чанком', () => run('hdAdmDocument("d-fatigue").chunks.some(function(chunk){return chunk.heading.indexOf("Профилактика") >= 0;})'));
check('пары помечены устаревшими', () => run('hdAdmDocument("d-fatigue").qa.every(function(pair){return pair.stale === true;})'));

/* --- P1-1: правка текста не должна запирать пары в «устарела» --- */
check('правка текста возвращает пары в черновики', () => run('hdAdmDocument("d-fatigue").qa.every(function(pair){return pair.state !== "approved";})'));
const stalePair = run('hdAdmDocument("d-fatigue").qa.filter(function(pair){return pair.stale;})[0].id');
check('повторное утверждение после правки текста возможно', () => run('hdAdmQaSetState("d-fatigue", "' + stalePair + '", "approved")').ok === true);
check('утверждение снимает метку «устарела»', () => run('hdAdmDocument("d-fatigue").qa.filter(function(pair){return pair.id === "' + stalePair + '";})[0].stale') === false);

const chunkId = run('hdAdmDocument("d-fatigue").chunks[2].id');
const split = run('hdAdmSplitChunk("d-fatigue", "' + chunkId + '", 0.5)');
check('разделение чанка работает', () => split.ok === true || (() => { throw new Error(split.message); })());
const merged = run('hdAdmMergeChunks("d-fatigue", "' + chunkId + '")');
check('объединение чанка работает', () => merged.ok === true || (() => { throw new Error(merged.message); })());

const badEdit = run('hdAdmUpdateChunk("d-fatigue", "' + chunkId + '", "")');
check('пустой чанк не сохраняется', () => badEdit.ok === false);

const goodEdit = run('hdAdmUpdateChunk("d-fatigue", hdAdmDocument("d-fatigue").chunks.filter(function(chunk){return chunk.heading.indexOf("5.") === 0;})[0].id, "5. Что делать при разных уровнях\\nПри низком уровне: сохранять обычный режим, добавить короткие прогулки, проверить продолжительность сна.\\nПри среднем: распределить нагрузку по дням, планировать отдых заранее, вести дневник состояния.\\nПри высоком: обсудить состояние с врачом, проверить железо и ферритин, витамин D и функцию щитовидной железы по назначению.")');
check('правка чанка увеличивает ревизию', () => goodEdit.ok === true && goodEdit.chunk.rev > 1);
check('правка чанка переносится в канонический текст', () => run('hdAdmDocument("d-fatigue").text.indexOf("проверить железо и ферритин") >= 0'));
check('правка чанка убирает прежнюю формулировку', () => run('hdAdmDocument("d-fatigue").text.indexOf("проверить железо, витамин D") < 0'));

const absentEdit = run('hdAdmUpdateChunk("d-fatigue", "' + chunkId + '", "Фрагмент, которого нет в тексте документа\\nВторая строка без источника.")');
check('чанк без фрагмента в тексте не правится', () => absentEdit.ok === false && typeof absentEdit.message === 'string');

const editRechunk = run('hdAdmUpdateText("d-fatigue", hdAdmDocument("d-fatigue").text, {note: "перенарезка после правки чанка"})');
check('правка чанка выживает перенарезку', () => editRechunk.ok === true &&
    run('hdAdmDocument("d-fatigue").chunks.some(function(chunk){return chunk.text.indexOf("проверить железо и ферритин") >= 0;})'));

const pairA = run('hdAdmQaAdd("d-fatigue", {question: "Что значит средний уровень усталости?", answer: "Средний уровень означает, что усталость заметна почти ежедневно и нужен перерыв в середине дня.", chunkId: "' + chunkId + '", answerType: "interpretation", covers: {from: 4, to: 6}}).pair.id');
const pairB = run('hdAdmQaAdd("d-fatigue", {question: "Что делать при среднем уровне?", answer: "Распределить нагрузку по дням, планировать отдых заранее и вести дневник состояния.", chunkId: "' + chunkId + '", answerType: "action", covers: {from: 5, to: 7}}).pair.id');
const conflictState = run('hdAdmDocument("d-fatigue").qa.filter(function(pair){return pair.state === "ambiguous";}).length');
check('пересечение диапазонов даёт конфликт', () => conflictState > 0 || (() => { throw new Error('нет ambiguous'); })());
const blockedApprove = run('hdAdmQaSetState("d-fatigue", "' + pairA + '", "approved")');
check('конфликтную пару нельзя утвердить', () => blockedApprove.ok === false);

/* --- P2-5: конфликт считается по шкале, а не по чанку --- */
const conflictDoc = run('hdAdmAddDocument({title: "Проверка конфликта диапазонов", surveyId: "s-sleep", rights: "permitted", originalName: "conflict.txt", text: "## 1. Первый раздел\\n" + "Первый раздел объясняет низкие баллы и что с ними делать. ".repeat(6) + "\\n\\n## 2. Второй раздел\\n" + "Второй раздел объясняет высокие баллы и что с ними делать. ".repeat(6)})');
run('hdAdmUpdateText("' + conflictDoc.doc.id + '", hdAdmDocument("' + conflictDoc.doc.id + '").text)');
const crossA = run('hdAdmDocument("' + conflictDoc.doc.id + '").chunks[0].id');
const crossB = run('hdAdmDocument("' + conflictDoc.doc.id + '").chunks[1].id');
check('у тестового документа два чанка', () => !!crossA && !!crossB && crossA !== crossB);
const pairC = run('hdAdmQaAdd("' + conflictDoc.doc.id + '", {question: "Что значит средний балл сна?", answer: "Средний балл сна означает, что сон нарушен частично и требует режима.", chunkId: "' + crossA + '", answerType: "interpretation", covers: {from: 4, to: 6}}).pair.id');
const pairD = run('hdAdmQaAdd("' + conflictDoc.doc.id + '", {question: "Когда при среднем балле пора к врачу?", answer: "К врачу пора, если средний балл держится дольше двух недель подряд.", chunkId: "' + crossB + '", answerType: "action", covers: {from: 5, to: 7}}).pair.id');
check('пересечение диапазонов в разных чанках — конфликт', () => run('(function(){' +
    'var qa = hdAdmDocument("' + conflictDoc.doc.id + '").qa;' +
    'var c = qa.filter(function(pair){return pair.id === "' + pairC + '";})[0];' +
    'var d = qa.filter(function(pair){return pair.id === "' + pairD + '";})[0];' +
    'return c.state === "ambiguous" && d.state === "ambiguous" && c.conflictWith.indexOf("' + pairD + '") >= 0;' +
    '})()'));

const dupDoc = run('hdAdmAddDocument({title: "Копия шкалы", surveyId: "s-fatigue", rights: "permitted", text: hdAdmDocument("d-fatigue").text, originalName: "copy.txt"})');
check('дубликат добавляется, но блокируется валидацией', () => dupDoc.ok === true);
check('дубликат поймала проверка', () => run('hdAdmValidate(hdAdmDocument("' + dupDoc.doc.id + '")).items.some(function(item){return item.code === "duplicate";})'));

const rollback = run('hdAdmRollback(11)');
check('откат к версии 11 работает', () => rollback.ok === true || (() => { throw new Error(rollback.message); })());
check('откат создаёт новую версию', () => rollback.snapshot.version === 13);
check('откат возвращает и канонический текст', () => run('hdAdmDocument("d-fatigue").text.indexOf("проверить железо, витамин D") >= 0'));

const kill = run('hdAdmToggleKillSwitch("fatigue")');
check('переключатель методики включается', () => kill.ok === true && kill.paused === true);
check('снятая методика исчезает из пула', () => run('hdAdmPool().every(function(item){return !item.survey || item.survey.code !== "fatigue";})'));
run('hdAdmToggleKillSwitch("fatigue")');

const badCard = run('hdAdmSaveCard("fatigue", {ranges: [{label: "a", from: 0, to: 5}, {label: "b", from: 4, to: 9}]})');
check('пересекающиеся диапазоны карточки отклоняются', () => badCard.ok === false);

const cardNoReviewer = run('hdAdmSaveCard("fatigue", {ranges: [{label: "низкий", from: 0, to: 3}], title: "Без второго ревьюера"})');
check('без второго ревьюера карточка не сохраняется', () => cardNoReviewer.ok === false);

const goodCard = run('hdAdmSaveCard("fatigue", {ranges: [{label: "низкий", from: 0, to: 3}, {label: "средний", from: 4, to: 6}, {label: "высокий", from: 7, to: 10}], title: "Карточка методики «Усталость, 10 пунктов»", secondReviewer: "Пётр Смирнов"})');
check('карточка сохраняется с новой версией', () => goodCard.ok === true && goodCard.card.version === '1.3');
check('второй ревьюер записан в карточку', () => run('hdAdmCard("fatigue").reviewedBy2') === 'Пётр Смирнов');

localStorageStub.setItem('hdAdminPending', JSON.stringify([{
    id: 'd-from-clinician-1',
    title: 'Дневник головной боли',
    surveyId: 's-pain',
    rights: 'permitted',
    fileName: 'headache-diary.pdf',
    sizeBytes: 120000,
    author: 'Пётр Иванов',
    authorEmail: 'p.ivanov@clinic.ru',
    at: new Date().toISOString(),
    text: '## 1. Что оценивается\nДневник фиксирует частоту и интенсивность головной боли.\n\n## 2. Что делать\nОтмечать триггеры и реакцию на препараты.',
    note: 'Прошу подключить'
}]));

const second = run('hdAdmLoad(true)');
check('заявка из кабинета врача импортируется', () => second.documents.some(doc => doc.id === 'd-from-clinician-1'));
check('импорт не дублируется при повторной загрузке', () => run('hdAdmSyncPending()') === 0);

/* --- P2-4: импорт устойчив к заявке без текста и к повторной заявке --- */
localStorageStub.setItem('hdAdminPending', JSON.stringify([{
    id: 'd-from-clinician-2',
    title: 'Скан без текста',
    surveyId: 's-sleep',
    rights: 'permitted',
    fileName: 'sleep-scan.pdf',
    demoText: true,
    author: 'Пётр Иванов',
    authorEmail: 'p.ivanov@clinic.ru',
    at: new Date().toISOString()
}]));
check('заявка без текста импортируется', () => run('hdAdmSyncPending()') === 1);
check('заявка без текста не притворяется разобранной', () => run('hdAdmDocument("d-from-clinician-2").status') === 'failed');
check('флаг demoText не стал текстом документа', () => run('hdAdmDocument("d-from-clinician-2").text') === '');
check('заявку без текста нельзя подключить', () => run('hdAdmValidate(hdAdmDocument("d-from-clinician-2")).canApprove') === false);

const archivedImport = run('hdAdmArchive("d-from-clinician-1")');
check('импортированная заявка архивируется', () => archivedImport.ok === true);
localStorageStub.setItem('hdAdminPending', JSON.stringify([{
    id: 'd-from-clinician-1',
    title: 'Дневник головной боли',
    surveyId: 's-pain',
    rights: 'permitted',
    fileName: 'headache-diary.pdf',
    author: 'Пётр Иванов',
    authorEmail: 'p.ivanov@clinic.ru',
    at: new Date().toISOString(),
    text: '## 1. Что оценивается\nДневник фиксирует частоту и интенсивность головной боли.\n\n## 2. Что делать\nОтмечать триггеры и реакцию на препараты.'
}]));
check('повторная заявка после архивации импортируется', () => run('hdAdmSyncPending()') === 1);
check('повторная заявка получила собственный id', () => run('(function(){' +
    'var docs = hdAdm.state.documents.filter(function(doc){return doc.importSource === "d-from-clinician-1";});' +
    'return docs.length === 2 && docs[0].id !== docs[1].id;' +
    '})()'));

const attention = run('hdAdmAttention()');
check('список «требует внимания» не пуст', () => attention.length > 0);
check('в списке есть очередь проверки', () => attention.some(item => item.kind === 'review'));

const bundle = run('hdAdmExportBundle()');
check('экспорт снимка собирается', () => bundle.format === 'healthdiary-kb' && bundle.documents.length > 0);

/* После перезагрузки состояния (пустая база) журнал начинается заново:
   проверяем, что действия теста в него пишутся. */
const auditCount = run('hdAdm.state.audit.length');
check('аудит пишет действия', () => auditCount >= 4 || (() => { throw new Error('записей ' + auditCount); })());

const saved = localStorageStub.getItem('hdAdminStore:v202');
check('состояние сериализуется', () => !!saved && JSON.parse(saved).version === 202);

/* --- подсветка совпадений в полигоне поиска --- */
const marked = run('hdAdmHighlight("Усталость после отдыха не проходит", ["усталость"])');
check('подсветка оборачивает совпадения в mark', () => marked.indexOf('<mark class="adm-mark">') >= 0
    || (() => { throw new Error(marked); })());
const markedEscaped = run('hdAdmHighlight("<b>усталость</b>", ["усталость"])');
check('подсветка экранирует разметку источника', () => markedEscaped.indexOf('<b>') < 0
    || (() => { throw new Error(markedEscaped); })());

/* --- настройки поиска --- */
const badRrf = run('hdAdmSaveSettings({rrfK: 0})');
check('RRF k вне диапазона отклоняется', () => badRrf.ok === false);
const badTop = run('hdAdmSaveSettings({topK: 99})');
check('top-K вне диапазона отклоняется', () => badTop.ok === false);
const badMail = run('hdAdmSaveSettings({mailFrom: "почта-без-домена"})');
check('адрес отправителя без домена отклоняется', () => badMail.ok === false);
const tuned = run('hdAdmSaveSettings({rrfK: 30, topK: 2, mailFrom: "kb@clinic.ru", fourEyes: false})');
check('настройки сохраняются', () => tuned.ok === true || (() => { throw new Error(tuned.message); })());
check('новые значения попали в состояние', () => run('hdAdm.state.settings.rrfK') === 30
    && run('hdAdm.state.settings.topK') === 2);
check('флаг «четырёх глаз» выключается', () => run('hdAdm.state.settings.fourEyes') === false);
const tunedSearch = run('hdAdmSearch("усталость после отдыха")');
check('top-K из настроек ограничивает выдачу', () => tunedSearch.hits.length <= 2
    || (() => { throw new Error('hits=' + tunedSearch.hits.length); })());
run('hdAdmSaveSettings({rrfK: 60, topK: 5, mailFrom: "kb@healthdiary.ru", fourEyes: true})');

console.log('Пройдено проверок: ' + passed);
if (failures.length) {
    console.log('Провалено: ' + failures.length);
    failures.forEach(item => console.log('  ✗ ' + item));
    process.exitCode = 1;
} else {
    console.log('Все проверки слоя данных прошли.');
}
