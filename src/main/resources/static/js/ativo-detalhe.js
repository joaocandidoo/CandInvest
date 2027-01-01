/* ==========================================================================
   CandInvest — Tela de Detalhamento do Ativo
   ========================================================================== */

/* ==========================================================================
   7. Detalhamento do Ativo & Graficos SVG (12 Meses + Dividendos)
   ========================================================================== */

async function openAssetDetail(rawTicker) {
  const ticker = (rawTicker || '').trim().toUpperCase();
  if (!ticker) return;

  showToast(`Consultando ${ticker} e aplicando regras da tese...`);

  try {
    const res = await apiFetch(`/api/ativos/${encodeURIComponent(ticker)}?periodo=1A`);
    const body = await res.json();

    if (!res.ok) {
      showToast(body.message || `Nao foi possivel carregar ${ticker}.`);
      return;
    }

    showToast('');
    document.getElementById('home-view').classList.add('hidden');
    document.getElementById('asset-view').classList.remove('hidden');

    const indicadoresCarregados = Boolean(
      body.evaluation ||
      body.fonteDados ||
      body.fundamentalSource ||
      (body.currentPrice != null && Number(body.currentPrice) > 0) ||
      body.rentabilidadeAnualPct != null
    );
    const origemFonte = body.fonteDados || body.fundamentalSource || body.quoteProvider || 'Catálogo B3';
    document.getElementById('asset-origin-pill').textContent = body.inPortfolio
      ? `Na sua carteira (${body.quantity} cotas · PM ${fmtMoney(body.averagePrice, body.moeda)})`
      : (indicadoresCarregados
          ? `Fora da carteira · ${origemFonte}`
          : 'Fora da carteira');

    const addBtn = document.getElementById('btn-add-current-asset');
    addBtn.dataset.prefillTicker = body.ticker;
    addBtn.textContent = body.inPortfolio ? `+ Novo Aporte em ${body.ticker}` : `+ Adicionar ${body.ticker}`;

    state.assetDetail = body;
    state.assetPricePeriod = body.periodo || '1A';
    state.assetDivPeriod = body.periodo || '1A';

    renderAssetDetailContent(body);
    setAiFocus(body.ticker);
    window.scrollTo({ top: 0, behavior: 'smooth' });
  } catch (_) {
  }
}

function showHomeView() {
  document.getElementById('asset-view').classList.add('hidden');
  document.getElementById('home-view').classList.remove('hidden');
  setAiFocus(null);
}

function renderRedFlagsHtml(rf) {
  if (!rf) return '';
  const items = [rf.creditOrTenantRisk, rf.regulatoryOrProvisionRisk, rf.dilutionOrNonRecurringDy];
  return `
    <div class="section-block">
      <div class="section-head">
        <h2>Auditoria Qualitativa de Red Flags (${escapeHtml(rf.model)})</h2>
        <span class="section-hint">Doc: ${escapeHtml(rf.sourceDocument)} · Estudo tecnico calibrado</span>
      </div>
      <div class="redflags-row">
        ${items.map(it => `
          <div class="redflag-tile ${it.triggered ? 'triggered' : ''}">
            <div>${escapeHtml(it.label)}</div>
            <div class="redflag-prob">
              Probabilidade (noul): ${(it.noulProbability * 100).toFixed(1)}% · Conf: ${(it.confidence * 100).toFixed(0)}%
              <span class="badge ${it.triggered ? 'BLOQUEADO' : 'APROVADO'}">${it.triggered ? 'ALERTA' : 'OK'}</span>
            </div>
          </div>
        `).join('')}
      </div>
    </div>
  `;
}

function renderAssetDetailContent(a) {
  const ev = a.evaluation || {};
  const valuation = a.valuation || {};
  const cachedOpp = state.oppItemsByTicker[String(a.ticker || '').toUpperCase()] || null;
  const tipoKey = a.tipoAtivo || a.assetType || cachedOpp?.tipoAtivo || '';
  const assetMoeda = resolveAssetCurrency(a, tipoKey);
  const isGlobal = assetMoeda === 'USD' || normalizeAssetClassKey(tipoKey, assetMoeda) === 'GLOBAL';
  const currencySym = assetMoeda === 'USD' ? 'US$' : 'R$';
  const isB3Stock = /^[A-Z]{4}[345678]$/.test(String(a.ticker || '').trim().toUpperCase());
  const isFii = !isB3Stock && String(tipoKey).toUpperCase().startsWith('FII');
  const isFixedIncome = isFixedIncomeType(tipoKey);
  const verdict = resolveVerdict(a, ev);
  const camposFaltantes = getCamposFaltantes(a, ev);
  const fonteDados = a.fonteDados || a.fundamentalSource || a.quoteProvider || cachedOpp?.fonteDados || '';
  const motivoIndisponibilidade = a.motivoIndisponibilidade || ev.motivoIndisponibilidade || cachedOpp?.motivoIndisponibilidade || '';
  const macro = state.opportunitiesData?.macroRates || {};

  const tetoBarsi = valuation.tetoBarsi != null
    ? Number(valuation.tetoBarsi)
    : (ev.tetoBarsi6 != null ? Number(ev.tetoBarsi6) : Number(ev.bazin6Ceiling || 0));

  // Leitura direta do topo de AssetDetailResponse (prioritaria), com fallback para valuation/evaluation/macro
  const tetoAjustadoCdiRaw = a.tetoAjustadoCdi ?? valuation.tetoAjustadoCdi ?? ev.tetoAjustadoCdi ?? cachedOpp?.tetoAjustadoCdi ?? null;
  const tetoAjustadoCdi = tetoAjustadoCdiRaw != null ? Number(tetoAjustadoCdiRaw) : null;

  const cdiPctRaw = a.cdiPct ?? valuation.cdiPct ?? ev.cdiPct ?? cachedOpp?.cdiPct ?? macro.cdiPct ?? null;
  const cdiPct = cdiPctRaw != null ? Number(cdiPctRaw) : null;

  const selicPctRaw = a.selicPct ?? macro.selicPct ?? state.portfolioData?.selicNominalPct ?? null;
  const selicPct = selicPctRaw != null ? Number(selicPctRaw) : null;

  const rentAnualRaw = a.rentabilidadeAnualPct ?? cachedOpp?.rentabilidadeAnualPct ?? null;
  const rentAnualPct = rentAnualRaw != null ? Number(rentAnualRaw) : null;

  const divEbitdaFmt = (a.netDebtToEbitda != null && Number.isFinite(Number(a.netDebtToEbitda)))
    ? `${Number(a.netDebtToEbitda)}x`
    : 'N/D';

  const fmtValMoney = (v) => (v != null && Number.isFinite(Number(v)) && Number(v) > 0) ? fmtMoney(v, assetMoeda) : 'N/D';
  const fmtValPct = (v) => (v != null && Number.isFinite(Number(v))) ? pct(v) : 'N/D';
  const cdiLabel = (cdiPct != null && Number.isFinite(cdiPct))
    ? `Teto Ajustado (CDI ${pct(cdiPct)})`
    : 'Teto Ajustado (CDI)';

  const unavailSub = (valText) => (valText === 'N/D' && motivoIndisponibilidade) ? motivoIndisponibilidade : '';

  let specs;
  if (isFixedIncome) {
    const pctDoCdi = (rentAnualPct != null && cdiPct != null && cdiPct > 0)
      ? `${((rentAnualPct / cdiPct) * 100).toFixed(1).replace('.', ',')}% do CDI`
      : 'N/D';
    const spreadSelic = (rentAnualPct != null && selicPct != null)
      ? `${(rentAnualPct - selicPct) >= 0 ? '+' : ''}${(rentAnualPct - selicPct).toFixed(2).replace('.', ',')} p.p.`
      : 'N/D';
    specs = [
      { label: 'Rentabilidade Anual', val: rentAnualPct != null ? `${pct(rentAnualPct)} a.a.` : 'N/D' },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'Selic Referencia', val: fmtValPct(selicPct) },
      { label: 'Equivalente CDI', val: pctDoCdi },
      { label: 'Spread vs Selic', val: spreadSelic },
      { label: 'Preco / PU Ref.', val: fmtValMoney(a.currentPrice) },
      { label: 'Liquidez Diaria', val: a.dailyLiquidity > 0 ? fmtMoney(a.dailyLiquidity, assetMoeda) : 'Diária / Mercado' },
      { label: 'Classe', val: formatTipoAtivoLabel(tipoKey) }
    ];
  } else if (isGlobal) {
    const subKey = String(a.subClasse || a.assetType || cachedOpp?.subClasse || cachedOpp?.assetType || 'STOCK_US').toUpperCase();
    const subLabel = SUBCLASSE_META[subKey]?.label || subKey;
    const fxRate = Number(a.fxRateUsdBrl || state.fxRateUsdBrl || 5.50);
    const approxBrl = Number(a.currentPrice || 0) * fxRate;
    const t10y = Number(a.usTreasury10y ?? 4.20);
    const spreadT10 = ev.spreadOverNtnbPp != null && Number.isFinite(Number(ev.spreadOverNtnbPp))
      ? `${Number(ev.spreadOverNtnbPp) >= 0 ? '+' : ''}${Number(ev.spreadOverNtnbPp).toFixed(2).replace('.', ',')} p.p.`
      : 'N/A';
    const pvpGlobal = ev.pvpRatio != null && Number(ev.pvpRatio) > 0
      ? `${Number(ev.pvpRatio).toFixed(2).replace('.', ',')}x`
      : 'N/A';
    const plRaw = a.pl ?? cachedOpp?.pl ?? null;
    const plGlobal = plRaw != null && Number(plRaw) > 0
      ? `${Number(plRaw).toFixed(1).replace('.', ',')}x`
      : 'N/A';

    if (subKey === 'ETF_US') {
      specs = [
        { label: 'Cotação Atual (US$)', val: usd(a.currentPrice), sub: approxBrl > 0 ? `≈ ${brl(approxBrl)} (USD/BRL ${fxRate.toFixed(2).replace('.', ',')})` : '' },
        { label: 'Sub-classe Global', val: subLabel, sub: 'Tese Global USD · diversificação em dólar' },
        { label: 'Categoria / Exposição', val: a.sector || 'ETF EUA' },
        { label: 'DY (USD · 12m)', tip: 'dy', val: Number(a.dividendYield12mPct) > 0 ? pct(a.dividendYield12mPct) : '0,00%' },
        { label: `Spread vs Treasury 10Y (${pct(t10y)})`, tip: 'treasury10y', val: spreadT10 },
        { label: 'Liquidez Diária (USD)', val: a.dailyLiquidity > 0 ? usd(a.dailyLiquidity) : 'N/D' },
        { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posição Atual', tip: 'yoc', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
      ];
    } else if (subKey === 'REIT_US') {
      specs = [
        { label: 'Cotação Atual (US$)', val: usd(a.currentPrice), sub: approxBrl > 0 ? `≈ ${brl(approxBrl)} (USD/BRL ${fxRate.toFixed(2).replace('.', ',')})` : '' },
        { label: 'Sub-classe Global', val: subLabel, sub: 'Avaliado por DY USD vs Treasury 10Y + P/VP + Dívida' },
        { label: 'DY (USD · 12m)', tip: 'dy', val: pct(a.dividendYield12mPct) },
        { label: `Spread vs Treasury 10Y (${pct(t10y)})`, tip: 'treasury10y', val: spreadT10 },
        { label: 'P/VP (USD)', tip: 'pvp', val: pvpGlobal },
        { label: 'Dív. Líq. / EBITDA', tip: 'divEbitda', val: divEbitdaFmt },
        { label: 'Liquidez Diária (USD)', val: a.dailyLiquidity > 0 ? usd(a.dailyLiquidity) : 'N/D' },
        { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posição Atual', tip: 'yoc', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
      ];
    } else {
      specs = [
        { label: 'Cotação Atual (US$)', val: usd(a.currentPrice), sub: approxBrl > 0 ? `≈ ${brl(approxBrl)} (USD/BRL ${fxRate.toFixed(2).replace('.', ',')})` : '' },
        { label: 'Sub-classe Global', val: subLabel, sub: 'Avaliado por P/L, ROE, dívida e crescimento em USD' },
        { label: 'P/L (USD)', tip: 'pl', val: plGlobal },
        { label: 'ROE', tip: 'roe', val: a.roePct != null && Number.isFinite(Number(a.roePct)) ? pct(a.roePct) : 'N/D' },
        { label: 'Dív. Líq. / EBITDA', tip: 'divEbitda', val: divEbitdaFmt },
        { label: 'DY (USD · 12m)', tip: 'dy', val: Number(a.dividendYield12mPct) > 0 ? pct(a.dividendYield12mPct) : '0,00%' },
        { label: `Spread vs Treasury 10Y (${pct(t10y)})`, tip: 'treasury10y', val: spreadT10 },
        { label: 'Liquidez Diária (USD)', val: a.dailyLiquidity > 0 ? usd(a.dailyLiquidity) : 'N/D' },
        { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posição Atual', tip: 'yoc', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
      ];
    }
  } else if (isFii) {
    const tetoAppFmt = fmtValMoney(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValMoney(tetoBarsi);
    const tetoCdiFmt = fmtValMoney(tetoAjustadoCdi);
    specs = [
      { label: 'Cotacao Atual', val: fmtMoney(a.currentPrice, assetMoeda) },
      { label: 'Teto Aplicavel (Tese)', val: tetoAppFmt, sub: unavailSub(tetoAppFmt) },
      { label: 'Teto Barsi (6%)', tip: 'tetoBarsi', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'P/VP Atual', tip: 'pvp', val: ev.pvpRatio != null && Number.isFinite(Number(ev.pvpRatio)) ? `${fmtPtBrNumber(ev.pvpRatio, 2)}x` : '—' },
      { label: 'Spread vs NTN-B', val: ev.spreadOverNtnbPp != null && Number.isFinite(Number(ev.spreadOverNtnbPp)) ? `${Number(ev.spreadOverNtnbPp) >= 0 ? '+' : ''}${fmtPtBrNumber(ev.spreadOverNtnbPp, 2)} p.p.` : '—' },
      { label: 'Dividend Yield (12m)', tip: 'dy', val: pct(a.dividendYield12mPct) },
      { label: 'Liquidez Diaria', val: fmtMoney(a.dailyLiquidity, assetMoeda) },
      { label: 'Vacancia', val: pct(a.vacancyRatePct) },
      { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posicao Atual', tip: 'yoc', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
    ];
  } else {
    const tetoConsFmt = fmtValMoney(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValMoney(tetoBarsi);
    const tetoCdiFmt = fmtValMoney(tetoAjustadoCdi);
    const grahamFmt = Number(ev.grahamNumber) > 0 ? fmtMoney(ev.grahamNumber, assetMoeda) : 'N/D';
    specs = [
      { label: 'Cotacao Atual', val: fmtMoney(a.currentPrice, assetMoeda) },
      { label: 'Teto Conservador', val: tetoConsFmt, sub: unavailSub(tetoConsFmt) },
      { label: 'Teto Barsi (6%)', tip: 'tetoBarsi', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'Numero de Graham', tip: 'graham', val: grahamFmt, sub: unavailSub(grahamFmt) },
      { label: 'Margem de Seguranca', tip: 'margem', val: ev.safetyMarginPct != null && Number.isFinite(Number(ev.safetyMarginPct)) ? `${Number(ev.safetyMarginPct) >= 0 ? '+' : ''}${fmtPtBrNumber(ev.safetyMarginPct, 2)}%` : '—' },
      { label: 'Dividend Yield (12m)', tip: 'dy', val: pct(a.dividendYield12mPct) },
      { label: 'ROE / Div.EBITDA', tip: 'roe', val: a.roePct != null && Number(a.roePct) > 0 ? `${pct(a.roePct)} · ${divEbitdaFmt}` : (divEbitdaFmt !== 'N/D' ? `N/D · ${divEbitdaFmt}` : 'N/D') }
    ];
  }

  const fixedIncomeCalloutHtml = (isFixedIncome && rentAnualPct != null)
    ? `
      <div class="fixed-income-callout tabular">
        <div>
          Rentabilidade anual estimada: <strong>${pct(rentAnualPct)} a.a.</strong>
          ${cdiPct != null ? ` · CDI atual: <strong>${pct(cdiPct)}</strong>` : ''}
          ${selicPct != null ? ` · Selic atual: <strong>${pct(selicPct)}</strong>` : ''}
        </div>
        ${cdiPct != null && cdiPct > 0 ? `<span>Equivalente a <strong>${((rentAnualPct / cdiPct) * 100).toFixed(1).replace('.', ',')}% do CDI</strong></span>` : ''}
      </div>
    `
    : '';

  const motivoNoteHtml = motivoIndisponibilidade
    ? `<div class="motivo-note" title="${escapeHtml(motivoIndisponibilidade)}"><strong>Nota de disponibilidade:</strong> ${escapeHtml(motivoIndisponibilidade)}</div>`
    : '';

  const badgeText = verdict === 'INCONCLUSIVO'
    ? 'INCONCLUSIVO'
    : `${verdict} · Nota ${ev.candivestScore}/100`;

  const inconclusivoBannerHtml = verdict === 'INCONCLUSIVO'
    ? `
      <div class="inconclusivo-alert">
        <strong>Analise inconclusiva:</strong> dados insuficientes para recomendar compra.
        ${camposFaltantes.length
          ? `<ul>${camposFaltantes.map(c => `<li>${escapeHtml(c)}</li>`).join('')}</ul>`
          : '<div style="margin-top:4px;">Verifique os indicadores fundamentalistas pendentes.</div>'}
      </div>
    `
    : '';

  const rulesHtml = (ev.rules || []).map(r => `
    <div class="card card-compact">
      <div class="rule-card-top">
        <strong>${escapeHtml(r.pillar)}</strong>
        <span class="badge ${r.status}">${r.status} · ${r.score}/100</span>
      </div>
      <div class="rule-concept">${escapeHtml(r.concept)} (${escapeHtml(r.measuredValue)})</div>
      <p class="rule-text">${escapeHtml(r.explanation)}</p>
    </div>
  `).join('');

  const priceCeilingForChart = isGlobal
    ? 0
    : ((Number.isFinite(tetoBarsi) && tetoBarsi > 0) ? tetoBarsi : Number(ev.applicableCeiling || 0));
  const avgPriceForChart = a.inPortfolio && Number(a.averagePrice) > 0
    ? Number(a.averagePrice)
    : 0;

  const priceHistory = a.priceHistory || a.historicoPrecos || [];
  const dividendHistory = a.dividendHistory || a.historicoDividendos || [];

  const heroPriceDisplay = (isFixedIncome && rentAnualPct != null && !(Number(a.currentPrice) > 0))
    ? `${pct(rentAnualPct)} a.a.`
    : fmtMoney(a.currentPrice, assetMoeda);
  const heroFxRate = Number(a.fxRateUsdBrl || state.fxRateUsdBrl || 5.50);
  const heroBrlApproxHtml = (isGlobal && Number(a.currentPrice) > 0 && heroFxRate > 0)
    ? `<div class="brl-approx-sub">≈ ${brl(Number(a.currentPrice) * heroFxRate)} (USD/BRL ${heroFxRate.toFixed(2).replace('.', ',')})</div>`
    : '';
  const heroSubBadgeHtml = isGlobal
    ? `<span class="subclasse-pill ${escapeHtml(String(a.subClasse || a.assetType || 'STOCK_US').toUpperCase())}">${escapeHtml(SUBCLASSE_META[String(a.subClasse || a.assetType || 'STOCK_US').toUpperCase()]?.label || 'Global USD')}</span>`
    : `<span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(tipoKey))}</span>`;

  document.getElementById('asset-detail-content').innerHTML = `
    <div class="card">
      <div class="detail-hero">
        <div>
          <div class="detail-title-row">
            <h2 class="detail-ticker">${escapeHtml(a.ticker)}</h2>
            ${heroSubBadgeHtml}
            <span class="badge ${verdict}">${badgeText}</span>
          </div>
          <div class="detail-subtitle">${escapeHtml(a.name || a.ticker)} · ${escapeHtml(a.sector || '—')}</div>
        </div>
        <div class="detail-price-box">
          <div class="detail-price">${heroPriceDisplay}</div>
          ${heroBrlApproxHtml}
          <div class="cell-sub">Fonte cotacao: ${escapeHtml(a.quoteProvider || (isGlobal ? 'Global USD' : 'B3'))}</div>
          ${fonteDados ? `<div class="fonte-dados-tag">Fonte dados: ${escapeHtml(fonteDados)}</div>` : ''}
        </div>
      </div>

      ${fixedIncomeCalloutHtml}
      ${inconclusivoBannerHtml}

      <div class="decision-callout ${verdict}">${escapeHtml(ev.decisionMessage || '')}</div>
      ${motivoNoteHtml}

      <div class="specs-grid">
        ${specs.map(s => `
          <div class="spec-tile"${s.sub ? ` title="${escapeHtml(s.sub)}"` : ''}>
            <span>${s.label}${s.tip ? bmTipHtml(s.tip) : ''}</span>
            <strong>${s.val}</strong>
            ${s.sub ? `<small class="spec-tile-sub">${escapeHtml(s.sub)}</small>` : ''}
          </div>
        `).join('')}
      </div>
    </div>

    ${renderRedFlagsHtml(a.qualitativeRedFlags)}

    <div class="charts-grid">
      <div class="card">
        <div class="section-head chart-head chart-head-with-pills">
          <div class="chart-head-meta">
            <h2 class="chart-title">Histórico de Preços</h2>
            <span class="section-hint" id="asset-price-hint">${priceCeilingForChart > 0 ? `Teto Barsi: ${fmtMoney(priceCeilingForChart, assetMoeda)}` : ''}${avgPriceForChart > 0 ? ` · PM: ${fmtMoney(avgPriceForChart, assetMoeda)}` : ''}</span>
          </div>
          <div class="period-pills" id="asset-price-period-pills">
            ${['6M', '1A', '2A', '5A', '10A', 'MAX'].map(p => `<button type="button" class="chip-btn ${(state.assetPricePeriod || '1A') === p ? 'active' : ''}" data-asset-price-period="${p}">${p === 'MAX' ? 'MÁX' : p}</button>`).join('')}
          </div>
        </div>
        <div class="chart-legend">
          <span class="chart-legend-item"><i class="chart-legend-swatch" style="background:#d4af6a"></i>Preço (${currencySym})</span>
          ${priceCeilingForChart > 0 ? '<span class="chart-legend-item"><i class="chart-legend-swatch dashed" style="border-color:#2dd4a0"></i>Preço Teto</span>' : ''}
          ${avgPriceForChart > 0 ? '<span class="chart-legend-item"><i class="chart-legend-swatch dashed" style="border-color:#60a5fa"></i>Preço Médio</span>' : ''}
        </div>
        <div class="chart-container" id="price-chart-box"></div>
      </div>

      <div class="card">
        <div class="section-head chart-head chart-head-with-pills">
          <div class="chart-head-meta">
            <h2 class="chart-title">Histórico de Dividendos / Proventos</h2>
            <span class="section-hint" id="asset-div-hint">${dividendHistory.length} pagamentos registrados</span>
          </div>
          <div class="period-pills" id="asset-div-period-pills">
            ${['1A', '2A', '5A', '10A', 'MAX'].map(p => `<button type="button" class="chip-btn ${(state.assetDivPeriod || '1A') === p ? 'active' : ''}" data-asset-div-period="${p}">${p === 'MAX' ? 'MÁX' : p}</button>`).join('')}
          </div>
        </div>
        <div class="chart-legend">
          <span class="chart-legend-item"><i class="chart-legend-swatch" style="background:#2dd4a0"></i>Provento por cota (${currencySym})</span>
        </div>
        <div class="chart-container" id="div-chart-box"></div>
      </div>
    </div>

    <div class="section-block">
      <div class="section-head">
        <h2>Regras da Tese CandInvest Aplicadas em ${escapeHtml(a.ticker)}</h2>
        <span class="section-hint">Fonte: ${escapeHtml(fonteDados || a.fundamentalSource || 'B3')}</span>
      </div>
      <div class="rules-grid">${rulesHtml}</div>
    </div>

    <div class="charts-grid">
      <div class="card">
        <strong class="catalyst-title">Catalisadores &amp; Pontos Fortes</strong>
        <p class="rule-text">${escapeHtml(a.catalysts || '—')}</p>
      </div>
      <div class="card">
        <strong class="risk-title">Riscos &amp; Pontos de Atencao</strong>
        <p class="rule-text">${escapeHtml(a.risks || '—')}</p>
      </div>
    </div>

    <section class="card news-section asset-news-section" id="asset-news-section" aria-label="Notícias sobre ${escapeHtml(a.ticker)}">
      <div class="section-head news-head">
        <div>
          <h2 class="card-title">Notícias sobre ${escapeHtml(a.ticker)}</h2>
          <span class="section-hint" id="asset-news-meta">Cobertura recente filtrada para ${escapeHtml(a.ticker)}</span>
        </div>
        <div class="news-actions">
          <span class="news-updated-label tabular" id="asset-news-updated"></span>
          <button type="button" class="ghost-btn news-refresh-btn" id="btn-refresh-asset-news" data-news-ticker="${escapeHtml(a.ticker)}">↻ Atualizar</button>
        </div>
      </div>
      <div class="news-grid" id="asset-news-grid"></div>
    </section>
  `;

  drawPriceChart('price-chart-box', priceHistory, {
    tetoBarsi: priceCeilingForChart,
    avgPrice: avgPriceForChart,
    moeda: assetMoeda,
    period: state.assetPricePeriod || '1A'
  });
  drawDividendChart('div-chart-box', dividendHistory, {
    currentPrice: Number(a.currentPrice || 0),
    dy12mPct: a.dividendYield12mPct,
    moeda: assetMoeda,
    period: state.assetDivPeriod || '1A'
  });

  // Carregamento assincrono separado para nao atrasar a abertura da tela do ativo
  loadAssetNews(a.ticker, false);
}

async function reloadAssetPeriodChart(kind, period) {
  const current = state.assetDetail;
  if (!current || !current.ticker) return;
  const targetBoxId = kind === 'price' ? 'price-chart-box' : 'div-chart-box';
  const box = document.getElementById(targetBoxId);
  if (box) box.innerHTML = '<div class="chart-empty">Carregando histórico...</div>';

  if (kind === 'price') {
    state.assetPricePeriod = period;
    document.querySelectorAll('[data-asset-price-period]').forEach(b => {
      b.classList.toggle('active', b.dataset.assetPricePeriod === period);
    });
  } else {
    state.assetDivPeriod = period;
    document.querySelectorAll('[data-asset-div-period]').forEach(b => {
      b.classList.toggle('active', b.dataset.assetDivPeriod === period);
    });
  }

  try {
    const res = await apiFetch(`/api/ativos/${encodeURIComponent(current.ticker)}?periodo=${encodeURIComponent(period)}`);
    if (!res.ok) return;
    const body = await res.json();
    const ev = body.evaluation || {};
    const valuation = body.valuation || {};
    const tipoKey = body.tipoAtivo || body.assetType || '';
    const assetMoeda = resolveAssetCurrency(body, tipoKey);
    const isGlobal = assetMoeda === 'USD' || normalizeAssetClassKey(tipoKey, assetMoeda) === 'GLOBAL';
    const tetoBarsi = valuation.tetoBarsi != null
      ? Number(valuation.tetoBarsi)
      : (ev.tetoBarsi6 != null ? Number(ev.tetoBarsi6) : Number(ev.bazin6Ceiling || 0));
    const priceCeilingForChart = isGlobal
      ? 0
      : ((Number.isFinite(tetoBarsi) && tetoBarsi > 0) ? tetoBarsi : Number(ev.applicableCeiling || 0));
    const avgPriceForChart = body.inPortfolio && Number(body.averagePrice) > 0 ? Number(body.averagePrice) : 0;

    if (kind === 'price') {
      const priceHistory = body.priceHistory || body.historicoPrecos || [];
      drawPriceChart('price-chart-box', priceHistory, {
        tetoBarsi: priceCeilingForChart,
        avgPrice: avgPriceForChart,
        moeda: assetMoeda,
        period
      });
    } else {
      const dividendHistory = body.dividendHistory || body.historicoDividendos || [];
      const hintEl = document.getElementById('asset-div-hint');
      if (hintEl) {
        const isLong = ['5A', '10A', 'MAX'].includes(period);
        hintEl.textContent = isLong
          ? `${dividendHistory.length} pagamentos no período (agrupados por ano)`
          : `${dividendHistory.length} pagamentos registrados`;
      }
      drawDividendChart('div-chart-box', dividendHistory, {
        currentPrice: Number(body.currentPrice || 0),
        dy12mPct: body.dividendYield12mPct,
        moeda: assetMoeda,
        period
      });
    }
  } catch (_) {
    if (box) box.innerHTML = '<div class="chart-empty">Não foi possível carregar o período selecionado.</div>';
  }
}
