package com.candivest.domain.rule;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.RuleResult;
import com.candivest.domain.model.RuleStatus;
import com.candivest.infrastructure.market.MarketDataProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Optional;

@Component
public class ValuationRule implements ThesisRule {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private final MarketDataProvider marketDataProvider;

    public ValuationRule() {
        this(null);
    }

    @Autowired
    public ValuationRule(MarketDataProvider marketDataProvider) {
        this.marketDataProvider = marketDataProvider;
    }

    public record ValuationMetrics(
            BigDecimal bazin6Ceiling,
            BigDecimal ntnbCeiling,
            BigDecimal grahamNumber,
            BigDecimal applicableCeiling,
            BigDecimal safetyMarginPct,
            BigDecimal pvpRatio,
            BigDecimal spreadOverNtnbPp,
            BigDecimal tetoAjustadoCdi,
            BigDecimal cdiRate,
            String motivoIndisponibilidade
    ) {}

    // CDI oficial em % a.a. via BCB SGS (cache diario), com fallback deterministico selicPct - 0,10.
    public double resolveCdiPct(ThesisConfig config) {
        Optional<Double> official = marketDataProvider != null
                ? marketDataProvider.getOfficialCdiPct()
                : Optional.empty();
        if (official.isPresent() && official.get() > 0.0) {
            return official.get();
        }
        double selicPct = config.macro().selicNominal() * 100.0;
        return selicPct > 0.10 ? selicPct - 0.10 : Math.max(0.0, selicPct);
    }

    // Teto Ajustado (CDI) = tetoBarsi * (6.0 / cdiPct) sempre que tetoBarsi > 0 e cdiPct > 0.
    private BigDecimal tetoCdi(double tetoBarsi, double cdiPct) {
        if (tetoBarsi <= 0.0 || cdiPct <= 0.0) {
            return null;
        }
        return scale2(tetoBarsi * (6.0 / cdiPct));
    }

    private String buildUnavailabilityReason(AssetFundamentals asset, double effectiveDpa) {
        java.util.List<String> reasons = new java.util.ArrayList<>();
        if (effectiveDpa <= 0.0 && !asset.isMissing(AssetFundamentals.DIVIDENDOS)) {
            reasons.add(asset.assetType().isFii()
                    ? "Sem rendimentos nos ultimos 12m"
                    : "Sem dividendos nos ultimos 12m (Teto Barsi/CDI inaplicavel)");
        }
        if (!asset.assetType().isFii()) {
            if (asset.eps() < 0.0 && !asset.isMissing(AssetFundamentals.LPA)) {
                reasons.add("LPA negativo (Graham inaplicavel)");
            } else if (asset.eps() == 0.0 && !asset.isMissing(AssetFundamentals.LPA)) {
                reasons.add("LPA zerado (Graham inaplicavel)");
            }
            if (asset.bookValuePerShare() <= 0.0 && !asset.isMissing(AssetFundamentals.VPA)) {
                reasons.add("VPA negativo/zerado (Graham inaplicavel)");
            }
        }
        return reasons.isEmpty() ? null : String.join("; ", reasons);
    }

    // Unica fonte de verdade para tetos e margem de seguranca (sem duplicar formula no engine).
    public ValuationMetrics calculateMetrics(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config) {
        double price = currentPrice.doubleValue();
        double ntnb = config.macro().ntnbReal();
        double pvp = asset.bookValuePerShare() > 0 ? price / asset.bookValuePerShare() : 0.0;
        double effectiveDpa = asset.avgDividendPerShare() > 0
                ? asset.avgDividendPerShare()
                : (asset.dividendYield12m() > 0 && price > 0 ? asset.dividendYield12m() * price : 0.0);
        double cdiPct = resolveCdiPct(config);
        String motivo = buildUnavailabilityReason(asset, effectiveDpa);

        if (asset.assetType().isFii()) {
            double currentDy = price > 0 && effectiveDpa > 0 ? effectiveDpa / price : asset.dividendYield12m();
            double spreadPp = (currentDy - ntnb) * 100.0;
            double maxPvp = asset.assetType() == AssetType.FII_TIJOLO
                    ? config.fiis().pvpMaxTijolo()
                    : config.fiis().pvpMaxPapel();

            double pvpCeiling = asset.bookValuePerShare() * maxPvp;
            double yieldRequired = ntnb + config.fiis().spreadNtnbMinimo();
            double ntnbCeiling = yieldRequired > 0 && effectiveDpa > 0 ? effectiveDpa / yieldRequired : 0.0;
            double bazin6 = effectiveDpa > 0
                    ? effectiveDpa / config.acoes().bazinPisoDy()
                    : 0.0;
            double ceiling = (pvpCeiling > 0 && ntnbCeiling > 0)
                    ? Math.min(pvpCeiling, ntnbCeiling)
                    : (pvpCeiling > 0 ? pvpCeiling : ntnbCeiling);
            double marginPct = ceiling > 0 ? ((ceiling - price) / ceiling) * 100.0 : -100.0;

            return new ValuationMetrics(
                    scale2(bazin6), scale2(ntnbCeiling), BigDecimal.ZERO,
                    scale2(ceiling), scale2(marginPct), scale2(pvp), scale2(spreadPp),
                    tetoCdi(bazin6, cdiPct), scale2(cdiPct), motivo
            );
        }

        double bazin6 = effectiveDpa > 0
                ? effectiveDpa / config.acoes().bazinPisoDy()
                : 0.0;
        double requiredDy = Math.max(config.acoes().bazinPisoDy(), ntnb);
        double ntnbCeiling = effectiveDpa > 0
                ? effectiveDpa / requiredDy
                : 0.0;
        double graham = (asset.eps() > 0 && asset.bookValuePerShare() > 0)
                ? Math.sqrt(22.5 * asset.eps() * asset.bookValuePerShare())
                : 0.0;

        double applicable = pickConservativeCeiling(ntnbCeiling, graham, bazin6);
        double marginPct = applicable > 0 ? ((applicable - price) / applicable) * 100.0 : -100.0;
        double currentDy = price > 0 && effectiveDpa > 0 ? effectiveDpa / price : asset.dividendYield12m();
        double spreadPp = (currentDy - ntnb) * 100.0;

        return new ValuationMetrics(
                scale2(bazin6), scale2(ntnbCeiling), scale2(graham),
                scale2(applicable), scale2(marginPct), scale2(pvp), scale2(spreadPp),
                tetoCdi(bazin6, cdiPct), scale2(cdiPct), motivo
        );
    }

    @Override
    public RuleResult evaluate(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config) {
        if (asset.isMissing(AssetFundamentals.DIVIDENDOS)
                || (asset.assetType().isFii() && asset.isMissing(AssetFundamentals.VPA))) {
            return Inconclusive.of("Valuation", "Valuation (Teto Barsi / NTN-B)",
                    asset.isMissing(AssetFundamentals.DIVIDENDOS) ? "dividendos 12m" : "VPA", "Tese Candivest");
        }
        ValuationMetrics m = calculateMetrics(asset, currentPrice, config);
        return asset.assetType().isFii()
                ? evaluateFii(asset, m, config)
                : evaluateStock(m, config);
    }

    private RuleResult evaluateFii(AssetFundamentals asset, ValuationMetrics m, ThesisConfig config) {
        double maxPvp = asset.assetType() == AssetType.FII_TIJOLO
                ? config.fiis().pvpMaxTijolo()
                : config.fiis().pvpMaxPapel();
        double minSpreadPp = config.fiis().spreadNtnbMinimo() * 100.0;
        double pvp = m.pvpRatio().doubleValue();
        double spread = m.spreadOverNtnbPp().doubleValue();

        String metric = String.format(PT_BR, "P/VP %.2fx | Spread %+.2f p.p.", pvp, spread);

        if (pvp > maxPvp) {
            return new RuleResult(
                    "Valuation", "P/VP + Spread NTN-B (FII)", metric,
                    RuleStatus.ALERTA, 30,
                    String.format(PT_BR, "Cota com agio acima do teto da tese (P/VP %.2f > %.2f). Melhor nao pagar caro em FII.", pvp, maxPvp),
                    "Tese Candivest (Secao 5 - FIIs)"
            );
        }

        if (spread < minSpreadPp) {
            int score = spread >= (minSpreadPp - 0.3) ? 62 : 40;
            return new RuleResult(
                    "Valuation", "P/VP + Spread NTN-B (FII)", metric,
                    RuleStatus.ALERTA, score,
                    String.format(PT_BR,
                            "P/VP esta dentro do limite (%.2f <= %.2f), mas o spread de %+.2f p.p. sobre a NTN-B ficou abaixo do minimo de %.1f p.p.",
                            pvp, maxPvp, spread, minSpreadPp),
                    "Tese Candivest (Regra Dual NTN-B)"
            );
        }

        int score = pvp <= 0.95 ? 95 : 85;
        String discountNote = pvp < 0.98
                ? String.format(PT_BR, "com desconto patrimonial (P/VP %.2f)", pvp)
                : String.format(PT_BR, "no valor patrimonial justo (P/VP %.2f <= %.2f)", pvp, maxPvp);

        return new RuleResult(
                "Valuation", "P/VP + Spread NTN-B (FII)", metric,
                RuleStatus.APROVADO, score,
                String.format(PT_BR, "Negocia %s e entrega spread de %+.2f p.p. acima da NTN-B longa.", discountNote, spread),
                "Tese Candivest (Regra Dual NTN-B + Secao 5)"
        );
    }

    private RuleResult evaluateStock(ValuationMetrics m, ThesisConfig config) {
        double margin = m.safetyMarginPct().doubleValue();
        double minMargin = config.acoes().margemSegurancaMinima() * 100.0;
        double idealMargin = config.acoes().margemSegurancaIdeal() * 100.0;

        String metric = String.format(PT_BR, "Teto R$ %.2f | Margem %+.1f%%",
                m.applicableCeiling().doubleValue(), margin);

        if (margin >= idealMargin) {
            return new RuleResult(
                    "Valuation", "Regra Dual (Bazin 6% + NTN-B + Graham)", metric,
                    RuleStatus.APROVADO, 95,
                    String.format(PT_BR,
                            "Desconto forte: margem de %.1f%% acima do alvo de %.0f%% (Bazin 6%%: R$ %.2f | NTN-B: R$ %.2f).",
                            margin, idealMargin, m.bazin6Ceiling().doubleValue(), m.ntnbCeiling().doubleValue()),
                    "Bazin, Graham & Regra Dual NTN-B"
            );
        }

        if (margin >= 0) {
            int score = margin >= minMargin ? 75 : 60;
            return new RuleResult(
                    "Valuation", "Regra Dual (Bazin 6% + NTN-B + Graham)", metric,
                    RuleStatus.ALERTA, score,
                    String.format(PT_BR,
                            "Abaixo do teto, mas com margem curta (%.1f%%; ideal >= %.0f%%). Vale esperar preco melhor.",
                            margin, idealMargin),
                    "Bazin, Graham & Regra Dual NTN-B"
            );
        }

        return new RuleResult(
                "Valuation", "Regra Dual (Bazin 6% + NTN-B + Graham)", metric,
                RuleStatus.ALERTA, 15,
                String.format(PT_BR,
                        "Acima do teto conservador (R$ %.2f; margem de %.1f%%). Sem margem de seguranca para renda passiva.",
                        m.applicableCeiling().doubleValue(), margin),
                "Bazin, Graham & Regra Dual NTN-B"
        );
    }

    private double pickConservativeCeiling(double ntnbCeiling, double graham, double bazin6) {
        if (ntnbCeiling > 0 && graham > 0) {
            return Math.min(ntnbCeiling, graham);
        }
        if (ntnbCeiling > 0) {
            return ntnbCeiling;
        }
        return bazin6 > 0 ? bazin6 : graham;
    }

    private BigDecimal scale2(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public int weight(ThesisConfig config) {
        return config.pesos().valuation();
    }
}
