/* HealthDiary module: Creation wizard metadata/options and creator profile behavior.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v8 creation options ================= */
/* v149: расписание всегда живёт по московскому времени; custom (свой
   график) больше не создаётся — новые назначения получают daily/weekly/
   monthly/times, старые с mode:'custom' только читаются. */
const SCHEDULE_TIMEZONE='Europe/Moscow';
const SCHEDULE_MAX_TIMES=6;
const SCHEDULE_DEFAULT_TIMES=['09:00'];
function defaultStartSchedule(){
    return {mode:'daily',time:'09:00',times:SCHEDULE_DEFAULT_TIMES.slice(),days:[0,1,2,3,4,5,6],monthDay:1,timezone:SCHEDULE_TIMEZONE};
}
window.startSurveyIcon='leaf';
window.startSchedule=defaultStartSchedule();
function selectSurveyIcon(btn){document.querySelectorAll('.survey-icon-choice').forEach(x=>x.classList.remove('active'));btn.classList.add('active');window.startSurveyIcon=btn.dataset.icon}

/* Времена из списка #scheduleTimesList — значения без пустых строк. */
function scheduleTimeValues(){
    return [...document.querySelectorAll('#scheduleTimesList input')].map(input=>input.value).filter(Boolean);
}
/* Нормализация: только «ЧЧ:ММ», без дублей, по возрастанию, не больше шести. */
function normalizeScheduleTimes(values){
    const unique=[...new Set((values||[]).map(v=>String(v||'').trim()).filter(v=>/^\d{2}:\d{2}$/.test(v)))].sort();
    return unique.slice(0,SCHEDULE_MAX_TIMES);
}
function syncScheduleTimes(){
    const values=normalizeScheduleTimes(scheduleTimeValues());
    const schedule=window.startSchedule||{};
    schedule.times=values.length?values:SCHEDULE_DEFAULT_TIMES.slice();
    schedule.time=schedule.times[0];
    window.startSchedule=schedule;
}
function addScheduleTime(value='09:00'){
    const list=document.getElementById('scheduleTimesList');if(!list)return;
    if(list.querySelectorAll('input').length>=SCHEDULE_MAX_TIMES){window.showToast?.('Не больше шести времён в день');return}
    const row=document.createElement('div');row.className='schedule-time-item';
    const input=document.createElement('input');input.type='time';input.className='schedule-time-entry';input.value=value;
    input.addEventListener('input',syncScheduleTimes);
    input.addEventListener('change',syncScheduleTimes);
    const remove=document.createElement('button');remove.type='button';remove.className='schedule-remove-time';remove.textContent='×';remove.title='Убрать время';
    remove.onclick=()=>removeScheduleTime(remove);
    row.append(input,remove);list.appendChild(row);
    syncScheduleTimes();
}
function removeScheduleTime(button){
    const list=document.getElementById('scheduleTimesList');if(!list||!button)return;
    if(list.querySelectorAll('input').length<=1){window.showToast?.('Должно остаться хотя бы одно время');return}
    button.closest('.schedule-time-item')?.remove();
    syncScheduleTimes();
}
function renderScheduleTimes(values){
    const list=document.getElementById('scheduleTimesList');if(!list)return;
    list.innerHTML='';
    const times=normalizeScheduleTimes(values);
    (times.length?times:SCHEDULE_DEFAULT_TIMES).forEach(value=>addScheduleTime(value));
}
function openScheduleMenu(){
    const m=document.getElementById('scheduleModal'); if(!m)return;
    const s=window.startSchedule||{};
    setScheduleMode(s.mode||'daily',false);
    const t=document.getElementById('scheduleTime'); if(t)t.value=s.time||'09:00';
    const md=document.getElementById('monthlyDay'); if(md)md.value=s.monthDay||1;
    document.querySelectorAll('.weekday').forEach(b=>b.classList.toggle('active',(s.days||[]).includes(+b.dataset.day)));
    renderScheduleTimes(s.times&&s.times.length?s.times:[s.time||'09:00']);
    m.classList.add('open');m.setAttribute('aria-hidden','false');
}
function closeScheduleMenu(){const m=document.getElementById('scheduleModal');if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true')}}
function setScheduleMode(mode,reset=true){
    /* «Свой вариант» убран из интерфейса: старый опрос открывается как daily. */
    if(mode==='custom')mode='daily';
    document.querySelectorAll('.schedule-mode').forEach(b=>b.classList.toggle('active',b.dataset.mode===mode));
    ['weeklyDetails','monthlyDetails','timesDetails'].forEach(id=>document.getElementById(id)?.classList.add('hidden'));
    const single=document.getElementById('singleScheduleTimeRow');
    if(single)single.classList.toggle('hidden',mode==='times');
    if(mode==='weekly')document.getElementById('weeklyDetails')?.classList.remove('hidden');
    if(mode==='monthly')document.getElementById('monthlyDetails')?.classList.remove('hidden');
    if(mode==='times'){
        document.getElementById('timesDetails')?.classList.remove('hidden');
        const list=document.getElementById('scheduleTimesList');
        if(list&&!list.querySelector('input')){
            const times=(window.startSchedule?.times||[]).filter(Boolean);
            renderScheduleTimes(times.length?times:[window.startSchedule?.time||'09:00']);
        }
    }
    if(reset)window.startSchedule={...(window.startSchedule||{}),mode};
}
function toggleWeekday(btn){btn.classList.toggle('active')}
function scheduleLabel(s){
    if(!s)return ['Ежедневно','Каждый день'];
    if(s.mode==='weekly'){const days=(s.days||[]).map(i=>['Пн','Вт','Ср','Чт','Пт','Сб','Вс'][i]).join(', ');return ['Еженедельно',days||'Выберите дни'];}
    if(s.mode==='monthly')return ['Ежемесячно',`${s.monthDay||1}-го числа`];
    if(s.mode==='times'){
        const times=normalizeScheduleTimes(s.times&&s.times.length?s.times:[s.time]);
        return ['Несколько раз в день',times.length?times.join(', '):'Укажите время'];
    }
    /* Устаревший режим: новые опросы его не получают. */
    if(s.mode==='custom')return ['Свой график (устарел)',s.custom||'Задать описание'];
    return ['Ежедневно','Каждый день'];
}
/* Подпись в кнопке выбора: для times список времён уже в подписи. */
function applySchedule(){
    const mode=document.querySelector('.schedule-mode.active')?.dataset.mode||'daily';
    const days=[...document.querySelectorAll('.weekday.active')].map(b=>+b.dataset.day);
    const monthDay=+(document.getElementById('monthlyDay')?.value||1);
    let schedule;

    if(mode==='times'){
        const times=normalizeScheduleTimes(scheduleTimeValues());
        if(!times.length){window.showToast?.('Укажите хотя бы одно время');return}
        const previous=window.startSchedule||{};
        schedule={
            mode:'times',
            time:times[0],
            times,
            days:(previous.days&&previous.days.length)?previous.days:[0,1,2,3,4,5,6],
            monthDay:previous.monthDay||1,
            timezone:SCHEDULE_TIMEZONE
        };
    }else{
        schedule={
            mode,
            time:document.getElementById('scheduleTime')?.value||'09:00',
            days,
            monthDay,
            timezone:SCHEDULE_TIMEZONE
        };
    }

    /* v249: «Повторные прохождения» больше не часть расписания — у них своя
       модалка и свой шаг мастера. Здесь сохраняются только режим, время и дни. */
    window.startSchedule=schedule;
    const [title,summary]=scheduleLabel(schedule);
    document.getElementById('schedulePickerTitle').textContent=title;
    document.getElementById('schedulePickerSummary').textContent=mode==='times'?summary:`${summary} · ${schedule.time}`;
    document.getElementById('startType').value=title;
    if(typeof hdRepeatSyncSummary==='function')hdRepeatSyncSummary();
    closeScheduleMenu();
}
function refreshSchedulePicker(){
    const s=window.startSchedule||{mode:'daily',time:'09:00'};
    const [title,sub]=scheduleLabel(s);
    const a=document.getElementById('schedulePickerTitle'),b=document.getElementById('schedulePickerSummary');
    if(a)a.textContent=title;
    if(b)b.textContent=s.mode==='times'?sub:`${sub} · ${s.time||'09:00'}`;
    const hidden=document.getElementById('startType');if(hidden)hidden.value=title;
    if(typeof hdRepeatSyncSummary==='function')hdRepeatSyncSummary();
}
/* ================= v246 — повторные прохождения (адаптивный режим) ================= */
/*
 * v249: настройка вынесена из модалки расписания в свою модалку #repeatModal.
 * v252: шаг 4 мастера убран — кнопка #repeatPicker стоит в «Основных данных»,
 * рядом с «Периодичностью», и открывает ту же модалку. В адаптивном режиме
 * появился период полного опроса: каждые N дней (как раньше), каждую неделю
 * (выбранный день недели) или каждый месяц (выбранное число).
 *
 * Куда попадают значения. Сервер читает их из `meta` определения плоскими
 * ключами `repeatMode` ('standard' | 'adaptive'), `repeatCycleDays` (1–365),
 * `repeatPeriod` ('days' | 'weekly' | 'monthly'), `repeatWeekday` (1–7,
 * Пн=1 … Вс=7) и `repeatMonthDay` (1–31) — контракт v252 для backend-сессии.
 * Нерелевантные периоду ключи сервер игнорирует (в режиме 'days' — weekday и
 * monthDay, в 'weekly' — cycleDays и monthDay, в 'monthly' — cycleDays и
 * weekday). Поэтому «источник истины» здесь — window.startRepeat, а
 * collectCreateMetaV27/__collectCreateMetaV29 (app-creation-flow.js) переносят
 * его в meta через hdRepeatMetaPatch().
 *
 * Порог повтора (v249) живёт не здесь, а у каждого вопроса — `q.repeatThreshold`
 * вместе с типом `q.repeatThresholdMode` ('percent' | 'absolute', v255). В
 * адаптивном режиме его задают в правой панели конструктора
 * (js/builder-form-polish.js). Глобального порога в модалке нет: ключ
 * `repeatLowScorePercent` из v246 больше не отправляется, а
 * `repeatLowScoreAbsolute` из v254 из экрана «Создание опроса» убран — в
 * определении остаются только пороги вопросов, шаблонный порог сервер держит
 * у себя (колонки repeat_low_score_percent / repeat_low_score_absolute).
 *
 * Когда ключи НЕ отправляются. `touched:false` — настройку никто не открывал:
 * определение остаётся без ключей, и сервер применяет свои значения по
 * умолчанию (standard/7/days). Это важно для «Сохранить» без изменений: лишние
 * ключи в meta сделали бы определение отличным от опубликованного, и сервер
 * создал бы новую версию вместо ответа «Изменений нет» (v234). Как только
 * врач нажал «Сохранить» в модалке повторов или опрос пришёл с сервера/из
 * черновика с этими ключами, `touched:true` — и ключи едут в meta всегда,
 * в том числе `standard`: иначе опрос нельзя было бы вернуть из адаптивного
 * режима.
 */
const HD_REPEAT_DEFAULT_CYCLE_DAYS=7;
const HD_REPEAT_MIN_CYCLE_DAYS=1;
const HD_REPEAT_MAX_CYCLE_DAYS=365;
/* v252: период полного опроса в адаптивном режиме. */
const HD_REPEAT_DEFAULT_PERIOD='days';
const HD_REPEAT_PERIODS=['days','weekly','monthly'];
const HD_REPEAT_DEFAULT_WEEKDAY=1;   /* ISO: Пн=1 … Вс=7 */
const HD_REPEAT_MIN_WEEKDAY=1;
const HD_REPEAT_MAX_WEEKDAY=7;
const HD_REPEAT_DEFAULT_MONTH_DAY=1;
const HD_REPEAT_MIN_MONTH_DAY=1;
const HD_REPEAT_MAX_MONTH_DAY=31;
/* Подписи дней: короткая — для чипов и подписи кнопки, дательный падеж
   множественного числа — для строки статуса «по понедельникам». */
const HD_REPEAT_WEEKDAYS=['Пн','Вт','Ср','Чт','Пт','Сб','Вс'];
const HD_REPEAT_WEEKDAY_DATIVE=['понедельникам','вторникам','средам','четвергам','пятницам','субботам','воскресеньям'];
/* Глобальный порог v246 — исторический ключ. Только для чтения старых
   определений и сравнения с серверными значениями; не пишется. */
const HD_REPEAT_DEFAULT_PERCENT=50;
const HD_REPEAT_MIN_PERCENT=1;
const HD_REPEAT_MAX_PERCENT=100;
/* v255: шаблонный абсолютный порог (repeat_low_score_absolute, миграция 38)
   читается с сервера и переносится в meta как общий порог для вопросов без
   своего порога. Поля в модалке нет — порог задаётся у вопроса в конструкторе. */
const HD_REPEAT_MIN_ABSOLUTE=0;
const HD_REPEAT_MAX_ABSOLUTE=1000;
/* Черновик экрана «Данные опроса» (router.js, CREATE_DRAFT_KEY). */
const HD_REPEAT_DRAFT_KEY='healthdiary_create_draft_v1';

function hdRepeatDefaultState(){
    return {
        mode:'standard',
        cycleDays:HD_REPEAT_DEFAULT_CYCLE_DAYS,
        period:HD_REPEAT_DEFAULT_PERIOD,
        weekday:HD_REPEAT_DEFAULT_WEEKDAY,
        monthDay:HD_REPEAT_DEFAULT_MONTH_DAY,
        touched:false
    };
}
/* Значения блока до первого открытия модалки / до восстановления черновика. */
window.startRepeat=hdRepeatDefaultState();
function hdRepeatState(){
    const state=window.startRepeat;
    if(!state||typeof state!=='object')return (window.startRepeat=hdRepeatDefaultState());
    return state;
}
function hdRepeatResetState(){window.startRepeat=hdRepeatDefaultState();return window.startRepeat}
function hdRepeatText(text){return typeof hdT==='function'?hdT(text):text}
function hdRepeatNormalizeMode(value){
    return String(value==null?'':value).trim().toLowerCase()==='adaptive'?'adaptive':'standard';
}
function hdRepeatNormalizeCycleDays(value){
    const n=Math.round(Number(value));
    return Number.isFinite(n)&&n>=HD_REPEAT_MIN_CYCLE_DAYS&&n<=HD_REPEAT_MAX_CYCLE_DAYS?n:HD_REPEAT_DEFAULT_CYCLE_DAYS;
}
/* v252: период — только три значения; всё остальное (включая старые
   определения без ключа) читается как 'days'. */
function hdRepeatNormalizePeriod(value){
    const raw=String(value==null?'':value).trim().toLowerCase();
    return HD_REPEAT_PERIODS.indexOf(raw)>=0?raw:HD_REPEAT_DEFAULT_PERIOD;
}
/* ISO-день недели: 1 = понедельник … 7 = воскресенье. */
function hdRepeatNormalizeWeekday(value){
    const n=Math.round(Number(value));
    return Number.isFinite(n)&&n>=HD_REPEAT_MIN_WEEKDAY&&n<=HD_REPEAT_MAX_WEEKDAY?n:HD_REPEAT_DEFAULT_WEEKDAY;
}
function hdRepeatNormalizeMonthDay(value){
    const n=Math.round(Number(value));
    return Number.isFinite(n)&&n>=HD_REPEAT_MIN_MONTH_DAY&&n<=HD_REPEAT_MAX_MONTH_DAY?n:HD_REPEAT_DEFAULT_MONTH_DAY;
}
/* Только для чтения legacy-ключа repeatLowScorePercent. */
function hdRepeatNormalizePercent(value){
    const n=Math.round(Number(value));
    return Number.isFinite(n)&&n>=HD_REPEAT_MIN_PERCENT&&n<=HD_REPEAT_MAX_PERCENT?n:HD_REPEAT_DEFAULT_PERCENT;
}
/* Абсолютный порог шаблона: целое 0…1000 или null. Нужен только для чтения
   поля сервера (GET /api/constructor/surveys/{id}) — в модалке поля нет. */
function hdRepeatNormalizeAbsolute(value){
    const text=String(value==null?'':value).trim();
    if(!text)return null;
    const n=Math.round(Number(text));
    return Number.isFinite(n)&&n>=HD_REPEAT_MIN_ABSOLUTE&&n<=HD_REPEAT_MAX_ABSOLUTE?n:null;
}
/* Переносит проверенные значения в состояние блока. Порогов (ни v246, ни
   v254) в состоянии нет: у каждого вопроса свои порог и тип (v249/v255). */
function hdRepeatRemember(next){
    const state=hdRepeatState();
    if(next&&typeof next==='object'){
        if(next.mode!==undefined)state.mode=hdRepeatNormalizeMode(next.mode);
        if(next.cycleDays!==undefined)state.cycleDays=hdRepeatNormalizeCycleDays(next.cycleDays);
        if(next.period!==undefined)state.period=hdRepeatNormalizePeriod(next.period);
        if(next.weekday!==undefined)state.weekday=hdRepeatNormalizeWeekday(next.weekday);
        if(next.monthDay!==undefined)state.monthDay=hdRepeatNormalizeMonthDay(next.monthDay);
        if(next.touched!==undefined)state.touched=!!next.touched;
    }
    return state;
}
/* Настройки из meta определения. Плоские ключи главнее объекта meta.repeat —
   ровно как в SurveyRepeatSettings.fromMeta на сервере. null — ключей нет.
   Определения до v252 знают только repeatCycleDays: для них период — 'days'
   (это же значение вернёт hdRepeatNormalizePeriod для отсутствующего ключа).
   lowScorePercent/lowScoreAbsolute возвращаются только как сведения о
   глобальных порогах: в модалке их полей нет (v255), порог задаётся у
   каждого вопроса в конструкторе. */
function hdRepeatFromMeta(meta){
    if(!meta||typeof meta!=='object')return null;
    const nested=meta.repeat&&typeof meta.repeat==='object'?meta.repeat:null;
    const aliases={
        repeatMode:'mode',
        repeatCycleDays:'cycleDays',
        repeatPeriod:'period',
        repeatWeekday:'weekday',
        repeatMonthDay:'monthDay',
        repeatLowScorePercent:'lowScorePercent',
        repeatLowScoreAbsolute:'lowScoreAbsolute'
    };
    const pick=key=>{
        const flat=meta[key];
        if(flat!==undefined&&flat!==null&&String(flat).trim()!=='')return flat;
        if(!nested)return undefined;
        const value=nested[aliases[key]];
        return value===undefined||value===null||String(value).trim()===''?undefined:value;
    };
    const mode=pick('repeatMode');
    const cycle=pick('repeatCycleDays');
    const period=pick('repeatPeriod');
    const weekday=pick('repeatWeekday');
    const monthDay=pick('repeatMonthDay');
    const percent=pick('repeatLowScorePercent');
    /* Абсолютный порог шаблона: undefined — ключа нет, null — «режим
       процентов», число — порог в баллах. */
    const absoluteRaw=meta.repeatLowScoreAbsolute!==undefined
        ?meta.repeatLowScoreAbsolute
        :(nested&&Object.prototype.hasOwnProperty.call(nested,'lowScoreAbsolute')?nested.lowScoreAbsolute:undefined);
    const hasAbsolute=absoluteRaw!==undefined;
    if(!hasAbsolute&&mode===undefined&&cycle===undefined&&period===undefined&&weekday===undefined&&monthDay===undefined&&percent===undefined)return null;
    return {
        mode:hdRepeatNormalizeMode(mode),
        cycleDays:hdRepeatNormalizeCycleDays(cycle),
        period:hdRepeatNormalizePeriod(period),
        weekday:hdRepeatNormalizeWeekday(weekday),
        monthDay:hdRepeatNormalizeMonthDay(monthDay),
        lowScorePercent:hdRepeatNormalizePercent(percent),
        lowScoreAbsolute:hdRepeatNormalizeAbsolute(absoluteRaw),
        touched:true
    };
}
/* Ключи для meta определения. Пустой объект — «настройка не принадлежит
   опросу» (см. блок `touched` выше в комментарии). v252: все пять ключей,
   включая нерелевантные периоду — сервер их игнорирует; так повторный выбор
   периода не теряет ранее заданные число/день.
   v249: без глобального порога.
   v255: без глобального абсолютного порога — `repeatLowScoreAbsolute` из
   этого экрана больше не отправляется, порог задаётся у вопроса в
   конструкторе (q.repeatThresholdMode/q.repeatThreshold). Если ключ уже был в
   определении, его сохраняет builder (hdApplyServerRepeatSettings), а при
   отсутствии сервер берёт значение колонки шаблона. */
function hdRepeatMetaPatch(){
    const state=hdRepeatState();
    if(!state.touched)return {};
    const patch={
        repeatMode:hdRepeatNormalizeMode(state.mode),
        repeatCycleDays:hdRepeatNormalizeCycleDays(state.cycleDays),
        repeatPeriod:hdRepeatNormalizePeriod(state.period),
        repeatWeekday:hdRepeatNormalizeWeekday(state.weekday),
        repeatMonthDay:hdRepeatNormalizeMonthDay(state.monthDay)
    };
    return patch;
}
/* Середина фразы после «Адаптивный: …» — по периоду. День недели в дательном
   падеже: «каждую неделю по понедельникам», число — «каждый месяц 15-го». */
function hdRepeatPeriodPhrase(state){
    const source=state&&typeof state==='object'?state:hdRepeatState();
    const period=hdRepeatNormalizePeriod(source.period);
    if(period==='weekly'){
        const weekday=hdRepeatNormalizeWeekday(source.weekday);
        const name=HD_REPEAT_WEEKDAY_DATIVE[weekday-1]||HD_REPEAT_WEEKDAY_DATIVE[HD_REPEAT_DEFAULT_WEEKDAY-1];
        return 'полный опрос каждую неделю по '+name;
    }
    if(period==='monthly'){
        const day=hdRepeatNormalizeMonthDay(source.monthDay);
        return 'полный опрос каждый месяц '+day+'-го';
    }
    const days=hdRepeatNormalizeCycleDays(source.cycleDays);
    const unit=typeof plural==='function'?plural(days,'день','дня','дней'):'дней';
    return 'полный опрос раз в '+days+' '+unit;
}
/* Короткая подпись для кнопки #repeatPicker: «Полный опрос раз в 7 дней»,
   «Полный опрос каждую неделю, Пн», «Полный опрос каждый месяц, 15-го». */
function hdRepeatShortPhrase(state){
    const source=state&&typeof state==='object'?state:hdRepeatState();
    const period=hdRepeatNormalizePeriod(source.period);
    if(period==='weekly'){
        const weekday=hdRepeatNormalizeWeekday(source.weekday);
        return 'Полный опрос каждую неделю, '+(HD_REPEAT_WEEKDAYS[weekday-1]||HD_REPEAT_WEEKDAYS[0]);
    }
    if(period==='monthly'){
        return 'Полный опрос каждый месяц, '+hdRepeatNormalizeMonthDay(source.monthDay)+'-го';
    }
    const days=hdRepeatNormalizeCycleDays(source.cycleDays);
    const unit=typeof plural==='function'?plural(days,'день','дня','дней'):'дней';
    return 'Полный опрос раз в '+days+' '+unit;
}
/* «Адаптивный: полный опрос раз в 7 дней» — по meta определения. '' у
   обычного опроса, поэтому конструктор показывает строку только когда она
   что-то объясняет. */
function hdRepeatStatusText(meta){
    const state=hdRepeatFromMeta(meta);
    if(!state||state.mode!=='adaptive')return '';
    return 'Адаптивный: '+hdRepeatPeriodPhrase(state);
}
/* Режим хранится на шаблоне (surveys.survey_templates.repeat_*), а не в
   definition, и GET /api/constructor/surveys/{id} отдаёт его отдельными
   полями. Переносим их в meta, чтобы «Данные опроса» показывали то, по чему
   реально ходят пациенты. Ключи НЕ добавляются, если в определении их нет,
   а настройка шаблона совпадает со значениями по умолчанию: иначе первое же
   «Сохранить» без правок записало бы новые ключи и сервер создал бы версию
   вместо «Изменений нет» (v234). v249: глобальный порог не пишется, только
   читается из payload/meta для проверки «значение по умолчанию».
   v252: период (repeatPeriod/repeatWeekday/repeatMonthDay) читается из
   payload, если сервер его отдаёт; значения по умолчанию — days/1/1 и в
   определение не добавляются, пока ключей там не было.
   v255: абсолютный порог — колонка шаблона repeat_low_score_absolute, в
   ответе отдельное поле repeatLowScoreAbsolute: число 0…1000 или null.
   Модалка его больше не редактирует (порог задаётся у вопроса), но ключ в
   meta сохраняется: так определение не «теряет» общий порог при сохранении
   из конструктора. Отсутствие поля означает «как в определении», поэтому
   проверяем hasOwnProperty, а не сравнение с null. */
function hdApplyServerRepeatSettings(meta,payload){
    if(!meta||typeof meta!=='object'||!payload||typeof payload!=='object')return meta;
    const rawMode=String(payload.repeatMode==null?'':payload.repeatMode).trim();
    if(!rawMode)return meta;
    const existing=hdRepeatFromMeta(meta);
    const mode=hdRepeatNormalizeMode(rawMode);
    const cycle=Number.isFinite(Number(payload.repeatCycleDays))
        ?hdRepeatNormalizeCycleDays(payload.repeatCycleDays)
        :(existing?existing.cycleDays:HD_REPEAT_DEFAULT_CYCLE_DAYS);
    const percent=Number.isFinite(Number(payload.repeatLowScorePercent))
        ?hdRepeatNormalizePercent(payload.repeatLowScorePercent)
        :(existing?existing.lowScorePercent:HD_REPEAT_DEFAULT_PERCENT);
    const period=payload.repeatPeriod===undefined||payload.repeatPeriod===null
        ?(existing?existing.period:HD_REPEAT_DEFAULT_PERIOD)
        :hdRepeatNormalizePeriod(payload.repeatPeriod);
    const weekday=payload.repeatWeekday===undefined||payload.repeatWeekday===null
        ?(existing?existing.weekday:HD_REPEAT_DEFAULT_WEEKDAY)
        :hdRepeatNormalizeWeekday(payload.repeatWeekday);
    const monthDay=payload.repeatMonthDay===undefined||payload.repeatMonthDay===null
        ?(existing?existing.monthDay:HD_REPEAT_DEFAULT_MONTH_DAY)
        :hdRepeatNormalizeMonthDay(payload.repeatMonthDay);
    const absoluteSpecified=Object.prototype.hasOwnProperty.call(payload,'repeatLowScoreAbsolute');
    const absolute=absoluteSpecified
        ?hdRepeatNormalizeAbsolute(payload.repeatLowScoreAbsolute)
        :(existing?existing.lowScoreAbsolute:null);
    const isDefault=mode==='standard'
        &&cycle===HD_REPEAT_DEFAULT_CYCLE_DAYS
        &&percent===HD_REPEAT_DEFAULT_PERCENT
        &&period===HD_REPEAT_DEFAULT_PERIOD
        &&weekday===HD_REPEAT_DEFAULT_WEEKDAY
        &&monthDay===HD_REPEAT_DEFAULT_MONTH_DAY
        &&absolute===null;
    if(!existing&&isDefault)return meta;
    meta.repeatMode=mode;
    meta.repeatCycleDays=cycle;
    /* Значения по умолчанию попадают в meta только если ключ уже был —
       иначе «Сохранить» без правок создал бы новую версию (v234). */
    if(period!==HD_REPEAT_DEFAULT_PERIOD||meta.repeatPeriod!==undefined)meta.repeatPeriod=period;
    if(weekday!==HD_REPEAT_DEFAULT_WEEKDAY||meta.repeatWeekday!==undefined)meta.repeatWeekday=weekday;
    if(monthDay!==HD_REPEAT_DEFAULT_MONTH_DAY||meta.repeatMonthDay!==undefined)meta.repeatMonthDay=monthDay;
    /* Абсолютный порог: число — новый режим порога; null приходит явно
       (ключ есть в шаблоне/ответе) и должен так же явно вернуть проценты. */
    if(absolute!==null||meta.repeatLowScoreAbsolute!==undefined)meta.repeatLowScoreAbsolute=absolute;
    return meta;
}
/* Есть ли у опроса баллы: адаптивный режим отбирает вопросы с «низким
   баллом», и без шкал/весов он будет работать как обычный. Правило то же,
   что у публикации (scoringConfigurationPresent в app-builder-core.js). */
function hdRepeatHasScoring(meta,questionList){
    if(!meta||typeof meta!=='object')return false;
    if(meta.scoring&&meta.scoring.enabled===false)return false;
    if(typeof scoringConfigurationPresent!=='function')return true;
    try{return !!scoringConfigurationPresent(meta.scoring||{},Array.isArray(questionList)?questionList:[])}catch(e){return true}
}
/* Есть ли у вопроса собственные баллы — та же логика, что у подсчёта:
   single/multiple/yesno оцениваются весами вариантов, scale/number/likert —
   значением ответа. Нужно подсказке «вопрос без баллов» в панели конструктора
   (v249), поэтому дублирует правила scoring-engine в одном месте. */
function hdRepeatQuestionScored(meta,question){
    if(!meta||typeof meta!=='object'||!question||typeof question!=='object')return false;
    if(meta.scoring&&meta.scoring.enabled===false)return false;
    if(question.scoringEnabled===false)return false;
    if(['single','multiple','yesno'].includes(question.type)){
        const expected=question.type==='yesno'?2:(Array.isArray(question.options)?question.options.length:0);
        if(!expected)return false;
        const weights=Array.isArray(question.optionWeights)?question.optionWeights.slice(0,expected):[];
        const complete=weights.length===expected&&weights.every(value=>value!==''&&value!==null&&value!==undefined&&Number.isFinite(Number(value)));
        return complete&&weights.some(value=>Number(value)!==0);
    }
    return ['scale','number','likert'].includes(question.type);
}
/* ── модалка «Повторные прохождения» (свой шаг мастера, v249) ───────── */
function hdRepeatEl(id){return document.getElementById(id)}
function hdRepeatModeButtons(){return [...document.querySelectorAll('#repeatModes .repeat-mode')]}
function clearRepeatError(id){
    const el=hdRepeatEl(id);
    if(!el)return;
    el.textContent='';
    el.classList.add('hidden');
}
function hdRepeatSetError(id,text){
    const el=hdRepeatEl(id);
    if(!el)return;
    el.textContent=text?hdRepeatText(text):'';
    el.classList.toggle('hidden',!text);
}
function hdRepeatShowErrors(result){
    const r=result||{};
    hdRepeatSetError('repeatCycleError',r.cycleBad?'Укажите целое число от 1 до 365 дней':'');
    hdRepeatSetError('repeatWeekdayError',r.weekdayBad?'Выберите день недели':'');
    hdRepeatSetError('repeatMonthDayError',r.monthDayBad?'Укажите число месяца от 1 до 31':'');
}
/* Первое сообщение об ошибке — для тоста (в модалке то же самое видно под
   полем). */
function hdRepeatErrorText(result){
    const r=result||{};
    if(r.cycleBad)return 'Период полного опроса — целое число от 1 до 365 дней';
    if(r.weekdayBad)return 'Выберите день недели полного опроса';
    if(r.monthDayBad)return 'Число месяца полного опроса — целое число от 1 до 31';
    return '';
}
/* Переключение «Обычные» / «Адаптивные» только показывает нужные поля:
   в состояние режим попадает по «Сохранить» в applyRepeatSettings(), поэтому
   «Отмена» ничего не меняет. */
function setRepeatMode(mode){
    const next=hdRepeatNormalizeMode(mode);
    hdRepeatModeButtons().forEach(btn=>{
        const active=btn.dataset.mode===next;
        btn.classList.toggle('active',active);
        btn.setAttribute('aria-pressed',active?'true':'false');
    });
    const details=hdRepeatEl('repeatDetails');
    if(details)details.classList.toggle('hidden',next!=='adaptive');
    if(next!=='adaptive')hdRepeatShowErrors({});
    hdRepeatSyncScoringHint();
}
/* v252: период полного опроса — «Каждые N дней» / «Каждую неделю» /
   «Каждый месяц». Показывает только нужный блок, как #weeklyDetails и
   #monthlyDetails в модалке расписания. Значение уходит в состояние тоже по
   «Сохранить». */
function hdRepeatPeriodButtons(){return [...document.querySelectorAll('#repeatPeriodTabs .repeat-period')]}
function setRepeatPeriod(period){
    const next=hdRepeatNormalizePeriod(period);
    hdRepeatPeriodButtons().forEach(btn=>{
        const active=btn.dataset.period===next;
        btn.classList.toggle('active',active);
        btn.setAttribute('aria-pressed',active?'true':'false');
    });
    const blocks={days:'repeatDaysBlock',weekly:'repeatWeeklyBlock',monthly:'repeatMonthlyBlock'};
    Object.keys(blocks).forEach(key=>hdRepeatEl(blocks[key])?.classList.toggle('hidden',key!==next));
}
function selectRepeatCycle(days){
    const normalized=hdRepeatNormalizeCycleDays(days);
    const input=hdRepeatEl('repeatCycleDays');
    if(input)input.value=String(normalized);
    clearRepeatError('repeatCycleError');
    syncRepeatCycleChips();
}
/* Активный чип 7/14/30 соответствует числу в поле «N». */
function syncRepeatCycleChips(){
    const input=hdRepeatEl('repeatCycleDays');
    const current=input?Math.round(Number(input.value)):hdRepeatState().cycleDays;
    document.querySelectorAll('#repeatCycleChips .repeat-chip').forEach(chip=>{
        const active=Number(chip.dataset.days)===current;
        chip.classList.toggle('active',active);
        chip.setAttribute('aria-pressed',active?'true':'false');
    });
}
/* День недели — один активный чип из семи. Значение ISO: Пн=1 … Вс=7
   (в расписании назначения дни нумеруются с нуля, здесь — по контракту meta). */
function selectRepeatWeekday(day){
    const next=hdRepeatNormalizeWeekday(day);
    document.querySelectorAll('#repeatWeekdays .repeat-weekday').forEach(chip=>{
        const active=Number(chip.dataset.weekday)===next;
        chip.classList.toggle('active',active);
        chip.setAttribute('aria-pressed',active?'true':'false');
    });
    clearRepeatError('repeatWeekdayError');
}
function syncRepeatWeekdayChips(){
    const weekday=hdRepeatNormalizeWeekday(hdRepeatState().weekday);
    document.querySelectorAll('#repeatWeekdays .repeat-weekday').forEach(chip=>{
        const active=Number(chip.dataset.weekday)===weekday;
        chip.classList.toggle('active',active);
        chip.setAttribute('aria-pressed',active?'true':'false');
    });
}
function hdRepeatActiveWeekday(){
    const active=document.querySelector('#repeatWeekdays .repeat-weekday.active');
    return active?Number(active.dataset.weekday):0;
}
/* Подсказка «в опросе нет баллов» — по выбранному в модалке режиму, а не по
   сохранённому: врач должен видеть её сразу при переключении на «Адаптивные».
   Рядом обновляется сводка «оцениваемых / без баллов»: порог задаётся у вопроса
   в конструкторе (v255), и без баллов адаптивный режим работать не сможет. */
function hdRepeatSyncScoringHint(){
    const hint=hdRepeatEl('repeatNoScoring');
    const selected=document.querySelector('#repeatModes .repeat-mode.active')?.dataset.mode||hdRepeatState().mode;
    const context=hdRepeatSurveyContext();
    const hasScores=hdRepeatHasScoring(context.meta,context.questions);
    if(hint)hint.classList.toggle('hidden',!(selected==='adaptive'&&!hasScores));
    hdRepeatSyncScoreStats();
}

/* ================= v249 — вопросы для адаптивного повтора: сводка и подсказка =================
 * Порог настраивается у каждого вопроса в конструкторе (v255): тип
 * `q.repeatThresholdMode` ('percent' | 'absolute') и значение
 * `q.repeatThreshold`. В модалке повторов остались только режим, период и
 * сводка «сколько вопросов вообще оценивается»: без баллов адаптивный режим
 * работает как обычный, и врач должен это видеть до сохранения.
 *
 * Вопросы приходят в window.__hdRepeatSurvey из черновика (router.js) или из
 * GET /api/constructor/surveys/{id}. Веса вариантов здесь больше не
 * редактируются (v255): это второй экран для той же модели q.optionWeights, а
 * править их нужно в «Настройках вариантов» конструктора.
 */
function hdRepeatSurveyContext(){
    const context=window.__hdRepeatSurvey;
    if(!context||typeof context!=='object')return {meta:{},questions:[]};
    return {
        meta:context.meta&&typeof context.meta==='object'?context.meta:{},
        questions:Array.isArray(context.questions)?context.questions:[]
    };
}
/* Сколько вопросов отбирается по баллам, а сколько нет. Правило одно и то же
   с подсчётом (hdRepeatQuestionScored) — второго списка «оцениваемых» нет. */
function hdRepeatScoreStats(){
    const context=hdRepeatSurveyContext();
    let scored=0,unscored=0;
    context.questions.forEach(question=>{
        if(!question||typeof question!=='object')return;
        if(hdRepeatQuestionScored(context.meta,question))scored+=1;
        else unscored+=1;
    });
    return {total:context.questions.length,scored,unscored};
}
function hdRepeatSyncScoreStats(){
    const el=hdRepeatEl('repeatScoreStats');
    if(!el)return;
    const stats=hdRepeatScoreStats();
    const text=stats.total
        ?hdRepeatText('Оцениваемых вопросов: '+stats.scored+', без баллов: '+stats.unscored)
        :hdRepeatText('В опросе пока нет вопросов — добавьте их в конструкторе, чтобы настроить баллы.');
    el.textContent=text;
    el.classList.toggle('is-empty',!stats.scored);
}
/* v252: подпись кнопки #repeatPicker в «Основных данных» — врач видит режим и
   период, не открывая модалку: «Обычные» + «Каждое прохождение — все
   вопросы» либо «Адаптивные» + «Полный опрос каждую неделю, Пн». */
function hdRepeatSyncPicker(){
    const title=hdRepeatEl('repeatPickerTitle');
    const summary=hdRepeatEl('repeatPickerSummary');
    if(!title&&!summary)return;
    const state=hdRepeatState();
    const adaptive=!!state.touched&&state.mode==='adaptive';
    if(title)title.textContent=adaptive?'Адаптивные':'Обычные';
    if(summary)summary.textContent=adaptive?hdRepeatShortPhrase(state):'Каждое прохождение — все вопросы';
}
/* Строка-индикатор под «Периодичностью» (если элемент есть на странице) и
   подпись кнопки #repeatPicker — обновляются вместе: вызовы остались прежними
   (applySchedule/refreshSchedulePicker/restoreCreateDraft). */
function hdRepeatSyncSummary(){
    const el=hdRepeatEl('startRepeatSummary');
    if(el){
        const state=hdRepeatState();
        const text=state.touched&&state.mode==='adaptive'?'Адаптивный режим: '+hdRepeatPeriodPhrase(state):'';
        el.textContent=text;
        el.classList.toggle('hidden',!text);
    }
    hdRepeatSyncPicker();
}
/* Заполняет модалку из состояния (открытие по кнопке #repeatPicker,
   восстановление черновика). */
function hdRepeatSyncUi(){
    const state=hdRepeatState();
    const cycle=hdRepeatEl('repeatCycleDays');
    if(cycle)cycle.value=String(hdRepeatNormalizeCycleDays(state.cycleDays));
    const monthDay=hdRepeatEl('repeatMonthDay');
    if(monthDay)monthDay.value=String(hdRepeatNormalizeMonthDay(state.monthDay));
    hdRepeatShowErrors({});
    syncRepeatWeekdayChips();
    setRepeatPeriod(state.period);
    setRepeatMode(state.mode);
    syncRepeatCycleChips();
    hdRepeatSyncScoringHint();
}
/* Проверка периода полного опроса. Проверяются все три поля, но блокирует
   сохранение только поле, относящееся к выбранному периоду: скрытое поле с
   недописанным числом не должно мешать. Порога в этой модалке больше нет
   (v255): он задаётся у каждого вопроса в конструкторе. ok:false — модалку
   не закрываем, ошибка показывается под полем и в тосте. */
function hdRepeatValidate(input){
    const source=input&&typeof input==='object'?input:{cycleDays:input};
    const period=hdRepeatNormalizePeriod(source.period);
    const cycleText=String(source.cycleDays==null?'':source.cycleDays).trim();
    const cycle=Math.round(Number(cycleText));
    const cycleOk=!!cycleText&&Number.isFinite(cycle)&&cycle>=HD_REPEAT_MIN_CYCLE_DAYS&&cycle<=HD_REPEAT_MAX_CYCLE_DAYS;
    const weekdayRaw=Math.round(Number(source.weekday));
    const weekdayOk=Number.isFinite(weekdayRaw)&&weekdayRaw>=HD_REPEAT_MIN_WEEKDAY&&weekdayRaw<=HD_REPEAT_MAX_WEEKDAY;
    const monthText=String(source.monthDay==null?'':source.monthDay).trim();
    const monthDay=Math.round(Number(monthText));
    const monthDayOk=!!monthText&&Number.isFinite(monthDay)&&monthDay>=HD_REPEAT_MIN_MONTH_DAY&&monthDay<=HD_REPEAT_MAX_MONTH_DAY;
    const cycleBad=period==='days'&&!cycleOk;
    const weekdayBad=period==='weekly'&&!weekdayOk;
    const monthDayBad=period==='monthly'&&!monthDayOk;
    return {
        ok:!cycleBad&&!weekdayBad&&!monthDayBad,
        period,
        cycleBad,
        weekdayBad,
        monthDayBad,
        cycleOk,
        weekdayOk,
        monthDayOk,
        cycleDays:cycleOk?cycle:HD_REPEAT_DEFAULT_CYCLE_DAYS,
        weekday:weekdayOk?weekdayRaw:HD_REPEAT_DEFAULT_WEEKDAY,
        monthDay:monthDayOk?monthDay:HD_REPEAT_DEFAULT_MONTH_DAY
    };
}
/* Открытие модалки кнопкой «Повторные прохождения» в «Основных данных». */
function openRepeatMenu(){
    const m=hdRepeatEl('repeatModal');
    if(!m)return;
    if(typeof closeScheduleMenu==='function')closeScheduleMenu();
    hdRepeatSyncUi();
    m.classList.add('open');m.setAttribute('aria-hidden','false');
}
function closeRepeatMenu(){
    const m=hdRepeatEl('repeatModal');
    if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true')}
}
/* «Сохранить» в модалке повторов: только режим.
   v2xx (план прохождений): поля периода/цикла из модалки убраны — расписание
   прохождений настраивается в конструкторе кнопкой «Настроить расписание».
   Поэтому при сохранении читается лишь выбранный режим, а прежние значения
   периода (cycleDays/period/weekday/monthDay) остаются в состоянии. Если в
   старом черновике или определении они были, hdRepeatMetaPatch запишет их
   обратно в meta — настройка не теряется молча, хотя в интерфейсе её больше
   не видно. Порог в meta не входит: `repeatThresholdMode`/`repeatThreshold`
   правятся у вопроса в конструкторе (v255). */
function applyRepeatSettings(){
    const state=hdRepeatState();
    const selected=document.querySelector('#repeatModes .repeat-mode.active')?.dataset.mode||'standard';
    const mode=hdRepeatNormalizeMode(selected);
    /* Разметки периода больше нет; ветка ниже работает, только если страница
       открыта со старой копией create.html (тогда поля ещё есть). */
    const legacyCycle=hdRepeatEl('repeatCycleDays');
    if(legacyCycle){
        const period=hdRepeatNormalizePeriod(document.querySelector('#repeatPeriodTabs .repeat-period.active')?.dataset.period||state.period);
        const result=hdRepeatValidate({
            period,
            cycleDays:legacyCycle.value,
            weekday:hdRepeatActiveWeekday(),
            monthDay:hdRepeatEl('repeatMonthDay')?.value
        });
        if(mode==='adaptive'){
            hdRepeatShowErrors(result);
            if(!result.ok){
                window.showToast?.(hdRepeatText(hdRepeatErrorText(result)));
                return false;
            }
        }
        hdRepeatShowErrors({});
        if(result.cycleOk)state.cycleDays=result.cycleDays;
        if(result.weekdayOk)state.weekday=result.weekday;
        if(result.monthDayOk)state.monthDay=result.monthDay;
        state.period=period;
    }
    state.mode=mode;
    state.touched=true;
    closeRepeatMenu();
    hdRepeatSyncSummary();
    window.showToast?.(hdRepeatText('Настройки повторных прохождений сохранены'));
    return true;
}

function resetCreationOptions(){
    /* v227: значения по умолчанию берутся из настроек кабинета архитектора
       («Настройки → Новый опрос»): доступ, периодичность и тип респондента.
       Если настроек в браузере нет, поведение прежнее — закрытый доступ,
       ежедневно, заполняет пациент. */
    const accessDefault=hdCreatorDefaultValue('defaultAccess');
    const respondentDefault=hdCreatorDefaultValue('defaultRespondent');
    window.startSurveyIcon='leaf';window.startSchedule=hdCreatorDefaultSchedule();
    /* v246: новый опрос — обычные повторные прохождения, пока врач не выбрал
       «Адаптивные»; черновик восстановит режим позже (restoreCreateDraft). */
    hdRepeatResetState();
    /* v247: у свежего опроса сведений о баллах нет — подсказка «в опросе нет
       баллов» должна показываться сразу, не дожидаясь черновика из router.js.
       Пустые meta/questions дают тот же честный ответ: баллов нет. */
    window.__hdRepeatSurvey={meta:{},questions:[]};
    document.querySelectorAll('.survey-icon-choice').forEach((x,i)=>x.classList.toggle('active',i===0));
    const a=document.getElementById('startAccess');
    if(a)a.value=HD_ACCESS_LEVELS.indexOf(accessDefault)>=0?accessDefault:HD_ACCESS_DEFAULT;
    /* v241: блок «Условия назначения» — тот же доступ; переключатель и подпись
       в панели «Доступ» подтягиваются к значению по умолчанию. */
    if(typeof window.hdCreateAccessSync==='function')window.hdCreateAccessSync();
    refreshSchedulePicker();
    const respondent=document.getElementById('startRespondent');if(respondent)respondent.value=respondentDefault;
    document.querySelectorAll('#respondentToggle button').forEach(button=>button.classList.toggle('active',button.dataset.value===respondentDefault));
}

/* ================= v4 UX fixes ================= */
const PROFILE_KEY = 'healthdiary_creator_profile_v1';
/* v209: регистрация писала профиль в старый ключ без _v1, и после входа
   сайдбар показывал «Архитектор опросов» вместо имени. Читаем оба ключа,
   старый переносим в канонический. */
const LEGACY_PROFILE_KEY = 'healthdiary_creator_profile';
let creatorProfile = loadCreatorProfile();
let previewState = { history: [], answers: {}, currentId: null, finished: false };

function loadCreatorProfile(){
    try{
        const raw=localStorage.getItem(PROFILE_KEY);
        if(raw)return JSON.parse(raw);
        const legacy=localStorage.getItem(LEGACY_PROFILE_KEY);
        if(legacy){
            const parsed=JSON.parse(legacy);
            if(parsed&&typeof parsed==='object')localStorage.setItem(PROFILE_KEY,JSON.stringify(parsed));
            return parsed&&typeof parsed==='object'?parsed:{};
        }
        return {};
    }catch(e){return {}}
}
function saveCreatorProfile(){
    /* v220: на dashboard.html профиль — экран кабинета с полями hdDoctor*;
       сохранение выполняет общий код профиля врача (тот же PROFILE_KEY и
       updateAdminProfileUI), поэтому кнопка «Сохранить профиль» на экране
       профиля архитектора работает так же, как в кабинете аналитика. */
    if(document.getElementById('hdDoctorProfileForm')&&typeof hdDoctorProfileSave==='function')return hdDoctorProfileSave();
    creatorProfile = {
        firstName: document.getElementById('profileFirstName').value.trim(),
        lastName: document.getElementById('profileLastName').value.trim(),
        profession: document.getElementById('profileProfession').value.trim(),
        position: document.getElementById('profilePosition').value.trim(),
        workplace: document.getElementById('profileWorkplace').value.trim(),
        city: document.getElementById('profileCity').value.trim(),
        email: document.getElementById('profileEmail').value.trim(),
        phone: document.getElementById('profilePhone').value.trim(),
        bio: document.getElementById('profileBio').value.trim()
    };
    localStorage.setItem(PROFILE_KEY, JSON.stringify(creatorProfile));
    updateAdminProfileUI();
    closeCreatorProfile();
    showToast('Профиль архитектора сохранён');
}
function openCreatorProfile(){
    /* v220: профиль архитектора — экран кабинета, а не модалка. Старая
       модалка (#profileModal) больше не размечается, но ветка оставлена для
       страниц старой разметки. */
    if(hdCreatorScreensPresent()){hdCreatorGo('profile');return}
    creatorProfile = loadCreatorProfile();
    const map={
        profileFirstName:'firstName',profileLastName:'lastName',profileProfession:'profession',profilePosition:'position',
        profileWorkplace:'workplace',profileCity:'city',profileEmail:'email',profilePhone:'phone',profileBio:'bio'
    };
    Object.entries(map).forEach(([id,key])=>{const el=document.getElementById(id);if(el)el.value=creatorProfile[key]||''});
    const avatar=document.getElementById('profileAvatarLarge');
    if(avatar) avatar.innerHTML='<svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="3.2"></circle><path d="M5.8 19c.8-3.2 3-5 6.2-5s5.4 1.8 6.2 5"></path></svg>';
    const m=document.getElementById('profileModal');m.classList.add('open');m.setAttribute('aria-hidden','false');
}
function closeCreatorProfile(){
    if(hdCreatorScreensPresent()){hdCreatorGo('surveys');return}
    const m=document.getElementById('profileModal');m.classList.remove('open');m.setAttribute('aria-hidden','true');
}
function cleanProfileValue(v){
    const value=String(v??'').trim();
    return value && value.toLowerCase()!=='undefined' && value.toLowerCase()!=='null' ? value : '';
}
function updateAdminProfileUI(){
    const first=cleanProfileValue(creatorProfile.firstName), last=cleanProfileValue(creatorProfile.lastName);
    const profession=cleanProfileValue(creatorProfile.profession), workplace=cleanProfileValue(creatorProfile.workplace);
    /* v220: роль-подпись переводится, когда кабинет архитектора переключён
       на английский; настоящее имя остаётся как в профиле. */
    const fallbackName=typeof hdT==='function'?hdT('Архитектор опросов'):'Архитектор опросов';
    const fallbackSub=typeof hdT==='function'?hdT('Проектирование опросов'):'Проектирование опросов';
    const name=[first,last].filter(Boolean).join(' ')||fallbackName;
    const sub=[profession,workplace].filter(Boolean).join(' · ')||fallbackSub;
    /* v209: дашборд перешёл на каркас кабинета — блок пользователя теперь
       .hd-cab-user-copy, а не .admin-copy. Ищем оба варианта, чтобы профиль
       показывался и на старых, и на новых страницах. */
    const b=document.querySelector('.hd-cab-user-copy b')||document.querySelector('.admin-copy b');
    const s=document.querySelector('.hd-cab-user-copy small')||document.querySelector('.admin-copy span');
    if(b)b.textContent=name;
    if(s)s.textContent=sub;
}

/* ================= v220: экраны кабинета архитектора =================
 * dashboard.html — тот же каркас hd-cab-*, что и кабинет аналитика, но с
 * тремя экранами внутри одной страницы: «Мои опросы» (панели, сводка, база
 * знаний), «Профиль» и «Настройки». Профиль — не модалка: форма
 * hd-cab-profile-form с теми же id (hdDoctor*), поэтому сохранение идёт
 * общим кодом hdDoctorProfileSave (PROFILE_KEY, updateAdminProfileUI).
 * Настройки кабинета хранятся отдельно от настроек аналитика —
 * healthdiary_creator_settings_v1; тема и размер текста — те же механизмы
 * (data-hd-theme / data-hd-font), поэтому кабинет аналитика не меняется.
 */
const HD_CREATOR_SETTINGS_KEY='healthdiary_creator_settings_v1';
const HD_CREATOR_PAGE_COPY={
    surveys:{kicker:'РАБОЧЕЕ ПРОСТРАНСТВО',title:'Мои опросы',lead:'Создавайте, настраивайте и отслеживайте использование опросов.'},
    /* Аналитика использования опубликованного опроса — отдельный экран
       кабинета (открывается кликом по карточке в списке). */
    usage:{kicker:'ИСПОЛЬЗОВАНИЕ ОПРОСА',title:'Аналитика использования',lead:'Кто проходит опрос врачами и пациентами и как отвечают.'},
    profile:{kicker:'ПРОФИЛЬ АРХИТЕКТОРА',title:'Профиль архитектора',lead:'Имя, специализация, место работы и контакты — то, что видно в кабинете.'},
    settings:{kicker:'НАСТРОЙКИ',title:'Настройки кабинета',lead:'Значения по умолчанию для опросов, оформление и аккаунт архитектора.'},
    instructions:{kicker:'СПРАВКА',title:'Инструкция по платформе',lead:'Как устроена платформа и как создавать опросы.'}
};
const HD_CREATOR_SCREENS={surveys:'hdCreatorSurveys',usage:'hdSurveyUsageScreen',profile:'hdCreatorProfileScreen',settings:'hdCreatorSettingsScreen',instructions:'hdCreatorInstructionsScreen'};
const HD_CREATOR_TITLES_EN={surveys:'My surveys',usage:'Usage analytics',profile:'Architect profile',settings:'Cabinet settings',instructions:'Platform guide'};
let __hdCreatorView='surveys';

function hdCreatorScreensPresent(){return !!document.getElementById(HD_CREATOR_SCREENS.surveys)}
function hdCreatorSettings(){
    try{return JSON.parse(localStorage.getItem(HD_CREATOR_SETTINGS_KEY)||'{}')||{}}catch(e){return{}}
}
function hdCreatorSettingsSave(patch){
    try{localStorage.setItem(HD_CREATOR_SETTINGS_KEY,JSON.stringify({...hdCreatorSettings(),...(patch||{})}))}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
/* ── v227: значения по умолчанию для новых опросов ─────────────────────────
 * Архитектор не работает с пациентами, поэтому блок «Оповещения кабинета»
 * (новые прохождения, незавершённые опросы, сводка за неделю) убран. Вместо
 * него — три значения, которые реально подставляются на экране «Создать
 * опрос» (доступ, периодичность, тип респондента), и три переключателя
 * конструктора (автосохранение, сетка холста, подсказки). Всё лежит в том же
 * healthdiary_creator_settings_v1 и читается страницами create/builder до
 * первой отрисовки. */
const HD_CREATOR_DEFAULTS={
    /* Доступ: closed — «Закрытый», public — «Публичный» (HD_ACCESS_LEVELS). */
    defaultAccess:'closed',
    /* Периодичность совпадает с режимами расписания: daily/weekly/monthly. */
    defaultPeriodicity:'daily',
    /* Кто заполняет опрос: patient — пациент, clinician — врач. */
    defaultRespondent:'patient',
    /* Переключатели конструктора: по умолчанию включены, как было до v227. */
    autosaveDraft:true,
    canvasGrid:true,
    builderHints:true
};
const HD_CREATOR_DEFAULTS_ALLOWED={
    defaultAccess:['closed','public'],
    defaultPeriodicity:['daily','weekly','monthly'],
    defaultRespondent:['patient','clinician']
};
function hdCreatorDefaultValue(key){
    const fallback=HD_CREATOR_DEFAULTS[key];
    const settings=hdCreatorSettings();
    const value=settings[key];
    const allowed=HD_CREATOR_DEFAULTS_ALLOWED[key];
    if(allowed)return allowed.indexOf(value)>=0?value:fallback;
    if(typeof value==='boolean')return value;
    return fallback;
}
/* Флаг конструктора: true, если настройка не выключена явно. */
function hdCreatorSettingEnabled(key){
    return hdCreatorDefaultValue(key)!==false;
}
/* Расписание нового опроса с периодичностью из настроек: те же поля, что у
 * defaultStartSchedule(), меняется только режим. Для недели по умолчанию
 * выбран понедельник — иначе подпись «Еженедельно» показывала все семь дней. */
function hdCreatorDefaultSchedule(){
    const base=defaultStartSchedule();
    const mode=hdCreatorDefaultValue('defaultPeriodicity');
    if(mode==='weekly'){
        base.mode='weekly';
        base.days=[0];
    }else if(mode==='monthly'){
        base.mode='monthly';
        base.monthDay=1;
    }
    return base;
}
/* Заголовок вкладки: «Мои опросы / Профиль / Настройки» + HealthDiary,
   в английском интерфейсе — английский вариант. */
function hdCreatorUpdateTitle(){
    const key=HD_CREATOR_PAGE_COPY[__hdCreatorView]?__hdCreatorView:'surveys';
    const english=typeof hdLang==='function'&&hdLang()==='en';
    document.title=(english?HD_CREATOR_TITLES_EN[key]:HD_CREATOR_PAGE_COPY[key].title)+' — HealthDiary';
}
/* Один вход для сайдбара и кнопки профиля: показывает ровно один экран.
   v293: экран кабинета живёт в адресе (dashboard.html#view=settings), поэтому
   F5 не возвращает в «Мои опросы», а «Назад» в браузере переключает разделы. */
function hdCreatorUrlHash(){return 'view='+encodeURIComponent(__hdCreatorView)}
function hdCreatorUrlSync(mode){
    if(typeof hdViewUrlPush!=='function')return false;
    const hash=hdCreatorUrlHash();
    return mode==='replace'?hdViewUrlReplace(hash):hdViewUrlPush(hash);
}
function hdCreatorUrlApply(){
    if(!document.body||document.body.dataset.page!=='dashboard')return false;
    const params=typeof hdViewHashRead==='function'?hdViewHashRead():{};
    const view=HD_CREATOR_SCREENS[params.view]?params.view:'surveys';
    if(typeof hdViewUrlQuiet==='function')hdViewUrlQuiet(true);
    try{
        if(view!==__hdCreatorView)hdCreatorGo(view);
    }finally{
        if(typeof hdViewUrlQuiet==='function')hdViewUrlQuiet(false);
    }
    return true;
}
function hdCreatorGo(view){
    const key=HD_CREATOR_SCREENS[view]?view:'surveys';
    __hdCreatorView=key;
    Object.keys(HD_CREATOR_SCREENS).forEach(name=>{
        const screen=document.getElementById(HD_CREATOR_SCREENS[name]);
        if(screen)screen.hidden=name!==key;
    });
    document.querySelectorAll('[data-hd-creator-nav]').forEach(item=>{
        const active=item.getAttribute('data-hd-creator-nav')===key;
        item.classList.toggle('active',active);
        if(active)item.setAttribute('aria-current','page');
        else item.removeAttribute('aria-current');
    });
    const copy=HD_CREATOR_PAGE_COPY[key];
    const kicker=document.getElementById('hdCreatorKicker');
    const title=document.getElementById('hdCreatorTitle');
    const lead=document.getElementById('hdCreatorLead');
    if(kicker)kicker.textContent=copy.kicker;
    if(title)title.textContent=copy.title;
    if(lead)lead.textContent=copy.lead;
    if(key==='profile'&&typeof hdDoctorProfileFill==='function')hdDoctorProfileFill();
    if(key==='settings')hdCreatorSettingsSync();
    hdCreatorUpdateTitle();
    const screen=document.getElementById('dashboardScreen');
    if(screen)try{screen.scrollTo({top:0,behavior:'auto'})}catch(e){screen.scrollTop=0}
    /* v231: на десктопе (>980 px) прокручивается контентная колонка, а не экран —
       без этого сброса новый экран кабинета открывался бы на старой прокрутке. */
    const column=screen?screen.querySelector('.hd-cab-main-col'):null;
    if(column)column.scrollTop=0;
    try{window.scrollTo(0,0)}catch (e) { console.warn('[hd] подавленное исключение', e); }
    hdCreatorUrlSync('push');
}
/* v293: при загрузке dashboard.html открывается раздел из адреса, а «Назад» и
   «Вперёд» браузера переключают разделы тем же hdCreatorGo. */
(function(){
    if(!document.body||document.body.dataset.page!=='dashboard')return;
    window.addEventListener('popstate',()=>{
        if(typeof hdViewUrlNotePop==='function')hdViewUrlNotePop();
        hdCreatorUrlApply();
    });
    window.addEventListener('hashchange',()=>hdCreatorUrlApply());
    /* DOMContentLoaded наступает после всех отложенных скриптов: к этому моменту
       hdViewHashRead/hdViewUrlQuiet из app-auth-and-roles.js уже определены.
       Проверки readyState недостаточно — таймер 0 мс успевает сработать между
       двумя отложенными скриптами, и раздел из адреса тогда терялся. */
    let restored=false;
    const restore=()=>{
        if(restored)return;
        restored=true;
        hdCreatorUrlApply();
    };
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',()=>setTimeout(restore,0),{once:true});
    window.addEventListener('load',restore,{once:true});
})();
/* Язык кабинета архитектора: переводит готовый DOM каркаса тем же словарём,
   что и кабинет аналитика (hdI18nApply), без перерисовки экранов кабинета
   врача — hdI18nRerender здесь не вызывается. */
function hdCreatorLangApply(language){
    const value=language==='en'?'en':'ru';
    const root=document.documentElement;
    const screen=document.getElementById('dashboardScreen');
    const apply=()=>{if(screen&&typeof hdI18nApply==='function')hdI18nApply(screen)};
    root.setAttribute('data-hd-lang','ru');
    apply();
    root.setAttribute('data-hd-lang',value);
    root.setAttribute('lang',value);
    apply();
    const select=document.getElementById('hdCreatorSettingLanguage');
    if(select)select.value=value;
    /* Блок пользователя в сайдбаре не переводится словарём (там имя человека),
       поэтому роль-подпись обновляем тем же кодом, что и профиль. */
    if(typeof updateAdminProfileUI==='function')updateAdminProfileUI();
    hdCreatorUpdateTitle();
    return value;
}
function hdCreatorSettingsSync(){
    const settings=hdCreatorSettings();
    /* v227: вместо уведомлений про пациентов — значения по умолчанию для новых
       опросов и переключатели конструктора. Активное состояние чипов и
       чекбоксов всегда берём из настроек, а не из разметки. */
    document.querySelectorAll('[data-hd-creator-default]').forEach(button=>{
        const key=button.getAttribute('data-hd-creator-default');
        const active=button.getAttribute('data-value')===hdCreatorDefaultValue(key);
        button.classList.toggle('active',active);
        button.setAttribute('aria-pressed',active?'true':'false');
    });
    [['hdCreatorSettingAutosaveDraft','autosaveDraft'],['hdCreatorSettingCanvasGrid','canvasGrid'],['hdCreatorSettingBuilderHints','builderHints']].forEach(([id,key])=>{
        const el=document.getElementById(id);
        if(el)el.checked=hdCreatorSettingEnabled(key);
    });
    const language=document.getElementById('hdCreatorSettingLanguage');
    if(language)language.value=settings.language==='en'?'en':'ru';
    if(typeof hdThemeApply==='function')hdThemeApply(settings.theme==='dark'?'dark':'light');
    if(typeof hdFontApply==='function')hdFontApply(settings.fontSize);
    const auth=typeof getAuth==='function'?getAuth():null;
    const profile=typeof loadCreatorProfile==='function'?loadCreatorProfile():{};
    const email=String(profile&&profile.email||'').trim()||String(auth&&auth.email||'').trim();
    const emailEl=document.getElementById('hdCreatorSettingEmail');
    if(emailEl)emailEl.textContent=email||'—';
    const roleEl=document.getElementById('hdCreatorSettingRole');
    if(roleEl)roleEl.textContent=typeof hdT==='function'?hdT('Архитектор опросов'):'Архитектор опросов';
}
function hdCreatorSettingsToggle(key,enabled){
    hdCreatorSettingsSave({[key]:!!enabled});
    /* Сетка и подсказки применяются на холсте при следующем открытии
       конструктора (атрибуты data-hd-canvas-grid / data-hd-builder-hints
       ставит скрипт в <head> builder.html), автосохранение — при следующем
       выходе с холста: здесь только сохраняем выбор. */
    if(typeof hdToast==='function')hdToast(enabled?'Настройка включена':'Настройка выключена');
}
/* Выбор значения по умолчанию (доступ, периодичность, тип респондента). */
function hdCreatorDefaultOption(key,value){
    const allowed=HD_CREATOR_DEFAULTS_ALLOWED[key];
    if(!allowed||allowed.indexOf(value)<0)return;
    hdCreatorSettingsSave({[key]:value});
    hdCreatorSettingsSync();
    if(typeof hdToast==='function')hdToast('Значение по умолчанию сохранено');
}
function hdCreatorSettingsTheme(theme){
    const value=typeof hdThemeApply==='function'?hdThemeApply(theme):(theme==='dark'?'dark':'light');
    hdCreatorSettingsSave({theme:value});
    if(typeof hdToast==='function')hdToast(value==='dark'?'Тёмная тема включена':'Светлая тема включена');
}
function hdCreatorSettingsFont(value){
    const labels={normal:'Обычный',large:'Крупный',xlarge:'Очень крупный'};
    const labelsEn={normal:'normal',large:'large',xlarge:'very large'};
    const next=typeof hdFontApply==='function'?hdFontApply(value):(labels[value]?value:'normal');
    hdCreatorSettingsSave({fontSize:next});
    if(typeof hdToast==='function'){
        const english=typeof hdLang==='function'&&hdLang()==='en';
        hdToast((english?'Text size: ':'Размер текста: ')+(english?labelsEn[next]:labels[next].toLowerCase()));
    }
}
function hdCreatorSettingsLanguage(language){
    const value=hdCreatorLangApply(language);
    hdCreatorSettingsSave({language:value});
    if(typeof hdToast==='function')hdToast(value==='en'?'Интерфейс переключён на английский':'Интерфейс переключён на русский');
}
/* Настройки читаются при загрузке: атрибуты темы и размера текста уже стоят
   из <head>, здесь досинхронизируются переключатели и язык. */
function hdCreatorAppearanceInit(){
    const settings=hdCreatorSettings();
    if(typeof hdThemeApply==='function')hdThemeApply(settings.theme==='dark'?'dark':'light');
    if(typeof hdFontApply==='function')hdFontApply(settings.fontSize);
    if(typeof hdI18nStart==='function')hdI18nStart();
    hdCreatorLangApply(settings.language==='en'?'en':'ru');
    hdCreatorSettingsSync();
}

function renderDashboard(){
    surveys = loadSurveys();
    const total=surveys.length, published=surveys.filter(s=>s.status==='active').length;
    const qs=surveys.reduce((sum,s)=>sum+(s.questions?.length||0),0);
    document.getElementById('statTotal').textContent=total;
    document.getElementById('statDrafts').textContent=published;
    document.getElementById('statQuestions').textContent=qs;
    document.getElementById('surveySummary').textContent=total ? `${total} ${plural(total,'опрос','опроса','опросов')} в рабочем пространстве` : 'Пока нет созданных опросов';
    const grid=document.getElementById('surveyGrid'), empty=document.getElementById('emptyDashboard');
    const filtered=surveys.filter(s=>activeFilter==='all' || (activeFilter==='active' ? s.status==='active' : s.status!=='active'));
    grid.innerHTML='';filtered.forEach(s=>grid.appendChild(surveyCard(s)));empty.style.display=filtered.length?'none':'flex';
    updateAdminProfileUI();
}

function selectTypeChip(el){
    document.querySelectorAll('#typeChips .chip').forEach(c=>c.classList.remove('active'));
    el.classList.add('active');
    const custom=document.getElementById('startType'); if(custom)custom.value='';
}
function selectCategoryChip(el){
    document.querySelectorAll('#categoryChips .chip').forEach(c=>c.classList.remove('active'));
    el.classList.add('active');
    const custom=document.getElementById('startCategory'); if(custom)custom.value='';
}
function bindCustomStartFields(){
    const type=document.getElementById('startType'), category=document.getElementById('startCategory');
    if(type && !type.dataset.bound){
        type.dataset.bound='1';
        type.addEventListener('input',()=>{
            if(type.value.trim()) document.querySelectorAll('#typeChips .chip').forEach(c=>c.classList.remove('active'));
        });
    }
    if(category && !category.dataset.bound){
        category.dataset.bound='1';
        category.addEventListener('input',()=>{
            if(category.value.trim()) document.querySelectorAll('#categoryChips .chip').forEach(c=>c.classList.remove('active'));
        });
    }
}

function makeSequential(){
    if(questions.length<2){showToast('Добавьте минимум два вопроса');return}
    rules=[];
    questions.forEach((q,i)=>{
        if(i<questions.length-1){
            rules.push({id:nextRId++,from:q.id,to:questions[i+1].id,answer:'',isFromTop:true});
        }
    });
    questions.forEach((q,i)=>{q.x=250;q.y=110+i*255});
    render();
    requestAnimationFrame(()=>fitCanvas());
    showToast('Создана последовательность: вопрос за вопросом');
}
function autoLayout(){
    if(!questions.length){showToast('Добавьте вопросы');return}
    const adj={};questions.forEach(q=>adj[q.id]=[]);
    rules.forEach(r=>{if(adj[r.from])adj[r.from].push(r.to)});
    const indeg={};questions.forEach(q=>indeg[q.id]=0);
    rules.forEach(r=>{if(indeg[r.to]!=null)indeg[r.to]++});
    const queue=questions.filter(q=>indeg[q.id]===0).map(q=>q.id),level={};
    queue.forEach(id=>level[id]=0);
    let guard=0;
    while(queue.length&&guard++<1000){
        const id=queue.shift();
        (adj[id]||[]).forEach(to=>{
            level[to]=Math.max(level[to]??0,(level[id]||0)+1);
            indeg[to]--;
            if(indeg[to]===0)queue.push(to);
        });
    }
    questions.forEach(q=>{if(level[q.id]==null)level[q.id]=0});
    const cols={};
    questions.forEach(q=>(cols[level[q.id]]??=[]).push(q));
    Object.keys(cols).sort((a,b)=>Number(a)-Number(b)).forEach(l=>{
        cols[l].forEach((q,i)=>{const si=Math.max(0,sections.findIndex(s=>s.id===q.sectionId));q.x=100+i*360;q.y=100+si*360+Number(l)*210});
    });
    render();
    requestAnimationFrame(()=>fitCanvas());
    showToast(rules.length?'Схема аккуратно перестроена':'Добавьте связи или нажмите «Последовательно» для построения цепочки');
}

/* ================= v253 — zoom без тормозов =================
 * Раньше applyZoom() ставил CSS `zoom` и на каждый шаг заново вызывал
 * renderSvg(). CSS zoom меняет layout всего холста, а renderSvg ещё и
 * синхронно читал getBoundingClientRect каждой карточки/порта — на каждое
 * нажатие получался полный reflow + пересборка слоя связей (десятки мс).
 *
 * Теперь масштаб — transform: scale на #canvasStage с transform-origin 0 0.
 * #svgLayer лежит ВНУТРИ стадии, поэтому стрелки, наконечники и порты
 * масштабируются вместе с карточками без пересчёта их DOM-геометрии:
 * координаты путей хранятся в немасштабированных единицах стадии и не меняются
 * при зуме. Скроллируемая область: у самой стадии layout-box = «экстент
 * содержимого × min(1, zoom)», а абсолютные карточки/рамки и SVG-слой внутри
 * при transform дают «экстент × zoom». Chrome берёт большее из layout-box и
 * transform-бокса, поэтому в обоих направлениях прокрутка совпадает с
 * видимым содержимым. Размер обновляется один раз на кадр (rAF), а не на
 * каждое нажатие; renderNodes/renderSvg не вызываются вовсе. */
let hdZoomLayoutFrame=0;
function hdSyncCanvasExtent(){
    const stage=document.getElementById('canvasStage');
    if(!stage)return;
    /* scrollWidth/Height стадии — немасштабированный экстент содержимого:
       фиксированный 2400×1800 из #svgLayer плюс всё, что вышло за рамки.
       Значение не зависит от уже выставленной ширины стадии (она всегда
       меньше либо равна экстенту). */
    const extentW=Math.max(1,stage.scrollWidth||0);
    const extentH=Math.max(1,stage.scrollHeight||0);
    const shrink=zoom<1?zoom:1;
    const nextW=Math.round(extentW*shrink)+'px',nextH=Math.round(extentH*shrink)+'px';
    if(stage.style.width!==nextW)stage.style.width=nextW;
    if(stage.style.height!==nextH)stage.style.height=nextH;
}
function applyZoom(){
    const stage=document.getElementById('canvasStage');
    if(!stage)return;
    stage.style.zoom='';
    stage.style.transform='scale('+zoom+')';
    stage.style.transformOrigin='0 0';
    stage.style.marginRight='0';
    stage.style.marginBottom='0';
    const label=document.getElementById('zoomLabel');if(label)label.textContent=Math.round(zoom*100)+'%';
    /* Один пересчёт layout-box на кадр: 15 кликов подряд дают один reflow
       стадии вместо пятнадцати. Координаты карточек и путей не трогаем. */
    if(!hdZoomLayoutFrame)hdZoomLayoutFrame=requestAnimationFrame(()=>{hdZoomLayoutFrame=0;hdSyncCanvasExtent();});
}
window.hdApplyZoom=applyZoom;
window.hdSyncCanvasExtent=hdSyncCanvasExtent;
function fitCanvas(){
    if(!questions.length){resetZoom();return}
    const wrap=document.getElementById('canvasWrapper');
    /* Числовые координаты с фолбэком: у только что импортированного/старого
       вопроса x/y может быть не задан, а Math.min(...undefined) давал NaN. */
    const minX=Math.min(...questions.map(q=>Number(q.x)||0)),maxX=Math.max(...questions.map(q=>(Number(q.x)||0)+300));
    const minY=Math.min(...questions.map(q=>Number(q.y)||0)),maxY=Math.max(...questions.map(q=>(Number(q.y)||0)+210));
    const sx=(wrap.clientWidth-90)/Math.max(300,maxX-minX),sy=(wrap.clientHeight-90)/Math.max(240,maxY-minY);
    zoom=Math.max((typeof HD_BUILDER_MIN_ZOOM==='number'?HD_BUILDER_MIN_ZOOM:.4),Math.min(1.25,Math.min(sx,sy)));
    applyZoom();
    wrap.scrollTo({left:Math.max(0,minX*zoom-35),top:Math.max(0,minY*zoom-35),behavior:'smooth'});
}
function toggleGrid(){
    gridEnabled=!gridEnabled;
    const wrap=document.getElementById('canvasWrapper'),btn=document.getElementById('gridToggle');
    if(wrap)wrap.classList.toggle('grid-off',!gridEnabled);
    if(btn){btn.classList.toggle('active',gridEnabled);btn.textContent=gridEnabled?'▦ Сетка включена':'□ Сетка выключена';}
    showToast(gridEnabled?'Сетка включена':'Сетка выключена');
}

function getNextPreviewQuestion(q,answer){
    let candidates=[];
    if(Array.isArray(answer)){
        for(const a of answer){const r=rules.find(x=>x.from===q.id&&!x.isFromTop&&x.answer===a);if(r){candidates.push(r.to);break}}
    }else{
        const r=rules.find(x=>x.from===q.id&&!x.isFromTop&&x.answer===String(answer??''));
        if(r)candidates.push(r.to);
    }
    if(!candidates.length){const r=rules.find(x=>x.from===q.id&&x.isFromTop);if(r)candidates.push(r.to)}
    if(candidates.length)return questions.find(x=>x.id===candidates[0])||null;
    const ordered=[...sections].flatMap(s=>questions.filter(qx=>qx.sectionId===s.id));
    const idx=ordered.findIndex(x=>x.id===q.id);return ordered[idx+1]||null;
}
function preview(){
    if(!questions.length){showToast('Добавьте хотя бы один вопрос');return}
    previewState={history:[],answers:{},currentId:questions[0].id,finished:false};
    const modal=document.getElementById('previewModal');modal.classList.add('open');modal.setAttribute('aria-hidden','false');
    renderLivePreview();
}
function renderLivePreview(){
    const content=document.getElementById('previewContent'),q=questions.find(x=>x.id===previewState.currentId);
    if(previewState.finished){
        content.innerHTML=`<div class="preview-finish"><div class="preview-finish-icon">✓</div><span class="eyebrow">Тест завершён</span><h2>Опрос пройден</h2><p>Вы протестировали текущую логику переходов. Ответы не сохраняются как реальные результаты.</p><button class="btn-primary compact" onclick="restartPreview()">Пройти ещё раз</button></div>`;return;
    }
    if(!q){previewState.finished=true;return renderLivePreview()}
    const ordered=[...sections].flatMap(s=>questions.filter(qx=>qx.sectionId===s.id));
    const pos=ordered.findIndex(x=>x.id===q.id)+1;
    const progress=Math.round((pos/Math.max(ordered.length,1))*100);
    const section=sections.find(s=>s.id===q.sectionId);
    let control='';const saved=previewState.answers[q.id];
    if(q.type==='single'||q.type==='multiple'){
        control=(q.options||[]).map((o,i)=>{
            const checked=Array.isArray(saved)?saved.includes(o):saved===o;
            return `<label class="live-option ${checked?'selected':''}"><input type="${q.type==='multiple'?'checkbox':'radio'}" name="preview-${q.id}" value="${escapeAttr(o)}" ${checked?'checked':''} onchange="previewAnswer(${q.id}, this)"><span class="live-option-mark">${checked?'✓':''}</span><span>${escapeHtml(o)}</span></label>`;
        }).join('');
    }else if(q.type==='yesno'){
        control=['Да','Нет'].map(o=>`<button class="live-choice ${saved===o?'selected':''}" onclick="previewChoice(${q.id},'${o}')">${o}</button>`).join('');
    }else if(q.type==='scale'){
        const val=saved??Math.ceil((q.scaleMin+q.scaleMax)/2);
        control=`<div class="live-scale-value" id="liveScaleValue">${val}</div><input class="live-range" type="range" min="${q.scaleMin}" max="${q.scaleMax}" value="${val}" oninput="previewScale(${q.id},this.value)"><div class="live-scale-labels"><span>${q.scaleMin}</span><span>${q.scaleMax}</span></div>`;
    }else{
        control=`<textarea class="live-textarea" placeholder="Введите ответ" oninput="previewText(${q.id},this.value)">${escapeHtml(saved||'')}</textarea>`;
    }
    const canNext=q.type==='text'||q.type==='scale'||q.type==='single'||q.type==='multiple'?!!saved || (Array.isArray(saved)&&saved.length>0):!!saved;
    content.innerHTML=`<div class="preview-progress"><div><span>Предпросмотр</span><b>${pos} / ${ordered.length}</b></div><div class="preview-progress-track"><i style="width:${progress}%"></i></div></div>
      <div class="preview-hero"><span class="preview-section-pill">${escapeHtml(section?.title||'Раздел')}</span><h1>${escapeHtml(surveyMeta.title||'Новый опрос')}</h1>${surveyMeta.description?`<p>${escapeHtml(surveyMeta.description)}</p>`:''}${surveyMeta.instruction?`<div class="preview-instruction"><b>Инструкция</b><span>${escapeHtml(surveyMeta.instruction)}</span></div>`:''}</div>
      <div class="live-question-card"><span class="live-question-number">Вопрос ${pos}</span><h2>${escapeHtml(q.text)}</h2><div class="live-control">${control}</div></div>
      <div class="preview-footer"><button class="preview-back" onclick="previewBack()" ${previewState.history.length?'':'disabled'}>← Назад</button><span class="preview-test-note">Режим тестирования · реальные ответы не сохраняются</span><button class="btn-primary compact live-next" onclick="previewNext()" ${canNext?'':'disabled'}>${pos===ordered.length?'Завершить':'Далее'} <span>→</span></button></div>`;
}
function previewAnswer(id,input){
    const q=questions.find(x=>x.id===id);if(!q)return;
    if(q.type==='multiple'){
        const checked=[...document.querySelectorAll(`input[name="preview-${id}"]:checked`)].map(x=>x.value);previewState.answers[id]=checked;
    }else previewState.answers[id]=input.value;
    renderLivePreview();
}
function previewChoice(id,value){previewState.answers[id]=value;renderLivePreview()}
function previewScale(id,value){previewState.answers[id]=value;const el=document.getElementById('liveScaleValue');if(el)el.textContent=value;const btn=document.querySelector('.live-next');if(btn)btn.disabled=false}
function previewText(id,value){previewState.answers[id]=value;const btn=document.querySelector('.live-next');if(btn)btn.disabled=!value.trim()}
function previewNext(){
    const q=questions.find(x=>x.id===previewState.currentId);if(!q)return;
    const ans=previewState.answers[q.id];
    if(q.type==='single'||q.type==='multiple'||q.type==='yesno'||q.type==='text'){
        if((Array.isArray(ans)&&!ans.length)||(!Array.isArray(ans)&&!String(ans||'').trim()))return;
    }
    // Use the final routing resolver used by the constructor. Older builds had a
    // second preview resolver earlier in the file, so calling the lexical helper
    // here could ignore section targets and the newer conditional/answer routing.
    const resolver=window.getNextPreviewQuestion||getNextPreviewQuestion;
    const next=resolver(q,ans);
    previewState.history.push(q.id);
    if(next){previewState.currentId=next.id}else previewState.finished=true;
    renderLivePreview();
}
function previewBack(){
    const previous=previewState.history.pop();if(previous==null)return;previewState.currentId=previous;previewState.finished=false;renderLivePreview();
}
function restartPreview(){previewState={history:[],answers:{},currentId:questions[0]?.id||null,finished:false};renderLivePreview()}
function closePreview(){const m=document.getElementById('previewModal');if(!m)return;m.classList.remove('open');m.setAttribute('aria-hidden','true')}

document.addEventListener('DOMContentLoaded',()=>{
    const t=document.getElementById('startType'),c=document.getElementById('startCategory');
    if(t)t.value='';if(c)c.value='';
    resetCreationOptions();
    updateAdminProfileUI();
});
document.addEventListener('click',e=>{const m=document.getElementById('profileModal');if(e.target===m)closeCreatorProfile()});


function addQuestion(sectionId){
    const sid=sectionId||selectedSectionId||sections[0]?.id;
    if(!sid){addSection();return addQuestion()}
    const same=questions.filter(q=>q.sectionId===sid);
    const sectionIndex=Math.max(0,sections.findIndex(s=>s.id===sid)); const q={id:allocateQuestionId(),sectionId:sid,x:100+(same.length%3)*360,y:110+sectionIndex*340+Math.floor(same.length/3)*260,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
    questions.push(q);selectedQuestionId=q.id;selectedSectionId=sid;render();
}
function setType(type){
    const q=getSel();if(!q)return;
    q.type=type;
    if((type==='single'||type==='multiple')&&(!q.options||q.options.length<2))q.options=['',''];
    render();
}
function addOption(){const q=getSel();if(q){q.options.push('');render()}}function makeSequential(){
    if(questions.length<2){showToast('Добавьте минимум два вопроса');return}
    rules=[];
    // Chain every question section by section, but never move the cards or the
    // sections: the user may have arranged them by hand.
    const ordered=[];
    sections.forEach(section=>{
        questions.filter(q=>Number(q.sectionId)===Number(section.id))
            .sort((a,b)=>(Number(a.y)||0)-(Number(b.y)||0)||(Number(a.x)||0)-(Number(b.x)||0))
            .forEach(q=>ordered.push(q));
    });
    questions.forEach(q=>{if(!ordered.includes(q))ordered.push(q)});
    ordered.forEach((q,i)=>{
        if(i<ordered.length-1)rules.push({id:nextRId++,from:q.id,to:ordered[i+1].id,answer:'',isFromTop:true,kind:'normal'});
    });
    render();
    requestAnimationFrame(()=>fitCanvas());
    showToast('Вопросы соединены последовательно, разделы сохранены');
}


