package com.candivest.domain.service;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.Verdict;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Rebalanceamento pelo aporte (DCA + Swensen): direciona dinheiro novo so para ativos COMPRAR abaixo do alvo.
@Service
public class SmartContributionAllocator {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    public record AllocationOutput(
            Map<String, BigDecimal> suggestedByTicker,
            BigDecimal hhi,
            BigDecimal effectiveAssetCount,
            List<String> concentrationAlerts
    ) {}

    public AllocationOutput calculate(List<AssetReport> reports, BigDecimal monthlyContribution, ThesisConfig config) {
        Map<String, BigDecimal> suggested = new HashMap<>();
        Map<String, Double> weightBySector = new HashMap<>();
        List<String> alerts = new ArrayList<>();

        double hhiSum = 0.0;
        Map<String, Double> positiveDeficits = new HashMap<>();
        double totalDeficit = 0.0;

        for (AssetReport r : reports) {
            double weight = r.currentWeightPct().doubleValue() / 100.0;
            hhiSum += weight * weight;
            weightBySector.merge(r.sector(), weight, Double::sum);

            if (weight > config.carteira().tetoPorAtivo()) {
                alerts.add(String.format(PT_BR, "%s esta com %.1f%% da carteira (teto de %.0f%% por ativo).",
                        r.ticker(), weight * 100, config.carteira().tetoPorAtivo() * 100));
            }

            if (r.evaluation().verdict() == Verdict.COMPRAR) {
                double deficit = Math.max(0.01, (r.targetWeightPct().doubleValue() / 100.0) - weight);
                positiveDeficits.put(r.ticker(), deficit);
                totalDeficit += deficit;
            }
        }

        for (Map.Entry<String, Double> entry : weightBySector.entrySet()) {
            if (entry.getValue() > config.carteira().tetoPorSetor()) {
                alerts.add(String.format(PT_BR, "Setor %s concentra %.1f%% da carteira (teto de %.0f%%).",
                        entry.getKey(), entry.getValue() * 100, config.carteira().tetoPorSetor() * 100));
            }
        }

        if (totalDeficit > 0 && monthlyContribution.compareTo(BigDecimal.ZERO) > 0) {
            for (Map.Entry<String, Double> e : positiveDeficits.entrySet()) {
                double share = e.getValue() / totalDeficit;
                BigDecimal amount = monthlyContribution
                        .multiply(BigDecimal.valueOf(share))
                        .setScale(2, RoundingMode.HALF_UP);
                suggested.put(e.getKey(), amount);
            }
        }

        BigDecimal hhi = BigDecimal.valueOf(hhiSum).setScale(4, RoundingMode.HALF_UP);
        BigDecimal nEff = hhiSum > 0
                ? BigDecimal.valueOf(1.0 / hhiSum).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        return new AllocationOutput(suggested, hhi, nEff, alerts);
    }
}
