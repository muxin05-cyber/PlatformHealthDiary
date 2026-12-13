/* admin-review.js — очередь проверки документов.

   Врач загружает документ в кабинете, но в RAG он сразу не попадает: заявка
   ждёт администратора. Здесь администратор смотрит отчёт проверки, затем либо
   подключает документ к поиску, либо возвращает врачу с комментарием.
   В обоих случаях формируется письмо: оно кладётся в очередь «Письма» и
   дублируется в localStorage для кабинета врача. */

function admReviewFilterOf(route) {
    return (route && route.query && route.query.show) || 'pending';
}

/* ------------------------------------------------------------ очередь */

/* Кнопка подключения одна и та же в очереди и в карточке заявки: принудительный
   вариант предлагается только тогда, когда он действительно проходит проверку.
   Права и отсутствие текста принудительно не обходятся. */
function admReviewApproveMeta(validation) {
    if (validation.canApprove) {
        return { label: 'Подключить к RAG', short: 'В RAG', kind: 'primary', allowed: true, forced: false };
    }
    if (validation.forceAllowed) {
        return { label: 'Подключить принудительно', short: 'Принудительно', kind: 'ghost', allowed: true, forced: true };
    }
    return { label: 'Почему нельзя подключить', short: 'Блокировка', kind: 'ghost', allowed: false, forced: false };
}

function admReviewApproveButton(doc, validation, size) {
    const meta = admReviewApproveMeta(validation);
    return '<button type="button" class="adm-btn' + (size ? ' adm-btn--sm' : '') +
        (meta.kind === 'primary' ? ' adm-btn--primary' : ' adm-btn--ghost') +
        '" data-act="review-approve-open" data-id="' + admEsc(doc.id) + '">' +
        admEsc(size ? meta.short : meta.label) + '</button>';
}

function admReviewListScreen(route) {
    const state = hdAdm.state;
    const filter = admReviewFilterOf(route);
    const pending = state.documents.filter(doc => doc.status === 'uploaded');
    const decided = state.documents.filter(doc => doc.status !== 'uploaded' && doc.status !== 'archived')
        .sort((a, b) => new Date(b.reviewedAt || 0) - new Date(a.reviewedAt || 0));
    const docs = filter === 'decided' ? decided : pending;

    const filters = [
        ['pending', 'Ждут решения', pending.length],
        ['decided', 'Уже проверены', decided.length]
    ].map(item => '<a class="adm-seg-btn' + (item[0] === filter ? ' is-active' : '') + '" href="#/review?show=' +
        item[0] + '"' + (item[0] === filter ? ' aria-current="true"' : '') + '>' + admEsc(item[1]) +
        '<span class="adm-seg-count">' + item[2] + '</span></a>').join('');

    const rows = docs.map(doc => {
        const validation = hdAdmValidate(doc);
        const errors = validation.items.filter(item => item.level === 'error');
        const warns = validation.items.filter(item => item.level === 'warn');
        const tone = errors.length ? 'err' : (warns.length ? 'warn' : 'ok');
        const readyLabel = errors.length
            ? 'Нельзя подключить: ' + errors.length + ' ' +
            admPlural(errors.length, 'ошибка', 'ошибки', 'ошибок')
            : (warns.length
                ? 'Можно подключить с ' + warns.length + ' ' +
                admPlural(warns.length, 'замечанием', 'замечаниями', 'замечаниями')
                : 'Проверка пройдена');
        const reviewNote = doc.review && doc.review.comment
            ? '<p class="adm-small adm-muted">Комментарий: ' + admEsc(doc.review.comment) + '</p>'
            : '';
        return '<article class="adm-card adm-card--pad adm-review-row" data-nav-row data-id="' +
            admEsc(doc.id) + '">' +
            '<div class="adm-row adm-row--wrap">' +
            '<div class="adm-grow">' +
            '<p class="adm-kicker">' + admEsc(hdAdmSurveyTitle(doc.surveyId)) + '</p>' +
            '<h3 class="adm-h3"><a class="adm-link" href="#/review/' + admEsc(doc.id) + '">' +
            admEsc(doc.title) + '</a></h3>' +
            '<p class="adm-small adm-muted">' + admEsc(doc.originalName) + ' · ' +
            admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
            admPlural(doc.pageCount, 'страница', 'страницы', 'страниц') + ' · загрузил ' +
            admEsc(doc.submittedBy ? doc.submittedBy.name : '—') + ' · ' +
            admEsc(admFmtDate(doc.submittedAt)) + '</p>' +
            reviewNote +
            '</div>' +
            admStatusChip(doc.status) +
            '</div>' +
            '<div class="adm-row adm-row--wrap">' +
            '<span class="adm-chip is-' + tone + '">' + admEsc(readyLabel) + '</span>' +
            (doc.warnings.length ? admChip('предупреждения разбора', 'warn') : '') +
            (doc.rights !== 'permitted' ? admRightsChip(doc.rights) : admChip('права подтверждены', 'ok')) +
            '<span class="adm-spacer"></span>' +
            '<a class="adm-btn adm-btn--sm" href="#/review/' + admEsc(doc.id) + '">Открыть проверку</a>' +
            (doc.status === 'uploaded'
                ? '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="review-reject-open" ' +
                'data-id="' + admEsc(doc.id) + '">Вернуть врачу</button>' +
                admReviewApproveButton(doc, validation, true)
                : '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="doc-archive-open" ' +
                'data-id="' + admEsc(doc.id) + '">В архив</button>') +
            '</div>' +
            '</article>';
    }).join('');

    const syncNote = '<div class="adm-banner adm-banner--info">' +
        '<strong>Почему заявки встают в очередь</strong>' +
        '<span>Документ врача нельзя отправлять в поиск напрямую: сначала проверка прав на источник, ' +
        'текста и покрытия шкал. Администратор решает, врач получает письмо с результатом проверки. ' +
        'Публикация в индекс — отдельный шаг, в «Индексе».</span></div>';

    return '<div class="adm-stack">' +
        '<div class="adm-toolbar">' +
        '<div class="adm-segment">' + filters + '</div>' +
        '<span class="adm-spacer"></span>' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="review-sync">' +
        admIcon('refresh', 14) + '<span>Забрать заявки врачей</span></button>' +
        '</div>' +
        syncNote +
        (docs.length
            ? '<div class="adm-stack adm-stack--tight">' + rows + '</div>'
            : '<div class="adm-empty"><p class="adm-strong">Очередь пуста</p><p class="adm-muted">' +
            (filter === 'pending'
                ? 'Новых заявок нет. Документы, загруженные врачом, появятся здесь.'
                : 'Решений пока нет.') +
            '</p></div>') +
        '<p class="adm-small adm-muted">Горячие клавиши: J/K — выбор заявки, A — подключить, R — вернуть.</p>' +
        '</div>';
}

/* ------------------------------------------------------------ карточка */

function admReviewValidation(validation) {
    const group = (level, title) => {
        const items = validation.items.filter(item => item.level === level);
        if (!items.length) return '';
        return '<div class="adm-check-group"><p class="adm-kicker">' + admEsc(title) + ' · ' + items.length +
            '</p>' + items.map(item => '<div class="adm-check-item">' +
            '<span class="adm-check-dot is-' + (level === 'error' ? 'err' : 'warn') + '"></span>' +
            '<div><p class="adm-strong">' + admEsc(item.title) + '</p>' +
            '<p class="adm-small adm-muted">' + admEsc(item.detail) + '</p>' +
            (item.fix ? '<p class="adm-small">Что сделать: ' + admEsc(item.fix) + '</p>' : '') +
            '</div></div>').join('') + '</div>';
    };
    const ok = validation.items.filter(item => item.level === 'ok');
    return '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Отчёт проверки</h3>' +
        '<span class="adm-chip is-' + (validation.errors ? 'err' : (validation.warns ? 'warn' : 'ok')) + '">' +
        admEsc(validation.summary) + '</span></div>' +
        '<div class="adm-card-body">' +
        group('error', 'Блокирует подключение') +
        group('warn', 'Замечания без блокировки') +
        (ok.length
            ? '<details class="adm-details"><summary>Пройдено проверок: ' + ok.length + '</summary>' +
            ok.map(item => '<div class="adm-check-item"><span class="adm-check-dot is-ok"></span>' +
                '<div><p class="adm-strong">' + admEsc(item.title) + '</p>' +
                '<p class="adm-small adm-muted">' + admEsc(item.detail) + '</p></div></div>').join('') +
            '</details>'
            : '') +
        '</div></section>';
}

function admReviewDetailScreen(route) {
    const doc = hdAdmDocument(route.id);
    if (!doc) {
        return '<div class="adm-empty"><p class="adm-strong">Заявка не найдена</p>' +
            '<p class="adm-muted">Ссылка устарела: заявка удалена или данные панели сброшены.</p>' +
            '<a class="adm-btn" href="#/review">К очереди</a></div>';
    }
    const validation = hdAdmValidate(doc);
    const letter = hdAdm.state.letters.find(item => item.docId === doc.id);
    /* «Не разобрался» — не решение администратора, а незакрытая заявка: её тоже
       нужно вернуть врачу с просьбой прислать файл, поэтому она не считается
       проверенной. */
    const decided = doc.status !== 'uploaded' && doc.status !== 'failed';

    return '<div class="adm-stack">' +
        '<div class="adm-row adm-row--wrap">' +
        '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/review">' + admIcon('arrow', 14) +
        '<span>Очередь</span></a>' +
        '<span class="adm-spacer"></span>' +
        '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/doc/' + admEsc(doc.id) + '/view">' +
        admIcon('eye', 14) + '<span>Документ и чанки</span></a>' +
        '</div>' +
        '<section class="adm-card adm-card--pad">' +
        '<div class="adm-row adm-row--wrap">' +
        '<h2 class="adm-h2 adm-grow">' + admEsc(doc.title) + '</h2>' +
        admStatusChip(doc.status) + admRightsChip(doc.rights) +
        '</div>' +
        '<p class="adm-small adm-muted">' + admEsc(hdAdmSurveyTitle(doc.surveyId)) + ' · ' +
        admEsc(doc.originalName) + ' · ' + admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
        admPlural(doc.pageCount, 'страница', 'страницы', 'страниц') + '</p>' +
        '<p class="adm-small adm-muted">Загрузил ' +
        admEsc(doc.submittedBy ? doc.submittedBy.name : '—') + ' · ' +
        admEsc(doc.submittedBy ? doc.submittedBy.email : '') + ' · ' +
        admEsc(admFmtDateFull(doc.submittedAt)) + '</p>' +
        (doc.notes ? '<p class="adm-small adm-muted">Заметка врача: ' + admEsc(doc.notes) + '</p>' : '') +
        '</section>' +
        hdAdmReviewBanner(doc, validation) +
        admReviewValidation(validation) +
        (letter
            ? '<section class="adm-card"><div class="adm-card-head"><h3 class="adm-h3">Письмо врачу</h3>' +
            '<span class="adm-chip is-' + (letter.kind === 'approved' ? 'ok' : 'warn') + '">' +
            (letter.kind === 'approved' ? 'подключено' : 'возвращено') + '</span></div>' +
            '<div class="adm-card-body"><p class="adm-strong">' + admEsc(letter.subject) + '</p>' +
            '<p class="adm-small adm-muted">Кому: ' + admEsc(letter.toName) + ' &lt;' + admEsc(letter.to) +
            '&gt; · ' + admEsc(admFmtDate(letter.at)) + '</p>' +
            '<pre class="adm-code adm-pre">' + admEsc(letter.body) + '</pre>' +
            '<div class="adm-row adm-row--wrap">' +
            '<button type="button" class="adm-btn adm-btn--sm" data-act="review-letter-copy" data-id="' +
            admEsc(doc.id) + '">Копировать текст письма</button>' +
            '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="' + admEsc(hdAdmMailto(letter)) +
            '">Открыть в почте</a>' +
            '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/letters">Все письма</a>' +
            '</div></div></section>'
            : '') +
        '<div class="adm-row adm-row--wrap">' +
        (decided
            ? '<button type="button" class="adm-btn" data-act="review-reopen" data-id="' + admEsc(doc.id) +
            '">Вернуть в очередь</button>'
            : '<button type="button" class="adm-btn adm-btn--ghost" data-act="review-reject-open" data-id="' +
            admEsc(doc.id) + '">Вернуть врачу с замечаниями</button>' +
            admReviewApproveButton(doc, validation, false)) +
        '</div>' +
        '</div>';
}

function hdAdmReviewBanner(doc, validation) {
    if (doc.status === 'uploaded') {
        return '<div class="adm-banner adm-banner--info"><strong>Документ ждёт решения</strong>' +
            '<span>Пока заявка не проверена, она не участвует в поиске. Правки текста и чанков доступны ' +
            'до подключения: каждый шаг пишется в журнал.</span></div>';
    }
    if (doc.status === 'rejected') {
        return '<div class="adm-banner adm-banner--err"><strong>Возвращено врачу</strong>' +
            '<span>' + admEsc((doc.review && doc.review.comment) || 'Комментарий не указан') + '</span></div>';
    }
    if (doc.status === 'indexed') {
        /* Поиск читает опубликованный снимок: обещать пациентам доступ к свежему
           документу до публикации нельзя. */
        const indexState = hdAdmDocIndexState(doc);
        const promise = indexState === 'search'
            ? 'Ответы пациентов могут ссылаться на ' + hdAdmActiveChunks(doc).length + ' ' +
            admPlural(hdAdmActiveChunks(doc).length, 'чанк', 'чанка', 'чанков') +
            '. Правки попадут к пациентам только после публикации новой версии индекса.'
            : (indexState === 'paused'
                ? 'Документ в базе, но методика снята с выдачи: ответы пациентов на него не опираются.'
                : 'Документ подключён, но в опубликованном снимке его ещё нет: в поиск он попадёт после ' +
                'публикации новой версии индекса.');
        return '<div class="adm-banner adm-banner--ok"><strong>Документ в RAG</strong>' +
            '<span>' + admEsc(promise) + '</span>' +
            '<a class="adm-btn adm-btn--sm" href="#/index">Индекс</a></div>';
    }
    if (doc.status === 'failed') {
        return '<div class="adm-banner adm-banner--warn"><strong>Текст не извлечён</strong>' +
            '<span>Такую заявку нельзя подключить: врачу нужно прислать читаемый файл или текстовый слой.</span></div>';
    }
    return '<div class="adm-banner adm-banner--warn"><strong>Документ ещё не в индексе</strong>' +
        '<span>' + admEsc(validation.summary) + '</span></div>';
}

/* ----------------------------------------------------------- решения */

function admReviewApproveOpen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const validation = hdAdmValidate(doc);
    const meta = admReviewApproveMeta(validation);
    /* Принудительно права и текстовый слой не обходятся: документ всё равно не
       попал бы в поиск, а письмо врачу обещало бы RAG. */
    if (!meta.allowed) {
        const hard = validation.forceBlocked.map(item =>
            item.title + '. ' + item.detail + (item.fix ? ' Что сделать: ' + item.fix : '')).join(' ');
        admModal.open({
            title: 'Подключить нельзя',
            sub: doc.title,
            hideSubmit: true,
            body: '<div class="adm-stack">' +
                '<div class="adm-banner adm-banner--err"><strong>Принудительное подключение не помогает</strong>' +
                '<span>' + admEsc(hard) + '</span></div>' +
                '<p class="adm-small adm-muted">Подключённый без прав или без текста документ в поиск не попадёт, ' +
                'а письмо врачу обещало бы обратное.</p>' +
                '<div class="adm-row adm-row--wrap">' +
                '<a class="adm-btn adm-btn--sm" href="#/doc/' + admEsc(doc.id) + '/view">Открыть документ</a>' +
                '<a class="adm-btn adm-btn--sm adm-btn--ghost" href="#/review">К очереди</a>' +
                '</div>' +
                '<div id="admModalError" class="adm-form-error" hidden></div></div>'
        });
        return;
    }
    const blocked = meta.forced;
    admModal.open({
        title: blocked ? 'Подключить принудительно?' : 'Подключить документ к RAG?',
        sub: doc.title,
        submitLabel: blocked ? 'Подключить принудительно' : 'Подключить к RAG',
        submitKind: 'primary',
        body: '<div class="adm-fields">' +
            (blocked
                ? '<div class="adm-banner adm-banner--err"><strong>Проверка не пройдена</strong>' +
                '<span>' + admEsc(validation.summary) + '. Принудительное подключение пишется в журнал ' +
                'и должно быть обосновано в комментарии.</span></div>'
                : '<p class="adm-muted">Документ попадёт в поиск после публикации новой версии индекса. ' +
                'Врачу уйдёт письмо с результатом проверки.</p>') +
            '<div><label class="adm-label" for="admReviewComment">Комментарий администратора</label>' +
            '<textarea class="adm-textarea" id="admReviewComment" name="comment" rows="3" maxlength="400" ' +
            'placeholder="Что проверили, на что смотреть дальше"></textarea></div>' +
            (blocked
                ? '<label class="adm-check"><input type="checkbox" name="force" value="on" required> ' +
                'Понимаю, что документ подключён без полной проверки</label>'
                : '<p class="adm-hint">Регламент «четырёх глаз» в настройках: ' +
                'администратор не утверждает смысловые правки методик в одиночку. Подключение нового ' +
                'источника в RAG это правило не блокирует.</p>') +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const comment = String(data.get('comment') || '').trim();
            const force = String(data.get('force') || '') === 'on';
            if (blocked) {
                if (!force) return { ok: false, message: 'Подтвердите принудительное подключение' };
                if (comment.length < 20) {
                    return { ok: false, message: 'При принудительном подключении нужен комментарий от 20 символов' };
                }
            }
            const result = hdAdmApprove(docId, { comment: comment, force: force });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return 'Документ подключён: ' + result.chunks + ' ' +
                admPlural(result.chunks, 'чанк', 'чанка', 'чанков') + '. ' +
                (result.notified ? 'Письмо врачу в очереди.' : 'Письмо не формировалось: уведомления отключены.') +
                (result.indexState === 'unpublished' ? ' В поиск попадёт после публикации индекса.' : '');
        }
    });
}

function admReviewRejectOpen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const validation = hdAdmValidate(doc);
    const reasons = validation.items.filter(item => item.level === 'error' || item.level === 'warn');
    const prefill = reasons.length
        ? reasons.map(item => item.fix ? item.title + ': ' + item.fix : item.title).join('\n')
        : '';
    admModal.open({
        title: 'Вернуть документ врачу',
        sub: doc.title,
        submitLabel: 'Вернуть с комментарием',
        submitKind: 'danger',
        wide: true,
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Документ останется в базе, но не попадёт в поиск. ' +
            (hdAdmNotifyClinician()
                ? 'Врачу уйдёт письмо с результатами проверки и вашим комментарием.'
                : 'Уведомления врачу отключены в настройках: письмо не сформируется, решение останется только в журнале.') +
            '</p>' +
            (reasons.length
                ? '<div class="adm-check-group">' + reasons.map(item =>
                    '<div class="adm-check-item"><span class="adm-check-dot is-' +
                    (item.level === 'error' ? 'err' : 'warn') + '"></span><div>' +
                    '<p class="adm-strong">' + admEsc(item.title) + '</p>' +
                    '<p class="adm-small adm-muted">' + admEsc(item.detail) + '</p></div></div>').join('') +
                '</div>'
                : '') +
            '<div><label class="adm-label" for="admRejectComment">Комментарий врачу</label>' +
            '<textarea class="adm-textarea" id="admRejectComment" name="comment" rows="6" maxlength="800" ' +
            'required placeholder="Что именно исправить: права на источник, пороги, недостающие разделы">' +
            admEsc(prefill) + '</textarea>' +
            '<p class="adm-hint">Минимум 10 символов: «не подошло» ничего не объясняет.</p></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const comment = String(data.get('comment') || '').trim();
            const result = hdAdmReject(docId, {
                comment: comment,
                items: reasons.map(item => item.code)
            });
            if (!result.ok) return { ok: false, message: result.message };
            admRefresh();
            return result.notified
                ? 'Документ возвращён врачу, письмо с замечаниями в очереди'
                : 'Документ возвращён врачу. Письмо не формировалось: уведомления отключены в настройках';
        }
    });
}

function admReviewLetterCopy(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    const letter = hdAdm.state.letters.find(item => item.docId === docId);
    if (!letter) { admToast('Письмо для этого документа ещё не сформировано', { kind: 'warn' }); return; }
    admCopy('Кому: ' + letter.to + '\nТема: ' + letter.subject + '\n\n' + letter.body,
        'Письмо скопировано в буфер обмена');
}

function admReviewSync() {
    const added = hdAdmSyncPending();
    if (!added) {
        admToast('Новых заявок из кабинета врача нет', { kind: 'info' });
        admRefresh();
        return;
    }
    admToast('Добавлено заявок: ' + added, { kind: 'ok' });
    admRefresh();
}

function admReviewReopen(docId) {
    const doc = hdAdmDocument(docId);
    if (!doc) return;
    doc.status = 'uploaded';
    doc.reviewedAt = '';
    doc.history.unshift({
        at: new Date().toISOString(),
        by: hdAdm.state.me.name,
        action: 'upload',
        note: 'Возвращено в очередь проверки вручную'
    });
    hdAdmLog({ action: 'upload', object: doc.id, details: 'возвращено в очередь проверки' });
    hdAdmSave();
    admToast('Заявка снова в очереди', { kind: 'ok' });
    admRefresh();
}

/* ------------------------------------------------------- регистрация */

admRegisterActions({
    'review-approve-open': node => admReviewApproveOpen(node.getAttribute('data-id')),
    'review-reject-open': node => admReviewRejectOpen(node.getAttribute('data-id')),
    'review-letter-copy': node => admReviewLetterCopy(node.getAttribute('data-id')),
    'review-sync': () => admReviewSync(),
    'review-reopen': node => admReviewReopen(node.getAttribute('data-id'))
});

admRegisterScreen('review', {
    title: 'Проверка документов',
    sub: 'Заявки врачей: подключаем к RAG или возвращаем',
    chrome: function (route) {
        const doc = route.id ? hdAdmDocument(route.id) : null;
        if (doc) return { title: 'Проверка: ' + doc.title, sub: 'Отчёт, решение и письмо врачу' };
        return {
            title: 'Проверка документов',
            sub: 'Заявки врачей: подключаем к RAG или возвращаем'
        };
    },
    render: function (route) {
        return route.id ? admReviewDetailScreen(route) : admReviewListScreen(route);
    }
});
