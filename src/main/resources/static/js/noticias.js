/* ==========================================================================
   CandInvest — Sistema Leve de Noticias (Mercado Geral & Ativo)
   ========================================================================== */

/* ==========================================================================
   Sistema Leve de Noticias (Mercado Geral + Ativo Especifico Sob Demanda)
   ========================================================================== */

function formatRelativeTimePtBr(isoString) {
  if (!isoString) return 'recente';
  const dt = new Date(isoString);
  if (Number.isNaN(dt.getTime())) return 'recente';
  const diffSec = Math.max(0, Math.floor((Date.now() - dt.getTime()) / 1000));
  if (diffSec < 60) return 'agora';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `há ${diffMin}min`;
  const diffHours = Math.floor(diffMin / 60);
  if (diffHours < 24) return `há ${diffHours}h`;
  const diffDays = Math.floor(diffHours / 24);
  if (diffDays < 30) return `há ${diffDays}d`;
  return dt.toLocaleDateString('pt-BR', { day: '2-digit', month: '2-digit' });
}

function formatNewsUpdatedLabel(isoString) {
  if (!isoString) return '';
  const dt = new Date(isoString);
  if (Number.isNaN(dt.getTime())) return '';
  const hhmm = dt.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' });
  return `Atualizado às ${hhmm}`;
}

function renderNewsSkeletons(count = 6) {
  return Array.from({ length: count }).map(() => `
    <div class="news-card news-skeleton" aria-hidden="true">
      <div class="news-card-meta">
        <span class="news-skel-pill"></span>
        <span class="news-skel-time"></span>
      </div>
      <div class="news-skel-line"></div>
      <div class="news-skel-line short"></div>
    </div>
  `).join('');
}

function renderNewsCardsHtml(items, emptyTitle, emptySubtitle) {
  if (!Array.isArray(items) || items.length === 0) {
    return `
      <div class="news-empty">
        <strong>${escapeHtml(emptyTitle)}</strong>
        <span>${escapeHtml(emptySubtitle)}</span>
      </div>
    `;
  }
  return items.map(item => {
    const safeUrl = (item.url && /^https?:\/\//i.test(item.url)) ? item.url : '#';
    const fonte = item.fonte || 'Mercado';
    const relTime = formatRelativeTimePtBr(item.publicadoEm);
    const resumo = (item.resumo || '').trim();
    return `
      <article class="news-card">
        <div class="news-card-meta">
          <span class="news-source-badge">${escapeHtml(fonte)}</span>
          <span class="news-time tabular">${escapeHtml(relTime)}</span>
        </div>
        <a class="news-title" href="${escapeHtml(safeUrl)}" target="_blank" rel="noopener noreferrer">
          ${escapeHtml(item.titulo || 'Sem título')}
        </a>
        ${resumo ? `<p class="news-summary">${escapeHtml(resumo)}</p>` : ''}
      </article>
    `;
  }).join('');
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
    grid.innerHTML = renderNewsSkeletons(6);
  }

  try {
    const res = await apiFetch(`/api/noticias/mercado?forcar=${forcar ? 'true' : 'false'}`);
    if (!res.ok) throw new Error('Falha ao carregar notícias do mercado.');
    const data = await res.json();
    state.marketNewsLoaded = true;
    if (updatedEl) {
      updatedEl.textContent = formatNewsUpdatedLabel(data.atualizadaEm);
    }
    grid.innerHTML = renderNewsCardsHtml(
      data.noticias || [],
      'Nenhuma manchete disponível no momento',
      'Clique em Atualizar para tentar novamente ou aguarde alguns instantes.'
    );
  } catch (err) {
    if (err && err.message === 'NAO_AUTENTICADO') return;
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
    grid.innerHTML = renderNewsCardsHtml(
      data.noticias || [],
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
