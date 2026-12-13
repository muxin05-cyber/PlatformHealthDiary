/* Headless-стенд v291: динамика по вопросу и «Анализ от ИИ» в кабинете аналитика.

   Проверяется ровно тот экран, который смотрит врач: analytics.html →
   карточка пациента → опрос (заголовок «Базовый ежедневный опросник», кнопки
   «← К пациенту», «Провести опрос», «Назначить опрос», «Заметка»).

   Headless Chrome + CDP, без Puppeteer и node_modules — тот же приём, что у
   tools/analytics-completion-check.mjs: скрипт сам поднимает http-сервер на
   свободном порту и подменяет /api/**.

   Что проверяется (v291):
     0. Разбор привязан к пациенту: клик в карточке делает ровно один
        POST /api/analytics/surveys/{id}/ai-analysis?patientId={id} с id из
        карточки, окно подписано «по пациенту: Иван Петров» (без почты).
        Вызов без patientId (старые данные/другой экран) идёт прежним общим
        запросом без query и подписан «по всем пациентам»; 403 и 404 — текст
        в окне, без JS-ошибок.
     1. «Анализ от ИИ» — кнопка последней в ряду .hd-survey-actions (v289),
        а не у заголовка; до клика ни одного POST, один клик — ровно один
        POST; панель показывает summary, patterns/correlations/caveats и
        предупреждение «Это подсказка, не диагноз». Кнопка не видна без роли
        врача.
     2. Ответ ИИ, пришедший JSON-строкой внутри summary/markdown, разворачивается
        в секции; сырые `{` и `"summary":` в панель не попадают.
     3. Тип графика под тип вопроса: yesno — линия доли «Да» в % (ось 0–100 %);
        choice — 100 % stacked bars (каждый столбик доводит сумму до 100 %);
        multiple — stacked bars по количеству (столбики разной высоты, ось без %);
        likert — линия среднего + полоса разброса (25–75 %); scale — линия
        среднего без полосы; text — столбики числа ответов.
     4. Диапазон подобран по данным: у yesno данные только в середине окна, и
        первый/последний день с ответами стоят примерно на 10 % и 90 % ширины
        графика (окно уже запрошенных 30 дней), а под графиком есть подпись
        «Период подобран по данным: дд.мм–дд.мм».
     5. Клик по маленькому графику открывает модальное окно по центру:
        role=dialog, aria-modal, заголовок вопроса, тот же переключатель 7/30,
        легенда, область графика 420 px (900 px шириной) на десктопе и
        92vw×60vh на 390 px; закрытие — крестик, клик мимо, Esc; фокус-трап;
        drag не открывает окно, tap открывает; открытие не делает лишних запросов.
     6. Состояния ИИ: 503 «ИИ не настроен», 403 «Нет доступа», сеть и пустой
        ответ — без JS-ошибок. Пустой ответ и ответ из одной пунктуации — «Не
        удалось разобрать ответ ИИ — попробуйте ещё раз», а не «Сводка: — , .».
     7. Какой идентификатор уходит: вопрос с questionCode идёт по коду; код
        старой версии отвечает 404 и клиент пробует UUID вопроса прохождения.
        Вопрос без идентификаторов не запрашивается. Ошибка эндпоинта — «Нет
        данных за период» + «Повторить», пустой ответ — тот же текст без кнопки.
     8. Процентов заполненности в DOM нет (v288), 390 px — без горизонтального
        скролла.

   Скриншоты: docs/audit-v291/ (1440 и 390, тёмная тема).

   Запуск: node tools/analytics-dynamics-ai-check.mjs
   Переменные окружения: HD_CHROME, HD_CDP_PORT. Управление моками:
   GET /__control?ai=ok|json|jsonmd|broken|503|403|404|net|empty|blank|punct&dyn=ok|503[&reset=1],
   журнал — GET /__requests (в нём же aiCalls с patientId каждого POST). */

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.join(here, '..');
const projectRoot = path.join(repoRoot, 'HealthDiary_Constructor');
const auditDir = path.join(repoRoot, 'docs', 'audit-v291');
const CHROME = process.env.HD_CHROME || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';
const CDP_PORT = Number(process.env.HD_CDP_PORT || 9342);

const TEMPLATE_ID = '11111111-1111-4111-8111-111111111111';
const PATIENT_ID = '22222222-2222-4222-8222-222222222222';
const INSTANCE_A = 'aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa';
const INSTANCE_B = 'bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/* UUID вопроса прохождения (survey_instance_questions.id) — так же, как его
   отдаёт сервер: суффикс кодирует вид вопроса, чтобы мок отвечал по нему. */
function siqId(instance, index) {
    return instance.slice(0, 8) + '-7777-4777-8777-' + String(index).padStart(12, '0');
}

const MIME = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json; charset=utf-8',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.jpg': 'image/jpeg',
    '.jpeg': 'image/jpeg',
    '.webp': 'image/webp',
    '.ico': 'image/x-icon',
    '.woff': 'font/woff',
    '.woff2': 'font/woff2',
    '.ttf': 'font/ttf'
};

/* ── Моки ─────────────────────────────────────────────────────────── */

const mock = {
    ai: 'ok',
    dynamics: 'ok',
    requests: [],
    aiPosts: 0,
    /* v291: каждый POST ИИ отдельной записью — проверяем patientId, который
       ушёл из карточки (или его отсутствие в общем разборе). */
    aiCalls: []
};

const pad = (value) => String(value).padStart(2, '0');
function isoDay(offsetFromEnd, days) {
    const base = new Date(Date.UTC(2026, 10, 29)); /* 29.11.2026 — конец периода */
    base.setUTCDate(base.getUTCDate() - (days - 1 - offsetFromEnd));
    return `${base.getUTCFullYear()}-${pad(base.getUTCMonth() + 1)}-${pad(base.getUTCDate())}`;
}

function bucketsFor(kind, days) {
    const buckets = [];
    for (let index = 0; index < days; index += 1) {
        const date = isoDay(index, days);
        if (kind === 'empty') {
            /* Код вопроса есть, но ответов за период нет: график покажет
               пустое состояние, а не нулевую линию. */
            buckets.push({ date, answers: 0, average: null });
        } else if (kind === 'scale') {
            const empty = index === 3 || index === days - 4;
            buckets.push({ date, answers: empty ? 0 : 2 + (index % 3), average: empty ? null : 4.5 + (index % 4) });
        } else {
            buckets.push({ date, answers: index % 4 === 1 ? 0 : 1 + (index % 3), average: null });
        }
    }
    return buckets;
}
function seriesFor(labels, days, seed) {
    return labels.map((label, labelIndex) => ({
        label,
        points: Array.from({ length: days }, (_, index) => ({
            date: isoDay(index, days),
            /* Первый вариант отмечен каждый день — у графика есть столбик на
               каждый день периода; остальные — через пропуски. */
            count: labelIndex > 0 && (index + labelIndex + seed) % (labelIndex + 1) === 0
                ? 0
                : 1 + ((index + labelIndex) % 2)
        }))
    }));
}
/* Серии по функции счётчика: так мок задаёт «где в окне есть данные». */
function seriesFromCounts(labels, countFor, days) {
    return labels.map((label, labelIndex) => ({
        label,
        points: Array.from({ length: days }, (_, index) => ({
            date: isoDay(index, days),
            count: Math.max(0, Math.round(countFor(labelIndex, index) || 0))
        }))
    }));
}
function sumBuckets(series, days, respondentShare) {
    const buckets = [];
    for (let index = 0; index < days; index += 1) {
        let total = 0;
        series.forEach((item) => {
            const point = item.points[index];
            total += Number(point && point.count) || 0;
        });
        const answers = respondentShare ? Math.max(total ? 1 : 0, Math.round(total * respondentShare)) : total;
        buckets.push({ date: isoDay(index, days), answers, average: null });
    }
    return buckets;
}

const CHOICE_LABELS = ['Хорошо', 'Плохо', 'По-разному'];
const MULTIPLE_LABELS = ['Головная боль', 'Слабость', 'Шум в ушах'];
const LIKERT_LABELS = ['1', '2', '3', '4', '5'];

/* yesno: ответы только в середине окна (30 дней — дни 7…20, неделя — 3…6):
   крайние дни пустые, поэтому окно обязано подобраться по данным. */
function yesnoCount(labelIndex, index, days) {
    const from = days === 30 ? 6 : 2;
    const to = days === 30 ? 19 : 5;
    if (index < from || index > to) return 0;
    if (labelIndex === 0) return 1 + (index % 2);
    return (index + from) % 3 === 0 ? 1 : 0;
}
function multipleCount(optionIndex, index) {
    const base = (index + optionIndex) % 3 === 0 ? 0 : 1 + (optionIndex % 2);
    return base + (optionIndex === 0 && index % 4 === 0 ? 1 : 0);
}
/* likert: настоящий сервер нормализует likert в choice и отдаёт по серии на
   вариант, подписи — значения шкалы. Клиент обязан сложить среднее и разброс. */
function likertCount(valueIndex, index) {
    const pattern = [0, 1, 2, 1, 0];
    return pattern[valueIndex] + ((index + valueIndex) % 3 === 0 ? 1 : 0);
}

/* Как настоящий сервер: код опубликованной версии (`Q1`, `Q5`) и UUID вопроса
   прохождения (`…-7777-…-00000000000N`). Код старой версии `LEGACY-Q2` сервер
   не знает — на него ответ 404, и клиент обязан попробовать UUID. */
const DYNAMICS_BY_CODE = {
    q1: 'choice',
    q4: 'empty',
    q5: 'yesno',
    q6: 'multiple',
    q7: 'likert'
};
const DYNAMICS_BY_SIQ = ['choice', 'scale', 'text', 'empty', 'yesno', 'multiple', 'likert'];
function dynamicsKind(key) {
    const normalized = String(key || '').trim().toLowerCase();
    if (DYNAMICS_BY_CODE[normalized]) return DYNAMICS_BY_CODE[normalized];
    if (normalized === 'legacy-q2') return null;
    const match = /^[0-9a-f]{8}-7777-4777-8777-0{11}([1-9])$/.exec(normalized);
    if (match) return DYNAMICS_BY_SIQ[Number(match[1]) - 1] || null;
    return null;
}
function dynamicsBody(key, days) {
    const kind = dynamicsKind(key);
    if (!kind) return null;
    if (kind === 'choice') {
        return {
            questionCode: key, days, kind: 'choice',
            buckets: bucketsFor('choice', days),
            series: seriesFor(CHOICE_LABELS, days, 3)
        };
    }
    if (kind === 'scale') {
        return { questionCode: key, days, kind: 'scale', buckets: bucketsFor('scale', days), series: [] };
    }
    if (kind === 'text') {
        /* Комментарии: сервер отдаёт только число ответов по дням. */
        return { questionCode: key, days, kind: 'text', buckets: bucketsFor('text', days), series: [] };
    }
    if (kind === 'yesno') {
        const series = seriesFromCounts(['Да', 'Нет'], (i, index) => yesnoCount(i, index, days), days);
        return { questionCode: key, days, kind: 'yesno', buckets: sumBuckets(series, days), series };
    }
    if (kind === 'multiple') {
        const series = seriesFromCounts(MULTIPLE_LABELS, multipleCount, days);
        /* Ответов на вопрос меньше, чем отмеченных вариантов: сумма дня
           может быть больше 100 %. */
        return { questionCode: key, days, kind: 'multiple', buckets: sumBuckets(series, days, 0.7), series };
    }
    if (kind === 'likert') {
        const series = seriesFromCounts(LIKERT_LABELS, likertCount, days);
        return { questionCode: key, days, kind: 'choice', buckets: sumBuckets(series, days), series };
    }
    /* Код есть, ответов за период нет — «Нет данных за период». */
    return { questionCode: key, days, kind: 'choice', buckets: bucketsFor('empty', days), series: [] };
}

const patientDetail = {
    patientId: PATIENT_ID,
    email: 'ivan.petrov@example.ru',
    total: 2,
    completed: 1,
    profile: {
        firstName: 'Иван',
        secondName: 'Петров',
        age: '34',
        placeOfInhabit: 'Москва',
        allergies: 'Нет',
        chronicDiseases: ['Мигрень'],
        medications: ['Магний'],
        healthNotes: 'Наблюдается с сентября.'
    }
};

const patientSurveys = [
    {
        id: INSTANCE_A,
        templateId: TEMPLATE_ID,
        title: 'Базовый ежедневный опросник',
        date: '2026-11-24',
        startedAt: '2026-11-24T09:00:00+03:00',
        respondentCode: 'patient',
        assignedByMe: true,
        statusCode: 'completed',
        status: 'Завершён',
        questionsAnswered: 3,
        questionsTotal: 8,
        completedAt: '2026-11-24T09:20:00+03:00'
    },
    {
        id: INSTANCE_B,
        templateId: TEMPLATE_ID,
        title: 'Базовый ежедневный опросник',
        date: '2026-11-25',
        startedAt: '2026-11-25T09:00:00+03:00',
        respondentCode: 'patient',
        assignedByMe: true,
        statusCode: 'active',
        status: 'В процессе',
        questionsAnswered: 2,
        questionsTotal: 8
    }
];

function instancePayload(id, answers, answeredAt) {
    return {
        id,
        title: 'Базовый ежедневный опросник',
        date: answeredAt.slice(0, 10),
        status: 'Завершён',
        statusCode: 'completed',
        repeatType: 'full',
        questions: [
            {
                /* Код вопроса: приоритетный идентификатор для динамики. */
                surveyInstanceQuestionId: siqId(id, 1),
                questionCode: 'Q1',
                text: 'Как вы спали на этой неделе?',
                type: 'choice',
                options: CHOICE_LABELS,
                answer: answers[0],
                answeredAt,
                source: 'patient'
            },
            {
                /* Код из старой версии сервер не знает → 404 → клиент
                   пробует UUID вопроса прохождения. */
                surveyInstanceQuestionId: siqId(id, 2),
                questionCode: 'LEGACY-Q2',
                text: 'Оценка качества сна (1–10)',
                type: 'scale',
                options: [],
                answer: answers[1],
                answeredAt,
                source: 'patient'
            },
            {
                /* Как в реальном GET /api/clinician/instances/{id}: только
                   surveyInstanceQuestionId, без questionCode/questionId. */
                surveyInstanceQuestionId: siqId(id, 3),
                text: 'Комментарий о сне',
                type: 'text',
                options: [],
                answer: answers[2],
                answeredAt,
                source: 'patient'
            },
            {
                surveyInstanceQuestionId: siqId(id, 4),
                questionCode: 'Q4',
                text: 'Вопрос, по которому ещё нет ответов',
                type: 'choice',
                options: ['Не беспокоит', 'Беспокоит'],
                answer: null,
                answeredAt: null,
                source: 'patient'
            },
            {
                surveyInstanceQuestionId: siqId(id, 5),
                questionCode: 'Q5',
                text: 'Принимали ли вы сегодня обезболивающее?',
                type: 'yesno',
                options: ['Да', 'Нет'],
                answer: answers[4],
                answeredAt,
                source: 'patient'
            },
            {
                surveyInstanceQuestionId: siqId(id, 6),
                questionCode: 'Q6',
                text: 'Что беспокоило сегодня?',
                type: 'multiple',
                options: MULTIPLE_LABELS,
                answer: answers[5],
                answeredAt,
                source: 'patient'
            },
            {
                surveyInstanceQuestionId: siqId(id, 7),
                questionCode: 'Q7',
                text: 'Насколько выражена усталость (1–5)?',
                type: 'likert',
                options: LIKERT_LABELS,
                answer: answers[6],
                answeredAt,
                source: 'patient'
            },
            {
                /* Ни кода, ни UUID: запроса нет, «Нет данных за период». */
                text: 'Вопрос без кода и UUID',
                type: 'text',
                options: [],
                answer: answers[7],
                answeredAt
            }
        ]
    };
}

const patientInstances = {
    [INSTANCE_A]: instancePayload(INSTANCE_A,
        ['Хорошо', '7', 'Сплю 7 часов', '', 'Да', 'Головная боль,Слабость', '3', 'Ок'],
        '2026-11-24T09:10:00+03:00'),
    [INSTANCE_B]: instancePayload(INSTANCE_B,
        ['Плохо', '5', '', '', 'Нет', 'Шум в ушах', '5', ''],
        '2026-11-25T09:10:00+03:00')
};

const aiOk = {
    summary: 'Ответы двух прохождений: качество сна держится вокруг 6 из 10, жалобы на шум.',
    dynamics: 'Средняя оценка сна выросла с 5,5 до 6,5 за месяц; ответов за неделю — 3.',
    patterns: [
        'Пациент, отмечающий «Плохо», ставит оценку сна на 2 балла ниже.',
        'В будни оценка ниже, чем в выходные.'
    ],
    correlations: [
        { label: 'Шум и оценка сна', note: 'Связь умеренная, по 2 прохождениям.' }
    ],
    caveats: [
        'Данных мало: два прохождения — выводы предварительные.'
    ]
};

function apiBody(method, pathname, query) {
    mock.requests.push({ method, path: pathname, query: query || '' });

    if (pathname === '/api/clinician/profile') {
        return { firstName: 'Анна', secondName: 'Петрова', email: 'a.petrova@clinic.ru' };
    }
    if (pathname === '/api/clinician/patients') return [{ ...patientDetail, displayName: 'Иван Петров' }];
    if (pathname === `/api/clinician/patients/${PATIENT_ID}`) return patientDetail;
    if (pathname === `/api/clinician/patients/${PATIENT_ID}/surveys`) return patientSurveys;
    if (pathname === `/api/clinician/patients/${PATIENT_ID}/notes`) return [];
    if (pathname.startsWith('/api/clinician/instances/')) {
        const id = pathname.slice('/api/clinician/instances/'.length);
        return patientInstances[id] || null;
    }

    const dynamics = /^\/api\/analytics\/surveys\/([^/]+)\/questions\/([^/]+)\/dynamics$/.exec(pathname);
    if (dynamics && method === 'GET') {
        const days = Number(new URLSearchParams(query || '').get('days') || 30);
        return dynamicsBody(decodeURIComponent(dynamics[2]), days === 7 ? 7 : 30);
    }
    if (pathname === `/api/analytics/surveys/${TEMPLATE_ID}/ai-analysis` && method === 'POST') {
        if (mock.ai === 'empty') return {};
        if (mock.ai === 'blank') {
            /* Параллельная правка бэкенда: 200 и пустота во всех полях. */
            return { summary: '', dynamics: '', patterns: [], correlations: [], caveats: [] };
        }
        if (mock.ai === 'punct') {
            /* Модель «ответила» пунктуацией: печатать это вместо разбора нельзя. */
            return { summary: '— . ,', dynamics: '...', patterns: ['..', '—'], correlations: [], caveats: [' , '] };
        }
        if (mock.ai === 'json') {
            /* Живой ответ модели: JSON-объект пришёл строкой внутри summary. */
            return {
                summary: JSON.stringify({
                    summary: 'Сводка из строки JSON: сон стал ровнее, шум остаётся.',
                    dynamics: 'Средняя оценка сна выросла с 5 до 6,5 за месяц.',
                    patterns: [
                        'Строка-закономерность: «Плохо» и низкая оценка сна.',
                        'Строка-закономерность: в будни оценка ниже.'
                    ],
                    correlations: [
                        { label: 'Шум и сон', note: 'Связь умеренная, по двум прохождениям.' }
                    ],
                    caveats: ['Данных мало: два прохождения.']
                })
            };
        }
        if (mock.ai === 'jsonmd') {
            /* Тот же случай, но JSON лежит в markdown, а summary пуст. */
            return {
                markdown: JSON.stringify({
                    summary: 'Сводка из markdown-строки JSON.',
                    patterns: ['Закономерность из markdown-строки.']
                })
            };
        }
        if (mock.ai === 'broken') {
            /* Неразбираемый JSON: скобка не закрыта. Сырой JSON печатать нельзя. */
            return {
                summary: '{"summary": "Сломанный JSON без закрывающей скобки", "patterns": ["Обрывок списка"'
            };
        }
        return aiOk;
    }
    return [];
}

/* ── HTTP-сервер: статика + моки ──────────────────────────────────── */

function startServer() {
    const server = http.createServer((request, response) => {
        const url = new URL(request.url, 'http://127.0.0.1');
        let pathname;
        try {
            pathname = decodeURIComponent(url.pathname);
        } catch {
            response.writeHead(400);
            response.end('bad request');
            return;
        }
        if (pathname === '/__control') {
            const mode = url.searchParams.get('ai');
            if (mode) mock.ai = mode;
            const dynamics = url.searchParams.get('dyn');
            if (dynamics) mock.dynamics = dynamics;
            if (url.searchParams.get('reset')) {
                mock.requests = [];
                mock.aiPosts = 0;
                mock.aiCalls = [];
            }
            response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
            response.end(JSON.stringify({ ai: mock.ai, dynamics: mock.dynamics, aiPosts: mock.aiPosts }));
            return;
        }
        if (pathname === '/__requests') {
            response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
            response.end(JSON.stringify({
                requests: mock.requests,
                aiPosts: mock.aiPosts,
                aiCalls: mock.aiCalls,
                ai: mock.ai,
                dynamics: mock.dynamics
            }));
            return;
        }
        if (pathname.startsWith('/api/')) {
            const isAi = pathname.endsWith('/ai-analysis');
            const isDynamics = /\/api\/analytics\/surveys\/[^/]+\/questions\/[^/]+\/dynamics$/.test(pathname);
            /* Один журнал на все POST ИИ: patientId, который отправил клиент. */
            if (isAi && request.method === 'POST') {
                mock.aiPosts += 1;
                mock.aiCalls.push({
                    method: request.method,
                    path: pathname,
                    query: url.search,
                    patientId: url.searchParams.get('patientId')
                });
            }
            if (isDynamics && mock.dynamics === '503') {
                /* Эндпоинт динамики лёг: у вопроса «Нет данных за период» +
                   «Повторить», а не пустая линия. */
                mock.requests.push({ method: request.method, path: pathname, query: url.search });
                response.writeHead(503, { 'Content-Type': 'application/json; charset=utf-8' });
                response.end(JSON.stringify({ error: 'dynamics is temporarily unavailable' }));
                return;
            }
            if (isAi && mock.ai === 'net') {
                /* Настоящая сетевая ошибка: соединение рвётся без ответа. */
                request.socket.destroy();
                return;
            }
            if (isAi && (mock.ai === '503' || mock.ai === '403' || mock.ai === '404')) {
                response.writeHead(Number(mock.ai), { 'Content-Type': 'application/json; charset=utf-8' });
                response.end(JSON.stringify({
                    error: mock.ai === '503' ? 'AI is not configured'
                        : (mock.ai === '404' ? 'Пациент не найден' : 'forbidden')
                }));
                return;
            }
            const payload = apiBody(request.method, pathname, url.search);
            if (payload === null) {
                response.writeHead(404, { 'Content-Type': 'application/json; charset=utf-8' });
                response.end(JSON.stringify({ error: 'not found' }));
                return;
            }
            response.writeHead(200, {
                'Content-Type': 'application/json; charset=utf-8',
                'Cache-Control': 'no-store'
            });
            response.end(JSON.stringify(payload));
            return;
        }
        if (pathname === '/') pathname = '/analytics.html';
        const file = path.resolve(projectRoot, `.${pathname}`);
        if (file !== projectRoot && !file.startsWith(projectRoot + path.sep)) {
            response.writeHead(403);
            response.end('forbidden');
            return;
        }
        fs.readFile(file, (error, data) => {
            if (error) {
                response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
                response.end(`Не найдено: ${pathname}`);
                return;
            }
            response.writeHead(200, {
                'Content-Type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
                'Cache-Control': 'no-store'
            });
            response.end(data);
        });
    });
    return new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port }));
    });
}

/* ── CDP ──────────────────────────────────────────────────────────── */

class Cdp {
    constructor(ws) {
        this.ws = ws;
        this.id = 0;
        this.waiting = new Map();
        this.listeners = [];
        ws.onmessage = (event) => {
            const message = JSON.parse(event.data);
            if (message.id && this.waiting.has(message.id)) {
                const { resolve, reject } = this.waiting.get(message.id);
                this.waiting.delete(message.id);
                if (message.error) reject(new Error(message.error.message));
                else resolve(message.result);
                return;
            }
            if (message.method) {
                this.listeners.forEach((listener) => {
                    if (listener.method === message.method
                        && (!listener.sessionId || listener.sessionId === message.sessionId)) {
                        listener.resolve(message.params || {});
                    }
                });
            }
        };
    }
    send(method, params = {}, sessionId) {
        const id = ++this.id;
        const payload = { id, method, params };
        if (sessionId) payload.sessionId = sessionId;
        this.ws.send(JSON.stringify(payload));
        return new Promise((resolve, reject) => {
            this.waiting.set(id, { resolve, reject });
            setTimeout(() => {
                if (this.waiting.has(id)) {
                    this.waiting.delete(id);
                    reject(new Error('CDP timeout: ' + method));
                }
            }, 30000);
        });
    }
}

async function waitHttp(url, attempts = 80) {
    for (let i = 0; i < attempts; i += 1) {
        try {
            const response = await fetch(url);
            if (response.ok) return await response.json();
        } catch {
            /* ещё стартует */
        }
        await sleep(150);
    }
    throw new Error('Chrome не поднял порт: ' + url);
}

/* Сессия врача и тёмная тема до первого скрипта страницы. */
const boot = (base) => `
(function(){
  try{
    sessionStorage.setItem('healthdiary_auth_v1', JSON.stringify({role:'analytics',email:'a.petrova@clinic.ru'}));
    sessionStorage.setItem('healthdiary_login_role','analytics');
    sessionStorage.setItem('healthdiary_server_session_v1', JSON.stringify({
      token:'check-token', accountId:'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      displayName:'Анна Петрова', email:'a.petrova@clinic.ru', role:'clinician'
    }));
    localStorage.setItem('hd_api_base', '${base}');
    localStorage.setItem('healthdiary_doctor_settings_v1', JSON.stringify({
      theme:'dark', language:'ru', fontSize:'normal',
      notifyPassages:true, notifyIncomplete:true, notifyWeekly:false
    }));
  }catch(e){}
})();`;

const failures = [];
function ok(name, condition, detail) {
    if (!condition) failures.push(name + (detail ? ' — ' + detail : ''));
}

/* Вопрос нужного вида в списке динамики. */
const blockExpr = (kind) => `[].slice.call(document.querySelectorAll('[data-hd-question]'))
    .filter(b=>{const a=b.querySelector('[data-hd-qdyn]');
      return a&&a.getAttribute('data-hd-qdyn-kind')==='${kind}';})[0]`;

async function main() {
    if (!fs.existsSync(CHROME)) throw new Error('Не найден Chrome: ' + CHROME);
    fs.mkdirSync(auditDir, { recursive: true });
    const { server, port } = await startServer();
    const base = `http://127.0.0.1:${port}`;
    const profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'hd-dyn-ai-check-'));
    const chrome = spawn(CHROME, [
        '--headless=new', '--remote-debugging-port=' + CDP_PORT, '--user-data-dir=' + profileDir,
        '--no-first-run', '--no-default-browser-check', '--disable-extensions',
        '--disable-background-networking', '--hide-scrollbars', '--force-color-profile=srgb',
        '--window-size=1440,960', 'about:blank'
    ], { stdio: 'ignore' });

    let cdp;
    try {
        const version = await waitHttp(`http://127.0.0.1:${CDP_PORT}/json/version`);
        const ws = new WebSocket(version.webSocketDebuggerUrl);
        await new Promise((resolve, reject) => {
            ws.onopen = resolve;
            ws.onerror = () => reject(new Error('не удалось подключиться к Chrome'));
        });
        cdp = new Cdp(ws);
        const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
        const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
        const send = (method, params) => cdp.send(method, params, sessionId);

        const pageErrors = [];
        const debugLogs = [];
        cdp.listeners.push({
            method: 'Runtime.exceptionThrown', sessionId,
            resolve: (params) => pageErrors.push('исключение: ' + (params.exceptionDetails.text || ''))
        });
        cdp.listeners.push({
            method: 'Runtime.consoleAPICalled', sessionId,
            resolve: (params) => {
                const text = (params.args || [])
                    .map((arg) => (arg.value !== undefined ? String(arg.value) : (arg.description || '')))
                    .join(' ');
                if (params.type === 'error') pageErrors.push('console.error: ' + text);
                if (params.type === 'debug') debugLogs.push(text);
            }
        });

        await send('Page.enable');
        await send('Runtime.enable');
        await send('Page.addScriptToEvaluateOnNewDocument', { source: boot(base) });

        const evaluate = async (expression, awaitPromise = true) => {
            const result = await send('Runtime.evaluate', {
                expression, returnByValue: true, awaitPromise
            });
            if (result.exceptionDetails) {
                const details = result.exceptionDetails;
                const description = (details.exception && details.exception.description)
                    || details.text || 'без описания';
                throw new Error('ошибка на странице: ' + description
                    + '\n  выражение: ' + String(expression).slice(0, 240));
            }
            return result.result.value;
        };
        const waitFor = async (expression, timeout = 8000) => {
            const started = Date.now();
            while (Date.now() - started < timeout) {
                if (await evaluate(expression, false)) return true;
                await sleep(100);
            }
            return false;
        };
        const control = async (query) => {
            await fetch(base + '/__control?' + query);
        };
        const requests = async () => (await fetch(base + '/__requests')).json();

        const viewport = async (width, height) => {
            await send('Emulation.setDeviceMetricsOverride', {
                width, height, deviceScaleFactor: 1, mobile: width < 600
            });
        };
        const screenshot = async (name, width, height, scrollExpr) => {
            await viewport(width, height);
            await sleep(260);
            if (scrollExpr) {
                await evaluate(scrollExpr);
                await sleep(320);
            }
            const shot = await send('Page.captureScreenshot', { format: 'png' });
            fs.writeFileSync(path.join(auditDir, name), Buffer.from(shot.data, 'base64'));
        };
        const keyPress = async (key, shift) => {
            await evaluate(`document.dispatchEvent(new KeyboardEvent('keydown',{key:${JSON.stringify(key)},
                bubbles:true,shiftKey:${shift ? 'true' : 'false'}})); true`);
            await sleep(120);
        };

        /* ═══ analytics.html → карточка пациента → опрос ═══ */
        const loaded = new Promise((resolve) => {
            cdp.listeners.push({ method: 'Page.loadEventFired', sessionId, resolve });
        });
        await send('Page.navigate', { url: base + '/analytics.html' });
        await loaded;

        let ready = false;
        for (let i = 0; i < 120; i += 1) {
            ready = await evaluate("typeof hdClinicianOpenPatient==='function'"
                + "&& typeof hdQdynMount==='function' && typeof hdOpenSurveyAiAnalysis==='function'"
                + "&& typeof hdAiAnalysisAllowed==='function'");
            if (ready) break;
            await sleep(80);
        }
        if (!ready) throw new Error('на странице нет функций кабинета аналитика');
        await sleep(250);
        await control('reset=1&ai=ok');

        await evaluate(`hdClinicianOpenPatient({patientId:${JSON.stringify(PATIENT_ID)},displayName:'Иван Петров'}); true`);
        ok('карточка пациента открылась', await waitFor("!!document.getElementById('hdPatientScreen')", 8000));
        await evaluate("hdPatientSetTab('surveys'); true");
        ok('вкладка «Опросы» показала карточку опроса',
            await waitFor("!!document.querySelector('[data-hd-patient-survey]')", 5000));
        await screenshot('01-patient-surveys-1440-dark.png', 1440, 960);
        await evaluate("document.querySelector('[data-hd-patient-survey]').click(); true");
        ok('экран опроса открылся', await waitFor("!!document.querySelector('[data-hd-survey-view]')", 8000));

        /* Динамика монтируется после загрузки ответов прохождений. */
        const dynamicsReady = await waitFor("[].slice.call(document.querySelectorAll('[data-hd-qdyn]'))"
            + ".filter(n=>n.getAttribute('data-hd-qdyn-mounted')==='1').length===8"
            + " && document.querySelectorAll('.hd-qdyn-chart svg, .hd-qdyn-state').length>=8", 15000);
        ok('восемь вопросов смонтированы с динамикой', dynamicsReady);
        await sleep(900);

        const graphReport = await evaluate(`(function(){
          const blocks=[].slice.call(document.querySelectorAll('[data-hd-question]'));
          const byKind=kind=>blocks.filter(b=>{const a=b.querySelector('[data-hd-qdyn]');
            return a&&a.getAttribute('data-hd-qdyn-kind')===kind;})[0]||null;
          const describe=kind=>{
            const block=byKind(kind);
            if(!block)return null;
            const plot=block.querySelector('.hd-qdyn-plot');
            const canvas=block.querySelector('.hd-qdyn-canvas');
            const svg=block.querySelector('.hd-qdyn-chart svg');
            const canvasBox=canvas?canvas.getBoundingClientRect():null;
            return {
              question:(block.querySelector('.hd-question-head h4')||{}).textContent||'',
              type:plot?plot.getAttribute('data-hd-qdyn-type'):'',
              span:plot?Number(plot.getAttribute('data-hd-qdyn-span')):0,
              band:!!(plot&&plot.getAttribute('data-hd-qdyn-band')==='1'),
              bars:block.querySelectorAll('.hd-qdyn-bar').length,
              lines:block.querySelectorAll('.hd-qdyn-line').length,
              dots:block.querySelectorAll('.hd-qdyn-dot').length,
              bandArea:block.querySelectorAll('.hd-qdyn-band').length,
              legend:block.querySelectorAll('.hd-qdyn-legend li').length,
              legendText:[].slice.call(block.querySelectorAll('.hd-qdyn-legend li'))
                .map(li=>li.textContent.trim()),
              yTicks:[].slice.call(block.querySelectorAll('.hd-qdyn-tick-y')).map(t=>t.textContent.trim()),
              xTicks:[].slice.call(block.querySelectorAll('.hd-qdyn-tick-x')).map(t=>t.textContent.trim()),
              foot:(block.querySelector('.hd-qdyn-foot')||{}).textContent||'',
              period:(block.querySelector('[data-hd-qdyn-period]')||{}).textContent||'',
              viewBox:svg?svg.getAttribute('viewBox'):'',
              canvasW:canvasBox?Math.round(canvasBox.width):0,
              canvasH:canvasBox?Math.round(canvasBox.height):0,
              states:[].slice.call(block.querySelectorAll('[data-hd-qdyn-state]'))
                .map(s=>s.getAttribute('data-hd-qdyn-state')+':'+s.textContent.trim())
            };
          };
          /* 100 % stacked bars: верх каждого столбика — верх области графика,
             низ — низ области. Считаем по столбикам, сгруппированным по x. */
          const stack=kind=>{
            const block=byKind(kind);
            if(!block)return null;
            const grids=[].slice.call(block.querySelectorAll('.hd-qdyn-grid')).map(g=>Number(g.getAttribute('y1')));
            if(!grids.length)return null;
            const top=Math.min.apply(null,grids),bottom=Math.max.apply(null,grids);
            const groups={};
            [].slice.call(block.querySelectorAll('.hd-qdyn-bar')).forEach(rect=>{
              const x=Math.round(Number(rect.getAttribute('x')));
              const y=Number(rect.getAttribute('y')),h=Number(rect.getAttribute('height'));
              if(!groups[x])groups[x]={top:Infinity,bottom:-Infinity};
              groups[x].top=Math.min(groups[x].top,y);
              groups[x].bottom=Math.max(groups[x].bottom,y+h);
            });
            const columns=Object.keys(groups).map(key=>groups[key]);
            return {
              columns:columns.length,
              full:columns.every(c=>Math.abs(c.top-top)<1.8&&Math.abs(c.bottom-bottom)<1.8),
              atTop:columns.filter(c=>Math.abs(c.top-top)<1.8).length
            };
          };
          /* Подбор диапазона: где стоит первая и последняя точка с данными
             относительно области графика. */
          const fit=kind=>{
            const block=byKind(kind);
            if(!block)return null;
            const grids=[].slice.call(block.querySelectorAll('.hd-qdyn-grid'));
            if(!grids.length)return null;
            const left=Math.min.apply(null,grids.map(g=>Number(g.getAttribute('x1'))));
            const right=Math.max.apply(null,grids.map(g=>Number(g.getAttribute('x2'))));
            const dots=[].slice.call(block.querySelectorAll('.hd-qdyn-dot')).map(d=>Number(d.getAttribute('cx')));
            if(!dots.length)return null;
            dots.sort((a,b)=>a-b);
            const first=dots[0],last=dots[dots.length-1];
            return {
              first:(first-left)/(right-left),
              last:(last-left)/(right-left),
              width:(last-first)/(right-left)
            };
          };
          const aiButton=document.querySelector('[data-hd-survey-ai]');
          const actionButtons=[].slice.call(document.querySelectorAll('.hd-survey-actions button'));
          const states=[].slice.call(document.querySelectorAll('[data-hd-qdyn-state]'));
          const choice=byKind('choice');
          return {
            blocks:blocks.length,
            yesno:describe('yesno'),
            choice:describe('choice'),
            multiple:describe('multiple'),
            scale:describe('scale'),
            likert:describe('likert'),
            text:describe('text'),
            choiceStack:stack('choice'),
            multipleStack:stack('multiple'),
            yesnoFit:fit('yesno'),
            empties:states.filter(s=>s.getAttribute('data-hd-qdyn-state')==='empty').length,
            emptyText:states.map(s=>s.textContent.trim())[0]||'',
            switchPressed:choice
              ?[].slice.call(choice.querySelectorAll('[data-hd-qdyn-days]'))
                  .filter(b=>b.getAttribute('aria-pressed')==='true').map(b=>b.getAttribute('data-hd-qdyn-days'))
              :[],
            aiButton:!!aiButton,
            aiInActions:!!(aiButton&&aiButton.closest('.hd-survey-actions')),
            aiNearTitle:!!(document.querySelector('.hd-survey-title [data-hd-survey-ai]')),
            aiLast:!!(aiButton&&actionButtons.length&&actionButtons[actionButtons.length-1]===aiButton),
            aiText:aiButton?aiButton.textContent.trim():'',
            fillWords:/заполненност/i.test(document.querySelector('[data-hd-survey-view]').textContent||''),
            title:(document.querySelector('.hd-survey-title h3')||{}).textContent||''
          };
        })()`);

        /* ── Тип графика под тип вопроса ─────────────────────────────── */
        ok('yesno: линия доли «Да» с точками, ось 0–100 %',
            graphReport.yesno && graphReport.yesno.type === 'yesno'
                && graphReport.yesno.lines >= 1 && graphReport.yesno.dots >= 3
                && graphReport.yesno.yTicks.join('|') === '0%|50%|100%',
            JSON.stringify(graphReport.yesno && {
                type: graphReport.yesno.type, lines: graphReport.yesno.lines,
                dots: graphReport.yesno.dots, ticks: graphReport.yesno.yTicks
            }));
        ok('yesno: легенда и подпись «Доля ответов „Да“»',
            graphReport.yesno && graphReport.yesno.legend === 1
                && graphReport.yesno.legendText[0] === 'Да'
                && /Доля ответов «Да»/.test(graphReport.yesno.foot),
            JSON.stringify(graphReport.yesno && {
                legend: graphReport.yesno.legendText, foot: graphReport.yesno.foot
            }));
        ok('choice: 100 % stacked bars — каждый столбик дня заполнен до верха',
            graphReport.choice && graphReport.choice.type === 'choice'
                && graphReport.choice.bars > 0 && graphReport.choiceStack
                && graphReport.choiceStack.columns >= 20 && graphReport.choiceStack.full,
            JSON.stringify(graphReport.choiceStack));
        ok('choice: легенда вариантов и ось в процентах',
            graphReport.choice && graphReport.choice.legend === 3
                && graphReport.choice.yTicks.join('|') === '0%|50%|100%',
            JSON.stringify(graphReport.choice && {
                legend: graphReport.choice.legendText, ticks: graphReport.choice.yTicks
            }));
        ok('multiple: stacked bars по количеству, столбики не все до верха, ось без %',
            graphReport.multiple && graphReport.multiple.type === 'multiple'
                && graphReport.multiple.bars > 0
                && graphReport.multipleStack && graphReport.multipleStack.atTop >= 1
                && graphReport.multipleStack.atTop < graphReport.multipleStack.columns
                && graphReport.multiple.yTicks.every((text) => text.indexOf('%') < 0),
            JSON.stringify({ stack: graphReport.multipleStack,
                ticks: graphReport.multiple && graphReport.multiple.yTicks }));
        ok('multiple: легенда из трёх вариантов',
            graphReport.multiple && graphReport.multiple.legend === 3,
            String(graphReport.multiple && graphReport.multiple.legend));
        ok('scale: линия среднего по дням, ось в единицах шкалы, без выдуманной полосы',
            graphReport.scale && graphReport.scale.type === 'mean'
                && graphReport.scale.lines >= 1 && graphReport.scale.dots >= 2
                && graphReport.scale.yTicks.every((text) => text.indexOf('%') < 0)
                && !graphReport.scale.band,
            JSON.stringify(graphReport.scale && {
                type: graphReport.scale.type, lines: graphReport.scale.lines,
                dots: graphReport.scale.dots, band: graphReport.scale.band,
                ticks: graphReport.scale.yTicks
            }));
        ok('likert: линия среднего и полоса 25–75 % (числовые варианты из серий)',
            graphReport.likert && graphReport.likert.type === 'mean'
                && graphReport.likert.lines >= 1 && graphReport.likert.dots >= 2
                && graphReport.likert.band && graphReport.likert.bandArea >= 1
                && /25–75 %/.test(graphReport.likert.foot),
            JSON.stringify(graphReport.likert && {
                type: graphReport.likert.type, band: graphReport.likert.band,
                bandArea: graphReport.likert.bandArea, foot: graphReport.likert.foot
            }));
        ok('text: столбики числа ответов по дням',
            graphReport.text && graphReport.text.type === 'bars' && graphReport.text.bars > 0
                && graphReport.text.yTicks.every((text) => text.indexOf('%') < 0),
            JSON.stringify(graphReport.text && {
                type: graphReport.text.type, bars: graphReport.text.bars,
                ticks: graphReport.text.yTicks
            }));
        ok('«Нет данных за период» у вопроса без ответов и без кода',
            graphReport.empties === 2 && /Нет данных за период/.test(graphReport.emptyText),
            JSON.stringify({ empties: graphReport.empties, text: graphReport.emptyText }));

        /* График в карточке стал выше: область графика 150 px. */
        ok('карточка: область графика 150 px, viewBox совпадает с реальным размером',
            graphReport.choice && Math.abs(graphReport.choice.canvasH - 150) <= 1
                && graphReport.choice.viewBox.split(' ').length === 4
                && Math.abs(Number(graphReport.choice.viewBox.split(' ')[3]) - graphReport.choice.canvasH) <= 2,
            JSON.stringify(graphReport.choice && {
                canvasH: graphReport.choice.canvasH, viewBox: graphReport.choice.viewBox
            }));

        /* ── Подбор диапазона ─────────────────────────────────────────── */
        const fit = graphReport.yesnoFit;
        ok('yesno: данные занимают ~80 % ширины (первая точка ~10 %, последняя ~90 %)',
            !!fit && fit.first >= 0.05 && fit.first <= 0.22
                && fit.last >= 0.78 && fit.last <= 0.99 && fit.width >= 0.6,
            JSON.stringify(fit));
        ok('yesno: первая точка не у левого края и не в середине графика',
            !!fit && fit.first > 0.05 && Math.abs(fit.first - 0.5) > 0.2,
            JSON.stringify(fit));
        ok('yesno: окно подобрано, а не запрошено целиком (30 дней)',
            graphReport.yesno && graphReport.yesno.span > 3 && graphReport.yesno.span < 30,
            String(graphReport.yesno && graphReport.yesno.span));
        ok('yesno: подпись «Период подобран по данным: дд.мм–дд.мм»',
            graphReport.yesno && /^Период подобран по данным: \d{2}\.\d{2}–\d{2}\.\d{2}$/
                .test(graphReport.yesno.period),
            graphReport.yesno ? graphReport.yesno.period : 'нет');
        ok('choice: данные есть в каждом дне окна — подписи о подборе нет',
            graphReport.choice && graphReport.choice.period === ''
                && graphReport.choice.span === 30,
            JSON.stringify(graphReport.choice && {
                period: graphReport.choice.period, span: graphReport.choice.span
            }));
        ok('подписи оси X — три даты дд.мм',
            graphReport.choice && graphReport.choice.xTicks.length === 3
                && graphReport.choice.xTicks.every((text) => /^\d{2}\.\d{2}$/.test(text)),
            JSON.stringify(graphReport.choice && graphReport.choice.xTicks));

        ok('по умолчанию выбран период 30 дней', graphReport.switchPressed.join(',') === '30',
            graphReport.switchPressed.join(','));
        ok('кнопка «Анализ от ИИ» последняя в ряду кнопок опроса',
            graphReport.aiButton && graphReport.aiInActions && graphReport.aiLast
                && !graphReport.aiNearTitle && /Анализ от ИИ/.test(graphReport.aiText),
            JSON.stringify({ inActions: graphReport.aiInActions, last: graphReport.aiLast,
                nearTitle: graphReport.aiNearTitle, text: graphReport.aiText }));
        ok('в тексте экрана нет «заполненности»', !graphReport.fillWords);

        const afterLoad = await requests();
        const dynamicsRequests = afterLoad.requests.filter((entry) => entry.path.indexOf('/dynamics') >= 0);
        ok('динамика запрошена для каждого вопроса с идентификатором (8 обращений)',
            dynamicsRequests.length === 8, String(dynamicsRequests.length));
        ok('вопрос без кода и UUID не запрашивался',
            dynamicsRequests.every((entry) => entry.path.indexOf('undefined') < 0));
        ok('questionCode приоритетнее UUID: Q1 запрошен по коду',
            dynamicsRequests.some((entry) => entry.path.indexOf('/questions/Q1/dynamics') >= 0),
            dynamicsRequests.map((entry) => entry.path.split('/')[6]).join(' '));
        ok('код старой версии дал 404, затем сработал UUID вопроса прохождения',
            dynamicsRequests.some((entry) => entry.path.indexOf('/questions/LEGACY-Q2/dynamics') >= 0)
                && dynamicsRequests.some((entry) => entry.path.indexOf(siqId(INSTANCE_B, 2)) >= 0),
            dynamicsRequests.map((entry) => entry.path.split('/')[6]).join(' '));
        ok('вопрос без кода запрошен по surveyInstanceQuestionId',
            dynamicsRequests.some((entry) => entry.path.indexOf(siqId(INSTANCE_B, 3)) >= 0),
            dynamicsRequests.map((entry) => entry.path.split('/')[6]).join(' '));
        ok('все запросы ушли на эндпоинт с UUID шаблона',
            dynamicsRequests.every((entry) => entry.path.startsWith(
                '/api/analytics/surveys/' + TEMPLATE_ID + '/questions/')),
            dynamicsRequests[0] ? dynamicsRequests[0].path : 'нет запросов');
        ok('dev-консоль получила console.debug с URL/статусом 404 и телом ошибки',
            debugLogs.some((line) => line.indexOf('/dynamics') >= 0
                && line.indexOf('404') >= 0 && line.toLowerCase().indexOf('legacy-q2') >= 0),
            debugLogs.slice(-3).join(' | '));
        ok('ИИ не вызывается автоматически', afterLoad.aiPosts === 0, String(afterLoad.aiPosts));

        /* Переключатель «Неделя / Месяц» в карточке. */
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-days="7"]').click();return true;})()`);
        await sleep(900);
        const weekReport = await evaluate(`(function(){
          const choice=${blockExpr('choice')};
          const plot=choice&&choice.querySelector('.hd-qdyn-plot');
          return {
            pressed:[].slice.call(choice.querySelectorAll('[data-hd-qdyn-days]'))
              .filter(b=>b.getAttribute('aria-pressed')==='true').map(b=>b.getAttribute('data-hd-qdyn-days')),
            xTicks:choice.querySelectorAll('.hd-qdyn-tick-x').length,
            days:new Set([].slice.call(choice.querySelectorAll('.hd-qdyn-bar title'))
              .map(node=>String(node.textContent).split(':')[0])).size,
            span:plot?Number(plot.getAttribute('data-hd-qdyn-span')):0,
            svg:!!choice.querySelector('.hd-qdyn-chart svg')
          };
        })()`);
        ok('переключатель включил неделю', weekReport.pressed.join(',') === '7', weekReport.pressed.join(','));
        ok('в неделе ровно 7 дней с ответами на графике', weekReport.days === 7, String(weekReport.days));
        ok('за неделю окно и ось пересчитаны (7 дней, три подписи)',
            weekReport.span === 7 && weekReport.xTicks === 3,
            JSON.stringify({ span: weekReport.span, ticks: weekReport.xTicks }));
        const afterWeek = await requests();
        ok('переключение на неделю — ровно один запрос days=7',
            afterWeek.requests.filter((entry) => /days=7/.test(entry.query)).length === 1,
            String(afterWeek.requests.filter((entry) => /days=7/.test(entry.query)).length));

        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-days="30"]').click();return true;})()`);
        await sleep(400);
        const afterBack = await requests();
        ok('возврат на 30 дней берётся из кэша (без нового запроса)',
            afterBack.requests.filter((entry) => /days=30/.test(entry.query)).length === 8,
            String(afterBack.requests.filter((entry) => /days=30/.test(entry.query)).length));

        /* Скриншоты экрана опроса: шапка с кнопкой ИИ и блок «Ответы по датам». */
        await screenshot('02-survey-head-1440-dark.png', 1440, 960);
        await screenshot('02b-survey-head-390-dark.png', 390, 844);
        await screenshot('02c-survey-actions-390-dark.png', 390, 844,
            "document.querySelector('.hd-survey-actions').scrollIntoView({block:'center'}); true");
        await screenshot('03-question-dynamics-1440-dark.png', 1440, 960,
            "document.querySelector('[data-hd-question]')"
            + ".scrollIntoView({block:'center'}); true");
        await screenshot('03b-question-dynamics-390-dark.png', 390, 844,
            "document.querySelector('[data-hd-question]')"
            + ".scrollIntoView({block:'start'}); true");

        /* Подбор диапазона на 390 px: окно тех же данных должно остаться
           подогнанным, а график — без горизонтального скролла. */
        await viewport(390, 844);
        await sleep(500);
        const narrowFit = await evaluate(`(function(){
          const block=${blockExpr('yesno')};
          const holder=block.querySelector('[data-hd-qdyn-chart]');
          const canvas=block.querySelector('.hd-qdyn-canvas');
          const state=block.querySelector('[data-hd-qdyn-state]');
          if(!canvas)return {missingCanvas:true,holder:(holder&&holder.innerHTML||'').slice(0,220),
            stateText:state?state.textContent.trim():'',blocks:document.querySelectorAll('[data-hd-question]').length};
          const grids=[].slice.call(block.querySelectorAll('.hd-qdyn-grid'));
          const left=Math.min.apply(null,grids.map(g=>Number(g.getAttribute('x1'))));
          const right=Math.max.apply(null,grids.map(g=>Number(g.getAttribute('x2'))));
          const dots=[].slice.call(block.querySelectorAll('.hd-qdyn-dot'))
            .map(d=>Number(d.getAttribute('cx'))).sort((a,b)=>a-b);
          const box=canvas.getBoundingClientRect();
          return {
            first:(dots[0]-left)/(right-left),
            last:(dots[dots.length-1]-left)/(right-left),
            canvasW:Math.round(box.width),
            canvasH:Math.round(box.height),
            overflow:document.documentElement.scrollWidth>document.documentElement.clientWidth+1
          };
        })()`);
        ok('390 px: диапазон по-прежнему подстроен по данным',
            narrowFit.first >= 0.05 && narrowFit.first <= 0.22
                && narrowFit.last >= 0.78 && narrowFit.last <= 0.99,
            JSON.stringify(narrowFit));
        ok('390 px: график 150 px высотой и без горизонтального скролла',
            Math.abs(narrowFit.canvasH - 150) <= 1 && !narrowFit.overflow,
            JSON.stringify(narrowFit));
        await screenshot('03c-dynamics-yesno-390-dark.png', 390, 844,
            "document.querySelector('[data-hd-question-kind=\"yesno\"]')"
            + ".scrollIntoView({block:'start'}); true");
        await viewport(1440, 960);
        await sleep(400);
        await screenshot('03e-dynamics-multiple-1440-dark.png', 1440, 960,
            "document.querySelector('[data-hd-question-kind=\"multiple\"]')"
            + ".scrollIntoView({block:'center'}); true");
        await screenshot('03f-dynamics-likert-1440-dark.png', 1440, 960,
            "document.querySelector('[data-hd-question-kind=\"likert\"]')"
            + ".scrollIntoView({block:'center'}); true");

        /* ═══ Ошибка эндпоинта динамики: «Нет данных за период» + «Повторить» ═══
           Ошибка не должна выглядеть как пустой ответ: текст тот же, но рядом
           есть кнопка и data-hd-qdyn-state="error", а пустой ответ кнопки не
           имеет. После «Повторить» (эндпоинт снова жив) график возвращается. */
        await control('dyn=503');
        await evaluate("(function(){const c=hdQdynCache();Object.keys(c).forEach(k=>delete c[k]);return true;})()");
        await evaluate("(function(){hdPatientRenderSurvey(document.querySelector('[data-hd-patient-body]'));return true;})()");
        const errorReady = await waitFor("[].slice.call(document.querySelectorAll('[data-hd-qdyn-state]'))"
            + ".filter(s=>s.getAttribute('data-hd-qdyn-state')==='error').length===7", 15000);
        ok('503 динамики — «Нет данных за период» у семи вопросов', errorReady);
        const errorReport = await evaluate(`(function(){
          const states=[].slice.call(document.querySelectorAll('[data-hd-qdyn-state]'));
          return {
            errors: states.filter(s=>s.getAttribute('data-hd-qdyn-state')==='error').length,
            empties: states.filter(s=>s.getAttribute('data-hd-qdyn-state')==='empty').length,
            retries: document.querySelectorAll('[data-hd-qdyn-retry]').length,
            errorText: states.filter(s=>s.getAttribute('data-hd-qdyn-state')==='error')
              .map(s=>s.textContent.trim())[0]||''
          };
        })()`);
        ok('ошибка показывает «Нет данных за период» и «Повторить»',
            /Нет данных за период/.test(errorReport.errorText) && errorReport.retries >= 7,
            JSON.stringify(errorReport));
        ok('пустой ответ не путается с ошибкой: у вопроса без данных нет «Повторить»',
            errorReport.empties === 1 && errorReport.retries === errorReport.errors,
            JSON.stringify(errorReport));
        await screenshot('03d-dynamics-error-1440-dark.png', 1440, 960,
            "document.querySelector('[data-hd-question]')"
            + ".scrollIntoView({block:'center'}); true");
        await control('dyn=ok');
        await evaluate(`(function(){
          const state=document.querySelector('[data-hd-qdyn-state="error"]');
          const retry=state&&state.parentNode.querySelector('[data-hd-qdyn-retry]');
          if(retry)retry.click();
          return !!retry;
        })()`);
        const retryReady = await waitFor(`(function(){
          const choice=${blockExpr('choice')};
          return !!(choice&&choice.querySelector('.hd-qdyn-chart svg')
            &&!choice.querySelector('[data-hd-qdyn-state="error"]'));
        })()`, 8000);
        ok('«Повторить» у вопроса возвращает график', retryReady);
        await sleep(500);

        /* ═══ Модальное окно графика ═══ */
        const modalReport = await evaluate(`(function(){
          const block=${blockExpr('choice')};
          block.querySelector('[data-hd-qdyn-canvas]').click();
          return true;
        })()`);
        ok('клик по графику вызвал открытие окна (без ошибки)', modalReport === true);
        const modalOpened = await waitFor("!!document.querySelector('[data-hd-qdyn-modal]')", 5000);
        ok('модальное окно графика открылось', modalOpened);
        await sleep(500);
        const modal = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          if(!root)return {};
          const panel=root.querySelector('.hd-qdyn-modal-panel');
          const canvas=root.querySelector('.hd-qdyn-canvas');
          const plot=root.querySelector('.hd-qdyn-plot');
          const box=canvas?canvas.getBoundingClientRect():null;
          return {
            role:panel?panel.getAttribute('role'):'',
            ariaModal:panel?panel.getAttribute('aria-modal'):'',
            ariaLabel:panel?panel.getAttribute('aria-label'):'',
            titleId:panel?panel.getAttribute('aria-labelledby'):'',
            title:(root.querySelector('#hd-qdyn-modal-title')||{}).textContent||'',
            type:plot?plot.getAttribute('data-hd-qdyn-type'):'',
            legend:root.querySelectorAll('.hd-qdyn-legend li').length,
            svg:!!root.querySelector('.hd-qdyn-canvas svg'),
            days:[].slice.call(root.querySelectorAll('[data-hd-qdyn-modal-days]'))
              .filter(b=>b.getAttribute('aria-pressed')==='true')
              .map(b=>b.getAttribute('data-hd-qdyn-modal-days')),
            switchCount:root.querySelectorAll('[data-hd-qdyn-modal-days]').length,
            close:!!root.querySelector('[data-hd-qdyn-modal-close]'),
            canvasW:box?Math.round(box.width):0,
            canvasH:box?Math.round(box.height):0,
            panelW:panel?Math.round(panel.getBoundingClientRect().width):0,
            focusInside:!!(panel&&panel.contains(document.activeElement)),
            bodyLocked:document.documentElement.classList.contains('hd-qdyn-modal-open'),
            tooltips:root.querySelectorAll('title').length
          };
        })()`);
        ok('окно — role=dialog, aria-modal, заголовок вопроса и aria-label',
            modal.role === 'dialog' && modal.ariaModal === 'true'
                && /Как вы спали/.test(modal.ariaLabel)
                && /Как вы спали/.test(modal.title)
                && modal.titleId === 'hd-qdyn-modal-title',
            JSON.stringify({ role: modal.role, ariaModal: modal.ariaModal,
                label: modal.ariaLabel, title: modal.title }));
        ok('в окне тот же график (choice), легенда и подсказки при наведении',
            modal.type === 'choice' && modal.svg && modal.legend === 3
                && modal.tooltips > 3,
            JSON.stringify({ type: modal.type, svg: modal.svg, legend: modal.legend,
                tooltips: modal.tooltips }));
        ok('в окне свой переключатель 7/30 (сейчас 30)',
            modal.switchCount === 2 && modal.days.join(',') === '30',
            JSON.stringify({ count: modal.switchCount, days: modal.days }));
        ok('окно 900×420 и крестик, фокус внутри',
            modal.panelW >= 860 && modal.panelW <= 902 && modal.canvasH === 420
                && modal.close && modal.focusInside && modal.bodyLocked,
            JSON.stringify({ panelW: modal.panelW, canvasH: modal.canvasH,
                close: modal.close, focus: modal.focusInside }));
        await screenshot('04-modal-choice-1440-dark.png', 1440, 960);
        ok('скриншот окна снят (1440, тёмная тема)',
            fs.existsSync(path.join(auditDir, '04-modal-choice-1440-dark.png')));

        /* Esc закрывает. */
        await keyPress('Escape', false);
        ok('Esc закрывает окно', !(await evaluate("!!document.querySelector('[data-hd-qdyn-modal]')")));

        /* Клик мимо окна закрывает. */
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-canvas]').click();return true;})()`);
        await waitFor("!!document.querySelector('[data-hd-qdyn-modal]')", 4000);
        await evaluate("document.querySelector('[data-hd-qdyn-modal]').click(); true");
        await sleep(150);
        ok('клик мимо окна закрывает',
            !(await evaluate("!!document.querySelector('[data-hd-qdyn-modal]')")));

        /* Крестик закрывает. */
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-canvas]').click();return true;})()`);
        await waitFor("!!document.querySelector('[data-hd-qdyn-modal]')", 4000);
        await evaluate("document.querySelector('[data-hd-qdyn-modal-close]').click(); true");
        await sleep(150);
        ok('крестик закрывает окно',
            !(await evaluate("!!document.querySelector('[data-hd-qdyn-modal]')")));

        /* Фокус-трап: Tab с последнего элемента уходит на первый, Shift+Tab — обратно. */
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-canvas]').click();return true;})()`);
        await waitFor("!!document.querySelector('[data-hd-qdyn-modal]')", 4000);
        await sleep(250);
        const trapReport = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          const panel=root.querySelector('.hd-qdyn-modal-panel');
          const items=[].slice.call(panel.querySelectorAll('button'));
          items[items.length-1].focus();
          return {count:items.length,last:items[items.length-1]===document.activeElement};
        })()`);
        await keyPress('Tab', false);
        const afterTab = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          const items=[].slice.call(root.querySelectorAll('.hd-qdyn-modal-panel button'));
          return document.activeElement===items[0];
        })()`);
        ok('фокус-трап: Tab с последнего элемента уходит на первый',
            trapReport.last && afterTab, JSON.stringify({ trap: trapReport, tab: afterTab }));
        await keyPress('Tab', true);
        const afterShiftTab = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          const items=[].slice.call(root.querySelectorAll('.hd-qdyn-modal-panel button'));
          return document.activeElement===items[items.length-1];
        })()`);
        ok('фокус-трап: Shift+Tab с первого уходит на последний', afterShiftTab === true);

        /* Переключатель внутри окна меняет окно, а не карточку. */
        const modalWeek = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          root.querySelector('[data-hd-qdyn-modal-days="7"]').click();
          return true;
        })()`);
        await sleep(700);
        const modalWeekReport = await evaluate(`(function(){
          const root=document.querySelector('[data-hd-qdyn-modal]');
          const choice=${blockExpr('choice')};
          const plot=root&&root.querySelector('.hd-qdyn-plot');
          return {
            opened:!!root,
            pressed:[].slice.call(root.querySelectorAll('[data-hd-qdyn-modal-days]'))
              .filter(b=>b.getAttribute('aria-pressed')==='true')
              .map(b=>b.getAttribute('data-hd-qdyn-modal-days')),
            span:plot?Number(plot.getAttribute('data-hd-qdyn-span')):0,
            cardDays:[].slice.call(choice.querySelectorAll('[data-hd-qdyn-days]'))
              .filter(b=>b.getAttribute('aria-pressed')==='true')
              .map(b=>b.getAttribute('data-hd-qdyn-days'))
          };
        })()`);
        ok('переключатель в окне переключил окно на неделю (7 дней), карточка осталась на 30',
            modalWeek === true && modalWeekReport.opened
                && modalWeekReport.pressed.join(',') === '7' && modalWeekReport.span === 7
                && modalWeekReport.cardDays.join(',') === '30',
            JSON.stringify(modalWeekReport));
        await evaluate("document.querySelector('[data-hd-qdyn-modal-close]').click(); true");
        await sleep(200);

        /* Окно на 390 px: 92vw×60vh, без горизонтального скролла. */
        await viewport(390, 844);
        await sleep(400);
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-canvas]').click();return true;})()`);
        await waitFor("!!document.querySelector('[data-hd-qdyn-modal]')", 4000);
        await sleep(600);
        const modalNarrow = await evaluate(`(function(){
          const panel=document.querySelector('.hd-qdyn-modal-panel');
          const canvas=document.querySelector('.hd-qdyn-modal .hd-qdyn-canvas');
          const box=canvas?canvas.getBoundingClientRect():null;
          const expected={w:Math.round(window.innerWidth*0.92),h:Math.round(window.innerHeight*0.6)};
          return {
            panelW:panel?Math.round(panel.getBoundingClientRect().width):0,
            panelH:panel?Math.round(panel.getBoundingClientRect().height):0,
            canvasH:box?Math.round(box.height):0,
            expected:expected,
            overflow:document.documentElement.scrollWidth>document.documentElement.clientWidth+1
          };
        })()`);
        ok('390 px: окно 92vw×60vh, график внутри, без горизонтального скролла',
            modalNarrow.panelW === modalNarrow.expected.w
                && Math.abs(modalNarrow.panelH - modalNarrow.expected.h) <= 2
                && modalNarrow.canvasH > 150 && !modalNarrow.overflow,
            JSON.stringify(modalNarrow));
        await screenshot('04b-modal-choice-390-dark.png', 390, 844);
        await evaluate("document.querySelector('[data-hd-qdyn-modal-close]').click(); true");
        await sleep(200);
        await viewport(1440, 960);
        await sleep(300);

        /* Drag не открывает окно, короткий tap — открывает. */
        const dragReport = await evaluate(`(function(){
          const block=${blockExpr('choice')};
          const canvas=block.querySelector('[data-hd-qdyn-canvas]');
          canvas.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,clientX:120,clientY:640}));
          canvas.click();
          return !document.querySelector('[data-hd-qdyn-modal]');
        })()`);
        ok('прокрутка (сдвиг пальца) окно не открывает', dragReport === true);
        const tapReport = await evaluate(`(function(){
          const block=${blockExpr('choice')};
          const canvas=block.querySelector('[data-hd-qdyn-canvas]');
          canvas.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,clientX:120,clientY:640}));
          canvas.dispatchEvent(new MouseEvent('click',{bubbles:true,clientX:123,clientY:642}));
          return !!document.querySelector('[data-hd-qdyn-modal]');
        })()`);
        ok('короткий tap открывает окно', tapReport === true);
        /* Открытие не делает новых запросов динамики. */
        const beforeOpen = await requests();
        await evaluate("document.querySelector('[data-hd-qdyn-modal-close]').click(); true");
        await sleep(150);
        await evaluate(`(function(){${blockExpr('choice')}
          .querySelector('[data-hd-qdyn-canvas]').click();return true;})()`);
        await sleep(400);
        const afterOpen = await requests();
        ok('открытие окна не делает лишних запросов динамики',
            afterOpen.requests.length === beforeOpen.requests.length,
            String(afterOpen.requests.length - beforeOpen.requests.length));
        await evaluate("document.querySelector('[data-hd-qdyn-modal-close]').click(); true");
        await sleep(200);

        /* ═══ «Анализ от ИИ» ═══ */
        await viewport(1440, 960);
        await control('reset=1&ai=ok');
        const beforeAi = await requests();
        ok('до клика POST ИИ не было', beforeAi.aiPosts === 0, String(beforeAi.aiPosts));
        const aiAllowedPatient = await evaluate(`(function(){
          const oldAuth=sessionStorage.getItem('healthdiary_auth_v1');
          const oldRole=sessionStorage.getItem('healthdiary_login_role');
          sessionStorage.setItem('healthdiary_auth_v1',JSON.stringify({role:'patient'}));
          sessionStorage.setItem('healthdiary_login_role','patient');
          const allowed=hdAiAnalysisAllowed();
          if(oldAuth===null)sessionStorage.removeItem('healthdiary_auth_v1');
          else sessionStorage.setItem('healthdiary_auth_v1',oldAuth);
          if(oldRole===null)sessionStorage.removeItem('healthdiary_login_role');
          else sessionStorage.setItem('healthdiary_login_role',oldRole);
          return allowed;
        })()`);
        ok('кнопка ИИ положена только врачу/суперадмину (пациенту — нет)',
            aiAllowedPatient === false, String(aiAllowedPatient));
        await evaluate("document.querySelector('[data-hd-survey-ai]').click(); true");
        const panelOpened = await waitFor("!!document.querySelector('[data-hd-ai-dialog]')"
            + "&& !!document.querySelector('[data-hd-ai-dialog] .hd-ai-section')", 8000);
        ok('панель ИИ открылась и показала ответ', panelOpened);
        await sleep(250);
        const aiReport = await evaluate(`(function(){
          const panel=document.querySelector('[data-hd-ai-dialog]');
          if(!panel)return {};
          const text=panel.textContent||'';
          const dialog=panel.querySelector('[role="dialog"]');
          return {
            sections: [].slice.call(panel.querySelectorAll('.hd-ai-section h3')).map(h=>h.textContent.trim()),
            warning: /Это подсказка, не диагноз/.test(text),
            privacy: /персональные данные пациентов на сервис ИИ не отправляются/i.test(text),
            patterns: panel.querySelectorAll('.hd-ai-list li').length,
            description: !!panel.querySelector('.preview-description'),
            summary: /Ответы двух прохождений/.test(text),
            title: (panel.querySelector('.preview-title')||{}).textContent||'',
            scope: (panel.querySelector('[data-hd-ai-scope]')||{}).textContent||'',
            dialogLabel: dialog?dialog.getAttribute('aria-label'):''
          };
        })()`);
        const afterAi = await requests();
        const aiCall = afterAi.aiCalls && afterAi.aiCalls[0];
        ok('кнопка ИИ делает ровно один POST', afterAi.aiPosts === 1, String(afterAi.aiPosts));
        ok('POST ИИ ушёл с patientId из карточки пациента',
            !!aiCall && aiCall.method === 'POST' && aiCall.patientId === PATIENT_ID
                && aiCall.path === `/api/analytics/surveys/${TEMPLATE_ID}/ai-analysis`,
            JSON.stringify(afterAi.aiCalls));
        ok('окно подписано «по пациенту: Иван Петров» и без почты',
            /по пациенту: Иван Петров/.test(aiReport.scope)
                && !/@/.test(aiReport.scope) && !/example/i.test(aiReport.scope),
            aiReport.scope);
        ok('aria-label окна тоже говорит, по кому разбор',
            /по пациенту: Иван Петров/.test(aiReport.dialogLabel), aiReport.dialogLabel);
        ok('в панели есть сводка', aiReport.summary, JSON.stringify(aiReport));
        ok('в панели есть закономерности, связи и ограничения', aiReport.patterns >= 3,
            String(aiReport.patterns));
        ok('секции панели: Сводка, Динамика, Закономерности, Возможные связи, Ограничения',
            ['Сводка', 'Динамика', 'Закономерности', 'Возможные связи', 'Ограничения']
                .every((title) => aiReport.sections.indexOf(title) >= 0),
            aiReport.sections.join(','));
        ok('заглушка «Короткий разбор ответов…» убрана после ответа', !aiReport.description);
        ok('предупреждение «Это подсказка, не диагноз» на месте', aiReport.warning);
        ok('подпись про агрегированные данные без ПДн на месте', aiReport.privacy);
        await screenshot('05-ai-panel-1440-dark.png', 1440, 960);
        await screenshot('05b-ai-panel-390-dark.png', 390, 844);

        const closePanel = async () => {
            await evaluate("document.querySelector('[data-hd-ai-close]').click(); true");
            await waitFor("!document.querySelector('[data-hd-ai-dialog]')", 3000);
        };
        const openWithMode = async (mode) => {
            await closePanel();
            await control('ai=' + mode);
            await evaluate("document.querySelector('[data-hd-survey-ai]').click(); true");
            await waitFor("(function(){const p=document.querySelector('[data-hd-ai-dialog]');"
                + "return !!p&&(!!p.querySelector('.hd-ai-state')||!!p.querySelector('.hd-ai-section'));})()", 8000);
            await sleep(120);
            return evaluate(`(function(){
              const panel=document.querySelector('[data-hd-ai-dialog]');
              return {
                text:(panel&&panel.textContent)||'',
                state:panel&&panel.querySelector('.hd-ai-state')?panel.querySelector('.hd-ai-state').textContent.trim():'',
                retry:!!(panel&&panel.querySelector('[data-hd-ai-retry]')),
                sections:panel?[].slice.call(panel.querySelectorAll('.hd-ai-section h3')).map(h=>h.textContent.trim()):[],
                patterns:panel?panel.querySelectorAll('.hd-ai-list li').length:0,
                description:!!(panel&&panel.querySelector('.preview-description'))
              };
            })()`);
        };

        const state503 = await openWithMode('503');
        ok('503 — «ИИ не настроен» без JS-ошибки', /ИИ не настроен/.test(state503.text), state503.state);
        ok('503 — объяснение и «Повторить»',
            /администратору платформы/.test(state503.text) && state503.retry, state503.state);
        await screenshot('06-ai-503-1440-dark.png', 1440, 960);

        const state403 = await openWithMode('403');
        ok('403 — «Нет доступа»', /Нет доступа/.test(state403.text), state403.state);

        /* v291: сервер не нашёл пациента/опрос — показываем его сообщение,
           а не пустое окно и не «Анализ пуст». */
        const state404 = await openWithMode('404');
        ok('404 — сообщение «Пациент не найден» в окне',
            /Пациент не найден/.test(state404.text), state404.state);
        ok('404 — без «Повторить» (повтор того же запроса не поможет)',
            !state404.retry, state404.state);

        const stateNet = await openWithMode('net');
        ok('сетевая ошибка — «Сервер недоступен»', /Сервер недоступен/.test(stateNet.text), stateNet.state);
        ok('сетевая ошибка — есть «Повторить»', stateNet.retry);
        await screenshot('07-ai-network-390-dark.png', 390, 844);

        /* Пустой ответ и ответ из одной пунктуации: не «Анализ пуст» и не
           «Сводка: — , .», а честное «Не удалось разобрать ответ ИИ». */
        const emptyMessage = /Не удалось разобрать ответ ИИ — попробуйте ещё раз/;
        const stateEmpty = await openWithMode('empty');
        ok('пустой ответ ИИ — «Не удалось разобрать ответ ИИ — попробуйте ещё раз»',
            emptyMessage.test(stateEmpty.text), stateEmpty.state);
        ok('пустой ответ ИИ — есть «Повторить» и нет пустых секций',
            stateEmpty.retry && stateEmpty.sections.length === 0, stateEmpty.state);
        const stateBlank = await openWithMode('blank');
        ok('пустая сводка в ответе ИИ — «Не удалось разобрать ответ ИИ»',
            emptyMessage.test(stateBlank.text) && stateBlank.sections.length === 0,
            stateBlank.text.slice(0, 160));
        const statePunct = await openWithMode('punct');
        ok('ответ ИИ из одной пунктуации не печатается пунктуацией',
            emptyMessage.test(statePunct.text) && statePunct.sections.length === 0
                && statePunct.patterns === 0,
            statePunct.text.slice(0, 160));
        await screenshot('07b-ai-unparsed-1440-dark.png', 1440, 960);

        /* Ответ модели JSON-строкой внутри summary: живой случай, из-за
           которого в панели был виден сырой `{"summary":…}`. */
        const stateJson = await openWithMode('json');
        const jsonSections = ['Сводка', 'Динамика', 'Закономерности', 'Возможные связи', 'Ограничения'];
        ok('JSON-строка в summary не выводится как JSON',
            !/[{}]/.test(stateJson.text) && !/"summary"\s*:/.test(stateJson.text)
                && !/"patterns"\s*:/.test(stateJson.text) && !/\\"/.test(stateJson.text),
            stateJson.text.slice(0, 180));
        ok('из JSON-строки собраны все секции',
            jsonSections.every((title) => stateJson.sections.indexOf(title) >= 0),
            stateJson.sections.join(','));
        ok('сводка и закономерности из JSON видны текстом и списком',
            /Сводка из строки JSON/.test(stateJson.text) && stateJson.patterns >= 3,
            String(stateJson.patterns));
        ok('заглушка «Короткий разбор ответов…» не дублирует сводку из JSON',
            !stateJson.description);
        await screenshot('08-ai-json-1440-dark.png', 1440, 960);

        const stateJsonMd = await openWithMode('jsonmd');
        ok('JSON-строка в markdown тоже разворачивается, без сырых скобок',
            !/[{}]/.test(stateJsonMd.text) && !/"summary"\s*:/.test(stateJsonMd.text)
                && stateJsonMd.sections.indexOf('Сводка') >= 0
                && stateJsonMd.sections.indexOf('Закономерности') >= 0,
            stateJsonMd.text.slice(0, 180));

        const stateBroken = await openWithMode('broken');
        ok('неразобранный JSON показан текстом без скобок, ключей и кавычек',
            !/[{}]/.test(stateBroken.text) && !/"summary"\s*:/.test(stateBroken.text)
                && !/"patterns"\s*:/.test(stateBroken.text) && /Сломанный JSON/.test(stateBroken.text),
            stateBroken.text.slice(0, 180));

        /* v291: без patientId (старые данные, вызов вне карточки) — прежний
           общий разбор: запрос без query, окно подписано «по всем пациентам». */
        await control('reset=1&ai=ok');
        await evaluate("hdOpenSurveyAiAnalysis(" + JSON.stringify(TEMPLATE_ID)
            + ",'Базовый ежедневный опросник'); true");
        const generalOpened = await waitFor(
            "!!document.querySelector('[data-hd-ai-dialog] .hd-ai-section')", 8000);
        ok('общий разбор без patientId открылся', generalOpened);
        const generalReport = await evaluate(`(function(){
          const panel=document.querySelector('[data-hd-ai-dialog]');
          if(!panel)return {};
          const dialog=panel.querySelector('[role="dialog"]');
          return {
            scope:(panel.querySelector('[data-hd-ai-scope]')||{}).textContent||'',
            dialogLabel:dialog?dialog.getAttribute('aria-label'):'',
            summary:/Ответы двух прохождений/.test(panel.textContent||'')
          };
        })()`);
        const afterGeneral = await requests();
        const generalCall = afterGeneral.aiCalls && afterGeneral.aiCalls[0];
        ok('общий вызов ушёл без patientId',
            afterGeneral.aiPosts === 1 && !!generalCall
                && generalCall.patientId === null && generalCall.query === '',
            JSON.stringify(afterGeneral.aiCalls));
        ok('общий разбор подписан «по всем пациентам»',
            /по всем пациентам/.test(generalReport.scope)
                && generalReport.scope.indexOf('по пациенту') < 0,
            generalReport.scope);
        ok('aria-label общего разбора говорит «по всем пациентам»',
            /по всем пациентам/.test(generalReport.dialogLabel), generalReport.dialogLabel);
        ok('общий разбор показал сводку', generalReport.summary);
        await screenshot('05c-ai-all-patients-1440-dark.png', 1440, 960);
        await closePanel();

        /* Журнал и карточки пациента — без процентов заполненности. */
        await evaluate("hdPatientSetView('journal'); true");
        ok('журнал прохождений открылся', await waitFor("!!document.querySelector('[data-hd-journal-row]')", 5000));
        await screenshot('09-journal-1440-dark.png', 1440, 960);
        const journalReport = await evaluate(`(function(){
          const row=document.querySelector('[data-hd-journal-row]');
          return { text:(row&&row.textContent)||'', percent:/%/.test((row&&row.textContent)||'') };
        })()`);
        ok('в журнале нет процента заполненности', !journalReport.percent && /Отвечено/.test(journalReport.text),
            journalReport.text.trim());

        const overflow = await evaluate('document.documentElement.scrollWidth'
            + " > document.documentElement.clientWidth + 1");
        ok('на 390 px нет горизонтального скролла', !overflow);

        if (pageErrors.length) {
            pageErrors.forEach((text) => failures.push('ошибка страницы: ' + text));
        }
        console.log(JSON.stringify({
            graph: {
                blocks: graphReport.blocks,
                types: {
                    yesno: graphReport.yesno && graphReport.yesno.type,
                    choice: graphReport.choice && graphReport.choice.type,
                    multiple: graphReport.multiple && graphReport.multiple.type,
                    scale: graphReport.scale && graphReport.scale.type,
                    likert: graphReport.likert && graphReport.likert.type,
                    text: graphReport.text && graphReport.text.type
                },
                yesnoFit: graphReport.yesnoFit,
                yesnoPeriod: graphReport.yesno && graphReport.yesno.period,
                choiceStack: graphReport.choiceStack
            },
            week: weekReport,
            dynamicsError: errorReport,
            modal: modal,
            modalWeek: modalWeekReport,
            modalNarrow: modalNarrow,
            ai: {
                scope: aiReport.scope,
                dialogLabel: aiReport.dialogLabel,
                call: aiCall
            },
            aiGeneral: {
                scope: generalReport.scope,
                dialogLabel: generalReport.dialogLabel,
                call: generalCall
            },
            journal: journalReport,
            debugLogs: debugLogs.slice(-6),
            failures
        }, null, 2));
    } finally {
        if (cdp) {
            try { cdp.ws.close(); } catch { /* уже закрыт */ }
        }
        chrome.kill();
        await sleep(300);
        try { fs.rmSync(profileDir, { recursive: true, force: true }); } catch { /* занят */ }
        await new Promise((resolve) => server.close(resolve));
    }

    if (failures.length) {
        console.error('ПРОВАЛЕНО (' + failures.length + '): ' + failures.join('; '));
        process.exitCode = 1;
    } else {
        console.log('ВСЁ ЧИСТО — динамика, модальное окно, ИИ и карточка пациента в кабинете аналитика');
    }
}

main().catch((error) => {
    console.error('ОШИБКА:', error.message);
    process.exitCode = 1;
});
