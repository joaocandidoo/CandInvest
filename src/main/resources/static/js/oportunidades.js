/* ==========================================================================
   CandInvest — Explorador de Mercado & Oportunidades B3
   ========================================================================== */

/* ==========================================================================
   5. Explorador Completo de Mercado & Oportunidades (GET /api/oportunidades)
   ========================================================================== */

function syncOppChipHighlights() {
  document.querySelectorAll('[data-opp-class]').forEach(btn => {
    btn.classList.toggle('active', state.oppFilters.tiposAtivo.includes(btn.dataset.oppClass));
  });
  document.querySelectorAll('[data-opp-verdict]').forEach(btn => {
    btn.classList.toggle('active', state.oppFilters.vereditos.includes(btn.dataset.oppVerdict));
  });
}

function updateOppCatalogCounters(data) {
  const totalCatalogo = Number(data.totalCatalogo ?? data.totalFiltrado ?? 0);
  const tabCountEl = document.getElementById('tab-opp-count');
  if (tabCountEl) tabCountEl.textContent = String(totalCatalogo);

  const byClass = data.totaisPorClasse || {};
  document.querySelectorAll('[data-class-count]').forEach(el => {
    const key = el.dataset.classCount;
    const val = key === 'TODOS' ? totalCatalogo : Number(byClass[key] || 0);
    el.textContent = String(val);
  });

  const byVerdict = data.totaisPorVeredito || {};
  document.querySelectorAll('[data-verdict-count]').forEach(el => {
    const key = el.dataset.verdictCount;
    const val = key === 'TODOS' ? totalCatalogo : Number(byVerdict[key] || 0);
    el.textContent = String(val);
  });
}

function populateOppSectorDropdown(setores) {
  populateSectorDropdown('opp-sector-select', setores, state.oppFilters.setor);
}

async function loadOpportunitiesNow() {
  if (!state.user) return;
  const pill = document.getElementById('live-clock-pill');
  const tbody = document.getElementById('opportunities-body');
  if (!tbody) return;

  const f = state.oppFilters;
  const params = new URLSearchParams();
  params.set('mercado', 'B3');
  if (f.tiposAtivo.length && !f.tiposAtivo.includes('TODOS')) {
    params.set('tiposAtivo', f.tiposAtivo.join(','));
  }
  if (f.vereditos.length && !f.vereditos.includes('TODOS')) {
    params.set('vereditos', f.vereditos.join(','));
  }
  if (f.setor) params.set('setor', f.setor);
  if (f.busca && f.busca.trim()) params.set('busca', f.busca.trim());
  params.set('ordenarPor', f.ordenarPor || 'SCORE');
  params.set('limite', String(f.limite ?? 20));
  params.set('pagina', String(f.pagina || 1));

  try {
    if (pill && !state.opportunitiesData) {
      pill.textContent = '● Consultando catálogo B3...';
    }

    const res = await apiFetch(`/api/oportunidades?${params.toString()}`);
    const data = await res.json();
    if (!res.ok) {
      showToast(data.message || 'Não foi possível carregar o catálogo de oportunidades.');
      return;
    }

    state.opportunitiesData = data;
    const items = Array.isArray(data.items) ? data.items : [];
    items.forEach(it => {
      if (it && it.ticker) state.oppItemsByTicker[String(it.ticker).toUpperCase()] = it;
    });

    updateOppCatalogCounters(data);
    populateOppSectorDropdown(data.setoresDisponiveis);

    const totalCatalogo = Number(data.totalCatalogo ?? items.length);
    const totalFiltrado = Number(data.totalFiltrado ?? items.length);
    const syncedLabel = formatSyncedTime(data.syncedAtIso);

    if (pill) {
      pill.textContent = data.syncInProgress
        ? `● Sincronizando catálogo B3... (${totalCatalogo} ativos)`
        : `● Catálogo B3 (${syncedLabel}) · ${totalCatalogo} ativos`;
    }

    const macro = data.macroRates || {};
    const macroEl = document.getElementById('opp-macro-summary');
    if (macroEl && (macro.selicPct != null || macro.cdiPct != null)) {
      const parts = [];
      if (macro.selicPct != null) parts.push(`Selic ${pct(macro.selicPct)}`);
      if (macro.cdiPct != null) parts.push(`CDI ${pct(macro.cdiPct)}`);
      if (macro.ipcaPct != null) parts.push(`IPCA ${pct(macro.ipcaPct)}`);
      if (macro.ntnbRealPct != null) parts.push(`NTN-B ${pct(macro.ntnbRealPct)}`);
      macroEl.textContent = parts.join(' · ');
    }

    const summaryEl = document.getElementById('opp-results-summary');
    if (summaryEl) {
      summaryEl.innerHTML = `Exibindo <strong>${items.length}</strong> de <strong>${totalFiltrado}</strong> ativos filtrados (${totalCatalogo} no catálogo)`;
    }

    if (!items.length) {
      tbody.innerHTML = `
        <tr>
          <td colspan="9" style="text-align:center; color:var(--muted); padding:28px;">
            Nenhum ativo encontrado para os filtros aplicados. Tente limpar a busca ou selecionar outras classes/vereditos.
          </td>
        </tr>
      `;
    } else {
      tbody.innerHTML = items.map(item => {
        const verdict = resolveVerdict(item);
        const tipoKey = item.tipoAtivo || item.assetType;
        const itemMoeda = resolveAssetCurrency(item, tipoKey);
        const isGlobal = itemMoeda === 'USD' || normalizeAssetClassKey(tipoKey, itemMoeda) === 'GLOBAL';
        const tipoLabel = formatTipoAtivoLabel(tipoKey);
        const fixedIncome = isFixedIncomeType(tipoKey);

        let priceCellHtml = '—';
        if (fixedIncome && item.rentabilidadeAnualPct != null && Number.isFinite(Number(item.rentabilidadeAnualPct))) {
          priceCellHtml = `<strong>${pct(item.rentabilidadeAnualPct)} a.a.</strong>`;
          if (item.price != null && Number(item.price) > 0) {
            priceCellHtml += `<div class="cell-sub">${fmtMoney(item.price, itemMoeda)}</div>`;
          }
        } else if (item.price != null && Number(item.price) > 0) {
          priceCellHtml = `<strong>${fmtMoney(item.price, itemMoeda)}</strong>`;
        }

        const dyText = (item.dyPct != null && Number.isFinite(Number(item.dyPct)) && Number(item.dyPct) > 0)
          ? pct(item.dyPct)
          : '—';

        const hasCeiling = item.tetoAplicavel != null && Number.isFinite(Number(item.tetoAplicavel)) && Number(item.tetoAplicavel) > 0;
        const ceilingTitle = (!hasCeiling && item.motivoIndisponibilidade)
          ? ` title="${escapeHtml(item.motivoIndisponibilidade)}"`
          : '';
        const ceilingHtml = hasCeiling
          ? fmtMoney(item.tetoAplicavel, itemMoeda)
          : `<span style="color:var(--muted)"${ceilingTitle}>${isGlobal ? 'N/A' : '—'}</span>`;

        let marginHtml = '<span style="color:var(--muted)">—</span>';
        const isFiiItem = String(tipoKey || '').toUpperCase() === 'FII' || String(item.assetType || '').toUpperCase().startsWith('FII');
        if (isGlobal && !hasCeiling) {
          if (item.pl != null && Number.isFinite(Number(item.pl)) && Number(item.pl) > 0) {
            marginHtml = `<span style="color:var(--text-secondary)">P/L ${Number(item.pl).toFixed(2).replace('.', ',')}x</span>`;
          } else {
            marginHtml = '<span style="color:var(--muted)">N/A</span>';
          }
        } else if (isFiiItem && item.spreadNtnbPp != null && Number.isFinite(Number(item.spreadNtnbPp))) {
          const sp = Number(item.spreadNtnbPp);
          const pvpVal = item.pvp != null && Number.isFinite(Number(item.pvp)) && Number(item.pvp) > 0 ? Number(item.pvp) : null;
          const spHtml = `<span class="${sp >= 0 ? 'margin-val-pos' : 'margin-val-neg'}">${sp >= 0 ? '+' : ''}${sp.toFixed(2).replace('.', ',')} p.p.</span>`;
          const pvpHtml = pvpVal != null
            ? `<span class="fii-pvp-badge ${pvpVal <= 1.0 ? 'is-discount' : 'is-premium'}">P/VP ${pvpVal.toFixed(2).replace('.', ',')}x</span>`
            : '';
          marginHtml = `<div class="fii-spread-cell">${spHtml}${pvpHtml}</div>`;
        } else if (item.margemSegurancaPct != null && Number.isFinite(Number(item.margemSegurancaPct))) {
          const m = Number(item.margemSegurancaPct);
          marginHtml = `<span class="${m >= 0 ? 'margin-val-pos' : 'margin-val-neg'}">${m >= 0 ? '+' : ''}${m.toFixed(2).replace('.', ',')}%</span>`;
        } else if (item.spreadNtnbPp != null && Number.isFinite(Number(item.spreadNtnbPp))) {
          const sp = Number(item.spreadNtnbPp);
          marginHtml = `<span class="${sp >= 0 ? 'margin-val-pos' : 'margin-val-neg'}">${sp >= 0 ? '+' : ''}${sp.toFixed(2).replace('.', ',')} p.p.</span>`;
        }

        const scoreHtml = (item.score != null && Number.isFinite(Number(item.score)))
          ? `<strong>${item.score}</strong>`
          : '<span style="color:var(--muted)">—</span>';

        const inPortBadge = item.inPortfolio
          ? '<span class="tipo-tag fora">Carteira</span>'
          : '';

        const unavailHtml = item.motivoIndisponibilidade
          ? `<div class="opp-unavail-note" title="${escapeHtml(item.motivoIndisponibilidade)}">${escapeHtml(item.motivoIndisponibilidade)}</div>`
          : '';

        return `
          <tr class="clickable-row" data-open-ticker="${escapeHtml(item.ticker)}">
            <td>
              <div class="opp-ticker-row">
                <strong>${escapeHtml(item.ticker)}</strong>
                ${inPortBadge}
              </div>
              <div class="opp-name-sub" title="${escapeHtml(item.name || '')}">${escapeHtml(item.name || '')}</div>
              ${unavailHtml}
            </td>
            <td><span class="tipo-tag">${escapeHtml(tipoLabel)}</span></td>
            <td><span class="cell-sub" style="color:var(--text-secondary)">${escapeHtml(item.sector || '—')}</span></td>
            <td class="num">${priceCellHtml}</td>
            <td class="num">${dyText}</td>
            <td class="num">${ceilingHtml}</td>
            <td class="num">${marginHtml}</td>
            <td class="num">${scoreHtml}</td>
            <td><span class="badge ${verdict}">${verdict}</span></td>
          </tr>
        `;
      }).join('');
    }

    // Paginacao
    const pagWrap = document.getElementById('opp-pagination');
    const pageInfo = document.getElementById('opp-page-info');
    const prevBtn = document.getElementById('opp-prev-page');
    const nextBtn = document.getElementById('opp-next-page');
    const currentPage = Math.max(1, Number(data.pagina ?? f.pagina ?? 1));
    const totalPages = Math.max(1, Number(data.totalPaginas ?? 1));
    state.oppFilters.pagina = currentPage;

    if (pagWrap) {
      const showPag = Number(f.limite) > 0 && totalPages > 1;
      pagWrap.classList.toggle('hidden', !showPag);
      if (pageInfo) pageInfo.textContent = `Página ${currentPage} de ${totalPages}`;
      if (prevBtn) prevBtn.disabled = currentPage <= 1;
      if (nextBtn) nextBtn.disabled = currentPage >= totalPages;
    }
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO' && pill) {
      pill.textContent = '● Erro ao consultar catálogo B3';
    }
  }
}

async function syncMarketCatalog() {
  const btn = document.getElementById('btn-sync-market');
  if (!btn || btn.disabled) return;

  const originalLabel = btn.textContent;
  btn.disabled = true;
  btn.textContent = '↻ Sincronizando B3...';
  showToast('Sincronizando catálogo completo de mercado B3 e taxas macro...');

  try {
    const res = await apiFetch('/api/mercado/sincronizar', { method: 'POST' });
    const data = await res.json();
    if (!res.ok) {
      showToast(data.message || 'Falha ao sincronizar o mercado B3.');
      return;
    }

    const durSec = data.durationMs != null ? ` em ${(Number(data.durationMs) / 1000).toFixed(1)}s` : '';
    const avisos = Array.isArray(data.avisos) && data.avisos.length
      ? ` · Avisos: ${data.avisos.slice(0, 2).join('; ')}`
      : '';
    showToast(`Mercado B3 atualizado: ${data.totalCatalogo ?? 0} ativos no catálogo${durSec}.${avisos}`);

    state.oppFilters.pagina = 1;
    await Promise.all([loadOpportunitiesNow(), loadGlobalOpportunities(), loadAporteSugestao()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showToast('Erro de comunicação ao sincronizar o mercado B3.');
    }
  } finally {
    btn.disabled = false;
    btn.textContent = originalLabel;
  }
}
