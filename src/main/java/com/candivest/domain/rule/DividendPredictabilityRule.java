package com.candivest.domain.rule;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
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

    @Override
    public int weight(ThesisConfig config) {
        return config.pesos().dividendos();
    }
}
