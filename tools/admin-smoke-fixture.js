/* ------------------------------------------------ фикстура слоя данных */

const FIXTURE_TEXT = {};

FIXTURE_TEXT.fatigue = [
    '## 1. Что измеряет шкала',
    'Текст фикстуры: значения и формулировки условные, они не заменяют методику.',
    'Шкала оценивает субъективную выраженность усталости за последние семь дней по десяти пунктам.',
    'Пациент отмечает, насколько часто за неделю он чувствовал истощение, тяжесть в теле и снижение работоспособности.',
    'Шкала не является диагнозом и не заменяет лабораторные исследования.',
    '## 2. Как заполнять',
    'Ответы даются за последние семь дней, а не за день. Если состояние менялось, пациент выбирает среднюю выраженность.',
    'Пропускать пункты нельзя: неполный опросник не интерпретируется.',
    '## 3. Диапазоны и их смысл',
    'Низкий уровень: усталость появляется эпизодически и проходит после отдыха, повседневные дела выполняются без перерыва.',
    'Средний уровень: усталость заметна почти ежедневно, требуется пауза в середине дня, часть планов переносится.',
    'Высокий уровень: усталость не проходит после отдыха, обычная домашняя работа требует волевого усилия.',
    '## 4. Динамика',
    'Сравнивать имеет смысл опросники, заполненные с интервалом не меньше пяти-семи дней.',
    'Рост на два пункта и больше при одинаковых обстоятельствах считается заметным изменением.',
    '## 5. Что делать при разных уровнях',
    'При низком уровне: сохранять обычный режим, добавить короткие прогулки, проверить продолжительность сна.',
    'При среднем: распределить нагрузку по дням, планировать отдых заранее, вести дневник состояния.',
    'При высоком: обсудить состояние с врачом, проверить железо, витамин D и функцию щитовидной железы по назначению.',
    '## 6. Когда нужен врач срочно',
    'Усталость в сочетании с одышкой в покое, болью в груди, обмороками и потерей веса требует очной оценки.',
    'Внезапная слабость в одной половине тела, нарушение речи или зрения — повод вызвать скорую помощь.'
].join('\n');

FIXTURE_TEXT.sleep = [
    '## 1. Зачем памятка',
    'Памятка предназначена для пациентов с жалобами на трудности засыпания и ночные пробуждения.',
    'Она описывает бытовые привычки, которые влияют на сон, и не заменяет консультацию врача.',
    '## 2. Режим подъёма',
    'Время подъёма фиксируется и не меняется в выходные сильнее чем на час.',
    'Долгий сон днём сокращает давление сна к вечеру и затрудняет засыпание.',
    '## 3. Что убрать перед сном',
    'Кофеин прекращают за восемь часов до сна, алкоголь не используют как средство засыпания.',
    'Экран ярких устройств убирают за час, а свет в спальне делают приглушённым.',
    '## 4. Что помогает',
    'Прохладная спальня, проветривание, одинаковый ритуал из двух-трёх спокойных действий.',
    'Если засыпание не наступает за двадцать минут, пациент встаёт и возвращается в постель при появлении сонливости.',
    '## 5. Когда к врачу',
    'Остановки дыхания во сне, храп с паузами, сонливость за рулём и бессонница дольше месяца требуют консультации.'
].join('\n');

FIXTURE_TEXT.anxiety = [
    '## 1. Что оценивается',
    'Опросник описывает частоту тревожных симптомов за две недели.',
    'Учитываются физические проявления: дрожь, потливость, ощущение нехватки воздуха, учащённое сердцебиение.',
    '## 2. Особенности панической атаки',
    'Паническая атака развивается быстро, достигает пика за несколько минут и сопровождается страхом смерти или потери контроля.',
    'После эпизода пациенты часто избегают места и ситуации, связанные с приступом.',
    '## 3. Уровни',
    'Низкий уровень: отдельные эпизоды тревоги без избегающего поведения.',
    'Средний уровень: тревога мешает работе и сну, появляется избегание.',
    'Высокий уровень: приступы повторяются, формируется ограничительное поведение, требуется помощь специалиста.',
    '## 4. Что делать',
    'При нарастании симптомов используйте дыхание с удлинённым выдохом и технику заземления через органы чувств.',
    'Отказ от кофеина и обследования щитовидной железы — частые шаги в разборе состояния.',
    '## 5. Дифференциальная оценка',
    'Симптомы тревоги пересекаются с гипертиреозом, анемией, приёмом стимуляторов и абстиненцией.',
    'Учитывайте, что боль в груди при панике не исключает кардиальную причину.'
].join('\n');

FIXTURE_TEXT.redflags = [
    '## 1. Срочно вызывать врача',
    'Боль в груди дольше нескольких минут, одышка в покое, обморок, спутанность сознания.',
    'Внезапная слабость, асимметрия лица, нарушение речи, потеря зрения на одном глазу.',
    '## 2. В течение суток',
    'Температура с усилением боли, невозможность пить из-за тошноты, кровь в моче или стуле.',
    'Резкое ухудшение после начала нового препарата.',
    '## 3. Плановая консультация',
    'Постепенное снижение веса без объяснения, длительная усталость, стойкое повышение давления.',
    'Нарастающая тревога или снижение настроения дольше двух недель.',
    '## 4. Как говорить с врачом',
    'Опишите три вещи: когда началось, что меняется при нагрузке и что уже пробовали.',
    'Возьмите с собой дневник состояния и список препаратов.'
].join('\n');

FIXTURE_TEXT.rehab = [
    '## 1. Принцип постепенности',
    'Нагрузка растёт малыми шагами, а не рывком к прежнему режиму.',
    'Темп задаёт самочувствие: если усталость не проходит за сутки, шаг был слишком большим.',
    '## 2. Первый месяц',
    'Короткие прогулки по ровной поверхности, дыхательная гимнастика, обычные домашние дела без длинных перерывов на отдых.',
    '## 3. Второй и третий месяц',
    'Добавляется ходьба в умеренном темпе и упражнения с собственным весом, по два-три раза в неделю.',
    'Силовые упражнения начинают с одной-двух серий, прибавляя нагрузку не чаще раза в неделю.',
    '## 4. Контроль прогресса',
    'Дневник фиксирует пройденное расстояние, длительность упражнений и усталость до и после.',
    'Повторная оценка усталости по шкале удобна раз в две недели.'
].join('\n');

FIXTURE_TEXT.cases = [
    '## 1. Усталость после нагрузки',
    'Пациентка отмечает утомляемость к середине дня и необходимость отдыха после обычной прогулки.',
    'Через две недели дневника видно, что усталость связана с недосыпом в будни, а в выходные меньше.',
    'Такой рисунок меняет вопрос врача с «что пить» на «как выровнять режим сна».',
    '## 2. Тревога и соматика',
    'Пациент описывает приступ сердцебиения в транспорте и избегает поездок.',
    'Обследование сердца не выявило изменений, но боль в груди остаётся поводом для очной оценки при изменении характера.',
    '## 3. Боль и активность',
    'Хроническая боль снижает подвижность, снижение подвижности усиливает боль.',
    'Разрыв цикла начинается с коротких прогулок в удобное время, а не с силовых упражнений.'
].join('\n');

FIXTURE_TEXT.pain = [
    '## 1. Что оценивается',
    'Опросник фиксирует интенсивность боли, её влияние на сон и повседневные дела.',
    '## 2. Условные уровни',
    'Низкий уровень: боль редкая, не мешает сну.',
    'Средний уровень: боль почти ежедневно, требует перерыва в делах.',
    'Высокий уровень: боль ограничивает самообслуживание и сон.',
    '## 3. Что делать',
    'Фиксировать боль в дневнике, отмечать триггеры и реакцию на активность.',
    'При нарастании боли ночью, появлении онемения или слабости в ноге — обсудить с врачом.'
].join('\n');

FIXTURE_TEXT.surgery = [
    '## 1. До операции',
    'Список препаратов и аллергий, отказ от еды за указанное время, договорённость о сопровождающем.',
    '## 2. Первые сутки',
    'Ранняя мобилизация, дыхательные упражнения, обезболивание по назначению.',
    '## 3. Дома',
    'Ограничение подъёма тяжестей, ежедневная короткая ходьба, контроль шва.',
    '## 4. Когда звонить врачу',
    'Температура, усиление боли вместо её снижения, кровотечение, отёк конечности.'
].join('\n');

function hdAdmSurveyCatalog() {
    return [
        { id: 's-fatigue', title: 'Хроническая усталость', code: 'fatigue' },
        { id: 's-sleep', title: 'Нарушения сна', code: 'sleep' },
        { id: 's-anx', title: 'Тревожность и панические состояния', code: 'anxiety' },
        { id: 's-pain', title: 'Хроническая боль', code: 'pain' },
        { id: 's-rehab', title: 'Восстановление после обострения', code: 'rehab' }
    ];
}

function fixtureCards() {
    return [
        {
            code: 'fatigue',
            title: 'Карточка методики «Усталость, 10 пунктов»',
            methodologyVersionId: 'mv-fatigue-12',
            version: '1.2',
            scale: 'fatigue_total',
            rangeLabel: '0–10',
            ranges: [
                { label: 'низкий', from: 0, to: 3, meaning: 'усталость эпизодическая, проходит после отдыха' },
                { label: 'средний', from: 4, to: 6, meaning: 'усталость почти ежедневно, нужен перерыв в середине дня' },
                { label: 'высокий', from: 7, to: 10, meaning: 'усталость не проходит после отдыха, обычная работа требует усилия' }
            ],
            redFlags: ['одышка в покое', 'боль в груди', 'обморок', 'потеря веса', 'внезапная слабость'],
            actions: [
                'низкий: обычный режим, прогулки, проверка продолжительности сна',
                'средний: распределить нагрузку, планировать отдых, дневник состояния',
                'высокий: очный приём, разбор причин и лабораторных показателей по назначению'
            ],
            sources: ['d-fatigue#s1', 'd-fatigue#s3', 'd-redflags#s1'],
            paused: false,
            updatedAt: hdAdmIso(9, 11),
            updatedBy: 'Ирина Соколова'
        },
        {
            code: 'sleep',
            title: 'Карточка методики «Индекс качества сна»',
            methodologyVersionId: 'mv-sleep-9',
            version: '0.9',
            scale: 'sleep_index',
            rangeLabel: '0–21',
            ranges: [
                { label: 'норма', from: 0, to: 5, meaning: 'сон не нарушает дневное состояние' },
                { label: 'умеренно нарушен', from: 6, to: 14, meaning: 'трудности засыпания или ночные пробуждения' },
                { label: 'выраженно нарушен', from: 15, to: 21, meaning: 'сон мешает дневной активности' }
            ],
            redFlags: ['остановки дыхания во сне', 'сонливость за рулём'],
            actions: ['памятка по гигиене сна', 'при сохраняющихся жалобах — консультация врача'],
            sources: ['d-sleep#s2', 'd-sleep#s5'],
            paused: false,
            updatedAt: hdAdmIso(16, 15),
            updatedBy: 'Ирина Соколова'
        },
        {
            code: 'anxiety',
            title: 'Карточка методики «Тревога за две недели»',
            methodologyVersionId: 'mv-anx-4',
            version: '0.4',
            scale: 'anxiety_total',
            rangeLabel: '0–21',
            ranges: [
                { label: 'низкий', from: 0, to: 7, meaning: 'отдельные эпизоды без избегания' },
                { label: 'средний', from: 8, to: 14, meaning: 'тревога мешает работе и сну' },
                { label: 'высокий', from: 15, to: 21, meaning: 'приступы повторяются, нужно очное наблюдение' }
            ],
            redFlags: ['боль в груди', 'ощущение нехватки воздуха', 'страх смерти'],
            actions: ['дыхание с удлинённым выдохом', 'разбор соматических причин', 'при повторных приступах — к специалисту'],
            sources: ['d-anxiety#s3'],
            paused: true,
            pausedReason: 'фикстура: карточка снята с выдачи после разбора формулировок',
            updatedAt: hdAdmIso(3, 12),
            updatedBy: 'Ирина Соколова'
        }
    ];
}

function fixtureLetters() {
    return [
        {
            id: 'lt-1',
            at: hdAdmIso(1, 16),
            to: 'e.morozova@clinic.ru',
            toName: 'Елена Морозова',
            kind: 'rejected',
            docId: 'd-rehab',
            docTitle: 'Реабилитация после обострения: 12 недель',
            subject: 'HealthDiary: документ «Реабилитация после обострения: 12 недель» возвращён на доработку',
            body: 'Замечание: в разделе 3 не указано, кому адресованы силовые упражнения.',
            status: 'queued'
        },
        {
            id: 'lt-2',
            at: hdAdmIso(4, 10),
            to: 'e.morozova@clinic.ru',
            toName: 'Елена Морозова',
            kind: 'approved',
            docId: 'd-sleep',
            docTitle: 'Правила гигиены сна: памятка для пациентов',
            subject: 'HealthDiary: документ «Правила гигиены сна: памятка для пациентов» подключён к RAG',
            body: 'Документ проверен и участвует в поиске по опросу «Нарушения сна».',
            status: 'queued'
        }
    ];
}

/* ------------------------------------------------------- сборка фикстуры */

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
        submittedBy: config.submittedBy || { name: 'Елена Морозова', email: 'e.morozova@clinic.ru', role: 'clinician' },
        submittedAt: config.submittedAt || hdAdmIso(20, 9),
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

function buildFixture() {
    const surveys = hdAdmSurveyCatalog();
    const documents = [];

    const fatigue = hdAdmNewDocument({
        id: 'd-fatigue',
        title: 'Шкала оценки усталости при хронических заболеваниях',
        surveyId: 's-fatigue',
        status: 'indexed',
        rights: 'permitted',
        pageCount: 6,
        originalName: 'fatigue-scale-2024.pdf',
        originalKind: 'text',
        mimeType: 'application/pdf',
        text: FIXTURE_TEXT.fatigue,
        submittedBy: { name: 'Елена Морозова', email: 'e.morozova@clinic.ru', role: 'clinician' },
        submittedAt: hdAdmIso(34, 11),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(33, 12),
        history: [
            { at: hdAdmIso(34, 11), by: 'Елена Морозова', action: 'upload', note: 'Загружен PDF, 6 страниц' },
            { at: hdAdmIso(33, 12), by: 'Ирина Соколова', action: 'approve', note: 'Проверено, подключено к RAG' },
            { at: hdAdmIso(12, 15), by: 'Ирина Соколова', action: 'edit-chunk', note: 'Уточнена формулировка раздела 5' }
        ]
    });
    documents.push(fatigue);

    documents.push(hdAdmNewDocument({
        id: 'd-sleep',
        title: 'Правила гигиены сна: памятка для пациентов',
        surveyId: 's-sleep',
        status: 'indexed',
        rights: 'permitted',
        pageCount: 3,
        originalName: 'sleep-hygiene.docx',
        originalKind: 'text',
        mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        text: FIXTURE_TEXT.sleep,
        submittedAt: hdAdmIso(19, 9),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(18, 10),
        history: [{ at: hdAdmIso(18, 10), by: 'Ирина Соколова', action: 'approve', note: 'Подключено к RAG' }]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-anxiety',
        title: 'ПАС: интерпретация уровней тревоги',
        surveyId: 's-anx',
        status: 'chunked',
        rights: 'permitted',
        pageCount: 5,
        originalName: 'anxiety-levels.md',
        originalKind: 'text',
        mimeType: 'text/markdown',
        text: FIXTURE_TEXT.anxiety,
        submittedAt: hdAdmIso(11, 14),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(10, 10),
        notes: 'Ждёт публикации: карточка методики снята с выдачи, документ пока не в индексе.',
        history: [
            { at: hdAdmIso(10, 10), by: 'Ирина Соколова', action: 'approve', note: 'Текст принят' },
            { at: hdAdmIso(3, 12), by: 'Ирина Соколова', action: 'card-pause', note: 'Карточка anxiety снята с выдачи' }
        ]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-redflags',
        title: 'Красные флаги: когда нужен врач срочно',
        surveyId: 's-fatigue',
        status: 'indexed',
        rights: 'permitted',
        pageCount: 2,
        originalName: 'red-flags.txt',
        mimeType: 'text/plain',
        text: FIXTURE_TEXT.redflags,
        submittedAt: hdAdmIso(27, 8),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(26, 9),
        history: [{ at: hdAdmIso(26, 9), by: 'Ирина Соколова', action: 'approve', note: 'Подключено к RAG' }]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-rehab',
        title: 'Реабилитация после обострения: 12 недель',
        surveyId: 's-rehab',
        status: 'rejected',
        rights: 'unknown',
        pageCount: 4,
        originalName: 'rehab-12-weeks.pdf',
        originalKind: 'text',
        mimeType: 'application/pdf',
        text: FIXTURE_TEXT.rehab,
        submittedAt: hdAdmIso(2, 15),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(1, 16),
        review: {
            comment: 'В разделе 3 не указано, кому адресованы силовые упражнения, и не подтверждены права на публикацию.',
            items: ['rights', 'qa-missing'],
            at: hdAdmIso(1, 16)
        },
        history: [{ at: hdAdmIso(1, 16), by: 'Ирина Соколова', action: 'reject', note: 'Возвращено врачу' }]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-cases',
        title: 'Клинические случаи: усталость и бессонница',
        surveyId: 's-fatigue',
        status: 'chunked',
        rights: 'restricted',
        pageCount: 7,
        originalName: 'cases-fatigue-insomnia.pdf',
        originalKind: 'text',
        mimeType: 'application/pdf',
        text: FIXTURE_TEXT.cases,
        submittedAt: hdAdmIso(41, 13),
        reviewedBy: 'Ирина Соколова',
        reviewedAt: hdAdmIso(40, 9),
        notes: 'Внутренний разбор: права не позволяют отдавать в ответы пациентам.',
        history: [{ at: hdAdmIso(40, 9), by: 'Ирина Соколова', action: 'approve', note: 'Разрешено только для внутреннего чтения' }]
    }));

    /* Заявки, которые ждут администратора. */
    documents.push(hdAdmNewDocument({
        id: 'd-pain-new',
        title: 'Методика оценки боли: адаптация для пациентов',
        surveyId: 's-pain',
        status: 'uploaded',
        rights: 'permitted',
        pageCount: 3,
        originalName: 'pain-assessment-2025.pdf',
        originalKind: 'text',
        mimeType: 'application/pdf',
        text: FIXTURE_TEXT.pain,
        submittedAt: hdAdmIso(0, 9),
        history: [{ at: hdAdmIso(0, 9), by: 'Елена Морозова', action: 'upload', note: 'Заявка врача: прошу подключить к опросу по боли' }]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-surgery-new',
        title: 'Памятка после операции: первые две недели',
        surveyId: 's-rehab',
        status: 'uploaded',
        rights: 'permitted',
        pageCount: 2,
        originalName: 'post-op-memo.docx',
        originalKind: 'docx',
        mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
        text: FIXTURE_TEXT.surgery,
        submittedAt: hdAdmIso(0, 14),
        history: [{ at: hdAdmIso(0, 14), by: 'Елена Морозова', action: 'upload', note: 'Заявка врача' }]
    }));

    documents.push(hdAdmNewDocument({
        id: 'd-scan-failed',
        title: 'Шкала тревоги: скан без текстового слоя',
        surveyId: 's-anx',
        status: 'failed',
        rights: 'unknown',
        pageCount: 4,
        originalName: 'anxiety-scan.pdf',
        originalKind: 'text',
        mimeType: 'application/pdf',
        text: '',
        submittedAt: hdAdmIso(1, 11),
        warnings: ['Текст не извлечён: скан без текстового слоя (пустые страницы 1–4).'],
        history: [{ at: hdAdmIso(1, 11), by: 'Елена Морозова', action: 'upload', note: 'Загружен скан' }]
    }));

    return {
        version: 201,
        createdAt: hdAdmIso(120, 9),
        me: { name: 'Ирина Соколова', role: 'admin', email: 'kb-admin@healthdiary.ru', initials: 'ИС' },
        settings: {
            fourEyes: true,
            notifyClinician: true,
            mailFrom: 'kb@healthdiary.ru',
            embeddingModel: 'GigaChat embeddings',
            rrfK: 60,
            topK: 5
        },
        surveys: surveys,
        cards: fixtureCards(),
        documents: documents,
        snapshots: [],
        killSwitches: [],
        letters: fixtureLetters(),
        audit: [],
        importedSources: []
    };
}


/* Фикстура: собираем опубликованный снимок v11 из документов, которые уже
   помечены как «в RAG». Проверки ниже ожидают, что текущий снимок — v11. */
function seedFixtureSnapshot() {
    const state = hdAdm.state;
    const docs = state.documents.filter(doc => doc.status === 'indexed' || doc.status === 'chunked');
    docs.forEach(doc => {
        if (!doc.chunks.length) doc.chunks = hdAdmChunkDocument(doc);
        if (doc.status !== 'indexed') return;
        if (!doc.qa.length) hdAdmGenerateQa(doc);
        /* Часть пар уже проверена человеком, часть остаётся на разбор. */
        doc.qa.forEach((pair, index) => {
            if (index % 3 === 0) return;
            pair.state = 'approved';
            pair.reviewedBy = 'Ирина Соколова';
            pair.reviewedAt = hdAdmIso(6 + index, 17);
        });
    });

    /* Конфликт диапазонов: два раздела объясняют перекрывающиеся полосы шкалы. */
    const anxiety = hdAdmDocument('d-anxiety');
    if (anxiety && anxiety.chunks.length >= 3) {
        const target = anxiety.chunks[2];
        anxiety.qa.push({
            id: 'q-anxiety-1',
            chunkId: target.id,
            question: 'Что означает средний уровень тревоги?',
            answer: 'Средний уровень означает, что тревога мешает работе и сну и появляется избегание ситуаций.',
            answerType: 'interpretation',
            scale: 'anxiety_total',
            covers: { from: 8, to: 14 },
            state: 'draft',
            generatedBy: 'фикстура',
            reviewedBy: '',
            reviewedAt: '',
            stale: false
        }, {
            id: 'q-anxiety-2',
            chunkId: target.id,
            question: 'Когда тревогу уже нельзя считать лёгкой?',
            answer: 'Верхняя часть среднего диапазона: эпизоды повторяются, появляется избегание, страдает сон и работа.',
            answerType: 'interpretation',
            scale: 'anxiety_total',
            covers: { from: 11, to: 14 },
            state: 'draft',
            generatedBy: 'фикстура',
            reviewedBy: '',
            reviewedAt: '',
            stale: false
        });
        hdAdmRecountQa();
    }
    const indexed = state.documents.filter(doc => doc.status === 'indexed');
    const snapshot = {
        version: 11,
        at: hdAdmIso(6, 18),
        by: 'Ирина Соколова',
        note: 'Плановое обновление после проверки методик',
        chunks: {},
        qa: {},
        cards: {},
        counts: {}
    };
    indexed.forEach(doc => {
        doc.chunks.forEach(chunk => {
            snapshot.chunks[chunk.id] = { rev: chunk.rev, text: chunk.text, heading: chunk.heading, docId: doc.id };
        });
        doc.qa.forEach(pair => {
            snapshot.qa[pair.id] = { state: pair.state, docId: doc.id };
        });
    });
    state.cards.forEach(card => {
        snapshot.cards[card.code] = card.version;
    });
    snapshot.counts = hdAdmSnapshotCounts(snapshot);
    state.snapshots = [snapshot];
    hdAdm.state.snapshots = state.snapshots;
}


/* Применить фикстуру: пустое состояние панели + стартовый снимок v11. */
function applyFixture() {
    hdAdm.state = buildFixture();
    seedFixtureSnapshot();
    /* Несколько стартовых записей журнала: проверка «аудит пишет действия»
       должна видеть заполненный журнал ещё до действий теста. */
    [
        { at: hdAdmIso(18, 10), action: 'approve', object: 'd-sleep', details: 'Подключено к RAG, 5 чанков' },
        { at: hdAdmIso(18, 10), action: 'qa-approve', object: 'd-sleep', details: 'Утверждено 4 пары' },
        { at: hdAdmIso(12, 15), action: 'edit-chunk', object: 'd-fatigue', details: 'Раздел 5: уточнена формулировка' },
        { at: hdAdmIso(10, 10), action: 'approve', object: 'd-anxiety', details: 'Текст принят, публикация отложена' },
        { at: hdAdmIso(6, 18), action: 'publish', object: 'snapshot#11', details: 'Опубликовано 15 чанков' },
        { at: hdAdmIso(3, 12), action: 'card-pause', object: 'anxiety', details: 'Карточка снята с выдачи' },
        { at: hdAdmIso(1, 16), action: 'reject', object: 'd-rehab', details: 'Возвращено врачу, письмо поставлено в очередь' }
    ].forEach(entry => hdAdmLog(entry, true));
    hdAdmSave();
    return hdAdm.state;
}
