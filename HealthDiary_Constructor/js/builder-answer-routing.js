/* HealthDiary module: Answer-specific routing, answer-port state and section entry behavior.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v89 — visible section input, target-only ================= */
(function(){
    // A section has a visible LEFT input marker, but it is deliberately non-interactive.
    // The section itself remains the real hit target. This prevents the visual port from
    // stealing mouse events from a question connection while keeping the endpoint clear.
    function ensureSectionInputPorts(){
        document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
            const sid=block.dataset.sectionId;
            if(!sid)return;
            let input=block.querySelector('.section-input-port');
            if(!input){
                input=document.createElement('div');
                input.className='section-input-port';
                input.dataset.sectionId=sid;
                input.title='Вход в раздел';
                block.appendChild(input);
            }
            input.style.pointerEvents='none';
            input.style.display='block';
        });
    }

    const previousRenderNodes=window.renderNodes;
    if(typeof previousRenderNodes==='function'){
        window.renderNodes=function(){
            previousRenderNodes();
            ensureSectionInputPorts();
        };
        renderNodes=window.renderNodes;
    }

    // Make the section input a purely visual target marker; never a drag source.
    const stage=document.getElementById('canvasStage');
    if(stage){
        stage.querySelectorAll('.section-input-port').forEach(el=>{
            el.style.pointerEvents='none';
            el.style.display='block';
        });
    }

    // When a question is connected TO a section, keep the source question's section
    // completely untouched; only the source question's own outgoing rule is changed.
    // The existing unified controller already has this behavior. This wrapper exists
    // solely to document/enforce the invariant without changing section geometry.
    const originalCommit=window.__hdCommitQuestionToSection;

    requestAnimationFrame(()=>ensureSectionInputPorts());
})();


/* ================= v90 — answer routing + explicit section entry ================= */
(function(){
    /*
      1) Answer ports:
         A question may have either a common output or answer-specific outputs.
         If a common output already exists, starting the first answer connection
         intentionally converts that output to answer-specific routing. This is
         especially important for the first/main section, where an existing
         continuation may otherwise make every answer port appear unavailable.

      2) Section entry:
         The LEFT marker is a real target marker. It is never a source. Dropping
         a connection on the marker or anywhere on the section frame targets the
         section's first question without changing the source section/question.
    */
    function refreshSectionInputsV90(){
        document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
            const sid=block.dataset.sectionId;
            if(!sid)return;
            let input=block.querySelector('.section-input-port');
            if(!input){
                input=document.createElement('div');
                input.className='section-input-port';
                input.dataset.sectionId=sid;
                input.title='Вход в раздел';
                block.appendChild(input);
            }
            input.style.display='block';
            input.style.pointerEvents='auto';
        });
    }

    const prevRenderNodesV90=window.renderNodes;
    if(typeof prevRenderNodesV90==='function'){
        window.renderNodes=function(){
            prevRenderNodesV90();
            refreshSectionInputsV90();
        };
        renderNodes=window.renderNodes;
    }

    const stage=document.getElementById('canvasStage');
    if(stage){
        // Do not allow the input marker to become a drag source.
        stage.addEventListener('mousedown',e=>{
            const input=e.target.closest?.('.section-input-port');
            if(!input)return;
            // Let the unified connection controller resolve it as a section target,
            // but never initiate a connection from the marker itself.
            e.stopPropagation();
        },true);

        // The unified controller's hitTarget already resolves the containing section.
        // Keep the marker above the frame so the entry point is visually unambiguous.
        refreshSectionInputsV90();
    }

    requestAnimationFrame(refreshSectionInputsV90);
})();


/* ================= v91 — answer ports are always usable ================= */
(function(){
  function enableAnswerPortsV91(){
    document.querySelectorAll('#canvasStage .node .port-dot').forEach(port=>{
      port.classList.remove('disabled');
      port.title='Потянуть связь от варианта ответа';
    });
    // The left marker is a target only; never let it become a source.
    document.querySelectorAll('#canvasStage .section-input-port').forEach(input=>{
      input.style.pointerEvents='auto';
      input.style.display='block';
    });
  }
  const previous=window.renderNodes;
  if(typeof previous==='function'){
    window.renderNodes=function(){
      previous();
      enableAnswerPortsV91();
    };
    renderNodes=window.renderNodes;
  }
  requestAnimationFrame(enableAnswerPortsV91);
})();

/* ================= v92 — real section entry + reliable answer drag ================= */
(function(){
    const N=v=>Number(v)||0;
    const stage=document.getElementById('canvasStage');
    if(!stage)return;

    /*
      v84 installed a MutationObserver which removes .section-input-port nodes.
      Do not fight that observer: the section itself is the real target, while
      this pseudo-element is the persistent, clickable visual entry marker.
    */
    function installSectionEntryMarkers(){
        document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
            block.classList.add('has-section-entry');
        });
    }

    /* Make the entire answer row a reliable connection source. The visual line
       still starts at the exact option dot through sourcePoint()/optionPoint(). */
    stage.addEventListener('mousedown',function(e){
        const row=e.target.closest?.('#canvasStage .port-row');
        if(!row)return;
        const port=row.querySelector('.port-dot');
        const node=row.closest('.node');
        if(!port||!node)return;
        if(port.classList.contains('disabled')){
            showToast('Выход по варианту недоступен');
            e.preventDefault(); e.stopImmediatePropagation();
            return;
        }
        const qid=N(node.dataset.id);
        const q=questions.find(x=>N(x.id)===qid);
        if(!q)return;
        beginAnswerV92({
            mode:'option',
            fromId:qid,
            answer:port.dataset.answer||'',
            optionIndex:port.dataset.optionIndex===''?null:N(port.dataset.optionIndex)
        },e);
    },true);

    /* Reuse the unified controller's connection start by dispatching a synthetic
       event onto the exact port. This keeps all existing validation/finish logic. */
    function beginAnswerV92(c,e){
        const starter=window.__hdBeginConnectionV85;
        if(typeof starter!=='function')return;
        starter(c,e);
    }

    /* If a section has no actual marker because the legacy observer removed it,
       the pseudo-marker remains visible and the existing hitTarget() resolves
       the section frame as the target. */
    installSectionEntryMarkers();
    /* v270: renderSvg() переписывает #svgLayer.innerHTML на каждом кадре
       перетаскивания, а слой лежит внутри #canvasStage — наблюдатель по stage
       срабатывал на перерисовку стрелок и заново обходил маркеры разделов.
       Мутации только внутри слоя связей пропускаем: карточки и рамки они не меняют. */
    const observer=new MutationObserver(records=>{
        if(records.every(r=>r.target&&r.target.closest&&r.target.closest('#svgLayer')))return;
        installSectionEntryMarkers();
    });
    observer.observe(stage,{childList:true,subtree:true});
    requestAnimationFrame(installSectionEntryMarkers);
})();


/* ================= v94 — single section input + used answer state ================= */
(function(){
    const stage=document.getElementById('canvasStage');
    if(!stage)return;
    const N=v=>Number(v)||0;

    function rulesList(){
        return Array.isArray(window.rules)?window.rules:(typeof rules!=='undefined'?rules:[]);
    }

    // There must be exactly ONE input marker per section. Older compatibility
    // layers could append another marker after render; remove all duplicates.
    function normalizeSectionInputs(){
        stage.querySelectorAll('.section-canvas-block').forEach(block=>{
            const inputs=[...block.querySelectorAll(':scope > .section-input-port')];
            if(!inputs.length)return;
            inputs.slice(1).forEach(el=>el.remove());
            const input=inputs[0];
            input.dataset.sectionId=block.dataset.sectionId;
            input.style.display='block';
            input.style.pointerEvents='auto';
            input.title='Вход в раздел';
        });
    }

    // A variant is visually marked when it already owns an outgoing answer rule.
    // The state is derived from the actual rules, so it also clears automatically
    // after that connection is deleted.
    function refreshUsedAnswerPorts(){
        const rs=rulesList();
        stage.querySelectorAll('.port-dot[data-option-index]').forEach(port=>{
            const id=N(port.dataset.id);
            const idx=port.dataset.optionIndex===''?null:N(port.dataset.optionIndex);
            const answer=port.dataset.answer||'';
            const used=rs.some(r=>N(r.from)===id && !r.isFromTop && !r.generatedSectionSequence &&
                (idx!=null ? N(r.optionIndex)===idx : (r.answer||'')===answer));
            port.classList.toggle('connection-option-used',used);
            port.title=used?'Вариант уже связан — потянуть для изменения связи':'Потянуть связь от варианта ответа';
        });
    }

    function refresh(){normalizeSectionInputs();refreshUsedAnswerPorts();}
    /* v270: см. комментарий выше — перерисовка стрелок не повод перебирать
       все порты вариантов ответа (это querySelectorAll + classList на каждый кадр). */
    const observer=new MutationObserver(records=>{
        if(records.every(r=>r.target&&r.target.closest&&r.target.closest('#svgLayer')))return;
        refresh();
    });
    observer.observe(stage,{childList:true,subtree:true});
    const oldRender=window.renderNodes;
    if(typeof oldRender==='function'){
        window.renderNodes=function(){oldRender();requestAnimationFrame(refresh);};
        renderNodes=window.renderNodes;
    }
    requestAnimationFrame(refresh);
    setTimeout(refresh,100);
    setTimeout(refresh,300);
})();


/* ================= v97 — final answer-state renderer + single section input ================= */
(function(){
  const stage=document.getElementById('canvasStage');
  if(!stage)return;

  function isCommonConnection(qid){
    /* `rules` is the live builder state. `window.rules` is not assigned by the
       editor, so consulting it leaves the visual state stale. */
    return Array.isArray(rules) && rules.some(r=>
      Number(r.from)===Number(qid) &&
      !!r.isFromTop &&
      r.kind!=='condition' &&
      !r.generatedSectionSequence
    );
  }

  function applyAnswerState(){
    stage.querySelectorAll('.node').forEach(node=>{
      const qid=Number(node.dataset.id);
      const disabled=isCommonConnection(qid);
      node.querySelectorAll('.port-row').forEach(row=>{
        const port=row.querySelector('.port-dot');
        if(!port)return;
        port.classList.toggle('answer-common-disabled',disabled);
        row.classList.toggle('answer-common-disabled-row',disabled);
        /* Reuse the canonical disabled class too: the connection controller
           checks this class before starting a drag. */
        port.classList.toggle('disabled',disabled);
        if(disabled){
          port.setAttribute('aria-disabled','true');
          port.title='Варианты недоступны: у вопроса задана общая связь';
        }else{
          port.removeAttribute('aria-disabled');
          /* Do not erase a different disabled state produced by conditional
             logic or another controller. */
          if(!port.classList.contains('disabled'))port.title='Потянуть связь от варианта ответа';
        }
      });
    });
  }

  function normalizeSectionInputsFinal(){
    stage.querySelectorAll('.section-canvas-block').forEach(block=>{
      const inputs=[...block.children].filter(el=>el.classList?.contains('section-input-port'));
      inputs.slice(1).forEach(el=>el.remove());
      const input=inputs[0];
      if(input){
        input.dataset.sectionId=block.dataset.sectionId;
        input.style.display='block';
        input.style.pointerEvents='auto';
      }
    });
  }

  const previous=window.renderNodes;
  if(typeof previous==='function'){
    window.renderNodes=function(){
      previous();
      normalizeSectionInputsFinal();
      applyAnswerState();
    };
    renderNodes=window.renderNodes;
  }

  /* v270: applyAnswerState() обходит все карточки и порты. Перерисовка слоя
     связей (каждый кадр перетаскивания) к этому отношения не имеет. */
  const observer=new MutationObserver(records=>{
    if(records.every(r=>r.target&&r.target.closest&&r.target.closest('#svgLayer')))return;
    normalizeSectionInputsFinal();
    applyAnswerState();
  });
  observer.observe(stage,{childList:true,subtree:true});
  requestAnimationFrame(()=>{normalizeSectionInputsFinal();applyAnswerState();});
})();


