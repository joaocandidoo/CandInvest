/* ==========================================================================
   CandInvest — Frontend Modular (Auth, Mascara BRL, Abas, Importacao & Ze IA)
   ========================================================================== */

const fmtPtBrNumber = (v, decimals = 2) => {
  const num = Number(v);
  const safe = Number.isFinite(num) ? num : 0;
  const sign = safe < 0 ? '-' : '';
  const [intPart, decPart] = Math.abs(safe).toFixed(decimals).split('.');
  const grouped = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  return decimals > 0 ? `${sign}${grouped},${decPart}` : `${sign}${grouped}`;
};
const brl = (v) => {
  const num = Number(v || 0);
  const safe = Number.isFinite(num) ? num : 0;
  return `${safe < 0 ? '-' : ''}R$ ${fmtPtBrNumber(Math.abs(safe), 2)}`;
};
const usd = (v) => {
  const num = Number(v || 0);
  const safe = Number.isFinite(num) ? num : 0;
  return `${safe < 0 ? '-' : ''}US$ ${fmtPtBrNumber(Math.abs(safe), 2)}`;
};
const fmtMoney = (v, moeda) => String(moeda || 'BRL').toUpperCase() === 'USD' ? usd(v) : brl(v);
const fmtDisplay = (v) => fmtMoney(v, state.displayCurrency);
const pct = (v) => `${fmtPtBrNumber(v, 2)}%`;

const STORAGE_CURRENCY_KEY = 'candinvest_display_currency';
const STORAGE_BEGINNER_KEY = 'candinvest_beginner_mode';

function readStoredCurrency() {
  try {
    const v = String(localStorage.getItem(STORAGE_CURRENCY_KEY) || 'BRL').toUpperCase();
    return v === 'USD' ? 'USD' : 'BRL';
  } catch (_) {
    return 'BRL';
  }
}

function readStoredBeginnerMode() {
  try {
    return localStorage.getItem(STORAGE_BEGINNER_KEY) === 'true';
  } catch (_) {
    return false;
  }
}

const BEGINNER_TIPS = {
  patrimonio: {
    title: 'Patrimônio Consolidado',
    text: 'Soma do valor de mercado atual de todos os seus ativos (B3 + Global EUA), convertidos para a moeda selecionada (BRL ou USD).'
  },
  resultado: {
    title: 'Resultado & Retorno Real (Fisher)',
    text: 'Diferença entre o valor atual e o custo pago (PM RFB). O retorno real desconta a inflação (IPCA) pela equação de Fisher.'
  },
  rendaPassiva: {
    title: 'Renda Passiva & DY',
    text: 'Estimativa de dividendos, JCP e rendimentos de FIIs/REITs em 12 meses. O DY (Dividend Yield) divide esse fluxo pelo valor atual.'
  },
  hhi: {
    title: 'Índice HHI & Ativos Efetivos',
    text: 'Mede concentração da carteira (soma dos pesos ao quadrado). Quanto menor o HHI, maior o nº efetivo de ativos (1 / HHI) e melhor a diversificação.'
  },
  dy: {
    title: 'DY (Dividend Yield)',
    text: 'Proventos pagos nos últimos 12 meses divididos pela cotação atual. Na B3 o piso Barsi é 6%; nos EUA compara-se ao US Treasury 10Y.'
  },
  pl: {
    title: 'P/L (Preço / Lucro)',
    text: 'Quantos anos de lucro atual estão embutidos no preço da ação. Ajuda a avaliar se a empresa negocia cara ou barata frente à qualidade.'
  },
  pvp: {
    title: 'P/VP (Preço / Valor Patrimonial)',
    text: 'Preço de mercado dividido pelo patrimônio líquido por cota. Em FIIs e REITs, abaixo de 1,00x indica desconto patrimonial.'
  },
  roe: {
    title: 'ROE (Retorno sobre Patrimônio)',
    text: 'Lucro líquido sobre patrimônio líquido. Mede eficiência do capital próprio (mínimo de qualidade B3 ≥ 12%; ideal ≥ 15%).'
  },
  divEbitda: {
    title: 'Dív. Líq. / EBITDA',
    text: 'Anos de geração operacional de caixa necessários para quitar a dívida líquida. Acima de 3,5x ativa bloqueio em ações não financeiras.'
  },
  tetoBarsi: {
    title: 'Teto Barsi (6%)',
    text: 'Preço máximo para receber ao menos 6% ao ano em dividendos (DPA médio / 0,06). Aplicado na B3; nunca em ações/ETFs americanos.'
  },
  graham: {
    title: 'Número de Graham',
    text: 'Valor intrínseco clássico √(22,5 × LPA × VPA). Usado como trava conservadora em ações lucrativas da B3.'
  },
  margem: {
    title: 'Margem de Segurança',
    text: 'Desconto percentual entre a cotação atual e o preço-teto conservador. Protege o investidor contra erros de estimativa.'
  },
  yoc: {
    title: 'Yield on Cost (YoC)',
    text: 'Proventos dos últimos 12 meses divididos pelo seu Preço Médio de compra. Mede o rendimento real sobre o dinheiro que saiu do seu bolso.'
  },
  isentometro: {
    title: 'Isentômetro (R$ 20k/mês)',
    text: 'Vendas de Ações B3 em swing trade até R$ 20.000 no mês são isentas de IR sobre o lucro; acima disso, 15%. FIIs pagam 20% sem isenção.'
  },
  treasury10y: {
    title: 'US Treasury 10Y',
    text: 'Taxa anual do título de 10 anos do Tesouro Americano (~4,20% a.a.). Referência livre de risco em dólar para avaliar REITs e dividendos nos EUA.'
  }
};

function bmTipHtml(key) {
  const tip = BEGINNER_TIPS[key];
  if (!tip) return '';
  return `<button type="button" class="bm-tip" data-bm-key="${escapeHtml(key)}" aria-label="${escapeHtml(tip.title)}">?</button>`;
}

const SUBCLASSE_META = {
  STOCK_US: { label: 'Stock EUA' },
  ETF_US:   { label: 'ETF EUA' },
  REIT_US:  { label: 'REIT EUA' }
};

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
  displayCurrency: readStoredCurrency(),
  fxRateUsdBrl: 5.50,
  beginnerMode: readStoredBeginnerMode(),
  guideOpen: false,
  guideTab: 'indicadores',
  portfolioFilter: 'ALL',
  portfolioSearch: '',
  aporteCents: 100000, // R$ 1.000,00
  aporteFilters: {
    tiposAtivo: ['TODOS'],
    subClasse: 'TODOS',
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
  proventosPeriod: '1A',
  proventosData: null,
  assetDetail: null,
  assetPricePeriod: '1A',
  assetDivPeriod: '1A',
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
  globalData: null,
  globalItemsByTicker: {},
  globalSearchDebounce: null,
  globalFilters: {
    busca: '',
    quick: 'TODOS',
    vereditos: ['TODOS'],
    setor: '',
    ordenar: 'SCORE',
    limite: 20,
    pagina: 1
  },
  activeTickerContext: null,
  lastInteractionId: null,
  pendingPdfRedFlags: null,
  pendingImportPreview: null,
  opportunitiesTimer: null,
  chatSessionId: newSessionId(),
  marketNewsLoaded: false,
  marketNewsLoading: false,
  assetNewsToken: 0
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


function showToast(msg) {
  const toast = document.getElementById('status-toast');
  toast.textContent = msg || '';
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


/* ==========================================================================
   Helpers Compartilhados de DOM, Cards KPI, Filtros e Valores (Clean Code)
   ========================================================================== */

function computeAssetCurrentValue(asset) {
  if (!asset) return 0;
  return Number(
    asset.currentValue != null
      ? asset.currentValue
      : (Number(asset.quantity || 0) * Number(asset.currentPrice || 0))
  );
}

function resolveDisplayCurrency(data) {
  return String(data?.moeda || state.displayCurrency || 'BRL').toUpperCase();
}

function buildKpiCardsHtml(kpis) {
  return (Array.isArray(kpis) ? kpis : []).map(k => `
    <div class="card kpi-card">
      <div class="kpi-label">${k.label}${k.tip ? bmTipHtml(k.tip) : ''}</div>
      <div class="kpi-value ${k.cls || ''}">${k.value}</div>
      <div class="kpi-sub">${k.sub}</div>
    </div>
  `).join('');
}

function renderKpiCards(elOrId, kpis) {
  const el = typeof elOrId === 'string' ? document.getElementById(elOrId) : elOrId;
  if (!el) return;
  el.innerHTML = buildKpiCardsHtml(kpis);
}

function populateSectorDropdown(selectId, setores, currentVal) {
  const select = document.getElementById(selectId);
  if (!select || !Array.isArray(setores)) return;
  const current = currentVal || '';
  const uniqueSectors = [...new Set(setores.filter(Boolean).map(String))].sort((a, b) => a.localeCompare(b, 'pt-BR'));
  const optionsHtml = ['<option value="">Todos os setores</option>']
    .concat(uniqueSectors.map(s => `<option value="${escapeHtml(s)}">${escapeHtml(s)}</option>`))
    .join('');
  select.innerHTML = optionsHtml;
  select.value = uniqueSectors.includes(current) ? current : '';
  refreshCustomSelect(select);
}

function toggleMultiChipFilter(currentList, value) {
  if (value === 'TODOS') return ['TODOS'];
  const current = (Array.isArray(currentList) ? currentList : []).filter(x => x !== 'TODOS');
  const idx = current.indexOf(value);
  if (idx >= 0) current.splice(idx, 1);
  else current.push(value);
  return current.length ? current : ['TODOS'];
}
