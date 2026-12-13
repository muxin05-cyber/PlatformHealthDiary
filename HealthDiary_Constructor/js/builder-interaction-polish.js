/* HealthDiary module: Builder UX improvements: interaction affordances, undo, zoom and keyboard/UI refinements.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v31 BUILDER POLISH ================= */
(function(){
    // 1) Place newly created questions in a free canvas position.
    const QW=285, QH=205, GAP=25;
    function overlaps(a,b,pad=GAP){
        return !(a.x+a.w+pad<=b.x || b.x+b.w+pad<=a.x || a.y+a.h+pad<=b.y || b.y+b.h+pad<=a.y);
    }
    function findFreeQuestionPosition(sectionId){
        const existing=questions.map(q=>({x:q.x,y:q.y,w:QW,h:QH}));
        const same=questions.filter(q=>q.sectionId===sectionId);
        if(same.length){
            const right=Math.max(...same.map(q=>q.x+QW))+70;
            const preferred={x:right,y:Math.min(...same.map(q=>q.y))};
            if(preferred.x+QW<2350 && !existing.some(r=>overlaps(preferred,r)))return preferred;
        }
        for(let row=0;row<7;row++){
            for(let col=0;col<7;col++){
                const candidate={x:80+col*360,y:90+row*260};
                if(candidate.x+QW>2320||candidate.y+QH>1720)continue;
                if(!existing.some(r=>overlaps(candidate,r)))return candidate;
            }
        }
        const maxY=existing.length?Math.max(...existing.map(r=>r.y+r.h))+90:90;
        return {x:80,y:Math.min(maxY,1700)};
    }

    // Keep a safe gap between section title plaque and the first question.
    function refreshSectionGeometry(sectionId){
        const s=sections.find(x=>x.id===Number(sectionId));
        if(!s)return;
        const qs=questions.filter(q=>q.sectionId===s.id);
        const block=document.querySelector(`.section-canvas-block[data-section-id="${s.id}"]`);
        if(!block||!qs.length)return;
        const minX=Math.min(...qs.map(q=>q.x)), maxX=Math.max(...qs.map(q=>q.x+QW));
        const minY=Math.min(...qs.map(q=>q.y)), maxY=Math.max(...qs.map(q=>q.y+145));
        block.style.left=Math.max(10,minX-55)+'px';
        block.style.top=Math.max(28,minY-70)+'px';
        block.style.width=Math.max(350,maxX-minX+110)+'px';
        block.style.height=Math.max(220,maxY-minY+82)+'px';
        const label=block.querySelector('.section-canvas-label');
        if(label){label.style.left='14px';label.style.top='13px';}
    }

    // Override addQuestion without touching existing question editing logic.
    const oldAddQuestion=window.addQuestion;
    window.addQuestion=function(sectionId){
        const sid=sectionId||selectedSectionId||sections[0]?.id;
        if(!sid){ window.addSection?.(); return window.addQuestion(); }
        const pos=findFreeQuestionPosition(Number(sid));
        const q={id:allocateQuestionId(),sectionId:Number(sid),x:pos.x,y:pos.y,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
        questions.push(q);selectedQuestionId=q.id;selectedSectionId=Number(sid);render();
        return q;
    };

    // Ensure section creation never reuses an occupied area; the first question
    // added to the new section will be placed by findFreeQuestionPosition().
    const oldAddSection=window.addSection;
    window.addSection=function(title){
        const section=oldAddSection(title);
        return section;
    };

    // 2) Drag an entire section together with all its questions.
    let sectionDragging=null;
    function startSectionDrag(e){
        if(e.target.closest('.section-connect-port,.section-input-port'))return;
        const block=e.currentTarget;
        const sid=Number(block.dataset.sectionId);
        if(!sid)return;
        const r=getStageRect();
        const x=(e.clientX-r.left)/zoom, y=(e.clientY-r.top)/zoom;
        const qs=questions.filter(q=>q.sectionId===sid);
        if(!qs.length)return;
        selectedSectionId=sid;
        selectedQuestionId=null;
        sectionDragging={sid,startX:x,startY:y,items:qs.map(q=>({id:q.id,x:q.x,y:q.y}))};
        document.addEventListener('mousemove',dragSectionMove);
        document.addEventListener('mouseup',endSectionDrag);
        document.addEventListener('touchmove',dragSectionTouchMove,{passive:false});
        document.addEventListener('touchend',endSectionDrag);
        e.preventDefault();
        e.stopPropagation();
    }
    // v57-compatible bridge: the final section renderer (v66/v67) lives in a
    // separate IIFE, so expose the same handler through window instead of
    // referring to a block-scoped function that is not visible there.
    window.startSectionDrag = startSectionDrag;
    function dragSectionMove(e){
        if(!sectionDragging)return;
        const r=getStageRect();
        const x=(e.clientX-r.left)/zoom, y=(e.clientY-r.top)/zoom;
        const dx=x-sectionDragging.startX,dy=y-sectionDragging.startY;
        sectionDragging.items.forEach(item=>{
            const q=questions.find(x=>x.id===item.id);if(!q)return;
            q.x=Math.max(18,Math.min(2250,item.x+dx));
            q.y=Math.max(82,Math.min(1660,item.y+dy));
            const node=document.querySelector(`.node[data-id="${q.id}"]`);
            if(node){node.style.left=q.x+'px';node.style.top=q.y+'px';}
        });
        refreshSectionGeometry(sectionDragging.sid);
        scheduleSvg();
    }
    function dragSectionTouchMove(e){
        if(!sectionDragging||!e.touches.length)return;
        e.preventDefault();
        dragSectionMove({clientX:e.touches[0].clientX,clientY:e.touches[0].clientY});
    }
    function endSectionDrag(){
        sectionDragging=null;
        document.removeEventListener('mousemove',dragSectionMove);
        document.removeEventListener('mouseup',endSectionDrag);
        document.removeEventListener('touchmove',dragSectionTouchMove);
        document.removeEventListener('touchend',endSectionDrag);
        renderSvg();
    }

    // Attach section dragging after the normal section renderer has finished.
    const oldRenderNodes=window.renderNodes||renderNodes;
    window.renderNodes=function(){
        oldRenderNodes();
        document.querySelectorAll('.section-canvas-block').forEach(block=>{
            block.onmousedown=window.startSectionDrag;
            block.ontouchstart=function(e){
                if(e.touches.length!==1)return;
                const t=e.touches[0];
                window.startSectionDrag({target:e.target,currentTarget:block,clientX:t.clientX,clientY:t.clientY,preventDefault:()=>e.preventDefault(),stopPropagation:()=>e.stopPropagation()});
            };
            const sid=Number(block.dataset.sectionId);
            refreshSectionGeometry(sid);
        });
    };

    // 3) Touch / trackpad pinch zoom inside the canvas.
    let pinch=null;
    function distance(a,b){return Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY)}
    const bindCanvasGestures=()=>{
        const wrap=document.getElementById('canvasWrapper');
        if(!wrap||wrap.dataset.gesturesBound)return;
        wrap.dataset.gesturesBound='1';
        wrap.addEventListener('wheel',e=>{
            if(!e.ctrlKey)return;
            e.preventDefault();
            changeZoom(e.deltaY<0?.08:-.08);
        },{passive:false});
        wrap.addEventListener('touchstart',e=>{
            if(e.touches.length===2){
                pinch={distance:distance(e.touches[0],e.touches[1]),zoom};
            }
        },{passive:true});
        wrap.addEventListener('touchmove',e=>{
            if(e.touches.length!==2||!pinch)return;
            e.preventDefault();
            const d=distance(e.touches[0],e.touches[1]);
            const next=Math.max((typeof HD_BUILDER_MIN_ZOOM==='number'?HD_BUILDER_MIN_ZOOM:.4),Math.min((typeof HD_BUILDER_MAX_ZOOM==='number'?HD_BUILDER_MAX_ZOOM:1.6),pinch.zoom*(d/pinch.distance)));
            zoom=+next.toFixed(2);applyZoom();
        },{passive:false});
        wrap.addEventListener('touchend',e=>{if(e.touches.length<2)pinch=null},{passive:true});
    };
    document.addEventListener('DOMContentLoaded',bindCanvasGestures);
    setTimeout(bindCanvasGestures,0);

    // Make the new renderer/geometry active everywhere after this patch.
    const oldUpdateSectionBounds=window.updateSectionBounds||updateSectionBounds;
    window.updateSectionBounds=function(sectionId){refreshSectionGeometry(sectionId);};
    setTimeout(()=>{if(typeof render==='function' && document.getElementById('builderScreen'))render();bindCanvasGestures();},0);
})();

/* ================= v62 — explicit section context for question creation ================= */
(function(){
    const previousAddSection=window.addSection || (typeof addSection==='function' ? addSection : null);
    if(typeof previousAddSection==='function'){
        window.addSection=function(title){
            const section=previousAddSection(title);
            if(section){
                selectedSectionId=Number(section.id);
                selectedQuestionId=null;
                render();
            }
            return section;
        };
    }

    // The top "＋ Вопрос" button must always use the currently selected section.
    const bindSectionCreation=()=>{
        const topQuestion=document.querySelector('.structure-actions button:nth-child(2)');
        if(topQuestion && topQuestion.dataset.v62bound!=='1'){
            topQuestion.dataset.v62bound='1';
            topQuestion.setAttribute('onclick','window.addQuestionToActiveSection()');
        }
        document.querySelectorAll('.section-add-question').forEach(btn=>{
            if(btn.dataset.v62bound==='1')return;
            btn.dataset.v62bound='1';
            // Keep the per-section button authoritative even if another question is selected.
            const originalSectionId=btn.closest('.structure-section')?.querySelector('.section-head input')?.dataset.sectionId;
            if(originalSectionId){
                btn.onclick=()=>window.addQuestion(Number(originalSectionId));
            }
        });
    };
    document.addEventListener('DOMContentLoaded',bindSectionCreation);
    setTimeout(bindSectionCreation,0);

    // Repair any legacy/invalid question section reference before rendering.
    const repairQuestionSections=()=>{
        if(!Array.isArray(questions)||!Array.isArray(sections)||!sections.length)return;
        const valid=new Set(sections.map(s=>Number(s.id)));
        questions.forEach(q=>{
            const sid=Number(q.sectionId);
            if(!valid.has(sid)){
                const fallback=Number(selectedSectionId);
                q.sectionId=valid.has(fallback)?fallback:Number(sections[0].id);
            }
        });
    };
    const oldRender=window.render||render;
    window.render=function(){repairQuestionSections();return oldRender();};
})();


/* ================= v33 BUILDER / NAVIGATION FIXES ================= */
(function(){
    // Use a shared geometry model so new questions avoid existing sections as well as questions.
    const QW=285, QH=205, GAP=25;
    function rectOverlap(a,b,pad=GAP){
        return !(a.x+a.w+pad<=b.x || b.x+b.w+pad<=a.x || a.y+a.h+pad<=b.y || b.y+b.h+pad<=a.y);
    }
    function sectionRect(s){
        const qs=questions.filter(q=>q.sectionId===s.id);
        if(!qs.length)return null;
        const minX=Math.min(...qs.map(q=>q.x));
        const maxX=Math.max(...qs.map(q=>q.x+QW));
        const minY=Math.min(...qs.map(q=>q.y));
        const maxY=Math.max(...qs.map(q=>q.y+QH));
        return {x:Math.max(0,minX-34),y:Math.max(0,minY-105),w:Math.max(350,maxX-minX+68),h:Math.max(250,maxY-minY+140)};
    }
    function freePosition(sectionId){
        const otherSections=sections.filter(s=>s.id!==Number(sectionId)).map(sectionRect).filter(Boolean);
        const occupied=questions.map(q=>({x:q.x,y:q.y,w:QW,h:QH}));
        const candidates=[];
        for(let row=0;row<9;row++)for(let col=0;col<8;col++)candidates.push({x:80+col*320,y:125+row*337.5});
        const same=questions.filter(q=>q.sectionId===Number(sectionId));
        if(same.length){
            const p={x:Math.max(...same.map(q=>q.x+QW))+35,y:Math.min(...same.map(q=>q.y))};
            candidates.unshift(p);
        }
        for(const c of candidates){
            const r={x:c.x,y:c.y,w:QW,h:QH};
            if(r.x+QW>2320||r.y+QH>1700)continue;
            if(occupied.some(o=>rectOverlap(r,o)))continue;
            if(otherSections.some(o=>rectOverlap(r,o,35)))continue;
            return c;
        }
        return {x:80,y:Math.min(1650,125+occupied.length*245)};
    }

    // Final add-question override: always bind the new card to the requested
    // section (or the currently selected section) and repair invalid section ids.
    function resolveActiveSectionId(requested){
        const preferred=Number(requested);
        if(preferred && sections.some(s=>Number(s.id)===preferred))return preferred;
        const active=Number(selectedSectionId);
        if(active && sections.some(s=>Number(s.id)===active))return active;
        return sections[0] ? Number(sections[0].id) : null;
    }
    function ensureQuestionSection(q,sid){
        const normalized=resolveActiveSectionId(sid);
        if(normalized) q.sectionId=normalized;
        return normalized;
    }
    window.addQuestion=function(sectionId){
        let sid=resolveActiveSectionId(sectionId);
        if(!sid){
            const created=window.addSection?.();
            sid=resolveActiveSectionId(created?.id);
        }
        if(!sid){showToast('Сначала создайте раздел');return null;}
        const pos=freePosition(Number(sid));
        const q={id:allocateQuestionId(),sectionId:Number(sid),x:pos.x,y:pos.y,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
        ensureQuestionSection(q,sid);
        questions.push(q);
        selectedQuestionId=q.id;
        selectedSectionId=Number(q.sectionId);
        render();
        return q;
    };
    window.addQuestionToActiveSection=function(){
        const sid=resolveActiveSectionId();
        return window.addQuestion(sid);
    };

    function applySectionGeometry(block,sid){
        const s=sections.find(x=>x.id===Number(sid));
        const qs=questions.filter(q=>q.sectionId===Number(sid));
        if(!block||!s||!qs.length)return;
        const minX=Math.min(...qs.map(q=>q.x)),maxX=Math.max(...qs.map(q=>q.x+QW));
        const minY=Math.min(...qs.map(q=>q.y)),maxY=Math.max(...qs.map(q=>q.y+QH));
        // Keep a generous horizontal breathing room around cards, but only a tiny gap below the lowest card.
        const sidePad=36;
        const topPad=64;
        const bottomPad=2;
        block.style.left=Math.max(10,minX-sidePad)+'px';
        block.style.top=Math.max(10,minY-topPad)+'px';
        block.style.width=Math.max(320,maxX-minX+sidePad*2)+'px';
        block.style.height=Math.max(170,maxY-minY+topPad+bottomPad)+'px';
        const label=block.querySelector('.section-canvas-label');
        if(label){label.style.left='14px';label.style.top='10px';}
    }

    const previousRenderNodes=window.renderNodes;
    window.renderNodes=function(){
        previousRenderNodes?.();
        document.querySelectorAll('.section-canvas-block').forEach(block=>applySectionGeometry(block,Number(block.dataset.sectionId)));
    };

    window.updateSectionBounds=function(sectionId){
        const block=document.querySelector(`.section-canvas-block[data-section-id="${sectionId}"]`);
        if(block)applySectionGeometry(block,Number(sectionId));
    };

    // Make pinch/trackpad zoom work without hijacking ordinary canvas scrolling.
    const bindExtraZoom=()=>{
        const wrap=document.getElementById('canvasWrapper');
        if(!wrap||wrap.dataset.v33zoom)return;
        wrap.dataset.v33zoom='1';
        wrap.addEventListener('wheel',e=>{
            if(!(e.ctrlKey||e.metaKey))return;
            e.preventDefault();
            const delta=e.deltaY<0?.07:-.07;
            changeZoom(delta);
        },{passive:false});
    };
    document.addEventListener('DOMContentLoaded',bindExtraZoom);
    setTimeout(bindExtraZoom,50);
})();


/* ================= v36 CANVAS NAVIGATION ================= */
(function(){
    function bindCanvasNavigation(){
        const wrap=document.getElementById('canvasWrapper');
        if(!wrap||wrap.dataset.v36nav)return;
        wrap.dataset.v36nav='1';
        let pan=null;
        const blankTarget=e=>{
            const t=e.target;
            return t===wrap || t.id==='canvasStage' || t.id==='svgLayer';
        };
        wrap.addEventListener('mousedown',e=>{
            if(e.button!==0 || !blankTarget(e))return;
            pan={x:e.clientX,y:e.clientY,left:wrap.scrollLeft,top:wrap.scrollTop};
            wrap.classList.add('canvas-panning');
            e.preventDefault();
        });
        document.addEventListener('mousemove',e=>{
            if(!pan)return;
            wrap.scrollLeft=pan.left-(e.clientX-pan.x);
            wrap.scrollTop=pan.top-(e.clientY-pan.y);
        });
        document.addEventListener('mouseup',()=>{if(pan){pan=null;wrap.classList.remove('canvas-panning')}});
        wrap.addEventListener('mouseleave',()=>{});
        wrap.addEventListener('wheel',e=>{
            // Ordinary wheel controls graph zoom. Holding Shift keeps native horizontal scrolling available.
            if(e.shiftKey)return;
            e.preventDefault();
            const before=zoom;
            const delta=e.deltaY<0?.08:-.08;
            const next=Math.max((typeof HD_BUILDER_MIN_ZOOM==='number'?HD_BUILDER_MIN_ZOOM:.4),Math.min((typeof HD_BUILDER_MAX_ZOOM==='number'?HD_BUILDER_MAX_ZOOM:1.6),+(before+delta).toFixed(2)));
            if(next===before)return;
            const rect=wrap.getBoundingClientRect();
            const mx=e.clientX-rect.left, my=e.clientY-rect.top;
            const canvasX=(wrap.scrollLeft+mx)/before, canvasY=(wrap.scrollTop+my)/before;
            zoom=next;applyZoom();
            wrap.scrollLeft=Math.max(0,canvasX*next-mx);
            wrap.scrollTop=Math.max(0,canvasY*next-my);
        },{passive:false});
    }
    document.addEventListener('DOMContentLoaded',bindCanvasNavigation);
    setTimeout(bindCanvasNavigation,120);
})();


/* ================= v35 UX polish: undo + safer editing ================= */
let builderHistory=[];
let historyCaptureLock=false;
function builderStateSnapshot(){return JSON.stringify({questions,sections,rules,selectedQuestionId,selectedSectionId,zoom,gridEnabled,surveyMeta});}
function captureBuilderHistory(){
    if(historyCaptureLock || document.body?.dataset?.page!=='builder') return;
    const snap=builderStateSnapshot();
    const last=builderHistory[builderHistory.length-1];
    if(last===snap)return;
    builderHistory.push(snap);
    if(builderHistory.length>40)builderHistory.shift();
}
function undoLastAction(){
    if(!builderHistory.length){showToast('Отменять пока нечего');return}
    const current=builderStateSnapshot();
    let snap=null;
    while(builderHistory.length){
        const candidate=builderHistory.pop();
        if(candidate!==current){snap=candidate;break;}
    }
    if(!snap){showToast('Отменять пока нечего');return}
    historyCaptureLock=true;
    try{
        const data=JSON.parse(snap);
        questions=data.questions||[];sections=data.sections||[];rules=data.rules||[];
        selectedQuestionId=data.selectedQuestionId??null;selectedSectionId=data.selectedSectionId??null;
        zoom=data.zoom??1;gridEnabled=data.gridEnabled!==false;surveyMeta=data.surveyMeta||surveyMeta;
        nextQId=Math.max(1,Number(surveyMeta?.nextQuestionId)||1,...questions.map(q=>(+q.id||0)+1));surveyMeta.nextQuestionId=nextQId;
        nextSId=Math.max(0,...sections.map(s=>+s.id||0))+1;
        nextRId=Math.max(0,...rules.map(r=>+r.id||0))+1;
        render();applyZoom();
    }finally{historyCaptureLock=false}
    showToast('Последнее действие отменено');
}
function initBuilderHistory(){
    if(document.body?.dataset?.page!=='builder' || document.body.dataset.historyBound)return;
    if(!builderHistory.length) builderHistory.push(builderStateSnapshot());
    document.body.dataset.historyBound='1';
    // Capture the state before a user action. Focus captures a whole text-edit session once;
    // pointer/click/change captures structural actions before their inline handlers run.
    document.addEventListener('focusin',e=>{
        if(e.target.matches('#properties input,#properties textarea,#properties select,.section-title-wrap input'))captureBuilderHistory();
    },true);
    document.addEventListener('mousedown',e=>{
        if(e.target.closest('#properties button,#properties select,.structure-actions button,.section-more,.section-add-question,.collapse-btn,.port-dot,.port-out-top,.port-in,.section-connect-port,.section-input-port,.header-action,.canvas-tool'))captureBuilderHistory();
        if(e.target.closest('.node') && !e.target.closest('.port-dot,.port-out-top,.port-in'))captureBuilderHistory();
    },true);
    document.addEventListener('change',e=>{
        if(e.target.matches('#properties input,#properties textarea,#properties select,.section-title-wrap input'))captureBuilderHistory();
    },true);
    document.addEventListener('keydown',e=>{
        if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='z'&&!e.shiftKey){
            if(document.body?.dataset?.page==='builder'){e.preventDefault();undoLastAction();}
        }
    });
}
document.addEventListener('DOMContentLoaded',initBuilderHistory);
setTimeout(initBuilderHistory,100);

// v37 — profile navigation helpers
function renderProfileIdentity(){
    const name=document.getElementById('profileIdentityName');
    const role=document.getElementById('profileIdentityRole');
    if(!name||!role)return;
    const full=[creatorProfile.firstName,creatorProfile.lastName].filter(Boolean).join(' ').trim();
    name.textContent=full||'Ваш профиль';
    role.textContent=creatorProfile.position||creatorProfile.profession||'Добавьте имя и профессиональную информацию';
}

function focusProfileSection(section){
    const allowed=['personal','work','about'];
    if(!allowed.includes(section)) section='personal';
    document.querySelectorAll('[data-profile-pane]').forEach(p=>{
        p.classList.toggle('active',p.dataset.profilePane===section);
    });
    document.querySelectorAll('.profile-menu-item').forEach(b=>b.classList.remove('active'));
    const map={personal:0,work:1,about:2};
    const buttons=document.querySelectorAll('.profile-menu-item');
    if(buttons[map[section]]) buttons[map[section]].classList.add('active');
    const area=document.getElementById('profileScrollArea');
    if(area) area.scrollTop=0;
}


/* ================= v40 behavior fixes ================= */
function saveSurveyDraftV40(){
    if(!surveyMeta.title){showToast('Сначала создайте опрос');return false}
    const id=currentSurveyId||uid();
    surveyMeta.nextQuestionId=Math.max(Number(surveyMeta.nextQuestionId)||1,Number(nextQId)||1,...questions.map(q=>(Number(q.id)||0)+1));nextQId=surveyMeta.nextQuestionId;
    const existing=surveys.find(s=>s.id===id);
    /* v249: копии нормализуются одинаково для localStorage, восстановления и
       серверного payload — в адаптивном режиме баллы вариантов становятся
       целыми, в обычном определение не меняется. v272: порог повторного
       прохождения у вопроса здесь не пишется — он задаётся в расписании. */
    const metaCopy=JSON.parse(JSON.stringify(surveyMeta));
    const questionCopy=JSON.parse(JSON.stringify(questions));
    if(typeof hdNormalizeRepeatThresholds==='function')hdNormalizeRepeatThresholds(metaCopy,questionCopy);
    const survey={id,meta:metaCopy,sections:JSON.parse(JSON.stringify(sections)),questions:questionCopy,rules:JSON.parse(JSON.stringify(rules)),status:existing?.status||'draft',updatedAt:'Только что'};
    const idx=surveys.findIndex(s=>s.id===id);const next=surveys.slice();if(idx>=0)next[idx]=survey;else next.unshift(survey);
    if(!commitSurveyCollection(next))return false;currentSurveyId=id;try{localStorage.setItem('healthdiary_builder_recovery_v120',JSON.stringify({version:1,currentSurveyId:id,surveyMeta:metaCopy,questions:questionCopy,sections:JSON.parse(JSON.stringify(sections)),rules:JSON.parse(JSON.stringify(rules)),savedAt:Date.now()}));}catch (e) { console.warn('[hd] подавленное исключение', e); }try{sessionStorage.setItem('healthdiary_current_builder_survey_id',id)}catch (e) { console.warn('[hd] подавленное исключение', e); }showToast('Черновик сохранён');return true;
}
function openAccessSettings(mode){
    const modal=document.getElementById('accessSettingsModal');if(!modal)return;
    modal.dataset.mode=mode||'publish';
    const heading=modal.querySelector('.access-settings-head h2');
    const lead=modal.querySelector('.access-settings-head p');
    const action=modal.querySelector('.access-settings-actions .access-publish');
    document.querySelectorAll('.access-option').forEach(b=>b.classList.toggle('active',b.dataset.access===hdNormalizeAccessLevel(surveyMeta.access)));
    if((mode||'publish')==='draft'){
        if(heading)heading.textContent='Доступность опроса';
        if(lead)lead.textContent='Измените доступность и сохраните её в черновике. Публикация выполняется отдельно.';
        if(action){action.innerHTML='Сохранить доступ <span>✓</span>';action.onclick=saveAccessSettings;}
    }else{
        if(heading)heading.textContent='Настройки доступа';
        if(lead)lead.textContent='Выберите, кто увидит этот опрос после публикации.';
        if(action){action.innerHTML='Опубликовать опрос <span>→</span>';action.onclick=confirmPublishSurvey;}
    }
    modal.classList.add('open');modal.setAttribute('aria-hidden','false');
}
function saveAccessSettings(){
    surveyMeta.access=hdNormalizeAccessLevel(document.querySelector('.access-option.active')?.dataset.access||surveyMeta.access);
    closeAccessSettings();
    if(typeof window.saveSurvey==='function')window.saveSurvey();
    showToast('Доступность сохранена в черновике');
}
function closeAccessSettings(){const modal=document.getElementById('accessSettingsModal');if(!modal)return;modal.classList.remove('open');modal.setAttribute('aria-hidden','true')}
function selectAccessOption(btn){
    document.querySelectorAll('.access-option').forEach(b=>b.classList.remove('active'));btn.classList.add('active');surveyMeta.access=hdNormalizeAccessLevel(btn.dataset.access);
}
/* v193: баллы — до предупреждения о публикации. Если подсчёт не настроен
   (state=missing) или настроен с ошибками (state=invalid), открываем панель
   «Подсчёт баллов» и не показываем диалог доступа. Отключённые баллы
   (enabled:false) и корректная конфигурация идут прежним сценарием.
   Возвращает true, когда публикация может продолжаться. */
function ensureScoringReadyForPublish(){
    const state=scoringSetupState(surveyMeta,questions);
    if(state.state!=='missing'&&state.state!=='invalid'&&state.state!=='unavailable')return true;
    closeAccessSettings();
    if(state.issues.length&&typeof window.openScoring104==='function'){
        window.openScoring104();
        const panel=document.getElementById('scorePanel104');
        const dialog=(panel&&(panel.querySelector('.v110-modal')||panel))||null;
        if(dialog){
            dialog.setAttribute('tabindex','-1');
            try{dialog.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
        const result=document.getElementById('hd119-validation-result');
        if(result)setTimeout(()=>result.scrollIntoView({behavior:'smooth',block:'nearest'}),30);
    }
    showToast(state.message);
    return false;
}
function confirmPublishSurvey(){
    if(!surveyMeta.title){showToast('Сначала создайте опрос');return}
    if(!questions.length){showToast('Добавьте хотя бы один вопрос перед публикацией');return}
    if(!ensureScoringReadyForPublish())return;
    surveyMeta.access=hdNormalizeAccessLevel(document.querySelector('.access-option.active')?.dataset.access||surveyMeta.access);
    surveyMeta.nextQuestionId=Math.max(Number(surveyMeta.nextQuestionId)||1,Number(nextQId)||1,...questions.map(q=>(Number(q.id)||0)+1));nextQId=surveyMeta.nextQuestionId;
    const id=currentSurveyId||uid();
    /* v249: та же нормализация, что при «Сохранить» (v272: без порогов
       повторного прохождения у вопросов). */
    const metaCopy=JSON.parse(JSON.stringify(surveyMeta));
    const questionCopy=JSON.parse(JSON.stringify(questions));
    if(typeof hdNormalizeRepeatThresholds==='function')hdNormalizeRepeatThresholds(metaCopy,questionCopy);
    const survey={id,meta:metaCopy,sections:JSON.parse(JSON.stringify(sections)),questions:questionCopy,rules:JSON.parse(JSON.stringify(rules)),status:'active',updatedAt:'Только что'};
    const idx=surveys.findIndex(s=>s.id===id);const next=surveys.slice();if(idx>=0)next[idx]=survey;else next.unshift(survey);
    if(!commitSurveyCollection(next))return;
    currentSurveyId=id;try{sessionStorage.setItem('healthdiary_current_builder_survey_id',id)}catch (e) { console.warn('[hd] подавленное исключение', e); }closeAccessSettings();showToast('Опрос опубликован');
    setTimeout(()=>{if(typeof renderDashboard==='function')renderDashboard()},450);
}
saveSurvey=saveSurveyDraftV40;
publishSurvey=function(){
    if(!surveyMeta.title){showToast('Сначала создайте опрос');return}
    if(!questions.length){showToast('Добавьте хотя бы один вопрос перед публикацией');return}
    if(!ensureScoringReadyForPublish())return;
    openAccessSettings();
};

// Keep the creation page at the top every time it becomes active.
const __openCreateScreenV40=openCreateScreen;
openCreateScreen=function(){__openCreateScreenV40();requestAnimationFrame(()=>{const screen=document.getElementById('startScreen');if(screen)screen.scrollTop=0;window.scrollTo({top:0,left:0,behavior:'instant'})})};

// Close the access settings overlay when clicking outside it.
document.addEventListener('click',e=>{const m=document.getElementById('accessSettingsModal');if(m&&e.target===m)closeAccessSettings()});


/* ================= v43 — builder interaction polish ================= */
(function(){
    const _renderNodesV43=renderNodes;
    renderNodes=function(){
        _renderNodesV43();
        document.querySelectorAll('.section-canvas-block').forEach(block=>{
            block.classList.toggle('selected-section',Number(block.dataset.sectionId)===Number(selectedSectionId));
        });
        document.querySelectorAll('.section-canvas-label').forEach(label=>{
            const block=label.previousElementSibling;
            if(block && block.classList.contains('section-canvas-block')) label.classList.toggle('selected-section-label',block.classList.contains('selected-section'));
        });
    };
    const _toggleGridV43=toggleGrid;
    toggleGrid=function(){
        _toggleGridV43();
        const b=document.getElementById('gridToggle');
        if(b)b.classList.toggle('active',gridEnabled);
        const fs=document.getElementById('fullscreenTools');
        if(fs)fs.classList.toggle('grid-enabled',gridEnabled);
    };
})();

/* ================= v53 — exact section bottom gap ================= */
(function(){
    const HORIZONTAL_PAD = 36;   // keep the existing left/right spacing
    const TOP_PAD = 64;          // keep the existing top spacing
    const BOTTOM_GAP = 12;      // double the v57 visible bottom gap

    function tightenSectionGeometry(block, sid){
        const qs = questions.filter(q => q.sectionId === Number(sid));
        if(!block || !qs.length) return;

        const nodes = qs.map(q => document.querySelector(`.node[data-id="${q.id}"]`)).filter(Boolean);
        if(!nodes.length) return;

        const minX = Math.min(...nodes.map(n => n.offsetLeft));
        const maxX = Math.max(...nodes.map(n => n.offsetLeft + n.offsetWidth));
        const minY = Math.min(...nodes.map(n => n.offsetTop));
        const maxY = Math.max(...nodes.map(n => n.offsetTop + n.offsetHeight));

        block.style.left = Math.max(10, minX - HORIZONTAL_PAD) + 'px';
        block.style.top = Math.max(10, minY - TOP_PAD) + 'px';
        block.style.width = Math.max(320, maxX - minX + HORIZONTAL_PAD * 2) + 'px';
        block.style.height = Math.max(170, maxY - minY + TOP_PAD + BOTTOM_GAP) + 'px';

        const label = block.querySelector('.section-canvas-label');
        if(label){
            label.style.left = '14px';
            label.style.top = '10px';
        }
    }

    const originalRenderNodes = renderNodes;
    renderNodes = function(){
        originalRenderNodes();
        document.querySelectorAll('.section-canvas-block').forEach(block => {
            tightenSectionGeometry(block, Number(block.dataset.sectionId));
        });
    };

    window.updateSectionBounds = function(sectionId){
        const block = document.querySelector(`.section-canvas-block[data-section-id="${sectionId}"]`);
        if(block) tightenSectionGeometry(block, Number(sectionId));
    };

    requestAnimationFrame(()=>{
        document.querySelectorAll('.section-canvas-block').forEach(block => {
            tightenSectionGeometry(block, Number(block.dataset.sectionId));
        });
    });
})();

/* ================= v58 — fullscreen tools, save feedback and precise spacing ================= */
(function(){
    const _saveSurveyV58 = window.saveSurvey;
    window.saveSurvey = function(){
        const beforeFullscreen = document.getElementById('builderScreen')?.classList.contains('builder-fullscreen');
        const ok = typeof saveSurveyDraftV40 === 'function' ? saveSurveyDraftV40() : _saveSurveyV58?.();
        if(ok !== false && beforeFullscreen){
            const toast = document.getElementById('toast');
            if(toast){
                toast.textContent = 'Черновик сохранён';
                toast.classList.add('show');
                clearTimeout(window.__toastTimer);
                window.__toastTimer=setTimeout(()=>toast.classList.remove('show'),2400);
            }
        }
        return ok;
    };

    window.builderActionWidgets = function(){
        return `<div class="fullscreen-tools-head">
            <button type="button" class="fullscreen-tools-toggle" onclick="event.stopPropagation();toggleFullscreenToolLabels()" title="Показать подписи" aria-label="Показать подписи"><span class="toggle-icon">☰</span></button>
            <button type="button" class="fullscreen-exit" onclick="event.stopPropagation();toggleBuilderFullscreen()" title="Свернуть полноэкранный режим" aria-label="Свернуть полноэкранный режим">↙</button>
        </div>
        <button type="button" class="fullscreen-tool undo-tool" onclick="event.stopPropagation();undoLastAction()" title="Отменить"><span class="tool-icon">↶</span><span class="tool-label">Отменить</span></button>
        <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();makeSequential()" title="Последовательно"><span class="tool-icon">→</span><span class="tool-label">Последовательно</span></button>
        <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();hdAutoArrangeQuestions()" title="Автораскладка вопросов"><span class="tool-icon">✣</span><span class="tool-label">Автораскладка</span></button>
        <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();preview()" title="Предпросмотр"><span class="tool-icon">◉</span><span class="tool-label">Предпросмотр</span></button>
        <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();toggleGrid()" title="Сетка"><span class="tool-icon">⊞</span><span class="tool-label">Сетка</span></button>
        <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();resetZoom()" title="Масштаб: сброс к 67%"><span class="tool-icon zoom-only-label">67%</span></button>
        <button type="button" class="fullscreen-tool save-tool" onclick="event.stopPropagation();saveSurvey()" title="Сохранить черновик"><span class="tool-icon floppy-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 3.5h11.8L20.5 7v13.5H5z" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"/><path d="M8 3.5v6h8v-6M8.5 20.5v-5h7v5" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"/><path d="M17.5 4.5h1" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg></span><span class="tool-label">Сохранить</span></button>
        <button type="button" class="fullscreen-tool publish-tool" onclick="event.stopPropagation();publishSurvey()" title="Опубликовать"><span class="tool-icon">✓</span><span class="tool-label">Опубликовать</span></button>`;
    };

    window.toggleFullscreenToolLabels=function(){
        const tools=document.getElementById('fullscreenTools');
        if(!tools)return;
        const expanded=tools.classList.toggle('expanded');
        const btn=tools.querySelector('.fullscreen-tools-toggle');
        if(btn){btn.setAttribute('aria-label',expanded?'Скрыть подписи':'Показать подписи');btn.setAttribute('title',expanded?'Скрыть подписи':'Показать подписи');btn.querySelector('.toggle-icon').textContent=expanded?'☷':'☰';}
    };

    const _toggleBuilderFullscreenV58 = window.toggleBuilderFullscreen;
    window.toggleBuilderFullscreen=function(){
        _toggleBuilderFullscreenV58();
        const tools=document.getElementById('fullscreenTools');
        if(tools && !tools.dataset.v58){
            tools.dataset.v58='1';
            tools.classList.remove('expanded');
        }
    };
})();


/* ================= v59 — default builder zoom guard ================= */
/* v232: дефолт масштаба берётся из единой константы (67%, было 85%/75%). */
(function(){
  const DEFAULT_BUILDER_ZOOM = (typeof HD_BUILDER_DEFAULT_ZOOM==='number'?HD_BUILDER_DEFAULT_ZOOM:.67);
  const _enterBuilderV59 = window.enterBuilder;
  if(typeof _enterBuilderV59 === 'function'){
    window.enterBuilder=function(){
      if(!window.__hdUserAdjustedZoom) zoom=DEFAULT_BUILDER_ZOOM;
      _enterBuilderV59();
    };
  }
})();

/* ================= v146 — сохранение и публикация в базу ================= */
/*
 * Локальное сохранение и восстановление черновика остаются как были:
 * сначала выполняется прежний сценарий, затем — при серверной сессии —
 * тот же опрос уходит в backend (POST для нового, PUT для уже сохранённого).
 */
(function(){
    const __hdLocalSaveSurvey=window.saveSurvey;
    /* v171 (WEB-04): серверное сохранение ожидаем. Раньше оно было
       fire-and-forget, и «Черновик сохранён» показывалось даже при 401/409/
       таймауте. Теперь при ошибке сервера показываем её текст и «сохранено
       локально», а кнопки сохранения заблокированы на время запроса. */
    window.saveSurvey=async function(){
        const ok=typeof __hdLocalSaveSurvey==='function'?__hdLocalSaveSurvey.apply(this,arguments):undefined;
        if(ok===false)return ok;
        if(typeof hdServerSession!=='function'||!hdServerSession()||typeof hdServerSaveCurrent!=='function')return ok;
        const buttons=[...document.querySelectorAll('.save-action,.save-tool')];
        buttons.forEach(btn=>{try{btn.disabled=true}catch (_e) { console.warn('[hd] подавленное исключение', _e); }});
        try{
            const result=await hdServerSaveCurrent();
            if(result&&result.ok===false&&!result.skipped&&typeof hdToast==='function'){
                hdToast((result.message||'Сервер вернул ошибку')+' — сохранено локально');
            }
        }catch(_error){
            if(typeof hdToast==='function')hdToast('Сервер недоступен — сохранено локально');
        }finally{
            buttons.forEach(btn=>{try{btn.disabled=false}catch (_e) { console.warn('[hd] подавленное исключение', _e); }});
        }
        return ok;
    };

    const __hdLocalConfirmPublish=confirmPublishSurvey;
    /* v171 (WEB-04): публикация в базу ожидается. Локальная публикация остаётся
       мгновенной, но если сервер ответил 401/403/409/таймаутом, локальный статус
       откатывается в «черновик» и показывается текст сервера — иначе карточка
       говорила «Опубликован», хотя в базе ничего не изменилось. */
    confirmPublishSurvey=async function(){
        /*
         * Предупреждение по уровню доступа (meta.access) — до записи в базу
         * и до запроса публикации. Отмена не публикует ничего.
         */
        const access=hdNormalizeAccessLevel(document.querySelector('.access-option.active')?.dataset.access||surveyMeta?.access);
        if(typeof hdConfirmPublishAccess==='function'&&!hdConfirmPublishAccess(access,surveyMeta?.title))return;
        /*
         * v150: старый «свой график» (mode=custom) не разворачивается в
         * прохождения. Предупреждаем до записи в базу; отказ — не публикуем.
         */
        if(typeof hdHasCustomSchedule==='function'
            &&hdHasCustomSchedule(surveyMeta?.schedule)
            &&!confirm('Свой график не поддерживается — пациенты не увидят прохождений. Всё равно опубликовать?'))return;
        const before=surveys.find(item=>item.id===currentSurveyId)?.status;
        const result=__hdLocalConfirmPublish.apply(this,arguments);
        if(!(typeof hdServerSession==='function'&&hdServerSession()&&typeof hdServerPublishCurrent==='function'))return result;
        const published=surveys.find(item=>item.id===currentSurveyId);
        if(!published||published.status!=='active')return result;
        const publish=await hdServerPublishCurrent();
        if(publish&&publish.ok===false&&!publish.skipped&&!publish.cancelled){
            const next=surveys.slice();
            const idx=next.findIndex(item=>item.id===published.id);
            if(idx>=0){
                next[idx]={...next[idx],status:before||'draft',updatedAt:'Только что'};
                commitSurveyCollection(next);
            }
            if(typeof hdToast==='function')hdToast('Сервер не опубликовал: '+(publish.message||'ошибка')+' — опрос остался черновиком');
        }
        return result;
    };
})();


/* ================= v193 — публикация начинается с настройки баллов ================= */
/*
 * Дашборд не может показать панель баллов в контексте конструктора, поэтому
 * openScoringFromDashboardV193() (app-analytics-and-platform.js) запоминает
 * опрос и подсказку, открывает builder.html, а здесь панель раскрывается
 * поверх загруженного опроса. Это только открытие настроек: публикация
 * по-прежнему требует отдельного клика и подтверждения.
 */
(function(){
    if(!document.body||document.body.dataset.page!=='builder')return;
    let request=null;
    try{
        request=JSON.parse(sessionStorage.getItem('healthdiary_publish_scoring_v193')||'null');
        sessionStorage.removeItem('healthdiary_publish_scoring_v193');
    }catch(e){request=null}
    if(!request||!request.id)return;
    let attempts=0;
    const openPanel=()=>{
        if(typeof window.openScoring104!=='function'){
            if(attempts++<40)setTimeout(openPanel,50);
            return;
        }
        if(typeof currentSurveyId!=='undefined'&&currentSurveyId!=null&&String(currentSurveyId)!==String(request.id))return;
        window.openScoring104();
        if(request.message)showToast(request.message);
        const panel=document.getElementById('scorePanel104');
        const dialog=(panel&&(panel.querySelector('.v110-modal')||panel))||null;
        if(dialog){
            dialog.setAttribute('tabindex','-1');
            try{dialog.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
        const result=document.getElementById('hd119-validation-result');
        if(result)setTimeout(()=>result.scrollIntoView({behavior:'smooth',block:'nearest'}),60);
    };
    const start=()=>setTimeout(openPanel,90);
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',start,{once:true});
    else start();
})();


/* ================= v238 — автораскладка вопросов по разделам ================= */
/*
 * Кнопка-иконка в шапке конструктора (builder.html, .app-header .actions,
 * классы icon-button + auto-layout-button) вызывает hdAutoArrangeQuestions().
 *
 * Что делает за один клик:
 *   1. берёт вопросы каждого раздела в порядке модели (массив questions),
 *   2. v259: раскладывает их РЯДАМИ так, чтобы каждый ряд умещался в видимую
 *      ширину холста (clientWidth #canvasWrapper / zoom). Ряд — это столько
 *      карточек, сколько реально влезает: отступ LEFT (80 px) слева, зазор
 *      GAP_X (72 px) между соседями, отступ RIGHT (80 px) справа. Не влезло —
 *      карточка открывает следующий ряд внутри того же раздела (отступ
 *      GAP_Y = 32 px), порядок — порядок массива questions. Если в разделе
 *      карточек меньше, чем влезает, выходит один ряд — как раньше.
 *      Внутри ряда у всех карточек одна ось (центрирование по самой высокой),
 *      поэтому выход справа и вход слева соседей лежат на одной высоте и
 *      routed81 рисует прямой горизонтальный отрезок; переход между рядами
 *      идёт обычной ортогональной ломаной. Число колонок пересчитывается на
 *      каждый клик, поэтому после изменения ширины окна достаточно нажать
 *      кнопку ещё раз,
 *   3. разделы ставит друг под другом с одинаковым промежутком между рамками;
 *      сама рамка раздела не хранится в модели — её геометрия считается из
 *      позиций карточек (36 px по бокам, 64 px сверху, 26 px снизу —
 *      sectionBounds в builder-section-frame.js), поэтому подгонка под
 *      содержимое получается сама собой. У раздела без вопросов карточек нет,
 *      поэтому ему задаются поля __canvasAnchorX/__canvasAnchorY — их читает
 *      финальный renderNodes (builder-section-connection-geometry.js),
 *   4. сохраняет координаты в модели (как обычное перетаскивание), вызывает
 *      render() и перерисовку слоя связей.
 *
 * Идемпотентность: все координаты выводятся только из порядка разделов и
 * вопросов и из констант ниже, а не из текущих позиций. Повторный клик даёт
 * те же числа и не добавляет шаг в историю отмены. Высоты карточек берутся из
 * уже отрисованного DOM (они не зависят от x/y, поэтому измерение до
 * перемещения корректно), с фолбэком на hdNodeCardHeight() из
 * app-builder-core.js.
 *
 * История: captureBuilderHistory() вызывается до изменения позиций, как
 * drag в startDragNode/startSectionDrag, поэтому Ctrl+Z возвращает раскладку.
 */
(function(){
    if(typeof document==='undefined'||!document.getElementById('canvasStage'))return;

    const CARD_FALLBACK_W=270;
    /* v253: 72 px — зазор внутри ряда. Он должен быть достаточно широким, чтобы
       стрелка «выход справа → вход слева» была прямой и не задевала соседние
       карточки (маршрутизатор резервирует по 24/26 px у портов). */
    const GAP_X=72;                              // зазор между карточками в ряду
    const SECTION_TOP_PAD=64;                    // рамка: отступ сверху до карточки
    const SECTION_SIDE_PAD=36;                   // рамка: отступ слева и справа
    const SECTION_BOTTOM_PAD=26;                 // рамка: отступ снизу после карточки
    /* Промежуток между рамками разделов. 24 px — тот же ритм, что уже даёт
       stackEmptySections (builder-form-polish.js) для разделов без вопросов,
       поэтому общий ритм не меняется даже рядом с пустым разделом. */
    const SECTION_GAP=24;
    const LEFT=80;                               // x первой карточки ряда
    /* v259: правый отступ видимой области. Симметричен LEFT, поэтому ряд,
       уложенный по условию LEFT + ширина ряда + RIGHT <= visible, оставляет
       в холсте равные поля слева и справа и не требует горизонтальной
       прокрутки в пределах своей ширины. */
    const RIGHT=80;
    /* v259: вертикальный зазор между рядами карточек одного раздела. */
    const GAP_Y=32;
    const TOP=120;                               // y верхней рамки
    const EMPTY_H=205;                           // рамка раздела без вопросов

    const num=v=>Number(v)||0;
    const cardNode=id=>document.querySelector(`#canvasStage .node[data-id="${num(id)}"]`);

    function cardWidth(list){
        for(const q of list){
            const w=cardNode(q.id)?.offsetWidth;
            if(w>0)return w;
        }
        return typeof HD_NODE_WIDTH==='number'?HD_NODE_WIDTH:CARD_FALLBACK_W;
    }
    function cardHeight(q){
        const h=cardNode(q.id)?.offsetHeight;
        if(h>0)return h;
        return typeof hdNodeCardHeight==='function'?hdNodeCardHeight(q):EMPTY_H;
    }
    /* v259 — видимая ширина холста в единицах стадии.
       #canvasWrapper — прокручиваемая область холста, его clientWidth задан в
       экранных px. Масштаб сделан через transform: scale(zoom) на #canvasStage,
       поэтому видимая часть холста в единицах стадии (в них же хранятся x/y
       карточек и координаты путей связей) равна clientWidth / zoom.
       Если измерить нечего (панель ещё нулевой ширины), возвращаем Infinity:
       тогда получается прежний единственный ряд — раскладка никогда не станет
       хуже, чем была. */
    function visibleCanvasWidth(){
        const wrap=document.getElementById('canvasWrapper');
        const scale=(typeof zoom==='number'&&zoom>0)?zoom:1;
        const width=wrap?wrap.clientWidth:0;
        return width>0?width/scale:Infinity;
    }

    function hdAutoArrangeQuestions(options){
        const quiet=!!(options&&options.silent);
        /* v263: history:false — не снимать снимок истории. Так импорт
           (applyToBuilder в builder-medical-methodology.js) делает раскладку
           частью одного шага «Отменить»: снимок уже снят до подмены вопросов,
           а второй снимок после раскладки заставлял первое «Отменить»
           возвращать импортированные, но ещё не разложенные карточки. */
        const keepHistory=!(options&&options.history===false);
        const notify=message=>{if(!quiet&&typeof showToast==='function')showToast(message)};
        const list=Array.isArray(questions)?questions:[];
        const sectionList=Array.isArray(sections)?sections:[];
        if(!list.length){
            notify('Нечего раскладывать');
            return false;
        }
        /* Вопрос со ссылкой на несуществующий раздел не попал бы в сетку и
           остался бы поверх раскладки. Тот же ремонт, что делает render(). */
        const validIds=new Set(sectionList.map(s=>num(s.id)));
        if(sectionList.length){
            list.forEach(q=>{if(!validIds.has(num(q.sectionId)))q.sectionId=num(sectionList[0].id)});
        }
        const groups=sectionList.map(section=>({section,qs:list.filter(q=>num(q.sectionId)===num(section.id))}));
        if(!groups.some(g=>g.qs.length)){
            notify('Нечего раскладывать');
            return false;
        }

        /* Сначала считаем раскладку в стороне от модели: если она уже такая,
           ничего не трогаем (повторный клик не создаёт запись в истории). */
        const plan=[];
        const anchors=[];
        let lastBottom=null;
        /* v259: ширина, в которую обязан уместиться каждый ряд. Считается один
           раз на вызов — по фактической ширине окна, поэтому повторный клик
           после изменения размера окна пересчитывает число колонок. */
        const visible=visibleCanvasWidth();
        groups.forEach(({section,qs})=>{
            if(!qs.length){
                /* Раздел без вопросов не имеет карточек, поэтому его рамку
                   двигает финальный renderNodes: v78 кладёт её по полям
                   __canvasAnchorX/__canvasAnchorY (builder-section-connection-
                   geometry.js), а stackEmptySections (builder-form-polish.js)
                   ставит её под предыдущей рамкой с тем же зазором 24 px.
                   Задаём тот же якорь — рамка встаёт в общий ритм. */
                const emptyTop=(lastBottom==null)?TOP:lastBottom+SECTION_GAP;
                anchors.push({section,x:LEFT-SECTION_SIDE_PAD,y:emptyTop});
                lastBottom=emptyTop+EMPTY_H;
                return;
            }
            const frameTop=(lastBottom==null)?TOP:lastBottom+SECTION_GAP;
            const rowTop=Math.round(frameTop+SECTION_TOP_PAD);
            /* v259: разбиение на ряды по ширине видимого холста.
               Порядок — порядок массива questions. Карточка добавляется в
               текущий ряд, пока выполняется
                   LEFT + ширина ряда + GAP_X + её ширина + RIGHT <= visible.
               Как только не влезает — открывается следующий ряд. Условие
               проверяется только для непустого ряда, поэтому одна карточка
               шире холста всё равно встаёт в свой ряд, а при узком холсте
               получается ровно одна колонка. */
            const heights=qs.map(q=>cardHeight(q));
            const widths=qs.map(q=>cardWidth([q]));
            const fits=rowWidth=>LEFT+rowWidth+RIGHT<=visible;
            const rows=[];
            let row=null;
            qs.forEach((q,i)=>{
                if(row&&!fits(row.width+GAP_X+widths[i])){
                    rows.push(row);
                    row=null;
                }
                if(!row)row={items:[],width:0};
                row.width+=(row.items.length?GAP_X:0)+widths[i];
                row.items.push(i);
            });
            if(row)rows.push(row);
            /* Ряды друг под другом с равным зазором GAP_Y. Внутри ряда x
               наращивается на фактическую ширину карточки + GAP_X (равные
               зазоры), а карточки разной высоты центрируются по оси ряда:
               тогда выход справа и вход слева соседей лежат на одной высоте и
               стрелка внутри ряда остаётся горизонтальной. Одинаковые карточки
               (обычный случай) получают ровно одну и ту же y = y ряда. */
            let cursorY=rowTop;
            rows.forEach(item=>{
                const rowHeight=Math.max(...item.items.map(i=>heights[i]));
                let cursorX=LEFT;
                item.items.forEach(i=>{
                    const y=Math.round(cursorY+(rowHeight-heights[i])/2);
                    plan.push({q:qs[i],x:Math.round(cursorX),y});
                    cursorX+=widths[i]+GAP_X;
                });
                cursorY+=rowHeight+GAP_Y;
            });
            /* cursorY после цикла — это верх следующего ряда; низ содержимого
               раздела на GAP_Y выше. */
            lastBottom=cursorY-GAP_Y+SECTION_BOTTOM_PAD;
        });
        if(!plan.length){
            notify('Нечего раскладывать');
            return false;
        }

        const changed=plan.filter(item=>num(item.q.x)!==item.x||num(item.q.y)!==item.y)
            .concat(anchors.filter(item=>num(item.section.__canvasAnchorX)!==item.x||num(item.section.__canvasAnchorY)!==item.y));
        if(!changed.length){
            /* Идемпотентность: повторный клик даёт ту же раскладку и не
               добавляет пустой шаг в историю отмены. */
            notify('Раскладка уже актуальна');
            return true;
        }

        if(keepHistory&&typeof captureBuilderHistory==='function')captureBuilderHistory();
        plan.forEach(item=>{item.q.x=item.x;item.q.y=item.y});
        /* v270: явная «Разложить» — единственный случай, когда позиция пустого
           раздела перекрывается анкором из data-section-geometry. Ручной сдвиг
           рамки отмечает раздел в наборе ручных анкоров (builder-form-polish.js),
           и стек пустых разделов такую рамку не переставляет; здесь набор
           очищается, иначе повторная раскладка не поставила бы её в общий ряд. */
        anchors.forEach(item=>{item.section.__canvasAnchorX=item.x;item.section.__canvasAnchorY=item.y});
        try{if(typeof window.hdClearSectionManualAnchors==='function')window.hdClearSectionManualAnchors();}catch (error) { console.warn('[hd] подавленное исключение', error); }

        if(typeof render==='function')render();
        /* Пока отложенные редакторы карточек не достроили высоту, авто-разъезд
           разделов (resolveSectionOverlaps в builder-form-polish.js) может
           сдвинуть только что выставленный ряд на дробное число. Раскладка
           задана явно — на короткое время запрещаем этот пересчёт. */
        window.__hdArrangeGuardUntil=(typeof performance!=='undefined'?performance.now():Date.now())+400;
        /* v253: ряд может быть шире базовых 2400 px. Прокручиваемая область
           складывается из карточек/рамок, поэтому достаточно пересчитать
           layout-box стадии под фактический экстент — без чтения
           getBoundingClientRect в цикле. */
        try{if(typeof window.hdSyncCanvasExtent==='function')window.hdSyncCanvasExtent();}catch (error) { console.warn('[hd] подавленное исключение', error); }
        try{
            if(typeof window.hdScheduleConnectionsRedraw==='function')window.hdScheduleConnectionsRedraw(true);
            else if(typeof window.hdRenderConnections==='function')window.hdRenderConnections();
        }catch(error){
            if(window.console&&console.warn)console.warn('Слой связей не перерисован',error);
        }
        /* Раскладка начинается в левом верхнем углу холста — прокручиваем туда,
           чтобы результат был виден сразу (zoom не меняется). Прокрутка уже
           после render(): render() сохраняет прежнее положение холста. */
        const wrap=document.getElementById('canvasWrapper');
        if(wrap)requestAnimationFrame(()=>requestAnimationFrame(()=>{try{wrap.scrollTo(0,0)}catch (error) { console.warn('[hd] подавленное исключение', error); }}));
        notify('Вопросы разложены по разделам');
        return true;
    }

    window.hdAutoArrangeQuestions=hdAutoArrangeQuestions;
})();


