/* HealthDiary module: Question-level settings, option presentation and advanced field state.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v103 — question & answer settings ================= */
(function(){
    const N103=v=>Number(v)||0;

    function q103(){
        return questions.find(q=>N103(q.id)===N103(selectedQuestionId))||null;
    }

    function ensureOptionMeta103(q){
        if(!q)return;
        const len=Array.isArray(q.options)?q.options.length:0;
        if(!Array.isArray(q.optionWeights))q.optionWeights=[];
        if(!Array.isArray(q.optionReverse))q.optionReverse=[];
        if(!Array.isArray(q.optionHidden))q.optionHidden=[];
        while(q.optionWeights.length<len)q.optionWeights.push(0);
        while(q.optionReverse.length<len)q.optionReverse.push(false);
        while(q.optionHidden.length<len)q.optionHidden.push(false);
        q.optionWeights.length=len;
        q.optionReverse.length=len;
        q.optionHidden.length=len;
    }

    function initQuestionFields103(q){
        if(!q)return;
        if(q.required==null)q.required=false;
        if(q.instruction==null)q.instruction='';
        if(q.numberMin==null)q.numberMin='';
        if(q.numberMax==null)q.numberMax='';
        if(q.numberStep==null)q.numberStep=1;
        if(q.numberUnit==null)q.numberUnit='';
        if(q.likertMin==null)q.likertMin=1;
        if(q.likertMax==null)q.likertMax=5;
        if(q.likertLowLabel==null)q.likertLowLabel='Совсем не согласен';
        if(q.likertHighLabel==null)q.likertHighLabel='Полностью согласен';
        ensureOptionMeta103(q);
    }

    /* ---------- v280 — баллы шкалы Лайкерта как варианты ответа ----------
       Модель вопроса Лайкерта состоит из двух частей:
         • likertMin/likertMax — числовой диапазон. По нему считает
           js/scoring-engine.js (answer разбирается как число, проверяется
           диапазон) и backend (SurveyQuestionScore: likert → числовой ответ,
           максимум likertMax);
         • options — баллы шкалы по порядку. Позиция i — балл likertMin+i.
       options остаются МАССИВОМ СТРОК и ЧИСЛОВЫМИ строками: мобильное
       приложение на непустой options показывает кнопки-значения
       (SurveyQuestionDto.answerInput → SingleChoice), а сервер по-прежнему
       читает ответ «3» как число. Текстовая подпись в options сломала бы
       подсчёт Лайкерта, поэтому подписи краёв шкалы живут отдельно —
       likertLowLabel/likertHighLabel («Совсем не согласен» … «Полностью
       согласен»), как они и были задуманы в v103.
       Смена количества баллов (5 ↔ 7) не теряет уже введённые подписи:
       первые позиции остаются как есть, недостающие получают номер балла. */
    function likertRange103(q){
        const min=Math.round(N103(q.likertMin))||1;
        const max=Math.round(N103(q.likertMax))||Math.max(2,min+4);
        return {min,max:Math.max(min+1,max)};
    }
    /* Приводит options к диапазону likertMin…likertMax. Возвращает true, если
       модель изменилась. Вызывается только из явных действий пользователя
       (смена типа, смена количества баллов, правка «От»/«До»), поэтому
       открытие вопроса или сохранение черновика модель не переписывает.
       reset=true — вопрос только что стал Лайкертом: подписи прежнего типа
       (например, «Да/Нет» у одиночного выбора) к шкале отношения не имеют,
       поэтому список баллов строится заново. */
    function syncLikertOptions103(q,reset){
        if(!q||q.type!=='likert')return false;
        const {min,max}=likertRange103(q);
        const count=max-min+1;
        /* Вырожденная или слишком длинная шкала остаётся числовым вводом:
           options не заполняем, подсчёт и мобильный клиент не меняются. */
        if(count<2||count>10)return false;
        const previous=reset||!Array.isArray(q.options)?[]:q.options;
        const next=[];
        for(let i=0;i<count;i+=1){
            const kept=previous[i];
            next.push(kept!=null&&String(kept).trim()!==''?String(kept):String(min+i));
        }
        const same=!reset&&Array.isArray(q.options)&&q.options.length===next.length&&next.every((v,i)=>String(q.options[i])===v);
        if(same)return false;
        q.options=next;
        ensureOptionMeta103(q);
        return true;
    }

    questions.forEach(initQuestionFields103);

    const oldTypeLabel103=window.typeLabel||typeLabel;
    window.typeLabel=function(t){
        if(t==='number')return 'Число';
        if(t==='likert')return 'Лайкерт';
        return oldTypeLabel103(t);
    };
    typeLabel=window.typeLabel;

    const oldSetType103=window.setType||setType;
    window.setType=function(type){
        const q=q103();if(!q)return;
        initQuestionFields103(q);
        /* v280: смена типа меняет число строк-вариантов на карточке, то есть её
           высоту, — снимаем строки раздела до правки и сжимаем раздел после
           (см. hdCompactSectionRows в builder-form-polish.js). */
        const snapshot=typeof window.hdSnapshotSectionRows==='function'?window.hdSnapshotSectionRows(q.sectionId):null;
        const wasLikert=q.type==='likert';
        q.type=type;
        if(type==='single'||type==='multiple'){
            if(!Array.isArray(q.options)||q.options.length<2)q.options=['',''];
            ensureOptionMeta103(q);
        }
        if(type==='likert'){
            q.likertMin=N103(q.likertMin)||1;
            q.likertMax=Math.max(q.likertMin+1,N103(q.likertMax)||5);
            /* v280: баллы шкалы сразу попадают в определение как варианты
               ответа — мобильное приложение покажет их кнопками. Подписи
               прежнего типа сбрасываются: «Да/Нет» одиночного выбора —
               не баллы шкалы. */
            syncLikertOptions103(q,!wasLikert);
        }
        if(type==='number' && !q.numberStep)q.numberStep=1;
        render();
        if(typeof window.hdCompactSectionRows==='function'){
            try{window.hdCompactSectionRows(q.sectionId,snapshot);}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
    };
    setType=window.setType;

    window.updateQuestionRequired103=function(v){
        const q=q103();if(!q)return;
        q.required=!!v;
        render();
    };
    window.updateQuestionInstruction103=function(v){
        const q=q103();if(!q)return;
        q.instruction=v;
    };
    window.updateNumberField103=function(key,v){
        const q=q103();if(!q)return;
        /* v283: без render() — иначе каждый символ пересоздаёт input и
           выбрасывает фокус (та же причина, что у шкалы Лайкерта). */
        q[key]=key==='numberStep'?(Number(v)||1):(v===''?'':Number(v));
    };
    window.updateLikertField103=function(key,v){
        const q=q103();if(!q)return;
        if(key==='likertMin'||key==='likertMax'){
            /* v283: пустое поле — это промежуточное состояние ввода (человек
               стёр значение, чтобы напечатать новое). Модель не трогаем и
               панель НЕ перерисовываем: полный render() на каждый символ
               пересоздавал input и выбрасывал фокус, из-за чего «До»/«От»
               невозможно было изменить. */
            if(String(v).trim()==='')return;
            const n=Number(v);
            if(!Number.isFinite(n))return;
            q[key]=n;
            syncLikertOptions103(q);
            updateLikertUi103(q,key);
            return;
        }
        q[key]=v;
    };
    /* Точечное обновление блока шкалы: баллы, подсказка, активная кнопка 5/7
       и соседнее поле «От»/«До», если диапазон был поправлен. Текущий input
       не перезаписываем, чтобы не сбить каретку. */
    function updateLikertUi103(q,sourceKey){
        const box=document.querySelector('.v103-likert-settings');
        if(!box||!q||q.type!=='likert')return;
        const {min,max}=likertRange103(q);
        const count=max-min+1;
        const chips=box.querySelector('.v103-likert-chips');
        if(chips){
            const positions=[];
            for(let v=min;v<=max&&positions.length<11;v+=1)positions.push(v);
            chips.innerHTML=positions.map(v=>'<span>'+v+'</span>').join('');
        }
        const hint=box.querySelector('.v103-likert-hint');
        if(hint)hint.textContent='Баллы '+min+'–'+max+' уходят в определение как варианты ответа: на телефоне это кнопки со значениями, подсчёт берёт балл из ответа.';
        box.querySelectorAll('[data-hd-likert-count]').forEach(btn=>{
            const active=Number(btn.getAttribute('data-hd-likert-count'))===count;
            btn.classList.toggle('active',active);
            btn.setAttribute('aria-pressed',active?'true':'false');
        });
        const inputs=box.querySelectorAll('.v103-inline-fields input[type="number"]');
        if(inputs.length===2){
            const minInput=inputs[0],maxInput=inputs[1];
            if(sourceKey!=='likertMin'&&document.activeElement!==minInput&&minInput.value!==String(min))minInput.value=String(min);
            if(sourceKey!=='likertMax'&&document.activeElement!==maxInput&&maxInput.value!==String(max))maxInput.value=String(max);
        }
    }
    /* Нормализация по завершении ввода: пустое/битое значение возвращается к
       допустимому диапазону, и только тогда обновляется холст. */
    window.normalizeLikertField103=function(){
        const q=q103();if(!q||q.type!=='likert')return;
        const {min,max}=likertRange103(q);
        q.likertMin=min;
        q.likertMax=max;
        syncLikertOptions103(q);
        updateLikertUi103(q,null);
    };
    /* v280 — переключатель «5 баллов / 7 баллов» (и любое количество 2…10 из
       полей «От»/«До»). Смена количества обновляет и диапазон, и options:
       введённые подписи первых позиций сохраняются, новые позиции получают
       номер балла, а карточка на холсте сжимается/растягивается под новую
       высоту раздела (см. hdCompactSectionRows в builder-form-polish.js). */
    window.setLikertCount103=function(size){
        const q=q103();if(!q)return;
        initQuestionFields103(q);
        const n=Math.max(2,Math.min(10,Math.round(N103(size))||5));
        if(typeof captureBuilderHistory==='function'){try{captureBuilderHistory();}catch (e) { console.warn('[hd] подавленное исключение', e); }}
        const snapshot=typeof window.hdSnapshotSectionRows==='function'?window.hdSnapshotSectionRows(q.sectionId):null;
        q.likertMin=1;
        q.likertMax=n;
        syncLikertOptions103(q);
        render();
        if(typeof window.hdCompactSectionRows==='function'){
            try{window.hdCompactSectionRows(q.sectionId,snapshot);}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
    };
    window.updateOptionWeight103=function(i,v){
        const q=q103();if(!q)return;
        ensureOptionMeta103(q);
        /* v283: не перерисовываем панель на каждый символ — фокус остаётся
           в поле веса, значение доезжает до модели сразу. */
        q.optionWeights[i]=Number(v)||0;
    };
    window.toggleOptionReverse103=function(i,v){
        const q=q103();if(!q)return;
        ensureOptionMeta103(q);
        q.optionReverse[i]=!!v;
    };
    window.toggleOptionHidden103=function(i,v){
        const q=q103();if(!q)return;
        ensureOptionMeta103(q);
        q.optionHidden[i]=!!v;
        render();
    };

    const oldAddOption103=window.addOption||addOption;
    window.addOption=function(){
        const q=q103();if(!q)return;
        initQuestionFields103(q);
        oldAddOption103();
        ensureOptionMeta103(q);
        render();
    };
    addOption=window.addOption;

    const oldRemoveOption103=window.removeOption||removeOption;
    window.removeOption=function(i){
        const q=q103();if(!q)return;
        initQuestionFields103(q);
        if(q.options.length<=2)return;
        ensureOptionMeta103(q);
        q.optionWeights.splice(i,1);
        q.optionReverse.splice(i,1);
        q.optionHidden.splice(i,1);
        oldRemoveOption103(i);
        ensureOptionMeta103(q);
        render();
    };
    removeOption=window.removeOption;

    function reorderRulesForSwap103(q,i,j){
        rules.forEach(r=>{
            if(N103(r.from)!==N103(q.id))return;
            if(r.optionIndex===i){
                r.optionIndex=j;
                r.answer=q.options[j]??r.answer;
            }else if(r.optionIndex===j){
                r.optionIndex=i;
                r.answer=q.options[i]??r.answer;
            }
        });
        const cl=q.conditionLogic;
        if(cl && cl.optionIndex!=null){
            if(N103(cl.optionIndex)===i)cl.optionIndex=j;
            else if(N103(cl.optionIndex)===j)cl.optionIndex=i;
        }
    }

    window.moveOption103=function(i,dir){
        const q=q103();if(!q||!Array.isArray(q.options))return;
        const j=i+dir;
        if(j<0||j>=q.options.length)return;
        initQuestionFields103(q);
        [q.options[i],q.options[j]]=[q.options[j],q.options[i]];
        [q.optionWeights[i],q.optionWeights[j]]=[q.optionWeights[j],q.optionWeights[i]];
        [q.optionReverse[i],q.optionReverse[j]]=[q.optionReverse[j],q.optionReverse[i]];
        [q.optionHidden[i],q.optionHidden[j]]=[q.optionHidden[j],q.optionHidden[i]];
        /* Правила видимости привязаны к позиции строки: переставляем их вместе с вариантом. */
        if(Array.isArray(q.optionVisibility)){
            while(q.optionVisibility.length<q.options.length)q.optionVisibility.push(null);
            [q.optionVisibility[i],q.optionVisibility[j]]=[q.optionVisibility[j],q.optionVisibility[i]];
        }
        reorderRulesForSwap103(q,i,j);
        render();
    };

    /* Add the two missing question types to the selector without rewriting
       the stable base panel renderer. */
    function extendTypeSelector103(){
        const selector=document.querySelector('#properties .type-selector');
        const q=q103();
        if(!selector||!q)return;
        ['number','likert'].forEach(t=>{
            if(selector.querySelector('[data-v103-type="'+t+'"]'))return;
            const b=document.createElement('button');
            b.type='button';
            b.dataset.v103Type=t;
            b.className=q.type===t?'active':'';
            b.textContent=window.typeLabel(t);
            b.onclick=()=>window.setType(t);
            selector.appendChild(b);
        });
    }

    const oldRenderPanel103=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        oldRenderPanel103?.();
        const props=document.getElementById('properties'),q=q103();
        if(!props||!q)return;
        initQuestionFields103(q);

        /* Remove stale v103 blocks when selection/type changes. */
        props.querySelectorAll('.v103-question-settings,.v103-option-settings,.v103-likert-settings').forEach(x=>x.remove());

        const head=props.querySelector('.question-panel-head');
        const typeField=[...props.querySelectorAll('.field')].find(x=>x.querySelector('.type-selector'));
        if(head&&typeField){
            const box=document.createElement('div');
            box.className='v103-question-settings';
            box.innerHTML=`
              <div class="v103-setting-row v103-required-row">
                <div><b>Обязательный вопрос</b><small>Без ответа пользователь не сможет перейти дальше.</small></div>
                <label class="v103-switch"><input type="checkbox" ${q.required?'checked':''} onchange="updateQuestionRequired103(this.checked)"><span></span></label>
              </div>
              <div class="v103-setting-field">
                <label>Пояснение к вопросу</label>
                <textarea placeholder="Например: укажите препараты, которые принимаете регулярно" oninput="updateQuestionInstruction103(this.value)">${escapeHtml(q.instruction||'')}</textarea>
              </div>`;
            typeField.before(box);
        }

        const typeSelector=props.querySelector('.type-selector');
        if(typeSelector){
            ['number','likert'].forEach(t=>{
                if(typeSelector.querySelector('[data-v103-type="'+t+'"]'))return;
                const b=document.createElement('button');
                b.type='button';b.dataset.v103Type=t;b.textContent=window.typeLabel(t);
                b.className=q.type===t?'active':'';
                b.onclick=()=>window.setType(t);
                typeSelector.appendChild(b);
            });
        }

        const insertBefore=props.querySelector('.logic-card');
        if(q.type==='number'&&insertBefore){
            const box=document.createElement('div');
            box.className='v103-number-settings';
            box.innerHTML=`<div class="v103-option-title">Настройка числового ввода</div>
              <div class="v103-inline-fields">
                <label>Минимум<input type="number" value="${q.numberMin===''?'':q.numberMin}" oninput="updateNumberField103('numberMin',this.value)"></label>
                <label>Максимум<input type="number" value="${q.numberMax===''?'':q.numberMax}" oninput="updateNumberField103('numberMax',this.value)"></label>
                <label>Шаг<input type="number" min="0.01" step="0.01" value="${q.numberStep}" oninput="updateNumberField103('numberStep',this.value)"></label>
              </div>
              <label class="v103-unit-field">Единица измерения<input type="text" value="${escapeAttr(q.numberUnit||'')}" placeholder="Например, мг" oninput="updateNumberField103('numberUnit',this.value)"></label>`;
            insertBefore.parentNode.insertBefore(box,insertBefore);
        }

        if(q.type==='likert'){
            const box=document.createElement('div');
            /* v280: собственный класс, потому что v107 убирает из панели
               прежний блок .v103-number-settings (числовые настройки уехали в
               «Расширенные функции», а шкале Лайкерта там места нет). */
            box.className='v103-likert-settings';
            const {min,max}=likertRange103(q);
            const count=max-min+1;
            const positions=[];
            for(let v=min;v<=max&&positions.length<11;v+=1)positions.push(v);
            const sizeBtn=(size,label)=>`<button type="button" class="v103-likert-count-btn${count===size?' active':''}" data-hd-likert-count="${size}" aria-pressed="${count===size?'true':'false'}" onclick="setLikertCount103(${size})">${label}</button>`;
            box.innerHTML=`<div class="v103-option-title">Шкала Лайкерта</div>
              <div class="v103-likert-count" role="group" aria-label="Количество баллов">${sizeBtn(5,'5 баллов')}${sizeBtn(7,'7 баллов')}</div>
              <div class="v103-inline-fields">
                <label>От<input type="number" min="1" max="10" value="${min}" oninput="updateLikertField103('likertMin',this.value)" onchange="normalizeLikertField103()"></label>
                <label>До<input type="number" min="2" max="10" value="${max}" oninput="updateLikertField103('likertMax',this.value)" onchange="normalizeLikertField103()"></label>
              </div>
              <div class="v103-likert-chips" aria-label="Баллы шкалы">${positions.map(v=>`<span>${v}</span>`).join('')}</div>
              <label class="v103-unit-field">Левое значение<input type="text" value="${escapeAttr(q.likertLowLabel||'')}" oninput="updateLikertField103('likertLowLabel',this.value)"></label>
              <label class="v103-unit-field">Правое значение<input type="text" value="${escapeAttr(q.likertHighLabel||'')}" oninput="updateLikertField103('likertHighLabel',this.value)"></label>
              <small class="v103-likert-hint">Баллы ${min}–${max} уходят в определение как варианты ответа: на телефоне это кнопки со значениями, подсчёт берёт балл из ответа.</small>`;
            /* Шкала стоит сразу под «Типом вопроса»: после выбора «Лайкерт» это
               первое, что нужно настроить, и не приходится листать панель до
               блока «Переход». Если селектора типов нет — прежнее место. */
            const typeFieldNode=props.querySelector('.type-selector')?.closest('.field');
            if(typeFieldNode)typeFieldNode.after(box);
            else if(insertBefore)insertBefore.parentNode.insertBefore(box,insertBefore);
            else props.appendChild(box);
        }

        if((q.type==='single'||q.type==='multiple')&&insertBefore){
            ensureOptionMeta103(q);
            const box=document.createElement('div');
            box.className='v103-option-settings';
            box.innerHTML=`<div class="v103-option-title">Настройки вариантов ответа</div>`;
            q.options.forEach((o,i)=>{
                const row=document.createElement('div');
                row.className='v103-option-row';
                row.innerHTML=`<div class="v103-option-main"><b>${i+1}</b><span>${escapeHtml(o||'Вариант ответа')}</span></div>
                  <div class="v103-option-controls">
                    <label title="Вес варианта">Вес<input type="number" step="0.1" value="${q.optionWeights[i]||0}" oninput="updateOptionWeight103(${i},this.value)"></label>
                    <label class="v103-mini-check" title="Обратный подсчёт"><input type="checkbox" ${q.optionReverse[i]?'checked':''} onchange="toggleOptionReverse103(${i},this.checked)"><span>Reverse</span></label>
                    <label class="v103-mini-check" title="Скрыт по умолчанию"><input type="checkbox" ${q.optionHidden[i]?'checked':''} onchange="toggleOptionHidden103(${i},this.checked)"><span>Скрыт</span></label>
                    <button type="button" title="Вверх" onclick="moveOption103(${i},-1)" ${i===0?'disabled':''}>↑</button>
                    <button type="button" title="Вниз" onclick="moveOption103(${i},1)" ${i===q.options.length-1?'disabled':''}>↓</button>
                  </div>`;
                box.appendChild(row);
            });
            insertBefore.parentNode.insertBefore(box,insertBefore);
        }

        /* Re-rendering after a numeric weight edit can move focus, so keep
           the current control in view but do not rebuild the whole canvas. */
        requestAnimationFrame(extendTypeSelector103);
    };
    renderPanel=window.renderPanel;

    /* ---------- card decoration for required/instruction ---------- */
    function decorateNodes103(){
        document.querySelectorAll('#canvasStage .node').forEach(node=>{
            const q=questions.find(x=>N103(x.id)===N103(node.dataset.id));
            if(!q)return;
            initQuestionFields103(q);
            const label=node.querySelector('.node-label');
            if(label){
                label.textContent=(typeof hdQuestionCode==='function'?hdQuestionCode(q.id):'Q'+q.id)+(q.required?' *':'');
            }
            node.classList.toggle('required-question',!!q.required);
            node.querySelectorAll('.v103-card-instruction').forEach(x=>x.remove());
            if(q.instruction){
                const editor=node.querySelector('.node-question-editor');
                if(editor){
                    const ins=document.createElement('div');
                    ins.className='v103-card-instruction';
                    ins.textContent=q.instruction;
                    editor.after(ins);
                }
            }
        });
    }

    const oldRenderNodes103=window.renderNodes||renderNodes;
    window.renderNodes=function(){
        oldRenderNodes103?.();
        requestAnimationFrame(()=>{
            decorateNodes103();
            const ids=[...new Set(questions.map(q=>N103(q.sectionId)).filter(Boolean))];
            ids.forEach(id=>{try{window.updateSectionBounds?.(id)}catch (e) { console.warn('[hd] подавленное исключение', e); }});
        });
    };
    renderNodes=window.renderNodes;

    /* ---------- preview for number / Likert ---------- */
    function renderSpecialPreview103(){
        const q=questions.find(x=>N103(x.id)===N103(previewState.currentId));
        if(!q)return false;
        if(q.type!=='number'&&q.type!=='likert')return false;

        const content=document.getElementById('previewContent');
        if(!content)return true;
        const ordered=[...sections].flatMap(s=>questions.filter(qx=>qx.sectionId===s.id));
        const pos=ordered.findIndex(x=>N103(x.id)===N103(q.id))+1;
        const progress=Math.round((pos/Math.max(ordered.length,1))*100);
        const section=sections.find(s=>N103(s.id)===N103(q.sectionId));
        const saved=previewState.answers[q.id];
        /* v171 (WEB-09): q.image приходит из данных опроса — экранируем и
           выводим только data:image/... или http(s)://, иначе скрываем. */
        const imageSrc103=/^(?:data:image\/|https?:\/\/)/i.test(String(q.image||''))?escapeAttr(q.image):'';
        let control='';
        if(q.type==='number'){
            const min=q.numberMin!==''?`min="${escapeAttr(q.numberMin)}"`:'';
            const max=q.numberMax!==''?`max="${escapeAttr(q.numberMax)}"`:'';
            const step=q.numberStep?`step="${escapeAttr(q.numberStep)}"`:'';
            control=`<div class="live-number-wrap"><input id="v103-live-number" class="live-number-input" type="number" ${min} ${max} ${step} value="${escapeAttr(saved??'')}" placeholder="Введите число">${q.numberUnit?`<span>${escapeHtml(q.numberUnit)}</span>`:''}</div>`;
        }else{
            const min=N103(q.likertMin)||1,max=Math.max(min+1,N103(q.likertMax)||5);
            const values=[];
            for(let v=min;v<=max;v++)values.push(v);
            /* v280: подпись кнопки берётся из options (позиция балла), а само
               значение ответа остаётся числом — так же, как в мобильном
               приложении: непустой options рисует кнопки значений. */
            const labels=Array.isArray(q.options)?q.options:[];
            const label103=v=>{
                const text=labels[v-min];
                return text!=null&&String(text).trim()!==''?String(text):String(v);
            };
            control=`<div class="live-likert-labels"><span>${escapeHtml(q.likertLowLabel||'')}</span><span>${escapeHtml(q.likertHighLabel||'')}</span></div><div class="live-likert">${values.map(v=>`<button type="button" class="${String(saved)===String(v)?'selected':''}" data-v="${v}">${escapeHtml(label103(v))}</button>`).join('')}</div>`;
        }
        const hasAnswer=saved!==undefined&&saved!==null&&String(saved).trim()!=='';
        const canNext=q.required?hasAnswer:true;
        content.innerHTML=`<div class="preview-progress"><div><span>Предпросмотр</span><b>${pos} / ${ordered.length}</b></div><div class="preview-progress-track"><i style="width:${progress}%"></i></div></div>
          <div class="preview-hero"><span class="preview-section-pill">${escapeHtml(section?.title||'Раздел')}</span><h1>${escapeHtml(surveyMeta.title||'Новый опрос')}</h1>${surveyMeta.description?`<p>${escapeHtml(surveyMeta.description)}</p>`:''}${surveyMeta.instruction?`<div class="preview-instruction"><b>Инструкция</b><span>${escapeHtml(surveyMeta.instruction)}</span></div>`:''}</div>
          <div class="live-question-card"><span class="live-question-number">Вопрос ${pos}${q.required?' · обязательный':''}</span>${imageSrc103?`<div class="live-question-image"><img src="${imageSrc103}" alt="Изображение к вопросу"></div>`:''}<h2>${escapeHtml(q.text||'')}</h2>${q.instruction?`<div class="preview-instruction"><span>${escapeHtml(q.instruction)}</span></div>`:''}<div class="live-control">${control}</div></div>
          <div class="preview-footer"><button class="preview-back" onclick="previewBack()" ${previewState.history.length?'':'disabled'}>← Назад</button><span class="preview-test-note">Режим тестирования · реальные ответы не сохраняются</span><button class="btn-primary compact live-next" onclick="previewNext()" ${canNext?'':'disabled'}>${pos===ordered.length?'Завершить':'Далее'} <span>→</span></button></div>`;

        if(q.type==='number'){
            const input=document.getElementById('v103-live-number');
            input?.addEventListener('input',()=>{previewState.answers[q.id]=input.value;const b=document.querySelector('.live-next');if(b)b.disabled=q.required&&!String(input.value||'').trim();});
        }else{
            content.querySelectorAll('.live-likert button').forEach(btn=>{
                btn.addEventListener('click',()=>{
                    previewState.answers[q.id]=btn.dataset.v;
                    content.querySelectorAll('.live-likert button').forEach(x=>x.classList.toggle('selected',x===btn));
                    const b=document.querySelector('.live-next');if(b)b.disabled=false;
                });
            });
        }
        return true;
    }

    const oldRenderLivePreview103=window.renderLivePreview||renderLivePreview;
    window.renderLivePreview=function(){
        if(renderSpecialPreview103())return;
        oldRenderLivePreview103?.();
        const q=questions.find(x=>N103(x.id)===N103(previewState.currentId));
        if(q&&!q.required){
            const b=document.querySelector('.live-next');
            if(b)b.disabled=false;
        }
    };
    renderLivePreview=window.renderLivePreview;

    const oldPreviewNext103=window.previewNext||previewNext;
    window.previewNext=function(){
        const q=questions.find(x=>N103(x.id)===N103(previewState.currentId));
        if(q&&!q.required){
            const ans=previewState.answers[q.id];
            if(q.type==='multiple'&&Array.isArray(ans)&&!ans.length)delete previewState.answers[q.id];
            return oldPreviewNext103?.();
        }
        return oldPreviewNext103?.();
    };
    previewNext=window.previewNext;

    /* Make all new settings survive a question selection/edit cycle. */
    questions.forEach(initQuestionFields103);

    requestAnimationFrame(()=>{
        try{renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }
        try{renderNodes103()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    });
})();


