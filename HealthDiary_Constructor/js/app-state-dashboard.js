/* HealthDiary module: State, browser persistence helpers, dashboard actions and JSON export.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
// HealthDiary Survey Platform — v3
const STORAGE_KEY = 'healthdiary_surveys_v3';
let surveys = loadSurveys();
let currentSurveyId = null;
let activeFilter = 'all';

let questions = [];
let sections = [];
let rules = [];
let nextQId = 1;
let nextRId = 1;
let nextSId = 1;
let selectedQuestionId = null;
let selectedSectionId = null;
let tempConnection = null;
let dragging = null;
let rafPending = false;
let zoom = 1;
let gridEnabled = true;

let surveyMeta = { title:'', type:'', category:'', description:'', icon:'leaf', access:'closed', schedule:{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'} };

/* v177: один реестр уровней доступа на клиенте и сервере — два уровня:
 * public («Публичный») и closed («Закрытый»). Старые значения
 * (all/assigned/link/private/organization/groups) больше не пишутся и
 * читаются как closed: так их переписала миграция v176. Значение по
 * умолчанию — closed; публичный опрос создаёт только врач. */
const HD_ACCESS_LEVELS = ['public','closed'];
const HD_ACCESS_DEFAULT = 'closed';
function hdNormalizeAccessLevel(level){
    const value=String(level||'').trim().toLowerCase();
    return HD_ACCESS_LEVELS.indexOf(value)>=0?value:HD_ACCESS_DEFAULT;
}
function hdAccessLevelLabel(level){
    return hdNormalizeAccessLevel(level)==='public'?'Публичный':'Закрытый';
}
/* v177: публичный 6-значный ID опроса для карточек и тостов.
 * Старые ответы API поля не содержат — тогда подпись просто не рисуется. */
function hdPublicIdText(value){
    const text=String(value==null?'':value).trim();
    return /^\d{1,7}$/.test(text)&&text!=='0'?'ID '+text:'';
}

function loadSurveys(){
    if(window.HDStorageV120)return window.HDStorageV120.loadSurveys(STORAGE_KEY);
    try{const value=JSON.parse(localStorage.getItem(STORAGE_KEY)||'[]');return Array.isArray(value)?value:[]}catch(e){console.warn('Не удалось прочитать опросы',e);return []}
}
function persistSurveys(){
    if(window.HDStorageV120){const result=window.HDStorageV120.saveSurveys(surveys,STORAGE_KEY);if(!result.ok){const message=result.error==='corrupt-data'?'Сохранение остановлено: данные опросов повреждены. Чтобы избежать потери данных, восстановите резервную копию или исправьте хранилище браузера.':'Не удалось сохранить данные: хранилище браузера переполнено или недоступно';try{window.showToast?.(message);}catch (_) { console.warn('[hd] подавленное исключение', _); }return false;}return true;}
    try{localStorage.setItem(STORAGE_KEY,JSON.stringify(surveys));return true;}catch(e){console.error('Не удалось сохранить опросы',e);try{window.showToast?.('Не удалось сохранить данные');}catch (_) { console.warn('[hd] подавленное исключение', _); }return false;}
}
// Commit collection changes atomically from the UI's point of view: revert in-memory state if persistence fails.
/* v171 (WEB-03): не заливаем весь массив из устаревшей копии в памяти.
   Перечитываем коллекцию из localStorage и применяем только фактическое
   изменение (добавленные/изменённые/удалённые записи по id). Неизменённые
   элементы других вкладок сохраняются. HDStorageV120 и защита от
   повреждённых данных остаются в persistSurveys/loadSurveys.
   Предположение: изменение элемента приходит новым объектом — так делают все
   текущие вызовы (saveSurveyDraftV40, toggleSurveyStatus, deleteSurvey и др.). */
function commitSurveyCollection(nextSurveys){
    const previous=surveys;
    const next=Array.isArray(nextSurveys)?nextSurveys:[];
    let merged;
    try{const stored=loadSurveys();merged=Array.isArray(stored)?stored.slice():previous.slice();}
    catch(e){merged=previous.slice();}
    const sameId=(a,b)=>a&&b&&a.id!=null&&b.id!=null&&String(a.id)===String(b.id);
    const added=[];
    next.forEach(item=>{
        if(!item||item.id==null)return;
        const base=previous.find(x=>sameId(x,item));
        if(base===item)return;                      // элемент не менялся — не трогаем
        const idx=merged.findIndex(x=>sameId(x,item));
        if(idx>=0)merged[idx]=item; else added.push(item);
    });
    previous.forEach(old=>{
        if(!old||old.id==null)return;
        if(next.some(item=>sameId(item,old)))return;
        merged=merged.filter(x=>!sameId(x,old));      // удаление из этой вкладки
    });
    if(added.length)merged=added.concat(merged);
    surveys=merged;
    if(!persistSurveys()){surveys=previous;return false;}
    return true;
}
/* v171 (WEB-03): другая вкладка изменила коллекцию — перечитываем её и
   перерисовываем дашборд (там, где он есть на странице). */
window.addEventListener('storage',event=>{
    try{
        if(!event||event.key!==STORAGE_KEY)return;
        surveys=loadSurveys();
        if(document.getElementById('surveyGrid')&&typeof window.renderDashboard==='function')window.renderDashboard();
    }catch (_e) { console.warn('[hd] подавленное исключение', _e); }
});
function uid(){ return Date.now().toString(36)+Math.random().toString(36).slice(2,7); }

// Question IDs are stable references for scoring formulas and subscales; never reuse a deleted ID.
function allocateQuestionId(){
    const used=new Set(questions.map(q=>String(q.id)));
    let id=Math.max(1,Number(nextQId)||1,Number(surveyMeta?.nextQuestionId)||1);
    while(used.has(String(id)))id++;
    nextQId=id+1;
    if(surveyMeta&&typeof surveyMeta==='object')surveyMeta.nextQuestionId=nextQId;
    return id;
}

function openRoleSelection(){
    closePreview();
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    document.getElementById('roleScreen').classList.add('active');
}
function selectRole(role){
    sessionStorage.setItem('healthdiary_role',role);
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    if(role==='analytics'){
        document.getElementById('analyticsScreen').classList.add('active');
        return;
    }
    document.getElementById('dashboardScreen').classList.add('active');
    renderDashboard();
}
function openDashboard(){
    selectRole('creator');
}
function openAnalytics(){
    selectRole('analytics');
}
function openCreateScreen(){
    currentSurveyId=null; resetBuilderState(); window.startSurveyIcon='leaf'; window.startSchedule={mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'}; resetCreationOptions();
    renderAnalyticsHeader();
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    const screen=document.getElementById('startScreen');
    screen.classList.add('active');
    requestAnimationFrame(()=>{screen.scrollTop=0;window.scrollTo({top:0,left:0,behavior:'instant'});});
}
function renderDashboard(){
    surveys = loadSurveys();
    const total=surveys.length, published=surveys.filter(s=>s.status==='active').length;
    const qs=surveys.reduce((sum,s)=>sum+(s.questions?.length||0),0);
    document.getElementById('statTotal').textContent=total;
    /* #statDrafts подписан «Опубликовано»: в локальном режиме это число
       опубликованных опросов, как и в серверной ветке renderDashboard(). */
    document.getElementById('statDrafts').textContent=published;
    document.getElementById('statQuestions').textContent=qs;
    document.getElementById('surveySummary').textContent=total ? `${total} ${plural(total,'опрос','опроса','опросов')} в рабочем пространстве` : 'Пока нет созданных опросов';
    const grid=document.getElementById('surveyGrid'); const empty=document.getElementById('emptyDashboard');
    const filtered=surveys.filter(s=>activeFilter==='all' || (activeFilter==='active' ? s.status==='active' : s.status!=='active'));
    grid.innerHTML='';
    filtered.forEach(s=>grid.appendChild(surveyCard(s)));
    empty.style.display = filtered.length ? 'none' : 'flex';
}
function surveyCard(s){
    const el=document.createElement('article'); el.className='survey-card';
    const qCount=s.questions?.length||0, secCount=s.sections?.length||0;
    const isPublished=s.status==='active';
    const statusLabel=isPublished?'Опубликован':'Черновик';
    const actionLabel=isPublished?'Поставить на паузу':'Опубликовать';
    el.innerHTML=`<div class="survey-card-top"><span class="survey-category">${escapeHtml(s.meta.category||'Без категории')}</span><span class="status-pill ${isPublished?'used':'draft'}">${statusLabel}</span></div>
      <h3>${escapeHtml(s.meta.title||'Без названия')}</h3><p>${escapeHtml(s.meta.description||'Опрос без описания')}</p>
      <div class="survey-meta"><span>${qCount} ${plural(qCount,'вопрос','вопроса','вопросов')}</span><span>${secCount} ${plural(secCount,'раздел','раздела','разделов')}</span><span>${escapeHtml(s.meta.type||'Без периода')}</span></div>
      <div class="survey-card-bottom"><span class="last-edited">${s.updatedAt||'Только что'}</span><div class="survey-card-actions"><button class="card-action danger-action" onclick="event.stopPropagation();deleteSurvey('${s.id}')" title="Удалить опрос" type="button">Удалить</button><button class="card-action" onclick="event.stopPropagation();toggleSurveyStatus('${s.id}')" type="button">${actionLabel}</button><button class="card-action primary-small" onclick="event.stopPropagation();editSurvey('${s.id}')" type="button">Открыть</button></div></div>`;
    el.onclick=()=>editSurvey(s.id); return el;
}
function filterSurveys(filter,btn){ activeFilter=filter; document.querySelectorAll('.filter-chip').forEach(x=>x.classList.remove('active')); btn.classList.add('active'); renderDashboard(); }
function deleteSurvey(id){
    const s=surveys.find(x=>x.id===id); if(!s)return;
    const title=s.meta?.title||'Без названия';
    /* v236: серверные опросы требуют причину удаления — её спрашивает
       hdOpenSurveyDeleteDialog (js/app-auth-and-roles.js) и отправляет DELETE
       с телом {"reason":…}. Здесь локальный (демо) опрос: то же окно, но без
       поля причины — на сервер ничего не уходит и пациентам сообщать нечего. */
    if(typeof hdOpenSurveyDeleteDialog==='function'){
        return hdOpenSurveyDeleteDialog({surveyTitle:title,serverMode:false,onConfirm:()=>hdDeleteLocalSurvey(id)});
    }
    if(!confirm(`Удалить опрос «${title}»?\n\nЭто действие нельзя отменить.`))return;
    return hdDeleteLocalSurvey(id);
}
function hdDeleteLocalSurvey(id){
    const next=surveys.filter(x=>x.id!==id);
    if(!commitSurveyCollection(next))return {ok:false,status:0,message:'Не удалось удалить опрос: хранилище недоступно'};
    if(currentSurveyId===id){currentSurveyId=null;resetBuilderState();}
    renderDashboard();showToast('Опрос удалён');
    return {ok:true};
}
// Export one complete survey definition as a portable, human-readable JSON file.
function exportSurveyJSON(id){
    const survey=loadSurveys().find(item=>String(item.id)===String(id));
    if(!survey){showToast('Не удалось найти опрос для экспорта');return;}
    const payload={
        format:'healthdiary-survey',
        formatVersion:1,
        exportedAt:new Date().toISOString(),
        survey:JSON.parse(JSON.stringify(survey))
    };
    const json=JSON.stringify(payload,null,2);
    const safeTitle=String(survey.meta?.title||'healthdiary-survey')
        .normalize('NFKC').replace(/[\\/:*?"<>|]+/g,'_').replace(/[\s.]+$/g,'').trim().slice(0,100)||'healthdiary-survey';
    const blob=new Blob([json],{type:'application/json;charset=utf-8'});
    const url=URL.createObjectURL(blob);
    const link=document.createElement('a');
    link.href=url;link.download=`${safeTitle}.json`;link.style.display='none';
    document.body.appendChild(link);link.click();link.remove();
    setTimeout(()=>URL.revokeObjectURL(url),1000);
    showToast('Экспорт JSON подготовлен');
}

function toggleSurveyStatus(id){ const s=surveys.find(x=>x.id===id); if(!s)return; const activating=s.status!=='active';if(activating){const validation=validateScoringForPublish(s.meta||{},s.questions||[]);if(!validation.ok){showToast(validation.message);return;}}const next=surveys.map(item=>item.id===id?{...item,status:activating?'active':'draft',updatedAt:'Только что'}:item);if(!commitSurveyCollection(next))return;renderDashboard();showToast(activating?'Опрос опубликован':'Опрос переведён в черновик'); }
function editSurvey(id){
    const s=surveys.find(x=>x.id===id); if(!s)return;
    currentSurveyId=id; surveyMeta=JSON.parse(JSON.stringify(s.meta)); questions=JSON.parse(JSON.stringify(s.questions||[])); sections=JSON.parse(JSON.stringify(s.sections||[])); rules=JSON.parse(JSON.stringify(s.rules||[]));
    nextQId=Math.max(1,Number(s.meta?.nextQuestionId)||1,...questions.map(q=>(Number(q.id)||0)+1)); surveyMeta.nextQuestionId=nextQId; nextSId=Math.max(0,...sections.map(x=>x.id))+1; nextRId=Math.max(0,...rules.map(r=>r.id))+1;
    selectedQuestionId=questions[0]?.id||null; selectedSectionId=sections[0]?.id||null; zoom=(typeof HD_BUILDER_DEFAULT_ZOOM==='number'?HD_BUILDER_DEFAULT_ZOOM:.67); gridEnabled=true; window.startSurveyIcon=surveyMeta.icon||'leaf'; window.startSchedule=surveyMeta.schedule||{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'}; enterBuilder();
}
function resetBuilderState(){ questions=[]; sections=[]; rules=[]; nextQId=1; nextSId=1; nextRId=1; selectedQuestionId=null; selectedSectionId=null; surveyMeta={title:'',type:'',category:'',description:'',instruction:'',icon:'leaf',access:'closed',schedule:{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'}}; zoom=(typeof HD_BUILDER_DEFAULT_ZOOM==='number'?HD_BUILDER_DEFAULT_ZOOM:.67); gridEnabled=true; }

/* ================= v286 — импорт опроса из JSON-файла =================
 * «Мои опросы» → «Импорт из файла»: выбираем .json, проверяем структуру,
 * сохраняем как ЧЕРНОВИК и по желанию открываем в конструкторе.
 *
 * Формат. Понимаем и экспорт конструктора
 * {format:"healthdiary-survey", formatVersion:1, survey:{meta, questions,
 * sections, rules}}, и «сырой» объект опроса без обёртки — ровно то, что
 * принимает POST /api/constructor/surveys (SurveyDefinitionCodec.normalize).
 * Явно указанный чужой format/formatVersion — ошибка с понятным текстом.
 *
 * Почему черновик. Импорт никогда не публикует и ничего не назначает:
 *   • без серверной сессии опрос ложится в локальную коллекцию со
 *     status:'draft' — карточка показывает «Черновик»;
 *   • с серверной сессией — POST /api/constructor/surveys, а он создаёт
 *     именно черновик (версия 1, status='draft'), публикация остаётся
 *     отдельной кнопкой «Опубликовать».
 *
 * Если в конструкторе остался незавершённый опрос, сначала предупреждаем:
 * импорт создаёт НОВУЮ копию и не меняет открытый опрос.
 */
const HD_IMPORT_SURVEY_FORMAT='healthdiary-survey';
const HD_IMPORT_SURVEY_VERSION=1;
const HD_IMPORT_SURVEY_MAX_BYTES=8*1024*1024;
let __hdImportSurveyBusy=false;
let __hdImportSurveyOpener=null;

function hdImportSurveyJsonHint(error){
    const message=String(error&&error.message||'');
    const position=/position\s+(\d+)/i.exec(message);
    return 'Проверьте, что выбран файл экспорта HealthDiary (healthdiary-survey), а не другой JSON.'
        +(position?' Ошибка около символа '+position[1]+'.':'');
}

/* Какой опрос сейчас открыт в конструкторе: недописанный payload, снимок
   восстановления или последний серверный/локальный черновик из sessionStorage. */
function hdImportSurveyOpenBuilder(){
    const readJson=key=>{try{const raw=localStorage.getItem(key);return raw?JSON.parse(raw):null}catch(e){return null}};
    const check=(payload,label)=>{
        if(!payload||!Array.isArray(payload.questions)||!payload.questions.length)return null;
        const meta=payload.surveyMeta&&typeof payload.surveyMeta==='object'?payload.surveyMeta:(payload.meta||{});
        const title=String(meta&&meta.title||'').replace(/\s+/g,' ').trim();
        return {title:title||label,id:payload.currentSurveyId||null};
    };
    const pending=check(readJson('healthdiary_builder_payload_v1'),'без названия');
    if(pending)return pending;
    const recovery=check(readJson('healthdiary_builder_recovery_v120'),'без названия');
    if(recovery)return recovery;
    try{
        const id=sessionStorage.getItem('healthdiary_current_builder_survey_id');
        if(id){
            const list=typeof loadSurveys==='function'?loadSurveys():[];
            const saved=(Array.isArray(list)?list:[]).find(item=>item&&String(item.id)===String(id));
            if(saved)return {title:String(saved.meta&&saved.meta.title||'').trim()||'без названия',id:saved.id};
        }
    }catch(e){ /* sessionStorage недоступен — считаем, что опрос не открыт */ }
    return null;
}

function hdImportSurveyEnsureModal(){
    let modal=document.getElementById('hdSurveyImportModal');
    if(modal)return modal;
    modal=document.createElement('div');
    modal.id='hdSurveyImportModal';
    modal.className='modal-backdrop hd-import-backdrop';
    modal.setAttribute('aria-hidden','true');
    modal.innerHTML='<section class="hd-import-dialog" role="dialog" aria-modal="true" aria-labelledby="hdSurveyImportTitle">'
        +'<button class="modal-close" type="button" data-hd-survey-import-close aria-label="Закрыть">×</button>'
        +'<header class="hd-import-head"><div class="hd-import-head-icon" aria-hidden="true">⇪</div>'
        +'<div class="hd-import-head-copy"><span class="eyebrow" data-hd-survey-import-kicker>ИМПОРТ ОПРОСА</span>'
        +'<h2 id="hdSurveyImportTitle" data-hd-survey-import-title>Импорт опроса из файла</h2>'
        +'<p data-hd-survey-import-lead></p></div></header>'
        +'<div class="hd-import-body">'
        +'<div class="hd-import-status is-error hd-import-survey-error" data-hd-survey-import-error role="alert" hidden></div>'
        +'<ul class="hd-import-survey-facts" data-hd-survey-import-facts hidden></ul>'
        +'<p class="hd-import-note" data-hd-survey-import-note hidden></p></div>'
        +'<footer class="hd-import-footer" data-hd-survey-import-actions></footer></section>';
    document.body.appendChild(modal);
    modal.addEventListener('mousedown',event=>{ if(event.target===modal)hdImportSurveyDialogClose(); });
    modal.querySelector('[data-hd-survey-import-close]').addEventListener('click',hdImportSurveyDialogClose);
    return modal;
}

function hdImportSurveyDialogShow(options){
    const opts=options||{};
    const modal=hdImportSurveyEnsureModal();
    if(!__hdImportSurveyOpener&&document.activeElement&&document.activeElement!==document.body){
        __hdImportSurveyOpener=document.activeElement;
    }
    modal.querySelector('[data-hd-survey-import-kicker]').textContent=opts.kicker||'ИМПОРТ ОПРОСА';
    modal.querySelector('[data-hd-survey-import-title]').textContent=opts.title||'Импорт опроса из файла';
    const lead=modal.querySelector('[data-hd-survey-import-lead]');
    lead.textContent=opts.lead||'';
    lead.hidden=!opts.lead;
    const error=modal.querySelector('[data-hd-survey-import-error]');
    error.textContent=opts.error||'';
    error.hidden=!opts.error;
    const facts=modal.querySelector('[data-hd-survey-import-facts]');
    facts.innerHTML='';
    (opts.facts||[]).forEach(fact=>{
        const item=document.createElement('li');
        const label=document.createElement('b');
        label.textContent=String(fact.label||'')+' ';
        item.appendChild(label);
        item.appendChild(document.createTextNode(String(fact.value==null?'':fact.value)));
        facts.appendChild(item);
    });
    facts.hidden=!(opts.facts&&opts.facts.length);
    const note=modal.querySelector('[data-hd-survey-import-note]');
    note.textContent=opts.note||'';
    note.hidden=!opts.note;
    const actions=modal.querySelector('[data-hd-survey-import-actions]');
    actions.innerHTML='';
    (opts.buttons||[]).forEach(spec=>{
        const button=document.createElement('button');
        button.type='button';
        button.className=spec.kind==='primary'?'hd-import-apply':'hd-import-cancel';
        button.textContent=spec.label||'OK';
        button.addEventListener('click',()=>{ if(typeof spec.onClick==='function')spec.onClick(); });
        actions.appendChild(button);
    });
    modal.classList.add('open');
    modal.setAttribute('aria-hidden','false');
    document.addEventListener('keydown',hdImportSurveyDialogKey);
    const focus=actions.querySelector('.hd-import-apply')||actions.querySelector('button');
    setTimeout(()=>{ try{ focus&&focus.focus(); }catch(e){} },30);
    return modal;
}

function hdImportSurveyDialogKey(event){
    if(event&&event.key==='Escape'){ event.preventDefault(); hdImportSurveyDialogClose(); }
}

function hdImportSurveyDialogClose(){
    const modal=document.getElementById('hdSurveyImportModal');
    if(modal){ modal.classList.remove('open'); modal.setAttribute('aria-hidden','true'); }
    document.removeEventListener('keydown',hdImportSurveyDialogKey);
    const opener=__hdImportSurveyOpener;
    __hdImportSurveyOpener=null;
    if(opener&&opener.focus&&document.contains(opener)){ try{ opener.focus(); }catch(e){} }
}

/* Скрытый input для файла: создаётся один раз, чтобы «Импорт» работал и после
   повторного выбора (value сбрасывается перед каждым open). */
function hdImportSurveyFileInput(){
    let input=document.getElementById('hdImportSurveyFile');
    if(input)return input;
    input=document.createElement('input');
    input.type='file';
    input.id='hdImportSurveyFile';
    input.accept='.json,application/json';
    input.hidden=true;
    input.addEventListener('change',()=>{
        const file=input.files&&input.files[0];
        input.value='';
        if(file)hdImportSurveyHandleFile(file);
    });
    document.body.appendChild(input);
    return input;
}

function hdImportSurveyPickFile(){
    try{ hdImportSurveyFileInput().click(); }
    catch(error){ hdImportSurveyError('Не удалось открыть выбор файла: '+String(error&&error.message||error)); }
}

function hdImportSurveyOpen(){
    if(__hdImportSurveyBusy)return;
    const open=hdImportSurveyOpenBuilder();
    if(open){
        hdImportSurveyDialogShow({
            title:'Импорт создаст новую копию',
            lead:'В конструкторе есть незавершённый опрос «'+open.title+'». Импорт из файла его не изменит: появится отдельный черновик.',
            note:'Открытый опрос останется в «Моих опросах» — их можно открыть по очереди. Импортированный черновик тоже сначала появится в списке.',
            buttons:[
                {label:'Продолжить импорт',kind:'primary',onClick:()=>{ hdImportSurveyDialogClose(); hdImportSurveyPickFile(); }},
                {label:'Отмена',onClick:hdImportSurveyDialogClose}
            ]
        });
        return;
    }
    hdImportSurveyPickFile();
}

function hdImportSurveyHandleFile(file){
    if(!file){ hdImportSurveyError('Файл не выбран.'); return; }
    const name=String(file.name||'');
    if(!/\.json$/i.test(name)&&!/json/i.test(String(file.type||''))){
        hdImportSurveyError('Это не JSON-файл: «'+name.slice(0,80)+'». Импорт опроса принимает .json — экспорт HealthDiary (healthdiary-survey версии 1).');
        return;
    }
    if(Number(file.size)>HD_IMPORT_SURVEY_MAX_BYTES){
        hdImportSurveyError('Файл больше 8 МБ — похоже, это не опрос. Выберите JSON-файл экспорта HealthDiary.');
        return;
    }
    const apply=text=>{ try{ hdImportSurveyApply(text,name); }catch(error){ hdImportSurveyError('Не удалось разобрать файл: '+String(error&&error.message||error)); } };
    try{
        if(typeof file.text==='function'){
            file.text().then(apply).catch(()=>hdImportSurveyError('Не удалось прочитать файл. Попробуйте ещё раз или выберите другой файл.'));
            return;
        }
    }catch(error){ /* старый браузер без Blob.text — ниже FileReader */ }
    try{
        const reader=new FileReader();
        reader.onload=()=>apply(String(reader.result==null?'':reader.result));
        reader.onerror=()=>hdImportSurveyError('Не удалось прочитать файл. Попробуйте ещё раз или выберите другой файл.');
        reader.readAsText(file,'utf-8');
    }catch(error){
        hdImportSurveyError('Не удалось прочитать файл. Попробуйте ещё раз или выберите другой файл.');
    }
}

/* Разбор текста файла: JSON → проверка структуры → нормализация. */
function hdImportSurveyApply(text,fileName){
    let data;
    try{ data=JSON.parse(String(text==null?'':text)); }
    catch(error){
        hdImportSurveyError('Файл не является корректным JSON. '+hdImportSurveyJsonHint(error));
        return;
    }
    const parsed=hdImportSurveyParse(data,fileName);
    if(!parsed.ok){ hdImportSurveyError(parsed.error); return; }
    hdImportSurveySave(parsed,fileName);
}

/* Заголовок по имени файла, если в опросе не указан (сервер требует название). */
function hdImportSurveyTitleFromFile(fileName){
    const base=String(fileName||'').replace(/\.json$/i,'').replace(/[_\-.]+/g,' ').replace(/\s+/g,' ').trim();
    return base?base.slice(0,120):'Импортированный опрос';
}

/* Проверка структуры и приведение к виду конструктора:
   пары id разделов/вопросов, sectionId, координаты, связи. */
function hdImportSurveyParse(data,fileName){
    const fail=error=>({ok:false,error});
    if(!data||typeof data!=='object'||Array.isArray(data)){
        return fail('Файл не похож на опрос: ожидался JSON-объект с полями survey, meta или questions.');
    }
    if(Object.prototype.hasOwnProperty.call(data,'format')){
        const format=String(data.format==null?'':data.format).trim();
        if(format&&format!==HD_IMPORT_SURVEY_FORMAT){
            return fail('Неизвестный формат файла: «'+format.slice(0,40)+'». Ожидается экспорт HealthDiary (healthdiary-survey версии 1).');
        }
    }
    if(Object.prototype.hasOwnProperty.call(data,'formatVersion')){
        const version=Number(data.formatVersion);
        if(!Number.isFinite(version)||version!==HD_IMPORT_SURVEY_VERSION){
            return fail('Неподдерживаемая версия файла: «'+String(data.formatVersion).slice(0,20)+'». Ожидается healthdiary-survey версии 1.');
        }
    }
    const wrapper=data.survey&&typeof data.survey==='object'&&!Array.isArray(data.survey)?data.survey:null;
    const survey=wrapper||data;
    const questionsIn=Array.isArray(survey.questions)
        ?survey.questions.filter(item=>item&&typeof item==='object'&&!Array.isArray(item))
        :[];
    if(!questionsIn.length){
        if(!wrapper&&!survey.meta&&!Array.isArray(survey.questions)){
            return fail('В файле нет опроса: ожидались поля survey, meta или questions.');
        }
        return fail('В файле нет вопросов — импортировать нечего. Нужен экспорт HealthDiary или определение опроса с массивом questions.');
    }

    const asText=value=>{
        if(typeof value==='string')return value.replace(/\s+/g,' ').trim();
        if(typeof value==='number'&&Number.isFinite(value))return String(value);
        return '';
    };

    /* Разделы: числовые уникальные id, названия строками. Нет разделов —
       соберём их из sectionId вопросов, чтобы вопрос не остался «без рамки». */
    const sectionList=[];
    const sectionIds=new Set();
    let nextSectionId=1;
    (Array.isArray(survey.sections)?survey.sections:[]).forEach(raw=>{
        if(!raw||typeof raw!=='object')return;
        let id=Number(raw.id);
        if(!Number.isFinite(id)||id<=0||!Number.isInteger(id)||sectionIds.has(id)){
            while(sectionIds.has(nextSectionId))nextSectionId++;
            id=nextSectionId;
        }
        sectionIds.add(id);
        nextSectionId=Math.max(nextSectionId,id+1);
        sectionList.push({
            id,
            title:asText(raw.title)||('Раздел '+(sectionList.length+1)),
            description:asText(raw.description),
            collapsed:!!raw.collapsed
        });
    });

    /* Вопросы: уникальные числовые id; старый id запоминаем для связей. */
    const questionIds=new Set();
    const oldIdMap=new Map();
    let nextQuestionId=1;
    const questions=questionsIn.map(raw=>{
        const q=JSON.parse(JSON.stringify(raw));
        let id=Number(q.id);
        if(!Number.isFinite(id)||id<=0||!Number.isInteger(id)||questionIds.has(id)){
            while(questionIds.has(nextQuestionId))nextQuestionId++;
            id=nextQuestionId;
        }
        questionIds.add(id);
        nextQuestionId=Math.max(nextQuestionId,id+1);
        if(raw.id!=null&&!oldIdMap.has(String(raw.id)))oldIdMap.set(String(raw.id),id);
        q.id=id;
        if(!Array.isArray(q.options))q.options=[];
        return q;
    });

    if(!sectionList.length){
        const derived=[];
        questions.forEach(question=>{
            const key=String(question.sectionId==null?'':question.sectionId);
            if(derived.indexOf(key)<0)derived.push(key);
        });
        derived.forEach(()=>sectionList.push({id:sectionList.length+1,title:'Раздел '+(sectionList.length+1),description:'',collapsed:false}));
        questions.forEach(question=>{
            const key=String(question.sectionId==null?'':question.sectionId);
            question.sectionId=derived.indexOf(key)+1;
        });
    }else{
        const sectionIdByString=new Map(sectionList.map(section=>[String(section.id),section.id]));
        const fallback=sectionList[0].id;
        questions.forEach(question=>{
            const key=String(question.sectionId==null?'':question.sectionId);
            question.sectionId=sectionIdByString.has(key)?sectionIdByString.get(key):fallback;
        });
    }

    /* Координаты: у «сырого» объекта их может не быть — без них карточки легли
       бы в одну точку NaN. Раскладываем сеткой по разделам, как «Автораскладка». */
    const placed=new Map();
    questions.forEach(question=>{
        const x=Number(question.x),y=Number(question.y);
        if(Number.isFinite(x)&&Number.isFinite(y)){ question.x=x; question.y=y; return; }
        const key=String(question.sectionId);
        const row=placed.get(key)||0;
        placed.set(key,row+1);
        const sectionIndex=Math.max(0,sectionList.findIndex(section=>String(section.id)===key));
        question.x=100+(row%3)*360;
        question.y=180+sectionIndex*340+Math.floor(row/3)*260;
    });

    /* Связи: оставляем только те, что указывают на существующие вопросы;
       id связи — по порядку, optionIndex — число или null. */
    const rules=[];
    (Array.isArray(survey.rules)?survey.rules:[]).forEach(raw=>{
        if(!raw||typeof raw!=='object')return;
        const resolve=value=>{
            if(value==null)return null;
            if(oldIdMap.has(String(value)))return oldIdMap.get(String(value));
            const numeric=Number(value);
            return questionIds.has(numeric)?numeric:null;
        };
        const from=resolve(raw.from),to=resolve(raw.to);
        if(from==null||to==null||from===to)return;
        const rule=JSON.parse(JSON.stringify(raw));
        rule.id=rules.length+1;
        rule.from=from;
        rule.to=to;
        if(rule.optionIndex!=null&&!Number.isFinite(Number(rule.optionIndex)))rule.optionIndex=null;
        rules.push(rule);
    });

    const meta=survey.meta&&typeof survey.meta==='object'&&!Array.isArray(survey.meta)
        ?JSON.parse(JSON.stringify(survey.meta))
        :{};
    const title=asText(meta.title)||hdImportSurveyTitleFromFile(fileName);
    meta.title=title;
    if(typeof meta.type!=='string')meta.type='';
    if(typeof meta.category!=='string')meta.category='';
    if(typeof meta.description!=='string')meta.description='';
    if(typeof meta.instruction!=='string')meta.instruction='';
    meta.nextQuestionId=Math.max(1,...questions.map(question=>Number(question.id)||0))+1;

    return {
        ok:true,
        meta,
        sections:sectionList,
        questions,
        rules,
        title,
        droppedRules:Math.max(0,(Array.isArray(survey.rules)?survey.rules.length:0)-rules.length)
    };
}

function hdImportSurveyServerError(result){
    if(!result)return 'сервер не ответил';
    if(result.offline)return 'сервер недоступен';
    const text=String(result.message||'').trim();
    if(text)return text;
    return 'сервер ответил ошибкой'+(result.status?' '+result.status:'');
}

/* Сохранение: локальная коллекция в демо-режиме, POST черновика — с сессией. */
async function hdImportSurveySave(parsed,fileName){
    if(__hdImportSurveyBusy)return;
    __hdImportSurveyBusy=true;
    const fileNameLabel=String(fileName||'').slice(0,120);
    try{
        const serverMode=typeof hdServerSession==='function'&&!!hdServerSession();
        const localId=typeof uid==='function'?uid():('import-'+Date.now().toString(36));
        if(serverMode&&typeof hdApiRequest==='function'){
            const result=await hdApiRequest('POST','/api/constructor/surveys',{
                id:null,
                meta:parsed.meta,
                sections:parsed.sections,
                questions:parsed.questions,
                rules:parsed.rules
            });
            if(!result||!result.ok){
                hdImportSurveyError('Не удалось сохранить черновик в базе: '+hdImportSurveyServerError(result)+'. Опрос не импортирован.');
                return;
            }
            const summary=result.payload||{};
            const serverId=summary.id||null;
            if(serverId&&typeof hdRememberServerId==='function'){ try{ hdRememberServerId(localId,serverId); }catch(error){} }
            if(typeof renderDashboard==='function')renderDashboard();
            hdImportSurveySuccess(parsed,{mode:'server',serverId,publicId:summary.publicId},fileNameLabel);
            return;
        }
        /* Демо-режим: карточка со статусом «Черновик» в localStorage. */
        const survey={
            id:localId,
            meta:parsed.meta,
            sections:parsed.sections,
            questions:parsed.questions,
            rules:parsed.rules,
            status:'draft',
            updatedAt:'Только что'
        };
        const existing=typeof loadSurveys==='function'?loadSurveys():[];
        const list=[survey].concat((Array.isArray(existing)?existing:[]).filter(item=>!item||String(item.id)!==String(localId)));
        const saved=typeof commitSurveyCollection==='function'?commitSurveyCollection(list):false;
        if(!saved){
            hdImportSurveyError('Не удалось сохранить черновик в браузере: хранилище переполнено или недоступно. Освободите место и повторите импорт.');
            return;
        }
        if(typeof renderDashboard==='function')renderDashboard();
        hdImportSurveySuccess(parsed,{mode:'local',localId},fileNameLabel);
    }catch(error){
        hdImportSurveyError('Импорт прерван: '+String(error&&error.message||error));
    }finally{
        __hdImportSurveyBusy=false;
    }
}

function hdImportSurveySuccess(parsed,info,fileName){
    const qCount=parsed.questions.length;
    const sCount=parsed.sections.length;
    const noteParts=['Черновик не опубликован и никому не назначен. Пациенты увидят опрос только после публикации.'];
    if(parsed.droppedRules)noteParts.push('Связей пропущено: '+parsed.droppedRules+' (указывали на вопросы, которых нет в файле).');
    hdImportSurveyDialogShow({
        title:'Опрос импортирован как черновик',
        lead:'«'+parsed.title+'» сохранён в «Мои опросы» со статусом «Черновик».',
        facts:[
            {label:'Вопросов:',value:String(qCount)},
            {label:'Разделов:',value:String(sCount)},
            {label:'Файл:',value:fileName||'—'}
        ],
        note:noteParts.join(' '),
        buttons:[
            {label:'Открыть в конструкторе',kind:'primary',onClick:()=>{ hdImportSurveyDialogClose(); hdImportSurveyOpenInBuilder(info); }},
            {label:'Остаться в списке',onClick:()=>{ hdImportSurveyDialogClose(); hdImportSurveyRevealDraft(info); }}
        ]
    });
}

function hdImportSurveyOpenInBuilder(info){
    if(info&&info.mode==='server'&&info.serverId&&typeof hdOpenServerSurvey==='function'){
        hdOpenServerSurvey(info.serverId);
        return;
    }
    if(info&&info.localId&&typeof window.editSurvey==='function'){
        window.editSurvey(info.localId);
        return;
    }
    if(typeof showToast==='function')showToast('Черновик сохранён — откройте его кнопкой «Открыть» на карточке');
}

/* «Остаться в списке»: показываем, что черновик уже на дашборде. */
function hdImportSurveyRevealDraft(info){
    if(typeof showToast==='function')showToast('Черновик добавлен в «Мои опросы»');
    try{
        const grid=document.getElementById('surveyGrid');
        if(grid&&typeof grid.scrollIntoView==='function')grid.scrollIntoView({behavior:'smooth',block:'nearest'});
        else if(info&&info.mode==='server'&&typeof renderDashboard==='function')renderDashboard();
    }catch(error){ /* прокрутка не критична */ }
}

function hdImportSurveyError(message){
    hdImportSurveyDialogShow({
        title:'Не удалось импортировать опрос',
        error:message,
        buttons:[
            {label:'Выбрать другой файл',kind:'primary',onClick:()=>{ hdImportSurveyDialogClose(); hdImportSurveyPickFile(); }},
            {label:'Закрыть',onClick:hdImportSurveyDialogClose}
        ]
    });
}

/* Кнопка на дашборде и публичные точки входа (их же дергают проверки). */
window.hdImportSurveyOpen=hdImportSurveyOpen;
window.hdImportSurveyApply=hdImportSurveyApply;
window.hdImportSurveyParse=hdImportSurveyParse;
window.hdImportSurveyDialogClose=hdImportSurveyDialogClose;
