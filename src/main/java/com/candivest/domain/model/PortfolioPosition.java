package com.candivest.domain.model;

import java.math.BigDecimal;
import java.util.Locale;

public record PortfolioPosition(
        String ticker,
        AssetType assetType,
        BigDecimal quantity,
        BigDecimal averagePrice,
        BigDecimal totalInvested,
        BigDecimal realizedProfitLoss,
        BigDecimal dividendsReceived12m,
        String moeda
) {
    public PortfolioPosition {
        moeda = (moeda == null || moeda.isBlank())
                ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                : moeda.trim().toUpperCase(Locale.ROOT);
    }

    public PortfolioPosition(
            String ticker,
            AssetType assetType,
            BigDecimal quantity,
            BigDecimal averagePrice,
            BigDecimal totalInvested,
            BigDecimal realizedProfitLoss,
            BigDecimal dividendsReceived12m
    ) {
        this(ticker, assetType, quantity, averagePrice, totalInvested, realizedProfitLoss, dividendsReceived12m,
                assetType != null && assetType.isGlobal() ? "USD" : "BRL");
    }
}
