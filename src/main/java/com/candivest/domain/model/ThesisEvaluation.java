package com.candivest.domain.model;

import java.math.BigDecimal;
import java.util.List;

public record ThesisEvaluation(
        Verdict verdict,
        int candivestScore,
        boolean blocked,
        BigDecimal bazin6Ceiling,
        BigDecimal ntnbCeiling,
        BigDecimal grahamNumber,
        BigDecimal applicableCeiling,
        BigDecimal safetyMarginPct,
        BigDecimal pvpRatio,
        BigDecimal spreadOverNtnbPp,
        String shortSummary,
        String decisionMessage,
        List<RuleResult> rules,
        // Teto Barsi 6% = DPA / 6%. Teto Ajustado (CDI) = DPA / CDI (menor que o Barsi quando CDI > 6%). Null sem dividendos.
        BigDecimal tetoBarsi6,
        BigDecimal tetoAjustadoCdi,
        BigDecimal cdiPct,
        String status,
        List<String> camposFaltantes,
        String motivoIndisponibilidade
) {
    public ThesisEvaluation {
        camposFaltantes = camposFaltantes == null ? List.of() : List.copyOf(camposFaltantes);
    }

    public ThesisEvaluation(Verdict verdict, int candivestScore, boolean blocked, BigDecimal bazin6Ceiling,
                            BigDecimal ntnbCeiling, BigDecimal grahamNumber, BigDecimal applicableCeiling,
                            BigDecimal safetyMarginPct, BigDecimal pvpRatio, BigDecimal spreadOverNtnbPp,
                            String shortSummary, String decisionMessage, List<RuleResult> rules,
                            BigDecimal tetoBarsi6, BigDecimal tetoAjustadoCdi, BigDecimal cdiPct,
                            String status, List<String> camposFaltantes) {
        this(verdict, candivestScore, blocked, bazin6Ceiling, ntnbCeiling, grahamNumber, applicableCeiling,
                safetyMarginPct, pvpRatio, spreadOverNtnbPp, shortSummary, decisionMessage, rules,
                tetoBarsi6, tetoAjustadoCdi, cdiPct, status, camposFaltantes, null);
    }

    public ThesisEvaluation(Verdict verdict, int candivestScore, boolean blocked, BigDecimal bazin6Ceiling,
                            BigDecimal ntnbCeiling, BigDecimal grahamNumber, BigDecimal applicableCeiling,
                            BigDecimal safetyMarginPct, BigDecimal pvpRatio, BigDecimal spreadOverNtnbPp,
                            String shortSummary, String decisionMessage, List<RuleResult> rules) {
        this(verdict, candivestScore, blocked, bazin6Ceiling, ntnbCeiling, grahamNumber, applicableCeiling,
                safetyMarginPct, pvpRatio, spreadOverNtnbPp, shortSummary, decisionMessage, rules,
                bazin6Ceiling, null, null, verdict.name(), List.of(), null);
    }
}
