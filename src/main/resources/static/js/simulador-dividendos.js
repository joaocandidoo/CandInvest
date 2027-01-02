/* ==========================================================================
   CandInvest — Simulador de Dividendos & Renda Passiva (Efeito Bola de Neve)
   Modulo isolado: funcoes puras de calculo separadas da renderizacao DOM.
   ========================================================================== */

(function () {
  'use strict';

  const POPULAR_DIVIDEND_ASSETS = [
    { ticker: 'PETR4', label: 'Petrobras', tipo: 'ACAO' },
    { ticker: 'BBAS3', label: 'Banco do Brasil', tipo: 'ACAO' },
    { ticker: 'TAEE11', label: 'Taesa', tipo: 'ACAO' },
    { ticker: 'ITUB4', label: 'Itaú Unibanco', tipo: 'ACAO' },
    { ticker: 'MXRF11', label: 'Maxi Renda', tipo: 'FII' },
    { ticker: 'XPML11', label: 'XP Malls', tipo: 'FII' }
  ];

  const BAZIN_DY_PCT = 6.0;
  const GOAL_MAX_YEARS = 50;

  const simState = {
    initialized: false,
    ticker: '',
    assetName: '',
    assetType: '',
    currency: 'BRL',
    fetchedDyPct: 8.0,
    priceCents: 1000,         // R$ 10,00
    dyPct: 8.0,
    dyScenario: 'ATUAL',      // ATUAL | BAZIN | PERSONALIZADO
    initialCents: 100000,     // R$ 1.000,00
    monthlyCents: 50000,      // R$ 500,00
    years: 10,
    reinvestDividends: true,
    goalEnabled: false,
    goalMonthlyCents: 100000, // R$ 1.000,00/mes
    tableExpanded: false,
    searchDebounce: null,
    searchToken: 0,
    fetchToken: 0
  };

  /* ========================================================================
     1. Funcoes Puras de Matematica Financeira (sem acesso ao DOM)
     ======================================================================== */

  function calculateMonthlyDividendPerShare(sharePrice, annualDyPct) {
    const price = Number(sharePrice);
    const dy = Number(annualDyPct);
    if (!Number.isFinite(price) || price <= 0 || !Number.isFinite(dy) || dy <= 0) {
      return 0;
    }
    return (price * (dy / 100)) / 12;
  }

  function calculateMagicNumber(sharePrice, annualDyPct) {
    const monthlyDivPerShare = calculateMonthlyDividendPerShare(sharePrice, annualDyPct);
    if (monthlyDivPerShare <= 0) {
      return { sharesNeeded: null, monthlyDivPerShare: 0 };
    }
    return {
      sharesNeeded: Math.ceil(Number(sharePrice) / monthlyDivPerShare),
      monthlyDivPerShare
    };
  }

  function calculateDividendProjection(params) {
    const sharePrice = Math.max(0, Number(params.sharePrice) || 0);
    const annualDyPct = Math.max(0, Number(params.annualDyPct) || 0);
    const initialContribution = Math.max(0, Number(params.initialContribution) || 0);
    const monthlyContribution = Math.max(0, Number(params.monthlyContribution) || 0);
    const years = Math.min(40, Math.max(1, Math.round(Number(params.years) || 1)));
    const reinvestDividends = Boolean(params.reinvestDividends);

    const { sharesNeeded: magicNumber, monthlyDivPerShare } = calculateMagicNumber(sharePrice, annualDyPct);

    if (sharePrice <= 0) {
      return {
        valid: false,
        yearlyRows: [],
        finalShares: 0,
        finalMonthlyIncome: 0,
        finalAnnualIncome: 0,
        finalEquity: initialContribution + monthlyContribution * years * 12,
        totalContributed: initialContribution + monthlyContribution * years * 12,
        totalDividends: 0,
        magicNumber: null,
        magicYear: null,
        magicMonth: null,
        sharesToMagic: null
      };
    }

    let shares = Math.floor(initialContribution / sharePrice);
    let purchaseCash = initialContribution - shares * sharePrice;
    let unreinvestedDividends = 0;
    let totalContributed = initialContribution;
    let totalDividends = 0;
    let magicYear = (magicNumber !== null && shares >= magicNumber) ? 0 : null;
    let magicMonth = (magicNumber !== null && shares >= magicNumber) ? 0 : null;

    const yearlyRows = [];

    for (let year = 1; year <= years; year++) {
      let yearDividends = 0;

      for (let month = 1; month <= 12; month++) {
        const monthDiv = shares * monthlyDivPerShare;
        yearDividends += monthDiv;
        totalDividends += monthDiv;
        totalContributed += monthlyContribution;

        if (reinvestDividends) {
          purchaseCash += monthlyContribution + monthDiv;
        } else {
          purchaseCash += monthlyContribution;
          unreinvestedDividends += monthDiv;
        }

        const newShares = Math.floor(purchaseCash / sharePrice);
        if (newShares > 0) {
          shares += newShares;
          purchaseCash -= newShares * sharePrice;
        }

        if (magicNumber !== null && magicYear === null && shares >= magicNumber) {
          magicYear = year;
          magicMonth = (year - 1) * 12 + month;
        }
      }

      const equity = shares * sharePrice + purchaseCash + unreinvestedDividends;
      yearlyRows.push({
        year,
        totalContributed,
        shares,
        yearDividends,
        monthlyAverage: yearDividends / 12,
        totalDividends,
        equity
      });
    }

    const lastRow = yearlyRows[yearlyRows.length - 1];
    const finalMonthlyIncome = shares * monthlyDivPerShare;
    const finalAnnualIncome = finalMonthlyIncome * 12;
    const sharesToMagic = magicNumber !== null ? Math.max(0, magicNumber - shares) : null;

    return {
      valid: true,
      yearlyRows,
      finalShares: shares,
      finalMonthlyIncome,
      finalAnnualIncome,
      finalEquity: lastRow ? lastRow.equity : initialContribution,
      totalContributed: lastRow ? lastRow.totalContributed : initialContribution,
      totalDividends: lastRow ? lastRow.totalDividends : 0,
      magicNumber,
      magicYear,
      magicMonth,
      sharesToMagic
    };
  }

  function calculateGoalTimeline(params) {
    const targetMonthlyIncome = Math.max(0, Number(params.targetMonthlyIncome) || 0);
    const sharePrice = Math.max(0, Number(params.sharePrice) || 0);
    const annualDyPct = Math.max(0, Number(params.annualDyPct) || 0);
    const initialContribution = Math.max(0, Number(params.initialContribution) || 0);
    const monthlyContribution = Math.max(0, Number(params.monthlyContribution) || 0);
    const reinvestDividends = Boolean(params.reinvestDividends);
    const maxYears = Math.max(1, Number(params.maxYears) || GOAL_MAX_YEARS);

    const monthlyDivPerShare = calculateMonthlyDividendPerShare(sharePrice, annualDyPct);
    if (targetMonthlyIncome <= 0 || sharePrice <= 0 || monthlyDivPerShare <= 0) {
      return {
        valid: false,
        sharesNeeded: null,
        equityNeeded: null,
        monthsToGoal: null,
        yearsPart: 0,
        monthsPart: 0,
        reachedWithinCap: false,
        maxYears
      };
    }

    const sharesNeeded = Math.ceil(targetMonthlyIncome / monthlyDivPerShare);
    const equityNeeded = sharesNeeded * sharePrice;

    let shares = Math.floor(initialContribution / sharePrice);
    let purchaseCash = initialContribution - shares * sharePrice;

    if (shares >= sharesNeeded) {
      return {
        valid: true,
        sharesNeeded,
        equityNeeded,
        monthsToGoal: 0,
        yearsPart: 0,
        monthsPart: 0,
        reachedWithinCap: true,
        maxYears
      };
    }

    const maxMonths = maxYears * 12;
    let monthsToGoal = null;

    for (let m = 1; m <= maxMonths; m++) {
      const monthDiv = shares * monthlyDivPerShare;
      purchaseCash += reinvestDividends ? (monthlyContribution + monthDiv) : monthlyContribution;
      const bought = Math.floor(purchaseCash / sharePrice);
      if (bought > 0) {
        shares += bought;
        purchaseCash -= bought * sharePrice;
      }
      if (shares >= sharesNeeded) {
        monthsToGoal = m;
        break;
      }
    }

    return {
      valid: true,
      sharesNeeded,
      equityNeeded,
      monthsToGoal,
      yearsPart: monthsToGoal !== null ? Math.floor(monthsToGoal / 12) : 0,
      monthsPart: monthsToGoal !== null ? (monthsToGoal % 12) : 0,
      reachedWithinCap: monthsToGoal !== null,
      maxYears
    };
  }

  /* ========================================================================
     2. Helpers de Catalogo Local & Carregamento de Ativo
     ======================================================================== */

  function findCachedAsset(ticker) {
    const tk = String(ticker || '').trim().toUpperCase();
    if (!tk) return null;

    const portAssets = Array.isArray(state.portfolioData?.assets) ? state.portfolioData.assets : [];
    const fromPort = portAssets.find(a => String(a.ticker || '').toUpperCase() === tk);
    const fromOpp = state.oppItemsByTicker?.[tk] || null;
    const fromGlobal = state.globalItemsByTicker?.[tk] || null;
    const base = fromOpp || fromGlobal || fromPort;
    if (!base) return null;

    return {
      ticker: tk,
      name: base.name || fromPort?.name || tk,
      tipoAtivo: base.tipoAtivo || base.assetType || fromPort?.assetType || 'ACAO',
      moeda: resolveAssetCurrency(base, base.tipoAtivo || base.assetType),
      currentPrice: Number(base.currentPrice ?? base.precoAtual ?? fromPort?.currentPrice ?? 0),
      dividendYield12mPct: Number(base.dividendYield12mPct ?? base.dyPct ?? base.dy ?? fromPort?.dividendYield12mPct ?? 0)
    };
  }

  function collectLocalCatalogMatches(query) {
    const qUp = String(query || '').trim().toUpperCase();
    if (!qUp) return [];

    const seen = new Map();
    const register = (item) => {
      const tk = String(item?.ticker || '').trim().toUpperCase();
      if (!tk || seen.has(tk)) return;
      const name = String(item?.name || '');
      if (tk.includes(qUp) || name.toUpperCase().includes(qUp)) {
        seen.set(tk, {
          ticker: tk,
          name,
          tipoAtivo: item.tipoAtivo || item.assetType || 'ACAO',
          moeda: resolveAssetCurrency(item, item.tipoAtivo || item.assetType)
        });
      }
    };

    (state.portfolioData?.assets || []).forEach(register);
    Object.values(state.oppItemsByTicker || {}).forEach(register);
    Object.values(state.globalItemsByTicker || {}).forEach(register);

    return [...seen.values()].slice(0, 8);
  }

  async function searchSimulatorAutocomplete(query) {
    const q = String(query || '').trim();
    const dd = document.getElementById('sim-div-autocomplete');
    if (!dd) return;
    if (q.length < 1) {
      hideAutocomplete();
      return;
    }

    const searchToken = ++simState.searchToken;
    let results = collectLocalCatalogMatches(q);
    if (results.length < 5) {
      try {
        const res = await apiFetch(`/api/oportunidades?mercado=TODOS&busca=${encodeURIComponent(q)}&limite=8&pagina=1`);
        if (searchToken !== simState.searchToken) return;
        if (res.ok) {
          const data = await res.json();
          if (searchToken !== simState.searchToken) return;
          const items = Array.isArray(data.items) ? data.items : [];
          items.forEach(it => {
            if (it?.ticker) state.oppItemsByTicker[String(it.ticker).toUpperCase()] = it;
          });
          if (items.length) {
            results = items.slice(0, 8).map(it => ({
              ticker: String(it.ticker).toUpperCase(),
              name: it.name || '',
              tipoAtivo: it.tipoAtivo || it.assetType || 'ACAO',
              moeda: resolveAssetCurrency(it, it.tipoAtivo || it.assetType)
            }));
          }
        }
      } catch (_) {}
    }

    if (searchToken !== simState.searchToken) return;
    if (!results.length) {
      hideAutocomplete();
      return;
    }

    dd.innerHTML = results.map(it => `
      <button type="button" class="autocomplete-item" data-sim-ac-ticker="${escapeHtml(it.ticker)}">
        <div class="autocomplete-item-left">
          <strong>${escapeHtml(it.ticker)}</strong>
          <span class="autocomplete-item-name">${escapeHtml(it.name)}</span>
        </div>
        <div class="autocomplete-item-right">
          <span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(it.tipoAtivo))}</span>
          <span class="tipo-tag fora">${escapeHtml(it.moeda)}</span>
        </div>
      </button>
    `).join('');
    dd.classList.remove('hidden');
  }

  function hideAutocomplete() {
    const dd = document.getElementById('sim-div-autocomplete');
    if (!dd) return;
    dd.classList.add('hidden');
    dd.innerHTML = '';
  }

  function applyAssetToSimulator(assetData) {
    if (!assetData || !assetData.ticker) return;
    const tk = String(assetData.ticker).trim().toUpperCase();
    const tipo = assetData.tipoAtivo || assetData.assetType || 'ACAO';
    const currency = resolveAssetCurrency(assetData, tipo);
    const price = Number(assetData.currentPrice ?? assetData.precoAtual ?? 0);
    const dyRaw = Number(assetData.dividendYield12mPct ?? assetData.dyPct ?? assetData.dy ?? NaN);

    simState.ticker = tk;
    simState.assetName = assetData.name || tk;
    simState.assetType = tipo;
    simState.currency = currency;

    if (Number.isFinite(price) && price > 0) {
      simState.priceCents = Math.round(price * 100);
      const priceInput = document.getElementById('sim-div-price');
      if (priceInput) setMaskedCents(priceInput, simState.priceCents);
    }

    if (Number.isFinite(dyRaw) && dyRaw >= 0) {
      simState.fetchedDyPct = Number(dyRaw.toFixed(2));
      if (simState.dyScenario === 'ATUAL') {
        simState.dyPct = simState.fetchedDyPct;
      } else if (simState.dyScenario === 'BAZIN') {
        simState.dyPct = BAZIN_DY_PCT;
      }
      const dyInput = document.getElementById('sim-div-dy');
      if (dyInput) dyInput.value = simState.dyPct.toFixed(2);
    }

    const searchInput = document.getElementById('sim-div-search');
    const clearBtn = document.getElementById('sim-div-search-clear');
    if (searchInput) searchInput.value = tk;
    if (clearBtn) clearBtn.classList.toggle('hidden', !tk);

    syncCurrencyLabels();
    syncDyScenarioChips();
    renderSelectedAssetMeta();
    renderQuickCards();
    recalculateAndRender();
  }

  async function selectAssetByTicker(rawTicker, preloadedObj) {
    const tk = String(rawTicker || '').trim().toUpperCase();
    if (!tk) return;

    const token = ++simState.fetchToken;
    hideAutocomplete();
    simState.dyScenario = 'ATUAL';
    syncDyScenarioChips();

    const cached = preloadedObj || findCachedAsset(tk);
    if (cached) {
      applyAssetToSimulator(cached);
    } else {
      simState.ticker = tk;
      simState.assetName = tk;
      renderSelectedAssetMeta('Buscando cotação e DY (12m)...');
      renderQuickCards();
    }

    const hasCompleteData = Boolean(
      preloadedObj &&
      Number(preloadedObj.currentPrice) > 0 &&
      preloadedObj.dividendYield12mPct != null &&
      Number.isFinite(Number(preloadedObj.dividendYield12mPct))
    );
    if (hasCompleteData) return;

    renderSelectedAssetMeta(`Atualizando cotação e DY (12m) de ${tk}...`);

    try {
      const res = await apiFetch(`/api/ativos/${encodeURIComponent(tk)}?periodo=1A`);
      if (token !== simState.fetchToken) return;
      if (!res.ok) {
        renderSelectedAssetMeta();
        return;
      }
      const body = await res.json();
      if (token !== simState.fetchToken) return;
      simState.dyScenario = 'ATUAL';
      applyAssetToSimulator(body);
    } catch (_) {
      if (token === simState.fetchToken) renderSelectedAssetMeta();
    }
  }

  /* ========================================================================
     3. Renderizacao do DOM (separada da matematica financeira)
     ======================================================================== */

  function syncCurrencyLabels() {
    const sym = simState.currency === 'USD' ? 'US$' : 'R$';
    const priceCur = document.getElementById('sim-div-price-cur');
    const pricePrefix = document.getElementById('sim-div-price-prefix');
    if (priceCur) priceCur.textContent = sym;
    if (pricePrefix) pricePrefix.textContent = sym;
    document.querySelectorAll('[data-sim-cur-prefix]').forEach(el => {
      el.textContent = sym;
    });
  }

  function syncDyScenarioChips() {
    document.querySelectorAll('[data-sim-dy-scenario]').forEach(btn => {
      btn.classList.toggle('active', btn.dataset.simDyScenario === simState.dyScenario);
    });
  }

  function syncAmountChipGroup(selector, dataAttr, currentValue) {
    document.querySelectorAll(selector).forEach(btn => {
      btn.classList.toggle('active', Number(btn.dataset[dataAttr]) === Number(currentValue));
    });
  }

  function renderSelectedAssetMeta(customHint) {
    const badge = document.getElementById('sim-div-selected-badge');
    const meta = document.getElementById('sim-div-asset-meta');

    if (badge) {
      if (simState.ticker) {
        badge.innerHTML = `
          <span class="ticker-pill">${escapeHtml(simState.ticker)}</span>
          <span class="tipo-tag">${escapeHtml(formatTipoAtivoLabel(simState.assetType || 'ACAO'))}</span>
        `;
        badge.classList.remove('hidden');
      } else {
        badge.classList.add('hidden');
        badge.innerHTML = '';
      }
    }

    if (meta) {
      if (customHint) {
        meta.textContent = customHint;
      } else if (simState.ticker) {
        const dyText = Number.isFinite(simState.fetchedDyPct) ? pct(simState.fetchedDyPct) : 'N/D';
        meta.textContent = `${simState.assetName} · DY 12m ref.: ${dyText}`;
      } else {
        meta.textContent = 'Selecione um ativo ou ajuste preço e DY manualmente';
      }
    }
  }

  function buildQuickCardHtml(item) {
    const active = simState.ticker === item.ticker ? 'active' : '';
    const subText = item.sub || formatTipoAtivoLabel(item.tipo || 'ACAO');
    const titleText = `${item.ticker} — ${subText}`;
    return `
      <button type="button" class="sim-div-quick-card ${active}" data-sim-quick-ticker="${escapeHtml(item.ticker)}" title="${escapeHtml(titleText)}">
        <span class="sim-div-qc-ticker">${escapeHtml(item.ticker)}</span>
        <span class="sim-div-qc-sub">${escapeHtml(subText)}</span>
      </button>
    `;
  }

  function renderQuickCards() {
    const portBox = document.getElementById('sim-div-portfolio-cards');
    const popBox = document.getElementById('sim-div-popular-cards');

    if (portBox) {
      const assets = (Array.isArray(state.portfolioData?.assets) ? state.portfolioData.assets : []).slice(0, 8);
      if (!assets.length) {
        portBox.innerHTML = '<span class="section-hint">Nenhum ativo cadastrado na carteira ainda.</span>';
      } else {
        portBox.innerHTML = assets.map(a => {
          const tk = String(a.ticker || '').toUpperCase();
          const dy = Number(a.dividendYield12mPct ?? state.oppItemsByTicker?.[tk]?.dyPct ?? NaN);
          const sub = Number.isFinite(dy) && dy > 0
            ? `DY ${pct(dy)}`
            : formatTipoAtivoLabel(a.assetType || a.tipoAtivo);
          return buildQuickCardHtml({ ticker: tk, sub, tipo: a.assetType || a.tipoAtivo });
        }).join('');
      }
    }

    if (popBox) {
      popBox.innerHTML = POPULAR_DIVIDEND_ASSETS.map(p => {
        const cached = state.oppItemsByTicker?.[p.ticker];
        const dy = Number(cached?.dyPct ?? cached?.dividendYield12mPct ?? NaN);
        const sub = Number.isFinite(dy) && dy > 0 ? `DY ${pct(dy)}` : p.label;
        return buildQuickCardHtml({ ticker: p.ticker, sub, tipo: p.tipo });
      }).join('');
    }
  }

  function renderKpis(projection) {
    const cur = simState.currency;
    const fmt = (v) => fmtMoney(v, cur);
    const totalAportado = projection.totalContributed;
    const divRatioPct = totalAportado > 0 ? (projection.totalDividends / totalAportado) * 100 : 0;

    let magicSub;
    if (projection.magicNumber === null) {
      magicSub = 'Informe um DY acima de 0% para calcular o Número Mágico';
    } else if (projection.magicYear === 0) {
      magicSub = `Nº Mágico: ${fmtPtBrNumber(projection.magicNumber, 0)} cotas · já atingido no aporte inicial`;
    } else if (projection.magicYear !== null) {
      magicSub = `Nº Mágico: ${fmtPtBrNumber(projection.magicNumber, 0)} cotas · atingido no Ano ${projection.magicYear}`;
    } else {
      magicSub = `Nº Mágico: ${fmtPtBrNumber(projection.magicNumber, 0)} cotas · faltam ${fmtPtBrNumber(projection.sharesToMagic, 0)}`;
    }

    const kpis = [
      {
        label: 'Renda Passiva Final',
        value: `${fmt(projection.finalMonthlyIncome)}/mês`,
        cls: 'pos',
        sub: `${fmt(projection.finalAnnualIncome)}/ano · DY ${pct(simState.dyPct)}`
      },
      {
        label: 'Cotas Estimadas + Nº Mágico',
        value: `${fmtPtBrNumber(projection.finalShares, 0)} cotas`,
        cls: 'gold',
        sub: magicSub
      },
      {
        label: 'Patrimônio Acumulado',
        value: fmt(projection.finalEquity),
        cls: '',
        sub: `${simState.reinvestDividends ? 'Com Bola de Neve' : 'Sem reinvestir'} em ${simState.years} ${simState.years === 1 ? 'ano' : 'anos'}`
      },
      {
        label: 'Aportado vs. Dividendos',
        value: fmt(projection.totalDividends),
        cls: projection.totalDividends > 0 ? 'pos' : '',
        sub: `Aportado: ${fmt(totalAportado)} · Proventos: +${pct(divRatioPct)}`
      }
    ];

    renderKpiCards('sim-div-kpis', kpis);
  }

  function renderProjectionChart(yearlyRows) {
    const box = document.getElementById('sim-div-chart');
    if (!box) return;

    const legendLabel = document.getElementById('sim-div-legend-div-label');
    if (legendLabel) {
      legendLabel.textContent = simState.reinvestDividends ? 'Dividendos Reinvestidos' : 'Dividendos Acumulados';
    }

    if (!Array.isArray(yearlyRows) || !yearlyRows.length) {
      box.innerHTML = '<div class="chart-empty">Informe um preço de cota maior que zero para gerar a projeção.</div>';
      return;
    }

    const cur = simState.currency;
    const fmt = (v) => fmtMoney(v, cur);
    const maxEquity = Math.max(...yearlyRows.map(r => r.equity), 1);
    const maxV = maxEquity * 1.14;

    const yTicks = Array.from({ length: 5 }, (_, t) => {
      const ratio = t / 4;
      const val = maxV - ratio * maxV;
      return { t, ratio, label: fmt(val) };
    });

    const maxYLabelLen = Math.max(...yTicks.map(tk => tk.label.length));
    const w = 720;
    const h = 264;
    const padL = Math.max(98, Math.ceil(maxYLabelLen * 6.8 + 22));
    const padR = 20;
    const padT = 22;
    const padB = 34;
    const plotW = w - padL - padR;
    const plotH = h - padT - padB;

    const yGridHtml = yTicks.map(({ t, ratio, label }) => {
      const ty = padT + ratio * plotH;
      return `
        <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="${t === 4 ? '0' : '2,3'}" stroke-width="1"/>
        <text x="${padL - 10}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10.5" text-anchor="end">${escapeHtml(label)}</text>
      `;
    }).join('');

    const slot = plotW / yearlyRows.length;
    const barW = Math.min(40, Math.max(8, slot * 0.58));
    const labelStep = yearlyRows.length > 15 ? Math.ceil(yearlyRows.length / 10) : (yearlyRows.length > 10 ? 2 : 1);

    const barsHtml = yearlyRows.map((row, idx) => {
      const x = padL + idx * slot + (slot - barW) / 2;
      const totalH = Math.max(2, (row.equity / maxV) * plotH);
      const contribH = Math.max(0, (row.totalContributed / maxV) * plotH);
      const divH = Math.max(0, totalH - contribH);

      const yContrib = h - padB - contribH;
      const yDiv = yContrib - divH;

      const showXLabel = idx === 0 || idx === yearlyRows.length - 1 || ((idx + 1) % labelStep === 0);
      const xLabel = showXLabel
        ? `<text x="${(x + barW / 2).toFixed(1)}" y="${h - 10}" fill="#9aa5b1" font-size="10" text-anchor="middle">Ano ${row.year}</text>`
        : '';

      return `
        <g data-idx="${idx}" style="cursor:pointer">
          <rect x="${x.toFixed(1)}" y="${yContrib.toFixed(1)}" width="${barW.toFixed(1)}" height="${contribH.toFixed(1)}" rx="2" fill="#d4af6a" opacity="0.86"/>
          ${divH > 0.5 ? `<rect x="${x.toFixed(1)}" y="${yDiv.toFixed(1)}" width="${barW.toFixed(1)}" height="${divH.toFixed(1)}" rx="2" fill="#2dd4a0" opacity="0.92"/>` : ''}
          <rect x="${(padL + idx * slot).toFixed(1)}" y="${padT}" width="${slot.toFixed(1)}" height="${plotH}" fill="transparent"/>
        </g>
        ${xLabel}
      `;
    }).join('');

    box.innerHTML = `
      <div class="chart-tooltip" id="sim-div-chart-tip"></div>
      <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
        ${yGridHtml}
        <line x1="${padL}" y1="${padT}" x2="${padL}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
        <line x1="${padL}" y1="${h - padB}" x2="${w - padR}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
        ${barsHtml}
      </svg>
    `;

    attachChartTooltip(box, 'sim-div-chart-tip', yearlyRows, (row) => `
      <div><strong>Ano ${row.year}</strong> · ${fmtPtBrNumber(row.shares, 0)} cotas</div>
      <div>Patrimônio: <strong>${fmt(row.equity)}</strong></div>
      <div style="color:#d4af6a">Total Aportado: ${fmt(row.totalContributed)}</div>
      <div style="color:#2dd4a0">${simState.reinvestDividends ? 'Div. Reinvestidos' : 'Div. Acumulados'}: ${fmt(row.totalDividends)}</div>
      <div style="color:#b0bac5">Média Mensal: ${fmt(row.monthlyAverage)}/mês</div>
    `);
  }

  function renderYearlyTable(yearlyRows) {
    const tbody = document.getElementById('sim-div-table-body');
    const toggleBtn = document.getElementById('sim-div-toggle-table');
    const wrap = document.getElementById('sim-div-table-wrap');
    if (!tbody) return;

    const cur = simState.currency;
    const fmt = (v) => fmtMoney(v, cur);

    if (!Array.isArray(yearlyRows) || !yearlyRows.length) {
      tbody.innerHTML = '<tr><td colspan="6" class="section-hint" style="text-align:center;padding:18px;">Sem dados para exibir.</td></tr>';
    } else {
      tbody.innerHTML = yearlyRows.map(row => `
        <tr>
          <td><strong>Ano ${row.year}</strong></td>
          <td class="num">${fmt(row.totalContributed)}</td>
          <td class="num">${fmtPtBrNumber(row.shares, 0)}</td>
          <td class="num pos">${fmt(row.yearDividends)}</td>
          <td class="num pos">${fmt(row.monthlyAverage)}</td>
          <td class="num"><strong>${fmt(row.equity)}</strong></td>
        </tr>
      `).join('');
    }

    if (wrap) wrap.classList.toggle('hidden', !simState.tableExpanded);
    if (toggleBtn) {
      toggleBtn.setAttribute('aria-expanded', String(simState.tableExpanded));
      toggleBtn.textContent = simState.tableExpanded
        ? 'Recolher tabela ano a ano ▴'
        : `Expandir tabela ano a ano (${yearlyRows.length} ${yearlyRows.length === 1 ? 'ano' : 'anos'}) ▾`;
    }
  }

  function formatDurationPtBr(yearsPart, monthsPart) {
    const parts = [];
    if (yearsPart > 0) parts.push(`${yearsPart} ${yearsPart === 1 ? 'ano' : 'anos'}`);
    if (monthsPart > 0) parts.push(`${monthsPart} ${monthsPart === 1 ? 'mês' : 'meses'}`);
    return parts.length ? parts.join(' e ') : 'Menos de 1 mês';
  }

  function renderGoalPanel(goal, targetMonthlyIncome) {
    const panel = document.getElementById('sim-div-goal-panel');
    const resultEl = document.getElementById('sim-div-goal-result');
    if (panel) panel.classList.toggle('hidden', !simState.goalEnabled);
    if (!simState.goalEnabled || !resultEl) return;

    const cur = simState.currency;
    const fmt = (v) => fmtMoney(v, cur);

    if (!goal.valid) {
      resultEl.innerHTML = '<div class="section-hint">Informe preço da cota, DY anual e meta mensal acima de zero para calcular.</div>';
      return;
    }

    let timeText;
    if (goal.monthsToGoal === 0) {
      timeText = 'Atingida no aporte inicial';
    } else if (goal.reachedWithinCap) {
      timeText = formatDurationPtBr(goal.yearsPart, goal.monthsPart);
    } else {
      timeText = `Acima de ${goal.maxYears} anos`;
    }

    resultEl.innerHTML = `
      <div class="sim-div-goal-metrics">
        <div class="sim-div-goal-tile">
          <span>Cotas Necessárias</span>
          <strong class="tabular">${fmtPtBrNumber(goal.sharesNeeded, 0)} cotas</strong>
          <small>Para gerar ${fmt(targetMonthlyIncome)}/mês</small>
        </div>
        <div class="sim-div-goal-tile">
          <span>Patrimônio Necessário</span>
          <strong class="tabular gold">${fmt(goal.equityNeeded)}</strong>
          <small>Com DY de ${pct(simState.dyPct)} a.a.</small>
        </div>
        <div class="sim-div-goal-tile">
          <span>Tempo Estimado</span>
          <strong class="tabular pos">${escapeHtml(timeText)}</strong>
          <small>${simState.reinvestDividends ? 'Reinvestindo dividendos' : 'Sem reinvestir dividendos'}</small>
        </div>
      </div>
    `;
  }

  function recalculateAndRender() {
    const sharePrice = simState.priceCents / 100;
    const initialContribution = simState.initialCents / 100;
    const monthlyContribution = simState.monthlyCents / 100;

    const projection = calculateDividendProjection({
      sharePrice,
      annualDyPct: simState.dyPct,
      initialContribution,
      monthlyContribution,
      years: simState.years,
      reinvestDividends: simState.reinvestDividends
    });

    renderKpis(projection);
    renderProjectionChart(projection.yearlyRows);
    renderYearlyTable(projection.yearlyRows);

    if (simState.goalEnabled) {
      const targetMonthlyIncome = simState.goalMonthlyCents / 100;
      const goal = calculateGoalTimeline({
        targetMonthlyIncome,
        sharePrice,
        annualDyPct: simState.dyPct,
        initialContribution,
        monthlyContribution,
        reinvestDividends: simState.reinvestDividends,
        maxYears: GOAL_MAX_YEARS
      });
      renderGoalPanel(goal, targetMonthlyIncome);
    } else {
      renderGoalPanel({ valid: false }, 0);
    }
  }

  /* ========================================================================
     4. Eventos (vinculados uma unica vez) & Pontos de Entrada Publicos
     ======================================================================== */

  function setYears(rawYears) {
    const clamped = Math.min(40, Math.max(1, Math.round(Number(rawYears) || 1)));
    simState.years = clamped;

    const inputEl = document.getElementById('sim-div-years-input');
    const sliderEl = document.getElementById('sim-div-years-slider');
    if (inputEl && Number(inputEl.value) !== clamped) inputEl.value = String(clamped);
    if (sliderEl) sliderEl.value = String(Math.min(30, clamped));

    syncAmountChipGroup('[data-sim-years]', 'simYears', clamped);
    recalculateAndRender();
  }

  function bindSimulatorEventsOnce() {
    if (simState.initialized) return;
    const pane = document.getElementById('port-pane-dividendos');
    if (!pane) return;
    simState.initialized = true;

    const priceEl = document.getElementById('sim-div-price');
    const initialEl = document.getElementById('sim-div-initial');
    const monthlyEl = document.getElementById('sim-div-monthly');
    const goalEl = document.getElementById('sim-div-goal-input');
    const dyEl = document.getElementById('sim-div-dy');
    const searchEl = document.getElementById('sim-div-search');
    const searchClearEl = document.getElementById('sim-div-search-clear');
    const yearsInputEl = document.getElementById('sim-div-years-input');
    const yearsSliderEl = document.getElementById('sim-div-years-slider');
    const reinvestEl = document.getElementById('sim-div-reinvest');
    const goalToggleEl = document.getElementById('sim-div-goal-toggle');
    const toggleTableEl = document.getElementById('sim-div-toggle-table');

    if (priceEl) {
      bindBrlCurrencyMask(priceEl, simState.priceCents, (cents) => {
        simState.priceCents = cents;
        recalculateAndRender();
      });
    }
    if (initialEl) {
      bindBrlCurrencyMask(initialEl, simState.initialCents, (cents) => {
        simState.initialCents = cents;
        syncAmountChipGroup('[data-sim-initial-cents]', 'simInitialCents', cents);
        recalculateAndRender();
      });
    }
    if (monthlyEl) {
      bindBrlCurrencyMask(monthlyEl, simState.monthlyCents, (cents) => {
        simState.monthlyCents = cents;
        syncAmountChipGroup('[data-sim-monthly-cents]', 'simMonthlyCents', cents);
        recalculateAndRender();
      });
    }
    if (goalEl) {
      bindBrlCurrencyMask(goalEl, simState.goalMonthlyCents, (cents) => {
        simState.goalMonthlyCents = cents;
        syncAmountChipGroup('[data-sim-goal-cents]', 'simGoalCents', cents);
        recalculateAndRender();
      });
    }

    dyEl?.addEventListener('input', (e) => {
      const parsed = parseFloat(String(e.target.value).replace(',', '.'));
      simState.dyPct = Number.isFinite(parsed) ? Math.min(100, Math.max(0, parsed)) : 0;
      simState.dyScenario = 'PERSONALIZADO';
      syncDyScenarioChips();
      recalculateAndRender();
    });

    searchEl?.addEventListener('input', (e) => {
      const val = e.target.value;
      searchClearEl?.classList.toggle('hidden', !val.trim());
      if (simState.searchDebounce) clearTimeout(simState.searchDebounce);
      simState.searchDebounce = setTimeout(() => searchSimulatorAutocomplete(val), 180);
    });
    searchEl?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') {
        e.preventDefault();
        const tk = searchEl.value.trim().toUpperCase();
        if (tk) selectAssetByTicker(tk);
      }
    });
    searchClearEl?.addEventListener('click', () => {
      if (searchEl) searchEl.value = '';
      searchClearEl.classList.add('hidden');
      hideAutocomplete();
      searchEl?.focus();
    });

    yearsInputEl?.addEventListener('input', (e) => setYears(e.target.value));
    yearsSliderEl?.addEventListener('input', (e) => setYears(e.target.value));

    reinvestEl?.addEventListener('change', (e) => {
      simState.reinvestDividends = e.target.checked;
      recalculateAndRender();
    });

    goalToggleEl?.addEventListener('change', (e) => {
      simState.goalEnabled = e.target.checked;
      recalculateAndRender();
    });

    toggleTableEl?.addEventListener('click', () => {
      simState.tableExpanded = !simState.tableExpanded;
      recalculateAndRender();
    });

    // Delegacao de cliques isolada dentro da aba do simulador
    pane.addEventListener('click', (e) => {
      const acBtn = e.target.closest('[data-sim-ac-ticker]');
      if (acBtn) {
        selectAssetByTicker(acBtn.dataset.simAcTicker);
        return;
      }

      const quickBtn = e.target.closest('[data-sim-quick-ticker]');
      if (quickBtn) {
        selectAssetByTicker(quickBtn.dataset.simQuickTicker);
        return;
      }

      const dyStepBtn = e.target.closest('[data-sim-dy-step]');
      if (dyStepBtn) {
        const delta = parseFloat(dyStepBtn.dataset.simDyStep);
        if (Number.isFinite(delta)) {
          const nextDy = Math.min(100, Math.max(0, Number((simState.dyPct + delta).toFixed(2))));
          simState.dyPct = nextDy;
          simState.dyScenario = 'PERSONALIZADO';
          if (dyEl) dyEl.value = nextDy.toFixed(2);
          syncDyScenarioChips();
          recalculateAndRender();
        }
        return;
      }

      const dyChip = e.target.closest('[data-sim-dy-scenario]');
      if (dyChip) {
        const scenario = dyChip.dataset.simDyScenario;
        simState.dyScenario = scenario;
        syncDyScenarioChips();
        if (scenario === 'ATUAL') {
          simState.dyPct = simState.fetchedDyPct;
          if (dyEl) dyEl.value = simState.dyPct.toFixed(2);
          recalculateAndRender();
        } else if (scenario === 'BAZIN') {
          simState.dyPct = BAZIN_DY_PCT;
          if (dyEl) dyEl.value = BAZIN_DY_PCT.toFixed(2);
          recalculateAndRender();
        } else {
          dyEl?.focus();
          dyEl?.select();
        }
        return;
      }

      const initChip = e.target.closest('[data-sim-initial-cents]');
      if (initChip) {
        const cents = Number(initChip.dataset.simInitialCents);
        simState.initialCents = cents;
        if (initialEl) setMaskedCents(initialEl, cents);
        syncAmountChipGroup('[data-sim-initial-cents]', 'simInitialCents', cents);
        recalculateAndRender();
        return;
      }

      const monthChip = e.target.closest('[data-sim-monthly-cents]');
      if (monthChip) {
        const cents = Number(monthChip.dataset.simMonthlyCents);
        simState.monthlyCents = cents;
        if (monthlyEl) setMaskedCents(monthlyEl, cents);
        syncAmountChipGroup('[data-sim-monthly-cents]', 'simMonthlyCents', cents);
        recalculateAndRender();
        return;
      }

      const yearChip = e.target.closest('[data-sim-years]');
      if (yearChip) {
        setYears(yearChip.dataset.simYears);
        return;
      }

      const goalChip = e.target.closest('[data-sim-goal-cents]');
      if (goalChip) {
        const cents = Number(goalChip.dataset.simGoalCents);
        simState.goalMonthlyCents = cents;
        if (goalEl) setMaskedCents(goalEl, cents);
        syncAmountChipGroup('[data-sim-goal-cents]', 'simGoalCents', cents);
        recalculateAndRender();
        return;
      }

      if (!e.target.closest('.autocomplete-field')) {
        hideAutocomplete();
      }
    });
  }

  function initSimuladorDividendos() {
    bindSimulatorEventsOnce();
    syncCurrencyLabels();
    syncDyScenarioChips();
    renderQuickCards();
    renderSelectedAssetMeta();
    recalculateAndRender();

    // Se nenhum ativo foi escolhido ainda, pre-seleciona o primeiro da carteira ou PETR4
    if (!simState.ticker) {
      const firstPortfolio = state.portfolioData?.assets?.[0]?.ticker;
      selectAssetByTicker(firstPortfolio || POPULAR_DIVIDEND_ASSETS[0].ticker);
    }
  }

  function openDividendSimulatorForAsset(assetOrTicker) {
    if (!assetOrTicker) return;
    showHomeView();
    state.activePortfolioSubTab = 'dividendos';
    switchMainTab('portfolio');

    bindSimulatorEventsOnce();
    if (typeof assetOrTicker === 'string') {
      selectAssetByTicker(assetOrTicker);
    } else if (assetOrTicker.ticker) {
      selectAssetByTicker(assetOrTicker.ticker, assetOrTicker);
    }
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  window.initSimuladorDividendos = initSimuladorDividendos;
  window.openDividendSimulatorForAsset = openDividendSimulatorForAsset;
})();
