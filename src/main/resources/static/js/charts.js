/* ==========================================================================
   CandInvest — Graficos SVG (Donut, Evolucao, Rentabilidade, Preco & Proventos)
   ========================================================================== */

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
    return { ts: NaN, short: '-', full: '-', year: '', monthKey: '' };
  }
  const dd = String(dt.getDate()).padStart(2, '0');
  const mm = String(dt.getMonth() + 1).padStart(2, '0');
  const yyyy = dt.getFullYear();
  const yy = String(yyyy).slice(-2);
  const mon = PT_MONTHS[dt.getMonth()] || mm;
  return {
    ts: dt.getTime(),
    short: `${mon}/${yy}`,
    full: hasDay ? `${dd}/${mm}/${yyyy}` : `${mm}/${yyyy}`,
    year: String(yyyy),
    monthKey: `${yyyy}-${mm}`
  };
}

function buildUniqueXAxisTicks(coords, period, maxTicks = 5) {
  if (!coords || !coords.length) return [];
  if (coords.length === 1) {
    return [{ x: coords[0].x, label: coords[0].dateShort || coords[0].year || '-' }];
  }

  const years = coords.map(c => c.year).filter(Boolean);
  const uniqueYears = [...new Set(years)];
  const useYears = ['5A', '10A', 'MAX'].includes(String(period || '').toUpperCase()) || uniqueYears.length >= 4;

  const labelOf = (c) => (useYears && c.year ? c.year : (c.dateShort || '-'));
  const desired = Math.min(maxTicks, coords.length);
  const candidateIdx = [];
  for (let k = 0; k < desired; k++) {
    candidateIdx.push(Math.round((k * (coords.length - 1)) / Math.max(1, desired - 1)));
  }

  const ticks = [];
  const seenLabels = new Set();
  const minDistPx = 44;

  for (const idx of candidateIdx) {
    const c = coords[idx];
    if (!c) continue;
    const lbl = labelOf(c);
    if (seenLabels.has(lbl)) continue;
    if (ticks.length && Math.abs(c.x - ticks[ticks.length - 1].x) < minDistPx) continue;
    seenLabels.add(lbl);
    ticks.push({ x: c.x, label: lbl });
  }

  // Garante pelo menos o primeiro ponto se a deduplicacao filtrar demais
  if (!ticks.length) {
    ticks.push({ x: coords[0].x, label: labelOf(coords[0]) });
  }
  return ticks;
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
      year: p.dt.year,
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

  // Eixo X com ticks unicos (mmm/aa ate 2A; anos YYYY em 5A/10A/MAX)
  const xTicks = buildUniqueXAxisTicks(coords, typeof opts === 'object' ? opts.period : null, 6);
  const xLabelsHtml = xTicks.map(tk => `
    <line x1="${tk.x.toFixed(1)}" y1="${padT}" x2="${tk.x.toFixed(1)}" y2="${h - padB}" stroke="rgba(255,255,255,0.04)" stroke-width="1"/>
    <text x="${tk.x.toFixed(1)}" y="${h - 12}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(tk.label)}</text>
  `).join('');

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
  if (!box) return;
  const currentPrice = parseChartNumber(opts.currentPrice);
  const dy12mPct = parseChartNumber(opts.dy12mPct);
  const chartMoeda = opts.moeda || 'BRL';
  const period = String(opts.period || '1A').toUpperCase();
  const groupByMonth = Boolean(opts.groupByMonth);
  const unitLabel = opts.unitLabel || 'Provento';
  const curSym = String(chartMoeda).toUpperCase() === 'USD' ? 'US$' : 'R$';
  const fmtCur = (v) => fmtMoney(v, chartMoeda);

  let normalized = (Array.isArray(rawDivs) ? rawDivs : [])
    .map((d, idx) => {
      const val = parseChartNumber(d?.amount ?? d?.value ?? d?.valor ?? d?.dividend ?? d?.provento);
      const dt = parseChartDate(d?.date ?? d?.data ?? d?.paymentDate ?? d?.exDate ?? d?.label);
      return { idx, val, dt, count: 1 };
    })
    .filter(d => Number.isFinite(d.val) && d.val >= 0);

  if (!normalized.length) {
    box.innerHTML = '<div class="chart-empty">Nenhum provento registrado neste período.</div>';
    return;
  }

  const allHaveTs = normalized.every(d => Number.isFinite(d.dt.ts));
  if (allHaveTs) {
    normalized.sort((a, b) => a.dt.ts - b.dt.ts);
  }

  const totalPaymentsRaw = normalized.length;
  const aggregateYearly = ['5A', '10A', 'MAX'].includes(period) || normalized.length > 26;

  if (aggregateYearly) {
    const byYear = new Map();
    normalized.forEach(d => {
      const yr = d.dt.year || d.dt.short || '—';
      const entry = byYear.get(yr) || { val: 0, count: 0, dt: { ts: d.dt.ts, short: yr, full: `Ano ${yr}`, year: yr } };
      entry.val += d.val;
      entry.count += 1;
      byYear.set(yr, entry);
    });
    normalized = [...byYear.values()];
  } else if (groupByMonth && normalized.length > 1) {
    const byMonth = new Map();
    normalized.forEach(d => {
      const mk = d.dt.monthKey || d.dt.short;
      const entry = byMonth.get(mk) || { val: 0, count: 0, dt: { ts: d.dt.ts, short: d.dt.short, full: d.dt.short, year: d.dt.year } };
      entry.val += d.val;
      entry.count += 1;
      byMonth.set(mk, entry);
    });
    normalized = [...byMonth.values()];
  }

  const w = 560, h = 256, padL = 62, padR = 16, padT = 40, padB = 36;
  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const maxValRaw = Math.max(...normalized.map(d => d.val));
  const maxV = (maxValRaw > 0 ? maxValRaw * 1.28 : 1);
  const totalPeriod = normalized.reduce((acc, d) => acc + d.val, 0);

  const slot = plotW / normalized.length;
  const barW = Math.min(40, Math.max(12, slot * 0.56));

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
      count: d.count || 1,
      dateShort: d.dt.short,
      dateFull: d.dt.full,
      runningSum,
      totalPeriod,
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

  // Barras + valor acima de cada barra com margem superior garantida
  const compactBarVal = bars.length > 9;
  const rectsAndLabels = bars.map((b, i) => {
    const cx = b.x + b.barW / 2;
    const valText = compactBarVal
      ? `${curSym}${b.val.toFixed(2).replace('.', ',')}`
      : `${curSym} ${b.val.toFixed(2).replace('.', ',')}`;
    const labelY = Math.max(16, b.y - 7);
    return `
      <rect x="${b.x.toFixed(1)}" y="${b.y.toFixed(1)}" width="${b.barW.toFixed(1)}" height="${b.bh.toFixed(1)}" rx="4" fill="#2dd4a0" opacity="0.88" style="cursor:pointer" data-idx="${i}"/>
      <text x="${cx.toFixed(1)}" y="${labelY.toFixed(1)}" fill="#d7f7ec" font-size="${compactBarVal ? '8.5' : '9.5'}" font-weight="650" text-anchor="middle">${valText}</text>
    `;
  }).join('');

  // Eixo X com labels legiveis e sem sobreposicao
  const labelEvery = bars.length > 10 ? 2 : 1;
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
      ? `DY no período: ${pct(b.eventDyPct)} · Acum.: ${pct(b.cumDyPct)}`
      : (Number.isFinite(dy12mPct) ? `DY 12m: ${pct(dy12mPct)}` : '');
    const countLine = b.count > 1 ? ` (${b.count} pagamentos)` : '';
    const unitSuffix = unitLabel === 'Provento' ? '/cota' : '';
    return `
      <div><strong>${escapeHtml(b.dateFull)}</strong>${countLine}</div>
      <div>${escapeHtml(unitLabel)}: <strong>${curSym} ${b.val.toFixed(unitLabel === 'Provento' ? 4 : 2).replace('.', ',')}${unitSuffix}</strong></div>
      <div style="color:#2dd4a0">Acumulado: ${fmtCur(b.runningSum)} (Total ${period}: ${fmtCur(b.totalPeriod)} · ${totalPaymentsRaw} pgto${totalPaymentsRaw === 1 ? '' : 's'})</div>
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


function renderInteractiveDonut(containerEl, slices, totalValue, opts = {}) {
  if (!containerEl) return;
  if (!slices || !slices.length || totalValue <= 0) {
    containerEl.innerHTML = `<div class="helper-banner" style="margin:0;">Sem posições valorizadas para exibir na rosca de alocação.</div>`;
    return;
  }

  const uid = opts.idPrefix || `donut-${Math.random().toString(36).slice(2, 8)}`;
  const moeda = opts.moeda || state.displayCurrency || 'BRL';
  const fmtCur = (v) => fmtMoney(v, moeda);
  const radius = 79;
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
        stroke-width="18"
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
        <span class="donut-legend-val">${fmtCur(s.value)}</span>
        <span class="donut-legend-pct">${pct(s.pct)}</span>
      </div>
    </div>
  `).join('');

  containerEl.innerHTML = `
    <div class="donut-layout" id="${uid}">
      <div class="donut-svg-wrap">
        <svg class="donut-svg" viewBox="0 0 210 210" aria-label="Alocação por classe">
          <circle cx="${cx}" cy="${cy}" r="${radius}" fill="transparent" stroke="rgba(255,255,255,0.05)" stroke-width="18" />
          ${circlesHtml}
        </svg>
        <div class="donut-center">
          <div class="donut-center-label" data-donut-label>Patrimônio Total</div>
          <div class="donut-center-value tabular" data-donut-value>${fmtCur(totalValue)}</div>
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
      el.setAttribute('stroke-width', active ? '22' : '18');
    });
    root.querySelectorAll('.donut-legend-row').forEach(el => {
      el.classList.toggle('is-active', el.dataset.sliceKey === key);
    });
    labelEl.textContent = s.label;
    valueEl.textContent = pct(s.pct);
    subEl.textContent = fmtCur(s.value);
    subEl.style.color = s.color;
  };

  const reset = () => {
    svg.classList.remove('has-hover');
    root.querySelectorAll('.donut-slice').forEach(el => {
      el.classList.remove('is-active');
      el.setAttribute('stroke-width', '18');
    });
    root.querySelectorAll('.donut-legend-row').forEach(el => {
      el.classList.remove('is-active');
    });
    labelEl.textContent = 'Patrimônio Total';
    valueEl.textContent = fmtCur(totalValue);
    subEl.textContent = defaultClassesText;
    subEl.style.color = 'var(--gold-bright)';
  };

  root.querySelectorAll('[data-slice-key]').forEach(el => {
    el.addEventListener('mouseenter', () => activate(el.dataset.sliceKey));
    el.addEventListener('mouseleave', reset);
  });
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

function drawEvolutionChart(containerId, rawSeries, moedaParam) {
  const box = document.getElementById(containerId);
  if (!box) return;
  const chartMoeda = moedaParam || state.displayCurrency || 'BRL';
  const fmtCur = (v) => fmtMoney(v, chartMoeda);
  let pts = normalizeEvolutionSeries(rawSeries);
  if (!pts.length) {
    box.innerHTML = '<div class="chart-empty">Sem dados históricos de evolução para este período.</div>';
    return;
  }

  // Remove zeros iniciais antes da primeira posicao ativa para evitar pico vertical quebrado no canto direito
  const firstActiveIdx = pts.findIndex(p => p.patrimonio > 0 || p.custo > 0);
  if (firstActiveIdx > 0) {
    pts = pts.slice(firstActiveIdx);
  }
  if (!pts.length) {
    box.innerHTML = '<div class="chart-empty">Sem dados históricos de evolução para este período.</div>';
    return;
  }

  const allVals = pts.flatMap(p => [p.patrimonio, p.custo]).filter(v => Number.isFinite(v));
  let minV = Math.min(...allVals);
  let maxV = Math.max(...allVals);
  const spread = maxV - minV;
  if (!Number.isFinite(spread) || spread < Math.max(1, maxV * 0.005)) {
    const base = Math.max(10, maxV || 100);
    minV = Math.max(0, base * 0.85);
    maxV = base * 1.15;
  } else {
    const pad = spread * 0.14;
    minV = Math.max(0, minV - pad);
    maxV = maxV + pad;
  }

  const yTicks = Array.from({ length: 5 }, (_, t) => {
    const ratio = t / 4;
    const val = maxV - ratio * (maxV - minV);
    return { t, ratio, label: fmtCur(val) };
  });
  const maxYLabelLen = Math.max(...yTicks.map(tk => tk.label.length));
  const w = 720, h = 250;
  const padL = Math.max(98, Math.ceil(maxYLabelLen * 6.8 + 20));
  const padR = 22, padT = 24, padB = 34;

  const plotW = w - padL - padR;
  const plotH = h - padT - padB;
  const clampY = (y) => Math.max(padT + 2, Math.min(h - padB - 2, y));
  const xOf = (i) => pts.length === 1 ? padL + plotW / 2 : padL + (i / (pts.length - 1)) * plotW;
  const yOf = (v) => clampY(padT + (1 - (v - minV) / Math.max(0.0001, maxV - minV)) * plotH);

  const coords = pts.map((p, i) => ({
    x: xOf(i),
    yPat: yOf(p.patrimonio),
    yCost: yOf(p.custo),
    patrimonio: p.patrimonio,
    custo: p.custo,
    lucroPrejuizo: p.lucroPrejuizo,
    rentabilidadePct: p.rentabilidadePct,
    dateShort: p.dt.short,
    dateFull: p.dt.full,
    year: p.dt.year
  }));

  const yGridHtml = yTicks.map(({ t, ratio, label }) => {
    const ty = padT + ratio * plotH;
    return `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="${t === 4 ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 10}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10.5" text-anchor="end">${escapeHtml(label)}</text>
    `;
  }).join('');

  const xTicks = buildUniqueXAxisTicks(coords, null, 5);
  const xLabelsHtml = xTicks.map(tk => `<text x="${tk.x.toFixed(1)}" y="${h - 10}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(tk.label)}</text>`).join('');

  const patPath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.yPat.toFixed(1)}`).join(' ');
  const costPath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.yCost.toFixed(1)}`).join(' ');
  const areaPath = coords.length > 1
    ? `${patPath} L${coords[coords.length - 1].x.toFixed(1)},${h - padB} L${coords[0].x.toFixed(1)},${h - padB} Z`
    : '';

  const singlePointRefHtml = coords.length === 1
    ? `<line x1="${padL}" y1="${coords[0].yCost.toFixed(1)}" x2="${w - padR}" y2="${coords[0].yCost.toFixed(1)}" stroke="#64748b" stroke-width="1.5" stroke-dasharray="5,4"/>
       <line x1="${padL}" y1="${coords[0].yPat.toFixed(1)}" x2="${w - padR}" y2="${coords[0].yPat.toFixed(1)}" stroke="#d4af6a" stroke-width="2" opacity="0.65"/>`
    : '';

  const hitTargets = coords.map((c, i) => `
    <circle cx="${c.x.toFixed(1)}" cy="${c.yPat.toFixed(1)}" r="${coords.length === 1 ? 5 : (coords.length > 35 ? 2.2 : 3.4)}" fill="#d4af6a" stroke="#0b0e11" stroke-width="1.3"/>
    <circle cx="${c.x.toFixed(1)}" cy="${c.yPat.toFixed(1)}" r="11" fill="transparent" style="cursor:crosshair" data-idx="${i}"/>
  `).join('');

  const clipId = `${containerId}-clip`;
  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
      <defs>
        <clipPath id="${clipId}">
          <rect x="${padL}" y="${padT - 2}" width="${plotW}" height="${plotH + 4}"/>
        </clipPath>
        <linearGradient id="${containerId}-grad" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#d4af6a" stop-opacity="0.26"/>
          <stop offset="100%" stop-color="#d4af6a" stop-opacity="0.0"/>
        </linearGradient>
      </defs>
      ${yGridHtml}
      ${xLabelsHtml}
      <line x1="${padL}" y1="${padT}" x2="${padL}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
      <line x1="${padL}" y1="${h - padB}" x2="${w - padR}" y2="${h - padB}" stroke="rgba(255,255,255,0.14)" stroke-width="1"/>
      <g clip-path="url(#${clipId})">
        ${singlePointRefHtml}
        ${areaPath ? `<path d="${areaPath}" fill="url(#${containerId}-grad)"/>` : ''}
        ${coords.length > 1 ? `<path d="${costPath}" fill="none" stroke="#64748b" stroke-width="1.7" stroke-dasharray="5,4"/>` : ''}
        ${coords.length > 1 ? `<path d="${patPath}" fill="none" stroke="#d4af6a" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>` : ''}
      </g>
      ${hitTargets}
    </svg>
  `;

  attachChartTooltip(box, `${containerId}-tip`, coords, (c) => {
    const pos = c.lucroPrejuizo >= 0;
    const sign = pos ? '+' : '';
    const color = pos ? '#2dd4a0' : '#ef6b6b';
    return `
      <div><strong>${escapeHtml(c.dateFull)}</strong></div>
      <div>Patrimônio: <strong>${fmtCur(c.patrimonio)}</strong></div>
      <div style="color:#94a3b8">Custo: ${fmtCur(c.custo)}</div>
      <div style="color:${color}">Lucro/Prejuízo: ${sign}${fmtCur(c.lucroPrejuizo)}</div>
      <div style="color:${color}">Rentabilidade: ${sign}${c.rentabilidadePct.toFixed(2).replace('.', ',')}%</div>
    `;
  });
}

function drawReturnChart(containerId, rawSeries, moedaParam) {
  const box = document.getElementById(containerId);
  if (!box) return;
  const chartMoeda = moedaParam || state.displayCurrency || 'BRL';
  const fmtCur = (v) => fmtMoney(v, chartMoeda);
  let pts = normalizeEvolutionSeries(rawSeries);
  const firstActiveIdx = pts.findIndex(p => p.patrimonio > 0 || p.custo > 0);
  if (firstActiveIdx > 0) pts = pts.slice(firstActiveIdx);
  if (!pts.length) {
    box.innerHTML = '<div class="chart-empty">Sem dados de rentabilidade para este período.</div>';
    return;
  }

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

  const yTicks = Array.from({ length: 5 }, (_, t) => {
    const ratio = t / 4;
    const tickVal = maxV - ratio * (maxV - minV);
    return { t, ratio, label: `${tickVal >= 0 ? '+' : ''}${tickVal.toFixed(1).replace('.', ',')}%` };
  });
  const maxYLabelLen = Math.max(...yTicks.map(tk => tk.label.length));
  const w = 720, h = 250;
  const padL = Math.max(68, Math.ceil(maxYLabelLen * 6.8 + 18));
  const padR = 22, padT = 24, padB = 34;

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
    dateFull: p.dt.full,
    year: p.dt.year
  }));

  const yGridHtml = yTicks.map(({ t, ratio, label }) => {
    const ty = padT + ratio * plotH;
    return `
      <line x1="${padL}" y1="${ty.toFixed(1)}" x2="${w - padR}" y2="${ty.toFixed(1)}" stroke="rgba(255,255,255,0.07)" stroke-dasharray="${t === 4 ? '0' : '2,3'}" stroke-width="1"/>
      <text x="${padL - 10}" y="${(ty + 3.5).toFixed(1)}" fill="#9aa5b1" font-size="10.5" text-anchor="end">${escapeHtml(label)}</text>
    `;
  }).join('');

  const xTicks = buildUniqueXAxisTicks(coords, null, 5);
  const xLabelsHtml = xTicks.map(tk => `<text x="${tk.x.toFixed(1)}" y="${h - 10}" fill="#9aa5b1" font-size="10" text-anchor="middle">${escapeHtml(tk.label)}</text>`).join('');

  const linePath = coords.map((c, i) => `${i === 0 ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(' ');
  const hitTargets = coords.map((c, i) => `
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="${coords.length === 1 ? 5 : (coords.length > 35 ? 2.2 : 3.4)}" fill="${c.rentabilidadePct >= 0 ? '#2dd4a0' : '#ef6b6b'}" stroke="#0b0e11" stroke-width="1.3"/>
    <circle cx="${c.x.toFixed(1)}" cy="${c.y.toFixed(1)}" r="11" fill="transparent" style="cursor:crosshair" data-idx="${i}"/>
  `).join('');

  box.innerHTML = `
    <div class="chart-tooltip" id="${containerId}-tip"></div>
    <svg viewBox="0 0 ${w} ${h}" width="100%" height="100%">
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
      <div style="color:${color}">Lucro/Prejuízo: ${sign}${fmtCur(c.lucroPrejuizo)}</div>
      <div style="color:#94a3b8">Patrimônio: ${fmtCur(c.patrimonio)} · Custo: ${fmtCur(c.custo)}</div>
    `;
  });
}
