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
        ThesisEvaluation evaluation,
        String moeda,
        TipoAtivo tipoAtivo
) {
    public AssetReport {
        moeda = (moeda == null || moeda.isBlank())
                ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                : moeda.trim().toUpperCase();
        tipoAtivo = tipoAtivo == null ? TipoAtivo.classify(ticker, assetType) : tipoAtivo;
    }

    public AssetReport(
            String ticker, String name, AssetType assetType, String sector, BigDecimal quantity,
            BigDecimal averagePrice, BigDecimal currentPrice, String quoteProvider, BigDecimal totalInvested,
            BigDecimal currentValue, BigDecimal profitLoss, BigDecimal profitLossPct, BigDecimal yieldOnCostPct,
            BigDecimal currentWeightPct, BigDecimal targetWeightPct, BigDecimal suggestedContribution,
            String catalysts, String risks, String fundamentalSource, ThesisEvaluation evaluation
    ) {
        this(ticker, name, assetType, sector, quantity, averagePrice, currentPrice, quoteProvider, totalInvested,
                currentValue, profitLoss, profitLossPct, yieldOnCostPct, currentWeightPct, targetWeightPct,
                suggestedContribution, catalysts, risks, fundamentalSource, evaluation,
                assetType != null && assetType.isGlobal() ? "USD" : "BRL",
                TipoAtivo.classify(ticker, assetType));
    }
}
