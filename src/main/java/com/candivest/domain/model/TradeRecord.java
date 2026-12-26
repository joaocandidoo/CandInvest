package com.candivest.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;

public record TradeRecord(
        LocalDate tradeDate,
        String ticker,
        AssetType assetType,
        OperationType operationType,
        BigDecimal quantity,
        BigDecimal unitPrice,
        BigDecimal fees,
        String source
) {
}
