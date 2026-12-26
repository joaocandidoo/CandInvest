package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.PricePoint;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

// Contrato unico para cotacao (com cache ou em tempo real), graficos de 12m e descoberta de qualquer ticker da B3.
public interface MarketDataProvider {

    record Quote(BigDecimal price, String provider, String fetchedAtIso) {}

    record AssetHistory(
            List<PricePoint> prices,
            List<DividendPoint> dividends,
            BigDecimal latestPrice,
            BigDecimal dailyLiquidity,
            String displayName
    ) {}

    Quote getQuote(String ticker, double fallbackReferencePrice);

    Quote getFreshQuoteNow(String ticker, double fallbackReferencePrice);

    AssetHistory getHistory(String ticker, double fallbackPrice, double fallbackAnnualDividend);

    Optional<AssetFundamentals> fetchLiveFundamentals(String ticker);
}
