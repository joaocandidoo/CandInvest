const brl = (v) => Number(v || 0).toLocaleString('pt-BR', { style: 'currency', currency: 'BRL' });
const pct = (v) => `${Number(v || 0).toFixed(2).replace('.', ',')}%`;

let activeTickerContext = null;
let lastInteractionId = null;
let pendingPdfRedFlags = null;
const chatSessionId = (window.crypto && window.crypto.randomUUID)
  ? window.crypto.randomUUID()
  : `sess-${Date.now()}-${Math.floor(Math.random() * 100000)}`;

async function loadPortfolio() {
  const aporte = document.getElementById('aporte-input').value || 1000;
  const [summaryRes, sqlRes] = await Promise.all([
    fetch(`/api/portfolio?aporte=${encodeURIComponent(aporte)}`),
    fetch('/api/portfolio/sql-insights')
  ]);

  const data = await summaryRes.json();
  const sqlRows = await sqlRes.json();

  renderHeaderAndKpis(data);
  renderTable(data.assets);
  renderSqlAudit(sqlRows);
}

// Carrega somente os ativos da B3 que estao com veredito COMPRAR na cotacao em tempo real deste segundo
async function loadOpportunitiesNow() {
  const pill = document.getElementById('live-clock-pill');
  pill.textContent = '● Consultando cotacoes B3 agora...';

  const res = await fetch('/api/opportunities/now');
  const data = await res.json();

  pill.textContent = `● Ao vivo (${data.checkedAtDisplay}) · ${data.approvedCount} de ${data.scannedCount} aprovados`;

  const container = document.getElementById('opportunities-cards');
  if (!data.items || !data.items.length) {
    container.innerHTML = `
      <div class="card">
        <strong>Nenhum ativo em janela de compra neste segundo</strong>
        <p class="section-hint">Todos os ${data.scannedCount} ativos monitorados estao acima do teto ou bloqueados pela tese agora (${data.checkedAtDisplay}).</p>
      </div>
    `;
    return;
  }

  container.innerHTML = data.items.map(o => `
    <article class="card asset-card" data-open-ticker="${o.ticker}">
      <div class="asset-card-top">
        <div>
          <div class="asset-ticker">${o.ticker}</div>
          <div class="asset-name">${o.name} · ${o.sector}</div>
        </div>
        <span class="badge COMPRAR">COMPRAR · ${o.quoteTimeDisplay}</span>
      </div>

      <p class="asset-short-msg">${o.shortSummary}</p>

      <div>
        <div class="score-bar-track">
          <div class="score-bar-fill" style="width:${Math.max(10, o.candivestScore)}%"></div>
        </div>
        <div class="asset-card-foot">
          <span>Agora: <strong>${brl(o.livePrice)}</strong> (Teto ${brl(o.applicableCeiling)})</span>
          <span class="cta-link">Nota ${o.candivestScore}/100 →</span>
        </div>
      </div>
    </article>
  `).join('');
}

function renderHeaderAndKpis(d) {
  document.getElementById('macro-line').textContent =
    `Bazin 6% + NTN-B ${pct(d.ntnbRealRatePct)} · Selic ${pct(d.selicNominalPct)} · Acoes ${pct(d.allocationByClassPct.Acoes)} / FIIs ${pct(d.allocationByClassPct.FIIs)}`;

  document.getElementById('alerts-box').innerHTML = d.concentrationAlerts.length
    ? `<div class="alert-banner"><strong>Atencao na alocacao:</strong> ${d.concentrationAlerts.join(' · ')}</div>`
    : '';

  const kpis = [
    { label: 'Patrimonio Atual', value: brl(d.totalCurrentValue), sub: `Investido: ${brl(d.totalInvested)}` },
    { label: 'Resultado Acumulado', value: `${brl(d.totalProfitLoss)} (${pct(d.totalProfitLossPct)})`, sub: `Real vs IPCA (Fisher): ${pct(d.realReturnVsIpcaPct)}` },
    { label: 'Renda Passiva Estimada', value: `${brl(d.estimatedMonthlyIncome)}/mes`, sub: `${brl(d.estimatedAnnualIncome)}/ano · DY ${pct(d.portfolioDividendYieldPct)}` },
    { label: 'Diversificacao', value: `${d.effectiveAssetCount} ativos efetivos`, sub: `HHI ${d.hhiConcentration} · Aporte: ${brl(d.plannedContribution)}` }
  ];

  document.getElementById('kpis').innerHTML = kpis.map(k => `
    <div class="card">
      <div class="kpi-label">${k.label}</div>
      <div class="kpi-value">${k.value}</div>
      <div class="kpi-sub">${k.sub}</div>
    </div>
  `).join('');
}

function renderTable(assets) {
  document.getElementById('portfolio-body').innerHTML = assets.map(a => {
    const ev = a.evaluation;
    const isFii = a.assetType.startsWith('FII');
    const marginOrSpread = isFii
      ? `P/VP ${ev.pvpRatio}x · ${ev.spreadOverNtnbPp >= 0 ? '+' : ''}${ev.spreadOverNtnbPp} p.p.`
      : `${ev.safetyMarginPct >= 0 ? '+' : ''}${ev.safetyMarginPct}%`;

    return `
      <tr class="clickable-row" data-open-ticker="${a.ticker}">
        <td><strong>${a.ticker}</strong><div class="cell-sub">${a.sector}</div></td>
        <td>${a.assetType.replace('_', ' ')}</td>
        <td class="num">${a.quantity}</td>
        <td class="num">${brl(a.averagePrice)}</td>
        <td class="num">${brl(a.currentPrice)}</td>
        <td class="num">${brl(ev.applicableCeiling)}</td>
        <td class="num">${marginOrSpread}</td>
        <td class="num"><strong>${ev.candivestScore}</strong></td>
        <td><span class="badge ${ev.verdict}">${ev.verdict}</span></td>
        <td class="num"><strong>${brl(a.suggestedContribution)}</strong></td>
      </tr>
    `;
  }).join('');
}

function renderSqlAudit(rows) {
  document.getElementById('sql-body').innerHTML = rows.map(r => `
    <tr>
      <td><strong>${r.ticker}</strong></td>
      <td>${r.asset_type}</td>
      <td class="num">${r.lancamentos}</td>
      <td class="num">${brl(r.total_comprado)}</td>
      <td class="num">${brl(r.proventos_recebidos)}</td>
      <td class="num">${brl(r.total_taxas)}</td>
    </tr>
  `).join('');
}

async function openAssetDetail(rawTicker) {
  const ticker = (rawTicker || '').trim().toUpperCase();
  if (!ticker) return;

  const toast = document.getElementById('status-toast');
  toast.textContent = `Consultando ${ticker} e aplicando as regras da tese...`;

  const res = await fetch(`/api/assets/${encodeURIComponent(ticker)}`);
  const body = await res.json();

  if (!res.ok) {
    toast.textContent = body.message || `Nao foi possivel carregar ${ticker}.`;
    return;
  }

  toast.textContent = '';
  document.getElementById('home-view').classList.add('hidden');
  document.getElementById('asset-view').classList.remove('hidden');

  document.getElementById('asset-origin-pill').textContent = body.inPortfolio
    ? `Na sua carteira (${body.quantity} cotas · PM ${brl(body.averagePrice)})`
    : 'Pesquisa B3 ao vivo (fora da carteira)';

  renderAssetDetailContent(body);
  setAiFocus(body.ticker);
  window.scrollTo({ top: 0, behavior: 'smooth' });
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
        <h2>Auditoria Qualitativa de Red Flags (${rf.model})</h2>
        <span class="section-hint">Doc: ${rf.sourceDocument} · Estudo tecnico calibrado (nao e recomendacao)</span>
      </div>
      <div class="redflags-row">
        ${items.map(it => `
          <div class="redflag-tile ${it.triggered ? 'triggered' : ''}">
            <div>${it.label}</div>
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
  const ev = a.evaluation;
  const isFii = a.assetType.startsWith('FII');

  const specs = isFii ? [
    { label: 'Cotacao Atual', val: brl(a.currentPrice) },
    { label: 'Teto Aplicavel (Tese)', val: brl(ev.applicableCeiling) },
    { label: 'P/VP Atual', val: `${ev.pvpRatio}x` },
    { label: 'Spread vs NTN-B', val: `${ev.spreadOverNtnbPp >= 0 ? '+' : ''}${ev.spreadOverNtnbPp} p.p.` },
    { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
    { label: 'Liquidez Diaria', val: brl(a.dailyLiquidity) },
    { label: 'Vacancia', val: pct(a.vacancyRatePct) },
    { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posicao Atual', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
  ] : [
    { label: 'Cotacao Atual', val: brl(a.currentPrice) },
    { label: 'Teto Conservador', val: brl(ev.applicableCeiling) },
    { label: 'Teto Bazin 6%', val: brl(ev.bazin6Ceiling) },
    { label: 'Teto Ref. NTN-B', val: brl(ev.ntnbCeiling) },
    { label: 'Numero de Graham', val: ev.grahamNumber > 0 ? brl(ev.grahamNumber) : 'N/D' },
    { label: 'Margem de Seguranca', val: `${ev.safetyMarginPct >= 0 ? '+' : ''}${ev.safetyMarginPct}%` },
    { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
    { label: 'ROE / Div.EBITDA', val: a.roePct > 0 ? `${pct(a.roePct)} · ${a.netDebtToEbitda}x` : 'Consulta ao vivo' }
  ];

  const rulesHtml = ev.rules.map(r => `
    <div class="card card-compact">
      <div class="rule-card-top">
        <strong>${r.pillar}</strong>
        <span class="badge ${r.status}">${r.status} · ${r.score}/100</span>
      </div>
      <div class="rule-concept">${r.concept} (${r.measuredValue})</div>
      <p class="rule-text">${r.explanation}</p>
    </div>
  `).join('');

  document.getElementById('asset-detail-content').innerHTML = `
    <div class="card">
      <div class="detail-hero">
        <div>
          <div class="detail-title-row">
            <h2 class="detail-ticker">${a.ticker}</h2>
            <span class="badge ${ev.verdict}">${ev.verdict} · Nota ${ev.candivestScore}/100</span>
          </div>
          <div class="detail-subtitle">${a.name} · ${a.sector}</div>
        </div>
        <div class="detail-price-box">
          <div class="detail-price">${brl(a.currentPrice)}</div>
          <div class="cell-sub">Fonte cotacao: ${a.quoteProvider}</div>
        </div>
      </div>

      <div class="decision-callout ${ev.verdict}">${ev.decisionMessage}</div>

      <div class="specs-grid">
        ${specs.map(s => `<div class="spec-tile"><span>${s.label}</span><strong>${s.val}</strong></div>`).join('')}
      </div>
    </div>

    ${renderRedFlagsHtml(a.qualitativeRedFlags)}

    <div class="charts-grid">
      <div class="card">
        <div class="section-head chart-head">
          <h2 class="chart-title">Historico de Precos (12 meses)</h2>
          <span class="section-hint">Linha tracejada = Teto (${brl(ev.applicableCeiling)})</span>
        </div>
        <div class="chart-container" id="price-chart-box"></div>
      </div>

      <div class="card">
        <div class="section-head chart-head">
          <h2 class="chart-title">Historico de Dividendos / Proventos</h2>
          <span class="section-hint">${a.dividendHistory.length} pagamentos registrados</span>
        </div>
        <div class="chart-container" id="div-chart-box"></div>
      </div>
    </div>

    <div class="section-block">
      <div class="section-head">
        <h2>Regras da Tese Candivest Aplicadas em ${a.ticker}</h2>
        <span class="section-hint">Fonte fundamentalista: ${a.fundamentalSource}</span>
      </div>
      <div class="rules-grid">${rulesHtml}</div>
    </div>

    <div class="charts-grid">
      <div class="card">
        <strong class="catalyst-title">Catalisadores &amp; Pontos Fortes</strong>
        <p class="rule-text">${a.catalysts}</p>
      </div>
      <div class="card">
        <strong class="risk-title">Riscos &amp; Pontos de Atencao</strong>
        <p class="rule-text">${a.risks}</p>
      </div>
    </div>
  `;

  drawPriceChart('price-chart-box', a.priceHistory, Number(ev.applicableCeiling || 0));
  drawDividendChart('div-chart-box', a.dividendHistory);
}

function drawPriceChart(containerId, points, ceiling) {
  const box = document.getElementById(containerId);
  if (!points || !points.length) {
    box.innerHTML = '<div class="chart-empty">Sem historico de precos disponivel.</div>';
    return;
  }

  const w = 520, h = 210, padL = 48, padR = 16, padT = 18, padB = 28;
  const vals = points.map(p => Number(p.price));
  const allVals = ceiling > 0 && ceiling < Math.max(...vals) * 2.2 ? [...vals, ceiling] : vals;
  const minV = Math.min(...allVals) * 0.95;
  const maxV = Math.max(...allVals) * 1.05 || 1;

  const xOf = (i) => padL + (i / Math.max(1, points.length - 1)) * (w - padL - padR);
  const yOf = (v) => padT + (1 - (v - minV) / Math.max(0.01, maxV - minV)) * (h - padT - padB);

  const coords = points.map((p, i) => ({ x: xOf(i), y: yOf(Number(p.price)), date: p.date, val: Number(p.price) }));
  const linePath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const areaPath = `${linePath} L${coords[coords.length - 1].x.toFixed(1)},${h - padB} L${coords[0].x.toFixed(1)},${h - padB} Z`;

  const ceilingLine = (ceiling > 0 && ceiling >= minV && ceiling <= maxV)
    ? `<line x1="${padL}" y1="${yOf(ceiling).toFixed(1)}" x2="${w - padR}" y2="${yOf(ceiling).toFixed(1)}" stroke="#34d399" stroke-dasharray="5,4" stroke-width="1.4" opacity="0.8"/>`
    : '';

  const circles = coords.map((c, i) =>
    `<circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="4.5" fill="#38bdf8" stroke="#080d1a" stroke-width="2" data-idx="${i}"/>`
  ).join('');

  const xLabels = coords.filter((_, i) => i === 0 || i === Math.floor(coords.length / 2) || i === coords.length - 1)
    .map(c => `<text x="${c.x.toFixed(1)}" y="${h - 8}" fill="#94a3b8" font-size="11" text-anchor="middle">${c.date}</text>`)
    .join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
      <defs>
        <linearGradient id="priceGrad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#38bdf8" stop-opacity="0.34"/>
          <stop offset="100%" stop-color="#38bdf8" stop-opacity="0.0"/>
        </linearGradient>
      </defs>
      <text x="${padL - 6}" y="${padT + 6}" fill="#94a3b8" font-size="10.5" text-anchor="end">${brl(maxV)}</text>
      <text x="${padL - 6}" y="${h - padB}" fill="#94a3b8" font-size="10.5" text-anchor="end">${brl(minV)}</text>
      ${ceilingLine}
      <path d="${areaPath}" fill="url(#priceGrad)"/>
      <path d="${linePath}" fill="none" stroke="#38bdf8" stroke-width="2.4" stroke-linecap="round"/>
      ${circles}
      ${xLabels}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, coords, (c) => `${c.date}: ${brl(c.val)}`);
}

function drawDividendChart(containerId, divs) {
  const box = document.getElementById(containerId);
  if (!divs || !divs.length) {
    box.innerHTML = '<div class="chart-empty">Nenhum provento registrado nos ultimos 12 meses.</div>';
    return;
  }

  const w = 520, h = 210, padL = 46, padR = 16, padT = 18, padB = 28;
  const maxV = Math.max(...divs.map(d => Number(d.amount))) * 1.15 || 1;
  const slot = (w - padL - padR) / divs.length;
  const barW = Math.min(34, Math.max(10, slot * 0.62));

  const bars = divs.map((d, i) => {
    const val = Number(d.amount);
    const bh = Math.max(4, (val / maxV) * (h - padT - padB));
    const x = padL + i * slot + (slot - barW) / 2;
    const y = h - padB - bh;
    return { x, y, barW, bh, date: d.date, val };
  });

  const rects = bars.map((b, i) =>
    `<rect x="${b.x.toFixed(1)}" y="${b.y.toFixed(1)}" width="${b.barW.toFixed(1)}" height="${b.bh.toFixed(1)}" rx="4" fill="#34d399" opacity="0.88" data-idx="${i}"/>`
  ).join('');

  const xLabels = bars.filter((_, i) => i === 0 || i === bars.length - 1 || (bars.length > 4 && i === Math.floor(bars.length / 2)))
    .map(b => `<text x="${(b.x + b.barW / 2).toFixed(1)}" y="${h - 8}" fill="#94a3b8" font-size="10.5" text-anchor="middle">${b.date.slice(3)}</text>`)
    .join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
      <text x="${padL - 6}" y="${padT + 6}" fill="#94a3b8" font-size="10.5" text-anchor="end">R$ ${maxV.toFixed(2).replace('.', ',')}</text>
      <text x="${padL - 6}" y="${h - padB}" fill="#94a3b8" font-size="10.5" text-anchor="end">R$ 0,00</text>
      ${rects}
      ${xLabels}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, bars, (b) => `${b.date}: R$ ${b.val.toFixed(4).replace('.', ',')}/cota`);
}

function attachChartTooltip(box, tipId, items, formatter) {
  const tip = document.getElementById(tipId);
  box.querySelectorAll('[data-idx]').forEach(el => {
    el.addEventListener('mouseenter', (ev) => {
      const item = items[Number(el.dataset.idx)];
      tip.textContent = formatter(item);
      tip.style.opacity = '1';
      const rect = box.getBoundingClientRect();
      const left = Math.min(rect.width - 150, Math.max(8, ev.clientX - rect.left - 45));
      tip.style.left = `${left}px`;
      tip.style.top = '8px';
    });
    el.addEventListener('mouseleave', () => { tip.style.opacity = '0'; });
  });
}

// Parecer Executivo da Carteira (POST /api/portfolio/ai-explain)
async function generatePortfolioExplain() {
  const panel = document.getElementById('ai-explain-box');
  const bodyEl = document.getElementById('ai-explain-body');
  const metaEl = document.getElementById('ai-explain-meta');

  panel.classList.remove('hidden');
  bodyEl.textContent = 'Gerando parecer executivo da carteira...';
  metaEl.textContent = '';

  const res = await fetch('/api/portfolio/ai-explain', { method: 'POST' });
  const data = await res.json();

  metaEl.textContent = `Motor: ${data.engineMode}${data.cached ? ' · Cache SQLite' : ''}`;
  bodyEl.innerHTML = formatSimpleMarkdown(data.report);
}

// Extracao Estruturada de PDF + Red Flags Calibradas (POST /api/fundamentals/extract-pdf)
async function uploadPdfForReview(file) {
  if (!file) return;
  const toast = document.getElementById('status-toast');
  toast.textContent = `Extraindo fundamentos e auditando Red Flags de '${file.name}'...`;

  const form = new FormData();
  form.append('file', file);

  const res = await fetch('/api/fundamentals/extract-pdf', { method: 'POST', body: form });
  const data = await res.json();

  if (!res.ok) {
    toast.textContent = data.message || 'Erro ao processar PDF.';
    return;
  }

  toast.textContent = '';
  pendingPdfRedFlags = data.redFlags;

  const panel = document.getElementById('pdf-review-panel');
  panel.classList.remove('hidden');
  document.getElementById('pdf-engine-badge').textContent =
    `Motor: ${data.engineMode}${data.cached ? ' (cache SQLite)' : ''}`;
  document.getElementById('pdf-disclaimer').textContent = data.disclaimer;

  const rfItems = [
    data.redFlags.creditOrTenantRisk,
    data.redFlags.regulatoryOrProvisionRisk,
    data.redFlags.dilutionOrNonRecurringDy
  ];
  document.getElementById('pdf-redflags-preview').innerHTML = rfItems.map(it => `
    <div class="redflag-tile ${it.triggered ? 'triggered' : ''}">
      <div>${it.label}</div>
      <div class="redflag-prob">
        noul: ${(it.noulProbability * 100).toFixed(1)}% · Conf: ${(it.confidence * 100).toFixed(0)}%
        <span class="badge ${it.triggered ? 'BLOQUEADO' : 'APROVADO'}">${it.triggered ? 'RED FLAG' : 'LIMPO'}</span>
      </div>
    </div>
  `).join('');

  const f = document.getElementById('pdf-confirm-form');
  const e = data.extracted;
  f.elements.ticker.value = e.ticker || '';
  f.elements.name.value = e.name || '';
  f.elements.assetClass.value = e.assetClass || 'ACAO';
  f.elements.sector.value = e.sector || '';
  f.elements.currentPrice.value = e.currentPrice || 0;
  f.elements.bookValuePerShare.value = e.bookValuePerShare || 0;
  f.elements.pvp.value = e.pvp || 0;
  f.elements.dividendYield12m.value = e.dividendYield12m || 0;
  f.elements.dailyLiquidity.value = e.dailyLiquidity || 0;
  f.elements.vacancyRate.value = e.vacancyRate || 0;
  f.elements.largestTenantShare.value = e.largestTenantShare || 0;
  f.elements.netDebtToEbitda.value = e.netDebtToEbitda || 0;
  f.elements.roe.value = e.roe || 0;
  f.elements.payoutRatio.value = e.payoutRatio || 0;
  f.elements.summary.value = e.summary || '';
}

async function confirmPdfFundamentals(ev) {
  ev.preventDefault();
  const f = ev.target;
  const extracted = {
    ticker: f.elements.ticker.value,
    name: f.elements.name.value,
    assetClass: f.elements.assetClass.value,
    sector: f.elements.sector.value,
    currentPrice: Number(f.elements.currentPrice.value || 0),
    bookValuePerShare: Number(f.elements.bookValuePerShare.value || 0),
    pvp: Number(f.elements.pvp.value || 0),
    dividendYield12m: Number(f.elements.dividendYield12m.value || 0),
    dailyLiquidity: Number(f.elements.dailyLiquidity.value || 0),
    vacancyRate: Number(f.elements.vacancyRate.value || 0),
    largestTenantShare: Number(f.elements.largestTenantShare.value || 0),
    netDebtToEbitda: Number(f.elements.netDebtToEbitda.value || 0),
    roe: Number(f.elements.roe.value || 0),
    payoutRatio: Number(f.elements.payoutRatio.value || 0),
    summary: f.elements.summary.value
  };

  const res = await fetch('/api/fundamentals/confirm', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ extracted, redFlags: pendingPdfRedFlags })
  });
  const body = await res.json();
  document.getElementById('status-toast').textContent = body.message;

  if (res.ok) {
    document.getElementById('pdf-review-panel').classList.add('hidden');
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
    openAssetDetail(body.ticker);
  }
}

// Chat conversacional livre acoplado (POST /api/portfolio/ai-chat com Function Calling)
function setAiFocus(ticker) {
  activeTickerContext = ticker;
  document.getElementById('ai-context-badge').textContent = ticker ? `Foco: ${ticker}` : 'Foco: Carteira';
}

function formatSimpleMarkdown(text) {
  return String(text || '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/\*(.+?)\*/g, '<em>$1</em>');
}

async function loadAiStatus() {
  const res = await fetch('/api/portfolio/ai-status');
  if (!res.ok) return;
  const st = await res.json();
  applyAiStatusBadge(st);
}

function applyAiStatusBadge(st) {
  const btn = document.getElementById('btn-toggle-ai-cfg');
  const sel = document.getElementById('ai-model-select');
  if (sel && st.activeModel) {
    sel.value = st.activeModel;
  }
  if (st.geminiConnected) {
    btn.textContent = `✦ ${st.activeModel}`;
    btn.classList.add('connected');
  } else {
    btn.textContent = '⚙ Ativar Gemini';
    btn.classList.remove('connected');
  }
}

async function saveAiConfig(ev) {
  ev.preventDefault();
  const apiKey = document.getElementById('ai-key-input').value.trim();
  const model = document.getElementById('ai-model-select').value;
  const res = await fetch('/api/portfolio/ai-config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ apiKey, model, clearKey: false })
  });
  const st = await res.json();
  document.getElementById('ai-key-input').value = '';
  document.getElementById('ai-config-drawer').classList.add('hidden');
  lastInteractionId = null;
  applyAiStatusBadge(st);

  const messages = document.getElementById('ai-messages');
  const statusMsg = st.geminiConnected
    ? `Chave conectada! Agora estou rodando com **${st.activeModel}** acoplado aos calculos Java da sua tese.`
    : `Modelo atualizado para **${st.activeModel}** (modo conversacional local ativo).`;
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-ai">${formatSimpleMarkdown(statusMsg)}</div>`);
  messages.scrollTop = messages.scrollHeight;
}

async function clearAiKeyToLocal() {
  const model = document.getElementById('ai-model-select').value;
  const res = await fetch('/api/portfolio/ai-config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ apiKey: '', model, clearKey: true })
  });
  const st = await res.json();
  document.getElementById('ai-key-input').value = '';
  document.getElementById('ai-config-drawer').classList.add('hidden');
  lastInteractionId = null;
  applyAiStatusBadge(st);
}

async function sendAiQuestion() {
  const input = document.getElementById('ai-input');
  const question = (input.value || '').trim();
  if (!question) return;
  input.value = '';

  const messages = document.getElementById('ai-messages');
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-user">${formatSimpleMarkdown(question)}</div>`);
  const loadingId = `ai-load-${Date.now()}`;
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-ai" id="${loadingId}">Analisando pela sua tese...</div>`);
  messages.scrollTop = messages.scrollHeight;

  const res = await fetch('/api/portfolio/ai-chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      question,
      ticker: activeTickerContext,
      previousInteractionId: lastInteractionId,
      sessionId: chatSessionId
    })
  });
  const body = await res.json();
  if (body.interactionId) {
    lastInteractionId = body.interactionId;
  }

  const toolsBadge = body.toolsUsed && body.toolsUsed.length ? ` · Tools: ${body.toolsUsed.join(', ')}` : '';
  const loadEl = document.getElementById(loadingId);
  if (loadEl) {
    loadEl.innerHTML = `${formatSimpleMarkdown(body.answer)}<div class="msg-meta">${body.engineMode} · ${body.contextTicker}${toolsBadge}</div>`;
  }
  messages.scrollTop = messages.scrollHeight;
}

async function uploadCsv(file) {
  if (!file) return;
  const toast = document.getElementById('status-toast');
  const form = new FormData();
  form.append('file', file);

  const res = await fetch('/api/portfolio/import-csv', { method: 'POST', body: form });
  const body = await res.json();
  toast.textContent = body.message;
  if (res.ok) {
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
  }
}

document.addEventListener('click', (e) => {
  const openEl = e.target.closest('[data-open-ticker]');
  if (openEl) {
    openAssetDetail(openEl.dataset.openTicker);
    return;
  }
  const tickerChip = e.target.closest('[data-ticker]');
  if (tickerChip) {
    document.getElementById('search-input').value = tickerChip.dataset.ticker;
    openAssetDetail(tickerChip.dataset.ticker);
  }
});

document.getElementById('brand-home').addEventListener('click', showHomeView);
document.getElementById('btn-back-home').addEventListener('click', showHomeView);
document.getElementById('btn-refresh').addEventListener('click', loadPortfolio);
document.getElementById('btn-refresh-now').addEventListener('click', loadOpportunitiesNow);
document.getElementById('btn-explain').addEventListener('click', generatePortfolioExplain);
document.getElementById('btn-close-explain').addEventListener('click', () => {
  document.getElementById('ai-explain-box').classList.add('hidden');
});
document.getElementById('btn-cancel-pdf').addEventListener('click', () => {
  document.getElementById('pdf-review-panel').classList.add('hidden');
});
document.getElementById('pdf-confirm-form').addEventListener('submit', confirmPdfFundamentals);
document.getElementById('pdf-file').addEventListener('change', (e) => uploadPdfForReview(e.target.files[0]));
document.getElementById('csv-file').addEventListener('change', (e) => uploadCsv(e.target.files[0]));

document.getElementById('search-form').addEventListener('submit', (e) => {
  e.preventDefault();
  openAssetDetail(document.getElementById('search-input').value);
});

document.getElementById('ai-form').addEventListener('submit', (e) => {
  e.preventDefault();
  sendAiQuestion();
});

document.getElementById('btn-toggle-ai-cfg').addEventListener('click', () => {
  document.getElementById('ai-config-drawer').classList.toggle('hidden');
});
document.getElementById('ai-config-form').addEventListener('submit', saveAiConfig);
document.getElementById('btn-clear-ai-key').addEventListener('click', clearAiKeyToLocal);

loadPortfolio();
loadOpportunitiesNow();
loadAiStatus();
setInterval(loadOpportunitiesNow, 60000);
