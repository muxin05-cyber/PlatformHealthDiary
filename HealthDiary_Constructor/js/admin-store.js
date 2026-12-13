/* HealthDiary — админ-панель базы знаний RAG.
   v201 — модель данных, валидация заявок, нарезка, пары «вопрос-ответ»,
   снимки индекса, аудит и очередь писем.

   Слой намеренно не трогает DOM: его можно прогнать в node (tools/admin-smoke.mjs).
   Дизайн и контракты сервера: docs/rag-admin-design.md.

   Главное правило модели: файл врача неизменяем, редактируется канонический текст
   (doc.text) и производные от него чанки. В RAG попадает только опубликованный
   снимок индекса, поэтому «загрузить в RAG» — это отдельное действие администратора,
   а не следствие загрузки файла. */

const HD_ADM_STORE_KEY = 'hdAdminStore:v202';
const HD_ADM_PENDING_KEY = 'hdAdminPending';
const HD_ADM_DECISIONS_KEY = 'hdAdminDecisions';

const HD_ADM_STATUS = {
    uploaded: { label: 'На проверке', cls: 'warn', hint: 'Заявка врача ждёт решения администратора' },
    chunked: { label: 'Нарезан, не в индексе', cls: 'info', hint: 'Текст принят, но в поиске не участвует' },
    indexed: { label: 'В RAG', cls: 'ok', hint: 'Участвует в поиске опубликованного снимка' },
    rejected: { label: 'Возвращён врачу', cls: 'err', hint: 'Нужны правки, документ в поиске не участвует' },
    failed: { label: 'Не разобрался', cls: 'err', hint: 'Нет текстового слоя или битый файл' },
    archived: { label: 'В архиве', cls: 'muted', hint: 'Скрыт из поиска, файл сохранён; возврат вернёт прежний статус' }
};

const HD_ADM_RIGHTS = {
    permitted: { label: 'Права подтверждены', indexable: true },
    restricted: { label: 'Только внутреннее чтение', indexable: false },
    unknown: { label: 'Права не подтверждены', indexable: false }
};

const HD_ADM_QA_TYPES = {
    interpretation: 'Как понимать значение',
    action: 'Что делать',
    definition: 'Определение понятия',
    case: 'Клинический случай',
    differential: 'Чем отличается от другого'
};

const HD_ADM_AUDIT_LABELS = {
    upload: 'Загрузка документа',
    'import-pending': 'Импорт заявки врача',
    approve: 'Загружено в RAG',
    reject: 'Возвращено врачу',
    'edit-text': 'Правка канонического текста',
    'edit-chunk': 'Правка чанка',
    split: 'Разделение чанка',
    merge: 'Объединение чанков',
    'qa-add': 'Добавлена пара «вопрос-ответ»',
    'qa-approve': 'Пара утверждена',
    'qa-reject': 'Пара отклонена',
    'qa-conflict': 'Конфликт диапазонов',
    'card-save': 'Сохранена карточка методики',
    'card-pause': 'Переключатель методики',
    publish: 'Публикация индекса',
    rollback: 'Откат индекса',
    archive: 'Документ в архиве',
    delete: 'Документ удалён (soft)',
    settings: 'Изменены настройки',
    'letter-copy': 'Письмо скопировано',
    reset: 'Данные панели сброшены'
};

/* --------------------------------------------------------------- утилиты */

function hdAdmUid(prefix) {
    const tail = Math.random().toString(36).slice(2, 8);
    return (prefix || 'id') + '-' + Date.now().toString(36) + tail;
}

function hdAdmIso(daysAgo, hour) {
    const date = new Date();
    date.setDate(date.getDate() - (daysAgo || 0));
    date.setHours(typeof hour === 'number' ? hour : 10, 12, 0, 0);
    return date.toISOString();
}

function hdAdmTokens(text) {
    const clean = String(text || '').replace(/\s+/g, ' ').trim();
    if (!clean) return 0;
    return Math.max(1, Math.round(clean.length / 3.4));
}

function hdAdmHash(text) {
    /* FNV-1a: короткий стабильный отпечаток для подписей и ключа кэша. */
    let hash = 0x811c9dc5;
    const source = String(text || '');
    for (let i = 0; i < source.length; i += 1) {
        hash ^= source.charCodeAt(i);
        hash = Math.imul(hash, 0x01000193) >>> 0;
    }
    return ('00000000' + hash.toString(16)).slice(-8);
}

function hdAdmClone(value) {
    return JSON.parse(JSON.stringify(value));
}

function hdAdmPad(num) {
    return num < 10 ? '0' + num : String(num);
}

function hdAdmPlural(count, one, few, many) {
    const number = Math.abs(Number(count)) % 100;
    const tail = number % 10;
    if (number > 10 && number < 20) return many;
    if (tail === 1) return one;
    if (tail >= 2 && tail <= 4) return few;
    return many;
}

function hdAdmStem(word) {
    /* Грубая основа для локального поиска: снимаем частые русские окончания.
       В продакшене это делает to_tsvector('russian') и эмбеддинги. */
    let stem = String(word || '').toLowerCase().replace(/ё/g, 'е');
    if (stem.length <= 4) return stem;
    const endings = ['иями', 'ями', 'ами', 'ого', 'его', 'ыми', 'ими', 'ой', 'ый', 'ая', 'ое', 'ые', 'их', 'ых',
        'ом', 'ем', 'ам', 'ям', 'ах', 'ях', 'ов', 'ев', 'ью', 'ия', 'ии', 'ей', 'ет', 'ют', 'ут', 'ит', 'ат',
        'ять', 'ить', 'ать', 'еть', 'ся', 'ть', 'ти', 'а', 'я', 'ы', 'и', 'о', 'е', 'у', 'ю'];
    for (const ending of endings) {
        if (stem.length - ending.length >= 4 && stem.endsWith(ending)) return stem.slice(0, -ending.length);
    }
    return stem;
}

function hdAdmTokenize(text) {
    const words = String(text || '').toLowerCase().replace(/ё/g, 'е').split(/[^a-zа-я0-9]+/);
    const out = [];
    words.forEach(word => {
        if (word.length >= 3 && !/^\d+$/.test(word)) out.push(hdAdmStem(word));
    });
    return out;
}

/* Расширение запроса: в локальном режиме изображает семантику без эмбеддингов. */
const HD_ADM_SYNONYMS = {
    'устал': ['утомляем', 'слабост', 'истощ', 'энерги', 'работоспособн'],
    'утомляем': ['устал', 'слабост', 'энерги'],
    'сон': ['спать', 'засыпан', 'бессонниц', 'ноч', 'просыпан'],
    'бессонниц': ['сон', 'засыпан', 'ноч'],
    'тревог': ['беспокойств', 'паник', 'страх', 'напряжен'],
    'паник': ['тревог', 'страх', 'приступ'],
    'бол': ['болезнен', 'боль', 'дискомфорт'],
    'врач': ['доктор', 'обратит', 'специалист', 'помощ'],
    'красн': ['флаг', 'срочно', 'скор'],
    'реабилитац': ['восстановлен', 'упражнен', 'нагрузк'],
    'нагрузк': ['тренировк', 'упражнен', 'активн'],
    'аппетит': ['питан', 'еда', 'вес'],
    'давлен': ['тонометр', 'гипертенз', 'ад']
};

function hdAdmExpand(tokens) {
    const out = [];
    tokens.forEach(token => {
        out.push(token);
        const extra = HD_ADM_SYNONYMS[token];
        if (extra) extra.forEach(item => out.push(item));
        if (token.length >= 5) {
            const short = token.slice(0, Math.max(4, token.length - 2));
            Object.keys(HD_ADM_SYNONYMS).forEach(key => {
                if (key.startsWith(short)) HD_ADM_SYNONYMS[key].forEach(item => out.push(item));
            });
        }
    });
    return out;
}

/* --------------------------------------------------- справочник опросов */

/* Опросы платформы, к которым можно привязать документ. В серверном режиме
   список приходит из кабинета аналитика; в локальном он фиксирован, чтобы
   форма загрузки не оставалась без выбора. Заранее заполненных документов,
   чанков, карточек и писем здесь нет — база знаний начинается пустой. */
function hdAdmSurveyCatalog() {
    return [
        { id: 's-fatigue', title: 'Хроническая усталость', code: 'fatigue' },
        { id: 's-sleep', title: 'Нарушения сна', code: 'sleep' },
        { id: 's-anx', title: 'Тревожность и панические состояния', code: 'anxiety' },
        { id: 's-pain', title: 'Хроническая боль', code: 'pain' },
        { id: 's-rehab', title: 'Восстановление после обострения', code: 'rehab' }
    ];
}

/* --------------------------------------------------- документ и состояние */

/* Фабрика документа. Используется загрузкой и импортом заявок врача:
   ничего заранее заполненного здесь нет. */
function hdAdmNewDocument(config) {
    const text = config.text || '';
    const doc = {
        id: config.id,
        title: config.title,
        surveyId: config.surveyId,
        status: config.status || 'uploaded',
        rights: config.rights || 'permitted',
        sha256: config.sha256 || (hdAdmHash(text).repeat(8)),
        sizeBytes: config.sizeBytes || Math.round(text.length * 1.6),
        pageCount: config.pageCount || Math.max(1, Math.round(text.length / 1400)),
        mimeType: config.mimeType || 'text/plain',
        originalName: config.originalName || (config.id + '.txt'),
        originalKind: config.originalKind || 'text',
        submittedBy: config.submittedBy || { name: 'Администратор', email: '', role: 'clinician' },
        submittedAt: config.submittedAt || new Date().toISOString(),
        reviewedBy: config.reviewedBy || '',
        reviewedAt: config.reviewedAt || '',
        review: config.review || null,
        text: text,
        chunks: [],
        qa: [],
        history: config.history || [],
        warnings: config.warnings || [],
        notes: config.notes || '',
        demoText: !!config.demoText,
        importSource: config.importSource || '',
        archivedAt: ''
    };
    return doc;
}

/* Первое состояние панели — пустая база. Демонстрационные документы, чанки,
   карточки, письма и стартовый журнал больше не создаются: администратор
   начинает с чистого листа, а примерные данные не попадают в поиск. */
function hdAdmEmptyState() {
    return {
        version: 202,
        createdAt: new Date().toISOString(),
        me: { name: 'Администратор', role: 'admin', email: '', initials: 'А' },
        settings: {
            fourEyes: true,
            notifyClinician: true,
            mailFrom: 'kb@healthdiary.ru',
            embeddingModel: 'GigaChat embeddings',
            rrfK: 60,
            topK: 5
        },
        surveys: hdAdmSurveyCatalog(),
        cards: [],
        documents: [],
        snapshots: [],
        killSwitches: [],
        letters: [],
        audit: [],
        importedSources: []
    };
}

/* ---------------------------------------------------------- инициализация */

const hdAdm = {
    state: null,
    storageError: '',
    lastSearch: null
};

function hdAdmStorage() {
    try {
        if (typeof localStorage === 'undefined' || !localStorage) return null;
        return localStorage;
    } catch (error) {
        hdAdm.storageError = 'Хранилище браузера недоступно: изменения не сохранятся между перезагрузками.';
        return null;
    }
}

/* Ранние сборки писали очередь и решения с суффиксом «:v1», а кабинет врача —
   без него. Переносим один раз, иначе заявки и письма теряются при обновлении. */
function hdAdmMigrateLegacyKeys() {
    const storage = hdAdmStorage();
    if (!storage) return;
    const pairs = [
        [HD_ADM_PENDING_KEY, 'hdAdminPending:v1'],
        [HD_ADM_DECISIONS_KEY, 'hdAdminDecisions:v1']
    ];
    pairs.forEach(pair => {
        try {
            if (storage.getItem(pair[0]) !== null) return;
            const legacy = storage.getItem(pair[1]);
            if (legacy === null) return;
            storage.setItem(pair[0], legacy);
            storage.removeItem(pair[1]);
        } catch (error) { /* битое хранилище не мешает загрузке */ }
    });
}

function hdAdmLoad(forceSeed) {
    if (hdAdm.state && !forceSeed) return hdAdm.state;
    const storage = hdAdmStorage();
    if (!forceSeed && storage) {
        try {
            const raw = storage.getItem(HD_ADM_STORE_KEY);
            if (raw) {
                const parsed = JSON.parse(raw);
                if (parsed && parsed.version === 202 && Array.isArray(parsed.documents)) {
                    hdAdm.state = parsed;
                    hdAdmMigrateLegacyKeys();
                    hdAdmSyncPending();
                    hdAdmRebuildDerived();
                    return hdAdm.state;
                }
            }
        } catch (error) {
            hdAdm.storageError = 'Сохранённые данные не прочитаны: панель открыта с пустой базой.';
        }
    }
    hdAdm.state = hdAdmEmptyState();
    hdAdmSyncPending();
    hdAdmRebuildDerived();
    hdAdmSave();
    return hdAdm.state;
}

function hdAdmSave() {
    const storage = hdAdmStorage();
    if (!storage || !hdAdm.state) return false;
    try {
        storage.setItem(HD_ADM_STORE_KEY, JSON.stringify(hdAdm.state));
        return true;
    } catch (error) {
        hdAdm.storageError = 'Не удалось сохранить: хранилище браузера переполнено. Файлы большого размера лучше не загружать в локальном режиме.';
        return false;
    }
}

function hdAdmReset() {
    hdAdm.state = null;
    const storage = hdAdmStorage();
    if (storage) {
        try {
            storage.removeItem(HD_ADM_STORE_KEY);
        } catch (error) { /* хранилище закрыто — не мешаем сбросу */ }
    }
    return hdAdmLoad(true);
}

/* Производные поля: чанки для документов, попавших в конвейер, и пометки
   конфликтов в парах «вопрос-ответ». Пересчитываются при загрузке, чтобы
   старые сохранения не разъезжались с логикой. */
function hdAdmRebuildDerived() {
    const state = hdAdm.state;
    if (!state) return;
    state.documents.forEach(doc => {
        if (!Array.isArray(doc.chunks)) doc.chunks = [];
        if (!Array.isArray(doc.qa)) doc.qa = [];
        if (!Array.isArray(doc.history)) doc.history = [];
        if (!Array.isArray(doc.warnings)) doc.warnings = [];
        doc.chunks.forEach(chunk => {
            if (typeof chunk.rev !== 'number') chunk.rev = 1;
            if (typeof chunk.active !== 'boolean') chunk.active = true;
            chunk.tokens = hdAdmTokens(chunk.text);
        });
    });
    hdAdmRecountQa();
    hdAdmRebuildKillSwitches();
}

function hdAdmSnapshotCounts(snapshot) {
    return {
        chunks: Object.keys(snapshot.chunks).length,
        qa: Object.keys(snapshot.qa).filter(id => snapshot.qa[id].state === 'approved').length,
        cards: Object.keys(snapshot.cards).length
    };
}

/* ----------------------------------------------------------------- аудит */

function hdAdmLog(entry, silent) {
    const state = hdAdm.state;
    if (!state) return null;
    const record = {
        id: hdAdmUid('au'),
        at: entry.at || new Date().toISOString(),
        actor: entry.actor || (state.me && state.me.name) || 'Администратор',
        action: entry.action || 'upload',
        object: entry.object || '',
        details: entry.details || ''
    };
    state.audit.unshift(record);
    if (!silent) hdAdmSave();
    return record;
}

/* ------------------------------------------------------------- хранилище */

function hdAdmDocument(id) {
    const state = hdAdm.state;
    if (!state) return null;
    return state.documents.find(doc => doc.id === id) || null;
}

function hdAdmSurvey(id) {
    const state = hdAdm.state;
    if (!state) return null;
    return state.surveys.find(item => item.id === id) || null;
}

function hdAdmSurveyTitle(id) {
    const survey = hdAdmSurvey(id);
    return survey ? survey.title : 'Опрос не выбран';
}

function hdAdmCard(code) {
    const state = hdAdm.state;
    if (!state) return null;
    return state.cards.find(item => item.code === code) || null;
}

function hdAdmActiveChunks(doc) {
    return (doc && Array.isArray(doc.chunks) ? doc.chunks : []).filter(chunk => chunk.active);
}

function hdAdmCounts() {
    const state = hdAdm.state;
    const counts = {
        documents: 0, pending: 0, rejected: 0, failed: 0, indexed: 0, chunked: 0, archived: 0,
        chunks: 0, qa: 0, qaApproved: 0, qaAmbiguous: 0, letters: 0, unpublished: 0
    };
    if (!state) return counts;
    state.documents.forEach(doc => {
        if (doc.status === 'archived') {
            counts.archived += 1;
            /* Чанки архивного документа в поиске не участвуют — и в счётчик
               «чанков в поиске» они попадать не должны. */
            return;
        }
        counts.documents += 1;
        if (doc.status === 'uploaded') counts.pending += 1;
        if (doc.status === 'rejected') counts.rejected += 1;
        if (doc.status === 'failed') counts.failed += 1;
        if (doc.status === 'indexed') counts.indexed += 1;
        if (doc.status === 'chunked') counts.chunked += 1;
        counts.chunks += hdAdmActiveChunks(doc).length;
        counts.qa += doc.qa.length;
        doc.qa.forEach(pair => {
            if (pair.state === 'approved') counts.qaApproved += 1;
            if (pair.state === 'ambiguous') counts.qaAmbiguous += 1;
        });
    });
    counts.letters = state.letters.length;
    const current = hdAdmCurrentSnapshot();
    if (current) counts.unpublished = hdAdmDraftDiff().total;
    return counts;
}

function hdAdmCurrentSnapshot() {
    const state = hdAdm.state;
    if (!state) return null;
    const list = state.snapshots || [];
    for (let i = list.length - 1; i >= 0; i -= 1) {
        if (list[i].isCurrent) return list[i];
    }
    return list.length ? list[list.length - 1] : null;
}

/* ------------------------------------------------------------- нарезка */

function hdAdmSplitSections(text) {
    const lines = String(text || '').split(/\r?\n/);
    const sections = [];
    let current = { heading: '', lines: [] };
    lines.forEach(line => {
        const heading = line.match(/^\s*#{1,4}\s+(.+)$/);
        if (heading) {
            if (current.lines.join('').trim()) sections.push(current);
            current = { heading: heading[1].trim(), lines: [] };
            return;
        }
        current.lines.push(line);
    });
    if (current.lines.join('').trim() || current.heading) sections.push(current);
    return sections
        .map(section => ({ heading: section.heading, text: section.lines.join('\n').trim() }))
        .filter(section => section.text || section.heading)
        .map((section, index) => {
            const heading = section.heading || 'Раздел ' + (index + 1);
            return { heading: heading, text: section.text ? (heading + '\n' + section.text) : heading };
        });
}

function hdAdmChunkDocument(doc) {
    const sections = hdAdmSplitSections(doc.text);
    const chunks = [];
    sections.forEach((section, index) => {
        const parts = hdAdmSplitLong(section.text, 1100);
        parts.forEach((part, partIndex) => {
            chunks.push({
                id: 'c-' + doc.id + '-' + (index + 1) + (parts.length > 1 ? '-' + (partIndex + 1) : ''),
                ordinal: chunks.length + 1,
                heading: section.heading + (parts.length > 1 ? ' (часть ' + (partIndex + 1) + ')' : ''),
                text: part,
                rev: 1,
                active: true,
                tokens: hdAdmTokens(part),
                qaCount: 0
            });
        });
    });
    return chunks;
}

function hdAdmSplitLong(text, limit) {
    if (text.length <= limit) return [text];
    const MIN_PART = 40;
    /* Абзац длиннее лимита режем по границе слова: последний пробел в пределах
       лимита, иначе жёсткий срез. Длины частей выравниваем, чтобы хвост не
       оказался короче MIN_PART; склейка частей без разделителя воспроизводит
       абзац символ в символ. */
    function cutParagraph(paragraph) {
        const pieces = [];
        let rest = paragraph;
        while (rest.length > limit) {
            const count = Math.ceil(rest.length / limit);
            const target = Math.ceil(rest.length / count);
            let take = rest.lastIndexOf(' ', target - 1) + 1;
            if (take < MIN_PART) take = target;
            pieces.push(rest.slice(0, take));
            rest = rest.slice(take);
        }
        if (rest.length) pieces.push(rest);
        return pieces;
    }
    const paragraphs = text.split(/\n{2,}/);
    const parts = [];
    let buffer = '';
    paragraphs.forEach(paragraph => {
        /* Переполненный абзац не упаковываем с соседями: его части должны идти
           подряд и оставаться непрерывными. */
        if (paragraph.length > limit) {
            if (buffer.trim()) parts.push(buffer);
            buffer = '';
            cutParagraph(paragraph).forEach(piece => parts.push(piece));
            return;
        }
        const candidate = buffer ? buffer + '\n\n' + paragraph : paragraph;
        if (candidate.length > limit && buffer) {
            parts.push(buffer);
            buffer = paragraph;
        } else {
            buffer = candidate;
        }
    });
    if (buffer.trim()) parts.push(buffer);
    return parts;
}

function hdAdmRecountChunks(doc) {
    doc.chunks.forEach((chunk, index) => {
        chunk.ordinal = index + 1;
        chunk.tokens = hdAdmTokens(chunk.text);
        chunk.qaCount = doc.qa.filter(pair => pair.chunkId === chunk.id).length;
    });
}

/* Правка канонического текста: чанки пересобираются, но пары «вопрос-ответ»
   не удаляются — они возвращаются в черновики (утверждение снимается), потому
   что цитата в паре ссылается на прежний текст. Метка «устарела» остаётся
   видимой, но повторное утверждение после перечитывания снова доступно. */
function hdAdmUpdateText(docId, text, options) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const clean = String(text || '').replace(/\r\n/g, '\n');
    if (clean.trim().length < 40) return { ok: false, message: 'Текст короче 40 символов: проверять нечего' };

    const previous = {};
    doc.chunks.forEach(chunk => { previous[chunk.heading] = chunk; });
    const chunks = hdAdmChunkDocument(Object.assign({}, doc, { text: clean }));
    chunks.forEach(chunk => {
        const old = previous[chunk.heading];
        if (old) {
            chunk.id = old.id;
            chunk.rev = old.rev + 1;
        }
    });
    doc.text = clean;
    doc.chunks = chunks;
    doc.qa.forEach(pair => {
        pair.stale = true;
        pair.staleReason = 'текст отредактирован';
        if (pair.state === 'approved') {
            pair.stateBeforeStale = 'approved';
            pair.state = 'draft';
        }
    });
    hdAdmRecountChunks(doc);
    hdAdmRecountQa();
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'edit-text',
        note: (options && options.note) || 'Обновлён канонический текст, ' + chunks.length + ' чанков'
    });
    hdAdmLog({ action: 'edit-text', object: doc.id, details: clean.length + ' символов, ' + chunks.length + ' чанков' });
    hdAdmSave();
    return { ok: true, chunks: chunks.length };
}

/* Где в каноническом тексте лежит чанк и чем заменить его фрагмент, если текст
   чанка меняется на newText. Возвращает null, если фрагмент не найден: тогда
   правку переносить некуда и вызывающий обязан отказаться от изменения.

   Найти прежний текст в doc.text удаётся не всегда: заголовок чанка хранится без
   markdown-меток («3. Диапазоны», а в doc.text — «## 3. Диапазоны»), у
   разрезанного чанка в тексте есть суффикс «(часть N)». Тогда ищем тело раздела
   без первой строки: если перед ним стоит заголовок того же текста — заменяем
   раздел целиком, иначе только тело. */
function hdAdmLocateChunkText(canonical, chunk, newText) {
    const bodyOf = value => {
        const full = String(value || '');
        const cut = full.indexOf('\n');
        return cut < 0 ? '' : full.slice(cut + 1);
    };
    const text = String(canonical || '');
    const clean = String(newText == null ? chunk.text : newText);
    let from = text.indexOf(chunk.text);
    let to = from < 0 ? -1 : from + chunk.text.length;
    let replacement = clean;
    if (from < 0) {
        const oldBody = bodyOf(chunk.text);
        const bodyAt = oldBody ? text.indexOf(oldBody) : -1;
        if (bodyAt >= 0) {
            const onLineStart = bodyAt > 0 && text.charAt(bodyAt - 1) === '\n';
            const lineStart = onLineStart ? text.lastIndexOf('\n', bodyAt - 2) + 1 : 0;
            const headingLine = onLineStart ? text.slice(lineStart, bodyAt - 1) : '';
            const markdown = headingLine.match(/^\s*(#{1,4})\s+(.+)$/);
            if (markdown && markdown[2].trim() === chunk.heading) {
                from = lineStart;
                to = bodyAt + oldBody.length;
                replacement = headingLine.slice(0, headingLine.length - markdown[2].length) + clean;
            } else if (bodyOf(clean)) {
                from = bodyAt;
                to = bodyAt + oldBody.length;
                replacement = bodyOf(clean);
            }
        }
    }
    if (from < 0) return null;
    return { from: from, to: to, replacement: replacement };
}

function hdAdmUpdateChunk(docId, chunkId, text, reason) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const chunk = doc.chunks.find(item => item.id === chunkId);
    if (!chunk) return { ok: false, message: 'Чанк не найден' };
    const clean = String(text || '').trim();
    if (!clean) return { ok: false, message: 'Пустой чанк публиковать нельзя' };

    /* Чанк — не самостоятельный источник: канонический текст doc.text главнее.
       Правка сначала переносится в doc.text, иначе перенарезка соберёт чанки
       заново из прежнего текста и молча затрёт её. */
    const canonical = String(doc.text || '');
    const located = hdAdmLocateChunkText(canonical, chunk, clean);
    if (!located) {
        return {
            ok: false,
            message: 'Канонический текст документа не содержит этот фрагмент, поэтому перенести правку некуда. ' +
                'Сверьте чанк с текстом документа и сохраните текст заново: после перенарезки чанк соберётся из ' +
                'канонического текста. Сейчас не изменено ничего — ни чанк, ни текст документа.'
        };
    }

    doc.text = canonical.slice(0, located.from) + located.replacement + canonical.slice(located.to);
    chunk.text = clean;
    chunk.rev += 1;
    chunk.tokens = hdAdmTokens(clean);
    /* Цитаты пар «вопрос-ответ» ссылаются на прежний текст: утверждение снимаем
       и возвращаем пару в черновики, иначе в выдаче останется ответ, которого
       в документе больше нет. */
    doc.qa.forEach(pair => {
        if (pair.chunkId === chunkId) {
            pair.stale = true;
            pair.staleReason = 'чанк отредактирован';
            if (pair.state === 'approved') {
                pair.stateBeforeStale = 'approved';
                pair.state = 'draft';
            }
        }
    });
    hdAdmRecountQa();
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'edit-chunk',
        note: (reason || 'Правка чанка') + ' · «' + chunk.heading + '» · текст документа обновлён'
    });
    hdAdmLog({ action: 'edit-chunk', object: doc.id, details: '«' + chunk.heading + '» → ревизия ' + chunk.rev });
    hdAdmSave();
    return { ok: true, chunk: chunk, affectedQa: doc.qa.filter(pair => pair.chunkId === chunkId).length };
}

function hdAdmSplitChunk(docId, chunkId, ratio) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const index = doc.chunks.findIndex(item => item.id === chunkId);
    if (index < 0) return { ok: false, message: 'Чанк не найден' };
    const chunk = doc.chunks[index];
    const parts = hdAdmSplitSections(chunk.text);
    let head = '';
    let tail = '';
    if (parts.length > 1) {
        head = parts[0].text;
        tail = parts.slice(1).map(part => part.text).join('\n\n');
    } else {
        const text = chunk.text;
        const cut = Math.max(120, Math.round(text.length * (ratio || 0.5)));
        let splitAt = text.lastIndexOf('\n', cut);
        if (splitAt < 80) splitAt = text.indexOf('. ', cut) + 1;
        if (splitAt < 80) splitAt = cut;
        head = text.slice(0, splitAt).trim();
        tail = text.slice(splitAt).trim();
    }
    if (head.length < 40 || tail.length < 40) return { ok: false, message: 'Части слишком короткие: разделять нечего' };

    const first = Object.assign({}, chunk, {
        id: chunk.id,
        text: head,
        heading: chunk.heading.replace(/\s*\(часть \d+\)$/, '') + ' (часть 1)',
        rev: chunk.rev + 1
    });
    const second = Object.assign({}, chunk, {
        id: chunk.id + '-b' + (chunk.rev + 1),
        text: tail,
        heading: chunk.heading.replace(/\s*\(часть \d+\)$/, '') + ' (часть 2)',
        rev: 1,
        qaCount: 0
    });
    doc.chunks.splice(index, 1, first, second);
    /* Пары разрезанного чанка больше не подтверждены его текстом: цитата могла
       остаться в первой половине, могла уехать во вторую. Утверждение снимаем —
       «не покрыто» лучше, чем неверно. Администратор перечитает и утвердит заново. */
    doc.qa.forEach(pair => {
        if (pair.chunkId !== chunk.id) return;
        pair.stale = true;
        pair.staleReason = 'чанк разделён';
        if (pair.state === 'approved') {
            pair.stateBeforeStale = 'approved';
            pair.state = 'draft';
        }
    });
    hdAdmRecountChunks(doc);
    hdAdmRecountQa();
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'split',
        note: 'Раздел «' + chunk.heading + '» разделён на две части'
    });
    hdAdmLog({ action: 'split', object: doc.id, details: '«' + chunk.heading + '» → 2 чанка' });
    hdAdmSave();
    return { ok: true };
}

function hdAdmMergeChunks(docId, chunkId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const index = doc.chunks.findIndex(item => item.id === chunkId);
    if (index < 0 || index === doc.chunks.length - 1) return { ok: false, message: 'Следующего чанка нет' };
    const first = doc.chunks[index];
    const second = doc.chunks[index + 1];
    const text = (first.text + '\n\n' + second.text).trim();
    if (text.length > 2400) return { ok: false, message: 'Объединённый чанк длиннее 2400 символов: поиск ухудшится' };
    const merged = Object.assign({}, first, {
        text: text,
        heading: first.heading.replace(/\s*\(часть \d+\)$/, ''),
        rev: Math.max(first.rev, second.rev) + 1
    });
    doc.chunks.splice(index, 2, merged);
    doc.qa.forEach(pair => {
        if (pair.chunkId === second.id) pair.chunkId = merged.id;
    });
    hdAdmRecountChunks(doc);
    hdAdmRecountQa();
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'merge',
        note: 'Чанки «' + first.heading + '» и «' + second.heading + '» объединены'
    });
    hdAdmLog({ action: 'merge', object: doc.id, details: text.length + ' символов' });
    hdAdmSave();
    return { ok: true };
}

/* ------------------------------------------------- пары «вопрос-ответ» */

function hdAdmRange(pair) {
    if (!pair.covers) return null;
    const from = Number(pair.covers.from);
    const to = Number(pair.covers.to);
    if (!isFinite(from) || !isFinite(to)) return null;
    return { from: Math.min(from, to), to: Math.max(from, to) };
}

function hdAdmRangesOverlap(a, b) {
    const left = hdAdmRange(a);
    const right = hdAdmRange(b);
    if (!left || !right) return false;
    return left.from <= right.to && right.from <= left.to;
}

/* Конфликт — две живые пары одной шкалы претендуют на один диапазон значений.
   Граница — шкала (а если у пары шкала не указана, шкала карточки опроса), а не
   чанк: две трактовки одного и того же балла вредны и в разных разделах. Пары
   такой шкалы исключаются из выдачи до разбора: две разные трактовки одного
   балла хуже, чем «не покрыто». */
function hdAdmRecountQaDoc(doc) {
    if (!doc || !Array.isArray(doc.qa)) return;
    const survey = hdAdmSurvey(doc.surveyId);
    const card = survey ? hdAdmCard(survey.code) : null;
    const docScale = (card && card.scale) || '';
    const groups = {};
    doc.qa.forEach(pair => {
        pair.conflictWith = [];
        if (pair.state === 'disabled') return;
        /* Утверждённая пара с изменённым источником — уже не утверждённая: иначе
           интерфейс показывал бы «Утверждена» и «Пара устарела» одновременно. */
        if (pair.stale && pair.state === 'approved') {
            pair.stateBeforeStale = 'approved';
            pair.state = 'draft';
        }
        const key = pair.scale || docScale || 'без шкалы';
        if (!groups[key]) groups[key] = [];
        groups[key].push(pair);
    });
    Object.keys(groups).forEach(key => {
        const list = groups[key];
        list.forEach(pair => {
            list.forEach(other => {
                if (other.id === pair.id) return;
                if (hdAdmRangesOverlap(pair, other)) pair.conflictWith.push(other.id);
            });
        });
    });
    doc.qa.forEach(pair => {
        const conflicted = pair.conflictWith.length > 0;
        if (pair.state === 'disabled') return;
        if (conflicted && (pair.state === 'approved' || pair.state === 'draft')) {
            pair.stateBeforeConflict = pair.state;
            pair.state = 'ambiguous';
        } else if (!conflicted && pair.state === 'ambiguous') {
            pair.state = pair.stateBeforeConflict || 'draft';
        }
    });
}

function hdAdmRecountQa() {
    const state = hdAdm.state;
    if (!state) return;
    state.documents.forEach(doc => {
        hdAdmRecountQaDoc(doc);
        doc.chunks.forEach(chunk => {
            chunk.qaCount = doc.qa.filter(pair => pair.chunkId === chunk.id).length;
        });
    });
}

/* Генератор черновиков пар: вопрос — из заголовка раздела и первого предложения,
   ответ — из этого же фрагмента. В продакшене это делает модель, дальше —
   проверка entailment и человек. Здесь важно показать форму данных: пара
   всегда несёт chunk_id и диапазон значений. */
function hdAdmGenerateQa(doc) {
    const created = [];
    const templates = [
        { prefix: 'Как понимать', type: 'interpretation', suffix: '?' },
        { prefix: 'Что делать, если', type: 'action', suffix: '?' },
        { prefix: 'Когда это', type: 'definition', suffix: '?' }
    ];
    const survey = hdAdmSurvey(doc.surveyId);
    const card = survey ? hdAdmCard(survey.code) : null;
    hdAdmActiveChunks(doc).forEach((chunk, index) => {
        if (chunk.text.length < 120) return;
        if (index % 2 === 1) return;
        const heading = chunk.heading.replace(/^\d+\.\s*/, '');
        const template = templates[index % templates.length];
        const sentences = chunk.text.split(/(?<=[.!?])\s+/).filter(Boolean);
        const answer = sentences.slice(0, 2).join(' ');
        /* Диапазон пары берём из карточки методики, а не из головы: пара
           объясняет ту полосу шкалы, о которой говорит раздел. */
        const band = card && card.ranges.length ? card.ranges[index % card.ranges.length] : null;
        const pair = {
            id: 'q-' + doc.id + '-' + (doc.qa.length + 1),
            chunkId: chunk.id,
            question: template.prefix + ' ' + heading.toLowerCase().replace(/[.?!]+$/, '') + template.suffix,
            answer: answer.slice(0, 600),
            answerType: template.type,
            scale: card ? card.scale : '',
            covers: band ? { from: band.from, to: band.to } : null,
            state: 'draft',
            generatedBy: 'автогенерация черновика',
            reviewedBy: '',
            reviewedAt: '',
            stale: false
        };
        doc.qa.push(pair);
        created.push(pair);
    });
    hdAdmRecountQa();
    return created;
}

function hdAdmQaAdd(docId, payload) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const question = String(payload.question || '').trim();
    const answer = String(payload.answer || '').trim();
    if (question.length < 8) return { ok: false, message: 'Вопрос короче 8 символов' };
    if (answer.length < 20) return { ok: false, message: 'Ответ короче 20 символов: модель поймёт превратно' };
    const chunk = doc.chunks.find(item => item.id === payload.chunkId);
    if (!chunk) return { ok: false, message: 'Выберите чанк-источник' };

    const pair = {
        id: hdAdmUid('q'),
        chunkId: chunk.id,
        question: question,
        answer: answer,
        answerType: payload.answerType || 'interpretation',
        scale: payload.scale || '',
        covers: payload.covers || null,
        state: 'draft',
        generatedBy: '',
        reviewedBy: '',
        reviewedAt: '',
        stale: false
    };
    doc.qa.push(pair);
    hdAdmRecountQa();
    hdAdmLog({ action: 'qa-add', object: doc.id, details: '«' + question.slice(0, 60) + '»' });
    hdAdmSave();
    return { ok: true, pair: pair };
}

function hdAdmQaSetState(docId, qaId, nextState, options) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const pair = doc.qa.find(item => item.id === qaId);
    if (!pair) return { ok: false, message: 'Пара не найдена' };
    if (nextState === 'approved' && pair.conflictWith && pair.conflictWith.length) {
        return { ok: false, message: 'Сначала разберите конфликт диапазонов: две пары претендуют на одни значения' };
    }
    /* Метка «пара устарела» снимается утверждением: администратор и есть тот, кто
       перечитал пару против текущего источника. Иначе после правки текста пара
       навсегда осталась бы в черновиках без выхода. */
    if (nextState === 'approved' && pair.stale) {
        pair.stale = false;
        pair.staleReason = '';
    }
    pair.state = nextState;
    if (nextState === 'approved') {
        pair.reviewedBy = hdAdm.state.me.name;
        pair.reviewedAt = new Date().toISOString();
    }
    if (nextState === 'disabled') {
        pair.disabledReason = (options && options.reason) || 'снята администратором';
        pair.disabledBy = hdAdm.state.me.name;
    }
    hdAdmLog({
        action: nextState === 'approved' ? 'qa-approve' : 'qa-reject',
        object: doc.id,
        details: '«' + pair.question.slice(0, 60) + '»'
    });
    hdAdmSave();
    return { ok: true };
}

function hdAdmQaRemove(docId, qaId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const index = doc.qa.findIndex(item => item.id === qaId);
    if (index < 0) return { ok: false, message: 'Пара не найдена' };
    doc.qa.splice(index, 1);
    hdAdmRecountQa();
    hdAdmSave();
    return { ok: true };
}

/* ------------------------------------------------------------ валидация */

const HD_ADM_PII_PATTERNS = [
    { code: 'email', regex: /[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}/gi, label: 'адрес электронной почты' },
    { code: 'phone', regex: /(\+7|8)[\s-]?\(?\d{3}\)?[\s-]?\d{3}[\s-]?\d{2}[\s-]?\d{2}/g, label: 'номер телефона' },
    { code: 'passport', regex: /\b\d{2}\s?\d{2}\s?№?\s?\d{6}\b/g, label: 'похоже на паспортные данные' }
];

/* Валидатор отвечает на вопрос «можно ли это публиковать», а не «правильный
   ли это текст». Медицинскую семантику проверяет человек: 4 глаза. */
const HD_ADM_FORCE_BLOCKED = ['rights', 'no-text', 'text-short'];

function hdAdmValidate(doc) {
    const items = [];
    const add = (level, code, title, detail, fix) => items.push({ level: level, code: code, title: title, detail: detail, fix: fix || '' });

    if (!doc.surveyId) add('error', 'survey', 'Не выбран опрос', 'Документ без опроса не к чему привязать в поиске.', 'Выберите опрос в заявке.');
    if (!String(doc.text || '').trim()) {
        add('error', 'no-text', 'Нет текстового слоя', 'Из файла не извлечён текст: сканы требуют распознавания.', 'Запросите у врача версию с текстовым слоем.');
    } else if (doc.text.trim().length < 200) {
        add('error', 'text-short', 'Текст слишком короткий', 'Меньше 200 символов: отвечать будет нечем.', 'Проверьте, тот ли файл загружен.');
    } else {
        add('ok', 'text', 'Текст извлечён', doc.text.trim().length + ' символов, около ' + Math.ceil(doc.text.length / 1800) + ' страниц текста.');
    }

    const name = String(doc.originalName || '');
    const extension = (name.split('.').pop() || '').toLowerCase();
    if (/^(pdf|docx|txt|md|odt|rtf)$/.test(extension)) add('ok', 'format', 'Формат поддерживается', '.' + extension + ' — разбор поддерживается конвейером.');
    else if (extension) add('warn', 'format', 'Нестандартный формат', '.' + extension + ' — сервер может отказать в разборе.', 'Попросите PDF или DOCX.');

    if (Number(doc.sizeBytes) > 20 * 1024 * 1024) add('warn', 'size', 'Большой файл', 'Больше 20 МБ: разбор займёт время, проверьте, нет ли лишних страниц.');

    const rights = HD_ADM_RIGHTS[doc.rights] || HD_ADM_RIGHTS.unknown;
    if (!rights.indexable) {
        add('error', 'rights', 'Права не подтверждены',
            'Документ можно хранить и читать, но в поиск он не попадает, пока права не подтверждены: ' +
            'без этого обещание «ответы пациентов опираются на документ» было бы ложью.',
            'Подтвердите права у владельца методики и выберите «Права подтверждены» в карточке документа.');
    } else {
        add('ok', 'rights', 'Права подтверждены', 'Документ может участвовать в ответах пациентам.');
    }

    const headings = (doc.text.match(/^\s*#{1,4}\s+/gm) || []).length;
    if (doc.text.trim()) {
        if (headings >= 2) add('ok', 'headings', 'Есть структура', headings + ' заголовка: нарезка пойдёт по разделам.');
        else add('warn', 'no-headings', 'Нет заголовков разделов', 'Документ нарежется одной портянкой: поиск будет хуже.', 'Добавьте заголовки «## Раздел» в текст или просите структурированный документ.');
    }

    const sections = hdAdmSplitSections(doc.text);
    const longSections = sections.filter(section => section.text.length > 1400);
    if (longSections.length) {
        add('warn', 'long-chunk', 'Есть слишком длинные разделы', longSections.length + ' раздел(ов) длиннее 1400 символов — их придётся делить.', 'Разделите раздел на подразделы.');
    }

    /* Совпадение ищем и по sha256 файла, и по тексту: после правки sha256
       остаётся хешем исходного файла, а текст документа уже другой. */
    const textHash = hdAdmHash(doc.text);
    const duplicate = hdAdm.state.documents.find(other => other.id !== doc.id
        && other.status !== 'archived'
        && (other.sha256 === doc.sha256 || hdAdmHash(other.text) === textHash));
    if (duplicate) {
        add('error', 'duplicate', 'Такой документ уже есть', 'Совпадает текст или sha256 с «' + duplicate.title + '».', 'Если это новая версия — оформите её как замену: текущая будет в архиве.');
    }

    HD_ADM_PII_PATTERNS.forEach(pattern => {
        const matches = String(doc.text || '').match(pattern.regex);
        if (matches && matches.length) {
            add('warn', 'pii', 'В тексте есть персональные данные', 'Найдено: ' + matches.length + ' (' + pattern.label + '). Пример: ' + matches[0], 'Уберите персональные данные: они попадут в контекст модели.');
        }
    });

    const numericClaims = (String(doc.text || '').match(/\b\d{1,2}\s*(балл|балла|баллов)\b/gi) || []).length;
    if (numericClaims >= 3) {
        add('warn', 'thresholds', 'Много числовых порогов', numericClaims + ' упоминания баллов: проверьте, что пороги совпадают с карточкой методики.', 'Сверьте с версией методики: расхождение ломает расчёт.');
    }

    const activeChunks = hdAdmActiveChunks(doc);
    if (activeChunks.length) add('ok', 'chunks', 'Нарезка готова', activeChunks.length + ' активных чанков, ' + activeChunks.reduce((sum, chunk) => sum + chunk.tokens, 0) + ' токенов.');
    else add('warn', 'chunks-missing', 'Нарезки ещё нет', 'Чанки появятся при подключении к RAG — это делает администратор.', 'Ничего не нужно: подключение соберёт чанки автоматически.');

    const approved = doc.qa.filter(pair => pair.state === 'approved').length;
    if (doc.status !== 'uploaded' && !doc.qa.length) {
        add('warn', 'qa-missing', 'Нет пар «вопрос-ответ»', 'Смысловой поиск будет работать только по чанкам.', 'Сгенерируйте пары и утвердите их.');
    } else if (approved) {
        add('ok', 'qa', 'Пары утверждены', approved + ' утверждённых пар.');
    }

    const conflicted = doc.qa.filter(pair => pair.state === 'ambiguous').length;
    if (conflicted) add('error', 'qa-conflict', 'Конфликт диапазонов', conflicted + ' пар(ы) претендуют на одни и те же значения.', 'Оставьте одну трактовку или разведите диапазоны.');

    const stale = doc.qa.filter(pair => pair.stale).length;
    if (stale) add('warn', 'qa-stale', 'Пары устарели', stale + ' пар(ы) ссылаются на изменённый текст.', 'Перечитайте пары и утвердите заново.');

    if (doc.warnings && doc.warnings.length) {
        doc.warnings.forEach(warning => add('warn', 'extraction', 'Предупреждение разбора', warning));
    }

    const errors = items.filter(item => item.level === 'error').length;
    const warns = items.filter(item => item.level === 'warn').length;
    /* Часть ошибок принудительно не обходится: подключение без прав или без
       текста не «риск», а обещание, которого система не выполнит. */
    const forceBlocked = items.filter(item =>
        item.level === 'error' && HD_ADM_FORCE_BLOCKED.indexOf(item.code) >= 0);
    return {
        items: items,
        errors: errors,
        warns: warns,
        level: errors ? 'error' : (warns ? 'warn' : 'ok'),
        canApprove: errors === 0,
        forceAllowed: forceBlocked.length === 0,
        forceBlocked: forceBlocked,
        summary: errors
            ? errors + ' ' + hdAdmPlural(errors, 'блокирующее замечание', 'блокирующих замечания', 'блокирующих замечаний')
            : (warns
                ? warns + ' ' + hdAdmPlural(warns, 'замечание', 'замечания', 'замечаний') + ' без блокировки'
                : 'Замечаний нет')
    };
}

/* --------------------------------------------------- решения администратора */

/* Настройки-правила читаются здесь, а не только пишутся: переключатель, который
   ни на что не влияет, хуже отсутствующего. Отсутствие поля считается «включено». */
function hdAdmFourEyes() {
    const settings = (hdAdm.state && hdAdm.state.settings) || {};
    return settings.fourEyes !== false;
}

function hdAdmNotifyClinician() {
    const settings = (hdAdm.state && hdAdm.state.settings) || {};
    return settings.notifyClinician !== false;
}

function hdAdmDocLetterContext(doc) {
    const validation = hdAdmValidate(doc);
    return {
        doc: doc,
        survey: hdAdmSurveyTitle(doc.surveyId),
        validation: validation,
        reviewer: hdAdm.state.me.name
    };
}

/* Где документ с точки зрения выдачи: в поиске, ждёт публикации, снят
   переключателем методики. Письмо врачу не должно обещать RAG, пока документа
   нет в поиске: поиск читает опубликованный снимок, а не живые чанки. */
function hdAdmDocIndexState(doc) {
    if (!doc) return 'missing';
    if (doc.status !== 'indexed') return 'not-indexed';
    if (!(HD_ADM_RIGHTS[doc.rights] || {}).indexable) return 'rights';
    const survey = hdAdmSurvey(doc.surveyId);
    const card = survey ? hdAdmCard(survey.code) : null;
    if (card && card.paused) return 'paused';
    const snapshot = hdAdmCurrentSnapshot();
    if (!snapshot) return 'unpublished';
    const inSnapshot = hdAdmActiveChunks(doc).some(chunk => !!snapshot.chunks[chunk.id]);
    return inSnapshot ? 'search' : 'unpublished';
}

function hdAdmComposeLetter(doc, kind, options) {
    const context = hdAdmDocLetterContext(doc);
    const to = (doc.submittedBy && doc.submittedBy.email) || 'clinician@healthdiary.ru';
    const toName = (doc.submittedBy && doc.submittedBy.name) || 'коллега';
    const survey = context.survey;
    const when = new Date();
    const dateLabel = hdAdmPad(when.getDate()) + '.' + hdAdmPad(when.getMonth() + 1) + '.' + when.getFullYear() + ' ' + hdAdmPad(when.getHours()) + ':' + hdAdmPad(when.getMinutes());
    const okItems = context.validation.items.filter(item => item.level === 'ok');
    const warnItems = context.validation.items.filter(item => item.level === 'warn');
    const errorItems = context.validation.items.filter(item => item.level === 'error');
    const lines = [];

    if (kind === 'approved') {
        /* Обещание в письме зависит от того, где документ на самом деле: пока
           его нет в опубликованном снимке, ответы пациентов на него не опираются. */
        const indexState = hdAdmDocIndexState(doc);
        const promise = indexState === 'search'
            ? 'Ответы пациентов теперь могут опираться на этот документ, ссылка на источник сохраняется в каждом ответе.'
            : (indexState === 'paused'
                ? 'Документ подключён к базе знаний, но методика сейчас снята с выдачи: ответы пациентов на него не опираются, пока карточку не вернут.'
                : 'Документ подключён к базе знаний, но в опубликованном снимке индекса его ещё нет: ответы пациентов начнут опираться на него после публикации новой версии индекса.');
        lines.push('Здравствуйте, ' + toName + '!');
        lines.push('');
        lines.push('Документ «' + doc.title + '» проверен и подключён к RAG.');
        lines.push('Опрос: ' + survey + '.');
        lines.push(promise);
        lines.push('');
        lines.push('Что проверено:');
        okItems.forEach(item => lines.push('— ' + item.title + ': ' + item.detail));
        if (warnItems.length) {
            lines.push('');
            lines.push('Замечания, которые не блокируют подключение:');
            warnItems.forEach(item => lines.push('— ' + item.title + '. ' + item.detail + (item.fix ? ' Что сделать: ' + item.fix : '')));
        }
        lines.push('');
        lines.push('Чанков в индексе: ' + hdAdmActiveChunks(doc).length + '. Версия индекса: ' + ((hdAdmCurrentSnapshot() || {}).version || '—') + '.');
        lines.push('');
        lines.push('Проверил: ' + context.reviewer + ', администратор базы знаний.');
        lines.push('Дата: ' + dateLabel + '.');
        lines.push('');
        lines.push('Если формулировки в документе изменятся, загрузите новую версию: старая уйдёт в архив, ответы пациентов переключатся на новую.');
        return {
            to: to,
            toName: toName,
            subject: 'HealthDiary: документ «' + doc.title + '» подключён к RAG',
            body: lines.join('\n'),
            kind: 'approved'
        };
    }

    lines.push('Здравствуйте, ' + toName + '!');
    lines.push('');
    lines.push('Документ «' + doc.title + '» возвращён на доработку. В RAG он не попал.');
    lines.push('Опрос: ' + survey + '.');
    if (options && options.comment) {
        lines.push('');
        lines.push('Комментарий администратора:');
        lines.push(options.comment);
    }
    if (errorItems.length || warnItems.length) {
        lines.push('');
        lines.push('Замечания проверки:');
        let index = 1;
        errorItems.concat(warnItems).forEach(item => {
            lines.push(index + ') ' + item.title + '. ' + item.detail + (item.fix ? ' Что сделать: ' + item.fix : ''));
            index += 1;
        });
    }
    lines.push('');
    lines.push('Что дальше: исправьте документ и загрузите его снова — заявка опять попадёт в очередь проверки. Если это новая версия уже подключённого документа, укажите это в комментарии к загрузке.');
    lines.push('');
    lines.push('Проверил: ' + context.reviewer + ', администратор базы знаний.');
    lines.push('Дата: ' + dateLabel + '.');
    return {
        to: to,
        toName: toName,
        subject: 'HealthDiary: документ «' + doc.title + '» возвращён на доработку',
        body: lines.join('\n'),
        kind: 'rejected'
    };
}

function hdAdmMailto(letter) {
    const subject = encodeURIComponent(letter.subject || 'HealthDiary');
    const body = encodeURIComponent(letter.body || '');
    return 'mailto:' + encodeURIComponent(letter.to || '') + '?subject=' + subject + '&body=' + body;
}

function hdAdmApprove(docId, options) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const validation = hdAdmValidate(doc);
    if (!validation.canApprove) {
        if (!(options && options.force)) {
            return { ok: false, message: validation.summary + ': подключение заблокировано', validation: validation };
        }
        /* Принудительность — только для замечаний, которые человек вправе взять
           на себя. Прав нет — подключать нечего: документ не попадёт в поиск. */
        if (!validation.forceAllowed) {
            const hard = validation.forceBlocked.map(item => item.title).join('; ');
            return {
                ok: false,
                message: 'Принудительное подключение не обходит блокировку: ' + hard + '. Сначала исправьте это.',
                validation: validation
            };
        }
    }
    if (!doc.chunks.length) doc.chunks = hdAdmChunkDocument(doc);
    if (!doc.qa.length) hdAdmGenerateQa(doc);
    hdAdmRecountChunks(doc);

    doc.status = 'indexed';
    doc.reviewedBy = hdAdm.state.me.name;
    doc.reviewedAt = new Date().toISOString();
    doc.review = { comment: (options && options.comment) || '', items: [], at: doc.reviewedAt };
    doc.history.unshift({
        at: doc.reviewedAt,
        by: doc.reviewedBy,
        action: 'approve',
        note: 'Подключено к RAG: ' + doc.chunks.length + ' чанков'
    });

    const letter = hdAdmComposeLetter(doc, 'approved');
    const queued = hdAdmPushLetter(letter, doc);
    hdAdmLog({
        action: 'approve',
        object: doc.id,
        details: doc.chunks.length + ' чанков, ' + (queued ? 'письмо врачу поставлено в очередь' : 'письмо не формировалось: уведомления отключены в настройках')
    });
    hdAdmSave();
    return {
        ok: true,
        letter: letter,
        notified: !!queued,
        chunks: doc.chunks.length,
        indexState: hdAdmDocIndexState(doc)
    };
}

function hdAdmReject(docId, options) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    const comment = String((options && options.comment) || '').trim();
    if (comment.length < 10) return { ok: false, message: 'Комментарий короче 10 символов: врачу нужно объяснить причину' };
    doc.status = 'rejected';
    doc.reviewedBy = hdAdm.state.me.name;
    doc.reviewedAt = new Date().toISOString();
    doc.review = {
        comment: comment,
        items: (options && options.items) || [],
        at: doc.reviewedAt
    };
    doc.chunks = doc.chunks || [];
    doc.history.unshift({
        at: doc.reviewedAt,
        by: doc.reviewedBy,
        action: 'reject',
        note: comment.slice(0, 120)
    });
    const letter = hdAdmComposeLetter(doc, 'rejected', { comment: comment });
    const queued = hdAdmPushLetter(letter, doc);
    hdAdmLog({
        action: 'reject',
        object: doc.id,
        details: queued ? 'письмо врачу поставлено в очередь' : 'письмо не формировалось: уведомления отключены в настройках'
    });
    hdAdmSave();
    return { ok: true, letter: letter, notified: !!queued };
}

function hdAdmPushLetter(letter, doc) {
    const state = hdAdm.state;
    /* «Уведомлять врача письмом» — не декорация: при выключенном флаге письмо не
       формируется и решение не зеркалится в кабинет врача. */
    if (!hdAdmNotifyClinician()) return null;
    const record = {
        id: hdAdmUid('lt'),
        at: new Date().toISOString(),
        to: letter.to,
        toName: letter.toName,
        kind: letter.kind,
        docId: doc ? doc.id : '',
        docTitle: doc ? doc.title : '',
        subject: letter.subject,
        body: letter.body,
        status: 'queued'
    };
    state.letters.unshift(record);
    /* Письмо кладём и в общую очередь решений, чтобы кабинет врача на другой
       странице увидел результат проверки даже без сервера. */
    try {
        if (typeof localStorage !== 'undefined' && localStorage) {
            const raw = localStorage.getItem(HD_ADM_DECISIONS_KEY);
            const list = raw ? JSON.parse(raw) : [];
            list.unshift({
                docId: doc ? doc.id : '',
                sourceRef: doc && doc.importSource ? doc.importSource : '',
                sha256: doc ? doc.sha256 : '',
                title: doc ? doc.title : '',
                state: letter.kind === 'approved' ? 'approved' : 'rejected',
                comment: doc && doc.review ? doc.review.comment : '',
                at: record.at,
                subject: record.subject,
                body: record.body,
                letterId: record.id
            });
            localStorage.setItem(HD_ADM_DECISIONS_KEY, JSON.stringify(list.slice(0, 60)));
        }
    } catch (error) { /* хранилище недоступно — письмо всё равно в админке */ }
    return record;
}

/* Заявки, пришедшие из кабинета врача (localStorage, локальный транспорт).
   В рабочей схеме это `POST /api/kb/documents`; отдельной таблицы очереди
   проверки в БД нет, поэтому заявки читаются из `hdAdminPending`. */
function hdAdmSyncPending() {
    const state = hdAdm.state;
    if (!state) return 0;
    const storage = hdAdmStorage();
    if (!storage) return 0;
    let raw = null;
    try {
        raw = storage.getItem(HD_ADM_PENDING_KEY);
    } catch (error) {
        return 0;
    }
    if (!raw) return 0;
    let list = [];
    try {
        list = JSON.parse(raw);
    } catch (error) {
        return 0;
    }
    if (!Array.isArray(list)) return 0;
    let imported = 0;
    /* Заявку кладёт в localStorage кабинет врача, поэтому её поля — недоверенный
       ввод: surveyId, rights, sha256 и размеры можно подменить. Принимаем только
       то, что сверено со справочниками, остальное заменяем безопасным значением
       и оставляем след в doc.warnings и истории документа. */
    const nonNegative = value => {
        if (value === undefined || value === null || value === '') return { value: 0, bad: false };
        const num = Number(value);
        if (!Number.isFinite(num) || num < 0) return { value: 0, bad: true };
        return { value: Math.round(num), bad: false };
    };
    list.forEach(item => {
        if (!item || !item.id) return;
        if (state.importedSources.indexOf(item.id) >= 0) return;
        /* Архивная заявка не считается импортированной: если врач пришлёт её
           снова, она должна попасть в очередь, а не в «уже есть». */
        const exists = state.documents.some(doc => doc.status !== 'archived'
            && (doc.importSource === item.id || doc.id === item.id));
        if (exists) return;
        /* Текст заявки — недоверенный ввод: в старых заявках demoText мог быть
           флагом, а не текстом. Принимаем только строки, иначе в doc.text попадёт
           «true» и документ будет выглядеть разобранным. */
        const rawText = typeof item.text === 'string' ? item.text : '';
        const demoText = typeof item.demoText === 'string' ? item.demoText : '';
        const text = rawText || demoText;
        const hasText = !!text.trim();
        const warnings = [];
        const replaced = [];

        const surveyRaw = String(item.surveyId || '').trim();
        const survey = surveyRaw ? hdAdmSurvey(surveyRaw) : null;
        if (surveyRaw && !survey) {
            warnings.push('Опрос из заявки не найден в справочнике: выберите опрос вручную, иначе подключить документ нельзя.');
            replaced.push('опрос');
        }

        const rightsRaw = String(item.rights || '');
        const rightsKnown = !!rightsRaw && Object.prototype.hasOwnProperty.call(HD_ADM_RIGHTS, rightsRaw);
        if (rightsRaw && !rightsKnown) {
            warnings.push('Права из заявки не распознаны: подтвердите права вручную — без подтверждения документ не подключается.');
            replaced.push('права');
        }

        const shaRaw = String(item.sha256 || '').trim();
        const shaValid = /^[0-9a-f]{64}$/i.test(shaRaw);
        if (shaRaw && !shaValid) {
            warnings.push('sha256 из заявки не похож на контрольную сумму файла (нужно 64 шестнадцатеричных символа): подпись пересчитана по тексту.');
            replaced.push('sha256');
        }

        const size = nonNegative(item.sizeBytes);
        if (size.bad) {
            warnings.push('Размер файла из заявки некорректен (не число или отрицательный): записано 0 байт.');
            replaced.push('размер файла');
        }
        const pages = nonNegative(item.pageCount);
        if (pages.bad) {
            warnings.push('Число страниц из заявки некорректно (не число или отрицательное): записано 0.');
            replaced.push('страницы');
        }

        /* Если заявка с таким id уже лежит в архиве, повторный импорт получает
           собственный id: иначе hdAdmDocument нашёл бы архивную копию. */
        const docId = state.documents.some(doc => doc.id === item.id) ? hdAdmUid('d') : item.id;
        const doc = hdAdmNewDocument({
            id: docId,
            title: item.title || item.fileName || 'Документ без названия',
            surveyId: survey ? survey.id : '',
            /* Заявка без текста — не «ждёт решения», а «не разобралась»: решать
               нечего, пока врач не пришлёт файл с текстовым слоем. */
            status: hasText ? 'uploaded' : 'failed',
            rights: rightsKnown ? rightsRaw : 'unknown',
            sha256: shaValid ? shaRaw : hdAdmHash(text).repeat(8),
            sizeBytes: size.value,
            pageCount: pages.value,
            mimeType: item.mimeType || '',
            originalName: item.fileName || '',
            originalKind: item.originalKind || 'text',
            submittedBy: { name: item.author || 'Врач', email: item.authorEmail || '', role: 'clinician' },
            submittedAt: item.at || new Date().toISOString(),
            text: text,
            demoText: !!item.demoText,
            importSource: item.id,
            notes: item.note || '',
            history: [{
                at: item.at || new Date().toISOString(),
                by: item.author || 'Врач',
                action: 'import-pending',
                note: item.note || 'Заявка из кабинета врача'
            }]
        });
        /* hdAdmSeedDocument подставляет свою оценку вместо нулевого значения:
           для заявки ноль должен остаться нулём, а не превратиться в догадку. */
        doc.sizeBytes = size.value;
        doc.pageCount = pages.value;
        if (!hasText) {
            warnings.push('Заявка пришла без текста: подключить её нельзя — запросите у врача файл с текстовым слоем.');
        }
        if (warnings.length) doc.warnings = warnings;
        if (replaced.length) {
            doc.history.unshift({
                at: item.at || new Date().toISOString(),
                by: item.author || 'Врач',
                action: 'import-pending',
                note: 'Поля заявки заменены при импорте: ' + replaced.join(', ')
            });
        }
        state.documents.push(doc);
        state.importedSources.push(item.id);
        hdAdmLog({ action: 'import-pending', object: doc.id, details: 'заявка врача «' + doc.title.slice(0, 60) + '»' }, true);
        imported += 1;
    });
    if (imported) hdAdmSave();
    return imported;
}

/* ------------------------------------------------------------ документы */

function hdAdmAddDocument(payload) {
    const state = hdAdm.state;
    const title = String(payload.title || '').trim();
    if (title.length < 3) return { ok: false, message: 'Название короче 3 символов' };
    if (!payload.surveyId) return { ok: false, message: 'Выберите опрос' };
    const text = String(payload.text || '');
    const doc = hdAdmNewDocument({
        id: hdAdmUid('d'),
        title: title,
        surveyId: payload.surveyId,
        status: 'uploaded',
        rights: payload.rights || 'unknown',
        sha256: payload.sha256 || hdAdmHash(text).repeat(8),
        sizeBytes: payload.sizeBytes || Math.round(text.length * 1.6),
        pageCount: payload.pageCount || Math.max(1, Math.round(text.length / 1400)),
        mimeType: payload.mimeType || 'text/plain',
        originalName: payload.originalName || 'document.txt',
        originalKind: payload.originalKind || 'text',
        submittedBy: payload.submittedBy || { name: state.me.name, email: state.me.email, role: 'admin' },
        submittedAt: new Date().toISOString(),
        text: text,
        notes: payload.note || '',
        history: [{
            at: new Date().toISOString(),
            by: state.me.name,
            action: 'upload',
            note: 'Загружено администратором'
        }]
    });
    /* Без текста документ не «ждёт решения», а не разобрался: подключать нечего. */
    if (!text.trim()) {
        doc.status = 'failed';
        doc.warnings = ['Текстовый слой не извлечён: без текста документ не подключается.'];
    }
    state.documents.push(doc);
    hdAdmLog({ action: 'upload', object: doc.id, details: title });
    hdAdmSave();
    return { ok: true, doc: doc };
}

function hdAdmArchive(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    /* Запоминаем статус: возврат из архива обязан вернуть документ туда, где он
       был. Иначе подключённый к RAG («indexed») документ после «архив → вернуть»
       становится «chunked» и молча выпадает из поиска, хотя его чанки остаются
       в опубликованном снимке. */
    if (doc.status !== 'archived') doc.statusBeforeArchive = doc.status;
    doc.status = 'archived';
    doc.archivedAt = new Date().toISOString();
    doc.history.unshift({ at: doc.archivedAt, by: hdAdm.state.me.name, action: 'archive', note: 'Документ убран из поиска' });
    /* Запись об импорте снимаем: импортированный источник не должен навсегда
       блокировать повторную заявку того же врача. */
    if (doc.importSource && Array.isArray(hdAdm.state.importedSources)) {
        const at = hdAdm.state.importedSources.indexOf(doc.importSource);
        if (at >= 0) hdAdm.state.importedSources.splice(at, 1);
    }
    hdAdmLog({ action: 'archive', object: doc.id, details: 'скрыт из поиска' });
    hdAdmSave();
    return { ok: true };
}

function hdAdmRestore(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    /* Возвращаем статус, который был до архивации. Он валиден, только если
       известен HD_ADM_STATUS и не «archived»; иначе — прежнее поведение. */
    const before = doc.statusBeforeArchive;
    const known = typeof before === 'string' && Object.prototype.hasOwnProperty.call(HD_ADM_STATUS, before);
    doc.status = known && before !== 'archived'
        ? before
        : (doc.chunks.length ? 'chunked' : 'uploaded');
    doc.statusBeforeArchive = '';
    doc.archivedAt = '';
    doc.history.unshift({ at: new Date().toISOString(), by: hdAdm.state.me.name, action: 'archive', note: 'Возвращён из архива' });
    hdAdmLog({ action: 'archive', object: doc.id, details: 'восстановлен из архива' });
    hdAdmSave();
    return { ok: true };
}

function hdAdmSetRights(docId, rights) {
    const doc = hdAdmDocument(docId);
    if (!doc) return { ok: false, message: 'Документ не найден' };
    if (!HD_ADM_RIGHTS[rights]) return { ok: false, message: 'Неизвестный статус прав' };
    doc.rights = rights;
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'edit-text',
        note: 'Права: ' + HD_ADM_RIGHTS[rights].label
    });
    hdAdmLog({ action: 'settings', object: doc.id, details: 'права → ' + HD_ADM_RIGHTS[rights].label });
    hdAdmSave();
    return { ok: true };
}

/* ---------------------------------------------------------- снимок индекса */

/* Чанки документа в опубликованном снимке. Ключ — id чанка, поэтому правка
   живого чанка в снимок не попадает: поиск видит ровно опубликованную версию. */
function hdAdmSnapshotChunks(snapshot, doc) {
    if (!snapshot || !snapshot.chunks) return [];
    const out = [];
    Object.keys(snapshot.chunks).forEach(id => {
        const saved = snapshot.chunks[id];
        if (!saved || saved.docId !== doc.id) return;
        out.push({
            id: id,
            ordinal: out.length + 1,
            heading: saved.heading,
            text: saved.text,
            rev: saved.rev,
            active: true,
            tokens: hdAdmTokens(saved.text)
        });
    });
    return out;
}

/* Пул поиска — это снимок индекса, а не живые чанки: правка документа попадает
   к пациентам только после публикации. Живыми остаются только фильтры: статус
   документа, подтверждённые права и снятая с выдачи методика. Если снимка нет,
   честно ищем по черновику (hdAdmSearch помечает это в результате). */
function hdAdmPool() {
    const state = hdAdm.state;
    if (!state) return [];
    const paused = {};
    state.cards.forEach(card => { paused[card.code] = !!card.paused; });
    const snapshot = hdAdmCurrentSnapshot();
    const out = [];
    state.documents.forEach(doc => {
        if (doc.status !== 'indexed') return;
        if (!(HD_ADM_RIGHTS[doc.rights] || {}).indexable) return;
        const survey = hdAdmSurvey(doc.surveyId);
        if (survey && paused[survey.code]) return;
        const chunks = snapshot ? hdAdmSnapshotChunks(snapshot, doc) : hdAdmActiveChunks(doc);
        chunks.forEach(chunk => {
            out.push({ doc: doc, chunk: chunk, survey: survey });
        });
    });
    return out;
}

function hdAdmDraftDiff() {
    const state = hdAdm.state;
    const snapshot = hdAdmCurrentSnapshot();
    const diff = { added: [], changed: [], removed: [], qaAdded: [], qaChanged: [], cardsChanged: [], total: 0 };
    if (!state) return diff;
    /* Пока индекс не публиковался, снимка нет — и это не «изменений ноль»:
       всё, что доступно поиску, для будущего снимка новое. Иначе первая
       публикация блокировалась бы сама собой. */
    const base = snapshot || { chunks: {}, qa: {}, cards: {} };

    /* В индекс попадают только подключённые документы с подтверждёнными правами.
       Заявка в очереди и документ без прав — черновик, а не «изменение индекса». */
    const publishable = state.documents.filter(doc => doc.status === 'indexed'
        && (HD_ADM_RIGHTS[doc.rights] || {}).indexable);

    publishable.forEach(doc => {
        hdAdmActiveChunks(doc).forEach(chunk => {
            const known = base.chunks[chunk.id];
            if (!known) {
                diff.added.push({ doc: doc, chunk: chunk });
                return;
            }
            if (known.rev !== chunk.rev || known.text !== chunk.text) diff.changed.push({ doc: doc, chunk: chunk, was: known });
        });
        doc.qa.forEach(pair => {
            const known = base.qa[pair.id];
            if (!known) {
                if (pair.state === 'approved') diff.qaAdded.push({ doc: doc, pair: pair });
                return;
            }
            if (known.state !== pair.state) diff.qaChanged.push({ doc: doc, pair: pair, was: known.state });
        });
    });

    const live = {};
    publishable.forEach(doc => {
        hdAdmActiveChunks(doc).forEach(chunk => { live[chunk.id] = { doc: doc, chunk: chunk }; });
    });
    Object.keys(base.chunks).forEach(id => {
        if (!live[id]) diff.removed.push({ doc: hdAdmDocument(base.chunks[id].docId), chunk: { id: id, heading: base.chunks[id].heading } });
    });

    state.cards.forEach(card => {
        const version = base.cards[card.code];
        if (version !== card.version) diff.cardsChanged.push({ card: card, was: version || '—' });
    });

    diff.total = diff.added.length + diff.changed.length + diff.removed.length + diff.qaAdded.length + diff.qaChanged.length + diff.cardsChanged.length;
    return diff;
}

function hdAdmPublish(options) {
    const state = hdAdm.state;
    const diff = hdAdmDraftDiff();
    if (!diff.total && !(options && options.force)) {
        return { ok: false, message: 'Изменений нет: индекс совпадает с опубликованным снимком' };
    }
    const previous = hdAdmCurrentSnapshot();
    const version = previous ? previous.version + 1 : 1;
    const snapshot = {
        version: version,
        at: new Date().toISOString(),
        by: state.me.name,
        note: (options && options.note) || 'Публикация из админ-панели',
        chunks: {},
        qa: {},
        cards: {},
        counts: {}
    };
    state.documents.forEach(doc => {
        /* В снимок входит ровно то, что доступно поиску: подключённый документ
           с подтверждёнными правами. Выключенная методика остаётся в снимке —
           её снимает фильтр на этапе запроса, а не публикация. */
        if (doc.status !== 'indexed') return;
        if (!(HD_ADM_RIGHTS[doc.rights] || {}).indexable) return;
        hdAdmActiveChunks(doc).forEach(chunk => {
            snapshot.chunks[chunk.id] = { rev: chunk.rev, text: chunk.text, heading: chunk.heading, docId: doc.id };
        });
        doc.qa.forEach(pair => {
            snapshot.qa[pair.id] = { state: pair.state, docId: doc.id };
        });
    });
    state.cards.forEach(card => { snapshot.cards[card.code] = card.version; });
    snapshot.counts = hdAdmSnapshotCounts(snapshot);
    state.snapshots.forEach(item => { item.isCurrent = false; });
    snapshot.isCurrent = true;
    state.snapshots.push(snapshot);
    hdAdmLog({
        action: 'publish',
        object: 'snapshot#' + version,
        details: snapshot.counts.chunks + ' чанков, ' + snapshot.counts.qa + ' пар, изменений ' + diff.total
    });
    hdAdmSave();
    return { ok: true, snapshot: snapshot, diff: diff };
}

function hdAdmRollback(version, options) {
    const state = hdAdm.state;
    const source = state.snapshots.find(item => item.version === Number(version));
    if (!source) return { ok: false, message: 'Снимок не найден' };

    /* Чанк — производное от doc.text, поэтому откат обязан вернуть и текст:
       иначе правка переживёт откат и следующая перенарезка соберёт чанки из
       прежнего текста, молча отменив откат. Снимок хранит только чанки, поэтому
       возвращаем текст точечно: находим текущий фрагмент чанка в doc.text и
       подставляем текст из снимка. Если фрагмент найти негде — откат
       останавливается: молча потерять правку хуже, чем отказать. */
    const plans = {};
    Object.keys(source.chunks).forEach(chunkId => {
        const saved = source.chunks[chunkId];
        const doc = hdAdmDocument(saved.docId);
        if (!doc) return;
        const chunk = doc.chunks.find(item => item.id === chunkId);
        if (!chunk) return;
        if (chunk.text === saved.text && chunk.heading === saved.heading) return;
        if (!plans[doc.id]) plans[doc.id] = { doc: doc, items: [] };
        plans[doc.id].items.push({ chunk: chunk, saved: saved });
    });

    const lost = [];
    let text = '';
    Object.keys(plans).forEach(docId => {
        const plan = plans[docId];
        text = String(plan.doc.text || '');
        plan.items.forEach(item => {
            const located = hdAdmLocateChunkText(text, item.chunk, item.saved.text);
            if (!located) { lost.push({ doc: plan.doc, chunk: item.chunk }); return; }
            text = text.slice(0, located.from) + located.replacement + text.slice(located.to);
            item.located = located;
        });
    });
    if (lost.length) {
        return {
            ok: false,
            message: 'Откат остановлен: фрагмент чанка «' + lost[0].chunk.heading + '» документа «' +
                lost[0].doc.title + '» не найден в каноническом тексте — вернуть текст нельзя, а без него ' +
                'следующая перенарезка затрёт откат. Сверьте текст документа и повторите.',
            lost: lost.map(item => ({ docId: item.doc.id, chunkId: item.chunk.id }))
        };
    }

    let touched = 0;
    Object.keys(plans).forEach(docId => {
        const plan = plans[docId];
        plan.items.forEach(item => {
            item.chunk.text = item.saved.text;
            item.chunk.heading = item.saved.heading;
            item.chunk.rev += 1;
            touched += 1;
        });
        plan.doc.text = text;
        plan.doc.history.unshift({
            at: new Date().toISOString(),
            by: state.me.name,
            action: 'rollback',
            note: 'Текст и чанки возвращены к снимку v' + version
        });
    });

    /* Пары «вопрос-ответ» тоже возвращаются к состоянию снимка: снимок их хранит. */
    let pairs = 0;
    state.documents.forEach(doc => {
        doc.qa.forEach(pair => {
            const saved = source.qa[pair.id];
            if (!saved || !saved.state) return;
            if (pair.state === saved.state) return;
            pair.state = saved.state;
            pairs += 1;
        });
    });
    state.documents.forEach(doc => {
        if (!doc.chunks.length) return;
        hdAdmRecountChunks(doc);
    });
    hdAdmRecountQa();
    const newVersion = (hdAdmCurrentSnapshot() || { version: 0 }).version + 1;
    const snapshot = {
        version: newVersion,
        at: new Date().toISOString(),
        by: state.me.name,
        note: 'Откат к версии ' + version,
        chunks: hdAdmClone(source.chunks),
        qa: hdAdmClone(source.qa),
        cards: hdAdmClone(source.cards),
        counts: {}
    };
    snapshot.counts = hdAdmSnapshotCounts(snapshot);
    state.snapshots.forEach(item => { item.isCurrent = false; });
    snapshot.isCurrent = true;
    state.snapshots.push(snapshot);
    hdAdmLog({
        action: 'rollback',
        object: 'snapshot#' + newVersion,
        details: 'откат к v' + version + ', возвращено текстов ' + touched + ', пар ' + pairs
    });
    hdAdmSave();
    return { ok: true, snapshot: snapshot, touched: touched, texts: Object.keys(plans).length, pairs: pairs };
}

function hdAdmRebuildKillSwitches() {
    const state = hdAdm.state;
    if (!state) return;
    state.killSwitches = state.cards
        .filter(card => card.paused)
        .map(card => ({
            code: card.code,
            version: card.version,
            reason: card.pausedReason || 'снято администратором',
            at: card.updatedAt
        }));
}

function hdAdmToggleKillSwitch(code) {
    const card = hdAdmCard(code);
    if (!card) return { ok: false, message: 'Карточка не найдена' };
    card.paused = !card.paused;
    card.pausedReason = card.paused ? 'снято администратором' : '';
    card.updatedAt = new Date().toISOString();
    card.updatedBy = hdAdm.state.me.name;
    hdAdmRebuildKillSwitches();
    hdAdmLog({
        action: 'card-pause',
        object: code,
        details: card.paused ? 'снято с выдачи' : 'возвращено в выдачу'
    });
    hdAdmSave();
    return { ok: true, paused: card.paused };
}

/* Новая карточка методики. В локальном режиме карточки не создаются заранее:
   администратор заводит её под опрос, чтобы пары и промпт получили правила.
   Диапазоны заполняются отдельно — пустая карточка честнее выдуманных порогов. */
function hdAdmCreateCard(payload) {
    const state = hdAdm.state;
    if (!state) return { ok: false, message: 'Данные не загружены' };
    const code = String((payload && payload.code) || '').trim();
    const survey = state.surveys.find(item => item.code === code) || null;
    if (!survey) return { ok: false, message: 'Выберите опрос: карточка привязана к коду опроса' };
    if (hdAdmCard(code)) return { ok: false, message: 'Карточка для этого опроса уже есть' };
    const card = {
        code: code,
        title: String((payload && payload.title) || '').trim() ||
            ('Карточка методики «' + survey.title + '»'),
        methodologyVersionId: '',
        version: '0.1',
        scale: code + '_total',
        rangeLabel: '0–0',
        ranges: [],
        redFlags: [],
        actions: [],
        sources: [],
        paused: false,
        updatedAt: new Date().toISOString(),
        updatedBy: state.me.name
    };
    state.cards.push(card);
    hdAdmRebuildKillSwitches();
    hdAdmLog({ action: 'card-save', object: code, details: 'карточка создана, диапазоны не заполнены' });
    hdAdmSave();
    return { ok: true, card: card };
}

function hdAdmSaveCard(code, payload) {
    const card = hdAdmCard(code);
    if (!card) return { ok: false, message: 'Карточка не найдена' };
    /* Правило «четырёх глаз»: диапазоны и красные флаги меняют смысл расчёта,
       поэтому при включённой настройке правку подтверждает второй человек. */
    const secondReviewer = String(payload.secondReviewer || '').trim();
    if (hdAdmFourEyes()) {
        if (secondReviewer.length < 3) {
            return {
                ok: false,
                message: 'Правило «четырёх глаз»: укажите второго ревьюера (ФИО), который подтвердил правку методики'
            };
        }
        if (secondReviewer === hdAdm.state.me.name) {
            return { ok: false, message: 'Второй ревьюер должен быть другим человеком: правило «четырёх глаз» не выполнено' };
        }
    }
    const numeric = ['ranges'];
    if (payload.ranges && !Array.isArray(payload.ranges)) return { ok: false, message: 'ranges должен быть массивом' };
    if (Array.isArray(payload.ranges)) {
        for (const range of payload.ranges) {
            if (typeof range.from !== 'number' || typeof range.to !== 'number') return { ok: false, message: 'У диапазона from/to должны быть числами' };
            if (range.from > range.to) return { ok: false, message: 'Диапазон «' + range.label + '»: from больше to' };
        }
        const sorted = payload.ranges.slice().sort((left, right) => left.from - right.from);
        for (let i = 1; i < sorted.length; i += 1) {
            if (sorted[i].from <= sorted[i - 1].to) return { ok: false, message: 'Диапазоны пересекаются: «' + sorted[i - 1].label + '» и «' + sorted[i].label + '»' };
        }
    }
    const versionParts = String(card.version || '1.0').split('.');
    const nextMinor = Number(versionParts[1] || 0) + 1;
    card.title = payload.title || card.title;
    card.rangeLabel = payload.rangeLabel || card.rangeLabel;
    card.scale = payload.scale || card.scale;
    if (Array.isArray(payload.ranges)) card.ranges = payload.ranges;
    if (Array.isArray(payload.redFlags)) card.redFlags = payload.redFlags;
    if (Array.isArray(payload.actions)) card.actions = payload.actions;
    if (Array.isArray(payload.sources)) card.sources = payload.sources;
    card.version = versionParts[0] + '.' + nextMinor;
    card.updatedAt = new Date().toISOString();
    card.updatedBy = hdAdm.state.me.name;
    card.reviewedBy2 = secondReviewer;
    card.reviewedAt2 = secondReviewer ? card.updatedAt : '';
    hdAdmLog({
        action: 'card-save',
        object: code,
        details: 'версия ' + card.version + (secondReviewer ? ' · подтвердил ' + secondReviewer : ' · второй ревьюер не требовался')
    });
    hdAdmSave();
    return { ok: true, card: card, numeric: numeric };
}

/* --------------------------------------------------------------- поиск */

function hdAdmBuildCorpus() {
    const pool = hdAdmPool();
    return pool.map(item => {
        const tokens = hdAdmTokenize(item.chunk.heading + ' ' + item.chunk.text);
        const counts = {};
        tokens.forEach(token => { counts[token] = (counts[token] || 0) + 1; });
        return {
            doc: item.doc,
            chunk: item.chunk,
            survey: item.survey,
            tokens: tokens,
            counts: counts,
            length: tokens.length
        };
    });
}

function hdAdmBm25(corpus, queryTokens) {
    const k1 = 1.2;
    const b = 0.75;
    const total = corpus.length;
    if (!total) return [];
    const avg = corpus.reduce((sum, item) => sum + item.length, 0) / total || 1;
    const df = {};
    corpus.forEach(item => {
        const seen = {};
        item.tokens.forEach(token => {
            if (!seen[token] && queryTokens.indexOf(token) >= 0) {
                seen[token] = true;
                df[token] = (df[token] || 0) + 1;
            }
        });
    });
    return corpus.map(item => {
        let score = 0;
        queryTokens.forEach(token => {
            const tf = item.counts[token] || 0;
            if (!tf) return;
            const idf = Math.log(1 + (total - (df[token] || 0) + 0.5) / ((df[token] || 0) + 0.5));
            score += idf * (tf * (k1 + 1)) / (tf + k1 * (1 - b + b * (item.length / avg)));
        });
        return { item: item, score: score };
    }).sort((left, right) => right.score - left.score);
}

function hdAdmCosine(corpus, queryVector) {
    const queryLength = Math.sqrt(Object.keys(queryVector).reduce((sum, key) => sum + queryVector[key] * queryVector[key], 0)) || 1;
    return corpus.map(item => {
        let dot = 0;
        Object.keys(queryVector).forEach(key => {
            if (item.counts[key]) dot += queryVector[key] * item.counts[key];
        });
        const itemLength = Math.sqrt(Object.keys(item.counts).reduce((sum, key) => sum + item.counts[key] * item.counts[key], 0)) || 1;
        return { item: item, score: dot / (queryLength * itemLength) };
    }).sort((left, right) => right.score - left.score);
}

function hdAdmSearch(query) {
    const text = String(query || '').trim();
    const corpus = hdAdmBuildCorpus();
    const baseTokens = hdAdmTokenize(text);
    if (!text || !baseTokens.length) {
        return { ok: false, message: 'Введите запрос: минимум одно слово из трёх букв', hits: [], corpus: corpus.length };
    }
    const expanded = hdAdmExpand(baseTokens);
    const vector = {};
    expanded.forEach(token => { vector[token] = (vector[token] || 0) + 1; });

    const lexical = hdAdmBm25(corpus, baseTokens).filter(item => item.score > 0).slice(0, 20);
    const semantic = hdAdmCosine(corpus, vector).filter(item => item.score > 0).slice(0, 20);

    const fused = {};
    const rankOf = {};
    const rrfK = Number((hdAdm.state.settings || {}).rrfK) || 60;
    lexical.forEach((entry, index) => {
        const key = entry.item.chunk.id;
        fused[key] = (fused[key] || 0) + 1 / (rrfK + index + 1);
        rankOf[key] = rankOf[key] || {};
        rankOf[key].lexical = index + 1;
        rankOf[key].lexicalScore = entry.score;
    });
    semantic.forEach((entry, index) => {
        const key = entry.item.chunk.id;
        fused[key] = (fused[key] || 0) + 1 / (rrfK + index + 1);
        rankOf[key] = rankOf[key] || {};
        rankOf[key].semantic = index + 1;
        rankOf[key].semanticScore = entry.score;
    });

    const lookup = {};
    corpus.forEach(item => { lookup[item.chunk.id] = item; });

    const hits = Object.keys(fused).map(key => {
        const item = lookup[key];
        const ranks = rankOf[key];
        /* Устаревшая пара ссылается на текст, которого уже нет: поднимать за неё
           чанк нельзя, иначе выдача опирается на снятое утверждение. */
        const qaBoost = item.doc.qa.filter(pair => pair.chunkId === item.chunk.id && pair.state === 'approved' && !pair.stale).length;
        return {
            chunk: item.chunk,
            doc: item.doc,
            survey: item.survey,
            rrf: fused[key],
            rerank: fused[key] * (1 + Math.min(qaBoost, 4) * 0.06),
            lexicalRank: ranks.lexical || null,
            semanticRank: ranks.semantic || null,
            lexicalScore: ranks.lexicalScore || 0,
            semanticScore: ranks.semanticScore || 0,
            qaApproved: qaBoost
        };
    }).sort((left, right) => right.rerank - left.rerank).slice(0, Number(hdAdm.state.settings.topK || 5));

    hdAdm.lastSearch = { query: text, tokens: baseTokens, expanded: expanded, hits: hits, corpus: corpus.length };
    /* Откуда взялась выдача: опубликованный снимок или черновик. Интерфейс обязан
       подписать это честно, иначе «полигон показывает, что попадёт в промпт»
       превращается в неправду. */
    const snapshot = hdAdmCurrentSnapshot();
    return {
        ok: true,
        query: text,
        tokens: baseTokens,
        expanded: expanded,
        hits: hits,
        corpus: corpus.length,
        source: snapshot ? 'snapshot' : 'draft',
        snapshotVersion: snapshot ? snapshot.version : 0,
        lexicalCount: lexical.length,
        semanticCount: semantic.length
    };
}

/* Подсветка совпадений для поискового полигона. Возвращает уже
   экранированный HTML: подставлять в разметку можно как есть. */
function hdAdmHighlight(text, tokens) {
    const escape = value => String(value || '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
    const source = escape(text);
    if (!tokens || !tokens.length) return source;
    const words = [];
    hdAdmExpand(tokens).forEach(token => {
        if (token && token.length >= 3 && words.indexOf(token) < 0) words.push(token);
    });
    if (!words.length) return source;
    words.sort((left, right) => right.length - left.length);
    const pattern = new RegExp('(' + words.map(word => word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|') + ')', 'gi');
    return source.replace(pattern, '<mark class="adm-mark">$1</mark>');
}

/* Настройки панели: RRF k, top-K, флаги правил, адрес отправителя. */
function hdAdmSaveSettings(patch) {
    const state = hdAdm.state;
    if (!state) return { ok: false, message: 'Данные не загружены' };
    const source = patch || {};
    if (source.rrfK !== undefined) {
        const k = Number(source.rrfK);
        if (!isFinite(k) || k < 1 || k > 200) return { ok: false, message: 'RRF k: нужно число от 1 до 200' };
    }
    if (source.topK !== undefined) {
        const top = Number(source.topK);
        if (!isFinite(top) || top < 1 || top > 20) return { ok: false, message: 'top-K: нужно число от 1 до 20' };
    }
    if (source.mailFrom !== undefined) {
        const address = String(source.mailFrom || '').trim();
        if (!address || address.indexOf('@') < 1 || address.endsWith('@')) {
            return { ok: false, message: 'Адрес отправителя: нужен вид name@domain.ru' };
        }
    }
    state.settings = Object.assign({}, state.settings, source);
    state.settings.rrfK = Number(state.settings.rrfK) || 60;
    state.settings.topK = Number(state.settings.topK) || 5;
    state.settings.fourEyes = !!state.settings.fourEyes;
    state.settings.notifyClinician = !!state.settings.notifyClinician;
    hdAdmLog({ action: 'settings', object: 'настройки', details: 'RRF ' + state.settings.rrfK + ' · top-' + state.settings.topK });
    hdAdmSave();
    return { ok: true, settings: state.settings };
}

/* Сборка промпта: сначала стабильный префикс (контракт, шаблон режима,
   карточки методик) — он кэшируется и не зависит от пациента. Потом
   изменчивая часть: профиль, карточка результата, фрагменты, вопрос. */
const HD_ADM_MODE_TEMPLATE = [
    'Ты — помощник в дневнике самонаблюдения. Ты не ставишь диагноз и не назначаешь лечение.',
    'Тебе даны: карточка методики (правила), фрагменты методических документов (источники), профиль пациента и результаты опросника.',
    'Правила:',
    '1. Числа, диапазоны, тренд и вердикт уже посчитаны. Не пересчитывай их и не меняй.',
    '2. Используй только фрагменты ниже. Если факта нет — скажи «в методике это не описано» и не добавляй от себя.',
    '3. Каждое утверждение о методике сопровождай ссылкой вида [kb#chunk_id#с3].',
    '4. Если данных недостаточно — верни insufficient_data и перечисли, чего не хватает.',
    '5. Формат ответа: JSON по схеме assess/v1. Без текста вне JSON.'
].join('\n');

function hdAdmBuildPrompt(query, hits, mode) {
    const state = hdAdm.state;
    const stable = [];
    stable.push('=== КОНТРАКТ ОТВЕТА ===');
    stable.push(HD_ADM_MODE_TEMPLATE);
    stable.push('');
    stable.push('=== ШАБЛОН РЕЖИМА: ' + (mode || 'assess') + '/v1 ===');
    stable.push([
        '{',
        '  "verdict_computed": "<из расчёта, не менять>",',
        '  "summary": "<1–2 предложения о том, что показывают данные>",',
        '  "why": "<объяснение своими словами со ссылками [kb#...]>",',
        '  "whatToDo": ["<шаг>", "..."],',
        '  "watchFor": ["<признак, при котором нужно к врачу>"],',
        '  "notCovered": ["<чего нет в методике>"],',
        '  "citations": [{"chunk_id": "...", "note": "..."}]',
        '}'
    ].join('\n'));
    stable.push('');
    stable.push('=== КАРТОЧКИ МЕТОДИК (из базы, версии зафиксированы) ===');
    const codes = {};
    hits.forEach(hit => {
        const survey = hit.survey;
        if (!survey || codes[survey.code]) return;
        const card = hdAdmCard(survey.code);
        if (!card) return;
        codes[survey.code] = true;
        stable.push('card ' + card.code + '@' + card.version + ' · шкала ' + card.scale + ' · ' + card.rangeLabel);
        card.ranges.forEach(range => {
            stable.push('  ' + range.label + ': ' + range.from + '–' + range.to + ' — ' + range.meaning);
        });
        if (card.redFlags.length) stable.push('  красные флаги: ' + card.redFlags.join('; '));
        stable.push('');
    });
    if (!Object.keys(codes).length) stable.push('(карточек нет: выдача пустая)');

    const volatile = [];
    volatile.push('=== ПРОФИЛЬ ПАЦИЕНТА (условные данные) ===');
    volatile.push('пол: не указан; возраст: 34; длительность наблюдения: 6 недель; препараты: нет данных');
    volatile.push('');
    volatile.push('=== КАРТОЧКА РЕЗУЛЬТАТА (посчитано кодом) ===');
    volatile.push('score=6/10 · rangeLabel=средний · trend=+2 за 14 дней · redFlags=нет');
    volatile.push('');
    volatile.push('=== ИСТОЧНИКИ ===');
    hits.forEach((hit, index) => {
        volatile.push('[' + (index + 1) + '] chunk_id=' + hit.chunk.id + ' · ' + (hit.doc.title || '') + ' · ' + hit.chunk.heading);
        volatile.push(hit.chunk.text.slice(0, 700));
        volatile.push('');
    });
    volatile.push('=== ВОПРОС ===');
    volatile.push(String(query || 'Оцени моё состояние').trim());

    const stableText = stable.join('\n');
    const volatileText = volatile.join('\n');
    return {
        stable: stableText,
        volatile: volatileText,
        stableTokens: hdAdmTokens(stableText),
        volatileTokens: hdAdmTokens(volatileText),
        prefixHash: 'p-' + hdAdmHash(stableText),
        cardsHash: 'c-' + hdAdmHash(Object.keys(codes).sort().join(',') + ':' + Object.keys(codes).map(code => (hdAdmCard(code) || {}).version).join(',')),
        cards: Object.keys(codes)
    };
}

/* Требует внимания: то, ради чего администратор открывает панель утром. */
function hdAdmAttention() {
    const state = hdAdm.state;
    const list = [];
    if (!state) return list;
    const counts = hdAdmCounts();

    state.documents.forEach(doc => {
        if (doc.status === 'uploaded') {
            const validation = hdAdmValidate(doc);
            list.push({
                kind: 'review',
                level: validation.level === 'error' ? 'error' : 'warn',
                title: 'Заявка ждёт решения: ' + doc.title,
                detail: doc.submittedBy.name + ' · ' + hdAdmSurveyTitle(doc.surveyId) + ' · ' + validation.summary,
                route: '#/review/' + doc.id,
                action: 'Открыть очередь'
            });
        }
        if (doc.status === 'failed') {
            list.push({
                kind: 'failed',
                level: 'error',
                title: 'Документ не разобрался: ' + doc.title,
                detail: (doc.warnings[0] || 'нет текстового слоя'),
                /* Заявку без текста всё равно надо закрыть решением: иначе врач
                   не узнает, что от него ждут файл с текстовым слоем. */
                route: '#/review/' + doc.id,
                action: 'Разобрать'
            });
        }
        const conflicts = doc.qa.filter(pair => pair.state === 'ambiguous').length;
        if (conflicts) {
            list.push({
                kind: 'conflict',
                level: 'error',
                title: 'Конфликт диапазонов: ' + doc.title,
                detail: conflicts + ' пар(ы) претендуют на одни значения',
                route: '#/doc/' + doc.id + '/qa',
                action: 'Разобрать'
            });
        }
    });

    if (counts.unpublished) {
        list.push({
            kind: 'publish',
            level: 'info',
            title: 'Индекс расходится с опубликованным снимком',
            detail: counts.unpublished + ' изменений не опубликовано',
            route: '#/index',
            action: 'Опубликовать'
        });
    }
    (state.killSwitches || []).forEach(item => {
        list.push({
            kind: 'killswitch',
            level: 'warn',
            title: 'Методика снята с выдачи: ' + item.code,
            detail: item.reason,
            route: '#/cards',
            action: 'Вернуть'
        });
    });
    return list;
}

/* ---------------------------------------------------------------- письма */

function hdAdmLetter(id) {
    const state = hdAdm.state;
    if (!state) return null;
    return state.letters.find(item => item.id === id) || null;
}

function hdAdmMarkLetterSent(id) {
    const letter = hdAdmLetter(id);
    if (!letter) return false;
    letter.status = 'opened';
    hdAdmSave();
    return true;
}

/* ------------------------------------------------------- экспорт снимка */

function hdAdmExportBundle() {
    const state = hdAdm.state;
    const snapshot = hdAdmCurrentSnapshot();
    /* Тексты чанков и пары «вопрос-ответ» уезжают в файл целиком: по одним
       счётчикам индекс не восстановить и базу не перенести. Архивные
       документы по-прежнему не выгружаются. */
    const docs = state.documents
        .filter(doc => doc.status !== 'archived')
        .map(doc => ({
            id: doc.id,
            title: doc.title,
            surveyId: doc.surveyId,
            rights: doc.rights,
            status: doc.status,
            sha256: doc.sha256,
            chunks: doc.chunks.map(chunk => ({
                id: chunk.id,
                ordinal: chunk.ordinal,
                heading: chunk.heading,
                text: chunk.text,
                rev: chunk.rev,
                active: chunk.active
            })),
            qa: doc.qa.map(pair => ({
                id: pair.id,
                chunkId: pair.chunkId,
                question: pair.question,
                answer: pair.answer,
                state: pair.state,
                covers: pair.covers ? { from: pair.covers.from, to: pair.covers.to } : null,
                stale: pair.stale
            })),
            /* Счётчики оставлены отдельными полями: по ним строится отчётность. */
            chunkCount: doc.chunks.length,
            qaCount: doc.qa.length
        }));
    return {
        format: 'healthdiary-kb',
        formatVersion: 1,
        exportedAt: new Date().toISOString(),
        snapshot: snapshot ? { version: snapshot.version, counts: snapshot.counts } : null,
        documents: docs,
        cards: state.cards.map(card => ({ code: card.code, version: card.version, paused: card.paused })),
        letters: state.letters.length
    };
}
