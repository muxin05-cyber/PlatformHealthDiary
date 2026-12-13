/* admin-knowledge.js — знания и служебные экраны.

   Здесь то, ради чего панель существует помимо приёма заявок:
   карточки методик (правила расчёта), поисковый полигон (BM25 + косинус + RRF),
   публикация снимка индекса и откат, письма врачам, журнал и настройки.

   Все числа на этих экранах — результат кода. Администратор не «улучшает»
   формулировки порогов: правка карточки поднимает версию и меняет ключ кэша. */

const admSearchState = {
    query: '',
    mode: 'assess',
    part: 'stable',
    result: null
};

/* ------------------------------------------------------- карточки методик */

function admCardsScreen() {
    const state = hdAdm.state;
    const paused = state.cards.filter(card => card.paused);
    const hasCards = state.cards.length > 0;
    const cards = state.cards.map(card => {
        const ranges = card.ranges.map(range =>
            '<tr><td class="adm-mono">' + range.from + '–' + range.to + '</td>' +
            '<td class="adm-strong">' + admEsc(range.label) + '</td>' +
            '<td class="adm-small adm-muted">' + admEsc(range.meaning) + '</td></tr>').join('');
        const docLinks = card.sources.map(source => {
            const id = String(source).split('#')[0];
            const doc = hdAdmDocument(id);
            return '<a class="adm-chip is-outline" href="#/doc/' + admEsc(id) + '/view">' +
                admEsc(doc ? doc.title : source) + '</a>';
        }).join(' ');
        return '<section class="adm-card' + (card.paused ? ' adm-card-paused' : '') + '">' +
            '<div class="adm-card-head">' +
            '<div class="adm-grow"><p class="adm-kicker">' + admEsc(card.scale) + ' · ' +
            admEsc(card.rangeLabel) + '</p><h3 class="adm-h3">' + admEsc(card.title) + '</h3></div>' +
            admChip('v' + card.version, 'info') +
            (card.paused ? admChip('снята с выдачи', 'warn') : admChip('в выдаче', 'ok')) +
            '</div>' +
            '<div class="adm-card-body adm-stack">' +
            '<div class="adm-table-wrap"><table class="adm-table"><thead><tr>' +
            '<th class="adm-cell-num">Диапазон</th><th>Название</th><th>Смысл</th></tr></thead>' +
            '<tbody>' + ranges + '</tbody></table></div>' +
            (card.redFlags.length
                ? '<p class="adm-small"><span class="adm-strong">Красные флаги:</span> ' +
                admEsc(card.redFlags.join('; ')) + '</p>'
                : '<p class="adm-small adm-muted">Красные флаги не заданы.</p>') +
            (card.actions.length
                ? '<p class="adm-small"><span class="adm-strong">Что делать:</span> ' +
                admEsc(card.actions.join(' · ')) + '</p>' : '') +
            '<p class="adm-small adm-muted">Источники: ' + (docLinks || 'не указаны') + '</p>' +
            '<p class="adm-small adm-muted">Обновлено ' + admEsc(admFmtDate(card.updatedAt)) +
            ' · ' + admEsc(card.updatedBy || '—') +
            '. Правка карточки видна пациентам только после публикации индекса.</p>' +
            '</div>' +
            '<div class="adm-card-foot">' +
            '<button type="button" class="adm-btn adm-btn--sm" data-act="card-edit-open" data-code="' +
            admEsc(card.code) + '">' + admIcon('edit', 14) + '<span>Править карточку</span></button>' +
            '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="card-pause" data-code="' +
            admEsc(card.code) + '">' + admIcon('pause', 14) + '<span>' +
            (card.paused ? 'Вернуть в выдачу' : 'Снять с выдачи') + '</span></button>' +
            '<span class="adm-spacer"></span>' +
            '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/documents?status=indexed">Источники в базе</a>' +
            '</div></section>';
    }).join('');

    const cardsEmpty = '<div class="adm-empty">' +
        '<p class="adm-strong">Карточек методик пока нет</p>' +
        '<p class="adm-muted">Карточка — правило расчёта для одного опроса: диапазоны шкалы, красные флаги ' +
        'и действия. Без неё пары «вопрос-ответ» остаются без диапазона, а промпт — без правил. ' +
        'Создайте первую карточку и заполните диапазоны.</p>' +
        '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="card-create-open">' +
        admIcon('plus', 14) + '<span>Создать карточку</span></button></div>';

    const cacheKeys = '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Ключи кэша</h3></div>' +
        '<div class="adm-card-body"><p class="adm-small adm-muted">Ключ стабильного префикса = набор ' +
        'код@версия карточек, попавших в выдачу. Пока версии не менялись, префикс кэшируется между ' +
        'запросами.</p>' +
        '<div class="adm-row adm-row--wrap">' + state.cards.map(card =>
            '<span class="adm-tag adm-mono">' + admEsc(card.code) + '@' + admEsc(card.version) + '</span>')
            .join('') + '</div></div></section>';

    return '<div class="adm-stack">' +
        '<div class="adm-banner adm-banner--info"><strong>Карточка — это правило, а не текст</strong>' +
        '<span>Диапазоны, красные флаги и действия пациент видит без поиска: модель их не пересчитывает. ' +
        'Правка поднимает версию, ключ кэша промпта меняется, а медицинская правка требует второго ' +
        'просмотра по регламенту «четырёх глаз».</span></div>' +
        (paused.length
            ? '<div class="adm-banner adm-banner--warn"><strong>Снято с выдачи: ' + paused.length + '</strong>' +
            '<span>Опросы с этими кодами не попадают в поиск и в промпт: фильтр работает до поиска, ' +
            'а не просьбой к модели. ' + admEsc(paused.map(card => card.code).join(', ')) + '</span></div>'
            : '') +
        '<div class="adm-row adm-row--wrap">' +
        '<p class="adm-small adm-muted adm-grow">Одна карточка на опрос. Пока карточки нет, поиск ' +
        'отвечает только текстом документа.</p>' +
        (hasCards
            ? '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="card-create-open">' +
            admIcon('plus', 14) + '<span>Добавить карточку</span></button>'
            : '') +
        '</div>' +
        (hasCards ? cards : cardsEmpty) +
        (hasCards ? cacheKeys : '') +
        '</div>';
}

/* Новая карточка: код берётся из опроса, второй карточки на тот же опрос быть
   не может. Диапазоны заполняются в том же редакторе, что и правка. */
function admCardCreateOpen() {
    const state = hdAdm.state;
    const used = {};
    state.cards.forEach(card => { used[card.code] = true; });
    const options = state.surveys.filter(survey => !used[survey.code]).map(survey =>
        '<option value="' + admEsc(survey.code) + '">' + admEsc(survey.title) + '</option>').join('');
    if (!options) {
        admToast('Для всех опросов карточки уже созданы', { kind: 'info' });
        return;
    }
    admModal.open({
        title: 'Новая карточка методики',
        sub: 'Карточка — правило расчёта для одного опроса',
        submitLabel: 'Создать карточку',
        body: '<div class="adm-fields">' +
            '<div><label class="adm-label" for="admCardCreateSurvey">Опрос</label>' +
            '<select class="adm-select" id="admCardCreateSurvey" name="code">' + options + '</select>' +
            '<p class="adm-hint">Код опроса становится кодом карточки. Диапазоны и красные флаги ' +
            'заполняются сразу после создания.</p></div>' +
            '<div class="adm-field adm-field--full"><label class="adm-label" for="admCardCreateTitle">Название карточки</label>' +
            '<input class="adm-input" id="admCardCreateTitle" name="title" maxlength="120" ' +
            'placeholder="Название методики и редакция"></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const result = hdAdmCreateCard({
                code: String(data.get('code') || ''),
                title: String(data.get('title') || '')
            });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Карточка создана: заполните диапазоны, иначе пары не получат полосу шкалы';
        }
    });
}

function admCardEditOpen(code) {
    const card = hdAdmCard(code);
    if (!card) return;
    const rangesText = card.ranges.map(range =>
        range.from + ' | ' + range.to + ' | ' + range.label + ' | ' + range.meaning).join('\n');
    admModal.open({
        title: 'Карточка «' + card.title + '»',
        sub: 'версия ' + card.version + ' → ' + (function () {
            const parts = String(card.version || '1.0').split('.');
            return parts[0] + '.' + (Number(parts[1] || 0) + 1);
        })() + ' после сохранения',
        submitLabel: 'Сохранить версию',
        wide: true,
        body: '<div class="adm-fields">' +
            '<div class="adm-grid adm-grid--2">' +
            '<div><label class="adm-label" for="admCardTitle">Название</label>' +
            '<input class="adm-input" id="admCardTitle" name="title" value="' + admEsc(card.title) + '"></div>' +
            '<div><label class="adm-label" for="admCardRangeLabel">Подпись диапазона</label>' +
            '<input class="adm-input" id="admCardRangeLabel" name="rangeLabel" value="' +
            admEsc(card.rangeLabel) + '"></div>' +
            '<div><label class="adm-label" for="admCardScale">Шкала (ключ расчёта)</label>' +
            '<input class="adm-input adm-mono" id="admCardScale" name="scale" value="' +
            admEsc(card.scale) + '"></div>' +
            '</div>' +
            '<div><label class="adm-label" for="admCardRanges">Диапазоны: от | до | название | смысл</label>' +
            '<textarea class="adm-textarea adm-mono" id="admCardRanges" name="ranges" rows="6">' +
            admEsc(rangesText) + '</textarea>' +
            '<p class="adm-hint">Пересечение диапазонов и from &gt; to отклоняются: два смысла на одно ' +
            'значение ломают расчёт.</p></div>' +
            '<div><label class="adm-label" for="admCardRedFlags">Красные флаги (по одному в строке)</label>' +
            '<textarea class="adm-textarea" id="admCardRedFlags" name="redFlags" rows="3">' +
            admEsc(card.redFlags.join('\n')) + '</textarea></div>' +
            '<div><label class="adm-label" for="admCardActions">Что делать (по одному в строке)</label>' +
            '<textarea class="adm-textarea" id="admCardActions" name="actions" rows="4">' +
            admEsc(card.actions.join('\n')) + '</textarea></div>' +
            '<div><label class="adm-label" for="admCardSources">Источники (chunk_id, по одному в строке)</label>' +
            '<textarea class="adm-textarea adm-mono" id="admCardSources" name="sources" rows="3">' +
            admEsc(card.sources.join('\n')) + '</textarea></div>' +
            '<div><label class="adm-label" for="admCardReviewer">Второй ревьюер (ФИО)</label>' +
            '<input class="adm-input" id="admCardReviewer" name="secondReviewer" maxlength="80"' +
            (card.reviewedBy2 ? ' value="' + admEsc(card.reviewedBy2) + '"' : '') +
            (hdAdmFourEyes() ? ' required' : '') + '>' +
            '<p class="adm-hint">Правило «четырёх глаз»: смысловую правку методики подтверждает другой человек. ' +
            (hdAdmFourEyes() ? 'Поле обязательно: без него карточка не сохранится.' : 'Правило выключено в настройках.') +
            '</p></div>' +
            '<p class="adm-hint">Шаблон медицинский: пороги берутся из методики, а не подбираются ' +
            'по удобству формулировок.</p>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const parsed = admCardRangesParse(data.get('ranges'));
            if (!parsed.ok) return { ok: false, message: parsed.message };
            const lines = name => String(data.get(name) || '').split(/\r?\n/)
                .map(line => line.trim()).filter(Boolean);
            const result = hdAdmSaveCard(code, {
                title: String(data.get('title') || '').trim(),
                rangeLabel: String(data.get('rangeLabel') || '').trim(),
                scale: String(data.get('scale') || '').trim(),
                ranges: parsed.ranges,
                redFlags: lines('redFlags'),
                actions: lines('actions'),
                sources: lines('sources'),
                secondReviewer: String(data.get('secondReviewer') || '').trim()
            });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Карточка сохранена: версия ' + result.card.version + '. Нужна публикация индекса';
        }
    });
}

function admCardRangesParse(raw) {
    const lines = String(raw || '').split(/\r?\n/).map(line => line.trim()).filter(Boolean);
    if (!lines.length) return { ok: false, message: 'Нужен хотя бы один диапазон' };
    const ranges = [];
    for (let index = 0; index < lines.length; index += 1) {
        const parts = lines[index].split('|').map(part => part.trim());
        if (parts.length < 3) {
            return { ok: false, message: 'Строка ' + (index + 1) + ': нужен вид «от | до | название | смысл»' };
        }
        const from = Number(parts[0].replace(',', '.'));
        const to = Number(parts[1].replace(',', '.'));
        if (!isFinite(from) || !isFinite(to)) {
            return { ok: false, message: 'Строка ' + (index + 1) + ': «от» и «до» должны быть числами' };
        }
        ranges.push({
            from: from,
            to: to,
            label: parts[2],
            meaning: parts.slice(3).join(' · ') || parts[2]
        });
    }
    return { ok: true, ranges: ranges };
}

function admCardPause(code) {
    const result = hdAdmToggleKillSwitch(code);
    if (!result.ok) { admToast(result.message, { kind: 'err' }); return; }
    admToast(result.paused
        ? 'Методика снята с выдачи: опрос не попадёт в поиск и в промпт'
        : 'Методика возвращена в выдачу', { kind: result.paused ? 'warn' : 'ok' });
    admRefresh();
}

/* -------------------------------------------------------- поисковый полигон */

function admSearchScreen() {
    const state = admSearchState;
    const modes = [['assess', 'assess/v1'], ['triage', 'triage'], ['weekly', 'weekly'], ['free', 'free']]
        .map(item => '<option value="' + item[0] + '"' + (state.mode === item[0] ? ' selected' : '') + '>' +
            admEsc(item[1]) + '</option>').join('');

    let results = !hdAdmPool().length
        ? '<div class="adm-empty"><p class="adm-strong">В индексе пока нет фрагментов</p>' +
        '<p class="adm-muted">Полигон ищет по опубликованному снимку индекса. Загрузите документ, подтвердите ' +
        'права, подключите его к RAG и опубликуйте снимок — после этого здесь будет видно, что реально ' +
        'попадёт в промпт: фильтр прав, BM25, косинус, RRF и обрезку до top-K.</p>' +
        '<a class="adm-btn adm-btn--sm" href="#/documents">К документам</a></div>'
        : '<div class="adm-empty"><p class="adm-strong">Запрос не выполнялся</p>' +
        '<p class="adm-muted">Полигон показывает, что реально попадёт в промпт: фильтр прав, BM25, ' +
        'косинус, RRF и обрезку до top-K. Поиск идёт по опубликованному снимку индекса, ' +
        'поэтому черновые правки видны только после публикации.</p></div>';
    let prompt = '';

    if (state.result && state.result.ok) {
        const hits = state.result.hits;
        const poolSize = state.result.corpus;
        const published = state.result.source === 'snapshot';
        const sourceNote = published
            ? '<p class="adm-small adm-muted">Источник выдачи: опубликованный снимок v' +
            admEsc(state.result.snapshotVersion) + '. Правки после публикации в него не входят.</p>'
            : '<div class="adm-banner adm-banner--warn"><strong>Индекс не опубликован: поиск по черновику</strong>' +
            '<span>Снимка индекса нет, поэтому полигон ищет по живым чанкам — у пациентов такого результата не будет, ' +
            'пока индекс не опубликован.</span></div>';
        const rows = hits.map((hit, index) => {
            const text = hdAdmHighlight(hit.chunk.text.slice(0, 420), state.result.tokens);
            const scores = [
                hit.lexicalRank ? 'BM25 #' + hit.lexicalRank : 'BM25 —',
                hit.semanticRank ? 'косинус #' + hit.semanticRank : 'косинус —',
                'RRF ' + hit.rrf.toFixed(4),
                'после реранка ' + hit.rerank.toFixed(4),
                hit.qaApproved ? 'пар в выдаче: ' + hit.qaApproved : ''
            ].filter(Boolean).join(' · ');
            return '<article class="adm-hit">' +
                '<div class="adm-hit-head">' +
                '<span class="adm-chip is-info">[' + (index + 1) + ']</span>' +
                '<a class="adm-link adm-strong" href="#/doc/' + admEsc(hit.doc.id) + '/chunks">' +
                admEsc(hit.doc.title) + '</a>' +
                '<span class="adm-small adm-muted">' + admEsc(hit.chunk.heading) + ' · ' +
                admEsc(hit.chunk.id) + ' · rev ' + hit.chunk.rev + '</span>' +
                '</div>' +
                '<p class="adm-hit-scores adm-mono">' + admEsc(scores) + '</p>' +
                '<p class="adm-hit-text">' + text + '…</p>' +
                '</article>';
        }).join('');

        results = '<section class="adm-card"><div class="adm-card-head">' +
            '<h3 class="adm-h3">Выдача</h3>' +
            admChip(hits.length + ' из ' + poolSize + ' чанков', 'info') +
            admChip(published ? 'снимок v' + state.result.snapshotVersion : 'черновик',
                published ? 'muted' : 'warn') +
            admChip('BM25 ' + state.result.lexicalCount, 'muted') +
            admChip('косинус ' + state.result.semanticCount, 'muted') +
            '</div><div class="adm-card-body adm-stack adm-stack--tight">' +
            sourceNote +
            (hits.length
                ? '<p class="adm-small adm-muted">Расширение запроса: ' +
                admEsc(state.result.expanded.join(', ')) + '</p>' + rows
                : '<div class="adm-empty"><p class="adm-strong">Ничего не найдено</p>' +
                '<p class="adm-muted">' + (state.result.corpus
                    ? 'Это честный ответ «в методике не описано». Проверьте, что документ подключён и права подтверждены.'
                    : 'В опубликованном снимке нет ни одного фрагмента: сначала подключите документ и опубликуйте индекс.') +
                '</p></div>') +
            '</div></section>';

        const built = hdAdmBuildPrompt(state.result.query, hits, state.mode);
        const partText = state.part === 'volatile' ? built.volatile : built.stable;
        prompt = '<section class="adm-card"><div class="adm-card-head">' +
            '<h3 class="adm-h3">Промпт</h3>' +
            admChip('префикс ' + built.stableTokens + ' токенов', 'ok') +
            admChip('переменная часть ' + built.volatileTokens + ' токенов', 'info') +
            '</div>' +
            '<div class="adm-card-body adm-stack">' +
            '<div class="adm-tabs">' +
            '<button type="button" class="adm-tab' + (state.part === 'stable' ? ' is-active' : '') +
            '" data-act="search-part" data-part="stable">Стабильный префикс</button>' +
            '<button type="button" class="adm-tab' + (state.part === 'volatile' ? ' is-active' : '') +
            '" data-act="search-part" data-part="volatile">Переменная часть</button>' +
            '</div>' +
            '<pre class="adm-code adm-pre">' + admEsc(partText) + '</pre>' +
            '<p class="adm-mono adm-small adm-muted">prefix_hash=' + admEsc(built.prefixHash) +
            ' · cards_hash=' + admEsc(built.cardsHash) +
            ' · карточки: ' + admEsc(built.cards.join(', ') || 'нет') + '</p>' +
            '<div class="adm-row adm-row--wrap">' +
            '<button type="button" class="adm-btn adm-btn--sm" data-act="search-copy-prompt">' +
            admIcon('file', 14) + '<span>Копировать промпт</span></button>' +
            '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="search-download-prompt">' +
            admIcon('download', 14) + '<span>Скачать .txt</span></button>' +
            '</div></div></section>';
    }

    return '<div class="adm-stack">' +
        '<section class="adm-card adm-card--pad">' +
        '<div class="adm-row adm-row--wrap">' +
        '<div class="adm-search adm-search--grow">' + admIcon('search', 16) +
        '<input class="adm-input" id="admSearchQuery" type="search" value="' + admEsc(state.query) +
        '" placeholder="Вопрос или фраза пациента"' +
        ' oninput="admSearchState.query = this.value"' +
        ' onkeydown="if (event.key === \'Enter\') { event.preventDefault(); admSearchRun(); }">' +
        '</div>' +
        '<div class="adm-field adm-field--inline"><label class="adm-label" for="admSearchMode">Режим</label>' +
        '<select class="adm-select" id="admSearchMode" onchange="admSearchState.mode = this.value">' + modes +
        '</select></div>' +
        '<button type="button" class="adm-btn adm-btn--primary" data-act="search-run">Найти</button>' +
        '</div>' +
        '<p class="adm-small adm-muted">Фильтр действует до поиска: подключённый документ, ' +
        'подтверждённые права, активные чанки, живая карточка. Снятая с выдачи методика не попадает ' +
        'в выдачу даже если документ в индексе. Тексты берутся из опубликованного снимка, ' +
        'а не из живых чанков.</p>' +
        '</section>' +
        results +
        prompt +
        '</div>';
}

function admSearchRun() {
    const result = hdAdmSearch(admSearchState.query);
    if (!result.ok) {
        admSearchState.result = null;
        admToast(result.message, { kind: 'err', title: 'Запрос не выполнен' });
        admRefresh();
        return;
    }
    admSearchState.result = result;
    admRefresh();
}

function admSearchPart(part) {
    admSearchState.part = part === 'volatile' ? 'volatile' : 'stable';
    admRefresh();
}

function admSearchPromptText() {
    const state = admSearchState;
    if (!state.result || !state.result.ok) return '';
    const built = hdAdmBuildPrompt(state.result.query, state.result.hits, state.mode);
    return '=== СТАБИЛЬНЫЙ ПРЕФИКС ===\n' + built.stable +
        '\n\n=== ПЕРЕМЕННАЯ ЧАСТЬ ===\n' + built.volatile;
}

function admSearchCopyPrompt() {
    const text = admSearchPromptText();
    if (!text) { admToast('Сначала выполните поиск', { kind: 'warn' }); return; }
    admCopy(text, 'Промпт скопирован в буфер обмена');
}

function admSearchDownloadPrompt() {
    const text = admSearchPromptText();
    if (!text) { admToast('Сначала выполните поиск', { kind: 'warn' }); return; }
    admDownload('healthdiary-prompt-' + admSearchState.mode + '.txt', text, 'text/plain');
}

/* --------------------------------------------------------------- индекс */

function admIndexScreen() {
    const diff = hdAdmDraftDiff();
    const snapshot = hdAdmCurrentSnapshot();
    const counts = hdAdmCounts();
    const cards = hdAdm.state.cards;
    const killSwitch = hdAdm.state.killSwitches || [];

    const listOf = (items, render) => items.length
        ? '<div class="adm-stack adm-stack--tight">' + items.slice(0, 12).map(render).join('') + '</div>' +
        (items.length > 12 ? '<p class="adm-small adm-muted">и ещё ' + (items.length - 12) + '</p>' : '')
        : '<p class="adm-small adm-muted">Нет</p>';

    const chunkRow = entry => '<div class="adm-diff-row">' +
        '<span class="adm-diff-body"><a class="adm-link" href="#/doc/' + admEsc(entry.doc ? entry.doc.id : '') +
        '/chunks">' + admEsc(entry.doc ? entry.doc.title : 'документ удалён') + '</a>' +
        '<span class="adm-small adm-muted"> · ' + admEsc(entry.chunk.heading || entry.chunk.id) + '</span>' +
        '</span></div>';

    const snapshots = hdAdm.state.snapshots.slice().reverse().map(item => {
        const rows = [
            ['чанков', item.counts ? item.counts.chunks : 0],
            ['пар', item.counts ? item.counts.qa : 0],
            ['карточек', item.counts ? item.counts.cards : 0]
        ].map(pair => '<span class="adm-tag adm-mono">' + pair[0] + ': ' + pair[1] + '</span>').join(' ');
        return '<div class="adm-list-item' + (item.isCurrent ? ' is-active' : '') + '">' +
            '<div class="adm-list-main"><p class="adm-strong">v' + item.version +
            (item.isCurrent ? ' · текущая' : '') + '</p>' +
            '<p class="adm-small adm-muted">' + admEsc(admFmtDateFull(item.at)) + ' · ' +
            admEsc(item.by) + ' · ' + admEsc(item.note || '') + '</p>' +
            '<div class="adm-row adm-row--wrap">' + rows + '</div></div>' +
            '<div class="adm-list-side">' +
            (item.isCurrent
                ? admChip('опубликовано', 'ok')
                : '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="index-rollback-open" ' +
                'data-version="' + item.version + '">Откатить</button>') +
            '</div></div>';
    }).join('');

    const emptyBase = !hdAdm.state.documents.length && !hdAdm.state.cards.length;
    const publishAction = emptyBase
        ? '<button type="button" class="adm-btn adm-btn--sm" data-act="doc-upload-open">' +
        admIcon('plus', 14) + '<span>Добавить документ</span></button>'
        : (diff.total
            ? '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="index-publish-open">' +
            admIcon('check', 14) + '<span>Опубликовать</span></button>'
            : '<button type="button" class="adm-btn adm-btn--sm" disabled ' +
            'title="Индекс уже совпадает с опубликованным снимком">' +
            admIcon('check', 14) + '<span>Опубликовать</span></button>');
    const diffBody = emptyBase
        ? '<div class="adm-empty"><p class="adm-strong">Публиковать пока нечего</p>' +
        '<p class="adm-muted">В базе нет документов и карточек методик. Нажмите «Добавить документ» ' +
        'вверху карточки: после проверки и подключения к RAG чанки документа попадут в снимок. ' +
        'В снимок входят только подключённые документы с подтверждёнными правами.</p></div>'
        : (diff.total ? '<div class="adm-grid adm-grid--3">' +
        '<div><p class="adm-kicker">Новые чанки · ' + diff.added.length + '</p>' +
        listOf(diff.added, chunkRow) + '</div>' +
        '<div><p class="adm-kicker">Изменённые · ' + diff.changed.length + '</p>' +
        listOf(diff.changed, chunkRow) + '</div>' +
        '<div><p class="adm-kicker">Пропадут из индекса · ' + diff.removed.length + '</p>' +
        listOf(diff.removed, chunkRow) + '</div>' +
        '</div>' +
        '<div class="adm-grid adm-grid--2">' +
        '<div><p class="adm-kicker">Пары Q&amp;A · +' + diff.qaAdded.length + ' / ~' +
        diff.qaChanged.length + '</p>' +
        (diff.qaAdded.length || diff.qaChanged.length
            ? '<div class="adm-stack adm-stack--tight">' +
            diff.qaAdded.map(entry => '<div class="adm-diff-row"><span class="adm-diff-sign">+</span>' +
                '<span class="adm-diff-body adm-small">' + admEsc(entry.pair.question) + '</span></div>').join('') +
            diff.qaChanged.map(entry => '<div class="adm-diff-row"><span class="adm-diff-sign">~</span>' +
                '<span class="adm-diff-body adm-small">' + admEsc(entry.pair.question) + ' · было ' +
                admEsc(entry.was) + '</span></div>').join('') +
            '</div>'
            : '<p class="adm-small adm-muted">Нет</p>') +
        '</div>' +
        '<div><p class="adm-kicker">Карточки методик · ' + diff.cardsChanged.length + '</p>' +
        (diff.cardsChanged.length
            ? '<div class="adm-stack adm-stack--tight">' + diff.cardsChanged.map(entry =>
                '<div class="adm-diff-row"><span class="adm-diff-sign">~</span>' +
                '<span class="adm-diff-body adm-small">' + admEsc(entry.card.code) + ' · ' +
                admEsc(entry.was) + ' → ' + admEsc(entry.card.version) + '</span></div>').join('') +
            '</div>'
            : '<p class="adm-small adm-muted">Нет</p>') +
        '</div>' +
        '</div>' +
        '<p class="adm-small adm-muted">В снимок входит только то, что доступно поиску: подключённые ' +
        'документы с подтверждёнными правами. Заявка в очереди и документ без прав — черновик, ' +
        'а не изменение индекса. Снятые с выдачи методики остаются в снимке: фильтр работает при запросе.</p>'
            : '<div class="adm-empty"><p class="adm-strong">' +
            (snapshot ? 'Изменений нет' : 'Публиковать пока нечего') + '</p>' +
            '<p class="adm-muted">' + (snapshot
                ? 'Индекс совпадает с опубликованным снимком: правки появятся здесь сразу после ' +
                'сохранения. Публикация без изменений создаст пустую версию и нужна только ' +
                'чтобы зафиксировать состояние.'
                : 'В базе нет документов, подключённых к RAG с подтверждёнными правами. ' +
                'Проверьте заявки в очереди: после подключения чанки документа попадут в снимок.') +
            '</p><a class="adm-btn adm-btn--sm" href="#/review">К очереди проверки</a></div>');

    return '<div class="adm-stack">' +
        '<div class="adm-stats">' +
        admStatCard({
            value: diff.total, label: 'Изменений к публикации',
            note: diff.total ? 'индекс отстаёт от правок'
                : (emptyBase ? 'публиковать нечего' : (snapshot ? 'индекс совпадает с правками' : 'снимка ещё нет')),
            tone: diff.total ? 'warn' : 'ok', href: '#/index'
        }) +
        admStatCard({
            value: snapshot ? 'v' + snapshot.version : '—', label: 'Текущий снимок',
            note: snapshot ? admFmtDate(snapshot.at) : 'ещё не публиковался', href: '#/index'
        }) +
        admStatCard({
            value: counts.chunks, label: 'Чанков в базе',
            note: counts.qaApproved + ' ' + admPlural(counts.qaApproved, 'пара', 'пары', 'пар') + ' утверждено',
            href: '#/documents?status=indexed'
        }) +
        admStatCard({
            value: killSwitch.length, label: 'Снято с выдачи',
            note: killSwitch.length ? 'проверьте, так ли задумано' : 'все методики в выдаче',
            tone: killSwitch.length ? 'warn' : 'ok', href: '#/cards'
        }) +
        '</div>' +
        '<section class="adm-card"><div class="adm-card-head">' +
        '<h3 class="adm-h3">Что уйдёт в снимок</h3>' +
        (emptyBase
            ? admChip('база пуста', 'muted')
            : (diff.total
                ? admChip(diff.total + ' ' + admPlural(diff.total, 'изменение', 'изменения', 'изменений'), 'warn')
                : admChip('изменений нет', 'ok'))) +
        '<span class="adm-spacer"></span>' +
        publishAction +
        '</div><div class="adm-card-body adm-stack">' +
        diffBody +
        '</div></section>' +
        (killSwitch.length
            ? '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Снято с выдачи</h3>' +
            admChip(String(killSwitch.length), 'warn') + '</div><div class="adm-card-body">' +
            killSwitch.map(item => '<div class="adm-row adm-row--wrap"><span class="adm-mono adm-strong">' +
                admEsc(item.code) + '</span><span class="adm-small adm-muted">v' + admEsc(item.version) +
                ' · ' + admEsc(item.reason) + ' · ' + admEsc(admFmtDate(item.at)) + '</span>' +
                '<span class="adm-spacer"></span><button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" ' +
                'data-act="card-pause" data-code="' + admEsc(item.code) + '">Вернуть</button></div>').join('') +
            '</div></section>'
            : '') +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">История снимков</h3>' +
        '<span class="adm-spacer"></span><button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" ' +
        'data-act="settings-export" title="Снимок с текстами чанков и парами Q&amp;A; оригиналы файлов не входят">' +
        admIcon('download', 14) + '<span>Экспорт снимка .json</span></button></div>' +
        '<div class="adm-card-body adm-stack adm-stack--tight">' +
        (snapshots || '<div class="adm-empty"><p class="adm-strong">Снимков пока нет</p>' +
            '<p class="adm-muted">Индекс ещё не публиковался. Снимок фиксирует тексты чанков и версии ' +
            'карточек: по нему потом видно, на какой версии знаний получен ответ пациента.</p></div>') +
        '</div></section>' +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Карточки в этом снимке</h3></div>' +
        '<div class="adm-card-body">' + (cards.length
            ? '<div class="adm-row adm-row--wrap">' + cards.map(card =>
                '<span class="adm-tag adm-mono' + (card.paused ? ' is-paused' : '') + '">' +
                admEsc(card.code) + '@' + admEsc(card.version) + (card.paused ? ' · снята' : '') + '</span>').join('') +
            '</div>'
            : '<p class="adm-small adm-muted">Карточек пока нет: правила расчёта ещё не заведены. ' +
            'Создайте их на вкладке «Карточки методик».</p>') +
        '</div></section>' +
        '</div>';
}

function admIndexPublishOpen() {
    const diff = hdAdmDraftDiff();
    const snapshot = hdAdmCurrentSnapshot();
    const nextVersion = snapshot ? snapshot.version + 1 : 1;
    admModal.open({
        title: 'Опубликовать индекс v' + nextVersion + '?',
        sub: 'Изменений: ' + diff.total,
        submitLabel: 'Опубликовать',
        body: '<div class="adm-fields">' +
            (diff.total
                ? '<ul class="adm-list-plain">' + [
                    ['новых чанков', diff.added.length],
                    ['изменённых чанков', diff.changed.length],
                    ['пропадёт из индекса', diff.removed.length],
                    ['новых пар Q&amp;A', diff.qaAdded.length],
                    ['изменённых пар', diff.qaChanged.length],
                    ['карточек методик', diff.cardsChanged.length]
                ].map(pair => '<li>' + admEsc(pair[0]) + ': <span class="adm-strong">' + pair[1] + '</span></li>')
                    .join('') + '</ul>'
                : '<div class="adm-banner adm-banner--info"><strong>Изменений нет</strong>' +
                '<span>Индекс уже совпадает с опубликованным снимком. Публикация создаст пустую версию — ' +
                'это иногда нужно, чтобы зафиксировать состояние.</span></div>') +
            '<div><label class="adm-label" for="admPublishNote">Комментарий к версии</label>' +
            '<input class="adm-input" id="admPublishNote" name="note" maxlength="120" ' +
            'placeholder="Что изменилось с прошлой версии"></div>' +
            '<p class="adm-hint">Снимок фиксирует тексты чанков и версии карточек. Ответы пациентов ' +
            'хранят snapshot_id: после публикации можно объяснить, по какой версии знаний он получен.</p>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const note = String(data.get('note') || '').trim();
            const result = hdAdmPublish({ note: note, force: true });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Опубликован снимок v' + result.snapshot.version + ': ' +
                result.snapshot.counts.chunks + ' чанков, ' + result.snapshot.counts.qa + ' пар';
        }
    });
}

function admIndexRollbackOpen(version) {
    admModal.open({
        title: 'Откатить индекс к v' + version + '?',
        sub: 'Текущая версия останется в истории',
        submitLabel: 'Откатить',
        submitKind: 'danger',
        body: '<div class="adm-fields">' +
            '<div class="adm-banner adm-banner--warn"><strong>Откат — это новая версия</strong>' +
            '<span>Тексты чанков и канонический текст документов из v' + admEsc(version) +
            ' станут текущими, счётчик версии вырастет. Правки, сделанные после этой версии, ' +
            'останутся в истории и в журнале, но в поиск не попадут. Состояния пар Q&amp;A вернутся ' +
            'к снимку. Версии карточек методик в снимке только зафиксированы: сами диапазоны откат не меняет.</span></div>' +
            '<p class="adm-small adm-muted">Если откат делается из-за ошибки в методике, параллельно ' +
            'стоит снять карточку с выдачи: откат текста не отменяет уже выданные ответы.</p>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function () {
            const result = hdAdmRollback(version);
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Откат выполнен, новая версия v' + result.snapshot.version +
                ', возвращено чанков: ' + result.touched + ', документов: ' +
                (result.texts || 0) + ', пар: ' + (result.pairs || 0);
        }
    });
}

/* --------------------------------------------------------------- письма */

function admLettersScreen() {
    const state = hdAdm.state;
    const letters = state.letters.slice().sort((left, right) => new Date(right.at) - new Date(left.at));
    const queued = letters.filter(letter => letter.status === 'queued').length;

    const rows = letters.map(letter => '<div class="adm-list-item">' +
        '<div class="adm-list-main">' +
        '<p class="adm-strong"><a class="adm-link" href="#/letter/' + admEsc(letter.id) + '">' +
        admEsc(letter.subject) + '</a></p>' +
        '<p class="adm-small adm-muted">' + admEsc(letter.toName) + ' &lt;' + admEsc(letter.to) + '&gt; · ' +
        admEsc(admFmtDateFull(letter.at)) + ' · ' +
        (letter.kind === 'approved' ? 'подключено к RAG' : 'возвращено на доработку') + '</p>' +
        '<p class="adm-small adm-muted">' + admEsc(String(letter.body).split('\n')[0].slice(0, 140)) + '</p>' +
        '</div>' +
        '<div class="adm-list-side">' +
        admChip(letter.status === 'queued' ? 'в очереди' : 'открыто', letter.status === 'queued' ? 'warn' : 'ok') +
        '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/letter/' + admEsc(letter.id) + '">Открыть</a>' +
        '</div></div>').join('');

    return '<div class="adm-stack">' +
        '<div class="adm-banner adm-banner--info"><strong>Письмо формируется в админке</strong>' +
        '<span>Письма этой вкладки хранятся в браузере: врач видит их в кабинете, если открывает его ' +
        'на том же устройстве. Для настоящей отправки нужен серверный эндпоинт рассылки и шаблон — ' +
        'контракт описан в <code class="adm-code">docs/rag-transfer-status.md</code>. Ссылка ' +
        '«Отправить через почту» открывает клиент администратора и не является отправкой.</span></div>' +
        '<div class="adm-toolbar">' +
        admChip('Всего: ' + letters.length, 'info') +
        admChip('В очереди: ' + queued, queued ? 'warn' : 'ok') +
        '<span class="adm-spacer"></span>' +
        '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/review">К проверке</a>' +
        '</div>' +
        (rows
            ? '<section class="adm-card"><div class="adm-card-body adm-stack adm-stack--tight">' + rows +
            '</div></section>'
            : '<div class="adm-empty"><p class="adm-strong">Писем пока нет</p><p class="adm-muted">' +
            'Письмо появляется после решения по заявке.</p></div>') +
        '</div>';
}

function admLetterScreen(route) {
    const letter = hdAdmLetter(route.id);
    if (!letter) {
        return '<div class="adm-empty"><p class="adm-strong">Письмо не найдено</p>' +
            '<a class="adm-btn" href="#/letters">Ко всем письмам</a></div>';
    }
    const doc = hdAdmDocument(letter.docId);
    return '<div class="adm-stack">' +
        '<div class="adm-row adm-row--wrap">' +
        '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/letters">' + admIcon('arrow', 14) +
        '<span>Письма</span></a>' +
        '<span class="adm-spacer"></span>' +
        (doc ? '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/review/' + admEsc(doc.id) +
            '">Заявка</a>' : '') +
        '</div>' +
        '<section class="adm-card"><div class="adm-card-head">' +
        '<h2 class="adm-h2 adm-grow">' + admEsc(letter.subject) + '</h2>' +
        admChip(letter.status === 'queued' ? 'в очереди' : 'открыто',
            letter.status === 'queued' ? 'warn' : 'ok') +
        '</div><div class="adm-card-body adm-stack">' +
        '<dl class="adm-meta-grid">' +
        '<div class="adm-meta-item"><dt>Кому</dt><dd>' + admEsc(letter.toName) + ' &lt;' +
        admEsc(letter.to) + '&gt;</dd></div>' +
        '<div class="adm-meta-item"><dt>Решение</dt><dd>' +
        (letter.kind === 'approved' ? 'документ подключён к RAG' : 'документ возвращён на доработку') +
        '</dd></div>' +
        '<div class="adm-meta-item"><dt>Документ</dt><dd>' + admEsc(letter.docTitle) + '</dd></div>' +
        '<div class="adm-meta-item"><dt>Сформировано</dt><dd>' + admEsc(admFmtDateFull(letter.at)) +
        '</dd></div>' +
        '</dl>' +
        '<pre class="adm-code adm-pre">' + admEsc(letter.body) + '</pre>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="letter-copy" data-id="' +
        admEsc(letter.id) + '">Копировать</button>' +
        '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="' + admEsc(hdAdmMailto(letter)) +
        '">Отправить через почту</a>' +
        (letter.status === 'queued'
            ? '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="letter-sent" data-id="' +
            admEsc(letter.id) + '">Отметить открытым</button>'
            : '') +
        '</div>' +
        '<p class="adm-small adm-muted">Пометка «открыто» — состояние локальной очереди, а не подтверждение ' +
        'доставки. Настоящий статус доставки появится вместе с серверной рассылкой.</p>' +
        '</div></section></div>';
}

function admLetterCopy(id) {
    const letter = hdAdmLetter(id);
    if (!letter) return;
    admCopy('Кому: ' + letter.to + '\nТема: ' + letter.subject + '\n\n' + letter.body,
        'Текст письма скопирован');
}

function admLetterSent(id) {
    const done = hdAdmMarkLetterSent(id);
    if (!done) { admToast('Письмо не найдено', { kind: 'err' }); return; }
    admToast('Письмо помечено открытым', { kind: 'ok' });
    admRefresh();
}

/* ---------------------------------------------------------------- журнал */

function admAuditScreen() {
    const state = hdAdm.state;
    const entries = state.audit.slice(0, 200);
    const rows = entries.map(entry => {
        const label = HD_ADM_AUDIT_LABELS[entry.action] || entry.action;
        return '<tr><td class="adm-small adm-mono">' + admEsc(admFmtDateFull(entry.at)) + '</td>' +
            '<td class="adm-small">' + admEsc(entry.actor) + '</td>' +
            '<td class="adm-small">' + admEsc(label) + '</td>' +
            '<td class="adm-small adm-mono">' + admEsc(entry.object) + '</td>' +
            '<td class="adm-small adm-muted">' + admEsc(entry.details || '') + '</td></tr>';
    }).join('');

    const usage = {};
    state.audit.forEach(entry => { usage[entry.action] = (usage[entry.action] || 0) + 1; });
    const top = Object.keys(usage).sort((left, right) => usage[right] - usage[left]).slice(0, 5)
        .map(action => '<span class="adm-tag">' + admEsc(HD_ADM_AUDIT_LABELS[action] || action) +
            ' · ' + usage[action] + '</span>').join(' ');

    return '<div class="adm-stack">' +
        '<div class="adm-banner adm-banner--info"><strong>Журнал не редактируется</strong>' +
        '<span>Каждое решение, правка текста, смена прав и публикация пишутся с автором и временем. ' +
        'Запись нужна для разбора: почему ответ был таким и кто менял источник.</span></div>' +
        '<div class="adm-toolbar">' + admChip('Записей: ' + state.audit.length, 'info') + top + '</div>' +
        (entries.length
            ? '<div class="adm-table-wrap"><table class="adm-table adm-table--wide"><thead><tr>' +
            '<th class="adm-cell-num">Время</th><th>Кто</th><th>Действие</th><th>Объект</th><th>Подробности</th>' +
            '</tr></thead><tbody>' + rows + '</tbody></table></div>'
            : '<div class="adm-empty"><p class="adm-strong">Журнал пуст</p>' +
            '<p class="adm-muted">Записи появятся после первого действия: загрузки документа, решения ' +
            'по заявке, правки текста, смены прав или публикации индекса.</p></div>') +
        '<p class="adm-small adm-muted">Показаны последние ' + entries.length + ' записей из ' +
        state.audit.length + '.</p>' +
        '</div>';
}

/* -------------------------------------------------------------- настройки */

function admSettingsScreen() {
    const settings = hdAdm.state.settings;
    const storageNote = hdAdm.storageError || '';
    return '<div class="adm-stack">' +
        (storageNote
            ? '<div class="adm-banner adm-banner--err"><strong>Хранилище недоступно</strong><span>' +
            admEsc(storageNote) + '</span></div>'
            : '') +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Параметры поиска</h3></div>' +
        '<form class="adm-card-body adm-stack" onsubmit="admSettingsSubmit(event)">' +
        '<div class="adm-grid adm-grid--3">' +
        '<div><label class="adm-label" for="admSetRrf">RRF k</label>' +
        '<input class="adm-input adm-mono" id="admSetRrf" name="rrfK" type="number" min="1" max="200" ' +
        'step="1" value="' + admEsc(settings.rrfK) + '">' +
        '<p class="adm-hint">60 — обычный старт: сглаживает разницу рангов BM25 и косинуса.</p></div>' +
        '<div><label class="adm-label" for="admSetTopK">top-K в промпт</label>' +
        '<input class="adm-input adm-mono" id="admSetTopK" name="topK" type="number" min="1" max="20" ' +
        'step="1" value="' + admEsc(settings.topK) + '">' +
        '<p class="adm-hint">Сколько фрагментов уходит в модель. Больше 8 — растёт риск, что модель ' +
        'перескажет не тот раздел.</p></div>' +
        '<div><label class="adm-label" for="admSetMail">Адрес отправителя</label>' +
        '<input class="adm-input" id="admSetMail" name="mailFrom" type="email" value="' +
        admEsc(settings.mailFrom) + '">' +
        '<p class="adm-hint">От него уходят письма врачам о результатах проверки.</p></div>' +
        '</div>' +
        '<div class="adm-stack adm-stack--tight">' +
        '<label class="adm-check"><input type="checkbox" name="fourEyes"' +
        (settings.fourEyes ? ' checked' : '') + '> Правило «четырёх глаз»: смысловые правки методик ' +
        'подтверждает второй человек</label>' +
        '<label class="adm-check"><input type="checkbox" name="notifyClinician"' +
        (settings.notifyClinician ? ' checked' : '') + '> Уведомлять врача письмом о результате проверки</label>' +
        '</div>' +
        '<p class="adm-small adm-muted">Модель эмбеддингов: ' + admEsc(settings.embeddingModel) +
        '. В локальном режиме косинус считается по словарю документа — это имитация, а не эмбеддинги ' +
        'GigaChat.</p>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="submit" class="adm-btn adm-btn--primary adm-btn--sm">Сохранить настройки</button>' +
        '</div></form></section>' +
        '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Данные панели</h3></div>' +
        '<div class="adm-card-body adm-stack">' +
        '<p class="adm-small adm-muted">Экспорт содержит формат healthdiary-kb v1: снимок индекса ' +
        'с текстами чанков и парами «вопрос-ответ», версии карточек и счётчики. По такому файлу ' +
        'индекс восстанавливается, но оригиналов загруженных PDF/DOCX в нём нет — только ' +
        'извлечённый текст.</p>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="settings-export">' +
        admIcon('download', 14) + '<span>Скачать bundle .json</span></button>' +
        '<button type="button" class="adm-btn adm-btn--sm adm-btn--danger" data-act="settings-reset">' +
        'Сбросить все данные</button>' +
        '</div>' +
        '<p class="adm-small adm-muted">Сброс удаляет из этой вкладки документы, чанки, пары, карточки, ' +
        'письма, снимки индекса и журнал. Отменить его нельзя: выгрузите bundle заранее, если данные нужны.</p>' +
        '</div></section>' +
        '</div>';
}

function admSettingsSubmit(event) {
    event.preventDefault();
    const form = event.target;
    const read = name => (form.elements[name] ? form.elements[name].value : '');
    const result = hdAdmSaveSettings({
        rrfK: Number(read('rrfK')),
        topK: Number(read('topK')),
        mailFrom: String(read('mailFrom')).trim(),
        fourEyes: !!(form.elements.fourEyes && form.elements.fourEyes.checked),
        notifyClinician: !!(form.elements.notifyClinician && form.elements.notifyClinician.checked)
    });
    if (!result.ok) {
        admToast(result.message, { kind: 'err', title: 'Настройки не сохранены' });
        return;
    }
    admToast('Настройки сохранены: RRF ' + result.settings.rrfK + ', top-' + result.settings.topK +
        '. Новые значения действуют сразу', { kind: 'ok' });
    admRefresh();
}

function admSettingsResetOpen() {
    admModal.open({
        title: 'Сбросить все данные панели?',
        sub: 'Отменить сброс нельзя',
        submitLabel: 'Сбросить данные',
        submitKind: 'danger',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Из этой вкладки удалятся все документы, чанки, пары «вопрос-ответ», ' +
            'карточки методик, письма, снимки индекса и журнал. Повторить прежнее состояние будет нельзя.</p>' +
            '<label class="adm-check"><input type="checkbox" name="confirm" value="on" required> ' +
            'Понимаю, что данные будут удалены без возможности восстановления</label>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            if (String(data.get('confirm') || '') !== 'on') {
                return { ok: false, message: 'Подтвердите сброс данных' };
            }
            hdAdmReset();
            admRefresh();
            return 'Данные панели сброшены';
        }
    });
}

function admSettingsExport() {
    const bundle = hdAdmExportBundle();
    const chunks = bundle.documents.reduce((sum, doc) => sum + doc.chunkCount, 0);
    const pairs = bundle.documents.reduce((sum, doc) => sum + doc.qaCount, 0);
    admDownload('healthdiary-kb-bundle.json', JSON.stringify(bundle, null, 2), 'application/json');
    admToast('Bundle выгружен: документов ' + bundle.documents.length + ', чанков ' + chunks +
        ' с текстами, пар ' + pairs + '. Оригиналы файлов не входят.', { kind: 'ok' });
}

/* ---------------------------------------------------------- регистрация */

admRegisterActions({
    'card-create-open': () => admCardCreateOpen(),
    'card-edit-open': node => admCardEditOpen(node.getAttribute('data-code')),
    'card-pause': node => admCardPause(node.getAttribute('data-code')),
    'search-run': () => admSearchRun(),
    'search-part': node => admSearchPart(node.getAttribute('data-part')),
    'search-copy-prompt': () => admSearchCopyPrompt(),
    'search-download-prompt': () => admSearchDownloadPrompt(),
    'index-publish-open': () => admIndexPublishOpen(),
    'index-rollback-open': node => admIndexRollbackOpen(node.getAttribute('data-version')),
    'letter-copy': node => admLetterCopy(node.getAttribute('data-id')),
    'letter-sent': node => admLetterSent(node.getAttribute('data-id')),
    'settings-export': () => admSettingsExport(),
    'settings-reset': () => admSettingsResetOpen()
});

admRegisterScreen('cards', {
    title: 'Карточки методик',
    sub: 'Правила расчёта: диапазоны, флаги, действия',
    render: function () { return admCardsScreen(); }
});

admRegisterScreen('search', {
    title: 'Поисковый полигон',
    sub: 'Что реально попадает в промпт: BM25, косинус, RRF, top-K',
    render: function () { return admSearchScreen(); }
});

admRegisterScreen('index', {
    title: 'Индекс и публикация',
    sub: 'Черновик → снимок → откат',
    render: function () { return admIndexScreen(); }
});

admRegisterScreen('letters', {
    title: 'Письма врачам',
    sub: 'Результаты проверки: что ушло и что в очереди',
    render: function () { return admLettersScreen(); }
});

admRegisterScreen('letter', {
    title: 'Письмо',
    sub: 'Результат проверки документа',
    render: function (route) { return admLetterScreen(route); }
});

admRegisterScreen('audit', {
    title: 'Журнал действий',
    sub: 'Кто и что менял — без возможности правки',
    render: function () { return admAuditScreen(); }
});

admRegisterScreen('settings', {
    title: 'Настройки',
    sub: 'Параметры поиска, правила и данные панели',
    render: function () { return admSettingsScreen(); }
});
