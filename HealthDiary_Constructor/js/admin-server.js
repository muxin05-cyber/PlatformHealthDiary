/* admin-server.js — серверный цикл проверки документов (/api/admin/kb).

   Админ-панель умеет работать в двух режимах. Без входа она ведёт локальную
   базу в localStorage этой вкладки. Этот слой добавляет вход администратора
   (POST /api/auth/login → токен в sessionStorage) и серверные экраны
   «Проверка документов» и «Дашборд», которые читают
   GET /api/admin/kb/documents, GET /api/admin/kb/documents/{id} и
   GET /api/admin/kb/stats, а approve/reject шлют на
   POST /api/admin/kb/documents/{id}/approve|reject.

   Без токена всё остаётся локальным плюс заметная пометка и форма входа.
   Q&A, снимки, поиск-полигон и письма остаются локальными и помечаются
   баннером, когда администратор вошёл. */

/* Адрес API (тот же приём, что в app-auth-and-roles.js): в проде админка и
   API на одном origin → относительный путь (''); локально API на 8080.
   Переопределение: window.HD_ADM_API_BASE = 'https://api.example' до этого
   файла или localStorage.setItem('hd_api_base','...'). */
const HD_ADM_API_IS_LOCAL = /^(localhost|127\.0\.0\.1|\[::1\])$/i.test(location.hostname);
/* Доступ к localStorage может быть запрещён настройками браузера: админка
   обязана открыться и показать форму входа, а не упасть на первом обращении. */
const HD_ADM_API_BASE = (function () {
    let stored = '';
    try {
        stored = localStorage.getItem('hd_api_base') || '';
    } catch (error) {
        stored = '';
    }
    return (window.HD_ADM_API_BASE || stored
        || (HD_ADM_API_IS_LOCAL ? 'http://127.0.0.1:8080' : '')).replace(/\/+$/, '');
})();
const HD_ADM_TOKEN_KEY = 'healthdiary_admin_session_v1';

/* ------------------------------------------------------------- сессия */

function hdAdmReadSession() {
    try {
        const raw = sessionStorage.getItem(HD_ADM_TOKEN_KEY);
        if (!raw) return null;
        const session = JSON.parse(raw);
        return session && session.token ? session : null;
    } catch (error) {
        return null;
    }
}

function hdAdmWriteSession(session) {
    try {
        sessionStorage.setItem(HD_ADM_TOKEN_KEY, JSON.stringify(session));
    } catch (error) { /* sessionStorage недоступен — сессия только на эту загрузку */ }
}

function hdAdmClearSession() {
    try {
        sessionStorage.removeItem(HD_ADM_TOKEN_KEY);
    } catch (error) { /* нет доступа — не мешаем */ }
}

function hdAdmHasToken() {
    return !!hdAdmReadSession();
}

/* ------------------------------------------------------------- запросы */

async function hdAdmFetch(method, path, body) {
    const session = hdAdmReadSession();
    const controller = typeof AbortController === 'function' ? new AbortController() : null;
    const timer = controller ? setTimeout(() => controller.abort(), 10000) : null;
    const headers = {};
    if (session && session.token) headers['Authorization'] = 'Bearer ' + session.token;
    if (body !== undefined) headers['Content-Type'] = 'application/json;charset=UTF-8';

    try {
        const response = await fetch(HD_ADM_API_BASE + path, {
            method,
            headers,
            body: body === undefined ? undefined : JSON.stringify(body),
            signal: controller ? controller.signal : undefined,
            cache: 'no-store'
        });

        let payload = null;
        const text = await response.text();
        if (text) { try { payload = JSON.parse(text); } catch (error) { payload = null; } }

        if (response.status === 401) {
            hdAdmClearSession();
            hdAdmUpdateAuthUi();
            return { ok: false, offline: false, status: 401, payload, message: 'Сессия истекла, войдите заново' };
        }
        if (!response.ok) {
            const message = payload && typeof payload.error === 'string'
                ? payload.error.trim()
                : 'Ошибка сервера (' + response.status + ')';
            return { ok: false, offline: false, status: response.status, payload, message };
        }
        return { ok: true, offline: false, status: response.status, payload };
    } catch (error) {
        const aborted = error && error.name === 'AbortError';
        return {
            ok: false, offline: true, status: 0, payload: null,
            message: aborted ? 'Сервер не ответил: истекло время ожидания' : 'Сервер недоступен: нет связи'
        };
    } finally {
        if (timer) clearTimeout(timer);
    }
}

async function hdAdmLogin(email, password) {
    const result = await hdAdmFetch('POST', '/api/auth/login', { email, password });
    if (result.ok && result.payload && result.payload.token) {
        hdAdmWriteSession({
            token: result.payload.token,
            accountId: result.payload.accountId || null,
            email: result.payload.email || email,
            displayName: result.payload.displayName || ''
        });
        return { ok: true };
    }
    if (result.offline) return { ok: false, message: result.message };
    if (result.status >= 500) return { ok: false, message: 'Сервер временно недоступен (5xx). Попробуйте позже.' };
    return { ok: false, message: result.message || 'Неверная почта или пароль' };
}

function hdAdmServerDocuments() { return hdAdmFetch('GET', '/api/admin/kb/documents'); }
function hdAdmServerDocument(id) { return hdAdmFetch('GET', '/api/admin/kb/documents/' + encodeURIComponent(id)); }
function hdAdmServerApprove(id) { return hdAdmFetch('POST', '/api/admin/kb/documents/' + encodeURIComponent(id) + '/approve'); }
function hdAdmServerReject(id, reason) {
    return hdAdmFetch('POST', '/api/admin/kb/documents/' + encodeURIComponent(id) + '/reject',
        reason ? { reason: reason } : {});
}
function hdAdmServerStats() { return hdAdmFetch('GET', '/api/admin/kb/stats'); }

/* ------------------------------------------------------- чипы сервера */

const HD_ADM_SERVER_RIGHTS = {
    not_checked: ['Права не проверены', 'warn'],
    permitted: ['Права подтверждены', 'ok'],
    restricted: ['Только внутреннее чтение', 'warn'],
    public_domain: ['Общественное достояние', 'ok'],
    unknown: ['Статус неизвестен', 'muted']
};

const HD_ADM_SERVER_STATUS = {
    uploaded: ['Загружен', 'warn'],
    chunked: ['Нарезан', 'info'],
    indexed: ['Индексирован', 'ok'],
    archived: ['В архиве', 'muted']
};

function hdAdmServerRightsChip(code) {
    const meta = HD_ADM_SERVER_RIGHTS[code] || [code, 'muted'];
    return admChip(meta[0], meta[1]);
}

function hdAdmServerStatusChip(code) {
    const meta = HD_ADM_SERVER_STATUS[code] || [code, 'muted'];
    return admChip(meta[0], meta[1]);
}

/* ------------------------------------------------------- загрузка live */

/* Токен загрузки: страница могла смениться, пока шёл fetch, — применяем
   только последний результат и только если контейнер ещё на месте. */
let hdAdmLiveSeq = 0;

function hdAdmLiveContainer(id) {
    return document.getElementById(id);
}

function hdAdmLiveErrorHtml(message) {
    return '<div class="adm-banner adm-banner--err"><strong>Не удалось загрузить</strong>' +
        '<span>' + admEsc(message) + '</span></div>';
}

function hdAdmLiveForbiddenHtml(message) {
    return '<div class="adm-banner adm-banner--err"><strong>Нет доступа</strong>' +
        '<span>' + admEsc(message) + '</span>' +
        '<button type="button" class="adm-btn adm-btn--sm" id="hdAdmLiveLogoutInline">Выйти</button></div>';
}

/* --------------------------------------------------- очередь (сервер) */

function hdAdmLiveReviewRow(doc) {
    return '<article class="adm-card adm-card--pad adm-review-row" data-nav-row>' +
        '<div class="adm-row adm-row--wrap">' +
        '<div class="adm-grow">' +
        '<p class="adm-kicker">' + admEsc(doc.surveyTitle || 'Опрос не выбран') + '</p>' +
        '<h3 class="adm-h3"><a class="adm-link" href="#/review/' + admEsc(doc.id) + '">' +
        admEsc(doc.title) + '</a></h3>' +
        '<p class="adm-small adm-muted">' + admEsc(doc.fileName) + ' · ' +
        admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
        admPlural(doc.pageCount, 'страница', 'страницы', 'страниц') + ' · загрузил ' +
        admEsc(doc.authorName || '—') + ' · ' + admEsc(admFmtDate(doc.uploadedAt)) + '</p>' +
        '</div>' +
        hdAdmServerStatusChip(doc.status) +
        '</div>' +
        '<div class="adm-row adm-row--wrap">' +
        hdAdmServerRightsChip(doc.rightsStatus) +
        '<span class="adm-spacer"></span>' +
        '<a class="adm-btn adm-btn--sm" href="#/review/' + admEsc(doc.id) + '">Открыть</a>' +
        '<button type="button" class="adm-btn adm-btn--sm adm-btn--primary" data-act="live-approve" ' +
        'data-id="' + admEsc(doc.id) + '">Одобрить</button>' +
        '<button type="button" class="adm-btn adm-btn--sm adm-btn--ghost" data-act="live-reject" ' +
        'data-id="' + admEsc(doc.id) + '">Вернуть</button>' +
        '</div>' +
        '</article>';
}

function hdAdmLiveLoadReviewList() {
    const seq = ++hdAdmLiveSeq;
    const host = hdAdmLiveContainer('hdAdmLiveReview');
    if (!host) return;

    hdAdmServerDocuments().then(result => {
        if (seq !== hdAdmLiveSeq || !hdAdmLiveContainer('hdAdmLiveReview')) return;

        if (!result.ok) {
            host.innerHTML = result.status === 403
                ? hdAdmLiveForbiddenHtml(result.message)
                : hdAdmLiveErrorHtml(result.message);
            hdAdmLiveWireInlineLogout();
            return;
        }

        const docs = Array.isArray(result.payload) ? result.payload : [];
        host.innerHTML = '<div class="adm-toolbar">' +
            '<span class="adm-strong">' + docs.length + ' ' + admPlural(docs.length, 'документ', 'документа', 'документов') +
            ' · все опросы</span>' +
            '<span class="adm-spacer"></span>' +
            '<button type="button" class="adm-btn adm-btn--sm" data-act="live-refresh">' +
            admIcon('refresh', 14) + '<span>Обновить</span></button>' +
            '</div>' +
            (docs.length
                ? '<div class="adm-stack adm-stack--tight">' + docs.map(hdAdmLiveReviewRow).join('') + '</div>'
                : '<div class="adm-empty"><p class="adm-strong">Документов нет</p>' +
                '<p class="adm-muted">Загруженные врачами документы появятся здесь.</p></div>');
    });
}

function hdAdmLiveChunkHtml(chunk) {
    const heading = chunk.headingPath || '';
    const page = chunk.page == null ? '' : ' · с. ' + chunk.page;
    return '<div class="adm-check-item"><span class="adm-check-dot is-ok"></span>' +
        '<div><p class="adm-strong">Чанк ' + admEsc(chunk.ordinal) +
        (heading ? ' · ' + admEsc(heading) : '') + admEsc(page) + '</p>' +
        '<p class="adm-small adm-muted">' + admEsc(chunk.text) + '</p></div></div>';
}

function hdAdmLiveReviewDetailHtml(detail) {
    const doc = detail.document || {};
    const chunks = Array.isArray(detail.chunks) ? detail.chunks : [];

    return '<div class="adm-stack">' +
        '<div class="adm-row adm-row--wrap">' +
        '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/review">' + admIcon('arrow', 14) +
        '<span>К списку</span></a>' +
        '<span class="adm-spacer"></span>' +
        hdAdmServerStatusChip(doc.status) + hdAdmServerRightsChip(doc.rightsStatus) +
        '</div>' +
        '<section class="adm-card adm-card--pad">' +
        '<h2 class="adm-h2">' + admEsc(doc.title) + '</h2>' +
        '<p class="adm-small adm-muted">' + admEsc(doc.surveyTitle || '') + ' · ' +
        admEsc(doc.fileName) + ' · ' + admFmtBytes(doc.sizeBytes) + ' · ' + doc.pageCount + ' ' +
        admPlural(doc.pageCount, 'страница', 'страницы', 'страниц') + ' · ' + admEsc(doc.mimeType) + '</p>' +
        '<p class="adm-small adm-muted">Загрузил ' + admEsc(doc.authorName || '—') + ' · ' +
        admEsc(admFmtDateFull(doc.uploadedAt)) + '</p>' +
        '</section>' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><h3 class="adm-h3">Чанки (' + chunks.length + ')</h3></div>' +
        '<div class="adm-card-body">' +
        (chunks.length ? chunks.map(hdAdmLiveChunkHtml).join('') : '<p class="adm-muted">Чанков нет.</p>') +
        '</div></section>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="button" class="adm-btn adm-btn--primary" data-act="live-approve" data-id="' +
        admEsc(doc.id) + '">Одобрить</button>' +
        '<button type="button" class="adm-btn adm-btn--ghost" data-act="live-reject" data-id="' +
        admEsc(doc.id) + '">Вернуть</button>' +
        '</div>' +
        '</div>';
}

function hdAdmLiveLoadReviewDetail(id) {
    const seq = ++hdAdmLiveSeq;
    const host = hdAdmLiveContainer('hdAdmLiveReview');
    if (!host) return;

    hdAdmServerDocument(id).then(result => {
        if (seq !== hdAdmLiveSeq || !hdAdmLiveContainer('hdAdmLiveReview')) return;

        if (!result.ok) {
            host.innerHTML = result.status === 404
                ? '<div class="adm-empty"><p class="adm-strong">Документ не найден</p>' +
                '<p class="adm-muted">Ссылка устарела.</p><a class="adm-btn" href="#/review">К очереди</a></div>'
                : (result.status === 403 ? hdAdmLiveForbiddenHtml(result.message) : hdAdmLiveErrorHtml(result.message));
            hdAdmLiveWireInlineLogout();
            return;
        }

        host.innerHTML = hdAdmLiveReviewDetailHtml(result.payload || {});
    });
}

function hdAdmServerReviewRender(route) {
    return '<div class="adm-stack"><div id="hdAdmLiveReview" class="adm-stack">' +
        '<div class="adm-banner adm-banner--info"><strong>Загрузка…</strong>' +
        '<span>Документы с сервера (/api/admin/kb)</span></div>' +
        '</div></div>';
}

function hdAdmServerReviewMount(route) {
    if (route.id) hdAdmLiveLoadReviewDetail(route.id);
    else hdAdmLiveLoadReviewList();
}

/* ----------------------------------------------------- дашборд (сервер) */

function hdAdmLiveStatusLine(stats) {
    const items = [
        ['uploaded', 'Загружены', stats.uploaded],
        ['chunked', 'Нарезаны', stats.chunked],
        ['indexed', 'Индексированы', stats.indexed],
        ['archived', 'В архиве', stats.archived]
    ];
    return '<div class="adm-stack adm-stack--tight">' + items.map(item =>
        '<div class="adm-row"><span class="adm-grow">' + admEsc(item[1]) + '</span>' +
        '<strong>' + item[2] + '</strong></div>').join('') + '</div>';
}

function hdAdmLiveDashboardHtml(stats) {
    return '<section class="adm-card adm-card--pad adm-intro">' +
        '<p class="adm-kicker">Сервер · /api/admin/kb</p>' +
        '<h2 class="adm-h2">Проверка документов базы знаний</h2>' +
        '<p class="adm-lead">Реальные документы врачей из <code class="adm-code">helper.kb_documents</code>. ' +
        'Одобрение (<code class="adm-code">permitted</code>) включает документ в выдачу, ' +
        'возврат (<code class="adm-code">restricted</code>) — убирает.</p>' +
        '<div class="adm-row adm-row--wrap">' +
        '<a class="adm-btn adm-btn--primary" href="#/review">' + admIcon('clock') +
        '<span>Очередь проверки</span></a>' +
        '<a class="adm-btn adm-btn--ghost" href="#/documents">' + admIcon('file') +
        '<span>Документы панели</span></a>' +
        '</div></section>' +
        '<section class="adm-stats">' +
        admStatCard({ value: stats.total, label: 'Всего документов' }) +
        admStatCard({ value: stats.notChecked, label: 'Не проверены', note: 'not_checked', tone: stats.notChecked ? 'alert' : '' }) +
        admStatCard({ value: stats.permitted, label: 'Разрешены', note: 'permitted', tone: 'ok' }) +
        admStatCard({ value: stats.restricted, label: 'Возвращены', note: 'restricted', tone: stats.restricted ? 'alert' : '' }) +
        admStatCard({ value: stats.publicDomain, label: 'Общественное достояние', note: 'public_domain' }) +
        admStatCard({ value: stats.unknown, label: 'Статус неизвестен', note: 'unknown', tone: stats.unknown ? 'warn' : '' }) +
        '</section>' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><h3 class="adm-h3">По статусу разбора</h3>' +
        '<button type="button" class="adm-btn adm-btn--sm" data-act="live-refresh">' +
        admIcon('refresh', 14) + '<span>Обновить</span></button></div>' +
        '<div class="adm-card-body">' + hdAdmLiveStatusLine(stats) + '</div></section>' +
        '<p class="adm-small adm-muted">Снимки индекса, Q&A, поиск и письма остаются в локальном режиме (localStorage).</p>';
}

function hdAdmLiveLoadDashboard() {
    const seq = ++hdAdmLiveSeq;
    const host = hdAdmLiveContainer('hdAdmLiveDashboard');
    if (!host) return;

    hdAdmServerStats().then(result => {
        if (seq !== hdAdmLiveSeq || !hdAdmLiveContainer('hdAdmLiveDashboard')) return;

        if (!result.ok) {
            host.innerHTML = result.status === 403
                ? hdAdmLiveForbiddenHtml(result.message)
                : hdAdmLiveErrorHtml(result.message);
            hdAdmLiveWireInlineLogout();
            return;
        }

        host.innerHTML = hdAdmLiveDashboardHtml(result.payload || {});
    });
}

function hdAdmServerDashboardRender() {
    return '<div class="adm-stack"><div id="hdAdmLiveDashboard" class="adm-stack">' +
        '<div class="adm-banner adm-banner--info"><strong>Загрузка…</strong>' +
        '<span>Счётчики с сервера (/api/admin/kb/stats)</span></div>' +
        '</div></div>';
}

function hdAdmServerDashboardMount() {
    hdAdmLiveLoadDashboard();
}

/* ----------------------------------------------------------- действия */

async function hdAdmLiveApprove(docId) {
    const result = await hdAdmServerApprove(docId);
    if (!result.ok) {
        admToast(result.message, { kind: 'err' });
        return;
    }
    admToast('Документ одобрен: rights_status = permitted', { kind: 'ok' });
    admRefresh();
}

function hdAdmLiveReject(docId) {
    admModal.open({
        title: 'Вернуть документ врачу',
        sub: 'rights_status = restricted',
        submitLabel: 'Вернуть',
        body: '<div class="adm-fields">' +
            '<p class="adm-muted">Документ выпадет из выдачи. Причина не сохраняется в базе — ' +
            'она уходит только в лог сервера.</p>' +
            '<div class="adm-field--full"><label class="adm-label" for="admLiveRejectReason">Причина (необязательно)</label>' +
            '<textarea class="adm-textarea" id="admLiveRejectReason" name="reason" rows="4" maxlength="500" ' +
            'placeholder="Причина возврата"></textarea></div>' +
            '<div id="admModalError" class="adm-form-error" hidden></div></div>',
        onSubmit: function (data) {
            const reason = String(data.get('reason') || '').trim();
            hdAdmLiveDoReject(docId, reason);
            return true;
        }
    });
}

async function hdAdmLiveDoReject(docId, reason) {
    const result = await hdAdmServerReject(docId, reason);
    if (!result.ok) {
        admToast(result.message, { kind: 'err' });
        return;
    }
    admToast('Документ возвращён: rights_status = restricted', { kind: 'ok' });
    admRefresh();
}

function hdAdmLiveRefresh() {
    admRefresh();
}

function hdAdmLiveWireInlineLogout() {
    const button = document.getElementById('hdAdmLiveLogoutInline');
    if (button) button.addEventListener('click', hdAdmLogout);
}

/* ----------------------------------------------------- вход / выход */

function hdAdmUpdateAuthUi() {
    const session = hdAdmReadSession();
    const loggedOut = document.getElementById('admAuthLoggedOut');
    const loggedIn = document.getElementById('admAuthLoggedIn');
    const who = document.getElementById('admAuthWho');
    const note = document.getElementById('admModeNote');
    const topBanner = document.getElementById('admLocalTopBanner');
    const quick = document.getElementById('admAuthQuick');

    if (loggedOut) loggedOut.hidden = !!session;
    if (loggedIn) loggedIn.hidden = !session;
    if (quick) quick.hidden = !!session;
    if (who && session) {
        who.textContent = session.displayName || session.email || 'Администратор';
    }
    if (note) {
        note.textContent = session
            ? 'Серверная сессия: документы и сводка читают /api/admin/kb.'
            : 'Локальный режим: данные в браузере. Войдите как администратор, чтобы работать с документами на сервере.';
    }
    if (topBanner) topBanner.hidden = !!session;
}

function hdAdmLogout() {
    hdAdmClearSession();
    hdAdmUpdateAuthUi();
    admToast('Вы вышли из серверной сессии администратора', { kind: 'info' });
    admRefresh();
}

function hdAdmWireLoginForm() {
    const form = document.getElementById('admLoginForm');
    const logoutBtn = document.getElementById('admLogoutBtn');
    const submit = document.getElementById('admLoginSubmit');
    const error = document.getElementById('admLoginError');

    if (form) {
        form.addEventListener('submit', function (event) {
            event.preventDefault();
            const email = String(document.getElementById('admLoginEmail').value || '').trim();
            const password = String(document.getElementById('admLoginPassword').value || '');
            if (!email || !password) {
                if (error) { error.textContent = 'Введите email и пароль'; error.hidden = false; }
                return;
            }
            if (submit) submit.disabled = true;
            if (error) error.hidden = true;
            hdAdmLogin(email, password).then(result => {
                if (submit) submit.disabled = false;
                if (!result.ok) {
                    if (error) { error.textContent = result.message || 'Не удалось войти'; error.hidden = false; }
                    return;
                }
                hdAdmUpdateAuthUi();
                admToast('Вход выполнен. Проверка документов читает сервер.', { kind: 'ok' });
                admRefresh();
            });
        });
    }

    if (logoutBtn) logoutBtn.addEventListener('click', hdAdmLogout);
}

/* ---------------------------------------------------- пометка локального режима */

function hdAdmLiveBanner() {
    return '<div class="adm-banner adm-banner--info">' +
        '<strong>Локальный экран</strong>' +
        '<span>Данные этого раздела хранятся в браузере (localStorage) и не связаны с серверной базой. ' +
        'Серверные данные — в «Проверке документов» и на «Сводке».</span></div>';
}

function hdAdmWrapLocalScreens() {
    const keys = ['documents', 'doc', 'cards', 'search', 'index', 'letters', 'letter', 'audit', 'settings'];
    keys.forEach(function (key) {
        const screen = admScreens[key];
        if (!screen || typeof screen.render !== 'function') return;
        const original = screen.render;
        screen.render = function (route) {
            let html = original.call(screen, route);
            if (hdAdmHasToken()) html = hdAdmLiveBanner() + html;
            return html;
        };
    });
}

/* ------------------------------------------- подмена экранов dashboard/review */

function hdAdmServerScreen(localScreen, serverRender, serverMount) {
    return {
        title: localScreen ? localScreen.title : '',
        sub: localScreen ? localScreen.sub : '',
        chrome: localScreen && localScreen.chrome ? localScreen.chrome : null,
        render: function (route) {
            if (!hdAdmHasToken()) {
                return localScreen && typeof localScreen.render === 'function'
                    ? localScreen.render(route)
                    : '';
            }
            return serverRender(route);
        },
        mount: function (route) {
            if (!hdAdmHasToken()) {
                if (localScreen && typeof localScreen.mount === 'function') localScreen.mount(route);
                return;
            }
            if (serverMount) serverMount(route);
        }
    };
}

/* --------------------------------------------------------------- запуск */

(function hdAdmBootServer() {
    const localDashboard = admScreens.dashboard;
    const localReview = admScreens.review;

    hdAdmWrapLocalScreens();

    admRegisterScreen('review', hdAdmServerScreen(localReview, hdAdmServerReviewRender, hdAdmServerReviewMount));
    admRegisterScreen('dashboard', hdAdmServerScreen(localDashboard, hdAdmServerDashboardRender, hdAdmServerDashboardMount));

    admRegisterActions({
        'live-approve': node => hdAdmLiveApprove(node.getAttribute('data-id')),
        'live-reject': node => hdAdmLiveReject(node.getAttribute('data-id')),
        'live-refresh': () => hdAdmLiveRefresh(),
        /* На узком экране форма входа спрятана за кнопкой «Меню»: быстрый
           переход открывает панель и ставит курсор в поле почты. */
        'auth-quick': function () {
            if (typeof admSetSidebar === 'function') admSetSidebar(true);
            const field = document.getElementById('admLoginEmail');
            if (field) { try { field.focus({ preventScroll: false }); } catch (error) { field.focus(); } }
        }
    });

    hdAdmWireLoginForm();
    hdAdmUpdateAuthUi();
})();
