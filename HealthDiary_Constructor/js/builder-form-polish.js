(function(){
  // Start-form fields keep their designed height until the text actually overflows it,
  // so they no longer collapse to a small box while the field is still empty.
  const START_FIELD_MIN_HEIGHT = 104;
  const autoSize = el => {
    const fallback = (el.id === 'startDescription' || el.id === 'startInstruction') ? START_FIELD_MIN_HEIGHT : 54;
    const min = Number(el.dataset.minHeight) || fallback;
    // The height rule is !important, so size is driven through the custom property:
    // release it to `auto` first, otherwise scrollHeight reports the old box and the
    // field can only grow, never shrink back after the text is deleted.
    el.style.setProperty('--hd-auto-height', 'auto');
    el.style.height = 'auto';
    const h = Math.max(el.scrollHeight, min);
    el.style.setProperty('--hd-auto-height', h + 'px');
    el.style.height = h + 'px';
  };
  function setupTextareas(root=document){root.querySelectorAll('textarea').forEach(el=>{if(el.dataset.autoGrowBound)return;el.dataset.autoGrowBound='1';el.style.overflowY='hidden';el.style.resize='none';el.addEventListener('input',()=>autoSize(el));requestAnimationFrame(()=>autoSize(el));});}
  function polishPanel(){
    document.querySelectorAll('#properties .field, #rightPanel .field, #rightProperties .field, #questionProperties .field').forEach(field=>{if(field.closest('[data-section-settings]'))return;const label=field.querySelector('label');if(label&&/название раздела/i.test(label.textContent)&&field.querySelector('.section-name-input'))field.remove();});
  }

  const escapePanelText = value => String(value ?? '').replace(/[&<>"']/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));

  // Right panel shows the selected section when no question is selected.
  function renderSectionSettings(){
    const props = document.getElementById('properties');
    if (!props) return;
    if (typeof getSel === 'function' && getSel()) return;
    const sid = Number(selectedSectionId);
    if (!Number.isFinite(sid)) return;
    const section = (typeof sections !== 'undefined' ? sections : []).find(s => Number(s.id) === sid);
    if (!section) return;
    const count = questions.filter(q => Number(q.sectionId) === sid).length;
    props.dataset.sectionSettings = '';
    props.innerHTML = `<button class="panel-collapse-btn right-collapse" type="button" onclick="toggleBuilderPanel('right')" title="Свернуть панель">›</button>
      <div class="question-panel-head"><h3 class="section-settings-heading">Раздел · ${escapePanelText(section.title || 'Раздел')}</h3></div>
      <div class="field"><label>Название раздела</label><input class="section-name-input" data-section-id="${sid}" value="${escapePanelText(section.title || '')}" placeholder="Введите название раздела" oninput="updateSectionTitle(${sid},this.value)"></div>
      <div class="field"><label>Описание раздела</label><textarea class="section-description-input" placeholder="Коротко опишите, о чём этот раздел" oninput="updateSectionDescription(${sid},this.value)">${escapePanelText(section.description || '')}</textarea></div>
      <div class="field"><label>Вопросов в разделе</label><div class="section-settings-count">${count}</div></div>
      <div class="section-settings-actions"><button type="button" class="section-settings-add" onclick="addQuestion(${sid})">＋ Добавить вопрос</button><button type="button" class="section-settings-delete" onclick="deleteSection(${sid})">Удалить раздел</button></div>`;
    setupTextareas(props);
  }

  // Answers are reordered by dragging their rows in the right panel (no arrow buttons).
  function moveOptionTo(from, to){
    if (!Number.isFinite(from) || !Number.isFinite(to) || from === to) return;
    const step = to > from ? 1 : -1;
    const distance = Math.abs(to - from);
    for (let k = 0; k < distance; k++) {
      try { window.moveOption103?.(from + k * step, step); } catch (e) { break; }
    }
  }

  function enableOptionDrag(props){
    if (!props) return;
    const rows = [...props.querySelectorAll('.option-row')];
    rows.forEach(row => {
      row.draggable = true;
      row.addEventListener('dragstart', e => {
        const from = Number(row.dataset.optionIndex);
        if (!Number.isFinite(from)) { e.preventDefault(); return; }
        row.classList.add('option-dragging');
        try {
          e.dataTransfer.setData('text/plain', String(from));
          e.dataTransfer.effectAllowed = 'move';
        } catch (err) { console.warn('[hd] подавленное исключение', err); }
      });
      row.addEventListener('dragend', () => row.classList.remove('option-dragging'));
      row.addEventListener('dragover', e => {
        e.preventDefault();
        try { e.dataTransfer.dropEffect = 'move'; } catch (err) { console.warn('[hd] подавленное исключение', err); }
        row.classList.add('option-drop-target');
      });
      row.addEventListener('dragleave', () => row.classList.remove('option-drop-target'));
      row.addEventListener('drop', e => {
        e.preventDefault();
        row.classList.remove('option-drop-target');
        let from = NaN;
        try { from = Number(e.dataTransfer.getData('text/plain')); } catch (err) { console.warn('[hd] подавленное исключение', err); }
        moveOptionTo(from, Number(row.dataset.optionIndex));
      });
    });
  }

  /* ================= v286 — каретка в полях правой панели =================
   * Почему терялась каретка. renderPanel() пересобирает содержимое #properties
   * через innerHTML, поэтому фокус и выделение во всех полях панели исчезают
   * вместе с узлами. А вызывают его не только смена выбранного вопроса, но и
   * «догоняющие» обработчики: blur редактора варианта на карточке
   * (builder-question-media-preview), blur инлайн-переименования раздела,
   * render() из updateScale() и т. п. Если такой вызов приходился на тот же
   * жест мыши, что и клик по полю панели, поле исчезало до mouseup — браузер
   * уже не мог поставить каретку, и текст набирался «куда-то в body».
   *
   * Два независимых предохранителя:
   *   1) hdPanelFieldSnapshot/restore — если фокус уже стоит в текстовом поле
   *      панели, переносим его (поле по индексу + выделение + прокрутка) через
   *      перерисовку;
   *   2) hdPanelGestureActive — пока кнопка мыши нажата над панелью, перерисовку
   *      откладываем до окончания жеста (rAF после mouseup), чтобы клик успел
   *      поставить каретку там, куда нажали.
   * Селекты, чекбоксы, radio, файлы, кнопки и range не трогаем: у них нет
   * каретки, а восстановление фокуса на них сломало бы обычный клик. */
  const PANEL_ROOT = '#properties';
  function panelEditable(el){
    if(!el || !el.tagName) return false;
    const tag = el.tagName;
    if (tag === 'TEXTAREA') return !el.readOnly && !el.disabled;
    if (tag !== 'INPUT') return false;
    if (/^(checkbox|radio|file|button|submit|reset|range|color|hidden)$/i.test(el.type || '')) return false;
    return !el.readOnly && !el.disabled;
  }
  function panelEditables(root){
    return [...root.querySelectorAll('input, textarea')].filter(panelEditable);
  }
  function hdPanelFieldSnapshot(){
    try{
      const root = document.querySelector(PANEL_ROOT);
      const active = document.activeElement;
      if(!root || !active || !root.contains(active) || !panelEditable(active)) return null;
      const index = panelEditables(root).indexOf(active);
      if(index < 0) return null;
      return {
        index,
        start: active.selectionStart,
        end: active.selectionEnd,
        direction: active.selectionDirection || 'none',
        scrollTop: active.scrollTop || 0
      };
    }catch(e){ return null; }
  }
  function hdPanelFieldRestore(snapshot){
    if(!snapshot) return;
    try{
      const root = document.querySelector(PANEL_ROOT);
      if(!root) return;
      const field = panelEditables(root)[snapshot.index];
      if(!field) return;
      try{ field.focus({ preventScroll: true }); }catch(e){ try{ field.focus(); }catch(_e){} }
      if(snapshot.start != null && typeof field.setSelectionRange === 'function'){
        try{ field.setSelectionRange(snapshot.start, snapshot.end, snapshot.direction || 'none'); }catch(e){}
      }
      if(snapshot.scrollTop) field.scrollTop = snapshot.scrollTop;
    }catch(e){ /* поле могло исчезнуть — ничего не восстанавливаем */ }
  }

  /* Жест мыши над правой панелью. Пока mousedown не сменился mouseup, панель
     не пересобираем: иначе поле, по которому нажали, исчезает до того, как
     браузер поставит в него каретку. Накопленная перерисовка выполняется один
     раз после окончания жеста. */
  let hdPanelGestureActive = false;
  let hdPanelDeferred = false;
  let hdPanelWatchdog = 0;
  /* Страховка: если mouseup не дошёл (потеря фокуса окна, отмена жеста), панель
     не должна остаться «недорисованной» навсегда. */
  function hdPanelArmWatchdog(){
    if(hdPanelWatchdog || typeof setTimeout !== 'function') return;
    hdPanelWatchdog = setTimeout(() => {
      hdPanelWatchdog = 0;
      if(!hdPanelGestureActive) return;
      hdPanelGestureActive = false;
      try{ hdPanelFlushDeferred(); }catch(e){ console.warn('[hd] подавленное исключение', e); }
    }, 900);
  }
  function hdPanelFlushDeferred(){
    if(!hdPanelDeferred) return;
    hdPanelDeferred = false;
    if(hdPanelWatchdog){ clearTimeout(hdPanelWatchdog); hdPanelWatchdog = 0; }
    const snapshot = hdPanelFieldSnapshot();
    try{ baseRenderPanel.apply(window, []); }catch(e){ return; }
    const props = document.getElementById('properties');
    if (props) delete props.dataset.sectionSettings;
    renderSectionSettings();
    polishPanel();
    enableOptionDrag(props);
    hdPanelFieldRestore(snapshot);
  }
  if (typeof document !== 'undefined' && document.addEventListener){
    document.addEventListener('mousedown', e => {
      /* Откладываем перерисовку только для нажатий по САМИМ текстовым полям:
         именно там браузер должен успеть поставить каретку. Селекты, кнопки и
         строки вариантов (перетаскивание) сюда не попадают — иначе нативный
         список селекта или drag оставляли бы флаг «нажато» до таймаута. */
      hdPanelGestureActive = panelEditable(e.target);
    }, true);
    document.addEventListener('mouseup', () => {
      if(!hdPanelGestureActive) return;
      hdPanelGestureActive = false;
      if(!hdPanelDeferred) return;
      /* Каретку браузер ставит по mousedown, click досылает после mouseup —
         поэтому отложенную перерисовку делаем следующим кадром. */
      const run = () => { try{ hdPanelFlushDeferred(); }catch(e){ console.warn('[hd] подавленное исключение', e); } };
      if (typeof requestAnimationFrame === 'function') requestAnimationFrame(run);
      else setTimeout(run, 0);
    }, true);
  }

  const baseRenderPanel = renderPanel;
  renderPanel = function(){
    /* Перерисовка во время нажатия на панель — откладываем (см. выше). */
    if (hdPanelGestureActive) { hdPanelDeferred = true; hdPanelArmWatchdog(); return; }
    const snapshot = hdPanelFieldSnapshot();
    baseRenderPanel.apply(this, arguments);
    const props = document.getElementById('properties');
    if (props) delete props.dataset.sectionSettings;
    renderSectionSettings();
    polishPanel();
    enableOptionDrag(props);
    hdPanelFieldRestore(snapshot);
  };

  function openSectionSettings(sectionId){
    const sid = Number(sectionId);
    if (!Number.isFinite(sid)) return;
    selectedSectionId = sid;
    selectedQuestionId = null;
    if (typeof render === 'function') render(); else if (typeof renderPanel === 'function') renderPanel();
  }

  /* ---------------- canvas card helpers ---------------- */
  const cardNodes = () => [...document.querySelectorAll('#canvasStage .node')];
  const nodeForQuestion = (qid) => document.querySelector(`#canvasStage .node[data-id="${qid}"]`);

  // The "+" sits level with the lowest answer row, not in the middle of the card.
  function positionAnswerAddButton(node, btn){
    const rows = [...node.querySelectorAll('.node-ports .port-row')];
    const last = rows[rows.length - 1];
    if (!last) return;
    let center;
    if (last.offsetParent === node) {
      center = last.offsetTop + last.offsetHeight / 2;
    } else {
      const z = typeof zoom === 'number' && zoom > 0 ? zoom : 1;
      const nr = node.getBoundingClientRect();
      const lr = last.getBoundingClientRect();
      center = (lr.top - nr.top) / z + lr.height / (2 * z);
    }
    btn.style.setProperty('top', center + 'px', 'important');
  }

  // "+" beside the answers list appears only when every answer row is filled.
  function syncAnswerAddButton(){
    cardNodes().forEach(node=>{
      const q = questions.find(x => Number(x.id) === Number(node.dataset.id));
      if (!q) return;
      const editors = [...node.querySelectorAll('.node-option-editor')];
      const filled = editors.length > 0 && editors.every(el => String(el.value || '').trim() !== '');
      const existing = node.querySelector('.node-add-option');
      if (!filled) { if (existing) existing.remove(); return; }
      if (existing) { positionAnswerAddButton(node, existing); return; }
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'node-add-option';
      btn.textContent = '＋';
      btn.title = 'Добавить вариант ответа';
      btn.addEventListener('mousedown', e => e.stopPropagation());
      btn.addEventListener('click', e => {
        e.stopPropagation();
        selectedQuestionId = q.id;
        selectedSectionId = Number(q.sectionId);
        addOption();
      });
      node.appendChild(btn);
      positionAnswerAddButton(node, btn);
    });
  }

  // Sections without questions are stacked in the first column, directly under the
  // section that precedes them in the list. Walking the list (instead of taking the
  // lowest frame on the canvas) keeps new sections close to the existing ones.
  // v270: раздел, который пользователь САМ перетащил за пустое место внутри рамки,
  // пропускается этой укладкой — иначе стек возвращал бы его под предыдущий раздел
  // сразу после отпускания мыши. Набор «ручных» разделов живёт ТОЛЬКО в памяти и
  // ключуется id: в модели и в JSON-экспорте лишних ключей не появляется.
  // Сброс — в hdAutoArrangeQuestions (builder-interaction-polish.js): явная
  // кнопка «Разложить» снова ставит все разделы, включая пустые.
  const manualSectionAnchors=new Set();
  window.hdMarkSectionAnchorManual=sid=>{manualSectionAnchors.add(Number(sid)||0)};
  window.hdSectionAnchorIsManual=sid=>manualSectionAnchors.has(Number(sid)||0);
  window.hdClearSectionManualAnchors=()=>{manualSectionAnchors.clear()};
  function stackEmptySections(){
    const stage = document.getElementById('canvasStage');
    if (!stage) return;
    const frames = [...stage.querySelectorAll('.section-canvas-block')];
    if (frames.length < 2 || !sections.length) return;
    const frameOf = (id) => frames.find(f => Number(f.dataset.sectionId) === Number(id));
    const columnLeft = frames[0].offsetLeft;
    const sameColumn = (el) => Math.abs(el.offsetLeft - columnLeft) < 160;
    const withQuestions = new Set(questions.map(q => Number(q.sectionId)));
    let cursor = null;
    sections.forEach(section => {
      const el = frameOf(section.id);
      if (!el) return;
      const hasQuestions = withQuestions.has(Number(section.id));
      if (hasQuestions) {
        if (sameColumn(el)) cursor = Math.max(cursor ?? 0, el.offsetTop + el.offsetHeight);
        return;
      }
      if (window.hdSectionAnchorIsManual && window.hdSectionAnchorIsManual(section.id)) {
        /* Раздел сдвинут мышью: его место — анкор из жеста. Курсор укладки
           продолжаем учитывать, чтобы следующий пустой раздел встал под ним. */
        if (sameColumn(el)) cursor = Math.max(cursor ?? 0, el.offsetTop + el.offsetHeight);
        return;
      }
      el.style.left = columnLeft + 'px';
      if (cursor === null) {
        // First section in the list has no questions yet: leave it where it is.
        cursor = el.offsetTop + el.offsetHeight;
        return;
      }
      el.style.top = Math.round(cursor + 24) + 'px';
      cursor = cursor + 24 + (el.offsetHeight || 205);
    });
  }

  // A section that grew must not sit on top of the next one: the lower section moves
  // down by the overlap amount. Only sections that own questions can be shifted.
  const SECTION_OVERLAP_GAP = 16;
  let resolvingSections = false;
  function resolveSectionOverlaps(){
    if (resolvingSections) return;
    /* v253: автораскладка расставила разделы сама, с равным зазором 24 px.
       До того как редакторы карточек достроят их высоту (rAF), рамки бывают
       временно выше итоговых, и этот авто-разъезд сдвигал раздел на дробное
       значение (screenDelta / zoom). После явной раскладки даём геометрии
       устояться и не перебиваем координаты. */
    const guardUntil = Number(window.__hdArrangeGuardUntil) || 0;
    if (guardUntil && (typeof performance !== 'undefined' ? performance.now() : Date.now()) < guardUntil) return;
    const stage = document.getElementById('canvasStage');
    if (!stage) return;
    const frames = [...stage.querySelectorAll('.section-canvas-block')]
      .map(el => ({ el, id: Number(el.dataset.sectionId), r: el.getBoundingClientRect() }))
      .filter(f => Number.isFinite(f.id));
    if (frames.length < 2) return;
    frames.sort((a, b) => a.r.top - b.r.top || a.r.left - b.r.left);
    const shift = new Map();
    for (let i = 0; i < frames.length; i++) {
      const upper = frames[i];
      const upperBottom = upper.r.bottom + (shift.get(upper.id) || 0);
      for (let j = i + 1; j < frames.length; j++) {
        const lower = frames[j];
        const current = shift.get(lower.id) || 0;
        const lowerTop = lower.r.top + current;
        const horizontallyOverlapped = lower.r.left < upper.r.right && upper.r.left < lower.r.right;
        if (!horizontallyOverlapped) continue;
        const need = (upperBottom + SECTION_OVERLAP_GAP) - lowerTop;
        if (need > 2) shift.set(lower.id, current + need);
      }
    }
    if (!shift.size) return;
    const z = typeof zoom === 'number' && zoom > 0 ? zoom : 1;
    let moved = false;
    shift.forEach((screenDelta, id) => {
      const owned = questions.filter(q => Number(q.sectionId) === id);
      if (!owned.length) return;
      const dy = screenDelta / z;
      owned.forEach(q => { q.y += dy; });
      moved = true;
    });
    if (!moved) return;
    resolvingSections = true;
    try { render(); } finally { resolvingSections = false; }
  }

  // Cards of one row keep their vertical centers on the tallest card of that row.
  function alignRowCenters(sectionId){
    const cards = cardNodes()
      .map(node => ({ node, q: questions.find(x => Number(x.id) === Number(node.dataset.id)) }))
      .filter(x => x.q && (sectionId == null || Number(x.q.sectionId) === Number(sectionId)))
      .map(x => ({ node: x.node, q: x.q, h: x.node.offsetHeight || 0 }))
      .filter(x => x.h > 0);
    if (cards.length < 2) return;
    const rows = [];
    cards.sort((a, b) => a.q.y - b.q.y).forEach(card => {
      const center = card.q.y + card.h / 2;
      const row = rows.find(r => Math.abs(center - r.center) < Math.max(card.h, r.height) * 0.5);
      if (row) { row.cards.push(card); row.height = Math.max(row.height, card.h); row.center = (row.center + center) / 2; }
      else rows.push({ cards: [card], height: card.h, center });
    });
    rows.forEach(row => {
      if (row.cards.length < 2) return;
      const top = Math.min(...row.cards.map(c => c.q.y));
      const center = top + Math.max(...row.cards.map(c => c.h)) / 2;
      row.cards.forEach(c => {
        c.q.y = Math.round(center - c.h / 2);
        c.node.style.top = c.q.y + 'px';
      });
    });
    try { window.updateSectionBounds?.(sectionId); } catch (e) { console.warn('[hd] подавленное исключение', e); }
    try { scheduleSvg?.(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
  }

  /* Прежняя правка высоты карточки: держит ЦЕНТР карточки, поэтому при удалении
     варианта карточка съезжала вниз, а строки ниже и рамка оставались на месте.
     С v280 addOption/removeOption идут через hdCompactSectionRows ниже; функция
     оставлена как история — на ней построены updateSectionOverlapSafe и
     описанное поведение прежних версий. */
  function withCenteredGrowth(mutate){
    const q = typeof getSel === 'function' ? getSel() : null;
    if (!q) return mutate();
    const beforeNode = nodeForQuestion(q.id);
    const before = beforeNode ? beforeNode.offsetHeight : 0;
    mutate();
    const settle = () => {
      const node = nodeForQuestion(q.id);
      if (!node) return;
      const delta = (node.offsetHeight || 0) - before;
      if (delta !== 0) {
        q.y = Math.round(q.y - delta / 2);
        node.style.top = q.y + 'px';
      }
      try { updateSectionOverlapSafe(q.sectionId); } catch (e) { console.warn('[hd] подавленное исключение', e); }
    };
    requestAnimationFrame(() => requestAnimationFrame(settle));
  }

  function updateSectionOverlapSafe(sectionId){
    try { window.updateSectionBounds?.(sectionId); } catch (e) { console.warn('[hd] подавленное исключение', e); }
    alignRowCenters(sectionId);
    resolveSectionOverlaps();
  }

  /* ---------- v280 — сжатие карточки и раздела после удаления варианта ----------
   * Что было. Удаление варианта ответа уменьшало карточку, но раздел об этом не
   * узнавал: withCenteredGrowth держит ЦЕНТР карточки, поэтому короткая карточка
   * съезжала вниз на половину разницы высот. Освободившееся место над ней
   * оставалось, строки ниже не двигались, рамка раздела сохраняла старую высоту —
   * в ряду появлялся зазор, а в разделе пустота.
   * Что стало. Перед правкой снимается снимок строк раздела (какие карточки в
   * каком ряду, где верх ряда, какой зазор между рядами), после правки ряды
   * раскладываются заново: высота ряда — самая высокая карточка, карточки в ряду
   * центрируются по ней (так же, как hdArrangeSectionRow держит горизонтальные
   * стрелки внутри ряда), каждая следующая строка встаёт под предыдущей с ПРЕЖНИМ
   * зазором. Поэтому удаление варианта подтягивает вверх и низ карточки, и строки
   * ниже, и рамку раздела, а стрелки перерисовываются по новым позициям портов.
   * hdArrangeSectionRow/hdAutoArrangeQuestions не вызываются: ручная раскладка
   * пользователя по горизонтали не меняется. Функция идемпотентна — повторный
   * вызов на уже разложенном разделе ничего не двигает.
   */
  function nodeCardHeight(node){
    return node ? Math.max(0, Math.round(node.offsetHeight || 0)) : 0;
  }
  function sectionCards(sid){
    const id = Number(sid);
    if (!Number.isFinite(id)) return [];
    return cardNodes()
      .map(node => ({ node, q: questions.find(x => Number(x.id) === Number(node.dataset.id)) }))
      .filter(x => x.q && Number(x.q.sectionId) === id && nodeCardHeight(x.node) > 0)
      .map(x => ({ id: Number(x.q.id), q: x.q, node: x.node, y: Number(x.q.y) || 0, h: nodeCardHeight(x.node) }))
      .sort((a, b) => a.y - b.y || a.id - b.id);
  }
  /* Ряд = карточки с общим вертикальным центром (то же правило, что в
     alignRowCenters, иначе раскладка ряда разошлась бы с выравниванием). */
  function groupSectionRows(cards){
    const rows = [];
    cards.forEach(card => {
      const center = card.y + card.h / 2;
      const row = rows.find(r => Math.abs(center - r.center) < Math.max(card.h, r.height) * 0.5);
      if (row) {
        row.cards.push(card);
        row.height = Math.max(row.height, card.h);
        row.center = (row.center + center) / 2;
        return;
      }
      rows.push({ cards: [card], height: card.h, center });
    });
    rows.forEach(row => { row.top = Math.min(...row.cards.map(c => c.y)); });
    return rows;
  }
  function snapshotSectionRows(sid){
    const cards = sectionCards(sid);
    if (!cards.length) return null;
    const rows = groupSectionRows(cards);
    return {
      id: Number(sid),
      rows: rows.map(row => ({ ids: row.cards.map(c => c.id), top: Math.round(row.top), height: Math.round(row.height) })),
      gaps: rows.slice(0, -1).map((row, index) => Math.max(0, Math.round(rows[index + 1].top - (row.top + row.height))))
    };
  }
  function applySectionRows(sid, snapshot){
    if (!snapshot || !Array.isArray(snapshot.rows) || !snapshot.rows.length) return false;
    const id = Number(sid);
    let cursor = Math.round(snapshot.rows[0].top);
    let changed = false;
    snapshot.rows.forEach((row, index) => {
      const entries = row.ids.map(qid => {
        const q = questions.find(x => Number(x.id) === Number(qid));
        if (!q || Number(q.sectionId) !== id) return null;
        const node = nodeForQuestion(q.id);
        return { q, node, h: nodeCardHeight(node) || Math.round(row.height) || 0 };
      }).filter(Boolean);
      if (!entries.length) return;
      const rowHeight = Math.max(...entries.map(entry => entry.h));
      entries.forEach(entry => {
        const y = Math.round(cursor + Math.max(0, rowHeight - entry.h) / 2);
        if (Number(entry.q.y) !== y) {
          entry.q.y = y;
          changed = true;
        }
        if (entry.node) entry.node.style.top = y + 'px';
      });
      if (index < snapshot.rows.length - 1) cursor += rowHeight + (snapshot.gaps[index] || 0);
    });
    return changed;
  }
  /* Применяется сразу и на двух следующих кадрах: редакторы карточки
     (.node-question-editor) достраиваются в requestAnimationFrame, поэтому
     окончательная высота появляется только на следующем кадре. */
  function compactSectionRows(sid, snapshot){
    const id = Number(sid);
    if (!Number.isFinite(id)) return;
    const snap = snapshot && snapshot.rows ? snapshot : snapshotSectionRows(id);
    if (!snap) return;
    const apply = () => {
      let changed = false;
      try { changed = applySectionRows(id, snap); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      try { window.updateSectionBounds?.(id); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      /* Карточка могла вырасти (добавили вариант): раздел ниже не должен
         оказаться под этим разделом — тот же авто-разъезд, что и раньше. */
      if (changed) { try { resolveSectionOverlaps(); } catch (e) { console.warn('[hd] подавленное исключение', e); } }
      try {
        if (typeof window.hdScheduleConnectionsRedraw === 'function') window.hdScheduleConnectionsRedraw(true);
        else if (typeof window.hdForceConnectionsRedraw === 'function') window.hdForceConnectionsRedraw();
      } catch (e) { console.warn('[hd] подавленное исключение', e); }
    };
    apply();
    const frame = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : (fn => setTimeout(fn, 16));
    frame(() => { apply(); frame(() => apply()); });
    /* Карточку достраивают и редакторы (textarea вместо подписи, кнопка «＋»),
       их высота появляется ещё позже кадров. Тот же запас, что у остальных
       пост-правок геометрии в файле (setTimeout 120–160 мс). */
    if (typeof setTimeout === 'function') setTimeout(apply, 140);
  }
  window.hdSnapshotSectionRows = snapshotSectionRows;
  window.hdCompactSectionRows = compactSectionRows;

  /* Рамка раздела после обычного render() считается по карточке ДО того, как её
     достроит редактор (textarea вместо подписи добавляет ~10 px), поэтому рамка
     выходит на эти 10 px ниже реального низа карточки. Досчитываем рамки кадром
     позже — карточки при этом не двигаются, меняется только размер рамки.
     Нужно после «Отменить»: undo восстанавливает модель, но не высоту рамки. */
  function syncSectionFramesLater(){
    const sids=[...new Set(questions.map(q=>Number(q.sectionId)).filter(id=>Number.isFinite(id)&&id>0))];
    if(!sids.length)return;
    const run=()=>{
      sids.forEach(sid=>{
        try{ window.updateSectionBounds?.(sid); }catch (e) { console.warn('[hd] подавленное исключение', e); }
      });
    };
    const frame=typeof requestAnimationFrame==='function'?requestAnimationFrame:(fn=>setTimeout(fn,16));
    frame(()=>{ run(); frame(run); });
    if(typeof setTimeout==='function')setTimeout(run,140);
  }
  if(typeof window.undoLastAction==='function'){
    const baseUndoLastAction=window.undoLastAction;
    window.undoLastAction=function(){
      const result=baseUndoLastAction.apply(this,arguments);
      try{ syncSectionFramesLater(); }catch (e) { console.warn('[hd] подавленное исключение', e); }
      return result;
    };
  }

  /* v280: изменение числа вариантов меняет высоту карточки — раздел
     пересобирает строки и рамку. Прежний withCenteredGrowth (центр карточки)
     оставлен выше как история: он двигал карточку вниз, оставляя зазор. */
  function withSectionCompaction(mutate){
    const q = typeof getSel === 'function' ? getSel() : null;
    if (!q) return mutate();
    const sid = Number(q.sectionId);
    const snapshot = snapshotSectionRows(sid);
    const result = mutate();
    compactSectionRows(sid, snapshot);
    return result;
  }

  const baseAddOption = addOption;
  addOption = function(){ withSectionCompaction(() => baseAddOption()); };
  const baseRemoveOption = removeOption;
  removeOption = function(i){ withSectionCompaction(() => baseRemoveOption(i)); };

  // The first question of a section must keep the section in its own column:
  // its bounds are derived from the question, so the question is placed to match
  // the frame the user already sees (36px side pad, 64px top pad).
  const baseAddQuestion = addQuestion;
  addQuestion = function(sectionId){
    const sid = Number(sectionId || selectedSectionId);
    const frame = Number.isFinite(sid)
      ? document.querySelector(`#canvasStage .section-canvas-block[data-section-id="${sid}"]`)
      : null;
    const wasEmpty = Number.isFinite(sid) && !questions.some(q => Number(q.sectionId) === sid);
    const anchor = frame ? { left: frame.offsetLeft, top: frame.offsetTop } : null;
    const result = baseAddQuestion(sectionId);
    if (anchor && wasEmpty) {
      const q = questions.find(x => Number(x.id) === Number(selectedQuestionId));
      if (q && Number(q.sectionId) === sid) {
        q.x = anchor.left + 36;
        q.y = anchor.top + 64;
        render();
      }
    }
    return result;
  };

  const baseRenderNodes = renderNodes;
  renderNodes = function(){
    baseRenderNodes.apply(this, arguments);
    requestAnimationFrame(() => {
      try { syncAnswerAddButton(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      try { stackEmptySections(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      try { resolveSectionOverlaps(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      try { keepGridOn(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      // Answer editors are added on a later frame, which changes the row heights:
      // reposition the "+" again once the card has its final size.
      requestAnimationFrame(() => { try { syncAnswerAddButton(); } catch (e) { console.warn('[hd] подавленное исключение', e); } });
    });
  };

  // Keep the canvas scroll position across re-renders: the graph itself is now
  // updated in place, so the viewport must not jump either.
  const baseRender = render;
  render = function(){
    const wrap = document.getElementById('canvasWrapper');
    const left = wrap ? wrap.scrollLeft : 0;
    const top = wrap ? wrap.scrollTop : 0;
    const result = baseRender.apply(this, arguments);
    if (wrap) { wrap.scrollLeft = left; wrap.scrollTop = top; }
    requestAnimationFrame(() => {
      if (!wrap) return;
      if (wrap.scrollLeft !== left) wrap.scrollLeft = left;
      if (wrap.scrollTop !== top) wrap.scrollTop = top;
    });
    return result;
  };

  // Typing in the question text must not rebuild the canvas.
  if (typeof updateText === 'function') {
    /* v269 (производительность): левая панель перерисовывалась на каждое
       нажатие клавиши, то есть полный innerHTML-реsет списка разделов и
       вопросов плюс новый layout. Печатание даёт несколько input-событий в
       кадр, поэтому перерисовка склеивалась до одного раза за кадр.
       v286: перерисовки списка больше нет вовсе. В строке вопроса меняется
       только подпись (.q-text), поэтому правим её точечно — так заодно не
       рушится инлайн-переименование раздела в шапке левой панели и ничего не
       «прыгает» при быстром наборе. */
    updateText = function(value){
      const q = typeof getSel === 'function' ? getSel() : null;
      if (!q) return;
      q.text = value;
      const node = nodeForQuestion(q.id);
      if (node) {
        const editor = node.querySelector('.node-question-editor');
        if (editor && document.activeElement !== editor) editor.value = value;
        const sub = node.querySelector('.node-sublabel');
        if (sub) sub.textContent = value || 'Введите текст вопроса';
      }
      /* Подпись в списке: строка есть, только когда раздел развёрнут, — этого
         достаточно, свернутый раздел текст не показывает. */
      const row = document.querySelector(`#sectionList .question-item[data-question-id="${q.id}"] .q-text`);
      if (row) row.textContent = value || 'Введите текст вопроса';
      try { scheduleSvg?.(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
      try { window.updateSectionBounds?.(q.sectionId); } catch (e) { console.warn('[hd] подавленное исключение', e); }
    };
  }

  // While a link is being dragged out, only its preview path is repainted; rebuilding
  // every committed arrow on each mousemove made the whole graph flicker.
  const baseScheduleSvg = scheduleSvg;
  scheduleSvg = function(){
    if (window.__hdConnecting && typeof window.__hdRefreshPreview === 'function') {
      if (window.__hdRefreshPreview()) return;
    }
    baseScheduleSvg();
  };

  // v227: сетка холста управляется настройкой кабинета архитектора
  // («Настройки → Холст и черновики → Сетка холста»); по умолчанию включена,
  // поэтому прежнее поведение «сетка всегда видна» не меняется. Отдельного
  // переключателя на странице конструктора по-прежнему нет.
  function hdGridPreference(){
    try{
      return typeof hdCreatorSettingEnabled==='function'?hdCreatorSettingEnabled('canvasGrid'):true;
    }catch(e){return true}
  }
  function keepGridOn(){
    try { gridEnabled = hdGridPreference(); } catch (e) { console.warn('[hd] подавленное исключение', e); }
    const wrap = document.getElementById('canvasWrapper');
    if (wrap) wrap.classList.toggle('grid-off', !gridEnabled);
    const stage = document.getElementById('canvasStage');
    if (stage) stage.classList.toggle('grid-on', gridEnabled);
  }
  keepGridOn();
  if (typeof toggleGrid === 'function') {
    toggleGrid = function(){ keepGridOn(); };
  }

  document.addEventListener('DOMContentLoaded',()=>{
    keepGridOn();
    setupTextareas();
    /* v269 (производительность): наблюдатель за всем body вызывал
       setupTextareas+polishPanel на каждую пачку мутаций — при перерисовке
       холста это десятки querySelectorAll по всему документу в одном кадре.
       Теперь пачки склеиваются в один rAF-проход; результат тот же, но
       один раз на кадр. */
    let polishQueued=false;
    const observer=new MutationObserver(records=>{
      /* v270: перерисовка слоя связей (#svgLayer.innerHTML на каждом кадре
         перетаскивания) — не повод обходить весь документ: textarea и поля
         правой панели там не меняются. */
      if(records.every(r=>r.target&&r.target.closest&&r.target.closest('#svgLayer')))return;
      if(polishQueued)return;
      polishQueued=true;
      const run=()=>{polishQueued=false;setupTextareas();polishPanel();};
      if(typeof requestAnimationFrame==='function')requestAnimationFrame(run);
      else setTimeout(run,16);
    });observer.observe(document.body,{childList:true,subtree:true});
    const list=document.getElementById('startSectionsList');if(list){list.style.maxHeight='260px';list.style.overflowY='auto';list.style.display='flex';list.style.flexDirection='column';list.style.gap='8px';}
    document.addEventListener('click',e=>{
      const block=e.target.closest('.section-canvas-block');
      if(!block||e.target.closest('.section-connect-port,.section-input-port,.port-dot'))return;
      const sid=Number(block.dataset.sectionId);if(!sid)return;
      openSectionSettings(sid);
    });
    document.addEventListener('input',e=>{
      if(e.target?.closest?.('.node-option-editor'))syncAnswerAddButton();
    });
  });
})();

/* ================= v232 — сужение левой и правой панели конструктора ================= */
/* Разделитель между панелью и холстом с обеих сторон. Ширина хранится в
   CSS-переменных --hd-left-w / --hd-right-w на .builder-main и в localStorage
   (healthdiary_builder_panels_v1), иначе !important-ширины из css/04:652 не
   перебить. Тянуть мышью по горизонтали; ←/→ — шаг 18 px (Shift — 32 px),
   двойной клик / Home / Enter — сброс к прежним 287.5 и 310.5 px. Ширины
   клампятся так, чтобы холсту осталось не меньше 320 px. CSS-часть — блок
   v232 в css/08-medical-dialogs-and-final-overrides.css. */
(function(){
  if(!document.body || document.body.dataset.page !== 'builder') return;
  const KEY='healthdiary_builder_panels_v1';
  const DEFAULT_LEFT=287.5, DEFAULT_RIGHT=310.5;
  const LEFT_MIN=220, LEFT_MAX=520, RIGHT_MIN=240, RIGHT_MAX=600;
  const HANDLE_W=9, CANVAS_MIN=320;
  const state={ left:DEFAULT_LEFT, right:DEFAULT_RIGHT };

  function mainEl(){ return document.querySelector('.builder-main'); }
  function panel(side){ const el=mainEl(); return el?el.querySelector(':scope > .'+side):null; }
  function isCollapsed(side){
    const el=mainEl(); if(!el) return false;
    return el.classList.contains(side==='left'?'panel-left-collapsed':'panel-right-collapsed');
  }
  function effective(side){ return isCollapsed(side)?48:(side==='left'?state.left:state.right); }
  function clampSide(side,value){
    const el=mainEl();
    const total=(el&&el.clientWidth)||1200;
    const absMin=side==='left'?LEFT_MIN:RIGHT_MIN;
    const absMax=side==='left'?LEFT_MAX:RIGHT_MAX;
    const share=side==='left'?.4:.45;
    const room=total-effective(side==='left'?'right':'left')-HANDLE_W*2-CANVAS_MIN;
    const hi=Math.min(absMax,Math.floor(total*share),Math.max(absMin,room));
    const lo=Math.min(absMin,hi);
    return Math.round(Math.min(Math.max(Number(value)||lo,lo),hi)*10)/10;
  }
  function readStored(){
    try{
      const raw=localStorage.getItem(KEY);
      if(!raw) return null;
      const data=JSON.parse(raw)||{};
      const left=Number(data.left), right=Number(data.right);
      return { left:Number.isFinite(left)&&left>0?left:null, right:Number.isFinite(right)&&right>0?right:null };
    }catch(e){ return null; }
  }
  // Ширина по умолчанию приходит из CSS (блок v232 в css/08): 287.5/310.5 px,
  // а до 1000 px — прежние «поджатые» 264.5/287.5 px. Читаем её до первой записи
  // inline-переменных, чтобы не затирать значения media query.
  function cssDefault(side){
    const el=mainEl();
    if(!el||typeof getComputedStyle!=='function') return null;
    const raw=getComputedStyle(el).getPropertyValue(side==='left'?'--hd-left-w':'--hd-right-w').trim();
    const value=parseFloat(raw);
    return Number.isFinite(value)&&value>0?value:null;
  }
  function read(){
    const stored=readStored();
    if(stored&&stored.left) state.left=stored.left;
    if(stored&&stored.right) state.right=stored.right;
  }
  function save(){
    try{ localStorage.setItem(KEY,JSON.stringify({left:state.left,right:state.right})); }catch (e) { console.warn('[hd] подавленное исключение', e); }
  }
  function normalise(){
    state.left=clampSide('left',state.left);
    state.right=clampSide('right',state.right);
  }
  function apply(){
    const el=mainEl(); if(!el) return;
    el.style.setProperty('--hd-left-w',state.left+'px');
    el.style.setProperty('--hd-right-w',state.right+'px');
    document.querySelectorAll('.hd-panel-resizer').forEach(handle=>{
      const side=handle.dataset.side;
      handle.setAttribute('aria-valuenow',String(Math.round(effective(side))));
      handle.setAttribute('aria-valuemin',String(side==='left'?LEFT_MIN:RIGHT_MIN));
      handle.setAttribute('aria-valuemax',String(side==='left'?LEFT_MAX:RIGHT_MAX));
    });
    // Геометрия связей считается от getBoundingClientRect, поэтому после смены
    // ширины панели перерисовываем SVG-слой.
    requestAnimationFrame(()=>{ try{ if(typeof renderSvg==='function') renderSvg(); }catch (e) { console.warn('[hd] подавленное исключение', e); } });
  }
  function setWidth(side,value,persist){
    state[side]=clampSide(side,value);
    if(persist!==false) save();
    apply();
  }
  function resetWidths(){
    state.left=clampSide('left',DEFAULT_LEFT);
    state.right=clampSide('right',DEFAULT_RIGHT);
    save();
    apply();
  }
  function createHandle(side){
    const handle=document.createElement('div');
    handle.className='hd-panel-resizer';
    handle.dataset.side=side;
    handle.setAttribute('role','separator');
    handle.setAttribute('aria-orientation','vertical');
    handle.setAttribute('aria-label',side==='left'?'Ширина левой панели':'Ширина правой панели');
    handle.tabIndex=0;
    return handle;
  }
  function ensureHandles(){
    const el=mainEl(); if(!el) return;
    const left=panel('left'), right=panel('right');
    if(!left||!right) return;
    if(!el.querySelector(':scope > .hd-panel-resizer[data-side="left"]')) left.after(createHandle('left'));
    if(!el.querySelector(':scope > .hd-panel-resizer[data-side="right"]')) right.before(createHandle('right'));
    bindHandles();
  }
  function bindHandles(){
    document.querySelectorAll('.hd-panel-resizer').forEach(handle=>{
      if(handle.dataset.hdBound) return;
      handle.dataset.hdBound='1';
      handle.addEventListener('dragstart',e=>e.preventDefault());
      handle.addEventListener('mousedown',e=>{
        if(e.button!==0) return;
        e.preventDefault(); e.stopPropagation();
        const side=handle.dataset.side, startX=e.clientX, startW=effective(side);
        handle.classList.add('is-dragging');
        document.body.classList.add('hd-panel-resizing');
        const move=ev=>{
          const dx=ev.clientX-startX;
          setWidth(side, side==='left'?startW+dx:startW-dx, false);
        };
        const up=()=>{
          document.removeEventListener('mousemove',move);
          document.removeEventListener('mouseup',up);
          handle.classList.remove('is-dragging');
          document.body.classList.remove('hd-panel-resizing');
          save();
          apply();
        };
        document.addEventListener('mousemove',move);
        document.addEventListener('mouseup',up);
      });
      handle.addEventListener('dblclick',e=>{ e.preventDefault(); resetWidths(); });
      handle.addEventListener('keydown',e=>{
        const side=handle.dataset.side;
        const step=e.shiftKey?32:18;
        if(e.key==='ArrowLeft'||e.key==='ArrowRight'){
          e.preventDefault();
          const dir=e.key==='ArrowRight'?1:-1;
          setWidth(side, side==='left'?effective(side)+dir*step:effective(side)-dir*step);
        }else if(e.key==='Home'||e.key==='Enter'||e.key===' '){
          e.preventDefault();
          resetWidths();
        }
      });
    });
  }
  function boot(){
    if(!mainEl()) return;
    const stored=readStored();
    if(stored&&stored.left) state.left=stored.left; else state.left=cssDefault('left')||DEFAULT_LEFT;
    if(stored&&stored.right) state.right=stored.right; else state.right=cssDefault('right')||DEFAULT_RIGHT;
    normalise();
    ensureHandles();
    apply();
  }
  if(document.readyState==='loading') document.addEventListener('DOMContentLoaded',boot);
  else boot();
  window.addEventListener('resize',()=>{ normalise(); apply(); });

  // Повторный вход в конструктор возвращает сохранённую ширину панелей.
  const baseEnterBuilder=window.enterBuilder;
  if(typeof baseEnterBuilder==='function'){
    window.enterBuilder=function(){
      const result=baseEnterBuilder.apply(this,arguments);
      try{ read(); normalise(); ensureHandles(); apply(); }catch (e) { console.warn('[hd] подавленное исключение', e); }
      return result;
    };
  }
  // При сворачивании/разворачивании панели обновляем aria и видимость разделителя.
  const baseToggleBuilderPanel=window.toggleBuilderPanel;
  if(typeof baseToggleBuilderPanel==='function'){
    window.toggleBuilderPanel=function(side){
      const result=baseToggleBuilderPanel.apply(this,arguments);
      try{ apply(); }catch (e) { console.warn('[hd] подавленное исключение', e); }
      return result;
    };
  }
})();

/* ================= v233 — перестановка разделов и переименование по номеру ================= */
/* Раздел тащится за «грип» .section-drag собственным MIME
   application/x-hd-section (id раздела), text/plain не заполняется — иначе
   старые drop-обработчики вопросов в renderList (js/app-builder-core.js)
   приняли бы раздел за вопрос. Обработчики висят на document в фазе
   перехвата: они срабатывают раньше dragover/drop на .section-head и
   .structure-section (те гасят событие через stopPropagation и работают
   только с text/plain) и на время перетаскивания раздела полностью их
   перекрывают. Порядок массива sections меняет moveSectionBefore(), там же
   render() и тост; вопросы привязаны к q.sectionId и не меняются.
   Индикатор вставки — классы drop-before/drop-after на .structure-section
   (css/08, блок v233); .drop-target остаётся за перетаскиванием вопроса. */
(function(){
  const SECTION_MIME = 'application/x-hd-section';
  let dragSectionId = null;

  const hasSectionMime = e => {
    try { return !!e.dataTransfer && [...e.dataTransfer.types].includes(SECTION_MIME); }
    catch (err) { return false; }
  };
  const sectionWrapOf = node => (node && node.closest ? node.closest('.structure-section') : null);
  const sectionIdOf = wrap => {
    const input = wrap ? wrap.querySelector('.section-head input[data-section-id]') : null;
    return input ? Number(input.dataset.sectionId) : NaN;
  };
  const clearDropMarks = () => {
    document.querySelectorAll('.structure-section.drop-before,.structure-section.drop-after')
      .forEach(el => el.classList.remove('drop-before', 'drop-after'));
  };
  const clearDragState = () => {
    dragSectionId = null;
    document.body.classList.remove('hd-section-dragging');
    document.querySelectorAll('.section-drag.dragging').forEach(el => el.classList.remove('dragging'));
    clearDropMarks();
  };

  document.addEventListener('dragstart', e => {
    const grip = e.target && e.target.closest ? e.target.closest('.section-drag') : null;
    if (!grip) return;
    const id = Number(grip.dataset.sectionId);
    if (!Number.isFinite(id)) return;
    dragSectionId = id;
    grip.classList.add('dragging');
    document.body.classList.add('hd-section-dragging');
    try {
      e.dataTransfer.effectAllowed = 'move';
      e.dataTransfer.setData(SECTION_MIME, String(id));
    } catch (err) { console.warn('[hd] подавленное исключение', err); }
  }, true);

  document.addEventListener('dragover', e => {
    if (!dragSectionId || !hasSectionMime(e)) return;
    const wrap = sectionWrapOf(e.target);
    if (!wrap) { clearDropMarks(); return; }
    e.preventDefault();
    e.stopPropagation();
    try { e.dataTransfer.dropEffect = 'move'; } catch (err) { console.warn('[hd] подавленное исключение', err); }
    const rect = wrap.getBoundingClientRect();
    const after = e.clientY > rect.top + rect.height / 2;
    clearDropMarks();
    wrap.classList.toggle('drop-before', !after);
    wrap.classList.toggle('drop-after', after);
  }, true);

  document.addEventListener('drop', e => {
    if (!hasSectionMime(e)) return;
    const wrap = sectionWrapOf(e.target);
    if (!wrap) { clearDragState(); return; }
    e.preventDefault();
    e.stopPropagation();
    let id = 0;
    try { id = Number(e.dataTransfer.getData(SECTION_MIME)); } catch (err) { console.warn('[hd] подавленное исключение', err); }
    if (!Number.isFinite(id) || !id) id = dragSectionId;
    const targetId = sectionIdOf(wrap);
    const rect = wrap.getBoundingClientRect();
    const after = e.clientY > rect.top + rect.height / 2;
    clearDragState();
    if (id && Number.isFinite(targetId) && typeof moveSectionBefore === 'function') {
      moveSectionBefore(id, targetId, after);
    }
  }, true);

  document.addEventListener('dragend', () => {
    if (dragSectionId != null) clearDragState();
  }, true);

  // Клавиатура на грипе: ↑/↓ — на один раздел, Home/End — в начало/конец.
  // После render() DOM списка новый, поэтому moveSectionBy/moveSectionToEdge
  // сами возвращают фокус на грип по data-section-id.
  document.addEventListener('keydown', e => {
    const grip = e.target && e.target.closest ? e.target.closest('.section-drag') : null;
    if (!grip) return;
    const id = Number(grip.dataset.sectionId);
    if (!Number.isFinite(id)) return;
    const keys = ['ArrowUp', 'ArrowDown', 'Home', 'End'];
    if (!keys.includes(e.key)) return;
    e.preventDefault();
    e.stopPropagation();
    if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
      if (typeof moveSectionBy === 'function') moveSectionBy(id, e.key === 'ArrowDown' ? 1 : -1);
    } else if (typeof moveSectionToEdge === 'function') {
      moveSectionToEdge(id, e.key === 'End' ? 'end' : 'start');
    }
  }, true);
})();

/* ================= v236 — перенос карточки вопроса между разделами на холсте ================= */
/* Жалоба тестировщика: вопрос переезжает в другой раздел только через
   выпадающий список «Раздел» в правой панели. Теперь карточку .node можно
   тащить мышью и бросить над рамкой другого раздела: пока её тащат, рамка под
   курсором получает класс .is-question-drop-target, на отпускании вопрос
   переходит в этот раздел.

   Устройство. IIFE обёрнут вокруг эффективных onDragMove/endDrag: этот файл
   подключается последним, поэтому к моменту выполнения в onDragMove лежит
   обёртка из js/app-analytics-and-platform.js (живое расширение рамки раздела,
   updateSectionBounds), а обёртка зовёт её дальше. Тела базовых функций
   не переписаны, ссылки сохранены. `dragging` ставит базовый startDragNode
   (js/app-builder-core.js): он вычисляет offsetX/offsetY и вешает слушатели
   document mousemove/mouseup на глобальные onDragMove/endDrag. Обёртка
   слушателей не добавляет и не снимает, а базовый endDrag снимает их по тем же
   глобальным именам — в момент вызова там уже наша обёртка, поэтому
   removeEventListener снимает ровно зарегистрированную ссылку (рекурсии нет:
   captured previousEndDrag — это исходная функция, а не обёртка).

   Целевой раздел считается геометрией, а не elementFromPoint: рамки
   .section-canvas-block лежат под карточками (z-index), а тащащаяся карточка
   всегда находится под курсором, поэтому elementFromPoint().closest(
   '.section-canvas-block') вернул бы null. Рамки и карточки позиционируются в
   координатах вёрстки #canvasStage (position:relative; масштаб — transform:
   scale(zoom), а offsetLeft/offsetTop трансформом не масштабируются), поэтому
   точка курсора переводится в координаты холста так же, как в базовом
   onDragMove: (clientX - rect.left)/zoom. Своя рамка исключена по data-section-id.

   «Реально тащили» — смещение курсора больше 4 px от точки mousedown (точку
   запоминает capture-слушатель ниже): обычный клик по карточке её выделяет и
   ничего не переносит.

   Перенос повторяет правила moveQuestionToSection (js/app-builder-core.js):
   q.sectionId, входящие связи из других разделов отменяются тем же фильтром,
   тот же текст тоста, свёрнутый раздел в левой панели разворачивается.
   Отличие — координаты: карточка встаёт туда, куда её бросили, но без
   наложений. Сначала пробуется сама точка броска (подтянутая в рамку), при
   пересечении с другой карточкой этого раздела ищется ближайшее свободное
   место рядом: вправо по строке шагом ≈ карточка + зазор 65 px, когда справа
   от рамки места нет — следующая строка ниже (высота карточки + 32 px), как в
   раскладке импорта; после render() рамка раздела растягивается под новую
   карточку. Порог пересечения — 1 экранный px, т.е. в координатах холста
   1/zoom. Своя рамка, пустое место холста, создание связи (tempConnection) и
   перетаскивание раздела целиком (safeSectionDrag) не затронуты. */
(function(){
  const MIN_DRAG_PX = 4;    // меньше этого смещения — клик, а не перетаскивание
  const CARD_PAD = 14;      // отступ карточки от края рамки после подтяжки
  const LABEL_INSET = 56;   // подпись раздела занимает верхние ~51 px рамки
  const FRAME_SIDE_PAD = 36; // внутренний боковой отступ рамки (SECTION_SIDE_PAD в геометрии)
  const DRAG_CLASS = 'is-question-drop-target';

  const NUM = value => Number(value) || 0;

  let press = null;          // {x, y} — точка mousedown на карточке
  let dropTargetId = null;   // id раздела под курсором
  let lastPoint = null;      // последняя точка курсора в координатах холста

  function stagePoint(e){
    const stage = document.getElementById('canvasStage');
    if(!stage || !e || typeof e.clientX !== 'number') return null;
    const rect = stage.getBoundingClientRect();
    const z = Number(zoom) || 1;
    return { x: (e.clientX - rect.left) / z, y: (e.clientY - rect.top) / z };
  }

  // Точка в координатах холста → рамка чужого раздела или null.
  function frameAt(point, ownSectionId){
    if(!point) return null;
    const blocks = document.querySelectorAll('#canvasStage .section-canvas-block[data-section-id]');
    let best = null, bestArea = Infinity;
    for(let i = 0; i < blocks.length; i++){
      const block = blocks[i];
      const width = block.offsetWidth, height = block.offsetHeight;
      if(width <= 0 || height <= 0) continue;
      const id = NUM(block.dataset.sectionId);
      if(!id || id === ownSectionId) continue;
      const left = block.offsetLeft, top = block.offsetTop;
      if(point.x < left || point.x > left + width || point.y < top || point.y > top + height) continue;
      // Вложенные рамки не рисуются, но при перекрытии от старых черновиков
      // берём меньшую — она «лежит сверху».
      const area = width * height;
      if(area < bestArea){ bestArea = area; best = block; }
    }
    return best;
  }

  function clearDropTargets(){
    document.querySelectorAll('#canvasStage .section-canvas-block.' + DRAG_CLASS)
      .forEach(el => el.classList.remove(DRAG_CLASS));
  }

  function setDropTarget(block){
    const id = block ? NUM(block.dataset.sectionId) : 0;
    if(id === dropTargetId && (!block || block.classList.contains(DRAG_CLASS))) return dropTargetId;
    dropTargetId = id || null;
    clearDropTargets();
    if(block) block.classList.add(DRAG_CLASS);
    return dropTargetId;
  }

  function movedEnough(e){
    if(!press || !e || typeof e.clientX !== 'number') return false;
    const dx = e.clientX - press.x, dy = e.clientY - press.y;
    return dx * dx + dy * dy > MIN_DRAG_PX * MIN_DRAG_PX;
  }

  // Размер карточки. Для перемещаемой берём её DOM, для остальных — тоже DOM,
  // с теми же фолбэками, что у геометрии рамок (HD_NODE_WIDTH / hdNodeCardHeight).
  function sizeOf(q){
    const node = document.querySelector('.node[data-id="' + q.id + '"]');
    return {
      w: node ? node.offsetWidth : (typeof HD_NODE_WIDTH === 'number' ? HD_NODE_WIDTH : 285),
      h: node ? node.offsetHeight : (typeof hdNodeCardHeight === 'function' ? hdNodeCardHeight(q) : 200)
    };
  }

  // Точка броска, подтянутая внутрь рамки раздела и не наезжающая на подпись.
  // Рамка может быть уже карточки — тогда прижимаем к левому/верхнему краю.
  // Возвращает кандидата, координаты вопроса не меняет.
  function clampInsideFrame(x, y, block, size){
    const stage = document.getElementById('canvasStage');
    /* v253: координаты карточек немасштабированные, поэтому границы холста
       берём из scrollWidth (layout-экстент), а не из offsetWidth: при
       transform: scale zoom < 100 % offsetWidth занижен. */
    const stageW = stage ? (stage.scrollWidth || stage.offsetWidth) : 2400;
    const stageH = stage ? (stage.scrollHeight || stage.offsetHeight) : 1800;
    const left = block.offsetLeft + CARD_PAD;
    const right = block.offsetLeft + block.offsetWidth - CARD_PAD - size.w;
    const top = block.offsetTop + LABEL_INSET;
    const bottom = block.offsetTop + block.offsetHeight - CARD_PAD - size.h;
    return {
      x: Math.min(Math.max(10, Math.max(left, Math.min(right, NUM(x)))), Math.max(10, stageW - size.w - 10)),
      y: Math.min(Math.max(10, Math.max(top, Math.min(bottom, NUM(y)))), Math.max(10, stageH - size.h - 10))
    };
  }

  // Пересечение с другими карточками раздела. Порог — 1 экранный px: в
  // координатах холста он равен 1/zoom, поэтому на 40 % касание в 2 px холста
  // ещё не считается наложением.
  function overlapsAny(x, y, size, others){
    const tol = 1 / (Number(zoom) || 1);
    for(let i = 0; i < others.length; i++){
      const o = others[i];
      const ox = Math.min(x + size.w, o.x + o.w) - Math.max(x, o.x);
      const oy = Math.min(y + size.h, o.y + o.h) - Math.max(y, o.y);
      if(ox > tol && oy > tol) return true;
    }
    return false;
  }

  // Свободное место для брошенной карточки. Сначала сама точка броска; если она
  // занята — идём вправо по строке (шаг как у импорта: 285 + зазор ≈ 350), а
  // когда справа от рамки места нет — следующая строка ниже (высота карточки +
  // 32 px). Строки продолжаются и ниже текущей рамки: после render() рамка
  // раздела растянется под новую карточку. Свободного места не нашлось —
  // остаётся точка броска (лучше наложение, чем потерянный перенос).
  function freeSpot(x, y, block, size, others){
    const start = clampInsideFrame(x, y, block, size);
    if(!overlapsAny(start.x, start.y, size, others)) return start;
    const stage = document.getElementById('canvasStage');
    const stageW = stage ? (stage.scrollWidth || stage.offsetWidth) : 2400;
    const stageH = stage ? (stage.scrollHeight || stage.offsetHeight) : 1800;
    const frameLeft = block.offsetLeft + FRAME_SIDE_PAD;
    const frameRight = block.offsetLeft + block.offsetWidth - FRAME_SIDE_PAD;
    const stepX = Math.max(size.w + 65, 350);   // карточка 285 + зазор 65 — шаг раскладки импорта
    const stepY = size.h + 32;                  // тот же зазор между рядами, что в импорте
    for(let row = 0; row < 40; row++){
      const candidateY = start.y + row * stepY;
      if(candidateY + size.h > stageH - 10) break;
      let candidateX = row === 0 ? start.x : frameLeft;
      for(let col = 0; col < 40; col++){
        if(candidateX + size.w > stageW - 10) break;
        // Первый кандидат строки — точка броска (уже внутри рамки). Дальше по
        // строке идём только пока карточка влезает в рамку; правый край рамки
        // достигнут — спускаемся на следующую строку.
        if(col > 0 && candidateX + size.w > frameRight) break;
        if(!overlapsAny(candidateX, candidateY, size, others)) return { x: candidateX, y: candidateY };
        candidateX += stepX;
      }
    }
    return start;
  }

  // Перенос в раздел перетаскиванием карточки. v254: раскладку, порядок в
  // модели, отмену входящих связей и тост целиком делает
  // moveQuestionToSection() из app-builder-core.js — раздел-приёмник и
  // раздел-источник раскладываются ровным рядом, поэтому карточки не
  // накладываются, а исходная рамка уменьшается. Прежнее «поставить в точку
  // броска» давало наложения и оставляло пустое место в разделе-источнике.
  function dropIntoSection(q, block){
    const targetId = NUM(block.dataset.sectionId);
    const target = sections.find(s => NUM(s.id) === targetId);
    if(!q || !target || NUM(q.sectionId) === targetId) return false;
    if(typeof moveQuestionToSection === 'function'){
      return moveQuestionToSection(q.id, targetId, true) !== undefined;
    }
    return false;
  }

  // Точка нажатия для порога «клик или перетаскивание». Слушатель только
  // читает событие: preventDefault/stopPropagation не вызываются, жест дальше
  // обрабатывает базовый startDragNode.
  document.addEventListener('mousedown', e => {
    press = null;
    lastPoint = null;
    const node = e.target && e.target.closest ? e.target.closest('.node') : null;
    if(!node) return;
    // Порты и ручки связи — жест создания связи, а не переноса карточки.
    if(e.target.closest('.port-dot,.port-in,.port-out-top,.node-connect-zone,.node-connect-handle')) return;
    press = { x: e.clientX, y: e.clientY };
  }, true);

  /* Подсветка раздела под курсором. Вызывается после базовой (и
     аналитической) редакции onDragMove, поэтому рамка своего раздела уже
     растянута под карточку, а рамки остальных стоят на месте. */
  if(typeof onDragMove === 'function'){
    const previousOnDragMove = onDragMove;
    /* v270 (производительность): frameAt() читает геометрию всех рамок, а
       подсветка нужна только на отрисованном кадре. Склеиваем в один rAF-проход:
       раньше на каждое mousemove приходился полный обход рамок. */
    let dropRaf = 0;
    onDragMove = function(e){
      previousOnDragMove(e);
      if(!dragging){
        // Обычное движение мыши или чужая связь: подсветку не держим.
        if(!tempConnection) setDropTarget(null);
        lastPoint = null;
        return;
      }
      if(tempConnection) return;   // создание связи — не вмешиваемся
      lastPoint = stagePoint(e);
      if(!lastPoint || !movedEnough(e)){ setDropTarget(null); return; }
      if(dropRaf) return;
      const raf = typeof requestAnimationFrame === 'function'
        ? requestAnimationFrame
        : (fn => setTimeout(fn, 16));
      dropRaf = raf(() => {
        dropRaf = 0;
        if(typeof dragging === 'undefined' || !dragging || tempConnection || !lastPoint) return;
        const q = questions.find(x => NUM(x.id) === NUM(dragging.id));
        if(q) setDropTarget(frameAt(lastPoint, NUM(q.sectionId)));
      });
    };
  }

  /* Отпускание мыши. Сначала фиксируем кандидата, затем всегда вызываем
     базовый endDrag (он сбрасывает dragging и снимает слушатели), и только
     потом, если карточку реально тащили и рамка под курсором чужая,
     переносим вопрос — render() внутри dropIntoSection перестроит холст. */
  if(typeof endDrag === 'function'){
    const previousEndDrag = endDrag;
    endDrag = function(e){
      let q = null, block = null;
      const moved = movedEnough(e);
      if(dragging && !tempConnection){
        q = questions.find(x => NUM(x.id) === NUM(dragging.id)) || null;
        if(q && moved){
          const point = stagePoint(e) || lastPoint;
          block = frameAt(point, NUM(q.sectionId));
        }
      }
      press = null;
      lastPoint = null;
      setDropTarget(null);
      previousEndDrag(e);
      if(q && block) dropIntoSection(q, block);
    };
  }
})();

/* ================= v237 — мультивыбор вопросов в левой панели и перенос в раздел ================= */
/* Жалоба тестировщика: в левой панели нельзя выделить несколько вопросов и
   перенести их в нужный раздел. Сам мультивыбор (чекбоксы, Ctrl/Shift-клик,
   состояние и массовый перенос) живет в js/app-builder-core.js, блок v237:
   строки .question-item получают чекбокс .q-check, а dragstart выделенной
   группы пишет JSON id в MIME application/x-hd-questions. Здесь — только
   панель действий, которую renderList() перерисовкой #sectionList не задевает.

   Панель .hd-qmulti создаётся один раз между .structure-actions и #sectionList
   и переиспользуется: renderList() перерисовывает только содержимое
   #sectionList, поэтому открытый список разделов не схлопывается и фокус в
   нём не теряется от каждой перерисовки списка. Когда выделение пустое, панель
   скрыта ([hidden]); элементы count/select обновляет hdRenderQuestionMultiPanel,
   её вызывает renderList() в конце и только по факту изменения (счётчик
   обновляется всегда, <option> — при смене списка разделов). «Перенести» зовёт
   hdMoveQuestionsToSection: один render(), карточки встают ниже существующих
   карточек раздела, тост «Перенесено N вопросов в «Раздел»». «Снять выделение»
   чистит множество и перерисовывает список. */
(function(){
  const list=document.getElementById('sectionList');
  if(!list||!list.parentNode)return;                       /* create.html — панели нет */
  if(document.getElementById('hdQuestionMultiPanel'))return; /* повторная загрузка */
  const panel=document.createElement('div');
  panel.className='hd-qmulti';
  panel.id='hdQuestionMultiPanel';
  panel.hidden=true;
  panel.setAttribute('role','region');
  panel.setAttribute('aria-label','Массовый перенос выбранных вопросов');
  panel.innerHTML='<div class="hd-qmulti-head"><span class="hd-qmulti-count" role="status" aria-live="polite">Выбрано 0</span><button class="hd-qmulti-clear" type="button">Снять выделение</button></div><div class="hd-qmulti-row"><label class="hd-qmulti-target-wrap"><span class="hd-qmulti-target-label">Раздел</span><select class="hd-qmulti-target" aria-label="Раздел, в который перенести выбранные вопросы"></select></label><button class="hd-qmulti-move" type="button">Перенести</button></div>';
  list.parentNode.insertBefore(panel,list);
  const countEl=panel.querySelector('.hd-qmulti-count');
  const select=panel.querySelector('.hd-qmulti-target');
  const clearBtn=panel.querySelector('.hd-qmulti-clear');
  const moveBtn=panel.querySelector('.hd-qmulti-move');
  let lastSignature='';
  let wasVisible=false;

  const sync=()=>{
    if(typeof hdPruneQuestionSelection!=='function'||typeof hdGetSelectedQuestionIds!=='function'||typeof hdDefaultMoveTargetSectionId!=='function')return;
    hdPruneQuestionSelection();
    const ids=hdGetSelectedQuestionIds();
    const visible=ids.length>0;
    const justOpened=visible&&!wasVisible;
    wasVisible=visible;
    panel.hidden=!visible;
    countEl.textContent='Выбрано '+ids.length;
    if(!visible)return;
    const signature=sections.map(s=>s.id+'|'+s.title).join('\n');
    if(signature!==lastSignature){
      lastSignature=signature;
      const previous=select.value;
      select.innerHTML=sections.map(s=>`<option value="${s.id}">${escapeHtml(s.title)}</option>`).join('');
      select.value=(!justOpened&&previous&&sections.some(s=>String(s.id)===String(previous)))?previous:String(hdDefaultMoveTargetSectionId(ids));
    }else if(justOpened){
      select.value=String(hdDefaultMoveTargetSectionId(ids));
    }
  };
  window.hdRenderQuestionMultiPanel=sync;
  clearBtn.addEventListener('click',()=>{
    if(typeof hdClearQuestionSelection==='function')hdClearQuestionSelection();
    if(typeof renderList==='function')renderList();
  });
  moveBtn.addEventListener('click',()=>{
    const ids=typeof hdGetSelectedQuestionIds==='function'?hdGetSelectedQuestionIds():[];
    const sid=Number(select.value);
    if(!ids.length||!sid)return;
    if(typeof hdMoveQuestionsToSection==='function')hdMoveQuestionsToSection(ids,sid);
  });
  sync();
})();

/* ================= v242 — статус доступности на кнопке без замка ==========
 * П.3: у кнопки «Доступ: закрытый/публичный» в .structure-actions левой панели
 * убран эмодзи-замок (builder.html). Уровень доступа теперь показывает точка
 * .access-builder-dot, а её цвет берётся из атрибута data-access на самой
 * кнопке. Здесь — единственное место, которое этот атрибут выставляет:
 * при загрузке страницы, при выборе опции в модалке (.access-option) и после
 * сохранения доступа в черновик. surveyMeta.access читается через
 * hdNormalizeAccessLevel (тот же нормализатор, что у модалки), поэтому текст
 * подсказки и точка всегда совпадают с моделью. CSS — блок v242 в css/08. */
(function(){
  if(!document.body || document.body.dataset.page!=='builder') return;

  function accessLevel(){
    try{
      if(typeof hdNormalizeAccessLevel==='function') return hdNormalizeAccessLevel(surveyMeta && surveyMeta.access);
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
    return 'closed';
  }
  function accessLabel(level){
    try{
      if(typeof hdAccessLevelLabel==='function') return hdAccessLevelLabel(level);
    }catch (e) { console.warn('[hd] подавленное исключение', e); }
    return level==='public'?'Публичный':'Закрытый';
  }
  function syncAccessButton(){
    const btn=document.querySelector('.structure-actions .access-builder-btn');
    if(!btn) return;
    const level=accessLevel();
    const label=accessLabel(level);
    btn.dataset.access=level;
    btn.title='Текущий доступ: «'+label+'». Нажмите, чтобы изменить';
    btn.setAttribute('aria-label','Доступ: '+label+'. Изменить доступность опроса');
  }
  window.hdSyncAccessButton=syncAccessButton;

  /* Опции в модалке обновляют surveyMeta.access сразу (selectAccessOption),
     поэтому точку обновляем тем же кликом: обёртки над существующими
     функциями, тела не переписаны. */
  if(typeof selectAccessOption==='function'){
    const baseSelectAccessOption=selectAccessOption;
    selectAccessOption=function(btn){baseSelectAccessOption.apply(this,arguments);syncAccessButton();};
  }
  if(typeof saveAccessSettings==='function'){
    const baseSaveAccessSettings=saveAccessSettings;
    saveAccessSettings=function(){baseSaveAccessSettings.apply(this,arguments);syncAccessButton();};
  }
  document.addEventListener('DOMContentLoaded',syncAccessButton);
  setTimeout(syncAccessButton,60);
  setTimeout(syncAccessButton,500);
  setTimeout(syncAccessButton,1600);
})();

/* ================= v242 — разделы не наезжают при росте рамки ==============
 * П.5. Рамка раздела .section-canvas-block не имеет своей ручки-ресайза: она
 * выводится из карточек раздела (.node, просветы 36/64/12 px). Поэтому
 * «растянуть раздел» можно только контентом — потянув карточку вниз, добавив
 * вариант ответа, картинку, вопрос или импорт. Рамка при этом растёт вниз, а
 * следующий раздел оставался на месте: рамки накладывались, карточки и
 * подпись нижнего раздела оказывались под чужой рамкой, а связи шли сквозь
 * неё (это и было видно в headless-проверке: rect нижнего раздела пересекался
 * с rect верхнего).
 *
 * Правило одно для всех путей роста: если нижняя граница раздела переходит
 * верхнюю границу следующего раздела и они пересекаются по горизонтали,
 * следующий раздел и все, что ниже него, сдвигаются вниз ровно настолько,
 * чтобы между рамками остался зазор SECTION_GAP. Сдвиг пишется в модель
 * (q.y вопросов) и в DOM, поэтому попадает в черновик, JSON-экспорт и undo —
 * снимок истории (.builderHistory) берётся на mousedown, до жеста.
 *
 * Два режима одной и той же функции:
 *  1) live — пока тянется карточка. Перед каждым расчётом разделы
 *     возвращаются к позициям на момент mousedown (baseline), затем раскладка
 *     раздвигается заново по текущим рамкам. Поэтому если увести карточку
 *     обратно наверх, нижние разделы вернутся вместе с ней — за один жест
 *     «лестницы» не остаётся.
 *  2) commit — после renderNodes и после любого роста контента (вариант
 *     ответа, картинка, вопрос, импорт). Разделы только сдвигаются вниз.
 *
 * При уменьшении рамки разделы НЕ схлопываются вверх — осознанный выбор:
 * модель не отличает зазор, оставшийся от роста контента, от зазора, который
 * пользователь оставил сам, поэтому автоматический подъём ломал бы ручную
 * позицию и дёргал холст при удалении варианта ответа. Единственный «подъём»
 * — возврат к baseline внутри того же жеста перетаскивания. Раздел, который
 * растянули и потом сжали, можно поднять вручную: перетаскивание раздела
 * (startSafeSectionDrag) по-прежнему запрещает наложения.
 *
 * Связи после сдвига пересчитывает существующий
 * hdScheduleConnectionsRedraw(true); js/builder-connection-routing.js не
 * правился (стрелки стабилизированы). */
(function(){
  if(!document.body || document.body.dataset.page!=='builder') return;
  const GAP=16;          // зазор между рамками (как SECTION_OVERLAP_GAP в этом файле)
  const EPS=2;           // порог, чтобы не двигать раздел на 1 px округления
  let pushing=false;
  let dragBase=null;
  let commitPending=false;

  const num=value=>Number(value)||0;
  function stageEl(){return document.getElementById('canvasStage')}
  function blockEl(id){return document.querySelector('#canvasStage .section-canvas-block[data-section-id="'+num(id)+'"]')}
  function nodeEl(id){return document.querySelector('#canvasStage .node[data-id="'+num(id)+'"]')}
  function ownedQuestions(id){
    return (typeof questions!=='undefined'?questions:[]).filter(q=>num(q.sectionId)===num(id));
  }

  // Рамки в координатах холста: offset-величины не масштабируются transform:scale.
  function frameList(){
    const stage=stageEl();
    if(!stage) return [];
    return [...stage.querySelectorAll('.section-canvas-block[data-section-id]')]
      .map(el=>({el,id:num(el.dataset.sectionId),left:el.offsetLeft,top:el.offsetTop,w:el.offsetWidth,h:el.offsetHeight}))
      .filter(f=>f.id&&f.w>0&&f.h>0)
      .sort((a,b)=>a.top-b.top||a.left-b.left);
  }

  function applyShift(frame,dy){
    if(!frame||!(dy>=1)) return false;
    const qs=ownedQuestions(frame.id);
    if(!qs.length){
      // Пустой раздел: его позиция живёт только в style (модель её не хранит).
      frame.el.style.top=Math.round(frame.top+dy)+'px';
      return true;
    }
    qs.forEach(q=>{
      q.y=num(q.y)+dy;
      const node=nodeEl(q.id);
      if(node) node.style.top=q.y+'px';
    });
    try{window.updateSectionBounds?.(frame.id)}catch (e) { console.warn('[hd] подавленное исключение', e); }
    return true;
  }

  /* Один проход раздвижки. skipId — раздел, который нельзя двигать (его
     карточку сейчас тянут), но который сам может раздвигать нижние. */
  function pushPass(skipId){
    if(pushing) return 0;
    const frames=frameList();
    if(frames.length<2) return 0;
    pushing=true;
    let moved=0;
    try{
      const delta=new Map();
      for(let i=0;i<frames.length;i++){
        const up=frames[i];
        const upBottom=up.top+up.h+(delta.get(up.id)||0);
        for(let j=i+1;j<frames.length;j++){
          const lo=frames[j];
          if(skipId&&lo.id===skipId) continue;
          const horizontal=lo.left<up.left+up.w && up.left<lo.left+lo.w;
          if(!horizontal) continue;
          const loTop=lo.top+(delta.get(lo.id)||0);
          const need=(upBottom+GAP)-loTop;
          if(need>EPS) delta.set(lo.id,(delta.get(lo.id)||0)+need);
        }
      }
      if(!delta.size) return 0;
      const byId=new Map(frames.map(f=>[f.id,f]));
      delta.forEach((dy,id)=>{if(applyShift(byId.get(id),dy))moved++});
    }finally{pushing=false}
    if(moved){
      try{window.hdScheduleConnectionsRedraw?.(true)}catch (e) { console.warn('[hd] подавленное исключение', e); }
    }
    return moved;
  }
  window.hdSectionsPushDown=()=>pushPass(null);

  /* Отложенный проход нужен там, где высота карточки меняется на следующем
     кадре (редакторы вариантов добавляются после render): рамка к этому
     моменту становится окончательной. */
  function scheduleCommit(){
    if(commitPending) return;
    commitPending=true;
    const run=()=>{
      commitPending=false;
      if(typeof dragging!=='undefined'&&dragging) return;
      pushPass(null);
    };
    if(typeof requestAnimationFrame==='function') requestAnimationFrame(run);
    else setTimeout(run,32);
  }

  // baseline жеста + возврат к нему перед каждым кадром перетаскивания.
  function captureDragBase(node){
    if(typeof questions==='undefined') return null;
    const q=questions.find(x=>num(x.id)===num(node.dataset.id));
    if(!q) return null;
    return {
      dragId:num(q.id),
      skipId:num(q.sectionId),
      ys:questions.map(x=>({id:num(x.id),y:num(x.y)})),
      frames:frameList().map(f=>({id:f.id,top:f.top}))
    };
  }
  function restoreDragBase(){
    if(!dragBase) return;
    const baseYs=new Map(dragBase.ys.map(e=>[e.id,e.y]));
    questions.forEach(q=>{
      if(num(q.id)===dragBase.dragId) return;      // тянущуюся карточку не трогаем
      const base=baseYs.get(num(q.id));
      if(base==null) return;
      if(num(q.y)!==base){
        q.y=base;
        const node=nodeEl(q.id);
        if(node) node.style.top=base+'px';
      }
    });
    frameList().forEach(f=>{
      if(f.id===dragBase.skipId) return;
      if(!ownedQuestions(f.id).length){
        const base=dragBase.frames.find(x=>x.id===f.id);
        if(base&&Math.abs(base.top-f.top)>0.5) f.el.style.top=base.top+'px';
        return;
      }
      try{window.updateSectionBounds?.(f.id)}catch (e) { console.warn('[hd] подавленное исключение', e); }
    });
  }

  if(typeof onDragMove==='function'){
    const previousOnDragMove=onDragMove;
    /* v270 (производительность): restoreDragBase+pushPass перекладывают соседние
       карточки и читают offset-геометрию рамок. Раньше это шло на каждое
       mousemove; теперь — один проход на кадр, результат тот же. */
    let pushRaf=0;
    onDragMove=function(e){
      previousOnDragMove(e);
      if(typeof dragging==='undefined'||!dragging) return;
      if(!dragBase) return;
      if(pushRaf) return;
      const raf = typeof requestAnimationFrame === 'function'
        ? requestAnimationFrame
        : (fn => setTimeout(fn, 16));
      pushRaf = raf(() => {
        pushRaf = 0;
        if(typeof dragging==='undefined'||!dragging||!dragBase) return;
        restoreDragBase();
        pushPass(dragBase.skipId);
      });
    };
  }
  if(typeof endDrag==='function'){
    const previousEndDrag=endDrag;
    endDrag=function(e){
      previousEndDrag(e);           // сбрасывает dragging и снимает слушатели
      dragBase=null;
      pushPass(null);               // финальная раскладка жеста
    };
  }

  document.addEventListener('mousedown',e=>{
    const node=e.target&&e.target.closest?e.target.closest('#canvasStage .node'):null;
    if(!node){ dragBase=null; return; }
    if(e.target.closest('.port-dot,.port-out-top,.port-in,.node-connect-zone,.node-connect-handle')){
      dragBase=null; return;          // жест создания связи, не переноса карточки
    }
    dragBase=captureDragBase(node);
  },true);
  document.addEventListener('mouseup',()=>{
    if(dragBase&&(typeof dragging==='undefined'||!dragging)) dragBase=null;
  },true);

  if(typeof renderNodes==='function'){
    const previousRenderNodes=renderNodes;
    renderNodes=function(){
      const result=previousRenderNodes.apply(this,arguments);
      try{pushPass(null)}catch (e) { console.warn('[hd] подавленное исключение', e); }
      scheduleCommit();
      return result;
    };
  }

  if(typeof window.updateSectionBounds==='function'){
    const baseUpdateSectionBounds=window.updateSectionBounds;
    window.updateSectionBounds=function(sectionId){
      const result=baseUpdateSectionBounds.apply(this,arguments);
      scheduleCommit();
      return result;
    };
  }
})();

/* ================= v242 — переименование раздела прямо на холсте ===========
 * П.6. Подпись раздела .section-canvas-label была pointer-events:none, поэтому
 * нажатие на номер/название уходило в рамку и начинало перетаскивание всего
 * раздела. Теперь подпись кликабельна (css/08, блок v242):
 *   — нажатие не тащит раздел (рамка остаётся перетаскиваемой за любое место
 *     вне подписи);
 *   — по клику (мышь не сдвинулась больше 4 px) название открывается
 *     inline-полем .section-canvas-rename вместо <b>;
 *   — Enter и blur сохраняют, Esc отменяет и возвращает прежнее название;
 *   — сохранение идёт существующим renameSection(): модель sections[].title,
 *     правая панель, левая панель (renderList) и подпись на холсте
 *     (renderNodes) обновляются одним вызовом;
 *   — undo: снимок истории делается на mousedown до правки
 *     (captureBuilderHistory), поэтому «Отменить» возвращает прежнее название.
 * Подпись также фокусируется с клавиатуры (Enter/F2 — редактирование). */
(function(){
  if(!document.body || document.body.dataset.page!=='builder') return;
  const EDIT_CLASS='section-canvas-rename';
  const MIN_DRAG_PX=4;
  let press=null;
  let editor=null;

  const num=value=>Number(value)||0;
  function sectionIdOf(label){
    const block=label&&label.closest?label.closest('.section-canvas-block'):null;
    return block?num(block.dataset.sectionId):NaN;
  }
  function titleOf(sid){
    const list=typeof sections!=='undefined'?sections:[];
    const s=list.find(x=>num(x.id)===num(sid));
    return s?String(s.title||''):'';
  }
  function labelForSection(sid){
    const labels=document.querySelectorAll('#canvasStage .section-canvas-label');
    for(let i=0;i<labels.length;i++){
      if(sectionIdOf(labels[i])===num(sid)) return labels[i];
    }
    return null;
  }
  function markSelected(sid){
    document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
      block.classList.toggle('selected-section',num(block.dataset.sectionId)===num(sid));
    });
    document.querySelectorAll('#canvasStage .section-canvas-label').forEach(label=>{
      label.classList.toggle('selected-section-label',sectionIdOf(label)===num(sid));
    });
  }

  /* Подпись кликабельна и служит РУЧКОЙ перетаскивания раздела (v264).
     Раньше нажатие на подпись просто гасилось, чтобы клик открывал
     переименование, — и раздел можно было тащить только за саму рамку, а она
     почти целиком занята карточками, так что «свободного» места практически
     нет. Теперь:
       — mousedown на подписи запоминает точку (это делает обработчик ниже) и
         снимок истории для «Отменить»;
       — пока курсор не сдвинулся больше 4 px, перетаскивание НЕ начинается,
         поэтому дрожание мыши на клике не двигает раздел;
       — как только сдвиг больше 4 px, вызывается тот же startSectionDrag
         (builder-section-connection-geometry.js), что и для рамки: едут и
         карточки, и рамка, позиции пишутся в модель, стрелки перерисовываются;
       — mouseup без сдвига открывает переименование (обработчик ниже). */
  let labelDragGuard=null;
  function cancelLabelDragGuard(){
    if(!labelDragGuard)return;
    document.removeEventListener('mousemove',labelDragGuard.move,true);
    document.removeEventListener('mouseup',labelDragGuard.up,true);
    labelDragGuard=null;
  }
  function beginLabelDrag(e,block){
    cancelLabelDragGuard();
    const startX=e.clientX,startY=e.clientY;
    const state={};
    state.move=ev=>{
      if(!ev||!Number.isFinite(ev.clientX))return;
      const dx=ev.clientX-startX, dy=ev.clientY-startY;
      if(dx*dx+dy*dy<MIN_DRAG_PX*MIN_DRAG_PX)return;
      cancelLabelDragGuard();
      const drag=window.startSectionDrag;
      if(typeof drag!=='function')return;
      try{
        drag({target:block,currentTarget:block,button:0,clientX:startX,clientY:startY,preventDefault:()=>{},stopPropagation:()=>{}});
        /* Догоняем курсор: жест уже начался со сдвигом, а обработчик
           перетаскивания ждёт собственный mousemove. */
        document.dispatchEvent(new MouseEvent('mousemove',{bubbles:true,clientX:ev.clientX,clientY:ev.clientY}));
      }catch (error) { console.warn('[hd] подавленное исключение', error); }
    };
    state.up=()=>cancelLabelDragGuard();
    labelDragGuard=state;
    document.addEventListener('mousemove',state.move,true);
    document.addEventListener('mouseup',state.up,true);
  }
  function guardSectionLabelPress(){
    document.querySelectorAll('#canvasStage .section-canvas-block').forEach(block=>{
      const current=block.onmousedown;
      if(typeof current!=='function'||current.__hdLabelGuard) return;
      const guarded=function(e){
        if(e.target&&e.target.closest&&e.target.closest('.section-canvas-label')){
          if(e.button!=null&&e.button!==0)return current.call(this,e);
          e.preventDefault();
          beginLabelDrag(e,block);
          return;
        }
        return current.call(this,e);
      };
      guarded.__hdLabelGuard=true;
      block.onmousedown=guarded;
    });
    document.querySelectorAll('#canvasStage .section-canvas-label').forEach(label=>{
      if(label.dataset.hdRenameHint==='1') return;
      label.dataset.hdRenameHint='1';
      label.setAttribute('role','button');
      label.setAttribute('tabindex','0');
      label.title='Перетащите, чтобы переместить раздел. Нажмите, чтобы переименовать';
    });
  }

  function detachEditor(){
    if(!editor) return null;
    const state=editor;
    editor=null;
    state.input.removeEventListener('keydown',onEditorKey);
    state.input.removeEventListener('blur',onEditorBlur);
    return state;
  }
  function restoreTitle(state){
    const text=state.original&&state.original.trim()?state.original.trim():('Раздел '+state.sid);
    const b=document.createElement('b');
    b.textContent=text;
    if(state.input.isConnected) state.input.replaceWith(b);
  }
  function finishRename(commit){
    const state=detachEditor();
    if(!state) return;
    const value=String(state.input.value==null?'':state.input.value).trim();
    if(commit&&value&&value!==state.original.trim()&&typeof renameSection==='function'){
      renameSection(state.sid,value);   // модель + левая панель + холст
      return;
    }
    restoreTitle(state);
  }
  function onEditorKey(e){
    if(e.key==='Enter'){e.preventDefault();e.stopPropagation();finishRename(true);}
    else if(e.key==='Escape'){e.preventDefault();e.stopPropagation();finishRename(false);}
    else if(e.key==='Tab'){finishRename(true);}
  }
  function onEditorBlur(){
    /* Первый blur сразу после открытия — это тот же клик по подписи, а не уход
       пользователя: возвращаем фокус в поле. */
    const state=editor;
    const now=typeof performance!=='undefined'?performance.now():Date.now();
    if(state&&now-renameOpenedAt<160){
      const input=state.input;
      const refocus=()=>{
        if(!editor||editor.input!==input||!input.isConnected)return;
        try{input.focus({preventScroll:true})}catch (err) { console.warn('[hd] подавленное исключение', err); }
      };
      if(typeof requestAnimationFrame==='function')requestAnimationFrame(refocus);
      else setTimeout(refocus,0);
      return;
    }
    finishRename(true);
  }

  function startRename(sid){
    if(editor) finishRename(false);
    const label=labelForSection(sid);
    if(!label) return false;
    const bold=label.querySelector('b');
    if(!bold) return false;
    const original=titleOf(sid);
    const input=document.createElement('input');
    input.type='text';
    input.className=EDIT_CLASS;
    input.value=original;
    input.maxLength=120;
    input.spellcheck=false;
    input.autocomplete='off';
    input.setAttribute('aria-label','Название раздела');
    input.style.width=Math.max(96,Math.min(280,((original||'Раздел').length+3)*8))+'px';
    bold.replaceWith(input);
    editor={sid:num(sid),label,input,original};
    input.addEventListener('keydown',onEditorKey);
    input.addEventListener('blur',onEditorBlur);
    input.addEventListener('mousedown',e=>e.stopPropagation());
    input.addEventListener('click',e=>e.stopPropagation());
    try{input.focus({preventScroll:true});input.select()}catch (e) { console.warn('[hd] подавленное исключение', e); }
    return true;
  }
  window.hdStartCanvasSectionRename=startRename;

  document.addEventListener('mousedown',e=>{
    const target=e.target;
    if(target&&target.closest&&target.closest('.'+EDIT_CLASS)) return;
    const label=target&&target.closest?target.closest('#canvasStage .section-canvas-label'):null;
    if(!label){ press=null; return; }
    const sid=sectionIdOf(label);
    if(!Number.isFinite(sid)){ press=null; return; }
    press={x:e.clientX,y:e.clientY,sid};
    try{if(typeof captureBuilderHistory==='function')captureBuilderHistory()}catch (err) { console.warn('[hd] подавленное исключение', err); }
  },true);

  /* v264: редактор открывается на mouseup (как в v242), но первый blur после
     открытия игнорируется и фокус возвращается.
     Причина: вслед за mouseup браузер досылает click, а click по неинтерактивной
     подписи снимает фокус с только что созданного input. Без этой защиты вместо
     редактора был «мигающий» input: он появлялся и в том же кадре закрывался
     (blur → finishRename), поэтому переименование по клику выглядело сломанным.
     Окно 160 мс — это тот же жест; намеренный уход фокуса позже закрывает
     редактор как обычно. */
  let renameOpenedAt=0;
  document.addEventListener('mouseup',e=>{
    const current=press;
    press=null;
    if(!current) return;
    const dx=(Number.isFinite(e.clientX)?e.clientX:current.x)-current.x;
    const dy=(Number.isFinite(e.clientY)?e.clientY:current.y)-current.y;
    if(dx*dx+dy*dy>MIN_DRAG_PX*MIN_DRAG_PX) return;   // это не клик
    try{selectedSectionId=current.sid;selectedQuestionId=null}catch (err) { console.warn('[hd] подавленное исключение', err); }
    markSelected(current.sid);
    try{if(typeof renderPanel==='function')renderPanel()}catch (err) { console.warn('[hd] подавленное исключение', err); }
    (window.hdStartCanvasSectionRename||startRename)(current.sid);
    renameOpenedAt=typeof performance!=='undefined'?performance.now():Date.now();
  },true);

  document.addEventListener('keydown',e=>{
    if(e.key!=='Enter'&&e.key!=='F2') return;
    const label=e.target&&e.target.closest?e.target.closest('#canvasStage .section-canvas-label'):null;
    if(!label) return;
    e.preventDefault();
    const sid=sectionIdOf(label);
    if(!Number.isFinite(sid)) return;
    try{if(typeof captureBuilderHistory==='function')captureBuilderHistory()}catch (err) { console.warn('[hd] подавленное исключение', err); }
    startRename(sid);
  });

  if(typeof renderNodes==='function'){
    const previousRenderNodes=renderNodes;
    renderNodes=function(){
      const result=previousRenderNodes.apply(this,arguments);
      try{guardSectionLabelPress()}catch (e) { console.warn('[hd] подавленное исключение', e); }
      return result;
    };
  }
  document.addEventListener('DOMContentLoaded',()=>{try{guardSectionLabelPress()}catch (e) { console.warn('[hd] подавленное исключение', e); }});
  setTimeout(()=>{try{guardSectionLabelPress()}catch (e) { console.warn('[hd] подавленное исключение', e); }},120);
})();

/* ================= v272 — порог повторного прохождения убран из правой панели =========
 * До v271 порог повторного прохождения вопроса настраивался здесь: у выбранного
 * вопроса в правой панели был блок «Порог для повторного прохождения» (v255,
 * [data-hd-repeat-threshold], поля q.repeatThresholdMode / q.repeatThreshold).
 * С v271 порог задаётся в расписании прохождений — в карточке периода и в дне
 * тестирования (кнопка «Настроить расписание»); настройка в панели вопроса стала
 * дублем, и поле убрано совсем — ни в адаптивном, ни в обычном режиме.
 *
 * Совместимость. Старые определения читаются как есть: hdNormalizeRepeatThresholds
 * (app-builder-core.js) больше не переписывает q.repeatThreshold/repeatThresholdMode,
 * поэтому сохранение опроса не добавляет и не меняет эти ключи — серверный контракт
 * SurveyRepeatSelector продолжает их получать, если они были в определении.
 */


/* ================= v271 — «Расписание прохождений» (адаптивный режим) =================
 * Что это. В адаптивном опросе (`meta.repeatMode === 'adaptive'`) врач задаёт не
 * один «период полного опроса», а расписание: сколько дней пациент проходит все
 * вопросы, сколько — только то, что ниже нормы, сколько — итоговый опрос.
 *
 * Как устроено окно. Пустое состояние: пояснение «Расписание пока не задано…» и
 * две кнопки — «Добавить период» и «Добавить день тестирования», рядом готовые
 * наборы «Неделя» / «Месяц». Каждый период — одна строка «Длительность, дней ·
 * Показывать · дни 1–7»; для «Только ниже нормы» и «Итогового опроса» под ней
 * строка «Норма», селект «Вопросы определяются по тестированию» и свёрнутый блок
 * «Отдельные вопросы». Никаких вкладок, «день с/по» и ручных диапазонов: начало
 * периода — следующий день после предыдущего, длина цикла — сумма длительностей.
 *
 * v272 — «День тестирования». Второй вид элемента того же списка: карточка
 * «День · Тестирование» с собственной нормой и «Отдельными вопросами», но без
 * длительности (всегда один день) и без выбора типа. Порядок в списке общий
 * хронологический, новый элемент добавляется в конец; дни пересчитываются по
 * длительностям, тестирование добавляет ровно 1 день в общую сумму. В карточке
 * периода появился селект «Вопросы определяются по тестированию»: «Нет (по
 * последним ответам)» или один из дней тестирования СТРОГО РАНЬШЕ периода
 * (sourceTestId). Если раньше периода тестирований нет, селект отключён и
 * подсказывает «Сначала добавьте день тестирования выше».
 *
 * Формат (строгий контракт с backend-сессией, не меняется, кроме v272):
 *   { anchoring:'cycle'|'calendar', cycleDays:N,
 *     blocks:[ { id:'b1', fromDay:1, toDay:7,
 *                kind:'full'|'below'|'review'|'pause'|'test',
 *                uniformThreshold:true,
 *                threshold:{mode:'percent'|'absolute', value:40},
 *                questionThresholds:{'<questionId>':{mode:'percent'|'absolute',value:3}},
 *                include:'all'|'below'|'selected',
 *                questionIds:[1,2], affectsNext:true, patientTitle:'Все вопросы',
 *                sourceTestId:'b2'|null } ] }
 * У дня тестирования fromDay === toDay и sourceTestId нет; у периода
 * sourceTestId — id тестового блока строго выше (null — «Нет»). Остальные ключи
 * не менялись, планы без kind:"test"/sourceTestId читаются как раньше.
 * fromDay/toDay вычисляются из длительностей и всегда идут подряд, поэтому
 * пересечений и «дырок» в плане не бывает, а cycleDays = сумма длительностей.
 *
 * v276 — три изменения окна.
 *   1. Перестановка. На каждой карточке (и периода, и дня тестирования) стоят
 *      кнопки «↑»/«↓»: обычные <button> с aria-label «Переместить выше/ниже»,
 *      работают и с клавиатуры. Кнопка у края списка отключена. Перестановка
 *      меняет элемент с соседом, дальше recalcDays раскладывает дни подряд,
 *      полоса обзора и «Итого» перерисовываются. Ссылка периода на
 *      тестирование, ставшая неверной (тестирование оказалось НИЖЕ периода),
 *      снимается с мягким предупреждением: иначе RepeatPlan.checkSources
 *      отклонил бы сохранение («тестирование должно заканчиваться строго
 *      раньше периода»).
 *   2. Календарный режим покрывает месяц. Дни — числа месяца, «Итого» —
 *      «весь месяц (длина текущего месяца: 28/29/30/31)». Если сумма
 *      длительностей меньше длины месяца, последний период продлевается до
 *      последнего дня месяца: в окне подпись «дни 22–31 · до конца месяца»,
 *      в payload последний блок получает toDay = длине месяца и cycleDays =
 *      длине месяца. Это укладывается в контракт RepeatPlan (cycleDays 7..90,
 *      дни 1..31, fromDay <= toDay, блоки не пересекаются). День тестирования
 *      не продлевается никогда — у kind:"test" backend требует ровно один день;
 *      если расписание кончается тестированием, покрытие месяца не навязывается.
 *      В режиме «Дни цикла» всё как раньше: cycleDays = сумма длительностей.
 *   3. Блок проверки больше не показывает положительной надписи «Проверка
 *      пройдена…»: нет ошибок и предупреждений — блок пуст и скрыт
 *      (.hdsch-issues:empty). Ошибки и предупреждения остались.
 *
 * v277 — перестановка перетаскиванием (кнопки ↑/↓ остались как альтернатива).
 *   1. У каждой карточки появилась ручка ⋮⋮ (span.hdsch-grip, draggable=true,
 *      title/aria-label «Перетащите, чтобы изменить порядок», aria-grabbed).
 *      Карточка целиком НЕ draggable: тянуть можно только за ручку, dragstart
 *      по полям/селектам/выделенному тексту гасится preventDefault — иначе при
 *      вводе в поле вместо набора текста начинался бы перенос карточки.
 *   2. Плашки .hdsch-chip в полосе обзора тоже draggable: бросок на другую
 *      плашку переставляет блок в тот же порядок (левее/правее середины по X).
 *   3. Позиция вставки: для карточек — половина карточки по Y (верхняя —
 *      «перед», нижняя — «после»), для плашек — половина по X. Цель подсвечена
 *      .is-drop-before/.is-drop-after, источник — .hdsch-dragging (полупрозрачный).
 *      Бросок вставляет блок на новую позицию и дальше идут общие механизмы:
 *      recalcDays, renderBody, сброс невалидных sourceTestId с предупреждением.
 *   4. Фокус: после броска — на ручке перемещённой карточки (и после dragend,
 *      если браузер сбросил фокус). Esc во время перетаскивания отменяет только
 *      жест — окно не закрывается и план не меняется.
 *
 * Чтение и запись. `surveyMeta.repeatPlan` уже есть в определении: GET
 * /api/constructor/surveys/{id} → definition.meta.repeatPlan (meta раскладывается
 * в surveyMeta в router.js / app-creation-flow.js), черновик
 * (healthdiary_builder_payload_v1, healthdiary_builder_recovery_v120 и
 * healthdiary_create_draft_v1) несёт те же meta. План пишется только при реальном
 * изменении (v234): открыть и закрыть окно без правок — версия не создаётся.
 * Пустой план в meta не добавляется; «Очистить расписание» удаляет ключ.
 *
 * Пресеты (только по клику): «Неделя» — 1 день все вопросы, 5 дней только ниже
 * нормы (50 %), 1 день итоговый опрос (20 %), итого 7 дней. «Месяц» — тот же
 * набор четыре раза, итого 28 дней. Пресеты дней тестирования не добавляют и
 * не переключают отсчёт: выбранный «Календарные дни» сохраняется (v276).
 *
 * Проверка. Блокирующие ошибки — пустая длительность, пустая норма (в том числе
 * у дня тестирования) и источник вопросов не из раннего тестирования; итог больше
 * 90 дней (или 31 дня в календарном режиме). Мягкое предупреждение — нет ни
 * одного периода «Все вопросы», нулевые баллы у вариантов и снятая ссылка на
 * тестирование после перестановки (v276).
 *
 * v281 — четыре правки окна и норм.
 *   1. Закрытие не теряет правки. Крестик «×», Esc и клик по фону идут через
 *      closeWithAutosave: изменённый план сохраняется тем же путём, что и
 *      «Сохранить» (persistPlan → toPayload → surveyMeta.repeatPlan), затем окно
 *      закрывается и показывается тост «Изменения расписания сохранены». Без
 *      правок окно закрывается молча. Если сохранить нельзя (пустая норма,
 *      итог меньше 7 дней и т.п.) — окно остаётся открытым с ошибками в блоке
 *      проверки. «Отмена» в подвале — единственный путь «закрыть без
 *      сохранения» (подсказка об этом стоит в title и aria-label).
 *   2. У дня тестирования появился набор вопросов прямо на карточке:
 *      «Все вопросы» / «Только ниже нормы» (include: all|below). При «Все
 *      вопросах» строка «Норма» и «Отдельные вопросы» скрыты, норма не
 *      требуется проверкой, questionThresholds в payload не пишутся.
 *   3. Направление нормы: threshold.direction и questionThresholds[qid].direction
 *      — «меньше» (less, по умолчанию) или «больше» (greater). Ключ уходит в
 *      payload явно; backend проверяет его как less|greater
 *      (RepeatPlan.Threshold). Подпись чипа полосы обзора зависит от
 *      направления: «выше нормы 40 %» вместо «ниже нормы 40 %».
 *   4. Окно стало шире и выше (1180 × min(92vh,900px)): внутренние области
 *      (список периодов, список вопросов) получили больше места по вертикали,
 *      на 390 px остаётся прежняя мобильная раскладка.
 */
(function(){
  if(typeof document==='undefined'||!document.body||document.body.dataset.page!=='builder')return;

  const MAX_TOTAL=90;
  const MAX_CAL_DAYS=31;
  const MAX_DURATION=90;
  const KINDS=['full','below','review','pause'];
  /* v272: «День тестирования» — отдельный вид элемента расписания. Он не
     выбирается в селекте типа периода: у тестового дня своя карточка, своя
     норма и всегда одна длительность. */
  const TEST_KIND='test';
  const INCLUDES=['all','below','selected'];
  const PATIENT_TITLES=['Все вопросы','Короткое прохождение','Недельный обзор','Контрольный срез','Месячный срез'];
  const KIND_LABELS={full:'Все вопросы',below:'Только ниже нормы',review:'Итоговый опрос',pause:'Пауза'};
  const KIND_DEFAULT_TITLE={full:'Все вопросы',below:'Короткое прохождение',review:'Контрольный срез',pause:'Все вопросы',test:'Контрольный срез'};
  const INCLUDE_LABELS={all:'Все вопросы',below:'Только ниже нормы',selected:'Только выбранные'};
  const MODE_LIMITS={percent:{min:1,max:100},absolute:{min:0,max:1000}};
  /* v281: направление нормы. «меньше» (по умолчанию) — в набор попадают
     вопросы, где балл НИЖЕ нормы, «больше» — где выше. Ключ совпадает с
     контрактом backend: RepeatPlan.Threshold(mode, value, direction), где
     direction проверяется как less|greater. Направление есть и у общей нормы
     периода (threshold.direction), и у «своей» нормы вопроса
     (questionThresholds[qid].direction). */
  const DIR_LESS='less';
  const DIR_GREATER='greater';
  const DIRS=[DIR_LESS,DIR_GREATER];
  /* Подписи сегмента «меньше / больше» и пояснение под нормой. Пояснение
     отвечает на вопрос «что именно попадёт в набор», иначе «меньше» рядом с
     числом ничего не объясняет. */
  const DIR_LABELS={less:'меньше',greater:'больше'};
  const DIR_HINTS={
    less:'Показывать вопросы, где балл ниже нормы',
    greater:'Показывать вопросы, где балл выше нормы'
  };
  /* Настоящая неделя: день 1 — все вопросы, дни 2–6 — только ниже нормы,
     день 7 — итоговый опрос. Итого 7 дней; «Месяц» — четыре такие недели. */
  const PRESET_WEEK=[
    {duration:1,kind:'full',value:50},
    {duration:5,kind:'below',value:50},
    {duration:1,kind:'review',value:20}
  ];
  const PRESET_MONTH_REPEATS=4;
  const EMPTY_STATUS='Расписание не задано — пациент проходит все вопросы каждый день';
  const EYEBROW='Адаптивный режим';
  const TITLE='Расписание прохождений';
  const DESCRIPTION='Что пациент проходит по дням: все вопросы, только то, что ниже нормы, или итоговый опрос.';
  const EMPTY_TEXT='Расписание пока не задано. Сейчас пациент проходит все вопросы каждый день. Добавьте периоды или возьмите готовое.';
  const PRESET_HINT='«Неделя» — 7 дней: 1 день все вопросы, 5 дней только ниже нормы (50 %), 1 день итоговый опрос (20 %). «Месяц» — 28 дней: то же четыре раза.';
  const FOOTER_HINT='Длительность, дней — сколько дней идёт период; следующий начинается сразу после него.';
  /* v276: подсказка календарного режима — объясняет, что дни считаются по
     числам месяца и что последний период продлевается до конца месяца. */
  const FOOTER_HINT_CALENDAR='Календарный отсчёт: дни — числа месяца, расписание покрывает месяц целиком. Если суммарная длительность меньше месяца, последний период автоматически продлевается до его конца.';

  /* Рабочее состояние окна: план-черновик, раскрытые блоки, поиск по вопросам. */
  let tlState=null;
  /* v277: состояние перетаскивания. dragState живёт от dragstart до dragend/drop,
     cancelDrag взводит Esc (бросок не применяется), pendingGripFocus — id блока,
     чью ручку надо вернуть в фокус после dragend. */
  const DRAG_HINT='Перетащите, чтобы изменить порядок';
  let dragState=null;
  let dragCancelled=false;
  let pendingGripFocus=null;

  /* ── мелкие помощники ─────────────────────────────────────────── */
  function lang(){return typeof hdLang==='function'?hdLang():'ru'}
  function tr(text){return typeof hdT==='function'?hdT(text):text}
  function clone(value){return JSON.parse(JSON.stringify(value))}
  function pluralWord(n,one,few,many){
    if(typeof plural==='function')return plural(n,one,few,many);
    return n===1?one:many;
  }
  function daysWord(n){return pluralWord(n,'день','дня','дней')}
  function periodsWord(n){return pluralWord(n,'период','периода','периодов')}
  function pointsWord(n){return pluralWord(n,'балл','балла','баллов')}
  function numberOrNull(value){
    const text=String(value==null?'':value).trim();
    if(!text)return null;
    const n=Math.round(Number(text));
    return Number.isFinite(n)?n:null;
  }
  function clampThreshold(mode,value){
    const limits=MODE_LIMITS[mode]||MODE_LIMITS.percent;
    const n=Math.round(Number(value));
    if(!Number.isFinite(n))return limits.min;
    return Math.min(limits.max,Math.max(limits.min,n));
  }
  function modeOf(value){return value==='absolute'?'absolute':'percent'}
  /* v281: направление нормы из произвольного значения. Принимает и сам порог
     ({mode,value,direction}), и строку: неизвестное значение — «меньше», как
     у планов без ключа direction (совместимость со старыми планами). */
  function directionOf(raw){
    const source=raw&&typeof raw==='object'?raw.direction:raw;
    return String(source==null?'':source).trim().toLowerCase()===DIR_GREATER?DIR_GREATER:DIR_LESS;
  }
  function validDuration(value){
    const n=numberOrNull(value);
    if(n===null)return 1;
    return Math.min(MAX_DURATION,Math.max(1,Math.round(n)));
  }
  function escapeHtmlSafe(value){return typeof escapeHtml==='function'?escapeHtml(value):String(value==null?'':value)}
  function unique(list){
    const out=[];
    (list||[]).forEach(value=>{if(out.indexOf(value)<0)out.push(value)});
    return out;
  }
  function showToastSafe(message){if(typeof showToast==='function')showToast(message)}

  /* ── модель: нормализация, пересчёт дней, payload ─────────────── */
  function emptyPlan(anchoring){
    return {anchoring:anchoring==='calendar'?'calendar':'cycle',cycleDays:0,blocks:[]};
  }
  /* v276 — длина ТЕКУЩЕГО месяца (28/29/30/31). Календарный режим считается
     «по числам месяца», поэтому длина месяца — это и длина цикла расписания,
     и граница, до которой продлевается последний период. Значение берётся из
     локальной даты: в феврале высокосного года 29, в феврале обычного 28.
     Экспортируется как window.hdtlMonthDays — на него опираются проверки. */
  function monthLength(){
    const now=new Date();
    return new Date(now.getFullYear(),now.getMonth()+1,0).getDate();
  }
  /* v276 — календарное покрытие месяца. Требование: расписание в этом режиме
     покрывает месяц целиком. Если суммарная длительность блоков меньше длины
     месяца, последний блок продлевается до последнего дня месяца:
       • в окне подпись «дни 28–31 · до конца месяца»;
       • в payload последний блок получает toDay = длине месяца, а cycleDays
         равен длине месяца — backend-валидатор RepeatPlan принимает это
         (cycleDays 7..90, дни 1..31, fromDay <= toDay, блоки не пересекаются).
     В режиме «Дни цикла» поведение не меняется: длина цикла — сумма
     длительностей. Флаг monthEnd живёт только в состоянии окна и в
     определение не попадает (toPayload собирает ключи явно). */
  function applyCalendarFill(plan){
    const blocks=Array.isArray(plan&&plan.blocks)?plan.blocks:[];
    blocks.forEach(block=>{block.monthEnd=false});
    if(!plan||plan.anchoring!=='calendar'||!blocks.length)return;
    const length=monthLength();
    const last=blocks[blocks.length-1];
    /* День тестирования продлевать нельзя: контракт RepeatPlan требует у
       kind:"test" ровно один день (fromDay === toDay), и payload с
       растянутым тестом сервер отклонил бы (400). Если расписание
       заканчивается тестированием, покрытие месяца не навязываем: дни
       остаются как есть, «Итого» показывает реальную длину. */
    if(last.kind===TEST_KIND)return;
    if(plan.cycleDays<length){
      last.toDay=length;
      last.monthEnd=true;
      plan.cycleDays=length;
    }
  }
  function recalcDays(plan){
    let cursor=1;
    (plan.blocks||[]).forEach(block=>{
      /* День тестирования всегда длится один день — длительность не
         редактируется, поэтому её нельзя «потерять» и при вставке. */
      if(block.kind===TEST_KIND)block.duration=1;
      const duration=validDuration(block.duration);
      block.fromDay=cursor;
      block.toDay=cursor+duration-1;
      cursor=block.toDay+1;
    });
    plan.cycleDays=cursor-1;
    applyCalendarFill(plan);
  }
  function isTestBlock(block){return !!block&&block.kind===TEST_KIND}
  /* Ссылка периода на тестирование. Хранится строкой id тестового блока;
     пусто ('' / null) — «Нет (по последним ответам)». */
  function normalizeSourceTestId(raw){
    const text=String(raw==null?'':raw).replace(/[^A-Za-z0-9_-]/g,'').trim();
    return text||null;
  }
  function byQuestionId(a,b){
    const na=Number(a);
    const nb=Number(b);
    if(Number.isFinite(na)&&Number.isFinite(nb))return na-nb;
    return String(a)<String(b)?-1:1;
  }
  function normalizeThreshold(raw){
    if(!raw||typeof raw!=='object')return {mode:'percent',value:null,direction:DIR_LESS};
    const mode=modeOf(String(raw.mode||'').trim().toLowerCase());
    const value=numberOrNull(raw.value);
    return {mode,value:value===null?null:clampThreshold(mode,value),direction:directionOf(raw)};
  }
  function normalizeQuestionThresholds(raw){
    const out={};
    if(!raw||typeof raw!=='object')return out;
    Object.keys(raw).sort(byQuestionId).forEach(key=>{
      const id=String(key).trim();
      if(!/^\d+$/.test(id))return;
      const entry=raw[key];
      if(!entry||typeof entry!=='object')return;
      const mode=modeOf(String(entry.mode||'').trim().toLowerCase());
      const value=numberOrNull(entry.value);
      out[id]={mode,value:value===null?null:clampThreshold(mode,value),direction:directionOf(entry)};
    });
    return out;
  }
  function normalizeBlock(raw,index){
    const source=raw&&typeof raw==='object'?raw:{};
    let id=String(source.id==null?'':source.id).replace(/[^A-Za-z0-9_-]/g,'').trim();
    if(!id)id='b'+(index+1);
    const from=numberOrNull(source.fromDay);
    const to=numberOrNull(source.toDay);
    let duration=numberOrNull(source.duration);
    if(duration===null&&from!==null&&to!==null&&to>=from)duration=to-from+1;
    if(duration===null)duration=1;
    duration=Math.min(MAX_DURATION,Math.max(1,Math.round(duration)));
    /* v272: kind "test" — день тестирования. Старые планы без него читаются
       как раньше: неизвестный kind по-прежнему становится "full". */
    const kind=source.kind===TEST_KIND?TEST_KIND:(KINDS.indexOf(source.kind)>=0?source.kind:'full');
    if(kind===TEST_KIND)duration=1;
    let include=INCLUDES.indexOf(source.include)>=0?source.include:'below';
    if(kind==='full'||kind==='pause')include='all';
    const title=PATIENT_TITLES.indexOf(source.patientTitle)>=0?source.patientTitle:KIND_DEFAULT_TITLE[kind];
    const questionIds=[];
    (Array.isArray(source.questionIds)?source.questionIds:[]).forEach(value=>{
      const n=Math.round(Number(value));
      if(Number.isFinite(n)&&n>0&&questionIds.indexOf(n)<0)questionIds.push(n);
    });
    questionIds.sort((a,b)=>a-b);
    return {
      id,
      fromDay:0,
      toDay:0,
      duration,
      kind,
      uniformThreshold:source.uniformThreshold!==false,
      threshold:normalizeThreshold(source.threshold),
      questionThresholds:normalizeQuestionThresholds(source.questionThresholds),
      include,
      questionIds,
      affectsNext:source.affectsNext===true,
      patientTitle:title,
      /* У периода — id тестирования, по которому определяются вопросы; у самого
         дня тестирования ссылки нет. Планы без sourceTestId читаются как «Нет». */
      sourceTestId:kind===TEST_KIND?null:normalizeSourceTestId(source.sourceTestId)
    };
  }
  /* План из произвольного объекта: длительности берём из duration или из
     fromDay/toDay (старый формат), затем раскладываем дни подряд. null — плана
     нет (окно показывает пустое состояние). */
  function normalizePlan(raw){
    if(!raw||typeof raw!=='object'||!Array.isArray(raw.blocks)||!raw.blocks.length)return null;
    const anchoring=raw.anchoring==='calendar'?'calendar':'cycle';
    const sources=raw.blocks.map((block,index)=>({block,index}))
      .sort((a,b)=>{
        const fa=numberOrNull(a.block&&a.block.fromDay);
        const fb=numberOrNull(b.block&&b.block.fromDay);
        if(fa!==null&&fb!==null&&fa!==fb)return fa-fb;
        return a.index-b.index;
      })
      .map(item=>item.block);
    const plan={anchoring,cycleDays:0,blocks:[]};
    const used={};
    sources.forEach((source,index)=>{
      const next=normalizeBlock(source,index);
      let id=next.id;
      let suffix=1;
      while(used[id]){id=next.id+'-'+suffix;suffix+=1}
      used[id]=true;
      next.id=id;
      plan.blocks.push(next);
    });
    recalcDays(plan);
    return plan;
  }
  /* threshold.value в payload — всегда число: backend-валидатор RepeatPlan
     отклоняет null. У скрытых периодов «Все вопросы»/«Пауза» норма не
     настраивается, поэтому пустое значение заменяем безопасными 50 %.
     v281: направление пишется ЯВНО и у общей нормы, и у «своих»: backend
     поддерживает direction (less|greater), а явное поле избавляет от
     зависимости от умолчания на сервере. */
  function payloadThreshold(threshold){
    const direction=directionOf(threshold);
    if(!threshold||threshold.value==null)return {mode:'percent',value:50,direction};
    const mode=modeOf(threshold.mode);
    return {mode,value:clampThreshold(mode,threshold.value),direction};
  }
  /* Ссылки плана должны указывать на существующие вопросы: удалённый вопрос
     иначе отклонит сохранение опроса на сервере. */
  function questionIdSet(){
    const set={};
    surveyQuestions().forEach(question=>{set[String(question.id)]=true});
    return set;
  }
  /* План в формате meta.repeatPlan. Ключи и порядок фиксированы: по этой строке
     окно понимает, изменился ли план, и не пишет определение без причины. */
  function toPayload(plan){
    if(!plan||!Array.isArray(plan.blocks)||!plan.blocks.length)return null;
    recalcDays(plan);
    const known=questionIdSet();
    const out={anchoring:plan.anchoring==='calendar'?'calendar':'cycle',cycleDays:plan.cycleDays,blocks:[]};
    plan.blocks.forEach((block,index)=>{
      const thresholdMap={};
      Object.keys(block.questionThresholds||{}).sort(byQuestionId).forEach(key=>{
        const entry=block.questionThresholds[key];
        if(!known[key]||!entry||entry.value==null)return;
        const mode=modeOf(entry.mode);
        thresholdMap[key]={mode,value:clampThreshold(mode,entry.value),direction:directionOf(entry)};
      });
      const kind=block.kind===TEST_KIND?TEST_KIND:(KINDS.indexOf(block.kind)>=0?block.kind:'full');
      const include=INCLUDES.indexOf(block.include)>=0?block.include:'all';
      /* v274: при включённом «едином пороге» индивидуальные нормы не
         отправляем — они остаются в состоянии окна и вернутся, если галочку
         снять. Иначе в определении лежали бы оба набора сразу.
         v281: у дня тестирования с набором «Все вопросы» индивидуальные нормы
         тоже не пишем: поля скрыты, порог ни на что не влияет. */
      const uniform=block.uniformThreshold!==false;
      const payload={
        id:String(block.id),
        fromDay:block.fromDay,
        toDay:block.toDay,
        kind,
        uniformThreshold:uniform,
        threshold:payloadThreshold(block.threshold),
        questionThresholds:(uniform||(kind===TEST_KIND&&include==='all'))?{}:thresholdMap,
        include,
        questionIds:(block.questionIds||[]).filter(value=>known[String(value)]).sort((a,b)=>a-b),
        affectsNext:block.affectsNext===true,
        patientTitle:PATIENT_TITLES.indexOf(block.patientTitle)>=0?block.patientTitle:KIND_DEFAULT_TITLE[kind]||'Все вопросы'
      };
      /* v272: у дня тестирования fromDay === toDay (один день), ссылки на
         тестирование у него нет. У периода sourceTestId — id тестового блока
         строго выше по расписанию; иначе null («Нет»). Ссылку на удалённый или
         более поздний день тестирования в определение не пишем: сервер не
         должен получить несуществующий id, а «Сохранить» без правок — лишнюю
         версию. v274: если период показывает все вопросы, ссылка на
         тестирование ни на что не влияет — не сохраняем её вовсе. */
      if(kind!==TEST_KIND){
        payload.sourceTestId=payload.include!=='all'?validSourceTestId(plan,index,block.sourceTestId):null;
      }
      out.blocks.push(payload);
    });
    return out;
  }
  /* Дни тестирования строго раньше элемента с индексом index. */
  function earlierTests(plan,index){
    const out=[];
    const blocks=plan&&Array.isArray(plan.blocks)?plan.blocks:[];
    for(let i=0;i<index;i+=1){
      if(isTestBlock(blocks[i]))out.push(blocks[i]);
    }
    return out;
  }
  function validSourceTestId(plan,index,value){
    const id=normalizeSourceTestId(value);
    if(!id)return null;
    return earlierTests(plan,index).some(test=>test.id===id)?id:null;
  }
  /* surveyMeta — глобальная переменная конструктора (app-creation-flow.js).
     На других страницах её нет, поэтому читаем через typeof. */
  function surveyMetaSafe(){
    try{return typeof surveyMeta==='object'&&surveyMeta?surveyMeta:null}catch(e){return null}
  }
  function metaPlan(){
    try{return normalizePlan(surveyMetaSafe()&&surveyMetaSafe().repeatPlan)}catch(e){return null}
  }
  function storedPayload(){
    try{const plan=metaPlan();return plan?toPayload(plan):null}catch(e){return null}
  }
  function totalDays(plan){
    let sum=0;
    (plan&&plan.blocks||[]).forEach(block=>{sum+=validDuration(block.duration)});
    return sum;
  }
  /* v276: сколько дней реально покрывает расписание. plan.cycleDays уже
     учитывает календарное покрытие месяца (applyCalendarFill), поэтому берём
     максимум из суммы длительностей и длины цикла плана. */
  function coveredDays(plan){
    const sum=totalDays(plan);
    if(!sum)return 0;
    return Math.max(sum,Math.round(Number(plan.cycleDays)||0));
  }
  function maxTotal(){return tlState&&tlState.plan.anchoring==='calendar'?MAX_CAL_DAYS:MAX_TOTAL}

  /* ── пресеты ─────────────────────────────────────────────────── */
  function presetPlan(kind){
    const repeats=kind==='month'?PRESET_MONTH_REPEATS:1;
    const raw={anchoring:'cycle',blocks:[]};
    let cursor=1;
    for(let repeat=0;repeat<repeats;repeat+=1){
      PRESET_WEEK.forEach(pattern=>{
        raw.blocks.push({
          id:'b'+(raw.blocks.length+1),
          fromDay:cursor,
          toDay:cursor+pattern.duration-1,
          kind:pattern.kind,
          uniformThreshold:true,
          threshold:{mode:'percent',value:pattern.value,direction:DIR_LESS},
          questionThresholds:{},
          include:pattern.kind==='full'?'all':'below',
          questionIds:[],
          affectsNext:false,
          patientTitle:KIND_DEFAULT_TITLE[pattern.kind]
        });
        cursor+=pattern.duration;
      });
    }
    return normalizePlan(raw);
  }

  /* ── подписи ─────────────────────────────────────────────────── */
  function rangeText(block){
    return block.fromDay===block.toDay?String(block.fromDay):(block.fromDay+'–'+block.toDay);
  }
  /* v276: подпись «до конца месяца» у блока, продлённого календарным режимом. */
  function monthEndSuffix(block){
    return block&&block.monthEnd?(' · '+tr('до конца месяца')):'';
  }
  function daysLabel(block){
    const base=block.fromDay===block.toDay
      ?(tr('день')+' '+block.fromDay)
      :(tr('дни')+' '+rangeText(block));
    return base+monthEndSuffix(block);
  }
  function normShort(threshold){
    if(!threshold||threshold.value==null)return '';
    if(threshold.mode==='absolute')return threshold.value+' '+pointsWord(threshold.value);
    return threshold.value+' %';
  }
  /* v281: подпись направления в полосе обзора. Для direction "greater" чип
     периода ниже нормы говорит «выше нормы 40 %», а не «ниже нормы 40 %». */
  function directionWord(threshold){
    return directionOf(threshold)===DIR_GREATER?tr('выше нормы'):tr('ниже нормы');
  }
  function chipLabel(block){
    if(block.kind===TEST_KIND)return tr('тестирование');
    if(block.kind==='pause')return tr('пауза');
    if(block.kind==='full')return tr('все вопросы');
    if(block.include==='selected'){
      const count=block.questionIds&&block.questionIds.length?block.questionIds.length:0;
      return tr('выбранные')+(count?(' · '+count):'');
    }
    if(block.include==='all')return tr('все вопросы');
    const norm=normShort(block.threshold);
    if(block.kind==='review')return tr('итоговый')+(norm?(' '+norm):'');
    return directionWord(block.threshold)+(norm?(' '+norm):'');
  }
  function blockAria(block){return daysLabel(block)+', '+chipLabel(block)}
  /* «Период 2» или «День тестирования 2»: подпись задаётся местом в плане. */
  function blockNoun(block,n){
    return isTestBlock(block)?(tr('День тестирования')+' '+n):(tr('Период')+' '+n);
  }
  function cardAria(block,index){
    return blockNoun(block,index+1)+', '+daysLabel(block)+', '+chipLabel(block);
  }
  function statusText(){
    const stored=metaPlan();
    if(!stored)return tr(EMPTY_STATUS);
    const total=stored.blocks.reduce((sum,block)=>sum+validDuration(block.duration),0);
    return total+' '+daysWord(total)+' · '+stored.blocks.length+' '+periodsWord(stored.blocks.length);
  }
  function isAdaptiveMode(){
    const meta=surveyMetaSafe();
    try{
      if(typeof hdRepeatFromMeta==='function'){
        const state=hdRepeatFromMeta(meta);
        if(state)return state.mode==='adaptive';
      }
    }catch(e){/* повторные настройки недоступны — проверяем плоский ключ */}
    return !!meta&&String(meta.repeatMode||'').trim().toLowerCase()==='adaptive';
  }

  /* ── вопросы опроса ──────────────────────────────────────────── */
  function surveyQuestions(){
    let list=[];
    try{list=Array.isArray(questions)?questions:[]}catch(e){list=[]}
    return list.filter(question=>question&&question.id!=null);
  }
  function questionText(question,index){
    const text=String(question&&question.text||'').trim();
    return text||(tr('Вопрос')+' '+(index+1));
  }

  /* ── блок «Адаптивный режим» в левой панели ──────────────────── */
  function syncAdaptiveBlock(){
    const box=document.getElementById('builderAdaptiveBlock');
    if(!box)return;
    const adaptive=isAdaptiveMode();
    box.classList.toggle('hidden',!adaptive);
    box.setAttribute('aria-hidden',adaptive?'false':'true');
    if(!adaptive)return;
    const title=document.getElementById('builderAdaptiveTitle');
    if(title)title.textContent=tr(EYEBROW);
    const status=document.getElementById('builderAdaptiveStatus');
    if(status)status.textContent=statusText();
    const button=document.getElementById('builderAdaptiveBtn');
    if(button)button.title=tr('Настроить расписание прохождений по дням');
    const label=button?button.querySelector('.structure-adaptive-btn-text'):null;
    if(label)label.textContent=tr('Настроить расписание');
    const icon=button?button.querySelector('.structure-adaptive-btn-icon'):null;
    if(icon)icon.textContent='⏱';
  }

  /* ── окно: статические подписи, открытие, закрытие, фокус ────── */
  function setText(id,text){
    const node=document.getElementById(id);
    if(node)node.textContent=text;
  }
  function setButton(id,text,label){
    const node=document.getElementById(id);
    if(!node)return;
    node.textContent=text;
    node.setAttribute('aria-label',label||text);
  }
  function localizeStatic(){
    const modal=document.getElementById('repeatTimelineModal');
    if(!modal)return;
    setText('hdschEyebrow',tr(EYEBROW));
    setText('hdschTitle',tr(TITLE));
    setText('hdschDescription',tr(DESCRIPTION));
    setText('hdschEmptyText',tr(EMPTY_TEXT));
    setButton('hdschAddEmpty','＋ '+tr('Добавить период'),tr('Добавить период'));
    setButton('hdschAddFilled','＋ '+tr('Добавить период'),tr('Добавить период'));
    setButton('hdschAddTestEmpty','＋ '+tr('Добавить день тестирования'),tr('Добавить день тестирования'));
    setButton('hdschAddTestFilled','＋ '+tr('Добавить день тестирования'),tr('Добавить день тестирования'));
    setText('hdschPresetsLabel',tr('Взять готовое:'));
    setText('hdschPresetWeek',tr('Неделя'));
    setText('hdschPresetMonth',tr('Месяц'));
    setText('hdschEmptyHint',tr(PRESET_HINT));
    setText('hdschHint',tr(FOOTER_HINT));
    setText('hdschClear',tr('Очистить расписание'));
    setText('hdschCancel',tr('Отмена'));
    setText('hdschSave',tr('Сохранить'));
    /* v281: подсказки закрытия. Крестик сохраняет изменения, «Отмена» —
       единственная дверь «закрыть без сохранения», и это видно до нажатия. */
    const cancelButton=document.getElementById('hdschCancel');
    if(cancelButton){
      cancelButton.title=tr('Закрыть без сохранения');
      cancelButton.setAttribute('aria-label',tr('Отмена')+' — '+tr('Закрыть без сохранения'));
    }
    const saveButton=document.getElementById('hdschSave');
    if(saveButton)saveButton.title=tr('Сохранить расписание и закрыть');
    const close=modal.querySelector('.hdsch-close');
    if(close){
      close.setAttribute('aria-label',tr('Закрыть'));
      close.title=tr('Закрыть и сохранить изменения');
    }
    const anchor=document.getElementById('hdschAnchor');
    if(anchor)anchor.setAttribute('aria-label',tr('Отсчёт дней'));
    const labels=modal.querySelectorAll('[data-hdsch-anchor-label]');
    if(labels[0])labels[0].textContent=tr('Дни цикла (от даты назначения)');
    if(labels[1])labels[1].textContent=tr('Календарные дни');
    const strip=document.getElementById('hdschStrip');
    if(strip)strip.setAttribute('aria-label',tr('Обзор периодов по дням'));
    const list=document.getElementById('hdschList');
    if(list)list.setAttribute('aria-label',tr('Периоды расписания'));
  }
  function openSchedule(){
    const modal=document.getElementById('repeatTimelineModal');
    if(!modal)return false;
    if(!isAdaptiveMode()){
      showToastSafe(tr('Расписание доступно только в адаптивном режиме'));
      return false;
    }
    syncAdaptiveBlock();
    const stored=metaPlan();
    tlState={
      plan:stored?clone(stored):emptyPlan('cycle'),
      stored:storedPayload(),
      expanded:{},
      search:{},
      notice:null,
      trigger:document.activeElement
    };
    localizeStatic();
    renderAll();
    modal.classList.add('open');
    modal.setAttribute('aria-hidden','false');
    document.addEventListener('keydown',onKeyDown,true);
    const first=modal.querySelector('#hdschFilled:not([hidden]) [data-hdsch-duration]')
      ||modal.querySelector('#hdschEmpty .hdsch-add')
      ||modal.querySelector('.hdsch-close');
    if(first)try{first.focus()}catch(e){/* фокус не критичен */}
    return true;
  }
  function closeSchedule(){
    const modal=document.getElementById('repeatTimelineModal');
    if(!modal)return;
    document.removeEventListener('keydown',onKeyDown,true);
    modal.classList.remove('open');
    modal.setAttribute('aria-hidden','true');
    const trigger=tlState&&tlState.trigger;
    tlState=null;
    if(trigger&&document.contains(trigger))try{trigger.focus()}catch(e){/* элемент мог исчезнуть */}
  }
  /* Esc и ловушка фокуса: Tab не выходит за пределы диалога. */
  function onKeyDown(event){
    const modal=document.getElementById('repeatTimelineModal');
    if(!modal||!modal.classList.contains('open'))return;
    if(event.key==='Escape'){
      event.preventDefault();
      event.stopPropagation();
      /* v277: Esc во время перетаскивания отменяет только жест — карточка
         остаётся на месте, окно не закрывается (иначе отмена перемещения
         закрывала бы весь черновик расписания). */
      if(dragState){
        dragCancelled=true;
        endDrag();
        return;
      }
      /* v281: Esc закрывает окно как крестик — с автосохранением изменений. */
      closeWithAutosave();
      return;
    }
    if(event.key!=='Tab')return;
    const focusables=[].slice.call(modal.querySelectorAll('button,input,select,textarea,[tabindex="0"]'))
      .filter(element=>!element.disabled&&element.getAttribute('aria-hidden')!=='true'&&element.offsetParent!==null);
    if(!focusables.length)return;
    const first=focusables[0];
    const last=focusables[focusables.length-1];
    if(event.shiftKey&&document.activeElement===first){event.preventDefault();last.focus()}
    else if(!event.shiftKey&&document.activeElement===last){event.preventDefault();first.focus()}
  }

  /* ── отрисовка ───────────────────────────────────────────────── */
  function renderAll(){
    if(!tlState)return;
    renderAnchoring();
    renderBody();
  }
  function renderAnchoring(){
    const box=document.getElementById('hdschAnchor');
    if(!box||!tlState)return;
    [].slice.call(box.querySelectorAll('input[name="hdschAnchoring"]')).forEach(input=>{
      input.checked=input.value===tlState.plan.anchoring;
    });
    /* v276: подсказка под списком объясняет выбранный отсчёт. В календарном
       режиме она же объясняет продление последнего периода до конца месяца. */
    const hint=document.getElementById('hdschHint');
    if(hint)hint.textContent=tr(tlState.plan.anchoring==='calendar'?FOOTER_HINT_CALENDAR:FOOTER_HINT);
  }
  function renderBody(){
    /* v276: подсказка под списком зависит от отсчёта, поэтому renderBody
       обновляет и блок отсчёта — setAnchoring вызывает только renderBody. */
    renderAnchoring();
    renderStrip();
    renderTotal();
    renderList();
    renderIssues();
    renderEmptyState();
  }
  function renderStrip(){
    const strip=document.getElementById('hdschStrip');
    if(!strip||!tlState)return;
    strip.innerHTML='';
    tlState.plan.blocks.forEach(block=>{
      const chip=document.createElement('span');
      chip.className='hdsch-chip hdsch-kind-'+block.kind+(block.monthEnd?' is-month-end':'');
      /* v277: плашка перетаскивается на другую плашку — перестановка блоков.
         data-hdsch-chip (а не data-period-id) — карточки ищутся именно по
         data-period-id, и плашка не должна попадать под их селекторы. */
      chip.setAttribute('data-hdsch-chip',block.id);
      chip.setAttribute('draggable','true');
      chip.setAttribute('aria-grabbed','false');
      /* v276: ширина плашки — реальный диапазон дней блока: продлённый до конца
         месяца блок занимает в полосе столько дней, сколько покрывает. */
      const span=Math.max(1,(block.toDay-block.fromDay+1)||validDuration(block.duration));
      chip.style.flexGrow=String(span);
      chip.setAttribute('role','listitem');
      chip.setAttribute('title',blockAria(block));
      const days=document.createElement('b');
      days.textContent=rangeText(block);
      const label=document.createElement('span');
      label.textContent=chipLabel(block);
      chip.appendChild(days);
      chip.appendChild(document.createTextNode(' '));
      chip.appendChild(label);
      strip.appendChild(chip);
    });
  }
  function renderTotal(){
    const box=document.getElementById('hdschTotal');
    if(!box||!tlState)return;
    const total=totalDays(tlState.plan);
    if(!total){box.textContent='';box.hidden=true;return}
    box.hidden=false;
    box.textContent='';
    const calendar=tlState.plan.anchoring==='calendar';
    const covered=coveredDays(tlState.plan);
    const filled=covered>total;
    /* v276: в календарном режиме итог — «весь месяц» с реальной длиной
       текущего месяца (28/29/30/31) и пояснением, что последний период
       продлён. Если сумма длительностей больше месяца, показываем её как
       есть — это уже ошибка проверки (>31 дня). */
    if(calendar&&filled){
      box.appendChild(document.createTextNode(tr('Итого:')+' '+tr('весь месяц')
        +' ('+covered+' '+daysWord(covered)+')'+tr('; повторяется с 1-го числа месяца')));
      const note=document.createElement('span');
      note.className='hdsch-total-note';
      note.textContent=' '+tr('Последний период продлён до конца месяца.');
      box.appendChild(note);
      return;
    }
    box.appendChild(document.createTextNode(tr('Итого:')+' '+total+' '+daysWord(total)
      +(calendar?tr('; повторяется с 1-го числа месяца'):tr(', затем начало заново'))));
  }
  function renderList(){
    const list=document.getElementById('hdschList');
    if(!list||!tlState)return;
    list.innerHTML='';
    tlState.plan.blocks.forEach((block,index)=>{
      const holder=document.createElement('div');
      holder.innerHTML=cardHtml(block,index);
      const card=holder.firstElementChild;
      if(card)list.appendChild(card);
    });
  }
  function renderIssues(){
    const box=document.getElementById('hdschIssues');
    if(!box||!tlState)return;
    const result=validatePlan(tlState.plan);
    box.innerHTML='';
    /* v276: положительного сообщения «Проверка пройдена…» больше нет. Если
       ошибок и предупреждений нет, блок проверки пуст и скрыт стилем
       (.hdsch-issues:empty). Отрицательные сообщения и предупреждения остались
       на месте, плюс мягкая заметка о снятой ссылке на тестирование (v276). */
    const notice=tlState.notice;
    box.classList.toggle('is-error',result.errors.length>0);
    box.classList.toggle('is-warning',!result.errors.length&&(result.warnings.length>0||!!notice));
    if(result.errors.length){
      result.errors.forEach(message=>box.appendChild(issueNode(message,'error')));
      return;
    }
    if(result.warnings.length){
      result.warnings.forEach(message=>box.appendChild(issueNode(message,'warning')));
      return;
    }
    if(notice)box.appendChild(issueNode(notice,'warning'));
  }
  function issueNode(message,kind){
    const node=document.createElement('span');
    node.className='hdsch-issue hdsch-issue-'+kind;
    node.textContent=message;
    return node;
  }
  function renderEmptyState(){
    const empty=document.getElementById('hdschEmpty');
    const filled=document.getElementById('hdschFilled');
    const clear=document.getElementById('hdschClear');
    if(!tlState)return;
    const has=tlState.plan.blocks.length>0;
    if(empty)empty.hidden=has;
    if(filled)filled.hidden=!has;
    if(clear)clear.disabled=!has;
  }

  /* ── карточка периода ───────────────────────────────────────── */
  function cardHtml(block,index){
    /* v272: «День тестирования» — отдельная карточка. Порядок в общем списке
       хронологический (fromDay пересчитывается recalcDays), поэтому тестовый
       день идёт среди периодов и добавляет один день в общую сумму. */
    if(isTestBlock(block))return testCardHtml(block,index);
    const id=escapeHtmlSafe(block.id);
    const n=index+1;
    const noun=escapeHtmlSafe(blockNoun(block,n));
    const kindOptions=KINDS.map(kind=>'<option value="'+kind+'"'+(block.kind===kind?' selected':'')+'>'+escapeHtmlSafe(tr(KIND_LABELS[kind]))+'</option>').join('');
    let html='<div class="hdsch-period hdsch-kind-'+block.kind+'" data-period-id="'+id+'" role="group" aria-label="'+escapeHtmlSafe(cardAria(block,index))+'">';
    html+='<div class="hdsch-period-row">'
      +gripHtml(block,index)
      +'<label class="hdsch-duration"><input data-hdsch-duration="'+id+'" inputmode="numeric" min="1" max="'+MAX_DURATION+'" step="1" type="number" value="'+(block.duration==null?'':escapeHtmlSafe(block.duration))+'" aria-label="'+escapeHtmlSafe(tr('Длительность, дней')+' — '+noun)+'"/><span class="hdsch-duration-unit">'+escapeHtmlSafe(tr('дней'))+'</span></label>'
      +'<span class="hdsch-sep" aria-hidden="true">·</span>'
      +'<label class="hdsch-show"><span>'+escapeHtmlSafe(tr('Показывать'))+':</span><select data-hdsch-kind="'+id+'" aria-label="'+escapeHtmlSafe(tr('Показывать')+' — '+noun)+'">'+kindOptions+'</select></label>'
      +'<span class="hdsch-days" data-hdsch-days="'+id+'">'+escapeHtmlSafe(daysLabel(block))+'</span>'
      +moveButtonsHtml(block,index)
      +'<button class="hdsch-remove" data-hdsch-remove="'+id+'" type="button" aria-label="'+escapeHtmlSafe(tr('Удалить период')+' '+n)+'" title="'+escapeHtmlSafe(tr('Удалить период'))+'">×</button>'
      +'</div>';
    if(block.kind==='below'||block.kind==='review')html+=normRowHtml(block,n);
    /* v274: ссылка на тестирование имеет смысл только там, где набор вопросов
       не «все подряд»: у «Все вопросы» она ни на что не влияет, поэтому
       селект не показываем. */
    if((block.kind==='below'||block.kind==='review')&&block.include!=='all')html+=sourceSelectHtml(block,index,n);
    if(block.kind==='below'||block.kind==='review')html+=moreHtml(block,n);
    html+='</div>';
    return html;
  }
  /* Карточка дня тестирования: длительность не редактируется (всегда 1 день),
     тип не выбирается, подпись «день N» вычисляется по плану.
     v281: набор вопросов выбирается прямо на карточке — «Все вопросы» или
     «Только ниже нормы». При «Все вопросы» норма не нужна: строка «Норма» и
     «Отдельные вопросы» скрыты, в payload уходит include:"all". */
  function testCardHtml(block,index){
    const id=escapeHtmlSafe(block.id);
    const n=index+1;
    let html='<div class="hdsch-period hdsch-kind-'+TEST_KIND+'" data-period-id="'+id+'" role="group" aria-label="'+escapeHtmlSafe(cardAria(block,index))+'">';
    html+='<div class="hdsch-period-row hdsch-test-row">'
      +gripHtml(block,index)
      +'<span class="hdsch-test-tag">'+escapeHtmlSafe(tr('День'))+'</span>'
      +'<span class="hdsch-sep" aria-hidden="true">·</span>'
      +'<span class="hdsch-test-kind">'+escapeHtmlSafe(tr('Тестирование'))+'</span>'
      +'<span class="hdsch-days" data-hdsch-days="'+id+'">'+escapeHtmlSafe(daysLabel(block))+'</span>'
      +moveButtonsHtml(block,index)
      +'<button class="hdsch-remove" data-hdsch-remove="'+id+'" type="button" aria-label="'+escapeHtmlSafe(tr('Удалить день тестирования')+' '+n)+'" title="'+escapeHtmlSafe(tr('Удалить день тестирования'))+'">×</button>'
      +'</div>';
    html+=testIncludeHtml(block,n);
    if(block.include!=='all'){
      html+=normRowHtml(block,n);
      html+=moreHtml(block,n);
    }
    html+='</div>';
    return html;
  }
  /* v281: сегмент «Все вопросы / Только ниже нормы» у дня тестирования.
     Две радиокнопки в role="radiogroup": видимы и доступны с клавиатуры
     (Tab — в группу, ←/→ — переключение), на 390 px переносятся строкой. */
  function testIncludeHtml(block,n){
    const id=escapeHtmlSafe(block.id);
    const current=block.include==='all'?'all':'below';
    const aria=escapeHtmlSafe(tr('Какие вопросы')+' — '+blockNoun(block,n));
    return '<div class="hdsch-test-include" role="radiogroup" aria-label="'+aria+'">'
      +['all','below'].map(value=>'<label class="hdsch-test-include-opt"><input data-hdsch-test-include="'+id+'" name="hdschTestInclude-'+id+'" type="radio" value="'+value+'"'+(current===value?' checked':'')+'/><span>'+escapeHtmlSafe(tr(INCLUDE_LABELS[value]))+'</span></label>').join('')
      +'</div>';
  }
  /* Селект «Вопросы определяются по тестированию»: только тестирования строго
     раньше этого периода. Пока их нет, селект отключён и рядом подсказка. */
  function sourceSelectHtml(block,index,n){
    const id=escapeHtmlSafe(block.id);
    const tests=earlierTests(tlState.plan,index);
    const current=normalizeSourceTestId(block.sourceTestId);
    const valid=tests.some(test=>test.id===current)?current:'';
    const disabled=tests.length===0;
    const inputId='hdschSource-'+id;
    const hintId='hdschSourceHint-'+id;
    let html='<div class="hdsch-source'+(disabled?' is-disabled':'')+'">'
      +'<label class="hdsch-source-label" for="'+inputId+'">'+escapeHtmlSafe(tr('Вопросы определяются по тестированию'))+'</label>'
      +'<select class="hdsch-source-select" id="'+inputId+'" data-hdsch-source="'+id+'" aria-label="'+escapeHtmlSafe(tr('Вопросы определяются по тестированию')+' — '+blockNoun(block,n))+'"'+(disabled?' disabled aria-describedby="'+hintId+'"':'')+'>'
      +'<option value="">'+escapeHtmlSafe(tr('Нет (по последним ответам)'))+'</option>'
      +tests.map(test=>'<option value="'+escapeHtmlSafe(test.id)+'"'+(test.id===valid?' selected':'')+'>'+escapeHtmlSafe(testOptionLabel(test))+'</option>').join('')
      +'</select>'
      +(disabled?'<p class="hdsch-source-hint" id="'+hintId+'">'+escapeHtmlSafe(tr('Сначала добавьте день тестирования выше'))+'</p>':'')
      +'</div>';
    return html;
  }
  function testOptionLabel(test){
    return tr('День')+' '+test.fromDay+' — '+tr('тестирование');
  }
  /* v281: строка «Норма» получила выбор направления. Направление — сегмент
     из двух радиокнопок («меньше» / «больше»): обычные input type=radio в
     role="radiogroup", поэтому стрелки ←/→ и Tab работают без скриптов, а
     выбранное состояние видно без наведения. Сам контейнер .hdsch-norm стал
     role="group": внутри два радиогруппы (направление и способ нормы),
     вложенные radiogroup были бы невалидной разметкой.
     Способ нормы остался прежним (проценты / балл), но подписи больше не
     дублируют «меньше»: раньше процентная опция называлась «меньше», и рядом
     с новым сегментом это читалось бы как два разных «меньше». */
  function normRowHtml(block,n){
    const mode=modeOf(block.threshold&&block.threshold.mode);
    const direction=directionOf(block.threshold);
    const value=block.threshold&&block.threshold.value!=null?String(block.threshold.value):'';
    const id=escapeHtmlSafe(block.id);
    const pId='hdschNormP-'+id;
    const aId='hdschNormA-'+id;
    const lId='hdschDirL-'+id;
    const gId='hdschDirG-'+id;
    const aria=escapeHtmlSafe(tr('Норма')+' — '+blockNoun(block,n));
    const dirAria=escapeHtmlSafe(tr('Направление нормы')+' — '+blockNoun(block,n));
    return '<div class="hdsch-norm" role="group" aria-label="'+aria+'">'
      +'<span class="hdsch-norm-label">'+escapeHtmlSafe(tr('Норма'))+':</span>'
      +'<span class="hdsch-dir" role="radiogroup" aria-label="'+dirAria+'">'
      +'<label class="hdsch-dir-opt"><input id="'+lId+'" data-hdsch-dir="'+id+'" name="hdschDir-'+id+'" type="radio" value="'+DIR_LESS+'"'+(direction===DIR_LESS?' checked':'')+'/><span>'+escapeHtmlSafe(tr(DIR_LABELS.less))+'</span></label>'
      +'<label class="hdsch-dir-opt"><input id="'+gId+'" data-hdsch-dir="'+id+'" name="hdschDir-'+id+'" type="radio" value="'+DIR_GREATER+'"'+(direction===DIR_GREATER?' checked':'')+'/><span>'+escapeHtmlSafe(tr(DIR_LABELS.greater))+'</span></label>'
      +'</span>'
      +'<span class="hdsch-norm-opt"><input id="'+pId+'" data-hdsch-norm="'+id+'" name="hdschNorm-'+id+'" type="radio" value="percent"'+(mode==='percent'?' checked':'')+'/><label for="'+pId+'">'+escapeHtmlSafe(tr('% от максимума'))+'</label>'
      +'<input data-hdsch-norm-value="'+id+'" data-hdsch-norm-mode="percent" inputmode="numeric" min="'+MODE_LIMITS.percent.min+'" max="'+MODE_LIMITS.percent.max+'" step="1" type="number" value="'+escapeHtmlSafe(value)+'" aria-label="'+aria+', %"'+(mode==='percent'?'':' disabled')+'/></span>'
      +'<span class="hdsch-norm-opt"><input id="'+aId+'" data-hdsch-norm="'+id+'" name="hdschNorm-'+id+'" type="radio" value="absolute"'+(mode==='absolute'?' checked':'')+'/><label for="'+aId+'">'+escapeHtmlSafe(tr('балл'))+'</label>'
      +'<input data-hdsch-norm-value="'+id+'" data-hdsch-norm-mode="absolute" inputmode="numeric" min="'+MODE_LIMITS.absolute.min+'" max="'+MODE_LIMITS.absolute.max+'" step="1" type="number" value="'+escapeHtmlSafe(value)+'" aria-label="'+aria+', '+escapeHtmlSafe(tr('балл'))+'"'+(mode==='absolute'?'':' disabled')+'/></span>'
      +'<span class="hdsch-norm-hint" data-hdsch-norm-hint="'+id+'">'+escapeHtmlSafe(tr(DIR_HINTS[direction]))+'</span>'
      +'</div>';
  }
  function moreHtml(block,n){
    const id=escapeHtmlSafe(block.id);
    const expanded=!!tlState.expanded[block.id];
    const panelId='hdschMore-'+id;
    let html='<button class="hdsch-more-toggle" data-hdsch-more="'+id+'" type="button" aria-expanded="'+(expanded?'true':'false')+'" aria-controls="'+panelId+'"><span aria-hidden="true">⚙</span> '+escapeHtmlSafe(tr('Отдельные вопросы'))+'</button>';
    html+='<div class="hdsch-more" id="'+panelId+'" data-hdsch-more-panel="'+id+'"'+(expanded?'':' hidden')+'>';
    html+='<div class="hdsch-more-head"><span>'+escapeHtmlSafe(tr('Какие вопросы'))+'</span></div>';
    html+='<div class="hdsch-include" role="radiogroup" aria-label="'+escapeHtmlSafe(tr('Какие вопросы')+' — '+blockNoun(block,n))+'">'
      +INCLUDES.map(value=>'<label class="hdsch-radio"><input data-hdsch-include="'+id+'" name="hdschInclude-'+id+'" type="radio" value="'+value+'"'+(block.include===value?' checked':'')+'/><span>'+escapeHtmlSafe(tr(INCLUDE_LABELS[value]))+'</span></label>').join('')
      +'</div>';
    html+='<div class="hdsch-pick" data-hdsch-pick-box="'+id+'"'+(block.include==='selected'?'':' hidden')+'>'
      +'<div class="hdsch-search"><input data-hdsch-search="'+id+'" type="search" placeholder="'+escapeHtmlSafe(tr('Поиск вопроса'))+'" aria-label="'+escapeHtmlSafe(tr('Поиск вопроса'))+'" value="'+escapeHtmlSafe(tlState.search[block.id]||'')+'"/></div>'
      +'<div class="hdsch-select-all"><button data-hdsch-select-all="'+id+'" type="button">'+escapeHtmlSafe(tr('Выбрать все'))+'</button><button data-hdsch-select-none="'+id+'" type="button">'+escapeHtmlSafe(tr('Снять все'))+'</button><span class="hdsch-pick-count" data-hdsch-pick-count="'+id+'">'+escapeHtmlSafe(tr('Выбрано:')+' '+(block.questionIds||[]).length)+'</span></div>'
      +'<div class="hdsch-qlist" data-hdsch-qlist="'+id+'" role="group" aria-label="'+escapeHtmlSafe(tr('Вопросы периода'))+'">'+questionPickRows(block)+'</div>'
      +'</div>';
    html+='<div class="hdsch-uniform"><label class="hdsch-uniform-label"><input data-hdsch-uniform="'+id+'" type="checkbox"'+(block.uniformThreshold!==false?' checked':'')+'/><span>'+escapeHtmlSafe(tr('Единая норма для всех вопросов'))+'</span></label></div>';
    const uniform=block.uniformThreshold!==false;
    html+='<div class="hdsch-own-box" data-hdsch-own-box="'+id+'"'+(uniform?' hidden':'')+'>';
    html+='<div class="hdsch-own-head"><span>'+escapeHtmlSafe(tr('Своя норма'))+'</span><span class="hdsch-own-hint">'+escapeHtmlSafe(tr('можно задать отдельно для вопроса'))+'</span></div>';
    html+='<div class="hdsch-qlist hdsch-own-list">'+questionOwnRows(block)+'</div>';
    html+='</div>';
    html+='</div>';
    return html;
  }
  function questionPickRows(block){
    const list=surveyQuestions();
    if(!list.length)return '<p class="hdsch-empty-note">'+escapeHtmlSafe(tr('В опросе пока нет вопросов.'))+'</p>';
    const chosen=block.questionIds||[];
    return list.map((question,index)=>{
      const id=escapeHtmlSafe(String(question.id));
      return '<label class="hdsch-qrow hdsch-qrow-pick"><input data-hdsch-pick="'+id+'" type="checkbox"'+(chosen.indexOf(Number(question.id))>=0?' checked':'')+'/><span class="hdsch-qtext">'+escapeHtmlSafe(questionText(question,index))+'</span></label>';
    }).join('');
  }
  function questionOwnRows(block){
    const list=surveyQuestions();
    if(!list.length)return '<p class="hdsch-empty-note">'+escapeHtmlSafe(tr('В опросе пока нет вопросов.'))+'</p>';
    const mode=modeOf(block.threshold&&block.threshold.mode);
    const limits=MODE_LIMITS[mode];
    const unit=mode==='absolute'?tr('балл'):'%';
    return list.map((question,index)=>{
      const id=escapeHtmlSafe(String(question.id));
      const own=block.questionThresholds&&Object.prototype.hasOwnProperty.call(block.questionThresholds,String(question.id))?block.questionThresholds[String(question.id)]:null;
      const value=own&&own.value!=null?String(own.value):'';
      /* v281: у «своей» нормы тоже есть направление — компактный селект, чтобы
         строка вопроса осталась в одну строку даже на 390 px. Значение по
         умолчанию — направление нормы периода. */
      const ownDirection=own?directionOf(own):directionOf(block.threshold);
      const dirOptions=DIRS.map(value2=>'<option value="'+value2+'"'+(ownDirection===value2?' selected':'')+'>'+escapeHtmlSafe(tr(DIR_LABELS[value2]))+'</option>').join('');
      return '<div class="hdsch-qrow hdsch-qrow-own">'
        +'<label class="hdsch-own"><input data-hdsch-own="'+id+'" type="checkbox"'+(own?' checked':'')+'/><span>'+escapeHtmlSafe(tr('свой'))+'</span></label>'
        +'<span class="hdsch-qtext">'+escapeHtmlSafe(questionText(question,index))+'</span>'
        +'<span class="hdsch-own-value">'
        +'<select class="hdsch-qdir" data-hdsch-qdir="'+id+'" aria-label="'+escapeHtmlSafe(tr('Направление нормы')+' — '+questionText(question,index))+'"'+(own?'':' disabled')+'>'+dirOptions+'</select>'
        +'<input data-hdsch-qvalue="'+id+'" inputmode="numeric" min="'+limits.min+'" max="'+limits.max+'" step="1" type="number" value="'+escapeHtmlSafe(value)+'" aria-label="'+escapeHtmlSafe(tr('Норма')+' — '+questionText(question,index))+'"'+(own?'':' disabled')+'/><span class="hdsch-unit" data-hdsch-own-unit>'+escapeHtmlSafe(unit)+'</span></span>'
        +'</div>';
    }).join('');
  }

  /* ── точечные обновления без перерисовки карточки ────────────── */
  function blockById(id){
    if(!tlState)return null;
    return tlState.plan.blocks.find(block=>block.id===id)||null;
  }
  function cardElement(id){return document.querySelector('[data-period-id="'+id+'"]')}
  function blockOfNode(node){
    const card=node&&node.closest?node.closest('[data-period-id]'):null;
    return card?blockById(card.getAttribute('data-period-id')):null;
  }
  function normInputs(block){
    return [].slice.call(document.querySelectorAll('[data-hdsch-norm-value="'+block.id+'"]'));
  }
  function filterPickRows(block){
    const box=document.querySelector('[data-hdsch-pick-box="'+block.id+'"]');
    if(!box)return;
    const needle=String(tlState.search[block.id]||'').trim().toLowerCase();
    [].slice.call(box.querySelectorAll('.hdsch-qrow')).forEach(row=>{
      const text=String(row.textContent||'').toLowerCase();
      row.classList.toggle('hidden',!!needle&&text.indexOf(needle)<0);
    });
  }
  function updatePickCount(block){
    const counter=document.querySelector('[data-hdsch-pick-count="'+block.id+'"]');
    if(counter)counter.textContent=tr('Выбрано:')+' '+block.questionIds.length;
  }
  function applyNormModeDom(block){
    const card=cardElement(block.id);
    if(!card)return;
    const mode=modeOf(block.threshold&&block.threshold.mode);
    [].slice.call(card.querySelectorAll('[data-hdsch-norm]')).forEach(radio=>{
      radio.checked=radio.value===mode;
    });
    [].slice.call(card.querySelectorAll('[data-hdsch-norm-value]')).forEach(input=>{
      input.disabled=input.getAttribute('data-hdsch-norm-mode')!==mode;
    });
    [].slice.call(card.querySelectorAll('[data-hdsch-own-unit]')).forEach(unit=>{
      unit.textContent=mode==='absolute'?tr('балл'):'%';
    });
    [].slice.call(card.querySelectorAll('[data-hdsch-qvalue]')).forEach(input=>{
      input.min=mode==='absolute'?'0':'1';
      input.max=mode==='absolute'?'1000':'100';
    });
    const value=block.threshold&&block.threshold.value!=null?String(block.threshold.value):'';
    [].slice.call(card.querySelectorAll('[data-hdsch-norm-value]')).forEach(input=>{input.value=value});
  }
  function refreshDerived(){
    if(!tlState)return;
    [].slice.call(document.querySelectorAll('[data-hdsch-days]')).forEach(node=>{
      const block=blockById(node.getAttribute('data-hdsch-days'));
      if(block)node.textContent=daysLabel(block);
    });
    [].slice.call(document.querySelectorAll('[data-period-id]')).forEach(card=>{
      const block=blockById(card.getAttribute('data-period-id'));
      if(!block)return;
      const index=tlState.plan.blocks.indexOf(block);
      card.setAttribute('aria-label',cardAria(block,index));
    });
    refreshSourceOptions();
    renderStrip();
    renderTotal();
    renderIssues();
  }
  /* Подписи в селекте источника («День 3 — тестирование») зависят от
     длительностей, поэтому при их изменении обновляем только текст опций,
     не перерисовывая карточку: иначе слетал бы фокус с поля, которое правят. */
  function refreshSourceOptions(){
    if(!tlState)return;
    [].slice.call(document.querySelectorAll('[data-hdsch-source]')).forEach(select=>{
      const block=blockById(select.getAttribute('data-hdsch-source'));
      if(!block)return;
      const index=tlState.plan.blocks.indexOf(block);
      const tests=earlierTests(tlState.plan,index);
      const options=(tests.length===0?'':tests.map(test=>'<option value="'+escapeHtmlSafe(test.id)+'"'+(test.id===normalizeSourceTestId(block.sourceTestId)?' selected':'')+'>'+escapeHtmlSafe(testOptionLabel(test))+'</option>').join(''));
      const current=[].slice.call(select.querySelectorAll('option')).slice(1).map(option=>option.outerHTML).join('');
      if(current!==options)select.innerHTML='<option value="">'+escapeHtmlSafe(tr('Нет (по последним ответам)'))+'</option>'+options;
    });
  }

  /* ── привязка обработчиков списка (делегирование) ────────────── */
  function onListInput(event){
    const target=event.target;
    if(!target||target.nodeType!==1||typeof target.closest!=='function')return;
    const duration=target.closest('[data-hdsch-duration]');
    if(duration){
      const block=blockById(duration.getAttribute('data-hdsch-duration'));
      if(!block)return;
      const text=String(duration.value||'').trim();
      block.duration=text===''?null:numberOrNull(text);
      recalcDays(tlState.plan);
      refreshDerived();
      return;
    }
    const normValue=target.closest('[data-hdsch-norm-value]');
    if(normValue){
      const block=blockById(normValue.getAttribute('data-hdsch-norm-value'));
      if(!block)return;
      const text=String(normValue.value||'').trim();
      block.threshold.value=text===''?null:numberOrNull(text);
      normInputs(block).forEach(input=>{if(input!==normValue)input.value=normValue.value});
      refreshDerived();
      return;
    }
    const ownValue=target.closest('[data-hdsch-qvalue]');
    if(ownValue){
      const block=blockOfNode(ownValue);
      const id=ownValue.getAttribute('data-hdsch-qvalue');
      const entry=block&&block.questionThresholds&&block.questionThresholds[id];
      if(!entry)return;
      const text=String(ownValue.value||'').trim();
      entry.value=text===''?null:numberOrNull(text);
      refreshDerived();
      return;
    }
    const search=target.closest('[data-hdsch-search]');
    if(search){
      const block=blockOfNode(search);
      if(!block)return;
      tlState.search[block.id]=String(search.value||'');
      filterPickRows(block);
    }
  }
  function onListChange(event){
    const target=event.target;
    if(!target||target.nodeType!==1||typeof target.closest!=='function')return;
    const duration=target.closest('[data-hdsch-duration]');
    if(duration){
      const block=blockById(duration.getAttribute('data-hdsch-duration'));
      if(!block)return;
      const text=String(duration.value||'').trim();
      if(text===''){
        block.duration=null;
      }else{
        block.duration=Math.min(MAX_DURATION,Math.max(1,Math.round(Number(text)||1)));
        duration.value=String(block.duration);
      }
      recalcDays(tlState.plan);
      refreshDerived();
      return;
    }
    const kind=target.closest('[data-hdsch-kind]');
    if(kind){
      const block=blockById(kind.getAttribute('data-hdsch-kind'));
      if(!block||isTestBlock(block))return;
      const next=KINDS.indexOf(kind.value)>=0?kind.value:block.kind;
      if(next===block.kind)return;
      block.kind=next;
      applyKindDefaults(block);
      if(next==='full'||next==='pause')delete tlState.expanded[block.id];
      renderBody();
      const select=document.querySelector('[data-hdsch-kind="'+block.id+'"]');
      if(select)try{select.focus()}catch(e){/* фокус не критичен */}
      return;
    }
    const sourceTest=target.closest('[data-hdsch-source]');
    if(sourceTest){
      const block=blockById(sourceTest.getAttribute('data-hdsch-source'));
      if(!block||isTestBlock(block))return;
      const index=tlState.plan.blocks.indexOf(block);
      const wanted=normalizeSourceTestId(sourceTest.value);
      /* Только существующий день тестирования строго раньше периода: селект
         предлагает лишь такие, но значение могло прийти из старого плана или
         из подменённого DOM — проверяем ещё раз. */
      block.sourceTestId=validSourceTestId(tlState.plan,index,wanted);
      sourceTest.value=block.sourceTestId||'';
      refreshDerived();
      return;
    }
    const norm=target.closest('[data-hdsch-norm]');
    if(norm){
      if(!norm.checked)return;
      const block=blockById(norm.getAttribute('data-hdsch-norm'));
      if(!block)return;
      const next=modeOf(norm.value);
      if(modeOf(block.threshold.mode)===next)return;
      block.threshold.mode=next;
      if(block.threshold.value!=null)block.threshold.value=clampThreshold(next,block.threshold.value);
      const thresholds=block.questionThresholds||{};
      Object.keys(thresholds).forEach(key=>{
        const entry=thresholds[key];
        if(!entry)return;
        entry.mode=next;
        if(entry.value!=null)entry.value=clampThreshold(next,entry.value);
      });
      applyNormModeDom(block);
      refreshDerived();
      return;
    }
    /* v281: направление нормы — радиокнопки «меньше» / «больше». Меняется
       только модель: дальше refreshDerived обновляет подпись чипа («выше нормы
       40 %») и блок проверки. Подсказка под строкой переписывается точечно,
       чтобы не перерисовывать карточку и не терять фокус. */
    const direction=target.closest('[data-hdsch-dir]');
    if(direction){
      if(!direction.checked)return;
      const block=blockById(direction.getAttribute('data-hdsch-dir'));
      if(!block||!block.threshold)return;
      const next=directionOf(direction.value);
      if(directionOf(block.threshold)===next)return;
      block.threshold.direction=next;
      const hint=document.querySelector('[data-hdsch-norm-hint="'+block.id+'"]');
      if(hint)hint.textContent=tr(DIR_HINTS[next]);
      refreshDerived();
      return;
    }
    /* v281: своя норма вопроса — своё направление. Селект отключён, пока у
       вопроса нет «своей» нормы, поэтому обработчик срабатывает только у
       включённой строки. */
    const ownDir=target.closest('[data-hdsch-qdir]');
    if(ownDir){
      const block=blockOfNode(ownDir);
      const id=ownDir.getAttribute('data-hdsch-qdir');
      const entry=block&&block.questionThresholds&&block.questionThresholds[id];
      if(!entry)return;
      entry.direction=directionOf(ownDir.value);
      refreshDerived();
      return;
    }
    /* v281: набор вопросов дня тестирования. При «Все вопросы» строка «Норма»
       и «Отдельные вопросы» из карточки уходят, поэтому карточка
       перерисовывается целиком, а фокус возвращается на выбранный сегмент. */
    const testInclude=target.closest('[data-hdsch-test-include]');
    if(testInclude){
      if(!testInclude.checked)return;
      const block=blockById(testInclude.getAttribute('data-hdsch-test-include'));
      if(!block||!isTestBlock(block))return;
      const next=testInclude.value==='all'?'all':'below';
      if(block.include===next)return;
      block.include=next;
      renderBody();
      const control=document.querySelector('[data-hdsch-test-include="'+block.id+'"][value="'+next+'"]');
      if(control)try{control.focus()}catch(e){/* фокус не критичен */}
      return;
    }
    /* v274: «Единый порог для всех вопросов». Включён — индивидуальные нормы
       скрыты и не попадают в определение; выключен — показываем список и
       сохраняем только те вопросы, где стоит «свой». */
    const uniformToggle=target.closest('[data-hdsch-uniform]');
    if(uniformToggle){
      const block=blockOfNode(uniformToggle);
      if(block){
        block.uniformThreshold=!!uniformToggle.checked;
        const card=cardElement(block.id);
        const box=card?card.querySelector('[data-hdsch-own-box="'+block.id+'"]'):null;
        if(box)box.hidden=!!uniformToggle.checked;
        refreshDerived();
      }
      return;
    }
    const include=target.closest('[data-hdsch-include]');    if(include){
      if(!include.checked)return;
      const block=blockById(include.getAttribute('data-hdsch-include'));
      if(!block)return;
      block.include=INCLUDES.indexOf(include.value)>=0?include.value:'below';
      const box=document.querySelector('[data-hdsch-pick-box="'+block.id+'"]');
      if(box)box.hidden=block.include!=='selected';
      refreshDerived();
      return;
    }
    const pick=target.closest('[data-hdsch-pick]');
    if(pick){
      const block=blockOfNode(pick);
      if(!block)return;
      const id=Number(pick.getAttribute('data-hdsch-pick'));
      const index=block.questionIds.indexOf(id);
      if(pick.checked&&index<0)block.questionIds.push(id);
      if(!pick.checked&&index>=0)block.questionIds.splice(index,1);
      block.questionIds.sort((a,b)=>a-b);
      updatePickCount(block);
      refreshDerived();
      return;
    }
    const own=target.closest('[data-hdsch-own]');
    if(own){
      const block=blockOfNode(own);
      const id=own.getAttribute('data-hdsch-own');
      if(!block)return;
      if(!block.questionThresholds)block.questionThresholds={};
      if(own.checked){
        block.questionThresholds[id]={
          mode:modeOf(block.threshold&&block.threshold.mode),
          value:block.threshold&&block.threshold.value!=null?block.threshold.value:null,
          direction:directionOf(block.threshold)
        };
      }else{
        delete block.questionThresholds[id];
      }
      const card=cardElement(block.id);
      const ownInput=card?card.querySelector('[data-hdsch-qvalue="'+id+'"]'):null;
      if(ownInput){
        ownInput.disabled=!own.checked;
        ownInput.value=own.checked?(block.threshold&&block.threshold.value!=null?String(block.threshold.value):''):'';
      }
      const ownDirSelect=card?card.querySelector('[data-hdsch-qdir="'+id+'"]'):null;
      if(ownDirSelect){
        ownDirSelect.disabled=!own.checked;
        ownDirSelect.value=directionOf(block.threshold);
      }
      refreshDerived();
      return;
    }
    const ownValue=target.closest('[data-hdsch-qvalue]');
    if(ownValue){
      const block=blockOfNode(ownValue);
      const id=ownValue.getAttribute('data-hdsch-qvalue');
      const entry=block&&block.questionThresholds&&block.questionThresholds[id];
      if(!entry)return;
      const text=String(ownValue.value||'').trim();
      if(text===''){
        entry.value=null;
      }else{
        const limits=MODE_LIMITS[modeOf(entry.mode)];
        const n=numberOrNull(text);
        entry.value=n===null?null:Math.min(limits.max,Math.max(limits.min,n));
        ownValue.value=entry.value==null?'':String(entry.value);
      }
      refreshDerived();
    }
  }
  function onListClick(event){
    const target=event.target;
    if(!target||target.nodeType!==1||typeof target.closest!=='function')return;
    const move=target.closest('[data-hdsch-move]');
    if(move){
      /* v276: перестановка местами с соседом; кнопки у края отключены. */
      if(move.disabled)return;
      moveBlock(move.getAttribute('data-hdsch-move'),move.getAttribute('data-hdsch-dir'));
      return;
    }
    const remove=target.closest('[data-hdsch-remove]');
    if(remove){removePeriod(remove.getAttribute('data-hdsch-remove'));return}
    const more=target.closest('[data-hdsch-more]');
    if(more){toggleMore(more.getAttribute('data-hdsch-more'));return}
    const selectAll=target.closest('[data-hdsch-select-all]');
    if(selectAll){setPicked(blockById(selectAll.getAttribute('data-hdsch-select-all')),true);return}
    const selectNone=target.closest('[data-hdsch-select-none]');
    if(selectNone){setPicked(blockById(selectNone.getAttribute('data-hdsch-select-none')),false);return}
  }
  function toggleMore(id){
    if(!tlState)return;
    const open=!tlState.expanded[id];
    tlState.expanded[id]=open;
    const button=document.querySelector('[data-hdsch-more="'+id+'"]');
    const panel=document.getElementById('hdschMore-'+id);
    if(button)button.setAttribute('aria-expanded',open?'true':'false');
    if(panel)panel.hidden=!open;
    if(open){
      const block=blockById(id);
      if(block)filterPickRows(block);
    }
  }
  function setPicked(block,all){
    if(!block)return;
    block.questionIds=all?surveyQuestions().map(question=>Number(question.id)):[];
    block.questionIds.sort((a,b)=>a-b);
    const box=document.querySelector('[data-hdsch-pick-box="'+block.id+'"]');
    if(box){
      [].slice.call(box.querySelectorAll('[data-hdsch-pick]')).forEach(input=>{
        input.checked=block.questionIds.indexOf(Number(input.getAttribute('data-hdsch-pick')))>=0;
      });
    }
    updatePickCount(block);
    refreshDerived();
  }

  /* ── проверка плана ──────────────────────────────────────────── */
  function validatePlan(plan){
    const errors=[];
    const warnings=[];
    if(!plan||!plan.blocks.length)return {errors,warnings,ok:true};
    if(plan.cycleDays>(plan.anchoring==='calendar'?MAX_CAL_DAYS:MAX_TOTAL)){
      errors.push(plan.anchoring==='calendar'
        ?tr('В календарном режиме итого не больше 31 дня — сократите длительности периодов.')
        :tr('Итого больше 90 дней — сократите длительности периодов.'));
    }
    /* Контракт meta.repeatPlan: cycleDays — 7..90. Пустое расписание плана не
       создаёт, а непустое короче недели backend отклонит при сохранении. */
    if(plan.cycleDays<7)errors.push(tr('Итого меньше 7 дней — сделайте расписание не короче 7 дней.'));
    plan.blocks.forEach((block,index)=>{
      const n=index+1;
      const noun=blockNoun(block,n);
      if(isTestBlock(block)){
        /* Длительность дня тестирования фиксирована и не редактируется.
           v281: при наборе «Все вопросы» норма не нужна — поля в карточке нет,
           поэтому и требовать значение не за что. */
        if(block.include!=='all'){
          if(!block.threshold||block.threshold.value===null)errors.push(tr('Укажите норму для дня тестирования')+' '+n);
          const known=questionIdSet();
          Object.keys(block.questionThresholds||{}).forEach(key=>{
            if(!known[key])return;
            const entry=block.questionThresholds[key];
            if(entry&&entry.value===null)errors.push(tr('Заполните свою норму вопроса в периоде')+' '+n);
          });
        }
        return;
      }
      if(numberOrNull(block.duration)===null){
        errors.push(tr('Укажите длительность периода')+' '+n);
      }else if(block.duration<1||block.duration>MAX_DURATION){
        errors.push(tr('Длительность периода')+' '+n+' '+tr('должна быть от 1 до 90 дней'));
      }
      if(block.kind==='below'||block.kind==='review'){
        if(!block.threshold||block.threshold.value===null)errors.push(tr('Укажите норму для периода')+' '+n);
        const known=questionIdSet();
        Object.keys(block.questionThresholds||{}).forEach(key=>{
          if(!known[key])return;
          const entry=block.questionThresholds[key];
          if(entry&&entry.value===null)errors.push(tr('Заполните свою норму вопроса в периоде')+' '+n);
        });
      }
      /* Ссылка на тестирование проверяется и здесь, и в UI: селект предлагает
         только более ранние дни, но старый план или правка модели могли
         оставить ссылку на удалённое или последующее тестирование. */
      const sourceTestId=normalizeSourceTestId(block.sourceTestId);
      if(sourceTestId&&!validSourceTestId(plan,index,sourceTestId)){
        errors.push(noun+': '+tr('источником вопросов может быть только день тестирования выше этого периода'));
      }
    });
    if(!plan.blocks.some(block=>block.kind==='full')){
      warnings.push(tr('Нет ни одного периода «Все вопросы» — пациент может ни разу не пройти весь опрос'));
    }
    /* v274: если у всех вариантов ответа нулевые баллы, порог ничего не
       различает — все вопросы проходят его одинаково. Предупреждаем, но
       сохранять не мешаем: врач может заполнить баллы позже. */
    if(plan.blocks.some(block=>block.kind==='below'||block.kind==='review'||isTestBlock(block))&&!questionsHaveScores()){
      warnings.push(tr('Нормы не будут различать вопросы — задайте баллы вариантам'));
    }
    return {errors:unique(errors),warnings:unique(warnings),ok:errors.length===0};
  }
  /* Хотя бы у одного вопроса есть ненулевой вес варианта ответа. */
  function questionsHaveScores(){
    try{
      const list=(typeof questions!=='undefined'&&Array.isArray(questions))?questions:[];
      return list.some(q=>Array.isArray(q.optionWeights)&&q.optionWeights.some(weight=>Number(weight)>0));
    }catch(e){return true}
  }

  /* ── действия с периодами ────────────────────────────────────── */
  function nextBlockId(plan){
    const used={};
    plan.blocks.forEach(block=>{used[block.id]=true});
    let n=plan.blocks.length+1;
    while(used['b'+n])n+=1;
    return 'b'+n;
  }
  function addPeriod(){
    if(!tlState)return;
    const max=maxTotal();
    const total=totalDays(tlState.plan);
    if(total>=max){
      showToastSafe(tr('Достигнут предел — расписание не длиннее')+' '+max+' '+daysWord(max));
      return;
    }
    tlState.notice=null;
    const duration=Math.min(7,max-total);
    const block={
      id:nextBlockId(tlState.plan),
      fromDay:0,
      toDay:0,
      duration,
      kind:'full',
      uniformThreshold:true,
      threshold:{mode:'percent',value:50,direction:DIR_LESS},
      questionThresholds:{},
      include:'all',
      questionIds:[],
      affectsNext:false,
      patientTitle:KIND_DEFAULT_TITLE.full
    };
    tlState.plan.blocks.push(block);
    recalcDays(tlState.plan);
    renderBody();
    const input=document.querySelector('[data-hdsch-duration="'+block.id+'"]');
    if(input)try{input.focus();if(input.select)input.select()}catch(e){/* фокус не критичен */}
  }
  /* v276 — перестановка элементов местами с соседом.
     Кнопки «↑»/«↓» стоят в каждой карточке (и периода, и дня тестирования).
     Это обычные <button>: доступны с клавиатуры (Tab + Enter/пробел) и имеют
     aria-label «Переместить выше/ниже». Перестановка меняет блок с соседним,
     дальше работают общие механизмы: recalcDays раскладывает дни подряд
     (fromDay/toDay пересчитываются), renderBody обновляет полосу обзора,
     «Итого» и проверку. Отмена — как у остальных правок окна: «Отмена»
     закрывает без записи, а крестик/Esc/фон сохраняют изменения (v281,
     closeWithAutosave). */
  function moveButtonsHtml(block,index){
    const id=escapeHtmlSafe(block.id);
    const noun=escapeHtmlSafe(blockNoun(block,index+1));
    const count=tlState&&tlState.plan?tlState.plan.blocks.length:0;
    const upTitle=escapeHtmlSafe(tr('Переместить выше'));
    const downTitle=escapeHtmlSafe(tr('Переместить ниже'));
    return '<span class="hdsch-move-group">'
      +'<button class="hdsch-move" data-hdsch-move="'+id+'" data-hdsch-dir="-1" type="button" title="'+upTitle+'" aria-label="'+escapeHtmlSafe(tr('Переместить выше')+' — '+noun)+'"'+(index<=0?' disabled':'')+'>↑</button>'
      +'<button class="hdsch-move" data-hdsch-move="'+id+'" data-hdsch-dir="1" type="button" title="'+downTitle+'" aria-label="'+escapeHtmlSafe(tr('Переместить ниже')+' — '+noun)+'"'+(index>=count-1?' disabled':'')+'>↓</button>'
      +'</span>';
  }
  /* v277 — ручка перетаскивания в карточке периода и дня тестирования.
     Карточка целиком НЕ draggable: тянуть можно только за ручку, поэтому
     поля ввода, селекты и чекбоксы внутри неё не мешают. role="button" +
     tabindex: на ручку можно встать с клавиатуры (↑/↓ рядом остаются основным
     клавиатурным путём), aria-grabbed переключается на время жеста. */
  function gripHtml(block,index){
    const id=escapeHtmlSafe(block.id);
    const noun=escapeHtmlSafe(blockNoun(block,index+1));
    const hint=escapeHtmlSafe(tr(DRAG_HINT));
    return '<span class="hdsch-grip" data-hdsch-grip="'+id+'" draggable="true" role="button" tabindex="0"'
      +' aria-grabbed="false" title="'+hint+'" aria-label="'+hint+' — '+noun+'">'
      +'<span class="hdsch-grip-dots" aria-hidden="true">⋮⋮</span></span>';
  }
  /* v277 — общая перестановка блока на новую позицию. Им пользуются и кнопки
     ↑/↓, и перетаскивание: массив plan.blocks переставляется, затем recalcDays
     раскладывает дни подряд, resetInvalidSources снимает устаревшие ссылки на
     тестирование, renderBody перерисовывает карточки, полосу обзора и «Итого».
     toIndex — позиция в массиве ПОСЛЕ удаления перемещаемого блока (так её
     считают и «сосед», и drop). options.focus: 'grip' — вернуть фокус на ручку
     перемещённой карточки (мышь), 'buttons' — на ↑/↓ (клавиатура). */
  function applyBlockOrder(movedId,toIndex,options){
    if(!tlState)return false;
    const blocks=tlState.plan.blocks;
    const from=blocks.findIndex(block=>block.id===movedId);
    if(from<0)return false;
    const index=Math.max(0,Math.min(Math.round(Number(toIndex)),blocks.length-1));
    if(!Number.isFinite(index)||index===from)return false;
    tlState.notice=null;
    const moved=blocks.splice(from,1)[0];
    /* После splice массив короче на один: позиция для вставки — 0..length
       (length — вставка в конец). */
    blocks.splice(Math.min(Math.max(0,index),blocks.length),0,moved);
    recalcDays(tlState.plan);
    const dropped=resetInvalidSources();
    renderBody();
    const focus=options&&options.focus;
    if(focus==='grip'){
      pendingGripFocus=moved.id;
      focusGrip(moved.id);
    }else{
      focusMoveButtons(moved.id,options&&Number(options.delta)<0?-1:1);
    }
    announceDroppedSources(dropped);
    return true;
  }
  /* Снятые ссылки на тестирование: мягкое предупреждение в блоке проверки и
     тост. Сохранять по-прежнему можно, но ссылку вернуть придётся вручную —
     иначе RepeatPlan.checkSources отклонил бы определение. */
  function announceDroppedSources(dropped){
    if(!dropped||!dropped.length||!tlState)return;
    tlState.notice=tr('Ссылка на день тестирования снята:')+' '+dropped.join(', ')
      +' — '+tr('тестирование оказалось ниже периода.');
    renderIssues();
    showToastSafe(tlState.notice);
  }
  function moveBlock(id,delta){
    if(!tlState)return false;
    const blocks=tlState.plan.blocks;
    const index=blocks.findIndex(block=>block.id===id);
    if(index<0)return false;
    const step=Number(delta)<0?-1:1;
    const target=index+step;
    if(target<0||target>=blocks.length)return false;
    return applyBlockOrder(id,target,{focus:'buttons',delta:step});
  }

  /* ── v277: перетаскивание мышью ─────────────────────────────────
     Обработчики делегированы контейнерам (список карточек, полоса обзора):
       dragstart — только с ручки (карточка) или с плашки; id блока пишется в
                   dataTransfer text/plain (часть браузеров без данных жест не
                   начинает);
       dragover  — preventDefault, иначе drop запрещён; позиция вставки — по
                   половине цели (Y у карточки, X у плашки), цель подсвечена;
       drop      — applyBlockOrder с фокусом на ручку перемещённой карточки;
       dragend   — снимает подсветку/прозрачность/aria-grabbed.
     Esc во время жеста взводит dragCancelled: drop после него ничего не меняет
     (и окно не закрывается — это отмена перетаскивания, а не всего окна). */
  function chipElement(id){return document.querySelector('#hdschStrip .hdsch-chip[data-hdsch-chip="'+id+'"]')}
  function gripElement(id){return document.querySelector('[data-hdsch-grip="'+id+'"]')}
  function focusGrip(id){
    const grip=gripElement(id);
    if(grip)try{grip.focus()}catch(e){/* фокус не критичен */}
  }
  function clearDropMarkers(){
    [].slice.call(document.querySelectorAll('.is-drop-before,.is-drop-after')).forEach(node=>{
      node.classList.remove('is-drop-before','is-drop-after');
    });
    if(dragState){
      dragState.targetKind=null;
      dragState.targetId=null;
      dragState.place=null;
    }
  }
  function dropPlace(event,node,axis){
    const rect=node.getBoundingClientRect();
    if(axis==='x')return event.clientX<rect.left+rect.width/2?'before':'after';
    return event.clientY<rect.top+rect.height/2?'before':'after';
  }
  function setDropTarget(kind,node,id,place){
    if(!dragState)return;
    if(dragState.targetKind===kind&&dragState.targetId===id&&dragState.place===place)return;
    clearDropMarkers();
    if(!dragState)return;
    dragState.targetKind=kind;
    dragState.targetId=id;
    dragState.place=place;
    node.classList.add(place==='before'?'is-drop-before':'is-drop-after');
  }
  function startDrag(kind,id,event){
    if(!tlState||!id)return;
    dragCancelled=false;
    pendingGripFocus=null;
    dragState={kind,id,targetKind:null,targetId:null,place:null};
    if(event&&event.dataTransfer){
      try{
        event.dataTransfer.effectAllowed='move';
        event.dataTransfer.setData('text/plain',id);
        event.dataTransfer.setData('application/x-healthdiary-schedule-block',id);
      }catch(e){/* dataTransfer может быть недоступен */}
    }
    const card=kind==='card'?cardElement(id):null;
    const chip=kind==='chip'?chipElement(id):null;
    const grip=gripElement(id);
    if(grip)try{grip.setAttribute('aria-grabbed','true')}catch(e){/* атрибут не критичен */}
    const list=document.getElementById('hdschList');
    const strip=document.getElementById('hdschStrip');
    if(list)try{list.setAttribute('aria-dropeffect','move')}catch(e){/* не критично */}
    if(strip)try{strip.setAttribute('aria-dropeffect','move')}catch(e){/* не критично */}
    /* Полупрозрачность — следующим тактом: Chrome снимает «призрак» в момент
       dragstart, и уже приглушённая карточка дала бы бледный образ. */
    const node=card||chip;
    if(node)setTimeout(()=>{
      if(dragState&&dragState.kind===kind&&dragState.id===id)node.classList.add('hdsch-dragging');
    },0);
  }
  function endDrag(){
    if(dragState){
      const state=dragState;
      const card=cardElement(state.id);
      const chip=chipElement(state.id);
      if(card)card.classList.remove('hdsch-dragging');
      if(chip)chip.classList.remove('hdsch-dragging');
      const grip=gripElement(state.id);
      if(grip)try{grip.setAttribute('aria-grabbed','false')}catch(e){/* не критично */}
    }
    clearDropMarkers();
    const list=document.getElementById('hdschList');
    const strip=document.getElementById('hdschStrip');
    if(list)list.removeAttribute('aria-dropeffect');
    if(strip)strip.removeAttribute('aria-dropeffect');
    dragState=null;
    dragCancelled=false;
    const focusId=pendingGripFocus;
    pendingGripFocus=null;
    if(focusId)focusGrip(focusId);
  }
  function onDragEnd(){endDrag()}
  function onListDragStart(event){
    const target=event.target;
    const grip=target&&target.nodeType===1&&target.closest?target.closest('[data-hdsch-grip]'):null;
    if(grip){
      startDrag('card',grip.getAttribute('data-hdsch-grip'),event);
      return;
    }
    /* Всё остальное в карточке (поля, селекты, чекбоксы, выделенный текст)
       тянем запрещённо: перестановка — только за ручку. */
    if(event.preventDefault)event.preventDefault();
  }
  function onStripDragStart(event){
    const target=event.target;
    const chip=target&&target.nodeType===1&&target.closest?target.closest('.hdsch-chip'):null;
    const id=chip?chip.getAttribute('data-hdsch-chip'):null;
    if(id){
      startDrag('chip',id,event);
      return;
    }
    if(event.preventDefault)event.preventDefault();
  }
  function onListDragOver(event){
    if(!dragState||dragState.kind!=='card')return;
    if(event.preventDefault)event.preventDefault();
    try{if(event.dataTransfer)event.dataTransfer.dropEffect='move'}catch(e){/* не критично */}
    const target=event.target;
    const card=target&&target.nodeType===1&&target.closest?target.closest('.hdsch-period'):null;
    const id=card?card.getAttribute('data-period-id'):null;
    if(!card||!id||id===dragState.id){clearDropMarkers();return}
    setDropTarget('card',card,id,dropPlace(event,card,'y'));
  }
  function onStripDragOver(event){
    if(!dragState||dragState.kind!=='chip')return;
    if(event.preventDefault)event.preventDefault();
    try{if(event.dataTransfer)event.dataTransfer.dropEffect='move'}catch(e){/* не критично */}
    const target=event.target;
    const chip=target&&target.nodeType===1&&target.closest?target.closest('.hdsch-chip'):null;
    const id=chip?chip.getAttribute('data-hdsch-chip'):null;
    if(!chip||!id||id===dragState.id){clearDropMarkers();return}
    setDropTarget('chip',chip,id,dropPlace(event,chip,'x'));
  }
  function onListDrop(event){
    if(!dragState||dragState.kind!=='card')return;
    if(event.preventDefault)event.preventDefault();
    const cancelled=dragCancelled;
    const movedId=dragState.id;
    const targetId=dragState.targetId;
    const place=dragState.place||'before';
    endDrag();
    if(cancelled||!targetId)return;
    reorderByDrag(movedId,targetId,place);
  }
  function onStripDrop(event){
    if(!dragState||dragState.kind!=='chip')return;
    if(event.preventDefault)event.preventDefault();
    const cancelled=dragCancelled;
    const movedId=dragState.id;
    const targetId=dragState.targetId;
    const place=dragState.place||'before';
    endDrag();
    if(cancelled||!targetId)return;
    reorderByDrag(movedId,targetId,place);
  }
  /* Позиция вставки по положению цели: «перед целью» — индекс цели в массиве
     без перемещаемого блока, «после» — на единицу больше. Совпадение с текущей
     позицией — не перестановка (ни перерисовки, ни тоста). */
  function reorderByDrag(movedId,targetId,place){
    if(!tlState||!movedId||!targetId||movedId===targetId)return false;
    const blocks=tlState.plan.blocks;
    if(blocks.findIndex(block=>block.id===movedId)<0)return false;
    const rest=blocks.filter(block=>block.id!==movedId);
    const targetIndex=rest.findIndex(block=>block.id===targetId);
    if(targetIndex<0)return false;
    return applyBlockOrder(movedId,targetIndex+(place==='after'?1:0),{focus:'grip'});
  }
  /* Ручка — это role="button": Enter/пробел подсказывают жест (иначе кнопка
     молчала бы), стрелки вверх/вниз переставляют блок с соседом и оставляют
     фокус на ручке. Основной клавиатурный путь — кнопки ↑/↓ рядом. */
  function onGripKeyDown(event){
    const target=event.target;
    const grip=target&&target.nodeType===1&&target.closest?target.closest('[data-hdsch-grip]'):null;
    if(!grip)return;
    const id=grip.getAttribute('data-hdsch-grip');
    if(!id)return;
    if(event.key==='ArrowUp'||event.key==='ArrowDown'){
      event.preventDefault();
      if(moveBlock(id,event.key==='ArrowUp'?-1:1))focusGrip(id);
      return;
    }
    if(event.key==='Enter'||event.key===' '||event.key==='Spacebar'){
      event.preventDefault();
      showToastSafe(tr(DRAG_HINT));
    }
  }
  /* Ссылка периода на тестирование верна, только если тестирование стоит
     строго выше периода. После перестановки она может устареть: снимаем такие
     ссылки и возвращаем подписи снятых, чтобы показать предупреждение. */
  function resetInvalidSources(){
    const out=[];
    if(!tlState)return out;
    tlState.plan.blocks.forEach((block,index)=>{
      if(isTestBlock(block))return;
      const id=normalizeSourceTestId(block.sourceTestId);
      if(!id)return;
      if(validSourceTestId(tlState.plan,index,id))return;
      const test=tlState.plan.blocks.find(item=>item.id===id);
      block.sourceTestId=null;
      out.push(blockNoun(block,index+1)+(test?(' ('+testOptionLabel(test)+')'):''));
    });
    return out;
  }
  /* Фокус после перестановки: та же кнопка того же блока, а если она стала
     недоступной (блок уехал в край) — соседняя, чтобы клавиатурный пользователь
     не потерял место в списке. */
  function focusMoveButtons(id,step){
    const same=document.querySelector('[data-hdsch-move="'+id+'"][data-hdsch-dir="'+(step<0?'-1':'1')+'"]');
    if(same&&!same.disabled){try{same.focus()}catch(e){/* фокус не критичен */}return}
    const other=document.querySelector('[data-hdsch-move="'+id+'"]:not([disabled])');
    if(other)try{other.focus()}catch(e){/* фокус не критичен */}
  }
  function removePeriod(id){
    if(!tlState)return;
    const index=tlState.plan.blocks.findIndex(block=>block.id===id);
    if(index<0)return;
    tlState.notice=null;
    tlState.plan.blocks.splice(index,1);
    delete tlState.expanded[id];
    delete tlState.search[id];
    /* Удалённый день тестирования не должен остаться источником вопросов у
       периодов: ссылка снимается, иначе план не пройдёт проверку. */
    tlState.plan.blocks.forEach(block=>{
      if(block.sourceTestId===id)block.sourceTestId=null;
    });
    recalcDays(tlState.plan);
    renderBody();
    const next=tlState.plan.blocks[Math.min(index,tlState.plan.blocks.length-1)];
    const target=next?document.querySelector('[data-hdsch-remove="'+next.id+'"]'):document.querySelector('#hdschEmpty .hdsch-add');
    if(target)try{target.focus()}catch(e){/* фокус не критичен */}
  }
  /* v272: «Добавить день тестирования» — элемент того же списка, что и
     периоды, поэтому он встаёт в конец и занимает ровно один день: дальше
     recalcDays раскладывает дни подряд, и общая сумма растёт на 1. */
  function addTestDay(){
    if(!tlState)return;
    const max=maxTotal();
    const total=totalDays(tlState.plan);
    if(total>=max){
      showToastSafe(tr('Достигнут предел — расписание не длиннее')+' '+max+' '+daysWord(max));
      return;
    }
    tlState.notice=null;
    const block={
      id:nextBlockId(tlState.plan),
      fromDay:0,
      toDay:0,
      duration:1,
      kind:TEST_KIND,
      uniformThreshold:true,
      threshold:{mode:'percent',value:50,direction:DIR_LESS},
      questionThresholds:{},
      include:'below',
      questionIds:[],
      affectsNext:false,
      patientTitle:KIND_DEFAULT_TITLE[TEST_KIND],
      sourceTestId:null
    };
    tlState.plan.blocks.push(block);
    recalcDays(tlState.plan);
    renderBody();
    const input=document.querySelector('[data-hdsch-norm-value="'+block.id+'"][data-hdsch-norm-mode="percent"]');
    if(input)try{input.focus();if(input.select)input.select()}catch(e){/* фокус не критичен */}
  }
  function applyKindDefaults(block){
    block.patientTitle=KIND_DEFAULT_TITLE[block.kind]||'Все вопросы';
    if(block.kind==='full'||block.kind==='pause'){
      block.include='all';
    }else if(block.include==='all'){
      block.include='below';
    }
    if(!block.threshold)block.threshold={mode:'percent',value:null,direction:DIR_LESS};
    const mode=modeOf(block.threshold.mode);
    if(block.threshold.value!=null)block.threshold.value=clampThreshold(mode,block.threshold.value);
    if(block.kind==='below'||block.kind==='review'){
      Object.keys(block.questionThresholds||{}).forEach(key=>{
        const entry=block.questionThresholds[key];
        if(!entry)return;
        entry.mode=mode;
        if(entry.value!=null)entry.value=clampThreshold(mode,entry.value);
      });
    }
  }
  function applyPreset(kind){
    if(!tlState)return false;
    const plan=presetPlan(kind==='month'?'month':'week');
    if(!plan)return false;
    /* v276: пресет не переключает отсчёт — выбранный «Календарные дни»
       сохраняется, иначе готовый набор молча возвращал «Дни цикла» и
       календарное покрытие месяца не считалось. */
    plan.anchoring=tlState.plan.anchoring==='calendar'?'calendar':'cycle';
    recalcDays(plan);
    tlState.plan=plan;
    tlState.expanded={};
    tlState.search={};
    tlState.notice=null;
    renderAnchoring();
    renderBody();
    const first=document.querySelector('[data-hdsch-duration]');
    if(first)try{first.focus()}catch(e){/* фокус не критичен */}
    return true;
  }
  function clearSchedule(){
    if(!tlState)return false;
    tlState.plan=emptyPlan(tlState.plan.anchoring);
    tlState.expanded={};
    tlState.search={};
    tlState.notice=null;
    renderBody();
    const add=document.querySelector('#hdschEmpty .hdsch-add');
    if(add)try{add.focus()}catch(e){/* фокус не критичен */}
    return true;
  }
  function setAnchoring(value){
    if(!tlState)return;
    tlState.plan.anchoring=value==='calendar'?'calendar':'cycle';
    /* v276: пересчёт применяет (или снимает) продление последнего периода до
       конца месяца — дни, полоса обзора и «Итого» сразу отражают режим. */
    recalcDays(tlState.plan);
    tlState.notice=null;
    renderBody();
  }

  /* ── сохранение ──────────────────────────────────────────────── */
  /* Общий путь записи для «Сохранить» и для автосохранения при закрытии
     (v281): сначала проверка плана, потом toPayload и запись в
     surveyMeta.repeatPlan. Возвращает {ok, changed, canonical, warnings}:
     changed === false — в определение писать нечего (план совпал с уже
     записанным), ok === false — есть блокирующие ошибки, окно закрывать нельзя. */
  function persistPlan(){
    if(!tlState)return {ok:false,changed:false,canonical:null,warnings:[],errors:[]};
    recalcDays(tlState.plan);
    const result=validatePlan(tlState.plan);
    if(result.errors.length){
      renderIssues();
      return {ok:false,changed:false,canonical:null,warnings:result.warnings,errors:result.errors};
    }
    const canonical=toPayload(tlState.plan);
    const baseline=storedPayload();
    const changed=JSON.stringify(baseline)!==JSON.stringify(canonical);
    if(changed){
      const meta=surveyMetaSafe();
      if(meta){
        if(canonical)meta.repeatPlan=canonical;
        else try{delete meta.repeatPlan}catch(e){/* ключ мог быть неконфигурируемым */}
      }
      /* Черновик восстановления после перезагрузки берёт тот же surveyMeta —
         отдельного ключа плану не нужно (v240: единый сборщик определения). */
      if(typeof hdSaveBuilderRecoverySnapshot==='function'){
        try{hdSaveBuilderRecoverySnapshot()}catch(e){/* снимок не критичен */}
      }
    }
    return {ok:true,changed,canonical,warnings:result.warnings,errors:[]};
  }
  /* Есть ли в черновике окна правки относительно того, что уже в определении.
     Сравниваются нормализованные payload'ы — как у «Сохранить» (v234): открыть
     и закрыть окно без правок не должно создавать версию. */
  function planChanged(){
    if(!tlState)return false;
    try{
      return JSON.stringify(toPayload(tlState.plan))!==JSON.stringify(tlState.stored);
    }catch(e){return true}
  }
  function saveSchedule(){
    if(!tlState)return false;
    const saved=persistPlan();
    if(!saved.ok){
      showToastSafe(saved.errors[0]);
      return false;
    }
    closeSchedule();
    syncAdaptiveBlock();
    if(!saved.changed){
      showToastSafe(tr('Расписание не изменено — в определение не записано'));
    }else if(!saved.canonical){
      showToastSafe(tr('Расписание очищено'));
    }else{
      showToastSafe(saved.warnings.length
        ?(tr('Расписание сохранено с предупреждениями')+': '+saved.warnings[0])
        :tr('Расписание сохранено'));
    }
    return true;
  }
  /* v281 — закрытие окна не теряет правки.
     Крестик «×», Esc и клик по фону идут сюда: если план изменён, он
     сохраняется тем же путём, что и «Сохранить» (persistPlan → toPayload →
     surveyMeta.repeatPlan), и только потом окно закрывается, с тостом
     «Изменения расписания сохранены». Если изменений нет — окно закрывается
     молча. Если сохранить нельзя (пустая норма, меньше 7 дней, пересечения и
     т.п.) — окно ОСТАЁТСЯ открытым, блок проверки показывает ошибки, тост
     повторяет первую: закрытие молча выбросило бы правки, ради которых
     человек и открывал окно. «Отмена» в подвале — единственный путь закрыть
     без записи (подсказка «Закрыть без сохранения»). */
  function closeWithAutosave(){
    if(!tlState){closeSchedule();return true}
    if(!planChanged()){closeSchedule();return true}
    const saved=persistPlan();
    if(!saved.ok){
      showToastSafe(saved.errors[0]);
      return false;
    }
    closeSchedule();
    syncAdaptiveBlock();
    if(saved.changed)showToastSafe(tr('Изменения расписания сохранены'));
    return true;
  }
  /* «Отмена»: закрыть без записи, даже если план изменён или не проходит
     проверку — это осознанный отказ от правок. */
  function closeWithoutSaving(){
    closeSchedule();
    return true;
  }

  /* ── запуск ──────────────────────────────────────────────────── */
  function init(){
    const modal=document.getElementById('repeatTimelineModal');
    /* v281: клик по фону закрывает окно, но не теряет правки — тот же путь,
       что у крестика и Esc (closeWithAutosave). */
    if(modal){
      modal.addEventListener('mousedown',event=>{if(event.target===modal)closeWithAutosave()});
    }
    const list=document.getElementById('hdschList');
    if(list){
      list.addEventListener('input',onListInput);
      list.addEventListener('change',onListChange);
      list.addEventListener('click',onListClick);
      /* v277: перестановка перетаскиванием — карточка только за ручку. */
      list.addEventListener('dragstart',onListDragStart);
      list.addEventListener('dragover',onListDragOver);
      list.addEventListener('drop',onListDrop);
      list.addEventListener('dragend',onDragEnd);
      list.addEventListener('keydown',onGripKeyDown);
    }
    const strip=document.getElementById('hdschStrip');
    if(strip){
      /* Плашки полосы обзора — второй способ перестановки. */
      strip.addEventListener('dragstart',onStripDragStart);
      strip.addEventListener('dragover',onStripDragOver);
      strip.addEventListener('drop',onStripDrop);
      strip.addEventListener('dragend',onDragEnd);
    }
    syncAdaptiveBlock();
    /* enterBuilder вызывается router.js после восстановления surveyMeta —
       оборачиваем, чтобы статус блока обновился и при повторном входе. */
    if(typeof window.enterBuilder==='function'){
      const previousEnter=window.enterBuilder;
      window.enterBuilder=function(){
        const result=previousEnter.apply(this,arguments);
        try{syncAdaptiveBlock()}catch(e){/* статус не критичен */}
        return result;
      };
    }
    setTimeout(()=>{try{syncAdaptiveBlock()}catch(e){/* статус не критичен */}},80);
  }

  /* Публичные точки входа: inline-обработчики в builder.html и тесты.
     v281: closeRepeatTimeline — закрытие с автосохранением (крестик, Esc,
     фон); hdtlCancelSchedule — «Отмена»: закрыть без записи. */
  window.openRepeatTimeline=openSchedule;
  window.closeRepeatTimeline=closeWithAutosave;
  window.hdtlCloseSchedule=closeWithAutosave;
  window.hdtlCancelSchedule=closeWithoutSaving;
  window.saveRepeatTimeline=saveSchedule;
  window.hdtlAddPeriod=addPeriod;
  window.hdtlAddTest=addTestDay;
  window.hdtlAddTestDay=addTestDay;
  window.hdtlRemovePeriod=removePeriod;
  /* v276: перестановка элементов и длина текущего месяца — для проверок. */
  window.hdtlMoveBlock=moveBlock;
  window.hdtlMonthDays=monthLength;
  window.hdtlCoveredDays=function(){return tlState?coveredDays(tlState.plan):0};
  window.hdtlAddBlock=addPeriod;
  window.hdtlDeleteBlock=removePeriod;
  window.hdtlSetAnchoring=setAnchoring;
  window.hdtlApplyPreset=applyPreset;
  window.hdtlClearSchedule=clearSchedule;
  window.hdRepeatSyncAdaptiveBlock=syncAdaptiveBlock;
  window.hdtlPresetPlan=presetPlan;
  window.hdtlNormalizePlan=normalizePlan;
  window.hdtlPlanPayload=toPayload;
  window.hdtlStatusText=statusText;
  window.hdtlDebugState=function(){
    if(!tlState)return null;
    return {
      plan:clone(tlState.plan),
      stored:storedPayload(),
      expanded:Object.assign({},tlState.expanded),
      anchoring:tlState.plan.anchoring,
      total:totalDays(tlState.plan)
    };
  };
  window.hdtlMetaPlan=metaPlan;

  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',init,{once:true});
  else init();
})();


/* ================= v270 — раздел перетаскивается за пустое место внутри рамки ========
   Жест за пустое место внутри рамки обслуживает block.onmousedown →
   startSafeSectionDrag (js/builder-section-connection-geometry.js): рамка лежит
   под карточками (z-index 0 против 3), поэтому mousedown по её отступам (36/64/12 px)
   и промежуткам между карточками приходит в саму рамку. Но обнаружить это было
   нельзя: у рамки не было ни подсказки, ни визуального признака жеста, а раздел
   БЕЗ карточек вообще не двигался (early return в обработчике). Здесь:
     • рамке ставится подсказка (title + aria-label + role=group) — жест должен быть
       обнаружим без инструкции;
     • подсказка обновляется на КАЖДОЙ перерисовке (обёртка renderNodes):
       renderNodes переиспользует рамки, а не пересоздаёт их, поэтому «один раз при
       создании» не годится;
     • раздел без карточек тоже переносится: в startSafeSectionDrag для него есть
       режим frame, позиция пишется в __canvasAnchorX/__canvasAnchorY, а id
       запоминается в наборе ручных анкоров (см. stackEmptySections выше).
   Курсоры (grab над пустым местом, grabbing во время переноса) — блок v270 в css/08. */
(function(){
  if(!document.body||document.body.dataset.page!=='builder')return;
  const HINT='Перетащите раздел за пустое место внутри рамки (или за заголовок)';
  const ARIA='Раздел на холсте. Перетаскивается за пустое место внутри рамки или за заголовок';
  function decorateFrames(){
    document.querySelectorAll('#canvasStage .section-canvas-block[data-section-id]').forEach(block=>{
      if(!block.getAttribute('title'))block.setAttribute('title',HINT);
      if(!block.getAttribute('aria-label'))block.setAttribute('aria-label',ARIA);
      if(!block.getAttribute('role'))block.setAttribute('role','group');
    });
  }
  function wrapRenderNodes(){
    if(typeof renderNodes!=='function')return;
    const previous=renderNodes;
    const wrapped=function(){
      const result=previous.apply(this,arguments);
      try{decorateFrames()}catch(error){if(window.console&&console.warn)console.warn('Подсказка рамки раздела не обновлена',error);}
      return result;
    };
    renderNodes=wrapped;
    window.renderNodes=wrapped;
  }
  wrapRenderNodes();
  document.addEventListener('DOMContentLoaded',decorateFrames);
  setTimeout(decorateFrames,120);
  setTimeout(decorateFrames,600);
})();
