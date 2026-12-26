package com.candivest.domain.model;

import java.math.BigDecimal;

public record PortfolioPosition(
        String ticker,
        AssetType assetType,
        BigDecimal quantity,
        BigDecimal averagePrice,
        BigDecimal totalInvested,
        BigDecimal realizedProfitLoss,
        BigDecimal dividendsReceived12m
) {
}
