/* ==========================================================================
   CandInvest — Dropdowns Customizados Dark & Central Educativa (Modo Iniciante)
   ========================================================================== */

/* ==========================================================================
   Central Educativa (Drawer Guia + Toggle Modo Iniciante + Popover ?)
   ========================================================================== */

function openGuideDrawer() {
  state.guideOpen = true;
  document.getElementById('guide-backdrop')?.classList.remove('hidden');
  document.getElementById('guide-drawer')?.classList.remove('hidden');
  document.getElementById('guide-fab')?.setAttribute('aria-expanded', 'true');
  switchGuideTab(state.guideTab || 'indicadores');
}

function closeGuideDrawer() {
  state.guideOpen = false;
  document.getElementById('guide-backdrop')?.classList.add('hidden');
  document.getElementById('guide-drawer')?.classList.add('hidden');
  document.getElementById('guide-fab')?.setAttribute('aria-expanded', 'false');
}

function switchGuideTab(tabName) {
  state.guideTab = tabName;
  document.querySelectorAll('[data-guide-tab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.guideTab === tabName);
  });
  ['indicadores', 'regras', 'fontes'].forEach(id => {
    document.getElementById(`guide-pane-${id}`)?.classList.toggle('hidden', id !== tabName);
  });
}

function applyBeginnerMode(enabled) {
  const on = Boolean(enabled);
  state.beginnerMode = on;
  document.body.classList.toggle('beginner-mode-on', on);
  const toggleEl = document.getElementById('beginner-mode-toggle');
  if (toggleEl) toggleEl.checked = on;
  document.getElementById('guide-fab-bm-dot')?.classList.toggle('hidden', !on);
  try {
    localStorage.setItem(STORAGE_BEGINNER_KEY, on ? 'true' : 'false');
  } catch (_) {}
  if (!on) hideBeginnerPopover();
}

let bmPopoverEl = null;
function showBeginnerPopover(triggerEl) {
  const key = triggerEl?.dataset?.bmKey;
  const tip = BEGINNER_TIPS[key];
  if (!tip) return;
  if (!bmPopoverEl) {
    bmPopoverEl = document.createElement('div');
    bmPopoverEl.className = 'bm-popover hidden';
    bmPopoverEl.setAttribute('role', 'tooltip');
    document.body.appendChild(bmPopoverEl);
  }
  bmPopoverEl.innerHTML = `<strong>${escapeHtml(tip.title)}</strong>${escapeHtml(tip.text)}`;
  bmPopoverEl.classList.remove('hidden');

  const rect = triggerEl.getBoundingClientRect();
  const popW = bmPopoverEl.offsetWidth || 260;
  const popH = bmPopoverEl.offsetHeight || 84;
  const left = Math.min(Math.max(10, rect.left - popW / 2 + rect.width / 2), Math.max(10, window.innerWidth - popW - 10));
  const top = (rect.top - popH - 10 > 8)
    ? rect.top - popH - 10
    : Math.min(window.innerHeight - popH - 10, rect.bottom + 8);
  bmPopoverEl.style.left = `${left}px`;
  bmPopoverEl.style.top = `${top}px`;
}

function hideBeginnerPopover() {
  if (bmPopoverEl) bmPopoverEl.classList.add('hidden');
}


/* ==========================================================================
   9. Dropdowns Customizados Dark (Substitui 100% dos <select> nativos)
   ========================================================================== */

let activeCustomSelect = null;

function closeActiveCustomSelect(restoreFocus = false) {
  if (!activeCustomSelect) return;
  const { wrap, menu, trigger, onReposition, onOutsideClick, onDocKeydown } = activeCustomSelect;
  wrap.classList.remove('is-open');
  trigger.setAttribute('aria-expanded', 'false');
  if (menu && menu.parentNode) menu.parentNode.removeChild(menu);
  window.removeEventListener('scroll', onReposition, true);
  window.removeEventListener('resize', onReposition);
  document.removeEventListener('mousedown', onOutsideClick, true);
  document.removeEventListener('keydown', onDocKeydown, true);
  activeCustomSelect = null;
  if (restoreFocus) trigger.focus();
}

function refreshCustomSelect(selectEl) {
  if (!selectEl) return;
  const api = selectEl._cselect;
  if (!api) {
    initCustomSelects(selectEl.parentElement || document);
    return;
  }
  api.syncLabel();
}

function initCustomSelects(root = document) {
  if (!root) return 0;
  const selects = root.querySelectorAll ? root.querySelectorAll('select') : [];
  let converted = 0;

  selects.forEach((select) => {
    if (select._cselect) {
      select._cselect.syncLabel();
      return;
    }

    select.classList.add('cselect-native-hidden');
    select.tabIndex = -1;
    select.setAttribute('aria-hidden', 'true');

    const wrap = document.createElement('div');
    wrap.className = 'cselect-wrap';
    if (select.id) wrap.dataset.cselectFor = select.id;

    const trigger = document.createElement('button');
    trigger.type = 'button';
    trigger.className = 'cselect-trigger';
    trigger.setAttribute('aria-haspopup', 'listbox');
    trigger.setAttribute('aria-expanded', 'false');

    const valueSpan = document.createElement('span');
    valueSpan.className = 'cselect-value';

    const chevron = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    chevron.setAttribute('class', 'cselect-chevron');
    chevron.setAttribute('viewBox', '0 0 20 20');
    chevron.setAttribute('fill', 'none');
    chevron.innerHTML = '<path d="M5.5 7.5L10 12L14.5 7.5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>';

    trigger.appendChild(valueSpan);
    trigger.appendChild(chevron);
    wrap.appendChild(trigger);

    select.parentNode.insertBefore(wrap, select.nextSibling);

    const syncLabel = () => {
      const selectedOpt = select.options[select.selectedIndex] || select.options[0];
      valueSpan.textContent = selectedOpt ? selectedOpt.textContent.trim() : '';
      trigger.disabled = Boolean(select.disabled);
    };

    const openMenu = () => {
      if (select.disabled) return;
      if (activeCustomSelect && activeCustomSelect.select === select) {
        closeActiveCustomSelect(true);
        return;
      }
      closeActiveCustomSelect(false);

      const allOptions = Array.from(select.options).map((opt, idx) => ({
        index: idx,
        value: opt.value,
        label: opt.textContent.trim(),
        disabled: opt.disabled
      }));

      const menu = document.createElement('div');
      menu.className = 'cselect-menu';
      menu.setAttribute('role', 'listbox');

      let searchInput = null;
      if (allOptions.length > 10) {
        const searchWrap = document.createElement('div');
        searchWrap.className = 'cselect-search-wrap';
        searchInput = document.createElement('input');
        searchInput.type = 'text';
        searchInput.className = 'cselect-search-input';
        searchInput.placeholder = 'Buscar opção...';
        searchInput.autocomplete = 'off';
        searchWrap.appendChild(searchInput);
        menu.appendChild(searchWrap);
      }

      const listEl = document.createElement('div');
      listEl.className = 'cselect-list';
      menu.appendChild(listEl);

      let filtered = allOptions;
      let highlightedIdx = Math.max(0, filtered.findIndex(o => o.value === select.value));

      const selectOption = (opt) => {
        if (!opt || opt.disabled) return;
        const changed = select.value !== opt.value;
        select.value = opt.value;
        syncLabel();
        closeActiveCustomSelect(true);
        if (changed) {
          select.dispatchEvent(new Event('change', { bubbles: true }));
        }
      };

      const renderList = () => {
        listEl.innerHTML = '';
        if (!filtered.length) {
          const empty = document.createElement('div');
          empty.className = 'cselect-empty';
          empty.textContent = 'Nenhuma opção encontrada.';
          listEl.appendChild(empty);
          return;
        }
        if (highlightedIdx < 0 || highlightedIdx >= filtered.length) highlightedIdx = 0;

        filtered.forEach((opt, i) => {
          const btn = document.createElement('button');
          btn.type = 'button';
          btn.className = 'cselect-option';
          btn.setAttribute('role', 'option');
          const isSelected = opt.value === select.value;
          btn.setAttribute('aria-selected', String(isSelected));
          if (isSelected) btn.classList.add('is-selected');
          if (i === highlightedIdx) btn.classList.add('is-highlighted');
          if (opt.disabled) btn.disabled = true;

          const lbl = document.createElement('span');
          lbl.className = 'cselect-option-label';
          lbl.textContent = opt.label;
          btn.appendChild(lbl);

          if (isSelected) {
            const check = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            check.setAttribute('class', 'cselect-check');
            check.setAttribute('viewBox', '0 0 20 20');
            check.setAttribute('fill', 'none');
            check.innerHTML = '<path d="M4.5 10.5L8.2 14.2L15.5 6.8" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>';
            btn.appendChild(check);
          }

          btn.addEventListener('mouseenter', () => {
            highlightedIdx = i;
            listEl.querySelectorAll('.cselect-option').forEach((el, idx) => {
              el.classList.toggle('is-highlighted', idx === highlightedIdx);
            });
          });
          btn.addEventListener('click', (ev) => {
            ev.preventDefault();
            ev.stopPropagation();
            selectOption(opt);
          });

          listEl.appendChild(btn);
        });
      };

      const positionMenu = () => {
        const rect = trigger.getBoundingClientRect();
        const minW = Math.max(rect.width, 168);
        const maxW = Math.min(window.innerWidth - 16, Math.max(minW, 300));
        menu.style.minWidth = `${minW}px`;
        menu.style.maxWidth = `${maxW}px`;

        const menuH = Math.min(menu.offsetHeight || 280, 320);
        const spaceBelow = window.innerHeight - rect.bottom - 10;
        const spaceAbove = rect.top - 10;
        const openAbove = spaceBelow < menuH && spaceAbove > spaceBelow;

        const top = openAbove
          ? Math.max(8, rect.top - menuH - 6)
          : Math.min(window.innerHeight - menuH - 8, rect.bottom + 6);
        const left = Math.min(
          Math.max(8, rect.left),
          Math.max(8, window.innerWidth - minW - 8)
        );
        menu.style.top = `${top}px`;
        menu.style.left = `${left}px`;
      };

      renderList();
      document.body.appendChild(menu);
      wrap.classList.add('is-open');
      trigger.setAttribute('aria-expanded', 'true');
      positionMenu();

      const selectedEl = listEl.querySelector('.cselect-option.is-selected');
      if (selectedEl) selectedEl.scrollIntoView({ block: 'nearest' });

      if (searchInput) {
        searchInput.addEventListener('input', () => {
          const q = searchInput.value.trim().toLowerCase();
          filtered = q
            ? allOptions.filter(o => o.label.toLowerCase().includes(q))
            : allOptions;
          highlightedIdx = 0;
          renderList();
          positionMenu();
        });
        setTimeout(() => searchInput.focus(), 0);
      }

      const onReposition = () => {
        if (!document.body.contains(trigger)) {
          closeActiveCustomSelect(false);
          return;
        }
        positionMenu();
      };

      const onOutsideClick = (ev) => {
        if (!menu.contains(ev.target) && !wrap.contains(ev.target)) {
          closeActiveCustomSelect(false);
        }
      };

      const onDocKeydown = (ev) => {
        if (ev.key === 'Escape') {
          ev.preventDefault();
          ev.stopPropagation();
          closeActiveCustomSelect(true);
        } else if (ev.key === 'ArrowDown') {
          ev.preventDefault();
          if (!filtered.length) return;
          highlightedIdx = (highlightedIdx + 1) % filtered.length;
          renderList();
          listEl.children[highlightedIdx]?.scrollIntoView({ block: 'nearest' });
        } else if (ev.key === 'ArrowUp') {
          ev.preventDefault();
          if (!filtered.length) return;
          highlightedIdx = (highlightedIdx - 1 + filtered.length) % filtered.length;
          renderList();
          listEl.children[highlightedIdx]?.scrollIntoView({ block: 'nearest' });
        } else if (ev.key === 'Enter') {
          ev.preventDefault();
          if (filtered[highlightedIdx]) selectOption(filtered[highlightedIdx]);
        }
      };

      window.addEventListener('scroll', onReposition, true);
      window.addEventListener('resize', onReposition);
      document.addEventListener('mousedown', onOutsideClick, true);
      document.addEventListener('keydown', onDocKeydown, true);

      activeCustomSelect = { select, wrap, menu, trigger, onReposition, onOutsideClick, onDocKeydown };
    };

    trigger.addEventListener('click', (ev) => {
      ev.preventDefault();
      ev.stopPropagation();
      openMenu();
    });

    trigger.addEventListener('keydown', (ev) => {
      if (ev.key === 'ArrowDown' || ev.key === 'ArrowUp' || ev.key === 'Enter' || ev.key === ' ') {
        ev.preventDefault();
        openMenu();
      }
    });

    select.addEventListener('change', syncLabel);

    const observer = new MutationObserver(syncLabel);
    observer.observe(select, { childList: true, subtree: true, attributes: true });

    select._cselect = { wrap, trigger, syncLabel, openMenu, observer };
    syncLabel();
    converted += 1;
  });

  return converted;
}
