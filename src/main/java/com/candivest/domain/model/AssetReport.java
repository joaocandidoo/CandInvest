package com.candivest.domain.model;

import java.math.BigDecimal;

public record AssetReport(
        String ticker,
        String name,
        AssetType assetType,
        String sector,
        BigDecimal quantity,
        BigDecimal averagePrice,
        BigDecimal currentPrice,
        String quoteProvider,
        BigDecimal totalInvested,
        BigDecimal currentValue,
        BigDecimal profitLoss,
        BigDecimal profitLossPct,
        BigDecimal yieldOnCostPct,
        BigDecimal currentWeightPct,
        BigDecimal targetWeightPct,
        BigDecimal suggestedContribution,
        String catalysts,
        String risks,
        String fundamentalSource,
        ThesisEvaluation evaluation
) {
}
