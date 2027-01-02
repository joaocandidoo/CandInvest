/* ==========================================================================
   CandInvest — Carteira, Aporte Inteligente, KPIs, Proventos, Metas, IR & SQL
   ========================================================================== */

/* ==========================================================================
   4. Carteira, KPIs, Resumo de Alocacao, Simulador em R$ e Auditoria SQL
   ========================================================================== */

async function loadPortfolio() {
  try {
    const cur = state.displayCurrency === 'USD' ? 'USD' : 'BRL';
    const [summaryRes, sqlRes] = await Promise.all([
      apiFetch(`/api/carteira/resumo?moeda=${encodeURIComponent(cur)}`),
      apiFetch('/api/portfolio/sql-insights')
    ]);

    if (!summaryRes.ok) {
      throw new Error(`HTTP_${summaryRes.status}`);
    }

    const data = await summaryRes.json();
    const sqlRows = sqlRes.ok ? await sqlRes.json().catch(() => []) : [];
    state.portfolioData = data;
    state.sqlRows = Array.isArray(sqlRows) ? sqlRows : [];
    state.evolutionCache = {};
    state.proventosData = null;
    state.metasData = null;
    state.irData = null;
    state.atividadeData = null;

    if (data.fxRateUsdBrl && Number(data.fxRateUsdBrl) > 0) {
      state.fxRateUsdBrl = Number(data.fxRateUsdBrl);
    }
    syncCurrencySwitchers();

    document.getElementById('tab-port-count').textContent = String((data.assets || []).length);
    const fxNote = data.fxRateUsdBrl ? ` · USD/BRL ${Number(data.fxRateUsdBrl).toFixed(2).replace('.', ',')}` : '';
    document.getElementById('portfolio-aporte-hint').textContent =
      `Gestão patrimonial consolidada em ${cur} (B3 + Global EUA)${fxNote}`;

    renderHeaderAndKpis(data);
    renderAllocationAndAportePreview(data);
    renderPortfolioResumo();
    renderPortfolioTable();
    renderSqlAudit(state.sqlRows);
    loadAporteSugestao();
    loadEvolutionForScope('overview');
    if (state.activeTab === 'portfolio') {
      switchPortfolioSubTab(state.activePortfolioSubTab || 'resumo');
    } else {
      loadProventosAgenda(true);
    }
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showToast('Nao foi possivel atualizar os dados da carteira.');
    }
  }
}

async function loadAporteSugestao() {
  if (!state.user) return;
  const previewBox = document.getElementById('aporte-preview-list');
  const avisoEl = document.getElementById('aporte-aviso-banner');
  const metaEl = document.getElementById('aporte-summary-meta');
  const refreshBtn = document.getElementById('btn-refresh');
  if (!previewBox) return;

  const valorNum = Math.max(0, state.aporteCents / 100);
  if (!(valorNum > 0)) {
    if (avisoEl) {
      avisoEl.textContent = 'Informe um valor de aporte maior que R$ 0,00 para simular.';
      avisoEl.classList.remove('hidden');
    }
    if (metaEl) metaEl.classList.add('hidden');
    previewBox.innerHTML = '';
    return;
  }

  const valor = valorNum.toFixed(2);
  const f = state.aporteFilters;
  const tiposParam = (!f.tiposAtivo.length || f.tiposAtivo.includes('TODOS'))
    ? 'TODOS'
    : f.tiposAtivo.join(',');

  const params = new URLSearchParams({
    valor,
    tiposAtivo: tiposParam,
    modoAlocacao: f.modoAlocacao || 'HIBRIDO',
    qtdOpcoes: String(f.qtdOpcoes),
    ordenarPor: f.ordenarPor,
    apenasComprar: String(f.apenasComprar),
    incluirForaDaCarteira: String(f.incluirForaDaCarteira),
    moeda: 'BRL'
  });
  if (f.tiposAtivo.includes('GLOBAL') && f.subClasse && f.subClasse !== 'TODOS') {
    params.set('subClasse', f.subClasse);
  }

  if (avisoEl) {
    avisoEl.textContent = '';
    avisoEl.classList.add('hidden');
  }
  if (refreshBtn) {
    refreshBtn.disabled = true;
    refreshBtn.textContent = 'Simulando...';
  }
  previewBox.innerHTML = `
    <div class="helper-banner" style="margin: 4px 0 0;">
      Simulando distribuição inteligente de <strong>${brl(valorNum)}</strong>...
    </div>
  `;

  try {
    const res = await apiFetch(`/api/aporte/sugestao?${params.toString()}`);
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      const msg = data.message || `Não foi possível calcular sugestões de aporte (HTTP ${res.status}).`;
      if (avisoEl) {
        avisoEl.textContent = msg;
        avisoEl.classList.remove('hidden');
      }
      if (metaEl) metaEl.classList.add('hidden');
      previewBox.innerHTML = `<div class="helper-banner" style="margin: 4px 0 0;">${escapeHtml(msg)}</div>`;
      return;
    }

    state.aporteData = data;
    renderAporteSugestao(data);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      const msg = `Erro ao simular aporte: ${err?.message || 'falha inesperada ao renderizar resultados.'}`;
      if (avisoEl) {
        avisoEl.textContent = msg;
        avisoEl.classList.remove('hidden');
      }
      if (metaEl) metaEl.classList.add('hidden');
      previewBox.innerHTML = `<div class="helper-banner" style="margin: 4px 0 0;">${escapeHtml(msg)}</div>`;
    }
  } finally {
    if (refreshBtn) {
      refreshBtn.disabled = false;
      refreshBtn.textContent = 'Simular Aporte';
    }
  }
}

function formatFixedIncomeRateLabel(item) {
  const ticker = String(item?.ticker || '').toUpperCase();
  const name = String(item?.name || item?.nome || '');
  const rawRent = Number(item?.rentabilidadeAnualPct ?? item?.dyPct ?? 0);
  const safeRent = Number.isFinite(rawRent) && rawRent > 0 ? rawRent : 0;

  const cdiMatch = name.match(/(\d+(?:[.,]\d+)?)\s*%\s*(?:do\s+)?CDI/i)
    || ticker.match(/(?:CDB|LCI|LCA)-(\d+)-CDI/i);
  if (cdiMatch) {
    const base = `${cdiMatch[1].replace('.', ',')}% CDI`;
    return safeRent > 0 ? `${base} (${pct(safeRent)} a.a.)` : base;
  }
  const ipcaMatch = name.match(/IPCA\s*\+\s*(\d+(?:[.,]\d+)?%?)/i);
  if (ipcaMatch) {
    const spread = ipcaMatch[1].endsWith('%') ? ipcaMatch[1] : `${ipcaMatch[1]}%`;
    return safeRent > 0 ? `IPCA + ${spread} (${pct(safeRent)} a.a.)` : `IPCA + ${spread}`;
  }
  if (ticker.startsWith('TESOURO-SELIC') || /tesouro\s+selic/i.test(name)) {
    return safeRent > 0 ? `Selic + (${pct(safeRent)} a.a.)` : 'Selic +';
  }
  if (ticker.startsWith('TESOURO-PRE') || /prefixado/i.test(name)) {
    return safeRent > 0 ? `Prefixado (${pct(safeRent)} a.a.)` : 'Prefixado';
  }
  return safeRent > 0 ? `${pct(safeRent)} a.a.` : 'N/D';
}

function formatFractionalShares(qty) {
  const n = Number(qty || 0);
  if (!Number.isFinite(n) || n <= 0) return '0,01 cota';
  if (n < 0.0001) return '< 0,0001 cota';
  const decimals = n < 0.05 ? 4 : 2;
  const formatted = n.toLocaleString('pt-BR', {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals
  });
  return `${formatted} ${n < 2 ? 'cota' : 'cotas'}`;
}

function renderAporteSugestao(data) {
  const previewBox = document.getElementById('aporte-preview-list');
  const avisoEl = document.getElementById('aporte-aviso-banner');
  const metaEl = document.getElementById('aporte-summary-meta');
  if (!previewBox) return;

  if (avisoEl) {
    if (data.aviso && String(data.aviso).trim()) {
      avisoEl.textContent = data.aviso;
      avisoEl.classList.remove('hidden');
    } else {
      avisoEl.textContent = '';
      avisoEl.classList.add('hidden');
    }
  }

  const targetMoeda = String(data.moeda || state.displayCurrency || 'BRL').toUpperCase();
  const fmtTarget = (v) => fmtMoney(v, targetMoeda);
  const fxRate = Number(data.fxRateUsdBrl || state.fxRateUsdBrl || 5.75);

  const sugestoes = (Array.isArray(data.sugestoes) ? data.sugestoes : [])
    .filter(item => Number(item.valorSugerido) > 0);

  if (metaEl) {
    if (data.totalElegiveis != null || data.totalDistribuido != null) {
      metaEl.innerHTML = `
        <span>Exibindo <strong>${data.totalRetornado ?? sugestoes.length}</strong> de ${data.totalElegiveis ?? sugestoes.length} elegíveis</span>
        <span>Distribuído: <strong style="color:var(--buy)">${fmtTarget(data.totalDistribuido ?? 0)}</strong> de ${fmtTarget(data.valorAporte ?? (state.aporteCents / 100))}</span>
      `;
      metaEl.classList.remove('hidden');
    } else {
      metaEl.classList.add('hidden');
    }
  }

  if (!sugestoes.length) {
    previewBox.innerHTML = `
      <div class="helper-banner" style="margin: 4px 0 0;">
        Nenhum ativo encontrado para os filtros selecionados. Ajuste as classes, aumente o valor do aporte, desmarque <strong>Apenas selo COMPRAR</strong> ou marque <strong>Incluir oportunidades fora da carteira</strong>.
      </div>
    `;
    return;
  }

  previewBox.innerHTML = sugestoes.map(item => {
    const verdict = resolveVerdict(item);
    const missing = getCamposFaltantes(item);
    const tipoRaw = String(item.tipoAtivo || item.assetType || '').toUpperCase();
    const tipoLabel = formatTipoAtivoLabel(item.tipoAtivo || item.assetType);
    const isFixedIncome = isFixedIncomeType(tipoRaw);
    const isGlobal = tipoRaw === 'GLOBAL' || String(item.moeda || '').toUpperCase() === 'USD';

    const margemNum = Number(item.margemSegurancaPct);
    const margemLabel = isFixedIncome ? 'Ganho Real Est.' : 'Margem Seg.';
    const margemText = Number.isFinite(margemNum)
      ? `${margemNum >= 0 ? '+' : ''}${margemNum.toFixed(2).replace('.', ',')}%`
      : 'N/D';

    const yieldLabel = isFixedIncome ? 'Rentabilidade / Taxa' : 'DY (12m)';
    let yieldText = 'N/D';
    if (isFixedIncome) {
      yieldText = formatFixedIncomeRateLabel(item);
    } else {
      const dyNum = Number(item.dyPct);
      yieldText = Number.isFinite(dyNum) ? pct(Math.max(0, dyNum)) : 'N/D';
    }

    const scoreText = item.score != null ? `${item.score}/100` : 'N/D';
    const percText = item.percentualAporte != null ? pct(item.percentualAporte) : '0,00%';

    let cotasText = 'N/D';
    if (isGlobal) {
      const frac = item.cotasFracionadas != null
        ? Number(item.cotasFracionadas)
        : (Number(item.precoAtual) > 0 ? Number(item.valorSugerido) / Number(item.precoAtual) : 0);
      cotasText = formatFractionalShares(frac);
    } else if (isFixedIncome) {
      const cInt = Number(item.cotasSugeridas || 0);
      cotasText = cInt >= 1 ? `${cInt} ${cInt === 1 ? 'un.' : 'un.'}` : 'Aplicação direta';
    } else if (item.cotasSugeridas != null) {
      const cInt = Number(item.cotasSugeridas);
      cotasText = `${cInt} ${cInt === 1 ? 'cota' : 'cotas'}`;
    }

    let precoHtml = fmtTarget(item.precoAtual);
    if (isGlobal) {
      const precoUsd = item.precoNativo != null && Number(item.precoNativo) > 0
        ? Number(item.precoNativo)
        : (fxRate > 0 ? Number(item.precoAtual || 0) / fxRate : Number(item.precoAtual || 0));
      const equivBrl = targetMoeda === 'BRL'
        ? Number(item.precoAtual || (precoUsd * fxRate))
        : (precoUsd * fxRate);
      precoHtml = `${usd(precoUsd)} <span class="aporte-fx-sub">(≈ ${brl(equivBrl)})</span>`;
    }

    const fonteHtml = item.fonteDados
      ? `<span class="fonte-dados-tag">Fonte: ${escapeHtml(item.fonteDados)}</span>`
      : '<span></span>';
    const origemTag = item.inPortfolio
      ? '<span class="tipo-tag">Na carteira</span>'
      : '<span class="tipo-tag fora">Nova oportunidade</span>';
    const inconclusivoHtml = (verdict === 'INCONCLUSIVO' && missing.length)
      ? `<div class="inconclusivo-inline">Campos faltantes: ${escapeHtml(missing.join(', '))}</div>`
      : '';

    return `
      <article class="aporte-suggestion-card tabular" data-open-ticker="${escapeHtml(item.ticker)}">
        <div class="aporte-card-top">
          <div>
            <div class="aporte-card-title">
              <strong>${escapeHtml(item.ticker)}</strong>
              <span class="tipo-tag">${escapeHtml(tipoLabel)}</span>
              ${origemTag}
            </div>
            <div class="aporte-card-name">${escapeHtml(item.name || item.nome || '')}${item.sector ? ` · ${escapeHtml(item.sector)}` : ''}</div>
          </div>
          <span class="badge ${verdict}">${verdict}</span>
        </div>

        <div class="aporte-card-metrics">
          <div class="aporte-metric">
            <span>Valor Sugerido</span>
            <strong style="color:var(--buy)">${fmtTarget(item.valorSugerido)}</strong>
          </div>
          <div class="aporte-metric">
            <span>Cotas / Rateio</span>
            <strong>${escapeHtml(cotasText)} · ${percText}</strong>
          </div>
          <div class="aporte-metric">
            <span>Score</span>
            <strong>${escapeHtml(scoreText)}</strong>
          </div>
          <div class="aporte-metric">
            <span>${escapeHtml(yieldLabel)}</span>
            <strong>${escapeHtml(yieldText)}</strong>
          </div>
          <div class="aporte-metric">
            <span>${escapeHtml(margemLabel)}</span>
            <strong>${margemText}</strong>
          </div>
          <div class="aporte-metric">
            <span>${isFixedIncome ? 'Aplicação Mín.' : 'Preço Atual'}</span>
            <strong>${precoHtml}</strong>
          </div>
        </div>

        ${inconclusivoHtml}

        <div class="aporte-card-footer">
          ${fonteHtml}
          <span>Ver detalhes →</span>
        </div>
      </article>
    `;
  }).join('');
}

function renderHeaderAndKpis(d) {
  const alloc = d?.allocationByClassPct || {};
  const alerts = Array.isArray(d?.concentrationAlerts) ? d.concentrationAlerts : [];
  document.getElementById('macro-line').textContent =
    `Bazin 6% + NTN-B ${pct(d.ntnbRealRatePct)} · Selic ${pct(d.selicNominalPct)} · Acoes ${pct(alloc.Acoes)} / FIIs ${pct(alloc.FIIs)}`;

  document.getElementById('alerts-box').innerHTML = alerts.length
    ? `<div class="alert-banner"><strong>Alerta de Concentracao:</strong> ${escapeHtml(alerts.join(' · '))}</div>`
    : '';

  const pnlPositive = Number(d.totalProfitLoss) >= 0;
  const pnlSign = pnlPositive ? '+' : '';
  const cur = d.moeda || state.displayCurrency || 'BRL';
  const fmtCur = (v) => fmtMoney(v, cur);

  const kpis = [
    {
      label: `Patrimônio Consolidado (${cur})`,
      tip: 'patrimonio',
      value: fmtCur(d.totalCurrentValue),
      cls: '',
      sub: `Custo fiscal investido: ${fmtCur(d.totalInvested)}`
    },
    {
      label: 'Resultado Acumulado',
      tip: 'resultado',
      value: `${pnlSign}${fmtCur(d.totalProfitLoss)} (${pnlSign}${pct(d.totalProfitLossPct)})`,
      cls: Number(d.totalInvested) === 0 ? '' : (pnlPositive ? 'positive' : 'negative'),
      sub: `Retorno real vs IPCA (Fisher): ${pct(d.realReturnVsIpcaPct)}`
    },
    {
      label: 'Renda Passiva Estimada',
      tip: 'rendaPassiva',
      value: `${fmtCur(d.estimatedMonthlyIncome)}/mês`,
      cls: Number(d.estimatedMonthlyIncome) > 0 ? 'positive' : '',
      sub: `${fmtCur(d.estimatedAnnualIncome)}/ano · DY ${pct(d.portfolioDividendYieldPct)}`
    },
    {
      label: 'Diversificação & Risco',
      tip: 'hhi',
      value: `${d.effectiveAssetCount} ativos efetivos`,
      cls: '',
      sub: `Índice HHI ${d.hhiConcentration} · NTN-B ${pct(d.ntnbRealRatePct)}`
    }
  ];

  renderKpiCards('kpis', kpis);
}

function computeAllocationSlices(d) {
  const assets = Array.isArray(d?.assets) ? d.assets : [];
  const totalsByClass = {};
  let grandTotal = 0;

  assets.forEach(a => {
    const cls = normalizeAssetClassKey(a.tipoAtivo || a.assetType, a.moeda || a.currency);
    const val = computeAssetCurrentValue(a);
    if (Number.isFinite(val) && val > 0) {
      totalsByClass[cls] = (totalsByClass[cls] || 0) + val;
      grandTotal += val;
    }
  });

  if (grandTotal <= 0 && d?.allocationByClassPct) {
    const fallbackTotal = Number(d.totalCurrentValue || 0);
    const acoesPct = Number(d.allocationByClassPct.Acoes || 0);
    const fiisPct = Number(d.allocationByClassPct.FIIs || 0);
    const out = [];
    if (acoesPct > 0) {
      out.push({ key: 'ACAO', label: ASSET_CLASS_META.ACAO.label, color: ASSET_CLASS_META.ACAO.color, pct: acoesPct, value: fallbackTotal * (acoesPct / 100) });
    }
    if (fiisPct > 0) {
      out.push({ key: 'FII', label: ASSET_CLASS_META.FII.label, color: ASSET_CLASS_META.FII.color, pct: fiisPct, value: fallbackTotal * (fiisPct / 100) });
    }
    return { slices: out, total: fallbackTotal };
  }

  const slices = Object.entries(totalsByClass)
    .map(([key, value]) => {
      const meta = ASSET_CLASS_META[key] || { label: formatTipoAtivoLabel(key), color: '#94a3b8' };
      return {
        key,
        label: meta.label,
        color: meta.color,
        value,
        pct: grandTotal > 0 ? (value / grandTotal) * 100 : 0
      };
    })
    .sort((a, b) => b.value - a.value);

  return { slices, total: grandTotal };
}


function renderAllocationAndAportePreview(d) {
  const allocBox = document.getElementById('allocation-summary-box');
  if (!allocBox) return;

  if (!d.assets || !d.assets.length) {
    allocBox.innerHTML = `
      <div class="section-head">
        <h2 class="card-title">Alocação &amp; Vereditos</h2>
      </div>
      <p class="section-hint" style="margin-bottom: 16px;">
        Sua carteira está pronta para receber seus primeiros investimentos. Cadastre um ou vários ativos de uma vez ou arraste sua planilha da B3 para visualizar a rosca interativa por classe e vereditos da tese.
      </p>
      <div class="top-actions">
        <button type="button" class="primary-btn" data-open-add-modal="quick">+ Adicionar Ativos</button>
        <button type="button" class="ghost-btn" data-open-add-modal="import">Importar CSV / Excel</button>
      </div>
    `;
    return;
  }

  const counts = { COMPRAR: 0, AGUARDAR: 0, CARO: 0, EVITAR: 0 };
  d.assets.forEach(a => {
    const v = resolveVerdict(a, a.evaluation);
    counts[v] = (counts[v] || 0) + 1;
  });

  allocBox.innerHTML = `
    <div class="section-head">
      <div>
        <h2 class="card-title">Alocação por Classe &amp; Vereditos</h2>
        <span class="section-hint">${d.assets.length} ativos monitorados pelo ThesisEngine</span>
      </div>
      <div class="alloc-quick-links">
        <button type="button" class="text-link-btn" data-goto-port-subtab="metas">Rebalancear →</button>
        <button type="button" class="text-link-btn" data-goto-tab="portfolio">Ver Carteira Completa →</button>
      </div>
    </div>

    <div id="overview-donut-slot"></div>

    <div class="verdict-Grid">
      <div class="verdict-stat"><strong style="color:var(--buy)">${counts.COMPRAR}</strong><span>Comprar</span></div>
      <div class="verdict-stat"><strong style="color:var(--wait)">${counts.AGUARDAR}</strong><span>Aguardar</span></div>
      <div class="verdict-stat"><strong style="color:var(--expensive)">${counts.CARO}</strong><span>Caro</span></div>
      <div class="verdict-stat"><strong style="color:var(--avoid)">${counts.EVITAR}</strong><span>Evitar</span></div>
    </div>
  `;

  const { slices, total } = computeAllocationSlices(d);
  renderInteractiveDonut(document.getElementById('overview-donut-slot'), slices, total, { idPrefix: 'overview-donut', moeda: d.moeda || state.displayCurrency });
}

/* ==========================================================================
   4b. Evolucao Patrimonial & Rentabilidade (GET /api/carteira/evolucao)
   ========================================================================== */

async function loadEvolutionForScope(scope) {
  if (!state.user) return;
  const period = state.evolutionPeriod[scope] || '1A';
  const cur = state.displayCurrency === 'USD' ? 'USD' : 'BRL';
  const cacheKey = `${period}_${cur}`;
  let data = state.evolutionCache[cacheKey];

  if (!data) {
    try {
      const res = await apiFetch(`/api/carteira/evolucao?periodo=${encodeURIComponent(period)}&moeda=${encodeURIComponent(cur)}`);
      if (res.ok) {
        data = await res.json();
        state.evolutionCache[cacheKey] = data;
        if (data.fxRateUsdBrl && Number(data.fxRateUsdBrl) > 0) {
          state.fxRateUsdBrl = Number(data.fxRateUsdBrl);
          syncCurrencySwitchers();
        }
      }
    } catch (_) {
      return;
    }
  }

  if (!data) {
    const emptyMsg = '<div class="chart-empty">Adicione ativos à carteira para acompanhar a evolução patrimonial.</div>';
    if (scope === 'overview') {
      const el = document.getElementById('overview-evolution-chart');
      if (el) el.innerHTML = emptyMsg;
    } else if (scope === 'resumo') {
      const el = document.getElementById('port-resumo-evolution-chart');
      if (el) el.innerHTML = emptyMsg;
    } else if (scope === 'rentabilidade') {
      const el1 = document.getElementById('rentabilidade-evo-chart');
      const el2 = document.getElementById('rentabilidade-return-chart');
      if (el1) el1.innerHTML = emptyMsg;
      if (el2) el2.innerHTML = emptyMsg;
    }
    return;
  }

  const rawSeries = Array.isArray(data.serie)
    ? data.serie
    : (Array.isArray(data.series) ? data.series : (Array.isArray(data.pontos) ? data.pontos : []));
  const deltaPct = data.variacaoPeriodoPct != null ? Number(data.variacaoPeriodoPct) : null;

  const updateDeltaBadge = (badgeId) => {
    const el = document.getElementById(badgeId);
    if (!el) return;
    if (deltaPct != null && Number.isFinite(deltaPct)) {
      const sign = deltaPct >= 0 ? '+' : '';
      el.textContent = `${sign}${deltaPct.toFixed(2).replace('.', ',')}% (${period})`;
      el.classList.toggle('negative', deltaPct < 0);
      el.classList.remove('hidden');
    } else {
      el.classList.add('hidden');
    }
  };

  const evoMoeda = data.moeda || cur;
  if (scope === 'overview') {
    updateDeltaBadge('overview-evo-delta');
    drawEvolutionChart('overview-evolution-chart', rawSeries, evoMoeda);
  } else if (scope === 'resumo') {
    updateDeltaBadge('port-resumo-evo-delta');
    drawEvolutionChart('port-resumo-evolution-chart', rawSeries, evoMoeda);
  } else if (scope === 'rentabilidade') {
    renderRentabilidadeTab(data, rawSeries, period);
  }
}


function renderRentabilidadeTab(data, rawSeries, period) {
  const kpiEl = document.getElementById('rentabilidade-kpis');
  const d = state.portfolioData || {};
  const cur = String(data?.moeda || state.displayCurrency || 'BRL').toUpperCase();
  const fmtCur = (v) => fmtMoney(v, cur);
  const sameCurrency = d && String(d.moeda || state.displayCurrency || 'BRL').toUpperCase() === cur && d.totalCurrentValue != null;

  const alignedSeries = Array.isArray(rawSeries) ? rawSeries.map(p => ({ ...p })) : [];
  const patAtual = sameCurrency
    ? Number(d.totalCurrentValue)
    : (data?.patrimonioAtual != null ? Number(data.patrimonioAtual) : 0);
  const custoAtual = sameCurrency
    ? Number(d.totalInvested)
    : (data?.custoAtual != null ? Number(data.custoAtual) : 0);
  const lucro = sameCurrency && d.totalProfitLoss != null
    ? Number(d.totalProfitLoss)
    : (patAtual - custoAtual);
  const rentPct = sameCurrency && d.totalProfitLossPct != null
    ? Number(d.totalProfitLossPct)
    : (custoAtual > 0 ? ((patAtual - custoAtual) / custoAtual) * 100 : 0);

  if (alignedSeries.length && sameCurrency) {
    const lastIdx = alignedSeries.length - 1;
    alignedSeries[lastIdx] = {
      ...alignedSeries[lastIdx],
      patrimonio: patAtual,
      custo: custoAtual,
      lucroPrejuizo: lucro,
      rentabilidadePct: rentPct
    };
  }

  const varPeriodo = data?.variacaoPeriodoPct != null ? Number(data.variacaoPeriodoPct) : rentPct;
  const sign = lucro >= 0 ? '+' : '';

  renderKpiCards(kpiEl, [
    { label: `Patrimônio Atual (${cur})`, value: fmtCur(patAtual), cls: '', sub: `Custo aplicado: ${fmtCur(custoAtual)}` },
    { label: 'Lucro / Prejuízo', value: `${sign}${fmtCur(lucro)}`, cls: lucro >= 0 ? 'positive' : 'negative', sub: 'Resultado acumulado das posições' },
    { label: 'Rentabilidade Acumulada', value: `${rentPct >= 0 ? '+' : ''}${pct(rentPct)}`, cls: rentPct >= 0 ? 'positive' : 'negative', sub: `Sobre capital investido` },
    { label: `Variação no Período (${period})`, value: `${varPeriodo >= 0 ? '+' : ''}${pct(varPeriodo)}`, cls: varPeriodo >= 0 ? 'positive' : 'negative', sub: 'Oscilação patrimonial na janela' }
  ]);

  drawEvolutionChart('rentabilidade-evo-chart', alignedSeries, cur);
  drawReturnChart('rentabilidade-return-chart', alignedSeries, cur);
}

/* ==========================================================================
   4c. Minha Carteira — Sub-abas (Resumo, Posicoes, Proventos, Metas, IR, Ativ.)
   ========================================================================== */

function renderPortfolioResumo() {
  const d = state.portfolioData;
  const kpiEl = document.getElementById('port-resumo-kpis');
  const donutBox = document.getElementById('port-resumo-donut-box');
  const maioresEl = document.getElementById('port-resumo-maiores-posicoes');
  if (!d || !kpiEl) return;

  const assets = Array.isArray(d.assets) ? d.assets : [];
  const totalVal = Number(d.totalCurrentValue || 0);
  const pnlPos = Number(d.totalProfitLoss || 0) >= 0;
  const pnlSign = pnlPos ? '+' : '';

  // Proventos 12m + YoC (prioriza /api/carteira/proventos-agenda)
  const prov12m = state.proventosData?.totalRecebido12m != null
    ? Number(state.proventosData.totalRecebido12m)
    : Number(d.estimatedAnnualIncome || 0);
  const yoc12m = state.proventosData?.yieldOnCost12mPct != null
    ? Number(state.proventosData.yieldOnCost12mPct)
    : Number(d.portfolioDividendYieldPct || 0);

  // Exposicao Exterior (GLOBAL + BDR + ativos em USD)
  let extVal = 0;
  assets.forEach(a => {
    const cls = normalizeAssetClassKey(a.tipoAtivo || a.assetType, a.moeda || a.currency);
    if (cls === 'GLOBAL' || cls === 'BDR' || String(a.moeda || '').toUpperCase() === 'USD') {
      extVal += computeAssetCurrentValue(a);
    }
  });
  const extPct = totalVal > 0 ? (extVal / totalVal) * 100 : 0;

  const cur = resolveDisplayCurrency(d);
  const fmtCur = (v) => fmtMoney(v, cur);

  renderKpiCards(kpiEl, [
    { label: `Patrimônio Total (${cur})`, tip: 'patrimonio', value: fmtCur(totalVal), cls: '', sub: `Custo fiscal: ${fmtCur(d.totalInvested)}` },
    { label: 'Resultado Acumulado', tip: 'resultado', value: `${pnlSign}${fmtCur(d.totalProfitLoss)}`, cls: Number(d.totalInvested) === 0 ? '' : (pnlPos ? 'positive' : 'negative'), sub: `${pnlSign}${pct(d.totalProfitLossPct)} sobre o custo` },
    { label: 'Proventos (12m)', tip: 'yoc', value: fmtCur(prov12m), cls: prov12m > 0 ? 'positive' : '', sub: `Yield on Cost 12m: ${pct(yoc12m)}` },
    { label: 'Exposição Exterior', tip: 'treasury10y', value: pct(extPct), cls: '', sub: `${fmtCur(extVal)} em Global / BDRs` }
  ]);

  if (donutBox) {
    donutBox.innerHTML = `
      <div class="section-head">
        <div>
          <h3 class="card-title">Alocação por Classe</h3>
          <span class="section-hint">Passe o mouse nas fatias ou na legenda</span>
        </div>
        <button type="button" class="text-link-btn" data-goto-port-subtab="metas">Editar metas →</button>
      </div>
      <div id="port-resumo-donut-slot"></div>
    `;
    const { slices, total } = computeAllocationSlices(d);
    renderInteractiveDonut(document.getElementById('port-resumo-donut-slot'), slices, total, { idPrefix: 'resumo-donut', moeda: cur });
  }

  if (maioresEl) {
    if (!assets.length) {
      maioresEl.innerHTML = `<div class="helper-banner" style="margin:0;">Nenhuma posição cadastrada ainda.</div>`;
    } else {
      const sorted = [...assets]
        .map(a => {
          const val = computeAssetCurrentValue(a);
          const weight = totalVal > 0 ? (val / totalVal) * 100 : 0;
          return { ...a, _val: val, _weight: weight };
        })
        .sort((a, b) => b._val - a._val)
        .slice(0, 6);

      const maxW = Math.max(1, sorted[0]?._weight || 1);
      maioresEl.innerHTML = `
        <div class="position-rank-list">
          ${sorted.map(a => `
            <div class="position-rank-row tabular" data-open-ticker="${escapeHtml(a.ticker)}">
              <div class="position-rank-top">
                <div class="position-rank-left">
                  <span class="ticker-pill">${escapeHtml(a.ticker)}</span>
                  <span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(a.tipoAtivo || a.assetType))}</span>
                </div>
                <div>
                  <strong>${fmtCur(a._val)}</strong>
                  <span class="cell-sub" style="margin-left:6px;">${pct(a._weight)}</span>
                </div>
              </div>
              <div class="position-bar-track">
                <div class="position-bar-fill" style="width:${Math.min(100, (a._weight / maxW) * 100).toFixed(1)}%"></div>
              </div>
            </div>
          `).join('')}
        </div>
      `;
    }
  }

  renderProximosProventosSnippet();
}

function renderProximosProventosSnippet() {
  const box = document.getElementById('port-resumo-proximos-proventos');
  if (!box) return;
  const list = Array.isArray(state.proventosData?.proximosProventos) ? state.proventosData.proximosProventos : [];
  if (!list.length) {
    box.innerHTML = `<div class="helper-banner" style="margin:0;">Nenhum pagamento futuro anunciado no momento para as posições da carteira.</div>`;
    return;
  }

  box.innerHTML = `
    <div class="agenda-list">
      ${list.slice(0, 6).map(p => {
        const dt = parseChartDate(p.dataPagamento || p.paymentDate || p.date);
        const totalEst = p.valorTotal ?? (Number(p.valorPorCota || 0) * Number(p.quantidade || 1));
        const subInfo = [p.name || p.nome, p.status].filter(Boolean).join(' · ') || 'Provento';
        return `
          <div class="agenda-row tabular" data-open-ticker="${escapeHtml(p.ticker || '')}">
            <div style="display:flex; align-items:center; gap:9px;">
              <span class="agenda-date-badge">${escapeHtml(dt.full)}</span>
              <div>
                <strong>${escapeHtml(p.ticker || '')}</strong>
                <div class="cell-sub">${escapeHtml(subInfo)}</div>
              </div>
            </div>
            <div style="text-align:right;">
              <strong style="color:var(--buy)">${fmtMoney(totalEst, p.moeda)}</strong>
              ${p.valorPorCota != null ? `<div class="cell-sub">${fmtMoney(p.valorPorCota, p.moeda)}/cota</div>` : ''}
            </div>
          </div>
        `;
      }).join('')}
    </div>
  `;
}

async function loadProventosAgenda(silent = false) {
  if (!state.user) return;
  const period = state.proventosPeriod || '1A';
  const cur = state.displayCurrency === 'USD' ? 'USD' : 'BRL';
  try {
    const res = await apiFetch(`/api/carteira/proventos-agenda?moeda=${encodeURIComponent(cur)}&periodo=${encodeURIComponent(period)}`);
    if (res.ok) {
      state.proventosData = await res.json();
    } else if (!silent) {
      state.proventosData = { moeda: cur, totalRecebido12m: 0, mediaMensal12m: 0, yieldOnCost12mPct: 0, proximosProventos: [], historicoRecebidos: [], porAtivo: [] };
    }
  } catch (_) {
    if (!silent) {
      state.proventosData = { moeda: cur, totalRecebido12m: 0, mediaMensal12m: 0, yieldOnCost12mPct: 0, proximosProventos: [], historicoRecebidos: [], porAtivo: [] };
    }
  }
  renderPortfolioResumo();
  if (!silent) renderProventosTab();
}

function renderProventosTab() {
  const data = state.proventosData || {};
  const cur = data.moeda || state.displayCurrency || 'BRL';
  const fmtCur = (v) => fmtMoney(v, cur);
  const curSym = cur === 'USD' ? 'US$' : 'R$';
  const kpiEl = document.getElementById('proventos-kpis');
  const agendaEl = document.getElementById('proventos-agenda-list');
  const tbody = document.getElementById('proventos-por-ativo-body');

  renderKpiCards(kpiEl, [
    { label: `Total Recebido (12m · ${cur})`, tip: 'rendaPassiva', value: fmtCur(data.totalRecebido12m || 0), cls: Number(data.totalRecebido12m) > 0 ? 'positive' : '', sub: 'Dividendos, JCP e rendimentos de FIIs/REITs' },
    { label: 'Média Mensal (12m)', tip: 'dy', value: `${fmtCur(data.mediaMensal12m || 0)}/mês`, cls: Number(data.mediaMensal12m) > 0 ? 'positive' : '', sub: 'Fluxo médio mensal de renda passiva' },
    { label: 'Yield on Cost (12m)', tip: 'yoc', value: pct(data.yieldOnCost12mPct || 0), cls: 'positive', sub: 'Proventos 12m sobre custo médio investido' }
  ]);

  const prox = Array.isArray(data.proximosProventos) ? data.proximosProventos : [];
  if (agendaEl) {
    if (!prox.length) {
      agendaEl.innerHTML = '<div class="helper-banner" style="margin:0;">Nenhum provento futuro programado na agenda.</div>';
    } else {
      agendaEl.innerHTML = `
        <div class="agenda-list">
          ${prox.map(p => {
            const dtPag = parseChartDate(p.dataPagamento || p.paymentDate || p.date);
            const totalEst = p.valorTotal ?? (Number(p.valorPorCota || 0) * Number(p.quantidade || 1));
            const subInfo = [p.name || p.nome, p.status].filter(Boolean).join(' · ') || 'Provento';
            return `
              <div class="agenda-row tabular" data-open-ticker="${escapeHtml(p.ticker || '')}">
                <div style="display:flex; align-items:center; gap:10px;">
                  <span class="agenda-date-badge">${escapeHtml(dtPag.full)}</span>
                  <div>
                    <strong>${escapeHtml(p.ticker || '')}</strong>
                    <div class="cell-sub">${escapeHtml(subInfo)}${p.quantidade ? ` · ${p.quantidade} cotas` : ''}</div>
                  </div>
                </div>
                <div style="text-align:right;">
                  <strong style="color:var(--buy)">${fmtMoney(totalEst, p.moeda)}</strong>
                  ${p.valorPorCota != null ? `<div class="cell-sub">${fmtMoney(p.valorPorCota, p.moeda)}/cota</div>` : ''}
                </div>
              </div>
            `;
          }).join('')}
        </div>
      `;
    }
  }

  const hist = Array.isArray(data.historicoRecebidos) ? data.historicoRecebidos : [];
  const provPeriod = state.proventosPeriod || '1A';
  const histHintEl = document.getElementById('proventos-history-hint');
  if (histHintEl) {
    const isLong = ['5A', '10A', 'MAX'].includes(provPeriod);
    histHintEl.textContent = isLong
      ? `Total anual recebido em ${curSym} (${provPeriod === 'MAX' ? 'histórico completo' : provPeriod}) · ${hist.length} pagamentos`
      : `Evolução mensal em ${curSym} (${provPeriod}) · ${hist.length} pagamentos`;
  }
  drawDividendChart('proventos-history-chart', hist.map(h => ({
    date: h.dataPagamento || h.mes || h.month || h.date || h.data || h.label,
    amount: h.valorTotal ?? h.valor ?? h.total ?? h.amount ?? h.value ?? 0
  })), { moeda: cur, period: provPeriod, groupByMonth: !['5A', '10A', 'MAX'].includes(provPeriod), unitLabel: 'Total recebido' });

  const porAtivo = Array.isArray(data.porAtivo) ? data.porAtivo : [];
  if (tbody) {
    if (!porAtivo.length) {
      tbody.innerHTML = `<tr><td colspan="6" style="text-align:center; color:var(--muted); padding:22px;">Nenhum provento recebido por ativo nos últimos 12 meses.</td></tr>`;
    } else {
      const totalAll = porAtivo.reduce((acc, r) => acc + Number(r.totalRecebido12m ?? 0), 0);
      tbody.innerHTML = porAtivo.map(r => {
        const val12 = Number(r.totalRecebido12m ?? 0);
        const med = val12 / 12;
        const yoc = Number(r.yieldOnCost12mPct ?? r.yieldOnCostPct ?? 0);
        const share = totalAll > 0 ? (val12 / totalAll) * 100 : 0;
        const assetName = r.name || r.nome || '';
        return `
          <tr class="clickable-row" data-open-ticker="${escapeHtml(r.ticker || '')}">
            <td><strong>${escapeHtml(r.ticker || '')}</strong>${assetName ? `<div class="cell-sub">${escapeHtml(assetName)}</div>` : ''}</td>
            <td><span class="tipo-tag">${escapeHtml(r.moeda || 'BRL')}</span></td>
            <td class="num"><strong style="color:var(--buy)">${fmtMoney(val12, r.moeda)}</strong></td>
            <td class="num">${fmtMoney(med, r.moeda)}</td>
            <td class="num">${pct(yoc)}</td>
            <td class="num">${pct(share)}</td>
          </tr>
        `;
      }).join('');
    }
  }
}

/* ==========================================================================
   4d. Alocacao & Metas (GET/PUT /api/carteira/metas)
   ========================================================================== */

async function loadMetasCarteira() {
  if (!state.user) return;
  let data = null;
  try {
    const res = await apiFetch('/api/carteira/metas');
    if (res.ok) data = await res.json();
  } catch (_) {}

  state.metasData = data;
  const draft = {};
  const actuals = {};

  // Calcula atuais a partir da carteira caso o endpoint nao retorne todas as 8 classes
  const { slices } = computeAllocationSlices(state.portfolioData || {});
  slices.forEach(s => { actuals[s.key] = Number(s.pct || 0); });

  const items = Array.isArray(data?.metas) ? data.metas : (Array.isArray(data?.itens) ? data.itens : (Array.isArray(data) ? data : []));
  items.forEach(m => {
    const key = normalizeAssetClassKey(m.classe || m.tipoAtivo || m.assetClass || m.key);
    draft[key] = Number(m.percentualAlvo ?? m.metaPct ?? m.alvo ?? 0);
    if (m.percentualAtual != null) actuals[key] = Number(m.percentualAtual);
  });

  // Garante que metas padrao iniciais sempre somem exatamente 100,00%
  const DEFAULT_METAS_100 = { ACAO: 40, FII: 30, ETF: 5, BDR: 0, RENDA_FIXA: 10, TESOURO_SELIC: 5, FUNDO: 0, GLOBAL: 10 };
  const sumDraft = METAS_CLASS_ORDER.reduce((acc, k) => acc + (Number(draft[k]) || 0), 0);
  if (sumDraft <= 0 || (!data?.personalizada && Math.abs(sumDraft - 100) >= 0.005)) {
    METAS_CLASS_ORDER.forEach(k => { draft[k] = DEFAULT_METAS_100[k] ?? 0; });
  } else {
    METAS_CLASS_ORDER.forEach(k => {
      if (draft[k] == null) draft[k] = 0;
    });
  }

  state.metasDraft = draft;
  state.metasActuals = actuals;

  const modoSel = document.getElementById('metas-modo-alocacao');
  if (modoSel) {
    modoSel.value = state.aporteFilters.modoAlocacao || 'HIBRIDO';
    refreshCustomSelect(modoSel);
  }

  renderMetasEditor();

  const donutBox = document.getElementById('metas-donut-container');
  if (donutBox) {
    const alloc = computeAllocationSlices(state.portfolioData || {});
    renderInteractiveDonut(donutBox, alloc.slices, alloc.total, { idPrefix: 'metas-donut', moeda: state.portfolioData?.moeda || state.displayCurrency });
  }
}

function renderMetasEditor() {
  const listEl = document.getElementById('metas-editor-list');
  const totalBar = document.getElementById('metas-total-bar');
  const saveBtn = document.getElementById('btn-metas-save');
  if (!listEl) return;

  const total = METAS_CLASS_ORDER.reduce((acc, k) => acc + Number(state.metasDraft[k] || 0), 0);
  const roundedTotal = Math.round(total * 100) / 100;
  const isValid = Math.abs(roundedTotal - 100) < 0.005;

  if (totalBar) {
    totalBar.className = `metas-total-bar ${isValid ? 'is-valid' : 'is-invalid'}`;
    totalBar.innerHTML = `
      <span>Soma das Metas: <strong>${pct(roundedTotal)}</strong> / 100,00%</span>
      <span style="color:${isValid ? 'var(--buy)' : 'var(--avoid)'}; font-weight:650;">
        ${isValid ? '✓ Soma exata (100,00%)' : `Diferença: ${(100 - roundedTotal) >= 0 ? '+' : ''}${(100 - roundedTotal).toFixed(2).replace('.', ',')} p.p.`}
      </span>
    `;
  }
  if (saveBtn) saveBtn.disabled = !isValid;

  listEl.innerHTML = METAS_CLASS_ORDER.map(cls => {
    const meta = ASSET_CLASS_META[cls] || { label: cls, color: '#94a3b8' };
    const atual = Number(state.metasActuals?.[cls] || 0);
    const alvo = Number(state.metasDraft?.[cls] || 0);
    const diff = atual - alvo;
    const diffCls = Math.abs(diff) < 0.5 ? 'ok' : (diff < 0 ? 'under' : 'over');
    const diffLabel = `${diff >= 0 ? '+' : ''}${diff.toFixed(1).replace('.', ',')} p.p.`;

    return `
      <div class="meta-row" data-meta-class="${cls}">
        <div class="meta-class-col">
          <div class="meta-class-title">
            <span class="donut-color-dot" style="background:${meta.color}"></span>
            <span>${escapeHtml(meta.label)}</span>
          </div>
          <div class="meta-actual-sub">Atual: ${pct(atual)}</div>
        </div>
        <input type="range" class="meta-slider" min="0" max="100" step="0.5" value="${alvo}" data-meta-slider="${cls}" />
        <input type="number" class="field-input meta-num-input" min="0" max="100" step="0.5" value="${alvo.toFixed(2)}" data-meta-input="${cls}" />
        <span class="meta-diff-pill ${diffCls}" title="Atual menos Alvo">${diffLabel}</span>
      </div>
    `;
  }).join('');
}

function normalizeMetasTo100() {
  const total = METAS_CLASS_ORDER.reduce((acc, k) => acc + Math.max(0, Number(state.metasDraft[k] || 0)), 0);
  if (total <= 0) {
    METAS_CLASS_ORDER.forEach(k => { state.metasDraft[k] = 0; });
    state.metasDraft.ACAO = 50;
    state.metasDraft.FII = 50;
  } else {
    let running = 0;
    let lastNonZero = 'ACAO';
    METAS_CLASS_ORDER.forEach(k => {
      const v = Math.max(0, Number(state.metasDraft[k] || 0));
      if (v > 0) lastNonZero = k;
      const scaled = Math.round((v / total) * 10000) / 100;
      state.metasDraft[k] = scaled;
      running += scaled;
    });
    const remainder = Math.round((100 - running) * 100) / 100;
    state.metasDraft[lastNonZero] = Math.max(0, Math.round((state.metasDraft[lastNonZero] + remainder) * 100) / 100);
  }
  renderMetasEditor();
}

async function saveMetasCarteira() {
  const fb = document.getElementById('metas-feedback');
  if (fb) fb.classList.add('hidden');
  const total = Math.round(METAS_CLASS_ORDER.reduce((acc, k) => acc + Number(state.metasDraft[k] || 0), 0) * 100) / 100;
  if (Math.abs(total - 100) >= 0.005) {
    if (fb) {
      fb.textContent = `A soma das metas precisa ser exatamente 100,00% (atual: ${pct(total)}).`;
      fb.classList.remove('hidden');
    }
    return;
  }

  const metasMap = {};
  METAS_CLASS_ORDER.forEach(classe => {
    metasMap[classe] = Number(Number(state.metasDraft[classe] || 0).toFixed(2));
  });

  const btn = document.getElementById('btn-metas-save');
  const prev = btn.textContent;
  btn.disabled = true;
  btn.textContent = 'Salvando...';

  try {
    const res = await apiFetch('/api/carteira/metas', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ metas: metasMap })
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      if (fb) {
        fb.textContent = body.message || 'Não foi possível salvar as metas.';
        fb.classList.remove('hidden');
      }
      return;
    }
    showToast(body.message || `Metas salvas com sucesso (soma: ${pct(body.somaPercentuais ?? 100)})!`);
    await loadMetasCarteira();
    loadAporteSugestao();
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO' && fb) {
      fb.textContent = 'Erro de comunicação ao salvar metas.';
      fb.classList.remove('hidden');
    }
  } finally {
    btn.disabled = false;
    btn.textContent = prev;
  }
}

/* ==========================================================================
   4e. Imposto de Renda (?mes=YYYY-MM) & Atividade (?ticker=&tipoOperacao=&limite=200)
   ========================================================================== */

function ensureIrMonthOptions() {
  const sel = document.getElementById('ir-year-select');
  if (!sel || sel.dataset.monthsReady === '1') return;
  const labelSpan = sel.closest('label')?.querySelector('span');
  if (labelSpan) labelSpan.textContent = 'Mês (YYYY-MM)';

  const now = new Date();
  const opts = [];
  for (let i = 0; i < 12; i++) {
    const dt = new Date(now.getFullYear(), now.getMonth() - i, 1);
    const yyyy = dt.getFullYear();
    const mm = String(dt.getMonth() + 1).padStart(2, '0');
    const val = `${yyyy}-${mm}`;
    const label = `${PT_MONTHS[dt.getMonth()]}/${yyyy}`;
    opts.push(`<option value="${val}">${label} (${val})</option>`);
  }
  sel.innerHTML = opts.join('');
  sel.dataset.monthsReady = '1';
}

async function loadImpostoRenda() {
  if (!state.user) return;
  ensureIrMonthOptions();
  const sel = document.getElementById('ir-year-select');
  const mes = sel?.value || new Date().toISOString().slice(0, 7);
  let data = null;
  try {
    const res = await apiFetch(`/api/carteira/imposto-renda?mes=${encodeURIComponent(mes)}`);
    if (res.ok) data = await res.json();
  } catch (_) {}
  state.irData = data;
  renderImpostoRenda(data, mes);
}

function renderImpostoRenda(data, mes) {
  const kpiEl = document.getElementById('ir-kpis');
  const alertEl = document.getElementById('ir-alert-banner');
  const monthlyBody = document.getElementById('ir-monthly-body');
  const bensBody = document.getElementById('ir-bens-body');
  const d = state.portfolioData || {};
  const assets = Array.isArray(d.assets) ? d.assets : [];

  const mesRef = data?.mes || mes;
  const vendasAcoes = Number(data?.vendasMesAcoesBrl ?? 0);
  const limiteIsencao = Number(data?.limiteIsencaoBrl ?? 20000);
  const percUsado = Number(data?.percentualUsado ?? (limiteIsencao > 0 ? (vendasAcoes / limiteIsencao) * 100 : 0));
  const saldoRestante = Number(data?.saldoRestanteIsencao ?? Math.max(0, limiteIsencao - vendasAcoes));
  const statusIsencao = String(data?.statusIsencao || 'ISENTO').toUpperCase();
  const porClasse = Array.isArray(data?.porClasse)
    ? data.porClasse
    : (data?.resumoPorClasse && typeof data.resumoPorClasse === 'object' ? Object.values(data.resumoPorClasse) : []);
  const lucroTotal = data?.lucroPrejuizoTotalBrl != null
    ? Number(data.lucroPrejuizoTotalBrl)
    : porClasse.reduce((acc, c) => acc + Number(c.lucroPrejuizoLiquidoBrl ?? c.lucroPrejuizoBrl ?? 0), 0);
  const impostoTotalEstimado = data?.impostoTotalEstimadoBrl != null
    ? Number(data.impostoTotalEstimadoBrl)
    : porClasse.reduce((acc, c) => acc + Number(c.impostoEstimadoBrl || 0), 0);
  const avisoTexto = data?.avisoLegal || data?.avisoFiscal || '';

  if (alertEl) {
    if (avisoTexto) {
      alertEl.innerHTML = `<strong>Aviso Fiscal (${escapeHtml(mesRef)}):</strong> ${escapeHtml(avisoTexto)}`;
      alertEl.classList.remove('hidden');
    } else {
      alertEl.classList.add('hidden');
    }
  }

  const statusTextMap = {
    ISENTO: 'Isento (dentro de R$ 20k)',
    ATENCAO_PROXIMO_LIMITE: 'Atenção: próximo do limite',
    TRIBUTAVEL: 'Tributável (acima de R$ 20k)'
  };
  const statusCls = statusIsencao === 'TRIBUTAVEL' ? 'negative' : (statusIsencao === 'ISENTO' ? 'positive' : '');

  if (kpiEl) {
    renderKpiCards(kpiEl, [
      {
        label: `Vendas Ações (${mesRef})`,
        tip: 'isentometro',
        value: brl(vendasAcoes),
        cls: statusCls,
        sub: `${pct(percUsado)} do limite de ${brl(limiteIsencao)} · ${statusTextMap[statusIsencao] || statusIsencao}`
      },
      {
        label: 'Saldo Restante de Isenção',
        tip: 'isentometro',
        value: brl(saldoRestante),
        cls: saldoRestante > 0 ? 'positive' : 'negative',
        sub: `Limite mensal Swing Trade Ações: ${brl(limiteIsencao)}`
      },
      {
        label: 'Lucro / Prejuízo no Mês',
        tip: 'resultado',
        value: `${lucroTotal >= 0 ? '+' : ''}${brl(lucroTotal)}`,
        cls: lucroTotal > 0 ? 'positive' : (lucroTotal < 0 ? 'negative' : ''),
        sub: data?.fxRateUsdBrl ? `USD/BRL ref.: ${Number(data.fxRateUsdBrl).toFixed(2).replace('.', ',')}` : 'Consolidado por classe'
      },
      {
        label: 'Imposto Estimado (DARF 6015)',
        tip: 'isentometro',
        value: brl(impostoTotalEstimado),
        cls: impostoTotalEstimado > 0 ? 'negative' : '',
        sub: impostoTotalEstimado > 0 ? 'Apuração estimada para o mês' : 'Nenhum DARF devido no mês'
      }
    ]);
  }

  if (monthlyBody) {
    if (!porClasse.length) {
      monthlyBody.innerHTML = `<tr><td colspan="6" style="text-align:center; color:var(--muted); padding:22px;">Nenhuma venda apurada em ${escapeHtml(mesRef)}.</td></tr>`;
    } else {
      monthlyBody.innerHTML = porClasse.map(c => {
        const vendas = Number(c.totalVendasBrl ?? c.vendasBrl ?? 0);
        const lucro = Number(c.lucroPrejuizoLiquidoBrl ?? c.lucroPrejuizoBrl ?? 0);
        const aliq = Number(c.aliquotaReferenciaPct ?? c.aliquotaPct ?? 0);
        const darf = Number(c.impostoEstimadoBrl ?? 0);
        const isento = Boolean(c.isento);
        return `
          <tr>
            <td><span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(c.classe))}</span></td>
            <td class="num">${brl(vendas)}</td>
            <td class="num" style="color:${lucro >= 0 ? 'var(--buy)' : 'var(--avoid)'}">${lucro >= 0 ? '+' : ''}${brl(lucro)}</td>
            <td class="num">${pct(aliq)}</td>
            <td class="num"><strong>${brl(darf)}</strong></td>
            <td><span class="badge ${isento ? 'ISENTO' : 'ALERTA'}">${isento ? 'Isento' : 'Tributável'}</span></td>
          </tr>
        `;
      }).join('');
    }
  }

  if (bensBody) {
    if (!assets.length) {
      bensBody.innerHTML = `<tr><td colspan="6" style="text-align:center; color:var(--muted); padding:22px;">Nenhum ativo em custódia para declaração de Bens e Direitos.</td></tr>`;
    } else {
      bensBody.innerHTML = assets.map(b => {
        const qty = Number(b.quantity ?? 0);
        const pm = Number(b.averagePrice ?? 0);
        const custo = qty * pm;
        const clsLabel = formatTipoAtivoLabel(b.tipoAtivo || b.assetType);
        const disc = `${qty} cotas/ações de ${b.ticker}${b.name ? ` (${b.name})` : ''} ao preço médio de ${fmtMoney(pm, b.moeda)} — Custo total ${fmtMoney(custo, b.moeda)}.`;
        return `
          <tr>
            <td><strong>${escapeHtml(b.ticker)}</strong></td>
            <td><span class="tipo-tag">${escapeHtml(clsLabel)}</span></td>
            <td class="num">${qty}</td>
            <td class="num">${fmtMoney(pm, b.moeda)}</td>
            <td class="num"><strong>${fmtMoney(custo, b.moeda)}</strong></td>
            <td>
              <div class="rfb-disc-cell">
                <span class="rfb-disc-text" title="${escapeHtml(disc)}">${escapeHtml(disc)}</span>
                <button type="button" class="mini-action-btn" data-copy-text="${escapeHtml(disc)}">Copiar</button>
              </div>
            </td>
          </tr>
        `;
      }).join('');
    }
  }
}

async function loadAtividadeCarteira() {
  if (!state.user) return;
  const ticker = (state.atividadeSearch || '').trim().toUpperCase();
  const tipoOperacao = state.atividadeFilter && state.atividadeFilter !== 'ALL' ? state.atividadeFilter : '';
  const params = new URLSearchParams({
    ticker,
    tipoOperacao,
    limite: '200'
  });

  try {
    const res = await apiFetch(`/api/carteira/atividade?${params.toString()}`);
    if (res.ok) {
      const body = await res.json();
      state.atividadeData = Array.isArray(body)
        ? body
        : (Array.isArray(body?.operacoes) ? body.operacoes : []);
    } else {
      state.atividadeData = [];
    }
  } catch (_) {
    state.atividadeData = [];
  }
  renderAtividadeTable();
}

function renderAtividadeTable() {
  const tbody = document.getElementById('atividade-body');
  if (!tbody) return;

  const filter = state.atividadeFilter || 'ALL';
  const search = (state.atividadeSearch || '').trim().toUpperCase();
  const rows = Array.isArray(state.atividadeData) ? state.atividadeData : [];

  const filtered = rows.filter(r => {
    const op = String(r.tipoOperacao || 'COMPRA').toUpperCase();
    if (filter !== 'ALL' && !op.includes(filter)) return false;
    if (search && !String(r.ticker || '').toUpperCase().includes(search)) return false;
    return true;
  });

  if (!filtered.length) {
    tbody.innerHTML = `<tr><td colspan="7" style="text-align:center; color:var(--muted); padding:24px;">Nenhuma movimentação encontrada para o filtro atual.</td></tr>`;
    return;
  }

  tbody.innerHTML = filtered.map(r => {
    const op = String(r.tipoOperacao || 'COMPRA').toUpperCase();
    const dt = parseChartDate(r.dataOperacao).full;
    const qty = r.quantidade ?? '—';
    const price = r.precoUnitario;
    const fees = r.taxas ?? 0;
    const total = r.valorTotal ?? (price != null && Number.isFinite(Number(qty)) ? Number(price) * Number(qty) : 0);
    const badgeCls = op.includes('VENDA') ? 'EVITAR' : (op.includes('PROVENTO') || op.includes('DIVID') ? 'COMPRAR' : 'ISENTO');
    return `
      <tr class="clickable-row" data-open-ticker="${escapeHtml(r.ticker || '')}" title="${escapeHtml(r.observacao || '')}">
        <td class="tabular">${escapeHtml(dt)}</td>
        <td><strong>${escapeHtml(r.ticker || '')}</strong>${r.tipoAtivo ? `<div class="cell-sub">${escapeHtml(formatTipoAtivoLabel(r.tipoAtivo))}</div>` : ''}</td>
        <td><span class="badge ${badgeCls}">${escapeHtml(op)}</span></td>
        <td class="num">${qty}</td>
        <td class="num">${price != null ? fmtMoney(price, r.moeda) : '—'}</td>
        <td class="num">${fmtMoney(fees, r.moeda)}</td>
        <td class="num"><strong>${fmtMoney(total, r.moeda)}</strong></td>
      </tr>
    `;
  }).join('');
}

function renderPortfolioTable() {
  const d = state.portfolioData;
  if (!d) return;

  const emptyEl = document.getElementById('portfolio-empty-state');
  const wrapEl = document.getElementById('portfolio-table-wrap');

  if (!d.assets || !d.assets.length) {
    emptyEl.classList.remove('hidden');
    wrapEl.classList.add('hidden');
    return;
  }

  emptyEl.classList.add('hidden');
  wrapEl.classList.remove('hidden');

  const totalPortfolioVal = Number(d.totalCurrentValue || 0);
  const query = (state.portfolioSearch || '').trim().toUpperCase();

  const filtered = d.assets.filter(a => {
    const cls = normalizeAssetClassKey(a.tipoAtivo || a.assetType, a.moeda || a.currency);
    const verdict = resolveVerdict(a, a.evaluation);
    if (state.portfolioFilter === 'COMPRAR') {
      if (verdict !== 'COMPRAR') return false;
    } else if (state.portfolioFilter !== 'ALL') {
      if (state.portfolioFilter === 'RENDA_FIXA') {
        if (cls !== 'RENDA_FIXA' && cls !== 'TESOURO_SELIC' && cls !== 'FUNDO') return false;
      } else if (cls !== state.portfolioFilter) {
        return false;
      }
    }
    if (query) {
      const hay = `${a.ticker || ''} ${a.name || ''} ${a.sector || ''}`.toUpperCase();
      if (!hay.includes(query)) return false;
    }
    return true;
  });

  if (!filtered.length) {
    document.getElementById('portfolio-body').innerHTML = `
      <tr>
        <td colspan="11" style="text-align:center; color:var(--muted); padding:24px;">
          Nenhum ativo corresponde ao filtro selecionado.
        </td>
      </tr>
    `;
    return;
  }

  const portfolioMoeda = d.moeda || state.displayCurrency || 'BRL';

  document.getElementById('portfolio-body').innerHTML = filtered.map(a => {
    const ev = a.evaluation || {};
    const verdict = resolveVerdict(a, ev);
    const assetMoeda = resolveAssetCurrency(a);
    const isGlobal = assetMoeda === 'USD' || normalizeAssetClassKey(a.tipoAtivo || a.assetType, assetMoeda) === 'GLOBAL';
    const isFii = String(a.assetType || '').startsWith('FII');
    const posVal = Number(a.currentValue != null ? a.currentValue : (Number(a.quantity || 0) * Number(a.currentPrice || 0)));
    const weightPct = totalPortfolioVal > 0 ? (posVal / totalPortfolioVal) * 100 : 0;
    const hasCeiling = Number(ev.applicableCeiling) > 0;
    const ceilingText = hasCeiling ? fmtMoney(ev.applicableCeiling, assetMoeda) : (isGlobal ? 'N/A' : '—');
    const qtyNum = Number(a.quantity || 0);
    const qtyText = Number.isInteger(qtyNum)
      ? qtyNum.toLocaleString('pt-BR')
      : qtyNum.toLocaleString('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 4 });

    let marginOrSpreadHtml = '<span style="color:var(--muted)">—</span>';
    if (isFii) {
      const spVal = ev.spreadOverNtnbPp != null && Number.isFinite(Number(ev.spreadOverNtnbPp))
        ? Number(ev.spreadOverNtnbPp)
        : null;
      const pvpVal = ev.pvpRatio != null && Number.isFinite(Number(ev.pvpRatio))
        ? Number(ev.pvpRatio)
        : null;
      const spHtml = spVal != null
        ? `<span class="${spVal >= 0 ? 'margin-val-pos' : 'margin-val-neg'}">${spVal >= 0 ? '+' : ''}${spVal.toFixed(2).replace('.', ',')} p.p.</span>`
        : '<span style="color:var(--muted)">—</span>';
      const pvpCls = pvpVal == null ? '' : (pvpVal <= 1.0 ? 'is-discount' : 'is-premium');
      const pvpHtml = pvpVal != null
        ? `<span class="fii-pvp-badge ${pvpCls}">P/VP ${pvpVal.toFixed(2).replace('.', ',')}x</span>`
        : '<span class="fii-pvp-badge">P/VP —</span>';
      marginOrSpreadHtml = `<div class="fii-spread-cell">${spHtml}${pvpHtml}</div>`;
    } else if (isGlobal && !hasCeiling) {
      marginOrSpreadHtml = '<span style="color:var(--muted)">N/A</span>';
    } else if (ev.safetyMarginPct != null && Number.isFinite(Number(ev.safetyMarginPct))) {
      const mVal = Number(ev.safetyMarginPct);
      marginOrSpreadHtml = `<span class="${mVal >= 0 ? 'margin-val-pos' : 'margin-val-neg'}">${mVal >= 0 ? '+' : ''}${mVal.toFixed(2).replace('.', ',')}%</span>`;
    }

    return `
      <tr class="clickable-row" data-open-ticker="${escapeHtml(a.ticker)}">
        <td><strong>${escapeHtml(a.ticker)}</strong><div class="cell-sub">${escapeHtml(a.sector || '')}</div></td>
        <td><span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(a.tipoAtivo || a.assetType))}</span></td>
        <td class="num">${qtyText}</td>
        <td class="num">${fmtMoney(a.averagePrice, assetMoeda)}</td>
        <td class="num">${fmtMoney(a.currentPrice, assetMoeda)}</td>
        <td class="num"><strong>${fmtMoney(posVal, portfolioMoeda)}</strong><div class="cell-sub">${pct(weightPct)}</div></td>
        <td class="num">${ceilingText}</td>
        <td class="num">${marginOrSpreadHtml}</td>
        <td class="num"><strong>${ev.candivestScore ?? '—'}</strong></td>
        <td><span class="badge ${verdict}">${verdict}</span></td>
        <td class="num">
          <div class="port-actions-cell">
            <button type="button" class="mini-action-btn buy" data-quick-prefill="${escapeHtml(a.ticker)}" title="Adicionar novo aporte">+ Aporte</button>
            <button type="button" class="mini-action-btn sell" data-open-sell="${escapeHtml(a.ticker)}" title="Registrar venda">Vender</button>
            <button type="button" class="mini-action-btn" data-open-ticker="${escapeHtml(a.ticker)}" title="Ver detalhes">Detalhes</button>
          </div>
        </td>
      </tr>
    `;
  }).join('');
}

function renderSqlAudit(rows) {
  const tbody = document.getElementById('sql-body');
  if (!rows || !rows.length) {
    tbody.innerHTML = `
      <tr>
        <td colspan="6" style="text-align:center; color:var(--muted); padding:24px;">
          Nenhum lancamento registrado no SQLite para este usuario.
        </td>
      </tr>
    `;
    return;
  }

  tbody.innerHTML = rows.map(r => `
    <tr>
      <td><strong>${escapeHtml(r.ticker)}</strong></td>
      <td>${escapeHtml(String(r.asset_type || '').replace('_', ' '))}</td>
      <td class="num">${r.lancamentos}</td>
      <td class="num">${brl(r.total_comprado)}</td>
      <td class="num">${brl(r.proventos_recebidos)}</td>
      <td class="num">${brl(r.total_taxas)}</td>
    </tr>
  `).join('');
}


function syncAporteShortcutHighlight(cents) {
  document.querySelectorAll('[data-aporte-cents]').forEach(btn => {
    btn.classList.toggle('active', Number(btn.dataset.aporteCents) === cents);
  });
}


const APORTE_MODO_LABELS = {
  HIBRIDO: 'Híbrido · Metas + Tese',
  METAS_USUARIO: 'Metas do Usuário',
  TESE_AUTO: 'Tese Automática'
};

function normalizeAporteTipos(rawTipos) {
  const list = Array.isArray(rawTipos) ? rawTipos.filter(Boolean) : [];
  if (!list.length || list.includes('TODOS')) return ['TODOS'];
  if (list.includes('GLOBAL')) {
    return list.length === 1 ? ['GLOBAL'] : list.filter(t => t !== 'GLOBAL');
  }
  return [...new Set(list)];
}

function handleAporteTipoClick(tipo) {
  const current = normalizeAporteTipos(state.aporteFilters.tiposAtivo);
  if (tipo === 'TODOS') {
    state.aporteFilters.tiposAtivo = ['TODOS'];
  } else if (tipo === 'GLOBAL') {
    state.aporteFilters.tiposAtivo = current.includes('GLOBAL') ? ['TODOS'] : ['GLOBAL'];
  } else {
    const withoutGlobal = current.filter(t => t !== 'GLOBAL');
    state.aporteFilters.tiposAtivo = toggleMultiChipFilter(withoutGlobal, tipo);
  }
  state.aporteFilters.subClasse = 'TODOS';
  syncAporteClassAndSubfilters();
  loadAporteSugestao();
}

function handleAporteSubClasseClick(subClasse) {
  state.aporteFilters.subClasse = subClasse || 'TODOS';
  syncAporteClassAndSubfilters();
  loadAporteSugestao();
}

function syncAporteClassAndSubfilters() {
  const activeTipos = normalizeAporteTipos(state.aporteFilters.tiposAtivo);
  state.aporteFilters.tiposAtivo = activeTipos;
  const isGlobalOnly = activeTipos.length === 1 && activeTipos[0] === 'GLOBAL';
  if (!isGlobalOnly) {
    state.aporteFilters.subClasse = 'TODOS';
  }
  document.querySelectorAll('[data-aporte-tipo]').forEach(btn => {
    const isActive = activeTipos.includes(btn.dataset.aporteTipo);
    btn.classList.toggle('active', isActive);
    btn.setAttribute('aria-pressed', String(isActive));
  });
  const subWrap = document.getElementById('aporte-global-subfilters');
  if (subWrap) {
    subWrap.classList.toggle('hidden', !isGlobalOnly);
  }
  const activeSub = state.aporteFilters.subClasse || 'TODOS';
  document.querySelectorAll('[data-aporte-subclasse]').forEach(btn => {
    const isActive = btn.dataset.aporteSubclasse === activeSub;
    btn.classList.toggle('active', isActive);
    btn.setAttribute('aria-pressed', String(isActive));
  });
}

function syncOverviewAporteShortcut(forceInputs = false) {
  const cents = state.aporteCents;
  const simInput = document.getElementById('aporte-masked-input');
  if (simInput && (forceInputs || document.activeElement !== simInput)) setMaskedCents(simInput, cents);
  syncAporteShortcutHighlight(cents);
}

function goToAporteInteligente(centsOverride) {
  if (Number.isFinite(centsOverride) && centsOverride >= 0) {
    state.aporteCents = centsOverride;
  }
  syncOverviewAporteShortcut();
  showHomeView();
  switchMainTab('portfolio');
  switchPortfolioSubTab('aporte');
}
