package com.candivest.domain.rule;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.RuleResult;
import com.candivest.domain.model.RuleStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Locale;

@Component
public class DividendPredictabilityRule implements ThesisRule {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    @Override
    public RuleResult evaluate(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config) {
        if (asset.assetType().isGlobal()) {
            return evaluateGlobalDividend(asset, currentPrice);
        }
        if (asset.isMissing(AssetFundamentals.DIVIDENDOS)
                || (!asset.assetType().isFii() && asset.isMissing(AssetFundamentals.PAYOUT))) {
            return Inconclusive.of("Dividendos", "Dividendos & Previsibilidade",
                    asset.isMissing(AssetFundamentals.DIVIDENDOS) ? "dividendos 12m" : "payout", "Bazin / Tese Secao 4");
        }
        double price = currentPrice.doubleValue();
        double effectiveDy = price > 0 && asset.avgDividendPerShare() > 0
                ? asset.avgDividendPerShare() / price
                : asset.dividendYield12m();

        if (asset.assetType().isFii()) {
            double spread = asset.dividendYield12m() - config.macro().ntnbReal();
            String metric = String.format(PT_BR, "DY 12m %.2f%%", asset.dividendYield12m() * 100);
            if (spread >= config.fiis().spreadNtnbIdeal()) {
                return new RuleResult(
                        "Dividendos", "Previsibilidade & Renda Mensal (FII)", metric,
                        RuleStatus.APROVADO, 92,
                        String.format(PT_BR, "Entrega renda mensal forte (DY %.2f%%), pagando bem acima da NTN-B.", asset.dividendYield12m() * 100),
                        "Bazin / Tese Secao 5"
                );
            }
            return new RuleResult(
                    "Dividendos", "Previsibilidade & Renda Mensal (FII)", metric,
                    RuleStatus.ALERTA, 70,
                    String.format(PT_BR, "Renda recorrente (DY %.2f%%), mas hoje apertada frente ao juro real de %.2f%%.",
                            asset.dividendYield12m() * 100, config.macro().ntnbReal() * 100),
                    "Bazin / Tese Secao 5"
            );
        }

        double floor = config.acoes().bazinPisoDy();
        double payout = asset.payoutRatio();
        boolean healthyPayout = payout >= config.acoes().payoutMinimo() && payout <= config.acoes().payoutMaximo();
        String metric = String.format(PT_BR, "DY 12m %.2f%% | Payout %.0f%%",
                asset.dividendYield12m() * 100, payout * 100);

        if (asset.dividendYield12m() < 0.03 && effectiveDy < floor) {
            return new RuleResult(
                    "Dividendos", "Dividendos & Previsibilidade (Bazin/Barsi)", metric,
                    RuleStatus.ALERTA, 25,
                    String.format(PT_BR, "DY atual de %.2f%% e muito baixo para objetivo de renda passiva (piso de %.0f%%).",
                            asset.dividendYield12m() * 100, floor * 100),
                    "Bazin / Barsi (Tese Secao 4)"
            );
        }

        if (asset.dividendYield12m() < floor && effectiveDy >= floor) {
            return new RuleResult(
                    "Dividendos", "Dividendos & Previsibilidade (Bazin/Barsi)", metric,
                    RuleStatus.ALERTA, 58,
                    String.format(PT_BR,
                            "Media historica sustenta %.1f%%, mas o DY dos ultimos 12m caiu para %.2f%% por pressao no lucro.",
                            effectiveDy * 100, asset.dividendYield12m() * 100),
                    "Bazin / Barsi (Tese Secao 4)"
            );
        }

        int score = healthyPayout ? 90 : 75;
        return new RuleResult(
                "Dividendos", "Dividendos & Previsibilidade (Bazin/Barsi)", metric,
                RuleStatus.APROVADO, score,
                String.format(PT_BR, "Paga acima do piso de %.0f%% com payout sustentavel de %.0f%%.",
                        floor * 100, payout * 100),
                "Bazin / Barsi (Tese Secao 4)"
        );
    }

    private RuleResult evaluateGlobalDividend(AssetFundamentals asset, BigDecimal currentPrice) {
        double price = currentPrice.doubleValue();
        double dy = (price > 0 && asset.avgDividendPerShare() > 0)
                ? asset.avgDividendPerShare() / price
                : asset.dividendYield12m();
        double t10y = ValuationRule.DEFAULT_TREASURY_10Y;
        double spreadPp = (dy - t10y) * 100.0;
        String metric = String.format(PT_BR, "DY USD %.2f%% | vs T10Y %+.2f p.p.", dy * 100.0, spreadPp);

        if (asset.assetType() == AssetType.REIT_US && asset.isMissing(AssetFundamentals.DIVIDENDOS)) {
            return Inconclusive.of("Dividendos", "Yield USD (REIT vs Treasury 10Y)", "dividendos USD 12m", "Tese Global USD");
        }
        if (asset.assetType() == AssetType.ETF_US) {
            int score = dy >= t10y ? 82 : (dy >= 0.015 ? 74 : 68);
            return new RuleResult("Dividendos", "Yield USD vs Treasury 10Y (4,20%)", metric,
                    RuleStatus.APROVADO, score,
                    String.format(PT_BR, "ETF global em USD com yield de %.2f%% frente ao Treasury 10Y (4,20%%).", dy * 100.0),
                    "Tese Global USD");
        }
        if (asset.assetType() == AssetType.REIT_US) {
            if (spreadPp >= 1.0) {
                return new RuleResult("Dividendos", "Yield USD (REIT vs Treasury 10Y)", metric,
                        RuleStatus.APROVADO, 84,
                        String.format(PT_BR, "REIT entrega spread atrativo de %+.2f p.p. em USD acima do Treasury 10Y (4,20%%).", spreadPp),
                        "Tese Global USD");
            }
            return new RuleResult("Dividendos", "Yield USD (REIT vs Treasury 10Y)", metric,
                    RuleStatus.ALERTA, spreadPp >= 0 ? 64 : 48,
                    String.format(PT_BR, "Spread em USD (%+.2f p.p.) curto frente ao Treasury 10Y (4,20%%).", spreadPp),
                    "Tese Global USD");
        }
        // STOCK_US: nao exige Barsi 6% em dolar; compounders com ROE alto sao neutras mesmo com DY baixo.
        if (dy >= t10y * 0.75) {
            return new RuleResult("Dividendos", "Yield USD vs Treasury 10Y (4,20%)", metric,
                    RuleStatus.APROVADO, 80,
                    String.format(PT_BR, "Dividendo solido em dolar (%.2f%% vs Treasury 10Y 4,20%%). Regra Barsi 6%% nao aplicada.", dy * 100.0),
                    "Tese Global USD");
        }
        if (asset.roe() >= 0.18) {
            return new RuleResult("Dividendos", "Yield USD vs Treasury 10Y (4,20%)", metric,
                    RuleStatus.APROVADO, 68,
                    String.format(PT_BR, "Empresa global compounder (ROE %.1f%%) que prioriza reinvestimento/recompra em USD em vez de yield elevado.", asset.roe() * 100.0),
                    "Tese Global USD");
        }
        return new RuleResult("Dividendos", "Yield USD vs Treasury 10Y (4,20%)", metric,
                RuleStatus.ALERTA, 55,
                String.format(PT_BR, "Yield em USD (%.2f%%) abaixo do Treasury 10Y (4,20%%).", dy * 100.0),
                "Tese Global USD");
    }

    @Override
    public int weight(ThesisConfig config) {
        return config.pesos().dividendos();
    }
}
