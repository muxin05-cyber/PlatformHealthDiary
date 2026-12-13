/* HealthDiary module: Section frame geometry, initial section creation and stable canvas sizing.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v61 — stable section geometry + routing ================= */
(function(){
    const QW=285;
    const TOP_PAD=64;
    const SIDE_PAD=36;
    const BOTTOM_PAD=12;
    const QH_EST=205;

    const N=v=>Number(v)||0;
    const isGenerated=r=>!!r.generatedSectionSequence;
    const normalRules=()=>rules.filter(r=>!isGenerated(r));
    const userRulesFrom=id=>normalRules().filter(r=>N(r.from)===N(id));
    const normalOutgoing=id=>userRulesFrom(id).filter(r=>r.kind!=='condition');
    const conditionOutgoing=id=>userRulesFrom(id).filter(r=>r.kind==='condition');
    const hasCommon=id=>normalOutgoing(id).some(r=>r.isFromTop);
    const hasAnswerOutputs=id=>normalOutgoing(id).some(r=>!r.isFromTop);
    const hasCondition=id=>conditionOutgoing(id).length>0;

    function questionHeight(q){
        // Keep geometry close to the real card while remaining stable before DOM creation.
        let h=112;
        h += (q.text||'').trim()?Math.min(56,Math.max(28,Math.ceil((q.text||'').length/42)*18)):28;
        if(q.type==='single'||q.type==='multiple') h += 18 + Math.max(2,q.options?.length||2)*28;
        else if(q.type==='yesno') h += 72;
        else if(q.type==='scale') h += 76;
        else h += 94;
        return Math.max(QH_EST,Math.min(320,h));
    }

    function sectionRect(s){
        const qs=questions.filter(q=>N(q.sectionId)===N(s.id));
        if(!qs.length)return null;
        const minX=Math.min(...qs.map(q=>q.x));
        const maxX=Math.max(...qs.map(q=>q.x+QW));
        const minY=Math.min(...qs.map(q=>q.y));
        const maxY=Math.max(...qs.map(q=>q.y+questionHeight(q)));
        return {x:Math.max(0,minX-SIDE_PAD),y:Math.max(0,minY-TOP_PAD),w:Math.max(320,maxX-minX+SIDE_PAD*2),h:Math.max(170,maxY-minY+TOP_PAD+BOTTOM_PAD)};
    }
    function rectOverlap(a,b,pad=25){
        return !(a.x+a.w+pad<=b.x || b.x+b.w+pad<=a.x || a.y+a.h+pad<=b.y || b.y+b.h+pad<=a.y);
    }
    function freePosition(sectionId){
        const sid=N(sectionId);
        const otherSections=sections.filter(s=>N(s.id)!==sid).map(sectionRect).filter(Boolean);
        const occupied=questions.map(q=>({x:q.x,y:q.y,w:QW,h:questionHeight(q)}));
        const candidates=[];
        for(let row=0;row<10;row++)for(let col=0;col<9;col++)candidates.push({x:80+col*320,y:125+row*310});
        const same=questions.filter(q=>N(q.sectionId)===sid);
        if(same.length){
            const p={x:Math.max(...same.map(q=>q.x+QW))+35,y:Math.min(...same.map(q=>q.y))};
            candidates.unshift(p);
        }
        for(const c of candidates){
            const r={x:c.x,y:c.y,w:QW,h:Math.max(QH_EST,220)};
            if(r.x+QW>2320||r.y+QH_EST>1750)continue;
            if(occupied.some(o=>rectOverlap(r,o,24)))continue;
            if(otherSections.some(o=>rectOverlap(r,o,8)))continue;
            return c;
        }
        return {x:80,y:Math.min(1650,125+occupied.length*245)};
    }

    window.addQuestion=function(sectionId){
        const sid=sectionId||selectedSectionId||sections[0]?.id;
        if(!sid){const sec=window.addSection?.();return window.addQuestion(sec?.id)}
        const pos=freePosition(Number(sid));
        const q={id:allocateQuestionId(),sectionId:Number(sid),x:pos.x,y:pos.y,text:'',type:'single',options:['',''],scaleMin:1,scaleMax:10,conditionLogic:null};
        questions.push(q);selectedQuestionId=q.id;selectedSectionId=Number(sid);render();return q;
    };

    function effectiveEdges(ruleSet){
        const out=[];
        const rs=ruleSet.filter(r=>!isGenerated(r));
        rs.forEach(r=>{
            if(r.from==null||r.to==null)return;
            const from=N(r.from),to=N(r.to);
            if(!from||!to)return;
            out.push([from,to]);
        });
        // A section is a semantic container: entering it starts with its first question.
        // Default continuation inside a section is only present when the current question
        // does not cover every possible answer with an explicit route.
        sections.forEach((s,si)=>{
            const qs=questions.filter(q=>N(q.sectionId)===N(s.id));
            for(let i=0;i<qs.length-1;i++){
                const q=qs[i];
                if(!needsSequentialFallback(q,rs))continue;
                out.push([N(q.id),N(qs[i+1].id)]);
            }
            // The existing preview continues from the last question of a section
            // to the first question of the next section when no explicit exit exists.
            const last=qs[qs.length-1];
            const nextSection=sections[si+1];
            const nextFirst=nextSection?questions.filter(q=>N(q.sectionId)===N(nextSection.id))[0]:null;
            if(last && nextFirst && needsSequentialFallback(last,rs))out.push([N(last.id),N(nextFirst.id)]);
        });
        return out;
    }
    function optionCount(q){
        if(q.type==='single'||q.type==='multiple')return q.options?.length||0;
        if(q.type==='yesno')return 2;
        return 1;
    }
    function needsSequentialFallback(q,rs){
        const outs=rs.filter(r=>N(r.from)===N(q.id)&&r.kind!=='condition');
        const cond=rs.filter(r=>N(r.from)===N(q.id)&&r.kind==='condition');
        if(cond.length){
            return cond.length<2;
        }
        if(outs.some(r=>r.isFromTop))return false;
        if(outs.length===0)return true;
        return outs.length<Math.max(1,optionCount(q));
    }
    function graphHasPathEffective(from,to,ruleSet){
        from=N(from);to=N(to);if(!from||!to)return false;if(from===to)return true;
        const adj={};effectiveEdges(ruleSet).forEach(([a,b])=>(adj[a]??=[]).push(b));
        const seen=new Set([from]),queue=[from];
        while(queue.length){
            const cur=queue.shift();
            for(const next of (adj[cur]||[])){
                if(next===to)return true;
                if(!seen.has(next)){seen.add(next);queue.push(next)}
            }
        }
        return false;
    }
    function routePortMatches(r,from,isTop,optionIndex){
        return N(r.from)===N(from) && r.kind!=='condition' && !!r.isFromTop===!!isTop && (isTop || N(r.optionIndex)===N(optionIndex));
    }
    function removePortRoute(from,isTop,optionIndex){
        const hit=rules.filter(r=>routePortMatches(r,from,isTop,optionIndex));
        if(hit.length){
            const groups=new Set(hit.map(r=>r.sectionGroupId).filter(Boolean));
            if(groups.size)rules=rules.filter(r=>!groups.has(r.sectionGroupId));
            else rules=rules.filter(r=>!hit.includes(r));
        }
    }
    function exactDuplicate(from,to,isTop,optionIndex,sectionTargetId){
        return normalRules().some(r=>N(r.from)===N(from)&&N(r.to)===N(to)&&!!r.isFromTop===!!isTop&&(isTop||N(r.optionIndex)===N(optionIndex))&&N(r.sectionTargetId||0)===N(sectionTargetId||0));
    }
    function sourceModeConflict(from,isTop){
        if(hasCondition(from))return 'conditional';
        return isTop ? (hasAnswerOutputs(from)?'answer':'') : (hasCommon(from)?'common':'');
    }
    function sectionFirst(sectionId){return questions.filter(q=>N(q.sectionId)===N(sectionId))[0]||null}
    function sectionLast(sectionId){const qs=questions.filter(q=>N(q.sectionId)===N(sectionId));return qs[qs.length-1]||null}

    function addRoute({from,to,isTop,answer='',optionIndex=null,sectionTargetId=null,sectionSourceId=null}){
        from=N(from);to=N(to);isTop=!!isTop;optionIndex=optionIndex==null?null:N(optionIndex);sectionTargetId=sectionTargetId?N(sectionTargetId):null;sectionSourceId=sectionSourceId?N(sectionSourceId):null;
        if(!from||!to||from===to){showToast('Связь не добавлена: нельзя направить вопрос на самого себя');return false}
        const sourceQ=questions.find(q=>N(q.id)===from), targetQ=questions.find(q=>N(q.id)===to);
        if(!sourceQ||!targetQ)return false;
        if(sectionTargetId && N(sourceQ.sectionId)===sectionTargetId){showToast('Нельзя направить вопрос в его же раздел');return false}
        const conflict=sourceModeConflict(from,isTop);
        if(conflict==='conditional'){showToast('Сначала уберите условную логику вопроса, чтобы использовать обычную связь');return false}
        if(isTop && hasAnswerOutputs(from)){showToast('У вопроса уже настроены выходы по вариантам. Используйте их или удалите перед созданием общего выхода.');return false}
        if(!isTop && hasCommon(from)){showToast('У вопроса уже настроен общий выход. Удалите его перед созданием выходов по вариантам.');return false}
        if(!isTop && optionIndex==null){showToast('Для выхода по варианту нужна конкретная точка ответа');return false}
        const existingPort=normalRules().find(r=>routePortMatches(r,from,isTop,optionIndex));
        if(existingPort && N(existingPort.to)===to && N(existingPort.sectionTargetId||0)===N(sectionTargetId||0)){
            showToast('Такая связь уже существует');return false;
        }
        if(exactDuplicate(from,to,isTop,optionIndex,sectionTargetId)){showToast('Такая связь уже существует');return false}

        let candidate=normalRules().slice();
        const replacing= candidate.filter(r=>routePortMatches(r,from,isTop,optionIndex));
        if(replacing.length){
            const ids=new Set(replacing.map(r=>r.id));candidate=candidate.filter(r=>!ids.has(r.id));
            const groups=new Set(replacing.map(r=>r.sectionGroupId).filter(Boolean));
            if(groups.size)candidate=candidate.filter(r=>!groups.has(r.sectionGroupId));
        }
        candidate.push({from,to,isFromTop:isTop,optionIndex,kind:'normal',sectionTargetId});
        if(graphHasPathEffective(to,from,candidate)){notifyCycle();return false}

        // Only after validation mutate the real model.
        if(replacing.length){
            const groups=new Set(replacing.map(r=>r.sectionGroupId).filter(Boolean));
            if(groups.size)rules=rules.filter(r=>!groups.has(r.sectionGroupId));
            else rules=rules.filter(r=>!replacing.includes(r));
        }
        rules.push({id:nextRId++,from,to,answer:answer||'',optionIndex,isFromTop:isTop,kind:'normal',sectionTargetId,sectionSourceId});
        return true;
    }

    window.setRule=function(from,answer,isFromTop,to,optionIndex=null){
        from=N(from);to=(to===''||to==null)?null:N(to);isFromTop=!!isFromTop;
        const old=normalRules().find(r=>routePortMatches(r,from,isFromTop,optionIndex));
        if(!to){if(old){if(old.sectionGroupId)rules=rules.filter(r=>r.sectionGroupId!==old.sectionGroupId);else rules=rules.filter(r=>r!==old)};render();return}
        if(addRoute({from,to,isTop:isFromTop,answer,optionIndex})){
            const q=questions.find(x=>N(x.id)===from);if(q&&q.conditionLogic)q.conditionLogic=null;
            render();
        }
    };
    window.setRuleTarget=function(from,answer,top,to,optionIndex=null){window.setRule(from,answer,!!top,to,optionIndex===''||optionIndex==null?null:N(optionIndex))};

    window.setConditionalLogic=function(from,type,operator,value,trueTo,falseTo,optionIndex=null){
        from=N(from);trueTo=(trueTo===''||trueTo==null)?null:N(trueTo);falseTo=(falseTo===''||falseTo==null)?null:N(falseTo);
        const q=questions.find(x=>N(x.id)===from);if(!q)return;
        if(normalOutgoing(from).length){showToast('Сначала удалите обычные связи вопроса');return}
        for(const target of [trueTo,falseTo]){
            if(target && target===from){showToast('Нельзя направить переход на этот же вопрос');return}
        }
        let candidate=normalRules().filter(r=>N(r.from)!==from);
        const test=[];
        if(trueTo)test.push({from,to:trueTo,isFromTop:true,kind:'condition'});
        if(falseTo)test.push({from,to:falseTo,isFromTop:true,kind:'condition'});
        if(test.some(e=>graphHasPathEffective(e.to,e.from,candidate.concat(test)))){notifyCycle();return}
        rules=rules.filter(r=>N(r.from)!==from);
        q.conditionLogic={type,operator:operator||'gt',value:Number(value)||0,optionIndex:optionIndex==null?null:N(optionIndex)};
        if(trueTo)rules.push({id:nextRId++,from,to:trueTo,answer:'',optionIndex:null,isFromTop:true,kind:'condition',conditionBranch:'true',conditionLabel:type==='scale'?`Если ответ ${operatorLabel(operator)} ${Number(value)||0}`:`Если выбран «${q.options?.[Number(optionIndex)]||'вариант'}»`});
        if(falseTo)rules.push({id:nextRId++,from,to:falseTo,answer:'',optionIndex:null,isFromTop:true,kind:'condition',conditionBranch:'false',conditionLabel:'Иначе'});
        render();
    };

    window.connectQuestionToSectionV61=function(from,answer,isTop,optionIndex,sectionId,sectionSourceId=null){
        from=N(from);sectionId=N(sectionId);isTop=!!isTop;
        const sourceQ=questions.find(q=>N(q.id)===from), targetSection=sections.find(s=>N(s.id)===sectionId);
        const first=sectionFirst(sectionId);if(!sourceQ||!targetSection||!first){showToast('В разделе должен быть хотя бы один вопрос');return false}
        if(N(sourceQ.sectionId)===sectionId){showToast('Нельзя соединить вопрос с его же разделом');return false}
        return addRoute({from,to:first.id,isTop,answer,optionIndex,sectionTargetId:sectionId,sectionSourceId:sectionSourceId?N(sectionSourceId):null});
    };

    window.connectFromTempV23=function(toQuestionId=null,toSectionId=null){
        if(!tempConnection)return;
        let sourceSectionId=tempConnection.fromSectionId?N(tempConnection.fromSectionId):null;
        let sourceQuestionId=tempConnection.fromId?N(tempConnection.fromId):null;
        if(tempConnection.isSectionSource){
            const last=sectionLast(sourceSectionId);
            if(!last){showToast('В разделе нет вопросов');return}
            sourceQuestionId=N(last.id);
            if(normalOutgoing(sourceQuestionId).some(r=>!r.isFromTop)||hasCondition(sourceQuestionId)){
                showToast('У последнего вопроса раздела уже задана другая логика выхода');return
            }
        }
        if(!sourceQuestionId)return;
        const isTop=tempConnection.isSectionSource?true:!!tempConnection.isFromTop;
        if(toSectionId){
            const ok=window.connectQuestionToSectionV61(sourceQuestionId,tempConnection.answer||'',isTop,tempConnection.optionIndex,toSectionId,sourceSectionId||null);
            if(ok)render();
            return;
        }
        if(toQuestionId && N(toQuestionId)!==sourceQuestionId){
            const ok=addRoute({from:sourceQuestionId,to:N(toQuestionId),isTop,answer:tempConnection.answer||'',optionIndex:tempConnection.isSectionSource?null:tempConnection.optionIndex,sectionSourceId:tempConnection.isSectionSource?sourceSectionId:null});
            if(ok)render();
        }else if(toQuestionId){showToast('Нельзя соединить элемент с самим собой')}
    };

    // Keep target hit testing strict: arrows land only on the dedicated input handle
    // (or the left input handle of a section), never somewhere inside a card.
    function strictFinishConnection(e){
        document.removeEventListener('mousemove',onDragMove);
        document.removeEventListener('mouseup',strictFinishConnection,true);
        if(!tempConnection)return;
        const el=document.elementFromPoint(e.clientX,e.clientY);
        const targetNode=el?.closest('.node');
        const targetSectionInput=el?.closest('.section-input-port');
        if(targetNode){connectFromTempV23(N(targetNode.dataset.id),null)}
        else if(targetSectionInput){connectFromTempV23(null,N(targetSectionInput.dataset.sectionId))}
        else showToast('Отпустите стрелку на вопросе или на входе раздела');
        tempConnection=null;render();
    }
    document.removeEventListener('mouseup',finishConnectionV24,true);
    // strictFinishConnection is legacy and intentionally not registered; unified controller owns mouseup.

    // Final, single source of truth for canvas rendering.
    window.renderNodes=function(){
        const stage=document.getElementById('canvasStage');if(!stage)return;
        stage.querySelectorAll('.node,.section-canvas-label,.section-canvas-block').forEach(el=>el.remove());

        // Render question cards first so their real DOM dimensions are available.
        questions.forEach(q=>{
            const node=document.createElement('div');
            node.className='node'+(N(q.id)===N(selectedQuestionId)?' selected':'');
            node.style.left=q.x+'px';node.style.top=q.y+'px';node.dataset.id=q.id;
            const commonDisabled=hasAnswerOutputs(q.id)||hasCondition(q.id);
            const outgoing=rules.filter(r=>Number(r.from)===Number(q.id)&&r.kind!=='condition'&&!r.generatedSectionSequence);
            const hasCommonLocal=outgoing.some(r=>r.isFromTop);
            const hasConditionLocal=outgoing.some(r=>r.kind==='condition');
            const optionDisabled=hasConditionLocal;
            const portsHtml=getPorts(q).map(port=>{
                const disabled=optionDisabled;
                return `<div class="port-row"><span class="port-label">${escapeHtml(truncate(port.label,24))}</span><div class="port-dot${disabled?' disabled':''}" data-port="out" data-id="${q.id}" data-option-index="${port.index==null?'':port.index}" data-answer="${escapeAttr(port.answer)}" title="${disabled?'Выход по варианту недоступен':'Выход по варианту'}"></div></div>`;
            }).join('');
            node.innerHTML=`<div class="node-connect-zone${commonDisabled?' disabled':''}" data-port="out-top" data-id="${q.id}" title="${commonDisabled?'Общая связь недоступна':'Потянуть от вопроса к другому вопросу'}"></div><div class="node-label">Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id}</div><div class="node-sublabel">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="node-ports">${portsHtml}</div>`;
            node.addEventListener('mousedown',startDragNode);
            const connectZone=node.querySelector('.node-connect-zone');
            connectZone?.addEventListener('mousedown',e=>{
                if(connectZone.classList.contains('disabled'))return;
                const id=Number(q.id), r=getStageRect();
                selectedQuestionId=id;selectedSectionId=q.sectionId;
                tempConnection={fromId:id,fromSectionId:null,answer:'',optionIndex:null,x:(e.clientX-r.left)/zoom,y:(e.clientY-r.top)/zoom,isFromTop:true,isSectionSource:false};
                document.addEventListener('mousemove',onDragMove);
                e.preventDefault();e.stopPropagation();
            });
            stage.appendChild(node);
        });

        const renderedSectionRects=[];
        sections.forEach((s,i)=>{
            const qs=questions.filter(q=>N(q.sectionId)===N(s.id));
            const rects=qs.map(q=>{
                const el=stage.querySelector(`.node[data-id="${q.id}"]`);
                return {x:q.x,y:q.y,w:el?.offsetWidth||QW,h:el?.offsetHeight||questionHeight(q)};
            });

            let minX,minY,maxX,maxY;
            if(rects.length){
                minX=Math.min(...rects.map(r=>r.x));
                maxX=Math.max(...rects.map(r=>r.x+r.w));
                minY=Math.min(...rects.map(r=>r.y));
                maxY=Math.max(...rects.map(r=>r.y+r.h));
            }else{
                // Empty sections are laid out on one horizontal baseline.
                // The section geometry itself is unchanged; only the placeholder
                // position is chosen so newly created sections do not overlap.
                const pw=Math.max(320,QW+SIDE_PAD*2), ph=Math.max(170,QH_EST+TOP_PAD+BOTTOM_PAD);
                const py=125;
                let px=70;
                if(renderedSectionRects.length){
                    px=Math.max(px, ...renderedSectionRects.map(r=>r.x+r.w+24));
                }
                let candidate={x:px-SIDE_PAD,y:py-TOP_PAD,w:pw,h:ph};
                while(renderedSectionRects.some(r=>rectOverlap(candidate,r,18))){
                    px += pw + 24;
                    candidate={x:px-SIDE_PAD,y:py-TOP_PAD,w:pw,h:ph};
                }
                minX=px; minY=py; maxX=minX+QW; maxY=minY+QH_EST;
            }

            const block=document.createElement('div');
            block.className='section-canvas-block section-block-'+(i%6);
            block.dataset.sectionId=s.id;
            block.style.left=Math.max(10,minX-SIDE_PAD)+'px';
            block.style.top=Math.max(10,minY-TOP_PAD)+'px';
            block.style.width=Math.max(320,maxX-minX+SIDE_PAD*2)+'px';
            block.style.height=Math.max(170,maxY-minY+TOP_PAD+BOTTOM_PAD)+'px';
            // Keep section frames behind question cards, as in the last stable section renderer.
            block.style.zIndex='0';
            renderedSectionRects.push({x:Math.max(10,minX-SIDE_PAD),y:Math.max(10,minY-TOP_PAD),w:Math.max(320,maxX-minX+SIDE_PAD*2),h:Math.max(170,maxY-minY+TOP_PAD+BOTTOM_PAD)});

            const last=qs[qs.length-1];
            const lastOutgoing=last?rules.filter(r=>Number(r.from)===Number(last.id)&&r.kind!=='condition'&&!r.generatedSectionSequence):[];
            const sectionOutDisabled=!last;
            block.innerHTML=`<div class="section-connect-port${sectionOutDisabled?' disabled':''}" data-section-id="${s.id}" title="${sectionOutDisabled?'Выход раздела недоступен: добавьте вопрос и настройте общий выход':'Выход из раздела'}"></div><div class="section-input-port" data-section-id="${s.id}" title="Вход в раздел"></div><div class="section-canvas-label section-block-label-${i%6}"><span>${String(i+1).padStart(2,'0')}</span><div><b>${escapeHtml(s.title)}</b><small>Раздел · ${qs.length} ${plural(qs.length,'вопрос','вопроса','вопросов')}</small></div></div>`;
            stage.appendChild(block);
            block.onmousedown=startSectionDrag;
            block.ontouchstart=function(e){if(e.touches.length!==1)return;const t=e.touches[0];startSectionDrag({target:e.target,currentTarget:block,clientX:t.clientX,clientY:t.clientY,preventDefault:()=>e.preventDefault(),stopPropagation:()=>e.stopPropagation()})};
        });
    };

    function centerPoint(el,stageRect){const r=el.getBoundingClientRect();return{x:(r.left+r.width/2-stageRect.left)/zoom,y:(r.top+r.height/2-stageRect.top)/zoom}}
    window.getOutPort=function(q,answer,wr,optionIndex=null){
        const node=document.querySelector(`.node[data-id="${q.id}"]`);if(!node)return{x:q.x+QW,y:q.y+80};
        for(const d of node.querySelectorAll('.port-dot')){
            const idx=d.dataset.optionIndex===''?null:N(d.dataset.optionIndex);
            if(optionIndex!=null?idx===optionIndex:(d.dataset.answer||'')===(answer||''))return centerPoint(d,wr);
        }
        return{x:q.x+QW,y:q.y+80};
    };
    window.getTopPort=function(q,wr){const d=document.querySelector(`.node[data-id="${q.id}"]`);if(!d)return{x:q.x+QW,y:q.y+(d?.offsetHeight||QH_EST)/2};const r=d.getBoundingClientRect();return{x:(r.right-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom}};
    window.getInPort=function(q,wr){const d=document.querySelector(`.node[data-id="${q.id}"]`);if(!d)return{x:q.x,y:q.y+QH_EST/2};const r=d.getBoundingClientRect();return{x:(r.left-wr.left)/zoom,y:(r.top+r.height/2-wr.top)/zoom}};
    window.getSectionInputPort=function(sectionId,wr){const d=document.querySelector(`.section-canvas-block[data-section-id="${sectionId}"] .section-input-port`);return d?centerPoint(d,wr):null};
    window.getSectionPort=function(sectionId,wr){const d=document.querySelector(`.section-canvas-block[data-section-id="${sectionId}"] .section-connect-port`);return d?centerPoint(d,wr):null};

    window.renderSvg=function(){
        const svg=document.getElementById('svgLayer'),stage=document.getElementById('canvasStage');if(!svg||!stage)return;
        const wr=stage.getBoundingClientRect();
        let content='<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L10 5L0 10z" fill="#6F947F"/></marker></defs>';
        rules.filter(r=>!isGenerated(r)).forEach(r=>{
            const from=questions.find(q=>N(q.id)===N(r.from));if(!from)return;
            const a=r.sectionSourceId?getSectionPort(r.sectionSourceId,wr):(r.isFromTop?getTopPort(from,wr):getOutPort(from,r.answer,wr,r.optionIndex));
            const b=r.sectionTargetId?getSectionInputPort(r.sectionTargetId,wr):getInPort(questions.find(q=>N(q.id)===N(r.to)),wr);if(!a||!b)return;
            const path=buildPath(a,b);content+=`<path d="${path}" fill="none" stroke="transparent" stroke-width="30" stroke-linecap="round" class="rule-hit" onclick="deleteRule(${r.id})"/><path d="${path}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-linecap="round" marker-end="url(#arrow)" class="rule-path" pointer-events="none"/>`;
        });
        if(tempConnection){
            const from=tempConnection.fromId?questions.find(q=>N(q.id)===N(tempConnection.fromId)):null;
            const a=tempConnection.isSectionSource?getSectionPort(tempConnection.fromSectionId,wr):(from?(tempConnection.isFromTop?getTopPort(from,wr):getOutPort(from,tempConnection.answer,wr,tempConnection.optionIndex)):null);
            if(a)content+=`<path d="M ${a.x} ${a.y} L ${tempConnection.x} ${tempConnection.y}" fill="none" stroke="#6F947F" stroke-width="2.8" stroke-dasharray="8 6"/>`;
        }
        svg.innerHTML=content;
    };

    window.getNextPreviewQuestion=function(q,answer){
        const rs=Array.isArray(rules)?rules:[];
        const normal=rs.filter(r=>!r.generatedSectionSequence);
        const arr=Array.isArray(answer)?answer:[String(answer??'')];
        const destination=r=>{
            if(!r)return null;
            if(r.sectionTargetId!=null){
                const sid=N(r.sectionTargetId);
                return questions.find(x=>N(x.sectionId)===sid)||null;
            }
            return questions.find(x=>N(x.id)===N(r.to))||null;
        };

        // 1) Explicit answer-specific routes. Prefer optionIndex when present so
        // duplicate answer text does not send the preview down the wrong branch.
        for(const selected of arr){
            const byIndex=normal.find(r=>N(r.from)===N(q.id)&&!r.isFromTop&&r.optionIndex!=null&&q.options&&q.options[N(r.optionIndex)]===selected);
            if(byIndex)return destination(byIndex);
            const byText=normal.find(r=>N(r.from)===N(q.id)&&!r.isFromTop&&r.answer===selected);
            if(byText)return destination(byText);
        }

        // 2) Conditional branches.
        const cond=normal.filter(r=>N(r.from)===N(q.id)&&r.kind==='condition');
        if(cond.length){
            const cl=q.conditionLogic||{};
            let isTrue=false;
            if(cl.type==='scale'){
                const v=Number(answer),t=Number(cl.value);
                isTrue={gt:v>t,gte:v>=t,lt:v<t,lte:v<=t,eq:v===t}[cl.operator]??false;
            }else if(cl.type==='multiple'){
                isTrue=Array.isArray(answer)&&cl.optionIndex!=null&&answer.includes(q.options?.[N(cl.optionIndex)]);
            }
            const branch=cond.find(r=>r.conditionBranch===(isTrue?'true':'false'))||cond[0];
            const target=destination(branch);
            if(target)return target;
        }

        // 3) Explicit common output. A sectionTargetId means that the preview enters
        // the first question of the target section rather than the raw q.to id.
        const common=normal.find(r=>N(r.from)===N(q.id)&&r.isFromTop&&r.kind!=='condition');
        if(common){
            const target=destination(common);
            if(target)return target;
        }

        // 4) If an old saved survey contains a generated section sequence, honor it
        // before falling back to implicit sequential continuation.
        const generated=rs.find(r=>N(r.from)===N(q.id)&&r.generatedSectionSequence);
        if(generated){
            const target=questions.find(x=>N(x.id)===N(generated.to));
            if(target)return target;
        }

        // 5) Default constructor behavior: continue through questions in the same
        // section, then enter the next non-empty section.
        const sameSection=questions.filter(x=>N(x.sectionId)===N(q.sectionId));
        const idx=sameSection.findIndex(x=>N(x.id)===N(q.id));
        if(idx>=0&&idx<sameSection.length-1)return sameSection[idx+1];
        const sectionIndex=sections.findIndex(s=>N(s.id)===N(q.sectionId));
        for(let i=Math.max(0,sectionIndex+1);i<sections.length;i++){
            const first=questions.find(x=>N(x.sectionId)===N(sections[i].id));
            if(first)return first;
        }
        return null;
    };

    // Section routes no longer require generated hidden rules; old generated records are removed
    // so they cannot keep blocking or falsely creating branches after upgrading an existing draft.
    window.rebuildGeneratedSectionSequences=function(){rules=rules.filter(r=>!isGenerated(r));};
    window.deleteRule=function(id){
        const target=rules.find(r=>N(r.id)===N(id));if(!target)return;
        if(target.sectionGroupId){rules=rules.filter(r=>r.sectionGroupId!==target.sectionGroupId)}
        else rules=rules.filter(r=>N(r.id)!==N(id));
        render();
    };

    // Remove legacy generated edges once, then keep the new renderer active.
    rules=rules.filter(r=>!isGenerated(r));
    renderNodes = window.renderNodes;
    renderSvg = window.renderSvg;
    getOutPort = window.getOutPort;
    getTopPort = window.getTopPort;
    getInPort = window.getInPort;
    if(typeof render==='function' && document.getElementById('builderScreen'))setTimeout(()=>render(),0);
})();

/* ================= v63 — robust section creation ================= */
(function(){
    // Final section-creation implementation. Earlier versions wrapped addSection
    // several times, which made the action fragile. Keep one deterministic entry point.
    window.addSection=function(title){
        if(!Array.isArray(sections)) sections=[];
        if(!Number.isFinite(Number(nextSId)) || Number(nextSId)<1){
            nextSId=Math.max(0,...sections.map(s=>Number(s.id)||0))+1;
        }
        const section={
            id:Number(nextSId++),
            title:String(title??'').trim() || `Раздел ${sections.length+1}`,
            description:'',
            collapsed:false
        };
        sections.push(section);
        selectedSectionId=section.id;
        selectedQuestionId=null;
        render();
        return section;
    };

    // Make sure the final add-question action resolves the active section after
    // a freshly created section, even if no question is selected yet.
    window.addQuestionToActiveSection=function(){
        const valid=new Set((sections||[]).map(s=>Number(s.id)));
        let sid=Number(selectedSectionId);
        if(!valid.has(sid)) sid=sections[0]?Number(sections[0].id):null;
        if(!sid){
            const section=window.addSection('Основной раздел');
            sid=Number(section.id);
        }
        return window.addQuestion(sid);
    };

    // Keep section context authoritative for per-section buttons after each render.
    const bindSectionButtonsV63=()=>{
        document.querySelectorAll('.structure-section').forEach(wrap=>{
            const head=wrap.querySelector('.section-head');
            const input=head?.querySelector('.section-title-wrap input[data-section-id]');
            const sid=input?Number(input.dataset.sectionId):NaN;
            if(!Number.isFinite(sid))return;
            const add=wrap.querySelector('.section-add-question');
            if(add){
                add.onclick=(e)=>{e?.preventDefault?.();e?.stopPropagation?.();selectedSectionId=sid;window.addQuestion(sid);};
            }
        });
    };
    const baseRender=window.render;
    if(typeof baseRender==='function'){
        window.render=function(){
            const result=baseRender();
            bindSectionButtonsV63();
            return result;
        };
    }
    document.addEventListener('DOMContentLoaded',bindSectionButtonsV63);
})();

/* ================= v66 — restore v59 section-frame rendering ================= */
(function(){
    const SECTION_SIDE_PAD = 36;
    const SECTION_TOP_PAD = 64;
    const SECTION_BOTTOM_GAP = 26;
    const DEFAULT_Q_WIDTH = 285;
    const DEFAULT_Q_HEIGHT = 205;

    function n(v){ return Number(v)||0; }
    function questionDomRect(q){
        /* v269: покадровый кэш размеров карточки, см. window.hdCardSize. */
        if(typeof window.hdCardSize==='function'){
            const size=window.hdCardSize(q.id,DEFAULT_Q_WIDTH,DEFAULT_Q_HEIGHT);
            return {x:q.x,y:q.y,w:size.w,h:size.h};
        }
        const el=document.querySelector(`.node[data-id="${q.id}"]`);
        return {
            x:q.x,
            y:q.y,
            w:el?.offsetWidth||DEFAULT_Q_WIDTH,
            h:el?.offsetHeight||DEFAULT_Q_HEIGHT
        };
    }
    function sectionBounds(s){
        const qs=questions.filter(q=>n(q.sectionId)===n(s.id));
        if(!qs.length) return null;
        const rects=qs.map(questionDomRect);
        const minX=Math.min(...rects.map(r=>r.x));
        const maxX=Math.max(...rects.map(r=>r.x+r.w));
        const minY=Math.min(...rects.map(r=>r.y));
        const maxY=Math.max(...rects.map(r=>r.y+r.h));
        return {
            left:Math.max(10,minX-SECTION_SIDE_PAD),
            top:Math.max(10,minY-SECTION_TOP_PAD),
            width:Math.max(320,maxX-minX+SECTION_SIDE_PAD*2),
            height:Math.max(170,maxY-minY+SECTION_TOP_PAD+SECTION_BOTTOM_GAP)
        };
    }
    function emptySectionPosition(index, rendered){
        const w=320,h=205,GAP=24;
        // A section without questions stacks under the first (main) section, in the
        // same column, so new sections grow downward instead of jumping to a free slot.
        if(rendered.length){
            const first=rendered[0];
            const column=rendered.filter(r=>Math.abs(r.left-first.left)<=w*0.6);
            const bottom=Math.max(...column.map(r=>r.top+r.height));
            return {x:first.left,y:Math.max(120,Math.round(bottom+GAP))};
        }
        for(let row=0;row<10;row++){
            for(let col=0;col<9;col++){
                const x=70+col*360, y=120+row*290;
                const candidate={left:x,top:y,width:w,height:h};
                const overlap=rendered.some(r=>!(candidate.left+candidate.width+18<=r.left || r.left+r.width+18<=candidate.left || candidate.top+candidate.height+18<=r.top || r.top+r.height+18<=candidate.top));
                if(!overlap)return {x,y};
            }
        }
        return {x:70+index*360,y:120+index*290};
    }

    function renderNodesRestored(){
        const stage=document.getElementById('canvasStage');
        if(!stage)return;
        stage.querySelectorAll('.node,.section-canvas-label,.section-canvas-block').forEach(el=>el.remove());

        // Questions first: section frames are deliberately placed behind them, like v59.
        questions.forEach(q=>{
            const node=document.createElement('div');
            node.className='node'+(n(q.id)===n(selectedQuestionId)?' selected':'');
            node.style.left=q.x+'px';
            node.style.top=q.y+'px';
            node.dataset.id=q.id;
            const commonDisabled=(typeof hasAnswerOutputs==='function'&&hasAnswerOutputs(q.id)) || (typeof hasCondition==='function'&&hasCondition(q.id));
            const optionDisabled=(typeof hasCondition==='function'&&hasCondition(q.id));
            const portsHtml=getPorts(q).map(port=>{
                const disabled=optionDisabled;
                return `<div class="port-row"><span class="port-label">${escapeHtml(truncate(port.label,24))}</span><div class="port-dot${disabled?' disabled':''}" data-port="out" data-id="${q.id}" data-option-index="${port.index==null?'':port.index}" data-answer="${escapeAttr(port.answer)}" title="${disabled?'Выход по варианту недоступен':'Выход по варианту'}"></div></div>`;
            }).join('');
            node.innerHTML=`<div class="port-in" data-port="in" data-id="${q.id}" title="Вход в вопрос"></div><div class="port-out-top${commonDisabled?' disabled':''}" data-port="out-top" data-id="${q.id}" title="${commonDisabled?'Общий выход недоступен':'Общий выход из вопроса'}"></div><div class="node-label">Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id}</div><div class="node-sublabel">${escapeHtml(q.text||'Введите текст вопроса')}</div><div class="node-ports">${portsHtml}</div>`;
            node.addEventListener('mousedown',startDragNode);
            stage.appendChild(node);
        });

        const rendered=[];
        sections.forEach((s,i)=>{
            const qs=questions.filter(q=>n(q.sectionId)===n(s.id));
            let b=sectionBounds(s);
            if(!b){
                const p=emptySectionPosition(i,rendered);
                b={left:p.x,top:p.y,width:320,height:205};
            }
            const block=document.createElement('div');
            block.className='section-canvas-block section-block-'+(i%6);
            block.dataset.sectionId=s.id;
            block.style.left=b.left+'px';
            block.style.top=b.top+'px';
            block.style.width=b.width+'px';
            block.style.height=b.height+'px';
            block.style.zIndex='0';
            const last=qs[qs.length-1];
            const sectionOutDisabled=!last;
            block.innerHTML=`<div class="section-connect-port${sectionOutDisabled?' disabled':''}" data-section-id="${s.id}" title="${sectionOutDisabled?'Выход раздела недоступен':'Выход из раздела'}"></div><div class="section-input-port" data-section-id="${s.id}" title="Вход в раздел"></div><div class="section-canvas-label section-block-label-${i%6}"><span>${String(i+1).padStart(2,'0')}</span><div><b>${escapeHtml(s.title)}</b><small>Раздел · ${qs.length} ${plural(qs.length,'вопрос','вопроса','вопросов')}</small></div></div>`;
            stage.appendChild(block);
            // Use the exported v57-compatible section drag handler.
            // The final renderer is in another IIFE, so a direct reference to
            // the block-scoped function would throw and stop rendering later sections.
            const sectionDragHandler = window.startSectionDrag;
            if(typeof sectionDragHandler==='function'){
                block.onmousedown=sectionDragHandler;
                block.ontouchstart=function(e){
                    if(e.touches.length!==1)return;
                    const t=e.touches[0];
                    sectionDragHandler({target:e.target,currentTarget:block,clientX:t.clientX,clientY:t.clientY,preventDefault:()=>e.preventDefault(),stopPropagation:()=>e.stopPropagation()});
                };
            }
            rendered.push(b);
        });
    }

    window.renderNodes=renderNodesRestored;
    renderNodes=renderNodesRestored;

    window.updateSectionBounds=function(sectionId){
        const s=sections.find(x=>n(x.id)===n(sectionId));
        if(!s)return;
        const block=document.querySelector(`.section-canvas-block[data-section-id="${s.id}"]`);
        if(!block)return;
        const b=sectionBounds(s);
        if(!b)return;
        block.style.left=b.left+'px';
        block.style.top=b.top+'px';
        block.style.width=b.width+'px';
        block.style.height=b.height+'px';
    };

    if(typeof render==='function' && document.getElementById('builderScreen')){
        requestAnimationFrame(()=>render());
    }
})();


