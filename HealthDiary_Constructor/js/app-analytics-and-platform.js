/* HealthDiary module: Analytics page, dashboard refinements and platform-level interactions.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v22 structural / analytics upgrade ================= */
function graphHasPath(from,to,edgeList=rules){
    if(from===to)return true;
    const adj={};
    questions.forEach(q=>adj[q.id]=[]);
    edgeList.forEach(r=>{if(adj[r.from])adj[r.from].push(r.to)});
    const seen=new Set([from]), queue=[from];
    while(queue.length){
        const id=queue.shift();
        for(const next of (adj[id]||[])){
            if(next===to)return true;
            if(!seen.has(next)){seen.add(next);queue.push(next)}
        }
    }
    return false;
}
function wouldCreateCycle(from,to,extra=[]){
    if(!from||!to||from===to)return true;
    const candidate=rules.concat(extra);
    return graphHasPath(to,from,candidate);
}
function notifyCycle(){showToast('Связь не добавлена: она создаёт зацикливание в опросе. Выберите следующий вопрос или раздел без возврата назад.');}
function addRuleSafe(from,answer,isFromTop,to,optionIndex=null,silent=false){
    from=Number(from);to=Number(to);
    if(!from||!to||from===to){if(!silent)showToast('Нельзя соединить элемент с самим собой');return false}
    const cleaned=rules.filter(r=>!(r.from===from && r.isFromTop===!!isFromTop && (isFromTop ? true : (optionIndex!=null && r.optionIndex!=null ? r.optionIndex===optionIndex : r.answer===answer))));
    if(graphHasPath(to,from,cleaned)){
        if(!silent)notifyCycle();
        return false;
    }
    // Dragging a normal connection follows the same exclusive routing rule.
    if(isFromTop) cleaned.splice(0,cleaned.length,...cleaned.filter(r=>r.from!==from));
    else if(cleaned.some(r=>r.from===from && (r.isFromTop || r.kind==='condition'))) cleaned.splice(0,cleaned.length,...cleaned.filter(r=>r.from!==from));
    rules=cleaned;
    rules.push({id:nextRId++,from,to,answer:answer||'',optionIndex:optionIndex,isFromTop:!!isFromTop,kind:'normal'});
    return true;
}
function setRule(from,answer,isFromTop,to,optionIndex=null){
    from=Number(from); to=to===''||to==null?null:Number(to); isFromTop=!!isFromTop;
    // One mode per question: one question-level exit OR answer-level exits.
    if(isFromTop){
        rules=rules.filter(r=>r.from!==from);
    }else{
        // Selecting an answer-level transition switches the question into answer mode.
        // Existing question-level/conditional exits are removed, while other answer options stay.
        if(rules.some(r=>r.from===from && (r.isFromTop || r.kind==='condition'))) rules=rules.filter(r=>r.from!==from);
        rules=rules.filter(r=>!(r.from===from && r.kind!=='condition' && r.optionIndex===optionIndex));
    }
    if(!to){render();return}
    if(to===from || graphHasPath(to,from,rules)){render();notifyCycle();return}
    rules.push({id:nextRId++,from,to,answer:answer||'',optionIndex:optionIndex,isFromTop,kind:'normal'});
    const q=questions.find(x=>x.id===from);if(q&&q.conditionLogic)q.conditionLogic=null;
    render();
}
function setRuleTarget(from,answer,top,to,optionIndex=null){setRule(from,answer,!!top,to,optionIndex===''||optionIndex==null?null:+optionIndex)}
function setConditionalLogic(from,type,operator,value,trueTo,falseTo,optionIndex=null){
    from=Number(from); trueTo=trueTo===''||trueTo==null?null:Number(trueTo); falseTo=falseTo===''||falseTo==null?null:Number(falseTo);
    const q=questions.find(x=>x.id===from);if(!q)return;
    const keep=rules.filter(r=>r.from!==from);
    for(const to of [trueTo,falseTo]){if(to===from){showToast('Нельзя направить переход на этот же вопрос');return}if(to&&graphHasPath(to,from,keep)){notifyCycle();return}}
    rules=keep;
    q.conditionLogic={type,operator:operator||'gt',value:Number(value)||0,optionIndex:optionIndex==null?null:Number(optionIndex)};
    if(trueTo)rules.push({id:nextRId++,from,to:trueTo,answer:'',optionIndex:null,isFromTop:true,kind:'condition',conditionBranch:'true',conditionLabel:type==='scale'?`Если ответ ${operatorLabel(operator)} ${Number(value)||0}`:`Если выбран «${q.options?.[Number(optionIndex)]||'вариант'}»`});
    if(falseTo)rules.push({id:nextRId++,from,to:falseTo,answer:'',optionIndex:null,isFromTop:true,kind:'condition',conditionBranch:'false',conditionLabel:'Иначе'});
    render();
}
function operatorLabel(op){return ({gt:'>',gte:'≥',lt:'<',lte:'≤',eq:'='})[op]||'>'}

function buildSectionConnection(sourceQuestionId,targetSectionId){
    const targetQs=questions.filter(q=>q.sectionId===targetSectionId);
    if(!targetQs.length){showToast('В выбранном разделе пока нет вопросов');return false}
    const first=targetQs[0].id;
    if(sourceQuestionId===first || graphHasPath(first,sourceQuestionId,rules)){notifyCycle();return false}
    const edges=[];
    edges.push({from:Number(sourceQuestionId),to:first,answer:'',optionIndex:null,isFromTop:true});
    for(let i=0;i<targetQs.length-1;i++)edges.push({from:targetQs[i].id,to:targetQs[i+1].id,answer:'',optionIndex:null,isFromTop:true});
    let candidate=rules.slice();
    for(const e of edges){
        candidate=candidate.filter(r=>!(r.from===e.from && r.isFromTop===true));
        if(graphHasPath(e.to,e.from,candidate))return notifyCycle(),false;
        candidate.push({...e,id:0});
    }
    rules=rules.filter(r=>!edges.some(e=>r.from===e.from&&r.isFromTop===true));
    edges.forEach(e=>rules.push({...e,id:nextRId++}));
    return true;
}
function connectSectionToSection(sourceSectionId,targetSectionId){
    if(sourceSectionId===targetSectionId){showToast('Нельзя соединить раздел с самим собой');return false}
    const sourceQs=questions.filter(q=>q.sectionId===sourceSectionId), targetQs=questions.filter(q=>q.sectionId===targetSectionId);
    if(!sourceQs.length||!targetQs.length){showToast('Для связи разделов в обоих разделах нужны вопросы');return false}
    // First make sure each section is internally sequential, then connect the last question of source to first of target.
    const edges=[];
    for(let i=0;i<sourceQs.length-1;i++)edges.push({from:sourceQs[i].id,to:sourceQs[i+1].id});
    edges.push({from:sourceQs[sourceQs.length-1].id,to:targetQs[0].id});
    for(let i=0;i<targetQs.length-1;i++)edges.push({from:targetQs[i].id,to:targetQs[i+1].id});
    let candidate=rules.slice();
    for(const e of edges){
        candidate=candidate.filter(r=>!(r.from===e.from&&r.isFromTop));
        if(graphHasPath(e.to,e.from,candidate)){notifyCycle();return false}
        candidate.push({from:e.from,to:e.to,isFromTop:true});
    }
    rules=rules.filter(r=>!edges.some(e=>r.from===e.from&&r.isFromTop));
    edges.forEach(e=>rules.push({id:nextRId++,from:e.from,to:e.to,answer:'',optionIndex:null,isFromTop:true}));
    return true;
}

// Replace the canvas node renderer so sections have their own connection port.
function renderNodes(){
    const stage=document.getElementById('canvasStage');
    if(!stage)return;
    stage.querySelectorAll('.node,.section-canvas-label,.section-canvas-block').forEach(n=>n.remove());
    sections.forEach((s,i)=>{
        const qs=questions.filter(q=>q.sectionId===s.id);
        if(!qs.length)return;
        const minX=Math.min(...qs.map(q=>q.x)), maxX=Math.max(...qs.map(q=>q.x+270));
        const minY=Math.min(...qs.map(q=>q.y)), maxY=Math.max(...qs.map(q=>q.y+145));
        const block=document.createElement('div');
        block.className='section-canvas-block section-block-'+(i%6); block.dataset.sectionId=s.id;
        block.dataset.sectionId=s.id;
        block.style.left=Math.max(10,minX-30)+'px';
        block.style.top=Math.max(56,minY-60)+'px';
        block.style.width=Math.max(350,maxX-minX+70)+'px';
        block.style.height=Math.max(235,maxY-minY+180)+'px';
        block.innerHTML=`<div class="section-connect-port" data-section-id="${s.id}" title="Выход из раздела"></div><div class="section-canvas-label section-block-label-${i%6}"><span>${String(i+1).padStart(2,'0')}</span><div><b>${escapeHtml(s.title)}</b><small>Раздел · ${qs.length} ${plural(qs.length,'вопрос','вопроса','вопросов')}</small></div></div>`;
        stage.appendChild(block);
    });
    questions.forEach(q=>{
        const node=document.createElement('div');node.className='node'+(q.id===selectedQuestionId?' selected':'');node.style.left=q.x+'px';node.style.top=q.y+'px';node.dataset.id=q.id;
        const hasTop=rules.some(r=>r.from===q.id&&r.isFromTop);
        const portsHtml=getPorts(q).map(p=>`<div class="port-row"><span class="port-label">${escapeHtml(truncate(p.label,24))}</span><div class="port-dot${hasTop?' disabled':''}" data-port="out" data-id="${q.id}" data-option-index="${p.index==null?'':p.index}" data-answer="${escapeAttr(p.answer)}"></div></div>`).join('');
        node.innerHTML=`<div class="port-out-top" data-port="out-top" data-id="${q.id}" title="Выход вопроса"></div><div class="port-in" data-port="in" data-id="${q.id}"></div><div class="node-label">Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id}</div><div class="node-sublabel">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="node-ports">${portsHtml}</div>`;
        node.addEventListener('mousedown',startDragNode);stage.appendChild(node);
    });
}

function updateSectionBounds(sectionId){
    const s=sections.find(x=>x.id===Number(sectionId));if(!s)return;
    const qs=questions.filter(q=>q.sectionId===s.id);if(!qs.length)return;
    const block=document.querySelector(`.section-canvas-block[data-section-id="${s.id}"]`);
    if(!block)return;

    const measurements=qs.map(q=>{
        const node=document.querySelector(`.node[data-id="${q.id}"]`);
        const width=node?.offsetWidth||270;
        const height=node?.offsetHeight||145;
        return {q,left:q.x,top:q.y,width,height,right:q.x+width,bottom:q.y+height};
    });
    const minX=Math.min(...measurements.map(m=>m.left));
    const maxX=Math.max(...measurements.map(m=>m.right));
    const minY=Math.min(...measurements.map(m=>m.top));
    const maxY=Math.max(...measurements.map(m=>m.bottom));

    block.style.left=Math.max(10,minX-30)+'px';
    block.style.top=Math.max(56,minY-60)+'px';
    block.style.width=Math.max(350,maxX-minX+70)+'px';
    block.style.height=Math.max(235,maxY-minY+180)+'px';
}

// Dragging a question now expands/contracts its section live.
/* v270 (производительность): updateSectionBounds читает offsetWidth/offsetHeight
   всех карточек раздела, то есть форсирует layout. Раньше он вызывался на каждое
   событие mousemove — на 120 Гц это несколько раскладок в кадр. Теперь один раз
   на кадр: промежуточные значения всё равно не видны до отрисовки. */
const __onDragMoveV22=onDragMove;
let __sectionBoundsRaf=0;
onDragMove=function(e){
    __onDragMoveV22(e);
    if(!dragging||__sectionBoundsRaf)return;
    const raf=typeof requestAnimationFrame==='function'
        ?requestAnimationFrame
        :(fn=>setTimeout(fn,16));
    __sectionBoundsRaf=raf(()=>{
        __sectionBoundsRaf=0;
        if(!dragging)return;
        const q=questions.find(x=>x.id===dragging.id);
        if(q)updateSectionBounds(q.sectionId);
    });
};

// Dashboard preserves each survey's real status; rendering must never mutate persisted data.
function renderDashboard(){
    surveys=loadSurveys();
    /*
     * Демо-режим: записи с UUID в id — локальные копии серверных опросов
     * для автосохранения. В локальном списке они не показываются, иначе
     * один опрос выглядел бы дважды. С самим автосохранением это не связано.
     */
    const visible=surveys.filter(s=>s&&!HD_SERVER_UUID_RE.test(String(s.id||'')));
    const total=visible.length;
    const published=visible.filter(s=>s.status==='active').length;
    const qs=visible.reduce((sum,s)=>sum+(s.questions?.length||0),0);
    const setText=(id,value)=>{const el=document.getElementById(id);if(el)el.textContent=value;};
    setText('statTotal',total);
    /* #statDrafts подписан «Опубликовано»: карточка показывает published,
       как и серверная ветка hdRenderServerDashboard. */
    setText('statDrafts',published);
    setText('statQuestions',qs);
    setText('surveySummary',total?`${total} ${plural(total,'опрос','опроса','опросов')} в рабочем пространстве`:'Пока нет созданных опросов');
    const grid=document.getElementById('surveyGrid'),empty=document.getElementById('emptyDashboard');
    if(!grid||!empty)return;
    const filtered=visible.filter(s=>activeFilter==='all'||((activeFilter==='published'||activeFilter==='active')&&s.status==='active')||(activeFilter==='drafts'&&s.status!=='active'));
    grid.innerHTML='';filtered.forEach(s=>grid.appendChild(surveyCard(s)));
    empty.style.display=filtered.length?'none':'flex';
    updateAdminProfileUI();
}
function surveyCard(s){
    const el=document.createElement('article');el.className='survey-card';
    const qCount=s.questions?.length||0,secCount=s.sections?.length||0;
    const isPublished=s.status==='active';
    const statusLabel=isPublished?'Опубликован':'Черновик';
    const actionLabel=isPublished?'Поставить на паузу':'Опубликовать';
    el.innerHTML=`<div class="survey-card-top"><span class="survey-category">${escapeHtml(s.meta?.category||'Без категории')}</span><span class="status-pill ${isPublished?'used':'draft'}">${statusLabel}</span></div><h3>${escapeHtml(s.meta?.title||'Без названия')}</h3><p>${escapeHtml(s.meta?.description||'Опрос без описания')}</p><div class="survey-meta"><span>${qCount} ${plural(qCount,'вопрос','вопроса','вопросов')}</span><span>${secCount} ${plural(secCount,'раздел','раздела','разделов')}</span><span>${escapeHtml(s.meta?.type||'Без периода')}</span></div><div class="survey-card-bottom"><span class="last-edited">${s.updatedAt||'Только что'}</span><div class="survey-card-actions"><button class="card-action danger-action" onclick="event.stopPropagation();deleteSurvey('${s.id}')" type="button">Удалить</button><button class="card-action" onclick="event.stopPropagation();exportSurveyJSON('${s.id}')" type="button" title="Скачать опрос в формате JSON">Экспорт JSON</button><button class="card-action" onclick="event.stopPropagation();toggleSurveyStatus('${s.id}')" type="button">${actionLabel}</button><button class="card-action primary-small" onclick="event.stopPropagation();editSurvey('${s.id}')" type="button">Открыть</button></div></div>`;
    el.onclick=()=>editSurvey(s.id);return el;
}
/* v193: «Опубликовать» на карточке дашборда. Если баллы не настроены или
   настроены с ошибками, публикацию не запускаем: открываем этот опрос в
   конструкторе сразу на панели «Подсчёт баллов» (подсказка переживает
   переход builder.html через sessionStorage). */
function openScoringFromDashboardV193(survey,state){
    const message=state&&state.message?state.message:'Сначала настройте подсчёт баллов — после этого опубликуем';
    showToast(message);
    if(!state||!Array.isArray(state.issues)||!state.issues.length)return false;
    if(typeof window.editSurvey!=='function')return false;
    try{sessionStorage.setItem('healthdiary_publish_scoring_v193',JSON.stringify({id:String(survey.id),message}));}catch (e) { console.warn('[hd] подавленное исключение', e); }
    window.editSurvey(survey.id);
    return true;
}
function toggleSurveyStatus(id){
    const survey=surveys.find(x=>x.id===id);if(!survey)return;
    const activating=survey.status!=='active';
    if(activating){
        if(!(survey.questions||[]).length){showToast('Добавьте хотя бы один вопрос перед публикацией');return}
        const scoringState=scoringSetupState(survey.meta||{},survey.questions||[]);
        if(scoringState.state==='missing'||scoringState.state==='invalid'){
            openScoringFromDashboardV193(survey,scoringState);
            return;
        }
    }
    const next=surveys.map(item=>item.id===id?{...item,status:activating?'active':'draft',updatedAt:'Только что'}:item);
    if(!commitSurveyCollection(next))return;
    renderDashboard();showToast(activating?'Опрос опубликован':'Опрос переведён в черновик');
}
function publishSurvey(){
    if(!surveyMeta.title){showToast('Сначала создайте опрос');return}
    if(!questions.length){showToast('Добавьте хотя бы один вопрос перед публикацией');return}
    const validation=validateScoringForPublish(surveyMeta,questions);if(!validation.ok){showToast(validation.message);return}
    const id=currentSurveyId||uid();
    surveyMeta.nextQuestionId=Math.max(Number(surveyMeta.nextQuestionId)||1,Number(nextQId)||1,...questions.map(q=>(Number(q.id)||0)+1));
    const survey={id,meta:{...surveyMeta,instruction:surveyMeta.instruction||''},sections:JSON.parse(JSON.stringify(sections)),questions:JSON.parse(JSON.stringify(questions)),rules:JSON.parse(JSON.stringify(rules)),status:'active',updatedAt:'Только что'};
    const idx=surveys.findIndex(s=>s.id===id);const next=surveys.slice();if(idx>=0)next[idx]=survey;else next.unshift(survey);
    if(!commitSurveyCollection(next))return;currentSurveyId=id;showToast('Опрос опубликован');renderDashboard();
}
saveSurvey=publishSurvey;

/* v208: шапка кабинета строится в одном месте — hdCabinetSyncChrome.
   Имя берётся из профиля или серверной сессии (иначе «Профиль не заполнен»),
   роль в системе — «Аналитик», кабинет — «Кабинет аналитика». Демо-аккаунт
   auth.name больше не перетирает имя, а специальность не попадает в шапку. */
function renderAnalyticsHeader(){
    if(typeof hdCabinetSyncChrome==='function')hdCabinetSyncChrome();
}
const __selectRoleV22=selectRole;
selectRole=function(role){
    const auth=getAuth();
    if(!auth||auth.role!==role){beginLogin(role);return}
    sessionStorage.setItem('healthdiary_role',role);
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    if(role==='analytics'){document.getElementById('analyticsScreen')?.classList.add('active');renderAnalyticsClients();renderAnalyticsHeader();if(typeof hdCabinetGo==='function')hdCabinetGo('home');return}
    document.getElementById('dashboardScreen')?.classList.add('active');renderDashboard();
};

// Create-screen typography and instruction metadata.
const __startBuilderV22=startBuilder;
startBuilder=function(){
    const instruction=document.getElementById('startInstruction');
    if(instruction)surveyMeta.instruction=instruction.value.trim();
    return __startBuilderV22();
};
const __editSurveyV22=editSurvey;
editSurvey=function(id){
    __editSurveyV22(id);
    const i=document.getElementById('startInstruction');if(i)i.value=surveyMeta.instruction||'';
};

// Initial fast local background: the previous remote Unsplash request is removed from the critical path.
/* v247 (perf): фон нужен только экранам входа, выбора роли и создания опроса.
   Модуль подключён на всех страницах, поэтому раньше 68 КБ auth-bg.jpg качались
   даже там, где фон не показывается (лендинг, кабинеты, конструктор). Класс
   auth-bg-ready за пределами этого файла не используется — оставлен для совместимости. */
function preloadAuthBackground(){
    if(!document.querySelector('.login-bg, .role-bg, .start-v26-photo, .start-v25-photo'))return;
    const img=new Image();img.src='auth-bg.jpg';
    img.onload=()=>{document.documentElement.classList.add('auth-bg-ready')};
}
preloadAuthBackground();

// Normalize only missing metadata. Never change draft/published status during page load.
document.addEventListener('DOMContentLoaded',()=>{
    surveys=loadSurveys();
    surveys.forEach(s=>{if(s.meta.instruction==null)s.meta.instruction='';if(!s.status)s.status='draft';});
    setTimeout(renderAnalyticsHeader,0);
});

// Section-aware connection rendering and source/target handling.
function getSectionPort(sectionId,wr){
    const el=document.querySelector(`.section-connect-port[data-section-id="${sectionId}"]`);
    if(!el)return null;
    const r=el.getBoundingClientRect();
    return {x:(r.left+r.width/2-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
}
function getSectionInputPort(sectionId,wr){
    const el=document.querySelector(`.section-input-port[data-section-id="${sectionId}"]`);
    if(!el)return null;
    const r=el.getBoundingClientRect();
    return {x:(r.left+r.width/2-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
}
const __renderSvgV22=renderSvg;
renderSvg=function(){
    const svg=document.getElementById('svgLayer'),stage=document.getElementById('canvasStage');if(!svg||!stage)return;
    const wr=stage.getBoundingClientRect();
    let content='<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#6F947F"/></marker></defs>';
    rules.forEach(r=>{
        const from=questions.find(q=>q.id===r.from),to=questions.find(q=>q.id===r.to);if(!from||!to)return;
        const a=r.sectionSourceId?getSectionPort(r.sectionSourceId,wr):(r.isFromTop?getTopPort(from,wr):getOutPort(from,r.answer,wr,r.optionIndex));
        const b=r.sectionTargetId?getSectionInputPort(r.sectionTargetId,wr):getInPort(to,wr);
        if(!a||!b)return;
        const path=buildPath(a,b); content+=`<path d="${path}" fill="none" stroke="transparent" stroke-width="32" stroke-linecap="round" class="rule-hit" onclick="deleteRule(${r.id})"/><path d="${path}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-linecap="round" marker-end="url(#arrow)" class="rule-path" pointer-events="none"/>`; if(r.kind==='condition'){const mx=(a.x+b.x)/2,my=(a.y+b.y)/2-7;content+=`<g pointer-events="none"><rect x="${mx-52}" y="${my-10}" width="104" height="18" rx="8" fill="#fffdf8" stroke="#d8e2da"/><text x="${mx}" y="${my+3}" text-anchor="middle" font-size="9" font-family="Arial,sans-serif" font-weight="700" fill="#526e5c">${escapeHtml(r.conditionLabel||'Условие')}</text></g>`;}
    });
    if(tempConnection){
        const from=tempConnection.fromId?questions.find(q=>q.id===tempConnection.fromId):null;
        const a=tempConnection.isSectionSource?getSectionPort(tempConnection.fromSectionId,wr):(from?(tempConnection.isFromTop?getTopPort(from,wr):getOutPort(from,tempConnection.answer,wr,tempConnection.optionIndex)):null);
        if(a)content+=`<path d="M ${a.x} ${a.y} L ${tempConnection.x} ${tempConnection.y}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-dasharray="8 6"/>`;
    }
    svg.innerHTML=content;
};

connectFromTemp=function(toQuestionId=null,toSectionId=null){
    const sourceSectionId=tempConnection.fromSectionId||questions.find(q=>q.id===tempConnection.fromId)?.sectionId||null;
    const sourceQuestionId=tempConnection.fromId || (sourceSectionId?lastQuestionIdInSection(sourceSectionId):null);
    if(!sourceQuestionId)return;
    if(toSectionId){
        const targetQs=questions.filter(q=>q.sectionId===toSectionId);
        if(!targetQs.length){showToast('В выбранном разделе пока нет вопросов');return}
        if(sourceSectionId===toSectionId){showToast('Нельзя соединить раздел с самим собой');return}
        const targetFirst=targetQs[0].id;
        const sourceIsSection=!!tempConnection.isSectionSource;
        // Build all new edges first, so a failed cycle check never leaves a half-created route.
        const edges=[];
        if(sourceIsSection){
            const sourceQs=questions.filter(q=>q.sectionId===sourceSectionId);
            for(let i=0;i<sourceQs.length-1;i++)edges.push({from:sourceQs[i].id,to:sourceQs[i+1].id,sectionSourceId:null});
            edges.push({from:sourceQs[sourceQs.length-1].id,to:targetFirst,sectionSourceId:sourceSectionId,sectionTargetId:toSectionId});
        }else{
            edges.push({from:sourceQuestionId,to:targetFirst,sectionTargetId:toSectionId});
        }
        for(let i=0;i<targetQs.length-1;i++)edges.push({from:targetQs[i].id,to:targetQs[i+1].id});
        let candidate=rules.slice();
        for(const e of edges){
            candidate=candidate.filter(r=>!(r.from===e.from&&r.isFromTop));
            if(graphHasPath(e.to,e.from,candidate)){notifyCycle();return}
            candidate.push({from:e.from,to:e.to,isFromTop:true});
        }
        rules=rules.filter(r=>!edges.some(e=>r.from===e.from&&r.isFromTop));
        edges.forEach(e=>rules.push({id:nextRId++,from:e.from,to:e.to,answer:'',optionIndex:null,isFromTop:true,sectionSourceId:e.sectionSourceId||null,sectionTargetId:e.sectionTargetId||null}));
        return;
    }
    if(toQuestionId && toQuestionId!==sourceQuestionId){
        if(tempConnection.isSectionSource){
            const ok=addRuleSafe(sourceQuestionId,'',true,toQuestionId,null);
            if(ok){const r=rules.find(x=>x.from===sourceQuestionId&&x.to===toQuestionId&&x.isFromTop);if(r)r.sectionSourceId=sourceSectionId||null}
        }else{
            setRule(sourceQuestionId,tempConnection.answer,tempConnection.isFromTop,toQuestionId,tempConnection.optionIndex);
        }
    }
};

// Remove stale section metadata when a rule is manually edited.
const __setRuleV22=setRule;
setRule=function(from,answer,isFromTop,to,optionIndex=null){
    __setRuleV22(from,answer,isFromTop,to,optionIndex);
    const latest=rules.find(r=>r.from===Number(from)&&r.to===Number(to)&&r.isFromTop===!!isFromTop&&((isFromTop)||r.optionIndex===optionIndex||r.answer===answer));
    if(latest){latest.sectionSourceId=null;latest.sectionTargetId=null;}
};

// Make the analytics workspace self-contained and easier to scan.
function upgradeAnalyticsView(){
    renderAnalyticsHeader();
    const screen=document.getElementById('analyticsScreen');
    if(screen)screen.classList.add('analytics-upgraded');
}
const __renderAnalyticsClientsV22=renderAnalyticsClients;
renderAnalyticsClients=function(){__renderAnalyticsClientsV22();upgradeAnalyticsView()};

// Make creation screen metadata explicit and keep the instruction when editing.
const __enterBuilderV22=enterBuilder;
enterBuilder=function(){
    __enterBuilderV22();
    const i=document.getElementById('startInstruction');if(i&&surveyMeta)i.value=surveyMeta.instruction||'';
};

/* ================= v146 — дашборд из базы ================= */
/*
 * При серверной сессии «Мои опросы» приходят из GET /api/constructor/surveys.
 * Локальные опросы из localStorage показываются только без серверной сессии
 * (демонстрационный режим). Статус сервера published в интерфейсе — «Опубликован»,
 * draft — «Черновик» (в конструкторе тот же статус называется active).
 */
(function(){
    const __hdLocalRenderDashboard=renderDashboard;

    /* Статус серверного опроса: действующая версия + готовящийся черновик. */
    function hdServerCardStatus(item){
        const hasDraft=!!item.hasDraft;
        const publishedVersion=item.publishedVersionNumber==null?null:Number(item.publishedVersionNumber);
        const draftVersion=Number(item.versionNumber)||1;
        if(hasDraft&&publishedVersion)return {label:'Опубликован · готовится v'+draftVersion,cls:'used',note:'Пациенты проходят версию '+publishedVersion+', версия '+draftVersion+' ждёт публикации'};
        if(hasDraft)return {label:'Черновик',cls:'draft',note:'Черновик сохранён в базе HealthDiary'};
        return {label:'Опубликован',cls:'used',note:'Опубликован в базе HealthDiary'};
    }

    function hdServerDashboardCard(item){
        const el=document.createElement('article');
        el.className='survey-card';
        const hasDraft=!!item.hasDraft;
        const canEdit=hasDraft||item.publishedVersionNumber==null;
        const qCount=Number(item.questions)||0, secCount=Number(item.sections)||0;
        const version=Number(item.versionNumber)||1;
        const status=hdServerCardStatus(item);
        const stamp=hdSurveyDateLabel(item.updatedAt);
        const idLabel=hdPublicIdText(item.publicId);
        const accessLabel=item.accessLevel?hdAccessLevelLabel(item.accessLevel):'';
        const titleChip=(idLabel?idLabel+' · ':'')+'Версия '+version;
        const note=accessLabel?accessLabel+' · '+status.note:status.note;
        el.innerHTML=`<div class="survey-card-top"><span class="survey-category">${escapeHtml(titleChip)}</span><span class="status-pill ${status.cls}">${escapeHtml(status.label)}</span></div><h3>${escapeHtml(item.title||'Без названия')}</h3><p>${escapeHtml(note)}</p><div class="survey-meta"><span>${qCount} ${plural(qCount,'вопрос','вопроса','вопросов')}</span><span>${secCount} ${plural(secCount,'раздел','раздела','разделов')}</span><span>${escapeHtml(stamp)}</span></div><div class="survey-card-bottom"><span class="last-edited">${hasDraft?'Черновик в базе':'В базе'}</span><div class="survey-card-actions"></div></div>`;
        const actions=el.querySelector('.survey-card-actions');
        const addButton=(label,className,handler,title,disabled)=>{
            const btn=document.createElement('button');
            btn.type='button';btn.className='card-action'+(className?' '+className:'');btn.textContent=label;
            if(title)btn.title=title;
            if(disabled){btn.disabled=true;return actions.appendChild(btn)}
            btn.addEventListener('click',event=>{event.stopPropagation();handler()});
            return actions.appendChild(btn);
        };
        addButton(canEdit?'Открыть':'Изменить','primary-small',()=>hdEditServerSurvey(item.id,hasDraft),
            hasDraft?'Открыть черновик в конструкторе':'Создать черновик следующей версии и открыть');
        addButton('Опубликовать','',()=>hdPublishServerSurvey(item.id,item.accessLevel),
            hasDraft?'Опубликовать черновик':'Нет черновика для публикации',!hasDraft);
        /* v234: история версий и откат — то, что раньше делалось только вилкой. */
        addButton('Версии','',()=>hdOpenSurveyVersions(item.id,item.title),
            'История версий: посмотреть прежние и вернуть одну в черновик');
        addButton('Код доступа','',()=>hdOpenAccessCodes(item.id,item.title,item.accessLevel),
            item.publishedVersionNumber==null?'Сначала опубликуйте опрос':(hdNormalizeAccessLevel(item.accessLevel)==='closed'?'Код доступа (только для закрытого опроса)':'Код доступа недоступен для публичного опроса'),
            item.publishedVersionNumber==null||hdNormalizeAccessLevel(item.accessLevel)!=='closed');
        addButton('Создать копию','',()=>hdCopyServerSurvey(item.id,item.title),'Создать отдельный опрос-копию');
        addButton('Скачать JSON','',()=>hdExportServerSurvey(item.id),'Скачать опрос в формате JSON');
        /* v263: черновик (ещё не опубликованный опрос) удаляется без вопроса о
           причине — статус берём из данных карточки (status/hasDraft/
           publishedVersionNumber из GET /api/constructor/surveys). */
        const deleteIsDraft=typeof hdServerSurveyIsDraft==='function'&&hdServerSurveyIsDraft(item);
        addButton('Удалить','danger-action',()=>hdArchiveServerSurvey(item.id,item.title,{draft:deleteIsDraft}),
            deleteIsDraft?'Удалить черновик из базы':'Переместить опрос в архив');
        /* v222: клик по карточке опубликованного опроса открывает аналитику
           использования (has publishedVersionNumber). Кнопка «Открыть» выше
           по-прежнему ведёт в конструктор; черновик без публикации по клику
           открывается в редакторе, как раньше. */
        const hasPublished=item.publishedVersionNumber!=null;
        el.onclick=()=>hasPublished
            ?hdOpenSurveyUsageAnalytics(item.id,item.title)
            :hdEditServerSurvey(item.id,hasDraft);
        if(hasPublished)el.title='Открыть аналитику использования';
        return el;
    }

    /* v231: пока данные идут, в сетке стоит скелет карточек той же высоты, что у
       настоящих, а уже показанный список при повторной загрузке не сбрасывается.
       Раньше сюда подставлялась одна строка «Загружаем опросы…»: высота зоны списка
       падала на 300–400 px, и всё, что ниже (панель базы знаний), сдвигалось под
       позицией прокрутки — это и читалось как «элементы прыгают» при прокрутке вниз. */
    function hdServerSkeletonCard(){
        const el=document.createElement('article');
        el.className='survey-card survey-card-skeleton';
        el.setAttribute('aria-hidden','true');
        const bar=cls=>'<i class="sk-bar '+cls+'"></i>';
        el.innerHTML='<div class="survey-card-top">'+bar('sk-cat')+bar('sk-pill')+'</div>'
            +bar('sk-title')+bar('sk-title sk-title-short')
            +bar('sk-line')+bar('sk-line sk-line-short')
            +'<div class="sk-meta">'+bar('sk-chip')+bar('sk-chip')+bar('sk-chip')+'</div>'
            +'<div class="survey-card-bottom">'+bar('sk-stamp')
            +'<div class="survey-card-actions">'+bar('sk-button')+bar('sk-button')+bar('sk-button')
            +bar('sk-button')+bar('sk-button')+bar('sk-button')+'</div></div>';
        return el;
    }

    async function hdRenderServerDashboard(){
        const setText=(id,value)=>{const el=document.getElementById(id);if(el)el.textContent=value;};
        const grid=document.getElementById('surveyGrid'), empty=document.getElementById('emptyDashboard');
        const summary=document.getElementById('surveySummary');
        const NOTE_STYLE='grid-column:1/-1;padding:18px 6px;color:#5f6f64;font-size:14px;line-height:1.5;';
        const hasCards=!!(grid&&grid.querySelector('.survey-card:not(.survey-card-skeleton)'));
        if(grid&&!hasCards){
            grid.innerHTML='';
            const status=document.createElement('span');
            status.className='hd-cab-sr';
            status.setAttribute('role','status');
            status.textContent='Загружаем опросы из базы…';
            grid.appendChild(status);
            for(let i=0;i<3;i++)grid.appendChild(hdServerSkeletonCard());
        }
        if(empty)empty.style.display='none';
        const result=await hdServerLoadSurveys();
        if(!result.ok){
            setText('statTotal',0);setText('statDrafts',0);setText('statQuestions',0);
            if(grid)grid.innerHTML=result.offline?'<div class="survey-server-note" style="'+NOTE_STYLE+'">Сервер недоступен. Демонстрационные опросы скрыты, пока сессия сервера активна.</div>':'<div class="survey-server-note" style="'+NOTE_STYLE+'">'+escapeHtml(result.message||'Не удалось загрузить опросы')+'</div>';
            if(summary)summary.textContent=result.offline?'Сервер недоступен':'Не удалось загрузить опросы';
            hdServerIdentity();
            return;
        }
        const items=result.items;
        const total=items.length;
        const published=items.filter(item=>item.publishedVersionNumber!=null).length;
        const questions=items.reduce((sum,item)=>sum+(Number(item.questions)||0),0);
        setText('statTotal',total);
        setText('statDrafts',published);
        setText('statQuestions',questions);
        if(summary)summary.textContent=total?`${total} ${plural(total,'опрос','опроса','опросов')} в базе`:'Пока нет сохранённых опросов';
        const filtered=items.filter(item=>{
            if(activeFilter==='all')return true;
            if(activeFilter==='published'||activeFilter==='active')return item.publishedVersionNumber!=null;
            return !!item.hasDraft;
        });
        if(grid){grid.innerHTML='';filtered.forEach(item=>grid.appendChild(hdServerDashboardCard(item)));}
        if(empty)empty.style.display=filtered.length?'none':'flex';
        hdServerIdentity();
    }

    renderDashboard=function(){
        if(typeof hdServerSession!=='function'||!hdServerSession())return __hdLocalRenderDashboard.apply(this,arguments);
        return hdRenderServerDashboard();
    };
})();

/* ================= v222 — аналитика использования опроса =================
 * Экран «Аналитика использования» кабинета архитектора.
 *
 * Что это. Создатель опроса видит, сколько врачей и пациентов его реально
 * проходят и как отвечают. Данные — GET /api/constructor/surveys/{id}/analytics
 * (новый аддитивный эндпоинт backend-platform; существующие ответы не
 * меняются).
 *
 * Где живёт. Отдельный экран каркаса hd-cab-* (#hdSurveyUsageScreen) внутри
 * dashboard.html. Открывается кликом по карточке ОПУБЛИКОВАННОГО серверного
 * опроса (has publishedVersionNumber); кнопка «Открыть» на карточке по-прежнему
 * ведёт в конструктор, а черновик по клику открывается в редакторе, как раньше.
 *
 * Почему не библиотека графиков. Проект без сборщика и без внешних
 * зависимостей: график — обычный SVG, собранный строкой. Он масштабируется
 * через viewBox, поэтому на 390 px не появляется горизонтальный скролл.
 *
 * Состояния экрана: загрузка, ошибка с «Повторить», нет серверной сессии
 * («Нужна серверная сессия» + «Войти», как в базе знаний), 403 «Нет доступа»,
 * 404 «Опрос не найден».
 */
const HD_USAGE_API='/api/constructor/surveys/';
const HD_USAGE_TYPE_LABELS={
    choice:'Один вариант',
    single_choice:'Один вариант',
    multiple_choice:'Несколько вариантов',
    yes_no:'Да/Нет',
    likert:'Шкала Лайкерта',
    scale:'Шкала',
    number:'Число',
    text:'Текст',
    date:'Дата',
    matrix:'Матрица',
    ranking:'Ранжирование'
};
const HD_USAGE_RESPONDENT_LABELS={patient:'Пациенты',clinician:'Врачи',mixed:'Пациенты и врачи'};
/* Четыре KPI: подписи и подсказки. Иконки — те же простые фигуры, что в каркасе
   кабинета: без внешних шрифтов и картинок.
   v288: «Средняя заполненность» (answered/total) убрана — это та же метрика
   процента заполненности, что снята с экранов кабинета аналитика. */
const HD_USAGE_KPI=[
    {key:'patients',label:'Пациенты',note:'уникальных с прохождениями',
        icon:'<circle cx="12" cy="8.6" r="3.4"></circle><path d="M5.6 19.4c.8-3.4 3-5.2 6.4-5.2s5.6 1.8 6.4 5.2"></path>'},
    {key:'instances',label:'Прохождения',note:'всего заполнений',
        icon:'<rect height="17" rx="2.4" width="13" x="4" y="3.5"></rect><path d="M8 8.2h5M8 12h5M8 15.8h3"></path>'},
    {key:'completed',label:'Завершено',note:'от всех прохождений',
        icon:'<circle cx="12" cy="12" r="8.4"></circle><path d="m8.4 12.2 2.4 2.4 4.8-4.9"></path>'},
    {key:'lastActivityAt',label:'Последняя активность',note:'последний старт или ответ',
        icon:'<circle cx="12" cy="12" r="8.4"></circle><path d="M12 7.6V12l3 1.8"></path>'}
];
let __hdUsageState={id:null,title:'',requestId:0,data:null};

/* ── Мелкие форматтеры ──────────────────────────────────────────── */

function hdUsageInt(value){
    const number=Number(value);
    return isFinite(number)?number.toLocaleString('ru-RU'):'0';
}
/* Проценты приходят уже в 0..100 с одним знаком; доля 0..1 — умножаем. */
function hdUsagePercent(value){
    const number=Number(value);
    if(!isFinite(number)||number<=0)return '0%';
    const rounded=Math.round(number*10)/10;
    return (rounded%1===0?String(rounded):rounded.toFixed(1).replace('.',','))+'%';
}
function hdUsageShare(value){
    const number=Number(value);
    return hdUsagePercent(isFinite(number)?number*100:0);
}
function hdUsageDecimal(value){
    const number=Number(value);
    if(!isFinite(number))return '0';
    const rounded=Math.round(number*10)/10;
    return String(rounded).replace('.',',');
}
/* YYYY-MM-DD → DD.MM: подписи оси графика короткие, без года. */
function hdUsageDay(iso){
    const parts=String(iso||'').split('-');
    return parts.length===3?parts[2]+'.'+parts[1]:String(iso||'');
}
function hdUsageLastActivity(iso){
    if(!iso)return 'Не было';
    return typeof hdSurveyDateLabel==='function'?hdSurveyDateLabel(iso):String(iso);
}
function hdUsageEsc(value){
    return typeof escapeHtml==='function'?escapeHtml(value==null?'':String(value)):String(value==null?'':value);
}
function hdUsageBodyEl(){return document.getElementById('hdUsageBody')}

/* ── Вход в экран ───────────────────────────────────────────────── */

/**
 * Открыть аналитику использования опроса.
 * @param {string} templateId UUID серверного опроса
 * @param {string} [title]    название для шапки, пока данные грузятся
 */
function hdOpenSurveyUsageAnalytics(templateId,title){
    const id=String(templateId||'');
    if(!id)return;
    __hdUsageState={id:id,title:String(title||''),requestId:(__hdUsageState.requestId||0)+1,data:null};
    if(typeof hdCreatorGo==='function')hdCreatorGo('usage');
    else{const screen=document.getElementById('hdSurveyUsageScreen');if(screen)screen.hidden=false;}
    /* Аналитика — подэкран «Моих опросов»: оставляем пункт меню подсвеченным,
       хотя отдельного пункта для неё нет. */
    const nav=document.querySelector('[data-hd-creator-nav="surveys"]');
    if(nav){nav.classList.add('active');nav.setAttribute('aria-current','page');}
    hdUsageHeader(__hdUsageState.title||'Аналитика использования','Загружаем данные опроса…','');
    if(typeof hdServerSession!=='function'||!hdServerSession()){
        hdUsageRenderGate();
        return;
    }
    hdUsageLoad(id);
}

/** Повторить загрузку после ошибки. */
function hdUsageRetry(){
    if(!__hdUsageState.id)return;
    if(typeof hdServerSession!=='function'||!hdServerSession()){
        hdUsageRenderGate();
        return;
    }
    hdUsageLoad(__hdUsageState.id);
}

function hdUsageHeader(title,subtitle,metaHtml){
    const titleEl=document.getElementById('hdUsageTitle');
    const subEl=document.getElementById('hdUsageSubtitle');
    const metaEl=document.getElementById('hdUsageMeta');
    if(titleEl)titleEl.textContent=title||'Аналитика использования';
    if(subEl)subEl.textContent=subtitle||'';
    if(metaEl){
        metaEl.innerHTML=metaHtml||'';
        metaEl.hidden=!metaHtml;
    }
}

async function hdUsageLoad(id){
    const body=hdUsageBodyEl();
    if(body)body.innerHTML='<p class="hd-cab-loading">Загружаем аналитику…</p>';
    const requestId=__hdUsageState.requestId;
    const result=await hdApiRequest('GET',HD_USAGE_API+encodeURIComponent(id)+'/analytics');
    /* Устаревший ответ (открыли другой опрос или нажали «Повторить»):
       не перерисовываем экран поверх актуального. */
    if(requestId!==__hdUsageState.requestId)return;
    if(result.status===401){
        /* hdApiRequest уже очистил сессию и уводит на вход; показываем гейт. */
        hdUsageRenderGate();
        return;
    }
    if(!result.ok){
        if(body)body.innerHTML=hdUsageErrorCard(result);
        return;
    }
    __hdUsageState.data=result.payload||{};
    hdUsageRender(__hdUsageState.data);
}

/* ── Состояния ──────────────────────────────────────────────────── */

function hdUsageRenderGate(){
    const body=hdUsageBodyEl();
    if(!body)return;
    body.innerHTML='<div class="hd-usage-state">'
        +(typeof hdCabinetLoginGate==='function'
            ?hdCabinetLoginGate('Нужна серверная сессия','Аналитика использования загружается из базы HealthDiary после входа в кабинет.')
            :'<div class="hd-cab-empty"><b>Нужна серверная сессия</b><span>Войдите, чтобы увидеть аналитику использования.</span><a class="hd-cab-primary" href="login.html?role=analytics">Войти</a></div>')
        +'<div class="hd-usage-actions"><button class="hd-cab-secondary" onclick="hdCreatorGo(\'surveys\')" type="button">← Назад к опросам</button></div>'
        +'</div>';
    hdUsageHeader(__hdUsageState.title||'Аналитика использования','Аналитика доступна после входа в кабинет.','');
}

function hdUsageErrorCard(result){
    const status=Number(result&&result.status)||0;
    if(status===403){
        return hdUsageStateCard('Нет доступа',
            'Аналитику видит только создатель опроса. Если опрос передали вам, попросите доступ у автора.',
            '');
    }
    if(status===404){
        return hdUsageStateCard('Опрос не найден',
            'Опрос удалён или ссылка устарела. Обновите список опросов.',
            '');
    }
    if(result&&result.offline){
        return hdUsageStateCard('Сервер недоступен',
            'Проверьте подключение к серверу и повторите попытку.',
            '<button class="hd-cab-primary" onclick="hdUsageRetry()" type="button">Повторить</button>');
    }
    return hdUsageStateCard('Не удалось загрузить аналитику',
        (result&&result.message)||'Сервер вернул ошибку.',
        '<button class="hd-cab-primary" onclick="hdUsageRetry()" type="button">Повторить</button>');
}

function hdUsageStateCard(title,hint,retryHtml){
    return '<div class="hd-usage-state"><div class="hd-cab-empty"><b>'+hdUsageEsc(title)+'</b><span>'+hdUsageEsc(hint)+'</span></div>'
        +'<div class="hd-usage-actions">'+(retryHtml||'')
        +'<button class="hd-cab-secondary" onclick="hdCreatorGo(\'surveys\')" type="button">← Назад к опросам</button></div></div>';
}

/* ── Отрисовка отчёта ───────────────────────────────────────────── */

function hdUsageRender(data){
    const body=hdUsageBodyEl();
    if(!body)return;
    const survey=(data&&data.survey)||{};
    const totals=(data&&data.totals)||{};
    hdUsageHeader(
        survey.title||__hdUsageState.title||'Аналитика использования',
        'Прохождения, пациенты и ответы по последней опубликованной версии.',
        hdUsageMetaChips(survey)
    );
    body.innerHTML=hdUsageKpis(totals)
        +hdUsageTimelinePanel(data&&data.timeline)
        +hdUsageRespondentsPanel(data&&data.byRespondent)
        +hdUsageQuestionsPanel(data&&data.questions,survey);
}

function hdUsageMetaChips(survey){
    const chips=[];
    const status=String(survey&&survey.status||'');
    const statusLabel=status==='archived'?'В архиве':(status==='draft'?'Черновик':'Опубликован');
    chips.push('<span class="hd-usage-chip hd-usage-chip-'+hdUsageEsc(status||'draft')+'">'+hdUsageEsc(statusLabel)+'</span>');
    const idLabel=typeof hdPublicIdText==='function'?hdPublicIdText(survey&&survey.publicId):'';
    if(idLabel)chips.push('<span class="hd-usage-chip">'+hdUsageEsc(idLabel)+'</span>');
    if(survey&&survey.accessLevel&&typeof hdAccessLevelLabel==='function'){
        chips.push('<span class="hd-usage-chip">'+hdUsageEsc(hdAccessLevelLabel(survey.accessLevel))+'</span>');
    }
    if(survey&&survey.publishedVersionNumber!=null){
        chips.push('<span class="hd-usage-chip">Версия '+hdUsageEsc(survey.publishedVersionNumber)+'</span>');
    }
    const respondent=HD_USAGE_RESPONDENT_LABELS[String(survey&&survey.respondent||'')];
    if(respondent)chips.push('<span class="hd-usage-chip">Кто отвечает: '+hdUsageEsc(respondent.toLowerCase())+'</span>');
    return chips.join('');
}

function hdUsageKpis(totals){
    const data=totals||{};
    const cards=HD_USAGE_KPI.map(kpi=>{
        let value;
        let note=kpi.note;
        if(kpi.key==='completed'){value=hdUsageInt(data.completed);note=hdUsageShare(data.completionRate)+' '+kpi.note;}
        else if(kpi.key==='lastActivityAt')value=hdUsageLastActivity(data.lastActivityAt);
        else value=hdUsageInt(data[kpi.key]);
        const compact=kpi.key==='lastActivityAt'?' hd-usage-stat-compact':'';
        return '<article class="hd-cab-stat'+compact+'">'
            +'<span aria-hidden="true" class="hd-cab-stat-icon">'
            +'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" stroke-width="1.7">'+kpi.icon+'</svg>'
            +'</span><div><small>'+hdUsageEsc(kpi.label)+'</small><strong>'+hdUsageEsc(value)+'</strong>'
            +'<em>'+hdUsageEsc(note)+'</em></div></article>';
    }).join('');
    return '<section aria-label="Сводка использования" class="hd-cab-stats hd-usage-kpis">'+cards+'</section>';
}

function hdUsageTimelinePanel(timeline){
    const days=Array.isArray(timeline)?timeline:[];
    const started=days.reduce((sum,day)=>sum+(Number(day&&day.started)||0),0);
    const completed=days.reduce((sum,day)=>sum+(Number(day&&day.completed)||0),0);
    const hint=days.length
        ?'Последние 30 дней: начато '+hdUsageInt(started)+', завершено '+hdUsageInt(completed)+'.'
        :'Данных за последние 30 дней пока нет.';
    return '<section aria-labelledby="hdUsageTimelineTitle" class="hd-cab-panel hd-usage-panel">'
        +'<div class="hd-cab-panel-head"><div><span class="hd-cab-panel-kicker">ДИНАМИКА</span>'
        +'<h2 id="hdUsageTimelineTitle">Прохождения по дням</h2>'
        +'<p class="hd-cab-panel-hint">'+hdUsageEsc(hint)+'</p></div></div>'
        +(days.length
            ?'<div class="hd-usage-legend">'
                +'<span class="hd-usage-legend-item"><i aria-hidden="true" class="hd-usage-swatch hd-usage-swatch-started"></i>Начато</span>'
                +'<span class="hd-usage-legend-item"><i aria-hidden="true" class="hd-usage-swatch hd-usage-swatch-completed"></i>Завершено</span>'
             +'</div><div class="hd-usage-chart">'+hdUsageChart(days)+'</div>'
            :'<p class="hd-cab-empty">Пока нет прохождений за последние 30 дней.</p>')
        +'</section>';
}

/**
 * График 30 дней: два столбика на день (начато/завершено).
 *
 * viewBox без фиксированной ширины в px — SVG растягивается по контейнеру,
 * поэтому на 390 px график не создаёт горизонтального скролла. У каждого
 * столбика есть <title>, браузер показывает его как подсказку при наведении.
 */
function hdUsageChart(days){
    const W=320;
    const H=150;
    const LEFT=26;
    const RIGHT=6;
    const TOP=10;
    const BOTTOM=22;
    const plotW=W-LEFT-RIGHT;
    const plotH=H-TOP-BOTTOM;
    let max=1;
    days.forEach(day=>{
        max=Math.max(max,Number(day&&day.started)||0,Number(day&&day.completed)||0);
    });
    const step=plotW/days.length;
    const barW=Math.max(2,Math.min(4,step*0.30));
    const y=value=>TOP+plotH-(plotH*(Number(value)||0)/max);
    const base=TOP+plotH;

    let svg='';
    [0,0.5,1].forEach(share=>{
        const value=Math.round(max*share);
        const cy=y(value);
        svg+='<line class="hd-usage-grid" x1="'+LEFT+'" x2="'+(W-RIGHT)+'" y1="'+cy.toFixed(1)+'" y2="'+cy.toFixed(1)+'"></line>';
        svg+='<text class="hd-usage-axis" text-anchor="end" x="'+(LEFT-4)+'" y="'+(cy+3).toFixed(1)+'">'+value+'</text>';
    });

    let bars='';
    let labels='';
    days.forEach((day,index)=>{
        const x=LEFT+index*step;
        const started=Number(day&&day.started)||0;
        const completed=Number(day&&day.completed)||0;
        const label=hdUsageDay(day&&day.date);
        bars+='<g class="hd-usage-bar"><title>'+hdUsageEsc(label+': начато '+started+', завершено '+completed)+'</title>'
            +'<rect class="hd-usage-bar-started" height="'+Math.max(0,base-y(started)).toFixed(1)+'" rx="1.2" width="'+barW.toFixed(1)
            +'" x="'+(x+step/2-barW-0.8).toFixed(1)+'" y="'+y(started).toFixed(1)+'"></rect>'
            +'<rect class="hd-usage-bar-completed" height="'+Math.max(0,base-y(completed)).toFixed(1)+'" rx="1.2" width="'+barW.toFixed(1)
            +'" x="'+(x+step/2+0.8).toFixed(1)+'" y="'+y(completed).toFixed(1)+'"></rect>'
            +'</g>';
        if(index===0||index===days.length-1||index%6===0){
            labels+='<text class="hd-usage-axis" text-anchor="middle" x="'+(x+step/2).toFixed(1)+'" y="'+(H-6)+'">'+hdUsageEsc(label)+'</text>';
        }
    });

    return '<svg aria-label="График прохождений за последние 30 дней" role="img" viewBox="0 0 '+W+' '+H+'">'
        +svg
        +'<line class="hd-usage-axis-line" x1="'+LEFT+'" x2="'+(W-RIGHT)+'" y1="'+base+'" y2="'+base+'"></line>'
        +bars+labels+'</svg>';
}

function hdUsageRespondentsPanel(rows){
    const list=Array.isArray(rows)?rows:[];
    if(!list.length)return '';
    const items=list.map(row=>{
        const label=HD_USAGE_RESPONDENT_LABELS[String(row&&row.respondent||'')]||String(row&&row.respondent||'—');
        return '<li><b>'+hdUsageEsc(label)+'</b>'
            +'<span>'+hdUsageInt(row&&row.instances)+' прохождений · '+hdUsageInt(row&&row.completed)+' завершено</span></li>';
    }).join('');
    return '<section aria-labelledby="hdUsageRespondentsTitle" class="hd-cab-panel hd-usage-panel">'
        +'<div class="hd-cab-panel-head"><div><span class="hd-cab-panel-kicker">АУДИТОРИЯ</span>'
        +'<h2 id="hdUsageRespondentsTitle">Кто проходит</h2>'
        +'<p class="hd-cab-panel-hint">Респондент берётся из версии опроса, по которой заполняли.</p></div></div>'
        +'<ul class="hd-usage-respondents">'+items+'</ul></section>';
}

function hdUsageQuestionsPanel(questions,survey){
    const list=Array.isArray(questions)?questions:[];
    let intro='';
    if(!list.length){
        intro=survey&&survey.status==='draft'
            ?'У черновика нет опубликованной версии: вопросы появятся здесь после публикации.'
            :'В опубликованной версии пока нет вопросов.';
    }
    const content=list.length
        ?list.map((question,index)=>hdUsageQuestion(question,index)).join('')
        :'<p class="hd-cab-empty">'+hdUsageEsc(intro)+'</p>';
    return '<section aria-labelledby="hdUsageQuestionsTitle" class="hd-cab-panel hd-usage-panel">'
        +'<div class="hd-cab-panel-head"><div><span class="hd-cab-panel-kicker">ОТВЕТЫ</span>'
        +'<h2 id="hdUsageQuestionsTitle">Как отвечают</h2>'
        +'<p class="hd-cab-panel-hint">По вопросам последней опубликованной версии. Проценты — от числа ответивших на вопрос.</p></div></div>'
        +'<div class="hd-usage-questions">'+content+'</div></section>';
}

function hdUsageQuestion(question,index){
    const data=question||{};
    const type=String(data.type||'').toLowerCase();
    const answered=Number(data.answered)||0;
    const typeLabel=HD_USAGE_TYPE_LABELS[type]||String(data.type||'Вопрос');
    let body='';

    if(answered<=0){
        body='<p class="hd-usage-empty">Пока нет ответов</p>';
    }else if(Array.isArray(data.distribution)&&data.distribution.length){
        body='<div class="hd-usage-bars">'
            +data.distribution.map(hdUsageBar).join('')
            +'</div>'
            +((type==='multiple'||type==='multiple_choice')
                ?'<p class="hd-usage-note">Можно выбрать несколько вариантов — проценты считаются от ответивших, сумма может быть больше 100 %.</p>'
                :'');
    }else if(data.stats){
        body='<dl class="hd-usage-stats">'
            +[['Среднее',data.stats.average],['Медиана',data.stats.median],['Минимум',data.stats.min],['Максимум',data.stats.max]]
                .map(pair=>'<div><dt>'+pair[0]+'</dt><dd>'+hdUsageDecimal(pair[1])+'</dd></div>').join('')
            +'</dl>'
            +'<p class="hd-usage-note">Числовых ответов: '+hdUsageInt(data.stats.answered)+'.</p>';
    }else if(Array.isArray(data.lastValues)&&data.lastValues.length){
        body='<ul class="hd-usage-values">'
            +data.lastValues.map(value=>'<li>«'+hdUsageEsc(value)+'»</li>').join('')
            +'</ul><p class="hd-usage-note">Последние ответы, не больше трёх.</p>';
    }else{
        body='<p class="hd-usage-empty">Ответов пока нет</p>';
    }

    return '<article class="hd-usage-question">'
        +'<div class="hd-usage-q-head"><span aria-hidden="true" class="hd-usage-q-num">'+(index+1)+'</span>'
        +'<div class="hd-usage-q-copy"><h3>'+hdUsageEsc(data.text||'Вопрос')+'</h3>'
        +'<p class="hd-usage-q-meta"><span class="hd-usage-type">'+hdUsageEsc(typeLabel)+'</span>'
        +'<span>ответили '+hdUsageInt(answered)+'</span></p></div></div>'
        +body+'</article>';
}

function hdUsageBar(entry){
    const data=entry||{};
    const percent=Math.max(0,Math.min(100,Number(data.percent)||0));
    return '<div class="hd-usage-bar-row">'
        +'<div class="hd-usage-bar-top"><span class="hd-usage-bar-label">'+hdUsageEsc(data.label||'—')+'</span>'
        +'<span class="hd-usage-bar-value">'+hdUsageInt(data.count)+' · '+hdUsagePercent(percent)+'</span></div>'
        +'<div class="hd-usage-bar-track"><span class="hd-usage-bar-fill" style="width:'+percent.toFixed(1)+'%"></span></div>'
        +'</div>';
}


/* ================= v234 — история версий и откат =================
 * Кнопка «Версии» на карточке серверного опроса открывает список редакций:
 * «Версия N · опубликована 12.10.2026» / «черновик». Действующая версия
 * помечена, у остальных (retired/legacy) есть «Вернуть в черновик»:
 * POST /api/constructor/surveys/{id}/versions/{versionId}/restore создаёт
 * НОВЫЙ черновик следующего номера из выбранной версии. Действующая версия
 * до публикации не меняется — это и есть смысл отката.
 *
 * Модальное окно собрано на существующих классах modal-backdrop/preview-modal
 * (как панель кодов доступа и модалки кабинета), поэтому каркас не новый;
 * свои классы hd-versions-* только у строки списка (css/08, блок v234).
 * В локальном демо-режиме (нет серверной сессии) карточек сервера нет и
 * кнопка не появляется.
 */
let __hdVersionsDialog=null;
let __hdVersionsKeyHandler=null;

/* Дата версии — «12.10.2026»: время публикации в списке не нужно. */
function hdVersionDateLabel(iso){
    const date=iso?new Date(iso):null;
    if(!date||isNaN(date.getTime()))return '';
    const pad=value=>String(value).padStart(2,'0');
    return pad(date.getDate())+'.'+pad(date.getMonth()+1)+'.'+date.getFullYear();
}

/* Статус строки словами: подписи те же, что в карточке опроса. */
function hdVersionStatusText(version){
    const status=String(version&&version.status||'draft');
    const published=hdVersionDateLabel(version&&version.publishedAt);
    if(status==='published')return published?('опубликована '+published):'опубликована';
    if(status==='retired')return published?('снята с публикации '+published):'снята с публикации';
    if(status==='legacy')return 'импортирована из старого формата';
    return 'черновик';
}

function hdVersionRow(dialog,templateId,version){
    const status=String(version&&version.status||'draft');
    const isCurrent=status==='published';
    const isDraft=status==='draft';
    const questions=Number(version&&version.questions)||0;
    const number=Number(version&&version.versionNumber)||0;

    const row=document.createElement('div');
    row.className='hd-version-row';
    if(isCurrent)row.classList.add('is-current');
    if(isDraft)row.classList.add('is-draft');

    const main=document.createElement('div');
    main.className='hd-version-main';
    main.innerHTML='<b class="hd-version-title">Версия '+number+'</b>'
        +'<span class="hd-version-meta">'+escapeHtml(hdVersionStatusText(version))+' · '
        +questions+' '+plural(questions,'вопрос','вопроса','вопросов')+'</span>';
    row.appendChild(main);

    if(isCurrent||isDraft){
        const pill=document.createElement('span');
        pill.className='hd-version-pill '+(isCurrent?'is-current':'is-draft');
        pill.textContent=isCurrent?'Действующая':'Черновик';
        row.appendChild(pill);
    }else{
        const restore=document.createElement('button');
        restore.type='button';
        restore.className='hd-version-action';
        restore.textContent='Вернуть в черновик';
        restore.addEventListener('click',()=>hdRestoreSurveyVersion(dialog,templateId,version));
        row.appendChild(restore);
    }
    return row;
}

async function hdRefreshSurveyVersions(dialog,templateId){
    const list=dialog.querySelector('[data-hd-versions-list]');
    const status=dialog.querySelector('[data-hd-versions-status]');
    if(!list)return;
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(templateId)+'/versions');
    if(!result.ok){
        if(status)status.textContent=result.message||'Не удалось загрузить версии';
        return;
    }
    const items=Array.isArray(result.payload)?result.payload:[];
    if(status)status.textContent=items.length?('всего '+items.length):'пока нет';
    list.innerHTML='';
    if(!items.length){
        const empty=document.createElement('p');
        empty.className='preview-description';
        empty.style.cssText='margin:0;';
        empty.textContent='Версий пока нет: сохраните опрос, чтобы появилась первая.';
        list.appendChild(empty);
        return;
    }
    items.forEach(version=>list.appendChild(hdVersionRow(dialog,templateId,version)));
}

function hdCloseSurveyVersions(){
    if(__hdVersionsKeyHandler){document.removeEventListener('keydown',__hdVersionsKeyHandler);__hdVersionsKeyHandler=null}
    if(__hdVersionsDialog){__hdVersionsDialog.remove();__hdVersionsDialog=null}
}

/* Откат: старый опрос → новый черновик. Тост называет обе версии, чтобы
   врач понимал, что именно проверять перед публикацией. */
async function hdRestoreSurveyVersion(dialog,templateId,version){
    const source=Number(version&&version.versionNumber)||0;
    if(!confirm('Вернуть версию '+source+' в черновик?\n\nЕё содержание станет новым черновиком следующей версии. Действующая опубликованная версия не изменится, пока вы не опубликуете новую.'))return false;
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(templateId)
        +'/versions/'+encodeURIComponent(version&&version.id)+'/restore');
    if(!result.ok){hdToast(result.message);return false}
    const created=Number(result.payload&&result.payload.versionNumber)||0;
    hdCloseSurveyVersions();
    hdToast(created
        ?('Создан черновик версии '+created+' из версии '+source+' — проверьте и опубликуйте')
        :('Создан черновик из версии '+source+' — проверьте и опубликуйте'));
    if(typeof renderDashboard==='function')renderDashboard();
    return true;
}

async function hdOpenSurveyVersions(templateId,title){
    if(typeof hdServerSession!=='function'||!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    const id=String(templateId||'');
    if(!id)return;
    hdCloseSurveyVersions();

    const overlay=document.createElement('div');
    overlay.className='modal-backdrop open';
    overlay.setAttribute('data-hd-versions-dialog','');

    const panel=document.createElement('div');
    panel.className='preview-modal hd-versions-modal';
    panel.setAttribute('role','dialog');
    panel.setAttribute('aria-modal','true');
    panel.setAttribute('aria-label','История версий опроса');
    panel.innerHTML='<button class="modal-close" type="button" data-hd-versions-close title="Закрыть">×</button>'
        +'<div class="preview-brand"><span class="preview-mark" aria-hidden="true">🗂</span>Версии опроса</div>'
        +'<div class="preview-title">'+escapeHtml(title||'Опрос')+'</div>'
        +'<p class="preview-description">Пациенты проходят действующую версию — её не меняем. Вернуть прежнюю редакцию можно в черновик: он станет следующей версией после публикации.</p>'
        +'<div class="preview-section"><div class="preview-section-title">История <small data-hd-versions-status>загружаем…</small></div>'
        +'<div class="hd-versions-list" data-hd-versions-list style="margin-top:10px;"></div></div>';

    overlay.appendChild(panel);
    document.body.appendChild(overlay);
    __hdVersionsDialog=overlay;

    panel.querySelector('[data-hd-versions-close]').addEventListener('click',hdCloseSurveyVersions);
    overlay.addEventListener('click',event=>{if(event.target===overlay)hdCloseSurveyVersions()});
    __hdVersionsKeyHandler=event=>{if(event.key==='Escape')hdCloseSurveyVersions()};
    document.addEventListener('keydown',__hdVersionsKeyHandler);

    await hdRefreshSurveyVersions(overlay,id);
}


/* ── v290: динамика ответов по каждому вопросу ─────────────────────────
 * Где живёт: экран опроса в карточке пациента кабинета аналитика
 * (app-auth-and-roles.js монтирует блоки, этот модуль рисует).
 *
 * Данные: GET /api/analytics/surveys/{templateId}/questions/{key}/dynamics?days=N
 *   {questionCode, days, kind,
 *    buckets:[{date, answers, average}],
 *    series:[{label, points:[{date, count}]}]}
 *
 * v289: в адрес идёт первый подходящий ключ вопроса из списка кандидатов
 * (questionCode/code → templateQuestionId → questionId → UUID вопроса
 * прохождения surveyInstanceQuestionId). GET /api/clinician/instances/{id}
 * отдаёт только surveyInstanceQuestionId, поэтому без серверной поддержки
 * UUID прохождения график у вопроса без кода честно скажет «Нет данных за
 * период» с «Повторить». На 404 клиент пробует следующий кандидат и
 * запоминает сработавший; остальные ошибки (401/403/5xx/сеть) сменой id не
 * лечатся — сразу показываем ошибку. В консоль (только dev: localhost /
 * 127.0.0.1 / file или healthdiary_debug=1) уходит console.debug с URL,
 * статусом и телом ошибки.
 *
 * v290 — тип графика выбирается по типу вопроса, а не «что пришло»:
 *   yesno            — линия доли «Да» в % по дням, ось 0–100 %;
 *   choice           — 100 % stacked bars: в каждом столбике состав дня;
 *   multiple         — stacked bars по количеству (сумма дня может быть > 100 %);
 *   likert/scale/number — линия среднего по дням + полоса разброса
 *                      (25–75 перцентиль, если в дне ≥ 4 ответов, иначе min–max);
 *                      ось Y — в единицах шкалы;
 *   text/date        — столбики числа ответов по дням.
 * Доли дня считаются по сериям вариантов. Среднее берётся из buckets.average,
 * а для likert с числовыми вариантами — ещё и из серий: сервер нормализует
 * likert в choice и отдаёт по серии на вариант, то есть распределение дня
 * известно и разброс считается по-настоящему. Если ни averages, ни числовых
 * серий нет, полосы не будет — только линия; нулевых линий и выдуманных дней
 * не бывает: пустой ответ — «Нет данных за период».
 *
 * Диапазон окна подбирается по данным: первый и последний день с ответами
 * ставятся примерно на 10 % и 90 % ширины графика, чтобы данные занимали
 * ~80 % ширины, а не жались к одному краю. Если дней с данными меньше трёх —
 * окно от первого до последнего дня с данными (+1 день запаса), не длиннее
 * 30 дней. Если данных нет вовсе — пустое состояние без сдвига. Переключатель
 * 7/30 остаётся номинальным: фактическое окно может быть уже, о чём пишет
 * подпись «Период подобран по данным: дд.мм–дд.мм».
 *
 * Модальное окно (v290): клик/Enter/Space по маленькому графику открывает
 * его крупно по центру — 900×420 на десктопе, 92vw×60vh на телефоне,
 * с заголовком вопроса, тем же переключателем 7/30, легендой и подсказками
 * при наведении (<title> у столбиков и точек). Закрытие — крестик, клик мимо
 * окна, Esc; role=dialog + aria-modal, фокус-трап, возврат фокуса на график.
 * Открытие ловится по click, а не по pointerdown: прокрутка страницы пальцем
 * (сдвиг больше 8 px) окно не открывает.
 *
 * График — SVG без библиотек. Ширина и высота области графика меряются у
 * контейнера (в карточке — 150 px, в модальном окне — 420 px / flex), поэтому
 * viewBox совпадает с CSS-пикселями: подписи осей не растягиваются, на 390 px
 * нет горизонтального скролла. Цвета — те же sage-переменные, что у остальных
 * графиков кабинета (тёмная тема — правила html[data-hd-theme="dark"]).
 */
const HD_QDYN_DAYS=[7,30];
const HD_QDYN_DEFAULT_DAYS=30;
/* Потолок фактического окна: даже если сервер вернёт больше дней, график
   не размажется на пол-экрана. */
const HD_QDYN_MAX_WINDOW=30;
/* Высота области графика в карточке: было 118 px у viewBox, стало 150. */
const HD_QDYN_PLOT_H=150;

function hdQdynText(ru,en){return hdLang()==='en'?en:ru}
/* Кэш динамики живёт в памяти модуля: экран аналитики не держит состояние
   пациента, а запросы бесплатными не бывают. */
let __hdUsageDynamicsCache={};
function hdQdynCache(){
    if(!__hdUsageDynamicsCache||typeof __hdUsageDynamicsCache!=='object')__hdUsageDynamicsCache={};
    return __hdUsageDynamicsCache;
}
/* Кандидаты идентификатора вопроса, в порядке надёжности: код вопроса
   (questionCode/code), id вопроса шаблона (templateQuestionId), questionId
   (у части ответов это id библиотечного вопроса) и UUID вопроса прохождения
   (surveyInstanceQuestionId). Последний важен: GET /api/clinician/instances/{id}
   не отдаёт ни кода, ни id вопроса шаблона — сервер после правки принимает
   UUID прохождения и сам находит вопрос версии. */
function hdQdynKeys(code){
    const raw=Array.isArray(code)?code:String(code==null?'':code).split(',');
    const list=raw.map(value=>String(value==null?'':value).trim()).filter(Boolean);
    return list.filter((value,index)=>list.indexOf(value)===index);
}
/* Отладка — только разработке: localhost/127.0.0.1/file или ручной флаг
   healthdiary_debug=1. В проде console.debug не шумит. */
function hdQdynDebug(){
    try{
        const host=String(location.hostname||'');
        if(host==='localhost'||host==='127.0.0.1'||host==='[::1]')return true;
        if(location.protocol==='file:')return true;
        return localStorage.getItem('healthdiary_debug')==='1';
    }catch(e){
        return false;
    }
}
function hdQdynLog(message,details){
    if(!hdQdynDebug()||typeof console==='undefined'||typeof console.debug!=='function')return;
    console.debug('[hd] dynamics: '+message,details||{});
}
/* Запись на один вопрос: выбранный период, кэш ответов по периодам,
   сработавший идентификатор и уже опрошенные 404-кандидаты. Ключ кэша —
   templateId + весь список кандидатов, поэтому данные не задваиваются. */
function hdQdynRecord(templateId,code){
    const cache=hdQdynCache();
    const keys=hdQdynKeys(code);
    const key=String(templateId||'')+'|'+keys.join(',');
    const existing=cache[key];
    if(existing&&typeof existing==='object'){
        if(!Array.isArray(existing.failed))existing.failed=[];
        if(!Array.isArray(existing.keys))existing.keys=keys;
        return existing;
    }
    const record={days:HD_QDYN_DEFAULT_DAYS,byDays:{},keys:keys,resolved:'',failed:[]};
    cache[key]=record;
    return record;
}
function hdQdynDayLabel(iso){
    const parts=String(iso||'').split('-');
    return parts.length===3?parts[2]+'.'+parts[1]:String(iso||'');
}
function hdQdynEmptyText(){
    return hdQdynText('Нет данных за период','No data for this period');
}

/* Число из ответа сервера: null/'' — нет значения, запятая как разделитель. */
function hdQdynNumber(value){
    if(value===null||value===undefined||value==='')return null;
    const number=Number(String(value).replace(',','.').trim());
    return isFinite(number)?number:null;
}
function hdQdynTickValue(value){
    if(value===null||value===undefined||!isFinite(value))return '';
    const rounded=Math.round(value*10)/10;
    if(Math.abs(rounded-Math.round(rounded))<0.0001)return String(Math.round(rounded));
    return String(rounded).replace('.',',');
}
function hdQdynPercent(value,total){
    if(!total)return 0;
    return Math.round(value/total*100);
}
/* Тип вопроса → канонический вид графика. Синонимы из разных версий
   шаблонов и реестра БД приводятся к одному набору. */
function hdQdynKind(value){
    const raw=String(value==null?'':value).trim().toLowerCase();
    if(raw==='yesno'||raw==='yes_no'||raw==='boolean'||raw==='bool')return 'yesno';
    if(raw==='multiple'||raw==='multiple_choice'||raw==='multi')return 'multiple';
    if(raw==='choice'||raw==='single'||raw==='single_choice')return 'choice';
    if(raw==='likert')return 'likert';
    if(raw==='scale'||raw==='rating')return 'scale';
    if(raw==='number'||raw==='numeric')return 'number';
    if(raw==='date')return 'date';
    if(raw==='text'||raw==='string'||raw==='free_text')return 'text';
    return '';
}

/* Ответ сервера → дни окна с посчитанными ответами по вариантам.
   Дни строятся по buckets (они есть всегда); серии добавляют счётчики
   вариантов, а дни, которых нет в buckets, но есть в серии, тоже попадают
   в окно — иначе часть данных потерялась бы. */
function hdQdynModel(data,fallbackKind){
    const payload=data&&typeof data==='object'?data:{};
    const serverKind=hdQdynKind(payload.kind);
    const fallback=hdQdynKind(fallbackKind);
    const buckets=(Array.isArray(payload.buckets)?payload.buckets:[])
        .filter(item=>item&&typeof item==='object')
        .map(item=>({
            date:String(item.date||''),
            answers:Math.max(0,Math.round(hdQdynNumber(item.answers)||0)),
            average:hdQdynNumber(item.average),
            min:hdQdynNumber(item.min!==undefined?item.min:item.low),
            max:hdQdynNumber(item.max!==undefined?item.max:item.high),
            p25:hdQdynNumber(item.p25!==undefined?item.p25:item.q25),
            p75:hdQdynNumber(item.p75!==undefined?item.p75:item.q75)
        }))
        .filter(item=>item.date);
    const series=(Array.isArray(payload.series)?payload.series:[])
        .filter(item=>item&&typeof item==='object')
        .map(item=>({
            label:String(item.label==null?'':item.label).trim(),
            points:(Array.isArray(item.points)?item.points:[])
                .filter(point=>point&&point.date)
                .map(point=>({
                    date:String(point.date),
                    count:Math.max(0,Math.round(hdQdynNumber(point.count)||0))
                }))
        }))
        .filter(item=>item.label&&item.points.length);
    const order=[],seen={};
    const push=date=>{if(!date||seen[date])return;seen[date]=true;order.push(date)};
    buckets.forEach(item=>push(item.date));
    series.forEach(item=>item.points.forEach(point=>push(point.date)));
    order.sort();
    const index={};
    const days=order.map((date,position)=>{
        index[date]=position;
        return {date:date,answers:0,average:null,min:null,max:null,p25:null,p75:null,counts:[],total:0};
    });
    buckets.forEach(item=>{
        const day=days[index[item.date]];
        if(!day)return;
        day.answers=item.answers;
        day.average=item.average;
        day.min=item.min;
        day.max=item.max;
        day.p25=item.p25;
        day.p75=item.p75;
    });
    series.forEach((item,seriesIndex)=>{
        item.points.forEach(point=>{
            const day=days[index[point.date]];
            if(!day)return;
            const counts=day.counts;
            counts[seriesIndex]=(counts[seriesIndex]||0)+point.count;
        });
    });
    days.forEach(day=>{
        let total=0;
        day.counts.forEach(count=>{total+=Number(count)||0});
        day.total=total;
    });
    /* Числовые варианты (шкала 1–10, лайкерт «1…5») дают точное
       распределение дня — из него считается и среднее, и разброс. */
    const numericLabels=series.length>0&&series.every(item=>hdQdynNumber(item.label)!==null);
    return {kind:serverKind||fallback,serverKind:serverKind,fallbackKind:fallback,
        days:days,series:series,numericLabels:numericLabels};
}

function hdQdynDayHasData(day){
    if(!day)return false;
    if(day.total>0||day.answers>0)return true;
    return day.average!==null||day.min!==null||day.max!==null;
}
/* Окно графика внутри полученного периода. Возвращает индексы начала и
   конца включительно; fitted — окно подобрано по данным (не совпадает с
   тем, что запросили переключателем). */
function hdQdynWindow(days){
    const count=days.length;
    if(!count)return null;
    const active=[];
    days.forEach((day,index)=>{if(hdQdynDayHasData(day))active.push(index)});
    if(!active.length)return null;
    const first=active[0],last=active[active.length-1];
    let start=0,end=count-1;
    if(active.length<3){
        /* Данных мало: показываем их и по дню запаса с каждой стороны,
           чтобы точка не прилипала к краю. */
        start=Math.max(0,first-1);
        end=Math.min(count-1,last+1);
    }else{
        /* Поле с каждой стороны ≈ 10 % ширины: на графике данных ~80 %. */
        const margin=Math.max(1,Math.round((last-first)/8));
        start=Math.max(0,first-margin);
        end=Math.min(count-1,last+margin);
    }
    if(end-start+1>HD_QDYN_MAX_WINDOW)end=start+HD_QDYN_MAX_WINDOW-1;
    return {start:start,end:end,first:first,last:last,fitted:!(start===0&&end===count-1)};
}

/* Геометрия в CSS-пикселях: viewBox совпадает с размером области графика,
   поэтому SVG не искажает подписи и столбики. */
function hdQdynGeom(size){
    const w=Math.max(140,Math.round(Number(size&&size.w)||0)||300);
    const h=Math.max(90,Math.round(Number(size&&size.h)||0)||HD_QDYN_PLOT_H);
    const left=Math.max(24,Math.min(58,Math.round(w*0.1)));
    const right=Math.max(6,Math.min(12,Math.round(w*0.025)));
    const top=Math.max(8,Math.round(h*0.07));
    const bottom=h-Math.max(16,Math.round(h*0.12));
    return {w:w,h:h,left:left,right:right,top:top,bottom:bottom,
        plotW:Math.max(40,w-left-right),plotH:Math.max(30,bottom-top)};
}
function hdQdynBand(geom,count){
    const band=geom.plotW/Math.max(1,count);
    return {band:band,x:position=>geom.left+band*(position+0.5)};
}
function hdQdynYAxis(geom,ticks){
    return ticks.map(tick=>'<line class="hd-qdyn-grid" x1="'+geom.left.toFixed(1)
        +'" x2="'+(geom.left+geom.plotW).toFixed(1)+'" y1="'+tick.y.toFixed(1)
        +'" y2="'+tick.y.toFixed(1)+'"></line>'
        +'<text class="hd-qdyn-tick hd-qdyn-tick-y" text-anchor="end" x="'
        +(geom.left-5).toFixed(1)+'" y="'+(tick.y+3.2).toFixed(1)+'">'
        +escapeHtml(tick.label)+'</text>').join('');
}
function hdQdynXAxis(geom,slice,band){
    const positions=[];
    const middle=Math.floor((slice.length-1)/2);
    [0,middle,slice.length-1].forEach(position=>{
        if(position<0||position>=slice.length)return;
        if(positions.indexOf(position)>=0)return;
        positions.push(position);
    });
    return positions.map(position=>{
        const x=Math.min(geom.left+geom.plotW,Math.max(geom.left,band.x(position)));
        return '<text class="hd-qdyn-tick hd-qdyn-tick-x" text-anchor="middle" x="'+x.toFixed(1)
            +'" y="'+(geom.h-4).toFixed(1)+'">'+escapeHtml(hdQdynDayLabel(slice[position].date))+'</text>';
    }).join('');
}
function hdQdynSvg(geom,inner,aria){
    return '<svg aria-label="'+escapeHtml(aria)+'" preserveAspectRatio="none" role="img" '
        +'viewBox="0 0 '+geom.w+' '+geom.h+'">'+inner+'</svg>';
}
function hdQdynPercentTicks(geom){
    return [
        {y:geom.bottom,label:'0%'},
        {y:(geom.top+geom.bottom)/2,label:'50%'},
        {y:geom.top,label:'100%'}
    ];
}
function hdQdynCountTicks(geom,max){
    const top=Math.max(1,max);
    return [top,top/2,0].map(value=>({
        y:geom.bottom-geom.plotH*(value/top),
        label:hdQdynTickValue(value)
    }));
}
function hdQdynValueTicks(geom,min,max){
    const span=max-min||1;
    return [min,(min+max)/2,max].map(value=>({
        y:geom.bottom-geom.plotH*((value-min)/span),
        label:hdQdynTickValue(value)
    }));
}
function hdQdynLegendHtml(series,indexes){
    const positions=Array.isArray(indexes)?indexes:series.map((item,index)=>index);
    const items=positions.map(index=>{
        const item=series[index];
        if(!item)return '';
        return '<li><i aria-hidden="true" class="hd-qdyn-swatch hd-qdyn-seg-'+(index%6+1)
            +'"></i><span title="'+escapeHtml(item.label)+'">'+escapeHtml(item.label)+'</span></li>';
    }).filter(Boolean).join('');
    return items?'<ul class="hd-qdyn-legend">'+items+'</ul>':'';
}
function hdQdynLinePaths(points,xFor,yFor){
    const paths=[];
    let current='';
    let previous=null;
    points.forEach(point=>{
        const x=xFor(point.position),y=yFor(point.value);
        if(previous===null||point.position-previous>1){
            if(current)paths.push(current);
            current='M'+x.toFixed(1)+' '+y.toFixed(1);
        }else{
            current+=' L'+x.toFixed(1)+' '+y.toFixed(1);
        }
        previous=point.position;
    });
    if(current)paths.push(current);
    return paths;
}
function hdQdynBandPaths(points,xFor,yFor){
    const paths=[];
    let run=[];
    const flush=()=>{
        if(run.length<2){run=[];return}
        const top=run.map(point=>xFor(point.position).toFixed(1)+' '+yFor(point.hi).toFixed(1));
        const bottom=run.slice().reverse().map(point=>xFor(point.position).toFixed(1)+' '+yFor(point.lo).toFixed(1));
        paths.push('M'+top.join(' L')+' L'+bottom.join(' L')+' Z');
        run=[];
    };
    points.forEach(point=>{
        if(point.lo===null||point.hi===null){flush();return}
        if(run.length&&point.position-run[run.length-1].position>1)flush();
        run.push(point);
    });
    flush();
    return paths;
}

/* choice / multiple: stacked bars. В режиме share столбик всегда 100 % —
   видно состав дня; в режиме count ось — количество выбранных вариантов
   (сумма дня может быть больше 100 %). */
function hdQdynStackChart(model,slice,geom,mode){
    const series=model.series;
    const byCount=mode==='count';
    const band=hdQdynBand(geom,slice.length);
    const barW=Math.max(2,Math.min(band.band*0.7,geom.w*0.05));
    const totals=slice.map(day=>day.total);
    const maxTotal=Math.max.apply(null,totals.concat([1]));
    let bars='';
    slice.forEach((day,position)=>{
        if(!day.total)return;
        const denominator=byCount?maxTotal:day.total;
        let cursor=geom.bottom;
        series.forEach((item,seriesIndex)=>{
            const count=day.counts[seriesIndex]||0;
            if(!count)return;
            const height=Math.max(1,geom.plotH*count/denominator);
            cursor-=height;
            const share=hdQdynPercent(count,day.total);
            const title=hdQdynDayLabel(day.date)+': '+item.label+' — '+count
                +(byCount?'':' ('+share+'%)');
            bars+='<rect class="hd-qdyn-bar hd-qdyn-seg-'+(seriesIndex%6+1)+'" height="'
                +height.toFixed(1)+'" rx="1" width="'+barW.toFixed(1)+'" x="'
                +(band.x(position)-barW/2).toFixed(1)+'" y="'+cursor.toFixed(1)+'">'
                +'<title>'+escapeHtml(title)+'</title></rect>';
        });
    });
    const ticks=byCount?hdQdynCountTicks(geom,maxTotal):hdQdynPercentTicks(geom);
    const aria=byCount
        ?hdQdynText('Ответы по вариантам за день','Answers by option per day')
        :hdQdynText('Состав ответов по дням','Answer mix by day');
    return {
        type:byCount?'multiple':'choice',
        svg:hdQdynSvg(geom,hdQdynYAxis(geom,ticks)+bars+hdQdynXAxis(geom,slice,band),aria),
        legend:hdQdynLegendHtml(series),
        foot:byCount
            ?hdQdynText('Ответов по вариантам; можно было выбрать несколько','Answers per option; multiple options allowed')
            :hdQdynText('Доля каждого варианта в ответах дня','Each option’s share of the day’s answers')
    };
}

/* yesno: доля «Да» по дням (0–100 %). Если вариант пришёл один — доля этого
   варианта; если «Да» нет в подписях — первая серия. */
function hdQdynYesSeries(model){
    const yes=/^(да|yes|y|true|верно|так)(\s|$|[,.!;:—–-])/i;
    for(let index=0;index<model.series.length;index+=1){
        if(yes.test(model.series[index].label))return index;
    }
    return 0;
}
function hdQdynYesNoChart(model,slice,geom){
    const seriesIndex=hdQdynYesSeries(model);
    const series=model.series[seriesIndex];
    if(!series)return null;
    const band=hdQdynBand(geom,slice.length);
    const points=[];
    slice.forEach((day,position)=>{
        if(!day.total)return;
        const count=day.counts[seriesIndex]||0;
        points.push({position:position,value:hdQdynPercent(count,day.total),count:count,total:day.total});
    });
    if(!points.length)return null;
    const yFor=value=>geom.bottom-geom.plotH*(value/100);
    const paths=hdQdynLinePaths(points,band.x,yFor)
        .map(path=>'<path class="hd-qdyn-line" d="'+path+'"></path>').join('');
    const dots=points.map(point=>'<circle class="hd-qdyn-dot" cx="'+band.x(point.position).toFixed(1)
        +'" cy="'+yFor(point.value).toFixed(1)+'" r="2.6"><title>'
        +escapeHtml(hdQdynDayLabel(slice[point.position].date)+': '+point.value+'% ('
            +point.count+' из '+point.total+')')+'</title></circle>').join('');
    const aria=hdQdynText('Доля ответов «'+series.label+'» по дням','Share of “'+series.label+'” by day');
    return {
        type:'yesno',
        svg:hdQdynSvg(geom,hdQdynYAxis(geom,hdQdynPercentTicks(geom))+paths+dots
            +hdQdynXAxis(geom,slice,band),aria),
        legend:hdQdynLegendHtml(model.series,[seriesIndex]),
        foot:hdQdynText('Доля ответов «'+series.label+'»','Share of “'+series.label+'”')
    };
}

/* text / date и всё, где пришли только buckets.answers: столбики ответов по дням. */
function hdQdynBarsChart(model,slice,geom){
    const values=slice.map(day=>Math.max(day.answers,day.total));
    const max=Math.max.apply(null,values.concat([1]));
    const band=hdQdynBand(geom,slice.length);
    const barW=Math.max(2,Math.min(band.band*0.7,geom.w*0.05));
    const bars=values.map((value,position)=>{
        const height=value?Math.max(1,geom.plotH*value/max):0;
        return '<rect class="hd-qdyn-bar hd-qdyn-seg-2" height="'+height.toFixed(1)+'" rx="1.2" width="'
            +barW.toFixed(1)+'" x="'+(band.x(position)-barW/2).toFixed(1)+'" y="'
            +(geom.bottom-height).toFixed(1)+'"><title>'
            +escapeHtml(hdQdynDayLabel(slice[position].date)+': '+value)+'</title></rect>';
    }).join('');
    return {
        type:'bars',
        svg:hdQdynSvg(geom,hdQdynYAxis(geom,hdQdynCountTicks(geom,max))+bars
            +hdQdynXAxis(geom,slice,band),hdQdynText('Число ответов по дням','Number of answers by day')),
        legend:'',
        foot:hdQdynText('Ответы по дням','Answers by day')
    };
}

/* Разброс одного дня по числовым сериям: точное распределение, из него
   среднее и 25–75 перцентиль (порог 4 ответа, иначе min–max). */
function hdQdynDaySpread(model,day){
    if(!model.numericLabels)return null;
    const values=[];
    model.series.forEach((item,index)=>{
        const count=day.counts[index]||0;
        if(!count)return;
        const value=hdQdynNumber(item.label);
        if(value===null)return;
        for(let step=0;step<count;step+=1)values.push(value);
    });
    if(!values.length)return null;
    values.sort((left,right)=>left-right);
    const count=values.length;
    const mean=values.reduce((sum,value)=>sum+value,0)/count;
    const at=fraction=>{
        const position=(count-1)*fraction;
        const lower=Math.floor(position),upper=Math.ceil(position);
        return values[lower]+(values[upper]-values[lower])*(position-lower);
    };
    return {mean:mean,min:values[0],max:values[count-1],p25:at(0.25),p75:at(0.75),count:count};
}

/* likert / scale / number: линия среднего по дням + полоса разброса. */
function hdQdynMeanChart(model,slice,geom){
    const points=[];
    slice.forEach((day,position)=>{
        const spread=hdQdynDaySpread(model,day);
        let value=day.average;
        let lo=null,hi=null;
        if(spread){
            if(value===null)value=spread.mean;
            lo=spread.count>=4?spread.p25:spread.min;
            hi=spread.count>=4?spread.p75:spread.max;
        }else if(day.p25!==null&&day.p75!==null){
            lo=day.p25;
            hi=day.p75;
        }else if(day.min!==null&&day.max!==null){
            lo=day.min;
            hi=day.max;
        }
        if(value===null||!isFinite(value))return;
        points.push({position:position,value:value,lo:lo,hi:hi});
    });
    if(!points.length)return null;
    let min=Infinity,max=-Infinity;
    points.forEach(point=>{
        [point.value,point.lo,point.hi].forEach(value=>{
            if(value===null||value===undefined||!isFinite(value))return;
            if(value<min)min=value;
            if(value>max)max=value;
        });
    });
    if(!isFinite(min)||!isFinite(max))return null;
    if(min===max){min-=1;max+=1}
    const band=hdQdynBand(geom,slice.length);
    const yFor=value=>geom.bottom-geom.plotH*((value-min)/(max-min));
    const bands=hdQdynBandPaths(points,band.x,yFor)
        .map(path=>'<path class="hd-qdyn-band" d="'+path+'"></path>').join('');
    const paths=hdQdynLinePaths(points,band.x,yFor)
        .map(path=>'<path class="hd-qdyn-line" d="'+path+'"></path>').join('');
    const dots=points.map(point=>'<circle class="hd-qdyn-dot" cx="'+band.x(point.position).toFixed(1)
        +'" cy="'+yFor(point.value).toFixed(1)+'" r="2.6"><title>'
        +escapeHtml(hdQdynDayLabel(slice[point.position].date)+': '+hdQdynTickValue(point.value)
            +(point.lo!==null?', '+hdQdynTickValue(point.lo)+'–'+hdQdynTickValue(point.hi):''))
        +'</title></circle>').join('');
    return {
        type:'mean',
        band:!!bands,
        svg:hdQdynSvg(geom,hdQdynYAxis(geom,hdQdynValueTicks(geom,min,max))+bands+paths+dots
            +hdQdynXAxis(geom,slice,band),hdQdynText('Среднее значение по дням','Average value by day')),
        legend:'',
        foot:bands
            ?hdQdynText('Среднее по дням · полоса 25–75 %','Daily average · 25–75 % band')
            :hdQdynText('Среднее по дням','Daily average')
    };
}

function hdQdynNumericKind(kind){
    return kind==='scale'||kind==='number'||kind==='likert';
}
function hdQdynChartFor(model,slice,geom){
    /* likert сервер нормализует в choice, поэтому тип вопроса карточки
       (fallbackKind) тоже считается числовым: если варианты числовые, среднее
       и разброс считаются из серий. */
    const numericKind=hdQdynNumericKind(model.kind)||hdQdynNumericKind(model.fallbackKind);
    if(numericKind){
        const chart=hdQdynMeanChart(model,slice,geom);
        if(chart)return chart;
    }
    if(model.series.length){
        if(model.kind==='yesno'){
            const chart=hdQdynYesNoChart(model,slice,geom);
            if(chart)return chart;
        }
        if(model.kind==='multiple')return hdQdynStackChart(model,slice,geom,'count');
        /* choice и любой вопрос с сериями без числовых вариантов: 100 %
           stacked bars. На 390 px и в карточке (200–248 px) состав дня
           читается лучше 2–3 линий без маркеров, а легенда остаётся. */
        return hdQdynStackChart(model,slice,geom,'share');
    }
    return hdQdynBarsChart(model,slice,geom);
}

/* Разметка графика. size — реальные размеры области графика: viewBox
   совпадает с ними, поэтому SVG не растягивает подписи. */
function hdQdynChartHtml(data,fallbackKind,size,options){
    const model=hdQdynModel(data,fallbackKind);
    const window_=hdQdynWindow(model.days);
    if(!window_)return '';
    const slice=model.days.slice(window_.start,window_.end+1);
    const geom=hdQdynGeom(size);
    const chart=hdQdynChartFor(model,slice,geom);
    if(!chart)return '';
    const openable=!!(options&&options.openable);
    const hint=hdQdynText('Открыть график крупно','Open the chart larger');
    const canvas='<div class="hd-qdyn-canvas" data-hd-qdyn-canvas'
        +(openable?' data-hd-qdyn-open role="button" tabindex="0" aria-label="'
            +escapeHtml(hint)+'" title="'+escapeHtml(hint)+'"':'')
        +'>'+chart.svg+'</div>';
    const first=slice[0],last=slice[slice.length-1];
    const period=window_.fitted
        ?'<p class="hd-qdyn-period" data-hd-qdyn-period>'
            +escapeHtml(hdQdynText('Период подобран по данным','Period fitted to the data'))+': '
            +escapeHtml(hdQdynDayLabel(first.date))+'–'+escapeHtml(hdQdynDayLabel(last.date))+'</p>'
        :'';
    return '<div class="hd-qdyn-plot" data-hd-qdyn-span="'+slice.length+'" data-hd-qdyn-type="'
        +chart.type+'"'
        +(chart.band?' data-hd-qdyn-band="1"':'')+'>'
        +canvas
        +chart.legend
        +(chart.foot?'<p class="hd-qdyn-foot">'+escapeHtml(chart.foot)+'</p>':'')
        +period
        +'</div>';
}


/* Место под график: в карточке высота 150 px задаётся CSS, в модальном окне
   размер даёт flex-раскладка. Меряем до и после вставки: если после
   раскладки размер уточнился (легенда, подпись, шрифт), перерисовываем один
   раз — viewBox остаётся равным реальным пикселям. */
function hdQdynMeasure(holder){
    const canvas=holder.querySelector('[data-hd-qdyn-canvas]')||holder;
    return {w:Math.round(canvas.clientWidth)||0,h:Math.round(canvas.clientHeight)||0};
}
function hdQdynRenderInto(holder,builder){
    if(!holder||typeof builder!=='function')return;
    holder.innerHTML='<div class="hd-qdyn-plot"><div class="hd-qdyn-canvas" data-hd-qdyn-canvas></div></div>';
    const size=hdQdynMeasure(holder);
    const draw=current=>{
        const html=builder({
            w:Math.max(140,current.w||240),
            h:Math.max(90,current.h||HD_QDYN_PLOT_H)
        });
        if(html)holder.innerHTML=html;
        return html;
    };
    draw(size);
    const settle=()=>{
        if(!holder.isConnected)return;
        const next=hdQdynMeasure(holder);
        if(Math.abs(next.w-size.w)>2||Math.abs(next.h-size.h)>2)draw(next);
    };
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(settle);
}

/* Перерисовать все смонтированные блоки: пришли данные для другой пачки
   вопросов, изменился размер экрана, модальное окно догрузило период. */
function hdQdynRepaintMounted(){
    if(typeof document==='undefined'||!document.querySelectorAll)return;
    [].slice.call(document.querySelectorAll('[data-hd-qdyn-mounted="1"]')).forEach(container=>{
        const templateId=String(container.getAttribute('data-hd-qdyn-template')||'');
        if(!templateId)return;
        hdQdynPaint(container,templateId,String(container.getAttribute('data-hd-qdyn')||''),
            String(container.getAttribute('data-hd-qdyn-kind')||''));
    });
}

/* v296: перерисовать только блоки одного вопроса. Раньше каждый ответ динамики
   вызывал полный проход по всем графикам экрана: на 12 вопросах это 12 × 12 × 2
   = 288 перерисовок вместо 12 — экран опроса открывался с провалом кадров до
   150 мс. Теперь перерисовываются только блоки, которые запросили эти данные. */
function hdQdynRepaintFor(templateId,code){
    if(typeof document==='undefined'||!document.querySelectorAll)return;
    const keys=hdQdynKeys(code);
    const template=String(templateId||'');
    if(!template||!keys.length)return;
    [].slice.call(document.querySelectorAll('[data-hd-qdyn-mounted="1"]')).forEach(container=>{
        if(String(container.getAttribute('data-hd-qdyn-template')||'')!==template)return;
        const own=hdQdynKeys(container.getAttribute('data-hd-qdyn')||'');
        if(!own.some(key=>keys.indexOf(key)>=0))return;
        hdQdynPaint(container,template,String(container.getAttribute('data-hd-qdyn')||''),
            String(container.getAttribute('data-hd-qdyn-kind')||''));
    });
}

function hdQdynMount(container,templateId,code,kind){
    if(!container)return;
    container.setAttribute('data-hd-qdyn-template',String(templateId||''));
    container.innerHTML=''
        +'<div class="hd-qdyn-head"><span class="hd-qdyn-title">'
        +escapeHtml(hdQdynText('ДИНАМИКА','DYNAMICS'))
        +'<i aria-hidden="true" class="hd-qdyn-zoom" title="'
        +escapeHtml(hdQdynText('Нажмите на график, чтобы увеличить','Click the chart to enlarge'))+'">⤢</i></span>'
        +'<div class="hd-qdyn-switch" role="group" aria-label="'
        +escapeHtml(hdQdynText('Период динамики','Dynamics period'))+'">'
        +HD_QDYN_DAYS.map(days=>'<button aria-pressed="false" data-hd-qdyn-days="'+days+'" type="button">'
            +escapeHtml(days===7?hdQdynText('Неделя','Week'):hdQdynText('Месяц','Month'))+'</button>').join('')
        +'</div></div>'
        +'<div class="hd-qdyn-chart" data-hd-qdyn-chart></div>';
    const buttons=[].slice.call(container.querySelectorAll('[data-hd-qdyn-days]'));
    buttons.forEach(button=>button.addEventListener('click',()=>{
        const days=Number(button.getAttribute('data-hd-qdyn-days'))||HD_QDYN_DEFAULT_DAYS;
        const record=hdQdynRecord(templateId,code);
        record.days=days;
        hdQdynPaint(container,templateId,code,kind);
        const entry=record.byDays[days];
        if(!entry)hdQdynLoad(container,templateId,code,kind,days);
    }));
    /* Открытие модального окна ловится по click, а не по pointerdown: жест
       прокрутки страницы пальцем заканчивается click с большим сдвигом —
       такой «клик» окно не открывает. Переключатель периода и «Повторить» —
       не открытие: это отдельные действия. */
    let press=null;
    container.addEventListener('pointerdown',event=>{
        press={x:event.clientX,y:event.clientY};
    });
    container.addEventListener('click',event=>{
        const target=event.target;
        const started=press;
        press=null;
        if(!target||!container.contains(target))return;
        if(target.closest&&target.closest('[data-hd-qdyn-days],[data-hd-qdyn-retry]'))return;
        /* Нет графика (пусто/ошибка/загрузка) — увеличивать нечего. */
        if(!container.querySelector('[data-hd-qdyn-canvas]'))return;
        if(started&&(Math.abs(event.clientX-started.x)>8||Math.abs(event.clientY-started.y)>8))return;
        hdQdynOpenModal(container,templateId,code,kind);
    });
    container.addEventListener('keydown',event=>{
        const key=event.key;
        if(key!=='Enter'&&key!==' '&&key!=='Spacebar')return;
        const target=event.target;
        const canvas=target&&target.closest?target.closest('[data-hd-qdyn-canvas]'):null;
        if(!canvas)return;
        event.preventDefault();
        hdQdynOpenModal(container,templateId,code,kind);
    });
    hdQdynPaint(container,templateId,code,kind);
    const record=hdQdynRecord(templateId,code);
    if(!record.byDays[record.days])hdQdynLoad(container,templateId,code,kind,record.days);
}

/* Перерисовать только выбранный период: переключатель не создаётся заново,
   поэтому фокус и aria-pressed остаются согласованными. */
function hdQdynPaint(container,templateId,code,kind){
    if(!container||!container.isConnected)return;
    const record=hdQdynRecord(templateId,code);
    const days=record.days;
    [].slice.call(container.querySelectorAll('[data-hd-qdyn-days]')).forEach(button=>{
        const value=Number(button.getAttribute('data-hd-qdyn-days'));
        button.setAttribute('aria-pressed',value===days?'true':'false');
    });
    const holder=container.querySelector('[data-hd-qdyn-chart]');
    if(!holder)return;
    if(!templateId||!hdQdynKeys(code).length){
        holder.innerHTML=hdQdynStateHtml(hdQdynEmptyText(),'','','empty');
        return;
    }
    const entry=record.byDays[days];
    if(!entry){
        holder.innerHTML=hdQdynStateHtml(hdQdynText('Загружаем динамику…','Loading dynamics…'),'is-loading');
        return;
    }
    if(entry.status==='loading'){
        holder.innerHTML='<div aria-busy="true" class="hd-qdyn-skeleton"><i></i><i></i><i></i></div>';
        return;
    }
    if(entry.status==='error'){
        /* Ошибка ≠ пустой ответ: текст тот же, но рядом есть «Повторить»,
           а data-атрибут состояния позволяет отличить их в тестах. */
        holder.innerHTML=hdQdynStateHtml(entry.message||hdQdynText('Не удалось загрузить динамику','Could not load dynamics'),
            'is-error',hdQdynText('Повторить','Retry'),'error');
        const retry=holder.querySelector('[data-hd-qdyn-retry]');
        if(retry)retry.addEventListener('click',()=>hdQdynLoad(container,templateId,code,kind,days,true));
        return;
    }
    if(!hdQdynHasData(entry.data)){
        holder.innerHTML=hdQdynStateHtml(hdQdynEmptyText(),'','','empty');
        return;
    }
    hdQdynRenderInto(holder,size=>hdQdynChartHtml(entry.data,kind,size,{openable:true}));
}

function hdQdynStateHtml(text,modifier,retryLabel,state){
    return '<p class="hd-qdyn-state'+(modifier?' '+modifier:'')+'" data-hd-qdyn-state="'
        +escapeHtml(state||(retryLabel?'error':'empty'))+'">'+escapeHtml(text)+'</p>'
        +(retryLabel?'<button class="hd-qdyn-retry" data-hd-qdyn-retry type="button">'
            +escapeHtml(retryLabel)+'</button>':'');
}

/* Запрос по кандидатам. 404 значит «такого идентификатора сервер не знает» —
   пробуем следующий. Остальные ошибки (401/403/5xx/сеть) сменой id не
   лечатся: сразу возвращаем ошибку, чтобы «Повторить» не гоняло зря все
   варианты. */
async function hdQdynRequest(templateId,keys,days,record){
    if(!Array.isArray(record.failed))record.failed=[];
    const order=[];
    const resolved=String(record.resolved||'');
    if(resolved&&keys.indexOf(resolved)>=0&&record.failed.indexOf(resolved)<0)order.push(resolved);
    keys.forEach(key=>{
        if(order.indexOf(key)<0&&record.failed.indexOf(key)<0)order.push(key);
    });
    if(!order.length)order.push.apply(order,keys);
    let last={ok:false,status:0,payload:null,message:''};
    for(let index=0;index<order.length;index+=1){
        const candidate=order[index];
        const path='/api/analytics/surveys/'+encodeURIComponent(templateId)
            +'/questions/'+encodeURIComponent(candidate)+'/dynamics?days='+days;
        const result=await hdApiRequest('GET',path);
        hdQdynLog((result.ok?'ok':'error')+': '+path+' → '+(Number(result.status)||0),{
            url:path,
            status:Number(result.status)||0,
            candidate:candidate,
            error:result.ok?null:(result.message||(result.payload&&result.payload.error)||''),
            body:result.payload
        });
        if(result.ok){
            record.resolved=candidate;
            return {ok:true,status:result.status,payload:result.payload,code:candidate};
        }
        last=result;
        if(Number(result.status)!==404){
            return {ok:false,status:result.status,payload:result.payload,message:result.message};
        }
        if(record.failed.indexOf(candidate)<0)record.failed.push(candidate);
    }
    return {ok:false,status:Number(last.status)||404,payload:last.payload,
        message:last.message||('Ошибка сервера ('+(Number(last.status)||404)+')')};
}

/* Один запрос на (вопрос, период), сколько бы блоков его ни попросили:
   карточка и модальное окно делят кэш и обещание. */
let __hdQdynPending={};
async function hdQdynEnsureDays(templateId,code,days,force){
    const keys=hdQdynKeys(code);
    if(!templateId||!keys.length)return null;
    const record=hdQdynRecord(templateId,code);
    const existing=record.byDays[days];
    if(!force&&existing&&existing.status!=='error')return existing;
    const pendingKey=String(templateId)+'|'+keys.join(',')+'|'+days;
    if(__hdQdynPending[pendingKey])return __hdQdynPending[pendingKey];
    /* Повтор после ошибки заново перебирает всех кандидатов: сервер мог
       обновиться, а старый 404 — уже не приговор. */
    if(force)record.failed=[];
    const task=(async()=>{
        const entry={status:'loading'};
        record.byDays[days]=entry;
        hdQdynRepaintFor(templateId,code);
        const result=await hdQdynRequest(templateId,keys,days,record);
        /* Ответ пришёл, когда блок уже перерисован другим состоянием экрана. */
        if(record.byDays[days]!==entry)return record.byDays[days];
        if(result.ok){
            entry.status='ready';
            entry.data=result.payload||null;
            entry.code=result.code||'';
        }else{
            /* Для пользователя 404/503/сеть — одна ситуация «данных за период
               нет»: текст одинаковый, а «Повторить» рядом позволяет попробовать
               снова. От пустого ответа ошибку отличает кнопка и data-атрибут. */
            entry.status='error';
            entry.statusCode=Number(result.status)||0;
            entry.message=hdQdynEmptyText();
            entry.detail=result.message||'';
        }
        return entry;
    })();
    __hdQdynPending[pendingKey]=task;
    try{
        return await task;
    }finally{
        if(__hdQdynPending[pendingKey]===task)delete __hdQdynPending[pendingKey];
        hdQdynRepaintFor(templateId,code);
        if(__hdQdynModal)hdQdynModalPaint();
    }
}

function hdQdynLoad(container,templateId,code,kind,days,force){
    const keys=hdQdynKeys(code);
    if(!templateId||!keys.length)return null;
    return hdQdynEnsureDays(templateId,code,days,force).catch(error=>{
        if(typeof console!=='undefined'&&console.warn)console.warn('[hd] подавленное исключение',error);
        return null;
    });
}

/* Есть ли в ответе хоть одно настоящее число: пустой эндпоинт не должен
   превращаться в нулевую линию. */
function hdQdynHasData(data){
    if(!data||typeof data!=='object')return false;
    const buckets=Array.isArray(data.buckets)?data.buckets:[];
    const series=Array.isArray(data.series)?data.series:[];
    const bucketData=buckets.some(bucket=>{
        if(!bucket||typeof bucket!=='object')return false;
        if(Number(bucket.answers)>0)return true;
        return bucket.average!==null&&bucket.average!==undefined&&bucket.average!==''&&isFinite(Number(bucket.average));
    });
    const seriesData=series.some(item=>{
        const points=item&&Array.isArray(item.points)?item.points:[];
        return points.some(point=>Number(point&&point.count)>0);
    });
    return bucketData||seriesData;
}

/* ── Модальное окно графика (v290) ───────────────────────────────────
 * Тот же график крупно по центру: 900×420 на десктопе, 92vw×60vh на
 * телефоне. Внутри — заголовок вопроса, переключатель 7/30 (свой, карточку
 * не трогает), легенда и подсказки <title> при наведении. Закрытие:
 * крестик, клик мимо окна, Esc. role=dialog + aria-modal, фокус-трап,
 * возврат фокуса на график. Данные берутся из того же кэша, поэтому
 * открытие не делает лишнего запроса. */
let __hdQdynModal=null;
let __hdQdynModalKeyHandler=null;
let __hdQdynResizeTimer=0;

function hdQdynModalQuestion(container){
    const block=container&&container.closest?container.closest('[data-hd-question]'):null;
    const title=block&&block.querySelector?block.querySelector('.hd-question-head h4'):null;
    return title?String(title.textContent||'').trim():'';
}
function hdQdynModalFocusables(root){
    return [].slice.call(root.querySelectorAll('button,[href],input,select,textarea,[tabindex]:not([tabindex="-1"])'))
        .filter(node=>!node.disabled&&node.getAttribute('aria-hidden')!=='true'&&node.offsetParent!==null);
}
function hdQdynModalClose(){
    const state=__hdQdynModal;
    if(__hdQdynModalKeyHandler){
        document.removeEventListener('keydown',__hdQdynModalKeyHandler);
        __hdQdynModalKeyHandler=null;
    }
    if(state&&state.root&&state.root.parentNode)state.root.parentNode.removeChild(state.root);
    __hdQdynModal=null;
    document.documentElement.classList.remove('hd-qdyn-modal-open');
    const back=state&&state.trigger;
    if(back&&back.isConnected&&typeof back.focus==='function'){
        try{back.focus()}catch(error){/* элемент перерисован — не страшно */}
    }
}
function hdQdynModalPaint(){
    const state=__hdQdynModal;
    if(!state||!state.root||!state.root.isConnected)return;
    [].slice.call(state.root.querySelectorAll('[data-hd-qdyn-modal-days]')).forEach(button=>{
        button.setAttribute('aria-pressed',
            Number(button.getAttribute('data-hd-qdyn-modal-days'))===state.days?'true':'false');
    });
    const holder=state.root.querySelector('[data-hd-qdyn-modal-body]');
    if(!holder)return;
    if(!state.templateId||!hdQdynKeys(state.code).length){
        holder.innerHTML=hdQdynStateHtml(hdQdynEmptyText(),'','','empty');
        return;
    }
    const record=hdQdynRecord(state.templateId,state.code);
    const entry=record.byDays[state.days];
    if(!entry||entry.status==='loading'){
        holder.innerHTML='<div aria-busy="true" class="hd-qdyn-skeleton"><i></i><i></i><i></i></div>';
        return;
    }
    if(entry.status==='error'){
        holder.innerHTML=hdQdynStateHtml(entry.message||hdQdynText('Не удалось загрузить динамику','Could not load dynamics'),
            'is-error',hdQdynText('Повторить','Retry'),'error');
        const retry=holder.querySelector('[data-hd-qdyn-retry]');
        if(retry)retry.addEventListener('click',()=>hdQdynModalLoad(true));
        return;
    }
    if(!hdQdynHasData(entry.data)){
        holder.innerHTML=hdQdynStateHtml(hdQdynEmptyText(),'','','empty');
        return;
    }
    hdQdynRenderInto(holder,size=>hdQdynChartHtml(entry.data,state.kind,size,{openable:false}));
}
async function hdQdynModalLoad(force){
    const state=__hdQdynModal;
    if(!state)return;
    hdQdynModalPaint();
    const record=hdQdynRecord(state.templateId,state.code);
    const entry=record.byDays[state.days];
    if(!force&&entry&&entry.status!=='error')return;
    await hdQdynEnsureDays(state.templateId,state.code,state.days,force);
    if(__hdQdynModal!==state)return;
    hdQdynModalPaint();
}
function hdQdynOpenModal(container,templateId,code,kind){
    if(!templateId||!hdQdynKeys(code).length)return;
    hdQdynModalClose();
    const record=hdQdynRecord(templateId,code);
    const title=hdQdynModalQuestion(container)||hdQdynText('Динамика ответов','Answer dynamics');
    const state={
        root:null,
        templateId:templateId,
        code:code,
        kind:kind,
        days:record.days,
        trigger:container&&container.querySelector?container.querySelector('[data-hd-qdyn-open]'):null
    };
    const overlay=document.createElement('div');
    overlay.className='modal-backdrop open hd-qdyn-modal';
    overlay.setAttribute('data-hd-qdyn-modal','');
    overlay.innerHTML='<div aria-label="'+escapeHtml(title)+'" aria-labelledby="hd-qdyn-modal-title" '
        +'aria-modal="true" class="hd-qdyn-modal-panel" role="dialog">'
        +'<header class="hd-qdyn-modal-head">'
        +'<div class="hd-qdyn-modal-title">'
        +'<span class="hd-qdyn-modal-eyebrow">'+escapeHtml(hdQdynText('ДИНАМИКА','DYNAMICS'))+'</span>'
        +'<h3 id="hd-qdyn-modal-title">'+escapeHtml(title)+'</h3>'
        +'</div>'
        +'<div class="hd-qdyn-modal-tools">'
        +'<div class="hd-qdyn-switch" role="group" aria-label="'
        +escapeHtml(hdQdynText('Период динамики','Dynamics period'))+'">'
        +HD_QDYN_DAYS.map(days=>'<button aria-pressed="'+(days===state.days?'true':'false')
            +'" data-hd-qdyn-modal-days="'+days+'" type="button">'
            +escapeHtml(days===7?hdQdynText('Неделя','Week'):hdQdynText('Месяц','Month'))+'</button>').join('')
        +'</div>'
        +'<button class="hd-qdyn-modal-close" data-hd-qdyn-modal-close type="button" aria-label="'
        +escapeHtml(hdQdynText('Закрыть','Close'))+'" title="'
        +escapeHtml(hdQdynText('Закрыть','Close'))+'">×</button>'
        +'</div></header>'
        +'<div class="hd-qdyn-modal-body" data-hd-qdyn-modal-body></div>'
        +'</div>';
    document.body.appendChild(overlay);
    state.root=overlay;
    __hdQdynModal=state;
    document.documentElement.classList.add('hd-qdyn-modal-open');
    [].slice.call(overlay.querySelectorAll('[data-hd-qdyn-modal-close]')).forEach(button=>{
        button.addEventListener('click',()=>hdQdynModalClose());
    });
    overlay.addEventListener('click',event=>{if(event.target===overlay)hdQdynModalClose()});
    [].slice.call(overlay.querySelectorAll('[data-hd-qdyn-modal-days]')).forEach(button=>{
        button.addEventListener('click',()=>{
            const current=__hdQdynModal;
            if(!current)return;
            const days=Number(button.getAttribute('data-hd-qdyn-modal-days'))||HD_QDYN_DEFAULT_DAYS;
            if(days===current.days)return;
            current.days=days;
            const currentRecord=hdQdynRecord(current.templateId,current.code);
            const entry=currentRecord.byDays[days];
            hdQdynModalLoad(!entry);
        });
    });
    __hdQdynModalKeyHandler=event=>{
        if(!__hdQdynModal)return;
        if(event.key==='Escape'){
            event.preventDefault();
            hdQdynModalClose();
            return;
        }
        if(event.key!=='Tab')return;
        const panel=__hdQdynModal.root&&__hdQdynModal.root.querySelector('.hd-qdyn-modal-panel');
        if(!panel)return;
        const items=hdQdynModalFocusables(panel);
        if(!items.length){
            event.preventDefault();
            return;
        }
        const first=items[0],last=items[items.length-1];
        const active=document.activeElement;
        if(event.shiftKey){
            if(active===first||!panel.contains(active)){
                event.preventDefault();
                last.focus();
            }
        }else if(active===last||!panel.contains(active)){
            event.preventDefault();
            first.focus();
        }
    };
    document.addEventListener('keydown',__hdQdynModalKeyHandler);
    hdQdynModalPaint();
    const fresh=hdQdynRecord(templateId,code);
    if(!fresh.byDays[state.days])hdQdynModalLoad(false);
    const close=overlay.querySelector('[data-hd-qdyn-modal-close]');
    if(close&&typeof close.focus==='function')close.focus();
}

/* Изменение размера окна: пересчитать графики (viewBox меряется по месту). */
function hdQdynOnResize(){
    if(__hdQdynResizeTimer)clearTimeout(__hdQdynResizeTimer);
    __hdQdynResizeTimer=setTimeout(()=>{
        __hdQdynResizeTimer=0;
        hdQdynRepaintMounted();
        if(__hdQdynModal)hdQdynModalPaint();
    },140);
}
if(typeof window!=='undefined'&&window&&typeof window.addEventListener==='function'){
    window.addEventListener('resize',hdQdynOnResize);
    window.addEventListener('orientationchange',hdQdynOnResize);
}

/* ── v288 / v297 / v298: «ИИ-анализ» по пациенту ───────────────────────
 * v297: разбор один и общий на пациента — кнопка «✦ ИИ-анализ» стоит в шапке
 * карточки (ряд действий) и вызывает
 * POST /api/analytics/patients/{patientId}/ai-analysis (clinician): сервер
 * собирает все опросы пациента. Кнопки «Анализ от ИИ» на экране опроса
 * больше нет, поэтому survey-эндпоинт отсюда не вызывается. Кнопка видна
 * только врачу/суперадмину и только при серверной сессии. Один клик — ровно
 * один POST; автоматических вызовов нет: анализ стоит денег и времени.
 * v298: кнопку показывает только основная страница карточки («Сводка» /
 * «Заметки») — см. hdPatientSyncActions в js/app-auth-and-roles.js.
 *
 * Ответ v298: {dataSufficiency{score,level,answers,passages,surveys,
 * daysWithData,periodDays,reasons[]}, overview, facts[], hypotheses[],
 * caveats[], sources[{title,note}]} — плюс прежние summary/dynamics/
 * patterns[]/correlations[]/caveats[] и markdown. Окно показывает «Данные для
 * анализа» (кольцо score и счётчики), «Общую картину», «Конкретные факты»,
 * «Гипотезы», «Ограничения» и «Использованную литературу». Если новых полей
 * нет — рисуются прежние секции (совместимость с v288–v297).
 *
 * Состояния: загрузка (скелет), ошибка — 503 «ИИ не настроен», 403 «Нет
 * доступа», сеть/сервер — с «Повторить», пусто — «ИИ не вернул текст».
 * Данные на сервере агрегированы, ПДн не отправляются; результат — подсказка,
 * а не диагноз (предупреждение в подвале панели).
 */
let __hdAiPanel=null;
let __hdAiKeyHandler=null;

/* Кому видна кнопка: врачу (кабинет аналитика) и суперадмину. Экран опроса
   живёт в кабинете врача, поэтому автор опроса (роль creator) сюда и так не
   попадает; пациент и анонимный посетитель кнопку не видят. Сервер
   дополнительно требует роль врача и отвечает 403, если её нет. */
function hdAiAnalysisAllowed(){
    if(typeof hdServerSession!=='function'||!hdServerSession())return false;
    let role='';
    try{
        const auth=JSON.parse(sessionStorage.getItem('healthdiary_auth_v1')||'null');
        if(auth&&auth.role)role=String(auth.role);
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
    if(!role)role=String(sessionStorage.getItem('healthdiary_login_role')||'');
    return role==='analytics'||role==='superadmin';
}
function hdAiText(ru,en){return hdLang()==='en'?en:ru}

function hdAiClose(){
    if(__hdAiKeyHandler){document.removeEventListener('keydown',__hdAiKeyHandler);__hdAiKeyHandler=null}
    if(__hdAiPanel){__hdAiPanel.remove();__hdAiPanel=null}
}

/* ── v289: ответ ИИ → поля панели, даже если модель прислала JSON строкой
 * Модель обязана отвечать JSON-объектом, но иногда возвращает его как
 * строку — внутри summary/markdown лежит `{"summary":"…","patterns":[…]}`
 * (иногда ещё и в ```json-ограждении). Сервер такой ответ не разбирает, и в
 * панель приходит сырой JSON: «Сводка { "summary": … }». Здесь ответ
 * нормализуется: строка-JSON разворачивается, вложенные поля добирают
 * секции, а если разобрать не удалось — текст показывается без кавычек,
 * ключей и фигурных скобок. Сырые `{`, `"summary":` в UI не попадают. */
const HD_AI_KEY_NAMES=['summary','dynamics','patterns','correlations','caveats','markdown',
    'generatedAt','model','title','label','name','pattern','text','note','value','detail','description',
    /* v298: поля нового ответа — их тоже нельзя печатать как «значения». */
    'overview','facts','hypotheses','sources','dataSufficiency','score','level','answers','passages',
    'surveys','daysWithData','periodDays','reasons'];

function hdAiUnfence(value){
    let text=String(value==null?'':value).replace(/\r\n/g,'\n').trim();
    const fenced=/^```[a-z]*\s*\n?([\s\S]*?)\n?```$/i.exec(text);
    if(fenced)text=fenced[1].trim();
    return text;
}
function hdAiLooksStructured(text){
    const value=hdAiUnfence(text);
    if(value.length<2)return false;
    const first=value.charAt(0),last=value.charAt(value.length-1);
    return (first==='{'&&last==='}')||(first==='['&&last===']');
}
/* Похоже на JSON, даже если скобки не сошлись: есть `{` и ключ вида
   `"summary":`. Нужно для битых ответов модели — их тоже нельзя печатать
   сырыми. */
function hdAiLooksJsonish(text){
    const value=hdAiUnfence(text);
    return value.indexOf('{')>=0&&/"[a-zA-Z_][\w-]*"\s*:/.test(value);
}
function hdAiUnescape(value){
    return String(value==null?'':value)
        .replace(/\\u([0-9a-fA-F]{4})/g,(all,hex)=>String.fromCharCode(parseInt(hex,16)))
        .replace(/\\n/g,'\n').replace(/\\r/g,'').replace(/\\t/g,'\t')
        .replace(/\\"/g,'"').replace(/\\\\/g,'\\');
}
/* Первый разбираемый JSON-объект/массив: целиком, затем подстрока от первой
   `{`/`[` до последней `}`/`]` (модель любит обрамлять ответ прозой). */
function hdAiParseStructured(value){
    const text=hdAiUnfence(value);
    if(!text)return null;
    const attempts=[text];
    const firstBrace=text.indexOf('{'),lastBrace=text.lastIndexOf('}');
    if(firstBrace>=0&&lastBrace>firstBrace)attempts.push(text.slice(firstBrace,lastBrace+1));
    const firstBracket=text.indexOf('['),lastBracket=text.lastIndexOf(']');
    if(firstBracket>=0&&lastBracket>firstBracket)attempts.push(text.slice(firstBracket,lastBracket+1));
    for(let index=0;index<attempts.length;index+=1){
        const candidate=attempts[index];
        try{
            const parsed=JSON.parse(candidate);
            if(parsed&&typeof parsed==='object')return parsed;
        }catch(error){
            try{
                /* Частая беда модели — висячая запятая перед `}`/`]`. */
                const repaired=JSON.parse(candidate.replace(/,\s*([}\]])/g,'$1'));
                if(repaired&&typeof repaired==='object')return repaired;
            }catch(ignored){/* это не JSON — ниже обычный текст */}
        }
    }
    return null;
}
/* Последний рубеж: из неразобранного JSON-текста вытащить значения строк и
   не печатать ключи/скобки. Если строк нет — хотя бы убрать структурные
   символы, оставив читаемый текст. */
function hdAiStripJson(value){
    const source=hdAiUnfence(value);
    const values=[];
    const re=/"((?:[^"\\]|\\.)*)"/g;
    let match;
    while((match=re.exec(source))){
        const item=hdAiUnescape(match[1]).trim();
        if(!item||HD_AI_KEY_NAMES.indexOf(item)>=0)continue;
        values.push(item);
    }
    if(values.length)return values.join(' · ');
    return source.replace(/[{}[\]]/g,' ').replace(/\\n/g,'\n').replace(/\s{2,}/g,' ').trim();
}
/* Безопасный текст для секций и списков: JSON разворачивается, кавычки и
   экранирование снимаются. depth не даёт зациклиться на самовложенном JSON. */
function hdAiPlainText(value,depth){
    const level=Number(depth)||0;
    const text=hdAiUnfence(value);
    if(!text)return '';
    if(level<4&&(hdAiLooksStructured(text)||hdAiLooksJsonish(text))){
        const parsed=hdAiParseStructured(text);
        if(parsed){
            const nested=hdAiReadReport(parsed,level+1);
            if(nested){
                const primary=nested.overview||nested.summary||nested.dynamics||nested.markdown;
                if(primary)return primary;
                const items=[].concat(nested.facts,nested.patterns,nested.correlations,
                    nested.hypotheses,nested.caveats);
                if(items.length)return items.map(hdAiItemText).join('\n');
            }
        }
        return hdAiStripJson(text);
    }
    return hdAiUnescape(text);
}
/* Осмысленный текст: пустота, пробелы и голая пунктуация («.», «—», «…»,
   «,,,») ответом не считаются. Модель иногда возвращает именно это, и
   печатать пунктуацию вместо разбора нельзя (v290). */
function hdAiMeaningful(value){
    const text=String(value==null?'':value).trim();
    if(!text)return false;
    const meaningful=text.replace(/[^0-9A-Za-zА-Яа-яЁё\u0400-\u04FF]/g,'');
    return meaningful.length>1;
}
/* Строка ответа → безопасный текст; объекты и массивы сюда не пускаем, иначе
   в панели появится «[object Object]». */
function hdAiTextValue(value,depth){
    if(typeof value!=='string'&&typeof value!=='number')return '';
    return hdAiPlainText(value,depth);
}
function hdAiItemText(item){
    if(item==null)return '';
    if(typeof item==='string'||typeof item==='number')return hdAiPlainText(item,1);
    if(typeof item==='object'&&!Array.isArray(item)){
        const title=hdAiPlainText(item.title||item.label||item.name||item.pattern||item.text||'',1);
        const note=hdAiPlainText(item.note||item.detail||item.description||item.value||'',1);
        return [title,note].filter(Boolean).join(' — ');
    }
    return '';
}
/* Список строк: объекты сохраняем, чтобы hdAiListItem показал «заголовок +
   пояснение»; строки-массивы разворачиваем. */
function hdAiStringList(items,depth){
    const level=Number(depth)||0;
    const list=[];
    (Array.isArray(items)?items:[]).forEach(item=>{
        if(item==null)return;
        if(typeof item==='number'){
            list.push(String(item));
            return;
        }
        if(typeof item==='string'){
            if(level<3&&hdAiLooksStructured(item)){
                const parsed=hdAiParseStructured(item);
                if(Array.isArray(parsed)){
                    hdAiStringList(parsed,level+1).forEach(value=>list.push(value));
                    return;
                }
                if(parsed){
                    list.push(parsed);
                    return;
                }
            }
            const text=hdAiPlainText(item,level+1);
            if(text)list.push(text);
            return;
        }
        if(typeof item==='object')list.push(item);
    });
    return list;
}
/* ── v298: «Данные для анализа» — паспорт данных и кольцо score ─────────
 * Сервер отдаёт dataSufficiency{score 0–100, level low|medium|high, answers,
 * passages, surveys, daysWithData, periodDays, reasons[]}. Score — прогресс
 * кольца, level — цвет (мало — янтарь, средне — синий, много — зелёный).
 * Если level нет, он выводится из score; если нет и score — блока нет.
 * Числа принимаются и строками («7»), и пустыми значениями: пустое — не 0.
 */
const HD_AI_LEVEL_WORDS={
    low:'low',small:'low',little:'low',poor:'low',few:'low',
    small_amount:'low','мало':'low','низкий':'low','низкая':'low','небольшой':'low','мало_данных':'low',
    medium:'mid',moderate:'mid',mid:'mid',average:'mid',
    'средне':'mid','средний':'mid','средняя':'mid','умеренный':'mid',
    high:'high',large:'high',much:'high',rich:'high',enough:'high',
    'много':'high','высокий':'high','высокая':'high','большой':'high'
};
function hdAiSuffNumber(value){
    if(value==null||value==='')return null;
    if(typeof value==='number')return Number.isFinite(value)?value:null;
    const text=String(value).replace(/[\s\u00A0]/g,'').replace(',','.');
    const match=/^-?\d+(?:\.\d+)?/.exec(text);
    if(!match)return null;
    const number=Number(match[0]);
    return Number.isFinite(number)?number:null;
}
/* Русское склонение по числу: 1 ответ, 2 ответа, 5 ответов. */
function hdAiPlural(value,one,few,many){
    const abs=Math.abs(Math.round(value))%100;
    const last=abs%10;
    if(abs>10&&abs<20)return many;
    if(last===1)return one;
    if(last>=2&&last<=4)return few;
    return many;
}
/* «12 ответов» / «12 answers»; en — [единственное, множественное]. */
function hdAiCount(value,ru,en){
    const number=Math.round(Number(value)||0);
    const isEn=typeof hdLang==='function'&&hdLang()==='en';
    if(isEn)return number+' '+(number===1?en[0]:en[1]);
    return number+' '+hdAiPlural(number,ru[0],ru[1],ru[2]);
}
function hdAiReadLevel(raw,score){
    const key=String(raw==null?'':raw).trim().toLowerCase().replace(/[^a-zа-яё0-9_]/g,'');
    if(key&&HD_AI_LEVEL_WORDS[key])return HD_AI_LEVEL_WORDS[key];
    if(score==null)return '';
    if(score<40)return 'low';
    if(score<70)return 'mid';
    return 'high';
}
/* Паспорт данных → {score,level,answers,passages,surveys,daysWithData,
   periodDays,reasons[]} либо null, если полей нет вовсе (тогда окно рисуется
   по старому формату). */
function hdAiReadSufficiency(raw,depth){
    if(!raw||typeof raw!=='object'||Array.isArray(raw))return null;
    const level=Number(depth)||0;
    let score=hdAiSuffNumber(raw.score);
    if(score!=null)score=Math.max(0,Math.min(100,score));
    const reasons=(Array.isArray(raw.reasons)?hdAiStringList(raw.reasons,level+1):[])
        .map(hdAiItemText).filter(Boolean);
    const sufficiency={
        score:score==null?null:Math.round(score),
        level:hdAiReadLevel(raw.level,score),
        answers:hdAiSuffNumber(raw.answers),
        passages:hdAiSuffNumber(raw.passages),
        surveys:hdAiSuffNumber(raw.surveys),
        daysWithData:hdAiSuffNumber(raw.daysWithData),
        periodDays:hdAiSuffNumber(raw.periodDays),
        reasons
    };
    const anyNumber=sufficiency.answers!=null||sufficiency.passages!=null
        ||sufficiency.surveys!=null||sufficiency.daysWithData!=null||sufficiency.periodDays!=null;
    if(!anyNumber&&sufficiency.score==null&&!sufficiency.level&&!reasons.length)return null;
    return sufficiency;
}
/* Кольцо: SVG-окружность с прогрессом score и числом в центре. Цвет задаёт
   CSS по классу уровня (is-low / is-mid / is-high), текст — по AA. */
function hdAiRingHtml(score,levelText){
    const radius=33;
    const length=2*Math.PI*radius;
    const pct=Math.max(0,Math.min(100,Number(score)||0));
    const offset=length*(1-pct/100);
    const label=hdAiText('Данные для анализа','Data for the analysis')+': '+Math.round(pct)+' / 100'
        +(levelText?'. '+levelText:'');
    return '<div aria-label="'+escapeHtml(label)+'" class="hd-ai-ring" role="img">'
        +'<svg aria-hidden="true" focusable="false" viewBox="0 0 80 80">'
        +'<circle class="hd-ai-ring-track" cx="40" cy="40" r="'+radius+'"></circle>'
        +'<circle class="hd-ai-ring-bar" cx="40" cy="40" r="'+radius+'"'
        +' stroke-dasharray="'+length.toFixed(2)+'" stroke-dashoffset="'+offset.toFixed(2)+'"'
        +' transform="rotate(-90 40 40)"></circle>'
        +'</svg>'
        +'<span aria-hidden="true" class="hd-ai-ring-num">'
        +'<b class="hd-ai-ring-score">'+Math.round(pct)+'</b>'
        +'<small class="hd-ai-ring-cap">'+escapeHtml(hdAiText('из 100','of 100'))+'</small>'
        +'</span></div>';
}
function hdAiLevelText(level){
    if(level==='low')return hdAiText('Объём данных: небольшой','Data volume: small');
    if(level==='mid')return hdAiText('Объём данных: умеренный','Data volume: moderate');
    if(level==='high')return hdAiText('Объём данных: большой','Data volume: large');
    return '';
}
function hdAiStatsLine(sufficiency){
    const parts=[];
    if(sufficiency.answers!=null)parts.push(hdAiCount(sufficiency.answers,
        ['ответ','ответа','ответов'],['answer','answers']));
    if(sufficiency.passages!=null)parts.push(hdAiCount(sufficiency.passages,
        ['прохождение','прохождения','прохождений'],['passage','passages']));
    if(sufficiency.surveys!=null)parts.push(hdAiCount(sufficiency.surveys,
        ['опрос','опроса','опросов'],['survey','surveys']));
    if(sufficiency.daysWithData!=null)parts.push(hdAiCount(sufficiency.daysWithData,
        ['день с данными','дня с данными','дней с данными'],['day with data','days with data']));
    if(sufficiency.periodDays!=null)parts.push(hdAiText('период','period')+' '
        +hdAiCount(sufficiency.periodDays,['день','дня','дней'],['day','days']));
    return parts.join(' · ');
}
/* Секция «Данные для анализа»: кольцо + счётчики + уровень; при низком
   уровне — пояснение из reasons (умеренный/большой тоже объясняются, если
   сервер прислал причины). */
function hdAiSufficiencyHtml(sufficiency){
    if(!sufficiency)return '';
    const level=sufficiency.level||'';
    const levelText=hdAiLevelText(level);
    const stats=hdAiStatsLine(sufficiency);
    let body='<div class="hd-ai-suff-top">'
        +(sufficiency.score!=null?hdAiRingHtml(sufficiency.score,levelText):'')
        +'<div class="hd-ai-suff-copy">'
        +(stats?'<p class="hd-ai-suff-stats">'+escapeHtml(stats)+'</p>':'')
        +(levelText?'<p class="hd-ai-suff-level">'+escapeHtml(levelText)+'</p>':'')
        +'</div></div>';
    if(sufficiency.reasons.length){
        const lead=level==='low'
            ?hdAiText('Данных пока мало — разбор осторожный:','There is not much data yet — treat the review with care:')
            :hdAiText('Что учтено в оценке данных:','What the data score accounts for:');
        body+='<div class="hd-ai-suff-reasons"><p>'+escapeHtml(lead)+'</p><ul>'
            +sufficiency.reasons.map(reason=>'<li>'+escapeHtml(reason)+'</li>').join('')+'</ul></div>';
    }
    const cls='hd-ai-suff'+(level==='low'?' is-low':(level==='mid'?' is-mid':(level==='high'?' is-high':'')));
    return '<section class="hd-ai-section '+cls+'"><h3>'
        +escapeHtml(hdAiText('Данные для анализа','Data for the analysis'))+'</h3>'+body+'</section>';
}
/* «Общая картина» — только текст: списки здесь не рисуются, даже если модель
   прислала строки с дефисами (абзацы по пустым строкам). */
function hdAiParagraphsHtml(value){
    const text=hdAiUnfence(value);
    if(!text||!hdAiMeaningful(text))return '';
    return text.split(/\n{2,}/).map(block=>block.trim()).filter(Boolean)
        .map(block=>'<p>'+escapeHtml(block.replace(/\s*\n\s*/g,' '))+'</p>').join('');
}
/* Числа в фактах подсвечиваются: «факт с числом» видно с первого взгляда.
   Разметки здесь ещё нет (текст экранирован), поэтому замена безопасна. */
function hdAiMarkNumbers(html){
    return String(html==null?'':html)
        .replace(/\d+(?:[.,]\d+)?/g,match=>'<span class="hd-ai-num">'+match+'</span>');
}
/* «Использованная литература»: title + note. Пусто — честная подпись, а не
   пустая секция. */
function hdAiSourcesHtml(items){
    const list=(Array.isArray(items)?items:[]).map(item=>{
        if(item==null)return '';
        if(typeof item==='string'||typeof item==='number'){
            const text=hdAiPlainText(item,1);
            return text?'<li><p class="hd-ai-source-title"><b>'+escapeHtml(text)+'</b></p></li>':'';
        }
        if(typeof item!=='object')return '';
        const title=hdAiPlainText(item.title||item.label||item.name||item.pattern||'',1);
        const note=hdAiPlainText(item.note||item.detail||item.description||item.text||item.value||'',1);
        if(!title&&!note)return '';
        return '<li>'
            +(title?'<p class="hd-ai-source-title"><b>'+escapeHtml(title)+'</b></p>':'')
            +(note?'<p class="hd-ai-source-note">'+escapeHtml(note)+'</p>':'')
            +'</li>';
    }).filter(Boolean);
    if(!list.length)return '<p class="hd-ai-empty">'
        +escapeHtml(hdAiText('Внешние источники не использовались','No external sources were used'))+'</p>';
    return '<ul class="hd-ai-list is-sources">'+list.join('')+'</ul>';
}
/* «Гипотезы» отличаются от фактов и подписью, и фоном: это предположения. */
function hdAiHypothesesHtml(items){
    const list=hdAiList(items,'is-hypotheses');
    if(!list)return '';
    return '<p class="hd-ai-sub">'
        +escapeHtml(hdAiText('Возможно — но не факт: эти объяснения требуют проверки.',
            'Possibly — but not a fact: these explanations need checking.'))+'</p>'+list;
}
/* Ответ сервера (объект, строка-JSON или вложенное поле) → нормальные поля
   панели. Неизвестные поля теряются, но ни одно из них не печатается
   сырым. */
function hdAiReadReport(payload,depth){
    const level=Number(depth)||0;
    if(level>4||payload==null)return null;
    let data=payload;
    if(typeof data==='string'){
        data=hdAiParseStructured(data);
        if(!data)return null;
    }
    if(Array.isArray(data)){
        return {overview:'',summary:'',dynamics:'',markdown:'',facts:hdAiStringList(data,level+1),
            patterns:[],correlations:[],hypotheses:[],caveats:[],sources:[],dataSufficiency:null};
    }
    if(typeof data!=='object')return null;
    const text={overview:'',summary:'',dynamics:'',markdown:''};
    const lists={facts:[],patterns:[],correlations:[],hypotheses:[],caveats:[],sources:[]};
    Object.keys(text).forEach(field=>{
        if(typeof data[field]==='string')text[field]=data[field];
    });
    Object.keys(lists).forEach(field=>{
        if(Array.isArray(data[field]))lists[field]=hdAiStringList(data[field],level+1);
    });
    let sufficiency=hdAiReadSufficiency(data.dataSufficiency,level+1);
    /* Строковое поле само может быть JSON: разворачиваем и добираем то,
       чего в ответе не было. */
    Object.keys(text).forEach(field=>{
        const value=text[field];
        if(!value||(!hdAiLooksStructured(value)&&!hdAiLooksJsonish(value)))return;
        const nested=hdAiReadReport(value,level+1);
        if(!nested)return;
        text[field]=nested.overview||nested.summary||nested.dynamics||nested.markdown||'';
        Object.keys(text).forEach(name=>{
            if(!text[name]&&nested[name])text[name]=nested[name];
        });
        Object.keys(lists).forEach(name=>{
            if(!lists[name].length&&nested[name].length)lists[name]=nested[name];
        });
        if(!sufficiency&&nested.dataSufficiency)sufficiency=nested.dataSufficiency;
    });
    const report={
        overview:hdAiTextValue(text.overview,level+1),
        summary:hdAiTextValue(text.summary,level+1),
        dynamics:hdAiTextValue(text.dynamics,level+1),
        markdown:hdAiTextValue(text.markdown,level+1),
        facts:lists.facts,
        patterns:lists.patterns,
        correlations:lists.correlations,
        hypotheses:lists.hypotheses,
        caveats:lists.caveats,
        sources:lists.sources,
        dataSufficiency:sufficiency
    };
    /* Markdown — тот же разбор другими словами: не дублируем сводку. */
    if(report.markdown&&report.summary&&report.markdown===report.summary)report.markdown='';
    /* Пустой или «пунктуационный» текст — не вывод ИИ: такие поля гасим,
       чтобы в панели не было секции из одних точек и запятых. */
    Object.keys(report).forEach(field=>{
        if(typeof report[field]==='string'&&!hdAiMeaningful(report[field]))report[field]='';
    });
    return report;
}

/* Экранированный текст с переносами: списки и абзацы без markdown-библиотеки. */
function hdAiTextHtml(value){
    const text=String(value==null?'':value).replace(/\r\n/g,'\n').trim();
    if(!text||!hdAiMeaningful(text))return '';
    const lines=text.split('\n');
    let html='';
    let list='';
    const flush=()=>{
        if(list){html+='<ul>'+list+'</ul>';list=''}
    };
    lines.forEach(line=>{
        const trimmed=line.trim();
        if(!trimmed){flush();return}
        const bullet=/^([-*•]|\d+[.)])\s+(.*)$/.exec(trimmed);
        if(bullet){
            list+='<li>'+escapeHtml(bullet[2])+'</li>';
            return;
        }
        flush();
        const heading=/^#{1,4}\s+(.*)$/.exec(trimmed);
        if(heading){
            html+='<h4 class="hd-ai-h">'+escapeHtml(heading[1])+'</h4>';
            return;
        }
        html+='<p>'+escapeHtml(trimmed)+'</p>';
    });
    flush();
    return html;
}

function hdAiListItem(item){
    if(item==null)return '';
    if(typeof item==='string'||typeof item==='number'){
        const text=hdAiPlainText(item,1);
        return text?hdAiTextHtml(text):'';
    }
    if(typeof item==='object'){
        if(Array.isArray(item))return hdAiTextHtml(hdAiStringList(item,1).map(hdAiItemText).join('\n'));
        const title=hdAiPlainText(item.title||item.label||item.name||item.pattern||item.text||'',1);
        const note=hdAiPlainText(item.note||item.detail||item.description||item.value||'',1);
        if(!title&&!note)return '';
        return (title?'<p><b>'+escapeHtml(title)+'</b></p>':'')+(note?hdAiTextHtml(note):'');
    }
    return '';
}
function hdAiList(items,className){
    const list=(Array.isArray(items)?items:[]).map(hdAiListItem).filter(Boolean);
    if(!list.length)return '';
    return '<ul class="hd-ai-list '+(className||'')+'">'
        +list.map(html=>'<li>'+html+'</li>').join('')+'</ul>';
}
function hdAiSection(title,html){
    if(!html)return '';
    return '<section class="hd-ai-section"><h3>'+escapeHtml(title)+'</h3>'+html+'</section>';
}

/* Секции прежнего формата (v288–v297): «Сводка / Динамика / Закономерности /
   Возможные связи / Ограничения». Нужны, пока сервер отдаёт только старые
   поля, и как «досыпка» ниже нового блока, если нового содержания почти нет.
   skipCaveats — «Ограничения» уже нарисованы новой секцией, не дублируем. */
function hdAiLegacySectionsHtml(report,skipCaveats){
    const caveats=skipCaveats?'':hdAiList(report.caveats,'is-caveats');
    return (report.summary?hdAiSection(hdAiText('Сводка','Summary'),hdAiTextHtml(report.summary)):'')
        +(report.dynamics?hdAiSection(hdAiText('Динамика','Dynamics'),hdAiTextHtml(report.dynamics)):'')
        +(report.patterns.length?hdAiSection(hdAiText('Закономерности','Patterns'),
            hdAiList(report.patterns)):'')
        +(report.correlations.length?hdAiSection(hdAiText('Возможные связи','Possible links'),
            hdAiList(report.correlations)):'')
        +(caveats?hdAiSection(hdAiText('Ограничения','Caveats'),caveats):'');
}

/* Ответ сервера → разметка панели. Новый формат (v298): «Данные для анализа»,
   «Общая картина», «Конкретные факты», «Гипотезы», «Ограничения»,
   «Использованная литература». Старый формат (есть только summary/patterns/
   correlations) рисуется как раньше. Пустой ответ — не «нет проблем», а
   честное «ИИ не вернул текст» (это проверяет вызывающий код). */
function hdAiReportHtml(payload){
    const report=hdAiReadReport(payload,0);
    if(!report)return '';
    /* Новый формат узнаём по его полям, а не по версии: summary и patterns
       сервер присылает и сейчас, поэтому их наличия мало. */
    const isNewFormat=!!(report.dataSufficiency||report.overview||report.facts.length
        ||report.hypotheses.length||report.sources.length);
    if(!isNewFormat){
        const legacy=hdAiLegacySectionsHtml(report,false);
        if(legacy)return legacy;
        if(report.markdown)return hdAiSection(hdAiText('Заключение','Conclusion'),hdAiTextHtml(report.markdown));
        return '';
    }
    let html=hdAiSufficiencyHtml(report.dataSufficiency);
    if(report.overview)html+=hdAiSection(hdAiText('Общая картина','Overall picture'),
        hdAiParagraphsHtml(report.overview));
    if(report.facts.length)html+=hdAiSection(hdAiText('Конкретные факты','Concrete facts'),
        hdAiMarkNumbers(hdAiList(report.facts,'is-facts')));
    if(report.hypotheses.length)html+=hdAiSection(hdAiText('Гипотезы','Hypotheses'),
        hdAiHypothesesHtml(report.hypotheses));
    if(report.caveats.length)html+=hdAiSection(hdAiText('Ограничения','Caveats'),
        hdAiList(report.caveats,'is-caveats'));
    html+=hdAiSection(hdAiText('Использованная литература','Sources used'),
        hdAiSourcesHtml(report.sources));
    /* Новые поля пришли, но содержания в них почти нет (например, только
       dataSufficiency): старые секции идут ниже, чтобы разбор не превратился
       в одно кольцо. «Ограничения» уже показаны — не повторяем. */
    if(!report.overview&&!report.facts.length&&!report.hypotheses.length){
        html+=hdAiLegacySectionsHtml(report,true);
        if(report.markdown)html+=hdAiSection(hdAiText('Заключение','Conclusion'),
            hdAiTextHtml(report.markdown));
    }
    return html;
}

function hdAiStateHtml(title,hint,retryLabel){
    return '<div class="hd-ai-state"><b>'+escapeHtml(title)+'</b>'
        +(hint?'<span>'+escapeHtml(hint)+'</span>':'')
        +(retryLabel?'<button class="hd-ai-retry" data-hd-ai-retry type="button">'
            +escapeHtml(retryLabel)+'</button>':'')+'</div>';
}

/* Подвал панели: «подсказка, не диагноз» + откуда взяты данные. v297: разбор
   общий на пациента, поэтому подпись говорит про все его опросы. */
function hdAiWarningHtml(){
    return '<p class="hd-ai-warning"><b>'+escapeHtml(hdAiText('Это подсказка, не диагноз.','This is a hint, not a diagnosis.'))
        +'</b> '+escapeHtml(hdAiText('Анализ построен по ответам всех опросов пациента: персональные данные на сервис ИИ не отправляются.',
            'The analysis is built from the answers of all the patient’s surveys: no personal data is sent to the AI service.'))+'</p>';
}

/* v297: запрос теперь один — по пациенту, поэтому адрес строится в
   hdOpenPatientAiAnalysis и передаётся готовым: «Повторить» повторяет ровно
   тот же адрес. */
async function hdAiLoad(url){
    /* Флаг «запрос уже идёт» живёт на самой панели: если её закрыли и открыли
       заново, новая панель не должна ждать ответа старой (иначе окно осталось
       бы пустым), а двойной клик по одной кнопке всё равно не даёт двух POST. */
    const panel=__hdAiPanel;
    const body=panel?panel.querySelector('[data-hd-ai-body]'):null;
    if(!body||!url||panel.__hdAiBusy)return;
    panel.__hdAiBusy=true;
    body.innerHTML='<div aria-busy="true" class="hd-ai-skeleton"><i></i><i></i><i></i><i></i><i></i></div>'
        +'<p class="hd-ai-status" role="status">'
        +escapeHtml(hdAiText('ИИ читает ответы пациента…','The AI is reading the patient’s answers…'))+'</p>';
    const result=await hdApiRequest('POST',url,undefined,{timeoutMs:30000});
    panel.__hdAiBusy=false;
    if(panel!==__hdAiPanel||body!==panel.querySelector('[data-hd-ai-body]'))return;
    const retry=()=>hdAiLoad(url);
    if(result.status===401){
        body.innerHTML=hdAiStateHtml(hdAiText('Нужен вход','Sign in required'),
            hdAiText('Сессия истекла — войдите заново и повторите анализ.','Your session expired — sign in again and repeat the analysis.'));
        return;
    }
    if(!result.ok){
        if(result.status===503){
            body.innerHTML=hdAiStateHtml(hdAiText('ИИ не настроен','The AI is not configured'),
                hdAiText('Серверный сервис анализа отключён или для него нет ключа. Обратитесь к администратору платформы.',
                    'The server-side analysis service is off or has no key. Contact the platform administrator.'),
                hdAiText('Повторить','Retry'));
        }else if(result.status===403){
            body.innerHTML=hdAiStateHtml(hdAiText('Нет доступа','No access'),
                hdAiText('ИИ-анализ доступен врачу, который ведёт этого пациента.',
                    'AI analysis is available to the doctor who leads this patient.'));
        }else if(result.status===404){
            /* Устаревший или чужой patientId — показываем сообщение сервера. */
            body.innerHTML=hdAiStateHtml(hdAiText('Нет данных для разбора','Nothing to analyse'),
                result.message||hdAiText('Сервер не нашёл пациента для разбора.',
                    'The server could not find the patient to analyse.'));
        }else if(result.offline){
            body.innerHTML=hdAiStateHtml(hdAiText('Сервер недоступен','The server is unreachable'),
                hdAiText('Проверьте подключение и повторите попытку.','Check the connection and try again.'),
                hdAiText('Повторить','Retry'));
        }else{
            body.innerHTML=hdAiStateHtml(hdAiText('Не удалось получить анализ','Could not get the analysis'),
                result.message||hdAiText('Сервер вернул ошибку.','The server returned an error.'),
                hdAiText('Повторить','Retry'));
        }
        const button=body.querySelector('[data-hd-ai-retry]');
        if(button)button.addEventListener('click',retry);
        return;
    }
    const html=hdAiReportHtml(result.payload);
    if(!html){
        /* Пустой ответ или пунктуация вместо текста: это не «нет проблем»,
           а неудачный разбор — так и пишем, с кнопкой повтора (v290). */
        body.innerHTML=hdAiStateHtml(hdAiText('Не удалось разобрать ответ ИИ — попробуйте ещё раз',
            'Could not parse the AI answer — try again'),
            hdAiText('Сервис вернул пустой ответ или только знаки препинания. Ответы опроса при этом не потеряны — их видно в динамике по вопросам.',
                'The service returned an empty answer or only punctuation. The survey answers are not lost — see the dynamics by question.'),
            hdAiText('Повторить','Retry'));
        const button=body.querySelector('[data-hd-ai-retry]');
        if(button)button.addEventListener('click',retry);
        return;
    }
    body.innerHTML=html;
    /* Заглушка «Короткий разбор ответов…» нужна только до ответа: когда
       секции уже показывают суть, она дублирует сводку (v289). */
    const lead=panel.querySelector('.preview-description');
    if(lead)lead.remove();
}

/* v297: открыть панель общего ИИ-анализа по пациенту. Ровно один POST: он
   уходит отсюда, повтор — только кнопкой «Повторить». Заголовок окна —
   «ИИ-анализ по пациенту: Имя Фамилия», под ним подпись «по всем опросам
   пациента», чтобы было видно, что разбор не про один опрос. */
function hdOpenPatientAiAnalysis(patientId,patientName){
    const pid=String(patientId||'').trim();
    if(!pid)return;
    if(!hdAiAnalysisAllowed()){
        hdToast(hdAiText('ИИ-анализ доступен врачу','AI analysis is available to a doctor'));
        return;
    }
    const who=String(patientName||'').trim();
    const heading=hdAiText('ИИ-анализ по пациенту','AI analysis for the patient')+(who?': '+who:'');
    const scope=hdAiText('по всем опросам пациента','across all the patient’s surveys');
    hdAiClose();
    const overlay=document.createElement('div');
    overlay.className='modal-backdrop open';
    overlay.setAttribute('data-hd-ai-dialog','');
    overlay.innerHTML='<div aria-label="'+escapeHtml(heading)+'" aria-modal="true" class="preview-modal hd-ai-modal" role="dialog">'
        +'<button class="modal-close" data-hd-ai-close title="Закрыть" type="button">×</button>'
        +'<div class="preview-brand"><span aria-hidden="true" class="preview-mark">✦</span>'
        +escapeHtml(hdAiText('ИИ-анализ','AI analysis'))+'</div>'
        +'<div class="preview-title" data-hd-ai-title>'+escapeHtml(heading)+'</div>'
        +'<p class="hd-ai-scope" data-hd-ai-scope>'+escapeHtml(scope)+'</p>'
        +'<p class="preview-description">'+escapeHtml(hdAiText('Короткий разбор всех опросов пациента: что видно в цифрах и на что стоит посмотреть.',
            'A short review of all the patient’s surveys: what the numbers show and what to look at.'))+'</p>'
        +'<div class="hd-ai-body" data-hd-ai-body></div>'
        +hdAiWarningHtml()
        +'<div class="hd-ai-actions"><button class="hd-cab-secondary" data-hd-ai-close type="button">'
        +escapeHtml(hdAiText('Закрыть','Close'))+'</button></div></div>';
    document.body.appendChild(overlay);
    __hdAiPanel=overlay;
    [].slice.call(overlay.querySelectorAll('[data-hd-ai-close]')).forEach(button=>{
        button.addEventListener('click',hdAiClose);
    });
    overlay.addEventListener('click',event=>{if(event.target===overlay)hdAiClose()});
    __hdAiKeyHandler=event=>{if(event.key==='Escape')hdAiClose()};
    document.addEventListener('keydown',__hdAiKeyHandler);
    hdAiLoad('/api/analytics/patients/'+encodeURIComponent(pid)+'/ai-analysis');
}
