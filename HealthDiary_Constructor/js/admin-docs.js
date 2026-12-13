/* admin-docs.js — экраны «Документы» и «Документ».

   Что здесь есть:
   • список заявок с фильтрами по статусу и поиском;
   • карточка документа: метаданные, вердикт валидатора, история;
   • просмотр документа прямо в браузере (оригинал PDF/картинки из памяти
     вкладки либо канонический текст постранично);
   • правка канонического текста с перенарезкой;
   • карта чанков: правка, разделение, объединение;
   • пары «вопрос-ответ»: генерация черновиков, добавление, утверждение,
     отключение, удаление;
   • загрузка нового документа и смена прав.

   Данные — только через admin-store.js. Стор сам сохраняет состояние и пишет
   журнал, интерфейс после мутации перерисовывает текущий маршрут. */

const ADM_VIEW_SEGMENT = 1500;

const admDocState = {
    query: '',
    chunkQuery: '',
    qaFilter: 'all',
    viewerMode: 'text',
    pendingFile: null
};

function admDocsFilterOf(route) {
    return (route && route.query && route.query.status) || 'all';
}

/* =========================================================== список */

function admDocsScreen(route) {
    const state = hdAdm.state;
    const filter = admDocsFilterOf(route);
    const query = admDocState.query.trim().toLowerCase();

    let docs = state.documents.slice();
    if (filter !== 'all') docs = docs.filter(doc => doc.status === filter);
    if (query) {
        docs = docs.filter(doc => {
            const hay = [
                doc.title,
                doc.originalName,
                hdAdmSurveyTitle(doc.surveyId),
                doc.submittedBy && doc.submittedBy.name ? doc.submittedBy.name : ''
            ].join(' ').toLowerCase();
            return hay.indexOf(query) >= 0;
        });
    }
    docs.sort((a, b) => new Date(b.submittedAt || 0) - new Date(a.submittedAt || 0));

    const counts = hdAdmCounts();
    const filters = [
        { key: 'all', label: 'Все', count: counts.documents },
        { key: 'uploaded', label: 'На проверке', count: counts.pending },
        { key: 'indexed', label: 'В RAG', count: counts.indexed },
        { key: 'chunked', label: 'Нарезан', count: counts.chunked },
        { key: 'rejected', label: 'Возвращён', count: counts.rejected },
        { key: 'failed', label: 'Не разобрался', count: counts.failed },
        { key: 'archived', label: 'Архив', count: counts.archived }
    ];
    const filterBar = filters.map(item => {
        const active = item.key === filter;
        const href = item.key === 'all' ? '#/documents' : '#/documents?status=' + item.key;
        return '<a class="adm-seg-btn' + (active ? ' is-active' : '') + '" href="' + href + '"' +
            (active ? ' aria-current="true"' : '') + '>' + admEsc(item.label) +
            '<span class="adm-seg-count">' + item.count + '</span></a>';
    }).join('');

    const rows = docs.map(doc => {
        const active = doc.chunks.filter(chunk => chunk.active).length;
        const approved = doc.qa.filter(pair => pair.state === 'approved').length;
        const validation = hdAdmValidate(doc);
        const mark = validation.errors
            ? '<span class="adm-dot is-err" title="' + admEsc(validation.summary) + '"></span>'
            : (validation.warns
                ? '<span class="adm-dot is-warn" title="' + admEsc(validation.summary) + '"></span>'
                : '');
        return '<tr' + (doc.status === 'archived' ? ' class="is-muted"' : '') + '>' +
            '<td class="adm-cell-main">' +
            '<a class="adm-doc-link" href="#/doc/' + admEsc(doc.id) + '/view">' + admEsc(doc.title) + '</a>' +
            '<span class="adm-small adm-muted">' + admEsc(doc.originalName) + ' · ' +
            admEsc(hdAdmSurveyTitle(doc.surveyId)) + '</span>' +
            '</td>' +
            '<td>' + admStatusChip(doc.status) + '</td>' +
            '<td>' + admRightsChip(doc.rights) + '</td>' +
            '<td class="adm-cell-num">' + active + '</td>' +
            '<td class="adm-cell-num">' + approved + '/' + doc.qa.length + '</td>' +
            '<td class="adm-cell-num">' + admFmtBytes(doc.sizeBytes) + '</td>' +
            '<td class="adm-small">' + admEsc(admFmtDate(doc.submittedAt)) + mark + '</td>' +
            '<td class="adm-cell-actions">' +
            '<a class="adm-icon-btn" href="#/doc/' + admEsc(doc.id) + '/view" title="Открыть" ' +
            'aria-label="Открыть документ">' + admIcon('eye', 15) + '</a>' +
            (doc.status === 'archived'
                ? '<button type="button" class="adm-icon-btn" data-act="doc-restore" data-id="' + admEsc(doc.id) +
                '" title="Вернуть из архива" aria-label="Вернуть из архива">' + admIcon('refresh', 15) + '</button>'
                : '<button type="button" class="adm-icon-btn" data-act="doc-archive-open" data-id="' + admEsc(doc.id) +
                '" title="В архив" aria-label="Убрать в архив">' + admIcon('pause', 15) + '</button>') +
            '</td>' +
            '</tr>';
    }).join('');

    const table = docs.length
        ? '<div class="adm-table-wrap"><table class="adm-table adm-table--wide">' +
        '<thead><tr><th>Документ</th><th>Статус</th><th>Права</th><th class="adm-cell-num">Чанки</th>' +
        '<th class="adm-cell-num">Q&amp;A</th><th class="adm-cell-num">Размер</th><th>Загружен</th><th></th>' +
        '</tr></thead><tbody>' + rows + '</tbody></table></div>'
        : (state.documents.length
            ? '<div class="adm-empty"><p class="adm-strong">Ничего не найдено</p><p class="adm-muted">' +
            (query
                ? 'По запросу «' + admEsc(admDocState.query) + '» документов нет. Очистите поиск или смените фильтр.'
                : 'В этом статусе документов нет. Сбросьте фильтр, чтобы увидеть все заявки.') +
            '</p><button type="button" class="adm-btn adm-btn--sm" data-act="docs-filter-reset">Показать все</button></div>'
            : '<div class="adm-empty"><p class="adm-strong">Документов пока нет</p>' +
            '<p class="adm-muted">Нажмите «Добавить документ» вверху списка — заявка попадёт в очередь ' +
            'проверки. Пока база пуста, поиску нечего отдавать, а снимок индекса публиковать рано.</p></div>');

    return '<div class="adm-stack">' +
        '<div class="adm-toolbar">' +
        '<label class="adm-search adm-search--grow">' + admIcon('search', 15) +
        '<input class="adm-input" type="search" id="admDocsSearch" placeholder="Название, файл, опрос, автор" value="' +
        admEsc(admDocState.query) + '" oninput="admDocsSearch(this.value)" aria-label="Поиск по документам">' +
        '</label>' +
        '<div class="adm-segment adm-segment--wrap">' + filterBar + '</div>' +
        '<button type="button" class="adm-btn adm-btn--primary" data-act="doc-upload-open">' +
        admIcon('plus') + '<span>Добавить документ</span></button>' +
        '</div>' +
        '<p class="adm-small adm-muted">Показано ' + docs.length + ' из ' + state.documents.length +
        '. В поиске участвует только документ со статусом «В RAG» и подтверждёнными правами, ' +
        'и только после публикации снимка индекса. ' +
        'Архив не удаляет файл: он остаётся в истории и в опубликованных снимках.</p>' +
        table +
        '</div>';
}

function admDocsSearch(value) {
    admDocState.query = String(value || '');
    admRefresh();
    const again = document.getElementById('admDocsSearch');
    if (again) again.focus();
}

/* ========================================================= карточка */

function admDocVerdictBanner(doc) {
    const validation = hdAdmValidate(doc);
    const tone = validation.errors ? 'err' : (validation.warns ? 'warn' : 'ok');
    const title = validation.errors
        ? 'Публикация заблокирована: ' + validation.errors + ' ' +
        admPlural(validation.errors, 'ошибка', 'ошибки', 'ошибок')
        : (validation.warns
            ? 'Публиковать можно, но есть ' + validation.warns + ' ' +
            admPlural(validation.warns, 'замечание', 'замечания', 'замечаний')
            : 'Проверка пройдена');
    return '<div class="adm-banner adm-banner--' + tone + '">' +
        '<strong>' + admEsc(title) + '</strong>' +
        '<span>' + admEsc(validation.summary) + '</span>' +
        '<a class="adm-btn adm-btn--sm" href="#/review/' + admEsc(doc.id) + '">Открыть проверку</a>' +
        '</div>';
}

function admDocMeta(doc) {
    const items = [
        ['Опрос', hdAdmSurveyTitle(doc.surveyId)],
        ['Файл', doc.originalName],
        ['Тип', doc.originalKind + ' · ' + doc.mimeType],
        ['Размер', admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
        admPlural(doc.pageCount, 'страница', 'страницы', 'страниц')],
        ['sha256', String(doc.sha256 || '').slice(0, 16) + '…'],
        ['Заявка', (doc.submittedBy ? doc.submittedBy.name + ' · ' + doc.submittedBy.email : '—')],
        ['Дата', admFmtDate(doc.submittedAt)],
        ['Ревьюер', doc.reviewedBy ? doc.reviewedBy + ' · ' + admFmtDate(doc.reviewedAt) : 'ещё не смотрел']
    ];
    return '<dl class="adm-meta-grid">' + items.map(item =>
        '<div class="adm-meta-item"><dt>' + admEsc(item[0]) + '</dt><dd>' +
        (item[0] === 'sha256'
            ? '<span class="adm-mono">' + admEsc(item[1]) + '</span>'
            : admEsc(item[1])) +
        '</dd></div>').join('') + '</dl>';
}

/* Разбивка на «страницы» — только для чтения: страница = группа абзацев
   примерно по 1500 символов, границы по пустым строкам. */
function admDocPages(text) {
    const paragraphs = String(text || '').replace(/\r\n/g, '\n').split(/\n{2,}/);
    const pages = [];
    let current = '';
    paragraphs.forEach(paragraph => {
        if (!paragraph.trim()) return;
        if (current && (current.length + paragraph.length) > ADM_VIEW_SEGMENT) {
            pages.push(current.trim());
            current = '';
        }
        current += (current ? '\n\n' : '') + paragraph;
    });
    if (current.trim()) pages.push(current.trim());
    return pages.length ? pages : [''];
}

function admDocTextPages(doc) {
    const pages = admDocPages(doc.text);
    return '<div class="adm-paper">' + pages.map((page, index) =>
        '<article class="adm-viewer-page">' +
        page.split(/\n{2,}/).map(block => '<p>' + admEsc(block).replace(/\n/g, '<br>') + '</p>').join('') +
        '<span class="adm-page-meta">Стр. ' + (index + 1) + ' из ' + pages.length + '</span>' +
        '</article>').join('') + '</div>';
}

function admDocViewer(doc) {
    const cached = admFileCache.get(doc.id);
    const kind = String(doc.originalKind || 'text');
    const binary = !!(cached && (kind === 'pdf' || kind === 'image'));
    const showOriginal = binary && admDocState.viewerMode === 'original';

    let body;
    if (showOriginal && kind === 'pdf') {
        body = '<div class="adm-embed-wrap"><embed class="adm-embed" type="application/pdf" src="' +
            admEsc(cached.url) + '"></div>';
    } else if (showOriginal) {
        body = '<div class="adm-viewer-page"><img class="adm-viewer-img" src="' + admEsc(cached.url) +
            '" alt="' + admEsc(doc.title) + '"></div>';
    } else {
        body = admDocTextPages(doc);
    }

    const note = showOriginal
        ? 'Оригинал открыт из памяти вкладки: браузер не отправляет файл на сервер.'
        : (kind === 'text'
            ? 'Для текстовых источников оригинал и есть этот текст: показываем его как есть.'
            : (cached
                ? 'Показан извлечённый текст. Оригинал файла доступен, пока вкладка не перезагружена.'
                : 'Оригинал после перезагрузки недоступен: локальный режим не хранит файл в localStorage. ' +
                'Показан извлечённый текст — он и уходит в чанки.'));

    return '<div class="adm-viewer">' +
        '<div class="adm-viewer-bar">' +
        '<span class="adm-chip is-muted">' + (showOriginal ? 'Оригинал' : 'Извлечённый текст') + '</span>' +
        '<span class="adm-small adm-muted">' + admEsc(doc.originalName) + ' · ' +
        admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
        admPlural(doc.pageCount, 'страница', 'страницы', 'страниц') + '</span>' +
        '<span class="adm-spacer"></span>' +
        (binary
            ? '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-view-toggle" data-id="' + admEsc(doc.id) +
            '">' + admIcon(showOriginal ? 'file' : 'eye', 14) + '<span>' +
            (showOriginal ? 'Показать текст' : 'Показать оригинал') + '</span></button>' +
            '<a class="adm-btn adm-btn--sm adm-btn--ghost" target="_blank" rel="noopener" href="' +
            admEsc(cached.url) + '">В новой вкладке</a>'
            : '') +
        (cached
            ? '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-file-download" ' +
            'data-id="' + admEsc(doc.id) + '">' + admIcon('download', 14) + '<span>Скачать оригинал</span></button>'
            : '') +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-text-download" data-id="' + admEsc(doc.id) +
        '">' + admIcon('download', 14) + '<span>Скачать текст</span></button>' +
        '</div>' +
        '<p class="adm-viewer-note">' + admIcon('file', 14) + '<span>' + admEsc(note) + '</span></p>' +
        body +
        '</div>';
}

function admDocTextPanel(doc) {
    const active = doc.chunks.filter(chunk => chunk.active).length;
    return '<section class="adm-card adm-card--pad">' +
        '<div class="adm-card-head">' +
        '<div><h3 class="adm-h3">Канонический текст</h3>' +
        '<p class="adm-small adm-muted">В чанки уходит именно этот текст. sha256 исходного файла не меняется: ' +
        'расхождение с оригиналом остаётся видимым в истории.</p></div>' +
        '<span class="adm-chip is-muted">' + active + ' ' +
        admPlural(active, 'активный чанк', 'активных чанка', 'активных чанков') + '</span>' +
        '</div>' +
        '<textarea class="adm-textarea adm-textarea--doc" id="admDocTextArea" spellcheck="true" ' +
        'aria-label="Канонический текст документа">' + admEsc(doc.text) + '</textarea>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="button" class="adm-btn adm-btn--primary" data-act="doc-text-save" data-id="' + admEsc(doc.id) +
        '">' + admIcon('check', 15) + '<span>Сохранить и перенарезать</span></button>' +
        '<button type="button" class="adm-btn" data-act="doc-text-reset" data-id="' + admEsc(doc.id) + '">' +
        'Вернуть как было</button>' +
        '<span class="adm-spacer"></span>' +
        '<span class="adm-small adm-muted">' + admNum(String(doc.text || '').length) + ' символов · ' +
        doc.chunks.length + ' ' + admPlural(doc.chunks.length, 'чанк', 'чанка', 'чанков') + '</span>' +
        '</div>' +
        '</section>';
}

function admDocChunksPanel(doc) {
    const query = admDocState.chunkQuery.trim().toLowerCase();
    const chunks = query
        ? doc.chunks.filter(chunk => (chunk.heading + ' ' + chunk.text).toLowerCase().indexOf(query) >= 0)
        : doc.chunks;

    const rows = chunks.map(chunk => {
        const pairs = doc.qa.filter(pair => pair.chunkId === chunk.id).length;
        return '<section class="adm-chunk' + (chunk.rev > 1 ? ' is-edited' : '') +
            (chunk.active ? '' : ' is-inactive') + '">' +
            '<header class="adm-chunk-head">' +
            '<span class="adm-chunk-ord">#' + chunk.ordinal + '</span>' +
            '<span class="adm-chunk-title">' + admEsc(chunk.heading) + '</span>' +
            (chunk.rev > 1 ? admChip('правка ' + chunk.rev, 'info') : '') +
            (chunk.active ? '' : admChip('выключен', 'muted')) +
            '<span class="adm-spacer"></span>' +
            '<span class="adm-small adm-muted">' + admNum(chunk.tokens) + ' ток. · ' + pairs + ' ' +
            admPlural(pairs, 'пара', 'пары', 'пар') + '</span>' +
            '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-chunk-edit-open" ' +
            'data-id="' + admEsc(doc.id) + '" data-chunk="' + admEsc(chunk.id) + '">' + admIcon('edit', 14) +
            '<span>Править</span></button>' +
            '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-chunk-split-open" ' +
            'data-id="' + admEsc(doc.id) + '" data-chunk="' + admEsc(chunk.id) + '">' + admIcon('split', 14) +
            '<span>Разделить</span></button>' +
            '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-chunk-merge" ' +
            'data-id="' + admEsc(doc.id) + '" data-chunk="' + admEsc(chunk.id) + '">' + admIcon('merge', 14) +
            '<span>Слить</span></button>' +
            '</header>' +
            '<div class="adm-chunk-text">' + admEsc(chunk.text) + '</div>' +
            '<footer class="adm-chunk-foot">' +
            '<span class="adm-small adm-muted">id: <span class="adm-mono">' + admEsc(chunk.id) + '</span></span>' +
            '<button type="button" class="adm-btn adm-btn--xs adm-btn--ghost" data-act="doc-copy-chunk" ' +
            'data-id="' + admEsc(doc.id) + '" data-chunk="' + admEsc(chunk.id) + '">Копировать текст</button>' +
            '</footer>' +
            '</section>';
    }).join('');

    return '<div class="adm-stack">' +
        '<div class="adm-toolbar">' +
        '<label class="adm-search adm-search--grow">' + admIcon('search', 15) +
        '<input type="search" id="admChunkSearch" placeholder="Найти раздел по тексту" value="' +
        admEsc(admDocState.chunkQuery) + '" oninput="admDocChunkFilter(this.value)" ' +
        'aria-label="Поиск по чанкам">' +
        '</label>' +
        '<span class="adm-small adm-muted">' + chunks.length + ' из ' + doc.chunks.length + '</span>' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-text-open" data-id="' + admEsc(doc.id) + '">' +
        admIcon('file', 14) + '<span>Править весь текст</span></button>' +
        '</div>' +
        '<p class="adm-small adm-muted">Нарезка идёт по заголовкам «## Раздел». Правка чанка поднимает ревизию ' +
        'и помечает связанные пары устаревшими: их нужно перечитать и утвердить заново.</p>' +
        (chunks.length
            ? '<div class="adm-chunk-list">' + rows + '</div>'
            : '<div class="adm-empty"><p class="adm-strong">' +
            (doc.chunks.length ? 'Ничего не найдено' : 'Чанков ещё нет') + '</p><p class="adm-muted">' +
            (doc.chunks.length
                ? 'Измените запрос или очистите поиск.'
                : 'Чанки собираются при подключении документа к RAG. До этого проверять нечего.') +
            '</p></div>') +
        '</div>';
}

function admDocChunkFilter(value) {
    admDocState.chunkQuery = String(value || '');
    admRefresh();
    const again = document.getElementById('admChunkSearch');
    if (again) again.focus();
}

function admDocQaPanel(doc) {
    const filter = admDocState.qaFilter;
    const all = doc.qa || [];
    const hasProblem = pair => pair.state === 'ambiguous' || pair.stale || pair.state === 'disabled';
    const filtered = all.filter(pair => {
        if (filter === 'draft') return pair.state === 'draft';
        if (filter === 'approved') return pair.state === 'approved';
        if (filter === 'problem') return hasProblem(pair);
        return true;
    });
    const counts = {
        all: all.length,
        draft: all.filter(pair => pair.state === 'draft').length,
        approved: all.filter(pair => pair.state === 'approved').length,
        problem: all.filter(hasProblem).length
    };
    const segment = [
        ['all', 'Все'],
        ['draft', 'Черновики'],
        ['approved', 'Утверждены'],
        ['problem', 'Проблемные']
    ].map(item => '<a class="adm-seg-btn' + (filter === item[0] ? ' is-active' : '') + '" href="#" ' +
        'data-act="doc-qa-filter" data-filter="' + item[0] + '"' +
        (filter === item[0] ? ' aria-current="true"' : '') + '>' + item[1] +
        '<span class="adm-seg-count">' + counts[item[0]] + '</span></a>').join('');

    const rows = filtered.map(pair => {
        const typeLabel = HD_ADM_QA_TYPES[pair.answerType] || pair.answerType || 'без типа';
        const covers = pair.covers
            ? 'диапазон ' + pair.covers.from + '–' + pair.covers.to
            : 'без привязки к диапазону';
        const conflict = pair.conflictWith && pair.conflictWith.length;
        return '<article class="adm-qa' + (conflict ? ' is-conflict' : '') +
            (pair.stale ? ' is-stale' : '') + '">' +
            '<header class="adm-qa-head">' +
            admQaStateChip(pair.state) +
            '<span class="adm-chip is-outline">' + admEsc(typeLabel) + '</span>' +
            '<span class="adm-spacer"></span>' +
            '<span class="adm-small adm-muted">' + admEsc(covers) + '</span>' +
            '</header>' +
            '<p class="adm-qa-q">' + admEsc(pair.question) + '</p>' +
            '<p class="adm-qa-a">' + admEsc(pair.answer) + '</p>' +
            (conflict
                ? '<p class="adm-small adm-err">Конфликт диапазонов с парами ' + admEsc(pair.conflictWith.join(', ')) +
                ': в поиск не отдаётся ни одна из них — это хуже, чем «не покрыто».</p>'
                : '') +
            (pair.stale
                ? '<p class="adm-small adm-warn">Пара устарела: ' +
                admEsc(pair.staleReason || 'источник менялся после утверждения') +
                '. Перечитайте источник и утвердите пару заново — утверждение снимает эту метку.</p>'
                : '') +
            (pair.state === 'disabled' && pair.disabledReason
                ? '<p class="adm-small adm-muted">Отключена: ' + admEsc(pair.disabledReason) + '</p>'
                : '') +
            '<footer class="adm-qa-foot">' +
            '<span class="adm-small adm-muted">источник: <span class="adm-mono">' + admEsc(pair.chunkId) +
            '</span>' + (pair.reviewedBy ? ' · утвердил ' + admEsc(pair.reviewedBy) : '') + '</span>' +
            '<span class="adm-spacer"></span>' +
            (pair.state === 'approved'
                ? '<button type="button" class="adm-btn adm-btn--xs" data-act="doc-qa-state" data-id="' +
                admEsc(doc.id) + '" data-qa="' + admEsc(pair.id) + '" data-state="draft">Снять утверждение</button>'
                : '<button type="button" class="adm-btn adm-btn--xs adm-btn--primary" data-act="doc-qa-state" ' +
                'data-id="' + admEsc(doc.id) + '" data-qa="' + admEsc(pair.id) +
                '" data-state="approved">' + (pair.stale ? 'Утвердить заново' : 'Утвердить') + '</button>') +
            '<button type="button" class="adm-btn adm-btn--xs adm-btn--ghost" data-act="doc-qa-disable" ' +
            'data-id="' + admEsc(doc.id) + '" data-qa="' + admEsc(pair.id) + '">Отключить</button>' +
            '<button type="button" class="adm-btn adm-btn--xs adm-btn--danger" data-act="doc-qa-remove" ' +
            'data-id="' + admEsc(doc.id) + '" data-qa="' + admEsc(pair.id) + '">Удалить</button>' +
            '</footer>' +
            '</article>';
    }).join('');

    return '<div class="adm-stack">' +
        '<div class="adm-toolbar">' +
        '<div class="adm-segment">' + segment + '</div>' +
        '<span class="adm-spacer"></span>' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-qa-generate" data-id="' + admEsc(doc.id) + '">' +
        admIcon('refresh', 14) + '<span>Черновики из чанков</span></button>' +
        '<button type="button" class="adm-btn adm-btn--sm adm-btn--primary" data-act="doc-qa-add-open" data-id="' +
        admEsc(doc.id) + '">' + admIcon('plus', 14) + '<span>Добавить пару</span></button>' +
        '</div>' +
        '<div class="adm-banner adm-banner--info">' +
        '<strong>Зачем это нужно</strong>' +
        '<span>Пара — производное представление чанка, а не отдельное знание. В поиск она попадает только после ' +
        'утверждения человеком и всегда несёт <code class="adm-code">chunk_id</code> и диапазон значений. ' +
        'Пересечение диапазонов делает обе пары <em>ambiguous</em>: такие пары из выдачи исключаются.</span>' +
        '</div>' +
        (filtered.length
            ? '<div class="adm-qa-list">' + rows + '</div>'
            : '<div class="adm-empty"><p class="adm-strong">Пар нет</p><p class="adm-muted">' +
            (all.length ? 'В этом фильтре пусто.' : 'Сгенерируйте черновики из чанков или добавьте пару вручную.') +
            '</p></div>') +
        '</div>';
}

function admDocHistoryPanel(doc) {
    const own = (doc.history || []).map(entry => '<div class="adm-tl-item">' +
        '<span class="adm-tl-time">' + admEsc(admFmtDateFull(entry.at)) + '</span>' +
        '<span class="adm-tl-body">' +
        '<span class="adm-strong">' + admEsc(HD_ADM_AUDIT_LABELS[entry.action] || entry.action) + '</span>' +
        '<span class="adm-small adm-muted">' + admEsc(entry.by || 'система') + ' · ' +
        admEsc(entry.note || '') + '</span></span></div>').join('');

    const related = hdAdm.state.audit.filter(entry => entry.object === doc.id).slice(0, 12).map(entry =>
        '<div class="adm-tl-item">' +
        '<span class="adm-tl-time">' + admEsc(admRel(entry.at)) + '</span>' +
        '<span class="adm-tl-body">' +
        '<span class="adm-strong">' + admEsc(HD_ADM_AUDIT_LABELS[entry.action] || entry.action) + '</span>' +
        '<span class="adm-small adm-muted">' + admEsc(entry.actor) + ' · ' +
        admEsc(entry.details || '') + '</span></span></div>').join('');

    return '<div class="adm-grid--2">' +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">История документа</h3></div>' +
        '<div class="adm-card-body"><div class="adm-timeline">' +
        (own || '<p class="adm-muted">Записей нет.</p>') + '</div></div></section>' +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Журнал действий</h3>' +
        '<a class="adm-small adm-link" href="#/audit">Полный журнал</a></div>' +
        '<div class="adm-card-body"><div class="adm-timeline">' +
        (related || '<p class="adm-muted">Действий администратора ещё не было.</p>') + '</div></div></section>' +
        '</div>';
}

function admDocScreen(route) {
    const doc = hdAdmDocument(route.id);
    if (!doc) {
        return '<div class="adm-empty"><p class="adm-strong">Документ не найден</p>' +
            '<p class="adm-muted">Ссылка устарела: документ удалён или данные панели сброшены.</p>' +
            '<a class="adm-btn" href="#/documents">К списку документов</a></div>';
    }
    const tab = route.tab || 'view';
    const tabs = [
        ['view', 'Просмотр', ''],
        ['text', 'Текст', ''],
        ['chunks', 'Нарезка', String(doc.chunks.length)],
        ['qa', 'Пары Q&A', String(doc.qa.length)],
        ['history', 'История', '']
    ];
    const tabBar = tabs.map(item => {
        const active = item[0] === tab;
        return '<a class="adm-tab' + (active ? ' is-active' : '') + '" href="#/doc/' + admEsc(doc.id) + '/' +
            item[0] + '"' + (active ? ' aria-current="true"' : '') + '>' + admEsc(item[1]) +
            (item[2] ? '<span class="adm-tab-count">' + item[2] + '</span>' : '') + '</a>';
    }).join('');

    let panel;
    if (tab === 'text') panel = admDocTextPanel(doc);
    else if (tab === 'chunks') panel = admDocChunksPanel(doc);
    else if (tab === 'qa') panel = admDocQaPanel(doc);
    else if (tab === 'history') panel = admDocHistoryPanel(doc);
    else panel = admDocViewer(doc);

    const rightsLabel = (HD_ADM_RIGHTS[doc.rights] || {}).label || doc.rights;
    const rightsShort = { permitted: 'подтверждены', restricted: 'только внутреннее чтение', unknown: 'не подтверждены' };
    const rightsButton = 'Права: ' + (rightsShort[doc.rights] || rightsLabel);
    const reviewNote = doc.review && doc.review.comment
        ? '<div class="adm-banner adm-banner--' + (doc.status === 'rejected' ? 'err' : 'ok') + '">' +
        '<strong>' + (doc.status === 'rejected' ? 'Возвращено врачу' : 'Решение администратора') + '</strong>' +
        '<span>' + admEsc(doc.review.comment) + '</span></div>'
        : '';
    const warnings = (doc.warnings || []).length
        ? '<div class="adm-banner adm-banner--warn"><strong>Предупреждения разбора</strong><span>' +
        admEsc(doc.warnings.join(' · ')) + '</span></div>'
        : '';
    const notes = doc.notes
        ? '<p class="adm-small adm-muted">Заметка к заявке: ' + admEsc(doc.notes) + '</p>'
        : '';

    return '<div class="adm-stack">' +
        '<div class="adm-row adm-row--wrap">' +
        '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/documents">' + admIcon('arrow', 14) +
        '<span>Документы</span></a>' +
        '<span class="adm-spacer"></span>' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-rights-open" data-id="' + admEsc(doc.id) + '">' +
        admIcon('shield', 14) + '<span>' + admEsc(rightsButton) + '</span></button>' +
        (doc.status === 'archived'
            ? '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-restore" data-id="' + admEsc(doc.id) +
            '">' + admIcon('refresh', 14) + '<span>Вернуть из архива</span></button>'
            : '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-archive-open" ' +
            'data-id="' + admEsc(doc.id) + '">' + admIcon('pause', 14) + '<span>В архив</span></button>') +
        '</div>' +
        '<section class="adm-card adm-card--pad">' +
        '<div class="adm-row adm-row--wrap">' +
        '<h2 class="adm-h2 adm-grow">' + admEsc(doc.title) + '</h2>' +
        admStatusChip(doc.status) + admRightsChip(doc.rights) +
        '</div>' +
        admDocMeta(doc) +
        notes +
        '</section>' +
        admDocVerdictBanner(doc) +
        reviewNote +
        warnings +
        '<nav class="adm-tabs" aria-label="Разделы документа">' + tabBar + '</nav>' +
        panel +
        '</div>';
}

/* ======================================================== загрузка */

function admDocKindOf(name) {
    const extension = String(name || '').split('.').pop().toLowerCase();
    if (extension === 'pdf') return 'pdf';
    if (extension === 'docx' || extension === 'odt' || extension === 'rtf') return 'docx';
    if (['png', 'jpg', 'jpeg', 'webp', 'gif'].indexOf(extension) >= 0) return 'image';
    return 'text';
}

function admDocUploadOpen() {
    admDocState.pendingFile = null;
    const surveys = hdAdm.state.surveys.map(survey =>
        '<option value="' + admEsc(survey.id) + '">' + admEsc(survey.title) + '</option>').join('');
    const rights = Object.keys(HD_ADM_RIGHTS).map(code =>
        '<option value="' + admEsc(code) + '"' + (code === 'unknown' ? ' selected' : '') + '>' +
        admEsc(HD_ADM_RIGHTS[code].label) + '</option>').join('');

    admModal.open({
        title: 'Добавить документ в базу знаний',
        sub: 'Документ попадёт в очередь проверки, а не сразу в RAG',
        submitLabel: 'Добавить в очередь',
        wide: true,
        body: '<div class="adm-fields">' +
            '<div class="adm-field"><label class="adm-label" for="admUpFile">Файл</label>' +
            '<input class="adm-input" type="file" id="admUpFile" accept=".pdf,.docx,.txt,.md,.rtf,.odt" ' +
            'onchange="admDocUploadFile(this)">' +
            '<p class="adm-hint" id="admUpFileHint">TXT и MD прочитаются сразу. Из PDF, DOCX и картинок ' +
            'браузер текст не извлекает: файл сохранится для просмотра, а текст нужно вставить вручную.</p></div>' +
            '<div class="adm-field"><label class="adm-label" for="admUpTitle">Название</label>' +
            '<input class="adm-input" type="text" id="admUpTitle" name="title" maxlength="140" required ' +
            'placeholder="Название методики и редакция"></div>' +
            '<div class="adm-grid--2 adm-grid--compact">' +
            '<div class="adm-field"><label class="adm-label" for="admUpSurvey">Опрос</label>' +
            '<select class="adm-select" id="admUpSurvey" name="surveyId" required>' + surveys + '</select></div>' +
            '<div class="adm-field"><label class="adm-label" for="admUpRights">Права на источник</label>' +
            '<select class="adm-select" id="admUpRights" name="rights">' + rights + '</select>' +
            '<p class="adm-hint">Без подтверждённых прав документ хранится, но не попадает в ответы пациентам.</p>' +
            '</div></div>' +
            '<div class="adm-field"><label class="adm-label" for="admUpText">Текстовый слой</label>' +
            '<textarea class="adm-textarea" id="admUpText" name="text" rows="9" ' +
            'placeholder="Вставьте текст. Заголовки разделов — строкой «## Название»."></textarea>' +
            '<p class="adm-hint">Без текста заявка получит статус «Не разобрался»: публиковать её нельзя.</p></div>' +
            '<div class="adm-field"><label class="adm-label" for="admUpNote">Комментарий администратора</label>' +
            '<input class="adm-input" type="text" id="admUpNote" name="note" maxlength="200" ' +
            'placeholder="Необязательно: откуда документ, что проверить"></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div>' +
            '</div>',
        onSubmit: function (data) {
            const file = admDocState.pendingFile;
            const text = String(data.get('text') || '');
            const title = String(data.get('title') || '').trim()
                || (file ? file.name.replace(/\.[^.]+$/, '') : '');
            const result = hdAdmAddDocument({
                title: title,
                surveyId: data.get('surveyId'),
                rights: data.get('rights') || 'unknown',
                text: text,
                note: String(data.get('note') || ''),
                originalName: file ? file.name : 'document.txt',
                originalKind: file ? admDocKindOf(file.name) : 'text',
                mimeType: file ? (file.type || 'text/plain') : 'text/plain',
                sizeBytes: file ? file.size : Math.round(text.length * 1.6),
                pageCount: Math.max(1, Math.round(text.length / 1600))
            });
            if (!result.ok) return { ok: false, message: result.message };
            if (file) admFileCache.put(result.doc.id, file);
            admDocState.pendingFile = null;
            admGo('#/review/' + result.doc.id);
            return 'Заявка создана: документ ждёт проверки';
        }
    });
}

function admDocUploadFile(input) {
    const file = input.files && input.files[0];
    admDocState.pendingFile = file || null;
    const hint = document.getElementById('admUpFileHint');
    const titleField = document.getElementById('admUpTitle');
    const area = document.getElementById('admUpText');
    if (!file) {
        if (hint) hint.textContent = 'Файл не выбран: можно создать документ только из вставленного текста.';
        return;
    }
    if (titleField && !titleField.value) titleField.value = file.name.replace(/\.[^.]+$/, '');
    const kind = admDocKindOf(file.name);
    if (kind === 'image') {
        if (hint) hint.textContent = 'Картинка сохранена для просмотра, но текста в ней нет: вставьте текст вручную.';
        return;
    }
    if (kind !== 'text') {
        if (hint) {
            hint.textContent = 'Браузер не извлекает текст из ' + file.name.split('.').pop().toUpperCase() +
                '. Файл сохранится для просмотра, текст вставьте вручную.';
        }
        return;
    }
    if (hint) hint.textContent = 'Читаем файл…';
    file.text().then(text => {
        if (area && !area.value) area.value = text;
        if (hint) hint.textContent = 'Прочитано ' + admNum(text.length) + ' символов. Проверьте перед сохранением.';
    }).catch(error => {
        if (hint) hint.textContent = 'Не удалось прочитать файл: ' + error.message + '. Вставьте текст вручную.';
    });
}

/* ================================================= права и архив */

function admDocRightsOpen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const options = Object.keys(HD_ADM_RIGHTS).map(code =>
        '<option value="' + admEsc(code) + '"' + (code === doc.rights ? ' selected' : '') + '>' +
        admEsc(HD_ADM_RIGHTS[code].label) + ' — ' +
        (HD_ADM_RIGHTS[code].indexable ? 'можно в ответы пациентам' : 'только внутреннее чтение') +
        '</option>').join('');
    admModal.open({
        title: 'Права на источник',
        sub: doc.title,
        submitLabel: 'Сохранить права',
        body: '<div class="adm-fields">' +
            '<div><label class="adm-label" for="admRightsSelect">Статус прав</label>' +
            '<select class="adm-select" id="admRightsSelect" name="rights">' + options + '</select>' +
            '<p class="adm-hint">Права проверяет фильтр поиска, а не промпт: модель не решает, можно ли ' +
            'показывать фрагмент пациенту.</p></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const result = hdAdmSetRights(docId, data.get('rights'));
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Права обновлены';
        }
    });
}

function admDocArchiveOpen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    admModal.open({
        title: 'Убрать документ из поиска?',
        sub: doc.title,
        submitLabel: 'В архив',
        submitKind: 'danger',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Документ перестанет участвовать в поиске, но останется в истории и в уже ' +
            'опубликованных снимках. Безвозвратного удаления нет: этого требует аудит. ' +
            'Вернуть из архива можно в любой момент: документ получит тот же статус, что был до архивации, — ' +
            'подключённый к RAG снова попадёт в поиск.</p>' +
            '<div><label class="adm-label" for="admArchReason">Причина</label>' +
            '<input class="adm-input" type="text" id="admArchReason" name="reason" maxlength="160" ' +
            'placeholder="Причина архивации"></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const reason = String(data.get('reason') || '').trim();
            const result = hdAdmArchive(docId);
            if (!result.ok) return { ok: false, message: result.message };
            if (reason) {
                doc.notes = (doc.notes ? doc.notes + ' · ' : '') + 'Архив: ' + reason;
                hdAdmSave();
            }
            admRefresh();
            return 'Документ в архиве';
        }
    });
}

function admDocRestore(docId) {
    const result = hdAdmRestore(docId);
    if (!result.ok) { admToast(result.message, { kind: 'err' }); return; }
    const doc = hdAdmDocument(docId);
    const meta = doc ? HD_ADM_STATUS[doc.status] : null;
    admToast('Документ возвращён из архива: ' + (meta ? meta.label : 'прежний статус'), { kind: 'ok' });
    admRefresh();
}

/* ==================================================== правка текста */

function admDocTextSave(docId) {
    const doc = hdAdmDocument(docId);
    const area = document.getElementById('admDocTextArea');
    if (!doc || !area) return;
    const next = area.value;
    if (next === doc.text) {
        admToast('Текст не изменился', { kind: 'info' });
        return;
    }
    admModal.open({
        title: 'Сохранить правку текста?',
        sub: 'Ревизии чанков вырастут, связанные пары станут устаревшими',
        submitLabel: 'Сохранить и перенарезать',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Было ' + admNum(doc.text.length) + ' символов, станет ' + admNum(next.length) +
            '. sha256 исходного файла не меняется — расхождение с оригиналом останется видимым.</p>' +
            '<div><label class="adm-label" for="admTextReason">Что изменили</label>' +
            '<input class="adm-input" type="text" id="admTextReason" name="reason" maxlength="160" ' +
            'placeholder="Причина правки"></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const result = hdAdmUpdateText(docId, next, { note: String(data.get('reason') || '') });
            if (!result.ok) return { ok: false, message: result.message };
            admGo('#/doc/' + docId + '/chunks');
            return 'Текст сохранён, чанки пересобраны: ' + result.chunks;
        }
    });
}

function admDocTextReset(docId) {
    const doc = hdAdmDocument(docId);
    const area = document.getElementById('admDocTextArea');
    if (!doc || !area) return;
    area.value = doc.text;
    admToast('Вернули сохранённый текст', { kind: 'info' });
}

/* ========================================================= чанки */

function admDocChunkEditOpen(docId, chunkId) {
    const doc = hdAdmDocument(docId);
    const chunk = doc ? doc.chunks.find(item => item.id === chunkId) : null;
    if (!chunk) return;
    admModal.open({
        title: 'Правка чанка',
        sub: chunk.heading + ' · ревизия ' + chunk.rev,
        submitLabel: 'Сохранить чанк',
        wide: true,
        body: '<div class="adm-fields">' +
            '<div><label class="adm-label" for="admChunkText">Текст чанка</label>' +
            '<textarea class="adm-textarea adm-textarea--chunk" id="admChunkText" name="text">' +
            admEsc(chunk.text) + '</textarea>' +
            '<p class="adm-hint">' + admNum(chunk.text.length) + ' символов. Пустой чанк публиковать нельзя. ' +
            'Правка записывается в канонический текст документа и попадёт в следующую нарезку. ' +
            'Пары «вопрос-ответ» этого чанка станут устаревшими, утверждённые вернутся в черновики: ' +
            'их цитаты больше не совпадают с новым текстом.</p></div>' +
            '<div><label class="adm-label" for="admChunkReason">Причина правки</label>' +
            '<input class="adm-input" type="text" id="admChunkReason" name="reason" maxlength="160"></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const result = hdAdmUpdateChunk(docId, chunkId, String(data.get('text') || ''),
                String(data.get('reason') || ''));
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return result.affectedQa
                ? 'Чанк сохранён: ' + result.affectedQa + ' ' +
                admPlural(result.affectedQa, 'пара помечена', 'пары помечены', 'пар помечены') + ' устаревшими'
                : 'Чанк сохранён';
        }
    });
}

function admDocChunkSplitOpen(docId, chunkId) {
    const doc = hdAdmDocument(docId);
    const chunk = doc ? doc.chunks.find(item => item.id === chunkId) : null;
    if (!chunk) return;
    admModal.open({
        title: 'Разделить чанк',
        sub: chunk.heading,
        submitLabel: 'Разделить',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Первая часть сохраняет идентификатор, вторая получает новый. ' +
            'Пары «вопрос-ответ», привязанные к этому чанку, станут устаревшими: ' +
            'утверждённые вернутся в черновики и потребуют повторного утверждения — ' +
            'цитаты могли остаться в первой половине или уехать во вторую.</p>' +
            '<div><label class="adm-label" for="admSplitRatio">Где граница</label>' +
            '<select class="adm-select" id="admSplitRatio" name="ratio">' +
            '<option value="0.5">Посередине</option>' +
            '<option value="0.33">Одна треть сверху</option>' +
            '<option value="0.67">Две трети сверху</option>' +
            '</select></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const result = hdAdmSplitChunk(docId, chunkId, Number(data.get('ratio')) || 0.5);
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Чанк разделён на две части';
        }
    });
}

function admDocChunkMerge(docId, chunkId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const index = doc.chunks.findIndex(item => item.id === chunkId);
    if (index < 0) return;
    const first = doc.chunks[index];
    const second = doc.chunks[index + 1];
    if (!second) {
        admToast('Следующего чанка нет: сливать не с чем', { kind: 'warn' });
        return;
    }
    admModal.open({
        title: 'Объединить два чанка?',
        sub: first.heading + ' + ' + second.heading,
        submitLabel: 'Объединить',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Пары второго чанка переедут на объединённый. Если суммарно выйдет больше ' +
            '2400 символов, стор откажет: длинный чанк ухудшает поиск.</p>' +
            '<p class="adm-small adm-muted">Получится ' +
            admNum(first.text.length + second.text.length + 2) + ' символов.</p>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function () {
            const result = hdAdmMergeChunks(docId, chunkId);
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Чанки объединены';
        }
    });
}

function admDocCopyChunk(docId, chunkId) {
    const doc = hdAdmDocument(docId);
    const chunk = doc ? doc.chunks.find(item => item.id === chunkId) : null;
    if (!chunk) return;
    admCopy(chunk.text, 'Текст чанка скопирован');
}

/* ============================================================ пары */

function admDocQaFilter(filter) {
    admDocState.qaFilter = filter || 'all';
    admRefresh();
}

function admDocQaAddOpen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    if (!doc.chunks.length) {
        admToast('Сначала нужна нарезка: паре не на что ссылаться', { kind: 'warn' });
        return;
    }
    const chunks = doc.chunks.map(chunk => '<option value="' + admEsc(chunk.id) + '">#' +
        chunk.ordinal + ' · ' + admEsc(chunk.heading) + '</option>').join('');
    const types = Object.keys(HD_ADM_QA_TYPES).map(code => '<option value="' + admEsc(code) + '">' +
        admEsc(HD_ADM_QA_TYPES[code]) + '</option>').join('');
    admModal.open({
        title: 'Новая пара «вопрос-ответ»',
        sub: 'Пара объясняет один диапазон по одному чанку',
        submitLabel: 'Сохранить черновик',
        wide: true,
        body: '<div class="adm-fields">' +
            '<div><label class="adm-label" for="admQaChunk">Чанк-источник</label>' +
            '<select class="adm-select" id="admQaChunk" name="chunkId">' + chunks + '</select></div>' +
            '<div><label class="adm-label" for="admQaQuestion">Вопрос пациента</label>' +
            '<input class="adm-input" type="text" id="admQaQuestion" name="question" maxlength="180" ' +
            'placeholder="Что значит 7 баллов по шкале усталости?"></div>' +
            '<div><label class="adm-label" for="admQaAnswer">Ответ</label>' +
            '<textarea class="adm-textarea" id="admQaAnswer" name="answer" rows="5" maxlength="600"></textarea>' +
            '<p class="adm-hint">Только то, что есть в чанке. Проверка entailment в продакшене сверяет пару ' +
            'с источником; додуманный ответ отсеивается.</p></div>' +
            '<div class="adm-grid--3 adm-grid--compact">' +
            '<div class="adm-field"><label class="adm-label" for="admQaType">Тип</label>' +
            '<select class="adm-select" id="admQaType" name="answerType">' + types + '</select></div>' +
            '<div class="adm-field"><label class="adm-label" for="admQaFrom">Диапазон от</label>' +
            '<input class="adm-input" type="number" id="admQaFrom" name="from" step="0.1" placeholder="—"></div>' +
            '<div class="adm-field"><label class="adm-label" for="admQaTo">до</label>' +
            '<input class="adm-input" type="number" id="admQaTo" name="to" step="0.1" placeholder="—"></div>' +
            '</div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const from = String(data.get('from') || '').trim();
            const to = String(data.get('to') || '').trim();
            let covers = null;
            if (from || to) {
                if (!from || !to) return { ok: false, message: 'Диапазон: заполните обе границы или оставьте пустыми' };
                if (!isFinite(Number(from)) || !isFinite(Number(to))) {
                    return { ok: false, message: 'Диапазон: нужны числа' };
                }
                if (Number(from) > Number(to)) return { ok: false, message: 'Диапазон: «от» больше «до»' };
                covers = { from: Number(from), to: Number(to) };
            }
            const result = hdAdmQaAdd(docId, {
                chunkId: data.get('chunkId'),
                question: data.get('question'),
                answer: data.get('answer'),
                answerType: data.get('answerType'),
                covers: covers
            });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Пара добавлена черновиком';
        }
    });
}

function admDocQaGenerate(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const created = hdAdmGenerateQa(doc);
    if (!created.length) {
        admToast('Генерировать нечего: нет подходящих чанков', { kind: 'warn' });
        return;
    }
    hdAdmLog({
        action: 'qa-add',
        object: doc.id,
        details: 'автогенерация черновиков: ' + created.length
    });
    hdAdmSave();
    admToast('Черновиков создано: ' + created.length + '. Утверждать их должен человек', { kind: 'ok' });
    admRefresh();
}

function admDocQaState(docId, qaId, nextState) {
    const result = hdAdmQaSetState(docId, qaId, nextState);
    if (!result.ok) { admToast(result.message, { kind: 'err' }); return; }
    admToast(nextState === 'approved' ? 'Пара утверждена' : 'Утверждение снято', { kind: 'ok' });
    admRefresh();
}

function admDocQaDisable(docId, qaId) {
    const doc = hdAdmDocument(docId);
    const pair = doc ? doc.qa.find(item => item.id === qaId) : null;
    if (!pair) return;
    admModal.open({
        title: 'Отключить пару?',
        sub: pair.question,
        submitLabel: 'Отключить',
        submitKind: 'danger',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Пара останется в истории, но перестанет попадать в поиск. ' +
            'Причина попадёт в журнал.</p>' +
            '<div><label class="adm-label" for="admQaReason">Причина</label>' +
            '<input class="adm-input" type="text" id="admQaReason" name="reason" maxlength="160" required></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const reason = String(data.get('reason') || '').trim();
            if (reason.length < 5) return { ok: false, message: 'Причина короче 5 символов' };
            const result = hdAdmQaSetState(docId, qaId, 'disabled', { reason: reason });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Пара отключена';
        }
    });
}

function admDocQaRemove(docId, qaId) {
    const doc = hdAdmDocument(docId);
    const pair = doc ? doc.qa.find(item => item.id === qaId) : null;
    if (!pair) return;
    admModal.open({
        title: 'Удалить пару?',
        sub: pair.question,
        submitLabel: 'Удалить пару',
        submitKind: 'danger',
        narrow: true,
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Пара исчезнет из документа и из поиска. В журнале останется запись об удалении; ' +
            'опубликованный снимок не изменится до следующей публикации.</p>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function () {
            const result = hdAdmQaRemove(docId, qaId);
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Пара удалена';
        }
    });
}

/* ================================================== просмотр и файлы */

function admDocViewToggle(docId) {
    admDocState.viewerMode = admDocState.viewerMode === 'original' ? 'text' : 'original';
    admRefresh();
}

function admDocTextDownload(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    admDownload(String(doc.title || 'document').replace(/[\\/:*?"<>|]+/g, '-') + '.txt',
        doc.text || '', 'text/plain;charset=utf-8');
}

function admDocFileDownload(docId) {
    const entry = admFileCache.get(docId);
    if (!entry) {
        admToast('Оригинал недоступен после перезагрузки: скачайте извлечённый текст', { kind: 'warn' });
        return;
    }
    const doc = hdAdmDocument(docId);
    admDownloadUrl(doc ? doc.originalName : entry.name, entry.url);
}

/* ====================================================== регистрация */

admRegisterActions({
    'doc-upload-open': () => admDocUploadOpen(),
    'docs-filter-reset': () => {
        admDocState.query = '';
        admGo('#/documents');
    },
    'doc-archive-open': node => admDocArchiveOpen(node.getAttribute('data-id')),
    'doc-restore': node => admDocRestore(node.getAttribute('data-id')),
    'doc-rights-open': node => admDocRightsOpen(node.getAttribute('data-id')),
    'doc-text-open': node => admGo('#/doc/' + node.getAttribute('data-id') + '/text'),
    'doc-text-save': node => admDocTextSave(node.getAttribute('data-id')),
    'doc-text-reset': node => admDocTextReset(node.getAttribute('data-id')),
    'doc-text-download': node => admDocTextDownload(node.getAttribute('data-id')),
    'doc-file-download': node => admDocFileDownload(node.getAttribute('data-id')),
    'doc-view-toggle': node => admDocViewToggle(node.getAttribute('data-id')),
    'doc-copy-chunk': node => admDocCopyChunk(node.getAttribute('data-id'), node.getAttribute('data-chunk')),
    'doc-chunk-edit-open': node => admDocChunkEditOpen(node.getAttribute('data-id'), node.getAttribute('data-chunk')),
    'doc-chunk-split-open': node => admDocChunkSplitOpen(node.getAttribute('data-id'), node.getAttribute('data-chunk')),
    'doc-chunk-merge': node => admDocChunkMerge(node.getAttribute('data-id'), node.getAttribute('data-chunk')),
    'doc-qa-filter': node => admDocQaFilter(node.getAttribute('data-filter')),
    'doc-qa-add-open': node => admDocQaAddOpen(node.getAttribute('data-id')),
    'doc-qa-generate': node => admDocQaGenerate(node.getAttribute('data-id')),
    'doc-qa-state': node => admDocQaState(node.getAttribute('data-id'), node.getAttribute('data-qa'),
        node.getAttribute('data-state')),
    'doc-qa-disable': node => admDocQaDisable(node.getAttribute('data-id'), node.getAttribute('data-qa')),
    'doc-qa-remove': node => admDocQaRemove(node.getAttribute('data-id'), node.getAttribute('data-qa'))
});

admRegisterScreen('documents', {
    title: 'Документы',
    sub: 'Заявки, канонический текст и нарезка на чанки',
    chrome: function (route) {
        const filter = admDocsFilterOf(route);
        const labels = {
            all: 'Документы',
            uploaded: 'Заявки на проверке',
            indexed: 'Документы в RAG',
            chunked: 'Нарезаны, но не в индексе',
            rejected: 'Возвращены врачу',
            failed: 'Не разобрались',
            archived: 'Архив документов'
        };
        return {
            title: labels[filter] || 'Документы',
            sub: 'Заявки, канонический текст и нарезка на чанки'
        };
    },
    render: admDocsScreen
});

admRegisterScreen('doc', {
    title: 'Документ',
    sub: 'Просмотр, текст, нарезка, пары и история',
    chrome: function (route) {
        const doc = hdAdmDocument(route.id);
        return {
            title: doc ? doc.title : 'Документ не найден',
            sub: doc ? 'Просмотр, текст, нарезка, пары и история' : 'Проверьте ссылку'
        };
    },
    render: admDocScreen
});
