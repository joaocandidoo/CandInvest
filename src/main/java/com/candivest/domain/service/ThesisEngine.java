package com.candivest.domain.service;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.RuleResult;
import com.candivest.domain.model.RuleStatus;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.rule.ThesisRule;
import com.candivest.domain.rule.ValuationRule;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

// Executa todas as regras da tese numa passada unica e gera resumo curto (para a home) + explicacao completa (para a tela do ativo).
@Service
public class ThesisEngine {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private final List<ThesisRule> rules;
    private final ValuationRule valuationRule;
    private final ThesisConfig config;

    public ThesisEngine(List<ThesisRule> rules, ValuationRule valuationRule, ThesisConfig config) {
        this.rules = rules;
        this.valuationRule = valuationRule;
        this.config = config;
    }

    public ThesisEvaluation evaluate(AssetFundamentals asset, BigDecimal currentPrice) {
        return evaluateWithConfig(asset, currentPrice, this.config);
    }

    public ThesisEvaluation evaluateWithConfig(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig activeConfig) {
        ValuationRule.ValuationMetrics metrics = valuationRule.calculateMetrics(asset, currentPrice, activeConfig);
        List<RuleResult> results = rules.stream()
                .map(rule -> rule.evaluate(asset, currentPrice, activeConfig))
                .toList();

        boolean blocked = results.stream().anyMatch(r -> r.status() == RuleStatus.BLOQUEADO);
        int score = calculateWeightedScore(results, blocked, activeConfig);
        List<String> missing = asset.applicableMissing();
        Verdict verdict = (!blocked && !missing.isEmpty())
                ? Verdict.INCONCLUSIVO
                : resolveVerdict(asset, metrics, score, blocked, activeConfig);
        String shortSummary = verdict == Verdict.INCONCLUSIVO
                ? "Dados insuficientes da fonte: " + String.join(", ", missing) + ". Selo COMPRAR bloqueado."
                : buildShortSummary(asset, metrics, verdict, results, activeConfig);
        String decisionMessage = verdict == Verdict.INCONCLUSIVO
                ? "Analise inconclusiva: a API nao retornou " + String.join(", ", missing)
                + ". Nenhum valor padrao foi assumido; regras sem dado valem 0 pontos."
                : buildDetailedMessage(asset, currentPrice, metrics, verdict, results);

        return new ThesisEvaluation(
                verdict,
                score,
                blocked,
                metrics.bazin6Ceiling(),
                metrics.ntnbCeiling(),
                metrics.grahamNumber(),
                metrics.applicableCeiling(),
                metrics.safetyMarginPct(),
                metrics.pvpRatio(),
                metrics.spreadOverNtnbPp(),
                shortSummary,
                decisionMessage,
                results,
                metrics.bazin6Ceiling(),
                metrics.tetoAjustadoCdi(),
                metrics.cdiRate(),
                verdict.name(),
                missing,
                metrics.motivoIndisponibilidade()
        );
    }

    private int calculateWeightedScore(List<RuleResult> results, boolean blocked, ThesisConfig activeConfig) {
        int totalWeight = 0;
        int weightedSum = 0;
        for (int i = 0; i < rules.size(); i++) {
            int weight = rules.get(i).weight(activeConfig);
            totalWeight += weight;
            weightedSum += results.get(i).score() * weight;
        }
        int score = totalWeight > 0 ? Math.round((float) weightedSum / totalWeight) : 0;
        return blocked ? Math.min(score, activeConfig.semaforo().notaEvitar() - 5) : score;
    }

    private Verdict resolveVerdict(
            AssetFundamentals asset,
            ValuationRule.ValuationMetrics m,
            int score,
            boolean blocked,
            ThesisConfig activeConfig
    ) {
        if (blocked || score < activeConfig.semaforo().notaEvitar()) {
            return Verdict.EVITAR;
        }

        if (asset.assetType().isFii()) {
            double maxPvp = asset.assetType().name().contains("TIJOLO")
                    ? activeConfig.fiis().pvpMaxTijolo()
                    : activeConfig.fiis().pvpMaxPapel();
            double minSpreadPp = activeConfig.fiis().spreadNtnbMinimo() * 100.0;

            if (m.pvpRatio().doubleValue() > maxPvp) {
                return Verdict.CARO;
            }
            if (score >= activeConfig.semaforo().notaComprar() && m.spreadOverNtnbPp().doubleValue() >= minSpreadPp) {
                return Verdict.COMPRAR;
            }
            return Verdict.AGUARDAR;
        }

        double margin = m.safetyMarginPct().doubleValue();
        double minMargin = activeConfig.acoes().margemSegurancaMinima() * 100.0;

        if (margin < 0) {
            return Verdict.CARO;
        }
        if (score >= activeConfig.semaforo().notaComprar()
                && margin >= minMargin
                && (asset.roe() <= 0 || asset.roe() >= activeConfig.acoes().roeMinimo())) {
            return Verdict.COMPRAR;
        }
        return Verdict.AGUARDAR;
    }

    // Frase leve e natural de 1 linha para os cards da tela inicial (sem poluir a visao geral).
    private String buildShortSummary(
            AssetFundamentals asset,
            ValuationRule.ValuationMetrics m,
            Verdict verdict,
            List<RuleResult> results,
            ThesisConfig activeConfig
    ) {
        return switch (verdict) {
            case COMPRAR -> asset.assetType().isFii()
                    ? String.format(PT_BR, "Bom momento: P/VP em %.2fx e premio de %+.2f p.p. acima da NTN-B.",
                    m.pvpRatio().doubleValue(), m.spreadOverNtnbPp().doubleValue())
                    : String.format(PT_BR, "Boa janela de aporte: %.1f%% de margem abaixo do teto de R$ %.2f.",
                    m.safetyMarginPct().doubleValue(), m.applicableCeiling().doubleValue());
            case AGUARDAR -> asset.assetType().isFii()
                    ? String.format(PT_BR, "Fundo solido, mas o premio sobre a NTN-B (%+.2f p.p.) esta apertado hoje.",
                    m.spreadOverNtnbPp().doubleValue())
                    : (asset.roe() > 0 && asset.roe() < activeConfig.acoes().roeMinimo()
                    ? String.format(PT_BR, "Descontada no preco, mas ROE atual (%.1f%%) pede cautela.", asset.roe() * 100)
                    : String.format(PT_BR, "Empresa boa, porem com margem curta (%.1f%%) para novo aporte.", m.safetyMarginPct().doubleValue()));
            case CARO -> String.format(PT_BR, "Qualidade alta, mas preco acima do teto de renda passiva (R$ %.2f).",
                    m.applicableCeiling().doubleValue());
            case INCONCLUSIVO -> "Dados insuficientes para uma conclusao.";
            case EVITAR -> results.stream()
                    .filter(r -> r.status() == RuleStatus.BLOQUEADO)
                    .findFirst()
                    .map(r -> "Trava de seguranca ativada (" + r.measuredValue() + ").")
                    .orElse("Fora dos criterios minimos de seguranca da tese.");
        };
    }

    private String buildDetailedMessage(
            AssetFundamentals asset,
            BigDecimal currentPrice,
            ValuationRule.ValuationMetrics m,
            Verdict verdict,
            List<RuleResult> results
    ) {
        if (verdict == Verdict.EVITAR) {
            String reason = results.stream()
                    .filter(r -> r.status() == RuleStatus.BLOQUEADO)
                    .map(RuleResult::explanation)
                    .findFirst()
                    .orElse("Nota geral abaixo do piso de seguranca da tese.");
            return "Ficar de fora por enquanto. " + reason;
        }

        if (verdict == Verdict.CARO) {
            return String.format(PT_BR,
                    "Evitar aporte neste preco (R$ %.2f). O negocio e excelente, mas negocia acima do teto conservador da tese (R$ %.2f) e nao entrega o retorno de dividendos exigido.",
                    currentPrice.doubleValue(), m.applicableCeiling().doubleValue());
        }

        if (verdict == Verdict.AGUARDAR) {
            String alert = results.stream()
                    .filter(r -> r.status() == RuleStatus.ALERTA)
                    .map(RuleResult::explanation)
                    .findFirst()
                    .orElse("Ainda sem margem completa para novo aporte.");
            return "Manter na carteira/radar e aguardar melhor ponto. " + alert;
        }

        if (asset.assetType().isFii()) {
            return String.format(PT_BR,
                    "Aprovado para aporte. Cumpre os criterios da tese para FIIs: P/VP controlado em %.2fx, boa liquidez diaria e spread real de %+.2f p.p. acima da NTN-B longa.",
                    m.pvpRatio().doubleValue(), m.spreadOverNtnbPp().doubleValue());
        }

        return String.format(PT_BR,
                "Aprovado para aporte. Passa sem travas de risco, mantem boa rentabilidade operacional e negocia com %.1f%% de margem de seguranca abaixo do teto de R$ %.2f.",
                m.safetyMarginPct().doubleValue(), m.applicableCeiling().doubleValue());
    }
}
