/* HealthDiary module: Foundational question/section editing, canvas rendering, rules and saving.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */

function selectTypeChip(el){document.querySelectorAll('#typeChips .chip').forEach(c=>c.classList.remove('active'));el.classList.add('active');document.getElementById('startType').value=el.dataset.value}
function selectCategoryChip(el){document.querySelectorAll('#categoryChips .chip').forEach(c=>c.classList.remove('active'));el.classList.add('active');document.getElementById('startCategory').value=el.dataset.value}
function addStartSectionField(value='', shouldFocus=true) {
    const list=document.getElementById('startSectionsList');
    if(!list)return;
    const row=document.createElement('div');
    row.className='start-section-row';
    row.innerHTML=`<input type="text" class="start-section-input" placeholder="Название раздела" value="${escapeAttr(value)}"><button type="button" class="start-section-remove" title="Удалить раздел">×</button>`;
    row.querySelector('.start-section-remove').onclick=()=>{
        row.remove();
        if(!list.children.length)addStartSectionField();
    };
    list.appendChild(row);
    if(shouldFocus)row.querySelector('input').focus();
}
function resetStartSectionFields(){
    const list=document.getElementById('startSectionsList');
    if(list){list.innerHTML='';addStartSectionField('',false);}
}

function startBuilder(){
    const title=document.getElementById('startTitle').value.trim();
    if(!title){showToast('Введите название опроса');return}
    const activeType=document.querySelector('#typeChips .chip.active'), activeCat=document.querySelector('#categoryChips .chip.active');
    const schedule=window.startSchedule||{mode:'daily',time:'09:00',times:['09:00'],days:[0,1,2,3,4,5,6],monthDay:1,timezone:'Europe/Moscow'};
    surveyMeta={title,type:document.getElementById('startType').value.trim()||(activeType?.dataset.value||''),category:document.getElementById('startCategory').value.trim()||(activeCat?.dataset.value||''),description:document.getElementById('startDescription').value.trim(),instruction:document.getElementById('startInstruction')?.value.trim()||'',icon:window.startSurveyIcon||'leaf',access:hdNormalizeAccessLevel(document.getElementById('startAccess')?.value||HD_ACCESS_DEFAULT),schedule};
    const startSections=[...document.querySelectorAll('.start-section-input')].map(x=>x.value.trim()).filter(Boolean);
    resetBuilderDataForNew(startSections);
    enterBuilder();
}
function resetBuilderDataForNew(sectionTitles=[]){
    questions=[];sections=[];rules=[];nextQId=1;nextSId=1;nextRId=1;selectedQuestionId=null;selectedSectionId=null;
    const titles=sectionTitles.length?sectionTitles:['Основной раздел'];
    titles.forEach(t=>addSection(t));
    addQuestion(sections[0]?.id);
}
function enterBuilder(){
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));document.getElementById('builderScreen').classList.add('active');
    document.getElementById('builderTitle').textContent=surveyMeta.title||'Новый опрос'; document.getElementById('builderSubtitle').textContent=surveyMeta.category||'Без категории'; document.getElementById('builderTypePill').textContent=surveyMeta.type||'Без типа';
    /* v246: режим повторных прохождений виден в левой панели — под кнопками
       «Данные опроса»/«Доступ», там же, где режим и меняется. У обычного опроса
       строки нет, у адаптивного — «Адаптивный: полный опрос раз в 14 дней».
       Значение берётся из meta определения (плоские ключи или meta.repeat).
       В шапку строку не ставим: `.builder-heading` ограничен 190–225 px
       (css/04, css/05, css/06), и пилюля обрезала бы название опроса. */
    const repeatNote=document.getElementById('builderRepeatNote');
    const repeatText=typeof hdRepeatStatusText==='function'?hdRepeatStatusText(surveyMeta):'';
    if(repeatNote){repeatNote.textContent=repeatText;repeatNote.classList.toggle('hidden',!repeatText);}
    const gridBtn=document.getElementById('gridToggle'); if(gridBtn)gridBtn.classList.toggle('active',gridEnabled); applyZoom(); render();
}

function addSection(title){
    const section={id:nextSId++,title:title||`Раздел ${sections.length+1}`,description:'',collapsed:false}; sections.push(section); selectedSectionId=section.id; render(); return section;
}
function renameSection(id,value){const s=sections.find(x=>x.id===Number(id));if(s){s.title=String(value??'').trim()||`Раздел ${id}`;renderNodes();renderList();renderPanel();}}
/* v233: номер раздела в левой панели — кнопка «изменить название». Режим
 * обозначается классом .is-renaming на .section-head; Enter сохраняет,
 * Escape возвращает прежний title из sections, blur сохраняет как onchange. */
function startSectionRename(id){
    const sid=Number(id), list=document.getElementById('sectionList'); if(!list)return;
    const input=list.querySelector(`input[data-section-id="${sid}"]`); if(!input)return;
    const head=input.closest('.section-head');
    if(head)head.classList.add('is-renaming');
    input.dataset.hdRenaming='1';
    try{input.focus();input.select()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    if(input.dataset.hdRenameBound==='1')return;
    input.dataset.hdRenameBound='1';
    const valueNow=()=>{const sec=sections.find(x=>Number(x.id)===sid);return sec?sec.title:''};
    const close=()=>{if(head)head.classList.remove('is-renaming');input.dataset.hdRenaming='0'};
    const save=()=>{
        if(!input.isConnected)return;
        const value=input.value;
        input.dataset.hdRenaming='0';
        if(value!==valueNow()){renameSection(sid,value);return} /* renderList убирает класс сам */
        close();
    };
    const forceSave=()=>{
        if(!input.isConnected)return;
        input.dataset.hdRenaming='0';
        renameSection(sid,input.value); /* renderList убирает класс сам */
    };
    input.addEventListener('keydown',e=>{
        if(e.key==='Enter'){e.preventDefault();e.stopPropagation();forceSave();}
        else if(e.key==='Escape'){e.preventDefault();e.stopPropagation();if(input.isConnected){input.value=valueNow();close();}}
    });
    input.addEventListener('blur',()=>{if(input.dataset.hdRenaming!=='1')return;save();});
}
/* v233: перестановка разделов. Порядок массива sections уходит в черновик и
 * JSON-экспорт, вопросы привязаны к q.sectionId, поэтому их не трогаем.
 * Возвращает true, если порядок действительно изменился. */
function moveSectionBefore(dragId,targetId,after){
    const from=sections.findIndex(s=>Number(s.id)===Number(dragId));
    const to=sections.findIndex(s=>Number(s.id)===Number(targetId));
    if(from<0||to<0||from===to)return false;
    const beforeOrder=sections.map(s=>s.id).join(',');
    const moved=sections.splice(from,1)[0];
    let insert=from<to?to-1:to;
    if(after)insert+=1;
    insert=Math.max(0,Math.min(sections.length,insert));
    sections.splice(insert,0,moved);
    if(sections.map(s=>s.id).join(',')===beforeOrder)return false;
    render();
    showToast('Раздел перемещён');
    return true;
}
function hdFocusSectionGrip(id){
    const grip=document.querySelector(`#sectionList .section-drag[data-section-id="${Number(id)}"]`);
    if(grip)try{grip.focus()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    /* Отложенные перерисовки (resolveSectionOverlaps и т.п.) могут заменить
       DOM ещё на один кадр — тогда фокус возвращаем повторно. */
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(()=>{const again=document.querySelector(`#sectionList .section-drag[data-section-id="${Number(id)}"]`);if(again)try{again.focus()}catch (e) { console.warn('[hd] подавленное исключение', e); }});
}
function moveSectionBy(id,delta){
    const sid=Number(id), step=Number(delta)||0;
    const from=sections.findIndex(s=>Number(s.id)===sid);
    if(from<0||!step)return false;
    const to=from+step; if(to<0||to>=sections.length)return false;
    const ok=moveSectionBefore(sid,sections[to].id,step>0);
    if(ok)hdFocusSectionGrip(sid);
    return ok;
}
function moveSectionToEdge(id,edge){
    const sid=Number(id);
    const from=sections.findIndex(s=>Number(s.id)===sid);
    if(from<0)return false;
    const end=edge==='end', to=end?sections.length-1:0;
    if(from===to)return false;
    const ok=moveSectionBefore(sid,sections[to].id,end);
    if(ok)hdFocusSectionGrip(sid);
    return ok;
}
function updateSectionTitle(id,value){
    const sid=Number(id), s=sections.find(x=>x.id===sid); if(!s)return;
    s.title=String(value??'');
    const displayTitle=s.title.trim()||`Раздел ${sid}`;
    document.querySelectorAll(`.section-title-wrap input[data-section-id="${sid}"]`).forEach(el=>{if(el!==document.activeElement)el.value=s.title});
    document.querySelectorAll(`.section-canvas-block[data-section-id="${sid}"] .section-canvas-label b`).forEach(el=>el.textContent=displayTitle);
    document.querySelectorAll(`.section-canvas-block[data-section-id="${sid}"] .section-canvas-label small`).forEach(el=>{const qs=questions.filter(q=>q.sectionId===sid);el.textContent=`Раздел · ${qs.length} ${plural(qs.length,'вопрос','вопроса','вопросов')}`});
    document.querySelectorAll(`.section-select-option[data-section-id="${sid}"]`).forEach(el=>el.textContent=displayTitle);
    document.querySelectorAll(`.section-select[data-section-select-id="${sid}"]`).forEach(sel=>{
        const opt=sel.querySelector(`option[data-section-id="${sid}"]`);
        if(opt) opt.textContent=displayTitle;
    });
    document.querySelectorAll('.section-name-input').forEach(el=>{if(el!==document.activeElement && Number(el.dataset.sectionId)===sid)el.value=s.title});
    document.querySelectorAll('[data-section-settings] .section-settings-heading').forEach(el=>{el.textContent=`Раздел · ${displayTitle}`});
}

function updateSectionDescription(id,value){
    const sid=Number(id), s=sections.find(x=>x.id===sid); if(!s)return;
    s.description=String(value??'');
}

function deleteSection(id){
    id=Number(id);
    if(sections.length<=1){showToast('В опросе должен остаться хотя бы один раздел');return}
    const fallback=sections.find(s=>s.id!==id);
    questions.forEach(q=>{if(q.sectionId===id)q.sectionId=fallback.id});
    sections=sections.filter(s=>s.id!==id);
    selectedSectionId=fallback.id;
    const fallbackQuestion=questions.find(q=>q.sectionId===fallback.id);
    selectedQuestionId=fallbackQuestion?.id||questions[0]?.id||null;
    render();
    showToast('Раздел удалён');
}
function toggleSection(id){const s=sections.find(x=>x.id===id);if(s){s.collapsed=!s.collapsed;renderList()}}
function addQuestion(sectionId){
    const sid=sectionId||selectedSectionId||sections[0]?.id; if(!sid){addSection();return addQuestion()}
    const same=questions.filter(q=>q.sectionId===sid); const idx=questions.length;
    const q={id:allocateQuestionId(),sectionId:sid,x:80+(same.length%3)*360,y:125+Math.floor(same.length/3)*260,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
    questions.push(q);selectedQuestionId=q.id;selectedSectionId=sid;render();
}
/* Удаление вопроса. v258: номер «Q<n>» больше не хранится в id, поэтому
   перенумерация оставшихся вопросов (левая панель, карточки холста, заголовок
   правой панели) — это обычная перерисовка. v264: номер теперь СТАБИЛЬНЫЙ
   (q.displayNum) и сам по себе не пересчитывается — при удалении «дырку»
   закрывает hdCompactQuestionNumbers(). Связи с удалённым вопросом и его
   субшкалы убираются, как и раньше, а снимок для «Отменить» делается до правок. */
function deleteQuestion(id){
    const idx=questions.findIndex(q=>String(q.id)===String(id));
    if(idx<0)return;
    if(typeof captureBuilderHistory==='function')captureBuilderHistory();
    const removedNumber=hdQuestionNumber(id);
    questions=questions.filter(q=>String(q.id)!==String(id));
    rules=rules.filter(r=>String(r.from)!==String(id)&&String(r.to)!==String(id));
    (surveyMeta.scoring?.scales||[]).forEach(scale=>{scale.questionIds=(scale.questionIds||[]).filter(qid=>String(qid)!==String(id));});
    hdCompactQuestionNumbers(removedNumber);
    const sameSection=questions.filter(q=>q.sectionId===sections.find(s=>s.id===selectedSectionId)?.id);
    selectedQuestionId=sameSection[0]?.id||questions[0]?.id||null;
    selectedSectionId=questions.find(q=>q.id===selectedQuestionId)?.sectionId||selectedSectionId||sections[0]?.id||null;
    nextQId=Math.max(nextQId,1,...questions.map(q=>Number(q.id)||0))+1;
    render();
    if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw(true);
}
function deleteRule(id){rules=rules.filter(r=>r.id!==id);render()}
function setType(type){const q=getSel();if(!q)return;q.type=type;if((type==='single'||type==='multiple')){ if(!q.options||q.options.length<2)q.options=['','']; else q.options=q.options.map(v=>v||''); }render()}
function updateText(value){const q=getSel();if(q){q.text=value;renderNodes();renderList();renderSvg()}}
function updateOption(i,value){const q=getSel();if(!q)return;const old=q.options[i];q.options[i]=value;rules.forEach(r=>{if(r.from===q.id && r.optionIndex===i)r.answer=value;else if(r.from===q.id && r.optionIndex==null && r.answer===old)r.answer=value});render()}
function addOption(){const q=getSel();if(q){q.options.push('');render()}}
function removeOption(i){const q=getSel();if(!q||q.options.length<=2)return;const removed=q.options[i];q.options.splice(i,1);rules=rules.filter(r=>!(r.from===q.id&&((r.optionIndex!=null&&r.optionIndex===i)||(r.optionIndex==null&&r.answer===removed))));rules.forEach(r=>{if(r.from===q.id&&r.optionIndex!=null&&r.optionIndex>i)r.optionIndex--});render()}
/* v286: без render(). Поля «Диапазон шкалы» пересоздавались на каждый символ,
   поэтому уже после первой цифры фокус и каретка выбрасывались из поля. Модель
   обновляется той же строкой, что и раньше; сама карточка на холсте для шкалы
   показывает только общий выход «любой ответ», поэтому перерисовывать её не
   нужно. */
function updateScale(key,value){const q=getSel();if(q){const parsed=Number(value);q[key]=Number.isFinite(parsed)?parsed:0}}
function getSel(){
    const q=questions.find(q=>q.id===selectedQuestionId);
    if(q){
        if(isExampleValue(q.text)) q.text='';
        if(Array.isArray(q.options)) q.options=q.options.map(v=>isExampleValue(v)?'':v);
    }
    return q;
}
function typeLabel(t){return {single:'Одиночный',multiple:'Множественный',scale:'Шкала',text:'Текст',yesno:'Да / Нет'}[t]||t}
function plural(n,a,b,c){const m=n%100;const k=n%10;return m>=11&&m<=14?c:(k===1?a:(k>=2&&k<=4?b:c))}

/* v237 — мультивыбор вопросов в левой панели.
   hdSelectedQuestionIds — множество id вопросов, отмеченных чекбоксами;
   hdQuestionAnchorId — начало диапазона для Shift+клика (строка, выбранная
   обычным или Ctrl/Cmd-кликом). Состояние живёт вне DOM: renderList()
   пересобирает .question-item, а подсветка и чекбоксы каждый раз строятся из
   множества, поэтому выделение переживает перерисовку панели. После удаления
   вопросов и разделов id-призраки вычищает hdPruneQuestionSelection().
   MIME перетаскивания выделенной группы — application/x-hd-questions (JSON
   массива id); одиночный вопрос по-прежнему едет в text/plain, чтобы не
   сломать существующий путь moveQuestionToSection. */
let hdSelectedQuestionIds = new Set();
let hdQuestionAnchorId = null;
let hdQuestionFocusId = null;
const HD_QUESTIONS_DRAG_MIME = 'application/x-hd-questions';

/* Порядок вопросов в панели: разделы по порядку, вопросы — по порядку в
   массиве questions (так же, как их выводит renderList). Свёрнутый раздел
   тоже участвует: его вопросы видны, когда раздел развёрнут, а Shift-диапазон
   считается по структуре, а не по текущей видимости. */
function hdQuestionDisplayOrder(){
    const order=[];
    sections.forEach(s=>{questions.filter(q=>Number(q.sectionId)===Number(s.id)).forEach(q=>order.push(Number(q.id)))});
    return order;
}
/* ================= v258 — сквозная нумерация «Q<n>» ================= */
/*
 * Что было. Везде печатался id вопроса: бейдж «Q${q.id}» в левой панели,
 * подпись карточки на холсте, заголовок «Вопрос Q${q.id}» в правой панели,
 * варианты в select «Логика перехода». После удаления вопроса номера
 * становились «с дырками» (Q1, Q3, Q4) — их не пересчитывал никто.
 *
 * Почему не переименовываем id. id вопроса — это не только подпись: на него
 * ссылаются rules[].from/to (ветвления), surveyMeta.scoring.scales[].questionIds
 * (субшкалы), q.optionVisibility[].questionId (условия показа вариантов),
 * diary.fields[].questionId (показатели дневника), контрольные примеры подсчёта
 * и строки формул вида «Q3+Q4» в scoring.formula. Переименовать id здесь —
 * значит переписать и формулы, и ключи уже сохранённых ответов пациентов;
 * ошибка в одной ссылке молча меняет смысл ветвления. Поэтому id остаётся
 * стабильным ключом (коды вопросов не теряются, правила валидны), а «Q<n>» —
 * отображаемый номер, который пересчитывается из порядка.
 *
 * Порядок нумерации тот же, что в левой панели: разделы по порядку, внутри
 * раздела — порядок массива questions (renderList). Вопросы, потерявшие
 * раздел, нумеруются после всех. Пересчёт происходит на каждой отрисовке,
 * поэтому нумерация восстанавливается после удаления вопроса, переноса между
 * разделами и импорта (id не меняются, поэтому ветвления и undo не затронуты).
 *
 * ================= v264 — СТАБИЛЬНЫЙ номер при переносе =================
 * Что было не так. Номер выводился из порядка, поэтому перенос Q3 из раздела A
 * в раздел B (в конец) пересчитывал номера по новому порядку: Q3 становился
 * Q5, а Q4 и Q5 сдвигались на единицу. Врач переносит вопрос, чтобы изменить
 * последовательность, а не чтобы переименовать вопросы.
 *
 * Что стало. У вопроса есть отображаемый номер q.displayNum:
 *   — назначается при создании/импорте и при первом рендере;
 *   — НЕ меняется при переносе между разделами (и при перестановке карточек —
 *     позиция на холсте к номеру отношения не имеет);
 *   — после удаления вопроса номера выше удалённого уменьшаются на 1, то есть
 *     «дырка» закрывается, относительный порядок сохраняется (как раньше);
 *   — поле объявлено НЕПЕРЕЧИСЛЯЕМЫМ (enumerable:false), поэтому не попадает
 *     ни в localStorage-черновик, ни в серверное определение опроса, ни в
 *     подпись изменения (hdDefinitionSignature), и «Сохранить» не считает
 *     опрос изменённым только из-за номеров. id вопросов, формулы, ветвления,
 *     субшкалы и условия показа вариантов не трогаются вообще.
 * После отмены (undo) и загрузки черновика вопросов с номерами снова нет —
 * значит номера один раз восстанавливаются из порядка (это и есть «при первом
 * рендере»).
 */
const HD_QUESTION_NUM_KEY='displayNum';
let hdQuestionNumberCache={signature:'',map:new Map()};
function hdAssignDisplayNum(q,value){
    if(!q||typeof q!=='object')return false;
    const num=Math.round(Number(value));
    if(!Number.isFinite(num)||num<1)return false;
    try{
        Object.defineProperty(q,HD_QUESTION_NUM_KEY,{value:num,writable:true,enumerable:false,configurable:true});
        return true;
    }catch(err){
        /* Замороженный объект: номер не запомнится, но отрисовка не сломается. */
        return false;
    }
}
function hdDisplayNumOf(q){
    if(!q||typeof q!=='object')return 0;
    const value=Math.round(Number(q[HD_QUESTION_NUM_KEY]));
    return Number.isFinite(value)&&value>0?value:0;
}
/* Назначает номера всем вопросам по порядку левой панели. */
function hdRenumberQuestionsFromOrder(){
    const list=typeof questions!=='undefined'&&Array.isArray(questions)?questions:[];
    const byId=new Map(list.map(q=>[Number(q&&q.id),q]));
    const map=new Map();
    let next=1;
    const order=typeof hdQuestionDisplayOrder==='function'?hdQuestionDisplayOrder():[];
    const take=ids=>{
        (Array.isArray(ids)?ids:[]).forEach(id=>{
            const key=Number(id);
            if(!byId.has(key)||map.has(key))return;
            map.set(key,next++);
        });
    };
    take(order);
    take(list.map(q=>Number(q&&q.id)));
    /* Ключи карты — строки: hdQuestionNumber ищет номер по String(id), а id в
       правилах бывают и числом, и строкой (из импорта/JSON). */
    const result=new Map();
    map.forEach((num,key)=>{
        hdAssignDisplayNum(byId.get(key),num);
        result.set(String(key),num);
    });
    return result;
}
/* Закрывает «дырку» после удаления: все номера выше удалённого уменьшаются
   на единицу, относительный порядок не меняется. */
function hdCompactQuestionNumbers(removedNumber){
    const num=Math.round(Number(removedNumber));
    if(!Number.isFinite(num)||num<1)return;
    const list=typeof questions!=='undefined'&&Array.isArray(questions)?questions:[];
    list.forEach(q=>{
        const current=hdDisplayNumOf(q);
        if(current>num)hdAssignDisplayNum(q,current-1);
    });
    hdQuestionNumberCache={signature:'',map:new Map()};
}
function hdQuestionNumberSignature(){
    const list=typeof questions!=='undefined'&&Array.isArray(questions)?questions:[];
    return list.map(q=>String(q&&q.id)+':'+String(q&&q.sectionId)+':'+hdDisplayNumOf(q)).join(',');
}
function hdQuestionNumberMap(){
    /* Подпись учитывает порядок вопросов, их раздел и сам номер: пока она та
       же, карта переиспользуется (renderList спрашивает номер для каждой
       строки). Пересчёт «по порядку» запускается только если у какого-то
       вопроса номера нет (создание, импорт, undo) или номер повторяется. */
    const signature=hdQuestionNumberSignature();
    if(hdQuestionNumberCache.signature===signature)return hdQuestionNumberCache.map;
    const list=typeof questions!=='undefined'&&Array.isArray(questions)?questions:[];
    let needRenumber=false;
    const seen=new Set();
    list.forEach(q=>{
        const num=hdDisplayNumOf(q);
        if(!num||seen.has(num))needRenumber=true;
        else seen.add(num);
    });
    const map=needRenumber
        ?hdRenumberQuestionsFromOrder()
        :new Map(list.map(q=>[String(q&&q.id),hdDisplayNumOf(q)]));
    hdQuestionNumberCache={signature:hdQuestionNumberSignature(),map};
    return map;
}
/* Отображаемый номер вопроса. Неизвестный id отдаётся как есть. */
function hdQuestionNumber(id){
    const key=String(id);
    const map=hdQuestionNumberMap();
    return map.has(key)?map.get(key):(Number(id)||0);
}
function hdQuestionCode(id){return 'Q'+hdQuestionNumber(id)}
/* Переводит внутренние коды «Q<id>» в тексте (сообщения движка подсчёта,
   валидации, тосты) в отображаемые номера. Только для вывода. */
function hdLocalizeQuestionCodes(text){
    const raw=String(text==null?'':text);
    if(!raw)return raw;
    return raw.replace(/Q(\d+)/g,(all,digits)=>hdQuestionCode(digits));
}

function hdGetSelectedQuestionIds(){
    if(!hdSelectedQuestionIds.size)return [];
    return hdQuestionDisplayOrder().filter(id=>hdSelectedQuestionIds.has(id));
}
function hdPruneQuestionSelection(){
    const alive=new Set(questions.map(q=>Number(q.id)));
    hdSelectedQuestionIds.forEach(id=>{if(!alive.has(id))hdSelectedQuestionIds.delete(id)});
    if(hdQuestionAnchorId!=null&&!alive.has(Number(hdQuestionAnchorId)))hdQuestionAnchorId=null;
    return hdSelectedQuestionIds;
}
function hdClearQuestionSelection(){hdSelectedQuestionIds.clear();hdQuestionAnchorId=null}
function hdToggleQuestionSelection(id){
    const qid=Number(id);if(!Number.isFinite(qid))return false;
    if(hdSelectedQuestionIds.has(qid))hdSelectedQuestionIds.delete(qid);else hdSelectedQuestionIds.add(qid);
    return hdSelectedQuestionIds.has(qid);
}
function hdSelectQuestionRange(id){
    const qid=Number(id),order=hdQuestionDisplayOrder(),current=order.indexOf(qid);
    if(current<0)return;
    const anchor=hdQuestionAnchorId!=null?order.indexOf(Number(hdQuestionAnchorId)):-1;
    const from=anchor<0?current:anchor;
    const lo=Math.min(from,current),hi=Math.max(from,current);
    hdSelectedQuestionIds.clear();
    order.slice(lo,hi+1).forEach(x=>hdSelectedQuestionIds.add(x));
}
/* Клик по строке вопроса: обычный — выбрать для правки и снять мультивыбор
   (как в файловых менеджерах), Ctrl/Cmd — переключить строку, Shift —
   выделить диапазон от последней кликнутой строки до текущей. */
/* v278 — распознавание двойного клика по строке левой панели.
   Почему не только нативное событие dblclick: КАЖДЫЙ клик по строке вопроса и
   по шапке раздела заканчивается render(), список #sectionList пересобирается,
   и браузер отправляет dblclick уже ОТСОЕДИНЁННОМУ элементу — до контейнера
   списка событие не доходит (проверено в headless Chrome: приходит только
   click). Поэтому «двойной клик» распознаётся по второму click того же элемента:
   ev.detail >= 2 — собственный счётчик кликов браузера (позиция + интервал), а
   если его нет, работает запасная проверка «та же строка в пределах 450 мс».
   Возвращает true на втором клике и обнуляет отметку, чтобы тройной клик не
   давал двух прокруток подряд. */
const HD_DOUBLE_CLICK_MS=450;
let hdLastClickMark={question:{id:0,at:0},section:{id:0,at:0}};
function hdIsDoubleClick(kind,id,detail){
    const now=(typeof performance!=='undefined'&&performance.now)?performance.now():Date.now();
    const last=hdLastClickMark[kind]||{id:0,at:0};
    const sameRow=Number(last.id)===Number(id);
    const dt=now-Number(last.at);
    const isDouble=Number(detail)>=2||(sameRow&&dt>0&&dt<HD_DOUBLE_CLICK_MS);
    hdLastClickMark[kind]=isDouble?{id:0,at:0}:{id:Number(id),at:now};
    return isDouble;
}
function hdHandleQuestionRowClick(e,q,s){
    const ev=e||{},qid=Number(q.id);
    if(ev.shiftKey){hdSelectQuestionRange(qid);}
    else if(ev.ctrlKey||ev.metaKey){hdToggleQuestionSelection(qid);hdQuestionAnchorId=qid;}
    else {hdClearQuestionSelection();hdQuestionAnchorId=qid;}
    selectedQuestionId=q.id;selectedSectionId=s.id;render();
    /* v278: двойной клик по строке — холст прокручивается к карточке вопроса
       (одинарный клик по-прежнему только выбирает строку). */
    if(!ev.shiftKey&&!ev.ctrlKey&&!ev.metaKey&&hdIsDoubleClick('question',qid,ev.detail))
        hdScrollCanvasToQuestion(qid);
}
/* Если тащат строку, входящую в выделение из двух и более вопросов, — едет вся
   группа (JSON под собственным MIME). Иначе — прежний одиночный text/plain. */
function hdQuestionDragIds(id){
    const qid=Number(id);
    return hdSelectedQuestionIds.size>=2&&hdSelectedQuestionIds.has(qid)?hdGetSelectedQuestionIds():null;
}
function hdReadQuestionDragIds(dataTransfer){
    try{
        const raw=dataTransfer.getData(HD_QUESTIONS_DRAG_MIME);
        if(!raw)return null;
        const parsed=JSON.parse(raw);
        if(!Array.isArray(parsed))return null;
        const ids=parsed.map(Number).filter(n=>Number.isFinite(n)&&n>0);
        return ids.length?ids:null;
    }catch(err){return null}
}
/* dragover не даёт прочитать данные (protected mode) — только типы. Поэтому
   подсветку .drop-target включают и text/plain, и новое MIME. */
function hdDragHasQuestionPayload(e){
    try{
        const types=e.dataTransfer&&e.dataTransfer.types;
        if(!types)return false;
        return Array.prototype.includes.call(types,HD_QUESTIONS_DRAG_MIME)||Array.prototype.includes.call(types,'text/plain');
    }catch(err){return false}
}
function hdDropQuestionsOnSection(e,wrap,sid){
    e.preventDefault();e.stopPropagation();
    if(wrap)wrap.classList.remove('drop-target');
    const ids=hdReadQuestionDragIds(e.dataTransfer);
    if(ids&&ids.length){hdMoveQuestionsToSection(ids,sid);return}
    const qid=Number(e.dataTransfer.getData('text/plain'));
    if(qid)moveQuestionToSection(qid,sid,true);
}
/* Раздел по умолчанию для панели переноса: если все выбранные вопросы в одном
   разделе — следующий по порядку, иначе первый раздел, которого среди
   выбранных нет. Так «Перенести» не упирается сразу в no-op. */
function hdDefaultMoveTargetSectionId(ids){
    const list=(Array.isArray(ids)?ids:[]).map(Number);
    const used=new Set(list.map(id=>Number(questions.find(q=>Number(q.id)===id)?.sectionId)));
    if(used.size===1){
        const current=sections.find(s=>used.has(Number(s.id)));
        const index=sections.indexOf(current);
        const next=sections[(index+1)%sections.length];
        if(next&&!used.has(Number(next.id)))return Number(next.id);
    }
    const nextFree=sections.find(s=>!used.has(Number(s.id)));
    return nextFree?Number(nextFree.id):(sections[0]?Number(sections[0].id):0);
}
/* ================= v258 — ровная раскладка раздела после переноса ================= */
/*
 * Что было. При переносе вопроса в другой раздел (перетаскиванием карточки,
 * строкой левой панели или селектом «Раздел» в правой панели) карточка
 * вставала «справа от последней» по max(x)+320 или ниже рядами по 3. Из-за
 * разной ширины/высоты карточек это давало наложения, а в исходном разделе
 * оставалась дырка от уехавшей карточки: рамка раздела считается по крайним
 * карточкам (sectionBounds), поэтому она не уменьшалась.
 *
 * Что стало. Перенос заканчивается раскладкой затронутых разделов в ровный
 * ряд: равные зазоры HD_ROW_GAP_X, карточки разной высоты центрируются по оси
 * ряда (выход/вход на одной высоте — стрелка остаётся прямой), ряд начинается
 * в той же точке, где раздел стоял до переноса. Целевой раздел раскладывается
 * целиком (новый вопрос встаёт в конец — и в модели, и на холсте, и в левой
 * панели), исходный — уплотняется: оставшиеся карточки съезжают влево, рамка
 * пересчитывается из их новых позиций и уменьшается сама. Пустой раздел не
 * раздувается: его рамку рисует emptySectionPosition (320×205).
 *
 * Порядок в модели важен: renderList, рендер карточек и последовательные
 * переходы (effectiveEdges/ addSectionSequence) читают массив questions.
 * Перенесённые вопросы вставляются ПОСЛЕ последнего вопроса целевого раздела,
 * поэтому нумерация Q<n>, порядок в панели и порядок карточек в ряду совпадают.
 */
const HD_ROW_GAP_X=72;      // тот же зазор, что у автораскладки v238
const HD_ROW_GAP_Y=32;      // зазор между рядами карточек одного раздела
const HD_ROW_MIN_LEFT=80;
const HD_ROW_MIN_TOP=120;

/* Размер карточки: из уже отрисованного DOM (высота зависит от числа
   вариантов и длины текста), с фолбэком на расчёт из app-builder-core v232. */
function hdCardBoxSize(q){
    const el=document.querySelector(`#canvasStage .node[data-id="${Number(q&&q.id)}"]`);
    const w=el&&el.offsetWidth>0?el.offsetWidth:(typeof HD_NODE_WIDTH==='number'?HD_NODE_WIDTH:285);
    const h=el&&el.offsetHeight>0?el.offsetHeight:(typeof hdNodeCardHeight==='function'?hdNodeCardHeight(q):205);
    return {w,h};
}
/* v264 — ширина, в которую обязан уместиться ряд карточек раздела: видимая
   часть холста минус поля. Возвращает Infinity, если измерить нечего (панель
   ещё нулевой ширины) — тогда получается один ряд, как раньше. */
function hdSectionRowMaxWidth(){
    const wrap=document.getElementById('canvasWrapper');
    const scale=(typeof zoom==='number'&&zoom>0)?zoom:1;
    const width=wrap&&wrap.clientWidth>0?wrap.clientWidth/scale:0;
    return width>0?Math.max(600,width-160):Infinity;
}
/* Раскладка карточек одного раздела рядами: карточка добавляется в текущий
   ряд, пока ряд не станет шире maxWidth; иначе начинается следующий ряд с тем
   же левым полем и зазором HD_ROW_GAP_Y. Внутри ряда карточки разной высоты
   центрируются по оси ряда (выход справа и вход слева соседей на одной высоте,
   поэтому стрелка внутри ряда остаётся горизонтальной). left/top — левый
   верхний угол первого ряда; без них ряд остаётся на месте (самая левая и самая
   верхняя карточка раздела). Возвращает true, если координаты изменились. */
function hdArrangeSectionRow(sid,options){
    const id=Number(sid);
    const qs=questions.filter(q=>Number(q.sectionId)===id);
    if(!qs.length)return false;
    const opts=options||{};
    const boxes=qs.map(hdCardBoxSize);
    const rawLeft=Number.isFinite(opts.left)?opts.left:Math.min(...qs.map(q=>Number(q.x)||0));
    const rawTop=Number.isFinite(opts.top)?opts.top:Math.min(...qs.map(q=>Number(q.y)||0));
    const left=Math.round(Math.max(10,rawLeft));
    const top=Math.round(Math.max(10,rawTop));
    const maxWidth=Number.isFinite(opts.maxWidth)?Math.max(240,opts.maxWidth):Infinity;
    const rows=[];
    let current=null;
    qs.forEach((q,i)=>{
        if(current&&current.width+HD_ROW_GAP_X+boxes[i].w>maxWidth)current=null;
        if(!current){current={items:[],width:0};rows.push(current)}
        current.width+=(current.items.length?HD_ROW_GAP_X:0)+boxes[i].w;
        current.items.push(i);
    });
    let cursorY=top;
    let changed=false;
    rows.forEach(row=>{
        const rowHeight=Math.max(...row.items.map(i=>boxes[i].h));
        let cursorX=left;
        row.items.forEach(i=>{
            const q=qs[i];
            const x=Math.round(cursorX);
            const y=Math.round(cursorY+(rowHeight-boxes[i].h)/2);
            if(Number(q.x)!==x||Number(q.y)!==y){q.x=x;q.y=y;changed=true}
            cursorX+=boxes[i].w+HD_ROW_GAP_X;
        });
        cursorY+=rowHeight+HD_ROW_GAP_Y;
    });
    return changed;
}
/* Рамка раздела в реальном DOM (единицы холста: #canvasStage — offsetParent). */
function hdSectionFrameBox(sid){
    const el=document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${Number(sid)}"]`);
    if(!el||!el.offsetWidth)return null;
    return {x:el.offsetLeft,y:el.offsetTop,w:el.offsetWidth,h:el.offsetHeight};
}
/* Левый верхний угол РЯДА карточек, соответствующий текущей рамке раздела
   (рамка отстоит от карточки на 36 px слева и 64 px сверху). */
function hdSectionFrameAnchor(sid){
    const box=hdSectionFrameBox(sid);
    if(box)return {left:Math.round(box.x+36),top:Math.round(box.y+64)};
    return hdSectionRowAnchor(sid);
}
/* Правый край РАМКИ раздела после раскладки: у раздела с карточками рамка
   отступает от крайней карточки на SECTION_SIDE_PAD (36 px), у пустого —
   рамка и есть его видимый размер. Нужен, чтобы поставить соседний раздел
   справа с гарантированным зазором. */
function hdSectionFrameRight(sid){
    const id=Number(sid);
    const qs=questions.filter(q=>Number(q.sectionId)===id);
    if(qs.length)return Math.max(...qs.map(q=>Number(q.x)+hdCardBoxSize(q).w))+36;
    const box=hdSectionFrameBox(id);
    return box?box.x+box.w:null;
}
/* Точка, от которой начинается ряд раздела: позиция первой карточки, а для
   пустого раздела — внутренняя точка его рамки (рамка есть всегда: у раздела
   без вопросов renderNodes рисует 320×205). excludeIds — вопросы, которые
   сейчас переносятся: их координаты к целевому разделу отношения не имеют. */
function hdSectionRowAnchor(sid,excludeIds){
    const id=Number(sid);
    const skip=excludeIds instanceof Set?excludeIds:new Set([]);
    const qs=questions.filter(q=>Number(q.sectionId)===id&&!skip.has(Number(q.id)));
    if(qs.length){
        return {left:Math.min(...qs.map(q=>Number(q.x)||0)),top:Math.min(...qs.map(q=>Number(q.y)||0))};
    }
    const frame=document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${id}"]`);
    if(frame&&frame.offsetWidth>0){
        return {left:Math.max(18,frame.offsetLeft+36),top:Math.max(82,frame.offsetTop+64)};
    }
    return {left:HD_ROW_MIN_LEFT,top:HD_ROW_MIN_TOP};
}
/* Общий финал переноса: раскладка целевого раздела и уплотнение исходных.
   Координаты не «додумываются» из предыдущей раскладки, поэтому повторный
   вызов на уже разложенных разделах ничего не меняет. */
/* Общий финал переноса (v258). Оставлен для совместимости: раскладку после
   переноса теперь делает hdApplySectionLayoutAfterMove (v264), у которого есть
   правило «пустой раздел встаёт справа от источника». */
function hdRelayoutSectionsAfterMove(targetId,targetAnchor,sourceIds){
    if(targetAnchor)hdArrangeSectionRow(targetId,targetAnchor);
    const seen=new Set([Number(targetId)]);
    (Array.isArray(sourceIds)?sourceIds:[]).forEach(sid=>{
        const id=Number(sid);
        if(!id||seen.has(id))return;
        seen.add(id);
        hdArrangeSectionRow(id);
    });
}
/* v264 — правила размещения разделов при переносе вопросов.
   Что было. В пустой раздел перенесли вопросы — раздел оставался на своём
   «пустом» месте (первая колонка, ниже всех), а исходный раздел, наоборот,
   уезжал вправо, потому что уплотнялся вокруг оставшихся карточек. В итоге
   взгляд на холст не совпадал с ожиданием: раздел-приёмник оказывался сильно
   ниже и левее, а исходный — на его прежнем месте справа. Стрелки при этом
   шли вниз через весь холст.
   Что стало:
     • исходный раздел уплотняется на СВОЁМ месте (якорь — его прежняя рамка);
     • если целевой раздел был пустым (только что созданный «＋ Раздел»), он
       ПЕРЕЕЗЖАЕТ и встаёт справа от источника на той же вертикали с зазором
       HD_SECTION_GAP_X; его карточки раскладываются рядами, как автораскладка;
     • если целевой раздел уже существовал, он остаётся на месте, карточки
       раскладываются в нём ровно, исходный уплотняется;
     • наложений не остаётся: раскладка идёт от рамок разделов, а renderNodes и
       normalizeSectionLayout пересчитывают рамки из новых позиций карточек.
   Снимок истории снимается ДО правок, поэтому «Отменить» возвращает и модель,
   и раскладку. */
const HD_SECTION_GAP_X=32;   // зазор между рамками разделов по горизонтали
function hdApplySectionLayoutAfterMove(ctx){
    const targetId=Number(ctx.targetId);
    const maxWidth=Number.isFinite(ctx.maxWidth)?ctx.maxWidth:Infinity;
    /* 1. Исходные разделы уплотняются на своих прежних местах. */
    (ctx.sourceIds||[]).forEach(sid=>{
        const id=Number(sid);
        if(!id||id===targetId)return;
        const anchor=ctx.sourceAnchors&&ctx.sourceAnchors.get(id);
        if(anchor)hdArrangeSectionRow(id,{left:anchor.left,top:anchor.top,maxWidth});
    });
    /* 2. Целевой раздел. */
    const target=sections.find(s=>Number(s.id)===targetId);
    let anchor=null;
    if(ctx.targetWasEmpty){
        const sourceId=(ctx.sourceIds||[])[0];
        const frame=ctx.sourceFrame||(sourceId!=null?hdSectionFrameBox(sourceId):null);
        const base=frame||{x:HD_ROW_MIN_LEFT,y:HD_ROW_MIN_TOP,w:320,h:205};
        /* Правый край рамки источника после уплотнения + зазор HD_SECTION_GAP_X
           → левый край рамки целевого раздела; карточки внутри рамки начинаются
           на SECTION_SIDE_PAD (36 px) правее. */
        const sourceRight=sourceId!=null?hdSectionFrameRight(sourceId):null;
        const frameRight=sourceRight!=null?sourceRight:base.x+base.w;
        anchor={left:Math.round(frameRight+HD_SECTION_GAP_X+36),top:Math.round(base.y+64)};
    }else if(ctx.targetFrame){
        anchor={left:Math.round(ctx.targetFrame.x+36),top:Math.round(ctx.targetFrame.y+64)};
    }else{
        anchor=hdSectionRowAnchor(targetId);
    }
    if(target){
        target.__canvasAnchorX=anchor.left;
        target.__canvasAnchorY=anchor.top-64;
    }
    hdArrangeSectionRow(targetId,{left:anchor.left,top:anchor.top,maxWidth});
}

/* Тост о переносе. Один вопрос называется своим отображаемым номером
   (Q3), несколько — количеством. */
function hdMoveQuestionsToast(target,count,removedLinks,codes){
    const title=(target&&target.title)||('Раздел '+(target&&target.id!=null?target.id:''));
    const tail=removedLinks?', входящие связи отменены':'';
    if(count===1&&Array.isArray(codes)&&codes.length)return `${codes[0]} перемещён в «${title}»${tail}`;
    return `Перенесён${count>1?'о':''} ${count} ${plural(count,'вопрос','вопроса','вопросов')} в «${title}»${tail}`;
}
/* Вопросы, уже находящиеся в целевом разделе, отбрасываются молча. Вопросы
   переносятся в конец целевого раздела (в модель), затем разделы
   раскладываются заново — см. блок v264 «правила размещения разделов» выше. */
function hdMoveQuestionsToSection(ids,sid){
    const target=sections.find(x=>Number(x.id)===Number(sid));
    if(!target)return false;
    const wanted=new Set((Array.isArray(ids)?ids:[]).map(Number));
    const moved=hdQuestionDisplayOrder().filter(id=>wanted.has(id)).map(id=>questions.find(q=>Number(q.id)===id)).filter(q=>q&&Number(q.sectionId)!==Number(target.id));
    if(!moved.length)return false;
    const targetId=Number(target.id);
    const movedSet=new Set(moved.map(q=>Number(q.id)));
    const sourceIds=[...new Set(moved.map(q=>Number(q.sectionId)))];
    /* Якоря и состояние считаем до правок: раздел должен остаться там, где он
       был. targetWasEmpty — раздел был пустым (только что созданный «＋
       Раздел» или опустевший): такой раздел переезжает к источнику справа. */
    const targetWasEmpty=questions.filter(q=>Number(q.sectionId)===targetId&&!movedSet.has(Number(q.id))).length===0;
    const targetFrame=hdSectionFrameBox(targetId);
    const sourceFrame=sourceIds.length?hdSectionFrameBox(sourceIds[0]):null;
    const sourceAnchors=new Map(sourceIds.map(id=>[id,hdSectionFrameAnchor(id)]));
    if(typeof captureBuilderHistory==='function')captureBuilderHistory();
    const rest=questions.filter(q=>!movedSet.has(Number(q.id)));
    let insertAt=rest.length;
    for(let i=rest.length-1;i>=0;i--){if(Number(rest[i].sectionId)===targetId){insertAt=i+1;break}}
    rest.splice(insertAt,0,...moved);
    questions=rest;
    moved.forEach(q=>{q.sectionId=targetId});
    const before=rules.length;
    rules=rules.filter(r=>!movedSet.has(Number(r.to))||movedSet.has(Number(r.from)));
    target.collapsed=false;
    selectedQuestionId=moved[moved.length-1].id;
    selectedSectionId=targetId;
    hdClearQuestionSelection();
    hdApplySectionLayoutAfterMove({
        targetId,targetWasEmpty,targetFrame,sourceFrame,sourceIds,sourceAnchors,
        maxWidth:hdSectionRowMaxWidth()
    });
    render();
    if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw(true);
    else if(typeof window.hdSyncCanvasExtent==='function')window.hdSyncCanvasExtent();
    showToast(hdMoveQuestionsToast(target,moved.length,before!==rules.length));
    return true;
}

function render(){renderList();renderNodes();renderSvg();renderPanel()}
/* v277 — клик по разделу в левой панели переводит холст к этому разделу.
   Рамка раздела — обычный блок на #canvasStage, а прокручивается #canvasWrapper,
   поэтому координаты блока (layout-единицы) переводятся в прокрутку умножением
   на масштаб холста: нужна точка, где ЦЕНТР рамки совпадёт с центром видимой
   области холста. Прокрутка ограничивается реальными пределами (scrollWidth /
   scrollHeight от масштабированного холста). Прокрутка плавная; если рамка уже
   стоит по центру (±2 px) — не дёргаем холст вообще, чтобы клик по разделу не
   считался «перемещением» при переименовании и перетаскивании.
   Возвращает true, если рамка нашлась (используется в проверках).
   v278 — общая прокрутка к прямоугольнику на холсте: и раздел (v277), и карточка
   вопроса (ниже) считаются одинаково — центр прямоугольника в центр видимой
   области, с ограничением пределами прокрутки. */
function hdScrollCanvasToBox(box){
    const wrap=document.getElementById('canvasWrapper');
    if(!wrap||!box)return false;
    const z=(typeof zoom==='number'&&zoom>0)?zoom:1;
    const maxLeft=Math.max(0,wrap.scrollWidth-wrap.clientWidth);
    const maxTop=Math.max(0,wrap.scrollHeight-wrap.clientHeight);
    const nextLeft=Math.max(0,Math.min(maxLeft,(box.left+box.w/2)*z-wrap.clientWidth/2));
    const nextTop=Math.max(0,Math.min(maxTop,(box.top+box.h/2)*z-wrap.clientHeight/2));
    if(Math.abs(nextLeft-wrap.scrollLeft)<2&&Math.abs(nextTop-wrap.scrollTop)<2)return true;
    if(typeof wrap.scrollTo==='function'){
        try{wrap.scrollTo({left:Math.round(nextLeft),top:Math.round(nextTop),behavior:'smooth'});return true}catch(scrollError){/* старый движок */}
    }
    wrap.scrollLeft=Math.round(nextLeft);
    wrap.scrollTop=Math.round(nextTop);
    return true;
}
/* v278 — короткая «вспышка» элемента, к которому прокрутили холст: подсветка
   снимается сама через 1,4 с (CSS — блок v278 в конце css/08). Нужна, чтобы
   после двойного клика было видно, куда именно прыгнул холст. */
let hdScrollFocusTimer=0;
function hdFlashCanvasElement(el){
    if(!el||!el.classList||typeof el.classList.add!=='function')return;
    document.querySelectorAll('#canvasStage .hd-scroll-focus').forEach(node=>node.classList.remove('hd-scroll-focus'));
    el.classList.add('hd-scroll-focus');
    if(hdScrollFocusTimer)clearTimeout(hdScrollFocusTimer);
    hdScrollFocusTimer=setTimeout(()=>{
        hdScrollFocusTimer=0;
        el.classList.remove('hd-scroll-focus');
    },1400);
}
/* v277 — прокрутка холста к рамке раздела (координаты рамки → общий помощник). */
function hdScrollCanvasToSection(sid){
    const wrap=document.getElementById('canvasWrapper');
    if(!wrap)return false;
    const id=Number(sid);
    if(!isFinite(id))return false;
    const block=document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${id}"]`);
    if(!block)return false;
    return hdScrollCanvasToBox({
        left:parseFloat(block.style.left)||0,
        top:parseFloat(block.style.top)||0,
        w:block.offsetWidth||0,
        h:block.offsetHeight||0
    });
}
window.hdScrollCanvasToSection=hdScrollCanvasToSection;
/* v278 — двойной клик по строке вопроса в левой панели прокручивает холст к
   карточке этого вопроса (то, что v277 сделала для раздела). Координаты берутся
   из самой карточки на #canvasStage (layout-единицы, как у рамки раздела); если
   карточки ещё нет в DOM (например, вопрос только что добавлен и render не
   успел) — из модели, с обычным размером карточки. Возвращает true, если
   карточка нашлась. Одинарный клик по вопросу по-прежнему только выбирает. */
function hdScrollCanvasToQuestion(id){
    const qid=Number(id);
    if(!isFinite(qid))return false;
    const node=document.querySelector(`#canvasStage .node[data-id="${qid}"]`);
    const q=questions.find(x=>Number(x.id)===qid)||null;
    let box=null;
    if(node)box={left:parseFloat(node.style.left)||0,top:parseFloat(node.style.top)||0,w:node.offsetWidth||0,h:node.offsetHeight||0};
    else if(q)box={left:Number(q.x)||0,top:Number(q.y)||0,w:285,h:150};
    if(!box)return false;
    const ok=hdScrollCanvasToBox(box);
    if(ok&&node)hdFlashCanvasElement(node);
    return ok;
}
window.hdScrollCanvasToQuestion=hdScrollCanvasToQuestion;
/* Выделение вопроса и прокрутка холста к нему — действие двойного клика. */
function hdFocusCanvasQuestion(q){
    if(!q)return false;
    const qid=Number(q.id);
    const sameQuestion=Number(selectedQuestionId)===qid;
    if(!sameQuestion){selectedQuestionId=qid;selectedSectionId=Number(q.sectionId);render()}
    else if(Number(selectedSectionId)!==Number(q.sectionId)){selectedSectionId=Number(q.sectionId);render()}
    return hdScrollCanvasToQuestion(qid);
}
function hdFocusCanvasSection(s){
    if(!s)return false;
    if(Number(selectedSectionId)!==Number(s.id)){selectedSectionId=Number(s.id);render()}
    const ok=hdScrollCanvasToSection(s.id);
    if(ok)hdFlashCanvasElement(document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${Number(s.id)}"]`));
    return ok;
}
/* v278 — двойной клик по строке левой панели.
   Одинарный клик остаётся прежним (выбор строки/раздела, переименование), а
   двойной — прокручивает холст к соответствующей карточке или рамке. Слушатель
   вешается ОДИН раз на контейнер #sectionList (делегирование): renderList()
   перерисовывает только содержимое списка, поэтому обработчик переживает
   перерисовки, а drag строки (mousedown/mousemove/mouseup) и inline-
   переименование (input внутри шапки) его не задевают — клики по интерактивным
   детям панели игнорируются.
   Это СТРАХОВОЧНЫЙ путь: после клика список пересобирается, и нативный dblclick
   браузер отправляет уже отсоединённому узлу (до контейнера он не доходит),
   поэтому штатно двойной клик распознают сами обработчики click через
   hdIsDoubleClick. Делегирование остаётся на случай, если клик когда-нибудь
   перестанет перерисовывать список; повторная прокрутка идемпотентна. */
const HD_DBLCLICK_IGNORE='button,input,textarea,select,label,.section-drag,.q-check,.question-delete,.collapse-btn,.section-index-btn,.section-delete-left,.q-number';
function hdBindCanvasDblClick(list){
    if(!list||list.dataset.hdCanvasDblClick==='1')return false;
    list.dataset.hdCanvasDblClick='1';
    list.addEventListener('dblclick',e=>{
        const target=e.target;
        if(!target||typeof target.closest!=='function')return;
        if(target.closest(HD_DBLCLICK_IGNORE))return;
        const row=target.closest('.question-item');
        if(row&&list.contains(row)){
            const qid=Number(row.dataset.questionId);
            const q=questions.find(x=>Number(x.id)===qid);
            if(q){e.preventDefault();hdFocusCanvasQuestion(q)}
            return;
        }
        const head=target.closest('.section-head');
        if(head&&list.contains(head)){
            const index=[...list.querySelectorAll('.section-head')].indexOf(head);
            const section=index>=0?sections[index]:null;
            if(section){e.preventDefault();hdFocusCanvasSection(section)}
        }
    });
    return true;
}
window.hdBindCanvasDblClick=hdBindCanvasDblClick;

function renderList(){
    hdPruneQuestionSelection();
    const list=document.getElementById('sectionList');list.innerHTML='';const qc=document.getElementById('questionCount'); if(qc)qc.textContent=questions.length;
    sections.forEach((s,si)=>{
        const wrap=document.createElement('div');wrap.className='structure-section';
        const head=document.createElement('div');head.className='section-head'+(s.id===selectedSectionId?' active':'');head.innerHTML=`<button class="collapse-btn" onclick="event.stopPropagation();toggleSection(${s.id})">${s.collapsed?'＋':'−'}</button><span class="section-drag" draggable="true" role="button" tabindex="0" data-section-id="${s.id}" aria-label="Переместить раздел" title="Перетащите, чтобы изменить порядок раздела" onclick="event.stopPropagation()">⋮⋮</span><div class="section-title-wrap"><button class="section-index section-index-btn" type="button" title="Изменить название раздела" aria-label="Изменить название раздела" onclick="event.stopPropagation();startSectionRename(${s.id})">${String(si+1).padStart(2,'0')}</button><input data-section-id="${s.id}" value="${escapeAttr(s.title)}" onclick="event.stopPropagation()" onchange="renameSection(${s.id},this.value)"><button class="section-delete-left" type="button" title="Удалить раздел" aria-label="Удалить раздел" onclick="event.stopPropagation();deleteSection(${s.id})">×</button></div>`;
        head.onclick=event=>{selectedSectionId=s.id;renderList();hdScrollCanvasToSection(s.id);
            /* v278: двойной клик по шапке раздела — то же, что одинарный, плюс
               вспышка-подсветка рамки, к которой приехал холст. Распознаётся тем
               же счётчиком, что и у строк вопроса (см. hdIsDoubleClick): нативное
               dblclick до контейнера не доходит из-за перерисовки списка. */
            if(hdIsDoubleClick('section',s.id,event&&event.detail))hdFlashCanvasElement(document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${s.id}"]`));};
        /* Как и раньше, drop на шапке раздела гасит действие браузера по
           умолчанию для любого перетаскивания; подсветка .drop-target — только
           для вопросов (один text/plain или группа application/x-hd-questions). */
        head.addEventListener('dragover',e=>{e.preventDefault();if(!hdDragHasQuestionPayload(e))return;e.dataTransfer.dropEffect='move';wrap.classList.add('drop-target')});
        head.addEventListener('dragleave',e=>{if(!head.contains(e.relatedTarget))wrap.classList.remove('drop-target')});
        head.addEventListener('drop',e=>hdDropQuestionsOnSection(e,wrap,s.id));
        wrap.addEventListener('dragover',e=>{if(!hdDragHasQuestionPayload(e))return;e.preventDefault();e.dataTransfer.dropEffect='move';wrap.classList.add('drop-target')});
        wrap.addEventListener('dragleave',e=>{if(!wrap.contains(e.relatedTarget))wrap.classList.remove('drop-target')});
        wrap.addEventListener('drop',e=>hdDropQuestionsOnSection(e,wrap,s.id));
        wrap.appendChild(head);
        /* v258: номер строки — не idx внутри раздела, а сквозной отображаемый
           номер (тот же, что на карточке холста и в заголовке правой панели).
           После удаления/переноса вопроса он пересчитывается без «дырок». */
        if(!s.collapsed){questions.filter(q=>q.sectionId===s.id).forEach(q=>{
            const qNumber=hdQuestionNumber(q.id);
            const selected=hdSelectedQuestionIds.has(Number(q.id));
            const item=document.createElement('div');
            item.className='question-item'+(q.id===selectedQuestionId?' active':'')+(selected?' is-selected':'');
            item.draggable=true;item.dataset.questionId=q.id;
            /* v237: выделенная группа едет под собственным MIME, text/plain не
               заполняется — иначе старые drop-обработчики перенесли бы один
               вопрос. Одиночный вопрос — прежний text/plain. */
            item.addEventListener('dragstart',e=>{
                const ids=hdQuestionDragIds(q.id);
                try{
                    e.dataTransfer.effectAllowed='move';
                    if(ids)e.dataTransfer.setData(HD_QUESTIONS_DRAG_MIME,JSON.stringify(ids));
                    else e.dataTransfer.setData('text/plain',String(q.id));
                }catch (err) { console.warn('[hd] подавленное исключение', err); }
                const dragIds=ids||[Number(q.id)];
                document.querySelectorAll('.question-item').forEach(row=>{if(dragIds.includes(Number(row.dataset.questionId)))row.classList.add('dragging')});
            });
            item.addEventListener('dragend',()=>{document.querySelectorAll('.question-item.dragging').forEach(row=>row.classList.remove('dragging'))});
            item.onclick=e=>hdHandleQuestionRowClick(e,q,s);
            item.innerHTML=`<div class="q-number">${qNumber}</div><div class="q-copy"><div class="q-text">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="type-badge">Q${qNumber} · ${typeLabel(q.type)}</div></div><button class="question-delete" type="button" title="Удалить вопрос" aria-label="Удалить вопрос" onclick="event.stopPropagation();deleteQuestion(${q.id})"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 8v10.5h8V8M6 8h12M10 8V5.5h4V8M9 11v5.5M12 11v5.5M15 11v5.5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg></button>`;
            /* Чекбокс — первая колонка строки. Клик гасит выбор строки и
               нативную установку: состояние хранит hdSelectedQuestionIds, а
               renderList строит checked заново. После перерисовки фокус
               возвращается на чекбокс того же вопроса (не «прыгает» в начало). */
            const check=document.createElement('label');check.className='q-check';
            const box=document.createElement('input');box.type='checkbox';box.className='q-check-box';box.checked=selected;box.setAttribute('aria-label',`Выбрать вопрос Q${qNumber}`);
            box.addEventListener('click',ev=>{ev.preventDefault();ev.stopPropagation();hdToggleQuestionSelection(q.id);hdQuestionFocusId=Number(q.id);renderList();});
            check.addEventListener('click',ev=>{ev.stopPropagation()});
            check.appendChild(box);item.insertBefore(check,item.firstChild);
            wrap.appendChild(item);
            if(hdQuestionFocusId===Number(q.id)){hdQuestionFocusId=null;try{box.focus()}catch (err) { console.warn('[hd] подавленное исключение', err); }}
        })}
        const add=document.createElement('button');add.className='section-add-question';add.onclick=()=>addQuestion(s.id);add.textContent='＋ Вопрос в раздел';wrap.appendChild(add);list.appendChild(wrap);
    });
    hdQuestionFocusId=null;
    hdBindCanvasDblClick(list);
    if(typeof hdRenderQuestionMultiPanel==='function')hdRenderQuestionMultiPanel();
}

function getPorts(q){
    if(q.type==='single'||q.type==='multiple')return(q.options||[]).map((opt,i)=>({id:'opt-'+i,index:i,label:opt||'Вариант ответа',answer:opt}));
    if(q.type==='yesno')return[{id:'yes',index:0,label:'Да',answer:'Да'},{id:'no',index:1,label:'Нет',answer:'Нет'}];
    return[{id:'any',index:null,label:'любой ответ',answer:''}];
}
function renderNodes(){
    const stage=document.getElementById('canvasStage');stage.querySelectorAll('.node,.section-canvas-label,.section-canvas-block').forEach(n=>n.remove());
    sections.forEach((s,i)=>{
        const qs=questions.filter(q=>q.sectionId===s.id);
        if(!qs.length)return;
        const minX=Math.min(...qs.map(q=>q.x)), maxX=Math.max(...qs.map(q=>q.x+270));
        const minY=Math.min(...qs.map(q=>q.y)), maxY=Math.max(...qs.map(q=>q.y+145));
        const block=document.createElement('div');
        block.className='section-canvas-block section-block-'+(i%6); block.dataset.sectionId=s.id;
        block.style.left=Math.max(10,minX-24)+'px';
        block.style.top=Math.max(56,minY-58)+'px';
        block.style.width=Math.max(318,maxX-minX+48)+'px';
        block.style.height=Math.max(205,maxY-minY+100)+'px';
        stage.appendChild(block);
        const lab=document.createElement('div');
        lab.className='section-canvas-label section-block-label-'+(i%6);
        lab.style.left=Math.max(18,minX-6)+'px';
        lab.style.top=Math.max(16,minY-48)+'px';
        lab.innerHTML=`<span>${String(i+1).padStart(2,'0')}</span><b>${escapeHtml(s.title)}</b>`;
        stage.appendChild(lab);
    });
    questions.forEach(q=>{
        const node=document.createElement('div');node.className='node'+(q.id===selectedQuestionId?' selected':'');node.style.left=q.x+'px';node.style.top=q.y+'px';node.dataset.id=q.id;
        const hasTop=rules.some(r=>r.from===q.id&&r.isFromTop);
        let portsHtml=getPorts(q).map(p=>`<div class="port-row"><span class="port-label">${escapeHtml(truncate(p.label,24))}</span><div class="port-dot${hasTop?' disabled':''}" data-port="out" data-id="${q.id}" data-option-index="${p.index==null?'':p.index}" data-answer="${escapeAttr(p.answer)}"></div></div>`).join('');
        node.innerHTML=`<div class="port-out-top" data-port="out-top" data-id="${q.id}" title="Выход вопроса"></div><div class="port-in" data-port="in" data-id="${q.id}"></div><div class="node-label">Q${hdQuestionNumber(q.id)}</div><div class="node-sublabel">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="node-ports">${portsHtml}</div>`;
        node.addEventListener('mousedown',startDragNode);stage.appendChild(node);
    });
}
function startDragNode(e){if(e.target.classList.contains('port-dot')||e.target.classList.contains('port-in')||e.target.classList.contains('port-out-top')||e.target.classList.contains('node-connect-zone'))return;const id=+e.currentTarget.dataset.id,q=questions.find(x=>x.id===id);if(!q)return;selectedQuestionId=id;selectedSectionId=q.sectionId;dragging={id,offsetX:(e.clientX-getStageRect().left)/zoom-q.x,offsetY:(e.clientY-getStageRect().top)/zoom-q.y};document.addEventListener('mousemove',onDragMove);document.addEventListener('mouseup',endDrag);renderList();renderPanel();
    /* v277: автоскролл при перетаскивании карточки к краю холста. */
    hdDragLastPoint={clientX:e.clientX,clientY:e.clientY};
    if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.start(hdDragLastPoint,()=>{if(hdDragLastPoint&&dragging)onDragMove(hdDragLastPoint)});
    e.preventDefault()}
/* v269 (производительность): геометрия холста кэшируется на время жеста.
   Раньше каждый mousemove читал getBoundingClientRect сразу после записи style
   у карточки — браузер был обязан пересчитать layout на каждое событие мыши
   (на слабой машине это десятки миллисекунд в кадр). Теперь во время drag/
   проведения связи прямоугольник берётся из кэша, а кэш живёт не дольше
   160 мс и сбрасывается при прокрутке, resize и колесе (зум), поэтому
   устаревшая геометрия не «залипает». */
let stageRectCache=null;
let stageRectCacheAt=0;
/* v277: последняя клиентская точка жеста перетаскивания карточки — нужна
   автоскроллу, чтобы «повторить» жест после прокрутки холста. */
let hdDragLastPoint=null;
function hdDropStageRect(){ stageRectCache=null; }
function getStageRect(){
    const now=(typeof performance!=='undefined'?performance.now():Date.now());
    const gesture=(typeof dragging!=='undefined'&&dragging)||(typeof tempConnection!=='undefined'&&tempConnection);
    if(gesture&&stageRectCache&&(now-stageRectCacheAt)<160)return stageRectCache;
    const stage=document.getElementById('canvasStage');
    const rect=stage?stage.getBoundingClientRect():{left:0,top:0,width:0,height:0,right:0,bottom:0,x:0,y:0};
    if(gesture){ stageRectCache=rect; stageRectCacheAt=now; }
    return rect;
}
if(typeof window!=='undefined'&&window.addEventListener){
    ['scroll','resize','wheel'].forEach(type=>window.addEventListener(type,hdDropStageRect,{passive:true,capture:true}));
}

/* v269 (производительность): размеры карточек на холсте измеряются тремя
   независимыми редакциями (measureQuestion, v77QuestionHeight, questionDomRect),
   каждая ищет .node по data-id и читает offsetWidth/offsetHeight. За один
   render() эти чтения повторяются десятки раз, и каждое после записи style
   заставляет браузер пересчитывать layout всего холста. Кэш живёт один кадр:
   значения внутри кадра одинаковы по определению, а на следующем кадре
   читаются заново, поэтому размеры карточек после правок остаются верными. */
window.hdCardSize=(function(){
    let cache=new Map();
    let scheduled=false;
    function reset(){ cache=new Map(); scheduled=false; }
    return function hdCardSize(id,fallbackW,fallbackH){
        if(!scheduled){
            scheduled=true;
            if(typeof requestAnimationFrame==='function')requestAnimationFrame(reset);
            else setTimeout(reset,16);
        }
        const key=String(id);
        const hit=cache.get(key);
        if(hit)return hit;
        const el=document.querySelector(`.node[data-id="${id}"]`);
        /* Карточки ещё нет в DOM — отдаём запасной размер, но НЕ кэшируем его:
           иначе расчёт, случившийся до вставки карточки, зафиксировал бы 205 px
           на весь кадр и рамка раздела осталась бы на 2–6 px ниже настоящей. */
        if(!el)return { w:fallbackW, h:fallbackH };
        const size={ w:el.offsetWidth, h:el.offsetHeight };
        cache.set(key,size);
        return size;
    };
})();
function onDragMove(e){
    if(dragging){hdDragLastPoint={clientX:e.clientX,clientY:e.clientY};const q=questions.find(x=>x.id===dragging.id);if(q){const r=getStageRect();q.x=(e.clientX-r.left)/zoom-dragging.offsetX;q.y=(e.clientY-r.top)/zoom-dragging.offsetY;const n=document.querySelector(`.node[data-id="${q.id}"]`);if(n){n.style.left=q.x+'px';n.style.top=q.y+'px'}scheduleSvg()}
        /* v277: карточка идёт к краю холста — холст едет за курсором. */
        if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.track(hdDragLastPoint)}
    if(tempConnection){const r=getStageRect();tempConnection.x=(e.clientX-r.left)/zoom;tempConnection.y=(e.clientY-r.top)/zoom;scheduleSvg()}
}
function endDrag(){dragging=null;hdDragLastPoint=null;if(window.hdCanvasAutoScroll)window.hdCanvasAutoScroll.stop();document.removeEventListener('mousemove',onDragMove);document.removeEventListener('mouseup',endDrag)}
/* v277 — автоскролл холста при перетаскивании.
   Пока курсор в «горячей зоне» HOT_ZONE (72 px, требования 60–80) у края
   #canvasWrapper, холст прокручивается в эту сторону со скоростью, зависящей от
   расстояния до края: у самой кромки MIN..MAX = 2..18 px за кадр, на границе
   зоны — минимум. Цикл — requestAnimationFrame, он живёт только пока курсор в
   зоне: вне зоны ни одного вызова прокрутки и ни одного лишнего кадра (при
   обычном движении track() лишь взводит rAF, который сразу выходит).
   onStep — «применить жест заново»: после прокрутки точка холста под
   неподвижным курсором смещается, и вызывающий код пересчитывает позицию
   карточки/стрелки. Дошли до края прокрутки — цикл останавливается сам. */
window.hdCanvasAutoScroll=(function(){
    const HOT_ZONE=72;
    const MIN_STEP=2;
    const MAX_STEP=18;
    let raf=0;
    let point=null;
    let onStep=null;
    function speed(dist){
        const t=Math.max(0,Math.min(1,dist/HOT_ZONE));
        return MIN_STEP+(MAX_STEP-MIN_STEP)*(1-t);
    }
    function frame(){
        raf=0;
        if(!point||!onStep)return;
        const wrap=document.getElementById('canvasWrapper');
        if(!wrap)return;
        const r=wrap.getBoundingClientRect();
        /* Курсор вышел за пределы холста (например, над панелью) — не крутим. */
        if(point.clientX<r.left||point.clientX>r.right||point.clientY<r.top||point.clientY>r.bottom)return;
        let dx=0,dy=0;
        const left=point.clientX-r.left,right=r.right-point.clientX;
        const top=point.clientY-r.top,bottom=r.bottom-point.clientY;
        if(left<HOT_ZONE)dx=-speed(left);
        else if(right<HOT_ZONE)dx=speed(right);
        if(top<HOT_ZONE)dy=-speed(top);
        else if(bottom<HOT_ZONE)dy=speed(bottom);
        if(!dx&&!dy)return;
        const beforeTop=wrap.scrollTop,beforeLeft=wrap.scrollLeft;
        const stepX=dx?Math.sign(dx)*Math.max(1,Math.round(Math.abs(dx))):0;
        const stepY=dy?Math.sign(dy)*Math.max(1,Math.round(Math.abs(dy))):0;
        wrap.scrollTop=beforeTop+stepY;
        wrap.scrollLeft=beforeLeft+stepX;
        if(wrap.scrollTop===beforeTop&&wrap.scrollLeft===beforeLeft)return;
        onStep();
        schedule();
    }
    function schedule(){
        if(raf)return;
        if(typeof requestAnimationFrame!=='function')return;
        raf=requestAnimationFrame(frame);
    }
    return {
        track(nextPoint){if(!nextPoint)return;point={clientX:nextPoint.clientX,clientY:nextPoint.clientY};schedule()},
        start(nextPoint,step){point=nextPoint?{clientX:nextPoint.clientX,clientY:nextPoint.clientY}:null;onStep=step||null;schedule()},
        stop(){point=null;onStep=null;if(raf&&typeof cancelAnimationFrame==='function')cancelAnimationFrame(raf);raf=0}
    };
})();
function scheduleSvg(){if(rafPending)return;rafPending=true;requestAnimationFrame(()=>{rafPending=false;renderSvg()})}

document.addEventListener('mousedown',e=>{
    // The final connection controller below owns all connection gestures.
    // Keep this legacy listener inert to prevent a second connection from
    // being created on the same mouse gesture.
    if(window.__hdCleanConnectionController)return;
    const isDot=e.target.classList.contains('port-dot'),isTop=e.target.classList.contains('port-out-top'),isSection=e.target.classList.contains('section-connect-port');
    if(!isDot&&!isTop&&!isSection)return;
    if(e.target.classList.contains('disabled'))return;
    const sectionId=isSection?Number(e.target.dataset.sectionId):null;
    const fromId=isSection?null:Number(e.target.dataset.id);
    tempConnection={fromId,fromSectionId:sectionId,answer:isTop?'':(e.target.dataset.answer||''),optionIndex:isTop?null:(e.target.dataset.optionIndex===''?null:Number(e.target.dataset.optionIndex)),x:0,y:0,isFromTop:isTop||isSection,isSectionSource:isSection};
    document.addEventListener('mousemove',onDragMove);document.addEventListener('mouseup',finishConnection);e.preventDefault();e.stopPropagation();
});
function finishConnection(e){
    document.removeEventListener('mousemove',onDragMove);document.removeEventListener('mouseup',finishConnection);
    if(!tempConnection)return;
    const el=document.elementFromPoint(e.clientX,e.clientY);
    const targetQuestion=el?.closest('.node');
    const targetSection=el?.closest('.section-canvas-block');
    if(targetQuestion){
        const toId=Number(targetQuestion.dataset.id);
        if(toId) connectFromTemp(toId,null);
    }else if(targetSection){
        const sid=Number(targetSection.dataset.sectionId);
        if(sid) connectFromTemp(null,sid);
    }
    tempConnection=null;render();
}
function connectFromTemp(toQuestionId=null,toSectionId=null){
    const sourceSectionId=tempConnection.fromSectionId||questions.find(q=>q.id===tempConnection.fromId)?.sectionId||null;
    const sourceQuestionId=tempConnection.fromId || (sourceSectionId?lastQuestionIdInSection(sourceSectionId):null);
    if(!sourceQuestionId)return;
    if(toSectionId){
        const targetQs=questions.filter(q=>q.sectionId===toSectionId);
        if(!targetQs.length){showToast('В разделе нет вопросов');return}
        if(sourceSectionId===toSectionId){showToast('Нельзя соединить раздел с самим собой');return}
        const targetFirst=targetQs[0].id;
        if(!addRuleSafe(sourceQuestionId,'',true,targetFirst,null))return;
        addSectionSequence(toSectionId);
        if(tempConnection.isSectionSource)addSectionSequence(sourceSectionId);
        return;
    }
    if(toQuestionId && toQuestionId!==sourceQuestionId){
        setRule(sourceQuestionId,tempConnection.answer,tempConnection.isFromTop&&!tempConnection.isSectionSource,toQuestionId,tempConnection.optionIndex);
    }
}
function lastQuestionIdInSection(sectionId){const qs=questions.filter(q=>q.sectionId===sectionId);return qs.length?qs[qs.length-1].id:null}
function addSectionSequence(sectionId){
    const qs=questions.filter(q=>q.sectionId===sectionId);
    for(let i=0;i<qs.length-1;i++){if(!getRule(qs[i].id,'',true, null) && !rules.some(r=>r.from===qs[i].id&&r.to===qs[i+1].id)){addRuleSafe(qs[i].id,'',true,qs[i+1].id,null,true)}}
}

function getRule(from,answer,top,optionIndex=null){
    return rules.find(r=>{
        if(r.from!==from || r.isFromTop!==top)return false;
        if(top)return true;
        if(r.optionIndex!=null && optionIndex!=null)return r.optionIndex===optionIndex;
        return r.answer===answer;
    });
}
function setRuleTarget(from,answer,top,to,optionIndex=null){setRule(+from,answer,!!top,+to,optionIndex===''||optionIndex==null?null:+optionIndex)}
function setRuleTargetByIndex(from,optionIndex,top,to){const q=questions.find(item=>Number(item.id)===Number(from));if(!q)return;const index=Number(optionIndex);const answer=q.type==='yesno'?(index===0?'Да':'Нет'):(q.options||[])[index]??'';setRule(+from,answer,!!top,+to,index);}
window.setRuleTargetByIndex=setRuleTargetByIndex;
function setRule(from,answer,isFromTop,to,optionIndex=null){
    from=Number(from);to=to==null||to===''?null:Number(to);isFromTop=!!isFromTop;
    // A question can use either one common exit or per-answer exits, never both.
    rules=rules.filter(r=>{
        if(Number(r.from)!==from)return true;
        if(isFromTop)return !r.isFromTop;
        if(r.isFromTop)return true;
        if(optionIndex!=null&&r.optionIndex!=null)return Number(r.optionIndex)!==Number(optionIndex);
        if(optionIndex!=null&&r.optionIndex==null)return r.answer!==answer;
        return r.answer!==answer;
    });
    if(to&&to!==from)rules.push({id:nextRId++,from,to,answer:answer||'',optionIndex:optionIndex==null?null:Number(optionIndex),isFromTop});
    render();
    return !!(to&&to!==from);
}

function getOutPort(q,answer,wr,optionIndex=null){const node=document.querySelector(`.node[data-id="${q.id}"]`);if(!node)return{x:q.x+300,y:q.y+40};for(const d of node.querySelectorAll('.port-dot')){const idx=d.dataset.optionIndex===''?null:Number(d.dataset.optionIndex);if(optionIndex!=null?idx===optionIndex:(d.dataset.answer||'')===(answer||'')){const r=d.getBoundingClientRect();return{x:(r.left-wr.left)/zoom,y:(r.top-wr.top)/zoom}}}return{x:q.x+300,y:q.y+50}}
function getTopPort(q,wr){const node=document.querySelector(`.node[data-id="${q.id}"]`);if(!node)return{x:q.x+300,y:q.y+30};const d=node.querySelector('.port-out-top'),r=d.getBoundingClientRect();return{x:(r.left-wr.left)/zoom,y:(r.top-wr.top)/zoom}}
function getInPort(q,wr){const node=document.querySelector(`.node[data-id="${q.id}"]`);if(!node)return{x:q.x,y:q.y+30};const r=node.querySelector('.port-in').getBoundingClientRect();return{x:(r.left-wr.left)/zoom,y:(r.top-wr.top)/zoom}}
function renderSvg(){
    const svg=document.getElementById('svgLayer'),stage=document.getElementById('canvasStage');if(!svg||!stage)return;const wr=stage.getBoundingClientRect();let content='<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#6F947F"/></marker></defs>';
    rules.forEach(r=>{const from=questions.find(q=>q.id===r.from),to=questions.find(q=>q.id===r.to);if(!from||!to)return;const a=r.isFromTop?getTopPort(from,wr):getOutPort(from,r.answer,wr,r.optionIndex),b=getInPort(to,wr);content+=`<path d="${buildPath(a,b)}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-linecap="round" marker-end="url(#arrow)" class="rule-path" onclick="deleteRule(${r.id})"/>`});
    if(tempConnection){const from=questions.find(q=>q.id===tempConnection.fromId);if(from){const a=tempConnection.isFromTop?getTopPort(from,wr):getOutPort(from,tempConnection.answer,wr,tempConnection.optionIndex);content+=`<path d="M ${a.x} ${a.y} L ${tempConnection.x} ${tempConnection.y}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-dasharray="8 6"/>`}}
    svg.innerHTML=content;
}
function buildPath(a,b){
    const dx=b.x-a.x, dy=b.y-a.y;
    // Same vertical level = clean horizontal connection.
    if(Math.abs(dy)<1.5){return`M ${a.x} ${a.y} L ${b.x} ${b.y}`;}
    // Different levels = smooth cubic transition.
    const span=Math.max(70,Math.abs(dx)*.55);
    const dir=dx>=0?1:-1;
    const bend=Math.max(24,Math.min(110,Math.abs(dy)*.22+18));
    const sign=dy>=0?1:-1;
    return`M ${a.x} ${a.y} C ${a.x+dir*span} ${a.y+sign*bend}, ${b.x-dir*span} ${b.y-sign*bend}, ${b.x} ${b.y}`;
}

/* ================= v232 — единый масштаб конструктора ================= */
/* Один источник истины для масштаба холста: дефолт 67% (было 75%, «на 10%
   поменьше») и минимум 40% (было 60%). Модули, загружаемые позже, читают эти
   константы с фолбэком `typeof X==='number'?X:...`, поэтому порядок <script>
   остаётся прежним. */
var HD_BUILDER_DEFAULT_ZOOM=.67;
var HD_BUILDER_MIN_ZOOM=.4;
var HD_BUILDER_MAX_ZOOM=1.6;

/* ================= v232 — расчётная геометрия карточки на холсте ================= */
/* Карточка вопроса (.node) растёт по числу вариантов ответа и по длине текста:
   рамка+отступы 3+15+14, строка «Qn» ~16, редактор вопроса (.node-question-editor:
   font:inherit от body 15 px, line-height 1.42, min-height 44), .node-ports
   (border 1 + padding-top 10), строка ответа — input .node-option-editor высотой
   28, зазор между строками 5. По этой оценке раскладка импорта, «Последовательно»
   и «Автораскладка» считают шаг сетки, чтобы карточки не наезжали друг на друга.
   Строка текста ≈ 30 символов (внутренняя ширина карточки ≈232 px), лишние
   строки добавляют по 21 px. */
var HD_NODE_WIDTH=285;
var HD_NODE_ROW_GAP=32;       // зазор между рядами карточек в одном разделе
var HD_NODE_SECTION_GAP=120;  // от низа последнего ряда раздела до верха следующего
function hdNodeCardHeight(q){
    const text=String((q&&q.text)||'').trim()||'Введите текст вопроса';
    const lines=Math.max(2,Math.ceil(text.length/30));
    let rows=1;
    if(q&&(q.type==='single'||q.type==='multiple'))rows=Math.max(1,(q.options||[]).length);
    else if(q&&q.type==='yesno')rows=2;
    const ports=11+rows*28+Math.max(0,rows-1)*5;
    // Вложенная картинка вопроса (.node-question-media) добавляет ~80 px.
    const media=q&&q.image?80:0;
    return Math.round(32+16+media+(44+Math.max(0,lines-2)*21)+ports);
}

function changeZoom(delta){zoom=Math.max(HD_BUILDER_MIN_ZOOM,Math.min(HD_BUILDER_MAX_ZOOM,+(zoom+delta).toFixed(2)));applyZoom()}
function resetZoom(){zoom=HD_BUILDER_DEFAULT_ZOOM;applyZoom()}
function applyZoom(){const stage=document.getElementById('canvasStage');if(!stage)return;stage.style.transform=`scale(${zoom})`;stage.style.transformOrigin='0 0';stage.style.width=(2400*zoom)+'px';stage.style.height=(1800*zoom)+'px';document.getElementById('zoomLabel').textContent=Math.round(zoom*100)+'%';renderSvg()}
function fitCanvas(){if(!questions.length){resetZoom();return}const wrap=document.getElementById('canvasWrapper');const minX=Math.min(...questions.map(q=>q.x)),maxX=Math.max(...questions.map(q=>q.x+310)),minY=Math.min(...questions.map(q=>q.y)),maxY=Math.max(...questions.map(q=>q.y+190));const sx=(wrap.clientWidth-80)/(maxX-minX),sy=(wrap.clientHeight-100)/(maxY-minY);zoom=Math.max(HD_BUILDER_MIN_ZOOM,Math.min(1.25,Math.min(sx,sy)));applyZoom();wrap.scrollTo({left:Math.max(0,minX*zoom-30),top:Math.max(0,minY*zoom-30),behavior:'smooth'})}
function toggleGrid(){gridEnabled=!gridEnabled;document.getElementById('gridToggle').classList.toggle('active',gridEnabled);document.getElementById('canvasWrapper').classList.toggle('grid-off',!gridEnabled)}

function makeSequential(){
    if(questions.length<2){showToast('Добавьте минимум два вопроса');return}
    rules=[];questions.forEach((q,i)=>{if(i<questions.length-1)rules.push({id:nextRId++,from:q.id,to:questions[i+1].id,answer:'',isFromTop:true})});
    autoLayout();showToast('Создана последовательная цепочка вопросов');
}
function autoLayout(){
    if(!questions.length)return;
    const adj={};questions.forEach(q=>adj[q.id]=[]);rules.forEach(r=>{if(adj[r.from])adj[r.from].push(r.to)});
    const indeg={};questions.forEach(q=>indeg[q.id]=0);rules.forEach(r=>{if(indeg[r.to]!=null)indeg[r.to]++});
    const queue=questions.filter(q=>indeg[q.id]===0).map(q=>q.id);const level={};queue.forEach(id=>level[id]=0);let guard=0;
    while(queue.length&&guard++<1000){const id=queue.shift();(adj[id]||[]).forEach(to=>{level[to]=Math.max(level[to]??0,(level[id]||0)+1);indeg[to]--;if(indeg[to]===0)queue.push(to)})}
    questions.forEach(q=>{if(level[q.id]==null)level[q.id]=0});const cols={};questions.forEach(q=>(cols[level[q.id]]??=[]).push(q));
    Object.keys(cols).forEach(l=>cols[l].forEach((id,i)=>{const q=questions.find(x=>x.id===id);q.x=80+i*390;q.y=100+Number(l)*300}));render();fitCanvas()
}

function isExampleValue(value){const v=String(value??'').trim();return !v||['Введите текст вопроса','Пример вопроса','Вариант 1','Вариант 2','Вариант 3','Вариант 4','Вариант 5'].includes(v)}

/* ── v261: баллы вариантов прямо в правой панели (только адаптивный режим) ──
 * Владелец просил ставить баллы рядом с вариантами ответа, не открывая
 * отдельный диалог. Поле появляется, только когда у опроса включён
 * адаптивный режим повторных прохождений: в обычном режиме веса не нужны
 * и лишний контрол в панели не показывается. Модель та же — q.optionWeights,
 * поэтому «Настройки вариантов» и подсчёт баллов видят те же значения.
 *
 * v264: балл — целое неотрицательное число 0…1000. Стрелки поля меняют
 * значение на 1 (step="1"), а ввод санитизируется ещё до попадания в модель:
 * beforeinput не пропускает минус, точку/запятую, «e», «+» и буквы; input
 * оставляет только цифры (дробная часть отбрасывается), поэтому «-5» → 5,
 * «2.5» → 2, «abc» → 0. Пустое поле на время ввода модели соответствует 0,
 * но DOM не перерисовывается и фокус не теряется; на blur значение
 * нормализуется в «0». Панель не перерисовывается ни на одном шаге.
 */
var HD_OPTION_WEIGHT_MAX=1000;

function hdBuilderAdaptiveMode(){
    try{
        const meta=(typeof surveyMeta==='object'&&surveyMeta)||{};
        const raw=meta.repeatMode??meta.repeat?.mode??'';
        return String(raw).trim().toLowerCase()==='adaptive';
    }catch(e){return false}
}

/* Оставляет только цифры; дробная часть («2.5», «2,5») отбрасывается, знаки,
   «e» и буквы удаляются. Возвращает строку — её же ставим в поле. */
function hdOptionWeightDigits(raw){
    const text=String(raw==null?'':raw);
    const head=text.split(/[.,]/)[0];
    return (head.match(/\d/g)||[]).join('');
}

function hdOptionWeightInt(value){
    const digits=hdOptionWeightDigits(value);
    if(!digits)return 0;
    const n=parseInt(digits,10);
    if(!Number.isFinite(n))return 0;
    return Math.min(HD_OPTION_WEIGHT_MAX,Math.max(0,n));
}

function hdOptionWeightValue(weights,index){
    const raw=Array.isArray(weights)?weights[index]:0;
    const n=Math.round(Number(raw));
    return Number.isFinite(n)?Math.min(HD_OPTION_WEIGHT_MAX,Math.max(0,n)):0;
}

/* «Сумма баллов вариантов: N» — живая сводка под подсказкой (если она есть).
   Считается по модели, поэтому обновляется и от стрелок, и от вставки. */
function hdOptionWeightTotal(q){
    if(!q||!Array.isArray(q.optionWeights))return 0;
    return q.optionWeights.reduce((sum,weight)=>{
        const n=Number(weight);
        return sum+(Number.isFinite(n)?n:0);
    },0);
}
function hdSyncOptionWeightSummary(q){
    if(typeof document==='undefined')return;
    const props=document.getElementById('properties');
    if(!props||!q)return;
    const total=hdOptionWeightTotal(q);
    props.querySelectorAll('[data-hd-option-weight-total]').forEach(el=>{
        el.textContent='Сумма баллов: '+total;
    });
}
function setOptionWeightInline(i,value){
    const q=getSel();
    if(!q)return;
    const index=Number(i);
    if(!Number.isInteger(index)||index<0)return;
    if(!Array.isArray(q.optionWeights))q.optionWeights=[];
    while(q.optionWeights.length<q.options.length)q.optionWeights.push(0);
    q.optionWeights.length=Math.max(q.options.length,index+1);
    q.optionWeights[index]=hdOptionWeightInt(value);
    hdSyncOptionWeightSummary(q);
    try{window.markSurveyDirty?.()}catch(e){}
}
/* Санитизация до вставки: минус, «+», «e», точка/запятая и буквы не попадают
   в поле. Вставка «-5»/«2.5» оставляет только цифры (5 и 2), одиночный
   нецифровой символ просто не вставляется. Для input[type=number] нет
   selectionStart, поэтому санитизированная строка заменяет значение целиком —
   ровно то, что ожидается от «вставки нечисла». */
function hdOptionWeightBeforeInput(event){
    const ev=event||(typeof window!=='undefined'?window.event:null);
    if(!ev)return;
    const type=String(ev.inputType||'');
    if(type!=='insertText'&&type!=='insertFromPaste'&&type!=='insertFromDrop')return;
    const data=String(ev.data==null?'':ev.data);
    if(!data)return;
    const digits=hdOptionWeightDigits(data);
    if(digits===data)return;
    if(typeof ev.preventDefault==='function')ev.preventDefault();
    const input=ev.target;
    if(!input||!digits)return;
    input.value=digits;
    input.dispatchEvent(new Event('input',{bubbles:true}));
}
/* Обработчик input: убирает нецифровые символы без перерисовки панели и
   без потери фокуса. Пустое значение разрешено — в модели это 0. */
function hdOptionWeightInput(index,input){
    if(!input)return;
    const raw=String(input.value==null?'':input.value);
    const digits=hdOptionWeightDigits(raw);
    if(digits!==raw){
        input.value=digits;
        try{input.setSelectionRange(digits.length,digits.length)}catch(e){}
    }
    setOptionWeightInline(index,digits);
}
/* На blur/change значение приводится к каноническому виду: целое 0…1000,
   пустое поле становится «0». Модель уже содержит число. */
function hdOptionWeightCommit(index,input){
    if(!input)return;
    const raw=String(input.value==null?'':input.value).trim();
    const value=raw?hdOptionWeightInt(raw):0;
    input.value=String(value);
    setOptionWeightInline(index,value);
}


function renderPanel(){
    const props=document.getElementById('properties'),q=getSel();
    if(q && isExampleValue(q.text) && q.text){ q.text=''; }
    const help='';
    if(!q){props.innerHTML=help+'<div class="empty-state"><b>Выберите вопрос</b><br>Здесь появятся настройки вопроса и переходов.</div>';props.insertAdjacentHTML('afterbegin','<button class="panel-collapse-btn right-collapse" type="button" onclick="toggleBuilderPanel(\'right\')" title="Свернуть панель">›</button>');return}
    const types=['single','multiple','scale','text','yesno'];
    const typeBtns=types.map(t=>`<button class="${q.type===t?'active':''}" onclick="setType('${t}')">${typeLabel(t)}</button>`).join('');
    let options='';
    const adaptiveMode=hdBuilderAdaptiveMode();
    if(q.type==='single'||q.type==='multiple'){
        if(adaptiveMode)options+='<div class="option-row-head" aria-hidden="true"><span class="option-head-handle"></span><span class="option-head-text">Вариант ответа</span><span class="option-head-weight">Балл</span><span class="option-head-delete"></span></div>';
        q.options.forEach((o,i)=>{const shown=isExampleValue(o)?'':o; const w=adaptiveMode?hdOptionWeightValue(q.optionWeights,i):0; const weight=adaptiveMode?`<label class="option-weight" title="Целое число баллов от 0 до 1000"><input type="number" min="0" max="1000" step="1" inputmode="numeric" pattern="[0-9]*" value="${w}" aria-label="Балл варианта ${i+1}" onbeforeinput="return hdOptionWeightBeforeInput(event)" oninput="hdOptionWeightInput(${i},this)" onchange="hdOptionWeightCommit(${i},this)" onblur="hdOptionWeightCommit(${i},this)"></label>`:''; options+=`<div class="option-row" draggable="true" data-option-index="${i}" title="Перетащите, чтобы изменить порядок"><span class="option-drag-handle" aria-hidden="true">⋮⋮</span><input value="${escapeAttr(shown)}" placeholder="Введите вариант ответа" oninput="updateOption(${i},this.value)">${weight}<button class="delete-btn option-remove" type="button" title="Удалить вариант ответа" aria-label="Удалить вариант ответа" onclick="removeOption(${i})"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 8v10.5h8V8M6 8h12M10 8V5.5h4V8M9 11v5.5M12 11v5.5M15 11v5.5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"></path></svg></button></div>`});
        options+='<button class="add-option-btn" onclick="addOption()">＋ Добавить вариант</button>';
        if(adaptiveMode)options+=`<div class="option-weight-hint"><span class="option-weight-hint-text">Баллы используются при повторных прохождениях: в короткое прохождение попадут вопросы с низким баллом.</span><span class="option-weight-hint-total" data-hd-option-weight-total>Сумма баллов: ${hdOptionWeightTotal(q)}</span></div>`;
    }else if(q.type==='scale') options=`<div class="field"><label>Диапазон шкалы</label><div class="range-fields"><input type="number" value="${q.scaleMin}" oninput="updateScale('scaleMin',this.value)"><span>до</span><input type="number" value="${q.scaleMax}" oninput="updateScale('scaleMax',this.value)"></div></div>`;
    else if(q.type==='yesno'){
        const w0=hdOptionWeightValue(q.optionWeights,0), w1=hdOptionWeightValue(q.optionWeights,1);
        options=adaptiveMode?`<div class="field"><label>Баллы ответов</label><div class="yesno-weights"><label>Да <input type="number" min="0" max="1000" step="1" inputmode="numeric" pattern="[0-9]*" value="${w0}" aria-label="Балл за ответ «Да»" onbeforeinput="return hdOptionWeightBeforeInput(event)" oninput="hdOptionWeightInput(0,this)" onchange="hdOptionWeightCommit(0,this)" onblur="hdOptionWeightCommit(0,this)"></label><label>Нет <input type="number" min="0" max="1000" step="1" inputmode="numeric" pattern="[0-9]*" value="${w1}" aria-label="Балл за ответ «Нет»" onbeforeinput="return hdOptionWeightBeforeInput(event)" oninput="hdOptionWeightInput(1,this)" onchange="hdOptionWeightCommit(1,this)" onblur="hdOptionWeightCommit(1,this)"></label></div><div class="option-weight-hint"><span class="option-weight-hint-text">Баллы используются при повторных прохождениях.</span><span class="option-weight-hint-total" data-hd-option-weight-total>Сумма баллов: ${hdOptionWeightTotal(q)}</span></div></div>`:'<div class="logic-subtitle">Следующий вопрос можно задать после ответа.</div>';
    }
    else options='<div class="logic-subtitle">Следующий вопрос можно задать после ответа.</div>';
    const targets='<option value="">— Завершить раздел / опрос —</option>'+questions.filter(x=>x.id!==q.id).map(x=>`<option value="${x.id}">Q${hdQuestionNumber(x.id)} · ${escapeHtml(truncate(x.text,34))}</option>`).join('');
    const row=(answer,label,top,optionIndex=null)=>{const r=getRule(q.id,answer,top,optionIndex), selected=r?`<option value="${r.to}" selected>Q${hdQuestionNumber(r.to)} · ${escapeHtml(truncate(questions.find(x=>x.id===r.to)?.text||'',30))}</option>`:'';const handler=optionIndex==null?`setRuleTarget(${q.id},'',${top},this.value,null)`:`setRuleTargetByIndex(${q.id},${optionIndex},${top},this.value)`;return`<div class="logic-row"><div class="logic-answer">${escapeHtml(label)}</div><select class="logic-select" onchange="${handler}">${selected}${targets}</select></div>`};
    let logic='';
    if(q.type==='single'||q.type==='multiple')q.options.forEach((o,i)=>logic+=row(o,'Ответ: '+(o||'Вариант '+(i+1)),false,i));
    else if(q.type==='yesno')logic+=row('Да','Ответ: Да',false,0)+row('Нет','Ответ: Нет',false,1);
    else logic+=row('','После ответа →',true,null);

    let conditional='';
    const cl=q.conditionLogic||{};
    if(q.type==='scale'){
        conditional=`<div class="condition-builder"><div class="condition-title">Условный переход по шкале</div><div class="condition-subtitle">Два направления: условие выполняется или не выполняется.</div><div class="condition-line"><span>Если ответ</span><select id="scaleOp" class="logic-select" aria-label="Оператор условия"><option value="gt" ${cl.operator==='gt'?'selected':''}>больше</option><option value="gte" ${cl.operator==='gte'?'selected':''}>не меньше</option><option value="lt" ${cl.operator==='lt'?'selected':''}>меньше</option><option value="lte" ${cl.operator==='lte'?'selected':''}>не больше</option><option value="eq" ${cl.operator==='eq'?'selected':''}>равен</option></select><input id="scaleValue" type="number" value="${cl.value??Math.ceil((q.scaleMin+q.scaleMax)/2)}"></div><div class="condition-target"><label>Тогда</label><select id="scaleTrue" aria-label="Переход, если условие выполнено">${targets}</select></div><div class="condition-target"><label>Иначе</label><select id="scaleFalse" aria-label="Переход иначе">${targets}</select></div><button class="condition-apply" onclick="setConditionalLogic(${q.id},'scale',document.getElementById('scaleOp').value,document.getElementById('scaleValue').value,document.getElementById('scaleTrue').value,document.getElementById('scaleFalse').value)">Применить условие</button></div>`;
    }else if(q.type==='multiple'){
        conditional=`<div class="condition-builder"><div class="condition-title">Условный переход для множественного выбора</div><div class="condition-subtitle">Выберите один вариант, который проверяется первым.</div><div class="condition-target"><label>Если выбран</label><select id="multipleOption" aria-label="Вариант ответа">${q.options.map((o,i)=>`<option value="${i}" ${Number(cl.optionIndex)===i?'selected':''}>${escapeHtml(o||'Вариант '+(i+1))}</option>`).join('')}</select></div><div class="condition-target"><label>Тогда</label><select id="multipleTrue" aria-label="Переход, если вариант выбран">${targets}</select></div><div class="condition-target"><label>Иначе</label><select id="multipleFalse" aria-label="Переход иначе">${targets}</select></div><button class="condition-apply" onclick="setConditionalLogic(${q.id},'multiple','selected','',document.getElementById('multipleTrue').value,document.getElementById('multipleFalse').value,document.getElementById('multipleOption').value)">Применить условие</button></div>`;
    }
    const con=rules.filter(r=>r.from===q.id).map(r=>{
        const dest=r.sectionTargetId?('Раздел · '+(sections.find(s=>Number(s.id)===Number(r.sectionTargetId))?.title||r.sectionTargetId)):hdQuestionCode(r.to);
        const label=r.kind==='condition'?r.conditionLabel:(r.isFromTop?'Общий выход':'«'+r.answer+'»');
        return `<div class="connection-item"><span>${escapeHtml(label)} → ${escapeHtml(dest)}</span><button onclick="deleteRule(${r.id})">×</button></div>`;
    }).join('');
    props.innerHTML=help+`<div class="question-panel-head"><h3>Вопрос ${hdQuestionCode(q.id)}</h3></div><div class="field"><label>Название раздела</label><input class="section-name-input" aria-label="Название раздела" data-section-id="${q.sectionId}" value="${escapeAttr(sections.find(s=>s.id===q.sectionId)?.title||'Раздел')}" placeholder="Введите название раздела" oninput="updateSectionTitle(${q.sectionId},this.value)"></div><div class="field section-select-field"><label>Раздел</label><div class="section-select-row"><select class="section-select" data-section-select-id="${q.sectionId}" onchange="moveQuestionToSection(${q.id},this.value)">${sections.map(s=>`<option class="section-select-option" data-section-id="${s.id}" value="${s.id}" ${s.id===q.sectionId?'selected':''}>${escapeHtml(s.title)}</option>`).join('')}</select></div></div><div class="field"><label>Тип вопроса</label><div class="type-selector">${typeBtns}</div></div><div class="field"><label>Текст вопроса</label><textarea oninput="updateText(this.value)" placeholder="Введите текст вопроса">${escapeHtml(isExampleValue(q.text)?'':q.text)}</textarea></div>${(q.type==='single'||q.type==='multiple')?`<div class="field"><label>Варианты ответа</label>${options}</div>`:options}<div class="logic-card"><div class="logic-title">Логика перехода</div><div class="logic-subtitle">Один вопрос использует один режим выхода: общий выход или выходы по вариантам. Каждый вариант может иметь не более одной связи. Несколько вопросов могут входить в один вопрос или раздел. Переход в раздел продолжается по его вопросам последовательно.</div>${logic}${conditional}${con?`<div class="connection-list">${con}</div>`:''}</div>`;
    props.insertAdjacentHTML('afterbegin','<button class="panel-collapse-btn right-collapse" type="button" onclick="toggleBuilderPanel(\'right\')" title="Свернуть панель">›</button>');
    // Restore selected conditional targets after rebuilding the panel.
    if(q.type==='scale'&&cl){const a=document.getElementById('scaleTrue'),b=document.getElementById('scaleFalse');const cr=rules.filter(r=>r.from===q.id&&r.kind==='condition');a.value=cr.find(r=>r.conditionBranch==='true')?.to||'';b.value=cr.find(r=>r.conditionBranch==='false')?.to||'';}
    if(q.type==='multiple'&&cl){const a=document.getElementById('multipleTrue'),b=document.getElementById('multipleFalse');const cr=rules.filter(r=>r.from===q.id&&r.kind==='condition');a.value=cr.find(r=>r.conditionBranch==='true')?.to||'';b.value=cr.find(r=>r.conditionBranch==='false')?.to||'';}
}

/* Перенос одного вопроса (перетаскивание карточки, строка левой панели,
   селект «Раздел» в правой панели). v258: место в целевом разделе больше не
   считается как «max(x)+320» — оба затронутых раздела раскладываются ровным
   рядом, поэтому наложений нет, а в исходном разделе не остаётся дырки.
   v264: правила размещения те же, что у группового переноса
   (hdApplySectionLayoutAfterMove): пустой раздел переезжает справа от
   источника, существующий остаётся на месте.
   Входящие связи на перенесённый вопрос отменяются (он сменил раздел), все
   остальные правила и id вопросов сохраняются. */
function moveQuestionToSection(qid,sid,fromPanel=false){
    const q=questions.find(x=>Number(x.id)===Number(qid));
    const target=sections.find(x=>Number(x.id)===Number(sid));
    if(!q||!target)return;
    const targetId=Number(target.id), oldId=Number(q.sectionId);
    if(oldId===targetId){selectedQuestionId=q.id;selectedSectionId=targetId;render();return}
    const movedId=Number(q.id);
    const targetWasEmpty=questions.filter(x=>Number(x.sectionId)===targetId&&Number(x.id)!==movedId).length===0;
    const targetFrame=hdSectionFrameBox(targetId);
    const sourceFrame=hdSectionFrameBox(oldId);
    const sourceAnchors=new Map([[oldId,hdSectionFrameAnchor(oldId)]]);
    if(typeof captureBuilderHistory==='function')captureBuilderHistory();
    /* Порядок модели: вопрос уходит в конец целевого раздела. */
    const rest=questions.filter(x=>Number(x.id)!==movedId);
    let insertAt=rest.length;
    for(let i=rest.length-1;i>=0;i--){if(Number(rest[i].sectionId)===targetId){insertAt=i+1;break}}
    rest.splice(insertAt,0,q);
    questions=rest;
    q.sectionId=targetId;
    // Links that pointed at this question from another section no longer make sense:
    // the card changed its section, so those routes are cancelled.
    const before=rules.length;
    rules=rules.filter(r=>Number(r.to)!==movedId||Number(r.from)===movedId);
    target.collapsed=false;
    selectedQuestionId=q.id;
    selectedSectionId=targetId;
    hdApplySectionLayoutAfterMove({
        targetId,targetWasEmpty,targetFrame,sourceFrame,sourceIds:[oldId],sourceAnchors,
        maxWidth:hdSectionRowMaxWidth()
    });
    render();
    if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw(true);
    if(fromPanel)showToast(hdMoveQuestionsToast(target,1,before!==rules.length,[hdQuestionCode(movedId)]));
    return true;
}

function preview(){const modal=document.getElementById('previewModal'),content=document.getElementById('previewContent');let html=`<div class="preview-title">${escapeHtml(surveyMeta.title||'Новый опрос')}</div>${surveyMeta.description?`<div class="preview-description">${escapeHtml(surveyMeta.description)}</div>`:''}`;sections.forEach(s=>{const qs=questions.filter(q=>q.sectionId===s.id);if(!qs.length)return;html+=`<div class="preview-section"><div class="preview-section-title">${escapeHtml(s.title)}</div>${qs.map((q,i)=>`<div class="preview-question"><h4>${i+1}. ${escapeHtml(q.text)}</h4>${q.type==='single'||q.type==='multiple'?(q.options||[]).map(o=>`<div class="preview-option">○ ${escapeHtml(o)}</div>`).join(''):q.type==='yesno'?'<div class="preview-option">○ Да</div><div class="preview-option">○ Нет</div>':q.type==='scale'?`<div class="preview-option">${q.scaleMin} — ${q.scaleMax}</div>`:'<div class="preview-option">Введите ответ…</div>'}</div>`).join('')}</div>`});if(!questions.length)html+='<div class="empty-state">Добавьте хотя бы один вопрос.</div>';content.innerHTML=html;modal.classList.add('open');modal.setAttribute('aria-hidden','false')}
function closePreview(){const m=document.getElementById('previewModal');m.classList.remove('open');m.setAttribute('aria-hidden','true')}
function saveSurvey(){
    if(!surveyMeta.title)return showToast('Сначала создайте опрос');
    const id=currentSurveyId||uid();surveyMeta.nextQuestionId=Math.max(Number(surveyMeta.nextQuestionId)||1,Number(nextQId)||1,...questions.map(q=>(Number(q.id)||0)+1));const existing=surveys.find(s=>s.id===id);const survey={id,meta:JSON.parse(JSON.stringify(surveyMeta)),sections:JSON.parse(JSON.stringify(sections)),questions:JSON.parse(JSON.stringify(questions)),rules:JSON.parse(JSON.stringify(rules)),status:existing?.status||'draft',updatedAt:'Только что'};const idx=surveys.findIndex(s=>s.id===id);const next=surveys.slice();if(idx>=0)next[idx]=survey;else next.unshift(survey);if(!commitSurveyCollection(next))return;currentSurveyId=id;showToast('Опрос сохранён');renderDashboard();
}
/* ================= v240 — единый сборщик определения опроса ================= */
/*
 * Почему это появилось. «Сохранить» и «Опубликовать» собирали состояние
 * конструктора каждый своей копией кода: сохранение — в saveSurveyDraftV40
 * (builder-interaction-polish.js), публикация — в confirmPublishSurvey и в
 * hdCurrentSurveyPayload (app-auth-and-roles.js). Копии расходились в мелочах:
 * публикация не подтверждала ввод активного inline-редактора холста и не
 * нормализовала связи, поэтому в опубликованное определение могло уйти не то
 * состояние, что лежит на холсте (например, переходы rules, привязанные к
 * удалённому разделу, или связь, чей вопрос уже удалён).
 *
 * Теперь есть один сборщик — hdCollectSurveyDefinition(). Через него проходят
 * и черновик, и публикация, и серверный payload (обёртки в
 * builder-dialog-behavior.js). Он:
 *   – подтверждает ввод незавершённого inline-редактора (blur — это и есть
 *     коммит для .node-question-editor, .node-option-editor и названий
 *     разделов);
 *   – отдаёт глубокие копии meta/sections/questions/rules, так что дальнейшая
 *     перерисовка холста не может изменить уже собранный payload;
 *   – нормализует связи: числовые id, без правил на несуществующие вопросы,
 *     без маркеров удалённого раздела, терминальные правила (to: null) и
 *     условные ветвления сохраняются;
 *   – выравнивает surveyMeta.nextQuestionId, чтобы новые вопросы не получили
 *     занятый номер после восстановления черновика.
 */

/* Собираем определение только на странице конструктора: на других страницах
   surveyMeta/sections/questions/rules — пустые заготовки. */
function hdBuilderPageActive(){
    return !!(typeof document!=='undefined'&&document.body&&document.body.dataset&&document.body.dataset.page==='builder');
}

/* Подтверждает ввод активного inline-редактора холста и панели свойств.
   Возвращает true, если пришлось что-то подтверждать. */
function hdCommitBuilderEditors(){
    if(!hdBuilderPageActive())return false;
    const active=document.activeElement;
    if(!active||active===document.body)return false;
    if(typeof active.blur!=='function'||typeof active.closest!=='function')return false;
    if(!active.closest('#canvasStage, #properties, #sectionList, .section-canvas-block'))return false;
    try{active.blur()}catch(e){return false;}
    return true;
}

/* Нормализация связей перед сохранением и публикацией.
   Возвращает новый массив: исходные rules не меняются.
   – правило, у которого нет вопроса-источника или вопроса-цели, выбрасывается
     (сервер строит по нему переход в survey_transitions и такую связь теряет);
   – связь, у которой остался только маркер удалённого раздела, сохраняется, но
     без маркера — иначе renderSvg не находит порт раздела и стрелка не
     рисуется вовсе. Группа связи (sectionGroupId) не сбрасывается: иначе
     удаление видимой межраздельной связи перестало бы убирать её цепочку;
   – терминальные правила (to: null) и условные ветвления не трогаются. */
function hdRepairSurveyRules(ruleList, questionIds, sectionIds){
    const list=Array.isArray(ruleList)?ruleList:[];
    const knownQuestion=id=>!!questionIds&&Object.prototype.hasOwnProperty.call(questionIds,String(id));
    const knownSection=id=>!!sectionIds&&Object.prototype.hasOwnProperty.call(sectionIds,String(id));
    const repaired=[];
    list.forEach(rule=>{
        if(!rule||typeof rule!=='object')return;
        const from=Number(rule.from);
        if(!Number.isFinite(from)||from<=0||!knownQuestion(from))return;
        const hasTarget=rule.to!=null&&rule.to!=='';
        const to=hasTarget?Number(rule.to):null;
        if(hasTarget&&(!Number.isFinite(to)||!knownQuestion(to)))return;
        const fixed=Object.assign({},rule,{from,to});
        if(fixed.sectionSourceId!=null&&!knownSection(fixed.sectionSourceId))fixed.sectionSourceId=null;
        if(fixed.sectionTargetId!=null&&!knownSection(fixed.sectionTargetId))fixed.sectionTargetId=null;
        repaired.push(fixed);
    });
    return repaired;
}

/* v249: порог повторного прохождения у каждого вопроса. v255: у порога есть
   тип — процент от максимума (`percent`) или абсолютный балл (`absolute`).
   v272: поля больше не редактируются в конструкторе — порог задаётся в
   расписании прохождений (meta.repeatPlan). Здесь они только ЧИТАЮТСЯ:
   `hdNormalizeRepeatThreshold` оставлена для совместимости со старыми
   определениями, но в сборку она не вызывается — сохранение не добавляет,
   не удаляет и не зажимает `repeatThreshold`/`repeatThresholdMode`, поэтому
   «Сохранить» без правок не создаёт версию (v234), а серверный контракт
   (SurveyRepeatSelector/SurveyRepeatSettings) продолжает получать значения,
   которые были в определении.
   Контракт с сервером:
     – оба поля необязательны: нет `repeatThreshold` — действует общий порог
       шаблона (процент или абсолют из survey_templates.repeat_low_score_absolute);
     – `repeatThresholdMode` = 'percent' | 'absolute';
     – `repeatThreshold` в percent — целое 1…100 (0 остаётся допустимым только
       у определений v249–v254 без режима: «повторять всегда»), в absolute —
       целое 0…1000.
   Функция работает с уже скопированным массивом вопросов. */
function hdRepeatThresholdMode(question){
    const mode=String(question&&question.repeatThresholdMode==null?'':question.repeatThresholdMode).trim().toLowerCase();
    return mode==='percent'||mode==='absolute'?mode:'';
}
function hdRepeatThresholdInt(value){
    const text=String(value==null?'':value).trim();
    if(!text)return null;
    const n=Math.round(Number(text));
    return Number.isFinite(n)?n:null;
}
/* Только чтение: нормализует копию вопроса отдельно, ни к чему не подключается. */
function hdNormalizeRepeatThreshold(question){
    if(!question||typeof question!=='object')return;
    const mode=hdRepeatThresholdMode(question);
    if(mode)question.repeatThresholdMode=mode;
    else delete question.repeatThresholdMode;
    const n=hdRepeatThresholdInt(question.repeatThreshold);
    if(n===null){delete question.repeatThreshold;return;}
    if(mode==='absolute')question.repeatThreshold=Math.min(1000,Math.max(0,n));
    else if(mode==='percent')question.repeatThreshold=Math.min(100,Math.max(1,n));
    else question.repeatThreshold=Math.min(100,Math.max(0,n));
}
/* v264: в адаптивном режиме баллы вариантов в определении — целые числа.
   Поле «Балл» в правой панели уже даёт целые; нормализация нужна старым
   определениям (v249–v263 хранили 0.1-шаг) и редакциям из других диалогов,
   чтобы сервер не видел «изменение» из-за 2 и 2.0. Отрицательные значения
   не сглаживаются: их по-прежнему ловит валидация подсчёта. */
function hdNormalizeOptionWeights(question){
    if(!question||typeof question!=='object')return;
    if(!Array.isArray(question.optionWeights))return;
    question.optionWeights=question.optionWeights.map(weight=>{
        if(weight===''||weight==null)return weight;
        const n=Number(weight);
        return Number.isFinite(n)?Math.round(n):weight;
    });
}
/* v272: порог повтора у вопроса больше не пишется при сохранении. В адаптивном
   режиме остаются только целые баллы вариантов (v264); поля порога проходят
   через определение без изменений — ровно как в обычном режиме. */
function hdNormalizeRepeatThresholds(meta, questionList){
    const object=meta&&typeof meta==='object'?meta:{};
    const flat=object.repeatMode==null?'':String(object.repeatMode).trim().toLowerCase();
    const nested=object.repeat&&typeof object.repeat==='object'&&object.repeat.mode!=null
        ?String(object.repeat.mode).trim().toLowerCase()
        :'';
    if(flat!=='adaptive'&&nested!=='adaptive')return Array.isArray(questionList)?questionList:[];
    const list=Array.isArray(questionList)?questionList:[];
    list.forEach(hdNormalizeOptionWeights);
    return list;
}

/* Единый сбор текущего состояния конструктора. Возвращает новое определение,
   не связанное с живыми массивами холста. */
function hdCollectSurveyDefinition(options){
    const opts=options&&typeof options==='object'?options:{};
    if(opts.commitEditors!==false)hdCommitBuilderEditors();
    const meta=JSON.parse(JSON.stringify(surveyMeta&&typeof surveyMeta==='object'?surveyMeta:{}));
    const sectionList=JSON.parse(JSON.stringify(Array.isArray(sections)?sections:[]));
    const questionList=JSON.parse(JSON.stringify(Array.isArray(questions)?questions:[]));
    const ruleList=JSON.parse(JSON.stringify(Array.isArray(rules)?rules:[]));
    /* v249: в адаптивном режиме у каждого вопроса появляется целочисленный
       repeatThreshold 0…100 (по умолчанию 0). В обычном режиме — без правок. */
    hdNormalizeRepeatThresholds(meta,questionList);
    const questionIds={};
    questionList.forEach(q=>{if(q&&q.id!=null)questionIds[String(q.id)]=true});
    const sectionIds={};
    sectionList.forEach(s=>{if(s&&s.id!=null)sectionIds[String(s.id)]=true});
    const repairedRules=hdRepairSurveyRules(ruleList,questionIds,sectionIds);
    const maxQuestionId=questionList.reduce((max,q)=>Math.max(max,Number(q&&q.id)||0),0);
    meta.nextQuestionId=Math.max(
        Number(meta.nextQuestionId)||1,
        Number(typeof nextQId==='number'?nextQId:1)||1,
        maxQuestionId+1
    );
    return {
        id:typeof currentSurveyId!=='undefined'?currentSurveyId:null,
        meta,
        sections:sectionList,
        questions:questionList,
        rules:repairedRules
    };
}

/* Подпись определения: по ней видно, менялась ли модель после сохранения.
   Метаданные, позиции карточек и связи входят целиком, поэтому
   «стрелки провели на холсте» всегда делает модель изменённой. */
function hdDefinitionSignature(definition){
    const value=definition&&typeof definition==='object'?definition:{};
    try{
        return JSON.stringify({
            meta:value.meta||{},
            sections:value.sections||[],
            questions:value.questions||[],
            rules:value.rules||[]
        });
    }catch(e){return ''}
}

function validateScoringForPublish(meta, questionList){
    const list=Array.isArray(questionList)?questionList:[];
    if(!list.length)return {ok:false,message:'Добавьте хотя бы один вопрос перед публикацией'};
    const scoring=meta?.scoring||{};
    if(scoring.enabled===false)return {ok:true,message:''};
    const engine=window.HealthDiaryScoringEngine;
    if(!engine)return {ok:false,message:'Модуль проверки подсчёта не загружен. Обновите страницу и повторите попытку.'};
    const result=engine.validate({questions:list,scoring,methodology:meta?.methodology||{},instrument:meta?.instrument||{}});
    const errors=(result.issues||[]).filter(issue=>issue.level==='error');
    if(errors.length)return {ok:false,message:`Публикация остановлена: ${errors.length} ошибок в настройках подсчёта. Откройте «Баллы» и исправьте конфигурацию.`};
    return {ok:true,message:''};
}
/* v193: есть ли у вопроса/опроса собственная конфигурация подсчёта.
   Пустой объект scoring (sum, без шкал, порогов, переменных и весов) — это
   ещё не настройка, а заготовка, которую создаёт конструктор. */
function scoringConfigurationPresent(scoring, questionList){
    const s=scoring&&typeof scoring==='object'?scoring:{};
    const filled=value=>value!==''&&value!==null&&value!==undefined&&Number.isFinite(Number(value));
    if(Array.isArray(s.scales)&&s.scales.length)return true;
    if(Array.isArray(s.cutoffs)&&s.cutoffs.length)return true;
    if(Array.isArray(s.variables)&&s.variables.length)return true;
    if(Array.isArray(s.testCases)&&s.testCases.length)return true;
    if(String(s.formula||'').trim())return true;
    if(s.formulaMode&&s.formulaMode!=='sum')return true;
    if(s.normalization&&s.normalization.enabled)return true;
    return (Array.isArray(questionList)?questionList:[]).some(question=>{
        if(!question||typeof question!=='object')return false;
        if(question.scoreWeight!=null&&Number.isFinite(Number(question.scoreWeight))&&Number(question.scoreWeight)!==1)return true;
        return Array.isArray(question.optionWeights)&&question.optionWeights.some(weight=>filled(weight)&&Number(weight)!==0);
    });
}
/* v193: состояние подсчёта для сценария публикации.
   Чистая функция: не меняет meta, DOM и глобальное состояние.
     disabled — подсчёт выключен явно (scoring.enabled === false);
     missing  — конфигурации нет, сначала нужно настроить баллы;
     invalid  — конфигурация есть, но validate() нашёл ошибки;
     unavailable — движка нет на странице (scoring-engine.js подключён
                   только в builder.html), проверить баллы нечем;
     ok       — ограничений для публикации нет.
   message — короткая подпись для тоста, issues — ошибки движка. */
function scoringSetupState(meta, questionList){
    const list=Array.isArray(questionList)?questionList:[];
    const metaObject=meta&&typeof meta==='object'?meta:{};
    const scoring=metaObject.scoring&&typeof metaObject.scoring==='object'?metaObject.scoring:{};
    if(scoring.enabled===false)return {state:'disabled',message:'',issues:[]};
    const engine=window.HealthDiaryScoringEngine;
    if(!engine||typeof engine.validate!=='function')return {state:'unavailable',message:'Модуль проверки подсчёта не загружен. Обновите страницу и повторите попытку.',issues:[]};
    const result=engine.validate({questions:list,scoring,methodology:metaObject.methodology||{},instrument:metaObject.instrument||{}});
    const errors=(result.issues||[]).filter(issue=>issue.level==='error');
    if(!errors.length)return {state:'ok',message:'',issues:[]};
    /* «Не настроено» — это ошибки именно про баллы (нет весов/оцениваемых
       вопросов), а не посторонние ошибки структуры опроса. */
    const setupErrorCodes=new Set(['no-scoreable-questions','missing-option-weights','bad-option-weight','negative-option-weight','zero-option-weights','unsupported-scoring-type','negative-question-weight','bad-question-weight']);
    const setupErrors=errors.filter(issue=>setupErrorCodes.has(issue.code));
    if(!scoringConfigurationPresent(scoring,list)&&setupErrors.length)return {state:'missing',message:'Сначала настройте подсчёт баллов — после этого опубликуем',issues:errors};
    return {state:'invalid',message:`В подсчёте баллов ${errors.length} ${plural(errors.length,'ошибка','ошибки','ошибок')} — исправьте ${errors.length===1?'её':'их'}, после этого опубликуем`,issues:errors};
}
function showToast(message){const t=document.getElementById('toast');t.textContent=message;t.classList.add('show');clearTimeout(window.__toastTimer);window.__toastTimer=setTimeout(()=>t.classList.remove('show'),6000)}
function escapeHtml(s){return String(s??'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;')}
function escapeAttr(s){return escapeHtml(s).replace(/'/g,'&#39;')}
function truncate(s,n){s=String(s||'');return s.length>n?s.slice(0,n)+'…':s}

document.addEventListener('keydown',e=>{if(e.key==='Escape')closePreview()});document.addEventListener('click',e=>{const m=document.getElementById('previewModal');if(e.target===m)closePreview()});

document.addEventListener('DOMContentLoaded',()=>{
    // This JS file is shared by all pages. The old initialization always
    // tried to render the dashboard and activate #aboutScreen, which does
    // not exist on roles/login/dashboard/analytics pages. That caused
    // TypeError on missing dashboard elements and left standalone pages blank.
    const page=document.body?.dataset?.page||'root';
    if(page==='root'){
        resetStartSectionFields();
        bindCustomStartFields();
        renderDashboard();
        updateAdminProfileUI();
        document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
        document.getElementById('aboutScreen')?.classList.add('active');
    }
});


