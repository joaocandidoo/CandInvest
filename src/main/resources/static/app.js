/* ==========================================================================
   CandInvest — Frontend Modular (Auth, Mascara BRL, Abas, Importacao & Ze IA)
   ========================================================================== */

const brl = (v) => Number(v || 0).toLocaleString('pt-BR', { style: 'currency', currency: 'BRL' });
const pct = (v) => `${Number(v || 0).toFixed(2).replace('.', ',')}%`;

const state = {
  user: null,
  activeTab: 'overview',
  portfolioFilter: 'ALL',
  aporteCents: 100000, // R$ 1.000,00
  aporteFilters: {
    tiposAtivo: ['TODOS'],
    qtdOpcoes: 5,
    ordenarPor: 'SCORE',
    apenasComprar: true,
    incluirForaDaCarteira: true
  },
  aporteData: null,
  portfolioData: null,
  opportunitiesData: null,
  oppItemsByTicker: {},
  oppSearchDebounce: null,
  oppFilters: {
    busca: '',
    tiposAtivo: ['TODOS'],
    vereditos: ['TODOS'],
    setor: '',
    ordenarPor: 'SCORE',
    limite: 20,
    pagina: 1
  },
  activeTickerContext: null,
  lastInteractionId: null,
  pendingPdfRedFlags: null,
  pendingImportPreview: null,
  opportunitiesTimer: null,
  chatSessionId: newSessionId()
};

function resolveVerdict(obj, fallbackEval) {
  const candidates = [obj?.status, obj?.verdict, fallbackEval?.status, fallbackEval?.verdict]
    .filter(Boolean)
    .map(v => String(v).trim().toUpperCase());
  if (candidates.includes('INCONCLUSIVO')) return 'INCONCLUSIVO';
  return candidates[0] || 'AGUARDAR';
}

function getCamposFaltantes(obj, fallbackEval) {
  const raw = obj?.camposFaltantes ?? fallbackEval?.camposFaltantes ?? [];
  return Array.isArray(raw) ? raw.filter(Boolean).map(String) : [];
}

function formatTipoAtivoLabel(tipo) {
  const map = {
    ACAO: 'Ação',
    FII: 'FII',
    FII_TIJOLO: 'FII Tijolo',
    FII_PAPEL: 'FII Papel',
    ETF: 'ETF',
    BDR: 'BDR',
    TESOURO_SELIC: 'Tesouro / Selic',
    RENDA_FIXA: 'Renda Fixa',
    FUNDO: 'Fundo'
  };
  const key = String(tipo || '').toUpperCase();
  return map[key] || key.replace(/_/g, ' ') || 'Ativo';
}

function isFixedIncomeType(tipo) {
  const key = String(tipo || '').toUpperCase();
  return key === 'TESOURO_SELIC' || key === 'RENDA_FIXA' || key === 'FUNDO';
}

function formatSyncedTime(iso) {
  if (!iso) return 'agora';
  const dt = new Date(iso);
  if (Number.isNaN(dt.getTime())) return String(iso);
  return dt.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

function newSessionId() {
  return (window.crypto && window.crypto.randomUUID)
    ? window.crypto.randomUUID()
    : `sess-${Date.now()}-${Math.floor(Math.random() * 100000)}`;
}

/* ==========================================================================
   1. Mascara Automatica de Moeda Brasileira (R$) Reutilizavel
   ========================================================================== */

function formatCentsToBrlNumber(cents) {
  const safe = Math.max(0, Math.round(Number(cents || 0)));
  return (safe / 100).toLocaleString('pt-BR', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2
  });
}

function parseDigitsToCents(raw) {
  const digits = String(raw || '').replace(/\D/g, '');
  if (!digits) return 0;
  return parseInt(digits.slice(0, 12), 10) || 0;
}

function bindBrlCurrencyMask(inputEl, initialCents, onChangeCents) {
  inputEl.dataset.cents = String(initialCents);
  inputEl.value = formatCentsToBrlNumber(initialCents);

  inputEl.addEventListener('input', () => {
    const cents = parseDigitsToCents(inputEl.value);
    inputEl.dataset.cents = String(cents);
    inputEl.value = formatCentsToBrlNumber(cents);
    if (onChangeCents) onChangeCents(cents);
  });

  inputEl.addEventListener('focus', () => {
    requestAnimationFrame(() => {
      const len = inputEl.value.length;
      inputEl.setSelectionRange(len, len);
    });
  });
}

function setMaskedCents(inputEl, cents) {
  inputEl.dataset.cents = String(cents);
  inputEl.value = formatCentsToBrlNumber(cents);
}

function getMaskedDecimalValue(inputEl) {
  const cents = Number(inputEl.dataset.cents || parseDigitsToCents(inputEl.value));
  return Number((cents / 100).toFixed(2));
}

/* ==========================================================================
   2. Cliente HTTP Autenticado & Gestao de Sessao (Login / Cadastro / Logout)
   ========================================================================== */

async function apiFetch(url, options = {}) {
  const res = await fetch(url, { credentials: 'same-origin', ...options });
  if (res.status === 401 && !url.startsWith('/api/auth/')) {
    enterUnauthenticatedState();
    throw new Error('NAO_AUTENTICADO');
  }
  return res;
}

async function initAuthSession() {
  try {
    const res = await fetch('/api/auth/me', { credentials: 'same-origin' });
    const data = await res.json();
    if (data.authenticated && data.user) {
      enterAuthenticatedState(data.user);
    } else {
      enterUnauthenticatedState();
    }
  } catch (_) {
    enterUnauthenticatedState();
  }
}

function enterUnauthenticatedState() {
  state.user = null;
  state.portfolioData = null;
  if (state.opportunitiesTimer) {
    clearInterval(state.opportunitiesTimer);
    state.opportunitiesTimer = null;
  }
  document.getElementById('app-shell').classList.add('hidden');
  document.getElementById('auth-shell').classList.remove('hidden');
}

function enterAuthenticatedState(user) {
  state.user = user;
  state.lastInteractionId = null;
  state.chatSessionId = newSessionId();

  document.getElementById('auth-shell').classList.add('hidden');
  document.getElementById('app-shell').classList.remove('hidden');

  const initials = (user.name || user.login || 'CI')
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map(p => p[0]?.toUpperCase() || '')
    .join('') || 'CI';

  document.getElementById('user-avatar-initials').textContent = initials;
  document.getElementById('user-display-name').textContent = user.name || user.login;

  resetZeIaWelcome(user.name);
  showHomeView();
  switchMainTab('overview');

  loadPortfolio();
  loadOpportunitiesNow();
  loadAiStatus();

  if (state.opportunitiesTimer) clearInterval(state.opportunitiesTimer);
  state.opportunitiesTimer = setInterval(loadOpportunitiesNow, 60000);
}

function switchAuthMode(mode) {
  const isLogin = mode === 'login';
  document.getElementById('tab-btn-login').classList.toggle('active', isLogin);
  document.getElementById('tab-btn-register').classList.toggle('active', !isLogin);
  document.getElementById('login-form').classList.toggle('hidden', !isLogin);
  document.getElementById('register-form').classList.toggle('hidden', isLogin);
  hideAuthFeedback();
}

function showAuthFeedback(msg) {
  const el = document.getElementById('auth-feedback');
  el.textContent = msg;
  el.classList.remove('hidden');
}

function hideAuthFeedback() {
  const el = document.getElementById('auth-feedback');
  el.textContent = '';
  el.classList.add('hidden');
}

async function handleLoginSubmit(ev) {
  ev.preventDefault();
  hideAuthFeedback();
  const login = document.getElementById('login-identifier').value.trim();
  const password = document.getElementById('login-password').value;

  const res = await fetch('/api/auth/login', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'same-origin',
    body: JSON.stringify({ login, password })
  });
  const body = await res.json();
  if (!res.ok) {
    showAuthFeedback(body.message || 'Falha ao autenticar.');
    return;
  }
  document.getElementById('login-password').value = '';
  enterAuthenticatedState(body.user);
}

async function handleRegisterSubmit(ev) {
  ev.preventDefault();
  hideAuthFeedback();
  const name = document.getElementById('reg-name').value.trim();
  const login = document.getElementById('reg-login').value.trim();
  const password = document.getElementById('reg-password').value;
  const confirm = document.getElementById('reg-confirm').value;

  if (password !== confirm) {
    showAuthFeedback('As senhas digitadas nao conferem.');
    return;
  }

  const res = await fetch('/api/auth/register', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'same-origin',
    body: JSON.stringify({ name, login, password })
  });
  const body = await res.json();
  if (!res.ok) {
    showAuthFeedback(body.message || 'Nao foi possivel criar sua conta.');
    return;
  }
  document.getElementById('register-form').reset();
  enterAuthenticatedState(body.user);
  showToast(`Bem-vindo, ${body.user.name}! Sua carteira privada foi criada.`);
}

async function handleLogout() {
  await fetch('/api/auth/logout', { method: 'POST', credentials: 'same-origin' });
  enterUnauthenticatedState();
}

/* ==========================================================================
   3. Navegacao em Abas & Notificacoes Discretas
   ========================================================================== */

function switchMainTab(tabName) {
  state.activeTab = tabName;
  document.querySelectorAll('[data-nav-tab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.navTab === tabName);
  });
  ['overview', 'opportunities', 'portfolio', 'audit'].forEach(id => {
    const pane = document.getElementById(`tab-${id}`);
    if (pane) pane.classList.toggle('hidden', id !== tabName);
  });
}

function showToast(msg) {
  const toast = document.getElementById('status-toast');
  toast.textContent = msg || '';
}

/* ==========================================================================
   4. Carteira, KPIs, Resumo de Alocacao, Simulador em R$ e Auditoria SQL
   ========================================================================== */

async function loadPortfolio() {
  try {
    const aporteVal = Math.max(0, state.aporteCents / 100).toFixed(2);
    const [summaryRes, sqlRes] = await Promise.all([
      apiFetch(`/api/portfolio?aporte=${encodeURIComponent(aporteVal)}`),
      apiFetch('/api/portfolio/sql-insights')
    ]);

    const data = await summaryRes.json();
    const sqlRows = await sqlRes.json();
    state.portfolioData = data;

    document.getElementById('tab-port-count').textContent = String(data.assets.length);
    document.getElementById('portfolio-aporte-hint').textContent =
      `Rateio inteligente calculado para aporte de ${brl(data.plannedContribution)}`;

    renderHeaderAndKpis(data);
    renderAllocationAndAportePreview(data);
    renderPortfolioTable();
    renderSqlAudit(sqlRows);
    loadAporteSugestao();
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
  if (!previewBox) return;

  const valor = Math.max(0, state.aporteCents / 100).toFixed(2);
  const f = state.aporteFilters;
  const tiposParam = (!f.tiposAtivo.length || f.tiposAtivo.includes('TODOS'))
    ? 'TODOS'
    : f.tiposAtivo.join(',');

  const params = new URLSearchParams({
    valor,
    tiposAtivo: tiposParam,
    qtdOpcoes: String(f.qtdOpcoes),
    ordenarPor: f.ordenarPor,
    apenasComprar: String(f.apenasComprar),
    incluirForaDaCarteira: String(f.incluirForaDaCarteira)
  });

  try {
    const res = await apiFetch(`/api/aporte/sugestao?${params.toString()}`);
    const data = await res.json();
    if (!res.ok) {
      if (avisoEl) {
        avisoEl.textContent = data.message || 'Nao foi possivel calcular sugestoes de aporte.';
        avisoEl.classList.remove('hidden');
      }
      return;
    }

    state.aporteData = data;
    renderAporteSugestao(data);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO' && metaEl) {
      metaEl.classList.add('hidden');
    }
  }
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

  const sugestoes = (Array.isArray(data.sugestoes) ? data.sugestoes : [])
    .filter(item => Number(item.valorSugerido) > 0);

  if (metaEl) {
    if (data.totalElegiveis != null || data.totalDistribuido != null) {
      metaEl.innerHTML = `
        <span>Exibindo <strong>${data.totalRetornado ?? sugestoes.length}</strong> de ${data.totalElegiveis ?? sugestoes.length} elegiveis</span>
        <span>Distribuido: <strong style="color:var(--buy)">${brl(data.totalDistribuido ?? 0)}</strong> de ${brl(data.valorAporte ?? (state.aporteCents / 100))}</span>
      `;
      metaEl.classList.remove('hidden');
    } else {
      metaEl.classList.add('hidden');
    }
  }

  if (!sugestoes.length) {
    previewBox.innerHTML = `
      <div class="helper-banner" style="margin: 4px 0 0;">
        Nenhum ativo encontrado para os filtros selecionados. Ajuste as classes, desmarque <strong>Apenas selo COMPRAR</strong> ou marque <strong>Incluir ativos fora da minha carteira</strong>.
      </div>
    `;
    return;
  }

  previewBox.innerHTML = sugestoes.map(item => {
    const verdict = resolveVerdict(item);
    const missing = getCamposFaltantes(item);
    const tipoLabel = formatTipoAtivoLabel(item.tipoAtivo || item.assetType);
    const margemNum = Number(item.margemSegurancaPct);
    const margemText = Number.isFinite(margemNum)
      ? `${margemNum >= 0 ? '+' : ''}${margemNum.toFixed(2).replace('.', ',')}%`
      : 'N/D';
    const dyNum = Number(item.dyPct);
    const dyText = Number.isFinite(dyNum) ? pct(dyNum) : 'N/D';
    const scoreText = item.score != null ? `${item.score}/100` : 'N/D';
    const cotasText = item.cotasSugeridas != null ? `${item.cotasSugeridas} cotas` : 'N/D';
    const percText = item.percentualAporte != null ? pct(item.percentualAporte) : '0,00%';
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
            <strong style="color:var(--buy)">${brl(item.valorSugerido)}</strong>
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
            <span>DY (12m)</span>
            <strong>${dyText}</strong>
          </div>
          <div class="aporte-metric">
            <span>Margem Seg.</span>
            <strong>${margemText}</strong>
          </div>
          <div class="aporte-metric">
            <span>Preco Atual</span>
            <strong>${brl(item.precoAtual)}</strong>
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
  document.getElementById('macro-line').textContent =
    `Bazin 6% + NTN-B ${pct(d.ntnbRealRatePct)} · Selic ${pct(d.selicNominalPct)} · Acoes ${pct(d.allocationByClassPct.Acoes)} / FIIs ${pct(d.allocationByClassPct.FIIs)}`;

  document.getElementById('alerts-box').innerHTML = d.concentrationAlerts.length
    ? `<div class="alert-banner"><strong>Alerta de Concentracao:</strong> ${escapeHtml(d.concentrationAlerts.join(' · '))}</div>`
    : '';

  const pnlPositive = Number(d.totalProfitLoss) >= 0;
  const pnlSign = pnlPositive ? '+' : '';

  const kpis = [
    {
      label: 'Patrimonio Consolidado',
      value: brl(d.totalCurrentValue),
      cls: '',
      sub: `Custo fiscal investido: ${brl(d.totalInvested)}`
    },
    {
      label: 'Resultado Acumulado',
      value: `${pnlSign}${brl(d.totalProfitLoss)} (${pnlSign}${pct(d.totalProfitLossPct)})`,
      cls: Number(d.totalInvested) === 0 ? '' : (pnlPositive ? 'positive' : 'negative'),
      sub: `Retorno real vs IPCA (Fisher): ${pct(d.realReturnVsIpcaPct)}`
    },
    {
      label: 'Renda Passiva Estimada',
      value: `${brl(d.estimatedMonthlyIncome)}/mes`,
      cls: Number(d.estimatedMonthlyIncome) > 0 ? 'positive' : '',
      sub: `${brl(d.estimatedAnnualIncome)}/ano · DY ${pct(d.portfolioDividendYieldPct)}`
    },
    {
      label: 'Diversificacao & Risco',
      value: `${d.effectiveAssetCount} ativos efetivos`,
      cls: '',
      sub: `Indice HHI ${d.hhiConcentration} · NTN-B ${pct(d.ntnbRealRatePct)}`
    }
  ];

  document.getElementById('kpis').innerHTML = kpis.map(k => `
    <div class="card kpi-card">
      <div class="kpi-label">${k.label}</div>
      <div class="kpi-value ${k.cls}">${k.value}</div>
      <div class="kpi-sub">${k.sub}</div>
    </div>
  `).join('');
}

function renderAllocationAndAportePreview(d) {
  const allocBox = document.getElementById('allocation-summary-box');

  if (!d.assets.length) {
    allocBox.innerHTML = `
      <div class="section-head">
        <h2 class="card-title">Resumo da Alocacao</h2>
      </div>
      <p class="section-hint" style="margin-bottom: 16px;">
        Sua carteira esta pronta para receber seus primeiros investimentos. Cadastre um ativo em 1 passo ou arraste sua planilha da B3 para visualizar a distribuicao por classe e veredito da tese.
      </p>
      <div class="top-actions">
        <button type="button" class="primary-btn" data-open-add-modal="quick">+ Cadastrar Ativo em 1 Passo</button>
        <button type="button" class="ghost-btn" data-open-add-modal="import">Importar CSV / Excel</button>
      </div>
    `;
    return;
  }

  const acoesPct = Number(d.allocationByClassPct.Acoes || 0);
  const fiisPct = Number(d.allocationByClassPct.FIIs || 0);

  const counts = { COMPRAR: 0, AGUARDAR: 0, CARO: 0, EVITAR: 0 };
  d.assets.forEach(a => {
    const v = resolveVerdict(a, a.evaluation);
    counts[v] = (counts[v] || 0) + 1;
  });

  allocBox.innerHTML = `
    <div class="section-head">
      <div>
        <h2 class="card-title">Resumo da Alocacao &amp; Vereditos</h2>
        <span class="section-hint">${d.assets.length} ativos monitorados pelo ThesisEngine</span>
      </div>
      <button type="button" class="text-link-btn" data-goto-tab="portfolio">Ver Carteira Completa →</button>
    </div>

    <div class="alloc-bar-track" title="Acoes vs FIIs">
      <div class="alloc-seg-acoes" style="width:${acoesPct}%"></div>
      <div class="alloc-seg-fiis" style="width:${fiisPct}%"></div>
    </div>

    <div class="alloc-legend tabular">
      <span><i class="legend-dot acoes"></i>Acoes B3: <strong>${pct(acoesPct)}</strong></span>
      <span><i class="legend-dot fiis"></i>Fundos Imobiliarios: <strong>${pct(fiisPct)}</strong></span>
    </div>

    <div class="verdict-Grid">
      <div class="verdict-stat"><strong style="color:var(--buy)">${counts.COMPRAR}</strong><span>Comprar</span></div>
      <div class="verdict-stat"><strong style="color:var(--wait)">${counts.AGUARDAR}</strong><span>Aguardar</span></div>
      <div class="verdict-stat"><strong style="color:var(--expensive)">${counts.CARO}</strong><span>Caro</span></div>
      <div class="verdict-stat"><strong style="color:var(--avoid)">${counts.EVITAR}</strong><span>Evitar</span></div>
    </div>
  `;
}

function renderPortfolioTable() {
  const d = state.portfolioData;
  if (!d) return;

  const emptyEl = document.getElementById('portfolio-empty-state');
  const wrapEl = document.getElementById('portfolio-table-wrap');

  if (!d.assets.length) {
    emptyEl.classList.remove('hidden');
    wrapEl.classList.add('hidden');
    return;
  }

  emptyEl.classList.add('hidden');
  wrapEl.classList.remove('hidden');

  const filtered = d.assets.filter(a => {
    if (state.portfolioFilter === 'ACAO') return !a.assetType.startsWith('FII');
    if (state.portfolioFilter === 'FII') return a.assetType.startsWith('FII');
    if (state.portfolioFilter === 'COMPRAR') return a.evaluation.verdict === 'COMPRAR';
    return true;
  });

  if (!filtered.length) {
    document.getElementById('portfolio-body').innerHTML = `
      <tr>
        <td colspan="10" style="text-align:center; color:var(--muted); padding:24px;">
          Nenhum ativo corresponde ao filtro selecionado.
        </td>
      </tr>
    `;
    return;
  }

  document.getElementById('portfolio-body').innerHTML = filtered.map(a => {
    const ev = a.evaluation;
    const verdict = resolveVerdict(a, ev);
    const isFii = a.assetType.startsWith('FII');
    const marginOrSpread = isFii
      ? `P/VP ${ev.pvpRatio}x · ${ev.spreadOverNtnbPp >= 0 ? '+' : ''}${ev.spreadOverNtnbPp} p.p.`
      : `${ev.safetyMarginPct >= 0 ? '+' : ''}${ev.safetyMarginPct}%`;

    return `
      <tr class="clickable-row" data-open-ticker="${a.ticker}">
        <td><strong>${a.ticker}</strong><div class="cell-sub">${escapeHtml(a.sector)}</div></td>
        <td>${a.assetType.replace('_', ' ')}</td>
        <td class="num">${a.quantity}</td>
        <td class="num">${brl(a.averagePrice)}</td>
        <td class="num">${brl(a.currentPrice)}</td>
        <td class="num">${brl(ev.applicableCeiling)}</td>
        <td class="num">${marginOrSpread}</td>
        <td class="num"><strong>${ev.candivestScore}</strong></td>
        <td><span class="badge ${verdict}">${verdict}</span></td>
        <td class="num"><strong style="color:${Number(a.suggestedContribution) > 0 ? 'var(--buy)' : 'var(--muted)'}">${brl(a.suggestedContribution)}</strong></td>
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
  const select = document.getElementById('opp-sector-select');
  if (!select || !Array.isArray(setores)) return;
  const current = state.oppFilters.setor || '';
  const uniqueSectors = [...new Set(setores.filter(Boolean).map(String))].sort((a, b) => a.localeCompare(b, 'pt-BR'));
  const optionsHtml = ['<option value="">Todos os setores</option>']
    .concat(uniqueSectors.map(s => `<option value="${escapeHtml(s)}">${escapeHtml(s)}</option>`))
    .join('');
  select.innerHTML = optionsHtml;
  select.value = uniqueSectors.includes(current) ? current : '';
}

async function loadOpportunitiesNow() {
  if (!state.user) return;
  const pill = document.getElementById('live-clock-pill');
  const tbody = document.getElementById('opportunities-body');
  if (!tbody) return;

  const f = state.oppFilters;
  const params = new URLSearchParams();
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
        const tipoLabel = formatTipoAtivoLabel(tipoKey);
        const fixedIncome = isFixedIncomeType(tipoKey);

        let priceCellHtml = '—';
        if (fixedIncome && item.rentabilidadeAnualPct != null && Number.isFinite(Number(item.rentabilidadeAnualPct))) {
          priceCellHtml = `<strong>${pct(item.rentabilidadeAnualPct)} a.a.</strong>`;
          if (item.price != null && Number(item.price) > 0) {
            priceCellHtml += `<div class="cell-sub">${brl(item.price)}</div>`;
          }
        } else if (item.price != null && Number(item.price) > 0) {
          priceCellHtml = `<strong>${brl(item.price)}</strong>`;
        }

        const dyText = (item.dyPct != null && Number.isFinite(Number(item.dyPct)) && Number(item.dyPct) > 0)
          ? pct(item.dyPct)
          : '—';

        const hasCeiling = item.tetoAplicavel != null && Number.isFinite(Number(item.tetoAplicavel)) && Number(item.tetoAplicavel) > 0;
        const ceilingTitle = (!hasCeiling && item.motivoIndisponibilidade)
          ? ` title="${escapeHtml(item.motivoIndisponibilidade)}"`
          : '';
        const ceilingHtml = hasCeiling ? brl(item.tetoAplicavel) : `<span style="color:var(--muted)"${ceilingTitle}>—</span>`;

        let marginHtml = '<span style="color:var(--muted)">—</span>';
        if (item.margemSegurancaPct != null && Number.isFinite(Number(item.margemSegurancaPct))) {
          const m = Number(item.margemSegurancaPct);
          const color = m >= 0 ? 'var(--buy)' : 'var(--avoid)';
          marginHtml = `<span style="color:${color}; font-weight:600">${m >= 0 ? '+' : ''}${m.toFixed(2).replace('.', ',')}%</span>`;
        } else if (item.spreadNtnbPp != null && Number.isFinite(Number(item.spreadNtnbPp))) {
          const sp = Number(item.spreadNtnbPp);
          marginHtml = `${sp >= 0 ? '+' : ''}${sp.toFixed(2).replace('.', ',')} p.p.`;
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
    await Promise.all([loadOpportunitiesNow(), loadAporteSugestao()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showToast('Erro de comunicação ao sincronizar o mercado B3.');
    }
  } finally {
    btn.disabled = false;
    btn.textContent = originalLabel;
  }
}

/* ==========================================================================
   6. Modal "Adicionar / Importar Ativos" (1 Passo + Drag & Drop CSV/Excel)
   ========================================================================== */

function openAssetsModal(mode = 'quick', prefillTicker = '') {
  document.getElementById('assets-modal').classList.remove('hidden');
  hideModalFeedback();
  switchModalTab(mode);
  if (prefillTicker) {
    document.getElementById('qa-ticker').value = prefillTicker.toUpperCase();
    document.getElementById('qa-quantity').focus();
  } else if (mode === 'quick') {
    document.getElementById('qa-ticker').focus();
  }
}

function closeAssetsModal() {
  document.getElementById('assets-modal').classList.add('hidden');
  hideModalFeedback();
}

function switchModalTab(mode) {
  const isQuick = mode === 'quick';
  document.querySelectorAll('[data-modal-tab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.modalTab === mode);
  });
  document.getElementById('modal-pane-quick').classList.toggle('hidden', !isQuick);
  document.getElementById('modal-pane-import').classList.toggle('hidden', isQuick);
  hideModalFeedback();
}

function showModalFeedback(msg) {
  const el = document.getElementById('modal-feedback');
  el.textContent = msg;
  el.classList.remove('hidden');
}

function hideModalFeedback() {
  const el = document.getElementById('modal-feedback');
  el.textContent = '';
  el.classList.add('hidden');
}

async function handleQuickAddSubmit(ev) {
  ev.preventDefault();
  hideModalFeedback();

  const ticker = document.getElementById('qa-ticker').value.trim().toUpperCase();
  const rawQty = document.getElementById('qa-quantity').value.trim().replace(',', '.');
  const quantity = Number(rawQty);
  const averagePrice = getMaskedDecimalValue(document.getElementById('qa-avg-price'));
  const replacePosition = document.querySelector('input[name="qaMode"]:checked')?.value === 'replace';

  if (!ticker) {
    showModalFeedback('Informe o codigo B3 do ativo (ex: PETR4 ou MXRF11).');
    return;
  }
  if (!Number.isFinite(quantity) || quantity <= 0) {
    showModalFeedback('Informe uma quantidade valida maior que zero.');
    return;
  }
  if (!Number.isFinite(averagePrice) || averagePrice <= 0) {
    showModalFeedback('Informe seu preco medio em R$ maior que zero.');
    return;
  }

  const submitBtn = document.getElementById('btn-qa-submit');
  const prevLabel = submitBtn.textContent;
  submitBtn.disabled = true;
  submitBtn.textContent = 'Buscando dados B3...';

  try {
    const res = await apiFetch('/api/portfolio/quick-add', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ticker, quantity, averagePrice, replacePosition })
    });
    const body = await res.json();
    if (!res.ok) {
      showModalFeedback(body.message || 'Erro ao adicionar ativo.');
      return;
    }

    document.getElementById('qa-ticker').value = '';
    document.getElementById('qa-quantity').value = '';
    setMaskedCents(document.getElementById('qa-avg-price'), 0);
    closeAssetsModal();
    showToast(body.message);
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showModalFeedback('Falha de comunicacao ao cadastrar o ativo.');
    }
  } finally {
    submitBtn.disabled = false;
    submitBtn.textContent = prevLabel;
  }
}

async function handleSmartImportFile(file) {
  if (!file) return;
  hideModalFeedback();

  const form = new FormData();
  form.append('file', file);

  try {
    const res = await apiFetch('/api/portfolio/import-preview', { method: 'POST', body: form });
    const data = await res.json();
    if (!res.ok) {
      showModalFeedback(data.message || 'Nao foi possivel interpretar o arquivo selecionado.');
      return;
    }

    state.pendingImportPreview = data;
    document.getElementById('import-drop-stage').classList.add('hidden');
    document.getElementById('import-preview-stage').classList.remove('hidden');

    const colsInfo = (data.detectedColumns && data.detectedColumns.length)
      ? data.detectedColumns.join(' · ')
      : 'Mapeamento automatico';
    const warnHtml = (data.warnings && data.warnings.length)
      ? `<div style="color:var(--wait); margin-top:6px;">Observacoes: ${escapeHtml(data.warnings.join(' | '))}</div>`
      : '';

    document.getElementById('import-preview-meta').innerHTML = `
      <div><strong>${escapeHtml(data.filename)}</strong> — ${escapeHtml(data.detectedFormat)} · <strong>${data.totalRowsParsed} lancamentos validos</strong>${data.skippedRows > 0 ? ` (${data.skippedRows} linhas ignoradas)` : ''}</div>
      <div class="cell-sub" style="margin-top:4px;">Colunas reconhecidas: ${escapeHtml(colsInfo)}</div>
      ${warnHtml}
    `;

    document.getElementById('import-preview-body').innerHTML = data.items.slice(0, 60).map(item => `
      <tr>
        <td class="tabular">${escapeHtml(item.tradeDate)}</td>
        <td><strong>${escapeHtml(item.ticker)}</strong></td>
        <td>${escapeHtml(String(item.assetType).replace('_', ' '))}</td>
        <td><span class="badge ISENTO">${escapeHtml(item.operationType)}</span></td>
        <td class="num">${item.quantity}</td>
        <td class="num">${brl(item.unitPrice)}</td>
        <td class="num">${brl(item.fees)}</td>
      </tr>
    `).join('');

    document.getElementById('btn-confirm-import').textContent =
      `Confirmar Importacao (${data.totalRowsParsed} lancamentos)`;
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showModalFeedback('Erro ao gerar pre-visualizacao do arquivo.');
    }
  }
}

function resetImportStage() {
  state.pendingImportPreview = null;
  document.getElementById('smart-import-file').value = '';
  document.getElementById('import-preview-stage').classList.add('hidden');
  document.getElementById('import-drop-stage').classList.remove('hidden');
  hideModalFeedback();
}

async function confirmSmartImport() {
  if (!state.pendingImportPreview || !state.pendingImportPreview.items?.length) return;
  const btn = document.getElementById('btn-confirm-import');
  btn.disabled = true;

  try {
    const res = await apiFetch('/api/portfolio/import-confirm', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        sourceName: state.pendingImportPreview.filename,
        items: state.pendingImportPreview.items
      })
    });
    const body = await res.json();
    if (!res.ok) {
      showModalFeedback(body.message || 'Erro ao confirmar importacao.');
      return;
    }

    resetImportStage();
    closeAssetsModal();
    showToast(body.message);
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showModalFeedback('Falha ao gravar os lancamentos importados.');
    }
  } finally {
    btn.disabled = false;
  }
}

/* ==========================================================================
   7. Detalhamento do Ativo & Graficos SVG (12 Meses + Dividendos)
   ========================================================================== */

async function openAssetDetail(rawTicker) {
  const ticker = (rawTicker || '').trim().toUpperCase();
  if (!ticker) return;

  showToast(`Consultando ${ticker} na B3 e aplicando regras da tese...`);

  try {
    const res = await apiFetch(`/api/assets/${encodeURIComponent(ticker)}`);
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
      ? `Na sua carteira (${body.quantity} cotas · PM ${brl(body.averagePrice)})`
      : (indicadoresCarregados
          ? `Fora da carteira · ${origemFonte}`
          : 'Fora da carteira');

    const addBtn = document.getElementById('btn-add-current-asset');
    addBtn.dataset.prefillTicker = body.ticker;
    addBtn.textContent = body.inPortfolio ? `+ Novo Aporte em ${body.ticker}` : `+ Adicionar ${body.ticker}`;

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
  const isFii = String(tipoKey).toUpperCase().startsWith('FII');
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

  const fmtValBrl = (v) => (v != null && Number.isFinite(Number(v)) && Number(v) > 0) ? brl(v) : 'N/D';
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
      { label: 'Preco / PU Ref.', val: fmtValBrl(a.currentPrice) },
      { label: 'Liquidez Diaria', val: a.dailyLiquidity > 0 ? brl(a.dailyLiquidity) : 'Diária / Mercado' },
      { label: 'Classe', val: formatTipoAtivoLabel(tipoKey) }
    ];
  } else if (isFii) {
    const tetoAppFmt = fmtValBrl(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValBrl(tetoBarsi);
    const tetoCdiFmt = fmtValBrl(tetoAjustadoCdi);
    specs = [
      { label: 'Cotacao Atual', val: brl(a.currentPrice) },
      { label: 'Teto Aplicavel (Tese)', val: tetoAppFmt, sub: unavailSub(tetoAppFmt) },
      { label: 'Teto Barsi (6%)', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'P/VP Atual', val: `${ev.pvpRatio}x` },
      { label: 'Spread vs NTN-B', val: `${ev.spreadOverNtnbPp >= 0 ? '+' : ''}${ev.spreadOverNtnbPp} p.p.` },
      { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
      { label: 'Liquidez Diaria', val: brl(a.dailyLiquidity) },
      { label: 'Vacancia', val: pct(a.vacancyRatePct) },
      { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posicao Atual', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
    ];
  } else {
    const tetoConsFmt = fmtValBrl(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValBrl(tetoBarsi);
    const tetoCdiFmt = fmtValBrl(tetoAjustadoCdi);
    const grahamFmt = ev.grahamNumber > 0 ? brl(ev.grahamNumber) : 'N/D';
    specs = [
      { label: 'Cotacao Atual', val: brl(a.currentPrice) },
      { label: 'Teto Conservador', val: tetoConsFmt, sub: unavailSub(tetoConsFmt) },
      { label: 'Teto Barsi (6%)', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'Numero de Graham', val: grahamFmt, sub: unavailSub(grahamFmt) },
      { label: 'Margem de Seguranca', val: `${ev.safetyMarginPct >= 0 ? '+' : ''}${ev.safetyMarginPct}%` },
      { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
      { label: 'ROE / Div.EBITDA', val: a.roePct != null && Number(a.roePct) > 0 ? `${pct(a.roePct)} · ${divEbitdaFmt}` : (divEbitdaFmt !== 'N/D' ? `N/D · ${divEbitdaFmt}` : 'N/D') }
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

  const priceCeilingForChart = (Number.isFinite(tetoBarsi) && tetoBarsi > 0)
    ? tetoBarsi
    : Number(ev.applicableCeiling || 0);
  const avgPriceForChart = a.inPortfolio && Number(a.averagePrice) > 0
    ? Number(a.averagePrice)
    : 0;

  const priceHistory = a.priceHistory || a.historicoPrecos || [];
  const dividendHistory = a.dividendHistory || a.historicoDividendos || [];

  const heroPriceDisplay = (isFixedIncome && rentAnualPct != null && !(Number(a.currentPrice) > 0))
    ? `${pct(rentAnualPct)} a.a.`
    : brl(a.currentPrice);

  document.getElementById('asset-detail-content').innerHTML = `
    <div class="card">
      <div class="detail-hero">
        <div>
          <div class="detail-title-row">
            <h2 class="detail-ticker">${a.ticker}</h2>
            <span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(tipoKey))}</span>
            <span class="badge ${verdict}">${badgeText}</span>
          </div>
          <div class="detail-subtitle">${escapeHtml(a.name)} · ${escapeHtml(a.sector)}</div>
        </div>
        <div class="detail-price-box">
          <div class="detail-price">${heroPriceDisplay}</div>
          <div class="cell-sub">Fonte cotacao: ${escapeHtml(a.quoteProvider || 'B3')}</div>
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
            <span>${s.label}</span>
            <strong>${s.val}</strong>
            ${s.sub ? `<small class="spec-tile-sub">${escapeHtml(s.sub)}</small>` : ''}
          </div>
        `).join('')}
      </div>
    </div>

    ${renderRedFlagsHtml(a.qualitativeRedFlags)}

    <div class="charts-grid">
      <div class="card">
        <div class="section-head chart-head">
          <h2 class="chart-title">Historico de Precos (12 meses)</h2>
          <span class="section-hint">${priceCeilingForChart > 0 ? `Teto Barsi: ${brl(priceCeilingForChart)}` : ''}${avgPriceForChart > 0 ? ` · PM: ${brl(avgPriceForChart)}` : ''}</span>
        </div>
        <div class="chart-legend">
          <span class="chart-legend-item"><i class="chart-legend-swatch" style="background:#d4af6a"></i>Preco</span>
          ${priceCeilingForChart > 0 ? '<span class="chart-legend-item"><i class="chart-legend-swatch dashed" style="border-color:#2dd4a0"></i>Preco Teto</span>' : ''}
          ${avgPriceForChart > 0 ? '<span class="chart-legend-item"><i class="chart-legend-swatch dashed" style="border-color:#60a5fa"></i>Preco Medio</span>' : ''}
        </div>
        <div class="chart-container" id="price-chart-box"></div>
      </div>

      <div class="card">
        <div class="section-head chart-head">
          <h2 class="chart-title">Historico de Dividendos / Proventos</h2>
          <span class="section-hint">${dividendHistory.length} pagamentos registrados</span>
        </div>
        <div class="chart-legend">
          <span class="chart-legend-item"><i class="chart-legend-swatch" style="background:#2dd4a0"></i>Provento por cota (R$)</span>
        </div>
        <div class="chart-container" id="div-chart-box"></div>
      </div>
    </div>

    <div class="section-block">
      <div class="section-head">
        <h2>Regras da Tese CandInvest Aplicadas em ${a.ticker}</h2>
        <span class="section-hint">Fonte: ${escapeHtml(fonteDados || a.fundamentalSource || 'B3')}</span>
      </div>
      <div class="rules-grid">${rulesHtml}</div>
    </div>

    <div class="charts-grid">
      <div class="card">
        <strong class="catalyst-title">Catalisadores &amp; Pontos Fortes</strong>
        <p class="rule-text">${escapeHtml(a.catalysts)}</p>
      </div>
      <div class="card">
        <strong class="risk-title">Riscos &amp; Pontos de Atencao</strong>
        <p class="rule-text">${escapeHtml(a.risks)}</p>
      </div>
    </div>
  `;

  drawPriceChart('price-chart-box', priceHistory, {
    tetoBarsi: priceCeilingForChart,
    avgPrice: avgPriceForChart
  });
  drawDividendChart('div-chart-box', dividendHistory, {
    currentPrice: Number(a.currentPrice || 0),
    dy12mPct: a.dividendYield12mPct
  });
}

const PT_MONTHS = ['jan', 'fev', 'mar', 'abr', 'mai', 'jun', 'jul', 'ago', 'set', 'out', 'nov', 'dez'];

function parseChartNumber(raw) {
  if (raw == null || raw === '') return NaN;
  if (typeof raw === 'number') return Number.isFinite(raw) ? raw : NaN;
  let str = String(raw).trim().replace(/R\$/gi, '').replace(/\s+/g, '');
  if (!str) return NaN;
  if (str.includes('.') && str.includes(',')) {
    str = str.replace(/\./g, '').replace(',', '.');
  } else if (str.includes(',')) {
    str = str.replace(',', '.');
  }
  const n = Number(str);
  return Number.isFinite(n) ? n : NaN;
}

function parseChartDate(raw) {
  if (raw == null || raw === '') return { ts: NaN, short: '-', full: '-' };
  if (Array.isArray(raw) && raw.length >= 2) {
    const y = Number(raw[0]);
    const m = Number(raw[1]);
    const d = Number(raw[2] || 1);
    const dt = new Date(y, m - 1, d);
    return formatParsedDate(dt, raw.length >= 3);
  }
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    const ms = raw < 1e12 ? raw * 1000 : raw;
    return formatParsedDate(new Date(ms), true);
  }
  const s = String(raw).trim();
  const isoMatch = s.match(/^(\d{4})-(\d{2})(?:-(\d{2}))?/);
  if (isoMatch) {
    const y = Number(isoMatch[1]);
    const m = Number(isoMatch[2]);
    const d = isoMatch[3] ? Number(isoMatch[3]) : 1;
    return formatParsedDate(new Date(y, m - 1, d), Boolean(isoMatch[3]));
  }
  const brFull = s.match(/^(\d{2})\/(\d{2})\/(\d{4})$/);
  if (brFull) {
    const dt = new Date(Number(brFull[3]), Number(brFull[2]) - 1, Number(brFull[1]));
    return formatParsedDate(dt, true);
  }
  const brMonth = s.match(/^(\d{2})\/(\d{4})$/);
  if (brMonth) {
    const dt = new Date(Number(brMonth[2]), Number(brMonth[1]) - 1, 1);
    return formatParsedDate(dt, false);
  }
  const parsed = Date.parse(s);
  if (Number.isFinite(parsed)) {
    return formatParsedDate(new Date(parsed), true);
  }
  return { ts: NaN, short: s.slice(0, 7), full: s };
}

function formatParsedDate(dt, hasDay) {
  if (!(dt instanceof Date) || Number.isNaN(dt.getTime())) {
    return { ts: NaN, short: '-', full: '-' };
  }
  const dd = String(dt.getDate()).padStart(2, '0');
  const mm = String(dt.getMonth() + 1).padStart(2, '0');
  const yyyy = dt.getFullYear();
  const yy = String(yyyy).slice(-2);
  const mon = PT_MONTHS[dt.getMonth()] || mm;
  return {
    ts: dt.getTime(),
    short: `${mon}/${yy}`,
    full: hasDay ? `${dd}/${mm}/${yyyy}` : `${mm}/${yyyy}`
  };
}

function drawPriceChart(containerId, rawPoints, opts = {}) {
  const box = document.getElementById(containerId);
  const tetoBarsi = parseChartNumber(typeof opts === 'number' ? opts : opts.tetoBarsi);
  const avgPrice = parseChartNumber(typeof opts === 'object' ? opts.avgPrice : NaN);

  const normalized = (Array.isArray(rawPoints) ? rawPoints : [])
    .map((p, idx) => {
      const val = parseChartNumber(
        p?.price ?? p?.close ?? p?.preco ?? p?.value ?? p?.valor ?? p?.adjClose ?? p?.cotacao
      );
      const dt = parseChartDate(p?.date ?? p?.data ?? p?.label ?? p?.timestamp ?? p?.month);
      return { idx, val, dt };
    })
    .filter(p => Number.isFinite(p.val) && p.val > 0);

  if (!normalized.length) {
    box.innerHTML = '<div class="chart-empty">Sem historico de precos disponivel.</div>';
    return;
  }

  const allHaveTs = normalized.every(p => Number.isFinite(p.dt.ts));
  if (allHaveTs) {
    normalized.sort((a, b) => a.dt.ts - b.dt.ts);
  }

  const w = 560, h = 250, padL = 64, padR = 22, padT = 28, padB = 36;
  const vals = normalized.map(p => p.val);
  const dataMax = Math.max(...vals);
  const dataMin = Math.min(...vals);

  const scaleVals = [...vals];
  const showTeto = Number.isFinite(tetoBarsi) && tetoBarsi > 0 && tetoBarsi <= dataMax * 2.5;
  const showAvg = Number.isFinite(avgPrice) && avgPrice > 0 && avgPrice <= dataMax * 2.5;
  if (showTeto) scaleVals.push(tetoBarsi);
  if (showAvg) scaleVals.push(avgPrice);

  let minV = Math.min(...scaleVals);
  let maxV = Math.max(...scaleVals);
  if (maxV - minV < 0.01) {
    minV = Math.max(0, minV * 0.92);
    maxV = maxV * 1.08 || 1;
  } else {
    const pad = (maxV - minV) * 0.12;
    minV = Math.max(0, minV - pad);
    maxV = maxV + pad;
  }

  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const xOf = (i) => normalized.length === 1
    ? padL + plotW / 2
    : padL + (i / (normalized.length - 1)) * plotW;
  const yOf = (v) => padT + (1 - (v - minV) / Math.max(0.0001, maxV - minV)) * plotH;

  const firstVal = normalized[0].val;
  const coords = normalized.map((p, i) => {
    const prevVal = i > 0 ? normalized[i - 1].val : p.val;
    const varStartPct = firstVal > 0 ? ((p.val - firstVal) / firstVal) * 100 : 0;
    const varPrevPct = prevVal > 0 ? ((p.val - prevVal) / prevVal) * 100 : 0;
    return {
      x: xOf(i),
      y: yOf(p.val),
      val: p.val,
      dateShort: p.dt.short,
      dateFull: p.dt.full,
      varStartPct,
      varPrevPct
    };
  });

  // Grade horizontal + Eixo Y (4 niveis)
  const yTickCount = 4;
  let yGridHtml = '';
  for (let t = 0; t <= yTickCount; t++) {
    const ratio = t / yTickCount;
    const tickVal = maxV - ratio * (maxV - minV);
    const ty = padT + ratio * plotH;
    yGridHtml += `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.08)" stroke-dasharray="${t === yTickCount ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">${brl(tickVal)}</text>
    `;
  }

  // Eixo X (ate 5 datas legiveis) + grade vertical discreta
  const xStep = Math.max(1, Math.floor((coords.length - 1) / 4));
  const xIndices = new Set([0, coords.length - 1]);
  for (let i = xStep; i < coords.length - 1; i += xStep) {
    if (coords.length - 1 - i >= Math.max(1, Math.floor(xStep / 2))) {
      xIndices.add(i);
    }
  }
  const xLabelsHtml = [...xIndices].sort((a, b) => a - b).map(i => {
    const c = coords[i];
    return `
      <line x1="${c.x.toFixed(1)}" y1="${padT}" x2="${c.x.toFixed(1)}" y2="${h - padB}" stroke="rgba(255,255,255,0.04)" stroke-width="1"/>
      <text x="${c.x.toFixed(1)}" y="${h - 12}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(c.dateShort)}</text>
    `;
  }).join('');

  // Linhas tracejadas de Preco Teto (tetoBarsi) e Preco Medio
  const tetoY = showTeto ? yOf(tetoBarsi) : null;
  const avgY = showAvg ? yOf(avgPrice) : null;
  const labelOverlap = (tetoY != null && avgY != null && Math.abs(tetoY - avgY) < 16);

  const ceilingLineHtml = showTeto ? `
    <line x1="${padL}" y1="${tetoY.toFixed(1)}" x2="${w - padR}" y2="${tetoY.toFixed(1)}" stroke="#2dd4a0" stroke-dasharray="5,4" stroke-width="1.5" opacity="0.9"/>
    <text x="${w - padR - 4}" y="${(tetoY - (labelOverlap && tetoY > avgY ? -11 : 4)).toFixed(1)}" fill="#2dd4a0" font-size="9.5" font-weight="600" text-anchor="end">Teto ${brl(tetoBarsi)}</text>
  ` : '';

  const avgLineHtml = showAvg ? `
    <line x1="${padL}" y1="${avgY.toFixed(1)}" x2="${w - padR}" y2="${avgY.toFixed(1)}" stroke="#60a5fa" stroke-dasharray="4,4" stroke-width="1.4" opacity="0.9"/>
    <text x="${w - padR - 4}" y="${(avgY + (labelOverlap && avgY >= tetoY ? 12 : -4)).toFixed(1)}" fill="#60a5fa" font-size="9.5" font-weight="600" text-anchor="end">PM ${brl(avgPrice)}</text>
  ` : '';

  const linePath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const areaPath = coords.length > 1
    ? `${linePath} L${coords[coords.length - 1].x.toFixed(1)},${h - padB} L${coords[0].x.toFixed(1)},${h - padB} Z`
    : '';

  // Marcacoes diretas de Maxima e Minima
  const maxPoint = coords.reduce((best, c) => (c.val > best.val ? c : best), coords[0]);
  const minPoint = coords.reduce((best, c) => (c.val < best.val ? c : best), coords[0]);
  const clampX = (x) => Math.min(w - padR - 44, Math.max(padL + 44, x));

  const maxCalloutHtml = `
    <circle cx="${maxPoint.x.toFixed(1)}" cy="${maxPoint.y.toFixed(1)}" r="5.5" fill="none" stroke="#2dd4a0" stroke-width="2"/>
    <text x="${clampX(maxPoint.x).toFixed(1)}" y="${Math.max(padT - 8, maxPoint.y - 9).toFixed(1)}" fill="#2dd4a0" font-size="9.5" font-weight="700" text-anchor="middle">Max ${brl(maxPoint.val)}</text>
  `;
  const minCalloutHtml = (minPoint !== maxPoint) ? `
    <circle cx="${minPoint.x.toFixed(1)}" cy="${minPoint.y.toFixed(1)}" r="5.5" fill="none" stroke="#eb8c47" stroke-width="2"/>
    <text x="${clampX(minPoint.x).toFixed(1)}" y="${Math.min(h - padB - 4, minPoint.y + 15).toFixed(1)}" fill="#eb8c47" font-size="9.5" font-weight="700" text-anchor="middle">Min ${brl(minPoint.val)}</text>
  ` : '';

  const circlesHtml = coords.map((c, i) => `
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="${coords.length > 24 ? 2.8 : 4}" fill="#d4af6a" stroke="#0b0e11" stroke-width="1.5"/>
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="10" fill="transparent" style="cursor:crosshair" data-idx="${i}"/>
  `).join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
      <defs>
        <linearGradient id="${containerId}-grad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#d4af6a" stop-opacity="0.28"/>
          <stop offset="100%" stop-color="#d4af6a" stop-opacity="0.0"/>
        </linearGradient>
      </defs>
      ${yGridHtml}
      ${xLabelsHtml}
      <line x1="${padL}" y1="${padT}" x2="${padL}" y2="${h - padB}" stroke="rgba(255,255,255,0.16)" stroke-width="1"/>
      <line x1="${padL}" y1="${h - padB}" x2="${w - padR}" y2="${h - padB}" stroke="rgba(255,255,255,0.16)" stroke-width="1"/>
      ${areaPath ? `<path d="${areaPath}" fill="url(#${containerId}-grad)"/>` : ''}
      ${coords.length > 1 ? `<path d="${linePath}" fill="none" stroke="#d4af6a" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      ${ceilingLineHtml}
      ${avgLineHtml}
      ${maxCalloutHtml}
      ${minCalloutHtml}
      ${circlesHtml}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, coords, (c) => {
    const sign12 = c.varStartPct >= 0 ? '+' : '';
    const signPrev = c.varPrevPct >= 0 ? '+' : '';
    return `
      <div><strong>${escapeHtml(c.dateFull)}</strong></div>
      <div>Preco: <strong>${brl(c.val)}</strong></div>
      <div style="color:${c.varStartPct >= 0 ? '#2dd4a0' : '#ef6b6b'}">Var. periodo: ${sign12}${c.varStartPct.toFixed(2).replace('.', ',')}%</div>
      <div style="color:#b0bac5">vs anterior: ${signPrev}${c.varPrevPct.toFixed(2).replace('.', ',')}%</div>
    `;
  });
}

function drawDividendChart(containerId, rawDivs, opts = {}) {
  const box = document.getElementById(containerId);
  const currentPrice = parseChartNumber(opts.currentPrice);
  const dy12mPct = parseChartNumber(opts.dy12mPct);

  const normalized = (Array.isArray(rawDivs) ? rawDivs : [])
    .map((d, idx) => {
      const val = parseChartNumber(d?.amount ?? d?.value ?? d?.valor ?? d?.dividend ?? d?.provento);
      const dt = parseChartDate(d?.date ?? d?.data ?? d?.paymentDate ?? d?.exDate ?? d?.label);
      return { idx, val, dt };
    })
    .filter(d => Number.isFinite(d.val) && d.val >= 0);

  if (!normalized.length) {
    box.innerHTML = '<div class="chart-empty">Nenhum provento registrado nos ultimos 12 meses.</div>';
    return;
  }

  const allHaveTs = normalized.every(d => Number.isFinite(d.dt.ts));
  if (allHaveTs) {
    normalized.sort((a, b) => a.dt.ts - b.dt.ts);
  }

  const w = 560, h = 250, padL = 58, padR = 16, padT = 30, padB = 36;
  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const maxValRaw = Math.max(...normalized.map(d => d.val));
  const maxV = (maxValRaw > 0 ? maxValRaw * 1.22 : 1);
  const total12m = normalized.reduce((acc, d) => acc + d.val, 0);

  const slot = plotW / normalized.length;
  const barW = Math.min(36, Math.max(12, slot * 0.58));

  let runningSum = 0;
  const bars = normalized.map((d, i) => {
    runningSum += d.val;
    const bh = Math.max(3, (d.val / maxV) * plotH);
    const x = padL + i * slot + (slot - barW) / 2;
    const y = h - padB - bh;
    const eventDyPct = (Number.isFinite(currentPrice) && currentPrice > 0)
      ? (d.val / currentPrice) * 100
      : null;
    const cumDyPct = (Number.isFinite(currentPrice) && currentPrice > 0)
      ? (runningSum / currentPrice) * 100
      : null;
    return {
      x, y, barW, bh,
      val: d.val,
      dateShort: d.dt.short,
      dateFull: d.dt.full,
      runningSum,
      total12m,
      eventDyPct,
      cumDyPct
    };
  });

  // Grade horizontal + Eixo Y (4 niveis)
  const yTickCount = 4;
  let yGridHtml = '';
  for (let t = 0; t <= yTickCount; t++) {
    const ratio = t / yTickCount;
    const tickVal = maxV - ratio * maxV;
    const ty = padT + ratio * plotH;
    yGridHtml += `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.08)" stroke-dasharray="${t === yTickCount ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">R$ ${tickVal.toFixed(2).replace('.', ',')}</text>
    `;
  }

  // Barras + valor em R$ diretamente acima de cada barra
  const compactBarVal = bars.length > 9;
  const rectsAndLabels = bars.map((b, i) => {
    const cx = b.x + b.barW / 2;
    const valText = compactBarVal
      ? `R$${b.val.toFixed(2).replace('.', ',')}`
      : `R$ ${b.val.toFixed(2).replace('.', ',')}`;
    return `
      <rect x="${b.x.toFixed(1)}" y="${b.y.toFixed(1)}" width="${b.barW.toFixed(1)}" height="${b.bh.toFixed(1)}" rx="4" fill="#2dd4a0" opacity="0.88" style="cursor:pointer" data-idx="${i}"/>
      <text x="${cx.toFixed(1)}" y="${Math.max(12, b.y - 5).toFixed(1)}" fill="#d7f7ec" font-size="${compactBarVal ? '8.5' : '9.5'}" font-weight="650" text-anchor="middle">${valText}</text>
    `;
  }).join('');

  // Eixo X com datas legiveis
  const labelEvery = bars.length > 8 ? 2 : 1;
  const xLabelsHtml = bars.map((b, i) => {
    if (i !== 0 && i !== bars.length - 1 && i % labelEvery !== 0) return '';
    return `<text x="${(b.x + b.barW / 2).toFixed(1)}" y="${h - 12}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(b.dateShort)}</text>`;
  }).join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
      ${yGridHtml}
      <line x1="${padL}" y1="${padT}" x2="${padL}" y2="${h - padB}" stroke="rgba(255,255,255,0.16)" stroke-width="1"/>
      <line x1="${padL}" y1="${h - padB}" x2="${w - padR}" y2="${h - padB}" stroke="rgba(255,255,255,0.16)" stroke-width="1"/>
      ${rectsAndLabels}
      ${xLabelsHtml}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, bars, (b) => {
    const dyLine = b.eventDyPct != null
      ? `DY evento: ${pct(b.eventDyPct)} · Acum.: ${pct(b.cumDyPct)}`
      : (Number.isFinite(dy12mPct) ? `DY 12m: ${pct(dy12mPct)}` : '');
    return `
      <div><strong>${escapeHtml(b.dateFull)}</strong></div>
      <div>Provento: <strong>R$ ${b.val.toFixed(4).replace('.', ',')}/cota</strong></div>
      <div style="color:#2dd4a0">Acumulado: ${brl(b.runningSum)} (12m: ${brl(b.total12m)})</div>
      ${dyLine ? `<div style="color:#b0bac5">${dyLine}</div>` : ''}
    `;
  });
}

function attachChartTooltip(box, tipId, items, formatter) {
  const tip = document.getElementById(tipId);
  box.querySelectorAll('[data-idx]').forEach(el => {
    el.addEventListener('mouseenter', (ev) => {
      const item = items[Number(el.dataset.idx)];
      tip.innerHTML = formatter(item);
      tip.style.opacity = '1';
      const rect = box.getBoundingClientRect();
      const tipW = tip.offsetWidth || 180;
      const left = Math.min(Math.max(8, rect.width - tipW - 8), Math.max(8, ev.clientX - rect.left - tipW / 2));
      tip.style.left = `${left}px`;
      tip.style.top = '6px';
    });
    el.addEventListener('mouseleave', () => { tip.style.opacity = '0'; });
  });
}

/* ==========================================================================
   8. Parecer Executivo, Extracao de PDF e Ze IA
   ========================================================================== */

async function generatePortfolioExplain() {
  const panel = document.getElementById('ai-explain-box');
  const bodyEl = document.getElementById('ai-explain-body');
  const metaEl = document.getElementById('ai-explain-meta');

  panel.classList.remove('hidden');
  bodyEl.textContent = 'Gerando parecer executivo da sua carteira...';
  metaEl.textContent = '';

  const res = await apiFetch('/api/portfolio/ai-explain', { method: 'POST' });
  const data = await res.json();

  metaEl.textContent = `Motor: ${data.engineMode}${data.cached ? ' · Cache SQLite' : ''}`;
  bodyEl.innerHTML = formatSimpleMarkdown(data.report);
}

async function uploadPdfForReview(file) {
  if (!file) return;
  showToast(`Extraindo fundamentos e auditando Red Flags de '${file.name}'...`);

  const form = new FormData();
  form.append('file', file);

  const res = await apiFetch('/api/fundamentals/extract-pdf', { method: 'POST', body: form });
  const data = await res.json();

  if (!res.ok) {
    showToast(data.message || 'Erro ao processar PDF.');
    return;
  }

  showToast('');
  state.pendingPdfRedFlags = data.redFlags;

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
      <div>${escapeHtml(it.label)}</div>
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

  const res = await apiFetch('/api/fundamentals/confirm', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ extracted, redFlags: state.pendingPdfRedFlags })
  });
  const body = await res.json();
  showToast(body.message);

  if (res.ok) {
    document.getElementById('pdf-review-panel').classList.add('hidden');
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
    openAssetDetail(body.ticker);
  }
}

function resetZeIaWelcome(userName) {
  const firstName = (userName || '').trim().split(/\s+/)[0] || 'investidor';
  document.getElementById('ai-messages').innerHTML = `
    <div class="msg msg-ai">Ola, <strong>${escapeHtml(firstName)}</strong>! Sou o <strong>Ze IA</strong>, seu analista quantitativo no CandInvest.

Pode conversar comigo naturalmente: pedir opcoes de compra, mandar <strong>"me da outras opcoes"</strong>, comparar ativos ou simular cenarios (ex: <em>"E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?"</em>). Todos os calculos rodam direto no motor Java da sua tese.</div>
  `;
}

function setAiFocus(ticker) {
  state.activeTickerContext = ticker;
  document.getElementById('ai-context-badge').textContent = ticker ? `Foco: ${ticker}` : 'Foco: Carteira';
}

function escapeHtml(text) {
  return String(text ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function formatSimpleMarkdown(text) {
  return escapeHtml(text)
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/\*(.+?)\*/g, '<em>$1</em>');
}

async function loadAiStatus() {
  try {
    const res = await apiFetch('/api/portfolio/ai-status');
    if (!res.ok) return;
    const st = await res.json();
    applyAiStatusBadge(st);
  } catch (_) {
  }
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
    btn.textContent = '⚙ Gemini';
    btn.classList.remove('connected');
  }
}

async function saveAiConfig(ev) {
  ev.preventDefault();
  const apiKey = document.getElementById('ai-key-input').value.trim();
  const model = document.getElementById('ai-model-select').value;
  const res = await apiFetch('/api/portfolio/ai-config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ apiKey, model, clearKey: false })
  });
  const st = await res.json();
  document.getElementById('ai-key-input').value = '';
  document.getElementById('ai-config-drawer').classList.add('hidden');
  state.lastInteractionId = null;
  applyAiStatusBadge(st);

  const messages = document.getElementById('ai-messages');
  const statusMsg = st.geminiConnected
    ? `Chave conectada! Agora o **Ze IA** esta rodando com **${st.activeModel}** acoplado aos calculos Java da sua tese.`
    : `Modelo atualizado para **${st.activeModel}** (modo conversacional local ativo no Ze IA).`;
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-ai">${formatSimpleMarkdown(statusMsg)}</div>`);
  messages.scrollTop = messages.scrollHeight;
}

async function clearAiKeyToLocal() {
  const model = document.getElementById('ai-model-select').value;
  const res = await apiFetch('/api/portfolio/ai-config', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ apiKey: '', model, clearKey: true })
  });
  const st = await res.json();
  document.getElementById('ai-key-input').value = '';
  document.getElementById('ai-config-drawer').classList.add('hidden');
  state.lastInteractionId = null;
  applyAiStatusBadge(st);
}

async function sendAiQuestion(customQuestion) {
  const input = document.getElementById('ai-input');
  const question = (customQuestion ?? input.value ?? '').trim();
  if (!question) return;
  if (!customQuestion) input.value = '';

  const messages = document.getElementById('ai-messages');
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-user">${formatSimpleMarkdown(question)}</div>`);
  const loadingId = `ai-load-${Date.now()}`;
  messages.insertAdjacentHTML('beforeend', `<div class="msg msg-ai" id="${loadingId}">Ze IA analisando pela sua tese...</div>`);
  messages.scrollTop = messages.scrollHeight;

  try {
    const res = await apiFetch('/api/portfolio/ai-chat', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        question,
        ticker: state.activeTickerContext,
        previousInteractionId: state.lastInteractionId,
        sessionId: state.chatSessionId
      })
    });
    const body = await res.json();
    if (body.interactionId) {
      state.lastInteractionId = body.interactionId;
    }

    const toolsBadge = body.toolsUsed && body.toolsUsed.length ? ` · Tools: ${body.toolsUsed.join(', ')}` : '';
    const loadEl = document.getElementById(loadingId);
    if (loadEl) {
      loadEl.innerHTML = `${formatSimpleMarkdown(body.answer)}<div class="msg-meta">Ze IA · ${escapeHtml(body.engineMode)} · ${escapeHtml(body.contextTicker)}${escapeHtml(toolsBadge)}</div>`;
    }
    messages.scrollTop = messages.scrollHeight;
  } catch (_) {
  }
}

/* ==========================================================================
   9. Eventos & Inicializacao Unificada
   ========================================================================== */

function syncAporteShortcutHighlight(cents) {
  document.querySelectorAll('[data-aporte-cents]').forEach(btn => {
    btn.classList.toggle('active', Number(btn.dataset.aporteCents) === cents);
  });
}

document.addEventListener('click', (e) => {
  // Alternar modo Login / Criar Conta
  const authModeBtn = e.target.closest('[data-auth-mode]');
  if (authModeBtn) {
    switchAuthMode(authModeBtn.dataset.authMode);
    return;
  }

  // Navegacao entre abas principais
  const navTab = e.target.closest('[data-nav-tab]');
  if (navTab) {
    showHomeView();
    switchMainTab(navTab.dataset.navTab);
    return;
  }

  const gotoTab = e.target.closest('[data-goto-tab]');
  if (gotoTab) {
    showHomeView();
    switchMainTab(gotoTab.dataset.gotoTab);
    return;
  }

  // Atalhos rapidos de valor do Simulador de Aporte
  const amountPill = e.target.closest('[data-aporte-cents]');
  if (amountPill) {
    const cents = Number(amountPill.dataset.aporteCents);
    state.aporteCents = cents;
    setMaskedCents(document.getElementById('aporte-masked-input'), cents);
    syncAporteShortcutHighlight(cents);
    loadAporteSugestao();
    return;
  }

  // Chips de Classe de Ativo no Simulador de Aporte (selecao multipla)
  const aporteTipoChip = e.target.closest('[data-aporte-tipo]');
  if (aporteTipoChip) {
    const tipo = aporteTipoChip.dataset.aporteTipo;
    if (tipo === 'TODOS') {
      state.aporteFilters.tiposAtivo = ['TODOS'];
    } else {
      const current = state.aporteFilters.tiposAtivo.filter(t => t !== 'TODOS');
      const idx = current.indexOf(tipo);
      if (idx >= 0) current.splice(idx, 1);
      else current.push(tipo);
      state.aporteFilters.tiposAtivo = current.length ? current : ['TODOS'];
    }
    document.querySelectorAll('[data-aporte-tipo]').forEach(btn => {
      btn.classList.toggle('active', state.aporteFilters.tiposAtivo.includes(btn.dataset.aporteTipo));
    });
    loadAporteSugestao();
    return;
  }

  // Chips de Classe de Ativo na aba Oportunidades (selecao multipla)
  const oppClassChip = e.target.closest('[data-opp-class]');
  if (oppClassChip) {
    const cls = oppClassChip.dataset.oppClass;
    if (cls === 'TODOS') {
      state.oppFilters.tiposAtivo = ['TODOS'];
    } else {
      const current = state.oppFilters.tiposAtivo.filter(t => t !== 'TODOS');
      const idx = current.indexOf(cls);
      if (idx >= 0) current.splice(idx, 1);
      else current.push(cls);
      state.oppFilters.tiposAtivo = current.length ? current : ['TODOS'];
    }
    state.oppFilters.pagina = 1;
    syncOppChipHighlights();
    loadOpportunitiesNow();
    return;
  }

  // Chips de Veredito na aba Oportunidades (selecao multipla)
  const oppVerdictChip = e.target.closest('[data-opp-verdict]');
  if (oppVerdictChip) {
    const v = oppVerdictChip.dataset.oppVerdict;
    if (v === 'TODOS') {
      state.oppFilters.vereditos = ['TODOS'];
    } else {
      const current = state.oppFilters.vereditos.filter(x => x !== 'TODOS');
      const idx = current.indexOf(v);
      if (idx >= 0) current.splice(idx, 1);
      else current.push(v);
      state.oppFilters.vereditos = current.length ? current : ['TODOS'];
    }
    state.oppFilters.pagina = 1;
    syncOppChipHighlights();
    loadOpportunitiesNow();
    return;
  }

  // Filtros da tabela Minha Carteira
  const portFilter = e.target.closest('[data-port-filter]');
  if (portFilter) {
    state.portfolioFilter = portFilter.dataset.portFilter;
    document.querySelectorAll('[data-port-filter]').forEach(b => {
      b.classList.toggle('active', b === portFilter);
    });
    renderPortfolioTable();
    return;
  }

  // Abrir Modal de Adicionar / Importar
  const openModalBtn = e.target.closest('[data-open-add-modal]');
  if (openModalBtn) {
    openAssetsModal(openModalBtn.dataset.openAddModal || 'quick');
    return;
  }

  const quickPrefill = e.target.closest('[data-quick-prefill]');
  if (quickPrefill) {
    e.stopPropagation();
    openAssetsModal('quick', quickPrefill.dataset.quickPrefill);
    return;
  }

  const modalTabBtn = e.target.closest('[data-modal-tab]');
  if (modalTabBtn) {
    switchModalTab(modalTabBtn.dataset.modalTab);
    return;
  }

  if (e.target.closest('[data-close-modal]') || e.target.id === 'assets-modal') {
    closeAssetsModal();
    return;
  }

  const qaFill = e.target.closest('[data-qa-fill]');
  if (qaFill) {
    document.getElementById('qa-ticker').value = qaFill.dataset.qaFill;
    document.getElementById('qa-quantity').focus();
    return;
  }

  // Abrir tela dedicada de um ativo
  const openEl = e.target.closest('[data-open-ticker]');
  if (openEl) {
    e.stopPropagation();
    openAssetDetail(openEl.dataset.openTicker);
    return;
  }

  // Expandir/recolher detalhes tecnicos do card de Oportunidades Agora
  const oppCard = e.target.closest('[data-toggle-opp]');
  if (oppCard) {
    const expanded = oppCard.classList.toggle('is-expanded');
    oppCard.setAttribute('aria-expanded', String(expanded));
    const lbl = oppCard.querySelector('.opp-toggle-label');
    if (lbl) {
      lbl.textContent = expanded
        ? 'Ocultar detalhes tecnicos ▴'
        : 'Detalhes tecnicos (P/VP, NTN-B e Nota) ▾';
    }
    return;
  }

  // Chips de pesquisa rapida da B3
  const tickerChip = e.target.closest('[data-ticker]');
  if (tickerChip) {
    document.getElementById('search-input').value = tickerChip.dataset.ticker;
    openAssetDetail(tickerChip.dataset.ticker);
    return;
  }

  // Sugestoes rapidas do Ze IA
  const aiPrompt = e.target.closest('[data-ai-prompt]');
  if (aiPrompt) {
    sendAiQuestion(aiPrompt.dataset.aiPrompt);
  }
});

document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    closeAssetsModal();
  }
});

// Inicializacao das mascaras BRL (Simulador de Aporte + Preco Medio do Cadastro Rapido)
bindBrlCurrencyMask(document.getElementById('aporte-masked-input'), state.aporteCents, (cents) => {
  state.aporteCents = cents;
  syncAporteShortcutHighlight(cents);
});
bindBrlCurrencyMask(document.getElementById('qa-avg-price'), 0);

document.getElementById('aporte-masked-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    loadAporteSugestao();
  }
});

// Controles de filtro do Simulador de Aporte
document.getElementById('aporte-qtd-opcoes').addEventListener('change', (e) => {
  state.aporteFilters.qtdOpcoes = Number(e.target.value);
  loadAporteSugestao();
});
document.getElementById('aporte-ordenar-por').addEventListener('change', (e) => {
  state.aporteFilters.ordenarPor = e.target.value;
  loadAporteSugestao();
});
document.getElementById('aporte-apenas-comprar').addEventListener('change', (e) => {
  state.aporteFilters.apenasComprar = e.target.checked;
  loadAporteSugestao();
});
document.getElementById('aporte-incluir-fora').addEventListener('change', (e) => {
  state.aporteFilters.incluirForaDaCarteira = e.target.checked;
  loadAporteSugestao();
});

// Autenticacao
document.getElementById('login-form').addEventListener('submit', handleLoginSubmit);
document.getElementById('register-form').addEventListener('submit', handleRegisterSubmit);
document.getElementById('btn-logout').addEventListener('click', handleLogout);
document.getElementById('btn-fill-demo').addEventListener('click', () => {
  switchAuthMode('login');
  document.getElementById('login-identifier').value = 'demo@candinvest.com';
  document.getElementById('login-password').value = 'candinvest123';
});

// Modal Adicionar / Importar & Drag-and-Drop
document.getElementById('btn-close-assets-modal').addEventListener('click', closeAssetsModal);
document.getElementById('quick-add-form').addEventListener('submit', handleQuickAddSubmit);
document.getElementById('qa-ticker').addEventListener('input', (e) => {
  e.target.value = e.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '');
});

const dropzone = document.getElementById('import-dropzone');
const smartFileInput = document.getElementById('smart-import-file');
dropzone.addEventListener('click', () => smartFileInput.click());
smartFileInput.addEventListener('change', (e) => handleSmartImportFile(e.target.files[0]));

['dragenter', 'dragover'].forEach(evt => {
  dropzone.addEventListener(evt, (e) => {
    e.preventDefault();
    dropzone.classList.add('dragover');
  });
});
['dragleave', 'drop'].forEach(evt => {
  dropzone.addEventListener(evt, (e) => {
    e.preventDefault();
    dropzone.classList.remove('dragover');
  });
});
dropzone.addEventListener('drop', (e) => {
  const file = e.dataTransfer?.files?.[0];
  if (file) handleSmartImportFile(file);
});

document.getElementById('btn-reset-import').addEventListener('click', resetImportStage);
document.getElementById('btn-confirm-import').addEventListener('click', confirmSmartImport);

// Topbar, Detalhe do Ativo, PDF e Ze IA
document.getElementById('brand-home').addEventListener('click', () => {
  showHomeView();
  switchMainTab('overview');
});
document.getElementById('btn-back-home').addEventListener('click', showHomeView);
document.getElementById('btn-add-current-asset').addEventListener('click', (e) => {
  openAssetsModal('quick', e.currentTarget.dataset.prefillTicker || '');
});
document.getElementById('btn-refresh').addEventListener('click', loadAporteSugestao);
document.getElementById('btn-sync-market').addEventListener('click', syncMarketCatalog);

// Filtros da aba Oportunidades (busca, setor, ordenacao, limite, paginacao)
const oppSearchInput = document.getElementById('opp-search-input');
const oppSearchClear = document.getElementById('opp-search-clear');
oppSearchInput.addEventListener('input', (e) => {
  const val = e.target.value;
  state.oppFilters.busca = val;
  state.oppFilters.pagina = 1;
  oppSearchClear.classList.toggle('hidden', !val.trim());
  if (state.oppSearchDebounce) clearTimeout(state.oppSearchDebounce);
  state.oppSearchDebounce = setTimeout(loadOpportunitiesNow, 260);
});
oppSearchInput.addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    if (state.oppSearchDebounce) clearTimeout(state.oppSearchDebounce);
    state.oppFilters.pagina = 1;
    loadOpportunitiesNow();
  }
});
oppSearchClear.addEventListener('click', () => {
  oppSearchInput.value = '';
  state.oppFilters.busca = '';
  state.oppFilters.pagina = 1;
  oppSearchClear.classList.add('hidden');
  loadOpportunitiesNow();
});
document.getElementById('opp-sector-select').addEventListener('change', (e) => {
  state.oppFilters.setor = e.target.value;
  state.oppFilters.pagina = 1;
  loadOpportunitiesNow();
});
document.getElementById('opp-sort-select').addEventListener('change', (e) => {
  state.oppFilters.ordenarPor = e.target.value;
  state.oppFilters.pagina = 1;
  loadOpportunitiesNow();
});
document.getElementById('opp-limit-select').addEventListener('change', (e) => {
  state.oppFilters.limite = Number(e.target.value);
  state.oppFilters.pagina = 1;
  loadOpportunitiesNow();
});
document.getElementById('opp-prev-page').addEventListener('click', () => {
  if (state.oppFilters.pagina > 1) {
    state.oppFilters.pagina -= 1;
    loadOpportunitiesNow();
  }
});
document.getElementById('opp-next-page').addEventListener('click', () => {
  const totalPages = Number(state.opportunitiesData?.totalPaginas || 1);
  if (state.oppFilters.pagina < totalPages) {
    state.oppFilters.pagina += 1;
    loadOpportunitiesNow();
  }
});
document.getElementById('btn-explain').addEventListener('click', generatePortfolioExplain);
document.getElementById('btn-close-explain').addEventListener('click', () => {
  document.getElementById('ai-explain-box').classList.add('hidden');
});
document.getElementById('btn-cancel-pdf').addEventListener('click', () => {
  document.getElementById('pdf-review-panel').classList.add('hidden');
});
document.getElementById('pdf-confirm-form').addEventListener('submit', confirmPdfFundamentals);
document.getElementById('pdf-file').addEventListener('change', (e) => uploadPdfForReview(e.target.files[0]));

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

initAuthSession();
