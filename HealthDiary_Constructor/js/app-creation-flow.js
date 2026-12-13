/* HealthDiary module: Creation screen behavior, start flow and page/router bridges.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v23 interaction fixes ================= */

// Keep option inputs alive while typing: rerendering the whole properties panel
// on every keystroke was causing focus to jump after the first character.
function updateOption(i,value){
    const q=getSel();
    if(!q || !q.options) return;
    const old=q.options[i] ?? '';
    q.options[i]=value;
    rules.forEach(r=>{
        if(r.from===q.id && r.optionIndex===i) r.answer=value;
        else if(r.from===q.id && r.optionIndex==null && r.answer===old) r.answer=value;
    });
    const listItem=document.querySelector(`.question-item.active .q-text`);
    if(listItem) listItem.textContent=q.text;
    // Update only the canvas port label; do not rebuild the input itself.
    const node=document.querySelector(`.node[data-id="${q.id}"]`);
    if(node){
        const port=node.querySelector(`.port-dot[data-option-index="${i}"]`);
        const label=port?.previousElementSibling;
        if(label)label.textContent=value||'Вариант ответа';
    }
    scheduleSvg();
}

// Every connection created because a section was targeted is grouped together.
// Deleting the visible boundary connection removes its generated internal chain too.
function removeSectionGroup(groupId){
    if(!groupId)return;
    rules=rules.filter(r=>r.sectionGroupId!==groupId);
}
function rebuildGeneratedSectionSequences(){
    rules=rules.filter(r=>!r.generatedSectionSequence);
    const required=new Set();
    rules.forEach(r=>{
        if(r.sectionTargetId) required.add(Number(r.sectionTargetId));
        if(r.sectionSourceId) required.add(Number(r.sectionSourceId));
    });
    required.forEach(sid=>{
        const qs=questions.filter(q=>q.sectionId===sid);
        for(let i=0;i<qs.length-1;i++){
            const from=qs[i].id,to=qs[i+1].id;
            if(rules.some(r=>r.from===from&&r.to===to&&r.isFromTop))continue;
            if(graphHasPath(to,from,rules))continue;
            rules.push({id:nextRId++,from,to,answer:'',optionIndex:null,isFromTop:true,generatedSectionSequence:true});
        }
    });
}
function deleteRule(id){
    const rule=rules.find(r=>r.id===Number(id));
    if(!rule)return;
    const group=rule.sectionGroupId;
    rules=rules.filter(r=>r.id!==Number(id));
    if(group) removeSectionGroup(group);
    else if(rule.generatedSectionSequence){
        // Internal edges belong to the same logical section route. Remove the
        // remaining generated links for that section by rebuilding from live boundary links.
        rebuildGeneratedSectionSequences();
    }
    rebuildGeneratedSectionSequences();
    render();
}

// Render section with both a right-side output and a left-side input handle.
const __renderNodesV23=renderNodes;
renderNodes=function(){
    __renderNodesV23();
    document.querySelectorAll('.section-canvas-block').forEach(block=>{
        const sid=block.dataset.sectionId;
        if(!sid)return;
        if(!block.querySelector('.section-input-port')){
            const input=document.createElement('div');
            input.className='section-input-port';
            input.dataset.sectionId=sid;
            input.title='Вход в раздел';
            block.appendChild(input);
        }
    });
};

// Replace connection completion so section→section, question→section and
// section→question are all first-class operations.
document.removeEventListener?.('mouseup',finishConnection);
function finishConnection(e){
    document.removeEventListener('mousemove',onDragMove);
    document.removeEventListener('mouseup',finishConnection);
    if(!tempConnection)return;
    const el=document.elementFromPoint(e.clientX,e.clientY);
    const targetQuestion=el?.closest('.node');
    const targetSection=el?.closest('.section-canvas-block');
    if(targetQuestion){
        const toId=Number(targetQuestion.dataset.id);
        if(toId) connectFromTempV23(toId,null);
    }else if(targetSection){
        const sid=Number(targetSection.dataset.sectionId);
        if(sid) connectFromTempV23(null,sid);
    }
    tempConnection=null;
    render();
}
function connectFromTempV23(toQuestionId=null,toSectionId=null){
    const sourceSectionId=tempConnection?.fromSectionId || questions.find(q=>q.id===tempConnection?.fromId)?.sectionId || null;
    const sourceQuestionId=tempConnection?.fromId || lastQuestionIdInSection(sourceSectionId);
    if(!sourceQuestionId)return;

    if(toSectionId){
        if(Number(toSectionId)===Number(sourceSectionId)){showToast('Нельзя соединить раздел с самим собой');return}
        const targetQs=questions.filter(q=>q.sectionId===Number(toSectionId));
        if(!targetQs.length){showToast('В разделе пока нет вопросов');return}
        const targetFirst=targetQs[0].id;
        const sourceQs=questions.filter(q=>q.sectionId===Number(sourceSectionId));
        const sourceLast=sourceQs[sourceQs.length-1]?.id || sourceQuestionId;
        const group='sg_'+Date.now().toString(36)+'_'+Math.random().toString(36).slice(2,7);
        const edges=[];
        // If the source itself is a section, its internal order is generated too.
        if(tempConnection.isSectionSource){
            for(let i=0;i<sourceQs.length-1;i++)edges.push({from:sourceQs[i].id,to:sourceQs[i+1].id,generatedSectionSequence:true});
        }
        edges.push({from:sourceLast,to:targetFirst,sectionSourceId:tempConnection.isSectionSource?Number(sourceSectionId):null,sectionTargetId:Number(toSectionId)});
        for(let i=0;i<targetQs.length-1;i++)edges.push({from:targetQs[i].id,to:targetQs[i+1].id,generatedSectionSequence:true});

        let candidate=rules.slice();
        for(const e2 of edges){
            candidate=candidate.filter(r=>!(r.from===e2.from&&r.isFromTop));
            if(graphHasPath(e2.to,e2.from,candidate)){notifyCycle();return}
            candidate.push({...e2,id:0,isFromTop:true});
        }
        rules=rules.filter(r=>!edges.some(e2=>r.from===e2.from&&r.isFromTop));
        edges.forEach(e2=>rules.push({id:nextRId++,from:e2.from,to:e2.to,answer:'',optionIndex:null,isFromTop:true,sectionGroupId:group,sectionSourceId:e2.sectionSourceId||null,sectionTargetId:e2.sectionTargetId||null,generatedSectionSequence:!!e2.generatedSectionSequence}));
        return;
    }

    if(toQuestionId && Number(toQuestionId)!==Number(sourceQuestionId)){
        // A section source connects from its last question, while preserving the section marker.
        const ok=addRuleSafe(sourceQuestionId,tempConnection.answer||'',!!tempConnection.isFromTop&&!tempConnection.isSectionSource,Number(toQuestionId),tempConnection.optionIndex);
        if(ok){
            const r=rules.find(x=>x.from===Number(sourceQuestionId)&&x.to===Number(toQuestionId));
            if(r && tempConnection.isSectionSource)r.sectionSourceId=Number(sourceSectionId);
        }
    }
}

// v24: section connections are directional.
// LEFT section port = target/input only. RIGHT section port = source/output only.
document.addEventListener('mousedown',e=>{
    if(window.__hdCleanConnectionController)return;
    // Option ports are handled by the final v75 connection controller below.
    // Do not intercept them here: the old capture handler expected the hidden input dot.
    const isDot=e.target.classList.contains('port-dot');
    const isTop=e.target.classList.contains('port-out-top');
    const isSectionOut=e.target.classList.contains('section-connect-port');
    if(isDot)return;
    if(!isTop&&!isSectionOut)return;
    if(e.target.classList.contains('disabled'))return;
    const sectionId=isSectionOut?Number(e.target.dataset.sectionId):null;
    const fromId=isSectionOut?null:Number(e.target.dataset.id);
    tempConnection={
        fromId,
        fromSectionId:sectionId,
        answer:isTop||isSectionOut?'':(e.target.dataset.answer||''),
        optionIndex:(isTop||isSectionOut)?null:(e.target.dataset.optionIndex===''?null:Number(e.target.dataset.optionIndex)),
        x:0,y:0,
        isFromTop:isTop||isSectionOut,
        isSectionSource:isSectionOut
    };
    document.addEventListener('mousemove',onDragMove);
    document.addEventListener('mouseup',finishConnectionV24,true);
    e.preventDefault();e.stopImmediatePropagation();
},true);
function finishConnectionV24(e){
    document.removeEventListener('mousemove',onDragMove);
    document.removeEventListener('mouseup',finishConnectionV24,true);
    if(!tempConnection)return;
    const el=document.elementFromPoint(e.clientX,e.clientY);
    // A question accepts a connection only through its dedicated input point.
    const targetInput=el?.closest('.port-in');
    const targetSectionInput=el?.closest('.section-input-port');
    if(targetInput){
        const toId=Number(targetInput.dataset.id);
        if(toId) connectFromTempV23(toId,null);
    }else if(targetSectionInput){
        const sid=Number(targetSectionInput.dataset.sectionId);
        if(sid) connectFromTempV23(null,sid);
    }else{
        showToast('Отпустите стрелку на точке входа вопроса или раздела');
    }
    tempConnection=null;
    render();
}

// If a section-target connection is removed, internal links disappear with it.
// The generated chain is rebuilt only for sections that still have an external section link.
const __setRuleV23=setRule;
setRule=function(from,answer,isFromTop,to,optionIndex=null){
    const before=rules.find(r=>r.from===Number(from)&&r.isFromTop===!!isFromTop && (!isFromTop ? (r.optionIndex===optionIndex || r.answer===answer) : true));
    __setRuleV23(from,answer,isFromTop,to,optionIndex);
    if(!to && before?.sectionGroupId){removeSectionGroup(before.sectionGroupId);rebuildGeneratedSectionSequences();render()}
};



/* ================= v26 create-screen behavior ================= */
const __selectSurveyIconV26=selectSurveyIcon;
selectSurveyIcon=function(btn){
    __selectSurveyIconV26(btn);
    const preview=document.getElementById('startIconPreview');
    if(preview)preview.textContent=btn?.textContent?.trim()||'✦';
};
const __startBuilderV26=startBuilder;
startBuilder=function(){
    // Only the survey title is required. Every other creation field is intentionally optional.
    const title=document.getElementById('startTitle')?.value.trim();
    if(!title){showToast('Введите название опроса');document.getElementById('startTitle')?.focus();return;}
    return __startBuilderV26();
};

/* ================= v27 create flow =================
   The creation screen is intentionally permissive: only the title is required.
   Steps are now functional instead of decorative.
*/
window.selectRespondentChip=function(button){
    let value=typeof button==='string'?button:(button?.dataset?.value==='clinician'?'clinician':'patient');
    value=value==='clinician'?'clinician':'patient';
    const target=typeof button==='string'?document.querySelector(`#respondentToggle button[data-value="${value}"]`):button;
    document.querySelectorAll('#respondentToggle button').forEach(item=>item.classList.toggle('active',item===target));
    const input=document.getElementById('startRespondent');
    if(input)input.value=value;
};

/* v241: в блоке «Условия назначения» остались только два варианта — те же
 * уровни доступа, что в конструкторе (HD_ACCESS_LEVELS: public/closed).
 * Отдельного поля назначения (startAssignment) больше нет: переключатель
 * пишет в #startAccess — единственное значение, которое читают
 * collectCreateMetaV27/__collectCreateMetaV29 и панель «Доступ» конструктора. */
const HD_CREATE_ACCESS_LABELS={public:'Открытый (публичный)',closed:'Закрытый'};
const HD_CREATE_ACCESS_HINTS={
    public:'Виден всем в поиске: любой может добавить его себе. Опубликовать открытый опрос может только врач.',
    closed:'Виден только вам: другие открывают опрос по коду доступа или получают его по назначению.'
};
function hdCreateAccessText(text){return typeof hdT==='function'?hdT(text):text}
function hdCreateAccessSync(){
    const input=document.getElementById('startAccess');
    const level=hdNormalizeAccessLevel(input?.value||HD_ACCESS_DEFAULT);
    if(input)input.value=level;
    document.querySelectorAll('#startAccessToggle button').forEach(item=>item.classList.toggle('active',item.dataset.value===level));
    const summary=document.getElementById('startAccessSummary');
    if(summary)summary.textContent=hdCreateAccessText(HD_CREATE_ACCESS_LABELS[level]);
    const hint=document.getElementById('startAccessSummaryHint');
    if(hint)hint.textContent=hdCreateAccessText(HD_CREATE_ACCESS_HINTS[level]);
}
window.hdCreateAccessSync=hdCreateAccessSync;
window.selectAccessChip=function(button){
    const raw=typeof button==='string'?button:button?.dataset?.value;
    const input=document.getElementById('startAccess');
    if(input)input.value=hdNormalizeAccessLevel(raw);
    hdCreateAccessSync();
};

function collectCreateMetaV27(){
    const title=document.getElementById('startTitle')?.value.trim()||'';
    const activeCat=document.querySelector('#categoryChips .chip.active');
    const schedule=window.startSchedule||{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'};
    return {
        title,
        respondent:document.getElementById('startRespondent')?.value==='clinician'?'clinician':'patient',
        type:document.getElementById('startType')?.value.trim()||'',
        category:document.getElementById('startCategory')?.value.trim()||(activeCat?.dataset.value||''),
        description:document.getElementById('startDescription')?.value.trim()||'',
        instruction:document.getElementById('startInstruction')?.value.trim()||'',
        author:document.getElementById('startAuthor')?.value.trim()||'',
        source:document.getElementById('startSource')?.value.trim()||'',
        language:document.getElementById('startLanguage')?.value||'ru',
        tags:(document.getElementById('startTags')?.value||'').split(',').map(tag=>tag.trim()).filter(Boolean),
        activeFrom:document.getElementById('startActiveFrom')?.value||'',
        activeUntil:document.getElementById('startActiveUntil')?.value||'',
        icon:window.startSurveyIcon||'leaf',
        access:hdNormalizeAccessLevel(document.getElementById('startAccess')?.value||HD_ACCESS_DEFAULT),
        schedule:JSON.parse(JSON.stringify(schedule)),
        /* v246: режим повторных прохождений — плоскими ключами meta, как ждёт
           сервер (SurveyRepeatSettings.fromMeta). Если настройку не открывали,
           ключей нет и сервер применяет значения по умолчанию. v252: там же
           период (repeatPeriod/repeatWeekday/repeatMonthDay). */
        ...(typeof hdRepeatMetaPatch==='function'?hdRepeatMetaPatch():{})
    };
}

function startBuilderV27(){
    const meta=collectCreateMetaV27();
    if(!meta.title){
        showToast('Введите название опроса — это единственное обязательное поле');
        const input=document.getElementById('startTitle');
        if(input){input.focus();input.scrollIntoView({behavior:'smooth',block:'center'});}
        createWizardStep(1);
        return false;
    }

    meta.schedule={...(meta.schedule||{}),activeFrom:meta.activeFrom,activeUntil:meta.activeUntil};
    surveyMeta=meta;
    currentSurveyId=null;
    questions=[];
    sections=[];
    rules=[];
    nextQId=1;
    nextSId=1;
    nextRId=1;
    selectedQuestionId=null;
    selectedSectionId=null;
    zoom=(typeof HD_BUILDER_DEFAULT_ZOOM==='number'?HD_BUILDER_DEFAULT_ZOOM:.67);
    gridEnabled=true;

    const titles=[...document.querySelectorAll('.start-section-input')]
        .map(x=>x.value.trim()).filter(Boolean);
    const sectionTitles=titles.length?titles:['Основной раздел'];
    sections=sectionTitles.map((title,index)=>({
        id:index+1,
        title:title||`Раздел ${index+1}`,
        description:'',
        collapsed:false
    }));
    nextSId=sections.length+1;
    const first=sections[0];
    questions=[{
        id:1,
        sectionId:first.id,
        x:80,
        y:100,
        text:'',
        type:'single',
        options:['Вариант 1','Вариант 2'],
        scaleMin:1,
        scaleMax:10
    }];
    nextQId=2;
    selectedQuestionId=1;
    selectedSectionId=first.id;

    enterBuilder();
    setTimeout(()=>{
        const canvas=document.getElementById('canvasWrapper');
        if(canvas)canvas.scrollTo({left:0,top:0,behavior:'instant'});
        const props=document.getElementById('properties');
        if(props)props.scrollTop=0;
    },30);
    showToast('Опрос создан. Можно сразу добавлять вопросы.');
    return true;
}

// Final public handler: this replaces the older chained overrides so the button
// always executes the same reliable path.
startBuilder=startBuilderV27;

function createWizardStep(step){
    const steps=[...document.querySelectorAll('.start-v26-step')];
    steps.forEach((el,i)=>el.classList.toggle('active',i===step-1));
    const screen=document.getElementById('startScreen');
    if(screen && step!==3)screen.classList.remove('create-settings-focus');
    if(step===1){
        document.getElementById('startTitle')?.focus();
        document.getElementById('startTitle')?.scrollIntoView({behavior:'smooth',block:'center'});
        return;
    }
    if(step===2){
        startBuilderV27();
        return;
    }
    if(step===3){
        const title=document.getElementById('startTitle')?.value.trim();
        if(!title){
            showToast('Сначала укажите название опроса');
            createWizardStep(1);
            return;
        }
        const screen=document.getElementById('startScreen');
        screen?.classList.add('create-settings-focus');
        const side=document.querySelector('.start-v26-side');
        if(side)side.scrollIntoView({behavior:'smooth',block:'center'});
        const access=document.querySelector('#startAccessToggle button.active');
        if(access)access.focus({preventScroll:true});
        showToast('Настройки опроса');
        return;
    }
    /* v252: отдельного шага «Повторные прохождения» нет — кнопка #repeatPicker
       стоит в «Основных данных» и открывает модалку #repeatModal напрямую
       (openRepeatMenu). Поэтому ветки step===4 здесь больше нет. */
}

// Keep the creation screen profile data in sync without bringing back the top bar.
const __openCreateScreenV27=openCreateScreen;
openCreateScreen=function(){
    __openCreateScreenV27();
    setTimeout(()=>{
        document.querySelectorAll('.start-v26-step').forEach((el,i)=>el.classList.toggle('active',i===0));
        const title=document.getElementById('startTitle');
        if(title)title.value='';
    },0);
};

/* ================= v29 MULTI-PAGE BRIDGE ================= */
window.HD_PAGES = {root:'index.html',login:'login.html',dashboard:'dashboard.html',create:'create.html',builder:'builder.html',analytics:'analytics.html'};
window.__setLoginRole = function(role){ loginRole = role || 'creator'; };
window.__getLoginRole = function(){ return loginRole; };
window.__prepareCreatePage = function(){
    currentSurveyId=null;
    resetBuilderState();
    window.startSurveyIcon='leaf';
    window.startSchedule={mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'};
    resetCreationOptions();
    resetStartSectionFields();
};
window.__prepareBuilderPage = function(){
    let payload=null;
    try{ payload=JSON.parse(localStorage.getItem('healthdiary_builder_payload_v1')||'null'); }catch(e){ payload=null; }
    if(!payload){try{payload=JSON.parse(localStorage.getItem('healthdiary_builder_recovery_v120')||'null');}catch(e){payload=null;}}
    if(!payload){
        const id=sessionStorage.getItem('healthdiary_current_builder_survey_id');
        if(id){const saved=loadSurveys().find(item=>String(item.id)===String(id));if(saved)payload={currentSurveyId:saved.id,surveyMeta:saved.meta||{},questions:saved.questions||[],sections:saved.sections||[],rules:saved.rules||[]};}
    }
    if(!payload){ return false; }
    currentSurveyId=payload.currentSurveyId||null;
    surveyMeta=payload.surveyMeta||surveyMeta;
    questions=payload.questions||[];
    sections=payload.sections||[];
    rules=payload.rules||[];
    /* v240: черновик мог прийти из более старой редакции конструктора или после
       переименования разделов на экране «Данные опроса» (там разделы получают
       новые id, а связи остаются прежними). Связь на несуществующий вопрос
       renderSvg пропускает, а связь с маркером удалённого раздела не находит
       порт и просто не рисуется — на холсте «стрелки» нет. Нормализуем связи
       при загрузке тем же правилом, что применяется при сохранении и
       публикации, чтобы загруженный черновик совпадал с тем, что опубликуется. */
    if(typeof hdRepairSurveyRules==='function'){
        const questionIds={};questions.forEach(q=>{if(q&&q.id!=null)questionIds[String(q.id)]=true});
        const sectionIds={};sections.forEach(s=>{if(s&&s.id!=null)sectionIds[String(s.id)]=true});
        rules=hdRepairSurveyRules(rules,questionIds,sectionIds);
    }
    nextQId=Math.max(1,Number(surveyMeta?.nextQuestionId)||1,...questions.map(q=>(+q.id||0)+1));surveyMeta.nextQuestionId=nextQId;
    nextSId=Math.max(0,...sections.map(s=>+s.id||0))+1;
    nextRId=Math.max(0,...rules.map(r=>+r.id||0))+1;
    selectedQuestionId=questions[0]?.id||null;
    selectedSectionId=sections[0]?.id||null;
    /* v227: сетка холста — из настроек кабинета архитектора («Сетка холста»);
       по умолчанию включена, как и раньше. */
    zoom=(typeof HD_BUILDER_DEFAULT_ZOOM==='number'?HD_BUILDER_DEFAULT_ZOOM:.67); gridEnabled=typeof hdCreatorSettingEnabled==='function'?hdCreatorSettingEnabled('canvasGrid'):true;
    window.startSurveyIcon=surveyMeta.icon||'leaf';
    window.startSchedule=surveyMeta.schedule||{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'};
    window.__hdBuilderPayloadPendingCleanup=true;
    return true;
};
window.__saveBuilderPayload = function(payload){
    try{localStorage.setItem('healthdiary_builder_payload_v1',JSON.stringify(payload));return true;}catch(error){console.error('Не удалось передать данные в конструктор',error);window.showToast?.('Не удалось подготовить опрос: хранилище браузера недоступно');return false;}
};

/* v29 public bridges for page-specific routing */
window.__hdLoadSurveys = function(){ return loadSurveys(); };
window.__collectCreateMetaV29 = function(){
    const activeType=document.querySelector('#typeChips .chip.active');
    const activeCat=document.querySelector('#categoryChips .chip.active');
    const schedule=JSON.parse(JSON.stringify(window.startSchedule||{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'}));
    const value=(id,fallback='')=>document.getElementById(id)?.value?.trim?.() ?? fallback;
    const tags=value('startTags').split(',').map(tag=>tag.trim()).filter(Boolean);
    const activeFrom=value('startActiveFrom');
    const activeUntil=value('startActiveUntil');
    schedule.activeFrom=activeFrom;
    schedule.activeUntil=activeUntil;
    return {
        title:value('startTitle'),
        respondent:value('startRespondent')==='clinician'?'clinician':'patient',
        type:value('startType')||(activeType?.dataset.value||''),
        category:value('startCategory')||(activeCat?.dataset.value||''),
        description:value('startDescription'),
        instruction:value('startInstruction'),
        author:value('startAuthor'),
        source:value('startSource'),
        language:value('startLanguage','ru')||'ru',
        tags,
        activeFrom,
        activeUntil,
        icon:window.startSurveyIcon||'leaf',
        access:hdNormalizeAccessLevel(value('startAccess',HD_ACCESS_DEFAULT)||HD_ACCESS_DEFAULT),
        schedule,
        /* v246: те же ключи, что собирает collectCreateMetaV27. */
        ...(typeof hdRepeatMetaPatch==='function'?hdRepeatMetaPatch():{})
    };
};


