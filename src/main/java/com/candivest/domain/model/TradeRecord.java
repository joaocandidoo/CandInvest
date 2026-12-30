package com.candivest.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;

public record TradeRecord(
        LocalDate tradeDate,
        String ticker,
        AssetType assetType,
        OperationType operationType,
        BigDecimal quantity,
        BigDecimal unitPrice,
        BigDecimal fees,
        String source,
        String moeda
) {
    public TradeRecord {
        moeda = (moeda == null || moeda.isBlank())
                ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                : moeda.trim().toUpperCase(Locale.ROOT);
    }

    public TradeRecord(
            LocalDate tradeDate,
            String ticker,
            AssetType assetType,
            OperationType operationType,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal fees,
            String source
    ) {
        this(tradeDate, ticker, assetType, operationType, quantity, unitPrice, fees, source,
                assetType != null && assetType.isGlobal() ? "USD" : "BRL");
    }
}
