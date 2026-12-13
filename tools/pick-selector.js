/**
 * pick-selector.js — замена кнопке аннотации.
 *
 * Как пользоваться:
 *   1. Открой страницу в Chrome (например http://127.0.0.1:8765/builder.html).
 *   2. F12 → вкладка Console.
 *   3. Вставь весь текст этого файла, нажми Enter.
 *   4. Кликай по элементам — селектор копируется в буфер и печатается в консоли.
 *   5. Вставь селектор мне в сообщение вместе с замечанием.
 *
 * Ctrl+Shift+C или повторный запуск — выключить режим.
 */
(() => {
  if (window.__dshPickOff) {
    window.__dshPickOff();
    delete window.__dshPickOff;
    console.log('Режим выбора элемента выключен.');
    return;
  }

  const OWN_CLASSES = new Set(['is-active', 'is-open', 'is-selected', 'is-hover', 'active']);

  function shortClasses(el) {
    return [...el.classList]
      .filter((c) => c && !OWN_CLASSES.has(c) && !c.startsWith('ng-'))
      .slice(0, 2);
  }

  function sameSiblings(el) {
    const parent = el.parentElement;
    if (!parent) return 0;
    const tag = el.tagName;
    const cls = el.className;
    return [...parent.children].filter((c) => c.tagName === tag && c.className === cls).length;
  }

  function selectorFor(el) {
    const parts = [];
    let node = el;
    while (node && node.nodeType === 1 && node !== document.documentElement) {
      if (node.id) {
        parts.unshift('#' + CSS.escape(node.id));
        break;
      }
      let part = node.tagName.toLowerCase();
      const classes = shortClasses(node);
      if (classes.length) part += '.' + classes.map((c) => CSS.escape(c)).join('.');

      // Уточняем позицию только когда без неё селектор неоднозначен.
      if (!node.id && sameSiblings(node) > 1) {
        const index = [...node.parentElement.children].indexOf(node) + 1;
        part += ':nth-child(' + index + ')';
      }

      parts.unshift(part);

      // Дошли до осмысленной точки — дальше уточнять не нужно.
      if (node.id || shortClasses(node).length) break;
      node = node.parentElement;
    }
    return parts.join(' > ');
  }

  function describe(el) {
    const text = (el.innerText || el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 60);
    return {
      tag: el.tagName.toLowerCase(),
      text,
      selector: selectorFor(el),
    };
  }

  function onClick(event) {
    event.preventDefault();
    event.stopPropagation();
    event.stopImmediatePropagation();

    const info = describe(event.target);
    const line = info.selector;

    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(line).catch(() => {});
    }
    console.log('%c' + line, 'font-weight:bold;color:#2b6cb0');
    console.log('текст:', JSON.stringify(info.text));

    const badge = document.createElement('div');
    badge.textContent = line + (info.text ? '  ·  «' + info.text + '»' : '');
    Object.assign(badge.style, {
      position: 'fixed',
      left: event.clientX + 12 + 'px',
      top: event.clientY + 12 + 'px',
      zIndex: '2147483647',
      maxWidth: '70vw',
      padding: '6px 10px',
      borderRadius: '6px',
      background: '#0f1115',
      color: '#fff',
      font: '12px/1.4 ui-monospace, monospace',
      pointerEvents: 'none',
      opacity: '0.95',
    });
    document.body.appendChild(badge);
    setTimeout(() => badge.remove(), 2200);
  }

  document.addEventListener('click', onClick, true);
  window.__dshPickOff = () => {
    document.removeEventListener('click', onClick, true);
  };

  console.log('Режим выбора включён: кликай по элементам. Повторный запуск — выключить.');
})();
