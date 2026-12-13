/* HealthDiary v120 — scoring settings UI and preview details. */
(function(){
  'use strict';
  function esc(v){return String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));}
  function renderIssues(target, validation){
    const icon={error:'×',warning:'!',info:'i'};
    target.innerHTML=`<div class="hd119-validation-summary ${validation.ok?'is-ok':'has-errors'}"><b>${validation.ok?'Критических ошибок нет':'Найдены ошибки настройки'}</b><span>Ошибок: ${validation.summary.errors} · Предупреждений: ${validation.summary.warnings}</span></div>`+
      (validation.issues.length?`<ul class="hd119-issue-list">${validation.issues.map(x=>`<li class="hd119-issue ${x.level}"><span>${icon[x.level]||'·'}</span><div><b>${x.level==='error'?'Ошибка':x.level==='warning'?'Предупреждение':'Подсказка'}</b><p>${esc(typeof hdLocalizeQuestionCodes==='function'?hdLocalizeQuestionCodes(x.message):x.message)}</p></div></li>`).join('')}</ul>`:'<p class="hd119-no-issues">Структура подсчёта прошла базовую проверку.</p>');
  }
  function runValidationUI(){
    const out=document.getElementById('hd119-validation-result');if(!out)return;
    const result=window.HealthDiaryScoringEngine.validate({questions:window.questions||questions,scoring:window.surveyMeta?.scoring||surveyMeta.scoring,methodology:window.surveyMeta?.methodology||surveyMeta.methodology,instrument:window.surveyMeta?.instrument||{} });renderIssues(out,result);
  }
  function runTestsUI(){
    const out=document.getElementById('hd119-tests-result');if(!out)return;
    const result=window.HealthDiaryScoringEngine.runTests();out.innerHTML=`<div class="hd119-test-summary ${result.ok?'is-ok':'has-errors'}"><b>${result.ok?'Все тесты пройдены':'Есть ошибки в движке'}</b><span>${result.passed} из ${result.total}</span></div><ul class="hd119-test-list">${result.cases.map(x=>`<li class="${x.pass?'pass':'fail'}"><span>${x.pass?'✓':'×'}</span><div><b>${esc(x.name)}</b><small>${esc(x.detail)}</small></div></li>`).join('')}</ul>`;
  }
  function attachTools(){
    const body=document.getElementById('v110-score-content')||document.getElementById('scorePanel104Body');if(!body||body.querySelector('.hd119-engine-tools'))return;
    const box=document.createElement('section');box.className='hd119-engine-tools';
    box.innerHTML=`<div class="hd119-engine-head"><span class="hd119-engine-icon">✓</span><div><b>Проверка медицинской методики</b><small>Проверка структуры, формул, субшкал, нормировки и порогов.</small></div></div>
      <label class="hd119-missing-policy"><span><b>Пропущенные ответы</b><small>Определяет, можно ли интерпретировать неполный результат.</small></span><select id="hd119-missing-policy"><option value="ignore">Игнорировать в среднем</option><option value="zero">Считать как 0</option><option value="requireAll">Требовать все ответы</option></select></label>
      <div class="hd119-engine-actions"><button type="button" id="hd119-validate-btn">Проверить методику</button><button type="button" id="hd119-tests-btn">Запустить тесты движка</button></div>
      <div id="hd119-validation-result" aria-live="polite"></div><div id="hd119-tests-result" aria-live="polite"></div>
      <p class="hd119-engine-note">Проверка выявляет технические несоответствия и не подтверждает клиническую валидность или право использования методики.</p>`;
    body.appendChild(box);
    const s=(window.surveyMeta?.scoring||surveyMeta.scoring||{});document.getElementById('hd119-missing-policy').value=s.missingPolicy||'ignore';
    document.getElementById('hd119-missing-policy').addEventListener('change',e=>{const score=window.surveyMeta?.scoring||surveyMeta.scoring;score.missingPolicy=e.target.value;});
    document.getElementById('hd119-validate-btn').addEventListener('click',runValidationUI);
    document.getElementById('hd119-tests-btn').addEventListener('click',runTestsUI);
    runValidationUI();
  }
  const open=window.openScoring104;
  if(typeof open==='function')window.openScoring104=function(){open.apply(this,arguments);setTimeout(attachTools,0);};
  if(typeof window.openScoring104==='function'&&document.readyState!=='loading'){
    // No auto-opening of UI; only expose the engine until the user opens the scoring dialog.
  }
  document.addEventListener('click',e=>{if(e.target?.closest?.('#scorePanel104 .modal-close,#scorePanel104 .v104-score-actions button,#scorePanel104 .v110-modal-close'))setTimeout(attachTools,0);});

  function enhancePreviewResult(){
    const content=document.getElementById('previewContent');if(!content||!content.querySelector('.v104-score-finish')||content.querySelector('.hd119-result-details'))return;
    let result;try{result=window.calculateScoring104(previewState.answers||{});}catch(e){return;}
    const box=document.createElement('section');box.className='hd119-result-details';
    if(result.error){const score=content.querySelector('.v104-result-main strong');if(score)score.textContent='Ошибка расчёта';const cutoff=content.querySelector('.v104-result-cutoff');if(cutoff)cutoff.remove();}
    const rows=Object.values(result.questions||{}).map(q=>`<div class="hd119-result-row"><span><b>Q${esc(typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id)}</b> ${esc(q.question)}</span><small>${q.answered&&q.raw!==null?`Исходный балл: ${Number(q.raw).toFixed(2)} · с коэффициентом: ${Number(q.weighted).toFixed(2)}`:'Не рассчитан (пропуск или неподдерживаемый ответ)'}</small></div>`).join('');
    const subscales=(result.subscales||[]).map(x=>`<div class="hd119-result-row"><span>${esc(x.name)}</span><small>Сумма: ${Number.isFinite(Number(x.raw))&&x.raw!==null?Number(x.raw).toFixed(2):'—'} · итог с коэффициентом: ${Number.isFinite(Number(x.score))&&x.score!==null?Number(x.score).toFixed(2):'—'}${x.total?` · заполнено ${x.answered}/${x.total}`:''}</small></div>`).join('');
    const policyLabels={ignore:'игнорировать пропуски',zero:'считать пропуски как 0',requireAll:'требовать все ответы'};
    const policyLabel=policyLabels[result.missingPolicy]||result.missingPolicy||'игнорировать пропуски';
    box.innerHTML=`<h3>Детализация расчёта</h3><p class="hd119-result-meta">Учтено ответов: ${result.answeredCount??0} из ${result.questionCount??0} · Пропуски: ${esc(policyLabel)}</p>${result.interpretationSuppressed?'<div class="hd119-result-warning">Не все вопросы заполнены. Интерпретация скрыта, поскольку выбран режим «Требовать все ответы».</div>':''}<div class="hd119-result-section"><b>Вклад вопросов</b>${rows||'<small>Нет данных для расчёта.</small>'}</div>${subscales?`<div class="hd119-result-section"><b>Субшкалы</b>${subscales}</div>`:''}${result.error?`<div class="hd119-result-warning">${esc(result.error)}</div>`:''}<small class="hd119-result-disclaimer">Техническая детализация предпросмотра. Это не подтверждение клинической валидности результата.</small>`;
    content.querySelector('.v104-score-finish')?.appendChild(box);
  }
  const previewContent=document.getElementById('previewContent');
  if(previewContent&&typeof MutationObserver!=='undefined')new MutationObserver(()=>setTimeout(enhancePreviewResult,0)).observe(previewContent,{childList:true,subtree:true});
})();
