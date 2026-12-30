/* ==========================================================================
   CandInvest — Frontend Modular (Auth, Mascara BRL, Abas, Importacao & Ze IA)
   ========================================================================== */

const brl = (v) => Number(v || 0).toLocaleString('pt-BR', { style: 'currency', currency: 'BRL' });
const usd = (v) => 'US$ ' + Number(v || 0).toLocaleString('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const fmtMoney = (v, moeda) => String(moeda || 'BRL').toUpperCase() === 'USD' ? usd(v) : brl(v);
const pct = (v) => `${Number(v || 0).toFixed(2).replace('.', ',')}%`;

const ASSET_CLASS_META = {
  ACAO:          { label: 'Ações B3',        color: '#d4af6a' },
  FII:           { label: 'FIIs',            color: '#10b981' },
  GLOBAL:        { label: 'Global',          color: '#38bdf8' },
  ETF:           { label: 'ETFs',            color: '#a78bfa' },
  BDR:           { label: 'BDRs',            color: '#2dd4bf' },
  RENDA_FIXA:    { label: 'Renda Fixa',      color: '#f59e0b' },
  TESOURO_SELIC: { label: 'Tesouro / Selic', color: '#22d3ee' },
  FUNDO:         { label: 'Fundos',          color: '#fb7185' }
};

const METAS_CLASS_ORDER = [
  'ACAO', 'FII', 'ETF', 'BDR', 'RENDA_FIXA', 'TESOURO_SELIC', 'FUNDO', 'GLOBAL'
];

const state = {
  user: null,
  activeTab: 'overview',
  activePortfolioSubTab: 'resumo',
  portfolioFilter: 'ALL',
  portfolioSearch: '',
  aporteCents: 100000, // R$ 1.000,00
  aporteFilters: {
    tiposAtivo: ['TODOS'],
    modoAlocacao: 'HIBRIDO',
    qtdOpcoes: 5,
    ordenarPor: 'SCORE',
    apenasComprar: true,
    incluirForaDaCarteira: true
  },
  aporteData: null,
  portfolioData: null,
  sqlRows: [],
  evolutionPeriod: {
    overview: '1A',
    resumo: '1A',
    rentabilidade: '1A'
  },
  evolutionCache: {},
  proventosData: null,
  metasData: null,
  metasDraft: {},
  irData: null,
  atividadeData: null,
  atividadeFilter: 'ALL',
  atividadeSearch: '',
  batchItems: [],
  qaCurrency: 'BRL',
  qaQuickQuote: null,
  qaQuoteDebounce: null,
  qaAutocompleteDebounce: null,
  zePanelOpen: false,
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

function normalizeAssetClassKey(rawType, moeda) {
  const m = String(moeda || '').toUpperCase();
  const key = String(rawType || '').toUpperCase();
  if (key === 'GLOBAL' || key === 'STOCK_US' || key === 'ETF_US' || key === 'REIT_US' || key === 'REIT' || (m === 'USD' && key !== 'BDR')) {
    return 'GLOBAL';
  }
  if (key.startsWith('FII')) return 'FII';
  if (key === 'ACAO' || key === 'ACOES') return 'ACAO';
  if (key === 'ETF') return 'ETF';
  if (key === 'BDR') return 'BDR';
  if (key === 'TESOURO_SELIC' || key === 'TESOURO') return 'TESOURO_SELIC';
  if (key === 'RENDA_FIXA') return 'RENDA_FIXA';
  if (key === 'FUNDO' || key === 'FUNDOS') return 'FUNDO';
  return 'ACAO';
}

function resolveAssetCurrency(obj, fallbackType) {
  const m = String(obj?.moeda || obj?.currency || '').trim().toUpperCase();
  if (m === 'USD') return 'USD';
  const rawType = String(obj?.tipoAtivo || obj?.assetType || fallbackType || '').trim().toUpperCase();
  if (rawType === 'GLOBAL' || rawType.endsWith('_US')) return 'USD';
  return 'BRL';
}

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
    GLOBAL: 'Global',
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
  if (tabName === 'portfolio') {
    switchPortfolioSubTab(state.activePortfolioSubTab || 'resumo');
  }
}

function switchPortfolioSubTab(subTab) {
  state.activePortfolioSubTab = subTab;
  document.querySelectorAll('[data-port-subtab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.portSubtab === subTab);
  });
  ['resumo', 'posicoes', 'proventos', 'rentabilidade', 'metas', 'ir', 'atividade'].forEach(id => {
    const pane = document.getElementById(`port-pane-${id}`);
    if (pane) pane.classList.toggle('hidden', id !== subTab);
  });

  if (subTab === 'resumo') {
    renderPortfolioResumo();
    loadEvolutionForScope('resumo');
    if (!state.proventosData) loadProventosAgenda();
  } else if (subTab === 'posicoes') {
    renderPortfolioTable();
  } else if (subTab === 'proventos') {
    loadProventosAgenda();
  } else if (subTab === 'rentabilidade') {
    loadEvolutionForScope('rentabilidade');
  } else if (subTab === 'metas') {
    loadMetasCarteira();
  } else if (subTab === 'ir') {
    loadImpostoRenda();
  } else if (subTab === 'atividade') {
    loadAtividadeCarteira();
  }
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
    const [summaryRes, sqlRes] = await Promise.all([
      apiFetch('/api/carteira/resumo?moeda=BRL'),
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

    document.getElementById('tab-port-count').textContent = String((data.assets || []).length);
    const fxNote = data.fxRateUsdBrl ? ` · USD/BRL ${Number(data.fxRateUsdBrl).toFixed(2).replace('.', ',')}` : '';
    document.getElementById('portfolio-aporte-hint').textContent =
      `Gestão patrimonial, proventos, rentabilidade, metas e IR${fxNote}`;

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
  if (!previewBox) return;

  const valor = Math.max(0, state.aporteCents / 100).toFixed(2);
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
  const alloc = d?.allocationByClassPct || {};
  const alerts = Array.isArray(d?.concentrationAlerts) ? d.concentrationAlerts : [];
  document.getElementById('macro-line').textContent =
    `Bazin 6% + NTN-B ${pct(d.ntnbRealRatePct)} · Selic ${pct(d.selicNominalPct)} · Acoes ${pct(alloc.Acoes)} / FIIs ${pct(alloc.FIIs)}`;

  document.getElementById('alerts-box').innerHTML = alerts.length
    ? `<div class="alert-banner"><strong>Alerta de Concentracao:</strong> ${escapeHtml(alerts.join(' · '))}</div>`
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

function computeAllocationSlices(d) {
  const assets = Array.isArray(d?.assets) ? d.assets : [];
  const totalsByClass = {};
  let grandTotal = 0;

  assets.forEach(a => {
    const cls = normalizeAssetClassKey(a.tipoAtivo || a.assetType, a.moeda || a.currency);
    const val = Number(a.currentValue != null ? a.currentValue : (Number(a.quantity || 0) * Number(a.currentPrice || 0)));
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

function renderInteractiveDonut(containerEl, slices, totalValue, opts = {}) {
  if (!containerEl) return;
  if (!slices || !slices.length || totalValue <= 0) {
    containerEl.innerHTML = `<div class="helper-banner" style="margin:0;">Sem posições valorizadas para exibir na rosca de alocação.</div>`;
    return;
  }

  const uid = opts.idPrefix || `donut-${Math.random().toString(36).slice(2, 8)}`;
  const radius = 74;
  const cx = 105;
  const cy = 105;
  const circumference = 2 * Math.PI * radius;
  const defaultClassesText = `${slices.length} ${slices.length === 1 ? 'classe' : 'classes'}`;

  let cumulativeFraction = 0;
  const circlesHtml = slices.map((s) => {
    const frac = Math.max(0.002, s.pct / 100);
    const dashLen = frac * circumference;
    const gap = slices.length > 1 ? Math.min(2.4, dashLen * 0.15) : 0;
    const segLen = Math.max(1, dashLen - gap);
    const dashOffset = -cumulativeFraction * circumference;
    cumulativeFraction += frac;

    return `
      <circle
        class="donut-slice"
        data-slice-key="${escapeHtml(s.key)}"
        cx="${cx}" cy="${cy}" r="${radius}"
        fill="transparent"
        stroke="${s.color}"
        stroke-width="24"
        stroke-dasharray="${segLen.toFixed(2)} ${(circumference - segLen).toFixed(2)}"
        stroke-dashoffset="${dashOffset.toFixed(2)}"
        transform="rotate(-90 ${cx} ${cy})"
      />
    `;
  }).join('');

  const legendHtml = slices.map(s => `
    <div class="donut-legend-row" data-slice-key="${escapeHtml(s.key)}">
      <div class="donut-legend-left">
        <span class="donut-color-dot" style="background:${s.color}"></span>
        <span class="donut-legend-name">${escapeHtml(s.label)}</span>
      </div>
      <div class="donut-legend-right">
        <span class="donut-legend-val">${brl(s.value)}</span>
        <span class="donut-legend-pct">${pct(s.pct)}</span>
      </div>
    </div>
  `).join('');

  containerEl.innerHTML = `
    <div class="donut-layout" id="${uid}">
      <div class="donut-svg-wrap">
        <svg class="donut-svg" viewBox="0 0 210 210" aria-label="Alocação por classe">
          <circle cx="${cx}" cy="${cy}" r="${radius}" fill="transparent" stroke="rgba(255,255,255,0.05)" stroke-width="24" />
          ${circlesHtml}
        </svg>
        <div class="donut-center">
          <div class="donut-center-label" data-donut-label>Patrimônio Total</div>
          <div class="donut-center-value tabular" data-donut-value>${brl(totalValue)}</div>
          <div class="donut-center-sub tabular" data-donut-sub>${defaultClassesText}</div>
        </div>
      </div>
      <div class="donut-legend-list">${legendHtml}</div>
    </div>
  `;

  const root = containerEl.querySelector(`#${uid}`);
  const svg = root.querySelector('.donut-svg');
  const labelEl = root.querySelector('[data-donut-label]');
  const valueEl = root.querySelector('[data-donut-value]');
  const subEl = root.querySelector('[data-donut-sub]');
  const sliceMap = Object.fromEntries(slices.map(s => [s.key, s]));

  const activate = (key) => {
    const s = sliceMap[key];
    if (!s) return;
    svg.classList.add('has-hover');
    root.querySelectorAll('.donut-slice').forEach(el => {
      const active = el.dataset.sliceKey === key;
      el.classList.toggle('is-active', active);
      el.setAttribute('stroke-width', active ? '30' : '24');
    });
    root.querySelectorAll('.donut-legend-row').forEach(el => {
      el.classList.toggle('is-active', el.dataset.sliceKey === key);
    });
    labelEl.textContent = s.label;
    valueEl.textContent = pct(s.pct);
    subEl.textContent = brl(s.value);
    subEl.style.color = s.color;
  };

  const reset = () => {
    svg.classList.remove('has-hover');
    root.querySelectorAll('.donut-slice').forEach(el => {
      el.classList.remove('is-active');
      el.setAttribute('stroke-width', '24');
    });
    root.querySelectorAll('.donut-legend-row').forEach(el => {
      el.classList.remove('is-active');
    });
    labelEl.textContent = 'Patrimônio Total';
    valueEl.textContent = brl(totalValue);
    subEl.textContent = defaultClassesText;
    subEl.style.color = 'var(--gold-bright)';
  };

  root.querySelectorAll('[data-slice-key]').forEach(el => {
    el.addEventListener('mouseenter', () => activate(el.dataset.sliceKey));
    el.addEventListener('mouseleave', reset);
  });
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
  renderInteractiveDonut(document.getElementById('overview-donut-slot'), slices, total, { idPrefix: 'overview-donut' });
}

/* ==========================================================================
   4b. Evolucao Patrimonial & Rentabilidade (GET /api/carteira/evolucao)
   ========================================================================== */

async function loadEvolutionForScope(scope) {
  if (!state.user) return;
  const period = state.evolutionPeriod[scope] || '1A';
  let data = state.evolutionCache[period];

  if (!data) {
    try {
      const res = await apiFetch(`/api/carteira/evolucao?periodo=${encodeURIComponent(period)}&moeda=BRL`);
      if (res.ok) {
        data = await res.json();
        state.evolutionCache[period] = data;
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

  if (scope === 'overview') {
    updateDeltaBadge('overview-evo-delta');
    drawEvolutionChart('overview-evolution-chart', rawSeries);
  } else if (scope === 'resumo') {
    updateDeltaBadge('port-resumo-evo-delta');
    drawEvolutionChart('port-resumo-evolution-chart', rawSeries);
  } else if (scope === 'rentabilidade') {
    renderRentabilidadeTab(data, rawSeries, period);
  }
}

function normalizeEvolutionSeries(rawSeries) {
  return (Array.isArray(rawSeries) ? rawSeries : [])
    .map((p, idx) => {
      const patrimonio = parseChartNumber(p?.patrimonio ?? p?.valorAtual ?? p?.value ?? p?.total);
      const custo = parseChartNumber(p?.custo ?? p?.custoTotal ?? p?.investido ?? p?.cost);
      const lucroRaw = parseChartNumber(p?.lucroPrejuizo ?? p?.resultado ?? p?.pnl);
      const rentRaw = parseChartNumber(p?.rentabilidadePct ?? p?.retornoPct ?? p?.returnPct);
      const dt = parseChartDate(p?.date ?? p?.data ?? p?.label);
      const safeCusto = Number.isFinite(custo) ? custo : 0;
      const lucroPrejuizo = Number.isFinite(lucroRaw) ? lucroRaw : (patrimonio - safeCusto);
      const rentabilidadePct = Number.isFinite(rentRaw)
        ? rentRaw
        : (safeCusto > 0 ? ((patrimonio - safeCusto) / safeCusto) * 100 : 0);
      return { idx, patrimonio, custo: safeCusto, lucroPrejuizo, rentabilidadePct, dt };
    })
    .filter(p => Number.isFinite(p.patrimonio));
}

function drawEvolutionChart(containerId, rawSeries) {
  const box = document.getElementById(containerId);
  if (!box) return;
  const pts = normalizeEvolutionSeries(rawSeries);
  if (!pts.length) {
    box.innerHTML = '<div class="chart-empty">Sem dados históricos de evolução para este período.</div>';
    return;
  }

  const w = 680, h = 250, padL = 74, padR = 20, padT = 22, padB = 34;
  const allVals = pts.flatMap(p => [p.patrimonio, p.custo]).filter(v => Number.isFinite(v));
  let minV = Math.min(...allVals);
  let maxV = Math.max(...allVals);
  if (maxV - minV < 1) {
    minV = Math.max(0, minV * 0.9);
    maxV = maxV * 1.1 || 100;
  } else {
    const pad = (maxV - minV) * 0.12;
    minV = Math.max(0, minV - pad);
    maxV = maxV + pad;
  }

  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const xOf = (i) => pts.length === 1 ? padL + plotW / 2 : padL + (i / (pts.length - 1)) * plotW;
  const yOf = (v) => padT + (1 - (v - minV) / Math.max(0.0001, maxV - minV)) * plotH;

  const coords = pts.map((p, i) => ({
    x: xOf(i),
    yPat: yOf(p.patrimonio),
    yCost: yOf(p.custo),
    patrimonio: p.patrimonio,
    custo: p.custo,
    lucroPrejuizo: p.lucroPrejuizo,
    rentabilidadePct: p.rentabilidadePct,
    dateShort: p.dt.short,
    dateFull: p.dt.full
  }));

  let yGridHtml = '';
  for (let t = 0; t <= 4; t++) {
    const ratio = t / 4;
    const tickVal = maxV - ratio * (maxV - minV);
    const ty = padT + ratio * plotH;
    yGridHtml += `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="${t === 4 ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">${brl(tickVal)}</text>
    `;
  }

  const xStep = Math.max(1, Math.floor((coords.length - 1) / 5));
  const xIndices = new Set([0, coords.length - 1]);
  for (let i = xStep; i < coords.length - 1; i += xStep) {
    if (coords.length - 1 - i >= Math.max(1, Math.floor(xStep / 2))) xIndices.add(i);
  }
  const xLabelsHtml = [...xIndices].sort((a, b) => a - b).map(i => {
    const c = coords[i];
    return `<text x="${c.x.toFixed(1)}" y="${h - 10}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(c.dateShort)}</text>`;
  }).join('');

  const patPath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.yPat.toFixed(1)}`).join(' ');
  const costPath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.yCost.toFixed(1)}`).join(' ');
  const areaPath = coords.length > 1
    ? `${patPath} L${coords[coords.length - 1].x.toFixed(1)},${h - padB} L${coords[0].x.toFixed(1)},${h - padB} Z`
    : '';

  const hitTargets = coords.map((c, i) => `
    <circle cx="${c.x.toFixed(1)}" cy="${c.yPat.toFixed(1)}" r="${coords.length > 35 ? 2.4 : 3.6}" fill="#d4af6a" stroke="#0b0e11" stroke-width="1.3"/>
    <circle cx="${c.x.toFixed(1)}" cy="${c.yPat.toFixed(1)}" r="11" fill="transparent" style="cursor:crosshair" data-idx="${i}"/>
  `).join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%" preserveAspectRatio="none">
      <defs>
        <linearGradient id="${containerId}-grad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#d4af6a" stop-opacity="0.26"/>
          <stop offset="100%" stop-color="#d4af6a" stop-opacity="0.0"/>
        </linearGradient>
      </defs>
      ${yGridHtml}
      ${xLabelsHtml}
      <line x1="${padL}" y1="${padT}" x2="${padL}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
      <line x1="${padL}" y1="${h - padB}" x2="${w - padR}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
      ${areaPath ? `<path d="${areaPath}" fill="url(#${containerId}-grad)"/>` : ''}
      ${coords.length > 1 ? `<path d="${costPath}" fill="none" stroke="#64748b" stroke-width="1.7" stroke-dasharray="5,4"/>` : ''}
      ${coords.length > 1 ? `<path d="${patPath}" fill="none" stroke="#d4af6a" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      ${hitTargets}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, coords, (c) => {
    const pos = c.lucroPrejuizo >= 0;
    const sign = pos ? '+' : '';
    const color = pos ? '#2dd4a0' : '#ef6b6b';
    return `
      <div><strong>${escapeHtml(c.dateFull)}</strong></div>
      <div>Patrimônio: <strong>${brl(c.patrimonio)}</strong></div>
      <div style="color:#94a3b8">Custo: ${brl(c.custo)}</div>
      <div style="color:${color}">Lucro/Prejuízo: ${sign}${brl(c.lucroPrejuizo)}</div>
      <div style="color:${color}">Rentabilidade: ${sign}${c.rentabilidadePct.toFixed(2).replace('.', ',')}%</div>
    `;
  });
}

function drawReturnChart(containerId, rawSeries) {
  const box = document.getElementById(containerId);
  if (!box) return;
  const pts = normalizeEvolutionSeries(rawSeries);
  if (!pts.length) {
    box.innerHTML = '<div class="chart-empty">Sem dados de rentabilidade para este período.</div>';
    return;
  }

  const w = 680, h = 250, padL = 62, padR = 20, padT = 22, padB = 34;
  const vals = pts.map(p => p.rentabilidadePct);
  let minV = Math.min(0, ...vals);
  let maxV = Math.max(0, ...vals);
  if (maxV - minV < 1) {
    minV -= 2;
    maxV += 2;
  } else {
    const pad = (maxV - minV) * 0.14;
    minV -= pad;
    maxV += pad;
  }

  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const xOf = (i) => pts.length === 1 ? padL + plotW / 2 : padL + (i / (pts.length - 1)) * plotW;
  const yOf = (v) => padT + (1 - (v - minV) / Math.max(0.0001, maxV - minV)) * plotH;
  const yZero = yOf(0);

  const coords = pts.map((p, i) => ({
    x: xOf(i),
    y: yOf(p.rentabilidadePct),
    patrimonio: p.patrimonio,
    custo: p.custo,
    lucroPrejuizo: p.lucroPrejuizo,
    rentabilidadePct: p.rentabilidadePct,
    dateShort: p.dt.short,
    dateFull: p.dt.full
  }));

  let yGridHtml = '';
  for (let t = 0; t <= 4; t++) {
    const ratio = t / 4;
    const tickVal = maxV - ratio * (maxV - minV);
    const ty = padT + ratio * plotH;
    yGridHtml += `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="${t === 4 ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">${tickVal >= 0 ? '+' : ''}${tickVal.toFixed(1).replace('.', ',')}%</text>
    `;
  }

  const xStep = Math.max(1, Math.floor((coords.length - 1) / 5));
  const xIndices = new Set([0, coords.length - 1]);
  for (let i = xStep; i < coords.length - 1; i += xStep) {
    if (coords.length - 1 - i >= Math.max(1, Math.floor(xStep / 2))) xIndices.add(i);
  }
  const xLabelsHtml = [...xIndices].sort((a, b) => a - b).map(i => {
    const c = coords[i];
    return `<text x="${c.x.toFixed(1)}" y="${h - 10}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(c.dateShort)}</text>`;
  }).join('');

  const linePath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const hitTargets = coords.map((c, i) => `
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="${coords.length > 35 ? 2.4 : 3.6}" fill="${c.rentabilidadePct >= 0 ? '#2dd4a0' : '#ef6b6b'}" stroke="#0b0e11" stroke-width="1.3"/>
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="11" fill="transparent" style="cursor:crosshair" data-idx="${i}"/>
  `).join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%" preserveAspectRatio="none">
      ${yGridHtml}
      ${xLabelsHtml}
      <line x1="${padL}" y1="${yZero.toFixed(1)}" x2="${w - padR}" y2="${yZero.toFixed(1)}" stroke="rgba(255,255,255,0.28)" stroke-dasharray="4,4" stroke-width="1.2"/>
      ${coords.length > 1 ? `<path d="${linePath}" fill="none" stroke="#2dd4a0" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      ${hitTargets}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, coords, (c) => {
    const pos = c.lucroPrejuizo >= 0;
    const sign = pos ? '+' : '';
    const color = pos ? '#2dd4a0' : '#ef6b6b';
    return `
      <div><strong>${escapeHtml(c.dateFull)}</strong></div>
      <div style="color:${color}">Retorno Acumulado: <strong>${sign}${c.rentabilidadePct.toFixed(2).replace('.', ',')}%</strong></div>
      <div style="color:${color}">Lucro/Prejuízo: ${sign}${brl(c.lucroPrejuizo)}</div>
      <div style="color:#94a3b8">Patrimônio: ${brl(c.patrimonio)} · Custo: ${brl(c.custo)}</div>
    `;
  });
}

function renderRentabilidadeTab(data, rawSeries, period) {
  const kpiEl = document.getElementById('rentabilidade-kpis');
  const pts = normalizeEvolutionSeries(rawSeries);
  const last = pts.length ? pts[pts.length - 1] : null;
  const d = state.portfolioData || {};

  const patAtual = data?.patrimonioAtual != null ? Number(data.patrimonioAtual) : (last ? last.patrimonio : Number(d.totalCurrentValue || 0));
  const custoAtual = data?.custoAtual != null ? Number(data.custoAtual) : (last ? last.custo : Number(d.totalInvested || 0));
  const lucro = last ? last.lucroPrejuizo : (patAtual - custoAtual);
  const rentPct = last ? last.rentabilidadePct : (custoAtual > 0 ? ((patAtual - custoAtual) / custoAtual) * 100 : Number(d.totalProfitLossPct || 0));
  const varPeriodo = data?.variacaoPeriodoPct != null ? Number(data.variacaoPeriodoPct) : rentPct;
  const sign = lucro >= 0 ? '+' : '';

  if (kpiEl) {
    kpiEl.innerHTML = [
      { label: 'Patrimônio Atual', value: brl(patAtual), cls: '', sub: `Custo aplicado: ${brl(custoAtual)}` },
      { label: 'Lucro / Prejuízo', value: `${sign}${brl(lucro)}`, cls: lucro >= 0 ? 'positive' : 'negative', sub: 'Resultado acumulado das posições' },
      { label: 'Rentabilidade Acumulada', value: `${rentPct >= 0 ? '+' : ''}${pct(rentPct)}`, cls: rentPct >= 0 ? 'positive' : 'negative', sub: `Sobre capital investido` },
      { label: `Variação no Período (${period})`, value: `${varPeriodo >= 0 ? '+' : ''}${pct(varPeriodo)}`, cls: varPeriodo >= 0 ? 'positive' : 'negative', sub: 'Oscilação patrimonial na janela' }
    ].map(k => `
      <div class="card kpi-card">
        <div class="kpi-label">${k.label}</div>
        <div class="kpi-value ${k.cls}">${k.value}</div>
        <div class="kpi-sub">${k.sub}</div>
      </div>
    `).join('');
  }

  drawEvolutionChart('rentabilidade-evo-chart', rawSeries);
  drawReturnChart('rentabilidade-return-chart', rawSeries);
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
      extVal += Number(a.currentValue != null ? a.currentValue : (Number(a.quantity || 0) * Number(a.currentPrice || 0)));
    }
  });
  const extPct = totalVal > 0 ? (extVal / totalVal) * 100 : 0;

  kpiEl.innerHTML = [
    { label: 'Patrimônio Total', value: brl(totalVal), cls: '', sub: `Custo fiscal: ${brl(d.totalInvested)}` },
    { label: 'Resultado Acumulado', value: `${pnlSign}${brl(d.totalProfitLoss)}`, cls: Number(d.totalInvested) === 0 ? '' : (pnlPos ? 'positive' : 'negative'), sub: `${pnlSign}${pct(d.totalProfitLossPct)} sobre o custo` },
    { label: 'Proventos (12m)', value: brl(prov12m), cls: prov12m > 0 ? 'positive' : '', sub: `Yield on Cost 12m: ${pct(yoc12m)}` },
    { label: 'Exposição Exterior', value: pct(extPct), cls: '', sub: `${brl(extVal)} em Global / BDRs` }
  ].map(k => `
    <div class="card kpi-card">
      <div class="kpi-label">${k.label}</div>
      <div class="kpi-value ${k.cls}">${k.value}</div>
      <div class="kpi-sub">${k.sub}</div>
    </div>
  `).join('');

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
    renderInteractiveDonut(document.getElementById('port-resumo-donut-slot'), slices, total, { idPrefix: 'resumo-donut' });
  }

  if (maioresEl) {
    if (!assets.length) {
      maioresEl.innerHTML = `<div class="helper-banner" style="margin:0;">Nenhuma posição cadastrada ainda.</div>`;
    } else {
      const sorted = [...assets]
        .map(a => {
          const val = Number(a.currentValue != null ? a.currentValue : (Number(a.quantity || 0) * Number(a.currentPrice || 0)));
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
                  <strong>${brl(a._val)}</strong>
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
  try {
    const res = await apiFetch('/api/carteira/proventos-agenda?moeda=BRL');
    if (res.ok) {
      state.proventosData = await res.json();
    } else if (!silent) {
      state.proventosData = { totalRecebido12m: 0, mediaMensal12m: 0, yieldOnCost12mPct: 0, proximosProventos: [], historicoRecebidos: [], porAtivo: [] };
    }
  } catch (_) {
    if (!silent) {
      state.proventosData = { totalRecebido12m: 0, mediaMensal12m: 0, yieldOnCost12mPct: 0, proximosProventos: [], historicoRecebidos: [], porAtivo: [] };
    }
  }
  renderPortfolioResumo();
  if (!silent) renderProventosTab();
}

function renderProventosTab() {
  const data = state.proventosData || {};
  const kpiEl = document.getElementById('proventos-kpis');
  const agendaEl = document.getElementById('proventos-agenda-list');
  const tbody = document.getElementById('proventos-por-ativo-body');

  if (kpiEl) {
    kpiEl.innerHTML = [
      { label: 'Total Recebido (12m)', value: brl(data.totalRecebido12m || 0), cls: Number(data.totalRecebido12m) > 0 ? 'positive' : '', sub: 'Dividendos, JCP e rendimentos de FIIs' },
      { label: 'Média Mensal (12m)', value: `${brl(data.mediaMensal12m || 0)}/mês`, cls: Number(data.mediaMensal12m) > 0 ? 'positive' : '', sub: 'Fluxo médio mensal de renda passiva' },
      { label: 'Yield on Cost (12m)', value: pct(data.yieldOnCost12mPct || 0), cls: 'positive', sub: 'Proventos 12m sobre custo médio investido' }
    ].map(k => `
      <div class="card kpi-card">
        <div class="kpi-label">${k.label}</div>
        <div class="kpi-value ${k.cls}">${k.value}</div>
        <div class="kpi-sub">${k.sub}</div>
      </div>
    `).join('');
  }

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
  drawDividendChart('proventos-history-chart', hist.map(h => ({
    date: h.dataPagamento || h.mes || h.month || h.date || h.data || h.label,
    amount: h.valorTotal ?? h.valor ?? h.total ?? h.amount ?? h.value ?? 0
  })), { moeda: data.moeda || 'BRL' });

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

  // Se nao houver metas ainda, inicializa com a alocacao atual ou padrao 50/50
  const sumDraft = METAS_CLASS_ORDER.reduce((acc, k) => acc + (Number(draft[k]) || 0), 0);
  if (sumDraft <= 0) {
    METAS_CLASS_ORDER.forEach(k => { draft[k] = 0; });
    if (slices.length) {
      slices.forEach(s => { draft[s.key] = Number(s.pct.toFixed(2)); });
    } else {
      draft.ACAO = 50;
      draft.FII = 50;
    }
  } else {
    METAS_CLASS_ORDER.forEach(k => {
      if (draft[k] == null) draft[k] = 0;
    });
  }

  state.metasDraft = draft;
  state.metasActuals = actuals;

  const modoSel = document.getElementById('metas-modo-alocacao');
  if (modoSel) modoSel.value = state.aporteFilters.modoAlocacao || 'HIBRIDO';

  renderMetasEditor();

  const donutBox = document.getElementById('metas-donut-container');
  if (donutBox) {
    const alloc = computeAllocationSlices(state.portfolioData || {});
    renderInteractiveDonut(donutBox, alloc.slices, alloc.total, { idPrefix: 'metas-donut' });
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
    kpiEl.innerHTML = [
      {
        label: `Vendas Ações (${mesRef})`,
        value: brl(vendasAcoes),
        cls: statusCls,
        sub: `${pct(percUsado)} do limite de ${brl(limiteIsencao)} · ${statusTextMap[statusIsencao] || statusIsencao}`
      },
      {
        label: 'Saldo Restante de Isenção',
        value: brl(saldoRestante),
        cls: saldoRestante > 0 ? 'positive' : 'negative',
        sub: `Limite mensal Swing Trade Ações: ${brl(limiteIsencao)}`
      },
      {
        label: 'Lucro / Prejuízo no Mês',
        value: `${lucroTotal >= 0 ? '+' : ''}${brl(lucroTotal)}`,
        cls: lucroTotal > 0 ? 'positive' : (lucroTotal < 0 ? 'negative' : ''),
        sub: data?.fxRateUsdBrl ? `USD/BRL ref.: ${Number(data.fxRateUsdBrl).toFixed(2).replace('.', ',')}` : 'Consolidado por classe'
      },
      {
        label: 'Imposto Estimado (DARF 6015)',
        value: brl(impostoTotalEstimado),
        cls: impostoTotalEstimado > 0 ? 'negative' : '',
        sub: impostoTotalEstimado > 0 ? 'Apuração estimada para o mês' : 'Nenhum DARF devido no mês'
      }
    ].map(k => `
      <div class="card kpi-card">
        <div class="kpi-label">${k.label}</div>
        <div class="kpi-value ${k.cls}">${k.value}</div>
        <div class="kpi-sub">${k.sub}</div>
      </div>
    `).join('');
  }

  if (monthlyBody) {
    if (!porClasse.length) {
      monthlyBody.innerHTML = `<tr><td colspan="7" style="text-align:center; color:var(--muted); padding:22px;">Nenhuma venda apurada em ${escapeHtml(mesRef)}.</td></tr>`;
    } else {
      monthlyBody.innerHTML = porClasse.map(c => {
        const vendas = Number(c.totalVendasBrl ?? c.vendasBrl ?? 0);
        const lucro = Number(c.lucroPrejuizoLiquidoBrl ?? c.lucroPrejuizoBrl ?? 0);
        const darf = Number(c.impostoEstimadoBrl ?? 0);
        const isento = Boolean(c.isento);
        const aliq = Number(c.aliquotaReferenciaPct ?? c.aliquotaPct ?? 0);
        return `
          <tr>
            <td class="tabular"><strong>${escapeHtml(mesRef)}</strong></td>
            <td><span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(c.classe))}</span></td>
            <td class="num">${brl(vendas)}</td>
            <td class="num" style="color:${lucro >= 0 ? 'var(--buy)' : 'var(--avoid)'}">${lucro >= 0 ? '+' : ''}${brl(lucro)}</td>
            <td class="num">${pct(aliq)}</td>
            <td><span class="badge ${isento ? 'ISENTO' : 'ALERTA'}">${isento ? 'ISENTO' : 'TRIBUTÁVEL'}</span></td>
            <td class="num"><strong>${brl(darf)}</strong></td>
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
    const marginOrSpread = isFii
      ? `P/VP ${ev.pvpRatio ?? '—'}x · ${Number(ev.spreadOverNtnbPp || 0) >= 0 ? '+' : ''}${ev.spreadOverNtnbPp ?? 0} p.p.`
      : (isGlobal && !hasCeiling
        ? 'N/A'
        : `${Number(ev.safetyMarginPct || 0) >= 0 ? '+' : ''}${ev.safetyMarginPct ?? 0}%`);

    return `
      <tr class="clickable-row" data-open-ticker="${escapeHtml(a.ticker)}">
        <td><strong>${escapeHtml(a.ticker)}</strong><div class="cell-sub">${escapeHtml(a.sector || '')}</div></td>
        <td><span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(a.tipoAtivo || a.assetType))}</span></td>
        <td class="num">${a.quantity}</td>
        <td class="num">${fmtMoney(a.averagePrice, assetMoeda)}</td>
        <td class="num">${fmtMoney(a.currentPrice, assetMoeda)}</td>
        <td class="num"><strong>${brl(posVal)}</strong><div class="cell-sub">${pct(weightPct)}</div></td>
        <td class="num">${ceilingText}</td>
        <td class="num">${marginOrSpread}</td>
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
        if (isGlobal && !hasCeiling) {
          if (item.pl != null && Number.isFinite(Number(item.pl)) && Number(item.pl) > 0) {
            marginHtml = `<span style="color:var(--text-secondary)">P/L ${Number(item.pl).toFixed(1).replace('.', ',')}x</span>`;
          } else {
            marginHtml = '<span style="color:var(--muted)">N/A</span>';
          }
        } else if (item.margemSegurancaPct != null && Number.isFinite(Number(item.margemSegurancaPct))) {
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
   6. Modal "Adicionar Ativos" (Em Lote + Autocomplete + Cotacao Rapida + CSV)
   ========================================================================== */

function setQaCurrency(moeda) {
  const isUsd = String(moeda || 'BRL').toUpperCase() === 'USD';
  state.qaCurrency = isUsd ? 'USD' : 'BRL';
  const sym = isUsd ? 'US$' : 'R$';
  const prefixEl = document.getElementById('qa-currency-prefix');
  const labelEl = document.getElementById('qa-currency-label');
  if (prefixEl) prefixEl.textContent = sym;
  if (labelEl) labelEl.textContent = sym;
}

function hideQaQuickQuote() {
  state.qaQuickQuote = null;
  const wrap = document.getElementById('qa-quick-quote-wrap');
  const btn = document.getElementById('btn-use-last-quote');
  if (wrap) wrap.classList.add('hidden');
  if (btn) btn.textContent = '';
}

function hideQaAutocomplete() {
  const dd = document.getElementById('qa-autocomplete-list');
  if (dd) {
    dd.classList.add('hidden');
    dd.innerHTML = '';
  }
}

async function searchQaAutocomplete(query) {
  const q = String(query || '').trim();
  if (q.length < 1) {
    hideQaAutocomplete();
    return;
  }

  const dd = document.getElementById('qa-autocomplete-list');
  if (!dd) return;

  // Busca rapida em memoria + consulta ao catalogo B3/Global
  const qUp = q.toUpperCase();
  const localMatches = Object.values(state.oppItemsByTicker || {})
    .filter(it => {
      const tk = String(it.ticker || '').toUpperCase();
      const nm = String(it.name || '').toUpperCase();
      return tk.includes(qUp) || nm.includes(qUp);
    })
    .slice(0, 6);

  let results = localMatches;
  if (results.length < 5) {
    try {
      const res = await apiFetch(`/api/oportunidades?busca=${encodeURIComponent(q)}&limite=8&pagina=1`);
      if (res.ok) {
        const data = await res.json();
        const items = Array.isArray(data.items) ? data.items : [];
        items.forEach(it => {
          if (it?.ticker) state.oppItemsByTicker[String(it.ticker).toUpperCase()] = it;
        });
        if (items.length) results = items.slice(0, 8);
      }
    } catch (_) {}
  }

  if (!results.length) {
    hideQaAutocomplete();
    return;
  }

  dd.innerHTML = results.map(it => {
    const moeda = String(it.moeda || (normalizeAssetClassKey(it.tipoAtivo || it.assetType) === 'GLOBAL' ? 'USD' : 'BRL')).toUpperCase();
    const tipoLabel = formatTipoAtivoLabel(it.tipoAtivo || it.assetType);
    return `
      <button type="button" class="autocomplete-item" data-ac-ticker="${escapeHtml(it.ticker)}" data-ac-moeda="${escapeHtml(moeda)}">
        <div class="autocomplete-item-left">
          <strong>${escapeHtml(it.ticker)}</strong>
          <span class="autocomplete-item-name">${escapeHtml(it.name || '')}</span>
        </div>
        <div class="autocomplete-item-right">
          <span class="tipo-tag">${escapeHtml(tipoLabel)}</span>
          <span class="tipo-tag fora">${escapeHtml(moeda)}</span>
        </div>
      </button>
    `;
  }).join('');
  dd.classList.remove('hidden');
}

async function fetchQuickQuote(rawTicker) {
  const ticker = String(rawTicker || '').trim().toUpperCase();
  if (ticker.length < 2) {
    hideQaQuickQuote();
    return;
  }

  try {
    const res = await apiFetch(`/api/mercado/cotacao-rapida?ticker=${encodeURIComponent(ticker)}`);
    if (!res.ok) {
      hideQaQuickQuote();
      return;
    }
    const data = await res.json();
    const price = Number(data.price ?? data.preco ?? data.regularMarketPrice ?? 0);
    if (!Number.isFinite(price) || price <= 0) {
      hideQaQuickQuote();
      return;
    }
    // Confirma que o usuario ainda esta no mesmo ticker
    const currentVal = (document.getElementById('qa-ticker')?.value || '').trim().toUpperCase();
    if (currentVal !== ticker) return;

    const moeda = String(data.moeda || data.currency || state.qaCurrency || 'BRL').toUpperCase();
    setQaCurrency(moeda);
    state.qaQuickQuote = { ticker, price, moeda };

    const wrap = document.getElementById('qa-quick-quote-wrap');
    const btn = document.getElementById('btn-use-last-quote');
    if (wrap && btn) {
      const formatted = fmtMoney(price, moeda);
      btn.textContent = `Não lembra quanto pagou? Usar a última cotação (${formatted})`;
      wrap.classList.remove('hidden');
    }
  } catch (_) {
    hideQaQuickQuote();
  }
}

function renderBatchList() {
  const listEl = document.getElementById('qa-batch-list');
  const countEl = document.getElementById('qa-batch-count');
  const count = state.batchItems.length;

  if (countEl) {
    countEl.textContent = `${count} ${count === 1 ? 'ativo' : 'ativos'} na lista`;
  }
  if (!listEl) return;

  if (!count) {
    listEl.classList.add('hidden');
    listEl.innerHTML = '';
    return;
  }

  listEl.classList.remove('hidden');
  listEl.innerHTML = state.batchItems.map((it, idx) => `
    <div class="batch-row">
      <div class="batch-row-info">
        <span class="ticker-pill">${escapeHtml(it.ticker)}</span>
        <span>${it.quantity} × <strong>${fmtMoney(it.averagePrice, it.moeda)}</strong></span>
        ${it.dataOperacao ? `<span class="cell-sub">· ${escapeHtml(parseChartDate(it.dataOperacao).full)}</span>` : ''}
      </div>
      <button type="button" class="batch-row-remove" data-remove-batch="${idx}" aria-label="Remover ${escapeHtml(it.ticker)}">×</button>
    </div>
  `).join('');
}

function clearQaCurrentInputs() {
  const tickerEl = document.getElementById('qa-ticker');
  const qtyEl = document.getElementById('qa-quantity');
  const priceEl = document.getElementById('qa-avg-price');
  const dateEl = document.getElementById('qa-trade-date');
  if (tickerEl) tickerEl.value = '';
  if (qtyEl) qtyEl.value = '';
  if (priceEl) setMaskedCents(priceEl, 0);
  if (dateEl) dateEl.value = '';
  setQaCurrency('BRL');
  hideQaQuickQuote();
  hideQaAutocomplete();
}

function readAndValidateQaCurrentItem() {
  const ticker = (document.getElementById('qa-ticker')?.value || '').trim().toUpperCase();
  const rawQty = (document.getElementById('qa-quantity')?.value || '').trim().replace(',', '.');
  const quantity = Number(rawQty);
  const averagePrice = getMaskedDecimalValue(document.getElementById('qa-avg-price'));
  const dataOperacao = (document.getElementById('qa-trade-date')?.value || '').trim() || null;

  if (!ticker) {
    return { error: 'Informe o ticker do ativo (ex: ITUB4, MXRF11, AAPL).' };
  }
  if (!Number.isFinite(quantity) || quantity <= 0) {
    return { error: `Informe uma quantidade válida maior que zero para ${ticker}.` };
  }
  if (!Number.isFinite(averagePrice) || averagePrice <= 0) {
    return { error: `Informe o preço médio maior que zero para ${ticker} (ou use a última cotação).` };
  }
  return {
    item: {
      ticker,
      quantity,
      averagePrice,
      dataOperacao,
      moeda: state.qaCurrency || 'BRL'
    }
  };
}

function addCurrentQaItemToBatch() {
  hideModalFeedback();
  const res = readAndValidateQaCurrentItem();
  if (res.error) {
    showModalFeedback(res.error);
    return;
  }
  state.batchItems.push(res.item);
  renderBatchList();
  clearQaCurrentInputs();
  document.getElementById('qa-ticker')?.focus();
}

function openAssetsModal(mode = 'quick', prefillTicker = '') {
  document.getElementById('assets-modal').classList.remove('hidden');
  hideModalFeedback();
  hideQaAutocomplete();
  switchModalTab(mode);
  renderBatchList();

  if (prefillTicker) {
    const tk = prefillTicker.toUpperCase();
    document.getElementById('qa-ticker').value = tk;
    const cached = state.oppItemsByTicker[tk];
    if (cached) {
      setQaCurrency(cached.moeda || (normalizeAssetClassKey(cached.tipoAtivo || cached.assetType) === 'GLOBAL' ? 'USD' : 'BRL'));
    }
    fetchQuickQuote(tk);
    document.getElementById('qa-quantity').focus();
  } else if (mode === 'quick') {
    document.getElementById('qa-ticker').focus();
  }
}

function closeAssetsModal() {
  document.getElementById('assets-modal').classList.add('hidden');
  hideModalFeedback();
  hideQaAutocomplete();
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

  const itemsToSend = [...state.batchItems];
  const typedTicker = (document.getElementById('qa-ticker')?.value || '').trim();
  if (typedTicker) {
    const validated = readAndValidateQaCurrentItem();
    if (validated.error) {
      showModalFeedback(validated.error);
      return;
    }
    itemsToSend.push(validated.item);
  }

  if (!itemsToSend.length) {
    showModalFeedback('Preencha ao menos um ativo ou adicione itens à lista antes de salvar.');
    return;
  }

  const submitBtn = document.getElementById('btn-qa-submit');
  const prevLabel = submitBtn.textContent;
  submitBtn.disabled = true;
  submitBtn.textContent = `Salvando ${itemsToSend.length} ${itemsToSend.length === 1 ? 'ativo' : 'ativos'}...`;

  const payloadItems = itemsToSend.map(it => ({
    ticker: it.ticker,
    quantidade: it.quantity,
    precoMedio: it.averagePrice,
    dataOperacao: it.dataOperacao || null,
    moeda: it.moeda || 'BRL'
  }));

  try {
    const res = await apiFetch('/api/carteira/lote', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ items: payloadItems })
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      showModalFeedback(body.message || 'Erro ao salvar os ativos na carteira.');
      return;
    }

    state.batchItems = [];
    renderBatchList();
    clearQaCurrentInputs();
    closeAssetsModal();
    const procCount = body.totalRegistrados ?? body.totalProcessado ?? itemsToSend.length;
    const totalApl = body.totalAplicado != null ? ` (${brl(body.totalAplicado)} aplicado)` : '';
    showToast(body.message || `${procCount} ${procCount === 1 ? 'ativo salvo' : 'ativos salvos'} na sua carteira${totalApl}!`);

    showHomeView();
    state.activePortfolioSubTab = 'resumo';
    switchMainTab('portfolio');
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      showModalFeedback('Falha de comunicação ao salvar os ativos.');
    }
  } finally {
    submitBtn.disabled = false;
    submitBtn.textContent = prevLabel;
  }
}

/* Modal de Registrar Venda Rapida */
function openSellModal(ticker) {
  const tk = String(ticker || '').toUpperCase();
  const asset = (state.portfolioData?.assets || []).find(a => String(a.ticker).toUpperCase() === tk);
  const modal = document.getElementById('sell-modal');
  if (!modal) return;

  const isUsd = String(asset?.moeda || 'BRL').toUpperCase() === 'USD';
  const sym = isUsd ? 'US$' : 'R$';
  document.getElementById('sell-currency-label').textContent = sym;
  document.getElementById('sell-currency-prefix').textContent = sym;
  document.getElementById('sell-ticker').value = tk;
  document.getElementById('sell-quantity').value = asset?.quantity || '';
  setMaskedCents(document.getElementById('sell-price'), Math.round(Number(asset?.currentPrice || 0) * 100));
  document.getElementById('sell-date').value = new Date().toISOString().slice(0, 10);
  document.getElementById('sell-feedback').classList.add('hidden');
  document.getElementById('sell-modal-sub').textContent = asset
    ? `Posição atual: ${asset.quantity} cotas · PM ${fmtMoney(asset.averagePrice, asset.moeda)}`
    : 'Apuração de resultado mantendo o Preço Médio (RFB)';

  modal.classList.remove('hidden');
  document.getElementById('sell-quantity').focus();
}

function closeSellModal() {
  document.getElementById('sell-modal')?.classList.add('hidden');
}

async function handleSellSubmit(ev) {
  ev.preventDefault();
  const fb = document.getElementById('sell-feedback');
  fb.classList.add('hidden');

  const ticker = document.getElementById('sell-ticker').value.trim().toUpperCase();
  const quantity = Number(document.getElementById('sell-quantity').value.trim().replace(',', '.'));
  const unitPrice = getMaskedDecimalValue(document.getElementById('sell-price'));
  const tradeDate = document.getElementById('sell-date').value;

  if (!Number.isFinite(quantity) || quantity <= 0 || !Number.isFinite(unitPrice) || unitPrice <= 0) {
    fb.textContent = 'Informe quantidade e preço de venda válidos maiores que zero.';
    fb.classList.remove('hidden');
    return;
  }

  const btn = document.getElementById('btn-sell-submit');
  btn.disabled = true;
  try {
    const asset = (state.portfolioData?.assets || []).find(a => String(a.ticker).toUpperCase() === ticker);
    const res = await apiFetch('/api/carteira/operacoes', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        ticker,
        tipoOperacao: 'VENDA',
        tipoAtivo: asset?.tipoAtivo || asset?.assetType || 'ACAO',
        moeda: asset?.moeda || 'BRL',
        quantidade: quantity,
        precoUnitario: unitPrice,
        taxas: 0,
        dataOperacao: tradeDate,
        observacao: 'Venda registrada via Minha Carteira'
      })
    });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      fb.textContent = body.message || 'Não foi possível registrar a venda.';
      fb.classList.remove('hidden');
      return;
    }
    closeSellModal();
    const totalVenda = body.valorTotal != null ? ` (${fmtMoney(body.valorTotal, body.moeda)})` : '';
    showToast(body.message || `Venda de ${quantity} ${ticker} registrada${totalVenda}.`);
    await Promise.all([loadPortfolio(), loadOpportunitiesNow()]);
  } catch (err) {
    if (err.message !== 'NAO_AUTENTICADO') {
      fb.textContent = 'Erro de comunicação ao registrar venda.';
      fb.classList.remove('hidden');
    }
  } finally {
    btn.disabled = false;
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
    const spreadT10 = ev.spreadOverNtnbPp != null && Number.isFinite(Number(ev.spreadOverNtnbPp))
      ? `${Number(ev.spreadOverNtnbPp) >= 0 ? '+' : ''}${Number(ev.spreadOverNtnbPp).toFixed(2).replace('.', ',')} p.p.`
      : 'N/A';
    const pvpGlobal = ev.pvpRatio != null && Number(ev.pvpRatio) > 0
      ? `${Number(ev.pvpRatio).toFixed(2).replace('.', ',')}x`
      : 'N/A';
    const plGlobal = cachedOpp?.pl != null && Number(cachedOpp.pl) > 0
      ? `${Number(cachedOpp.pl).toFixed(1).replace('.', ',')}x`
      : 'N/A';
    specs = [
      { label: 'Cotacao Atual (USD)', val: fmtMoney(a.currentPrice, 'USD') },
      { label: 'Preco-Teto (Barsi)', val: 'N/A', sub: 'Teto Barsi 6% nao aplicado a ativos globais em USD' },
      { label: 'P/L (USD)', val: plGlobal },
      { label: 'ROE / Div.EBITDA', val: a.roePct != null && Number(a.roePct) > 0 ? `${pct(a.roePct)} · ${divEbitdaFmt}` : (divEbitdaFmt !== 'N/D' ? `N/D · ${divEbitdaFmt}` : 'N/D') },
      { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
      { label: 'Spread vs Treasury 10Y', val: spreadT10 },
      { label: 'P/VP', val: pvpGlobal },
      { label: 'Liquidez Diaria (USD)', val: a.dailyLiquidity > 0 ? fmtMoney(a.dailyLiquidity, 'USD') : 'N/D' },
      { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posicao Atual', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
    ];
  } else if (isFii) {
    const tetoAppFmt = fmtValMoney(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValMoney(tetoBarsi);
    const tetoCdiFmt = fmtValMoney(tetoAjustadoCdi);
    specs = [
      { label: 'Cotacao Atual', val: fmtMoney(a.currentPrice, assetMoeda) },
      { label: 'Teto Aplicavel (Tese)', val: tetoAppFmt, sub: unavailSub(tetoAppFmt) },
      { label: 'Teto Barsi (6%)', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'P/VP Atual', val: `${ev.pvpRatio ?? '—'}x` },
      { label: 'Spread vs NTN-B', val: `${Number(ev.spreadOverNtnbPp || 0) >= 0 ? '+' : ''}${ev.spreadOverNtnbPp ?? 0} p.p.` },
      { label: 'Dividend Yield (12m)', val: pct(a.dividendYield12mPct) },
      { label: 'Liquidez Diaria', val: fmtMoney(a.dailyLiquidity, assetMoeda) },
      { label: 'Vacancia', val: pct(a.vacancyRatePct) },
      { label: a.inPortfolio ? 'Seu Yield on Cost' : 'Posicao Atual', val: a.inPortfolio ? pct(a.yieldOnCostPct) : 'Fora da carteira' }
    ];
  } else {
    const tetoConsFmt = fmtValMoney(ev.applicableCeiling);
    const tetoBarsiFmt = fmtValMoney(tetoBarsi);
    const tetoCdiFmt = fmtValMoney(tetoAjustadoCdi);
    const grahamFmt = Number(ev.grahamNumber) > 0 ? fmtMoney(ev.grahamNumber, assetMoeda) : 'N/D';
    specs = [
      { label: 'Cotacao Atual', val: fmtMoney(a.currentPrice, assetMoeda) },
      { label: 'Teto Conservador', val: tetoConsFmt, sub: unavailSub(tetoConsFmt) },
      { label: 'Teto Barsi (6%)', val: tetoBarsiFmt, sub: unavailSub(tetoBarsiFmt) },
      { label: cdiLabel, val: tetoCdiFmt, sub: unavailSub(tetoCdiFmt) },
      { label: 'CDI Referencia', val: fmtValPct(cdiPct) },
      { label: 'Numero de Graham', val: grahamFmt, sub: unavailSub(grahamFmt) },
      { label: 'Margem de Seguranca', val: `${Number(ev.safetyMarginPct || 0) >= 0 ? '+' : ''}${ev.safetyMarginPct ?? 0}%` },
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

  document.getElementById('asset-detail-content').innerHTML = `
    <div class="card">
      <div class="detail-hero">
        <div>
          <div class="detail-title-row">
            <h2 class="detail-ticker">${escapeHtml(a.ticker)}</h2>
            <span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(tipoKey))}</span>
            <span class="badge ${verdict}">${badgeText}</span>
          </div>
          <div class="detail-subtitle">${escapeHtml(a.name || a.ticker)} · ${escapeHtml(a.sector || '—')}</div>
        </div>
        <div class="detail-price-box">
          <div class="detail-price">${heroPriceDisplay}</div>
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
          <span class="section-hint">${priceCeilingForChart > 0 ? `Teto Barsi: ${fmtMoney(priceCeilingForChart, assetMoeda)}` : ''}${avgPriceForChart > 0 ? ` · PM: ${fmtMoney(avgPriceForChart, assetMoeda)}` : ''}</span>
        </div>
        <div class="chart-legend">
          <span class="chart-legend-item"><i class="chart-legend-swatch" style="background:#d4af6a"></i>Preco (${currencySym})</span>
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
  `;

  drawPriceChart('price-chart-box', priceHistory, {
    tetoBarsi: priceCeilingForChart,
    avgPrice: avgPriceForChart,
    moeda: assetMoeda
  });
  drawDividendChart('div-chart-box', dividendHistory, {
    currentPrice: Number(a.currentPrice || 0),
    dy12mPct: a.dividendYield12mPct,
    moeda: assetMoeda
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
  const chartMoeda = (typeof opts === 'object' && opts.moeda) ? opts.moeda : 'BRL';
  const fmtCur = (v) => fmtMoney(v, chartMoeda);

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
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">${fmtCur(tickVal)}</text>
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
    <text x="${w - padR - 4}" y="${(tetoY - (labelOverlap && tetoY > avgY ? -11 : 4)).toFixed(1)}" fill="#2dd4a0" font-size="9.5" font-weight="600" text-anchor="end">Teto ${fmtCur(tetoBarsi)}</text>
  ` : '';

  const avgLineHtml = showAvg ? `
    <line x1="${padL}" y1="${avgY.toFixed(1)}" x2="${w - padR}" y2="${avgY.toFixed(1)}" stroke="#60a5fa" stroke-dasharray="4,4" stroke-width="1.4" opacity="0.9"/>
    <text x="${w - padR - 4}" y="${(avgY + (labelOverlap && avgY >= tetoY ? 12 : -4)).toFixed(1)}" fill="#60a5fa" font-size="9.5" font-weight="600" text-anchor="end">PM ${fmtCur(avgPrice)}</text>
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
    <text x="${clampX(maxPoint.x).toFixed(1)}" y="${Math.max(padT - 8, maxPoint.y - 9).toFixed(1)}" fill="#2dd4a0" font-size="9.5" font-weight="700" text-anchor="middle">Max ${fmtCur(maxPoint.val)}</text>
  `;
  const minCalloutHtml = (minPoint !== maxPoint) ? `
    <circle cx="${minPoint.x.toFixed(1)}" cy="${minPoint.y.toFixed(1)}" r="5.5" fill="none" stroke="#eb8c47" stroke-width="2"/>
    <text x="${clampX(minPoint.x).toFixed(1)}" y="${Math.min(h - padB - 4, minPoint.y + 15).toFixed(1)}" fill="#eb8c47" font-size="9.5" font-weight="700" text-anchor="middle">Min ${fmtCur(minPoint.val)}</text>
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
      <div>Preco: <strong>${fmtCur(c.val)}</strong></div>
      <div style="color:${c.varStartPct >= 0 ? '#2dd4a0' : '#ef6b6b'}">Var. periodo: ${sign12}${c.varStartPct.toFixed(2).replace('.', ',')}%</div>
      <div style="color:#b0bac5">vs anterior: ${signPrev}${c.varPrevPct.toFixed(2).replace('.', ',')}%</div>
    `;
  });
}

function drawDividendChart(containerId, rawDivs, opts = {}) {
  const box = document.getElementById(containerId);
  const currentPrice = parseChartNumber(opts.currentPrice);
  const dy12mPct = parseChartNumber(opts.dy12mPct);
  const chartMoeda = opts.moeda || 'BRL';
  const curSym = String(chartMoeda).toUpperCase() === 'USD' ? 'US$' : 'R$';
  const fmtCur = (v) => fmtMoney(v, chartMoeda);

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
      <text x="${padL - 8}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10" text-anchor="end">${curSym} ${tickVal.toFixed(2).replace('.', ',')}</text>
    `;
  }

  // Barras + valor na moeda do ativo diretamente acima de cada barra
  const compactBarVal = bars.length > 9;
  const rectsAndLabels = bars.map((b, i) => {
    const cx = b.x + b.barW / 2;
    const valText = compactBarVal
      ? `${curSym}${b.val.toFixed(2).replace('.', ',')}`
      : `${curSym} ${b.val.toFixed(2).replace('.', ',')}`;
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
      <div>Provento: <strong>${curSym} ${b.val.toFixed(4).replace('.', ',')}/cota</strong></div>
      <div style="color:#2dd4a0">Acumulado: ${fmtCur(b.runningSum)} (12m: ${fmtCur(b.total12m)})</div>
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

function openZePanel() {
  state.zePanelOpen = true;
  document.getElementById('ze-floating-panel')?.classList.remove('hidden');
  document.getElementById('ze-fab')?.classList.add('hidden');
  document.getElementById('ze-fab')?.setAttribute('aria-expanded', 'true');
  const messages = document.getElementById('ai-messages');
  if (messages) messages.scrollTop = messages.scrollHeight;
  document.getElementById('ai-input')?.focus();
}

function closeZePanel() {
  state.zePanelOpen = false;
  document.getElementById('ze-floating-panel')?.classList.add('hidden');
  document.getElementById('ze-fab')?.classList.remove('hidden');
  document.getElementById('ze-fab')?.setAttribute('aria-expanded', 'false');
}

function setAiFocus(ticker) {
  state.activeTickerContext = ticker;
  const badge = document.getElementById('ai-context-badge');
  if (badge) badge.textContent = ticker ? `Foco: ${ticker}` : 'Foco: Carteira';
  const fabLbl = document.getElementById('ze-fab-label');
  if (fabLbl) fabLbl.textContent = ticker ? `Zé IA · ${ticker}` : 'Zé IA · Carteira';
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
  const dot = document.getElementById('ze-fab-status-dot');
  if (sel && st.activeModel) {
    sel.value = st.activeModel;
  }
  if (st.geminiConnected) {
    btn.textContent = `✦ ${st.activeModel}`;
    btn.classList.add('connected');
    if (dot) {
      dot.classList.add('connected');
      dot.title = `Gemini ativo: ${st.activeModel}`;
    }
  } else {
    btn.textContent = '⚙ Gemini';
    btn.classList.remove('connected');
    if (dot) {
      dot.classList.remove('connected');
      dot.title = 'Modo local ativo (conecte Gemini se desejar)';
    }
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

  // Navegar direto para uma sub-aba de Minha Carteira (ex: Rebalancear -> Metas)
  const gotoPortSub = e.target.closest('[data-goto-port-subtab]');
  if (gotoPortSub) {
    showHomeView();
    state.activePortfolioSubTab = gotoPortSub.dataset.gotoPortSubtab;
    switchMainTab('portfolio');
    return;
  }

  // Sub-abas de Minha Carteira
  const portSubTab = e.target.closest('[data-port-subtab]');
  if (portSubTab) {
    switchPortfolioSubTab(portSubTab.dataset.portSubtab);
    return;
  }

  // Seletor de periodo do Grafico de Evolucao Patrimonial
  const evoPeriodBtn = e.target.closest('[data-evo-period]');
  if (evoPeriodBtn) {
    const scopeWrap = evoPeriodBtn.closest('[data-evo-scope]');
    const scope = scopeWrap?.dataset.evoScope || 'overview';
    const period = evoPeriodBtn.dataset.evoPeriod;
    state.evolutionPeriod[scope] = period;
    scopeWrap?.querySelectorAll('[data-evo-period]').forEach(b => {
      b.classList.toggle('active', b === evoPeriodBtn);
    });
    loadEvolutionForScope(scope);
    return;
  }

  // Filtros de Atividade
  const ativFilter = e.target.closest('[data-ativ-filter]');
  if (ativFilter) {
    state.atividadeFilter = ativFilter.dataset.ativFilter;
    document.querySelectorAll('[data-ativ-filter]').forEach(b => {
      b.classList.toggle('active', b === ativFilter);
    });
    loadAtividadeCarteira();
    return;
  }

  // Copiar discriminacao RFB (Imposto de Renda)
  const copyBtn = e.target.closest('[data-copy-text]');
  if (copyBtn) {
    e.stopPropagation();
    const txt = copyBtn.dataset.copyText;
    if (navigator.clipboard && txt) {
      navigator.clipboard.writeText(txt).then(() => showToast('Discriminação RFB copiada para a área de transferência!'));
    }
    return;
  }

  // Autocomplete do modal Adicionar Ativos
  const acItem = e.target.closest('[data-ac-ticker]');
  if (acItem) {
    const tk = acItem.dataset.acTicker;
    const moeda = acItem.dataset.acMoeda || 'BRL';
    document.getElementById('qa-ticker').value = tk;
    setQaCurrency(moeda);
    hideQaAutocomplete();
    fetchQuickQuote(tk);
    document.getElementById('qa-quantity').focus();
    return;
  }

  // Remover item da lista em lote do modal
  const rmBatch = e.target.closest('[data-remove-batch]');
  if (rmBatch) {
    const idx = Number(rmBatch.dataset.removeBatch);
    if (Number.isInteger(idx) && idx >= 0) {
      state.batchItems.splice(idx, 1);
      renderBatchList();
    }
    return;
  }

  // Abrir Modal de Venda Rapida
  const openSellBtn = e.target.closest('[data-open-sell]');
  if (openSellBtn) {
    e.stopPropagation();
    openSellModal(openSellBtn.dataset.openSell);
    return;
  }

  if (e.target.closest('[data-close-sell-modal]') || e.target.id === 'sell-modal') {
    closeSellModal();
    return;
  }

  // Fechar autocomplete se clicar fora
  if (!e.target.closest('.autocomplete-field')) {
    hideQaAutocomplete();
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
    closeSellModal();
    if (state.zePanelOpen) closeZePanel();
  }
});

// Inicializacao das mascaras BRL (Simulador de Aporte + Preco Medio + Venda)
bindBrlCurrencyMask(document.getElementById('aporte-masked-input'), state.aporteCents, (cents) => {
  state.aporteCents = cents;
  syncAporteShortcutHighlight(cents);
});
bindBrlCurrencyMask(document.getElementById('qa-avg-price'), 0);
bindBrlCurrencyMask(document.getElementById('sell-price'), 0);

document.getElementById('aporte-masked-input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') {
    e.preventDefault();
    loadAporteSugestao();
  }
});

// Controles de filtro do Simulador de Aporte (incluindo modoAlocacao)
document.getElementById('aporte-modo-alocacao').addEventListener('change', (e) => {
  state.aporteFilters.modoAlocacao = e.target.value;
  const metasModo = document.getElementById('metas-modo-alocacao');
  if (metasModo) metasModo.value = e.target.value;
  loadAporteSugestao();
});
document.getElementById('metas-modo-alocacao').addEventListener('change', (e) => {
  state.aporteFilters.modoAlocacao = e.target.value;
  const simModo = document.getElementById('aporte-modo-alocacao');
  if (simModo) simModo.value = e.target.value;
  loadAporteSugestao();
});
document.getElementById('btn-metas-goto-sim').addEventListener('click', () => {
  showHomeView();
  switchMainTab('overview');
  loadAporteSugestao();
  document.getElementById('aporte-masked-input')?.scrollIntoView({ behavior: 'smooth', block: 'center' });
});
document.getElementById('btn-metas-normalize').addEventListener('click', normalizeMetasTo100);
document.getElementById('btn-metas-save').addEventListener('click', saveMetasCarteira);

// Sliders & Inputs do Editor de Metas (atualizacao in-place preservando foco)
document.getElementById('metas-editor-list').addEventListener('input', (e) => {
  const sliderCls = e.target.dataset.metaSlider;
  const inputCls = e.target.dataset.metaInput;
  const cls = sliderCls || inputCls;
  if (!cls) return;
  let val = Number(e.target.value);
  if (!Number.isFinite(val)) val = 0;
  val = Math.min(100, Math.max(0, val));
  const rounded = Math.round(val * 100) / 100;
  state.metasDraft[cls] = rounded;

  const row = e.target.closest('.meta-row');
  if (row) {
    const sl = row.querySelector(`[data-meta-slider="${cls}"]`);
    const inp = row.querySelector(`[data-meta-input="${cls}"]`);
    if (sliderCls && inp) inp.value = rounded.toFixed(2);
    if (inputCls && sl) sl.value = String(rounded);
    const atual = Number(state.metasActuals?.[cls] || 0);
    const diff = atual - rounded;
    const pill = row.querySelector('.meta-diff-pill');
    if (pill) {
      pill.className = `meta-diff-pill ${Math.abs(diff) < 0.5 ? 'ok' : (diff < 0 ? 'under' : 'over')}`;
      pill.textContent = `${diff >= 0 ? '+' : ''}${diff.toFixed(1).replace('.', ',')} p.p.`;
    }
  }

  const total = Math.round(METAS_CLASS_ORDER.reduce((acc, k) => acc + Number(state.metasDraft[k] || 0), 0) * 100) / 100;
  const isValid = Math.abs(total - 100) < 0.005;
  const totalBar = document.getElementById('metas-total-bar');
  const saveBtn = document.getElementById('btn-metas-save');
  if (totalBar) {
    totalBar.className = `metas-total-bar ${isValid ? 'is-valid' : 'is-invalid'}`;
    totalBar.innerHTML = `
      <span>Soma das Metas: <strong>${pct(total)}</strong> / 100,00%</span>
      <span style="color:${isValid ? 'var(--buy)' : 'var(--avoid)'}; font-weight:650;">
        ${isValid ? '✓ Soma exata (100,00%)' : `Diferença: ${(100 - total) >= 0 ? '+' : ''}${(100 - total).toFixed(2).replace('.', ',')} p.p.`}
      </span>
    `;
  }
  if (saveBtn) saveBtn.disabled = !isValid;
});

// Busca em Posicoes, Atividade e IR
document.getElementById('port-search-input').addEventListener('input', (e) => {
  state.portfolioSearch = e.target.value;
  renderPortfolioTable();
});
document.getElementById('atividade-search-input').addEventListener('input', (e) => {
  state.atividadeSearch = e.target.value;
  renderAtividadeTable();
});
document.getElementById('ir-year-select').addEventListener('change', loadImpostoRenda);
document.getElementById('btn-refresh-ir').addEventListener('click', loadImpostoRenda);

// Modal Adicionar Ativos em Lote: Autocomplete, Cotacao Rapida & Botao + Adicionar outro
const qaTickerEl = document.getElementById('qa-ticker');
qaTickerEl.addEventListener('input', (e) => {
  const cleaned = e.target.value.toUpperCase().replace(/[^A-Z0-9.\- ]/g, '');
  e.target.value = cleaned;
  hideQaQuickQuote();

  if (state.qaAutocompleteDebounce) clearTimeout(state.qaAutocompleteDebounce);
  state.qaAutocompleteDebounce = setTimeout(() => searchQaAutocomplete(cleaned), 180);

  if (state.qaQuoteDebounce) clearTimeout(state.qaQuoteDebounce);
  const compact = cleaned.trim();
  if (compact.length >= 3 && !compact.includes(' ')) {
    state.qaQuoteDebounce = setTimeout(() => fetchQuickQuote(compact), 360);
  }
});
qaTickerEl.addEventListener('blur', () => {
  const tk = qaTickerEl.value.trim().toUpperCase();
  if (tk.length >= 2 && !tk.includes(' ') && (!state.qaQuickQuote || state.qaQuickQuote.ticker !== tk)) {
    fetchQuickQuote(tk);
  }
});
document.getElementById('btn-use-last-quote').addEventListener('click', () => {
  if (!state.qaQuickQuote || !(state.qaQuickQuote.price > 0)) return;
  setQaCurrency(state.qaQuickQuote.moeda);
  setMaskedCents(document.getElementById('qa-avg-price'), Math.round(state.qaQuickQuote.price * 100));
});
document.getElementById('btn-add-to-batch').addEventListener('click', addCurrentQaItemToBatch);

// Modal Registrar Venda
document.getElementById('btn-close-sell-modal').addEventListener('click', closeSellModal);
document.getElementById('sell-form').addEventListener('submit', handleSellSubmit);

// Widget Flutuante Ze IA (FAB + Fechar)
document.getElementById('ze-fab').addEventListener('click', openZePanel);
document.getElementById('btn-close-ze-panel').addEventListener('click', closeZePanel);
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
