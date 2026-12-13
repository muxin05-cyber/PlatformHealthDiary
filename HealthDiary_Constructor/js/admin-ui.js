/* admin-ui.js — оболочка админ-панели базы знаний.
   Отвечает за: утилиты рендера, иконки, тосты, модальное окно, реестр
   экранов и действий, hash-роутер, шапку и сводный экран.

   Слой намеренно не зависит от CANON-модулей конструктора (app-*.js):
   admin.html подключает только admin-store.js + admin-*.js. Поэтому здесь
   свои admToast, admEsc и т.д., а не hdToast из js/app-*.js.

   Контракт с экранами:
     admRegisterScreen('documents', {
         title: 'Документы',
         sub: 'Канонический текст, нарезка, пары «вопрос-ответ»',
         render(route) { return '<html строкой>'; },
         mount(route) { ... }   // необязательно: обработчики после вставки
     });
   Экраны возвращают HTML-строку и навешивают поведение через data-act
   в admRegisterActions({...}). */

/* ------------------------------------------------------------- утилиты */

function admQ(selector, scope) {
    return (scope || document).querySelector(selector);
}

function admQA(selector, scope) {
    return Array.prototype.slice.call((scope || document).querySelectorAll(selector));
}

function admEsc(value) {
    return String(value === null || value === undefined ? '' : value)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function admNum(value) {
    const number = Number(value);
    if (!isFinite(number)) return '0';
    return String(Math.round(number)).replace(/\B(?=(\d{3})+(?!\d))/g, '\u2009');
}

function admFmtBytes(value) {
    const bytes = Number(value) || 0;
    if (bytes < 1024) return bytes + ' Б';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(bytes < 10240 ? 1 : 0).replace('.', ',') + ' КБ';
    return (bytes / (1024 * 1024)).toFixed(1).replace('.', ',') + ' МБ';
}

const ADM_MONTHS = ['янв', 'фев', 'мар', 'апр', 'мая', 'июн', 'июл', 'авг', 'сен', 'окт', 'ноя', 'дек'];

function admDateParts(iso) {
    if (!iso) return null;
    const date = new Date(iso);
    if (isNaN(date.getTime())) return null;
    return date;
}

function admFmtDate(iso) {
    const date = admDateParts(iso);
    if (!date) return '—';
    const day = date.getDate();
    const month = ADM_MONTHS[date.getMonth()];
    const hours = String(date.getHours()).padStart(2, '0');
    const minutes = String(date.getMinutes()).padStart(2, '0');
    return day + ' ' + month + ', ' + hours + ':' + minutes;
}

function admFmtDateFull(iso) {
    const date = admDateParts(iso);
    if (!date) return '—';
    return admFmtDate(iso) + ' ' + date.getFullYear();
}

function admRel(iso) {
    const date = admDateParts(iso);
    if (!date) return '—';
    const diff = Date.now() - date.getTime();
    if (diff < 0) return 'только что';
    const minutes = Math.round(diff / 60000);
    if (minutes < 1) return 'только что';
    if (minutes < 60) return minutes + ' мин назад';
    const hours = Math.round(minutes / 60);
    if (hours < 24) return hours + ' ч назад';
    const days = Math.round(hours / 24);
    if (days === 1) return 'вчера';
    if (days < 30) return days + ' дн назад';
    return admFmtDate(iso);
}

function admPlural(count, one, few, many) {
    const number = Math.abs(Number(count)) % 100;
    const tail = number % 10;
    if (number > 10 && number < 20) return many;
    if (tail === 1) return one;
    if (tail >= 2 && tail <= 4) return few;
    return many;
}

/* -------------------------------------------------------------- иконки */

const ADM_ICONS = {
    plus: '<path d="M12 5v14M5 12h14"/>',
    check: '<path d="M4 12l5 5L20 6"/>',
    x: '<path d="M6 6l12 12M18 6L6 18"/>',
    eye: '<path d="M2 12s3.6-6 10-6 10 6 10 6-3.6 6-10 6S2 12 2 12z"/><circle cx="12" cy="12" r="2.6"/>',
    edit: '<path d="M4 20h4l10-10-4-4L4 16v4z"/><path d="M14 6l4 4"/>',
    copy: '<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M15 5H6a2 2 0 0 0-2 2v9"/>',
    download: '<path d="M12 4v11"/><path d="M7 12l5 5 5-5"/><path d="M5 20h14"/>',
    arrow: '<path d="M5 12h13"/><path d="M13 6l6 6-6 6"/>',
    alert: '<path d="M12 4l9 16H3l9-16z"/><path d="M12 10v4"/><path d="M12 17h.01"/>',
    clock: '<circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/>',
    split: '<path d="M12 4v6"/><path d="M12 10l-6 6v4"/><path d="M12 10l6 6v4"/>',
    merge: '<path d="M6 4v4l6 6 6-6V4"/><path d="M12 14v6"/>',
    search: '<circle cx="11" cy="11" r="6"/><path d="M16 16l4 4"/>',
    file: '<path d="M6 3h7l5 5v13H6z"/><path d="M13 3v5h5"/>',
    layers: '<path d="M12 3l9 5-9 5-9-5 9-5z"/><path d="M3 13l9 5 9-5"/>',
    send: '<path d="M4 12l16-8-6 16-3-6-7-2z"/>',
    refresh: '<path d="M20 12a8 8 0 1 1-3-6.2"/><path d="M20 4v5h-5"/>',
    shield: '<path d="M12 3l7 3v6c0 4-3 7-7 9-4-2-7-5-7-9V6l7-3z"/>',
    book: '<path d="M5 4h9a3 3 0 0 1 3 3v13H8a3 3 0 0 0-3 3z"/><path d="M17 7h2v16h-9"/>',
    pause: '<circle cx="12" cy="12" r="8"/><path d="M10 9v6M14 9v6"/>',
    play: '<circle cx="12" cy="12" r="8"/><path d="M10 9l6 3-6 3z"/>',
    mail: '<rect x="3" y="5" width="18" height="14" rx="2"/><path d="M3 7l9 6 9-6"/>',
    history: '<path d="M12 8v5l4 2"/><path d="M4 12a8 8 0 1 0 8-8 8 8 0 0 0-6.9 4"/><path d="M4 4v4h4"/>'
};

function admIcon(name, size) {
    const body = ADM_ICONS[name] || '';
    const dim = size || 16;
    return '<svg class="adm-ico" width="' + dim + '" height="' + dim + '" viewBox="0 0 24 24" fill="none" ' +
        'stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" ' +
        'aria-hidden="true" focusable="false">' + body + '</svg>';
}

/* --------------------------------------------------------------- чипы */

function admChip(label, tone) {
    return '<span class="adm-chip' + (tone ? ' is-' + tone : '') + '">' + admEsc(label) + '</span>';
}

function admStatusChip(status) {
    const meta = HD_ADM_STATUS[status] || { label: status, cls: 'muted' };
    return admChip(meta.label, meta.cls);
}

function admRightsChip(rights) {
    const meta = HD_ADM_RIGHTS[rights] || { label: rights, indexable: false };
    return admChip(meta.label, meta.indexable ? 'ok' : 'warn');
}

function admQaStateChip(state) {
    const map = {
        approved: ['Утверждена', 'ok'],
        draft: ['Черновик', 'info'],
        ambiguous: ['Конфликт', 'err'],
        disabled: ['Отключена', 'muted']
    };
    const meta = map[state] || [state, 'muted'];
    return admChip(meta[0], meta[1]);
}

/* -------------------------------------------------------------- тосты */

function admToast(message, options) {
    const host = document.getElementById('admToasts');
    if (!host) return;
    const opts = options || {};
    const node = document.createElement('div');
    node.className = 'adm-toast' + (opts.kind ? ' adm-toast--' + opts.kind : '');
    node.setAttribute('role', opts.kind === 'err' ? 'alert' : 'status');
    node.innerHTML = '<div class="adm-toast-body">' +
        (opts.title ? '<strong>' + admEsc(opts.title) + '</strong>' : '') +
        '<span>' + admEsc(message) + '</span></div>';
    host.appendChild(node);
    const life = opts.ms || (opts.kind === 'err' ? 7000 : 4200);
    setTimeout(() => {
        node.classList.add('is-out');
        setTimeout(() => node.remove(), 240);
    }, life);
}

function admCopy(text, okMessage) {
    const value = String(text || '');
    const done = () => admToast(okMessage || 'Скопировано в буфер обмена', { kind: 'ok' });
    if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(value).then(done).catch(() => admCopyFallback(value, done));
        return;
    }
    admCopyFallback(value, done);
}

function admCopyFallback(value, done) {
    const field = document.createElement('textarea');
    field.value = value;
    field.setAttribute('readonly', 'readonly');
    field.style.position = 'fixed';
    field.style.left = '-9999px';
    document.body.appendChild(field);
    field.select();
    let ok = false;
    try { ok = document.execCommand('copy'); } catch (error) { ok = false; }
    field.remove();
    if (ok) done();
    else admToast('Браузер не дал скопировать: выделите текст вручную', { kind: 'warn' });
}

function admDownload(name, content, mime) {
    const blob = new Blob([content], { type: mime || 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = name || 'healthdiary.txt';
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1500);
}

function admDownloadUrl(name, url) {
    const link = document.createElement('a');
    link.href = url;
    link.download = name || 'document';
    document.body.appendChild(link);
    link.click();
    link.remove();
}

/* ------------------------------------------------------ кэш файлов сессии */

/* Оригиналы файлов живут только в памяти вкладки: локальный режим не хранит
   файл в localStorage. После перезагрузки страницы остаётся канонический
   текст, и это честно подписано в просмотрщике. */
const admFileCache = {
    map: {},
    put(docId, file) {
        if (!docId || !file) return null;
        this.drop(docId);
        const entry = {
            url: URL.createObjectURL(file),
            name: file.name,
            mime: file.type || 'application/octet-stream',
            size: file.size || 0,
            at: Date.now()
        };
        this.map[docId] = entry;
        return entry;
    },
    get(docId) {
        return this.map[docId] || null;
    },
    drop(docId) {
        const entry = this.map[docId];
        if (!entry) return;
        try { URL.revokeObjectURL(entry.url); } catch (error) { /* уже отозван */ }
        delete this.map[docId];
    }
};

/* ------------------------------------------------------------- модалка */

const admModal = {
    current: null,
    lastFocus: null,
    bound: false,

    init() {
        if (this.bound) return;
        const overlay = document.getElementById('admModal');
        const form = document.getElementById('admModalForm');
        if (!overlay || !form) return;
        this.bound = true;
        form.addEventListener('submit', event => {
            event.preventDefault();
            this.submit();
        });
        overlay.addEventListener('mousedown', event => {
            if (event.target === overlay) this.close();
        });
        document.addEventListener('keydown', event => {
            if (event.key !== 'Escape') return;
            if (!this.isOpen()) return;
            event.preventDefault();
            this.close();
        });
        document.addEventListener('keydown', event => {
            if (event.key !== 'Tab') return;
            if (!this.isOpen()) return;
            this.trapFocus(event);
        });
    },

    isOpen() {
        const overlay = document.getElementById('admModal');
        return !!overlay && !overlay.hidden;
    },

    open(config) {
        this.init();
        const options = config || {};
        const overlay = document.getElementById('admModal');
        const panel = document.getElementById('admModalPanel');
        const body = document.getElementById('admModalBody');
        const title = document.getElementById('admModalTitle');
        const sub = document.getElementById('admModalSub');
        const submit = document.getElementById('admModalSubmit');
        if (!overlay || !panel || !body || !title || !submit) return;

        this.lastFocus = document.activeElement;
        this.current = options;
        title.textContent = options.title || 'Действие';
        sub.textContent = options.sub || '';
        sub.hidden = !options.sub;
        body.innerHTML = options.body || '';
        submit.textContent = options.submitLabel || 'Сохранить';
        submit.hidden = options.hideSubmit === true;
        submit.disabled = false;
        submit.className = 'adm-btn adm-btn--primary' + (options.submitLabel ? ' adm-btn--' + (options.submitKind || 'primary') : '');
        panel.classList.toggle('adm-modal--wide', !!options.wide);
        panel.classList.toggle('adm-modal--narrow', !!options.narrow);
        this.clearError();
        overlay.hidden = false;
        document.body.classList.add('adm-locked');
        if (typeof options.onMount === 'function') {
            try { options.onMount(body); } catch (error) { console.error(error); }
        }
        const focusable = body.querySelector('input:not([type="hidden"]), textarea, select, button');
        const target = focusable || (options.hideSubmit ? panel : submit);
        setTimeout(() => { try { target.focus({ preventScroll: true }); } catch (error) { target.focus(); } }, 30);
    },

    error(message) {
        const host = document.getElementById('admModalError');
        if (!host) return;
        host.textContent = message || '';
        host.hidden = !message;
    },

    clearError() {
        const host = document.getElementById('admModalError');
        if (!host) return;
        host.textContent = '';
        host.hidden = true;
    },

    submit() {
        if (!this.current) return;
        const form = document.getElementById('admModalForm');
        if (!form) return;
        const data = new FormData(form);
        const submit = document.getElementById('admModalSubmit');
        const handler = this.current.onSubmit;
        let result;
        if (typeof handler === 'function') {
            submit.disabled = true;
            try {
                result = handler(data, form);
            } catch (error) {
                console.error(error);
                result = { ok: false, message: 'Внутренняя ошибка формы: ' + error.message };
            }
            submit.disabled = false;
        }
        this.settle(result);
    },

    /* Правила: false — оставить окно открытым, строка — закрыть и показать
       тост, {ok:false,message} — ошибка у формы, остальное — успех. */
    settle(result) {
        if (result === false) return;
        if (result === undefined || result === true) { this.close(); return; }
        if (typeof result === 'string') { this.close(); admToast(result, { kind: 'ok' }); return; }
        if (result && result.ok === false) {
            this.error(result.message || 'Не удалось выполнить действие');
            return;
        }
        this.close();
        if (result && result.message) admToast(result.message, { kind: 'ok' });
    },

    close() {
        const overlay = document.getElementById('admModal');
        if (!overlay || overlay.hidden) return;
        overlay.hidden = true;
        document.body.classList.remove('adm-locked');
        this.current = null;
        const body = document.getElementById('admModalBody');
        if (body) body.innerHTML = '';
        this.clearError();
        if (this.lastFocus && typeof this.lastFocus.focus === 'function') {
            try { this.lastFocus.focus({ preventScroll: true }); } catch (error) { /* узел исчез */ }
        }
        this.lastFocus = null;
    },

    trapFocus(event) {
        const panel = document.getElementById('admModalPanel');
        if (!panel) return;
        const items = admQA('a[href], button:not([disabled]):not([hidden]), input:not([type="hidden"]):not([disabled]), select, textarea, [tabindex]:not([tabindex="-1"])', panel)
            .filter(node => node.offsetParent !== null || node === document.activeElement);
        if (!items.length) return;
        const first = items[0];
        const last = items[items.length - 1];
        if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
        }
    }
};

/* ------------------------------------------------- реестр экранов/действий */

const admScreens = {};
const admActions = {};

function admRegisterScreen(key, screen) {
    if (!key || !screen) return;
    admScreens[key] = screen;
}

function admRegisterActions(map) {
    Object.keys(map || {}).forEach(name => { admActions[name] = map[name]; });
}

function admRunAction(name, node, event) {
    const handler = admActions[name];
    if (typeof handler !== 'function') return false;
    handler(node, event);
    return true;
}

function admHandleClick(event) {
    const node = event.target.closest ? event.target.closest('[data-act]') : null;
    if (!node) return;
    const act = node.getAttribute('data-act');
    if (!act) return;
    if (!admActions[act]) return;
    if (node.tagName === 'A' && node.getAttribute('href') === '#') event.preventDefault();
    event.preventDefault();
    admRunAction(act, node, event);
}

/* ------------------------------------------------------------- роутер */

const ADM_NAV_OF = {
    dashboard: 'dashboard',
    documents: 'documents',
    doc: 'documents',
    review: 'review',
    cards: 'cards',
    search: 'search',
    index: 'index',
    letters: 'letters',
    letter: 'letters',
    audit: 'audit',
    settings: 'settings'
};

const ADM_DEFAULT_ROUTE = 'dashboard';

function admParseQuery(raw) {
    const out = {};
    String(raw || '').split('&').forEach(chunk => {
        if (!chunk) return;
        const parts = chunk.split('=');
        const key = decodeURIComponent(parts[0] || '');
        if (!key) return;
        out[key] = decodeURIComponent((parts.slice(1).join('=') || '').replace(/\+/g, ' '));
    });
    return out;
}

function admRoute() {
    const hash = String(location.hash || '').replace(/^#\/?/, '');
    const split = hash.split('?');
    const segments = split[0].split('/').filter(Boolean);
    return {
        key: segments[0] || ADM_DEFAULT_ROUTE,
        id: segments[1] || '',
        tab: segments[2] || '',
        query: admParseQuery(split[1] || ''),
        hash: hash
    };
}

function admGo(hash) {
    let target = String(hash || '').trim();
    if (!target) target = '#/' + ADM_DEFAULT_ROUTE;
    if (target.charAt(0) !== '#') target = '#/' + target.replace(/^\/+/, '');
    if (location.hash === target) {
        admPaint({ force: true });
        return;
    }
    location.hash = target;
}

let admLastScroll = 0;
let admLastKey = '';

function admPaintFatal(error) {
    const view = document.getElementById('admView');
    if (!view) return;
    console.error(error);
    view.innerHTML = '<div class="adm-stack"><section class="adm-card adm-card--pad">' +
        '<p class="adm-kicker">Сбой рендера</p>' +
        '<h2 class="adm-h2">Экран не отрисовался</h2>' +
        '<p class="adm-muted">' + admEsc(error && error.message ? error.message : String(error)) + '</p>' +
        '<button type="button" class="adm-btn" data-act="route" data-to="#/dashboard">К сводке</button>' +
        '</section></div>';
}

function admPaint(options) {
    const view = document.getElementById('admView');
    if (!view) return;
    const opts = options || {};
    const route = admRoute();
    const screen = admScreens[route.key] || null;
    if (!screen) {
        view.innerHTML = '<div class="adm-stack"><section class="adm-card adm-card--pad">' +
            '<p class="adm-kicker">Маршрут</p>' +
            '<h2 class="adm-h2">Экран «' + admEsc(route.key) + '» не подключён</h2>' +
            '<p class="adm-muted">Доступные экраны: ' + admEsc(Object.keys(admScreens).join(', ') || 'нет') + '.</p>' +
            '<button type="button" class="adm-btn" data-act="route" data-to="#/dashboard">К сводке</button>' +
            '</section></div>';
        admPaintChrome(route, { title: 'Экран не найден', sub: 'Проверьте адрес' }, true);
        return;
    }

    const changed = route.key !== admLastKey;
    if (!changed) admLastScroll = window.scrollY;
    const active = document.activeElement;
    const focusId = active && active.id ? active.id : '';

    let markup = '';
    try {
        markup = screen.render(route) || '';
    } catch (error) {
        admPaintFatal(error);
        return;
    }
    view.innerHTML = markup;

    if (typeof screen.mount === 'function') {
        try {
            screen.mount(route);
        } catch (error) {
            console.error(error);
            admToast('Экран отрисован не полностью: ' + error.message, { kind: 'err' });
        }
    }

    const chrome = admChromeFor(route, screen);
    admPaintChrome(route, chrome, false);

    if (opts.reset || changed) {
        window.scrollTo(0, 0);
        view.focus({ preventScroll: true });
    } else if (typeof opts.scrollTo === 'number') {
        window.scrollTo(0, opts.scrollTo);
    } else {
        window.scrollTo(0, admLastScroll);
    }
    admLastKey = route.key;

    if (focusId) {
        const again = document.getElementById(focusId);
        if (again) {
            try { again.focus({ preventScroll: true }); } catch (error) { /* не фокусируется */ }
        }
    }
}

function admRefresh() {
    admPaint({});
}

function admChromeFor(route, screen) {
    if (typeof screen.chrome === 'function') {
        try { return screen.chrome(route) || {}; } catch (error) { console.error(error); }
    }
    return {
        title: typeof screen.title === 'function' ? screen.title(route) : (screen.title || ''),
        sub: typeof screen.sub === 'function' ? screen.sub(route) : (screen.sub || '')
    };
}

function admPaintChrome(route, chrome, missing) {
    const titleEl = document.getElementById('admTitle');
    const subEl = document.getElementById('admSub');
    const title = chrome.title || 'Админ-панель';
    if (titleEl) titleEl.textContent = title;
    if (subEl) {
        subEl.textContent = chrome.sub || '';
        subEl.hidden = !chrome.sub;
    }
    document.title = title + ' · Админ-панель HealthDiary';

    const navKey = ADM_NAV_OF[route.key] || '';
    admQA('.adm-nav-btn').forEach(button => {
        const to = String(button.getAttribute('data-to') || '');
        const key = ADM_NAV_OF[String(to).replace(/^#\/?/, '').split('/')[0]] || '';
        const active = !!navKey && key === navKey;
        button.classList.toggle('is-active', active);
        if (active) button.setAttribute('aria-current', 'page');
        else button.removeAttribute('aria-current');
    });

    const counts = hdAdm.state ? hdAdmCounts() : null;
    const letterQueue = hdAdm.state ? hdAdm.state.letters.filter(item => item.status === 'queued').length : 0;
    const navCounts = { review: counts ? counts.pending : 0, documents: counts ? counts.documents : 0, letters: letterQueue };
    admQA('[data-nav-count]').forEach(node => {
        const value = navCounts[node.getAttribute('data-nav-count')];
        const number = Number(value) || 0;
        node.textContent = number ? String(number) : '';
        node.hidden = !number;
    });

    const topReview = document.getElementById('admTopReview');
    if (topReview) {
        const pending = counts ? counts.pending : 0;
        topReview.hidden = !pending;
        topReview.innerHTML = admIcon('clock') + '<span>Очередь: ' + pending + '</span>';
    }

    const topPublish = document.getElementById('admTopPublish');
    if (topPublish) {
        const unpublished = counts ? counts.unpublished : 0;
        topPublish.hidden = !unpublished || route.key === 'index';
        topPublish.innerHTML = admIcon('layers') + '<span>Опубликовать ' + unpublished + '</span>';
    }

    if (missing) {
        admQA('.adm-nav-btn').forEach(button => button.classList.remove('is-active'));
    }
}

/* ------------------------------------------------------- горячие клавиши */

function admIsTyping() {
    const node = document.activeElement;
    if (!node) return false;
    const tag = node.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
    return !!node.isContentEditable;
}

function admRowList() {
    return admQA('#admView [data-nav-row]');
}

function admSelectRow(row, scroll) {
    admQA('#admView [data-nav-row]').forEach(node => node.classList.remove('is-selected'));
    if (!row) return;
    row.classList.add('is-selected');
    if (scroll !== false) row.scrollIntoView({ block: 'nearest' });
}

function admMoveSelection(direction) {
    const rows = admRowList();
    if (!rows.length) return;
    let index = rows.findIndex(row => row.classList.contains('is-selected'));
    if (index < 0) index = direction > 0 ? -1 : rows.length;
    let next = index + direction;
    if (next < 0) next = 0;
    if (next >= rows.length) next = rows.length - 1;
    admSelectRow(rows[next]);
}

function admSelectedRow() {
    return admQ('#admView [data-nav-row].is-selected');
}

function admHandleKeys(event) {
    if (event.defaultPrevented) return;
    if (event.ctrlKey || event.metaKey || event.altKey) return;
    if (admModal.isOpen()) return;
    if (event.key === 'Escape' && document.querySelector('.adm-shell.is-side-open')) {
        admCloseSidebar();
        return;
    }
    if (admIsTyping()) return;
    const key = String(event.key || '').toLowerCase();
    if (key === 'j' || key === 'о') {
        event.preventDefault();
        admMoveSelection(1);
        return;
    }
    if (key === 'k' || key === 'л') {
        event.preventDefault();
        admMoveSelection(-1);
        return;
    }
    const row = admSelectedRow();
    if (!row) return;
    if (key === 'a' || key === 'ф') {
        const approve = row.querySelector('[data-act="review-approve-open"], [data-row-approve]');
        if (!approve) return;
        event.preventDefault();
        approve.click();
        return;
    }
    if (key === 'r' || key === 'к') {
        const reject = row.querySelector('[data-act="review-reject-open"], [data-row-reject]');
        if (!reject) return;
        event.preventDefault();
        reject.click();
    }
}

/* ------------------------------------------------------------- сводка */

function admStatCard(config) {
    const href = config.href || '';
    const tag = href ? 'a' : 'div';
    const cls = 'adm-stat' + (config.tone ? ' is-' + config.tone : '') + (href ? ' adm-stat--link' : '');
    return '<' + tag + ' class="' + cls + '"' + (href ? ' href="' + admEsc(href) + '"' : '') + '>' +
        '<span class="adm-stat-value">' + admEsc(config.value) + '</span>' +
        '<span class="adm-stat-label">' + admEsc(config.label) + '</span>' +
        (config.note ? '<span class="adm-stat-note">' + admEsc(config.note) + '</span>' : '') +
        '</' + tag + '>';
}

function admDashboardScreen(route) {
    const state = hdAdm.state;
    const counts = hdAdmCounts();
    const attention = hdAdmAttention();
    const diff = hdAdmDraftDiff();
    const snapshot = hdAdmCurrentSnapshot();
    const emptyBase = !state.documents.length && !state.cards.length;

    const byStatus = {};
    state.documents.forEach(doc => { byStatus[doc.status] = (byStatus[doc.status] || 0) + 1; });
    const statusOrder = ['uploaded', 'chunked', 'indexed', 'rejected', 'failed', 'archived'];
    const statusMax = Math.max.apply(null, [1].concat(statusOrder.map(key => byStatus[key] || 0)));

    const statusRows = statusOrder.map(key => {
        const meta = HD_ADM_STATUS[key];
        const count = byStatus[key] || 0;
        const width = Math.round((count / statusMax) * 100);
        return '<a class="adm-funnel-row" href="#/documents?status=' + key + '">' +
            '<span class="adm-funnel-label">' + admChip(meta.label, meta.cls) + '</span>' +
            '<span class="adm-bar"><span style="width:' + width + '%"></span></span>' +
            '<span class="adm-funnel-count">' + count + '</span>' +
            '</a>';
    }).join('');

    const attentionHtml = attention.length
        ? attention.slice(0, 5).map(item => {
            const tone = item.level === 'error' ? 'err' : (item.level === 'warn' ? 'warn' : 'info');
            return '<a class="adm-attn" href="' + admEsc(item.route) + '">' +
                '<span class="adm-attn-dot is-' + tone + '"></span>' +
                '<span class="adm-attn-body">' +
                '<span class="adm-attn-title">' + admEsc(item.title) + '</span>' +
                '<span class="adm-attn-detail">' + admEsc(item.detail) + '</span>' +
                '</span>' +
                '<span class="adm-attn-go">' + admEsc(item.action) + admIcon('arrow', 14) + '</span>' +
                '</a>';
        }).join('')
        : (emptyBase
            ? '<div class="adm-empty"><p class="adm-strong">Пока ничего не требует внимания</p>' +
            '<p class="adm-muted">Здесь появятся заявки на проверку, конфликты диапазонов и документы, ' +
            'у которых не извлёкся текст, — сразу после загрузки.</p></div>'
            : '<div class="adm-empty"><p class="adm-strong">Всё разобрано</p>' +
            '<p class="adm-muted">Очередь проверки пуста, конфликтов диапазонов нет, индекс опубликован.</p></div>');

    const recent = state.documents
        .slice()
        .sort((a, b) => new Date(b.submittedAt || 0) - new Date(a.submittedAt || 0))
        .slice(0, 5)
        .map(doc => '<a class="adm-list-item" href="#/doc/' + admEsc(doc.id) + '/view">' +
            '<span class="adm-list-main">' +
            '<span class="adm-strong">' + admEsc(doc.title) + '</span>' +
            '<span class="adm-small adm-muted">' + admEsc(hdAdmSurveyTitle(doc.surveyId)) + ' · ' +
            admEsc(admRel(doc.submittedAt)) + ' · ' + admEsc(doc.submittedBy.name) + '</span>' +
            '</span>' +
            '<span class="adm-list-side">' + admStatusChip(doc.status) + '</span>' +
            '</a>')
        .join('');

    const recentEmpty = '<div class="adm-empty">' +
        '<p class="adm-strong">Документов пока нет</p>' +
        '<p class="adm-muted">Загрузите первый документ врача кнопкой «Добавить документ»: ' +
        'он попадёт в очередь проверки, и только после подключения и публикации начнёт участвовать в поиске.</p>' +
        '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="doc-upload-open">' +
        admIcon('plus', 14) + '<span>Добавить документ</span></button></div>';

    const auditEmpty = '<div class="adm-empty">' +
        '<p class="adm-strong">Журнал пуст</p>' +
        '<p class="adm-muted">Записи появятся после первого действия: загрузки документа, решения по заявке, ' +
        'правки текста или публикации индекса.</p></div>';

    const auditHtml = state.audit.slice(0, 7).map(entry => {
        const label = HD_ADM_AUDIT_LABELS[entry.action] || entry.action;
        return '<div class="adm-tl-item">' +
            '<span class="adm-tl-time">' + admEsc(admRel(entry.at)) + '</span>' +
            '<span class="adm-tl-body">' +
            '<span class="adm-strong">' + admEsc(label) + '</span>' +
            '<span class="adm-small adm-muted">' + admEsc(entry.actor) + ' · ' + admEsc(entry.details || '') + '</span>' +
            '</span>' +
            '</div>';
    }).join('');

    const snapshotLine = snapshot
        ? 'Снимок v' + snapshot.version + ' · ' + admEsc(admFmtDate(snapshot.at)) +
        ' · ' + admNum(snapshot.counts.chunks) + ' ' + admPlural(snapshot.counts.chunks, 'чанк', 'чанка', 'чанков') +
        ' · ' + admNum(snapshot.counts.qa) + ' ' + admPlural(snapshot.counts.qa, 'пара', 'пары', 'пар')
        : 'Снимок ещё не публиковался: поиск работает по черновику.';

    const diffTone = diff.total > 0 ? 'warn' : (emptyBase ? 'info' : 'ok');
    const diffTitle = diff.total > 0
        ? 'Есть неопубликованные изменения'
        : (emptyBase ? 'Индекс ещё не публиковался' : 'Опубликованный индекс совпадает с черновиком');
    const diffDetail = diff.total > 0
        ? (diff.added ? '+' + diff.added + ' ' + admPlural(diff.added, 'чанк', 'чанка', 'чанков') + ' ' : '') +
        (diff.changed ? '~' + diff.changed + ' ' + admPlural(diff.changed, 'правка', 'правки', 'правок') + ' ' : '') +
        (diff.removed ? '−' + diff.removed + ' ' + admPlural(diff.removed, 'чанк', 'чанка', 'чанков') + ' ' : '') +
        (diff.qaAdded ? '+' + diff.qaAdded + ' ' + admPlural(diff.qaAdded, 'пара', 'пары', 'пар') + ' ' : '') +
        (diff.qaChanged ? '~' + diff.qaChanged + ' ' + admPlural(diff.qaChanged, 'пара', 'пары', 'пар') + ' ' : '') +
        (diff.cardsChanged ? '~карточки методик ' : '')
        : (emptyBase
            ? 'Загрузите первый документ и подтвердите права: после подключения его чанки попадут в снимок.'
            : 'Публиковать нечего. Правки появятся здесь сразу после сохранения.');
    const diffActions = emptyBase
        ? '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="doc-upload-open">' +
        admIcon('plus', 14) + '<span>Добавить документ</span></button>' +
        '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/documents">К документам</a>'
        : (diff.total > 0
            ? '<button type="button" class="adm-btn adm-btn--primary adm-btn--sm" data-act="index-publish-open">' +
            'Опубликовать</button>' +
            '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/index">История снимков</a>'
            : '<a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/index">История снимков</a>');

    const killBanner = state.killSwitches.length
        ? '<div class="adm-banner adm-banner--warn">' +
        '<strong>Снято с выдачи: ' + state.killSwitches.length + '</strong>' +
        '<span>' + admEsc(state.killSwitches.map(item => item.code).join(', ')) +
        '. Методика остаётся в снимке, но поиск её не отдаёт.</span>' +
        '<a class="adm-btn adm-btn--sm" href="#/cards">Открыть карточки</a>' +
        '</div>'
        : '';

    const greeting = state.me || { name: 'Администратор' };

    return '<div class="adm-stack">' +
        '<section class="adm-card adm-card--pad adm-intro">' +
        '<p class="adm-kicker">Локальный режим · данные в браузере</p>' +
        '<h2 class="adm-h2">База знаний под ручным управлением</h2>' +
        '<p class="adm-lead">Заявки врачей проходят проверку до попадания в RAG: права на источник, ' +
        'канонический текст, нарезка на чанки, пары «вопрос-ответ» и публикация снимка индекса. ' +
        'Без серверной сессии документы и снимки хранятся в localStorage этой вкладки; вход в боковой ' +
        'панели подключает серверные документы из <code class="adm-code">/api/admin/kb</code>.</p>' +
        '<div class="adm-row adm-row--wrap">' +
        '<button type="button" class="adm-btn adm-btn--primary" data-act="doc-upload-open">' +
        admIcon('plus') + '<span>Добавить документ</span></button>' +
        '<a class="adm-btn" href="#/review">' + admIcon('clock') + '<span>Очередь проверки' +
        (counts.pending ? ' · ' + counts.pending : '') + '</span></a>' +
        '<a class="adm-btn" href="#/search">' + admIcon('search') + '<span>Проверить поиск</span></a>' +
        '<a class="adm-btn adm-btn--ghost" href="#/index">' + admIcon('layers') + '<span>Снимки индекса</span></a>' +
        '</div>' +
        '<p class="adm-small adm-muted">Решения записываются в журнал от имени «' + admEsc(greeting.name) + '». ' +
        'Жёсткое правило: семантическую правку медицинского текста не утверждает один человек.</p>' +
        '</section>' +
        killBanner +
        '<section class="adm-stats">' +
        admStatCard({ value: counts.pending, label: 'Ждут решения', note: 'заявки врачей', tone: counts.pending ? 'alert' : '', href: '#/review' }) +
        admStatCard({ value: counts.indexed, label: 'В RAG', note: 'участвуют в поиске', tone: 'ok', href: '#/documents?status=indexed' }) +
        admStatCard({ value: admNum(counts.chunks), label: 'Чанков', note: 'активные куски текста', href: '#/documents' }) +
        admStatCard({ value: counts.qa ? counts.qaApproved + ' / ' + counts.qa : 0, label: 'Пары Q&A', note: 'утверждено / всего', href: '#/cards' }) +
        admStatCard({ value: counts.failed, label: 'Не разобрались', note: 'нет текстового слоя', tone: counts.failed ? 'alert' : '', href: '#/documents?status=failed' }) +
        admStatCard({ value: counts.unpublished, label: 'Не опубликовано', note: 'ждут снимка', tone: counts.unpublished ? 'alert' : '', href: '#/index' }) +
        '</section>' +
        '<div class="adm-grid--2">' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><div><h3 class="adm-h3">Требует внимания</h3>' +
        '<p class="adm-small adm-muted">Порядок: сначала то, что мешает врачу и пациенту</p></div>' +
        (attention.length ? '<span class="adm-tag">' + attention.length + '</span>' : '') +
        '</div>' +
        '<div class="adm-card-body adm-attn-list">' + attentionHtml + '</div>' +
        (attention.length > 5 ? '<div class="adm-card-foot"><a class="adm-btn adm-btn--ghost adm-btn--sm" href="#/review">' +
            'Ещё ' + (attention.length - 5) + ' в очереди</a></div>' : '') +
        '</section>' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><h3 class="adm-h3">Конвейер документов</h3>' +
        '<a class="adm-small adm-link" href="#/documents">Все документы</a></div>' +
        '<div class="adm-card-body adm-stack adm-stack--tight">' +
        '<div class="adm-funnel">' + statusRows + '</div>' +
        '<div class="adm-divider"></div>' +
        '<div class="adm-banner adm-banner--' + diffTone + '">' +
        '<strong>' + admEsc(diffTitle) + '</strong>' +
        '<span>' + admEsc(diffDetail) + '</span>' +
        '<div class="adm-row adm-row--wrap">' + diffActions + '</div>' +
        '</div>' +
        '<p class="adm-small adm-muted">' + snapshotLine + '</p>' +
        '</div>' +
        '</section>' +
        '</div>' +
        '<div class="adm-grid--2">' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><h3 class="adm-h3">Последние заявки</h3>' +
        '<a class="adm-small adm-link" href="#/documents">Открыть список</a></div>' +
        '<div class="adm-card-body' + (recent ? ' adm-list' : '') + '">' + (recent || recentEmpty) + '</div>' +
        '</section>' +
        '<section class="adm-card">' +
        '<div class="adm-card-head"><h3 class="adm-h3">Журнал действий</h3>' +
        '<a class="adm-small adm-link" href="#/audit">Полный журнал</a></div>' +
        '<div class="adm-card-body">' + (auditHtml
            ? '<div class="adm-timeline">' + auditHtml + '</div>'
            : auditEmpty) + '</div>' +
        '</section>' +
        '</div>' +
        '</div>';
}

admRegisterScreen('dashboard', {
    title: 'Сводка',
    sub: 'Состояние базы знаний и ближайшие действия',
    render: admDashboardScreen
});

/* --------------------------------------------------------------- запуск */

/* Сворачиваемый сайдбар: на узком экране навигация и форма входа прячутся за
   кнопкой «Меню», чтобы содержимое страницы было видно сразу. На широком
   экране класс ни на что не влияет. */
function admSetSidebar(open) {
    const shell = document.querySelector('.adm-shell');
    const toggle = document.getElementById('admSideToggle');
    if (!shell) return;
    shell.classList.toggle('is-side-open', !!open);
    if (toggle) {
        toggle.setAttribute('aria-expanded', open ? 'true' : 'false');
        const label = toggle.querySelector('.adm-side-toggle-label');
        if (label) label.textContent = open ? 'Свернуть' : 'Меню';
    }
}

function admCloseSidebar() {
    admSetSidebar(false);
}

const ADM_ROUTE_ACTIONS = {
    'route': node => {
        const to = node.getAttribute('data-to') || ('#/' + ADM_DEFAULT_ROUTE);
        if (admModal.isOpen()) admModal.close();
        admCloseSidebar();
        admGo(to);
    },
    'modal-close': () => admModal.close(),
    'sidebar-toggle': node => {
        const shell = document.querySelector('.adm-shell');
        if (!shell) return;
        admSetSidebar(!shell.classList.contains('is-side-open'));
    }
};

function admBoot() {
    const view = document.getElementById('admView');
    if (!view) return;
    if (typeof hdAdmLoad !== 'function') {
        view.innerHTML = '<div class="adm-stack"><section class="adm-card adm-card--pad">' +
            '<h2 class="adm-h2">Слой данных не подключён</h2>' +
            '<p class="adm-muted">На странице нет js/admin-store.js — админ-панель не может прочитать базу знаний.</p>' +
            '</section></div>';
        return;
    }
    hdAdmLoad();
    admModal.init();
    admRegisterActions(ADM_ROUTE_ACTIONS);
    document.addEventListener('click', admHandleClick);
    document.addEventListener('keydown', admHandleKeys);
    window.addEventListener('hashchange', () => {
        admCloseSidebar();
        admPaint({});
    });
    if (!location.hash) {
        location.replace('#/' + ADM_DEFAULT_ROUTE);
    }
    admPaint({ reset: true, force: true });
    if (hdAdm.storageError) {
        admToast(hdAdm.storageError, { kind: 'warn', title: 'Только на эту вкладку', ms: 9000 });
    }
}

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', admBoot);
} else {
    admBoot();
}
