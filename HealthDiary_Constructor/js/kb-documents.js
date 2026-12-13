/* =====================================================================
   v200 — база знаний опроса (docs/rag-agent-design.md, §9)
   ---------------------------------------------------------------------
   Документ методики живёт на сервере и привязан к конкретному опросу.
   Браузер здесь только интерфейс: он не хранит файлы, не считает чанки и
   не решает, какие форматы допустимы. Перечень ограничений и лимиты
   приходят из GET /api/kb/formats (таблица helper.kb_file_formats), по
   ним же сервер проверяет загрузку — список в интерфейсе и проверка на
   сервере заведомо совпадают.

   Эндпоинты (все требуют серверной сессии, фильтр ApiAuthFilter):
     GET    /api/kb/formats              — форматы, права, правила
     POST   /api/kb/documents            — multipart: file, surveyId, title, rightsStatus
     GET    /api/kb/documents?surveyId=  — документы опроса
     GET    /api/kb/documents/{id}/chunks— нарезка с провенансом
     GET    /api/kb/documents/{id}/file  — исходный файл
     POST   /api/kb/documents/{id}/rights — правовой статус
     DELETE /api/kb/documents/{id}       — удалить документ
     GET    /api/kb/search?q=&surveyId=  — лексический поиск по чанкам

   Загрузка — единственный в проекте multipart-запрос: документ весит
   мегабайты, поэтому таймаут здесь 120 с, а не 8 с, как в hdApiRequest.
   ===================================================================== */

const HD_KB_UPLOAD_TIMEOUT_MS = 120000;
const HD_KB_TIMEOUT_MS = 20000;

/* Мост «врач → администратор» (docs/rag-admin-design.md, §3–4).
   Загрузка больше не публикует документ в RAG: она лишь кладёт заявку в
   очередь проверки. В рабочей схеме это POST /api/kb/documents; отдельной
   таблицы очереди в БД нет, поэтому здесь очередь и решения администратора
   живут в общем localStorage, чтобы кабинет врача и admin.html видели одни
   данные. */
const HD_KB_PENDING_KEY = 'hdAdminPending';
const HD_KB_DECISIONS_KEY = 'hdAdminDecisions';

/* Состояние панели. Данные — копия ответов сервера, источник правды не здесь. */
const hdKbState = {
    formats: [],
    rights: [],
    rules: [],
    maxDocuments: null,
    maxRequestMb: null,
    documents: [],
    surveys: [],
    surveyId: '',
    loaded: false,
    busy: false,
    error: ''
};

/* ------------------------------------------------------------ утилиты */

function hdKbText(value){
    return String(value==null?'':value)
        .replace(/&/g,'&amp;')
        .replace(/</g,'&lt;')
        .replace(/>/g,'&gt;')
        .replace(/"/g,'&quot;');
}

function hdKbFormatBytes(bytes){
    const size=Number(bytes)||0;
    if(size<1024)return size+' Б';
    if(size<1024*1024)return Math.round(size/1024)+' КБ';
    return (size/(1024*1024)).toFixed(1).replace('.',',')+' МБ';
}

function hdKbFormatDate(value){
    if(!value)return '—';
    const date=new Date(value);
    if(isNaN(date.getTime()))return '—';
    const pad=n=>String(n).padStart(2,'0');
    return pad(date.getDate())+'.'+pad(date.getMonth()+1)+'.'+date.getFullYear();
}

function hdKbExtension(name){
    const text=String(name||'');
    const dot=text.lastIndexOf('.');
    if(dot<0||dot===text.length-1)return '';
    return text.slice(dot+1).toLowerCase();
}

function hdKbFormatFor(extension){
    const ext=String(extension||'').toLowerCase();
    for(let i=0;i<hdKbState.formats.length;i++){
        if(String(hdKbState.formats[i].extension||'').toLowerCase()===ext)return hdKbState.formats[i];
    }
    return null;
}

function hdKbAllowedLabels(){
    const labels=hdKbState.formats.map(item=>item.label||item.extension);
    return labels.length?labels.join(', '):'нет доступных форматов';
}

/* Подписи прав: сервер отдаёт display_name из surveys.rights_statuses. */
function hdKbRightsLabel(code){
    const target=String(code||'');
    for(let i=0;i<hdKbState.rights.length;i++){
        if(String(hdKbState.rights[i].code||'')===target)return hdKbState.rights[i].label||target;
    }
    return target||'—';
}

function hdKbRightsIndexable(code){
    for(let i=0;i<hdKbState.rights.length;i++){
        if(String(hdKbState.rights[i].code||'')===String(code||''))return !!hdKbState.rights[i].indexable;
    }
    return false;
}

/* ------------------------------------------- мост «врач → администратор» */

function hdKbStorage(){
    try{
        return typeof localStorage!=='undefined'&&localStorage?localStorage:null;
    }catch(error){return null}
}

function hdKbReadList(key){
    const storage=hdKbStorage();
    if(!storage)return [];
    try{
        const raw=storage.getItem(key);
        if(!raw)return [];
        const list=JSON.parse(raw);
        return Array.isArray(list)?list:[];
    }catch(error){return []}
}

function hdKbWriteList(key,list){
    const storage=hdKbStorage();
    if(!storage)return false;
    try{
        storage.setItem(key,JSON.stringify(list.slice(0,60)));
        return true;
    }catch(error){return false}
}

function hdKbPendingList(){return hdKbReadList(HD_KB_PENDING_KEY)}

function hdKbDecisionList(){return hdKbReadList(HD_KB_DECISIONS_KEY)}

/* Заявка: тот же набор полей, что читает hdAdmSyncPending в admin-store.js.
   documentId — id документа на сервере, по нему карточка находит свою заявку. */
function hdKbPushPending(payload){
    const list=hdKbPendingList();
    const id=payload.id||('kb-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2,8));
    if(list.some(item=>item&&item.id===id))return null;

    const record={
        id:id,
        title:String(payload.title||payload.fileName||'Документ'),
        fileName:String(payload.fileName||''),
        surveyId:String(payload.surveyId||''),
        rights:String(payload.rights||'unknown'),
        sha256:String(payload.sha256||''),
        sizeBytes:Number(payload.sizeBytes)||0,
        pageCount:Number(payload.pageCount)||0,
        mimeType:String(payload.mimeType||''),
        originalKind:String(payload.originalKind||'text'),
        author:String(payload.author||'Врач'),
        authorEmail:String(payload.authorEmail||''),
        at:String(payload.at||new Date().toISOString()),
        text:String(payload.text||''),
        note:String(payload.note||''),
        documentId:String(payload.documentId||'')
    };
    list.unshift(record);
    hdKbWriteList(HD_KB_PENDING_KEY,list);
    return record;
}

/* Решение администратора для заявки. Ищем по трём признакам: ссылка на
   заявку (sourceRef), id документа и sha256 — какой-нибудь из них есть
   всегда, даже если админ импортировал заявку под своим id. */
function hdKbDecisionFor(pending){
    if(!pending)return null;
    const list=hdKbDecisionList();
    for(let i=0;i<list.length;i++){
        const item=list[i]||{};
        if(item.sourceRef&&item.sourceRef===pending.id)return item;
        if(pending.documentId&&item.docId===pending.documentId)return item;
        if(item.sha256&&pending.sha256&&item.sha256===pending.sha256)return item;
    }
    return null;
}

function hdKbSubmissionOf(documentId){
    const id=String(documentId||'');
    if(!id)return null;
    const list=hdKbPendingList();
    for(let i=0;i<list.length;i++){
        if(list[i]&&String(list[i].documentId||'')===id)return list[i];
    }
    return null;
}

/* Подпись состояния заявки для карточки документа. */
function hdKbSubmissionStatus(documentId){
    const pending=hdKbSubmissionOf(documentId);
    if(!pending)return null;
    const decision=hdKbDecisionFor(pending);
    if(!decision)return {label:'На проверке у администратора',cls:'kb-pill-info'};
    if(String(decision.state||'')==='approved')return {label:'Одобрен',cls:'kb-pill-ok'};
    return {label:'Возвращён с замечаниями',cls:'kb-pill-warn'};
}


/* --------------------------------------------------------------- запросы */

/* Запрос к /api/kb. Отличается от hdApiRequest тем, что умеет multipart,
   длинный таймаут и отдачу бинарных ответов (скачивание файла). */
async function hdKbRequest(method,path,options){
    const opts=options||{};
    const session=typeof hdServerSession==='function'?hdServerSession():null;
    if(!session||!session.token)return {ok:false,status:0,offline:false,payload:null,message:'Нужен вход в серверную учётную запись'};

    const controller=typeof AbortController==='function'?new AbortController():null;
    const timeout=Number(opts.timeoutMs)||HD_KB_TIMEOUT_MS;
    const timer=controller?setTimeout(()=>controller.abort(),timeout):null;
    const headers={};
    headers['Authorization']='Bearer '+session.token;

    let body;
    if(opts.form){body=opts.form;}
    else if(opts.json!==undefined){headers['Content-Type']='application/json;charset=UTF-8';body=JSON.stringify(opts.json);}

    try{
        const response=await fetch(HD_API_BASE+path,{
            method,
            headers,
            body,
            signal:controller?controller.signal:undefined,
            cache:'no-store'
        });

        if(response.status===401){
            if(typeof hdServerExpired==='function')hdServerExpired('Сессия истекла, войдите заново');
            return {ok:false,status:401,offline:false,payload:null,message:'Сессия истекла, войдите заново'};
        }

        if(opts.binary&&response.ok){
            const blob=await response.blob();
            return {ok:true,status:response.status,offline:false,payload:null,blob};
        }

        let payload=null;
        const text=await response.text();
        if(text){try{payload=JSON.parse(text)}catch(e){payload=null}}

        if(!response.ok){
            const message=typeof hdServerErrorMessage==='function'
                ?hdServerErrorMessage(payload,'Ошибка сервера ('+response.status+')')
                :(payload&&payload.error?payload.error:'Ошибка сервера ('+response.status+')');
            return {ok:false,status:response.status,offline:false,payload,message};
        }

        return {ok:true,status:response.status,offline:false,payload};
    }catch(error){
        return {ok:false,status:0,offline:true,payload:null,message:'Сервер недоступен: '+(error&&error.name==='AbortError'?'истекло время ожидания':'нет связи')};
    }finally{
        if(timer)clearTimeout(timer);
    }
}

/* ------------------------------------------------------- загрузка данных */

async function hdKbLoadRestrictions(){
    const result=await hdKbRequest('GET','/api/kb/formats');
    if(!result.ok){hdKbState.error=result.message;return result;}

    const payload=result.payload||{};
    hdKbState.formats=Array.isArray(payload.formats)?payload.formats:[];
    hdKbState.rights=Array.isArray(payload.rightsStatuses)?payload.rightsStatuses:[];
    hdKbState.rules=Array.isArray(payload.rules)?payload.rules:[];
    hdKbState.maxDocuments=typeof payload.maxDocumentsPerSurvey==='number'?payload.maxDocumentsPerSurvey:null;
    hdKbState.maxRequestMb=typeof payload.maxRequestSizeMb==='number'?payload.maxRequestSizeMb:null;
    return result;
}

async function hdKbLoadSurveys(){
    if(typeof hdServerSession!=='function'||!hdServerSession()){
        return {ok:false,status:0,payload:null,message:'Нужен вход в серверную учётную запись'};
    }
    if(typeof hdServerLoadSurveys!=='function')return {ok:false,status:0,payload:null,message:'Не найден загрузчик опросов'};
    const result=await hdServerLoadSurveys();
    if(!result.ok)return result;
    hdKbState.surveys=Array.isArray(result.items)?result.items:[];
    return result;
}

async function hdKbLoadDocuments(){
    const query=hdKbState.surveyId?'?surveyId='+encodeURIComponent(hdKbState.surveyId):'';
    const result=await hdKbRequest('GET','/api/kb/documents'+query);
    if(!result.ok){hdKbState.error=result.message;return result;}
    hdKbState.documents=Array.isArray(result.payload)?result.payload:[];
    return result;
}

/* ------------------------------------------------------------- отрисовка */

function hdKbRenderRestrictions(){
    const host=document.getElementById('kbRestrictionsBody');
    if(!host)return;

    if(!hdKbState.formats.length){
        host.innerHTML='<p class="kb-rules-lead">Список форматов не загрузился. '
            +'Перезагрузите страницу или попробуйте позже.</p>';
        return;
    }

    /* Тексты ограничений для врача — простые, без служебных подробностей.
       Сервер по-прежнему решает, что принять: здесь те же форматы и пределы,
       что приходят из GET /api/kb/formats. */
    const simpleNotes={
        pdf:'Подойдёт PDF с текстом, который можно выделить. Скан или фото страницы не распознаётся: приложите PDF с текстом или DOCX.',
        docx:'Word 2007 и новее. Старый формат .doc не подойдёт.',
        txt:'Простой текст. Файл в старой кодировке может не прочитаться: пересохраните его в UTF-8.',
        md:'Простой текст. Заголовки в файле станут разделами документа.'
    };

    const rows=hdKbState.formats.map(item=>{
        const note=simpleNotes[String(item.extension||'').toLowerCase()]||'';
        return '<li class="kb-format">'
            +'<div class="kb-format-top"><strong>'+hdKbText(item.label||item.extension)+'</strong>'
            +'<span class="kb-format-size">до '+hdKbText(item.maxSizeMb)+' МБ</span></div>'
            +(note?'<span class="kb-format-note">'+hdKbText(note)+'</span>':'')
            +'</li>';
    }).join('');

    const limits=[];
    if(hdKbState.maxDocuments)limits.push('До '+hdKbState.maxDocuments+' документов на один опрос.');
    if(hdKbState.maxRequestMb)limits.push('Одна отправка — до '+hdKbState.maxRequestMb+' МБ.');

    host.innerHTML='<p class="kb-rules-lead">Форматы и размеры файлов, которые принимает база знаний.</p>'
        +'<ul class="kb-format-list">'+rows+'</ul>'
        +(limits.length?'<h4>Лимиты</h4><ul class="kb-rule-list">'
            +limits.map(text=>'<li>'+hdKbText(text)+'</li>').join('')+'</ul>':'')
        +'<p class="kb-rules-foot">После загрузки документ проверяет администратор. '
        +'В ответах он участвует только после одобрения.</p>';
}

function hdKbToggleRestrictions(button){
    const body=document.getElementById('kbRestrictionsBody');
    if(!body||!button)return;
    const expanded=button.getAttribute('aria-expanded')!=='true';
    button.setAttribute('aria-expanded',String(expanded));
    body.hidden=!expanded;
}

function hdKbRightsOptions(selected){
    return hdKbState.rights.map(item=>{
        const mark=item.indexable?'':' (не индексируется)';
        return '<option value="'+hdKbText(item.code)+'"'+(item.code===selected?' selected':'')+'>'
            +hdKbText(item.label)+mark+'</option>';
    }).join('');
}

function hdKbRenderSurveyFilter(){
    const select=document.getElementById('kbSurveyFilter');
    if(select){
        const current=hdKbState.surveyId;
        let html='<option value="">Все опросы</option>';
        hdKbState.surveys.forEach(item=>{
            const label=item.title||'Без названия';
            html+='<option value="'+hdKbText(item.id)+'"'+(String(item.id)===String(current)?' selected':'')+'>'
                +hdKbText(label)+'</option>';
        });
        select.innerHTML=html;
        select.value=current||'';
    }

    const uploadSelect=document.getElementById('kbUploadSurvey');
    if(uploadSelect){
        let html='';
        hdKbState.surveys.forEach(item=>{
            const label=item.title||'Без названия';
            html+='<option value="'+hdKbText(item.id)+'"'+(String(item.id)===String(hdKbState.surveyId)?' selected':'')+'>'
                +hdKbText(label)+'</option>';
        });
        uploadSelect.innerHTML=html
            ?'<option value="">Выберите опрос</option>'+html
            :'<option value="">Нет доступных опросов</option>';
    }
}

/* Врачу показываем только то, что меняет его решение: обработан документ
   или нет. Внутренние состояния нарезки (uploaded/chunked/indexed) — деталь
   конвейера, на экране они не нужны. */
function hdKbStatusLabel(status){
    if(status==='failed')return {label:'Не удалось разобрать',cls:'kb-pill-warn'};
    if(status==='archived')return {label:'В архиве',cls:'kb-pill-muted'};
    return null;
}

function hdKbDocumentCard(item){
    const status=hdKbStatusLabel(item.status);
    const submission=hdKbSubmissionStatus(item.id);
    const indexable=hdKbRightsIndexable(item.rightsStatus);
    const rightsWarning=!indexable;
    const meta=[
        hdKbText(String(item.extension||'').toUpperCase()),
        hdKbFormatBytes(item.sizeBytes),
        (Number(item.pageCount)||0)>0?Number(item.pageCount)+' с.':'страницы не определены',
        'загружен '+hdKbFormatDate(item.uploadedAt)
    ].join(' · ');

    const card=document.createElement('article');
    card.className='kb-doc';
    card.setAttribute('data-doc-id',String(item.id||''));
    card.innerHTML='<div class="kb-doc-head">'
        +'<div class="kb-doc-title-wrap"><h3>'+hdKbText(item.title||item.fileName||'Документ')+'</h3>'
        +'<span class="kb-doc-survey">'+hdKbText(item.surveyTitle||'Опрос')+'</span></div>'
        +'<div class="kb-doc-pills">'
        +(status?'<span class="kb-pill '+status.cls+'">'+hdKbText(status.label)+'</span>':'')
        +(submission?'<span class="kb-pill '+submission.cls+'">'+hdKbText(submission.label)+'</span>':'')
        +'</div>'
        +'</div>'
        +'<p class="kb-doc-meta">'+meta+'</p>'
        +(rightsWarning?'<p class="kb-doc-warn">Документ сохранён, но в ответах он участвует только после подтверждения прав.</p>':'')
        +'<div class="kb-doc-actions">'
        +'<button type="button" class="kb-action" data-action="preview">Предпросмотр</button>'
        +'<button type="button" class="kb-action" data-action="download">Скачать</button>'
        +'<button type="button" class="kb-action kb-action-danger" data-action="delete">Удалить</button>'
        +'</div>';

    card.querySelector('[data-action="preview"]').addEventListener('click',event=>{
        event.stopPropagation();
        hdKbPreview(item);
    });
    card.querySelector('[data-action="download"]').addEventListener('click',event=>{
        event.stopPropagation();
        hdKbDownload(item);
    });
    card.querySelector('[data-action="delete"]').addEventListener('click',event=>{
        event.stopPropagation();
        hdKbDelete(item);
    });

    return card;
}

/* Очередь проверки глазами врача: что ушло администратору, чем это
   закончилось и что он написал в письме. Здесь только чтение: менять
   решение нельзя, можно лишь загрузить исправленный файл заново. */
function hdKbRenderReview(){
    const host=document.getElementById('kbReviewStrip');
    if(!host)return;

    const list=hdKbPendingList();
    if(!list.length){
        host.hidden=true;
        host.innerHTML='';
        return;
    }

    const rows=list.slice(0,6).map(item=>{
        const decision=hdKbDecisionFor(item);
        const approved=!!decision&&String(decision.state||'')==='approved';

        let pill='<span class="kb-pill kb-pill-info">На проверке</span>';
        if(decision)pill='<span class="kb-pill '+(approved?'kb-pill-ok':'kb-pill-warn')+'">'
            +(approved?'Одобрен':'Возвращён')+'</span>';

        const meta=[hdKbFormatDate(item.at),item.fileName||'']
            .filter(Boolean)
            .map(part=>hdKbText(part))
            .join(' · ');

        let body='';
        if(!decision){
            body='<p class="kb-review-note">Администратор ещё не смотрел файл. Документ не участвует '
                +'в ответах советчика, пока его не подключат к базе знаний опроса.</p>';
        }else if(approved){
            body='<p class="kb-review-note">Документ подключён к базе знаний опроса: его фрагменты '
                +'попадают в ответы с указанием источника.</p>';
        }else{
            if(decision.comment)body+='<p class="kb-review-comment">'+hdKbText(decision.comment)+'</p>';
            body+='<p class="kb-review-note">Исправьте замечания и загрузите файл снова — заявка '
                +'вернётся в очередь проверки.</p>';
        }
        if(decision&&decision.body){
            body+='<details class="kb-review-letter"><summary>Письмо с результатами проверки</summary>'
                +'<pre>'+hdKbText(decision.body)+'</pre></details>';
        }

        return '<article class="kb-review-item">'
            +'<div class="kb-review-head">'
            +'<h3 class="kb-review-title">'+hdKbText(item.title||item.fileName||'Документ')+'</h3>'
            +pill
            +'</div>'
            +'<p class="kb-review-meta">'+meta+'</p>'
            +body
            +'</article>';
    }).join('');

    host.hidden=false;
    host.innerHTML='<h3 class="kb-review-lead">Ваши заявки на подключение</h3>'
        +'<div class="kb-review">'+rows+'</div>';
}

function hdKbRenderDocuments(){
    const host=document.getElementById('kbDocuments');
    const summary=document.getElementById('kbSummary');
    hdKbRenderReview();
    if(!host)return;

    const total=hdKbState.documents.length;
    if(summary){
        const where=hdKbState.surveyId?'выбранного опроса':'всех опросов';
        summary.textContent=total
            ?total+' документ(ов) '+where
            :'Документов нет';
    }

    if(!total){
        host.innerHTML='<div class="kb-empty">'
            +'<h3>К опросу пока не привязан ни один документ</h3>'
            +'<p>Загрузите PDF с текстом, DOCX или TXT/MD — документ разберётся по разделам '
            +'и страницам. Потом его проверит администратор: в ответах он участвует только '
            +'после одобрения.</p>'
            +'<button type="button" class="btn-primary compact" onclick="hdKbOpenUpload()">Добавить документ</button>'
            +'</div>';
        return;
    }

    host.innerHTML='';
    hdKbState.documents.forEach(item=>host.appendChild(hdKbDocumentCard(item)));
}

/* ------------------------------------------------------------ действия */

async function hdKbRefresh(){
    if(hdKbState.busy)return;
    hdKbState.busy=true;
    hdKbState.error='';

    const host=document.getElementById('kbDocuments');
    if(host&&!hdKbState.loaded)host.innerHTML='<div class="kb-loading">Загружаем документы из базы…</div>';

    if(!hdKbState.formats.length)await hdKbLoadRestrictions();
    if(!hdKbState.surveys.length)await hdKbLoadSurveys();

    const result=await hdKbLoadDocuments();
    hdKbState.busy=false;
    hdKbState.loaded=true;

    hdKbRenderRestrictions();
    hdKbRenderSurveyFilter();
    hdKbApplyFormats();

    if(!result.ok){
        if(host){
            /* v209: без серверной сессии «Повторить» не может исправить отсутствие
               входа — показываем кнопку «Войти», а не бессмысленный повтор. */
            const session=typeof hdServerSession==='function'?hdServerSession():null;
            const needLogin=!session||result.status===401;
            host.innerHTML=needLogin
                ?'<div class="kb-empty"><h3>Нужен вход в серверную учётную запись</h3>'
                    +'<p>Документы хранятся на сервере: войдите, чтобы увидеть загруженные файлы.</p>'
                    +'<a class="btn-secondary compact" href="login.html?role=creator">Войти</a></div>'
                :'<div class="kb-empty"><h3>Не удалось загрузить документы</h3>'
                    +'<p>'+hdKbText(result.message||'Сервер недоступен')+'</p>'
                    +'<button type="button" class="btn-secondary compact" onclick="hdKbRefresh()">Повторить</button></div>';
        }
        return;
    }

    hdKbRenderDocuments();
}

function hdKbChangeSurvey(value){
    hdKbState.surveyId=String(value||'');
    hdKbClearSearch();
    hdKbLoadDocuments().then(result=>{
        if(!result.ok)hdToast(result.message);
        hdKbRenderDocuments();
    });
}

/* Что браузер умеет показать сам. DOCX — нет: он только скачивается,
   поэтому честнее отказать сразу, чем открыть пустую вкладку. */
const HD_KB_VIEWABLE=['pdf','png','jpg','jpeg','webp','gif','txt','md'];

function hdKbViewable(item){
    const extension=String(item&&(item.extension||hdKbExtension(item.fileName||''))||'').toLowerCase();
    return HD_KB_VIEWABLE.indexOf(extension)>=0;
}

async function hdKbPreview(item){
    if(!hdKbViewable(item)){
        hdToast('Браузер не показывает этот формат — скачайте файл и откройте его в своей программе');
        return;
    }
    const result=await hdKbRequest('GET','/api/kb/documents/'+encodeURIComponent(item.id)+'/file',{
        binary:true,
        timeoutMs:60000
    });
    if(!result.ok){hdToast(result.message);return;}
    const url=URL.createObjectURL(result.blob);
    const preview=window.open(url,'_blank','noopener,noreferrer');
    if(!preview){hdToast('Разрешите открытие новой вкладки для предпросмотра');}
    setTimeout(()=>URL.revokeObjectURL(url),60000);
}

async function hdKbDownload(item){
    const result=await hdKbRequest('GET','/api/kb/documents/'+encodeURIComponent(item.id)+'/file',{
        binary:true,
        timeoutMs:60000
    });
    if(!result.ok){hdToast(result.message);return;}

    const url=URL.createObjectURL(result.blob);
    const link=document.createElement('a');
    link.href=url;
    link.download=item.fileName||('document.'+(item.extension||'bin'));
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    setTimeout(()=>URL.revokeObjectURL(url),4000);
}

/* Изменение статуса прав выполняется на уровне опроса, не документа. */
async function hdKbDelete(item){
    const title=item.title||item.fileName||'документ';
    if(typeof confirm==='function'&&!confirm('Удалить «'+title+'» из базы знаний опроса?'))return;

    const result=await hdKbRequest('DELETE','/api/kb/documents/'+encodeURIComponent(item.id));
    if(!result.ok){hdToast(result.message);return;}

    hdToast('Документ удалён');
    await hdKbLoadDocuments();
    hdKbRenderDocuments();
}

/* --------------------------------------------------------------- поиск */

function hdKbClearSearch(){
    const results=document.getElementById('kbSearchResults');
    const list=document.getElementById('kbDocuments');
    const input=document.getElementById('kbSearchInput');
    if(results){results.hidden=true;results.innerHTML='';}
    if(list)list.hidden=false;
    if(input)input.value='';
}

function hdKbSearchKey(event){
    if(event&&event.key==='Enter'){event.preventDefault();hdKbSearch();}
}

async function hdKbSearch(){
    const input=document.getElementById('kbSearchInput');
    const results=document.getElementById('kbSearchResults');
    const list=document.getElementById('kbDocuments');
    const query=input?input.value.trim():'';
    if(!results||!list)return;

    if(!query){hdKbClearSearch();return;}

    results.hidden=false;
    list.hidden=true;
    results.innerHTML='<p class="kb-note">Ищем по документам…</p>';

    const surveyPart=hdKbState.surveyId?'&surveyId='+encodeURIComponent(hdKbState.surveyId):'';
    const result=await hdKbRequest('GET','/api/kb/search?q='+encodeURIComponent(query)+surveyPart);
    if(!result.ok){
        results.innerHTML='<p class="kb-note">'+hdKbText(result.message||'Поиск не выполнен')+'</p>';
        return;
    }

    const hits=Array.isArray(result.payload)?result.payload:[];
    if(!hits.length){
        results.innerHTML='<div class="kb-empty"><h3>Ничего не найдено</h3>'
            +'<p>Поиск лексический: он находит словоформы из запроса, но не синонимы и не смысл. '
            +'В выдачу попадают только документы с подтверждёнными правами.</p></div>';
        return;
    }

    const cards=hits.map(hit=>{
        const where=[];
        if(hit.headingPath)where.push(hdKbText(hit.headingPath));
        if(hit.page!=null)where.push('с. '+hdKbText(hit.page));
        const cite=[];
        if(hit.ordinal!=null)cite.push('фрагмент '+hdKbText(hit.ordinal));
        if(hit.page!=null)cite.push('с. '+hdKbText(hit.page));
        return '<article class="kb-hit">'
            +'<div class="kb-hit-head">'
            +'<span class="kb-hit-doc">'+hdKbText(hit.docTitle||'Документ')+'</span>'
            +'<span class="kb-hit-cite" title="'+hdKbText(hit.citation||'')+'">'
            +hdKbText(cite.length?cite.join(' · '):'источник')+'</span>'
            +'</div>'
            +'<p class="kb-hit-text">'+hdKbText(hit.snippet||'')+'</p>'
            +(where.length?'<p class="kb-hit-where">'+where.join(' · ')+'</p>':'')
            +'</article>';
    }).join('');

    results.innerHTML='<p class="kb-note">Найдено '+hits.length+'. Поиск лексический: словоформы из запроса, без синонимов и смысла. '
        +'У каждого попадания указан документ, фрагмент и страница — проверяемая ссылка на источник.</p>'+cards;
}

/* ------------------------------------------------------------- загрузка */

function hdKbApplyFormats(){
    const input=document.getElementById('kbUploadFile');
    if(!input)return;
    const accept=hdKbState.formats.map(item=>'.'+item.extension).join(',');
    if(accept)input.setAttribute('accept',accept);
}

function hdKbOpenUpload(){
    const modal=document.getElementById('kbUploadModal');
    if(!modal)return;

    hdKbRenderSurveyFilter();

    const title=document.getElementById('kbUploadTitleInput');
    if(title)title.value='';
    const file=document.getElementById('kbUploadFile');
    if(file)file.value='';
    const info=document.getElementById('kbFileInfo');
    if(info){info.hidden=true;info.innerHTML='';}

    const note=document.getElementById('kbUploadNote');
    if(note){
        const parts=[];
        if(hdKbState.formats.length){
            parts.push('Форматы: '+hdKbAllowedLabels()+'.');
            parts.push('Если PDF — это скан без текста, файл не распознаётся: '
                +'приложите PDF с текстом или DOCX.');
        }
        if(hdKbState.maxRequestMb)parts.push('Одна отправка — до '+hdKbState.maxRequestMb+' МБ.');
        if(hdKbState.maxDocuments)parts.push('До '+hdKbState.maxDocuments+' документов на опрос.');
        parts.push('После загрузки документ проверяет администратор: в ответах он '
            +'участвует только после одобрения.');
        note.textContent=parts.join(' ');
    }

    modal.classList.add('open');
    modal.setAttribute('aria-hidden','false');
    const first=document.getElementById('kbUploadSurvey');
    if(first&&first.focus)setTimeout(()=>first.focus(),50);
}

function hdKbCloseUpload(){
    const modal=document.getElementById('kbUploadModal');
    if(!modal)return;
    modal.classList.remove('open');
    modal.setAttribute('aria-hidden','true');
}

function hdKbFilePicked(){
    const input=document.getElementById('kbUploadFile');
    const info=document.getElementById('kbFileInfo');
    if(!input||!info)return;

    if(!input.files||!input.files.length){info.hidden=true;info.innerHTML='';return;}

    const file=input.files[0];
    const extension=hdKbExtension(file.name);
    const format=hdKbFormatFor(extension);
    info.hidden=false;

    if(!format){
        info.className='kb-filedrop kb-filedrop-bad';
        info.innerHTML='<strong>'+hdKbText(file.name)+'</strong>'
            +'<span>Формат «'+(hdKbText(extension)||'без расширения')+'» не поддерживается. '
            +'Допустимые: '+hdKbText(hdKbAllowedLabels())+'.</span>';
        return;
    }

    const limit=Number(format.maxSizeMb||0)*1024*1024;
    const tooBig=limit>0&&file.size>limit;

    info.className='kb-filedrop'+(tooBig?' kb-filedrop-bad':' kb-filedrop-ok');
    info.innerHTML='<strong>'+hdKbText(file.name)+'</strong>'
        +'<span>'+hdKbText(format.label)+' · '+hdKbFormatBytes(file.size)
        +(tooBig?' — больше предела '+format.maxSizeMb+' МБ':' — в пределах '+format.maxSizeMb+' МБ')
        +'</span>';
}

async function hdKbSubmitUpload(event){
    if(event)event.preventDefault();

    const surveySelect=document.getElementById('kbUploadSurvey');
    const fileInput=document.getElementById('kbUploadFile');
    const titleInput=document.getElementById('kbUploadTitleInput');
    const submit=document.getElementById('kbUploadSubmit');

    const surveyId=surveySelect?surveySelect.value:'';
    if(!surveyId){hdToast('Выберите опрос');return;}
    if(!fileInput||!fileInput.files||!fileInput.files.length){hdToast('Выберите файл');return;}

    const file=fileInput.files[0];
    const extension=hdKbExtension(file.name);
    const format=hdKbFormatFor(extension);

    /* Проверки ниже повторяют серверные, чтобы не ждать сеть ради отказа.
       Решает всё равно сервер: helper.kb_file_formats — источник правды. */
    if(!format){
        hdToast('Формат «'+(extension||'без расширения')+'» не поддерживается. Допустимые: '+hdKbAllowedLabels());
        return;
    }
    const limit=Number(format.maxSizeMb||0)*1024*1024;
    if(limit>0&&file.size>limit){
        hdToast('Файл больше '+format.maxSizeMb+' МБ: для '+format.label+' это предел');
        return;
    }

    const form=new FormData();
    form.append('file',file,file.name);
    form.append('surveyId',surveyId);
    form.append('title',titleInput?titleInput.value.trim():'');

    if(submit){submit.disabled=true;submit.textContent='Отправляем…';}
    const result=await hdKbRequest('POST','/api/kb/documents',{form,timeoutMs:HD_KB_UPLOAD_TIMEOUT_MS});
    if(submit){submit.disabled=false;submit.textContent='Отправить на проверку';}

    if(!result.ok){hdToast(result.message||'Не удалось загрузить документ');return;}

    const saved=result.payload||{};
    hdKbCloseUpload();

    /* Заявка уходит администратору, а не в RAG: файл сохранён, но в ответах
       советчика не участвует до подключения (docs/rag-admin-design.md, §4). */
    const session=typeof hdServerSession==='function'?hdServerSession():null;
    const kind=extension==='pdf'?'pdf':(extension==='docx'?'docx':'text');
    /* Админка принимает заявку с текстом: без него документ нельзя проверить
       (получит статус «Не разобрался», врач — отказ). Сервер файл уже разобрал,
       поэтому текст берём из канонических чанков, склеивая их в разделы. */
    let pendingText='';
    if(saved.id){
        const chunksResult=await hdKbRequest('GET','/api/kb/documents/'+encodeURIComponent(saved.id)+'/chunks');
        const chunks=Array.isArray(chunksResult.payload)?chunksResult.payload:[];
        pendingText=chunks.map(chunk=>{
            const heading=String(chunk.headingPath||'').trim();
            const body=String(chunk.text||'').trim();
            return heading?('## '+heading+'\n'+body):body;
        }).filter(Boolean).join('\n\n');
    }
    hdKbPushPending({
        title:String(saved.title||(titleInput?titleInput.value.trim():'')||file.name),
        fileName:file.name,
        surveyId:String(saved.surveyId||surveyId),
        rights:String(saved.rightsStatus||'unknown'),
        sha256:String(saved.sha256||''),
        sizeBytes:Number(saved.sizeBytes||file.size||0),
        pageCount:Number(saved.pageCount||0),
        mimeType:String(saved.mimeType||file.type||''),
        originalKind:kind,
        author:String(session&&(session.displayName||session.email)||'Врач'),
        authorEmail:String(session&&session.email||''),
        note:'Заявка из кабинета врача',
        text:pendingText,
        documentId:String(saved.id||'')
    });
    hdToast('Документ «'+String(saved.title||file.name||'файл')+'» отправлен на проверку администратору');

    if(!hdKbState.surveyId&&saved.surveyId)hdKbState.surveyId=String(saved.surveyId);
    await hdKbLoadDocuments();
    hdKbRenderSurveyFilter();
    hdKbRenderDocuments();
}

/* ------------------------------------------------------------- запуск */

function hdKbInit(){
    if(!document.getElementById('kbPanel'))return;
    hdKbRefresh();
}

if(document.readyState==='loading'){
    document.addEventListener('DOMContentLoaded',hdKbInit);
}else{
    hdKbInit();
}
