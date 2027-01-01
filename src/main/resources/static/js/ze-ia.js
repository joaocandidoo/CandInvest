/* ==========================================================================
   CandInvest — Parecer Executivo, Extracao de PDF & Copiloto Ze IA
   ========================================================================== */

/* ==========================================================================
   8. Parecer Executivo, Extracao de PDF e Ze IA
   ========================================================================== */

let lastExecutiveSummaryPlainText = '';

function closeExecutiveReportModal() {
  const panel = document.getElementById('ai-explain-box');
  if (panel) panel.classList.add('hidden');
  document.body.classList.remove('exec-modal-open');
}

async function generatePortfolioExplain() {
  const panel = document.getElementById('ai-explain-box');
  const bodyEl = document.getElementById('ai-explain-body');
  const metaEl = document.getElementById('ai-explain-meta');
  if (!panel || !bodyEl) return;

  panel.classList.remove('hidden');
  document.body.classList.add('exec-modal-open');
  metaEl.textContent = 'Consolidando dossiê patrimonial...';
  bodyEl.innerHTML = `
    <div class="exec-loading-state">
      <div class="exec-spinner"></div>
      <p>Compilando posição consolidada, metas, alertas de risco, proventos, situação fiscal e parecer analítico da Tese CandInvest...</p>
    </div>
  `;

  const cur = state.displayCurrency || 'BRL';
  const nowDate = new Date();
  const mesAtual = `${nowDate.getFullYear()}-${String(nowDate.getMonth() + 1).padStart(2, '0')}`;

  const [explainRes, resumoRes, metasRes, irRes, provRes] = await Promise.all([
    apiFetch('/api/portfolio/ai-explain', { method: 'POST' }).then(r => r.ok ? r.json() : null).catch(() => null),
    state.portfolioData && String(state.portfolioData.moeda || 'BRL').toUpperCase() === cur
      ? Promise.resolve(state.portfolioData)
      : apiFetch(`/api/carteira/resumo?moeda=${encodeURIComponent(cur)}`).then(r => r.ok ? r.json() : null).catch(() => state.portfolioData),
    apiFetch('/api/carteira/metas').then(r => r.ok ? r.json() : null).catch(() => state.metasData),
    apiFetch(`/api/carteira/imposto-renda?mes=${encodeURIComponent(mesAtual)}`).then(r => r.ok ? r.json() : null).catch(() => state.irData),
    apiFetch(`/api/carteira/proventos-agenda?moeda=${encodeURIComponent(cur)}&periodo=1A`).then(r => r.ok ? r.json() : null).catch(() => state.proventosData)
  ]);

  const d = resumoRes || state.portfolioData || {};
  const assets = Array.isArray(d.assets) ? d.assets : [];
  const fmtCur = (v) => fmtMoney(v, cur);
  const fxRate = Number(d.fxRateUsdBrl || state.fxRateUsdBrl || 5.75);
  const selicPct = Number(d.selicNominalPct ?? 13.75);
  const ntnbPct = Number(d.ntnbRealRatePct ?? 7.39);
  const usT10yPct = 4.30;

  const totalPat = Number(d.totalCurrentValue || 0);
  const totalCost = Number(d.totalInvested || 0);
  const totalPnl = Number(d.totalProfitLoss || 0);
  const totalPnlPct = Number(d.totalProfitLossPct || 0);
  const estAnnual = provRes?.totalRecebido12m != null ? Number(provRes.totalRecebido12m) : Number(d.estimatedAnnualIncome || 0);
  const estMonthly = provRes?.mediaMensal12m != null ? Number(provRes.mediaMensal12m) : Number(d.estimatedMonthlyIncome || (estAnnual / 12));
  const yocPct = provRes?.yieldOnCost12mPct != null
    ? Number(provRes.yieldOnCost12mPct)
    : (totalCost > 0 ? (estAnnual / totalCost) * 100 : Number(d.portfolioDividendYieldPct || 0));
  const hhiVal = Number(d.hhiConcentration || 0);
  const effAssets = Number(d.effectiveAssetCount || 0);

  // Exposicao internacional
  let extVal = 0;
  const verdictCounts = { COMPRAR: 0, AGUARDAR: 0, CARO: 0, EVITAR: 0, INCONCLUSIVO: 0 };
  const classActualMap = {};
  assets.forEach(a => {
    const cls = normalizeAssetClassKey(a.tipoAtivo || a.assetType, a.moeda);
    const val = Number(a.currentValue || 0);
    classActualMap[cls] = (classActualMap[cls] || 0) + val;
    if (cls === 'GLOBAL' || cls === 'BDR' || String(a.moeda || '').toUpperCase() === 'USD') {
      extVal += val;
    }
    const v = String(a.evaluation?.verdict || a.verdict || 'AGUARDAR').toUpperCase();
    if (verdictCounts[v] != null) verdictCounts[v]++;
  });
  const extPct = totalPat > 0 ? (extVal / totalPat) * 100 : 0;

  // Alocacao Atual vs Meta
  const metasList = Array.isArray(metasRes?.metas) ? metasRes.metas : [];
  const allocRows = (metasList.length ? metasList : METAS_CLASS_ORDER.map(c => ({
    classe: c,
    percentualAtual: totalPat > 0 ? ((classActualMap[c] || 0) / totalPat) * 100 : 0,
    percentualAlvo: 0
  }))).filter(m => Number(m.percentualAtual || 0) > 0.01 || Number(m.percentualAlvo || 0) > 0.01);

  const alerts = Array.isArray(d.concentrationAlerts) ? d.concentrationAlerts : [];
  const investorName = state.user?.name || state.user?.email || 'Investidor CandInvest';
  const issuedAt = nowDate.toLocaleString('pt-BR', {
    day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'
  });

  // Sintese estruturada em 3 pilares: Pontos Fortes, Pontos de Atencao e Recomendacoes de Proximo Aporte
  const comprarAssets = assets.filter(a => String(a.evaluation?.verdict || '').toUpperCase() === 'COMPRAR');
  const caroEvitarAssets = assets.filter(a => ['CARO', 'EVITAR'].includes(String(a.evaluation?.verdict || '').toUpperCase()));
  const strongPoints = [];
  if (comprarAssets.length > 0) {
    strongPoints.push(`${comprarAssets.length} ativo(s) da carteira estão com selo COMPRAR pela Regra Dual (${comprarAssets.slice(0, 4).map(a => a.ticker).join(', ')}).`);
  }
  if (yocPct >= 6) {
    strongPoints.push(`Yield on Cost projetado de ${pct(yocPct)}, superando o piso histórico de 6% da estratégia Bazin.`);
  } else if (estAnnual > 0) {
    strongPoints.push(`Renda passiva recorrente estimada em ${fmtCur(estMonthly)}/mês (${fmtCur(estAnnual)}/ano).`);
  }
  if (effAssets >= 5) {
    strongPoints.push(`Boa diversificação efetiva (${effAssets.toFixed(1).replace('.', ',')} ativos equivalentes · HHI ${hhiVal.toFixed(4).replace('.', ',')}).`);
  }
  if (extPct >= 5) {
    strongPoints.push(`Proteção cambial ativa com ${pct(extPct)} do patrimônio exposto ao exterior.`);
  }
  if (!strongPoints.length) {
    strongPoints.push('Carteira consolidada com acompanhamento em tempo real e controle de preço médio RFB.');
  }

  const attentionPoints = [];
  if (alerts.length) {
    alerts.forEach(al => attentionPoints.push(al));
  }
  if (caroEvitarAssets.length) {
    attentionPoints.push(`${caroEvitarAssets.length} ativo(s) classificados como CARO/EVITAR (${caroEvitarAssets.map(a => a.ticker).join(', ')}): pausar novos aportes nesses papéis.`);
  }
  const underweight = allocRows
    .map(m => ({ classe: m.classe, diff: Number(m.percentualAlvo || 0) - Number(m.percentualAtual || 0) }))
    .filter(m => m.diff >= 3)
    .sort((a, b) => b.diff - a.diff);
  if (underweight.length) {
    attentionPoints.push(`Classes abaixo da meta: ${underweight.slice(0, 3).map(u => `${formatTipoAtivoLabel(u.classe)} (-${u.diff.toFixed(1).replace('.', ',')} p.p.)`).join(', ')}.`);
  }
  if (extPct < 5 && totalPat > 0) {
    attentionPoints.push(`Exposição internacional baixa (${pct(extPct)}): considere diversificação gradual em ativos USD/Globais.`);
  }
  if (!attentionPoints.length) {
    attentionPoints.push('Nenhum desvio crítico de concentração ou risco de solvência detectado na data de emissão.');
  }

  const recs = [];
  const suggestedFromPortfolio = assets
    .filter(a => Number(a.suggestedContribution || 0) > 0)
    .sort((a, b) => Number(b.suggestedContribution || 0) - Number(a.suggestedContribution || 0));
  if (suggestedFromPortfolio.length) {
    suggestedFromPortfolio.slice(0, 4).forEach(a => {
      recs.push(`Direcionar ${fmtCur(a.suggestedContribution)} para ${a.ticker} (${formatTipoAtivoLabel(a.tipoAtivo || a.assetType)} · Nota ${a.evaluation?.candivestScore ?? '—'}/100).`);
    });
  } else if (underweight.length) {
    recs.push(`Priorizar o próximo aporte nas classes subalocadas: ${underweight.slice(0, 2).map(u => formatTipoAtivoLabel(u.classe)).join(' e ')}, selecionando apenas ativos com selo COMPRAR.`);
  } else {
    recs.push('Manter disciplina de aportes mensais exclusivamente em ativos com selo COMPRAR, sem girar a carteira.');
  }

  // Situacao Fiscal (Isentometro)
  const vendasMes = Number(irRes?.vendasMesAcoesBrl ?? 0);
  const limiteIsencao = Number(irRes?.limiteIsencaoBrl ?? 20000);
  const percIsencao = Math.min(100, Number(irRes?.percentualUsado ?? (limiteIsencao > 0 ? (vendasMes / limiteIsencao) * 100 : 0)));
  const saldoIsencao = Number(irRes?.saldoRestanteIsencao ?? Math.max(0, limiteIsencao - vendasMes));
  const statusIsencao = String(irRes?.statusIsencao || 'ISENTO').toUpperCase();
  const statusIsencaoLabel = statusIsencao === 'TRIBUTAVEL'
    ? 'Tributável (> R$ 20k)'
    : (statusIsencao === 'ATENCAO_PROXIMO_LIMITE' ? 'Atenção: próx. limite' : 'Isento (≤ R$ 20k)');

  // Proximos proventos
  const proximosProv = Array.isArray(provRes?.proximosProventos) ? provRes.proximosProventos.slice(0, 5) : [];

  const engineLabel = explainRes?.engineMode
    ? `${explainRes.engineMode}${explainRes.cached ? ' · Cache SQLite' : ''}`
    : 'Motor Determinístico (ThesisEngine)';
  metaEl.textContent = `Motor: ${engineLabel} · Emitido em ${issuedAt}`;

  const sortedAssets = [...assets].sort((a, b) => Number(b.currentValue || 0) - Number(a.currentValue || 0));
  const pnlSign = totalPnl >= 0 ? '+' : '';

  bodyEl.innerHTML = `
    <!-- CABECALHO INSTITUCIONAL -->
    <header class="exec-header">
      <div class="exec-brand-row">
        <div>
          <div class="exec-brand-mark">CandInvest <span class="exec-brand-wealth">WEALTH</span></div>
          <h2 id="exec-report-title" class="exec-doc-title">Dossiê Patrimonial &amp; Parecer Executivo</h2>
        </div>
        <div class="exec-meta-grid tabular">
          <div><span>Investidor</span><strong>${escapeHtml(investorName)}</strong></div>
          <div><span>Emissão</span><strong>${escapeHtml(issuedAt)}</strong></div>
          <div><span>Moeda Base</span><strong>${escapeHtml(cur)}</strong></div>
        </div>
      </div>
      <div class="exec-macro-strip tabular">
        <span><strong>Selic:</strong> ${pct(selicPct)} a.a.</span>
        <span><strong>NTN-B Real:</strong> IPCA + ${pct(ntnbPct)}</span>
        <span><strong>USD/BRL:</strong> R$ ${fxRate.toFixed(2).replace('.', ',')}</span>
        <span><strong>US Treasury 10Y:</strong> ${pct(usT10yPct)}</span>
      </div>
    </header>

    <!-- BLOCO 1: SUMARIO EXECUTIVO (KPIs) -->
    <section class="exec-block">
      <h3 class="exec-block-title"><span class="exec-block-num">01</span> Sumário Executivo</h3>
      <div class="exec-kpi-grid tabular">
        <div class="exec-kpi">
          <span>Patrimônio Consolidado</span>
          <strong>${fmtCur(totalPat)}</strong>
          <small>${assets.length} ativos em custódia</small>
        </div>
        <div class="exec-kpi">
          <span>Custo Investido (RFB)</span>
          <strong>${fmtCur(totalCost)}</strong>
          <small>Base de preço médio fiscal</small>
        </div>
        <div class="exec-kpi">
          <span>Resultado Acumulado</span>
          <strong class="${totalPnl >= 0 ? 'pos' : 'neg'}">${pnlSign}${fmtCur(totalPnl)}</strong>
          <small class="${totalPnlPct >= 0 ? 'pos' : 'neg'}">${pnlSign}${pct(totalPnlPct)} sobre o custo</small>
        </div>
        <div class="exec-kpi">
          <span>Renda Passiva Projetada</span>
          <strong class="pos">${fmtCur(estMonthly)}/mês</strong>
          <small>${fmtCur(estAnnual)}/ano · YoC ${pct(yocPct)}</small>
        </div>
        <div class="exec-kpi">
          <span>Diversificação (HHI)</span>
          <strong>${effAssets.toFixed(1).replace('.', ',')} efetivos</strong>
          <small>Índice HHI: ${hhiVal.toFixed(4).replace('.', ',')}</small>
        </div>
        <div class="exec-kpi">
          <span>Exposição Internacional</span>
          <strong>${pct(extPct)}</strong>
          <small>${fmtCur(extVal)} em Global / BDRs</small>
        </div>
      </div>
    </section>

    <!-- BLOCO 2: DIAGNOSTICO DE ALOCACAO, RISCO & VEREDITOS -->
    <section class="exec-block">
      <h3 class="exec-block-title"><span class="exec-block-num">02</span> Diagnóstico de Alocação, Risco &amp; Vereditos</h3>
      <div class="exec-two-col">
        <div class="exec-subcard">
          <h4>Alocação Atual vs. Meta por Classe</h4>
          ${allocRows.length ? `
            <table class="exec-table exec-table-compact tabular">
              <thead>
                <tr>
                  <th>Classe</th>
                  <th class="num">Atual</th>
                  <th class="num">Meta</th>
                  <th class="num">Desvio</th>
                </tr>
              </thead>
              <tbody>
                ${allocRows.map(m => {
                  const atual = Number(m.percentualAtual || 0);
                  const alvo = Number(m.percentualAlvo || 0);
                  const diff = atual - alvo;
                  const diffCls = Math.abs(diff) < 1 ? '' : (diff > 0 ? 'warn' : 'pos');
                  return `
                    <tr>
                      <td>${escapeHtml(formatTipoAtivoLabel(m.classe))}</td>
                      <td class="num"><strong>${pct(atual)}</strong></td>
                      <td class="num">${pct(alvo)}</td>
                      <td class="num ${diffCls}">${diff >= 0 ? '+' : ''}${diff.toFixed(1).replace('.', ',')} p.p.</td>
                    </tr>
                  `;
                }).join('')}
              </tbody>
            </table>
          ` : '<p class="exec-muted">Nenhuma classe alocada ainda.</p>'}
        </div>

        <div class="exec-subcard">
          <h4>Vereditos da Tese &amp; Alertas de Risco</h4>
          <div class="exec-verdicts-row tabular">
            <div class="exec-verdict-pill COMPRAR"><span>COMPRAR</span><strong>${verdictCounts.COMPRAR}</strong></div>
            <div class="exec-verdict-pill AGUARDAR"><span>AGUARDAR</span><strong>${verdictCounts.AGUARDAR}</strong></div>
            <div class="exec-verdict-pill CARO"><span>CARO</span><strong>${verdictCounts.CARO}</strong></div>
            <div class="exec-verdict-pill EVITAR"><span>EVITAR</span><strong>${verdictCounts.EVITAR}</strong></div>
          </div>
          ${alerts.length ? `
            <div class="exec-risk-box exec-risk-alert">
              <strong>Alertas de Concentração / Risco</strong>
              <ul>${alerts.map(a => `<li>${escapeHtml(a)}</li>`).join('')}</ul>
            </div>
          ` : `
            <div class="exec-risk-box exec-risk-ok">
              <strong>✓ Carteira Equilibrada</strong>
              <p>Nenhum ativo excede o teto individual ou setorial configurado na Tese CandInvest.</p>
            </div>
          `}
        </div>
      </div>
    </section>

    <!-- BLOCO 3: PARECER ANALITICO DA TESE -->
    <section class="exec-block">
      <h3 class="exec-block-title"><span class="exec-block-num">03</span> Parecer Analítico da Tese</h3>
      <div class="exec-three-col">
        <div class="exec-pillar-card strong">
          <h4>Pontos Fortes</h4>
          <ul>${strongPoints.map(p => `<li>${escapeHtml(p)}</li>`).join('')}</ul>
        </div>
        <div class="exec-pillar-card attention">
          <h4>Pontos de Atenção</h4>
          <ul>${attentionPoints.map(p => `<li>${escapeHtml(p)}</li>`).join('')}</ul>
        </div>
        <div class="exec-pillar-card action">
          <h4>Recomendações de Próximo Aporte</h4>
          <ul>${recs.map(p => `<li>${escapeHtml(p)}</li>`).join('')}</ul>
        </div>
      </div>
      ${explainRes?.report ? `
        <div class="exec-thesis-narrative">
          <div class="exec-narrative-head">Síntese Analítica — ${escapeHtml(engineLabel)}</div>
          <div class="exec-narrative-body">${formatSimpleMarkdown(explainRes.report)}</div>
        </div>
      ` : ''}
    </section>

    <!-- BLOCO 4: POSICAO CONSOLIDADA DA CARTEIRA -->
    <section class="exec-block">
      <h3 class="exec-block-title"><span class="exec-block-num">04</span> Posição Consolidada da Carteira</h3>
      <div class="exec-table-wrap">
        <table class="exec-table tabular">
          <thead>
            <tr>
              <th>Ativo</th>
              <th>Classe</th>
              <th>Moeda</th>
              <th class="num">Qtd</th>
              <th class="num">Preço Médio</th>
              <th class="num">Cotação Atual</th>
              <th class="num">Valor Total</th>
              <th class="num">Resultado (%)</th>
              <th class="num">Peso (%)</th>
              <th>Veredito / Nota</th>
            </tr>
          </thead>
          <tbody>
            ${sortedAssets.length ? sortedAssets.map(a => {
              const assetMoeda = String(a.moeda || 'BRL').toUpperCase();
              const pnlPct = Number(a.profitLossPct || 0);
              const verdict = String(a.evaluation?.verdict || 'AGUARDAR').toUpperCase();
              const score = a.evaluation?.candivestScore ?? '—';
              return `
                <tr>
                  <td><strong>${escapeHtml(a.ticker)}</strong><div class="exec-cell-sub">${escapeHtml(a.name || '')}</div></td>
                  <td>${escapeHtml(formatTipoAtivoLabel(a.tipoAtivo || a.assetType))}</td>
                  <td>${escapeHtml(assetMoeda)}</td>
                  <td class="num">${Number(a.quantity || 0).toLocaleString('pt-BR', { maximumFractionDigits: 4 })}</td>
                  <td class="num">${fmtMoney(a.averagePrice, assetMoeda)}</td>
                  <td class="num">${fmtMoney(a.currentPrice, assetMoeda)}</td>
                  <td class="num"><strong>${fmtCur(a.currentValue)}</strong></td>
                  <td class="num ${pnlPct >= 0 ? 'pos' : 'neg'}">${pnlPct >= 0 ? '+' : ''}${pct(pnlPct)}</td>
                  <td class="num">${pct(a.currentWeightPct)}</td>
                  <td><span class="badge ${verdict}">${verdict} · ${score}</span></td>
                </tr>
              `;
            }).join('') : '<tr><td colspan="10" style="text-align:center; padding:16px;">Nenhum ativo em custódia.</td></tr>'}
          </tbody>
        </table>
      </div>
    </section>

    <!-- BLOCO 5: SITUACAO FISCAL & PROVENTOS -->
    <section class="exec-block">
      <h3 class="exec-block-title"><span class="exec-block-num">05</span> Situação Fiscal &amp; Proventos</h3>
      <div class="exec-two-col">
        <div class="exec-subcard tabular">
          <h4>Isentômetro — Mês Atual (${escapeHtml(irRes?.mes || mesAtual)})</h4>
          <div class="exec-fiscal-row">
            <span>Vendas em Ações no Mês</span>
            <strong>${brl(vendasMes)} / ${brl(limiteIsencao)}</strong>
          </div>
          <div class="exec-progress-track">
            <div class="exec-progress-fill ${statusIsencao === 'TRIBUTAVEL' ? 'danger' : ''}" style="width:${percIsencao.toFixed(1)}%"></div>
          </div>
          <div class="exec-fiscal-meta">
            <span>Saldo restante: <strong>${brl(saldoIsencao)}</strong></span>
            <span class="badge ${statusIsencao === 'ISENTO' ? 'ISENTO' : 'ALERTA'}">${escapeHtml(statusIsencaoLabel)}</span>
          </div>
          <p class="exec-muted" style="margin-top:8px;">Imposto estimado no mês (DARF 6015): <strong>${brl(irRes?.impostoTotalEstimadoBrl ?? 0)}</strong>.</p>
        </div>

        <div class="exec-subcard tabular">
          <h4>Proventos (12m) &amp; Próximos Pagamentos</h4>
          <div class="exec-fiscal-row">
            <span>Total 12 meses</span>
            <strong class="pos">${fmtCur(estAnnual)} (${fmtCur(estMonthly)}/mês)</strong>
          </div>
          ${proximosProv.length ? `
            <ul class="exec-div-list">
              ${proximosProv.map(p => `
                <li>
                  <span><strong>${escapeHtml(p.ticker)}</strong> · ${escapeHtml(p.dataPagamento || '')}</span>
                  <strong class="pos">${fmtMoney(p.valorTotal, p.moeda || cur)}</strong>
                </li>
              `).join('')}
            </ul>
          ` : '<p class="exec-muted" style="margin-top:8px;">Nenhum provento futuro anunciado ou estimado para os próximos meses.</p>'}
        </div>
      </div>
    </section>

    <!-- RODAPE INSTITUCIONAL -->
    <footer class="exec-footer">
      <p><strong>CandInvest Wealth</strong> · Relatório estritamente analítico e informativo, elaborado com base nos dados cadastrados pelo investidor, cotações de mercado e parâmetros oficiais da Tese CandInvest vigentes na data de emissão (${escapeHtml(issuedAt)}). Não constitui recomendação personalizada de compra ou venda de valores mobiliários.</p>
    </footer>
  `;

  // Texto limpo para o botao "Copiar Resumo"
  lastExecutiveSummaryPlainText = [
    `CANDINVEST WEALTH — DOSSIÊ PATRIMONIAL & PARECER EXECUTIVO`,
    `Investidor: ${investorName} | Emissão: ${issuedAt} | Moeda: ${cur}`,
    `Macro: Selic ${pct(selicPct)} | NTN-B IPCA+${pct(ntnbPct)} | USD/BRL R$ ${fxRate.toFixed(2).replace('.', ',')} | US10Y ${pct(usT10yPct)}`,
    ``,
    `1. SUMÁRIO EXECUTIVO`,
    `- Patrimônio Consolidado: ${fmtCur(totalPat)} (Custo RFB: ${fmtCur(totalCost)})`,
    `- Resultado Acumulado: ${pnlSign}${fmtCur(totalPnl)} (${pnlSign}${pct(totalPnlPct)})`,
    `- Renda Passiva Projetada: ${fmtCur(estMonthly)}/mês (${fmtCur(estAnnual)}/ano · YoC ${pct(yocPct)})`,
    `- Diversificação: ${effAssets.toFixed(1).replace('.', ',')} ativos efetivos (HHI ${hhiVal.toFixed(4).replace('.', ',')}) | Exterior: ${pct(extPct)}`,
    ``,
    `2. VEREDITOS DA CARTEIRA`,
    `- COMPRAR: ${verdictCounts.COMPRAR} | AGUARDAR: ${verdictCounts.AGUARDAR} | CARO: ${verdictCounts.CARO} | EVITAR: ${verdictCounts.EVITAR}`,
    `- Alertas: ${alerts.length ? alerts.join(' ; ') : 'Carteira equilibrada (sem alertas).'}`,
    ``,
    `3. PONTOS FORTES`,
    ...strongPoints.map(p => `- ${p}`),
    ``,
    `4. PONTOS DE ATENÇÃO`,
    ...attentionPoints.map(p => `- ${p}`),
    ``,
    `5. RECOMENDAÇÕES DE PRÓXIMO APORTE`,
    ...recs.map(p => `- ${p}`),
    ``,
    `6. ISENTÔMETRO (${irRes?.mes || mesAtual})`,
    `- Vendas Ações: ${brl(vendasMes)} / ${brl(limiteIsencao)} (${statusIsencaoLabel}) | DARF Est.: ${brl(irRes?.impostoTotalEstimadoBrl ?? 0)}`
  ].join('\n');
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
