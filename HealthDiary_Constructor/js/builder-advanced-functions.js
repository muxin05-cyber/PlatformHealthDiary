/* HealthDiary module: Advanced-functions menu and scoring/option modal behavior.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v107 — simple Advanced Functions + modal option settings ================= */
(function(){
    const q107=()=>questions.find(q=>Number(q.id)===Number(selectedQuestionId))||null;
    const scoreBtnId='hd107-score-item';
    const optionModalId='optionPanel107';

    function ensureQ107(q){
        if(!q)return;
        if(q.scoreWeight==null)q.scoreWeight=1;
        if(!Array.isArray(q.options))q.options=[];
        if(!Array.isArray(q.optionWeights))q.optionWeights=[];
        if(!Array.isArray(q.optionReverse))q.optionReverse=[];
        if(!Array.isArray(q.optionHidden))q.optionHidden=[];
        while(q.optionWeights.length<q.options.length)q.optionWeights.push(0);
        while(q.optionReverse.length<q.options.length)q.optionReverse.push(false);
        while(q.optionHidden.length<q.options.length)q.optionHidden.push(false);
        q.optionWeights.length=q.options.length;
        q.optionReverse.length=q.options.length;
        q.optionHidden.length=q.options.length;
    }

    function optionVisibilityRule107(q,i){
        return Array.isArray(q.optionVisibility)?(q.optionVisibility[i]||null):null;
    }

    function visibilityQuestionOptions107(q,i){
        const current=optionVisibilityRule107(q,i);
        return questions.filter(x=>Number(x.id)!==Number(q.id)).map(x=>{
            const sel=current?.questionId!=null&&Number(current.questionId)===Number(x.id)?' selected':'';
            return `<option value="${x.id}"${sel}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${escapeHtml(truncate(x.text||'Без текста',34))}</option>`;
        }).join('');
    }

    function optionModalHtml107(q){
        ensureQ107(q);
        const rows=q.options.map((o,i)=>{
            const rule=optionVisibilityRule107(q,i);
            const op=rule?.operator||'eq';
            return `
            <div class="hd107-option-card">
              <div class="hd107-option-card-head">
                <div class="hd107-option-number">${i+1}</div>
                <div class="hd107-option-text">
                  <b>${escapeHtml(o||'Вариант ответа')}</b>
                  <span>Настройка варианта</span>
                </div>
                <div class="hd107-option-move">
                  <button type="button" onclick="moveOption103(${q.id*0+i},-1)" ${i===0?'disabled':''}>↑</button>
                  <button type="button" onclick="moveOption103(${q.id*0+i},1)" ${i===q.options.length-1?'disabled':''}>↓</button>
                </div>
              </div>
              <div class="hd107-option-controls">
                <label><span>Вес</span><input type="number" step="0.1" value="${q.optionWeights[i]??0}" oninput="updateOptionWeight103(${i},this.value)"></label>
                <label class="hd107-check"><input type="checkbox" ${q.optionReverse[i]?'checked':''} onchange="toggleOptionReverse103(${i},this.checked)"><span>Reverse</span></label>
                <label class="hd107-check"><input type="checkbox" ${q.optionHidden[i]?'checked':''} onchange="toggleOptionHidden103(${i},this.checked)"><span>Скрыт</span></label>
              </div>
              <div class="hd107-option-visibility">
                <div class="hd107-visibility-title">Показывать вариант</div>
                <div class="hd107-visibility-grid">
                  <select onchange="setOptionVisibility104(${q.id},${i},'questionId',this.value)">
                    <option value="">Всегда</option>${visibilityQuestionOptions107(q,i)}
                  </select>
                  <select ${rule?.questionId?'':'disabled'} onchange="setOptionVisibility104(${q.id},${i},'operator',this.value)">
                    <option value="eq" ${op==='eq'?'selected':''}>равно</option>
                    <option value="neq" ${op==='neq'?'selected':''}>не равно</option>
                    <option value="contains" ${op==='contains'?'selected':''}>содержит</option>
                    <option value="gt" ${op==='gt'?'selected':''}>больше</option>
                    <option value="gte" ${op==='gte'?'selected':''}>не меньше</option>
                    <option value="lt" ${op==='lt'?'selected':''}>меньше</option>
                    <option value="lte" ${op==='lte'?'selected':''}>не больше</option>
                  </select>
                  <input ${rule?.questionId?'':'disabled'} value="${escapeAttr(rule?.value||'')}" placeholder="значение" oninput="setOptionVisibility104(${q.id},${i},'value',this.value)">
                </div>
              </div>
            </div>`;
        }).join('');
        return rows||'<div class="hd107-empty">Добавьте варианты ответа в карточке вопроса.</div>';
    }

    function openOptionModal107(){
        const q=q107(); if(!q)return;
        ensureQ107(q);
        let modal=document.getElementById(optionModalId);
        if(!modal){
            modal=document.createElement('div');
            modal.id=optionModalId;
            modal.className='modal-backdrop';
            modal.innerHTML=`<div class="hd107-option-modal">
              <button type="button" class="modal-close" onclick="closeOptionModal107()">×</button>
              <div class="hd107-modal-header">
                <div class="hd107-modal-kicker">НАСТРОЙКИ ВАРИАНТОВ</div>
                <h2>Варианты ответа</h2>
                <p>Настройте вес, Reverse, скрытие и условия отображения для каждого варианта.</p>
              </div>
              <div class="hd107-option-modal-body" id="hd107-option-modal-body"></div>
              <div class="hd107-modal-footer"><button type="button" onclick="closeOptionModal107()">Готово</button></div>
            </div>`;
            document.body.appendChild(modal);
        }
        modal.querySelector('#hd107-option-modal-body').innerHTML=optionModalHtml107(q);
        modal.classList.add('open');
        modal.setAttribute('aria-hidden','false');
    }
    window.openOptionModal107=openOptionModal107;

    window.closeOptionModal107=function(){
        const m=document.getElementById(optionModalId);
        if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true');}
    };

    function advancedOpen107(){
        try{return sessionStorage.getItem('hd107-advanced-open')==='1'}catch(e){return false}
    }
    function setAdvancedOpen107(v){
        try{sessionStorage.setItem('hd107-advanced-open',v?'1':'0')}catch (e) { console.warn('[hd] подавленное исключение', e); }
    }
    function syncAdvancedChevron107(row,open){
        if(!row)return;
        const toggle=row.querySelector('.hd107-advanced-toggle');
        if(toggle)toggle.setAttribute('aria-expanded',open?'true':'false');
        const chevron=row.querySelector('.hd107-chevron');
        if(chevron)chevron.classList.toggle('is-open',!!open);
    }
    window.toggleAdvancedPanel107=function(){
        const row=document.querySelector('.hd107-advanced-row');
        const body=document.querySelector('.hd107-advanced-body');
        if(!row||!body)return;
        const open=body.classList.toggle('open');
        row.classList.toggle('open',open);
        syncAdvancedChevron107(row,open);
        setAdvancedOpen107(open);
    };

    window.toggleReverseScore107=function(checked){
        const q=q107();if(!q)return;
        q.reverseScore=!!checked;
    };

    window.toggleScoringEnabled107=function(checked){
        const q=q107();if(!q)return;
        q.scoringEnabled=!!checked;
        try{renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    };

    function ensureAdvanced107(props){
        if(!props)return;
        props.querySelectorAll('.v105-score-panel-row,.v106-advanced-row').forEach(x=>x.remove());

        let row=props.querySelector('.hd107-advanced-row');
        if(!row){
            row=document.createElement('div');
            row.className='hd107-advanced-row';
            row.innerHTML=`
              <button type="button" class="hd107-advanced-toggle" onclick="toggleAdvancedPanel107()">
                <span>Расширенные функции</span>
                <span class="hd107-chevron" aria-hidden="true"><svg viewBox="0 0 24 24" aria-hidden="true" focusable="false"><path d="M6.4 9.5 12 15.1l5.6-5.6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"></path></svg></span>
              </button>
              <div class="hd107-advanced-body">
                <button type="button" class="hd107-advanced-item" onclick="openScoring104()">
                  <span><b>Подсчёт баллов</b><small>Формула, субшкалы, пороги и интерпретации</small></span>
                  <i>↗</i>
                </button>
                <div class="hd107-advanced-item hd107-coeff-item">
                  <span><b>Коэффициент вопроса</b><small>Влияет в «Взвешенном» режиме и в своей формуле</small></span>
                  <input id="hd107-question-weight" type="number" step="0.1" value="1"
                         oninput="updateScoreWeight104(selectedQuestionId,this.value)">
                </div>
                <div class="hd107-advanced-item hd107-flag-item" data-hd107-flag="reverse" style="display:none">
                  <span><b>Обратный пункт</b><small>Балл шкалы считается как минимум + максимум − ответ</small></span>
                  <label class="v110-mini-switch"><input id="hd107-reverse-score" type="checkbox" onchange="toggleReverseScore107(this.checked)"><i></i></label>
                </div>
                <div class="hd107-advanced-item hd107-flag-item" data-hd107-flag="scoring" style="display:none">
                  <span><b>Учитывать в подсчёте</b><small>Выключите, если вопрос не должен влиять на балл</small></span>
                  <label class="v110-mini-switch"><input id="hd107-scoring-enabled" type="checkbox" onchange="toggleScoringEnabled107(this.checked)"><i></i></label>
                </div>
                <button type="button" class="hd107-advanced-item" onclick="openOptionModal107()">
                  <span><b>Настройки вариантов</b><small>Вес, Reverse, скрытие и условия отображения</small></span>
                  <i>↗</i>
                </button>
              </div>`;
            props.appendChild(row);
        }

        const q=q107();
        if(q){
            ensureQ107(q);
            const weight=row.querySelector('#hd107-question-weight');
            if(weight && document.activeElement!==weight)weight.value=Number.isFinite(Number(q.scoreWeight))?q.scoreWeight:1;

            const reverseItem=row.querySelector('[data-hd107-flag="reverse"]');
            const reverse=row.querySelector('#hd107-reverse-score');
            const reverseApplies=q.type==='scale'||q.type==='likert';
            if(reverseItem)reverseItem.style.setProperty('display',reverseApplies?'flex':'none','important');
            if(reverse)reverse.checked=!!q.reverseScore;

            const scoringItem=row.querySelector('[data-hd107-flag="scoring"]');
            const scoring=row.querySelector('#hd107-scoring-enabled');
            const scoringApplies=['single','multiple','yesno','scale','number','likert'].includes(q.type);
            if(scoringItem)scoringItem.style.setProperty('display',scoringApplies?'flex':'none','important');
            if(scoring)scoring.checked=q.scoringEnabled!==false;
        }
        const open=advancedOpen107();
        row.classList.toggle('open',open);
        row.querySelector('.hd107-advanced-body').classList.toggle('open',open);
        syncAdvancedChevron107(row,open);
    }

    /* Compact right-panel entry; no header button and no observers. */
    const basePanel107=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        basePanel107?.();
        const props=document.getElementById('properties');
        if(!props)return;

        /* Old inline blocks are now accessed through Advanced Functions. */
        props.querySelectorAll('.v103-option-settings,.v104-question-score,.v103-number-settings').forEach(x=>x.remove());
        props.querySelectorAll('.v103-required-row').forEach(x=>x.remove());

        ensureAdvanced107(props);
    };
    renderPanel=window.renderPanel;

    /* When the scoring modal opens, make it visually rich without changing its data model. */
    const oldOpenScoring107=window.openScoring104;
    window.openScoring104=function(){
        oldOpenScoring107?.();
        const modal=document.querySelector('#scorePanel104 .v104-score-modal');
        if(!modal)return;
        modal.classList.add('hd107-score-modal');
        const head=modal.querySelector('.v104-score-head');
        if(head && !head.querySelector('.hd107-score-summary')){
            const summary=document.createElement('div');
            summary.className='hd107-score-summary';
            summary.innerHTML=`
              <div><b>${questions.length}</b><span>вопросов</span></div>
              <div><b>${ensureScoring104().scales.length}</b><span>субшкал</span></div>
              <div><b>${ensureScoring104().cutoffs.length}</b><span>порогов</span></div>`;
            head.appendChild(summary);
        }
        document.querySelector('#scorePanel104 .modal-close')?.classList.add('hd107-modal-close');
        renderScorePanel104();
        modal.querySelectorAll('.v104-score-section').forEach((sec,i)=>{
            sec.classList.add('hd107-score-card');
            const icons=['Σ','ƒ','Q','◒','↔','✓','≟','☑'];
            let icon=sec.querySelector('.hd107-score-icon');
            if(!icon){
                icon=document.createElement('span');
                icon.className='hd107-score-icon';
                icon.textContent=icons[i]||'•';
                sec.prepend(icon);
            }
        });
        modal.parentElement?.classList.add('hd107-score-backdrop');
    };

    /* Rebuild score modal summary after adding/removing scales/cutoffs. */
    function refreshScoreDecoration107(){
        const m=document.getElementById('scorePanel104'); if(!m?.classList.contains('open'))return;
        const modal=m.querySelector('.v104-score-modal'); if(!modal)return;
        const head=modal.querySelector('.v104-score-head');
        const s=ensureScoring104();
        const summary=head?.querySelector('.hd107-score-summary');
        if(summary){
            summary.innerHTML=`<div><b>${questions.length}</b><span>вопросов</span></div><div><b>${s.scales.length}</b><span>субшкал</span></div><div><b>${s.cutoffs.length}</b><span>порогов</span></div>`;
        }
    }
    ['addScale104','removeScale104','addCutoff104','removeCutoff104'].forEach(name=>{
        const fn=window[name];
        if(typeof fn==='function'){
            window[name]=function(){
                const result=fn.apply(this,arguments);
                refreshScoreDecoration107();
                return result;
            };
        }
    });

    requestAnimationFrame(()=>{try{renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }});
})();

/* ================= v109 — reference-faithful settings dialogs ================= */
(function(){
    function q109(){
        return questions.find(q=>Number(q.id)===Number(selectedQuestionId))||null;
    }
    function ensureQ109(q){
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

    function optionRows109(q,tab){
        ensureQ109(q);
        return q.options.map((o,i)=>{
            const title=escapeHtml(o||`Вариант ${i+1}`);
            if(tab==='weight'){
                return `<div class="hd109-option-row">
                  <span class="hd109-grip">⠿</span>
                  <span class="hd109-option-title">${title}</span>
                  <label class="hd109-weight-field"><span>Вес</span><input type="number" step="0.1" value="${q.optionWeights[i]??0}" oninput="updateOptionWeight103(${i},this.value)"></label>
                  <span class="hd109-score-pill">${Number(q.optionWeights[i]??0).toFixed(1)}</span>
                </div>`;
            }
            if(tab==='reverse'){
                return `<div class="hd109-simple-row">
                  <span><b>${title}</b><small>Инвертировать значение при подсчёте</small></span>
                  <label class="hd109-check"><input type="checkbox" ${q.optionReverse[i]?'checked':''} onchange="toggleOptionReverse103(${i},this.checked)"><span>Reverse</span></label>
                </div>`;
            }
            if(tab==='hidden'){
                return `<div class="hd109-simple-row">
                  <span><b>${title}</b><small>Не показывать пользователю по умолчанию</small></span>
                  <label class="hd109-check"><input type="checkbox" ${q.optionHidden[i]?'checked':''} onchange="toggleOptionHidden103(${i},this.checked)"><span>Скрыт</span></label>
                </div>`;
            }
            if(tab==='order'){
                return `<div class="hd109-order-row">
                  <span class="hd109-grip">⠿</span><b>${title}</b>
                  <div><button type="button" onclick="moveOption103(${i},-1)" ${i===0?'disabled':''}>↑</button><button type="button" onclick="moveOption103(${i},1)" ${i===q.options.length-1?'disabled':''}>↓</button></div>
                </div>`;
            }
            const rule=q.optionVisibility[i]||null;
            const op=rule?.operator||'eq';
            const qopts=questions.filter(x=>Number(x.id)!==Number(q.id)).map(x=>{
                const sel=rule?.questionId!=null&&Number(rule.questionId)===Number(x.id)?' selected':'';
                return `<option value="${x.id}"${sel}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${escapeHtml(truncate(x.text||'Без текста',36))}</option>`;
            }).join('');
            return `<div class="hd109-condition-row">
              <div class="hd109-condition-option"><b>${title}</b><small>Условие отображения</small></div>
              <select onchange="setOptionVisibility104(${q.id},${i},'questionId',this.value)"><option value="">Всегда показывать</option>${qopts}</select>
              <select ${rule?.questionId?'':'disabled'} onchange="setOptionVisibility104(${q.id},${i},'operator',this.value)">
                <option value="eq" ${op==='eq'?'selected':''}>равно</option>
                <option value="neq" ${op==='neq'?'selected':''}>не равно</option>
                <option value="contains" ${op==='contains'?'selected':''}>содержит</option>
                <option value="gt" ${op==='gt'?'selected':''}>больше</option>
                <option value="gte" ${op==='gte'?'selected':''}>не меньше</option>
                <option value="lt" ${op==='lt'?'selected':''}>меньше</option>
                <option value="lte" ${op==='lte'?'selected':''}>не больше</option>
              </select>
              <input ${rule?.questionId?'':'disabled'} value="${escapeAttr(rule?.value||'')}" placeholder="Значение" oninput="setOptionVisibility104(${q.id},${i},'value',this.value)">
            </div>`;
        }).join('');
    }

    function tabTitle109(tab){
        return ({weight:'Вес',reverse:'Reverse',hidden:'Скрытие',order:'Порядок',condition:'Условия'})[tab]||'Вес';
    }

    function renderOptionModalTab109(tab='weight'){
        const q=q109();if(!q)return;
        ensureQ109(q);
        const body=document.getElementById('hd109-option-body');if(!body)return;
        const data={
          weight:{title:'Вес вариантов',desc:'Задайте вес для каждого варианта ответа. Вес используется при расчёте итогового балла.'},
          reverse:{title:'Reverse coding',desc:'Инвертируйте вклад выбранных вариантов при подсчёте.'},
          hidden:{title:'Скрытие вариантов',desc:'Управляйте тем, какие варианты доступны пользователю по умолчанию.'},
          order:{title:'Порядок вариантов',desc:'Измените порядок отображения вариантов ответа.'},
          condition:{title:'Условия отображения',desc:'Показывайте варианты в зависимости от предыдущих ответов.'}
        }[tab];
        body.innerHTML=`
          <div class="hd109-main-card">
            <div class="hd109-main-card-head">
              <div class="hd109-round-icon">${tab==='weight'?'⚖':tab==='reverse'?'↻':tab==='hidden'?'◉':tab==='order'?'≡':'⌘'}</div>
              <div><h3>${data.title}</h3><p>${data.desc}</p></div>
              <span class="hd109-card-chevron">⌃</span>
            </div>
            ${tab==='weight'?`<div class="hd109-table-head"><span>Вариант</span><span>Вес</span></div>`:''}
            <div class="hd109-list">${optionRows109(q,tab)||'<div class="hd109-empty">Добавьте варианты ответа в карточке вопроса.</div>'}</div>
            ${tab==='weight'?'<button type="button" class="hd109-add-option">＋ &nbsp;Добавить вариант</button>':''}
          </div>
          ${tab!=='weight'?`<div class="hd109-secondary-hint">Настройка применяется к выбранному вопросу и сохраняется автоматически.</div>`:''}`;
        body.querySelector('.hd109-add-option')?.addEventListener('click',()=>{window.addOption?.();renderOptionModalTab109(tab)});
    }
    window.openOptionModal108=function(){
        const q=q109();if(!q)return;
        let m=document.getElementById('hd108-option-modal');
        if(!m){
            m=document.createElement('div');
            m.id='hd108-option-modal';
            m.className='modal-backdrop hd109-modal-backdrop';
            m.innerHTML=`<div class="hd109-modal">
              <button type="button" class="hd109-close" onclick="closeOptionModal109()">×</button>
              <div class="hd109-modal-head">
                <div class="hd109-kicker">РАСШИРЕННЫЕ ФУНКЦИИ</div>
                <div class="hd109-title-row"><div class="hd109-title-icon">☷</div><div><h2>Настройки вариантов</h2><p>Управляйте весами, видимостью, порядком и другими параметрами вариантов ответа.</p></div></div>
              </div>
              <div class="hd109-tabs">
                <button data-tab="weight" type="button">Вес</button>
                <button data-tab="reverse" type="button">Reverse</button>
                <button data-tab="hidden" type="button">Скрытие</button>
                <button data-tab="order" type="button">Порядок</button>
                <button data-tab="condition" type="button">Условия</button>
              </div>
              <div id="hd109-option-body" class="hd109-modal-content"></div>
              <div class="hd109-footer"><button type="button" onclick="closeOptionModal109()">Отмена</button><button class="primary" type="button" onclick="closeOptionModal109()">Применить</button></div>
            </div>`;
            document.body.appendChild(m);
            m.querySelectorAll('.hd109-tabs button').forEach(b=>b.addEventListener('click',()=>{
                m.querySelectorAll('.hd109-tabs button').forEach(x=>x.classList.toggle('active',x===b));
                renderOptionModalTab109(b.dataset.tab);
            }));
        }
        const first=m.querySelector('.hd109-tabs button[data-tab="weight"]');
        m.querySelectorAll('.hd109-tabs button').forEach(x=>x.classList.toggle('active',x===first));
        renderOptionModalTab109('weight');
        m.classList.add('open');m.setAttribute('aria-hidden','false');
    };
    window.closeOptionModal109=function(){
        const m=document.getElementById('hd108-option-modal');
        if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true')}
    };
    /* Keep older button target valid. */
    window.closeOptionModal107=window.closeOptionModal109;

    const oldScoreOpen109=window.openScoring104;
    window.openScoring104=function(){
        oldScoreOpen109?.();
        requestAnimationFrame(()=>{
            const m=document.getElementById('scorePanel104');
            const modal=m?.querySelector('.v104-score-modal');
            if(!modal)return;
            modal.classList.add('hd109-score-modal');
            const head=modal.querySelector('.v104-score-head');
            if(head){
                let title=modal.querySelector('.hd109-score-title-wrap');
                if(!title){
                    title=document.createElement('div');
                    title.className='hd109-score-title-wrap';
                    title.innerHTML=`<div class="hd109-score-title-icon">☆</div><div><div class="hd109-kicker">НАСТРОЙКА РЕЗУЛЬТАТА</div><h2>Подсчёт баллов</h2><p>Настройте формулу расчёта, субшкалы, пороги и интерпретацию результатов опроса.</p></div>`;
                    const oldH2=head.querySelector('h2'), oldP=head.querySelector('p');
                    oldH2?.remove();oldP?.remove();
                    head.prepend(title);
                }
                let summary=head.querySelector('.hd109-score-summary');
                if(!summary){
                    const s=ensureScoring104();
                    summary=document.createElement('div');
                    summary.className='hd109-score-summary';
                    summary.innerHTML=`<div><span>Вопросов</span><b>${questions.length}</b></div><div><span>Субшкал</span><b>${s.scales.length}</b></div><div><span>Порогов</span><b>${s.cutoffs.length}</b></div>`;
                    head.appendChild(summary);
                }
            }
            modal.querySelectorAll('.v104-score-section').forEach(sec=>sec.classList.add('hd109-score-card'));
            m.classList.add('hd109-modal-backdrop');
        });
    };

    /* Rename legacy button/entry labels if an old layer recreates them. */
    const panelSync109=()=>{
        const props=document.getElementById('properties');if(!props)return;
        const adv=props.querySelector('.hd108-advanced')||props.querySelector('.hd107-advanced-row');
        if(!adv)return;
        adv.querySelectorAll('b').forEach(b=>{
            if(b.textContent.trim()==='Подсчёт баллов')b.textContent='Подсчёт баллов';
            if(b.textContent.trim()==='Настройки вариантов')b.textContent='Настройки вариантов';
        });
    };
    requestAnimationFrame(panelSync109);
})();

/* ================= v233 — «Переход» в основной панели, ветвления по ответам — в «Расширенных функциях» ================= */
/* Раньше базовая панель (app-builder-core.renderPanel) выводила всю логику
   перехода сразу в блоке «Логика перехода»: строку «После ответа →», строку на
   каждый вариант ответа, условный переход по шкале/множественному выбору и
   список уже созданных связей. Теперь в основной панели остаётся компактный
   блок «Переход» (режим + конкретный вопрос), а вся логика «по ответам»
   переезжает в «Расширенные функции» (по умолчанию свёрнуты).

   Модель не меняется:
     • «Следующий вопрос» — исходящих правил нет, работает последовательность;
     • «К конкретному вопросу» — одно правило {isFromTop:true, kind:'normal'};
     • «Конец опроса / раздела» — терминальное правило {kind:'end', to:null}
       (стрелки не даёт, но помечает конец ветки и переживает сохранение);
     • «По ответу» — только раскрывает «Расширенные функции», где живут
       правила по вариантам (optionIndex/answer) и kind:'condition'.
   Вопрос по-прежнему использует один режим выхода, поэтому смена режима
   очищает прежние исходящие правила и честно сообщает об этом тостом. */
(function(){
    const N=v=>Number(v)||0;
    const isEN=()=>{try{return typeof hdLang==='function'&&hdLang()==='en'}catch(e){return false}};
    const T=(ru,en)=>isEN()?en:ru;
    const esc=s=>(typeof escapeHtml==='function'?escapeHtml(String(s??'')):String(s??''));
    const cut=(s,n)=>(typeof truncate==='function'?truncate(String(s??''),n):String(s??'').slice(0,n));

    /* Новые подписи — в тот же англо-русский словарь, что и остальной интерфейс. */
    try{
        if(typeof HD_I18N_EN==='object'&&HD_I18N_EN){
            Object.assign(HD_I18N_EN,{
                'Переход':'Transition',
                'Куда переходить':'Where to go next',
                'Следующий вопрос':'Next question',
                'Конец опроса / раздела':'End of survey / section',
                'К конкретному вопросу':'To a specific question',
                'Переход по ответу':'By answer',
                'Переходы по ответам':'Answer transitions',
                'Куда ведёт вопрос после ответа. Подробные ветвления — в «Расширенные функции».':'Where the question leads after an answer. Detailed branching lives in Advanced functions.',
                'Вопросы раздела идут по порядку, затем опрос переходит в следующий раздел.':'Questions follow their order; the survey then continues in the next section.',
                'Опрос (раздел) завершится после этого вопроса.':'The survey (section) ends after this question.',
                'Ответы ведут на выбранный вопрос.':'Answers lead to the selected question.',
                'Ветвления по ответам настраиваются ниже — в «Расширенные функции».':'Answer branches are configured below, in Advanced functions.',
                'Этот раздел':'This section','Другие разделы':'Other sections',
                'Конец раздела':'End of section','Без текста':'Untitled'
            });
        }
    }catch (e) { console.warn('[hd] подавленное исключение', e); }

    function cur233(){
        const list=typeof questions!=='undefined'&&Array.isArray(questions)?questions:[];
        return list.find(q=>N(q.id)===N(selectedQuestionId))||null;
    }
    function out233(q){
        return (Array.isArray(rules)?rules:[]).filter(r=>N(r.from)===N(q.id));
    }
    /* Действующий режим выхода выводится из самих правил, поэтому панель
       всегда синхронна модели (в том числе после импорта, undo и перетаскивания
       связей на холсте). */
    function mode233(q){
        const out=out233(q);
        if(out.some(r=>r.kind==='condition'||(!r.isFromTop&&r.kind!=='end'&&!r.generatedSectionSequence)))return 'answer';
        if(out.some(r=>r.isFromTop&&r.kind!=='condition'&&!r.generatedSectionSequence&&N(r.to)))return 'question';
        if(out.some(r=>r.kind==='end'))return 'end';
        return 'next';
    }
    function hint233(mode,q,common){
        if(mode==='next')return T('Вопросы раздела идут по порядку, затем опрос переходит в следующий раздел.','Questions follow their order; the survey then continues in the next section.');
        if(mode==='end')return T('Опрос (раздел) завершится после этого вопроса.','The survey (section) ends after this question.');
        if(mode==='question'){
            if(common&&common.sectionTargetId){
                const section=(typeof sections!=='undefined'?sections:[]).find(s=>N(s.id)===N(common.sectionTargetId));
                return T(`Сейчас переход ведёт в раздел «${section?.title||common.sectionTargetId}». Выбор вопроса ниже заменит его на переход к вопросу.`,`Currently the transition leads into the section “${section?.title||common.sectionTargetId}”. Picking a question below replaces it with a question transition.`);
            }
            return T('Ответы ведут на выбранный вопрос.','Answers lead to the selected question.');
        }
        return T('Ветвления по ответам настраиваются ниже — в «Расширенные функции».','Answer branches are configured below, in Advanced functions.');
    }
    function options233(q,current){
        const list=Array.isArray(questions)?questions:[];
        const other=list.filter(x=>N(x.id)!==N(q.id));
        const same=other.filter(x=>N(x.sectionId)===N(q.sectionId));
        const rest=other.filter(x=>N(x.sectionId)!==N(q.sectionId));
        const opt=x=>`<option value="${x.id}"${N(x.id)===N(current)?' selected':''}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${esc(cut(x.text||T('Без текста','Untitled'),34))}</option>`;
        if(!other.length)return `<option value="">${esc(T('В опросе пока один вопрос','The survey has a single question yet'))}</option>`;
        let html='';
        if(same.length)html+=`<optgroup label="${esc(T('Этот раздел','This section'))}">${same.map(opt).join('')}</optgroup>`;
        if(rest.length)html+=`<optgroup label="${esc(T('Другие разделы','Other sections'))}">${rest.map(opt).join('')}</optgroup>`;
        return html;
    }
    function cardHtml233(q){
        const mode=mode233(q);
        const out=out233(q);
        const common=out.find(r=>r.isFromTop&&r.kind!=='condition'&&!r.generatedSectionSequence&&N(r.to));
        const current=common?N(common.to):null;
        const option=(value,ru,en)=>`<option value="${value}"${mode===value?' selected':''}>${esc(T(ru,en))}</option>`;
        return `<div class="logic-title">${esc(T('Переход','Transition'))}</div>
          <div class="logic-subtitle">${esc(T('Куда ведёт вопрос после ответа. Подробные ветвления — в «Расширенные функции».','Where the question leads after an answer. Detailed branching lives in Advanced functions.'))}</div>
          <div class="logic-row hd233-mode-row">
            <div class="logic-answer"><label for="hd233-next-mode">${esc(T('Куда переходить','Where to go next'))}</label></div>
            <select id="hd233-next-mode" class="logic-select" aria-label="${esc(T('Куда переходить','Where to go next'))}" onchange="hdSetNextMode233(this.value)">
              ${option('next','Следующий вопрос','Next question')}
              ${option('end','Конец опроса / раздела','End of survey / section')}
              ${option('question','К конкретному вопросу','To a specific question')}
              ${option('answer','Переход по ответу','By answer')}
            </select>
          </div>
          <div class="logic-row hd233-target-row"${mode==='question'?'':' style="display:none"'}>
            <div class="logic-answer"><label for="hd233-next-target">${esc(T('Вопрос','Question'))}</label></div>
            <select id="hd233-next-target" class="logic-select" aria-label="${esc(T('Конкретный вопрос','Specific question'))}" onchange="hdSetNextTarget233(this.value)">
              ${options233(q,current)}
            </select>
          </div>
          <div class="logic-subtitle hd233-hint" style="margin-bottom:0">${esc(hint233(mode,q,common))}</div>`;
    }

    function setAdvancedOpen233(open){
        try{sessionStorage.setItem('hd107-advanced-open',open?'1':'0')}catch (e) { console.warn('[hd] подавленное исключение', e); }
        const row=document.querySelector('.hd107-advanced-row'),body=document.querySelector('.hd107-advanced-body');
        if(!row||!body)return;
        body.classList.toggle('open',open);
        row.classList.toggle('open',open);
        const toggle=row.querySelector('.hd107-advanced-toggle');
        if(toggle)toggle.setAttribute('aria-expanded',open?'true':'false');
        const chevron=row.querySelector('.hd107-chevron');
        if(chevron)chevron.classList.toggle('is-open',!!open);
    }

    /* Логика «по ответам» уезжает в тело «Расширенных функций», ничего не теряя:
       те же узлы, те же inline-обработчики, та же модель правил. */
    function moveAnswerLogic233(props,moved){
        const body=props.querySelector('.hd107-advanced-body');
        /* Страховка: если соседний слой не создал секцию «Расширенные функции»,
           ничего не теряем — возвращаем строки на место, в карточку. */
        if(!body){
            const card=props.querySelector('.logic-card');
            moved.forEach(node=>{if(card)card.appendChild(node)});
            return null;
        }
        const box=document.createElement('div');
        box.className='hd233-answer-logic';
        box.style.cssText='display:flex;flex-direction:column;gap:6px;padding:2px 0 6px';
        const title=document.createElement('div');
        title.className='condition-title';
        title.textContent=T('Переходы по ответам','Answer transitions');
        const sub=document.createElement('div');
        sub.className='condition-subtitle';
        sub.textContent=T('Действуют, пока у вопроса нет общего перехода. Режим «Переход по ответу» в блоке «Переход» раскрывает эту секцию.','They apply while the question has no common transition. The “By answer” mode in the Transition card expands this section.');
        box.appendChild(title);
        box.appendChild(sub);
        if(moved.length){
            moved.forEach(node=>{
                if(node.classList&&node.classList.contains('connection-list'))node.style.marginTop='0';
                box.appendChild(node);
            });
            /* Терминальное правило не имеет вопроса-цели — базовая панель
               подписывает его «Qnull». */
            box.querySelectorAll('.connection-item > span').forEach(span=>{
                if(span.textContent.indexOf('Qnull')>=0)span.textContent=span.textContent.replace(/Qnull/g,T('Конец раздела','End of section'));
            });
        }else{
            const empty=document.createElement('div');
            empty.className='condition-subtitle';
            empty.textContent=T('У вопроса пока нет ветвлений по ответам.','This question has no answer branches yet.');
            box.appendChild(empty);
        }
        body.insertBefore(box,body.firstChild);
        return box;
    }

    function applyPanel233(){
        const props=document.getElementById('properties');
        if(!props)return;
        const q=cur233();
        if(!q)return;
        const card=props.querySelector('.logic-card');
        if(!card)return;
        /* Идемпотентность: повторный вызов (rAF после загрузки, соседние слои)
           не должен второй раз собирать уже перенесённые узлы. */
        if(card.classList.contains('hd233-next-card')&&props.querySelector('.hd233-answer-logic'))return null;

        /* Сначала забираем из базовой карточки всё, что относится к ответам. */
        const rows=[...card.querySelectorAll('.logic-row')];
        const answerRows=rows.filter(row=>{
            const select=row.querySelector('select');
            return !!select&&String(select.getAttribute('onchange')||'').indexOf('setRuleTargetByIndex')>=0;
        });
        const moved=[...answerRows,...card.querySelectorAll('.condition-builder'),...card.querySelectorAll('.connection-list')];
        rows.forEach(row=>row.remove());

        card.classList.add('hd233-next-card');
        card.innerHTML=cardHtml233(q);
        const box=moveAnswerLogic233(props,moved);
        return {card,box};
    }

    function defaultTarget233(q){
        const list=Array.isArray(questions)?questions:[];
        const same=list.filter(x=>N(x.sectionId)===N(q.sectionId)&&N(x.id)!==N(q.id));
        if(same.length)return N(same[0].id);
        const others=list.filter(x=>N(x.id)!==N(q.id));
        return others.length?N(others[0].id):null;
    }
    function renderNext233(){
        try{ if(typeof render==='function')render(); }
        catch(error){ if(window.console&&console.warn)console.warn('v233: панель не перерисована',error); }
        try{
            if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw(true);
            else if(typeof window.hdRenderConnections==='function')window.hdRenderConnections();
        }catch (error) { console.warn('[hd] подавленное исключение', error); }
    }
    /* Один вопрос — один режим выхода: перед записью нового режима исходящие
       правила вопроса снимаются (с сохранением входящих ветвлений).
       Зацикливание проверяется до удаления, чтобы неудачная попытка не стирала
       уже настроенный переход. */
    function commit233(q,mode,to){
        const from=N(q.id);
        const all=Array.isArray(rules)?rules:[];
        const hadBranches=all.some(r=>N(r.from)===from&&(r.kind==='condition'||!r.isFromTop));
        const keep=all.filter(r=>N(r.from)!==from);
        let target=null;
        if(mode==='question'){
            target=to!=null?N(to):defaultTarget233(q);
            if(!target||target===from){
                if(typeof showToast==='function')showToast(T('Нужен второй вопрос: переходить некуда','A second question is required'));
                return;
            }
            if(typeof graphHasPath==='function'&&graphHasPath(target,from,keep)){
                if(typeof notifyCycle==='function')notifyCycle();
                else if(typeof showToast==='function')showToast(T('Связь не добавлена: она создаёт зацикливание','The link was not added: it creates a cycle'));
                return;
            }
        }
        rules=keep;
        if(q.conditionLogic)q.conditionLogic=null;
        const parts=[];
        const code=id=>typeof hdQuestionCode==='function'?hdQuestionCode(id):('Q'+id);
        if(mode==='end'){
            rules.push({id:nextRId++,from,to:null,answer:'',optionIndex:null,isFromTop:true,kind:'end'});
            parts.push(T(`${code(from)}: конец раздела / опроса`,`${code(from)}: the section / survey ends here`));
        }else if(mode==='question'){
            rules.push({id:nextRId++,from,to:target,answer:'',optionIndex:null,isFromTop:true,kind:'normal'});
            parts.push(T(`${code(from)} → ${code(target)}`,`${code(from)} → ${code(target)}`));
        }else{
            parts.push(T(`${code(from)}: вопросы идут по порядку`,`${code(from)}: questions follow their order`));
        }
        if(mode!=='answer'&&hadBranches)parts.push(T('ветвления по ответам сняты','answer branches were removed'));
        renderNext233();
        if(typeof showToast==='function')showToast(parts.join(' · '));
    }

    window.hdSetNextMode233=function(value){
        const q=cur233();
        if(!q)return;
        const mode=String(value||'next');
        if(mode==='answer'){
            /* «Переход по ответу» сам по себе ничего не создаёт — он раскрывает
               «Расширенные функции». Терминальное правило («конец раздела») —
               просто маркер конца ветки: снимаем его, иначе существующая
               проверка «у вопроса уже настроен общий выход» не даст создать
               ветвление по варианту. Навигация при этом не меняется. */
            try{sessionStorage.setItem('hd107-advanced-open','1')}catch (e) { console.warn('[hd] подавленное исключение', e); }
            const outgoing=out233(q);
            if(outgoing.length&&outgoing.every(r=>r.kind==='end')){
                rules=rules.filter(r=>!(N(r.from)===N(q.id)&&r.kind==='end'));
                renderNext233();
            }
            setAdvancedOpen233(true);
            const props=document.getElementById('properties');
            const box=props?props.querySelector('.hd233-answer-logic'):null;
            if(box&&box.scrollIntoView)requestAnimationFrame(()=>{try{box.scrollIntoView({block:'nearest'})}catch (e) { console.warn('[hd] подавленное исключение', e); }});
            if(typeof showToast==='function')showToast(T('Ветвления по ответам настраиваются в «Расширенные функции»','Answer branches are set up in Advanced functions'));
            return;
        }
        commit233(q,mode,undefined);
    };
    window.hdSetNextTarget233=function(value){
        const q=cur233();
        if(!q)return;
        const to=N(value);
        if(!to)return;
        commit233(q,'question',to);
    };
    window.hdOpenAnswerRoutes233=function(){setAdvancedOpen233(true);};

    const baseRender233=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        baseRender233?.();
        try{applyPanel233();}
        catch(error){ if(window.console&&console.warn)console.warn('v233: блок «Переход» не построен',error); }
    };
    renderPanel=window.renderPanel;

    requestAnimationFrame(()=>{try{applyPanel233()}catch (e) { console.warn('[hd] подавленное исключение', e); }});
})();


