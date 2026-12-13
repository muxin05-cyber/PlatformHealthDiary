/* HealthDiary module: Section movement, port placement and connection-related canvas geometry.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v69 — stable section layout + selected-question connections ================= */
(function(){
    const QW = 285;
    const SECTION_SIDE_PAD = 36;
    const SECTION_TOP_PAD = 64;
    const SECTION_BOTTOM_PAD = 12;
    const SECTION_GAP = 18;
    const STAGE_W = 2400;
    const STAGE_H = 1800;

    const N = v => Number(v) || 0;

    function measureQuestion(q){
        /* v269: размеры берутся из покадрового кэша (см. window.hdCardSize
           в app-builder-core.js) — без десятков offsetWidth/offsetHeight на
           один render(). Запасная ветка — если хелпер не загрузился. */
        if(typeof window.hdCardSize==='function'){
            const size=window.hdCardSize(q.id,QW,205);
            return {x:N(q.x),y:N(q.y),w:size.w,h:size.h};
        }
        const el=document.querySelector(`.node[data-id="${q.id}"]`);
        return {x:N(q.x),y:N(q.y),w:el?.offsetWidth||QW,h:el?.offsetHeight||205};
    }
    function sectionRectData(section){
        const qs=questions.filter(q=>N(q.sectionId)===N(section.id));
        if(!qs.length)return null;
        const rs=qs.map(measureQuestion);
        const minX=Math.min(...rs.map(r=>r.x));
        const maxX=Math.max(...rs.map(r=>r.x+r.w));
        const minY=Math.min(...rs.map(r=>r.y));
        const maxY=Math.max(...rs.map(r=>r.y+r.h));
        return {
            x:Math.max(10,minX-SECTION_SIDE_PAD),
            y:Math.max(10,minY-SECTION_TOP_PAD),
            w:Math.max(320,maxX-minX+SECTION_SIDE_PAD*2),
            h:Math.max(170,maxY-minY+SECTION_TOP_PAD+SECTION_BOTTOM_PAD)
        };
    }
    function overlaps(a,b,pad=SECTION_GAP){
        return !(a.x+a.w+pad<=b.x || b.x+b.w+pad<=a.x || a.y+a.h+pad<=b.y || b.y+b.h+pad<=a.y);
    }
    function shiftSection(section,dx,dy){
        questions.filter(q=>N(q.sectionId)===N(section.id)).forEach(q=>{
            q.x=Math.max(18,Math.min(STAGE_W-QW-18,N(q.x)+dx));
            q.y=Math.max(18,Math.min(STAGE_H-40,N(q.y)+dy));
        });
    }

    // Existing drafts may contain overlapping section geometry from earlier versions.
    // Separate later sections without changing their internal card arrangement.
    function normalizeSectionLayout(){
        if(!sections.length)return;
        for(let pass=0;pass<32;pass++){
            let changed=false;
            const rects=[];
            sections.forEach((s,index)=>{
                let r=sectionRectData(s);
                if(!r)return;
                for(let j=0;j<rects.length;j++){
                    const prev=rects[j];
                    if(!overlaps(r,prev.rect,SECTION_GAP))continue;
                    // Prefer moving the later section to the right. If that would leave
                    // the canvas, move it below the previous section instead.
                    let dx=(prev.rect.x+prev.rect.w+SECTION_GAP)-r.x;
                    let dy=0;
                    if(r.x+dx+r.w>STAGE_W-18){
                        dx=0;
                        dy=(prev.rect.y+prev.rect.h+SECTION_GAP)-r.y;
                    }
                    shiftSection(s,dx,dy);
                    r=sectionRectData(s);
                    changed=true;
                    if(r && overlaps(r,prev.rect,SECTION_GAP)){
                        // Last-resort downward separation when the first move was insufficient.
                        dy=(prev.rect.y+prev.rect.h+SECTION_GAP)-r.y;
                        shiftSection(s,0,dy);
                        r=sectionRectData(s);
                    }
                }
                rects.push({section:s,rect:r,index});
            });
            if(!changed)break;
        }
    }

    // Store the last valid position while dragging a section. A drag is rejected
    // as soon as the candidate section would touch another section.
    let safeSectionDrag=null;
    /* v270 — раздел перетаскивается за ПУСТОЕ место внутри рамки.
       Рамка .section-canvas-block лежит ПОД карточками (z-index 0 против 3), но
       её собственные пиксели — отступы 36/64/12 px и промежутки между
       карточками — ничем не заняты: mousedown по ним приходит в саму рамку, и
       жест обслуживает этот обработчик (block.onmousedown). Поэтому «тащить за
       пустое место внутри рамки» = тот же жест, что «тащить за рамку». Два режима:
         • 'cards' — раздел с карточками: едут карточки (модель q.x/q.y) и следом
           рамка, пересчитанная из них (как было с v69);
         • 'frame' — раздел БЕЗ карточек: раньше жест обрывался на early return,
           то есть пустой раздел нельзя было сдвинуть ни за рамку, ни за
           заголовок. Теперь едет только рамка, позиция пишется в анкор раздела
           (__canvasAnchorX/Y — те же ключи, что ставит «＋ Раздел» и анкорная
           раскладка), а section.__manualAnchor=true говорит stackEmptySections
           не возвращать рамку в стек (см. builder-form-polish.js).
       В обоих режимах на время жеста рамке ставится класс is-section-dragging
       (курсор grabbing — CSS-блок v270 в css/08; :active ненадёжен, потому что
       ниже вызывается preventDefault), а после жеста анкор обновляется и у
       раздела с карточками: тогда удаление последней карточки не вернёт рамку на
       место, где она была до перетаскивания. */
    function frameRectsExcept(sid){
        const out=[];
        sections.forEach(s=>{
            if(N(s.id)===N(sid))return;
            const rect=sectionRectData(s);
            if(rect){out.push(rect);return;}
            const el=document.querySelector(`.section-canvas-block[data-section-id="${N(s.id)}"]`);
            if(!el)return;
            out.push({x:N(el.offsetLeft),y:N(el.offsetTop),w:N(el.offsetWidth)||320,h:N(el.offsetHeight)||205});
        });
        return out;
    }
    function blockFor(sid){return document.querySelector(`.section-canvas-block[data-section-id="${N(sid)}"]`)}
    function startSafeSectionDrag(e){
        if(e.target.closest?.('.section-connect-port,.section-input-port'))return;
        const block=e.currentTarget;
        const sid=N(block.dataset.sectionId);
        const section=sections.find(s=>N(s.id)===sid);
        if(!section)return;
        const qs=questions.filter(q=>N(q.sectionId)===sid);
        /* v270: у пустого раздела рамку мог поставить стек пустых разделов
           (stackEmptySections), а не анкор. Перед снимком истории синхронизируем
           анкор с фактической позицией рамки, иначе «Отменить» после переноса
           вернуло бы раздел не туда, где он стоял, а к старому анкору. */
        if(!qs.length){
            section.__canvasAnchorX=N(block.offsetLeft);
            section.__canvasAnchorY=N(block.offsetTop);
        }
        /* v264: снимок истории до жеста — «Отменить» возвращает и перетаска
           раздела целиком (карточки + рамка). Повторный снимок на том же
           месте отсекает сама captureBuilderHistory(). */
        if(typeof captureBuilderHistory==='function'){
            try{captureBuilderHistory();}catch (error) { console.warn('[hd] подавленное исключение', error); }
        }
        const r=getStageRect();
        const x=(e.clientX-r.left)/zoom, y=(e.clientY-r.top)/zoom;
        selectedSectionId=sid;
        selectedQuestionId=null;
        safeSectionDrag={
            sid,startX:x,startY:y,
            mode:qs.length?'cards':'frame',
            items:qs.map(q=>({id:q.id,x:N(q.x),y:N(q.y)})),
            rect:qs.length?null:{x:N(block.offsetLeft),y:N(block.offsetTop),w:N(block.offsetWidth)||320,h:N(block.offsetHeight)||205},
            legalDx:0,legalDy:0
        };
        /* Страховка от «залипшего» класса, если предыдущий жест оборвался
           (окно потеряло фокус между mousedown и mouseup). */
        document.querySelectorAll('#canvasStage .section-canvas-block.is-section-dragging').forEach(el=>el.classList.remove('is-section-dragging'));
        block.classList.add('is-section-dragging');
        document.addEventListener('mousemove',moveSafeSectionDrag);
        document.addEventListener('mouseup',finishSafeSectionDrag);
        e.preventDefault(); e.stopPropagation();
    }
    function moveSafeSectionDrag(e){
        if(!safeSectionDrag)return;
        const r=getStageRect();
        const x=(e.clientX-r.left)/zoom, y=(e.clientY-r.top)/zoom;
        const dx=x-safeSectionDrag.startX, dy=y-safeSectionDrag.startY;
        const section=sections.find(s=>N(s.id)===safeSectionDrag.sid);
        if(!section)return;
        const block=blockFor(safeSectionDrag.sid);
        if(safeSectionDrag.mode==='frame'){
            const base=safeSectionDrag.rect;
            const candidate={x:base.x+dx,y:base.y+dy,w:base.w,h:base.h};
            const others=frameRectsExcept(section.id);
            const illegal=others.some(o=>overlaps(candidate,o,SECTION_GAP))
                ||candidate.x<10||candidate.y<10
                ||candidate.x+candidate.w>STAGE_W-10||candidate.y+candidate.h>STAGE_H-10;
            if(illegal){
                if(block){
                    block.style.left=(base.x+safeSectionDrag.legalDx)+'px';
                    block.style.top=(base.y+safeSectionDrag.legalDy)+'px';
                }
                return;
            }
            safeSectionDrag.legalDx=dx; safeSectionDrag.legalDy=dy;
            if(block){block.style.left=candidate.x+'px';block.style.top=candidate.y+'px';}
            scheduleSvg();
            return;
        }
        const tempQs=questions.filter(q=>N(q.sectionId)===safeSectionDrag.sid);
        tempQs.forEach(q=>{
            const item=safeSectionDrag.items.find(it=>N(it.id)===N(q.id));
            if(item){q.x=item.x+dx;q.y=item.y+dy;}
        });
        const candidate=sectionRectData(section);
        const otherRects=sections.filter(s=>N(s.id)!==N(section.id)).map(sectionRectData).filter(Boolean);
        const illegal= candidate && otherRects.some(o=>overlaps(candidate,o,SECTION_GAP));
        if(illegal || (candidate && (candidate.x<10 || candidate.y<10 || candidate.x+candidate.w>STAGE_W-10 || candidate.y+candidate.h>STAGE_H-10))){
            tempQs.forEach(q=>{const item=safeSectionDrag.items.find(it=>N(it.id)===N(q.id));if(item){q.x=item.x+safeSectionDrag.legalDx;q.y=item.y+safeSectionDrag.legalDy;}});
            return;
        }
        safeSectionDrag.legalDx=dx; safeSectionDrag.legalDy=dy;
        tempQs.forEach(q=>{const el=document.querySelector(`.node[data-id="${q.id}"]`);if(el){el.style.left=q.x+'px';el.style.top=q.y+'px';}});
        if(block && candidate){block.style.left=candidate.x+'px';block.style.top=candidate.y+'px';block.style.width=candidate.w+'px';block.style.height=candidate.h+'px';}
        scheduleSvg();
    }
    function finishSafeSectionDrag(){
        if(!safeSectionDrag)return;
        const state=safeSectionDrag;
        safeSectionDrag=null;
        document.removeEventListener('mousemove',moveSafeSectionDrag);
        document.removeEventListener('mouseup',finishSafeSectionDrag);
        const block=blockFor(state.sid);
        if(block)block.classList.remove('is-section-dragging');
        normalizeSectionLayout();
        /* v270: анкор = левый верхний угол рамки. Для пустого раздела рамку
           двигает только он, для раздела с карточками он обновляется, чтобы
           будущее удаление последней карточки не вернуло рамку на старое
           место. Значения читаются после раскладки: normalizeSectionLayout
           мог сдвинуть разделы. */
        const section=sections.find(s=>N(s.id)===N(state.sid));
        if(section){
            const live=blockFor(state.sid);
            const rect=sectionRectData(section)||(live?{x:N(live.offsetLeft),y:N(live.offsetTop)}:null);
            if(rect){
                section.__canvasAnchorX=Math.round(rect.x);
                section.__canvasAnchorY=Math.round(rect.y);
                /* Пустой раздел после ручного переноса не должен возвращаться в
                   стек под предыдущим разделом (stackEmptySections,
                   builder-form-polish.js): id попадает в набор ручных анкоров,
                   который переживает перерисовку до явной кнопки «Разложить».
                   Набор живёт в памяти — в модели и JSON-экспорте лишних ключей
                   нет, там только __canvasAnchorX/Y. */
                if(state.mode==='frame'){
                    try{if(typeof window.hdMarkSectionAnchorManual==='function')window.hdMarkSectionAnchorManual(state.sid);}catch (error) { console.warn('[hd] подавленное исключение', error); }
                }
            }
        }
        render();
        /* v264: позиции раздела изменились — слой связей перерисовываем сразу,
           не дожидаясь наблюдателя за DOM. */
        if(typeof window.hdScheduleConnectionsRedraw==='function'){
            try{window.hdScheduleConnectionsRedraw(true);}catch (error) { console.warn('[hd] подавленное исключение', error); }
        }
    }
    window.startSectionDrag=startSafeSectionDrag;

    // Final renderer: the section frame always stays behind its cards, every frame
    // is independently laid out, and empty sections get a free non-overlapping area.
    // Existing cards and frames are reconciled in place: only structural changes rebuild
    // an element, so the graph does not visibly flash on every edit.
    function nodeSignature(q,commonDisabled,optionDisabled){
        return [N(q.id),q.type||'',(q.options||[]).length,commonDisabled?1:0,optionDisabled?1:0].join('|');
    }
    function createNode(q,commonDisabled,optionDisabled){
        const node=document.createElement('div');
        node.className='node'+(N(q.id)===N(selectedQuestionId)?' selected':'');
        node.style.left=N(q.x)+'px'; node.style.top=N(q.y)+'px'; node.dataset.id=q.id;
        node.dataset.hdSignature=nodeSignature(q,commonDisabled,optionDisabled);
        const portsHtml=getPorts(q).map(port=>{
            const disabled=optionDisabled;
            return `<div class="port-row"><span class="port-label">${escapeHtml(truncate(port.label,24))}</span><div class="port-dot${disabled?' disabled':''}" data-port="out" data-id="${q.id}" data-option-index="${port.index==null?'':port.index}" data-answer="${escapeAttr(port.answer)}" title="${disabled?'Выход по варианту недоступен':'Потянуть связь от варианта ответа'}"></div></div>`;
        }).join('');
        node.innerHTML=`<div class="node-connect-handle${commonDisabled?' disabled':''}" data-port="out-top" data-id="${q.id}" title="${commonDisabled?'Общая связь недоступна':'Потянуть связь от вопроса'}"><span aria-hidden="true">↗</span></div><div class="node-label">Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id}</div><div class="node-sublabel">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="node-ports">${portsHtml}</div>`;
        node.addEventListener('mousedown',e=>{
            const zone=e.target.closest?.('.node-connect-zone');
            if(zone){
                if(zone.classList.contains('disabled'))return;
                selectedQuestionId=N(q.id); selectedSectionId=N(q.sectionId);
                document.querySelectorAll('.node').forEach(n=>n.classList.remove('selected')); node.classList.add('selected');
                const r=getStageRect();
                tempConnection={fromId:N(q.id),fromSectionId:null,answer:'',optionIndex:null,x:(e.clientX-r.left)/zoom,y:(e.clientY-r.top)/zoom,isFromTop:true,isSectionSource:false};
                document.addEventListener('mousemove',onDragMove);
                // legacy strictFinishConnection disabled; unified controller owns the gesture.
                e.preventDefault(); e.stopPropagation(); return;
            }
            selectedQuestionId=N(q.id); selectedSectionId=N(q.sectionId);
            document.querySelectorAll('.node').forEach(n=>n.classList.remove('selected')); node.classList.add('selected');
            startDragNode(e);
        });
        return node;
    }
    function updateNode(node,q,commonDisabled,optionDisabled){
        node.style.left=N(q.x)+'px'; node.style.top=N(q.y)+'px';
        node.classList.toggle('selected',N(q.id)===N(selectedQuestionId));
        const editor=node.querySelector('.node-question-editor');
        const text=q.text||'';
        if(editor&&document.activeElement!==editor&&editor.value!==text)editor.value=text;
        const sub=node.querySelector('.node-sublabel');
        const subText=text||'Введите текст вопроса';
        if(sub&&sub.textContent!==subText)sub.textContent=subText;
        const options=q.options||[];
        node.querySelectorAll('.node-option-editor').forEach((el,i)=>{
            const v=options[i]||'';
            if(document.activeElement!==el&&el.value!==v)el.value=v;
        });
        node.querySelectorAll('.port-dot').forEach(dot=>{
            dot.classList.toggle('disabled',!!optionDisabled);
            const idx=dot.dataset.optionIndex;
            if(idx!==''&&idx!=null){const v=options[Number(idx)]||'';if(dot.dataset.answer!==v)dot.dataset.answer=v;}
        });
        const handle=node.querySelector('.node-connect-handle');
        if(handle)handle.classList.toggle('disabled',!!commonDisabled);
    }
    function renderStableNodes(){
        const stage=document.getElementById('canvasStage');
        if(!stage)return;
        normalizeSectionLayout();

        const existingNodes=new Map();
        stage.querySelectorAll('.node').forEach(el=>existingNodes.set(String(el.dataset.id),el));
        const keepNodes=new Set();

        questions.forEach(q=>{
            const commonDisabled=(typeof hasAnswerOutputs==='function'&&hasAnswerOutputs(q.id)) || (typeof hasCondition==='function'&&hasCondition(q.id));
            const optionDisabled=(typeof hasCondition==='function'&&hasCondition(q.id));
            const signature=nodeSignature(q,commonDisabled,optionDisabled);
            let node=existingNodes.get(String(q.id));
            if(node&&node.dataset.hdSignature===signature){
                updateNode(node,q,commonDisabled,optionDisabled);
                keepNodes.add(node);
                return;
            }
            if(node){node.remove();existingNodes.delete(String(q.id));}
            node=createNode(q,commonDisabled,optionDisabled);
            stage.appendChild(node);
            keepNodes.add(node);
        });
        stage.querySelectorAll('.node').forEach(el=>{if(!keepNodes.has(el))el.remove();});

        const existingBlocks=new Map();
        stage.querySelectorAll('.section-canvas-block').forEach(el=>existingBlocks.set(String(el.dataset.sectionId),el));
        const keepBlocks=new Set();
        const rects=[];
        sections.forEach((s,i)=>{
            const qs=questions.filter(q=>N(q.sectionId)===N(s.id));
            let b=sectionRectData(s);
            if(!b){
                const pw=Math.max(320,QW+SECTION_SIDE_PAD*2), ph=205;
                let found=null;
                for(let row=0;row<10&&!found;row++)for(let col=0;col<10&&!found;col++){
                    const x=80+col*360,y=125+row*300;
                    const cand={x:x-SECTION_SIDE_PAD,y:y-SECTION_TOP_PAD,w:pw,h:ph};
                    if(!rects.some(r=>overlaps(cand,r,SECTION_GAP)))found={x,y};
                }
                const p=found||{x:80+i*360,y:125+i*300};
                b={x:Math.max(10,p.x-SECTION_SIDE_PAD),y:Math.max(10,p.y-SECTION_TOP_PAD),w:pw,h:ph};
            }
            const last=qs[qs.length-1];
            const sectionOutDisabled=!last;
            const signature=[N(s.id),i,s.title||'',qs.length,sectionOutDisabled?1:0].join('|');
            let block=existingBlocks.get(String(s.id));
            if(block&&block.dataset.hdSignature===signature){
                block.style.left=b.x+'px'; block.style.top=b.y+'px'; block.style.width=b.w+'px'; block.style.height=b.h+'px';
                const bEl=block.querySelector('.section-canvas-label b');
                if(bEl&&bEl.textContent!==String(s.title||''))bEl.textContent=String(s.title||'');
                const sEl=block.querySelector('.section-canvas-label small');
                const count=qs.length;
                const countText=`Раздел · ${count} ${plural(count,'вопрос','вопроса','вопросов')}`;
                if(sEl&&sEl.textContent!==countText)sEl.textContent=countText;
                const port=block.querySelector('.section-connect-port');
                if(port)port.classList.toggle('disabled',sectionOutDisabled);
                keepBlocks.add(block);
                rects.push(b);
                return;
            }
            if(block){block.remove();existingBlocks.delete(String(s.id));}
            block=document.createElement('div');
            block.className='section-canvas-block section-block-'+(i%6);
            block.dataset.sectionId=s.id;
            block.dataset.hdSignature=signature;
            block.style.left=b.x+'px'; block.style.top=b.y+'px'; block.style.width=b.w+'px'; block.style.height=b.h+'px'; block.style.zIndex='0';
            block.innerHTML=`<div class="section-connect-port${sectionOutDisabled?' disabled':''}" data-section-id="${s.id}" title="${sectionOutDisabled?'Выход раздела недоступен':'Выход из раздела'}"></div><div class="section-input-port" data-section-id="${s.id}" title="Вход в раздел"></div><div class="section-canvas-label section-block-label-${i%6}"><span>${String(i+1).padStart(2,'0')}</span><div><b>${escapeHtml(s.title)}</b><small>Раздел · ${qs.length} ${plural(qs.length,'вопрос','вопроса','вопросов')}</small></div></div>`;
            stage.appendChild(block);
            block.onmousedown=startSafeSectionDrag;
            keepBlocks.add(block);
            rects.push(b);
        });
        stage.querySelectorAll('.section-canvas-block').forEach(el=>{if(!keepBlocks.has(el))el.remove();});

        // Frames below, cards above: keep the paint order without recreating elements.
        stage.querySelectorAll('.section-canvas-block').forEach(el=>stage.appendChild(el));
        keepNodes.forEach(el=>stage.appendChild(el));
    }
    window.renderNodes=renderStableNodes;
    renderNodes=renderStableNodes;

    // Common question-route endpoint: no input/output dot is shown. The arrow leaves
    // the right-center of the selected question and lands in the center of the target card.
    window.getTopPort=function(q,wr){
        const d=document.querySelector(`.node[data-id="${q.id}"]`); if(!d)return{x:N(q.x)+QW,y:N(q.y)+102};
        const r=d.getBoundingClientRect();
        return{x:(r.right-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
    };
    window.getInPort=function(q,wr){
        const d=document.querySelector(`.node[data-id="${q.id}"]`); if(!d)return{x:N(q.x)+QW/2,y:N(q.y)+102};
        const r=d.getBoundingClientRect();
        return{x:(r.left+r.width/2-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom};
    };

    const previousRender=window.render||render;
    window.render=function(){
        normalizeSectionLayout();
        return previousRender();
    };

    // Keep the final renderer selected after all historical wrappers in this file.
    window.renderNodes=renderStableNodes; renderNodes=renderStableNodes;
    if(document.getElementById('builderScreen'))setTimeout(()=>render(),0);
})();


/* ================= v75 — legacy connection layer disabled ================= */
(function(){
    // Connection gestures are owned exclusively by the unified controller at the end
    // of this file. Keeping the compatibility flag active also disables older v24
    // capture listeners.
    window.__hdCleanConnectionController=true;
})();


/* ================= v77 — stable new-section placement + non-jumping question insertion ================= */
(function(){
    const V77_SIDE_PAD=36, V77_TOP_PAD=64, V77_BOTTOM_GAP=12, V77_QW=285;
    const V77_SECTION_GAP=18;
    const v77n=v=>Number(v)||0;
    function v77QuestionHeight(q){
        /* v269: покадровый кэш размеров карточки, см. window.hdCardSize. */
        const h=typeof window.hdCardSize==='function'
            ?window.hdCardSize(q.id,V77_QW,205).h
            :(document.querySelector(`.node[data-id="${q.id}"]`)?.offsetHeight||205);
        return Math.max(185,Math.min(340,h));
    }
    function v77SectionRect(s){
        const qs=questions.filter(q=>v77n(q.sectionId)===v77n(s.id));
        if(!qs.length)return null;
        const minX=Math.min(...qs.map(q=>v77n(q.x)));
        const maxX=Math.max(...qs.map(q=>v77n(q.x)+V77_QW));
        const minY=Math.min(...qs.map(q=>v77n(q.y)));
        const maxY=Math.max(...qs.map(q=>v77n(q.y)+v77QuestionHeight(q)));
        return {left:Math.max(10,minX-V77_SIDE_PAD),top:Math.max(10,minY-V77_TOP_PAD),width:Math.max(320,maxX-minX+V77_SIDE_PAD*2),height:Math.max(170,maxY-minY+V77_TOP_PAD+V77_BOTTOM_GAP)};
    }
    function v77Overlap(a,b,pad=V77_SECTION_GAP){
        return !(a.left+a.width+pad<=b.left || b.left+b.width+pad<=a.left || a.top+a.height+pad<=b.top || b.top+b.height+pad<=a.top);
    }
    function v77PlaceEmptySection(rendered,index){
        const w=320,h=205;
        let c={left:70,top:120,width:w,height:h};
        let guard=0;
        while(rendered.some(r=>v77Overlap(c,r,V77_SECTION_GAP)) && guard<100){
            c.top+=h+V77_SECTION_GAP+40;
            guard++;
        }
        return c;
    }
    const oldRenderNodes=window.renderNodes;
    if(typeof oldRenderNodes==='function'){
        window.renderNodes=function(){
            const beforeSections=(sections||[]).map(s=>({id:Number(s.id),title:s.title}));
            oldRenderNodes();
            // Reposition only empty-section frames downward. Non-empty section geometry
            // remains untouched so existing frames are not visually altered.
            const stage=document.getElementById('canvasStage');
            if(!stage)return;
            const rendered=[];
            sections.forEach((s,i)=>{
                const qs=questions.filter(q=>v77n(q.sectionId)===v77n(s.id));
                const block=stage.querySelector(`.section-canvas-block[data-section-id="${s.id}"]`);
                if(!block)return;
                let b;
                if(qs.length){
                    const r=v77SectionRect(s); if(!r){return;}
                    b=r;
                }else{
                    b={left:v77n(block.offsetLeft),top:v77n(block.offsetTop),width:v77n(block.offsetWidth)||320,height:v77n(block.offsetHeight)||205};
                    // Move an empty section vertically until it no longer overlaps
                    // any already rendered section. This deliberately avoids horizontal stacking.
                    while(rendered.some(r=>v77Overlap(b,r,V77_SECTION_GAP))){
                        b.top+=b.height+V77_SECTION_GAP+40;
                    }
                    block.style.left=b.left+'px';
                    block.style.top=b.top+'px';
                    block.style.width=b.width+'px';
                    block.style.height=b.height+'px';
                }
                rendered.push(b);
            });
        };
        renderNodes=window.renderNodes;
    }

    // Insert into an empty section at its visible frame position. Otherwise keep all
    // questions in that section on one horizontal row instead of letting the generic
    // collision search jump the next card far downward and stretch the frame.
    const oldAddQuestion=window.addQuestion;
    if(typeof oldAddQuestion==='function'){
        window.addQuestion=function(sectionId){
            const sid=sectionId||selectedSectionId||sections[0]?.id;
            if(!sid)return oldAddQuestion(sectionId);
            const same=questions.filter(q=>v77n(q.sectionId)===v77n(sid));
            if(same.length===0){
                const frame=document.querySelector(`.section-canvas-block[data-section-id="${sid}"]`);
                const q={id:allocateQuestionId(),sectionId:Number(sid),x:80,y:125,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
                if(frame){
                    q.x=Math.max(18,frame.offsetLeft+V77_SIDE_PAD);
                    q.y=Math.max(82,frame.offsetTop+V77_TOP_PAD);
                }
                questions.push(q);
                selectedQuestionId=q.id;
                selectedSectionId=Number(sid);
                render();
                return q;
            }
            const firstY=Math.min(...same.map(q=>v77n(q.y)));
            const maxX=Math.max(...same.map(q=>v77n(q.x)+V77_QW));
            const q={id:allocateQuestionId(),sectionId:Number(sid),x:Math.min(2250,maxX+35),y:firstY,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
            questions.push(q);
            selectedQuestionId=q.id;
            selectedSectionId=Number(sid);
            render();
            return q;
        };
        addQuestion=window.addQuestion;
    }

    // Avoid changing an already working visual arrangement until the next explicit edit.
})();

/* ================= v78 — stable section placement + reliable routing graph ================= */
(function(){
    const QW=285, DEFAULT_CARD_H=205, SECTION_SIDE=36, SECTION_TOP=64, SECTION_BOTTOM=12, SECTION_GAP=48;
    const n=v=>Number(v)||0;

    function modelSectionBottom(s){
        const qs=questions.filter(q=>n(q.sectionId)===n(s.id));
        if(qs.length){
            return Math.max(...qs.map(q=>n(q.y)+DEFAULT_CARD_H))+SECTION_BOTTOM;
        }
        return Number.isFinite(Number(s.__canvasAnchorY)) ? n(s.__canvasAnchorY)+205 : 120+205;
    }
    function nextSectionAnchor(excludeId){
        const existing=sections.filter(s=>n(s.id)!==n(excludeId));
        let bottom=60;
        existing.forEach(s=>{ bottom=Math.max(bottom,modelSectionBottom(s)); });
        return {x:80,y:bottom+SECTION_GAP};
    }

    const previousAddSection=window.addSection;
    if(typeof previousAddSection==='function'){
        window.addSection=function(title){
            const sec=previousAddSection(title);
            if(!sec)return sec;
            const a=nextSectionAnchor(sec.id);
            sec.__canvasAnchorX=a.x;
            sec.__canvasAnchorY=a.y;
            selectedSectionId=n(sec.id);
            selectedQuestionId=null;
            render();
            return sec;
        };
    }

    const previousAddQuestion=window.addQuestion;
    window.addQuestion=function(sectionId){
        let sid=n(sectionId||selectedSectionId||sections[0]?.id);
        if(!sid){
            const sec=window.addSection?.('Основной раздел');
            sid=sec?n(sec.id):0;
        }
        if(!sid)return null;
        const section=sections.find(s=>n(s.id)===sid);if(!section)return null;
        const same=questions.filter(q=>n(q.sectionId)===sid);
        let pos;
        if(!same.length){
            if(Number.isFinite(Number(section.__canvasAnchorY))){
                pos={x:n(section.__canvasAnchorX||80)+SECTION_SIDE,y:n(section.__canvasAnchorY)+SECTION_TOP};
            }else if(typeof previousAddQuestion==='function'){
                // Legacy/old sections: keep the old placement logic only when no anchor exists.
                const old=previousAddQuestion(sid);
                return old;
            }else{
                pos={x:116,y:124};
            }
        }else{
            const firstY=Math.min(...same.map(q=>n(q.y)));
            const lastX=Math.max(...same.map(q=>n(q.x)+QW));
            pos={x:lastX+35,y:firstY};
        }
        const q={id:allocateQuestionId(),sectionId:sid,x:pos.x,y:pos.y,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
        questions.push(q);
        selectedQuestionId=q.id;selectedSectionId=sid;
        render();
        return q;
    };
    window.addQuestionToActiveSection=function(){
        const sid=n(selectedSectionId||sections[0]?.id);
        return window.addQuestion(sid);
    };

    // Empty sections use their persistent vertical anchor. This does not touch the
    // established frame calculation for non-empty sections.
    const previousRenderNodes=window.renderNodes;
    window.renderNodes=function(){
        if(typeof previousRenderNodes==='function')previousRenderNodes();
        const stage=document.getElementById('canvasStage');if(!stage)return;
        sections.forEach((s,i)=>{
            const qs=questions.filter(q=>n(q.sectionId)===n(s.id));
            if(qs.length)return;
            const block=stage.querySelector(`.section-canvas-block[data-section-id="${s.id}"]`);
            if(!block)return;
            if(Number.isFinite(Number(s.__canvasAnchorY))){
                block.style.left=n(s.__canvasAnchorX||80)+'px';
                block.style.top=n(s.__canvasAnchorY)+'px';
                block.style.width=(block.offsetWidth||357)+'px';
                block.style.height=(block.offsetHeight||205)+'px';
            }
        });
    };

    /* Reliable cycle detection used by the drag-connection UX.  It includes:
       - explicit normal routes,
       - conditional branches,
       - implicit sequential continuation inside a section,
       - continuation to the first question of the next section when appropriate.
    */
    function optionCount(q){
        if(!q)return 0;
        if(q.type==='single'||q.type==='multiple')return Math.max(1,q.options?.length||0);
        if(q.type==='yesno')return 2;
        return 1;
    }
    function routeRules(rs,qid){return rs.filter(r=>n(r.from)===n(qid)&&!r.generatedSectionSequence);}
    function shouldAutoContinue(q,rs){
        if(!q)return false;
        const outs=routeRules(rs,q.id).filter(r=>r.kind!=='condition');
        const cond=routeRules(rs,q.id).filter(r=>r.kind==='condition');
        if(cond.length>=2)return false;
        if(outs.some(r=>r.isFromTop))return false;
        if(!outs.length)return true;
        const mapped=new Set(outs.filter(r=>!r.isFromTop).map(r=>r.optionIndex!=null?String(r.optionIndex):`a:${r.answer||''}`));
        return mapped.size<Math.max(1,optionCount(q));
    }
    function buildEffectiveEdges(rs){
        const clean=rs.filter(r=>!r.generatedSectionSequence);
        const edges=[];
        clean.forEach(r=>{
            const a=n(r.from),b=n(r.to);if(a&&b)edges.push([a,b]);
        });
        sections.forEach((s,si)=>{
            const qs=questions.filter(q=>n(q.sectionId)===n(s.id));
            for(let i=0;i<qs.length-1;i++){
                if(shouldAutoContinue(qs[i],clean))edges.push([n(qs[i].id),n(qs[i+1].id)]);
            }
            const last=qs[qs.length-1], next=sections[si+1];
            const firstNext=next?questions.filter(q=>n(q.sectionId)===n(next.id))[0]:null;
            if(last&&firstNext&&shouldAutoContinue(last,clean))edges.push([n(last.id),n(firstNext.id)]);
        });
        return edges;
    }
    function effectiveCycle(from,to,rs){
        from=n(from);to=n(to);if(!from||!to)return false;if(from===to)return true;
        const adj=new Map();
        buildEffectiveEdges(Array.isArray(rs)?rs:rules).forEach(([a,b])=>{if(!adj.has(a))adj.set(a,[]);adj.get(a).push(b)});
        const seen=new Set([from]),queue=[from];
        while(queue.length){
            const cur=queue.shift();
            for(const nx of (adj.get(cur)||[])){
                if(nx===to)return true;
                if(!seen.has(nx)){seen.add(nx);queue.push(nx);}
            }
        }
        return false;
    }
    window.effectiveCycle=effectiveCycle;

    // Validate every connection using the same effective graph, including other
    // conditions. This avoids the old false negatives caused by checking only the
    // currently edited port.
    function candidateWithoutPort(from,isTop,optionIndex){
        return rules.filter(r=>{
            if(r.generatedSectionSequence)return false;
            if(n(r.from)!==n(from)||r.kind==='condition')return true;
            if(!!r.isFromTop!==!!isTop)return true;
            return isTop || n(r.optionIndex)!==n(optionIndex);
        });
    }
    const previousSetConditionalLogic=window.setConditionalLogic;
    window.setConditionalLogic=function(from,type,operator,value,trueTo,falseTo,optionIndex=null){
        from=n(from);trueTo=(trueTo===''||trueTo==null)?null:n(trueTo);falseTo=(falseTo===''||falseTo==null)?null:n(falseTo);
        const q=questions.find(x=>n(x.id)===from);if(!q)return;
        const hasOrdinary=rules.some(r=>!r.generatedSectionSequence&&n(r.from)===from&&r.kind!=='condition');
        if(hasOrdinary){showToast('Сначала удалите обычные связи вопроса');return;}
        if([trueTo,falseTo].some(x=>x&&x===from)){showToast('Нельзя направить переход на этот же вопрос');return;}
        const base=rules.filter(r=>!r.generatedSectionSequence && n(r.from)!==from);
        const test=base.slice();
        if(trueTo)test.push({from,to:trueTo,kind:'condition',isFromTop:true});
        if(falseTo)test.push({from,to:falseTo,kind:'condition',isFromTop:true});
        if((trueTo&&effectiveCycle(trueTo,from,test))||(falseTo&&effectiveCycle(falseTo,from,test))){notifyCycle();return;}
        if(typeof previousSetConditionalLogic==='function')return previousSetConditionalLogic(from,type,operator,value,trueTo,falseTo,optionIndex);
    };

    // Rebind the drag-connection cycle helper in the final connection UX.
    const buttons=document.getElementById('canvasStage');
    if(buttons)buttons.dataset.v78routing='1';
})();


