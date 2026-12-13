/* HealthDiary multi-page routing */
(function(){
  const page=document.body.dataset.page||'';
  const P={root:'index.html',roles:'roles.html',login:'login.html',dashboard:'dashboard.html',create:'create.html',builder:'builder.html',analytics:'analytics.html'};
  const go=(name)=>{window.location.href=P[name]||name};
  /* v293: авторизация роли читается тем же getAuth(), что и в кабинете: там
     учитывается «запомненный» вход (галочка «Запомнить меня», localStorage,
     30 дней). Прямое обращение к sessionStorage оставляло такой вход
     невидимым, и после перезапуска браузера кабинет уводил на выбор роли. */
  const auth=()=>{
    if(typeof window.getAuth==='function')return window.getAuth();
    try{return JSON.parse(sessionStorage.getItem('healthdiary_auth_v1')||'null')}catch(e){return null}
  };

  window.openAbout=()=>go('root');
  window.openRoleSelection=()=>go('roles');
  window.beginLogin=(role)=>{sessionStorage.setItem('healthdiary_login_role',role||'creator'); window.__setLoginRole?.(role||'creator'); go('login');};
  window.openDashboard=()=>go('dashboard');
  window.openAnalytics=()=>go('analytics');
  window.openCreateScreen=()=>{window.__prepareCreatePage?.();go('create');};
  /* v293: выход гасит и «запомненный» вход — иначе после выхода и перезапуска
     браузера пользователь снова оказался бы в кабинете. */
  window.logoutUser=()=>{
    sessionStorage.removeItem('healthdiary_auth_v1');
    sessionStorage.removeItem('healthdiary_role');
    if(typeof hdRememberClear==='function')hdRememberClear();
    if(typeof hdClearServerSession==='function')hdClearServerSession();
    go('roles');
  };

  /* ===== v129: return from the builder to the create screen to refine data ===== */
  const CREATE_DRAFT_KEY='healthdiary_create_draft_v1';
  const readDraft=()=>{try{const raw=localStorage.getItem(CREATE_DRAFT_KEY);return raw?JSON.parse(raw):null}catch(e){return null}};
  const draftMode=()=>new URLSearchParams(window.location.search).get('edit')==='1';

  // Hand the current survey back to the create screen without losing questions.
  window.returnToCreateData=()=>{
    try{
      const payload={
        currentSurveyId:typeof currentSurveyId!=='undefined'?currentSurveyId:null,
        surveyMeta:typeof surveyMeta!=='undefined'?surveyMeta:{},
        questions:typeof questions!=='undefined'?questions:[],
        sections:(typeof sections!=='undefined'?sections:[]).map(s=>({id:s.id,title:s.title||'',description:s.description||''})),
        rules:typeof rules!=='undefined'?rules:[]
      };
      window.__saveBuilderPayload?.(payload);
      localStorage.setItem(CREATE_DRAFT_KEY,JSON.stringify(payload));
    }catch(e){window.showToast?.('Не удалось сохранить данные опроса');return false}
    window.location.href='create.html?edit=1';
    return true;
  };

  // Leave the data screen and restore the builder payload.
  window.returnToBuilder=()=>{
    const draft=readDraft();
    if(!draft){go('dashboard');return false}
    /* v252: режим и период повторных прохождений меняются на этом же экране,
       а черновик хранит снимок surveyMeta до правок. Раньше сюда возвращался
       именно снимок, поэтому конструктор не видел repeatMode:'adaptive' и не
       показывал в правой панели вопроса поле «Порог повтора, %».
       Собираем метаданные формы тем же сборщиком, что и startBuilder(), и
       вливаем их поверх черновика: вопросы/разделы/связи и currentSurveyId
       берём из черновика, поля «Данных опроса» — свежие. Нет сборщика
       (старая сборка) — работает прежнее поведение. */
    const draftMeta=draft.surveyMeta&&typeof draft.surveyMeta==='object'?draft.surveyMeta:{};
    let formMeta=null;
    try{formMeta=typeof window.__collectCreateMetaV29==='function'?window.__collectCreateMetaV29():null}catch(e){formMeta=null}
    /* Пустое название не должно затирать имя из черновика: без него опрос
       станет «Новым опросом» в шапке конструктора. */
    if(formMeta&&typeof formMeta==='object'&&!String(formMeta.title||'').trim())delete formMeta.title;
    const surveyMeta=formMeta&&typeof formMeta==='object'?Object.assign({},draftMeta,formMeta):draftMeta;
    const nextDraft={
      currentSurveyId:draft.currentSurveyId||null,
      surveyMeta,
      questions:draft.questions||[],
      sections:draft.sections||[],
      rules:draft.rules||[]
    };
    try{localStorage.setItem(CREATE_DRAFT_KEY,JSON.stringify(nextDraft))}catch (e) { console.warn('[hd] подавленное исключение', e); }
    window.__saveBuilderPayload?.(nextDraft);
    localStorage.removeItem(CREATE_DRAFT_KEY);
    go('builder');
    return true;
  };

  function setFieldValue(id,value,fireInput){
    const el=document.getElementById(id);
    if(!el||value==null)return;
    el.value=value;
    if(fireInput)el.dispatchEvent(new Event('input',{bubbles:true}));
  }

  // Prefill the create screen from the draft saved by returnToCreateData().
  function restoreCreateDraft(){
    const draft=readDraft();
    if(!draft||!draftMode())return false;
    const meta=draft.surveyMeta||{};
    setFieldValue('startTitle',meta.title||'');
    setFieldValue('startCategory',meta.category||'');
    setFieldValue('startType',meta.type||'');
    setFieldValue('startDescription',meta.description||'',true);
    setFieldValue('startInstruction',meta.instruction||'',true);
    if(meta.access)setFieldValue('startAccess',hdNormalizeAccessLevel(meta.access));
    /* v241: доступ в черновике может отличаться от значения по умолчанию —
       переключатель «Условия назначения» и подпись в панели «Доступ» должны
       показать то же значение, что пришло из конструктора. */
    if(typeof window.hdCreateAccessSync==='function')window.hdCreateAccessSync();
    if(meta.icon)window.startSurveyIcon=meta.icon;
    if(meta.schedule)window.startSchedule=Object.assign({},window.startSchedule||{},meta.schedule);
    /* v246: режим повторных прохождений — в черновике это meta определения
       (плоские ключи repeatMode/repeatCycleDays или объект meta.repeat), v252
       добавляет период: repeatPeriod/repeatWeekday/repeatMonthDay. Восстанавливаем
       их в window.startRepeat, чтобы кнопка «Повторные прохождения» в «Основных
       данных» и модалка #repeatModal показали текущие значения, а возврат в
       конструктор не потерял настройку. Вопросы нужны подсказке «в опросе нет
       баллов»: она решает по meta.scoring и весам вопросов. */
    if(typeof hdRepeatResetState==='function')hdRepeatResetState();
    if(typeof hdRepeatFromMeta==='function'&&typeof hdRepeatRemember==='function'){
      const repeat=hdRepeatFromMeta(meta);
      if(repeat)hdRepeatRemember(repeat);
    }
    window.__hdRepeatSurvey={meta,questions:Array.isArray(draft.questions)?draft.questions:[]};
    /* v252: обновляет и подпись кнопки #repeatPicker, и строку-индикатор. */
    if(typeof hdRepeatSyncSummary==='function')hdRepeatSyncSummary();
    // Category and periodicity live in chip buttons; activate the matching one.
    const catChip=[...document.querySelectorAll('#categoryChips .chip')].find(c=>c.dataset.value===String(meta.category||''));
    if(catChip)catChip.click();
    const typeChip=[...document.querySelectorAll('#typeChips .chip')].find(c=>c.dataset.value===String(meta.type||''));
    if(typeChip)typeChip.click();
    if(typeof window.selectRespondentChip==='function')window.selectRespondentChip(meta.respondent==='clinician'?'clinician':'patient');
    // Edit mode reads as editing, not as creating a new survey.
    const kicker=document.querySelector('#startScreen .start-v26-kicker');
    if(kicker)kicker.textContent='РЕДАКТИРОВАНИЕ ОПРОСА';
    const heroTitle=document.querySelector('#startScreen .start-v26-hero h1');
    if(heroTitle)heroTitle.textContent='Редактирование опроса';
    const heroLead=document.querySelector('#startScreen .start-v26-hero p');
    if(heroLead)heroLead.textContent='Уточните данные опроса — вопросы и связи сохранятся.';
    const cta=document.querySelector('#startScreen .start-v26-primary');
    if(cta)cta.innerHTML='Редактировать <span>→</span>';
    const backBtn=document.querySelector('#startScreen .start-v26-inline-back');
    if(backBtn){backBtn.setAttribute('onclick','window.returnToBuilder?.()');backBtn.textContent='← Вернуться в Конструктор';}
    const list=document.getElementById('startSectionsList');
    const titles=(draft.sections||[]).map(s=>String(s.title||'').trim()).filter(Boolean);
    if(list&&titles.length&&typeof addStartSectionField==='function'){
      list.innerHTML='';
      titles.forEach(title=>addStartSectionField(title,false));
    }
    return true;
  }

  // The draft keeps the questions; only the survey meta and section titles are refreshed.
  function mergeCreateDraft(draft,meta){
    const draftSections=(draft.sections||[]).slice();
    const inputTitles=[...document.querySelectorAll('.start-section-input')].map(x=>x.value.trim()).filter(Boolean);
    const titles=inputTitles.length?inputTitles:['Основной раздел'];
    const merged=titles.map((title,i)=>{
      const match=draftSections.find(s=>String(s.title||'').trim()===title)||draftSections[i];
      return {id:match?match.id:(i+1),title,description:match?.description||'',collapsed:false};
    });
    const ids=new Set(merged.map(s=>Number(s.id)));
    const fallbackId=merged[0]?.id;
    const keptQuestions=(draft.questions||[]).map(q=>{
      const question=Object.assign({},q);
      if(!ids.has(Number(question.sectionId)))question.sectionId=fallbackId;
      return question;
    });
    /* v246: meta экрана «Данные опроса» знает только поля этого экрана —
       подсчёт баллов (meta.scoring), методика, инструмент и режим повторных
       прохождений живут в черновике. Раньше они терялись при возврате в
       конструктор, и сохранение стирало баллы опроса: адаптивный режим,
       который отбирает вопросы по баллам, остался бы без них. Сливаем:
       поля экрана главнее, остальное берём из черновика. */
    const nextMeta=Object.assign({},draft.surveyMeta&&typeof draft.surveyMeta==='object'?draft.surveyMeta:{},meta);
    window.__saveBuilderPayload?.({currentSurveyId:draft.currentSurveyId||null,surveyMeta:nextMeta,questions:keptQuestions,sections:merged,rules:draft.rules||[]});
    localStorage.removeItem(CREATE_DRAFT_KEY);
    return true;
  }

  window.selectRole=(role)=>{
    const a=auth();
    if(!a || a.role!==role){window.beginLogin(role);return;}
    sessionStorage.setItem('healthdiary_role',role);
    go(role==='analytics'?'analytics':'dashboard');
  };

  window.editSurvey=(id)=>{
    const list=window.__hdLoadSurveys?window.__hdLoadSurveys():JSON.parse(localStorage.getItem('healthdiary_surveys_v3')||'[]');
    const s=list.find(x=>x.id===id); if(!s)return;
    window.__saveBuilderPayload?.({currentSurveyId:id,surveyMeta:s.meta||{},questions:s.questions||[],sections:s.sections||[],rules:s.rules||[]});
    go('builder');
  };

  if(page==='login'){
    const queryRole=new URLSearchParams(window.location.search).get('role');
    const role=(queryRole==='analytics'||queryRole==='creator')?queryRole:(sessionStorage.getItem('healthdiary_login_role')||'creator');
    sessionStorage.setItem('healthdiary_login_role',role);
    window.__setLoginRole?.(role);
    const account=role==='analytics'?{roleLabel:'Аналитик'}:{roleLabel:'Архитектор опросов'};
    const label=document.getElementById('loginRoleLabel'), icon=document.getElementById('loginRoleIcon'), desc=document.getElementById('loginDescription');
    if(label)label.textContent=account.roleLabel;
    if(icon)icon.innerHTML=role==='analytics'?'<svg viewBox="0 0 32 32"><path d="M6 25V15M13 25V9M20 25V12M27 25V5"></path><path d="M4 25h25"></path></svg>':'✦';
    if(desc)desc.textContent=role==='analytics'?'Доступ к данным пациентов и аналитике доступен только пользователям с аналитической ролью.':'Доступ к созданию и редактированию опросов доступен только пользователям с ролью архитектора.';
  }

  if(page==='create'){
    window.__prepareCreatePage?.();
    const start=document.getElementById('startScreen');
    start?.classList.add('active');
    const resetCreateScroll=()=>{
      if(start){start.scrollTop=0;start.scrollLeft=0;start.style.scrollBehavior='auto';}
      document.documentElement.scrollTop=0;
      document.body.scrollTop=0;
      window.scrollTo(0,0);
    };
    resetCreateScroll();
    requestAnimationFrame(resetCreateScroll);
    setTimeout(resetCreateScroll,60);
    // Restore after the default values are applied by the DOMContentLoaded handlers,
    // otherwise the respondent toggle and other fields reset back to defaults.
    const restoreAfterDefaults=()=>{try{restoreCreateDraft()}catch (e) { console.warn('[hd] подавленное исключение', e); }};
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',()=>setTimeout(restoreAfterDefaults,0),{once:true});
    else setTimeout(restoreAfterDefaults,0);
  }

  if(page==='builder'){
    const ok=window.__prepareBuilderPage?.();
    if(!ok){go('create');return;}
    document.getElementById('builderScreen')?.classList.add('active');
    setTimeout(()=>window.enterBuilder?.(),0);
  }

  if(page==='dashboard'){
    if(!auth() || auth().role!=='creator'){go('roles');return;}
    setTimeout(()=>window.renderDashboard?.(),0);
  }
  if(page==='analytics'){
    if(!auth() || auth().role!=='analytics'){go('roles');return;}
    /* v186: openAnalyticsProfile не переопределяется — шапка открывает меню
       профиля (см. app-analytics-and-platform.js и app-auth-and-roles.js). */
    setTimeout(()=>{window.renderAnalyticsClients?.();window.renderAnalyticsHeader?.();},0);
  }

  /* Start screen -> persist state, then open the real builder document. */
  window.startBuilder=()=>{
    const title=document.getElementById('startTitle')?.value.trim()||'';
    if(!title){window.showToast?.('Введите название опроса — это единственное обязательное поле');document.getElementById('startTitle')?.focus();return false;}
    const meta=window.__collectCreateMetaV29?.();
    if(meta){
      const draft=readDraft();
      if(draft&&draftMode()){
        mergeCreateDraft(draft,meta);
        go('builder');
        return true;
      }
      const sectionTitles=[...document.querySelectorAll('.start-section-input')].map(x=>x.value.trim()).filter(Boolean);
      const imported=window.__hdImportDraft142;
      if(imported&&typeof window.__hdBuildImportedSurvey142==='function'){
        const built=window.__hdBuildImportedSurvey142(imported,{defaultTitle:sectionTitles[0]||'Основной раздел'});
        if(built&&built.questions.length){
          window.__saveBuilderPayload?.({currentSurveyId:null,surveyMeta:meta,questions:built.questions,sections:built.sections,rules:built.rules});
          window.__hdImportDraft142=null;
          window.updateImportSummary142?.();
          go('builder');
          return true;
        }
      }
      const sections=(sectionTitles.length?sectionTitles:['Основной раздел']).map((title,i)=>({id:i+1,title,description:'',collapsed:false}));
      const q={id:1,sectionId:sections[0].id,x:80,y:100,text:'',type:'single',options:['Вариант 1','Вариант 2'],scaleMin:1,scaleMax:10};
      window.__saveBuilderPayload?.({currentSurveyId:null,surveyMeta:meta,questions:[q],sections,rules:[]});
      go('builder');
      return true;
    }
    /* fallback for older app builds */
    go('builder'); return true;
  };

  if(page==='create'){
    /* The original wizard can call startBuilder directly; the route-aware version above is authoritative. */
    const title=document.getElementById('startTitle');
    title?.addEventListener('keydown',e=>{if(e.key==='Enter'){e.preventDefault();window.startBuilder();}});
  }
})();
