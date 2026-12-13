/* HealthDiary module: Authentication prototype, role selection and related UI bridges.
 * Load order is defined in the HTML pages and documented in ../CONTEXT.md.
 */
/* ================= v9 refinements ================= */
function handleProfilePhoto(e){
    const file=e.target.files?.[0];
    if(!file)return;
    if(!file.type.startsWith('image/')){showToast('Выберите изображение');return}
    const reader=new FileReader();
    reader.onload=()=>{
        creatorProfile.photo=reader.result;
        const avatar=document.getElementById('profileAvatarLarge');
        if(avatar)avatar.innerHTML=`<img src="${escapeAttr(reader.result)}" alt="Фото профиля">`;
    };
    reader.readAsDataURL(file);
}
function renderProfileAvatar(){
    const avatar=document.getElementById('profileAvatarLarge');
    if(!avatar)return;
    avatar.innerHTML=creatorProfile.photo
        ? `<img src="${escapeAttr(creatorProfile.photo)}" alt="Фото профиля">`
        : '<svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="3.2"></circle><path d="M5.8 19c.8-3.2 3-5 6.2-5s5.4 1.8 6.2 5"></path></svg>';
}
const _saveCreatorProfileV9=saveCreatorProfile;
saveCreatorProfile=function(){
    /* v220: на dashboard.html профиль архитектора — экран кабинета с полями
       hdDoctor*, поэтому сохранение выполняет общий код профиля врача. */
    if(document.getElementById('hdDoctorProfileForm')&&typeof hdDoctorProfileSave==='function')return hdDoctorProfileSave();
    creatorProfile.photo=creatorProfile.photo||'';
    creatorProfile={
        ...creatorProfile,
        firstName:document.getElementById('profileFirstName').value.trim(),lastName:document.getElementById('profileLastName').value.trim(),
        profession:document.getElementById('profileProfession').value.trim(),position:document.getElementById('profilePosition').value.trim(),
        workplace:document.getElementById('profileWorkplace').value.trim(),city:document.getElementById('profileCity').value.trim(),
        email:document.getElementById('profileEmail').value.trim(),phone:document.getElementById('profilePhone').value.trim(),bio:document.getElementById('profileBio').value.trim()
    };
    localStorage.setItem(PROFILE_KEY,JSON.stringify(creatorProfile));updateAdminProfileUI();renderProfileIdentity();setProfileEditing(false);closeCreatorProfile();showToast('Профиль архитектора сохранён');
};
const _openCreatorProfileV9=openCreatorProfile;
let profileEditing=false;
function setProfileEditing(enabled){
    profileEditing=!!enabled;
    const modal=document.getElementById('profileModal'); if(!modal)return;
    modal.classList.toggle('profile-editing',profileEditing);
    modal.querySelectorAll('.profile-form-grid input,.profile-form-grid textarea').forEach(el=>el.disabled=!profileEditing);
    const photo=document.getElementById('profilePhotoInput'); if(photo)photo.disabled=!profileEditing;
    const edit=document.querySelector('.profile-edit-soft'); if(edit){edit.textContent=profileEditing?'Редактирование':'Редактировать';edit.setAttribute('aria-pressed',String(profileEditing));}
    const save=document.querySelector('.profile-save'); if(save)save.disabled=!profileEditing;
}
function toggleProfileEditing(){setProfileEditing(!profileEditing);if(profileEditing)focusProfileSection('personal')}
openCreatorProfile=function(){
    /* v220: профиль архитектора открывается экраном кабинета, а не модалкой. */
    if(typeof hdCreatorGo==='function'&&typeof hdCreatorScreensPresent==='function'&&hdCreatorScreensPresent()){
        return hdCreatorGo('profile');
    }
    creatorProfile=loadCreatorProfile();const map={profileFirstName:'firstName',profileLastName:'lastName',profileProfession:'profession',profilePosition:'position',profileWorkplace:'workplace',profileCity:'city',profileEmail:'email',profilePhone:'phone',profileBio:'bio'};Object.entries(map).forEach(([id,key])=>{const el=document.getElementById(id);if(el)el.value=creatorProfile[key]||''});renderProfileAvatar();renderProfileIdentity();const input=document.getElementById('profilePhotoInput');if(input){input.value='';input.disabled=true}const m=document.getElementById('profileModal');m.classList.add('open');m.setAttribute('aria-hidden','false');setProfileEditing(false)
};

function toggleBuilderPanel(side){
    const main=document.querySelector('.builder-main');if(!main)return;
    const cls=side==='left'?'panel-left-collapsed':'panel-right-collapsed';
    main.classList.toggle(cls);
    requestAnimationFrame(()=>renderSvg());
}

function builderActionWidgets(){
    return `<div class="fullscreen-tools-head"><span class="eyebrow">ИНСТРУМЕНТЫ</span><button class="fullscreen-exit" onclick="event.stopPropagation();toggleBuilderFullscreen()" title="Свернуть полноэкранный режим" aria-label="Свернуть полноэкранный режим">↙</button></div>
    <button type="button" class="fullscreen-tool undo-tool" onclick="event.stopPropagation();undoLastAction()"><span>↶</span>Отменить</button>
    <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();makeSequential()"><span>→</span>Последовательно</button>
    <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();autoLayout()"><span>✣</span>Автораскладка</button>
    <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();preview()"><span>◉</span>Предпросмотр</button>
    <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();toggleGrid()"><span>⊞</span>Сетка</button>
    <button type="button" class="fullscreen-tool" onclick="event.stopPropagation();resetZoom()"><span>100%</span>Масштаб</button>
    <button type="button" class="fullscreen-tool save-tool" onclick="event.stopPropagation();saveSurvey()"><span class="floppy-icon"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 3.5h11.8L20.5 7v13.5H5z" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"/><path d="M8 3.5v6h8v-6M8.5 20.5v-5h7v5" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round"/><path d="M17.5 4.5h1" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/></svg></span>Сохранить</button>
    <button type="button" class="fullscreen-tool publish-tool" onclick="event.stopPropagation();publishSurvey()"><span>✓</span>Опубликовать</button>`;
}
function toggleBuilderFullscreen(){
    const screen=document.getElementById('builderScreen');
    const main=document.querySelector('.builder-main');
    if(!screen||!main)return;
    const active=screen.classList.toggle('builder-fullscreen');
    document.body.classList.toggle('builder-fullscreen-body',active);
    if(active){
        main.classList.add('panel-left-collapsed','panel-right-collapsed');
        let tools=document.getElementById('fullscreenTools');
        if(!tools){tools=document.createElement('aside');tools.id='fullscreenTools';tools.className='fullscreen-tools';screen.appendChild(tools)}
        tools.innerHTML=builderActionWidgets();
        tools.setAttribute('aria-hidden','false');
    }else{
        main.classList.remove('panel-left-collapsed','panel-right-collapsed');
        const tools=document.getElementById('fullscreenTools');
        if(tools){tools.setAttribute('aria-hidden','true');tools.remove();}
    }
    requestAnimationFrame(()=>{applyZoom();renderSvg()});
}

function layoutSectionsVertically(mode='auto'){
    if(!questions.length)return;
    /* v232: шаг раскладки считается по расчётной высоте карточки (hdNodeCardHeight
       из app-builder-core.js), а не фиксированными 245/220 px: карточки с вариантами
       ответа выше, и при фиксированном шаге они наезжали друг на друга. Раздел
       начинается ниже низа последнего ряда с запасом под рамку (64 px сверху,
       12 px снизу) и зазор ≥40 px. */
    const cardH=q=>(typeof hdNodeCardHeight==='function'?hdNodeCardHeight(q):205);
    const ROW_GAP=32, SECTION_GAP=120;
    const adj={};questions.forEach(q=>adj[q.id]=[]);rules.forEach(r=>{if(adj[r.from])adj[r.from].push(r.to)});
    const indeg={};questions.forEach(q=>indeg[q.id]=0);rules.forEach(r=>{if(indeg[r.to]!=null)indeg[r.to]++});
    const queue=questions.filter(q=>indeg[q.id]===0).map(q=>q.id),level={};queue.forEach(id=>level[id]=0);let guard=0;
    while(queue.length&&guard++<1000){const id=queue.shift();(adj[id]||[]).forEach(to=>{level[to]=Math.max(level[to]??0,(level[id]||0)+1);indeg[to]--;if(indeg[to]===0)queue.push(to)})}
    questions.forEach(q=>{if(level[q.id]==null)level[q.id]=0});
    let sectionY=90;
    sections.forEach(section=>{
        const qs=questions.filter(q=>q.sectionId===section.id);
        if(!qs.length)return;
        if(mode==='sequential'){
            let y=sectionY;
            qs.forEach(q=>{q.x=260;q.y=y;y+=cardH(q)+ROW_GAP});
            sectionY=Math.max(sectionY,y-ROW_GAP)+SECTION_GAP;
        }else{
            const cols={};qs.forEach(q=>(cols[level[q.id]]??=[]).push(q));
            const levels=Object.keys(cols).sort((a,b)=>+a-+b);
            let bottom=sectionY;
            levels.forEach(l=>{
                let y=sectionY;
                cols[l].forEach(q=>{q.x=90+Number(l)*390;q.y=y;y+=cardH(q)+ROW_GAP});
                bottom=Math.max(bottom,y-ROW_GAP);
            });
            sectionY=bottom+SECTION_GAP;
        }
    });
}

function makeSequential(){
    if(questions.length<2){showToast('Добавьте минимум два вопроса');return}
    rules=[];
    // Chain every question in section order, but keep the user's own layout:
    // cards and section frames stay exactly where they are.
    const ordered=[];
    sections.forEach(section=>{
        questions.filter(q=>Number(q.sectionId)===Number(section.id))
            .sort((a,b)=>(Number(a.y)||0)-(Number(b.y)||0)||(Number(a.x)||0)-(Number(b.x)||0))
            .forEach(q=>ordered.push(q));
    });
    questions.forEach(q=>{if(!ordered.includes(q))ordered.push(q)});
    ordered.forEach((q,i)=>{
        if(i<ordered.length-1)rules.push({id:nextRId++,from:q.id,to:ordered[i+1].id,answer:'',isFromTop:true,kind:'normal'});
    });
    render();
    requestAnimationFrame(()=>fitCanvas());
    showToast('Вопросы соединены последовательно, разделы сохранены');
}
function autoLayout(){
    if(!questions.length){showToast('Добавьте вопросы');return}
    layoutSectionsVertically('auto');render();requestAnimationFrame(()=>fitCanvas());showToast(rules.length?'Схема аккуратно перестроена':'Добавьте связи или нажмите «Последовательно» для построения цепочки');
}
const _updateAdminProfileUIV9=updateAdminProfileUI;
updateAdminProfileUI=function(){
    _updateAdminProfileUIV9();
    const a=document.querySelector('.admin-avatar');
    if(a){a.innerHTML=creatorProfile.photo?`<img src="${escapeAttr(creatorProfile.photo)}" alt="Фото профиля">`:'<svg viewBox="0 0 32 32"><path d="M16 27C16 19 17 12 24 6C25 15 22 22 16 27Z"></path><path d="M16 27C16 20 12 15 7 13C7 20 10 24 16 27Z"></path><path d="M16 27V8"></path></svg>'}
};

/* ================= v13 authentication + analytics ================= */
const AUTH_KEY = 'healthdiary_auth_v1';
/* v293: «Запомнить меня» на входе. Галочка включена — вход переживает
 * закрытие браузера (запись в localStorage с TTL 30 дней), выключена —
 * только текущая вкладка (sessionStorage, как было). Хранится не пароль и не
 * хеш, а сама сессия: объект авторизации роли и серверный токен, если он есть.
 * Запись одна — HD_REMEMBER_KEY: {"auth":{…},"session":{…},"savedAt":…,"expiresAt":…}.
 * TTL проверяется при каждом чтении, просроченная запись удаляется. */
const HD_REMEMBER_KEY='healthdiary_remember_login_v1';
const HD_REMEMBER_PREF_KEY='healthdiary_remember_login_pref_v1';
const HD_REMEMBER_TTL_MS=30*24*60*60*1000;
function hdRememberRead(){
    try{
        const raw=localStorage.getItem(HD_REMEMBER_KEY);
        if(!raw)return null;
        const record=JSON.parse(raw);
        if(!record||typeof record!=='object')return null;
        const expires=Number(record.expiresAt)||0;
        if(!expires||expires<=Date.now()){
            /* Срок вышел (или запись без срока — от старой сборки). */
            try{localStorage.removeItem(HD_REMEMBER_KEY)}catch(e){}
            return null;
        }
        return record;
    }catch(e){return null}
}
function hdRememberRecord(){
    return hdRememberRead()||{auth:null,session:null,savedAt:0,expiresAt:0};
}
/* Обновить запись: auth и/или session. Срок отсчитывается заново. */
function hdRememberPatch(patch){
    try{
        const record=hdRememberRecord();
        if(Object.prototype.hasOwnProperty.call(patch||{},'auth'))record.auth=patch.auth||null;
        if(Object.prototype.hasOwnProperty.call(patch||{},'session'))record.session=patch.session||null;
        if(!record.auth&&!record.session){localStorage.removeItem(HD_REMEMBER_KEY);return null}
        record.savedAt=Date.now();
        record.expiresAt=record.savedAt+HD_REMEMBER_TTL_MS;
        localStorage.setItem(HD_REMEMBER_KEY,JSON.stringify(record));
        return record;
    }catch(e){return null}
}
function hdRememberClear(){
    try{localStorage.removeItem(HD_REMEMBER_KEY)}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
function hdRememberPrefGet(){
    try{return localStorage.getItem(HD_REMEMBER_PREF_KEY)==='1'}catch(e){return false}
}
function hdRememberPrefSet(on){
    try{
        if(on)localStorage.setItem(HD_REMEMBER_PREF_KEY,'1');
        else localStorage.removeItem(HD_REMEMBER_PREF_KEY);
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
}
/* Выбор пользователя в момент входа: галочка на форме, иначе сохранённое
   предпочтение (если формы нет — вход по локальной учётке с другой страницы). */
function hdRememberChoice(){
    const box=document.getElementById('rememberLogin');
    if(box)return !!box.checked;
    return hdRememberPrefGet();
}
/* Восстановить состояние галочки на странице входа и запоминать переключения. */
function hdRememberInit(){
    const box=document.getElementById('rememberLogin');
    if(!box)return;
    box.checked=hdRememberPrefGet();
    box.addEventListener('change',()=>hdRememberPrefSet(!!box.checked));
}
let loginRole = 'creator';
/* Авторизация роли: сначала текущая вкладка, затем «запомненный» вход. */
function getAuth(){
    try{
        const raw=sessionStorage.getItem(AUTH_KEY);
        if(raw){
            const parsed=JSON.parse(raw);
            if(parsed)return parsed;
        }
        const record=hdRememberRead();
        return record&&record.auth?record.auth:null;
    }catch(e){return null}
}
function setAuth(role,user,remember){
    const auth={role,email:user.email,name:user.name,loginAt:new Date().toISOString()};
    try{sessionStorage.setItem(AUTH_KEY,JSON.stringify(auth))}catch(e){}
    /* Без галочки «долгий» вход гасится: иначе прошлая запомненная сессия
       вернула бы пользователя в кабинет после повторного входа. */
    if(remember===true)hdRememberPatch({auth});
    else hdRememberClear();
    return auth;
}
function beginLogin(role){
    loginRole=role;
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    document.getElementById('loginScreen')?.classList.add('active');
    const label=document.getElementById('loginRoleLabel'), icon=document.getElementById('loginRoleIcon'), desc=document.getElementById('loginDescription');
    if(label)label.textContent=role==='analytics'?'Аналитик':'Архитектор опросов';
    if(icon)icon.innerHTML=role==='analytics'?'<svg viewBox="0 0 32 32"><path d="M6 25V15M13 25V9M20 25V12M27 25V5"></path><path d="M4 25h25"></path></svg>':'✦';
    if(desc)desc.textContent=role==='analytics'?'Доступ к данным пациентов и аналитике доступен только пользователям с аналитической ролью.':'Доступ к созданию и редактированию опросов доступен только пользователям с ролью архитектора.';
    const email=document.getElementById('loginEmail'), pass=document.getElementById('loginPassword'), err=document.getElementById('loginError');
    if(email)email.value=''; if(pass)pass.value=''; if(err)err.textContent='';
    requestAnimationFrame(()=>email?.focus());
}
function handleLogin(e){
    e.preventDefault();
    const email=document.getElementById('loginEmail')?.value.trim().toLowerCase();
    const password=document.getElementById('loginPassword')?.value||'';
    const err=document.getElementById('loginError');
    const account=getAccount(loginRole,email);
    if(!account || (typeof account.password==='string' ? password!==account.password : true)){
        if(err)err.textContent='Не удалось войти. Проверьте почту и пароль.';
        document.getElementById('loginPassword')?.focus();
        return;
    }
    setAuth(loginRole,account);
    if(loginRole==='analytics') selectRole('analytics'); else selectRole('creator');
    showToast('Вход выполнен');
}
function logoutUser(){
    sessionStorage.removeItem(AUTH_KEY);
    sessionStorage.removeItem('healthdiary_role');
    if(typeof hdRememberClear==='function')hdRememberClear();
    openRoleSelection();
    showToast('Вы вышли из аккаунта');
}
/* v240: «глаз» показа/скрытия пароля. Кнопка живёт внутри .login-input-wrap,
   поэтому поле ищется рядом — один обработчик обслуживает вход, регистрацию и
   повтор пароля. Состояние хранится в type самого <input> и в aria-pressed
   кнопки, поэтому сброс — это hdResetPasswordVisibility (type снова password). */
function hdPasswordInputFor(button){
    if(!button)return null;
    const wrap=button.closest('.login-input-wrap');
    const scope=wrap||button.parentElement;
    return scope?scope.querySelector('input[type="password"],input[type="text"]'):null;
}
function hdPasswordSetVisible(button,visible){
    const input=hdPasswordInputFor(button);
    if(!input)return;
    const shown=!!visible;
    input.type=shown?'text':'password';
    const label=shown?'Скрыть пароль':'Показать пароль';
    button.setAttribute('aria-pressed',shown?'true':'false');
    button.setAttribute('aria-label',typeof hdT==='function'?hdT(label):label);
    /* i18n хранит исходную подпись в __hdAttrOrigin: без синхронизации
       MutationObserver вернул бы «Показать» поверх «Скрыть». */
    if(button.__hdAttrOrigin)button.__hdAttrOrigin['aria-label']=label;
    button.classList.toggle('is-visible',shown);
}
function hdTogglePassword(button){
    const input=hdPasswordInputFor(button);
    if(!input)return;
    hdPasswordSetVisible(button,input.type==='password');
}
function hdResetPasswordVisibility(scope){
    const root=scope||document;
    Array.prototype.forEach.call(root.querySelectorAll('.password-toggle'),button=>hdPasswordSetVisible(button,false));
}
/* Совместимость: старый onclick="toggleLoginPassword()" на странице входа. */
function toggleLoginPassword(){
    const button=document.getElementById('loginPassword')?.closest('.login-input-wrap')?.querySelector('.password-toggle');
    hdTogglePassword(button);
}
/* v208: демонстрационных пациентов больше нет. Без серверной сессии кабинет
   показывает «—» в счётчиках и честные пустые состояния: продуктовая
   концепция кабинета запрещает демо-цифры в KPI, а фейковые строки не должны
   выглядеть как реальные пациенты. */
function hdCabinetServerReady(){
    return typeof hdServerSession==='function'&&!!hdServerSession();
}
/* Единый гейт «нужна серверная сессия»: список пациентов и библиотека. */
function hdCabinetLoginGate(title,hint){
    return '<div class="hd-cab-empty hd-cab-login-gate"><b>'+escapeHtml(title)+'</b>'
        +'<span>'+escapeHtml(hint)+'</span>'
        +'<a class="hd-cab-primary" href="login.html?role=analytics">'+escapeHtml(hdT('Войти'))+'</a></div>';
}
function renderAnalyticsClients(){
    hdCabinetSyncChrome();
    if(hdCabinetServerReady()){
        if(document.getElementById('analyticsClientList'))hdClinicianRenderPatients();
        return;
    }
    /* Демо-пустота согласована с моделью главной: KPI-карточки недоступны,
       новости и график — спокойные пустые состояния. */
    ['hdHomeKpiPercent','hdHomeKpiPatients','hdHomeKpiSurveys','hdHomeKpiCompleted']
        .forEach(id=>hdClinicianSetText(id,'—'));
    ['hdHomeKpiPercentHint','hdHomeKpiPatientsHint','hdHomeKpiSurveysHint','hdHomeKpiCompletedHint']
        .forEach(id=>hdClinicianSetText(id,'нет данных'));
    hdCabinetRenderActive();
    hdCabinetRenderHome([]);
    /* v294: без серверной сессии запросов нет — бейдж и блок не показываются. */
    __hdCabinetRequests=null;
    hdClinicianRenderRequests();
    const list=document.getElementById('analyticsClientList');
    if(list)list.innerHTML=hdCabinetLoginGate('Нужна серверная сессия','Пациенты и прохождения загружаются из базы HealthDiary после входа.');
}

/* ── v293: состояние вида в адресе (hash) ────────────────────────────────
 * F5 больше не «сбрасывает» кабинет на главную: раздел и открытая карточка
 * пациента живут в адресе и восстанавливаются после перезагрузки.
 *   analytics.html#view=patients
 *   analytics.html#patient=<id>
 *   analytics.html#patient=<id>&survey=<templateId>
 *   analytics.html#patient=<id>&survey=<templateId>&step=journal
 *   dashboard.html#view=settings
 * Каждое действие пользователя добавляет запись истории (pushState), поэтому
 * «Назад» в браузере проходит те же шаги в обратном порядке, а popstate
 * применяет состояние из адреса без перезагрузки документа. sessionStorage не
 * нужен: адрес сам переживает F5 и переносится ссылкой.
 * Ключи ограничены списком HD_VIEW_HASH_KEYS: чужие hash-параметры (например,
 * #examples на лендинге) сюда не попадают.
 */
const HD_VIEW_HASH_KEYS=['view','patient','survey','step'];
let __hdViewUrlDepth=0;      /* сколько записей истории добавили мы */
let __hdViewUrlQuiet=false;  /* true — навигация из popstate: адрес уже верный */
function hdViewUrlQuiet(value){__hdViewUrlQuiet=!!value}
function hdViewUrlCurrent(){return String(location.hash||'').replace(/^#/,'')}
function hdViewHashRead(){
    const raw=hdViewUrlCurrent();
    const params={};
    if(!raw)return params;
    raw.split('&').forEach(pair=>{
        if(!pair)return;
        const index=pair.indexOf('=');
        const key=index<0?pair:pair.slice(0,index);
        if(HD_VIEW_HASH_KEYS.indexOf(key)<0)return;
        const value=index<0?'':pair.slice(index+1);
        try{params[key]=decodeURIComponent(value)}catch(e){params[key]=value}
    });
    return params;
}
/* Адрес без hash: тот же документ, тот же search. */
function hdViewUrlBare(){return String(location.pathname||'')+String(location.search||'')}
function hdViewUrlPush(hash){
    if(__hdViewUrlQuiet)return false;
    const text=String(hash||'');
    if(hdViewUrlCurrent()===text)return false;
    try{
        history.pushState({hdView:1},'',text?('#'+text):hdViewUrlBare());
        __hdViewUrlDepth+=1;
        return true;
    }catch(e){return false}
}
function hdViewUrlReplace(hash){
    if(__hdViewUrlQuiet)return false;
    const text=String(hash||'');
    if(hdViewUrlCurrent()===text)return false;
    try{history.replaceState({hdView:1},'',text?('#'+text):hdViewUrlBare());return true}catch(e){return false}
}
/* Шаг назад по нашей же истории; без истории — запасное действие (fallback). */
function hdViewUrlBack(fallback){
    if(__hdViewUrlDepth>0){
        __hdViewUrlDepth-=1;
        try{history.back();return true}catch(e){__hdViewUrlDepth+=1}
    }
    if(typeof fallback==='function')fallback();
    return false;
}
function hdViewUrlNotePop(){__hdViewUrlDepth=Math.max(0,__hdViewUrlDepth-1)}

/* ── v186/v190: навигация кабинета ──────────────────────────────── */
/*
 * «Главная» и «Пациенты» — секции каркаса; «Профиль аналитика», «Мои опросы»
 * и «Настройки» — экраны внутри #hdProfileScreen, где видна ровно одна панель.
 * Шапка (kicker, заголовок, подзаголовок) общая и меняется вместе с экраном.
 */
let __hdCabinetView='patients';
const HD_CABINET_PAGE_COPY={
    /* v196: на «Главной» подзаголовок убран — карточки говорят сами за себя. */
    home:{kicker:'КАБИНЕТ АНАЛИТИКА',title:'Главная',lead:''},
    /* v225: список пациентов — только «мои» (GET /api/clinician/patients):
       полного списка всех пациентов в кабинете больше нет, добавление — через
       диалог поиска по общему списку. */
    patients:{kicker:'КАБИНЕТ АНАЛИТИКА',title:'Мои пациенты',lead:'Пациенты, которые подтвердили добавление, и их последние прохождения.'},
    /* v225: «История» вместо экрана «Скрытые»: удалённые пациенты с кнопкой
       «Вернуть» и лента событий по «моим» пациентам. */
    history:{kicker:'КАБИНЕТ АНАЛИТИКА',title:'История',lead:'Удалённые пациенты и лента событий: добавления, удаления, заметки и завершённые опросы.'},
    profile:{kicker:'ПРОФИЛЬ АНАЛИТИКА',title:'Профиль аналитика',lead:'Имя, специализация, клиника и контакты — то, что видно в кабинете.'},
    library:{kicker:'МОИ ОПРОСЫ',title:'Мои опросы',lead:'Мои опросы и поиск — всё, что можно назначить пациенту.'},
    settings:{kicker:'НАСТРОЙКИ',title:'Настройки кабинета',lead:'Уведомления, оформление и аккаунт аналитика.'},
    /* v228: «Инструкция» — короткая справка для врача, как в кабинете архитектора. */
    instructions:{kicker:'СПРАВКА',title:'Инструкция',lead:'Как работать в кабинете аналитика: пациенты, опросы, история, статусы и уведомления.'}
};
/* v190: профиль, «Мои опросы» и настройки — три самостоятельных экрана без
   вкладок. Панели остались прежними (id сохранены), меняется только то, какая
   из них видна: hdCabinetGo показывает ровно одну.
   v228: «Инструкция» добавлена четвёртой панелью того же экрана. */
const HD_CABINET_PANELS={profile:'hdProfilePanelProfile',library:'hdProfilePanelLibrary',settings:'hdProfilePanelSettings',instructions:'hdProfilePanelInstructions'};
function hdCabinetShowPanel(key){
    Object.keys(HD_CABINET_PANELS).forEach(name=>{
        const panel=document.getElementById(HD_CABINET_PANELS[name]);
        if(panel)panel.hidden=name!==key;
    });
}
function hdCabinetSetNav(target){
    document.querySelectorAll('[data-hd-cab-nav]').forEach(btn=>{
        const value=btn.dataset.hdCabNav;
        const active=value===target;
        btn.classList.toggle('active',active);
        if(active)btn.setAttribute('aria-current','page');
        else btn.removeAttribute('aria-current');
    });
}
function hdCabinetApplyPageCopy(key){
    const copy=HD_CABINET_PAGE_COPY[key]||HD_CABINET_PAGE_COPY.patients;
    const kicker=document.getElementById('hdCabinetKicker');
    const title=document.getElementById('hdCabinetTitle');
    const lead=document.getElementById('hdCabinetLead');
    if(kicker)kicker.textContent=copy.kicker;
    if(title)title.textContent=copy.title;
    /* v196: пустой подзаголовок не занимает место — у «Главной» его нет. */
    if(lead){
        lead.textContent=copy.lead||'';
        if(copy.lead)lead.removeAttribute('hidden');
        else lead.setAttribute('hidden','');
    }
    document.title=hdT(copy.title)+' — HealthDiary';
}
function hdCabinetScrollTop(){
    const screen=document.getElementById('analyticsScreen');
    if(screen)try{screen.scrollTo({top:0,behavior:'auto'})}catch(e){screen.scrollTop=0}
    try{window.scrollTo(0,0)}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
/* Один вход для сайдбара, меню профиля и «Библиотека →».
   v190: «Главная», «Пациенты» и «История» — разные секции каркаса, а «Профиль
   аналитика», «Мои опросы» и «Настройки» — три независимых экрана внутри
   #hdProfileScreen без вкладок: видна ровно одна панель.
   v225: экран «Скрытые» больше не существует — его место заняла «История».
   v228: «Инструкция» — четвёртая панель того же экрана (#hdProfilePanelInstructions). */
function hdCabinetGo(view){
    const key=HD_CABINET_PAGE_COPY[view]?view:'patients';
    __hdCabinetView=key;
    const secondary=key==='profile'||key==='library'||key==='settings'||key==='instructions';
    const home=document.getElementById('hdCabinetHome');
    const patients=document.getElementById('hdCabinetPatients');
    const history=document.getElementById('hdCabinetHistory');
    const profileScreen=document.getElementById('hdProfileScreen');
    if(home)home.hidden=key!=='home';
    if(patients)patients.hidden=key!=='patients';
    if(history)history.hidden=key!=='history';
    if(profileScreen){
        profileScreen.hidden=!secondary;
        profileScreen.classList.toggle('hd-cab-library-only',key==='library');
        profileScreen.setAttribute('data-hd-screen',key);
    }
    if(secondary)hdCabinetShowPanel(key);
    if(typeof hdAnalyticsProfileMenuClose==='function')hdAnalyticsProfileMenuClose();
    hdCabinetSetNav(key);
    if(key==='home')hdCabinetRenderHome(Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[],{
        loading:!!__hdCabinetPatientsLoading,
        error:String(__hdCabinetPatientsError||'')
    });
    if(key==='profile')hdDoctorProfileFill();
    if(key==='library')hdCabinetLibraryOpen();
    if(key==='history'&&typeof hdHistoryOpen==='function')hdHistoryOpen();
    if(key==='settings')hdSettingsSync();
    hdCabinetApplyPageCopy(key);
    hdCabinetScrollTop();
    /* v293: адрес раздела — analytics.html#view=<key>. */
    hdCabinetUrlSync('push');
}
function hdCabinetOpenProfile(){hdCabinetGo('profile')}
/* «Найти пациента» на главной: открывает рабочую таблицу и ставит курсор в поиск. */
function hdCabinetFindPatient(){
    hdCabinetGo('patients');
    const focus=()=>{
        const input=document.getElementById('clientSearch');
        if(!input)return;
        try{input.focus({preventScroll:true})}catch(e){input.focus()}
        try{input.select()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    };
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(focus);
    else setTimeout(focus,0);
}

/* ── v293: адрес кабинета аналитика ──────────────────────────────────────
 * Один источник правды для адреса: hdCabinetUrlSync() собирает hash из
 * текущего состояния (раздел + карточка пациента + экран опроса) и пишет его
 * pushState (новый шаг истории) или replaceState (шаг внутри карточки).
 * Обратное направление — hdCabinetUrlApply(): читает адрес и приводит к нему
 * интерфейс; используется при загрузке страницы (F5) и в popstate
 * (кнопки «Назад/Вперёд» браузера).
 */
function hdCabinetUrlHash(){
    const view=HD_CABINET_PAGE_COPY[__hdCabinetView]?__hdCabinetView:'home';
    const state=__hdPatientState;
    const patientId=state&&state.patient?String(state.patient.patientId||''):'';
    const params=[];
    if(patientId){
        /* Раздел нужен в адресе, только если карточку открыли не из «Пациентов». */
        if(view!=='patients')params.push('view='+encodeURIComponent(view));
        params.push('patient='+encodeURIComponent(patientId));
        const surveyId=String(state.surveyTemplateId||'');
        if(surveyId)params.push('survey='+encodeURIComponent(surveyId));
        /* Журнал и динамика — отдельные шаги внутри опроса; после F5 врач
           возвращается именно туда, а не на экран опроса. */
        if(surveyId&&(state.view==='journal'||state.view==='dashboard'))params.push('step='+state.view);
    }else{
        params.push('view='+encodeURIComponent(view));
    }
    return params.join('&');
}
function hdCabinetUrlSync(mode){
    const hash=hdCabinetUrlHash();
    return mode==='replace'?hdViewUrlReplace(hash):hdViewUrlPush(hash);
}
function hdCabinetUrlState(){
    const params=hdViewHashRead();
    /* Раздел по умолчанию: «Пациенты», если открыт пациент, иначе «Главная» —
       так же, как кабинет открывается без адреса. */
    const view=HD_CABINET_PAGE_COPY[params.view]?params.view:(params.patient?'patients':'home');
    return {
        view,
        patient:String(params.patient||''),
        survey:String(params.survey||''),
        step:String(params.step||'')
    };
}
function hdCabinetPatientById(patientId){
    const key=String(patientId||'');
    if(!key||!Array.isArray(__hdCabinetPatients))return null;
    return __hdCabinetPatients.find(item=>String(item&&item.patientId||'')===key)||null;
}
/* Привести интерфейс к состоянию из адреса (popstate и загрузка страницы). */
function hdCabinetUrlApply(){
    if(!document.body||document.body.dataset.page!=='analytics')return false;
    const target=hdCabinetUrlState();
    const root=hdPatientRoot();
    /* Список пациентов ещё не загружен — восстановление повторится после
       ответа сервера (hdClinicianLoadPatients → hdCabinetUrlRestorePending). */
    if(target.patient&&!Array.isArray(__hdCabinetPatients))return false;
    const wasQuiet=__hdViewUrlQuiet;
    __hdViewUrlQuiet=true;
    try{
        if(target.view!==__hdCabinetView)hdCabinetGo(target.view);
        else hdCabinetUrlSync('replace');
        const openId=root&&__hdPatientState?String(__hdPatientState.patient.patientId||''):'';
        if(target.patient){
            const patient=hdCabinetPatientById(target.patient);
            if(!patient){
                if(openId)hdPatientClose({refresh:false,keepUrl:true});
                hdToast('Пациент не найден в списке — возможно, его удалили');
                return false;
            }
            if(openId!==target.patient){
                hdClinicianOpenPatient(patient,null,{
                    view:target.survey?'survey':'overview',
                    surveyTemplateId:target.survey||null,
                    step:target.step,
                    keepUrl:true
                });
            }else if(target.survey){
                if(String(__hdPatientState.surveyTemplateId||'')!==target.survey)hdPatientOpenSurvey(target.survey,'');
                const want=target.step==='journal'||target.step==='dashboard'?target.step:'survey';
                if(__hdPatientState.view!==want)hdPatientSetView(want);
            }else if(__hdPatientState.view!=='overview'){
                hdPatientSetView('overview');
            }
        }else if(root&&__hdPatientState){
            hdPatientClose({refresh:false,keepUrl:true});
        }
    }finally{
        __hdViewUrlQuiet=wasQuiet;
    }
    return true;
}
/* Восстановление после загрузки списка пациентов: адрес знал пациента, но
   списка ещё не было. Возвращает true, если карточку открыли. */
function hdCabinetUrlRestorePending(){
    if(!document.body||document.body.dataset.page!=='analytics')return false;
    const target=hdCabinetUrlState();
    if(!target.patient||!Array.isArray(__hdCabinetPatients)||__hdPatientState)return false;
    return hdCabinetUrlApply();
}

/* Библиотека переехала из главной в профиль: при открытии вкладки
   запускается прежняя инициализация (избранное + поиск) с серверной сессией.
   v208: без серверной сессии вкладки и поиск скрыты, а список показывает
   гейт с кнопкой «Войти» — мёртвые вкладки больше не выглядят рабочими. */
function hdCabinetLibraryOpen(){
    const library=document.getElementById('hdCabinetLibrary');
    if(!library)return;
    library.removeAttribute('hidden');
    if(typeof hdServerSession==='function'&&hdServerSession()){
        if(typeof hdCabinetLibraryInit==='function')hdCabinetLibraryInit();
        return;
    }
    hdCabinetLibraryShowGate();
}
function hdCabinetLibraryShowGate(){
    const tabs=document.getElementById('hdCabinetLibraryTabs');
    if(tabs)tabs.setAttribute('hidden','');
    const search=document.getElementById('hdCabinetLibrarySearch');
    if(search)search.setAttribute('hidden','');
    const hint=document.getElementById('hdCabinetLibraryHint');
    if(hint)hint.textContent=hdT('Мои опросы и поиск работают с серверной учётной записью.');
    const list=document.getElementById('hdCabinetLibraryList');
    if(list)list.innerHTML=hdCabinetLoginGate('Нужна серверная сессия','Мои опросы и поиск доступны после входа в кабинет через сервер.');
}

/* ── v187: шапка, сайдбар и профиль берут данные из creatorProfile ── */
const HD_DOCTOR_LEAF_SVG='<svg viewBox="0 0 32 32"><path d="M16 27C16 19 17 12 24 6C25 15 22 22 16 27Z"></path><path d="M16 27C16 20 12 15 7 13C7 20 10 24 16 27Z"></path><path d="M16 27V8"></path></svg>';
/* Кэш профиля (PROFILE_KEY) общий для всех ролей в браузере, поэтому
 * владельца храним отдельно: профиль одного врача не должен всплывать
 * в кабинете другого после смены логина. Пустой владелец — старый кэш
 * (v187–v193) или демо-режим: ведём себя как раньше. */
function hdDoctorProfileOwner(){
    const stored=hdDoctorStorageRead(HD_DOCTOR_PROFILE_OWNER_KEY);
    return String(stored.accountId||'');
}
function hdDoctorProfileOwnerMatches(){
    const owner=hdDoctorProfileOwner();
    const account=hdDoctorAccountId();
    if(!owner||!account)return true;
    return owner===account;
}
function hdCabinetProfileData(){
    const stored=typeof loadCreatorProfile==='function'?loadCreatorProfile():{};
    if(!hdDoctorProfileOwnerMatches())return {};
    return stored&&typeof stored==='object'?stored:{};
}
function hdCabinetIdentity(){
    const profile=hdCabinetProfileData();
    const auth=typeof getAuth==='function'?getAuth():null;
    const session=typeof hdServerSession==='function'?hdServerSession():null;
    /* v208: имя — только профиль или серверная сессия. Демо-аккаунт auth.name
       («Аналитик») больше не выдаётся за имя: роль — не человек.
       Специальность и должность показываются только в профиле. */
    const name=[String(profile.firstName||'').trim(),String(profile.lastName||'').trim()].filter(Boolean).join(' ').trim()
        ||String(session&&session.displayName||'').trim();
    const displayName=name||hdT('Профиль не заполнен');
    const initials=(name||'А').split(/\s+/).map(part=>part.charAt(0)).join('').slice(0,2).toUpperCase();
    return {name,displayName,role:'Кабинет аналитика',initials,photo:String(profile.photo||''),session,auth,profile};
}
function hdCabinetAvatarHtml(identity){
    return identity&&identity.photo
        ?'<img src="'+escapeAttr(identity.photo)+'" alt="">'
        :escapeHtml((identity&&identity.initials)||'А');
}
function hdCabinetSyncChrome(){
    const identity=hdCabinetIdentity();
    const avatar=hdCabinetAvatarHtml(identity);
    ['analyticsHeaderName','hdCabinetUserName'].forEach(id=>{
        const el=document.getElementById(id);
        if(el)el.textContent=identity.displayName;
    });
    ['analyticsHeaderRole','hdCabinetUserRole'].forEach(id=>{
        const el=document.getElementById(id);
        if(el)el.textContent=identity.role;
    });
    ['analyticsHeaderAvatar','hdCabinetUserAvatar'].forEach(id=>{
        const el=document.getElementById(id);
        if(el)el.innerHTML=avatar;
    });
    /* Приветствие: реальное имя, если оно есть; иначе — без имени, а не
       «Здравствуйте, Профиль не заполнен». */
    const hello=document.getElementById('hdHomeHello');
    if(hello){
        hello.innerHTML=identity.name
            ?hdT('Здравствуйте,')+' <b id="hdHomeName">'+escapeHtml(identity.name)+'</b>'
            :hdT('Здравствуйте!');
    }
    const email=String(identity.profile.email||'').trim()||String(identity.session&&identity.session.email||'').trim()||String(identity.auth&&identity.auth.email||'').trim();
    const emailEl=document.getElementById('hdSettingEmail');
    if(emailEl)emailEl.textContent=email||'—';
    const roleEl=document.getElementById('hdSettingRole');
    if(roleEl)roleEl.textContent=hdT('Аналитик');
}

/* ── v194: профиль аналитика — сервер и локальный кэш ───────────────
 * Сервер (GET/PUT /api/clinician/profile) — источник правды, localStorage
 * (PROFILE_KEY, тот же creatorProfile) — кэш и офлайн-очередь. Открытие:
 *   1) поля сразу заполняются из кэша — экран не пустой и без сети;
 *   2) неотправленное сохранение из очереди уходит первым;
 *   3) GET профиля: есть данные на сервере — они главнее кэша;
 *      на сервере пусто, а в кэше есть — кэш отправляется (миграция
 *      localStorage → сервер, v194); сеть недоступна — остаёмся на кэше и
 *      честно пишем это в подписи.
 * Сохранение сначала пишет кэш и только потом идёт на сервер: при офлайне
 * данные остаются на устройстве и уходят при следующем открытии профиля
 * или при появлении сети. Ничего не теряется и не «сохраняется молча»:
 * подпись у кнопки говорит, где лежит последняя версия.
 */
const HD_DOCTOR_PROFILE_QUEUE_KEY='healthdiary_doctor_profile_queue_v1';
const HD_DOCTOR_PROFILE_OWNER_KEY='healthdiary_doctor_profile_owner_v1';
const HD_DOCTOR_PROFILE_FIELDS=['firstName','lastName','profession','position','workplace','city','email','phone','bio','photo'];
let __hdDoctorProfileLoadToken=0;

function hdDoctorProfileHasData(profile){
    if(!profile||typeof profile!=='object')return false;
    return HD_DOCTOR_PROFILE_FIELDS.some(key=>String(profile[key]||'').trim());
}
/* Ответ API → объект профиля: строки без null, updatedAt числом. */
function hdDoctorProfileNormalize(payload){
    const data=payload&&typeof payload==='object'?payload:{};
    const profile={};
    HD_DOCTOR_PROFILE_FIELDS.forEach(key=>{
        profile[key]=String(data[key]==null?'':data[key]);
    });
    profile.updatedAt=Number(data.updatedAt)||0;
    return profile;
}
/* Поля формы: единственное место, где id поля связан с ключом профиля. */
function hdDoctorProfileApply(profile){
    const map={
        hdDoctorFirstName:'firstName',hdDoctorLastName:'lastName',hdDoctorSpeciality:'profession',
        hdDoctorPosition:'position',hdDoctorClinic:'workplace',hdDoctorCity:'city',
        hdDoctorEmail:'email',hdDoctorPhone:'phone',hdDoctorBio:'bio'
    };
    Object.keys(map).forEach(id=>{
        const el=document.getElementById(id);
        if(el)el.value=String(profile&&profile[map[id]]||'');
    });
    if(typeof creatorProfile==='object'&&creatorProfile&&profile)Object.assign(creatorProfile,profile);
    hdDoctorProfilePreview();
}
function hdDoctorProfileWriteLocal(profile){
    try{
        localStorage.setItem(PROFILE_KEY,JSON.stringify(profile));
        /* Проставляем владельца кэша: PROFILE_KEY общий для всех ролей. */
        hdDoctorStorageWrite(HD_DOCTOR_PROFILE_OWNER_KEY,{accountId:hdDoctorAccountId()});
        return true;
    }catch(e){
        return false;
    }
}
/* Подпись у кнопки: где лежит последняя версия — на сервере или локально. */
function hdDoctorProfileSetStatus(kind,message){
    const el=document.getElementById('hdDoctorSaveNote');
    if(!el)return;
    const labels={
        checking:'Проверяем сохранение на сервере…',
        server:'Сохранено на сервере',
        local:'Сохранено локально, ждёт синхронизации',
        offline:'Сервер недоступен — профиль сохранится на устройстве',
        empty:'Профиль ещё не сохранён на сервере'
    };
    el.textContent=message||labels[kind]||'';
    el.setAttribute('data-hd-profile-sync',kind||'');
    const titles={
        server:'Профиль сохранён в базе HealthDiary — виден с любого устройства',
        local:'Последняя версия на этом устройстве: отправим на сервер, когда появится связь',
        offline:'Сервер недоступен. Заполните профиль — он сохранится на устройстве и уйдёт позже',
        empty:'Заполните профиль и нажмите «Сохранить профиль»'
    };
    if(titles[kind])el.setAttribute('title',titles[kind]);
    else el.removeAttribute('title');
}
function hdDoctorProfileQueueWrite(profile){
    try{localStorage.setItem(HD_DOCTOR_PROFILE_QUEUE_KEY,JSON.stringify({profile,accountId:hdDoctorAccountId()}))}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
/* Очередь принадлежит аккаунту: профиль одного врача не уйдёт в аккаунт
   другого, если в этом браузере вошли под другим логином. */
function hdDoctorProfileQueueRead(){
    const stored=hdDoctorStorageRead(HD_DOCTOR_PROFILE_QUEUE_KEY);
    if(!stored||!stored.profile||typeof stored.profile!=='object')return null;
    const account=hdDoctorAccountId();
    if(stored.accountId&&account&&String(stored.accountId)!==account)return null;
    return stored.profile;
}
function hdDoctorProfileQueueClear(){
    try{localStorage.removeItem(HD_DOCTOR_PROFILE_QUEUE_KEY)}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
/* PUT всего профиля: частичный PUT на сервере не нужен — кэш уже содержит
   все поля, а пустая строка на сервере означает явную очистку. */
async function hdDoctorProfilePush(profile){
    const payload={};
    HD_DOCTOR_PROFILE_FIELDS.forEach(key=>{
        payload[key]=String(profile&&profile[key]!=null?profile[key]:'');
    });
    return hdApiRequest('PUT','/api/clinician/profile',payload);
}
/* Повторная отправка того, что не ушло в прошлый раз. */
async function hdDoctorProfileFlush(){
    const queued=hdDoctorProfileQueueRead();
    if(!queued)return {ok:true,skipped:true};
    const result=await hdDoctorProfilePush(queued);
    if(result.ok)hdDoctorProfileQueueClear();
    return result;
}
/* Загрузка: кэш → очередь → сервер. Ошибки не стирают локальные данные. */
async function hdDoctorProfileLoad(){
    const token=++__hdDoctorProfileLoadToken;
    const cached=hdCabinetProfileData();
    const session=typeof hdServerSession==='function'?hdServerSession():null;
    if(!session){
        hdDoctorProfileSetStatus(hdDoctorProfileHasData(cached)?'local':'empty',
            hdDoctorProfileHasData(cached)
                ?'Сохранено локально — войдите, чтобы отправить на сервер'
                :'Войдите, чтобы сохранить профиль на сервере');
        return;
    }
    hdDoctorProfileSetStatus('checking');

    const flushed=await hdDoctorProfileFlush();
    if(token!==__hdDoctorProfileLoadToken)return;
    if(!flushed.ok&&(flushed.offline||flushed.status===401)){
        hdDoctorProfileSetStatus(hdDoctorProfileHasData(cached)?'local':'offline');
        return;
    }

    const result=await hdApiRequest('GET','/api/clinician/profile');
    if(token!==__hdDoctorProfileLoadToken)return;
    if(!result.ok){
        if(result.status===401)return;
        hdDoctorProfileSetStatus(hdDoctorProfileHasData(cached)?'local':'offline',
            hdDoctorProfileHasData(cached)?undefined:hdClinicianErrorText(result));
        return;
    }

    const server=hdDoctorProfileNormalize(result.payload);
    if(hdDoctorProfileHasData(server)){
        hdDoctorProfileWriteLocal(server);
        hdDoctorProfileApply(server);
        if(typeof hdCabinetSyncChrome==='function')hdCabinetSyncChrome();
        hdDoctorProfileSetStatus('server');
        return;
    }

    /* Строка на сервере есть, но все поля пусты — профиль осознанно очистили
       и сохранили. Это не «ещё не сохранён»: версия updatedAt > 0. */
    if(server.updatedAt>0){
        hdDoctorProfileWriteLocal(server);
        hdDoctorProfileApply(server);
        hdDoctorProfileSetStatus('server');
        return;
    }

    /* Профиля на сервере нет, а в браузере данные есть — это старая
       версия (v187–v193). Отправляем один раз: миграция localStorage → БД. */
    if(hdDoctorProfileHasData(cached)){
        const put=await hdDoctorProfilePush(cached);
        if(token!==__hdDoctorProfileLoadToken)return;
        if(put.ok){
            const saved=hdDoctorProfileNormalize(put.payload);
            hdDoctorProfileWriteLocal(saved);
            hdDoctorProfileApply(saved);
            if(typeof hdCabinetSyncChrome==='function')hdCabinetSyncChrome();
            hdDoctorProfileSetStatus('server');
        }else{
            hdDoctorProfileQueueWrite(cached);
            hdDoctorProfileSetStatus('local');
            hdToast('Профиль сохранён локально — отправим на сервер позже');
        }
        return;
    }

    hdDoctorProfileSetStatus('empty');
}
function hdDoctorProfileFill(){
    hdDoctorProfileApply(hdCabinetProfileData());
    hdDoctorProfileSetStatus('checking');
    hdDoctorProfileLoad();
}
function hdDoctorProfilePreview(){
    const value=id=>{
        const el=document.getElementById(id);
        return el?String(el.value||'').trim():'';
    };
    const name=[value('hdDoctorFirstName'),value('hdDoctorLastName')].filter(Boolean).join(' ');
    const role=[value('hdDoctorSpeciality'),value('hdDoctorPosition')].filter(Boolean).join(' · ');
    const nameEl=document.getElementById('hdDoctorNamePreview');
    if(nameEl){
        nameEl.textContent=name||'Имя не указано';
        /* v208: не переводим настоящее имя, но переводим плейсхолдер. */
        if(name)nameEl.setAttribute('data-hd-i18n-skip','');
        else nameEl.removeAttribute('data-hd-i18n-skip');
    }
    const roleEl=document.getElementById('hdDoctorRolePreview');
    if(roleEl)roleEl.textContent=role||'Добавьте специализацию и должность';
    const photoEl=document.getElementById('hdDoctorPhoto');
    const photo=String(hdCabinetProfileData().photo||'');
    if(photoEl)photoEl.innerHTML=photo?'<img src="'+escapeAttr(photo)+'" alt="Фото врача">':HD_DOCTOR_LEAF_SVG;
}
function hdDoctorPhotoChanged(event){
    const input=event&&event.target;
    const file=input&&input.files&&input.files[0];
    if(!file)return;
    if(!String(file.type||'').startsWith('image/')){hdToast('Выберите изображение');input.value='';return}
    const reader=new FileReader();
    reader.onload=async()=>{
        const profile=hdCabinetProfileData();
        profile.photo=String(reader.result||'');
        if(!hdDoctorProfileWriteLocal(profile)){
            hdToast('Не удалось сохранить фото');
            return;
        }
        hdCabinetSyncChrome();
        hdDoctorProfilePreview();
        /* v208: без серверной сессии фото остаётся локальным — иначе PUT
           получал 401 и выбрасывал из демо-кабинета на login.html. */
        if(typeof hdServerSession!=='function'||!hdServerSession()){
            hdDoctorProfileSetStatus('local');
            hdToast('Фото сохранено локально — войдите, чтобы отправить на сервер');
            return;
        }
        /* Фото — часть профиля: сразу отправляем, чтобы оно не осталось
           только в этом браузере. Офлайн — в очередь. */
        const result=await hdDoctorProfilePush(profile);
        if(result.ok){
            hdDoctorProfileWriteLocal(hdDoctorProfileNormalize(result.payload));
            hdDoctorProfileSetStatus('server');
            hdToast('Фото профиля сохранено на сервере');
        }else if(result.status===401){
            hdDoctorProfileSetStatus('local');
            hdToast('Фото сохранено локально — войдите заново');
        }else if(result.offline||result.status>=500){
            hdDoctorProfileQueueWrite(profile);
            hdDoctorProfileSetStatus('local');
            hdToast('Фото сохранено локально — отправим позже');
        }else{
            hdDoctorProfileSetStatus('local','Фото на устройстве, сервер отклонил сохранение');
            hdToast('Фото сохранено локально: '+hdClinicianErrorText(result));
        }
    };
    reader.readAsDataURL(file);
    input.value='';
}
async function hdDoctorProfileSave(){
    const value=id=>{
        const el=document.getElementById(id);
        return el?String(el.value||'').trim():'';
    };
    const email=value('hdDoctorEmail');
    if(email&&!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)){
        hdToast('Проверьте рабочую почту');
        const el=document.getElementById('hdDoctorEmail');
        if(el)el.focus();
        return;
    }
    const stored=hdCabinetProfileData();
    const next={
        ...stored,
        firstName:value('hdDoctorFirstName'),lastName:value('hdDoctorLastName'),
        profession:value('hdDoctorSpeciality'),position:value('hdDoctorPosition'),
        workplace:value('hdDoctorClinic'),city:value('hdDoctorCity'),
        email,phone:value('hdDoctorPhone'),bio:value('hdDoctorBio'),
        photo:String(stored.photo||'')
    };
    /* Сначала локально: даже если сервер недоступен, введённое не теряется. */
    if(!hdDoctorProfileWriteLocal(next)){
        hdToast('Не удалось сохранить профиль в браузере');
        return;
    }
    if(typeof creatorProfile==='object'&&creatorProfile)Object.assign(creatorProfile,next);
    if(typeof updateAdminProfileUI==='function')updateAdminProfileUI();
    if(typeof renderProfileIdentity==='function')renderProfileIdentity();
    hdDoctorProfilePreview();
    hdCabinetSyncChrome();
    /* v208: в демо-режиме (без серверной сессии) профиль сохраняется только
       локально. PUT без токена получал 401 и уводил на login.html — теперь
       запроса нет и пользователь остаётся в кабинете. */
    if(typeof hdServerSession!=='function'||!hdServerSession()){
        hdDoctorProfileSetStatus('local','Сохранено локально — войдите, чтобы отправить на сервер');
        hdToast('Сохранено локально — войдите, чтобы отправить на сервер');
        return;
    }
    hdDoctorProfileSetStatus('checking');

    const result=await hdDoctorProfilePush(next);
    if(result.ok){
        const saved=hdDoctorProfileNormalize(result.payload);
        hdDoctorProfileWriteLocal(saved);
        hdDoctorProfileApply(saved);
        hdCabinetSyncChrome();
        hdDoctorProfileQueueClear();
        hdDoctorProfileSetStatus('server');
        hdToast('Профиль сохранён на сервере');
        return;
    }
    if(result.status===401){
        hdDoctorProfileSetStatus('local');
        hdToast('Сессия истекла — профиль сохранён локально');
        return;
    }
    if(result.offline||result.status>=500){
        hdDoctorProfileQueueWrite(next);
        hdDoctorProfileSetStatus('local');
        hdToast('Сохранено локально, отправим позже');
        return;
    }
    /* 400/403: повтор не поможет — данные остаются на устройстве, причина
       показывается честно. */
    hdDoctorProfileSetStatus('local','Профиль на устройстве: '+hdClinicianErrorText(result));
    hdToast('Сервер не принял профиль: '+hdClinicianErrorText(result));
}

/* Настройки: только локальные переключатели без серверных выдумок. */
const HD_DOCTOR_SETTINGS_KEY='healthdiary_doctor_settings_v1';
function hdDoctorSettings(){
    try{return JSON.parse(localStorage.getItem(HD_DOCTOR_SETTINGS_KEY)||'{}')||{}}catch(e){return{}}
}
function hdDoctorSettingsSave(patch){
    try{localStorage.setItem(HD_DOCTOR_SETTINGS_KEY,JSON.stringify({...hdDoctorSettings(),...patch}))}catch (e) { console.warn('[hd] подавленное исключение', e); }
}
function hdSettingsToggle(key,enabled){
    hdDoctorSettingsSave({[key]:!!enabled});
    hdToast(enabled?'Настройка включена':'Настройка выключена');
}
function hdSettingsSync(){
    const settings=hdDoctorSettings();
    [['hdSettingNotifyPassages','notifyPassages'],['hdSettingNotifyIncomplete','notifyIncomplete'],['hdSettingNotifyWeekly','notifyWeekly']].forEach(([id,key])=>{
        const el=document.getElementById(id);
        if(el)el.checked=!!settings[key];
    });
    const language=document.getElementById('hdSettingLanguage');
    if(language)language.value=String(settings.language||'ru');
    /* v195: переключатель темы — тот же экран и то же хранилище. */
    if(typeof hdThemeSyncChips==='function')hdThemeSyncChips();
    if(typeof hdThemeApply==='function')hdThemeApply(settings.theme==='dark'?'dark':'light');
    /* v196: размер текста — третья ступень того же блока «Оформление». */
    if(typeof hdFontSyncChips==='function')hdFontSyncChips();
    if(typeof hdFontApply==='function')hdFontApply(settings.fontSize);
    hdCabinetSyncChrome();
}
function hdAnalyticsProfileMenu(){return document.getElementById('analyticsProfileMenu')}
function hdAnalyticsProfileMenuToggle(force){
    const menu=hdAnalyticsProfileMenu();
    const button=document.getElementById('analyticsProfileButton');
    if(!menu)return;
    const show=typeof force==='boolean'?force:menu.hasAttribute('hidden');
    if(show){
        menu.removeAttribute('hidden');
        if(button)button.setAttribute('aria-expanded','true');
        /* Фокус сразу попадает в меню: клавиатура и скринридер не «теряют» его,
           а с мыши кольцо фокуса не показывается (:focus-visible). */
        const first=menu.querySelector('button');
        const inside=!!(document.activeElement&&menu.contains(document.activeElement));
        if(first&&!inside){try{first.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
    }else{
        const inside=!!(document.activeElement&&menu.contains(document.activeElement));
        menu.setAttribute('hidden','');
        if(button){
            button.setAttribute('aria-expanded','false');
            /* Фокус не теряется: из меню он возвращается на кнопку профиля. */
            if(inside){try{button.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
        }
    }
}
function hdAnalyticsProfileMenuClose(){hdAnalyticsProfileMenuToggle(false)}
function hdAnalyticsProfileAction(action){
    hdAnalyticsProfileMenuClose();
    if(action==='profile'){
        /* v190: «Мой профиль» — отдельный экран кабинета, а не старая модалка. */
        if(document.getElementById('hdProfilePanelProfile')){hdCabinetGo('profile');return}
        if(typeof openCreatorProfile==='function')openCreatorProfile();
        return;
    }
    if(action==='role'){
        if(typeof window.openRoleSelection==='function')window.openRoleSelection();
        return;
    }
    if(action==='logout'&&typeof window.logoutUser==='function')window.logoutUser();
}
document.addEventListener('click',event=>{
    const menu=hdAnalyticsProfileMenu();
    if(!menu||menu.hasAttribute('hidden'))return;
    if(event.target&&event.target.closest&&event.target.closest('.analytics-v25-profile-wrap,.hd-cab-menu-wrap'))return;
    hdAnalyticsProfileMenuClose();
});
document.addEventListener('keydown',event=>{
    if(event.key!=='Escape')return;
    const menu=hdAnalyticsProfileMenu();
    if(!menu||menu.hasAttribute('hidden'))return;
    hdAnalyticsProfileMenuClose();
    const button=document.getElementById('analyticsProfileButton');
    if(button)button.focus();
});

// Gate direct navigation to the appropriate role.
const _selectRoleV12 = selectRole;
selectRole = function(role){
    const auth=getAuth();
    if(!auth || auth.role!==role){beginLogin(role);return;}
    sessionStorage.setItem('healthdiary_role',role);
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    if(role==='analytics'){document.getElementById('analyticsScreen')?.classList.add('active');renderAnalyticsClients();return;}
    document.getElementById('dashboardScreen')?.classList.add('active');renderDashboard();
};
openRoleSelection = function(){
    closePreview();
    sessionStorage.removeItem(AUTH_KEY);sessionStorage.removeItem('healthdiary_role');
    /* v293: «Сменить роль» — это выход: «запомненный» вход тоже гасится. */
    if(typeof hdRememberClear==='function')hdRememberClear();
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    document.getElementById('roleScreen')?.classList.add('active');
};
openDashboard = function(){selectRole('creator')};
openAnalytics = function(){selectRole('analytics')};

document.addEventListener('keydown',e=>{if(e.ctrlKey&&e.key.toLowerCase()==='k'&&document.getElementById('analyticsScreen')?.classList.contains('active')){e.preventDefault();document.getElementById('clientSearch')?.focus()}});

/* ================= v14 registration + simplified auth ================= */
const AUTH_STORE_KEY = 'healthdiary_registered_users_v1';
function getRegisteredUsers(){
    try{return JSON.parse(localStorage.getItem(AUTH_STORE_KEY)||'{}')}catch(e){return {}}
}
function saveRegisteredUsers(users){localStorage.setItem(AUTH_STORE_KEY,JSON.stringify(users))}
function getAccountsForRole(role){
    const users=getRegisteredUsers();
    return Array.isArray(users[role]) ? users[role] : [];
}
function getAccount(role,email){
    const normalized=(email||'').trim().toLowerCase();
    const custom=getAccountsForRole(role).find(u=>u.email===normalized);
    return custom || null;
}
/* Локальные учётные записи (регистрация в этом браузере) хранят пароль только
   как sha256:<hex>; старые записи с полем password продолжают работать и
   пере-хешируются при первом успешном входе. */
async function hdSha256Hex(text){
    try{
        if(!(window.crypto&&window.crypto.subtle&&window.crypto.subtle.digest))return null;
        const data=new TextEncoder().encode(String(text));
        const digest=await window.crypto.subtle.digest('SHA-256',data);
        return Array.from(new Uint8Array(digest)).map(b=>b.toString(16).padStart(2,'0')).join('');
    }catch(_e){return null}
}
async function hdUpgradeDemoPasswordHash(role,email,password){
    try{
        const users=getRegisteredUsers();
        const list=Array.isArray(users[role])?users[role]:[];
        const target=list.find(user=>user.email===email);
        if(!target||typeof target.password!=='string')return;
        const hex=await hdSha256Hex(password);
        if(!hex)return;
        target.passwordHash='sha256:'+hex;
        delete target.password;
        saveRegisteredUsers(users);
    }catch (_e) { console.warn('[hd] подавленное исключение', _e); }
}
async function hdDemoPasswordMatches(role,account,password){
    if(!account)return false;
    if(typeof account.passwordHash==='string'&&account.passwordHash.indexOf('sha256:')===0){
        const hex=await hdSha256Hex(password);
        return hex!==null&&account.passwordHash==='sha256:'+hex;
    }
    if(typeof account.password==='string'&&password===account.password){
        await hdUpgradeDemoPasswordHash(role,account.email,password);
        return true;
    }
    return false;
}
async function hdRegisterDemoAccount(role,email,password,displayName,first,last){
    if(!email)return {ok:false,message:'Укажите рабочую почту.'};
    if(!password)return {ok:false,message:'Введите пароль.'};
    const hex=await hdSha256Hex(password);
    if(!hex)return {ok:false,message:'Браузер не поддерживает безопасное сохранение локальной учётной записи.'};
    const users=getRegisteredUsers();
    const list=Array.isArray(users[role])?users[role]:[];
    if(list.some(user=>user.email===email)){
        return {ok:false,message:'Учётная запись с такой почтой уже существует.'};
    }
    const account={
        email,
        passwordHash:'sha256:'+hex,
        name:displayName||(role==='analytics'?'Аналитик':'Архитектор опросов'),
        firstName:first||'',
        lastName:last||'',
        createdAt:new Date().toISOString()
    };
    list.push(account);
    users[role]=list;
    try{saveRegisteredUsers(users)}catch(_e){return {ok:false,message:'Не удалось сохранить учётную запись в браузере.'};}
    return {ok:true,account};
}
function switchAuthMode(mode){
    const login=document.getElementById('loginForm'), reg=document.getElementById('registerForm');
    const loginTab=document.getElementById('authLoginTab'), regTab=document.getElementById('authRegisterTab');
    const title=document.getElementById('loginHeadingTitle'), eyebrow=document.getElementById('loginEyebrow'), desc=document.getElementById('loginDescription');
    const switchText=document.getElementById('authSwitchText'), switchBtn=document.getElementById('authSwitchButton');
    const isRegister=mode==='register';
    const card=document.querySelector('.login-card');
    card?.classList.toggle('register-mode',isRegister);
    login?.classList.toggle('hidden-auth-form',isRegister);
    reg?.classList.toggle('hidden-auth-form',!isRegister);
    loginTab?.classList.toggle('active',!isRegister);
    regTab?.classList.toggle('active',isRegister);
    if(title)title.textContent=isRegister?'Создайте аккаунт':'Войдите в рабочее пространство';
    if(eyebrow)eyebrow.textContent=isRegister?'Регистрация':'Вход';
    if(desc)desc.textContent=isRegister?'Укажите данные, с которыми будете входить в выбранную рабочую область.':'Введите данные своей учётной записи.';
    if(switchText)switchText.textContent=isRegister?'Уже есть аккаунт?':'Нет аккаунта?';
    if(switchBtn){switchBtn.textContent=isRegister?'Войти':'Зарегистрироваться';switchBtn.onclick=()=>switchAuthMode(isRegister?'login':'register')}
    document.getElementById('loginError')?.replaceChildren();
    document.getElementById('registerError')?.replaceChildren();
    /* v240: при переключении вкладок и повторном открытии формы пароль снова
       скрыт — «показать» не должно переживать смену режима. */
    if(typeof hdResetPasswordVisibility==='function')hdResetPasswordVisibility();
    requestAnimationFrame(()=>document.getElementById(isRegister?'registerFirstName':'loginEmail')?.focus());
}
beginLogin = function(role){
    loginRole=role;
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    document.getElementById('loginScreen')?.classList.add('active');
    const label=document.getElementById('loginRoleLabel'), icon=document.getElementById('loginRoleIcon');
    if(label)label.textContent=role==='analytics'?'Аналитик':'Архитектор опросов';
    if(icon)icon.innerHTML=role==='analytics'?'<svg viewBox="0 0 32 32"><path d="M6 25V15M13 25V9M20 25V12M27 25V5"></path><path d="M4 25h25"></path></svg>':'✦';
    document.getElementById('loginEmail').value='';
    document.getElementById('loginPassword').value='';
    document.getElementById('registerFirstName').value='';
    document.getElementById('registerLastName').value='';
    document.getElementById('registerEmail').value='';
    document.getElementById('registerPassword').value='';
    document.getElementById('registerPasswordRepeat').value='';
    document.getElementById('loginError').textContent='';
    document.getElementById('registerError').textContent='';
    switchAuthMode('login');
};
handleLogin = function(e){
    e.preventDefault();
    const email=document.getElementById('loginEmail')?.value.trim().toLowerCase();
    const password=document.getElementById('loginPassword')?.value||'';
    const err=document.getElementById('loginError');
    const account=getAccount(loginRole,email);
    if(!account || password!==account.password){
        if(err)err.textContent='Не удалось войти. Проверьте почту и пароль.';
        document.getElementById('loginPassword')?.focus();
        return;
    }
    setAuth(loginRole,account);
    if(loginRole==='analytics')selectRole('analytics');else selectRole('creator');
    showToast('Вход выполнен');
};
handleRegister = function(e){
    e.preventDefault();
    const first=document.getElementById('registerFirstName').value.trim();
    const last=document.getElementById('registerLastName').value.trim();
    const email=document.getElementById('registerEmail').value.trim().toLowerCase();
    const password=document.getElementById('registerPassword').value;
    const repeat=document.getElementById('registerPasswordRepeat').value;
    const err=document.getElementById('registerError');
    if(password.length<6){err.textContent='Пароль должен содержать минимум 6 символов.';return}
    if(password!==repeat){err.textContent='Пароли не совпадают.';return}
    if(getAccount(loginRole,email)){err.textContent='Аккаунт с этой почтой уже зарегистрирован для выбранной роли.';return}
    const users=getRegisteredUsers();
    users[loginRole]=Array.isArray(users[loginRole])?users[loginRole]:[];
    const account={email,password,name:[first,last].filter(Boolean).join(' '),firstName:first,lastName:last,createdAt:new Date().toISOString()};
    users[loginRole].push(account);saveRegisteredUsers(users);
    setAuth(loginRole,account);
    if(loginRole==='creator'){
        try{
            /* v209: профиль живёт в каноническом ключе healthdiary_creator_profile_v1;
               старый ключ без _v1 читается и переносится в loadCreatorProfile(). */
            const key=(typeof PROFILE_KEY==='string')?PROFILE_KEY:'healthdiary_creator_profile_v1';
            const profile=JSON.parse(localStorage.getItem(key)||'{}');
            profile.firstName=first;profile.lastName=last;profile.email=email;
            localStorage.setItem(key,JSON.stringify(profile));
        }catch (_e) { console.warn('[hd] подавленное исключение', _e); }
    }
    if(err)err.textContent='';
    showToast('Аккаунт создан');
    if(loginRole==='analytics')selectRole('analytics');else selectRole('creator');
};

/* ================= v15 auth prototype: validation temporarily disabled ================= */
/* v146: сначала сервер, локальная регистрация остаётся запасным путём.
   v150: аналитик (кабинет аналитика) тоже входит через сервер — раньше серверный
   вход для этой роли пропускался, и кабинет всегда показывал демо-данные.
   v171: 401 — ошибка входа, 5xx — ошибка сервера, офлайн (сеть/таймаут) —
   вход только по локально зарегистрированной учётке. */
handleLogin = async function(e){
    e.preventDefault();
    const email=(document.getElementById('loginEmail')?.value||'').trim().toLowerCase() || 'user@healthdiary.local';
    const password=document.getElementById('loginPassword')?.value||'';
    const err=document.getElementById('loginError');
    if(err)err.textContent='';
    /* v293: «Запомнить меня» — выбор читается до входа: от него зависит, где
       останется сессия (30 дней в localStorage или только эта вкладка). */
    const remember=typeof hdRememberChoice==='function'?hdRememberChoice():false;
    const isAnalytics=loginRole==='analytics';
    const server=await hdServerLogin(email,password,remember);
    if(server.ok){
        const name=server.session.displayName||(isAnalytics?'Аналитик':'Архитектор опросов');
        setAuth(isAnalytics?'analytics':'creator',{email:server.session.email||email,name},remember);
        selectRole(isAnalytics?'analytics':'creator');
        hdToast('Вход выполнен: '+(server.session.displayName||server.session.email||email)
            +(remember?' · вход сохранён на 30 дней':''));
        return;
    }
    if(server.reason==='denied'){
        if(err)err.textContent=server.message||'Не удалось войти. Проверьте почту и пароль.';
        document.getElementById('loginPassword')?.focus();
        return;
    }
    /* v171 (WEB-01): 5xx — это ошибка сервера, а не офлайн. Без сервера вход
       разрешён только по локально зарегистрированной в этом браузере учётке с
       верным паролем (встроенных демо-учёток больше нет). */
    if(server.reason==='server-error'){
        if(err)err.textContent=server.message||'Сервер временно недоступен (5xx). Попробуйте позже.';
        return;
    }
    const account=getAccount(loginRole,email);
    if(!account || !(await hdDemoPasswordMatches(loginRole,account,password))){
        if(err)err.textContent='Сервер недоступен — войдите под локально зарегистрированной учётной записью или поднимите сервер.';
        document.getElementById('loginPassword')?.focus();
        return;
    }
    hdClearServerSession();
    setAuth(loginRole,account,remember);
    selectRole(isAnalytics?'analytics':'creator');
    hdToast(remember
        ?'Сервер недоступен — вход по локальной учётной записи, сохранён на 30 дней'
        :'Сервер недоступен — вход по локальной учётной записи');
};
/* v146: регистрация тоже сначала на сервере — иначе созданный в интерфейсе
   аккаунт не смог бы войти, пока сервер доступен. Без сервера регистрация
   автора (creator) сохраняет локальную учётную запись с sha256-хешем пароля;
   кабинет аналитика регистрируется только сервером. */
handleRegister = async function(e){
    e.preventDefault();
    const first=(document.getElementById('registerFirstName')?.value||'').trim();
    const last=(document.getElementById('registerLastName')?.value||'').trim();
    const email=(document.getElementById('registerEmail')?.value||'').trim().toLowerCase() || 'user@healthdiary.local';
    const password=document.getElementById('registerPassword')?.value||'';
    const err=document.getElementById('registerError');
    if(err)err.textContent='';
    /* Встроенных демо-учёток больше нет. Офлайн-вход разрешён только по
       локально зарегистрированной учётке с верным паролем. Кабинет аналитика
       регистрируется только сервером. */
    if(loginRole==='analytics'){
        if(err)err.textContent='Регистрация кабинета аналитика недоступна — вход только по серверной учётной записи.';
        return;
    }
    const displayName=[first,last].filter(Boolean).join(' ').trim();
    /* v211: роль уходит в теле только если селектор показан (флаг стенда включён).
       Пустая роль — прежний путь: сервер создаёт пациента. */
    const role=hdSelectedRegistrationRole();
    const server=await hdServerRegister(email,password,displayName,role);
    if(server.ok){
        try{
            const key=(typeof PROFILE_KEY==='string')?PROFILE_KEY:'healthdiary_creator_profile_v1';
            const profile=JSON.parse(localStorage.getItem(key)||'{}');
            profile.firstName=first;profile.lastName=last;profile.email=email;
            localStorage.setItem(key,JSON.stringify(profile));
        }catch (_e) { console.warn('[hd] подавленное исключение', _e); }
        /* Без авто-входа: регистрация больше не выдаёт токен. Показываем
           нейтральное сообщение сервера и отправляем на экран входа —
           роль (creator) сохранена в loginRole. */
        hdToast(server.message||'Готово. Войдите под созданной учётной записью.');
        switchAuthMode('login');
        return;
    }
    /* Без сервера регистрация автора сохраняет локальную учётную запись:
       пароль не хранится открытым текстом — только sha256-хеш. Кабинет
       аналитика регистрируется исключительно сервером.
       v211: роль специалиста тоже только серверная — локальная запись не даёт
       ни роли, ни доступа в кабинет, поэтому офлайн-регистрацию с ролью не
       подменяем локальной учёткой молча. */
    if(server.reason==='offline'&&role){
        if(err)err.textContent='Сервер недоступен — регистрация специалиста возможна только на сервере.';
        return;
    }
    if(server.reason==='offline'){
        const stored=await hdRegisterDemoAccount(loginRole,email,password,displayName,first,last);
        if(!stored.ok){
            if(err)err.textContent=stored.message||'Не удалось создать локальную учётную запись.';
            return;
        }
        setAuth('creator',stored.account);
        try{
            const key=(typeof PROFILE_KEY==='string')?PROFILE_KEY:'healthdiary_creator_profile_v1';
            const profile=JSON.parse(localStorage.getItem(key)||'{}');
            profile.firstName=first;profile.lastName=last;profile.email=email;
            localStorage.setItem(key,JSON.stringify(profile));
        }catch (_e) { console.warn('[hd] подавленное исключение', _e); }
        selectRole('creator');
        hdToast('Сервер недоступен — аккаунт создан локально');
        return;
    }
    if(err)err.textContent=server.message||'Не удалось создать аккаунт';
};

/* ================= v17 About page ================= */
function openAbout(){
    closePreview();
    document.querySelectorAll('.screen').forEach(s=>s.classList.remove('active'));
    document.getElementById('aboutScreen')?.classList.add('active');
}

/* ================= v146 — серверная сессия конструктора ================= */
/*
 * Один небольшой клиент к backend-platform: вход, список опросов,
 * открытие, сохранение и публикация. Токен и accountId лежат только
 * в sessionStorage — серверная сессия не переживает закрытие вкладки.
 * Без серверной сессии приложение работает как раньше: localStorage
 * и демонстрационные аккаунты остаются запасным путём.
 */
/* Адрес API: в проде конструктор и API живут на одном адресе (nginx:
   статика на «/», API на «/api/»), поэтому обращаемся относительно своего
   origin (''). На локальной статиике (localhost/127.0.0.1:8765) API отдельно
   на 8080 — этот дефолт и остаётся для разработки.
   Переопределение без сборщика: window.HD_API_BASE = 'https://api.example'
   до этого файла или localStorage.setItem('hd_api_base','...'), затем
   перезагрузить страницу. Завершающие «/» отбрасываются. */
const HD_API_IS_LOCAL = /^(localhost|127\.0\.0\.1|\[::1\])$/i.test(location.hostname);
const HD_API_BASE = (window.HD_API_BASE || localStorage.getItem('hd_api_base')
    || (HD_API_IS_LOCAL ? 'http://127.0.0.1:8080' : '')).replace(/\/+$/,'');
const HD_SERVER_SESSION_KEY = 'healthdiary_server_session_v1';
const HD_SERVER_IDS_KEY = 'healthdiary_server_survey_ids_v1';
const HD_SERVER_UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function hdToast(message){
    if(typeof showToast!=='function')return;
    if(!document.getElementById('toast'))return;
    showToast(message);
}
/* Текущая серверная сессия: сначала текущая вкладка, затем «запомненный»
   вход (v293). Запомненная сессия поднимается в sessionStorage вкладки, чтобы
   остальной код продолжал работать с ней как обычно. */
function hdServerSession(){
    try{
        const raw=sessionStorage.getItem(HD_SERVER_SESSION_KEY);
        if(raw){
            const session=JSON.parse(raw);
            if(session&&session.token)return session;
        }
        const record=hdRememberRead();
        if(record&&record.session&&record.session.token){
            try{sessionStorage.setItem(HD_SERVER_SESSION_KEY,JSON.stringify(record.session))}catch (e) { console.warn('[hd] подавленное исключение', e); }
            return record.session;
        }
        return null;
    }catch(e){return null}
}
/* remember === true — сессия дублируется в localStorage с TTL 30 дней, иначе
   живёт только до закрытия вкладки (прежнее поведение). */
function hdStoreServerSession(session,remember){
    try{sessionStorage.setItem(HD_SERVER_SESSION_KEY,JSON.stringify(session))}catch (e) { console.warn('[hd] подавленное исключение', e); }
    if(remember===true)hdRememberPatch({session});
    else if(hdRememberRead())hdRememberPatch({session:null});
}
/* v171: карта «локальный id ↔ UUID» переехала в localStorage (WEB-06), поэтому
   очистка сессии её не стирает — после повторного входа сохранение не создаёт
   дубль шаблона. Строка для sessionStorage оставлена для старых данных.
   v293: вместе с сессией вкладки гасится и «запомненный» вход: выход из
   аккаунта не должен возвращать человека в кабинет после перезапуска. */
function hdClearServerSession(){
    try{sessionStorage.removeItem(HD_SERVER_SESSION_KEY);sessionStorage.removeItem(HD_SERVER_IDS_KEY)}catch (e) { console.warn('[hd] подавленное исключение', e); }
    if(typeof hdRememberClear==='function')hdRememberClear();
}
let __hdServerRedirecting=false;
function hdServerExpired(message){
    hdClearServerSession();
    hdToast(message||'Сессия истекла, войдите заново');
    if(__hdServerRedirecting)return;
    __hdServerRedirecting=true;
    setTimeout(()=>{window.location.href='login.html'},700);
}
function hdServerErrorMessage(payload,fallback){
    if(payload&&typeof payload==='object'){
        const text=typeof payload.error==='string'?payload.error.trim():'';
        if(text)return text;
    }
    return fallback||'Сервер вернул ошибку';
}
async function hdApiRequest(method,path,body,options){
    const controller=typeof AbortController==='function'?new AbortController():null;
    /* v288: таймаут можно увеличить для долгих запросов (анализ от ИИ). */
    const timeoutMs=Number(options&&options.timeoutMs)>0?Number(options.timeoutMs):8000;
    const timer=controller?setTimeout(()=>controller.abort(),timeoutMs):null;
    const headers={};
    const session=hdServerSession();
    if(session&&session.token)headers['Authorization']='Bearer '+session.token;
    if(body!==undefined)headers['Content-Type']='application/json;charset=UTF-8';
    try{
        const response=await fetch(HD_API_BASE+path,{
            method,
            headers,
            body:body===undefined?undefined:JSON.stringify(body),
            signal:controller?controller.signal:undefined,
            cache:'no-store'
        });
        const text=await response.text();
        let payload=null;
        if(text){try{payload=JSON.parse(text)}catch(e){payload=null}}
        if(response.status===401){
            // 401 на входе — это неверный пароль, а не истёкшая сессия.
            if(options&&options.allowUnauthorized){
                return {ok:false,offline:false,status:401,payload,message:hdServerErrorMessage(payload,'Неверная почта или пароль')};
            }
            hdServerExpired('Сессия истекла, войдите заново');
            return {ok:false,offline:false,status:401,payload:null,message:'Сессия истекла, войдите заново'};
        }
        if(!response.ok){
            return {ok:false,offline:false,status:response.status,payload,message:hdServerErrorMessage(payload,'Ошибка сервера ('+response.status+')')};
        }
        return {ok:true,offline:false,status:response.status,payload};
    }catch(error){
        return {ok:false,offline:true,status:0,payload:null,message:'Сервер недоступен'};
    }finally{
        if(timer)clearTimeout(timer);
    }
}
async function hdServerLogin(email,password,remember){
    const result=await hdApiRequest('POST','/api/auth/login',{email,password},{allowUnauthorized:true});
    if(result.ok){
        const payload=result.payload||{};
        const session={accountId:payload.accountId||null,email:payload.email||email,displayName:payload.displayName||'',token:payload.token||''};
        if(!session.token)return {ok:false,reason:'denied',message:'Сервер не вернул токен'};
        hdStoreServerSession(session,remember===true);
        return {ok:true,session};
    }
    /* v171 (WEB-01b): офлайн (сеть/таймаут) и 5xx — разные случаи. 5xx не
       включает демо-режим, а показывается как ошибка сервера. */
    if(result.offline)return {ok:false,reason:'offline',message:result.message};
    if(result.status>=500)return {ok:false,reason:'server-error',message:'Сервер временно недоступен (5xx). Попробуйте позже.'};
    return {ok:false,reason:'denied',message:result.message};
}
/* Регистрация на сервере: ответ нейтральный и без токена — новый и занятый
   email неразличимы, поэтому сессия здесь не создаётся, и пользователь входит
   отдельным POST /api/auth/login. 400 показываем как есть, 5xx — как ошибку
   сервера, офлайн — отдельный reason (локальные аккаунты не создаются, v171).
   v211: необязательная роль специалиста уходит в теле только когда её выбрали
   в форме (GET /api/auth/registration-options сообщил enabled=true). */
async function hdServerRegister(email,password,displayName,role){
    const body={email,password,displayName};
    if(role)body.role=role;
    const result=await hdApiRequest('POST','/api/auth/register',body,{allowUnauthorized:true});
    if(result.ok){
        const payload=result.payload||{};
        const message=(typeof payload.message==='string'&&payload.message.trim())?payload.message:'Готово. Войдите под созданной учётной записью.';
        return {ok:true,message};
    }
    /* v171 (WEB-01b): см. hdServerLogin — 5xx не считается офлайном. */
    if(result.offline)return {ok:false,reason:'offline',message:result.message};
    if(result.status>=500)return {ok:false,reason:'server-error',message:'Сервер временно недоступен (5xx). Попробуйте позже.'};
    return {ok:false,reason:'rejected',message:result.message};
}
/* ================= v211 — регистрация специалиста через веб =================
 * Флаг стенда app.auth.role-registration-enabled решает, можно ли создать
 * врача/архитектора прямо на странице входа. Параметры отдаёт публичный
 * GET /api/auth/registration-options (без токена): {enabled, roles:[{code,label}]}.
 * enabled=false или ответ не получен — блок выбора роли скрыт, и регистрация
 * работает как раньше: без поля role, то есть пациентом (так делает мобильное
 * приложение). Показ роли нельзя выводить из одного лишь успеха запроса:
 * закрытый стенд должен отвечать 403 при попытке прислать роль. */
function hdRegistrationRoleField(){
    return document.getElementById('registerRoleField');
}
/* Выбранная роль: пустая строка — поле скрыто или роли нет, значит без role. */
function hdSelectedRegistrationRole(){
    const field=hdRegistrationRoleField();
    if(!field||field.hidden)return '';
    const select=document.getElementById('registerRole');
    return select&&select.value?select.value:'';
}
/* Заполнить селект ролями сервера; подписи приходят от бэкенда (Врач и т.д.),
   поэтому дублировать их в JS не нужно. Первая роль — выбор по умолчанию. */
function hdFillRegistrationRoles(select,roles){
    const options=(Array.isArray(roles)?roles:[])
        .filter(item=>item&&typeof item.code==='string'&&item.code)
        .map(item=>{
            const option=document.createElement('option');
            option.value=item.code;
            option.textContent=typeof item.label==='string'&&item.label?item.label:item.code;
            return option;
        });
    if(!options.length)return;
    select.replaceChildren(...options);
    select.value=options[0].value;
}
async function hdLoadRegistrationOptions(){
    const field=hdRegistrationRoleField();
    if(!field)return;
    const result=await hdApiRequest('GET','/api/auth/registration-options',undefined,{allowUnauthorized:true});
    const payload=result.ok&&result.payload&&typeof result.payload==='object'?result.payload:null;
    const enabled=!!(payload&&payload.enabled===true);
    const select=document.getElementById('registerRole');
    if(!enabled||!select){
        field.hidden=true;
        return;
    }
    hdFillRegistrationRoles(select,payload.roles);
    field.hidden=false;
}
if(document.body&&document.body.dataset.page==='login'){
    const loadOptions=()=>{hdLoadRegistrationOptions();};
    if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',loadOptions,{once:true});
    else loadOptions();
}
/* Связка «локальный id ↔ UUID сервера», чтобы повторное сохранение шло в PUT.
   v171 (WEB-06): карта живёт в localStorage (ключ прежний), иначе новая вкладка
   её не видит и создаёт дубль шаблона через POST. Нет карты — прежнее поведение. */
function hdReadServerIds(){
    try{
        const raw=localStorage.getItem(HD_SERVER_IDS_KEY);
        const map=raw?JSON.parse(raw):{};
        return map&&typeof map==='object'?map:{};
    }catch(e){return {}}
}
function hdWriteServerIds(map){try{localStorage.setItem(HD_SERVER_IDS_KEY,JSON.stringify(map))}catch (e) { console.warn('[hd] подавленное исключение', e); }}
function hdRememberServerId(localId,serverId){
    if(!localId||!serverId)return;
    const map=hdReadServerIds();
    map[String(localId)]=String(serverId);
    map[String(serverId)]=String(serverId);
    hdWriteServerIds(map);
}
function hdServerTargetFor(localId){
    const key=String(localId||'');
    if(!key)return null;
    const mapped=hdReadServerIds()[key];
    if(mapped)return mapped;
    return HD_SERVER_UUID_RE.test(key)?key:null;
}
function hdServerIdentity(){
    const session=hdServerSession();
    if(!session)return;
    const name=document.querySelector('.admin-copy b'), role=document.querySelector('.admin-copy span');
    if(name)name.textContent=session.displayName||session.email||'Пользователь';
    if(role)role.textContent=session.email?('Сервер · '+session.email):'Сессия сервера';
}
function hdSurveyDateLabel(iso){
    /* v195: в английском кабинете подпись даты идёт в английской локали.
       Остальные страницы живут без data-hd-lang и остаются на ru-RU. */
    const english=typeof document!=='undefined'&&document.documentElement
        &&document.documentElement.getAttribute('data-hd-lang')==='en';
    const date=iso?new Date(iso):null;
    if(!date||isNaN(date.getTime()))return english?'Just now':'Только что';
    try{
        return date.toLocaleString(english?'en-GB':'ru-RU',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit'});
    }catch(e){
        return english?'Just now':'Только что';
    }
}
/* Данные с сервера приводим к типам, которых ждёт конструктор. */
function hdNormalizeServerDefinition(definition){
    const survey=definition&&typeof definition==='object'?definition:{};
    const sections=Array.isArray(survey.sections)?JSON.parse(JSON.stringify(survey.sections)):[];
    const questions=Array.isArray(survey.questions)?JSON.parse(JSON.stringify(survey.questions)):[];
    const rules=Array.isArray(survey.rules)?JSON.parse(JSON.stringify(survey.rules)):[];
    sections.forEach(section=>{
        if(section&&typeof section.id!=='number'&&/^\d+$/.test(String(section.id)))section.id=Number(section.id);
    });
    const sectionIds={};
    sections.forEach(section=>{if(section)sectionIds[String(section.id)]=section.id});
    questions.forEach(question=>{
        if(!question||typeof question!=='object')return;
        const key=String(question.sectionId);
        if(Object.prototype.hasOwnProperty.call(sectionIds,key))question.sectionId=sectionIds[key];
        ['x','y'].forEach(field=>{
            const value=question[field];
            if(typeof value!=='number'&&value!=null&&isFinite(Number(value)))question[field]=Number(value);
        });
    });
    return {meta:survey.meta&&typeof survey.meta==='object'?survey.meta:{},sections,questions,rules};
}
/* «Открыть из базы»: GET .../{id} → состояние конструктора → builder.html */
async function hdOpenServerSurvey(templateId){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return false}
    const id=String(templateId||'');
    if(!id)return false;
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(id));
    if(!result.ok){hdToast(result.message);return false}
    const definition=hdNormalizeServerDefinition(result.payload?result.payload.definition:null);
    /* v246: режим повторных прохождений хранится на шаблоне
       (surveys.survey_templates.repeat_*) и приходит отдельными полями
       repeatMode/repeatCycleDays/repeatLowScorePercent. Переносим его в meta,
       чтобы «Данные опроса» показали то, по чему реально ходят пациенты. */
    if(typeof hdApplyServerRepeatSettings==='function')hdApplyServerRepeatSettings(definition.meta,result.payload);
    /* v247: подсказка «в опросе нет баллов» решает по meta.scoring и весам
       вопросов. Раньше эти сведения знал только черновик из router.js, поэтому
       у открытого из базы опубликованного опроса подсказка молчала. */
    window.__hdRepeatSurvey={
        meta:definition.meta||{},
        questions:Array.isArray(definition.questions)?definition.questions:[]
    };
    hdRememberServerId(id,id);
    const saved=window.__saveBuilderPayload?.({currentSurveyId:id,surveyMeta:definition.meta,questions:definition.questions,sections:definition.sections,rules:definition.rules});
    if(saved===false)return false;
    try{localStorage.removeItem('healthdiary_create_draft_v1')}catch (e) { console.warn('[hd] подавленное исключение', e); }
    window.location.href='builder.html';
    return true;
}
function hdCurrentSurveyPayload(){
    return {
        id:currentSurveyId||null,
        meta:JSON.parse(JSON.stringify(surveyMeta||{})),
        sections:JSON.parse(JSON.stringify(sections||[])),
        questions:JSON.parse(JSON.stringify(questions||[])),
        rules:JSON.parse(JSON.stringify(rules||[]))
    };
}
/* «Сохранить в базу»: новый опрос → POST, уже сохранённый → PUT. */
async function hdServerSaveCurrent(){
    if(!hdServerSession()||!currentSurveyId)return {ok:false,skipped:true};
    const localId=String(currentSurveyId);
    const target=hdServerTargetFor(localId);
    const payload=hdCurrentSurveyPayload();
    const result=target
        ?await hdApiRequest('PUT','/api/constructor/surveys/'+encodeURIComponent(target),payload)
        :await hdApiRequest('POST','/api/constructor/surveys',payload);
    if(!result.ok){hdToast(result.message);return result}
    const summary=result.payload||{};
    hdRememberServerId(localId,summary.id||target);
    const version=Number(summary.versionNumber)||1;
    const idLabel=hdPublicIdText(summary.publicId);
    /* v234: сервер сравнил присланное определение с действующей опубликованной
       версией и ничего не записал — новой версии нет. «Опрос сохранён» здесь
       было бы неправдой: номера версий не выросли. */
    if(summary.unchanged===true){
        hdToast('Изменений нет — новая версия не создана');
        return {ok:true,summary,unchanged:true};
    }
    hdToast((target?('Сохранено в базу, версия '+version):'Опрос создан в базе')+(idLabel?' · '+idLabel:''));
    return {ok:true,summary};
}
/* «Опубликовать»: POST .../publish; новый опрос сначала сохраняем. */
async function hdServerPublishCurrent(){
    if(!hdServerSession()||!currentSurveyId)return {ok:false,skipped:true};
    /* v150: старый «свой график» (mode=custom) не даёт прохождений —
       предупреждаем и при отказе не публикуем (дополнение к v149). */
    if(hdHasCustomSchedule(surveyMeta&&surveyMeta.schedule)&&!confirm(HD_CUSTOM_SCHEDULE_MESSAGE)){
        return {ok:false,cancelled:true};
    }
    const localId=String(currentSurveyId);
    /*
     * v234: сохранение идёт первым и для уже сохранённого опроса. Раньше
     * черновик создавала вилка при открытии, поэтому правки из конструктора
     * попадали в публикацию только после отдельного «Сохранить» (без него
     * публиковалась копия действующей версии). Теперь черновик создаёт
     * сохранение: без него сервер честно ответит 409 «Нет изменений для
     * публикации». PUT без изменений дёшев — сервер ничего не пишет.
     */
    const saved=await hdServerSaveCurrent();
    if(saved.ok===false)return saved;
    const target=hdServerTargetFor(localId);
    if(!target)return {ok:false,skipped:true};
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(target)+'/publish');
    if(!result.ok){hdToast(result.message);return result}
    const idLabel=hdPublicIdText(result.payload&&result.payload.publicId);
    hdToast('Опрос опубликован в базе'+(idLabel?' · '+idLabel:''));
    return {ok:true,summary:result.payload||{}};
}
/* Список опросов для дашборда. */
async function hdServerLoadSurveys(){
    const result=await hdApiRequest('GET','/api/constructor/surveys');
    if(!result.ok)return result;
    return {ok:true,offline:false,items:Array.isArray(result.payload)?result.payload:[]};
}
/* Предупреждение перед публикацией: доступ зависит от того, кого указал автор
 * (meta.access). Текст — по уровню доступа, показывается до запроса на сервер.
 * v177: уровней два — public и closed; подписи и дефолт берутся из
 * hdNormalizeAccessLevel/hdAccessLevelLabel (app-state-dashboard.js). */
function hdAccessScopeText(access){
    const level=hdNormalizeAccessLevel(access);
    if(level==='public')return 'Опрос станет виден всем в поиске, пациенты смогут добавить его себе. Публичный опрос может опубликовать только врач';
    return 'Опрос будет виден только по коду доступа: передайте код пациенту или назначьте опрос из кабинета';
}
function hdConfirmPublishAccess(access,title){
    const name=String(title||'').trim();
    return confirm('Опубликовать опрос'+(name?' «'+name+'»':'')+'?\n\n'+hdAccessScopeText(access)+'.\n\nНачатые прохождения останутся на текущей версии.');
}
/* v150: старый режим расписания «свой вариант» генератор прохождений не
 * понимает — пациенты не увидят ни одной карточки. Предупреждаем перед
 * публикацией; отказ ничего не публикует. */
const HD_CUSTOM_SCHEDULE_MESSAGE='Свой график не поддерживается — пациенты не увидят прохождений. Всё равно опубликовать?';
function hdHasCustomSchedule(schedule){
    return String(schedule&&schedule.mode||'').trim().toLowerCase()==='custom';
}
/* С карточки дашборда meta.schedule лежит в definition на сервере, поэтому
 * читаем её только при публикации: один GET перед POST. */
async function hdServerSurveyHasCustomSchedule(templateId){
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(templateId));
    if(!result.ok)return false;
    const meta=result.payload&&result.payload.definition&&result.payload.definition.meta;
    return hdHasCustomSchedule(meta&&meta.schedule);
}
/* Публикация с карточки дашборда. */
async function hdPublishServerSurvey(templateId,accessLevel){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return false}
    const id=String(templateId||'');
    if(!id)return false;
    if(!hdConfirmPublishAccess(accessLevel))return false;
    if(await hdServerSurveyHasCustomSchedule(id)&&!confirm(HD_CUSTOM_SCHEDULE_MESSAGE))return false;
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(id)+'/publish');
    if(!result.ok){hdToast(result.message);return false}
    const idLabel=hdPublicIdText(result.payload&&result.payload.publicId);
    hdToast('Опрос опубликован'+(idLabel?' · '+idLabel:''));
    if(typeof renderDashboard==='function')renderDashboard();
    return true;
}
/* Черновик следующей версии: сервер копирует опубликованную версию.
 * Повторный вызов идемпотентен — вернётся тот же открытый черновик. */
async function hdForkServerSurvey(templateId){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return {ok:false,skipped:true}}
    const id=String(templateId||'');
    if(!id)return {ok:false,skipped:true};
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(id)+'/fork');
    if(!result.ok){hdToast(result.message);return result}
    return {ok:true,summary:result.payload||{}};
}
/* «Изменить»/«Открыть» серверный опрос: просто открываем его в конструкторе.
 *
 * v234: вилка (POST .../fork) здесь больше не вызывается. Раньше она срабатывала
 * до первой правки и создавала черновик следующего номера с пустым definition —
 * карточка показывала «готовится v2», хотя ничего не меняли, а публикация такого
 * черновика была бессмысленной. Теперь черновик появляется при сохранении и
 * только если определение отличается от опубликованного; сервер сам сравнивает
 * definition jsonb-равенством. Эндпоинт /fork оставлен для совместимости
 * (hdForkServerSurvey), но карточка и конструктор его не используют. */
async function hdEditServerSurvey(templateId,hasDraft){
    const id=String(templateId||'');
    if(!id)return false;
    return hdOpenServerSurvey(id);
}
/* ── v236 — удаление опроса: причина и подтверждение ──────────────────
 * Раньше «Удалить» на карточке серверного опроса сразу отправляло DELETE
 * (после confirm без причины). Теперь сервер требует причину, а пациент
 * получает её сообщением, поэтому удаление идёт через модальное окно:
 * заголовок, предупреждение, обязательное поле «Причина удаления» (3–500
 * символов), кнопка «Удалить опрос» (danger) и «Отмена». Окно собрано на
 * hdClinicianOpenDialog — он же даёт role="dialog", aria-modal, Esc, клик по
 * фону, фокус-ловушку Tab и возврат фокуса на кнопку-открыватель.
 *
 * Контракт запроса (DELETE /api/constructor/surveys/{id}):
 *   Content-Type: application/json
 *   {"reason":"<причина>"}
 * 400 («Укажите причину удаления (минимум 3 символа)») показывается прямо в
 * окне и его не закрывает; 403/404 — обычные ошибки доступа: тост и закрытие,
 * повторять бессмысленно. При успехе — тост и перерисовка дашборда: карточка
 * уходит из активных, счётчики обновляются.
 *
 * Локальные (не серверные) опросы демо-режима удаляются тем же окном, но без
 * поля причины: сообщать пациентам нечего, на сервер ничего не уходит
 * (см. deleteSurvey в js/app-state-dashboard.js).
 */
const HD_DELETE_REASON_MIN=3;
const HD_DELETE_REASON_MAX=500;
/* v263: служебная причина для удаления черновика. Бэкенд требует непустую
 * причину для любого DELETE (иначе 400), но спрашивать её у автора незачем:
 * черновик никто не проходит, сообщение пациенту уходить некому. */
const HD_DRAFT_DELETE_REASON='Черновик удалён';

function hdDeleteReasonTrim(value){
    return String(value==null?'':value).trim();
}
/* Локальная проверка повторяет сервер: пустая причина и «aa» — один случай. */
function hdDeleteReasonProblem(reason){
    return hdDeleteReasonTrim(reason).length<HD_DELETE_REASON_MIN
        ?'Укажите причину удаления (минимум 3 символа)':'';
}
/* DELETE с причиной в теле: успех — 204 без тела, ошибки — как обычно. */
async function hdServerDeleteSurvey(templateId,reason){
    const id=String(templateId||'');
    if(!id)return {ok:false,offline:false,status:0,message:'Опрос не найден'};
    return hdApiRequest('DELETE','/api/constructor/surveys/'+encodeURIComponent(id),{reason:String(reason||'')});
}
/* v263: черновик ли серверный опрос — по данным карточки из
 * GET /api/constructor/surveys (SurveyDraftSummaryDto: status, hasDraft,
 * publishedVersionNumber).
 *
 * Тонкость: status='draft' сам по себе не значит «ещё не опубликован».
 * listMine берёт ЛАТЕРАЛЬНО черновик, если он есть (ORDER BY (status='draft')
 * DESC), поэтому у опубликованного опроса с открытым черновиком следующей
 * версии status тоже 'draft'. Признак «опроса ещё нет в базе как
 * опубликованного» — publishedVersionNumber == null (в списке это
 * максимальный номер опубликованной версии; у удалённой/never published
 * версии его нет). Поэтому черновик = текущая редакция черновая и
 * опубликованных версий нет вовсе. */
function hdServerSurveyIsDraft(item){
    if(!item||typeof item!=='object')return false;
    const published=item.publishedVersionNumber;
    if(published!=null&&Number(published)>0)return false;
    const status=String(item.status||'').toLowerCase();
    return status==='draft'||!!item.hasDraft;
}
/* Общее окно удаления: серверный и локальный случаи не дублируют разметку.
 *   surveyTitle — название опроса для строки «…»;
 *   serverMode  — true: поле причины обязательно, предупреждение про
 *                 «Удалённые» и сообщение пациентам;
 *   draft       — true (только вместе с serverMode): ещё не опубликованный
 *                 черновик. Причина не спрашивается — заголовок «Удалить
 *                 черновик?», кнопка доступна сразу, а служебную причину
 *                 подставляет вызывающий код (hdArchiveServerSurvey);
 *   onConfirm(reason) — выполняет удаление и возвращает результат
 *                 hdApiRequest ({ok:true} либо {ok:false,status,message}).
 * Возвращает {overlay,panel,close,submit} (нужно проверкам и вызовам). */
function hdOpenSurveyDeleteDialog(config){
    const cfg=config||{};
    const serverMode=cfg.serverMode!==false;
    const draftMode=serverMode&&cfg.draft===true;
    const name=String(cfg.surveyTitle||'').trim();
    const heading=draftMode?'Удалить черновик?':(serverMode?'Удалить опрос из общей базы?':'Удалить опрос?');
    const lead=draftMode
        ?'Черновик ещё не опубликован: пациенты его не проходят, поэтому сообщение с причиной никому не уйдёт. Удаление снимет черновик из базы безвозвратно.'
        :(serverMode
            ?'Опрос будет перенесён в «Удалённые», его прохождение остановится, а пациенты получат сообщение с вашей причиной.'
            :'Опрос исчезнет из списка на этом устройстве. В демонстрационном режиме вернуть его нельзя.');

    const dialog=hdClinicianOpenDialog();
    const overlay=dialog.overlay, panel=dialog.panel;
    overlay.setAttribute('data-hd-delete-dialog','');
    if(draftMode)overlay.setAttribute('data-hd-delete-draft','');
    panel.classList.add('hd-delete-modal');
    panel.style.width='min(520px,calc(100% - 30px))';
    panel.setAttribute('aria-labelledby','hdDeleteSurveyTitle');
    panel.setAttribute('aria-describedby','hdDeleteSurveyLead');

    const field=(serverMode&&!draftMode)
        ?'<div class="hd-delete-field">'
            +'<label class="hd-delete-label" for="hdDeleteSurveyReason">Причина удаления'
            +'<span aria-hidden="true" class="hd-delete-req"> *</span></label>'
            +'<textarea aria-describedby="hdDeleteSurveyCounter" class="hd-delete-input"'
            +' id="hdDeleteSurveyReason" maxlength="'+HD_DELETE_REASON_MAX+'"'
            +' placeholder="Например: опрос устарел, вместо него публикуем новую версию"'
            +' required rows="3" data-hd-delete-reason></textarea>'
            +'<div class="hd-delete-meta">'
            +'<span aria-live="polite" class="hd-delete-counter" data-hd-delete-counter id="hdDeleteSurveyCounter">0 / '+HD_DELETE_REASON_MAX+'</span>'
            +'<span class="hd-delete-hint">Не меньше 3 символов</span></div>'
        +'</div>'
        :'';
    const confirmLabel=draftMode?'Удалить черновик':'Удалить опрос';
    const brandLabel=draftMode?'Удаление черновика':'Удаление опроса';

    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand"><span aria-hidden="true" class="preview-mark">🗑</span><span>'+brandLabel+'</span></div>'
        +'<h2 class="preview-title hd-delete-title" id="hdDeleteSurveyTitle">'+heading+'</h2>'
        +'<p class="preview-description" id="hdDeleteSurveyLead">'+lead+'</p>'
        +(name?'<p class="hd-delete-name">«'+escapeHtml(name)+'»</p>':'')
        +field
        +'<p class="hd-delete-error" data-hd-delete-error hidden role="alert"></p>'
        +'<div class="hd-delete-actions">'
            +'<button class="hd-delete-cancel" data-hd-delete-cancel type="button">Отмена</button>'
            +'<button class="hd-delete-confirm" data-hd-delete-confirm type="button"'+(serverMode&&!draftMode?' disabled':'')+'>'+confirmLabel+'</button>'
        +'</div>');

    const textarea=panel.querySelector('[data-hd-delete-reason]');
    const counter=panel.querySelector('[data-hd-delete-counter]');
    const errorBox=panel.querySelector('[data-hd-delete-error]');
    const confirmButton=panel.querySelector('[data-hd-delete-confirm]');
    const cancelButton=panel.querySelector('[data-hd-delete-cancel]');
    /* Причина обязательна только для серверного опубликованного опроса:
       у черновика поля нет, у локального опроса причина не нужна. */
    const reasonRequired=serverMode&&!draftMode;
    let busy=false;

    const reasonNow=()=>hdDeleteReasonTrim(textarea?textarea.value:'');
    const showError=text=>{
        if(!errorBox)return;
        const value=String(text||'').trim();
        errorBox.textContent=value;
        errorBox.hidden=!value;
    };
    const syncField=()=>{
        if(counter)counter.textContent=(textarea?textarea.value:'').length+' / '+HD_DELETE_REASON_MAX;
        if(confirmButton&&reasonRequired)confirmButton.disabled=busy||!!hdDeleteReasonProblem(reasonNow());
    };

    const submit=async()=>{
        if(busy)return;
        const reason=reasonNow();
        if(reasonRequired){
            const problem=hdDeleteReasonProblem(reason);
            if(problem){showError(problem);if(textarea)textarea.focus();return}
        }
        busy=true;
        panel.setAttribute('aria-busy','true');
        if(confirmButton)confirmButton.disabled=true;
        if(cancelButton)cancelButton.disabled=true;
        let result=null;
        try{
            result=typeof cfg.onConfirm==='function'?await cfg.onConfirm(reason):{ok:false};
        }catch(e){
            result={ok:false,status:0,message:'Не удалось удалить опрос. Попробуйте ещё раз.'};
        }
        busy=false;
        /* Окно могли закрыть, пока шёл запрос: тогда молчим. */
        if(!document.contains(panel))return;
        panel.removeAttribute('aria-busy');
        if(cancelButton)cancelButton.disabled=false;
        if(result&&result.ok!==false){dialog.close();return}
        const status=Number(result&&result.status)||0;
        const message=String(result&&result.message||'').trim()||'Не удалось удалить опрос. Попробуйте ещё раз.';
        if(status===403||status===404){dialog.close();hdToast(message);return}
        showError(message);
        if(confirmButton)confirmButton.disabled=reasonRequired?!!hdDeleteReasonProblem(reasonNow()):false;
        if(textarea)textarea.focus();
        else if(confirmButton)confirmButton.focus();
    };

    if(textarea){
        textarea.addEventListener('input',()=>{
            syncField();
            if(errorBox&&!errorBox.hidden&&!hdDeleteReasonProblem(reasonNow()))showError('');
        });
        /* Ctrl/Cmd+Enter подтверждает: обычный Enter в поле — перенос строки. */
        textarea.addEventListener('keydown',event=>{
            if(event.key==='Enter'&&(event.ctrlKey||event.metaKey)){event.preventDefault();submit()}
        });
    }
    if(confirmButton)confirmButton.addEventListener('click',submit);
    if(cancelButton)cancelButton.addEventListener('click',()=>dialog.close());
    syncField();
    /* Фокус — сразу в поле причины: диалог открывают ради неё. У черновика
       поля нет, поэтому фокус — на кнопке подтверждения. */
    if(reasonRequired&&textarea)queueMicrotask(()=>{if(document.contains(panel))textarea.focus({preventScroll:true})});
    else if(draftMode&&confirmButton)queueMicrotask(()=>{if(document.contains(panel))confirmButton.focus({preventScroll:true})});
    return {overlay,panel,close:dialog.close,submit};
}
/* «Удалить» на карточке серверного опроса: окно с причиной, затем DELETE.
 * v263: для черновика (ещё не опубликованного опроса) причина не спрашивается,
 * а в запрос уходит служебная причина — бэкенд отклоняет пустую (400). */
function hdArchiveServerSurvey(templateId,title,options){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return false}
    const id=String(templateId||'');
    if(!id)return false;
    const draftMode=!!(options&&options.draft===true);
    return hdOpenSurveyDeleteDialog({
        surveyTitle:title,
        serverMode:true,
        draft:draftMode,
        onConfirm:async reason=>{
            const payloadReason=draftMode?(hdDeleteReasonTrim(reason)||HD_DRAFT_DELETE_REASON):reason;
            const result=await hdServerDeleteSurvey(id,payloadReason);
            if(result&&result.ok){
                hdToast(draftMode
                    ?'Черновик удалён из базы.'
                    :'Опрос удалён и перенесён в «Удалённые». Пациенты получат причину.');
                if(typeof renderDashboard==='function')renderDashboard();
            }
            return result;
        }
    });
}
/* Экспорт серверного опроса: обёртка формата та же, что у локального экспорта. */
function hdExportFileName(title){
    const safe=String(title||'healthdiary-survey').normalize('NFKC').replace(/[\\/:*?"<>|]+/g,'_').replace(/[\s.]+$/g,'').trim().slice(0,100);
    return (safe||'healthdiary-survey')+'.json';
}
async function hdExportServerSurvey(templateId){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return false}
    const id=String(templateId||'');
    if(!id)return false;
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(id));
    if(!result.ok){hdToast(result.message);return false}
    const definition=result.payload&&result.payload.definition&&typeof result.payload.definition==='object'?result.payload.definition:{};
    const payload={
        format:'healthdiary-survey',
        formatVersion:1,
        exportedAt:new Date().toISOString(),
        survey:JSON.parse(JSON.stringify(definition))
    };
    const blob=new Blob([JSON.stringify(payload,null,2)],{type:'application/json;charset=utf-8'});
    const url=URL.createObjectURL(blob);
    const link=document.createElement('a');
    link.href=url;link.download=hdExportFileName(definition.meta&&definition.meta.title);
    link.style.display='none';
    document.body.appendChild(link);link.click();link.remove();
    setTimeout(()=>URL.revokeObjectURL(url),1000);
    hdToast('Экспорт JSON подготовлен');
    return true;
}
/* ================= v148 — доступы: код доступа и копия ================= */
/*
 * Код доступа к опросу: врач создаёт код и передаёт пациенту. Панель
 * собирается на существующих классах modal-backdrop/preview-modal,
 * поэтому новых CSS-классов нет; изменяемые размеры — inline.
 */
let __hdAccessDialog=null;
let __hdAccessKeyHandler=null;

function hdPanelButton(label,options){
    const settings=options||{};
    const btn=document.createElement('button');
    btn.type='button';
    btn.textContent=label;
    const base='border-radius:10px;padding:8px 12px;font-size:12px;font-weight:600;font-family:inherit;cursor:pointer;';
    btn.style.cssText=settings.danger
        ?base+'border:1px solid #e1c4c2;background:#f7eae9;color:#96564e;'
        :base+'border:1px solid #cfdad2;background:#fff;color:#3c4b41;';
    return btn;
}

function hdFallbackCopy(text){
    try{
        const area=document.createElement('textarea');
        area.value=text;
        area.setAttribute('readonly','');
        area.style.cssText='position:fixed;top:0;left:0;opacity:0;pointer-events:none;';
        document.body.appendChild(area);
        area.select();
        const ok=document.execCommand('copy');
        area.remove();
        return !!ok;
    }catch(e){return false}
}

async function hdCopyText(text){
    const value=String(text||'');
    if(!value)return false;
    if(navigator.clipboard&&navigator.clipboard.writeText){
        try{await navigator.clipboard.writeText(value);return true}catch (e) { console.warn('[hd] подавленное исключение', e); }
    }
    return hdFallbackCopy(value);
}

function hdCloseAccessDialog(){
    if(__hdAccessKeyHandler){document.removeEventListener('keydown',__hdAccessKeyHandler);__hdAccessKeyHandler=null}
    if(__hdAccessDialog){__hdAccessDialog.remove();__hdAccessDialog=null}
}

function hdAccessCodeState(item){
    const active=item&&item.isActive!==false;
    const parts=[];
    if(!active)parts.push('отозван');
    else if(item.expiresAt&&new Date(item.expiresAt).getTime()<Date.now())parts.push('истёк');
    else parts.push('действует');
    parts.push(item.expiresAt?('до '+hdSurveyDateLabel(item.expiresAt)):'бессрочный');
    const used=Number(item.usedCount)||0;
    parts.push(item.maxUses?('использовано '+used+' из '+item.maxUses):('использовано '+used));
    return parts.join(' · ');
}

function hdAccessCodeRow(dialog,templateId,item){
    const row=document.createElement('div');
    row.style.cssText='display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:10px 0;border-bottom:1px solid #E7E2D9;';

    const code=document.createElement('b');
    code.textContent=item.code;
    code.style.cssText='font-family:ui-monospace,Menlo,Consolas,monospace;font-size:17px;letter-spacing:1.6px;color:#315744;';
    row.appendChild(code);

    const meta=document.createElement('span');
    meta.textContent=hdAccessCodeState(item);
    meta.style.cssText='font-size:11px;line-height:1.4;color:#7b867f;flex:1;min-width:150px;';
    row.appendChild(meta);

    const copy=hdPanelButton('Копировать');
    copy.addEventListener('click',async()=>{
        const ok=await hdCopyText(item.code);
        hdToast(ok?'Код скопирован':'Не удалось скопировать код');
    });
    row.appendChild(copy);

    if(item.isActive!==false){
        const revoke=hdPanelButton('Отозвать',{danger:true});
        revoke.addEventListener('click',async()=>{
            if(!confirm('Отозвать код '+item.code+'? Пациент больше не сможет его ввести.'))return;
            revoke.disabled=true;
            const result=await hdApiRequest('DELETE','/api/constructor/surveys/'+encodeURIComponent(templateId)+'/access-codes/'+encodeURIComponent(item.code));
            if(!result.ok){revoke.disabled=false;hdToast(result.message);return}
            hdToast('Код отозван');
            hdRefreshAccessCodes(dialog,templateId);
        });
        row.appendChild(revoke);
    }
    return row;
}

async function hdRefreshAccessCodes(dialog,templateId){
    const list=dialog.querySelector('[data-hd-access-list]');
    const status=dialog.querySelector('[data-hd-access-status]');
    if(!list)return;
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(templateId)+'/access-codes');
    if(!result.ok){
        if(status)status.textContent=result.message;
        return;
    }
    const items=Array.isArray(result.payload)?result.payload:[];
    if(status)status.textContent=items.length?('Кодов: '+items.length):'Кодов пока нет';
    list.innerHTML='';
    if(!items.length){
        const empty=document.createElement('p');
        empty.className='preview-description';
        empty.style.cssText='margin:0;';
        empty.textContent='Кодов пока нет. Создайте код и передайте его пациенту.';
        list.appendChild(empty);
        return;
    }
    items.forEach(item=>list.appendChild(hdAccessCodeRow(dialog,templateId,item)));
}

async function hdCreateAccessCodeForDialog(dialog,templateId){
    const button=dialog.querySelector('[data-hd-access-create]');
    const status=dialog.querySelector('[data-hd-access-status]');
    if(button)button.disabled=true;
    if(status)status.textContent='Создаём код…';
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(templateId)+'/access-code',{});
    if(button)button.disabled=false;
    if(!result.ok){
        if(status)status.textContent=result.message;
        hdToast(result.message);
        return;
    }
    const code=result.payload&&result.payload.code;
    hdToast(code?('Код создан: '+code):'Код создан');
    await hdRefreshAccessCodes(dialog,templateId);
    if(status&&code)status.textContent='Код создан: '+code+' — скопируйте его';
}

/* Панель кодов доступа: показывает выданные коды, создаёт и отзывает.
 * v177: коды действуют только для закрытого опубликованного опроса и только
 * у его создателя. Для публичного опроса кнопка «Создать код» недоступна, а
 * текст объясняет, что кода у публичного опроса нет (сервер всё равно
 * ответит 409 текстом). */
async function hdOpenAccessCodes(templateId,title,accessLevel){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    const id=String(templateId||'');
    if(!id)return;
    hdCloseAccessDialog();

    if(hdNormalizeAccessLevel(accessLevel)!=='closed'){hdToast('Код доступа можно создавать только для закрытого опроса');return}
     const closedOnly=true;
    const accessLabel=hdAccessLevelLabel(accessLevel);
    const description=closedOnly
        ?'Передайте код пациенту. В приложении он введёт его и получит опрос.'
        :'Уровень этого опроса — «'+escapeHtml(accessLabel)+'»: кода у него нет, он виден всем в поиске и пациенты добавляют его себе сами. Код доступа выдаётся только для закрытого опубликованного опроса — смените уровень на «Закрытый» и опубликуйте опрос заново.';
    const createButton=closedOnly
        ?'<button class="access-publish" type="button" data-hd-access-create>Создать код</button>'
        :'<button class="access-publish" type="button" data-hd-access-create disabled title="Код доступа выдаётся только для закрытого опубликованного опроса">Создать код</button>';

    const overlay=document.createElement('div');
    overlay.className='modal-backdrop open';
    overlay.setAttribute('data-hd-access-dialog','');

    const panel=document.createElement('div');
    panel.className='preview-modal';
    panel.setAttribute('role','dialog');
    panel.setAttribute('aria-modal','true');
    panel.innerHTML='<button class="modal-close" type="button" data-hd-access-close title="Закрыть">×</button>'
        +'<div class="preview-brand"><span class="preview-mark" aria-hidden="true">🔑</span>Код доступа</div>'
        +'<div class="preview-title">'+escapeHtml(title||'Опрос')+'</div>'
        +'<p class="preview-description">'+description+'</p>'
        +'<div class="preview-section" style="display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:14px;">'
        +createButton
        +'<span style="font-size:12px;color:#7b867f;" data-hd-access-status>Загружаем коды…</span>'
        +'</div>'
        +'<div class="preview-section"><div class="preview-section-title">Выданные коды</div>'
        +'<div data-hd-access-list style="margin-top:8px;"></div></div>';

    overlay.appendChild(panel);
    document.body.appendChild(overlay);
    __hdAccessDialog=overlay;

    panel.querySelector('[data-hd-access-close]').addEventListener('click',hdCloseAccessDialog);
    panel.querySelector('[data-hd-access-create]').addEventListener('click',()=>hdCreateAccessCodeForDialog(overlay,id));
    overlay.addEventListener('click',event=>{if(event.target===overlay)hdCloseAccessDialog()});

    __hdAccessKeyHandler=event=>{if(event.key==='Escape')hdCloseAccessDialog()};
    document.addEventListener('keydown',__hdAccessKeyHandler);

    await hdRefreshAccessCodes(overlay,id);
}

/* Копия опроса как отдельный шаблон: дашборд обновляется, остаёмся на месте. */
async function hdCopyServerSurvey(templateId,title){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return false}
    const id=String(templateId||'');
    if(!id)return false;
    const name=String(title||'').trim();
    const result=await hdApiRequest('POST','/api/constructor/surveys/'+encodeURIComponent(id)+'/copy');
    if(!result.ok){hdToast(result.message);return false}
    const copied=result.payload||{};
    const idLabel=hdPublicIdText(copied.publicId);
    hdToast('Создана копия'+(copied.title?(' «'+copied.title+'»'):(name?' «'+name+' (копия)»':''))+(idLabel?' · '+idLabel:''));
    if(typeof renderDashboard==='function')renderDashboard();
    return true;
}

/* ================= v150 — кабинет аналитика ================= */
/*
 * Врач входит в аналитику через сервер (handleLogin) — и экран аналитики
 * показывает реальных пациентов из /api/clinician/**.
 * Сценарии кабинета (v185 — полноэкранная карточка пациента):
 *   список пациентов → карточка пациента (полноэкранный слой)
 *   → профиль и прохождения двумя разделами → дашборд динамики по опросу
 *   → ответы конкретного прохождения;
 *   «Провести опрос» — опубликованные опросы с respondent=clinician/mixed:
 *   start → форма по типам вопросов → ответы врача;
 *   «Назначить опрос» — избранное и поиск, затем назначение пациенту.
 *
 * Все данные — /api/clinician/**. 401 уводит на вход (это делает
 * hdApiRequest), 403 показывает «Нет доступа», 409 — текст сервера.
 * v208: демо-режим без серверной сессии больше не показывает демо-строки:
 * счётчики «—», списки — пустые состояния с входом через сервер.
 */
const HD_CABINET_EMPTY_PATIENTS='Моих пациентов пока нет';
const HD_CABINET_EMPTY_ANSWERS='Ответов нет';
const HD_CABINET_NO_CLINICIAN_SURVEYS='Нет опросов, которые заполняет врач. В конструкторе при создании выберите «Врачом».';

let __hdCabinetPatients=null;
let __hdCabinetPatientsLoading=false;
let __hdCabinetPatientsError='';
/* 0 — офлайн (нет соединения), иначе HTTP-статус: от него зависит подсказка. */
let __hdCabinetPatientsErrorStatus=0;
let __hdCabinetSurveys=null;
let __hdCabinetDialogs=[];
/* Текст ошибки кабинета: 403 — всегда «Нет доступа», остальное — с сервера. */
function hdClinicianErrorText(result){
    if(!result)return 'Нет доступа';
    if(result.status===403){
        const text=String(result.message||'').trim();
        return text&&text.indexOf('Ошибка сервера')<0?text:'Нет доступа: у аккаунта нет роли врача';
    }
    if(result.offline)return 'Сервер недоступен';
    return result.message||'Не удалось выполнить запрос';
}
function hdClinicianSetText(id,value){
    const el=document.getElementById(id);
    if(el)el.textContent=String(value);
}
/* ============== v286 — имя пациента: без почты вместо имени ==============
 * Что приходит от сервера. GET /api/clinician/patients отдаёт
 * ClinicianPatientDto: patientId, accountId, displayName, email, счётчики,
 * lastActivityAt, lastSurveyTitle/lastSurveyStatusCode, addedAt. Отдельных
 * firstName/secondName в DTO списка нет: displayName уже собран сервером как
 * «имя фамилия» (ClinicianService.displayName). Но если у пациента имя и
 * фамилия пустые, сервер подставляет в displayName почту (или «Пациент»), и
 * кабинет показывал почту как имя.
 *
 * Правило интерфейса: почта никогда не имя. Если сервер отдаёт
 * firstName/secondName (или они есть в карточке — ClinicianPatientDetailDto
 * возвращает profile.firstName/profile.secondName), собираем «Имя Фамилия»;
 * если только displayName — берём его, но почту отбрасываем и показываем
 * «Пациент». Почта остаётся отдельным полем строки/карточки.
 *
 * Чего не хватает в DTO (backend не меняем, это пожелание): в
 * ClinicianPatientDto и ClinicianPatientDetailDto стоит добавить
 * firstName/secondName (или name/surname) рядом с displayName — тогда список
 * не зависит от серверной подстановки почты. Пока карточка берёт имена из
 * profile, а список использует displayName с защитой от почты. */
const HD_PATIENT_EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
/* Похоже ли значение на почту: совпадает с email пациента или имеет вид @. */
function hdPatientLooksLikeEmail(value,email){
    const text=String(value==null?'':value).trim();
    if(!text)return false;
    if(text.indexOf('@')>=0)return true;
    const mail=String(email==null?'':email).trim().toLowerCase();
    return !!mail&&text.toLowerCase()===mail;
}
/* Собирает имя из того, что реально есть: firstName/secondName → displayName. */
function hdPatientNameFromItem(item){
    if(!item||typeof item!=='object')return '';
    const text=value=>String(value==null?'':value).replace(/\s+/g,' ').trim();
    const profile=item.profile&&typeof item.profile==='object'?item.profile:null;
    const first=text(item.firstName||item.name||(profile?profile.firstName:''));
    const last=text(item.secondName||item.lastName||item.surname||(profile?profile.secondName||profile.lastName:''));
    const composed=[first,last].filter(Boolean).join(' ').trim();
    if(composed&&!hdPatientLooksLikeEmail(composed,item.email))return composed;
    const display=text(item.displayName||item.fullName);
    if(display&&!hdPatientLooksLikeEmail(display,item.email))return display;
    return '';
}
/* Имя для списка/строки/заголовка: пусто — «Пациент», но никогда почта. */
function hdPatientDisplayName(item){
    return hdPatientNameFromItem(item)||hdT('Пациент');
}
/* Имя для карточки: к пациенту из списка подмешивается detail (там profile). */
function hdPatientDetailDisplayName(patient,detail){
    const merged=Object.assign({},patient||{},detail||{});
    merged.profile=(detail&&detail.profile)||(patient&&patient.profile)||null;
    return hdPatientNameFromItem(merged)||hdPatientDisplayName(patient);
}
function hdClinicianInitials(name){
    const text=String(name||'').trim();
    if(!text)return 'П';
    return text.split(/\s+/).map(part=>part.charAt(0)).join('').slice(0,2).toUpperCase();
}
function hdClinicianDate(iso){
    const match=/^(\d{4})-(\d{2})-(\d{2})$/.exec(String(iso||''));
    if(!match)return String(iso||'');
    return match[3]+'.'+match[2]+'.'+match[1];
}
/* Дата и время прохождения: полное startedAt, иначе date из ответа. */
function hdClinicianMoment(item){
    if(item&&item.startedAt)return hdSurveyDateLabel(item.startedAt);
    if(item&&item.date)return hdClinicianDate(item.date);
    return 'Дата не указана';
}
function hdClinicianStatusLabel(code,status){
    const value=String(code||status||'').toLowerCase();
    if(value==='completed')return 'Завершён';
    if(value==='abandoned')return 'Просрочен';
    if(value==='partial')return 'Частично';
    return 'В процессе';
}
function hdClinicianStatusClass(code,status){
    return String(code||status||'').toLowerCase()==='completed'?'done':'progress';
}
function hdClinicianRespondentLabel(code){
    const value=String(code||'').toLowerCase();
    if(value==='clinician')return 'заполняет врач';
    if(value==='mixed')return 'врач и пациент';
    return 'заполняет пациент';
}
function hdClinicianPercent(part,total){
    const value=Number(total)||0;
    if(!value)return 0;
    return Math.round((Number(part)||0)/value*100);
}
/* ── v288: процент заполненности прохождения убран ───────────────────
 * v287 считал «заполнено на N %» по правилу ветвления (завершён = 100 %,
 * нет ответов = 0 %, иначе answered/total). Метрика снята с экранов: карточка,
 * журнал и список показывают факт «Отвечено N из M», а доля завершённых
 * прохождений осталась в KPI «Прохождение опросов» (hdClinicianPercent).
 * Правило оставлено функцией на случай, если процент снова понадобится
 * (например, в отчёте), но ни один экран кабинета его не рисует. */
function hdSurveyCompletionDone(item){
    const code=String(item&&(item.statusCode||item.status)||'').toLowerCase();
    if(code==='completed')return true;
    return !!(item&&String(item.completedAt||'').trim());
}
function hdSurveyCompletionPercent(item){
    if(!item||typeof item!=='object')return 0;
    if(hdSurveyCompletionDone(item))return 100;
    const answered=Number(item.questionsAnswered)||0;
    const raw=item.completionPercent;
    const server=Number(raw);
    const hasServer=raw!==null&&raw!==undefined&&raw!==''&&isFinite(server);
    if(hasServer&&answered)return Math.round(Math.max(0,Math.min(100,server)));
    if(!answered)return 0;
    return hdClinicianPercent(answered,item.questionsTotal);
}
function hdClinicianEmptyState(title,hint){
    return '<div class="analytics-empty-search"><span>⌕</span><strong>'+escapeHtml(title)+'</strong><p>'+escapeHtml(hint||'')+'</p></div>';
}
function hdClinicianClientId(){
    try{if(typeof crypto!=='undefined'&&crypto&&crypto.randomUUID)return crypto.randomUUID()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    return 'hd-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2,10);
}

/* Тексты экрана аналитики в серверном режиме: это кабинет аналитика, а не демо. */
function hdClinicianPrepareScreen(){
    const input=document.getElementById('clientSearch');
    /* Короткий плейсхолдер: тот же текст в поле поиска на 390 px не обрезается. */
    if(input)input.placeholder='Имя, фамилия или почта';
    const filters=document.getElementById('hdCabinetFilters');
    if(filters)filters.removeAttribute('hidden');
    hdCabinetSyncChrome();
}

/* Счётчики-сводка из реальных данных: это навигация по кабинету,
   а не клиническая статистика — глобальных показателей больше нет.
   v228: KPI-карточки главной (процент прохождения, пациенты, активные опросы,
   завершённые прохождения) — hdHomeKpiRender, поэтому сводка просто отдаёт
   загруженных пациентов главной. */
function hdClinicianUpdateSummary(patients){
    hdCabinetRenderHome(Array.isArray(patients)?patients:[],{
        loading:false,
        error:String(__hdCabinetPatientsError||'')
    });
}
/* Ошибка загрузки: счётчики «—», а не нули (ноль — это правдоподобные
   данные, которых у нас нет). Главная получает тот же текст ошибки. */
function hdClinicianSummaryUnavailable(){
    hdCabinetRenderHome([],{loading:false,error:String(__hdCabinetPatientsError||'')});
}
/* Подсказка под ошибкой выбирается по причине, а не «войдите врачом» всегда. */
function hdClinicianErrorHint(){
    if(!__hdCabinetPatientsError)return '';
    if(__hdCabinetPatientsErrorStatus===0)return 'Проверьте соединение и нажмите «Обновить»';
    if(__hdCabinetPatientsErrorStatus===403)return 'Войдите под аккаунтом с ролью врача.';
    if(__hdCabinetPatientsErrorStatus===401)return 'Сессия истекла — войдите заново';
    return 'Повторите попытку позже.';
}

/* Загрузка пациентов: один запрос; поиск и счётчики считаются по нему же. */
async function hdClinicianLoadPatients(force){
    if(__hdCabinetPatientsLoading||!hdServerSession())return;
    const list=document.getElementById('analyticsClientList');
    if(!list)return;
    __hdCabinetPatientsLoading=true;
    if(force||!__hdCabinetPatients){
        list.innerHTML='<div class="analytics-empty-search"><span>⌕</span><strong>Загружаем пациентов…</strong><p>Данные из базы HealthDiary</p></div>';
    }
    hdClinicianPrepareScreen();
    const result=await hdApiRequest('GET','/api/clinician/patients');
    __hdCabinetPatientsLoading=false;
    /* 401 не выходим молча: hdApiRequest уже уводит на вход, но до перехода
       показываем честные «—» и подсказку «войдите заново». */
    if(!result.ok){
        __hdCabinetPatientsError=hdClinicianErrorText(result);
        __hdCabinetPatientsErrorStatus=result.offline?0:(Number(result.status)||0);
        __hdCabinetPatients=null;
        hdClinicianRenderPatients();
        return;
    }
    __hdCabinetPatientsError='';
    __hdCabinetPatientsErrorStatus=0;
    __hdCabinetPatients=Array.isArray(result.payload)?result.payload:[];
    hdClinicianRenderPatients();
    /* v294: вместе со списком перечитываются «Запросы» — пациент мог ответить,
       пока врач работал в другой вкладке. Запрос отдельный и не блокирует
       список: его ответ приходит своим путём. */
    hdClinicianLoadRequests();
    /* v293: адрес мог открывать карточку пациента — теперь, когда список
       загружен, его можно восстановить. */
    if(typeof hdCabinetUrlRestorePending==='function')hdCabinetUrlRestorePending();
}

/* ── v294: «Запросы» — приглашения пациентам, ждущие подтверждения ────────
 * С миграции 44 добавление в «мои» — это запрос пациенту (status='pending'),
 * а не действующая связь. До подтверждения врач не видит ни почты, ни
 * карточки, ни прохождений; видит только имя и дату запроса — поэтому
 * «Запросы» отдельный список, а не строки «Моих пациентов».
 *   GET    /api/clinician/patients/requests — [{requestId, patientId, displayName, requestedAt}]
 *   DELETE /api/clinician/patients/{id}/mine — отмена запроса (та же таблица,
 *          что и удаление пациента: сервер снимает любую связь пары).
 *
 * Обновление: после «Добавить» запрос перечитывается; когда окно кабинета
 * снова становится активным (focus/visibilitychange), список запросов
 * обновляется сам — так подтверждение в приложении появляется без F5.
 * Если из списка исчез запрос, которого ещё нет в «Моих пациентах», значит
 * пациент его подтвердил (или писал другой врач), и список пациентов
 * перечитывается тем же hdClinicianLoadPatients.
 */
let __hdCabinetRequests=null;
let __hdCabinetRequestsLoading=false;
let __hdCabinetRequestsError='';
let __hdCabinetRequestsStatus=0;
let __hdCabinetRequestsFocusAt=0;

function hdClinicianRequestsCount(){
    return Array.isArray(__hdCabinetRequests)?__hdCabinetRequests.length:0;
}
/* Запрос уже отправлен: строка добавления показывает «Запрос отправлен». */
function hdClinicianRequestPending(patientId){
    const key=String(patientId||'');
    if(!key||!Array.isArray(__hdCabinetRequests))return false;
    return __hdCabinetRequests.some(item=>String(item&&item.patientId||'')===key);
}
/* Имя в «Запросах» — ровно displayName из контракта: сервер уже собрал «Имя
   Фамилия», а если их нет — оставил почту, чтобы врач помнил, кого пригласил.
   Это не карточка пациента: медицинских данных здесь нет. */
function hdClinicianRequestName(item){
    const raw=String(item&&item.displayName||'').replace(/\s+/g,' ').trim();
    return raw||hdPatientDisplayName(item);
}
/* Дата запроса: полная дата и время, как у прохождений. */
function hdClinicianRequestMoment(item){
    const iso=item&&item.requestedAt?String(item.requestedAt):'';
    if(!iso)return 'Дата не указана';
    const label=hdSurveyDateLabel(iso);
    return label||hdClinicianMoment({date:iso.slice(0,10)});
}
async function hdClinicianLoadRequests(){
    if(!hdServerSession())return;
    if(__hdCabinetRequestsLoading)return;
    __hdCabinetRequestsLoading=true;
    const result=await hdApiRequest('GET','/api/clinician/patients/requests');
    __hdCabinetRequestsLoading=false;
    if(result.status===401)return;
    if(!result.ok){
        __hdCabinetRequestsError=hdClinicianErrorText(result);
        __hdCabinetRequestsStatus=result.offline?0:(Number(result.status)||0);
        hdClinicianRenderRequests();
        return;
    }
    const previous=Array.isArray(__hdCabinetRequests)?__hdCabinetRequests:[];
    __hdCabinetRequests=Array.isArray(result.payload)?result.payload:[];
    __hdCabinetRequestsError='';
    __hdCabinetRequestsStatus=0;
    hdClinicianRenderRequests();
    /* Запрос исчез, но пациента ещё нет в списке — его подтвердили.
       Перечитываем «Мои пациенты»; повторный GET не зацикливается: новый
       список запросов уже не содержит этот patientId. */
    const vanished=previous.some(item=>item&&item.patientId
        &&!__hdCabinetRequests.some(next=>String(next&&next.patientId||'')===String(item.patientId||'')));
    if(vanished&&!__hdCabinetPatientsLoading)hdClinicianLoadPatients(true);
}
/* Обновление по возвращении в окно: подтверждение делает пациент в приложении,
   поэтому ждать F5 врачу не нужно. Троттлинг — 8 секунд, чтобы переключение
   вкладок не сыпало запросами. */
function hdClinicianRequestsFocusRefresh(){
    if(!document.body||document.body.dataset.page!=='analytics')return;
    if(!hdServerSession())return;
    const now=Date.now();
    if(now-__hdCabinetRequestsFocusAt<8000)return;
    __hdCabinetRequestsFocusAt=now;
    hdClinicianLoadRequests();
}
/* Бейджи и блоки: «Запросы N» в сайдбаре, блок на «Пациентах», баннер на
   «Главной». Отрисовка одна на все три места — данные одни и те же. */
function hdClinicianRenderRequests(){
    const count=hdClinicianRequestsCount();
    const error=String(__hdCabinetRequestsError||'');

    const badge=document.getElementById('hdNavRequestsBadge');
    if(badge){
        if(count>0){
            badge.textContent=String(count);
            badge.removeAttribute('hidden');
        }else{
            badge.textContent='';
            badge.setAttribute('hidden','');
        }
    }
    const counter=document.getElementById('hdCabinetRequestsCount');
    if(counter)counter.textContent=String(count);

    const panel=document.getElementById('hdCabinetRequests');
    if(panel){
        const visible=!!error||count>0||__hdCabinetRequestsLoading;
        if(visible)panel.removeAttribute('hidden');
        else panel.setAttribute('hidden','');
    }
    const list=document.getElementById('hdCabinetRequestsList');
    if(list){
        list.innerHTML='';
        if(error){
            const box=document.createElement('div');
            box.className='hd-cab-requests-empty';
            box.innerHTML='<b>'+escapeHtml(error)+'</b><p>'
                +escapeHtml(hdClinicianStatusHint(__hdCabinetRequestsStatus))+'</p>'
                +'<button class="hd-cabinet-empty-reset" data-hd-requests-retry type="button">'
                +escapeHtml(hdT('Повторить'))+'</button>';
            list.appendChild(box);
            const retry=box.querySelector('[data-hd-requests-retry]');
            if(retry)retry.addEventListener('click',()=>hdClinicianLoadRequests());
        }else if(__hdCabinetRequests===null){
            list.innerHTML='<p class="hd-cab-loading">Загружаем запросы…</p>';
        }else if(!count){
            list.innerHTML='<p class="hd-cab-requests-empty-note">Нет запросов, ожидающих подтверждения.</p>';
        }else{
            __hdCabinetRequests.forEach(item=>list.appendChild(hdClinicianRequestRow(item)));
        }
    }

    const banner=document.getElementById('hdHomeRequests');
    if(banner){
        if(count>0&&hdServerSession())banner.removeAttribute('hidden');
        else banner.setAttribute('hidden','');
    }
    hdClinicianSetText('hdHomeRequestsCount',String(count));
    const bannerText=document.getElementById('hdHomeRequestsText');
    if(bannerText){
        const names=(__hdCabinetRequests||[])
            .map(item=>hdClinicianRequestName(item))
            .filter(Boolean);
        const head=names.slice(0,2).join(', ');
        const rest=names.length>2?(' и ещё '+names.length-2):'';
        bannerText.textContent=names.length
            ?('Ожидают подтверждения: '+head+rest)
            :'Ожидают подтверждения';
    }
}
function hdClinicianRequestRow(item){
    const name=hdClinicianRequestName(item);
    const moment=hdClinicianRequestMoment(item);
    const row=document.createElement('article');
    row.className='hd-cab-request-row';
    row.dataset.patientId=String(item&&item.patientId||'');
    row.innerHTML='<span aria-hidden="true" class="hd-cab-request-avatar">'
        +escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<span class="hd-cab-request-copy"><b data-hd-i18n-skip>'+escapeHtml(name)+'</b>'
        +'<small>Запрос отправлен '+escapeHtml(moment)+'</small></span>'
        +'<span class="hd-cab-request-status">Ожидает подтверждения</span>'
        +'<button class="hd-cab-request-cancel" data-hd-request-cancel type="button"'
        +' aria-label="Отменить запрос пациенту '+escapeHtml(name)+'">Отменить запрос</button>';
    const cancel=row.querySelector('[data-hd-request-cancel]');
    if(cancel)cancel.addEventListener('click',()=>hdClinicianCancelRequest(item,cancel));
    return row;
}
/* «Отменить запрос»: DELETE .../{id}/mine снимает связь пары, в том числе
   ожидающую. Данные пациента не трогаются — он просто перестаёт видеть
   приглашение. Отдельного «decline» у врача нет: отказаться может пациент. */
async function hdClinicianCancelRequest(item,button){
    const patientId=String(item&&item.patientId||'');
    if(!patientId)return;
    const name=hdClinicianRequestName(item);
    const question=hdLang()==='en'
        ?('Cancel the request to'+(name?' '+name:' the patient')+'?\n\n'
            +'The invitation disappears from the patient app. Survey data is not affected.')
        :('Отменить запрос'+(name?' пациенту «'+name+'»':'')+'?\n\n'
            +'Приглашение исчезнет из приложения пациента. Прохождения и ответы не затрагиваются.');
    if(typeof confirm==='function'&&!confirm(question))return;
    if(button){button.disabled=true;button.setAttribute('aria-busy','true')}
    const result=await hdApiRequest('DELETE','/api/clinician/patients/'
        +encodeURIComponent(patientId)+'/mine');
    if(result.status===401)return;
    if(!result.ok){
        if(button){button.disabled=false;button.removeAttribute('aria-busy')}
        hdToast(hdClinicianActionMessage(result,'Запрос не найден — обновите список.'));
        if(result.status===404)hdClinicianLoadRequests();
        return;
    }
    __hdCabinetRequests=(Array.isArray(__hdCabinetRequests)?__hdCabinetRequests:[])
        .filter(entry=>String(entry&&entry.patientId||'')!==patientId);
    /* Лента событий изменилась — кэши «Истории» и «Новостей» устарели. */
    __hdHistoryRemoved=null;
    __hdHistoryEvents=null;
    if(typeof __hdHomeEvents!=='undefined')__hdHomeEvents=null;
    hdClinicianRenderRequests();
    hdToast(hdLang()==='en'
        ?'Request'+(name?' to '+name:'')+' cancelled'
        :'Запрос'+(name?' пациенту «'+name+'»':'')+' отменён');
}

/* ── v186: фильтры списка пациентов ────────────────────────────── */
/*
 * Фильтры клиентские: запрос один (GET /api/clinician/patients), а период,
 * статус последнего прохождения и опрос считаются по уже загруженным строкам.
 * Счётчики KPI поэтому остаются по всей базе, а не по отфильтрованному списку.
 */
const HD_CABINET_PROGRESS_CODES=['active','partial','abandoned'];

function hdClinicianFilterValues(){
    const value=id=>{const el=document.getElementById(id);return el?el.value:'all'};
    return {period:value('hdFilterPeriod'),status:value('hdFilterStatus'),survey:value('hdFilterSurvey')};
}
function hdClinicianFiltersChanged(){hdClinicianRenderPatients()}
function hdClinicianResetFilters(clearSearch){
    ['hdFilterPeriod','hdFilterStatus','hdFilterSurvey'].forEach(id=>{
        const el=document.getElementById(id);
        if(el)el.value='all';
    });
    if(clearSearch){
        const input=document.getElementById('clientSearch');
        if(input)input.value='';
    }
    hdClinicianRenderPatients();
}
/* «Обновить» — перечитать пациентов с сервера; в демо-режиме — заново
   показать честное пустое состояние (демо-строк нет).
   v228: новости и график главной перечитываются вместе с пациентами. */
function hdCabinetRefresh(){
    if(typeof hdServerSession==='function'&&hdServerSession()){
        __hdHomeEvents=null;
        hdClinicianLoadPatients(true);
        return;
    }
    renderAnalyticsClients();
}
/* Список опросов фильтра — уникальные названия последнего прохождения. */
function hdClinicianSyncSurveyFilter(all){
    const select=document.getElementById('hdFilterSurvey');
    if(!select)return;
    const current=select.value||'all';
    const titles=[];
    (Array.isArray(all)?all:[]).forEach(item=>{
        const title=String(item&&item.lastSurveyTitle||'').trim();
        if(title&&titles.indexOf(title)<0)titles.push(title);
    });
    titles.sort((a,b)=>a.localeCompare(b,'ru'));
    const option=(value,label)=>{
        const el=document.createElement('option');
        el.value=value;
        el.textContent=label;
        return el;
    };
    select.innerHTML='';
    select.appendChild(option('all','Все опросы'));
    titles.forEach(title=>select.appendChild(option(title,title)));
    select.value=titles.indexOf(current)>=0?current:'all';
    /* v245: рядом с фильтром появляется кнопка «Описание опроса» — её состояние
       зависит только от выбранного значения. */
    if(typeof hdCabinetSyncSurveyFilterInfo==='function')hdCabinetSyncSurveyFilterInfo();
}
/* Пустое состояние фильтров: «Ничего не найдено» + сброс (с поиском). */
function hdClinicianFilterEmptyState(){
    return '<div class="analytics-empty-search"><span>⌕</span><strong>Ничего не найдено</strong>'
        +'<p>Измените запрос, период или статус последнего прохождения.</p>'
        +'<button class="hd-cabinet-empty-reset" onclick="hdClinicianResetFilters(true)" type="button">Сбросить фильтры</button></div>';
}

function hdClinicianRenderPatients(){
    /* 401 уже очистил сессию, но ошибку всё равно нужно показать: иначе список
       останется на «Загружаем пациентов…» до перехода на вход. */
    const server=typeof hdServerSession==='function'&&hdServerSession();
    if(!server&&!__hdCabinetPatientsError)return;
    const list=document.getElementById('analyticsClientList');
    if(!list)return;
    hdClinicianPrepareScreen();

    const all=Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[];

    if(__hdCabinetPatientsError){
        hdClinicianSummaryUnavailable();
        hdCabinetRenderActive();
        list.innerHTML=hdClinicianEmptyState(__hdCabinetPatientsError,hdClinicianErrorHint());
        return;
    }
    if(__hdCabinetPatients===null&&!__hdCabinetPatientsLoading){
        hdClinicianLoadPatients();
        return;
    }

    hdClinicianUpdateSummary(all);
    hdClinicianSyncSurveyFilter(all);
    hdCabinetRenderActive();

    const query=(document.getElementById('clientSearch')?.value||'').trim().toLowerCase();
    const filters=hdClinicianFilterValues();
    const now=Date.now();

    if(!all.length){
        /* v225: список показывает только «моих» пациентов. Пусто — не «данных
           нет», а «вы ещё никого не добавили»: предлагаем добавить сразу. */
        list.innerHTML='<div class="analytics-empty-search"><span>⌕</span>'
            +'<strong>'+escapeHtml(HD_CABINET_EMPTY_PATIENTS)+'</strong>'
            +'<p>'+escapeHtml('Добавьте пациента кнопкой «Добавить пациента» — он появится в списке и в статистике.')+'</p>'
            +'<button class="hd-cabinet-empty-reset" onclick="hdClinicianAddPatientOpen()" type="button">'
            +escapeHtml(hdT('Добавить пациента'))+'</button></div>';
        return;
    }

    const filtered=all.filter(item=>{
        if(query){
            /* v286: ищем по имени (без почты в качестве имени) и по почте отдельно. */
            const hay=[hdPatientNameFromItem(item),item.displayName,item.email,item.patientId,item.lastSurveyTitle].join(' ').toLowerCase();
            if(hay.indexOf(query)<0)return false;
        }
        return hdClinicianMatchesFilters(item,filters,now);
    });

    if(!filtered.length){
        list.innerHTML=hdClinicianFilterEmptyState();
        return;
    }

    list.innerHTML='';
    filtered.forEach(item=>list.appendChild(hdClinicianPatientRow(item)));
}

/* Класс статуса для пилюли списка и карточки: done / progress / abandoned / none. */
function hdCabinetStatusClass(code){
    const value=String(code||'').toLowerCase();
    if(value==='completed')return 'is-done';
    if(value==='abandoned')return 'is-abandoned';
    if(!value)return 'is-none';
    return 'is-progress';
}
function hdCabinetStatusPill(code,label){
    return '<span class="hd-cab-pill '+hdCabinetStatusClass(code)+'">'+escapeHtml(label)+'</span>';
}
/* Правая панель «Активные опросы»: группировка последних прохождений по
   названию. Только существующие поля lastSurveyTitle/lastSurveyStatusCode,
   без вымышленных значений; пусто — аккуратное пустое состояние. */
function hdCabinetRenderActive(){
    const box=document.getElementById('hdCabinetActiveList');
    if(!box)return;
    if(__hdCabinetPatientsError){
        box.innerHTML='<p class="hd-cab-empty">Данные о прохождениях не загружены.</p>';
        return;
    }
    const server=typeof hdServerSession==='function'&&hdServerSession();
    if(!server){
        box.innerHTML='<p class="hd-cab-empty">Активные опросы появятся после входа через сервер.</p>';
        return;
    }
    const all=Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[];
    const groups=[];
    all.forEach(patient=>{
        const title=String(patient&&patient.lastSurveyTitle||'').trim();
        if(!title)return;
        let group=groups.find(item=>item.title===title);
        if(!group){group={title,patients:0,completed:0};groups.push(group)}
        group.patients++;
        if(String(patient.lastSurveyStatusCode||'').toLowerCase()==='completed')group.completed++;
    });
    if(!groups.length){
        box.innerHTML='<p class="hd-cab-empty">'
            +escapeHtml(__hdCabinetPatientsError?'Данные о прохождениях не загружены.':'Пока нет пациентов с прохождениями.')
            +'</p>';
        return;
    }
    groups.sort((a,b)=>b.patients-a.patients||a.title.localeCompare(b.title,'ru'));
    box.innerHTML='';
    groups.slice(0,6).forEach(group=>{
        const percent=hdClinicianPercent(group.completed,group.patients);
        const item=document.createElement('div');
        item.className='hd-cab-active-item';
        item.innerHTML='<div class="hd-cab-active-item-head">'
            +'<b title="'+escapeHtml(group.title)+'">'+escapeHtml(group.title)+'</b>'
            +'<span>'+group.patients+' '+plural(group.patients,'пациент','пациента','пациентов')+'</span></div>'
            +'<div class="hd-cab-active-bar"><u style="width:'+percent+'%"></u></div>'
            +'<div class="hd-cab-active-meta">'+(hdLang()==='en'
                ?'Completed '+group.completed+' of '+group.patients+' recent passages'
                :'Завершено '+group.completed+' из '+group.patients+' последних прохождений')+'</div>';
        box.appendChild(item);
    });
}

/* ── v189/v191/v228: «Главная» — общая аналитика врача ───────────────
   KPI и график строятся из данных, которые уже загружены для «Пациентов»
   (GET /api/clinician/patients). Новости и график завершённых прохождений
   берут одну ленту событий кабинета — GET /api/clinician/history: последние
   10 событий идут в новости, остальные — в столбики по дням.
   Правило «требует наблюдения» (незавершённое прохождение или пауза больше
   7 дней) осталось в hdCabinetHomeAttentionReason: о нём рассказывает
   «Инструкция» и карточка пациента.
   Нет серверной сессии — честные пустые состояния, без демо-строк. */
const HD_HOME_ATTENTION_DAYS=7;
function hdCabinetHomeServer(){return typeof hdServerSession==='function'&&!!hdServerSession()}
function hdCabinetHomeMoment(item){
    const value=item&&item.lastActivityAt?new Date(item.lastActivityAt).getTime():NaN;
    return isNaN(value)?0:value;
}
function hdCabinetHomeEmpty(box,title,hint){
    if(!box)return;
    box.innerHTML='<p class="hd-cab-empty"><b>'+escapeHtml(title)+'</b>'
        +(hint?'<span>'+escapeHtml(hint)+'</span>':'')+'</p>';
}
/* Причина попадания в очередь внимания; null — пациент в норме.
   Правило v191: незавершённое прохождение или пауза больше 7 дней. */
function hdCabinetHomeAttentionReason(item,now){
    const code=String(item&&item.lastSurveyStatusCode||'').toLowerCase();
    const total=Number(item&&item.total)||0;
    if(!code){
        return total
            ?{kind:'unknown',label:'статус последнего прохождения неизвестен'}
            :{kind:'empty',label:'нет прохождений'};
    }
    if(code!=='completed')return {kind:'progress',label:'последнее прохождение не завершено'};
    const stamp=hdCabinetHomeMoment(item);
    if(!stamp)return {kind:'stale',label:'нет активности больше 7 дней'};
    if(now-stamp>HD_HOME_ATTENTION_DAYS*24*60*60*1000)return {kind:'stale',label:'нет активности больше 7 дней'};
    return null;
}
function hdCabinetHomeRow(patient,options){
    const opts=options||{};
    const name=hdPatientDisplayName(patient);
    const title=String(patient&&patient.lastSurveyTitle||'').trim()||hdT('Прохождение без названия');
    const code=String(patient&&patient.lastSurveyStatusCode||'').toLowerCase();
    const total=Number(patient&&patient.total)||0;
    /* Старый backend без статуса: не выдаём «нет прохождений», если они есть. */
    const statusLabel=code?hdClinicianStatusLabel(code):hdT(total?'Статус неизвестен':'Нет прохождений');
    const moment=patient&&patient.lastActivityAt?hdSurveyDateLabel(patient.lastActivityAt):'';
    const reason=String(opts.reason||'');
    const row=document.createElement('button');
    row.type='button';
    row.className='hd-cab-home-row'+(reason?' hd-cab-home-row-attention':'');
    row.title=hdT('Открыть карточку: ')+name;
    row.setAttribute('aria-label',hdLang()==='en'
        ?'Patient '+name+'. '+title+(moment?', '+moment:'')+'. Status: '+statusLabel
            +(reason?'. '+reason:'')+'. Open the card'
        :'Пациент '+name+'. '+title+(moment?', '+moment:'')+'. Статус: '+statusLabel
            +(reason?'. '+reason:'')+'. Открыть карточку');
    row.innerHTML='<span aria-hidden="true" class="hd-cab-home-row-avatar">'+escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<span class="hd-cab-home-row-copy"><b>'+escapeHtml(name)+'</b><small class="hd-cab-home-row-survey">'
        +escapeHtml(title)+'</small>'
        +(reason?'<small class="hd-cab-home-row-reason">'+escapeHtml(reason)+'</small>':'')+'</span>'
        +'<span class="hd-cab-home-row-side">'+hdCabinetStatusPill(code,statusLabel)
        +(moment?'<em>'+escapeHtml(moment)+'</em>':'')+'</span>';
    row.addEventListener('click',()=>hdClinicianOpenPatient(patient,row));
    return row;
}
function hdCabinetRenderHome(patients,options){
    const opts=options||{};
    const server=hdCabinetHomeServer();
    const all=Array.isArray(patients)?patients:[];
    const identity=typeof hdCabinetIdentity==='function'?hdCabinetIdentity():{name:''};
    const nameEl=document.getElementById('hdHomeName');
    if(nameEl&&identity.name)nameEl.textContent=identity.name;
    const statusEl=document.getElementById('hdHomeStatus');

    /* v228: под приветствием — короткая нейтральная подпись, а не отчёт:
       цифры живут в KPI-карточках ниже, а не в строке-предложении. */
    if(statusEl){
        if(opts.error)statusEl.textContent='Данные кабинета сейчас недоступны.';
        else if(!server)statusEl.textContent='Демонстрационный режим: данные пациентов появятся после входа через сервер.';
        else if(opts.loading&&!all.length)statusEl.textContent='Загружаем данные кабинета…';
        else if(!all.length)statusEl.textContent='В «Моих пациентах» пока никого нет — добавьте пациента кнопкой «Добавить пациента».';
        else if(hdLang()==='en')statusEl.textContent='My patients: '+all.length;
        else statusEl.textContent='Мои пациенты: '+all.length;
    }

    hdHomeKpiRender(all,{error:String(opts.error||'')});

    /* Новости и график питаются одной лентой событий кабинета. */
    if(!server||opts.error){
        hdHomeNewsRender();
        hdHomeChartRender();
        return;
    }
    if(__hdHomeEvents===null&&!__hdHomeEventsLoading)hdHomeEventsLoad(false);
    hdHomeNewsRender();
    hdHomeChartRender();
}

/* ── v228: KPI, новости и график главной ─────────────────────────────
 * Один запрос ленты (/api/clinician/history) закрывает два блока: новости
 * (последние 10 событий) и столбики завершённых прохождений по дням. KPI
 * считаются по уже загруженным пациентам и не делают своих запросов.
 * v243: новости — только «платформенные» события о людях и наблюдении
 * (HD_HOME_NEWS_TYPES); прохождения и заметки остаются в данных, но в ленту
 * не попадают. Фильтр клиентский: сервер отдаёт ту же самую ленту, запрос
 * остаётся один — GET /api/clinician/history?limit=200. */
const HD_HOME_HISTORY_LIMIT=200;
const HD_HOME_NEWS_LIMIT=10;
/* Белый список новостей: добавление, возврат, уход пациента и отмена опроса.
   survey_completed — источник графика прохождений, note_added — данные
   карточки пациента; в новостях их нет. */
const HD_HOME_NEWS_TYPES=['patient_added','patient_restored','patient_removed','survey_removed'];
function hdHomeNewsEventVisible(event){
    return HD_HOME_NEWS_TYPES.indexOf(String(event&&event.type||''))>=0;
}
let __hdHomeEvents=null;
let __hdHomeEventsLoading=false;
let __hdHomeEventsError='';
let __hdHomeChartDays=7;

function hdHomeKpiRender(patients,options){
    const opts=options||{};
    const all=Array.isArray(patients)?patients:[];
    const passages=all.reduce((sum,item)=>sum+(Number(item&&item.total)||0),0);
    const completed=all.reduce((sum,item)=>sum+(Number(item&&item.completed)||0),0);
    const percent=hdClinicianPercent(completed,passages);
    /* Активный опрос — тот, что стоит в последнем прохождении пациента:
       то же правило группировки, что в панели «Активные опросы». */
    const surveys=[];
    all.forEach(item=>{
        const title=String(item&&item.lastSurveyTitle||'').trim();
        if(title&&surveys.indexOf(title)<0)surveys.push(title);
    });
    if(opts.error){
        /* Ошибка — «—», а не нули: ноль выглядел бы как настоящие данные. */
        ['hdHomeKpiPercent','hdHomeKpiPatients','hdHomeKpiSurveys','hdHomeKpiCompleted']
            .forEach(id=>hdClinicianSetText(id,'—'));
        ['hdHomeKpiPercentHint','hdHomeKpiPatientsHint','hdHomeKpiSurveysHint','hdHomeKpiCompletedHint']
            .forEach(id=>hdClinicianSetText(id,'Данные недоступны'));
        return;
    }
    hdClinicianSetText('hdHomeKpiPercent',passages?percent+'%':'—');
    hdClinicianSetText('hdHomeKpiPercentHint',passages
        ?(hdLang()==='en'
            ?'completed '+completed+' of '+passages
            :'завершено '+completed+' из '+passages+' '+plural(passages,'прохождение','прохождения','прохождений'))
        :'Нет прохождений');
    hdClinicianSetText('hdHomeKpiPatients',all.length);
    hdClinicianSetText('hdHomeKpiPatientsHint',hdT('в моём списке'));
    hdClinicianSetText('hdHomeKpiSurveys',surveys.length);
    hdClinicianSetText('hdHomeKpiSurveysHint',hdLang()==='en'?'from the latest passages':'из последних прохождений');
    hdClinicianSetText('hdHomeKpiCompleted',completed);
    hdClinicianSetText('hdHomeKpiCompletedHint',hdT('за всё время'));
}

/* Иконки и тона строк новостей — ровно те четыре типа, что проходят фильтр
   HD_HOME_NEWS_TYPES. note_added и survey_completed здесь не нужны: заметки
   живут в карточке пациента, прохождения — в графике. */
const HD_HOME_NEWS_ICONS={
    patient_added:{cls:'is-added',svg:'<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"></path></svg>'},
    patient_removed:{cls:'is-removed',svg:'<svg viewBox="0 0 24 24"><path d="M5 12h14"></path></svg>'},
    patient_restored:{cls:'is-restored',svg:'<svg viewBox="0 0 24 24"><path d="M9 4.6 4 9.6l5 5"></path><path d="M4 9.6h8.6a5.6 5.6 0 0 1 0 11.2H10"></path></svg>'},
    survey_removed:{cls:'is-survey-removed',svg:'<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.4"></circle><path d="m9 9 6 6M15 9l-6 6"></path></svg>'}
};
/* Поле details приходит от сервера набором ключей по типу события;
   берём только строки, чтобы не показать «[object Object]». */
function hdHomeEventField(details,keys){
    const source=details&&typeof details==='object'?details:{};
    for(let i=0;i<keys.length;i+=1){
        const value=source[keys[i]];
        if(typeof value==='string'&&value.trim())return value.trim();
    }
    return '';
}
function hdHomeEventName(event){
    const patient=event&&event.patient||{};
    /* v286: почта в displayName — не имя (см. hdPatientNameFromItem). */
    return hdPatientNameFromItem(patient)
        ||hdHomeEventField(event&&event.details,['firstName','displayName','patientName','name'])
        ||hdT('Пациент');
}
function hdHomeEventSurvey(event){
    return hdHomeEventField(event&&event.details,['surveyTitle','templateTitle','surveyName','title'])
        ||hdT('Опрос без названия');
}
/* Новость — одна фраза без серверных склонений: врач читает её сразу.
   v243: четыре «платформенных» события — добавление, возврат, уход и отмена
   опроса. Всё остальное в новости не доходит: фильтр HD_HOME_NEWS_TYPES стоит
   до нарезки первых десяти строк. */
function hdHomeEventPhrase(event){
    const type=String(event&&event.type||'');
    const name=escapeHtml(hdHomeEventName(event));
    const survey=escapeHtml(hdHomeEventSurvey(event));
    if(hdLang()==='en'){
        if(type==='patient_removed')return 'Patient '+name+' left monitoring (removed from your patients)';
        if(type==='survey_removed')return 'Patient '+name+' cancelled the survey “'+survey+'”';
        if(type==='patient_added')return 'Patient '+name+' added to your patients';
        if(type==='patient_restored')return 'Patient '+name+' is back in your patients';
        return escapeHtml(String(event&&event.summary||'').trim())||'Cabinet event';
    }
    if(type==='patient_removed')return 'Пациент '+name+' отказался от наблюдения (удалён из ваших пациентов)';
    if(type==='survey_removed')return 'Пациент '+name+' отменил опрос «'+survey+'»';
    if(type==='patient_added')return 'Пациент '+name+' добавлен в ваши пациенты';
    if(type==='patient_restored')return 'Пациент '+name+' снова в ваших пациентах';
    return escapeHtml(String(event&&event.summary||'').trim())||'Событие кабинета';
}
function hdHomeNewsRow(event){
    const type=String(event&&event.type||'');
    const meta=HD_HOME_NEWS_ICONS[type]||{cls:'',svg:'<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3.2"></circle></svg>'};
    const day=hdHistoryDayLabel(event&&event.at);
    const time=hdHistoryTime(event&&event.at);
    const at=String(event&&event.at||'');
    const row=document.createElement('div');
    row.className='hd-home-news-row';
    row.dataset.eventType=type;
    /* Текст и дата собраны здесь на выбранном языке: словарю их не перевести. */
    row.innerHTML='<span aria-hidden="true" class="hd-home-news-icon '+(meta.cls||'')+'">'+meta.svg+'</span>'
        +'<span class="hd-home-news-copy">'
        +'<span class="hd-home-news-text" data-hd-i18n-skip>'+hdHomeEventPhrase(event)+'</span>'
        +'<time class="hd-home-news-time" data-hd-i18n-skip datetime="'+escapeAttr(at)+'">'
        +escapeHtml(String(day.label||'')+(time?' · '+time:''))+'</time></span>';
    return row;
}
function hdHomeEventsLoad(force){
    if(__hdHomeEventsLoading)return;
    if(!hdCabinetHomeServer()){
        __hdHomeEvents=null;
        __hdHomeEventsError='';
        hdHomeNewsRender();
        hdHomeChartRender();
        return;
    }
    if(!force&&Array.isArray(__hdHomeEvents))return;
    __hdHomeEventsLoading=true;
    hdHomeNewsRender();
    hdHomeChartRender();
    const done=result=>{
        __hdHomeEventsLoading=false;
        if(result.status===401){__hdHomeEvents=null;hdHomeNewsRender();hdHomeChartRender();return}
        if(!result.ok){
            __hdHomeEventsError=hdClinicianErrorText(result);
            __hdHomeEvents=null;
        }else{
            __hdHomeEventsError='';
            __hdHomeEvents=Array.isArray(result.payload)?result.payload:[];
        }
        hdHomeNewsRender();
        hdHomeChartRender();
    };
    hdApiRequest('GET','/api/clinician/history?limit='+HD_HOME_HISTORY_LIMIT)
        .then(done)
        .catch(error=>done({ok:false,offline:true,message:String(error&&error.message||'')}));
}
function hdHomeNewsRender(){
    const box=document.getElementById('hdHomeNews');
    if(!box)return;
    if(!hdCabinetHomeServer()){
        hdCabinetHomeEmpty(box,'Нет данных с сервера',
            'Новости появятся после входа под аккаунтом врача.');
        return;
    }
    if(__hdHomeEventsError){
        hdCabinetHomeEmpty(box,'Данные недоступны',
            String(__hdHomeEventsError||''));
        return;
    }
    if(__hdHomeEvents===null){
        box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем новости…')+'</p>';
        return;
    }
    /* Фильтр до нарезки: первые десять именно новостей, а не первых десять
       событий ленты, среди которых были прохождения и заметки. */
    const events=(Array.isArray(__hdHomeEvents)?__hdHomeEvents:[])
        .filter(hdHomeNewsEventVisible)
        .slice(0,HD_HOME_NEWS_LIMIT);
    if(!events.length){
        hdCabinetHomeEmpty(box,'Новостей пока нет',
            'Здесь появятся добавления пациентов в ваш список, удаления и отказы от наблюдения, отмены опросов.');
        return;
    }
    box.innerHTML='';
    events.forEach(event=>box.appendChild(hdHomeNewsRow(event)));
}
/* ── v243: «Общая аналитика» — три визуализации на одном периоде ───────
 * a) «Пациенты» — накопительно по дням: сколько пациентов было в списке на
 *    конец дня. Источник — уже загруженные пациенты (GET /clinician/patients),
 *    дополнительных запросов нет. Дата пациента: addedAt (когда врач добавил
 *    его в «мои»), иначе createdAt / firstActivityAt / startedAt /
 *    lastActivityAt — что сервер реально отдаёт. Ни одной даты — вместо
 *    выдуманной динамики карточка с текущим числом «всего в моём списке».
 * b) «Прохождения опросов» — завершённые прохождения по дням из ленты
 *    (survey_completed). В новостях их нет, но графику они служат источником.
 * c) «Доля прохождений» — completed / total по пациентам. Те же числа и та же
 *    формула, что в KPI hdHomeKpiPercent, поэтому проценты сходятся всегда.
 * Период графиков один на все три: его даёт __hdHomeChartDays.
 * v293: периодов стало три — 7 дней, 30 дней и «Всё время». «Всё время» считает
 * от самой ранней даты, которая есть в уже загруженных данных (пациенты и лента
 * прохождений), до сегодня: до двух месяцев — по дням, до двух лет — по месяцам,
 * дальше — по годам. Подпись, легенда и aria-описания берут слово «за всё время»
 * из hdHomeChartRangeLabel, поэтому ни один график не обещает «N дней», когда
 * выбран весь период. Нет ни одной даты — не пустой экран и не NaN: одна
 * корзина текущего месяца и честные нули. */
const HD_HOME_DAY_MS=24*60*60*1000;
const HD_HOME_MONTHS_SHORT_RU=['янв','фев','мар','апр','май','июн','июл','авг','сен','окт','ноя','дек'];
const HD_HOME_MONTHS_SHORT_EN=['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
/* Период графиков: 7, 30 или 'all'. Кнопки — те же чипы, что в настройках,
   и переключают сразу все три карточки. */
function hdHomeChartRange(days){
    const all=String(days)==='all';
    __hdHomeChartDays=all?'all':(Number(days)===30?30:7);
    Array.prototype.forEach.call(document.querySelectorAll('[data-hd-home-chart-range]'),button=>{
        const value=String(button.getAttribute('data-hd-home-chart-range')||'');
        const active=all?value==='all':(value!=='all'&&Number(value)===__hdHomeChartDays);
        button.classList.toggle('active',active);
        button.setAttribute('aria-pressed',active?'true':'false');
    });
    hdHomeChartRender();
}
/* Слово периода для подписей: «за 7 дней» / «за 30 дней» / «за всё время».
   Один и тот же оборот идёт в подпись карточки и в aria-описание, поэтому
   «Завершено за всё время: 12» и «…накопительно, за всё время, всего 5».
   В английском — «7 days» / «30 days» / «all time» без предлога. */
function hdHomeChartRangeLabel(range,english){
    const all=String(range)==='all';
    const days=Number(range)===30?30:7;
    if(english)return all?'all time':hdT(days+' дней');
    return all?'за всё время':'за '+days+' '+plural(days,'день','дня','дней');
}
function hdHomeChartDayLabel(date){
    const day=String(date.getDate()).padStart(2,'0');
    const month=String(date.getMonth()+1).padStart(2,'0');
    return day+'.'+month;
}
function hdHomeChartMonthLabel(date,english){
    const names=english?HD_HOME_MONTHS_SHORT_EN:HD_HOME_MONTHS_SHORT_RU;
    return names[date.getMonth()]+' '+String(date.getFullYear()).slice(2);
}
/* Сетка дней для всех графиков главной: ровно `days` корзин, последняя —
   сегодня. Ключ корзины — местная полночь (hdHistoryDayStart), как в ленте.
   v293: у корзины появились конец диапазона (end, не включительно) и готовая
   подпись (label) — по ним строятся и дневные, и месячные, и годовые корзины. */
function hdHomeChartDayGrid(days){
    const today=new Date();
    const grid=[];
    for(let i=days-1;i>=0;i-=1){
        const date=new Date(today.getFullYear(),today.getMonth(),today.getDate()-i);
        const start=Number(hdHistoryDayStart(date));
        grid.push({date,start,end:start+HD_HOME_DAY_MS,count:0,label:hdHomeChartDayLabel(date)});
    }
    return grid;
}
/* Самая ранняя дата в данных «Главной»: прохождения из ленты и пациенты.
   null — ни одной даты, тогда «Всё время» рисует одну корзину текущего месяца. */
function hdHomeChartAllStart(){
    let min=0;
    const consider=stamp=>{
        if(!stamp||!isFinite(stamp))return;
        if(!min||stamp<min)min=stamp;
    };
    (Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[]).forEach(patient=>consider(hdHomePatientMoment(patient)));
    (Array.isArray(__hdHomeEvents)?__hdHomeEvents:[]).forEach(event=>{
        if(String(event&&event.type||'')!=='survey_completed')return;
        const time=event&&event.at?new Date(event.at).getTime():0;
        consider(time);
    });
    return min||0;
}
/* Корзины «Всё время»: шаг выбирается по длине периода, чтобы столбики
   оставались читаемыми — дни, месяцы или годы. */
function hdHomeChartAllGrid(){
    const now=new Date();
    const todayStart=Number(hdHistoryDayStart(now));
    const start=hdHomeChartAllStart();
    if(!start){
        const first=new Date(now.getFullYear(),now.getMonth(),1);
        const next=new Date(now.getFullYear(),now.getMonth()+1,1);
        return [{
            date:first,start:Number(hdHistoryDayStart(first)),end:Number(hdHistoryDayStart(next)),count:0,
            label:hdHomeChartMonthLabel(first,false)
        }];
    }
    const firstDate=new Date(start);
    const spanDays=Math.floor((todayStart-Number(hdHistoryDayStart(firstDate)))/HD_HOME_DAY_MS)+1;
    if(spanDays<=62)return hdHomeChartDayGrid(Math.max(spanDays,1));
    const grid=[];
    if(spanDays<=760){
        let year=firstDate.getFullYear(),month=firstDate.getMonth();
        for(;;){
            const from=new Date(year,month,1);
            const next=new Date(year,month+1,1);
            if(Number(hdHistoryDayStart(from))>todayStart)break;
            grid.push({
                date:from,start:Number(hdHistoryDayStart(from)),end:Number(hdHistoryDayStart(next)),count:0,
                label:hdHomeChartMonthLabel(from,false)
            });
            if(year===now.getFullYear()&&month===now.getMonth())break;
            year=next.getFullYear();month=next.getMonth();
        }
        return grid;
    }
    for(let year=firstDate.getFullYear();year<=now.getFullYear();year+=1){
        const from=new Date(year,0,1);
        const next=new Date(year+1,0,1);
        grid.push({
            date:from,start:Number(hdHistoryDayStart(from)),end:Number(hdHistoryDayStart(next)),count:0,
            label:String(year)
        });
    }
    return grid;
}
/* Корзины выбранного периода: число дней или 'all'. */
function hdHomeChartGrid(range){
    return String(range)==='all'?hdHomeChartAllGrid():hdHomeChartDayGrid(Number(range)===30?30:7);
}
/* Корзина для момента времени: диапазон [start,end) ищем двоичным поиском,
   потому что «Всё время» по дням может дать несколько сотен корзин. */
function hdHomeChartBucketFor(buckets,stamp){
    let low=0,high=buckets.length-1;
    while(low<=high){
        const middle=(low+high)>>1;
        const bucket=buckets[middle];
        if(stamp<bucket.start)high=middle-1;
        else if(stamp>=bucket.end)low=middle+1;
        else return bucket;
    }
    return null;
}
/* Прохождения по корзинам: счёт идёт по дате события survey_completed. */
function hdHomeChartBuckets(range){
    const buckets=hdHomeChartGrid(range);
    if(!buckets.length)return buckets;
    (Array.isArray(__hdHomeEvents)?__hdHomeEvents:[]).forEach(event=>{
        if(String(event&&event.type||'')!=='survey_completed')return;
        const date=event&&event.at?new Date(event.at):null;
        if(!date||isNaN(date.getTime()))return;
        const bucket=hdHomeChartBucketFor(buckets,date.getTime());
        if(bucket)bucket.count+=1;
    });
    return buckets;
}
/* Дата пациента для накопительного графика. addedAt точнее всех: это момент,
   когда врач добавил пациента в «мои». Остальные поля — синонимы из ответов
   сервера; нет ни одного — 0, и график заменяется карточкой с числом. */
function hdHomePatientMoment(patient){
    const fields=['addedAt','createdAt','firstActivityAt','startedAt','lastActivityAt'];
    for(let i=0;i<fields.length;i+=1){
        const raw=patient&&patient[fields[i]];
        if(!raw)continue;
        const stamp=new Date(raw).getTime();
        if(!isNaN(stamp))return stamp;
    }
    return 0;
}
/* Накопительный ряд «Пациенты»: на конец каждого дня (или месяца, если выбран
   весь период) — сколько пациентов было в списке.
   v285: пациенты без даты больше не выбрасываются из ряда и не превращают
   карточку в одну цифру. Они уже в списке, поэтому считаются как
   присутствовавшие с начала периода — тогда последняя точка совпадает с числом
   из KPI, а линия остаётся линией. Сколько таких пациентов — сказано в подписи
   над графиком, выдуманных дат нет.
   v293: шаг корзин задаёт hdHomeChartGrid(range), поэтому «Всё время» работает
   теми же правилами, что 7 и 30 дней. */
function hdHomePatientBuckets(patients,range){
    const list=Array.isArray(patients)?patients:[];
    const stamps=[];
    let undated=0;
    list.forEach(patient=>{
        const stamp=hdHomePatientMoment(patient);
        if(stamp)stamps.push(stamp);else undated+=1;
    });
    stamps.sort((a,b)=>a-b);
    const buckets=hdHomeChartGrid(range);
    buckets.forEach(bucket=>{
        const end=bucket.end;
        let dated=0;
        for(let i=0;i<stamps.length;i+=1){
            if(stamps[i]<end)dated+=1;
        }
        bucket.count=dated+undated;
    });
    const firstStart=buckets.length?buckets[0].start:0;
    const added=stamps.reduce((sum,stamp)=>stamp>=firstStart?sum+1:sum,0);
    return {buckets,dated:stamps.length,undated,added,total:list.length};
}
/* Подпись под/над графиком: одна и та же типографика в трёх карточках. */
function hdHomeChartCaption(text){
    const head=document.createElement('p');
    head.className='hd-home-chart-total';
    head.setAttribute('data-hd-i18n-skip','');
    head.textContent=String(text);
    return head;
}
/* Столбики по дням — одна геометрия для обоих графиков: дорожка, высота в
   процентах от максимума ряда, подпись корзины (7 корзин — все, больше —
   каждая пятая и последняя). Текст для aria/title собирает вызывающий: числа в
   словарь не попадают. Высота дорожки фиксирована CSS, поэтому перерисовка не
   меняет габариты карточки.
   v293: подпись берётся из корзины (bucket.label) — у «Всего времени» это
   месяц или год, а не день. */
function hdHomeChartBars(buckets,options){
    const opts=options||{};
    const span=buckets.length;
    const max=buckets.reduce((top,bucket)=>Math.max(top,Number(bucket.count)||0),0)||1;
    const bars=document.createElement('div');
    bars.className='hd-home-chart-bars'+(span>10?' is-dense':'');
    bars.setAttribute('role','group');
    if(opts.ariaLabel)bars.setAttribute('aria-label',String(opts.ariaLabel));
    buckets.forEach((bucket,index)=>{
        const label=String(bucket.label||hdHomeChartDayLabel(bucket.date));
        const count=Number(bucket.count)||0;
        const height=count?Math.max(Math.round(count/max*100),8):0;
        const showLabel=span===7||index%5===0||index===span-1;
        const text=typeof opts.label==='function'?String(opts.label(label,count)):label+': '+count;
        const bar=document.createElement('div');
        bar.className='hd-home-chart-bar';
        bar.setAttribute('role','img');
        bar.setAttribute('aria-label',text);
        bar.title=text;
        bar.innerHTML='<span class="hd-home-chart-track"><u style="height:'+height+'%"></u></span>'
            +'<small'+(showLabel?'':' aria-hidden="true"')+'>'+(showLabel?escapeHtml(label):'&nbsp;')+'</small>';
        bars.appendChild(bar);
    });
    return bars;
}
/* Ошибка одного источника не обнуляет два других: каждая карточка показывает
   «—» и своё пояснение, а не нули. Разметка — общая hdCabinetHomeEmpty. */
function hdHomeChartLoading(box){
    if(!box)return;
    box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем данные…')+'</p>';
}
/* ── v285: линия «Пациенты» ────────────────────────────────────────────────
 * Накопительная динамика списка рисуется SVG-линией с областью под ней:
 *   • геометрия считается в процентах (viewBox 0 0 100 100 +
 *     preserveAspectRatio="none"), поэтому график тянется по ширине карточки
 *     без ResizeObserver и без пересчёта при переключении 7↔30 дней;
 *   • толщина линий не зависит от растяжения — vector-effect:non-scaling-stroke;
 *   • подписи шкалы (слева) и дней (снизу) — HTML-слой над/под SVG, как в
 *     «Динамике» карточки пациента: текст внутри растянутого viewBox искажался
 *     бы. Точки — тоже HTML, поэтому подсказка позиционируется теми же
 *     процентами, что и линия;
 *   • подсказка при наведении одна на весь график: ближайший день ищется по
 *     доле ширины, попадать точно в точку не нужно (это важно на 390 px и на
 *     тач-экранах, где pointermove приходит от пальца);
 *   • доступность: группа со сводным aria-label и каждая точка с role="img"
 *     и собственным aria-label («15.11: 10 пациентов в моём списке»),
 *     у подсказки aria-hidden — она дублирует то, что уже озвучено.
 * Цвета — те же, что у столбиков и кольца аналитики (v228/v243): линия #5E866F,
 * заливка rgba(94,134,111,.14), сетка var(--hd-line); в тёмной теме —
 * #A9C9B2 / rgba(143,178,155,.16) / #31463A. */
function hdHomeTrendChart(series,range,english){
    const buckets=series.buckets;
    const span=buckets.length;
    const total=series.total;
    const top=Math.max(total,1);
    const points=buckets.map((bucket,index)=>{
        const value=Number(bucket.count)||0;
        return {
            index,
            value,
            label:String(bucket.label||hdHomeChartDayLabel(bucket.date)),
            x:span>1?index/(span-1)*100:50,
            y:100-value/top*100
        };
    });
    const last=points[points.length-1];
    const first=points[0];
    const line=points.map((point,index)=>(index?'L':'M')+point.x.toFixed(2)+' '+point.y.toFixed(2)).join(' ');
    const area=line+' L'+last.x.toFixed(2)+' 100 L'+first.x.toFixed(2)+' 100 Z';
    /* Шкала: три подписи при большом максимуме (сколько было, половина, ноль),
       две при маленьком — иначе «1/1/0» не читается. */
    const ticks=top>=4?[top,Math.round(top/2),0]:[top,0];
    const grid=ticks.map(value=>{
        const y=(100-value/top*100).toFixed(2);
        return '<line class="hd-home-trend-grid" x1="0" y1="'+y+'" x2="100" y2="'+y
            +'" vector-effect="non-scaling-stroke"></line>';
    }).join('');
    const scale=ticks.map(value=>'<span class="hd-home-trend-scale-tick" style="top:'
        +(100-value/top*100).toFixed(2)+'%">'+value+'</span>').join('');
    const pointText=point=>point.label+': '+point.value+' '
        +(english
            ?(point.value===1?'patient in my list':'patients in my list')
            :plural(point.value,'пациент','пациента','пациентов')+' в моём списке');
    const dots=points.map(point=>'<span class="hd-home-trend-dot" style="left:'
        +point.x.toFixed(2)+'%;top:'+point.y.toFixed(2)+'%" role="img" aria-label="'
        +escapeAttr(pointText(point))+'" title="'+escapeAttr(pointText(point))+'"></span>').join('');
    /* Подписи дней: 7 точек — все, 30 — каждая пятая и последняя (как у столбиков). */
    const axis=points.map((point,index)=>{
        if(span>7&&index%5!==0&&index!==span-1)return '';
        const anchor=index===0?' is-first':(index===span-1?' is-last':'');
        return '<span class="hd-home-trend-axis-tick'+anchor+'" data-hd-i18n-skip style="left:'
            +point.x.toFixed(2)+'%">'+escapeHtml(point.label)+'</span>';
    }).join('');
    const wrap=document.createElement('div');
    wrap.className='hd-home-trend'+(span>10?' is-dense':'');
    wrap.innerHTML='<div class="hd-home-trend-plot" role="group" aria-label="'
        +escapeAttr(english
            ?'Patients in my list by day, cumulative, '+hdHomeChartRangeLabel(range,true)+', '+total+' in total'
            :'Пациенты в моём списке по дням, накопительно, '+hdHomeChartRangeLabel(range,false)+', всего '+total)+'">'
        +'<div class="hd-home-trend-scale" aria-hidden="true">'+scale+'</div>'
        +'<div class="hd-home-trend-canvas">'
        +'<svg class="hd-home-trend-svg" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true" focusable="false">'
        +grid
        +'<path class="hd-home-trend-area" d="'+area+'"></path>'
        +'<path class="hd-home-trend-line" d="'+line+'" vector-effect="non-scaling-stroke"></path>'
        +'</svg>'
        +'<div class="hd-home-trend-dots">'+dots+'</div>'
        +'<div class="hd-home-trend-tip" aria-hidden="true" hidden><b data-hd-i18n-skip></b>'
        +'<span data-hd-i18n-skip></span></div>'
        +'</div>'
        +'</div>'
        +'<div class="hd-home-trend-axis" aria-hidden="true">'+axis+'</div>';
    hdHomeTrendHover(wrap,points,pointText);
    return wrap;
}
/* Подсказка к линии «Пациенты»: показывает день и накопленное число, активная
   точка увеличивается. Слушатели — на «холсте» графика (не на точках), поэтому
   работает и между точками; pointerleave/pointercancel убирают подсказку. */
function hdHomeTrendHover(wrap,points,pointText){
    const canvas=wrap.querySelector('.hd-home-trend-canvas');
    const tip=wrap.querySelector('.hd-home-trend-tip');
    const dots=wrap.querySelectorAll('.hd-home-trend-dot');
    if(!canvas||!tip||!dots.length)return;
    const label=tip.querySelector('b');
    const value=tip.querySelector('span');
    const hide=()=>{
        tip.hidden=true;
        Array.prototype.forEach.call(dots,dot=>dot.classList.remove('is-active'));
    };
    const show=index=>{
        const point=points[index];
        if(!point)return;
        if(label)label.textContent=point.label;
        if(value)value.textContent=pointText(point);
        /* Крайние точки: подсказка не должна выезжать за карточку. */
        tip.style.left=Math.min(92,Math.max(8,point.x)).toFixed(2)+'%';
        tip.style.top=point.y.toFixed(2)+'%';
        /* Высокая точка — подсказка под ней, иначе плашка закрыла бы подпись
           над графиком. */
        tip.classList.toggle('is-below',point.y<34);
        tip.hidden=false;
        Array.prototype.forEach.call(dots,(dot,dotIndex)=>dot.classList.toggle('is-active',dotIndex===index));
    };
    const pick=event=>{
        const rect=canvas.getBoundingClientRect();
        if(!rect.width)return;
        const steps=points.length>1?points.length-1:1;
        const ratio=(event.clientX-rect.left)/rect.width;
        show(Math.round(Math.max(0,Math.min(1,ratio))*steps));
    };
    canvas.addEventListener('pointermove',pick);
    canvas.addEventListener('pointerdown',pick);
    canvas.addEventListener('pointerleave',hide);
    canvas.addEventListener('pointercancel',hide);
}
/* a) «Пациенты»: накопительная динамика списка линией (см. hdHomeTrendChart).
   v285: цифра «всего в моём списке» больше не заменяет график — она стала
   подписью над ним, как требует карточка KPI рядом. Пустое состояние —
   только когда пациентов действительно нет. */
function hdHomeChartPatientsRender(range,english){
    const box=document.getElementById('hdHomeChartPatients');
    if(!box)return;
    if(__hdCabinetPatientsError){
        hdCabinetHomeEmpty(box,'—','Данные о пациентах недоступны: '+String(__hdCabinetPatientsError||''));
        return;
    }
    if(!Array.isArray(__hdCabinetPatients)){
        hdHomeChartLoading(box);
        return;
    }
    const total=__hdCabinetPatients.length;
    box.innerHTML='';
    if(!total){
        hdCabinetHomeEmpty(box,english?'No data yet':'Пока нет данных',english
            ?'Patients appear here once you add the first one.'
            :'Пациенты появятся, когда вы добавите первого.');
        return;
    }
    const series=hdHomePatientBuckets(__hdCabinetPatients,range);
    const allTime=String(range)==='all';
    const caption=(english?'In my list: '+total:'В моём списке: '+total)
        +(series.undated
            ?(english
                ?' · '+series.undated+' without an added date (counted from the start of the period)'
                :' · без даты добавления: '+series.undated+' (учтены с начала периода)')
            :(english
                ?' · added '+(allTime?'in total':'in the period')+': '+series.added
                :' · добавлено '+(allTime?'за всё время':'за период')+': '+series.added));
    box.appendChild(hdHomeChartCaption(caption));
    box.appendChild(hdHomeTrendChart(series,range,english));
}
/* b) «Прохождения опросов»: завершённые прохождения по дням. Ноль — это ноль
   (данные загружены), поэтому ряд из нулей остаётся рядом, а не пустотой.
   v293: для «Всего времени» корзины — дни, месяцы или годы (hdHomeChartGrid). */
function hdHomeChartPassagesRender(range,english){
    const box=document.getElementById('hdHomeChartPassages');
    if(!box)return;
    if(__hdHomeEventsError){
        hdCabinetHomeEmpty(box,'—','Лента событий недоступна: '+String(__hdHomeEventsError||''));
        return;
    }
    if(!Array.isArray(__hdHomeEvents)){
        hdHomeChartLoading(box);
        return;
    }
    const buckets=hdHomeChartBuckets(range);
    const total=buckets.reduce((sum,bucket)=>sum+(Number(bucket.count)||0),0);
    const label=hdHomeChartRangeLabel(range,english);
    box.innerHTML='';
    box.appendChild(hdHomeChartCaption(english
        ?'Completed, '+label+': '+total
        :'Завершено '+label+': '+total));
    box.appendChild(hdHomeChartBars(buckets,{
        ariaLabel:english
            ?'Completed passages, '+label+', '+total+' total'
            :'Завершённые прохождения '+label+', всего '+total,
        label:(barLabel,count)=>english
            ?barLabel+': '+count+(count===1?' passage':' passages')
            :barLabel+': '+count+' '+plural(count,'прохождение','прохождения','прохождений')
    }));
}
/* c) «Доля прохождений»: кольцо на SVG + подпись «N из M (P %); не
   завершено K». Числа те же, что в KPI: total — сумма назначенных
   прохождений по пациентам, completed — сумма завершённых. */
function hdHomeChartShareRender(english){
    const box=document.getElementById('hdHomeChartShare');
    if(!box)return;
    if(__hdCabinetPatientsError){
        hdCabinetHomeEmpty(box,'—','Данные о прохождениях недоступны: '+String(__hdCabinetPatientsError||''));
        return;
    }
    if(!Array.isArray(__hdCabinetPatients)){
        hdHomeChartLoading(box);
        return;
    }
    const all=__hdCabinetPatients;
    const total=all.reduce((sum,item)=>sum+(Number(item&&item.total)||0),0);
    const done=all.reduce((sum,item)=>sum+(Number(item&&item.completed)||0),0);
    if(!total){
        hdCabinetHomeEmpty(box,'—',english
            ?'No passages have been assigned yet — the share appears once patients get surveys.'
            :'Назначенных прохождений пока нет — доля появится, когда пациентам назначат опросы.');
        return;
    }
    /* Процент — ровно hdClinicianPercent(done,total), как в KPI; для дуги он
       ограничен 0…100, но подпись показывает то же число, что и карточка. */
    const percent=hdClinicianPercent(done,total);
    const arc=Math.min(100,Math.max(0,percent));
    const rest=Math.max(0,total-done);
    const radius=50;
    const circumference=2*Math.PI*radius;
    const offset=circumference*(1-arc/100);
    const aria=english
        ?'Completed '+done+' of '+total+' assigned passages, '+percent+' percent, '+rest+' not completed'
        :'Завершено '+done+' из '+total+' назначенных прохождений, '+percent+' %, не завершено '+rest;
    const caption=english
        ?done+' of '+total+' ('+percent+' %); '+rest+' not completed'
        :done+' из '+total+' ('+percent+' %); не завершено '+rest;
    box.innerHTML='';
    const wrap=document.createElement('div');
    wrap.className='hd-home-share';
    wrap.innerHTML='<div class="hd-home-share-ring" role="img" title="'+escapeAttr(aria)+'" aria-label="'+escapeAttr(aria)+'">'
        +'<svg aria-hidden="true" focusable="false" viewBox="0 0 120 120">'
        +'<circle class="hd-home-share-track" cx="60" cy="60" r="'+radius+'"></circle>'
        +'<circle class="hd-home-share-value" cx="60" cy="60" r="'+radius+'" style="stroke-dasharray:'
        +circumference.toFixed(2)+';stroke-dashoffset:'+offset.toFixed(2)+'"></circle>'
        +'</svg>'
        +'<span aria-hidden="true" class="hd-home-share-percent">'+percent+'%</span></div>'
        +'<div class="hd-home-share-copy">'
        +'<p class="hd-home-share-main" data-hd-i18n-skip>'+escapeHtml(caption)+'</p>'
        +'<p class="hd-home-share-hint" data-hd-i18n-skip>'+escapeHtml(english
            ?'Share of completed passages among all assigned ones.'
            :'Доля завершённых прохождений среди всех назначенных.')+'</p>'
        +'</div>';
    box.appendChild(wrap);
}
function hdHomeChartRender(){
    const box=document.getElementById('hdHomeChart');
    if(!box)return;
    const range=String(__hdHomeChartDays)==='all'?'all':(__hdHomeChartDays===30?30:7);
    const english=hdLang()==='en';
    if(!hdCabinetHomeServer()){
        ['hdHomeChartPatients','hdHomeChartPassages','hdHomeChartShare'].forEach(id=>{
            hdCabinetHomeEmpty(document.getElementById(id),'Нет данных с сервера',
                english?'Charts appear after signing in to the doctor account.':'Графики появятся после входа под аккаунтом врача.');
        });
        return;
    }
    hdHomeChartPatientsRender(range,english);
    hdHomeChartPassagesRender(range,english);
    hdHomeChartShareRender(english);
}
/* Перерисовка главной из уже загруженных пациентов: вызывается после
   закрытия карточки, назначения и любого обновления списка. */
function hdCabinetHomeRefresh(){
    const home=document.getElementById('hdCabinetHome');
    if(!home||home.hidden)return;
    hdCabinetRenderHome(Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[],{
        loading:!!__hdCabinetPatientsLoading,
        error:String(__hdCabinetPatientsError||'')
    });
}

/* Период — по lastActivityAt; статус — по последнему прохождению, а не по
   агрегату пациента: abandoned считается «в работе». */
function hdClinicianMatchesFilters(patient,filters,now){
    if(filters.period!=='all'){
        const days=Number(filters.period)||0;
        const last=patient&&patient.lastActivityAt?new Date(patient.lastActivityAt).getTime():NaN;
        if(!days||isNaN(last)||now-last>days*24*60*60*1000)return false;
    }

    if(filters.status!=='all'){
        const code=String(patient&&patient.lastSurveyStatusCode||'').toLowerCase();
        if(filters.status==='completed'){
            if(code!=='completed')return false;
        }else if(HD_CABINET_PROGRESS_CODES.indexOf(code)<0){
            return false;
        }
    }

    if(filters.survey!=='all'&&String(patient&&patient.lastSurveyTitle||'').trim()!==filters.survey)return false;
    return true;
}

/* Дата добавления в кабинет: addedAt — ISO с временем, в строке нужен день. */
function hdClinicianDay(iso){
    const text=String(iso||'');
    const date=text?new Date(text):null;
    if(!date||isNaN(date.getTime()))return '';
    return hdClinicianDate(text.slice(0,10));
}
/* Подписи строки собираются по языку кабинета: числа в словарь не попадают.
   v294: в «Моих пациентах» только подтверждённые связи, поэтому дата — это
   согласие пациента (acceptedAt), а не отправка запроса. Старый backend без
   acceptedAt показывает addedAt с прежней подписью «Добавлен». */
function hdClinicianAddedLabel(iso,accepted){
    const day=hdClinicianDay(iso);
    if(!day)return '';
    if(accepted)return (hdLang()==='en'?'Patient since ':'Пациент с ')+day;
    return (hdLang()==='en'?'Added ':'Добавлен ')+day;
}
function hdClinicianCountLabel(completed,total){
    const done=Number(completed)||0;
    const all=Number(total)||0;
    if(hdLang()==='en')return done+' of '+all+' completed';
    return 'завершено '+done+' из '+all;
}

/* Строка таблицы: пациент (аватар-инициалы и имя), почта, дата добавления в
   «Мои пациенты» (addedAt), последнее прохождение (дата + название опроса),
   счётчик прохождений, статус именно последнего прохождения и стрелка.
   Старый backend без lastSurveyTitle/lastSurveyStatusCode не ломает строку:
   «Прохождений нет» и «—». ID пациента в интерфейсе не выводится (v225): он
   остаётся в data-атрибуте обёртки — как ключ строки, а не как данные. */
function hdClinicianPatientRow(patient){
    /* v286: «Имя Фамилия» из полей, иначе displayName; почта именем не бывает. */
    const name=hdPatientDisplayName(patient);
    const email=String(patient.email||'');
    const total=Number(patient.total)||0;
    const completed=Number(patient.completed)||0;
    const surveyTitle=String(patient.lastSurveyTitle||'').trim();
    const statusCode=String(patient.lastSurveyStatusCode||'').toLowerCase();
    const statusLabel=statusCode?hdClinicianStatusLabel(statusCode):hdT('Нет прохождений');
    const surveyLabel=surveyTitle||hdT(total?'Опрос без названия':'Прохождений нет');
    const emailLabel=email||hdT('Почта не указана');
    const last=patient.lastActivityAt?hdSurveyDateLabel(patient.lastActivityAt):'—';
    const acceptedAt=String(patient.acceptedAt||'');
    const addedLabel=hdClinicianAddedLabel(acceptedAt||patient.addedAt,!!acceptedAt);
    const countLabel=hdClinicianCountLabel(completed,total);

    const row=document.createElement('button');
    row.type='button';
    row.className='analytics-client-row';
    row.title=hdT('Открыть карточку: ')+name;
    row.setAttribute('aria-label',hdLang()==='en'
        ?'Patient '+name+', latest passage: '+surveyLabel+' ('+last+'), status: '+statusLabel
            +', '+countLabel+(addedLabel?', '+addedLabel:'')+'. Open the card'
        :'Пациент '+name+', последнее прохождение: '+surveyLabel+' ('+last+'), статус: '+statusLabel
            +', '+countLabel+(addedLabel?', '+addedLabel:'')+'. Открыть карточку');
    row.innerHTML='<span class="hd-cab-row-avatar" aria-hidden="true">'+escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<span class="hd-cab-cell-patient"><b>'+escapeHtml(name)+'</b>'
        +'<small class="hd-cab-row-email">'+escapeHtml(emailLabel)+'</small>'
        +(addedLabel?'<small class="hd-cab-row-added">'+escapeHtml(addedLabel)+'</small>':'')
        +'</span>'
        +'<span class="hd-cab-cell-email" title="'+escapeHtml(emailLabel)+'">'+escapeHtml(emailLabel)+'</span>'
        +'<span class="hd-cab-cell-survey"><b>'+escapeHtml(last)+'</b><small>'+escapeHtml(surveyLabel)+'</small>'
        +'<small class="hd-cab-cell-count">'+escapeHtml(countLabel)+'</small></span>'
        +'<span class="hd-cab-cell-status">'+hdCabinetStatusPill(statusCode,statusLabel)+'</span>'
        +'<span class="hd-cab-cell-arrow" aria-hidden="true">→</span>';
    row.addEventListener('click',()=>hdClinicianOpenPatient(patient,row));
    /* v223/v225: действие рядом со строкой. Строка остаётся <button> (открыть
       карточку пациента), поэтому действие лежит в обёртке .hd-cab-row:
       вкладывать кнопку в кнопку нельзя. */
    const wrap=document.createElement('div');
    wrap.className='hd-cab-row';
    wrap.dataset.patientId=String(patient.patientId||'');
    wrap.appendChild(row);
    wrap.appendChild(hdClinicianRemoveButton(patient,name));
    return wrap;
}
/* v225: «Удалить из пациентов» — пациент уходит из «Моих пациентов» и из
   статистики кабинета, его прохождения, ответы и заметки остаются в базе.
   Возврат — в «Истории».
   v293: прежняя подпись «Убрать» не объясняла последствие действия и читалась
   как «скрыть на время». Теперь кнопка называет, откуда пациент удаляется. */
function hdClinicianRemoveButton(patient,name){
    const button=document.createElement('button');
    button.type='button';
    button.className='hd-cab-row-action hd-cab-row-action-remove';
    button.textContent=hdT('Удалить из пациентов');
    button.title=hdT('Удалить пациента из «Моих пациентов»');
    button.setAttribute('aria-label',hdT('Удалить пациента из «Моих пациентов»')+(name?' '+name:''));
    button.addEventListener('click',()=>hdClinicianRemovePatient(patient,button));
    return button;
}

/* v225: единый текст результата действия с пациентом («добавить», «убрать»,
 * «вернуть»). Ошибки объясняются человеческим текстом, а не кодом сервера. */
function hdClinicianActionMessage(result,notFoundText){
    const offline=!!(result&&result.offline);
    const status=offline?0:(Number(result&&result.status)||0);
    if(!status)return 'Сервер недоступен — действие не сохранено';
    if(status===401)return 'Сессия истекла, войдите заново';
    if(status===403)return hdT('Нет доступа: управлять пациентами может только врач кабинета');
    if(status===404)return notFoundText||'Пациент не найден — обновите список';
    return (result&&result.message)||'Не удалось выполнить действие';
}
function hdClinicianStatusHint(status,fallback){
    const code=Number(status)||0;
    if(!code)return 'Проверьте соединение и нажмите «Повторить».';
    if(code===401)return 'Сессия истекла — войдите заново.';
    if(code===403)return 'Войдите под аккаунтом с ролью врача.';
    if(code===404)return 'Сервер не нашёл раздел — обновите страницу.';
    return fallback||'Повторите попытку позже.';
}
/* Убранная строка удаляется из уже загруженного списка: счётчики, «Главная» и
   панель «Активные опросы» пересчитываются из тех же данных, отдельный запрос
   списка не нужен. */
function hdCabinetDropPatient(patientId){
    const key=String(patientId||'');
    if(!key||!Array.isArray(__hdCabinetPatients))return;
    __hdCabinetPatients=__hdCabinetPatients.filter(item=>String(item&&item.patientId||'')!==key);
}

/* ============== v225 — «Мои пациенты»: добавление и удаление ==============
 * Состав «моих пациентов» ведёт сервер (миграция 31):
 *   GET  /api/clinician/patients           — только мои: основной список;
 *   GET  /api/clinician/patients/all?q=    — все пациенты кабинета, источник для
 *                                            добавления (поиск по имени,
 *                                            фамилии и почте);
 *   POST /api/clinician/patients/{id}/mine — добавить в «мои» (204, идемпотентно);
 *   DELETE …/{id}/mine                     — убрать (204, идемпотентно).
 * Аналитика кабинета считается по «моим», поэтому __hdCabinetPatients — это
 * ответ GET /patients: после добавления или удаления счётчики, «Главная» и
 * панель «Активные опросы» пересчитываются из того же списка.
 * Все запросы идут через hdApiRequest (токен сессии, прежняя обработка 401).
 * 403/404/офлайн объясняются текстом (hdClinicianActionMessage), а не
 * «Ошибка сервера (403)».
 */
let __hdAddPatientPanel=null;
let __hdAddPatientItems=null;
let __hdAddPatientLoading=false;
let __hdAddPatientError='';
let __hdAddPatientErrorStatus=0;
let __hdAddPatientQuery='';
let __hdAddPatientToken=0;
let __hdAddPatientTimer=null;

/* Пациент уже в «моих» — по уже загруженному списку, без запроса. */
function hdClinicianIsMine(patientId){
    const key=String(patientId||'');
    if(!key||!Array.isArray(__hdCabinetPatients))return false;
    return __hdCabinetPatients.some(item=>String(item&&item.patientId||'')===key);
}

/* «Добавить пациента»: диалог с поиском по общему списку. Пустой запрос
   показывает всех пациентов кабинета — добавление работает и тогда, когда
   врач ещё никого не добавил. */
function hdClinicianAddPatientOpen(){
    if(!hdCabinetServerReady()){hdToast('Нужна серверная сессия — войдите заново');return}
    hdClinicianCloseDialogs();
    const dialog=hdClinicianOpenDialog();
    const panel=dialog.panel;
    panel.style.width='min(680px,calc(100% - 30px))';
    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">Мои пациенты</div>'
        +'<div class="preview-title">Добавить пациента</div>'
        +'<p class="preview-description">Найдите пациента по имени, фамилии или почте и отправьте ему запрос на добавление. Пациент подтвердит его в приложении — до этого он виден в блоке «Запросы», а не в «Моих пациентах».</p>'
        +'<div class="hd-assign-search">'
        +'<input aria-label="Поиск пациента для добавления" autocomplete="off" data-hd-add-query placeholder="Имя, фамилия или почта" type="search"/>'
        +'<button class="access-publish" data-hd-add-search type="button">Найти</button></div>'
        +'<div class="hd-assign-body" data-hd-add-results><p class="preview-description">Загружаем пациентов…</p></div>'
        +'<div class="hd-assign-foot"><span class="hd-assign-status" data-hd-add-status>Пустой запрос — все пациенты кабинета.</span></div>');
    __hdAddPatientPanel=panel;
    __hdAddPatientItems=null;
    __hdAddPatientError='';
    __hdAddPatientErrorStatus=0;
    __hdAddPatientQuery='';
    const input=panel.querySelector('[data-hd-add-query]');
    const search=panel.querySelector('[data-hd-add-search]');
    if(search)search.addEventListener('click',()=>hdClinicianAddPatientSearch(input?input.value:'',true));
    if(input){
        /* Тот же темп, что у поиска опросов: пауза 350 мс, иначе поиск
           отправлялся бы на каждую букву. */
        input.addEventListener('input',()=>{
            if(__hdAddPatientTimer)clearTimeout(__hdAddPatientTimer);
            __hdAddPatientTimer=setTimeout(()=>{
                __hdAddPatientTimer=null;
                hdClinicianAddPatientSearch(input.value,false);
            },350);
        });
        input.addEventListener('keydown',event=>{
            if(event.key!=='Enter')return;
            event.preventDefault();
            hdClinicianAddPatientSearch(input.value,true);
        });
        try{input.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
    }
    hdClinicianAddPatientSearch('',false);
}
/* Токен запроса отбрасывает устаревшие ответы: пользователь печатает быстрее,
   чем отвечает сервер. */
async function hdClinicianAddPatientSearch(query,explicit){
    const panel=__hdAddPatientPanel;
    if(!panel||!document.contains(panel))return;
    if(__hdAddPatientTimer){clearTimeout(__hdAddPatientTimer);__hdAddPatientTimer=null}
    const status=panel.querySelector('[data-hd-add-status]');
    const text=String(query||'').trim();
    const token=++__hdAddPatientToken;
    __hdAddPatientQuery=text;
    __hdAddPatientLoading=true;
    if(__hdAddPatientItems===null)hdClinicianAddPatientRender();
    const result=await hdApiRequest('GET','/api/clinician/patients/all'
        +(text?'?q='+encodeURIComponent(text):''));
    if(token!==__hdAddPatientToken)return;
    __hdAddPatientLoading=false;
    if(result.status===401)return;
    if(!result.ok){
        __hdAddPatientError=hdClinicianErrorText(result);
        __hdAddPatientErrorStatus=result.offline?0:(Number(result.status)||0);
        __hdAddPatientItems=null;
    }else{
        __hdAddPatientError='';
        __hdAddPatientErrorStatus=0;
        __hdAddPatientItems=Array.isArray(result.payload)?result.payload:[];
    }
    hdClinicianAddPatientRender();
    if(status&&!__hdAddPatientError){
        const count=Array.isArray(__hdAddPatientItems)?__hdAddPatientItems.length:0;
        status.textContent=(text
            ?(hdLang()==='en'?'Found: ':'Найдено: ')
            :(hdLang()==='en'?'All patients in the cabinet: ':'Все пациенты кабинета: '))
            +count+' '+plural(count,'пациент','пациента','пациентов');
    }
}
function hdClinicianAddPatientRender(){
    const panel=__hdAddPatientPanel;
    if(!panel)return;
    const box=panel.querySelector('[data-hd-add-results]');
    const status=panel.querySelector('[data-hd-add-status]');
    if(!box)return;
    if(__hdAddPatientError){
        if(status)status.textContent=hdLang()==='en'?'Patients are not loaded.':'Пациенты не загружены.';
        box.innerHTML='<div class="analytics-empty-search"><span>⌕</span>'
            +'<strong>'+escapeHtml(__hdAddPatientError)+'</strong>'
            +'<p>'+escapeHtml(hdClinicianStatusHint(__hdAddPatientErrorStatus))+'</p>'
            +'<button class="hd-cabinet-empty-reset" data-hd-add-retry type="button">'+escapeHtml(hdT('Повторить'))+'</button></div>';
        const retry=box.querySelector('[data-hd-add-retry]');
        if(retry)retry.addEventListener('click',()=>hdClinicianAddPatientSearch(__hdAddPatientQuery,true));
        return;
    }
    if(__hdAddPatientItems===null){
        box.innerHTML='<p class="preview-description">'
            +escapeHtml(hdT(__hdAddPatientQuery?'Ищем пациентов…':'Загружаем пациентов…'))+'</p>';
        return;
    }
    if(!__hdAddPatientItems.length){
        box.innerHTML='<p class="preview-description">'+escapeHtml(__hdAddPatientQuery
            ?'Ничего не найдено. Уточните имя, фамилию или почту.'
            :'В кабинете пока нет пациентов.')+'</p>';
        return;
    }
    box.innerHTML='';
    __hdAddPatientItems.forEach(item=>box.appendChild(hdClinicianAddPatientRow(item)));
}
function hdClinicianAddPatientRow(item){
    const patientId=String(item&&item.patientId||'');
    const name=hdPatientDisplayName(item);
    const email=String(item&&item.email||'').trim()||hdT('Почта не указана');
    const total=Number(item&&item.total)||0;
    const completed=Number(item&&item.completed)||0;
    const mine=hdClinicianIsMine(patientId);
    /* v294: запрос уже отправлен — повторное «Добавить» ничего не меняет,
       поэтому кнопка называет состояние, а не действие. */
    const pending=!mine&&hdClinicianRequestPending(patientId);
    const row=document.createElement('div');
    row.className='analytics-v24-library-row hd-add-patient-row';
    row.dataset.patientId=patientId;
    row.innerHTML='<span><b data-hd-i18n-skip>'+escapeHtml(name)+'</b>'
        +'<small data-hd-server-data>'+escapeHtml(email)+' · '
        +escapeHtml(hdClinicianCountLabel(completed,total))+'</small></span>';
    const actions=document.createElement('span');
    actions.className='hd-add-patient-actions';
    const button=document.createElement('button');
    button.type='button';
    if(mine){
        button.type='button';
        button.className='is-added';
        button.textContent=hdT('В моих пациентах');
        button.disabled=true;
    }else if(pending){
        button.className='is-pending';
        button.textContent=hdT('Запрос отправлен');
        button.title=hdT('Пациент ещё не подтвердил запрос');
        button.disabled=true;
    }else{
        button.className='is-add';
        button.textContent=hdT('Добавить');
        button.title=hdT('Отправить пациенту запрос на добавление');
        button.addEventListener('click',()=>hdClinicianAddPatient(item,button));
    }
    actions.appendChild(button);
    row.appendChild(actions);
    return row;
}
async function hdClinicianAddPatient(item,button){
    const patientId=String(item&&item.patientId||'');
    if(!patientId)return;
    /* v286: в тосте имя — как в списке; почта именем не подписывается. */
    const name=hdPatientNameFromItem(item);
    if(button){button.disabled=true;button.setAttribute('aria-busy','true')}
    const result=await hdApiRequest('POST','/api/clinician/patients/'
        +encodeURIComponent(patientId)+'/mine');
    if(result.status===401)return;
    if(!result.ok){
        if(button){button.disabled=false;button.removeAttribute('aria-busy')}
        hdToast(hdClinicianActionMessage(result,'Пациент не найден — обновите список.'));
        if(result.status===404)hdClinicianAddPatientSearch(__hdAddPatientQuery,true);
        return;
    }
    if(button){
        button.removeAttribute('aria-busy');
        button.disabled=true;
        button.className='is-pending';
        button.textContent=hdT('Запрос отправлен');
        button.title=hdT('Пациент ещё не подтвердил запрос');
    }
    /* v294: POST .../mine создаёт запрос, а не действующую связь: пациент
       появится в «Моих пациентах» только после подтверждения. Запрос сразу
       попадает в локальный список, чтобы строка диалога и блок «Запросы»
       показали «Запрос отправлен» без ожидания ответа GET. */
    if(!Array.isArray(__hdCabinetRequests))__hdCabinetRequests=[];
    if(!hdClinicianRequestPending(patientId)){
        __hdCabinetRequests.unshift({
            requestId:'',
            patientId:patientId,
            displayName:String(item&&item.displayName||'').trim()||name||hdPatientDisplayName(item),
            requestedAt:new Date().toISOString()
        });
    }
    hdClinicianRenderRequests();
    /* Список пациентов обновится, когда запрос исчезнет после подтверждения
       (hdClinicianLoadRequests сделает это сам). Кэши «Истории» обнуляем:
       лента получила событие patient_requested. */
    __hdHistoryRemoved=null;
    __hdHistoryEvents=null;
    hdClinicianLoadRequests();
    /* Открытый диалог добавления: строка уже показывает «Запрос отправлен». */
    if(typeof hdClinicianAddPatientRender==='function')hdClinicianAddPatientRender();
    hdToast(hdT('Запрос отправлен пациенту'+(name?' «'+name+'»':'')
        +'. Он подтвердит его в приложении.'));
}
/* «Удалить из пациентов»: пациент исчезает из «Моих пациентов» и из
   статистики, данные остаются, вернуть можно в «Истории» — это и объясняет
   подтверждение. v293: подпись и текст подтверждения называют действие так же,
   как кнопка, а после успеха приходит уведомление с итогом. */
async function hdClinicianRemovePatient(patient,button){
    const patientId=String(patient&&patient.patientId||'');
    if(!patientId)return false;
    const name=hdPatientNameFromItem(patient);
    const question=hdLang()==='en'
        ?('Delete patient'+(name?' “'+name+'”':'')+' from “My patients”?\n\n'
            +'The patient disappears from your list and statistics. Passages, answers and notes are kept, '
            +'and you can restore the patient in “History”.')
        :('Удалить пациента'+(name?' «'+name+'»':'')+' из «Моих пациентов»?\n\n'
            +'Пациент исчезнет из списка и статистики. Прохождения, ответы и заметки сохранятся, '
            +'вернуть можно в «Истории».');
    if(typeof confirm==='function'&&!confirm(question))return false;
    if(button){button.disabled=true;button.setAttribute('aria-busy','true')}
    const result=await hdApiRequest('DELETE','/api/clinician/patients/'
        +encodeURIComponent(patientId)+'/mine');
    if(result.status===401)return false;
    if(!result.ok){
        if(button){button.disabled=false;button.removeAttribute('aria-busy')}
        hdToast(hdClinicianActionMessage(result,'Пациент не найден — обновите список.'));
        if(result.status===404)hdClinicianLoadPatients(true);
        return false;
    }
    hdCabinetDropPatient(patientId);
    hdClinicianRenderPatients();
    /* «Удалённые» и лента перечитываются при открытии «Истории». */
    __hdHistoryRemoved=null;
    __hdHistoryEvents=null;
    hdToast(hdLang()==='en'
        ?'Patient'+(name?' “'+name+'”':'')+' deleted from “My patients”. You can restore them in “History”.'
        :'Пациент'+(name?' «'+name+'»':'')+' удалён из «Моих пациентов». Вернуть можно в «Истории».');
    return true;
}

/* ================== v225 — экран «История» кабинета ==================
 * Два источника, оба — личные данные врача:
 *   GET  /api/clinician/patients/removed — убранные из «моих» (removedAt
 *        сверху) плюс кнопка «Вернуть» (POST …/{id}/restore, 204);
 *   GET  /api/clinician/history?limit=50 — лента событий: пациент добавлен /
 *        убран / восстановлен, заметка, завершённый опрос. Строку summary
 *        собирает сервер (склонения и кавычки — не дело клиента), клиент
 *        группирует события по дням и подписывает типы иконками.
 */
const HD_HISTORY_LIMIT=50;
let __hdHistoryRemoved=null;
let __hdHistoryRemovedLoading=false;
let __hdHistoryRemovedError='';
let __hdHistoryRemovedStatus=0;
let __hdHistoryEvents=null;
let __hdHistoryEventsLoading=false;
let __hdHistoryEventsError='';
let __hdHistoryEventsStatus=0;

/* Тип события → подпись и иконка. Набор ровно тот, что в CHECK
   clinician_history_event_type_check. */
const HD_HISTORY_EVENT_TYPES={
    patient_added:{
        cls:'is-added',label:'Добавление в «Мои пациенты»',
        icon:'<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"></path></svg>'
    },
    patient_removed:{
        cls:'is-removed',label:'Удаление из «Моих пациентов»',
        icon:'<svg viewBox="0 0 24 24"><path d="M5 12h14"></path></svg>'
    },
    patient_restored:{
        cls:'is-restored',label:'Восстановление в «Моих пациентах»',
        icon:'<svg viewBox="0 0 24 24"><path d="M9 4.6 4 9.6l5 5"></path><path d="M4 9.6h8.6a5.6 5.6 0 0 1 0 11.2H10"></path></svg>'
    },
    note_added:{
        cls:'is-note',label:'Новая заметка',
        icon:'<svg viewBox="0 0 24 24"><path d="M4 20h4L18.5 9.5a2 2 0 0 0 0-2.8l-1.2-1.2a2 2 0 0 0-2.8 0L4 16z"></path><path d="m14.6 6.4 3 3"></path></svg>'
    },
    survey_completed:{
        cls:'is-survey',label:'Опрос завершён',
        icon:'<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="8.4"></circle><path d="m8.4 12.2 2.4 2.4 4.8-4.9"></path></svg>'
    }
};
function hdHistoryTime(iso){
    const date=iso?new Date(iso):null;
    if(!date||isNaN(date.getTime()))return '';
    try{
        return date.toLocaleTimeString(hdLang()==='en'?'en-GB':'ru-RU',{hour:'2-digit',minute:'2-digit'});
    }catch(e){return ''}
}
/* Ключ дня — местная полночь: события группируются по тому дню, который
   врач видит в своём часовом поясе. */
function hdHistoryDayStart(date){
    return new Date(date.getFullYear(),date.getMonth(),date.getDate()).getTime();
}
function hdHistoryDayLabel(iso){
    const date=iso?new Date(iso):null;
    if(!date||isNaN(date.getTime()))return {key:'unknown',label:hdT('Дата неизвестна')};
    const day=hdHistoryDayStart(date);
    const today=hdHistoryDayStart(new Date());
    const dayMs=24*60*60*1000;
    if(day===today)return {key:'today',label:hdT('Сегодня')};
    if(day===today-dayMs)return {key:'yesterday',label:hdT('Вчера')};
    let label='';
    try{
        label=date.toLocaleDateString(hdLang()==='en'?'en-GB':'ru-RU',{day:'numeric',month:'long'});
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
    return {key:'d'+day,label:label||hdClinicianDay(iso)};
}
/* Вкладка «История»: оба списка грузятся один раз и кэшируются до ближайшего
   действия (добавил, убрал, вернул) или «Обновить». */
function hdHistoryOpen(){
    if(!hdCabinetServerReady()){
        __hdHistoryRemoved=null;
        __hdHistoryEvents=null;
        __hdHistoryRemovedError='';
        __hdHistoryEventsError='';
        hdHistoryRenderRemoved();
        hdHistoryRenderEvents();
        return;
    }
    if(__hdHistoryRemoved===null)hdHistoryRemovedLoad(true);
    else hdHistoryRenderRemoved();
    if(__hdHistoryEvents===null)hdHistoryEventsLoad(true);
    else hdHistoryRenderEvents();
}
function hdHistoryReload(){
    __hdHistoryEvents=null;
    __hdHistoryRemoved=null;
    hdHistoryRemovedLoad(true);
    hdHistoryEventsLoad(true);
}
async function hdHistoryRemovedLoad(force){
    const box=document.getElementById('hdHistoryRemoved');
    if(!box||__hdHistoryRemovedLoading)return;
    if(!hdCabinetServerReady()){
        __hdHistoryRemoved=null;
        __hdHistoryRemovedError='';
        hdHistoryRenderRemoved();
        return;
    }
    __hdHistoryRemovedLoading=true;
    if(force||__hdHistoryRemoved===null){
        box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем удалённых пациентов…')+'</p>';
    }
    const result=await hdApiRequest('GET','/api/clinician/patients/removed');
    __hdHistoryRemovedLoading=false;
    if(result.status===401){__hdHistoryRemoved=null;hdHistoryRenderRemoved();return}
    if(!result.ok){
        __hdHistoryRemovedError=hdClinicianErrorText(result);
        __hdHistoryRemovedStatus=result.offline?0:(Number(result.status)||0);
        __hdHistoryRemoved=null;
        hdHistoryRenderRemoved();
        return;
    }
    __hdHistoryRemovedError='';
    __hdHistoryRemovedStatus=0;
    __hdHistoryRemoved=Array.isArray(result.payload)?result.payload:[];
    hdHistoryRenderRemoved();
}
function hdHistoryRenderRemoved(){
    const box=document.getElementById('hdHistoryRemoved');
    if(!box)return;
    if(!hdCabinetServerReady()){
        box.innerHTML=hdCabinetLoginGate('Нужна серверная сессия',
            'Удалённые пациенты загружаются из базы HealthDiary после входа.');
        return;
    }
    if(__hdHistoryRemovedError){
        box.innerHTML='<div class="analytics-empty-search"><span>⌕</span>'
            +'<strong>'+escapeHtml(__hdHistoryRemovedError)+'</strong>'
            +'<p>'+escapeHtml(hdClinicianStatusHint(__hdHistoryRemovedStatus))+'</p>'
            +'<button class="hd-cabinet-empty-reset" onclick="hdHistoryReload()" type="button">'+escapeHtml(hdT('Повторить'))+'</button></div>';
        return;
    }
    if(__hdHistoryRemoved===null){
        box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем удалённых пациентов…')+'</p>';
        return;
    }
    if(!__hdHistoryRemoved.length){
        box.innerHTML='<p class="hd-cab-empty"><b>Удалённых пациентов нет</b>'
            +'<span>Удалить пациента можно кнопкой «Удалить из пациентов» в «Моих пациентах».</span></p>';
        return;
    }
    box.innerHTML='';
    __hdHistoryRemoved.forEach(item=>box.appendChild(hdHistoryRemovedRow(item)));
}
function hdHistoryRemovedRow(item){
    const patientId=String(item&&item.patientId||'');
    /* v286: по умолчанию «Пациент», если имени нет; почта — отдельной строкой. */
    const name=hdPatientDisplayName(item);
    const email=String(item&&item.email||'').trim()||hdT('Почта не указана');
    const removedAt=item&&item.removedAt?hdSurveyDateLabel(item.removedAt):'';
    const row=document.createElement('div');
    row.className='hd-history-removed-row';
    row.dataset.patientId=patientId;
    row.innerHTML='<span aria-hidden="true" class="hd-history-removed-avatar">'
        +escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<span class="hd-history-removed-copy"><b data-hd-i18n-skip>'+escapeHtml(name)+'</b>'
        +'<small data-hd-i18n-skip>'+escapeHtml(email)+'</small>'
        +(removedAt?'<small class="hd-history-removed-date" data-hd-i18n-skip>'
            +escapeHtml((hdLang()==='en'?'Removed: ':'Убран: ')+removedAt)+'</small>':'')
        +'</span>';
    const button=document.createElement('button');
    button.type='button';
    button.className='hd-cab-ghost hd-history-removed-restore';
    /* «Вернуть» в словаре уже занято кнопкой отмены удаления заметки
       («Вернуть» → Undo), поэтому здесь подпись выбирается по языку явно. */
    button.textContent=hdLang()==='en'?'Restore':'Вернуть';
    button.title=hdT('Вернуть пациента в «Мои пациенты»');
    button.setAttribute('aria-label',hdT('Вернуть пациента')+(name?': '+name:''));
    button.addEventListener('click',()=>hdHistoryRestore(item,button));
    row.appendChild(button);
    return row;
}
async function hdHistoryRestore(item,button){
    const patientId=String(item&&item.patientId||'');
    if(!patientId)return;
    const name=hdPatientNameFromItem(item);
    if(button){button.disabled=true;button.setAttribute('aria-busy','true')}
    const result=await hdApiRequest('POST','/api/clinician/patients/'
        +encodeURIComponent(patientId)+'/restore');
    if(result.status===401)return;
    if(!result.ok){
        if(button){button.disabled=false;button.removeAttribute('aria-busy')}
        hdToast(hdClinicianActionMessage(result,'Пациент не найден — обновите список.'));
        if(result.status===404)hdHistoryReload();
        return;
    }
    if(Array.isArray(__hdHistoryRemoved))
        __hdHistoryRemoved=__hdHistoryRemoved.filter(entry=>String(entry&&entry.patientId||'')!==patientId);
    hdHistoryRenderRemoved();
    /* Возвращённый пациент сразу попадает в «Мои пациенты», статистику и ленту:
       список перечитывается, события — без ожидания «Обновить». */
    hdClinicianLoadPatients(true);
    __hdHistoryEvents=null;
    hdHistoryEventsLoad(true);
    hdToast(hdT('Пациент'+(name?' «'+name+'»':'')+' снова в «Моих пациентах».'));
}
async function hdHistoryEventsLoad(force){
    const box=document.getElementById('hdHistoryEvents');
    if(!box||__hdHistoryEventsLoading)return;
    if(!hdCabinetServerReady()){
        __hdHistoryEvents=null;
        __hdHistoryEventsError='';
        hdHistoryRenderEvents();
        return;
    }
    __hdHistoryEventsLoading=true;
    if(force||__hdHistoryEvents===null){
        box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем события…')+'</p>';
    }
    const result=await hdApiRequest('GET','/api/clinician/history?limit='+HD_HISTORY_LIMIT);
    __hdHistoryEventsLoading=false;
    if(result.status===401){__hdHistoryEvents=null;hdHistoryRenderEvents();return}
    if(!result.ok){
        __hdHistoryEventsError=hdClinicianErrorText(result);
        __hdHistoryEventsStatus=result.offline?0:(Number(result.status)||0);
        __hdHistoryEvents=null;
        hdHistoryRenderEvents();
        return;
    }
    __hdHistoryEventsError='';
    __hdHistoryEventsStatus=0;
    __hdHistoryEvents=Array.isArray(result.payload)?result.payload:[];
    hdHistoryRenderEvents();
}
function hdHistoryRenderEvents(){
    const box=document.getElementById('hdHistoryEvents');
    const note=document.getElementById('hdHistoryCount');
    if(!box)return;
    if(note)note.textContent='';
    if(!hdCabinetServerReady()){
        box.innerHTML=hdCabinetLoginGate('Нужна серверная сессия',
            'События кабинета загружаются из базы HealthDiary после входа.');
        return;
    }
    if(__hdHistoryEventsError){
        box.innerHTML='<div class="analytics-empty-search"><span>⌕</span>'
            +'<strong>'+escapeHtml(__hdHistoryEventsError)+'</strong>'
            +'<p>'+escapeHtml(hdClinicianStatusHint(__hdHistoryEventsStatus))+'</p>'
            +'<button class="hd-cabinet-empty-reset" onclick="hdHistoryReload()" type="button">'+escapeHtml(hdT('Повторить'))+'</button></div>';
        return;
    }
    if(__hdHistoryEvents===null){
        box.innerHTML='<p class="hd-cab-loading">'+escapeHtml('Загружаем события…')+'</p>';
        return;
    }
    if(!__hdHistoryEvents.length){
        box.innerHTML='<p class="hd-cab-empty"><b>Событий пока нет</b>'
            +'<span>Здесь появятся добавления и удаления пациентов, заметки и завершённые опросы.</span></p>';
        return;
    }
    if(note){
        const count=__hdHistoryEvents.length;
        note.textContent=(hdLang()==='en'
            ?count+' '+(count===1?'event':'events')
            :count+' '+plural(count,'событие','события','событий'))
            +(hdLang()==='en'?' · latest first':' · новые сверху');
    }
    box.innerHTML='';
    let currentDay='';
    __hdHistoryEvents.forEach(event=>{
        const day=hdHistoryDayLabel(event&&event.at);
        if(day.key!==currentDay){
            currentDay=day.key;
            const head=document.createElement('div');
            head.className='hd-history-day';
            head.setAttribute('data-hd-i18n-skip','');
            head.textContent=day.label;
            box.appendChild(head);
        }
        box.appendChild(hdHistoryEventRow(event));
    });
}
function hdHistoryEventRow(event){
    const type=String(event&&event.type||'');
    const meta=HD_HISTORY_EVENT_TYPES[type]||{
        cls:'',label:'',
        icon:'<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3.2"></circle></svg>'
    };
    const patient=event&&event.patient||{};
    const details=event&&event.details||{};
    /* v286: имя пациента в ленте — без почты (hdPatientNameFromItem). */
    const name=hdPatientNameFromItem(patient)||hdT('Пациент');
    /* Заметка показывает начало текста, пройденный опрос — название: оба поля
       приходят в details и не переводятся (это данные сервера). */
    const detail=type==='note_added'
        ?String(details.preview||'').trim()
        :(type==='survey_completed'?String(details.surveyTitle||'').trim():'');
    const kind=meta.label?hdT(meta.label):'';
    const row=document.createElement('div');
    row.className='hd-history-row';
    row.dataset.eventType=type;
    row.innerHTML='<span aria-hidden="true" class="hd-history-icon '+(meta.cls||'')+'">'+meta.icon+'</span>'
        +'<span class="hd-history-copy"><b data-hd-i18n-skip>'+escapeHtml(name)+'</b>'
        +'<small>'
        +(kind?'<span class="hd-history-kind">'+escapeHtml(kind)+'</span>':'')
        +(detail?'<span class="hd-history-detail" data-hd-server-data>'+escapeHtml(detail)+'</span>':'')
        +'</small></span>'
        +'<time class="hd-history-time" datetime="'+escapeHtml(String(event&&event.at||''))+'">'
        +escapeHtml(hdHistoryTime(event&&event.at))+'</time>';
    return row;
}

/* ── Модальные панели кабинета ─────────────────────────────────── */

function hdClinicianOpenDialog(){
    const opener=document.activeElement;
    const overlay=document.createElement('div');
    overlay.className='modal-backdrop open';
    overlay.setAttribute('data-hd-cabinet-dialog','');

    const panel=document.createElement('div');
    panel.className='preview-modal';
    panel.setAttribute('role','dialog');
    panel.setAttribute('aria-modal','true');
    panel.style.width='min(780px,calc(100% - 30px))';
    panel.tabIndex=-1;
    overlay.appendChild(panel);
    document.body.appendChild(overlay);
    /* Диалог открывается с клавиатуры: фокус переносим внутрь, когда
       вызывающий код уже добавил содержимое (обычно сразу после return). */
    queueMicrotask(()=>{
        if(!document.contains(panel))return;
        if(panel.contains(document.activeElement)&&document.activeElement!==panel)return;
        try{panel.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
        const items=typeof hdPatientFocusables==='function'?hdPatientFocusables(panel):[];
        if(items.length){try{items[0].focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
    });

    const close=()=>{
        document.removeEventListener('keydown',onKey,true);
        overlay.remove();
        __hdCabinetDialogs=__hdCabinetDialogs.filter(item=>item.overlay!==overlay);
        /* v189: после Esc/закрытия возвращаем фокус на кнопку, которая открыла
           диалог, — иначе клавиатура «теряется» на body. */
        if(opener&&opener.focus&&document.contains(opener)){
            try{opener.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
    };
    /* Реагирует только верхняя модалка: стопка закрывается по одной. */
    const isTop=()=>{
        const top=__hdCabinetDialogs[__hdCabinetDialogs.length-1];
        return !top||top.overlay===overlay;
    };
    const onKey=event=>{
        if(event.key!=='Escape'&&event.key!=='Tab')return;
        if(!isTop())return;
        /* Перехватываем в capture: иначе Esc доходит до hdPatientOnKey,
           слой уже закрыт, и «Назад» уводит из карточки пациента. */
        event.stopPropagation();
        if(event.key==='Escape'){close();return}
        /* Фокус не должен уходить на страницу под диалогом: aria-modal
           обещает это и экранному диктору, и клавиатуре. */
        const items=typeof hdPatientFocusables==='function'?hdPatientFocusables(panel):[];
        if(!items.length){
            event.preventDefault();
            try{panel.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
            return;
        }
        const first=items[0],last=items[items.length-1],active=document.activeElement;
        if(event.shiftKey&&(active===first||!panel.contains(active))){
            event.preventDefault();
            try{last.focus()}catch (e) { console.warn('[hd] подавленное исключение', e); }
            return;
        }
        if(!event.shiftKey&&(active===last||!panel.contains(active))){
            event.preventDefault();
            try{first.focus()}catch (e) { console.warn('[hd] подавленное исключение', e); }
        }
    };
    document.addEventListener('keydown',onKey,true);
    overlay.addEventListener('click',event=>{if(event.target===overlay)close()});

    const closeButton=document.createElement('button');
    closeButton.type='button';
    closeButton.className='modal-close';
    closeButton.title='Закрыть';
    closeButton.textContent='×';
    closeButton.addEventListener('click',close);
    panel.appendChild(closeButton);

    __hdCabinetDialogs.push({overlay,close});
    return {overlay,panel,close};
}
function hdClinicianCloseDialogs(){
    __hdCabinetDialogs.slice().forEach(item=>{
        try{item.close()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    });
    __hdCabinetDialogs=[];
}

/* ── v185: полноэкранная карточка пациента ─────────────────────── */
/*
 * Клик по пациенту больше не открывает маленькую модалку: открывается
 * отдельный полноэкранный слой #hdPatientScreen (position:fixed; inset:0)
 * прямо над аналитикой. Список пациентов под ним не перерисовывается,
 * поэтому «Назад» возвращает к тому же поиску и тому же списку.
 *
 * Виды внутри слоя (__hdPatientState.view):
 *   overview  — данные пациента (профиль из GET /patients/{id}) и
 *               прохождения двумя разделами: «Назначено этим врачом»
 *               (assignedByMe=true) и «Выбрано самостоятельно»
 *               (false или поле отсутствует — старый backend);
 *   dashboard — динамика по одному templateId: SVG-график завершённости,
 *               средние значения и список прохождений; отдельного
 *               эндпоинта нет, данные берутся из /patients/{id}/surveys;
 *   answers   — ответы конкретного прохождения (GET /instances/{id});
 *   run/fill  — «Провести опрос»: выбор опубликованного опроса,
 *               POST .../start и форма заполнения на приёме.
 */
let __hdPatientState=null;
/* v186: что вернуть фокусом при закрытии и что на время карточки сделано inert. */
let __hdPatientFocusReturn=null;
let __hdPatientInertBackdrop=[];

function hdPatientRoot(){return document.getElementById('hdPatientScreen')}
function hdPatientScreenOpen(){return !!hdPatientRoot()}
/* Короткий ID пациента: в шапке нужен читаемый идентификатор, а не весь UUID. */
function hdPatientShortId(value){
    const text=String(value||'');
    if(!text)return '—';
    return text.length>12?text.slice(0,8)+'…':text;
}
/* Фон на время карточки: inert + aria-hidden, если браузер это поддерживает.
   Сам слой и тост остаются доступными. */
function hdPatientBackdropInert(active){
    if(!active){
        __hdPatientInertBackdrop.forEach(item=>{
            if(!item.hadInert)item.el.removeAttribute('inert');
            if(!item.hadAriaHidden)item.el.removeAttribute('aria-hidden');
        });
        __hdPatientInertBackdrop=[];
        return;
    }
    __hdPatientInertBackdrop=[];
    Array.from(document.body.children).forEach(el=>{
        if(!el||el.id==='hdPatientScreen'||el.id==='toast')return;
        if(el.tagName==='SCRIPT'||el.tagName==='STYLE'||el.tagName==='LINK')return;
        const hadInert=el.hasAttribute('inert');
        const hadAriaHidden=el.hasAttribute('aria-hidden');
        if(!hadInert)el.setAttribute('inert','');
        if(!hadAriaHidden)el.setAttribute('aria-hidden','true');
        __hdPatientInertBackdrop.push({el,hadInert,hadAriaHidden});
    });
}
/* Все фокусируемые элементы слоя — для цикла Tab/Shift+Tab. */
function hdPatientFocusables(root){
    if(!root)return [];
    const selector='a[href],button:not([disabled]),input:not([disabled]):not([type="hidden"]),'
        +'select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])';
    return Array.from(root.querySelectorAll(selector)).filter(el=>{
        if(el.closest('[hidden]'))return false;
        return el.offsetWidth>0||el.offsetHeight>0||el===document.activeElement;
    });
}
function hdPatientTrapTab(event){
    const root=hdPatientRoot();
    if(!root)return;
    /* Поверх карточки открыта модалка («Назначить опрос») — фокус ведёт она. */
    if(document.querySelector('.modal-backdrop.open'))return;
    const items=hdPatientFocusables(root);
    if(!items.length){event.preventDefault();return}
    const first=items[0],last=items[items.length-1];
    const active=document.activeElement;
    const inside=root.contains(active);
    if(event.shiftKey){
        if(!inside||active===first){event.preventDefault();last.focus()}
    }else if(!inside||active===last){
        event.preventDefault();first.focus();
    }
}
/* ── v295 / v297 / v298: действия карточки в один ряд ──────────────────
 * В шапке: «Назначить опрос» (основная), «✦ ИИ-анализ» (акцентная),
 * «Журнал» и «Провести опрос».
 * v297: «ИИ-анализ» — действие уровня пациента (разбор по всем его опросам,
 * POST /api/analytics/patients/{id}/ai-analysis), поэтому видно на всей
 * карточке. Отдельной кнопки «Анализ от ИИ» на экране опроса больше нет —
 * кнопка ИИ одна. «Журнал» по-прежнему относится к открытому опросу и
 * появляется только на экране опроса (hdPatientSyncActions).
 * v298: кнопка ИИ живёт на ОСНОВНОЙ странице пациента («Сводка»/«Заметки»).
 * На экране опроса, в журнале, динамике и на приёме её нет: там «← К пациенту»,
 * «Журнал» и «Провести опрос», а разбор по всем опросам остаётся на основной
 * странице. Так кнопка одна и не «двоится» в шапке опроса.
 * v296: «Заметка» из ряда убрана (заметки живут на вкладке «Заметки»), а
 * «Удалить из пациентов» стало отдельной квадратной иконкой урны справа от
 * ряда — случайное удаление рядом с «Провести опрос» больше не грозит.
 */
function hdPatientSyncActions(){
    const root=hdPatientRoot();
    const state=__hdPatientState;
    if(!root||!state)return;
    const group=state.view==='survey'?hdPatientSurveyGroup():null;
    /* v298: «ИИ-анализ» — только на основной странице карточки («Сводка» /
       «Заметки», view=overview) и только врачу с серверной сессией
       (hdAiAnalysisAllowed). На экране опроса и прочих шагах кнопки нет. */
    const ai=root.querySelector('[data-hd-patient-ai]');
    if(ai){
        ai.hidden=state.view!=='overview'||!(typeof hdAiAnalysisAllowed==='function'
            &&hdAiAnalysisAllowed()&&typeof hdOpenPatientAiAnalysis==='function');
    }
    const journal=root.querySelector('[data-hd-survey-journal]');
    if(journal)journal.hidden=!group;
}
function hdPatientBindActions(root){
    if(!root)return;
    /* «Журнал» — прохождения открытого опроса. */
    const journal=root.querySelector('[data-hd-survey-journal]');
    if(journal)journal.addEventListener('click',()=>hdPatientSetView('journal'));
    /* v297: «ИИ-анализ» — по пациенту целиком (все его опросы), из любого
       экрана карточки. Один клик — один POST, автозапросов нет. */
    const ai=root.querySelector('[data-hd-patient-ai]');
    if(ai)ai.addEventListener('click',()=>{
        const state=__hdPatientState;
        if(!state)return;
        const patientId=String((state.patient&&state.patient.patientId)||'').trim();
        const patientName=hdPatientDetailDisplayName(state.patient||{},state.detail||{});
        hdOpenPatientAiAnalysis(patientId,patientName);
    });
    /* «Провести опрос»: на экране опроса — сразу этот опрос (та же кнопка, что
       была в карточке опроса), иначе — список опросов приёма. */
    const run=root.querySelector('[data-hd-patient-run]');
    if(run)run.addEventListener('click',()=>{
        const state=__hdPatientState;
        const group=state&&state.view==='survey'?hdPatientSurveyGroup():null;
        if(group&&group.templateId&&hdPatientSurveyCanRun(group)){
            hdPatientStartSurveyFromScreen(run);
            return;
        }
        hdPatientSetView('run');
    });
    /* v296: кнопки «Заметка» в шапке больше нет — заметку добавляет вкладка
       «Заметки» («Добавить заметку», hdPatientOpenNoteDialog). */
    const remove=root.querySelector('[data-hd-patient-remove]');
    if(remove)remove.addEventListener('click',async()=>{
        const state=__hdPatientState;
        if(!state)return;
        remove.disabled=true;
        const done=await hdClinicianRemovePatient(state.patient,remove);
        remove.disabled=false;
        if(done&&hdPatientScreenOpen())hdPatientClose();
    });
}
function hdPatientClose(options){
    const opts=options||{};
    const root=hdPatientRoot();
    if(root){
        document.removeEventListener('keydown',hdPatientOnKey);
        root.remove();
    }
    document.body.classList.remove('hd-patient-open');
    hdPatientBackdropInert(false);
    /* v296: наблюдатель ленивого монтирования графиков держит ссылки на блоки
       закрытого экрана — отпускаем их вместе с карточкой. */
    if(__hdQdynMountObserver){__hdQdynMountObserver.disconnect();__hdQdynMountObserver=null}
    /* Кэш панели вкладки принадлежит открытому пациенту. */
    __hdPatientPanelCache=null;
    __hdPatientState=null;
    __hdPatientUndoNote=null;
    /* v293: закрытая карточка уходит из адреса. keepUrl — закрытие по
       popstate (адрес уже правильный) и переход к другому пациенту. */
    if(opts.keepUrl!==true)hdCabinetUrlSync('replace');
    /* v191: «Главная» показывает очередь внимания и последние результаты из
       уже загруженных пациентов. Если карточку открыли с главной, после
       возврата перечитываем данные — прохождений могло стать больше. */
    if(opts.refresh!==false&&typeof __hdCabinetView!=='undefined'&&__hdCabinetView==='home'
        &&typeof hdCabinetRefresh==='function')hdCabinetRefresh();
    const restore=__hdPatientFocusReturn;
    __hdPatientFocusReturn=null;
    if(restore&&restore.isConnected){
        try{restore.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }
        return;
    }
    const list=document.getElementById('analyticsClientList');
    const firstRow=list?list.querySelector('.analytics-client-row'):null;
    if(firstRow){try{firstRow.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
}
function hdPatientOnKey(event){
    if(event.key==='Tab'){hdPatientTrapTab(event);return}
    if(event.key!=='Escape')return;
    const state=__hdPatientState;
    if(!state)return;
    /* Открыта модалка поверх карточки («Назначить опрос») — Esc закрывает её,
       а не слой: свой обработчик уже висит на document из hdClinicianOpenDialog. */
    if(document.querySelector('.modal-backdrop.open'))return;
    /* v295: меню «Ещё» убрано — все действия карточки в одном ряду шапки,
       поэтому Esc сразу закрывает карточку. */
    event.preventDefault();
    hdPatientBack();
}
/* «Назад»: шаг назад по истории самого слоя (опрос → карточка → список).
   v293: если этот слой открывали внутри кабинета, «Назад» — это история
   браузера: popstate вернёт предыдущее состояние из адреса, поэтому кнопка
   «Назад» в браузере и кнопка в шапке ведут себя одинаково. Без истории
   (карточку открыли по ссылке) работает прежний шаг внутри слоя. */
function hdPatientBack(){
    const state=__hdPatientState;
    if(!state)return;
    const from=state.view||'overview';
    if(__hdViewUrlDepth>0&&!__hdViewUrlQuiet){
        if(hdViewUrlBack(null))return;
    }
    if(from==='overview'){hdPatientClose();return}
    if(from==='survey'){hdPatientSetView('overview');return}
    if(from==='journal'){hdPatientSetView('survey');return}
    if(from==='dashboard'){hdPatientSetView('survey');return}
    if(from==='answers'){
        /* v188: ответы открываются из журнала и из прежней динамики —
           «Назад» возвращает туда, откуда пришли, а не всегда в дашборд. */
        const back=state.answersFrom||'survey';
        hdPatientSetView(back==='journal'?'journal':(back==='dashboard'?'dashboard':'survey'));
        return;
    }
    hdPatientSetView('overview');
}
function hdPatientSetView(view){
    const state=__hdPatientState;
    const root=hdPatientRoot();
    if(!state||!root)return;
    state.view=view||'overview';
    /* Вкладки рабочего места видны только на «Обзоре»/«Опросах»/«Заметках»;
       экран опроса и журнал — отдельные шаги, у них своя шапка «Назад». */
    hdPatientSyncTabs();
    /* v298: «ИИ-анализ» — действие основной страницы пациента и видно только
       там (врач + серверная сессия, view=overview); «Журнал» относится к
       открытому опросу, поэтому его видимость зависит от текущего экрана.
       Всё это — hdPatientSyncActions. */
    hdPatientSyncActions();
    const back=root.querySelector('[data-hd-patient-back]');
    if(back){
        const labels={overview:'← Назад',survey:'← К пациенту',journal:'← К опросу',dashboard:'← К опросу',run:'← К пациенту',fill:'← К пациенту'};
        if(state.view==='answers'){
            const from=state.answersFrom||'survey';
            labels.answers=from==='journal'?'← К журналу':(from==='dashboard'?'← К динамике':'← К опросу');
        }
        back.textContent=labels[state.view]||'← Назад';
    }
    const body=root.querySelector('[data-hd-patient-body]');
    if(!body)return;
    body.scrollTop=0;
    if(state.view==='overview')hdPatientRenderOverview(body);
    else if(state.view==='survey')hdPatientRenderSurvey(body);
    else if(state.view==='journal')hdPatientRenderJournal(body);
    else if(state.view==='dashboard')hdPatientRenderDashboard(body);
    else if(state.view==='answers')hdPatientRenderAnswers(body);
    else if(state.view==='run')hdPatientRenderRun(body);
    else if(state.view==='fill')hdPatientRenderFillView(body);
    /* v293: адрес следует за экраном. push — новый шаг истории (опрос, журнал,
       динамика), replace — шаг без нового состояния (ответы, приём). */
    hdCabinetUrlSync(state.view==='answers'||state.view==='run'||state.view==='fill'?'replace':'push');
}

async function hdClinicianOpenPatient(patient,fromRow,options){
    const opts=options||{};
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    if(!patient||!patient.patientId){hdToast('Пациент не выбран');return}

    /* Кто открыл карточку: при закрытии фокус вернётся на эту строку.
       Строка передаёт себя явно — клик из кода не двигает document.activeElement. */
    const opener=fromRow&&fromRow.focus?fromRow:document.activeElement;
    hdClinicianCloseDialogs();
    hdPatientClose({refresh:false,keepUrl:true});

    /* v286: имя в шапке — «Имя Фамилия» без почты; после загрузки detail
       подпись уточняется из profile.firstName/profile.secondName. */
    const name=hdPatientDisplayName(patient);
    const root=document.createElement('div');
    root.className='hd-patient-screen';
    root.id='hdPatientScreen';
    root.setAttribute('role','dialog');
    root.setAttribute('aria-modal','true');
    root.setAttribute('aria-label','Карточка пациента');
    root.innerHTML=
        '<header class="hd-patient-top">'
        +'<button class="hd-patient-back" data-hd-patient-back type="button">← Назад</button>'
        +'<div class="hd-patient-identity">'
        +'<span class="hd-patient-avatar" aria-hidden="true">'+escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<div class="hd-patient-identity-copy"><h2>'+escapeHtml(name)+'</h2>'
        /* v296: почты в шапке больше нет — врачу она не нужна. Под именем —
           подпись «Пациент с дд.мм.гггг · возраст · город» (hdPatientRenderHeader).
           ID пациента не выводится: он остаётся ключом в data-атрибутах
           (data-hd-patient-id / data-patient-id), чтобы код находил элемент, но
           врач не видел технический UUID. */
        +'<p class="hd-patient-identity-sub" data-hd-patient-sub hidden></p>'
        +'<span data-hd-patient-id data-patient-id="'+escapeHtml(String(patient.patientId))+'" hidden></span>'
        +'</div>'
        +'</div>'
        +'<div class="hd-patient-actions">'
        /* v295: все действия карточки — один ряд в шапке. Основная —
           «Назначить опрос», акцентная — «✦ ИИ-анализ», вторичные — «Журнал»
           и «Провести опрос».
           v297: кнопка ИИ одна и она про пациента, а не про опрос — разбор
           идёт по всем его опросам (POST /api/analytics/patients/{id}/
           ai-analysis).
           v298: кнопка видна только на основной странице пациента («Сводка» /
           «Заметки»): на экране опроса, в журнале и на приёме её нет, поэтому
           в шапке опроса не две ИИ-кнопки, а ни одной. Видимость по экрану,
           роли и серверной сессии задаёт hdPatientSyncActions
           (hdAiAnalysisAllowed + view=overview).
           «Журнал» относится к открытому опросу и появляется только на экране
           опроса. Меню «Ещё» убрано: короткие подписи помещаются в ряд, а
           полный смысл кнопки остался в title/aria-label.
           v296: «Заметка» из ряда убрана — заметки живут на вкладке «Заметки»
           («Добавить заметку» там же); «Удалить» вынесено из ряда отдельной
           квадратной иконкой справа (data-hd-patient-remove). */
        +'<button class="hd-patient-primary" data-hd-patient-assign type="button">Назначить опрос</button>'
        +'<button class="hd-patient-ai" data-hd-patient-ai type="button" hidden'
        +' title="'+escapeHtml(hdAiText('ИИ-анализ по всем опросам пациента','AI analysis across all the patient’s surveys'))+'"'
        +' aria-label="'+escapeHtml(hdAiText('ИИ-анализ по всем опросам пациента','AI analysis across all the patient’s surveys'))+'">'
        +'<span aria-hidden="true" class="hd-patient-ai-mark">✦</span>'
        +escapeHtml(hdAiText('ИИ-анализ','AI analysis'))+'</button>'
        +'<button class="hd-patient-secondary" data-hd-survey-journal type="button"'
        +' title="Журнал прохождений" aria-label="Журнал прохождений" hidden>Журнал</button>'
        +'<button class="hd-patient-secondary" data-hd-patient-run type="button"'
        +' title="Провести опрос на приёме" aria-label="Провести опрос на приёме">Провести опрос</button>'
        +'</div>'
        /* v296: «Удалить из пациентов» — отдельно от ряда, квадратная иконка
           урны справа. Подпись для скринридера и подсказка — в aria-label/title. */
        +'<button class="hd-patient-remove" data-hd-patient-remove type="button"'
        +' title="Удалить из пациентов" aria-label="Удалить из пациентов">'
        +'<svg aria-hidden="true" class="hd-patient-remove-icon" focusable="false"'
        +' viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor"'
        +' stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">'
        +'<path d="M4 7h16"></path>'
        +'<path d="M9.5 7V5.4a1.4 1.4 0 0 1 1.4-1.4h2.2a1.4 1.4 0 0 1 1.4 1.4V7"></path>'
        +'<path d="M6.4 7l.8 11.3a2 2 0 0 0 2 1.9h5.6a2 2 0 0 0 2-1.9L17.6 7"></path>'
        +'<path d="M10.4 11.2v5.4M13.6 11.2v5.4"></path>'
        +'</svg></button>'
        +'</header>'
        +'<div class="hd-patient-tabsbar" data-hd-patient-tabsbar>'+hdPatientTabsHtml()+'</div>'
        +'<div class="hd-patient-body" data-hd-patient-body>'
        +'<p class="hd-patient-loading">Загружаем данные пациента…</p>'
        +'</div>';
    document.body.appendChild(root);
    document.body.classList.add('hd-patient-open');
    document.addEventListener('keydown',hdPatientOnKey);
    hdPatientBackdropInert(true);
    __hdPatientFocusReturn=(opener&&opener.focus&&opener!==document.body)?opener:null;

    __hdPatientState={
        patient,
        detail:null,
        detailError:'',
        surveys:null,
        surveysError:'',
        /* v194: заметки грузятся с сервера в том же hdPatientRefresh.
           loading — запрос идёт, ready — ответ сервера, offline — показан кэш
           (сеть недоступна), error — сервер ответил ошибкой. */
        notesStatus:'loading',
        notesError:'',
        view:'overview',
        /* v191: вкладка рабочего места пациента — «Обзор / Опросы / Заметки».
           «Опрос → Назад» возвращает на ту вкладку, с которой открыли опрос. */
        tab:'overview',
        surveyTemplateId:null,
        surveyTitle:'',
        /* v188: кэш ответов по прохождениям, ключ — templateId. */
        surveyDetails:{},
        surveyLoadToken:0,
        surveyStartError:'',
        answersFrom:'survey',
        dashboardTemplateId:null,
        dashboardTitle:'',
        /* v190: месяц календаря прохождений на экране опроса. */
        calendar:null,
        answersItem:null,
        fill:null,
        /* v296: эпоха данных карточки. Кэш панели вкладки (hdPatientRenderOverview)
           сравнивает её, чтобы показать готовый DOM вместо пересборки; новые
           данные из hdPatientRefresh поднимают эпоху. */
        renderEpoch:0
    };
    __hdPatientUndoNote=null;

    root.querySelector('[data-hd-patient-back]').addEventListener('click',()=>hdPatientBack());
    root.querySelector('[data-hd-patient-assign]').addEventListener('click',()=>hdClinicianOpenAssign(patient));
    hdPatientBindActions(root);
    const tablist=root.querySelector('.hd-patient-tabs');
    if(tablist){
        tablist.addEventListener('click',event=>{
            const button=event.target.closest('[data-hd-patient-tab]');
            if(button)hdPatientSetTab(button.getAttribute('data-hd-patient-tab'));
        });
        tablist.addEventListener('keydown',hdPatientTabKeydown);
    }
    /* Фокус внутрь слоя: клавиатура сразу работает, Esc закрывает карточку. */
    try{root.querySelector('[data-hd-patient-back]').focus({preventScroll:true})}catch (_error) { console.warn('[hd] подавленное исключение', _error); }

    hdPatientRenderHeader();
    hdPatientSyncRunButton();
    /* v293: карточка — новый шаг истории. keepUrl — восстановление из адреса
       (popstate/F5): там адрес уже правильный, писать его заново нельзя. */
    if(opts.keepUrl!==true)hdCabinetUrlSync('push');
    /* Восстановление по адресу сразу открывает нужный экран: экран опроса или
       журнал. Данные прохождений подгрузятся — hdPatientRefresh перерисует
       текущий вид (state.view). */
    if(opts.view==='survey'){
        hdPatientOpenSurvey(opts.surveyTemplateId||null,'');
        if(opts.step==='journal'||opts.step==='dashboard')hdPatientSetView(opts.step);
    }
    await hdPatientRefresh();
}

/* v190: «Провести опрос» видна всегда. Если опубликованных опросов для
   заполнения на приёме (respondentCode clinician/mixed) нет, кнопка не прячется
   и не ведёт в никуда: она открывает экран «Провести опрос» с честным пустым
   состоянием и подсказкой, а title объясняет причину. */
async function hdPatientSyncRunButton(){
    const root=hdPatientRoot();
    if(!root)return;
    const button=root.querySelector('[data-hd-patient-run]');
    if(!button)return;
    button.hidden=false;
    button.removeAttribute('aria-hidden');
    button.disabled=false;
    const result=await hdClinicianLoadSurveys();
    if(!button.isConnected)return;
    const items=result&&result.ok&&Array.isArray(result.items)?result.items:[];
    const has=items.some(item=>{
        const respondent=String(item&&item.respondentCode||'').toLowerCase();
        return Number(item&&item.publishedVersionNumber)>0&&(respondent==='clinician'||respondent==='mixed');
    });
    button.setAttribute('data-hd-run-available',has?'1':'0');
    /* v296: подпись кнопки — полная («Провести опрос»), а title всегда объясняет,
       что кнопка делает на приёме; причина недоступности важнее. */
    button.setAttribute('title',has?'Провести опрос на приёме':HD_CABINET_NO_CLINICIAN_SURVEYS);
}

/* Данные карточки: профиль, прохождения и записи врача — три запроса
   параллельно. Заметки и приём (v194) идут через hdDoctorNotesLoad: она
   сначала отправляет офлайн-очередь, потом читает сервер и обновляет кэш. */
async function hdPatientRefresh(){
    const state=__hdPatientState;
    if(!state)return;
    const id=encodeURIComponent(state.patient.patientId);
    state.notesStatus='loading';
    const results=await Promise.all([
        hdApiRequest('GET','/api/clinician/patients/'+id),
        hdApiRequest('GET','/api/clinician/patients/'+id+'/surveys'),
        hdDoctorNotesLoad(state.patient.patientId)
    ]);
    if(!__hdPatientState)return; // слой уже закрыли

    const detail=results[0],surveys=results[1],records=results[2];

    if(detail.status===401||surveys.status===401)return;

    if(records&&records.unauthorized)return;

    if(records){
        if(records.ok){
            state.notesStatus='ready';
            state.notesError='';
        }else{
            state.notesStatus=records.offline?'offline':'error';
            state.notesError=records.message||'';
        }
    }

    if(detail.ok&&detail.payload&&typeof detail.payload==='object'){
        state.detail=detail.payload;
        state.detailError='';
    }else if(detail.status!==401){
        /* Старый backend без /patients/{id}: карточка живёт без профиля. */
        state.detail=null;
        state.detailError=hdClinicianErrorText(detail);
    }

    if(surveys.ok){
        state.surveys=Array.isArray(surveys.payload)?surveys.payload:[];
        state.surveysError='';
    }else if(surveys.status!==401){
        state.surveys=null;
        state.surveysError=hdClinicianErrorText(surveys);
    }

    hdPatientRenderHeader();
    /* v296: данные обновились — панель вкладки больше не актуальна. */
    state.renderEpoch=(state.renderEpoch||0)+1;
    hdPatientSetView(state.view);
}

/* Шапка: имя, подпись «пациент с … / возраст · город» и счётчики прохождений.
   v296: почта из шапки убрана — врачу она не нужна (адрес остаётся в данных
   пациента и в списке «Мои пациенты»). */
function hdPatientRenderHeader(){
    const root=hdPatientRoot(),state=__hdPatientState;
    if(!root||!state)return;
    const detail=state.detail||{};
    const patient=state.patient||{};

    const total=detail.total!=null?Number(detail.total):(Number(patient.total)||0);
    const completed=detail.completed!=null?Number(detail.completed):(Number(patient.completed)||0);

    const idEl=root.querySelector('[data-hd-patient-id]');
    if(idEl){
        const patientId=String(detail.patientId||patient.patientId||'');
        /* v225: ID — только ключ в data-атрибуте, без текста и без title. */
        idEl.dataset.patientId=patientId;
        idEl.removeAttribute('title');
        idEl.textContent='';
        idEl.setAttribute('hidden','');
    }

    /* v296: под именем — «Пациент с 12.03.2025 · 34 года · Москва». Части,
       которых нет в профиле, не выдумываются: нет ничего — подписи нет. */
    const subEl=root.querySelector('[data-hd-patient-sub]');
    if(subEl){
        const facts=hdPatientProfileFacts(detail,patient);
        const parts=[];
        if(facts.accepted)parts.push('Пациент с '+facts.accepted);
        const who=[facts.age,facts.city].filter(Boolean).join(' · ');
        if(who)parts.push(who);
        const text=parts.join(' · ');
        if(subEl.textContent!==text)subEl.textContent=text;
        if(text)subEl.removeAttribute('hidden');
        else subEl.setAttribute('hidden','');
    }

    /* v286: detail приносит profile.firstName/secondName — это полное имя
       пациента. Показываем «Имя Фамилия», если список отдал только почту или
       неполное displayName. */
    const displayName=hdPatientDetailDisplayName(patient,detail);
    const heading=root.querySelector('.hd-patient-identity-copy h2');
    if(heading&&heading.textContent!==displayName)heading.textContent=displayName;
    const avatar=root.querySelector('.hd-patient-avatar');
    if(avatar)avatar.textContent=hdClinicianInitials(displayName);

    const counters=root.querySelector('[data-hd-patient-counters]');
    if(counters){
        const unique=Array.isArray(state.surveys)?hdPatientGroupSurveys(state.surveys).length:null;
        /* v294: процента завершённости в шапке больше нет — это шум рядом с
           «завершено N», а те же числа уже в сводке под шапкой. */
        counters.innerHTML=
            '<span class="hd-patient-counter"><b>'+total+'</b><small>прохождений</small></span>'
            +'<span class="hd-patient-counter"><b>'+completed+'</b><small>завершено</small></span>'
            +(unique!=null?'<span class="hd-patient-counter"><b>'+unique+'</b><small>'+plural(unique,'опрос','опроса','опросов')+'</small></span>':'');
    }
}

/* ── v294: рабочее место пациента — вкладки «Сводка / Заметки» ──────
 * Под шапкой — вкладки (ARIA tabs, стрелки/Home/End, roving tabindex).
 * «Сводка» — единственный обзорный экран: кто пациент, данные профиля,
 * опросы с датами/статусами/мини-графиком, календарь и лента последних
 * изменений (v295: блок «Что сейчас» убран). Прежние «Обзор» и «Опросы»
 * дублировали друг друга — один список опросов искали в двух местах, поэтому
 * вкладка «Опросы» убрана. «Заметки» — отдельная рабочая вкладка врача.
 * Экран опроса, журнал и динамика — шаги внутри слоя: «Назад» возвращает на
 * ту вкладку, с которой их открыли (state.tab при переходе не меняется).
 */
const HD_PATIENT_TABS=[
    {key:'overview',label:'Сводка'},
    {key:'notes',label:'Заметки'}
];
function hdPatientTabsHtml(){
    return '<div class="hd-patient-tabs" role="tablist" aria-label="Разделы карточки пациента">'
        +HD_PATIENT_TABS.map(tab=>'<button class="hd-patient-tab'+(tab.key==='overview'?' active':'')+'"'
            +' data-hd-patient-tab="'+tab.key+'" id="hdPatientTabBtn-'+tab.key+'" role="tab"'
            +' aria-selected="'+(tab.key==='overview'?'true':'false')+'"'
            +' aria-controls="hdPatientTab-'+tab.key+'"'
            +' tabindex="'+(tab.key==='overview'?'0':'-1')+'" type="button">'+tab.label+'</button>').join('')
        +'</div>';
}
function hdPatientSyncTabs(){
    const root=hdPatientRoot(),state=__hdPatientState;
    if(!root||!state)return;
    const bar=root.querySelector('[data-hd-patient-tabsbar]');
    /* Вкладки принадлежат рабочему месту: на экране опроса их нет. */
    if(bar)bar.hidden=state.view!=='overview';
    Array.prototype.forEach.call(root.querySelectorAll('[data-hd-patient-tab]'),button=>{
        const active=button.getAttribute('data-hd-patient-tab')===state.tab;
        button.classList.toggle('active',active);
        button.setAttribute('aria-selected',active?'true':'false');
        button.tabIndex=active?0:-1;
    });
}
function hdPatientFocusTab(key){
    const root=hdPatientRoot();
    if(!root)return;
    const button=root.querySelector('[data-hd-patient-tab="'+key+'"]');
    if(!button)return;
    try{button.focus({preventScroll:true})}catch(e){try{button.focus()}catch (_error) { console.warn('[hd] подавленное исключение', _error); }}
}
function hdPatientSetTab(tab,focus){
    const state=__hdPatientState;
    if(!state)return;
    const key=HD_PATIENT_TABS.some(entry=>entry.key===tab)?tab:'overview';
    if(state.tab!==key){
        state.tab=key;
        if(state.view==='overview')hdPatientSetView('overview');
        else hdPatientSyncTabs();
    }
    if(focus)hdPatientFocusTab(key);
}
/* Стрелки/Home/End переключают вкладки с активацией — как в ARIA tabs. */
function hdPatientTabKeydown(event){
    const button=event.target&&event.target.closest?event.target.closest('[data-hd-patient-tab]'):null;
    if(!button)return;
    const keys=['ArrowRight','ArrowLeft','Home','End'];
    if(keys.indexOf(event.key)<0)return;
    event.preventDefault();
    const root=hdPatientRoot();
    const buttons=root?Array.prototype.slice.call(root.querySelectorAll('[data-hd-patient-tab]')):[];
    if(!buttons.length)return;
    let index=buttons.indexOf(button);
    if(event.key==='ArrowRight')index=(index+1)%buttons.length;
    else if(event.key==='ArrowLeft')index=(index-1+buttons.length)%buttons.length;
    else if(event.key==='Home')index=0;
    else index=buttons.length-1;
    hdPatientSetTab(buttons[index].getAttribute('data-hd-patient-tab'),true);
}
function hdPatientFocusControl(selector){
    const focus=()=>{
        const root=hdPatientRoot();
        if(!root)return;
        const el=root.querySelector(selector);
        if(!el)return;
        try{el.focus({preventScroll:true})}catch(e){try{el.focus()}catch (_error) { console.warn('[hd] подавленное исключение', _error); }}
    };
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(focus);
    else setTimeout(focus,0);
}

/* ── v194: заметки врача — сервер и локальный кэш ────────────────
 * Серверный источник правды: GET/POST/DELETE
 * /api/clinician/patients/{id}/notes.
 * localStorage остаётся кэшем (те же ключи, что в v191) и офлайн-очередью:
 *   healthdiary_doctor_notes_queue_v1  {patientId:{add:[note],remove:[serverId]}}
 * v197: дата следующего приёма — поле заметки (next_visit_date), отдельного
 * PUT /visit больше нет: очередь хранит дату вместе с текстом, поэтому
 * офлайн-заметка отправляется целиком.
 * При офлайне запись остаётся на устройстве и помечается pending; очередь
 * отправляется при следующем открытии карточки и по событию online.
 * Очередь помнит accountId: заметки одного врача не уходят в аккаунт
 * другого, если в этом браузере вошли под другим логином.
 * Повреждённый JSON не ломает кабинет: читаем как «записей нет».
 */
const HD_DOCTOR_NOTES_KEY='healthdiary_doctor_notes_v1';
const HD_DOCTOR_NOTES_QUEUE_KEY='healthdiary_doctor_notes_queue_v1';
const HD_DOCTOR_NOTES_OWNER_KEY='healthdiary_doctor_notes_owner_v1';
let __hdPatientUndoNote=null;

function hdDoctorStorageRead(key){
    try{
        const raw=localStorage.getItem(key);
        if(!raw)return {};
        const data=JSON.parse(raw);
        return data&&typeof data==='object'&&!Array.isArray(data)?data:{};
    }catch(e){
        return {};
    }
}
function hdDoctorStorageWrite(key,data){
    try{localStorage.setItem(key,JSON.stringify(data));return true}catch(e){return false}
}
function hdDoctorPatientKey(patientId){
    return String(patientId==null?'':patientId).trim();
}
function hdDoctorAccountId(){
    const session=typeof hdServerSession==='function'?hdServerSession():null;
    return String(session&&session.accountId||'');
}
/* Локальный id всегда с префиксом hd-note-: его нельзя спутать с UUID
   сервера и случайно отправить DELETE по несуществующей заметке. */
function hdDoctorNoteId(){
    try{if(typeof crypto!=='undefined'&&crypto&&crypto.randomUUID)return 'hd-note-'+crypto.randomUUID()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    return 'hd-note-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2,9);
}
function hdDoctorRecordUrl(patientId,suffix){
    return '/api/clinician/patients/'+encodeURIComponent(hdDoctorPatientKey(patientId))+(suffix||'');
}
function hdDoctorNotesSort(notes){
    return (Array.isArray(notes)?notes:[]).filter(note=>note&&String(note.text||'').trim()).map(note=>({
        id:String(note.id||''),
        text:String(note.text||'').trim(),
        createdAt:String(note.createdAt||''),
        nextVisitDate:hdDoctorVisitDateValue(note.nextVisitDate),
        pending:!!note.pending,
        accountId:String(note.accountId||'')
    })).sort((a,b)=>{
        const aTime=new Date(a.createdAt).getTime()||0;
        const bTime=new Date(b.createdAt).getTime()||0;
        return bTime-aTime;
    });
}
/* «Ориентировочная дата следующего приёма» в заметке: 'YYYY-MM-DD' или ''
   (поле не заполнено). Всё остальное — пустая дата, а не мусор в кэше. */
function hdDoctorVisitDateValue(value){
    const text=String(value==null?'':value).trim();
    return /^\d{4}-\d{2}-\d{2}$/.test(text)?text:'';
}
/* Заметка из ответа сервера; null — ответ без id или с пустым текстом. */
function hdDoctorNoteFromServer(payload,fallback){
    const data=payload&&typeof payload==='object'?payload:{};
    const id=String(data.id||(fallback&&fallback.id)||'').trim();
    const text=String(data.text==null?(fallback&&fallback.text||''):data.text).trim();
    if(!id||!text)return null;
    const nextVisitDate=hdDoctorVisitDateValue(
        data.nextVisitDate==null?(fallback&&fallback.nextVisitDate):data.nextVisitDate
    );
    return {
        id,
        text,
        createdAt:String(data.createdAt||(fallback&&fallback.createdAt)||''),
        nextVisitDate
    };
}
/* Заметки пациента из кэша, новые сверху; пустой текст и мусор отбрасываем.
   Кэш принадлежит аккаунту (HD_DOCTOR_NOTES_OWNER_KEY): вошедший под другим
   логином врач не увидит записи предыдущего. У кэша v191 владельца нет —
   его подхватывает первый вошедший и отправляет на сервер. */
function hdDoctorNotesOwnerRead(patientId){
    const key=hdDoctorPatientKey(patientId);
    if(!key)return '';
    const all=hdDoctorStorageRead(HD_DOCTOR_NOTES_OWNER_KEY);
    return String(all[key]||'');
}
function hdDoctorNotesList(patientId){
    const key=hdDoctorPatientKey(patientId);
    if(!key)return [];
    const owner=hdDoctorNotesOwnerRead(key);
    const account=hdDoctorAccountId();
    if(owner&&account&&owner!==account)return [];
    const all=hdDoctorStorageRead(HD_DOCTOR_NOTES_KEY);
    return hdDoctorNotesSort(Array.isArray(all[key])?all[key]:[]);
}
function hdDoctorNotesSave(patientId,notes){
    const key=hdDoctorPatientKey(patientId);
    if(!key)return false;
    const account=hdDoctorAccountId();
    if(account){
        const owners=hdDoctorStorageRead(HD_DOCTOR_NOTES_OWNER_KEY);
        owners[key]=account;
        hdDoctorStorageWrite(HD_DOCTOR_NOTES_OWNER_KEY,owners);
    }
    const all=hdDoctorStorageRead(HD_DOCTOR_NOTES_KEY);
    const list=hdDoctorNotesSort(notes);
    if(list.length)all[key]=list;
    else delete all[key];
    return hdDoctorStorageWrite(HD_DOCTOR_NOTES_KEY,all);
}
/* ── Очередь заметок ────────────────────────────────────────────── */
function hdDoctorNotesQueueEntry(patientId){
    const key=hdDoctorPatientKey(patientId);
    const all=hdDoctorStorageRead(HD_DOCTOR_NOTES_QUEUE_KEY);
    const entry=key&&all[key]&&typeof all[key]==='object'?all[key]:{};
    return {
        add:(Array.isArray(entry.add)?entry.add:[]).filter(item=>item&&item.text).map(item=>({
            id:String(item.id||''),
            text:String(item.text||''),
            createdAt:String(item.createdAt||''),
            nextVisitDate:hdDoctorVisitDateValue(item.nextVisitDate),
            accountId:String(item.accountId||'')
        })),
        remove:(Array.isArray(entry.remove)?entry.remove:[]).map(String).filter(Boolean)
    };
}
function hdDoctorNotesQueueSave(patientId,entry){
    const key=hdDoctorPatientKey(patientId);
    if(!key)return false;
    const all=hdDoctorStorageRead(HD_DOCTOR_NOTES_QUEUE_KEY);
    if(entry&&((entry.add&&entry.add.length)||(entry.remove&&entry.remove.length)))all[key]=entry;
    else delete all[key];
    return hdDoctorStorageWrite(HD_DOCTOR_NOTES_QUEUE_KEY,all);
}
function hdDoctorNotesQueueAdd(patientId,note){
    const key=hdDoctorPatientKey(patientId);
    if(!key||!note||!note.text)return false;
    const entry=hdDoctorNotesQueueEntry(key);
    entry.add.push({
        id:String(note.id||''),
        text:String(note.text||''),
        createdAt:String(note.createdAt||''),
        nextVisitDate:hdDoctorVisitDateValue(note.nextVisitDate),
        accountId:String(note.accountId||hdDoctorAccountId()||'')
    });
    return hdDoctorNotesQueueSave(key,entry);
}
function hdDoctorNotesQueueUnqueueAdd(patientId,noteId){
    const key=hdDoctorPatientKey(patientId);
    const entry=hdDoctorNotesQueueEntry(key);
    entry.add=entry.add.filter(item=>item.id!==String(noteId||''));
    return hdDoctorNotesQueueSave(key,entry);
}
function hdDoctorNotesQueueRemoveServer(patientId,serverId){
    const key=hdDoctorPatientKey(patientId);
    if(!key||!serverId)return false;
    const entry=hdDoctorNotesQueueEntry(key);
    if(entry.remove.indexOf(String(serverId))<0)entry.remove.push(String(serverId));
    return hdDoctorNotesQueueSave(key,entry);
}
function hdDoctorNotesQueuePending(patientId){
    const entry=hdDoctorNotesQueueEntry(patientId);
    return entry.add.length+entry.remove.length;
}
/* ── Отправка очереди ───────────────────────────────────────────── */
async function hdDoctorNotesSync(patientId){
    const key=hdDoctorPatientKey(patientId);
    if(!key)return {ok:false,offline:true};
    const account=hdDoctorAccountId();
    const entry=hdDoctorNotesQueueEntry(key);
    let offline=false;

    while(entry.remove.length){
        const serverId=entry.remove[0];
        const result=await hdApiRequest('DELETE',hdDoctorRecordUrl(key,'/notes/'+encodeURIComponent(serverId)));
        if(result.status===401)return {ok:false,offline:false,unauthorized:true};
        if(result.ok||result.status===404){
            /* 404 — заметки уже нет (удалена на другом устройстве): считаем,
               что цель достигнута. */
            entry.remove.shift();
            hdDoctorNotesQueueSave(key,entry);
            continue;
        }
        if(result.offline||result.status>=500){offline=true;break}
        entry.remove.shift();
        hdDoctorNotesQueueSave(key,entry);
    }

    while(!offline&&entry.add.length){
        const item=entry.add[0];
        if(item.accountId&&account&&item.accountId!==account){
            /* Запись другого аккаунта этого браузера — не отправляем и не
               удаляем: она уйдёт, когда войдут им. Переставляем в конец,
               иначе она навсегда блокирует очередь текущего врача. */
            entry.add.push(entry.add.shift());
            if(!entry.add.some(other=>!other.accountId||other.accountId===account)){
                hdDoctorNotesQueueSave(key,entry);
                break;
            }
            continue;
        }
        const result=await hdApiRequest('POST',hdDoctorRecordUrl(key,'/notes'),hdDoctorNoteRequestBody(item));
        if(result.status===401)return {ok:false,offline:false,unauthorized:true};
        if(result.ok){
            const saved=hdDoctorNoteFromServer(result.payload,item);
            if(saved){
                const list=hdDoctorNotesList(key).filter(note=>note.id!==item.id&&note.id!==saved.id);
                hdDoctorNotesSave(key,hdDoctorNotesSort([saved].concat(list)));
            }
            entry.add.shift();
            hdDoctorNotesQueueSave(key,entry);
            continue;
        }
        if(result.offline||result.status>=500){offline=true;break}
        /* 400/403: повтор не поможет — из очереди убираем, запись остаётся
           в кэше с пометкой pending, чтобы данные не пропали молча. */
        entry.add.shift();
        hdDoctorNotesQueueSave(key,entry);
    }

    return {ok:!offline,offline};
}
/* Тело POST заметки: текст и необязательная дата следующего приёма.
   null вместо пустой строки — «даты нет», как ждёт сервер. */
function hdDoctorNoteRequestBody(note){
    const data=note&&typeof note==='object'?note:{};
    const date=hdDoctorVisitDateValue(data.nextVisitDate);
    return {text:String(data.text||''),nextVisitDate:date||null};
}
/* Локальные заметки, которых нет на сервере (v191 и офлайн-записи),
   отправляем по одной: миграция localStorage → сервер при первой загрузке. */
async function hdDoctorNotesMigrate(patientId,serverNotes){
    const key=hdDoctorPatientKey(patientId);
    const account=hdDoctorAccountId();
    const local=hdDoctorNotesList(key);
    const missing=local.filter(note=>!serverNotes.some(item=>item.id===note.id)).slice(0,20);
    const added=[],leftLocal=[];
    if(!missing.length)return {added,leftLocal,offline:false,unauthorized:false};
    let offline=false;
    for(const note of missing){
        if(note.accountId&&account&&note.accountId!==account){
            leftLocal.push(note);
            continue;
        }
        const result=await hdApiRequest('POST',hdDoctorRecordUrl(key,'/notes'),hdDoctorNoteRequestBody(note));
        if(result.status===401)return {added,leftLocal,offline:false,unauthorized:true};
        if(result.ok){
            const saved=hdDoctorNoteFromServer(result.payload,note);
            if(saved)added.push(saved);
            continue;
        }
        if(result.offline||result.status>=500)offline=true;
        leftLocal.push({...note,pending:true});
    }
    return {added,leftLocal,offline,unauthorized:false};
}
/* Полная загрузка вкладки: очередь → GET → миграция. Кэш не стирается
   ошибкой: при офлайне возвращаются сохранённые записи. */
async function hdDoctorNotesLoad(patientId){
    const key=hdDoctorPatientKey(patientId);
    const empty={ok:false,offline:false,notes:hdDoctorNotesList(key)};
    if(!key)return {...empty,message:'Пациент не выбран'};

    const syncedNotes=await hdDoctorNotesSync(key);
    if(syncedNotes.unauthorized)return {...empty,unauthorized:true};

    const result=await hdApiRequest('GET',hdDoctorRecordUrl(key,'/notes'));
    if(result.status===401)return {...empty,unauthorized:true};
    if(!result.ok){
        return {
            ok:false,
            offline:!!(result.offline||result.status>=500),
            message:hdClinicianErrorText(result),
            notes:hdDoctorNotesList(key)
        };
    }

    const payload=result.payload&&typeof result.payload==='object'?result.payload:{};
    const serverNotes=(Array.isArray(payload.notes)?payload.notes:[])
        .map(note=>hdDoctorNoteFromServer(note))
        .filter(Boolean);
    const migrated=await hdDoctorNotesMigrate(key,serverNotes);
    if(migrated.unauthorized)return {...empty,unauthorized:true};

    const notes=hdDoctorNotesSort(serverNotes.concat(migrated.added).concat(migrated.leftLocal));
    hdDoctorNotesSave(key,notes);

    return {
        ok:true,
        offline:!!migrated.offline,
        notes,
        pending:notes.filter(note=>note.pending).length
    };
}
/* ── Действия из интерфейса ───────────────────────────────────────
 * v197: дата следующего приёма больше не назначается отдельно — она живёт
 * в заметке (необязательное поле диалога «Добавить заметку») и уходит на
 * сервер вместе с текстом. Поэтому офлайн-очередь заметки хранит и дату:
 * запись без сети отправляется целиком, дата не теряется. */
async function hdPatientNoteAdd(patientId,text,nextVisitDate){
    const key=hdDoctorPatientKey(patientId);
    const value=String(text==null?'':text).trim();
    if(!value)return {ok:false,error:'Введите текст заметки'};
    if(!key)return {ok:false,error:'Пациент не выбран'};
    const date=hdDoctorVisitDateValue(nextVisitDate);
    const body={text:value,nextVisitDate:date||null};
    const result=await hdApiRequest('POST',hdDoctorRecordUrl(key,'/notes'),body);
    if(result.ok){
        const saved=hdDoctorNoteFromServer(result.payload,{text:value,createdAt:new Date().toISOString(),nextVisitDate:date});
        if(!saved)return {ok:false,error:'Сервер вернул некорректный ответ'};
        hdDoctorNotesSave(key,hdDoctorNotesSort([saved].concat(hdDoctorNotesList(key))));
        hdDoctorNotesQueueUnqueueAdd(key,saved.id);
        return {ok:true,note:saved,offline:false};
    }
    if(result.status===401||result.offline||result.status>=500){
        const note={
            id:hdDoctorNoteId(),text:value,createdAt:new Date().toISOString(),
            nextVisitDate:date,pending:true,accountId:hdDoctorAccountId()
        };
        hdDoctorNotesSave(key,hdDoctorNotesSort([note].concat(hdDoctorNotesList(key))));
        hdDoctorNotesQueueAdd(key,note);
        return {
            ok:true,
            note,
            offline:true,
            message:result.status===401?'Сессия истекла — заметка сохранена локально':'Сохранено локально, отправим позже'
        };
    }
    /* 400/403: закрывать диалог нельзя — текст ещё не сохранён нигде. */
    return {ok:false,error:hdClinicianErrorText(result)};
}
async function hdPatientNoteDelete(patientId,note){
    const key=hdDoctorPatientKey(patientId);
    if(!key||!note)return {ok:false,error:'Заметка не выбрана'};
    const isLocal=!!note.pending||!HD_SERVER_UUID_RE.test(String(note.id||''));
    hdDoctorNotesSave(key,hdDoctorNotesList(key).filter(item=>item.id!==note.id));
    if(isLocal){
        hdDoctorNotesQueueUnqueueAdd(key,note.id);
        return {ok:true,offline:false};
    }
    const result=await hdApiRequest('DELETE',hdDoctorRecordUrl(key,'/notes/'+encodeURIComponent(note.id)));
    if(result.ok||result.status===404)return {ok:true,offline:false};
    if(result.status===401||result.offline||result.status>=500){
        hdDoctorNotesQueueRemoveServer(key,note.id);
        return {ok:true,offline:true};
    }
    /* 400/403: на сервере заметка осталась — возвращаем её в кэш, иначе
       список на экране теряет запись, которая на самом деле жива. */
    hdDoctorNotesSave(key,hdDoctorNotesSort([note].concat(hdDoctorNotesList(key))));
    return {ok:false,error:hdClinicianErrorText(result)};
}
async function hdPatientNoteRestore(patientId,note){
    const key=hdDoctorPatientKey(patientId);
    if(!key||!note)return {ok:false,error:'Заметка не выбрана'};
    const localNote={
        id:hdDoctorNoteId(),
        text:String(note.text||'').trim(),
        createdAt:String(note.createdAt||new Date().toISOString()),
        nextVisitDate:hdDoctorVisitDateValue(note.nextVisitDate),
        pending:true,
        accountId:hdDoctorAccountId()
    };
    if(!localNote.text)return {ok:false,error:'Заметка пустая'};
    /* Оптимистично показываем сразу — кнопка «Вернуть» должна возвращать
       запись даже без сети. */
    hdDoctorNotesSave(key,hdDoctorNotesSort([localNote].concat(hdDoctorNotesList(key))));
    const result=await hdApiRequest('POST',hdDoctorRecordUrl(key,'/notes'),hdDoctorNoteRequestBody(localNote));
    if(result.ok){
        const saved=hdDoctorNoteFromServer(result.payload,localNote);
        if(saved){
            hdDoctorNotesSave(key,hdDoctorNotesSort([saved].concat(
                hdDoctorNotesList(key).filter(item=>item.id!==localNote.id)
            )));
        }
        return {ok:true,offline:false};
    }
    if(result.status===401||result.offline||result.status>=500){
        hdDoctorNotesQueueAdd(key,localNote);
        return {ok:true,offline:true};
    }
    hdDoctorNotesSave(key,hdDoctorNotesList(key).filter(item=>item.id!==localNote.id));
    return {ok:false,error:hdClinicianErrorText(result)};
}
async function hdDoctorSyncOnReconnect(){
    if(typeof hdServerSession==='function'&&hdServerSession()){
        const panel=document.getElementById('hdProfilePanelProfile');
        if(panel&&!panel.hidden)hdDoctorProfileLoad();
        else hdDoctorProfileFlush();
    }
    if(hdPatientScreenOpen())hdPatientRefresh();
}
window.addEventListener('online',()=>{hdDoctorSyncOnReconnect()});
/* Дата приёма в заметке: 'YYYY-MM-DD' → «12.11.2026», пусто — пустая строка. */
function hdDoctorNoteVisitLabel(date){
    const value=hdDoctorVisitDateValue(date);
    return value?hdClinicianDate(value):'';
}
function hdDoctorNoteMoment(iso){
    const date=iso?new Date(iso):null;
    if(!date||isNaN(date.getTime()))return 'Дата не указана';
    const day=String(date.getDate()).padStart(2,'0');
    const month=String(date.getMonth()+1).padStart(2,'0');
    const hours=String(date.getHours()).padStart(2,'0');
    const minutes=String(date.getMinutes()).padStart(2,'0');
    return day+'.'+month+'.'+date.getFullYear()+', '+hours+':'+minutes;
}

/* ── Вид «карточка»: вкладки рабочего места ─────────────────────── */

/* v296: панель вкладки кэшируется. Переключение «Сводка ↔ Заметки» раньше
   каждый раз собирало панель заново (7 перерисовок, ~30 мс и просадка кадров),
   хотя данные те же. Кэш живёт до ближайшей перезагрузки данных: hdPatientRefresh
   поднимает state.renderEpoch, и совпадение ключа «вкладка + эпоха» разрешает
   показать готовый DOM без пересборки. */
let __hdPatientPanelCache=null;
function hdPatientRenderOverview(body){
    const state=__hdPatientState;
    if(!body||!state)return;
    if(!HD_PATIENT_TABS.some(entry=>entry.key===state.tab))state.tab='overview';

    const cacheKey=state.tab+'|'+(state.renderEpoch||0);
    if(__hdPatientPanelCache&&__hdPatientPanelCache.key===cacheKey
        &&__hdPatientPanelCache.node&&!__hdPatientPanelCache.node.isConnected){
        body.innerHTML='';
        body.appendChild(__hdPatientPanelCache.node);
        hdPatientSyncTabs();
        return;
    }

    body.innerHTML='';
    const panel=document.createElement('div');
    panel.className='hd-patient-tabpanel';
    panel.id='hdPatientTab-'+state.tab;
    panel.setAttribute('role','tabpanel');
    panel.setAttribute('aria-labelledby','hdPatientTabBtn-'+state.tab);
    panel.setAttribute('data-hd-patient-panel',state.tab);

    if(state.tab==='notes'){
        panel.appendChild(hdPatientNotesCard());
    }else{
        if(state.detailError){
            const error=document.createElement('p');
            error.className='hd-patient-error';
            error.textContent=state.detailError;
            panel.appendChild(error);
        }
        /* v295: порядок чтения — шапка → сводка по человеку → данные пациента
           → опросы; справа — календарь и лента последних изменений. Блока
           «Что сейчас» больше нет: выдуманных клинических оценок здесь и не
           было, а его лента переехала в отдельную карточку. */
        panel.appendChild(hdPatientSummaryCard());
        const grid=document.createElement('div');
        grid.className='hd-patient-summary-grid';
        const main=document.createElement('div');
        main.className='hd-patient-summary-main';
        main.appendChild(hdPatientProfileCard());
        main.appendChild(hdPatientSurveysCard());
        const side=document.createElement('div');
        side.className='hd-patient-summary-side';
        side.appendChild(hdPatientCalendarCard());
        const recent=hdPatientRecentCard();
        if(recent)side.appendChild(recent);
        grid.appendChild(main);
        grid.appendChild(side);
        panel.appendChild(grid);
    }
    body.appendChild(panel);
    __hdPatientPanelCache={key:cacheKey,node:panel};
    hdPatientSyncTabs();
    hdPatientBindCalendarCards();
}

/* ── v294: сводка по пациенту ─────────────────────────────────────
 * Первая карточка отвечает «кто это»: имя, возраст и город из профиля,
 * «пациент с дд.мм.гггг» (acceptedAt — дата согласия), почта и короткие
 * факты. Акцент — на человеке, а не на технических счётчиках: врач открыл
 * карточку и сразу понимает, с кем работает.
 */
function hdPatientAcceptedDate(detail,patient){
    const value=String((detail&&detail.acceptedAt)||(patient&&patient.acceptedAt)||'');
    if(!value)return '';
    return hdClinicianDate(value.slice(0,10));
}
/* v296: возраст, город и дата согласия — одни и те же факты в шапке и в
   сводке. Возраст приходит числом («34») или строкой («34 года»); число
   получает правильную форму слова, строка показывается как есть. */
function hdPatientProfileFacts(detail,patient){
    const profile=(detail&&detail.profile)||null;
    const ageRaw=String(profile&&profile.age!=null?profile.age:'').replace(/\s+/g,' ').trim();
    const ageNumber=Number(ageRaw);
    const age=!ageRaw?'':(isFinite(ageNumber)&&ageNumber>0
        ?ageNumber+' '+plural(ageNumber,'год','года','лет')
        :ageRaw);
    const city=String((profile&&profile.placeOfInhabit)||'').replace(/\s+/g,' ').trim();
    return {age,city,accepted:hdPatientAcceptedDate(detail,patient)};
}
function hdPatientSummaryCard(){
    const state=__hdPatientState||{};
    const patient=state.patient||{};
    const detail=state.detail||{};
    const profile=detail.profile||null;
    const name=hdPatientDetailDisplayName(patient,detail);
    const person=hdPatientProfileFacts(detail,patient);
    const meta=[];
    if(person.age)meta.push(person.age);
    if(person.city)meta.push(person.city);
    if(person.accepted)meta.push('Пациент с '+person.accepted);

    const items=Array.isArray(state.surveys)?hdPatientPastPassages(state.surveys):null;
    const groups=Array.isArray(state.surveys)?hdPatientGroupSurveys(state.surveys):[];
    const total=items?items.length:null;
    const completed=items
        ?items.filter(item=>String(item.statusCode||item.status||'').toLowerCase()==='completed').length
        :null;
    const last=items&&items.length
        ?items.slice().sort((a,b)=>hdPatientSortKey(b)-hdPatientSortKey(a))[0]
        :null;
    const lastLabel=last?hdClinicianMoment(last):'';
    const facts=[
        {label:'опросов',value:groups.length},
        {label:'прохождений',value:total==null?'—':total},
        {label:'завершено',value:completed==null?'—':completed},
        {label:'последняя активность',value:lastLabel||'—'}
    ];

    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-summary-card';
    card.setAttribute('data-hd-patient-summary','');
    card.innerHTML='<div class="hd-patient-summary-identity">'
        +'<span class="hd-patient-summary-avatar" aria-hidden="true">'+escapeHtml(hdClinicianInitials(name))+'</span>'
        +'<div class="hd-patient-summary-copy"><h3>'+escapeHtml(name)+'</h3>'
        +(meta.length
            ?'<p class="hd-patient-summary-meta">'+escapeHtml(meta.join(' · '))+'</p>'
            :'<p class="hd-patient-summary-meta">Возраст и город не указаны</p>')
        +'</div>'
        +'<dl class="hd-patient-summary-facts">'
        +facts.map(fact=>'<div class="hd-patient-summary-fact"><dt>'+escapeHtml(fact.label)
            +'</dt><dd>'+escapeHtml(String(fact.value))+'</dd></div>').join('')
        +'</dl></div>'
        +(profile?'':'<p class="hd-patient-hint hd-patient-summary-note">Профиль не заполнен в приложении.</p>');
    return card;
}

/* ── v295: «Последние изменения» — лента без блока «Что сейчас» ────
 * До четырёх свежих прохождений по всем опросам, клик открывает опрос.
 * Раньше лента была нижней частью карточки «Что сейчас» вместе с очередью
 * внимания; блок «Что сейчас» убран целиком, а лента осталась отдельной
 * карточкой правой колонки — очередь изменений не потерялась.
 */
function hdPatientGroupForItem(groups,item){
    if(!item)return null;
    const list=Array.isArray(groups)?groups:[];
    return list.find(group=>(group.items||[]).indexOf(item)>=0)||null;
}
function hdPatientRecentCard(){
    const state=__hdPatientState||{};
    /* Пока прохождения грузятся (или сервер ответил ошибкой), ленты нет:
       календарь справа уже показывает состояние загрузки. */
    if(!Array.isArray(state.surveys))return null;
    const items=hdPatientPastPassages(state.surveys)
        .slice().sort((a,b)=>hdPatientSortKey(b)-hdPatientSortKey(a)).slice(0,4);
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-recent-card';
    card.setAttribute('data-hd-patient-recent','');
    card.innerHTML='<div class="hd-patient-card-head"><div><span>ИЗМЕНЕНИЯ</span>'
        +'<h3>Последние изменения</h3></div></div>';
    if(!items.length){
        card.insertAdjacentHTML('beforeend','<p class="hd-patient-hint">Прохождений пока нет.</p>');
        return card;
    }
    const groups=hdPatientGroupSurveys(state.surveys);
    card.insertAdjacentHTML('beforeend','<div class="hd-patient-recent">'
        +items.map(item=>'<button class="hd-patient-change" type="button">'
            +'<span class="hd-patient-change-date">'+escapeHtml(hdClinicianDate(item.date||''))+'</span>'
            +'<span class="hd-patient-change-copy"><b>'+escapeHtml(String(item.title||'Опрос'))+'</b></span>'
            +'<span class="hd-patient-status '+hdClinicianStatusClass(item.statusCode,item.status)+'">'
            +escapeHtml(hdClinicianStatusLabel(item.statusCode,item.status))+'</span>'
            +'<span class="hd-patient-arrow" aria-hidden="true">→</span></button>').join('')+'</div>');
    Array.prototype.forEach.call(card.querySelectorAll('.hd-patient-change'),(button,index)=>{
        const item=items[index];
        button.addEventListener('click',()=>{
            const group=hdPatientGroupForItem(groups,item);
            if(!group)return;
            hdPatientOpenSurvey(group.templateId||group.key,group.title);
        });
    });
    return card;
}

/* ── v294: календарь прохождений пациента ────────────────────────
 * На «Сводке» — общий календарь по всем опросам: день с прохождением
 * подсвечен, клик показывает, какие опросы в этот день, и открывает нужный.
 * На экране опроса календарь остаётся по одному опросу, с «Журналом».
 */
function hdPatientCalendarCard(){
    const state=__hdPatientState||{};
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-calendar-card';
    card.setAttribute('data-hd-patient-calendar-card','');
    card.innerHTML='<div class="hd-patient-card-head"><div><span>КАЛЕНДАРЬ</span>'
        +'<h3>Прохождения по дням</h3></div></div>';
    const box=document.createElement('div');
    box.className='hd-patient-calendar';
    box.setAttribute('data-hd-patient-calendar','');
    if(state.surveysError){
        box.innerHTML='<p class="hd-patient-error">'+escapeHtml(state.surveysError)+'</p>';
    }else if(state.surveys===null){
        box.innerHTML='<p class="hd-patient-loading">Загружаем календарь…</p>';
    }else{
        box.innerHTML=hdPatientCalendarHtml(hdPatientCalendarGroup(),{surveyTitles:true,journal:false,kicker:false});
    }
    card.appendChild(box);
    return card;
}
/* Календарь на «Сводке» строится по всем прохождениям, а на экране опроса —
   по одной группе. Одна функция данных для календаря и его перерисовки. */
function hdPatientCalendarGroup(){
    const state=__hdPatientState;
    if(!state)return {items:[]};
    if(state.view==='survey')return hdPatientSurveyGroup()||{items:[]};
    if(!Array.isArray(state.surveys))return {items:[]};
    const items=hdPatientPastPassages(state.surveys)
        .slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
    return {
        key:'patient',
        templateId:null,
        title:'',
        items:items,
        count:items.length,
        completed:items.filter(item=>String(item.statusCode||item.status||'').toLowerCase()==='completed').length,
        latest:items[items.length-1]||{}
    };
}
/* Привязка календарей после перерисовки «Сводки»: на экране опроса календарь
   привязывает hdPatientRenderSurvey, здесь — календарь сводки. */
function hdPatientBindCalendarCards(){
    const root=hdPatientRoot();
    if(!root)return;
    const group=hdPatientCalendarGroup();
    Array.prototype.forEach.call(root.querySelectorAll('[data-hd-patient-calendar]'),box=>{
        if(!box.querySelector('.hd-cal-grid'))return;
        hdPatientCalendarBind(box,group,{surveyTitles:true,journal:false});
    });
}

/* ── v294: мини-график динамики на карточке опроса ───────────────
 * Точки — прохождения группы по датам, высота — число ответов в каждом.
 * Данные уже загружены (GET /patients/{id}/surveys), новых запросов нет.
 * Это динамика активности, а не медицинская шкала: баллов в API пациента
 * нет, поэтому выдумывать «тренд состояния» нельзя.
 */
function hdPatientSparkline(group){
    const items=(group&&Array.isArray(group.items)?group.items:[])
        .filter(item=>item&&hdPatientPassageDate(item))
        .slice(-8);
    const values=items.map(item=>Number(item.questionsAnswered)||0);
    if(!values.length)return '';
    const width=84,height=30,pad=3;
    const max=Math.max.apply(null,values);
    const min=Math.min.apply(null,values);
    const span=max-min||1;
    const step=values.length>1?(width-2*pad)/(values.length-1):0;
    const coords=values.map((value,index)=>{
        const x=values.length>1?pad+step*index:width/2;
        const y=pad+(height-2*pad)*(1-(value-min)/span);
        return [x,y];
    });
    const line=coords.map((point,index)=>(index?'L':'M')+point[0].toFixed(1)+' '+point[1].toFixed(1)).join(' ');
    const last=coords[coords.length-1];
    const area=values.length>1
        ?'<path class="hd-patient-spark-area" d="'+line+' L'+last[0].toFixed(1)+' '+height
            +' L'+coords[0][0].toFixed(1)+' '+height+' Z"></path>'
        :'';
    return '<svg class="hd-patient-spark-svg" viewBox="0 0 '+width+' '+height+'"'
        +' role="img" aria-label="'+escapeHtml('Динамика ответов по прохождениям')+'">'
        +area
        +'<path class="hd-patient-spark-line" d="'+line+'"></path>'
        +'<circle class="hd-patient-spark-dot" cx="'+last[0].toFixed(1)+'" cy="'+last[1].toFixed(1)+'" r="2.4"></circle>'
        +'</svg>';
}

/* ── Вкладка «Заметки»: записи врача с сервера ─────────────────── */

function hdPatientNoteRow(note){
    const row=document.createElement('article');
    row.className='hd-note';
    row.setAttribute('data-hd-note-id',note.id);
    const date=hdDoctorNoteMoment(note.createdAt);
    /* v197: ориентировочная дата следующего приёма — рядом с датой заметки,
       только если врач её указал. */
    const visit=hdDoctorNoteVisitLabel(note.nextVisitDate);
    row.innerHTML='<div class="hd-note-head">'
        +'<span class="hd-note-author">Вы</span>'
        +'<time class="hd-note-date">'+escapeHtml(date)+'</time>'
        +(visit?'<span class="hd-note-next">'+escapeHtml('Следующий приём: '+visit)+'</span>':'')
        +(note.pending?'<span class="hd-note-pending">ждёт отправки</span>':'')
        +'<button class="hd-note-delete" type="button" aria-label="Удалить заметку от '+escapeHtml(date)+'"'
        +' title="Удалить заметку" data-hd-note-delete>Удалить</button></div>'
        +'<p class="hd-note-text">'+escapeHtml(note.text)+'</p>';
    const remove=row.querySelector('[data-hd-note-delete]');
    if(remove)remove.addEventListener('click',()=>hdPatientDeleteNote(note));
    return row;
}
async function hdPatientDeleteNote(note){
    const state=__hdPatientState;
    if(!state||!note)return;
    const patientId=state.patient.patientId;
    const result=await hdPatientNoteDelete(patientId,note);
    if(!result.ok){
        hdToast(result.error||'Не удалось удалить заметку');
        return;
    }
    __hdPatientUndoNote={patientId:String(patientId||''),note};
    hdToast(result.offline
        ?'Заметка удалена на устройстве — на сервере удалим при подключении'
        :'Заметка удалена');
    hdPatientSetView(state.view);
    hdPatientFocusControl('[data-hd-note-undo]');
}
/* Подпись вкладки честная: где данные и что ещё не ушло на сервер. */
function hdPatientNotesHint(state,queued){
    if(state.notesStatus==='offline'){
        return 'Сервер недоступен — показаны записи, сохранённые на устройстве. Новые заметки и удаления отправятся, когда появится связь.';
    }
    if(state.notesStatus==='error'){
        return 'Не удалось загрузить заметки с сервера: показаны сохранённые на устройстве.';
    }
    if(queued){
        return 'Есть записи, которые ещё не отправлены на сервер: отправим при подключении.';
    }
    return 'Заметки сохраняются на сервере — их видите только вы.';
}
function hdPatientNotesCard(){
    const state=__hdPatientState||{};
    const patientId=state.patient&&state.patient.patientId;
    const notes=hdDoctorNotesList(patientId);
    const queued=hdDoctorNotesQueuePending(patientId);
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-notes';
    card.setAttribute('data-hd-patient-notes','');
    card.innerHTML='<div class="hd-patient-card-head hd-patient-card-head-row">'
        +'<div><span>ЗАМЕТКИ ВРАЧА</span><h3>Заметки по пациенту</h3></div>'
        +'<button class="hd-patient-secondary" data-hd-note-add type="button">Добавить заметку</button>'
        +'</div>'
        +'<p class="hd-patient-note-hint" data-hd-notes-hint>'+escapeHtml(hdPatientNotesHint(state,queued))+'</p>'
        +((state.notesStatus==='error'&&state.notesError)
            ?'<p class="hd-patient-error">'+escapeHtml(state.notesError)+'</p>'
            :'');

    const list=document.createElement('div');
    list.className='hd-note-list';
    if(state.notesStatus==='loading'&&!notes.length){
        list.innerHTML='<p class="hd-patient-loading">Загружаем заметки…</p>';
    }else if(!notes.length){
        list.innerHTML='<div class="hd-patient-section-empty"><b>Заметок пока нет</b>'
            +'<small>Добавьте вывод по приёму — заметка сохранится на сервере.</small></div>';
    }else{
        notes.forEach(note=>list.appendChild(hdPatientNoteRow(note)));
    }
    card.appendChild(list);

    if(__hdPatientUndoNote&&__hdPatientUndoNote.patientId===String(patientId||'')){
        const undo=document.createElement('div');
        undo.className='hd-note-undo';
        undo.setAttribute('role','status');
        undo.innerHTML='<span>Заметка удалена.</span>'
            +'<button type="button" data-hd-note-undo>Вернуть</button>';
        const button=undo.querySelector('[data-hd-note-undo]');
        if(button)button.addEventListener('click',async()=>{
            const pending=__hdPatientUndoNote;
            __hdPatientUndoNote=null;
            button.disabled=true;
            const result=await hdPatientNoteRestore(patientId,pending&&pending.note);
            if(result.ok){
                hdToast(result.offline
                    ?'Заметка восстановлена на устройстве — отправим позже'
                    :'Заметка восстановлена');
            }else{
                hdToast(result.error||'Не удалось восстановить заметку');
            }
            if(__hdPatientState)hdPatientSetView(__hdPatientState.view);
            hdPatientFocusControl('[data-hd-note-add]');
        });
        card.appendChild(undo);
    }

    const add=card.querySelector('[data-hd-note-add]');
    if(add)add.addEventListener('click',()=>hdPatientOpenNoteDialog());
    return card;
}
function hdPatientOpenNoteDialog(){
    const state=__hdPatientState;
    if(!state)return;
    const patientId=state.patient&&state.patient.patientId;
    hdClinicianCloseDialogs();
    const {panel,close}=hdClinicianOpenDialog();
    panel.classList.add('hd-note-dialog');
    panel.insertAdjacentHTML('beforeend',
        '<div class="hd-dialog-kicker">ЗАМЕТКА ВРАЧА</div>'
        +'<h2 class="hd-dialog-title">Новая заметка</h2>'
        +'<p class="hd-dialog-lead">Дата заметки добавится автоматически. Заметка сохранится на сервере '
        +'и будет видна только вам; без сети она останется на устройстве, пока не появится связь.</p>'
        +'<label class="hd-dialog-field" for="hdNoteText">Текст заметки</label>'
        +'<textarea class="hd-note-input" id="hdNoteText" rows="5" maxlength="10000" placeholder="Например: жалобы на головную боль, направлен на обследование" aria-describedby="hdNoteError"></textarea>'
        +'<label class="hd-dialog-field" for="hdNoteNextVisit">Ориентировочная дата следующего приёма</label>'
        +'<input class="hd-visit-input" id="hdNoteNextVisit" type="date" aria-describedby="hdNoteNextVisitHint">'
        +'<p class="hd-dialog-hint" id="hdNoteNextVisitHint">Необязательно: можно оставить пустым.</p>'
        +'<p class="hd-dialog-error" id="hdNoteError" role="alert" hidden></p>'
        +'<div class="hd-dialog-actions">'
        +'<button class="hd-cab-primary" data-hd-note-save type="button">Добавить заметку</button>'
        +'<button class="hd-cab-ghost" data-hd-note-cancel type="button">Отмена</button>'
        +'</div>');
    const textarea=panel.querySelector('#hdNoteText');
    const visitInput=panel.querySelector('#hdNoteNextVisit');
    const error=panel.querySelector('#hdNoteError');
    const save=panel.querySelector('[data-hd-note-save]');
    const cancel=panel.querySelector('[data-hd-note-cancel]');
    const showError=text=>{
        if(error){error.hidden=false;error.textContent=text}
        if(textarea)textarea.focus();
    };
    if(save)save.addEventListener('click',async()=>{
        if(save.disabled)return;
        save.disabled=true;
        const result=await hdPatientNoteAdd(
            patientId,
            textarea?textarea.value:'',
            visitInput?visitInput.value:''
        );
        save.disabled=false;
        if(!result.ok){showError(result.error||'Не удалось добавить заметку');return}
        close();
        state.tab='notes';
        /* После сохранения показываем «Заметки» — врач видит результат и дату,
           даже если диалог открыли из шапки с экрана опроса. */
        hdPatientSetView('overview');
        hdToast(result.offline
            ?(result.message||'Сохранено локально, отправим позже')
            :'Заметка добавлена');
        hdPatientFocusControl('[data-hd-note-add]');
    });
    if(cancel)cancel.addEventListener('click',close);
    if(textarea){
        textarea.addEventListener('keydown',event=>{
            if((event.ctrlKey||event.metaKey)&&event.key==='Enter'){
                event.preventDefault();
                if(save)save.click();
            }
        });
        textarea.focus();
    }
}

/* Поля профиля: пустое значение — компактное «Не указано», а не пустая рамка. */
function hdPatientField(label,html,wide){
    const value=html||('<span class="hd-patient-empty">Не указано</span>');
    return '<div class="hd-patient-field'+(wide?' hd-patient-field-wide':'')+'">'
        +'<small>'+escapeHtml(label)+'</small><div>'+value+'</div></div>';
}
/* v195: «Данные пациента» — три читаемые группы вместо шести одинаковых
 * прямоугольников. Основное (возраст, город) и Медицина (аллергии, хронические
 * заболевания, лекарства) идут парами «подпись — значение», заметки — отдельной
 * широкой группой. Пустое значение — одна компактная строка «Не указано». */
const HD_PATIENT_DATA_ICONS={
    basics:'<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="8.2" r="3.5"></circle><path d="M5.4 20c.8-3.7 3.3-5.7 6.6-5.7s5.8 2 6.6 5.7"></path></svg>',
    medical:'<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3.6v16.8M3.6 12h16.8"></path></svg>',
    notes:'<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 4.6h9.4L19 8.2v11.2H6z"></path><path d="M9 10.2h6M9 13.6h6M9 17h3.8"></path></svg>'
};
function hdPatientDataRow(label,html){
    const value=html||'';
    return '<div class="hd-patient-data-row"><dt>'+escapeHtml(label)+'</dt><dd'
        +(value?'':' class="is-empty"')+'>'+(value||'Не указано')+'</dd></div>';
}
function hdPatientText(value){
    const text=String(value==null?'':value).trim();
    return text?'<span class="hd-patient-text">'+escapeHtml(text)+'</span>':'';
}
function hdPatientTags(items){
    const list=(Array.isArray(items)?items:[])
        .map(item=>String(item==null?'':(typeof item==='object'?(item.name||item.label||''):item)).trim())
        .filter(Boolean);
    if(!list.length)return '';
    return '<span class="hd-patient-tags">'+list.map(item=>'<i>'+escapeHtml(item)+'</i>').join('')+'</span>';
}
function hdPatientMedications(items){
    const list=(Array.isArray(items)?items:[]).filter(Boolean);
    if(!list.length)return '';
    const rows=list.map(medication=>{
        if(medication&&typeof medication==='object'){
            const name=String(medication.name||'').trim();
            if(!name)return '';
            const extra=[medication.dosage,medication.frequency]
                .map(part=>String(part==null?'':part).trim()).filter(Boolean).join(' · ');
            return '<li><b>'+escapeHtml(name)+'</b>'+(extra?'<small>'+escapeHtml(extra)+'</small>':'')+'</li>';
        }
        const text=String(medication).trim();
        return text?'<li><b>'+escapeHtml(text)+'</b></li>':'';
    }).filter(Boolean).join('');
    return rows?'<ul class="hd-patient-meds">'+rows+'</ul>':'';
}
function hdPatientProfileEmpty(profile){
    if(!profile)return true;
    const text=[profile.age,profile.placeOfInhabit,profile.allergies,profile.healthNotes]
        .map(value=>String(value==null?'':value).trim()).join('');
    const lists=(Array.isArray(profile.chronicDiseases)?profile.chronicDiseases.length:0)
        +(Array.isArray(profile.medications)?profile.medications.length:0);
    return !text&&!lists;
}

function hdPatientProfileCard(){
    const state=__hdPatientState||{};
    const profile=state.detail&&state.detail.profile?state.detail.profile:null;
    const card=document.createElement('section');
    card.className='hd-patient-card';
    card.setAttribute('data-hd-patient-profile','');

    let note='';
    if(!profile){
        note=state.detailError
            ?'Профиль недоступен: '+state.detailError
            :'Профиль не заполнен: в приложении пациент ещё не внёс данные.';
    }else if(hdPatientProfileEmpty(profile)){
        note='Пациент ещё не заполнил профиль в приложении.';
    }

    const age=hdPatientText(profile&&profile.age);
    const city=hdPatientText(profile&&profile.placeOfInhabit);
    const allergies=hdPatientText(profile&&profile.allergies);
    const chronic=hdPatientTags(profile&&profile.chronicDiseases);
    const meds=hdPatientMedications(profile&&profile.medications);
    const notes=hdPatientText(profile&&profile.healthNotes);

    card.innerHTML='<div class="hd-patient-card-head"><div><span>ПРОФИЛЬ</span><h3>Данные пациента</h3></div></div>'
        +(note?'<p class="hd-patient-hint">'+escapeHtml(note)+'</p>':'')
        +'<div class="hd-patient-data">'
        +'<section class="hd-patient-data-group">'
        +'<h4 class="hd-patient-data-title">'+HD_PATIENT_DATA_ICONS.basics+'Основное</h4>'
        +'<dl class="hd-patient-data-list">'
        +hdPatientDataRow('Возраст',age)
        +hdPatientDataRow('Город',city)
        +'</dl></section>'
        +'<section class="hd-patient-data-group">'
        +'<h4 class="hd-patient-data-title">'+HD_PATIENT_DATA_ICONS.medical+'Медицина</h4>'
        +'<dl class="hd-patient-data-list">'
        +hdPatientDataRow('Аллергии',allergies)
        +hdPatientDataRow('Хронические заболевания',chronic)
        +hdPatientDataRow('Лекарства',meds)
        +'</dl></section>'
        +'<section class="hd-patient-data-group hd-patient-data-group-wide">'
        +'<h4 class="hd-patient-data-title">'+HD_PATIENT_DATA_ICONS.notes+'Заметки</h4>'
        +(notes
            ?'<p class="hd-patient-data-note">'+notes+'</p>'
            :'<p class="hd-patient-data-note is-empty">Не указано</p>')
        +'</section>'
        +'</div>';
    return card;
}

/* Прохождение одним assignedByMe=true попадает в «Назначено этим врачом»;
   всё остальное (false, поле отсутствует у старого backend) — в «Выбрано
   самостоятельно»: демо-режим без нового поля не должен падать. */
function hdPatientSplitSurveys(items){
    const list=Array.isArray(items)?items.filter(Boolean):[];
    const mine=[],other=[];
    list.forEach(item=>{
        if(item&&item.assignedByMe===true)mine.push(item);
        else other.push(item);
    });
    return {mine,other};
}

/* ── v235: прохождения из будущего не считаются состоявшимися ────────
   Генератор создаёт экземпляры на месяц вперёд (`SurveyInstanceGenerator`),
   поэтому у пациента уже есть «завтра 09:00». В кабинете такая строка не
   должна перебивать реальную активность и попадать в даты и счётчики:
   прохождение участвует, только если его время уже наступило. Допуск
   5 минут — на рассинхрон часов клиента и сервера. */
const HD_PAST_PASSAGE_TOLERANCE_MS=5*60*1000;

function hdPatientPassageIsFuture(item){
    const stamp=hdPatientSortKey(item);
    return !!stamp&&stamp>Date.now()+HD_PAST_PASSAGE_TOLERANCE_MS;
}

/* Список прохождений без запланированных на будущее. */
function hdPatientPastPassages(items){
    return (Array.isArray(items)?items:[]).filter(item=>item&&!hdPatientPassageIsFuture(item));
}

/* Уникальные опросы пациента: одна карточка на templateId, а все его
   прохождения (например, восемь ежедневных) собираются в счётчик и
   последнюю дату — в обзоре они больше не дублируются.
   Источник — assignedByMe хотя бы одного прохождения группы.
   v235: запланированные на будущее (startedAt/date впереди) не учитываются:
   если кроме них прохождений нет, группа не появляется вовсе. */
function hdPatientGroupSurveys(items){
    const list=hdPatientPastPassages(items);
    const groups=[];
    list.forEach(item=>{
        const key=String(item.templateId||'')||('instance-'+String(item.id||''));
        let group=groups.find(entry=>entry.key===key);
        if(!group){
            group={key,templateId:item.templateId||null,title:String(item.title||'Опрос'),items:[]};
            groups.push(group);
        }
        group.items.push(item);
    });
    groups.forEach(group=>{
        /* v289: у старых/битых строк templateId мог не прийти в первом
           прохождении — берём его из любого прохождения группы. Без UUID
           шаблона не работают ни динамика, ни «Анализ от ИИ». */
        if(!group.templateId){
            const withTemplate=group.items.filter(item=>item&&item.templateId)[0];
            if(withTemplate)group.templateId=withTemplate.templateId;
        }
        group.items.sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
        const latest=group.items[group.items.length-1]||{};
        group.latest=latest;
        group.count=group.items.length;
        group.title=String(latest.title||group.title||'Опрос');
        group.assigned=group.items.some(item=>item&&item.assignedByMe===true);
        group.completed=group.items.filter(item=>String(item.statusCode||item.status||'').toLowerCase()==='completed').length;
        group.answered=group.items.reduce((sum,item)=>sum+(Number(item.questionsAnswered)||0),0);
        group.total=group.items.reduce((sum,item)=>sum+(Number(item.questionsTotal)||0),0);
    });
    groups.sort((a,b)=>hdPatientSortKey(b.latest)-hdPatientSortKey(a.latest));
    return groups;
}

function hdPatientSurveysCard(){
    const state=__hdPatientState||{};
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-surveys-card';
    card.setAttribute('data-hd-patient-surveys','');

    const groups=hdPatientGroupSurveys(state.surveys);
    card.innerHTML='<div class="hd-patient-card-head hd-patient-card-head-row">'
        +'<div><span>ОПРОСЫ</span><h3>Опросы пациента</h3></div>'
        +(Array.isArray(state.surveys)?'<span class="hd-patient-count">'+groups.length+'</span>':'')
        +'</div>';

    if(state.surveysError){
        card.insertAdjacentHTML('beforeend','<p class="hd-patient-error">'+escapeHtml(state.surveysError)+'</p>');
        return card;
    }
    if(state.surveys===null){
        card.insertAdjacentHTML('beforeend','<p class="hd-patient-loading">Загружаем прохождения…</p>');
        return card;
    }
    if(!groups.length){
        card.insertAdjacentHTML('beforeend',
            '<div class="hd-patient-section-empty"><b>Опросов пока нет</b>'
            +'<small>Назначьте первый опрос: появится карточка с датой, статусом '
            +'и динамикой ответов.</small></div>'
            +'<div class="hd-patient-inline-actions">'
            +'<button class="hd-patient-secondary" data-hd-surveys-assign type="button">Назначить опрос</button>'
            +'</div>');
        const assign=card.querySelector('[data-hd-surveys-assign]');
        if(assign)assign.addEventListener('click',()=>hdClinicianOpenAssign(state.patient));
        return card;
    }

    /* v294: «Отвечено N из M» убрано из списка — это отношение, а не факт,
       который нужен врачу при выборе опроса. Остались дата, статус, число
       ответов в последнем прохождении и мини-график динамики. */
    card.insertAdjacentHTML('beforeend','<p class="hd-patient-hint">Один опрос — одна карточка. '
        +'Клик открывает динамику по вопросам, распределения и анализ.</p>');
    const list=document.createElement('div');
    list.className='hd-patient-survey-list';
    groups.forEach(group=>list.appendChild(hdPatientSurveyGroupCard(group)));
    card.appendChild(list);
    return card;
}

function hdPatientSurveyGroupCard(group){
    const latest=group.latest||{};
    const statusLabel=hdClinicianStatusLabel(latest.statusCode,latest.status);
    const english=hdLang()==='en';
    const source=group.assigned?(english?'assigned by the doctor':'назначен врачом'):(english?'chosen by the patient':'выбран сам');
    const countLabel=group.count+' '+plural(group.count,'прохождение','прохождения','прохождений');
    const answers=Number(latest.questionsAnswered)||0;
    const answersLabel=answers+' '+plural(answers,'ответ','ответа','ответов');
    const spark=hdPatientSparkline(group);

    const card=document.createElement('button');
    card.type='button';
    card.className='hd-patient-survey hd-patient-survey-group';
    card.setAttribute('data-hd-patient-survey',String(group.templateId||group.key||''));
    card.title=(english?'Open survey: ':'Открыть опрос: ')+group.title;
    card.setAttribute('aria-label',group.title+', '+hdClinicianMoment(latest)+', '+countLabel
        +', '+source+', '+(english?'status ':'статус ')+statusLabel
        +', '+(english?'latest passage answers: ':'ответов в последнем прохождении: ')+answersLabel+'. '
        +(english?'Open survey':'Открыть опрос'));
    card.innerHTML='<span class="hd-patient-survey-main">'
        +'<b>'+escapeHtml(group.title)+'</b>'
        +'<small>'+escapeHtml(hdClinicianMoment(latest))+' · '+escapeHtml(countLabel)
        +' · '+escapeHtml(source)+'</small></span>'
        +'<span class="hd-patient-spark">'+spark+'</span>'
        +'<span class="hd-patient-survey-answers"><b>'+answers+'</b><small>'
        +(english?'answers':'ответов')+'</small></span>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(latest.statusCode,latest.status)+'">'
        +escapeHtml(statusLabel)+'</span>'
        +'<span class="hd-patient-arrow" aria-hidden="true">→</span>';
    card.addEventListener('click',()=>hdPatientOpenSurvey(group.templateId||group.key,group.title));
    return card;
}

/* ── v188: экран опроса — статистика, динамика по вопросам, журнал ── */
/*
 * Экран опроса (вид survey) отвечает на три вопроса: что это за опрос,
 * как он идёт во времени и что пациент отвечал. Данные двух уровней:
 *   1) список прохождений уже лежит в state.surveys (GET /patients/{id}/surveys);
 *   2) ответы по вопросам приходят из GET /instances/{id} — по одному запросу
 *      на прохождение. Их кэшируем в state.surveyDetails[templateId], чтобы
 *      повторное открытие экрана не повторяло те же запросы; кэш перечитывается,
 *      когда меняется набор прохождений (новое назначение или прохождение).
 * В разных прохождениях у одного вопроса разные surveyInstanceQuestionId,
 * поэтому история склеивается по тексту вопроса (+ номер повтора внутри
 * прохождения). Ни сырой JSON, ни «красивые» выдуманные баллы не выводятся.
 */
function hdPatientOpenSurvey(templateId,title){
    const state=__hdPatientState;
    if(!state)return;
    state.surveyTemplateId=templateId||null;
    state.surveyTitle=title||'';
    state.dashboardTemplateId=templateId||null;
    state.dashboardTitle=title||'';
    state.surveyStartError='';
    /* v190: календарь всегда открывается на текущем месяце. */
    state.calendar=null;
    hdPatientSetView('survey');
}
function hdPatientSurveyGroup(){
    const state=__hdPatientState;
    if(!state)return null;
    const key=String(state.surveyTemplateId||'');
    return hdPatientGroupSurveys(state.surveys).find(entry=>String(entry.templateId||'')===key
        ||String(entry.key||'')===key)||null;
}
/* Ключ группы для кэша ответов: UUID шаблона, а если его нет вовсе — ключ
   группы (instance-…). Экран открывается и не теряет прохождения, даже когда
   сервер не прислал templateId. */
function hdPatientSurveyGroupKey(group){
    if(!group)return '';
    return String(group.templateId||group.key||'');
}
/* v288: «средняя заполненность» убрана — это была метрика answered/total,
   её место занял факт «Отвечено N из M». */
/* На приёме опрос можно провести, только если его заполняет врач. */
function hdPatientSurveyCanRun(group){
    const code=String((group&&group.latest&&group.latest.respondentCode)||'').toLowerCase();
    return code==='clinician'||code==='mixed';
}

/* ── v190: календарь прохождений текущего месяца ──────────────────
   Данные — уже загруженный group.items (date/startedAt/statusCode): новых
   запросов нет. completed — sage-заливка, partial/active — светлый янтарный
   день с точкой, день без прохождения — пустой. Клик по дню с прохождением
   показывает дату и счётчики, оттуда же можно открыть журнал. */
const HD_CAL_MONTHS=['январь','февраль','март','апрель','май','июнь','июль','август','сентябрь','октябрь','ноябрь','декабрь'];
const HD_CAL_WEEKDAYS=['Пн','Вт','Ср','Чт','Пт','Сб','Вс'];
function hdPatientPad2(value){
    const text=String(value);
    return text.length<2?'0'+text:text;
}
/* Дата прохождения в формате yyyy-MM-dd: date из API, иначе startedAt. */
function hdPatientPassageDate(item){
    const raw=String(item&&item.date||'');
    if(/^\d{4}-\d{2}-\d{2}$/.test(raw))return raw;
    const started=item&&item.startedAt?new Date(item.startedAt):null;
    if(started&&!isNaN(started.getTime())){
        return started.getFullYear()+'-'+hdPatientPad2(started.getMonth()+1)+'-'+hdPatientPad2(started.getDate());
    }
    return '';
}
function hdPatientCalendarIndex(group){
    const index={};
    (group&&Array.isArray(group.items)?group.items:[]).forEach(item=>{
        const key=hdPatientPassageDate(item);
        if(!key)return;
        const entry=index[key]||(index[key]={items:[],completed:0,open:0});
        entry.items.push(item);
        if(String(item.statusCode||item.status||'').toLowerCase()==='completed')entry.completed+=1;
        else entry.open+=1;
    });
    return index;
}
/* Месяц календаря: текущий по умолчанию, дальше живёт в состоянии карточки. */
function hdPatientCalendarState(){
    const state=__hdPatientState;
    if(!state)return null;
    const calendar=state.calendar;
    if(!calendar||typeof calendar.year!=='number'||typeof calendar.month!=='number'){
        const now=new Date();
        state.calendar={year:now.getFullYear(),month:now.getMonth(),selected:''};
    }
    return state.calendar;
}
function hdPatientCalendarMonthTitle(year,month){
    /* v195: в английской версии месяцы и дата не склоняются — берём свой список. */
    const names=hdLang()==='en'?HD_CAL_MONTHS_EN:HD_CAL_MONTHS;
    return names[month]+' '+year;
}
function hdPatientCalendarDayLabel(key,entry){
    const parts=hdClinicianDate(key).split('.');
    const when=parts.length===3?parts[0]+'.'+parts[1]:hdClinicianDate(key);
    if(hdLang()==='en'){
        if(!entry)return when+' — no passage';
        const count=entry.items.length;
        const word=count===1?'passage':'passages';
        const state=entry.completed&&!entry.open?'completed':(entry.completed?'partly completed':'not completed');
        return when+' — '+state+', '+count+' '+word;
    }
    if(!entry)return when+' — нет прохождения';
    const count=entry.items.length;
    const state=entry.completed&&!entry.open?'завершено':(entry.completed?'частично завершено':'не завершено');
    return when+' — '+state+', '+count+' '+plural(count,'прохождение','прохождения','прохождений');
}
/* v294: общий календарь. На экране опроса — дни одного опроса и «Журнал»,
   на «Сводке» — дни всех опросов пациента, а выбранный день показывает,
   какие опросы в этот день были, и открывает нужный. */
function hdPatientCalendarHtml(group,options){
    const opts=options||{};
    const data=group||{items:[]};
    const state=hdPatientCalendarState();
    if(!state)return '';
    const index=hdPatientCalendarIndex(data);
    const year=state.year,month=state.month;
    const firstDay=new Date(year,month,1);
    const offset=(firstDay.getDay()+6)%7;
    const days=new Date(year,month+1,0).getDate();
    const now=new Date();
    const todayKey=now.getFullYear()+'-'+hdPatientPad2(now.getMonth()+1)+'-'+hdPatientPad2(now.getDate());
    const monthKey=year+'-'+hdPatientPad2(month+1);
    let inMonth=0;
    let cells='';
    for(let blank=0;blank<offset;blank+=1){
        cells+='<span class="hd-cal-day is-blank" aria-hidden="true"></span>';
    }
    for(let day=1;day<=days;day+=1){
        const key=monthKey+'-'+hdPatientPad2(day);
        const entry=index[key];
        const classes=['hd-cal-day'];
        if(entry){
            inMonth+=1;
            classes.push(entry.completed&&!entry.open?'is-done':'is-partial');
            if(state.selected===key)classes.push('is-selected');
            if(key===todayKey)classes.push('is-today');
            const label=hdPatientCalendarDayLabel(key,entry);
            cells+='<button type="button" class="'+classes.join(' ')+'" data-hd-cal-day="'+key+'"'
                +' aria-pressed="'+(state.selected===key?'true':'false')+'"'
                +' title="'+escapeHtml(label)+'" aria-label="'+escapeHtml(label)+'">'+day+'</button>';
        }else{
            if(key===todayKey)classes.push('is-today');
            cells+='<span class="'+classes.join(' ')+'" aria-hidden="true">'+day+'</span>';
        }
    }

    let detail='';
    const selected=state.selected?index[state.selected]:null;
    if(selected){
        const count=selected.items.length;
        const countText=(hdLang()==='en'
            ?count+' '+(count===1?'passage':'passages')+' · completed '+selected.completed
            :count+' '+plural(count,'прохождение','прохождения','прохождений')
                +' · завершено '+selected.completed);
        let surveys='';
        if(opts.surveyTitles){
            const seen={};
            const rows=[];
            selected.items.forEach(item=>{
                const title=String(item&&item.title||hdT('Опрос без названия'));
                const key=String(item&&item.templateId||'')+'|'+title;
                if(seen[key])return;
                seen[key]=true;
                rows.push('<button class="hd-cal-link" type="button" data-hd-cal-survey="'
                    +escapeHtml(String(item&&item.templateId||''))+'" data-hd-cal-title="'
                    +escapeHtml(title)+'">'+escapeHtml(title)+'</button>');
            });
            if(rows.length)surveys='<span class="hd-cal-day-surveys">'+rows.join('')+'</span>';
        }
        detail='<div class="hd-cal-detail is-active"><b>'+escapeHtml(hdClinicianDate(state.selected))+'</b>'
            +'<span>'+countText+'</span>'+surveys
            +(opts.journal===false?'':'<button class="hd-cal-link" data-hd-cal-journal type="button">'
                +(hdLang()==='en'?'Journal →':'Журнал →')+'</button>')
            +'</div>';
    }else if(inMonth){
        detail=hdLang()==='en'
            ?'<p class="hd-cal-detail">Days with passages this month: <b>'+inMonth+'</b>. Select a day to see the date.</p>'
            :'<p class="hd-cal-detail">Дней с прохождением в этом месяце: <b>'+inMonth+'</b>. '
                +'Нажмите на день, чтобы увидеть дату.</p>';
    }else{
        const months=Object.keys(index).sort();
        const nearest=months.length?months[months.length-1]:'';
        detail='<p class="hd-cal-detail">'+(hdLang()==='en'?'No passages this month.':'В этом месяце прохождений нет.')
            +(nearest?' <button class="hd-cal-link" data-hd-cal-jump="'+escapeHtml(nearest.slice(0,7))+'" type="button">'
                +escapeHtml(hdPatientCalendarMonthTitle(Number(nearest.slice(0,4)),Number(nearest.slice(5,7))-1))
                +'</button>':'')
            +'</p>';
    }

    const weekdays=hdLang()==='en'?HD_CAL_WEEKDAYS_EN:HD_CAL_WEEKDAYS;
    return '<div class="hd-cal-head">'
        +(opts.kicker===false?'':'<span class="hd-cal-kicker">'
            +(hdLang()==='en'?'PASSAGE CALENDAR':'КАЛЕНДАРЬ ПРОХОЖДЕНИЙ')+'</span>')
        +'<div class="hd-cal-nav">'
        +'<button class="hd-cal-arrow" data-hd-cal-prev type="button" aria-label="'+(hdLang()==='en'?'Previous month':'Предыдущий месяц')+'">←</button>'
        +'<b class="hd-cal-title" data-hd-cal-title>'+escapeHtml(hdPatientCalendarMonthTitle(year,month))+'</b>'
        +'<button class="hd-cal-arrow" data-hd-cal-next type="button" aria-label="'+(hdLang()==='en'?'Next month':'Следующий месяц')+'">→</button>'
        +'</div></div>'
        +'<div class="hd-cal-week" aria-hidden="true">'+weekdays.map(day=>'<span>'+day+'</span>').join('')+'</div>'
        +'<div class="hd-cal-grid">'+cells+'</div>'
        +'<div class="hd-cal-legend">'
        +'<span><i class="is-done" aria-hidden="true"></i>'+(hdLang()==='en'?'Completed':'Завершено')+'</span>'
        +'<span><i class="is-partial" aria-hidden="true"></i>'+(hdLang()==='en'?'Not completed':'Не завершено')+'</span>'
        +'<span><i class="is-none" aria-hidden="true"></i>'+(hdLang()==='en'?'No passage':'Нет прохождения')+'</span>'
        +'</div>'
        +detail;
}
function hdPatientCalendarBind(box,group,options){
    if(!box)return;
    const opts=options||{};
    const prev=box.querySelector('[data-hd-cal-prev]');
    if(prev)prev.addEventListener('click',()=>hdPatientCalendarShift(-1));
    const next=box.querySelector('[data-hd-cal-next]');
    if(next)next.addEventListener('click',()=>hdPatientCalendarShift(1));
    Array.prototype.forEach.call(box.querySelectorAll('[data-hd-cal-day]'),button=>{
        button.addEventListener('click',()=>hdPatientCalendarSelect(button.getAttribute('data-hd-cal-day')));
    });
    const jump=box.querySelector('[data-hd-cal-jump]');
    if(jump)jump.addEventListener('click',()=>hdPatientCalendarJump(jump.getAttribute('data-hd-cal-jump')));
    const journal=box.querySelector('[data-hd-cal-journal]');
    if(journal)journal.addEventListener('click',()=>hdPatientSetView('journal'));
    if(opts.surveyTitles){
        Array.prototype.forEach.call(box.querySelectorAll('[data-hd-cal-survey]'),button=>{
            button.addEventListener('click',()=>{
                const templateId=button.getAttribute('data-hd-cal-survey')||'';
                const title=button.getAttribute('data-hd-cal-title')||'';
                if(templateId){hdPatientOpenSurvey(templateId,title);return}
                /* Старый backend мог не отдать templateId — ищем группу по названию. */
                const groups=hdPatientGroupSurveys(__hdPatientState&&__hdPatientState.surveys);
                const group=groups.find(entry=>String(entry.title||'')===title);
                if(group)hdPatientOpenSurvey(group.templateId||group.key,group.title);
            });
        });
    }
}
function hdPatientCalendarShift(delta){
    const state=hdPatientCalendarState();
    if(!state)return;
    const date=new Date(state.year,state.month+delta,1);
    state.year=date.getFullYear();
    state.month=date.getMonth();
    state.selected='';
    hdPatientCalendarRefresh();
}
function hdPatientCalendarJump(monthKey){
    const state=hdPatientCalendarState();
    if(!state)return;
    const value=String(monthKey||'');
    const year=Number(value.slice(0,4));
    const month=Number(value.slice(5,7))-1;
    if(!value||!isFinite(year)||!isFinite(month))return;
    state.year=year;
    state.month=month;
    state.selected='';
    hdPatientCalendarRefresh();
}
function hdPatientCalendarSelect(key){
    const state=hdPatientCalendarState();
    if(!state)return;
    state.selected=state.selected===key?'':key;
    hdPatientCalendarRefresh();
    /* Фокус остаётся на выбранном дне: календарь перерисован, элемент новый. */
    const root=hdPatientRoot();
    const box=root?root.querySelector('[data-hd-survey-calendar],[data-hd-patient-calendar]'):null;
    const day=box?box.querySelector('[data-hd-cal-day="'+state.selected+'"]'):null;
    if(day){try{day.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
}
/* Перерисовка только календарей: заголовок, статистика и кнопки не прыгают,
   а фокус возвращается на тот же день/стрелку. На «Сводке» и на экране опроса
   календарь один — хост определяется видом карточки. */
function hdPatientCalendarRefresh(){
    const root=hdPatientRoot(),state=__hdPatientState;
    if(!root||!state)return;
    const active=document.activeElement;
    const activeDay=active&&active.getAttribute?active.getAttribute('data-hd-cal-day'):null;
    const activeJump=active&&active.getAttribute?active.getAttribute('data-hd-cal-jump'):null;
    const activePrev=!!(active&&active.hasAttribute&&active.hasAttribute('data-hd-cal-prev'));
    const activeNext=!!(active&&active.hasAttribute&&active.hasAttribute('data-hd-cal-next'));
    const hosts=[];
    const surveyBox=root.querySelector('[data-hd-survey-calendar]');
    if(surveyBox&&state.view==='survey')hosts.push({box:surveyBox,group:hdPatientSurveyGroup(),options:{}});
    const patientBox=root.querySelector('[data-hd-patient-calendar]');
    if(patientBox&&state.view==='overview'){
        hosts.push({box:patientBox,group:hdPatientCalendarGroup(),options:{surveyTitles:true,journal:false,kicker:false}});
    }
    hosts.forEach(host=>{
        if(!host.group)return;
        const inside=!!(active&&host.box.contains(active));
        host.box.innerHTML=hdPatientCalendarHtml(host.group,host.options);
        hdPatientCalendarBind(host.box,host.group,host.options);
        let target=null;
        if(inside&&activeDay)target=host.box.querySelector('[data-hd-cal-day="'+activeDay+'"]');
        else if(inside&&activeJump)target=host.box.querySelector('[data-hd-cal-jump]');
        else if(inside&&activePrev)target=host.box.querySelector('[data-hd-cal-prev]');
        else if(inside&&activeNext)target=host.box.querySelector('[data-hd-cal-next]');
        if(target){try{target.focus({preventScroll:true})}catch (e) { console.warn('[hd] подавленное исключение', e); }}
    });
}

function hdPatientSurveyMissingCard(){
    const state=__hdPatientState||{};
    const loading=state.surveys===null&&!state.surveysError;
    const card=document.createElement('section');
    card.className='hd-patient-card';
    card.innerHTML='<div class="hd-patient-card-head"><div><span>ОПРОС</span><h3>'
        +(loading?'Загружаем прохождения…':'Опрос не найден')+'</h3></div></div>'
        +'<p class="hd-patient-hint">'+(loading
            ?'Данные пациента ещё загружаются.'
            :(state.surveysError
                ?escapeHtml(state.surveysError)
                :'В прохождениях пациента нет опроса с этим идентификатором. Вернитесь к карточке пациента и выберите опрос из списка.'))
        +'</p>'
        +'<div class="hd-survey-actions">'
        +(state.surveysError?'<button class="hd-patient-primary" data-hd-survey-reload type="button">Повторить</button>':'')
        +'<button class="hd-patient-secondary" data-hd-survey-to-patient type="button">← К пациенту</button>'
        +'</div>';
    const back=card.querySelector('[data-hd-survey-to-patient]');
    if(back)back.addEventListener('click',()=>hdPatientSetView('overview'));
    const reload=card.querySelector('[data-hd-survey-reload]');
    if(reload)reload.addEventListener('click',()=>hdPatientRefresh());
    return card;
}

function hdPatientRenderSurvey(body){
    const state=__hdPatientState;
    if(!body||!state)return;
    body.innerHTML='';

    const group=hdPatientSurveyGroup();
    if(!group){
        body.appendChild(hdPatientSurveyMissingCard());
        return;
    }

    const latest=group.latest||{};
    /* v294: экран опроса — детали одного опроса. Плитки «Прохождений /
       Завершено / Последняя дата» и дублирующая их подпись убраны: те же факты
       уже в подзаголовке и в календаре. Ответы последнего прохождения
       остаются одним фактом — «N ответов», без отношения «N из M». */
    const source=hdT(group.assigned?'Назначен врачом':'Выбран самостоятельно');
    const respondent=hdT(hdClinicianRespondentLabel(latest.respondentCode));
    const lastAnswers=Number(latest.questionsAnswered)||0;
    const passagesLabel=group.count+' '+plural(group.count,'прохождение','прохождения','прохождений')
        +' · завершено '+group.completed;

    const card=document.createElement('section');
    card.className='hd-patient-card hd-survey-screen';
    card.setAttribute('data-hd-survey-view','');
    /* v297: на экране опроса своей ИИ-кнопки нет — разбор общий на пациента,
       кнопка одна и живёт в шапке карточки. Контекстная «Журнал» — в той же
       шапке, её видимость и обработчики задают hdPatientSyncActions и
       hdPatientBindActions. */
    card.innerHTML='<div class="hd-survey-hero">'
        +'<div class="hd-survey-hero-head">'
        +'<div class="hd-patient-card-head hd-survey-head">'
        +'<div><span>ОПРОС</span>'
        +'<div class="hd-survey-title"><h3>'+escapeHtml(group.title)+'</h3>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(latest.statusCode,latest.status)+'">'
        +escapeHtml(hdClinicianStatusLabel(latest.statusCode,latest.status))+'</span>'
        +'</div>'
        +'<p class="hd-survey-meta">'+escapeHtml(source)+' · '+escapeHtml(respondent)
        +' · '+escapeHtml(passagesLabel)+'</p></div></div>'
        +'<p class="hd-patient-hint">'+(hdLang()==='en'
            ?'Latest passage — '+escapeHtml(hdClinicianMoment(latest))+', '+lastAnswers+' answers.'
            :'Последнее прохождение — '+escapeHtml(hdClinicianMoment(latest))+', '
                +lastAnswers+' '+plural(lastAnswers,'ответ','ответа','ответов')+'.')+'</p>'
        +'</div>'
        /* v295/v297: ряд кнопок опроса переехал в шапку карточки — «ИИ-анализ»,
           «Журнал» и «Провести» стоят там же, где «Назначить опрос». Здесь
           остаётся только строка состояния запуска приёма. */
        +'<div class="hd-survey-hero-body">'
        +'<p class="hd-survey-run-status" data-hd-survey-run-status role="status"></p>'
        +'</div>'
        +'</div>';

    /* v295: календарь — не внутри шапки, а в правой колонке экрана рядом с
       шапкой и динамикой. В шапке он оставлял под заголовком пустоту высотой
       в свой рост, а так он занимает ту же колонку, что и на «Сводке». */
    const layout=document.createElement('div');
    layout.className='hd-survey-layout';
    const calendar=document.createElement('aside');
    calendar.className='hd-survey-cal';
    calendar.setAttribute('aria-label','Календарь прохождений');
    calendar.setAttribute('data-hd-survey-calendar','');
    calendar.innerHTML=hdPatientCalendarHtml(group);

    const dynamics=document.createElement('div');
    dynamics.className='hd-survey-dynamics';
    dynamics.setAttribute('data-hd-survey-dynamics','');

    layout.appendChild(card);
    layout.appendChild(calendar);
    layout.appendChild(dynamics);
    body.appendChild(layout);

    hdPatientCalendarBind(calendar,group);

    const status=card.querySelector('[data-hd-survey-run-status]');
    if(status&&state.surveyStartError){
        status.className='hd-survey-run-status is-error';
        status.innerHTML='<span>'+escapeHtml(state.surveyStartError)+'</span>'
            +'<button class="hd-survey-retry" data-hd-survey-start-retry type="button">Повторить</button>';
        const retry=status.querySelector('[data-hd-survey-start-retry]');
        if(retry)retry.addEventListener('click',()=>hdPatientStartSurveyFromScreen(retry));
    }

    hdPatientEnsureSurveyDetails(group);
    hdPatientRenderSurveyDynamics(dynamics,group);
}

/* «Провести опрос на приёме»: тот же POST .../start, что и в общем списке,
   но сразу для открытого опроса; при ошибке — сообщение и «Повторить».
   v295: кнопка — «Провести» в шапке карточки (data-hd-patient-run). */
async function hdPatientStartSurveyFromScreen(button){
    const state=__hdPatientState;
    const group=hdPatientSurveyGroup();
    const root=hdPatientRoot();
    if(!state||!group||!root||!group.templateId)return;
    const main=root.querySelector('[data-hd-patient-run]');
    const status=root.querySelector('[data-hd-survey-run-status]');
    if(button)button.disabled=true;
    if(main)main.disabled=true;
    state.surveyStartError='';
    if(status){status.className='hd-survey-run-status';status.textContent='Открываем прохождение…'}
    const response=await hdApiRequest('POST','/api/clinician/patients/'
        +encodeURIComponent(state.patient.patientId)+'/surveys/'
        +encodeURIComponent(group.templateId)+'/start');
    if(!__hdPatientState)return;
    if(response.status===401)return;
    if(!response.ok){
        const text=hdClinicianErrorText(response);
        state.surveyStartError=text;
        if(button)button.disabled=false;
        if(main)main.disabled=false;
        if(status){
            status.className='hd-survey-run-status is-error';
            status.innerHTML='<span>'+escapeHtml(text)+'</span>'
                +'<button class="hd-survey-retry" data-hd-survey-start-retry type="button">Повторить</button>';
            const retry=status.querySelector('[data-hd-survey-start-retry]');
            if(retry)retry.addEventListener('click',()=>hdPatientStartSurveyFromScreen(retry));
        }
        return;
    }
    state.surveyStartError='';
    state.fill={instance:response.payload||{},note:''};
    /* Кнопка в шапке не перерисовывается вместе с телом слоя — снимаем
       disabled обратно, иначе она осталась бы неактивной. */
    if(button)button.disabled=false;
    if(main)main.disabled=false;
    if(state.view==='survey')hdPatientSetView('fill');
    hdPatientRefresh();
}

/* ── кэш ответов прохождений ───────────────────────────────────── */

function hdPatientSurveyDetailsRecord(templateId){
    const state=__hdPatientState;
    if(!state||!state.surveyDetails)return null;
    return state.surveyDetails[String(templateId||'')]||null;
}
function hdPatientCachedInstance(item){
    const state=__hdPatientState;
    if(!state||!item||!state.surveyDetails)return null;
    const record=state.surveyDetails[String(item.templateId||'')];
    return record&&record.byId?record.byId[String(item.id||'')]||null:null;
}
function hdPatientRememberInstance(item,payload){
    const state=__hdPatientState;
    if(!state||!item||!state.surveyDetails)return;
    const record=state.surveyDetails[String(item.templateId||'')];
    if(record&&record.byId)record.byId[String(item.id||'')]=payload;
}
/* Загрузка всех прохождений опроса: пачками по 4, результат — в кэше.
   Повторный вход на экран с тем же набором прохождений запросов не делает. */
async function hdPatientEnsureSurveyDetails(group){
    const state=__hdPatientState;
    if(!state||!group)return;
    const key=hdPatientSurveyGroupKey(group);
    if(!key)return;
    const cache=state.surveyDetails||(state.surveyDetails={});
    const ids=(group.items||[]).map(item=>String(item.id||'')).filter(Boolean);
    const signature=ids.join('|');
    const existing=cache[key];
    if(existing&&existing.loading)return;
    if(existing&&existing.status==='ready'&&existing.count===ids.length&&existing.signature===signature)return;

    const token=(state.surveyLoadToken||0)+1;
    state.surveyLoadToken=token;
    const record={status:'loading',loading:true,error:'',byId:{},count:ids.length,signature,loaded:0,failed:0,
        /* v296: когда началась загрузка. Блоки вопросов показываются досрочно
           только если первая пачка прохождений идёт долго (см.
           hdPatientRenderSurveyDynamics): на быстрой сети выгоднее построить
           список один раз, когда всё готово. */
        startedAt:(typeof performance!=='undefined'&&performance.now?performance.now():Date.now())};
    cache[key]=record;
    hdPatientScheduleSurveyDynamics();

    if(!ids.length){
        record.status='ready';
        record.loading=false;
        hdPatientScheduleSurveyDynamics();
        return;
    }

    let firstError='';
    for(let index=0;index<ids.length;index+=4){
        const chunk=ids.slice(index,index+4);
        const results=await Promise.all(chunk.map(id=>hdApiRequest('GET','/api/clinician/instances/'+encodeURIComponent(id))));
        if(!__hdPatientState||state.surveyLoadToken!==token)return;
        if(results.some(result=>result&&result.status===401))return;
        results.forEach((result,position)=>{
            if(result&&result.ok&&result.payload&&typeof result.payload==='object'){
                record.byId[chunk[position]]=result.payload;
                return;
            }
            record.failed+=1;
            if(!firstError&&result&&result.status!==401)firstError=hdClinicianErrorText(result);
        });
        record.loaded=Object.keys(record.byId).length;
        hdPatientScheduleSurveyDynamics();
    }

    record.loading=false;
    record.status=record.failed>=ids.length?'error':'ready';
    record.error=record.status==='error'?(firstError||'Не удалось загрузить ответы прохождений'):'';
    hdPatientScheduleSurveyDynamics();
}
function hdPatientSurveyRetry(group){
    const state=__hdPatientState;
    if(!state||!group)return;
    if(state.surveyDetails)delete state.surveyDetails[hdPatientSurveyGroupKey(group)];
    hdPatientEnsureSurveyDetails(group);
    hdPatientScheduleSurveyDynamics();
}
/* Во время догрузки пачек перерисовываем только блок динамики, а не весь экран:
   шапка, статистика и кнопки не прыгают, прокрутка не сбрасывается.
   v296: перерисовки схлопываются в один кадр (requestAnimationFrame). Пачки
   прохождений приходят по одной, а каждая перерисовка — это обход двенадцати
   блоков вопросов; без схлопывания получалось 6 полных обходов на открытие. */
let __hdSurveyDynamicsPending=false;
/* Порог «долгой» первой пачки прохождений: если ответ пришёл раньше, блоки
   вопросов строятся один раз на итоговой отрисовке; если позже — показываем
   сразу по первой пачке и дорисовываем цифры на месте. */
const HD_PATIENT_DYNAMICS_EAGER_MS=120;
function hdPatientRenderSurveyDynamicsCurrent(){
    const state=__hdPatientState,root=hdPatientRoot();
    if(!state||!root||state.view!=='survey')return;
    const group=hdPatientSurveyGroup();
    const box=root.querySelector('[data-hd-survey-dynamics]');
    if(!group||!box)return;
    hdPatientRenderSurveyDynamics(box,group);
}
function hdPatientScheduleSurveyDynamics(){
    if(__hdSurveyDynamicsPending)return;
    __hdSurveyDynamicsPending=true;
    const run=()=>{
        __hdSurveyDynamicsPending=false;
        hdPatientRenderSurveyDynamicsCurrent();
    };
    if(typeof requestAnimationFrame==='function')requestAnimationFrame(run);
    else setTimeout(run,16);
}

/* ── v296: динамика по вопросам обновляется на месте ──────────────────────
 * Раньше на каждую пачку прохождений (4 штуки) блок динамики собирался заново:
 * box.innerHTML='' → новая секция → 12 новых блоков вопросов → 12 повторных
 * монтирований графиков. На опросе с 12 вопросами это 6 пересборок и 312
 * перерисовок SVG — открытие экрана опроса давало провал кадра до 150 мс.
 * Теперь каркас секции создаётся один раз, состояние загрузки обновляет только
 * строку прогресса, а готовые вопросы сравниваются по ключу: существующий блок
 * обновляется точечно (hdPatientQuestionBlockUpdate), новый — добавляется.
 * Смонтированный график вопроса при этом не пересоздаётся.
 */
function hdPatientSurveyDynamicsSection(box,group){
    const key=hdPatientSurveyGroupKey(group);
    let section=box.querySelector('[data-hd-survey-questions]');
    if(section&&section.getAttribute('data-hd-survey-group')!==key){
        /* Другой опрос в том же контейнере: старые блоки вопросов больше не
           относятся к делу. */
        section.remove();
        section=null;
    }
    if(!section){
        section=document.createElement('section');
        section.className='hd-patient-card hd-survey-questions';
        section.setAttribute('data-hd-survey-questions','');
        section.innerHTML='<div class="hd-patient-card-head"><div><span>ДИНАМИКА ПО ВОПРОСАМ</span>'
            +'<h3>Ответы по датам</h3></div></div>';
        box.appendChild(section);
    }
    section.setAttribute('data-hd-survey-group',key);
    return section;
}
/* Одна строка состояния/подсказки внутри секции: создаётся один раз,
   обновляется только её содержимое. html === null — строки быть не должно. */
function hdPatientSurveyDynamicsLine(section,selector,className,attr,html){
    let el=section.querySelector(selector);
    if(html==null){
        if(el)el.remove();
        return null;
    }
    if(!el){
        el=document.createElement('div');
        el.className=className;
        el.setAttribute(attr,'');
        section.appendChild(el);
    }else if(el.className!==className){
        el.className=className;
    }
    if(el.innerHTML!==html)el.innerHTML=html;
    return el;
}
function hdPatientRenderSurveyDynamics(box,group){
    if(!box||!group)return;
    const record=hdPatientSurveyDetailsRecord(hdPatientSurveyGroupKey(group));
    const section=hdPatientSurveyDynamicsSection(box,group);
    const loading=!record||record.status==='loading';

    if(loading){
        const progress=record&&record.count?' · загружено '+record.loaded+' из '+record.count:'';
        const text='Загружаем ответы прохождений…'+progress;
        const list=section.querySelector('[data-hd-question-list]');
        if(!list||!list.children.length){
            section.setAttribute('data-hd-survey-state','loading');
            let placeholder=section.querySelector('[data-hd-survey-loading]');
            if(!placeholder){
                placeholder=document.createElement('p');
                placeholder.className='hd-patient-loading';
                placeholder.setAttribute('data-hd-survey-loading','');
                section.appendChild(placeholder);
            }
            if(placeholder.textContent!==text)placeholder.textContent=text;
            /* v296: прохождений ещё нет — модель не считаем. Блоки вопросов
               строим досрочно только если первая пачка идёт долго: на быстрой
               сети итоговая отрисовка придёт сразу, и считать статистику
               дважды (сначала по одной пачке, потом по всем) незачем. */
            const started=record&&record.startedAt?record.startedAt:0;
            const now=typeof performance!=='undefined'&&performance.now?performance.now():Date.now();
            const slow=started&&(now-started)>HD_PATIENT_DYNAMICS_EAGER_MS;
            if(!record||!record.loaded||!slow)return;
        }else{
            /* Блоки уже на экране: обновляем только строку прогресса, цифры
               досчитаются на итоговой отрисовке. */
            const loadingLine=section.querySelector('[data-hd-survey-loading]');
            if(loadingLine)loadingLine.remove();
            hdPatientSurveyDynamicsLine(section,'[data-hd-survey-hint]','hd-patient-hint','data-hd-survey-hint',
                escapeHtml(text+'. Блоки ниже обновятся сами.'));
            return;
        }
    }
    const loadingLine=section.querySelector('[data-hd-survey-loading]');
    if(loadingLine)loadingLine.remove();

    if(!loading&&record.status==='error'){
        section.setAttribute('data-hd-survey-state','error');
        const error=hdPatientSurveyDynamicsLine(section,'[data-hd-survey-error]',
            'hd-survey-error','data-hd-survey-error',
            '<p class="hd-patient-error">'
            +escapeHtml(record.error||'Не удалось загрузить ответы прохождений')+'</p>'
            +'<button class="hd-patient-secondary hd-survey-retry" data-hd-survey-retry type="button">Повторить</button>');
        if(error&&!error.__hdRetryBound){
            error.__hdRetryBound=true;
            const retry=error.querySelector('[data-hd-survey-retry]');
            if(retry)retry.addEventListener('click',()=>hdPatientSurveyRetry(group));
        }
        return;
    }

    const model=hdPatientSurveyQuestionModel(group,record||{byId:{},items:[]});
    if(!model.questions.length){
        if(loading)return;
        section.setAttribute('data-hd-survey-state','empty');
        hdPatientSurveyDynamicsLine(section,'[data-hd-survey-error]','hd-survey-error','data-hd-survey-error',null);
        hdPatientSurveyDynamicsLine(section,'[data-hd-survey-empty]',
            'hd-patient-section-empty','data-hd-survey-empty',
            '<b>Вопросов нет</b>'
            +'<small>В прохождениях этого опроса нет вопросов — динамику построить не по чему.</small>');
        return;
    }
    section.setAttribute('data-hd-survey-state',loading?'loading':'ready');
    hdPatientSurveyDynamicsLine(section,'[data-hd-survey-empty]','hd-patient-section-empty','data-hd-survey-empty',null);
    hdPatientSurveyDynamicsLine(section,'[data-hd-survey-error]','hd-survey-error','data-hd-survey-error',null);

    const passages=model.passages;
    let hint='История собрана по всем прохождениям этого опроса: вопросы сопоставлены по тексту, '
        +'поэтому видны ответы каждого дня.';
    if(!model.answered){
        hint='В этом опросе ещё нет ни одного ответа: все прохождения пустые. Заполненные ответы появятся здесь.';
    }
    if(loading&&record&&record.count){
        hint='Загружаем ответы прохождений… загружено '+record.loaded+' из '+record.count+'. Блоки ниже обновятся сами.';
    }
    hdPatientSurveyDynamicsLine(section,'[data-hd-survey-hint]','hd-patient-hint','data-hd-survey-hint',
        escapeHtml(hint));
    const note=record.failed
        ?'<span>Не удалось загрузить часть прохождений: '
            +record.failed+' из '+record.count+'. Динамика построена по остальным.</span>'
            +'<button class="hd-survey-retry" data-hd-survey-retry type="button">Повторить</button>'
        :null;
    const noteEl=hdPatientSurveyDynamicsLine(section,'[data-hd-survey-note]',
        'hd-survey-warn','data-hd-survey-note',note);
    if(noteEl&&!noteEl.__hdRetryBound){
        noteEl.__hdRetryBound=true;
        const retry=noteEl.querySelector('[data-hd-survey-retry]');
        if(retry)retry.addEventListener('click',()=>hdPatientSurveyRetry(group));
    }

    let list=section.querySelector('[data-hd-question-list]');
    if(!list){
        list=document.createElement('div');
        list.className='hd-question-list';
        list.setAttribute('data-hd-question-list','');
        section.appendChild(list);
    }
    /* Дифф по ключу вопроса: совпавшие блоки обновляем, новые добавляем,
       лишние убираем. Порядок — как в модели. Во время загрузки, когда блоки
       уже стоят, цифры не пересчитываем: они обновятся на итоговой отрисовке
       (иначе каждая пачка прохождений переписывала все блоки). */
    if(loading&&list.children.length)return;
    const existing={};
    Array.prototype.forEach.call(list.children,node=>{
        const key=String(node.getAttribute('data-hd-question-key')||'');
        if(key)existing[key]=node;
    });
    model.questions.forEach(question=>{
        const key=String(question.key||'');
        const node=existing[key];
        if(node){
            delete existing[key];
            hdPatientQuestionBlockUpdate(node,question,passages);
        }else{
            list.appendChild(hdPatientQuestionBlock(question,passages));
        }
    });
    Object.keys(existing).forEach(key=>{
        const node=existing[key];
        if(node&&node.parentNode===list)list.removeChild(node);
    });
    /* Порядок блоков: appendChild выше двигает старые блоки в конец, поэтому
       выравниваем список по модели одним проходом. */
    hdPatientSurveyQuestionsOrder(list,model.questions);
    hdPatientBindQuestionDynamics(list,group);
}
function hdPatientSurveyQuestionsOrder(list,questions){
    if(!list)return;
    const nodes={};
    Array.prototype.forEach.call(list.children,node=>{
        const key=String(node.getAttribute('data-hd-question-key')||'');
        if(key)nodes[key]=node;
    });
    questions.forEach((question,index)=>{
        const node=nodes[String(question.key||'')];
        if(!node)return;
        const current=list.children[index];
        if(current!==node)list.insertBefore(node,current||null);
    });
}

/* v288: блоки вопросов уже в DOM — монтируем компактную динамику у каждого.
   Функция hdQdynMount живёт в js/app-analytics-and-platform.js (загружается
   после этого файла на обеих страницах кабинета), поэтому проверяем наличие:
   без неё статистика вопросов работает как раньше, без графика.
   v296: график монтируется, когда блок подходит к экрану (IntersectionObserver,
   запас 300 px). Экран опроса с 12 вопросами раньше сразу просил 12 динамик и
   строил 12 SVG — теперь столько, сколько видно, остальные — по прокрутке.
   Заглушка без IntersectionObserver работает как прежде. */
let __hdQdynMountObserver=null;
function hdPatientBindQuestionDynamics(list,group){
    if(!list||!group||typeof hdQdynMount!=='function')return;
    const templateId=String(group.templateId||'');
    const mount=container=>{
        if(container.getAttribute('data-hd-qdyn-mounted')==='1')return;
        container.setAttribute('data-hd-qdyn-mounted','1');
        hdQdynMount(container,templateId,String(container.getAttribute('data-hd-qdyn')||''),
            String(container.getAttribute('data-hd-qdyn-kind')||''));
    };
    const pending=[].slice.call(list.querySelectorAll('[data-hd-qdyn]'))
        .filter(container=>container.getAttribute('data-hd-qdyn-mounted')!=='1');
    if(!pending.length)return;
    if(typeof IntersectionObserver!=='function'){
        pending.forEach(mount);
        return;
    }
    if(!__hdQdynMountObserver){
        __hdQdynMountObserver=new IntersectionObserver(entries=>{
            entries.forEach(entry=>{
                if(!entry.isIntersecting)return;
                __hdQdynMountObserver.unobserve(entry.target);
                mount(entry.target);
            });
        },{rootMargin:'300px 0px'});
    }else{
        /* Прошлый рендер оставил наблюдения за удалёнными блоками. */
        __hdQdynMountObserver.disconnect();
    }
    /* v296: раскладку не читаем. Раньше здесь был getBoundingClientRect на
       каждый блок — это принудительный синхронный layout всего свежего списка
       из двенадцати карточек внутри одного вызова (до 15 мс). Наблюдатель сам
       сообщит о первом кадре, что видно, а что нет. */
    pending.forEach(container=>__hdQdynMountObserver.observe(container));
}

/* Идентификаторы вопроса для эндпоинта динамики, в порядке надёжности:
   код (questionCode/code) → id вопроса шаблона (templateQuestionId) →
   questionId → UUID вопроса прохождения (surveyInstanceQuestionId).
   GET /api/clinician/instances/{id} отдаёт только последний, поэтому у
   вопроса без кода график без него не запросить (v289). */
function hdPatientQuestionDynamicsKeys(question){
    if(!question||typeof question!=='object')return [];
    const values=[question.questionCode,question.code,question.templateQuestionId,
        question.questionId,question.surveyInstanceQuestionId]
        .map(value=>String(value==null?'':value).trim())
        .filter(Boolean);
    return values.filter((value,index)=>values.indexOf(value)===index);
}
/* Модель динамики: вопросы берём из самого свежего прохождения, где они есть
   (у него может не быть ответов), а историю — из всех прохождений. */
function hdPatientSurveyQuestionModel(group,record){
    const items=(group.items||[]).slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
    let source=null;
    for(let index=items.length-1;index>=0;index-=1){
        const detail=record&&record.byId?record.byId[String(items[index].id||'')]:null;
        if(detail&&Array.isArray(detail.questions)&&detail.questions.length){source=detail;break}
    }
    if(!source)return {questions:[],answered:0,passages:items.length};

    const keys=hdPatientQuestionKeys(source.questions);
    const questions=source.questions.map((question,index)=>{
        const dynamicKeys=hdPatientQuestionDynamicsKeys(question);
        return {
            key:keys[index],
            /* v289: весь список кандидатов уходит в data-hd-qdyn; код или
               UUID вопроса шаблона сервер ищет сам, а на 404 клиент пробует
               следующий. Нет ни одного — «Нет данных за период». */
            dynamicKeys:dynamicKeys,
            code:dynamicKeys[0]||'',
            text:String(question.text||'Вопрос'),
            type:String(question.type||''),
            options:(Array.isArray(question.options)?question.options:[])
                .map(option=>String(option==null?'':option))
                .filter(option=>option.trim()!==''),
            history:[],
            answered:0,
            last:null
        };
    });

    items.forEach(item=>{
        const detail=record.byId[String(item.id||'')];
        if(!detail||!Array.isArray(detail.questions))return;
        const detailKeys=hdPatientQuestionKeys(detail.questions);
        detail.questions.forEach((question,index)=>{
            const answer=question.answer==null?'':String(question.answer).trim();
            if(!answer)return;
            const target=questions.find(entry=>entry.key===detailKeys[index]);
            if(!target)return;
            target.history.push({item,question,answer,answeredAt:question.answeredAt||null});
            target.answered+=1;
        });
    });
    questions.forEach(question=>{
        question.last=question.history.length?question.history[question.history.length-1]:null;
    });
    return {
        questions,
        answered:questions.filter(question=>question.answered>0).length,
        passages:items.length
    };
}
/* Ключ вопроса: текст в нижнем регистре + номер повтора в этом прохождении.
   surveyInstanceQuestionId между прохождениями разный, поэтому он не годится. */
function hdPatientQuestionKeys(questions){
    const seen={};
    return questions.map(question=>{
        const base=String(question&&question.text||'').trim().toLowerCase().replace(/\s+/g,' ')||'вопрос';
        seen[base]=(seen[base]||0)+1;
        return base+'#'+seen[base];
    });
}
/* Вид вопроса. v189: да/нет — отдельный вид, в том числе когда backend
   отдаёт его как choice с вариантами «Да»/«Нет» или как boolean/bool. */
function hdPatientQuestionKind(type,options){
    const value=String(type||'').toLowerCase();
    const list=(Array.isArray(options)?options:[])
        .map(option=>String(option==null?'':option).trim().toLowerCase())
        .filter(Boolean);
    const yesNoList=list.length>0&&list.every(option=>['да','нет','yes','no','true','false'].indexOf(option)>=0);
    if(value==='yesno'||value==='yes_no'||value==='boolean'||value==='bool')return 'yesno';
    if((value==='choice'||value==='single'||value==='single_choice')&&yesNoList)return 'yesno';
    if(value==='likert')return 'likert';
    if(value==='choice'||value==='single'||value==='single_choice')return 'choice';
    if(value==='multiple_choice'||value==='multiple')return 'multiple';
    if(value==='scale')return 'scale';
    if(value==='number')return 'number';
    if(value==='date')return 'date';
    return 'text';
}
function hdPatientQuestionKindLabel(kind){
    if(kind==='yesno')return 'Да / Нет';
    if(kind==='choice')return 'Выбор варианта';
    if(kind==='multiple')return 'Несколько вариантов';
    if(kind==='likert')return 'Лайкерт';
    if(kind==='scale')return 'Шкала';
    if(kind==='number')return 'Число';
    if(kind==='date')return 'Дата';
    return 'Текст';
}
function hdPatientNumberValue(value){
    const text=String(value==null?'':value).replace(',','.').trim();
    if(!text)return null;
    const number=Number(text);
    return isFinite(number)?number:null;
}
function hdPatientNumberText(value){
    return String(value).replace('.',',');
}
function hdPatientAnswerDate(entry){
    if(entry&&entry.answeredAt){
        const date=new Date(entry.answeredAt);
        if(!isNaN(date.getTime()))return date.toLocaleDateString('ru-RU',{day:'2-digit',month:'2-digit',year:'numeric'});
    }
    if(entry&&entry.item)return hdClinicianDate(entry.item.date);
    return '';
}
/* Значение ответа для показа: дата из ISO — по-русски, остальное как есть. */
function hdPatientAnswerText(kind,value){
    const text=String(value==null?'':value);
    if(kind==='date'){
        const match=/^(\d{4})-(\d{2})-(\d{2})$/.exec(text.trim());
        if(match)return match[3]+'.'+match[2]+'.'+match[1];
    }
    return text;
}
function hdPatientTimeLabel(item){
    const date=item&&item.startedAt?new Date(item.startedAt):null;
    if(!date||isNaN(date.getTime()))return '';
    return String(date.getHours()).padStart(2,'0')+':'+String(date.getMinutes()).padStart(2,'0');
}

/* ── v196: динамика по вопросам — своё представление на каждый тип ─────
   Раньше choice/multiple выглядели одинаковыми полосами, scale/number —
   одной линией, text/date — списком значений. Теперь:
     choice   — donut по вариантам и легенда с числом и процентом;
     multiple — общая stacked-полоса и полосы по вариантам (% от ответов);
     yesno    — сегментная полоса, крупные «Да / Нет» и «Другое»;
     scale    — линия по датам со средним (пунктир) и min/max;
     number   — гистограмма по диапазонам, среднее и медиана;
     date     — временная шкала точек и даты последних ответов;
     text     — частые значения с полосами и последние ответы;
     likert   — diverging-бары «скорее нет / нейтрально / скорее да».
   Всё на SVG и CSS, без библиотек: блоки тянутся по контейнеру, поэтому
   читаемы и на 390 px, и на 1440 px, и в тёмной теме. */
const HD_QVIZ_MAX_SEGMENTS=8;

function hdQvizSegClass(index){
    return 'is-'+((Number(index)||0)%HD_QVIZ_MAX_SEGMENTS+1);
}
function hdQvizPercent(part,total){
    return total?Math.round(part/total*100):0;
}
function hdQvizEmpty(){
    return '<p class="hd-question-empty">Нет ответов</p>';
}
function hdQvizFoot(text){
    return text?'<p class="hd-qfoot">'+escapeHtml(text)+'</p>':'';
}
function hdQvizAnswers(total){
    return total+' '+plural(total,'ответ','ответа','ответов');
}
/* Пять ячеек статистики: те же классы, что у v190, поэтому тема и масштаб
   текста подхватываются без новых правил. */
function hdQvizStats(items){
    return '<div class="hd-qnum-stats">'+items.map(item=>'<span class="hd-qnum-stat"><small>'
        +escapeHtml(item.label)+'</small><b>'+escapeHtml(String(item.value))+'</b></span>').join('')+'</div>';
}

/* Считаем варианты выбора. multiple хранит выбранные варианты через «;»,
   поэтому total — число отметок, answers — число ответов (прохождений). */
function hdQvizChoiceCounts(question,multiple){
    const counts={},order=[];
    (Array.isArray(question.options)?question.options:[]).forEach(option=>{
        if(!(option in counts)){counts[option]=0;order.push(option)}
    });
    let total=0;
    const history=Array.isArray(question.history)?question.history:[];
    history.forEach(entry=>{
        const labels=multiple
            ?String(entry.answer==null?'':entry.answer).split(';').map(part=>part.trim()).filter(Boolean)
            :[String(entry.answer==null?'':entry.answer).trim()].filter(Boolean);
        labels.forEach(label=>{
            if(!(label in counts)){counts[label]=0;order.push(label)}
            counts[label]+=1;
            total+=1;
        });
    });
    return {counts,order,total,answers:history.length};
}

/* Числовые ответы: points сохраняют дату прохождения, values — числа.
   Нечисловые значения не теряются, а считаются отдельно (skipped). */
function hdQvizNumericPoints(question){
    const points=[];
    let skipped=0;
    (Array.isArray(question.history)?question.history:[]).forEach(entry=>{
        const value=hdPatientNumberValue(entry.answer);
        if(value!=null)points.push({value,entry});
        else skipped+=1;
    });
    if(!points.length)return null;
    return {points,skipped,values:points.map(point=>point.value)};
}

/* Линия по датам: точки в порядке прохождений, среднее — пунктиром. */
function hdQvizLine(points,mean){
    const width=600,height=150,padX=12,padY=20;
    const values=points.map(point=>point.value);
    let min=Math.min.apply(null,values),max=Math.max.apply(null,values);
    if(min===max){min=min-1;max=max+1}
    const step=points.length>1?(width-2*padX)/(points.length-1):0;
    const xFor=index=>points.length>1?padX+step*index:width/2;
    const yFor=value=>padY+(height-2*padY)*(1-(value-min)/(max-min));
    const coords=points.map((point,index)=>({x:xFor(index),y:yFor(point.value)}));
    const line=coords.map((point,index)=>(index?'L':'M')+point.x.toFixed(1)+' '+point.y.toFixed(1)).join(' ');
    const dots=coords.map(point=>'<circle class="hd-qchart-dot" cx="'+point.x.toFixed(1)
        +'" cy="'+point.y.toFixed(1)+'" r="5"></circle>').join('');
    const meanY=isFinite(mean)?yFor(mean):null;
    const meanLine=meanY==null?'':'<line class="hd-qchart-mean" x1="0" y1="'+meanY.toFixed(1)
        +'" x2="'+width+'" y2="'+meanY.toFixed(1)+'"></line>';
    const guides='<line class="hd-qchart-grid" x1="0" y1="'+padY+'" x2="'+width+'" y2="'+padY+'"></line>'
        +'<line class="hd-qchart-grid" x1="0" y1="'+(height-padY)+'" x2="'+width+'" y2="'+(height-padY)+'"></line>';
    const skip=points.length>8?2:1;
    const axis='<div class="hd-qchart-axis">'+points.map((point,index)=>{
        const show=index%skip===0||index===points.length-1;
        return '<span'+(show?'':' aria-hidden="true"')+'>'
            +(show?escapeHtml(hdPatientAxisLabel(point.entry.item)):'')+'</span>';
    }).join('')+'</div>';
    return '<svg class="hd-qchart-svg" viewBox="0 0 '+width+' '+height+'" role="img" aria-label="'
        +escapeHtml(hdT('Динамика ответов по датам'))+'">'
        +guides+meanLine
        +(points.length>1?'<path class="hd-qchart-line" d="'+line+'"></path>':'')
        +dots+'</svg>'+axis;
}

/* Диапазоны для гистограммы: равные интервалы между min и max ответом. */
function hdQvizBins(values,count){
    const numbers=(Array.isArray(values)?values:[]).filter(value=>isFinite(value));
    if(!numbers.length)return [];
    const min=Math.min.apply(null,numbers),max=Math.max.apply(null,numbers);
    if(min===max)return [{from:min,to:max,count:numbers.length}];
    const step=(max-min)/count;
    const bins=[];
    for(let index=0;index<count;index+=1){
        bins.push({
            from:min+step*index,
            to:index===count-1?max:min+step*(index+1),
            count:0
        });
    }
    numbers.forEach(value=>{
        let index=Math.floor((value-min)/step);
        if(index<0)index=0;
        if(index>=count)index=count-1;
        bins[index].count+=1;
    });
    return bins;
}
function hdQvizRangeLabel(bin){
    const from=Math.round(bin.from*10)/10;
    const to=Math.round(bin.to*10)/10;
    if(from===to)return hdPatientNumberText(from);
    return hdPatientNumberText(from)+'–'+hdPatientNumberText(to);
}

/* ── single / choice: donut + легенда ──────────────────────────── */
function hdPatientQuestionDonut(question){
    const data=hdQvizChoiceCounts(question,false);
    if(!data.total)return hdQvizEmpty();
    /* Длина окружности при r=46: 2·π·46 ≈ 289.03. Доли откладываем
       stroke-dasharray/dashoffset — так не нужны пути и JS-математика
       с координатами дуг. */
    const circumference=289.03;
    let offset=0;
    const segments=data.order.map((label,index)=>{
        const count=data.counts[label]||0;
        if(!count)return '';
        const length=circumference*count/data.total;
        const arc='<circle class="hd-qdonut-seg '+hdQvizSegClass(index)+'" cx="60" cy="60" r="46"'
            +' stroke-dasharray="'+length.toFixed(2)+' '+(circumference-length).toFixed(2)+'"'
            +' stroke-dashoffset="'+(-offset).toFixed(2)+'"></circle>';
        offset+=length;
        return arc;
    }).join('');
    const legend=data.order.map((label,index)=>{
        const count=data.counts[label]||0;
        return '<li><i class="hd-qdot '+hdQvizSegClass(index)+'" aria-hidden="true"></i>'
            +'<b>'+escapeHtml(label)+'</b><em>'+count+' · '+hdQvizPercent(count,data.total)+'%</em></li>';
    }).join('');
    const aria=data.order.map((label,index)=>label+': '+data.counts[label]
        +' ('+hdQvizPercent(data.counts[label],data.total)+'%)').join('; ');
    const foot=hdLang()==='en'
        ?hdQvizAnswers(data.total)+' in the distribution'
        :hdQvizAnswers(data.total)+' в распределении';
    return '<div class="hd-qviz hd-qviz-choice">'
        +'<div class="hd-qdonut-wrap">'
        +'<span class="hd-qdonut-box">'
        +'<svg class="hd-qdonut" viewBox="0 0 120 120" role="img" aria-label="'+escapeHtml(aria)+'">'
        +'<circle class="hd-qdonut-track" cx="60" cy="60" r="46"></circle>'
        +'<g transform="rotate(-90 60 60)">'+segments+'</g></svg>'
        +'<span class="hd-qdonut-center"><b>'+data.total+'</b><small>'
        +escapeHtml(plural(data.total,'ответ','ответа','ответов'))+'</small></span>'
        +'</span>'
        +'<ul class="hd-qlegend">'+legend+'</ul>'
        +'</div>'+hdQvizFoot(foot)+'</div>';
}

/* ── multiple: stacked-полоса + полосы по вариантам ────────────── */
function hdPatientQuestionMultiple(question){
    const data=hdQvizChoiceCounts(question,true);
    if(!data.total)return hdQvizEmpty();
    const segments=data.order.map((label,index)=>{
        const percent=hdQvizPercent(data.counts[label]||0,data.total);
        if(!percent)return '';
        return '<i class="'+hdQvizSegClass(index)+'" style="width:'+percent+'%"></i>';
    }).join('');
    const rows=data.order.map((label,index)=>{
        const count=data.counts[label]||0;
        /* Процент от ответов, а не от числа отметок: «вариант выбрали
           в 60 % ответов» — так понятнее, чем доля внутри всех галочек. */
        const percent=hdQvizPercent(count,data.answers);
        return '<li class="hd-qmrow"><span class="hd-qmrow-head">'
            +'<i class="hd-qdot '+hdQvizSegClass(index)+'" aria-hidden="true"></i>'
            +'<b>'+escapeHtml(label)+'</b><em>'+count+' · '+percent+'%</em></span>'
            +'<span class="hd-qmrow-track"><i class="'+hdQvizSegClass(index)+'" style="width:'+percent+'%"></i></span>'
            +'</li>';
    }).join('');
    const aria=data.order.map((label,index)=>label+': '+data.counts[label]
        +' ('+hdQvizPercent(data.counts[label],data.answers)+'% of answers)').join('; ');
    const foot=hdLang()==='en'
        ?data.total+' '+plural(data.total,'вариант','варианта','вариантов')+' in '
            +data.answers+' '+plural(data.answers,'ответ','ответа','ответов')
        :'Отмечено '+data.total+' '+plural(data.total,'вариант','варианта','вариантов')
            +' в '+data.answers+' '+plural(data.answers,'ответе','ответах','ответах');
    return '<div class="hd-qviz hd-qviz-multiple">'
        +'<div class="hd-qstack" role="img" aria-label="'+escapeHtml(aria)+'">'+segments+'</div>'
        +'<ul class="hd-qlegend hd-qlegend-rows">'+rows+'</ul>'
        +hdQvizFoot(foot)+'</div>';
}

/* ── scale: линия по датам со средним и min/max ────────────────── */
function hdPatientQuestionScale(question){
    const data=hdQvizNumericPoints(question);
    if(!data)return hdPatientQuestionValues(question,'scale');
    const values=data.values;
    const min=Math.min.apply(null,values);
    const max=Math.max.apply(null,values);
    const mean=values.reduce((sum,value)=>sum+value,0)/values.length;
    const median=hdPatientMedian(values);
    const stats=hdQvizStats([
        {label:'Среднее',value:hdPatientStatNumber(mean)},
        {label:'Медиана',value:hdPatientStatNumber(median)},
        {label:'Минимум',value:hdPatientStatNumber(min)},
        {label:'Максимум',value:hdPatientStatNumber(max)},
        {label:'Ответов',value:values.length}
    ]);
    const caption=(hdLang()==='en'
        ?'Average line · values from '+hdPatientNumberText(min)+' to '+hdPatientNumberText(max)
            +' · '+hdQvizAnswers(values.length)+(data.skipped?', non-numeric values: '+data.skipped:'')
        :'Пунктир — среднее · значения от '+hdPatientNumberText(min)+' до '+hdPatientNumberText(max)
            +' · '+hdQvizAnswers(values.length)+(data.skipped?', не числовых значений: '+data.skipped:''));
    return '<div class="hd-qviz hd-qviz-scale">'+stats
        +'<div class="hd-qchart">'+hdQvizLine(data.points,mean)+'</div>'
        +'<p class="hd-qchart-caption">'+escapeHtml(caption)+'</p></div>';
}

/* ── number: гистограмма распределения + среднее/медиана ───────── */
function hdPatientQuestionNumber(question){
    const data=hdQvizNumericPoints(question);
    if(!data)return hdPatientQuestionValues(question,'number');
    const values=data.values;
    const min=Math.min.apply(null,values);
    const max=Math.max.apply(null,values);
    const mean=values.reduce((sum,value)=>sum+value,0)/values.length;
    const median=hdPatientMedian(values);
    const stats=hdQvizStats([
        {label:'Среднее',value:hdPatientStatNumber(mean)},
        {label:'Медиана',value:hdPatientStatNumber(median)},
        {label:'Минимум',value:hdPatientStatNumber(min)},
        {label:'Максимум',value:hdPatientStatNumber(max)},
        {label:'Ответов',value:values.length}
    ]);
    const bins=hdQvizBins(values,Math.min(5,Math.max(2,values.length)));
    const peak=bins.reduce((top,bin)=>Math.max(top,bin.count),0);
    const columns=bins.map(bin=>{
        const percent=peak?Math.round(bin.count/peak*100):0;
        return '<div class="hd-qhist-col">'
            +'<span class="hd-qhist-count">'+bin.count+'</span>'
            +'<span class="hd-qhist-track"><i class="hd-qhist-bar" style="height:'+percent+'%"></i></span>'
            +'<span class="hd-qhist-range">'+escapeHtml(hdQvizRangeLabel(bin))+'</span></div>';
    }).join('');
    const aria=(hdLang()==='en'?'Distribution across ':'Распределение по ')
        +bins.length+' '+(hdLang()==='en'?'ranges':'диапазонам')+': '
        +bins.map(bin=>hdQvizRangeLabel(bin)+' — '+bin.count).join(', ');
    const caption=(hdLang()==='en'
        ?'Ranges from '+hdPatientNumberText(min)+' to '+hdPatientNumberText(max)
            +' · '+hdQvizAnswers(values.length)+(data.skipped?', non-numeric values: '+data.skipped:'')
        :'Диапазоны от '+hdPatientNumberText(min)+' до '+hdPatientNumberText(max)
            +' · '+hdQvizAnswers(values.length)+(data.skipped?', не числовых значений: '+data.skipped:''));
    return '<div class="hd-qviz hd-qviz-number">'+stats
        +'<div class="hd-qhist" role="img" aria-label="'+escapeHtml(aria)+'">'+columns+'</div>'
        +'<p class="hd-qchart-caption">'+escapeHtml(caption)+'</p></div>';
}

/* ── date: временная шкала точек ───────────────────────────────── */
function hdQvizDateValue(entry){
    const raw=entry&&entry.answer!=null?entry.answer:'';
    const text=String(raw).trim();
    const match=/^(\d{4})-(\d{2})-(\d{2})/.exec(text);
    if(match){
        const time=Date.UTC(Number(match[1]),Number(match[2])-1,Number(match[3]));
        if(isFinite(time))return time;
    }
    if(entry&&entry.answeredAt){
        const time=new Date(entry.answeredAt).getTime();
        if(isFinite(time))return time;
    }
    return null;
}
function hdPatientQuestionDate(question){
    const history=Array.isArray(question.history)?question.history:[];
    const entries=history.map(entry=>{
        const time=hdQvizDateValue(entry);
        if(time==null)return null;
        return {entry,time,label:hdPatientAnswerText('date',entry.answer)};
    }).filter(Boolean);
    if(!entries.length)return hdPatientQuestionValues(question,'date');
    entries.sort((a,b)=>a.time-b.time);
    const min=entries[0].time,max=entries[entries.length-1].time;
    const span=max-min;
    const dots=entries.map(item=>{
        const fraction=span>0?(item.time-min)/span:0.5;
        return '<span class="hd-qtl-dot" title="'+escapeHtml(item.label)+'" style="left:'
            +(4+92*fraction).toFixed(2)+'%"></span>';
    }).join('');
    const latest=entries.slice(-3).reverse().map(item=>{
        const answered=(item.entry&&hdPatientAnswerDate(item.entry))||'';
        const showDate=answered&&answered!==item.label;
        return '<li><b>'+escapeHtml(item.label)+'</b>'
            +(showDate?'<small>'+escapeHtml(answered)+'</small>':'')+'</li>';
    }).join('');
    const aria=(hdLang()==='en'?'Answer dates from ':'Даты ответов с ')
        +entries[0].label+(hdLang()==='en'?' to ':' по ')+entries[entries.length-1].label;
    const foot=(hdLang()==='en'
        ?entries.length+' '+(entries.length===1?'date':'dates')+' from '
            +entries[0].label+' to '+entries[entries.length-1].label
        :entries.length+' '+plural(entries.length,'дата','даты','дат')+' с '
            +entries[0].label+' по '+entries[entries.length-1].label);
    return '<div class="hd-qviz hd-qviz-date">'
        +'<div class="hd-qtl" role="img" aria-label="'+escapeHtml(aria)+'">'+dots+'</div>'
        +'<div class="hd-qtl-axis"><span>'+escapeHtml(entries[0].label)+'</span>'
        +'<span>'+escapeHtml(entries[entries.length-1].label)+'</span></div>'
        +'<div class="hd-qviz-block"><span class="hd-qviz-kicker">Последние значения</span>'
        +'<ul class="hd-qvalues">'+latest+'</ul></div>'
        +hdQvizFoot(foot)+'</div>';
}

/* ── text: частые значения + последние ответы ──────────────────── */
function hdPatientQuestionText(question){
    const history=Array.isArray(question.history)?question.history:[];
    const groups={},order=[];
    history.forEach(entry=>{
        const text=String(entry.answer==null?'':entry.answer).trim();
        if(!text)return;
        const key=text.toLowerCase();
        if(!groups[key]){groups[key]={label:text,count:0};order.push(key)}
        groups[key].count+=1;
    });
    if(!history.length)return hdQvizEmpty();
    const total=history.length;
    const top=order.map(key=>groups[key])
        .sort((a,b)=>b.count-a.count||(a.label.toLowerCase()<b.label.toLowerCase()?-1:1))
        .slice(0,5);
    const peak=top[0]?top[0].count:0;
    const rows=top.map(item=>{
        const width=peak?Math.round(item.count/peak*100):0;
        return '<li class="hd-qmrow"><span class="hd-qmrow-head"><b>'+escapeHtml(item.label)+'</b>'
            +'<em>'+item.count+' · '+hdQvizPercent(item.count,total)+'%</em></span>'
            +'<span class="hd-qmrow-track is-plain"><i style="width:'+width+'%"></i></span></li>';
    }).join('');
    const latest=history.slice(-3).reverse().map(entry=>{
        const text=hdPatientAnswerText('text',entry.answer);
        const date=hdPatientAnswerDate(entry);
        return '<li><b title="'+escapeHtml(text)+'">'+escapeHtml(text)+'</b>'
            +(date?'<small>'+escapeHtml(date)+'</small>':'')+'</li>';
    }).join('');
    const foot=(hdLang()==='en'
        ?total+' '+plural(total,'ответ','ответа','ответов')+' · distinct values '+order.length
        :'Ответили '+total+' '+plural(total,'раз','раза','раз')
            +' · разных значений '+order.length);
    return '<div class="hd-qviz hd-qviz-text">'
        +'<div class="hd-qviz-block"><span class="hd-qviz-kicker">Частые значения</span>'
        +'<ul class="hd-qlegend hd-qlegend-rows">'+rows+'</ul></div>'
        +'<div class="hd-qviz-block"><span class="hd-qviz-kicker">Последние значения</span>'
        +'<ul class="hd-qvalues">'+latest+'</ul></div>'
        +hdQvizFoot(foot)+'</div>';
}

/* ── likert: diverging-бары ────────────────────────────────────── */
function hdQvizLikertBuckets(question){
    const answers=(Array.isArray(question.history)?question.history:[])
        .map(entry=>String(entry.answer==null?'':entry.answer).trim())
        .filter(Boolean);
    if(!answers.length)return null;
    const numeric=answers.map(hdPatientNumberValue);
    if(numeric.every(value=>value!=null)){
        const min=Math.min.apply(null,numeric);
        const max=Math.max.apply(null,numeric);
        const result={negative:0,neutral:0,positive:0};
        if(max===min){
            /* Все ответы одинаковые: «нейтрально» — единственное честное
               прочтение, делить нечего. */
            result.neutral=numeric.length;
            return result;
        }
        const middle=(min+max)/2;
        numeric.forEach(value=>{
            if(value<middle)result.negative+=1;
            else if(value>middle)result.positive+=1;
            else result.neutral+=1;
        });
        return result;
    }
    const options=(Array.isArray(question.options)?question.options:[]).map(option=>String(option).trim());
    if(options.length<2)return null;
    const indexOf={};
    options.forEach((option,index)=>{if(!(option in indexOf))indexOf[option]=index});
    const matched=answers.filter(answer=>answer in indexOf);
    if(!matched.length)return null;
    const span=Math.max(1,options.length-1);
    const result={negative:0,neutral:0,positive:0};
    matched.forEach(answer=>{
        const ratio=indexOf[answer]/span;
        if(ratio<0.34)result.negative+=1;
        else if(ratio>0.66)result.positive+=1;
        else result.neutral+=1;
    });
    return result;
}
function hdPatientQuestionLikert(question){
    const buckets=hdQvizLikertBuckets(question);
    if(!buckets)return hdPatientQuestionBars(question,'choice');
    const total=buckets.negative+buckets.neutral+buckets.positive;
    if(!total)return hdQvizEmpty();
    /* Полоса каждой стороны занимает половину ширины, поэтому длина
       считается от общего числа ответов и удваивается: 40 % ответов
       занимают 80 % своей половины, то есть 40 % всей полосы. */
    const length=count=>Math.min(100,Math.round(count/total*200));
    const side=(name,label,count)=>'<div class="hd-qdiv-side '+name+'">'
        +'<b>'+hdQvizPercent(count,total)+'%</b>'
        +'<span class="hd-qdiv-bar"><i style="width:'+length(count)+'%"></i></span>'
        +'<small><span class="hd-qdiv-label">'+escapeHtml(label)+'</span> · '+count+'</small></div>';
    const aria=hdQvizPercent(buckets.negative,total)+'% / '
        +hdQvizPercent(buckets.neutral,total)+'% / '+hdQvizPercent(buckets.positive,total)+'%';
    const foot=(hdLang()==='en'
        ?'Negative, neutral and positive answers · '+total
        :'Отрицательные, нейтральные и положительные ответы · '+total);
    return '<div class="hd-qdiv" role="img" aria-label="'+escapeHtml(aria)+'">'
        +'<div class="hd-qdiv-grid">'
        +side('is-neg','Скорее нет',buckets.negative)
        +side('is-neutral','Нейтрально',buckets.neutral)
        +side('is-pos','Скорее да',buckets.positive)
        +'</div>'+hdQvizFoot(foot)+'</div>';
}

/* v294: «Было → стало» — предыдущий и последний ответ на вопрос. Это факт из
   прохождений, а не вычисленная оценка; при одном ответе строки нет — тогда
   остаётся «Последний ответ». */
function hdPatientQuestionChange(question,kind){
    const history=question&&Array.isArray(question.history)?question.history:[];
    if(history.length<2)return '';
    const previous=history[history.length-2];
    const current=history[history.length-1];
    const from=hdPatientAnswerText(kind,previous.answer);
    const to=hdPatientAnswerText(kind,current.answer);
    if(!from&&!to)return '';
    const fromDate=hdPatientAnswerDate(previous);
    const toDate=hdPatientAnswerDate(current);
    const dates=fromDate&&toDate&&fromDate!==toDate?fromDate+' → '+toDate:(toDate||fromDate);
    return '<p class="hd-question-change"><small>Было → стало</small>'
        +'<b>'+escapeHtml(from||'—')+'</b>'
        +'<span aria-hidden="true" class="hd-question-change-arrow">→</span>'
        +'<b class="is-current">'+escapeHtml(to||'—')+'</b>'
        +(dates?'<em>'+escapeHtml(dates)+'</em>':'')+'</p>';
}
/* v296: блок вопроса разбит на части, чтобы догрузка прохождений обновляла
   цифры на месте, а не пересобирала весь список. Пока пересобирался список,
   из DOM исчезали уже смонтированные графики динамики — их приходилось
   монтировать заново на каждую пачку прохождений (12 вопросов × 6 пачек). */
function hdPatientQuestionParts(question,passages){
    const kind=hdPatientQuestionKind(question.type,question.options);
    const last=question.last;
    let body=hdQvizEmpty();
    if(last){
        if(kind==='yesno')body=hdPatientQuestionYesNo(question);
        else if(kind==='choice')body=hdPatientQuestionDonut(question);
        else if(kind==='multiple')body=hdPatientQuestionMultiple(question);
        else if(kind==='scale')body=hdPatientQuestionScale(question);
        else if(kind==='number')body=hdPatientQuestionNumber(question);
        else if(kind==='likert')body=hdPatientQuestionLikert(question);
        else if(kind==='date')body=hdPatientQuestionDate(question);
        else body=hdPatientQuestionText(question);
    }
    const answeredLabel=question.answered
        ?question.answered+' '+plural(question.answered,'ответ','ответа','ответов')
        :'ответов нет';
    /* У каждого блока — заголовок, число ответов и дата последнего ответа.
       У вопроса-даты значение и дата совпадают, поэтому дата не дублируется.
       v294: при двух и более ответах вместо «Последний ответ» — «Было → стало». */
    const lastValue=last?hdPatientAnswerText(kind,last.answer):'';
    const lastDate=last?(hdPatientAnswerDate(last)||''):'';
    const showDate=lastDate&&!(kind==='date'&&lastValue===lastDate);
    const change=hdPatientQuestionChange(question,kind);
    const lastLabel=change||(last
        ?'<p class="hd-question-last"><small>Последний ответ</small><b>'
            +escapeHtml(lastValue)+'</b>'
            +(showDate?'<em>'+escapeHtml(lastDate)+'</em>':'')+'</p>'
        :'');
    return {
        kind,
        header:'<header class="hd-question-head" data-hd-question-head><h4>'+escapeHtml(question.text)+'</h4>'
            +'<span class="hd-question-type">'+escapeHtml(hdPatientQuestionKindLabel(kind))+'</span></header>',
        meta:'<p class="hd-question-meta" data-hd-question-meta>'+escapeHtml(answeredLabel)
            +' · '+escapeHtml(String(passages||0)+' '+plural(Number(passages)||0,'прохождение','прохождения','прохождений'))+'</p>',
        body,
        lastLabel,
        keys:question.dynamicKeys&&question.dynamicKeys.length
            ?question.dynamicKeys:[question.code||'']
    };
}
/* Полная разметка блока. Одна строка — один парсинг HTML, поэтому
   пересборка блока без смонтированного графика дешевле четырёх частичных. */
function hdPatientQuestionBlockHtml(parts){
    return parts.header+parts.meta
        +'<div class="hd-question-split"><div class="hd-question-body" data-hd-question-body>'
        +parts.body+'</div>'
        +'<aside aria-label="Динамика ответов" class="hd-qdyn" data-hd-qdyn="'
        +escapeHtml(parts.keys.join(','))
        +'" data-hd-qdyn-kind="'+escapeHtml(parts.kind)+'"></aside></div>'
        +'<div data-hd-question-tail>'+parts.lastLabel+'</div>';
}
function hdPatientQuestionBlock(question,passages){
    const parts=hdPatientQuestionParts(question,passages);
    const block=document.createElement('article');
    block.className='hd-question';
    block.setAttribute('data-hd-question','');
    block.setAttribute('data-hd-question-key',String(question.key||''));
    block.setAttribute('data-hd-question-kind',parts.kind);
    /* v288: статистика слева, компактная динамика за период — справа.
       Пустой aside заполняет hdPatientBindQuestionDynamics после вставки
       блока в DOM (данные грузит hdQdynMount из app-analytics-and-platform).
       v296: части блока запоминаются на самом элементе — при догрузке
       прохождений переписываются только изменившиеся, а смонтированный
       график динамики остаётся на месте. */
    block.innerHTML=hdPatientQuestionBlockHtml(parts);
    block.__hdParts=parts;
    return block;
}
/* Точечное обновление блока вопроса: заголовок, счётчики и статистика — заново,
   график динамики не трогаем (он живёт в своём aside). Не изменилось ничего —
   выходим, не касаясь DOM. */
function hdPatientQuestionBlockUpdate(block,question,passages){
    if(!block)return;
    const parts=hdPatientQuestionParts(question,passages);
    const prev=block.__hdParts;
    if(!prev){
        block.innerHTML=hdPatientQuestionBlockHtml(parts);
        block.__hdParts=parts;
        return;
    }
    block.setAttribute('data-hd-question-key',String(question.key||''));
    block.setAttribute('data-hd-question-kind',parts.kind);
    const aside=block.querySelector('.hd-qdyn');
    const mounted=!!aside&&aside.getAttribute('data-hd-qdyn-mounted')==='1';
    if(!mounted){
        if(prev.header===parts.header&&prev.meta===parts.meta&&prev.body===parts.body
            &&prev.lastLabel===parts.lastLabel)return;
        /* Графика ещё нет — блок можно переписать целиком, одним парсингом. */
        block.innerHTML=hdPatientQuestionBlockHtml(parts);
        block.__hdParts=parts;
        return;
    }
    if(prev.header!==parts.header){
        const header=block.querySelector('[data-hd-question-head]');
        if(header)header.outerHTML=parts.header;
    }
    if(prev.meta!==parts.meta){
        const meta=block.querySelector('[data-hd-question-meta]');
        if(meta)meta.outerHTML=parts.meta;
    }
    if(prev.body!==parts.body){
        const body=block.querySelector('[data-hd-question-body]');
        if(body)body.innerHTML=parts.body;
    }
    if(prev.lastLabel!==parts.lastLabel){
        const tail=block.querySelector('[data-hd-question-tail]');
        if(tail)tail.innerHTML=parts.lastLabel;
    }
    block.__hdParts=parts;
}



/* ── v189/v196: «Да / Нет» — статистика, а не текст ─────────────────
   Ответы нормализуются в три корзины: да, нет и «другое». Неизвестные
   значения не теряются: они попадают в отдельную карточку, сегмент
   полосы и подпись. Если варианты не пришли, подписи — «Да» и «Нет».
   v196: «Другое» стало третьей карточкой, дата последнего ответа
   переехала в общий подвал блока (он есть у каждого типа). */
function hdPatientYesNoBucket(answer){
    const text=String(answer==null?'':answer).trim().toLowerCase();
    if(!text)return '';
    if(/^(да|yes|y|true|1|верно|так)([\s,.!;:—–-]|$)/.test(text))return 'yes';
    if(/^(нет|no|n|false|0|неверно)([\s,.!;:—–-]|$)/.test(text))return 'no';
    return 'other';
}
function hdPatientQuestionYesNo(question){
    const counts={yes:0,no:0,other:0};
    const unknown={};
    let total=0;
    (Array.isArray(question.history)?question.history:[]).forEach(entry=>{
        const bucket=hdPatientYesNoBucket(entry.answer);
        if(bucket==='yes')counts.yes+=1;
        else if(bucket==='no')counts.no+=1;
        else{
            counts.other+=1;
            const label=String(entry.answer==null?'':entry.answer).trim()||'Пустое значение';
            unknown[label]=(unknown[label]||0)+1;
        }
        total+=1;
    });
    if(!total)return '<p class="hd-question-empty">Нет ответов</p>';
    const percent=value=>total?Math.round(value/total*100):0;
    const yesPercent=percent(counts.yes);
    const noPercent=percent(counts.no);
    const otherPercent=percent(counts.other);
    const countLabel=(value)=>value+' '+plural(value,'ответ','ответа','ответов');
    const unknownText=Object.keys(unknown)
        .map(label=>'«'+label+'» — '+unknown[label])
        .join(', ');
    const aria=hdLang()==='en'
        ?'Yes: '+yesPercent+' percent, '+counts.yes+' answers. No: '+noPercent
            +' percent, '+counts.no+' answers.'+(counts.other?', other: '+counts.other:'')
        :'Да: '+yesPercent+' процентов, '+counts.yes+' ответов. Нет: '+noPercent
            +' процентов, '+counts.no+' ответов.'+(counts.other?', другое: '+counts.other:'');
    const yesLabel=hdLang()==='en'?'Yes':'Да';
    const noLabel=hdLang()==='en'?'No':'Нет';
    const otherLabel=hdLang()==='en'?'Other':'Другое';
    /* Ширина сегмента «Другое» — честный процент, но не меньше 3 %,
       иначе незаметный сегмент выглядел бы как отсутствие данных. */
    const otherWidth=counts.other?Math.max(3,otherPercent):0;
    return '<div class="hd-qyesno">'
        +'<div class="hd-qyn-sides'+(counts.other?' has-other':'')+'">'
        +'<div class="hd-qyn-side is-yes"><small>'+yesLabel+'</small><b>'+yesPercent+'%</b><em>'+countLabel(counts.yes)+'</em></div>'
        +'<div class="hd-qyn-side is-no"><small>'+noLabel+'</small><b>'+noPercent+'%</b><em>'+countLabel(counts.no)+'</em></div>'
        +(counts.other?'<div class="hd-qyn-side is-other"><small>'+otherLabel+'</small><b>'+otherPercent+'%</b><em>'+countLabel(counts.other)+'</em></div>':'')
        +'</div>'
        +'<div class="hd-qyn-stack" role="img" aria-label="'+escapeHtml(aria)+'">'
        +'<i class="is-yes" style="width:'+yesPercent+'%"></i>'
        +(counts.other?'<i class="is-other" style="width:'+otherWidth+'%"></i>':'')
        +'<i class="is-no" style="width:'+noPercent+'%"></i>'
        +'</div>'
        +'<div class="hd-qyn-legend">'
        +'<span><i class="is-yes" aria-hidden="true"></i>'+yesLabel+' — '+counts.yes+'</span>'
        +'<span><i class="is-no" aria-hidden="true"></i>'+noLabel+' — '+counts.no+'</span>'
        +(counts.other?'<span><i class="is-other" aria-hidden="true"></i>'+otherLabel+' — '+counts.other+'</span>':'')
        +'</div>'
        +'<p class="hd-qyn-foot">'+escapeHtml(countLabel(total))+'</p>'
        +(counts.other?'<p class="hd-qyn-unknown">'+(hdLang()==='en'?'Not counted in Yes/No: ':'Не вошли в «Да/Нет»: ')
            +'<span data-hd-server-data>'+escapeHtml(unknownText)+'</span></p>':'')
        +'</div>';
}

function hdPatientQuestionBars(question,kind){
    const counts={},order=[];
    question.options.forEach(option=>{if(!(option in counts)){counts[option]=0;order.push(option)}});
    let total=0;
    question.history.forEach(entry=>{
        const labels=kind==='multiple'
            ?entry.answer.split(';').map(part=>part.trim()).filter(Boolean)
            :[entry.answer];
        labels.forEach(label=>{
            if(!(label in counts)){counts[label]=0;order.push(label)}
            counts[label]+=1;
            total+=1;
        });
    });
    if(!total)return '<p class="hd-question-empty">'+(hdLang()==='en'?'No answers':'Нет ответов')+'</p>';
    const foot=kind==='multiple'
        ?(hdLang()==='en'
            ?total+' '+plural(total,'вариант','варианта','вариантов')+' in '
                +question.history.length+' '+plural(question.history.length,'ответе','ответах','ответах')
            :'Отмечено '+total+' '+plural(total,'вариант','варианта','вариантов')
                +' в '+question.history.length+' '+plural(question.history.length,'ответе','ответах','ответах'))
        :total+' '+plural(total,'ответ','ответа','ответов')
            +(hdLang()==='en'?' in the distribution':' в распределении');
    return '<div class="hd-qbars">'+order.map(label=>{
        const count=counts[label]||0;
        const percent=Math.round(count/total*100);
        return '<div class="hd-qbar">'
            +'<span class="hd-qbar-label"><b>'+escapeHtml(label)+'</b><em>'+count+' · '+percent+'%</em></span>'
            +'<span class="hd-qbar-track"><i style="width:'+percent+'%"></i></span>'
            +'</div>';
    }).join('')+'</div>'+'<p class="hd-qfoot">'+escapeHtml(foot)+'</p>';
}

/* Число в тексте статистики: целое без хвоста, дробное — с одним знаком. */
function hdPatientStatNumber(value){
    const number=Number(value);
    if(!isFinite(number))return '—';
    const rounded=Math.round(number*10)/10;
    return Number.isInteger(rounded)?String(rounded):rounded.toFixed(1).replace('.',',');
}
function hdPatientMedian(values){
    const list=(Array.isArray(values)?values:[]).slice().sort((a,b)=>a-b);
    if(!list.length)return null;
    const middle=Math.floor(list.length/2);
    return list.length%2?list[middle]:(list[middle-1]+list[middle])/2;
}

/* v190: текст и даты — статистика «сколько ответили» и последние значения.
   Сырой JSON и полный список ответов по всем дням не выводится. */
function hdPatientQuestionValues(question,kind){
    const history=Array.isArray(question.history)?question.history:[];
    if(!history.length)return '<p class="hd-question-empty">Нет ответов</p>';
    const entries=history.slice(-3).reverse();
    const total=history.length;
    const unique={};
    history.forEach(entry=>{
        const key=String(entry.answer==null?'':entry.answer).trim();
        if(key)unique[key]=true;
    });
    const uniqueCount=Object.keys(unique).length;
    const caption=hdLang()==='en'
        ?'Answered '+total+' '+plural(total,'раз','раза','раз')
            +' · distinct values '+uniqueCount
            +' · showing the latest '+entries.length
        :'Ответили '+total+' '+plural(total,'раз','раза','раз')
            +' · разных значений '+uniqueCount
            +' · показаны последние '+entries.length;
    return '<p class="hd-qfoot">'+escapeHtml(caption)+'</p>'
        +'<ul class="hd-qvalues">'+entries.map(entry=>{
        const date=hdPatientAnswerDate(entry);
        const text=hdPatientAnswerText(kind,entry.answer);
        return '<li><b title="'+escapeHtml(text)+'">'+escapeHtml(text)+'</b>'
            +(date?'<small>'+escapeHtml(date)+'</small>':'')+'</li>';
    }).join('')+'</ul>';
}

/* ── вид «журнал прохождений» ──────────────────────────────────── */

function hdPatientRenderJournal(body){
    const state=__hdPatientState;
    if(!body||!state)return;
    body.innerHTML='';
    const group=hdPatientSurveyGroup();
    if(!group){
        body.appendChild(hdPatientSurveyMissingCard());
        return;
    }
    const items=(group.items||[]).slice().sort((a,b)=>hdPatientSortKey(b)-hdPatientSortKey(a));
    const card=document.createElement('section');
    card.className='hd-patient-card hd-journal';
    card.setAttribute('data-hd-journal','');
    card.innerHTML='<div class="hd-patient-card-head hd-patient-card-head-row"><div><span>ЖУРНАЛ</span><h3>Все прохождения</h3></div>'
        +'<span class="hd-patient-count">'+items.length+'</span></div>'
        +'<p class="hd-patient-hint"><span data-hd-i18n-skip>'+escapeHtml(group.title)+'</span>'
        +(hdLang()==='en'
            ?'. Each passage is a separate row: a click opens that day’s answers.'
            :'. Каждое прохождение — отдельная строка: клик открывает ответы этого дня.')+'</p>'
        +'<div class="hd-journal-list" data-hd-journal-list></div>';
    body.appendChild(card);
    const list=card.querySelector('[data-hd-journal-list]');
    if(!list)return;
    if(!items.length){
        list.innerHTML='<div class="hd-patient-section-empty"><b>Прохождений пока нет</b>'
            +'<small>Когда пациент начнёт заполнять опрос, прохождения появятся здесь.</small></div>';
        return;
    }
    items.forEach(item=>list.appendChild(hdPatientJournalRow(item)));
}

function hdPatientJournalRow(item){
    const answered=Number(item.questionsAnswered)||0;
    /* v294: «Отвечено N из M» убрано и из журнала — строка называет статус,
       дату и число ответов, без отношения к общему числу вопросов. */
    const status=hdClinicianStatusLabel(item.statusCode,item.status);
    const time=hdPatientTimeLabel(item);
    const answersLabel=answered+' '+plural(answered,'ответ','ответа','ответов');
    const row=document.createElement('button');
    row.type='button';
    row.className='hd-journal-row';
    row.setAttribute('data-hd-journal-row',String(item.id||''));
    row.setAttribute('aria-label','Прохождение '+hdClinicianDate(item.date)+', '+status
        +', '+answersLabel+'. Открыть ответы');
    row.innerHTML='<span class="hd-journal-date"><b>'+escapeHtml(hdClinicianDate(item.date))+'</b>'
        +(time?'<small>'+escapeHtml(time)+'</small>':'')+'</span>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(item.statusCode,item.status)+'">'
        +escapeHtml(status)+'</span>'
        +'<span class="hd-patient-survey-fact hd-journal-fact">'+escapeHtml(answersLabel)+'</span>'
        +'<span class="hd-journal-respondent">'+escapeHtml(hdClinicianRespondentLabel(item.respondentCode))+'</span>'
        +'<span class="hd-journal-arrow" aria-hidden="true">→</span>';
    row.addEventListener('click',()=>hdPatientOpenAnswers(item,'journal'));
    return row;
}

function hdPatientSurveySection(title,items,emptyTitle,emptyHint){
    const block=document.createElement('div');
    block.className='hd-patient-section';
    block.innerHTML='<div class="hd-patient-section-head"><h4>'+escapeHtml(title)+'</h4>'
        +'<span>'+items.length+'</span></div>';

    if(!items.length){
        block.insertAdjacentHTML('beforeend',
            '<div class="hd-patient-section-empty"><b>'+escapeHtml(emptyTitle)+'</b>'
            +'<small>'+escapeHtml(emptyHint)+'</small></div>');
        return block;
    }

    const list=document.createElement('div');
    list.className='hd-patient-survey-list';
    items.forEach(item=>list.appendChild(hdPatientSurveyCard(item)));
    block.appendChild(list);
    return block;
}

function hdPatientSurveyCard(item){
    const answered=Number(item.questionsAnswered)||0;
    /* v294: только число ответов — без отношения «N из M». */
    const answersLabel=answered+' '+plural(answered,'ответ','ответа','ответов');

    const card=document.createElement('button');
    card.type='button';
    card.className='hd-patient-survey';
    card.setAttribute('data-hd-survey',String(item.templateId||''));
    card.title='Открыть динамику по опросу: '+(item.title||'опрос');
    card.innerHTML='<span class="hd-patient-survey-main">'
        +'<b>'+escapeHtml(item.title||'Опрос')+'</b>'
        +'<small>'+escapeHtml(hdClinicianMoment(item))+' · '+escapeHtml(hdClinicianRespondentLabel(item.respondentCode))+'</small></span>'
        +'<span class="hd-patient-survey-fact">'+escapeHtml(answersLabel)+'</span>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(item.statusCode,item.status)+'">'
        +escapeHtml(hdClinicianStatusLabel(item.statusCode,item.status))+'</span>'
        +'<span class="hd-patient-arrow" aria-hidden="true">→</span>';
    card.addEventListener('click',()=>hdPatientOpenDashboard(item.templateId,item.title));
    return card;
}

/* ── Вид «дашборд»: динамика по одному опросу ──────────────────── */

function hdPatientOpenDashboard(templateId,title){
    const state=__hdPatientState;
    if(!state)return;
    state.dashboardTemplateId=templateId||null;
    state.dashboardTitle=title||'';
    /* Из экрана опроса «назад» ведёт в опрос, а не в обзор. */
    if(templateId)state.surveyTemplateId=templateId;
    if(title)state.surveyTitle=title;
    hdPatientSetView('dashboard');
}

function hdPatientTemplateSurveys(){
    const state=__hdPatientState;
    if(!state)return [];
    const key=String(state.dashboardTemplateId||'');
    /* v235: прохождения из будущего в динамику и счётчики не попадают. */
    return hdPatientPastPassages(state.surveys)
        .filter(item=>String(item.templateId||'')===key);
}
/* Порядок точек — от старых к новым: startedAt, затем date. */
function hdPatientSortKey(item){
    const raw=String((item&&(item.startedAt||item.date))||'');
    const time=new Date(raw).getTime();
    return isNaN(time)?0:time;
}
function hdPatientAxisLabel(item){
    const match=/^(\d{4})-(\d{2})-(\d{2})$/.exec(String(item&&item.date||''));
    return match?match[3]+'.'+match[2]:hdClinicianDate(item&&item.date);
}
/* Подписи дат — не текстом внутри SVG (там они масштабируются вместе с
 * графиком и на телефоне становятся нечитаемыми), а HTML-слоем поверх:
 * left считается по тем же долям viewBox, что и точки. */
function hdPatientChartAxis(points,pad,width){
    const labels=points.map(hdPatientAxisLabel);
    const step=labels.length>6?Math.ceil(labels.length/6):1;
    const from=pad.left/width*100, split=(width-pad.left-pad.right)/width*100;

    return '<div class="hd-patient-chart-axis">'+labels.map((label,index)=>{
        if(labels.length>6&&index%step!==0&&index!==labels.length-1)return '';
        const left=labels.length>1?from+index*split/(labels.length-1):from+split/2;
        const anchor=index===0?' is-first':(index===labels.length-1?' is-last':'');

        return '<span class="hd-patient-chart-tick'+anchor+'" style="left:'+left.toFixed(2)+'%">'
            +escapeHtml(label)+'</span>';
    }).join('')+'</div>';
}
/* Подписи шкалы слева — числа отвеченных вопросов: top — та же доля высоты
   viewBox. v288: ось больше не в процентах. */
function hdPatientChartScale(pad,height,innerH,max){
    const top=Math.max(1,Number(max)||0);
    return '<div class="hd-patient-chart-scale">'+[1,0.75,0.5,0.25,0].map(share=>{
        const value=Math.round(top*share);
        const topPx=(pad.top+innerH*(1-share))/height*100;
        return '<span class="hd-patient-chart-scale-tick" style="top:'+topPx.toFixed(2)+'%">'+value+'</span>';
    }).join('')+'</div>';
}

/* SVG-график: по X — прохождения, по Y — сколько вопросов отвечено в каждом.
   v288: процент заполненности убран, поэтому шкала — абсолютные числа. */
function hdPatientChart(points){
    if(!points.length)return '<div class="hd-patient-section-empty"><b>Прохождений нет</b>'
        +'<small>Динамику построить не из чего.</small></div>';

    if(points.length===1){
        const only=points[0];
        const answered=Number(only.questionsAnswered)||0;
        const total=Number(only.questionsTotal)||0;
        return '<div class="hd-patient-chart-single"><b>'+answered+' из '+total+'</b>'
            +'<small>Отвечено в единственном прохождении ('+escapeHtml(hdClinicianMoment(only))
            +'). По одной точке динамику не построить — сравнение появится со вторым прохождением.</small></div>';
    }

    const width=640,height=220;
    const pad={top:18,right:18,bottom:14,left:34};
    const innerW=width-pad.left-pad.right;
    const innerH=height-pad.top-pad.bottom;
    const step=innerW/(points.length-1);
    const values=points.map(item=>Math.max(0,Number(item&&item.questionsAnswered)||0));
    const max=Math.max.apply(null,values.concat([1]));

    const coords=points.map((item,index)=>{
        const value=values[index];
        return {
            x:pad.left+step*index,
            y:pad.top+innerH-(innerH*value/max),
            value
        };
    });

    const line=coords.map((point,index)=>(index?'L':'M')+point.x.toFixed(1)+' '+point.y.toFixed(1)).join(' ');
    const baseline=(pad.top+innerH).toFixed(1);
    const area=line+' L'+coords[coords.length-1].x.toFixed(1)+' '+baseline
        +' L'+coords[0].x.toFixed(1)+' '+baseline+' Z';

    const grid=[0,0.25,0.5,0.75,1].map(share=>{
        const y=pad.top+innerH*(1-share);
        return '<line class="hd-patient-chart-grid" x1="'+pad.left+'" y1="'+y.toFixed(1)
            +'" x2="'+(width-pad.right)+'" y2="'+y.toFixed(1)+'"></line>';
    }).join('');

    const dots=coords.map(point=>'<circle class="hd-patient-chart-dot" cx="'+point.x.toFixed(1)
        +'" cy="'+point.y.toFixed(1)+'" r="4"></circle>').join('');

    return '<div class="hd-patient-chart">'
        +'<div class="hd-patient-chart-plot">'
        +hdPatientChartScale(pad,height,innerH,max)
        +'<svg viewBox="0 0 '+width+' '+height+'" role="img" aria-label="Ответы по прохождениям опроса">'
        +grid
        +'<path class="hd-patient-chart-area" d="'+area+'"></path>'
        +'<path class="hd-patient-chart-line" d="'+line+'"></path>'
        +dots
        +'</svg>'
        +'</div>'
        +hdPatientChartAxis(points,pad,width)
        +'</div>';
}

function hdPatientRenderDashboard(body){
    const state=__hdPatientState;
    if(!body||!state)return;

    const items=hdPatientTemplateSurveys().slice().sort((a,b)=>hdPatientSortKey(a)-hdPatientSortKey(b));
    const title=state.dashboardTitle
        ||(items.length&&items[items.length-1].title)
        ||'Опрос';
    const completed=items.filter(item=>String(item.statusCode||item.status||'').toLowerCase()==='completed').length;
    const partial=items.length-completed;
    /* v288: вместо среднего заполнения — суммарный факт ответов. */
    const answered=items.reduce((sum,item)=>sum+(Number(item.questionsAnswered)||0),0);
    const questions=items.reduce((sum,item)=>sum+(Number(item.questionsTotal)||0),0);

    body.innerHTML='';
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-dashboard';
    card.setAttribute('data-hd-patient-dashboard','');
    card.innerHTML='<div class="hd-patient-card-head">'
        +'<div><span>ДИНАМИКА</span><h3>'+escapeHtml(title)+'</h3></div></div>'
        +'<p class="hd-patient-hint">Ответы по прохождениям этого пациента. '
        +'Прохождений: '+items.length+'.</p>'
        +'<div class="hd-patient-stats">'
        +'<div class="hd-patient-stat"><small>Прохождений</small><b>'+items.length+'</b></div>'
        +'<div class="hd-patient-stat"><small>Завершено</small><b>'+completed+'</b></div>'
        +'<div class="hd-patient-stat"><small>Не завершено</small><b>'+partial+'</b></div>'
        +'<div class="hd-patient-stat"><small>Ответов</small><b>'+answered+'</b></div>'
        +'</div>'
        +hdPatientChart(items)
        +'<div class="hd-patient-section"><div class="hd-patient-section-head"><h4>Прохождения</h4>'
        +'<span>'+items.length+'</span></div><div class="hd-patient-survey-list" data-hd-dashboard-list></div></div>';

    const list=card.querySelector('[data-hd-dashboard-list]');
    const reversed=items.slice().reverse();
    if(list){
        reversed.forEach(item=>{
            const row=hdPatientSurveyCard(item);
            row.title='Открыть ответы: '+(item.title||'опрос');
            row.removeAttribute('data-hd-survey');
            row.addEventListener('click',()=>hdPatientOpenAnswers(item,'dashboard'));
            list.appendChild(row);
        });
    }

    body.appendChild(card);
}

/* ── Вид «ответы»: ответы конкретного прохождения ──────────────── */

function hdPatientOpenAnswers(item,from){
    const state=__hdPatientState;
    if(!state||!item)return;
    state.answersItem=item;
    /* v188: возврат зависит от того, откуда открыли ответы. */
    state.answersFrom=from||'survey';
    if(item.templateId)state.dashboardTemplateId=item.templateId;
    hdPatientSetView('answers');
}

async function hdPatientRenderAnswers(body){
    const state=__hdPatientState;
    if(!body||!state)return;
    const item=state.answersItem||{};

    body.innerHTML='';
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-answers';
    card.setAttribute('data-hd-patient-answers','');
    card.innerHTML='<div class="hd-patient-card-head"><div><span>ОТВЕТЫ</span>'
        +'<h3>'+escapeHtml(item.title||'Опрос')+'</h3></div>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(item.statusCode,item.status)+'">'
        +escapeHtml(hdClinicianStatusLabel(item.statusCode,item.status))+'</span></div>'
        +'<p class="hd-patient-hint">'+escapeHtml(hdClinicianMoment(item))
        +' · '+escapeHtml(hdClinicianRespondentLabel(item.respondentCode))+'</p>'
        +'<div class="hd-patient-answer-list" data-hd-answers><p class="hd-patient-loading">Загружаем ответы…</p></div>';
    body.appendChild(card);

    const box=card.querySelector('[data-hd-answers]');
    /* Уже загруженное прохождение берём из кэша экрана опроса:
       переход «журнал → ответы → назад» не делает запрос заново. */
    let payload=hdPatientCachedInstance(item);
    if(!payload){
        const result=await hdApiRequest('GET','/api/clinician/instances/'+encodeURIComponent(item.id));
        if(!box||!box.isConnected)return;
        if(result.status===401)return;
        if(!result.ok){
            box.innerHTML='<div class="hd-survey-error"><p class="hd-patient-error">'
                +escapeHtml(hdClinicianErrorText(result))+'</p>'
                +'<button class="hd-patient-secondary hd-survey-retry" data-hd-answers-retry type="button">Повторить</button></div>';
            const retry=box.querySelector('[data-hd-answers-retry]');
            if(retry)retry.addEventListener('click',()=>hdPatientRenderAnswers(box.closest('[data-hd-patient-body]')));
            return;
        }
        payload=result.payload||{};
        hdPatientRememberInstance(item,payload);
    }

    const questions=Array.isArray(payload.questions)?payload.questions:[];
    const answered=questions.filter(question=>question.answer!=null&&String(question.answer).trim()!=='').length;

    box.innerHTML='<div class="hd-patient-section-head"><h4>Ответы '+answered+' из '+questions.length+'</h4></div>';

    if(!questions.length){
        box.insertAdjacentHTML('beforeend','<p class="hd-patient-hint">'+escapeHtml(HD_CABINET_EMPTY_ANSWERS)+'.</p>');
        return;
    }
    if(!answered){
        box.insertAdjacentHTML('beforeend','<p class="hd-patient-hint">'+escapeHtml(HD_CABINET_EMPTY_ANSWERS)+'. Пациент ещё не отвечал.</p>');
    }
    questions.forEach(question=>box.appendChild(hdClinicianAnswerRow(question)));
}

function hdClinicianAnswerRow(question){
    const answer=question.answer==null?'':String(question.answer);
    const wrapper=document.createElement('div');
    wrapper.className='preview-question';
    wrapper.innerHTML='<h4>'+escapeHtml(question.text||'Вопрос')+'</h4>'
        +'<div class="preview-option" style="'+(answer?'':'color:#9a948c;')+'">'
        +(answer?escapeHtml(answer):'Ответа нет')+'</div>'
        +(question.answeredAt?'<div style="font-size:10px;color:#99928a;margin-top:5px;">'
            +escapeHtml(hdSurveyDateLabel(question.answeredAt))+'</div>':'');
    return wrapper;
}

/* ── Опубликованные опросы врача (общие для назначения и заполнения) ── */

async function hdClinicianLoadSurveys(){
    if(Array.isArray(__hdCabinetSurveys))return {ok:true,items:__hdCabinetSurveys};
    const result=await hdApiRequest('GET','/api/clinician/surveys');
    if(result.status===401)return {ok:false,message:'Сессия истекла'};
    if(!result.ok)return {ok:false,message:hdClinicianErrorText(result)};
    __hdCabinetSurveys=Array.isArray(result.payload)?result.payload:[];
    return {ok:true,items:__hdCabinetSurveys};
}

/* ── v177: библиотека врача — избранное, поиск и ввод кода ─────── */
/*
 * GET /api/clinician/favorites и /api/clinician/surveys/search отдают
 * ClinicianLibrarySurveyDto: publicId, authorName, accessLevel, codeRequired,
 * favorite, questions. Избранное — подмножество доступного (публичные + свои +
 * закрытые с grant), поэтому UI его повторно не фильтрует.
 * POST /api/clinician/surveys/redeem-code даёт постоянный доступ по коду
 * закрытого опроса; код не расходуется, повторный ввод идемпотентен.
 */
let __hdCabinetFavorites=null;
let __hdCabinetFavoritesError='';
let __hdCabinetFavoritesLoading=false;
let __hdCabinetLibraryMode='favorites';
let __hdCabinetSearchItems=null;
let __hdCabinetSearchError='';
let __hdCabinetSearchLoading=false;
let __hdCabinetSearchTimer=null;

function hdCabinetLibraryRoot(){return document.getElementById('hdCabinetLibrary')}
function hdCabinetLibraryReady(){
    return typeof hdServerSession==='function'&&!!hdServerSession()&&!!hdCabinetLibraryRoot();
}
/* Подпись карточки библиотеки: ID, автор, уровень, число вопросов, код. */
function hdCabinetLibraryMeta(item){
    const publicId=hdPublicIdText(item&&item.publicId);
    const author=String(item&&item.authorName||'').trim();
    const level=item&&item.accessLevel?hdT(hdAccessLevelLabel(item.accessLevel)):'';
    const questions=Number(item&&item.questions)||0;
    const published=Number(item&&item.publishedVersionNumber)>0?hdT('Опубликован'):'';
    const parts=[];
    if(publicId)parts.push(publicId);
    if(author)parts.push(author);
    if(level)parts.push(level);
    parts.push(questions+' '+plural(questions,'вопрос','вопроса','вопросов'));
    if(published)parts.push(published);
    if(item&&item.codeRequired)parts.push(hdT('нужен код доступа'));
    return parts.join(' · ');
}
function hdCabinetLibraryHint(mode){
    /* v196: «Ввести код» — не отдельная вкладка, а шаг при добавлении
       закрытого опроса себе. Поэтому подсказка говорит о нём именно так.
       v225: раздел называется «Мои опросы» — избранного в интерфейсе больше нет. */
    if(mode==='search')return 'Публичные опросы видны всем врачам. Закрытый чужой опрос открывается кодом доступа — код спросим, когда вы добавите опрос в «Мои опросы». Поиск по названию, автору или точному ID.';
    return 'Опросы, которые вы добавили в «Мои опросы». Они показываются первыми при назначении пациенту.';
}
function hdCabinetRenderLibrary(){
    if(!hdCabinetLibraryReady())return;
    const list=document.getElementById('hdCabinetLibraryList');
    const hint=document.getElementById('hdCabinetLibraryHint');
    const search=document.getElementById('hdCabinetLibrarySearch');
    document.querySelectorAll('[data-hd-library-tab]').forEach(btn=>{
        btn.classList.toggle('active',btn.dataset.hdLibraryTab===__hdCabinetLibraryMode);
    });
    if(hint)hint.textContent=hdCabinetLibraryHint(__hdCabinetLibraryMode);
    if(search){
        if(__hdCabinetLibraryMode==='search')search.removeAttribute('hidden');
        else search.setAttribute('hidden','');
    }
    if(!list)return;
    const empty=text=>{list.innerHTML='<p class="analytics-v24-library-empty">'+escapeHtml(text)+'</p>'};
    if(__hdCabinetLibraryMode==='favorites'){
        if(__hdCabinetFavoritesLoading||__hdCabinetFavorites===null){empty(__hdCabinetFavoritesError||'Загружаем опросы…');return}
        if(__hdCabinetFavoritesError){empty(__hdCabinetFavoritesError);return}
        if(!__hdCabinetFavorites.length){
            empty('В «Моих опросах» пока пусто. Нажмите «+ В мои опросы» у опроса в «Найти опрос» — он появится здесь и будет первым при назначении пациенту.');
            return;
        }
        list.innerHTML='';
        __hdCabinetFavorites.forEach(item=>list.appendChild(hdCabinetLibraryRow(item)));
        return;
    }
    if(__hdCabinetSearchLoading){empty('Ищем опросы…');return}
    if(__hdCabinetSearchError){empty(__hdCabinetSearchError);return}
    if(__hdCabinetSearchItems===null){empty('Введите название, автора или точный ID и нажмите «Найти».');return}
    if(!__hdCabinetSearchItems.length){
        empty('Ничего не найдено. Публичные опросы ищутся по названию и автору; закрытый чужой опрос открывается кодом доступа.');
        return;
    }
    list.innerHTML='';
    __hdCabinetSearchItems.forEach(item=>list.appendChild(hdCabinetLibraryRow(item)));
}
function hdCabinetLibraryRow(item){
    const row=document.createElement('div');
    row.className='analytics-v24-library-row hd-lib-row-open';
    /* v245: карточка опроса открывает «Описание опроса» — мышью по любой
       свободной части строки и с клавиатуры (Enter/Space), поэтому строка
       получает tabindex и роль кнопки. Клик по внутренним кнопкам
       («В мои опросы») описание не открывает: см. обработчик ниже. */
    row.tabIndex=0;
    row.setAttribute('role','button');
    row.title=hdT('Открыть описание опроса');
    const rowTitle=String(item&&item.title||'').trim();
    row.setAttribute('aria-label',hdT('Открыть описание опроса')
        +(rowTitle?' «'+rowTitle+'»':''));
    row.addEventListener('click',event=>{
        if(event.target&&event.target.closest
            &&event.target.closest('button,a,input,select,textarea'))return;
        hdCabinetOpenSurveyDescription(item);
    });
    row.addEventListener('keydown',event=>{
        if(event.target!==row)return;
        if(event.key==='Enter'||event.key===' '||event.key==='Spacebar'){
            event.preventDefault();
            hdCabinetOpenSurveyDescription(item);
        }
    });
    const info=document.createElement('span');
    info.innerHTML='<b>'+escapeHtml(item&&item.title||'Опрос')+'</b><small data-hd-server-data>'
        +escapeHtml(hdCabinetLibraryMeta(item))+'</small>';
    const actions=document.createElement('span');
    actions.style.cssText='display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end;';
    const favorite=document.createElement('button');
    favorite.type='button';
    /* v225: состояние читается сразу — «в моих» это залитая акцентная кнопка,
       «добавить» — контурная. До этого обе рисовались одинаково. */
    favorite.className=item&&item.favorite?'hd-lib-fav is-added':'hd-lib-fav is-add';
    favorite.textContent=item&&item.favorite?hdT('✓ В моих опросах'):hdT('+ В мои опросы');
    favorite.title=item&&item.favorite
        ?hdT('Убрать из «Моих опросов»')
        :hdT('Добавить в «Мои опросы» — опрос будет первым при назначении');
    favorite.setAttribute('aria-pressed',item&&item.favorite?'true':'false');
    favorite.addEventListener('click',()=>hdCabinetToggleFavorite(item,favorite));
    actions.appendChild(favorite);
    row.appendChild(info);
    row.appendChild(actions);
    return row;
}
async function hdCabinetToggleFavorite(item,button){
    if(!item||!item.id)return;
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    const target=item.favorite!==true;
    /* v196: закрытый чужой опрос нельзя добавить в избранное без доступа.
       Вместо ошибки открываем диалог кода — и после ввода сразу добавляем
       опрос в избранное: отдельной кнопки «Ввести код» больше нет. */
    if(target&&hdSurveyNeedsCode(item)){
        hdCabinetRequestSurveyCode({item,reason:'favorite'});
        return;
    }
    if(button)button.disabled=true;
    const result=target
        ?await hdApiRequest('POST','/api/clinician/favorites',{templateId:item.id})
        :await hdApiRequest('DELETE','/api/clinician/favorites/'+encodeURIComponent(item.id));
    if(button)button.disabled=false;
    if(result.status===401)return;
    if(!result.ok){
        /* 403/404 на закрытом опросе — тот же случай: нужен код доступа. */
        if(target&&(result.status===403||result.status===404)){
            hdCabinetRequestSurveyCode({item,reason:'favorite',notice:hdClinicianErrorText(result)});
            return;
        }
        hdToast(hdClinicianErrorText(result));
        return;
    }
    item.favorite=target;
    if(target&&result.payload&&result.payload.id===item.id)Object.assign(item,result.payload);
    if(Array.isArray(__hdCabinetFavorites)){
        const idx=__hdCabinetFavorites.findIndex(entry=>String(entry&&entry.id)===String(item.id));
        if(target&&idx<0)__hdCabinetFavorites.unshift(item);
        if(!target&&idx>=0)__hdCabinetFavorites.splice(idx,1);
    }
    if(Array.isArray(__hdCabinetSearchItems)){
        __hdCabinetSearchItems.forEach(entry=>{
            if(String(entry&&entry.id)===String(item.id))entry.favorite=target;
        });
    }
    hdToast(target?'Опрос добавлен в «Мои опросы»':'Опрос убран из «Моих опросов»');
    hdCabinetRenderLibrary();
}
async function hdCabinetLoadFavorites(){
    if(!hdCabinetLibraryReady())return false;
    __hdCabinetFavoritesLoading=true;
    hdCabinetRenderLibrary();
    const result=await hdApiRequest('GET','/api/clinician/favorites');
    __hdCabinetFavoritesLoading=false;
    if(result.status===401)return false;
    if(!result.ok){
        __hdCabinetFavoritesError=hdClinicianErrorText(result);
        __hdCabinetFavorites=null;
    }else{
        __hdCabinetFavoritesError='';
        __hdCabinetFavorites=Array.isArray(result.payload)?result.payload:[];
    }
    hdCabinetRenderLibrary();
    return result.ok;
}
function hdCabinetShowFavorites(){
    if(!hdCabinetLibraryReady())return;
    __hdCabinetLibraryMode='favorites';
    hdCabinetRenderLibrary();
    if(__hdCabinetFavorites===null&&!__hdCabinetFavoritesLoading)hdCabinetLoadFavorites();
}
function hdCabinetShowSearch(){
    if(!hdCabinetLibraryReady())return;
    __hdCabinetLibraryMode='search';
    hdCabinetRenderLibrary();
    const input=document.getElementById('hdCabinetLibraryQuery');
    if(input&&!input.value&&__hdCabinetSearchItems===null&&!__hdCabinetSearchLoading)hdCabinetSearchNow();
    if(input)input.focus();
}
function hdCabinetSearchChanged(){
    if(__hdCabinetSearchTimer)clearTimeout(__hdCabinetSearchTimer);
    __hdCabinetSearchTimer=setTimeout(()=>{__hdCabinetSearchTimer=null;hdCabinetSearchNow()},350);
}
async function hdCabinetSearchNow(){
    if(!hdCabinetLibraryReady())return false;
    const input=document.getElementById('hdCabinetLibraryQuery');
    const query=(input&&input.value||'').trim();
    __hdCabinetLibraryMode='search';
    __hdCabinetSearchLoading=true;
    __hdCabinetSearchError='';
    hdCabinetRenderLibrary();
    /* Сервер уже отдаёт закрытые опросы, к которым выдан доступ по коду,
       отдельного флага «показывать закрытые» у /surveys/search нет. */
    const result=await hdApiRequest('GET','/api/clinician/surveys/search?q='+encodeURIComponent(query));
    __hdCabinetSearchLoading=false;
    if(result.status===401)return false;
    if(!result.ok){
        __hdCabinetSearchError=hdClinicianErrorText(result);
        __hdCabinetSearchItems=null;
    }else{
        __hdCabinetSearchError='';
        __hdCabinetSearchItems=Array.isArray(result.payload)?result.payload:[];
    }
    hdCabinetRenderLibrary();
    return result.ok;
}
function hdCabinetLibraryInit(){
    const library=hdCabinetLibraryRoot();
    if(!hdCabinetLibraryReady()||!library)return;
    library.removeAttribute('hidden');
    __hdCabinetLibraryMode='favorites';
    hdCabinetRenderLibrary();
    hdCabinetLoadFavorites();
}

/* ── v245: «Описание опроса» — клик по карточке библиотеки ────────────
 * Данные карточки уже содержат всё, что нужно для первого экрана:
 * ClinicianLibrarySurveyDto — title, description, category, authorName,
 * accessLevel, respondentCode, questions, publishedVersionNumber, publicId
 * (GET /api/clinician/favorites, GET /api/clinician/surveys/search).
 * Список вопросов, разделы и дату обновления библиотека не отдаёт, поэтому
 * их догружает существующий GET /api/constructor/surveys/{id} —
 * он доступен только автору опроса. Для чужого опроса это честный 403:
 * модалка показывает описание из карточки и сообщение, что вопросы видит
 * автор, а кнопка «Открыть в конструкторе» не появляется.
 * Открытое окно живёт на компонентах кабинета: .modal-backdrop
 * [data-hd-cabinet-dialog] + .preview-modal (фокус-ловушка, Esc, клик по
 * фону и возврат фокуса — в hdClinicianOpenDialog). */
const HD_SURVEY_DESC_TYPES={
    single:'Выбор варианта',multiple:'Несколько вариантов',yesno:'Да / Нет',
    scale:'Шкала',number:'Число',likert:'Лайкерт',date:'Дата',text:'Текст'
};
function hdSurveyDescTypeLabel(type){
    const label=HD_SURVEY_DESC_TYPES[String(type||'').toLowerCase()];
    /* Незнакомый тип — данные сервера: показываем как есть, без перевода. */
    return label?hdT(label):String(type||'').trim();
}
function hdSurveyDescTitleKey(text){
    return String(text||'').trim().toLowerCase();
}
/* Уже загруженные карточки: избранное и текущий список поиска. */
function hdSurveyDescFindLoaded(title){
    const key=hdSurveyDescTitleKey(title);
    if(!key)return null;
    const seen={};
    const pools=[__hdCabinetSearchItems,__hdCabinetFavorites];
    for(let p=0;p<pools.length;p+=1){
        const pool=Array.isArray(pools[p])?pools[p]:[];
        for(let i=0;i<pool.length;i+=1){
            const item=pool[i];
            if(!item||!item.id)continue;
            if(seen[item.id])continue;
            seen[item.id]=true;
            if(hdSurveyDescTitleKey(item.title)===key)return item;
        }
    }
    return null;
}
function hdSurveyDescTagsHtml(item){
    const tags=[];
    const publicId=hdPublicIdText(item&&item.publicId);
    if(publicId)tags.push(publicId);
    if(item&&item.accessLevel)tags.push(hdT(hdAccessLevelLabel(item.accessLevel)));
    if(Number(item&&item.publishedVersionNumber)>0)tags.push(hdT('Опубликован'));
    tags.push(hdT(hdClinicianRespondentLabel(item&&item.respondentCode)));
    return '<div class="hd-sd-tags">'
        +tags.map(tag=>'<span class="hd-sd-tag">'+escapeHtml(tag)+'</span>').join('')
        +'</div>';
}
/* Факты карточки; после загрузки определения сюда добавляются разделы,
   дата обновления и открытый черновик. */
function hdSurveyDescFactsHtml(item,meta){
    const facts=[];
    const author=String(item&&item.authorName||'').trim();
    if(author)facts.push({label:'Автор',value:author,server:true});
    const category=String(item&&item.category||'').trim();
    if(category)facts.push({label:'Категория',value:category,server:true});
    const version=Number(item&&item.publishedVersionNumber)||0;
    facts.push({label:'Версия',value:version>0?'v'+version:'—'});
    const questions=Number(item&&item.questions)||0;
    facts.push({label:'Вопросов',value:meta?String(meta.questions):String(questions)});
    if(meta){
        facts.push({label:'Разделов',value:String(meta.sections)});
        if(meta.draft)facts.push({label:'Черновик',value:'v'+meta.draft});
        if(meta.updatedAt)facts.push({label:'Обновлён',value:hdSurveyDateLabel(meta.updatedAt)});
    }
    return facts.map(fact=>'<div class="hd-sd-fact"><dt>'+escapeHtml(hdT(fact.label))+'</dt>'
        +'<dd'+(fact.server?' data-hd-server-data':'')+'>'+escapeHtml(fact.value)+'</dd></div>').join('');
}
/* Один вопрос: порядковый номер, тип, текст и варианты из определения.
   Текст и варианты — данные сервера, поэтому data-hd-server-data. */
function hdSurveyDescQuestionRow(question,index){
    const row=document.createElement('div');
    row.className='hd-sd-q';
    const kind=hdSurveyDescTypeLabel(question&&question.type);
    const text=String(question&&question.text||'').trim();
    row.innerHTML='<div class="hd-sd-q-head"><span class="hd-sd-q-index">'+(index+1)+'</span>'
        +(kind?'<span class="hd-sd-q-type">'+escapeHtml(kind)+'</span>':'')+'</div>'
        +'<p class="hd-sd-q-text"'+(text?' data-hd-server-data':'')+'>'
        +escapeHtml(text||hdT('Вопрос без текста'))+'</p>';
    const options=(Array.isArray(question&&question.options)?question.options:[])
        .map(option=>String(option==null?'':option).trim())
        .filter(Boolean);
    if(options.length&&(question.type==='single'||question.type==='multiple')){
        const list=document.createElement('ul');
        list.className='hd-sd-q-options';
        list.setAttribute('data-hd-server-data','');
        options.forEach(option=>{
            const entry=document.createElement('li');
            entry.textContent=option;
            list.appendChild(entry);
        });
        row.appendChild(list);
    }else if(question&&(question.type==='scale'||question.type==='likert')){
        const min=Number(question.type==='scale'?question.scaleMin:question.likertMin);
        const max=Number(question.type==='scale'?question.scaleMax:question.likertMax);
        if(isFinite(min)||isFinite(max)){
            const range=document.createElement('p');
            range.className='hd-sd-q-range';
            range.textContent='Шкала '+(isFinite(min)?min:1)+'–'+(isFinite(max)?max:10);
            row.appendChild(range);
        }
    }
    return row;
}
/* Список вопросов по разделам: раздел — подпись, внутри вопросы по порядку. */
function hdSurveyDescFillQuestions(box,definition){
    const questions=Array.isArray(definition&&definition.questions)?definition.questions:[];
    box.innerHTML='';
    if(!questions.length){
        box.innerHTML='<p class="preview-description">'
            +escapeHtml(hdT('В этом опросе нет вопросов.'))+'</p>';
        return;
    }
    const sections=Array.isArray(definition.sections)?definition.sections:[];
    const used={};
    let index=0;
    const appendQuestion=question=>{
        used[String(question&&question.id)]=true;
        box.appendChild(hdSurveyDescQuestionRow(question,index));
        index+=1;
    };
    sections.forEach(section=>{
        const own=questions.filter(question=>String(question&&question.sectionId)===String(section&&section.id));
        if(!own.length)return;
        const head=document.createElement('div');
        head.className='hd-sd-q-section';
        const title=String(section&&section.title||'').trim();
        head.textContent=title||hdT('Без раздела');
        if(title)head.setAttribute('data-hd-server-data','');
        box.appendChild(head);
        own.forEach(appendQuestion);
    });
    const rest=questions.filter(question=>!used[String(question&&question.id)]);
    if(rest.length){
        const head=document.createElement('div');
        head.className='hd-sd-q-section';
        head.textContent=hdT('Без раздела');
        box.appendChild(head);
        rest.forEach(appendQuestion);
    }
}
/* Догрузка определения опроса: вопросы, разделы, дата обновления и кнопка
   «Открыть в конструкторе» — только если сервер подтвердил владение. */
async function hdSurveyDescLoadDefinition(panel,item){
    const box=panel.querySelector('[data-hd-sd-questions]');
    const count=panel.querySelector('[data-hd-sd-count]');
    const facts=panel.querySelector('[data-hd-sd-facts]');
    if(!box)return;
    const result=await hdApiRequest('GET','/api/constructor/surveys/'+encodeURIComponent(item.id));
    if(!document.contains(panel)||!box.isConnected)return;
    if(result.status===401){
        /* v247: 401 больше не оставлял в блоке вопросов вечный «Загружаем
           вопросы…». Показываем то же состояние, что и остальной кабинет
           (hdCabinetLoginGate): сообщение об истёкшей сессии и ссылку на вход. */
        box.innerHTML=hdCabinetLoginGate(
            'Сессия истекла — войдите заново',
            'Вопросы загружаются только при активной серверной сессии.');
        return;
    }
    if(!result.ok){
        /* 403 — чужой опрос, 404 — шаблон удалён; это разные причины. */
        const text=result.status===403
            ?'Полный список вопросов доступен автору опроса. Описание, категория, автор и число вопросов видны всем, кому доступен опрос.'
            :(result.status===404
                ?'Опрос больше не найден: возможно, его удалили или перенесли в архив. Описание в карточке могло устареть.'
                :'Не удалось загрузить вопросы. Проверьте соединение и попробуйте ещё раз.');
        box.innerHTML='<p class="preview-description">'+escapeHtml(hdT(text))+'</p>';
        return;
    }
    const payload=result.payload||{};
    const definition=payload.definition||{};
    hdSurveyDescFillQuestions(box,definition);
    const questions=Array.isArray(definition.questions)?definition.questions:[];
    if(count)count.textContent=String(questions.length);
    if(facts){
        facts.innerHTML=hdSurveyDescFactsHtml(item,{
            questions:questions.length,
            sections:Array.isArray(definition.sections)?definition.sections.length:0,
            updatedAt:payload.updatedAt,
            draft:payload.status==='draft'?(Number(payload.versionNumber)||0):0
        });
    }
    const builder=panel.querySelector('[data-hd-sd-builder]');
    if(builder){
        builder.hidden=false;
        builder.addEventListener('click',()=>{
            if(typeof hdOpenServerSurvey==='function')hdOpenServerSurvey(item.id);
            else window.location.href='builder.html';
        });
    }
}
/* Диалог «Описание опроса» из карточки библиотеки или фильтра пациентов. */
function hdCabinetOpenSurveyDescription(item){
    if(!item||!item.id)return;
    hdClinicianCloseDialogs();
    const dialog=hdClinicianOpenDialog();
    const panel=dialog.panel;
    dialog.overlay.setAttribute('data-hd-survey-desc','');
    /* Узкая колонка читается лучше: описание и вопросы — текст, а не таблица. */
    panel.style.width='min(660px,calc(100% - 24px))';
    const title=String(item.title||'').trim()||'Опрос';
    const description=String(item.description||'').trim();
    const questions=Number(item.questions)||0;
    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">'+escapeHtml(hdT('Описание опроса'))+'</div>'
        +'<div class="preview-title hd-sd-title" data-hd-server-data>'+escapeHtml(title)+'</div>'
        +hdSurveyDescTagsHtml(item)
        +'<dl class="hd-sd-facts" data-hd-sd-facts>'+hdSurveyDescFactsHtml(item,null)+'</dl>'
        +'<div class="preview-section"><div class="preview-section-title">'
        +escapeHtml(hdT('Полное описание'))+'</div>'
        +(description
            ?'<p class="preview-description hd-sd-text" data-hd-server-data>'+escapeHtml(description)+'</p>'
            :'<p class="preview-description hd-sd-text">'+escapeHtml(hdT('Автор не добавил описание.'))+'</p>')
        +'</div>'
        +'<div class="preview-section"><div class="preview-section-title">'
        +escapeHtml(hdT('Вопросы'))+' <small data-hd-sd-count>'+questions+'</small></div>'
        +'<div class="hd-sd-questions" data-hd-sd-questions>'
        +'<p class="preview-description">'+escapeHtml(hdT('Загружаем вопросы…'))+'</p></div></div>'
        +'<div class="hd-sd-foot">'
        +'<button class="access-publish hd-sd-builder" data-hd-sd-builder type="button" hidden>'
        +escapeHtml(hdT('Открыть в конструкторе'))+'</button>'
        +'<button class="hd-sd-close" data-hd-sd-close type="button">'
        +escapeHtml(hdT('Закрыть'))+'</button></div>');
    const close=panel.querySelector('[data-hd-sd-close]');
    if(close)close.addEventListener('click',dialog.close);
    hdSurveyDescLoadDefinition(panel,item);
}
/* Фильтр «Опрос» в «Моих пациентах» хранит только название последнего
   прохождения, поэтому карточку ищем по точному названию среди уже
   загруженных опросов, а если её там нет — в том же поиске библиотеки. */
async function hdCabinetOpenFilterSurveyDescription(){
    const select=document.getElementById('hdFilterSurvey');
    const title=String(select&&select.value||'').trim();
    if(!title||title==='all')return;
    const loaded=hdSurveyDescFindLoaded(title);
    if(loaded){hdCabinetOpenSurveyDescription(loaded);return}
    const button=document.querySelector('[data-hd-filter-survey-info]');
    if(button&&button.disabled)return;
    if(button)button.disabled=true;
    const result=await hdApiRequest('GET','/api/clinician/surveys/search?q='+encodeURIComponent(title));
    if(button)button.disabled=false;
    if(result.status===401)return;
    /* Пока шёл запрос, фильтр могли сменить — старое описание не открываем. */
    const current=document.getElementById('hdFilterSurvey');
    if(!current||String(current.value||'').trim()!==title)return;
    const key=hdSurveyDescTitleKey(title);
    const items=result.ok&&Array.isArray(result.payload)
        ?result.payload.filter(item=>item&&item.id&&hdSurveyDescTitleKey(item.title)===key)
        :[];
    if(items.length===1){hdCabinetOpenSurveyDescription(items[0]);return}
    if(items.length>1){hdCabinetOpenSurveyChooser(items);return}
    hdCabinetOpenSurveyUnavailable(title);
}
/* Одно название — несколько доступных опросов: выбираем, какой открыть. */
function hdCabinetOpenSurveyChooser(items){
    hdClinicianCloseDialogs();
    const dialog=hdClinicianOpenDialog();
    const panel=dialog.panel;
    dialog.overlay.setAttribute('data-hd-survey-pick','');
    panel.style.width='min(560px,calc(100% - 24px))';
    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">'+escapeHtml(hdT('Описание опроса'))+'</div>'
        +'<div class="preview-title">'+escapeHtml(hdT('Выберите опрос'))+'</div>'
        +'<p class="preview-description">'
        +escapeHtml(hdT('Найдено несколько опросов с таким названием. Выберите нужный — откроется его описание.'))
        +'</p><div class="hd-sd-choices" data-hd-sd-choices></div>'
        +'<div class="hd-sd-foot"><button class="hd-sd-close" data-hd-sd-close type="button">'
        +escapeHtml(hdT('Закрыть'))+'</button></div>');
    const box=panel.querySelector('[data-hd-sd-choices]');
    if(box){
        items.forEach(item=>{
            const row=document.createElement('button');
            row.type='button';
            row.className='hd-sd-choice';
            row.innerHTML='<b data-hd-server-data>'+escapeHtml(item.title||'Опрос')+'</b>'
                +'<small data-hd-server-data>'+escapeHtml(hdCabinetLibraryMeta(item))+'</small>';
            row.addEventListener('click',()=>hdCabinetOpenSurveyDescription(item));
            box.appendChild(row);
        });
    }
    const close=panel.querySelector('[data-hd-sd-close]');
    if(close)close.addEventListener('click',dialog.close);
}
/* Описания нет в доступе: объясняем, почему, и предлагаем поиск. */
function hdCabinetOpenSurveyUnavailable(title){
    hdClinicianCloseDialogs();
    const dialog=hdClinicianOpenDialog();
    const panel=dialog.panel;
    dialog.overlay.setAttribute('data-hd-survey-missing','');
    panel.style.width='min(560px,calc(100% - 24px))';
    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">'+escapeHtml(hdT('Описание опроса'))+'</div>'
        +'<div class="preview-title" data-hd-server-data>'+escapeHtml(String(title||'').trim()||'Опрос')+'</div>'
        +'<p class="preview-description">'
        +escapeHtml(hdT('Этого опроса нет в вашей библиотеке: поиск не видит его. Откройте «Найти опрос» — возможно, он найдётся по автору или ID.'))
        +'</p><div class="hd-sd-foot">'
        +'<button class="access-publish" data-hd-sd-search type="button">'
        +escapeHtml(hdT('Открыть поиск опросов'))+'</button>'
        +'<button class="hd-sd-close" data-hd-sd-close type="button">'
        +escapeHtml(hdT('Закрыть'))+'</button></div>');
    const close=panel.querySelector('[data-hd-sd-close]');
    if(close)close.addEventListener('click',dialog.close);
    const search=panel.querySelector('[data-hd-sd-search]');
    if(search)search.addEventListener('click',()=>{
        dialog.close();
        /* Значение до открытия вкладки: hdCabinetShowSearch на пустом запросе
           сам запускает поиск, и два параллельных ответа могли бы перетереть
           друг друга. */
        const input=document.getElementById('hdCabinetLibraryQuery');
        if(input)input.value=String(title||'').trim();
        hdCabinetGo('library');
        hdCabinetShowSearch();
        hdCabinetSearchNow();
    });
}
/* Кнопка «Описание опроса» рядом с фильтром: видна, когда выбран конкретный
   опрос. Название опроса — данные сервера и живёт в скрытой подписи внутри
   кнопки: aria-label здесь не задаём, иначе наблюдатель перевода заменил бы
   его словарной строкой без названия при смене языка. */
function hdCabinetSyncSurveyFilterInfo(){
    const select=document.getElementById('hdFilterSurvey');
    const button=document.querySelector('[data-hd-filter-survey-info]');
    if(!select||!button)return;
    const name=button.querySelector('[data-hd-filter-survey-name]');
    const title=String(select.value||'').trim();
    if(!title||title==='all'){
        button.setAttribute('hidden','');
        if(name)name.textContent='';
        return;
    }
    button.removeAttribute('hidden');
    if(name)name.textContent=' '+title;
}
/* ── v196: код доступа — шаг при добавлении закрытого опроса себе ─────
 * Отдельной вкладки «Ввести код» больше нет. Диалог открывается только в
 * момент попытки добавить закрытый опрос себе: из «☆ В избранное» в
 * библиотеке, когда сервер говорит, что нужен код, или из «Назначить» в
 * карточке пациента. После успешного ввода врач получает постоянный
 * доступ, опрос сразу попадает в избранное, и его можно назначать
 * пациентам. Код не расходуется: POST /api/clinician/surveys/redeem-code
 * выдаёт grant, повторный ввод идемпотентен. */
function hdSurveyNeedsCode(item){
    return !!(item&&item.codeRequired);
}
/* Понятные тексты ошибок: 404 — кода нет, 409 — срок истёк или опрос уже
   не закрытый, 400 — пустой код, офлайн — сервер недоступен. */
function hdCabinetCodeErrorText(result){
    const status=Number(result&&result.status)||0;
    const server=String(result&&result.message||'').trim();
    const english=hdLang()==='en';
    if(result&&result.offline)return english
        ?'The server is unavailable — try the code later'
        :'Сервер недоступен — введите код позже';
    if(status===404)return server||(english
        ?'Code not found — check the characters and try again'
        :'Код не найден — проверьте символы и попробуйте снова');
    if(status===409)return server||(english
        ?'The code is no longer valid — ask the author for a new one'
        :'Код больше не действует — попросите автора выдать новый');
    if(status===400)return server||(english?'Enter the access code':'Введите код доступа');
    return server||(english?'Could not check the code':'Не удалось проверить код');
}
/* options.item — карточка опроса, options.notice — начальный статус.
   Диалог открывается только из «Добавить в избранное» у закрытого опроса. */
function hdCabinetRequestSurveyCode(options){
    const settings=options||{};
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    const item=settings.item||null;
    const title=String(item&&item.title||'').trim();
    hdClinicianCloseDialogs();
    const {panel}=hdClinicianOpenDialog();
    panel.style.width='min(520px,calc(100% - 30px))';
    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">Введите код доступа</div>'
        +'<div class="preview-title"'+(title?' data-hd-i18n-skip':'')+'>'
        +escapeHtml(title||'Закрытый опрос')+'</div>'
        +'<p class="preview-description">Код выдаёт автор закрытого опроса. После ввода опрос появится в «Моих опросах» — его можно назначить пациенту, а доступ останется за вами. Код при этом не расходуется.</p>'
        +'<div class="hd-code-form"><div class="hd-code-row">'
        +'<input aria-label="Код доступа" autocomplete="off" class="hd-code-input" data-hd-code-input maxlength="24" placeholder="Например, ABCD2345" type="text"/>'
        +'<button class="access-publish" data-hd-code-go type="button">Получить доступ</button></div>'
        +'<p class="hd-code-status" data-hd-code-status role="status">Введите код из 8 символов</p>'
        +'</div>');
    const input=panel.querySelector('[data-hd-code-input]');
    const status=panel.querySelector('[data-hd-code-status]');
    const button=panel.querySelector('[data-hd-code-go]');
    if(settings.notice&&status)status.textContent=String(settings.notice);
    const run=()=>hdCabinetRedeemCode(panel);
    if(button)button.addEventListener('click',run);
    if(input){
        input.addEventListener('keydown',event=>{
            if(event.key==='Enter'){event.preventDefault();run()}
        });
        /* Фокус сразу в поле: диалог открывается действием врача, а Esc и
           крестик закрывают его вместе с возвратом фокуса (v189). */
        try{input.focus({preventScroll:true})}catch(e){input.focus()}
    }
}
async function hdCabinetRedeemCode(panel){
    if(!panel)return false;
    const english=hdLang()==='en';
    const input=panel.querySelector('[data-hd-code-input]');
    const status=panel.querySelector('[data-hd-code-status]');
    const button=panel.querySelector('[data-hd-code-go]');
    const code=String(input&&input.value||'').trim();
    if(!code){
        if(status){status.textContent=english?'Enter the access code':'Введите код доступа';status.classList.add('is-error')}
        if(input)input.focus();
        return false;
    }
    if(button)button.disabled=true;
    if(status){status.textContent=english?'Checking the code…':'Проверяем код…';status.classList.remove('is-error')}
    const result=await hdApiRequest('POST','/api/clinician/surveys/redeem-code',{code});
    if(button)button.disabled=false;
    if(result.status===401)return false;
    if(!result.ok){
        const text=hdCabinetCodeErrorText(result);
        if(status){status.textContent=text;status.classList.add('is-error')}
        hdToast(text);
        if(input){try{input.select()}catch (e) { console.warn('[hd] подавленное исключение', e); }}
        return false;
    }
    const survey=Object.assign({},result.payload||{});
    /* Цель ввода кода — добавить закрытый опрос себе, поэтому сразу
       в избранное: отдельного «добавить» после доступа не требуется. */
    let favoriteOk=false;
    if(survey.id){
        const favorite=await hdApiRequest('POST','/api/clinician/favorites',{templateId:survey.id});
        favoriteOk=!!favorite.ok;
        if(favorite.ok&&favorite.payload&&favorite.payload.id===survey.id)Object.assign(survey,favorite.payload);
    }
    survey.favorite=favoriteOk||!!survey.favorite;
    const idLabel=hdPublicIdText(survey.publicId);
    const head=(result.status===201
            ?(english?'Access granted':'Доступ получен')
            :(english?'Access was already granted':'Доступ уже был получен'))
        +' · «'+(survey.title||'опрос')+'»'+(idLabel?' · '+idLabel:'');
    const tail=favoriteOk
        ?(english?' — the survey is in your favourites and can be assigned to a patient.'
            :' — опрос в избранном, его можно назначить пациенту.')
        :(english?' — the survey is available and can be assigned to a patient.'
            :' — опрос доступен, его можно назначить пациенту.');
    if(status)status.textContent=head+tail;
    hdToast(head);
    /* Библиотека, избранное и поиск перечитываются с сервера. Показываем
       избранное: опрос уже там — это и было действие «добавить себе». */
    __hdCabinetFavorites=null;
    __hdCabinetFavoritesError='';
    __hdCabinetSearchItems=null;
    __hdCabinetSearchError='';
    if(hdCabinetLibraryReady()){
        __hdCabinetLibraryMode='favorites';
        hdCabinetLoadFavorites();
    }
    return true;
}
/* Назначение из избранного/поиска: одно место для запроса и сообщений. */
async function hdClinicianAssignSurvey(patient,item,status,button){
    if(!patient||!patient.patientId||!item||!item.id)return {ok:false};
    if(button)button.disabled=true;
    if(status)status.textContent='Назначаем…';
    const response=await hdApiRequest('POST','/api/clinician/patients/'
        +encodeURIComponent(patient.patientId)+'/assign',{templateId:item.id});
    if(button)button.disabled=false;
    if(response.status===401)return {ok:false};
    if(!response.ok){
        const text=hdClinicianErrorText(response);
        if(status)status.textContent=text;
        hdToast(text);
        return {ok:false,message:text};
    }
    const already=response.status===200;
    const idLabel=hdPublicIdText(item.publicId);
    const text=(already?'Опрос уже назначен: ':'Опрос назначен: ')+'«'+(item.title||'опрос')+'»'+(idLabel?' · '+idLabel:'');
    if(status)status.textContent=text;
    hdToast(text);
    /* Карточка пациента и счётчики обновляются из базы. После назначения
       остаёмся в полноэкранной карточке, если она открыта: список
       прохождений и разделы перечитываются, модалка назначения закрывается. */
    hdClinicianLoadPatients(true);
    hdClinicianCloseDialogs();
    if(hdPatientScreenOpen())hdPatientRefresh();
    else try{hdClinicianOpenPatient(patient)}catch (_error) { console.warn('[hd] подавленное исключение', _error); }
    return {ok:true,already,message:text};
}

function hdClinicianSelectOption(item,onSelect){
    const option=document.createElement('button');
    option.type='button';
    option.className='access-option';
    const publicId=hdPublicIdText(item.publicId);
    const author=String(item.authorName||'').trim();
    const level=item.accessLevel?hdT(hdAccessLevelLabel(item.accessLevel)):'';
    const questions=Number(item.questions||0);
    const meta=[publicId,author,level,questions+' '+plural(questions,'вопрос','вопроса','вопросов'),
        hdT(hdClinicianRespondentLabel(item.respondentCode)),item.codeRequired?hdT('нужен код доступа'):'']
        .filter(Boolean).join(' · ');
    option.innerHTML='<span aria-hidden="true" class="access-option-icon">✎</span>'
        +'<span><b>'+escapeHtml(item.title||'Опрос')+'</b>'
        +'<small data-hd-server-data>'+escapeHtml(meta)+'</small></span>'
        +'<i aria-hidden="true">✓</i>';
    option.addEventListener('click',()=>onSelect(option,item));
    return option;
}

/* v195: модалка назначения. Заголовок — без декоративного значка (был 📤),
 * крупнее название и метаданные карточки, поиск и кнопки — в одном стиле
 * с кабинетом. Карточки избранного — .access-option, результаты поиска —
 * .analytics-v24-library-row: оба стиля описаны в css/08 (v195). */
async function hdClinicianOpenAssign(patient){
    if(!hdServerSession()){hdToast('Серверная сессия не найдена, войдите заново');return}
    hdClinicianCloseDialogs();
    const {panel}=hdClinicianOpenDialog();
    const patientName=hdPatientDisplayName(patient);

    panel.insertAdjacentHTML('beforeend',
        '<div class="preview-brand">Назначить опрос</div>'
        +'<div class="preview-title" data-hd-i18n-skip>'+escapeHtml(patientName)+'</div>'
        +'<p class="preview-description">Сначала показываем «Мои опросы», ниже — поиск по всем доступным опросам. Пациент увидит назначенный опрос в приложении по расписанию.</p>'
        +'<div class="preview-section"><div class="preview-section-title">Мои опросы</div>'
        +'<div class="hd-assign-body" data-hd-assign-favorites><p class="preview-description">Загружаем опросы…</p></div></div>'
        +'<div class="preview-section"><div class="preview-section-title">Найти опрос</div>'
        +'<div class="hd-assign-search">'
        +'<input autocomplete="off" data-hd-assign-query placeholder="Название, автор или точный ID" type="search"/>'
        +'<button class="access-publish" data-hd-assign-search type="button">Найти</button></div>'
        +'<div class="hd-assign-body" data-hd-assign-results><p class="preview-description">Введите название, автора или ID опроса.</p></div></div>'
        +'<div class="hd-assign-foot">'
        +'<button class="access-publish" data-hd-assign-go disabled type="button">Назначить выбранное</button>'
        +'<span class="hd-assign-status" data-hd-assign-status>Выберите опрос из «Моих опросов» или через поиск.</span></div>');

    const favoritesBox=panel.querySelector('[data-hd-assign-favorites]');
    const resultsBox=panel.querySelector('[data-hd-assign-results]');
    const status=panel.querySelector('[data-hd-assign-status]');
    const button=panel.querySelector('[data-hd-assign-go]');
    const query=panel.querySelector('[data-hd-assign-query]');
    let selected=null;

    const select=item=>{
        selected=item;
        if(status)status.textContent='Будет назначено: «'+String(item.title||'Опрос')+'»';
        if(button)button.disabled=false;
    };

    const renderFavorites=items=>{
        if(!favoritesBox)return;
        favoritesBox.innerHTML='';
        if(!items.length){
            favoritesBox.insertAdjacentHTML('beforeend','<p class="preview-description">'
                +escapeHtml('В «Моих опросах» пока пусто. Добавьте туда опросы — они будут первыми здесь.')
                +'</p>');
            return;
        }
        items.forEach(item=>{
            favoritesBox.appendChild(hdClinicianSelectOption(item,(row,choice)=>{
                favoritesBox.querySelectorAll('.access-option').forEach(el=>el.classList.remove('active'));
                row.classList.add('active');
                select(choice);
            }));
        });
    };

    const favorites=await hdApiRequest('GET','/api/clinician/favorites');
    if(favorites.status===401)return;
    if(!favorites.ok){
        if(favoritesBox)favoritesBox.innerHTML='<p class="preview-description">'
            +escapeHtml(hdClinicianErrorText(favorites))+'</p>';
    }else{
        renderFavorites((Array.isArray(favorites.payload)?favorites.payload:[])
            .filter(item=>Number(item.publishedVersionNumber)>0));
    }

    const runSearch=async()=>{
        const text=(query&&query.value||'').trim();
        if(resultsBox)resultsBox.innerHTML='<p class="preview-description">Ищем опросы…</p>';
        const result=await hdApiRequest('GET','/api/clinician/surveys/search?q='+encodeURIComponent(text));
        if(result.status===401)return;
        if(!resultsBox)return;
        if(!result.ok){
            resultsBox.innerHTML='<p class="preview-description">'+escapeHtml(hdClinicianErrorText(result))+'</p>';
            return;
        }
        const items=(Array.isArray(result.payload)?result.payload:[])
            .filter(item=>Number(item.publishedVersionNumber)>0);
        resultsBox.innerHTML='';
        if(!items.length){
            resultsBox.innerHTML='<p class="preview-description">'
                +escapeHtml(text
                    ?'Ничего не найдено. Публичные опросы ищутся по названию и автору; закрытый чужой опрос открывается кодом доступа.'
                    :'Доступных опубликованных опросов нет.')
                +'</p>';
            return;
        }
        items.forEach(item=>{
            const row=document.createElement('div');
            row.className='analytics-v24-library-row';
            const info=document.createElement('span');
            info.innerHTML='<b>'+escapeHtml(item.title||'Опрос')+'</b><small data-hd-server-data>'
                +escapeHtml(hdCabinetLibraryMeta(item))+'</small>';
            const actions=document.createElement('span');
            actions.style.cssText='display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end;';
            const assign=document.createElement('button');
            assign.type='button';
            assign.textContent='Назначить';
            assign.addEventListener('click',event=>{
                event.stopPropagation();
                hdClinicianAssignSurvey(patient,item,status,assign);
            });
            actions.appendChild(assign);
            row.appendChild(info);
            row.appendChild(actions);
            row.addEventListener('click',()=>{
                resultsBox.querySelectorAll('.analytics-v24-library-row').forEach(el=>el.classList.remove('active'));
                row.classList.add('active');
                select(item);
            });
            resultsBox.appendChild(row);
        });
    };
    const searchButton=panel.querySelector('[data-hd-assign-search]');
    if(searchButton)searchButton.addEventListener('click',runSearch);
    if(query)query.addEventListener('keydown',event=>{
        if(event.key==='Enter'){event.preventDefault();runSearch()}
    });

    if(button)button.addEventListener('click',()=>{
        if(!selected){if(status)status.textContent='Сначала выберите опрос.';return}
        hdClinicianAssignSurvey(patient,selected,status,button);
    });
}

/* ── Вид «Провести опрос»: выбор опроса в полноэкранном слое ───── */
/*
 * Сценарий прежний (v150): опубликованный опрос → POST .../start →
 * форма заполнения на приёме. Изменилась только оболочка: вместо модалки
 * всё происходит внутри #hdPatientScreen, а необязательный шаг «выбрать,
 * потом нажать «Начать приём»» убран — клик по опросу сразу открывает
 * прохождение на сегодня.
 */
async function hdPatientRenderRun(body){
    const state=__hdPatientState;
    if(!body||!state)return;

    body.innerHTML='';
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-run';
    /* Отдельный атрибут вида: data-hd-patient-run уже занят кнопкой в шапке,
       и querySelector по нему находил кнопку вместо карточки. */
    card.setAttribute('data-hd-run-view','');
    card.innerHTML='<div class="hd-patient-card-head"><div><span>ПРИЁМ</span><h3>Провести опрос</h3></div></div>'
        +'<p class="hd-patient-hint">Опросы, которые заполняет врач. Выберите опрос — откроется форма '
        +'заполнения на приёме, ответы сохранятся за пациентом.</p>'
        +'<div class="hd-patient-run-list" data-hd-run-list><p class="hd-patient-loading">Загружаем опросы…</p></div>'
        +'<p class="hd-patient-run-status" data-hd-run-status></p>';
    body.appendChild(card);

    const list=card.querySelector('[data-hd-run-list]');
    const status=card.querySelector('[data-hd-run-status]');

    const result=await hdClinicianLoadSurveys();
    if(!list||!list.isConnected)return;
    if(!result.ok){
        list.innerHTML='<p class="hd-patient-error">'+escapeHtml(result.message||'Не удалось загрузить опросы')+'</p>';
        return;
    }

    const items=result.items.filter(item=>{
        const respondent=String(item.respondentCode||'').toLowerCase();
        return Number(item.publishedVersionNumber)>0&&(respondent==='clinician'||respondent==='mixed');
    });

    if(!items.length){
        /* v190: честное пустое состояние вместо спрятанной кнопки — объясняем
           причину и сразу предлагаем назначить опрос пациенту. */
        list.innerHTML='<div class="hd-patient-section-empty"><b>Опросов для приёма нет</b>'
            +'<small>'+escapeHtml(HD_CABINET_NO_CLINICIAN_SURVEYS)+'</small></div>'
            +'<div class="hd-survey-actions hd-run-empty-actions">'
            +'<button class="hd-patient-secondary" data-hd-run-assign type="button">Назначить опрос пациенту</button>'
            +'<span class="hd-survey-note hd-run-empty-note">Опубликованный опрос с типом «врач» появится здесь '
            +'автоматически — как только он будет создан в конструкторе.</span></div>';
        const assign=list.querySelector('[data-hd-run-assign]');
        if(assign)assign.addEventListener('click',()=>hdClinicianOpenAssign(state.patient));
        return;
    }

    list.innerHTML='';
    items.forEach(item=>{
        list.appendChild(hdClinicianSelectOption(item,(option)=>{
            hdPatientStartFill(list,option,item,status);
        }));
    });
}

async function hdPatientStartFill(list,option,item,status){
    const state=__hdPatientState;
    if(!state)return;

    if(list)list.querySelectorAll('.access-option').forEach(el=>el.disabled=true);
    if(option)option.classList.add('active');
    if(status)status.textContent='Открываем прохождение…';

    const response=await hdApiRequest('POST','/api/clinician/patients/'
        +encodeURIComponent(state.patient.patientId)+'/surveys/'
        +encodeURIComponent(item.id)+'/start');

    if(response.status===401)return;
    if(!response.ok){
        if(list)list.querySelectorAll('.access-option').forEach(el=>el.disabled=false);
        if(option)option.classList.remove('active');
        const text=hdClinicianErrorText(response);
        if(status)status.textContent=text;
        hdToast(text);
        return;
    }

    state.fill={instance:response.payload||{},note:''};
    hdPatientSetView('fill');
    hdPatientRefresh();
}

/* ── Вид «форма на приёме» ─────────────────────────────────────── */

function hdPatientRenderFillView(body){
    const state=__hdPatientState;
    if(!body||!state)return;

    const instance=state.fill&&state.fill.instance?state.fill.instance:null;
    if(!instance){
        body.innerHTML='';
        const empty=document.createElement('section');
        empty.className='hd-patient-card';
        empty.innerHTML='<p class="hd-patient-hint">Прохождение не открыто. Выберите опрос в разделе «Провести опрос».</p>'
            +'<button class="hd-patient-primary" data-hd-fill-back type="button">К выбору опроса</button>';
        body.appendChild(empty);
        const back=empty.querySelector('[data-hd-fill-back]');
        if(back)back.addEventListener('click',()=>hdPatientSetView('run'));
        return;
    }

    const questions=Array.isArray(instance.questions)?instance.questions:[];
    const answered=questions.filter(question=>question.answer!=null&&String(question.answer).trim()!=='').length;
    /* v286: подпись пациента — «Имя Фамилия» из detail.profile, без почты. */
    const patientName=hdPatientDetailDisplayName(state.patient||{},state.detail||{});

    body.innerHTML='';
    const card=document.createElement('section');
    card.className='hd-patient-card hd-patient-fill';
    card.setAttribute('data-hd-patient-fill','');
    card.innerHTML='<div class="hd-patient-card-head"><div><span>ПРИЁМ</span>'
        +'<h3>'+escapeHtml(instance.title||'Опрос')+'</h3></div>'
        +'<span class="hd-patient-status '+hdClinicianStatusClass(instance.statusCode,instance.status)+'">'
        +escapeHtml(hdClinicianStatusLabel(instance.statusCode,instance.status))+'</span></div>'
        +'<p class="hd-patient-hint">'+escapeHtml(patientName)
        +' · '+escapeHtml(instance.date?hdClinicianDate(instance.date):'Сегодня')
        +' · ответов '+answered+' из '+questions.length+'</p>'
        +'<div class="hd-patient-questions" data-hd-fill-questions></div>'
        +'<div class="hd-patient-run-foot">'
        +'<button class="hd-patient-primary" data-hd-save type="button">Сохранить ответы</button>'
        +'<span class="hd-patient-run-status" data-hd-save-status>'
        +escapeHtml((state.fill&&state.fill.note)||'Можно сохранить и частичные ответы — обязательность не блокирует сохранение.')
        +'</span></div>';
    body.appendChild(card);

    const box=card.querySelector('[data-hd-fill-questions]');
    if(!box)return;

    if(!questions.length){
        box.innerHTML='<p class="hd-patient-hint">В этом опросе нет вопросов.</p>';
        return;
    }

    questions.forEach(question=>{
        const wrapper=document.createElement('div');
        wrapper.className='preview-question';
        wrapper.innerHTML='<h4>'+escapeHtml(question.text||'Вопрос')+'</h4>';
        const field=hdClinicianAnswerInput(question);
        field.setAttribute('data-hd-answer-for',question.surveyInstanceQuestionId||'');
        wrapper.appendChild(field);
        box.appendChild(wrapper);
    });

    const save=card.querySelector('[data-hd-save]');
    if(save)save.addEventListener('click',()=>hdPatientSaveAnswers(save,instance));
}

async function hdPatientSaveAnswers(button,instance){
    const state=__hdPatientState;
    const root=hdPatientRoot();
    if(!state||!root||!instance)return;

    const status=root.querySelector('[data-hd-save-status]');
    const answers=hdClinicianCollectAnswers(root,instance);

    if(!answers.length){
        if(status)status.textContent='Нет новых ответов для сохранения';
        return;
    }

    if(button)button.disabled=true;
    if(status)status.textContent='Сохраняем…';

    const result=await hdApiRequest('POST','/api/clinician/instances/'
        +encodeURIComponent(instance.id)+'/answers',answers);

    if(!__hdPatientState)return;
    if(result.status===401)return;
    if(!result.ok){
        if(button)button.disabled=false;
        const text=hdClinicianErrorText(result);
        if(status)status.textContent=text;
        hdToast(text);
        return;
    }

    hdToast('Ответы сохранены');
    hdClinicianLoadPatients(true);
    /* v188: ответы в прохождении изменились — кэш динамики по этому опросу
       больше не актуален, иначе экран опроса покажет старые значения. */
    state.surveyDetails={};
    state.surveyLoadToken=(state.surveyLoadToken||0)+1;

    const fresh=await hdApiRequest('GET','/api/clinician/instances/'+encodeURIComponent(instance.id));
    if(!__hdPatientState)return;
    if(fresh.ok&&fresh.payload){
        state.fill={instance:fresh.payload,note:'Ответы сохранены'};
        hdPatientSetView('fill');
        hdPatientRefresh();
        return;
    }
    if(button)button.disabled=false;
    if(status)status.textContent='Ответы сохранены';
}

/* Поле ответа по типу вопроса. Значения хранятся текстом, как у пациента:
 * одиночный выбор — подпись варианта, множественный — подписи через "; ". */
function hdClinicianAnswerInput(question){
    const type=String(question.type||'').toLowerCase();
    const options=(Array.isArray(question.options)?question.options:[])
        .map(option=>String(option==null?'':option))
        .filter(option=>option.trim()!=='');
    const current=question.answer==null?'':String(question.answer);
    const field=document.createElement('div');
    field.style.cssText='display:flex;flex-direction:column;gap:6px;';

    const addChoice=(labels,multiple)=>{
        field.dataset.hdKind=multiple?'multiple':'single';
        labels.forEach((label,index)=>{
            const row=document.createElement('label');
            row.className='preview-option';
            row.style.cssText='display:flex;align-items:center;gap:8px;cursor:pointer;margin-top:0;';
            const input=document.createElement('input');
            input.type=multiple?'checkbox':'radio';
            input.name=multiple?('hd-'+question.surveyInstanceQuestionId+'-'+index):('hd-'+question.surveyInstanceQuestionId);
            input.value=label;
            if(multiple){
                input.checked=current.split(';').map(part=>part.trim()).indexOf(label)>=0;
            }else{
                input.checked=current===label;
            }
            const text=document.createElement('span');
            text.textContent=label;
            row.appendChild(input);
            row.appendChild(text);
            field.appendChild(row);
        });
    };

    const addTextInput=(typeName,extra)=>{
        field.dataset.hdKind='text';
        const input=document.createElement(typeName==='textarea'?'textarea':'input');
        if(typeName!=='textarea')input.type=typeName;
        if(typeName==='textarea'){input.rows=3;input.style.resize='vertical';}
        input.style.cssText+='width:100%;box-sizing:border-box;border:1px solid #ddd8cf;border-radius:9px;padding:8px 10px;font:inherit;font-size:12px;background:#fff;';
        input.value=current;
        if(extra)input.placeholder=extra;
        field.appendChild(input);
    };

    if(type==='choice'||type==='single'||type==='single_choice'||type==='yes_no'||type==='likert'){
        const labels=options.length?options:(type==='yes_no'?['Да','Нет']:[]);
        if(labels.length){addChoice(labels,false);return field}
        addTextInput('textarea');
        return field;
    }
    if(type==='multiple_choice'||type==='multiple'){
        if(options.length){addChoice(options,true);return field}
        addTextInput('textarea');
        return field;
    }
    if(type==='number'){addTextInput('number');return field}
    if(type==='date'){addTextInput('date');return field}
    if(type==='scale'){
        addTextInput('number','Шкала 1–10');
        const hint=document.createElement('small');
        hint.style.cssText='font-size:10px;color:#99928a;';
        hint.textContent='Оценка по шкале, например 7';
        field.appendChild(hint);
        return field;
    }
    addTextInput('textarea');
    return field;
}

/* Собираем только новые/изменённые ответы: повторная отправка прежнего
 * значения создала бы дубль в surveys.answers (clientId каждый раз новый). */
function hdClinicianCollectAnswers(panel,instance){
    const answers=[];
    const questions=Array.isArray(instance.questions)?instance.questions:[];

    questions.forEach(question=>{
        const id=String(question.surveyInstanceQuestionId||'');
        if(!id)return;
        const field=panel.querySelector('[data-hd-answer-for="'+id+'"]');
        if(!field)return;

        const kind=field.dataset.hdKind||'text';
        let value='';

        if(kind==='multiple'){
            value=Array.from(field.querySelectorAll('input[type=checkbox]:checked'))
                .map(input=>input.value).join('; ');
        }else if(kind==='single'){
            const checked=field.querySelector('input[type=radio]:checked');
            value=checked?checked.value:'';
        }else{
            const input=field.querySelector('input,textarea');
            value=input?String(input.value||''):'';
        }

        const trimmed=value.trim();
        if(!trimmed)return;

        const previous=question.answer==null?'':String(question.answer).trim();
        if(trimmed===previous)return;

        answers.push({
            clientId:hdClinicianClientId(),
            surveyInstanceQuestionId:id,
            answerValue:trimmed,
            answeredAt:new Date().toISOString()
        });
    });

    return answers;
}

/* Выход и смена роли сбрасывают и серверную сессию. */
document.addEventListener('DOMContentLoaded',()=>{
    if(window.__hdServerAuthWrapped)return;
    window.__hdServerAuthWrapped=true;
    const logout=window.logoutUser, roles=window.openRoleSelection;
    if(typeof logout==='function')window.logoutUser=function(){hdClearServerSession();return logout.apply(this,arguments)};
    if(typeof roles==='function')window.openRoleSelection=function(){hdClearServerSession();return roles.apply(this,arguments)};
});

/* ================= v195 — тема и язык кабинета врача =================
 * Тёмная тема и английский язык живут только на analytics.html: конструктор,
 * дашборд и остальные страницы не меняются.
 *
 * Тема: data-hd-theme="dark"|"light" на <html>. Значение читает скрипт в
 * <head> до первой отрисовки (нет вспышки светлой темы при reload), затем его
 * применяет hdThemeApply из переключателя в «Настройках». Хранится вместе с
 * остальными настройками кабинета — healthdiary_doctor_settings_v1.
 *
 * Язык: data-hd-lang="ru"|"en" на <html>, <html lang> и document.title. Перевод
 * — словарь «русская строка → английская» плюс правила для строк с числами и
 * датами. Работает поверх готового DOM: каждая переведённая текстовая нода
 * помнит русский оригинал (__hdOrigin), поэтому переключение RU↔EN возвращает
 * исходный текст, а повторные рендеры кабинета переводятся наблюдателем
 * (MutationObserver). Данные сервера — названия опросов, имена и почта
 * пациентов, текст заметок, вопросы и варианты ответов — не переводятся:
 * они помечены в HD_I18N_SKIP.
 */
const HD_I18N_SKIP=[
    '[data-hd-i18n-skip]',
    '.hd-note-text',
    '.hd-patient-text',
    '.hd-patient-meds',
    '.hd-patient-tags',
    '.hd-patient-data-row dd:not(.is-empty)',
    '.hd-patient-data-note:not(.is-empty)',
    '.hd-patient-identity-copy h2',
    '.hd-patient-identity-copy p',
    '.hd-patient-survey-main b',
    '.hd-survey-title h3',
    '[data-hd-server-data]',
    '.hd-patient-observation-body > b',
    '.hd-question-head h4',
    '.hd-question-last b',
    '.hd-qbar-label b',
    '.hd-qlegend b',
    '.hd-qmrow b',
    '.hd-qvalues b',
    '.analytics-v24-library-row b',
    '.access-option b',
    '.hd-cab-cell-patient b',
    '.hd-cab-cell-email',
    '.hd-cab-row-email',
    '.hd-cab-cell-survey b',
    '.hd-cab-cell-survey small',
    '.hd-cab-home-row-copy b',
    '.hd-cab-home-row-survey',
    '#hdHomeName',
    '.hd-cab-active-item-head b',
    '.hd-cab-user-copy b',
    '.hd-cab-profile-copy b',
    '.hd-cab-user-avatar',
    '.hd-cab-avatar',
    '.hd-cab-row-avatar',
    '.hd-cab-home-row-avatar',
    '.hd-patient-avatar',
    '.hd-cal-day',
    '.hd-cal-title',
    '.hd-qchart-axis span',
    '.hd-patient-chart-tick',
    '.hd-patient-chart-scale-tick'
].join(',');

/* Словарь кабинета: ключ — ровно тот текст, который кабинет показывает.
 * Строки сервера сюда не попадают (см. HD_I18N_SKIP). */
const HD_I18N_EN={
    /* Навигация и шапка. v225: «История» заменила «Скрытые», список пациентов
       стал «Моими пациентами». */
    'Главная':'Home','Пациенты':'Patients','История':'History','Мои опросы':'My surveys','Настройки':'Settings',
    'КАБИНЕТ АНАЛИТИКА':'ANALYST CABINET','ПРОФИЛЬ АНАЛИТИКА':'ANALYST PROFILE','МОИ ОПРОСЫ':'MY SURVEYS','НАСТРОЙКИ':'SETTINGS',
    'Профиль аналитика':'Analyst profile','Настройки кабинета':'Cabinet settings','Пациенты и прохождения':'Patients and passages',
    'Платформа опросов':'Survey platform','Кабинет аналитика':'Analyst cabinet','Профиль не заполнен':'Profile not filled in',
    'Врач':'Doctor','Аналитик':'Analyst','Пользователь':'User','Сессия сервера':'Server session','Только что':'Just now',
    'Мой профиль':'My profile','Сменить роль':'Switch role','Выйти':'Sign out','Найти пациента':'Find a patient',
    'Навигация кабинета':'Cabinet navigation','Разделы кабинета аналитика':'Analyst cabinet sections',
    'Меню профиля аналитика':'Analyst profile menu','Поиск пациента':'Search patients','Приветствие':'Greeting',
    'Быстрые действия':'Quick actions','Сводка кабинета':'Cabinet summary','Поиск и фильтры':'Search and filters',
    'Разделы библиотеки':'Library sections','Фото профиля':'Profile photo',
    'HealthDiary — к пациентам':'HealthDiary — to patients','Сбросить поиск и фильтры':'Reset search and filters',
    'Смотрите список пациентов, их прохождения опросов и актуальные данные.':'Review your patient list, their survey passages and current data.',
    'Пациенты, которых вы добавили в кабинет, и их последние прохождения.':'Patients you added to the cabinet and their latest passages.',
    'Удалённые пациенты и лента событий: добавления, удаления, заметки и завершённые опросы.':'Removed patients and the event feed: additions, removals, notes and completed surveys.',
    'Имя, специализация, клиника и контакты — то, что видно в кабинете.':'Name, specialty, clinic and contacts — what the cabinet shows.',
    'Избранное и поиск опросов — всё, что можно назначить пациенту.':'Favourites and survey search — everything you can assign to a patient.',
    'Мои опросы и поиск — всё, что можно назначить пациенту.':'My surveys and search — everything you can assign to a patient.',
    'Уведомления, оформление и аккаунт аналитика.':'Notifications, appearance and the analyst account.',

    /* Главная */
    'Здравствуйте,':'Hello,','Здравствуйте!':'Hello!','Загружаем данные кабинета…':'Loading cabinet data…',
    'Всего пациентов':'Total patients','Пройдено опросов':'Surveys passed','Завершено':'Completed','С прохождениями':'With passages',
    'всего в базе':'total in the database','в моём списке':'in my list','за всё время':'all time','— от всех прохождений':'— of all passages',
    'хотя бы одно прохождение':'at least one passage','нет данных':'no data',
    'Нет прохождений':'No passages','РАБОЧИЙ ДЕНЬ':'WORKING DAY','ПОСЛЕДНИЕ ПРОХОЖДЕНИЯ':'RECENT PASSAGES',
    'Требуют наблюдения':'Require monitoring','Требуют внимания':'Needs attention','Последние результаты':'Recent results',
    'Последнее прохождение не завершено или нет активности больше 7 дней. Нажмите на строку, чтобы открыть карточку.':'The latest passage is unfinished or there has been no activity for over 7 days. Select a row to open the patient card.',
    'Пациенты, у которых последнее прохождение завершено: кто и когда закончил опрос.':'Patients whose latest passage is complete: who finished a survey and when.',
    'Загружаем данные…':'Loading…','Проверяем последние прохождения.':'Checking recent passages.','Ищем завершённые прохождения.':'Looking for completed passages.',
    'Пока нет пациентов':'No patients yet','Очередь появится после регистрации пациента в приложении.':'The queue appears once a patient registers in the app.',
    'Добавьте пациента в «Мои пациенты» — очередь появится, когда у него будут прохождения.':'Add a patient to “My patients” — the queue appears once they have passages.',
    'Пока нет результатов':'No results yet','Здесь появятся пациенты, которые завершили последний опрос.':'Patients who completed their latest survey will appear here.',
    'Сейчас наблюдение не требуется':'No monitoring needed right now',
    'Сейчас никто не требует внимания':'Nobody needs attention right now',
    'Все последние прохождения завершены, активность — за последние 7 дней.':'All recent passages are complete and activity is within the last 7 days.',
    'Пока нет завершённых прохождений':'No completed passages yet','Данные недоступны':'Data unavailable',
    'Нет данных с сервера':'No data from the server',
    'Незавершённые прохождения и паузы больше 7 дней появятся после входа под аккаунтом врача.':'Unfinished passages and gaps longer than 7 days appear after signing in as a doctor.',
    'Завершённые прохождения появятся после входа под аккаунтом врача.':'Completed passages appear after signing in as a doctor.',
    'Демонстрационный режим: данные пациентов появятся после входа через сервер.':'Demo mode: patient data appears after signing in through the server.',
    'Данные кабинета сейчас недоступны.':'Cabinet data is unavailable right now.',
    'В кабинете пока нет пациентов — они появятся после регистрации в приложении.':'No patients in the cabinet yet — they appear after registration in the app.',
    'В «Моих пациентах» пока никого нет — добавьте пациента кнопкой «Добавить пациента».':'“My patients” is empty — add a patient with the “Add a patient” button.',
    'статус последнего прохождения неизвестен':'last passage status unknown','нет прохождений':'no passages',
    'последнее прохождение не завершено':'latest passage is not finished','нет активности больше 7 дней':'no activity for more than 7 days',
    'Пациент':'Patient','Прохождение без названия':'Untitled passage','Статус неизвестен':'Status unknown',

    /* Список пациентов, поиск, фильтры. v225: список — только «мои». */
    'Имя, фамилия или почта':'Name, surname or email','Список пациентов':'Patient list','ПАЦИЕНТЫ':'PATIENTS',
    'Мои пациенты':'My patients','МОИ ПАЦИЕНТЫ':'MY PATIENTS','СПИСОК ПАЦИЕНТОВ':'PATIENT LIST',
    'Моих пациентов пока нет':'No patients in My patients yet',
    'Добавить пациента':'Add a patient','Добавить':'Add','В моих пациентах':'In my patients',
    'Добавить пациента в «Мои пациенты»':'Add the patient to “My patients”',
    'Добавьте пациента кнопкой «Добавить пациента» — он появится в списке и в статистике.':'Add a patient with the “Add a patient” button — they appear in the list and in the statistics.',
    'Найдите пациента по имени, фамилии или почте и добавьте его в «Мои пациенты» — он появится в списке и в статистике кабинета.':'Find a patient by name, surname or email and add them to “My patients” — they appear in the list and in the cabinet statistics.',
    'Пустой запрос — все пациенты кабинета.':'An empty query shows every patient of the cabinet.',
    'Ищем пациентов…':'Searching patients…','Найдено: ':'Found: ','Все пациенты кабинета: ':'All patients in the cabinet: ',
    'Ничего не найдено. Уточните имя, фамилию или почту.':'Nothing found. Refine the name, surname or email.',
    'В кабинете пока нет пациентов.':'No patients in the cabinet yet.','Пациенты не загружены.':'Patients are not loaded.',
    'Убрать':'Remove','Убрать пациента':'Remove patient','Убрать пациента из «Моих пациентов»':'Remove the patient from “My patients”',
    /* v293: кнопка «Удалить из пациентов» вместе с подтверждением и итогом. */
    'Удалить из пациентов':'Delete from patients',
    'Удалить пациента из «Моих пациентов»':'Delete the patient from “My patients”',
    'Удалить пациента':'Delete patient',
    'Пациент добавлен в «Мои пациенты».':'Patient added to “My patients”.',
    'Пациент убран из «Моих пациентов». Вернуть можно в «Истории».':'Patient removed from “My patients”. You can restore them in “History”.',
    'Пациент снова в «Моих пациентах».':'Patient is back in “My patients”.',
    'Мои пациенты →':'My patients →',
    'Почта':'Email','Последнее прохождение':'Last passage','Прохождение':'Passage','Статус':'Status','Все':'All','Все опросы':'All surveys',
    'Период':'Period','Все время':'All time','Всё время':'All time','7 дней':'7 days','30 дней':'30 days','Завершён':'Completed','В работе':'In progress',
    'Сбросить':'Reset','Сбросить фильтры':'Reset filters','НА ЧТО ОБРАТИТЬ ВНИМАНИЕ':'WHAT TO WATCH',
    'ВНИМАНИЕ':'ATTENTION','Активные опросы':'Active surveys',
    'Опросы из последних прохождений пациентов.':'Surveys from the most recent patient passages.',
    'Пока нет данных с сервера.':'No data from the server yet.',
    'Активные опросы появятся после входа через сервер.':'Active surveys appear after signing in through the server.',
    'Нужна серверная сессия':'Server session required','Войти':'Sign in',
    'Пациенты и прохождения загружаются из базы HealthDiary после входа.':'Patients and passages load from the HealthDiary database after signing in.',
    'Избранное и поиск доступны после входа в кабинет через сервер.':'Favourites and search are available after signing in to the cabinet through the server.',
    'Избранное и поиск опросов работают с серверной учётной записью.':'Favourites and survey search work with a server account.',
    'Мои опросы и поиск доступны после входа в кабинет через сервер.':'My surveys and search are available after signing in to the cabinet through the server.',
    'Мои опросы и поиск работают с серверной учётной записью.':'My surveys and search work with a server account.',
    'Проверьте соединение и нажмите «Обновить»':'Check the connection and press "Refresh"',
    'Повторите попытку позже.':'Try again later.',
    'Сессия истекла — войдите заново':'The session has expired — sign in again',
    'Вопросы загружаются только при активной серверной сессии.':'Questions load only with an active server session.',
    'Загружаем пациентов…':'Loading patients…','Данные из базы HealthDiary':'Data from the HealthDiary database',
    'Данные из базы HealthDiary.':'Data from the HealthDiary database.',
    'Пациент не найден':'Patient not found','Попробуйте имя, фамилию или идентификатор.':'Try a name, surname or identifier.',
    'Ничего не найдено':'Nothing found','Измените запрос, период или статус последнего прохождения.':'Change the query, period or the last passage status.',
    'Войдите под аккаунтом с ролью врача.':'Sign in with a doctor account.',
    'Пациенты появятся после регистрации в приложении.':'Patients appear after registration in the app.',
    'Данные о прохождениях не загружены.':'Passage data is not loaded.','Пока нет пациентов с прохождениями.':'No patients with passages yet.',
    'Почта не указана':'Email not specified','Опрос без названия':'Untitled survey','Прохождений нет':'No passages',
    'Обновить':'Refresh','К пациентам →':'Patients →','Все пациенты →':'All patients →','Мои опросы →':'My surveys →',

    /* Скрытые пациенты (v223) */
    'Скрытые':'Hidden','СКРЫТЫЕ':'HIDDEN','Скрытые пациенты':'Hidden patients','Скрыть':'Hide',
    'Показать пароль':'Show password','Скрыть пароль':'Hide password',
    'Скрыть пациента':'Hide patient','Скрыть пациента из списков и статистики':'Hide the patient from lists and statistics',
    'Вернуть в список':'Restore to list','Вернуть пациента в список пациентов':'Return the patient to the patient list',
    'Скрыт:':'Hidden:','Пациент без имени':'Patient without a name','Пациент скрыт. Вернуть можно в разделе «Скрытые».':'Patient hidden. You can restore them in “Hidden”.',
    'Пациент снова в списке пациентов.':'The patient is back in the patient list.',
    'Скрытых пациентов нет':'No hidden patients',
    'Скрыть пациента можно кнопкой «Скрыть» в списке пациентов.':'You can hide a patient with the “Hide” button in the patient list.',
    'Загружаем скрытых пациентов…':'Loading hidden patients…',
    'Скрытые пациенты загружаются из базы HealthDiary после входа.':'Hidden patients load from the HealthDiary database after signing in.',
    'Пациенты, которых вы убрали из своих списков. Ответы и данные остались в системе — пациента можно вернуть.':'Patients you removed from your lists. Their answers and data stay in the system — you can restore a patient at any time.',
    'Эти пациенты скрыты из ваших списков и статистики. Ответы и данные остались в системе — пациента можно вернуть в любой момент.':'These patients are hidden from your lists and statistics. Their answers and data stay in the system — you can restore a patient at any time.',
    'Сервер недоступен — действие не сохранено':'The server is unavailable — the action was not saved',
    'Нет доступа: управлять пациентами может только врач кабинета':'No access: only a cabinet doctor can manage patients',
    'Сессия истекла, войдите заново':'The session has expired, sign in again',
    'Проверьте соединение и нажмите «Повторить».':'Check the connection and press "Retry".',
    'Сервер не нашёл раздел — обновите страницу.':'The server did not find the section — reload the page.',
    'Не удалось выполнить действие':'The action failed','Повторить':'Retry',

    /* «История» (v225): удалённые пациенты и лента событий кабинета.
       Экран «Скрытые» из интерфейса убран, словарь оставлен выше. */
    'ЛЕНТА КАБИНЕТА':'CABINET FEED','События':'Events',
    'Добавления и удаления пациентов, заметки и завершённые опросы — последние 50 событий, новые сверху.':'Additions and removals of patients, notes and completed surveys — the latest 50 events, newest first.',
    'УБРАНЫ ИЗ КАБИНЕТА':'REMOVED FROM THE CABINET','Удалённые пациенты':'Removed patients',
    'Эти пациенты убраны из «Моих пациентов». Прохождения, ответы и заметки сохранены: «Вернуть» снова добавит пациента в список и в статистику.':'These patients were removed from “My patients”. Their passages, answers and notes are kept: “Restore” puts the patient back into the list and the statistics.',
    'Загружаем события…':'Loading events…','Загружаем удалённых пациентов…':'Loading removed patients…',
    'События кабинета загружаются из базы HealthDiary после входа.':'Cabinet events load from the HealthDiary database after signing in.',
    'Удалённые пациенты загружаются из базы HealthDiary после входа.':'Removed patients load from the HealthDiary database after signing in.',
    'Удалённых пациентов нет':'No removed patients',
    'Удалить пациента можно кнопкой «Удалить из пациентов» в «Моих пациентах».':'You can delete a patient with the “Delete from patients” button in “My patients”.',
    'Событий пока нет':'No events yet',
    'Здесь появятся добавления и удаления пациентов, заметки и завершённые опросы.':'Additions and removals of patients, notes and completed surveys will appear here.',
    'Вернуть пациента':'Restore patient','Вернуть пациента в «Мои пациенты»':'Restore the patient to “My patients”',
    'Добавление в «Мои пациенты»':'Added to “My patients”','Удаление из «Моих пациентов»':'Removed from “My patients”',
    'Восстановление в «Моих пациентах»':'Restored to “My patients”',
    'Новая заметка':'New note','Опрос завершён':'Survey completed',
    'Сегодня':'Today','Вчера':'Yesterday','Дата неизвестна':'Date unknown',

    /* Профиль аналитика */
    'ПРОФИЛЬ':'PROFILE','Данные аналитика':'Analyst details',
    'Имя не указано':'Name not specified','Добавьте специализацию и должность':'Add your specialty and position',
    'Личные данные':'Personal details','Как к вам обращаться в кабинете.':'How the cabinet addresses you.',
    'Клиника':'Clinic','Где вы принимаете и кем работаете.':'Where you see patients and what you do.',
    'Контакты':'Contacts',
    'О себе':'About','Коротко о практике и специализации.':'A short note about your practice and specialty.',
    'Имя':'First name','Фамилия':'Last name','Специализация':'Specialty','Должность':'Position',
    'Клиника или место работы':'Clinic or workplace','Город':'City','Рабочая почта':'Work email','Телефон':'Phone',
    'Например, Анна':'For example, Anna','Например, Петрова':'For example, Petrova','Например, врач-кардиолог':'For example, cardiologist',
    'Например, заведующий отделением':'For example, head of department','Например, городская клиника №1':'For example, City Clinic No. 1',
    'Например, Москва':'For example, Moscow','Коротко о практике и специализации':'A short note about your practice and specialty',
    'Загрузить фото':'Upload photo','Сохранить профиль':'Save profile',
    'Проверяем сохранение на сервере…':'Checking the server copy…','Сохранено на сервере':'Saved on the server',
    'Сохранено локально, ждёт синхронизации':'Saved locally, waiting to sync',
    'Сервер недоступен — профиль сохранится на устройстве':'Server unavailable — the profile will be saved on this device',
    'Профиль ещё не сохранён на сервере':'The profile is not saved on the server yet',
    'Профиль сохранён в базе HealthDiary — виден с любого устройства':'The profile is stored in the HealthDiary database — visible from any device',
    'Последняя версия на этом устройстве: отправим на сервер, когда появится связь':'The latest version is on this device: it will go to the server once there is a connection',
    'Сервер недоступен. Заполните профиль — он сохранится на устройстве и уйдёт позже':'The server is unavailable. Fill in the profile — it is saved on the device and sent later',
    'Заполните профиль и нажмите «Сохранить профиль»':'Fill in the profile and press "Save profile"',

    /* Настройки */
    'УВЕДОМЛЕНИЯ':'NOTIFICATIONS','Оповещения кабинета':'Cabinet notifications',
    'Новые прохождения':'New passages','Подсказка, когда пациент завершил опрос.':'A hint when a patient finishes a survey.',
    'Незавершённые опросы':'Unfinished surveys','Напоминание вернуться к пациентам, которые не закончили опрос.':'A reminder to return to patients who have not finished a survey.',
    'Сводка за неделю':'Weekly summary','Короткий итог по кабинету раз в неделю.':'A short cabinet summary once a week.',
    'Это переключатели интерфейса: серверных уведомлений пока нет, значения хранятся в этом браузере.':'These are interface switches: there are no server notifications yet, the values live in this browser.',
    'ОФОРМЛЕНИЕ':'APPEARANCE','Тема и язык':'Theme and language','Тема':'Theme','Светлая':'Light','Тёмная':'Dark',
    'Язык интерфейса':'Interface language','Русский':'Russian',
    'Размер текста':'Text size','Обычный':'Normal','Крупный':'Large','Очень крупный':'Very large',
    'Тема, язык и размер текста применяются сразу и сохраняются в этом браузере. Язык меняет интерфейс кабинета; названия опросов и данные пациентов остаются такими, как в базе.':'Theme, language and text size apply immediately and are stored in this browser. The language changes the cabinet interface; survey names and patient data stay as they are in the database.',
    'Тема и язык применяются сразу и сохраняются в этом браузере. Язык меняет интерфейс кабинета; названия опросов и данные пациентов остаются такими, как в базе.':'Theme and language apply immediately and are stored in this browser. The language changes the cabinet interface; survey names and patient data stay as they are in the database.',
    'АККАУНТ':'ACCOUNT','Сессия и роль':'Session and role','Роль':'Role',
    'Настройка включена':'Setting enabled','Настройка выключена':'Setting disabled','Настройка сохранена':'Setting saved',
    'Тёмная тема включена':'Dark theme on','Светлая тема включена':'Light theme on',
    'Интерфейс переключён на английский':'Interface switched to English','Интерфейс переключён на русский':'Interface switched to Russian',

    /* Кабинет архитектора (v220): заголовки и подписи каркаса dashboard.html.
       Названия опросов, документы и данные профиля не переводятся. */
    'РАБОЧЕЕ ПРОСТРАНСТВО':'WORKSPACE','ПРОФИЛЬ АРХИТЕКТОРА':'ARCHITECT PROFILE','БИБЛИОТЕКА':'LIBRARY',
    'БАЗА ЗНАНИЙ':'KNOWLEDGE BASE','Профиль архитектора':'Architect profile',
    'Архитектор опросов':'Survey architect','Проектирование опросов':'Survey design',
    'Создавайте, настраивайте и отслеживайте использование опросов.':'Create, tune and track the use of your surveys.',
    'Имя, специализация, место работы и контакты — то, что видно в кабинете.':'Name, specialty, workplace and contacts — what the cabinet shows.',
    'Значения по умолчанию для опросов, оформление и аккаунт архитектора.':'Survey defaults, appearance and the architect account.',
    'Создать опрос':'Create survey','Профиль':'Profile','Всего опросов':'Total surveys','Опубликовано':'Published',
    'Вопросов создано':'Questions created','в рабочем пространстве':'in the workspace','доступны пациентам':'available to patients',
    'во всех опросах':'across all surveys','Созданные опросы':'Created surveys','Пока нет созданных опросов':'No surveys yet',
    'Опубликованные':'Published','Создайте первый опрос':'Create your first survey',
    'Начните с названия и категории, затем добавьте вопросы и настройте переходы.':'Start with a title and a category, then add questions and set up the transitions.',
    'Документы по методологиям опросов':'Survey methodology documents','Методики, привязанные к опросам':'Methodologies linked to surveys',
    'Это база знаний по методикам опросов. Документ привязывается к одному опросу, проходит проверку прав и участвует в ответах только после подтверждения администратором.':'This is the knowledge base of survey methodologies. A document is linked to one survey, goes through a rights check and only takes part in answers after an administrator confirms it.',
    'Добавить документ':'Add a document','Поиск по документам':'Search documents',
    'Данные архитектора':'Architect details','Где вы работаете и кем.':'Where you work and what you do.',
    'Коротко о вашей специализации и опыте.':'A short note about your specialty and experience.',
    'Коротко о вашей специализации и опыте':'A short note about your specialty and experience',
    'Например, методолог медицинских опросов':'For example, medical survey methodologist',
    'Например, руководитель исследования':'For example, research lead','Например, научный центр':'For example, research centre',
    'Тема, язык и размер текста применяются сразу и сохраняются в этом браузере. Язык переводит заголовки и подписи кабинета архитектора; названия опросов, документы и данные профиля остаются такими, как заданы.':'Theme, language and text size apply immediately and are stored in this browser. The language translates the headings and labels of the architect cabinet; survey names, documents and profile data stay as they are.',
    /* v227: настройки архитектора — значения по умолчанию для новых опросов
       вместо уведомлений про пациентов. */
    'НОВЫЙ ОПРОС':'NEW SURVEY','Значения по умолчанию':'Default values',
    'Доступ по умолчанию':'Default access','Периодичность по умолчанию':'Default frequency',
    'Тип респондента по умолчанию':'Default respondent',
    'Ежедневно':'Daily','Еженедельно':'Weekly','Ежемесячно':'Monthly',
    'Эти значения подставляются на экране «Создать опрос» для каждого нового опроса: уровень доступа, периодичность и то, кто заполняет опрос. Сохраняются в этом браузере.':'These values are filled in on the “Create survey” screen for every new survey: the access level, the frequency and who fills it in. They are stored in this browser.',
    'КОНСТРУКТОР':'BUILDER','Холст и черновики':'Canvas and drafts',
    'Автосохранение черновика':'Draft autosave',
    'Конструктор держит копию опроса в этом браузере: после случайной перезагрузки работу можно восстановить.':'The builder keeps a copy of the survey in this browser: after an accidental reload the work can be restored.',
    'Сетка холста':'Canvas grid',
    'Точечная сетка на рабочем поле конструктора помогает выравнивать вопросы.':'The dotted grid on the builder canvas helps align questions.',
    'Показывать подсказки в конструкторе':'Show hints in the builder',
    'Плашка с расшифровкой связей под холстом конструктора.':'The legend that explains connections under the builder canvas.',
    'Применяется к конструктору опроса при следующем открытии: сетка и подсказки видны сразу, автосохранение работает при каждом выходе с холста. Значения хранятся в этом браузере.':'Applies to the survey builder the next time it opens: the grid and the hints appear immediately, autosave runs each time you leave the canvas. The values are stored in this browser.',
    'Значение по умолчанию сохранено':'Default value saved',
    '«Настройки» — значения по умолчанию для новых опросов, тема, язык и аккаунт.':'“Settings” — defaults for new surveys, theme, language and the account.',
    'Что можно загрузить':'What can be uploaded',
    'Загружаем список форматов…':'Loading the format list…',
    'Форматы и размеры файлов, которые принимает база знаний.':'Formats and file sizes the knowledge base accepts.',
    'Лимиты':'Limits',
    'После загрузки документ проверяет администратор. В ответах он участвует только после одобрения.':'An administrator reviews the document after upload. It takes part in answers only once approved.',
    'Подойдёт PDF с текстом, который можно выделить. Скан или фото страницы не распознаётся: приложите PDF с текстом или DOCX.':'Use a PDF with selectable text. A scan or photo of a page is not recognised: upload a PDF with text or a DOCX.',
    'Word 2007 и новее. Старый формат .doc не подойдёт.':'Word 2007 or newer. The old .doc format is not supported.',
    'Простой текст. Файл в старой кодировке может не прочитаться: пересохраните его в UTF-8.':'Plain text. A file in an old encoding may not be readable: save it as UTF-8.',
    'Простой текст. Заголовки в файле станут разделами документа.':'Plain text. Headings in the file become sections of the document.',
    'Список форматов не загрузился. Перезагрузите страницу или попробуйте позже.':'The format list did not load. Reload the page or try again later.',
    'Документ привязывается к одному опросу и хранится в базе знаний. В ответах он участвует только после проверки администратором.':'A document is linked to one survey and stored in the knowledge base. It takes part in answers only after an administrator reviews it.',
    'Загрузите PDF с текстом, DOCX или TXT/MD — документ разберётся по разделам и страницам. Потом его проверит администратор: в ответах он участвует только после одобрения.':'Upload a PDF with text, a DOCX or a TXT/MD file — the document is split into sections and pages. An administrator then reviews it: it takes part in answers only once approved.',
    'Если PDF — это скан без текста, файл не распознаётся: приложите PDF с текстом или DOCX.':'If the PDF is a scan without text, the file is not recognised: upload a PDF with text or a DOCX.',
    'Документ сохранён, но в ответах он участвует только после подтверждения прав.':'The document is saved, but it takes part in answers only after its rights are confirmed.',
    'Нужен вход в серверную учётную запись':'A server account is required',
    'Документы хранятся на сервере: войдите, чтобы увидеть загруженные файлы.':'Documents are stored on the server: sign in to see the uploaded files.',
    'Загружаем документы из базы…':'Loading documents from the database…',
    'например: усталость после нагрузки':'for example: fatigue after exertion',
    'К опросу пока не привязан ни один документ':'No document is linked to the survey yet',
    'Документов нет':'No documents','Отправить документ на проверку':'Submit a document for review',
    'Название документа':'Document title','Файл':'File','Отправить':'Submit','Документ':'Document',

    /* Экран «Инструкция» (v226): пункт меню и справка о платформе. */
    'Инструкция':'Instructions','СПРАВКА':'GUIDE','Инструкция по платформе':'Platform guide',
    'Как устроена платформа и как создавать опросы.':'How the platform works and how to create surveys.',
    'Что такое HealthDiary':'What is HealthDiary',
    'Платформа для опросов о самочувствии и здоровье.':'A platform for surveys about wellbeing and health.',
    'HealthDiary помогает собрать опрос, передать его пациенту и посмотреть, как на него отвечают.':'HealthDiary helps you build a survey, hand it to a patient and see how they answer.',
    'Три роли платформы':'Three platform roles','Каждый участник делает свою часть.':'Each participant does their part.',
    'Архитектор — создаёт и публикует опросы. Это ваша роль.':'Architect — creates and publishes surveys. This is your role.',
    'Врач — назначает опросы пациентам и смотрит результаты.':'Doctor — assigns surveys to patients and reviews results.',
    'Пациент — проходит опросы в мобильном приложении.':'Patient — completes surveys in the mobile app.',
    'Создание опроса по шагам':'Creating a survey step by step',
    'От названия до публикации — шесть шагов.':'From the title to publication — six steps.',
    'Нажмите «Создать опрос» в левом меню.':'Press “Create survey” in the left menu.',
    'Укажите название и категорию опроса.':'Set the survey title and category.',
    'Добавьте разделы, а внутри них — вопросы.':'Add sections, and questions inside them.',
    'Для каждого вопроса укажите варианты ответа.':'For each question, set the answer options.',
    'Настройте переходы между вопросами, если нужно.':'Set up the transitions between questions if needed.',
    'Опубликуйте опрос или оставьте его черновиком.':'Publish the survey or keep it as a draft.',
    'Доступ и назначение пациенту':'Access and assigning to a patient',
    'Опубликованный опрос бывает публичным (доступен всем) или закрытым — тогда его назначает врач конкретному пациенту.':'A published survey is either public (open to everyone) or private — then a doctor assigns it to a specific patient.',
    'Назначение делает врач в своём кабинете: выбирает пациента и опрос.':'The doctor assigns it in their cabinet: they pick a patient and a survey.',
    'Как смотреть аналитику':'How to view analytics',
    'В «Моих опросах» нажмите на карточку опубликованного опроса — откроется экран с числом прохождений, пациентов и ответами.':'In “My surveys”, open a published survey card — a screen with the number of passages, patients and answers appears.',
    'Где что находится':'Where things are',
    '«Мои опросы» — список опросов и база знаний.':'“My surveys” — the survey list and the knowledge base.',
    '«Создать опрос» — запускает конструктор нового опроса.':'“Create survey” — starts the builder for a new survey.',
    '«База знаний» — документы по методологиям опросов, внизу «Моих опросов».':'“Knowledge base” — survey methodology documents, at the bottom of “My surveys”.',
    '«Настройки» — тема, язык, размер текста и аккаунт.':'“Settings” — theme, language, text size and account.',

    /* v241: инструкция стала подробнее — снимки экранов с маркерами, блоки
       «Создать опрос», «Расписание», «Мои опросы», «Конструктор», «Публикация»
       и FAQ-аккордеон. Ключ — ровно текст из dashboard.html; подписи кнопок
       на самих снимках остаются русскими. */
    'Ниже — экраны платформы с номерами на тех местах, куда нужно нажимать. Снимки сделаны в русском интерфейсе, поэтому подписи и кнопки на них русские.':'Below are platform screens with numbers exactly where you need to press. The screenshots are taken in the Russian interface, so their labels and buttons are in Russian.',
    'Экран «Создать опрос»':'The “Create survey” screen',
    'Поля, доступ и расписание нового опроса.':'Fields, access and the schedule of a new survey.',
    'Слева — три шага формы, в центре — поля, справа — доступ и иконка. Обязательное поле только одно — название: остальное можно заполнить позже.':'Three steps on the left, the fields in the middle, access and the icon on the right. Only the title is required; everything else can be filled in later.',
    'Экран «Создать опрос»: название, категория, периодичность, кто заполняет, и блок доступа':'The “Create survey” screen: title, category, periodicity, respondent and the access block',
    '1 — название; 2 — категория; 3 — периодичность; 4 — кто заполняет; 5 — доступ.':'1 — title; 2 — category; 3 — periodicity; 4 — respondent; 5 — access.',
    'Нажмите на снимок, чтобы открыть его в полном размере.':'Select a screenshot to open it at full size.',
    'Что ещё есть на экране':'What else is on the screen',
    '«Описание» и «Инструкция для пользователя» — текст, который увидит пациент.':'“Description” and “User instructions” — the text the patient sees.',
    '«Разделы» — можно добавить сразу или позже в конструкторе.':'“Sections” — add them now or later in the builder.',
    '«Импорт вопросов» — текст, CSV или JSON: вопросы и варианты ответов разберутся автоматически.':'“Question import” — text, CSV or JSON: questions and answer options are parsed automatically.',
    '«Метаданные» — автор, источник, язык и теги; помогают описать методику и найти опрос.':'“Metadata” — author, source, language and tags; they describe the methodology and help find the survey.',
    '«Перейти к конструктору» — сохраняет данные и открывает холст с вопросами.':'“Go to the builder” — saves the data and opens the canvas with questions.',
    'Расписание опроса':'Survey schedule',
    'Как часто пациент видит опрос.':'How often the patient sees the survey.',
    'Окно «Периодичность опроса»: ежедневно, еженедельно, ежемесячно, несколько раз в день и время отправки':'The “Survey periodicity” dialog: daily, weekly, monthly, several times a day, and the sending time',
    'Окно «Периодичность опроса»':'The “Survey periodicity” dialog',
    '1 — режим; 2 — время отправки; 3 — «Сохранить расписание».':'1 — mode; 2 — sending time; 3 — “Save schedule”.',
    'Ежедневно — каждый день в одно время. Еженедельно — выбранные дни недели. Ежемесячно — выбранное число. «Несколько раз в день» — до шести напоминаний. Время в окне — московское.':'Daily — every day at one time. Weekly — the selected weekdays. Monthly — the selected day of the month. “Several times a day” — up to six reminders. The time in the dialog is Moscow time.',
    'Расписание можно поменять позже: в конструкторе нажмите «Данные опроса» и выберите новую периодичность.':'The schedule can be changed later: in the builder press “Survey data” and choose a new periodicity.',
    'Мои опросы: карточки и кнопки':'My surveys: cards and buttons',
    'Список опросов, статусы и быстрые действия.':'The survey list, statuses and quick actions.',
    'Экран «Мои опросы»: сводка, фильтры, карточки опросов и кнопки действий':'The “My surveys” screen: summary, filters, survey cards and action buttons',
    'Экран «Мои опросы»':'The “My surveys” screen',
    '1 — фильтры; 2 — карточка опроса; 3 — «Открыть»; 4 — публикация и пауза.':'1 — filters; 2 — a survey card; 3 — “Open”; 4 — publish and pause.',
    'Сверху — счётчики: всего опросов, опубликовано, вопросов создано. Ниже — карточки: категория, статус, название, описание, число вопросов и разделов, дата.':'Counters on top: total surveys, published, questions created. Below are cards: category, status, title, description, number of questions and sections, and the date.',
    '«Открыть» — открыть опрос в конструкторе.':'“Open” — edit the survey in the builder.',
    '«Опубликовать» / «Поставить на паузу» — сменить статус. Перед публикацией проверяется подсчёт баллов.':'“Publish” / “Pause” — change the status. Before publishing, the scoring setup is checked.',
    '«Экспорт JSON» — скачать файл опроса для резервной копии.':'“Export JSON” — download the survey file as a backup.',
    '«Удалить» — убрать опрос из списка; в демонстрационном режиме отменить нельзя.':'“Delete” — remove the survey from the list; in demo mode it cannot be undone.',
    '«Все» и «Опубликованные» — фильтр по статусу.':'“All” and “Published” — a status filter.',
    'Ниже списка — «База знаний»: документы по методикам, привязанные к опросам. Документ участвует в ответах после проверки администратором.':'Below the list is the “Knowledge base”: methodology documents linked to surveys. A document takes part in answers after an administrator reviews it.',
    'Набор кнопок зависит от режима: при работе через сервер на карточке появляются «Версии», «Код доступа», «Создать копию», «Скачать JSON» и «Удалить» (в архив).':'The set of buttons depends on the mode: with the server, the card also shows “Versions”, “Access code”, “Create a copy”, “Download JSON” and “Delete” (to the archive).',
    'Конструктор: три панели':'The builder: three panels',
    'Слева — структура, в центре — холст, справа — настройки выбранного вопроса.':'The structure is on the left, the canvas in the middle and the selected question settings on the right.',
    'Конструктор опроса: панель структуры, холст с вопросами и стрелками, панель свойств вопроса':'The survey builder: structure panel, canvas with questions and arrows, question properties panel',
    'Конструктор опроса':'Survey builder',
    '1 — панель структуры; 2 — холст; 3 — свойства вопроса; 4 — «Опубликовать».':'1 — structure panel; 2 — canvas; 3 — question properties; 4 — “Publish”.',
    'Слева: разделы и вопросы, «Импорт», «Данные опроса» и доступ. В центре: карточки вопросов и стрелки переходов. Справа: тип вопроса, варианты ответа, пояснение и подсчёт баллов.':'Left: sections and questions, “Import”, “Survey data” and access. Centre: question cards and transition arrows. Right: question type, answer options, explanation and scoring.',
    'Связь рисуется перетаскиванием: от правого края вопроса или от конкретного варианта ответа — к другому вопросу. Лишнюю связь убирают кликом по стрелке.':'A connection is drawn by dragging from the right edge of a question or from a specific answer option to another question. Click an arrow to remove an extra connection.',
    'Черновик сохраняется кнопкой «Сохранить» и автоматически — копия в браузере, если в настройках включено «Автосохранение черновика».':'The draft is saved with “Save” and automatically — a copy in the browser, if “Draft autosave” is on in the settings.',
    'В шапке: «Отменить», «Последовательно», «Предпросмотр», «Полный экран», «Сохранить» и «Опубликовать». Масштаб — кнопками «−» и «+», «⌗» подгоняет схему.':'The header has “Undo”, “Sequential”, “Preview”, “Full screen”, “Save” and “Publish”. Zoom with “−” and “+”; “⌗” fits the scheme.',
    'Публикация':'Publishing',
    'От черновика до опроса, который проходит пациент.':'From a draft to a survey the patient completes.',
    'Окно «Настройки доступа»: публичный или закрытый опрос и кнопка «Опубликовать опрос»':'The “Access settings” dialog: public or closed survey and the “Publish survey” button',
    'Окно «Настройки доступа»':'The “Access settings” dialog',
    '1 — публичный или закрытый; 2 — «Опубликовать опрос».':'1 — public or closed; 2 — “Publish survey”.',
    'Заполните название и добавьте хотя бы один вопрос.':'Fill in the title and add at least one question.',
    'Настройте подсчёт баллов, если он нужен: без корректной настройки публикация не начнётся.':'Set up scoring if you need it: publishing does not start without a valid setup.',
    'Нажмите «Опубликовать» в шапке конструктора.':'Press “Publish” in the builder header.',
    'Выберите доступ: публичный — виден всем в поиске; закрытый — только по коду доступа.':'Choose access: public — visible to everyone in search; closed — only by access code.',
    'Нажмите «Опубликовать опрос». Опрос появится в «Моих опросах» со статусом «Опубликован».':'Press “Publish survey”. The survey appears in “My surveys” with the “Published” status.',
    'После публикации опрос проходит пациент по расписанию. Изменения сохраняются в черновик; в серверном кабинете они становятся новой версией только после повторной публикации.':'After publishing, the patient completes the survey on schedule. Changes go to the draft; in the server cabinet they become a new version only after you publish again.',
    'Экран «Аналитика использования» показывает пациентов, прохождения, завершённые, последнюю активность, график и последние ответы. Он работает при серверной сессии; в демонстрационном режиме ответы не собираются.':'The “Usage analytics” screen shows patients, passages, completed ones, last activity, a chart and the latest answers. It needs a server session; in demo mode answers are not collected.',
    'Частые вопросы':'Frequently asked questions',
    'Коротко о том, что спрашивают первым делом.':'Brief answers to what people ask first.',
    'Чем закрытый опрос отличается от публичного?':'How is a closed survey different from a public one?',
    'Публичный опрос виден всем в поиске — пациенты могут добавить его сами. Закрытый виден только по коду доступа: код выдаёт автор, и опрос появляется у того, кто его ввёл. Тип выбирается при создании и в окне «Настройки доступа» перед публикацией.':'A public survey is visible to everyone in search — patients can add it themselves. A closed survey is visible only by access code: the author issues the code, and the survey appears for whoever enters it. The type is chosen when creating the survey and in the “Access settings” dialog before publishing.',
    'Можно ли изменить опрос после публикации?':'Can a survey be changed after publishing?',
    'Да. В демонстрационном режиме правки сохраняются сразу. При работе через сервер опубликованная версия продолжает работать, а изменения уходят в черновик: пациенты увидят их только после публикации новой версии.':'Yes. In demo mode edits are saved immediately. With the server, the published version keeps working while changes go to the draft: patients see them only after the new version is published.',
    'Куда пропадают стрелки и переходы?':'Where do the arrows and transitions go?',
    'Стрелка — это связь между вопросами. Если удалить вопрос-источник или вопрос-цель, связь отбрасывается при сохранении и загрузке черновика. Проведите её заново: потяните от правого края вопроса или от нужного варианта ответа к другому вопросу.':'An arrow is a connection between questions. If the source or target question is deleted, the connection is dropped when the draft is saved and loaded. Draw it again: drag from the right edge of a question or from the needed answer option to another question.',
    'Как назначить опрос пациенту и что увидит пациент?':'How do I assign a survey to a patient, and what will the patient see?',
    'Назначение делает врач в кабинете аналитика: «Пациенты» → карточка пациента → «Назначить опрос» → выбрать опрос и подтвердить. Пациент увидит его в мобильном приложении и пройдёт по расписанию. Архитектор опросы не назначает — это роль врача.':'A doctor assigns it in the analyst cabinet: “Patients” → patient card → “Assign a survey” → choose the survey and confirm. The patient sees it in the mobile app and completes it on schedule. The architect does not assign surveys — that is the doctor’s role.',
    'Можно ли вернуть удалённый опрос?':'Can a deleted survey be restored?',
    'В демонстрационном режиме удаление необратимо: корзины нет, подтверждение предупреждает об этом. При работе через сервер опрос уходит в архив: из списка исчезает, но начатые прохождения и результаты сохраняются. Надёжнее заранее скачать JSON: его можно загрузить через «Импорт», вопросы и переходы восстановятся.':'In demo mode deletion is irreversible: there is no bin and the confirmation warns about it. With the server, the survey moves to the archive: it leaves the list, but started passages and results are kept. It is safer to download the JSON in advance: import it back and the questions and transitions are restored.',
    'Как работает расписание (ежедневно/еженедельно/ежемесячно)?':'How does the schedule work (daily/weekly/monthly)?',
    'Режим задаёт, как часто пациент получает опрос: ежедневно — каждый день, еженедельно — выбранные дни недели, ежемесячно — выбранное число, «несколько раз в день» — до шести напоминаний. Время указывается московское. Расписание меняется в конструкторе: «Данные опроса» → «Периодичность».':'The mode sets how often the patient gets the survey: daily — every day, weekly — selected weekdays, monthly — the selected day of the month, “several times a day” — up to six reminders. The time is Moscow time. Change the schedule in the builder: “Survey data” → “Periodicity”.',
    'Что видит врач в кабинете аналитика?':'What does a doctor see in the analyst cabinet?',
    'Своих пациентов, их прохождения, результаты и динамику, историю событий и заметки. В карточке пациента врач назначает опросы, видит статусы «завершён», «в процессе», «частично», «просрочен», график ответов по прохождениям и ответы по датам.':'Their patients, their passages, results and dynamics, the event history and notes. In the patient card the doctor assigns surveys and sees the “completed”, “in progress”, “partial” and “overdue” statuses, a chart of answers per passage and the answers by date.',
    'Где посмотреть ответы и статистику?':'Where can I see answers and statistics?',
    'В «Моих опросах» откройте опубликованный опрос — появится «Аналитика использования»: пациенты, прохождения, завершённые, последняя активность, график и последние ответы. Экран работает при серверной сессии; в демонстрационном режиме ответы не собираются.':'In “My surveys” open a published survey — “Usage analytics” appears: patients, passages, completed ones, last activity, a chart and the latest answers. The screen needs a server session; in demo mode answers are not collected.',
    'Что делать, если опрос не сохранился?':'What if the survey was not saved?',
    'Проверьте название — это обязательное поле. Конструктор хранит копию в этом браузере, если включено «Настройки → Автосохранение черновика»: после перезагрузки работу можно восстановить. Если браузер не даёт сохранить, обычно переполнено или заблокировано хранилище — скачайте JSON и повторите в другом браузере.':'Check the title — it is required. The builder keeps a copy in this browser if “Settings → Draft autosave” is on: after a reload the work can be restored. If the browser refuses to save, the storage is usually full or blocked — download the JSON and try in another browser.',
    'Как скопировать опрос?':'How do I copy a survey?',
    'При работе через сервер на карточке есть «Создать копию» — появится отдельный опрос с тем же содержимым. В демонстрационном режиме копии нет: скачайте JSON и загрузите его через «Импорт» в новом опросе — вопросы и переходы восстановятся, расположение на холсте разложится автоматически.':'With the server, the card has “Create a copy” — a separate survey with the same content appears. Demo mode has no copy: download the JSON and load it through “Import” in a new survey — questions and transitions are restored and the canvas layout is arranged automatically.',
    'Можно ли экспортировать опрос?':'Can a survey be exported?',
    'Да. «Экспорт JSON» (или «Скачать JSON» на серверной карточке) сохраняет файл healthdiary-survey версии 1: название, разделы, вопросы, варианты и переходы. Его можно хранить как резервную копию и загрузить обратно через «Импорт».':'Yes. “Export JSON” (or “Download JSON” on a server card) saves a healthdiary-survey version 1 file: title, sections, questions, options and transitions. Keep it as a backup and load it back through “Import”.',
    'Безопасно ли хранить данные пациентов?':'Is it safe to store patient data?',
    'Платформа разделяет роли: архитектор видит свои опросы, врач — только своих пациентов. В демонстрационном режиме данные лежат в хранилище этого браузера, поэтому не работайте с реальными пациентами на чужом или общем компьютере. При серверной работе данные пациентов и заметки хранятся на сервере; не вносите лишние персональные данные в название и описание опроса.':'The platform separates roles: the architect sees their surveys, the doctor only their patients. In demo mode data lives in this browser’s storage, so do not work with real patients on a shared or someone else’s computer. With the server, patient data and notes are stored on the server; do not put extra personal data into the survey title and description.',
    '«Настройки» — значения по умолчанию для новых опросов, тема, язык и аккаунт.':'“Settings” — defaults for new surveys, theme, language and the account.',

    /* v228: «Инструкция» кабинета аналитика — справка для врача. */
    'Как работать в кабинете аналитика: пациенты, опросы, история, статусы и уведомления.':'How to work in the analyst cabinet: patients, surveys, history, statuses and notifications.',
    'Что такое кабинет аналитика':'What the analyst cabinet is',
    'Рабочее место врача на платформе HealthDiary.':'The doctor’s workplace on the HealthDiary platform.',
    'Кабинет аналитика — это рабочее место врача. Здесь собраны ваши пациенты, их прохождения опросов и общая картина наблюдения. Пациент проходит опросы в мобильном приложении, а вы видите результаты, динамику и напоминания в одном месте.':'The analyst cabinet is the doctor’s workplace. It gathers your patients, their survey passages and the overall picture of their monitoring. A patient fills in surveys in the mobile app, while you see results, dynamics and reminders in one place.',
    'Разделы кабинета: «Главная» — сводка, новости и график завершённых прохождений; «Пациенты» — список ваших пациентов с поиском и фильтрами; «История» — лента событий и удалённые пациенты; «Мои опросы» — библиотека; «Настройки» — оформление и аккаунт.':'Cabinet sections: “Home” — summary, news and a chart of completed passages; “Patients” — your patient list with search and filters; “History” — the event feed and removed patients; “My surveys” — the library; “Settings” — appearance and the account.',
    'Как добавить пациента':'How to add a patient',
    'Из общего списка платформы — в свой кабинет.':'From the platform-wide list into your cabinet.',
    'Откройте «Пациенты» и нажмите «Добавить пациента».':'Open “Patients” and press “Add a patient”.',
    'Найдите человека по имени, фамилии или почте в общем списке.':'Find the person by name, surname or email in the common list.',
    'Нажмите «Добавить» — пациент появится в «Моих пациентах» и в счётчиках кабинета.':'Press “Add” — the patient appears in “My patients” and in the cabinet counters.',
    'Добавлять можно только тех, кто уже зарегистрирован в приложении. Удалить пациента из списка можно кнопкой «Удалить из пациентов»: данные при этом сохраняются, вернуть его можно в «Истории».':'You can add only people who have registered in the app. A patient can be deleted with the “Delete from patients” button: the data is kept and the patient can be restored in “History”.',
    'Как назначить опрос':'How to assign a survey',
    'Пациент увидит его в приложении по расписанию опроса.':'The patient sees it in the app according to the survey schedule.',
    'Откройте карточку пациента кликом по строке в списке.':'Open the patient card by selecting a row in the list.',
    'Нажмите «Назначить опрос» и выберите опрос из «Моих опросов» или через поиск.':'Press “Assign a survey” and choose a survey from “My surveys” or through search.',
    'Подтвердите назначение — пациент увидит опрос в приложении и пройдёт его по расписанию.':'Confirm the assignment — the patient sees the survey in the app and completes it on schedule.',
    'Закрытый опрос другого врача открывается кодом доступа, публичный доступен всем. Опросы, которые заполняет врач, можно провести прямо на приёме — кнопкой «Провести опрос» в шапке карточки: она открывает список опросов приёма, а на экране опроса проводит выбранный опрос сразу.':'Another doctor’s closed survey is opened with an access code, while a public one is available to everyone. Surveys a doctor fills in can be run right at the appointment with the “Run survey” button in the card header: it opens the list of visit surveys, and on the survey screen it runs the chosen survey right away.',
    'Шапка карточки: под именем — «Пациент с …», возраст и город (почта врачу не нужна, она осталась только в списке «Мои пациенты»); действия собраны в один ряд — «Назначить опрос», «✦ ИИ-анализ», «Провести опрос». «✦ ИИ-анализ» стоит на основной странице карточки («Сводка» и «Заметки»): он делает общий разбор по всем опросам пациента, а на экране опроса его нет — там «Журнал» и «Провести опрос». «Заметки» живут на вкладке «Заметки», а «Удалить из пациентов» — отдельная иконка урны справа, чтобы её нельзя было нажать случайно.':'Card header: under the name — “Patient since …”, age and city (the doctor does not need the email; it stays in “My patients” only); the actions sit in one row — “Assign a survey”, “✦ AI analysis”, “Run survey”. “✦ AI analysis” belongs to the card’s main page (“Summary” and “Notes”): it gives one review across all the patient’s surveys, and the survey screen does not have it — that one has “Journal” and “Run survey”. “Notes” live on the “Notes” tab, and “Delete from patients” is a separate bin icon on the right so it cannot be hit by accident.',
    'Динамика и история прохождений':'Dynamics and passage history',
    'Всё, что было раньше, остаётся в кабинете.':'Everything that happened before stays in the cabinet.',
    'Карточка пациента → «Опросы»: одна карточка на опрос, внутри — все прохождения и «Динамика» — ответы по датам.':'Patient card → “Surveys”: one card per survey, with every passage inside and “Dynamics” — the answers by date.',
    'Незавершённые и просроченные прохождения остаются в журнале: время начала, статус и число отвеченных вопросов.':'Unfinished and overdue passages stay in the journal: start time, status and the number of answered questions.',
    '«История» → лента событий: добавления, удаления, возвраты, заметки и завершённые опросы, новые сверху.':'“History” → the event feed: additions, removals, restorations, notes and completed surveys, newest first.',
    '«История» → «Удалённые пациенты»: те, кого вы убрали, с кнопкой «Вернуть». Ответы и заметки у них сохранены.':'“History” → “Removed patients”: the people you removed, with a “Restore” button. Their answers and notes are kept.',
    'Ваши записи по пациенту.':'Your own records about a patient.',
    'Заметки ведутся в карточке пациента на вкладке «Заметки»: кнопка «Добавить заметку», текст и, если нужно, дата следующего приёма. Заметки хранятся на сервере в зашифрованном виде и видны только вам — пациент их не видит.':'Notes live in the patient card on the “Notes” tab: the “Add note” button, the text and, if needed, the date of the next appointment. Notes are stored on the server in encrypted form and only you can see them — the patient does not.',
    'Статусы и «требуют наблюдения»':'Statuses and “require monitoring”',
    'Короткие подписи в списке и карточке.':'Short labels in the list and the card.',
    '«Завершён» — пациент закончил опрос, ответы сохранены.':'“Completed” — the patient finished the survey, the answers are saved.',
    '«В процессе» — опрос начат, но ответов пока нет.':'“In progress” — the survey has been started, but there are no answers yet.',
    '«Частично» — опрос начат и заполнен не до конца.':'“Partial” — the survey has been started and is not filled in completely.',
    '«Просрочен» — время прохождения истекло, опрос не закончен.':'“Overdue” — the passage time is over and the survey is not finished.',
    'Пациент требует наблюдения, если его последнее прохождение не завершено или активности не было больше 7 дней.':'A patient requires monitoring when their latest passage is unfinished or there has been no activity for more than 7 days.',
    'Уведомления':'Notifications','Подсказки кабинета и то, что видит только врач.':'Cabinet hints and what only the doctor sees.',
    '«Новые прохождения» — подсказка, когда пациент завершил опрос.':'“New passages” — a hint when a patient finishes a survey.',
    '«Незавершённые опросы» — напоминание вернуться к тем, кто не закончил опрос.':'“Unfinished surveys” — a reminder to return to those who have not finished a survey.',
    '«Сводка за неделю» — короткий итог по кабинету раз в неделю.':'“Weekly summary” — a short cabinet summary once a week.',
    'Переключатели в «Настройках» — это подсказки интерфейса: серверных уведомлений пока нет, значения хранятся в этом браузере. Всё, что «только для врача» — заметки, результаты и лента событий — доступно после входа в кабинет и не показывается пациенту.':'The switches in “Settings” are interface hints: there are no server notifications yet and the values live in this browser. Everything “for the doctor only” — notes, results and the event feed — is available after signing in to the cabinet and is not shown to the patient.',
    'Безопасность данных':'Data security','Что происходит с данными пациентов.':'What happens to patient data.',
    'Кабинет работает только с серверной учётной записью: пациенты и события приходят с сервера после входа.':'The cabinet works with a server account only: patients and events come from the server after signing in.',
    'Имя, фамилия, почта пациента и тексты заметок хранятся на сервере в зашифрованном виде и расшифровываются только на сервере.':'A patient’s first name, surname, email and note texts are stored on the server in encrypted form and are decrypted only on the server.',
    'Удаление пациента не стирает данные: прохождения, ответы и заметки остаются, пациента можно вернуть.':'Removing a patient does not erase the data: passages, answers and notes stay and the patient can be restored.',
    'В браузере хранятся только настройки кабинета и черновик профиля; кнопка «Обновить» перечитывает данные с сервера.':'Only the cabinet settings and the profile draft are stored in the browser; the “Refresh” button re-reads the data from the server.',

    /* v228: главная — KPI, новости и график. */
    'НОВОСТИ КАБИНЕТА':'CABINET NEWS','Новости':'News','Вся история →':'Full history →',
    'Последние события по вашим пациентам: кто добавлен, кто отказался от наблюдения, кто завершил опрос.':'The latest events for your patients: who was added, who left monitoring, who completed a survey.',
    'АНАЛИТИКА':'ANALYTICS','Период графика':'Chart period','Завершённые прохождения':'Completed passages',
    'Сколько прохождений пациенты завершили по дням. Данные — из ленты событий кабинета.':'How many passages patients completed day by day. The data comes from the cabinet event feed.',
    'Прохождение опросов':'Survey completion','доля завершённых':'share completed',
    'Завершено прохождений':'Completed passages',
    'из последних прохождений':'from the latest passages',
    'Новостей пока нет':'No news yet',
    'Здесь появятся добавления и возвраты пациентов, отмены опросов и завершённые прохождения.':'Patient additions and restorations, cancelled surveys and completed passages will appear here.',
    'Новости появятся после входа под аккаунтом врача.':'News appears after signing in as a doctor.',
    'График появится после входа под аккаунтом врача.':'The chart appears after signing in as a doctor.',
    'Загружаем новости…':'Loading news…',
    'За выбранный период завершённых прохождений нет.':'No passages were completed in the selected period.',
    'Событие кабинета':'Cabinet event',

    /* Карточка пациента */
    'Карточка пациента':'Patient card','← Назад':'← Back','← К пациенту':'← To patient','← К опросу':'← To survey',
    '← К журналу':'← To journal','← К динамике':'← To dynamics','Провести опрос':'Run survey','Назначить опрос':'Assign a survey',
    'Заметка':'Note','Заметки':'Notes','Обзор':'Overview','Опросы':'Surveys','Разделы карточки пациента':'Patient card sections',
    'ждёт синхронизации с сервером':'waiting to sync with the server','сохранён на сервере':'saved on the server',
    'Данные пациента':'Patient data','Основное':'Basics','Медицина':'Medical','Не указано':'Not specified',
    'Возраст':'Age','Аллергии':'Allergies','Хронические заболевания':'Chronic conditions','Лекарства':'Medications',
    'Профиль не заполнен: в приложении пациент ещё не внёс данные.':'The profile is empty: the patient has not entered data in the app yet.',
    'Пациент ещё не заполнил профиль в приложении.':'The patient has not filled in the profile in the app yet.',
    'Опрос':'Survey','Опросы пациента':'Patient surveys','Опросов пока нет':'No surveys yet',
    'Назначьте первый опрос: появится по одной карточке на опрос, а все прохождения соберутся внутри.':'Assign the first survey: one card per survey appears, with every passage collected inside.',
    'Один опрос — одна карточка: все прохождения собраны внутри, а не списком по каждому дню.':'One survey — one card: all passages are collected inside instead of one row per day.',
    'назначен врачом':'assigned by you','выбран сам':'chosen by the patient','Назначен врачом':'Assigned by the doctor',
    'Выбран самостоятельно':'Chosen independently',
    'НАБЛЮДЕНИЕ':'OBSERVATION','Последнее прохождение':'Latest passage','Прохождения недоступны':'Passages unavailable',
    'Загружаем прохождения…':'Loading passages…','Пока нет прохождений':'No passages yet',
    'Назначьте опрос — здесь появятся последний результат и очередь внимания по этому пациенту.':'Assign a survey — the latest result and this patient’s attention queue will appear here.',
    'Последнее прохождение не завершено.':'The latest passage is not finished.',
    'Нет активности больше 7 дней — пора назначить опрос.':'No activity for more than 7 days — time to assign a survey.',
    'Требует внимания':'Needs attention','Открыть опрос':'Open survey',

    /* Заметки */
    'ЗАМЕТКИ ВРАЧА':'DOCTOR NOTES','Заметки по пациенту':'Patient notes','Добавить заметку':'Add note',
    'Загружаем заметки…':'Loading notes…','Заметок пока нет':'No notes yet',
    'Добавьте вывод по приёму — заметка сохранится на сервере.':'Add your takeaway from the visit — the note is saved on the server.',
    'Заметка удалена.':'Note deleted.','Вернуть':'Undo','ждёт отправки':'waiting to be sent','Удалить':'Delete',
    'Удалить заметку':'Delete note',
    'Заметки сохраняются на сервере — их видите только вы.':'Notes are stored on the server — only you can see them.',
    'Есть записи, которые ещё не отправлены на сервер: отправим при подключении.':'Some entries have not been sent to the server yet: they will be sent when the connection returns.',
    'Сервер недоступен — показаны записи, сохранённые на устройстве. Новые заметки и удаления отправятся, когда появится связь.':'The server is unavailable — entries saved on this device are shown. New notes and deletions will be sent once there is a connection.',
    'Не удалось загрузить заметки с сервера: показаны сохранённые на устройстве.':'Could not load notes from the server: entries saved on this device are shown.',
    'ЗАМЕТКА ВРАЧА':'DOCTOR NOTE','Новая заметка':'New note','Текст заметки':'Note text',
    'Дата заметки добавится автоматически. Заметка сохранится на сервере и будет видна только вам; без сети она останется на устройстве, пока не появится связь.':'The note date is added automatically. The note is stored on the server and only you can see it; offline it stays on the device until the connection returns.',
    'Например: жалобы на головную боль, направлен на обследование':'For example: headaches reported, referred for examination',
    'Ориентировочная дата следующего приёма':'Estimated date of the next appointment',
    'Необязательно: можно оставить пустым.':'Optional: you can leave it empty.',
    'Следующий приём:':'Next appointment:',

    /* Тосты и ошибки */
    'Заметка добавлена':'Note added','Заметка удалена':'Note deleted','Заметка восстановлена':'Note restored',
    'Не удалось добавить заметку':'Could not add the note','Не удалось удалить заметку':'Could not delete the note',
    'Не удалось восстановить заметку':'Could not restore the note',
    'Заметка удалена на устройстве — на сервере удалим при подключении':'The note is deleted on this device — it will be deleted on the server once connected.',
    'Заметка восстановлена на устройстве — отправим позже':'The note is restored on this device — it will be sent later.',
    'Введите текст заметки':'Enter the note text',
    'Сохранено локально, отправим позже':'Saved locally, will send later',
    'Сессия истекла — заметка сохранена локально':'Session expired — the note is saved locally',
    'Сессия истекла':'Session expired','Не удалось сохранить фото':'Could not save the photo',
    'Выберите изображение':'Choose an image','Фото профиля сохранено на сервере':'Profile photo saved on the server',
    'Фото сохранено локально — войдите заново':'Photo saved locally — please sign in again',
    'Фото сохранено локально — отправим позже':'Photo saved locally — will send later',
    'Фото сохранено локально — войдите, чтобы отправить на сервер':'Photo saved locally — sign in to send it to the server',
    'Фото на устройстве, сервер отклонил сохранение':'The photo is on this device, the server rejected the save',
    'Проверьте рабочую почту':'Check the work email',
    'Не удалось сохранить профиль в браузере':'Could not save the profile in the browser',
    'Профиль сохранён на сервере':'Profile saved on the server',
    'Сессия истекла — профиль сохранён локально':'Session expired — the profile is saved locally',
    'Профиль сохранён локально — отправим на сервер позже':'Profile saved locally — it will be sent to the server later',
    'Сохранено локально — войдите, чтобы отправить на сервер':'Saved locally — sign in to send it to the server',
    'Войдите, чтобы сохранить профиль на сервере':'Sign in to save the profile on the server',
    'Нет доступа':'No access','Ошибка сервера':'Server error',
    'Нет доступа: у аккаунта нет роли врача':'No access: this account has no doctor role',
    'Сервер недоступен':'Server unavailable','Не удалось выполнить запрос':'The request failed',
    'Сервер вернул некорректный ответ':'The server returned an invalid response',
    'Серверная сессия не найдена, войдите заново':'Server session not found, please sign in again',
    'Пациент не выбран':'No patient selected','Заметка не выбрана':'No note selected','Заметка пустая':'The note is empty',
    'Отмена':'Cancel','Введите название, автора или ID опроса.':'Enter a survey title, author or ID.',
    'Сессия сервера':'Server session','Сервер · ':'Server · ',

    /* Тесты, статусы, числительные */
    'Просрочен':'Overdue','Частично':'Partial','В процессе':'In progress','Дата не указана':'Date not specified',
    'заполняет врач':'doctor fills in','врач и пациент':'doctor and patient','заполняет пациент':'patient fills in',
    'прохождений':'passages','завершено':'completed','завершённость':'completion',
    'прохождение':'passage','прохождения':'passages','опрос':'survey','опроса':'surveys','опросов':'surveys',
    'ответ':'answers','ответа':'answers','ответов':'answers','вариант':'options','варианта':'options','вариантов':'options',
    'раз':'times','раза':'times','вопрос':'question','вопроса':'questions','вопросов':'questions',
    'ответе':'answers','ответах':'answers','пациента':'patients','пациентов':'patients','пациент':'patients',

    /* Экран опроса */
    'ОПРОС':'SURVEY','ОПРОСЫ':'SURVEYS','Опрос не найден':'Survey not found','Данные пациента ещё загружаются.':'Patient data is still loading.',
    'В прохождениях пациента нет опроса с этим идентификатором. Вернитесь к карточке пациента и выберите опрос из списка.':'No passage for this survey in the patient record. Go back to the patient card and choose a survey from the list.',
    'Повторить':'Retry','Прохождений':'Passages','Отвечено':'Answered','Последняя дата':'Last date',
    'Журнал прохождений':'Passage journal','Провести опрос на приёме':'Run the survey at the visit',
    'Опрос заполняет пациент.':'The patient fills in this survey.',
    'Провести его на приёме нельзя — кнопка доступна для опросов, которые заполняет врач.':'It cannot be run at the visit — the button is available for surveys a doctor fills in.',
    'Открываем прохождение…':'Opening the passage…','Прохождения':'Passages',
    'ДИНАМИКА ПО ВОПРОСАМ':'QUESTION DYNAMICS','Ответы по датам':'Answers by date',
    'Загружаем ответы прохождений…':'Loading passage answers…',
    'Не удалось загрузить ответы прохождений':'Could not load passage answers',
    'Вопросов нет':'No questions',
    'В прохождениях этого опроса нет вопросов — динамику построить не по чему.':'The passages of this survey have no questions — there is nothing to chart.',
    'История собрана по всем прохождениям этого опроса: вопросы сопоставлены по тексту, поэтому видны ответы каждого дня.':'The history is built from every passage of this survey: questions are matched by their text, so each day’s answers are visible.',
    'В этом опросе ещё нет ни одного ответа: все прохождения пустые. Заполненные ответы появятся здесь.':'This survey has no answers yet: all passages are empty. Filled answers will appear here.',
    'Вопрос':'Question','Да / Нет':'Yes / No','Выбор варианта':'Single choice','Несколько вариантов':'Multiple choice',
    'Шкала':'Scale','Число':'Number','Дата':'Date','Текст':'Text','Лайкерт':'Likert','Нет ответов':'No answers',
    'ответов нет':'no answers','Последний ответ':'Latest answer',
    'Частые значения':'Frequent values','Последние значения':'Latest values',
    'Скорее нет':'Rather not','Нейтрально':'Neutral','Скорее да':'Rather yes',
    'Динамика ответов по датам':'Dynamics of answers by date',
    'Пустое значение':'Empty value','Да':'Yes','Нет':'No','Другое':'Other','Среднее':'Average','Медиана':'Median',
    'Минимум':'Minimum','Максимум':'Maximum','Ответов':'Answers',
    'Не вошли в «Да/Нет»: ':'Not counted in Yes/No: ','Значения от ':'Values from ',' до ':' to ',
    ', не числовых значений: ':', non-numeric values: ',
    'ЖУРНАЛ':'JOURNAL','Все прохождения':'All passages','Прохождений пока нет':'No passages yet',
    'Когда пациент начнёт заполнять опрос, прохождения появятся здесь.':'Once the patient starts filling in the survey, passages will appear here.',
    'Динамику построить не из чего.':'There is nothing to chart.','Не завершено':'Not completed',
    'ОТВЕТЫ':'ANSWERS','Загружаем ответы…':'Loading answers…','Ответа нет':'No answer',
    'ДИНАМИКА':'DYNAMICS','Ответы по прохождениям этого пациента.':'Answers across this patient’s passages.',
    'Незавершённые прохождения и паузы больше 7 дней появятся после входа под аккаунтом врача.':'Unfinished passages and gaps longer than 7 days appear after signing in as a doctor.',

    /* Календарь */
    'КАЛЕНДАРЬ ПРОХОЖДЕНИЙ':'PASSAGE CALENDAR','Предыдущий месяц':'Previous month','Следующий месяц':'Next month',
    'Нет прохождения':'No passage','Журнал →':'Journal →',

    /* Библиотека и назначение. v225: «избранное» в интерфейсе переименовано в
       «Мои опросы» — те же данные (/api/clinician/favorites), другое имя. */
    'Мои опросы и поиск':'My surveys and search','Избранное и доступные опросы':'Favourites and available surveys','Избранное':'Favourites',
    'Найти опрос':'Find a survey',
    'Опросы, которые вы добавили в «Мои опросы». Они показываются первыми при назначении пациенту.':'Surveys you added to “My surveys”. They are shown first when assigning a survey to a patient.',
    'Название, автор или точный ID опроса':'Title, author or exact survey ID','Найти':'Search',
    'Публичные опросы видны всем врачам. Закрытый чужой опрос открывается кодом доступа — код спросим, когда вы добавите опрос в «Мои опросы». Поиск по названию, автору или точному ID.':'Public surveys are visible to every doctor. Another doctor’s closed survey is opened with an access code — we ask for it when you add the survey to “My surveys”. Search by title, author or exact ID.',
    'Загружаем избранное…':'Loading favourites…',
    'В «Моих опросах» пока пусто. Нажмите «+ В мои опросы» у опроса в «Найти опрос» — он появится здесь и будет первым при назначении пациенту.':'“My surveys” is empty. Press "+ Add to my surveys" on a survey in "Find a survey" — it will appear here and come first when assigning it to a patient.',
    'Ищем опросы…':'Searching surveys…',
    'Введите название, автора или точный ID и нажмите «Найти».':'Enter a title, author or exact ID and press "Search".',
    'Ничего не найдено. Публичные опросы ищутся по названию и автору; закрытый чужой опрос открывается кодом доступа.':'Nothing found. Public surveys are searched by title and author; another doctor’s closed survey is opened with an access code.',
    '✓ В моих опросах':'✓ In my surveys','+ В мои опросы':'+ Add to my surveys','Убрать из «Моих опросов»':'Remove from “My surveys”',
    'Добавить в «Мои опросы» — опрос будет первым при назначении':'Add to “My surveys” — the survey comes first when assigning',
    'Опрос добавлен в «Мои опросы»':'Survey added to “My surveys”','Опрос убран из «Моих опросов»':'Survey removed from “My surveys”',
    '★ В избранном':'★ In favourites','☆ В избранное':'☆ Add to favourites','Убрать из избранного':'Remove from favourites',
    'Добавить в избранное — опрос будет первым при назначении':'Add to favourites — the survey comes first when assigning',
    'Опрос добавлен в избранное':'Survey added to favourites','Опрос убран из избранного':'Survey removed from favourites',
    'Опубликован':'Published','нужен код доступа':'access code required',
    'Публичный':'Public','Закрытый':'Closed',
    /* v241: блок «Условия назначения» на экране «Создать опрос» — два уровня
       доступа, те же значения, что в конструкторе. */
    'Открытый (публичный)':'Open (public)',
    'Виден всем в поиске':'Visible to everyone in search',
    'Только вы и те, кому вы дадите код':'Only you and those you give a code to',
    'Виден только вам: другие открывают опрос по коду доступа или получают его по назначению.':'Visible to you only: others open the survey with an access code or receive it by assignment.',
    'Виден всем в поиске: любой может добавить его себе. Опубликовать открытый опрос может только врач.':'Visible to everyone in search: anyone can add it to themselves. Only a doctor can publish an open survey.',
    'Тот же доступ, что в конструкторе («Настройки доступа»). Открытый опрос видят все в поиске и добавляют себе — опубликовать его может только врач; закрытый доступен вам и тем, кому вы передадите код или кого назначите.':'The same access as in the builder (“Access settings”). An open survey is visible to everyone in search and can be added by anyone — only a doctor can publish it; a closed survey is available to you and to those you give a code to or assign.',
    'Введите код доступа':'Enter the access code','Закрытый опрос':'Closed survey',
    'Код выдаёт автор закрытого опроса. После ввода опрос появится в «Моих опросах» — его можно назначить пациенту, а доступ останется за вами. Код при этом не расходуется.':'The author of a closed survey issues the code. After entering it the survey appears in “My surveys” and can be assigned to a patient; the access stays with you. The code is not consumed.',
    'Код выдаёт автор закрытого опроса. После ввода опрос появится в вашей библиотеке — его можно будет назначить пациенту. Код при этом не расходуется.':'The author of a closed survey issues the code. After entering it the survey appears in your library and can be assigned to a patient. The code is not consumed.',
    'Код доступа':'Access code',
    'Например, ABCD2345':'For example, ABCD2345','Получить доступ':'Get access','Введите код из 8 символов':'Enter the 8-character code',
    'Проверяем код…':'Checking the code…','Доступ получен':'Access granted',
    'Доступ уже был получен':'Access was already granted',
    ' — опрос добавлен в библиотеку, его можно назначить.':' — the survey is in your library and can be assigned.',
    'Назначить выбранное':'Assign selected','Выберите опрос':'Choose a survey','Назначить':'Assign','Назначаем…':'Assigning…',
    'Сначала показываем «Мои опросы», ниже — поиск по всем доступным опросам. Пациент увидит назначенный опрос в приложении по расписанию.':'“My surveys” come first, then a search across all available surveys. The patient sees the assigned survey in the app on schedule.',
    'Сначала показываем избранное, ниже — поиск по всем доступным опросам. Пациент увидит назначенный опрос в приложении по расписанию.':'Favourites come first, then a search across all available surveys. The patient sees the assigned survey in the app on schedule.',
    'Сначала показываем избранное, ниже — глобальный поиск по всем доступным опросам. Пациент увидит назначенный опрос в приложении по расписанию.':'Favourites come first, then a search across all available surveys. The patient sees the assigned survey in the app on schedule.',
    'В «Моих опросах» пока пусто. Добавьте туда опросы — они будут первыми здесь.':'“My surveys” is empty. Add surveys there — they come first here.',
    'Избранного пока нет. Добавьте опросы в избранное в разделе «Мои опросы» — они будут первыми здесь.':'No favourites yet. Add surveys to favourites in "My surveys" — they come first here.',
    'Выберите опрос из «Моих опросов» или через поиск.':'Choose a survey from “My surveys” or through search.',
    'Выберите опрос из избранного или через поиск.':'Choose a survey from favourites or through search.',
    'Сначала выберите опрос.':'Choose a survey first.',
    'Выбран: ':'Selected: ','Доступных опубликованных опросов нет.':'There are no available published surveys.',
    'ПРИЁМ':'VISIT','Опросы, которые заполняет врач. Выберите опрос — откроется форма заполнения на приёме, ответы сохранятся за пациентом.':'Surveys a doctor fills in. Choose one — the visit form opens and the answers are saved to the patient.',
    'Загружаем опросы…':'Loading surveys…','Не удалось загрузить опросы':'Could not load surveys',
    'Опросов для приёма нет':'No surveys for the visit','Назначить опрос пациенту':'Assign a survey to the patient',
    'Опубликованный опрос с типом «врач» появится здесь автоматически — как только он будет создан в конструкторе.':'A published survey with the "doctor" type appears here automatically as soon as it is created in the builder.',
    'Прохождение не открыто. Выберите опрос в разделе «Провести опрос».':'No passage is open. Choose a survey in "Run survey".',
    'К выбору опроса':'Back to the survey choice','Сохранить ответы':'Save answers',
    'Можно сохранить и частичные ответы — обязательность не блокирует сохранение.':'Partial answers can be saved too — required questions do not block saving.',
    'В этом опросе нет вопросов.':'This survey has no questions.','Нет новых ответов для сохранения':'No new answers to save',
    'Сохраняем…':'Saving…','Ответы сохранены':'Answers saved','Шкала 1–10':'Scale 1–10',
    'Оценка по шкале, например 7':'Scale score, for example 7','Назначить опрос':'Assign a survey',
    /* v244: «Инструкция» кабинета аналитика стала подробной, как у архитектора, —
     * снимки экранов с маркерами «куда нажимать» и FAQ-аккордеон. Ниже — пары
     * ровно для нового текста этой панели. Подписи к снимкам лежат здесь же:
     * alt переводит hdI18nAttrs (alt входит в HD_I18N_ATTRS). */
    'Разделы кабинета: «Главная» — сводка, новости и общая аналитика: пациенты, прохождения опросов и доля завершённых; «Пациенты» — список ваших пациентов с поиском и фильтрами; «История» — лента событий и удалённые пациенты; «Мои опросы» — библиотека; «Настройки» — оформление и аккаунт.':'Cabinet sections: “Home” — summary, news and overall analytics: patients, survey passages and the completed share; “Patients” — your patient list with search and filters; “History” — the event feed and removed patients; “My surveys” — the library; “Settings” — appearance and the account.',
    'Ниже — экраны кабинета с номерами на тех местах, куда нужно нажимать. Снимки сделаны в русском интерфейсе на демонстрационных данных, поэтому имена пациентов на них вымышленные.':'Below are the cabinet screens with numbers on the places to click. The screenshots were taken in the Russian interface with demo data, so the patient names in them are fictitious.',
    'Главная: KPI и новости':'Home: KPIs and news',
    'Сводка кабинета, быстрые действия и лента событий.':'Cabinet summary, quick actions and the event feed.',
    'Вверху — приветствие и две быстрые кнопки: «Найти пациента» открывает «Моих пациентов» и ставит курсор в поиск, «Мои опросы» ведёт в библиотеку опросов. Строкой ниже — сколько пациентов в вашем списке.':'At the top are the greeting and two quick buttons: “Find a patient” opens “My patients” and puts the cursor into the search field, while “My surveys” opens the survey library. The line below shows how many patients are in your list.',
    'Главная: сводка кабинета':'Home: cabinet summary',
    '1 — «Найти пациента»; 2 — «Мои опросы»; 3 — карточки KPI; 4 — сколько пациентов в списке.':'1 — “Find a patient”; 2 — “My surveys”; 3 — KPI cards; 4 — how many patients are in the list.',
    '«Прохождение опросов» — доля завершённых прохождений: сколько завершено из всех назначенных.':'“Survey completion” — the share of completed passages: how many of the assigned ones are completed.',
    '«Мои пациенты» — сколько человек в вашем списке прямо сейчас.':'“My patients” — how many people are in your list right now.',
    '«Активные опросы» — сколько разных опросов стоит в последних прохождениях пациентов.':'“Active surveys” — how many different surveys appear in the latest passages of your patients.',
    '«Завершено прохождений» — сумма завершённых прохождений за всё время.':'“Completed passages” — the total of completed passages of all time.',
    'Если данные не загрузились, в карточках стоит «—», а не нули: ноль выглядел бы как настоящие данные.':'If the data failed to load, the cards show “—” rather than zeros: a zero would look like real data.',
    'Новости кабинета':'Cabinet news',
    'Главная: новости кабинета':'Home: cabinet news',
    'Новости — это события о людях и наблюдении из ленты кабинета, новые сверху. Прохождения и заметки в новости не попадают: они видны в графике и в карточке пациента.':'News are the events about people and monitoring from the cabinet feed, newest first. Passages and notes do not appear in the news: they are visible in the chart and in the patient card.',
    '1 — «Вся история»; 2 — что попадёт в новости; 3 — строка новости: кто и когда.':'1 — “Full history”; 2 — what gets into the news; 3 — a news row: who and when.',
    '«Добавлен» — вы добавили человека в «Мои пациенты».':'“Added” — you added the person to “My patients”.',
    '«Отказался от наблюдения» — пациент убран из «Моих пациентов», данные при этом сохранены.':'“Left monitoring” — the patient was removed from “My patients” and the data is kept.',
    '«Снова в ваших пациентах» — пациента вернули в «Истории».':'“Back in your patients” — the patient was restored in “History”.',
    '«Отменил опрос» — прохождение опроса отменено, оно больше не придёт пациенту.':'“Cancelled the survey” — the passage was cancelled and will not come to the patient again.',
    'Общая аналитика: графики':'Overall analytics: charts',
    'Три графика на одном периоде — 7 дней, 30 дней или всё время.':'Three charts on one period — 7 days, 30 days or all time.',
    'Общая аналитика':'Overall analytics',
    '1 — период 7 дней; 2 — 30 дней; 3 — завершённые прохождения по дням; 4 — доля прохождений.':'1 — the 7-day period; 2 — 30 days; 3 — completed passages by day; 4 — the passage share.',
    'Период применяется сразу ко всем трём графикам. Периодов три: «7 дней», «30 дней» и «Всё время» — последний считает от самой ранней даты в ваших данных и сам выбирает шаг: дни, месяцы или годы. Данных извне не нужно: кабинет считает всё по уже загруженным пациентам и ленте событий, поэтому проценты совпадают с KPI.':'The period applies to all three charts at once. There are three periods: “7 days”, “30 days” and “All time” — the last one counts from the earliest date in your data and picks the step itself: days, months or years. No external data is needed: the cabinet counts everything from the already loaded patients and the event feed, so the percentages match the KPIs.',
    '«Пациенты» — линия по дням: сколько человек было в вашем списке на конец каждого дня. Итог — в подписи над графиком, наведение показывает день и число.':'“Patients” — a line by day: how many people were in your list at the end of each day. The total is in the caption above the chart; hover shows the day and the number.',
    '«Прохождения опросов» — сколько прохождений пациенты завершили по дням.':'“Survey passages” — how many passages patients completed by day.',
    '«Доля прохождений» — завершённые к назначенным: число и процент, как в KPI.':'“Passage share” — completed versus assigned: the number and the percentage, as in the KPIs.',
    'Пациенты без даты добавления не выпадают из графика: они учтены с начала периода, поэтому линия заканчивается ровно числом из KPI.':'Patients without an added date do not drop out of the chart: they are counted from the start of the period, so the line ends exactly at the number in the KPIs.',
    'Мои пациенты: добавление и фильтры':'My patients: adding and filters',
    'Список, поиск и добавление людей из общего списка платформы.':'The list, the search and adding people from the platform-wide list.',
    '1 — статус; 2 — опрос; 3 — период; 4 — «Добавить пациента»; 5 — «Обновить»; 6 — строка пациента; 7 — «Удалить из пациентов».':'1 — status; 2 — survey; 3 — period; 4 — “Add a patient”; 5 — “Refresh”; 6 — a patient row; 7 — “Delete from patients”.',
    'В списке только ваши пациенты: одна строка — один человек, рядом последнее прохождение, счётчик «завершено N из M» и статус именно последнего прохождения. Клик по строке открывает карточку пациента.':'The list contains only your patients: one row per person, with the latest passage, the “completed N of M” counter and the status of that very passage. Select a row to open the patient card.',
    'Окно «Добавить пациента»':'The “Add a patient” dialog',
    '1 — поиск; 2 — «Найти»; 3 — «Добавить»; 4 — сколько человек найдено.':'1 — search; 2 — “Find”; 3 — “Add”; 4 — how many people were found.',
    'Пустой запрос в окне поиска показывает всех пациентов кабинета, а уже добавленные отмечены «В моих пациентах».':'An empty query in the search dialog shows every patient of the cabinet, while the ones already added are marked “In my patients”.',
    'Поиск ищет по имени, фамилии, почте, ID и названию последнего опроса — прямо по уже загруженному списку.':'The search looks through names, surnames, emails, IDs and the titles of the latest passages — over the already loaded list.',
    '«Статус» — завершённые прохождения или те, что в работе; «Опрос» — название последнего прохождения; «Период» — активность за 7 или 30 дней.':'“Status” — completed passages or the ones in progress; “Survey” — the title of the latest passage; “Period” — activity within 7 or 30 days.',
    '«Сбросить» возвращает поиск и все три фильтра к «Все».':'“Reset” returns the search and all three filters to “All”.',
    'Панель справа «Активные опросы» группирует последние прохождения по названию опроса.':'The “Active surveys” panel on the right groups the latest passages by survey title.',
    'История: что значит «удалён» и «просрочен»':'History: what “removed” and “overdue” mean',
    'Лента событий кабинета и возврат пациентов в наблюдение.':'The cabinet event feed and bringing patients back into monitoring.',
    'История кабинета':'Cabinet history',
    '1 — день события; 2 — тип события; 3 — удалённые пациенты; 4 — «Вернуть».':'1 — the day of the event; 2 — the type of the event; 3 — removed patients; 4 — “Restore”.',
    '«История» собирает две вещи: ленту событий по вашим пациентам (последние 50 событий, новые сверху) и блок «Удалённые пациенты» с кнопкой «Вернуть».':'“History” brings two things together: the event feed for your patients (the latest 50 events, newest first) and the “Removed patients” block with the “Restore” button.',
    '«Добавление…» и «Удаление…» — человека добавили в «Мои пациенты» или убрали из списка наблюдения.':'“Addition…” and “Removal…” — a person was added to “My patients” or removed from the monitoring list.',
    '«Новая заметка» — вы добавили запись в карточке пациента.':'“New note” — you added a record in the patient card.',
    '«Опрос завершён» — пациент закончил прохождение, ответы сохранены.':'“Survey completed” — the patient finished the passage and the answers are saved.',
    '«Удалён» — пациент убран из «Моих пациентов»: он исчезает из списка и из статистики, а прохождения, ответы и заметки остаются. Вернуть его можно кнопкой «Вернуть» в блоке «Удалённые пациенты» на этом же экране.':'“Removed” — the patient was taken out of “My patients”: they leave the list and the statistics, while passages, answers and notes stay. Bring them back with the “Restore” button in the “Removed patients” block on the same screen.',
    '«Просрочен» — это статус прохождения, а не событие: время, отведённое на опрос, истекло, а опрос не закончен. Статус виден в «Моих пациентах» и в карточке, в журнале прохождения остаётся время начала и число отвеченных вопросов.':'“Overdue” is a passage status, not an event: the time allowed for the survey is over and the survey is not finished. The status is visible in “My patients” and in the card, while the journal keeps the start time and the number of answered questions.',
    'Статусы прохождения':'Passage statuses',
    'Динамика и ответы пациента':'Dynamics and the patient answers',
    'Вкладка «Обзор» показывает профиль пациента и последнее прохождение, вкладка «Заметки» — ваши записи.':'The “Overview” tab shows the patient profile and the latest passage, while the “Notes” tab keeps your records.',
    'Настройки: уведомления и тема':'Settings: notifications and theme',
    'Оповещения кабинета, оформление и аккаунт.':'Cabinet alerts, appearance and the account.',
    'Настройки: уведомления и оформление':'Settings: notifications and appearance',
    '1 — переключатель; 2 — тема; 3 — размер текста; 4 — язык интерфейса.':'1 — a switch; 2 — theme; 3 — text size; 4 — interface language.',
    '«Тема» и «Размер текста» применяются сразу; язык меняет только интерфейс кабинета — названия опросов и данные пациентов остаются как в базе.':'“Theme” and “Text size” apply immediately; the language changes only the cabinet interface — survey titles and patient data stay as they are in the database.',
    'Как добавить пациента?':'How do I add a patient?',
    'Откройте «Пациенты» и нажмите «Добавить пациента». Введите имя, фамилию или почту и нажмите «Добавить» в строке человека. Пустой запрос показывает всех пациентов кабинета, уже добавленные отмечены «В моих пациентах».':'Open “Patients” and press “Add a patient”. Enter a name, surname or email and press “Add” in the row of that person. An empty query shows every patient of the cabinet, while the ones already added are marked “In my patients”.',
    'Почему пациента нет в списке?':'Why is a patient missing from the list?',
    'В «Моих пациентах» только те, кого вы добавили сами, поэтому зарегистрированного человека сначала нужно добавить. Ещё две причины: включён фильтр по статусу, опросу или периоду либо в поиске остался запрос — нажмите «Сбросить».':'“My patients” contains only the people you added yourself, so a registered person has to be added first. Two more reasons: a status, survey or period filter is on, or a query is still in the search field — press “Reset”.',
    'Что значит «отказался от наблюдения»?':'What does “left monitoring” mean?',
    'Это событие в новостях и «Истории»: пациент убран из «Моих пациентов», он больше не попадает в список и в статистику. Прохождения, ответы и заметки сохраняются — вернуть пациента можно в «Истории» кнопкой «Вернуть».':'It is an event in the news and in “History”: the patient was removed from “My patients” and no longer appears in the list or in the statistics. Passages, answers and notes are kept — restore the patient in “History” with the “Restore” button.',
    'Почему пропал опрос из истории?':'Why did a survey disappear from history?',
    'Лента событий показывает последние 50 событий, новые сверху. В неё попадают завершённые прохождения, заметки и действия с пациентами; незавершённые и просроченные прохождения остаются в карточке пациента — в журнале и в «Динамике». В новостях на «Главной» лента ещё короче: только добавления, возвраты, уходы и отмены опросов.':'The event feed shows the latest 50 events, newest first. It contains completed passages, notes and actions with patients; unfinished and overdue passages stay in the patient card — in the journal and in “Dynamics”. The news on “Home” are even shorter: only additions, restorations, departures and cancelled surveys.',
    'Что показывает «доля прохождений»?':'What does the “passage share” show?',
    'Отношение завершённых прохождений к назначенным по всем вашим пациентам — те же числа, что в карточке «Прохождение опросов». Период переключает графики: 7 дней, 30 дней и «Всё время»; доля считается по всему списку пациентов.':'The ratio of completed passages to assigned ones across all your patients — the same numbers as in the “Survey completion” card. The period switches the charts: 7 days, 30 days or all time; the share is counted over the whole patient list.',
    'Откуда новости на главной?':'Where do the news on Home come from?',
    'Из ленты событий кабинета — того же списка, что в «Истории»: добавление, возврат и уход пациента, отмена опроса. Прохождения и заметки в новости не попадают: прохождения видны в графике, заметки — в карточке пациента.':'From the cabinet event feed — the same list as in “History”: a patient added, restored or removed, a survey cancelled. Passages and notes do not appear in the news: passages are visible in the chart and notes in the patient card.',
    'Как назначить опрос?':'How do I assign a survey?',
    'Откройте карточку пациента, нажмите «Назначить опрос», выберите опрос из «Моих опросов» или через поиск и подтвердите. Пациент увидит его в мобильном приложении и пройдёт по расписанию опроса.':'Open the patient card, press “Assign a survey”, choose a survey from “My surveys” or through search and confirm. The patient sees it in the mobile app and completes it on the survey schedule.',
    'Где смотреть ответы пациента?':'Where can I see the patient answers?',
    'Карточка пациента → «Опросы» → нужный опрос: внутри все прохождения, «Динамика» — ответы по датам. Статус и число отвеченных вопросов каждого прохождения — в журнале прохождений.':'Patient card → “Surveys” → the survey you need: every passage is inside, and “Dynamics” shows the answers by date. The status and the number of answered questions of each passage are in the passage journal.',
    'Что такое заметки и кто их видит?':'What are notes and who can see them?',
    'Личные записи врача по пациенту: вкладка «Заметки» в карточке, кнопка «Добавить заметку», текст и, если нужно, дата следующего приёма. Заметки хранятся на сервере в зашифрованном виде и видны только вам — пациент их не видит.':'Your private records about a patient: the “Notes” tab in the card, the “Add note” button, the text and, if needed, the date of the next appointment. Notes are stored on the server in encrypted form and only you can see them — the patient does not.',
    'Почему уведомление не пришло?':'Why did a notification not arrive?',
    'Серверных уведомлений пока нет: переключатели в «Настройках» — подсказки интерфейса, они сохраняются в этом браузере и не отправляют писем или push-сообщений. Новые события смотрите в новостях на «Главной» и в «Истории».':'There are no server notifications yet: the switches in “Settings” are interface hints, they are stored in this browser and do not send emails or push messages. Check new events in the news on “Home” and in “History”.',
    'Можно ли вернуть удалённого пациента?':'Can a removed patient be restored?',
    'Да: «История» → «Удалённые пациенты» → «Вернуть». Пациент снова появляется в «Моих пациентах», в счётчиках и в статистике; прохождения, ответы и заметки у него сохранены.':'Yes: “History” → “Removed patients” → “Restore”. The patient appears in “My patients”, in the counters and in the statistics again, with the passages, answers and notes kept.',
    'Безопасны ли данные пациентов?':'Is patient data safe?',
    'Кабинет работает только с серверной учётной записью: пациенты и события приходят с сервера после входа, в браузере остаются лишь настройки кабинета и черновик профиля. Имя, фамилия, почта пациента и тексты заметок хранятся на сервере в зашифрованном виде и расшифровываются только на сервере.':'The cabinet works with a server account only: patients and events come from the server after signing in, and only the cabinet settings and the profile draft stay in the browser. Patient names, emails and note texts are stored on the server in encrypted form and are decrypted only on the server.',
    'Главная кабинета аналитика: приветствие, кнопки «Найти пациента» и «Мои опросы» и четыре KPI-карточки':'The analyst cabinet home: greeting, the “Find a patient” and “My surveys” buttons and four KPI cards',
    'Блок новостей кабинета: лента событий о пациентах с датами':'The cabinet news block: a feed of patient events with dates',
    'Общая аналитика: графики «Пациенты», «Прохождения опросов» и «Доля прохождений» с переключателем периода':'Overall analytics: the “Patients”, “Survey passages” and “Passage share” charts with a period switch',
    'Мои пациенты: поиск, фильтры, список пациентов со статусами и панель «Активные опросы»':'My patients: search, filters, the patient list with statuses and the “Active surveys” panel',
    'Окно «Добавить пациента»: поиск, список найденных людей и кнопки «Добавить»':'The “Add a patient” dialog: search, the list of found people and the “Add” buttons',
    'История: лента событий по дням и блок «Удалённые пациенты» с кнопкой «Вернуть»':'History: the event feed by day and the “Removed patients” block with the “Restore” button',
    'Настройки кабинета: переключатели уведомлений, тема, размер текста и язык':'Cabinet settings: notification switches, theme, text size and language',

    /* v245: диалог «Описание опроса» — открывается кликом (Enter/Space) по
       карточке библиотеки или кнопкой рядом с фильтром «Опрос». Названия
       опросов, категория, автор и тексты вопросов — данные сервера и не
       переводятся (data-hd-server-data). */
    'Описание опроса':'Survey description',
    'Открыть описание опроса':'Open survey description',
    'Полное описание':'Full description',
    'Автор':'Author','Категория':'Category','Версия':'Version',
    'Вопросов':'Questions','Вопросы':'Questions','Разделов':'Sections','Обновлён':'Updated','Черновик':'Draft',
    'Автор не добавил описание.':'The author did not add a description.',
    'Загружаем вопросы…':'Loading questions…',
    'Без раздела':'No section','Раздел':'Section','Вопрос без текста':'Question without text',
    'Открыть в конструкторе':'Open in the builder','Закрыть':'Close',
    'Полный список вопросов доступен автору опроса. Описание, категория, автор и число вопросов видны всем, кому доступен опрос.':'The full question list is available to the survey author. The description, category, author and question count are visible to everyone who can access the survey.',
    'Не удалось загрузить вопросы. Проверьте соединение и попробуйте ещё раз.':'Could not load the questions. Check the connection and try again.',
    'Опрос больше не найден: возможно, его удалили или перенесли в архив. Описание в карточке могло устареть.':'The survey is no longer available: it may have been deleted or archived. The description in the card may be out of date.',
    'Найдено несколько опросов с таким названием. Выберите нужный — откроется его описание.':'Several surveys have this title. Choose the one you need — its description opens.',
    'Этого опроса нет в вашей библиотеке: поиск не видит его. Откройте «Найти опрос» — возможно, он найдётся по автору или ID.':'This survey is not in your library: search cannot see it. Open “Find a survey” — it may be found by author or ID.',
    'Открыть поиск опросов':'Open survey search',

    /* v246: «Повторные прохождения» в «Данных опроса» (create.html) и пилюля
       режима в шапке конструктора. Динамические строки («полный опрос раз в N
       дней») переводит правило в HD_I18N_EN_RULES. */
    'Повторные прохождения':'Repeat passages',
    'Первый раз — все вопросы, потом только те, где балл ниже порога. Раз в N дней — снова все вопросы.':'The first time — all questions, then only those below the threshold. Every N days — all questions again.',
    'Обычные':'Regular',
    'Каждое прохождение — все вопросы':'Every passage — all questions',
    'Адаптивные':'Adaptive',
    'Только вопросы, прошедшие порог':'Only questions that pass the threshold',
    'Режим повторных прохождений':'Repeat passage mode',
    'Полный опрос каждые N дней':'Full survey every N days',
    'дней':'days',
    'Своё число: от 1 до 365.':'Custom number: from 1 to 365.',
    'Порог низкого балла, %':'Low score threshold, %',
    '% от максимума вопроса':'% of the question maximum',
    'По умолчанию 50. Числа от 1 до 100.':'Default 50. Numbers from 1 to 100.',
    'Первый раз пациент отвечает на все вопросы, дальше — только на те, где балл ниже порога. Раз в N дней опрос снова полный.':'The first time the patient answers all questions, later only those below the threshold. Every N days the survey is full again.',
    'В опросе нет баллов (шкал и весов), поэтому адаптивный режим будет работать как обычный: каждый раз полный опрос. Настройте баллы в конструкторе — и он начнёт отбирать вопросы.':'The survey has no scores (no scales or weights), so the adaptive mode will work like the regular one: a full survey every time. Set up scoring in the builder and it will start selecting questions.',
    'Укажите целое число от 1 до 365 дней':'Enter a whole number from 1 to 365 days',
    'Укажите порог от 1 до 100 %':'Enter a threshold from 1 to 100 %',
    'Порог низкого балла — целое число от 1 до 100 %':'The low score threshold is a whole number from 1 to 100 %',
    'Период полного опроса — целое число от 1 до 365 дней':'The full survey period is a whole number from 1 to 365 days',
    'Проверьте период (1–365 дней) и порог (1–100 %)':'Check the period (1–365 days) and the threshold (1–100 %)',

    /* v249: шаг 4 «Повторные прохождения» — порог настраивается у каждого
       вопроса в конструкторе, глобального порога больше нет. */
    'Адаптивный режим и цикл':'Adaptive mode and cycle',
    'Повторное прохождение':'Repeat passage',
    'Порог повтора, %':'Repeat threshold, %',
    'Первый раз пациент отвечает на все вопросы. В адаптивном режиме дальше — только вопросы, прошедшие свой порог. Порог и его тип (процент от максимума или балл) настраиваются у каждого вопроса в конструкторе.':'The first time the patient answers all questions. In adaptive mode, later passages include only questions that pass their own threshold. The threshold and its type (percent of maximum or points) are set per question in the builder.',
    'Порог можно задать у каждого вопроса в конструкторе — в процентах от максимума или в баллах. Вопрос попадёт в короткое прохождение, если пройдёт свой порог; у вопросов без порога действует общий порог опроса.':'The threshold can be set per question in the builder — as a percentage of the maximum or in points. A question is included in a short passage when it passes its own threshold; questions without a threshold use the survey-wide one.',
    'Вопрос без баллов не участвует в повторном отборе':'A question without scores does not participate in repeat selection',
    'Настройки повторных прохождений сохранены':'Repeat passage settings saved',

    /* v252: период полного опроса в адаптивном режиме — «каждые N дней»,
       «каждую неделю», «каждый месяц». Динамические строки (день недели и
       число месяца подставляются в подпись) переводит правило в
       HD_I18N_EN_RULES. */
    'Период полного опроса':'Full survey period',
    'Каждые N дней':'Every N days',
    'Каждую неделю':'Every week',
    'Каждый месяц':'Every month',
    'День недели':'Weekday',
    'Число месяца':'Day of month',
    'число':'day',
    'Полный опрос будет приходиться на этот день недели.':'The full survey will fall on this weekday.',
    'Числа от 1 до 31.':'Days from 1 to 31.',
    'Выберите день недели':'Choose a weekday',
    'Выберите день недели полного опроса':'Choose the weekday of the full survey',
    'Укажите число месяца от 1 до 31':'Enter a day of month from 1 to 31',
    'Число месяца полного опроса — целое число от 1 до 31':'The full survey day of month is a whole number from 1 to 31',

    /* v255: порог повтора у вопроса — тип (процент от максимума / балл) и
       значение. В модалке повторов этого блока больше нет: он живёт в правой
       панели конструктора (js/builder-form-polish.js). Динамические строки
       («Оцениваемых вопросов: 3, без баллов: 1») переводит правило в
       HD_I18N_EN_RULES. */
    'Порог для повторного прохождения':'Repeat threshold',
    'Тип порога':'Threshold type',
    'Процент':'Percent',
    'Абсолютный балл':'Absolute points',
    'Относительный (%)':'Relative (%)',
    'Абсолютный (балл)':'Absolute (points)',
    'Порог':'Threshold',
    'Не задан':'Not set',
    'балл':'points',
    '% от максимума':'% of maximum',
    'Вопрос попадёт в короткое прохождение, если его балл не ниже порога — в процентах от максимума.':'The question is included in a short passage when its score is at or above the threshold — as a percentage of the maximum.',
    'Вопрос попадёт в короткое прохождение, если его балл ниже порога — в баллах шкалы.':'The question is included in a short passage when its score is below the threshold — in scale points.',
    'Если не задан — используется общий порог из настроек повторов.':'If not set, the shared threshold from repeat settings is used.',
    'В опросе пока нет вопросов — добавьте их в конструкторе, чтобы настроить баллы.':'The survey has no questions yet — add them in the builder to set up scores.',

    /* v271: окно «Расписание прохождений» (адаптивный режим) — переименование
       «таймлайна» в расписание, «блоков» в периоды и простые подписи вместо
       жаргона. Динамические строки («14 дней · 3 периода», «Норма: меньше
       50 %») собираются из переведённых фрагментов, поэтому правил в
       HD_I18N_EN_RULES не нужно. Значения модели (kind, patientTitle) остаются
       русскими — это формат meta.repeatPlan, переводим только подписи. */
    'Адаптивный режим':'Adaptive mode',
    'Расписание не задано — пациент проходит все вопросы каждый день':'Schedule not set — the patient takes all questions every day',
    'Настроить расписание':'Set up the schedule',
    'Настроить расписание прохождений по дням':'Set up the survey schedule by day',
    'Расписание прохождений':'Survey schedule',
    'Что пациент проходит по дням: все вопросы, только то, что ниже нормы, или итоговый опрос.':'What the patient takes by day: all questions, only those below the norm, or the final survey.',
    'Расписание пока не задано. Сейчас пациент проходит все вопросы каждый день. Добавьте периоды или возьмите готовое.':'The schedule is not set yet. Right now the patient takes all questions every day. Add periods or use a ready-made one.',
    'Добавить период':'Add a period',
    'Взять готовое:':'Use a ready-made one:',
    'Неделя':'Week',
    'Месяц':'Month',
    '«Неделя» — 14 дней: 7 дней все вопросы, 6 дней только ниже нормы (50 %), 1 день итоговый опрос (20 %). «Месяц» — 56 дней: то же четыре раза.':'“Week” — 14 days: 7 days all questions, 6 days only below the norm (50 %), 1 day the final survey (20 %). “Month” — 56 days: the same four times.',
    'Обзор периодов по дням':'Day-by-day overview of periods',
    'Периоды расписания':'Schedule periods',
    'Периоды':'Periods',
    'периодов':'periods',
    'баллов':'points',
    'Длительность, дней':'Duration, days',
    'дни':'days',
    'Показывать':'Show',
    'Удалить период':'Delete the period',
    'Норма':'Norm',
    'меньше':'below',
    'балл меньше':'score below',
    'балл':'points',
    'Отдельные вопросы':'Individual questions',
    'Какие вопросы':'Which questions',
    'Все вопросы':'All questions',
    'Только ниже нормы':'Only below the norm',
    'Итоговый опрос':'Final survey',
    'день':'day',
    'Только выбранные':'Only selected',
    'Поиск вопроса':'Search a question',
    'Выбрать все':'Select all',
    'Снять все':'Clear all',
    'Выбрано:':'Selected:',
    'Вопросы периода':'Questions in the period',
    'Своя норма':'Own norm',
    'можно задать отдельно для вопроса':'can be set per question',
    'свой':'own',
    'В опросе пока нет вопросов.':'The survey has no questions yet.',
    'пауза':'pause',
    'все вопросы':'all questions',
    'выбранные':'selected',
    'итоговый':'final',
    'ниже нормы':'below the norm',
    'Итого:':'Total:',
    ', затем начало заново':', then it starts over',
    '; повторяется с 1-го числа месяца':'; repeats from the 1st of the month',
    'Укажите длительность периода':'Enter the period duration',
    'должна быть от 1 до 90 дней':'must be from 1 to 90 days',
    'Укажите норму для периода':'Enter the norm for period',
    'Заполните свою норму вопроса в периоде':'Fill in the question norm in period',
    'В календарном режиме итого не больше 31 дня — сократите длительности периодов.':'With calendar days the total cannot exceed 31 days — shorten the periods.',
    'Итого больше 90 дней — сократите длительности периодов.':'The total is over 90 days — shorten the periods.',
    'Итого меньше 7 дней — сделайте расписание не короче 7 дней.':'The total is under 7 days — make the schedule at least 7 days long.',
    'Нет ни одного периода «Все вопросы» — пациент может ни разу не пройти весь опрос':'No “All questions” period — the patient may never take the whole survey',
  'Нормы не будут различать вопросы — задайте баллы вариантам':'Norms will not distinguish questions — set scores for the answer options',
  'Единая норма для всех вопросов':'One norm for all questions',
  'Перетащите, чтобы изменить порядок':'Drag to change the order',
    'Проверка пройдена: периоды идут один за другим без пропусков.':'Check passed: the periods follow one after another without gaps.',
    'Расписание сохранено':'Schedule saved',
    'Расписание сохранено с предупреждениями':'Schedule saved with warnings',
    'Расписание не изменено — в определение не записано':'The schedule is unchanged — not written to the definition',
    'Расписание очищено':'The schedule was cleared',
    'Расписание доступно только в адаптивном режиме':'The schedule is available in adaptive mode only',
    'Достигнут предел — расписание не длиннее':'Limit reached — the schedule is at most',
    'Длительность, дней — сколько дней идёт период; следующий начинается сразу после него.':'Duration, days — how long a period lasts; the next one starts right after it.',
    'Очистить расписание':'Clear the schedule',
    'Отсчёт дней':'Day counting',
    'Дни цикла (от даты назначения)':'Cycle days (from the assignment date)',
    'Календарные дни':'Calendar days',
    'Вопрос':'Question',
    'Короткое прохождение':'Short passage',
    'Недельный обзор':'Weekly review',
    'Контрольный срез':'Control review',
    'Месячный срез':'Monthly review',
    'Пауза':'Pause',
    'Удалить':'Delete',
    'Сохранить':'Save',
    'Расписание прохождений настраивается в конструкторе (кнопка «Настроить расписание»).':'The survey schedule is set up in the builder (the “Set up the schedule” button).',

    /* v272: «День тестирования» в расписании прохождений — отдельный вид
       элемента и ссылка периода на тестирование. Динамические подписи
       («День 3 — тестирование») собираются из фрагментов, правил для них в
       HD_I18N_EN_RULES не нужно. */
    'Добавить день тестирования':'Add a testing day',
    'День тестирования':'Testing day',
    'Удалить день тестирования':'Delete the testing day',
    'Тестирование':'Testing',
    'тестирование':'testing',
    'День':'Day',
    'Вопросы определяются по тестированию':'Questions are determined by the testing',
    'Нет (по последним ответам)':'No (based on the latest answers)',
    'Сначала добавьте день тестирования выше':'Add a testing day above first',
    'Укажите норму для дня тестирования':'Enter the norm for testing day',
    'источником вопросов может быть только день тестирования выше этого периода':'the question source must be a testing day above this period',

    /* v276: перестановка элементов расписания кнопками ↑/↓ и календарное
       покрытие месяца. Подпись «до конца месяца» — суффикс к диапазону дней,
       «весь месяц» — начало строки «Итого» в календарном режиме. */
    'Переместить выше':'Move up',
    'Переместить ниже':'Move down',
    'до конца месяца':'until the end of the month',
    'весь месяц':'the whole month',
    'Последний период продлён до конца месяца.':'The last period is extended to the end of the month.',
    'Календарный отсчёт: дни — числа месяца, расписание покрывает месяц целиком. Если суммарная длительность меньше месяца, последний период автоматически продлевается до его конца.':'Calendar day counting: days are days of the month, and the schedule covers the whole month. If the total duration is shorter than the month, the last period is automatically extended to its end.',
    'Ссылка на день тестирования снята:':'The testing-day link was removed:',
    'тестирование оказалось ниже периода.':'the testing day ended up below the period.',

    /* v281: направление нормы («меньше» / «больше»), набор вопросов у дня
       тестирования и автосохранение при закрытии окна расписания. */
    'больше':'above',
    'выше нормы':'above the norm',
    '% от максимума':'% of the maximum',
    'Направление нормы':'Norm direction',
    'Показывать вопросы, где балл ниже нормы':'Show questions where the score is below the norm',
    'Показывать вопросы, где балл выше нормы':'Show questions where the score is above the norm',
    'Изменения расписания сохранены':'Schedule changes saved',
    'Закрыть без сохранения':'Close without saving',
    'Закрыть и сохранить изменения':'Close and save the changes',
    'Сохранить расписание и закрыть':'Save the schedule and close',

    /* v236: окно удаления опроса с причиной («Мои опросы» → карточка →
       «Удалить»). Проверка причины на клиенте и тексты ошибок совпадают с
       ответом сервера, поэтому одни и те же строки работают в обоих случаях. */
    'Удаление опроса':'Deleting the survey',
    'Удалить опрос из общей базы?':'Delete the survey from the shared library?',
    'Опрос будет перенесён в «Удалённые», его прохождение остановится, а пациенты получат сообщение с вашей причиной.':'The survey moves to “Deleted”, its passage stops, and patients receive a message with your reason.',
    'Удалить опрос?':'Delete the survey?',
    'Опрос исчезнет из списка на этом устройстве. В демонстрационном режиме вернуть его нельзя.':'The survey disappears from the list on this device. It cannot be restored in demo mode.',
    'Причина удаления':'Reason for deletion',
    'Не меньше 3 символов':'At least 3 characters',
    'Например: опрос устарел, вместо него публикуем новую версию':'For example: the survey is outdated; we are publishing a new version instead',
    'Удалить опрос':'Delete survey',
    'Укажите причину удаления (минимум 3 символа)':'Enter the reason for deletion (at least 3 characters)',
    'Не удалось удалить опрос. Попробуйте ещё раз.':'Could not delete the survey. Try again.',
    'Не удалось удалить опрос: хранилище недоступно':'Could not delete the survey: storage is unavailable.',
    'Опрос удалён и перенесён в «Удалённые». Пациенты получат причину.':'The survey was deleted and moved to “Deleted”. Patients will receive your reason.',
    /* v263: удаление черновика — без причины, поэтому отдельные тексты окна
       и тоста. Служебная причина «Черновик удалён» уходит только на сервер. */
    'Удаление черновика':'Deleting the draft',
    'Удалить черновик?':'Delete the draft?',
    'Черновик ещё не опубликован: пациенты его не проходят, поэтому сообщение с причиной никому не уйдёт. Удаление снимет черновик из базы безвозвратно.':'The draft has not been published yet: patients do not take it, so no message with a reason will be sent. Deleting removes the draft from the library permanently.',
    'Удалить черновик':'Delete draft',
    'Удалить черновик из базы':'Delete the draft from the library',
    'Черновик удалён из базы.':'The draft was deleted from the library.',
    'Черновик удалён':'Draft deleted',
};

/* Правила для строк, которые собираются из числа и текста: «3 прохождения»,
 * «05.11 — завершено», «ноябрь 2026». Заменой может быть функция. */
/* v252: подписи дней недели для строк повторов. Локальные копии, а не
   константы js/app-creation-options-profile.js: словарь живёт на всех
   страницах, а этот модуль подключается и там, где модуля создания нет.
   Имена с префиксом HD_I18N_, чтобы не столкнуться с глобальными const. */
const HD_I18N_REPEAT_WEEKDAYS_RU=['Пн','Вт','Ср','Чт','Пт','Сб','Вс'];
const HD_I18N_REPEAT_WEEKDAY_EN_PLURAL={
    'понедельникам':'Mondays','вторникам':'Tuesdays','средам':'Wednesdays','четвергам':'Thursdays',
    'пятницам':'Fridays','субботам':'Saturdays','воскресеньям':'Sundays'
};
const HD_I18N_EN_RULES=[
    [/^(\d+)% от всех прохождений$/, '$1% of all passages'],
    [/^Выбран: (.+)$/, 'Selected: $1'],
    [/^Будет назначено: (.+)$/, 'Will be assigned: $1'],
    [/^Опрос назначен: (.+)$/, 'Survey assigned: $1'],
    [/^Опрос уже назначен: (.+)$/, 'Survey already assigned: $1'],
    [/^Завершено (\d+) из (\d+)$/, 'Completed $1 of $2'],
    [/^Приём (.+)$/, 'Appointment $1'],
    [/^Следующий приём: (.+)$/, 'Next appointment: $1'],
    [/^Профиль недоступен: (.+)$/, 'Profile unavailable: $1'],
    [/^Профиль на устройстве: (.+)$/, 'The profile is on this device: $1'],
    [/^Сервер не принял профиль: (.+)$/, 'The server rejected the profile: $1'],
    [/^Фото сохранено локально: (.+)$/, 'Photo saved locally: $1'],
    [/^(\d+) из (\d+) ответов\. Открыть ответы$/, '$1 of $2 answers. Open the answers'],
    [/^Не удалось загрузить часть прохождений: (\d+) из (\d+)\. Динамика построена по остальным\.$/,
        'Some passages failed to load: $1 of $2. The dynamics are built from the rest.'],
    [/^(\d+) из (\d+)$/, '$1 of $2'],
    [/^(\d{4})-(\d{2})-(\d{2})$/, '$3.$2.$1'],
    [/^(\d{2}\.\d{2}) — нет прохождения$/, '$1 — no passage'],
    [/^(\d{2}\.\d{2}) — (завершено|частично завершено|не завершено), (.+)$/, (match)=>match[1]+' — '
        +(match[2]==='завершено'?'completed':(match[2]==='частично завершено'?'partly completed':'not completed'))
        +', '+match[3]],
    [/^Дней с прохождением в этом месяце: (\d+)\.\s*Нажмите на день, чтобы увидеть дату\.$/,
        'Days with passages this month: $1. Select a day to see the date.'],
    [/^В этом месяце прохождений нет\.$/, 'No passages this month.'],
    [/^(январь|февраль|март|апрель|май|июнь|июль|август|сентябрь|октябрь|ноябрь|декабрь) (\d{4})$/,
        (match)=>HD_CAL_MONTHS_EN[HD_CAL_MONTHS.indexOf(match[1])]+' '+match[2]],
    [/^Проверяем сохранение на сервере…$/, 'Checking the server copy…'],
    [/^до (\d+) МБ$/, 'up to $1 MB'],
    [/^До (\d+) документов на один опрос\.$/, 'Up to $1 documents per survey.'],
    [/^Одна отправка — до (\d+) МБ\.$/, 'One upload — up to $1 MB.'],
    [/^Пациент «(.+)» добавлен в «Мои пациенты»\.$/, 'Patient “$1” added to “My patients”.'],
    [/^Пациент «(.+)» снова в «Моих пациентах»\.$/, 'Patient “$1” is back in “My patients”.'],
    /* v245: диапазон шкалы в «Описании опроса». */
    [/^Шкала (\d+)–(\d+)$/, 'Scale $1–$2'],
    /* v246: режим повторных прохождений — подпись собирается из числа дней. */
    [/^Адаптивный: полный опрос раз в (\d+) (?:день|дня|дней)$/, 'Adaptive: full survey every $1 days'],
    [/^Адаптивный режим: полный опрос раз в (\d+) (?:день|дня|дней)$/, 'Adaptive mode: full survey every $1 days'],
    /* v252: недельный и месячный период — день недели и число месяца
       подставляются в русскую строку, поэтому переводим функцией. */
    [/^Адаптивный: полный опрос каждую неделю по (понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям)$/,
        (match,day)=>'Adaptive: full survey every week on '+(HD_I18N_REPEAT_WEEKDAY_EN_PLURAL[day]||day)],
    [/^Адаптивный режим: полный опрос каждую неделю по (понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям)$/,
        (match,day)=>'Adaptive mode: full survey every week on '+(HD_I18N_REPEAT_WEEKDAY_EN_PLURAL[day]||day)],
    [/^Адаптивный: полный опрос каждый месяц (\d+)-го$/, 'Adaptive: full survey on day $1 of each month'],
    [/^Адаптивный режим: полный опрос каждый месяц (\d+)-го$/, 'Adaptive mode: full survey on day $1 of each month'],
    /* v254: сводка «оцениваемых / без баллов» в модалке повторов и подпись
       варианта по умолчанию в блоке «Баллы вариантов». */
    [/^Оцениваемых вопросов: (\d+), без баллов: (\d+)$/, 'Scoreable questions: $1, without scores: $2'],
    [/^Вариант (\d+)$/, 'Option $1'],
    [/^Полный опрос раз в (\d+) (?:день|дня|дней)$/, 'Full survey every $1 days'],
    [/^Полный опрос каждую неделю, (Пн|Вт|Ср|Чт|Пт|Сб|Вс)$/,
        (match,day)=>'Full survey every week, '+(HD_CAL_WEEKDAYS_EN[HD_I18N_REPEAT_WEEKDAYS_RU.indexOf(day)]||day)],
    [/^Полный опрос каждый месяц, (\d+)-го$/, 'Full survey on day $1 of each month']
];
const HD_CAL_MONTHS_EN=['January','February','March','April','May','June','July','August','September','October','November','December'];
const HD_CAL_WEEKDAYS_EN=['Mon','Tue','Wed','Thu','Fri','Sat','Sun'];

/* Язык интерфейса: атрибут на <html> ставит скрипт в <head>, дальше — API. */
function hdLang(){
    return document.documentElement.getAttribute('data-hd-lang')==='en'?'en':'ru';
}
/* Перевод одной строки: словарь, затем правила. Нет перевода — исходный текст. */
function hdT(text){
    const raw=text==null?'':String(text);
    if(hdLang()!=='en')return raw;
    const trimmed=raw.trim();
    if(!trimmed)return raw;
    const normalized=trimmed.replace(/\s+/g,' ');
    let out=HD_I18N_EN[normalized];
    if(out==null){
        for(let i=0;i<HD_I18N_EN_RULES.length;i+=1){
            const [pattern,replacement]=HD_I18N_EN_RULES[i];
            if(pattern.test(normalized)){
                out=normalized.replace(pattern,replacement);
                break;
            }
        }
    }
    if(out==null)return raw;
    const lead=(raw.match(/^\s*/)||[''])[0];
    const tail=(raw.match(/\s*$/)||[''])[0];
    return lead+out+(tail||'');
}

/* Числительные: в английском форма одна. Вызывающий код передаёт русские
 * формы (единственное, 2–4, множественное) — для одного предмета берём
 * единственное число, иначе множественное, поэтому «3 прохождения»
 * превращается в «3 passages», а «1 ответ» — в «1 answer». */
const HD_I18N_EN_SINGULAR={
    'пациентов':'patient','прохождений':'passage','опросов':'survey','ответов':'answer',
    'вариантов':'option','вопросов':'question','раз':'time','ответе':'answer','ответах':'answer',
    'ответа':'answer','ответ':'answer','прохождения':'passage','опроса':'survey','пациента':'patient',
    'варианта':'option','вопроса':'question','пациент':'patient','прохождение':'passage','опрос':'survey',
    'вариант':'option','вопрос':'question','раз':'time','дней':'day','периодов':'period','баллов':'point'
};
const __hdPluralRu=plural;
plural=function(count,one,few,many){
    if(hdLang()==='en'){
        const key=String(many||few||one||'');
        if(Number(count)===1)return HD_I18N_EN_SINGULAR[key]||HD_I18N_EN[key]||key;
        return HD_I18N_EN[key]||key;
    }
    return __hdPluralRu(count,one,few,many);
};

/* ── Перевод готового DOM ───────────────────────────────────────── */
let __hdI18nObserver=null;
let __hdI18nBusy=false;
/* v269 (производительность): пока страница ни разу не переводилась на английский,
   в DOM нет ни одной ноды с запомненным оригиналом (__hdOrigin/__hdAttrOrigin),
   и обход дерева в русской редакции не может ничего изменить. Флаг включается
   при первой же записи оригинала и больше не сбрасывается: так обратная
   миграция EN→RU остаётся ровно прежней, а на обычной русской странице каждый
   MutationObserver-батч и hdI18nApplyAll выходят сразу, без TreeWalker по
   всему документу (на дашборде и в кабинете это десятки тысяч узлов на каждый
   рендер списка). */
let __hdI18nHasOrigin=false;

function hdI18nSkipFor(element){
    if(!element||element.nodeType!==1)return false;
    try{return !!element.closest(HD_I18N_SKIP)}catch(e){return false}
}
const HD_I18N_ATTRS=['placeholder','title','aria-label','alt'];
/* Текстовая нода: оригинал живёт в __hdOrigin, поэтому RU↔EN обратимы. */
function hdI18nNode(node){
    if(!node||node.nodeType!==3)return false;
    const parent=node.parentNode;
    if(!parent||parent.nodeType!==1)return false;
    if(/^(SCRIPT|STYLE)$/.test(parent.tagName))return false;
    if(hdI18nSkipFor(parent))return false;
    if(hdLang()!=='en'){
        if(node.__hdOrigin!==undefined){
            node.nodeValue=node.__hdOrigin;
            delete node.__hdOrigin;
            return true;
        }
        return false;
    }
    if(node.__hdOrigin===undefined)node.__hdOrigin=node.nodeValue;
    __hdI18nHasOrigin=true;
    const next=hdT(node.__hdOrigin);
    if(next!==node.nodeValue){
        node.nodeValue=next;
        return true;
    }
    return false;
}
function hdI18nAttrs(element){
    if(!element||element.nodeType!==1)return false;
    if(/^(SCRIPT|STYLE|SELECT|OPTION)$/.test(element.tagName))return false;
    if(hdI18nSkipFor(element))return false;
    let changed=false;
    const origin=element.__hdAttrOrigin||(element.__hdAttrOrigin={});
    HD_I18N_ATTRS.forEach(name=>{
        if(!element.hasAttribute(name))return;
        if(hdLang()!=='en'){
            if(origin[name]!==undefined){
                element.setAttribute(name,origin[name]);
                delete origin[name];
                changed=true;
            }
            return;
        }
        if(origin[name]===undefined)origin[name]=element.getAttribute(name);
        __hdI18nHasOrigin=true;
        const next=hdT(origin[name]);
        if(next!==element.getAttribute(name)){
            element.setAttribute(name,next);
            changed=true;
        }
    });
    return changed;
}
/* Обход поддерева: текст и подписи полей/кнопок. */
function hdI18nApply(root){
    if(!root)return;
    const lang=hdLang();
    if(root.nodeType===3){
        hdI18nNode(root);
        return;
    }
    if(root.nodeType!==1)return;
    if(root.tagName==='INPUT'||root.tagName==='TEXTAREA'){
        hdI18nAttrs(root);
        return;
    }
    hdI18nAttrs(root);
    const walker=document.createTreeWalker(root,NodeFilter.SHOW_ELEMENT|NodeFilter.SHOW_TEXT,{
        acceptNode(node){
            if(node.nodeType===1){
                if(/^(SCRIPT|STYLE)$/.test(node.tagName))return NodeFilter.FILTER_REJECT;
                if(hdI18nSkipFor(node))return NodeFilter.FILTER_REJECT;
                return NodeFilter.FILTER_ACCEPT;
            }
            return NodeFilter.FILTER_ACCEPT;
        }
    });
    let current=walker.nextNode();
    while(current){
        if(current.nodeType===3)hdI18nNode(current);
        else hdI18nAttrs(current);
        current=walker.nextNode();
    }
    if(lang==='en'&&root===document.body)hdI18nTitle();
}
function hdI18nTitle(){
    const titles={
        home:'Home — HealthDiary',patients:'My patients — HealthDiary',profile:'Analyst profile — HealthDiary',
        library:'My surveys — HealthDiary',settings:'Cabinet settings — HealthDiary',
        history:'History — HealthDiary',instructions:'Instructions — HealthDiary'
    };
    const view=typeof __hdCabinetView==='string'?__hdCabinetView:'patients';
    document.title=hdLang()==='en'?(titles[view]||'Analyst cabinet — HealthDiary'):'Кабинет аналитика — HealthDiary';
}
/* Корни перевода: каркас кабинета, полноэкранная карточка, диалоги и тост. */
function hdI18nRoots(){
    const roots=[];
    ['analyticsScreen','hdPatientScreen','toast'].forEach(id=>{
        const element=document.getElementById(id);
        if(element)roots.push(element);
    });
    Array.prototype.forEach.call(document.querySelectorAll('.modal-backdrop[data-hd-cabinet-dialog]'),element=>roots.push(element));
    return roots;
}
function hdI18nApplyAll(){
    /* v269: в русской редакции без запомненных оригиналов (свежая страница,
       ни одного перевода на английский за сессию) делать нечего. */
    if(hdLang()!=='en'&&!__hdI18nHasOrigin)return;
    __hdI18nBusy=true;
    try{
        hdI18nRoots().forEach(root=>hdI18nApply(root));
    }finally{
        __hdI18nBusy=false;
    }
}
function hdI18nStart(){
    if(__hdI18nObserver||typeof MutationObserver!=='function')return;
    __hdI18nObserver=new MutationObserver(mutations=>{
        if(__hdI18nBusy)return;
        /* v269: русская страница без запомненных оригиналов — обходить нечего. */
        if(hdLang()!=='en'&&!__hdI18nHasOrigin)return;
        const lang=hdLang();
        let changed=false;
        __hdI18nBusy=true;
        try{
            mutations.forEach(mutation=>{
                if(mutation.type==='childList'){
                    Array.prototype.forEach.call(mutation.addedNodes,node=>{
                        if(lang==='ru'&&node.nodeType===3&&node.__hdOrigin===undefined)return;
                        if(hdI18nApply(node))changed=true;
                    });
                }else if(mutation.type==='attributes'){
                    if(hdI18nAttrs(mutation.target))changed=true;
                }
            });
        }finally{
            __hdI18nBusy=false;
        }
        /* Свои же правки не должны считаться новыми мутациями. */
        if(__hdI18nObserver)__hdI18nObserver.takeRecords();
        return changed;
    });
    __hdI18nObserver.observe(document.body,{
        childList:true,subtree:true,
        attributes:true,attributeFilter:HD_I18N_ATTRS
    });
}

/* ── Тема и язык: состояние, переключатели, первый запуск ────────── */
function hdThemeCurrent(){
    return document.documentElement.getAttribute('data-hd-theme')==='dark'?'dark':'light';
}
function hdThemeSyncChips(){
    const current=hdThemeCurrent();
    Array.prototype.forEach.call(document.querySelectorAll('[data-hd-theme-option]'),button=>{
        const active=button.getAttribute('data-hd-theme-option')===current;
        button.classList.toggle('active',active);
        button.setAttribute('aria-pressed',active?'true':'false');
    });
}
function hdThemeApply(theme){
    const value=theme==='dark'?'dark':'light';
    const root=document.documentElement;
    root.setAttribute('data-hd-theme',value);
    root.style.colorScheme=value;
    hdThemeSyncChips();
    return value;
}
function hdSettingsTheme(theme){
    const value=hdThemeApply(theme);
    hdDoctorSettingsSave({theme:value});
    hdToast(value==='dark'?'Тёмная тема включена':'Светлая тема включена');
}
/* ── v196: размер текста кабинета ─────────────────────────────────
 * Одна переменная --hd-font-scale на <html> масштабирует весь текст
 * кабинета: она стоит в каждом font-size из css/08 (v183+). Значение по
 * умолчанию 1 — другие страницы проекта не меняются. Ступени: «Обычный»
 * (1.07 — на шаг крупнее прежнего текста), «Крупный», «Очень крупный». */
const HD_FONT_STEPS=['normal','large','xlarge'];
const HD_FONT_LABELS={normal:'Обычный',large:'Крупный',xlarge:'Очень крупный'};
const HD_FONT_LABELS_EN={normal:'normal',large:'large',xlarge:'very large'};
function hdFontCurrent(){
    const value=document.documentElement.getAttribute('data-hd-font');
    return HD_FONT_STEPS.indexOf(value)>=0?value:'normal';
}
function hdFontSyncChips(){
    const current=hdFontCurrent();
    Array.prototype.forEach.call(document.querySelectorAll('[data-hd-font-option]'),button=>{
        const active=button.getAttribute('data-hd-font-option')===current;
        button.classList.toggle('active',active);
        button.setAttribute('aria-pressed',active?'true':'false');
    });
}
function hdFontApply(value){
    const next=HD_FONT_STEPS.indexOf(value)>=0?value:'normal';
    document.documentElement.setAttribute('data-hd-font',next);
    hdFontSyncChips();
    return next;
}
function hdSettingsFont(value){
    const next=hdFontApply(value);
    hdDoctorSettingsSave({fontSize:next});
    hdToast(hdLang()==='en'
        ?('Text size: '+HD_FONT_LABELS_EN[next])
        :('Размер текста: '+HD_FONT_LABELS[next].toLowerCase()));
}
function hdSettingsLanguage(language){
    const value=hdI18nSetLang(language);
    hdDoctorSettingsSave({language:value});
}
/* Динамические блоки кабинета перерисовываются из данных: строки, собранные
 * из чисел («3 passages», «Completed 1 of 4»), нельзя перевести словарём. */
function hdI18nRerender(){
    if(typeof hdClinicianCloseDialogs==='function')hdClinicianCloseDialogs();
    if(typeof hdCabinetSyncChrome==='function')hdCabinetSyncChrome();
    if(typeof hdClinicianRenderPatients==='function'&&document.getElementById('analyticsClientList'))hdClinicianRenderPatients();
    /* v294: «Запросы» — подписи строк собраны из данных (имя, дата). */
    if(typeof hdClinicianRenderRequests==='function'&&document.getElementById('hdCabinetRequests')){
        hdClinicianRenderRequests();
    }
    if(typeof hdCabinetRenderHome==='function'&&typeof __hdCabinetPatients!=='undefined'){
        hdCabinetRenderHome(Array.isArray(__hdCabinetPatients)?__hdCabinetPatients:[],{
            loading:!!__hdCabinetPatientsLoading,
            error:String(__hdCabinetPatientsError||'')
        });
    }
    if(typeof hdCabinetRenderActive==='function')hdCabinetRenderActive();
    if(typeof hdCabinetRenderLibrary==='function'&&typeof hdServerSession==='function'&&hdServerSession()
        &&document.getElementById('hdCabinetLibraryList'))hdCabinetRenderLibrary();
    /* v225: «История» — подписи типов, даты и счётчики собираются из данных. */
    if(typeof hdHistoryRenderRemoved==='function'&&document.getElementById('hdHistoryRemoved'))hdHistoryRenderRemoved();
    if(typeof hdHistoryRenderEvents==='function'&&document.getElementById('hdHistoryEvents'))hdHistoryRenderEvents();
    if(typeof hdCabinetApplyPageCopy==='function'){
        hdCabinetApplyPageCopy(typeof __hdCabinetView==='string'?__hdCabinetView:'patients');
    }
    if(typeof hdSettingsSync==='function')hdSettingsSync();
    /* Открытая карточка пациента: шапка, вкладки и текущий вид — из кэша,
       без повторных запросов к серверу. */
    if(typeof hdPatientScreenOpen==='function'&&hdPatientScreenOpen()&&__hdPatientState){
        const state=__hdPatientState;
        if(typeof hdPatientRenderHeader==='function')hdPatientRenderHeader();
        const bar=document.querySelector('[data-hd-patient-tabsbar]');
        if(bar&&typeof hdPatientTabsHtml==='function')bar.innerHTML=hdPatientTabsHtml();
        if(typeof hdPatientSetView==='function'&&state.view)hdPatientSetView(state.view);
    }
}
function hdI18nSetLang(language,options){
    const value=language==='en'?'en':'ru';
    const root=document.documentElement;
    __hdI18nBusy=true;
    try{
        /* 1. Вернуть русские оригиналы, которые помнит DOM (обратная миграция
              EN → RU иначе оставила бы английский текст). */
        root.setAttribute('data-hd-lang','ru');
        hdI18nApplyAll();
        /* 2. Перерисовать динамику на выбранном языке. */
        root.setAttribute('data-hd-lang',value);
        root.setAttribute('lang',value);
        hdI18nRerender();
        /* 3. Перевести статику и заново отрисованные строки. */
        hdI18nApplyAll();
        hdI18nTitle();
    }finally{
        __hdI18nBusy=false;
    }
    if(__hdI18nObserver)__hdI18nObserver.takeRecords();
    const select=document.getElementById('hdSettingLanguage');
    if(select)select.value=value;
    if(!(options&&options.silent))hdToast(value==='en'?'Интерфейс переключён на английский':'Интерфейс переключён на русский');
    return value;
}

/* Настройки читаются один раз при загрузке: тема и язык уже стоят атрибутами
 * из <head>, здесь досинхронизируются переключатели и переводится страница. */
function hdCabinetAppearanceInit(){
    const settings=hdDoctorSettings();
    hdThemeApply(settings.theme==='dark'?'dark':'light');
    hdFontApply(settings.fontSize);
    const language=settings.language==='en'?'en':'ru';
    hdI18nSetLang(language,{silent:true});
    hdThemeSyncChips();
    hdFontSyncChips();
    const select=document.getElementById('hdSettingLanguage');
    if(select)select.value=language;
    hdI18nStart();
}
window.addEventListener('load',()=>{
    try{
        const page=document.body?document.body.dataset.page:'';
        /* v220: кабинет аналитика открывается на «Главной» (#hdCabinetHome),
           а не на списке пациентов. Кабинет архитектора применяет свои
           настройки: тема, размер текста, язык (healthdiary_creator_settings_v1).
           v293: если в адресе назван раздел или пациент, открывается он, а не
           «Главная»: F5 возвращает врача туда, где он был.
           Адрес при первичной загрузке не переписывается (quiet), поэтому
           простая ссылка analytics.html остаётся без hash. */
        if(page==='analytics'){
            const target=typeof hdCabinetUrlState==='function'?hdCabinetUrlState():null;
            hdViewUrlQuiet(true);
            try{
                const startView=target&&target.patient?'patients':(target?target.view:'home');
                if(typeof hdCabinetGo==='function')hdCabinetGo(startView);
            }finally{
                hdViewUrlQuiet(false);
            }
            hdCabinetAppearanceInit();
            /* v294: подтверждение пациентом приходит в приложение, поэтому
               «Запросы» и список пациентов обновляются, когда врач возвращается
               в окно кабинета — без F5. */
            if(typeof hdClinicianRequestsFocusRefresh==='function'){
                window.addEventListener('focus',hdClinicianRequestsFocusRefresh);
                document.addEventListener('visibilitychange',()=>{
                    if(document.visibilityState==='visible')hdClinicianRequestsFocusRefresh();
                });
            }
            /* Список пациентов придёт ответом сервера — карточку из адреса
               открываем сразу после этого (hdClinicianLoadPatients). */
            if(target&&target.patient&&typeof hdCabinetUrlRestorePending==='function')hdCabinetUrlRestorePending();
        }
        if(page==='dashboard'&&typeof hdCreatorAppearanceInit==='function')hdCreatorAppearanceInit();
        /* v293: галочка «Запомнить меня» помнит свой выбор между входами. */
        if(page==='login'&&typeof hdRememberInit==='function')hdRememberInit();
    }catch (error) { console.warn('[hd] подавленное исключение', error); }
});

/* v293: шаг назад/вперёд в истории браузера применяет состояние из адреса:
   раздел, карточка пациента и экран опроса. Слушатель один на кабинет
   аналитика; кабинет архитектора регистрирует свой в app-creation-options-profile.js. */
window.addEventListener('popstate',()=>{
    const page=document.body?document.body.dataset.page:'';
    if(page!=='analytics')return;
    hdViewUrlNotePop();
    if(typeof hdCabinetUrlApply==='function')hdCabinetUrlApply();
});
/* Ручная правка hash (адрес скопировали и изменили вид) — тот же результат. */
window.addEventListener('hashchange',()=>{
    const page=document.body?document.body.dataset.page:'';
    if(page!=='analytics')return;
    if(typeof hdCabinetUrlApply==='function')hdCabinetUrlApply();
});

