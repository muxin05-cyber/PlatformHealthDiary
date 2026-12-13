/* HealthDiary module: Conditional visibility, branching rules, scoring/logic analysis and scoring panel.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v104 — branching, scoring, logic analysis ================= */
(function(){
    const N104=v=>Number(v)||0;

    function currentQ104(){
        return questions.find(q=>N104(q.id)===N104(selectedQuestionId))||null;
    }
    function ensureQScoring104(q){
        if(!q)return;
        if(q.scoreWeight==null)q.scoreWeight=1;
        if(!Array.isArray(q.optionVisibility))q.optionVisibility=[];
        const len=Array.isArray(q.options)?q.options.length:0;
        while(q.optionVisibility.length<len)q.optionVisibility.push(null);
        q.optionVisibility.length=len;
        if(q.required!==undefined)delete q.required;
    }
    function ensureScoring104(){
        if(!surveyMeta.scoring)surveyMeta.scoring={
            enabled:true,
            formulaMode:'sum',
            formula:'',
            normalization:{enabled:false,rawMin:0,rawMax:100,targetMin:0,targetMax:100},
            scales:[],
            cutoffs:[]
        };
        const s=surveyMeta.scoring;
        if(!s.normalization)s.normalization={enabled:false,rawMin:0,rawMax:100,targetMin:0,targetMax:100};
        if(!Array.isArray(s.scales))s.scales=[];
        if(!Array.isArray(s.cutoffs))s.cutoffs=[];
        if(!Array.isArray(s.variables))s.variables=[];
        if(!Array.isArray(s.testCases))s.testCases=[];
        questions.forEach(ensureQScoring104);
        s.scales.forEach((x,i)=>{
            if(x.id==null)x.id='scale_'+i+'_'+Date.now().toString(36);
            if(x.name==null)x.name='Субшкала '+(i+1);
            if(!Array.isArray(x.questionIds))x.questionIds=[];
            if(x.weight==null)x.weight=1;
        });
        return s;
    }
    ensureScoring104();

    /* ---------- 5.4: dynamic option visibility ---------- */
    window.setOptionVisibility104=function(qid,index,key,value){
        const q=questions.find(x=>N104(x.id)===N104(qid));if(!q)return;
        if(!Array.isArray(q.optionVisibility))q.optionVisibility=[];
        while(q.optionVisibility.length<q.options.length)q.optionVisibility.push(null);
        let rule=q.optionVisibility[index];
        if(!rule)rule={questionId:null,operator:'eq',value:''};
        rule[key]=key==='questionId'?(value?N104(value):null):String(value??'');
        if(key==='questionId' && !value){
            q.optionVisibility[index]=null;
        }else{
            q.optionVisibility[index]=rule;
        }
        render();
    };

    function compare104(actual,op,expected){
        const a=Array.isArray(actual)?actual:[actual];
        const e=String(expected??'').trim();
        if(op==='contains')return a.some(v=>String(v??'')===e);
        if(op==='neq')return !a.some(v=>String(v??'')===e);
        const av=Number(a[0]), ev=Number(e);
        if(op==='gt'||op==='gte'||op==='lt'||op==='lte'){
            if(!Number.isFinite(av)||!Number.isFinite(ev))return false;
            return op==='gt'?av>ev:op==='gte'?av>=ev:op==='lt'?av<ev:av<=ev;
        }
        return a.some(v=>String(v??'')===e);
    }
    function optionVisible104(q,index,answers){
        ensureQScoring104(q);
        if(q.optionHidden?.[index])return false;
        const rule=q.optionVisibility?.[index];
        if(!rule||!rule.questionId)return true;
        const actual=answers?.[rule.questionId];
        if(actual==null||actual==='')return false;
        return compare104(actual,rule.operator||'eq',rule.value);
    }
    window.optionVisible104=optionVisible104;

    function addVisibilityControls104(props,q){
        props.querySelectorAll('.v104-visibility-row').forEach(x=>x.remove());
        if(!q.options?.length || !['single','multiple'].includes(q.type))return;
        const rows=props.querySelectorAll('.v103-option-row');
        q.options.forEach((o,i)=>{
            const row=rows[i];if(!row)return;
            const existing=q.optionVisibility?.[i]||null;
            const block=document.createElement('div');
            block.className='v104-visibility-row';
            const qOptions=questions.filter(x=>N104(x.id)!==N104(q.id)).map(x=>{
                const sel=existing?.questionId!=null&&N104(existing.questionId)===N104(x.id)?' selected':'';
                return `<option value="${x.id}"${sel}>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(x.id):x.id} · ${escapeHtml(truncate(x.text||'Без текста',28))}</option>`;
            }).join('');
            const op=existing?.operator||'eq';
            block.innerHTML=`
              <label>Показывать если
                <select onchange="setOptionVisibility104(${q.id},${i},'questionId',this.value)">
                  <option value="">Всегда виден</option>${qOptions}
                </select>
              </label>
              <select ${existing?.questionId?'':'disabled'} onchange="setOptionVisibility104(${q.id},${i},'operator',this.value)">
                <option value="eq" ${op==='eq'?'selected':''}>равно</option>
                <option value="neq" ${op==='neq'?'selected':''}>не равно</option>
                <option value="contains" ${op==='contains'?'selected':''}>содержит</option>
                <option value="gt" ${op==='gt'?'selected':''}>больше</option>
                <option value="gte" ${op==='gte'?'selected':''}>не меньше</option>
                <option value="lt" ${op==='lt'?'selected':''}>меньше</option>
                <option value="lte" ${op==='lte'?'selected':''}>не больше</option>
              </select>
              <input ${existing?.questionId?'':'disabled'} value="${escapeAttr(existing?.value||'')}" placeholder="значение" oninput="setOptionVisibility104(${q.id},${i},'value',this.value)">`;
            row.appendChild(block);
        });
    }

    /* ---------- scoring ---------- */
    function calculateScoring104(answers){
        const applicableQuestionIds=(previewState?.finished)?[...(previewState.history||[]),previewState.currentId].filter((id,index,all)=>id!=null&&all.findIndex(x=>String(x)===String(id))===index):undefined;
        const engine=window.HealthDiaryScoringEngine;
        if(!engine)return {ok:false,error:'Модуль подсчёта не загружен',questions:{},total:null,normalized:null,subscales:[],cutoff:null};
        return engine.calculate({questions,answers:answers||{},scoring:ensureScoring104(),methodology:surveyMeta.methodology,applicableQuestionIds});
    }
    window.calculateScoring104=calculateScoring104;

    function ensureScoreButton104(){
        const actions=document.querySelector('.app-header .actions');
        if(!actions||actions.querySelector('.score-builder-action'))return;
        const b=document.createElement('button');
        b.type='button';b.className='header-action score-builder-action';
        b.textContent='Баллы';b.title='Настройки подсчёта баллов';
        b.onclick=()=>openScoring104();
        const preview=actions.querySelector('.header-action[onclick*="preview"]');
        if(preview)preview.after(b);else actions.prepend(b);
    }

    function scoreRows104(){
        ensureScoring104();
        return questions.map(q=>`
          <div class="v104-score-q">
            <span><b>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id}</b> ${escapeHtml(truncate(q.text||'Без текста',46))}</span>
            <label>Коэффициент<input type="number" step="0.1" value="${q.scoreWeight??1}" oninput="updateScoreWeight104(${q.id},this.value)"></label>
            ${(q.type==='scale'||q.type==='likert')?`<label class="v104-reverse-check"><input type="checkbox" ${q.reverseScore?'checked':''} onchange="toggleReverseQuestion104(${q.id},this.checked)"> Reverse</label>`:''}
          </div>`).join('');
    }
    function scaleRows104(s){
        return s.scales.map((sc,i)=>{
            const checks=questions.map(q=>`<label><input type="checkbox" ${sc.questionIds.includes(q.id)?'checked':''} onchange="toggleScaleQuestion104('${sc.id}',${q.id},this.checked)"><span>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id} ${escapeHtml(truncate(q.text||'Без текста',24))}</span></label>`).join('');
            return `<div class="v104-scale-card">
              <div class="v104-scale-head"><input class="v104-scale-name" value="${escapeAttr(sc.name)}" onchange="updateScaleMeta104('${sc.id}','name',this.value)"><button type="button" onclick="removeScale104('${sc.id}')">×</button></div>
              <label class="v104-scale-weight">Коэффициент субшкалы<input type="number" step="0.1" value="${sc.weight??1}" onchange="updateScaleMeta104('${sc.id}','weight',this.value)"></label>
              <div class="v104-scale-questions">${checks||'<span class="v104-empty">Вопросов нет</span>'}</div>
            </div>`;
        }).join('');
    }
    function cutoffRows104(s){
        return s.cutoffs.map((c,i)=>`<div class="v104-cutoff-row">
          <input type="number" value="${escapeAttr(c.min??'')}" placeholder="от" onchange="updateCutoff104(${i},'min',this.value)">
          <input type="number" value="${escapeAttr(c.max??'')}" placeholder="до" onchange="updateCutoff104(${i},'max',this.value)">
          <input value="${escapeAttr(c.label||'')}" placeholder="Название" onchange="updateCutoff104(${i},'label',this.value)">
          <input value="${escapeAttr(c.text||'')}" placeholder="Интерпретация" onchange="updateCutoff104(${i},'text',this.value)">
          <button type="button" onclick="removeCutoff104(${i})">×</button>
        </div>`).join('');
    }

    function answersToSpec104(answers){
        return Object.keys(answers||{}).map(id=>`${typeof hdQuestionCode==='function'?hdQuestionCode(id):('Q'+id)}=${answers[id]}`).join('; ');
    }
    function parseAnswersSpec104(text){
        const answers={};
        String(text||'').split(';').forEach(part=>{
            const m=part.trim().match(/^Q?(\d+)\s*=\s*(.+)$/i);
            if(!m)return;
            const raw=m[2].trim();
            const numeric=Number(raw.replace(',','.'));
            answers[m[1]]=(raw!==''&&Number.isFinite(numeric))?numeric:raw;
        });
        return answers;
    }
    function variableRows104(s){
        return (s.variables||[]).map((v,i)=>`<div class="v104-var-row">
            <input class="v104-var-name" value="${escapeAttr(v.name||'')}" placeholder="имя" onchange="updateVariable104(${i},'name',this.value)">
            <input class="v104-var-formula" value="${escapeAttr(v.formula||'')}" placeholder="Q1 + Q2" onchange="updateVariable104(${i},'formula',this.value)">
            <button type="button" title="Удалить переменную" onclick="removeVariable104(${i})">×</button>
          </div>`).join('');
    }
    function testCaseRows104(s){
        return (s.testCases||[]).map((c,i)=>`<div class="v104-case-row">
            <input value="${escapeAttr(c.name||'')}" placeholder="Название примера" onchange="updateTestCase104(${i},'name',this.value)">
            <input value="${escapeAttr(answersToSpec104(c.answers))}" placeholder="Q1=3; Q2=5" onchange="updateTestCase104(${i},'answers',this.value)">
            <input type="number" step="0.01" value="${c.expected??''}" placeholder="Ожидаемый итог" onchange="updateTestCase104(${i},'expected',this.value)">
            <button type="button" title="Удалить пример" onclick="removeTestCase104(${i})">×</button>
          </div>`).join('');
    }
    window.addVariable104=function(){
        ensureScoring104().variables.push({name:'',formula:''});renderScorePanel104();
    };
    window.removeVariable104=function(i){
        const s=ensureScoring104();s.variables.splice(i,1);renderScorePanel104();
    };
    window.updateVariable104=function(i,key,v){
        const s=ensureScoring104(),variable=s.variables[i];if(!variable)return;
        variable[key]=String(v??'').trim();
        if(key==='name')variable[key]=String(v??'').replace(/\s+/g,'_');
    };
    window.addTestCase104=function(){
        ensureScoring104().testCases.push({name:'',answers:{},expected:''});renderScorePanel104();
    };
    window.removeTestCase104=function(i){
        const s=ensureScoring104();s.testCases.splice(i,1);renderScorePanel104();
    };
    window.updateTestCase104=function(i,key,v){
        const s=ensureScoring104(),testCase=s.testCases[i];if(!testCase)return;
        if(key==='answers')testCase.answers=parseAnswersSpec104(v);
        else if(key==='expected')testCase.expected=(v===''?'':Number(v));
        else testCase[key]=String(v??'');
        if(key==='answers')renderScorePanel104();
    };
    window.runTestCases104=function(){
        const out=document.getElementById('v104-example-result');if(!out)return;
        const engine=window.HealthDiaryScoringEngine;
        if(!engine||typeof engine.runTestCases!=='function'){out.innerHTML='<div class="v104-empty">Модуль проверки не загружен. Обновите страницу.</div>';return;}
        const run=engine.runTestCases({questions,scoring:ensureScoring104()});
        if(!run.total){out.innerHTML='<div class="v104-empty">Добавьте хотя бы один контрольный пример.</div>';return;}
        out.innerHTML=`<div class="v104-example-summary ${run.ok?'is-ok':'has-errors'}"><b>${run.ok?'Все примеры совпали':'Есть расхождения'}</b><span>${run.passed} из ${run.total}</span></div>`+
          `<ul class="v104-example-list">${run.cases.map(item=>`<li class="${item.ok?'pass':'fail'}"><span>${item.ok?'✓':'×'}</span><div><b>${escapeHtml(item.name)}</b><small>${escapeHtml(item.detail)}</small></div></li>`).join('')}</ul>`;
    };

    window.updateScoreWeight104=function(qid,v){
        const q=questions.find(x=>N104(x.id)===N104(qid));if(!q)return;
        q.scoreWeight=Number(v);if(!Number.isFinite(q.scoreWeight))q.scoreWeight=1;
        const s=document.getElementById('scorePanel104');if(s)s.querySelector('[data-score-updated]')?.classList.add('show');
    };
    window.toggleReverseQuestion104=function(qid,v){
        const q=questions.find(x=>N104(x.id)===N104(qid));if(q)q.reverseScore=!!v;
    };
    window.addScale104=function(){
        const s=ensureScoring104();
        s.scales.push({id:'scale_'+Date.now().toString(36),name:'Новая субшкала',questionIds:[],weight:1});
        renderScorePanel104();
    };
    window.removeScale104=function(id){
        const s=ensureScoring104();s.scales=s.scales.filter(x=>String(x.id)!==String(id));renderScorePanel104();
    };
    window.updateScaleMeta104=function(id,key,v){
        const s=ensureScoring104(),sc=s.scales.find(x=>String(x.id)===String(id));if(!sc)return;
        sc[key]=key==='weight'?Number(v)||1:v;
    };
    window.toggleScaleQuestion104=function(id,qid,on){
        const s=ensureScoring104(),sc=s.scales.find(x=>String(x.id)===String(id));if(!sc)return;
        const set=new Set(sc.questionIds.map(N104));on?set.add(N104(qid)):set.delete(N104(qid));sc.questionIds=[...set];
    };
    window.addCutoff104=function(){
        ensureScoring104().cutoffs.push({min:'',max:'',label:'',text:''});renderScorePanel104();
    };
    window.removeCutoff104=function(i){
        const s=ensureScoring104();s.cutoffs.splice(i,1);renderScorePanel104();
    };
    window.updateCutoff104=function(i,key,v){
        const c=ensureScoring104().cutoffs[i];if(!c)return;
        c[key]=(key==='min'||key==='max')?(v===''?'':Number(v)):v;
    };
    window.updateNormalization104=function(key,v){
        const s=ensureScoring104();const n=s.normalization;
        n[key]=(key==='enabled')?!!v:(v===''?'':Number(v));
        renderScorePanel104();
    };
    window.updateFormula104=function(key,v){
        const s=ensureScoring104();s[key]=v;
    };

    function openScoring104(){
        ensureScoreButton104();
        ensureScoring104();
        let m=document.getElementById('scorePanel104');
        if(!m){
            m=document.createElement('div');
            m.id='scorePanel104';m.className='modal-backdrop';
            m.innerHTML=`<div class="v104-score-modal">
              <button class="modal-close" type="button" onclick="closeScoring104()">×</button>
              <div class="v104-score-head"><span class="eyebrow">НАСТРОЙКА РЕЗУЛЬТАТА</span><h2>Подсчёт баллов</h2><p>Настройте формулу, коэффициенты, субшкалы, нормировку и интерпретацию.</p></div>
              <div id="scorePanel104Body"></div>
              <div class="v104-score-actions"><button type="button" onclick="closeScoring104()">Готово</button></div>
            </div>`;
            document.body.appendChild(m);
        }
        renderScorePanel104();
        m.classList.add('open');m.setAttribute('aria-hidden','false');
    }
    window.openScoring104=openScoring104;
    window.closeScoring104=function(){
        const m=document.getElementById('scorePanel104');m?.classList.remove('open');m?.setAttribute('aria-hidden','true');
    };

    function renderScorePanel104(){
        const body=document.getElementById('scorePanel104Body');if(!body)return;
        const s=ensureScoring104(),n=s.normalization||{};
        body.innerHTML=`
          <section class="v104-score-section">
            <div class="v104-section-title">Формула итогового балла</div>
            <div class="v104-formula-row">
              <select onchange="updateFormula104('formulaMode',this.value)">
                <option value="sum" ${s.formulaMode==='sum'?'selected':''}>Простое суммирование</option>
                <option value="weighted" ${s.formulaMode==='weighted'?'selected':''}>Взвешенное суммирование</option>
                <option value="mean" ${s.formulaMode==='mean'?'selected':''}>Среднее значение</option>
                <option value="custom" ${s.formulaMode==='custom'?'selected':''}>Своя формула</option>
              </select>
              <input value="${escapeAttr(s.formula||'')}" ${s.formulaMode==='custom'?'':'disabled'} placeholder="Например: Q1 + Q2*0.5 + Q3" oninput="updateFormula104('formula',this.value)">
            </div>
            <small class="v104-help">Кастомная формула использует идентификаторы вопросов Q1, Q2, Q3…, имена переменных и операции + − × ÷. Доступны функции min, max, abs, round, clamp.</small>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title-row"><div><div class="v104-section-title">Промежуточные вычисления</div><small class="v104-help">Переменные считаются по порядку и доступны в «Своей формуле»: например, площадь × (эритема + инфильтрация + шелушение).</small></div><button type="button" onclick="addVariable104()">＋ Добавить переменную</button></div>
            <div class="v104-var-list">${variableRows104(s)||'<div class="v104-empty">Переменных пока нет</div>'}</div>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title">Вопросы и коэффициенты</div>
            <div class="v104-score-questions">${scoreRows104()}</div>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title-row"><div><div class="v104-section-title">Субшкалы</div><small class="v104-help">Отдельные суммы по группам вопросов.</small></div><button type="button" onclick="addScale104()">＋ Добавить субшкалу</button></div>
            <div class="v104-scale-list">${scaleRows104(s)||'<div class="v104-empty">Субшкал пока нет</div>'}</div>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title">Нормировка результата</div>
            <label class="v104-check-line"><input type="checkbox" ${n.enabled?'checked':''} onchange="updateNormalization104('enabled',this.checked)"><span>Перевести итог в заданную шкалу</span></label>
            <div class="v104-grid4">
              <label>Исходный мин.<input type="number" value="${n.rawMin}" onchange="updateNormalization104('rawMin',this.value)"></label>
              <label>Исходный макс.<input type="number" value="${n.rawMax}" onchange="updateNormalization104('rawMax',this.value)"></label>
              <label>Новый мин.<input type="number" value="${n.targetMin}" onchange="updateNormalization104('targetMin',this.value)"></label>
              <label>Новый макс.<input type="number" value="${n.targetMax}" onchange="updateNormalization104('targetMax',this.value)"></label>
            </div>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title-row"><div><div class="v104-section-title">Пороговые значения и интерпретации</div><small class="v104-help">Для каждого диапазона можно задать уровень и текст результата.</small></div><button type="button" onclick="addCutoff104()">＋ Добавить порог</button></div>
            <div class="v104-cutoff-list">${cutoffRows104(s)||'<div class="v104-empty">Порогов пока нет</div>'}</div>
          </section>
          <section class="v104-score-section">
            <div class="v104-section-title-row"><div><div class="v104-section-title">Контрольные примеры</div><small class="v104-help">Ответы в формате Q1=3; Q2=5. Итог сверяется с эталоном; расхождение блокирует публикацию.</small></div><button type="button" onclick="addTestCase104()">＋ Добавить пример</button></div>
            <div class="v104-case-list">${testCaseRows104(s)||'<div class="v104-empty">Контрольных примеров пока нет</div>'}</div>
            <div class="v104-example-actions"><button type="button" onclick="runTestCases104()">Проверить примеры</button></div>
            <div id="v104-example-result" aria-live="polite"></div>
          </section>
          <section class="v104-score-section v104-logic-check">
            <div class="v104-section-title-row"><div><div class="v104-section-title">Проверка логики переходов</div><small class="v104-help">Поиск циклов, недостижимых вопросов и тупиков.</small></div><button type="button" onclick="analyzeLogic104()">Проверить</button></div>
            <div id="v104-logic-result"></div>
          </section>`;
    }

    /* ---------- 5.6: logic analyzer ---------- */
    window.analyzeLogic104=function(){
        const rs=(rules||[]).filter(r=>!r.generatedSectionSequence);
        const adj=new Map(), incoming=new Map();
        const add=(a,b)=>{a=N104(a);b=N104(b);if(!a||!b)return;(adj.get(a)||adj.set(a,[]).get(a)).push(b);(incoming.get(b)||incoming.set(b,[]).get(b)).push(a)};
        rs.forEach(r=>add(r.from,r.to));
        sections.forEach(s=>{
            const qs=questions.filter(q=>N104(q.sectionId)===N104(s.id));
            for(let i=0;i<qs.length-1;i++){
                const has=rs.some(r=>N104(r.from)===N104(qs[i].id)&&r.kind!=='condition');
                if(!has)add(qs[i].id,qs[i+1].id);
            }
        });
        const start=questions[0]?.id;
        const reachable=new Set();
        if(start){
            const q=[N104(start)];
            while(q.length){const a=q.shift();if(reachable.has(a))continue;reachable.add(a);(adj.get(a)||[]).forEach(b=>{if(!reachable.has(b))q.push(b)})}
        }
        const unreachable=questions.filter(q=>!reachable.has(N104(q.id)));
        const color=new Map(),cycles=[];
        function dfs(a,stack){
            color.set(a,1);
            for(const b of adj.get(a)||[]){
                if(color.get(b)===1)cycles.push([...stack,b]);
                else if(!color.get(b))dfs(b,[...stack,b]);
            }
            color.set(a,2);
        }
        questions.forEach(q=>{if(!color.get(N104(q.id)))dfs(N104(q.id),[N104(q.id)])});
        const dead=questions.filter(q=>{
            const outs=adj.get(N104(q.id))||[];
            const qIndex=questions.findIndex(item=>N104(item.id)===N104(q.id));
            const isLast=!questions.some((item,index)=>index>qIndex&&N104(item.sectionId)===N104(q.sectionId));
            return reachable.has(N104(q.id))&&!outs.length&&!isLast;
        });
        const target=document.getElementById('v104-logic-result');if(!target)return;
        target.innerHTML=`<div class="v104-logic-summary ${cycles.length||unreachable.length||dead.length?'warning':'ok'}">
          ${cycles.length?`<div>⚠ Зацикливание: обнаружено ${cycles.length}</div>`:''}
          ${unreachable.length?`<div>⚠ Недостижимые вопросы: ${unreachable.map(q=>typeof hdQuestionCode==='function'?hdQuestionCode(q.id):('Q'+q.id)).join(', ')}</div>`:''}
          ${dead.length?`<div>⚠ Тупики: ${dead.map(q=>typeof hdQuestionCode==='function'?hdQuestionCode(q.id):('Q'+q.id)).join(', ')}</div>`:''}
          ${!cycles.length&&!unreachable.length&&!dead.length?'<div>✓ Явных проблем в структуре переходов не найдено.</div>':''}
        </div>`;
    };

    /* ---------- preview option visibility + score result ---------- */
    function applyPreviewVisibility104(q){
        if(!['single','multiple'].includes(q.type))return;
        const answer=previewState.answers[q.id];
        const labels=[...document.querySelectorAll(`input[name="preview-${q.id}"]`)].map(x=>x.closest('.live-option'));
        labels.forEach((label,i)=>{
            if(!label)return;
            const visible=optionVisible104(q,i,previewState.answers);
            label.style.display=visible?'':'none';
        });
        if(q.type==='multiple'&&Array.isArray(answer)){
            const filtered=answer.filter(v=>{
                const i=q.options?.findIndex(o=>String(o)===String(v));
                return i>=0&&optionVisible104(q,i,previewState.answers);
            });
            if(filtered.length!==answer.length){
                previewState.answers[q.id]=filtered;
            }
        }else if(q.type==='single'&&answer!=null){
            const i=q.options?.findIndex(o=>String(o)===String(answer));
            if(i>=0&&!optionVisible104(q,i,previewState.answers))delete previewState.answers[q.id];
        }
    }

    function renderScoreFinish104(){
        const content=document.getElementById('previewContent');if(!content)return;
        // Для дневника сумма всех измерений не является результатом: показываем
        // сводку наблюдений, а не балл по шкале.
        const diaryMode=(typeof surveyMeta!=='undefined')&&surveyMeta?.instrument?.type==='diary';
        if(diaryMode){
            content.innerHTML=`<div class="preview-finish hd-inst-diary-finish">
              <div class="preview-finish-icon">✓</div>
              <span class="eyebrow">ДНЕВНИК ЗАПОЛНЕН</span>
              <h2>Наблюдения записаны</h2>
              <p>Для дневника итоговый балл не рассчитывается: важны дата, время, значение и история измерений.</p>
              <button class="btn-primary compact" onclick="restartPreview()">Пройти ещё раз</button>
            </div>`;
            return;
        }
        const result=calculateScoring104(previewState.answers);
        const sub=(result.subscales||[]).map(scale=>`<div class="v104-result-subscale"><span>${escapeHtml(scale.name)}</span><b>${Number.isFinite(Number(scale.score))?Number(scale.score).toFixed(2):'—'}</b></div>`).join('');
        const vars=Object.keys(result.variables||{}).map(name=>`<div class="v104-result-subscale"><span>${escapeHtml(name)}</span><b>${Number.isFinite(Number(result.variables[name]))?Number(result.variables[name]).toFixed(4):'—'}</b></div>`).join('');
        const ready=result.ok!==false&&result.resultReady!==false&&result.normalized!==null&&result.normalized!==undefined;
        const clinicalPending=(typeof surveyMeta!=='undefined')&&surveyMeta?.instrument?.type==='clinical'&&surveyMeta?.instrument?.clinical?.requireConfirmation!==false;
        const scoreLabel=result.error?'Ошибка расчёта':result.noAnswers?'Нет рассчитанных ответов':result.interpretationSuppressed?'Недостаточно ответов':clinicalPending?'Расчётный итог · не подтверждён':'Итоговый балл';
        const scoreValue=ready?Number(result.normalized).toFixed(2):'—';
        content.innerHTML=`<div class="preview-finish v104-score-finish">
          <div class="preview-finish-icon">${ready?'✓':'!'}</div>
          <span class="eyebrow">РЕЗУЛЬТАТ ПРЕДПРОСМОТРА</span>
          <h2>Опрос завершён</h2>
          <div class="v104-result-main"><span>${scoreLabel}</span><strong>${scoreValue}</strong></div>
          ${result.error?`<div class="v104-result-cutoff"><b>Не удалось рассчитать результат</b><span>${escapeHtml(result.error)}</span></div>`:''}
          ${result.interpretationSuppressed?'<div class="v104-result-cutoff"><b>Не все применимые вопросы заполнены</b><span>По настройкам методики итог и интерпретация не показываются.</span></div>':''}
          ${ready&&result.cutoff?`<div class="v104-result-cutoff"><b>${escapeHtml(result.cutoff.label||'Результат')}</b><span>${escapeHtml(result.cutoff.text||'')}</span></div>`:''}
          ${sub?`<div class="v104-result-subscales">${sub}</div>`:''}
          ${vars?`<div class="v104-result-subscales v104-result-variables"><span class="v104-result-vars-title">Промежуточные вычисления</span>${vars}</div>`:''}
          <p>Результат рассчитан только для тестового предпросмотра и не сохраняется как результат пациента.</p>
          <button class="btn-primary compact" onclick="restartPreview()">Пройти ещё раз</button>
        </div>`;
    }

    /* ---------- final renderPanel layer ---------- */
    const oldRenderPanel104=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        oldRenderPanel104?.();
        const props=document.getElementById('properties'),q=currentQ104();
        if(!props||!q)return;
        ensureQScoring104(q);

        /* Requirement removed: mandatory question is no longer exposed or enforced. */
        props.querySelectorAll('.v103-required-row').forEach(x=>x.remove());
        const settings=props.querySelector('.v103-question-settings');
        if(settings && !settings.querySelector('.v104-required-removed'))settings.classList.add('v104-required-removed');

        const scoreBox=document.createElement('div');
        scoreBox.className='v104-question-score';
        scoreBox.innerHTML=`<label>Коэффициент вопроса <input type="number" step="0.1" value="${q.scoreWeight??1}" oninput="updateScoreWeight104(${q.id},this.value)"></label><small>Учитывается в режиме «Взвешенное суммирование».</small>`;
        const logicCard=props.querySelector('.logic-card');
        if(logicCard)logicCard.before(scoreBox);

        addVisibilityControls104(props,q);

        /* Remove mandatory markers from cards/panel state. */
        delete q.required;
    };
    renderPanel=window.renderPanel;

    /* Remove mandatory state from all loaded/new questions. */
    questions.forEach(q=>{if(q.required!==undefined)delete q.required;ensureQScoring104(q)});

    /* New type support: remove the mandatory behavior from special preview. */
    const oldRenderLivePreview104=window.renderLivePreview||renderLivePreview;
    window.renderLivePreview=function(){
        if(previewState.finished && ensureScoring104().enabled!==false){
            return renderScoreFinish104();
        }
        oldRenderLivePreview104?.();
        const q=questions.find(x=>N104(x.id)===N104(previewState.currentId));
        if(q)applyPreviewVisibility104(q);
    };
    renderLivePreview=window.renderLivePreview;

    const oldPreviewNext104=window.previewNext||previewNext;
    window.previewNext=function(){
        const q=questions.find(x=>N104(x.id)===N104(previewState.currentId));
        if(!q)return;
        /* No required-question gate in v104. Existing answer presence is kept as
           the normal preview interaction requirement for answer controls. */
        return oldPreviewNext104?.();
    };
    previewNext=window.previewNext;

    /* Keep the first and every newly added question initialized. */
    const oldAddQuestion104=window.addQuestion||addQuestion;
    window.addQuestion=function(sectionId){
        const q=oldAddQuestion104?.(sectionId);
        if(q){
            delete q.required;
            ensureQScoring104(q);
        }
        return q;
    };
    addQuestion=window.addQuestion;

    /* Add scoring button once the builder header exists. */
    const boot104=()=>{
        ensureScoring104();
        try{renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    };
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',boot104);
    else requestAnimationFrame(boot104);

})();


/* ================= v105 — scoring / options panel redesign ================= */
(function(){
    function removeHeaderScoreButton105(){
        document.querySelectorAll('.score-builder-action').forEach(b=>b.remove());
    }

    window.toggleScorePanel105=function(){
        const body=document.getElementById('v105-score-panel-body');
        const row=document.querySelector('.v105-score-panel-row');
        if(!body||!row)return;
        const open=body.classList.toggle('open');
        row.classList.toggle('open',open);
        const chevron=row.querySelector('.v105-chevron');
        if(chevron)chevron.textContent=open?'⌃':'⌄';
    };

    function ensureScorePanel105(props){
        if(!props)return;
        let row=props.querySelector('.v105-score-panel-row');
        if(!row){
            row=document.createElement('div');
            row.className='v105-score-panel-row';
            row.innerHTML=`
              <button type="button" class="v105-score-panel-toggle" onclick="toggleScorePanel105()">
                <span class="v105-score-panel-copy">
                  <b>Подсчёт баллов</b>
                  <small>Формула, коэффициенты, субшкалы и интерпретация</small>
                </span>
                <span class="v105-chevron">⌄</span>
              </button>
              <div id="v105-score-panel-body" class="v105-score-panel-body">
                <p class="v105-score-panel-note">Подсчёт настраивается для всего опроса.</p>
                <button type="button" class="v105-score-open" onclick="openScoring104()">Открыть настройки баллов</button>
              </div>`;
            const anchor=props.querySelector('.v104-question-score');
            if(anchor)anchor.after(row);
            else props.appendChild(row);
        }
        return row;
    }

    function collapseOptionSettings105(props){
        const box=props?.querySelector('.v103-option-settings');
        if(!box||box.dataset.v105Ready==='1')return;
        box.dataset.v105Ready='1';
        const title=box.querySelector('.v103-option-title');
        if(!title)return;
        title.textContent='Настройки вариантов';
        const head=document.createElement('button');
        head.type='button';
        head.className='v105-option-toggle';
        head.innerHTML=`<span><b>Настройки вариантов</b><small>Вес, Reverse, скрытие и порядок</small></span><i>⌄</i>`;
        const body=document.createElement('div');
        body.className='v105-option-body';
        [...box.children].forEach(child=>{
            if(child!==title)body.appendChild(child);
        });
        title.replaceWith(head);
        box.appendChild(body);
        const qkey='hd105-options-open:'+selectedQuestionId;
        let open=sessionStorage.getItem(qkey)==='1';
        body.classList.toggle('open',open);
        head.classList.toggle('open',open);
        head.onclick=()=>{
            open=!open;
            body.classList.toggle('open',open);
            head.classList.toggle('open',open);
            sessionStorage.setItem(qkey,open?'1':'0');
        };
    }

    function restyleScoreModal105(){
        const modal=document.querySelector('.v104-score-modal');
        if(!modal)return;
        modal.classList.add('v105-score-modal');
        modal.querySelectorAll('.v104-score-section').forEach(sec=>sec.classList.add('v105-score-section'));
    }

    const baseRenderPanel105=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        removeHeaderScoreButton105();
        baseRenderPanel105?.();
        removeHeaderScoreButton105();
        const props=document.getElementById('properties');
        if(!props)return;
        collapseOptionSettings105(props);
        ensureScorePanel105(props);
    };
    renderPanel=window.renderPanel;

    const oldOpenScore105=window.openScoring104;
    window.openScoring104=function(){
        oldOpenScore105?.();
        requestAnimationFrame(restyleScoreModal105);
    };

    requestAnimationFrame(()=>{
        removeHeaderScoreButton105();
        try{renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    });
})();

