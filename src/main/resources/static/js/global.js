/* ==========================================================================
   CandInvest — Mercado Global (EUA · US$)
   ========================================================================== */

/* ==========================================================================
   5b. Mercado Global (EUA · US$) — GET /api/global/oportunidades
   ========================================================================== */

function syncGlobalChipHighlights() {
  document.querySelectorAll('[data-global-quick]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.globalQuick === state.globalFilters.quick);
  });
  document.querySelectorAll('[data-global-verdict]').forEach(btn => {
    btn.classList.toggle('active', state.globalFilters.vereditos.includes(btn.dataset.globalVerdict));
  });
}

function populateGlobalSectorDropdown(setores) {
  populateSectorDropdown('global-sector-select', setores, state.globalFilters.setor);
}

function updateGlobalCounters(data) {
  const totalGlobal = Number(data.totalGlobal ?? data.totalFiltrado ?? 0);
  const tabCountEl = document.getElementById('tab-global-count');
  if (tabCountEl) tabCountEl.textContent = String(totalGlobal);

  const bySub = data.totaisPorSubClasse || {};
  const byTag = data.totaisPorTag || {};
  document.querySelectorAll('[data-global-count]').forEach(el => {
    const key = el.dataset.globalCount;
    let val = 0;
    if (key === 'TODOS') val = totalGlobal;
    else if (key.startsWith('TAG:')) val = Number(byTag[key.slice(4)] || 0);
    else val = Number(bySub[key] || 0);
    el.textContent = String(val);
  });

  const byVerdict = data.totaisPorVeredito || {};
  document.querySelectorAll('[data-global-vcount]').forEach(el => {
    const key = el.dataset.globalVcount;
    const val = key === 'TODOS' ? totalGlobal : Number(byVerdict[key] || 0);
    el.textContent = String(val);
  });
}

async function loadGlobalOpportunities() {
  if (!state.user) return;
  const tbody = document.getElementById('global-body');
  if (!tbody) return;

  const f = state.globalFilters;
  const params = new URLSearchParams();
  if (f.quick && f.quick !== 'TODOS') {
    if (f.quick.startsWith('TAG:')) {
      params.set('tag', f.quick.slice(4));
    } else {
      params.set('subClasse', f.quick);
    }
  }
  if (f.vereditos.length && !f.vereditos.includes('TODOS')) {
    params.set('veredito', f.vereditos.join(','));
  }
  if (f.setor) params.set('setor', f.setor);
  if (f.busca && f.busca.trim()) params.set('busca', f.busca.trim());
  params.set('ordenar', f.ordenar || 'SCORE');
  params.set('tamanho', String(f.limite ?? 20));
  params.set('pagina', String(f.pagina || 1));

  try {
    const res = await apiFetch(`/api/global/oportunidades?${params.toString()}`);
    const data = await res.json();
    if (!res.ok) {
      showToast(data.message || 'Não foi possível carregar o mercado Global (EUA).');
      return;
    }

    state.globalData = data;
    const fxRate = Number(data.fxRateUsdBrl || state.fxRateUsdBrl || 5.50);
    if (fxRate > 0) {
      state.fxRateUsdBrl = fxRate;
      syncCurrencySwitchers();
    }
    const t10y = Number(data.usTreasury10y ?? 4.20);
    const totalGlobal = Number(data.totalGlobal ?? 0);
    const totalFiltrado = Number(data.totalFiltrado ?? 0);
    const items = Array.isArray(data.items) ? data.items : [];
    items.forEach(it => {
      if (it && it.ticker) {
        const tk = String(it.ticker).toUpperCase();
        state.globalItemsByTicker[tk] = it;
        state.oppItemsByTicker[tk] = it;
      }
    });

    updateGlobalCounters(data);
    populateGlobalSectorDropdown(data.setoresDisponiveis);

    const statusPill = document.getElementById('global-status-pill');
    if (statusPill) {
      statusPill.textContent = `● Mercado EUA (${formatSyncedTime(data.syncedAtIso)}) · ${totalGlobal} ativos USD`;
    }
    const fxPill = document.getElementById('global-fx-pill');
    if (fxPill) {
      fxPill.innerHTML = `Dólar USD/BRL: <strong>${brl(fxRate)}</strong>`;
    }
    const t10Pill = document.getElementById('global-t10y-pill');
    if (t10Pill) {
      t10Pill.innerHTML = `US Treasury 10Y${bmTipHtml('treasury10y')}: <strong>${pct(t10y)} a.a.</strong>`;
    }
    const totalPill = document.getElementById('global-total-pill');
    if (totalPill) {
      totalPill.innerHTML = `<strong>${totalGlobal}</strong> ativos globais`;
    }

    const summaryEl = document.getElementById('global-results-summary');
    if (summaryEl) {
      summaryEl.innerHTML = `Exibindo <strong>${items.length}</strong> de <strong>${totalFiltrado}</strong> ativos americanos (${totalGlobal} monitorados em USD)`;
    }

    if (!items.length) {
      tbody.innerHTML = `
        <tr>
          <td colspan="8" style="text-align:center; color:var(--muted); padding:28px;">
            Nenhum ativo americano encontrado para os filtros aplicados. Tente limpar a busca ou trocar a sub-classe/tag.
          </td>
        </tr>
      `;
    } else {
      tbody.innerHTML = items.map(item => {
        const verdict = resolveVerdict(item);
        const subKey = String(item.subClasse || item.assetType || 'STOCK_US').toUpperCase();
        const subLabel = SUBCLASSE_META[subKey]?.label || subKey;
        const tags = Array.isArray(item.tags) ? item.tags : [];
        const priceUsd = Number(item.price || 0);
        const approxBrl = priceUsd > 0 && fxRate > 0 ? priceUsd * fxRate : 0;

        const dyVal = Number(item.dyPct);
        const dyText = (Number.isFinite(dyVal) && dyVal > 0) ? pct(dyVal) : '—';

        const plVal = item.pl != null ? Number(item.pl) : NaN;
        const plText = (Number.isFinite(plVal) && plVal > 0 && subKey !== 'ETF_US')
          ? `${plVal.toFixed(1).replace('.', ',')}x`
          : (subKey === 'ETF_US' ? 'N/A' : '—');

        const roeVal = item.roePct != null ? Number(item.roePct) : NaN;
        const roeText = (Number.isFinite(roeVal) && subKey !== 'ETF_US')
          ? pct(roeVal)
          : (subKey === 'ETF_US' ? 'N/A' : '—');

        const inPortBadge = item.inPortfolio
          ? '<span class="tipo-tag fora">Carteira</span>'
          : '';
        const highlightTags = [];
        if (tags.includes('BIG_TECH')) highlightTags.push('<span class="global-tag-chip">Big Tech / IA</span>');
        if (tags.includes('DIVIDEND_KING')) highlightTags.push('<span class="global-tag-chip">Dividend King</span>');
        else if (tags.includes('RENDA_MENSAL')) highlightTags.push('<span class="global-tag-chip">Mensal USD</span>');

        return `
          <tr class="clickable-row" data-open-ticker="${escapeHtml(item.ticker)}">
            <td>
              <div class="opp-ticker-row">
                <strong>${escapeHtml(item.ticker)}</strong>
                ${inPortBadge}
              </div>
              <div class="opp-name-sub" title="${escapeHtml(item.name || '')}">${escapeHtml(item.name || '')}</div>
            </td>
            <td>
              <div class="global-sub-cell">
                <div class="global-sub-top">
                  <span class="subclasse-pill ${escapeHtml(subKey)}">${escapeHtml(subLabel)}</span>
                  ${highlightTags.join('')}
                </div>
                <span class="cell-sub" style="color:var(--text-secondary)">${escapeHtml(item.sector || '—')}</span>
              </div>
            </td>
            <td class="num">
              <strong>${priceUsd > 0 ? usd(priceUsd) : '—'}</strong>
              ${approxBrl > 0 ? `<div class="brl-approx-sub">≈ ${brl(approxBrl)}</div>` : ''}
            </td>
            <td class="num">${dyText}</td>
            <td class="num">${plText}</td>
            <td class="num">${roeText}</td>
            <td class="num"><strong>${item.score != null ? item.score : '—'}</strong></td>
            <td><span class="badge ${verdict}">${verdict}</span></td>
          </tr>
        `;
      }).join('');
    }

    // Paginacao Global
    const pagWrap = document.getElementById('global-pagination');
    const pageInfo = document.getElementById('global-page-info');
    const prevBtn = document.getElementById('global-prev-page');
    const nextBtn = document.getElementById('global-next-page');
    const currentPage = Math.max(1, Number(data.pagina ?? f.pagina ?? 1));
    const totalPages = Math.max(1, Number(data.totalPaginas ?? 1));
    state.globalFilters.pagina = currentPage;

    if (pagWrap) {
      const showPag = Number(f.limite) > 0 && totalPages > 1;
      pagWrap.classList.toggle('hidden', !showPag);
      if (pageInfo) pageInfo.textContent = `Página ${currentPage} de ${totalPages}`;
      if (prevBtn) prevBtn.disabled = currentPage <= 1;
      if (nextBtn) nextBtn.disabled = currentPage >= totalPages;
    }
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      const statusPill = document.getElementById('global-status-pill');
      if (statusPill) statusPill.textContent = '● Erro ao consultar mercado EUA';
    }
  }
}
