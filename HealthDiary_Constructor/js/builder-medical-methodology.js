/* HealthDiary module: Medical methodology metadata, scale presentation and methodology UI.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v118 — medical methodology toolkit ================= */
(function(){
  const METHOD_CATALOG = [
    {code:'ACQ',name:'Asthma Control Questionnaire (ACQ)',count:7,domains:['Симптомы','Применение бронходилататора','Функция лёгких / FEV₁'],method:'mean',note:'Стандартная версия включает показатель FEV₁, который может заполнять специалист. Сверьте выбранную версию и правила пропусков.'},
    {code:'AQLQ',name:'Asthma Quality of Life Questionnaire (AQLQ)',count:32,domains:['Симптомы','Ограничение активности','Эмоциональное состояние','Воздействие окружающей среды'],method:'mean',note:'Проверьте точную версию, формулировки и правила расчёта доменов.'},
    {code:'STARR-15',name:'STARR-15 (Global Airways)',count:15,domains:['Домен 1','Домен 2','Домен 3'],method:'sum',note:'Названия и состав доменов сверить с официальной спецификацией используемой версии.'},
    {code:'ECRHS',name:'ECRHS Screening Questionnaire',count:null,domains:['Респираторные симптомы'],method:'sum',note:'Подходит для бинарных пунктов и ветвления; проверьте используемую редакцию анкеты.'},
    {code:'MMSE',name:'MMSE',count:30,domains:['Ориентация','Регистрация','Внимание и счёт','Воспроизведение','Язык и конструктивные навыки'],method:'sum',note:'Часть заданий требует регламентированного проведения и оценки специалистом.'},
    {code:'MoCA',name:'MoCA',count:null,domains:['Зрительно-пространственные и исполнительные функции','Называние','Внимание','Речь','Абстракция','Отсроченное воспроизведение','Ориентация'],method:'sum',note:'Требуются соблюдение правил использования, обучение и специальные материалы; не загружайте защищённые материалы без разрешения.'},
    {code:'FAB',name:'Frontal Assessment Battery (FAB)',count:6,domains:['Концептуализация','Гибкость мышления','Моторное программирование','Чувствительность к интерференции','Ингибиторный контроль','Экологическая автономия'],method:'sum',note:'Оценка заданий должна соответствовать руководству и может требовать специалиста.'},
    {code:'VAS',name:'Visual Analogue Scale (VAS)',count:1,domains:['Интенсивность симптома'],method:'sum',note:'Используйте тип шкалы VAS и задайте крайние подписи и диапазон согласно протоколу.'},
    {code:'DN4',name:'Douleur Neuropathique 4 (DN4)',count:10,domains:['Описание симптомов','Клиническое обследование'],method:'sum',note:'DN4 включает вопросы пациенту и пункты клинического осмотра; не представляйте все пункты как самоопрос.'},
    {code:'FSS',name:'Fatigue Severity Scale (FSS)',count:9,domains:['Тяжесть усталости'],method:'mean',note:'Уточните способ агрегирования пунктов и порог для конкретной версии и популяции.'},
    {code:'MAS',name:'Modified Ashworth Scale (MAS)',count:null,domains:['Оценка спастичности'],method:'sum',note:'Обычно требует клинической оценки специалистом; пациентскую самооценку следует обозначать отдельно.'},
    {code:'ICIQ-UI-SF',name:'ICIQ-UI SF',count:4,domains:['Частота и объём симптомов','Влияние на повседневную жизнь'],method:'sum',note:'Используйте точную валидированную версию и официальные правила расчёта.'},
    {code:'OAB-q',name:'Overactive Bladder Questionnaire (OAB-q)',count:33,domains:['Выраженность симптомов','Влияние на качество жизни'],method:'domain',note:'Для доменов могут требоваться преобразование и нормировка; сверить руководство.'},
    {code:'N-QoL',name:'Nocturia Quality of Life Questionnaire (N-QoL)',count:13,domains:['Домен качества жизни 1','Домен качества жизни 2'],method:'domain',note:'Названия доменов и преобразование баллов сверить с руководством выбранной версии.'},
    {code:'ESS',name:'Eckardt Symptom Score',count:4,domains:['Дисфагия','Регургитация','Боль в груди','Потеря веса'],method:'sum',note:'Четыре компонента оцениваются по утверждённым категориям; пороги задавайте по выбранному протоколу.'},
    {code:'NEQOL',name:'Northwestern Esophageal Quality of Life Scale (NEQOL)',count:14,domains:['Качество жизни при заболевании пищевода'],method:'domain',note:'Сверьте официальную структуру, кодирование и правила интерпретации.'},
    {code:'EQ-5D',name:'EQ-5D',count:5,domains:['Подвижность','Уход за собой','Повседневная активность','Боль / дискомфорт','Тревога / депрессия'],method:'domain',note:'Также предусмотрите отдельную VAS. Требуется проверить условия лицензии и версию инструмента.'},
    {code:'FINDRISC',name:'FINDRISC',count:8,domains:['Риск сахарного диабета 2 типа'],method:'sum',note:'Для возраста, ИМТ, окружности талии и других факторов используйте точные категории и баллы выбранной версии.'},
    {code:'SF-36',name:'SF-36',count:36,domains:['Физическое функционирование','Ролевое физическое функционирование','Боль','Общее здоровье','Жизнеспособность','Социальное функционирование','Ролевое эмоциональное функционирование','Психическое здоровье'],method:'domain',note:'Обратное кодирование и преобразование шкал должны соответствовать лицензированной версии.'},
    {code:'HADS',name:'Hospital Anxiety and Depression Scale (HADS)',count:14,domains:['Тревога','Депрессия'],method:'sum',note:'Субшкалы считаются отдельно; пороги интерпретации должны соответствовать валидированной версии.'}
  ];
  const esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
  const q118=()=>questions.find(q=>Number(q.id)===Number(selectedQuestionId))||null;

  /* ================= v141 — единое ядро типов медицинских инструментов ================= */
  const INSTRUMENT_TYPES=[
    {type:'questionnaire',name:'Пациентский опросник',hint:'Ответы, баллы, субшкалы и интерпретация по диапазонам.'},
    {type:'calculator',name:'Расширенный вычислитель',hint:'Формулы, веса, промежуточные переменные и контрольные примеры.'},
    {type:'diary',name:'Дневник наблюдений',hint:'Повторные измерения по расписанию, цели и график.'},
    {type:'clinical',name:'Врачебная интерпретация',hint:'Разделение данных пациента и подтверждённых сведений врача.'}
  ];
  const NUMERIC_TYPES=['number','scale','likert'];
  function instrumentLabel(type){return INSTRUMENT_TYPES.find(x=>x.type===type)?.name||'Пациентский опросник';}
  function ensureInstrument(){
    if(!surveyMeta.instrument||typeof surveyMeta.instrument!=='object')surveyMeta.instrument={type:'questionnaire'};
    const instrument=surveyMeta.instrument;
    if(!instrument.type)instrument.type='questionnaire';
    if(!instrument.diary||typeof instrument.diary!=='object')instrument.diary={};
    const diary=instrument.diary;
    for(const [key,value] of Object.entries({frequency:'daily',timesPerDay:1,periodDays:14,shareWithDoctor:true,fields:[]}))if(diary[key]==null)diary[key]=value;
    if(!Array.isArray(diary.fields))diary.fields=[];
    if(!instrument.clinical||typeof instrument.clinical!=='object')instrument.clinical={};
    const clinical=instrument.clinical;
    for(const [key,value] of Object.entries({algorithmVersion:'',algorithmDate:'',algorithmSource:'',rationaleRequired:true,requireConfirmation:true}))if(clinical[key]==null)clinical[key]=value;
    return instrument;
  }
  function numericQuestions(){return questions.filter(q=>NUMERIC_TYPES.includes(q.type));}
  function diaryFieldOf(questionId){return ensureInstrument().diary.fields.find(field=>String(field.questionId)===String(questionId))||null;}
  function instrumentBlock(){
    const instrument=ensureInstrument(),type=instrument.type;
    return `<section class="hd-inst-block">
      <div class="hd-inst-head"><div><b>Тип инструмента</b><small>Одно ядро конструктора — четыре сценария. Тип определяет, какие настройки появятся ниже.</small></div><span class="hd-inst-current">${esc(instrumentLabel(type))}</span></div>
      <div class="hd-inst-grid">${INSTRUMENT_TYPES.map(item=>`<button type="button" class="hd-inst-card ${type===item.type?'active':''}" onclick="selectInstrumentType118('${item.type}')"><b>${item.name}</b><small>${item.hint}</small><i>${type===item.type?'✓':''}</i></button>`).join('')}</div>
      ${type==='diary'?diaryBlock():''}
      ${type==='clinical'?clinicalBlock():''}
      ${type==='calculator'?calculatorBlock():''}
    </section>`;
  }
  function diaryBlock(){
    const diary=ensureInstrument().diary,numeric=numericQuestions();
    const rows=numeric.map(q=>{
      const field=diary.fields.find(item=>String(item.questionId)===String(q.id));
      return `<div class="hd-inst-field ${field?'is-on':''}">
        <label class="hd-inst-check"><input type="checkbox" ${field?'checked':''} onchange="toggleDiaryField118(${q.id},this.checked)"><span>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id} · ${esc(truncate(q.text||'Без текста',36))}</span></label>
        ${field?`<div class="hd-inst-field-grid">
          <label>Единица<input value="${esc(field.unit||q.numberUnit||'')}" placeholder="мм рт. ст." onchange="updateDiaryField118(${q.id},'unit',this.value)"></label>
          <label>Цель от<input type="number" value="${field.targetMin??''}" onchange="updateDiaryField118(${q.id},'targetMin',this.value)"></label>
          <label>Цель до<input type="number" value="${field.targetMax??''}" onchange="updateDiaryField118(${q.id},'targetMax',this.value)"></label>
        </div>`:''}
      </div>`;
    }).join('');
    return `<div class="hd-inst-panel">
      <div class="hd-inst-panel-head"><b>Дневник наблюдений</b><button type="button" class="hd-inst-link" onclick="openDiaryDemo118()">Пример графика</button></div>
      <div class="hd-inst-grid2">
        <label>Частота<select onchange="updateDiarySetting118('frequency',this.value)"><option value="daily" ${diary.frequency==='daily'?'selected':''}>Ежедневно</option><option value="weekly" ${diary.frequency==='weekly'?'selected':''}>Еженедельно</option><option value="custom" ${diary.frequency==='custom'?'selected':''}>По назначению</option></select></label>
        <label>Измерений в день<input type="number" min="1" max="12" value="${esc(diary.timesPerDay)}" onchange="updateDiarySetting118('timesPerDay',this.value)"></label>
        <label>Период, дней<input type="number" min="1" max="365" value="${esc(diary.periodDays)}" onchange="updateDiarySetting118('periodDays',this.value)"></label>
        <label class="hd-inst-switch-line"><input type="checkbox" ${diary.shareWithDoctor?'checked':''} onchange="updateDiarySetting118('shareWithDoctor',this.checked)"><span>Передавать врачу</span></label>
      </div>
      <div class="hd-inst-panel-sub">Показатели из числовых вопросов</div>
      ${numeric.length?rows:'<p class="hd-inst-note">Сначала добавьте вопрос типа «Число», «Шкала» или «Лайкерт»: дневник измеряет повторяющиеся числовые значения.</p>'}
      ${diary.fields.length?`<p class="hd-inst-note">Выбрано показателей: ${diary.fields.length}. Дата и время каждой записи сохраняются в пациентском приложении.</p>`:''}
    </div>`;
  }
  function clinicalBlock(){
    const clinical=ensureInstrument().clinical;
    const rows=questions.map(q=>{
      const source=q.dataSource||'patient';
      return `<label class="hd-inst-src-row"><span>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id} · ${esc(truncate(q.text||'Без текста',30))}</span><select onchange="updateQuestionSource118(${q.id},this.value)"><option value="patient" ${source==='patient'?'selected':''}>Пациент</option><option value="clinician" ${source==='clinician'?'selected':''}>Врач</option><option value="lab" ${source==='lab'?'selected':''}>Лаборатория</option></select></label>`;
    }).join('');
    return `<div class="hd-inst-panel">
      <div class="hd-inst-panel-head"><b>Врачебная интерпретация</b><span class="hd-inst-badge">GRACE · HAS-BLED · FRAX</span></div>
      <div class="hd-inst-grid2">
        <label>Версия алгоритма<input value="${esc(clinical.algorithmVersion)}" placeholder="Например, 2023.1" onchange="updateClinicalSetting118('algorithmVersion',this.value)"></label>
        <label>Дата версии<input type="date" value="${esc(clinical.algorithmDate)}" onchange="updateClinicalSetting118('algorithmDate',this.value)"></label>
        <label class="hd-inst-wide">Источник / руководство<input value="${esc(clinical.algorithmSource)}" placeholder="Ссылка или название руководства" onchange="updateClinicalSetting118('algorithmSource',this.value)"></label>
      </div>
      <label class="hd-inst-switch-line"><input type="checkbox" ${clinical.rationaleRequired?'checked':''} onchange="updateClinicalSetting118('rationaleRequired',this.checked)"><span>Требовать обоснование клинической оценки</span></label>
      <label class="hd-inst-switch-line"><input type="checkbox" ${clinical.requireConfirmation?'checked':''} onchange="updateClinicalSetting118('requireConfirmation',this.checked)"><span>Показывать итог только после подтверждения врачом</span></label>
      <div class="hd-inst-panel-sub">Источник данных вопроса</div>
      <div class="hd-inst-src-list">${rows||'<p class="hd-inst-note">Вопросов пока нет.</p>'}</div>
    </div>`;
  }
  function calculatorBlock(){
    const scoring=surveyMeta.scoring||{};
    const variables=Array.isArray(scoring.variables)?scoring.variables.length:0;
    const cases=Array.isArray(scoring.testCases)?scoring.testCases.length:0;
    return `<div class="hd-inst-panel">
      <div class="hd-inst-panel-head"><b>Расширенный вычислитель</b><button type="button" class="hd-inst-link" onclick="closeMethodology118();window.openScoring104?.()">Открыть подсчёт</button></div>
      <p class="hd-inst-note">Расчёт собирается в настройках баллов: режим «Своя формула», промежуточные переменные и контрольные примеры. Контрольный пример — эталонный набор ответов и ожидаемый итог; расхождение блокирует публикацию.</p>
      <div class="hd-inst-stats"><div><b>${variables}</b><span>переменных</span></div><div><b>${cases}</b><span>примеров</span></div><div><b>${scoring.formulaMode==='custom'?'да':'нет'}</b><span>своя формула</span></div></div>
    </div>`;
  }
  window.selectInstrumentType118=function(type){
    if(!INSTRUMENT_TYPES.some(item=>item.type===type))return;
    const instrument=ensureInstrument();
    instrument.type=type;
    if(type==='diary'){
      numericQuestions().forEach(q=>{if(!diaryFieldOf(q.id))instrument.diary.fields.push({questionId:Number(q.id),unit:q.numberUnit||'',targetMin:'',targetMax:''});});
    }
    if(type==='calculator'&&surveyMeta.scoring&&!String(surveyMeta.scoring.formula||'').trim())surveyMeta.scoring.formulaMode='custom';
    renderMethodModal();
    showToast(`Тип инструмента: ${instrumentLabel(type)}`);
  };
  window.updateDiarySetting118=function(key,value){
    const diary=ensureInstrument().diary;
    diary[key]=(key==='timesPerDay'||key==='periodDays')?(Number(value)||1):value;
  };
  window.toggleDiaryField118=function(questionId,on){
    const diary=ensureInstrument().diary,id=String(questionId);
    diary.fields=diary.fields.filter(field=>String(field.questionId)!==id);
    if(on){
      const q=questions.find(item=>Number(item.id)===Number(questionId));
      diary.fields.push({questionId:Number(questionId),unit:q?.numberUnit||'',targetMin:'',targetMax:''});
    }
    renderMethodModal();
  };
  window.updateDiaryField118=function(questionId,key,value){
    const field=ensureInstrument().diary.fields.find(item=>String(item.questionId)===String(questionId));if(!field)return;
    field[key]=(key==='targetMin'||key==='targetMax')?(value===''?'':Number(value)):String(value??'');
  };
  window.updateClinicalSetting118=function(key,value){
    const clinical=ensureInstrument().clinical;
    clinical[key]=(key==='rationaleRequired'||key==='requireConfirmation')?!!value:String(value??'');
  };
  window.updateQuestionSource118=function(questionId,value){
    const q=questions.find(item=>Number(item.id)===Number(questionId));if(!q)return;
    q.dataSource=value;
    render();
    if(document.getElementById('v118-methodology-modal')?.classList.contains('open'))renderMethodModal();
  };
  function respondentCompletionMode(){
    const respondent=(typeof surveyMeta!=='undefined'&&surveyMeta)?surveyMeta.respondent:'';
    return respondent==='clinician'?'clinician':respondent==='mixed'?'mixed':'self';
  }
  function ensureMethodMeta(){
    const defaults={code:'',name:'',version:'',source:'',language:'ru',purpose:'screening',completionMode:respondentCompletionMode(),rightsStatus:'unchecked',notes:''};
    if(!surveyMeta.methodology)surveyMeta.methodology={...defaults};
    const m=surveyMeta.methodology;
    for(const [k,v] of Object.entries(defaults))if(m[k]==null)m[k]=v;
    return m;
  }
  function selectedMethod(){const m=ensureMethodMeta();return METHOD_CATALOG.find(x=>x.code===m.code)||null;}
  function ensureMethodModal(){
    let modal=document.getElementById('v118-methodology-modal');if(modal)return modal;
    modal=document.createElement('div');modal.id='v118-methodology-modal';modal.className='modal-backdrop v118-methodology-backdrop';modal.setAttribute('aria-hidden','true');
    modal.innerHTML=`<section class="v118-methodology-dialog" role="dialog" aria-modal="true" aria-labelledby="v118-method-title"><button class="modal-close" type="button" onclick="closeMethodology118()" aria-label="Закрыть">×</button><header class="v118-method-head"><span class="eyebrow">ПРОФИЛЬ МЕДИЦИНСКОГО ОПРОСНИКА</span><h2 id="v118-method-title">Методика и протокол</h2><p>Сохраняет сведения о версии методики и помогает настроить вопросы и подсчёт. Тексты тестов автоматически не добавляются.</p></header><div id="v118-method-body" class="v118-method-body"></div><footer class="v118-method-footer"><button type="button" class="v118-method-secondary" onclick="closeMethodology118()">Закрыть</button><button type="button" class="v118-method-primary" onclick="applyMethodDomains118()">Создать субшкалы профиля</button></footer></section>`;
    document.body.appendChild(modal);modal.addEventListener('mousedown',e=>{if(e.target===modal)window.closeMethodology118()});return modal;
  }
  function renderMethodModal(){
    const body=document.getElementById('v118-method-body');if(!body)return;
    const m=ensureMethodMeta(),method=selectedMethod();
    body.innerHTML=`${instrumentBlock()}<div class="v118-method-grid">
      <label class="v118-method-wide">Методика<select id="v118-method-code" onchange="selectMethod118(this.value)"><option value="">Своя / не выбрана</option>${METHOD_CATALOG.map(x=>`<option value="${esc(x.code)}" ${m.code===x.code?'selected':''}>${esc(x.name)}</option>`).join('')}</select></label>
      <label>Название в проекте<input value="${esc(m.name)}" placeholder="Название методики" oninput="updateMethodMeta118('name',this.value)"></label>
      <label>Версия методики<input value="${esc(m.version)}" placeholder="Например, 1.0" oninput="updateMethodMeta118('version',this.value)"></label>
      <label>Язык версии<select onchange="updateMethodMeta118('language',this.value)"><option value="ru" ${m.language==='ru'?'selected':''}>Русский</option><option value="en" ${m.language==='en'?'selected':''}>Английский</option><option value="other" ${m.language==='other'?'selected':''}>Другой</option></select></label>
      <label>Способ заполнения<select onchange="updateMethodMeta118('completionMode',this.value)"><option value="self" ${m.completionMode==='self'?'selected':''}>Самостоятельно пациентом</option><option value="clinician" ${m.completionMode==='clinician'?'selected':''}>Специалистом</option><option value="mixed" ${m.completionMode==='mixed'?'selected':''}>Смешанный</option></select></label>
      <label>Назначение<select onchange="updateMethodMeta118('purpose',this.value)"><option value="screening" ${m.purpose==='screening'?'selected':''}>Скрининг</option><option value="severity" ${m.purpose==='severity'?'selected':''}>Оценка выраженности</option><option value="quality-of-life" ${m.purpose==='quality-of-life'?'selected':''}>Качество жизни</option><option value="risk" ${m.purpose==='risk'?'selected':''}>Оценка риска</option><option value="cognitive" ${m.purpose==='cognitive'?'selected':''}>Когнитивная оценка</option><option value="monitoring" ${m.purpose==='monitoring'?'selected':''}>Мониторинг</option></select></label>
      <label>Права на использование<select onchange="updateMethodMeta118('rightsStatus',this.value)"><option value="unchecked" ${m.rightsStatus==='unchecked'?'selected':''}>Не проверены</option><option value="permitted" ${m.rightsStatus==='permitted'?'selected':''}>Разрешение подтверждено</option><option value="permission-needed" ${m.rightsStatus==='permission-needed'?'selected':''}>Нужно разрешение</option><option value="public-domain" ${m.rightsStatus==='public-domain'?'selected':''}>Проверено: общественное достояние</option></select></label>
      <label class="v118-method-wide">Источник / ссылка на руководство<input value="${esc(m.source)}" placeholder="URL или библиографическая ссылка" oninput="updateMethodMeta118('source',this.value)"></label>
      <label class="v118-method-wide">Заметки о протоколе<textarea placeholder="Версия перевода, правила пропусков, особенности проведения…" oninput="updateMethodMeta118('notes',this.value)">${esc(m.notes)}</textarea></label>
    </div>
    <div class="v118-method-profile"><div class="v118-method-profile-head"><div><b>${esc(method?.name||m.name||'Пользовательская методика')}</b><span>${method?.count?`Ориентир: ${method.count} пунктов`:'Количество пунктов зависит от выбранной версии'}</span></div><span class="v118-method-tag">Профиль</span></div>
      ${method?`<p>${esc(method.note)}</p><div class="v118-domain-chips">${method.domains.map(d=>`<span>${esc(d)}</span>`).join('')}</div><small>Предложенные группы — заготовка для конфигурации, а не замена официального руководства.</small>`:'<p>Выберите методику из каталога, чтобы увидеть рекомендуемые группы и подсказки. Тексты и изображения официальных тестов не добавляются автоматически.</p>'}</div>`;
  }
  window.openMethodology118=function(){ensureMethodModal();renderMethodModal();const m=document.getElementById('v118-methodology-modal');m.classList.add('open');m.setAttribute('aria-hidden','false');};
  window.closeMethodology118=function(){const m=document.getElementById('v118-methodology-modal');if(m){m.classList.remove('open');m.setAttribute('aria-hidden','true');}};
  window.updateMethodMeta118=function(key,value){
    const m=ensureMethodMeta();m[key]=value;
    if(key==='completionMode'){
      surveyMeta.respondent=value==='clinician'?'clinician':value==='self'?'patient':'mixed';
      const input=document.getElementById('startRespondent');
      if(input)input.value=surveyMeta.respondent==='clinician'?'clinician':'patient';
    }
  };
  window.selectMethod118=function(code){
    const m=ensureMethodMeta(),method=METHOD_CATALOG.find(x=>x.code===code);
    m.code=method?.code||'';m.name=method?.name||'';
    if(method){m.expectedItems=method.count;m.suggestedScoreMethod=method.method;m.suggestedDomains=[...method.domains];if(surveyMeta.scoring&&['sum','mean','weighted','custom','domain'].includes(method.method))surveyMeta.scoring.formulaMode=method.method==='domain'?'sum':method.method;}
    renderMethodModal();
  };
  window.applyMethodDomains118=function(){
    const method=selectedMethod();if(!method){showToast('Сначала выберите методику');return;}
    if(!surveyMeta.scoring)surveyMeta.scoring={enabled:true,formulaMode:'sum',formula:'',normalization:{enabled:false,rawMin:0,rawMax:100,targetMin:0,targetMax:100,method:'linear'},scales:[],cutoffs:[]};
    if(!Array.isArray(surveyMeta.scoring.scales))surveyMeta.scoring.scales=[];
    const existing=new Set(surveyMeta.scoring.scales.map(s=>String(s.name||'').trim().toLowerCase()));let added=0;
    method.domains.forEach(name=>{if(existing.has(name.toLowerCase()))return;surveyMeta.scoring.scales.push({id:'v118_'+Date.now().toString(36)+'_'+Math.random().toString(36).slice(2,6),name,questionIds:[],weight:1});existing.add(name.toLowerCase());added++;});
    window.closeMethodology118();
    if(typeof window.openScoring104==='function')window.openScoring104();
    showToast(added?`Добавлено субшкал: ${added}. Назначьте вопросы каждой группе.`:'Такие субшкалы уже существуют');
  };

  function addMethodEntry(props){
    if(!props||props.querySelector('.v118-method-entry'))return;
    const box=document.createElement('section');box.className='v118-method-entry';
    const m=ensureMethodMeta();
    const label=instrumentLabel(ensureInstrument().type);
    const respondent=surveyMeta.respondent==='clinician'?'заполняет врач':surveyMeta.respondent==='mixed'?'смешанное заполнение':'заполняет пациент';
    box.innerHTML=`<button type="button" class="v118-method-entry-button" onclick="openMethodology118()"><span class="v118-method-entry-icon">✳</span><span><b>${esc(label)}</b><small>${esc(m.name?`${m.name} · ${respondent}`:`Методика и протокол · ${respondent}`)}</small></span><span class="v118-method-entry-arrow">↗</span></button>`;
    const anchor=props.querySelector('.v105-score-panel-row,.logic-card');if(anchor)anchor.before(box);else props.appendChild(box);
  }
  const baseRenderPanel118=window.renderPanel||renderPanel;
  window.renderPanel=function(){
    baseRenderPanel118?.();
    const props=document.getElementById('properties');if(!props)return;
    addMethodEntry(props);
    if(ensureInstrument().type==='clinical'){
      const sourceQuestion=q118();
      if(sourceQuestion&&!props.querySelector('.hd-inst-source')){
        const source=sourceQuestion.dataSource||'patient';
        const box=document.createElement('div');box.className='hd-inst-source';
        box.innerHTML=`<div class="hd-inst-source-title">Источник данных</div><label>Заполняет<select onchange="updateQuestionSource118(${sourceQuestion.id},this.value)"><option value="patient" ${source==='patient'?'selected':''}>Пациент</option><option value="clinician" ${source==='clinician'?'selected':''}>Врач</option><option value="lab" ${source==='lab'?'selected':''}>Лаборатория</option></select></label><small>Поле врача или лаборатории остаётся медицинским сведением, а не ответом пациента.</small>`;
        const anchor=props.querySelector('.logic-card');if(anchor)anchor.before(box);else props.appendChild(box);
      }
    }
    const q=q118();if(!q||q.type!=='scale')return;
    if(!q.scalePresentation)q.scalePresentation='standard';
    if(q.scaleLowLabel==null)q.scaleLowLabel='Минимум';
    if(q.scaleHighLabel==null)q.scaleHighLabel='Максимум';
    if(q.scaleStep==null)q.scaleStep=1;
    if(props.querySelector('.v118-scale-settings'))return;
    const box=document.createElement('div');box.className='v118-scale-settings';
    box.innerHTML=`<div class="v118-scale-title">Формат шкалы</div><label>Представление<select onchange="updateScalePresentation118('scalePresentation',this.value)"><option value="standard" ${q.scalePresentation==='standard'?'selected':''}>Обычная шкала</option><option value="vas" ${q.scalePresentation==='vas'?'selected':''}>VAS — визуально-аналоговая</option></select></label>
      <div class="v118-scale-labels"><label>Подпись минимума<input value="${esc(q.scaleLowLabel)}" oninput="updateScalePresentation118('scaleLowLabel',this.value,false)"></label><label>Подпись максимума<input value="${esc(q.scaleHighLabel)}" oninput="updateScalePresentation118('scaleHighLabel',this.value,false)"></label></div>
      <label>Шаг шкалы<input type="number" min="0.01" step="0.1" value="${esc(q.scaleStep)}" onchange="updateScalePresentation118('scaleStep',this.value)"></label>
      <small>Для VAS обычно используют непрерывный диапазон и подписи крайних значений. Укажите диапазон и подписи согласно выбранному протоколу.</small>`;
    const anchor=props.querySelector('.logic-card');if(anchor)anchor.before(box);else props.appendChild(box);
  };
  renderPanel=window.renderPanel;
  window.updateScalePresentation118=function(key,value,rerender=true){const q=q118();if(!q)return;if(key==='scalePresentation'&&value==='vas'){if(Number(q.scaleMin)===1&&Number(q.scaleMax)===10)q.scaleMin=0;if(!q.scaleLowLabel||q.scaleLowLabel==='Минимум')q.scaleLowLabel='Нет симптома';if(!q.scaleHighLabel||q.scaleHighLabel==='Максимум')q.scaleHighLabel='Максимальная выраженность';}q[key]=(key==='scaleStep')?(Number(value)||1):value;if(rerender)render();};

  function q118Preview(){return questions.find(q=>Number(q.id)===Number(previewState.currentId))||null;}

  /* ---------- v141: предпросмотр дневника и врачебной интерпретации ---------- */
  function answerText118(value){
    if(Array.isArray(value))return value.map(item=>String(item)).join(', ');
    return String(value??'');
  }
  function frequencyLabel118(frequency){
    return frequency==='weekly'?'Еженедельно':frequency==='custom'?'По назначению':'Ежедневно';
  }
  function diaryChart118(points,field){
    if(!points.length)return '';
    const width=460,height=170,pad=34;
    const targetMin=Number(field?.targetMin),targetMax=Number(field?.targetMax);
    const constraints=points.map(point=>point.value);
    if(Number.isFinite(targetMin))constraints.push(targetMin);
    if(Number.isFinite(targetMax))constraints.push(targetMax);
    let low=Math.min(...constraints),high=Math.max(...constraints);
    if(low===high){low-=1;high+=1;}
    const span=high-low||1;low-=span*0.1;high+=span*0.1;
    const x=index=>pad+(index*(width-pad*2))/Math.max(points.length-1,1);
    const y=value=>height-pad-((value-low)/(high-low))*(height-pad*2);
    const path=points.map((point,index)=>`${index?'L':'M'}${x(index).toFixed(1)} ${y(point.value).toFixed(1)}`).join(' ');
    const grid=[low+(high-low)*0.25,low+(high-low)*0.5,low+(high-low)*0.75].map(value=>`<line x1="${pad}" y1="${y(value).toFixed(1)}" x2="${width-pad}" y2="${y(value).toFixed(1)}" class="hd-inst-grid-line"/><text x="2" y="${(y(value)+3).toFixed(1)}" class="hd-inst-axis">${value.toFixed(1)}</text>`).join('');
    const targetLine=(value,label)=>Number.isFinite(value)?`<line x1="${pad}" y1="${y(value).toFixed(1)}" x2="${width-pad}" y2="${y(value).toFixed(1)}" class="hd-inst-target-line"/><text x="${width-pad-2}" y="${(y(value)-4).toFixed(1)}" text-anchor="end" class="hd-inst-axis">${esc(label)} ${value}</text>`:'';
    const dots=points.map((point,index)=>`<circle cx="${x(index).toFixed(1)}" cy="${y(point.value).toFixed(1)}" r="3" class="hd-inst-dot"/>`).join('');
    return `<svg class="hd-inst-chart" viewBox="0 0 ${width} ${height}" role="img" aria-label="Пример графика дневника">${grid}${targetLine(targetMin,'цель от')}${targetLine(targetMax,'цель до')}<path d="${path}" class="hd-inst-line"/>${dots}</svg>`;
  }
  function openDiaryDemo118(){
    const instrument=ensureInstrument();
    const field=instrument.diary.fields[0];
    if(!field){showToast('Сначала выберите показатель дневника');return;}
    const q=questions.find(item=>Number(item.id)===Number(field.questionId));
    let modal=document.getElementById('hd-inst-demo-modal');
    if(!modal){
      modal=document.createElement('div');
      modal.id='hd-inst-demo-modal';modal.className='modal-backdrop hd-inst-demo-backdrop';modal.setAttribute('aria-hidden','true');
      document.body.appendChild(modal);
      modal.addEventListener('mousedown',event=>{if(event.target===modal)window.closeDiaryDemo118();});
    }
    const targetMin=Number(field.targetMin),targetMax=Number(field.targetMax);
    const center=Number.isFinite(targetMin)&&Number.isFinite(targetMax)?(targetMin+targetMax)/2:(Number(q?.numberMin)||60);
    const spread=Number.isFinite(targetMin)&&Number.isFinite(targetMax)&&targetMax>targetMin?(targetMax-targetMin)*0.35:8;
    const points=Array.from({length:10},(_,index)=>({value:Number((center+Math.sin(index*1.1)*spread+(index%3===0?spread*0.4:0)).toFixed(1)),at:Date.now()-(9-index)*86400000}));
    const targetStatus=value=>{
      if(!Number.isFinite(targetMin)||!Number.isFinite(targetMax))return '—';
      return value<targetMin?'ниже цели':value>targetMax?'выше цели':'в цели';
    };
    const rows=points.map((point,index)=>{
      const date=new Date(point.at).toLocaleDateString('ru-RU',{day:'2-digit',month:'2-digit'});
      return `<div class="hd-inst-demo-row"><span>${index===points.length-1?'Сегодня':date}</span><b>${point.value} ${esc(field.unit||'')}</b><i class="${targetStatus(point.value)==='в цели'?'is-ok':''}">${targetStatus(point.value)}</i></div>`;
    }).join('');
    modal.innerHTML=`<section class="hd-inst-demo" role="dialog" aria-modal="true" aria-labelledby="hd-inst-demo-title"><button class="modal-close" type="button" onclick="closeDiaryDemo118()" aria-label="Закрыть">×</button>
      <span class="eyebrow">ПРИМЕР ДНЕВНИКА</span><h2 id="hd-inst-demo-title">${esc(q?.text||'Показатель')}</h2>
      <p>Демонстрационные значения, не данные пациента. Так будет выглядеть история измерений: дата, значение, цель и график.</p>
      ${diaryChart118(points,field)}
      <div class="hd-inst-demo-table">${rows}</div>
      <div class="hd-inst-demo-actions"><button type="button" onclick="closeDiaryDemo118()">Понятно</button></div>
    </section>`;
    modal.classList.add('open');modal.setAttribute('aria-hidden','false');
  }
  window.openDiaryDemo118=openDiaryDemo118;
  window.closeDiaryDemo118=function(){const modal=document.getElementById('hd-inst-demo-modal');if(modal){modal.classList.remove('open');modal.setAttribute('aria-hidden','true');}};

  function diaryPreviewCard(){
    const instrument=ensureInstrument(),diary=instrument.diary,observations=previewState.diaryObservations||{};
    const rows=diary.fields.map(field=>{
      const q=questions.find(item=>String(item.id)===String(field.questionId));
      const observed=observations[String(field.questionId)];
      const value=observed?observed.value:null;
      const targetMin=Number(field.targetMin),targetMax=Number(field.targetMax);
      const hasTarget=Number.isFinite(targetMin)&&Number.isFinite(targetMax);
      const status=value==null?'нет данных':hasTarget?(value<targetMin?'ниже цели':value>targetMax?'выше цели':'в цели'):'—';
      return `<div class="hd-inst-preview-row"><span>${esc(q?truncate(q.text||'Показатель',40):'Показатель')}</span><b>${value==null?'—':`${value} ${esc(field.unit||'')}`}</b><i class="${status==='в цели'?'is-ok':status==='нет данных'?'':'is-warn'}">${esc(status)}</i></div>`;
    }).join('');
    return `<section class="hd-inst-preview-card">
      <div class="hd-inst-preview-head"><b>Дневник наблюдений</b><span>${esc(frequencyLabel118(diary.frequency))} · ${esc(diary.timesPerDay)} раз(а) в день · ${esc(diary.periodDays)} дн.</span></div>
      ${rows||'<p class="hd-inst-note">Показатели не выбраны.</p>'}
      <div class="hd-inst-preview-actions"><button type="button" class="hd-inst-link" onclick="openDiaryDemo118()">Показать пример графика</button></div>
      <p class="hd-inst-preview-note">Дата и время записи сохраняются в приложении; ${diary.shareWithDoctor?'данные передаются врачу':'данные остаются у пациента'}. Значения предпросмотра не сохраняются.</p>
    </section>`;
  }
  function clinicalPreviewCard(){
    const instrument=ensureInstrument(),clinical=instrument.clinical;
    const groups={patient:[],clinician:[],lab:[]};
    questions.forEach(q=>{
      const raw=previewState.answers[q.id];
      if(raw==null||raw===''||(Array.isArray(raw)&&!raw.length))return;
      const source=['clinician','lab'].includes(q.dataSource)?q.dataSource:'patient';
      groups[source].push(q);
    });
    const row=q=>`<div class="hd-inst-preview-row"><span>Q${typeof hdQuestionNumber==='function'?hdQuestionNumber(q.id):q.id} · ${esc(truncate(q.text||'Без текста',42))}</span><b>${esc(answerText118(previewState.answers[q.id]))}</b></div>`;
    const clinicianRows=[...groups.clinician,...groups.lab].map(row).join('');
    return `<section class="hd-inst-preview-card">
      <div class="hd-inst-preview-head"><b>Врачебная интерпретация</b><span>${esc(clinical.algorithmVersion?`алгоритм ${clinical.algorithmVersion}`:'версия алгоритма не задана')}${clinical.algorithmDate?` · ${esc(clinical.algorithmDate)}`:''}</span></div>
      <div class="hd-inst-preview-group"><span class="hd-inst-preview-label">Данные пациента</span>${groups.patient.length?groups.patient.map(row).join(''):'<p class="hd-inst-note">Нет ответов.</p>'}</div>
      <div class="hd-inst-preview-group"><span class="hd-inst-preview-label">Медицинские сведения · врач / лаборатория</span>${clinicianRows||'<p class="hd-inst-note">Нет полей врача или лаборатории.</p>'}</div>
      ${clinical.rationaleRequired?`<label class="hd-inst-rationale">Обоснование клинической оценки<textarea placeholder="Почему выбран этот итог, какие данные учтены (демо, не сохраняется)"></textarea></label>`:''}
      <p class="hd-inst-preview-note">${clinical.requireConfirmation?'Итог расчёта не считается подтверждённым, пока врач не сохранит оценку и обоснование.':'Подтверждение врачом не требуется по настройкам.'} ${clinical.algorithmSource?`Источник: ${esc(clinical.algorithmSource)}.`:''}</p>
    </section>`;
  }
  // Числовые ответы запоминаем по истории предпросмотра: так они переживают
  // любые переопределения previewNext в поздних модулях.
  function recordDiaryObservations(){
    if(!previewState||!Array.isArray(previewState.history))return;
    const observations=previewState.diaryObservations=previewState.diaryObservations||{};
    previewState.history.forEach(id=>{
      if(observations[String(id)])return;
      const raw=previewState.answers?.[id];
      const value=Number(raw);
      if(raw!==''&&raw!=null&&Number.isFinite(value))observations[String(id)]={value,at:Date.now()};
    });
  }
  function appendInstrumentPreview(){
    const content=document.getElementById('previewContent');
    if(!content||!previewState?.finished)return;
    try{recordDiaryObservations();}catch(error){console.warn('v141 diary observation failed',error);}
    content.querySelectorAll('.hd-inst-preview-card').forEach(node=>node.remove());
    const type=ensureInstrument().type;
    const html=type==='diary'?diaryPreviewCard():type==='clinical'?clinicalPreviewCard():'';
    if(!html)return;
    // Карточка ставится сразу после блока результата, а не после технической детализации.
    const host=content.querySelector('.hd-inst-diary-finish,.v104-score-finish')||content;
    host.insertAdjacentHTML('beforeend',html);
  }

  const baseLivePreview118=window.renderLivePreview||renderLivePreview;
  window.renderLivePreview=function(){
    baseLivePreview118?.();
    try{
      const q=q118Preview();
      if(q&&q.type==='scale'&&q.scalePresentation==='vas'){
        const control=document.querySelector('#previewContent .live-control');
        const slider=control?.querySelector('input[type="range"]');
        if(slider){
          slider.step=String(Number(q.scaleStep)||0.1);slider.classList.add('v118-vas-slider');
          let labels=control.querySelector('.v118-vas-labels');if(!labels){labels=document.createElement('div');labels.className='v118-vas-labels';slider.insertAdjacentElement('afterend',labels);}
          labels.innerHTML=`<span>${esc(q.scaleLowLabel||'Минимум')}</span><span>${esc(q.scaleHighLabel||'Максимум')}</span>`;
          control.classList.add('v118-vas-control');
        }
      }
    }catch(error){console.warn('v118 VAS preview failed',error);}
    try{appendInstrumentPreview();}catch(error){console.warn('v141 instrument preview failed',error);}
  };
  renderLivePreview=window.renderLivePreview;

  // Methodology metadata survives every save/load because it is part of surveyMeta.
  // Add the methodology entry after the initial builder panel render.
  const boot=()=>{try{ensureMethodMeta();if(document.getElementById('builderScreen')?.classList.contains('active'))renderPanel();}catch(e){console.warn('v118 methodology UI init failed',e)}};
  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',boot);else requestAnimationFrame(boot);
})();

/* ================= v142 — импорт вопросов из текста, CSV и JSON ================= */
(function(){
  'use strict';

  const MAX_IMPORT_QUESTIONS = 300;
  const state = { format:'text', parsed:null, fileName:'', fileBuffer:null };
  const clip = (value, limit) => { const text = String(value ?? ''); return text.length > limit ? text.slice(0, limit - 1) + '…' : text; };
  const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({ '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;' }[c]));
  const toNumber = value => Number(String(value ?? '').replace(',', '.'));
  const finiteNumber = (value, fallback) => { const n = toNumber(value); return Number.isFinite(n) ? n : fallback; };

  /* ---------- текст ---------- */
  function normalizeSource(text){
    return String(text ?? '').replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').replace(/\u00a0/g, ' ');
  }
  function sectionHeading(line){
    let match = line.match(/^\s*#{1,3}\s+(.+?)\s*$/);
    if (match) return match[1].trim();
    match = line.match(/^\s*\[(?:раздел|section)\]\s*(.+)$/i);
    if (match) return match[1].trim();
    match = line.match(/^\s*(?:раздел|section)\s*[:\-–—]\s*(.+)$/i);
    if (match) return match[1].trim();
    return null;
  }
  function questionStart(line){
    let match = line.match(/^\s*(?:вопрос|question)\s*(\d+)\s*[.):]?\s+(.+)$/i);
    if (match) return match[2];
    match = line.match(/^\s*[Qq]\s*(\d+)\s*[.):]?\s+(.+)$/);
    if (match) return match[2];
    match = line.match(/^\s*(\d+)\s*[.]\s*(.+)$/);
    if (match) return match[2];
    match = line.match(/^\s*(\d+)\s*[)]\s*(.+)$/);
    if (match) return match[2];
    return null;
  }
  function optionLine(line){
    let match = line.match(/^\s*[-–—•·*○◦●▪]\s+(.+)$/);
    if (match) return match[1];
    match = line.match(/^\s*[а-яёa-z][).]\s+(.+)$/i);
    if (match) return match[1];
    match = line.match(/^\s*\(\d+\)\s+(.+)$/);
    if (match) return match[1];
    match = line.match(/^\s*\d+\)\s+(.+)$/);
    if (match) return match[1];
    return null;
  }
  function stripOptionWeight(raw){
    const text = String(raw ?? '').trim();
    let match = text.match(/^(.*?)\s*\[(-?\d+(?:[.,]\d+)?)\]\s*$/);
    if (match) return { text: match[1].trim(), weight: toNumber(match[2]) };
    match = text.match(/^(.*?)\s*=\s*(-?\d+(?:[.,]\d+)?)\s*$/);
    if (match) return { text: match[1].trim(), weight: toNumber(match[2]) };
    return { text, weight: null };
  }
  function extractMarkers(raw){
    let text = String(raw ?? '').trim();
    const result = { text, type:'', scaleMin:null, scaleMax:null, likertMin:null, likertMax:null, numberMin:null, numberMax:null };
    const take = (regex, handler) => {
      const match = text.match(regex);
      if (!match) return false;
      text = text.slice(0, match.index).trim();
      result.text = text;
      handler(match);
      return true;
    };
    take(/\s*\[(множественный|multiple|множ\.?)\]\s*$/i, () => { result.type = 'multiple'; });
    take(/\s*\[(да\s*\/\s*нет|yesno|да-нет)\]\s*$/i, () => { result.type = 'yesno'; });
    take(/\s*\[(число|number)\]\s*$/i, () => { result.type = 'number'; });
    take(/\s*\[(лайкерт|likert)\s*:?\s*(-?\d+(?:[.,]\d+)?)\s*[-–—]\s*(-?\d+(?:[.,]\d+)?)\]\s*$/i, match => {
      result.type = 'likert'; result.likertMin = toNumber(match[2]); result.likertMax = toNumber(match[3]);
    });
    take(/\s*\[(шкала|scale)\s*:?\s*(-?\d+(?:[.,]\d+)?)\s*[-–—]\s*(-?\d+(?:[.,]\d+)?)\]\s*$/i, match => {
      result.type = 'scale'; result.scaleMin = toNumber(match[2]); result.scaleMax = toNumber(match[3]);
    });
    return result;
  }
  function splitInlineOptions(text){
    const match = String(text ?? '').match(/^(.*?)\s*\(([^()]*)\)\s*$/);
    if (!match) return { text, options:null };
    const parts = match[2].split(/\s*(?:\/|;|\|)\s*/).map(part => part.trim()).filter(Boolean);
    if (parts.length < 2) return { text, options:null };
    return { text: match[1].trim(), options: parts };
  }
  function isYesNo(options){
    return options.length === 2 && /^(да|yes)$/i.test(options[0]) && /^(нет|no)$/i.test(options[1]);
  }
  function finalizeQuestion(question, warnings){
    const text = String(question.text ?? '').trim();
    if (!text) return null;
    let type = question.type || '';
    let options = (question.options || []).map(option => String(option).trim()).filter(Boolean);
    let weights = (question.weights || []).slice();
    if (type === 'yesno' && !options.length) { options = ['Да','Нет']; weights = [null,null]; }
    if (!type) type = isYesNo(options) ? 'yesno' : options.length ? 'single' : 'text';
    if (type === 'single' || type === 'multiple') {
      if (options.length < 2) {
        type = 'text'; options = []; weights = [];
        warnings.push(`«${clip(text, 50)}»: недостаточно вариантов ответа — сохранено как текстовый вопрос.`);
      }
    }
    if (['scale','number','likert','text'].includes(type)) { options = []; weights = []; }
    const aligned = weights.map(weight => weight == null ? 0 : Number(weight));
    return {
      text, type, options,
      weights: aligned.length === options.length ? aligned : [],
      scaleMin: type === 'scale' ? finiteNumber(question.scaleMin, 1) : null,
      scaleMax: type === 'scale' ? finiteNumber(question.scaleMax, 10) : null,
      likertMin: type === 'likert' ? finiteNumber(question.likertMin, 1) : null,
      likertMax: type === 'likert' ? finiteNumber(question.likertMax, 5) : null,
      numberMin: type === 'number' ? question.numberMin : null,
      numberMax: type === 'number' ? question.numberMax : null,
      instruction: String(question.instruction || '').trim()
    };
  }
  function parseText(input){
    const lines = normalizeSource(input).split('\n');
    const sections = [];
    const warnings = [];
    let section = null, current = null;
    const ensureSection = () => {
      if (!section) { section = { title:'', explicit:false, questions:[] }; sections.push(section); }
      return section;
    };
    const flush = () => {
      if (!current) return;
      const finished = finalizeQuestion(current, warnings);
      if (finished) ensureSection().questions.push(finished);
      current = null;
    };
    const start = raw => {
      const prepared = extractMarkers(raw);
      const inline = splitInlineOptions(prepared.text);
      const inlineOptions = inline.options ? inline.options.map(option => stripOptionWeight(option)) : null;
      current = {
        text: (inline.text || prepared.text).trim(),
        options: inlineOptions ? inlineOptions.map(option => option.text) : [],
        weights: inlineOptions ? inlineOptions.map(option => option.weight) : [],
        type: prepared.type,
        scaleMin: prepared.scaleMin, scaleMax: prepared.scaleMax,
        likertMin: prepared.likertMin, likertMax: prepared.likertMax,
        numberMin: prepared.numberMin, numberMax: prepared.numberMax,
        instruction:''
      };
    };
    lines.forEach((rawLine, index) => {
      const line = rawLine.trim();
      if (!line) return;
      const heading = sectionHeading(line);
      if (heading !== null) { flush(); section = { title:heading, explicit:true, questions:[] }; sections.push(section); return; }
      const forcedQuestion = line.match(/^\[(?:вопрос|question)\]\s*(.+)$/i);
      if (forcedQuestion) { flush(); start(forcedQuestion[1]); return; }
      const instruction = line.match(/^(?:инструкция|пояснение|instruction)\s*[:—–-]\s*(.+)$/i);
      if (instruction && current) { current.instruction = (current.instruction ? current.instruction + ' ' : '') + instruction[1].trim(); return; }
      if (current) {
        const option = optionLine(line);
        if (option !== null) {
          const weighted = stripOptionWeight(option);
          if (!weighted.text) return;
          current.options.push(weighted.text);
          current.weights.push(weighted.weight);
          return;
        }
      }
      const question = questionStart(line);
      if (question !== null) { flush(); start(question); return; }
      if (!current) { start(line); return; }
      const questionLike = /\?\s*(\([^()]*\))?\s*$/.test(line)
        || /\[(?:шкала|scale|число|number|лайкерт|likert|да\s*\/\s*нет|yesno|множественный|multiple)\]\s*$/i.test(line);
      if (questionLike) { flush(); start(line); return; }
      if (!current.options.length) { current.text = (current.text + ' ' + line).trim(); return; }
      warnings.push(`Строка ${index + 1}: не удалось разобрать «${clip(line, 60)}». Используйте «-» для вариантов, «##» для раздела.`);
    });
    flush();
    if (!sections.length || !sections.some(s => s.questions.length)) {
      throw new Error('В тексте не найдено ни одного вопроса. Каждый вопрос начинайте с номера «1.» или заканчивайте знаком «?».');
    }
    return { format:'text', sections, warnings };
  }

  /* ---------- CSV / TSV ---------- */
  function parseDelimited(text, delimiter){
    const rows = [];
    let row = [], cell = '', quoted = false;
    const source = normalizeSource(text);
    for (let index = 0; index < source.length; index++) {
      const char = source[index];
      if (quoted) {
        if (char === '"') {
          if (source[index + 1] === '"') { cell += '"'; index++; }
          else quoted = false;
        } else cell += char;
        continue;
      }
      if (char === '"') { quoted = true; continue; }
      if (char === delimiter) { row.push(cell); cell = ''; continue; }
      if (char === '\n') { row.push(cell); rows.push(row); row = []; cell = ''; continue; }
      cell += char;
    }
    if (cell !== '' || row.length) { row.push(cell); rows.push(row); }
    return rows.filter(item => item.some(value => String(value).trim() !== ''));
  }
  function detectDelimiter(text){
    const sample = normalizeSource(text).split('\n').filter(line => line.trim()).slice(0, 3).join('\n');
    const scores = [['\t', (sample.match(/\t/g) || []).length], [';', (sample.match(/;/g) || []).length], [',', (sample.match(/,/g) || []).length]];
    scores.sort((a, b) => b[1] - a[1]);
    return scores[0][1] ? scores[0][0] : ';';
  }
  const normalizeHeader = value => String(value ?? '').trim().toLowerCase().replace(/[«»"'():.\-–—]/g, ' ').replace(/\s+/g, ' ').trim();
  function findColumn(headers, aliases){
    for (let index = 0; index < headers.length; index++) if (aliases.includes(headers[index])) return index;
    return -1;
  }
  function parseOptionsCell(cell){
    const text = String(cell ?? '').trim();
    if (!text) return { options:[], weights:[] };
    let parts;
    if (text.includes('|')) parts = text.split('|');
    else if (text.includes(';')) parts = text.split(';');
    else if (text.includes('\n')) parts = text.split('\n');
    else if (/\s+\/\s+/.test(text)) parts = text.split(/\s+\/\s+/);
    else parts = [text];
    const options = [], weights = [];
    parts.map(part => part.trim()).filter(Boolean).forEach(part => {
      const weighted = stripOptionWeight(part);
      if (!weighted.text) return;
      options.push(weighted.text);
      weights.push(weighted.weight);
    });
    return { options, weights };
  }
  function parseWeightsCell(cell, count){
    const text = String(cell ?? '').trim();
    if (!text) return [];
    const parts = text.split(/\s*[|;]\s*|\s*,\s*/).map(part => part.trim()).filter(Boolean);
    return parts.map((part, index) => index < count ? finiteNumber(part, 0) : 0);
  }
  function normalizeType(value){
    const text = String(value ?? '').trim().toLowerCase();
    if (/множ|multiple|чекбокс/.test(text)) return 'multiple';
    if (/да\s*\/?\s*нет|yes\s*\/?\s*no|yesno/.test(text)) return 'yesno';
    if (/лайкерт|likert/.test(text)) return 'likert';
    if (/шкал|scale/.test(text)) return 'scale';
    if (/числ|number|цифр/.test(text)) return 'number';
    if (/един|один|single|radio/.test(text)) return 'single';
    if (/текст|text|открыт/.test(text)) return 'text';
    return '';
  }
  function parseCsv(input){
    const source = normalizeSource(input);
    if (!source.trim()) throw new Error('Файл пуст.');
    const delimiter = detectDelimiter(source);
    const rows = parseDelimited(source, delimiter);
    if (!rows.length) throw new Error('Не найдено ни одной строки.');
    const headers = rows[0].map(normalizeHeader);
    const hasHeader = headers.some(header => ['вопрос','question','текст','формулировка'].includes(header));
    const columns = hasHeader
      ? {
          question: findColumn(headers, ['вопрос','question','текст','формулировка']),
          type: findColumn(headers, ['тип','type']),
          options: findColumn(headers, ['варианты','ответы','options','answers','варианты ответа','вариант ответа']),
          weights: findColumn(headers, ['веса','баллы','weights','scores','вес']),
          section: findColumn(headers, ['раздел','section','блок']),
          instruction: findColumn(headers, ['инструкция','пояснение','instruction']),
          scaleMin: findColumn(headers, ['минимум шкалы','scale min','scalemin','от']),
          scaleMax: findColumn(headers, ['максимум шкалы','scale max','scalemax','до'])
        }
      : { question:0, type:1, options:2, section:3, weights:-1, instruction:-1, scaleMin:-1, scaleMax:-1 };
    if (columns.question < 0) throw new Error('Не найдена колонка с текстом вопроса. Добавьте заголовок «Вопрос».');
    const dataRows = hasHeader ? rows.slice(1) : rows;
    const sections = [], byTitle = new Map(), warnings = [];
    const cell = (row, index) => index >= 0 ? String(row[index] ?? '').trim() : '';
    dataRows.forEach((row, rowIndex) => {
      const text = cell(row, columns.question);
      if (!text) { warnings.push(`Строка ${rowIndex + (hasHeader ? 2 : 1)}: пропущена — пустой вопрос.`); return; }
      const parsedOptions = parseOptionsCell(cell(row, columns.options));
      const explicitWeights = parseWeightsCell(cell(row, columns.weights), parsedOptions.options.length);
      let type = normalizeType(cell(row, columns.type));
      if (!type) type = isYesNo(parsedOptions.options) ? 'yesno' : parsedOptions.options.length ? 'single' : 'text';
      let options = parsedOptions.options;
      let weights = parsedOptions.weights;
      if (['scale','number','likert','text'].includes(type)) { options = []; weights = []; }
      const title = cell(row, columns.section);
      if (!byTitle.has(title)) {
        const bucket = { title, explicit:!!title, questions:[] };
        byTitle.set(title, bucket); sections.push(bucket);
      }
      byTitle.get(title).questions.push({
        text, type, options, weights: explicitWeights.length ? explicitWeights : weights,
        scaleMin: cell(row, columns.scaleMin) || null,
        scaleMax: cell(row, columns.scaleMax) || null,
        likertMin: null, likertMax: null, numberMin: null, numberMax: null,
        instruction: cell(row, columns.instruction)
      });
    });
    if (!sections.some(section => section.questions.length)) throw new Error('В CSV не найдено ни одного вопроса.');
    if (!hasHeader) warnings.push('Заголовок не найден: используются колонки «Вопрос | Тип | Варианты | Раздел».');
    return { format:'csv', sections, warnings };
  }

  /* ---------- JSON ---------- */
  function jsonQuestion(raw, warnings, index){
    if (raw == null) return null;
    if (typeof raw === 'string') return { text: raw.trim(), type:'text', options:[], weights:[] };
    const text = String(raw.text ?? raw.question ?? raw.title ?? raw.label ?? '').trim();
    if (!text) { warnings.push(`Вопрос ${index + 1}: нет текста — пропущен.`); return null; }
    const rawOptions = raw.options ?? raw.answers ?? raw.choices ?? [];
    const options = (Array.isArray(rawOptions) ? rawOptions : []).map(option => {
      if (option && typeof option === 'object') return String(option.text ?? option.label ?? option.value ?? '');
      return String(option ?? '');
    }).map(option => option.trim()).filter(Boolean);
    let type = normalizeType(raw.type);
    if (!type) type = isYesNo(options) ? 'yesno' : options.length ? 'single' : 'text';
    if (['scale','number','likert','text'].includes(type)) options.length = 0;
    return {
      sourceId: raw.id ?? null,
      text, type, options,
      weights: Array.isArray(raw.optionWeights) ? raw.optionWeights : [],
      scaleMin: raw.scaleMin ?? null, scaleMax: raw.scaleMax ?? null,
      likertMin: raw.likertMin ?? null, likertMax: raw.likertMax ?? null,
      numberMin: raw.numberMin ?? null, numberMax: raw.numberMax ?? null,
      instruction: String(raw.instruction ?? raw.hint ?? '').trim(),
      scoreWeight: raw.scoreWeight,
      dataSource: raw.dataSource
    };
  }
  function parseJson(input){
    let data;
    try { data = JSON.parse(normalizeSource(input)); }
    catch (error) { throw new Error('Некорректный JSON: ' + (error.message || 'ошибка разбора')); }
    /* v171 (WEB-11): файл, похожий на экспорт конструктора, принимаем только
       как healthdiary-survey версии 1 — сам формат экспорта не меняется. */
    if (data && typeof data === 'object' && !Array.isArray(data) && (data.format !== undefined || data.formatVersion !== undefined)) {
      if (data.format !== 'healthdiary-survey') {
        throw new Error('Неизвестный формат файла: «' + String(data.format ?? '').slice(0, 40) + '». Ожидается экспорт healthdiary-survey версии 1.');
      }
      if (Number(data.formatVersion) !== 1) {
        throw new Error('Неподдерживаемая версия экспорта: «' + String(data.formatVersion ?? '').slice(0, 20) + '». Ожидается healthdiary-survey версии 1.');
      }
    }
    const survey = data && data.format === 'healthdiary-survey' && data.survey ? data.survey : (data && data.survey ? data.survey : data);
    const rawQuestions = Array.isArray(survey) ? survey : (Array.isArray(survey?.questions) ? survey.questions : null);
    if (!rawQuestions) throw new Error('В JSON нет массива questions.');
    const rawSections = Array.isArray(survey?.sections) ? survey.sections : [];
    const titleById = new Map();
    rawSections.forEach(section => titleById.set(String(section.id), String(section.title ?? '').trim()));
    const rawRules = Array.isArray(survey?.rules) ? survey.rules : [];
    const warnings = [];
    const hasCoordinates = rawQuestions.some(raw => raw && typeof raw === 'object' && (raw.x !== undefined || raw.y !== undefined));
    if (hasCoordinates) warnings.push('Координаты из JSON не импортируются: вопросы раскладываются автоматически.');
    const sections = [], byTitle = new Map();
    rawQuestions.forEach((raw, index) => {
      const question = jsonQuestion(raw, warnings, index);
      if (!question) return;
      const title = raw && typeof raw === 'object' ? (titleById.get(String(raw.sectionId)) || '') : '';
      if (!byTitle.has(title)) {
        const bucket = { title, explicit:!!title, questions:[] };
        byTitle.set(title, bucket); sections.push(bucket);
      }
      byTitle.get(title).questions.push(question);
    });
    if (!sections.some(section => section.questions.length)) throw new Error('В JSON не найдено ни одного вопроса с текстом.');
    return { format:'json', sections, warnings, rules: rawRules };
  }

  /* ---------- модель ---------- */
  function alignWeights(rawWeights, count){
    if (!Array.isArray(rawWeights) || !rawWeights.length) return new Array(count).fill(0);
    return Array.from({ length: count }, (_, index) => finiteNumber(rawWeights[index], 0));
  }
  function toQuestion(parsedQuestion, sectionId, id){
    const options = (parsedQuestion.options || []).map(option => String(option).trim()).filter(Boolean);
    let type = parsedQuestion.type || (options.length ? 'single' : 'text');
    if (type === 'yesno' && !options.length) options.push('Да','Нет');
    if (type === 'single' || type === 'multiple') type = options.length >= 2 ? type : 'text';
    if (['scale','number','likert','text'].includes(type)) options.length = 0;
    const question = {
      id, sectionId, x:0, y:0,
      text:String(parsedQuestion.text || '').trim(),
      type, options,
      optionWeights: alignWeights(parsedQuestion.weights, options.length),
      optionReverse: options.map(() => false),
      optionHidden: options.map(() => false),
      optionVisibility: options.map(() => null),
      instruction: String(parsedQuestion.instruction || '').trim(),
      scoreWeight: finiteNumber(parsedQuestion.scoreWeight, 1)
    };
    if (type === 'scale') { question.scaleMin = finiteNumber(parsedQuestion.scaleMin, 1); question.scaleMax = finiteNumber(parsedQuestion.scaleMax, 10); }
    if (type === 'likert') { question.likertMin = finiteNumber(parsedQuestion.likertMin, 1); question.likertMax = finiteNumber(parsedQuestion.likertMax, 5); }
    if (type === 'number') { question.numberMin = parsedQuestion.numberMin ?? ''; question.numberMax = parsedQuestion.numberMax ?? ''; }
    if (parsedQuestion.dataSource) question.dataSource = parsedQuestion.dataSource;
    return question;
  }
  /* v232: раскладка импортированных вопросов считается по реальной геометрии
     карточки. Раньше был фиксированный шаг 350×230, а карточка с 5+ вариантами
     ответа выше 230 px — карточки наезжали друг на друга. Теперь ряд получает
     высоту самой высокой карточки в ряду + зазор, а между разделами остаётся
     место под рамку раздела (сверху 64 px, снизу 12 px) и зазор ≥40 px. */
  function layoutQuestions(sections, questions, startY = 120){
    const COL_STEP = 350;         // 285 px карточка + зазор
    const PER_ROW = 3;
    const ROW_GAP = typeof HD_NODE_ROW_GAP === 'number' ? HD_NODE_ROW_GAP : 32;
    const SECTION_GAP = typeof HD_NODE_SECTION_GAP === 'number' ? HD_NODE_SECTION_GAP : 120;
    const cardHeight = q => (typeof hdNodeCardHeight === 'function' ? hdNodeCardHeight(q) : 170);
    let cursor = startY;
    sections.forEach(section => {
      const list = questions.filter(question => question.sectionId === section.id);
      const rows = [];
      for (let i = 0; i < list.length; i += PER_ROW) rows.push(list.slice(i, i + PER_ROW));
      rows.forEach((row, rowIndex) => {
        const rowTop = cursor;
        row.forEach((question, col) => {
          question.x = 80 + col * COL_STEP;
          question.y = rowTop;
        });
        const rowHeight = Math.max(...row.map(cardHeight));
        cursor = rowTop + rowHeight + (rowIndex === rows.length - 1 ? SECTION_GAP : ROW_GAP);
      });
    });
  }
  function buildSurvey(parsed, options){
    const defaultTitle = String(options?.defaultTitle || 'Основной раздел').trim() || 'Основной раздел';
    const sourceSections = Array.isArray(parsed?.sections) && parsed.sections.length ? parsed.sections : [{ title:'', explicit:false, questions:[] }];
    const sections = sourceSections.map((section, index) => ({
      id: index + 1,
      title: String(section.title || '').trim() || (index === 0 ? defaultTitle : `Раздел ${index + 1}`),
      description:'', collapsed:false
    }));
    const questions = [];
    const idMap = new Map();
    let id = 1;
    sourceSections.forEach((section, index) => {
      (section.questions || []).forEach(parsedQuestion => {
        if (!String(parsedQuestion.text || '').trim()) return;
        if (questions.length >= MAX_IMPORT_QUESTIONS) return;
        const question = toQuestion(parsedQuestion, sections[index].id, id++);
        questions.push(question);
        if (parsedQuestion.sourceId != null) idMap.set(String(parsedQuestion.sourceId), question.id);
      });
    });
    layoutQuestions(sections, questions);
    // Переходы импортируются только если они явно есть в JSON. Для текста, CSV
    // и DOCX правил нет, поэтому связи не создаются.
    const sectionMap = new Map();
    sourceSections.forEach((section, index) => { if (section.id != null) sectionMap.set(String(section.id), sections[index].id); });
    const rules = [];
    let rulesSkipped = 0;
    (Array.isArray(parsed.rules) ? parsed.rules : []).forEach(rule => {
      if (!rule || typeof rule !== 'object') { rulesSkipped++; return; }
      const from = rule.from != null ? idMap.get(String(rule.from)) : null;
      const to = rule.to != null ? idMap.get(String(rule.to)) : null;
      if (from == null || to == null) { rulesSkipped++; return; }
      const nextRule = { ...rule, id: rules.length + 1, from, to };
      if (rule.sectionSourceId != null) {
        const mapped = sectionMap.get(String(rule.sectionSourceId));
        if (mapped == null) delete nextRule.sectionSourceId; else nextRule.sectionSourceId = mapped;
      }
      if (rule.sectionTargetId != null) {
        const mapped = sectionMap.get(String(rule.sectionTargetId));
        if (mapped == null) delete nextRule.sectionTargetId; else nextRule.sectionTargetId = mapped;
      }
      rules.push(nextRule);
    });
    return { sections, questions, rules, rulesSkipped };
  }
  window.__hdBuildImportedSurvey142 = buildSurvey;

  function applyToBuilder(parsed, mode){
    if (typeof questions === 'undefined' || typeof sections === 'undefined' || typeof rules === 'undefined') return false;
    const built = buildSurvey(parsed, { defaultTitle:'Основной раздел' });
    if (!built.questions.length) { window.showToast?.('В импорте нет вопросов'); return false; }
    /* v253: импорт — один шаг истории. Клик по кнопке в шапке уже снимает
       снимок, но импорт можно вызвать и программно; captureBuilderHistory
       дедуплицирует одинаковые снимки, лишней записи не появится. */
    if (typeof captureBuilderHistory === 'function') { try { captureBuilderHistory(); } catch (error) { console.warn('[hd] подавленное исключение', error); } }
    if (mode !== 'append') {
      sections = built.sections;
      questions = built.questions;
      rules = built.rules;
      nextSId = sections.length + 1;
      nextQId = questions.length + 1;
      nextRId = rules.length + 1;
      selectedQuestionId = questions[0].id;
      selectedSectionId = sections[0].id;
    } else {
      const sectionOffset = Math.max(0, nextSId - 1);
      const questionOffset = Math.max(0, nextQId - 1);
      built.sections.forEach(section => { section.id += sectionOffset; });
      built.questions.forEach(question => { question.id += questionOffset; question.sectionId += sectionOffset; });
      // v232: сдвиг вниз считаем от фактического низа самой нижней карточки,
      // а не от её верхней координаты — иначе высокие карточки наезжают на импорт.
      const cardHeight = q => (typeof hdNodeCardHeight === 'function' ? hdNodeCardHeight(q) : 170);
      const sectionGap = typeof HD_NODE_SECTION_GAP === 'number' ? HD_NODE_SECTION_GAP : 120;
      const maxBottom = questions.length
        ? Math.max(...questions.map(question => (Number(question.y) || 0) + cardHeight(question)))
        : 0;
      const baseY = Math.max(120, maxBottom + sectionGap);
      const minY = Math.min(...built.questions.map(question => Number(question.y) || 0));
      built.questions.forEach(question => { question.y = Number(question.y) - minY + baseY; });
      sections.push(...built.sections);
      questions.push(...built.questions);
      let ruleId = Math.max(0, ...rules.map(rule => Number(rule.id) || 0)) + 1;
      built.rules.forEach(rule => {
        rule.id = ruleId++;
        rule.from += questionOffset;
        rule.to += questionOffset;
        if (rule.sectionSourceId != null) rule.sectionSourceId += sectionOffset;
        if (rule.sectionTargetId != null) rule.sectionTargetId += sectionOffset;
        rules.push(rule);
      });
      nextRId = ruleId;
      nextQId = Math.max(...questions.map(question => Number(question.id) || 0)) + 1;
      nextSId = Math.max(...sections.map(section => Number(section.id) || 0)) + 1;
      selectedQuestionId = built.questions[0].id;
      selectedSectionId = built.questions[0].sectionId;
    }
    render();
    /* v263: импортированные карточки не должны ложиться друг на друга —
       сразу после импорта раскладываем их автораскладкой конструктора (ряды по
       ширине холста, как кнопка «Автораскладка») и перерисовываем связи.

       Почему не одним вызовом через 3 rAF (как было в v253). Раскладка считает
       высоты карточек по факту (offsetHeight в hdAutoArrangeQuestions), а
       отложенные редакторы карточки (варианты ответов, медиа-превью) достраивают
       карточку своими rAF и на медленной машине успевают позже — тогда первый
       расчёт шёл по заниженным высотам и ряды наезжали друг на друга. Теперь
       после раскладки повторно проверяем фактическую геометрию карточек
       (наложения по left/top/offsetWidth/offsetHeight) и при наложениях
       раскладываем повторно — до двух раз, пока высоты не стабилизируются.

       История: импорт — ровно один шаг отмены. Снимок снимается здесь, до
       подмены вопросов, а автораскладка вызывается с history:false, иначе она
       добавляла второй снимок и первое «Отменить» возвращало уже
       импортированные, но ещё не разложенные карточки. */
    const arrangeAfterImport = () => {
      try { window.hdAutoArrangeQuestions?.({ silent:true, history:false }); }
      catch (error) { console.warn('[hd] автораскладка после импорта не выполнена', error); }
      try { window.hdScheduleConnectionsRedraw?.(true); }
      catch (error) { console.warn('[hd] связи после импорта не перерисованы', error); }
    };
    /* Наложения карточек на холсте по их фактической геометрии.
       Координаты и размеры — в единицах стадии (left/top из модели, offsetWidth/
       offsetHeight без учёта transform), поэтому зум на проверку не влияет. */
    const overlappingCards = () => {
      const boxes = Array.from(document.querySelectorAll('#canvasStage .node')).map(node => ({
        x: Number.parseFloat(node.style.left) || 0,
        y: Number.parseFloat(node.style.top) || 0,
        w: node.offsetWidth || 0,
        h: node.offsetHeight || 0
      })).filter(box => box.w > 0 && box.h > 0);
      let overlaps = 0;
      for (let i = 0; i < boxes.length; i++) {
        for (let j = i + 1; j < boxes.length; j++) {
          const a = boxes[i], b = boxes[j];
          const dx = Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x);
          const dy = Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y);
          if (dx > 1 && dy > 1) overlaps++;
        }
      }
      return overlaps;
    };
    /* Повторная раскладка после того, как высоты карточек достроились. */
    const settleImportLayout = (attempt) => {
      if (!overlappingCards() || attempt >= 2) return;
      arrangeAfterImport();
      try { fitCanvas(); } catch (error) { console.warn('[hd] подавленное исключение', error); }
      setTimeout(() => settleImportLayout(attempt + 1), 240);
    };
    const finishImportLayout = () => {
      arrangeAfterImport();
      try { fitCanvas(); } catch (error) { console.warn('[hd] подавленное исключение', error); }
      window.showToast?.(`Импортировано вопросов: ${built.questions.length}${mode === 'append' ? ' (добавлены)' : ''}`);
      /* Отложенные редакторы карточек достраивают высоту позже первого кадра —
         проверяем наложения ещё раз, когда они точно закончили. */
      setTimeout(() => settleImportLayout(0), 220);
    };
    if (typeof requestAnimationFrame === 'function') {
      /* Три кадра: редакторы ответов и медиа-превью достраивают карточки
         отложенными rAF (builder-question-settings.js / builder-question-media-
         preview.js), и до этого момента высоты карточек — а значит и рамок
         разделов — ещё не окончательные. */
      let framesLeft = 3;
      const waitHeights = () => { if (--framesLeft > 0) requestAnimationFrame(waitHeights); else finishImportLayout(); };
      requestAnimationFrame(waitHeights);
    } else finishImportLayout();
    return true;
  }

  /* ---------- интерфейс ---------- */
  const HINTS = {
    text:'Нумеруйте вопросы «1.», варианты — с «-», «•» или буквой «а)». Раздел задаётся строкой «## Название». Балл варианта — «[1]» в конце. «[вопрос]» в начале строки принудительно начинает новый вопрос.',
    csv:'Колонки: Вопрос; Тип; Варианты; Раздел. Разделитель ; , или табуляция. Варианты — через «|».',
    json:'Массив вопросов или экспорт HealthDiary (healthdiary-survey). Переходы из rules импортируются, если они указаны; координаты не импортируются.'
  };
  const SAMPLE = `## Основной раздел
1. Как часто за последнюю неделю вы просыпались ночью из-за симптомов?
- Ни разу
- 1–2 раза
- 3–4 раза
- 5–7 раз

2. Оцените выраженность симптомов утром [шкала 0-10]
3. Значение показателя за неделю [число]
4. Требуется ли наблюдение специалиста? (Да / Нет)`;
  function ensureModal(){
    let modal = document.getElementById('hdImportModal142');
    if (modal) return modal;
    const isBuilder = document.body?.dataset?.page === 'builder';
    modal = document.createElement('div');
    modal.id = 'hdImportModal142';
    modal.className = 'modal-backdrop hd-import-backdrop';
    modal.setAttribute('aria-hidden','true');
    modal.innerHTML = `<section class="hd-import-dialog" role="dialog" aria-modal="true" aria-labelledby="hdImportTitle142">
      <button class="modal-close" type="button" onclick="closeImportQuestions142()" aria-label="Закрыть">×</button>
      <header class="hd-import-head"><div class="hd-import-head-icon" aria-hidden="true">⇪</div><div class="hd-import-head-copy"><span class="eyebrow">ИМПОРТ ВОПРОСОВ</span><h2 id="hdImportTitle142">Загрузить вопросы и ответы</h2><p>Вставьте текст, выберите файл или перетащите его в поле. Ничего не изменится, пока вы не нажмёте «Импортировать».</p><div class="hd-import-formats" aria-label="Поддерживаемые форматы"><span>.txt</span><span class="is-accent">.docx</span><span>.csv</span><span>.tsv</span><span>.json</span></div></div></header>
      <div class="hd-import-body">
      <nav class="hd-import-tabs" aria-label="Формат импорта">
        <button type="button" data-format="text">Текст</button>
        <button type="button" data-format="csv">CSV / Excel</button>
        <button type="button" data-format="json">JSON</button>
      </nav>
      <p class="hd-import-hint" id="hdImportHint142"></p>
      <div class="hd-import-input">
        <textarea id="hdImportText142" spellcheck="false" aria-label="Данные для импорта"></textarea>
        <div class="hd-import-input-actions">
          <label class="hd-import-file">Выбрать файл<input type="file" id="hdImportFile142" accept=".txt,.csv,.tsv,.json,.docx,text/plain,text/csv,application/json,application/vnd.openxmlformats-officedocument.wordprocessingml.document"></label>
          <label class="hd-import-encoding">Кодировка<select id="hdImportEncoding142"><option value="auto">Авто</option><option value="utf-8">UTF-8</option><option value="windows-1251">Windows-1251</option></select></label>
          <button type="button" class="hd-import-sample" onclick="insertImportSample142()">Вставить пример</button>
        </div>
      </div>
      <div class="hd-import-actions"><button type="button" class="hd-import-parse" onclick="parseImportQuestions142()">Разобрать</button><span class="hd-import-status" id="hdImportStatus142" aria-live="polite"></span></div>
      <div id="hdImportPreview142" class="hd-import-preview"></div>
      ${isBuilder ? `<div class="hd-import-mode"><span>Режим:</span><label><input type="radio" name="hdImportMode142" value="append" checked> Добавить к текущим</label><label><input type="radio" name="hdImportMode142" value="replace"> Заменить вопросы</label></div>` : '<p class="hd-import-note">Вопросы попадут в новый опрос после нажатия «Перейти к конструктору».</p>'}
      </div>
      <footer class="hd-import-footer"><button type="button" class="hd-import-cancel" onclick="closeImportQuestions142()">Отмена</button><button type="button" class="hd-import-apply" id="hdImportApply142" onclick="applyImportQuestions142()" disabled>Импортировать</button></footer>
    </section>`;
    document.body.appendChild(modal);
    modal.addEventListener('mousedown', event => { if (event.target === modal) window.closeImportQuestions142(); });
    modal.querySelectorAll('.hd-import-tabs button').forEach(button => {
      button.addEventListener('click', () => setFormat(button.dataset.format));
    });
    modal.querySelector('#hdImportFile142').addEventListener('change', onFileSelected);
    modal.querySelector('#hdImportEncoding142').addEventListener('change', () => applyFileBuffer());
    const dropZone = modal.querySelector('.hd-import-input');
    ['dragenter','dragover'].forEach(name => dropZone.addEventListener(name, event => { event.preventDefault(); dropZone.classList.add('is-drop'); }));
    ['dragleave','dragend'].forEach(name => dropZone.addEventListener(name, () => dropZone.classList.remove('is-drop')));
    dropZone.addEventListener('drop', event => {
      event.preventDefault();
      dropZone.classList.remove('is-drop');
      const file = event.dataTransfer?.files?.[0];
      if (file) loadFile(file);
    });
    modal.querySelector('#hdImportText142').addEventListener('input', () => { state.fileBuffer = null; });
    return modal;
  }
  function isOpen(){ return document.getElementById('hdImportModal142')?.classList.contains('open'); }
  function setFormat(format){
    if (!['text','csv','json'].includes(format)) format = 'text';
    state.format = format;
    const modal = document.getElementById('hdImportModal142');
    if (!modal) return;
    modal.querySelectorAll('.hd-import-tabs button').forEach(button => button.classList.toggle('active', button.dataset.format === format));
    const hint = document.getElementById('hdImportHint142');
    hint.textContent = HINTS[format];
    const textarea = document.getElementById('hdImportText142');
    textarea.placeholder = format === 'csv'
      ? 'Вопрос;Тип;Варианты;Раздел\nКак часто вы просыпались ночью?;single;Ни разу|1–2 раза|3–4 раза;Симптомы'
      : format === 'json'
        ? '[{"text":"Как часто вы просыпались ночью?","type":"single","options":["Ни разу","1–2 раза"]}]'
        : '1. Как часто вы просыпались ночью из-за симптомов?\n- Ни разу\n- 1–2 раза\n- 3–4 раза';
    state.parsed = null;
    document.getElementById('hdImportPreview142').innerHTML = '';
    document.getElementById('hdImportStatus142').textContent = '';
    document.getElementById('hdImportApply142').disabled = true;
  }
  function decodeBytes(buffer){
    const bytes = new Uint8Array(buffer);
    const selected = document.getElementById('hdImportEncoding142')?.value || 'auto';
    if (bytes.length >= 3 && bytes[0] === 0xEF && bytes[1] === 0xBB && bytes[2] === 0xBF) {
      return { text: new TextDecoder('utf-8').decode(bytes), encoding:'UTF-8' };
    }
    if (bytes.length >= 2 && bytes[0] === 0xFF && bytes[1] === 0xFE) {
      return { text: new TextDecoder('utf-16le').decode(bytes), encoding:'UTF-16 LE' };
    }
    if (bytes.length >= 2 && bytes[0] === 0xFE && bytes[1] === 0xFF) {
      return { text: new TextDecoder('utf-16be').decode(bytes), encoding:'UTF-16 BE' };
    }
    if (selected === 'utf-8') return { text: new TextDecoder('utf-8').decode(bytes), encoding:'UTF-8' };
    if (selected === 'windows-1251') return { text: new TextDecoder('windows-1251').decode(bytes), encoding:'Windows-1251' };
    try { return { text: new TextDecoder('utf-8', { fatal:true }).decode(bytes), encoding:'UTF-8' }; }
    catch (error) { return { text: new TextDecoder('windows-1251').decode(bytes), encoding:'Windows-1251' }; }
  }
  function applyFileBuffer(){
    if (!state.fileBuffer) return;
    const decoded = decodeBytes(state.fileBuffer);
    document.getElementById('hdImportText142').value = decoded.text;
    parseNow();
    if (state.parsed) setStatus(`Найдено вопросов: ${countQuestions(state.parsed)} · ${decoded.encoding}`);
  }
  /* ---------- DOCX ---------- */
  const W_NS = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main';
  function findZipEocd(view){
    const minimum = Math.max(0, view.byteLength - 22 - 65535);
    for (let offset = view.byteLength - 22; offset >= minimum; offset--) {
      if (view.getUint32(offset, true) === 0x06054b50) return offset;
    }
    return -1;
  }
  function readZipEntries(view){
    const eocd = findZipEocd(view);
    if (eocd < 0) throw new Error('Файл не похож на DOCX: не найден ZIP-каталог.');
    const total = view.getUint16(eocd + 10, true);
    let offset = view.getUint32(eocd + 16, true);
    const entries = new Map();
    for (let index = 0; index < total; index++) {
      if (offset + 46 > view.byteLength || view.getUint32(offset, true) !== 0x02014b50) break;
      const flags = view.getUint16(offset + 8, true);
      const method = view.getUint16(offset + 10, true);
      const compressedSize = view.getUint32(offset + 20, true);
      const uncompressedSize = view.getUint32(offset + 24, true);
      const nameLength = view.getUint16(offset + 28, true);
      const extraLength = view.getUint16(offset + 30, true);
      const commentLength = view.getUint16(offset + 32, true);
      const localOffset = view.getUint32(offset + 42, true);
      const name = new TextDecoder('utf-8').decode(new Uint8Array(view.buffer, offset + 46, nameLength));
      entries.set(name, { flags, method, compressedSize, uncompressedSize, localOffset });
      offset += 46 + nameLength + extraLength + commentLength;
    }
    return entries;
  }
  async function readZipEntry(buffer, entry){
    const view = new DataView(buffer);
    if (entry.flags & 1) throw new Error('DOCX защищён паролем — снимите защиту и повторите.');
    if (view.getUint32(entry.localOffset, true) !== 0x04034b50) throw new Error('Повреждён ZIP-заголовок DOCX.');
    const nameLength = view.getUint16(entry.localOffset + 26, true);
    const extraLength = view.getUint16(entry.localOffset + 28, true);
    const start = entry.localOffset + 30 + nameLength + extraLength;
    const data = buffer.slice(start, start + entry.compressedSize);
    if (entry.method === 0) return data;
    if (entry.method !== 8) throw new Error('Неизвестный метод сжатия внутри DOCX.');
    if (typeof DecompressionStream !== 'function') throw new Error('Этот браузер не умеет распаковывать DOCX. Сохраните документ как .txt.');
    const stream = new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    return new Response(stream).arrayBuffer();
  }
  function docxTextOf(node){
    let text = '';
    const walk = parent => {
      for (const child of parent.childNodes) {
        if (child.nodeType !== 1) continue;
        const name = child.localName;
        if (name === 't') text += child.textContent;
        else if (name === 'tab') text += '\t';
        else if (name === 'br' || name === 'cr') text += '\n';
        else if (name === 'delText' || name === 'instrText') continue;
        else walk(child);
      }
    };
    walk(node);
    return text.replace(/\u00a0/g, ' ').replace(/[ \t]+$/, '');
  }
  function paragraphStyle(paragraph){
    const node = paragraph.getElementsByTagNameNS(W_NS, 'pStyle')[0] || paragraph.getElementsByTagName('w:pStyle')[0];
    return node?.getAttribute('w:val') || node?.getAttributeNS(W_NS, 'val') || '';
  }
  function paragraphIsList(paragraph){
    const style = paragraphStyle(paragraph);
    const numberNode = paragraph.getElementsByTagNameNS(W_NS, 'numPr')[0] || paragraph.getElementsByTagName('w:numPr')[0];
    return !!numberNode || /list|bullet|number|список|маркер|нумер/i.test(style);
  }
  function paragraphLine(paragraph){
    const style = paragraphStyle(paragraph);
    const text = docxTextOf(paragraph).trim();
    if (!text) return '';
    // Титул и подзаголовок документа не являются вопросом: пропускаем их,
    // чтобы в импорт не попала строка «Тестовый опросник…».
    if (/^(title|subtitle|название|подзаголовок)$/i.test(style)) return '';
    if (/heading|заголовок|title/i.test(style)) return '## ' + text.replace(/^#+\s*/, '');
    if (paragraphIsList(paragraph) && !/^([-–—•·*]|\d+[.)]|[а-яёa-z][).])\s+/i.test(text)) return '- ' + text;
    return text;
  }
  function tableCells(row){
    return Array.from(row.children).filter(node => node.localName === 'tc').map(cell => {
      return Array.from(cell.children).filter(node => node.localName === 'p').map(paragraphLine).filter(Boolean).join(' ').trim();
    });
  }
  function tableToText(table){
    const rows = Array.from(table.children).filter(node => node.localName === 'tr').map(tableCells).filter(cells => cells.some(Boolean));
    if (!rows.length) return '';
    const headerText = rows[0].join(' ');
    const hasHeader = /вопрос|question|утвержд|вариант|ответ|балл|показател/i.test(headerText);
    const looksLikeQuestionnaire = hasHeader
      || rows.some(cells => /\?/.test(cells[0] || ''))
      || rows.some(cells => cells.slice(1).some(cell => /[;|]|\s\/\s/.test(cell)));
    // Обычные таблицы (не Q&A) выгружаем построчно, чтобы не превращать
    // каждый ряд в выдуманный вопрос.
    if (!looksLikeQuestionnaire) return rows.map(cells => cells.filter(Boolean).join(' — ')).join('\n');
    const lines = [];
    rows.forEach((cells, index) => {
      if (index === 0 && hasHeader) return;
      const question = cells[0] || '';
      const options = [];
      cells.slice(1).forEach(cell => {
        if (!cell) return;
        cell.split(/\s*[;|]\s*|\s+\/\s+|\n/).map(part => part.trim()).filter(Boolean).forEach(part => options.push(part));
      });
      // Маркер «[вопрос]» гарантирует, что строка из таблицы начнёт новый вопрос,
      // даже если в документе он не заканчивается знаком «?».
      if (question) lines.push('[вопрос] ' + question);
      options.forEach(option => lines.push('- ' + option.replace(/^[-–—•·*]\s*/, '')));
      lines.push('');
    });
    return lines.join('\n').trim();
  }
  async function extractDocx(buffer){
    const entries = readZipEntries(new DataView(buffer));
    const entry = entries.get('word/document.xml');
    if (!entry) throw new Error('В DOCX не найден word/document.xml — возможно, файл повреждён.');
    const xmlBuffer = await readZipEntry(buffer, entry);
    const xml = new TextDecoder('utf-8').decode(xmlBuffer);
    const dom = new DOMParser().parseFromString(xml, 'application/xml');
    if (dom.getElementsByTagName('parsererror').length) throw new Error('Не удалось разобрать XML внутри DOCX.');
    const body = dom.getElementsByTagNameNS(W_NS, 'body')[0] || dom.getElementsByTagName('w:body')[0];
    if (!body) throw new Error('В DOCX не найден текст документа.');
    const lines = [];
    let hasTable = false, hasList = false;
    const collect = node => {
      for (const child of node.children) {
        const name = child.localName;
        if (name === 'p') {
          if (paragraphIsList(child)) hasList = true;
          lines.push(paragraphLine(child));
        } else if (name === 'tbl') { hasTable = true; const table = tableToText(child); if (table) lines.push(table); }
        else if (name === 'sectPr') continue;
        else collect(child);
      }
    };
    collect(body);
    const text = lines.join('\n').replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
    if (!text) throw new Error('В DOCX не найден текст. Если это скан, распознайте его или вставьте текст вручную.');
    const warnings = ['Текст извлечён из DOCX. Проверьте формулировки, нумерацию и разбиение на варианты.'];
    if (hasList) warnings.push('Автонумерованные списки из DOCX считаются вариантами ответа. Если это вопросы, поправьте текст в поле.');
    if (hasTable) warnings.push('Таблицы из DOCX преобразованы в вопросы и варианты — проверьте предпросмотр.');
    return { text, warnings };
  }
  function loadFile(file){
    if (!file) return;
    const lower = String(file.name || '').toLowerCase();
    const allowed = /\.(txt|csv|tsv|json|docx)$/i.test(lower);
    if (!allowed) {
      setStatus('Поддерживаются файлы .txt, .csv, .tsv, .json и .docx. Для PDF скопируйте текст в поле.', true);
      return;
    }
    const limit = lower.endsWith('.docx') ? 10 * 1024 * 1024 : 2 * 1024 * 1024;
    if (file.size > limit) { setStatus(lower.endsWith('.docx') ? 'DOCX больше 10 МБ — уменьшите файл.' : 'Файл больше 2 МБ — уменьшите его.', true); return; }
    state.fileName = file.name || '';
    const reader = new FileReader();
    reader.onerror = () => setStatus('Не удалось прочитать файл.', true);
    if (lower.endsWith('.docx')) {
      state.fileBuffer = null;
      reader.onload = async () => {
        setStatus('Разбираем DOCX…');
        try {
          const result = await extractDocx(reader.result);
          setFormat('text');
          document.getElementById('hdImportText142').value = result.text;
          const parsed = parseNow();
          if (parsed) {
            parsed.warnings = [...(parsed.warnings || []), ...result.warnings];
            state.parsed = parsed;
            renderPreview();
            setStatus(`DOCX · найдено вопросов: ${countQuestions(parsed)}`);
          }
        } catch (error) {
          setStatus(error.message || 'Не удалось прочитать DOCX.', true);
        }
      };
      reader.readAsArrayBuffer(file);
      return;
    }
    const format = lower.endsWith('.json') ? 'json' : (lower.endsWith('.csv') || lower.endsWith('.tsv')) ? 'csv' : 'text';
    reader.onload = () => {
      state.fileBuffer = reader.result;
      setFormat(format);
      applyFileBuffer();
    };
    reader.readAsArrayBuffer(file);
  }
  function onFileSelected(event){
    const file = event.target.files?.[0];
    if (file) loadFile(file);
    event.target.value = '';
  }
  function setStatus(message, isError){
    const status = document.getElementById('hdImportStatus142');
    if (!status) return;
    status.textContent = message || '';
    status.classList.toggle('is-error', !!isError);
  }
  function countQuestions(parsed){ return (parsed?.sections || []).reduce((total, section) => total + (section.questions?.length || 0), 0); }
  function parseNow(){
    const textarea = document.getElementById('hdImportText142');
    const source = textarea?.value || '';
    if (!source.trim()) { state.parsed = null; setStatus('Вставьте текст или выберите файл.', true); renderPreview(); return null; }
    try {
      const parsed = /^[\s\uFEFF]*[\[{]/.test(source) && state.format !== 'csv' ? parseJson(source) : state.format === 'csv' ? parseCsv(source) : parseText(source);
      state.parsed = parsed;
      setStatus(`Найдено вопросов: ${countQuestions(parsed)}`);
      renderPreview();
      return parsed;
    } catch (error) {
      state.parsed = null;
      setStatus(error.message || 'Не удалось разобрать данные', true);
      renderPreview();
      return null;
    }
  }
  function typeLabel(type){
    return { single:'один выбор', multiple:'несколько', yesno:'да / нет', scale:'шкала', number:'число', likert:'Лайкерт', text:'текст' }[type] || type;
  }
  function pluralRu(count, one, few, many){
    const mod10 = count % 10, mod100 = count % 100;
    if (mod10 === 1 && mod100 !== 11) return one;
    if (mod10 >= 2 && mod10 <= 4 && !(mod100 >= 12 && mod100 <= 14)) return few;
    return many;
  }
  function renderPreview(){
    const preview = document.getElementById('hdImportPreview142');
    const apply = document.getElementById('hdImportApply142');
    if (!preview) return;
    if (!state.parsed) { preview.innerHTML = ''; if (apply) apply.disabled = true; return; }
    const parsed = state.parsed;
    const total = countQuestions(parsed);
    if (total > MAX_IMPORT_QUESTIONS) setStatus(`Слишком много вопросов: ${total}. Максимум ${MAX_IMPORT_QUESTIONS}.`, true);
    const sections = (parsed.sections || []).filter(section => section.questions.length);
    const items = [];
    let index = 0;
    sections.forEach(section => {
      if (section.title) items.push(`<div class="hd-import-section"><span>Раздел</span><b>${esc(section.title)}</b></div>`);
      section.questions.forEach(question => {
        index++;
        if (index > 60) return;
        const effectiveType = (question.type === 'single' || question.type === 'multiple') && (question.options?.length || 0) < 2 ? 'text' : question.type;
        const details = question.options?.length ? `${typeLabel(effectiveType)} · ${question.options.length} вар.` : typeLabel(effectiveType);
        items.push(`<div class="hd-import-item"><span class="hd-import-num">${index}</span><div><b>${esc(clip(question.text, 130))}</b><small>${esc(details)}</small></div></div>`);
      });
    });
    if (index > 60) items.push(`<div class="hd-import-more">… и ещё ${index - 60}</div>`);
    const built = buildSurvey(parsed);
    const warnings = [...(parsed.warnings || [])];
    if (built.rulesSkipped) warnings.push(`Переходов пропущено: ${built.rulesSkipped} — они ссылаются на отсутствующие вопросы.`);
    preview.innerHTML = `<div class="hd-import-stats">
        <div class="hd-import-stat"><span class="hd-import-stat-icon">≡</span><div class="hd-import-stat-copy"><small>Вопросов</small><b>${total}</b></div></div>
        <div class="hd-import-stat"><span class="hd-import-stat-icon">▤</span><div class="hd-import-stat-copy"><small>Разделов</small><b>${sections.length}</b></div></div>
        <div class="hd-import-stat"><span class="hd-import-stat-icon">⇢</span><div class="hd-import-stat-copy"><small>Связей</small><b>${built.rules.length}</b></div></div>
        <div class="hd-import-stat ${warnings.length ? 'is-warn' : 'is-ok'}"><span class="hd-import-stat-icon">${warnings.length ? '!' : '✓'}</span><div class="hd-import-stat-copy"><small>Предупреждений</small><b>${warnings.length}</b></div></div>
      </div>
      <div class="hd-import-review">
        <div class="hd-import-review-head"><span class="hd-import-review-icon">☰</span><div><b>Что будет импортировано</b><small>Проверьте формулировки, типы и варианты</small></div></div>
        <div class="hd-import-list">${items.join('')}</div>
      </div>
      ${warnings.length ? `<details class="hd-import-warnings"><summary><span class="hd-import-warn-icon">!</span>Предупреждения (${warnings.length})</summary><ul>${warnings.map(warning => `<li>${esc(warning)}</li>`).join('')}</ul></details>` : ''}`;
    if (apply) apply.disabled = total === 0 || total > MAX_IMPORT_QUESTIONS;
  }
  function insertSample(){
    const textarea = document.getElementById('hdImportText142');
    if (!textarea) return;
    setFormat('text');
    textarea.value = SAMPLE;
    parseNow();
  }
  function updateCreateSummary(){
    const target = document.getElementById('startImportSummary142');
    if (!target) return;
    const draft = window.__hdImportDraft142;
    const total = countQuestions(draft);
    if (!total) {
      target.innerHTML = 'Вопросы пока не загружены. Их можно добавить вручную в конструкторе.';
      return;
    }
    target.innerHTML = `<b>Загружено вопросов: ${total}</b><span>Разделов: ${draft.sections.filter(section => section.questions.length).length}</span><button type="button" class="hd-import-clear" onclick="clearImportDraft142()">Очистить</button>`;
  }
  window.updateImportSummary142 = updateCreateSummary;
  window.clearImportDraft142 = function(){ window.__hdImportDraft142 = null; updateCreateSummary(); };
  window.openImportQuestions142 = function(){
    ensureModal();
    const modal = document.getElementById('hdImportModal142');
    state.parsed = null; state.fileName = ''; state.fileBuffer = null;
    document.getElementById('hdImportText142').value = '';
    const encoding = document.getElementById('hdImportEncoding142');
    if (encoding) encoding.value = 'auto';
    setFormat('text');
    modal.classList.add('open');
    modal.setAttribute('aria-hidden','false');
    setTimeout(() => document.getElementById('hdImportText142')?.focus(), 30);
  };
  window.closeImportQuestions142 = function(){
    const modal = document.getElementById('hdImportModal142');
    if (modal) { modal.classList.remove('open'); modal.setAttribute('aria-hidden','true'); }
  };
  window.parseImportQuestions142 = parseNow;
  window.insertImportSample142 = insertSample;
  window.applyImportQuestions142 = function(){
    const parsed = state.parsed;
    if (!parsed || countQuestions(parsed) === 0) { setStatus('Сначала разберите данные.', true); return; }
    if (countQuestions(parsed) > MAX_IMPORT_QUESTIONS) { setStatus(`Максимум ${MAX_IMPORT_QUESTIONS} вопросов за один импорт.`, true); return; }
    if (document.body?.dataset?.page === 'builder') {
      const mode = document.querySelector('input[name="hdImportMode142"]:checked')?.value || 'append';
      if (applyToBuilder(parsed, mode)) window.closeImportQuestions142();
      return;
    }
    window.__hdImportDraft142 = parsed;
    updateCreateSummary();
    window.closeImportQuestions142();
    window.showToast?.(`Готово: ${countQuestions(parsed)} вопросов. Они появятся в конструкторе.`);
  };
  document.addEventListener('keydown', event => {
    if (event.key !== 'Escape' || !isOpen()) return;
    window.closeImportQuestions142();
  });
  document.addEventListener('DOMContentLoaded', () => { try { updateCreateSummary(); } catch (error) { console.warn('[hd] подавленное исключение', error); } });
  window.HealthDiaryImport142 = { version:'142.0.0', parseText, parseCsv, parseJson, buildSurvey };
})();
