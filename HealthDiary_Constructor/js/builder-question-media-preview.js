/* HealthDiary module: Inline question/answer editing, media, preview and recurrence-related UI.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v100 — inline card editing, media, multi-answer option, schedule ================= */
(function(){
    const stage=document.getElementById('canvasStage');

    /* ---------- helpers ---------- */
    function N(v){return Number(v)||0}
    function liveRules(){return Array.isArray(rules)?rules:[]}
    function selectedQ(){return questions.find(q=>N(q.id)===N(selectedQuestionId))||null}
    function stopEditorEvent(e){
        e.stopPropagation();
        e.stopImmediatePropagation?.();
    }
    function resizeEditor(el){
        if(!el)return;
        el.style.height='auto';
        el.style.height=Math.max(44,Math.min(140,el.scrollHeight))+'px';
    }
    window.toggleCustomAnswerOption=function(enabled){
        const q=selectedQ(); if(!q)return;
        q.allowCustomOption=!!enabled;
        render();
    };

    /* ---------- image storage ---------- */
    function compressQuestionImage(file,done){
        if(!file || !file.type.startsWith('image/')){showToast('Выберите изображение');return}
        if(file.size>8*1024*1024){showToast('Изображение слишком большое. Максимум 8 МБ.');return}
        const reader=new FileReader();
        reader.onload=function(){
            const img=new Image();
            img.onload=function(){
                const maxW=1000,maxH=700;
                const ratio=Math.min(1,maxW/img.naturalWidth,maxH/img.naturalHeight);
                const w=Math.max(1,Math.round(img.naturalWidth*ratio));
                const h=Math.max(1,Math.round(img.naturalHeight*ratio));
                const canvas=document.createElement('canvas');
                canvas.width=w;canvas.height=h;
                const ctx=canvas.getContext('2d');
                if(!ctx){done(reader.result);return}
                ctx.fillStyle='#ffffff';ctx.fillRect(0,0,w,h);
                ctx.drawImage(img,0,0,w,h);
                done(canvas.toDataURL('image/jpeg',0.84));
            };
            img.onerror=function(){done(reader.result)};
            img.src=reader.result;
        };
        reader.onerror=function(){showToast('Не удалось загрузить изображение')};
        reader.readAsDataURL(file);
    }
    window.removeQuestionImage=function(qid){
        const q=questions.find(x=>N(x.id)===N(qid));if(!q)return;
        q.image='';
        render();
        showToast('Изображение удалено');
    };
    function attachImageToQuestion(qid,file){
        const q=questions.find(x=>N(x.id)===N(qid));if(!q)return;
        compressQuestionImage(file,data=>{
            q.image=data;
            render();
            requestAnimationFrame(()=>{
                try{window.updateSectionBounds?.(q.sectionId)}catch (e) { console.warn('[hd] подавленное исключение', e); }
                scheduleSvg?.();
            });
            showToast('Изображение добавлено');
        });
    }

    /* Prevent the old stage capture connection handler from treating editor/media
       controls as connection sources. */
    document.addEventListener('mousedown',e=>{
        if(e.target.closest?.('.v100-card-editor')) stopEditorEvent(e);
        else if(e.target.closest?.('.v100-image-control')) e.stopPropagation();
    },true);
    document.addEventListener('click',e=>{
        if(e.target.closest?.('.v100-card-editor')) e.stopPropagation();
    },true);

    /* ---------- decorate final canvas cards ---------- */
    function decorateNode(node,q){
        if(!node||node.dataset.v100Decorated==='1')return;
        node.dataset.v100Decorated='1';
        q.allowCustomOption=!!q.allowCustomOption;
        q.image=q.image||'';
        node.classList.toggle('has-question-image',!!q.image);

        const sub=node.querySelector('.node-sublabel');
        if(sub){
            const editor=document.createElement('textarea');
            editor.className='node-question-editor v100-card-editor';
            editor.placeholder='Введите текст вопроса';
            editor.value=q.text||'';
            editor.rows=1;
            editor.addEventListener('mousedown',stopEditorEvent);
            editor.addEventListener('click',stopEditorEvent);
            editor.addEventListener('input',function(){
                q.text=this.value;
                resizeEditor(this);
                try{renderList()}catch (e) { console.warn('[hd] подавленное исключение', e); }
                try{window.updateSectionBounds?.(q.sectionId)}catch (e) { console.warn('[hd] подавленное исключение', e); }
                try{scheduleSvg?.()}catch (e) { console.warn('[hd] подавленное исключение', e); }
            });
            editor.addEventListener('focus',()=>resizeEditor(editor));
            sub.replaceWith(editor);
            resizeEditor(editor);
        }

        if(q.type==='single'||q.type==='multiple'){
            node.querySelectorAll('.port-row').forEach((row,i)=>{
                const label=row.querySelector('.port-label');
                if(!label)return;
                const editor=document.createElement('input');
                editor.type='text';
                editor.className='node-option-editor v100-card-editor';
                editor.placeholder='Введите вариант ответа';
                editor.value=q.options?.[i]||'';
                editor.addEventListener('mousedown',stopEditorEvent);
                editor.addEventListener('click',stopEditorEvent);
                editor.addEventListener('input',function(){
                    const old=q.options?.[i]||'';
                    q.options[i]=this.value;
                    const port=row.querySelector('.port-dot');
                    if(port)port.dataset.answer=this.value;
                    liveRules().forEach(r=>{
                        if(N(r.from)===N(q.id)&&N(r.optionIndex)===N(i))r.answer=this.value;
                        else if(N(r.from)===N(q.id)&&r.optionIndex==null&&r.answer===old)r.answer=this.value;
                    });
                    try{scheduleSvg?.()}catch (e) { console.warn('[hd] подавленное исключение', e); }
                });
                editor.addEventListener('blur',()=>{
                    try{if(N(selectedQuestionId)===N(q.id))renderPanel()}catch (e) { console.warn('[hd] подавленное исключение', e); }
                });
                label.replaceWith(editor);
            });
        }

        /* Image upload UI is shown only after the right-panel switch is enabled.
           The important part here is that the media variable never escapes its
           creation block; one bad card must not stop decoration of all later cards. */
        if(q.image){
            const media=document.createElement('div');
            media.className='node-question-media';
            const img=document.createElement('img');
            img.alt='Изображение к вопросу';
            img.src=q.image;
            const copy=document.createElement('div');
            copy.className='node-question-media-copy';
            const title=document.createElement('strong');
            title.textContent='Изображение к вопросу';
            const hint=document.createElement('span');
            hint.textContent='Показывается пользователю вместе с вопросом';
            copy.append(title,hint);
            media.append(img,copy);
            node.querySelector('.node-question-editor')?.after(media);
            node.classList.add('has-question-image');
        }else if(q.imageUploadEnabled){
            const media=document.createElement('div');
            media.className='node-question-media node-question-upload-area';
            const label=document.createElement('label');
            label.className='node-image-upload-label v100-image-control';
            label.textContent='＋ Загрузить картинку';
            const input=document.createElement('input');
            input.type='file';
            input.accept='image/*';
            input.className='node-image-file-input v100-image-control';
            input.id='v102-image-'+q.id;
            input.addEventListener('change',e=>{
                const f=e.target.files?.[0];
                if(f)attachImageToQuestion(q.id,f);
                e.target.value='';
            });
            label.htmlFor=input.id;
            media.append(label,input);
            node.querySelector('.node-question-editor')?.after(media);
        }

        const ports=node.querySelector('.node-ports');
        if(ports)ports.style.marginTop='2px';
    }

    function decorateNodes(){
        if(!stage)return;
        stage.querySelectorAll('.node').forEach(node=>{
            const q=questions.find(x=>N(x.id)===N(node.dataset.id));
            if(q)decorateNode(node,q);
        });
        /* The image/media block increases card height. Re-tighten sections after
           decoration so frames always remain outside the question cards. */
        const sids=[...new Set(questions.map(q=>N(q.sectionId)).filter(Boolean))];
        sids.forEach(sid=>{try{window.updateSectionBounds?.(sid)}catch (e) { console.warn('[hd] подавленное исключение', e); }});
    }

    const prevRenderNodes=window.renderNodes||renderNodes;
    window.renderNodes=function(){
        prevRenderNodes?.();
        requestAnimationFrame(()=>{
            decorateNodes();
            requestAnimationFrame(()=>{
                const sids=[...new Set(questions.map(q=>N(q.sectionId)).filter(Boolean))];
                sids.forEach(sid=>{try{window.updateSectionBounds?.(sid)}catch (e) { console.warn('[hd] подавленное исключение', e); }});
                try{scheduleSvg?.()}catch (e) { console.warn('[hd] подавленное исключение', e); }
            });
        });
    };
    renderNodes=window.renderNodes;

    /* ---------- right-panel question image setting ---------- */
    window.toggleQuestionImageUpload=function(enabled){
        const q=selectedQ(); if(!q)return;
        q.imageUploadEnabled=!!enabled;
        render();
    };

    const prevRenderPanel=window.renderPanel||renderPanel;
    window.renderPanel=function(){
        prevRenderPanel?.();
        const q=selectedQ(),props=document.getElementById('properties');
        if(!q||!props)return;

        let mediaBox=props.querySelector('.question-media-setting');
        if(!mediaBox){
            mediaBox=document.createElement('div');
            mediaBox.className='question-media-setting';
            const head=props.querySelector('.question-panel-head');
            const firstField=head?.nextElementSibling;
            if(head&&firstField)firstField.before(mediaBox);
            else props.insertBefore(mediaBox,props.firstChild);
        }

        const enabled=!!q.imageUploadEnabled||!!q.image;
        mediaBox.innerHTML=`
          <label class="question-media-toggle">
            <span class="question-media-toggle-copy">
              <b>Возможность добавления картинки</b>
            </span>
            <input type="checkbox" ${enabled?'checked':''}
              onchange="toggleQuestionImageUpload(this.checked)">
            <span class="question-media-switch" aria-hidden="true"><span></span></span>
          </label>
          ${q.image?'<small class="question-media-current">Картинка уже прикреплена к вопросу.</small>':''}`;

        /* Keep the custom-answer setting synchronized with the selected question.
           The old implementation only inserted it once, so selection changes could
           leave the previous question's state visible. */
        const oldCustom=props.querySelector('.custom-answer-setting');
        if(oldCustom)oldCustom.remove();
        if(q.type==='multiple'){
            const card=props.querySelector('.logic-card');
            if(card){
                const box=document.createElement('div');
                box.className='custom-answer-setting';
                box.innerHTML=`<label><input type="checkbox" ${q.allowCustomOption?'checked':''} onchange="toggleCustomAnswerOption(this.checked)"><span>Разрешить «свой вариант ответа»</span></label><small>Пользователь сможет дописать собственный вариант, которого нет в списке.</small>`;
                card.parentNode.insertBefore(box,card);
            }
        }
    };
    renderPanel=window.renderPanel;

    /* ---------- custom answer in live preview ---------- */
    const prevLivePreview=window.renderLivePreview||renderLivePreview;
    function previewCustomValue(qid,value){
        const q=questions.find(x=>N(x.id)===N(qid));if(!q)return;
        const saved=Array.isArray(previewState.answers[qid])?previewState.answers[qid].filter(x=>!String(x).startsWith('__custom__:')):[];
        const v=String(value||'').trim();
        previewState.answers[qid]=v?[...saved,'__custom__:'+v]:saved;
        const btn=document.querySelector('.live-next');
        if(btn)btn.disabled=!previewCanProceed(q,previewState.answers[qid]);
    }
    function previewCanProceed(q,ans){
        if(q.type==='multiple'){
            return Array.isArray(ans)&&ans.length>0;
        }
        return !!ans || (Array.isArray(ans)&&ans.length>0);
    }
    window.renderLivePreview=function(){
        prevLivePreview?.();
        const q=questions.find(x=>N(x.id)===N(previewState?.currentId));
        const card=document.querySelector('.live-question-card');
        if(!q||!card)return;
        if(q.image){
            const mark=document.createElement('div');
            mark.className='live-question-image';
            const img=document.createElement('img');img.src=q.image;img.alt='Изображение к вопросу';
            mark.appendChild(img);
            const h2=card.querySelector('h2');
            if(h2)h2.parentNode.insertBefore(mark,h2);
        }
        if(q.type==='multiple'&&q.allowCustomOption){
            const wrap=document.createElement('label');
            wrap.className='live-custom-answer';
            const mark=document.createElement('span');
            mark.className='live-custom-answer-mark';
            mark.textContent='＋';
            const input=document.createElement('input');
            input.type='text';input.placeholder='Свой вариант ответа';
            input.className='v100-card-editor';
            const arr=Array.isArray(previewState.answers[q.id])?previewState.answers[q.id]:[];
            const found=arr.find(x=>String(x).startsWith('__custom__:'));
            input.value=found?String(found).slice('__custom__:'.length):'';
            input.addEventListener('mousedown',stopEditorEvent);
            input.addEventListener('click',stopEditorEvent);
            input.addEventListener('input',()=>previewCustomValue(q.id,input.value));
            wrap.append(mark,input);
            card.querySelector('.live-control')?.appendChild(wrap);
            const btn=document.querySelector('.live-next');
            if(btn)btn.disabled=!previewCanProceed(q,previewState.answers[q.id]);
        }
    };
    renderLivePreview=window.renderLivePreview;

    /* v149: расписание (включая режим «Несколько раз в день») живёт в
       app-creation-options-profile.js. Прежний дублирующий патч расписания
       удалён: он переопределял setScheduleMode/applySchedule/scheduleLabel
       и требовал минимум два времени, из-за чего интерфейс расходился с
       сохранённым meta.schedule. */

    requestAnimationFrame(()=>{
        try{decorateNodes()}catch (e) { console.warn('[hd] подавленное исключение', e); }
        try{window.refreshSchedulePicker?.()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    });
})();


