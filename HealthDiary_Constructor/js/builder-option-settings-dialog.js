/* HealthDiary module: Option settings dialog layout and option-level configuration.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v110 — reference layout for scoring and option settings ================= */
(function(){
  let activeOptionSection110='weight';
  const expandedOptionSections110=new Set(['weight']);
  const expandedSubscales110=new Set();
  const expandedCutoffs110=new Set();
  const NS110=v=>Number(v)||0;
  const question110=()=>questions.find(q=>NS110(q.id)===NS110(selectedQuestionId))||null;

  function scoring110(){
    if(!surveyMeta.scoring)surveyMeta.scoring={enabled:true,formulaMode:'sum',formula:'',normalization:{enabled:false,rawMin:0,rawMax:100,targetMin:0,targetMax:10,method:'linear'},scales:[],cutoffs:[]};
    const s=surveyMeta.scoring;
    if(!s.normalization)s.normalization={enabled:false,rawMin:0,rawMax:100,targetMin:0,targetMax:10,method:'linear'};
    if(s.normalization.method==null)s.normalization.method='linear';
    if(!Array.isArray(s.scales))s.scales=[];
    if(!Array.isArray(s.cutoffs))s.cutoffs=[];
    if(!Array.isArray(s.variables))s.variables=[];
    if(!Array.isArray(s.testCases))s.testCases=[];
    s.scales.forEach((sc,i)=>{if(sc.id==null)sc.id='scale110_'+i+'_'+Date.now().toString(36);if(sc.name==null)sc.name='Субшкала '+(i+1);if(!Array.isArray(sc.questionIds))sc.questionIds=[];if(sc.weight==null)sc.weight=1;});
    return s;
  }
  function ensureQuestionOptions110(q){
    if(!q)return;
    if(!Array.isArray(q.options))q.options=[];
    if(!Array.isArray(q.optionWeights))q.optionWeights=[];
    if(!Array.isArray(q.optionReverse))q.optionReverse=[];
    if(!Array.isArray(q.optionHidden))q.optionHidden=[];
    if(!Array.isArray(q.optionVisibility))q.optionVisibility=[];
    while(q.optionWeights.length<q.options.length)q.optionWeights.push(0);
    while(q.optionReverse.length<q.options.length)q.optionReverse.push(false);
    while(q.optionHidden.length<q.options.length)q.optionHidden.push(false);
    while(q.optionVisibility.length<q.options.length)q.optionVisibility.push(null);
  }
  const esc110=v=>escapeHtml(String(v??''));
  const attr110=v=>escapeAttr(String(v??''));
  function optionTitle110(q,i){return esc110(q.options[i]||('Вариант '+(i+1)));}
  function ensureRule110(q,i){
    ensureQuestionOptions110(q);
    if(!q.optionVisibility[i])q.optionVisibility[i]={questionId:null,operator:'eq',value:''};
    return q.optionVisibility[i];
  }
  window.updateOptionSetting110=function(qid,i,key,value){
    const q=questions.find(x=>NS110(x.id)===NS110(qid));if(!q)return;ensureQuestionOptions110(q);
    if(key==='weight')q.optionWeights[i]=Number(value)||0;
    else if(key==='reverse')q.optionReverse[i]=!!value;
    else if(key==='hidden')q.optionHidden[i]=!!value;
    else if(key==='questionId'){
      if(!value)q.optionVisibility[i]=null;
      else {const r=ensureRule110(q,i);r.questionId=NS110(value);}
    }else{
      const r=ensureRule110(q,i);r[key]=key==='value'?String(value??''):String(value??'');
    }
    if(key==='weight'){
      const pill=document.querySelector(`[data-v110-weight-pill="${qid}-${i}"]`);
      if(pill)pill.textContent=(Number(q.optionWeights[i])||0).toFixed(1);
    }
    if(key==='questionId'){
      const card=document.querySelector(`[data-v110-option-card="${qid}-${i}"]`);
      if(card){card.querySelectorAll('[data-v110-needs-rule]').forEach(el=>{el.disabled=!value;});}
    }
  };

  function optionSettingPanel110(q,key){
    const rows=(q.options||[]).map((_,i)=>{
      const title=optionTitle110(q,i);
      if(key==='weight')return `<div class="v110-weight-row" data-v110-option-card="${q.id}-${i}">
        <span class="v110-drag-grip" aria-hidden="true">⠿</span><span class="v110-option-name">${title}</span>
        <label class="v110-weight-input"><span>Вес</span><input type="number" step="0.1" value="${q.optionWeights[i]??0}" oninput="updateOptionSetting110(${q.id},${i},'weight',this.value)"></label>
        <span class="v110-weight-pill" data-v110-weight-pill="${q.id}-${i}">${(Number(q.optionWeights[i])||0).toFixed(1)}</span>
      </div>`;
      if(key==='reverse')return `<div class="v110-simple-option-row" data-v110-option-card="${q.id}-${i}"><span><b>${title}</b><small>Инвертировать балл этого варианта</small></span><label class="v110-mini-switch"><input type="checkbox" ${q.optionReverse[i]?'checked':''} onchange="updateOptionSetting110(${q.id},${i},'reverse',this.checked)"><i></i></label></div>`;
      if(key==='hidden')return `<div class="v110-simple-option-row" data-v110-option-card="${q.id}-${i}"><span><b>${title}</b><small>Не показывать пользователю по умолчанию</small></span><label class="v110-mini-switch"><input type="checkbox" ${q.optionHidden[i]?'checked':''} onchange="updateOptionSetting110(${q.id},${i},'hidden',this.checked)"><i></i></label></div>`;
      if(key==='order')return `<div class="v110-simple-option-row v110-order-row" data-v110-option-card="${q.id}-${i}"><span class="v110-order-name"><span class="v110-drag-grip">⠿</span><b>${title}</b></span><span class="v110-order-buttons"><button type="button" onclick="moveOption110(${i},-1)" ${i===0?'disabled':''}>↑</button><button type="button" onclick="moveOption110(${i},1)" ${i===q.options.length-1?'disabled':''}>↓</button></span></div>`;
      const rule=q.optionVisibility[i]||null,op=rule?.operator||'eq';
      const opts=questions.filter(x=>NS110(x.id)!==NS110(q.id)).map(x=>`<option value="${x.id}" ${rule?.questionId!=null&&NS110(rule.questionId)===NS110(x.id)?'selected':''}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${esc110(truncate(x.text||'Без текста',32))}</option>`).join('');
      return `<div class="v110-condition-row" data-v110-option-card="${q.id}-${i}">
        <div class="v110-condition-option"><b>${title}</b><small>Условие отображения</small></div>
        <select aria-label="Вопрос условия" onchange="updateOptionSetting110(${q.id},${i},'questionId',this.value)"><option value="">Всегда показывать</option>${opts}</select>
        <select data-v110-needs-rule ${rule?.questionId?'':'disabled'} onchange="updateOptionSetting110(${q.id},${i},'operator',this.value)"><option value="eq" ${op==='eq'?'selected':''}>равно</option><option value="neq" ${op==='neq'?'selected':''}>не равно</option><option value="contains" ${op==='contains'?'selected':''}>содержит</option><option value="gt" ${op==='gt'?'selected':''}>больше</option><option value="gte" ${op==='gte'?'selected':''}>не меньше</option><option value="lt" ${op==='lt'?'selected':''}>меньше</option><option value="lte" ${op==='lte'?'selected':''}>не больше</option></select>
        <input data-v110-needs-rule ${rule?.questionId?'':'disabled'} value="${attr110(rule?.value||'')}" placeholder="Значение" oninput="updateOptionSetting110(${q.id},${i},'value',this.value)">
      </div>`;
    }).join('');
    const head={weight:['⚖','Вес вариантов','Задайте вес для каждого варианта ответа. Вес используется при расчёте итогового балла.'],reverse:['↻','Reverse coding','Инвертировать баллы для выбранных вариантов.'],hidden:['◉','Скрытие вариантов','Скрывать варианты по умолчанию или условно.'],order:['☷','Порядок вариантов','Изменить порядок отображения вариантов ответа.'],condition:['⌘','Условия отображения','Показывать варианты в зависимости от предыдущих ответов.']}[key];
    const open=expandedOptionSections110.has(key);
    return `<section class="v110-option-section ${open?'open':''}" data-v110-section="${key}">
      <button type="button" class="v110-option-section-toggle" onclick="toggleOptionSection110('${key}')"><span class="v110-section-icon">${head[0]}</span><span class="v110-section-heading"><b>${head[1]}</b><small>${head[2]}</small></span><span class="v110-section-caret">${open?'⌃':'›'}</span></button>
      <div class="v110-option-section-body" ${open?'':'hidden'}>
        ${key==='weight'?`<div class="v110-weight-table-head"><span>Вариант</span><span>Вес</span><span></span></div>`:''}
        <div class="v110-option-list">${rows||'<div class="v110-empty">У этого вопроса пока нет вариантов ответа.</div>'}</div>
        ${key==='weight'?'<button type="button" class="v110-add-option" onclick="addOption110()">＋ &nbsp;Добавить вариант</button>':''}
      </div>
    </section>`;
  }
  function renderOptionDialog110(){
    const q=question110();if(!q)return;ensureQuestionOptions110(q);
    const body=document.getElementById('v110-option-modal-body');if(!body)return;
    body.innerHTML=['weight','reverse','hidden','order','condition'].map(k=>optionSettingPanel110(q,k)).join('');
    const topTabs=document.querySelectorAll('#v110-option-modal .v110-tabs button');
    topTabs.forEach(b=>b.classList.toggle('active',b.dataset.section===activeOptionSection110));
  }
  window.toggleOptionSection110=function(key){
    const alreadyOpen=expandedOptionSections110.has(key);
    expandedOptionSections110.clear();
    if(!alreadyOpen)expandedOptionSections110.add(key);
    activeOptionSection110=key;
    renderOptionDialog110();
    document.querySelectorAll('#v110-option-modal .v110-tabs button').forEach(b=>b.classList.toggle('active',b.dataset.section===key));
  };
  window.gotoOptionSection110=function(key){
    activeOptionSection110=key;
    expandedOptionSections110.clear();
    expandedOptionSections110.add(key);
    renderOptionDialog110();
    document.querySelectorAll('#v110-option-modal .v110-tabs button').forEach(b=>b.classList.toggle('active',b.dataset.section===key));
    document.querySelector(`#v110-option-modal [data-v110-section="${key}"]`)?.scrollIntoView({block:'nearest',behavior:'smooth'});
  };
  window.moveOption110=function(i,dir){
    window.moveOption103?.(i,dir);renderOptionDialog110();
  };
  window.addOption110=function(){
    window.addOption?.();const q=question110();if(q)ensureQuestionOptions110(q);renderOptionDialog110();
  };
  window.openOptionModal108=function(){
    const q=question110();if(!q)return;
    let m=document.getElementById('v110-option-modal');
    if(!m){
      m=document.createElement('div');m.id='v110-option-modal';m.className='modal-backdrop v110-backdrop';
      m.innerHTML=`<div class="v110-modal v110-options-modal" role="dialog" aria-modal="true" aria-label="Настройки вариантов">
        <button type="button" class="v110-close" onclick="closeOptionModal110()" aria-label="Закрыть">×</button>
        <header class="v110-dialog-header"><div class="v110-dialog-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h7M15 7h5M4 17h3M11 17h9M11 4v6M7 14v6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><circle cx="13" cy="7" r="2" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="9" cy="17" r="2" fill="none" stroke="currentColor" stroke-width="2"/></svg></div><div><h2>Настройки вариантов</h2><p>Управляйте весами, видимостью, порядком и другими параметрами вариантов ответа.</p></div></header>
        <nav class="v110-tabs" aria-label="Разделы настроек вариантов"><button data-section="weight" type="button" onclick="gotoOptionSection110('weight')">Вес</button><button data-section="reverse" type="button" onclick="gotoOptionSection110('reverse')">Reverse</button><button data-section="hidden" type="button" onclick="gotoOptionSection110('hidden')">Скрытие</button><button data-section="order" type="button" onclick="gotoOptionSection110('order')">Порядок</button><button data-section="condition" type="button" onclick="gotoOptionSection110('condition')">Условия</button></nav>
        <div id="v110-option-modal-body" class="v110-dialog-content"></div>
        <footer class="v110-dialog-footer"><button type="button" class="v110-secondary-btn" onclick="closeOptionModal110()">Отмена</button><button type="button" class="v110-primary-btn" onclick="closeOptionModal110()">Применить</button></footer>
      </div>`;
      document.body.appendChild(m);
      m.addEventListener('mousedown',e=>{if(e.target===m)window.closeOptionModal110()});
    }
    activeOptionSection110='weight';expandedOptionSections110.clear();expandedOptionSections110.add('weight');renderOptionDialog110();
    m.classList.add('open');m.setAttribute('aria-hidden','false');
  };
  window.closeOptionModal110=function(){
    const m=document.getElementById('v110-option-modal');
    if(m){
      m.classList.remove('open');
      m.setAttribute('aria-hidden','true');
      m.style.display='none';
    }
  };
  window.closeOptionModal109=window.closeOptionModal110;window.closeOptionModal107=window.closeOptionModal110;

  function scoreBounds110(q){
    const weight=Number(q.scoreWeight)||1;
    if(q.type==='single'||q.type==='multiple'){
      const weights=(Array.isArray(q.optionWeights)?q.optionWeights:[]).map(Number).filter(Number.isFinite);
      if(!weights.length)return {min:0,max:0};
      if(q.type==='single')return {min:Math.min(...weights)*weight,max:Math.max(...weights)*weight};
      const positive=weights.filter(value=>value>0);
      return {min:0,max:(positive.length?positive.reduce((a,b)=>a+b,0):0)*weight};
    }
    if(q.type==='scale'){const lo=NS110(q.scaleMin),hi=NS110(q.scaleMax)||10;return {min:Math.min(lo,hi)*weight,max:Math.max(lo,hi)*weight};}
    if(q.type==='likert'){const lo=NS110(q.likertMin)||1,hi=NS110(q.likertMax)||5;return {min:Math.min(lo,hi)*weight,max:Math.max(lo,hi)*weight};}
    if(q.type==='number'){
      const lo=q.numberMin===''||q.numberMin==null?null:Number(q.numberMin);
      const hi=q.numberMax===''||q.numberMax==null?null:Number(q.numberMax);
      return {min:Number.isFinite(lo)?lo*weight:null,max:Number.isFinite(hi)?hi*weight:null};
    }
    return {min:0,max:0};
  }
  function formatBound110(value){return Number.isInteger(value)?String(value):String(Math.round(value*10)/10);}
  function scaleRange110(sc){
    let min=0,max=0,unknown=false;
    (sc.questionIds||[]).forEach(id=>{
      const bounds=scoreBounds110(questions.find(q=>NS110(q.id)===NS110(id))||{});
      if(bounds.min==null||bounds.max==null){unknown=true;return;}
      min+=bounds.min;max+=bounds.max;
    });
    const weight=Number(sc.weight)||1;
    if(unknown)return `${formatBound110(min*weight)}–?`;
    return `${formatBound110(min*weight)}–${formatBound110(max*weight)}`;
  }
  function summaryBand110(){
    const s=scoring110();
    return `<div class="v110-stat-band"><div class="v110-stat"><span class="v110-stat-icon">▣</span><span class="v110-stat-copy"><small>Вопросов</small><b>${questions.length}</b></span></div><div class="v110-stat"><span class="v110-stat-icon">♧</span><span class="v110-stat-copy"><small>Субшкал</small><b>${s.scales.length}</b></span></div><div class="v110-stat"><span class="v110-stat-icon">♢</span><span class="v110-stat-copy"><small>Порогов</small><b>${s.cutoffs.length}</b></span></div></div>`;
  }
  function refreshScoreSummary110(){
    const band=document.getElementById('v110-score-summary');
    if(band)band.innerHTML=summaryBand110();
  }

  window.setScoringMode110=function(mode){scoring110().formulaMode=mode;renderScoringDialog110();};
  window.updateScoring110=function(key,value){
    const s=scoring110();
    if(key==='formulaMode')s.formulaMode=value;
    else if(key.startsWith('normalization.')){const k=key.split('.')[1];s.normalization[k]=k==='enabled'?!!value:(k==='method'?value:(value===''?'':Number(value)));}
    else if(key==='formula')s.formula=String(value??'');
    else if(key==='enabled')s.enabled=!!value;
  };
  window.addScale110=function(){const s=scoring110();const id='scale110_'+Date.now().toString(36);s.scales.push({id,name:'Новая субшкала',questionIds:[],weight:1});expandedSubscales110.add(id);renderScoringDialog110();refreshScoreSummary110();};
  window.removeScale110=function(id){const s=scoring110();s.scales=s.scales.filter(x=>String(x.id)!==String(id));expandedSubscales110.delete(String(id));renderScoringDialog110();refreshScoreSummary110();};
  window.updateScale110=function(id,key,value){const sc=scoring110().scales.find(x=>String(x.id)===String(id));if(!sc)return;sc[key]=key==='weight'?(Number(value)||1):value; if(key==='name'){const el=document.querySelector(`[data-v110-scale-label="${id}"]`);if(el)el.textContent=value;} };
  window.toggleScaleQuestion110=function(id,qid,checked){const sc=scoring110().scales.find(x=>String(x.id)===String(id));if(!sc)return;const set=new Set((sc.questionIds||[]).map(NS110));checked?set.add(NS110(qid)):set.delete(NS110(qid));sc.questionIds=[...set];const count=document.querySelector(`[data-v110-scale-count="${id}"]`);if(count)count.textContent=`${sc.questionIds.length} ${sc.questionIds.length===1?'вопрос':sc.questionIds.length<5?'вопроса':'вопросов'} · Коэффициент ${Number(sc.weight||1).toFixed(1)}`;const range=document.querySelector(`[data-v110-scale-range="${id}"]`);if(range)range.textContent=scaleRange110(sc);};
  window.toggleScale110=function(id){if(expandedSubscales110.has(String(id)))expandedSubscales110.delete(String(id));else expandedSubscales110.add(String(id));renderScoringDialog110();};
  window.addCutoff110=function(){const s=scoring110(),id='cutoff110_'+Date.now().toString(36);s.cutoffs.push({id,min:'',max:'',label:'Новый уровень',text:''});expandedCutoffs110.add(String(id));renderScoringDialog110();refreshScoreSummary110();};
  window.removeCutoff110=function(i){scoring110().cutoffs.splice(i,1);renderScoringDialog110();refreshScoreSummary110();};
  window.updateCutoff110=function(i,key,value){const c=scoring110().cutoffs[i];if(!c)return;c[key]=(key==='min'||key==='max')?(value===''?'':Number(value)):value;const display=document.querySelector(`[data-v110-cutoff-display="${i}"]`);if(display){const cut=scoring110().cutoffs[i];display.querySelector('.v110-cutoff-range').textContent=`${cut.min===''?'−∞':cut.min} – ${cut.max===''?'∞':cut.max}`;display.querySelector('.v110-cutoff-label').textContent=cut.label||'Уровень без названия';display.querySelector('.v110-cutoff-text').textContent=cut.text||'Добавьте текст интерпретации';}};
  window.toggleCutoff110=function(id){if(expandedCutoffs110.has(String(id)))expandedCutoffs110.delete(String(id));else expandedCutoffs110.add(String(id));renderScoringDialog110();};

  /* ---------- v141: промежуточные вычисления и контрольные примеры ---------- */
  function answersSpec110(answers){return Object.keys(answers||{}).map(id=>`${typeof hdQuestionCode==='function'?hdQuestionCode(id):('Q'+id)}=${answers[id]}`).join('; ');}
  function parseAnswers110(text){
    const answers={};
    String(text||'').split(';').forEach(part=>{
      const match=part.trim().match(/^Q?(\d+)\s*=\s*(.+)$/i);if(!match)return;
      const raw=match[2].trim(),numeric=Number(raw.replace(',','.'));
      answers[match[1]]=(raw!==''&&Number.isFinite(numeric))?numeric:raw;
    });
    return answers;
  }
  function variableRows110(s){
    return (s.variables||[]).map((v,i)=>`<div class="v104-var-row">
      <input class="v104-var-name" value="${attr110(v.name||'')}" placeholder="имя" onchange="updateVariable110(${i},'name',this.value)">
      <input class="v104-var-formula" value="${attr110(v.formula||'')}" placeholder="Q1 + Q2" onchange="updateVariable110(${i},'formula',this.value)">
      <button type="button" title="Удалить переменную" onclick="removeVariable110(${i})">×</button>
    </div>`).join('');
  }
  function testCaseRows110(s){
    return (s.testCases||[]).map((c,i)=>`<div class="v104-case-row">
      <input value="${attr110(c.name||'')}" placeholder="Название примера" onchange="updateTestCase110(${i},'name',this.value)">
      <input value="${attr110(answersSpec110(c.answers))}" placeholder="Q1=3; Q2=5" onchange="updateTestCase110(${i},'answers',this.value)">
      <input type="number" step="0.01" value="${c.expected??''}" placeholder="Ожидаемый итог" onchange="updateTestCase110(${i},'expected',this.value)">
      <button type="button" title="Удалить пример" onclick="removeTestCase110(${i})">×</button>
    </div>`).join('');
  }
  window.addVariable110=function(){scoring110().variables.push({name:'',formula:''});renderScoringDialog110();};
  window.removeVariable110=function(i){scoring110().variables.splice(i,1);renderScoringDialog110();};
  window.updateVariable110=function(i,key,value){
    const variable=scoring110().variables[i];if(!variable)return;
    variable[key]=String(value??'').trim();
    if(key==='name')variable[key]=String(value??'').replace(/\s+/g,'_');
  };
  window.addTestCase110=function(){scoring110().testCases.push({name:'',answers:{},expected:''});renderScoringDialog110();};
  window.removeTestCase110=function(i){scoring110().testCases.splice(i,1);renderScoringDialog110();};
  window.updateTestCase110=function(i,key,value){
    const testCase=scoring110().testCases[i];if(!testCase)return;
    if(key==='answers')testCase.answers=parseAnswers110(value);
    else if(key==='expected')testCase.expected=(value===''?'':Number(value));
    else testCase[key]=String(value??'');
    if(key==='answers')renderScoringDialog110();
  };
  window.runTestCases110=function(){
    const out=document.getElementById('v110-example-result');if(!out)return;
    const engine=window.HealthDiaryScoringEngine;
    if(!engine||typeof engine.runTestCases!=='function'){out.innerHTML='<div class="v110-empty-inline">Модуль проверки не загружен. Обновите страницу.</div>';return;}
    const run=engine.runTestCases({questions,scoring:scoring110()});
    if(!run.total){out.innerHTML='<div class="v110-empty-inline">Добавьте хотя бы один контрольный пример.</div>';return;}
    out.innerHTML=`<div class="v104-example-summary ${run.ok?'is-ok':'has-errors'}"><b>${run.ok?'Все примеры совпали':'Есть расхождения'}</b><span>${run.passed} из ${run.total}</span></div>`+
      `<ul class="v104-example-list">${run.cases.map(item=>`<li class="${item.ok?'pass':'fail'}"><span>${item.ok?'✓':'×'}</span><div><b>${esc110(item.name)}</b><small>${esc110(item.detail)}</small></div></li>`).join('')}</ul>`;
  };

  function scaleCard110(sc,i){
    const open=expandedSubscales110.has(String(sc.id));
    const colours=['violet','purple','orange','blue','green'];const icons=['♧','◉','◌','✦','◇'];
    const questionChecks=questions.map(q=>`<label class="v110-scale-question"><input type="checkbox" ${sc.questionIds.includes(q.id)?'checked':''} onchange="toggleScaleQuestion110('${sc.id}',${q.id},this.checked)"><span>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id} · ${esc110(truncate(q.text||'Без текста',46))}</span></label>`).join('');
    return `<div class="v110-subscale" data-v110-scale="${sc.id}"><button type="button" class="v110-subscale-row" onclick="toggleScale110('${sc.id}')"><span class="v110-scale-icon ${colours[i%colours.length]}">${icons[i%icons.length]}</span><span class="v110-scale-main"><b data-v110-scale-label="${sc.id}">${esc110(sc.name)}</b><small data-v110-scale-count="${sc.id}">${sc.questionIds.length} ${sc.questionIds.length===1?'вопрос':sc.questionIds.length<5?'вопроса':'вопросов'} · Коэффициент ${Number(sc.weight||1).toFixed(1)}</small></span><span class="v110-range-pill" data-v110-scale-range="${sc.id}">${scaleRange110(sc)}</span><span class="v110-chevron">${open?'⌃':'›'}</span></button>
      <div class="v110-subscale-details" ${open?'':'hidden'}><label>Название<input value="${attr110(sc.name)}" oninput="updateScale110('${sc.id}','name',this.value)"></label><label>Коэффициент<input type="number" step="0.1" value="${sc.weight??1}" oninput="updateScale110('${sc.id}','weight',this.value)"></label><label>Режим<select onchange="updateScale110('${sc.id}','formulaMode',this.value)"><option value="sum" ${(sc.formulaMode||sc.calculationMode||'sum')==='sum'?'selected':''}>Сумма</option><option value="mean" ${(sc.formulaMode||sc.calculationMode)==='mean'?'selected':''}>Среднее</option><option value="weighted" ${(sc.formulaMode||sc.calculationMode)==='weighted'?'selected':''}>Взвешенное среднее</option></select></label><div class="v110-question-select-list">${questionChecks||'<small>Нет вопросов для выбора.</small>'}</div><button type="button" class="v110-delete-link" onclick="removeScale110('${sc.id}')">Удалить субшкалу</button></div></div>`;
  }
  function cutoffCard110(c,i){
    const open=expandedCutoffs110.has(String(c.id??i));const range=`${c.min===''||c.min==null?'−∞':c.min} – ${c.max===''||c.max==null?'∞':c.max}`;const hue=['red','yellow','teal','blue'][i%4];
    return `<div class="v110-cutoff-card" data-v110-cutoff-display="${i}"><button type="button" class="v110-cutoff-row" onclick="toggleCutoff110('${c.id??i}')"><span class="v110-cutoff-dot ${hue}"></span><span class="v110-cutoff-range">${range}</span><span class="v110-cutoff-description"><b class="v110-cutoff-label">${esc110(c.label||'Уровень без названия')}</b><small class="v110-cutoff-text">${esc110(c.text||'Добавьте текст интерпретации')}</small></span><span class="v110-chevron">${open?'⌃':'›'}</span></button><div class="v110-cutoff-edit" ${open?'':'hidden'}><div class="v110-cutoff-edit-grid"><label>От<input type="number" value="${attr110(c.min??'')}" placeholder="0" onchange="updateCutoff110(${i},'min',this.value)"></label><label>До<input type="number" value="${attr110(c.max??'')}" placeholder="100" onchange="updateCutoff110(${i},'max',this.value)"></label><label>Название<input value="${attr110(c.label||'')}" placeholder="Например, низкий уровень" onchange="updateCutoff110(${i},'label',this.value)"></label><label class="v110-cutoff-wide">Интерпретация<input value="${attr110(c.text||'')}" placeholder="Текст результата для пользователя" onchange="updateCutoff110(${i},'text',this.value)"></label></div><button type="button" class="v110-delete-link" onclick="removeCutoff110(${i})">Удалить порог</button></div></div>`;
  }
  function renderScoringDialog110(){
    const body=document.getElementById('v110-score-content');if(!body)return;
    const s=scoring110(),n=s.normalization,mode=s.formulaMode||'sum';
    const consent110=`<section class="v110-score-card v110-scoring-consent">
        <div class="v110-scoring-consent-row">
          <label class="v110-scoring-toggle"><input type="checkbox" ${s.enabled===false?'':'checked'} onchange="updateScoring110('enabled',this.checked);renderScoringDialog110()"><span><i></i></span></label>
          <div class="v110-scoring-consent-copy"><b>Считать баллы</b><small>${s.enabled===false?'Подсчёт отключён: в результатах не будет итогового балла и интерпретации.':'Ответы автоматически превращаются в балл и интерпретацию по порогам.'}</small></div>
          <button type="button" class="v110-scoring-help" onclick="openScoringInfo110()" aria-haspopup="dialog">? Что это такое</button>
        </div>
      </section>`;
    if(s.enabled===false){
      body.innerHTML=consent110+`<section class="v110-score-card v110-scoring-off">
        <div class="v110-score-card-head"><span class="v110-score-icon">∅</span><span><b>Подсчёт баллов отключён</b><small>Ответы не превращаются в итоговый балл. Настройки формулы, субшкал и порогов сохранены.</small></span></div>
        <div class="v110-scoring-off-actions"><button type="button" class="v110-primary-btn" onclick="setScoringEnabled110(true)">Включить подсчёт</button></div>
      </section>`;
      return;
    }
    body.innerHTML=consent110+`
      <section class="v110-score-card v110-formula-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">✣</span><span><b>Формула расчёта</b><small>Выберите способ подсчёта итогового балла.</small></span><span class="v110-score-caret">⌄</span></div>
        <div class="v110-mode-grid">
          <button type="button" class="v110-mode-card ${mode==='sum'?'active':''}" onclick="setScoringMode110('sum')"><span class="v110-mode-icon">⚖</span><b>Суммирование</b><small>Простое суммирование<br>баллов</small></button>
          <button type="button" class="v110-mode-card ${mode==='weighted'?'active':''}" onclick="setScoringMode110('weighted')"><span class="v110-mode-icon">♧</span><b>Взвешенное</b><small>С учётом<br>коэффициентов</small></button>
          <button type="button" class="v110-mode-card ${mode==='mean'?'active':''}" onclick="setScoringMode110('mean')"><span class="v110-mode-icon">x̄</span><b>Среднее</b><small>Среднее по<br>отвеченным пунктам</small></button>
          <button type="button" class="v110-mode-card ${mode==='weightedMean'?'active':''}" onclick="setScoringMode110('weightedMean')"><span class="v110-mode-icon">÷</span><b>Взвешенное среднее</b><small>Сумма с коэффициентами,<br>делённая на их сумму</small></button>
          <button type="button" class="v110-mode-card ${mode==='custom'?'active':''}" onclick="setScoringMode110('custom')"><span class="v110-mode-icon">↗</span><b>Пользовательская</b><small>Собственная<br>формула</small></button>
        </div>
        <label class="v110-formula-label">Формула</label><input class="v110-formula-input" value="${attr110(s.formula||'')}" placeholder="Q1 + Q2*0.5 + Q3" oninput="updateScoring110('formula',this.value)" ${mode==='custom'?'':'disabled'}>
        <small class="v104-help v110-formula-help">Доступны Q1, Q2…, имена переменных, операции + − × ÷ и функции min, max, abs, round, clamp.</small>
      </section>
      <section class="v110-score-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">ƒ</span><span><b>Промежуточные вычисления</b><small>Переменные считаются по порядку и доступны в формуле: например, площадь × (эритема + инфильтрация + шелушение).</small></span><button type="button" class="v110-add-button" onclick="addVariable110()">＋ Добавить</button></div>
        <div class="v104-var-list">${variableRows110(s)||'<div class="v110-empty-inline">Переменных пока нет. Добавьте их для многошаговых формул.</div>'}</div>
      </section>
      <section class="v110-score-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">◉</span><span><b>Нормировка результатов</b><small>Преобразование результата из одной шкалы в другую.</small></span><label class="v110-switch"><input type="checkbox" ${n.enabled?'checked':''} onchange="updateScoring110('normalization.enabled',this.checked)"><i></i></label></div>
        <div class="v110-normalization-grid"><div class="v110-range-group"><label>Исходный диапазон</label><div><input type="number" value="${attr110(n.rawMin)}" onchange="updateScoring110('normalization.rawMin',this.value)" aria-label="Исходный минимум"><span>–</span><input type="number" value="${attr110(n.rawMax)}" onchange="updateScoring110('normalization.rawMax',this.value)" aria-label="Исходный максимум"></div></div><div class="v110-range-group"><label>Целевой диапазон</label><div><input type="number" value="${attr110(n.targetMin)}" onchange="updateScoring110('normalization.targetMin',this.value)" aria-label="Целевой минимум"><span>–</span><input type="number" value="${attr110(n.targetMax)}" onchange="updateScoring110('normalization.targetMax',this.value)" aria-label="Целевой максимум"></div></div></div>
      </section>
      <section class="v110-score-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">♧</span><span><b>Субшкалы</b><small>Создайте группы вопросов для отдельного подсчёта баллов.</small></span><button type="button" class="v110-add-button" onclick="addScale110()">＋ Добавить</button></div>
        <div class="v110-subscale-list">${s.scales.map(scaleCard110).join('')||'<div class="v110-empty-inline">Субшкал пока нет. Нажмите «Добавить», чтобы создать первую.</div>'}</div>
      </section>
      <section class="v110-score-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">♙</span><span><b>Пороги и интерпретации</b><small>Задайте диапазоны баллов и тексты интерпретации.</small></span><button type="button" class="v110-add-button" onclick="addCutoff110()">＋ Добавить</button></div>
        <div class="v110-cutoff-list">${s.cutoffs.map(cutoffCard110).join('')||'<div class="v110-empty-inline">Порогов пока нет. Добавьте диапазоны результатов и интерпретации.</div>'}</div>
      </section>
      <section class="v110-score-card">
        <div class="v110-score-card-head"><span class="v110-score-icon">≟</span><span><b>Контрольные примеры</b><small>Ответы в формате Q1=3; Q2=5. Итог сверяется с эталоном, расхождение блокирует публикацию.</small></span><button type="button" class="v110-add-button" onclick="addTestCase110()">＋ Добавить</button></div>
        <div class="v104-case-list">${testCaseRows110(s)||'<div class="v110-empty-inline">Контрольных примеров пока нет.</div>'}</div>
        <div class="v104-example-actions"><button type="button" onclick="runTestCases110()">Проверить примеры</button></div>
        <div id="v110-example-result" aria-live="polite"></div>
      </section>
      <section class="v110-score-card v110-logic-card"><div class="v110-score-card-head"><span class="v110-score-icon">✓</span><span><b>Проверка логики</b><small>Проверьте структуру переходов перед публикацией.</small></span><button type="button" class="v110-add-button" onclick="analyzeLogic104()">Проверить</button></div><div id="v104-logic-result"></div></section>`;
    // keep summary live after scale/cutoff changes
    refreshScoreSummary110();
  }
  window.setScoringEnabled110=function(on){
    const s=scoring110();
    s.enabled=!!on;
    renderScoringDialog110();
  };
  window.toggleScoringInfo110=function(){window.openScoringInfo110()};
  window.openScoringInfo110=function(){
    let m=document.getElementById('scoringInfoModal110');
    if(!m){
      m=document.createElement('div');
      m.id='scoringInfoModal110';
      m.className='modal-backdrop hd-info-backdrop';
      m.innerHTML=`<div class="hd-info-dialog" role="dialog" aria-modal="true" aria-labelledby="hd-info-title">
        <button type="button" class="hd-info-close" onclick="closeScoringInfo110()" aria-label="Закрыть">×</button>
        <p class="hd-info-eyebrow">Методика опроса</p>
        <h2 class="hd-info-title" id="hd-info-title">Подсчёт баллов</h2>
        <p class="hd-info-lead">Справка о том, зачем нужен автоматический подсчёт и как он устроен. Открытие справки не меняет настройки опроса.</p>
        <dl class="hd-info-list">
          <div><dt>Назначение</dt><dd>Превращение ответов участника в итоговый балл и текстовую интерпретацию результата.</dd></div>
          <div><dt>Как работает</dt><dd>Каждому варианту ответа может быть задан вес. Ответы суммируются или усредняются, результат при необходимости переводится в другой диапазон и сравнивается с порогами, заданными в этом разделе.</dd></div>
          <div><dt>Кому подходит</dt><dd>Опрос измеряет выраженность состояния — тревогу, боль, качество жизни — и требует итогового балла с уровнями «низкий / средний / высокий».</dd></div>
          <div><dt>Когда не нужно</dt><dd>Опрос собирает факты, анамнез или открытые ответы; итоговый балл не предусмотрен методикой.</dd></div>
          <div><dt>Как отказаться</dt><dd>Выключите переключатель «Считать баллы». Формула, субшкалы и пороги сохраняются и могут быть включены снова в любой момент.</dd></div>
        </dl>
        <div class="hd-info-actions"><button type="button" class="hd-info-primary" onclick="closeScoringInfo110()">Понятно</button></div>
      </div>`;
      document.body.appendChild(m);
      m.addEventListener('mousedown',e=>{if(e.target===m)window.closeScoringInfo110()});
    }
    m.classList.add('open');m.setAttribute('aria-hidden','false');
  };
  window.closeScoringInfo110=function(){
    const m=document.getElementById('scoringInfoModal110');
    if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true')}
  };
  function revealScoringInfo110(){
    try{
      if(localStorage.getItem('hd110-scoring-info-seen')==='1')return;
      window.openScoringInfo110();
      localStorage.setItem('hd110-scoring-info-seen','1');
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
  }

  window.applyScoring110=function(){
    scoring110();
    window.closeScoring104();
  };
  window.openScoring104=function(){
    scoring110();let m=document.getElementById('scorePanel104');
    if(!m){
      m=document.createElement('div');m.id='scorePanel104';m.className='modal-backdrop v110-backdrop';
      m.innerHTML=`<div class="v110-modal v110-scoring-modal" role="dialog" aria-modal="true" aria-label="Подсчёт баллов">
        <button type="button" class="v110-close" onclick="closeScoring104()" aria-label="Закрыть">×</button>
        <header class="v110-dialog-header"><div class="v110-dialog-icon v110-star-icon">☆</div><div><h2>Подсчёт баллов</h2><p>Настройте формулу расчёта, субшкалы, пороги и интерпретацию результатов опроса.</p></div></header>
        <div id="v110-score-summary"></div>
        <div id="v110-score-content" class="v110-dialog-content"></div>
        <footer class="v110-dialog-footer"><button type="button" class="v110-secondary-btn" onclick="closeScoring104()">Закрыть</button><button type="button" class="v110-primary-btn" onclick="applyScoring110()">Применить</button></footer>
      </div>`;
      document.body.appendChild(m);m.addEventListener('mousedown',e=>{if(e.target===m)window.closeScoring104()});
    }
    const summary=document.getElementById('v110-score-summary');
    if(summary)summary.innerHTML=summaryBand110();
    renderScoringDialog110();m.classList.add('open');m.setAttribute('aria-hidden','false');
    revealScoringInfo110();
  };
  window.closeScoring104=function(){const m=document.getElementById('scorePanel104');if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true')}};

  // Override v104 renderers so the custom layout is retained and edits affect the same scoring model.
  window.updateFormula104=function(key,value){window.updateScoring110(key,value);};
  window.updateNormalization104=function(key,value){window.updateScoring110('normalization.'+key,value);};
  window.addScale104=function(){window.addScale110();};
  window.removeScale104=function(id){window.removeScale110(id);};
  window.updateScaleMeta104=function(id,key,value){window.updateScale110(id,key,value);};
  window.toggleScaleQuestion104=function(id,qid,on){window.toggleScaleQuestion110(id,qid,on);};
  window.addCutoff104=function(){window.addCutoff110();};
  window.removeCutoff104=function(i){window.removeCutoff110(i);};
  window.updateCutoff104=function(i,key,value){window.updateCutoff110(i,key,value);};

  requestAnimationFrame(()=>{
    try{
      const props=document.getElementById('properties');
      if(props){props.querySelectorAll('.hd108-advanced-item').forEach(btn=>{if(btn.textContent.includes('Настройки вариантов'))btn.setAttribute('onclick','openOptionModal108()');});}
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
  });
})();




