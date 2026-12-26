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
        List<RuleResult> rules
) {
}
