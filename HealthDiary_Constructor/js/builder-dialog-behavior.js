/* HealthDiary module: Scoring dialog lifecycle, confirmation/close behavior and recovery helpers.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v113 — canonical modal creation and close behavior ================= */
(function(){
  function show113(m){
    if(!m)return;
    m.hidden=false;
    m.removeAttribute('hidden');
    m.classList.add('open');
    m.setAttribute('aria-hidden','false');
    m.style.removeProperty('display');
    m.style.removeProperty('visibility');
  }
  function hide113(m){
    if(!m)return;
    m.classList.remove('open');
    m.setAttribute('aria-hidden','true');
    m.style.setProperty('display','none','important');
    m.style.setProperty('visibility','hidden','important');
  }

  function bindOptions113(m){
    if(!m||m.dataset.v113Events==='1')return;
    m.dataset.v113Events='1';
    // Capture events directly on the actual modal, after it has been created.
    m.addEventListener('click',function(e){
      const control=e.target.closest?.('.v110-close,.v110-secondary-btn,.v110-primary-btn');
      if(control){
        e.preventDefault();
        e.stopPropagation();
        hide113(m);
        return;
      }
      if(e.target===m)hide113(m);
    },true);
    m.addEventListener('keydown',function(e){
      if(e.key==='Escape')hide113(m);
    });
  }

  const baseOpenOption113=window.openOptionModal108;
  window.openOptionModal108=function(){
    baseOpenOption113?.();
    const m=document.getElementById('v110-option-modal');
    if(!m)return;
    show113(m);
    m.style.setProperty('z-index','10050','important');
    bindOptions113(m);

    const close=m.querySelector('.v110-close');
    if(close)close.onclick=function(e){e?.preventDefault?.();hide113(m);};
    m.querySelectorAll('.v110-secondary-btn,.v110-primary-btn').forEach(btn=>{
      btn.onclick=function(e){e?.preventDefault?.();hide113(m);};
    });
    // Set reference copy and button labels consistently each time the dialog opens.
    const head=m.querySelector('.v110-dialog-header');
    const h2=head?.querySelector('h2');
    if(h2)h2.textContent='Настройки вариантов';
    const p=head?.querySelector('p');
    if(p)p.textContent='Управляйте весами, видимостью, порядком и условиями отображения вариантов ответа.';
    const secondary=m.querySelector('.v110-secondary-btn');
    const primary=m.querySelector('.v110-primary-btn');
    if(secondary)secondary.textContent='Отмена';
    if(primary)primary.textContent='Применить';
  };

  window.closeOptionModal110=function(){
    hide113(document.getElementById('v110-option-modal'));
  };
  window.closeOptionModal109=window.closeOptionModal110;
  window.closeOptionModal107=window.closeOptionModal110;

  const baseOpenScore113=window.openScoring104;
  window.openScoring104=function(){
    baseOpenScore113?.();
    const m=document.getElementById('scorePanel104');
    if(!m)return;
    show113(m);
    m.style.setProperty('z-index','10040','important');
    if(m.dataset.v113Events!=='1'){
      m.dataset.v113Events='1';
      m.addEventListener('click',function(e){
        const control=e.target.closest?.('.v110-close,.v110-secondary-btn,.v110-primary-btn');
        if(control){
          e.preventDefault();
          e.stopPropagation();
          hide113(m);
          return;
        }
        if(e.target===m)hide113(m);
      },true);
    }
    const close=m.querySelector('.v110-close');
    if(close)close.onclick=function(e){e?.preventDefault?.();hide113(m);};
    const cancel=m.querySelector('.v110-secondary-btn');
    if(cancel)cancel.onclick=function(e){e?.preventDefault?.();hide113(m);};
    const apply=m.querySelector('.v110-primary-btn');
    if(apply)apply.onclick=function(e){e?.preventDefault?.();try{scoring110()}catch (err) { console.warn('[hd] подавленное исключение', err); }hide113(m);};
  };
  window.closeScoring104=function(){hide113(document.getElementById('scorePanel104'));};

  document.addEventListener('keydown',function(e){
    if(e.key!=='Escape')return;
    const option=document.getElementById('v110-option-modal');
    const score=document.getElementById('scorePanel104');
    if(option?.classList.contains('open'))hide113(option);
    if(score?.classList.contains('open'))hide113(score);
  });

  // The hidden property is deliberately not used: old CSS selectors rely on .open.
  requestAnimationFrame(()=>{
    const option=document.getElementById('v110-option-modal');
    if(option)bindOptions113(option);
  });
})();


/* ================= v114 — single authoritative option settings dialog ================= */
(function(){
  const MODAL_ID='hdx-option-settings-modal';
  let activeTab='weight';
  let openSection='weight';

  function getQ114(){
    return questions.find(q=>Number(q.id)===Number(selectedQuestionId))||null;
  }
  function ensureQ114(q){
    if(!q)return;
    if(!Array.isArray(q.options))q.options=[];
    if(!Array.isArray(q.optionWeights))q.optionWeights=[];
    if(!Array.isArray(q.optionReverse))q.optionReverse=[];
    if(!Array.isArray(q.optionHidden))q.optionHidden=[];
    if(!Array.isArray(q.optionVisibility))q.optionVisibility=[];
    for(const [key,fallback] of [['optionWeights',0],['optionReverse',false],['optionHidden',false],['optionVisibility',null]]){
      while(q[key].length<q.options.length)q[key].push(fallback);
      q[key].length=q.options.length;
    }
  }
  function esc114(v){
    return String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  }
  function truncate114(v,n){
    const s=String(v||'Без текста');
    return s.length>n?s.slice(0,n-1)+'…':s;
  }
  function qOptions114(q,rule){
    return questions.filter(x=>Number(x.id)!==Number(q.id)).map(x=>
      `<option value="${x.id}" ${rule?.questionId!=null&&Number(rule.questionId)===Number(x.id)?'selected':''}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${esc114(truncate114(x.text,34))}</option>`
    ).join('');
  }
  function currentOptionRule114(q,i){
    return q.optionVisibility[i]||null;
  }
  function optionCardHeader114(icon,title,desc,key){
    const opened=openSection===key;
    return `<button type="button" class="hdx-section-head ${opened?'is-open':''}" data-section-toggle="${key}">
      <span class="hdx-section-icon">${icon}</span>
      <span class="hdx-section-copy"><b>${title}</b><small>${desc}</small></span>
      <span class="hdx-section-chevron">${opened?'⌃':'›'}</span>
    </button>`;
  }
  function weightContent114(q){
    const rows=q.options.map((o,i)=>`
      <div class="hdx-weight-row">
        <span class="hdx-drag" aria-hidden="true">⠿</span>
        <span class="hdx-option-name">${esc114(o||`Вариант ${i+1}`)}</span>
        <label class="hdx-weight-field"><span>Вес</span><input aria-label="Вес варианта ${i+1}" type="number" step="0.1" value="${Number(q.optionWeights[i]??0)}" data-option-index="${i}" data-option-prop="weight"></label>
        <span class="hdx-weight-pill">${(Number(q.optionWeights[i])||0).toFixed(1)}</span>
      </div>`).join('');
    return `<div class="hdx-card hdx-weight-card">
      ${optionCardHeader114('⚖','Вес вариантов','Задайте вес для каждого варианта ответа. Вес используется при расчёте итогового балла.','weight')}
      <div class="hdx-section-body" ${openSection==='weight'?'':'hidden'}>
        <div class="hdx-table-head"><span>Вариант</span><span>Вес</span><span></span></div>
        <div class="hdx-weight-list">${rows||'<div class="hdx-empty">У этого вопроса пока нет вариантов ответа.</div>'}</div>
        <button type="button" class="hdx-add-option">＋ <span>Добавить вариант</span></button>
      </div>
    </div>`;
  }
  function simpleRows114(q,key){
    return q.options.map((o,i)=>{
      const title=esc114(o||`Вариант ${i+1}`);
      if(key==='reverse') return `<div class="hdx-simple-row">
        <span class="hdx-simple-main"><b>${title}</b><small>Инвертировать баллы для выбранного варианта.</small></span>
        <label class="hdx-switch"><input type="checkbox" data-option-index="${i}" data-option-prop="reverse" ${q.optionReverse[i]?'checked':''}><i></i></label>
      </div>`;
      if(key==='hidden') return `<div class="hdx-simple-row">
        <span class="hdx-simple-main"><b>${title}</b><small>Скрыть этот вариант по умолчанию.</small></span>
        <label class="hdx-switch"><input type="checkbox" data-option-index="${i}" data-option-prop="hidden" ${q.optionHidden[i]?'checked':''}><i></i></label>
      </div>`;
      if(key==='order') return `<div class="hdx-order-row">
        <span class="hdx-drag">⠿</span><b>${title}</b><span class="hdx-order-buttons">
        <button type="button" data-order-index="${i}" data-order-dir="-1" ${i===0?'disabled':''}>↑</button>
        <button type="button" data-order-index="${i}" data-order-dir="1" ${i===q.options.length-1?'disabled':''}>↓</button>
        </span>
      </div>`;
      const rule=currentOptionRule114(q,i),op=rule?.operator||'eq';
      return `<div class="hdx-condition-row">
        <div class="hdx-condition-title"><b>${title}</b><small>Условие отображения</small></div>
        <select aria-label="Вопрос условия для ${title}" data-option-index="${i}" data-option-prop="questionId">
          <option value="">Всегда показывать</option>${qOptions114(q,rule)}
        </select>
        <select aria-label="Оператор для ${title}" data-option-index="${i}" data-option-prop="operator" ${rule?.questionId?'':'disabled'}>
          <option value="eq" ${op==='eq'?'selected':''}>равно</option>
          <option value="neq" ${op==='neq'?'selected':''}>не равно</option>
          <option value="contains" ${op==='contains'?'selected':''}>содержит</option>
          <option value="gt" ${op==='gt'?'selected':''}>больше</option>
          <option value="gte" ${op==='gte'?'selected':''}>не меньше</option>
          <option value="lt" ${op==='lt'?'selected':''}>меньше</option>
          <option value="lte" ${op==='lte'?'selected':''}>не больше</option>
        </select>
        <input aria-label="Значение условия для ${title}" data-option-index="${i}" data-option-prop="value" ${rule?.questionId?'':'disabled'} value="${esc114(rule?.value||'')}" placeholder="Значение">
      </div>`;
    }).join('');
  }
  const sectionMeta114={
    reverse:['↻','Reverse coding','Инвертировать баллы для выбранных вариантов.'],
    hidden:['◉','Скрытие вариантов','Скрывать варианты по умолчанию или условно.'],
    order:['☷','Порядок вариантов','Изменить порядок отображения вариантов ответа.'],
    condition:['⌘','Условия отображения','Показывать варианты в зависимости от предыдущих ответов.']
  };
  function section114(q,key){
    const [icon,title,desc]=sectionMeta114[key];
    return `<div class="hdx-card hdx-${key}-card">
      ${optionCardHeader114(icon,title,desc,key)}
      <div class="hdx-section-body" ${openSection===key?'':'hidden'}>
        <div class="hdx-option-list">${simpleRows114(q,key)||'<div class="hdx-empty">У этого вопроса пока нет вариантов ответа.</div>'}</div>
      </div>
    </div>`;
  }
  function render114(){
    const q=getQ114();
    if(!q)return;
    ensureQ114(q);
    const modal=document.getElementById(MODAL_ID);
    if(!modal)return;
    const tabs=modal.querySelectorAll('.hdx-tab');
    tabs.forEach(tab=>tab.classList.toggle('active',tab.dataset.tab===activeTab));
    const count=modal.querySelector('.hdx-option-count');
    if(count)count.textContent=`${q.options.length} ${q.options.length===1?'вариант':q.options.length<5?'варианта':'вариантов'}`;
    const body=modal.querySelector('.hdx-body');
    body.innerHTML=[
      weightContent114(q),
      section114(q,'reverse'),
      section114(q,'hidden'),
      section114(q,'order'),
      section114(q,'condition')
    ].join('');
    body.querySelectorAll('[data-section-toggle]').forEach(btn=>{
      btn.addEventListener('click',()=>{
        const key=btn.dataset.sectionToggle;
        openSection=openSection===key?'':key;
        activeTab=key;
        render114();
        const active=body.querySelector(`[data-section-toggle="${key}"]`);
        active?.scrollIntoView({block:'nearest',behavior:'smooth'});
      });
    });
    body.querySelectorAll('[data-option-prop]').forEach(control=>{
      control.addEventListener('input',handleOptionInput114);
      control.addEventListener('change',handleOptionInput114);
    });
    body.querySelectorAll('[data-order-index]').forEach(btn=>btn.addEventListener('click',()=>{
      const i=Number(btn.dataset.orderIndex),dir=Number(btn.dataset.orderDir);
      if(typeof window.moveOption103==='function')window.moveOption103(i,dir);
      render114();
    }));
    body.querySelector('.hdx-add-option')?.addEventListener('click',()=>{
      if(typeof window.addOption==='function')window.addOption();
      render114();
    });
    modal.querySelectorAll('.hdx-tab').forEach(tab=>tab.onclick=()=>{
      activeTab=tab.dataset.tab;
      openSection=activeTab;
      render114();
      modal.querySelector(`[data-section-toggle="${activeTab}"]`)?.scrollIntoView({block:'nearest',behavior:'smooth'});
    });
  }
  function handleOptionInput114(e){
    const q=getQ114();if(!q)return;
    ensureQ114(q);
    const i=Number(e.currentTarget.dataset.optionIndex),prop=e.currentTarget.dataset.optionProp,value=e.currentTarget.type==='checkbox'?e.currentTarget.checked:e.currentTarget.value;
    if(!Number.isInteger(i)||i<0||i>=q.options.length)return;
    if(prop==='weight'){
      q.optionWeights[i]=Number(value)||0;
      const row=e.currentTarget.closest('.hdx-weight-row');
      const pill=row?.querySelector('.hdx-weight-pill');
      if(pill)pill.textContent=q.optionWeights[i].toFixed(1);
    }else if(prop==='reverse'){
      q.optionReverse[i]=!!value;
    }else if(prop==='hidden'){
      q.optionHidden[i]=!!value;
    }else{
      if(!q.optionVisibility[i])q.optionVisibility[i]={questionId:null,operator:'eq',value:''};
      if(prop==='questionId'){
        if(!value)q.optionVisibility[i]=null;
        else q.optionVisibility[i].questionId=Number(value);
        render114();
      }else if(q.optionVisibility[i]){
        q.optionVisibility[i][prop]=String(value);
      }
    }
    try{window.render?.()}catch (err) { console.warn('[hd] подавленное исключение', err); }
  }
  function ensureModal114(){
    let modal=document.getElementById(MODAL_ID);
    if(modal)return modal;
    modal=document.createElement('div');
    modal.id=MODAL_ID;
    modal.className='hdx-backdrop';
    modal.setAttribute('aria-hidden','true');
    modal.innerHTML=`
      <section class="hdx-dialog" role="dialog" aria-modal="true" aria-labelledby="hdx-title">
        <button type="button" class="hdx-close" aria-label="Закрыть">×</button>
        <header class="hdx-header">
          <span class="hdx-hero-icon" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M5 7h6m4 0h4M5 17h3m4 0h7M11 4v6m1 4v6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/><circle cx="13" cy="7" r="2" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="10" cy="17" r="2" fill="none" stroke="currentColor" stroke-width="2"/></svg></span>
          <div class="hdx-header-text"><h2 id="hdx-title">Настройки вариантов</h2><p>Управляйте весами, видимостью, порядком и другими параметрами вариантов ответа.</p></div>
        </header>
        <nav class="hdx-tabs" aria-label="Разделы настроек">
          <button type="button" class="hdx-tab active" data-tab="weight">Вес</button>
          <button type="button" class="hdx-tab" data-tab="reverse">Reverse</button>
          <button type="button" class="hdx-tab" data-tab="hidden">Скрытие</button>
          <button type="button" class="hdx-tab" data-tab="order">Порядок</button>
          <button type="button" class="hdx-tab" data-tab="condition">Условия</button>
        </nav>
        <div class="hdx-count-row"><span>Варианты ответа</span><b class="hdx-option-count">0 вариантов</b></div>
        <div class="hdx-body"></div>
        <footer class="hdx-footer"><button type="button" class="hdx-cancel">Отмена</button><button type="button" class="hdx-done">Готово</button></footer>
      </section>`;
    document.body.appendChild(modal);
    modal.querySelector('.hdx-close').addEventListener('click',()=>close114(false));
    modal.querySelector('.hdx-cancel').addEventListener('click',()=>close114(true));
    modal.querySelector('.hdx-done').addEventListener('click',()=>close114(false));
    modal.addEventListener('mousedown',e=>{if(e.target===modal)close114(false)});
    document.addEventListener('keydown',e=>{if(e.key==='Escape'&&modal.classList.contains('open'))close114(false)});
    return modal;
  }
  let snapshot114=null;
  function capture114(q){
    return JSON.stringify({options:q.options,optionWeights:q.optionWeights,optionReverse:q.optionReverse,optionHidden:q.optionHidden,optionVisibility:q.optionVisibility});
  }
  function restore114(){
    const q=getQ114();
    if(!q||!snapshot114)return;
    try{
      const snap=JSON.parse(snapshot114);
      q.options=snap.options;
      q.optionWeights=snap.optionWeights;
      q.optionReverse=snap.optionReverse;
      q.optionHidden=snap.optionHidden;
      q.optionVisibility=snap.optionVisibility;
      snapshot114=null;
      if(typeof window.render==='function')window.render();
      if(typeof window.renderPanel==='function')window.renderPanel();
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
  }
  function close114(revert){
    const modal=document.getElementById(MODAL_ID);
    if(!modal)return;
    if(revert===true)restore114();
    snapshot114=null;
    modal.classList.remove('open');
    modal.setAttribute('aria-hidden','true');
    modal.style.display='none';
  }
  function open114(){
    const q=getQ114();
    if(!q)return;
    // Hide all historical implementations. They are never used again.
    ['v110-option-modal','hd108-option-modal','optionPanel107'].forEach(id=>{
      const old=document.getElementById(id);
      if(old){old.classList.remove('open');old.setAttribute('aria-hidden','true');old.style.setProperty('display','none','important');}
    });
    activeTab='weight';openSection='weight';
    snapshot114=capture114(q);
    const modal=ensureModal114();
    render114();
    modal.style.removeProperty('display');
    modal.classList.add('open');
    modal.setAttribute('aria-hidden','false');
    modal.style.setProperty('display','flex','important');
    modal.style.setProperty('z-index','10090','important');
  }
  window.openOptionSettings114=open114;
  window.openOptionModal107=open114;
  window.openOptionModal108=open114;
  window.openOptionModal109=open114;
  window.openOptionModal110=open114;
  window.closeOptionModal107=close114;
  window.closeOptionModal108=close114;
  window.closeOptionModal109=close114;
  window.closeOptionModal110=close114;

  // Force all "Настройки вариантов" entries, even older ones re-rendered later,
  // to open the one canonical dialog, not the old hd107 per-option modal.
  const oldRender114=window.renderPanel||renderPanel;
  window.renderPanel=function(){
    oldRender114?.();
    const props=document.getElementById('properties');
    if(props){
      props.querySelectorAll('button').forEach(btn=>{
        if(/Настройки вариантов/i.test(btn.textContent||'')){
          btn.onclick=function(e){e?.preventDefault?.();open114();};
          btn.removeAttribute('data-v107-old');
        }
      });
    }
  };
  renderPanel=window.renderPanel;
})();


/* v120: recover the active builder after accidental reloads without reusing question IDs. */
(function(){
    function saveRecoverySnapshot(){
        if(document.body?.dataset.page!=='builder'||!surveyMeta?.title)return;
        /* v227: «Настройки → Холст и черновики → Автосохранение черновика».
           Выключенный флаг не даёт конструктору писать копию в localStorage —
           восстановления после перезагрузки тогда нет. По умолчанию включено. */
        if(typeof hdCreatorSettingEnabled==='function'&&!hdCreatorSettingEnabled('autosaveDraft'))return;
        /* v240: снимок берётся тем же сборщиком, что и «Сохранить»/«Опубликовать»
           (app-builder-core.js). Иначе копия для восстановления расходилась с
           сохраняемым определением: в ней оставались связи на удалённые вопросы
           и рассинхронизированный nextQuestionId. */
        const collected=typeof hdCollectSurveyDefinition==='function'?hdCollectSurveyDefinition({commitEditors:false}):null;
        const snapshot={
            version:1,
            currentSurveyId,
            surveyMeta:collected?collected.meta:JSON.parse(JSON.stringify(surveyMeta)),
            questions:collected?collected.questions:JSON.parse(JSON.stringify(questions)),
            sections:collected?collected.sections:JSON.parse(JSON.stringify(sections)),
            rules:collected?collected.rules:JSON.parse(JSON.stringify(rules)),
            savedAt:Date.now()
        };
        try{localStorage.setItem('healthdiary_builder_recovery_v120',JSON.stringify(snapshot));}catch(error){console.warn('Не удалось сохранить восстановление конструктора',error);}
    }
    /* v240: снимок нужен публикации — публикация пишет черновик в localStorage
       ДО запроса, чтобы состояние холста не потерялось при ошибке сервера. */
    window.hdSaveBuilderRecoverySnapshot=saveRecoverySnapshot;
    const enter=window.enterBuilder;
    if(typeof enter==='function')window.enterBuilder=function(...args){
        const result=enter.apply(this,args);
        saveRecoverySnapshot();
        if(window.__hdBuilderPayloadPendingCleanup){try{localStorage.removeItem('healthdiary_builder_payload_v1');}catch (e) { console.warn('[hd] подавленное исключение', e); }window.__hdBuilderPayloadPendingCleanup=false;}
        return result;
    };
    window.addEventListener('beforeunload',saveRecoverySnapshot);
    document.addEventListener('visibilitychange',()=>{if(document.visibilityState==='hidden')saveRecoverySnapshot();});
})();


/* ================= v240 — публикация сохраняет актуальное определение ================= */
/*
 * Проблема (пункт «стрелки пропали после публикации»): публикация могла уйти
 * с состоянием, которого ещё нет ни в черновике, ни на сервере. «Опубликовать»
 * собирала определение своим кодом (confirmPublishSurvey в
 * builder-interaction-polish.js и hdCurrentSurveyPayload в
 * app-auth-and-roles.js), а «Сохранить» — своим (saveSurveyDraftV40). Из-за
 * этого незавершённый inline-редактор и «грязные» связи попадали в публикацию
 * не так, как в черновик, а ошибка сохранения не останавливала публикацию.
 *
 * Что делает этот блок (загружается после builder-interaction-polish.js,
 * поэтому перекрывает финальные редакции функций):
 *   1) модель и серверный payload собираются одним hdCollectSurveyDefinition()
 *      (app-builder-core.js) — с подтверждением редакторов и нормализацией
 *      связей;
 *   2) перед публикацией пишется черновик в localStorage (снимок
 *      восстановления) — даже если публикация упадёт, состояние не теряется;
 *   3) если модель изменилась после последнего сохранения, сначала выполняется
 *      «Сохранить» с индикатором «Сохраняем…»; ошибка сохранения останавливает
 *      публикацию и объясняет причину;
 *   4) после успеха подпись сохранённого состояния обновляется — повторная
 *      публикация без изменений не делает лишнего сохранения.
 */
(function(){
    if(!document.body||document.body.dataset.page!=='builder')return;
    if(typeof window.hdCollectSurveyDefinition!=='function'||typeof window.hdDefinitionSignature!=='function')return;

    let savedSignature=null;   // подпись последнего сохранённого состояния
    let busy=false;            // защита от двойного клика по «Опубликовать»

    /* Нормализованные связи возвращаем в модель. Это то же самое, что
       отправится на сервер, поэтому холст, черновик и публикация не расходятся:
       без такого выравнивания связь с маркером удалённого раздела оставалась в
       rules, но не рисовалась (renderSvg не находит порт раздела). */
    function syncRulesFromCollector(){
        let collected=null;
        try{collected=hdCollectSurveyDefinition({commitEditors:false});}catch(e){return null;}
        if(!collected)return null;
        const before=JSON.stringify(Array.isArray(rules)?rules:[]);
        const after=JSON.stringify(collected.rules||[]);
        if(before!==after){
            rules=collected.rules||[];
            if(typeof nextRId==='number'){
                nextRId=Math.max(nextRId,...rules.map(rule=>Number(rule&&rule.id)||0))+1;
            }
        }
        if(surveyMeta&&collected.meta&&Number(collected.meta.nextQuestionId)>0){
            surveyMeta.nextQuestionId=collected.meta.nextQuestionId;
        }
        return collected;
    }

    function currentSignature(){
        try{return hdDefinitionSignature(hdCollectSurveyDefinition({commitEditors:false}));}catch(e){return null;}
    }

    /* Опрос, открытый на редактирование, уже лежит в коллекции и на сервере —
       его загруженное состояние и есть «сохранённое». Новый опрос (id ещё нет)
       не сохранён нигде: первая публикация обязана сначала сохранить черновик.
       Состояние применяет router.js (__prepareBuilderPage) уже после загрузки
       этого модуля, а раскладка разделов досчитывается первым кадром, поэтому
       подпись загруженного состояния снимаем один раз, после первой раскладки.
       Раньше «эталона» не было вовсе, и публикация неизменённого опроса делала
       лишнее сохранение. */
    const hadExistingSurveyAtLoad=(typeof currentSurveyId!=='undefined'&&currentSurveyId!=null);
    let baselineSettled=false;
    function settleSavedBaseline(){
        if(baselineSettled)return;
        baselineSettled=true;
        /* Признак «уже сохранён» проверяем в момент снимка, а не при загрузке
           модуля: состояние (и currentSurveyId) применяет router.js уже после
           этого файла. Новый опрос id не имеет — эталона нет, и первая
           публикация сначала сохранит черновик. */
        const existing=hadExistingSurveyAtLoad||(typeof currentSurveyId!=='undefined'&&currentSurveyId!=null);
        if(!existing){savedSignature=null;return;}
        savedSignature=currentSignature();
    }
    /* Эталон снимаем один раз, после первой раскладки холста (её досчитывают
       renderNodes и модули геометрии разделов). Всё, что изменится позже —
       правка пользователя или программный импорт, — считается «грязным» и
       сохраняется перед публикацией. */
    try{setTimeout(settleSavedBaseline,600);}catch(e){settleSavedBaseline();}

    function publishActionButton(){
        return document.querySelector('.access-settings-actions .access-publish');
    }

    /* Гарантия «черновик сохранён до публикации». Возвращает
       {ok:false} — публикация не должна начинаться. */
    async function ensureDefinitionSaved(){
        if(typeof hdCommitBuilderEditors==='function')hdCommitBuilderEditors();
        const prepared=syncRulesFromCollector();
        const signature=prepared?hdDefinitionSignature(prepared):null;
        if(signature!=null&&savedSignature!=null&&signature===savedSignature)return {ok:true,skipped:true};

        const button=publishActionButton();
        const previousHtml=button?button.innerHTML:null;
        if(button){
            button.disabled=true;
            button.innerHTML='Сохраняем…';
            button.setAttribute('aria-busy','true');
        }
        let result=true;
        try{
            result=typeof window.saveSurvey==='function'?await window.saveSurvey():true;
        }catch(error){
            result=false;
            if(typeof hdToast==='function')hdToast('Черновик не сохранён: '+((error&&error.message)||'ошибка'));
        }finally{
            if(button){
                button.disabled=false;
                button.removeAttribute('aria-busy');
                if(previousHtml!=null)button.innerHTML=previousHtml;
            }
        }
        if(result===false){
            if(typeof showToast==='function')showToast('Публикация не начата: черновик не сохранился. Проверьте хранилище браузера и повторите.');
            return {ok:false};
        }
        savedSignature=currentSignature();
        return {ok:true};
    }

    /* «Опубликовать» в шапке конструктора: открывает окно доступа. Перед этим
       подтверждаем ввод редакторов и сохраняем снимок черновика в localStorage,
       чтобы окно доступа (и возможная ошибка сервера) не унесли состояние. */
    const previousPublishSurvey=window.publishSurvey;
    if(typeof previousPublishSurvey==='function'){
        window.publishSurvey=function(){
            if(typeof hdCommitBuilderEditors==='function')hdCommitBuilderEditors();
            syncRulesFromCollector();
            /* Нормализация связей могла вернуть на холст «невидимую» стрелку —
               перерисовываем слой связей, чтобы окно доступа показывало то же
               состояние, которое сейчас уйдёт в публикацию. */
            try{
                if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw();
                else if(typeof scheduleSvg==='function')scheduleSvg();
            }catch (e) { console.warn('[hd] подавленное исключение', e); }
            try{if(typeof window.hdSaveBuilderRecoverySnapshot==='function')window.hdSaveBuilderRecoverySnapshot();}catch (e) { console.warn('[hd] подавленное исключение', e); }
            return previousPublishSurvey.apply(this,arguments);
        };
    }

    /* Подтверждение публикации в окне доступа. Сначала «Сохранить» (если модель
       изменилась), и только затем публикация — с тем же определением. */
    const previousConfirmPublish=window.confirmPublishSurvey;
    if(typeof previousConfirmPublish==='function'){
        window.confirmPublishSurvey=async function(){
            /* Один клик — одна публикация: иначе «Сохраняем…» и запросы
               дублируются при двойном нажатии. */
            if(busy)return false;
            busy=true;
            try{
                const guard=await ensureDefinitionSaved();
                if(guard&&guard.ok===false)return false;
                const result=await previousConfirmPublish.apply(this,arguments);
                if(typeof currentSurveyId!=='undefined'&&currentSurveyId!=null){
                    savedSignature=currentSignature();
                }
                return result;
            }finally{
                busy=false;
            }
        };
    }

    /* «Сохранить» обновляет подпись: последующая публикация без правок не
       сохраняет повторно. */
    const previousSaveSurvey=window.saveSurvey;
    if(typeof previousSaveSurvey==='function'){
        window.saveSurvey=async function(){
            const result=await previousSaveSurvey.apply(this,arguments);
            if(result!==false)savedSignature=currentSignature();
            return result;
        };
    }

    /* Серверный payload (hdCurrentSurveyPayload → hdServerSaveCurrent →
       hdServerPublishCurrent) собирается тем же сборщиком, поэтому на сервер
       уходит ровно то определение, что записано в черновике. */
    const previousPayload=window.hdCurrentSurveyPayload;
    if(typeof previousPayload==='function'){
        window.hdCurrentSurveyPayload=function(){
            const previous=previousPayload.apply(this,arguments)||{};
            let collected=null;
            try{collected=hdCollectSurveyDefinition({commitEditors:false});}catch(e){collected=null;}
            if(!collected)return previous;
            return {
                id:previous.id!==undefined?previous.id:collected.id,
                meta:collected.meta,
                sections:collected.sections,
                questions:collected.questions,
                rules:collected.rules
            };
        };
    }
})();


