/* ==========================================================================
   CandInvest — Orquestrador Principal (Navegacao, Eventos & Bootstrap)
   ========================================================================== */

/* ==========================================================================
   3. Navegacao em Abas & Notificacoes Discretas
   ========================================================================== */

function switchMainTab(tabName) {
  state.activeTab = tabName;
  document.querySelectorAll('[data-nav-tab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.navTab === tabName);
  });
  ['overview', 'opportunities', 'global', 'portfolio', 'audit'].forEach(id => {
    const pane = document.getElementById(`tab-${id}`);
    if (pane) pane.classList.toggle('hidden', id !== tabName);
  });
  if (tabName === 'global' && !state.globalData) {
    loadGlobalOpportunities();
  }
  if (tabName === 'overview' && !state.marketNewsLoaded && !state.marketNewsLoading) {
    loadMarketNews(false);
  }
  if (tabName === 'portfolio') {
    switchPortfolioSubTab(state.activePortfolioSubTab || 'resumo');
  }
}

function syncCurrencySwitchers() {
  const cur = state.displayCurrency === 'USD' ? 'USD' : 'BRL';
  document.querySelectorAll('[data-set-currency]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.setCurrency === cur);
  });
  const fx = Number(state.fxRateUsdBrl || 0);
  const fxText = fx > 0
    ? `USD/BRL ${fx.toFixed(2).replace('.', ',')}`
    : 'USD/BRL —';
  document.querySelectorAll('[data-fx-ref-label]').forEach(el => {
    el.textContent = fxText;
  });
}

function setDisplayCurrency(moeda) {
  const norm = String(moeda || 'BRL').toUpperCase() === 'USD' ? 'USD' : 'BRL';
  if (norm === state.displayCurrency && state.portfolioData) {
    syncCurrencySwitchers();
    return;
  }
  state.displayCurrency = norm;
  try {
    localStorage.setItem(STORAGE_CURRENCY_KEY, norm);
  } catch (_) {}
  syncCurrencySwitchers();
  state.evolutionCache = {};
  state.proventosData = null;
  if (state.user) {
    loadPortfolio();
  }
}

function switchPortfolioSubTab(subTab) {
  state.activePortfolioSubTab = subTab;
  document.querySelectorAll('[data-port-subtab]').forEach(btn => {
    btn.classList.toggle('active', btn.dataset.portSubtab === subTab);
  });
  ['resumo', 'posicoes', 'proventos', 'rentabilidade', 'metas', 'aporte', 'ir', 'atividade'].forEach(id => {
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
  } else if (subTab === 'aporte') {
    syncOverviewAporteShortcut();
    loadAporteSugestao();
  } else if (subTab === 'ir') {
    loadImpostoRenda();
  } else if (subTab === 'atividade') {
    loadAtividadeCarteira();
  }
}


/* ==========================================================================
   9. Eventos & Inicializacao Unificada
   ========================================================================== */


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

  // Pills de periodo nos graficos da Tela de Detalhes do Ativo
  const assetPricePill = e.target.closest('[data-asset-price-period]');
  if (assetPricePill) {
    reloadAssetPeriodChart('price', assetPricePill.dataset.assetPricePeriod);
    return;
  }

  const assetDivPill = e.target.closest('[data-asset-div-period]');
  if (assetDivPill) {
    reloadAssetPeriodChart('div', assetDivPill.dataset.assetDivPeriod);
    return;
  }

  // Pills de periodo em Minha Carteira -> Proventos
  const provPeriodPill = e.target.closest('[data-proventos-period]');
  if (provPeriodPill) {
    const period = provPeriodPill.dataset.proventosPeriod;
    state.proventosPeriod = period;
    document.querySelectorAll('[data-proventos-period]').forEach(b => {
      b.classList.toggle('active', b === provPeriodPill);
    });
    loadProventosAgenda();
    return;
  }

  // Atalhos rapidos de valor do Simulador de Aporte
  const amountPill = e.target.closest('[data-aporte-cents]');
  if (amountPill) {
    const cents = Number(amountPill.dataset.aporteCents);
    state.aporteCents = cents;
    syncOverviewAporteShortcut(true);
    loadAporteSugestao();
    return;
  }

  // Chips de Classe de Ativo no Simulador de Aporte (Global EUA filtra exclusivamente ativos internacionais)
  const aporteTipoChip = e.target.closest('[data-aporte-tipo]');
  if (aporteTipoChip) {
    const tipo = aporteTipoChip.dataset.aporteTipo;
    if (tipo === 'TODOS') {
      state.aporteFilters.tiposAtivo = ['TODOS'];
      state.aporteFilters.subClasse = 'TODOS';
    } else if (tipo === 'GLOBAL') {
      const onlyGlobal = state.aporteFilters.tiposAtivo.length === 1 && state.aporteFilters.tiposAtivo[0] === 'GLOBAL';
      state.aporteFilters.tiposAtivo = onlyGlobal ? ['TODOS'] : ['GLOBAL'];
      state.aporteFilters.subClasse = 'TODOS';
    } else {
      const current = state.aporteFilters.tiposAtivo.filter(t => t !== 'TODOS' && t !== 'GLOBAL');
      const idx = current.indexOf(tipo);
      if (idx >= 0) current.splice(idx, 1);
      else current.push(tipo);
      state.aporteFilters.tiposAtivo = current.length ? current : ['TODOS'];
      state.aporteFilters.subClasse = 'TODOS';
    }
    syncAporteClassAndSubfilters();
    loadAporteSugestao();
    return;
  }

  // Sub-filtros de Global (EUA) no Simulador de Aporte
  const aporteSubChip = e.target.closest('[data-aporte-subclasse]');
  if (aporteSubChip) {
    state.aporteFilters.subClasse = aporteSubChip.dataset.aporteSubclasse || 'TODOS';
    syncAporteClassAndSubfilters();
    loadAporteSugestao();
    return;
  }

  // Seletor de moeda consolidada (BRL / USD) na Visao Geral e Minha Carteira
  const curBtn = e.target.closest('[data-set-currency]');
  if (curBtn) {
    setDisplayCurrency(curBtn.dataset.setCurrency);
    return;
  }

  // Abas internas do Drawer Guia
  const guideTabBtn = e.target.closest('[data-guide-tab]');
  if (guideTabBtn) {
    switchGuideTab(guideTabBtn.dataset.guideTab);
    return;
  }

  // Chips de Filtro Rapido na aba Global (EUA)
  const globalQuickChip = e.target.closest('[data-global-quick]');
  if (globalQuickChip) {
    state.globalFilters.quick = globalQuickChip.dataset.globalQuick;
    state.globalFilters.pagina = 1;
    syncGlobalChipHighlights();
    loadGlobalOpportunities();
    return;
  }

  // Chips de Veredito na aba Global (EUA)
  const globalVerdictChip = e.target.closest('[data-global-verdict]');
  if (globalVerdictChip) {
    state.globalFilters.vereditos = toggleMultiChipFilter(state.globalFilters.vereditos, globalVerdictChip.dataset.globalVerdict);
    state.globalFilters.pagina = 1;
    syncGlobalChipHighlights();
    loadGlobalOpportunities();
    return;
  }

  // Chips de Classe de Ativo na aba Oportunidades (selecao multipla)
  const oppClassChip = e.target.closest('[data-opp-class]');
  if (oppClassChip) {
    state.oppFilters.tiposAtivo = toggleMultiChipFilter(state.oppFilters.tiposAtivo, oppClassChip.dataset.oppClass);
    state.oppFilters.pagina = 1;
    syncOppChipHighlights();
    loadOpportunitiesNow();
    return;
  }

  // Chips de Veredito na aba Oportunidades (selecao multipla)
  const oppVerdictChip = e.target.closest('[data-opp-verdict]');
  if (oppVerdictChip) {
    state.oppFilters.vereditos = toggleMultiChipFilter(state.oppFilters.vereditos, oppVerdictChip.dataset.oppVerdict);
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
    if (state.guideOpen) closeGuideDrawer();
    if (state.zePanelOpen) closeZePanel();
    if (!document.getElementById('ai-explain-box')?.classList.contains('hidden')) {
      closeExecutiveReportModal();
    }
  }
});



// Inicializacao das mascaras BRL (Simulador de Aporte + Preco Medio + Venda)
bindBrlCurrencyMask(document.getElementById('aporte-masked-input'), state.aporteCents, (cents) => {
  state.aporteCents = cents;
  syncOverviewAporteShortcut();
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
  if (metasModo) {
    metasModo.value = e.target.value;
    refreshCustomSelect(metasModo);
  }
  syncOverviewAporteShortcut();
  loadAporteSugestao();
});
document.getElementById('metas-modo-alocacao').addEventListener('change', (e) => {
  state.aporteFilters.modoAlocacao = e.target.value;
  const simModo = document.getElementById('aporte-modo-alocacao');
  if (simModo) {
    simModo.value = e.target.value;
    refreshCustomSelect(simModo);
  }
  syncOverviewAporteShortcut();
  loadAporteSugestao();
});
document.getElementById('btn-metas-goto-sim').addEventListener('click', () => {
  goToAporteInteligente();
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

// Filtros da aba Global (EUA) (busca, setor, ordenacao, limite, paginacao)
const globalSearchInput = document.getElementById('global-search-input');
const globalSearchClear = document.getElementById('global-search-clear');
if (globalSearchInput) {
  globalSearchInput.addEventListener('input', (e) => {
    const val = e.target.value;
    state.globalFilters.busca = val;
    state.globalFilters.pagina = 1;
    globalSearchClear?.classList.toggle('hidden', !val.trim());
    if (state.globalSearchDebounce) clearTimeout(state.globalSearchDebounce);
    state.globalSearchDebounce = setTimeout(loadGlobalOpportunities, 260);
  });
  globalSearchInput.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      if (state.globalSearchDebounce) clearTimeout(state.globalSearchDebounce);
      state.globalFilters.pagina = 1;
      loadGlobalOpportunities();
    }
  });
}
globalSearchClear?.addEventListener('click', () => {
  if (globalSearchInput) globalSearchInput.value = '';
  state.globalFilters.busca = '';
  state.globalFilters.pagina = 1;
  globalSearchClear.classList.add('hidden');
  loadGlobalOpportunities();
});
document.getElementById('global-sector-select')?.addEventListener('change', (e) => {
  state.globalFilters.setor = e.target.value;
  state.globalFilters.pagina = 1;
  loadGlobalOpportunities();
});
document.getElementById('global-sort-select')?.addEventListener('change', (e) => {
  state.globalFilters.ordenar = e.target.value;
  state.globalFilters.pagina = 1;
  loadGlobalOpportunities();
});
document.getElementById('global-limit-select')?.addEventListener('change', (e) => {
  state.globalFilters.limite = Number(e.target.value);
  state.globalFilters.pagina = 1;
  loadGlobalOpportunities();
});
document.getElementById('global-prev-page')?.addEventListener('click', () => {
  if (state.globalFilters.pagina > 1) {
    state.globalFilters.pagina -= 1;
    loadGlobalOpportunities();
  }
});
document.getElementById('global-next-page')?.addEventListener('click', () => {
  const totalPages = Number(state.globalData?.totalPaginas || 1);
  if (state.globalFilters.pagina < totalPages) {
    state.globalFilters.pagina += 1;
    loadGlobalOpportunities();
  }
});


document.addEventListener('mouseover', (e) => {
  const btn = e.target.closest('.bm-tip');
  if (btn && state.beginnerMode) showBeginnerPopover(btn);
});
document.addEventListener('mouseout', (e) => {
  if (e.target.closest('.bm-tip')) hideBeginnerPopover();
});
document.addEventListener('focusin', (e) => {
  const btn = e.target.closest('.bm-tip');
  if (btn && state.beginnerMode) showBeginnerPopover(btn);
});
document.addEventListener('focusout', (e) => {
  if (e.target.closest('.bm-tip')) hideBeginnerPopover();
});

document.getElementById('guide-fab')?.addEventListener('click', openGuideDrawer);
document.getElementById('btn-close-guide')?.addEventListener('click', closeGuideDrawer);
document.getElementById('guide-backdrop')?.addEventListener('click', closeGuideDrawer);
document.getElementById('beginner-mode-toggle')?.addEventListener('change', (e) => {
  applyBeginnerMode(e.target.checked);
});
document.getElementById('btn-explain').addEventListener('click', generatePortfolioExplain);
document.getElementById('btn-close-explain').addEventListener('click', closeExecutiveReportModal);
document.getElementById('ai-explain-box')?.addEventListener('click', (e) => {
  if (e.target.id === 'ai-explain-box') closeExecutiveReportModal();
});
document.getElementById('btn-exec-print')?.addEventListener('click', () => {
  window.print();
});
document.getElementById('btn-exec-copy')?.addEventListener('click', async () => {
  const btn = document.getElementById('btn-exec-copy');
  if (!lastExecutiveSummaryPlainText) return;
  try {
    await navigator.clipboard.writeText(lastExecutiveSummaryPlainText);
    if (btn) {
      const orig = btn.textContent;
      btn.textContent = '✓ Resumo Copiado!';
      setTimeout(() => { btn.textContent = orig; }, 2200);
    }
    showToast('Resumo executivo copiado para a área de transferência.');
  } catch (_) {
    showToast('Não foi possível copiar automaticamente.');
  }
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


document.addEventListener('click', (ev) => {
  const marketBtn = ev.target.closest('#btn-refresh-market-news');
  if (marketBtn) {
    loadMarketNews(true);
    return;
  }
  const assetBtn = ev.target.closest('#btn-refresh-asset-news');
  if (assetBtn) {
    const tk = assetBtn.dataset.newsTicker || state.assetDetail?.ticker || '';
    if (tk) loadAssetNews(tk, true);
  }
});

initCustomSelects();
syncCurrencySwitchers();
applyBeginnerMode(state.beginnerMode);
syncOverviewAporteShortcut();
initAuthSession();
