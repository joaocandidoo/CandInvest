/* ==========================================================================
   CandInvest — Modais de Ativos (Adicionar em Lote, Autocomplete, CSV & Venda)
   ========================================================================== */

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
      const res = await apiFetch(`/api/oportunidades?mercado=TODOS&busca=${encodeURIComponent(q)}&limite=8&pagina=1`);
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
