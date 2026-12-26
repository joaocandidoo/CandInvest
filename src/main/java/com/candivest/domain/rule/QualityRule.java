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
public class QualityRule implements ThesisRule {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    @Override
    public RuleResult evaluate(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config) {
        if (asset.assetType().isFii()) {
            return evaluateFiiQuality(asset, config);
        }
        return evaluateStockQuality(asset, config);
    }

    private RuleResult evaluateFiiQuality(AssetFundamentals asset, ThesisConfig config) {
        boolean highLiquidity = asset.dailyLiquidity() >= config.fiis().liquidezDiariaMinima() * 5;
        boolean lowVacancy = asset.assetType() == AssetType.FII_PAPEL || asset.vacancyRate() <= 0.08;
        boolean wellDiversified = asset.largestTenantShare() <= 0.15;

        int score = 55;
        if (highLiquidity) score += 15;
        if (lowVacancy) score += 15;
        if (wellDiversified) score += 15;

        String metric = asset.assetType() == AssetType.FII_TIJOLO
                ? String.format(PT_BR, "Vacancia %.1f%% | Liq. R$ %.1f mi", asset.vacancyRate() * 100, asset.dailyLiquidity() / 1_000_000.0)
                : String.format(PT_BR, "Maior pos. %.1f%% | Liq. R$ %.1f mi", asset.largestTenantShare() * 100, asset.dailyLiquidity() / 1_000_000.0);

        String explanation = asset.assetType() == AssetType.FII_TIJOLO
                ? String.format(PT_BR, "Liquidez diaria de R$ %.1f mi na B3 e ocupacao operacional saudavel.", asset.dailyLiquidity() / 1_000_000.0)
                : String.format(PT_BR, "Boa liquidez diaria (R$ %.1f mi) e risco pulverizado na carteira.", asset.dailyLiquidity() / 1_000_000.0);

        return new RuleResult(
                "Qualidade", "Qualidade Operacional (FII)", metric,
                score >= 75 ? RuleStatus.APROVADO : RuleStatus.ALERTA,
                score, explanation, "Tese Candivest (Secao 5)"
        );
    }

    private RuleResult evaluateStockQuality(AssetFundamentals asset, ThesisConfig config) {
        if (asset.roe() <= 0 && asset.roe5yAvg() <= 0) {
            return new RuleResult(
                    "Qualidade", "Qualidade & Rentabilidade (Consulta Ao Vivo)",
                    String.format(PT_BR, "Liq. R$ %.1f mi/dia", asset.dailyLiquidity() / 1_000_000.0),
                    RuleStatus.ISENTO, 72,
                    "Cotacao, liquidez e dividendos 12m vieram ao vivo; confira ROE e balanco completo na CVM/Bigdata antes de aportar.",
                    "Tese Candivest (Modo Busca Ao Vivo)"
            );
        }

        double roe = asset.roe();
        double roe5y = asset.roe5yAvg();
        double roeMin = config.acoes().roeMinimo();
        double roeIdeal = config.acoes().roeIdeal();

        String metric = String.format(PT_BR, "ROE %.1f%% (5a: %.1f%%)", roe * 100, roe5y * 100);

        if (roe >= roeIdeal && roe5y >= roeIdeal) {
            int score = asset.piotroskiScore() >= 7 ? 96 : 85;
            return new RuleResult(
                    "Qualidade", "Qualidade & Rentabilidade (ROE / Piotroski)", metric,
                    RuleStatus.APROVADO, score,
                    String.format(PT_BR, "Rentabilidade consistente (ROE atual %.1f%% e media 5 anos de %.1f%%).",
                            roe * 100, roe5y * 100),
                    "Buffett / Piotroski (Tese Secao 4)"
            );
        }

        if (roe < roeMin) {
            return new RuleResult(
                    "Qualidade", "Qualidade & Rentabilidade (ROE / Piotroski)", metric,
                    RuleStatus.ALERTA, 42,
                    String.format(PT_BR,
                            "ROE atual caiu para %.1f%% (abaixo do piso de %.0f%%), destoando da media de %.1f%%. Pede cautela.",
                            roe * 100, roeMin * 100, roe5y * 100),
                    "Buffett / Piotroski (Tese Secao 4)"
            );
        }

        return new RuleResult(
                "Qualidade", "Qualidade & Rentabilidade (ROE / Piotroski)", metric,
                RuleStatus.APROVADO, 75,
                String.format(PT_BR, "ROE de %.1f%% acima do minimo de %.0f%%.", roe * 100, roeMin * 100),
                "Buffett / Piotroski (Tese Secao 4)"
        );
    }

    @Override
    public int weight(ThesisConfig config) {
        return config.pesos().qualidade();
    }
}
