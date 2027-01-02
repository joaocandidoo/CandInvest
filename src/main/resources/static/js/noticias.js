/* ==========================================================================
   CandInvest — Painel Editorial de Noticias (Mercado Geral & Ativo)
   ========================================================================== */

const newsState = {
  items: [],
  search: '',
  scope: 'ALL',
  period: 'ALL',
  date: ''
};

const NEWS_SCOPE_PATTERNS = {
  MACRO: /\b(selic|copom|ipca|igp-?m|pib|infla[cç][aã]o|juros|banco central|bc\b|fiscal|arcabou[cç]o|tesouro|c[aâ]mbio|d[oó]lar|fomc|fed\b|payroll|treasury)\b/i,
  GLOBAL: /\b(wall street|nasdaq|s&p\s*500|dow jones|nyse|eua|estados unidos|fed\b|fomc|treasury|reit|nvidia|apple|microsoft|amazon|meta|google|alphabet|tesla|berkshire|europa|china|global)\b/i,
  B3: /\b(b3|ibovespa|ibov|ifix|fii|fiis|cvm|dividendos?|jcp|petrobras|vale|ita[uú]|bradesco|bbas|weg|embraer|taesa|eletrobras|klabin|suzano|btg|nubank|a[cç][oõ]es)\b/i
};

const B3_TICKER_REGEX = /\b([A-Z]{4}(?:3|4|5|6|11|34|39))\b/;

function normalizeNewsSearch(text) {
  return String(text || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

function parseNewsDate(item) {
  const raw = item?.publicadoEm || item?.coletadoEm;
  if (!raw) return null;
  const dt = new Date(raw);
  return Number.isNaN(dt.getTime()) ? null : dt;
}

function toLocalDateKey(dt) {
  if (!dt) return '';
  const y = dt.getFullYear();
  const m = String(dt.getMonth() + 1).padStart(2, '0');
  const d = String(dt.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function formatNewsDateTimePtBr(item) {
  const dt = parseNewsDate(item);
  if (!dt) return 'Recente';
  const now = new Date();
  const hhmm = dt.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
  if (toLocalDateKey(dt) === toLocalDateKey(now)) {
    return `Hoje · ${hhmm}`;
  }
  const ddmm = dt.toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' });
  return `${ddmm} · ${hhmm}`;
}

function formatNewsUpdatedLabel(isoString) {
  if (!isoString) return '';
  const dt = new Date(isoString);
  if (Number.isNaN(dt.getTime())) return '';
  return `Atualizado às ${dt.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })}`;
}

function getPortfolioTickers() {
  const assets = state.portfolioData?.assets;
  if (!Array.isArray(assets)) return [];
  return assets
    .map(a => String(a?.ticker || '').trim().toUpperCase())
    .filter(tk => tk.length >= 2);
}

function classifyNewsItem(item, portfolioTickers) {
  const rawText = `${item?.titulo || ''} ${item?.resumo || ''}`;
  const upperText = rawText.toUpperCase();
  const scopes = new Set();

  let matchedTicker = '';
  for (const tk of portfolioTickers) {
    if (new RegExp(`\\b${tk.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`).test(upperText)) {
      matchedTicker = tk;
      scopes.add('CARTEIRA');
      break;
    }
  }

  if (!matchedTicker) {
    const b3Match = upperText.match(B3_TICKER_REGEX);
    if (b3Match) matchedTicker = b3Match[1];
  }

  if (NEWS_SCOPE_PATTERNS.MACRO.test(rawText)) scopes.add('MACRO');
  if (NEWS_SCOPE_PATTERNS.GLOBAL.test(rawText)) scopes.add('GLOBAL');
  if (NEWS_SCOPE_PATTERNS.B3.test(rawText) || B3_TICKER_REGEX.test(upperText)) scopes.add('B3');

  let tagLabel = matchedTicker;
  if (!tagLabel) {
    if (scopes.has('MACRO')) tagLabel = 'Macro';
    else if (scopes.has('GLOBAL')) tagLabel = 'Global';
    else if (scopes.has('B3')) tagLabel = 'B3';
    else tagLabel = 'Mercado';
  }

  return {
    scopes,
    matchedTicker,
    tagLabel,
    isPortfolio: scopes.has('CARTEIRA')
  };
}

function filterMarketNewsItems(items) {
  const portfolioTickers = getPortfolioTickers();
  const q = normalizeNewsSearch(newsState.search).trim();
  const now = new Date();
  const todayKey = toLocalDateKey(now);
  const nowMs = now.getTime();

  return (Array.isArray(items) ? items : [])
    .map(item => ({ item, meta: classifyNewsItem(item, portfolioTickers) }))
    .filter(({ item, meta }) => {
      if (newsState.scope !== 'ALL' && !meta.scopes.has(newsState.scope)) {
        return false;
      }

      if (q) {
        const haystack = normalizeNewsSearch(`${item.titulo || ''} ${item.resumo || ''} ${item.fonte || ''} ${meta.tagLabel}`);
        if (!haystack.includes(q)) return false;
      }

      const dt = parseNewsDate(item);
      if (newsState.date) {
        if (!dt || toLocalDateKey(dt) !== newsState.date) return false;
      } else if (newsState.period !== 'ALL') {
        if (!dt) return false;
        const diffDays = (nowMs - dt.getTime()) / (1000 * 60 * 60 * 24);
        if (newsState.period === 'HOJE' && toLocalDateKey(dt) !== todayKey && diffDays > 1) return false;
        if (newsState.period === '7D' && diffDays > 7) return false;
        if (newsState.period === '30D' && diffDays > 30) return false;
      }

      return true;
    });
}

function renderNewsSkeletons(count = 5) {
  return Array.from({ length: count }).map((_, idx) => `
    <div class="news-card news-skeleton${idx === 0 ? ' news-card-featured' : ''}" aria-hidden="true">
      <div class="news-card-meta">
        <span class="news-skel-pill"></span>
        <span class="news-skel-time"></span>
      </div>
      <div class="news-skel-line"></div>
      <div class="news-skel-line short"></div>
    </div>
  `).join('');
}

function renderSingleNewsCard(item, meta, isFeatured = false) {
  const safeUrl = (item.url && /^https?:\/\//i.test(item.url)) ? item.url : '#';
  const fonte = item.fonte || 'Mercado';
  const dateLabel = formatNewsDateTimePtBr(item);
  const resumo = (item.resumo || '').trim();
  const titulo = item.titulo || 'Sem título';
  const tagClass = meta.isPortfolio ? 'tipo-tag news-tag-portfolio' : 'tipo-tag';

  return `
    <article class="news-card${isFeatured ? ' news-card-featured' : ''}">
      <div class="news-card-meta">
        <div class="news-card-badges">
          <span class="news-source-badge">${escapeHtml(fonte)}</span>
          <span class="${tagClass}">${escapeHtml(meta.tagLabel)}</span>
        </div>
        <span class="news-time tabular">${escapeHtml(dateLabel)}</span>
      </div>
      <a class="news-title" href="${escapeHtml(safeUrl)}" target="_blank" rel="noopener noreferrer">
        ${escapeHtml(titulo)}
      </a>
      ${resumo ? `<p class="news-summary">${escapeHtml(resumo)}</p>` : ''}
      <div class="news-card-footer">
        <a class="news-read-link" href="${escapeHtml(safeUrl)}" target="_blank" rel="noopener noreferrer">Ler matéria ↗</a>
        <button
          type="button"
          class="news-ask-ze-btn"
          data-news-ask-ze="true"
          data-news-title="${escapeHtml(titulo)}"
          data-news-source="${escapeHtml(fonte)}"
          data-news-ticker="${escapeHtml(meta.matchedTicker || '')}"
          title="Abrir o Zé IA já contextualizado com esta manchete"
        >✦ Perguntar ao Zé</button>
      </div>
    </article>
  `;
}

function renderNewsCardsHtml(entries, emptyTitle, emptySubtitle, { featuredFirst = false } = {}) {
  if (!Array.isArray(entries) || entries.length === 0) {
    return `
      <div class="news-empty">
        <strong>${escapeHtml(emptyTitle)}</strong>
        <span>${escapeHtml(emptySubtitle)}</span>
      </div>
    `;
  }
  return entries
    .map((entry, idx) => renderSingleNewsCard(entry.item, entry.meta, featuredFirst && idx === 0))
    .join('');
}

function renderFilteredMarketNews() {
  const grid = document.getElementById('market-news-grid');
  if (!grid) return;

  const filtered = filterMarketNewsItems(newsState.items);
  const hasFilters = Boolean(newsState.search.trim() || newsState.scope !== 'ALL' || newsState.period !== 'ALL' || newsState.date);

  grid.innerHTML = renderNewsCardsHtml(
    filtered,
    hasFilters ? 'Nenhuma notícia encontrada para os filtros ativos' : 'Nenhuma manchete disponível no momento',
    hasFilters
      ? 'Limpe a busca, altere o escopo ou selecione outro período para ver mais destaques.'
      : 'Clique em Atualizar para tentar novamente ou aguarde alguns instantes.',
    { featuredFirst: true }
  );
}

function syncNewsFilterButtons() {
  document.querySelectorAll('[data-news-scope]').forEach(btn => {
    const active = btn.dataset.newsScope === newsState.scope;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-pressed', String(active));
  });
  document.querySelectorAll('[data-news-period]').forEach(btn => {
    const active = !newsState.date && btn.dataset.newsPeriod === newsState.period;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-pressed', String(active));
  });
  const dateClear = document.getElementById('market-news-date-clear');
  if (dateClear) dateClear.classList.toggle('hidden', !newsState.date);
}

function askZeAboutNews(title, source, ticker) {
  if (typeof openZePanel === 'function') openZePanel();
  if (ticker && typeof setAiFocus === 'function') setAiFocus(ticker);
  const sourcePart = source ? ` (${source})` : '';
  const prompt = `Analise o impacto desta notícia na minha carteira e na minha tese de investimentos: "${title}"${sourcePart}.`;
  if (typeof sendAiQuestion === 'function') {
    sendAiQuestion(prompt);
  }
}

async function loadMarketNews(forcar = false) {
  const grid = document.getElementById('market-news-grid');
  const updatedEl = document.getElementById('market-news-updated');
  const refreshBtn = document.getElementById('btn-refresh-market-news');
  if (!grid || state.marketNewsLoading) return;

  state.marketNewsLoading = true;
  if (refreshBtn) {
    refreshBtn.disabled = true;
    refreshBtn.textContent = 'Atualizando...';
  }
  if (!state.marketNewsLoaded || forcar) {
    grid.innerHTML = renderNewsSkeletons(5);
  }

  try {
    const res = await apiFetch(`/api/noticias/mercado?forcar=${forcar ? 'true' : 'false'}`);
    if (!res.ok) throw new Error('Falha ao carregar notícias do mercado.');
    const data = await res.json();
    state.marketNewsLoaded = true;
    newsState.items = Array.isArray(data.noticias) ? data.noticias : [];
    if (updatedEl) {
      updatedEl.textContent = formatNewsUpdatedLabel(data.atualizadaEm);
    }
    renderFilteredMarketNews();
  } catch (err) {
    if (err && err.message === 'NAO_AUTENTICADO') return;
    newsState.items = [];
    grid.innerHTML = renderNewsCardsHtml(
      [],
      'Não foi possível carregar as notícias agora',
      'Sem impacto na sua carteira. Tente clicar em Atualizar novamente em instantes.'
    );
  } finally {
    state.marketNewsLoading = false;
    if (refreshBtn) {
      refreshBtn.disabled = false;
      refreshBtn.textContent = '↻ Atualizar';
    }
  }
}

async function loadAssetNews(rawTicker, forcar = false) {
  const ticker = (rawTicker || '').trim().toUpperCase();
  const grid = document.getElementById('asset-news-grid');
  const updatedEl = document.getElementById('asset-news-updated');
  const refreshBtn = document.getElementById('btn-refresh-asset-news');
  if (!ticker || !grid) return;

  const myToken = ++state.assetNewsToken;
  if (refreshBtn) {
    refreshBtn.disabled = true;
    refreshBtn.textContent = 'Atualizando...';
  }
  grid.innerHTML = renderNewsSkeletons(3);

  try {
    const res = await apiFetch(`/api/ativos/${encodeURIComponent(ticker)}/noticias?forcar=${forcar ? 'true' : 'false'}`);
    if (myToken !== state.assetNewsToken) return;
    if (!res.ok) throw new Error('Falha ao carregar notícias do ativo.');
    const data = await res.json();
    if (myToken !== state.assetNewsToken) return;

    if (updatedEl) {
      updatedEl.textContent = formatNewsUpdatedLabel(data.atualizadaEm);
    }
    const entries = (Array.isArray(data.noticias) ? data.noticias : []).map(item => ({
      item,
      meta: { scopes: new Set(['B3']), matchedTicker: ticker, tagLabel: ticker, isPortfolio: false }
    }));
    grid.innerHTML = renderNewsCardsHtml(
      entries,
      `Sem notícias recentes para ${ticker}`,
      'Ativos de menor cobertura midiática podem passar períodos sem manchetes relevantes.'
    );
  } catch (err) {
    if (err && err.message === 'NAO_AUTENTICADO') return;
    if (myToken !== state.assetNewsToken) return;
    grid.innerHTML = renderNewsCardsHtml(
      [],
      `Não foi possível buscar notícias para ${ticker}`,
      'Tente novamente pelo botão Atualizar em instantes.'
    );
  } finally {
    if (myToken === state.assetNewsToken && refreshBtn) {
      refreshBtn.disabled = false;
      refreshBtn.textContent = '↻ Atualizar';
    }
  }
}

(function initMarketNewsControls() {
  const searchInput = document.getElementById('market-news-search');
  const searchClear = document.getElementById('market-news-search-clear');
  const dateInput = document.getElementById('market-news-date');
  const dateClear = document.getElementById('market-news-date-clear');

  if (searchInput) {
    searchInput.addEventListener('input', (e) => {
      newsState.search = e.target.value;
      searchClear?.classList.toggle('hidden', !newsState.search.trim());
      renderFilteredMarketNews();
    });
  }

  searchClear?.addEventListener('click', () => {
    if (searchInput) searchInput.value = '';
    newsState.search = '';
    searchClear.classList.add('hidden');
    renderFilteredMarketNews();
  });

  if (dateInput) {
    dateInput.addEventListener('change', (e) => {
      newsState.date = e.target.value || '';
      syncNewsFilterButtons();
      renderFilteredMarketNews();
    });
  }

  dateClear?.addEventListener('click', () => {
    if (dateInput) dateInput.value = '';
    newsState.date = '';
    syncNewsFilterButtons();
    renderFilteredMarketNews();
  });

  document.addEventListener('click', (ev) => {
    const scopeBtn = ev.target.closest('[data-news-scope]');
    if (scopeBtn) {
      newsState.scope = scopeBtn.dataset.newsScope || 'ALL';
      syncNewsFilterButtons();
      renderFilteredMarketNews();
      return;
    }

    const periodBtn = ev.target.closest('[data-news-period]');
    if (periodBtn) {
      newsState.period = periodBtn.dataset.newsPeriod || 'ALL';
      newsState.date = '';
      if (dateInput) dateInput.value = '';
      syncNewsFilterButtons();
      renderFilteredMarketNews();
      return;
    }

    const askBtn = ev.target.closest('[data-news-ask-ze]');
    if (askBtn) {
      askZeAboutNews(askBtn.dataset.newsTitle || '', askBtn.dataset.newsSource || '', askBtn.dataset.newsTicker || '');
      return;
    }

    if (ev.target.closest('#btn-refresh-market-news')) {
      loadMarketNews(true);
      return;
    }

    const assetBtn = ev.target.closest('#btn-refresh-asset-news');
    if (assetBtn) {
      const tk = assetBtn.dataset.newsTicker || state.assetDetail?.ticker || '';
      if (tk) loadAssetNews(tk, true);
    }
  });
})();
